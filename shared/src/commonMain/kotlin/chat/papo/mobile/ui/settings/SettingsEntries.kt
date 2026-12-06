package chat.papo.mobile.ui.settings

/** Os itens da aba Aplicativo, na ordem em que aparecem. */
enum class AppEntry { Appearance, Language, DoubleTap, Gifs, Security, AndroidNotifications, BackgroundNotifications, DeviceData, Updates, About }

/** Os itens da aba Servidor, na ordem em que aparecem. */
enum class ServerEntry { Profile, AccountLocal, ServerTheme, AccountPrefs, Notifications, Blocked, Password, Devices, ServerInfo, Administration, SignOut, Delete }

/** A tela que vale: a do servidor só com uma conta (a pedida pode ter saído); senão a do app. */
fun settingsPage(requested: SettingsPage, accountId: String?): SettingsPage =
    if (requested == SettingsPage.Server && accountId != null) SettingsPage.Server else SettingsPage.App

/**
 * [systemSettings]: a plataforma sabe abrir as configurações de notificação do sistema; sem isso o item não faz sentido.
 * [backgroundNotifications]: a plataforma tem o serviço das notificações em segundo plano; sem ele a opção não existe.
 * [language]: a plataforma deixa escolher o idioma do app; sem isso o item não existe.
 */
fun appEntries(systemSettings: Boolean, backgroundNotifications: Boolean = false, language: Boolean = false, gifs: Boolean = false): List<AppEntry> = buildList {
    add(AppEntry.Appearance)
    if (language) add(AppEntry.Language)
    add(AppEntry.DoubleTap)
    if (gifs) add(AppEntry.Gifs)
    add(AppEntry.Security)
    if (systemSettings) add(AppEntry.AndroidNotifications)
    if (backgroundNotifications) add(AppEntry.BackgroundNotifications)
    add(AppEntry.DeviceData)
    add(AppEntry.Updates)
    add(AppEntry.About)
}

/**
 * Os itens da conta. Perfil, tema do servidor e notificações vivem no banco da sessão: sem [hasSession] (conta expirada)
 * não há o que mostrar. Bloqueados, senha e aparelhos são chamadas ao servidor: com a sessão [expired] não valem, nem a
 * administração. [administers] é ter ao menos uma área de administração (`adminAreas` não vazia); sem ela a entrada some.
 * "Sair" deixa o servidor na lista e "Apagar" o tira dela; da conta de que a pessoa já saiu ([signedOut]) só se pode apagar.
 */
fun serverEntries(hasSession: Boolean, expired: Boolean, administers: Boolean = false, signedOut: Boolean = false): List<ServerEntry> = buildList {
    if (hasSession) add(ServerEntry.Profile)
    add(ServerEntry.AccountLocal)
    if (hasSession) add(ServerEntry.ServerTheme)
    // As preferências guardadas no servidor: sem sessão não há o que ler; com ela expirada, o envio é recusado.
    if (hasSession && !expired) add(ServerEntry.AccountPrefs)
    if (hasSession) add(ServerEntry.Notifications)
    if (!expired) {
        add(ServerEntry.Blocked)
        add(ServerEntry.Password)
        add(ServerEntry.Devices)
    }
    add(ServerEntry.ServerInfo)
    if (hasSession && !expired && administers) add(ServerEntry.Administration)
    if (!signedOut) add(ServerEntry.SignOut)
    add(ServerEntry.Delete)
}
