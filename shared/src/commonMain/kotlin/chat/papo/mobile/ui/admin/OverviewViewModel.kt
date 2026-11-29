package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.IconEdit
import chat.papo.mobile.admin.ServerDraft
import chat.papo.mobile.admin.ServerDraftProblems
import chat.papo.mobile.admin.ServerPatch
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.admin.serverDraftProblems
import chat.papo.mobile.admin.serverPatch
import chat.papo.mobile.admin.toImageChange
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.ServerDto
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A aba Visão geral: o servidor como foi lido ([server]) e o formulário que o edita ([draft]). O que sai no `PATCH` é só o que
 * mudou ([patch]); sem mudança, ou com algo que o servidor recusaria ([problems]), não há o que salvar.
 */
data class OverviewState(
    /** O servidor como o `GET /server` ou o `PATCH /server` o devolveu; nulo até a primeira leitura. */
    val server: ServerDto? = null,
    val loading: Boolean = true,
    /** A última leitura falhou (com ou sem dados antigos na tela): a tela oferece "Tentar de novo". */
    val loadFailed: Boolean = false,
    val draft: ServerDraft = ServerDraft(),
    /** A imagem escolhida ainda está sendo preparada. */
    val preparing: Boolean = false,
    /** Por que a última imagem escolhida não serviu; a anterior, se havia, continua valendo. */
    val refusal: ImageRefusal? = null,
    /** Espera a confirmação de uma mudança que encerra todas as sessões. */
    val confirming: Boolean = false,
    /** A última mudança valeu e o formulário ainda não foi mexido depois dela. */
    val saved: Boolean = false,
    /** A mudança encerrou as sessões, a desta conta inclusive: a tela sai da administração. */
    val sessionEnded: Boolean = false,
) {
    /** O que seria enviado; nulo até o servidor ser lido. */
    val patch: ServerPatch? get() = server?.let { serverPatch(it, draft) }

    val problems: ServerDraftProblems? get() = server?.let { serverDraftProblems(it, draft) }

    /** Dá para salvar: há o que enviar, o servidor aceitaria e nada está sendo lido ou preparado. */
    val canSave: Boolean
        get() = !loading && !preparing && patch?.isEmpty == false && problems?.none == true
}

/**
 * Edita o servidor da conta de [session] (`PATCH /server`, dono ou `manage_server`). Uma mudança por vez ([busy], [failure]),
 * nada é repetido sozinho (um 429 muito menos) e uma resposta incerta relê o servidor para a pessoa ver o que ficou.
 *
 * Trocar a senha ou mudar a visibilidade encerra todas as sessões do servidor, a desta conta inclusive (o servidor revoga as
 * conexões de todos): isso pede confirmação ([OverviewState.confirming]) e, com o servidor tendo respondido, [endSession] marca
 * esta conta como expirada, como na troca da senha da própria conta, para a tela principal levar ao "Entrar de novo". A senha
 * só existe no formulário: sai do estado antes do pedido e não é guardada em lugar nenhum. O servidor não anuncia mudança dele
 * pelo tempo real, então [onServerChanged] leva o nome e o ícone novos ao registro, de onde o resto do app os lê.
 */
