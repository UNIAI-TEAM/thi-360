import Foundation

struct AppUpdateBuildInfo: Equatable, Sendable {
    let buildNumber: Int64
    let isDebugBuild: Bool

    static func current(bundle: Bundle = .main) -> AppUpdateBuildInfo {
        let rawVersion = (bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let parsedBuild = rawVersion.flatMap(Int64.init) ?? 0
        #if DEBUG
        let isDebug = true
        #else
        let isDebug = false
        #endif
        return AppUpdateBuildInfo(buildNumber: parsedBuild, isDebugBuild: isDebug)
    }
}
