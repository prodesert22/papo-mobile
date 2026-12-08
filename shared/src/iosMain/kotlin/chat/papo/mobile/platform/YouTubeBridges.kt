package chat.papo.mobile.platform

import chat.papo.mobile.chat.youTubeId
import chat.papo.mobile.chat.youTubeWatchUrl
import chat.papo.mobile.data.api.EmbedDto

/**
 * O player do YouTube do iOS, com a mesma página e as mesmas regras de navegação do Android (`YouTubeWebPolicy.kt`). O
 * `WKWebView` dele usa um armazenamento não persistente: nada do WebKit vai para o disco (exceção da regra 8 para o iOS).
 */
object IosYouTube {
    /** O id do vídeo do embed, só quando a página do player é exatamente a do `embed` do YouTube. */
    fun videoId(embed: EmbedDto): String? = youTubeId(embed)

    /** A página constante do player, com o id já validado; null se o id não é válido. */
    fun page(videoId: String, fullscreenButton: Boolean): String? =
        if (chat.papo.mobile.chat.isYouTubeId(videoId)) youTubePage(videoId, fullscreenButton) else null

    /** A origem da página: o id do app, que o YouTube pede no `Referer`. */
    fun baseUrl(bundleId: String): String = youTubeBaseUrl(bundleId)

    /** 0 deixa seguir, 1 cancela, 2 cancela e abre o vídeo no YouTube fora do app. */
    fun navigation(url: String, isMainFrame: Boolean): Int = when (youTubeNavigation(url, isMainFrame)) {
        WebNavigation.Allow -> 0
        WebNavigation.Block -> 1
        WebNavigation.OpenOutside -> 2
    }

    fun watchUrl(videoId: String): String? = youTubeWatchUrl(videoId)
}
