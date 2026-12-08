import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
import CryptoKit
import Security

extension NativeEnrollment {
    func present(method: String, path: String, principal: NativePrincipal) async throws -> String {
        let identity = try AppHolderKeychain.identity(pinnedTo: certificateSHA256)
        var privateKey: SecKey?
        guard SecIdentityCopyPrivateKey(identity, &privateKey) == errSecSuccess, let privateKey else { throw SupportFailure.channelClosed }
        let delegate = EnrollmentTLS(identity: identity, issuer: issuer)
        let session = URLSession(configuration: .ephemeral, delegate: delegate, delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        var request = URLRequest(url: issuer, timeoutInterval: 6)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField:"Content-Type")
        var fields = ["method":method, "path":path]
        switch principal {
        case let .login(id): fields["identifier"] = id
        case let .session(sid): fields["sid"] = sid
        }
        request.httpBody = try JSONEncoder().encode(fields)
        let (data, response) = try await session.data(for:request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200, http.url == issuer,
              (64...4096).contains(data.count), let assertion = String(data:data,encoding:.ascii),
              assertion.split(separator:".").count == 3 else { throw SupportFailure.channelClosed }
        let prefix = Data(#"{"alg":"ES256"}"#.utf8).url64 + "." + data.url64
        guard let der = SecKeyCreateSignature(privateKey, .ecdsaSignatureMessageX962SHA256,
                                              Data(prefix.utf8) as CFData, nil) else { throw SupportFailure.channelClosed }
        let signature = try P256.Signing.ECDSASignature(derRepresentation: der as Data)
        return prefix + "." + signature.rawRepresentation.url64
    }
}

private extension Data {
    var url64: String { base64EncodedString().replacingOccurrences(of:"+",with:"-").replacingOccurrences(of:"/",with:"_").replacingOccurrences(of:"=",with:"") }
}

private final class EnrollmentTLS: NSObject, URLSessionDelegate, URLSessionTaskDelegate, @unchecked Sendable {
    let identity: SecIdentity
    let issuer: URL
    init(identity: SecIdentity, issuer: URL) { self.identity=identity; self.issuer=issuer }
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let space = challenge.protectionSpace
        if space.authenticationMethod == NSURLAuthenticationMethodClientCertificate {
            guard space.host.lowercased() == issuer.host?.lowercased(), space.port == (issuer.port ?? 443),
                  challenge.previousFailureCount == 0 else { completionHandler(.cancelAuthenticationChallenge,nil); return }
            completionHandler(.useCredential, URLCredential(identity:identity,certificates:nil,persistence:.forSession))
        } else { completionHandler(.performDefaultHandling,nil) } // system trust, including the provisioned test CA
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

struct NativePresentationMiddleware: ClientMiddleware {
    let server: URL
    let enrollment: NativeEnrollment?
    static let field = HTTPField.Name("Thi360-Client-Proof")!
    static let supportIDs: Set<String> = [
        Operations.getMySupportFile.id, Operations.headMySupportFile.id, Operations.getMySupportIntakeState.id,
        Operations.listMySupportReceipts.id, Operations.getMySupportReceipt.id, Operations.listMySupportSources.id,
        Operations.listMySupportTickets.id, Operations.createSupportTicket.id, Operations.getMySupportTicket.id,
        Operations.listMySupportMessages.id, Operations.addMySupportMessage.id, Operations.getMySupportMessageReceipt.id,
        Operations.removeMySupportUpload.id, Operations.getMySupportUpload.id, Operations.putMySupportUpload.id
    ]
    func intercept(_ request: HTTPRequest, body: HTTPBody?, baseURL: URL, operationID: String,
                   next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)) async throws -> (HTTPResponse, HTTPBody?) {
        var req = request
        req.headerFields[Self.field] = nil
        let support = Self.supportIDs.contains(operationID)
        let auth = operationID == Operations.mobileLogin.id || operationID == Operations.mobileRefresh.id
        if support || auth {
            guard NativeEnrollment.origin(baseURL) == NativeEnrollment.origin(server),
                  let path = req.path?.components(separatedBy:"?").first, path.hasPrefix("/"), !path.hasPrefix("//") else {
                throw SupportFailure.channelClosed
            }
            var principal = NativePrincipal.auth
            if support {
                guard let bearer = req.headerFields[.authorization], bearer.hasPrefix("Bearer ") else { throw SupportFailure.channelClosed }
                principal = NativePrincipal.fromToken(String(bearer.dropFirst(7)))
            }
            if let principal, let enrollment {
                req.headerFields[Self.field] = try? await enrollment.present(method:req.method.rawValue,path:path,principal:principal)
            }
            if support && req.headerFields[Self.field] == nil { throw SupportFailure.channelClosed }
        }
        return try await next(req,body,baseURL)
    }
}

// URLSession follows redirects outside the OpenAPI middleware chain. Never forward a presentation.
final class NativeRedirectPolicy: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    /// One app-wide session. Authenticated responses are never cached and no cookies survive a sign-out or account switch.
    static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        return URLSession(configuration:config,delegate:NativeRedirectPolicy(),delegateQueue:nil)
    }()
    static let transport = URLSessionTransport(configuration:.init(session:session))
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let presented = task.originalRequest?.value(forHTTPHeaderField:"Thi360-Client-Proof") != nil
        completionHandler(presented ? nil : request)
    }
}
