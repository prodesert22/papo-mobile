package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AUDIT_ENTITY_TYPES
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AuditError
import chat.papo.mobile.admin.AuditPhase
import chat.papo.mobile.admin.AvatarDraft
import chat.papo.mobile.admin.WEBHOOK_DISPLAY_NAME_MAX
import chat.papo.mobile.admin.WEBHOOK_NAME_MAX
import chat.papo.mobile.admin.WebhookNameProblem
import chat.papo.mobile.admin.webhookChannels
import chat.papo.mobile.chat.User
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.ui.admin.AuditViewModel
import chat.papo.mobile.ui.admin.WebhooksLoad
import chat.papo.mobile.ui.admin.WebhooksViewModel
import chat.papo.mobile.ui.admin.auditEntityRes
import chat.papo.mobile.ui.admin.auditSentence
import chat.papo.mobile.ui.admin.textRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import platform.Foundation.NSData

internal fun createWebhooks(session: AccountSession, reducer: ImageReducer): AdminWebhooksHandle {
    val (viewModel, store) = storedViewModel { WebhooksViewModel(session, reducer, Dispatchers.IO) }
    return AdminWebhooksHandle(viewModel, session, store)
}

internal fun createAudit(session: AccountSession, actorUnknown: String, targetUnknown: String): AdminAuditHandle {
    val (viewModel, store) = storedViewModel { AuditViewModel(session, TimeZone.currentSystemDefault()) }
    return AdminAuditHandle(viewModel, actorUnknown, targetUnknown, session, store)
}

/** Os tipos de entidade que o filtro da auditoria oferece, cada um com a chave do nome (nula: o próprio tipo serve de texto). */
internal fun entityTypes(): List<AdminEntityType> = AUDIT_ENTITY_TYPES.map { AdminEntityType(it, auditEntityRes(it)?.key) }

class AdminEntityType(val id: String, val titleKey: String?)

class AdminWebhooksHandle internal constructor(
    val viewModel: WebhooksViewModel,
    private val session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    private val pickedAvatar = AdminBytes()

    /** A tela como está agora: os webhooks lidos do servidor, os canais e quem os criou, e as janelas abertas. */
    val screen: Flow<AdminWebhooksData> =
        combine(viewModel.state, viewModel.busy, viewModel.failure, session.chat.channels, session.chat.users) { state, busy, failure, channels, users ->
            val options = webhookChannels(channels)
            val names = channels.associate { it.id to it.name }
            val load = state.load
            val rows = (load as? WebhooksLoad.Ready)?.webhooks.orEmpty()
            // Sem avatar escolhido (ou com a janela fechada) os bytes do anterior saem da memória.
            val picked = state.editing?.avatar as? AvatarDraft.Picked
            val previewData = pickedAvatar.of(picked) { picked?.avatar?.image?.bytes }
            AdminWebhooksData(
                phase = when (load) {
                    WebhooksLoad.Loading -> "loading"
                    WebhooksLoad.Failed -> "failed"
                    is WebhooksLoad.Ready -> if (load.webhooks.isEmpty()) "empty" else "list"
                },
                rows = rows.map { webhook ->
                    AdminWebhookRow(
                        id = webhook.id,
                        name = webhook.name,
                        displayName = webhook.displayName?.takeIf { it.isNotBlank() },
                        channelName = names[webhook.channelId],
                        hasAuthor = webhook.createdBy != null,
                        authorName = webhook.createdBy?.let { users[it]?.displayName },
                        avatarVersion = state.avatarVersions[webhook.id] ?: 0,
                    )
                },
                hasChannels = options.isNotEmpty(),
                form = state.form?.let { form ->
                    val problem = if (form.name.isEmpty()) null else form.nameProblem
                    AdminWebhookFormData(
                        name = form.name,
                        nameProblem = when (problem) {
                            WebhookNameProblem.Empty -> "empty"
                            WebhookNameProblem.TooLong -> "too_long"
                            null -> ""
                        },
                        nameMax = WEBHOOK_NAME_MAX,
                        channelId = form.channelId,
                        channels = options.map { AdminNamedId(it.id, it.name) },
                        canCreate = form.canCreate,
                    )
                },
                editing = state.editing?.let { form ->
                    val avatar = form.avatar
                    val webhook = form.webhook
                    AdminWebhookEditData(
                        webhookId = webhook.id,
                        webhookName = webhook.name,
                        displayName = form.displayName,
                        displayTooLong = form.displayNameTooLong,
                        displayMax = WEBHOOK_DISPLAY_NAME_MAX,
                        avatar = when (avatar) {
                            AvatarDraft.Keep -> "keep"
                            AvatarDraft.Remove -> "remove"
                            is AvatarDraft.Picked -> "picked"
                        },
                        pickedData = previewData,
                        initialsName = if (avatar == AvatarDraft.Remove) form.displayName.ifBlank { webhook.name } else webhook.displayName ?: webhook.name,
                        preparing = form.preparing,
                        refusal = form.refusal?.code(),
                        canSave = form.canSave,
                        avatarVersion = state.avatarVersions[webhook.id] ?: 0,
                    )
                },
                created = state.created?.let { AdminWebhookSecret(it.token, viewModel.urlOf(it.id)) },
                revoking = state.revoking?.name,
                busy = busy,
                failureKey = failure?.textRes()?.key,
                failureIsNotFound = failure == AdminFailure.NotFound,
            )
        }

    fun reload() = viewModel.reload()

    fun openForm() = viewModel.openForm()

    fun closeForm() = viewModel.closeForm()

    fun setName(value: String) = viewModel.setName(value)

    fun setChannel(id: String) = viewModel.setChannel(id)

    fun create() = viewModel.create()

    /** Apaga o token do estado: o diálogo que o mostrava fechou. */
    fun dismissCreated() = viewModel.dismissCreated()

    fun openEdit(id: String) {
        val webhook = (viewModel.state.value.load as? WebhooksLoad.Ready)?.webhooks?.firstOrNull { it.id == id } ?: return
        viewModel.openEdit(webhook)
    }

    fun closeEdit() = viewModel.closeEdit()

    fun setDisplayName(value: String) = viewModel.setDisplayName(value)

    fun removeAvatar() = viewModel.removeAvatar()

    fun keepAvatar() = viewModel.keepAvatar()

    fun pickAvatar(file: OutgoingFile) = viewModel.pickAvatar(file)

    fun save() = viewModel.save()

    fun askRevoke(id: String) {
        val webhook = (viewModel.state.value.load as? WebhooksLoad.Ready)?.webhooks?.firstOrNull { it.id == id } ?: return
        viewModel.askRevoke(webhook)
    }

    fun cancelRevoke() = viewModel.cancelRevoke()

    fun confirmRevoke() = viewModel.confirmRevoke()

    fun dismissFailure() = viewModel.dismissFailure()
}

