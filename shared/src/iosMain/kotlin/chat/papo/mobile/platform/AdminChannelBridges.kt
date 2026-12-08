package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminChannelListing
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.adminChannelListing
import chat.papo.mobile.admin.displayedOrder
import chat.papo.mobile.admin.draftChangedIds
import chat.papo.mobile.admin.groupsOfOrder
import chat.papo.mobile.admin.hasRolePermissions
import chat.papo.mobile.admin.isOpenChannel
import chat.papo.mobile.admin.misplacedChannels
import chat.papo.mobile.admin.moveInOrder
import chat.papo.mobile.admin.rolesWithoutEntry
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.MAX_CHANNEL_NAME
import chat.papo.mobile.chat.MAX_CHANNEL_TOPIC
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.data.api.ChannelParent
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.admin_access_flag_delete
import chat.papo.mobile.resources.admin_access_flag_read
import chat.papo.mobile.resources.admin_access_flag_send
import chat.papo.mobile.resources.admin_access_flag_voice
import chat.papo.mobile.ui.admin.ChannelAccessLoad
import chat.papo.mobile.ui.admin.ChannelsState
import chat.papo.mobile.ui.admin.ChannelsViewModel
import chat.papo.mobile.ui.admin.textRes
import chat.papo.mobile.ui.theme.parseHexColor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

internal fun createChannels(session: AccountSession): AdminChannelsHandle {
    val (viewModel, store) = storedViewModel { ChannelsViewModel(session) }
    return AdminChannelsHandle(viewModel, session, store)
}

