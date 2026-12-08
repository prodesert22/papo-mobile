package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.iconBytes
import chat.papo.mobile.admin.AdminAccess
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.EMOJI_NAME_MAX
import chat.papo.mobile.admin.EmojiNameProblem
import chat.papo.mobile.admin.IconEdit
import chat.papo.mobile.admin.SERVER_NAME_MAX
import chat.papo.mobile.admin.ServerNameProblem
import chat.papo.mobile.admin.ServerPasswordProblem
import chat.papo.mobile.admin.adminAccess
import chat.papo.mobile.admin.adminAreas
import chat.papo.mobile.admin.canDeleteEmoji
import chat.papo.mobile.admin.emojiNameMatches
import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.media.planCrop
import chat.papo.mobile.ui.admin.OverviewState
import chat.papo.mobile.ui.admin.OverviewViewModel
import chat.papo.mobile.ui.admin.EmojisViewModel
import chat.papo.mobile.ui.admin.summaryRes
import chat.papo.mobile.ui.admin.textRes
import chat.papo.mobile.ui.admin.titleRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import platform.Foundation.NSData

/*
 * A administração do servidor no iOS, sobre os ViewModels de `ui/admin/` do Android. O SwiftUI não sabe ler as classes seladas
 * nem os `copy` desses estados (nomes que o Kotlin/Native exporta de um jeito que só a CI macOS confere), então cada área
 * entrega ao Swift uma "foto" achatada do que a tela mostra (`Admin…Data`: textos, números, listas e códigos em texto) e
 * métodos de uma linha para o que a pessoa faz. Os códigos (`"empty"`, `"too_long"`...) são traduzidos pelo Swift para as
 * chaves do strings.xml; só o que o Kotlin já traduz (falhas, áreas, frases da auditoria) sai como chave.
 */

/** Uma área de administração que a conta vê agora: [id] é o nome do [AdminArea]; os textos são chaves do strings.xml. */
data class AdminAreaItem(val id: String, val titleKey: String, val summaryKey: String)

/**
 * A aba que a tela mostra, dadas as áreas de agora e a aba escolhida ([selected], vazio se ainda nenhuma): [lost] quando a escolhida
 * deixou de ser permitida e [selected] já é a primeira que sobrou; [none] quando nenhuma sobrou (a tela avisa e fecha).
 */
class AdminAreaChoice(val selected: String, val lost: Boolean, val none: Boolean)

/** Um nome com o id dele: uma categoria, um cargo, um canal ou um usuário de uma lista de escolha. */
data class AdminNamedId(val id: String, val name: String)

/** Um membro de uma lista da administração, com a cor do cargo dele (se tem). */
class AdminMemberRow(
    val id: String,
    val user: chat.papo.mobile.chat.User,
    val name: String,
    val username: String,
    val hasColor: Boolean,
    val color: Int,
    val banned: Boolean,
    val isMe: Boolean,
)

class AdminOverviewHandle internal constructor(val viewModel: OverviewViewModel, store: ViewModelStore) : ScreenHandle(store) {
    private val serverIcon = AdminBytes()
    private val pickedIcon = AdminBytes()

    /** A tela como está agora; muda a cada passo do ViewModel. */
    val screen: Flow<AdminOverviewData> = combine(viewModel.state, viewModel.busy, viewModel.failure) { state, busy, failure ->
        overviewData(state, busy, failure)
    }

    fun reload() = viewModel.load()

    fun setName(value: String) = viewModel.setName(value)

    fun setPublic(value: Boolean) = viewModel.setPublic(value)

    fun setPassword(value: String) = viewModel.setPassword(value)

    fun removeIcon() = viewModel.removeIcon()

    fun keepIcon() = viewModel.keepIcon()

    fun pick(file: OutgoingFile) = viewModel.pick(file)

    fun save() = viewModel.save()

    fun cancelSave() = viewModel.cancelSave()

    fun confirmSave() = viewModel.confirmSave()

    fun dismissFailure() = viewModel.dismissFailure()

