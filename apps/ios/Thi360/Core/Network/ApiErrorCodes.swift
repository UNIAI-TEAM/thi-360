import Foundation

final class ApiErrorCodes: @unchecked Sendable {
    static let shared = ApiErrorCodes()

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
    func publishErrorBody(_ data: Data) -> String? {
        guard !data.isEmpty,
              let envelope = try? JSONDecoder().decode(ErrorCodeEnvelope.self, from: data)
        else {
            return nil
        }
        let trimmed = envelope.code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        publish(trimmed)
        return trimmed
    }

    private func removeContinuation(id: UUID) {
        lock.lock()
        continuations.removeValue(forKey: id)
        lock.unlock()
    }
}
