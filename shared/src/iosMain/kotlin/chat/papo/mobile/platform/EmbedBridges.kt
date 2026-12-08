package chat.papo.mobile.platform

import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedProblem
import chat.papo.mobile.chat.MAX_EMBED_FIELDS
import chat.papo.mobile.chat.MAX_EMBED_TOTAL_TEXT
import chat.papo.mobile.chat.totalText
import chat.papo.mobile.chat.validate
import chat.papo.mobile.ui.chat.ChatViewModel
import chat.papo.mobile.ui.chat.EmbedEditorViewModel
import kotlinx.coroutines.flow.StateFlow

/** Um problema do embed para o Swift: a chave do texto (`embed_problem_*`), o limite quando há um e o ponto do formulário. */
class EmbedIssueText(val spot: String, val key: String, val limit: Int)

/**
 * O editor de embed do Android (`EmbedEditorViewModel`, `EmbedForm`) para a tela do iOS. Os pontos do formulário têm os
 * nomes de `EmbedSpot` (`Title`, `Url`, `AuthorIcon`...), os mesmos que [issues] devolve. As imagens vão por endereço: o
 * iOS ainda não escolhe a imagem do embed na galeria.
 */
class EmbedEditorHandle {
    private val editor = EmbedEditorViewModel()

    val form: StateFlow<EmbedForm> get() = editor.form

    fun value(spot: String): String {
        val form = editor.form.value
        return when (spot) {
            "Title" -> form.title
            "Url" -> form.url
            "Description" -> form.description
            "Color" -> form.color
            "SiteName" -> form.siteName
            "AuthorName" -> form.authorName
            "AuthorUrl" -> form.authorUrl
            "AuthorIcon" -> form.authorIconUrl
            "Footer" -> form.footer
            "Image" -> form.image.url
            "Thumbnail" -> form.thumbnail.url
            "VideoUrl" -> form.videoUrl
            "VideoType" -> form.videoType
            else -> ""
        }
    }

    fun set(spot: String, value: String) = editor.change { form ->
        when (spot) {
            "Title" -> form.copy(title = value)
            "Url" -> form.copy(url = value)
            "Description" -> form.copy(description = value)
            "Color" -> form.copy(color = value)
            "SiteName" -> form.copy(siteName = value)
            "AuthorName" -> form.copy(authorName = value)
            "AuthorUrl" -> form.copy(authorUrl = value)
            "AuthorIcon" -> form.copy(authorIconUrl = value)
            "Footer" -> form.copy(footer = value)
            "Image" -> form.copy(image = form.image.copy(url = value))
            "Thumbnail" -> form.copy(thumbnail = form.thumbnail.copy(url = value))
            "VideoUrl" -> form.copy(videoUrl = value)
            "VideoType" -> form.copy(videoType = value)
            else -> form
        }
    }

    /** Os tipos de vídeo que o servidor aceita, na ordem do Android. */
    val videoTypes: List<String> get() = chat.papo.mobile.chat.EMBED_VIDEO_TYPES

    val canAddField: Boolean get() = editor.form.value.fields.size < MAX_EMBED_FIELDS

    fun addField() = editor.addField()

    fun removeField(id: Int) = editor.removeField(id)

    fun moveField(id: Int, by: Int) = editor.moveField(id, by)

    fun setFieldName(id: Int, name: String) = editor.changeField(id) { it.copy(name = name) }

    fun setFieldValue(id: Int, value: String) = editor.changeField(id) { it.copy(value = value) }

    fun setFieldInline(id: Int, inline: Boolean) = editor.changeField(id) { it.copy(inline = inline) }

    val total: Int get() = editor.form.value.totalText()

    val maxTotal: Int get() = MAX_EMBED_TOTAL_TEXT

    val isBlank: Boolean get() = editor.form.value == EmbedForm()

    /** Os problemas do formulário com os anexos do compositor, que saem na mesma mensagem. */
    fun issues(chat: ChatViewModel): List<EmbedIssueText> =
        editor.form.value.validate(chat.state.value.files).map { issue ->
            val spot = issue.spot.toString().substringBefore('(')
            when (val problem = issue.problem) {
                is EmbedProblem.TooLong -> EmbedIssueText(spot, "embed_problem_too_long", problem.limit)
                EmbedProblem.BadUrl -> EmbedIssueText(spot, "embed_problem_bad_url", 0)
                EmbedProblem.NotHttps -> EmbedIssueText(spot, "embed_problem_not_https", 0)
                EmbedProblem.BadColor -> EmbedIssueText(spot, "embed_problem_bad_color", 0)
                EmbedProblem.NeedsName -> EmbedIssueText(spot, "embed_problem_needs_name", 0)
                EmbedProblem.FieldIncomplete -> EmbedIssueText(spot, "embed_problem_field_incomplete", 0)
                EmbedProblem.NeedsVideoType -> EmbedIssueText(spot, "embed_problem_needs_video_type", 0)
                EmbedProblem.BadImageType -> EmbedIssueText(spot, "embed_problem_bad_image_type", 0)
                EmbedProblem.Unavailable -> EmbedIssueText(spot, "embed_problem_unavailable", 0)
                is EmbedProblem.TooManyFields -> EmbedIssueText(spot, "embed_problem_too_many_fields", problem.limit)
                is EmbedProblem.TotalTooLong -> EmbedIssueText(spot, "embed_problem_total_too_long", problem.limit)
                is EmbedProblem.Attachments -> EmbedIssueText(spot, "embed_problem_attachments", 0)
                EmbedProblem.Empty -> EmbedIssueText(spot, "embed_problem_empty", 0)
            }
        }

    /** Envia o embed com o texto, a resposta e os arquivos do compositor; true quando saiu (o formulário se esvazia). */
    fun send(chat: ChatViewModel): Boolean = chat.sendEmbed(editor.form.value).also { if (it) editor.reset() }

    fun close() = editor.reset()
}
