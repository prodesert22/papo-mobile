package chat.papo.mobile.platform

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.service.notification.StatusBarNotification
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
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationLine
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.chat.offersReply
import chat.papo.mobile.chat.pushTagPrefix
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.app_name
import chat.papo.mobile.resources.notif_action_mark_read
import chat.papo.mobile.resources.notif_action_reply
import chat.papo.mobile.resources.notif_hidden_text
import chat.papo.mobile.resources.notif_system_channel_dms
import chat.papo.mobile.resources.notif_system_channel_mentions
import chat.papo.mobile.resources.notif_system_channel_messages
import chat.papo.mobile.resources.notif_system_channel_push
import chat.papo.mobile.resources.notif_system_summary
import chat.papo.mobile.security.NotificationContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import java.util.concurrent.ConcurrentHashMap

/**
 * O canal dos pushes que o Android mostra sozinho (`default_notification_channel_id` no manifesto do app, que repete este
 * valor). É um canal do app, não de uma conta: o push não diz de que conta veio.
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
 *
 * Tudo se chama pela conta e pela conversa: a etiqueta de cada notificação é `papo.<conta>/c:<conversa>`, então nada de
 * uma conta cancela ou troca o de outra (regra 4), nem de duas contas do mesmo servidor. O som e a vibração ficam nas
 * configurações de cada canal do Android. [smallIcon] é o ícone de uma cor da barra de status.
 *
 * [content] diz o que a notificação mostra da mensagem, e é lido a cada uma: "ocultar na tela de bloqueio" deixa a versão
 * pública (a que aparece com o aparelho bloqueado) genérica, e "ocultar sempre" faz da notificação inteira um aviso
 * genérico, sem autor, texto nem foto.
 *
 * Só monta: o título, o texto pequeno, o ícone, se toca e se oferece "Responder" já vêm decididos em
 * [ConversationNotification]. As ações ("Marcar como lida" e "Responder") exigem o aparelho desbloqueado e vão ao
 * [NotificationActionReceiver] por [NotificationIntents].
 */
