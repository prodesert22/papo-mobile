package chat.papo.mobile.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.ServerTheme
import chat.papo.mobile.data.api.UserConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val NoTheme: StateFlow<ServerTheme?> = MutableStateFlow(null)
private val NoConfig: StateFlow<UserConfig> = MutableStateFlow(UserConfig())

/**
 * O tema do que está aberto: o da conta ativa, se ela tem um próprio, senão o global ([global], que já envolve esta
 * chamada) com o modo que a conta guarda no servidor ([accountThemeSpec]). [content] fica sempre no mesmo lugar da
 * composição: trocar de tema (ou de conta) não pode recriar a navegação. Enquanto a conta ainda não leu o tema dela, vale o
 * global.
 */
@Composable
fun AccountTheme(session: AppSession, global: ThemeSpec, content: @Composable () -> Unit) {
    val activeId by session.accounts.activeId.collectAsStateWithLifecycle()
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val account = activeId?.let { sessions[it] }
    val chosen by (account?.theme?.state ?: NoTheme).collectAsStateWithLifecycle()
    val config by (account?.settings?.config ?: NoConfig).collectAsStateWithLifecycle()
    PapoTheme(accountThemeSpec(global, chosen, config.theme), content = content)
}

/**
 * O tema de uma conta. Um tema próprio do servidor escolhido no app manda. Sem ele vale o global, com o modo claro ou escuro
 * que a conta guarda no servidor ([serverTheme], o `theme` das preferências, que a web e o TUI também usam): "system", o padrão
 * do servidor, deixa o modo do app como está, senão quem nunca mexeu nisso perderia o escuro ou o OLED que escolheu no app; e o
 * escuro do servidor não tira o OLED, que é um escuro.
 */
fun accountThemeSpec(global: ThemeSpec, chosen: ServerTheme?, serverTheme: String): ThemeSpec {
    if (chosen is ServerTheme.Own) return chosen.spec
    return when (serverTheme) {
        "light" -> global.withMode(ThemeMode.Light)
        "dark" -> if (global.mode == ThemeMode.Oled || global.mode == ThemeMode.Dark) global else global.withMode(ThemeMode.Dark)
        else -> global
    }
}
