package chat.papo.mobile.ui

import chat.papo.mobile.ui.settings.KlipyKeyScreen
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import chat.papo.mobile.AppGraph
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.Account
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.LastRead
import chat.papo.mobile.chat.NotificationOpenRequests
import chat.papo.mobile.chat.NotificationPermissionPrompt
import chat.papo.mobile.chat.OpenConversation
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.ShareRequests
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.media.AudioTrack
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.wiped_body
import chat.papo.mobile.resources.wiped_title
import chat.papo.mobile.security.AppLock
import chat.papo.mobile.security.LockState
import chat.papo.mobile.ui.addserver.AddServerScreen
import chat.papo.mobile.ui.addserver.AddServerViewModel
import chat.papo.mobile.ui.admin.ServerAdminScreen
import chat.papo.mobile.ui.call.CallBar
import chat.papo.mobile.ui.call.CallScreen
import chat.papo.mobile.ui.call.PipOverlay
import chat.papo.mobile.ui.call.joinedVoiceChannel
import chat.papo.mobile.ui.chat.LocalAppChatBackground
import chat.papo.mobile.ui.chat.messageDisplayOf
import chat.papo.mobile.ui.chat.LocalMessageDisplay
import chat.papo.mobile.ui.chat.ChannelListPane
import chat.papo.mobile.ui.chat.ChatScreen
import chat.papo.mobile.ui.chat.ChatViewModel
import chat.papo.mobile.ui.chat.EmbedEditorScreen
import chat.papo.mobile.ui.chat.EmbedEditorViewModel
import chat.papo.mobile.ui.chat.MessageTarget
import chat.papo.mobile.ui.chat.LocalCameraInCall
import chat.papo.mobile.ui.chat.LocalVoiceRecording
import chat.papo.mobile.ui.components.LocalIoDispatcher
import chat.papo.mobile.ui.components.AudioBar
import chat.papo.mobile.ui.components.ExternalUriHandler
import chat.papo.mobile.ui.components.LocalAudioPlayback
import chat.papo.mobile.ui.components.LocalAutoDownload
import chat.papo.mobile.ui.components.LocalDoubleTap
import chat.papo.mobile.ui.components.LocalNotificationPermission
import chat.papo.mobile.ui.settings.AccountPrefsScreen
import chat.papo.mobile.ui.settings.DoubleTapScreen
import chat.papo.mobile.ui.settings.LocalAppLanguage
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.NotificationPermissionExplainer
import chat.papo.mobile.ui.components.PlatformUi
import chat.papo.mobile.ui.home.ConversationPanelHost
import chat.papo.mobile.ui.home.ConversationPanelState
import chat.papo.mobile.ui.home.HomeScreen
import chat.papo.mobile.ui.home.ParkedChat
import chat.papo.mobile.ui.home.ParkedChatStores
import chat.papo.mobile.ui.home.StartupInput
import chat.papo.mobile.ui.home.StartupOpening
import chat.papo.mobile.ui.home.rememberConversationPanelState
import chat.papo.mobile.ui.home.step
import chat.papo.mobile.ui.lock.LockScreen
import chat.papo.mobile.ui.members.MembersDrawer
import chat.papo.mobile.ui.profile.EditProfileScreen
import chat.papo.mobile.ui.profile.EditProfileViewModel
import chat.papo.mobile.ui.profile.ProfileScreen
import chat.papo.mobile.ui.profile.ProfileViewModel
import chat.papo.mobile.ui.search.SearchScreen
import chat.papo.mobile.ui.search.SearchViewModel
import chat.papo.mobile.ui.share.ShareTargetScreen
import chat.papo.mobile.ui.share.ShareTargetViewModel
import chat.papo.mobile.ui.notifications.AccountNotificationsScreen
import chat.papo.mobile.ui.notifications.InboxScreen
import chat.papo.mobile.ui.notifications.InboxViewModel
import chat.papo.mobile.ui.about.AboutScreen
import chat.papo.mobile.ui.about.LicensesScreen
import chat.papo.mobile.ui.channel.ChannelSettingsScreen
import chat.papo.mobile.ui.channel.ChannelSettingsViewModel
import chat.papo.mobile.ui.settings.AccountLocalScreen
import chat.papo.mobile.ui.settings.BackgroundNotificationsScreen
import chat.papo.mobile.ui.settings.DeviceDataScreen
import chat.papo.mobile.ui.settings.DevicesScreen
import chat.papo.mobile.ui.settings.SecurityScreen
import chat.papo.mobile.ui.settings.ServerInfoScreen
import chat.papo.mobile.ui.settings.SettingsNavigation
import chat.papo.mobile.ui.settings.SettingsScreen
import chat.papo.mobile.ui.settings.SettingsPage
import chat.papo.mobile.ui.settings.UpdatesScreen
import chat.papo.mobile.ui.settings.appearance.AppearanceScreen
import chat.papo.mobile.ui.settings.appearance.ServerThemeScreen
import chat.papo.mobile.ui.settings.BlockedUsersScreen
import chat.papo.mobile.ui.settings.BlockedUsersViewModel
import chat.papo.mobile.ui.settings.ChangePasswordScreen
import chat.papo.mobile.ui.settings.ChangePasswordViewModel
import chat.papo.mobile.ui.switcher.QuickSwitcherScreen
import chat.papo.mobile.ui.switcher.QuickSwitcherViewModel
import chat.papo.mobile.ui.theme.AccountTheme
import chat.papo.mobile.ui.theme.PapoTheme
import chat.papo.mobile.ui.update.UpdatePopup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource

/** O deslize de uma tela que entra ou sai sozinha (um toque, o botão de voltar). */
private val ScreenSlide = tween<IntOffset>(durationMillis = 300, easing = FastOutSlowInEasing)

