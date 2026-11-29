package chat.papo.mobile

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Um servidor falso com o que as abas Emojis e Membros pedem. O dono é "boss"; os usuários são "boss", "mod", "u2" (Bia) e
 * "u3" (Caio). Cada pedido é anotado como "MÉTODO caminho" em [requests], e [fail] e [gates] mudam a resposta de um deles. O
 * motor responde em outra thread: os testes esperam por um estado, nunca por tempo.
 */
class AdminTestServer {
    /** Cada pedido como "MÉTODO caminho", na ordem em que chegou. */
    val requests = CopyOnWriteArrayList<String>()

    /** O corpo de cada pedido com corpo, por "MÉTODO caminho". */
    val bodies = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()

    /** Um pedido a este "MÉTODO caminho" responde isto (status e, num 409, o slug do problema) em vez do normal. */
    private val failures = ConcurrentHashMap<String, Pair<HttpStatusCode, String?>>()

    /** Um pedido a este "MÉTODO caminho" espera o portão abrir antes de responder. */
    private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Os emojis que `GET /emojis` lista, como (id, nome, quem criou). */
    val emojis = CopyOnWriteArrayList<Triple<String, String, String>>()

    /** Os cargos de "u2". */
    val u2Roles = CopyOnWriteArrayList<String>()

    /** As permissões do cargo "r1" (o que "mod" tem), no JSON do servidor. */
    @Volatile var r1Permissions = """{"manage_roles":false}"""

    /** Os ids banidos. */
    val banned = CopyOnWriteArrayList<String>()

    @Volatile var rolesFail = false

    fun count(request: String) = requests.count { it == request }

    fun bodiesOf(request: String): List<String> = bodies[request].orEmpty().toList()

    fun fail(request: String, status: HttpStatusCode, slug: String? = null) {
        failures[request] = status to slug
    }

    fun hold(request: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { gates[request] = it }

    private fun userJson(id: String, username: String, nickname: String? = null, roles: List<String> = emptyList()): String {
        val role = roles.joinToString(",") { """{"id":"$it","name":"Cargo $it","color":"#ff0000"}""" }
        val nick = nickname?.let { ""","nickname":"$it"""" }.orEmpty()
        return """{"id":"$id","username":"$username"$nick,"banned":${id in banned},"roles":[$role]}"""
    }

    val engine = MockEngine { request ->
        val key = "${request.method.value} ${request.url.encodedPath}"
        requests += key
        if (request.method != HttpMethod.Get) bodies.getOrPut(key) { CopyOnWriteArrayList() } += request.body.toByteArray().decodeToString()
        gates[key]?.await()
        fun json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
            respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))
        val failure = failures[key]
        when {
            failure != null -> {
                val (status, slug) = failure
                val type = slug?.let { "https://papo.test/errors/$it" } ?: "about:blank"
                respond(
                    """{"type":"$type","title":"Erro","status":${status.value},"detail":"falhou ${status.value}"}""",
                    status,
                    headersOf(HttpHeaders.ContentType, "application/problem+json"),
                )
            }
            key == "GET /server" -> json("""{"id":"s","name":"papo","owner_id":"boss"}""")
            key == "GET /roles" ->
                if (rolesFail) {
                    respond("""{"title":"erro","status":500}""", HttpStatusCode.InternalServerError, headersOf(HttpHeaders.ContentType, "application/problem+json"))
                } else {
                    json(
                        """{"roles":[{"id":"r1","name":"Moderação","color":"#ff0000","permissions":$r1Permissions},""" +
                            """{"id":"r2","name":"Convidados","permissions":{}}]}""",
                    )
                }
            key == "GET /channels" -> json("""{"channels":[]}""")
            key == "GET /dms" -> json("""{"dms":[]}""")
            key == "GET /users" -> json(
                """{"users":[${userJson("boss", "boss")},${userJson("mod", "mod", roles = listOf("r1"))},""" +
                    """${userJson("u2", "bia", nickname = "Bia", roles = u2Roles.toList())},${userJson("u3", "caio")}],"has_more":false}""",
            )
            key == "GET /emojis" -> json(
                """{"emojis":[${emojis.joinToString(",") { (id, name, by) -> """{"id":"$id","name":"$name","format":"PNG","image_blob":"AQID","created_by":"$by","created_at":"2026-01-01T00:00:00Z"}""" }}],"has_more":false}""",
            )
            key == "POST /emojis" ->
                json("""{"id":"e9","name":"party_parrot","format":"PNG","image_blob":"AQIDBAU=","created_by":"boss","created_at":"2026-02-01T00:00:00Z"}""", HttpStatusCode.Created)
            request.method == HttpMethod.Delete && request.url.encodedPath.startsWith("/emojis/") -> respond("", HttpStatusCode.NoContent)
            key == "POST /users/u2/roles" -> {
                u2Roles += "r1"
                json("""{"user_id":"u2","role_id":"r1"}""", HttpStatusCode.Created)
            }
            key == "DELETE /users/u2/roles/r1" -> {
                u2Roles -= "r1"
                respond("", HttpStatusCode.NoContent)
            }
            key == "PUT /users/u2/ban" -> {
                if (bodiesOf(key).last().contains("true")) banned += "u2" else banned -= "u2"
                respond("", HttpStatusCode.NoContent)
            }
            key == "POST /users/u2/reset" -> json("""{"reset_url":"https://papo.test/reset?token=SEGREDO123","expires_at":"2026-03-01T00:00:00Z"}""")
            else -> respond("", HttpStatusCode.NoContent)
        }
    }
}
