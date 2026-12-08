import Foundation
import Observation

@MainActor @Observable
final class SupportFilePreview {
    struct Item: Identifiable {
        let id: UUID  // identifies this presentation, including repeat opens of the same file
        let fileID: UUID
        let content: SupportSelection
    }

    private(set) var item: Item?
    private(set) var failed = false
    @ObservationIgnored private var choice: UUID?
    @ObservationIgnored private var pending: Task<Void, Never>?

    @discardableResult
    func open(_ fileID: UUID, isCurrent: @escaping @MainActor () -> Bool,
              load: @escaping @MainActor (UUID) async throws -> SupportSelection) -> Task<Void, Never> {
        close()
        let request = UUID()
        choice = request
        let task = Task { @MainActor in
            defer { if choice == request { pending = nil } }
            guard choice == request, isCurrent() else { return }
            do {
                let content = try await load(fileID)
                guard choice == request, !Task.isCancelled, isCurrent() else { return }
                item = Item(id: request, fileID: fileID, content: content)
            } catch {
                guard choice == request, !Task.isCancelled, isCurrent() else { return }
                failed = true
            }
        }
        pending = task
        return task
    }

    func close() {
        choice = nil
        pending?.cancel()
        pending = nil
        item = nil
        failed = false
    }

    func revoked(_ presentation: UUID) {
        guard item?.id == presentation else { return }
        close()
        failed = true
    }
}