@Serializable
private data object HomeRoute

@Serializable
private data class AddServerRoute(val address: String? = null, val username: String? = null)

/**
 * As configurações: as do app, ou, com [serverTab], as do servidor da conta [accountId] (sem a conta, as do app).
 */
@Serializable
private data class SettingsRoute(val accountId: String? = null, val serverTab: Boolean = false)

/** Tema do app: modo (inclusive OLED), predefinição, cores e prévia. */
@Serializable
private data object AppearanceRoute

/** O tema só do servidor da conta [accountId]: o do app ou um próprio. */
@Serializable
private data class ServerThemeRoute(val accountId: String)

/** As preferências que o servidor guarda da conta [accountId]: tema, notificações e mensagens. */
@Serializable
private data class AccountPrefsRoute(val accountId: String)

/** Bloqueio, capturas de tela e conteúdo das notificações. */
@Serializable
private data object SecurityRoute

/** A opção das notificações em segundo plano, sem push. */
@Serializable
private data object BackgroundNotificationsRoute

/** O que fica guardado neste aparelho e como. */
@Serializable
private data object DeviceDataRoute

/** O que o toque duplo numa mensagem faz. */
@Serializable
private data object DoubleTapRoute

/** A chave da KLIPY da própria pessoa, para os GIFs e figurinhas. */
@Serializable
private data object KlipyKeyRoute

/** Apelido e cor da conta [accountId] neste aparelho. */
@Serializable
private data class AccountLocalRoute(val accountId: String)

/** Os aparelhos conectados à conta [accountId]. */
@Serializable
private data class DevicesRoute(val accountId: String)

/** O servidor da conta [accountId]: nome, dono, contagens. */
@Serializable
private data class ServerInfoRoute(val accountId: String)

/**
 * A administração do servidor da conta [accountId], aberta na aba [area] (o nome de uma [AdminArea]: o nome e não o enum, para
 * a rota não depender de como a navegação guarda enums). Um nome desconhecido abre na primeira aba.
 */
@Serializable
private data class ServerAdminRoute(val accountId: String, val area: String)

private fun ServerAdminRoute(accountId: String, area: AdminArea) = ServerAdminRoute(accountId, area.name)

/** Atualizações: os avisos de versão nova, quando lembrar dela e as notas da nova e da instalada. */
@Serializable
private data object UpdatesRoute

/** Sobre o Papo Mobile: versão, links do projeto, licença. */
@Serializable
private data object AboutRoute

/** As licenças das bibliotecas e dos recursos que vão no app. */
@Serializable
private data object LicensesRoute

/** Configurações do canal [channelId] da conta [accountId] (nome e descrição); só para quem tem `manage_channels`. */
@Serializable
private data class ChannelSettingsRoute(val accountId: String, val channelId: String)

/**
 * O editor de embed da conversa [channelId] da conta [accountId]. [storeKey] é a chave do armazém da conversa
 * ([ParkedChatStores.keyOf]): o editor usa o ViewModel dela para enviar e guarda o próprio formulário nele.
 */
@Serializable
private data class EmbedEditorRoute(val accountId: String, val channelId: String, val storeKey: String)

@Serializable
private data object CallRoute

/** Busca na conta; [channelId] já abre com o filtro daquela conversa. */
@Serializable
private data class SearchRoute(val accountId: String, val channelId: String? = null)

/** Perfil de [userId], um usuário da conta [accountId]. */
@Serializable
private data class ProfileRoute(val accountId: String, val userId: String)

/** Os usuários que a conta [accountId] bloqueou. */
@Serializable
private data class BlockedRoute(val accountId: String)

/** As notificações da conta [accountId]: nível, supressão, silêncio e sincronização. */
@Serializable
private data class NotificationsRoute(val accountId: String)

/** A caixa de notificações (menções, respostas, mensagens diretas) da conta [accountId]. */
@Serializable
private data class InboxRoute(val accountId: String)

/** A troca da senha da conta [accountId]. */
@Serializable
private data class PasswordRoute(val accountId: String)

/** Edição do próprio perfil da conta [accountId]. */
@Serializable
private data class EditProfileRoute(val accountId: String)

/** Troca rápida entre as conversas de todas as contas; [accountId] e [channelId] são a conversa de onde veio, se houve. */
@Serializable
private data class SwitcherRoute(val accountId: String? = null, val channelId: String? = null)

/** Para onde vai o que outro aplicativo compartilhou com o Papo ([chat.papo.mobile.chat.ShareRequests.pending]). */
@Serializable
private data object ShareRoute

/** A conversa do áudio [track], aberta na mensagem dele. */
private fun parkedChatOf(track: AudioTrack) = ParkedChat(track.channelId, MessageTarget(track.messageId, track.messageAtIso))

