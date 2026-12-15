import Compression
import Foundation

final class ApiErrorCodes: @unchecked Sendable {
    static let shared = ApiErrorCodes()

    private static let maxDecompressedBytes = 65_536

    private struct ErrorCodeEnvelope: Decodable {
        let code: String
    }

    private let lock = NSLock()
    private var continuations: [UUID: AsyncStream<String>.Continuation] = [:]

    init() {}

    func stream() -> AsyncStream<String> {
        let id = UUID()
        return AsyncStream { continuation in
            lock.lock()
            continuations[id] = continuation
            lock.unlock()

            continuation.onTermination = { [weak self] _ in
                self?.removeContinuation(id: id)
            }
        }
    }

    func publish(_ code: String) {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }

        let targets: [AsyncStream<String>.Continuation] = {
            lock.lock()
            defer { lock.unlock() }
            return Array(continuations.values)
        }()
        for continuation in targets {
            continuation.yield(trimmed)
        }
    }

    @discardableResult
    func publishErrorBody(_ data: Data, contentEncoding: String? = nil) -> String? {
        guard !data.isEmpty, data.count <= Self.maxDecompressedBytes else {
            return nil
        }
        // URLSession transparently decompresses gzip/deflate/br while keeping Content-Encoding; try plain JSON first.
        if let code = Self.extractCode(fromJSON: data) {
            publish(code)
            return code
        }
        guard let decodedData = Self.decompressPayloadData(data, contentEncoding: contentEncoding),
              let code = Self.extractCode(fromJSON: decodedData)
        else {
            return nil
        }
        publish(code)
        return code
    }

    private func removeContinuation(id: UUID) {
        lock.lock()
        continuations.removeValue(forKey: id)
        lock.unlock()
    }

    private static func extractCode(fromJSON data: Data) -> String? {
        guard let envelope = try? JSONDecoder().decode(ErrorCodeEnvelope.self, from: data) else {
            return nil
        }
        let trimmed = envelope.code.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func decompressPayloadData(_ data: Data, contentEncoding: String?) -> Data? {
        let normalizedEncoding = contentEncoding?
            .split(separator: ",")
            .last?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()

        let hasGzipMagic = data.count >= 2 && data[data.startIndex] == 0x1F && data[data.index(after: data.startIndex)] == 0x8B

        if normalizedEncoding == "gzip" || normalizedEncoding == "x-gzip" || (normalizedEncoding == nil && hasGzipMagic) {
            return gunzip(data, maxOutputBytes: maxDecompressedBytes)
        }
        if normalizedEncoding == "deflate" {
            if let zlibDecoded = inflateZlib(data, maxOutputBytes: maxDecompressedBytes) {
                return zlibDecoded
            }
            return inflateRawDeflate(data, maxOutputBytes: maxDecompressedBytes)
        }
        return nil
    }

    private static func gunzip(_ data: Data, maxOutputBytes: Int) -> Data? {
        let bytes = [UInt8](data)
        guard bytes.count >= 18, bytes[0] == 0x1F, bytes[1] == 0x8B, bytes[2] == 0x08 else {
            return nil
        }
        let flags = bytes[3]
        var offset = 10

        if (flags & 0x04) != 0 {
            guard offset + 2 <= bytes.count else { return nil }
            let extraLength = Int(bytes[offset]) | (Int(bytes[offset + 1]) << 8)
            offset += 2 + extraLength
        }
        if (flags & 0x08) != 0 {
            while offset < bytes.count && bytes[offset] != 0 {
                offset += 1
            }
            offset += 1
        }
        if (flags & 0x10) != 0 {
            while offset < bytes.count && bytes[offset] != 0 {
                offset += 1
            }
            offset += 1
        }
        if (flags & 0x02) != 0 {
            offset += 2
        }

        let trailerLength = 8
        guard offset < bytes.count - trailerLength else { return nil }
        let rawDeflate = Data(bytes[offset..<(bytes.count - trailerLength)])
        return inflateRawDeflate(rawDeflate, maxOutputBytes: maxOutputBytes)
    }

    private static func inflateZlib(_ data: Data, maxOutputBytes: Int) -> Data? {
        let bytes = [UInt8](data)
        guard bytes.count >= 6 else { return nil }
        let cmf = bytes[0]
        let flg = bytes[1]
        guard (cmf & 0x0F) == 8, ((Int(cmf) << 8) + Int(flg)) % 31 == 0 else {
            return nil
        }
        let hasDict = (flg & 0x20) != 0
        let headerLength = hasDict ? 6 : 2
        let trailerLength = 4
        guard headerLength < bytes.count - trailerLength else { return nil }
        let rawDeflate = Data(bytes[headerLength..<(bytes.count - trailerLength)])
        return inflateRawDeflate(rawDeflate, maxOutputBytes: maxOutputBytes)
    }

    private static func inflateRawDeflate(_ data: Data, maxOutputBytes: Int) -> Data? {
        guard !data.isEmpty else { return nil }
        let dummySrc = UnsafePointer<UInt8>(bitPattern: 1)!
        let dummyDst = UnsafeMutablePointer<UInt8>(bitPattern: 1)!
        var stream = compression_stream(
            dst_ptr: dummyDst,
            dst_size: 0,
            src_ptr: dummySrc,
            src_size: 0,
            state: nil
        )
        let initStatus = compression_stream_init(&stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB)
        guard initStatus == COMPRESSION_STATUS_OK else { return nil }
        defer { compression_stream_destroy(&stream) }

        let chunkSize = 4_096
        var output = Data()
        var outBuffer = [UInt8](repeating: 0, count: chunkSize)

        let succeeded = data.withUnsafeBytes { rawBuffer -> Bool in
            guard let baseAddress = rawBuffer.bindMemory(to: UInt8.self).baseAddress else {
                return false
            }
            stream.src_ptr = baseAddress
            stream.src_size = rawBuffer.count

            while true {
                let status: compression_status = outBuffer.withUnsafeMutableBytes { outRaw in
                    let dstBase = outRaw.bindMemory(to: UInt8.self).baseAddress!
                    stream.dst_ptr = dstBase
                    stream.dst_size = chunkSize
                    return compression_stream_process(&stream, Int32(COMPRESSION_STREAM_FINALIZE.rawValue))
                }

                let produced = chunkSize - stream.dst_size
                if produced > 0 {
                    if output.count + produced > maxOutputBytes {
                        return false
                    }
                    output.append(contentsOf: outBuffer[0..<produced])
                }

                switch status {
                case COMPRESSION_STATUS_END:
                    return true
                case COMPRESSION_STATUS_OK:
                    if produced == 0 && stream.src_size == 0 {
                        return false
                    }
                default:
                    return false
                }
            }
        }
        return succeeded ? output : nil
    }
}
