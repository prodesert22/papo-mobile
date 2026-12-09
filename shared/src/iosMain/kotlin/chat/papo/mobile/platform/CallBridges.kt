package chat.papo.mobile.platform

import chat.papo.mobile.ui.call.fitGrid

/** Quantas colunas a grade da chamada usa e a largura de cada quadro, na mesma unidade da área recebida. */
class CallGridFit(val columns: Int, val tileWidth: Float) {
    override fun equals(other: Any?): Boolean = other is CallGridFit && columns == other.columns && tileWidth == other.tileWidth

    override fun hashCode(): Int = 31 * columns + tileWidth.hashCode()
}

/**
 * O que a tela de chamada em Swift pede ao código comum da chamada, sem repetir a conta em Swift. A grade da horizontal é a
 * do Android (`fitGrid`): o maior quadro que deixa todos à vista, sem rolagem.
 */
object CallBridges {
    /**
     * Escolhe as colunas e a largura dos [count] quadros de proporção [aspect] (largura/altura) para caberem na área [width] x
     * [height], com [gap] entre eles. Sem quadros ou sem área, devolve uma coluna e largura zero.
     */
    fun gridFit(count: Int, width: Float, height: Float, aspect: Float, gap: Float): CallGridFit {
        val fit = fitGrid(count, width, height, aspect, gap)
        return CallGridFit(fit.columns, fit.tileWidth)
    }
}