@Composable
fun PapoApp(graph: AppGraph, platformUi: PlatformUi) {
    val state by graph.lock.state.collectAsStateWithLifecycle()
    val wiped by graph.lock.dataWasWiped.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { graph.lock.start() }
    // Fica fora da tela principal para sobreviver a girar o aparelho; é esvaziado ao travar.
    val chatStores = viewModel { ParkedChatStores() }

    // Todo link que o Compose abre passa pelo filtro da regra 6 (só http e https), por `platformUi.openExternalUrl`.
    val uriHandler = remember(platformUi) { ExternalUriHandler(platformUi::openExternalUrl) }
    CompositionLocalProvider(
        LocalPlatformUi provides platformUi,
        LocalNotificationPermission provides graph.notificationPermission,
        LocalAppLanguage provides graph.language,
        LocalUriHandler provides uriHandler,
        LocalAutoDownload provides graph.autoDownload,
        LocalDoubleTap provides graph.doubleTap,
        LocalIoDispatcher provides graph.ioDispatcher,
    ) {
      // ---- 0.9.0 · trilha B: tema global ----
      val globalTheme by graph.theme.spec.collectAsStateWithLifecycle()
      PapoTheme(globalTheme) {
      // ---- fim da trilha B ----
        when (val current = state) {
            LockState.Starting -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
            is LockState.Locked -> {
                // Nada de uma conversa fica em memória com o app travado; ao destravar a lista aparece.
                LaunchedEffect(Unit) { chatStores.clear() }
                LockScreen(graph.lock, current)
            }
            is LockState.Unlocked -> {
                val session = current.session as AppSession
                CompositionLocalProvider(
                    LocalAudioPlayback provides session.audio,
                    LocalVoiceRecording provides session.voiceRecording,
                    LocalCameraInCall provides session.calls.cameraOn,
                ) {
                    // Na janela flutuante só a imagem da chamada cabe: ela cobre o app, que segue montado por baixo (a pilha de
                    // telas e o que se digitava ficam como estavam para quando a pessoa voltar).
                    val inPip by graph.inPip.collectAsStateWithLifecycle()
                    Box(Modifier.fillMaxSize()) {
                        // ---- 0.9.0 · trilha B: tema da conta ativa ----
                        AccountTheme(session, globalTheme) {
                            Unlocked(graph, session, graph.lock, graph.appVersion, chatStores, graph.notificationPrompt, graph.notificationOpens)
                        }
                        // ---- fim da trilha B ----
                        if (inPip) PipOverlay(session)
                    }
                }
            }
        }
        if (wiped) {
            AlertDialog(
                onDismissRequest = graph.lock::dismissWipedNotice,
                title = { Text(stringResource(Res.string.wiped_title)) },
                text = { Text(stringResource(Res.string.wiped_body)) },
                confirmButton = {
                    TextButton(onClick = graph.lock::dismissWipedNotice) { Text(stringResource(Res.string.action_close)) }
                },
            )
        }
      }
    }
}

