package chat.papo.mobile.account

import chat.papo.mobile.chat.ExternalAvatarClient
import chat.papo.mobile.chat.MentionTotal
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.IndexedAccountInput
import chat.papo.mobile.chat.NotificationAccounts
import chat.papo.mobile.chat.SystemNotifications
import chat.papo.mobile.chat.totalOf
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.DiagnosticLog
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AuthApi
import chat.papo.mobile.data.api.AuthCookieStore
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.ServerRequestPacer
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.media.VideoPosterExtractor
import chat.papo.mobile.push.PushTokens
import chat.papo.mobile.push.accountForPush
import chat.papo.mobile.security.AppPrefs
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** Resultado de consultar um endereço antes de entrar nele. */
class ServerProbe(val url: ServerUrl, val info: ServerDto)

class InvalidServerUrl(val problem: ServerUrl.Problem) : Exception("Endereço de servidor inválido")

sealed interface AddAccountResult {
    val account: Account

    /** Conta nova gravada. */
    class Added(override val account: Account) : AddAccountResult

    /** O par (servidor, usuário) já existia; a sessão dele foi renovada. */
    class Updated(override val account: Account) : AddAccountResult
}

/**
 * Contas do app e a sessão de cada uma. Cada conta tem cliente HTTP, cookie e
 * dados próprios; o mesmo servidor pode ter várias contas.
 */
