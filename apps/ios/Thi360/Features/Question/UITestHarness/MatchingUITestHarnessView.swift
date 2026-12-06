#if THI360_DEV
import SwiftUI
import notify

struct MatchingUITestHarnessView: View {
    private enum Interruption: String {
        case itemLock, deadline, takeover
    }

    let locale: AppLocale
    private let item: QuestionItem
    private let channel: String
    private let interruption: Interruption
    @State private var engine: EngineState
    @State private var saves = 0
    @State private var listener: Int32 = 0
    @State private var inspector = QuestionInspectionSink()
    @State private var waitForDrag = false

    init(locale: AppLocale) {
        self.locale = locale
        let environment = ProcessInfo.processInfo.environment
        guard let fixture = environment["matchingFixture"],
              let channel = environment["matchingChannel"],
              let interruption = Interruption(rawValue: environment["matchingInterruption"] ?? "")
        else { preconditionFailure("Missing matching UI test launch configuration") }
        self.channel = channel
        self.interruption = interruption

        let data = Data(fixture.utf8)
        do {
            let attempt = try MobileAPIClient.makeJSONDecoder().decode(Components.Schemas.AttemptStateResponse.self, from: data)
            guard let raw = attempt.parts?.first?.items?.first(where: { $0.questionType == .MATCHING }),
                  let id = raw.itemId
            else { preconditionFailure("The fixture needs an open part with a MATCHING item") }
            item = QuestionItemMapper.map(item: raw, body: QuestionItemMapper.extractBodies(fromAttemptStateData: data)[id])
            var state = EngineState.initial(isOnline: true)
            state.load = .loaded(value: (), stale: false)
            state.attempt = attempt
            state.session = .editing(sessionId: "matching-ui-test")
            state.answers[id] = LocalAnswer(value: nil, seq: 0, flagged: false, sync: .saved)
            _engine = State(initialValue: state)
        } catch {
            preconditionFailure("Invalid attempt fixture: \(error)")
        }
    }

    var body: some View {
        let mode = PlayerUI.make(state: engine, layout: .compact, local: PlayerLocalUI())
            .questionMode(for: item.id, answers: engine.answers)
        let answer = engine.answers[item.id]?.value
        let pairs = (answer?.matchingPairs ?? [:]).sorted { $0.key < $1.key }
            .map { "\($0.key)=\($0.value)" }.joined(separator: ",")

        VStack {
            Text(verbatim: "\(saves):\(pairs)")
                .accessibilityIdentifier("harness.match.saves")
            Text(verbatim: mode.isLocked ? interruption.rawValue : "answering")
                .accessibilityIdentifier("harness.match.mode")

            ScrollView {
                QuestionView(item: item, answer: answer, mode: mode, onAnswer: { value in
                    saves += 1
                    engine.answers[item.id]?.value = value
                }, locale: locale)
                .padding()
            }
            .environment(\.questionInspector, inspector)
        }
        .onAppear {
            // The old picker is modal. Deliver the player's interruption without dismissing it to tap a fixture button.
            let status = notify_register_dispatch(channel, &listener, .main) { _ in
                if ProcessInfo.processInfo.environment["matchingInterruptOnDrag"] == "1" {
                    waitForDrag = true
                } else {
                    interrupt()
                }
            }
            precondition(status == NOTIFY_STATUS_OK)
        }
        .task(id: waitForDrag) {
            guard waitForDrag else { return }
            while !Task.isCancelled {
                if inspector.nodes["question.\(item.id).match.dragPreview"] != nil {
                    notify_post(channel + ".dragging")
                    interrupt()
                    return
                }
                do { try await Task.sleep(for: .milliseconds(20)) } catch { return }
            }
        }
        .onChange(of: mode) { _, newMode in
            if newMode.isLocked { notify_post(channel + ".locked") }
        }
        .onDisappear { notify_cancel(listener) }
    }

    private func interrupt() {
        switch interruption {
        case .itemLock:
            engine.answers[item.id]?.sync = .locked
        case .deadline:
            DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(150)) {
                engine.attempt?.parts?[0].state = .CLOSED
            }
        case .takeover:
            engine.session = .evicted
        }
    }
}
#endif
