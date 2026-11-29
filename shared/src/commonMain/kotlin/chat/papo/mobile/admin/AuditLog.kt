package chat.papo.mobile.admin

import chat.papo.mobile.data.api.AuditLogEntryDto
import chat.papo.mobile.data.api.AuditLogPage
import chat.papo.mobile.data.api.AuditQuery
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Instant

/**
 * As ações que o servidor grava hoje (`services/audit.go`), na ordem em que o filtro as oferece. O campo de ação aceita também
 * um texto livre: um servidor mais novo pode gravar outras.
 */
val AUDIT_ACTIONS: List<String> = listOf(
    "user.register",
    "user.update_settings",
    "user.update_profile",
    "user.update_status",
    "user.update_avatar",
    "user.update_banner",
    "user.change_password",
    "user.ban",
    "user.unban",
    "user.reset_password",
    "auth.connection_drop",
    "server.create",
    "server.update",
    "channel.create",
    "channel.update",
    "channel.move_position",
    "channel.delete",
    "channel.permissions_update",
    "message.create",
    "message.edit",
    "message.delete",
    "message.pin",
    "message.unpin",
    "message.moderation_blocked",
    "media.upload",
    "role.create",
    "role.update",
    "role.delete",
    "user_role.assign",
    "user_role.remove",
    "emoji.create",
    "emoji.delete",
    "webhook.create",
    "webhook.update",
    "webhook.revoke",
)

/** Os tipos de entidade que o servidor grava (`entity_type`), como o filtro os oferece. */
val AUDIT_ENTITY_TYPES: List<String> =
    listOf("user", "server", "channel", "message", "attachment", "role", "user_role", "emoji", "webhook")

/**
 * Os filtros da auditoria. Campo vazio ou nulo não filtra. [since] e [until] são dias do fuso do aparelho, ambos inclusive.
 */
data class AuditFilter(
    val action: String = "",
    val actorId: String? = null,
    val entityType: String? = null,
    val since: LocalDate? = null,
    val until: LocalDate? = null,
) {
    val trimmedAction: String get() = action.trim()

    /** Quantos filtros estão ligados. */
    val activeCount: Int
        get() = listOf(trimmedAction.isNotEmpty(), actorId != null, entityType != null, since != null, until != null).count { it }

    /** O primeiro dia depois do último: o servidor não acharia nada. */
    val rangeInverted: Boolean get() = since != null && until != null && since > until
}

/**
 * O pedido de uma página: os filtros e o cursor [lastId] (o id da última linha da página anterior, sozinho). O dia [AuditFilter.since]
 * começa à meia-noite do [zone] e o [AuditFilter.until] termina um microssegundo antes da meia-noite seguinte, em RFC 3339 UTC.
 */
fun AuditFilter.toQuery(zone: TimeZone, lastId: String? = null): AuditQuery = AuditQuery(
    action = trimmedAction.ifEmpty { null },
    actorId = actorId,
    entityType = entityType,
    since = since?.atStartOfDayIn(zone)?.toString(),
    until = until?.let { (it.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) - 1.microseconds).toString() },
    lastId = lastId,
)

/** O dia que o seletor de datas escolheu: ele devolve a meia-noite UTC do dia, e o dia é esse, qualquer que seja o fuso do aparelho. */
fun pickedDate(utcMillis: Long): LocalDate = Instant.fromEpochMilliseconds(utcMillis).toLocalDateTime(TimeZone.UTC).date

/** O que o seletor de datas espera para mostrar [this] escolhido: a meia-noite UTC do dia (o inverso de [pickedDate]). */
fun LocalDate.toPickerMillis(): Long = atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

/** Em que pé está a lista da auditoria. */
enum class AuditPhase {
    /** A primeira página está sendo lida. */
    Loading,

    Idle,

    /** A página seguinte está sendo lida. */
    LoadingMore,

    /** A primeira página falhou. */
    Failed,

    /** A página seguinte falhou: a lista que já havia continua. */
    MoreFailed,
}

/** Por que uma leitura da auditoria falhou, no que muda o texto: leitura não é mudança, então nada fica "incerto". */
enum class AuditError { RateLimited, Forbidden, SessionEnded, Other }

fun auditError(failure: AdminFailure): AuditError = when (failure) {
    AdminFailure.RateLimited -> AuditError.RateLimited
    AdminFailure.Forbidden -> AuditError.Forbidden
    AdminFailure.SessionEnded -> AuditError.SessionEnded
    else -> AuditError.Other
}

/** As linhas lidas, do mais novo ao mais antigo, e se o servidor diz que há mais. */
data class AuditList(
    val entries: List<AuditLogEntryDto> = emptyList(),
    val hasMore: Boolean = false,
    val phase: AuditPhase = AuditPhase.Loading,
    val error: AuditError? = null,
) {
    /**
     * O cursor da próxima página: o id da última linha. Nulo sem mais páginas: um cursor que o servidor não conhece devolve uma
     * lista vazia, e pedir de novo a partir daí faria um laço.
     */
    val cursor: String? get() = if (hasMore) entries.lastOrNull()?.id else null

    /** Dá para pedir a próxima página agora. */
    val canLoadMore: Boolean get() = cursor != null && (phase == AuditPhase.Idle || phase == AuditPhase.MoreFailed)
}

/** A primeira página lida: ela substitui tudo. Uma página vazia não tem próxima, mesmo que o servidor diga que tem. */
fun auditFirstPage(page: AuditLogPage): AuditList {
    val entries = page.logs.distinctBy { it.id }
    return AuditList(entries, hasMore = page.hasMore && entries.isNotEmpty(), phase = AuditPhase.Idle)
}

/**
 * A página seguinte lida, anexada ao fim. Linhas que a lista já tem não entram, e uma página sem nenhuma linha nova fecha a
 * lista, para uma resposta que repete a anterior não fazer a tela pedir sem parar.
 */
fun AuditList.withNextPage(page: AuditLogPage): AuditList {
    val known = entries.mapTo(HashSet()) { it.id }
    val fresh = page.logs.filter { known.add(it.id) }
    return AuditList(entries + fresh, hasMore = page.hasMore && fresh.isNotEmpty(), phase = AuditPhase.Idle)
}
