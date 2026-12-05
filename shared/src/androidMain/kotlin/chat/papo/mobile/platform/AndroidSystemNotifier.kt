package chat.papo.mobile.platform

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationActionSpec
import chat.papo.mobile.chat.NotificationDispatcher
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationImage
import chat.papo.mobile.chat.NotificationLine
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.PushPlacement
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.chat.actionSpec
import chat.papo.mobile.chat.carryPushLines
import chat.papo.mobile.chat.conversationTag
import chat.papo.mobile.chat.hasNewMessage
import chat.papo.mobile.chat.isConversationTagOf
import chat.papo.mobile.chat.isPushTagOf
import chat.papo.mobile.chat.mergePushLines
import chat.papo.mobile.chat.notificationName
import chat.papo.mobile.chat.notificationPreview
import chat.papo.mobile.chat.offersReply
import chat.papo.mobile.chat.placePush
import chat.papo.mobile.chat.pushTag
import chat.papo.mobile.chat.refinedLineTime
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.app_name
import chat.papo.mobile.resources.notif_action_mark_read
import chat.papo.mobile.resources.notif_action_reply
import chat.papo.mobile.resources.notif_hidden_text
import chat.papo.mobile.resources.notif_push_attachment
import chat.papo.mobile.resources.notif_system_channel_dms
import chat.papo.mobile.resources.notif_system_channel_mentions
import chat.papo.mobile.resources.notif_system_channel_messages
import chat.papo.mobile.resources.notif_system_channel_push
import chat.papo.mobile.resources.notif_system_summary
import chat.papo.mobile.resources.notif_system_unknown_user
import chat.papo.mobile.resources.notif_you
import chat.papo.mobile.security.NotificationContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import java.util.concurrent.ConcurrentHashMap

/**
 * O canal dos pushes (`default_notification_channel_id` no manifesto do app, que repete este valor): o dos que o app mostra
 * ([AndroidSystemNotifier.postPush]) e o dos que o Android mostrar sozinho se o app não puder. É um canal do app, não de uma
 * conta: o push não diz de que conta veio.
 */
const val PUSH_CHANNEL_ID = "papo.push"

/**
 * As notificações do Android. Cada conta tem um grupo de canais ("servidor · @usuário") com três canais: menções e
 * respostas e mensagens diretas (importância alta) e mensagens (padrão), os três com selo no ícone. Uma conversa com
 * menção sai num dos dois primeiros, com `setNumber(menções)`; sem menção, no terceiro, sem número.
 *
 * O selo do ícone vem das notificações que estão na barra: o Android não tem outro jeito de pôr um selo no ícone, e a
 * pessoa escolhe para o aparelho inteiro se ele é um ponto ou um número. Com o número (o padrão da Samsung), as menções
 * entram pelo `setNumber`; uma conversa sem menção também conta, porque o lançador conta ao menos um por notificação.
 * Cada conversa tem uma notificação (`MessagingStyle`) e as de uma conta se agrupam sob um resumo, que não entra no selo.
 * Ela aponta o atalho da conversa ([ConversationShortcuts]), e é por ele que o sistema a mostra como conversa, fechada em três
 * linhas: o título ao lado da hora, quem escreveu e a mensagem. Sem o atalho, o sistema junta o autor e o texto numa linha só.
 *
 * Tudo se chama pela conta e pela conversa: a etiqueta de cada notificação é `papo.<conta>/c:<conversa>`, então nada de
 * uma conta cancela ou troca o de outra (regra 4), nem de duas contas do mesmo servidor. O som e a vibração ficam nas
 * configurações de cada canal do Android. [smallIcon] é o ícone de uma cor da barra de status.
 *
 * [content] diz o que a notificação mostra da mensagem, e é lido a cada uma: "ocultar na tela de bloqueio" deixa a versão
 * pública (a que aparece com o aparelho bloqueado) genérica, e "ocultar sempre" faz da notificação inteira um aviso
 * genérico, sem autor, texto nem foto. Vale também para o push que o app mostra ([postPush]): a escolha mora nas preferências
 * do app, que se leem sem sessão.
 *
 * A linha de uma mensagem só com foto, GIF ou vídeo leva a miniatura ([NotificationLine.image]) no estilo do WhatsApp: o endereço
 * dela, de [NotificationImageProvider], vai na própria linha (`Message.setData`) e o sistema lê da memória do app, sem arquivo em
 * disco. Só com o conteúdo visível e o app desbloqueado ([imagesAllowed]); a versão pública da tela de bloqueio nunca tem imagem.
 *
 * Só monta: o título, o texto pequeno, o ícone, se toca e se oferece "Responder" já vêm decididos em
 * [ConversationNotification]. As ações ("Marcar como lida" e "Responder") exigem o aparelho desbloqueado e vão ao
 * [NotificationActionReceiver] (ou, com o app bloqueado, à [NotificationActionActivity]) por [NotificationIntents].
 * [pushColor] é a cor do push, a mesma que o manifesto dá ao Android (`default_notification_color`).
 */
