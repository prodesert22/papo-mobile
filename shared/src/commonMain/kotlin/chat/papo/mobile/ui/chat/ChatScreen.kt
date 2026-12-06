package chat.papo.mobile.ui.chat

import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.EVERYONE_MENTION
import chat.papo.mobile.chat.EVERYONE_NAME
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiPickerModel
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyException
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.MAX_ATTACHMENTS
import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.Presence
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.authorCanEveryone
import chat.papo.mobile.chat.authorsByRecency
import chat.papo.mobile.chat.canManageChannels
import chat.papo.mobile.chat.completeMention
import chat.papo.mobile.chat.continuesGroup
import chat.papo.mobile.chat.doubleTapEmoji
import chat.papo.mobile.chat.emojiInsertText
import chat.papo.mobile.chat.emojiSuggestions
import chat.papo.mobile.chat.filterPinned
import chat.papo.mobile.chat.findEveryone
import chat.papo.mobile.chat.findMentions
import chat.papo.mobile.chat.isHighlightedFor
import chat.papo.mobile.chat.mentionQueryAt
import chat.papo.mobile.chat.newArrivals
import chat.papo.mobile.chat.offersEveryone
import chat.papo.mobile.chat.previewName
import chat.papo.mobile.chat.suggestMentions
import chat.papo.mobile.core.dayKey
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.ReactionSummaryDto
import chat.papo.mobile.media.AudioTrack
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.VoiceProblem
import chat.papo.mobile.media.VoiceRecording
import chat.papo.mobile.media.owner
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_back
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.channel_settings
import chat.papo.mobile.resources.channel_topic_open
import chat.papo.mobile.resources.channels_join_call
import chat.papo.mobile.resources.chat_editing
import chat.papo.mobile.resources.chat_emoji
import chat.papo.mobile.resources.chat_empty
import chat.papo.mobile.resources.chat_empty_read_only
import chat.papo.mobile.resources.chat_focus_missing
import chat.papo.mobile.resources.chat_go_to_latest
import chat.papo.mobile.resources.chat_history_start
import chat.papo.mobile.resources.chat_keyboard
import chat.papo.mobile.resources.chat_locating
import chat.papo.mobile.resources.chat_new_messages
import chat.papo.mobile.resources.chat_no_access
import chat.papo.mobile.resources.chat_offline_empty
import chat.papo.mobile.resources.chat_pinned
import chat.papo.mobile.resources.chat_pinned_empty
import chat.papo.mobile.resources.chat_pinned_filter
import chat.papo.mobile.resources.chat_pinned_no_match
import chat.papo.mobile.resources.chat_placeholder
import chat.papo.mobile.resources.chat_placeholder_dm
import chat.papo.mobile.resources.chat_read_only
import chat.papo.mobile.resources.chat_reply_continue
import chat.papo.mobile.resources.chat_reply_not_reached
import chat.papo.mobile.resources.chat_replying_to
import chat.papo.mobile.resources.chat_retry_connection
import chat.papo.mobile.resources.chat_search
import chat.papo.mobile.resources.chat_send
import chat.papo.mobile.resources.chat_today
import chat.papo.mobile.resources.chat_typing_many
import chat.papo.mobile.resources.chat_typing_one
import chat.papo.mobile.resources.chat_unknown_user
import chat.papo.mobile.resources.chat_viewing_older
import chat.papo.mobile.resources.chat_yesterday
import chat.papo.mobile.resources.members_open
import chat.papo.mobile.resources.mention_everyone_hint
import chat.papo.mobile.resources.msg_copy
import chat.papo.mobile.resources.msg_delete
import chat.papo.mobile.resources.msg_delete_body
import chat.papo.mobile.resources.msg_delete_title
import chat.papo.mobile.resources.msg_edit
import chat.papo.mobile.resources.msg_pin
import chat.papo.mobile.resources.msg_quick_react
import chat.papo.mobile.resources.msg_react_more
import chat.papo.mobile.resources.msg_reply
import chat.papo.mobile.resources.msg_save_video
import chat.papo.mobile.resources.msg_select
import chat.papo.mobile.resources.msg_share_video
import chat.papo.mobile.resources.msg_unpin
import chat.papo.mobile.resources.msg_view_reactions
import chat.papo.mobile.resources.viewer_save_failed
import chat.papo.mobile.resources.viewer_saved
import chat.papo.mobile.resources.viewer_share_failed
import chat.papo.mobile.resources.notif_more_options
import chat.papo.mobile.resources.notif_open
import chat.papo.mobile.resources.presence_away
import chat.papo.mobile.resources.presence_busy
import chat.papo.mobile.resources.presence_offline
import chat.papo.mobile.resources.presence_online
import chat.papo.mobile.resources.profile_open
import chat.papo.mobile.resources.switcher_title
import chat.papo.mobile.resources.voice_open_settings
import chat.papo.mobile.ui.home.LocalTwoPane
import chat.papo.mobile.ui.channel.ChannelTopicSheet
import chat.papo.mobile.ui.components.AppBadge
import chat.papo.mobile.ui.components.AudioBar
import chat.papo.mobile.ui.components.AuthorAvatar
import chat.papo.mobile.ui.components.LocalDoubleTap
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.emojiLabel
import chat.papo.mobile.ui.media.ChatTransfers
import chat.papo.mobile.ui.media.LocalChatTransfers
import chat.papo.mobile.ui.media.TransferPopup
import chat.papo.mobile.ui.media.saveAttachment
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.CompositionLocalProvider
import chat.papo.mobile.ui.media.shareAttachment
import chat.papo.mobile.ui.components.OfflineIcon
import chat.papo.mobile.ui.components.PapoDropdownMenu
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.UserAvatar
import chat.papo.mobile.ui.components.rememberOffline
import chat.papo.mobile.ui.components.text
import chat.papo.mobile.ui.media.InlineVideos
import chat.papo.mobile.ui.media.MediaViewer
import chat.papo.mobile.ui.media.PendingImageViewer
import chat.papo.mobile.ui.media.VideoHost
import chat.papo.mobile.ui.media.VideoViewer
import chat.papo.mobile.ui.media.ViewingMedia
import chat.papo.mobile.ui.media.YouTubeViewer
import chat.papo.mobile.ui.media.findOpenVideo
import chat.papo.mobile.ui.media.findOpenYouTube
import chat.papo.mobile.ui.notifications.ChannelNotificationSheet
import chat.papo.mobile.ui.notifications.DmNotificationSheet
import chat.papo.mobile.ui.settings.ConfirmDialog
import chat.papo.mobile.ui.theme.LocalPapoColors
import kotlin.math.max
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    session: AccountSession,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    /** Abre a troca rápida de conversa. */
    onSwitch: () -> Unit,
    /** Entra na chamada do canal de voz; null onde não há chamada. Só é oferecido em canal de voz. */
    onJoinCall: (() -> Unit)?,
    /** Leva à mensagem do áudio que a barra de áudio mostra (é a conversa desta tela ou outra). */
    onOpenAudio: (AudioTrack) -> Unit,
    /** Abre o perfil do usuário de id dado: o autor de uma mensagem ou, numa conversa direta, a outra pessoa. */
    onOpenProfile: (String) -> Unit,
    /** Abre a lista de membros do servidor. Só é oferecida em canal: numa conversa direta o título já leva ao perfil. */
    onOpenMembers: () -> Unit,
    /** Abre as configurações do canal (nome e descrição). Só se oferece a quem tem `manage_channels` ([canManageChannels]). */
    onOpenChannelSettings: () -> Unit = {},
    /** Abre o editor de embed (item **Embed** do clipe); sem ele o item não aparece. */
    onOpenEmbedEditor: (() -> Unit)? = null,
    /** A busca de GIFs e figurinhas da gaveta de emoji; null quando a compilação não tem a chave da KLIPY (as abas não aparecem). */
    klipy: KlipyClient? = null,
    /**
     * A conversa está à vista. Com o painel dela fechado (a lista de canais por cima), ela segue montada mas não é lida:
     * mensagens novas contam como não lidas, nada é marcado como lido e o vídeo que tocava para.
     */
    active: Boolean = true,
) {
    val chat = session.chat
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val users by chat.users.collectAsStateWithLifecycle()
    val channels by chat.channels.collectAsStateWithLifecycle()
    val dms by chat.dms.collectAsStateWithLifecycle()
    val presence by chat.presence.collectAsStateWithLifecycle()
    val typing by chat.typing.collectAsStateWithLifecycle()
    val pinnedIds by chat.pinned.collectAsStateWithLifecycle()
    val detachedChannels by chat.detached.collectAsStateWithLifecycle()
    // O que se sabe das permissões da conta (cargo do autor do `@everyone`) e o que a conversa permite (oferecê-lo).
    val permissions by chat.access.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    // O trecho à vista é antigo e não chega à mensagem mais nova (aberto a partir de uma busca).
    val detached = viewModel.channelId in detachedChannels
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val unicodeEmojis by produceState<UnicodeEmojiCatalog?>(null) {
        value = try {
            UnicodeEmojis.get()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem o catálogo só não há tamanho grande para emoji Unicode
        }
    }
    val drawableEmojis = rememberDrawableEmojis()
    // Carrega os emojis do servidor uma vez por sessão (as páginas vêm espaçadas).
    LaunchedEffect(session) { session.emojis.start() }

    val channel = channels.firstOrNull { it.id == viewModel.channelId }
    // Sai do campo de mensagem antes de abrir qualquer coisa por cima da conversa (menu, folha, gaveta, outra tela). Sem
    // isso o foco volta ao campo quando o menu ou a folha fecha, e o teclado aparece por um instante antes da tela nova.
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val leaveComposer = {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    val dmUser = dms.firstOrNull { it.id == viewModel.channelId }?.let { users[it.userId] }
    val title = channel?.name ?: dmUser?.displayName ?: ""
    val profileLabel = stringResource(Res.string.profile_open)
    // Numa conversa direta o título (avatar e nome) leva ao perfil da outra pessoa.
    val openDmProfile = if (dmUser == null) Modifier else Modifier.clickable(onClickLabel = profileLabel) {
        leaveComposer()
        onOpenProfile(dmUser.id)
    }

    val isVoice = channel?.type == ChannelType.Voice
    val isDm = dms.any { it.id == viewModel.channelId }
    // O menu ⋮ e a folha de notificações da conversa (canal ou DM).
    var moreMenu by remember { mutableStateOf(false) }
    var notificationsOpen by rememberSaveable { mutableStateOf(false) }
    // A descrição completa do canal e o atalho de editá-lo, que só existe com `manage_channels` confirmado.
    var topicOpen by rememberSaveable { mutableStateOf(false) }
    val canEditChannel = channel != null && channel.type != ChannelType.Category && canManageChannels(permissions, session.userId)
    val draft = viewModel.draft
    // O rascunho vai para o banco quando a tela sai de cena: outra tela por cima, app em segundo plano ou fim da conversa.
    // O compositor avisa as mudanças do campo no quadro seguinte; a última tecla antes de sair não pode ficar de fora.
    LifecycleResumeEffect(session) {
        onPauseOrDispose {
            viewModel.draftEdited()
            session.drafts.flush()
        }
    }
    var actionsFor by remember { mutableStateOf<Message?>(null) }
    // Baixar e compartilhar um vídeo pelo menu da mensagem: o escopo é o da tela, que vive depois de o menu fechar, e o resultado vira aviso.
    val filePlatform = LocalPlatformUi.current
    val fileScope = rememberCoroutineScope()
    var fileNotice by remember { mutableStateOf<StringResource?>(null) }
    // Os downloads pedidos na conversa (Baixar de arquivo e áudio, Baixar e Compartilhar vídeo): popup com barra e cancelar.
    val transfers = remember(fileScope) { ChatTransfers(fileScope) { fileNotice = it } }
    // Muda a cada resposta começada (deslizando ou pelo menu): o compositor põe o foco no campo e abre o teclado.
    var replyFocus by remember { mutableIntStateOf(0) }
    val startReply: (Message) -> Unit = { message ->
        viewModel.startReply(message)
        replyFocus++
    }
    // O toque duplo faz o que as configurações do app escolheram (reagir com um emoji, responder, copiar ou nada).
    val doubleTap by (LocalDoubleTap.current?.choice ?: remember { MutableStateFlow(DoubleTapChoice.Default) }).collectAsStateWithLifecycle()
    // O emoji da reação: o desta conta (pode ser um do servidor), ou o do app.
    val accountTapEmoji by session.doubleTapEmoji.emoji.collectAsStateWithLifecycle()
    val tapServerEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val tapEmoji = doubleTapEmoji(accountTapEmoji, doubleTap.emoji, tapServerEmojis)
    val doubleTapLabel = when (doubleTap.action) {
        DoubleTapAction.React -> stringResource(Res.string.msg_quick_react, emojiLabel(tapEmoji, tapServerEmojis))
        DoubleTapAction.Copy -> stringResource(Res.string.msg_copy)
        // Responder já é uma ação de acessibilidade da linha (a de deslizar); nada não tem ação.
        DoubleTapAction.Reply, DoubleTapAction.Off -> null
    }
    val listClipboard = LocalClipboardManager.current
    var reactingTo by remember { mutableStateOf<Message?>(null) }
    var selecting by remember { mutableStateOf<Message?>(null) }
    var columnPx by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf<Message?>(null) }
    // A mídia da mensagem aberta no visualizador: a mensagem e a página sobrevivem a girar o aparelho, e a mídia sai das mensagens de novo.
    var viewing by rememberSaveable(stateSaver = ViewingMedia.Saver) { mutableStateOf<ViewingMedia?>(null) }
    // A imagem de um anexo pendente aberta em tela cheia; o arquivo é do compositor, então girar o aparelho a fecha.
    var previewing by remember { mutableStateOf<OutgoingFile?>(null) }
    var reactorsOf by remember { mutableStateOf<ReactorsRequest?>(null) }
    // Um vídeo por vez: o que toca no cartão da mensagem ou o que está em tela cheia (ver `InlineVideos`). Gira o aparelho e a
    // atividade se recria: as chaves e os pontos sobrevivem, e a mídia sai das mensagens de novo. Os cartões abrem a tela
    // cheia só por `VideoHost.openFullscreen`, que grava `videos.fullscreen` (`playing`): o visualizador abaixo lê dele.
    val videosState = rememberSaveable(stateSaver = InlineVideos.Saver) { mutableStateOf(InlineVideos()) }
    var videos by videosState
    val videoHost = remember(videosState) { VideoHost(videosState) }
    // Só a tela cheia importa aqui: o vídeo que toca no cartão recompõe o cartão, não a conversa.
    val playing by remember(videosState) { derivedStateOf { videosState.value.fullscreen } }
    // A tela cheia do vídeo também fica por cima da conversa: o campo de mensagem sai dela.
    LaunchedEffect(playing != null) { if (playing != null) leaveComposer() }
    // Perder a leitura com uma folha ou diálogo aberto: eles agiriam sobre uma conversa que a pessoa já não vê.
    LaunchedEffect(access.readDenied) {
        if (access.readDenied) {
            actionsFor = null
            reactingTo = null
            selecting = null
            confirmDelete = null
            viewing = null
            previewing = null
            reactorsOf = null
            videos = InlineVideos()
        }
    }
    val listState = rememberLazyListState()
    val byId = remember(messages) { messages.associateBy { it.id } }
    // Quem falou há pouco no canal vem primeiro nas sugestões de menção.
    val recentAuthors = remember(messages) { authorsByRecency(messages) }
    // O que ainda está saindo vai num item só no índice 0 da lista invertida (o fim da conversa): `lead` é
    // quanto ele desloca os índices das mensagens quando a lista é lida por posição.
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val lead = if (pending.isEmpty()) 0 else 1
    // Ao mandar uma mensagem, a conversa desce até ela.
    var shownPending by remember { mutableIntStateOf(pending.size) }
    LaunchedEffect(pending.size) {
        if (pending.size > shownPending) listState.scrollToItem(0)
        shownPending = pending.size
    }

    // Carrega mais histórico quando a rolagem se aproxima da mensagem mais antiga.
    LaunchedEffect(listState, messages.size, lead) {
        snapshotFlow { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= messages.size + lead - 8 }
            .distinctUntilChanged()
            .collect { nearStart -> if (nearStart && messages.isNotEmpty()) viewModel.loadOlder() }
    }
    // O canal conta como lido quando a mensagem mais nova está na tela.
    val atBottom by remember(lead) { derivedStateOf { listState.firstVisibleItemIndex <= lead } }
    val newest = messages.firstOrNull()
    var previousNewest by remember { mutableStateOf<String?>(null) }
    // Mensagens de outras pessoas que chegaram enquanto a lista estava rolada para cima, sem acompanhar o fim.
    var unseen by remember { mutableIntStateOf(0) }
    // A lista acompanha a conversa ao vivo. Ao sair de um trecho antigo deixa de acompanhar até o usuário chegar
    // ao fim: as páginas que `loadNewer` traz até lá estão no histórico, não são mensagens que chegaram.
    var live by remember { mutableStateOf(true) }
    LaunchedEffect(newest?.id) {
        // Ao inserir um item, a lista mantém o antigo ancorado e o novo fica fora da tela.
        // Se o usuário estava no fim, acompanha a conversa. Mandar uma mensagem já desce a lista (ver `pending`):
        // a confirmação dela, segundos depois, não pode puxar de volta quem já subiu para ler.
        val shifted = messages.indexOfFirst { it.id == previousNewest }
        val wasAtBottom = previousNewest == null || (shifted >= 0 && listState.firstVisibleItemIndex <= shifted + lead)
        // Quem não acompanhou o fim fica sabendo do que chegou; num trecho antigo não há "novas" a contar.
        if (!wasAtBottom && !detached && live) unseen += newArrivals(previousNewest, messages, session.userId)
        previousNewest = newest?.id
        // Num trecho antigo, a "mais nova" é só a última carregada: não há conversa a acompanhar.
        if (newest != null && !detached && wasAtBottom) listState.scrollToItem(0)
    }
    // A própria conversa pode voltar a constar como não lida com ela aberta: a lista do servidor, que chega a cada reconexão,
    // traz uma leitura mais antiga que a do aparelho (o pedido ainda não tinha chegado, ou falhou). Sem isto o ponto da lista
    // ficaria aceso até a pessoa sair e voltar.
    val rowUnread = channel?.unread == true || dms.firstOrNull { it.id == viewModel.channelId }?.let { it.unreadCount > 0 } == true
    LaunchedEffect(newest?.id, atBottom, detached, active, rowUnread) {
        // O fim de um trecho antigo não é o fim da conversa: marcar ali faria a leitura voltar no tempo.
        // Estacionada, a conversa não está sendo lida: o que chega fica como não lido na lista.
        if (newest != null && atBottom && !detached && active) viewModel.markRead(newest)
    }
    // Chegou ao fim (ou foi para um trecho antigo, que tem aviso próprio): não há mais o que anunciar.
    LaunchedEffect(atBottom, detached) {
        if (detached) live = false else if (atBottom) live = true
        if (atBottom || detached) unseen = 0
    }
    // Longe do fim sem nada novo, ainda vale um atalho para voltar.
    val farFromBottom by remember(lead) { derivedStateOf { listState.firstVisibleItemIndex > lead + FAR_FROM_BOTTOM_ITEMS } }
    val jumpScope = rememberCoroutineScope()
    // O aviso de envio à KLIPY de um GIF escolhido; acaba com a tela.
    val klipyScope = rememberCoroutineScope()
    // Altura dos avisos no canto de baixo: o atalho sobe para não cobrir o botão deles.
    var noticesPx by remember { mutableIntStateOf(0) }
    // Lendo um trecho antigo: perto do fim dele, carrega o que vem depois.
    val canLoadNewer = detached && state.focusId == null && !state.locating
    LaunchedEffect(listState, canLoadNewer, lead) {
        if (!canLoadNewer) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= 3 + lead }
            .distinctUntilChanged()
            .collect { nearEnd -> if (nearEnd) viewModel.loadNewer() }
    }
    // Voltou para as mensagens recentes: a lista troca de conteúdo logo depois do aviso,
    // então o fim da conversa fica fixado por um instante.
    var shownLatestTick by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(state.latestTick) {
        if (state.latestTick == shownLatestTick) return@LaunchedEffect
        shownLatestTick = state.latestTick
        withTimeoutOrNull(1500) {
            snapshotFlow { (viewModel.channelId in detachedChannels) to messages.firstOrNull()?.id }
                .collect { listState.scrollToItem(0) }
        }
    }
    // Outra conversa pode ter sido aberta por cima desta (busca → mensagem): ao voltar, é esta que está na tela.
    // Estacionada ou fora da composição, ela deixa de ser a que está na tela, e o que chega nela conta como não lido.
    LifecycleResumeEffect(viewModel, active) {
        if (active) viewModel.onVisible() else viewModel.onHidden()
        onPauseOrDispose {}
    }
    // Com o app fora da tela ninguém lê a conversa: o tempo real pode continuar de pé (chamada, ou as notificações em
    // segundo plano), e o que chegar nela tem de avisar e contar como não lido. Ao voltar, o efeito acima a marca de novo.
    LifecycleStartEffect(viewModel) { onStopOrDispose { viewModel.onHidden() } }
    DisposableEffect(viewModel) { onDispose { viewModel.onHidden() } }
    // A gravação de voz é desta conversa: se ela sair da tela e não voltar logo (girar o aparelho a recria), a gravação é descartada.
    val voice = LocalVoiceRecording.current
    if (voice != null) {
        DisposableEffect(voice, viewModel, active) {
            if (active) voice.hostShown(viewModel.voiceOwner)
            onDispose { voice.hostHidden(viewModel.voiceOwner) }
        }
    }
    val voiceProblem by (voice?.problem ?: NO_VOICE_PROBLEM).collectAsStateWithLifecycle()
    // O vídeo que tocava no cartão não segue tocando atrás da lista de canais.
    LaunchedEffect(active) { if (!active) videos = InlineVideos() }
    // Mensagem pedida ao abrir: rola até ela quando entra na lista e a destaca por um tempo, sem piscar (ver
    // [FocusHighlight]). A intensidade do destaque é lida só no desenho da mensagem, então acender e apagar não recompõem a lista.
    val focusIndex = state.focusId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
    val focusLight = remember { Animatable(0f) }
    LaunchedEffect(state.focusId, focusIndex >= 0) {
        if (focusIndex < 0) return@LaunchedEffect
        val focused = state.focusId
        // Com a escala de animação do sistema em zero (acessibilidade) o destaque acende e apaga sem transição.
        val animationsOff = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        try {
            focusLight.snapTo(0f)
            // A lista é invertida: o deslocamento negativo sobe a mensagem e deixa à vista o que veio depois dela.
            // Sendo a mais nova, a lista já está no lugar e a rolagem não muda nada; o destaque vem do mesmo jeito.
            listState.scrollToItem(focusIndex + lead, -listState.layoutInfo.viewportSize.height / 3)
            val fade = tween<Float>(FocusHighlight.FADE.inWholeMilliseconds.toInt())
            if (animationsOff) focusLight.snapTo(1f) else focusLight.animateTo(1f, fade)
            delay(FocusHighlight.hold(animationsOff))
            if (animationsOff) focusLight.snapTo(0f) else focusLight.animateTo(0f, fade)
        } finally {
            // Também ao sair da tela antes do tempo: voltar a ela não deve rolar de novo. Só limpa o foco
            // desta mensagem: se outro salto já pediu outra, o efeito foi cancelado por isso e ela fica.
            viewModel.clearFocus(focused)
        }
    }

    // O nome e o tópico ocupam ~44 sp; com a fonte do sistema grande eles passam dos 64 dp da barra e o tópico vazaria sobre
    // a primeira mensagem. A barra cresce junto, nunca abaixo da altura padrão.
    val fontScale = LocalDensity.current.fontScale
    val topBarHeight = maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, (TOP_BAR_TEXT_SP * fontScale + TOP_BAR_PADDING_DP).dp)
    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = topBarHeight,
                title = {
                    Row(openDmProfile, verticalAlignment = Alignment.CenterVertically) {
                        if (dmUser != null) {
                            UserAvatar(session, dmUser, size = 32.dp)
                            Spacer(Modifier.width(10.dp))
                        } else {
                            Icon(
                                if (isVoice) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.Tag,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Column {
                            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val subtitle = if (dmUser != null) presenceLabel(presence[dmUser.id]?.status) else channel?.topic
                            subtitle?.takeIf { it.isNotBlank() }?.let {
                                // Num canal, tocar na descrição cortada abre o texto inteiro.
                                val topicLabel = stringResource(Res.string.channel_topic_open)
                                val openTopic = if (dmUser == null && channel != null) {
                                    Modifier.clickable(onClickLabel = topicLabel) {
                                        leaveComposer()
                                        topicOpen = true
                                    }
                                } else {
                                    Modifier
                                }
                                // Texto simples: só o `:nome:` de emoji do servidor vira imagem; o resto não é interpretado.
                                EmojiPlainText(
                                    session,
                                    it,
                                    serverEmojis.idByName,
                                    modifier = openTopic,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    // Com a lista ao lado (tela larga) não há para onde voltar.
                    if (!LocalTwoPane.current) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.action_back))
                        }
                    }
                },
                actions = {
                    if (isVoice && onJoinCall != null && access.joinVoice) {
                        IconButton(onClick = {
                            leaveComposer()
                            onJoinCall()
                        }) {
                            Icon(Icons.Filled.Call, contentDescription = stringResource(Res.string.channels_join_call))
                        }
                    }
                    IconButton(onClick = {
                        leaveComposer()
                        onSwitch()
                    }) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = stringResource(Res.string.switcher_title))
                    }
                    if (!isDm) {
                        IconButton(onClick = {
                            leaveComposer()
                            onOpenMembers()
                        }) {
                            Icon(Icons.Filled.Group, contentDescription = stringResource(Res.string.members_open))
                        }
                    }
                    // Busca, fixadas e notificações ficam no menu: com tudo solto na barra, o título some em 360 dp.
                    Box {
                        IconButton(onClick = {
                            leaveComposer()
                            moreMenu = true
                        }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.notif_more_options))
                        }
                        PapoDropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.chat_search)) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                onClick = {
                                    moreMenu = false
                                    onSearch()
                                },
                            )
                            if (pinnedListOffered(access, isDm, channel?.type)) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.chat_pinned)) },
                                    leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) },
                                    onClick = {
                                        moreMenu = false
                                        viewModel.showPinned()
                                    },
                                )
                            }
                            // Sem o canal ou a DM lidos ainda não há o que configurar.
                            if (channel != null || isDm) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.notif_open)) },
                                    leadingIcon = { Icon(Icons.Filled.Notifications, contentDescription = null) },
                                    onClick = {
                                        moreMenu = false
                                        notificationsOpen = true
                                    },
                                )
                            }
                            // Só quem tem `manage_channels` com certeza: sem a permissão, o menu não mostra nada de administração.
                            if (canEditChannel) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.channel_settings)) },
                                    leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                                    onClick = {
                                        moreMenu = false
                                        onOpenChannelSettings()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        // O espaço de baixo (teclado, gaveta de emoji ou barra de navegação) é do compositor.
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).onSizeChanged { columnPx = it.height }) {
            // O áudio que toca com o cartão fora da tela (outra conversa, ou aqui, mais acima na lista).
            AudioBar(onOpen = onOpenAudio)
            // Sem leitura não há lista nem compositor; o rascunho continua guardado para quando o acesso voltar.
            if (access.readDenied) {
                NoAccessPane(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))
                return@Column
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // A imagem de fundo desta conta ou, sem ela, a do app, atrás de tudo; as mensagens não pintam fundo próprio.
                val ownBackdrop by session.chatBackground.state.collectAsStateWithLifecycle()
                val appBackdrop by LocalAppChatBackground.current.collectAsStateWithLifecycle()
                ChatBackdrop(ownBackdrop ?: appBackdrop, Modifier.matchParentSize())
                // Vazia de verdade: a busca deu certo e não trouxe nada.
                if (messages.isEmpty() && pending.isEmpty() && state.loadedOnce && state.loadProblem == null) {
                    Text(
                        // "Diga oi" não serve a quem não pode enviar.
                        stringResource(if (access.send) Res.string.chat_empty else Res.string.chat_empty_read_only),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.BottomStart).padding(20.dp),
                    )
                }
                // Um respiro entre a última mensagem e o campo de texto (a lista é invertida: o "embaixo" é o começo).
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(bottom = MessageListBottomGap),
                ) {
                    if (pending.isNotEmpty()) {
                        item(key = "outbox") {
                            PendingMessages(
                                session = session,
                                pending = pending,
                                users = users,
                                emojiIds = serverEmojis.idByName,
                                unicodeEmojis = unicodeEmojis,
                                repliedTo = { byId[it] },
                                newest = messages.firstOrNull(),
                                onRetry = viewModel::retry,
                                onWithdraw = viewModel::withdraw,
                            )
                        }
                    }
                    items(messages.size, key = { messages[it].id }) { index ->
                        val message = messages[index]
                        val older = messages.getOrNull(index + 1)
                        val newDay = older == null || older.createdAt?.dayKey() != message.createdAt?.dayKey()
                        val compact = older != null && continuesGroup(older, message)
                        val everyoneAuthor = authorCanEveryone(permissions, message.authorId, message.webhookId)
                        // Só quem o app conhece tem perfil: mensagem de webhook e autor removido não levam a nada.
                        val profileId = message.authorId?.takeIf { message.webhookId == null && it in users }
                        MessageColumn(transfers) {
                            if (newDay && (older != null || state.reachedStart)) DaySeparator(message)
                            MessageItem(
                                session = session,
                                message = message,
                                author = message.authorId?.let { users[it] },
                                users = users,
                                emojiIds = serverEmojis.idByName,
                                unicodeEmojis = unicodeEmojis,
                                repliedTo = message.replyTo?.let { byId[it] },
                                replyMissing = message.replyTo in state.missingReplies,
                                compact = compact,
                                pinned = pinnedIds[viewModel.channelId]?.contains(message.id) == true,
                                addressedToMe = isHighlightedFor(session.userId, message, message.replyTo?.let { byId[it] }, everyoneAuthor),
                                highlightEveryone = everyoneAuthor,
                                highlighted = state.replyTo?.id == message.id || state.editing?.id == message.id,
                                focusLight = if (state.focusId == message.id) focusLight.asState() else null,
                                canReact = access.react,
                                canRemoveOwnReaction = access.removeOwnReaction,
                                onOpenReply = { viewModel.openReply(message) },
                                // Sem envio não se responde, nem deslizando nem pela acessibilidade; o toque duplo segue a mesma regra
                                // da ação que faz (sem reação não reage, sem envio não responde, sem texto não copia).
                                onReply = { startReply(message) }.takeIf { access.send },
                                onDoubleTap = when (doubleTap.action) {
                                    DoubleTapAction.React -> { { viewModel.quickReact(message, tapEmoji) }.takeIf { access.react } }
                                    DoubleTapAction.Reply -> { { startReply(message) }.takeIf { access.send } }
                                    DoubleTapAction.Copy -> {
                                        { listClipboard.setText(AnnotatedString(copyableText(message.content, users))) }
                                            .takeIf { message.content.isNotBlank() }
                                    }
                                    DoubleTapAction.Off -> null
                                },
                                doubleTapLabel = doubleTapLabel,
                                // A folha só abre se tiver o que oferecer (copiar não existe numa mensagem só de anexo).
                                onLongPress = {
                                    if (messageActionOffer(access, message, session.userId).any) {
                                        leaveComposer()
                                        actionsFor = message
                                    }
                                },
                                onReact = { viewModel.react(message, it.emojiId, it.unicode) },
                                onOpenImage = {
                                    leaveComposer()
                                    viewing = ViewingMedia.image(message.id, it)
                                },
                                onOpenEmbedImage = {
                                    leaveComposer()
                                    viewing = ViewingMedia.embedImage(message.id, it.id)
                                },
                                onShowReactors = {
                                    leaveComposer()
                                    reactorsOf = ReactorsRequest(message.id, it)
                                },
                                videos = videoHost,
                                spoilers = viewModel.spoilers,
                                onOpenAuthor = profileId?.let { id ->
                                    {
                                        leaveComposer()
                                        onOpenProfile(id)
                                    }
                                },
                            )
                        }
                    }
                    if (state.loadingOlder) {
                        item(key = "loading") {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        }
                    } else if (state.reachedStart && messages.isNotEmpty()) {
                        item(key = "start") {
                            Text(
                                stringResource(Res.string.chat_history_start),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                            )
                        }
                    }
                }
                // Nada guardado no aparelho: buscando, ou sem como buscar. Vai por cima da lista para receber o toque.
                if (messages.isEmpty() && pending.isEmpty()) {
                    val offline = rememberOffline(session)
                    val problem = state.loadProblem
                    if (problem != null || (!state.loadedOnce && offline)) {
                        UnloadedConversation(problem, state.reloading, onRetry = viewModel::retryLoad, modifier = Modifier.align(Alignment.Center))
                    } else if (!state.loadedOnce) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), strokeWidth = 3.dp)
                    }
                }
                if (state.locating) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shadowElevation = 2.dp,
                        modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(Res.string.chat_locating), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(12.dp).onSizeChanged { noticesPx = it.height },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.targetMissing) {
                        NoticeBar(stringResource(Res.string.chat_focus_missing), viewModel::dismissTargetMissing)
                    }
                    if (state.replyNotReached != null) {
                        ActionNoticeBar(
                            stringResource(Res.string.chat_reply_not_reached),
                            stringResource(Res.string.chat_reply_continue),
                            onAction = viewModel::continueReplySearch,
                            onClose = viewModel::dismissReplyNotReached,
                        )
                    }
                    state.attachProblem?.let { problem ->
                        if (problem == AttachmentProblem.Camera(CameraProblem.Blocked)) {
                            // Negada de vez: só as configurações do aparelho liberam a câmera.
                            val platform = LocalPlatformUi.current
                            ActionNoticeBar(
                                problem.text(),
                                stringResource(Res.string.voice_open_settings),
                                onAction = platform::openAppSettings,
                                onClose = viewModel::dismissAttachProblem,
                            )
                        } else {
                            NoticeBar(problem.text(), viewModel::dismissAttachProblem)
                        }
                    }
                    voiceProblem?.let { problem ->
                        if (voice != null && problem == VoiceProblem.MicrophoneBlocked) {
                            // Negado de vez: só as configurações do aparelho liberam o microfone.
                            ActionNoticeBar(problem.text(), stringResource(Res.string.voice_open_settings), onAction = voice::openSettings, onClose = voice::dismissProblem)
                        } else if (voice != null) {
                            NoticeBar(problem.text(), voice::dismissProblem)
                        }
                    }
                    // Com mensagens à vista, a busca que falhou vira um aviso; sem nada à vista, quem avisa é o meio da tela.
                    if (messages.isNotEmpty() || pending.isNotEmpty()) {
                        state.loadProblem?.let { problem ->
                            ActionNoticeBar(
                                problem.text(),
                                stringResource(if (problem == UiError.Network) Res.string.chat_retry_connection else Res.string.action_retry),
                                onAction = viewModel::retryLoad,
                                onClose = viewModel::dismissLoadProblem,
                            )
                        }
                    }
                    state.error?.let { error -> NoticeBar(error.text(), viewModel::dismissError) }
                    fileNotice?.let { notice -> NoticeBar(stringResource(notice)) { fileNotice = null } }
                    TransferPopup(transfers)
                }
                // Num trecho antigo quem leva de volta ao fim é a `OlderHistoryBar`.
                if (!detached && (unseen > 0 || farFromBottom)) {
                    JumpToLatest(
                        unseen = unseen,
                        onClick = { jumpScope.launch { listState.animateScrollToItem(0) } },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                            .offset { IntOffset(0, if (noticesPx > 0) -(noticesPx + 8.dp.roundToPx()) else 0) },
                    )
                }
            }

            if (detached) OlderHistoryBar(busy = state.loadingNewer || state.returning, onLatest = viewModel::goToLatest)
            TypingLine(typing[viewModel.channelId].orEmpty().mapNotNull { users[it] })
            // Sem envio entra a barra de somente leitura no lugar do compositor; editar a própria mensagem o mantém.
            if (!composerOffered(access, editing = state.editing != null)) {
                ReadOnlyBar()
                return@Column
            }
            Composer(
                session = session,
                state = state,
                draftState = viewModel.draftState,
                draft = draft,
                users = users,
                presence = presence,
                recentAuthors = recentAuthors,
                // Numa conversa direta só se menciona quem está nela: as duas pessoas.
                mentionParticipants = dms.firstOrNull { it.id == viewModel.channelId }?.let { setOf(session.userId, it.userId) },
                mentionEveryone = access.mentionEveryone,
                canAttach = access.attach,
                serverEmojis = serverEmojis,
                emojiCatalog = drawableEmojis,
                availableHeightPx = columnPx,
                placeholder = if (dmUser != null) {
                    stringResource(Res.string.chat_placeholder_dm, title)
                } else {
                    stringResource(Res.string.chat_placeholder, if (isVoice) title else "#$title")
                },
                onDraftChange = viewModel::onDraftChange,
                onDraftEdited = viewModel::draftEdited,
                onPickMention = viewModel::pickMention,
                onAddFiles = viewModel::addFiles,
                onRemoveFile = viewModel::removeFile,
                onToggleSpoiler = viewModel::toggleSpoiler,
                onCompressVideos = viewModel::compressVideos,
                onCancelCompression = viewModel::cancelCompression,
                onCancelCompressions = viewModel::cancelCompressions,
                onRestoreVideo = viewModel::restoreOriginal,
                onCameraProblem = viewModel::cameraFailed,
                onPreviewFile = { previewing = it },
                onCancelContext = viewModel::cancelContext,
                onSubmit = viewModel::submit,
                onQuickSwitch = onSwitch,
                voice = voice,
                voiceOwner = viewModel.voiceOwner,
                onSendVoice = viewModel::sendVoice,
                onEmbed = onOpenEmbedEditor,
                // Na edição a mensagem já existe: o GIF não teria para onde ir.
                klipy = klipy?.takeIf { state.editing == null },
                onSendKlipy = { item ->
                    if (viewModel.sendLink(item.link)) {
                        // O aviso de envio à KLIPY não segura nada: se falhar, ninguém precisa saber.
                        klipyScope.launch {
                            try {
                                klipy?.share(item)
                            } catch (_: KlipyException) {
                            }
                        }
                    }
                },
                focusRequests = replyFocus,
                pickedMentions = viewModel.picked,
            )
        }
    }

    actionsFor?.let { message ->
        val isPinned = pinnedIds[viewModel.channelId]?.contains(message.id) == true
        MessageActionsSheet(
            session = session,
            message = message,
            users = users,
            offer = messageActionOffer(access, message, session.userId),
            pinned = isPinned,
            revealed = viewModel.spoilers.textOf(message.id, message.content),
            onDismiss = { actionsFor = null },
            onReact = { emojiId, unicode -> viewModel.react(message, emojiId, unicode) },
            onMoreReactions = {
                actionsFor = null
                reactingTo = message
            },
            onReply = { startReply(message) },
            onEdit = { viewModel.startEdit(message) },
            onDelete = { confirmDelete = message },
            onTogglePin = { viewModel.setPinned(message, !isPinned) },
            onSelectText = { selecting = message },
            onShowReactors = { message.reactions.firstOrNull()?.let { reactorsOf = ReactorsRequest(message.id, it) } },
            // Um vídeo com spoiler ainda coberto não entra: o menu diria o nome dele e deixaria salvar ou compartilhar sem mostrá-lo.
            videos = message.attachments.filter { attachment ->
                isSavableVideo(attachment) && (!attachment.isSpoiler || attachment.id in viewModel.spoilers.filesOf(message.id))
            },
            onSaveVideo = { attachment ->
                transfers.start("save:${message.id}:${attachment.id}", attachment.displayName, done = Res.string.viewer_saved, failed = Res.string.viewer_save_failed) { onProgress ->
                    saveAttachment(filePlatform, session, message.id, attachment, onProgress)
                }
            },
            onShareVideo = { attachment ->
                transfers.start("share:${message.id}:${attachment.id}", attachment.displayName, done = null, failed = Res.string.viewer_share_failed) { onProgress ->
                    shareAttachment(filePlatform, session, message.id, attachment, onProgress)
                }
            },
        )
    }
    selecting?.let { message ->
        SelectTextSheet(
            session = session,
            content = message.content,
            users = users,
            emojiIds = serverEmojis.idByName,
            unicodeEmojis = unicodeEmojis,
            highlightEveryone = authorCanEveryone(permissions, message.authorId, message.webhookId),
            revealed = viewModel.spoilers.textOf(message.id, message.content),
            onReveal = { viewModel.spoilers.revealText(message.id, message.content, it) },
            onDismiss = { selecting = null },
        )
    }
    confirmDelete?.let { message ->
        ConfirmDialog(
            title = stringResource(Res.string.msg_delete_title),
            body = stringResource(Res.string.msg_delete_body),
            confirm = stringResource(Res.string.msg_delete),
            onDismiss = { confirmDelete = null },
            onConfirm = {
                confirmDelete = null
                viewModel.delete(message)
            },
        )
    }
    reactingTo?.let { message ->
        EmojiPickerSheet(
            session = session,
            onPick = { ref ->
                when (ref) {
                    is EmojiRef.Unicode -> viewModel.react(message, null, ref.char)
                    is EmojiRef.Custom -> viewModel.react(message, ref.id, null)
                }
                reactingTo = null
            },
            onDismiss = { reactingTo = null },
        )
    }
    reactorsOf?.let { request ->
        // As bolinhas da folha seguem a mensagem viva; se ela foi apagada, não há mais o que mostrar.
        val message = byId[request.messageId]
        if (message == null) {
            LaunchedEffect(request) { reactorsOf = null }
        } else {
            ReactorsSheet(session, message, users, request.first) { reactorsOf = null }
        }
    }
    viewing?.let { current ->
        // Sem a mensagem (apagada, ou ainda carregando depois de girar) o visualizador não aparece.
        byId[current.messageId]?.let { message ->
            MediaViewer(session, message, current, shownSpoilers = viewModel.spoilers.filesOf(message.id)) { viewing = null }
        }
    }
    previewing?.let { file -> PendingImageViewer(file) { previewing = null } }
    playing?.let { current ->
        val youtube = remember(current, messages) { findOpenYouTube(messages, current.key) }
        val video = remember(current, messages) { findOpenVideo(session.client.server, messages, current.key) }
        // Sem o vídeo nas mensagens (apagado, ou ainda carregando depois de girar) o visualizador não aparece.
        if (youtube != null) {
            YouTubeViewer(video = youtube, onDismiss = { videos = videos.closeFullscreen() })
        } else if (video != null) {
            VideoViewer(
                session = session,
                video = video,
                startAtMs = current.positionMs,
                onPosition = { current.positionMs = it },
                onPaused = { current.paused = it },
                onDismiss = { videos = videos.closeFullscreen() },
            )
        }
    }
    state.pinnedList?.takeUnless { access.readDenied }?.let { PinnedSheet(session, it, users, viewModel::hidePinned) }
    val fullTopic = channel?.topic?.takeIf { it.isNotBlank() }
    if (topicOpen && channel != null && fullTopic != null) {
        ChannelTopicSheet(
            session = session,
            emojiIds = serverEmojis.idByName,
            name = channel.name,
            topic = fullTopic,
            onEdit = if (canEditChannel) ({ topicOpen = false; onOpenChannelSettings() }) else null,
            onDismiss = { topicOpen = false },
        )
    }
    if (notificationsOpen) {
        val closeNotifications = { notificationsOpen = false }
        when {
            channel != null -> ChannelNotificationSheet(session.notificationPrefs, channel, closeNotifications)
            isDm -> DmNotificationSheet(session.notificationPrefs, viewModel.channelId, dmUser?.displayName.orEmpty(), closeNotifications)
            else -> LaunchedEffect(Unit) { closeNotifications() }
        }
    }
}

