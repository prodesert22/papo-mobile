import Shared
import SwiftUI

/// A raiz, como o `PapoApp` do Compose: liga o bloqueio e mostra a tela de bloqueio ou o app desbloqueado.
struct RootView: View {
    let model: AppModel
    @ObservedObject var lockState: FlowValue<LockState?>
    @ObservedObject var dataWasWiped: FlowValue<Bool>

    var body: some View {
        Group {
            switch lockState.value {
            case let locked as LockStateLocked:
                LockView(lock: model.graph.lock, state: locked) { ShareInbox.reset(graph: model.graph) }
            case let unlocked as LockStateUnlocked:
                if let session = unlocked.session as? AppSession {
                    UnlockedView(graph: model.graph, session: session)
                }
            default:
                Brand.background.ignoresSafeArea()
            }
        }
        .tint(Brand.accent)
        .task { try? await model.graph.lock.start() }
        .alert(
            L("wiped_title"),
            isPresented: Binding(
                get: { dataWasWiped.value },
                set: { shown in if !shown { model.graph.lock.dismissWipedNotice() } }
            )
        ) {
            Button(L("action_close")) { model.graph.lock.dismissWipedNotice() }
        } message: {
            Text(L("wiped_body"))
        }
    }
}
