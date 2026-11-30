package chat.papo.mobile.core

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

fun parseInstant(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }

private fun Int.pad() = toString().padStart(2, '0')

/**
 * Como o app escreve datas e horas. A plataforma entrega o jeito do idioma e do relógio do aparelho (ordem do dia e do mês,
 * 12 ou 24 horas); sem ela vale [NumericDateTimeFormatter], `dd/MM/aaaa HH:mm`. Quem implementa lê o idioma a cada chamada, porque
 * ele pode mudar com o app aberto (idioma por app, no Android 13 ou mais).
 */
interface DateTimeFormatter {
    /** A data e a hora de [instant] em [zone]. */
    fun dateTime(instant: Instant, zone: TimeZone): String

    /** Só a hora de [instant] em [zone]. */
    fun time(instant: Instant, zone: TimeZone): String

    /** Só a data de [instant] em [zone]. */
    fun date(instant: Instant, zone: TimeZone): String
}

/** O formato fixo de antes do idioma por aparelho: `dd/MM/aaaa HH:mm`, `HH:mm` e `dd/MM/aaaa`. */
object NumericDateTimeFormatter : DateTimeFormatter {
    override fun dateTime(instant: Instant, zone: TimeZone): String = "${date(instant, zone)} ${time(instant, zone)}"

    override fun time(instant: Instant, zone: TimeZone): String {
        val t = instant.toLocalDateTime(zone)
        return "${t.hour.pad()}:${t.minute.pad()}"
    }

    override fun date(instant: Instant, zone: TimeZone): String {
        val t = instant.toLocalDateTime(zone)
        return "${t.day.pad()}/${t.month.ordinal.plus(1).pad()}/${t.year}"
    }
}

/** O [DateTimeFormatter] em uso; a plataforma o troca ao montar o grafo. Só se escreve uma vez, na partida. */
object DateTimeFormats {
    @kotlin.concurrent.Volatile
    var formatter: DateTimeFormatter = NumericDateTimeFormatter
}

/** Data e hora no fuso do aparelho, no formato do idioma ([DateTimeFormats]). */
fun Instant.formatDateTime(zone: TimeZone = TimeZone.currentSystemDefault()): String = DateTimeFormats.formatter.dateTime(this, zone)

/** Hora no fuso do aparelho, no formato do idioma e do relógio do aparelho. */
fun Instant.formatTime(zone: TimeZone = TimeZone.currentSystemDefault()): String = DateTimeFormats.formatter.time(this, zone)

/** Dia local como número `aaaammdd`, para comparar se duas mensagens são do mesmo dia. */
fun Instant.dayKey(zone: TimeZone = TimeZone.currentSystemDefault()): Int {
    val t = toLocalDateTime(zone)
    return t.year * 10_000 + (t.month.ordinal + 1) * 100 + t.day
}

/** Data no fuso do aparelho, no formato do idioma ([DateTimeFormats]). */
fun Instant.formatDate(zone: TimeZone = TimeZone.currentSystemDefault()): String = DateTimeFormats.formatter.date(this, zone)
