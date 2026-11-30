package chat.papo.mobile.admin

import chat.papo.mobile.core.MutationResult
import chat.papo.mobile.core.classifyMutation
import chat.papo.mobile.data.api.ApiException

/** O resultado de uma mudança de administração: o valor que o servidor devolveu, ou o que a falha pede da tela. */
sealed interface AdminResult<out T> {
    data class Done<T>(val value: T) : AdminResult<T>

    data class Failed(val failure: AdminFailure) : AdminResult<Nothing>
}

/** Os 409 que a administração conhece, pelo fim do `type` do problema (`<servidor>/errors/<slug>`). */
enum class AdminConflict {
    EmojiNameTaken,
    EmojiLimitReached,
    ChannelNameTaken,
    ChannelLimitReached,

    /** A posição do canal mudou desde que a tela a leu (`old_position` não bate). */
    ChannelPositionConflict,
    RoleNameTaken,

    /** `conflict`: banir o dono do servidor. */
    OwnerProtected,

    /** Um 409 que o app não conhece. */
    Other,
}

/**
 * Por que uma mudança de administração não valeu. Nenhuma é repetida sozinha (regra 15): cada uma pede uma ação da
 * pessoa, e [Uncertain] pede conferir o estado antes de tentar de novo.
 */
sealed interface AdminFailure {
    /** 401: a sessão não vale mais, nem depois de renovada uma vez. */
    data object SessionEnded : AdminFailure

    /** 403: a conta não pode (ou deixou de poder). Reler as permissões ([refreshPermissions]); a área pode sumir. */
    data object Forbidden : AdminFailure

    /** 404: o que a tela mostra já não existe (ou o cargo já não estava com a pessoa). Recarregar a lista. */
    data object NotFound : AdminFailure

    /** 409, pelo slug. */
    data class Conflict(val kind: AdminConflict) : AdminFailure

    /** 400 de [runAdmin] sem um sentido próprio: o servidor recusou o valor enviado. [detail] é o texto dele, só para diagnóstico. */
    data class BadRequest(val detail: String?) : AdminFailure

    /**
     * 400 de uma mudança de posição: a nova posição passa do total de canais (excluir não compacta as posições, então a
     * tela pode ter calculado uma que já não existe) ou uma categoria foi posta dentro de outra. Recarregar os canais.
     */
    data object InvalidMove : AdminFailure

    /** 413: o corpo passou do limite do servidor. */
    data object TooLarge : AdminFailure

    /** 429: esperar e tentar à mão. Nunca repete sozinho. */
    data object RateLimited : AdminFailure

    /** Sabidamente não chegou ao servidor (sem conexão): repetir é seguro. */
    data object NotSent : AdminFailure

    /** O servidor pode ter aplicado a mudança (5xx, ou a conexão caiu depois de enviar): conferir antes de repetir. */
    data object Uncertain : AdminFailure

    /** Outro 4xx. [detail] é o texto do servidor, só para diagnóstico. */
    data class Rejected(val status: Int, val detail: String?) : AdminFailure
}

/** Depois desta falha as permissões da conta devem ser relidas: ela deixou de poder o que a tela oferecia. */
val AdminFailure.refreshPermissions: Boolean get() = this == AdminFailure.Forbidden

/** Depois desta falha a lista afetada deve ser recarregada: o que a tela mostra pode já não valer ou a mudança pode ter valido. */
val AdminFailure.reloadList: Boolean
    get() = when (this) {
        AdminFailure.NotFound, AdminFailure.InvalidMove, AdminFailure.Uncertain -> true
        is AdminFailure.Conflict -> kind == AdminConflict.ChannelPositionConflict
        else -> false
    }

/**
 * Roda [block], uma mudança de administração, e traduz a falha. Relança o cancelamento (regra 7). [badRequest] é o que um
 * 400 significa nesta operação quando ela só tem um motivo possível (uma mudança de posição passa [AdminFailure.InvalidMove]);
 * sem ele um 400 vira [AdminFailure.BadRequest].
 */
suspend fun <T> runAdmin(badRequest: AdminFailure? = null, block: suspend () -> T): AdminResult<T> =
    try {
        AdminResult.Done(block())
    } catch (e: Throwable) {
        AdminResult.Failed(adminFailure(e, badRequest))
    }

/**
 * Traduz [error], de um pedido que já saiu, pelas regras de [classifyMutation] mais o status HTTP da recusa. Relança o
 * cancelamento.
 */
fun adminFailure(error: Throwable, badRequest: AdminFailure? = null): AdminFailure {
    val api = error as? ApiException
    return when (val result = classifyMutation(error)) {
        MutationResult.Unauthorized -> AdminFailure.SessionEnded
        MutationResult.RateLimited -> AdminFailure.RateLimited
        MutationResult.NotSent -> AdminFailure.NotSent
        // `classifyMutation` nunca devolve `Done` (só aparece em `runMutation`); na dúvida, conferir.
        MutationResult.Uncertain, MutationResult.Done -> AdminFailure.Uncertain
        is MutationResult.Rejected -> when (val status = api?.status) {
            400 -> badRequest ?: AdminFailure.BadRequest(result.detail)
            403 -> AdminFailure.Forbidden
            404 -> AdminFailure.NotFound
            409 -> AdminFailure.Conflict(adminConflict(result.type))
            413 -> AdminFailure.TooLarge
            else -> AdminFailure.Rejected(status ?: 0, result.detail)
        }
    }
}

/** O 409 que o `type` do problema (`<servidor>/errors/<slug>`) nomeia. */
fun adminConflict(type: String?): AdminConflict = when (type?.substringAfterLast('/')) {
    "emoji-name-taken" -> AdminConflict.EmojiNameTaken
    "emoji-limit-reached" -> AdminConflict.EmojiLimitReached
    "channel-name-taken" -> AdminConflict.ChannelNameTaken
    "channel-limit-reached" -> AdminConflict.ChannelLimitReached
    "channel-position-conflict" -> AdminConflict.ChannelPositionConflict
    "role-name-taken" -> AdminConflict.RoleNameTaken
    "conflict" -> AdminConflict.OwnerProtected
    else -> AdminConflict.Other
}
