import Foundation

/// Read exactly one document returned by the system picker. Never enumerate its parent.
struct SupportSelection: Sendable {
    let media: SupportMedia
    let data: Data

    static func read(_ url: URL) throws -> Self {
        guard url.isFileURL else { throw SupportFailure.invalidIntent }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let values = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true,
              let size = values.fileSize, (1...SupportMedia.maxBytes).contains(size) else {
            throw SupportFailure.invalidIntent
        }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var data = Data()
        while data.count <= SupportMedia.maxBytes {
            let limit = min(65_536, SupportMedia.maxBytes + 1 - data.count)
            guard let chunk = try handle.read(upToCount: limit), !chunk.isEmpty else { break }
            data.append(chunk)
        }
        return try Self(media: SupportMedia.inspect(bytes: data, extension: url.pathExtension), data: data)
    }
}