@Composable
private fun Unlocked(
    graph: AppGraph,
    session: AppSession,
    lock: AppLock,
    appVersion: String,
    chatStores: ParkedChatStores,
    notificationPrompt: NotificationPermissionPrompt?,
    notificationOpens: NotificationOpenRequests,
) {
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val loaded by session.accounts.loaded.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    // A conversa de cada conta e o painel dela ficam acima da navegação: o perfil ou a busca por cima da tela principal
    // não os perdem, e girar o aparelho os guarda.
    val panel = rememberConversationPanelState()
    // Há uma chave da KLIPY (a da compilação ou a da pessoa): as abas de GIFs e figurinhas aparecem assim que ela é salva.
    val klipyOn by graph.klipy.available.collectAsStateWithLifecycle()

    if (!loaded) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
        return
    }

    // Qualquer toque conta como atividade: é o que tira o usuário do "ausente" automático do servidor.
    val activityScope = rememberCoroutineScope()
    val activity = Modifier.pointerInput(session) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            activityScope.launch {
                session.accounts.sessionMap.value.values.forEach { runCatching { it.chat.notifyActivity() } }
            }
        }
    }

    // Mostra a conversa [chat] da conta [accountId] no painel da tela principal, saindo das telas que estavam por cima dela.
    // A conta da conversa passa a ser a ativa; ao fechar o painel se chega na lista dela.
    val openChat = { accountId: String, chat: ParkedChat ->
        session.accounts.select(accountId)
        navController.popBackStack(HomeRoute, inclusive = false)
        panel.open(accountId, chat)
    }
    OpenFromNotification(notificationOpens, accounts, session.accounts::pushTargetAccount, openChat)
    ShowShareTargets(graph.shares, hasAccounts = accounts.isNotEmpty(), navController)
    OpenTopChatOnStart(session, panel, navController, openChat)
    ReopenChatOnReturn(session, panel, navController, openChat)
    // Só com uma conta: sem ela ainda não há do que avisar, e a primeira tela é a de entrar no servidor.
    if (notificationPrompt != null && accounts.isNotEmpty()) NotificationPermissionExplainer(notificationPrompt)
    graph.updater?.let { updater ->
        val inCall by session.busy.collectAsStateWithLifecycle()
        val inPip by graph.inPip.collectAsStateWithLifecycle()
        val explaining = notificationPrompt?.explaining?.collectAsStateWithLifecycle()?.value == true
        val entry by navController.currentBackStackEntryAsState()
        UpdatePopup(
            updates = graph.updates,
            updater = updater,
            installedVersion = appVersion,
            inCall = inCall,
            // Sozinho, só por cima da tela principal, e não junto da explicação das notificações.
            canPrompt = accounts.isNotEmpty() && !inPip && !explaining && entry?.destination?.hasRoute<HomeRoute>() == true,
            shown = !inPip,
        )
    }

    // Uma tela nova entra deslizando da borda direita por cima da anterior, que fica parada embaixo, e sai pelo mesmo
    // caminho. No gesto de voltar nada se mexe enquanto o dedo está na tela: a saída só desliza depois que a volta é
    // confirmada (o app não usa o gesto previsivo do Android, ver `enableOnBackInvokedCallback` no manifesto).
    NavHost(
        navController,
        startDestination = HomeRoute,
        modifier = activity,
        enterTransition = { slideInHorizontally(ScreenSlide) { it } },
        exitTransition = { ExitTransition.KeepUntilTransitionsFinished },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { slideOutHorizontally(ScreenSlide) { it } },
    ) {
        composable<HomeRoute> {
            if (accounts.isEmpty()) {
                // Sem contas, a tela inicial é o próprio fluxo de entrar num servidor.
                val vm = viewModel(key = "first-server") { AddServerViewModel(session.accounts, null, null) }
                AddServerScreen(vm, canLeave = false, onLeave = {}, onDone = {})
            } else {
                val activeId by session.accounts.activeId.collectAsStateWithLifecycle()
                val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
                val chats = panel.chats
                // Conta que saiu leva a conversa; armazém de conversa que já não é a última de uma conta, o ViewModel dela.
                LaunchedEffect(sessions) { panel.retain(sessions.keys) }
                SideEffect { chatStores.retain(ParkedChatStores.liveKeys(chats, sessions)) }
                // A conta que a tela principal mostra é a mesma que ela escolhe; a conversa estacionada é a dela.
                val selected = accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()
                val selectedSession = selected?.let { sessions[it.id] }
                val parked = selected?.let { chats[it.id] }?.takeIf { selectedSession != null }
                RememberLastChat(selectedSession, parked?.channelId)
                ConversationPanelHost(
                    panel = panel,
                    parked = parked,
                    home = {
                        HomeScreen(
                            session = session,
                            onAddServer = { navController.navigate(AddServerRoute()) },
                            onReauthenticate = { navController.navigate(AddServerRoute(it.server.value, it.username)) },
                            onAccountSettings = { navController.navigate(SettingsRoute(it.id, serverTab = true)) },
                            onSearch = { navController.navigate(SearchRoute(it.id)) },
                            onInbox = { navController.navigate(InboxRoute(it.id)) },
                            onEditProfile = { navController.navigate(EditProfileRoute(it.id)) },
                            onAccountNotifications = { navController.navigate(NotificationsRoute(it.id)) },
                            onSwitch = { navController.navigate(SwitcherRoute()) },
                            onAppSettings = { navController.navigate(SettingsRoute()) },
                            updates = graph.updates,
                            onOpenUpdate = graph.updater?.let { it::open },
                            content = { account ->
                                sessions[account.id]?.let { accountSession ->
                                    Column {
                                        CallBar(session) { navController.navigate(CallRoute) }
                                        AudioBar(onOpen = { openChat(it.accountId, parkedChatOf(it)) })
                                        ChannelListPane(
                                            session = accountSession,
                                            openId = panel.chats[account.id]?.channelId,
                                            callChannelId = joinedVoiceChannel(session, account.id),
                                            onOpen = { channelId -> panel.open(account.id, ParkedChat(channelId)) },
                                            onJoinVoice = { channelId ->
                                                session.calls.join(accountSession, channelId)
                                                navController.navigate(CallRoute)
                                            },
                                            onOpenChannelSettings = { channelId ->
                                                navController.navigate(ChannelSettingsRoute(account.id, channelId))
                                            },
                                            onDmClosed = { dmId -> panel.forget(account.id, dmId) },
                                        )
                                    }
                                }
                            },
                        )
                    },
                    chat = { chat, active ->
                        if (selected != null && selectedSession != null) {
                            ParkedChatContent(session, selected.id, selectedSession, chat, active, chatStores, panel, navController, openChat, graph.shares, graph.klipy.takeIf { klipyOn })
                        }
                    },
                )
            }
        }
        composable<AddServerRoute> { entry ->
            val route = entry.toRoute<AddServerRoute>()
            val vm = viewModel { AddServerViewModel(session.accounts, route.address, route.username) }
            // Entrar num servidor não é de conta nenhuma: o tema é sempre o do app, mesmo sobre uma conta com tema próprio.
            val appTheme by graph.theme.spec.collectAsStateWithLifecycle()
            PapoTheme(appTheme) {
                AddServerScreen(
                    viewModel = vm,
                    canLeave = true,
                    onLeave = { navController.popBackStack() },
                    onDone = { navController.popBackStack(HomeRoute, inclusive = false) },
                )
            }
        }
        composable<ProfileRoute> { entry ->
            val route = entry.toRoute<ProfileRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: o perfil lido por uma sessão nunca aparece em outra.
                val vm = viewModel(key = "profile/${route.accountId}/${route.userId}/${accountSession.hashCode()}") {
                    ProfileViewModel(accountSession, route.userId)
                }
                ProfileScreen(
                    session = accountSession,
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    // Veio desta conversa (o título da conversa direta leva ao perfil) ou da lista: ela abre no painel.
                    onOpenChat = { channelId -> openChat(route.accountId, ParkedChat(channelId)) },
                    onEdit = { navController.navigate(EditProfileRoute(route.accountId)) },
                )
            }
        }
        composable<EditProfileRoute> { entry ->
            val route = entry.toRoute<EditProfileRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                val reducer = LocalPlatformUi.current.imageReducer
                val io = LocalIoDispatcher.current
                // A sessão entra na chave: o que se edita numa sessão nunca vai para outra.
                val vm = viewModel(key = "edit-profile/${route.accountId}/${accountSession.hashCode()}") {
                    EditProfileViewModel(accountSession, reducer, io)
                }
                EditProfileScreen(accountSession, vm, onBack = { navController.popBackStack() })
            }
        }
        composable<SearchRoute> { entry ->
            val route = entry.toRoute<SearchRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: os resultados de uma sessão nunca aparecem em outra.
                val vm = viewModel(key = "search/${route.accountId}/${route.channelId}/${accountSession.hashCode()}") {
                    SearchViewModel(accountSession, route.channelId)
                }
                SearchScreen(
                    session = accountSession,
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onOpen = { hit -> openChat(route.accountId, ParkedChat(hit.channelId, MessageTarget(hit.id, hit.createdAtIso))) },
                )
            }
        }
        composable<CallRoute> {
            CallScreen(
                session,
                // Volta a quem abriu a chamada: a lista de conversas ou o chat do canal de voz.
                onBack = { navController.popBackStack(CallRoute, inclusive = true) },
                onOpenChat = { accountId, channelId -> openChat(accountId, ParkedChat(channelId)) },
            )
        }
        // ---- 0.9.0 · trilha A: configurações e segurança (só a trilha A muda estes blocos) ----
        composable<SettingsRoute> { entry ->
            val route = entry.toRoute<SettingsRoute>()
            // A conta pedida, se ainda existe; senão a aba Servidor não tem o que mostrar.
            val accountId = route.accountId?.takeIf { id -> accounts.any { it.id == id } }
            val appTheme by graph.theme.spec.collectAsStateWithLifecycle()
            SettingsScreen(
                session = session,
                appVersion = appVersion,
                appTheme = appTheme,
                updates = graph.updates,
                background = graph.background,
                accountId = accountId,
                page = if (route.serverTab) SettingsPage.Server else SettingsPage.App,
                klipy = graph.klipy,
                nav = SettingsNavigation(
                    back = { navController.popBackStack() },
                    appearance = { navController.navigate(AppearanceRoute) },
                    security = { navController.navigate(SecurityRoute) },
                    backgroundNotifications = { navController.navigate(BackgroundNotificationsRoute) },
                    deviceData = { navController.navigate(DeviceDataRoute) },
                    doubleTap = { navController.navigate(DoubleTapRoute) },
                    gifs = { navController.navigate(KlipyKeyRoute) },
                    updates = { navController.navigate(UpdatesRoute) },
                    about = { navController.navigate(AboutRoute) },
                    editProfile = { navController.navigate(EditProfileRoute(it)) },
                    accountLocal = { navController.navigate(AccountLocalRoute(it)) },
                    serverTheme = { navController.navigate(ServerThemeRoute(it)) },
                    accountPrefs = { navController.navigate(AccountPrefsRoute(it)) },
                    notifications = { navController.navigate(NotificationsRoute(it)) },
                    blocked = { navController.navigate(BlockedRoute(it)) },
                    password = { navController.navigate(PasswordRoute(it)) },
                    devices = { navController.navigate(DevicesRoute(it)) },
                    serverInfo = { navController.navigate(ServerInfoRoute(it)) },
                    serverAdmin = { id, area -> navController.navigate(ServerAdminRoute(id, area)) },
                ),
            )
        }
        composable<SecurityRoute> {
            SecurityScreen(lock, graph.notificationPrivacy, graph.background, onBack = { navController.popBackStack() })
        }
        composable<BackgroundNotificationsRoute> {
            // Sem o serviço na plataforma a opção não existe e esta rota nunca é aberta.
            graph.background?.let { background ->
                BackgroundNotificationsScreen(
                    background,
                    graph.batteryExemption,
                    graph.notificationPermission,
                    lock,
                    onBack = { navController.popBackStack() },
                )
            }
        }
        composable<DeviceDataRoute> {
            DeviceDataScreen(graph.autoDownload, onBack = { navController.popBackStack() })
        }
        composable<DoubleTapRoute> {
            DoubleTapScreen(graph.doubleTap, session, onBack = { navController.popBackStack() })
        }
        composable<KlipyKeyRoute> {
            session.klipyKey?.let { store -> KlipyKeyScreen(store, graph.klipy, onBack = { navController.popBackStack() }) }
        }
        composable<AccountLocalRoute> { entry ->
            val route = entry.toRoute<AccountLocalRoute>()
            AccountLocalScreen(session, route.accountId, onBack = { navController.popBackStack() })
        }
        composable<DevicesRoute> { entry ->
            val route = entry.toRoute<DevicesRoute>()
            DevicesScreen(session, route.accountId, onBack = { navController.popBackStack() })
        }
        composable<ServerInfoRoute> { entry ->
            val route = entry.toRoute<ServerInfoRoute>()
            ServerInfoScreen(
                session,
                route.accountId,
                onBack = { navController.popBackStack() },
                onAdmin = { area -> navController.navigate(ServerAdminRoute(route.accountId, area)) },
            )
        }
        composable<ServerAdminRoute> { entry ->
            val route = entry.toRoute<ServerAdminRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: a aba aberta numa sessão nunca passa para outra conta.
                key(accountSession) {
                    val area = AdminArea.entries.firstOrNull { it.name == route.area } ?: AdminArea.entries.first()
                    ServerAdminScreen(
                        accountSession,
                        session.accounts,
                        area,
                        onBack = { navController.popBackStack() },
                        // As sessões acabaram: a tela principal mostra a conta como expirada e leva ao "Entrar de novo".
                        onSessionEnded = { navController.popBackStack(HomeRoute, inclusive = false) },
                        onOpenChannelSettings = { channelId -> navController.navigate(ChannelSettingsRoute(route.accountId, channelId)) },
                    )
                }
            }
        }
        // ---- fim da trilha A ----

        // ---- 0.9.0 · trilha B: tema (só a trilha B muda estes blocos) ----
        composable<AppearanceRoute> {
            AppearanceScreen(graph.theme, session.chatBackground, onBack = { navController.popBackStack() })
        }
        composable<ServerThemeRoute> { entry ->
            val route = entry.toRoute<ServerThemeRoute>()
            ServerThemeScreen(session, route.accountId, graph.theme, onBack = { navController.popBackStack() })
        }
        composable<AccountPrefsRoute> { entry ->
            val route = entry.toRoute<AccountPrefsRoute>()
            AccountPrefsScreen(session, route.accountId, onBack = { navController.popBackStack() })
        }
        // ---- fim da trilha B ----

        // ---- 0.9.0 · item 14: sobre e licenças (onda 2: Sobre da trilha A, Licenças da trilha D) ----
        composable<UpdatesRoute> {
            UpdatesScreen(graph.updates, graph.updater, appVersion, graph::readInstalledNotes, onBack = { navController.popBackStack() })
        }
        composable<AboutRoute> {
            AboutScreen(
                graph.build,
                onLicenses = { navController.navigate(LicensesRoute) },
                onBack = { navController.popBackStack() },
            )
        }
        composable<LicensesRoute> {
            LicensesScreen(readDefinitions = graph::readLibraryDefinitions, onBack = { navController.popBackStack() })
        }
        // ---- fim do item 14 ----

        // ---- 0.9.0 · trilha D: configurações do canal (só a trilha D muda este bloco) ----
        composable<ChannelSettingsRoute> { entry ->
            val route = entry.toRoute<ChannelSettingsRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                val vm = viewModel(key = "channel-settings/${route.accountId}/${route.channelId}/${accountSession.hashCode()}") {
                    ChannelSettingsViewModel(accountSession.chat, accountSession.userId, route.channelId)
                }
                ChannelSettingsScreen(accountSession, vm, onBack = { navController.popBackStack() })
            }
        }
        // ---- fim da trilha D ----

        composable<EmbedEditorRoute> { entry ->
            val route = entry.toRoute<EmbedEditorRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // Os dois ViewModels moram no armazém da conversa (o mesmo da tela de onde se veio), que o bloqueio esvazia.
                val owner = remember(chatStores, route.storeKey) { chatStores.owner(route.storeKey) }
                val chatViewModel = viewModel(viewModelStoreOwner = owner, key = route.storeKey) {
                    ChatViewModel(accountSession, route.channelId, null, session.voiceRecording)
                }
                val editor = viewModel(viewModelStoreOwner = owner, key = "${route.storeKey}/embed") { EmbedEditorViewModel() }
                EmbedEditorScreen(accountSession, chatViewModel, editor, onBack = { navController.popBackStack() })
            }
        }

        composable<NotificationsRoute> { entry ->
            val route = entry.toRoute<NotificationsRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                AccountNotificationsScreen(accountSession.notificationPrefs, onBack = { navController.popBackStack() })
            }
        }
        composable<InboxRoute> { entry ->
            val route = entry.toRoute<InboxRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: o que uma caixa mostra nunca aparece em outra conta.
                val vm = viewModel(key = "inbox/${route.accountId}/${accountSession.hashCode()}") { InboxViewModel(accountSession) }
                InboxScreen(
                    session = accountSession,
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onOpenSettings = { navController.navigate(NotificationsRoute(route.accountId)) },
                    onOpen = { channelId, target -> openChat(route.accountId, ParkedChat(channelId, target)) },
                )
            }
        }
        composable<PasswordRoute> { entry ->
            val route = entry.toRoute<PasswordRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: nada de uma troca de senha passa para outra conta.
                val vm = viewModel(key = "password/${route.accountId}/${accountSession.hashCode()}") {
                    ChangePasswordViewModel(accountSession, endSession = { session.accounts.endSession(route.accountId) })
                }
                ChangePasswordScreen(
                    vm,
                    onBack = { navController.popBackStack() },
                    // A sessão acabou: a tela principal mostra a conta como expirada e leva ao "Entrar de novo".
                    onDone = { navController.popBackStack(HomeRoute, inclusive = false) },
                )
            }
        }
        composable<BlockedRoute> { entry ->
            val route = entry.toRoute<BlockedRoute>()
            val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
            val accountSession = sessions[route.accountId]
            if (accountSession == null) {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            } else {
                // A sessão entra na chave: a lista de uma conta nunca aparece em outra.
                val vm = viewModel(key = "blocked/${route.accountId}/${accountSession.hashCode()}") { BlockedUsersViewModel(accountSession.blocks) }
                BlockedUsersScreen(accountSession, vm, onBack = { navController.popBackStack() })
            }
        }
        composable<SwitcherRoute> { entry ->
            val route = entry.toRoute<SwitcherRoute>()
            val open = if (route.accountId != null && route.channelId != null) OpenConversation(route.accountId, route.channelId) else null
            val vm = viewModel(key = "switcher/${route.accountId}/${route.channelId}") { QuickSwitcherViewModel(session.accounts, open) }
            QuickSwitcherScreen(
                viewModel = vm,
                accounts = accounts,
                onBack = { navController.popBackStack() },
                onOpen = { target -> openChat(target.accountId, ParkedChat(target.channelId)) },
            )
        }
        composable<ShareRoute> {
            val pending by graph.shares.pending.collectAsStateWithLifecycle()
            val share = pending
            if (share == null) {
                // Atendido ou trocado por nada: a tela sai (só ela, se ainda estiver na pilha).
                LaunchedEffect(Unit) { navController.popBackStack(ShareRoute, inclusive = true) }
            } else {
                // Com arquivos, os canais onde o anexo foi negado ficam de fora: a chave separa os dois casos.
                val vm = viewModel(key = "share/${share.hasFiles}") { ShareTargetViewModel(session.accounts, share.hasFiles) }
                ShareTargetScreen(
                    viewModel = vm,
                    accounts = accounts,
                    share = share,
                    onCancel = {
                        graph.shares.discard(share)
                        navController.popBackStack(ShareRoute, inclusive = true)
                    },
                    onPick = { target ->
                        graph.shares.deliver(share, target.accountId, target.channelId)
                        openChat(target.accountId, ParkedChat(target.channelId))
                    },
                )
            }
        }
    }
}

