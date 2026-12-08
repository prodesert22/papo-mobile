package chat.papo.mobile.platform

import chat.papo.mobile.voice.AudioOutput as CallAudioOutput
import chat.papo.mobile.voice.AudioOutputKind
import chat.papo.mobile.voice.AudioOutputPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Uma saída de áudio da chamada, como o Swift a vê no AVAudioSession. [id] é estável enquanto o aparelho estiver ligado (o `uid`
 * da porta, ou `earpiece` e `speaker` para as do próprio iPhone). [kind] é um número, porque o Swift não escolhe entre os
 * valores de um enum do Kotlin sem conhecer o nome que ele ganha lá: 0 fone do aparelho, 1 alto-falante, 2 fone com fio,
 * 3 USB, 4 Bluetooth, 5 aparelho auditivo; qualquer outro valor é "outra". [name] é o nome que o sistema dá ao aparelho (texto
 * remoto ao app: só se mostra como texto) e é null nas saídas do próprio aparelho.
 */
class RtcRoute(val id: String, val kind: Int, val name: String?)

internal fun routeKindOf(code: Int): AudioOutputKind = when (code) {
    0 -> AudioOutputKind.Earpiece
    1 -> AudioOutputKind.Speaker
    2 -> AudioOutputKind.Wired
    3 -> AudioOutputKind.Usb
    4 -> AudioOutputKind.Bluetooth
    5 -> AudioOutputKind.HearingAid
    else -> AudioOutputKind.Other
}

private fun RtcRoute.toOutput(): CallAudioOutput {
    val kind = routeKindOf(kind)
    // As saídas do próprio aparelho não têm nome de aparelho: a tela usa o texto da saída.
    val builtIn = kind == AudioOutputKind.Earpiece || kind == AudioOutputKind.Speaker
    val label = if (builtIn) null else name?.trim()?.takeIf { it.isNotEmpty() }
    return CallAudioOutput(id, kind, label)
}

/**
 * As saídas de áudio da chamada no iOS. Quem decide a saída é a [AudioOutputPolicy] (a mesma do Android); aqui só se conta o que
 * o aparelho oferece, pela [RtcBridge], e se aplica o resultado. O [IosVoiceEngine] é o dono: [start] ao abrir a conexão e [stop]
 * ao fechá-la.
 */
internal class IosAudioRoutes(private val rtc: RtcBridge) {
    private val lock = RtcLock()
    private var policy: AudioOutputPolicy? = null

    /** Uma instância vale por uma chamada: depois do [stop] o [start] não faz mais nada (a conexão fechou durante a abertura). */
    private var stopped = false

    private val _outputs = MutableStateFlow<List<CallAudioOutput>>(emptyList())
    val outputs: StateFlow<List<CallAudioOutput>> = _outputs.asStateFlow()

    private val _current = MutableStateFlow<CallAudioOutput?>(null)
    val current: StateFlow<CallAudioOutput?> = _current.asStateFlow()

    /** Começa a acompanhar os aparelhos e já aplica a saída inicial. Chamar de novo sem [stop] não faz nada. */
    fun start() {
        lock.withLock {
            if (stopped || policy != null) return
            policy = AudioOutputPolicy()
            refresh()
        }
    }

    /** Fixa a saída escolhida pela pessoa; um [id] que não está na lista é ignorado. */
    fun select(id: String) {
        lock.withLock {
            val active = policy ?: return
            val picked = active.choose(id, rtc.routes().map { it.toOutput() }) ?: return
            _current.value = if (rtc.applyRoute(picked.id)) picked else rtc.currentRoute()?.toOutput()
        }
    }

    /** Um aparelho ligou ou desligou: conta de novo e aplica o que a política decidir. */
    fun refresh() {
        lock.withLock {
            val active = policy ?: return
            val outputs = rtc.routes().map { it.toOutput() }
            _outputs.value = outputs
            val wanted = active.decide(outputs)
            val system = rtc.currentRoute()?.toOutput()
            if (wanted == null || system?.id == wanted.id) {
                _current.value = system
                return
            }
            _current.value = if (rtc.applyRoute(wanted.id)) wanted else system
        }
    }

    /** O sistema trocou a saída sozinho (ou terminou de ligar a que pedimos): só o que se mostra acompanha. */
    fun mirror() {
        lock.withLock {
            if (policy == null) return
            _current.value = rtc.currentRoute()?.toOutput()
        }
    }

    fun stop() {
        lock.withLock {
            stopped = true
            policy = null
            _outputs.value = emptyList()
            _current.value = null
        }
    }
}
