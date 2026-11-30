package chat.papo.mobile.platform

import android.content.res.Resources
import chat.papo.mobile.core.AppLanguage
import chat.papo.mobile.core.LanguageChoice
import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * O idioma do app escolhido nas configurações, em qualquer versão do Android (o idioma por app do sistema só existe do Android 13 em
 * diante, e o app não usa AppCompat). A escolha fica nas preferências do app; ela vale como o idioma padrão do processo
 * (`Locale.setDefault`), que é de onde leem os textos do Compose, as datas e horas e os nomes dos canais de notificação. "Idioma do
 * aparelho" devolve o idioma que o sistema tem agora. O sistema volta o padrão do processo ao dele quando o idioma do aparelho muda, e
 * por isso [apply] é chamado de novo ao criar a tela e ao mudar a configuração.
 */
class AndroidAppLanguage(
    private val prefs: AppPrefs,
    private val activities: ActivityHolder,
) : AppLanguage {
    private val _choice = MutableStateFlow(LanguageChoice.fromTag(prefs.getString(KEY)))
    override val choice: StateFlow<LanguageChoice> = _choice.asStateFlow()

    override fun choose(choice: LanguageChoice) {
        prefs.putString(KEY, choice.tag.ifEmpty { null })
        _choice.value = choice
        apply()
        // A tela refeita lê o idioma novo; o que o usuário digitava e a posição voltam do estado salvo.
        activities.current?.recreate()
    }

    override fun apply() {
        val target = localeOf(_choice.value)
        if (Locale.getDefault() != target) Locale.setDefault(target)
    }

    private fun localeOf(choice: LanguageChoice): Locale = when (choice) {
        LanguageChoice.System -> Resources.getSystem().configuration.locales[0]
        LanguageChoice.Portuguese -> Locale.forLanguageTag("pt-BR")
        else -> Locale.forLanguageTag(choice.tag)
    }

    private companion object {
        const val KEY = "app.language"
    }
}