/**
 * Mostra a escolha de destino quando outro aplicativo compartilha algo com o Papo, por cima da tela que estiver aberta. O
 * pedido espera aqui até o app estar destravado e haver uma conta (sem conta a tela é a de entrar num servidor).
 *
 * Enquanto ele não for atendido nem descartado, a escolha volta sempre que outra coisa a tira da pilha: a abertura automática
 * da conversa ao abrir ou destravar o app (que pode decidir no mesmo quadro em que a escolha abriu) e o toque numa notificação
 * voltam a pilha à tela principal. Por isso a pilha é observada, e não só o estado da composição, que pode nem ver a escolha
 * entrar e sair.
 */
@Composable
private fun ShowShareTargets(shares: ShareRequests, hasAccounts: Boolean, navController: NavHostController) {
    val pending by shares.pending.collectAsStateWithLifecycle()
    val share = pending ?: return
    if (!hasAccounts) return
    LaunchedEffect(share) {
        // A pilha só muda depois de o grafo existir; quem atende ou desiste tira o pedido antes de sair da tela.
        navController.currentBackStackEntryFlow.collect { entry ->
            if (shares.pending.value === share && !entry.destination.hasRoute<ShareRoute>()) {
                navController.navigate(ShareRoute) { launchSingleTop = true }
            }
        }
    }
}

