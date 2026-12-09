package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.doubleTapEmoji
import chat.papo.mobile.data.api.NotificationsConfig
import chat.papo.mobile.data.api.UserConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/**
 * As preferências da conta que o servidor guarda (`PUT /users/settings`): tema, notificações e exibição. É o mesmo
 * [chat.papo.mobile.account.AccountSettings] do Android: a mudança vale já, vai ao servidor logo depois e, se ele a recusa, o
 * valor volta e [failed] avisa. Um valor que o servidor não conhece não é enviado.
 */
object IosAccountPreferences {
    fun themes(): List<String> = THEMES

    fun fontSizes(): List<String> = FONT_SIZES

    fun densities(): List<String> = DENSITIES

    fun config(session: AccountSession): StateFlow<UserConfig> = session.settings.config

    /** O último envio falhou e o valor voltou ao do servidor. */
    fun failed(session: AccountSession): StateFlow<Boolean> = session.settings.failed

    fun clearFailure(session: AccountSession) = session.settings.clearFailure()

    /**
     * A exibição de [config], em pontos, para as telas aplicarem (`messageDisplayOf` do Android, pelo [IosMessageDisplay] das
     * conversas); um valor desconhecido vale como o padrão.
     */
    fun display(config: UserConfig): MessageDisplayValues = IosMessageDisplay.of(config.display)

    fun setTheme(session: AccountSession, value: String) = session.settings.update { it.withTheme(value) }

    fun setNotificationsEnabled(session: AccountSession, on: Boolean) =
        session.settings.update { it.withNotifications { n -> n.copy(enabled = on) } }

    fun setMentions(session: AccountSession, on: Boolean) =
        session.settings.update { it.withNotifications { n -> n.copy(mentions = on) } }

    fun setSound(session: AccountSession, on: Boolean) =
        session.settings.update { it.withNotifications { n -> n.copy(sound = on) } }

    fun setMessagePreview(session: AccountSession, on: Boolean) =
        session.settings.update { it.withNotifications { n -> n.copy(messagePreview = on) } }

    fun setFontSize(session: AccountSession, value: String) = session.settings.update { it.withFontSize(value) }

    fun setDensity(session: AccountSession, value: String) = session.settings.update { it.withDensity(value) }

    fun setShowTimestamps(session: AccountSession, on: Boolean) =
        session.settings.update { it.copy(display = it.display.copy(showTimestamps = on)) }

    fun setShowAvatars(session: AccountSession, on: Boolean) =
        session.settings.update { it.copy(display = it.display.copy(showAvatars = on)) }
}

private val THEMES = listOf("system", "light", "dark")
private val FONT_SIZES = listOf("small", "medium", "huge")
private val DENSITIES = listOf("compact", "normal", "comfortable")

internal fun UserConfig.withTheme(value: String): UserConfig = if (value in THEMES) copy(theme = value) else this

internal fun UserConfig.withFontSize(value: String): UserConfig =
    if (value in FONT_SIZES) copy(display = display.copy(fontSize = value)) else this

internal fun UserConfig.withDensity(value: String): UserConfig =
    if (value in DENSITIES) copy(display = display.copy(messageDensity = value)) else this

internal fun UserConfig.withNotifications(change: (NotificationsConfig) -> NotificationsConfig): UserConfig =
    copy(notifications = change(notifications))

/**
 * O emoji com que o toque duplo reage numa conta: [unicode] ou [serverId] (só um dos dois vem), com o nome do emoji do servidor
 * em [serverName] (ou o id, se a lista ainda não o tem). [own] diz que a conta tem o seu; senão vale o emoji do app.
 */
class DoubleTapEmojiValue(
    val own: Boolean,
    val unicode: String?,
    val serverId: String?,
    val serverName: String?,
)

/** O emoji do toque duplo por conta (o `DoubleTapEmojiStore` do Android), que vale no lugar do emoji do app. */
object IosDoubleTap {
    /** O que vale agora na conta, acompanhando a escolha do app e a lista de emojis do servidor. */
    fun resolved(graph: AppGraph, session: AccountSession): Flow<DoubleTapEmojiValue> =
        combine(session.doubleTapEmoji.emoji, graph.doubleTap.choice, session.emojis.state) { own, choice, server ->
            resolveDoubleTapEmoji(own, choice.emoji, server)
        }

    fun useUnicode(session: AccountSession, char: String) = session.doubleTapEmoji.set(EmojiRef.Unicode(char))

    fun useServerEmoji(session: AccountSession, id: String) = session.doubleTapEmoji.set(EmojiRef.Custom(id))

    /** A conta volta a usar o emoji do app. */
    fun reset(session: AccountSession) = session.doubleTapEmoji.set(null)
}

internal fun resolveDoubleTapEmoji(own: EmojiRef?, app: String, server: ServerEmojis): DoubleTapEmojiValue =
    when (val ref = doubleTapEmoji(own, app, server)) {
        is EmojiRef.Unicode -> DoubleTapEmojiValue(own != null, ref.char, null, null)
        is EmojiRef.Custom -> DoubleTapEmojiValue(own != null, null, ref.id, server.byId[ref.id]?.name ?: ref.id)
    }