/** Um webhook da lista; [channelName] nulo é um canal que já não existe, [authorName] nulo (com [hasAuthor]) quem já saiu. */
class AdminWebhookRow(
    val id: String,
    val name: String,
    val displayName: String?,
    val channelName: String?,
    val hasAuthor: Boolean,
    val authorName: String?,
    /** Quantas vezes este aparelho trocou o avatar: uma mudança faz a linha pedir a imagem de novo. */
    val avatarVersion: Int,
)

class AdminWebhookFormData(
    val name: String,
    /** `""`, `"empty"` ou `"too_long"`; vazio enquanto nada foi digitado. */
    val nameProblem: String,
    val nameMax: Int,
    val channelId: String?,
    /** Os canais em que dá para criar um webhook (texto e voz, não categoria). */
    val channels: List<AdminNamedId>,
    val canCreate: Boolean,
)

class AdminWebhookEditData(
    val webhookId: String,
    val webhookName: String,
    val displayName: String,
    val displayTooLong: Boolean,
    val displayMax: Int,
    /** O que a edição faz com o avatar: `"keep"`, `"remove"` ou `"picked"`. */
    val avatar: String,
    /** A imagem escolhida, já reduzida, para a prévia; nula fora de `"picked"`. */
    val pickedData: NSData?,
    /** O nome de que saem as iniciais quando o avatar não é uma imagem. */
    val initialsName: String,
    val preparing: Boolean,
    val refusal: String?,
    val canSave: Boolean,
    val avatarVersion: Int,
)

/** O token de um webhook recém-criado e o endereço de envio dele: o token é um segredo que o servidor só mostra agora. */
class AdminWebhookSecret(val token: String, val url: String)

class AdminWebhooksData(
    /** `"loading"`, `"failed"`, `"empty"` ou `"list"`. */
    val phase: String,
    val rows: List<AdminWebhookRow>,
    /** Há um canal em que um webhook pode ser criado. */
    val hasChannels: Boolean,
    val form: AdminWebhookFormData?,
    val editing: AdminWebhookEditData?,
    val created: AdminWebhookSecret?,
    /** O nome do webhook que espera a confirmação de revogação. */
    val revoking: String?,
    val busy: Boolean,
    val failureKey: String?,
    /** A falha é um 404: ao criar, quer dizer que o canal escolhido sumiu. */
    val failureIsNotFound: Boolean,
)

