package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.AvatarDraft
import chat.papo.mobile.admin.NewWebhookForm
import chat.papo.mobile.admin.PreparedAvatar
import chat.papo.mobile.admin.WebhookEditForm
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.admin.toListed
import chat.papo.mobile.data.api.CreatedWebhookDto
import chat.papo.mobile.data.api.ImageChange
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.WebhookDto
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.PREVIEW_MAX_BYTES
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.formatFor
import chat.papo.mobile.media.readAtMost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** Os webhooks ativos do servidor, como a aba os mostra. */
sealed interface WebhooksLoad {
    data object Loading : WebhooksLoad

    /** [webhooks] na ordem do servidor: do mais novo ao mais antigo. */
    data class Ready(val webhooks: List<WebhookDto>) : WebhooksLoad

    /** A leitura falhou; nada é repetido sozinho, a aba oferece "Tentar de novo". */
    data object Failed : WebhooksLoad
}

data class WebhooksState(
    val load: WebhooksLoad = WebhooksLoad.Loading,
    /** O formulário de novo webhook; nulo com a janela fechada. */
    val form: NewWebhookForm? = null,
    /** A edição aberta; nula com a janela fechada. */
    val editing: WebhookEditForm? = null,
    /** O webhook que espera a confirmação de revogação. */
    val revoking: WebhookDto? = null,
    /**
     * O webhook recém-criado, com o token: um segredo que o servidor só mostra agora. Só existe enquanto o diálogo está aberto
     * ([WebhooksViewModel.dismissCreated] o apaga, e a tela também), e o `toString` dele não o mostra.
     */
    val created: CreatedWebhookDto? = null,
    /** Quantas vezes o avatar de cada webhook mudou neste aparelho: uma mudança faz a lista pedir a imagem de novo. */
    val avatarVersions: Map<String, Int> = emptyMap(),
)

/**
 * A aba Webhooks da conta de [session]: lista, criar, editar o nome de exibição e o avatar, e revogar. Uma mudança por vez
 * ([busy], [failure]); nada é repetido sozinho (um 429 muito menos) e uma resposta incerta relê a lista para a pessoa conferir
 * antes de repetir. O token de um webhook novo é um segredo: fica só em [WebhooksState.created] enquanto o diálogo dele está
 * aberto, e não vai a log, a mensagem de erro nem a armazenamento. O arquivo escolhido para avatar é reduzido em memória
 * ([reducer]); nada vai para o disco fora do cache cifrado.
 */
