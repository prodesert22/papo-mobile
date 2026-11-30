package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.EmojiNameProblem
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.canDeleteEmoji
import chat.papo.mobile.admin.emojiNameProblem
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.PREVIEW_MAX_BYTES
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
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

/** A imagem de um emoji novo, já reduzida: o [format] é o valor de `format` que o servidor espera. */
class PreparedEmoji(val image: ReducedImage, val format: String)

/** O formulário de "Adicionar emoji": o que foi digitado e escolhido, e se a imagem ainda está sendo preparada. */
data class EmojiForm(
    val name: String = "",
    val image: PreparedEmoji? = null,
    val preparing: Boolean = false,
    /** Por que a última imagem escolhida não serviu; a anterior, se havia, continua valendo. */
    val refusal: ImageRefusal? = null,
) {
    /** O nome como vai ao servidor: sem os espaços das pontas. */
    val trimmedName: String get() = name.trim()

    val nameProblem: EmojiNameProblem? get() = emojiNameProblem(trimmedName)

    /** Dá para enviar: nome válido, imagem pronta e nada sendo preparado. */
    val canCreate: Boolean get() = !preparing && image != null && nameProblem == null
}

data class EmojisState(
    /** O formulário de novo emoji; nulo com a janela fechada. */
    val form: EmojiForm? = null,
    /** O emoji que espera a confirmação de exclusão. */
    val deleting: ServerEmoji? = null,
)

/**
 * A aba Emojis da conta de [session]. A lista é a do [chat.papo.mobile.chat.EmojiCatalog] da conta; criar e excluir passam por
 * uma mudança de administração por vez ([busy], [failure]) e atualizam o catálogo na hora, porque não há evento de WebSocket
 * para emoji e o catálogo não se relê enquanto está lendo. Nada é repetido sozinho (um 429 muito menos). O arquivo escolhido é
 * reduzido em memória ([reducer]); nada vai para o disco fora do cache cifrado.
 */
class EmojisViewModel(
    private val session: AccountSession,
    private val reducer: ImageReducer,
    /** Onde o arquivo escolhido é lido: o provedor do sistema bloqueia a thread. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val me = session.userId
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(EmojisState())
    val state: StateFlow<EmojisState> = _state.asStateFlow()

    private var pickJob: Job? = null

    init {
        // Uma lista recente basta; não há como saber o que outro administrador mudou, e reler tudo custa até 20 páginas.
        session.emojis.start()
    }

    /** Se a conta pode excluir [emoji]: quem o criou, o dono ou `manage_server`. */
    fun canDelete(emoji: ServerEmoji): Boolean = canDeleteEmoji(session.permissions.snapshot.value, me, emoji.createdBy)

    /** Relê a lista de emojis do servidor (a carga que falhou, ou o que outro administrador mudou). */
    fun reload() = session.emojis.start(force = true)

    fun openForm() {
        adminBusy.clearFailure()
        _state.update { it.copy(form = EmojiForm()) }
    }

    /** Fecha a janela de novo emoji, a menos que um envio esteja no ar. */
    fun closeForm() {
        if (busy.value) return
        pickJob?.cancel()
        adminBusy.clearFailure()
        _state.update { it.copy(form = null) }
    }

    fun setName(name: String) = updateForm { it.copy(name = name) }

    /**
     * Prepara [file] como imagem do emoji: lê (até o limite de [PREVIEW_MAX_BYTES]), recorta ao centro, reduz a até 512 px e
     * 256 KiB e confere o formato. Se não serve, o motivo fica em [EmojiForm.refusal]. Escolher outra enquanto uma é preparada
     * troca a anterior.
     */
    fun pick(file: OutgoingFile) {
        if (_state.value.form == null || busy.value) return
        pickJob?.cancel()
        updateForm { it.copy(preparing = true, refusal = null) }
        pickJob = viewModelScope.launch {
            val reduction = try {
                val bytes = withContext(io) { file.readAtMost(PREVIEW_MAX_BYTES) }
                if (bytes == null) ImageReduction.Refused(ImageRefusal.SourceTooLarge) else reducer.reduce(bytes, ProfileImageKind.Emoji)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImageReduction.Refused(ImageRefusal.Unreadable)
            }
            finishPick(reduction)
        }
    }

    private fun finishPick(reduction: ImageReduction) = updateForm { form ->
        when (reduction) {
            is ImageReduction.Refused -> form.copy(preparing = false, refusal = reduction.reason)
            is ImageReduction.Ready -> {
                // O redutor só devolve formatos que o servidor aceita; se algum dia não for, a imagem é recusada aqui.
                val format = formatFor(reduction.image.mimeType)
                if (format == null) form.copy(preparing = false, refusal = ImageRefusal.NotAnImage) else form.copy(preparing = false, image = PreparedEmoji(reduction.image, format))
            }
        }
    }

    /**
     * Cria o emoji com o nome e a imagem do formulário. Dando certo, o emoji que o servidor devolveu entra no catálogo e a janela
     * fecha; senão ela fica aberta com o motivo em [failure]. Uma resposta incerta relê a lista, para a pessoa ver se o emoji
     * existe antes de repetir.
     */
    fun create() {
        val form = _state.value.form ?: return
        val image = form.image
        if (image == null || !form.canCreate) return
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.createEmoji(form.trimmedName, image.format, image.image.bytes) } ?: return@launch
            when (result) {
                is AdminResult.Done -> {
                    session.emojis.insert(result.value, image.image.bytes)
                    _state.update { it.copy(form = null) }
                }
                is AdminResult.Failed -> if (result.failure.reloadList) reload()
            }
        }
    }

    /** Pede a confirmação para excluir [emoji]; sem permissão para isso, não pede. */
    fun askDelete(emoji: ServerEmoji) {
        if (!canDelete(emoji)) return
        adminBusy.clearFailure()
        _state.update { it.copy(deleting = emoji) }
    }

    fun cancelDelete() = _state.update { it.copy(deleting = null) }

    /**
     * Exclui o emoji que espera a confirmação. Dando certo, ou com um 404 (já não existe), ele sai do catálogo na hora; uma
     * resposta incerta relê a lista.
     */
    fun confirmDelete() {
        val emoji = _state.value.deleting ?: return
        _state.update { it.copy(deleting = null) }
        if (!canDelete(emoji)) return
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.deleteEmoji(emoji.id) } ?: return@launch
            when {
                result is AdminResult.Done -> session.emojis.remove(emoji.id)
                result is AdminResult.Failed && result.failure == AdminFailure.NotFound -> session.emojis.remove(emoji.id)
                result is AdminResult.Failed && result.failure.reloadList -> reload()
            }
        }
    }

    fun dismissFailure() = adminBusy.clearFailure()

    private fun updateForm(change: (EmojiForm) -> EmojiForm) = _state.update { state ->
        state.form?.let { state.copy(form = change(it)) } ?: state
    }
}