class AdminAuditHandle internal constructor(
    val viewModel: AuditViewModel,
    private val actorUnknown: String,
    private val targetUnknown: String,
    session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    /** As linhas já montadas, por id: uma linha da auditoria não muda, e a lista cresce de 100 em 100. */
    private val rows = HashMap<String, AdminAuditRow>()
    private var rowsUsers: Map<String, User>? = null

    /** A tela como está agora: o registro lido, os filtros em vigor e a janela de filtros. */
    val screen: Flow<AdminAuditData> = combine(viewModel.state, session.chat.users) { state, users ->
        // O nome de quem sofreu a ação vem dos usuários: se eles mudaram, as frases se refazem.
        if (users !== rowsUsers) {
            rows.clear()
            rowsUsers = users
        }
        val list = state.list
        val draft = state.draft
        AdminAuditData(
            phase = when (list.phase) {
                AuditPhase.Loading -> "loading"
                AuditPhase.Idle -> "idle"
                AuditPhase.LoadingMore -> "loading_more"
                AuditPhase.Failed -> "failed"
                AuditPhase.MoreFailed -> "more_failed"
            },
            error = when (list.error) {
                AuditError.RateLimited -> "rate_limited"
                AuditError.Forbidden -> "forbidden"
                AuditError.SessionEnded -> "session_ended"
                AuditError.Other -> "other"
                null -> ""
            },
            rows = list.entries.map { entry ->
                rows.getOrPut(entry.id) {
                    val actor = entry.actorUsername.ifBlank { actorUnknown }
                    val target = entry.targetUserId?.let { users[it]?.displayName } ?: targetUnknown
                    val sentence = auditSentence(entry, actor, target)
                    AdminAuditRow(entry.id, sentence.res.key, sentence.args, parseInstant(entry.createdAt)?.formatDateTime().orEmpty())
                }
            },
            hasMore = list.hasMore,
            cursor = list.cursor,
            activeFilters = state.filter.activeCount,
            draft = draft?.let {
                AdminAuditFilterData(
                    action = it.action,
                    actorId = it.actorId,
                    entityType = it.entityType,
                    since = it.since?.let(::day),
                    until = it.until?.let(::day),
                    rangeInverted = it.rangeInverted,
                )
            },
            actors = if (draft == null) emptyList() else users.values.sortedBy { it.displayName.lowercase() }.map { AdminNamedId(it.id, it.displayName) },
        )
    }

    fun refresh() = viewModel.refresh()

    /** Lê a página seguinte, se há uma e nenhuma leitura corre; a tela chama quando a lista chega ao fim. */
    fun loadMore() = viewModel.loadMore()

    fun retry() = viewModel.retry()

    fun openFilters() = viewModel.openFilters()

    fun closeFilters() = viewModel.closeFilters()

    fun setAction(value: String) = viewModel.editFilters { it.copy(action = value) }

    /** Quem fez: [id] nulo (ou vazio) é qualquer pessoa. */
    fun setActor(id: String?) = viewModel.editFilters { it.copy(actorId = id?.takeIf { value -> value.isNotEmpty() }) }

    /** Liga o tipo [id]; tocar no que já está ligado o desliga. */
    fun toggleEntity(id: String) = viewModel.editFilters { it.copy(entityType = if (it.entityType == id) null else id) }

    /** O primeiro dia do filtro, na folhinha do aparelho; uma data que não existe não muda nada. */
    fun setSince(year: Int, month: Int, day: Int) {
        val date = dateOf(year, month, day) ?: return
        viewModel.editFilters { it.copy(since = date) }
    }

    fun clearSince() = viewModel.editFilters { it.copy(since = null) }

    fun setUntil(year: Int, month: Int, day: Int) {
        val date = dateOf(year, month, day) ?: return
        viewModel.editFilters { it.copy(until = date) }
    }

    fun clearUntil() = viewModel.editFilters { it.copy(until = null) }

    fun applyFilters() = viewModel.applyFilters()

    fun clearFilters() = viewModel.clearFilters()

    private fun dateOf(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate(year, month, day)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun day(date: LocalDate) = AdminDay(date.year, date.month.ordinal + 1, date.day)
}

/** Uma linha da auditoria: a frase é [key] (uma chave do strings.xml) com [args] nos marcadores `%1$s`, `%2$s`... */
class AdminAuditRow(val id: String, val key: String, val args: List<String>, val time: String)

/** Um dia do calendário do aparelho: [month] de 1 a 12. */
class AdminDay(val year: Int, val month: Int, val day: Int)

class AdminAuditFilterData(
    val action: String,
    val actorId: String?,
    val entityType: String?,
    val since: AdminDay?,
    val until: AdminDay?,
    /** O primeiro dia é depois do último: o servidor não acharia nada. */
    val rangeInverted: Boolean,
)

class AdminAuditData(
    /** `"loading"`, `"idle"`, `"loading_more"`, `"failed"` ou `"more_failed"`. */
    val phase: String,
    /** Por que a última leitura falhou: `""`, `"rate_limited"`, `"forbidden"`, `"session_ended"` ou `"other"`. */
    val error: String,
    val rows: List<AdminAuditRow>,
    val hasMore: Boolean,
    /** O id da última linha lida, que muda a cada página: a tela o usa para pedir a seguinte uma vez por página. */
    val cursor: String?,
    val activeFilters: Int,
    /** Os filtros que a janela está montando; nulo com a janela fechada. */
    val draft: AdminAuditFilterData?,
    /** Quem pode ser escolhido em "quem fez" (só com a janela aberta), por nome. */
    val actors: List<AdminNamedId>,
)
