import Combine
import Shared
import SwiftUI
import WebRTC

/// A tela da chamada, sobre o `CallManager`/`CallController` do Android: a grade de quadros (as telas que os outros transmitem e
/// cada pessoa, com a câmera ou a foto; quem fala ganha o contorno verde), o volume de cada pessoa, apertar para falar,
/// microfone, câmera, tela, saída de áudio e desligar. O contrato de chamada (regra 17) é todo do código comum; aqui só se
/// desenha. A tela é transmitida pela extensão de broadcast (ReplayKit) do app.
///
/// Na horizontal os quadros ocupam a tela inteira e o cabeçalho e os controles ficam escondidos (ver `landscape`).
struct CallView: View {
    let calls: CallManager
    let session: AccountSession
    let onMinimize: () -> Void

    @StateObject private var model: CallModel
    @StateObject private var volumes: FlowValue<VolumeLevels>
    @State private var volumeTarget: CallVolumeTarget?
    /// O quadro ampliado; tocar nele de novo volta à grade.
    @State private var focusedId: String?
    /// Na horizontal: os controles estão à vista.
    @State private var controlsShown = false
    /// Cada toque nos controles recomeça a contagem para eles sumirem.
    @State private var touches = 0

    init(calls: CallManager, session: AccountSession, onMinimize: @escaping () -> Void) {
        self.calls = calls
        self.session = session
        self.onMinimize = onMinimize
        _model = StateObject(wrappedValue: CallModel(calls: calls, session: session))
        _volumes = StateObject(wrappedValue: FlowValue(session.voiceVolumes.levels) { value in
            (value as? VolumeLevels) ?? VolumeLevels(voice: [:], screen: [:])
        })
    }

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                Color.black.ignoresSafeArea()
                if let state = model.state {
                    layout(state, size: proxy.size)
                } else {
                    ProgressView().tint(.white)
                }
            }
            .frame(width: proxy.size.width, height: proxy.size.height)
        }
        .sheet(item: $volumeTarget) { target in
            volumeSheet(target)
        }
        // Desligou (o CallManager solta a chamada): a tela fecha.
        .onChange(of: model.controller == nil) { _, gone in
            if gone { onMinimize() }
        }
        .onAppear { calls.setCallScreenInFront(inFront: true) }
        .onDisappear {
            calls.setCallScreenInFront(inFront: false)
            calls.setFocus(key: nil)
        }
    }

    @ViewBuilder
    private func layout(_ state: CallState, size: CGSize) -> some View {
        if state.phase == CallPhase.ended {
            VStack(spacing: 0) {
                header(state)
                ended(state.end, detail: state.errorDetail)
            }
        } else if size.width > size.height {
            landscape(state, size: size)
        } else {
            portrait(state)
        }
    }

    // MARK: Retrato

    private func portrait(_ state: CallState) -> some View {
        VStack(spacing: 0) {
            header(state)
            participants(state, area: nil)
            CallPushToTalk(controller: model.controller, state: state)
            controls(state)
        }
    }

    // MARK: Paisagem

    /// Na horizontal a altura é pouca: os quadros ocupam a tela toda e os controles só aparecem com um toque na área escura em
    /// volta deles, puxando para cima ou pela alça no pé da tela. Com eles à vista, um toque no meio (quadros inclusive) ou puxar
    /// para baixo os esconde, e eles somem sozinhos depois de 6 s sem toque, menos com o apertar-para-falar ligado (o botão de
    /// falar precisa ficar à mão). Como no Android (`LandscapeCall`).
    private func landscape(_ state: CallState, size: CGSize) -> some View {
        ZStack {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture { controlsShown.toggle() }
            participants(state, area: size)
            if controlsShown {
                // Por cima dos quadros e por baixo das barras: o toque no meio só as recolhe.
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture { controlsShown = false }
            }
            VStack(spacing: 0) {
                if controlsShown {
                    header(state)
                        .background(Color.black.opacity(0.92))
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
                Spacer(minLength: 0)
                if controlsShown {
                    VStack(spacing: 0) {
                        CallPushToTalk(controller: model.controller, state: state, onTouch: { touches += 1 })
                        controls(state)
                    }
                    .background(Color.black.opacity(0.92))
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    showControlsHandle
                }
            }
        }
        .simultaneousGesture(
            DragGesture(minimumDistance: 30).onEnded { drag in
                if drag.translation.height < -40 { controlsShown = true }
                if drag.translation.height > 40 { controlsShown = false }
            }
        )
        .animation(.easeInOut(duration: 0.2), value: controlsShown)
        .task(id: CallAutoHide(shown: controlsShown, touches: touches, pushToTalk: state.pushToTalk)) {
            guard controlsShown, !state.pushToTalk else { return }
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            if !Task.isCancelled { controlsShown = false }
        }
    }

    /// A alça no pé da tela: mostra que dá para puxar e, para quem usa leitor de tela, abre os controles com um toque.
    private var showControlsHandle: some View {
        Button { controlsShown = true } label: {
            Capsule()
                .fill(Color.white.opacity(0.6))
                .frame(width: 36, height: 4)
                .frame(width: 48, height: 24)
                .contentShape(Rectangle())
        }
        .padding(.bottom, 6)
        .accessibilityLabel(L("call_show_controls"))
    }

    // MARK: Cabeçalho

    private func header(_ state: CallState) -> some View {
        HStack(spacing: 8) {
            Button { onMinimize() } label: {
                Image(systemName: "chevron.down").font(.title3).frame(width: 44, height: 44)
            }
            .accessibilityLabel(L("action_close"))
            VStack(alignment: .leading, spacing: 2) {
                Text(model.title).font(.headline).lineLimit(1)
                if let status = statusText(state) {
                    Text(status).font(.caption).foregroundStyle(.white.opacity(0.7)).lineLimit(1)
                }
            }
            Spacer(minLength: 0)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 8)
    }

    private func statusText(_ state: CallState) -> String? {
        switch state.phase {
        case CallPhase.joining: return L("call_joining")
        case CallPhase.connecting: return L("call_connecting")
        case CallPhase.reconnecting: return L("call_reconnecting")
        default: return state.errorDetail
        }
    }

    // MARK: Quadros

    /// A grade, ou o quadro ampliado. [area] é a área disponível na horizontal (a grade se ajusta para todos os quadros ficarem à
    /// vista, sem rolagem); nil no retrato, onde a grade rola.
    @ViewBuilder
    private func participants(_ state: CallState, area: CGSize?) -> some View {
        let tiles = makeTiles(state)
        let focused = tiles.first { $0.id == focusedId && $0.video != nil }
        Group {
            if let focused, let video = focused.video {
                RtcVideoView(handle: video, fill: false)
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                    .padding(8)
                    .contentShape(Rectangle())
                    .onTapGesture { focusedId = nil }
            } else if let area {
                landscapeGrid(state, tiles: tiles, area: area)
            } else {
                portraitGrid(state, tiles: tiles)
            }
        }
        // A janela flutuante mostra o vídeo que a pessoa ampliou.
        .onChange(of: focused?.id) { _, id in
            let tile = tiles.first { $0.id == id }
            calls.setFocus(key: tile.map { VideoKey(userId: $0.userId, kind: $0.isScreen ? "screen" : "video") })
        }
    }

    /// Telas transmitidas primeiro (são o que as pessoas entraram para ver), depois quem está na chamada, a própria pessoa na
    /// frente e os outros por nome: o mapa do Kotlin não tem ordem, e a grade não pode trocar de lugar a cada desenho.
    private func makeTiles(_ state: CallState) -> [CallTile] {
        var slotOf: [String: Int] = [:]
        for (slot, key) in state.videoSlots {
            slotOf[key.userId + "|" + key.kind] = Int(slot.intValue)
        }
        func remote(_ userId: String, _ kind: String) -> VideoTrackHandle? {
            guard let slot = slotOf[userId + "|" + kind], slot < model.remoteVideo.count else { return nil }
            return model.remoteVideo[slot]
        }
        let me = session.userId
        let others = state.members.values
            .filter { $0.userId != me }
            .sorted { (model.name($0.userId), $0.userId) < (model.name($1.userId), $1.userId) }
        var tiles: [CallTile] = []
        for member in others where member.screenSharing {
            tiles.append(CallTile(id: "screen-" + member.userId, userId: member.userId, isScreen: true, video: remote(member.userId, "screen")))
        }
        if state.members[me] != nil {
            tiles.append(CallTile(id: "user-" + me, userId: me, isScreen: false, video: model.localCamera))
        }
        for member in others {
            tiles.append(CallTile(
                id: "user-" + member.userId,
                userId: member.userId,
                isScreen: false,
                video: member.cameraOn ? remote(member.userId, "video") : nil
            ))
        }
        return tiles
    }

    private func tileView(_ state: CallState, _ tile: CallTile, aspect: CGFloat) -> some View {
        let mine = tile.userId == session.userId
        let level = tile.isScreen ? volumes.value.screenOf(userId: tile.userId) : volumes.value.voiceOf(userId: tile.userId)
        return CallTileView(
            session: session,
            tile: tile,
            user: model.users[tile.userId],
            name: mine ? L("call_you") : model.name(tile.userId),
            mine: mine,
            muted: mine ? state.micMuted : (state.members[tile.userId]?.muted ?? false),
            speaking: !tile.isScreen && state.speakers.contains(tile.userId),
            level: Int(level),
            listeningToScreenAudio: state.screenAudioSubs.contains(tile.userId),
            aspect: aspect,
            onFocus: { focusedId = tile.id },
            onVolume: { volumeTarget = CallVolumeTarget(userId: tile.userId) }
        )
    }

    /// No retrato: uma coluna com até dois quadros, duas com mais; cada tela ocupa uma linha inteira.
    private func portraitGrid(_ state: CallState, tiles: [CallTile]) -> some View {
        let columns = tiles.count <= 2 ? 1 : 2
        return ScrollView {
            VStack(spacing: 8) {
                notices(state)
                ForEach(Array(Self.rows(of: tiles, columns: columns).enumerated()), id: \.offset) { _, row in
                    HStack(spacing: 8) {
                        ForEach(row) { tile in
                            tileView(state, tile, aspect: tile.aspect)
                        }
                        if row.count < columns, row.first?.isScreen != true {
                            Color.clear.frame(maxWidth: .infinity)
                        }
                    }
                }
                if state.phase == CallPhase.connected && state.members.count <= 1 {
                    Text(L("call_alone")).font(.footnote).foregroundStyle(.white.opacity(0.7)).padding(8)
                }
            }
            .padding(8)
        }
    }

    /// Na horizontal todos os quadros têm a mesma proporção e o tamanho que deixa todos à vista, sem rolagem (a conta é a do
    /// Android, `fitGrid`).
    private func landscapeGrid(_ state: CallState, tiles: [CallTile], area: CGSize) -> some View {
        let aspect: CGFloat = tiles.contains(where: { $0.isScreen }) ? 16.0 / 9.0 : 4.0 / 3.0
        let gap: CGFloat = 8
        // Cada aviso acima da grade (a própria tela no ar, o áudio de tela que não coube) leva uma linha da altura.
        let noticeRows = (state.screenOn ? 1 : 0) + (state.screenAudioOverflow.isEmpty ? 0 : 1)
        let fit = CallBridges.shared.gridFit(
            count: Int32(tiles.count),
            width: Float(max(0, area.width - 16)),
            height: Float(max(0, area.height - 16 - CGFloat(noticeRows) * 24)),
            aspect: Float(aspect),
            gap: Float(gap)
        )
        let columns = max(1, Int(fit.columns))
        let width = CGFloat(fit.tileWidth)
        return VStack(spacing: gap) {
            notices(state)
            ForEach(Array(tiles.callChunks(columns).enumerated()), id: \.offset) { _, row in
                HStack(spacing: gap) {
                    ForEach(row) { tile in
                        tileView(state, tile, aspect: aspect).frame(width: width)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    @ViewBuilder
    private func notices(_ state: CallState) -> some View {
        if state.screenOn {
            Text(L("call_your_screen"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.orange)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        if !state.screenAudioOverflow.isEmpty {
            Text(L("call_screen_audio_overflow"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color(red: 1, green: 0.54, blue: 0.5))
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// As linhas da grade: cada tela sozinha numa linha, e as pessoas de [columns] em [columns].
    private static func rows(of tiles: [CallTile], columns: Int) -> [[CallTile]] {
        var rows: [[CallTile]] = []
        var pending: [CallTile] = []
        for tile in tiles {
            if tile.isScreen {
                if !pending.isEmpty {
                    rows.append(pending)
                    pending = []
                }
                rows.append([tile])
            } else {
                pending.append(tile)
                if pending.count == columns {
                    rows.append(pending)
                    pending = []
                }
            }
        }
        if !pending.isEmpty { rows.append(pending) }
        return rows
    }

    // MARK: Volume

    @ViewBuilder
    private func volumeSheet(_ target: CallVolumeTarget) -> some View {
        // Quem saiu da chamada deixa de ter o que ajustar: a folha fecha.
        if let state = model.state, let member = state.members[target.userId] {
            CallVolumeSheet(
                session: session,
                userId: target.userId,
                user: model.users[target.userId],
                name: model.name(target.userId),
                hasScreenAudio: member.screenAudio
            )
        } else {
            Color.clear.onAppear { volumeTarget = nil }
        }
    }

    // MARK: Controles

    private func controls(_ state: CallState) -> some View {
        let ready = state.phase == CallPhase.connected || state.phase == CallPhase.reconnecting
        let controller = model.controller
        return HStack(spacing: 0) {
            round(state.micMuted ? "mic.slash.fill" : "mic.fill", state.micMuted ? L("call_unmute") : L("call_mute"), on: !state.micMuted) {
                touches += 1
                controller?.toggleMute()
            }
            .disabled(!ready || state.busy || state.pushToTalk)
            .accessibilityIdentifier("call.mute")
            .frame(maxWidth: .infinity)
            round(state.cameraOn ? "video.fill" : "video.slash.fill", state.cameraOn ? L("call_camera_off") : L("call_camera_on"), on: state.cameraOn) {
                touches += 1
                controller?.toggleCamera()
            }
            .disabled(!ready || state.busy)
            .frame(maxWidth: .infinity)
            if state.cameraOn {
                round("arrow.triangle.2.circlepath.camera", L("call_switch_camera"), on: false) {
                    touches += 1
                    controller?.switchCamera()
                }
                .disabled(!ready)
                .frame(maxWidth: .infinity)
            }
            round(
                state.screenOn ? "rectangle.on.rectangle.slash" : "rectangle.on.rectangle",
                state.screenOn ? L("call_screen_off") : L("call_screen_on"),
                on: state.screenOn
            ) {
                touches += 1
                controller?.toggleScreen()
            }
            .disabled(!ready || state.busy)
            .frame(maxWidth: .infinity)
            Menu {
                ForEach(state.outputs, id: \.id) { output in
                    Button {
                        touches += 1
                        controller?.selectOutput(id: output.id)
                    } label: {
                        if output.id == state.output?.id {
                            Label(outputName(output), systemImage: "checkmark")
                        } else {
                            Text(outputName(output))
                        }
                    }
                }
            } label: {
                icon("speaker.wave.2.fill", on: state.output?.kind == AudioOutputKind.speaker)
            }
            .accessibilityLabel(L("call_output_button"))
            .frame(maxWidth: .infinity)
            round("phone.down.fill", L("call_hangup"), on: false, tint: .red) { calls.leave() }
                .accessibilityIdentifier("call.hangup")
                .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 10)
    }

    private func outputName(_ output: AudioOutput) -> String {
        if let name = output.name, !name.isEmpty, output.kind == AudioOutputKind.bluetooth { return name }
        switch output.kind {
        case AudioOutputKind.earpiece: return L("call_output_earpiece")
        case AudioOutputKind.speaker: return L("call_output_speaker")
        case AudioOutputKind.wired: return L("call_output_wired")
        case AudioOutputKind.usb: return L("call_output_usb")
        case AudioOutputKind.bluetooth: return L("call_output_bluetooth")
        case AudioOutputKind.hearingaid: return L("call_output_hearing_aid")
        default: return output.name ?? output.id
        }
    }

    private func round(_ symbol: String, _ label: String, on: Bool, tint: Color? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) { icon(symbol, on: on, tint: tint) }
            .accessibilityLabel(label)
    }

    private func icon(_ symbol: String, on: Bool, tint: Color? = nil) -> some View {
        Image(systemName: symbol)
            .font(.title3)
            .foregroundStyle(on ? Color.black : Color.white)
            .frame(width: 52, height: 52)
            .background(tint ?? (on ? Color.white : Color.white.opacity(0.18)), in: Circle())
    }

    private func ended(_ end: CallEnd?, detail: String?) -> some View {
        VStack(spacing: 16) {
            Text(L("call_ended_title")).font(.title3.weight(.semibold)).foregroundStyle(.white)
            if let text = endText(end) {
                Text(text).multilineTextAlignment(.center).foregroundStyle(.white.opacity(0.8))
            }
            if let detail { Text(detail).font(.footnote).foregroundStyle(.white.opacity(0.6)) }
            Button(L("action_close")) {
                calls.dismissEnded()
                onMinimize()
            }
            .buttonStyle(.borderedProminent)
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func endText(_ end: CallEnd?) -> String? {
        guard let end else { return nil }
        switch end {
        case CallEnd.denied: return L("call_end_denied")
        case CallEnd.full: return L("call_end_full")
        case CallEnd.nomicrophone: return L("call_end_no_microphone")
        case CallEnd.connectionlost: return L("call_end_connection_lost")
        case CallEnd.roomclosed: return L("call_end_room_closed")
        case CallEnd.failed: return L("call_end_failed")
        default: return nil
        }
    }
}

/// O que reinicia a contagem para os controles da horizontal sumirem: aparecer ou sumir, um toque neles, ligar ou desligar o
/// apertar-para-falar.
private struct CallAutoHide: Equatable {
    let shown: Bool
    let touches: Int
    let pushToTalk: Bool
}

private extension Array {
    /// Os elementos em linhas de até [size].
    func callChunks(_ size: Int) -> [[Element]] {
        guard size > 0 else { return [self] }
        return stride(from: 0, to: count, by: size).map { Array(self[$0..<Swift.min($0 + size, count)]) }
    }
}

/// A chamada em curso: segue o controlador que o `CallManager` tem agora e o estado dele.
@MainActor
final class CallModel: ObservableObject {
    @Published private(set) var controller: CallController?
    @Published private(set) var state: CallState?
    @Published private(set) var remoteVideo: [VideoTrackHandle?] = []
    @Published private(set) var localCamera: VideoTrackHandle?
    @Published private(set) var users: [String: User] = [:]
    private let session: AccountSession
    private var current: FlowSubscription?
    private var subscriptions: [FlowSubscription] = []
    private var usersSubscription: FlowSubscription?

    init(calls: CallManager, session: AccountSession) {
        self.session = session
        // O sistema (CallKit) manda silenciar e desligar por aqui; a chamada o guarda enquanto durar (`CallSystem`).
        CallSystem.shared.attach(calls)
        current = Flows.shared.watch(flow: calls.current) { [weak self] value in
            MainActor.assumeIsolated { self?.follow(value as? CallController) }
        }
        usersSubscription = Flows.shared.watch(flow: session.chat.users) { [weak self] value in
            MainActor.assumeIsolated { self?.users = Kt.map(value) }
        }
    }

    var title: String {
        guard let state else { return "" }
        return SearchScreens.shared.conversationName(session: session, channelId: state.channelId) ?? ""
    }

    func name(_ userId: String) -> String { users[userId]?.displayName ?? "…" }

    private func follow(_ next: CallController?) {
        subscriptions.forEach { $0.close() }
        subscriptions = []
        controller = next
        guard let next else {
            state = nil
            return
        }
        subscriptions = [
            Flows.shared.watch(flow: next.state) { [weak self] value in
                MainActor.assumeIsolated { self?.state = value as? CallState }
            },
            Flows.shared.watch(flow: next.remoteVideo) { [weak self] value in
                MainActor.assumeIsolated { self?.remoteVideo = (value as? [Any])?.map { $0 as? VideoTrackHandle } ?? [] }
            },
            Flows.shared.watch(flow: next.localCamera) { [weak self] value in
                MainActor.assumeIsolated { self?.localCamera = value as? VideoTrackHandle }
            },
        ]
    }

    deinit {
        CallSystem.shared.detach()
        current?.close()
        usersSubscription?.close()
        subscriptions.forEach { $0.close() }
    }
}

/// Um vídeo da chamada, desenhado pelo Metal do WebRTC. [fill] preenche o quadro cortando o que sobra (a câmera); sem ele o vídeo
/// aparece inteiro (a tela transmitida e o vídeo ampliado).
struct RtcVideoView: UIViewRepresentable {
    let handle: VideoTrackHandle
    var fill: Bool = true

    func makeUIView(context: Context) -> RTCMTLVideoView {
        let view = RTCMTLVideoView()
        configure(view)
        (handle.native as? RTCVideoTrack)?.add(view)
        context.coordinator.track = handle.native as? RTCVideoTrack
        return view
    }

    func updateUIView(_ view: RTCMTLVideoView, context: Context) {
        configure(view)
        let track = handle.native as? RTCVideoTrack
        guard track !== context.coordinator.track else { return }
        context.coordinator.track?.remove(view)
        track?.add(view)
        context.coordinator.track = track
    }

    static func dismantleUIView(_ view: RTCMTLVideoView, coordinator: Coordinator) {
        coordinator.track?.remove(view)
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    /// O modo de preenchimento e o espelho (a câmera da frente), que mudam com a câmera trocada ou o vídeo ampliado.
    private func configure(_ view: RTCMTLVideoView) {
        view.videoContentMode = fill ? .scaleAspectFill : .scaleAspectFit
        view.transform = handle.mirrored ? CGAffineTransform(scaleX: -1, y: 1) : .identity
    }

    final class Coordinator {
        var track: RTCVideoTrack?
    }
}

/// A faixa da chamada em curso, no topo da tela principal enquanto a tela da chamada está fechada.
struct CallBar: View {
    let calls: CallManager
    let onOpen: () -> Void
    @StateObject private var active: FlowValue<Bool>

    init(calls: CallManager, onOpen: @escaping () -> Void) {
        self.calls = calls
        self.onOpen = onOpen
        _active = StateObject(wrappedValue: FlowValue(calls.active, Kt.bool))
    }

    var body: some View {
        if active.value {
            Button(action: onOpen) {
                HStack {
                    Image(systemName: "phone.fill")
                    Text(L("call_bar_open")).font(.subheadline.weight(.semibold))
                    Spacer()
                    Button { calls.toggleMute() } label: { Image(systemName: "mic") }
                        .accessibilityLabel(L("call_mute"))
                }
                .padding(.horizontal)
                .padding(.vertical, 8)
                .foregroundStyle(.white)
                .background(Color.green)
            }
            .buttonStyle(.plain)
            // Com a tela da chamada fechada é esta faixa que tem o `CallManager` à mão para o sistema (CallKit).
            .onAppear { CallSystem.shared.attach(calls) }
            .accessibilityIdentifier("call.bar")
        }
    }
}
