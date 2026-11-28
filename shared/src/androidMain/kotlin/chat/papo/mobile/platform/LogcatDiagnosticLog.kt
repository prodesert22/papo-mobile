package chat.papo.mobile.platform

import android.util.Log
import chat.papo.mobile.core.DiagnosticLog

/**
 * Diagnóstico no logcat sob a tag [tag], desligado por padrão: só escreve depois de
 * `adb shell setprop log.tag.<tag> DEBUG`. A propriedade é lida a cada linha, então vale ligar com o app aberto.
 */
internal class LogcatDiagnosticLog(private val tag: String) : DiagnosticLog {
    override val enabled: Boolean get() = Log.isLoggable(tag, Log.DEBUG)

    override fun write(line: String) {
        Log.d(tag, line)
    }
}
