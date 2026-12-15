import Foundation
import OpenAPIRuntime

enum SSEParser {
    private struct KeyPayload: Decodable {
        let key: String?
    }

    static func frames(from body: HTTPBody) -> AsyncThrowingStream<SseFrame, Error> {
        AsyncThrowingStream { continuation in
            let readerTask = Task {
                var parser = IncrementalLineParser()
                do {
                    for try await chunk in body {
                        try Task.checkCancellation()
                        for frame in parser.append(chunk) {
                            continuation.yield(frame)
                        }
                    }
                    if let trailing = parser.finish() {
                        continuation.yield(trailing)
                    }
                    continuation.finish()
                } catch is CancellationError {
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in
                readerTask.cancel()
            }
        }
    }

    static func parseDataPayload(_ rawData: String) -> String? {
        let trimmed = rawData.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let data = trimmed.data(using: .utf8) else {
            return nil
        }
        guard let decoded = try? JSONDecoder().decode(KeyPayload.self, from: data),
              let rawKey = decoded.key?.trimmingCharacters(in: .whitespacesAndNewlines),
              !rawKey.isEmpty
        else {
            return nil
        }
        return rawKey
    }

    struct IncrementalLineParser {
        private var lineBuffer: [UInt8] = []
        private var lastWasCR = false
        private var currentEvent: String?
        private var dataLines: [String] = []

        mutating func append<S: Sequence>(_ bytes: S) -> [SseFrame] where S.Element == UInt8 {
            var emitted: [SseFrame] = []
            for byte in bytes {
                if lastWasCR {
                    lastWasCR = false
                    if byte == 0x0A {
                        continue
                    }
                }
                if byte == 0x0D {
                    lastWasCR = true
                    if let frame = flushLine() {
                        emitted.append(frame)
                    }
                } else if byte == 0x0A {
                    if let frame = flushLine() {
                        emitted.append(frame)
                    }
                } else {
                    lineBuffer.append(byte)
                }
            }
            return emitted
        }

        mutating func finish() -> SseFrame? {
            if !lineBuffer.isEmpty {
                _ = flushLine()
            }
            return dispatchCurrentEvent()
        }

        private mutating func flushLine() -> SseFrame? {
            let line = String(decoding: lineBuffer, as: UTF8.self)
            lineBuffer.removeAll(keepingCapacity: true)

            if line.isEmpty {
                return dispatchCurrentEvent()
            }
            if line.hasPrefix(":") {
                return nil
            }

            let field: String
            let value: String
            if let colonIndex = line.firstIndex(of: ":") {
                field = String(line[..<colonIndex])
                var afterColon = line.index(after: colonIndex)
                if afterColon < line.endIndex, line[afterColon] == " " {
                    afterColon = line.index(after: afterColon)
                }
                value = String(line[afterColon...])
            } else {
                field = line
                value = ""
            }

            switch field {
            case "event":
                currentEvent = value
            case "data":
                dataLines.append(value)
            default:
                break
            }
            return nil
        }

        private mutating func dispatchCurrentEvent() -> SseFrame? {
            defer {
                currentEvent = nil
                dataLines.removeAll(keepingCapacity: true)
            }
            guard let rawEvent = currentEvent?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !rawEvent.isEmpty
            else {
                return nil
            }
            let joinedData = dataLines.joined(separator: "\n")
            let key = SSEParser.parseDataPayload(joinedData)
            return SseFrame(event: rawEvent, key: key)
        }
    }
}
