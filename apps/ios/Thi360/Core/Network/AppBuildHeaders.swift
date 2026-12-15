import Foundation
import HTTPTypes
import OpenAPIRuntime

struct AppBuildInfo: Equatable, Hashable, Sendable {
    let build: Int64
    let version: String

    var buildHeaderValue: String {
        String(build)
    }

    init(build: Int64, version: String) {
        self.build = max(0, build)
        let trimmed = version.trimmingCharacters(in: .whitespacesAndNewlines)
        self.version = trimmed.isEmpty ? "0.0.0" : trimmed
    }

    static var current: AppBuildInfo {
        fromBundle(.main)
    }

    static func fromBundle(_ bundle: Bundle = .main) -> AppBuildInfo {
        let rawBuild = (bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let parsedBuild = Int64(rawBuild) ?? 0
        let rawVersion = (bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return AppBuildInfo(build: parsedBuild, version: rawVersion)
    }
}

enum Thi360RequestHeaders {
    static let platformHeaderName = "Thi360-Platform"
    static let appBuildHeaderName = "Thi360-App-Build"
    static let appVersionHeaderName = "Thi360-App-Version"
    static let iosPlatformValue = "IOS"

    static let platformField = HTTPField.Name(platformHeaderName)!
    static let appBuildField = HTTPField.Name(appBuildHeaderName)!
    static let appVersionField = HTTPField.Name(appVersionHeaderName)!

    private static let sensitiveHeaderNamesLowercased: Set<String> = [
        platformHeaderName.lowercased(),
        appBuildHeaderName.lowercased(),
        appVersionHeaderName.lowercased(),
        "authorization"
    ]

    static func isSameOrigin(_ url: URL, as origin: URL) -> Bool {
        guard let targetScheme = url.scheme?.lowercased(),
              let originScheme = origin.scheme?.lowercased(),
              targetScheme == originScheme,
              let targetHost = url.host?.lowercased(),
              let originHost = origin.host?.lowercased(),
              !targetHost.isEmpty,
              targetHost == originHost
        else {
            return false
        }
        let targetPort = url.port ?? defaultPort(for: targetScheme)
        let originPort = origin.port ?? defaultPort(for: originScheme)
        return targetPort == originPort && targetPort > 0
    }

    static func isAllowedOrigin(_ url: URL, allowedOrigins: [URL]) -> Bool {
        allowedOrigins.contains { isSameOrigin(url, as: $0) }
    }

    static func isApiPath(_ path: String) -> Bool {
        let pathOnly = path.split(separator: "?", maxSplits: 1).first
            .flatMap { $0.split(separator: "#", maxSplits: 1).first }
            .map(String.init) ?? path
        return pathOnly == "/api/v1" || pathOnly.hasPrefix("/api/v1/")
    }

    static func shouldAttachHeaders(
        to url: URL,
        allowedOrigins: [URL],
        requireApiPath: Bool = true
    ) -> Bool {
        guard isAllowedOrigin(url, allowedOrigins: allowedOrigins) else {
            return false
        }
        if requireApiPath {
            return isApiPath(url.path)
        }
        return true
    }

    static func apply(
        to request: inout URLRequest,
        allowedOrigins: [URL],
        requireApiPath: Bool = true,
        buildInfo: AppBuildInfo = .current
    ) {
        if let url = request.url,
           shouldAttachHeaders(to: url, allowedOrigins: allowedOrigins, requireApiPath: requireApiPath)
        {
            request.setValue(iosPlatformValue, forHTTPHeaderField: platformHeaderName)
            request.setValue(buildInfo.buildHeaderValue, forHTTPHeaderField: appBuildHeaderName)
            request.setValue(buildInfo.version, forHTTPHeaderField: appVersionHeaderName)
        } else {
            stripThi360Headers(from: &request, includeAuthorization: false)
        }
    }

    static func apply(
        to request: inout HTTPRequest,
        baseURL: URL,
        allowedOrigins: [URL],
        requireApiPath: Bool = true,
        buildInfo: AppBuildInfo = .current
    ) {
        if let resolvedURL = resolveRequestURL(request: request, baseURL: baseURL),
           shouldAttachHeaders(to: resolvedURL, allowedOrigins: allowedOrigins, requireApiPath: requireApiPath)
        {
            request.headerFields[platformField] = iosPlatformValue
            request.headerFields[appBuildField] = buildInfo.buildHeaderValue
            request.headerFields[appVersionField] = buildInfo.version
        } else {
            request.headerFields[platformField] = nil
            request.headerFields[appBuildField] = nil
            request.headerFields[appVersionField] = nil
        }
    }

    static func sanitizeRedirectRequest(
        _ newRequest: URLRequest,
        allowedOrigins: [URL],
        requireApiPath: Bool = true
    ) -> URLRequest {
        var sanitized = newRequest
        guard let url = sanitized.url,
              shouldAttachHeaders(to: url, allowedOrigins: allowedOrigins, requireApiPath: requireApiPath)
        else {
            stripThi360Headers(from: &sanitized, includeAuthorization: true)
            return sanitized
        }
        return sanitized
    }

    static func stripThi360Headers(from request: inout URLRequest, includeAuthorization: Bool) {
        let targets: Set<String> = includeAuthorization
            ? sensitiveHeaderNamesLowercased
            : [
                platformHeaderName.lowercased(),
                appBuildHeaderName.lowercased(),
                appVersionHeaderName.lowercased()
            ]
        guard let existing = request.allHTTPHeaderFields, !existing.isEmpty else { return }
        for key in existing.keys where targets.contains(key.lowercased()) {
            request.setValue(nil, forHTTPHeaderField: key)
        }
    }

    private static func resolveRequestURL(request: HTTPRequest, baseURL: URL) -> URL? {
        let path = request.path ?? "/"
        if let scheme = request.scheme, let authority = request.authority, !authority.isEmpty {
            return URL(string: "\(scheme)://\(authority)\(path.hasPrefix("/") ? path : "/\(path)")")
        }
        return URL(string: path, relativeTo: baseURL)?.absoluteURL
    }

    private static func defaultPort(for scheme: String) -> Int {
        switch scheme {
        case "https": 443
        case "http": 80
        default: -1
        }
    }
}

final class Thi360RedirectDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    let allowedOrigins: [URL]
    let requireApiPath: Bool

    init(allowedOrigins: [URL], requireApiPath: Bool = true) {
        self.allowedOrigins = allowedOrigins
        self.requireApiPath = requireApiPath
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        let sanitized = Thi360RequestHeaders.sanitizeRedirectRequest(
            request,
            allowedOrigins: allowedOrigins,
            requireApiPath: requireApiPath
        )
        completionHandler(sanitized)
    }
}

struct AppBuildHeaderMiddleware: ClientMiddleware {
    let allowedOrigins: [URL]
    let buildInfo: AppBuildInfo
    let apiErrorCodes: ApiErrorCodes
    let requireApiPath: Bool
    let maxErrorBodyBytes: Int

