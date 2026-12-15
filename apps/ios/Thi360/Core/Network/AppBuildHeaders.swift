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

enum OutboundUnknownWireValueError: Error, Equatable, Sendable {
    case unknownQueryEnum(name: String, value: String)
    case unknownBodyEnum(field: String, value: String)
}

enum Thi360RequestHeaders {
    static let platformHeaderName = "Thi360-Platform"
    static let appBuildHeaderName = "Thi360-App-Build"
    static let appVersionHeaderName = "Thi360-App-Version"
    static let iosPlatformValue = "IOS"

    static let platformField = HTTPField.Name(platformHeaderName)!
    static let appBuildField = HTTPField.Name(appBuildHeaderName)!
    static let appVersionField = HTTPField.Name(appVersionHeaderName)!

    static let enumQueryParamNames: Set<String> = [
        "state",
        "kind",
        "format",
        "sort"
    ]

    static let enumBodyFieldNames: Set<String> = [
        "apnsEnvironment",
        "appLocale",
        "platform",
        "category",
        "kind"
    ]

    static let forbiddenUnknownEnumValuesLowercased: Set<String> = [
        "unknown_default",
        "unknown_default_open_api"
    ]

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

    static func validateOutboundQueryParameters(in url: URL) throws {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              let items = components.queryItems
        else {
            return
        }
        for item in items where enumQueryParamNames.contains(item.name) {
            if let value = item.value,
               forbiddenUnknownEnumValuesLowercased.contains(value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
            {
                throw OutboundUnknownWireValueError.unknownQueryEnum(name: item.name, value: value)
            }
        }
    }

    static func validateOutboundJSONBody(_ data: Data) throws {
        guard !data.isEmpty,
              let root = try? JSONSerialization.jsonObject(with: data)
        else {
            return
        }
        try inspectJSONNodeForUnknownEnumFields(root)
    }

    private static func inspectJSONNodeForUnknownEnumFields(_ node: Any) throws {
        if let dict = node as? [String: Any] {
            for (key, value) in dict {
                if enumBodyFieldNames.contains(key), let str = value as? String {
                    let normalized = str.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                    if forbiddenUnknownEnumValuesLowercased.contains(normalized) {
                        throw OutboundUnknownWireValueError.unknownBodyEnum(field: key, value: str)
                    }
                } else {
                    try inspectJSONNodeForUnknownEnumFields(value)
                }
            }
        } else if let array = node as? [Any] {
            for element in array {
                try inspectJSONNodeForUnknownEnumFields(element)
            }
        }
    }

    static func resolveRequestURL(request: HTTPRequest, baseURL: URL) -> URL? {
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

    init(allowedOrigins: [URL] = [], requireApiPath: Bool = true) {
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
        let effectiveOrigins: [URL]
        if !allowedOrigins.isEmpty {
            effectiveOrigins = allowedOrigins
        } else if let originalURL = task.originalRequest?.url {
            effectiveOrigins = [originalURL]
        } else {
            effectiveOrigins = []
        }
        let sanitized = Thi360RequestHeaders.sanitizeRedirectRequest(
            request,
            allowedOrigins: effectiveOrigins,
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
    let maxRequestInspectBytes: Int

    init(
        allowedOrigins: [URL] = [],
        buildInfo: AppBuildInfo = .current,
        apiErrorCodes: ApiErrorCodes = .shared,
        requireApiPath: Bool = true,
        maxErrorBodyBytes: Int = 65_536,
        maxRequestInspectBytes: Int = 1_048_576
    ) {
        self.allowedOrigins = allowedOrigins
        self.buildInfo = buildInfo
        self.apiErrorCodes = apiErrorCodes
        self.requireApiPath = requireApiPath
        self.maxErrorBodyBytes = maxErrorBodyBytes
        self.maxRequestInspectBytes = maxRequestInspectBytes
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

        if let resolvedURL = Thi360RequestHeaders.resolveRequestURL(request: mutableRequest, baseURL: baseURL) {
            try Thi360RequestHeaders.validateOutboundQueryParameters(in: resolvedURL)
        }

        let forwardedBody: HTTPBody?
        if let body,
           Self.isInspectableJSONRequest(request: mutableRequest, body: body, maxBytes: maxRequestInspectBytes)
        {
            let bodyData = try await Data(collecting: body, upTo: maxRequestInspectBytes)
            try Thi360RequestHeaders.validateOutboundJSONBody(bodyData)
            forwardedBody = HTTPBody(bodyData)
        } else {
            forwardedBody = body
        }

        let (response, responseBody) = try await next(mutableRequest, forwardedBody, baseURL)

        guard response.status.code >= 400, let responseBody else {
            return (response, responseBody)
        }

        return try await ApiErrorCodeMiddleware.inspectAndReplayErrorBody(
            response: response,
            responseBody: responseBody,
            apiErrorCodes: apiErrorCodes,
            maxInspectBytes: maxErrorBodyBytes,
            maxReplayBytes: max(maxErrorBodyBytes, 1_048_576)
        )
    }

    private static func isInspectableJSONRequest(
        request: HTTPRequest,
        body: HTTPBody,
        maxBytes: Int
    ) -> Bool {
        guard let contentType = request.headerFields[.contentType]?.lowercased(),
              contentType.contains("json")
        else {
            return false
        }
        guard case let .known(length) = body.length,
              length >= 0,
              length <= Int64(maxBytes)
        else {
            return false
        }
        return true
    }
}
