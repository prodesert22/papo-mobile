package chat.papo.mobile.chat

import chat.papo.mobile.media.MediaCache

/**
 * Avatares de autores de webhook que ficam fora do servidor da conta (ver [externalAvatarUrl]). Cada conta tem o seu, sobre o
 * cache de mídia cifrado dela: nada é compartilhado entre contas (regra 4), nem a imagem, mesmo que duas contas vejam o mesmo
 * endereço. O [client] é um só do app e não carrega estado de conta.
 *
 * O nome no cache é o próprio endereço já conferido ([cacheName]): o cache o transforma em HMAC para dar nome ao arquivo, então
 * nem o endereço nem a imagem ficam legíveis em disco. O endereço de um avatar do Discord leva o hash da imagem, então um avatar
 * que muda vira outro endereço e outra entrada; por isso, diferente do avatar de webhook do servidor, a imagem guardada não
 * precisa ser renovada. O cache junta pedidos simultâneos do mesmo endereço num só, lembra durante a sessão o que o servidor
 * disse que não existe, e depois de uma falha só tenta de novo passada a janela dele (`holdFailures`): nenhuma falha
 * vira laço de pedidos, e quem chama mostra as iniciais.
 */
class ExternalAvatars(private val client: ExternalAvatarClient, private val media: MediaCache) {
    /**
     * A imagem de [url]: a guardada, ou a buscada uma vez e guardada. Nulo se [url] não é permitido, ou se a CDN diz que não há
     * imagem utilizável. Lança, sem buscar de novo antes da janela do cache, se a busca falhou há pouco.
     */
    suspend fun get(url: String): ByteArray? {
        val checked = externalAvatarUrl(url) ?: return null
        return media.get(cacheNameOf(checked), holdFailures = true) { client.fetch(checked) }
    }

    companion object {
        /** O nome, no cache de mídia, da imagem de [url] ([externalAvatarUrl] a confere), ou nulo se ela não é permitida. */
        fun cacheName(url: String): String? = externalAvatarUrl(url)?.let(::cacheNameOf)

        private fun cacheNameOf(checked: String) = "external-avatar/$checked"
    }
}
