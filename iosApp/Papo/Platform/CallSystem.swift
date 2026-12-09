import AVFoundation
import CallKit
import Foundation
import Shared
import WebRTC

/// A chamada diante do sistema, pelo CallKit: o iOS a mostra como uma ligação em curso (o indicador verde e a ilha dinâmica, com
/// o botão de silenciar e o de desligar) e passa a decidir a sessão de áudio, o que dá prioridade sobre os outros apps e, com o
/// aparelho no bolso, o fone Bluetooth e o botão do fone. É o equivalente da notificação com silenciar e desligar do Android.
///
/// Só existe para chamadas que a pessoa começa: o app não tem push de VoIP, então nada toca como ligação recebida. Cada
/// `CallAudioSession` (uma por chamada, da `WebRtcBridge`) pede um [begin] ao abrir a conexão e um [end] ao fechar. O CallKit é um
/// acréscimo e nunca a única via: sem ele (simulador, pedido recusado, o sistema não ativa a sessão a tempo) a sessão de áudio
/// volta a ser ativada pelo próprio app, como antes (ver `CallAudioSession`).
///
/// Quem silencia ou desliga pela tela do sistema chega aqui como `CXSetMutedCallAction` e `CXEndCallAction`, e vira o mesmo que o
/// botão do app (`CallManager.toggleMute` e `leave`). O `CallManager` vem de [attach], que a tela da chamada e a faixa da chamada
/// chamam quando aparecem; a chamada o guarda enquanto dura e o solta em [end] (AGENTS.md, regra 7: ele alcança a sessão da conta).
/// O estado de silêncio do app volta ao sistema por [muted], chamado pela ponte a cada mudança do microfone.
///
/// O nome mostrado ao sistema é o genérico ("Chamada de voz"), não o do canal: a tela do sistema aparece também com o aparelho
/// bloqueado, e a notificação do Android esconde o nome do canal nessa situação.
final class CallSystem: NSObject, CXProviderDelegate {
    static let shared = CallSystem()

    /// Desliga o CallKit inteiro: a chamada volta a ser só do app (ele ativa a sessão de áudio e nada aparece para o sistema), como
    /// antes. Existe porque o CallKit mexe no que o botão do fone faz (um aperto do fone com fio pode chegar como pedido de
    /// encerrar a ligação, e não como o silenciar do Android), e isso só se confere num aparelho.
    static let isEnabled = true

    /// A chamada que o sistema conhece. Só há uma por vez.
    private struct Reported {
        let id: UUID
        let audio: CallAudioSession
        var calls: CallManager?
        /// O estado de silêncio que o sistema tem (começa como o dele: ligado).
        var muted = false
        var connected = false
    }

    private let lock = NSLock()
    private let controller = CXCallController()
    private var provider: CXProvider?
    private var reported: Reported?
    /// O `CallManager` que a tela entregou e que nenhuma chamada reclamou ainda; a tela o solta ao sair ([detach]).
    private var pending: CallManager?

    // MARK: Da tela (thread principal)

    /// A tela da chamada entrega o `CallManager`, a quem o sistema manda silenciar e desligar.
    func attach(_ manager: CallManager) {
        lock.lock()
        pending = manager
        if var call = reported, call.calls == nil {
            call.calls = manager
            reported = call
        }
        lock.unlock()
    }

    /// A tela saiu: o que ela entregou e nenhuma chamada tomou não fica guardado.
    func detach() {
        lock.lock()
        pending = nil
        lock.unlock()
    }

    // MARK: Da ponte (qualquer thread)

    /// Conta ao sistema que a chamada de [audio] começou. Verdadeiro se o CallKit tomou a chamada: ele ativa a sessão de áudio e
    /// avisa por `didActivate`. Falso se não há CallKit (o simulador não ativa a sessão do CallKit): quem chamou ativa a sessão.
    /// Se o sistema recusar o pedido depois, `audio.systemFailed()` devolve a ativação ao app.
    func begin(audio: CallAudioSession) -> Bool {
        #if targetEnvironment(simulator)
            return false
        #else
            guard Self.isEnabled else { return false }
            let id = UUID()
            lock.lock()
            let leftover = reported
            reported = Reported(id: id, audio: audio, calls: pending)
            let created = makeProvider()
            lock.unlock()
            // Uma chamada anterior que não terminou: o sistema só admite uma.
            if let leftover { created.reportCall(with: leftover.id, endedAt: Date(), reason: .failed) }
            let start = CXStartCallAction(call: id, handle: CXHandle(type: .generic, value: "Papo"))
            controller.request(CXTransaction(action: start)) { [weak self] error in
                guard error != nil else { return }
                self?.requestFailed(id)
            }
            return true
        #endif
    }

    /// A conexão ficou de pé: o sistema passa a contar o tempo da ligação.
    func connected() {
        lock.lock()
        guard var call = reported, !call.connected else {
            lock.unlock()
            return
        }
        call.connected = true
        reported = call
        let current = provider
        lock.unlock()
        current?.reportOutgoingCall(with: call.id, connectedAt: Date())
    }

