package chat.papo.mobile.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EMBED_COLORS
import chat.papo.mobile.chat.EMBED_VIDEO_TYPES
import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormField
import chat.papo.mobile.chat.EmbedFormMedia
import chat.papo.mobile.chat.EmbedProblem
import chat.papo.mobile.chat.EmbedSpot
import chat.papo.mobile.chat.MAX_EMBED_AUTHOR
import chat.papo.mobile.chat.MAX_EMBED_DESCRIPTION
import chat.papo.mobile.chat.MAX_EMBED_FIELDS
import chat.papo.mobile.chat.MAX_EMBED_FIELD_NAME
import chat.papo.mobile.chat.MAX_EMBED_FIELD_VALUE
import chat.papo.mobile.chat.MAX_EMBED_FOOTER
import chat.papo.mobile.chat.MAX_EMBED_SITE_NAME
import chat.papo.mobile.chat.MAX_EMBED_TITLE
import chat.papo.mobile.chat.MAX_EMBED_TOTAL_TEXT
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.chat.embedUrlHost
import chat.papo.mobile.chat.normalizedColor
import chat.papo.mobile.chat.previewEmbed
import chat.papo.mobile.chat.servedMedia
import chat.papo.mobile.chat.totalText
import chat.papo.mobile.chat.validate
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_back
import chat.papo.mobile.resources.embed_editor_author_icon_label
import chat.papo.mobile.resources.embed_editor_author_name_label
import chat.papo.mobile.resources.embed_editor_author_url_label
import chat.papo.mobile.resources.embed_editor_color_label
import chat.papo.mobile.resources.embed_editor_color_none
import chat.papo.mobile.resources.embed_editor_color_pick
import chat.papo.mobile.resources.embed_editor_counter
import chat.papo.mobile.resources.embed_editor_description_label
import chat.papo.mobile.resources.embed_editor_discard
import chat.papo.mobile.resources.embed_editor_discard_body
import chat.papo.mobile.resources.embed_editor_discard_title
import chat.papo.mobile.resources.embed_editor_field_add
import chat.papo.mobile.resources.embed_editor_field_down
import chat.papo.mobile.resources.embed_editor_field_inline
import chat.papo.mobile.resources.embed_editor_field_name_label
import chat.papo.mobile.resources.embed_editor_field_remove
import chat.papo.mobile.resources.embed_editor_field_up
import chat.papo.mobile.resources.embed_editor_field_value_label
import chat.papo.mobile.resources.embed_editor_fields_count
import chat.papo.mobile.resources.embed_editor_footer_label
import chat.papo.mobile.resources.embed_editor_image
import chat.papo.mobile.resources.embed_editor_media_note
import chat.papo.mobile.resources.embed_editor_media_pick
import chat.papo.mobile.resources.embed_editor_media_picked
import chat.papo.mobile.resources.embed_editor_media_remove
import chat.papo.mobile.resources.embed_editor_media_url_label
import chat.papo.mobile.resources.embed_editor_message_note
import chat.papo.mobile.resources.embed_editor_preview_empty
import chat.papo.mobile.resources.embed_editor_preview_note
import chat.papo.mobile.resources.embed_editor_section_author
import chat.papo.mobile.resources.embed_editor_section_color
import chat.papo.mobile.resources.embed_editor_section_fields
import chat.papo.mobile.resources.embed_editor_section_footer
import chat.papo.mobile.resources.embed_editor_section_media
import chat.papo.mobile.resources.embed_editor_section_preview
import chat.papo.mobile.resources.embed_editor_section_text
import chat.papo.mobile.resources.embed_editor_send
import chat.papo.mobile.resources.embed_editor_site_label
import chat.papo.mobile.resources.embed_editor_thumbnail
import chat.papo.mobile.resources.embed_editor_title
import chat.papo.mobile.resources.embed_editor_title_label
import chat.papo.mobile.resources.embed_editor_total
import chat.papo.mobile.resources.embed_editor_url_label
import chat.papo.mobile.resources.embed_editor_video_type
import chat.papo.mobile.resources.embed_editor_video_url_label
import chat.papo.mobile.resources.embed_problem_attachments
import chat.papo.mobile.resources.embed_problem_bad_color
import chat.papo.mobile.resources.embed_problem_bad_image_type
import chat.papo.mobile.resources.embed_problem_bad_url
import chat.papo.mobile.resources.embed_problem_empty
import chat.papo.mobile.resources.embed_problem_field_incomplete
import chat.papo.mobile.resources.embed_problem_needs_name
import chat.papo.mobile.resources.embed_problem_needs_video_type
import chat.papo.mobile.resources.embed_problem_not_https
import chat.papo.mobile.resources.embed_problem_too_long
import chat.papo.mobile.resources.embed_problem_too_many_fields
import chat.papo.mobile.resources.embed_problem_total_too_long
import chat.papo.mobile.resources.embed_problem_unavailable
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.parseHexColor
import chat.papo.mobile.ui.settings.ConfirmDialog
import chat.papo.mobile.ui.settings.SettingsPadding
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/** Lado maior da imagem da galeria na prévia: o cartão a mostra com até 340 dp, e a miniatura não pesa. */
private const val PREVIEW_IMAGE_PX = 720