class AndroidSystemNotifier(
    context: Context,
    @param:DrawableRes private val smallIcon: Int,
    private val content: () -> NotificationContent = { NotificationContent.Show },
) : SystemNotifier {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)

    /** O rótulo com que os canais de cada conta foram criados; o grupo só é recriado se ele muda. */
    private val labels = ConcurrentHashMap<String, String>()

    override fun isPermissionGranted(): Boolean = manager.areNotificationsEnabled()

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
        val visible = content()
        // Sem conteúdo a mostrar não há o que decodificar: as fotos dos autores e o ícone grande nem chegam a ser lidos.
        val (people, largeIcon) = if (visible.genericAlways) {
            emptyMap<String, Person>() to null
        } else {
            withContext(Dispatchers.Default) { peopleOf(notification) to largeIconOf(notification.largeIcon) }
        }
        manager.notify(
            tag(notification.accountId, notification.conversationId),
            NOTIFICATION_ID,
            conversation(notification, channel, people, largeIcon, visible),
        )
        postSummaryIfAbsent(notification, visible)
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
        dropSummaryIfAlone(accountId, gone = tag)
    }

    override fun cancelPushes(accountId: String, conversationId: String) {
        val prefix = pushTagPrefix(conversationId)
        for (active in manager.activeNotifications) {
            if (active.packageName == app.packageName && active.tag?.startsWith(prefix) == true) manager.cancel(active.tag, active.id)
        }
    }

    override fun lockActions() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        for (active in manager.activeNotifications) {
            val tag = active.tag ?: continue
            // Só as notificações de conversa que o app montou têm ações; o resumo do grupo e os pushes do sistema, não.
            if (active.packageName != app.packageName || !tag.startsWith(TAG_PREFIX) || active.notification.actions.isNullOrEmpty()) continue
            val stripped = try {
                // `setActions()` vazio não basta: o `build()` só troca a lista quando há ação nova, e as antigas ficariam.
                android.app.Notification.Builder.recoverBuilder(app, active.notification)
                    .setActions()
                    .setOnlyAlertOnce(true)
                    .build()
                    .apply { actions = null }
            } catch (_: RuntimeException) {
                // A notificação não pôde ser refeita (o sistema a mudou): sai da barra em vez de ficar com botões que não agem.
                manager.cancel(tag, active.id)
                continue
            }
            manager.notify(tag, active.id, stripped)
        }
    }

    override fun cancelAccount(accountId: String) {
        for (active in activeOf(accountId)) manager.cancel(active.tag, active.id)
    }

    override fun removeAccount(accountId: String) {
        cancelAccount(accountId)
        manager.deleteNotificationChannelGroup(groupId(accountId))
        labels.remove(accountId)
    }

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
    ): android.app.Notification {
        val now = System.currentTimeMillis()
        if (visible.genericAlways) return genericConversation(n, channel, now)
        // O "eu" do estilo é quem aparece nas respostas dadas pela notificação ("Você"); as outras mensagens são de outras pessoas.
        val me = people.getValue(SELF_KEY)
        val style = NotificationCompat.MessagingStyle(me)
        if (n.kind == ConversationKind.Channel) style.setConversationTitle(n.heading).setGroupConversation(true)
        for (line in n.messages) {
            style.addMessage(line.text, line.at?.toEpochMilliseconds() ?: now, if (line.fromMe) me else people.getValue(personKey(line)))
        }
        val last = n.messages.last()
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(smallIcon)
            .setLargeIcon(largeIcon)
            .setStyle(style)
            .setContentTitle(n.heading)
            .setContentText(last.text)
            .setSubText(n.subText)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(groupKey(n.accountId))
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            // Uma troca que só atualiza (foto que chegou, resposta dada, volta depois de uma falha) não toca de novo.
            .setOnlyAlertOnce(!n.alert)
            .setWhen(last.at?.toEpochMilliseconds() ?: now)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(NotificationIntents.open(app, n))
            .addAction(markReadAction(n))
        if (offersReply(n.canReply, visible)) builder.addAction(replyAction(n))
        if (n.mentionCount > 0) builder.setNumber(n.mentionCount)
        if (visible.genericOnLockScreen) builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(channel))
        return builder.build()
    }

    /** "Marcar como lida". Com o aparelho bloqueado o sistema pede o desbloqueio antes de enviar a ação ao app. */
    private suspend fun markReadAction(n: ConversationNotification): NotificationCompat.Action =
        NotificationCompat.Action.Builder(0, getString(Res.string.notif_action_mark_read), NotificationIntents.markRead(app, n))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()

    /** "Responder", com o campo de texto na própria notificação. Mesma exigência de desbloqueio de [markReadAction]. */
    private suspend fun replyAction(n: ConversationNotification): NotificationCompat.Action {
        val label = getString(Res.string.notif_action_reply)
        val input = RemoteInput.Builder(NotificationIntents.REPLY_KEY).setLabel(label).build()
        return NotificationCompat.Action.Builder(0, label, NotificationIntents.reply(app, n))
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()
    }

    /** A notificação de uma conversa sem nada dela: nem autor, nem texto, nem foto, nem o nome do canal ou da conta. */
    private suspend fun genericConversation(n: ConversationNotification, channel: String, now: Long): android.app.Notification {
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(smallIcon)
            .setContentTitle(getString(Res.string.app_name))
            .setContentText(getString(Res.string.notif_hidden_text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(groupKey(n.accountId))
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(!n.alert)
            .setWhen(now)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(NotificationIntents.open(app, n))
            .addAction(markReadAction(n))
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
        if (labels[accountId] == label) return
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
        labels[accountId] = label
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

        /** A chave do "eu" do estilo, para o sistema reconhecer as respostas do próprio usuário. */
        const val SELF_KEY = "papo.self"

        fun personKey(line: NotificationLine) = line.authorKey ?: line.author
        fun groupId(accountId: String) = "papo.$accountId"
        fun groupKey(accountId: String) = "papo.$accountId"
        fun channelId(accountId: String, kind: String) = "papo.$accountId.$kind"
        /** O começo da etiqueta de toda notificação que o app monta, de qualquer conta (os pushes do sistema usam `papo:`). */
        const val TAG_PREFIX = "papo."

        fun tagPrefix(accountId: String) = "$TAG_PREFIX$accountId/"
        fun tag(accountId: String, conversationId: String) = tagPrefix(accountId) + "c:" + conversationId
        fun summaryTag(accountId: String) = tagPrefix(accountId) + "summary"
    }
}
