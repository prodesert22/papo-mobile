package chat.papo.mobile.platform

import android.text.format.DateFormat
import chat.papo.mobile.core.DateTimeFormatter
import kotlinx.datetime.TimeZone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.time.Instant

/**
 * Datas e horas no jeito do idioma do aparelho: `DateFormat.getBestDateTimePattern` escolhe a ordem do dia e do mês e, com o
 * esqueleto `j`, o relógio de 12 ou 24 horas que a pessoa configurou. O idioma é lido a cada chamada (muda com o idioma por app,
 * no Android 13 ou mais); o padrão de cada idioma fica guardado, e o `SimpleDateFormat`, que não é seguro entre threads, é feito a cada uso.
 */
class AndroidDateTimeFormatter : DateTimeFormatter {
    private val patterns = HashMap<Pair<Locale, String>, String>()

    override fun dateTime(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMdjm")

    override fun time(instant: Instant, zone: TimeZone): String = format(instant, zone, "jm")

    override fun date(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMd")

    private fun format(instant: Instant, zone: TimeZone, skeleton: String): String {
        val locale = Locale.getDefault()
        val pattern = synchronized(patterns) { patterns.getOrPut(locale to skeleton) { DateFormat.getBestDateTimePattern(locale, skeleton) } }
        val format = SimpleDateFormat(pattern, locale)
        format.timeZone = java.util.TimeZone.getTimeZone(zone.id)
        return format.format(Date(instant.toEpochMilliseconds()))
    }
}
