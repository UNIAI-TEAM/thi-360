import Foundation
import HTTPTypes
import OpenAPIRuntime

struct PlatformHeaderMiddleware: ClientMiddleware {
    static let field = HTTPField.Name("Thi360-Platform")!
    static let iosValue = "IOS"

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        var mutableRequest = request
        mutableRequest.headerFields[Self.field] = Self.iosValue
        return try await next(mutableRequest, body, baseURL)
    }
}

struct AcceptLanguageMiddleware: ClientMiddleware {
    private let localeProvider: @Sendable () async -> AppLocale

    init(localeProvider: @escaping @Sendable () async -> AppLocale) {
        self.localeProvider = localeProvider
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        var mutableRequest = request
        let locale = await localeProvider()
        mutableRequest.headerFields[.acceptLanguage] = locale.rawValue
        return try await next(mutableRequest, body, baseURL)
    }
}

struct NetworkLoggingMiddleware: ClientMiddleware {
    private let logger: RedactingAppLogger

    init(logger: RedactingAppLogger) {
        self.logger = logger
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        let method = request.method.rawValue
        let path = request.path ?? "/"
        let headers = request.headerFields.map { ($0.name.rawName, $0.value) }

        do {
            let (response, responseBody) = try await next(request, body, baseURL)
            logger.logHTTP(
                method: method,
                path: path,
                statusCode: response.status.code,
                headers: headers
            )
            return (response, responseBody)
        } catch {
            let safeErrorSummary: String
            switch MobileApiError.classify(error) {
            case let .api(statusCode, payload):
                safeErrorSummary = "api(\(statusCode):\(payload.code))"
            case let .network(code):
                safeErrorSummary = "network(\(code.rawValue))"
            case let .unexpectedResponse(statusCode):
                safeErrorSummary = "unexpected(\(statusCode))"
            }
            logger.logHTTP(
                method: method,
                path: path,
                headers: headers,
                errorDescription: safeErrorSummary
            )
            throw error
        }
    }
}

struct AuthBearerMiddleware: ClientMiddleware {
    static let publicOperationIDs: Set<String> = [
        Operations.mobileLogin.id,
        Operations.mobileRefresh.id,
        Operations.mobileLogout.id,
        Operations.mobileVerifyRegistration.id,
        Operations.startRegistration.id,
        Operations.resendRegistrationCode.id,
        Operations.forgotPassword.id,
        Operations.resetPasswordByToken.id
    ]

    private let tokenStore: any TokenStore
    private let refresher: TokenRefresher
    private let requiredAccount: String?

    init(tokenStore: any TokenStore, refresher: TokenRefresher, requiredAccount: String? = nil) {
        self.tokenStore = tokenStore
        self.refresher = refresher
        self.requiredAccount = requiredAccount
    }

    func bound(to account: String) -> Self {
        Self(tokenStore: tokenStore, refresher: refresher, requiredAccount: account)
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        guard !Self.publicOperationIDs.contains(operationID) else {
            return try await next(request, body, baseURL)
        }

        let bufferedBodyData: Data?
        if let body {
            let limit = operationID == Operations.putMySupportUpload.id ? 10 * 1024 * 1024 : 6_291_456
            bufferedBodyData = try await Data(collecting: body, upTo: limit)
        } else {
            bufferedBodyData = nil
        }

        let makeBody: () -> HTTPBody? = {
            bufferedBodyData.map { HTTPBody($0) }
        }

        let snapshot: SessionAuthSnapshot?
        if let existingSnapshot = PrincipalRequestContext.snapshot {
            snapshot = existingSnapshot
        } else {
            snapshot = try refresher.captureAuthSnapshot(using: tokenStore)
        }

        let initialTokens: SessionTokens?
        if let snapshot {
            initialTokens = snapshot.tokens
        } else {
            initialTokens = try tokenStore.read()
        }
        if let requiredAccount, initialTokens?.accountId != requiredAccount {
            throw CancellationError()
        }
        let sentBearerToken: String? = if let accessToken = initialTokens?.accessToken, !accessToken.isEmpty {
            accessToken
        } else {
            nil
        }
        var authedRequest = request
        if let sentBearerToken {
            authedRequest.headerFields[.authorization] = "Bearer \(sentBearerToken)"
        }

        let (response, responseBody) = try await next(authedRequest, makeBody(), baseURL)
        guard response.status.code == 401,
              operationID != Operations.deleteMyAccount.id,
              let failedAccessToken = sentBearerToken
        else {
            return (response, responseBody)
        }

        if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
            throw CancellationError()
        }