class AdminChannelsHandle internal constructor(
    val viewModel: ChannelsViewModel,
    private val session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    /** A tela como está agora: a lista (o rascunho de ordem, se há, ou a do servidor) e as janelas abertas. */
    val screen: Flow<AdminChannelsData> = combine(viewModel.state, viewModel.busy, viewModel.failure, session.chat.channels) { state, busy, failure, channels ->
        channelsData(state, busy, failure?.textRes()?.key, channels)
    }

    private fun channelsData(state: ChannelsState, busy: Boolean, failureKey: String?, channels: List<Channel>): AdminChannelsData {
        val draft = state.draft
        val listing = if (draft == null) adminChannelListing(channels) else AdminChannelListing(groupsOfOrder(channels, draft), channels.size)
        val changed = draft?.let { draftChangedIds(channels, it) }.orEmpty()
        val categories = listing.sections.mapNotNull { it.category }
        val sections = listing.sections.map { section ->
            val category = section.category
            AdminChannelSection(
                category = category?.let { head ->
                    val index = categories.indexOfFirst { it.id == head.id }
                    channelRow(head, section.channels.size, index > 0, index < categories.lastIndex, head.id in changed)
                },
                channels = section.channels.mapIndexed { index, channel ->
                    channelRow(channel, 0, index > 0, index < section.channels.lastIndex, channel.id in changed)
                },
            )
        }
        val form = state.form
        val moving = state.moving
        val deleting = state.deleting
        val access = state.access
        val progress = state.moveProgress
        return AdminChannelsData(
            sections = sections,
            isEmpty = listing.isEmpty,
            locked = state.locked,
            loadFailed = state.loadFailed,
            misplaced = if (draft == null) misplacedChannels(channels) else 0,
            progressCurrent = progress?.current ?: 0,
            progressTotal = progress?.total ?: 0,
            createdElsewhere = state.createdElsewhere,
            busy = busy,
            failureKey = failureKey,
            form = form?.let {
                val roles = state.roles
                val problem = it.nameProblem
                AdminChannelFormData(
                    kind = it.type.code(),
                    name = it.name,
                    nameProblem = when {
                        problem == ChannelNameProblem.TooLong -> "too_long"
                        problem == ChannelNameProblem.Empty && it.name.isNotEmpty() -> "empty"
                        else -> ""
                    },
                    nameCount = codePointLength(it.name.trim()),
                    nameMax = MAX_CHANNEL_NAME,
                    topic = it.topic,
                    topicCount = codePointLength(it.topic.trim()),
                    topicMax = MAX_CHANNEL_TOPIC,
                    topicFits = it.topicFits,
                    parentId = it.parentId,
                    categories = categories.map { category -> AdminNamedId(category.id, category.name) },
                    rolesPhase = when (roles) {
                        AdminRolesLoad.Idle, AdminRolesLoad.Loading -> "loading"
                        AdminRolesLoad.Failed -> "failed"
                        is AdminRolesLoad.Ready -> "ready"
                    },
                    roles = (roles as? AdminRolesLoad.Ready)?.roles.orEmpty().map { role ->
                        val color = role.color?.let { hex -> parseHexColor(hex) }
                        AdminRoleChoice(role.id, role.name, color != null, color ?: 0, role.id in it.accessRoles)
                    },
                    canCreate = it.canCreate,
                )
            },
            moving = moving?.let { channel ->
                val order = draft ?: displayedOrder(channels)
                val targets = buildList<Pair<AdminNamedId, ChannelParent>> {
                    add(AdminNamedId("", "") to ChannelParent.Root)
                    categories.forEach { add(AdminNamedId(it.id, it.name) to ChannelParent.Category(it.id)) }
                }.filter { (_, target) -> moveInOrder(channels, order, channel.id, target) != null }
                AdminMoveData(channel.name, targets.map { it.first })
            },
            deleting = deleting?.let { AdminDeleteData(it.name, it.type == ChannelType.Category) },
            access = access?.let { open ->
                val load = open.load
                val ready = load as? ChannelAccessLoad.Ready
                val removing = ready?.drafts?.firstOrNull { it.roleId == open.removing }
                AdminAccessData(
                    channelName = open.channelName,
                    phase = when (load) {
                        ChannelAccessLoad.Loading -> "loading"
                        ChannelAccessLoad.Failed -> "failed"
                        is ChannelAccessLoad.Ready -> "ready"
                    },
                    isOpen = ready != null && isOpenChannel(ready.drafts),
                    entries = ready?.drafts.orEmpty().map { entry ->
                        AdminAccessEntry(
                            roleId = entry.roleId,
                            roleName = entry.roleName,
                            isNew = entry.isNew,
                            dirty = entry.dirty,
                            flags = ChannelFlag.entries.map { flag -> AdminAccessFlag(flag.name, flag.labelKey(), flag in entry.flags) },
                        )
                    },
                    addable = ready?.let { rolesWithoutEntry(it.roles, it.drafts) }.orEmpty().map { AdminNamedId(it.id, it.name) },
                    removing = removing?.roleName,
                    removingLast = ready != null && ready.drafts.count { !it.isNew } == 1,
                )
            },
        )
    }

    private fun channelRow(channel: Channel, count: Int, canUp: Boolean, canDown: Boolean, changed: Boolean) = AdminChannelRow(
        id = channel.id,
        name = channel.name,
        kind = channel.type.code(),
        changed = changed,
        canUp = canUp,
        canDown = canDown,
        hasPermissions = channel.type.hasRolePermissions,
        channelCount = count,
    )

    fun reload() = viewModel.reload()

    // Novo canal

    fun openForm() = viewModel.openForm()

    fun closeForm() = viewModel.closeForm()

    fun setName(value: String) = viewModel.setName(value)

    fun setTopic(value: String) = viewModel.setTopic(value)

    /** [value] é `"text"`, `"voice"` ou `"category"`. */
    fun setKind(value: String) = viewModel.setType(channelType(value))

    /** A categoria do canal novo; [value] nulo (ou vazio) é "sem categoria". */
    fun setParent(value: String?) = viewModel.setParent(value?.takeIf { it.isNotEmpty() })

    fun toggleAccessRole(id: String) = viewModel.toggleAccessRole(id)

    fun reloadRoles() = viewModel.loadRoles()

    fun create() = viewModel.create()

    // Ordem e categoria (só mexem no rascunho até [save])

    fun move(id: String, up: Boolean) = viewModel.move(id, if (up) MoveDirection.Up else MoveDirection.Down)

    fun align() = viewModel.align()

    fun discard() = viewModel.discard()

    fun save() = viewModel.save()

    fun askMove(id: String) {
        val channel = session.chat.channels.value.firstOrNull { it.id == id } ?: return
        viewModel.askMoveToCategory(channel)
    }

    fun cancelMove() = viewModel.cancelMoveToCategory()

    /** Leva o canal da janela para a categoria [id]; vazio é "sem categoria". */
    fun moveTo(id: String) = viewModel.moveToCategory(if (id.isEmpty()) ChannelParent.Root else ChannelParent.Category(id))

    // Excluir

    fun askDelete(id: String) {
        val channel = session.chat.channels.value.firstOrNull { it.id == id } ?: return
        viewModel.askDelete(channel)
    }

    fun cancelDelete() = viewModel.cancelDelete()

    fun confirmDelete() = viewModel.confirmDelete()

    // Permissões por cargo

    fun openAccess(id: String) {
        val channel = session.chat.channels.value.firstOrNull { it.id == id } ?: return
        viewModel.openAccess(channel)
    }

    fun closeAccess() = viewModel.closeAccess()

    fun reloadAccess() = viewModel.loadAccess()

    /** Liga ou desliga [flag] (o nome da [ChannelFlag]) na entrada de [roleId], na memória. */
    fun toggleFlag(roleId: String, flag: String) {
        val found = ChannelFlag.entries.firstOrNull { it.name == flag } ?: return
        viewModel.toggleFlag(roleId, found)
    }

    fun addEntry(roleId: String) = viewModel.addEntry(roleId)

    fun saveEntry(roleId: String) = viewModel.saveEntry(roleId)

    fun askRemoveEntry(roleId: String) = viewModel.askRemoveEntry(roleId)

    fun cancelRemoveEntry() = viewModel.cancelRemoveEntry()

    fun confirmRemoveEntry() = viewModel.confirmRemoveEntry()

    fun dismissFailure() = viewModel.dismissFailure()

    fun dismissCreatedElsewhere() = viewModel.dismissCreatedElsewhere()
}

