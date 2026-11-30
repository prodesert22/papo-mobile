package chat.papo.mobile.chat

import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * Quando o avatar de cada usuário desta conta foi visto no servidor pela última vez, e se ele tinha foto. É o que evita
 * pedir avatares sem necessidade: o `avatar_update` troca a foto na hora enquanto o tempo real está ligado; o que mudou com o
 * app fechado só é conferido quando a foto aparece e a última conferência tem [MAX_AGE] ou mais. Assim um avatar é pedido no
 * máximo uma vez por hora (o mesmo tempo que o servidor dá ao cache do avatar, `max-age=3600`), e quem não tem foto não é
 * perguntado de novo a cada abertura.
 *
 * Cada registro vale para a versão do avatar em que foi feito ([User.avatarVersion]): um `avatar_update` sobe a versão, e o
 * registro antigo deixa de valer, então a foto nova é buscada mesmo dentro da hora.
 *
 * Fica como JSON na chave [KEY] da tabela `meta` do banco cifrado da conta; os registros vencidos saem ao gravar. Cada mudança
 * vai para o banco assim que o escritor fica livre, sempre o valor mais novo (os avatares chegam às dezenas de uma vez).
 */
class AvatarFreshness(
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** Uma conferência: em [at] (milissegundos), na [version] do avatar, com ou sem foto ([none]). */
    @Serializable
    data class Check(val at: Long, val version: Long, val none: Boolean = false)

    private val lock = Mutex()
    private var checks: MutableMap<String, Check>? = null

    private val waiting = MutableStateFlow<Map<String, Check>?>(null)
    private val writeLock = Mutex()

    /**
     * A conferência de [userId] na [version] atual, se tem menos de [MAX_AGE]; null se nunca houve, se é de outra versão, se
     * venceu ou se o relógio voltou para antes dela.
     */
    suspend fun recent(userId: String, version: Long): Check? = lock.withLock {
        val check = loaded()[userId]?.takeIf { it.version == version } ?: return@withLock null
        val now = nowMillis()
        check.takeIf { now >= it.at && now - it.at < MAX_AGE.inWholeMilliseconds }
    }

    /** O servidor acabou de dizer como está o avatar de [userId] na [version] atual: com foto, ou sem ([none]). */
    suspend fun note(userId: String, version: Long, none: Boolean) {
        val snapshot = lock.withLock {
            val all = loaded()
            all[userId] = Check(nowMillis(), version, none)
            all.toMap()
        }
        waiting.value = snapshot
        scope.launch { flush() }
    }

    /** Grava já o que está esperando; volta quando o banco tem o valor mais novo (ou falhou: a próxima gravação tenta de novo). */
    suspend fun flush() {
        writeLock.withLock {
            val all = waiting.value ?: return@withLock
            val now = nowMillis()
            val kept = all.filterValues { now >= it.at && now - it.at < MAX_AGE.inWholeMilliseconds }
            try {
                withContext(io) { meta.put(KEY, Wire.encodeToString(Serializer, kept)) }
                waiting.compareAndSet(all, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem gravar, a pior consequência é conferir de novo um avatar na próxima abertura.
            }
        }
    }

    private suspend fun loaded(): MutableMap<String, Check> = checks ?: decode(withContext(io) { meta.get(KEY).executeAsOneOrNull() })
        .toMutableMap()
        .also { checks = it }

    companion object {
        /** Quanto tempo vale uma conferência: depois disso, o avatar que aparece é perguntado de novo ao servidor. */
        val MAX_AGE: Duration = 1.hours

        internal const val KEY = "avatar.checks"

        private val Wire = Json { ignoreUnknownKeys = true }
        private val Serializer = MapSerializer(String.serializer(), Check.serializer())

        /** O que está gravado; vazio se não há nada ou o valor está estragado (então tudo é conferido de novo). */
        internal fun decode(value: String?): Map<String, Check> =
            value?.let { runCatching { Wire.decodeFromString(Serializer, it) }.getOrNull() } ?: emptyMap()
    }
}
