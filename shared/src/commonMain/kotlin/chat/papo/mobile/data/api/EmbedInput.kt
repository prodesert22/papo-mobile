package chat.papo.mobile.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Embed customizado de uma mensagem, como `POST /messages` o recebe no campo `embeds` (`EmbedInput` na OpenAPI). Campo
 * vazio fica de fora do JSON ([embedJson]): o servidor trata ausente e vazio do mesmo jeito, e a mensagem sai menor.
 */
@Serializable
data class EmbedInput(
    val title: String? = null,
    val description: String? = null,
    val url: String? = null,
    val color: String? = null,
    @SerialName("site_name") val siteName: String? = null,
    val author: EmbedAuthorInput? = null,
    val footer: EmbedFooterInput? = null,
    val thumbnail: EmbedMediaInput? = null,
    val image: EmbedMediaInput? = null,
    val video: EmbedMediaInput? = null,
    val fields: List<EmbedFieldInput> = emptyList(),
) {
    /** Alguma das mídias aponta para um arquivo que sai junto da mensagem ([EmbedMediaInput.attachmentName]). */
    val referencesFile: Boolean get() = thumbnail?.attachmentName != null || image?.attachmentName != null
}

@Serializable
data class EmbedAuthorInput(
    val name: String? = null,
    val url: String? = null,
    /** URL HTTPS do ícone: o servidor a baixa ao receber a mensagem; o app nunca a abre. */
    @SerialName("icon_url") val iconUrl: String? = null,
)

@Serializable
data class EmbedFooterInput(val text: String)

/** Uma mídia do embed: [url] (HTTPS) ou [attachmentName] (um arquivo da mesma mensagem), nunca os dois. */
@Serializable
data class EmbedMediaInput(
    val url: String? = null,
    @SerialName("attachment_name") val attachmentName: String? = null,
    /** Só o vídeo o exige; nas imagens ele fica de fora e o servidor reconhece o formato pelos bytes. */
    @SerialName("mime_type") val mimeType: String? = null,
)

/** `name` e `value` são obrigatórios na OpenAPI e saem sempre; `inline` falso é o padrão do servidor e fica de fora. */
@Serializable
data class EmbedFieldInput(val name: String, val value: String, val inline: Boolean = false)

/**
 * Um embed pronto para sair: o [input] do JSON e os [files] que ele referencia por `attachment_name`. Cada arquivo
 * tem como [OutgoingFile.name] o nome exato que o JSON cita, porque é por ele que o servidor os liga.
 */
class OutgoingEmbed(val input: EmbedInput, val files: List<OutgoingFile> = emptyList())

/** Sem `explicitNulls` e sem valores padrão: só o que foi preenchido vai no campo `embeds`. */
private val embedJson = Json {
    encodeDefaults = false
    explicitNulls = false
}

private val embedListSerializer = ListSerializer(EmbedInput.serializer())

/** O valor do campo `embeds` do `POST /messages`: um array JSON dentro de uma string. */
fun encodeEmbeds(embeds: List<EmbedInput>): String = embedJson.encodeToString(embedListSerializer, embeds)

/** O inverso de [encodeEmbeds], para a fila de envio guardada. Lança [IllegalArgumentException] se [json] não é este formato. */
fun decodeEmbeds(json: String): List<EmbedInput> = embedJson.decodeFromString(embedListSerializer, json)