private val SwatchSize = 32.dp

/**
 * O editor de embed: todos os atributos de um embed customizado, com a prévia do cartão no alto, que é o mesmo cartão
 * das mensagens ([EmbedPreviewCard]) alimentado pelo formulário. **Enviar** põe o embed, com o texto e os arquivos do
 * compositor, na fila de envio da conversa ([ChatViewModel.sendEmbed]) e volta a ela. Os limites são os do servidor e
 * aparecem como contador e texto de erro no próprio campo; sem nenhum problema o botão fica ligado.
 *
 * O texto vindo de fora é só texto: nada na prévia abre nada, e as imagens por endereço não são baixadas pelo app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmbedEditorScreen(session: AccountSession, chat: ChatViewModel, editor: EmbedEditorViewModel, onBack: () -> Unit) {
    val form by editor.form.collectAsStateWithLifecycle()
    val composer by chat.state.collectAsStateWithLifecycle()
    val access by chat.access.collectAsStateWithLifecycle()
    val users by session.chat.users.collectAsStateWithLifecycle()
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val unicodeEmojis by produceState<UnicodeEmojiCatalog?>(null) {
        value = try {
            UnicodeEmojis.get()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem o catálogo só não há emoji grande na descrição da prévia
        }
    }
    val issues = remember(form, composer.files) { form.validate(composer.files) }
    val problems = remember(issues) { issues.groupBy({ it.spot }, { it.problem }) }
    val canSend = issues.isEmpty() && access.send && composer.editing == null && composer.filesReady

    val dirty = form != EmbedForm()
    var confirmDiscard by remember { mutableStateOf(false) }
    val leave = {
        if (dirty) {
            confirmDiscard = true
        } else {
            onBack()
        }
    }
    // Com algo preenchido, voltar pergunta antes de perder; sem nada, o voltar do sistema sai direto.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = dirty,
        onBackCompleted = { confirmDiscard = true },
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.embed_editor_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.action_back))
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (chat.sendEmbed(form)) {
                                editor.reset()
                                onBack()
                            }
                        },
                        enabled = canSend,
                    ) { Text(stringResource(Res.string.embed_editor_send)) }
                },
            )
        },
    ) { padding ->
        // O teclado encolhe a área rolável: o campo em foco fica à vista. O que o Scaffold já descontou não é descontado de novo.
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = SettingsPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val wholeProblems = problems[EmbedSpot.Whole].orEmpty()
            SectionTitle(stringResource(Res.string.embed_editor_section_preview))
            val embed = remember(form) { form.previewEmbed() }
            if (EmbedProblem.Empty in wholeProblems) {
                Text(stringResource(Res.string.embed_editor_preview_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val served = form.servedMedia()
                val file = served?.file
                val picture = if (file != null) rememberPreview(file, PREVIEW_IMAGE_PX).value else null
                val media = EmbedPreviewMedia(
                    picture = picture,
                    imageHost = served?.takeIf { it.file == null }?.let { embedUrlHost(it.url) },
                    videoHost = embed.video?.url?.let(::embedUrlHost),
                    authorIcon = embed.author?.media != null,
                )
                EmbedPreviewCard(session, embed, media, users, serverEmojis.idByName, unicodeEmojis)
                if (media.imageHost != null || media.videoHost != null || media.authorIcon) {
                    Text(stringResource(Res.string.embed_editor_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            wholeProblems.filter { it != EmbedProblem.Empty }.forEach { ErrorText(it.text()) }
            Text(stringResource(Res.string.embed_editor_message_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle(stringResource(Res.string.embed_editor_section_text))
            EmbedTextField(form.title, { v -> editor.change { it.copy(title = v) } }, stringResource(Res.string.embed_editor_title_label), problems[EmbedSpot.Title], MAX_EMBED_TITLE)
            EmbedTextField(form.url, { v -> editor.change { it.copy(url = v) } }, stringResource(Res.string.embed_editor_url_label), problems[EmbedSpot.Url], link = true)
            EmojiTextField(
                session = session,
                value = form.description,
                onValueChange = { v -> editor.change { it.copy(description = v) } },
                label = stringResource(Res.string.embed_editor_description_label),
                counter = stringResource(Res.string.embed_editor_counter, codePointLength(form.description.trim()), MAX_EMBED_DESCRIPTION),
                enabled = true,
                isError = problems[EmbedSpot.Description] != null,
                minLines = 3,
                maxLines = 8,
            )
            problems[EmbedSpot.Description]?.firstOrNull()?.let { ErrorText(it.text()) }
            EmbedTextField(form.siteName, { v -> editor.change { it.copy(siteName = v) } }, stringResource(Res.string.embed_editor_site_label), problems[EmbedSpot.SiteName], MAX_EMBED_SITE_NAME)

            SectionTitle(stringResource(Res.string.embed_editor_section_color))
            ColorEditor(form.color, problems[EmbedSpot.Color]?.firstOrNull()) { color -> editor.change { it.copy(color = color) } }

            SectionTitle(stringResource(Res.string.embed_editor_section_author))
            EmbedTextField(form.authorName, { v -> editor.change { it.copy(authorName = v) } }, stringResource(Res.string.embed_editor_author_name_label), problems[EmbedSpot.AuthorName], MAX_EMBED_AUTHOR)
            EmbedTextField(form.authorUrl, { v -> editor.change { it.copy(authorUrl = v) } }, stringResource(Res.string.embed_editor_author_url_label), problems[EmbedSpot.AuthorUrl], link = true)
            EmbedTextField(form.authorIconUrl, { v -> editor.change { it.copy(authorIconUrl = v) } }, stringResource(Res.string.embed_editor_author_icon_label), problems[EmbedSpot.AuthorIcon], link = true)

            SectionTitle(stringResource(Res.string.embed_editor_section_fields))
            form.fields.forEachIndexed { index, field ->
                key(field.id) {
                    FieldEditor(
                        field = field,
                        first = index == 0,
                        last = index == form.fields.lastIndex,
                        nameProblems = problems[EmbedSpot.FieldName(field.id)],
                        valueProblems = problems[EmbedSpot.FieldValue(field.id)],
                        onChange = { change -> editor.changeField(field.id, change) },
                        onMove = { by -> editor.moveField(field.id, by) },
                        onRemove = { editor.removeField(field.id) },
                    )
                }
            }
            problems[EmbedSpot.Fields]?.firstOrNull()?.let { ErrorText(it.text()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = editor::addField, enabled = form.fields.size < MAX_EMBED_FIELDS) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.embed_editor_field_add))
                }
                Spacer(Modifier.width(12.dp))
                Text(stringResource(Res.string.embed_editor_fields_count, form.fields.size, MAX_EMBED_FIELDS), style = MaterialTheme.typography.labelMedium)
            }

            SectionTitle(stringResource(Res.string.embed_editor_section_media))
            Text(stringResource(Res.string.embed_editor_media_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MediaEditor(stringResource(Res.string.embed_editor_image), form.image, problems[EmbedSpot.Image]?.firstOrNull()) { media -> editor.change { it.copy(image = media) } }
            MediaEditor(stringResource(Res.string.embed_editor_thumbnail), form.thumbnail, problems[EmbedSpot.Thumbnail]?.firstOrNull()) { media -> editor.change { it.copy(thumbnail = media) } }
            EmbedTextField(form.videoUrl, { v -> editor.change { it.copy(videoUrl = v) } }, stringResource(Res.string.embed_editor_video_url_label), problems[EmbedSpot.VideoUrl], link = true)
            Text(stringResource(Res.string.embed_editor_video_type), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EMBED_VIDEO_TYPES.forEach { type ->
                    val selected = form.videoType == type
                    FilterChip(selected = selected, onClick = { editor.change { it.copy(videoType = if (selected) "" else type) } }, label = { Text(type) })
                }
            }
            problems[EmbedSpot.VideoType]?.firstOrNull()?.let { ErrorText(it.text()) }

            SectionTitle(stringResource(Res.string.embed_editor_section_footer))
            EmbedTextField(form.footer, { v -> editor.change { it.copy(footer = v) } }, stringResource(Res.string.embed_editor_footer_label), problems[EmbedSpot.Footer], MAX_EMBED_FOOTER)

            val total = form.totalText()
            Text(
                stringResource(Res.string.embed_editor_total, total, MAX_EMBED_TOTAL_TEXT),
                style = MaterialTheme.typography.labelMedium,
                color = if (total > MAX_EMBED_TOTAL_TEXT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(Res.string.embed_editor_discard_title),
            body = stringResource(Res.string.embed_editor_discard_body),
            confirm = stringResource(Res.string.embed_editor_discard),
            onDismiss = { confirmDiscard = false },
            onConfirm = {
                confirmDiscard = false
                editor.reset()
                onBack()
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/**
 * Um campo de uma linha (ou mais, com [singleLine] falso). Com [limit] mostra o contador de caracteres como o servidor os
 * conta; o primeiro dos [problems] aparece como texto de erro. [link] tira a maiúscula automática e pede o teclado de endereço.
 */
