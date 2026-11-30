package chat.papo.mobile.platform

import chat.papo.mobile.chat.MAX_NOTIFICATION_IMAGE_BYTES
import java.security.SecureRandom

/**
 * As miniaturas que as notificações mostram, só na memória (regra 8: nenhum arquivo em disco, nem do sistema nem de biblioteca).
 * O [NotificationImageProvider] as entrega ao sistema por um endereço com um token aleatório. Cada imagem pertence a uma
 * notificação ([owner], a marca dela) e a uma linha dela ([lineId]):
 *  - só se guarda e só se serve enquanto o depósito está aberto ([open]); [close] (o app bloqueou) esquece tudo e o provedor
 *    deixa de entregar, de modo que a imagem de uma notificação que o sistema ainda não leu, ou que ele lê de novo, não carrega mais;
 *  - passa de [maxImages] imagens ou [maxBytes] bytes e sai a mais antiga;
 *  - uma notificação trocada ([retain]) ou tirada ([drop]) solta as imagens que já não mostra.
 * Cada token que sai do depósito é avisado a [released], fora do bloqueio, para o aviso ao sistema não segurar quem lê.
 */
class NotificationImageStore(
    private val maxImages: Int = MAX_IMAGES,
    private val maxBytes: Int = MAX_BYTES,
    private val random: SecureRandom = SecureRandom(),
    private val released: (String) -> Unit = {},
) {
    /** Uma miniatura: o tipo dela (já lido dos bytes) e os bytes, sem cópia (ninguém os altera). */
    class Image(val mimeType: String, val bytes: ByteArray)

    private class Entry(val owner: String, val lineId: String, val image: Image)

    // Do mais antigo para o mais novo: passando do limite sai o primeiro.
    private val entries = LinkedHashMap<String, Entry>()
    private var serving = false
    private var total = 0

    /** O depósito guarda e serve imagens? */
    @Synchronized
    fun isServing(): Boolean = serving

    @Synchronized
    fun open() {
        serving = true
    }

    /** Para de servir e esquece todas as imagens. */
    fun close() {
        val gone = ArrayList<String>()
        synchronized(this) {
            serving = false
            gone += entries.keys
            entries.clear()
            total = 0
        }
        gone.forEach(released)
    }

    /**
     * Guarda [bytes] como a imagem da linha [lineId] da notificação [owner] e devolve o token, ou nulo se o depósito está fechado ou a
     * imagem passa do que cabe. A mesma linha com os mesmos bytes mantém o token (a notificação refeita aponta para o mesmo endereço).
     */
    fun put(owner: String, lineId: String, mimeType: String, bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_NOTIFICATION_IMAGE_BYTES || bytes.size > maxBytes) return null
        val gone = ArrayList<String>()
        val token = synchronized(this) {
            if (!serving) return null
            val same = entries.entries.firstOrNull { it.value.owner == owner && it.value.lineId == lineId }
            if (same != null && same.value.image.bytes.contentEquals(bytes)) return same.key
            if (same != null) remove(same.key, gone)
            val created = newToken()
            entries[created] = Entry(owner, lineId, Image(mimeType, bytes))
            total += bytes.size
            while (entries.size > maxImages || total > maxBytes) remove(entries.keys.first(), gone)
            created
        }
        gone.forEach(released)
        return token
    }

    /** A imagem de [token], ou nulo se não existe, saiu do depósito ou o depósito está fechado. */
    @Synchronized
    fun imageOf(token: String): Image? = if (serving) entries[token]?.image else null

    /** A notificação [owner] passou a mostrar só as linhas [lineIds]: as imagens das outras saem. */
    fun retain(owner: String, lineIds: Collection<String>) = removeWhere { it.owner == owner && it.lineId !in lineIds }

    /** A notificação [owner] saiu: as imagens dela saem. */
    fun drop(owner: String) = removeWhere { it.owner == owner }

    /** As notificações cuja marca começa por [prefix] saíram (as de uma conta): as imagens delas saem. */
    fun dropPrefix(prefix: String) = removeWhere { it.owner.startsWith(prefix) }

    private fun removeWhere(matches: (Entry) -> Boolean) {
        val gone = ArrayList<String>()
        synchronized(this) {
            for (token in entries.filterValues(matches).keys) remove(token, gone)
        }
        gone.forEach(released)
    }

    private fun remove(token: String, gone: MutableList<String>) {
        val entry = entries.remove(token) ?: return
        total -= entry.image.bytes.size
        gone += token
    }

    private fun newToken(): String = ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        /** Quantas imagens valem ao mesmo tempo: as notificações mostram poucas linhas, e cada imagem fica inteira na memória. */
        const val MAX_IMAGES = 12

        /** O total de bytes das imagens guardadas. */
        const val MAX_BYTES = 8 * 1024 * 1024

        private const val TOKEN_BYTES = 16
        private val TOKEN = Regex("[0-9a-f]{${TOKEN_BYTES * 2}}")

        /** [text] tem a forma de um token desta classe? Um endereço qualquer não passa nem chega ao depósito. */
        fun isToken(text: String): Boolean = TOKEN.matches(text)
    }
}