private fun ChannelType.code(): String = when (this) {
    ChannelType.Text -> "text"
    ChannelType.Voice -> "voice"
    ChannelType.Category -> "category"
}

private fun channelType(code: String): ChannelType = when (code) {
    "voice" -> ChannelType.Voice
    "category" -> ChannelType.Category
    else -> ChannelType.Text
}

private fun ChannelFlag.labelKey(): String = when (this) {
    ChannelFlag.Read -> Res.string.admin_access_flag_read.key
    ChannelFlag.Send -> Res.string.admin_access_flag_send.key
    ChannelFlag.Delete -> Res.string.admin_access_flag_delete.key
    ChannelFlag.Voice -> Res.string.admin_access_flag_voice.key
}

/**
 * Uma linha da lista: um canal ou, em [AdminChannelSection.category], a categoria ([channelCount] é quantos canais ela mostra).
 * [kind] é `"text"`, `"voice"` ou `"category"`; [changed] marca o que o rascunho de ordem mexeu.
 */
class AdminChannelRow(
    val id: String,
    val name: String,
    val kind: String,
    val changed: Boolean,
    val canUp: Boolean,
    val canDown: Boolean,
    /** O canal tem permissões por cargo (a categoria não as repassa aos canais dela). */
    val hasPermissions: Boolean,
    val channelCount: Int,
)

/** Os canais de uma categoria; [category] nulo é "sem categoria". */
class AdminChannelSection(val category: AdminChannelRow?, val channels: List<AdminChannelRow>)

class AdminChannelFormData(
    val kind: String,
    val name: String,
    /** `""`, `"empty"` ou `"too_long"`. */
    val nameProblem: String,
    val nameCount: Int,
    val nameMax: Int,
    val topic: String,
    val topicCount: Int,
    val topicMax: Int,
    val topicFits: Boolean,
    /** A categoria escolhida; nulo é "sem categoria". */
    val parentId: String?,
    val categories: List<AdminNamedId>,
    /** Os cargos que o formulário oferece como "quem tem acesso": `"loading"`, `"failed"` ou `"ready"`. */
    val rolesPhase: String,
    val roles: List<AdminRoleChoice>,
    val canCreate: Boolean,
)

/** A janela de mudar o canal de categoria: [targets] com id vazio é "sem categoria". */
class AdminMoveData(val channelName: String, val targets: List<AdminNamedId>)

class AdminDeleteData(val name: String, val isCategory: Boolean)

class AdminAccessFlag(val id: String, val labelKey: String, val on: Boolean)

class AdminAccessEntry(
    val roleId: String,
    val roleName: String,
    val isNew: Boolean,
    val dirty: Boolean,
    val flags: List<AdminAccessFlag>,
)

class AdminAccessData(
    val channelName: String,
    /** `"loading"`, `"failed"` ou `"ready"`. */
    val phase: String,
    /** O canal está aberto: sem nenhuma entrada salva, todos leem, enviam mensagens e entram na voz. */
    val isOpen: Boolean,
    val entries: List<AdminAccessEntry>,
    /** Os cargos que ainda não têm entrada neste canal. */
    val addable: List<AdminNamedId>,
    /** O nome do cargo cuja remoção espera a confirmação. */
    val removing: String?,
    /** A entrada que sai é a última salva: o canal volta a ficar aberto. */
    val removingLast: Boolean,
)

class AdminChannelsData(
    val sections: List<AdminChannelSection>,
    val isEmpty: Boolean,
    /** Há alterações de ordem por salvar: criar, excluir, editar e as permissões esperam. */
    val locked: Boolean,
    val loadFailed: Boolean,
    /** Quantos canais a lista mostra numa categoria diferente da que as posições dão (sem rascunho). */
    val misplaced: Int,
    /** O pedido [progressCurrent] de [progressTotal] do Salvar está no ar; zero sem andamento. */
    val progressCurrent: Int,
    val progressTotal: Int,
    val createdElsewhere: String?,
    val busy: Boolean,
    val failureKey: String?,
    val form: AdminChannelFormData?,
    val moving: AdminMoveData?,
    val deleting: AdminDeleteData?,
    val access: AdminAccessData?,
)
