package chat.papo.mobile.data.api

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64

/**
 * Quando o token de sessão foi emitido e quando vence, em segundos desde 1970 no relógio do servidor. O cookie `Auth` é
 * um JWT, e esses dois instantes estão no corpo dele; o app só os lê, sem conferir a assinatura (quem confere é o
 * servidor) e sem nunca registrar o token (regra 5).
 */
internal data class SessionTimes(val issuedAt: Long, val expiresAt: Long) {
    /**
     * A partir de quando vale renovar: [RENEW_AHEAD_SECONDS] antes de vencer. O servidor aceita renovar um token vencido
     * por até 30 dias, mas renovar antes evita que todos os pedidos de uma abertura do app saiam com um token que o
     * servidor vai recusar. Se a validade for curta, a antecedência é um sexto dela.
     */
    val renewAt: Long get() = expiresAt - minOf(RENEW_AHEAD_SECONDS, (expiresAt - issuedAt) / 6)

    companion object {
        /** Quatro horas: com o token de 24 h do servidor, ele é renovado no primeiro pedido depois de 20 h de uso. */
        const val RENEW_AHEAD_SECONDS = 4 * 60 * 60L
    }
}

/** Lê `iat` e `exp` do token; null se [cookie] não é um JWT com os dois (e então o app só renova depois de um 401). */
internal fun sessionTimes(cookie: String): SessionTimes? {
    val parts = cookie.split('.')
    if (parts.size != 3) return null
    return try {
        val body = parts[1]
        val padded = body + "=".repeat((4 - body.length % 4) % 4)
        val claims = PapoJson.parseToJsonElement(Base64.UrlSafe.decode(padded).decodeToString()) as? JsonObject ?: return null
        val issuedAt = claims["iat"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: return null
        val expiresAt = claims["exp"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: return null
        if (expiresAt > issuedAt) SessionTimes(issuedAt, expiresAt) else null
    } catch (e: IllegalArgumentException) {
        null // não é base64, não é JSON (o erro do JSON é um IllegalArgumentException) ou o campo não é um valor simples
    }
}