/**
 * Atende o toque numa notificação: abre a conversa pedida, na mensagem se o pedido a trouxe, pelo mesmo [openChat] dos
 * outros pedidos de abrir conversa. O pedido espera aqui até o app estar destravado e as contas carregadas. Se a conta
 * não existe (saiu depois da notificação), o pedido é descartado sem abrir nada. Vem antes da abertura automática: a
 * conversa estacionada por ele a faz desistir de abrir o canal do topo.
 *
 * Um pedido sem conta é o de um push que o Android mostrou sozinho: [pushTarget] diz qual conta tem a conversa, e sem
 * nenhuma o app só fica aberto.
 */
@Composable
private fun OpenFromNotification(
    requests: NotificationOpenRequests,
    accounts: List<Account>,
    pushTarget: suspend (conversationId: String) -> String?,
    openChat: (accountId: String, chat: ParkedChat) -> Unit,
) {
    val request by requests.pending.collectAsStateWithLifecycle()
    val current = request ?: return
    LaunchedEffect(current) {
        val accountId = current.accountId ?: pushTarget(current.conversationId)
        if (accountId != null && accounts.any { it.id == accountId }) {
            val target = current.target?.let { MessageTarget(it.messageId, it.createdAt, it.approximate) }
            openChat(accountId, ParkedChat(current.conversationId, target))
        }
        requests.consume(current)
    }
}