class AccountManager(
    private val store: AccountStore,
    private val engine: HttpClientEngine,
    private val prefs: AppPrefs,
    private val dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
    private val openResources: (accountId: String) -> AccountResources,
    private val deleteLocalData: (accountId: String) -> Unit,
    private val posterExtractor: VideoPosterExtractor? = null,
    /** As notificações do sistema; nulo onde a plataforma ainda não as tem. */
    private val notifications: SystemNotifications? = null,
    /** O token de push do aparelho; nulo onde a plataforma ainda não tem push, e então nenhuma conta o registra. */
    private val pushTokens: PushTokens? = null,
    /**
     * Verdadeiro enquanto a opção "Notificações em segundo plano" está ligada: as contas tiram o aparelho do servidor e não
     * registram o push, para cada mensagem avisar uma vez só. Cada mudança chega a todas as contas, uma tentativa por conta.
     */
    private val pushSuspended: StateFlow<Boolean> = MutableStateFlow(false),
    /** Diagnóstico do tempo real e da renovação da sessão; nulo onde a plataforma não tem um. */
    private val realtimeLog: DiagnosticLog? = null,
    /**
     * O índice das contas que um push sem sessão lê (ver [chat.papo.mobile.chat.NotificationAccountIndex]): recebe a lista de
     * contas depois de [load] e a cada mudança, e esquece a que sai. Nulo onde a plataforma não tem.
     */
    private val index: NotificationAccounts? = null,
    /** O cliente das imagens de avatar de CDNs fora do servidor, um só do app (o dono o fecha); nulo nos testes, e então essas imagens não são buscadas. */
    private val externalAvatarClient: ExternalAvatarClient? = null,
) {
    private var foreground = true

    /**
     * O ritmo dos pedidos a cada servidor. O limite do servidor é por endereço, então as contas do mesmo servidor (e o
     * login em andamento nele) dividem um só; ele não guarda nada das contas, só conta os pedidos (regra 4).
     */
    private val pacers = MutableStateFlow<Map<ServerUrl, ServerRequestPacer>>(emptyMap())

    private fun pacerOf(server: ServerUrl): ServerRequestPacer =
        pacers.updateAndGet { known -> if (server in known) known else known + (server to ServerRequestPacer()) }.getValue(server)

    private val mutex = Mutex()
    private val sessions = MutableStateFlow<Map<String, AccountSession>>(emptyMap())

    val accounts: StateFlow<List<Account>> = store.observe().stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val pendingLabels = MutableStateFlow<Map<String, String>>(emptyMap())
    private val pendingColors = MutableStateFlow<Map<String, Int?>>(emptyMap())
    private val pendingOrder = MutableStateFlow<List<String>?>(null)
    private val appearanceWake = Channel<Unit>(Channel.CONFLATED)
    private val appearanceWriter = Mutex()

    init {
        scope.launch { for (wake in appearanceWake) writePendingAppearance() }
        // As sessões que nascem depois já levam o valor de agora; esta mudança alcança as que já existem (a chamada repetida não faz nada).
        scope.launch {
            pushSuspended.collect { suspended ->
                sessions.value.values.forEach { if (suspended) it.push?.suspendRegistration() else it.push?.resumeRegistration() }
            }
        }
    }

    private val _activeId = MutableStateFlow(prefs.getString(PREF_ACTIVE))
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    /** As sessões das contas gravadas já foram criadas. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    fun session(accountId: String): AccountSession? = sessions.value[accountId]

    val sessionMap: StateFlow<Map<String, AccountSession>> = sessions.asStateFlow()

    /**
     * As menções não lidas de todas as contas com sessão, para o selo do ícone do app. Cada conta entra com o próprio
     * número, calculado só com a caixa, as conversas e as configurações dela (regra 4): nada de uma conta passa a outra.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val mentionTotal: StateFlow<MentionTotal> = sessions
        .flatMapLatest { map ->
            if (map.isEmpty()) flowOf(MentionTotal()) else combine(map.values.map { it.mentions.mentions }) { totalOf(it.asList()) }
        }
        .stateIn(scope, SharingStarted.Eagerly, MentionTotal())

    suspend fun load() = mutex.withLock {
        val stored = store.all()
        // Conta de que a pessoa saiu não tem sessão: nada dela fica no aparelho até entrar de novo.
        sessions.value = stored.filterNot { it.first.signedOut }.associate { (account, cookie) -> account.id to createSession(account, cookie) }
        // A saída marca a linha antes de apagar os dados: se o processo morreu no meio, o que sobrou sai agora.
        stored.filter { it.first.signedOut }.forEach { (account, _) -> forgetLocalData(account.id) }
        if (stored.none { it.first.id == _activeId.value }) select(stored.firstOrNull()?.first?.id)
        _loaded.value = true
        syncIndex()
    }

    private var indexing = false

    /**
     * Leva ao índice das notificações as contas do registro (as de que a pessoa não saiu), agora e a cada mudança, sem pedido
     * novo: o endereço do servidor, o id e o `@usuário` e o ícone que o registro já tem. Uma vez por gerenciador.
     */
    private fun syncIndex() {
        val index = index ?: return
        if (indexing) return
        indexing = true
        scope.launch {
            store.observe().collect { all ->
                val inputs = all.filterNot { it.signedOut }.map { IndexedAccountInput(it.id, it.server.value, it.userId, it.username, it.serverIcon) }
                try {
                    index.sync(inputs)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // O índice é um extra e a plataforma pode falhar; nada disto vai para o registro (regra 5).
                }
            }
        }
    }

    fun select(accountId: String?) {
        prefs.putString(PREF_ACTIVE, accountId)
        _activeId.value = accountId
    }

    /** Normaliza o endereço e consulta o servidor (endpoints públicos). */
    suspend fun probe(input: String): ServerProbe {
        val url = when (val parsed = ServerUrl.parse(input)) {
            is ServerUrl.Parsed.Ok -> parsed.url
            is ServerUrl.Parsed.Invalid -> throw InvalidServerUrl(parsed.problem)
        }
        val client = PapoClient(engine, url, MemoryCookieStore(), pacer = pacerOf(url))
        try {
            return ServerProbe(url, AuthApi(client).server())
        } finally {
            client.close()
        }
    }

    /** Começa o login em um servidor já consultado. */
    fun begin(probe: ServerProbe): PendingAccount = PendingAccount(probe)

    /**
     * Guarda o rótulo e volta na hora; um único escritor, que vive no escopo do gerenciador e não no da tela,
     * grava o valor mais novo de cada conta. Assim sair da tela logo depois de digitar não perde o fim do
     * texto, e duas gravações nunca terminam fora de ordem.
     */
    fun setLabel(accountId: String, label: String) {
        pendingLabels.update { it + (accountId to label) }
        appearanceWake.trySend(Unit)
    }

    /** Guarda só a cor, pelo mesmo escritor: o rótulo, digitado e ainda não gravado ou não, não é tocado. */
    fun setColor(accountId: String, color: Int?) {
        pendingColors.update { it + (accountId to color) }
        appearanceWake.trySend(Unit)
    }

    /** Grava já o que ainda espera o escritor (antes de fechar o registro). */
    suspend fun flushAppearance() = writePendingAppearance()

    /**
     * Grava já a fila de envio de cada conta (antes de [close], que fecha os bancos): o que o usuário mandou instantes antes
     * do bloqueio ainda pode esperar a gravação, que o fechamento cancelaria. Uma conta que falha não impede as outras.
     */
    suspend fun flushOutboxes() = withContext(NonCancellable) {
        sessions.value.values.forEach { session ->
            try {
                session.chat.flushOutbox()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem isto a mensagem volta só se já estava gravada; o fechamento da sessão não pode parar por isso.
            }
        }
    }

    private suspend fun writePendingAppearance() = appearanceWriter.withLock {
        val labels = pendingLabels.getAndUpdate { emptyMap() }
        val colors = pendingColors.getAndUpdate { emptyMap() }
        val order = pendingOrder.getAndUpdate { null }
        // Uma gravação começada termina mesmo que o escopo seja cancelado: o que foi digitado não se perde.
        withContext(NonCancellable) {
            labels.forEach { (id, label) -> store.setLabel(id, label) }
            colors.forEach { (id, color) -> store.setColor(id, color) }
            order?.let { store.reorder(it) }
        }
    }

    /**
     * Lê `GET /server` (público, fora das rotas de autenticação), grava nome e ícone no registro e devolve o que o servidor
     * contou. Sem sessão da conta, devolve null.
     */
    suspend fun refreshServer(accountId: String): ServerDto? {
        val session = session(accountId) ?: return null
        val server = session.auth.server()
        applyServer(accountId, server)
        return server
    }

    /**
     * Grava no registro o nome e o ícone de [server], já lido do servidor da conta [accountId] (o `GET /server` ou a resposta de
     * `PATCH /server`): é o que o resto do app mostra do servidor, e o servidor não anuncia mudança dele pelo tempo real.
     */
    suspend fun applyServer(accountId: String, server: ServerDto) {
        val session = session(accountId) ?: return
        store.setServer(accountId, server.name.ifBlank { session.client.server.host }, server.iconBytes())
    }

    /**
     * A conta que abre o toque numa notificação de push do canal ou da conversa [conversationId] (ver [accountForPush]):
     * só as contas deste aparelho que já conhecem a conversa, pelo banco delas. Nulo se nenhuma a conhece.
     */
    suspend fun pushTargetAccount(conversationId: String): String? = accountForPush(conversationHolders(conversationId), activeId.value)

    /**
     * Os ids das contas deste aparelho que já conhecem a conversa [conversationId], na ordem das contas, pelo banco delas. O
     * mesmo id em servidores diferentes é outra conversa (regra 4), mas um push não diz de que servidor veio: quem age sobre
     * ele só o faz se for uma conta só.
     */
    suspend fun conversationHolders(conversationId: String): List<String> = accounts.value.map { it.id }.filter { id ->
        val chat = sessions.value[id]?.chat ?: return@filter false
        try {
            chat.hasConversation(conversationId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false // banco de uma conta que não abriu: ela só fica de fora
        }
    }

    /**
     * A sessão de [accountId] acabou do lado do servidor (a troca de senha encerra todas, inclusive esta): desliga o
     * tempo real e marca a conta como expirada, para a tela principal levar ao "Entrar de novo". Não chama
     * `POST /auth/logout` (a sessão já não vale) nem sobe o alerta de violação, que é de outro caso. Os dados da conta
     * ficam no aparelho.
     */
    suspend fun endSession(accountId: String) {
        val session = sessions.value[accountId] ?: return
        session.pause()
        session.client.cookies.set(null)
    }

    /** Sai da conta no servidor (melhor esforço), apaga tudo o que é dela no aparelho e tira o servidor da lista ("Apagar"). */
    suspend fun remove(accountId: String) = mutex.withLock {
        pendingLabels.update { it - accountId }
        pendingColors.update { it - accountId }
        leave(accountId) { store.delete(accountId) }
        if (_activeId.value == accountId) select(store.all().firstOrNull()?.first?.id)
    }

    /**
     * Sai da conta no servidor (melhor esforço) e apaga o que é dela no aparelho (mensagens, mídia, notificações e o cache
     * delas), como [remove], mas o servidor continua na lista ("Sair"): a linha do registro fica, sem o cookie e marcada como
     * [Account.signedOut], com o rótulo e a cor, para a pessoa entrar de novo por ela. Uma conta de que já saiu não muda.
     */
    suspend fun signOut(accountId: String) = mutex.withLock {
        val account = store.get(accountId) ?: return@withLock
        if (account.signedOut) return@withLock
        leave(accountId) { store.setSignedOut(accountId) }
    }

    /** Remove a conta sem prender quem chamou (a tela já saiu). */
    fun removeInBackground(accountId: String) {
        scope.launch { runCatching { remove(accountId) } }
    }

    /** Sai da conta sem prender quem chamou; ela fica na lista. */
    fun signOutInBackground(accountId: String) {
        scope.launch { runCatching { signOut(accountId) } }
    }

    /**
     * O que [remove] e [signOut] têm em comum: tira o aparelho do push e sai no servidor, fecha a sessão e apaga o que a conta
     * guardou no aparelho. [record] muda o registro (apaga a linha ou a marca como saída) antes de os dados locais saírem.
     * Quem chama segura [mutex].
     */
    private suspend fun leave(accountId: String, record: suspend () -> Unit) {
        _securityAlerts.update { it - accountId }
        val session = sessions.value[accountId]
        if (session != null) {
            // Antes de sair: sem o cookie o servidor não reconheceria quem pede para tirar o aparelho.
            session.push?.unregister()
            runCatching { session.auth.logout() }
            // Daqui em diante uma renovação que ainda estava no ar não grava o cookie dela no registro.
            (session.client.cookies as? StoredCookie)?.retire()
            session.close()
            sessions.value = sessions.value - accountId
            // O servidor guarda o token por servidor inteiro: o que tirei pode ter sido o registro de outra conta daqui.
            sessions.value.values.filter { it.client.server == session.client.server }.forEach { it.push?.registerAgain() }
        }
        // Com ou sem sessão: as notificações e os canais do sistema são desta conta e não podem sobrar (regra 4).
        notifications?.notifier?.removeAccount(accountId)
        withContext(NonCancellable) {
            record()
            forgetLocalData(accountId)
        }
    }

    /** Apaga o que a conta [accountId] guardou no aparelho: o banco, a mídia e a linha dela no índice das notificações. */
    private suspend fun forgetLocalData(accountId: String) {
        withContext(dispatchers.io) { deleteLocalData(accountId) }
        // O índice das notificações também guarda esta conta; uma falha dele não impede o resto da saída.
        try {
            index?.forgetAccount(accountId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // o índice já se apaga sozinho se não abre
        }
    }

    /**
     * Muda a ordem dos servidores na lista para a de [ids] (o arrastar no trilho). Volta na hora; o mesmo escritor do rótulo
     * e da cor grava a ordem mais nova, para duas mudanças seguidas não terminarem fora de ordem.
     */
    fun reorder(ids: List<String>) {
        pendingOrder.value = ids
        appearanceWake.trySend(Unit)
    }

    fun close() {
        sessions.value.values.forEach { it.close() }
        sessions.value = emptyMap()
    }

    private fun createSession(account: Account, cookie: String?): AccountSession {
        val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val cookies = StoredCookie(account.id, cookie)
        // As linhas de cada conta levam o começo do id local dela (sorteado no aparelho, não é o do servidor).
        val log = realtimeLog?.let { AccountLog(it, account.id.take(4)) }
        val client = PapoClient(engine, account.server, cookies, log = log, pacer = pacerOf(account.server))
        val session = AccountSession(
            account.id, account.userId, client, sessionScope, openResources(account.id), dispatchers.io, dispatchers.background, posterExtractor,
            notifications, accountLabel = { notificationLabel(account) }, accountInfo = { notificationAccount(account) },
            pushTokens = pushTokens, pushSuspended = pushSuspended.value, realtimeLog = log,
            externalAvatarClient = externalAvatarClient,
        )
        if (foreground) session.start()
        return session
    }

    /** O nome da conta nas notificações: o rótulo de agora (o usuário pode trocá-lo) e `@usuário`. */
    private fun notificationLabel(original: Account): String {
        val current = accounts.value.firstOrNull { it.id == original.id } ?: original
        return "${current.title} · @${current.username}"
    }

    /**
     * O que as notificações da conta dizem dela: o nome e o ícone do servidor como o registro os tem agora (o ícone já está
     * na memória, nenhum pedido), o `@usuário` e se há mais de uma conta no aparelho.
     */
    private fun notificationAccount(original: Account): NotificationAccountInfo {
        val all = accounts.value
        val current = all.firstOrNull { it.id == original.id } ?: original
        return NotificationAccountInfo(
            serverName = current.title,
            serverIcon = current.serverIcon?.let(::NotificationAvatar),
            username = current.username,
            // A conta de que a pessoa saiu fica na lista, mas não notifica: não conta.
            multipleAccounts = all.count { !it.signedOut } > 1,
        )
    }

    /** Com o app fora da tela o tempo real é desligado; ao voltar, religa e ressincroniza. */
    fun setForeground(active: Boolean) {
        foreground = active
        sessions.value.values.forEach { if (active) it.start() else it.pause() }
    }

    /** O diagnóstico de uma conta: as mesmas linhas, com a marca dela na frente. */
    private class AccountLog(private val target: DiagnosticLog, private val mark: String) : DiagnosticLog {
        override val enabled: Boolean get() = target.enabled

        override fun write(line: String) = target.write("[$mark] $line")
    }

    /**
     * Cookie de uma conta: valor em memória, gravado no registro cifrado a cada mudança. Depois de [retire] (a conta saiu)
     * não grava mais: uma renovação que terminasse depois traria de volta, no registro, a sessão de que a pessoa saiu.
     */
    private inner class StoredCookie(private val accountId: String, private var value: String?) : AuthCookieStore {
        private val writing = Mutex()
        private var retired = false

        override fun get(): String? = value

        override suspend fun set(cookie: String?) {
            writing.withLock {
                if (retired || cookie == value) return
                value = cookie
                withContext(NonCancellable) { store.setCookie(accountId, cookie) }
            }
        }

        /** Espera a gravação em andamento terminar e recusa as próximas. */
        suspend fun retire() {
            writing.withLock {
                retired = true
                value = null
            }
        }
    }

    /**
     * Login em andamento num servidor. O cookie fica só em memória até o login
     * terminar; aí vira uma conta nova ou renova a que já existia.
     */
    inner class PendingAccount internal constructor(val probe: ServerProbe) {
        private val cookies = MemoryCookieStore()
        private val client = PapoClient(engine, probe.url, cookies, pacer = pacerOf(probe.url))
        private val api = AuthApi(client)

        /** Servidor não público: a senha do servidor precisa ser validada antes de login/registro. */
        var needsServerPassword: Boolean = !probe.info.public
            private set

        suspend fun submitServerPassword(password: String) {
            api.loginServer(password)
            needsServerPassword = false
        }

        suspend fun login(username: String, password: String): AddAccountResult {
            val response = api.login(username.trim(), password)
            val result = finish()
            if (response.connectionViolation) _securityAlerts.value += result.account.id
            return result
        }

        suspend fun register(username: String, password: String): AddAccountResult {
            api.register(username.trim(), password)
            return login(username, password)
        }

        /**
         * Troca a senha com o token de um link de redefinição (público, limitado por endereço: quem chama não repete
         * sozinho). O pedido vai ao servidor desta conta em andamento, nunca ao endereço do link.
         */
        suspend fun resetPassword(token: String, password: String) = api.consumePasswordReset(token, password)

        fun cancel() = client.close()

        private suspend fun finish(): AddAccountResult = mutex.withLock {
            val me = api.whoami()
            val cookie = cookies.get() ?: throw ApiException(401, "Sessão não iniciada", null, null)
            val existing = store.find(probe.url, me.id)
            client.close()

            val account: Account
            if (existing != null) {
                sessions.value[existing.id]?.close()
                store.setCookie(existing.id, cookie)
                store.setIdentity(existing.id, me.username, me.nickname)
                store.setServer(existing.id, probe.info.name, probe.info.iconBytes())
                account = store.get(existing.id) ?: existing
            } else {
                account = Account(
                    id = Uuid.random().toString(),
                    server = probe.url,
                    userId = me.id,
                    username = me.username,
                    nickname = me.nickname,
                    serverName = probe.info.name.ifBlank { probe.url.host },
                    serverIcon = probe.info.iconBytes(),
                    label = null,
                    color = null,
                    sessionExpired = false,
                )
                store.insert(account, cookie, Clock.System.now().toEpochMilliseconds())
            }
            sessions.value = sessions.value + (account.id to createSession(account, cookie))
            select(account.id)
            if (existing != null) AddAccountResult.Updated(account) else AddAccountResult.Added(account)
        }
    }

    private val _securityAlerts = MutableStateFlow<Set<String>>(emptySet())
    /** Contas em que o servidor detectou reuso do token de sessão e revogou todas as conexões. */
    val securityAlerts: StateFlow<Set<String>> = _securityAlerts.asStateFlow()

    fun dismissSecurityAlert(accountId: String) {
        _securityAlerts.value -= accountId
    }

    private companion object {
        const val PREF_ACTIVE = "accounts.active"
    }
}

internal fun ServerDto.iconBytes(): ByteArray? =
    iconBlob?.takeIf { it.isNotBlank() }?.let { runCatching { Base64.decode(it) }.getOrNull() }
