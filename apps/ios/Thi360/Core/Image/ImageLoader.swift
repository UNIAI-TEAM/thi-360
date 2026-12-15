import Foundation
import HTTPTypes
import OpenAPIRuntime
import SwiftUI
import UIKit

enum ImageLoaderError: Error, Equatable {
    case invalidURL
    case httpStatus(Int)
    case invalidImageData
}

protocol ImageDataFetching: Sendable {
    func fetch(_ request: URLRequest) async throws -> (Data, Int)
}

final class URLSessionImageDataFetcher: ImageDataFetching, @unchecked Sendable {
    private let session: URLSession

    init(session: URLSession? = nil, allowedOrigins: [URL] = []) {
        if let session {
            self.session = session
        } else {
            let config = URLSessionConfiguration.ephemeral
            config.urlCache = URLCache(memoryCapacity: 0, diskCapacity: 0)
            config.requestCachePolicy = .reloadIgnoringLocalCacheData
            config.httpCookieStorage = nil
            config.httpShouldSetCookies = false
            self.session = URLSession(
                configuration: config,
                delegate: Thi360RedirectDelegate(allowedOrigins: allowedOrigins, requireApiPath: true),
                delegateQueue: nil
            )
        }
    }

    func fetch(_ request: URLRequest) async throws -> (Data, Int) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw ImageLoaderError.httpStatus(0)
        }
        return (data, http.statusCode)
    }
}

struct ClientTransportImageDataFetcher: ImageDataFetching {
    private let transport: any ClientTransport

    init(transport: any ClientTransport) {
        self.transport = transport
    }

    func fetch(_ request: URLRequest) async throws -> (Data, Int) {
        guard let url = request.url,
              let scheme = url.scheme,
              let host = url.host
        else {
            throw ImageLoaderError.invalidURL
        }
        var baseComponents = URLComponents()
        baseComponents.scheme = scheme
        baseComponents.host = host
        baseComponents.port = url.port
        guard let baseURL = baseComponents.url else {
            throw ImageLoaderError.invalidURL
        }

        let pathWithQuery: String
        if let query = url.query, !query.isEmpty {
            pathWithQuery = "\(url.path)?\(query)"
        } else {
            pathWithQuery = url.path
        }

        var fields = HTTPFields()
        for (key, value) in request.allHTTPHeaderFields ?? [:] {
            if let name = HTTPField.Name(key) {
                fields[name] = value
            }
        }
        let httpRequest = HTTPRequest(
            method: .get,
            scheme: scheme,
            authority: host,
            path: pathWithQuery,
            headerFields: fields
        )
        let (response, body) = try await transport.send(
            httpRequest,
            body: nil,
            baseURL: baseURL,
            operationID: "imageLoaderFetch"
        )
        let data: Data
        if let body {
            data = try await Data(collecting: body, upTo: 10 * 1024 * 1024)
        } else {
            data = Data()
        }
        return (data, response.status.code)
    }
}

private final class CachedImageEntry {
    let image: UIImage
    let sessionEpoch: UInt64?

    init(image: UIImage, sessionEpoch: UInt64?) {
        self.image = image
        self.sessionEpoch = sessionEpoch
    }
}

final class ImageLoader: SessionCleanupParticipant, @unchecked Sendable {
    let id = "core.imageLoader"
    let apiBaseURL: URL

    private let tokenStore: any TokenStore
    private let refresher: TokenRefresher?
    private let fetcher: any ImageDataFetching
    private let buildInfo: AppBuildInfo
    private let apiErrorCodes: ApiErrorCodes
    private let cacheLock = NSLock()
    private let authenticatedCache = NSCache<NSString, CachedImageEntry>()
    private let publicCache = NSCache<NSString, UIImage>()
    private var lastAuthenticatedEpoch: UInt64?

    init(
        apiBaseURL: URL,
        tokenStore: any TokenStore,
        refresher: TokenRefresher? = nil,
        fetcher: (any ImageDataFetching)? = nil,
        buildInfo: AppBuildInfo = .current,
        apiErrorCodes: ApiErrorCodes = .shared,
        maxCachedImages: Int = 100
    ) {
        self.apiBaseURL = apiBaseURL
        self.tokenStore = tokenStore
        self.refresher = refresher
        self.fetcher = fetcher ?? URLSessionImageDataFetcher(allowedOrigins: [apiBaseURL])
        self.buildInfo = buildInfo
        self.apiErrorCodes = apiErrorCodes
        self.authenticatedCache.countLimit = maxCachedImages
        self.publicCache.countLimit = maxCachedImages
    }

