package chat.papo.mobile

import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.avatarSourceOf
import chat.papo.mobile.chat.externalAvatarUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A lista fixa de CDNs de avatar e o que se confere num endereço antes de o app buscá-lo. */
class ExternalAvatarUrlTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val avatar = "https://cdn.discordapp.com/avatars/123456789012345678/$hash.png"

    private fun rejected(url: String?) = assertNull(externalAvatarUrl(url), url)

    // O que vale

    @Test
    fun avatarDeUsuarioOuWebhookNaCdnDoDiscordVale() {
        assertEquals(avatar, externalAvatarUrl(avatar))
    }

    @Test
    fun osOutrosCaminhosDeAvatarDocumentadosValem() {
        val animated = "https://cdn.discordapp.com/avatars/123456789012345678/a_$hash.gif"
        val default = "https://cdn.discordapp.com/embed/avatars/3.png"
        val member = "https://cdn.discordapp.com/guilds/111/users/222/avatars/$hash.webp"
        listOf(animated, default, member).forEach { assertEquals(it, externalAvatarUrl(it)) }
    }

    @Test
    fun oOutroServidorDaListaVale() {
        val url = "https://media.discordapp.net/avatars/123456789012345678/$hash.jpg"
        assertEquals(url, externalAvatarUrl(url))
    }

    @Test
    fun cadaExtensaoDeImagemVale() {
        listOf("png", "jpg", "jpeg", "webp", "gif").forEach {
            assertEquals("https://cdn.discordapp.com/avatars/1/$hash.$it", externalAvatarUrl("https://cdn.discordapp.com/avatars/1/$hash.$it"))
        }
    }

    @Test
    fun oNomeDoServidorComMaiusculasViraMinusculas() {
        assertEquals(avatar, externalAvatarUrl(avatar.replace("cdn.discordapp.com", "CDN.DiscordApp.COM")))
    }

    @Test
    fun sizeEAnimatedValemEOResultadoTemSempreAMesmaOrdem() {
        val canonical = "$avatar?size=128&animated=true"
        assertEquals("$avatar?size=128", externalAvatarUrl("$avatar?size=128"))
        assertEquals("$avatar?animated=false", externalAvatarUrl("$avatar?animated=false"))
        assertEquals(canonical, externalAvatarUrl("$avatar?size=128&animated=true"))
        assertEquals(canonical, externalAvatarUrl("$avatar?animated=true&size=128"))
    }

    @Test
    fun umaInterrogacaoSemParametrosSomeDoResultado() {
        assertEquals(avatar, externalAvatarUrl("$avatar?"))
    }

    // Esquema, servidor, porta e quem aparece antes do servidor

    @Test
    fun oEsquemaEmMaiusculasVale() {
        assertEquals(avatar, externalAvatarUrl(avatar.replace("https://", "HTTPS://")))
    }

    @Test
    fun httpNaoVale() {
        rejected(avatar.replace("https://", "http://"))
    }

    @Test
    fun outroEsquemaOuSemEsquemaNaoVale() {
        rejected("//cdn.discordapp.com/avatars/1/$hash.png")
        rejected("cdn.discordapp.com/avatars/1/$hash.png")
        rejected("/avatars/1/$hash.png")
        rejected("ftp://cdn.discordapp.com/avatars/1/$hash.png")
        rejected("javascript:alert(1)")
        rejected("data:image/png;base64,AAAA")
    }

    @Test
    fun outroServidorNaoVale() {
        rejected("https://avatars.example.test/avatars/1/$hash.png")
        rejected("https://discordapp.com/avatars/1/$hash.png")
        rejected("https://cdn.discord.com/avatars/1/$hash.png")
        rejected("https://images-ext-1.discordapp.net/avatars/1/$hash.png")
    }

    @Test
    fun nomeParecidoComOServidorDaListaNaoVale() {
        rejected("https://cdn.discordapp.com.exemplo.test/avatars/1/$hash.png")
        rejected("https://exemplo.test/cdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://notcdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://xcdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://evil-cdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com./avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com.:443/avatars/1/$hash.png")
        rejected("https://cdn%2ediscordapp.com/avatars/1/$hash.png")
    }

    @Test
    fun enderecoNumericoNaoVale() {
        rejected("https://162.159.135.233/avatars/1/$hash.png")
        rejected("https://[2606:4700::6810:84e5]/avatars/1/$hash.png")
        rejected("https://2722284517/avatars/1/$hash.png")
    }

    @Test
    fun portaNaoPadraoNaoVale() {
        rejected("https://cdn.discordapp.com:8443/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com:443/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com:0/avatars/1/$hash.png")
    }

    @Test
    fun usuarioESenhaNaoValem() {
        rejected("https://usuario:senha@cdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://usuario@cdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com@exemplo.test/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com:senha@exemplo.test/avatars/1/$hash.png")
        rejected("https://@cdn.discordapp.com/avatars/1/$hash.png")
    }

    @Test
    fun barraInvertidaNaoVale() {
        rejected("https://cdn.discordapp.com\\@exemplo.test/avatars/1/$hash.png")
        rejected("https://exemplo.test\\@cdn.discordapp.com/avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com/avatars\\1/$hash.png")
    }

    // Tamanho e caracteres

    @Test
    fun enderecoMuitoLongoNaoVale() {
        rejected("$avatar?size=${"1".repeat(600)}")
        rejected("https://cdn.discordapp.com/avatars/1/${"a".repeat(600)}.png")
        rejected("https://cdn.discordapp.com/${"avatars/".repeat(100)}1/$hash.png")
    }

    @Test
    fun espacoQuebraDeLinhaEControleNaoValem() {
        rejected(" $avatar")
        rejected("$avatar ")
        rejected("$avatar\n")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.png\u0000")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.p ng")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.png\t")
    }

    @Test
    fun caractereForaDoAsciiEPorcentoNaoValem() {
        rejected("https://cdn.discordapp.com/avatars/１２３/$hash.png")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.png‮")
        rejected("https://cdn.discordapp.com/avatars/1/%30$hash.png")
        rejected("https://cdn.discordapp.com/avatars/1/%2e%2e/$hash.png")
        rejected("$avatar?size=%31")
    }

    @Test
    fun nuloEVazioNaoValem() {
        rejected(null)
        rejected("")
        rejected("   ")
    }

    // Caminho

    @Test
    fun caminhoQueNaoEDeAvatarNaoVale() {
        rejected("https://cdn.discordapp.com/")
        rejected("https://cdn.discordapp.com/attachments/1/2/$hash.png")
        rejected("https://cdn.discordapp.com/emojis/1.png")
        rejected("https://cdn.discordapp.com/icons/1/$hash.png")
        rejected("https://media.discordapp.net/external/$hash/https/exemplo.test/a.png")
        rejected("https://media.discordapp.net/stickers/1.gif")
    }

    @Test
    fun caminhoDeAvatarComSobraOuFaltaNaoVale() {
        rejected("https://cdn.discordapp.com/avatars/1/$hash")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.png/")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.png/mais")
        rejected("https://cdn.discordapp.com/avatars/$hash.png")
        rejected("https://cdn.discordapp.com/avatars//$hash.png")
        rejected("https://cdn.discordapp.com//avatars/1/$hash.png")
        rejected("https://cdn.discordapp.com/embed/avatars/123.png")
        rejected("https://cdn.discordapp.com/guilds/1/users/2/avatars")
    }

    @Test
    fun extensaoQueNaoEDeImagemDecodificavelNaoVale() {
        listOf("svg", "html", "js", "bmp", "heic", "png.svg", "PNG").forEach {
            rejected("https://cdn.discordapp.com/avatars/1/$hash.$it")
        }
    }

    @Test
    fun idEHashForaDoFormatoNaoValem() {
        rejected("https://cdn.discordapp.com/avatars/abc/$hash.png")
        rejected("https://cdn.discordapp.com/avatars/${"1".repeat(25)}/$hash.png")
        rejected("https://cdn.discordapp.com/avatars/1/$hash.xyz.png")
        rejected("https://cdn.discordapp.com/avatars/1/ZZZZ.png")
        rejected("https://cdn.discordapp.com/avatars/1/${"a".repeat(65)}.png")
        rejected("https://cdn.discordapp.com/avatars/1/../$hash.png")
        rejected("https://cdn.discordapp.com/avatars/1/./$hash.png")
        rejected("https://cdn.discordapp.com/avatars/../avatars/1/$hash.png")
    }

    @Test
    fun parametroDesconhecidoRepetidoOuForaDoFormatoNaoVale() {
        rejected("$avatar?token=abc")
        rejected("$avatar?size=128&token=abc")
        rejected("$avatar?size=abc")
        rejected("$avatar?size=")
        rejected("$avatar?size=12345")
        rejected("$avatar?size=1&size=2")
        rejected("$avatar?animated=yes")
        rejected("$avatar?animated=true&animated=false")
        rejected("$avatar?size=128#topo")
        rejected("$avatar#topo")
    }

    // A regra de quem tem imagem pedida

    @Test
    fun webhookComCaminhoDoProprioWebhookContinuaPeloServidorDaConta() {
        assertEquals(AvatarSource.Webhook("wh-1"), avatarSourceOf(null, "wh-1", "/webhooks/wh-1/avatar"))
    }

    @Test
    fun webhookComImagemNaCdnDaListaPedeAImagemExterna() {
        assertEquals(AvatarSource.External(avatar), avatarSourceOf(null, "wh-1", avatar))
        assertEquals(AvatarSource.External("$avatar?size=64"), avatarSourceOf("autor", "wh-1", "$avatar?size=64"))
    }

    @Test
    fun webhookComOutroEnderecoContinuaSemImagem() {
        assertNull(avatarSourceOf(null, "wh-1", "https://avatars.example.test/robo.png"))
        assertNull(avatarSourceOf(null, "wh-1", avatar.replace("https://", "http://")))
        assertNull(avatarSourceOf(null, "wh-1", "https://cdn.discordapp.com.exemplo.test/avatars/1/$hash.png"))
        assertNull(avatarSourceOf(null, "wh-1", "/webhooks/wh-2/avatar"))
        assertNull(avatarSourceOf(null, "wh-1", null))
    }

    @Test
    fun mensagemDeUsuarioNuncaPedeImagemExterna() {
        assertEquals(AvatarSource.User("ana"), avatarSourceOf("ana", null, avatar))
        assertNull(avatarSourceOf(null, null, avatar))
    }
}
