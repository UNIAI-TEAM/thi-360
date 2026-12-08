import Foundation
import UIKit
import CryptoKit

// Private, disposable control only. Build with the same fixture name, bundle
// identifier and sharing keys as the original. Never grant access on behalf of Files.
@main final class Fixture: UIResponder, UIApplicationDelegate {
    func application(_ app: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        let files = FileManager.default
        let docs = URL.documentsDirectory
        let name = "UNI3010-proof.pdf"
        let destination = docs.appendingPathComponent(name)
        let status = files.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let record = status.appendingPathComponent("fixture-coordination.json")
        var report = ["mode": "coordinated", "outcome": "not-written"]
        do {
            guard let input = Bundle.main.url(forResource: "UNI3010-proof", withExtension: "pdf") else {
                throw NSError(domain: "FixtureProbe", code: 1)
            }
            let bytes = try Data(contentsOf: input)
            let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
            guard bytes.count == 327, digest == "586f1d2bd480d48e42b385658e437499add33dd2cac02495c800e26f6e22b74d" else {
                throw NSError(domain: "FixtureProbe", code: 2)
            }
            if files.fileExists(atPath: destination.path) {
                guard try Data(contentsOf: destination) == bytes else { throw NSError(domain:"FixtureProbe",code:3) }
                report = ["mode":"coordinated","outcome":"reused","bytes":"327","sha256":digest]
            } else {
            var outer: NSError?
            var inner: Error?
            NSFileCoordinator().coordinate(writingItemAt: destination, options: [], error: &outer) { actual in
                do { try bytes.write(to: actual, options: .withoutOverwriting) } catch { inner = error }
            }
            if let outer { throw outer }; if let inner { throw inner }
            guard try Data(contentsOf: destination) == bytes else { throw NSError(domain: "FixtureProbe", code: 4) }
            report = ["mode":"coordinated", "outcome":"verified", "bytes":"327", "sha256":digest]
            }
        } catch {
            let e = error as NSError
            report["domain"] = e.domain; report["code"] = String(e.code)
        }
        do {
            try files.createDirectory(at: status, withIntermediateDirectories: true)
            try JSONEncoder().encode(report).write(to: record, options: .atomic)
        } catch { return false }
        return true
    }
}