    func resolveURL(_ rawURL: String) -> URL? {
        let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if trimmed.hasPrefix("/") {
            return URL(string: trimmed, relativeTo: apiBaseURL)?.absoluteURL
        }
        return URL(string: trimmed)
    }

    func shouldAttachBearer(for url: URL) -> Bool {
        guard let targetScheme = url.scheme?.lowercased(),
              let apiScheme = apiBaseURL.scheme?.lowercased(),
              targetScheme == apiScheme,
              let targetHost = url.host?.lowercased(),
              let apiHost = apiBaseURL.host?.lowercased(),
              targetHost == apiHost
        else {
            return false
        }
        let targetPort = url.port ?? Self.defaultPort(for: url.scheme)
        let apiPort = apiBaseURL.port ?? Self.defaultPort(for: apiBaseURL.scheme)
        guard targetPort == apiPort else {
            return false
        }
        if url.path.hasPrefix("/api/v1/public/") {
            return false
        }
        return true
    }

    func cachedImage(for url: URL) -> UIImage? {
        let cacheKey = url.absoluteString as NSString
        return cacheLock.withLock {
            if let image = cachedAuthenticatedImageLocked(forKey: cacheKey) {
                return image
            }
            return publicCache.object(forKey: cacheKey)
        }
    }

    func loadImage(from rawURL: String, authenticated: Bool = true) async throws -> UIImage {
        guard let url = resolveURL(rawURL) else {
            throw ImageLoaderError.invalidURL
        }
        return try await loadImage(from: url, authenticated: authenticated)
    }

    func loadImage(from url: URL, authenticated: Bool = true) async throws -> UIImage {
        let cacheKey = url.absoluteString as NSString
        let attachBearer = authenticated && shouldAttachBearer(for: url)
        if let cached = cachedImage(forKey: cacheKey, authenticated: attachBearer) {
            return cached
        }

        let snapshot: SessionAuthSnapshot?
        let initialTokens: SessionTokens?
        var skipAuthenticatedCacheWrite = false
        if attachBearer {
            if let refresher {
                do {
                    if let captured = try refresher.captureAuthSnapshot(using: tokenStore) {
                        snapshot = captured
                        initialTokens = captured.tokens
                    } else {
                        snapshot = nil
                        initialTokens = try? tokenStore.read()
                    }
                } catch {
                    snapshot = nil
                    initialTokens = nil
                    skipAuthenticatedCacheWrite = true
                }
            } else {
                snapshot = nil
                initialTokens = try? tokenStore.read()
            }
        } else {
            snapshot = nil
            initialTokens = nil
        }

        let sentBearerToken: String? = if let accessToken = initialTokens?.accessToken, !accessToken.isEmpty {
            accessToken
        } else {
            nil
        }

        let (data, statusCode) = try await fetchData(url: url, bearerToken: sentBearerToken)
        if statusCode == 401, attachBearer, let refresher, let failedToken = sentBearerToken {
            if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
                throw CancellationError()
            }

            let refreshed: SessionTokens
            do {
                refreshed = try await PrincipalRequestContext.$snapshot.withValue(snapshot) {
                    try await refresher.refreshIfNeeded(failedAccessToken: failedToken)
                }
            } catch PrincipalError.staleSessionEpoch {
                throw CancellationError()
            }

            if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
                throw CancellationError()
            }