class OverviewViewModel(
    private val session: AccountSession,
    private val reducer: ImageReducer,
    /** Grava o nome e o ícone do servidor no registro da conta. */
    private val onServerChanged: suspend (ServerDto) -> Unit,
    /** Marca esta conta como sem sessão (o servidor já a encerrou). */
    private val endSession: suspend () -> Unit,
    /** Onde o arquivo escolhido é lido: o provedor do sistema bloqueia a thread. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(OverviewState())
    val state: StateFlow<OverviewState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var pickJob: Job? = null

    /** Mensagens esperando para sair: encerrar a sessão acaba com a conexão em que elas iriam. */
    val queued: Int get() = session.chat.outbox.value.size

    init {
        load()
    }

    /** Lê o servidor (`GET /server`, público) e põe o formulário como ele está; só por pedido da pessoa, nunca sozinho. */
    fun load() {
        loadJob?.cancel()
        pickJob?.cancel()
        _state.update { it.copy(loading = true, loadFailed = false, preparing = false) }
        loadJob = viewModelScope.launch {
            val server = try {
                session.auth.server()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, loadFailed = true) }
                return@launch
            }
            show(server)
            publish(server)
        }
    }

    private fun show(server: ServerDto) = _state.update {
        it.copy(server = server, loading = false, loadFailed = false, draft = ServerDraft.of(server), refusal = null, confirming = false)
    }

    /** Leva o servidor ao registro; se o banco falhar, a próxima leitura da tela do servidor o acerta. */
    private suspend fun publish(server: ServerDto) {
        try {
            onServerChanged(server)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // O registro só guarda uma cópia para o resto do app; a tela já mostra o que o servidor disse.
        }
    }

    fun setName(name: String) = edit { it.copy(name = name) }

    fun setPublic(public: Boolean) = edit { it.copy(public = public, password = if (public) "" else it.password) }

    fun setPassword(password: String) = edit { it.copy(password = password) }

    /** Remove o ícone ao salvar (só faz sentido se o servidor tem um). */
    fun removeIcon() = setIcon(IconEdit.Remove)

    /** Volta ao ícone que o servidor tem. */
    fun keepIcon() = setIcon(IconEdit.Keep)

    private fun setIcon(icon: IconEdit) {
        if (!canEdit()) return
        pickJob?.cancel()
        _state.update { it.copy(preparing = false, refusal = null, draft = it.draft.copy(icon = icon), saved = false) }
    }

    /**
     * Prepara [file] como ícone: lê (até o limite de [PREVIEW_MAX_BYTES]), recorta ao centro, reduz a até 512 px e 2 MiB, os
     * limites do servidor para o ícone, e confere o formato. Se não serve, o motivo fica em [OverviewState.refusal]. Escolher
     * outra enquanto uma é preparada troca a anterior.
     */
    fun pick(file: OutgoingFile) {
        if (!canEdit()) return
        pickJob?.cancel()
        _state.update { it.copy(preparing = true, refusal = null, saved = false) }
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

    private fun finishPick(reduction: ImageReduction) = _state.update { state ->
        when (reduction) {
            is ImageReduction.Refused -> state.copy(preparing = false, refusal = reduction.reason)
            is ImageReduction.Ready -> {
                // O redutor só devolve formatos que o servidor aceita; se algum dia não for, a imagem é recusada aqui.
                val format = formatFor(reduction.image.mimeType)
                if (format == null) {
                    state.copy(preparing = false, refusal = ImageRefusal.NotAnImage)
                } else {
                    state.copy(preparing = false, draft = state.draft.copy(icon = IconEdit.Replace(reduction.image, format)))
                }
            }
        }
    }

    /**
     * Salva o que mudou. Uma mudança que encerra as sessões espera antes a confirmação ([confirmSave]); as outras saem já. Sem
     * nada a enviar, ou com algo que o servidor recusaria, não faz nada.
     */
    fun save() {
        val state = _state.value
        val patch = state.patch
        if (patch == null || !state.canSave || busy.value) return
        if (patch.endsSessions) {
            _state.update { it.copy(confirming = true) }
            return
        }
        send(patch)
    }

    fun cancelSave() = _state.update { it.copy(confirming = false) }

    /** Salva o que espera a confirmação de [save]. */
    fun confirmSave() {
        val state = _state.value
        val patch = state.patch
        _state.update { it.copy(confirming = false) }
        if (patch == null || !state.confirming || !state.canSave || busy.value) return
        send(patch)
    }

    private fun send(patch: ServerPatch) {
        // A senha sai do estado antes de o pedido sair: com ou sem sucesso, quem a quiser de novo a digita.
        _state.update { it.copy(draft = it.draft.copy(password = ""), saved = false) }
        viewModelScope.launch {
            val result = adminBusy.run {
                session.admin.patchServer(patch.name, patch.icon.toImageChange(), patch.public, patch.password)
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> saved(result.value, patch.endsSessions)
                is AdminResult.Failed -> if (result.failure.reloadList) load()
            }
        }
    }

    /** O servidor aceitou: mostra o que ele devolveu, leva ao registro e, se as sessões acabaram, acaba com a desta conta. */
    private suspend fun saved(server: ServerDto, endsSessions: Boolean) {
        // Sair da tela agora não pode deixar a conta com um cookie que o servidor já recusa.
        withContext(NonCancellable) {
            show(server)
            _state.update { it.copy(saved = true) }
            publish(server)
            if (endsSessions) {
                try {
                    endSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // O próximo pedido com o cookie velho dá 401 e o PapoClient marca a conta como expirada do mesmo jeito.
                }
                _state.update { it.copy(sessionEnded = true) }
            }
        }
    }

    fun dismissFailure() = adminBusy.clearFailure()

    private fun canEdit(): Boolean = _state.value.server != null && !_state.value.loading && !busy.value

    private fun edit(change: (ServerDraft) -> ServerDraft) {
        if (!canEdit()) return
        _state.update { it.copy(draft = change(it.draft), saved = false) }
    }
}