/** Os valores de uma conta sem sessão para a abertura automática: nenhum canal ou conversa, nada sincronizado, nada gravado. */
private val NoChannels: StateFlow<List<Channel>> = MutableStateFlow(emptyList())
private val NoDms: StateFlow<List<Dm>> = MutableStateFlow(emptyList())
private val NoAccess: StateFlow<PermissionSnapshot> = MutableStateFlow(PermissionSnapshot())
private val NotSynced: StateFlow<Boolean> = MutableStateFlow(false)
private val NoLast: StateFlow<LastRead> = MutableStateFlow(LastRead.Loading)

/** Grava [channelId] como a última conversa de [account] sempre que o painel passa a mostrar outra nela. */
@Composable
private fun RememberLastChat(account: AccountSession?, channelId: String?) {
    if (account == null || channelId == null) return
    LaunchedEffect(account, channelId) { account.lastConversation.save(channelId) }
}

/**
 * Ao abrir o app, ou destravá-lo, abre no painel a última conversa que a conta selecionada abriu nele, se ela ainda a abre,
 * ou o canal de texto mais ao topo, pelo mesmo [openChat] dos outros pedidos de abrir conversa. A decisão (qual conversa,
 * quando, uma vez só) é de [StartupOpening]; aqui só se juntam as entradas dela. Resolvida a abertura, não observa mais nada.
 *
 * A conta é a `activeId`, que depois de carregar é a de uma conta gravada ou nula: a lista de contas pode chegar um instante
 * depois, e uma conta ainda sem sessão só espera.
 */
@Composable
private fun OpenTopChatOnStart(
    session: AppSession,
    panel: ConversationPanelState,
    navController: NavHostController,
    openChat: (accountId: String, chat: ParkedChat) -> Unit,
) {
    if (panel.startup == StartupOpening.Done) return
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val activeId by session.accounts.activeId.collectAsStateWithLifecycle()
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val entry by navController.currentBackStackEntryAsState()
    // Antes de a navegação montar o grafo não se sabe que tela está por cima: espera o próximo quadro.
    if (entry == null) return
    // A mesma conta que a tela principal mostra: a selecionada ou, sem seleção válida, a primeira.
    val shownId = (accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull())?.id
    val shown = shownId?.let { sessions[it] }
    val chat = shown?.chat
    val channels by (chat?.visibleChannels ?: NoChannels).collectAsStateWithLifecycle()
    val dms by (chat?.dms ?: NoDms).collectAsStateWithLifecycle()
    val access by (chat?.access ?: NoAccess).collectAsStateWithLifecycle()
    val last by (shown?.lastConversation?.state ?: NoLast).collectAsStateWithLifecycle()
    // Os canais do servidor bastam: esperar todos os usuários (várias páginas num servidor grande) atrasaria a abertura, e
    // uma falha no meio deles a impediria.
    val synced by (chat?.channelsSynced ?: NotSynced).collectAsStateWithLifecycle()

    val step = panel.startup.step(
        StartupInput(
            accountId = shownId,
            sessionExpired = accounts.firstOrNull { it.id == shownId }?.sessionExpired == true,
            hasParkedChat = shownId?.let { panel.chats[it] } != null,
            // A tela principal é a raiz da navegação: sem tela anterior a ela, nada está por cima.
            onHome = navController.previousBackStackEntry == null,
            synced = synced,
            channels = channels,
            last = last,
            openableIds = readableChannels(channels, access, shown?.userId.orEmpty()).mapTo(HashSet()) { it.id } + dms.map { it.id },
        ),
    )
    LaunchedEffect(step) {
        panel.startup = step.next
        val channelId = step.open ?: return@LaunchedEffect
        shownId?.let { openChat(it, ParkedChat(channelId)) }
    }
}

