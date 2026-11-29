package chat.papo.mobile.chat

import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.appendPathSegments

/**
 * Os únicos servidores, fora o da conta, de onde o app busca a imagem de um autor de webhook. A lista é fixa no código, de
 * propósito: não há opção nem configuração que a mude. São as CDNs de avatar do Discord, a origem de quem escreve por uma
 * ponte com ele: `cdn.discordapp.com` é a CDN documentada para avatares de usuário, de membro e padrão; `media.discordapp.net`
 * é o outro nome de host da mesma CDN de mídia (a documentação só o cita para figurinhas) e serve os mesmos caminhos.
 * O nome tem de ser igual, não terminar com ele: `cdn.discordapp.com.exemplo.test` e endereços numéricos não valem.
 */
internal val EXTERNAL_AVATAR_HOSTS: Set<String> = setOf("cdn.discordapp.com", "media.discordapp.net")

/** Um endereço maior que isto nunca é de avatar (os do Discord têm menos de 150 caracteres). */
private const val MAX_URL_LENGTH = 512

private const val SIZE = "size"
private const val ANIMATED = "animated"

private const val SNOWFLAKE ="[0-9]{1,20}"
private const val IMAGE_HASH = "(?:a_)?[0-9a-f]{1,64}"
private const val IMAGE_EXTENSION = "(?:png|jpg|jpeg|webp|gif)"

/**
 * Os caminhos de avatar da CDN do Discord (https://docs.discord.com/developers/reference#image-formatting): o de usuário e de
 * webhook (`avatars/<id>/<hash>`), o padrão (`embed/avatars/<n>`) e o de membro de um servidor
 * (`guilds/<id>/users/<id>/avatars/<hash>`). Cada um é conferido segmento a segmento, e só com a extensão de uma imagem.
 */
private val AVATAR_PATHS = listOf(
    Regex("avatars/$SNOWFLAKE/$IMAGE_HASH\\.$IMAGE_EXTENSION"),
    Regex("embed/avatars/[0-9]{1,2}\\.$IMAGE_EXTENSION"),
    Regex("guilds/$SNOWFLAKE/users/$SNOWFLAKE/avatars/$IMAGE_HASH\\.$IMAGE_EXTENSION"),
)

private val SIZE_VALUE = Regex("[0-9]{1,4}")

/**
 * O endereço de [avatarUrl] como o app o busca e o guarda, ou nulo se ele não é de um avatar numa CDN da lista
 * ([EXTERNAL_AVATAR_HOSTS]). `external_author.avatar_url` é texto de quem escreve: nada além do que está abaixo é aceito, e o
 * resultado é remontado só com as partes conferidas, nunca o texto recebido.
 *
 * Vale `https` (nunca `http`), o nome do servidor igual a um da lista (maiúsculas à parte), a porta padrão, sem usuário nem
 * senha nem fragmento, no máximo [MAX_URL_LENGTH] caracteres, só caracteres ASCII visíveis e sem `%`, `\` nem `@` (nada que
 * dois leitores de URL entendam de maneiras diferentes), um caminho de avatar ([AVATAR_PATHS]) e, de parâmetros, só `size`
 * (de um a quatro dígitos) e `animated` (`true` ou `false`), no máximo uma vez cada. Vários endereços do mesmo avatar (a ordem
 * dos parâmetros, maiúsculas no nome do servidor) dão o mesmo resultado, que é o nome dele no cache.
 */
fun externalAvatarUrl(avatarUrl: String?): String? {
    if (avatarUrl == null || avatarUrl.length > MAX_URL_LENGTH) return null
    if (!avatarUrl.all { it.code in 0x21..0x7E && it != '%' && it != '\\' && it != '@' }) return null
    val url = runCatching { Url(avatarUrl) }.getOrNull() ?: return null
    val host = url.host.lowercase()
    if (url.protocol != URLProtocol.HTTPS || host !in EXTERNAL_AVATAR_HOSTS) return null
    // Sem `@` (conferido acima), um `:` antes da primeira `/` só pode ser porta; o Ktor mostra `:0` e a ausência de porta iguais.
    if (avatarUrl.substringAfter("://").substringBefore('/').contains(':')) return null
    if (url.user != null || url.password != null || url.fragment.isNotEmpty()) return null
    val path = url.encodedPath.removePrefix("/")
    if (AVATAR_PATHS.none { it.matches(path) }) return null

    val names = url.parameters.names()
    if (!names.all { it == SIZE || it == ANIMATED }) return null
    val size = url.parameters.getAll(SIZE).orEmpty()
    val animated = url.parameters.getAll(ANIMATED).orEmpty()
    if (size.size > 1 || animated.size > 1) return null
    if (size.any { !SIZE_VALUE.matches(it) } || animated.any { it != "true" && it != "false" }) return null

    return URLBuilder(protocol = URLProtocol.HTTPS, host = host).apply {
        appendPathSegments(path.split('/'))
        size.firstOrNull()?.let { parameters.append(SIZE, it) }
        animated.firstOrNull()?.let { parameters.append(ANIMATED, it) }
    }.buildString()
}