/** Quem reagiu a uma mensagem, pedido pela bolinha em que se tocou ou pela folha de ações (a primeira). */
private data class ReactorsRequest(val messageId: String, val first: ReactionSummaryDto)

/** Espaço entre a última mensagem e o campo de texto. */
private val MessageListBottomGap = 12.dp

/** Quantos itens acima do fim a lista precisa estar para oferecer o atalho sem contagem. */
private const val FAR_FROM_BOTTOM_ITEMS = 10

/** A altura do nome (titleLarge, 28 sp) mais a do tópico (labelMedium, 16 sp) na barra da conversa, e a folga em volta. */
private const val TOP_BAR_TEXT_SP = 44f
private const val TOP_BAR_PADDING_DP = 20f

/** Atalho para o fim da conversa: com [unseen] a pílula conta o que chegou; sem nada novo, é só a seta. */
@Composable
private fun JumpToLatest(unseen: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val hasNew = unseen > 0
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (hasNew) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 4.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(horizontal = if (hasNew) 16.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.ArrowDownward,
                // Com a contagem, o texto já diz o que o botão faz.
                contentDescription = if (hasNew) null else stringResource(Res.string.chat_go_to_latest),
                modifier = Modifier.size(20.dp),
            )
            if (hasNew) {
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(Res.plurals.chat_new_messages, unseen, unseen),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/** Aviso de que a lista mostra um trecho antigo, com o caminho de volta para o fim da conversa. */
@Composable
private fun OlderHistoryBar(busy: Boolean, onLatest: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.chat_viewing_older),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            TextButton(onClick = onLatest, enabled = !busy) { Text(stringResource(Res.string.chat_go_to_latest)) }
        }
    }
}

