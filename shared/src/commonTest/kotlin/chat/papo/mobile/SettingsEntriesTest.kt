package chat.papo.mobile

import chat.papo.mobile.ui.settings.AppEntry
import chat.papo.mobile.ui.settings.ServerEntry
import chat.papo.mobile.ui.settings.SettingsPage
import chat.papo.mobile.ui.settings.appEntries
import chat.papo.mobile.ui.settings.serverEntries
import chat.papo.mobile.ui.settings.settingsPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SettingsEntriesTest {
    @Test
    fun aEngrenagemAbreAsConfiguracoesDoApp() {
        assertEquals(SettingsPage.App, settingsPage(SettingsPage.App, null))
        assertEquals(SettingsPage.App, settingsPage(SettingsPage.App, "conta-1"))
    }

    @Test
    fun osTresPontosAbremAsConfiguracoesDoServidorDaConta() {
        assertEquals(SettingsPage.Server, settingsPage(SettingsPage.Server, "conta-1"))
    }

    @Test
    fun asDoServidorSemContaFicamAsDoApp() {
        assertEquals(SettingsPage.App, settingsPage(SettingsPage.Server, null))
    }

    @Test
    fun aAbaDoAplicativoTemTodosOsItensQuandoOSistemaAbreAsConfiguracoes() {
        assertEquals(
            listOf(
                AppEntry.Appearance,
                AppEntry.DoubleTap,
                AppEntry.Security,
                AppEntry.AndroidNotifications,
                AppEntry.DeviceData,
                AppEntry.Updates,
                AppEntry.About,
            ),
            appEntries(systemSettings = true),
        )
    }

    @Test
    fun aAbaDoAplicativoNaoTemNotificacoesDoAndroidSemSuporteDaPlataforma() {
        assertEquals(
            listOf(AppEntry.Appearance, AppEntry.DoubleTap, AppEntry.Security, AppEntry.DeviceData, AppEntry.Updates, AppEntry.About),
            appEntries(systemSettings = false),
        )
    }

    @Test
    fun comOServicoDoSegundoPlanoAAbaDoAplicativoOferecePertoDasNotificacoesDoAndroid() {
        assertEquals(
            listOf(
                AppEntry.Appearance,
                AppEntry.DoubleTap,
                AppEntry.Security,
                AppEntry.AndroidNotifications,
                AppEntry.BackgroundNotifications,
                AppEntry.DeviceData,
                AppEntry.Updates,
                AppEntry.About,
            ),
            appEntries(systemSettings = true, backgroundNotifications = true),
        )
    }

    @Test
    fun semOServicoDoSegundoPlanoAOpcaoNaoExiste() {
        assertFalse(AppEntry.BackgroundNotifications in appEntries(systemSettings = true, backgroundNotifications = false))
        assertFalse(AppEntry.BackgroundNotifications in appEntries(systemSettings = true))
    }

    @Test
    fun aAbaServidorDeUmaContaComSessaoTemTodosOsItensEMostraOSairPorUltimo() {
        assertEquals(
            listOf(
                ServerEntry.Profile,
                ServerEntry.AccountLocal,
                ServerEntry.ServerTheme,
                ServerEntry.AccountPrefs,
                ServerEntry.Notifications,
                ServerEntry.Blocked,
                ServerEntry.Password,
                ServerEntry.Devices,
                ServerEntry.ServerInfo,
                ServerEntry.SignOut,
                ServerEntry.Delete,
            ),
            serverEntries(hasSession = true, expired = false),
        )
    }

    @Test
    fun contaExpiradaSoTemOQueNaoPedeServidorNemBancoDaSessao() {
        assertEquals(
            listOf(ServerEntry.AccountLocal, ServerEntry.ServerInfo, ServerEntry.SignOut, ServerEntry.Delete),
            serverEntries(hasSession = false, expired = true),
        )
    }

    @Test
    fun quemAdministraVeAEntradaDaAdministracaoAntesDoSair() {
        assertEquals(
            listOf(
                ServerEntry.Profile,
                ServerEntry.AccountLocal,
                ServerEntry.ServerTheme,
                ServerEntry.AccountPrefs,
                ServerEntry.Notifications,
                ServerEntry.Blocked,
                ServerEntry.Password,
                ServerEntry.Devices,
                ServerEntry.ServerInfo,
                ServerEntry.Administration,
                ServerEntry.SignOut,
                ServerEntry.Delete,
            ),
            serverEntries(hasSession = true, expired = false, administers = true),
        )
    }

    @Test
    fun semAreaDeAdministracaoNaoHaEntrada() {
        assertFalse(ServerEntry.Administration in serverEntries(hasSession = true, expired = false, administers = false))
        assertFalse(ServerEntry.Administration in serverEntries(hasSession = true, expired = false))
    }

    @Test
    fun administracaoPedeSessaoAbertaENaoExpirada() {
        assertFalse(ServerEntry.Administration in serverEntries(hasSession = true, expired = true, administers = true))
        assertFalse(ServerEntry.Administration in serverEntries(hasSession = false, expired = false, administers = true))
    }

    @Test
    fun semSessaoAberta_mesmoSemExpirarNaoHaPerfilTemaNemNotificacoes() {
        assertEquals(
            listOf(
                ServerEntry.AccountLocal,
                ServerEntry.Blocked,
                ServerEntry.Password,
                ServerEntry.Devices,
                ServerEntry.ServerInfo,
                ServerEntry.SignOut,
                ServerEntry.Delete,
            ),
            serverEntries(hasSession = false, expired = false),
        )
    }

    @Test
    fun comSessaoAbertaEExpiradaFicamPerfilTemaENotificacoesMasNaoAsChamadasAoServidor() {
        assertEquals(
            listOf(
                ServerEntry.Profile,
                ServerEntry.AccountLocal,
                ServerEntry.ServerTheme,
                ServerEntry.Notifications,
                ServerEntry.ServerInfo,
                ServerEntry.SignOut,
                ServerEntry.Delete,
            ),
            serverEntries(hasSession = true, expired = true),
        )
    }

    @Test
    fun contaDeQueAPessoaSaiuSoPodeSerApagada() {
        assertEquals(
            listOf(ServerEntry.AccountLocal, ServerEntry.ServerInfo, ServerEntry.Delete),
            serverEntries(hasSession = false, expired = true, signedOut = true),
        )
    }

    @Test
    fun comABuscaDeGifsAAbaDoAplicativoTemAChaveDaKlipyDepoisDoToqueDuplo() {
        val entries = appEntries(systemSettings = false, gifs = true)
        assertEquals(AppEntry.Gifs, entries[entries.indexOf(AppEntry.DoubleTap) + 1])
    }
}
