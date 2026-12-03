package chat.papo.mobile.chat

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import chat.papo.mobile.core.MutationResult
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.core.runMutation
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.ChannelDto
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.DirectConversationDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.ExternalAuthorDto
import chat.papo.mobile.data.api.MessageDto
import chat.papo.mobile.data.api.MessageListResponse
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.PapoJson
import chat.papo.mobile.data.api.ReactionRequest
import chat.papo.mobile.data.api.ReactionSummaryDto
import chat.papo.mobile.data.api.UpdateChannelRequest
import chat.papo.mobile.data.api.UserReactionDto
import chat.papo.mobile.data.api.UserSummaryDto
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsCommand
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.data.ws.WsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import chat.papo.mobile.data.db.account.Channel as ChannelRow
import chat.papo.mobile.data.db.account.Dm as DmRow
import chat.papo.mobile.data.db.account.Message as MessageRow
import chat.papo.mobile.data.db.account.User as UserRow
import kotlinx.coroutines.channels.Channel as RequestChannel

/**
 * Conversas de uma conta. O banco local é a fonte do que a tela mostra: as
 * respostas REST e os eventos do WebSocket são gravados nele, e a tela observa.
 */
class ChatStore(
    private val myUserId: String,
    db: AccountDb,
    private val api: ChatApi,
    private val ws: WsClient,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** Fonte das permissões da conta. O padrão não conhece o dono do servidor e, sem ele, nada é negado. */
    private val permissions: AccessStore = AccessStore(db.metaQueries, api, scope, io),
    /** Decide o que fica guardado no aparelho; o padrão só poda as linhas, sem cache de mídia. */
    private val retention: MessageRetention = MessageRetention(db, io),
) {
    private val q = db.chatQueries
    private val meta = db.metaQueries
    private val syncMutex = Mutex()

    /**
     * A resposta do POST/DELETE de uma reação e o evento `react_update` chegam por caminhos que não têm ordem
     * entre si e gravam a mesma linha. Quem lê e grava sem esta trava pode escrever de volta o que leu antes da
     * gravação do outro e apagá-la: a contagem velha volta, ou o "eu reagi" some.
     */
    private val reactionLock = Mutex()

    val channels: StateFlow<List<Channel>> =
        q.selectChannels().asFlow().mapToList(io).map { rows -> rows.map { it.toModel() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** O que se sabe das permissões da conta; a regra que o lê está em `Permissions.kt`. */
    val access: StateFlow<PermissionSnapshot> = permissions.snapshot

    /** Os canais que a conta pode ver: sem os que a leitura nega e sem a categoria que o filtro esvaziou. */
    val visibleChannels: StateFlow<List<Channel>> =
        combine(channels, access) { list, snapshot -> visibleChannels(list, snapshot, myUserId) }
            .stateIn(scope, SharingStarted.Eagerly, visibleChannels(channels.value, access.value, myUserId))

    val dms: StateFlow<List<Dm>> =
        q.selectDms().asFlow().mapToList(io).map { rows -> rows.map { it.toModel() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val users: StateFlow<Map<String, User>> =
        q.selectUsers().asFlow().mapToList(io).map { rows -> rows.associate { it.id to it.toModel() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Canais cujo trecho guardado não chega à mensagem mais nova: o usuário abriu
     * uma mensagem antiga e está lendo em volta dela. A marca fica no banco, junto
     * das mensagens que descreve, e some quando o trecho volta a alcançar o fim.
     */
    val detached: StateFlow<Set<String>> =
        meta.keysWithPrefix(DETACHED).asFlow().mapToList(io).map { keys -> keys.mapTo(HashSet()) { it.removePrefix(DETACHED) } }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val _presence = MutableStateFlow<Map<String, Presence>>(emptyMap())
    val presence: StateFlow<Map<String, Presence>> = _presence.asStateFlow()

    private val _typing = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** Quem está digitando, por canal (sem o próprio usuário). */
    val typing: StateFlow<Map<String, Set<String>>> = _typing.asStateFlow()

    private val _voiceMembers = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** Quem está em cada canal de voz. */
    val voiceMembers: StateFlow<Map<String, Set<String>>> = _voiceMembers.asStateFlow()

    private val _pinned = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** Ids das mensagens fixadas, por canal (carregado sob demanda). */
    val pinned: StateFlow<Map<String, Set<String>>> = _pinned.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _syncError = MutableStateFlow<Throwable?>(null)
    val syncError: StateFlow<Throwable?> = _syncError.asStateFlow()

    private val _synced = MutableStateFlow(false)

    /**
     * Os canais, as permissões e os usuários já chegaram do servidor ao menos uma vez desde que a sessão abriu. Antes
     * disso a lista é a do banco, de uma sessão anterior, e o que a conta pode ler ainda é desconhecido.
     */
    val synced: StateFlow<Boolean> = _synced.asStateFlow()

    private val _channelsSynced = MutableStateFlow(false)

    /**
     * Os canais (e as conversas diretas) já chegaram do servidor e foram gravados ao menos uma vez desde que a sessão abriu.
     * Vale antes de [synced]: não espera a leitura de todos os usuários, que num servidor grande leva várias páginas e pode
     * falhar (um 429) sem desfazer isto. A lista de canais tem o que o servidor mandou; os cargos da própria conta podem
     * ainda faltar, e um canal sem leitura então mostra o aviso de acesso negado ao abrir.
     */
    val channelsSynced: StateFlow<Boolean> = _channelsSynced.asStateFlow()

    private val _readMarks = MutableSharedFlow<ReadMark>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Cada leitura que o servidor aceitou (`PUT /channels/{id}/read`). Ele marca as notificações do canal até a mensagem
     * e não avisa por evento; quem guarda cópia delas aplica o mesmo aqui ([markReadUpTo]).
     */
    val readMarks: SharedFlow<ReadMark> = _readMarks.asSharedFlow()

    private val _reconciled = MutableSharedFlow<WsEvent.MessageDeleted>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * As mensagens que uma leitura do histórico provou apagadas e que saíram do banco ([dropMissing]): o servidor só
     * avisa quem está conectado, então o que se apagou com o tempo real fora do ar chega aqui, como se fosse o
     * `message_delete` que se perdeu. Quem guarda cópia de uma mensagem (notificações, respostas) a tira como no evento.
     */
    val reconciledDeletions: SharedFlow<WsEvent.MessageDeleted> = _reconciled.asSharedFlow()

    val connection: StateFlow<WsState> get() = ws.state

    /**
     * Quantas vezes o tempo real conectou nesta sessão (ver [WsClient.connections]). Cada conexão nova pode ter perdido
     * eventos: as listas são relidas aqui ([onConnected]) e cada conversa com tela viva busca o próprio fim do histórico.
     */
    val connections: StateFlow<Int> get() = ws.connections

    /** Apressa a volta do tempo real quando o usuário pede para reconectar (ver [WsClient.reconnectNow]). */
    fun reconnectNow() = ws.reconnectNow()

    private val hasOlder = HashMap<String, Boolean>()
    private val _viewing = MutableStateFlow<String?>(null)

    /**
     * As leituras que o aparelho gravou e o servidor ainda não confirmou, por conversa: a da própria mensagem (o servidor só
     * avança a leitura no `PUT /channels/{id}/read`, não ao receber a mensagem) e a de um pedido que falhou. Só em memória:
     * o que se perde num reinício volta com a lista do servidor, que diz a verdade sobre o que ele sabe.
     */
    private val unconfirmedReads = MutableStateFlow<Map<String, String>>(emptyMap())

    /** O canal que está na tela agora, ou nulo. As notificações do sistema não avisam da conversa que já se lê. */
    val viewingChannel: StateFlow<String?> = _viewing.asStateFlow()
    private var lastTypingSent: Pair<String, TimeMark>? = null
    private var lastActivitySent: TimeMark? = null
    private val typingMarks = HashMap<Pair<String, String>, TimeMark>()

    fun start() {
        // O que as versões antigas e um processo morto deixaram para trás; antes do tempo real, para não podar o que ele grava.
        scope.launch { applyRetention { retention.startup() } }
        scope.launch { ws.events.collect { runCatching { handle(it) } } }
        // Pelo número da conexão, e não pelo estado: uma queda e volta enquanto a sincronização anterior ainda roda não
        // pode passar despercebida. A conexão nova cancela essa sincronização e começa a dela.
        scope.launch {
            ws.connections.collectLatest { count -> if (count > 0) onConnected() }
        }
        scope.launch {
            while (true) {
                delay(3.seconds)
                expireTyping()
            }
        }
        ws.start()
    }

    /**
     * Cada reconexão pode ter perdido eventos: recarrega as listas e as permissões. As mensagens de cada conversa aberta
     * quem busca é a tela dela, ao ver [connections] mudar, sem esperar por esta sincronização.
     *
     * Uma sincronização que falha por um motivo passageiro (rede, 429, erro do servidor) é refeita sozinha depois de
     * [SYNC_RETRY_WAITS]: é só leitura, e sem isso a lista ficaria velha até a próxima reconexão ou até um toque.
     */
    internal suspend fun onConnected() {
        notifyActivity(force = true)
        runSync()
        for (wait in SYNC_RETRY_WAITS) {
            val error = _syncError.value ?: return
            // A sessão acabou ou a conta não pode: repetir não muda a resposta.
            if (error is ApiException && (error.isUnauthorized || error.isForbidden)) return
            delay(wait)
            runSync()
        }
    }

    /** Canal que está na tela agora; mensagens dele não contam como não lidas. */
    fun setViewing(channelId: String?) {
        _viewing.value = channelId
    }

    /** [channelId] deixou de estar na tela. Só vale se ele ainda é o que está: outro, já marcado depois, fica. */
    fun clearViewing(channelId: String) {
        if (_viewing.value == channelId) _viewing.value = null
    }

    /**
     * Uma tela de [channelId] passou a existir (a do canal ou da conversa direta): ela vira a conversa mais recente da
     * conta e a que saiu das [MessageRetention.MAX_CONVERSATIONS] perde as mensagens guardadas. Enquanto houver tela
     * viva, a conversa não é podada. Cada chamada precisa do seu [conversationClosed].
     */
    fun conversationOpened(channelId: String) {
        retention.markOpen(channelId)
        scope.launch {
            applyRetention {
                retention.noteOpened(channelId)
                retention.prune()
            }
        }
    }

    /** A tela de [channelId] que [conversationOpened] contou deixou de existir: sem outra viva, a conversa pode ser podada. */
    fun conversationClosed(channelId: String) {
        retention.markClosed(channelId)
        scope.launch { applyRetention { retention.prune() } }
    }

    /**
     * Roda [block], que poda e devolve as conversas que perderam mensagens. O que se guardava de cada uma já não vale: o
     * histórico antes do que sobrou não está mais no aparelho, então [hasOlder] não pode dizer que o começo foi alcançado.
     */
    private suspend fun applyRetention(block: suspend () -> Set<String>) = quietly {
        block().forEach { hasOlder.remove(it) }
    }

    suspend fun runSync() {
        try {
            sync()
            _syncError.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _syncError.value = e
        }
    }

    /** Recarrega o dono e os cargos do servidor, os canais com as permissões, as conversas diretas e os usuários. */
    suspend fun sync() = syncMutex.withLock {
        _syncing.value = true
        try {
            permissions.refreshMeta()
            val channelList = api.channels()
            val dmList = api.dms()
            permissions.applyChannels(channelList)
            withContext(io) {
                q.transaction {
                    storeChannels(channelList)
                    if (channelList.isEmpty()) q.deleteAllChannels() else q.deleteChannelsNotIn(channelList.map { it.id })
                    dmList.forEach(::upsert)
                    if (dmList.isEmpty()) q.deleteAllDms() else q.deleteDmsNotIn(dmList.map { it.id })
                }
            }
            _channelsSynced.value = true
            syncUsers()
            _synced.value = true
        } finally {
            _syncing.value = false
        }
    }

    /**
     * Grava os usuários e guarda os cargos de cada um nas permissões. Os cargos só entram no fim, com todas as
     * páginas: `usersComplete` vale quando a última delas chegou e o próprio usuário estava nelas.
     */
    private suspend fun syncUsers() {
        val since = permissions.beginUsersSync()
        val roles = HashMap<String, Set<String>>()
        var cursor: String? = null
        var lastId: String? = null
        var complete = false
        for (i in 0 until MAX_USER_PAGES) {
            val page = api.users(cursor, lastId)
            withContext(io) { q.transaction { page.users.forEach(::upsert) } }
            page.users.forEach { user -> roles[user.id] = user.roles.mapTo(HashSet()) { it.id } }
            val last = page.users.lastOrNull()
            if (!page.hasMore) {
                complete = true
                break
            }
            if (last?.createdAt == null) break
            cursor = last.createdAt
            lastId = last.id
        }
        // Sem o próprio usuário nas páginas, "ausente = sem cargos" negaria tudo por um dado que faltou.
        permissions.applyUsers(roles, complete && myUserId in roles, since)
    }

    /**
     * Grava os canais de uma resposta de `GET /channels`. De canal que a leitura nega não se guarda a prévia da
     * última mensagem: o servidor a manda mesmo assim, e o conteúdo não é do usuário. Só dentro de [io].
     */
    private fun storeChannels(channels: List<ChannelDto>) {
        val snapshot = permissions.snapshot.value
        channels.forEach {
            val denied = snapshot.channel(myUserId, it.id, ChannelFlag.Read) == Decision.Denied
            upsert(if (denied) it.copy(lastMessage = null) else it)
        }
    }

    /**
     * Relê os canais e as entradas de permissão deles sem tocar nas conversas diretas nem nos usuários.
     * Também restaura o `parent_id` que o servidor não manda no `channel_update` de uma mudança de permissão.
     */
    private suspend fun refreshChannels() {
        val channelList = api.channels()
        permissions.applyChannels(channelList)
        withContext(io) { q.transaction { storeChannels(channelList) } }
    }

    /** Relê os canais para conferir uma mudança que pode ter chegado ao servidor. Falha como qualquer leitura; nada é reenviado. */
    suspend fun reloadChannels() = refreshChannels()

    /** Uma edição de canal por vez: a resposta de uma nunca passa por cima da outra no banco. */
    private val channelEditLock = Mutex()

    /**
     * Edita o nome e a descrição de um canal em `PUT /channels/{id}`. [topic] nulo mantém a descrição, `""` a apaga.
     * Com [ChannelEditResult.Saved] o canal local ganha o que o servidor devolveu, sem sair da categoria: o
     * `parent_id` guardado vale se a resposta não o trouxer. Nada é repetido sozinho (regra 15): um 403 pede a
     * releitura das permissões, um 404 tira o canal do aparelho e um resultado incerto relê os canais para conferir.
     */
    suspend fun updateChannel(channelId: String, name: String, topic: String?): ChannelEditResult = channelEditLock.withLock {
        var status: Int? = null
        var saved: ChannelDto? = null
        val result = runMutation {
            try {
                saved = api.updateChannel(channelId, UpdateChannelRequest(name, topic))
            } catch (e: ApiException) {
                status = e.status
                throw e
            }
        }
        val outcome = channelEditResult(result, status)
        when (outcome) {
            ChannelEditResult.Saved -> saved?.let { dto -> withContext(io) { storeEdited(channelId, dto) } }
            ChannelEditResult.Forbidden -> requestRefresh()
            ChannelEditResult.NotFound -> {
                withContext(io) { forgetChannel(channelId) }
                quietly { refreshChannels() }
            }
            // O servidor pode ter gravado: conferir é uma leitura, e o pedido não é reenviado.
            is ChannelEditResult.Failed -> if (result == MutationResult.Uncertain) quietly { refreshChannels() }
            ChannelEditResult.NameTaken -> Unit
        }
        outcome
    }

    private fun storeEdited(channelId: String, dto: ChannelDto) {
        val parent = dto.parentId ?: q.selectChannel(channelId).executeAsOneOrNull()?.parent_id
        q.updateChannelInfo(dto.name, dto.position.toLong(), dto.topic, parent, channelId)
    }

    /** Tira do aparelho o canal que não existe mais: a linha, as mensagens e a marca de trecho antigo. */
    private fun forgetChannel(channelId: String) = q.transaction {
        q.deleteChannel(channelId)
        q.deleteChannelMessages(channelId)
        meta.remove(DETACHED + channelId)
    }

    /**
     * Relê os canais como [reloadChannels] e também tira do aparelho os que o servidor já não lista, como a sincronização
     * completa faz: reler só grava o que veio e deixaria um canal excluído por outra pessoa (o evento `channel_delete` perdido)
     * na lista. É para a administração, que precisa mostrar a lista como o servidor a tem; o resto do app continua com
     * [reloadChannels], que não corre o risco de uma resposta atrasada tirar um canal que acabou de chegar por evento.
     */
    suspend fun reloadChannelsExactly() {
        val channelList = api.channels()
        permissions.applyChannels(channelList)
        withContext(io) {
            q.transaction {
                storeChannels(channelList)
                val listed = channelList.mapTo(HashSet()) { it.id }
                q.selectChannels().executeAsList().filter { it.id !in listed }.forEach { forgetChannel(it.id) }
            }
        }
    }

    /**
     * Pede a releitura das permissões depois de um 403: o que o app sabia ficou velho (um `PUT /roles` não
     * avisa ninguém). No máximo uma a cada poucos segundos; nada é reenviado (regra 15).
     */
    fun requestRefresh() {
        if (!permissions.allowForbiddenRefresh()) return
        scope.launch {
            quietly {
                permissions.refreshMeta()
                refreshChannels()
            }
        }
    }

    /** Faz [block] e, se o servidor recusar com 403, pede a releitura das permissões antes de repassar o erro. */
    private suspend fun <T> reportingForbidden(block: suspend () -> T): T = try {
        block()
    } catch (e: ApiException) {
        if (e.isForbidden) requestRefresh()
        throw e
    }

    /** Trabalho de segundo plano que pode falhar sem que ninguém precise saber; o cancelamento segue adiante. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun readDenied(channelId: String): Boolean =
        permissions.snapshot.value.channel(myUserId, channelId, ChannelFlag.Read) == Decision.Denied

    /**
     * Apaga do aparelho o que se guardou de um canal que o usuário não lê mais: as mensagens, a prévia da
     * última e a marca de trecho antigo. O rascunho (`draft:`) fica: é do usuário, e o canal volta com o acesso.
     */
    suspend fun forgetHistory(channelId: String) {
        withContext(io) {
            q.transaction {
                q.deleteChannelMessages(channelId)
                q.setChannelLastMessage(null, null, null, null, channelId)
                meta.remove(DETACHED + channelId)
            }
        }
        hasOlder.remove(channelId)
        _pinned.update { it - channelId }
    }

    /** Esquece o histórico de cada canal que passa a ter a leitura negada, não importa o que mudou as permissões. */
    private suspend fun forgetUnreadableChannels() {
        var forgotten = emptySet<String>()
        combine(channels, access) { list, snapshot ->
            list.filter { it.type != ChannelType.Category && snapshot.channel(myUserId, it.id, ChannelFlag.Read) == Decision.Denied }
                .mapTo(HashSet()) { it.id }
        }.collect { denied ->
            (denied - forgotten).forEach { quietly { forgetHistory(it) } }
            forgotten = denied
        }
    }

    // Mensagens

    fun messages(channelId: String, limit: Long): Flow<List<Message>> =
        q.selectMessages(channelId, limit).asFlow().mapToList(io).map { rows -> rows.map { it.toModel() } }

    fun hasOlder(channelId: String): Boolean = hasOlder[channelId] ?: true

    /**
     * Busca a página mais recente do canal. Se ela não encosta no que já está
     * guardado, o que é mais antigo é descartado: assim nunca fica um buraco
     * invisível no meio do histórico. Depois dela o trecho guardado volta a
     * terminar na mensagem mais nova, mesmo que antes estivesse longe do fim.
     *
     * A página também diz o que o servidor já não tem: o que está guardado dentro da faixa que ela cobre e não veio
     * nela foi apagado, e o servidor não repete o `message_delete` perdido enquanto o tempo real esteve fora do ar
     * ([dropMissing]). Com mais mensagens atrás, a faixa vai da mais antiga da página até o fim do canal; sem mais, vai
     * desde o começo, e uma resposta vazia sem mais esvazia o canal.
     */
    suspend fun refreshLatest(channelId: String) {
        var page = MessageListResponse()
        var discarded = false
        var dropped = emptyList<String>()
        reading {
            page = reportingForbidden { api.messages(channelId, limit = PAGE_SIZE) }
            val fetched = page.messages
            var arrived = emptyList<MessageDto>()
            storing(fetched.map { it.id }) {
                q.transaction {
                    arrived = newlyMine(fetched)
                    if (fetched.isNotEmpty()) {
                        val overlap = q.countMessagesIn(fetched.map { it.id }).executeAsOne()
                        val stored = q.newestMessage(channelId).executeAsOneOrNull()
                        if (stored != null && overlap == 0L && page.hasMore) {
                            q.deleteMessagesOlderThan(channelId, fetched.minOf { it.createdUs() })
                            discarded = true
                        }
                    }
                    fetched.forEach(::upsert)
                    meta.remove(DETACHED + channelId)
                    // Uma resposta com `has_more` e sem mensagens não existe: sem a mais antiga não há faixa que ela prove.
                    if (!page.hasMore || fetched.isNotEmpty()) {
                        val oldest = if (page.hasMore) fetched.minOf { it.position() } else null
                        dropped = dropMissing(channelId, from = oldest, to = null, keep = fetched.mapTo(HashSet()) { it.id })
                    }
                }
            }
            confirmArrived(arrived)
        }
        announceDropped(channelId, dropped)
        // O que valia para o trecho descartado não vale para o novo: há histórico antes desta página.
        if (discarded) hasOlder.remove(channelId)
        if (!page.hasMore && (hasOlder[channelId] != false)) {
            val stored = withContext(io) { q.selectMessages(channelId, PAGE_SIZE + 1L).executeAsList().size }
            if (stored <= page.messages.size) hasOlder[channelId] = false
        }
    }

    /**
     * Carrega a página anterior à mensagem mais antiga guardada, de até [limit] mensagens (o servidor
     * entrega no máximo 100). Devolve false quando o histórico acabou.
     */
    suspend fun loadOlder(channelId: String, limit: Int = PAGE_SIZE): Boolean {
        if (hasOlder[channelId] == false) return false
        val oldest = withContext(io) { q.oldestMessage(channelId).executeAsOneOrNull() } ?: return false
        val page = reportingForbidden { api.messages(channelId, since = oldest.created_at, lastId = oldest.id, limit = limit) }
        withContext(io) { q.transaction { page.messages.forEach(::upsert) } }
        hasOlder[channelId] = page.hasMore && page.messages.isNotEmpty()
        return hasOlder[channelId] == true
    }

    /**
     * Traz uma mensagem para o trecho guardado, para a tela poder rolar até ela.
     * [createdAtIso] é o instante dela como o servidor informou: com ele o cursor
     * `since` + `last_id` vai direto à vizinhança, sem percorrer o histórico. Uma
     * leitura traz o que veio depois dela e outra, a partir da mensagem seguinte,
     * a página que termina nela.
     *
     * Se a vizinhança encosta no trecho guardado, os dois viram um só. Senão há
     * um buraco entre eles, e o trecho guardado dá lugar à vizinhança: o canal
     * fica marcado em [detached] até [loadNewer] ou [refreshLatest] o levarem de
     * volta ao fim do histórico.
     *
     * Com [approximate], [createdAtIso] é o de uma notificação, que sai um pouco depois da mensagem: uma página
     * decrescente a partir dele (com o id da mensagem como desempate) a contém, e o instante exato dela, lido ali,
     * leva ao mesmo caminho acima. Quando a mensagem é a mais nova do canal, essa página já termina nela, e é
     * ela que vira o trecho guardado. Se a página não a traz, ela foi apagada: [Located.Missing].
     */
    suspend fun locate(channelId: String, messageId: String, createdAtIso: String, approximate: Boolean = false): Located {
        position(channelId, messageId)?.let { return Located.Found(it) }
        return reading {
            if (approximate) return@reading locateFromNotification(channelId, messageId, createdAtIso)
            val after = reportingForbidden {
                api.messages(channelId, since = createdAtIso, lastId = messageId, order = "asc", limit = AROUND_NEWER)
            }
            // Nada depois dela: seria a mais nova do canal, e a página mais recente já foi lida.
            val next = after.messages.firstOrNull() ?: return@reading Located.Missing
            val before = reportingForbidden { api.messages(channelId, since = next.createdAt, lastId = next.id, limit = PAGE_SIZE) }
            if (before.messages.none { it.id == messageId }) return@reading Located.Missing
            joinAround(channelId, messageId, before, after)
        }
    }

    private suspend fun locateFromNotification(channelId: String, messageId: String, notifiedAtIso: String): Located {
        val before = reportingForbidden { api.messages(channelId, since = notifiedAtIso, lastId = messageId, limit = PAGE_SIZE) }
        val message = before.messages.firstOrNull { it.id == messageId } ?: return Located.Missing
        val after = reportingForbidden {
            api.messages(channelId, since = message.createdAt, lastId = messageId, order = "asc", limit = AROUND_NEWER)
        }
        return joinAround(channelId, messageId, before, after)
    }

    /**
     * Grava a vizinhança de uma mensagem: [before] é a página decrescente que a contém e [after], a crescente que
     * vem depois dela. Ver [locate] para o que acontece com o trecho que já estava guardado.
     *
     * As duas páginas juntas cobrem, sem buraco, da mais antiga de [before] (se há mais atrás dela; senão, desde o
     * começo do canal) até a mais nova de [after] (se há mais adiante; senão, até o fim). Quando a vizinhança encosta no
     * trecho guardado, o que está nele dentro dessa faixa e não veio nas páginas foi apagado ([dropMissing]).
     */
    private suspend fun joinAround(channelId: String, messageId: String, before: MessageListResponse, after: MessageListResponse): Located {
        val around = before.messages + after.messages
        var dropped = emptyList<String>()
        storing(around.map { it.id }) {
            q.transaction {
                val overlaps = q.countMessagesIn(around.map { it.id }).executeAsOne() > 0
                if (!overlaps) q.deleteChannelMessages(channelId)
                around.forEach(::upsert)
                when {
                    !after.hasMore -> meta.remove(DETACHED + channelId) // a vizinhança chega à mensagem mais nova
                    !overlaps -> meta.put(DETACHED + channelId, "1")
                }
                if (overlaps) {
                    val oldest = if (before.hasMore) before.messages.minOf { it.position() } else null
                    val newest = if (after.hasMore) after.messages.maxOf { it.position() } else null
                    dropped = dropMissing(channelId, from = oldest, to = newest, keep = around.mapTo(HashSet()) { it.id })
                }
            }
            q.oldestMessage(channelId).executeAsOneOrNull()?.id
        }.let { oldest ->
            // Se a página anterior passou a ser o começo do trecho, é ela que diz se há mais para trás.
            if (oldest == before.messages.last().id) hasOlder[channelId] = before.hasMore
        }
        announceDropped(channelId, dropped)
        return position(channelId, messageId)?.let { Located.Found(it) } ?: Located.Missing
    }

    /**
     * Procura uma mensagem que está antes do trecho guardado, sem saber o instante dela: é o caso da
     * mensagem respondida, porque `reply_to` traz só o id e o servidor não lê uma mensagem avulsa.
     * Sem instante não há cursor que leve até ela, então a única saída é paginar para trás a partir
     * da mais antiga guardada, conferindo cada página. A resposta sempre aponta para uma mensagem do
     * mesmo canal e mais antiga, e o trecho guardado não tem buracos: se ela existe, está atrás dele.
     *
     * Chegar ao começo do canal sem achá-la é [Located.Missing] (foi apagada). Cada página traz
     * [ORIGINAL_PAGE_SIZE] mensagens e a procura desiste depois de [maxPages] delas com
     * [Located.NotReached]: o que foi lido continua guardado, e chamar de novo segue dali.
     */
    suspend fun locateOlder(channelId: String, messageId: String, maxPages: Int = ORIGINAL_MAX_PAGES): Located {
        require(maxPages > 0) { "maxPages precisa ser positivo: $maxPages" }
        position(channelId, messageId)?.let { return Located.Found(it) }
        repeat(maxPages) {
            val more = loadOlder(channelId, ORIGINAL_PAGE_SIZE)
            position(channelId, messageId)?.let { return Located.Found(it) }
            if (!more) return Located.Missing
        }
        return Located.NotReached
    }

    /** Quantas mensagens guardadas do canal são mais novas que esta; null se ela não está guardada nele. */
    private suspend fun position(channelId: String, messageId: String): Int? = withContext(io) {
        val row = q.selectMessage(messageId).executeAsOneOrNull()?.takeIf { it.channel_id == channelId }
        row?.let { q.countMessagesNewerThan(channelId, it.created_us, it.id).executeAsOne().toInt() }
    }

    /** Das mensagens de uma página, as minhas que o banco ainda não tinha. Só dentro de [io], antes de gravar a página. */
    private fun newlyMine(page: List<MessageDto>): List<MessageDto> =
        page.filter { it.authorId == myUserId && q.selectMessage(it.id).executeAsOneOrNull() == null }

    /** Uma mensagem minha que veio numa página é a que ficou incerta na fila de envio, se for igual a ela e tão nova quanto. */
    private fun confirmArrived(arrived: List<MessageDto>) {
        arrived.sortedBy { it.createdUs() }.forEach {
            queue.confirm(it.channelId, it.content, it.replyTo, it.attachments.size, parseInstant(it.createdAt))
        }
    }

    suspend fun isDetached(channelId: String): Boolean = withContext(io) { detachedNow(channelId) }

    /** Só dentro de [io]: lê a marca direto do banco, na mesma transação de quem pergunta. */
    private fun detachedNow(channelId: String): Boolean = meta.get(DETACHED + channelId).executeAsOneOrNull() != null

    /**
     * Com o trecho guardado longe do fim do histórico, carrega a página que vem
     * depois da mensagem mais nova dele. Devolve quantas mensagens entraram. Ao
     * alcançar o fim, o canal volta a receber as mensagens novas.
     */
    suspend fun loadNewer(channelId: String): Int {
        val newest = withContext(io) { q.newestMessage(channelId).executeAsOneOrNull()?.takeIf { detachedNow(channelId) } } ?: return 0
        val page = reportingForbidden {
            api.messages(channelId, since = newest.created_at, lastId = newest.id, order = "asc", limit = PAGE_SIZE)
        }
        var arrived = emptyList<MessageDto>()
        // Estas mensagens podem ser mais novas que a resposta de uma leitura em curso: [storing] as poupa dela.
        storing(page.messages.map { it.id }) {
            q.transaction {
                arrived = newlyMine(page.messages)
                page.messages.forEach(::upsert)
                if (!page.hasMore) meta.remove(DETACHED + channelId)
            }
        }
        confirmArrived(arrived)
        // O que foi enviado enquanto a última página vinha entra pela leitura do fim do histórico.
        if (!page.hasMore) refreshLatest(channelId)
        return page.messages.size
    }

    // Mensagens apagadas que o tempo real não avisou

    /** Guarda [readsInFlight] e [arrivedInReads], e serializa as gravações de mensagens com a conferência das leituras. */
    private val arrivalLock = Mutex()

    /** Quantas leituras que conferem o histórico ([reading]) estão em curso. */
    private var readsInFlight = 0

    /** As mensagens que entraram no banco enquanto havia uma leitura em curso: a resposta dela pode não as ter visto. */
    private val arrivedInReads = HashSet<String>()

    /**
     * Roda [block], que pede ao servidor uma página do histórico e a grava com [storing], contando as mensagens que
     * entram no banco por outro caminho enquanto isso. A resposta é de um instante: o que chegou depois dele (tempo
     * real, envio, outra leitura) não está nela, e não por ter sido apagado.
     */
    private suspend fun <T> reading(block: suspend () -> T): T {
        arrivalLock.withLock { readsInFlight++ }
        try {
            return block()
        } finally {
            // Mesmo cancelada, a leitura precisa se descontar: com a conta errada a lista de chegadas nunca mais esvazia.
            withContext(NonCancellable) { arrivalLock.withLock { if (--readsInFlight == 0) arrivedInReads.clear() } }
        }
    }

    /**
     * Roda [block] em [io] com a trava de [reading] e, havendo leitura em curso, anota [ids] como chegados. Toda gravação
     * de mensagens que podem ser mais novas que a resposta de uma leitura passa por aqui: assim o [dropMissing] dela,
     * que roda no mesmo lugar, vê a anotação de tudo o que já está no banco.
     */
    private suspend fun <T> storing(ids: Collection<String>, block: () -> T): T = arrivalLock.withLock {
        if (readsInFlight > 0) arrivedInReads.addAll(ids)
        withContext(io) { block() }
    }

    /**
     * Tira do banco as mensagens de [channelId] entre [from] e [to] (extremos incluídos; nulo é sem limite) que a
     * resposta do servidor, que cobre exatamente essa faixa, não trouxe: elas foram apagadas e o `message_delete`
     * se perdeu. Poupa [keep] (o que a resposta trouxe) e o que chegou durante a leitura ([arrivedInReads]).
     * Cada uma sai como no evento ([removeMessage]), com a prévia da última mensagem. Só dentro de [io], numa
     * transação de [storing]. Devolve os ids tirados; [announceDropped] os anuncia depois da transação.
     *
     * A faixa é o que a resposta prova, nada além: fora dela o servidor não disse nada.
     */
    private fun dropMissing(channelId: String, from: MessagePosition?, to: MessagePosition?, keep: Set<String>): List<String> {
        val inRange = q.selectMessageIdsBetween(
            channelId,
            from?.createdUs ?: Long.MIN_VALUE,
            from?.id.orEmpty(),
            to?.createdUs ?: Long.MAX_VALUE,
            to?.id.orEmpty(),
        ).executeAsList()
        val gone = inRange.filter { it !in keep && it !in arrivedInReads }
        gone.forEach { removeMessage(it, channelId) }
        return gone
    }

    /** Avisa quem guarda cópia das mensagens de [ids], como o `message_delete` que o servidor não repetiu ([reconciledDeletions]). */
    private fun announceDropped(channelId: String, ids: List<String>) {
        ids.forEach { _reconciled.tryEmit(WsEvent.MessageDeleted(it, channelId)) }
    }

    private fun MessageDto.position() = MessagePosition(createdUs(), id)

    // Fila de envio

    /** As mensagens sem anexos ficam no banco cifrado da conta e voltam à fila na próxima sessão ([Outbox.restore]). */
    private val queue = Outbox(scope, store = OutboxStore(meta, scope, io)) { message, onProgress -> deliver(message, onProgress) }

    /** Pedidos de releitura dos canais; o `debounce` junta os que chegam em rajada (um `channel_update` por permissão mudada). */
    private val channelRefreshRequests = RequestChannel<Unit>(RequestChannel.CONFLATED)

    // Depois de todos os campos: o escopo pode usá-los já na primeira instrução.
    init {
        scope.launch { refreshChannelsOnRequest() }
        scope.launch { forgetUnreadableChannels() }
        scope.launch { queue.restore() }
    }

    @OptIn(FlowPreview::class)
    private suspend fun refreshChannelsOnRequest() {
        channelRefreshRequests.receiveAsFlow().debounce(CHANNELS_REFRESH_DEBOUNCE).collect { quietly { refreshChannels() } }
    }

    /** O que o usuário mandou e o servidor ainda não confirmou, de todos os canais, na ordem do envio. */
    val outbox: StateFlow<List<PendingMessage>> get() = queue.pending

    /** Leva ao banco a fila de envio que ainda espera gravação; a sessão chama antes de fechar o banco ([Outbox.flush]). */
    suspend fun flushOutbox() = queue.flush()

    /**
     * Põe a mensagem na fila de envio do canal, que segue mesmo se a tela sair. Devolve o id local dela. [spoilers] são as
     * posições de [files] marcadas como spoiler.
     */
    fun enqueue(
        channelId: String,
        content: String,
        replyTo: String?,
        files: List<OutgoingFile>,
        embeds: List<OutgoingEmbed> = emptyList(),
        spoilers: Set<Int> = emptySet(),
    ): String = queue.enqueue(channelId, content, replyTo, files, embeds, spoilers)

    /** Manda de novo o que falhou. Uma mensagem incerta só vai com [confirmedDuplicate]: ela pode sair duplicada. */
    fun retry(localId: String, confirmedDuplicate: Boolean = false): Boolean = queue.retry(localId, confirmedDuplicate)

    /** Tira da fila; se estava saindo, cancela o envio. */
    fun withdraw(localId: String) = queue.withdraw(localId)

    private suspend fun deliver(message: PendingMessage, onProgress: (sent: Long, total: Long?) -> Unit) {
        val sent = reportingForbidden {
            api.sendMessage(message.channelId, message.content, message.replyToId, message.files, onProgress, message.embeds, message.spoilers)
        }
        retention.recentConversations()
        val away = storing(listOf(sent.id)) {
            q.transactionWithResult {
                val away = detachedNow(sent.channelId)
                if (!away && retention.keeps(sent.channelId)) upsert(sent)
                noteLastMessage(sent.channelId, sent.id, sent.createdAt, preview(sent.content, sent.attachments), sent.authorId)
                away
            }
        }
        if (away) {
            // Quem escreve lendo um trecho antigo volta para o fim da conversa, onde a mensagem entrou.
            // Se essa leitura falhar, a mensagem já foi enviada: não é uma falha de envio, e a tela
            // segue no trecho antigo, de onde o usuário pode pedir de novo as mensagens recentes.
            try {
                refreshLatest(sent.channelId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** A mensagem como está guardada, sem ir ao servidor; null se não está no banco ou é de outro canal. */
    suspend fun storedMessage(channelId: String, id: String): Message? = withContext(io) {
        q.selectMessage(id).executeAsOneOrNull()?.takeIf { it.channel_id == channelId }?.toModel()
    }

    suspend fun edit(messageId: String, content: String) {
        val edited = reportingForbidden { api.editMessage(messageId, content.trim()) }
        withContext(io) { upsert(edited) }
    }

    suspend fun delete(messageId: String) {
        reportingForbidden { api.deleteMessage(messageId) }
        withContext(io) {
            q.transaction { removeMessage(messageId, q.selectMessage(messageId).executeAsOneOrNull()?.channel_id) }
        }
    }

    suspend fun toggleReaction(message: Message, emojiId: String?, unicode: String?) {
        val request = ReactionRequest(emojiId, unicode)
        val mine = message.userReactions.any { it.emojiId == emojiId && it.unicode == unicode }
        reportingForbidden {
            if (mine) api.unreact(message.channelId, message.id, request) else api.react(message.channelId, message.id, request)
        }
        withContext(io) {
            reactionLock.withLock {
                // A linha é lida aqui, já com a trava: o evento pode ter chegado antes ou chegar depois desta resposta.
                val row = q.selectMessage(message.id).executeAsOneOrNull() ?: return@withContext
                val own = decodeList(UserReactionDto.serializer(), row.user_reactions).filterNot { it.emojiId == emojiId && it.unicode == unicode }
                val updated = if (mine) own else own + UserReactionDto(emojiId = emojiId, unicode = unicode)
                // A contagem chega só pelo evento react_update; aqui muda apenas o "eu reagi".
                q.setMessageReactions(row.reactions, encodeList(UserReactionDto.serializer(), updated), message.id)
            }
        }
    }

    /**
     * Registra a leitura de [channelId] até [messageId]. O instante da mensagem vai na marca de leitura ([readMarks]),
     * para a caixa de notificações e as notificações do sistema saberem até onde ler: o da mensagem guardada, ou
     * [knownCreatedAt] quando o aparelho não a tem.
     */
    suspend fun markRead(channelId: String, messageId: String, knownCreatedAt: String? = null, force: Boolean = false) {
        var createdAt: String? = null
        val alreadyRead = withContext(io) {
            val channel = q.selectChannel(channelId).executeAsOneOrNull()
            val dm = q.selectDm(channelId).executeAsOneOrNull()
            // Lida no aparelho não basta: a leitura que só o aparelho gravou (a própria mensagem, um pedido que falhou) ainda
            // tem de ir ao servidor, senão a próxima lista dele traz de volta a marca antiga e o canal volta a ficar não lido.
            val read = (channel?.last_read_message ?: dm?.last_read_message) == messageId && (dm?.unread_count ?: 0L) == 0L &&
                unconfirmedReads.value[channelId] != messageId
            createdAt = q.selectMessage(messageId).executeAsOneOrNull()?.created_at ?: knownCreatedAt
            q.transaction {
                q.setChannelRead(messageId, channelId)
                q.setDmRead(messageId, channelId)
            }
            read
        }
        // [force]: a conversa conta uma menção mesmo lida no aparelho; só o pedido faz o servidor marcar a notificação dela.
        if (alreadyRead && !force) return
        // Até o servidor responder, a leitura é só do aparelho: se o pedido falhar, a próxima vez tenta de novo.
        unconfirmedReads.update { it + (channelId to messageId) }
        api.markRead(channelId, messageId)
        unconfirmedReads.update { if (it[channelId] == messageId) it - channelId else it }
        _readMarks.tryEmit(ReadMark(channelId, messageId, createdAt))
    }

    /**
     * Marca o canal [channelId] como lido até a última mensagem dele sem abrir a conversa (o toque longo na lista). O
     * instante da última mensagem, que a lista de canais já tem, vai na marca de leitura: as menções e as notificações do
     * canal saem mesmo que nenhuma mensagem dele esteja guardada no aparelho. Canal sem mensagem não tem o que marcar.
     */
    suspend fun markChannelRead(channelId: String) {
        val last = withContext(io) { q.selectChannel(channelId).executeAsOneOrNull() } ?: return
        val messageId = last.last_message_id ?: return
        markRead(channelId, messageId, last.last_message_at)
    }

    /**
     * Marca como lidas as conversas [ids] desta conta, canais ou conversas diretas, até a última mensagem de cada uma, sem
     * abri-las: o "Marcar como lido" do servidor inteiro (o toque longo no ícone dele). Não há pedido que leia tudo de uma
     * vez, então vai um `PUT /channels/{id}/read` por conversa, um de cada vez, no ritmo do servidor. A primeira falha para o
     * resto e chega a quem chamou, sem repetir nada (regra 15): as que já foram marcadas ficam marcadas. Uma conversa que
     * entrou só pela menção (já lida no aparelho) também ganha o pedido: sem ele a menção da caixa nunca sairia.
     */
    suspend fun markAllRead(ids: Collection<String>) {
        for (id in ids) {
            val (messageId, at) = withContext(io) {
                q.selectChannel(id).executeAsOneOrNull()?.let { it.last_message_id to it.last_message_at }
                    ?: q.selectDm(id).executeAsOneOrNull()?.let { it.last_message_id to it.last_message_at }
            } ?: continue
            markRead(id, messageId ?: continue, at, force = true)
        }
    }

    /**
     * [markAllRead] no escopo da sessão: com um pedido por conversa ele pode levar segundos, e a tela que pediu pode sair antes
     * (a pessoa abre outra), o que cancelaria o resto. [onFailure] recebe a primeira falha, nunca o cancelamento da sessão.
     */
    fun markAllReadInBackground(ids: Collection<String>, onFailure: (Exception) -> Unit) {
        scope.launch {
            try {
                markAllRead(ids)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(e)
            }
        }
    }

    /** O aparelho já conhece [id] como canal ou conversa direta desta conta. Lê o banco (sem rede nem a lista em memória). */
    suspend fun hasConversation(id: String): Boolean = withContext(io) {
        q.selectChannel(id).executeAsOneOrNull() != null || q.selectDm(id).executeAsOneOrNull() != null
    }

    /** Onde estão as mensagens guardadas de [ids]; as que o aparelho não tem ficam de fora. */
    suspend fun storedPositions(ids: Collection<String>): Map<String, MessagePosition> {
        if (ids.isEmpty()) return emptyMap()
        return withContext(io) {
            q.selectMessagePositions(ids.toList()).executeAsList().associate { it.id to MessagePosition(it.created_us, it.id) }
        }
    }

    // Pins

    suspend fun loadPinned(channelId: String): List<Message> {
        val list = reportingForbidden { api.pinned(channelId) }
        _pinned.update { it + (channelId to list.map { m -> m.id }.toSet()) }
        return list.map { it.toModel() }
    }

    suspend fun setPinned(channelId: String, messageId: String, pinned: Boolean) {
        reportingForbidden { if (pinned) api.pin(channelId, messageId) else api.unpin(channelId, messageId) }
        applyPin(channelId, messageId, pinned)
    }

    private fun applyPin(channelId: String, messageId: String, pinned: Boolean) = _pinned.update { all ->
        val current = all[channelId] ?: return@update all
        all + (channelId to if (pinned) current + messageId else current - messageId)
    }

    // Conversas diretas

    suspend fun openDm(userId: String): String {
        val dm = api.openDm(userId)
        withContext(io) { q.transaction { upsert(dm) } }
        return dm.id
    }

    /**
     * Uma conversa direta que o aparelho não tem (uma que foi fechada, de onde uma notificação veio): lê por id e a
     * guarda, para a conversa abrir. Lança o que o servidor responder: 403 `dm-blocked` com bloqueio, 404 sem ela.
     */
    suspend fun adoptDm(dmId: String) {
        val dm = api.dm(dmId)
        withContext(io) { q.transaction { upsert(dm) } }
    }

    suspend fun closeDm(dmId: String) {
        api.closeDm(dmId)
        withContext(io) { q.deleteDm(dmId) }
    }

    // Digitação e presença

    /** Avisa que o usuário está digitando; limitado a um aviso a cada poucos segundos por canal. */
    suspend fun notifyTyping(channelId: String) {
        val last = lastTypingSent
        if (last != null && last.first == channelId && last.second.elapsedNow() < TYPING_THROTTLE) return
        lastTypingSent = channelId to TimeSource.Monotonic.markNow()
        ws.send(WsCommand.Typing(channelId))
    }

    /**
     * O avatar de [userId] acabou de ser trocado por esta conta (resposta 200 do PUT): sobe a versão sem esperar o
     * `avatar_update`, que chega em seguida e sobe de novo, e a interface busca de novo. [store] guarda a imagem nova
     * com o nome da versão que vem, antes de a interface a ver, para o avatar não piscar nem pedir o que já se tem.
     * Se o evento chegou antes, o nome pode não ser o da versão final: a interface então busca no servidor, que está certo.
     * Sem efeito se o app ainda não conhece o usuário.
     */
    suspend fun avatarReplaced(userId: String, store: suspend (version: Long) -> Unit) {
        val next = withContext(io) { q.selectUser(userId).executeAsOneOrNull()?.avatar_version }?.plus(1) ?: return
        try {
            store(next)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sem a imagem no cache a interface a busca no servidor, que já a tem.
        }
        withContext(io) { q.bumpAvatar(userId) }
    }

    /** Atividade real do usuário (toque, digitação); alimenta o "ausente" automático do servidor. */
    suspend fun notifyActivity(force: Boolean = false) {
        val last = lastActivitySent
        if (!force && last != null && last.elapsedNow() < ACTIVITY_THROTTLE) return
        lastActivitySent = TimeSource.Monotonic.markNow()
        ws.send(WsCommand.PresenceActivity)
    }

    private fun expireTyping() {
        val expired = typingMarks.filterValues { it.elapsedNow() > TYPING_TTL }.keys
        if (expired.isEmpty()) return
        expired.forEach { typingMarks.remove(it) }
        publishTyping()
    }

    private fun publishTyping() {
        _typing.value = typingMarks.keys.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    /**
     * O servidor respondeu 410 a um pedido do anexo: a moderação o bloqueou (o `message_delete` costuma vir junto, mas
     * não há ordem entre os dois). Grava `blocked` no anexo guardado, sem pedir nada ao servidor, para a tela trocá-lo
     * pelo aviso. Mensagem ou anexo desconhecido, ou já bloqueado, não muda nada.
     */
    suspend fun markBlocked(messageId: String, attachmentId: String) =
        withContext(io) { setAttachmentStatus(messageId, attachmentId, BLOCKED) }

    /** Troca o `moderation_status` do anexo da mensagem guardada; só grava se algo mudou. */
    private fun setAttachmentStatus(messageId: String, attachmentId: String, status: String) = q.transaction {
        val row = q.selectMessage(messageId).executeAsOneOrNull() ?: return@transaction
        val attachments = decodeList(AttachmentDto.serializer(), row.attachments)
        if (attachments.none { it.id == attachmentId && it.moderationStatus != status }) return@transaction
        val updated = attachments.map { if (it.id == attachmentId) it.copy(moderationStatus = status) else it }
        q.setMessageAttachments(encodeList(AttachmentDto.serializer(), updated), messageId)
    }

    // Eventos do WebSocket

    internal suspend fun handle(event: WsEvent) {
        when (event) {
            is WsEvent.MessageCreated -> {
                retention.recentConversations() // carrega as recentes; abaixo a conversa é conferida já dentro da transação
                var trimmed = false
                val fresh = storing(listOf(event.id)) {
                    val fresh = q.transactionWithResult {
                        // Num trecho antigo a mensagem nova não entra: ficaria um buraco entre ela e o que está guardado.
                        // Conversa fora das mais recentes e sem tela não guarda mensagem (a prévia e o não lido seguem abaixo).
                        val insert = retention.keeps(event.channelId) && !detachedNow(event.channelId)
                        val fresh = insert && q.selectMessage(event.id).executeAsOneOrNull() == null
                        if (insert) {
                            q.insertMessageIfAbsent(
                                id = event.id,
                                channel_id = event.channelId,
                                author_id = event.authorId,
                                content = event.content,
                                created_at = event.createdAt,
                                created_us = microsOf(event.createdAt),
                                reply_to = event.replyTo,
                                webhook_id = event.webhookId,
                                external_author = event.externalAuthor?.let { PapoJson.encodeToString(ExternalAuthorDto.serializer(), it) },
                                attachments = encodeList(AttachmentDto.serializer(), event.attachments),
                            )
                            trimmed = retention.trimIfClosed(event.channelId)
                        }
                        noteLastMessage(event.channelId, event.id, event.createdAt, preview(event.content, event.attachments), event.authorId)
                        fresh
                    }
                    event.authorId?.let { typingMarks.remove(event.channelId to it) }
                    publishTyping()
                    fresh
                }
                if (trimmed) hasOlder.remove(event.channelId)
                // Mensagem minha que chegou antes da resposta do POST: sai da fila de envio, senão apareceria duas vezes.
                // Se ela já estava guardada (a resposta chegou antes), a entrada não existe mais, e uma igual que
                // ainda esteja saindo é outra mensagem: não se mexe nela.
                if (fresh && event.authorId == myUserId) queue.confirm(event.channelId, event.content, event.replyTo, event.attachments.size)
            }
            is WsEvent.MessageEdited -> withContext(io) { q.editMessage(event.content, event.editedAt, event.id) }
            is WsEvent.MessageDeleted -> withContext(io) { removeMessage(event.id, event.channelId) }
            is WsEvent.ReactionUpdated -> withContext(io) {
                reactionLock.withLock {
                    val row = q.selectMessage(event.messageId).executeAsOneOrNull() ?: return@withContext
                    val others = decodeList(ReactionSummaryDto.serializer(), row.reactions)
                        .filterNot { it.emojiId == event.emojiId && it.unicode == event.unicode }
                    val updated = if (event.count > 0) others + ReactionSummaryDto(event.emojiId, event.unicode, event.count) else others
                    var own = row.user_reactions
                    if (event.count == 0) {
                        own = encodeList(
                            UserReactionDto.serializer(),
                            decodeList(UserReactionDto.serializer(), own).filterNot { it.emojiId == event.emojiId && it.unicode == event.unicode },
                        )
                    }
                    q.setMessageReactions(encodeList(ReactionSummaryDto.serializer(), updated), own, event.messageId)
                }
            }
            is WsEvent.EmbedsUpdated -> withContext(io) {
                q.setMessageEmbeds(encodeList(EmbedDto.serializer(), event.embeds), event.messageId)
            }
            is WsEvent.AttachmentModeration -> withContext(io) { setAttachmentStatus(event.messageId, event.attachmentId, event.status) }
            is WsEvent.MessagePinned -> {
                val channelId = withContext(io) { q.selectMessage(event.messageId).executeAsOneOrNull()?.channel_id }
                if (channelId != null) {
                    applyPin(channelId, event.messageId, event.isPinned)
                } else if (!event.isPinned) {
                    _pinned.update { all -> all.mapValues { it.value - event.messageId } }
                }
            }
            is WsEvent.ChannelCreated -> {
                withContext(io) {
                    q.insertChannelIfAbsent(event.channelId, event.name, event.channelType, event.position.toLong(), event.topic, event.parentId)
                }
                // O evento não traz as permissões do canal novo; a leitura delas vem logo depois.
                channelRefreshRequests.trySend(Unit)
            }
            is WsEvent.ChannelUpdated -> {
                withContext(io) {
                    q.updateChannelInfo(event.name, event.position.toLong(), event.topic, event.parentId, event.channelId)
                }
                // Mudar a permissão de um cargo no canal também chega aqui, sem as permissões e sem `parent_id`
                // (o canal sairia da categoria): a releitura traz as entradas e devolve a categoria.
                channelRefreshRequests.trySend(Unit)
            }
            is WsEvent.ChannelDeleted -> withContext(io) { forgetChannel(event.channelId) }
            is WsEvent.Typing -> {
                if (event.userId.isEmpty() || event.userId == myUserId) return
                val key = event.channelId to event.userId
                if (event.isTyping) typingMarks[key] = TimeSource.Monotonic.markNow() else typingMarks.remove(key)
                publishTyping()
            }
            is WsEvent.AvatarUpdated -> withContext(io) { q.bumpAvatar(event.userId) }
            is WsEvent.UserJoined -> launchUsersSync()
            is WsEvent.RoleAdded -> {
                permissions.roleAdded(event.userId, event.roleId)
                launchUsersSync()
            }
            is WsEvent.RoleRemoved -> {
                permissions.roleRemoved(event.userId, event.roleId)
                launchUsersSync()
            }
            is WsEvent.DmUpdated -> withContext(io) { q.transaction { upsert(event.dm) } }
            is WsEvent.PresenceUpdated -> {
                _presence.update { it + (event.userId to Presence(event.status, event.statusMessage)) }
                withContext(io) { q.updatePresenceFields(event.statusMessage, event.typing, event.nickname, event.userId) }
            }
            is WsEvent.PresenceSync -> {
                _presence.value = event.members.associate { it.userId to Presence(it.status, it.statusMessage) }
                val voice = HashMap<String, MutableSet<String>>()
                event.members.forEach { member -> member.voiceChannels.forEach { voice.getOrPut(it) { mutableSetOf() }.add(member.userId) } }
                _voiceMembers.value = voice
            }
            is WsEvent.VoiceStateUpdated -> _voiceMembers.update { all ->
                all + (event.channelId to (all[event.channelId].orEmpty() + event.userId))
            }
            is WsEvent.VoiceLeft -> _voiceMembers.update { all ->
                all + (event.channelId to (all[event.channelId].orEmpty() - event.userId))
            }
            is WsEvent.VoiceJoined -> _voiceMembers.update { all ->
                all + (event.channelId to (event.members.map { it.userId }.toSet() + myUserId))
            }
            else -> Unit
        }
    }

    private fun launchUsersSync() {
        scope.launch { quietly { syncUsers() } }
    }

    /**
     * Relê os usuários e os cargos de cada um (`GET /users`) e espera terminar. É o que mostra um banimento, que não tem
     * evento de WebSocket. Uma falha de leitura não é erro: a lista fica como estava. O cancelamento segue adiante.
     */
    suspend fun reloadUsers() = quietly { syncUsers() }

    // Gravação

    private fun noteLastMessage(channelId: String, messageId: String, createdAt: String, text: String, authorId: String?) {
        val author = authorId?.let { q.selectUser(it).executeAsOneOrNull()?.username }
        q.setChannelLastMessage(messageId, createdAt, text, author, channelId)
        val mine = authorId == myUserId
        val unseen = if (mine || _viewing.value == channelId) 0L else 1L
        q.setDmLastMessage(messageId, createdAt, text, author, unseen, channelId)
        if (mine) {
            q.setChannelRead(messageId, channelId)
            q.setDmRead(messageId, channelId)
            // O servidor não sabe: quem estiver vendo a conversa ainda manda a leitura (ver [markRead]).
            unconfirmedReads.update { it + (channelId to messageId) }
        }
    }

    /**
     * Apaga a mensagem do banco. Se ela era a última do canal ou da conversa direta, a prévia passa a ser a
     * mais nova que sobrou, senão o canal ficaria apontando para uma mensagem que não existe e pareceria não lido.
     * Ela também deixa de contar entre as fixadas (o servidor apaga a fixação junto). Só dentro de [io].
     */
    private fun removeMessage(messageId: String, channelId: String?) = q.transaction {
        q.deleteMessage(messageId)
        _pinned.update { all -> if (all.values.none { messageId in it }) all else all.mapValues { it.value - messageId } }
        if (channelId != null) refreshLastMessage(channelId, messageId)
    }

    private fun refreshLastMessage(channelId: String, deletedId: String) {
        val channel = q.selectChannel(channelId).executeAsOneOrNull()?.takeIf { it.last_message_id == deletedId }
        val dm = q.selectDm(channelId).executeAsOneOrNull()?.takeIf { it.last_message_id == deletedId }
        if (channel == null && dm == null) return
        // Longe do fim do histórico a mais nova guardada é antiga demais para valer como última: a prévia fica vazia
        // até a próxima leitura da lista de canais.
        val next = if (detachedNow(channelId)) null else q.newestMessage(channelId).executeAsOneOrNull()
        val text = next?.let { preview(it.content, decodeList(AttachmentDto.serializer(), it.attachments)) }
        val author = next?.author_id?.let { q.selectUser(it).executeAsOneOrNull()?.username }
        if (channel != null) {
            q.setChannelLastMessage(next?.id, next?.created_at, text, author, channelId)
            // O ponto de leitura só anda se estava na apagada: o que não foi lido continua não lido.
            if (channel.last_read_message == deletedId) q.setChannelRead(next?.id, channelId)
        }
        if (dm != null) {
            q.setDmLastMessage(next?.id, next?.created_at, text, author, 0L, channelId)
            if (dm.last_read_message == deletedId) q.setDmRead(next?.id, channelId) else if (dm.unread_count > 0) q.dropDmUnread(channelId)
        }
    }

    private fun upsert(user: UserSummaryDto) = q.upsertUser(
        id = user.id,
        username = user.username,
        nickname = user.nickname,
        status = user.status,
        status_message = user.statusMessage,
        typing_phrase = user.typing,
        banned = user.banned,
        role_color = user.roles.firstNotNullOfOrNull { it.color },
    )

    private fun upsert(channel: ChannelDto) = q.upsertChannel(
        id = channel.id,
        name = channel.name,
        type = channel.type,
        position = channel.position.toLong(),
        topic = channel.topic,
        parent_id = channel.parentId,
        last_message_id = channel.lastMessage?.id,
        last_message_at = channel.lastMessage?.createdAt,
        last_message_text = channel.lastMessage?.content,
        last_message_author = channel.lastMessage?.authorUsername,
        last_read_message = channel.lastReadMessage,
        notification_settings = channel.notificationSettings,
    )

    private fun upsert(dm: DirectConversationDto) {
        upsert(dm.user)
        q.upsertDm(
            id = dm.id,
            user_id = dm.user.id,
            created_at = dm.createdAt,
            last_message_id = dm.lastMessage?.id,
            last_message_at = dm.lastMessage?.createdAt,
            last_message_text = dm.lastMessage?.content,
            last_message_author = dm.lastMessage?.authorUsername,
            last_read_message = dm.lastReadMessage,
            unread_count = dm.unreadCount.toLong(),
        )
    }

    private fun upsert(message: MessageDto) = q.upsertMessage(
        id = message.id,
        channel_id = message.channelId,
        author_id = message.authorId,
        content = message.content,
        created_at = message.createdAt,
        created_us = message.createdUs(),
        edited_at = message.editedAt,
        reply_to = message.replyTo,
        webhook_id = message.webhookId,
        external_author = message.externalAuthor?.let { PapoJson.encodeToString(ExternalAuthorDto.serializer(), it) },
        attachments = encodeList(AttachmentDto.serializer(), message.attachments),
        embeds = encodeList(EmbedDto.serializer(), message.embeds),
        reactions = encodeList(ReactionSummaryDto.serializer(), message.reactions),
        user_reactions = encodeList(UserReactionDto.serializer(), message.userReactions),
    )

    private fun MessageDto.createdUs() = microsOf(createdAt)

    private fun MessageDto.toModel() = Message(
        id = id,
        channelId = channelId,
        authorId = authorId,
        content = content.orEmpty(),
        createdAt = parseInstant(createdAt),
        createdAtIso = createdAt,
        edited = editedAt != null,
        replyTo = replyTo,
        webhookId = webhookId,
        externalAuthor = externalAuthor,
        attachments = attachments,
        embeds = embeds,
        reactions = reactions,
        userReactions = userReactions,
    )

    private fun MessageRow.toModel() = Message(
        id = id,
        channelId = channel_id,
        authorId = author_id,
        content = content.orEmpty(),
        createdAt = parseInstant(created_at),
        createdAtIso = created_at,
        edited = edited_at != null,
        replyTo = reply_to,
        webhookId = webhook_id,
        externalAuthor = external_author?.let { runCatching { PapoJson.decodeFromString(ExternalAuthorDto.serializer(), it) }.getOrNull() },
        attachments = decodeList(AttachmentDto.serializer(), attachments),
        embeds = decodeList(EmbedDto.serializer(), embeds),
        reactions = decodeList(ReactionSummaryDto.serializer(), reactions),
        userReactions = decodeList(UserReactionDto.serializer(), user_reactions),
    )

    private fun ChannelRow.toModel() = Channel(
        id = id,
        name = name,
        type = ChannelType.from(type),
        position = position.toInt(),
        topic = topic,
        parentId = parent_id,
        lastMessageId = last_message_id,
        lastMessageAt = last_message_at,
        lastMessageText = last_message_text,
        lastMessageAuthor = last_message_author,
        lastReadMessage = last_read_message,
        notification = notification_settings,
    )

    private fun DmRow.toModel() = Dm(
        id = id,
        userId = user_id,
        lastMessageId = last_message_id,
        lastMessageText = last_message_text,
        lastMessageAt = last_message_at,
        unreadCount = unread_count.toInt(),
    )

    private fun UserRow.toModel() = User(
        id = id,
        username = username,
        nickname = nickname,
        statusMessage = status_message,
        typingPhrase = typing_phrase,
        banned = banned,
        roleColor = role_color,
        avatarVersion = avatar_version,
    )

    private companion object {
        const val PAGE_SIZE = 40
        // Ao abrir uma mensagem antiga: o máximo que o servidor entrega do que veio depois dela.
        // Quanto mais longe essa página chega, maior a chance de encostar no trecho já guardado.
        const val AROUND_NEWER = 100
        // Procura da mensagem respondida: páginas do tamanho máximo do servidor, e quantas ler antes de desistir.
        const val ORIGINAL_PAGE_SIZE = 100
        const val ORIGINAL_MAX_PAGES = 5
        const val DETACHED = MessageRetention.DETACHED_KEY
        const val BLOCKED = "blocked"
        const val MAX_USER_PAGES = 50

        /** As esperas antes de refazer a sincronização que falhou logo depois de conectar. */
        internal val SYNC_RETRY_WAITS = listOf(5.seconds, 20.seconds)

        // Mudar permissões de canal manda um channel_update por cargo; uma releitura basta para a rajada.
        val CHANNELS_REFRESH_DEBOUNCE = 1.seconds
        // O servidor nunca avisa que alguém parou de digitar: o indicador expira aqui.
        val TYPING_THROTTLE = 2.seconds
        val TYPING_TTL = 6.seconds
        val ACTIVITY_THROTTLE = 15.seconds

        fun preview(content: String?, attachments: List<AttachmentDto>): String =
            content?.takeIf { it.isNotBlank() } ?: if (attachments.isNotEmpty()) "📎 ${attachments.first().previewName()}" else ""

        fun microsOf(iso: String): Long {
            val instant = parseInstant(iso) ?: return 0
            return instant.epochSeconds * 1_000_000 + instant.nanosecondsOfSecond / 1_000
        }

        fun <T> encodeList(serializer: kotlinx.serialization.KSerializer<T>, list: List<T>): String =
            PapoJson.encodeToString(ListSerializer(serializer), list)

        fun <T> decodeList(serializer: kotlinx.serialization.KSerializer<T>, text: String): List<T> =
            runCatching { PapoJson.decodeFromString(ListSerializer(serializer), text) }.getOrDefault(emptyList())
    }
}

