package chat.papo.mobile.core

import kotlinx.coroutines.flow.StateFlow

/** O idioma da interface que a pessoa escolhe nas configurações do app; [System] segue o do aparelho. */
enum class LanguageChoice(val tag: String) {
    System(""),
    Portuguese("pt"),
    English("en"),
    Spanish("es"),
    ;

    companion object {
        /** A escolha gravada como [tag]; o que não é um idioma do app (ou não está gravado) vale [System]. */
        fun fromTag(tag: String?): LanguageChoice = entries.firstOrNull { it.tag == tag } ?: System
    }
}

/**
 * O idioma do app, escolhido dentro dele e não só no sistema inteiro. Vale para os textos, as datas e as horas, os nomes dos
 * canais de notificação e tudo o mais que lê o idioma do processo. A escolha fica nas preferências do app (não é dado de ninguém).
 */
interface AppLanguage {
    /** A escolha de agora. */
    val choice: StateFlow<LanguageChoice>

    /** Passa a valer [choice]: grava, troca o idioma do processo e refaz a tela que está aberta. */
    fun choose(choice: LanguageChoice)

    /**
     * Põe o idioma escolhido no processo. Quem cria uma tela chama de novo: o sistema devolve o idioma dele quando o do aparelho
     * muda, e a escolha do app tem de voltar a valer.
     */
    fun apply()
}
