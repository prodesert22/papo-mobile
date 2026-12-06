package chat.papo.mobile.ui.chat

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.coerceIn
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.ConversationAccess
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.Draft
import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.IncomingShare
import chat.papo.mobile.chat.Located
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.checkAddition
import chat.papo.mobile.chat.checkLimits
import chat.papo.mobile.chat.conversationAccess
import chat.papo.mobile.chat.encodeMentions
import chat.papo.mobile.chat.renderMentions
import chat.papo.mobile.chat.toOutgoing
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.SPOILER_PREFIX
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.CompressionState
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.VideoCompressionException
import chat.papo.mobile.media.VoiceRecording
import chat.papo.mobile.media.compressedTo
import chat.papo.mobile.media.shrinksTo
import chat.papo.mobile.media.source
import chat.papo.mobile.media.toOutgoingFile
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.toUiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Mensagem que a conversa deve mostrar ao abrir, como um resultado de busca, com o instante dela dado pelo servidor.
 * Com [approximate], [createdAtIso] é o de uma notificação, um pouco depois do da mensagem (ver `ChatStore.locate`).
 */
data class MessageTarget(val id: String, val createdAtIso: String, val approximate: Boolean = false)

data class ChatUiState(
    val replyTo: Message? = null,
    val editing: Message? = null,
    val files: List<OutgoingFile> = emptyList(),
    /** Os arquivos de [files] que o usuário marcou como spoiler; saem com o aviso e chegam cobertos para quem lê. */
    val spoilerFiles: Set<OutgoingFile> = emptySet(),
    /** Os vídeos de [files] na fila da compressão, sendo comprimidos ou que falharam; os outros não aparecem aqui. */
    val compressions: Map<OutgoingFile, CompressionState> = emptyMap(),
    /** Por que o último lote de arquivos escolhidos não entrou por inteiro; some quando o usuário fecha o aviso ou escolhe de novo. */
    val attachProblem: AttachmentProblem? = null,
    /** Salvando a edição de uma mensagem (editar segue síncrono; enviar não trava o compositor). */
    val savingEdit: Boolean = false,
    val loadingOlder: Boolean = false,
    val reachedStart: Boolean = false,
    /** A primeira busca das mensagens recentes terminou, com ou sem sucesso ([loadProblem] diz qual). */
    val loadedOnce: Boolean = false,
    /** Por que a busca das mensagens recentes falhou; some quando uma dá certo. Sem nada guardado, a tela fica sem conversa. */
    val loadProblem: UiError? = null,
    /** Buscando de novo as mensagens recentes depois de uma falha. */
    val reloading: Boolean = false,
    val error: UiError? = null,
    val pinnedList: List<Message>? = null,
    /** Procurando no histórico a mensagem pedida ao abrir. */
    val locating: Boolean = false,
    /** Mensagem pedida ao abrir, já ao alcance da lista: a tela rola até ela e a destaca. */
    val focusId: String? = null,
    /** A mensagem procurada (pedida ao abrir ou original de uma resposta) não existe mais na conversa. */
    val targetMissing: Boolean = false,
    /** Lendo um trecho antigo: carregando o que vem depois dele. */
    val loadingNewer: Boolean = false,
    /** Voltando do trecho antigo para as mensagens recentes. */
    val returning: Boolean = false,
    /** Muda a cada volta às mensagens recentes, para a tela rolar até o fim. */
    val latestTick: Int = 0,
    /** Ids de mensagens que o servidor não tem mais: a prévia de quem as respondeu avisa e deixa de ser tocável. */
    val missingReplies: Set<String> = emptySet(),
    /** Id da original que a procura não alcançou no limite de páginas: a tela oferece continuar de onde parou. */
    val replyNotReached: String? = null,
) {
    /** As posições de [files] marcadas como spoiler, como [chat.papo.mobile.data.api.ChatApi.sendMessage] as pede. */
    val spoilerIndexes: Set<Int> get() = files.indices.filterTo(HashSet()) { files[it] in spoilerFiles }

    /** Há vídeo na fila da compressão ou sendo comprimido. */
    val compressing: Boolean get() = compressions.values.any { it !is CompressionState.Failed }

    /**
     * Os arquivos podem sair: todos ainda existem, nenhum vídeo está sendo comprimido e juntos respeitam os limites (um vídeo
     * que dá para comprimir entra no compositor acima deles, ver [checkAddition]).
     */
    val filesReady: Boolean get() = files.none { it.unavailable } && !compressing && checkLimits(files) == null
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val session: AccountSession,
    val channelId: String,
    private val target: MessageTarget? = null,
    /** A gravação de mensagens de voz do app (uma por vez); null onde a plataforma não grava. */
    private val voice: VoiceRecording? = null,
) : ViewModel() {
    private val chat = session.chat

    /** De quem é a gravação de voz desta conversa: a conta e o canal, já que o mesmo UUID em outra conta é outra conversa (regra 4). */
    val voiceOwner = "${session.accountId}/$channelId"

    /** Os spoilers que o usuário já mostrou nesta conversa; somem com ela, e a lista rolar não os esconde de novo. */
    val spoilers = SpoilerReveals()

    private val limit = MutableStateFlow(PAGE)

    val messages: StateFlow<List<Message>> = limit
        .flatMapLatest { chat.messages(channelId, it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** O que o usuário mandou nesta conversa e o servidor ainda não confirmou, do mais antigo ao mais novo. */
    val pending: StateFlow<List<PendingMessage>> = chat.outbox
        .map { all -> all.filter { it.channelId == channelId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, chat.outbox.value.filter { it.channelId == channelId })

    private val _state = MutableStateFlow(ChatUiState(locating = target != null))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /**
     * O que a conta pode fazer nesta conversa (canal ou conversa direta), segundo as permissões que a sessão conhece.
     * Já nasce calculado com o que há agora; sem dados as respostas são "desconhecido", que oferece tudo.
     */
    val access: StateFlow<ConversationAccess> = combine(chat.access, chat.dms, ::accessTo)
        .stateIn(viewModelScope, SharingStarted.Eagerly, accessTo(chat.access.value, chat.dms.value))

    /** Nomes escolhidos no autocompletar deste rascunho, para virar menção no envio. */
    private val pickedMentions = HashMap<String, String>()

    /** Os mesmos nomes, só para ler: o compositor destaca no campo o que vai virar menção. */
    val picked: Map<String, String> get() = pickedMentions

    init {
        // Enquanto este ViewModel existir a conversa não é podada do aparelho ([onCleared] encerra a contagem).
        chat.conversationOpened(channelId)
        chat.setViewing(channelId)
        var located = false
        whileReadable {
            coroutineScope {
                this@coroutineScope.launch { quietly { chat.loadPinned(channelId) } }
                loadLatest()
                _state.update { it.copy(loadedOnce = true, reachedStart = !chat.hasOlder(channelId)) }
                // A mensagem pedida só se procura uma vez: se a leitura se perder no meio, a procura recomeça quando voltar.
                if (!located) {
                    target?.let { locate(it) }
                    located = true
                }
            }
        }
        // Cada conexão nova do tempo real pode ter perdido mensagens desta conversa, e a anterior pode nem ter existido
        // (o app voltou do segundo plano): a conversa busca o fim do histórico sem esperar um toque.
        viewModelScope.launch {
            chat.connections.collectLatest { count -> if (count > 0) catchUp(count) }
        }
    }

    /** A conexão do tempo real em que começou a busca mais nova das mensagens recentes; -1 antes da primeira. */
    private var loadConnection = -1

    /** Quantas buscas das mensagens recentes estão em curso. */
    private var loadsInFlight = 0

    /**
     * Busca o que a conversa perdeu até a conexão número [connection]. Não repete a busca que já começou nela (abrir uma
     * conversa com o tempo real de pé pede as mensagens uma vez só), a não ser que tenha falhado. Quem lê um trecho
     * antigo fica onde está: o fim do histórico vem quando voltar para ele.
     */
    private suspend fun catchUp(connection: Int) {
        // Na primeira conexão da sessão as permissões ainda estão chegando: sem esperar por elas, a conversa que a
        // leitura nega seria pedida para receber um 403 certo.
        if (!chat.channelsSynced.value) withTimeoutOrNull(FIRST_SYNC_WAIT) { chat.channelsSynced.first { it } }
        // A primeira busca ainda nem começou: ela começa com esta conexão já de pé e cobre o que chegou nela.
        if (!_state.value.loadedOnce && loadsInFlight == 0) return
        if (loadConnection >= connection && _state.value.loadProblem == null) return
        refreshQuietly()
    }

    /**
     * Busca as mensagens recentes sem mexer na rolagem nem mostrar que está buscando. A falha aparece no aviso de sempre,
     * a não ser com [reportFailure] falso: é a busca adiantada de quem ainda vai tentar de novo quando o tempo real voltar.
     */
    private suspend fun refreshQuietly(reportFailure: Boolean = true) {
        if (readDenied || channelId in chat.detached.value) return
        if (loadLatest(reportFailure)) _state.update { it.copy(reachedStart = !chat.hasOlder(channelId)) }
    }

    /** Mensagens com uma reação em voo; só a thread principal mexe nele. */
    private val reacting = HashSet<String>()

    init {
        // O servidor avisa quando uma mensagem é apagada: quem a respondeu passa a mostrar isso sem percorrer o histórico.
        viewModelScope.launch {
            session.ws.events.collect { if (it is WsEvent.MessageDeleted) onMessageDeleted(it) }
        }
        // O que se apagou com o tempo real fora do ar e uma leitura do histórico provou chega como se fosse o evento.
        viewModelScope.launch { chat.reconciledDeletions.collect(::onMessageDeleted) }
    }

    private suspend fun locate(target: MessageTarget) {
        var located: Located? = null
        attempt { located = chat.locate(channelId, target.id, target.createdAtIso, target.approximate) }
        settle(target.id, located)
    }

    /** Aplica o resultado de uma procura: rola até a mensagem, avisa que sumiu ou que a procura parou. [located] nulo é falha (já no erro). */
    private fun settle(id: String, located: Located?) {
        when (located) {
            is Located.Found -> {
                // A janela da tela precisa alcançar a mensagem e sobrar contexto antes dela.
                limit.update { maxOf(it, located.position + PAGE) }
                _state.update { it.copy(locating = false, focusId = id) }
            }
            Located.Missing -> _state.update {
                it.copy(locating = false, targetMissing = true, missingReplies = it.missingReplies.plusBounded(id))
            }
            Located.NotReached -> _state.update { it.copy(locating = false, replyNotReached = id) }
            null -> _state.update { it.copy(locating = false) }
        }
    }

    /** Leva a tela à mensagem que [message] responde, procurando para trás no histórico se ela não está carregada. */
    fun openReply(message: Message) {
        searchOriginal(message.replyTo ?: return)
    }

    /** Segue a procura que parou no limite de páginas, a partir da mensagem mais antiga já carregada. */
    fun continueReplySearch() {
        searchOriginal(_state.value.replyNotReached ?: return)
    }

    fun dismissReplyNotReached() = _state.update { it.copy(replyNotReached = null) }

    /**
     * Leva a tela à mensagem [target] desta conversa (a barra de áudio), procurando-a no histórico se ela não está carregada.
     * Uma procura por vez: com outra em andamento, ou sem acesso à leitura, nada acontece.
     */
    fun showMessage(target: MessageTarget) {
        val s = _state.value
        if (s.locating || s.returning || readDenied) return
        _state.update { it.copy(locating = true, replyNotReached = null, focusId = null) }
        viewModelScope.launch { locate(target) }
    }

    private fun searchOriginal(id: String) {
        val s = _state.value
        // Uma procura por vez, e a original já dada como apagada não se procura de novo.
        if (s.locating || s.returning || id in s.missingReplies || readDenied) return
        _state.update { it.copy(locating = true, replyNotReached = null, focusId = null) }
        viewModelScope.launch {
            var located: Located? = null
            attempt { located = chat.locateOlder(channelId, id) }
            settle(id, located)
        }
    }

    internal fun onMessageDeleted(event: WsEvent.MessageDeleted) {
        if (event.channelId == channelId) noteMissing(event.id)
    }

    private fun noteMissing(id: String) = _state.update { it.copy(missingReplies = it.missingReplies.plusBounded(id)) }

    /**
     * Toque duplo que reage: alterna o [emoji] (👍 até a pessoa escolher outro nas configurações; pode ser um do servidor) na
     * mensagem. Ignorado enquanto a reação anterior dela ainda está em voo.
     */
    fun quickReact(message: Message, emoji: EmojiRef = EmojiRef.Unicode(DoubleTapChoice.Default.emoji)) {
        if (!reacting.add(message.id)) return
        viewModelScope.launch {
            try {
                // A linha da tela pode estar um passo atrás do banco: decide o "já reagi" pelo que está guardado.
                val current = messages.value.firstOrNull { it.id == message.id } ?: message
                attempt { chat.toggleReaction(current, (emoji as? EmojiRef.Custom)?.id, (emoji as? EmojiRef.Unicode)?.char) }
            } finally {
                reacting.remove(message.id)
            }
        }
    }

    /** Lendo um trecho antigo, a rolagem chegou perto do fim dele: carrega o que vem depois. */
    fun loadNewer() {
        val s = _state.value
        if (s.loadingNewer || s.returning || s.locating || s.focusId != null || channelId !in chat.detached.value || readDenied) return
        _state.update { it.copy(loadingNewer = true) }
        viewModelScope.launch {
            var added = 0
            attempt { added = chat.loadNewer(channelId) }
            // A janela da tela conta a partir da mais nova: cresce junto, para o que estava à vista não sair dela.
            limit.update { it + added }
            _state.update { it.copy(loadingNewer = false) }
        }
    }

    /** Deixa o trecho antigo e volta para as mensagens recentes. */
    fun goToLatest() {
        if (_state.value.returning || readDenied) return
        _state.update { it.copy(returning = true, focusId = null) }
        viewModelScope.launch {
            if (attempt { chat.refreshLatest(channelId) }) {
                limit.value = PAGE
                _state.update { it.copy(reachedStart = !chat.hasOlder(channelId), latestTick = it.latestTick + 1) }
            }
            _state.update { it.copy(returning = false) }
        }
    }

    /**
     * A tela desta conversa voltou a ser a visível. Se o tempo real não está de pé (o app acabou de voltar do segundo
     * plano, ou o servidor não deixa conectar), as mensagens novas vêm por REST agora, sem esperar por ele.
     */
    fun onVisible() {
        chat.setViewing(channelId)
        if (!_state.value.loadedOnce || loadsInFlight > 0 || chat.connection.value == WsState.Connected) return
        // Se falhar não avisa: o tempo real ainda está voltando, e a conexão dele repete esta busca e avisa se for o caso.
        viewModelScope.launch { refreshQuietly(reportFailure = false) }
    }

    /** Esta conversa deixou de ser a visível (estacionada, ou fora da tela); a que a substituiu, se já foi marcada, fica. */
    fun onHidden() = chat.clearViewing(channelId)

    /**
     * Termina o destaque. Com [id], só vale se o destaque ainda é dessa mensagem: a tela chama isto ao cancelar o efeito
     * do destaque anterior, e sem a conferência esse aviso atrasado apagaria o destaque que acabou de começar.
     */
    fun clearFocus(id: String? = null) = _state.update { if (id == null || it.focusId == id) it.copy(focusId = null) else it }

    fun dismissTargetMissing() = _state.update { it.copy(targetMissing = false) }

    fun loadOlder() {
        val s = _state.value
        // Enquanto a mensagem pedida é procurada, é a procura que pagina o histórico.
        if (s.loadingOlder || s.reachedStart || !s.loadedOnce || s.locating || readDenied) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            // Primeiro mostra o que já está guardado; só vai ao servidor quando acaba.
            if (messages.value.size < limit.value) attempt { chat.loadOlder(channelId) }
            limit.value += PAGE
            _state.update { it.copy(loadingOlder = false, reachedStart = !chat.hasOlder(channelId) && messages.value.size < limit.value - PAGE) }
        }
    }

    fun onTyping() {
        viewModelScope.launch { runCatching { chat.notifyTyping(channelId) } }
    }

    fun pickMention(username: String, userId: String) {
        pickedMentions[username] = userId
    }

    /**
     * Põe os arquivos escolhidos no compositor, um a um e na ordem: o que respeita os limites de uma mensagem entra, o
     * que não respeita fica de fora e o primeiro motivo vira [ChatUiState.attachProblem]. O texto e o que já estava
     * anexado ficam como estavam. Um arquivo cujo nome já começa com [SPOILER_PREFIX] entra marcado como spoiler, que é o que
     * esse nome quer dizer: o olho da bandeja mostra o que vai ser enviado.
     */
    fun addFiles(picked: List<OutgoingFile>) = _state.update { state ->
        var accepted = state.files
        var problem: AttachmentProblem? = null
        for (file in picked) {
            val candidate = accepted + file
            val refused = checkAddition(candidate)
            if (refused == null) accepted = candidate else if (problem == null) problem = refused
        }
        val named = (accepted - state.files.toSet()).filter { it.name.startsWith(SPOILER_PREFIX) }
        state.copy(files = accepted, spoilerFiles = state.spoilerFiles + named, attachProblem = problem)
    }

    /**
     * Põe no compositor o que outro aplicativo compartilhou para esta conversa: os arquivos, com os limites de [addFiles], e o
     * texto, depois do que já estava escrito (numa linha nova). Nada é enviado: a pessoa revisa e toca em enviar. Espera o
     * rascunho guardado voltar ao campo, para não ser apagado por ele; uma edição em andamento termina antes, como se a pessoa a
     * tivesse cancelado, e o rascunho de antes dela volta. Os arquivos são descritos fora da thread principal.
     */
    fun receiveShare(share: IncomingShare) {
        viewModelScope.launch {
            draftRestored.join()
            val files = if (share.hasFiles) share.files() else emptyList()
            if (_state.value.editing != null) finishEdit()
            if (files.isNotEmpty()) addFiles(files)
            share.text?.let(::appendToDraft)
        }
    }

    /** Acrescenta [text] ao fim do compositor, numa linha nova se já havia texto, e guarda o rascunho. Não é digitação: não avisa. */
    private fun appendToDraft(text: String) {
        val current = draft.text.trimEnd()
        replaceDraft(if (current.isEmpty()) text else "$current\n$text")
        textChanged = true
        saveDraft()
    }

    fun removeFile(file: OutgoingFile) {
        cancelCompression(file)
        if (file !in _state.value.files) return
        _state.update { it.copy(files = it.files - file, spoilerFiles = it.spoilerFiles - file) }
        file.release()
    }

    /** Marca [file], do compositor, como spoiler, ou tira a marca. A marca fica com o arquivo mesmo se ele for comprimido ou voltar ao original. */
    fun toggleSpoiler(file: OutgoingFile) = _state.update { s ->
        when {
            file !in s.files -> s
            file in s.spoilerFiles -> s.copy(spoilerFiles = s.spoilerFiles - file)
            else -> s.copy(spoilerFiles = s.spoilerFiles + file)
        }
    }

    private val compressionJobs = HashMap<OutgoingFile, Job>()

    /**
     * Comprime para [target] cada vídeo de [files] que é maior que ele; os outros ficam como estão, e os que já estão na fila
     * também. Um de cada vez, a partir do arquivo escolhido (e não do já comprimido): o resultado toma o lugar do vídeo no
     * compositor. Se falha, o vídeo fica como estava, com o motivo em [ChatUiState.compressions].
     */
    fun compressVideos(files: List<OutgoingFile>, target: CompressionTarget) {
        for (file in files) {
            val video = file.source.video
            if (video == null || !file.shrinksTo(target) || file in compressionJobs || file !in _state.value.files) continue
            _state.update { it.copy(compressions = it.compressions + (file to CompressionState.Waiting)) }
            val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = video.compress(target) { progress -> showProgress(file, progress) }
                    // Sem suspender entre receber o resultado e guardá-lo: ele sempre tem um dono.
                    compressionJobs.remove(file)
                    replaceFile(file, file.source.compressedTo(result))
                } catch (e: VideoCompressionException) {
                    // Cancelada no instante em que falhou: o vídeo pode já estar em outra compressão, que não é desta.
                    currentCoroutineContext().ensureActive()
                    compressionJobs.remove(file)
                    _state.update { it.copy(compressions = it.compressions + (file to CompressionState.Failed(e.failure))) }
                }
            }
            compressionJobs[file] = job
            job.start()
        }
    }

    /** Tira [file] da fila da compressão ou para a dele; o vídeo fica como estava. */
    fun cancelCompression(file: OutgoingFile) {
        compressionJobs.remove(file)?.cancel()
        _state.update { it.copy(compressions = it.compressions - file) }
    }

    /** Para todas as compressões desta conversa; o que já foi comprimido fica. */
    fun cancelCompressions() = compressionJobs.keys.toList().forEach(::cancelCompression)

    /** Volta ao vídeo como foi escolhido, no lugar do comprimido. */
    fun restoreOriginal(file: OutgoingFile) {
        val original = file.original ?: return
        cancelCompression(file)
        replaceFile(file, original)
    }

    /** Troca [old] por [new] na mesma posição. O [old] comprimido solta a memória dele; o escolhido não guarda nada. */
    private fun replaceFile(old: OutgoingFile, new: OutgoingFile) {
        if (old !in _state.value.files) {
            new.release()
            return
        }
        _state.update { s ->
            s.copy(
                files = s.files.map { if (it === old) new else it },
                spoilerFiles = if (old in s.spoilerFiles) s.spoilerFiles - old + new else s.spoilerFiles,
                compressions = s.compressions - old,
            )
        }
        old.release()
    }

    /** Chega da thread da compressão: só vale enquanto o vídeo ainda está na fila dela. */
    private fun showProgress(file: OutgoingFile, progress: Float) = _state.update {
        val current = it.compressions[file]
        if (current == null || current is CompressionState.Failed) {
            it
        } else {
            it.copy(compressions = it.compressions + (file to CompressionState.Running(progress)))
        }
    }

    /** O compositor deixa de ter arquivos que não foram mandados: para as compressões e solta a memória deles. */
    private fun discardFiles() {
        cancelCompressions()
        val files = _state.value.files
        _state.update { it.copy(files = emptyList(), spoilerFiles = emptySet(), compressions = emptyMap()) }
        files.forEach { it.release() }
    }

    /** A câmera não entregou a foto ([problem]): o aviso da conversa diz por quê, e o que já estava anexado fica. */
    fun cameraFailed(problem: CameraProblem) = _state.update { it.copy(attachProblem = AttachmentProblem.Camera(problem)) }

    fun dismissAttachProblem() = _state.update { it.copy(attachProblem = null) }

    /**
     * Envia a gravação de voz desta conversa, pronta na revisão, como uma mensagem só dela: o arquivo `audio_*.webm`, sem
     * texto. Responde à mensagem que o compositor está respondendo, e a resposta é gasta; o texto escrito e os arquivos
     * escolhidos ficam no compositor, para a mensagem seguinte. Sem permissão de enviar ou anexar, ou editando, a gravação fica na revisão.
     */
    fun sendVoice() {
        val voice = voice ?: return
        val s = _state.value
        if (s.editing != null || !access.value.send || !access.value.attach) return
        val clip = voice.takeClip(voiceOwner) ?: return
        chat.enqueue(channelId, "", s.replyTo?.id, listOf(clip.toOutgoingFile()))
        _state.update { it.copy(replyTo = null, error = null) }
        saveDraft()
    }

    fun startReply(message: Message) {
        if (_state.value.editing != null) finishEdit()
        _state.update { it.copy(replyTo = message) }
        saveDraft()
    }

    fun startEdit(message: Message) {
        // Editar troca o compositor por inteiro (até os arquivos escolhidos saem): a gravação não tem como ficar.
        voice?.discard(voiceOwner)
        // Editar uma segunda mensagem em seguida volta ao mesmo rascunho de antes, não ao texto da primeira.
        if (stashed == null) stashed = StashedDraft(draft.text, _state.value.replyTo)
        val shown = renderMentions(message.content) { chat.users.value[it]?.username }
        replaceDraft(shown)
        discardFiles()
        _state.update { it.copy(editing = message, replyTo = null) }
    }

    fun cancelContext() {
        if (_state.value.editing != null) {
            finishEdit()
        } else {
            _state.update { it.copy(replyTo = null) }
            saveDraft()
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /**
     * "Tentar reconectar": busca de novo as mensagens recentes e apressa o tempo real, se ele estiver esperando para tentar.
     * Um toque por vez; a busca em curso segue até falhar ou dar certo.
     */
    fun retryLoad() {
        chat.reconnectNow()
        reload()
    }

    /** Fecha o aviso da busca que falhou; as mensagens guardadas continuam na tela. */
    fun dismissLoadProblem() = _state.update { it.copy(loadProblem = null) }

    private fun reload() {
        if (_state.value.reloading || access.value.readDenied) return
        _state.update { it.copy(reloading = true) }
        viewModelScope.launch {
            try {
                if (loadLatest()) _state.update { it.copy(reachedStart = !chat.hasOlder(channelId)) }
            } finally {
                _state.update { it.copy(reloading = false) }
            }
        }
    }

    /** Busca a página mais recente; a falha fica em [ChatUiState.loadProblem], e não no aviso dos outros erros. */
    private suspend fun loadLatest(reportFailure: Boolean = true): Boolean {
        // A busca cobre o que o tempo real entregou até a conexão de agora; o que vier numa conexão nova pede outra.
        loadConnection = maxOf(loadConnection, chat.connections.value)
        loadsInFlight++
        return try {
            chat.refreshLatest(channelId)
            _state.update { it.copy(loadProblem = null) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // O servidor recusou: o que o app sabia das permissões pode estar velho (ver [attempt]).
            if (e is ApiException && e.isForbidden) chat.requestRefresh()
            if (reportFailure) _state.update { it.copy(loadProblem = e.toUiError()) }
            false
        } finally {
            loadsInFlight--
        }
    }

    // Permissões

    private fun accessTo(snapshot: PermissionSnapshot, dms: List<Dm>) =
        conversationAccess(snapshot, session.userId, channelId, isDm = dms.any { it.id == channelId })

    /** A leitura da conversa foi negada com certeza: nada dela se pede ao servidor, e o que estava guardado já foi apagado. */
    private val readDenied get() = access.value.readDenied

    /**
     * Roda [block] quando a leitura da conversa não está negada, ao abrir e de novo a cada vez que ela volta. Se for
     * negada, o [block] em andamento é cancelado e as fixadas que a tela mantinha abertas se descartam; o rascunho fica.
     */
    private fun whileReadable(block: suspend () -> Unit) {
        viewModelScope.launch {
            access.map { it.readDenied }.distinctUntilChanged().collectLatest { denied ->
                if (denied) hidePinned() else block()
            }
        }
    }

    /** Trabalho que pode falhar sem que ninguém precise saber; o cancelamento segue adiante. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    // Rascunho

    /**
     * O campo do compositor: o texto, o cursor e a composição do teclado. Mora aqui, e não na tela, para sobreviver a sair
     * da conversa e voltar. A digitação o muda direto; [draftEdited] avisa o que isso significa para o rascunho.
     */
    val draftState = TextFieldState()

    /** O que está escrito no compositor, com o cursor. */
    val draft: TextFieldValue get() = TextFieldValue(draftState.text.toString(), draftState.selection)

    /** O texto do compositor que o rascunho guardado e o aviso de "digitando" já levaram em conta. */
    private var settledText = ""

    /** Texto e resposta de antes de uma edição, para voltar a eles quando ela acabar. Enquanto existe, nada é guardado. */
    private var stashed: StashedDraft? = null

    /** O usuário já mexeu no texto: o que o banco devolver não pode sobrescrevê-lo. */
    private var textChanged = false

    private class StashedDraft(val text: String, val replyTo: Message?)

    /** A leitura do rascunho guardado; o que chega de fora ao compositor espera por ela para não ser apagado por ela. */
    private val draftRestored = viewModelScope.launch { restoreDraft() }

    /** O compositor foi mudado por quem não é o teclado (emoji, menção escolhida): põe [value] nele e guarda o rascunho. */
    fun onDraftChange(value: TextFieldValue) {
        writeDraft(value)
        draftEdited()
    }

    /**
     * O texto do compositor mudou (digitação, emoji, menção escolhida): guarda o rascunho e avisa que está digitando. Sem
     * mudança no texto (só o cursor andou) não faz nada, e pode ser chamada mais de uma vez para a mesma mudança.
     */
    fun draftEdited() {
        val text = draft.text
        if (text == settledText) return
        settledText = text
        textChanged = true
        if (text.isNotEmpty()) onTyping()
        saveDraft()
    }

    /** Põe [value] no campo; só troca o texto se ele mudou, para não interromper a composição do teclado à toa. */
    private fun writeDraft(value: TextFieldValue) {
        draftState.edit {
            if (toString() != value.text) replace(0, length, value.text)
            selection = value.selection.coerceIn(0, length)
        }
    }

    /** O texto veio de dentro (restaurar, editar, voltar de uma edição, enviar): é o novo ponto de partida, não digitação. */
    private fun replaceDraft(text: String) {
        writeDraft(TextFieldValue(text, TextRange(text.length)))
        settledText = text
    }

    /** Guarda o compositor como rascunho da conversa; durante uma edição o que vale é o de antes dela. */
    private fun saveDraft() {
        if (stashed != null) return
        session.drafts.save(channelId, Draft(draft.text, _state.value.replyTo?.id))
    }

    /** Lê o rascunho guardado e o põe no compositor, sem pisar no que o usuário já escreveu enquanto o banco respondia. */
    private suspend fun restoreDraft() {
        val (saved, reply) = try {
            val saved = session.drafts.load(channelId) ?: return
            saved to saved.replyTo?.let { chat.storedMessage(channelId, it) } // null se a mensagem sumiu
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return // sem ler o banco a conversa abre vazia, como se não houvesse rascunho
        }
        if (stashed != null) return
        // Digitação que o campo ainda não contou (o aviso vem no quadro seguinte) também vale como "já mexeu".
        if (!textChanged && draft.text == settledText) replaceDraft(saved.text)
        if (_state.value.replyTo == null) _state.update { it.copy(replyTo = reply) }
    }

    /** A edição acabou, salva ou cancelada: o compositor volta ao que havia antes dela. */
    private fun finishEdit() {
        val before = stashed
        stashed = null
        replaceDraft(before?.text.orEmpty())
        _state.update { it.copy(editing = null, replyTo = before?.replyTo) }
    }

    /**
     * Manda o texto do compositor para a fila de envio, que o mostra na hora, ou salva a edição. Ao
     * enfileirar o compositor e o rascunho guardado são limpos de imediato (se o app fechasse antes de
     * gravar, o texto já enviado voltaria como rascunho); ao editar, só depois de salvar.
     */
    fun submit() {
        val s = _state.value
        val text = draft.text
        if (s.savingEdit || (text.isBlank() && s.files.isEmpty())) return
        // Arquivo que o provedor já perdeu não vai (o usuário o tira antes), nem vídeo acima do limite ou no meio da compressão.
        // O que foi escrito fica onde está.
        if (!s.filesReady) return
        // Sem permissão de envio só se edita: o servidor deixa o autor editar a própria mensagem sem olhar o envio.
        if (s.editing == null && !access.value.send) return
        val content = encodeMentions(text, pickedMentions, chat.users.value.values)
        val editing = s.editing
        if (editing == null) {
            enqueueComposer(content, emptyList())
            return
        }
        _state.update { it.copy(savingEdit = true, error = null) }
        viewModelScope.launch {
            val ok = attempt { chat.edit(editing.id, content) }
            if (ok) {
                pickedMentions.clear()
                finishEdit()
            }
            _state.update { it.copy(savingEdit = false) }
        }
    }

    /** Põe na fila de envio o que o compositor tem (resposta e arquivos) com [content] e [embeds], e o esvazia. */
    private fun enqueueComposer(content: String, embeds: List<OutgoingEmbed>) {
        val s = _state.value
        chat.enqueue(channelId, content, s.replyTo?.id, s.files, embeds, s.spoilerIndexes)
        pickedMentions.clear()
        // Daqui em diante a memória dos arquivos é da fila de envio.
        _state.update { it.copy(replyTo = null, files = emptyList(), spoilerFiles = emptySet(), compressions = emptyMap(), attachProblem = null, error = null) }
        replaceDraft("")
        session.drafts.save(channelId, null)
        session.drafts.flush()
    }

    /**
     * Envia o embed de [form] como uma mensagem, com o texto, a resposta e os arquivos que o compositor tem. Devolve false
     * (nada sai, o compositor fica como está) se o formulário tem problema, se a conta não pode enviar (ou anexar, quando
     * o embed leva uma imagem da galeria), se está editando ou se algum arquivo do compositor foi perdido.
     */
    fun sendEmbed(form: EmbedForm): Boolean {
        val s = _state.value
        if (s.editing != null || !access.value.send || !s.filesReady) return false
        val embed = form.toOutgoing(s.files.mapTo(HashSet()) { it.name }, s.files) ?: return false
        if (embed.files.isNotEmpty() && !access.value.attach) return false
        enqueueComposer(encodeMentions(draft.text, pickedMentions, chat.users.value.values), listOf(embed))
        return true
    }

    /**
     * Envia [link] sozinho como uma mensagem (o GIF ou a figurinha escolhidos na gaveta), respondendo à mensagem que o
     * compositor responde. O texto e os arquivos do compositor ficam onde estão, para seguirem numa mensagem própria. Devolve
     * false (nada sai) se a conta não pode enviar ou se está editando.
     */
    fun sendLink(link: String): Boolean {
        val s = _state.value
        if (s.editing != null || !access.value.send || link.isBlank()) return false
        chat.enqueue(channelId, link, s.replyTo?.id, emptyList())
        _state.update { it.copy(replyTo = null) }
        return true
    }

    /** Manda de novo uma mensagem que falhou; a incerta só vai com [confirmedDuplicate]. */
    fun retry(localId: String, confirmedDuplicate: Boolean = false) {
        chat.retry(localId, confirmedDuplicate)
    }

    /** Descarta uma mensagem da fila; se estava saindo, cancela o envio. */
    fun withdraw(localId: String) = chat.withdraw(localId)

    fun delete(message: Message) = launch {
        chat.delete(message.id)
        noteMissing(message.id)
    }

    fun react(message: Message, emojiId: String?, unicode: String?) = launch { chat.toggleReaction(message, emojiId, unicode) }

    fun setPinned(message: Message, pinned: Boolean) = launch { chat.setPinned(channelId, message.id, pinned) }

    fun markRead(message: Message) {
        if (readDenied) return
        viewModelScope.launch { runCatching { chat.markRead(channelId, message.id) } }
    }

    fun showPinned() {
        if (readDenied) return
        launch { _state.update { it.copy(pinnedList = chat.loadPinned(channelId)) } }
    }

    fun hidePinned() = _state.update { it.copy(pinnedList = null) }

    override fun onCleared() {
        chat.clearViewing(channelId)
        chat.conversationClosed(channelId)
        voice?.discard(voiceOwner)
        discardFiles()
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { attempt(block) }
    }

    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Throwable) {
        // O servidor recusou: o que o app sabia das permissões pode estar velho. A loja já pede nas próprias chamadas e
        // limita a uma releitura a cada poucos segundos, então aqui não sai uma segunda.
        if (e is ApiException && e.isForbidden) chat.requestRefresh()
        _state.update { it.copy(error = e.toUiError()) }
        false
    }

    private companion object {
        /** Quanto a busca depois da primeira conexão da sessão espera a lista de canais (e as permissões) chegar. */
        val FIRST_SYNC_WAIT = 10.seconds

        const val PAGE = 60L
    }
}

private const val MAX_MISSING_REPLIES = 200

/** Acrescenta [id] sem passar de [max]: o que foi dado como apagado há mais tempo é esquecido, e uma nova procura confirma de novo. */
internal fun Set<String>.plusBounded(id: String, max: Int = MAX_MISSING_REPLIES): Set<String> {
    val all = this - id + id
    return if (all.size > max) all.drop(all.size - max).toSet() else all
}
