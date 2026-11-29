package chat.papo.mobile.push

import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.PushApi
import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * O registro do aparelho para push no servidor de uma conta (`PUT /users/me/push-device`). É da sessão da conta: roda no
 * escopo dela, pelo cliente dela, e o que lembra fica na tabela `meta` do banco cifrado dela (regras 4 e 8). Duas contas
 * do mesmo servidor registram cada uma o seu, sem se ver.
 *
 * O servidor guarda o token como único em todo o servidor e o `PUT` passa o dono para quem registrou por último (limitação
 * do backend, não contornada aqui): com duas contas do mesmo servidor no mesmo aparelho, só a última a registrar recebe.
 *
 * Um registro só vai ao servidor quando o par (app, token) que ele guarda para esta conta é outro, ou quando o último
 * registro aceito já tem mais de [REFRESH]. O app é o ID do projeto Firebase ([PushTokens.appId]): um build de outro
 * projeto registra de novo, e o servidor também só entrega ao app que ele conhece por esse ID. Antes de existir o
 * `app_id`, o que se lembrava era só o token (`push.token`); como o servidor descartou esses registros, esse valor antigo
 * nunca vale como registrado: a conta registra de novo uma vez.
 *
 * A renovação existe porque o registro pode deixar de valer no servidor sem o app saber (o servidor desativa o token que
 * o FCM recusa, quem o opera apaga a linha ou muda o banco) e só um `PUT` novo o conserta: sem ela o push ficaria parado
 * até o FCM trocar o token. Um registro sem hora guardada, de uma versão anterior do app, também é renovado.
 *
 * Falhou, não se repete (regra 15, sobretudo num 429): o que se lembrava fica como estava e a próxima sessão tenta de
 * novo. Nada aqui chega a log ou a mensagem.
 *
 * Suspensa (a opção "Notificações em segundo plano" ligada), a conta tira o aparelho do servidor e não registra, para a
 * mesma mensagem não avisar duas vezes: uma pelo push do Android e outra pelo app. Também é uma tentativa só: se tirar
 * falha, o que se lembrava fica, e a próxima sessão suspensa tenta de novo. Ver [suspendRegistration] e [resumeRegistration].
 */