@Composable
private fun EmbedTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    problems: List<EmbedProblem>?,
    limit: Int? = null,
    link: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = 1,
) {
    val problem = problems?.firstOrNull()
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else maxLines,
        isError = problem != null,
        keyboardOptions = KeyboardOptions(
            capitalization = if (link) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
            keyboardType = if (link) KeyboardType.Uri else KeyboardType.Text,
        ),
        supportingText = if (problem != null || limit != null) {
            {
                Row(Modifier.fillMaxWidth()) {
                    Text(problem?.text().orEmpty(), Modifier.weight(1f))
                    if (limit != null) Text(stringResource(Res.string.embed_editor_counter, codePointLength(value.trim()), limit))
                }
            }
        } else {
            null
        },
    )
}

/** O campo hexadecimal, a paleta de cores e o "sem cor"; [onChange] recebe o texto da cor, vazio para nenhuma. */
@Composable
private fun ColorEditor(color: String, problem: EmbedProblem?, onChange: (String) -> Unit) {
    val current = normalizedColor(color)
    OutlinedTextField(
        value = color,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(Res.string.embed_editor_color_label)) },
        singleLine = true,
        isError = problem != null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        trailingIcon = current?.let(::parseHexColor)?.let { shown ->
            { Box(Modifier.size(20.dp).clip(CircleShape).background(shown)) }
        },
        supportingText = problem?.let { { Text(it.text()) } },
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        EMBED_COLORS.forEach { hex ->
            val swatch = parseHexColor(hex) ?: return@forEach
            val chosen = current == hex
            val label = stringResource(Res.string.embed_editor_color_pick, hex)
            Box(
                Modifier
                    .size(SwatchSize)
                    .clip(CircleShape)
                    .background(swatch)
                    .then(if (chosen) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier)
                    .clickable(role = Role.Button, onClickLabel = label) { onChange(hex) },
            )
        }
        TextButton(onClick = { onChange("") }, enabled = color.isNotEmpty()) { Text(stringResource(Res.string.embed_editor_color_none)) }
    }
}

