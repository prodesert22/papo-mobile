package chat.papo.mobile.platform

import chat.papo.mobile.core.DateTimeFormatter
import kotlinx.datetime.TimeZone
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeZoneWithName
import kotlin.time.Instant

/**
 * Datas e horas no jeito do idioma do aparelho, como o `AndroidDateTimeFormatter`: o `dateFormatFromTemplate` escolhe a ordem
 * do dia e do mês, e o `j` do modelo segue o relógio de 12 ou 24 horas que a pessoa configurou. O `NSDateFormatter` é seguro
 * entre threads no iOS, mas é feito a cada uso para acompanhar a troca de idioma com o app aberto.
 */
object IosDateTimeFormatter : DateTimeFormatter {
    override fun dateTime(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMdjm")

    override fun time(instant: Instant, zone: TimeZone): String = format(instant, zone, "jm")

    override fun date(instant: Instant, zone: TimeZone): String = format(instant, zone, "yMd")

    private fun format(instant: Instant, zone: TimeZone, template: String): String {
        val locale = NSLocale.currentLocale
        val formatter = NSDateFormatter()
        formatter.locale = locale
        formatter.dateFormat = NSDateFormatter.dateFormatFromTemplate(template, 0u, locale) ?: template
        NSTimeZone.timeZoneWithName(zone.id)?.let { formatter.timeZone = it }
        return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(instant.toEpochMilliseconds() / 1000.0))
    }
}
