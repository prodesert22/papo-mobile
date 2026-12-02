package chat.papo.mobile

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelGrant
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.MAX_SHARED_TEXT
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.RoleFlags
import chat.papo.mobile.chat.ShareGroup
import chat.papo.mobile.chat.ShareSource
import chat.papo.mobile.chat.SwitchKind
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.filterShareGroups
import chat.papo.mobile.chat.shareGroups
import chat.papo.mobile.chat.sharedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Os destinos de um compartilhamento: quais conversas entram, em que ordem, agrupadas por conta, e a busca. */
class ShareTargetsTest {
    private val me = "eu"

    private fun channel(id: String, position: Int, type: ChannelType = ChannelType.Text, parent: String? = null, name: String = id) =
        Channel(id, name, type, position, null, parent, null, null, null, null, null, null)

    private fun dm(id: String, user: String, at: String?) = Dm(id, user, null, null, at, 0)

    private fun user(id: String, username: String, nickname: String? = null) = User(id, username, nickname, null, null, false, null, 0)

    /** O dono conhecido (outro), um cargo "membro" para mim, com ou sem anexo, e as entradas de cada canal. */
    private fun permissions(attach: Boolean = true, grants: Map<String, List<ChannelGrant>> = emptyMap()) = PermissionSnapshot(
        ownerId = "dono",
        ownerKnown = true,
        roles = mapOf("membro" to RoleFlags(if (attach) setOf(RoleFlag.SendAttachment) else emptySet())),
        userRoles = mapOf(me to setOf("membro")),
        usersComplete = true,
        grants = grants,
    )

    private fun grant(read: Boolean, send: Boolean) = listOf(ChannelGrant("membro", read = read, send = send, delete = false, voice = true))

    private val channels = listOf(
        channel("geral", 2),
        channel("solto", 1),
        channel("cat", 3, ChannelType.Category, name = "Categoria"),
        channel("voz", 4, ChannelType.Voice, parent = "cat"),
        channel("avisos", 5, parent = "cat"),
        channel("oculto", 6, parent = "cat"),
    )

    private val grants = mapOf(
        "geral" to emptyList(),
        "solto" to emptyList(),
        "voz" to emptyList(),
        "avisos" to grant(read = true, send = false),
        "oculto" to grant(read = false, send = false),
    )

    private val users = mapOf(
        "u-lia" to user("u-lia", "lia", "Lia Prado"),
        "u-teo" to user("u-teo", "teo"),
    )

    private fun source(
        accountId: String = "conta-a",
        label: String = "Servidor Alfa",
        attach: Boolean = true,
        channels: List<Channel> = this.channels,
        dms: List<Dm> = listOf(dm("dm-teo", "u-teo", "2026-01-01T10:00:00Z"), dm("dm-lia", "u-lia", "2026-01-02T10:00:00Z")),
    ) = ShareSource(accountId, label, "eu @ $label", me, channels, permissions(attach, grants), dms, users)

    @Test
    fun canaisNaOrdemDaListaSoOndeDaParaEnviar() {
        val group = shareGroups(listOf(source()), withFiles = false).single()

        // Soltos antes das categorias; sem a categoria, sem o canal só de leitura e sem o que não se lê.
        assertEquals(listOf("solto", "geral", "voz"), group.channels.map { it.channelId })
        assertEquals(listOf(SwitchKind.Text, SwitchKind.Text, SwitchKind.Voice), group.channels.map { it.kind })
    }

    @Test
    fun comArquivosOsCanaisSemAnexoSaemMasAsConversasDiretasFicam() {
        val group = shareGroups(listOf(source(attach = false)), withFiles = true).single()

        assertTrue(group.channels.isEmpty())
        assertEquals(listOf("dm-lia", "dm-teo"), group.dms.map { it.channelId })
    }

    @Test
    fun soTextoIgnoraAPermissaoDeAnexo() {
        val group = shareGroups(listOf(source(attach = false)), withFiles = false).single()

        assertEquals(listOf("solto", "geral", "voz"), group.channels.map { it.channelId })
    }

