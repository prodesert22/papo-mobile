package chat.papo.mobile

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Um canal do servidor falso: [permissions] são as entradas por cargo (id do cargo para o objeto de permissões). */
class FakeChannel(
    val id: String,
    @Volatile var name: String,
    val type: String = "text",
    @Volatile var position: Int,
    @Volatile var parentId: String? = null,
    @Volatile var topic: String? = null,
) {
    val permissions = java.util.Collections.synchronizedMap(LinkedHashMap<String, JsonObject>())
}

/**
 * Um servidor falso com o que as abas Emojis, Membros, Canais e Cargos pedem. O dono é "boss"; os usuários são "boss", "mod",
 * "u2" (Bia) e "u3" (Caio); os cargos, "r1" (Moderação) e "r2" (Convidados). Cada pedido é anotado como "MÉTODO caminho" em
 * [requests], e [fail] e [gates] mudam a resposta de um deles. O motor responde em outra thread: os testes esperam por um
 * estado, nunca por tempo.
 *
 * Os canais seguem as regras do servidor de verdade, as que as telas dependem: posições globais, `old_position` que precisa
 * bater (409), `new_position` até o número de canais (400) e categoria excluída que deixa os canais dela sem pai.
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

    /** Os canais que `GET /channels` lista. */
    val channels = CopyOnWriteArrayList<FakeChannel>()

    /** Os cargos criados por `POST /roles` (JSON), que `GET /roles` lista depois de r1 e r2. */
    private val createdRoles = CopyOnWriteArrayList<String>()

    /** Os ids dos cargos que `DELETE /roles/{id}` excluiu. */
    val deletedRoles = CopyOnWriteArrayList<String>()

    private fun roleName(id: String) = when (id) {
        "r1" -> "Moderação"
        "r2" -> "Convidados"
        else -> "Cargo $id"
    }

    private fun channelJson(channel: FakeChannel): String {
        val entries = channel.permissions.entries.toList().joinToString(",") { (role, permissions) ->
            """{"role_id":"$role","role_name":"${roleName(role)}","permissions":$permissions}"""
        }
        val topic = channel.topic?.let { """"$it"""" } ?: "null"
        val parent = channel.parentId?.let { """"$it"""" } ?: "null"
        return """{"id":"${channel.id}","name":"${channel.name}","type":"${channel.type}","position":${channel.position},"topic":$topic,""" +
            """"parent_id":$parent,"permissions":[$entries]}"""
    }

    /** O que `POST /channels` faz: nasce no fim (posição máxima mais um), com os cargos de `access_roles` lendo, enviando e na voz. */
    private fun createChannel(body: String): Reply {
        val request = Json.parseToJsonElement(body).jsonObject
        val parent = request["parent_id"]?.jsonPrimitive?.contentOrNull
        if (parent != null && channels.none { it.id == parent && it.type == "category" }) return Reply(HttpStatusCode.NotFound)
        val created = FakeChannel(
            id = "n${channels.size + 1}",
            name = request.getValue("name").jsonPrimitive.content,
            type = request["type"]?.jsonPrimitive?.contentOrNull ?: "text",
            position = (channels.maxOfOrNull { it.position } ?: 0) + 1,
            parentId = parent,
            topic = request["topic"]?.jsonPrimitive?.contentOrNull,
        )
        request["access_roles"]?.jsonArray?.forEach {
            created.permissions[it.jsonPrimitive.content] =
                Json.parseToJsonElement("""{"read_channel":true,"send_messages":true,"delete_messages":false,"connect_voice":true}""").jsonObject
        }
        channels += created
        return Reply(HttpStatusCode.Created, channelJson(created))
    }

    /** `PUT /channels/{id}/change_position`, como o servidor: confere a posição velha, o teto do novo e desloca os do meio. */
    private fun changePosition(id: String, body: String): Reply {
        val request = Json.parseToJsonElement(body).jsonObject
        val channel = channels.firstOrNull { it.id == id } ?: return Reply(HttpStatusCode.NotFound)
        val old = request.getValue("old_position").jsonPrimitive.content.toInt()
        val new = request.getValue("new_position").jsonPrimitive.content.toInt()
        if (channel.position != old) return Reply(HttpStatusCode.Conflict, slug = "channel-position-conflict")
        if (new < 1 || new > channels.size) return Reply(HttpStatusCode.BadRequest)
        val parent = request["parent_id"]?.jsonPrimitive?.contentOrNull
        if (parent != null && parent.isNotEmpty() && channels.none { it.id == parent && it.type == "category" }) return Reply(HttpStatusCode.NotFound)
        if (new > old) channels.filter { it.position in (old + 1)..new }.forEach { it.position -= 1 }
        if (new < old) channels.filter { it.position in new until old }.forEach { it.position += 1 }
        channel.position = new
        if (request.containsKey("parent_id")) channel.parentId = parent?.takeIf { it.isNotEmpty() }
        return Reply(HttpStatusCode.OK, channelJson(channel))
    }

    /** `DELETE /channels/{id}`: as posições não são compactadas e os filhos de uma categoria ficam sem pai. */
    private fun deleteChannel(id: String): Reply {
        val channel = channels.firstOrNull { it.id == id } ?: return Reply(HttpStatusCode.NotFound)
        channels -= channel
        if (channel.type == "category") channels.filter { it.parentId == id }.forEach { it.parentId = null }
        return Reply(HttpStatusCode.NoContent)
    }

    private fun channelPermissions(id: String): Reply {
        val channel = channels.firstOrNull { it.id == id } ?: return Reply(HttpStatusCode.NotFound)
        val entries = channel.permissions.entries.toList().joinToString(",") { (role, permissions) ->
            """{"role_id":"$role","role_name":"${roleName(role)}","permissions":$permissions}"""
        }
        return Reply(HttpStatusCode.OK, """{"channel_id":"$id","permissions":[$entries]}""")
    }

    /** `PUT /channels/{id}/permissions/{role}`: troca a entrada; o servidor só guarda as quatro chaves que conhece e as devolve. */
    private fun setChannelPermissions(id: String, role: String, body: String): Reply {
        val channel = channels.firstOrNull { it.id == id } ?: return Reply(HttpStatusCode.NotFound)
        val sent = Json.parseToJsonElement(body).jsonObject.getValue("permissions").jsonObject
        val stored = JsonObject(
            listOf("read_channel", "send_messages", "delete_messages", "connect_voice").associateWith { sent[it] ?: JsonPrimitive(false) },
        )
        channel.permissions[role] = stored
        return Reply(HttpStatusCode.OK, """{"channel_id":"$id","role_id":"$role","permissions":$stored}""")
    }

    private fun rolesJson(): String {
        val first = """{"id":"r1","name":"Moderação","color":"#ff0000","permissions":$r1Permissions}"""
        val second = """{"id":"r2","name":"Convidados","permissions":{}}"""
        return """{"roles":[${(listOf(first, second) + createdRoles).joinToString(",")}]}"""
    }

    /** `POST /roles`: o cargo novo é "r9" e, com `users`, quem estiver na lista ganha o cargo (um usuário que não existe é 404). */
    private fun createRole(body: String): Reply {
        val request = Json.parseToJsonElement(body).jsonObject
        val users = request["users"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        if (users.any { it !in setOf("boss", "mod", "u2", "u3") }) return Reply(HttpStatusCode.NotFound)
        if (request.getValue("name").jsonPrimitive.content == "Moderação") return Reply(HttpStatusCode.Conflict, slug = "role-name-taken")
        if ("u2" in users) u2Roles += "r9"
        val role = roleObject("r9", request)
        createdRoles += role
        return Reply(HttpStatusCode.Created, role)
    }

    private fun roleObject(id: String, request: JsonObject): String {
        val color = request["color"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { """"$it"""" } ?: "null"
        return """{"id":"$id","name":"${request.getValue("name").jsonPrimitive.content}","color":$color,"permissions":${request.getValue("permissions")}}"""
    }

    /** O que um `Reply` sem corpo e com erro vira: o problema JSON com o slug, como o servidor de verdade o manda. */
    private class Reply(val status: HttpStatusCode, val body: String = "", val slug: String? = null)

    fun count(request: String) = requests.count { it == request }

    fun bodiesOf(request: String): List<String> = bodies[request].orEmpty().toList()

    fun fail(request: String, status: HttpStatusCode, slug: String? = null) {
        failures[request] = status to slug
    }

    /** Desfaz um [fail]: o pedido volta a ter a resposta normal. */
    fun clearFailure(request: String) {
        failures.remove(request)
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
        fun problem(status: HttpStatusCode, slug: String?) = respond(
            """{"type":"${slug?.let { "https://papo.test/errors/$it" } ?: "about:blank"}","title":"Erro","status":${status.value},"detail":"falhou ${status.value}"}""",
            status,
            headersOf(HttpHeaders.ContentType, "application/problem+json"),
        )
        fun reply(r: Reply) = when {
            r.status.value >= 400 -> problem(r.status, r.slug)
            r.body.isEmpty() -> respond("", r.status)
            else -> json(r.body, r.status)
        }
        val failure = failures[key]
        val body = bodies[key]?.lastOrNull().orEmpty()
        val parts = request.url.encodedPath.trim('/').split('/')
        when {
            failure != null -> problem(failure.first, failure.second)
            key == "GET /server" -> json("""{"id":"s","name":"papo","owner_id":"boss"}""")
            key == "GET /roles" ->
                if (rolesFail) {
                    respond("""{"title":"erro","status":500}""", HttpStatusCode.InternalServerError, headersOf(HttpHeaders.ContentType, "application/problem+json"))
                } else {
                    json(rolesJson())
                }
            key == "POST /roles" -> reply(createRole(body))
            request.method == HttpMethod.Put && parts.size == 2 && parts[0] == "roles" -> {
                val role = roleObject(parts[1], Json.parseToJsonElement(body).jsonObject)
                if (parts[1] == "r1") r1Permissions = Json.parseToJsonElement(body).jsonObject.getValue("permissions").toString()
                json(role)
            }
            request.method == HttpMethod.Delete && parts.size == 2 && parts[0] == "roles" -> {
                deletedRoles += parts[1]
                respond("", HttpStatusCode.NoContent)
            }
            key == "GET /channels" -> json("""{"channels":[${channels.joinToString(",") { channelJson(it) }}]}""")
            key == "POST /channels" -> reply(createChannel(body))
            request.method == HttpMethod.Put && parts.size == 3 && parts[0] == "channels" && parts[2] == "change_position" -> reply(changePosition(parts[1], body))
            request.method == HttpMethod.Delete && parts.size == 2 && parts[0] == "channels" -> reply(deleteChannel(parts[1]))
            request.method == HttpMethod.Get && parts.size == 3 && parts[0] == "channels" && parts[2] == "permissions" -> reply(channelPermissions(parts[1]))
            request.method == HttpMethod.Put && parts.size == 4 && parts[0] == "channels" && parts[2] == "permissions" -> reply(setChannelPermissions(parts[1], parts[3], body))
            request.method == HttpMethod.Delete && parts.size == 4 && parts[0] == "channels" && parts[2] == "role" -> {
                channels.firstOrNull { it.id == parts[1] }?.permissions?.remove(parts[3])
                respond("", HttpStatusCode.NoContent)
            }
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