class WebhooksViewModel(
    private val session: AccountSession,
    private val reducer: ImageReducer,
    /** Onde o arquivo escolhido é lido: o provedor do sistema bloqueia a thread. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(WebhooksState())
    val state: StateFlow<WebhooksState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var pickJob: Job? = null

    init {
        reload()
    }

    /** O endereço em que o webhook [webhookId] recebe mensagens (não é segredo; o token é). */
    fun urlOf(webhookId: String): String = session.admin.webhookUrl(webhookId)

    /** Lê a lista de webhooks (`GET /webhooks`); sem efeito enquanto uma leitura corre. */
    fun reload() {
        if (loadJob?.isActive == true) return
        _state.update { it.copy(load = WebhooksLoad.Loading) }
        loadJob = viewModelScope.launch {
            val next = try {
                WebhooksLoad.Ready(session.admin.webhooks())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                WebhooksLoad.Failed
            }
            _state.update { it.copy(load = next) }
        }
    }

    // Criar

    fun openForm() {
        adminBusy.clearFailure()
        _state.update { it.copy(form = NewWebhookForm()) }
    }

    /** Fecha a janela de novo webhook, a menos que um envio esteja no ar. */
    fun closeForm() {
        if (busy.value) return
        adminBusy.clearFailure()
        _state.update { it.copy(form = null) }
    }

    fun setName(name: String) = _state.update { state -> state.form?.let { state.copy(form = it.copy(name = name)) } ?: state }

    fun setChannel(channelId: String) = _state.update { state -> state.form?.let { state.copy(form = it.copy(channelId = channelId)) } ?: state }

    /**
     * Cria o webhook com o nome e o canal do formulário. Dando certo, ele entra no começo da lista (o servidor ordena do mais
     * novo) e o diálogo com o token abre; senão a janela fica aberta com o motivo em [failure]. Uma resposta incerta relê a
     * lista, para a pessoa ver se o webhook existe antes de repetir.
     */
    fun create() {
        val form = _state.value.form ?: return
        val channelId = form.channelId
        if (channelId == null || !form.canCreate) return
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.createWebhook(channelId, form.trimmedName) } ?: return@launch
            when (result) {
                is AdminResult.Done -> {
                    val created = result.value
                    _state.update { it.copy(form = null, created = created, load = it.load.withFirst(created.toListed())) }
                    if (_state.value.load !is WebhooksLoad.Ready) reload()
                }
                is AdminResult.Failed -> if (result.failure.reloadList) reload()
            }
        }
    }

    /** Apaga o token do estado: o diálogo que o mostrava fechou. */
    fun dismissCreated() = _state.update { it.copy(created = null) }

    // Editar

    fun openEdit(webhook: WebhookDto) {
        adminBusy.clearFailure()
        _state.update { it.copy(editing = WebhookEditForm(webhook)) }
    }

    /** Fecha a edição, a menos que um envio esteja no ar. */
    fun closeEdit() {
        if (busy.value) return
        pickJob?.cancel()
        adminBusy.clearFailure()
        _state.update { it.copy(editing = null) }
    }

    fun setDisplayName(name: String) = updateEdit { it.copy(displayName = name) }

    /** Marca o avatar para sair ao salvar. */
    fun removeAvatar() = updateEdit { it.copy(avatar = AvatarDraft.Remove, refusal = null) }

    /** Desfaz a remoção ou a troca do avatar: ele fica como está. */
    fun keepAvatar() = updateEdit { it.copy(avatar = AvatarDraft.Keep, refusal = null) }

    /**
     * Prepara [file] como avatar: lê (até [PREVIEW_MAX_BYTES]), recorta ao centro, reduz a até 512 px e 2 MiB e confere o
     * formato. Se não serve, o motivo fica em [WebhookEditForm.refusal] e o avatar anterior do formulário continua valendo.
     * Escolher outra enquanto uma é preparada troca a anterior.
     */
    fun pickAvatar(file: OutgoingFile) {
        if (_state.value.editing == null || busy.value) return
        pickJob?.cancel()
        updateEdit { it.copy(preparing = true, refusal = null) }
        pickJob = viewModelScope.launch {
            val reduction = try {
                val bytes = withContext(io) { file.readAtMost(PREVIEW_MAX_BYTES) }
                if (bytes == null) ImageReduction.Refused(ImageRefusal.SourceTooLarge) else reducer.reduce(bytes, ProfileImageKind.Avatar)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImageReduction.Refused(ImageRefusal.Unreadable)
            }
            finishPick(reduction)
        }
    }

    private fun finishPick(reduction: ImageReduction) = updateEdit { form ->
        when (reduction) {
            is ImageReduction.Refused -> form.copy(preparing = false, refusal = reduction.reason)
            is ImageReduction.Ready -> {
                // O redutor só devolve formatos que o servidor aceita; se algum dia não for, a imagem é recusada aqui.
                val format = formatFor(reduction.image.mimeType)
                if (format == null) {
                    form.copy(preparing = false, refusal = ImageRefusal.NotAnImage)
                } else {
                    form.copy(preparing = false, avatar = AvatarDraft.Picked(PreparedAvatar(reduction.image, format)))
                }
            }
        }
    }

    /**
     * Salva o que mudou (`PATCH /webhooks/{id}`, só os campos alterados). Dando certo, o webhook da lista é trocado pelo que o
     * servidor devolveu, o avatar muda na lista e a janela fecha. Um 404 (revogado por outra pessoa) fecha a janela e relê a
     * lista; outra falha deixa a janela aberta com o motivo.
     */
    fun save() {
        val form = _state.value.editing ?: return
        if (!form.canSave) return
        val change = when (val avatar = form.avatar) {
            AvatarDraft.Keep -> ImageChange.Keep
            AvatarDraft.Remove -> ImageChange.Remove
            is AvatarDraft.Picked -> ImageChange.Replace(Base64.encode(avatar.avatar.image.bytes), avatar.avatar.format)
        }
        val webhookId = form.webhook.id
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.updateWebhook(webhookId, form.displayNameChange, change) } ?: return@launch
            when (result) {
                is AdminResult.Done -> {
                    if (change != ImageChange.Keep) session.webhookAvatars.forget(webhookId)
                    _state.update { state ->
                        state.copy(
                            editing = null,
                            load = state.load.replacing(result.value),
                            avatarVersions = if (change == ImageChange.Keep) state.avatarVersions else state.avatarVersions.bumped(webhookId),
                        )
                    }
                }
                is AdminResult.Failed -> if (result.failure.reloadList) {
                    if (result.failure == AdminFailure.NotFound) _state.update { it.copy(editing = null) }
                    reload()
                }
            }
        }
    }

    // Revogar

    fun askRevoke(webhook: WebhookDto) {
        adminBusy.clearFailure()
        _state.update { it.copy(revoking = webhook) }
    }

    fun cancelRevoke() = _state.update { it.copy(revoking = null) }

    /**
     * Revoga o webhook que espera a confirmação (`DELETE /webhooks/{id}`). Dando certo, ou com um 404 (já estava revogado, o que
     * a pessoa queria), ele sai da lista; uma resposta incerta relê a lista.
     */
    fun confirmRevoke() {
        val webhook = _state.value.revoking ?: return
        _state.update { it.copy(revoking = null) }
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.deleteWebhook(webhook.id) } ?: return@launch
            when {
                result is AdminResult.Done -> removeListed(webhook.id)
                result is AdminResult.Failed && result.failure == AdminFailure.NotFound -> {
                    removeListed(webhook.id)
                    adminBusy.clearFailure()
                }
                result is AdminResult.Failed && result.failure.reloadList -> reload()
            }
        }
    }

    fun dismissFailure() = adminBusy.clearFailure()

    override fun onCleared() {
        // O token é um segredo: não sobrevive à tela.
        _state.update { it.copy(created = null) }
    }

    private fun removeListed(webhookId: String) = _state.update { state ->
        val load = state.load
        if (load is WebhooksLoad.Ready) state.copy(load = WebhooksLoad.Ready(load.webhooks.filterNot { it.id == webhookId })) else state
    }

    private fun updateEdit(change: (WebhookEditForm) -> WebhookEditForm) = _state.update { state ->
        state.editing?.let { state.copy(editing = change(it)) } ?: state
    }
}

private fun WebhooksLoad.withFirst(webhook: WebhookDto): WebhooksLoad =
    if (this is WebhooksLoad.Ready) WebhooksLoad.Ready(listOf(webhook) + webhooks.filterNot { it.id == webhook.id }) else this

private fun WebhooksLoad.replacing(webhook: WebhookDto): WebhooksLoad =
    if (this is WebhooksLoad.Ready) WebhooksLoad.Ready(webhooks.map { if (it.id == webhook.id) webhook else it }) else this

private fun Map<String, Int>.bumped(key: String): Map<String, Int> = this + (key to ((this[key] ?: 0) + 1))