    private fun overviewData(state: OverviewState, busy: Boolean, failure: AdminFailure?): AdminOverviewData {
        val server = state.server
        val draft = state.draft
        val icon = draft.icon
        val current = serverIcon.of(server) { server?.iconBytes() }
        val replace = icon as? IconEdit.Replace
        val picked = pickedIcon.of(replace) { replace?.image?.bytes }
        val shown = when (icon) {
            IconEdit.Keep -> current
            IconEdit.Remove -> null
            is IconEdit.Replace -> picked
        }
        val problems = state.problems
        val password = problems?.password
        return AdminOverviewData(
            loaded = server != null,
            loading = state.loading,
            loadFailed = state.loadFailed,
            serverName = server?.name.orEmpty(),
            name = draft.name,
            nameProblem = when (problems?.name) {
                ServerNameProblem.Empty -> "empty"
                ServerNameProblem.TooLong -> "too_long"
                null -> ""
            },
            nameMax = SERVER_NAME_MAX,
            ownerName = server?.ownerUsername?.takeIf { it.isNotBlank() },
            memberCount = server?.memberCount ?: 0,
            channelCount = server?.channelCount ?: 0,
            roleCount = server?.roleCount ?: 0,
            createdText = parseInstant(server?.createdAt)?.formatDate(),
            isPublic = draft.public,
            wasPublic = server?.public ?: true,
            password = draft.password,
            passwordProblem = when (password) {
                ServerPasswordProblem.Required -> "required"
                ServerPasswordProblem.TooLong -> "too_long"
                is ServerPasswordProblem.Weak -> "weak"
                null -> ""
            },
            passwordWeakKeys = (password as? ServerPasswordProblem.Weak)?.problems.orEmpty().map { it.key() },
            iconData = shown,
            hasIcon = shown != null,
            iconRemoving = icon == IconEdit.Remove,
            iconEdited = icon != IconEdit.Keep,
            canRemoveIcon = icon == IconEdit.Keep && current != null,
            preparing = state.preparing,
            refusal = state.refusal?.code(),
            endsSessions = state.patch?.endsSessions == true,
            canSave = state.canSave,
            saved = state.saved,
            confirming = state.confirming,
            queued = if (state.confirming) viewModel.queued else 0,
            sessionEnded = state.sessionEnded,
            busy = busy,
            failureKey = failure?.textRes()?.key,
        )
    }
}

/** O que a aba Visão geral mostra: o servidor lido e o formulário que o edita. */
class AdminOverviewData(
    /** O servidor já foi lido (senão a tela mostra a espera ou "Tentar de novo"). */
    val loaded: Boolean,
    val loading: Boolean,
    val loadFailed: Boolean,
    /** O nome que o servidor tem, para a inicial do ícone. */
    val serverName: String,
    val name: String,
    /** `""`, `"empty"` ou `"too_long"`. */
    val nameProblem: String,
    val nameMax: Int,
    val ownerName: String?,
    val memberCount: Int,
    val channelCount: Int,
    val roleCount: Int,
    val createdText: String?,
    val isPublic: Boolean,
    val wasPublic: Boolean,
    /** A senha de entrada que está sendo digitada; sai daqui assim que o pedido sai. */
    val password: String,
    /** `""`, `"required"`, `"too_long"` ou `"weak"` (e então [passwordWeakKeys] diz o que falta). */
    val passwordProblem: String,
    val passwordWeakKeys: List<String>,
    /** O ícone como ficará (o do servidor, o escolhido, ou nenhum). */
    val iconData: NSData?,
    val hasIcon: Boolean,
    val iconRemoving: Boolean,
    /** O ícone foi trocado ou marcado para sair: "Desfazer" volta ao do servidor. */
    val iconEdited: Boolean,
    /** O servidor tem um ícone que dá para remover. */
    val canRemoveIcon: Boolean,
    val preparing: Boolean,
    /** Por que a última imagem escolhida não serviu (ver [ImageRefusal.code]); nulo se serviu. */
    val refusal: String?,
    /** Salvar encerra todas as sessões, a desta conta inclusive. */
    val endsSessions: Boolean,
    val canSave: Boolean,
    val saved: Boolean,
    val confirming: Boolean,
    /** Mensagens esperando para sair, que o fim das sessões deixaria sem conexão (só com [confirming]). */
    val queued: Int,
    val sessionEnded: Boolean,
    val busy: Boolean,
    val failureKey: String?,
)