            let (retryData, retryStatus) = try await fetchData(url: url, bearerToken: refreshed.accessToken)
            if let snapshot, !refresher.isAuthSnapshotCurrent(snapshot) {
                throw CancellationError()
            }
            guard retryStatus == 200 else {
                if retryStatus >= 400 {
                    publishApiErrorBodyIfAllowed(retryData, for: url)
                }
                if retryStatus == 401 {
                    await PrincipalRequestContext.$snapshot.withValue(snapshot) {
                        await refresher.handleUnrecoverableUnauthorized(accessToken: refreshed.accessToken)
                    }
                }
                throw ImageLoaderError.httpStatus(retryStatus)
            }
            guard let image = UIImage(data: retryData) else {
                throw ImageLoaderError.invalidImageData
            }
            try storeAuthenticatedImage(image, forKey: cacheKey, snapshot: snapshot)
            return image
        }

        if let snapshot, let refresher, !refresher.isAuthSnapshotCurrent(snapshot) {
            throw CancellationError()
        }

        guard statusCode == 200 else {
            if statusCode >= 400 {
                publishApiErrorBodyIfAllowed(data, for: url)
            }
            throw ImageLoaderError.httpStatus(statusCode)
        }
        guard let image = UIImage(data: data) else {
            throw ImageLoaderError.invalidImageData
        }
        if attachBearer {
            if !skipAuthenticatedCacheWrite {
                try storeAuthenticatedImage(image, forKey: cacheKey, snapshot: snapshot)
            }
        } else {
            cacheLock.withLock {
                publicCache.setObject(image, forKey: cacheKey)
            }
        }
        return image
    }

    func clearMemoryCache() {
        cacheLock.withLock {
            authenticatedCache.removeAllObjects()
            lastAuthenticatedEpoch = nil
        }
    }

    func onLogout(accountId: String) async throws {
        clearMemoryCache()
    }

    private func cachedImage(forKey cacheKey: NSString, authenticated: Bool) -> UIImage? {
        cacheLock.withLock {
            if authenticated {
                return cachedAuthenticatedImageLocked(forKey: cacheKey)
            }
            return publicCache.object(forKey: cacheKey)
        }
    }

    private func cachedAuthenticatedImageLocked(forKey cacheKey: NSString) -> UIImage? {
        guard let entry = authenticatedCache.object(forKey: cacheKey) else {
            return nil
        }
        if let epoch = entry.sessionEpoch,
           let refresher,
           !refresher.isAuthSnapshotCurrent(SessionAuthSnapshot(epoch: epoch, tokens: nil))
        {
            authenticatedCache.removeAllObjects()
            lastAuthenticatedEpoch = nil
            return nil
        }
        return entry.image
    }

    private func storeAuthenticatedImage(
        _ image: UIImage,
        forKey cacheKey: NSString,
        snapshot: SessionAuthSnapshot?
    ) throws {
        try cacheLock.withLock {
            if let snapshot, let refresher {
                guard refresher.isAuthSnapshotCurrent(snapshot) else {
                    throw CancellationError()
                }
                if lastAuthenticatedEpoch != snapshot.epoch {
                    authenticatedCache.removeAllObjects()
                    lastAuthenticatedEpoch = snapshot.epoch
                }
                authenticatedCache.setObject(
                    CachedImageEntry(image: image, sessionEpoch: snapshot.epoch),
                    forKey: cacheKey
                )
            } else {
                authenticatedCache.setObject(
                    CachedImageEntry(image: image, sessionEpoch: nil),
                    forKey: cacheKey
                )
            }
        }
    }

    private func publishApiErrorBodyIfAllowed(_ data: Data, for url: URL) {
        guard Thi360RequestHeaders.shouldAttachHeaders(
            to: url,
            allowedOrigins: [apiBaseURL],
            requireApiPath: true
        ) else {
            return
        }
        apiErrorCodes.publishErrorBody(data)
    }

    private func fetchData(url: URL, bearerToken: String?) async throws -> (Data, Int) {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        Thi360RequestHeaders.apply(
            to: &request,
            allowedOrigins: [apiBaseURL],
            requireApiPath: true,
            buildInfo: buildInfo
        )
        if let bearerToken, !bearerToken.isEmpty {
            request.setValue("Bearer \(bearerToken)", forHTTPHeaderField: "Authorization")
        }
        return try await fetcher.fetch(request)
    }

    private static func defaultPort(for scheme: String?) -> Int {
        switch scheme?.lowercased() {
        case "https": 443
        case "http": 80
        default: -1
        }
    }
}

private struct ImageLoaderEnvironmentKey: EnvironmentKey {
    static let defaultValue: ImageLoader? = nil
}

extension EnvironmentValues {
    var imageLoader: ImageLoader? {
        get { self[ImageLoaderEnvironmentKey.self] }
        set { self[ImageLoaderEnvironmentKey.self] = newValue }
    }
}