class AndroidSystemNotifier(
    context: Context,
    @param:DrawableRes private val smallIcon: Int,
    @param:ColorRes private val pushColor: Int,
    private val content: () -> NotificationContent = { NotificationContent.Show },
) : SystemNotifier {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)
    private val shortcuts = ConversationShortcuts(app)

    /** O rótulo e o idioma com que os canais de cada conta foram criados; o grupo só é recriado se algum muda. */
    private val labels = ConcurrentHashMap<String, String>()

    /**
     * Serializa o que lê as notificações da barra e as troca ([post], [postPush], [refinePush]): o WebSocket e o push da mesma
     * mensagem chegam por threads diferentes, e sem isto os dois não veriam um ao outro e abririam duas notificações.
     */
    private val updates = Mutex()

    init {
        NotificationImages.attach(app)
    }

    override fun isPermissionGranted(): Boolean = manager.areNotificationsEnabled()

    /** Com o conteúdo escondido nunca; e só com o app desbloqueado (ou sem bloqueio): o depósito das imagens é fechado quando ele bloqueia. */
    override fun imagesAllowed(): Boolean = !content().genericAlways && NotificationImages.store.isServing()

    override suspend fun post(notification: ConversationNotification) {
        // Sem a permissão o `notify` falharia; e as notificações desligadas nas configurações já a negam em `isPermissionGranted`.
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!manager.areNotificationsEnabled()) return
        ensureChannels(notification.accountId, notification.accountLabel)
        val channel = when {
            notification.mentionCount <= 0 -> channelId(notification.accountId, MESSAGES)
            notification.kind == ConversationKind.Dm -> channelId(notification.accountId, DMS)
            else -> channelId(notification.accountId, MENTIONS)
        }
        val visible = if (notification.hideContent) NotificationContent.HideAlways else content()
        // Sem conteúdo a mostrar não há o que decodificar: as fotos dos autores e o ícone grande nem chegam a ser lidos.
        val (people, largeIcon) = if (visible.genericAlways) {
            emptyMap<String, Person>() to null
        } else {
            withContext(Dispatchers.Default) { peopleOf(notification) to largeIconOf(notification.largeIcon) }
        }
        updates.withLock {
            val tag = tag(notification.accountId, notification.conversationId)
            val shown = ownActive()
            val earlier = shown.firstOrNull { it.tag == tag && it.id == NOTIFICATION_ID }
            val pushes = shown.filter { it.tag == pushTag(notification.conversationId) && it.id == PUSH_NOTIFICATION_ID }
            // Uma troca sem mensagem nova (a WebSocket chegou depois do push que já pôs a mensagem na notificação) não toca de novo.
            val known = earlier?.let { lineIds(it.notification.extras) }.orEmpty().toSet()
            val update = if (hasNewMessage(notification.messages.map { it.messageId }, known)) notification else notification.copy(alert = false)
            val lines = if (visible.genericAlways) emptyList() else linesOf(update, people, earlier, pushes)
            val shortcut = publishShortcut(update.accountId, update.conversationId, update.heading, largeIcon, visible)
            manager.notify(tag, NOTIFICATION_ID, conversation(update, channel, people, largeIcon, visible, lines, shortcut))
            // As imagens das linhas que a notificação já não mostra saem da memória.
            NotificationImages.store.retain(tag, lines.filter { it.hasImage }.map { it.id })
            postSummaryIfAbsent(notification, visible)
            // A conversa tem uma notificação só: com esta, a que um push da mesma conversa deixou na barra sai (não há duas para o mesmo canal).
            // As linhas dela que o app ainda não tem já entraram em [lines].
            cancelPushes(notification.accountId, notification.conversationId)
        }
        shortcuts.hideFromLauncher(notification.accountId, notification.conversationId)
    }

    /**
     * Publica o atalho da conversa e devolve o id dele, para a notificação o apontar; antes dela, porque o sistema só o procura
     * quando ela chega. Nulo com o conteúdo escondido (lido outra vez: a escolha pode ter mudado desde [visible]) ou se o sistema
     * não o aceitou.
     */
    private suspend fun publishShortcut(
        accountId: String,
        conversationId: String,
        label: String,
        icon: Bitmap?,
        visible: NotificationContent,
    ): String? = withContext(Dispatchers.Default) {
        if (visible.genericAlways || content().genericAlways) null else shortcuts.publish(accountId, conversationId, label, icon)
    }

    /**
     * As linhas da notificação de [n]: as do app e, de [earlier] (a que ela troca) e das notificações de push [pushes] da
     * conversa, as linhas que vieram de um push e que o app ainda não tem ([carryPushLines]). Sem nada de push na barra são só as do app.
     */
    private fun linesOf(
        n: ConversationNotification,
        people: Map<String, Person>,
        earlier: StatusBarNotification?,
        pushes: List<StatusBarNotification>,
    ): List<ShownLine> {
        val now = System.currentTimeMillis()
        val me = people.getValue(SELF_KEY)
        val owner = tag(n.accountId, n.conversationId)
        val fresh = n.messages.map { line ->
            val sender = if (line.fromMe) me else people.getValue(personKey(line))
            val message = NotificationCompat.MessagingStyle.Message(line.text, line.at?.toEpochMilliseconds() ?: now, sender)
            shownLine(line.messageId.orEmpty(), message, owner, line.image, line.imageLabel)
        }
        val joined = earlier?.let { joinedIds(it.notification.extras) }.orEmpty()
        val previous = if (joined.isEmpty() || earlier == null) emptyList() else historyOf(earlier).lines
        val pushed = pushes.flatMap { historyOf(it).lines }
        if (previous.isEmpty() && pushed.isEmpty()) return fresh
        return carryPushLines(
            fresh = fresh,
            previous = previous + pushed,
            joined = joined.toSet() + pushed.mapNotNull { it.id.ifEmpty { null } },
            max = NotificationDispatcher.MAX_LINES,
            idOf = { it.id.ifEmpty { null } },
            atOf = { it.message.timestamp },
        )
    }

    /**
     * Põe a miniatura [image] em [message], como o WhatsApp mostra a foto sob a linha: o sistema lê o endereço do
     * [NotificationImageProvider], que entrega da memória, e a linha continua com o texto ("📷 Foto") onde a imagem não aparece (a
     * versão recolhida e a que o sistema não consegue ler). Sem imagem, sem id de linha ou com o depósito fechado (o app bloqueou),
     * a linha fica só com o texto. [owner] é a marca da notificação, a quem a imagem pertence.
     */
    private fun withImage(
        message: NotificationCompat.MessagingStyle.Message,
        owner: String,
        lineId: String?,
        image: NotificationImage?,
    ): NotificationCompat.MessagingStyle.Message {
        if (image == null || lineId.isNullOrEmpty()) return message
        NotificationImages.uriOf(app, owner, lineId, image.mimeType, image.bytes)?.let { message.setData(image.mimeType, it) }
        return message
    }

    /**
     * A linha [id] com [message] e a miniatura [image]. Sem [imageLabel] o texto de [message] é o rótulo do anexo e a imagem fica no
     * lugar dele ([withImage]). Com [imageLabel] o texto é a legenda: a imagem vai numa mensagem só dela, do mesmo autor e no mesmo
     * instante, logo antes, como no Discord; o Android mostra as duas juntas e, recolhida, a imagem pequena à direita. Sem a
     * imagem (o depósito fechou), a linha fica só com o texto.
     */
    private fun shownLine(
        id: String,
        message: NotificationCompat.MessagingStyle.Message,
        owner: String,
        image: NotificationImage?,
        imageLabel: String?,
    ): ShownLine {
        if (imageLabel == null || image == null || id.isEmpty()) return ShownLine(id, withImage(message, owner, id, image))
        val picture = withImage(NotificationCompat.MessagingStyle.Message(imageLabel, message.timestamp, message.person), owner, id, image)
        return ShownLine(id, message, picture.takeIf { it.dataUri != null })
    }

    /**
     * Cria o canal global dos pushes ([PUSH_CHANNEL_ID]) logo que o app abre: sem ele o Android mostraria o push no canal
     * "Diversos". Importância alta, com selo, como as menções. Criar de novo um canal que já existe não muda as escolhas
     * que a pessoa fez nele.
     */
    suspend fun ensurePushChannel() {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(PUSH_CHANNEL_ID, NotificationManager.IMPORTANCE_HIGH)
                .setName(getString(Res.string.notif_system_channel_push))
                .setShowBadge(true)
                .build(),
        )
    }

    override fun cancelConversation(accountId: String, conversationId: String) {
        val tag = tag(accountId, conversationId)
        manager.cancel(tag, NOTIFICATION_ID)
        NotificationImages.store.drop(tag)
        dropSummaryIfAlone(accountId, gone = tag)
    }

    override fun cancelPushes(accountId: String, conversationId: String) {
        NotificationImages.store.drop(pushTag(conversationId))
        for (active in manager.activeNotifications) {
            if (active.packageName == app.packageName && isPushTagOf(active.tag, conversationId)) manager.cancel(active.tag, active.id)
        }
    }

    /**
     * Mostra o push como uma notificação do app, equivalente à que o Android mostrava sozinho (o mesmo canal, ícone, cor,
     * cancelar ao tocar, e o toque que leva à mensagem) e com "Marcar como lida" e "Responder". Uma por conversa: o `id` é 0 e
     * a marca é a de [PushNotification.tag] (`papo:<canal>`), então um push da mesma conversa troca a notificação, e a
     * mensagem nova entra nela como mais uma linha (as que a notificação já mostra, [MAX_LINES] no máximo) e toca de novo.
     * Sem sessão o app só sabe o que o push traz: o autor e o texto, que o servidor monta como `autor: texto`
     * ([PushNotification.text]), e o título é o do autor. As linhas anteriores saem da própria notificação que está na barra:
     * nada é guardado fora dela, nem lido do disco cifrado, nem vai para registro (regras 5 e 8). Com "ocultar sempre" a
     * notificação é só o aviso genérico, uma por conversa, sem linhas.
     *
     * Antes disso, uma conversa que o app já avisou (a notificação `papo.<conta>/c:<canal>`, montada com o WebSocket) não ganha
     * uma segunda ([placePush]): com uma só dessas na barra, o push não cria a dele. Se ela já tem a mensagem, nada muda e nada
     * toca; senão a linha do push entra nela ([joinApp]). Com duas ou mais (duas contas do mesmo servidor no mesmo canal) o push não
     * sabe de que conta é, e a notificação dele sai como sempre; sem nenhuma, também.
     */
    override suspend fun postPush(push: PushNotification, variant: ActionVariant) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!manager.areNotificationsEnabled()) return
        // Com o app morto o canal pode não existir ainda; criar de novo um que existe não muda nada.
        ensurePushChannel()
        val visible = content()
        updates.withLock {
            when (val placement = placePush(appNotificationsOf(push.channelId), push.messageId) { lineIds(it.notification.extras).toSet() }) {
                PushPlacement.AlreadyShown -> return
                is PushPlacement.Join -> if (joinApp(placement.notification, push, variant, visible)) return
                PushPlacement.Own -> Unit
            }
            postOwnPush(push, variant, visible)
        }
    }

    private suspend fun postOwnPush(push: PushNotification, variant: ActionVariant, visible: NotificationContent) {
        if (visible.genericAlways) {
            val text = getString(Res.string.notif_hidden_text)
            val generic = pushBuilder(push, variant, visible)
                .setContentTitle(getString(Res.string.app_name))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            manager.notify(push.tag, PUSH_NOTIFICATION_ID, generic.build())
            return
        }
        val history = historyOf(activePush(push))
        val lines = mergeLine(history.lines, withKnownSender(history.lines, pushLine(push)))
        val me = Person.Builder().setName(getString(Res.string.notif_you)).setKey(SELF_KEY).build()
        // Sem sessão o push não sabe o nome da conversa, mas o atalho dela, de uma notificação anterior, sabe.
        val shortcut = withContext(Dispatchers.Default) { shortcuts.ofConversation(push.channelId) }
        manager.notify(push.tag, PUSH_NOTIFICATION_ID, pushNotification(push, variant, visible, lines, me, history.header, shortcut, alert = true))
    }

    /**
     * A linha que o push traz, só com o que ele diz: o autor e o texto (sem sessão, nada além disso). Uma mensagem sem texto (só
     * anexo ou embed) chega com o texto vazio, e a linha diz que veio algo: o push não diz o quê.
     */
    private suspend fun pushLine(push: PushNotification): ShownLine {
        val author = notificationName(push.text.author, getString(Res.string.notif_system_unknown_user))
        val text = notificationPreview(push.text.text, getString(Res.string.notif_push_attachment))
        val person = Person.Builder().setName(author).setKey(PUSH_PERSON_KEY + author).build()
        return ShownLine(push.messageId, NotificationCompat.MessagingStyle.Message(text, push.sentAtMillis ?: System.currentTimeMillis(), person))
    }

    /**
     * A linha de um push com a pessoa que a notificação já mostra com o mesmo nome, se houver: a mesma chave e a mesma foto.
     * Sem isso o Android trata a linha do push (só com o nome que o servidor manda) como outra pessoa, e o mesmo autor aparece
     * duas vezes, uma com foto e outra com a inicial. O nome do push é o que o servidor mostra (o nome de usuário, ou o nome
     * do autor do webhook); dentro de uma conversa, o mesmo nome é o mesmo autor. Quem é a própria conta não entra.
     */
    private fun withKnownSender(shown: List<ShownLine>, line: ShownLine): ShownLine {
        val name = line.message.person?.name?.toString() ?: return line
        val known = shown.lastOrNull { shownLine ->
            val person = shownLine.message.person
            person != null && person.key != SELF_KEY && person.name?.toString() == name
        }?.message?.person ?: return line
        return ShownLine(line.id, NotificationCompat.MessagingStyle.Message(line.message.text, line.message.timestamp, known), line.picture)
    }

    /**
     * Põe a linha de [push] na notificação [active], a que o app montou da conversa, em vez de criar outra. Parte da própria
     * notificação (como [restoreConversation]) e mantém a marca, o `id`, o canal da conta, o título, os ícones, o número e o
     * grupo; a linha entra no fim, com as [NotificationDispatcher.MAX_LINES] mais novas, e "Marcar como lida", "Responder" e o
     * toque passam a levar a mensagem do push, a mais nova. Toca como o app toca com uma mensagem nova (o canal da conta é quem
     * decide som e vibração). Escondido o conteúdo, ou numa notificação sem estilo, só os ids e o destino mudam. O id da linha
     * fica marcado como vindo de um push: se o WebSocket trouxer a mesma mensagem, a linha dele a substitui ([carryPushLines]).
     * Falso se [active] não guarda o que as ações precisam (não é uma das que o app monta): o push segue com a notificação dele.
     */
    private suspend fun joinApp(active: StatusBarNotification, push: PushNotification, variant: ActionVariant, visible: NotificationContent): Boolean {
        val tag = active.tag ?: return false
        val old = active.notification
        val spec = NotificationIntents.specOf(old.extras) ?: return false
        val accountId = spec.accountId ?: return false
        val target = push.target(System.currentTimeMillis())
        val newest = spec.copy(target = target)
        val builder = NotificationCompat.Builder(app, old)
        val style = if (visible.genericAlways) null else messagingStyleOf(old)
        val ids: List<String>
        var messageIds: List<String>? = null
        if (style == null) {
            ids = (lineIds(old.extras) + push.messageId).takeLast(NotificationDispatcher.MAX_LINES)
        } else {
            val shown = shownLines(old, style)
            val lines = mergeLine(shown, withKnownSender(shown, pushLine(push)))
            val last = lines.last().message
            builder.setStyle(restyled(style, lines)).setContentText(last.text).setWhen(last.timestamp)
            ids = lines.map { it.id }
            messageIds = styleIds(lines)
        }
        val joined = (joinedIds(old.extras) + push.messageId).filter { it in ids }
        builder
            .setOnlyAlertOnce(false)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(NotificationIntents.open(app, accountId, newest.conversationId, target))
            .addExtras(NotificationIntents.specExtras(newest, variant))
            .addExtras(lineExtras(messageIds ?: ids, joined))
            .clearActions()
            .addAction(markReadAction(newest, variant, getString(Res.string.notif_action_mark_read)))
        if (offersReply(newest.canReply, visible)) builder.addAction(replyAction(newest, variant, getString(Res.string.notif_action_reply)))
        manager.notify(tag, active.id, builder.build())
        return true
    }

    /**
     * Refaz, na notificação [active] do app, a linha que [joinApp] pôs para [push], com o que a sessão sabe de quem escreveu, sem
     * tocar. Só troca uma linha que veio de um push: a que o app montou já tem o nome e a foto. O resto da notificação (título,
     * ícones, ações) é o do app e não muda.
     */
    private fun refineJoined(active: StatusBarNotification, push: PushNotification, detail: PushDetail, authorIcon: Bitmap?) {
        val tag = active.tag ?: return
        val old = active.notification
        if (push.messageId !in joinedIds(old.extras)) return
        val style = messagingStyleOf(old) ?: return
        val lines = shownLines(old, style)
        val at = lines.indexOfFirst { it.id == push.messageId }
        if (at < 0) return
        // A linha pode já ter a pessoa que a notificação mostra com o mesmo nome ([withKnownSender]), com chave e foto. Sem uma
        // foto nova, trocá-la por uma pessoa só com o nome separaria o mesmo autor em dois.
        val current = lines[at].message.person
        if (authorIcon == null && detail.line.image == null && current?.name?.toString() == detail.line.author) return
        val person = Person.Builder().setName(detail.line.author)
        (detail.line.authorKey ?: current?.key?.takeIf { current.name?.toString() == detail.line.author })?.let(person::setKey)
        authorIcon?.let { person.setIcon(IconCompat.createWithBitmap(it)) }
        // A foto só aparece se o Android redesenhar a linha ([refinedLineTime]).
        val shownAt = lines[at].message.timestamp
        val time = refinedLineTime(shownAt, shownAt, gainsPicture = authorIcon != null && current?.icon == null)
        val refinedLine = shownLine(
            push.messageId, NotificationCompat.MessagingStyle.Message(detail.line.text, time, person.build()), tag, detail.line.image, detail.line.imageLabel,
        )
        val message = refinedLine.message
        val refined = lines.toMutableList().also { it[at] = refinedLine }
        val builder = NotificationCompat.Builder(app, old)
            .setStyle(restyled(style, refined))
            .addExtras(lineExtras(styleIds(refined), joinedIds(old.extras)))
            .setOnlyAlertOnce(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        if (at == refined.lastIndex) builder.setContentText(message.text)
        manager.notify(tag, active.id, builder.build())
        NotificationImages.store.retain(tag, refined.filter { it.hasImage }.map { it.id })
    }

    /**
     * [lines] com [sender] nas linhas do mesmo autor: a pessoa de uma linha que tem uma das [keys] (a do push cru, a do autor) ou
     * um dos [names]. Sem isso, a linha que ficou como o push chegou (sem foto, com a chave do push cru) e a linha refeita (com a
     * chave e a foto do autor) aparecem como duas pessoas. Dentro de uma conversa, o mesmo nome é o mesmo autor (como em
     * [withKnownSender]); a própria conta nunca muda. Texto, hora e imagem de cada linha ficam.
     */
    private fun withSender(lines: List<ShownLine>, sender: Person, keys: Set<String>, names: Set<String>): List<ShownLine> = lines.map { line ->
        val current = line.message.person
        val same = current != null && current.key != SELF_KEY && (current.key in keys || current.name?.toString() in names)
        if (!same) line else ShownLine(line.id, withPerson(line.message, sender), line.picture?.let { withPerson(it, sender) })
    }

    /** [message] com [person] no lugar de quem a escreveu; o texto, a hora, a imagem e os extras ficam. */
    private fun withPerson(message: NotificationCompat.MessagingStyle.Message, person: Person): NotificationCompat.MessagingStyle.Message {
        val copy = NotificationCompat.MessagingStyle.Message(message.text, message.timestamp, person)
        message.dataMimeType?.let { copy.setData(it, message.dataUri) }
        copy.extras.putAll(message.extras)
        return copy
    }

    /** O estilo de [old] com [lines] no lugar das linhas dele: quem a conta é, o título da conversa e se é de grupo ficam. */
    private fun restyled(old: NotificationCompat.MessagingStyle, lines: List<ShownLine>): NotificationCompat.MessagingStyle {
        val style = NotificationCompat.MessagingStyle(old.user).setGroupConversation(old.isGroupConversation)
        old.conversationTitle?.let { style.setConversationTitle(it) }
        addLines(style, lines)
        return style
    }

    /**
     * Refaz o push que está na barra com o que uma sessão sabe da conversa ([PushDetail]), sem tocar de novo: o título (`Servidor
     * #canal`, ou o servidor numa conversa direta), o ícone grande, e a linha deste push com o nome e a foto de quem escreveu. As outras linhas ficam
     * como estão. Parte da própria notificação (como [restoreConversation]): se ela já saiu, ou a linha mais nova já não é a
     * deste push, não há o que trocar, e nada é mostrado de novo. A escolha de privacidade é lida outra vez, porque pode ter
     * mudado desde o push; escondida, a notificação não ganha nome nem foto, e a versão pública da tela de bloqueio nunca os tem.
     */
    override suspend fun refinePush(push: PushNotification, detail: PushDetail) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val visible = content()
        if (visible.genericAlways) return
        val (authorIcon, largeIcon) = withContext(Dispatchers.Default) {
            detail.line.avatar?.let { NotificationAvatarIcon.circle(it.image) } to largeIconOf(detail.largeIcon)
        }
        updates.withLock {
            // O push que entrou na notificação do app (ver [joinApp]) se refaz lá; não há outra notificação dele.
            val inApp = appNotificationsOf(push.channelId).singleOrNull()?.takeIf { push.messageId in lineIds(it.notification.extras) }
            if (inApp != null) {
                refineJoined(inApp, push, detail, authorIcon)
                return
            }
            // Depois de decodificar: a pessoa pode ter dispensado a notificação nesse tempo, e então ela não volta.
            val active = activePush(push) ?: return
            val variant = NotificationIntents.variantOf(active.notification.extras) ?: return
            val history = historyOf(active)
            if (history.lines.lastOrNull()?.id != push.messageId) return
            val person = Person.Builder().setName(detail.line.author)
            detail.line.authorKey?.let(person::setKey)
            authorIcon?.let { person.setIcon(IconCompat.createWithBitmap(it)) }
            // A foto só aparece se o Android redesenhar a linha ([refinedLineTime]).
            val shown = history.lines.last().message
            val time = refinedLineTime(
                detail.line.at?.toEpochMilliseconds() ?: System.currentTimeMillis(),
                shown.timestamp,
                gainsPicture = authorIcon != null && shown.person?.icon == null,
            )
            val sender = person.build()
            val refinedLine = shownLine(
                push.messageId, NotificationCompat.MessagingStyle.Message(detail.line.text, time, sender), push.tag, detail.line.image,
                detail.line.imageLabel,
            )
            val rawName = notificationName(push.text.author, getString(Res.string.notif_system_unknown_user))
            val lines = withSender(mergeLine(history.lines, refinedLine), sender, setOfNotNull(PUSH_PERSON_KEY + rawName, detail.line.authorKey), setOf(rawName, detail.line.author))
            val header = PushHeader(
                title = detail.heading,
                conversationTitle = detail.heading,
                group = true,
                subText = detail.subText,
                largeIcon = largeIcon?.let { android.graphics.drawable.Icon.createWithBitmap(it) },
            )
            val me = Person.Builder().setName(detail.selfName).setKey(SELF_KEY).build()
            // Sem a conta (um push sem sessão que o índice não acha) não há atalho novo: vale o que uma notificação anterior publicou.
            val shortcut = detail.accountId?.let { publishShortcut(it, push.channelId, detail.heading, largeIcon, visible) }
                ?: withContext(Dispatchers.Default) { shortcuts.ofConversation(push.channelId) }
            manager.notify(push.tag, PUSH_NOTIFICATION_ID, pushNotification(push, variant, visible, lines, me, header, shortcut, alert = false))
            NotificationImages.store.retain(push.tag, lines.filter { it.hasImage }.map { it.id })
        }
        detail.accountId?.let { shortcuts.hideFromLauncher(it, push.channelId) }
    }

    /**
     * Uma linha de notificação: o id da mensagem (para trocá-la no lugar e saber se a mensagem já está lá; vazio se a notificação
     * não o guardou) e a linha do estilo.
     */
    private class ShownLine(
        val id: String,
        val message: NotificationCompat.MessagingStyle.Message,
        /** A mensagem só da imagem, que vai logo antes de [message] quando ele é a legenda ([shownLine]); nula sem ela. */
        val picture: NotificationCompat.MessagingStyle.Message? = null,
    ) {
        /** A linha mostra uma imagem do depósito ([NotificationImages]): no lugar do texto ou na mensagem só dela. */
        val hasImage: Boolean get() = message.dataUri != null || picture?.dataUri != null
    }

    /** Põe [lines] em [style], cada uma com a mensagem só da imagem antes da legenda, se tem. */
    private fun addLines(style: NotificationCompat.MessagingStyle, lines: List<ShownLine>) {
        for (line in lines) {
            line.picture?.let(style::addMessage)
            style.addMessage(line.message)
        }
    }

    /**
     * Os ids das mensagens do estilo de [lines], na ordem delas, para [EXTRA_LINE_IDS]: a mensagem só da imagem leva o id da linha
     * com [PICTURE_SUFFIX], e [shownLines] a junta de novo à legenda.
     */
    private fun styleIds(lines: List<ShownLine>): List<String> =
        lines.flatMap { line -> if (line.picture != null) listOf(line.id + PICTURE_SUFFIX, line.id) else listOf(line.id) }

    private fun mergeLine(lines: List<ShownLine>, added: ShownLine): List<ShownLine> =
        mergePushLines(lines, added, NotificationDispatcher.MAX_LINES) { it.id.ifEmpty { null } }

    /** O cabeçalho que uma sessão deu à notificação (ver [refinePush]); as linhas seguintes, sem sessão, o mantêm. */
    private class PushHeader(
        val title: CharSequence?,
        val conversationTitle: CharSequence?,
        val group: Boolean,
        val subText: CharSequence?,
        val largeIcon: android.graphics.drawable.Icon?,
    )

    private class PushHistory(val lines: List<ShownLine>, val header: PushHeader?)

    private fun activePush(push: PushNotification): StatusBarNotification? =
        manager.activeNotifications.firstOrNull { it.packageName == app.packageName && it.tag == push.tag && it.id == PUSH_NOTIFICATION_ID }

    /** As notificações do app que estão na barra. */
    private fun ownActive(): List<StatusBarNotification> = manager.activeNotifications.filter { it.packageName == app.packageName }

    /** As notificações que o app montou, com o WebSocket, para a conversa [conversationId]: uma por conta que a tem na barra. */
    private fun appNotificationsOf(conversationId: String): List<StatusBarNotification> =
        ownActive().filter { it.id == NOTIFICATION_ID && isConversationTagOf(it.tag, conversationId) }

    /** O estilo de mensagens de [notification], ou nulo se ela não tem (conteúdo escondido) ou o sistema a mudou. */
    private fun messagingStyleOf(notification: android.app.Notification): NotificationCompat.MessagingStyle? = try {
        NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
    } catch (_: RuntimeException) {
        null // o sistema mudou a notificação: recomeça só com a mensagem nova
    }

    /** As linhas de [style] com o id da mensagem de cada uma, que a notificação guardou; sem os ids (ou se não batem) ficam vazios. */
    private fun shownLines(notification: android.app.Notification, style: NotificationCompat.MessagingStyle): List<ShownLine> {
        val messages = style.messages
        val ids = notification.extras.getStringArray(EXTRA_LINE_IDS)?.takeIf { it.size == messages.size }
            ?: return messages.map { ShownLine("", it) }
        val lines = ArrayList<ShownLine>(messages.size)
        var index = 0
        while (index < messages.size) {
            val id = ids[index]
            // A mensagem só da imagem e a legenda logo depois dela são uma linha.
            if (id.endsWith(PICTURE_SUFFIX) && ids.getOrNull(index + 1) == id.removeSuffix(PICTURE_SUFFIX)) {
                lines += ShownLine(ids[index + 1], messages[index + 1], messages[index])
                index += 2
            } else {
                lines += ShownLine(id.takeUnless { it.endsWith(PICTURE_SUFFIX) }.orEmpty(), messages[index])
                index++
            }
        }
        return lines
    }

    /** O que a notificação da barra já mostra: as linhas (com o id da mensagem de cada uma) e o cabeçalho, se uma sessão o refez. */
    private fun historyOf(active: StatusBarNotification?): PushHistory {
        val notification = active?.notification ?: return PushHistory(emptyList(), null)
        val style = messagingStyleOf(notification) ?: return PushHistory(emptyList(), null)
        val lines = shownLines(notification, style)
        val header = if (notification.extras.getBoolean(EXTRA_PUSH_REFINED)) {
            PushHeader(
                title = notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE),
                conversationTitle = style.conversationTitle,
                group = style.isGroupConversation,
                subText = notification.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT),
                largeIcon = notification.getLargeIcon(),
            )
        } else {
            null
        }
        return PushHistory(lines, header)
    }

    /** A parte da notificação de push que não muda com o conteúdo: canal, ícone, cor, toque e botões ("Marcar como lida" e "Responder"). */
    private suspend fun pushBuilder(push: PushNotification, variant: ActionVariant, visible: NotificationContent): NotificationCompat.Builder {
        val spec = push.actionSpec(System.currentTimeMillis())
        val builder = NotificationCompat.Builder(app, PUSH_CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setColor(ContextCompat.getColor(app, pushColor))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(NotificationIntents.openPush(app, push))
            .addExtras(NotificationIntents.specExtras(spec, variant))
            .addAction(markReadAction(spec, variant, getString(Res.string.notif_action_mark_read)))
        if (offersReply(spec.canReply, visible)) builder.addAction(replyAction(spec, variant, getString(Res.string.notif_action_reply)))
        if (visible.genericOnLockScreen) builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(PUSH_CHANNEL_ID))
        return builder
    }

    /**
     * A notificação de push da conversa com [lines] (a mais nova é a do [push], e é a que "Marcar como lida" e o toque
     * alcançam). Sem [header] o título é o de quem escreveu a mais nova e a conversa é tratada como de grupo, para o sistema
     * mostrar o nome de cada linha. [shortcut] é o atalho da conversa, se há. [alert] toca; sem ele a troca é silenciosa.
     */
    private suspend fun pushNotification(
        push: PushNotification,
        variant: ActionVariant,
        visible: NotificationContent,
        lines: List<ShownLine>,
        me: Person,
        header: PushHeader?,
        shortcut: String?,
        alert: Boolean,
    ): android.app.Notification {
        val style = NotificationCompat.MessagingStyle(me).setGroupConversation(header?.group ?: true)
        header?.conversationTitle?.let { style.setConversationTitle(it) }
        addLines(style, lines)
        val last = lines.last().message
        val builder = pushBuilder(push, variant, visible)
            .setContentTitle(header?.title ?: last.person?.name)
            .setContentText(last.text)
            .setStyle(style)
            .setShortcutId(shortcut)
            .setWhen(last.timestamp)
            .setShowWhen(true)
            .setOnlyAlertOnce(!alert)
            .addExtras(lineExtras(styleIds(lines), emptyList()))
            .addExtras(Bundle().apply { putBoolean(EXTRA_PUSH_REFINED, header != null) })
        header?.subText?.let(builder::setSubText)
        header?.largeIcon?.let(builder::setLargeIcon)
        return builder.build()
    }

    override fun moveActionsToUnlock() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        for (active in manager.activeNotifications) {
            val tag = active.tag ?: continue
            if (active.packageName != app.packageName || !(tag.startsWith(TAG_PREFIX) || tag.startsWith(PUSH_TAG_PREFIX))) continue
            // Só as notificações que o app montou guardam o que as ações precisam; o resumo do grupo, não.
            val extras = active.notification.extras
            val spec = NotificationIntents.specOf(extras) ?: continue
            if (NotificationIntents.variantOf(extras) == ActionVariant.Activity) continue
            val old = active.notification.actions.orEmpty()
            if (old.isEmpty()) continue
            val moved = try {
                val actions = unlockActions(old, spec, active.notification.channelId)
                if (actions.isEmpty()) continue
                // Aqui `setActions` sempre leva ao menos uma ação, e então troca a lista: com uma lista vazia o `build()` deixaria as antigas.
                android.app.Notification.Builder.recoverBuilder(app, active.notification)
                    .setActions(*actions)
                    .addExtras(NotificationIntents.specExtras(spec, ActionVariant.Activity))
                    .setOnlyAlertOnce(true)
                    .build()
            } catch (_: RuntimeException) {
                // A notificação não pôde ser refeita (o sistema a mudou): sai da barra em vez de ficar com botões que não agem.
                manager.cancel(tag, active.id)
                continue
            }
            manager.notify(tag, active.id, moved)
        }
    }

    /** Os botões de [old] pelo caminho da [NotificationActionActivity], com os mesmos rótulos (a notificação já os tem). */
    private fun unlockActions(
        old: Array<out android.app.Notification.Action>,
        spec: NotificationActionSpec,
        channel: String,
    ): Array<out android.app.Notification.Action> {
        val rebuilt = NotificationCompat.Builder(app, channel)
        for (action in old) {
            when (action.semanticAction) {
                android.app.Notification.Action.SEMANTIC_ACTION_MARK_AS_READ ->
                    rebuilt.addAction(markReadAction(spec, ActionVariant.Activity, action.title.toString()))
                android.app.Notification.Action.SEMANTIC_ACTION_REPLY ->
                    rebuilt.addAction(replyAction(spec, ActionVariant.Activity, action.title.toString()))
            }
        }
        // Só para ler as ações já no formato do sistema; esta notificação nunca é mostrada.
        return rebuilt.build().actions.orEmpty()
    }

    override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val own = accountId?.let { tag(it, conversationId) }
        for (active in manager.activeNotifications) {
            val tag = active.tag ?: continue
            val isPush = isPushTagOf(tag, conversationId)
            if (active.packageName != app.packageName || !(isPush || tag == own)) continue
            val restored = try {
                android.app.Notification.Builder.recoverBuilder(app, active.notification)
                    .setOnlyAlertOnce(true)
                    .apply {
                        if (isPush && failure != null) setContentText(failure).setStyle(android.app.Notification.BigTextStyle().bigText(failure))
                    }
                    .build()
            } catch (_: RuntimeException) {
                continue
            }
            manager.notify(tag, active.id, restored)
        }
    }

    override fun cancelAccount(accountId: String) {
        for (active in activeOf(accountId)) manager.cancel(active.tag, active.id)
        NotificationImages.store.dropPrefix(tagPrefix(accountId))
    }

    override fun removeAccount(accountId: String) {
        cancelAccount(accountId)
        manager.deleteNotificationChannelGroup(groupId(accountId))
        labels.remove(accountId)
        shortcuts.forgetAccount(accountId)
    }

    override fun forgetConversations() = shortcuts.forgetAll()

    /**
     * Quem escreveu cada linha, uma `Person` por autor: com a chave dele (o Android junta as linhas de quem tem a mesma
     * chave) e a imagem em círculo, se ela veio. Sem imagem o sistema desenha a inicial do nome.
     */
    private fun peopleOf(n: ConversationNotification): Map<String, Person> {
        val people = HashMap<String, Person>()
        // A resposta do próprio usuário usa o "eu" do estilo, não uma pessoa à parte.
        for (line in n.messages.filterNot { it.fromMe }) {
            people.getOrPut(personKey(line)) {
                val builder = Person.Builder().setName(line.author)
                line.authorKey?.let(builder::setKey)
                line.avatar?.let { NotificationAvatarIcon.circle(it.image) }?.let { builder.setIcon(IconCompat.createWithBitmap(it)) }
                builder.build()
            }
        }
        // O "eu" do estilo, com a foto da conta quando ela veio: é quem aparece nas respostas dadas pela notificação.
        val me = Person.Builder().setName(n.selfName).setKey(SELF_KEY)
        n.selfAvatar?.let { NotificationAvatarIcon.circle(it.image) }?.let { me.setIcon(IconCompat.createWithBitmap(it)) }
        people[SELF_KEY] = me.build()
        return people
    }

    /** O ícone grande: a imagem do servidor ou da pessoa em círculo, ou as iniciais; nulo se a imagem não é legível. */
    private fun largeIconOf(icon: NotificationIcon): Bitmap? = when (icon) {
        is NotificationIcon.Image -> NotificationAvatarIcon.circle(icon.avatar.image)
        is NotificationIcon.Initials -> NotificationAvatarIcon.initialsCircle(icon.text, icon.colorSeed)
    }

    private suspend fun conversation(
        n: ConversationNotification,
        channel: String,
        people: Map<String, Person>,
        largeIcon: Bitmap?,
        visible: NotificationContent,
        lines: List<ShownLine>,
        shortcut: String?,
    ): android.app.Notification {
        val now = System.currentTimeMillis()
        if (visible.genericAlways) return genericConversation(n, channel, now)
        // O "eu" do estilo é quem aparece nas respostas dadas pela notificação ("Você"); as outras mensagens são de outras pessoas.
        val me = people.getValue(SELF_KEY)
        // De grupo também numa conversa direta: assim o nome de quem escreveu tem a linha dele, abaixo do título.
        val style = NotificationCompat.MessagingStyle(me).setConversationTitle(n.heading).setGroupConversation(true)
        addLines(style, lines)
        val last = lines.last().message
        val spec = n.actionSpec()
        val own = n.messages.mapNotNullTo(HashSet()) { it.messageId }
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(smallIcon)
            .setLargeIcon(largeIcon)
            .setStyle(style)
            .setShortcutId(shortcut)
            .setContentTitle(n.heading)
            .setContentText(last.text)
            .setSubText(n.subText)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(groupKey(n.accountId))
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            // Uma troca que só atualiza (foto que chegou, resposta dada, volta depois de uma falha) não toca de novo.
            .setOnlyAlertOnce(!n.alert)
            .setSilent(n.silent)
            .setWhen(last.timestamp)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(NotificationIntents.open(app, n))
            .addExtras(NotificationIntents.specExtras(spec, ActionVariant.Receiver))
            .addExtras(lineExtras(styleIds(lines), lines.map { it.id }.filter { it.isNotEmpty() && it !in own }))
            .addAction(markReadAction(spec, ActionVariant.Receiver, getString(Res.string.notif_action_mark_read)))
        if (offersReply(n.canReply, visible)) builder.addAction(replyAction(spec, ActionVariant.Receiver, getString(Res.string.notif_action_reply)))
        if (n.mentionCount > 0) builder.setNumber(n.mentionCount)
        if (visible.genericOnLockScreen) builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(channel))
        return builder.build()
    }

    /**
     * "Marcar como lida". Com o aparelho bloqueado o sistema pede o desbloqueio antes de enviar a ação ao app. Quem a recebe é
     * o receptor ([ActionVariant.Receiver]) ou, quando só a digital abre a sessão, a activity que a pede ([ActionVariant.Activity],
     * que mostra uma tela e por isso avisa o sistema).
     */
    private fun markReadAction(spec: NotificationActionSpec, variant: ActionVariant, label: String): NotificationCompat.Action =
        NotificationCompat.Action.Builder(0, label, NotificationIntents.markRead(app, spec, variant))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(variant == ActionVariant.Activity)
            .setAuthenticationRequired(true)
            .build()

    /** "Responder", com o campo de texto na própria notificação. Mesma exigência de desbloqueio e mesmos caminhos de [markReadAction]. */
    private fun replyAction(spec: NotificationActionSpec, variant: ActionVariant, label: String): NotificationCompat.Action {
        val input = RemoteInput.Builder(NotificationIntents.REPLY_KEY).setLabel(label).build()
        return NotificationCompat.Action.Builder(0, label, NotificationIntents.reply(app, spec, variant))
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(variant == ActionVariant.Activity)
            .setAuthenticationRequired(true)
            .build()
    }

    /** A notificação de uma conversa sem nada dela: nem autor, nem texto, nem foto, nem o nome do canal ou da conta. */
    private suspend fun genericConversation(n: ConversationNotification, channel: String, now: Long): android.app.Notification {
        val spec = n.actionSpec()
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(smallIcon)
            .setContentTitle(getString(Res.string.app_name))
            .setContentText(getString(Res.string.notif_hidden_text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(groupKey(n.accountId))
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(!n.alert)
            .setSilent(n.silent)
            .setWhen(now)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(NotificationIntents.open(app, n))
            .addExtras(NotificationIntents.specExtras(spec, ActionVariant.Receiver))
            // Sem conteúdo a mostrar a notificação ainda guarda os ids das mensagens (só ids), para um push da conversa saber que a mensagem já foi avisada.
            .addExtras(lineExtras(n.messages.map { it.messageId.orEmpty() }, emptyList()))
            .addAction(markReadAction(spec, ActionVariant.Receiver, getString(Res.string.notif_action_mark_read)))
        if (n.mentionCount > 0) builder.setNumber(n.mentionCount)
        return builder.build()
    }

    /** O que a tela de bloqueio mostra no lugar da notificação com o conteúdo privado: só que há uma mensagem nova. */
    private suspend fun publicVersion(channel: String): android.app.Notification =
        NotificationCompat.Builder(app, channel)
            .setSmallIcon(smallIcon)
            .setContentTitle(getString(Res.string.app_name))
            .setContentText(getString(Res.string.notif_hidden_text))
            .build()

    /** O resumo do grupo da conta; o sistema só mostra o grupo recolhido com ele. Fica enquanto houver conversa. */
    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private suspend fun postSummaryIfAbsent(n: ConversationNotification, visible: NotificationContent) {
        val tag = summaryTag(n.accountId)
        if (activeOf(n.accountId).any { it.tag == tag }) return
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            android.app.PendingIntent.getActivity(app, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val summary = NotificationCompat.Builder(app, channelId(n.accountId, MESSAGES))
            .setSmallIcon(smallIcon)
            .setContentTitle(if (visible.genericAlways) getString(Res.string.app_name) else n.accountLabel)
            .setContentText(getString(Res.string.notif_system_summary))
            .setGroup(groupKey(n.accountId))
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setContentIntent(open)
        if (visible.genericOnLockScreen) {
            summary.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(channelId(n.accountId, MESSAGES)))
        }
        manager.notify(tag, NOTIFICATION_ID, summary.build())
    }

    /**
     * Saiu a última conversa da conta: o resumo sozinho não diz nada. O sistema cancela de forma assíncrona, então a conversa
     * que acabou de sair ([gone]) ainda pode vir na lista das ativas e não conta.
     */
    private fun dropSummaryIfAlone(accountId: String, gone: String) {
        val summary = summaryTag(accountId)
        val active = activeOf(accountId)
        if (active.any { it.tag == summary } && active.none { it.tag != summary && it.tag != gone }) manager.cancel(summary, NOTIFICATION_ID)
    }

    private fun activeOf(accountId: String): List<StatusBarNotification> {
        val prefix = tagPrefix(accountId)
        return manager.activeNotifications.filter { it.packageName == app.packageName && it.tag?.startsWith(prefix) == true }
    }

    private suspend fun ensureChannels(accountId: String, label: String) {
        // O nome dos canais segue o idioma: trocá-lo (idioma do aparelho ou do app) refaz os canais, sem mudar as escolhas da pessoa neles.
        val stamp = label + "|" + java.util.Locale.getDefault().toLanguageTag()
        if (labels[accountId] == stamp) return
        val group = groupId(accountId)
        manager.createNotificationChannelGroup(NotificationChannelGroupCompat.Builder(group).setName(label).build())
        // O canal de mensagens das versões até a 0.10.3 era sem selo, e o selo de um canal criado não muda: ele dá lugar
        // a um canal novo. Apagar um canal que não existe não faz nada.
        manager.deleteNotificationChannel(channelId(accountId, LEGACY_MESSAGES))
        manager.createNotificationChannelsCompat(
            listOf(
                channel(accountId, MENTIONS, getString(Res.string.notif_system_channel_mentions), NotificationManager.IMPORTANCE_HIGH, badge = true),
                channel(accountId, DMS, getString(Res.string.notif_system_channel_dms), NotificationManager.IMPORTANCE_HIGH, badge = true),
                channel(accountId, MESSAGES, getString(Res.string.notif_system_channel_messages), NotificationManager.IMPORTANCE_DEFAULT, badge = true),
            ),
        )
        labels[accountId] = stamp
    }

    private fun channel(accountId: String, kind: String, name: String, importance: Int, badge: Boolean) =
        NotificationChannelCompat.Builder(channelId(accountId, kind), importance)
            .setName(name)
            .setGroup(groupId(accountId))
            .setShowBadge(badge)
            .build()

    private companion object {
        const val MENTIONS = "mentions"
        const val DMS = "dms"
        /** O canal de mensagens, com selo no ícone (desde a 0.10.4). */
        const val MESSAGES = "messages.badge"

        /** O canal de mensagens sem selo das versões até a 0.10.3, apagado ao criar o novo. */
        const val LEGACY_MESSAGES = "messages"

        /** Uma notificação por etiqueta: a etiqueta já distingue a conversa, então o número é fixo. */
        const val NOTIFICATION_ID = 1

        /** O número das notificações de push: 0, como o do Firebase, e a etiqueta de [PushNotification.tag] as distingue. */
        const val PUSH_NOTIFICATION_ID = 0

        /** O começo da etiqueta de todo push (`papo:<canal>`, ou `papo:<canal>:<mensagem>` do Android), de qualquer conversa. */
        const val PUSH_TAG_PREFIX = "papo:"

        /**
         * Nos extras de toda notificação de mensagens (a do app e a do push): os ids das mensagens das linhas, na ordem delas, para uma
         * linha se trocar no lugar e um push saber se a mensagem já foi avisada. Só ids, nunca o texto (regras 5 e 8).
         */
        const val EXTRA_LINE_IDS = "chat.papo.mobile.LINE_IDS"

        /** Nos extras da notificação do app: os ids das linhas que vieram de um push e que o app ainda não trouxe pelo WebSocket. */
        const val EXTRA_JOINED_IDS = "chat.papo.mobile.JOINED_IDS"

        /** Os ids das mensagens das linhas, sem as mensagens só da imagem ([PICTURE_SUFFIX]). */
        fun lineIds(extras: Bundle?): List<String> =
            extras?.getStringArray(EXTRA_LINE_IDS)?.filter { it.isNotEmpty() && !it.endsWith(PICTURE_SUFFIX) }.orEmpty()

        /** O fim do id, em [EXTRA_LINE_IDS], da mensagem só da imagem que vai antes da legenda da mesma linha. */
        const val PICTURE_SUFFIX = "#picture"

        fun joinedIds(extras: Bundle?): List<String> = extras?.getStringArray(EXTRA_JOINED_IDS)?.toList().orEmpty()

        fun lineExtras(ids: List<String>, joined: List<String>): Bundle = Bundle().apply {
            putStringArray(EXTRA_LINE_IDS, ids.toTypedArray())
            putStringArray(EXTRA_JOINED_IDS, joined.toTypedArray())
        }

        /** Nos extras do push: uma sessão já refez o cabeçalho (título, ícone grande), que as linhas seguintes mantêm. */
        const val EXTRA_PUSH_REFINED = "chat.papo.mobile.push.REFINED"

        /** O começo da chave de quem escreveu um push sem sessão, que só tem o nome: o sistema junta as linhas da mesma chave. */
        const val PUSH_PERSON_KEY = "papo.push:"

        /** A chave do "eu" do estilo, para o sistema reconhecer as respostas do próprio usuário. */
        const val SELF_KEY = "papo.self"

        fun personKey(line: NotificationLine) = line.authorKey ?: line.author
        fun groupId(accountId: String) = "papo.$accountId"
        fun groupKey(accountId: String) = "papo.$accountId"
        fun channelId(accountId: String, kind: String) = "papo.$accountId.$kind"
        /** O começo da etiqueta de toda notificação que o app monta, de qualquer conta (os pushes do sistema usam `papo:`). */
        const val TAG_PREFIX = "papo."

        fun tagPrefix(accountId: String) = "$TAG_PREFIX$accountId/"
        fun tag(accountId: String, conversationId: String) = conversationTag(accountId, conversationId)
        fun summaryTag(accountId: String) = tagPrefix(accountId) + "summary"
    }
}
