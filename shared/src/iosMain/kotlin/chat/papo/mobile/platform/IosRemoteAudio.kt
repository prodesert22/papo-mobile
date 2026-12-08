package chat.papo.mobile.platform

/**
 * O ganho de cada faixa de áudio recebida. O servidor identifica as faixas por `papo-audio-N`/`papo-screen-audio-N`; o
 * libwebrtc, pelo `mid` da m-line. A ponte é o `msid` de cada m-line da resposta ([setAnswer], de `answerTrackIds`), refeita a
 * cada resposta: o mesmo contrato do `RemoteAudio` do Android.
 *
 * O ganho pedido fica guardado por id de faixa: um pedido que chega antes da primeira resposta é aplicado quando a ligação
 * existir. Não tem trava própria: quem usa sincroniza no objeto (o [IosVoiceEngine], com a [RtcLock] dele).
 */
internal class RtcRemoteAudio(private val apply: (mid: String, gain: Double) -> Unit) {
    private var trackIdsByMid: Map<String, String> = emptyMap()
    private val gains = HashMap<String, Double>()

    fun setGain(trackId: String, gain: Double) {
        if (gain.isNaN()) return
        val clamped = gain.coerceIn(0.0, MAX_GAIN)
        gains[trackId] = clamped
        applyTo(trackId, clamped)
    }

    fun setAnswer(trackIdsByMid: Map<String, String>) {
        this.trackIdsByMid = trackIdsByMid
        for ((trackId, gain) in gains) applyTo(trackId, gain)
    }

    /** Esquece as ligações e os ganhos: a conexão vai ser descartada. */
    fun clear() {
        trackIdsByMid = emptyMap()
        gains.clear()
    }

    private fun applyTo(trackId: String, gain: Double) {
        val mid = trackIdsByMid.entries.firstOrNull { it.value == trackId }?.key ?: return
        apply(mid, gain)
    }

    private companion object {
        /** O libwebrtc aceita de 0 a 10. */
        const val MAX_GAIN = 10.0
    }
}