        let refreshedTokens: SessionTokens
        do {
            refreshedTokens = try await PrincipalRequestContext.$snapshot.withValue(snapshot) {
                try await refresher.refreshIfNeeded(failedAccessToken: failedAccessToken)
            }
        } catch PrincipalError.staleSessionEpoch {
            throw CancellationError()
        }

        if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
            throw CancellationError()
        }
        if let requiredAccount, refreshedTokens.accountId != requiredAccount {
            throw CancellationError()
        }

        var retryRequest = request
        retryRequest.headerFields[.authorization] = "Bearer \(refreshedTokens.accessToken)"
        let (retryResponse, retryBody) = try await next(retryRequest, makeBody(), baseURL)
        if retryResponse.status.code == 401 {
            if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
                throw CancellationError()
            }
            await PrincipalRequestContext.$snapshot.withValue(snapshot) {
                await refresher.handleUnrecoverableUnauthorized(accessToken: refreshedTokens.accessToken)
            }
        }
        return (retryResponse, retryBody)
    }
}

struct RetryAfterMiddleware: ClientMiddleware {
    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        let (response, responseBody) = try await next(request, body, baseURL)
        guard response.status.code >= 400,
              let headerSeconds = RetryAfter.parseSeconds(from: response.headerFields)
        else {
            return (response, responseBody)
        }

        let collectedData: Data
        if let responseBody {
            collectedData = (try? await Data(collecting: responseBody, upTo: 65_536)) ?? Data()
        } else {
            collectedData = Data()
        }

        if !collectedData.isEmpty,
           var jsonObject = (try? JSONSerialization.jsonObject(with: collectedData)) as? [String: Any]
        {
            jsonObject["retryAfter"] = headerSeconds
            if let merged = try? JSONSerialization.data(withJSONObject: jsonObject) {
                return (response, HTTPBody(merged))
            }
            return (response, HTTPBody(collectedData))
        }

        if response.status.code == 429 {
            let synthetic: [String: Any] = [
                "code": "RATE_LIMITED",
                "message": "",
                "fieldErrors": [],
                "traceId": "",
                "retryAfter": headerSeconds
            ]
            if let data = try? JSONSerialization.data(withJSONObject: synthetic) {
                return (response, HTTPBody(data))
            }
        }

        return (response, collectedData.isEmpty ? nil : HTTPBody(collectedData))
    }
}

struct ApiErrorCodeMiddleware: ClientMiddleware {
    private static let contentEncodingField = HTTPField.Name("Content-Encoding")!

    let apiErrorCodes: ApiErrorCodes
    let maxInspectBytes: Int
    let maxReplayBytes: Int

    init(
        apiErrorCodes: ApiErrorCodes = .shared,
        maxInspectBytes: Int = 65_536,
        maxReplayBytes: Int = 1_048_576
    ) {
        self.apiErrorCodes = apiErrorCodes
        self.maxInspectBytes = maxInspectBytes
        self.maxReplayBytes = maxReplayBytes
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        let (response, responseBody) = try await next(request, body, baseURL)
        guard response.status.code >= 400, let responseBody else {
            return (response, responseBody)
        }
        return try await Self.inspectAndReplayErrorBody(
            response: response,
            responseBody: responseBody,
            apiErrorCodes: apiErrorCodes,
            maxInspectBytes: maxInspectBytes,
            maxReplayBytes: maxReplayBytes
        )
    }

    static func inspectAndReplayErrorBody(
        response: HTTPResponse,
        responseBody: HTTPBody,
        apiErrorCodes: ApiErrorCodes,
        maxInspectBytes: Int = 65_536,
        maxReplayBytes: Int = 1_048_576
    ) async throws -> (HTTPResponse, HTTPBody?) {
        var collected = Data()
        var exceededReplayLimit = false
        for try await chunk in responseBody {
            if collected.count + chunk.count <= maxReplayBytes {
                collected.append(contentsOf: chunk)
            } else {
                let remaining = maxReplayBytes - collected.count
                if remaining > 0 {
                    collected.append(contentsOf: chunk.prefix(remaining))
                }
                exceededReplayLimit = true
                break
            }
        }

        if !exceededReplayLimit && collected.count <= maxInspectBytes {
            let contentEncoding = response.headerFields[Self.contentEncodingField]
            apiErrorCodes.publishErrorBody(collected, contentEncoding: contentEncoding)
        }

        return (response, collected.isEmpty ? nil : HTTPBody(collected))
    }
}