class AdminEmojisHandle internal constructor(
    val viewModel: EmojisViewModel,
    private val session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    private val query = MutableStateFlow("")
    private val pickedImage = AdminBytes()

    /** A tela como está agora: a lista do catálogo da conta, filtrada pela busca, e as janelas abertas. */
    val screen: Flow<AdminEmojisData> = run {
        val catalog = combine(session.emojis.state, session.permissions.snapshot, query) { emojis, snapshot, text ->
            Triple(emojis, snapshot, text)
        }
        combine(viewModel.state, viewModel.busy, viewModel.failure, catalog) { state, busy, failure, (emojis, snapshot, text) ->
            val shown = emojis.list.filter { emojiNameMatches(it.name, text) }
            val form = state.form
            val image = form?.image
            // Sem imagem (ou com a janela fechada) os bytes da anterior saem da memória.
            val previewData = pickedImage.of(image) { image?.image?.bytes }
            AdminEmojisData(
                phase = when {
                    emojis.list.isEmpty() && emojis.failed -> "failed"
                    emojis.list.isEmpty() && !emojis.complete -> "loading"
                    emojis.list.isEmpty() -> "empty"
                    else -> "list"
                },
                rows = shown.map { AdminEmojiRow(it.id, it.name, canDeleteEmoji(snapshot, session.userId, it.createdBy)) },
                reloadNeeded = emojis.failed && emojis.list.isNotEmpty(),
                searchNone = emojis.list.isNotEmpty() && shown.isEmpty(),
                form = form?.let {
                    val problem = if (it.name.isEmpty()) null else it.nameProblem
                    AdminEmojiFormData(
                        name = it.name,
                        nameProblem = when (problem) {
                            EmojiNameProblem.InvalidCharacters -> "invalid"
                            EmojiNameProblem.TooLong -> "too_long"
                            EmojiNameProblem.Empty -> "empty"
                            null -> ""
                        },
                        nameMax = EMOJI_NAME_MAX,
                        hasImage = image != null,
                        imageData = previewData,
                        preparing = it.preparing,
                        refusal = it.refusal?.code(),
                        canCreate = it.canCreate,
                    )
                },
                deleting = state.deleting?.name,
                busy = busy,
                failureKey = failure?.textRes()?.key,
            )
        }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun reload() = viewModel.reload()

    fun openForm() = viewModel.openForm()

    fun closeForm() = viewModel.closeForm()

    fun setName(value: String) = viewModel.setName(value)

    fun pick(file: OutgoingFile) = viewModel.pick(file)

    fun create() = viewModel.create()

    fun askDelete(id: String) {
        val emoji = session.emojis.state.value.list.firstOrNull { it.id == id } ?: return
        viewModel.askDelete(emoji)
    }

    fun cancelDelete() = viewModel.cancelDelete()

    fun confirmDelete() = viewModel.confirmDelete()

    fun dismissFailure() = viewModel.dismissFailure()
}

/** Um emoji do servidor na lista; [canDelete] é de quem o criou, do dono e de quem gerencia o servidor. */
class AdminEmojiRow(val id: String, val name: String, val canDelete: Boolean)

class AdminEmojiFormData(
    val name: String,
    /** `""`, `"empty"`, `"invalid"` ou `"too_long"`; vazio enquanto nada foi digitado. */
    val nameProblem: String,
    val nameMax: Int,
    val hasImage: Boolean,
    /** A imagem já reduzida que vai ao servidor (para a prévia); nula sem imagem. */
    val imageData: NSData?,
    val preparing: Boolean,
    val refusal: String?,
    val canCreate: Boolean,
)

class AdminEmojisData(
    /** `"loading"`, `"failed"`, `"empty"` ou `"list"`. */
    val phase: String,
    val rows: List<AdminEmojiRow>,
    /** Há uma lista (velha) e a última leitura falhou: a tela oferece "Tentar de novo" em cima dela. */
    val reloadNeeded: Boolean,
    /** Há emojis, mas nenhum casa com a busca. */
    val searchNone: Boolean,
    val form: AdminEmojiFormData?,
    /** O nome do emoji que espera a confirmação de exclusão. */
    val deleting: String?,
    val busy: Boolean,
    val failureKey: String?,
)

/**
 * As telas de administração do iOS: cada função cria o ViewModel do Android numa [ScreenHandle] que a tela fecha ao sair. A
 * administração segue as permissões da conta (regra 4: nada passa de uma conta a outra) e só mexe no servidor por [AccountSession].
 */
object AdminScreens {
    /** A conta tem ao menos uma área de administração agora; a entrada nas configurações só aparece assim. */
    fun canAdminister(session: AccountSession): Boolean =
        adminAreas(session.permissions.snapshot.value, session.userId).isNotEmpty()

    /** O mesmo, acompanhando as permissões enquanto a tela está aberta. */
    fun administers(session: AccountSession): Flow<Boolean> = areas(session).map { it.isNotEmpty() }.distinctUntilChanged()

    /** As áreas que a conta vê, na ordem das abas, acompanhando as permissões. */
    fun areas(session: AccountSession): Flow<List<AdminAreaItem>> =
        session.permissions.snapshot
            .map { adminAreas(it, session.userId) }
            .distinctUntilChanged()
            .map { areas -> areas.map { AdminAreaItem(it.name, it.titleRes().key, it.summaryRes().key) } }

    /** A aba que vale ([adminAccess]): a escolhida enquanto for permitida, senão a primeira; vazio em [selected] é "nenhuma escolhida ainda". */
    fun choose(areas: List<AdminAreaItem>, selected: String): AdminAreaChoice {
        val allowed = areas.mapNotNull { item -> AdminArea.entries.firstOrNull { it.name == item.id } }
        val wanted = AdminArea.entries.firstOrNull { it.name == selected } ?: allowed.firstOrNull()
        if (wanted == null) return AdminAreaChoice(selected, lost = false, none = true)
        return when (val access = adminAccess(allowed, wanted)) {
            is AdminAccess.Show -> AdminAreaChoice(access.area.name, lost = access.lostSelected, none = false)
            AdminAccess.None -> AdminAreaChoice(selected, lost = false, none = true)
        }
    }

    fun overview(graph: AppGraph, session: AccountSession, resizer: ImageResizer): AdminOverviewHandle {
        // O gerente das contas leva o nome e o ícone novos ao registro e marca a conta como sem sessão quando o servidor as encerra.
        val accounts = graph.currentSession()?.accounts
        val (viewModel, store) = storedViewModel {
            OverviewViewModel(
                session,
                AdminCenteredReducer(IosImageReducer(resizer)),
                onServerChanged = { server -> accounts?.applyServer(session.accountId, server) },
                endSession = { accounts?.endSession(session.accountId) },
                io = Dispatchers.IO,
            )
        }
        return AdminOverviewHandle(viewModel, store)
    }

    fun emojis(session: AccountSession, resizer: ImageResizer): AdminEmojisHandle {
        val (viewModel, store) = storedViewModel { EmojisViewModel(session, AdminCenteredReducer(IosImageReducer(resizer)), Dispatchers.IO) }
        return AdminEmojisHandle(viewModel, session, store)
    }

    fun members(session: AccountSession): AdminMembersHandle = createMembers(session)

    fun roles(session: AccountSession): AdminRolesHandle = createRoles(session)

    fun channels(session: AccountSession): AdminChannelsHandle = createChannels(session)

    fun webhooks(session: AccountSession, resizer: ImageResizer): AdminWebhooksHandle =
        createWebhooks(session, AdminCenteredReducer(IosImageReducer(resizer)))

    /** A auditoria; [actorUnknown] e [targetUnknown] são os textos de "alguém" e "um usuário" para a linha que não traz o nome. */
    fun audit(session: AccountSession, actorUnknown: String, targetUnknown: String): AdminAuditHandle =
        createAudit(session, actorUnknown, targetUnknown)

    /** As cores prontas para escolher a cor de um cargo, em `#RRGGBB`. */
    fun swatches(): List<AdminSwatch> = quickSwatches()

    /** As ações que o servidor grava, na ordem em que o filtro da auditoria as oferece. */
    fun auditActions(): List<String> = chat.papo.mobile.admin.AUDIT_ACTIONS

    /** Os tipos de entidade do filtro da auditoria, com a chave do nome de cada um. */
    fun auditEntities(): List<AdminEntityType> = entityTypes()
}

/** Uma cor pronta: o texto `#RRGGBB` que vai ao campo e o ARGB para desenhá-la. */
class AdminSwatch(val hex: String, val argb: Int)

/** As imagens que a administração mostra e não vêm do estado dos ViewModels. */
object AdminMedia {
    /** O que o cache já tem do avatar do webhook, sem falar com o servidor; nulo se não há. */
    @Throws(CancellationException::class)
    suspend fun cachedWebhookAvatar(session: AccountSession, webhookId: String): NSData? = quietly { session.webhookAvatars.cached(webhookId) }

    /** O avatar atual do webhook (pergunta ao servidor uma vez por sessão); nulo se ele não tem um. */
    @Throws(CancellationException::class)
    suspend fun webhookAvatar(session: AccountSession, webhookId: String): NSData? = quietly { session.webhookAvatars.get(webhookId) }

    private suspend fun quietly(block: suspend () -> ByteArray?): NSData? = try {
        block()?.toNSData()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

/** Guarda o [NSData] do último valor convertido: o estado muda a cada tecla e a imagem não deve ser copiada de novo. */
internal class AdminBytes {
    private var source: Any? = null
    private var data: NSData? = null

    /** Os bytes de [key] como [NSData], pelo mesmo objeto enquanto [key] for o mesmo; nulo sem [key]. */
    fun of(key: Any?, bytes: () -> ByteArray?): NSData? {
        if (key == null) {
            source = null
            data = null
            return null
        }
        if (key !== source) {
            source = key
            data = bytes()?.toNSData()
        }
        return data
    }
}

/**
 * O redutor de imagem do iOS só recorta quando recebe um [CropRequest], mas o contrato de [ImageReducer] diz que sem ele o
 * recorte é o do centro (é o que o Android faz). Os formulários da administração não têm tela de recorte: aqui o recorte central
 * vira o pedido. Uma animação segue como veio (ela não se recorta).
 */
internal class AdminCenteredReducer(private val inner: ImageReducer) : ImageReducer {
    override suspend fun inspect(source: ByteArray): SourceImageInfo? = inner.inspect(source)

    override suspend fun reduce(source: ByteArray, kind: ProfileImageKind, crop: CropRequest?): ImageReduction {
        if (crop != null) return inner.reduce(source, kind, crop)
        val info = inner.inspect(source) ?: return ImageReduction.Refused(ImageRefusal.NotAnImage)
        if (info.animated) return inner.reduce(source, kind, null)
        val plan = planCrop(info.width, info.height, kind) ?: return ImageReduction.Refused(ImageRefusal.NotAnImage)
        val centered = CropRequest(
            quarterTurns = 0,
            left = plan.left.toFloat() / info.width,
            top = plan.top.toFloat() / info.height,
            width = plan.width.toFloat() / info.width,
            height = plan.height.toFloat() / info.height,
        )
        return inner.reduce(source, kind, centered)
    }
}

/** O motivo de uma imagem recusada como código; o Swift o traduz para a chave do texto. */
internal fun ImageRefusal.code(): String = when (this) {
    ImageRefusal.NotAnImage -> "not_an_image"
    ImageRefusal.SourceTooLarge -> "source_too_large"
    ImageRefusal.AnimationTooLarge -> "animation_too_large"
    ImageRefusal.StillTooHeavy -> "still_too_heavy"
    ImageRefusal.Unreadable -> "unreadable"
}

/** A chave do texto do que falta à senha (as mesmas de `SettingsScreens.passwordProblems`). */
private fun PasswordProblem.key(): String = when (this) {
    PasswordProblem.TooShort -> "password_problem_short"
    PasswordProblem.NoUppercase -> "password_problem_upper"
    PasswordProblem.NoSymbol -> "password_problem_symbol"
}

/** Uma linha de membro para o Swift: a cor do cargo já em ARGB. */
internal fun memberRow(user: chat.papo.mobile.chat.User, me: String): AdminMemberRow {
    val color = user.roleColor?.let { chat.papo.mobile.ui.theme.parseHexColor(it) }
    return AdminMemberRow(user.id, user, user.displayName, user.username, color != null, color ?: 0, user.banned, user.id == me)
}