/** Uma mensagem da lista, com os downloads da conversa ([LocalChatTransfers]) à mão dos cartões de arquivo e de áudio dela. */
@Composable
private fun MessageColumn(transfers: ChatTransfers, content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalChatTransfers provides transfers) { Column(content = content) }
}

@Composable
private fun NoticeBar(text: String, onClose: () -> Unit) {
    Snackbar(
        action = {
            // A cor padrão do botão quase some no fundo da faixa; a do texto dela é legível nos dois temas.
            TextButton(
                onClick = onClose,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inverseOnSurface),
            ) { Text(stringResource(Res.string.action_close), fontWeight = FontWeight.SemiBold) }
        },
    ) { Text(text) }
}

/** Aviso com uma ação principal ([actionLabel]); o X fecha. */
@Composable
private fun ActionNoticeBar(text: String, actionLabel: String, onAction: () -> Unit, onClose: () -> Unit) {
    val onBar = MaterialTheme.colorScheme.inverseOnSurface
    Snackbar(
        action = {
            TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = onBar)) {
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissAction = {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_close), tint = onBar)
            }
        },
        actionOnNewLine = true,
    ) { Text(text) }
}

/**
 * A conversa não tem nada guardado no aparelho e não há como buscá-la agora: diz por quê e oferece tentar de novo.
 * [problem] nulo é a busca ainda em curso com o servidor fora de alcance.
 */
