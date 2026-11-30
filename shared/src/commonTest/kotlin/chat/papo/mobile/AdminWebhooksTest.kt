package chat.papo.mobile

import chat.papo.mobile.admin.AvatarDraft
import chat.papo.mobile.admin.NewWebhookForm
import chat.papo.mobile.admin.PreparedAvatar
import chat.papo.mobile.admin.WEBHOOK_DISPLAY_NAME_MAX
import chat.papo.mobile.admin.WEBHOOK_NAME_MAX
import chat.papo.mobile.admin.WebhookEditForm
import chat.papo.mobile.admin.WebhookNameProblem
import chat.papo.mobile.admin.toListed
import chat.papo.mobile.admin.webhookChannels
import chat.papo.mobile.admin.webhookNameProblem
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.data.api.CreatedWebhookDto
import chat.papo.mobile.data.api.WebhookDto
import chat.papo.mobile.media.ReducedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** As regras do formulário de webhook: nome, canais que servem, o que a edição manda e o que a criação devolve sem o token. */
class AdminWebhooksTest {
    private fun channel(id: String, type: ChannelType, position: Int) =
        Channel(id, "canal-$id", type, position, null, null, null, null, null, null, null, null)

    private fun webhook(displayName: String? = null) = WebhookDto("w1", "c1", "Alertas", displayName)

    private fun avatar() = PreparedAvatar(ReducedImage(byteArrayOf(1), "image/png", 512, 512, animated = false), "PNG")

    // Nome

    @Test
    fun nomeVazioOuSoDeEspacosEVazio() {
        assertEquals(WebhookNameProblem.Empty, webhookNameProblem(""))
        assertEquals(WebhookNameProblem.Empty, webhookNameProblem("   "))
    }

    @Test
    fun nomeNoLimiteServeEUmAMaisNao() {
        assertNull(webhookNameProblem("a".repeat(WEBHOOK_NAME_MAX)))
        assertEquals(WebhookNameProblem.TooLong, webhookNameProblem("a".repeat(WEBHOOK_NAME_MAX + 1)))
    }

    @Test
    fun oLimiteContaCaracteresENaoUnidadesDoUtf16() {
        // Um emoji fora do plano básico ocupa dois `Char`s: 80 deles são 80 caracteres, como o servidor conta.
        assertNull(webhookNameProblem("😀".repeat(WEBHOOK_NAME_MAX)))
        assertEquals(WebhookNameProblem.TooLong, webhookNameProblem("😀".repeat(WEBHOOK_NAME_MAX + 1)))
    }

    @Test
    fun osEspacosDasPontasNaoContamNoLimite() {
        assertNull(webhookNameProblem("  " + "a".repeat(WEBHOOK_NAME_MAX) + "  "))
    }

    // Canais

    @Test
    fun soCanaisDeTextoEDeVozServemNaOrdemDoServidor() {
        val channels = listOf(
            channel("v", ChannelType.Voice, 4),
            channel("cat", ChannelType.Category, 1),
            channel("b", ChannelType.Text, 3),
            channel("a", ChannelType.Text, 2),
        )

        assertEquals(listOf("a", "b", "v"), webhookChannels(channels).map { it.id })
    }

    @Test
    fun semCanaisNaoHaOndeCriar() {
        assertTrue(webhookChannels(emptyList()).isEmpty())
        assertTrue(webhookChannels(listOf(channel("cat", ChannelType.Category, 1))).isEmpty())
    }

    // Formulário de criação

    @Test
    fun criarPedeNomeValidoEUmCanal() {
        assertFalse(NewWebhookForm().canCreate)
        assertFalse(NewWebhookForm(name = "Deploy").canCreate)
        assertFalse(NewWebhookForm(channelId = "c1").canCreate)
        assertFalse(NewWebhookForm(name = "  ", channelId = "c1").canCreate)
        assertFalse(NewWebhookForm(name = "a".repeat(81), channelId = "c1").canCreate)
        assertTrue(NewWebhookForm(name = " Deploy ", channelId = "c1").canCreate)
    }

    @Test
    fun oNomeSaiSemOsEspacosDasPontas() {
        assertEquals("Deploy", NewWebhookForm(name = "  Deploy ").trimmedName)
    }

    // Formulário de edição

    @Test
    fun editarComecaDoNomeDeExibicaoAtualESemMudanca() {
        val form = WebhookEditForm(webhook(displayName = "Alertinha"))

        assertEquals("Alertinha", form.displayName)
        assertNull(form.displayNameChange)
        assertFalse(form.hasChanges)
        assertFalse(form.canSave)
    }

    @Test
    fun semNomeDeExibicaoOCampoComecaVazioESemMudanca() {
        val form = WebhookEditForm(webhook(displayName = null))

        assertEquals("", form.displayName)
        assertNull(form.displayNameChange)
    }

    @Test
    fun nomeDeExibicaoNovoVaiSemOsEspacosDasPontas() {
        val form = WebhookEditForm(webhook(displayName = "Alertinha")).copy(displayName = "  Outro ")

        assertEquals("Outro", form.displayNameChange)
        assertTrue(form.canSave)
    }

    @Test
    fun nomeDeExibicaoApagadoVaiVazioParaVoltarAoNomeDoWebhook() {
        val form = WebhookEditForm(webhook(displayName = "Alertinha")).copy(displayName = "   ")

        assertEquals("", form.displayNameChange)
        assertTrue(form.canSave)
    }

    @Test
    fun nomeDeExibicaoLongoDemaisNaoSalva() {
        val form = WebhookEditForm(webhook()).copy(displayName = "a".repeat(WEBHOOK_DISPLAY_NAME_MAX + 1))

        assertTrue(form.displayNameTooLong)
        assertFalse(form.canSave)
        assertFalse(form.copy(displayName = "a".repeat(WEBHOOK_DISPLAY_NAME_MAX)).displayNameTooLong)
    }

    @Test
    fun soOAvatarMudadoJaSalva() {
        val base = WebhookEditForm(webhook())

        assertTrue(base.copy(avatar = AvatarDraft.Remove).canSave)
        assertTrue(base.copy(avatar = AvatarDraft.Picked(avatar())).canSave)
        assertFalse(base.copy(avatar = AvatarDraft.Keep).canSave)
    }

    @Test
    fun comAImagemSendoPreparadaNaoSalva() {
        assertFalse(WebhookEditForm(webhook()).copy(avatar = AvatarDraft.Remove, preparing = true).canSave)
    }

    // Criado

    @Test
    fun oWebhookDaListaVemDaCriacaoSemOToken() {
        val created = CreatedWebhookDto("w9", "c1", "Deploy", "Deployzinho", "u1", "2026-03-01T00:00:00Z", token = "SEGREDO-123")

        val listed = created.toListed()

        assertEquals(WebhookDto("w9", "c1", "Deploy", "Deployzinho", "u1", "2026-03-01T00:00:00Z", null), listed)
        assertFalse(listed.toString().contains("SEGREDO-123"))
    }

    @Test
    fun oTextoDaCriacaoNaoMostraOToken() {
        val created = CreatedWebhookDto("w9", "c1", "Deploy", token = "SEGREDO-123")

        assertFalse(created.toString().contains("SEGREDO-123"))
    }
}