    @Test
    fun permissaoDesconhecidaOfereceOCanal() {
        val unknown = ShareSource("conta-a", "Alfa", "eu @ alfa", me, channels, PermissionSnapshot.EMPTY, emptyList(), users)

        val group = shareGroups(listOf(unknown), withFiles = true).single()

        assertEquals(listOf("solto", "geral", "voz", "avisos", "oculto"), group.channels.map { it.channelId })
    }

    @Test
    fun conversasDiretasDaMaisRecenteComNomeEUsuario() {
        val dms = listOf(dm("dm-teo", "u-teo", null), dm("dm-lia", "u-lia", "2026-01-02T10:00:00Z"), dm("dm-x", "u-sumiu", "2026-01-01T10:00:00Z"))

        val group = shareGroups(listOf(source(dms = dms)), withFiles = false).single()

        assertEquals(listOf("dm-lia", "dm-x", "dm-teo"), group.dms.map { it.channelId })
        assertEquals(listOf("Lia Prado", "?", "teo"), group.dms.map { it.name })
        assertEquals(listOf("lia", null, "teo"), group.dms.map { it.username })
        assertTrue(group.dms.all { it.kind == SwitchKind.Dm })
    }

    @Test
    fun umGrupoPorContaNaOrdemDasContasEContaSemDestinoSai() {
        val vazia = source(accountId = "conta-c", label = "Gama", channels = emptyList(), dms = emptyList())

        val groups = shareGroups(listOf(source(), source(accountId = "conta-b", label = "Beta"), vazia), withFiles = false)

        assertEquals(listOf("conta-a", "conta-b"), groups.map { it.accountId })
        // O mesmo id de canal em duas contas são duas conversas.
        val keys = groups.flatMap { it.channels + it.dms }.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(groups[1].channels.all { it.accountId == "conta-b" })
    }

    // Busca e filtro

    private val groups: List<ShareGroup> = shareGroups(
        listOf(source(), source(accountId = "conta-b", label = "Beta Jogos")),
        withFiles = false,
    )

    @Test
    fun consultaVaziaDevolveTudo() {
        assertEquals(groups, filterShareGroups(groups, "  "))
    }

    @Test
    fun nomeDoServidorMostraAContaInteira() {
        val found = filterShareGroups(groups, "jogos")

        assertEquals(listOf("conta-b"), found.map { it.accountId })
        assertEquals(groups[1], found.single())
    }

    @Test
    fun canalPeloNomeSemAcentoEmTodasAsContas() {
        val renamed = groups.map { g -> g.copy(channels = g.channels.map { if (it.channelId == "geral") it.copy(name = "Geral Ação") else it }) }

        val found = filterShareGroups(renamed, "acao")

        assertEquals(listOf("conta-a", "conta-b"), found.map { it.accountId })
        assertTrue(found.all { g -> g.channels.map { it.channelId } == listOf("geral") && g.dms.isEmpty() })
    }

    @Test
    fun conversaDiretaPeloNomeOuPeloUsuario() {
        assertEquals(listOf("dm-lia"), filterShareGroups(groups, "prado").first().dms.map { it.channelId })
        assertEquals(listOf("dm-teo"), filterShareGroups(groups, "teo").first().dms.map { it.channelId })
        assertTrue(filterShareGroups(groups, "teo").first().channels.isEmpty())
    }

    @Test
    fun filtroDeServidorDeixaSoAConta() {
        val found = filterShareGroups(groups, "", accountId = "conta-b")

        assertEquals(listOf("conta-b"), found.map { it.accountId })
        assertTrue(filterShareGroups(groups, "jogos", accountId = "conta-a").isEmpty())
    }

    @Test
    fun nadaCasaDevolveVazio() {
        assertTrue(filterShareGroups(groups, "zzz").isEmpty())
    }

    // Texto compartilhado

    @Test
    fun textoSemEspacosNasPontasENuloQuandoVazio() {
        assertEquals("https://open.spotify.com/track/abc", sharedText("  https://open.spotify.com/track/abc \n"))
        assertNull(sharedText(" \n\t "))
        assertNull(sharedText(null))
    }

    @Test
    fun textoGrandeECortado() {
        val text = sharedText("a".repeat(MAX_SHARED_TEXT + 10))

        assertEquals(MAX_SHARED_TEXT, text?.length)
    }
}
