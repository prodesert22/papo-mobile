import Combine
import Shared
import SwiftUI
import WebRTC

/// A tela da chamada, sobre o `CallManager`/`CallController` do Android: quem está na sala (quem fala em destaque), os vídeos
/// das vagas que o servidor encaminha, microfone, câmera, saída de áudio e desligar. O contrato de chamada (regra 17) é todo
/// do código comum; aqui só se desenha. A tela é transmitida pela extensão de broadcast (ReplayKit) do app.
struct CallView: View {
    let calls: CallManager
    let session: AccountSession
    let onMinimize: () -> Void

    @StateObject private var model: CallModel

    init(calls: CallManager, session: AccountSession, onMinimize: @escaping () -> Void) {
        self.calls = calls
        self.session = session
        self.onMinimize = onMinimize
        _model = StateObject(wrappedValue: CallModel(calls: calls, session: session))
    }

    var body: some View {
        NavigationStack {
            Group {
                if let state = model.state {
                    content(state)
                } else {
                    ProgressView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.black.ignoresSafeArea())
            .navigationTitle(model.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { onMinimize() } label: { Image(systemName: "chevron.down") }
                        .accessibilityLabel(L("action_close"))
                }
            }
        }
        // Desligou (o CallManager solta a chamada): a tela fecha.
        .onChange(of: model.controller == nil) { _, gone in
            if gone { onMinimize() }
        }
        .onAppear { calls.setCallScreenInFront(inFront: true) }
        .onDisappear { calls.setCallScreenInFront(inFront: false) }
    }

    @ViewBuilder
    private func content(_ state: CallState) -> some View {
        VStack(spacing: 12) {
            if let end = state.end {
                ended(end, detail: state.errorDetail)
            } else {
                Text(phaseText(state.phase)).font(.footnote).foregroundStyle(.white.opacity(0.7))
                videos(state)
                members(state)
                Spacer(minLength: 0)
                controls(state)
            }
        }
        .padding()
    }

    private func phaseText(_ phase: CallPhase) -> String {
        switch phase {
        case CallPhase.joining: return L("call_joining")
        case CallPhase.reconnecting: return L("call_reconnecting")
        case CallPhase.connected: return ""
        default: return L("call_connecting")
        }
    }

    /// Os vídeos: a câmera de quem está nas vagas e a própria, em grade.
    @ViewBuilder
    private func videos(_ state: CallState) -> some View {
        let slots = state.videoSlots.sorted { $0.key.intValue < $1.key.intValue }
        let remote = model.remoteVideo
        let tiles: [(String, VideoTrackHandle)] = slots.compactMap { slot, key in
            let index = Int(slot.intValue)
            guard index < remote.count, let handle = remote[index] else { return nil }
            let name = model.name(key.userId)
            return (key.kind == "screen" ? L("call_screen_of", name) : name, handle)
        } + (model.localCamera.map { [(L("call_you"), $0)] } ?? [])
        if !tiles.isEmpty {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 8)], spacing: 8) {
                ForEach(Array(tiles.enumerated()), id: \.offset) { _, tile in
                    ZStack(alignment: .bottomLeading) {
                        RtcVideoView(handle: tile.1)
                            .aspectRatio(4.0 / 3.0, contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                        Text(tile.0).font(.caption).foregroundStyle(.white).padding(6)
                            .background(.black.opacity(0.5), in: Capsule()).padding(6)
                    }
                }
            }
        }
    }

    private func members(_ state: CallState) -> some View {
        let members = state.members.values.sorted { model.name($0.userId) < model.name($1.userId) }
        return ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                if members.count <= 1 {
                    Text(L("call_alone")).font(.footnote).foregroundStyle(.white.opacity(0.7))
                }
                ForEach(members, id: \.userId) { member in
                    let speaking = state.speakers.contains(member.userId)
                    HStack(spacing: 10) {
                        Avatar(session: session, user: model.users[member.userId], name: model.name(member.userId), size: 40)
                            .overlay(Circle().stroke(speaking ? Color.green : .clear, lineWidth: 3))
                        Text(member.userId == session.userId ? L("call_you") : model.name(member.userId))
                            .foregroundStyle(.white)
                        Spacer()
                        if member.cameraOn { Image(systemName: "video.fill").foregroundStyle(.white.opacity(0.7)) }
                        if member.muted {
                            Image(systemName: "mic.slash.fill").foregroundStyle(.red).accessibilityLabel(L("call_muted"))
                        }
                    }
                }
            }
        }
    }

    private func controls(_ state: CallState) -> some View {
        HStack(spacing: 18) {
            round(state.micMuted ? "mic.slash.fill" : "mic.fill", state.micMuted ? L("call_unmute") : L("call_mute"), on: !state.micMuted) {
                model.controller?.toggleMute()
            }
            .accessibilityIdentifier("call.mute")
            round(state.cameraOn ? "video.fill" : "video.slash.fill", state.cameraOn ? L("call_camera_off") : L("call_camera_on"), on: state.cameraOn) {
                model.controller?.toggleCamera()
            }
            .disabled(state.busy)
            if state.cameraOn {
                round("arrow.triangle.2.circlepath.camera", L("call_switch_camera"), on: false) { model.controller?.switchCamera() }
            }
            round(
                state.screenOn ? "rectangle.on.rectangle.slash" : "rectangle.on.rectangle",
                state.screenOn ? L("call_screen_off") : L("call_screen_on"),
                on: state.screenOn
            ) {
                model.controller?.toggleScreen()
            }
            .disabled(state.busy)
            Menu {
                ForEach(state.outputs, id: \.id) { output in
                    Button {
                        model.controller?.selectOutput(id: output.id)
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
            round("phone.down.fill", L("call_hangup"), on: false, tint: .red) { calls.leave() }
                .accessibilityIdentifier("call.hangup")
        }
        .padding(.bottom, 8)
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
            .font(.title2)
            .foregroundStyle(on ? Color.black : Color.white)
            .frame(width: 56, height: 56)
            .background(tint ?? (on ? Color.white : Color.white.opacity(0.18)), in: Circle())
    }

    private func ended(_ end: CallEnd, detail: String?) -> some View {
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
        .frame(maxHeight: .infinity)
    }

    private func endText(_ end: CallEnd) -> String? {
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
        current?.close()
        usersSubscription?.close()
        subscriptions.forEach { $0.close() }
    }
}

/// Um vídeo da chamada, desenhado pelo Metal do WebRTC.
struct RtcVideoView: UIViewRepresentable {
    let handle: VideoTrackHandle

    func makeUIView(context: Context) -> RTCMTLVideoView {
        let view = RTCMTLVideoView()
        view.videoContentMode = .scaleAspectFill
        if handle.mirrored { view.transform = CGAffineTransform(scaleX: -1, y: 1) }
        (handle.native as? RTCVideoTrack)?.add(view)
        context.coordinator.track = handle.native as? RTCVideoTrack
        return view
    }

    func updateUIView(_ view: RTCMTLVideoView, context: Context) {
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
            .accessibilityIdentifier("call.bar")
        }
    }
}