/** Um campo do embed: nome, valor, "lado a lado", e subir, descer e remover. */
@Composable
private fun FieldEditor(
    field: EmbedFormField,
    first: Boolean,
    last: Boolean,
    nameProblems: List<EmbedProblem>?,
    valueProblems: List<EmbedProblem>?,
    onChange: ((EmbedFormField) -> EmbedFormField) -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EmbedTextField(field.name, { v -> onChange { it.copy(name = v) } }, stringResource(Res.string.embed_editor_field_name_label), nameProblems, MAX_EMBED_FIELD_NAME)
        EmbedTextField(
            field.value, { v -> onChange { it.copy(value = v) } }, stringResource(Res.string.embed_editor_field_value_label), valueProblems, MAX_EMBED_FIELD_VALUE,
            singleLine = false, maxLines = 5,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = field.inline, onCheckedChange = { checked -> onChange { it.copy(inline = checked) } })
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.embed_editor_field_inline), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { onMove(-1) }, enabled = !first) {
                Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(Res.string.embed_editor_field_up))
            }
            IconButton(onClick = { onMove(1) }, enabled = !last) {
                Icon(Icons.Filled.ArrowDownward, contentDescription = stringResource(Res.string.embed_editor_field_down))
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(Res.string.embed_editor_field_remove), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * Uma imagem do embed: o endereço (o servidor a baixa ao enviar) ou uma imagem da galeria, que sai junto da mensagem e o
 * embed cita pelo nome. Escolher da galeria troca o endereço; remover a escolhida volta ao campo do endereço.
 */
@Composable
private fun MediaEditor(title: String, media: EmbedFormMedia, problem: EmbedProblem?, onChange: (EmbedFormMedia) -> Unit) {
    val pick = LocalPlatformUi.current.rememberImagePicker { file -> onChange(EmbedFormMedia(file = file)) }
    val file = media.file
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (file != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(Res.string.embed_editor_media_picked, file.name),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onChange(EmbedFormMedia()) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.embed_editor_media_remove))
                }
            }
        } else {
            OutlinedTextField(
                value = media.url,
                onValueChange = { onChange(EmbedFormMedia(url = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(Res.string.embed_editor_media_url_label)) },
                singleLine = true,
                isError = problem != null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, keyboardType = KeyboardType.Uri),
            )
            OutlinedButton(onClick = pick) { Text(stringResource(Res.string.embed_editor_media_pick)) }
        }
        problem?.let { ErrorText(it.text()) }
    }
}

