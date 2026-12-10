import Foundation
import CryptoKit
import XCTest

struct SupportEvidenceSamples {
    private let files: [String: Data]

    init(directory: URL) throws {
        let digests = [
            "pdf": "586f1d2bd480d48e42b385658e437499add33dd2cac02495c800e26f6e22b74d",
            "png": "1310f9fe292ea6162a311c0a9e18e7423541dae1ebf52107647792ae7a23851a"
        ]
        var loaded: [String: Data] = [:]
        for (ext, expected) in digests {
            let bytes = try Data(contentsOf: directory.appendingPathComponent("sample." + ext))
            let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
            guard digest == expected else { throw SupportTestInput.Failure.invalid("Fixture digest: " + ext) }
            loaded[ext] = bytes
        }
        files = loaded
    }

    func bytes(for ext: String) throws -> Data {
        try XCTUnwrap(files[ext], "Unknown support fixture: " + ext)
    }
}

enum SupportTestInput {
    // MobileInstallation can retire the runner's bundle directory during a test.
    // Keep the verified bytes so seed, download comparison and preview use the same inputs.
    private static let evidence = Result {
        let root = try XCTUnwrap(Bundle(for: SupportFlowUITests.self).resourceURL)
        return try SupportEvidenceSamples(directory: root.appendingPathComponent("evidence", isDirectory: true))
    }
    static func prepareEvidence() throws { _ = try evidence.get() }

    static func value(_ key: String) throws -> String {
        let env = ProcessInfo.processInfo.environment
        return try XCTUnwrap([env[key],env["TEST_RUNNER_" + key]].compactMap{$0}.first{!$0.isEmpty}, "Missing " + key)
    }
    static func url(_ key: String) throws -> URL {
        let raw = try value(key)
        let url = try XCTUnwrap(URL(string:raw))
        guard ["127.0.0.1","localhost"].contains(url.host), ["http","https"].contains(url.scheme),
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil, ["","/"].contains(url.path)
        else { throw Failure.invalid(key) }
        return url
    }
    static func uuid(_ key: String) throws -> String {
        try XCTUnwrap(UUID(uuidString:value(key)), "Invalid "+key).uuidString.lowercased()
    }
    static func sample(_ ext: String) throws -> Data {
        try evidence.get().bytes(for: ext)
    }
    enum Failure: Error { case invalid(String) }
}

private final class RefuseRedirect: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

// A fresh, disposable web session operates the public learner endpoints. The iOS app logs in separately.
final class SupportTestLearner {
    let origin: URL
    let session: URLSession
    static let root = "/api/v1/me/support"
    init() throws {
        try SupportTestInput.prepareEvidence()
        origin = try SupportTestInput.url("HT_WEB_URL")
        session = URLSession(configuration:.ephemeral,delegate:RefuseRedirect(),delegateQueue:nil)
    }
    deinit { session.invalidateAndCancel() }

    func request(_ method:String, _ path:String, data:Data? = nil, media:String = "application/json", status:Int = 200) async throws -> Data {
        var req = URLRequest(url:origin.appendingPathComponent(path.trimmingCharacters(in:CharacterSet(charactersIn:"/"))))
        req.httpMethod=method; req.httpBody=data; req.timeoutInterval=20
        if let _ = data { req.setValue(media,forHTTPHeaderField:"Content-Type") }
        req.setValue(origin.absoluteString.trimmingCharacters(in:CharacterSet(charactersIn:"/")),forHTTPHeaderField:"Origin")
        let xsrf=session.configuration.httpCookieStorage?.cookies(for:origin)?.first{$0.name=="thi360_xsrf"}?.value
        if let xsrf { req.setValue(xsrf,forHTTPHeaderField:"X-XSRF-TOKEN") }
        let (result,response): (Data, URLResponse) = try await withCheckedThrowingContinuation { continuation in
            session.dataTask(with:req) { data, response, error in
                if let error { continuation.resume(throwing:error) }
                else if let data, let response { continuation.resume(returning:(data,response)) }
                else { continuation.resume(throwing:URLError(.badServerResponse)) }
            }.resume()
        }
        guard let http=response as? HTTPURLResponse, http.statusCode==status else {
            throw SupportTestInput.Failure.invalid(method+" "+path+" expected "+String(status)+" got "+String((response as? HTTPURLResponse)?.statusCode ?? 0))
        }
        return result
    }

    func object(_ method:String,_ path:String,_ fields:[String:Any]? = nil) async throws -> [String:Any] {
        let body = try fields.map { try JSONSerialization.data(withJSONObject:$0) }
        let data = try await request(method,path,data:body)
        return try XCTUnwrap(JSONSerialization.jsonObject(with:data) as? [String:Any])
    }
    func login(_ actor:String) async throws -> String {
        _ = try await request("POST","/api/v1/auth/login",data:JSONEncoder().encode([
            "identifier":SupportTestInput.value("HT_"+actor+"_USER"),"password":SupportTestInput.value("HT_"+actor+"_PASSWORD")]))
        let me = try await object("GET","/api/v1/me")
        return try XCTUnwrapID(me,"id")
    }
    private func XCTUnwrapID(_ row:[String:Any],_ key:String) throws -> String {
        try XCTUnwrap(UUID(uuidString: (row[key] as? String) ?? ""),key).uuidString.lowercased()
    }

