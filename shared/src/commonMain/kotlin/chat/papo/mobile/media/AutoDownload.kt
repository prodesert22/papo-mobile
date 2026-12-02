package chat.papo.mobile.media

import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** O tipo de rede por onde o aparelho sai agora, para o download automático de mídia. */
enum class NetworkKind {
    /** Rede sem cobrança por uso: Wi‑Fi, cabo. */
    WiFi,

    /** Rede cobrada por uso: dados móveis, ou um Wi‑Fi marcado como limitado (o roteador do celular de alguém). */
    Mobile,

    /** Dados móveis fora da operadora do chip. */
    Roaming,
}

/**
 * A rede de agora segundo o que o sistema diz dela: em roaming quando é celular fora da operadora; Wi‑Fi quando não é
 * cobrada por uso; dados móveis no resto. Sem rede (ou sem saber), vale a regra dos dados móveis: o que já está guardado no
 * aparelho aparece de qualquer jeito, e o resto espera.
 */
fun networkKind(connected: Boolean, notMetered: Boolean, cellular: Boolean, roaming: Boolean): NetworkKind = when {
    !connected -> NetworkKind.Mobile
    cellular && roaming -> NetworkKind.Roaming
    notMetered -> NetworkKind.WiFi
    else -> NetworkKind.Mobile
}

/** A rede de agora, que a plataforma acompanha. */
interface NetworkMonitor {
    val kind: StateFlow<NetworkKind>
}

/** Uma rede que nunca muda; serve aos testes e às plataformas sem acompanhamento da rede. */
class FixedNetwork(kind: NetworkKind = NetworkKind.WiFi) : NetworkMonitor {
    override val kind: StateFlow<NetworkKind> = MutableStateFlow(kind)
}

/**
 * O que o app baixa sozinho ao mostrar uma conversa. Áudios, vídeos e arquivos nunca baixam sozinhos (só tocam ou baixam no
 * toque), avatares, ícones e emojis do servidor sempre baixam, e o visualizador em tela cheia baixa o que se abre nele.
 */
enum class AutoMedia(internal val token: String) {
    /** As miniaturas e os originais de imagens e GIFs anexados que a conversa mostra. */
    Photos("photos"),

    /** A capa de um vídeo anexado (a miniatura do servidor, ou um quadro tirado do vídeo, que baixa o começo dele). */
    Videos("videos"),

    /** A imagem das prévias de links: a do cartão, a do GIF (Tenor, GIPHY, KLIPY), a capa do YouTube e o ícone do autor. */
    Links("links"),
}

/** O que cada rede baixa sozinha. */
data class AutoDownloadChoice(val wifi: Set<AutoMedia>, val mobile: Set<AutoMedia>, val roaming: Set<AutoMedia>) {
    fun on(network: NetworkKind): Set<AutoMedia> = when (network) {
        NetworkKind.WiFi -> wifi
        NetworkKind.Mobile -> mobile
        NetworkKind.Roaming -> roaming
    }

    fun with(network: NetworkKind, kinds: Set<AutoMedia>): AutoDownloadChoice = when (network) {
        NetworkKind.WiFi -> copy(wifi = kinds)
        NetworkKind.Mobile -> copy(mobile = kinds)
        NetworkKind.Roaming -> copy(roaming = kinds)
    }

    companion object {
        /**
         * Como no WhatsApp: tudo no Wi‑Fi, fotos nos dados móveis e nada em roaming. As prévias de links, que no WhatsApp vêm
         * dentro da mensagem e sempre aparecem, também baixam nos dados móveis; as capas de vídeo, que podem custar alguns MB
         * cada, não.
         */
        val Default = AutoDownloadChoice(
            wifi = AutoMedia.entries.toSet(),
            mobile = setOf(AutoMedia.Photos, AutoMedia.Links),
            roaming = emptySet(),
        )
    }
}

/**
 * As escolhas do download automático, do app (valem para todas as contas), e a rede de agora. Ficam nas preferências do
 * app, uma chave por rede; uma rede nunca escolhida usa [AutoDownloadChoice.Default].
 */
class AutoDownloadSettings(private val prefs: AppPrefs, val network: NetworkMonitor) {
    private val _choice = MutableStateFlow(read())
    val choice: StateFlow<AutoDownloadChoice> = _choice.asStateFlow()

    fun set(network: NetworkKind, kinds: Set<AutoMedia>) {
        prefs.putString(key(network), encodeAutoMedia(kinds))
        _choice.value = _choice.value.with(network, kinds)
    }

    private fun read(): AutoDownloadChoice = NetworkKind.entries.fold(AutoDownloadChoice.Default) { choice, network ->
        prefs.getString(key(network))?.let { choice.with(network, decodeAutoMedia(it)) } ?: choice
    }

    private fun key(network: NetworkKind) = "media.autoDownload." + when (network) {
        NetworkKind.WiFi -> "wifi"
        NetworkKind.Mobile -> "mobile"
        NetworkKind.Roaming -> "roaming"
    }
}

/** As categorias como se gravam: separadas por vírgula, na ordem de [AutoMedia]; nenhuma é o texto vazio. */
internal fun encodeAutoMedia(kinds: Set<AutoMedia>): String = AutoMedia.entries.filter { it in kinds }.joinToString(",") { it.token }

/** O contrário de [encodeAutoMedia]; o que não é uma categoria conhecida é ignorado. */
internal fun decodeAutoMedia(text: String): Set<AutoMedia> =
    text.split(',').mapNotNullTo(LinkedHashSet()) { token -> AutoMedia.entries.firstOrNull { it.token == token.trim() } }
