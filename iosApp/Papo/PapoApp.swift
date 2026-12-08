import Shared
import SwiftUI

@main
struct PapoApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView(model: model, lockState: model.lockState, dataWasWiped: model.dataWasWiped)
                // "Compartilhar com o Papo": a extensão deixou os itens no App Group e abriu o app por este endereço.
                .onOpenURL { url in
                    if ShareInbox.handles(url) { ShareInbox.receive(into: model.graph, url: url) }
                }
                .overlay {
                    SecureCover(active: phase == .active, lockEnabled: model.lockEnabled, secureScreen: model.secureScreen)
                }
                // A janela só existe depois do primeiro desenho: o modo do tema (claro, escuro) vale a partir daí.
                .onAppear { ThemeRuntime.refresh() }
                // O aviso de versão nova, com o limite de uma verificação por hora do Android.
                .onChange(of: phase) { _, now in
                    if now == .active { IosUpdates.shared.onForeground(graph: model.graph) }
                    // Sobras de cópias temporárias de vídeo (regra 8, exceção do iOS) saem quando o app vai para o fundo,
                    // que é quando ele bloqueia.
                    if now == .background { TemporaryMedia.sweep() }
                }
        }
        .onChange(of: phase) { _, next in
            switch next {
            case .active:
                model.graph.onForeground()
                // A extensão que não conseguiu abrir o app deixa o pedido esperando: ele é lido na volta.
                ShareInbox.receive(into: model.graph)
            case .background: model.graph.onBackground()
            default: break
            }
        }
    }
}

/// O grafo do app (dono pela vida do processo, como o `PapoApplication` do Android) e o que a raiz observa nele.
@MainActor
final class AppModel: ObservableObject {
    let graph: AppGraph
    let lockState: FlowValue<LockState?>
    let lockEnabled: FlowValue<Bool>
    let secureScreen: FlowValue<Bool?>
    let dataWasWiped: FlowValue<Bool>
    private let networkWatcher: NetworkWatcher
    /// O tema do app: cada mudança vai para as cores das telas (`ThemeRuntime`).
    private var themeSubscription: FlowSubscription?
    /// O bloqueio: ao travar, as sobras do compartilhamento saem do App Group.
    private var lockSubscription: FlowSubscription?

    init() {
        let info = Bundle.main.infoDictionary ?? [:]
        let network = IosNetworkMonitor()
        #if DEBUG
            let debuggable = true
        #else
            let debuggable = false
        #endif
        graph = IosPlatform.shared.createGraph(
            aesGcm: CryptoKitAesGcm(),
            vault: KeychainVault(),
            versionName: info["CFBundleShortVersionString"] as? String ?? "",
            versionCode: Int64(info["CFBundleVersion"] as? String ?? "") ?? 0,
            debuggable: debuggable,
            libraryDefinitions: { nil },
            audioOutputs: { AVAudioOutput() },
            opusDecoder: OpusWavDecoder(),
            network: network,
            microphone: MicrophoneRecorder(),
            voiceClipPlayers: ClipPlayers(),
            notifications: LocalNotificationCenter(),
            // Cada chamada ganha a sua ponte de WebRTC.
            rtc: { WebRtcBridge() }
        )
        networkWatcher = NetworkWatcher(target: network)
        let lock = graph.lock
        lockState = FlowValue(lock.state) { $0 as? LockState }
        lockEnabled = FlowValue(lock.lockEnabled, Kt.bool)
        secureScreen = FlowValue(lock.secureScreen, Kt.optionalBool)
        dataWasWiped = FlowValue(lock.dataWasWiped, Kt.bool)
        IosUpdates.shared.onOpened(graph: graph)
        TemporaryMedia.sweep()
        ShareInbox.removeLeftovers()
        lockSubscription = Flows.shared.watch(flow: lock.state) { state in
            if state is LockStateLocked {
                DispatchQueue.main.async { ShareInbox.removeLeftovers() }
            }
        }
        themeSubscription = Flows.shared.watch(flow: IosTheme.shared.spec(graph: graph)) { spec in
            MainActor.assumeIsolated {
                if let spec = spec as? ThemeSpec { ThemeRuntime.applyGlobal(spec) }
            }
        }
    }
}

/// No lugar do FLAG_SECURE do Android. O iOS não impede capturas, mas a prévia do seletor de apps é tirada quando o app deixa de
/// estar ativo, e ela sai coberta. A regra é a mesma do Android (`secureWindow`): a escolha da pessoa ou, sem escolha, cobrir
/// quando o bloqueio está ligado.
struct SecureCover: View {
    let active: Bool
    @ObservedObject var lockEnabled: FlowValue<Bool>
    @ObservedObject var secureScreen: FlowValue<Bool?>

    var body: some View {
        let protect = secureScreen.value ?? lockEnabled.value
        if !active && protect {
            ZStack {
                Color(uiColor: .systemBackground).ignoresSafeArea()
                Text(verbatim: "papo")
                    .font(.largeTitle.bold())
                    .foregroundStyle(Brand.accent)
            }
        }
    }
}