class PushRegistration(
    private val api: PushApi,
    private val tokens: PushTokens,
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** A hora de agora, em milissegundos desde a época; os testes a escolhem. */
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** A sessão já nasce com o registro suspenso (a opção já estava ligada): o que um registro anterior deixou sai ao começar. */
    startSuspended: Boolean = false,
    /** A conta tem uma sessão com cookie; sem ela o servidor só responderia 401. */
    private val hasSession: () -> Boolean,
) {
    /** Uma operação por vez; guarda também [attempted], [stopped], [suspended] e [removalTried]. */
    private val lock = Mutex()

    /** O último token que esta sessão já levou ao servidor, com ou sem sucesso: o mesmo token não é enviado de novo. */
    private var attempted: String? = null
    private var stopped = false
    private var suspended = startSuspended

    /** Já houve a tentativa de tirar o aparelho do servidor nesta suspensão; ela não se repete (regra 15). */
    private var removalTried = false
    private var job: Job? = null

    /** Começa a registrar: o token de agora e cada troca dele. Sem efeito sem push no aparelho ou se já começou. */
    fun start() {
        if (appId() == null || job != null) return
        job = scope.launch {
            lock.withLock { removeWhileSuspended() }
            // `current()` pode esperar a rede; `changes` repete o último token trocado, então nenhuma troca se perde.
            merge(flow { tokens.currentOrNull()?.let { emit(it) } }, tokens.changes).collect { register(it) }
        }
    }

    /**
     * Suspende o registro: tira o aparelho do servidor desta conta (uma tentativa) e não registra de novo até
     * [resumeRegistration]. Sem efeito sem push no aparelho, se já está suspenso ou se a conta saiu. Numa sessão que ainda
     * não começou só marca; quem tira é o [start].
     */
    fun suspendRegistration() {
        if (appId() == null) return
        scope.launch {
            lock.withLock {
                if (stopped || suspended) return@withLock
                suspended = true
                removalTried = false
                if (job != null) removeWhileSuspended()
            }
        }
    }

    /**
     * Volta a registrar: esquece o que lembrava (o servidor pode ter perdido o registro enquanto isso) e registra o token de
     * agora uma vez. Sem efeito se não estava suspenso.
     */
    fun resumeRegistration() {
        if (appId() == null) return
        scope.launch {
            val resumed = lock.withLock {
                if (stopped || !suspended) return@withLock false
                suspended = false
                removalTried = false
                attempted = null
                quietly { forget() }
                true
            }
            if (resumed && job != null) tokens.currentOrNull()?.let { register(it) }
        }
    }

    /**
     * Tira do servidor os tokens que esta conta pode ter lá (o lembrado, o da chave antiga e o último enviado, que pode ter
     * chegado sem a resposta chegar) e só então esquece o que lembrava: se algum não saiu, o que se lembra fica e a
     * próxima sessão suspensa tenta de novo. Um 404 conta como tirado (o servidor não o tinha). Chame com [lock].
     */
    private suspend fun removeWhileSuspended() {
        val appId = appId() ?: return
        if (!suspended || removalTried || !hasSession()) return
        removalTried = true
        val name = fitDeviceName(tokens.deviceName)
        val known = quietResult { registered() }?.token
        val legacy = quietResult { withContext(io) { meta.get(LEGACY_KEY).executeAsOneOrNull() } }
        val candidates = listOfNotNull(known, legacy, attempted).distinct()
        if (candidates.isEmpty()) return
        var allGone = true
        for (token in candidates) if (!removed(token, appId, name)) allGone = false
        if (allGone) quietly { forget() }
    }

    private suspend fun removed(token: String, appId: String, name: String): Boolean = try {
        api.unregister(token, appId, name)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiException) {
        e.isNotFound
    } catch (e: Exception) {
        false
    }

    /**
     * Tira o aparelho do servidor desta conta (a conta vai sair, ou o app a removeu) e para de registrar. Tira o token
     * registrado e o de agora, porque um `PUT` pode ter chegado sem a resposta chegar. Erro de qualquer tipo é calado: a
     * saída não espera por isso (um 401 ou 404 só diz que não havia o que tirar).
     */
    suspend fun unregister() {
        val appId = appId() ?: return
        lock.withLock {
            stopped = true
            if (!hasSession()) return
            val name = fitDeviceName(tokens.deviceName)
            val known = quietResult { registered() }?.token
            val legacy = quietResult { withContext(io) { meta.get(LEGACY_KEY).executeAsOneOrNull() } }
            for (token in listOfNotNull(known, legacy, tokens.currentOrNull()).distinct()) quietly { api.unregister(token, appId, name) }
            quietly { forget() }
        }
    }

    /**
     * Outra conta do mesmo servidor saiu e pode ter levado o registro, que o servidor guarda por token: esquece o que
     * lembrava e registra de novo (uma vez). Em sessão que ainda não começou, só esquece; ela registra ao começar. Suspensa,
     * não faz nada: não há registro a refazer, e [resumeRegistration] já registra de novo.
     */
    fun registerAgain() {
        if (appId() == null) return
        scope.launch {
            val again = lock.withLock {
                if (suspended) return@withLock false
                attempted = null
                quietly { forget() }
                true
            }
            if (again && job != null) tokens.currentOrNull()?.let { register(it) }
        }
    }

    private suspend fun register(token: String) {
        val appId = appId() ?: return
        lock.withLock {
            if (stopped || suspended || token == attempted || !hasSession()) return
            attempted = token
            quietly {
                if (registered() == Device(appId, token) && !isStale(registeredAt())) return@quietly
                api.register(token, appId, fitDeviceName(tokens.deviceName))
                withContext(io) {
                    meta.transaction {
                        meta.put(KEY, Device(appId, token).encoded())
                        meta.put(AT_KEY, now().toString())
                        meta.remove(LEGACY_KEY)
                    }
                }
            }
        }
    }

    /** O ID do app, ou nulo sem push no aparelho: então nada é chamado. */
    private fun appId(): String? = if (tokens.available) tokens.appId?.takeIf { it.isNotBlank() } else null

    private suspend fun registered(): Device? = withContext(io) { meta.get(KEY).executeAsOneOrNull() }?.let(Device::decode)

    /** Quando o servidor aceitou o registro guardado; nulo num registro de versão anterior. */
    private suspend fun registeredAt(): Long? = withContext(io) { meta.get(AT_KEY).executeAsOneOrNull() }?.toLongOrNull()

    /** O registro de [at] já pede renovação: é antigo, não tem hora, ou a hora dele está no futuro (o relógio voltou). */
    private fun isStale(at: Long?): Boolean = at == null || now() - at !in 0 until REFRESH.inWholeMilliseconds

    private suspend fun forget() = withContext(io) {
        meta.transaction {
            meta.remove(KEY)
            meta.remove(AT_KEY)
            meta.remove(LEGACY_KEY)
        }
    }

    /** O que o servidor guarda desta conta: o app e o token. Vai para a `meta` como uma linha só, para os dois mudarem juntos. */
    private data class Device(val appId: String, val token: String) {
        fun encoded() = "$appId$SEPARATOR$token"

        companion object {
            fun decode(value: String): Device? {
                val at = value.indexOf(SEPARATOR)
                return if (at < 0) null else Device(value.substring(0, at), value.substring(at + 1))
            }
        }
    }

    private suspend fun PushTokens.currentOrNull(): String? =
        withTimeoutOrNull(TOKEN_WAIT) { quietResult { current() } }

    private suspend fun quietly(block: suspend () -> Unit) {
        quietResult(block)
    }

    /** Executa [block] e devolve o resultado; qualquer falha, menos o cancelamento, vira nulo sem deixar rastro. */
    private suspend fun <T> quietResult(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val KEY = "push.device"

        /** Quando o servidor aceitou o registro de [KEY], em milissegundos desde a época. */
        const val AT_KEY = "push.at"

        /** De quanto em quanto tempo um registro aceito volta ao servidor, na primeira sessão depois disso. */
        val REFRESH = 12.hours

        /** A chave de antes do `app_id`, que só guardava o token; é apagada quando achada. */
        const val LEGACY_KEY = "push.token"

        /** Não aparece em ID de projeto Firebase nem em token FCM. */
        const val SEPARATOR = '\n'
        val TOKEN_WAIT = 10.seconds
    }
}
