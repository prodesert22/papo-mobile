package chat.papo.mobile.platform

import android.content.Context
import android.text.format.DateFormat
import chat.papo.mobile.core.DateTimeFormatter
import kotlinx.datetime.TimeZone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.time.Instant

/**
 * Datas e horas no jeito do idioma do app: `DateFormat.getBestDateTimePattern` escolhe a ordem do dia e do mês, e o relógio é o de 12
 * ou 24 horas que a pessoa configurou no aparelho ([DateFormat.is24HourFormat]). O idioma é lido a cada chamada (o app o troca nas
 * configurações, com a tela aberta); o padrão de cada idioma fica guardado, e o `SimpleDateFormat`, que não é seguro entre threads, é feito a cada uso.
 */
class AndroidDateTimeFormatter(context: Context) : DateTimeFormatter {
    private val app = context.applicationContext
    private val patterns = HashMap<Pair<Locale, String>, String>()

    override fun dateTime(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMd" + hour() + "m")

    override fun time(instant: Instant, zone: TimeZone): String = format(instant, zone, hour() + "m")

    override fun date(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMd")

    /** `H` com o relógio de 24 horas, `h` (e o AM/PM do idioma) com o de 12. */
    private fun hour(): String = if (DateFormat.is24HourFormat(app)) "H" else "h"

    private fun format(instant: Instant, zone: TimeZone, skeleton: String): String {
        val locale = Locale.getDefault()
        val pattern = synchronized(patterns) { patterns.getOrPut(locale to skeleton) { DateFormat.getBestDateTimePattern(locale, skeleton) } }
        val format = SimpleDateFormat(pattern, locale)
        format.timeZone = java.util.TimeZone.getTimeZone(zone.id)
        return format.format(Date(instant.toEpochMilliseconds()))
    }
}