@Composable
private fun UnloadedConversation(problem: UiError?, reloading: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    // Sem rede (ou ainda sem resposta) é o caso comum; um erro do servidor diz o que ele respondeu.
    val other = problem?.takeIf { it != UiError.Network }
    Column(
        modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (other == null) OfflineIcon(size = 40.dp)
        Text(
            other?.text() ?: stringResource(Res.string.chat_offline_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        FilledTonalButton(onClick = onRetry, enabled = !reloading) {
            if (reloading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(if (other == null) Res.string.chat_retry_connection else Res.string.action_retry))
        }
    }
}

/** Ocupa o lugar do compositor num canal em que a pessoa lê, mas não pode enviar. */
@Composable
private fun ReadOnlyBar() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                // A altura do compositor, para o canal não pular quando o envio vai e volta.
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(Res.string.chat_read_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            // O mesmo espaço de baixo do compositor: teclado que ficou aberto ou a barra de navegação.
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
        }
    }
}

/** Ocupa o lugar da lista e do compositor quando o servidor negou a leitura do canal. */
@Composable
private fun NoAccessPane(modifier: Modifier = Modifier) {
    Column(
        modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(Res.string.chat_no_access),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun presenceLabel(status: String?): String = stringResource(
    when (status) {
        "online" -> Res.string.presence_online
        "away" -> Res.string.presence_away
        "busy" -> Res.string.presence_busy
        else -> Res.string.presence_offline
    },
)

@Composable
private fun DaySeparator(message: Message) {
    val instant = message.createdAt ?: return
    val today = Clock.System.now()
    val label = when (instant.dayKey()) {
        today.dayKey() -> stringResource(Res.string.chat_today)
        (today - 1.days).dayKey() -> stringResource(Res.string.chat_yesterday)
        else -> instant.formatDate()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun TypingLine(users: List<User>) {
    val text = when (users.size) {
        0 -> return
        // A frase de digitação personalizada do usuário substitui o texto padrão.
        1 -> users[0].typingPhrase?.takeIf { it.isNotBlank() }?.let { "${users[0].displayName} $it" }
            ?: stringResource(Res.string.chat_typing_one, users[0].displayName)
        else -> stringResource(Res.string.chat_typing_many)
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

@Composable
private fun Composer(
    session: AccountSession,
    state: ChatUiState,
    draftState: TextFieldState,
    draft: TextFieldValue,
    users: Map<String, User>,
    presence: Map<String, Presence>,
    recentAuthors: List<String>,
    /** Os dois membros de uma conversa direta, os únicos que se pode mencionar nela; nulo num canal. */
    mentionParticipants: Set<String>?,
    mentionEveryone: Boolean,
    canAttach: Boolean,
    serverEmojis: ServerEmojis,
    emojiCatalog: UnicodeEmojiCatalog?,
    availableHeightPx: Int,
    placeholder: String,
    onDraftChange: (TextFieldValue) -> Unit,
    onDraftEdited: () -> Unit,
    onPickMention: (username: String, userId: String) -> Unit,
    onAddFiles: (List<OutgoingFile>) -> Unit,
    onRemoveFile: (OutgoingFile) -> Unit,
    onToggleSpoiler: (OutgoingFile) -> Unit,
    onCompressVideos: (List<OutgoingFile>, CompressionTarget) -> Unit,
    onCancelCompression: (OutgoingFile) -> Unit,
    onCancelCompressions: () -> Unit,
    onRestoreVideo: (OutgoingFile) -> Unit,
    onCameraProblem: (CameraProblem) -> Unit,
    onPreviewFile: (OutgoingFile) -> Unit,
    onCancelContext: () -> Unit,
    onSubmit: () -> Unit,
    /** Ctrl+K num teclado físico: a troca rápida de conversa. */
    onQuickSwitch: () -> Unit,
    voice: VoiceRecording?,
    voiceOwner: String,
    onSendVoice: () -> Unit,
    onEmbed: (() -> Unit)?,
    /** A busca de GIFs e figurinhas da gaveta; null sem a chave da KLIPY ou na edição. */
    klipy: KlipyClient?,
    /** Envia o GIF ou a figurinha escolhidos, numa mensagem só deles. */
    onSendKlipy: (KlipyItem) -> Unit,
    /** Muda quando o campo deve receber o foco com o teclado aberto, como ao começar uma resposta. */
    focusRequests: Int,
    /** Os nomes escolhidos no autocompletar deste rascunho (username para id). */
    pickedMentions: Map<String, String>,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Sair do app com o campo em foco o deixava em foco, e a janela reabria o teclado ao voltar. O foco só volta ao campo
    // quando a pessoa toca nele.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    // A folha de ações é outra janela: o foco e o teclado só pegam depois que a janela da conversa volta a ter o foco.
    // Um pedido de antes de o compositor entrar na composição (a barra de somente leitura no lugar dele) não vale mais.
    val windowInfo = LocalWindowInfo.current
    var handledFocusRequest by remember { mutableIntStateOf(focusRequests) }
    LaunchedEffect(focusRequests) {
        if (focusRequests == handledFocusRequest) return@LaunchedEffect
        handledFocusRequest = focusRequests
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        try {
            focus.requestFocus()
            keyboard?.show()
        } catch (e: IllegalStateException) {
            // campo fora da composição (a barra de gravação de voz no lugar dele)
        }
    }
    val density = LocalDensity.current
    val panelScope = rememberCoroutineScope()
    val panel = remember { EmojiPanelState(panelScope) }
    // GIF, figurinha e imagem colada vão para os anexos, como os do clipe; na edição e sem permissão de anexar o campo não os pede.
    val platform = LocalPlatformUi.current
    val receiveMedia = platform.rememberReceiveMedia(onAddFiles)

    // Quanto do teclado está na tela acima da barra de navegação, e a altura em que ele parou da última vez.
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val imePx = imeInsets.getBottom(density)
    val navPx = navInsets.getBottom(density)
    val keyboardAboveNav = (imePx - navPx).coerceAtLeast(0)
    var keyboardPx by rememberSaveable { mutableIntStateOf(KeyboardMemory.lastPx) }
    LaunchedEffect(imeInsets, navInsets, density) {
        val minimum = with(density) { MIN_KEYBOARD.toPx() }
        snapshotFlow { (imeInsets.getBottom(density) - navInsets.getBottom(density)).coerceAtLeast(0) }
            .collectLatest { px ->
                delay(250) // só vale a altura em que o teclado parou, não a da animação
                if (px > minimum) {
                    keyboardPx = px
                    KeyboardMemory.lastPx = px
                }
            }
    }
    LaunchedEffect(imeInsets, density) {
        var previous = imeInsets.getBottom(density)
        snapshotFlow { imeInsets.getBottom(density) }.collect { now ->
            // O teclado começou a subir (tocou no campo): ele toma o lugar da gaveta.
            if (now > previous && panel.isOpen && !panel.searchFocused) panel.toKeyboard()
            // O teclado da busca fechou (voltar): a gaveta volta ao tamanho dela.
            if (now == 0 && previous > 0 && panel.searchFocused) focusManager.clearFocus()
            previous = now
        }
    }
    val collapsedPx = if (keyboardPx > 0) keyboardPx.toFloat() else with(density) { DEFAULT_PANEL.toPx() }
    LaunchedEffect(panel.mode, keyboardAboveNav) {
        if (panel.mode == EmojiPanelMode.ToKeyboard) {
            // Chegou na altura de sempre, ou não veio teclado nenhum (teclado físico, por exemplo).
            if (keyboardAboveNav >= collapsedPx - 2f) panel.keyboardArrived() else { delay(700); panel.keyboardArrived() }
        }
    }
    var headerPx by remember { mutableIntStateOf(0) }
    val maxPanelPx = (availableHeightPx - headerPx - max(imePx, navPx) - with(density) { 24.dp.toPx() })
        .coerceAtLeast(collapsedPx)
    val searchPanelPx = with(density) { SEARCH_PANEL.toPx() }
    SideEffect {
        panel.collapsed = collapsedPx
        panel.expandedExtra = maxPanelPx - collapsedPx
        panel.flingThreshold = with(density) { 600.dp.toPx() }
    }
    val panelVisiblePx = EmojiPanelMath.visible(
        panel.mode, collapsedPx, panel.extra, keyboardAboveNav.toFloat(), panel.searchFocused, searchPanelPx, maxPanelPx,
    )
    // O conteúdo fica com a altura de sempre durante a troca com o teclado e só é cortado.
    val panelContentPx = if (panel.searchFocused) panelVisiblePx else max(panelVisiblePx, collapsedPx)
    // Voltar fecha a gaveta antes de sair da conversa.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = panel.mode != EmojiPanelMode.Hidden,
        onBackCompleted = { panel.hide() },
    )
    val toggleEmoji: () -> Unit = {
        if (panel.isOpen) {
            panel.toKeyboard()
            try {
                focus.requestFocus()
            } catch (e: IllegalStateException) {
                // campo fora da tela
            }
            keyboard?.show()
        } else {
            panel.open(keyboardVisible = keyboardAboveNav > 0)
            keyboard?.hide()
        }
    }
    val mention = if (draft.selection.collapsed) mentionQueryAt(draft.text, draft.selection.start) else null
    val emojiQuery = if (draft.selection.collapsed) EmojiCompletion.queryBefore(draft.text, draft.selection.start) else null
    val emojiSuggestions = remember(emojiQuery?.text, emojiCatalog, serverEmojis) {
        if (emojiQuery == null) emptyList() else emojiSuggestions(emojiQuery.text, emojiCatalog, serverEmojis)
    }
    // Os `:nome:` de emojis do servidor aparecem como imagem no campo, mas o texto do rascunho continua `:nome:`.
    val draftEmojis = remember(serverEmojis.idByName) { DraftEmojis(serverEmojis.idByName) }
    // O que vai virar menção no envio (a regra de `encodeMentions`) e o `@everyone` de quem pode usá-lo aparecem no campo
    // na cor das menções da conversa, sobre um fundo da mesma cor, para quem escreve ver que está marcando alguém.
    val mentionColor = LocalPapoColors.current.accent
    val mentionStyle = remember(mentionColor) {
        SpanStyle(color = mentionColor, fontWeight = FontWeight.SemiBold, background = mentionColor.copy(alpha = MENTION_BACKGROUND_ALPHA))
    }
    val mentionHighlights = remember(users, pickedMentions, mentionEveryone) {
        { text: String ->
            val people = findMentions(text, pickedMentions, users.values).map { it.start until it.end }
            if (mentionEveryone) (people + findEveryone(text)).sortedBy { it.first } else people
        }
    }
    // Cada mudança do campo chega aqui depois de feita: `:atalho:` completo vira o emoji ao digitar o segundo dois-pontos
    // (nome de emoji do servidor fica como texto), e o rascunho é guardado.
    EmojiShortcodeEffect(
        state = draftState,
        catalog = emojiCatalog,
        idByName = serverEmojis.idByName,
        onClosed = { edit -> onDraftChange(TextFieldValue(edit.text, TextRange(edit.cursor))) },
        onEdited = onDraftEdited,
    )
    fun insertEmoji(ref: EmojiRef) {
        val text = emojiInsertText(ref, serverEmojis) ?: return
        onDraftChange(insertAtCursor(draft, text))
    }
    val suggestions = remember(mention, users, presence, recentAuthors, mentionParticipants) {
        if (mention == null) {
            emptyList()
        } else {
            suggestMentions(mention.text, users.values, session.userId, recentAuthors, presence, mentionParticipants)
        }
    }
    // `@everyone` vem na frente da lista, quando o autor pode usá-lo e o que foi digitado é o começo de `everyone`.
    val everyoneSuggested = mention != null && offersEveryone(mention.text, mentionEveryone)
    // Com o teclado aberto sobra pouca conversa: a lista de sugestões nunca passa de 40% da altura da tela.
    val maxSuggestionsHeight = with(density) {
        minOf(SUGGESTION_ROW * MAX_SUGGESTION_ROWS, (availableHeightPx * 0.4f).toDp().coerceAtLeast(SUGGESTION_ROW * 2))
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column {
        Column(Modifier.onSizeChanged { headerPx = it.height }) {
            if ((suggestions.isNotEmpty() || everyoneSuggested) && mention != null) {
                MentionSuggestions(
                    session,
                    suggestions,
                    presence = presence,
                    showEveryone = everyoneSuggested,
                    queryText = mention.text,
                    maxHeight = maxSuggestionsHeight,
                    // Texto comum: o servidor lê o `@everyone` literal, então não passa por `onPickMention`.
                    onPickEveryone = {
                        val edit = completeMention(draft.text, mention, draft.selection.start, EVERYONE_NAME)
                        onDraftChange(TextFieldValue(edit.text, TextRange(edit.cursor)))
                    },
                ) { user ->
                    val edit = completeMention(draft.text, mention, draft.selection.start, user.username)
                    onPickMention(user.username, user.id)
                    onDraftChange(TextFieldValue(edit.text, TextRange(edit.cursor)))
                }
            }

            if (emojiSuggestions.isNotEmpty() && emojiQuery != null) {
                EmojiSuggestionRow(session, emojiSuggestions) { suggestion ->
                    val edit = EmojiCompletion.replace(draft.text, draft.selection.start, emojiQuery, suggestion.insert)
                    onDraftChange(TextFieldValue(edit.text, TextRange(edit.cursor)))
                }
            }

            val context = state.editing ?: state.replyTo
            if (context != null) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val label = if (state.editing != null) {
                        stringResource(Res.string.chat_editing)
                    } else {
                        val name = context.externalAuthor?.name ?: context.authorId?.let { users[it]?.displayName }
                            ?: stringResource(Res.string.chat_unknown_user)
                        stringResource(Res.string.chat_replying_to, name)
                    }
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onCancelContext) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_cancel), modifier = Modifier.size(18.dp))
                    }
                }
            }

            val callActive by (voice?.callActive ?: NO_CALL).collectAsStateWithLifecycle()
            val compression = CompressionActions(
                inCall = callActive,
                compress = onCompressVideos,
                cancel = onCancelCompression,
                cancelAll = onCancelCompressions,
                restore = onRestoreVideo,
            )
            AttachmentTray(state.files, state.compressions, compression, onRemoveFile, onPreviewFile, state.spoilerFiles, onToggleSpoiler)

            // Com uma gravação de voz desta conversa, a barra dela toma o lugar do campo de texto.
            // Só o fato de haver gravação aqui recompõe o compositor; o tempo que corre fica dentro da barra.
            val voiceHere by remember(voice, voiceOwner) {
                (voice?.state ?: IDLE_VOICE).map { it.owner == voiceOwner }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(false)
            val cameraInCall by LocalCameraInCall.current.collectAsStateWithLifecycle()
            if (voice != null && voiceHere) {
                VoiceRecorderBar(voice, onSendVoice)
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
                if (canAttach) {
                    AttachButton(
                        enabled = state.editing == null,
                        freeSlots = MAX_ATTACHMENTS - state.files.size,
                        onFiles = onAddFiles,
                        onCameraProblem = onCameraProblem,
                        onRecordVoice = voice?.let {
                            {
                                // O teclado cede o lugar à barra de gravação.
                                keyboard?.hide()
                                focusManager.clearFocus()
                                it.start(voiceOwner)
                            }
                        },
                        voiceAvailable = !callActive,
                        cameraInCall = cameraInCall,
                        onEmbed = onEmbed?.let {
                            {
                                // O teclado cede o lugar ao editor, que tem os próprios campos.
                                keyboard?.hide()
                                focusManager.clearFocus()
                                it()
                            }
                        },
                    )
                } else {
                    // O campo ocuparia o lugar do clipe: a folga mantém o recuo de quando ele existe.
                    Spacer(Modifier.width(8.dp))
                }
                DraftTextField(
                    session = session,
                    state = draftState,
                    emojis = draftEmojis,
                    placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    enabled = !state.savingEdit,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    shape = RoundedCornerShape(22.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    highlights = mentionHighlights,
                    highlightStyle = mentionStyle,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .onFocusChanged { if (it.isFocused && panel.isOpen) panel.toKeyboard() }
                        // Teclado físico: Enter envia, Shift+Enter quebra a linha, Ctrl+K troca de conversa (ver [composerKey]).
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown || !platform.isHardwareKey(event)) return@onPreviewKeyEvent false
                            val action = composerKey(
                                enter = event.key == Key.Enter || event.key == Key.NumPadEnter,
                                k = event.key == Key.K,
                                shift = event.isShiftPressed,
                                ctrl = event.isCtrlPressed,
                                alt = event.isAltPressed,
                            )
                            when (action) {
                                ComposerKey.Send -> {
                                    if (!state.savingEdit && (draft.text.isNotBlank() || state.files.isNotEmpty()) && state.filesReady) onSubmit()
                                    true
                                }
                                ComposerKey.QuickSwitch -> {
                                    onQuickSwitch()
                                    true
                                }
                                null -> false
                            }
                        }
                        .then(if (canAttach && state.editing == null) receiveMedia else Modifier),
                )
                IconButton(onClick = toggleEmoji, enabled = !state.savingEdit) {
                    if (panel.isOpen) {
                        Icon(Icons.Filled.Keyboard, contentDescription = stringResource(Res.string.chat_keyboard))
                    } else {
                        Icon(Icons.Filled.EmojiEmotions, contentDescription = stringResource(Res.string.chat_emoji))
                    }
                }
                // Um arquivo que o provedor já perdeu segura o envio até o usuário tirá-lo do compositor; um vídeo, até terminar a
                // compressão e caber no limite.
                val canSend = !state.savingEdit && (draft.text.isNotBlank() || state.files.isNotEmpty()) && state.filesReady
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (state.savingEdit) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = onSubmit, enabled = canSend) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(Res.string.chat_send),
                                tint = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            // Com um trecho selecionado, a barra de formatação aparece logo abaixo do campo: acima dele fica o menu de seleção do
            // sistema (recortar, copiar), que a cobriria.
            val selection = draft.selection
            if (!selection.collapsed && !state.savingEdit && !(voice != null && voiceHere)) {
                FormatBar(draft.text, selection.min, selection.max) { edit ->
                    onDraftChange(TextFieldValue(edit.text, TextRange(edit.selectionStart, edit.selectionEnd)))
                    // O toque na barra não pode tirar o campo de foco: a seleção continua à vista sobre o mesmo trecho.
                    try {
                        focus.requestFocus()
                    } catch (e: IllegalStateException) {
                        // campo fora da composição
                    }
                }
            }
        }
            // A gaveta ocupa o lugar do teclado; a escolha entra no cursor e a gaveta fica aberta.
            if (panelVisiblePx > 0.5f) {
                EmojiPanel(
                    session,
                    panel,
                    panelVisiblePx,
                    panelContentPx,
                    onPick = ::insertEmoji,
                    klipy = klipy,
                    onPickKlipy = { item ->
                        onSendKlipy(item)
                        panel.hide()
                    },
                )
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
        }
    }
}