    /// O microfone mudou no app: o sistema mostra o mesmo estado. Se ele já está assim (foi ele quem pediu), nada se faz.
    func muted(_ isMuted: Bool) {
        lock.lock()
        guard var call = reported, call.muted != isMuted else {
            lock.unlock()
            return
        }
        call.muted = isMuted
        reported = call
        lock.unlock()
        let id = call.id
        let action = CXSetMutedCallAction(call: id, muted: isMuted)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            guard error != nil else { return }
            // O sistema não aceitou (a chamada ainda nem começou para ele): fica como estava, para a próxima mudança tentar.
            self?.revertMuted(id, to: !isMuted)
        }
    }

    /// A chamada de [audio] acabou. O sistema a dá por encerrada e desativa a sessão de áudio sozinho. Chamar de novo, ou para
    /// uma chamada que o próprio sistema já encerrou, não faz nada.
    func end(audio: CallAudioSession) {
        lock.lock()
        guard let call = reported, call.audio === audio else {
            lock.unlock()
            return
        }
        reported = nil
        let current = provider
        lock.unlock()
        current?.reportCall(with: call.id, endedAt: Date(), reason: .remoteEnded)
    }

    private func requestFailed(_ id: UUID) {
        lock.lock()
        guard let call = reported, call.id == id else {
            lock.unlock()
            return
        }
        // O sistema não conhece a chamada: ela segue sem ele, com a sessão de áudio ativada pelo app.
        reported = nil
        lock.unlock()
        call.audio.systemFailed()
    }

    private func revertMuted(_ id: UUID, to previous: Bool) {
        lock.lock()
        if var call = reported, call.id == id {
            call.muted = previous
            reported = call
        }
        lock.unlock()
    }

    /// O provedor, criado na primeira chamada. Sob [lock].
    private func makeProvider() -> CXProvider {
        if let provider { return provider }
        let configuration = CXProviderConfiguration()
        configuration.supportsVideo = true
        configuration.maximumCallGroups = 1
        configuration.maximumCallsPerCallGroup = 1
        configuration.supportedHandleTypes = [.generic]
        // A chamada não vai para o histórico de ligações do aparelho.
        configuration.includesCallsInRecents = false
        let created = CXProvider(configuration: configuration)
        created.setDelegate(self, queue: DispatchQueue.main)
        provider = created
        return created
    }

    /// O `CallManager` da chamada em curso, ou o que a tela entregou por último.
    private func currentCalls() -> CallManager? {
        lock.lock()
        defer { lock.unlock() }
        return reported?.calls ?? pending
    }

    private func currentAudio() -> CallAudioSession? {
        lock.lock()
        defer { lock.unlock() }
        return reported?.audio
    }

    // MARK: CXProviderDelegate (na fila principal)

    func providerDidReset(_ provider: CXProvider) {
        // O sistema perdeu o estado das chamadas: a nossa acaba junto.
        let manager = currentCalls()
        lock.lock()
        reported = nil
        lock.unlock()
        manager?.leave()
    }

    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        let update = CXCallUpdate()
        update.localizedCallerName = L("call_notice_title_default")
        update.remoteHandle = action.handle
        update.hasVideo = false
        // Uma chamada de voz do Papo não se coloca em espera nem se agrupa: com outra ligação, o sistema pede para encerrar.
        update.supportsHolding = false
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsDTMF = false
        provider.reportCall(with: action.callUUID, updated: update)
        provider.reportOutgoingCall(with: action.callUUID, startedConnectingAt: Date())
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        let manager = currentCalls()
        lock.lock()
        if reported?.id == action.callUUID { reported = nil }
        lock.unlock()
        // O mesmo que o botão de desligar do app: o `CallController` fecha o motor, e a ponte cai no `end`, que já não acha a chamada.
        manager?.leave()
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        if let manager = currentCalls(), let state = Self.state(of: manager), state.micMuted != action.isMuted {
            manager.toggleMute()
        }
        lock.lock()
        if var call = reported, call.id == action.callUUID {
            call.muted = action.isMuted
            reported = call
        }
        lock.unlock()
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXSetHeldCallAction) {
        // `supportsHolding` é falso: o sistema não deve pedir espera. Se pedir, a chamada segue como está.
        action.fulfill()
    }

    func provider(_ provider: CXProvider, timedOutPerforming action: CXAction) {
        action.fail()
    }

    func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        currentAudio()?.systemActivated(audioSession)
    }

    func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        // O libwebrtc precisa saber, mesmo que a chamada já tenha acabado: o áudio dele para até a próxima ativação.
        let rtc = RTCAudioSession.sharedInstance()
        rtc.audioSessionDidDeactivate(audioSession)
        rtc.isAudioEnabled = false
    }

    private static func state(of manager: CallManager) -> CallState? {
        (manager.current.value as? CallController)?.state.value as? CallState
    }
}