/** O texto de erro de um problema do embed, em português, com o limite quando há um. */
@Composable
private fun EmbedProblem.text(): String = when (this) {
    is EmbedProblem.TooLong -> stringResource(Res.string.embed_problem_too_long, limit)
    EmbedProblem.BadUrl -> stringResource(Res.string.embed_problem_bad_url)
    EmbedProblem.NotHttps -> stringResource(Res.string.embed_problem_not_https)
    EmbedProblem.BadColor -> stringResource(Res.string.embed_problem_bad_color)
    EmbedProblem.NeedsName -> stringResource(Res.string.embed_problem_needs_name)
    EmbedProblem.FieldIncomplete -> stringResource(Res.string.embed_problem_field_incomplete)
    EmbedProblem.NeedsVideoType -> stringResource(Res.string.embed_problem_needs_video_type)
    EmbedProblem.BadImageType -> stringResource(Res.string.embed_problem_bad_image_type)
    EmbedProblem.Unavailable -> stringResource(Res.string.embed_problem_unavailable)
    is EmbedProblem.TooManyFields -> stringResource(Res.string.embed_problem_too_many_fields, limit)
    is EmbedProblem.TotalTooLong -> stringResource(Res.string.embed_problem_total_too_long, limit)
    is EmbedProblem.Attachments -> stringResource(Res.string.embed_problem_attachments)
    EmbedProblem.Empty -> stringResource(Res.string.embed_problem_empty)
}