/**
 * Quem pode ser mencionado, do melhor casamento ao pior, com `@everyone` na frente quando [showEveryone]. A lista
 * rola quando há mais do que cabe, e volta ao primeiro resultado quando a consulta ([queryText]) muda ou quando
 * `@everyone` entra ou sai da lista.
 */
@Composable
private fun MentionSuggestions(
    session: AccountSession,
    users: List<User>,
    presence: Map<String, Presence>,
    showEveryone: Boolean,
    queryText: String,
    maxHeight: Dp,
    onPickEveryone: () -> Unit,
    onPick: (User) -> Unit,
) {
    val listState = rememberLazyListState()
    // Uma linha nova no topo (a permissão de `@everyone` chegou com a lista aberta) não move a rolagem: a lista segue
    // ancorada na linha que já aparecia e deixa a nova acima da área visível, cortada ou escondida.
    LaunchedEffect(queryText, showEveryone) { listState.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight), state = listState) {
        if (showEveryone) {
            item(key = EVERYONE_MENTION) { EveryoneSuggestion(onPickEveryone) }
        }
        items(users, key = { it.id }) { user ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = SUGGESTION_ROW)
                    .clickable { onPick(user) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // O status de quem vai ser marcado, como na lista de membros; offline aparece cinza.
                Box {
                    UserAvatar(session, user, size = 28.dp)
                    PresenceDot(
                        presence[user.id],
                        Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp),
                        size = 11.dp,
                        showOffline = true,
                        ring = MaterialTheme.colorScheme.surfaceContainerLow,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    user.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "@${user.username}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A sugestão `@everyone`: um ícone de grupo no lugar do avatar e a dica de quem o aviso alcança. */
@Composable
private fun EveryoneSuggestion(onPick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SUGGESTION_ROW)
            .clickable(onClick = onPick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Groups,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            EVERYONE_MENTION,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(Res.string.mention_everyone_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Altura de uma sugestão de menção: a de um alvo de toque. */
private val SUGGESTION_ROW = 48.dp

/** Linhas visíveis da lista de menções: seis e meia, para a meia linha de baixo mostrar que a lista rola. */
private const val MAX_SUGGESTION_ROWS = 6.5f

/** Opacidade do fundo de uma menção no campo, na cor da menção: marca o trecho sem tirar o contraste do texto. */
private const val MENTION_BACKGROUND_ALPHA = 0.18f

/** Última altura do teclado vista neste processo, para a gaveta já abrir certa em outra conversa. Só em memória. */
private object KeyboardMemory {
    var lastPx = 0
}

/** Altura da gaveta de emoji antes de o teclado ter aparecido alguma vez. */
private val DEFAULT_PANEL = 300.dp

/** Menos que isso não é teclado de verdade (barra de sugestões de um teclado físico, por exemplo). */
private val MIN_KEYBOARD = 120.dp

/** Altura da gaveta enquanto a busca dela usa o teclado: busca e duas fileiras de resultado. */
private val SEARCH_PANEL = 190.dp

/** Põe [text] no cursor (ou no lugar da seleção) e deixa o cursor depois dele. */
private fun insertAtCursor(value: TextFieldValue, text: String): TextFieldValue {
    val start = value.selection.min
    val updated = value.text.replaceRange(start, value.selection.max, text)
    return TextFieldValue(updated, TextRange(start + text.length))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActionsSheet(
    session: AccountSession,
    message: Message,
    users: Map<String, User>,
    offer: MessageActionOffer,
    pinned: Boolean,
    /** Os spoilers de texto da mensagem já mostrados: os links dos que continuam escondidos não entram na lista. */
    revealed: Set<Int>,
    onDismiss: () -> Unit,
    onReact: (emojiId: String?, unicode: String?) -> Unit,
    onMoreReactions: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit,
    onSelectText: () -> Unit,
    onShowReactors: () -> Unit,
    /** Os vídeos anexados da mensagem, que o menu oferece para baixar e compartilhar. */
    videos: List<AttachmentDto>,
    onSaveVideo: (AttachmentDto) -> Unit,
    onShareVideo: (AttachmentDto) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val recents by session.recentEmojis.items.collectAsStateWithLifecycle()
    val marks by session.emojiMarks.marks.collectAsStateWithLifecycle()
    val quick = remember(recents, serverEmojis, marks) { EmojiPickerModel.quickReactions(recents, serverEmojis, marks = marks) }
    val links = remember(message.content, revealed) { Markdown.linksIn(message.content, revealed) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            if (offer.react) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quick.forEach { ref ->
                        ReactionChoice(
                            onClick = {
                                session.recentEmojis.used(ref)
                                when (ref) {
                                    is EmojiRef.Unicode -> onReact(null, ref.char)
                                    is EmojiRef.Custom -> onReact(ref.id, null)
                                }
                                onDismiss()
                            },
                        ) {
                            when (ref) {
                                is EmojiRef.Unicode -> ReactionGlyph(session, null, ref.char)
                                is EmojiRef.Custom -> ReactionGlyph(session, ref.id, null)
                            }
                        }
                    }
                    ReactionChoice(onClick = onMoreReactions) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(Res.string.msg_react_more))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (offer.reactors) {
                SheetAction(Icons.Filled.EmojiEmotions, stringResource(Res.string.msg_view_reactions)) { onShowReactors(); onDismiss() }
            }
            if (offer.reply) {
                SheetAction(Icons.AutoMirrored.Filled.Reply, stringResource(Res.string.msg_reply)) { onReply(); onDismiss() }
            }
            if (offer.text) {
                SheetAction(Icons.Filled.ContentCopy, stringResource(Res.string.msg_copy)) {
                    clipboard.setText(AnnotatedString(copyableText(message.content, users)))
                    onDismiss()
                }
                SheetAction(Icons.Filled.SelectAll, stringResource(Res.string.msg_select)) {
                    onSelectText()
                    onDismiss()
                }
            }
            // Um par por vídeo; com mais de um, o nome do arquivo diz qual é.
            for (video in videos) {
                val suffix = if (videos.size > 1) " · ${video.displayName}" else ""
                SheetAction(Icons.Filled.Download, stringResource(Res.string.msg_save_video) + suffix) { onSaveVideo(video); onDismiss() }
                SheetAction(Icons.Filled.Share, stringResource(Res.string.msg_share_video) + suffix) { onShareVideo(video); onDismiss() }
            }
            if (links.isNotEmpty()) {
                MessageLinksSection(
                    links,
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        onDismiss()
                    },
                    onOpened = onDismiss,
                )
            }
            if (offer.pin) {
                SheetAction(Icons.Filled.PushPin, stringResource(if (pinned) Res.string.msg_unpin else Res.string.msg_pin)) {
                    onTogglePin()
                    onDismiss()
                }
            }
            if (offer.edit) {
                SheetAction(Icons.Filled.Edit, stringResource(Res.string.msg_edit)) { onEdit(); onDismiss() }
            }
            if (offer.delete) {
                SheetAction(Icons.Filled.Delete, stringResource(Res.string.msg_delete), destructive = true) { onDelete(); onDismiss() }
            }
        }
    }
}

@Composable
private fun ReactionChoice(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, destructive: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Spacer(Modifier.width(18.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PinnedSheet(session: AccountSession, pinned: List<Message>, users: Map<String, User>, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(pinned, users, query) { filterPinned(pinned, users, query) }
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(Res.string.chat_pinned), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (pinned.isNotEmpty()) {
                // O filtro é local: nada vai ao servidor enquanto se digita.
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(Res.string.chat_pinned_filter)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
            if (shown.isEmpty()) {
                Text(
                    stringResource(if (pinned.isEmpty()) Res.string.chat_pinned_empty else Res.string.chat_pinned_no_match),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(shown, key = { it.id }) { message ->
                    val author = message.authorId?.let { users[it] }
                    val name = message.externalAuthor?.name ?: author?.displayName ?: stringResource(Res.string.chat_unknown_user)
                    Row(Modifier.padding(vertical = 8.dp)) {
                        AuthorAvatar(session, author, message.webhookId, message.externalAuthor?.avatarUrl, name, size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                                if (message.webhookId != null) {
                                    Spacer(Modifier.width(6.dp))
                                    AppBadge()
                                }
                            }
                            MessagePreviewText(
                                session, message.content, users, serverEmojis.idByName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 4,
                                fallback = message.attachments.firstOrNull()?.previewName().orEmpty(),
                            )
                        }
                    }
                }
            }
        }
    }
}
