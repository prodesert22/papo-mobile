package chat.papo.mobile.platform

import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.withSave
import chat.papo.mobile.media.PixelSize
import kotlin.math.roundToInt

/**
 * O painter de uma imagem animada, dono do [drawable] de ponta a ponta. O `DrawablePainter` do Accompanist não serve
 * aqui por dois motivos: ele liga o próprio `Drawable.Callback` (um drawable só tem um, então quem mostra a mesma
 * imagem em dois lugares deixaria só o último ser redesenhado) e começa e para a animação por conta própria, além do
 * [AnimatedImage.start] e [AnimatedImage.stop] da tela (o APNG da biblioteca recomeça a cada `start`, e as duas chamadas
 * seguidas disputavam o estado do decodificador: a animação às vezes ficava parada no primeiro quadro).
 *
 * Aqui o callback é um só, e cada quadro novo muda um estado do Compose que o [onDraw] lê: toda cópia que usa este
 * painter é redesenhada, sem decodificar de novo por cópia. Cada `remember` do painter numa composição é uma cópia à vista
 * ([onRemembered] e [onForgotten] as contam): a animação corre enquanto houver ao menos uma, a tela a permitir
 * ([resume] e [pause]), o sistema não tiver desligado as animações e a imagem não estiver fechada. Tudo na thread principal.
 */
class AnimatedImagePainter internal constructor(
    private val drawable: Drawable,
    private val animatable: Animatable,
    private val pixels: PixelSize,
    private val animationsEnabled: () -> Boolean,
) : Painter(), RememberObserver {
    /** Muda a cada quadro novo; só existe para o [onDraw] o ler. */
    private var frameTick by mutableIntStateOf(0)

    private var copies = 0
    private var allowed = true
    private var closed = false

    private val handler = Handler(Looper.getMainLooper())

    // O drawable guarda o callback por referência fraca: este campo é o que o mantém vivo.
    private val callback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            frameTick++
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            handler.postAtTime(what, `when`)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            handler.removeCallbacks(what)
        }
    }

    init {
        drawable.callback = callback
        // Os limites ficam no tamanho da imagem, para qualquer cópia: quem desenha em outro tamanho escala o canvas
        // (no APNG, mudar os limites a cada desenho trocaria a amostragem dos quadros de uma cópia para outra).
        drawable.setBounds(0, 0, pixels.width, pixels.height)
    }

    /** A animação está correndo agora. */
    val isRunning: Boolean get() = animatable.isRunning

    override val intrinsicSize: Size = Size(pixels.width.toFloat(), pixels.height.toFloat())

    override fun onRemembered() {
        copies++
        reconcile()
    }

    override fun onForgotten() {
        if (copies > 0) copies--
        reconcile()
    }

    // Abandonado é o que a composição desfez antes de lembrar: nunca foi contado.
    override fun onAbandoned() = Unit

    /** A tela voltou a permitir a animação (primeiro plano). */
    internal fun resume() {
        allowed = true
        reconcile()
    }

    /** A tela não permite a animação (outra tela por cima, ou segundo plano): para no quadro atual. */
    internal fun pause() {
        allowed = false
        reconcile()
    }

    /** Para para sempre e solta o drawable (e, no APNG, os quadros e os bitmaps do decodificador). */
    internal fun close() {
        closed = true
        reconcile()
        drawable.callback = null
    }

    // "Remover animações" vale a cada vez que a animação ia começar: o usuário pode tê-lo ligado depois da decodificação.
    private fun shouldRun() = !closed && allowed && copies > 0 && animationsEnabled()

    private val stopIfStillUnwanted = Runnable { if (!shouldRun() && animatable.isRunning) animatable.stop() }

    /**
     * Começa na hora e para só depois de [STOP_DELAY_MS]. O decodificador do APNG troca de estado na thread dele, e um
     * `stop` seguido logo de um `start` (uma cópia que sai e outra que entra na rolagem) podia deixá-lo andando sem
     * ninguém olhando. Esperar descarta esse vaivém: a cópia que volta cancela a parada. Fechar para na hora.
     */
    private fun reconcile() {
        handler.removeCallbacks(stopIfStillUnwanted)
        when {
            shouldRun() -> if (!animatable.isRunning) animatable.start()
            closed -> if (animatable.isRunning) animatable.stop()
            animatable.isRunning -> handler.postDelayed(stopIfStillUnwanted, STOP_DELAY_MS)
        }
    }

    override fun applyAlpha(alpha: Float): Boolean {
        drawable.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        drawable.colorFilter = colorFilter?.asAndroidColorFilter()
        return true
    }

    override fun DrawScope.onDraw() {
        frameTick // ler aqui é o que redesenha esta cópia a cada quadro
        drawIntoCanvas { canvas ->
            canvas.withSave {
                canvas.scale(size.width / pixels.width, size.height / pixels.height)
                drawable.draw(canvas.nativeCanvas)
            }
        }
    }

    private companion object {
        const val STOP_DELAY_MS = 250L
    }
}
