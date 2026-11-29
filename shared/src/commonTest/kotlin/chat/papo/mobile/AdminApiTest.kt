package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.admin.channelPermissionsJson
import chat.papo.mobile.admin.rolePermissionsJson
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.data.api.AdminApi
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AuditQuery
import chat.papo.mobile.data.api.ChannelParent
import chat.papo.mobile.data.api.ImageChange
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Os pedidos de administração: caminho, método e o corpo exato de cada um, conferidos com o `openapi.yml` e com os handlers
 * do backend. O motor falso responde em outra thread, mas cada chamada só volta depois da resposta, então não há espera.
 */
class AdminApiTest {
    private class Seen(val method: HttpMethod, val path: String, val query: String, val body: String, val cookie: String?)

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
        respond(body, status, headersOf(HttpHeaders.ContentType, if (status.value >= 400) "application/problem+json" else "application/json"))

    private fun api(seen: MutableList<Seen>, reply: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): AdminApi {
        val engine = MockEngine { request ->
            seen += Seen(request.method, request.url.encodedPath, request.url.encodedQuery, request.body.toByteArray().decodeToString(), request.headers[HttpHeaders.Cookie])
            reply(request)
        }
        return AdminApi(PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt")), selfUserId = "me")
    }

    private fun problem(status: HttpStatusCode, slug: String) =
        """{"type":"https://papo.test/errors/$slug","title":"Erro","status":${status.value},"detail":"falhou"}"""

    private val permissions = """{"manage_server":true,"manage_channels":false,"manage_roles":false,"manage_webhooks":false,"ban_members":false,"pin_message":false,"everyone_message":false,"send_attachment":false}"""

    // Emojis

    @Test
    fun criarEmojiManda_nome_formato_e_imagem_em_base64() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"e1","name":"parrot","format":"GIF","image_blob":"AQID","created_by":"me","created_at":"2026-01-01T00:00:00Z"}""", HttpStatusCode.Created) }

        val emoji = api.createEmoji("parrot", "GIF", byteArrayOf(1, 2, 3))

        val call = seen.single()
        assertEquals(HttpMethod.Post to "/emojis", call.method to call.path)
        assertEquals("""{"name":"parrot","format":"GIF","image_blob":"AQID"}""", call.body)
        assertEquals("Auth=jwt", call.cookie)
        assertEquals("e1", emoji.id)
        assertEquals("me", emoji.createdBy)
    }

    @Test
    fun excluirEmojiPedeODeleteDoId() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.deleteEmoji("e1")
        assertEquals(HttpMethod.Delete to "/emojis/e1", seen.single().let { it.method to it.path })
    }

    // Membros

    @Test
    fun darCargoManda_role_id_e_leAAtribuicao() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"user_id":"u2","role_id":"r1","assigned_at":"2026-01-01T00:00:00Z"}""", HttpStatusCode.Created) }

        val assigned = api.assignRole("u2", "r1")

        assertEquals(HttpMethod.Post to "/users/u2/roles", seen.single().let { it.method to it.path })
        assertEquals("""{"role_id":"r1"}""", seen.single().body)
        assertEquals("r1", assigned.roleId)
    }

    @Test
    fun tirarCargoPedeODeleteDoUsuarioEDoCargo() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.removeRole("u2", "r1")
        assertEquals(HttpMethod.Delete to "/users/u2/roles/r1", seen.single().let { it.method to it.path })
    }

    @Test
    fun banirEDesbanirSempreMandamBanState_inclusive_false() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"response":"User state changed successfully"}""") }

        api.setBanned("u2", true)
        api.setBanned("u2", false)

        assertEquals(listOf(HttpMethod.Put to "/users/u2/ban", HttpMethod.Put to "/users/u2/ban"), seen.map { it.method to it.path })
        // O padrão de um Boolean é false: com ele o campo sumiria do JSON e desbanir daria 400.
        assertEquals(listOf("""{"ban_state":true}""", """{"ban_state":false}"""), seen.map { it.body })
    }

    @Test
    fun linkDeRedefinicaoLeAUrlEAValidadeEOToStringNaoMostraOLink() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"reset_url":"https://papo.test/passwordchange/SEGREDO123","expires_at":"2026-01-02T00:00:00Z"}""") }

        val link = api.passwordResetLink("u2")

        assertEquals(HttpMethod.Post to "/users/u2/reset", seen.single().let { it.method to it.path })
        assertEquals("", seen.single().body)
        assertEquals("https://papo.test/passwordchange/SEGREDO123", link.resetUrl)
        assertEquals("2026-01-02T00:00:00Z", link.expiresAt)
        assertFalse("SEGREDO123" in link.toString())
    }

    @Test
    fun linkParaAPropriaContaNemSai() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"response":"User password is set to reset"}""") }

        assertFailsWith<IllegalArgumentException> { api.passwordResetLink("me") }

        assertTrue(seen.isEmpty())
    }

    @Test
    fun respostaDeLinkQueNaoDecodificaNaoVazaOConteudoNaMensagemDoErro() = runTest {
        // A mensagem do decodificador citaria um trecho do JSON, e o JSON traz o segredo.
        val api = api(mutableListOf()) { json("""{"reset_url":"https://papo.test/passwordchange/SEGREDO123","expires_at":42,""") }

        val error = assertFailsWith<IllegalStateException> { api.passwordResetLink("u2") }

        assertFalse("SEGREDO123" in (error.message ?: ""))
        assertNull(error.cause)
    }

    // Canais

    @Test
    fun criarCanalDeTextoMandaNomeTipoTopicoECategoria() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"c9","name":"geral","type":"text","position":4,"topic":"oi","parent_id":"cat1","permissions":[]}""", HttpStatusCode.Created) }

        val channel = api.createChannel("geral", ChannelType.Text, topic = "oi", parentId = "cat1", accessRoles = listOf("r1"))

        assertEquals(HttpMethod.Post to "/channels", seen.single().let { it.method to it.path })
        assertEquals("""{"name":"geral","type":"text","topic":"oi","parent_id":"cat1","access_roles":["r1"]}""", seen.single().body)
        assertEquals("c9", channel.id)
        assertEquals("cat1", channel.parentId)
    }

    @Test
    fun criarCategoriaOuCanalDeVozSoMandaNomeETipo() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"c9","name":"x","type":"category","position":1}""", HttpStatusCode.Created) }

        api.createChannel("Sala", ChannelType.Category)
        api.createChannel("Voz", ChannelType.Voice)

        assertEquals(listOf("""{"name":"Sala","type":"category"}""", """{"name":"Voz","type":"voice"}"""), seen.map { it.body })
    }

    @Test
    fun excluirCanalPedeODeleteDoId() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.deleteChannel("c1")
        assertEquals(HttpMethod.Delete to "/channels/c1", seen.single().let { it.method to it.path })
    }

    @Test
    fun mudarPosicaoManteAcategoriaQuandoOCampoNaoVai() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"c1","name":"geral","type":"text","position":1}""") }

        api.changeChannelPosition("c1", oldPosition = 3, newPosition = 1)

        assertEquals(HttpMethod.Put to "/channels/c1/change_position", seen.single().let { it.method to it.path })
        assertEquals("""{"old_position":3,"new_position":1}""", seen.single().body)
    }

    @Test
    fun mudarPosicaoTiraDaCategoriaComStringVaziaEColocaComOId() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"c1","name":"geral","type":"text","position":2}""") }

        api.changeChannelPosition("c1", 2, 2, ChannelParent.Root)
        api.changeChannelPosition("c1", 2, 5, ChannelParent.Category("cat7"))

        assertEquals(listOf("""{"old_position":2,"new_position":2,"parent_id":""}""", """{"old_position":2,"new_position":5,"parent_id":"cat7"}"""), seen.map { it.body })
    }

    @Test
    fun categoriaDeIdVazioNaoExisteParaNaoVirarRaiz() {
        assertFailsWith<IllegalArgumentException> { ChannelParent.Category("") }
    }

    @Test
    fun permissoesDoCanalLemAEntradaComAsChavesQueOAppNaoConhece() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) {
            json("""{"channel_id":"c1","permissions":[{"role_id":"r1","role_name":"Mods","permissions":{"read_channel":true,"send_messages":false,"futura":true}}]}""")
        }

        val entries = api.channelPermissions("c1")

        assertEquals(HttpMethod.Get to "/channels/c1/permissions", seen.single().let { it.method to it.path })
        assertEquals("Mods", entries.single().roleName)
        assertEquals(JsonPrimitive(true), entries.single().permissions["futura"])
    }

    @Test
    fun trocarPermissoesDoCanalLevaAEntradaInteiraComAsChavesDesconhecidas() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"channel_id":"c1","role_id":"r1","permissions":{"read_channel":true}}""") }
        val read = Json.parseToJsonElement("""{"read_channel":true,"send_messages":true,"futura":"x"}""").jsonObject

        api.setChannelPermissions("c1", "r1", channelPermissionsJson(setOf(ChannelFlag.Read), base = read))

        assertEquals(HttpMethod.Put to "/channels/c1/permissions/r1", seen.single().let { it.method to it.path })
        val sent = Json.parseToJsonElement(seen.single().body).jsonObject["permissions"]!!.jsonObject
        // As quatro flags vão, as desligadas inclusive (o PUT troca a entrada: o que falta vira falso), e a chave que o app não conhece volta.
        assertEquals(true, sent["read_channel"]!!.jsonPrimitive.boolean)
        assertEquals(false, sent["send_messages"]!!.jsonPrimitive.boolean)
        assertEquals(false, sent["delete_messages"]!!.jsonPrimitive.boolean)
        assertEquals(false, sent["connect_voice"]!!.jsonPrimitive.boolean)
        assertEquals("x", sent["futura"]!!.jsonPrimitive.content)
    }

    @Test
    fun tirarOCargoDoCanalUsaOCaminhoNoSingular() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.removeChannelRole("c1", "r1")
        assertEquals(HttpMethod.Delete to "/channels/c1/role/r1", seen.single().let { it.method to it.path })
    }

    // Cargos

    @Test
    fun listarCargosGuardaAsPermissoesComoVieram() = runTest {
        val api = api(mutableListOf()) {
            json("""{"roles":[{"id":"r1","name":"Mods","color":"#112233","permissions":{"manage_server":true,"futura":true}},{"id":"r2","name":"Sem cor","color":null}]}""")
        }

        val roles = api.roles()

        assertEquals(listOf("r1", "r2"), roles.map { it.id })
        assertEquals(JsonPrimitive(true), roles[0].permissions["futura"])
        assertNull(roles[1].color)
        assertTrue(roles[1].permissions.isEmpty())
    }

    @Test
    fun trocarUmCargoSempreMandaNomeCorEAsOitoPermissoes() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"r1","name":"Mods","color":"#112233","permissions":$permissions}""") }

        api.updateRole("r1", "Mods", "#112233", rolePermissionsJson(setOf(RoleFlag.ManageServer)))

        assertEquals(HttpMethod.Put to "/roles/r1", seen.single().let { it.method to it.path })
        assertEquals("""{"name":"Mods","color":"#112233","permissions":$permissions}""", seen.single().body)
    }

    @Test
    fun cargoSemCorNaoMandaACorMasMandaTodasAsPermissoesDesligadas() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"r1","name":"Nada"}""") }

        api.updateRole("r1", "Nada", null, rolePermissionsJson(emptySet()))

        val body = Json.parseToJsonElement(seen.single().body).jsonObject
        assertEquals(setOf("name", "permissions"), body.keys)
        val flags = body["permissions"]!!.jsonObject
        assertEquals(8, flags.size)
        assertTrue(flags.values.all { !it.jsonPrimitive.boolean })
    }

    @Test
    fun criarCargoPodeJaTrazerOsMembros() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"r9","name":"Novo"}""", HttpStatusCode.Created) }

        api.createRole("Novo", "#AABBCC", rolePermissionsJson(setOf(RoleFlag.PinMessage)), users = listOf("u1", "u2"))
        api.createRole("Outro", null, rolePermissionsJson(emptySet()))

        assertEquals(HttpMethod.Post to "/roles", seen.first().let { it.method to it.path })
        val first = Json.parseToJsonElement(seen[0].body).jsonObject
        assertEquals(listOf("u1", "u2"), first["users"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("#AABBCC", first["color"]!!.jsonPrimitive.content)
        assertFalse("users" in Json.parseToJsonElement(seen[1].body).jsonObject)
    }

    @Test
    fun excluirCargoPedeODeleteDoId() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.deleteRole("r1")
        assertEquals(HttpMethod.Delete to "/roles/r1", seen.single().let { it.method to it.path })
    }

    // Webhooks

    @Test
    fun listarWebhooksLeOsAtivos() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) {
            json("""{"webhooks":[{"id":"w1","channel_id":"c1","name":"Deploy","display_name":null,"created_by":"u1","created_at":"2026-01-01T00:00:00Z"}]}""")
        }

        val list = api.webhooks()

        assertEquals(HttpMethod.Get to "/webhooks", seen.single().let { it.method to it.path })
        assertEquals("Deploy", list.single().name)
        assertNull(list.single().displayName)
    }

    @Test
    fun criarWebhookLeOTokenENaoOMostraNoToString() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"w1","channel_id":"c1","name":"Deploy","created_by":"u1","created_at":"2026-01-01T00:00:00Z","token":"ab12cd34ef"}""", HttpStatusCode.Created) }

        val created = api.createWebhook("c1", "Deploy")

        assertEquals(HttpMethod.Post to "/webhooks", seen.single().let { it.method to it.path })
        assertEquals("""{"channel_id":"c1","name":"Deploy"}""", seen.single().body)
        assertEquals("ab12cd34ef", created.token)
        assertEquals("w1", created.id)
        assertFalse("ab12cd34ef" in created.toString())
        assertEquals("https://papo.test/webhooks/w1/messages", api.webhookUrl("w1"))
    }

    @Test
    fun respostaDeWebhookQueNaoDecodificaNaoVazaOToken() = runTest {
        val api = api(mutableListOf()) { json("""{"id":"w1","channel_id":"c1","token":"ab12cd34ef","created_at":""", HttpStatusCode.Created) }

        val error = assertFailsWith<IllegalStateException> { api.createWebhook("c1", "Deploy") }

        assertFalse("ab12cd34ef" in (error.message ?: ""))
    }

    @Test
    fun editarWebhookSoMandaOQueMudou() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"w1","channel_id":"c1","name":"Deploy"}""") }

        api.updateWebhook("w1", displayName = "Bot")
        api.updateWebhook("w1", displayName = "")
        api.updateWebhook("w1", avatar = ImageChange.Remove)
        api.updateWebhook("w1", avatar = ImageChange.Replace("AAEC", "PNG"))
        api.updateWebhook("w1")

        assertTrue(seen.all { it.method == HttpMethod.Patch && it.path == "/webhooks/w1" })
        assertEquals(
            listOf(
                """{"display_name":"Bot"}""",
                """{"display_name":""}""",
                """{"avatar":""}""",
                """{"avatar":"AAEC","avatar_format":"PNG"}""",
                """{}""",
            ),
            seen.map { it.body },
        )
    }

    @Test
    fun revogarWebhookPedeODeleteDoId() = runTest {
        val seen = mutableListOf<Seen>()
        api(seen) { respond("", HttpStatusCode.NoContent) }.deleteWebhook("w1")
        assertEquals(HttpMethod.Delete to "/webhooks/w1", seen.single().let { it.method to it.path })
    }

    // Auditoria

    @Test
    fun auditoriaSemFiltroNaoMandaParametro() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"logs":[],"has_more":false}""") }

        val page = api.auditLogs()

        assertEquals(HttpMethod.Get to "/admin/audit-logs", seen.single().let { it.method to it.path })
        assertEquals("", seen.single().query)
        assertTrue(page.logs.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun auditoriaMandaCadaFiltroEOCursorSoComLastId() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) {
            json(
                """{"logs":[{"id":"a1","actor_username":"ana","action":"emoji.create","entity_type":"emoji","target_user_id":null,""" +
                    """"metadata":{"name":"parrot","n":2},"created_at":"2026-01-01T00:00:00Z"}],"has_more":true}""",
            )
        }

        val page = api.auditLogs(
            AuditQuery(
                action = "emoji.create", actorId = "u1", entityType = "emoji", since = "2026-01-01T00:00:00Z",
                until = "2026-01-02T00:00:00Z", lastId = "a0", ascending = true,
            ),
        )

        assertEquals(
            "action=emoji.create&actor_id=u1&entity_type=emoji&since=2026-01-01T00%3A00%3A00Z&until=2026-01-02T00%3A00%3A00Z&last_id=a0&order=asc",
            seen.single().query,
        )
        assertTrue(page.hasMore)
        assertEquals("ana", page.logs.single().actorUsername)
        assertEquals("parrot", page.logs.single().metadata["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun auditoriaIgnoraFiltroEmBranco() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"logs":[],"has_more":false}""") }

        api.auditLogs(AuditQuery(action = " ", actorId = "", lastId = null))

        assertEquals("", seen.single().query)
    }

    // Servidor

    @Test
    fun editarOServidorSoMandaOQueMudou() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"s1","name":"Novo","public":true,"member_count":3,"channel_count":2,"role_count":1}""") }

        val server = api.patchServer(name = "Novo")
        api.patchServer(public = true)
        api.patchServer(icon = ImageChange.Remove)
        api.patchServer(icon = ImageChange.Replace("AAEC", "WEBP"))
        api.patchServer(public = false, password = "Segredo#1")

        assertTrue(seen.all { it.method == HttpMethod.Patch && it.path == "/server" })
        assertEquals(
            listOf(
                """{"name":"Novo"}""",
                """{"public":true}""",
                """{"icon_blob":""}""",
                """{"icon_blob":"AAEC","icon_format":"WEBP"}""",
                """{"password":"Segredo#1","public":false}""",
            ),
            seen.map { it.body },
        )
        assertEquals("Novo", server.name)
        assertEquals(3, server.memberCount)
    }

    @Test
    fun tornarOServidorPrivadoManda_public_false_mesmo_sendo_o_padrao_do_booleano() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("""{"id":"s1","name":"S","public":false}""") }

        api.patchServer(public = false, password = "Abcdef#1")

        assertTrue(""""public":false""" in seen.single().body)
    }

    @Test
    fun editarOServidorSemNadaNemSai() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json("{}") }

        assertFailsWith<IllegalArgumentException> { api.patchServer() }

        assertTrue(seen.isEmpty())
    }

    // Falhas

    @Test
    fun erroDoServidorViraApiExceptionComOStatusEOTipo() = runTest {
        val api = api(mutableListOf()) { json(problem(HttpStatusCode.Conflict, "emoji-name-taken"), HttpStatusCode.Conflict) }

        val error = assertFailsWith<ApiException> { api.createEmoji("a", "PNG", byteArrayOf(1)) }

        assertEquals(409, error.status)
        assertEquals("https://papo.test/errors/emoji-name-taken", error.type)
    }

    @Test
    fun limiteDeTaxaEUmPedidoSoEJamaisRepete() = runTest {
        val seen = mutableListOf<Seen>()
        val api = api(seen) { json(problem(HttpStatusCode.TooManyRequests, "rate-limited"), HttpStatusCode.TooManyRequests) }

        val errors = listOf(
            assertFailsWith<ApiException> { api.setBanned("u2", true) },
            assertFailsWith<ApiException> { api.deleteChannel("c1") },
            assertFailsWith<ApiException> { api.createRole("a", null, JsonObject(emptyMap())) },
        )

        assertTrue(errors.all { it.status == 429 })
        // Um pedido por chamada: nada de repetir depois do 429 (regra 15).
        assertEquals(3, seen.size)
    }

    @Test
    fun erroDoServidorNaoEscondeOStatusDeQuemNaoTemPermissao() = runTest {
        val api = api(mutableListOf()) { json(problem(HttpStatusCode.Forbidden, "forbidden"), HttpStatusCode.Forbidden) }

        assertTrue(assertFailsWith<ApiException> { api.webhooks() }.isForbidden)
    }
}