    struct Receipt {
        let run:String, key:String, ticket:String, messageKey:String, message:String, files:Set<String>
        static func fromWeb() throws -> Self {
            let v=SupportTestInput.uuid
            return try Self(run:v("HT_RUN_ID"),key:v("HT_RECEIPT_ID"),ticket:v("HT_TICKET_ID"),
                            messageKey:v("HT_MESSAGE_KEY"),message:v("HT_MESSAGE_ID"),files:[v("HT_FILE1_ID"),v("HT_FILE2_ID")])
        }
    }
    func seed() async throws -> Receipt {
        let root=Self.root, run=UUID().uuidString.lowercased(), key=UUID().uuidString.lowercased(), mk=UUID().uuidString.lowercased()
        let t=try await object("POST",root+"/tickets",["requestKey":key,"category":"OTHER","description":"HT "+run,"fileIds":[]])
        XCTAssertEqual(t["result"] as? String,"RECORDED"); XCTAssertEqual(t["requestKey"] as? String,key)
        let ticket=try XCTUnwrapID(t,"ticketId")
        var files=[String]()
        for ext in ["pdf","png"] {
            let path=root+"/uploads/"+mk+"/"+UUID().uuidString.lowercased()
            let bytes=try await request("PUT",path,data:SupportTestInput.sample(ext),media:ext=="pdf" ? "application/pdf" : "image/png")
            var row=try XCTUnwrap(JSONSerialization.jsonObject(with:bytes) as? [String:Any])
            let id=try XCTUnwrapID(row,"fileId")
            for _ in 0..<30 where row["state"] as? String == "PENDING" {
                try await Task.sleep(for:.milliseconds(500))
                row=try await object("GET",path)
            }
            XCTAssertEqual(row["state"] as? String,"READY"); XCTAssertEqual(try XCTUnwrapID(row,"fileId"),id); files.append(id)
        }
        let m=try await object("POST",root+"/tickets/"+ticket+"/messages",["messageKey":mk,"text":"Reply "+run,"fileIds":files])
        XCTAssertEqual(m["result"] as? String,"RECORDED"); XCTAssertEqual(m["messageKey"] as? String,mk)
        return try Receipt(run:run,key:key,ticket:ticket,messageKey:mk,message:XCTUnwrapID(m,"messageId"),files:Set(files))
    }
    struct VerifiedReceipt {
        let code: String
        let files: [String: String]
    }
    func verify(_ r:Receipt) async throws -> VerifiedReceipt {
        let root=Self.root, path=root+"/tickets/"+r.ticket
        let t=try await object("GET",root+"/receipts/"+r.key)
        XCTAssertEqual(t["requestKey"] as? String,r.key); XCTAssertEqual(t["ticketId"] as? String,r.ticket); XCTAssertEqual(t["result"] as? String,"RECORDED")
        let code=try XCTUnwrap((t["code"] as? String)?.trimmingCharacters(in:.whitespacesAndNewlines),"Missing short code on ticket receipt")
        XCTAssertTrue(code.hasPrefix("HT"),"Expected HT short code, got: "+code)
        let m=try await object("GET",path+"/receipts/"+r.messageKey)
        XCTAssertEqual(m["result"] as? String,"RECORDED"); XCTAssertEqual(m["messageId"] as? String,r.message)
        XCTAssertEqual(m["messageKey"] as? String,r.messageKey); XCTAssertEqual(m["ticketId"] as? String,r.ticket)
        let ids=try XCTUnwrap(m["fileIds"] as? [String])
        XCTAssertEqual(ids.count,2); XCTAssertEqual(Set(ids),r.files); XCTAssertEqual(r.files.count,2)
        let page=try await object("GET",path+"/messages")
        XCTAssertNil(page["nextCursor"] as? String,"Fresh ticket should fit on one page")
        let rows=try XCTUnwrap(page["items"] as? [[String:Any]])
        let matching=rows.filter{$0["text"] as? String == "Reply "+r.run}
        XCTAssertEqual(matching.count,1)
        let row=try XCTUnwrap(matching.first)
        XCTAssertEqual(row["messageId"] as? String,r.message)
        let files=try XCTUnwrap(row["files"] as? [[String:Any]])
        XCTAssertEqual(files.count,2)
        var types=[String:String]()
        for file in files {
            let id=try XCTUnwrapID(file,"id")
            let ext=(try XCTUnwrap(file["name"] as? String) as NSString).pathExtension.lowercased()
            XCTAssertTrue(["pdf","png"].contains(ext))
            let bytes=try await request("GET",root+"/files/"+id+"/content")
            XCTAssertEqual(bytes,try SupportTestInput.sample(ext)); types[id]=ext
        }
        XCTAssertEqual(Set(types.keys),r.files); XCTAssertEqual(Set(types.values),["pdf","png"])
        return VerifiedReceipt(code: code, files: types)
    }
    func verifyDenied(_ r:Receipt) async throws {
        let path=Self.root+"/tickets/"+r.ticket
        let receipt=try await object("GET",Self.root+"/receipts/"+r.key)
        XCTAssertEqual(receipt["result"] as? String,"NOT_RECORDED"); XCTAssertNil(receipt["ticketId"] as? String)
        for target in [path,path+"/messages",path+"/receipts/"+r.messageKey]+r.files.map({Self.root+"/files/"+$0+"/content"}) {
            _ = try await request("GET",target,status:404)
        }
    }
}
