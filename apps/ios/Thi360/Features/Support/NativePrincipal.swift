import Foundation

enum NativePrincipal: Sendable, Equatable {
    case login(String), session(String)
    @TaskLocal static var auth: Self?

    static func fromToken(_ token: String) -> Self? {
        let parts = token.split(separator: ".")
        guard parts.count == 3 else { return nil }
        var part = String(parts[1]).replacingOccurrences(of:"-",with:"+").replacingOccurrences(of:"_",with:"/")
        part += String(repeating:"=",count:(4 - part.count % 4) % 4)
        guard let data = Data(base64Encoded:part), let fields = try? JSONSerialization.jsonObject(with:data) as? [String:Any],
              let sid = fields["sid"] as? String, !sid.isEmpty else { return nil }
        return .session(sid) // request binding only; the server verifies the token and proof
    }
}