/**
 * Voltar ao app (do segundo plano, de outro app, da tela apagada) com a lista de canais à vista é abrir o app de novo: a
 * conversa da conta volta ao painel — a que estava estacionada nele, ou, sem ela, o canal de texto do topo (pela mesma
 * abertura de [OpenTopChatOnStart]). Quem volta numa conversa, ou noutra tela (busca, configurações, chamada), fica onde
 * estava. Girar o aparelho recria a composição sem passar por aqui: só conta a volta depois de uma parada vista por ela.
 */
@Composable
private fun ReopenChatOnReturn(
    session: AppSession,
    panel: ConversationPanelState,
    navController: NavHostController,
    openChat: (accountId: String, chat: ParkedChat) -> Unit,
) {
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val activeId by session.accounts.activeId.collectAsStateWithLifecycle()
    val shownId = (accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull())?.id
    // O efeito vive a composição inteira: lê a conta e o `openChat` de agora, não os do primeiro quadro (quando as contas
    // ainda carregavam e a conta mostrada podia ser outra, ou nenhuma).
    val currentShownId by rememberUpdatedState(shownId)
    val currentOpenChat by rememberUpdatedState(openChat)
    var stopped by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        if (stopped) {
            stopped = false
            val onHome = navController.previousBackStackEntry == null
            val account = currentShownId
            if (onHome && panel.isClosed && account != null) {
                val parked = panel.chats[account]
                if (parked != null) currentOpenChat(account, parked) else panel.startup = StartupOpening.Fresh
            }
        }
        onStopOrDispose { stopped = true }
    }
}

/**
 * A conversa do painel: o ViewModel dela, a tela e a gaveta de membros por cima. Uma conversa por vez, e cada uma na
 * própria composição ([key]): o que uma tem (a rolagem, o campo, a mídia aberta) não passa à seguinte.
 */
@Composable
private fun ParkedChatContent(
    session: AppSession,
    accountId: String,
    accountSession: AccountSession,
    chat: ParkedChat,
    active: Boolean,
    stores: ParkedChatStores,
    panel: ConversationPanelState,
    navController: NavHostController,
    openChat: (accountId: String, chat: ParkedChat) -> Unit,
    shares: ShareRequests,
    klipy: KlipyClient?,
) {
    val storeKey = ParkedChatStores.keyOf(accountId, chat, accountSession)
    key(storeKey) {
        // O ViewModel mora no armazém da conversa, que sobrevive a girar o aparelho e sai quando ela deixa de ser a última da conta.
        val owner = remember(stores, storeKey) { stores.owner(storeKey) }
        val vm = viewModel(viewModelStoreOwner = owner, key = storeKey) { ChatViewModel(accountSession, chat.channelId, chat.target, session.voiceRecording) }
        // O mesmo destino pedido de novo (o toque noutra notificação da mesma mensagem) não recria a conversa: ela mesma volta à mensagem.
        val again = panel.repeat
        LaunchedEffect(again) {
            if (again == null || again.accountId != accountId || again.chat != chat) return@LaunchedEffect
            chat.target?.let(vm::showMessage)
            panel.consumeRepeat(again)
        }
        // O que outro aplicativo compartilhou para esta conversa vai para o compositor dela; só esta conversa o pega.
        val delivered by shares.delivered.collectAsStateWithLifecycle()
        LaunchedEffect(delivered) {
            if (delivered != null) shares.take(accountId, chat.channelId)?.let(vm::receiveShare)
        }
        val openProfile = { userId: String ->
            navController.navigate(ProfileRoute(accountId, userId)) { launchSingleTop = true }
        }
        // A gaveta fica dentro da conversa: o voltar do sistema a fecha antes de fechar o painel.
        val members = rememberDrawerState(DrawerValue.Closed)
        val membersScope = rememberCoroutineScope()
        // Como as mensagens desta conta aparecem: o que o servidor guarda das preferências dela.
        val accountConfig by accountSession.settings.config.collectAsStateWithLifecycle()
        val display = remember(accountConfig.display) { messageDisplayOf(accountConfig.display) }
        MembersDrawer(session = accountSession, channelId = chat.channelId, state = members, onOpenProfile = openProfile) {
          CompositionLocalProvider(LocalMessageDisplay provides display, LocalAppChatBackground provides session.chatBackground.state) {
            ChatScreen(
                session = accountSession,
                viewModel = vm,
                onBack = panel::close,
                onSearch = { navController.navigate(SearchRoute(accountId, chat.channelId)) },
                onSwitch = { navController.navigate(SwitcherRoute(accountId, chat.channelId)) },
                onOpenAudio = { track ->
                    // O áudio é desta mesma conversa: a lista rola até a mensagem, sem abrir outra cópia da conversa.
                    if (track.accountId == accountId && track.channelId == chat.channelId) {
                        vm.showMessage(MessageTarget(track.messageId, track.messageAtIso))
                    } else {
                        openChat(track.accountId, parkedChatOf(track))
                    }
                },
                onJoinCall = if (session.calls.supported) {
                    {
                        session.calls.join(accountSession, chat.channelId)
                        navController.navigate(CallRoute) { launchSingleTop = true }
                    }
                } else {
                    null
                },
                onOpenProfile = openProfile,
                onOpenMembers = { membersScope.launch { members.open() } },
                onOpenChannelSettings = { navController.navigate(ChannelSettingsRoute(accountId, chat.channelId)) },
                onOpenEmbedEditor = { navController.navigate(EmbedEditorRoute(accountId, chat.channelId, storeKey)) },
                klipy = klipy,
                active = active,
            )
          }
        }
    }
}
