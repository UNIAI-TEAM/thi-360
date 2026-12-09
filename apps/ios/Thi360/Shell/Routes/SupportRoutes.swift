import Foundation
import SwiftUI

enum SupportScreen: Hashable, Sendable {
    case list
    case compose(SupportSource?, UUID?)
    case detail(UUID)

    static func aiFeedback(outputId: UUID) -> SupportScreen {
        .compose(SupportSource(kind: .ai, id: outputId), nil)
    }

    var logicalName: String {
        switch self { case .list: "account/support"; case .compose: "account/support/new"; case .detail: "account/support/detail" }
    }
}

struct SupportServices {
    let owner: String
    let store: AccountScopedStore
    let gateway: SupportGateway
    let outbox: SupportOutbox

    init(owner: String, store: AccountScopedStore, client: MobileAPIClient) {
        self.owner = owner
        self.store = store
        let gateway = SupportGateway(client: client.makeSupportClient(account: owner))
        self.gateway = gateway
        outbox = SupportOutbox(owner: owner, storage: AccountSupportStorage(store: store), service: gateway)
    }
}

enum SupportStrings {
    static func text(_ key: String, _ locale: AppLocale) -> String {
        AppStrings.text(key, table: "Support", locale: locale)
    }
}

struct SupportRouteView: View {
    let screen: SupportScreen
    @Bindable var router: AppRouter
    let locale: AppLocale
    @Environment(\.sessionStore) private var session
    @Environment(\.scenePhase) private var scene
    @State private var services: SupportServices?
    @State private var checked = false

    var body: some View {
        Group {
            if let session, session.state == .active, let services,
               services.owner == session.currentAccountId {
                Group {
                    switch screen {
                    case .list:
                        SupportInbox(gateway: services.gateway, locale: locale, open: router.openSupport)
                    case let .compose(source, parent):
                        SupportEditor(services: services, target: .newTicket(source: source, related: parent), source: source, related: parent,
                                      locale: locale, onRecorded: { router.openSupport(.detail($0.ticketID)) })
                    case let .detail(id):
                        SupportConversation(id: id, services: services, locale: locale, open: router.openSupport)
                    }
                }.id(services.owner)
            } else if !checked && session?.state == .active {
                ProgressView()
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    Text(SupportStrings.text("support.contact", locale)).font(.headline)
                    let c = AppEnvironment.current.supportContact
                    if c.isEmpty { Text(c.pendingMessage(locale: locale)) }
                    else { ForEach([c.email,c.phone,c.hours].filter { !$0.isEmpty }, id: \.self) { Text(verbatim: $0) } }
                }.padding().accessibilityElement(children:.contain).accessibilityIdentifier("support.contact")
            }
        }
        .navigationTitle(SupportStrings.text("support.title", locale))
        .task(id: [session?.currentAccountId ?? "", session?.state == .active ? "active" : "closed", scene == .active ? "visible" : "hidden"]) {
            guard let session, let candidate = session.currentSupportServices() else { services = nil; checked = true; return }
            if services?.outbox !== candidate.outbox { services = nil; checked = false }
            // Leaving the foreground only pauses the check; the open editor keeps its unsaved text.
            guard scene == .active else { return }
            repeat {
                let allowed: Bool?
                do { allowed = try await candidate.gateway.intakeAllowed() } catch { allowed = nil }
                guard !Task.isCancelled, session.state == .active, session.currentAccountId == candidate.owner else { return }
                services = Self.admitted(current: services, candidate: candidate, allowed: allowed, decided: checked)
                checked = true
                do { try await Task.sleep(for: .seconds(15)) } catch { return }
            } while !Task.isCancelled
        }
    }

    /// Only a definite answer changes the channel. A failed check keeps the last decision; before any decision
    /// it opens the inbox, which shows its own offline state. Each send checks intake again before dispatching.
    nonisolated static func admitted<T>(current: T?, candidate: T, allowed: Bool?, decided: Bool) -> T? {
        switch allowed {
        case false?: return nil
        case true?: return candidate
        case nil: return decided ? current : candidate
        }
    }
}
