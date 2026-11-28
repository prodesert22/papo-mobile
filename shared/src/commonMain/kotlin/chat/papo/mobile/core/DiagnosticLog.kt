package chat.papo.mobile.core

/**
 * Registro de diagnóstico que a plataforma liga sob demanda (no Android, `adb shell setprop log.tag.<tag> DEBUG`).
 * Desligado, [enabled] é falso e nada é montado nem escrito.
 *
 * Quem escreve nunca passa cookie, senha, endereço de servidor, id de usuário ou conteúdo de mensagem (regra 5): só
 * estados, tempos, códigos HTTP e nomes de classe de erro.
 */
interface DiagnosticLog {
    val enabled: Boolean

    fun write(line: String)
}

/** Escreve [line] se o registro existe e está ligado; o texto só é montado nesse caso. */
inline fun DiagnosticLog?.log(line: () -> String) {
    if (this != null && enabled) write(line())
}