    init(
        allowedOrigins: [URL] = [],
        buildInfo: AppBuildInfo = .current,
        apiErrorCodes: ApiErrorCodes = .shared,
        requireApiPath: Bool = true,
        maxErrorBodyBytes: Int = 65_536
    ) {
        self.allowedOrigins = allowedOrigins
        self.buildInfo = buildInfo
        self.apiErrorCodes = apiErrorCodes
        self.requireApiPath = requireApiPath
        self.maxErrorBodyBytes = maxErrorBodyBytes
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        var mutableRequest = request
        let effectiveOrigins = allowedOrigins.isEmpty ? [baseURL] : allowedOrigins
        Thi360RequestHeaders.apply(
            to: &mutableRequest,
            baseURL: baseURL,
            allowedOrigins: effectiveOrigins,
            requireApiPath: requireApiPath,
            buildInfo: buildInfo
        )

        let (response, responseBody) = try await next(mutableRequest, body, baseURL)

        // Never buffer 2xx responses so streaming endpoints (such as SSE streamMyEvents) remain unbuffered.
        guard response.status.code >= 400, let responseBody else {
            return (response, responseBody)
        }

        let collectedData: Data
        do {
            collectedData = try await Data(collecting: responseBody, upTo: maxErrorBodyBytes)
        } catch {
            return (response, nil)
        }

        apiErrorCodes.publishErrorBody(collectedData)
        return (response, HTTPBody(collectedData))
    }
}
