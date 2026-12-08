package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountColors
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.ConnectionDto
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.toUiError
import kotlinx.coroutines.CancellationException

/** Os aparelhos com sessão aberta na conta, ou o erro da leitura. */
class DevicesResult(val devices: List<ConnectionDto>?, val error: UiError?)

/** O apelido, a cor e os aparelhos de uma conta, como nos ajustes da conta do Android. */
object IosAccounts {
    /** As cores que uma conta pode ter (ARGB), as mesmas do Android. */
    fun colors(): List<Int> = AccountColors

    @Throws(CancellationException::class)
    suspend fun devices(session: AccountSession): DevicesResult = try {
        DevicesResult(session.auth.connectedDevices(), null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        DevicesResult(null, e.toUiError())
    }

    /** Encerra a sessão [connectionId] (`ALL` encerra todas, a deste aparelho também); o erro, ou null. */
    @Throws(CancellationException::class)
    suspend fun drop(session: AccountSession, connectionId: String): UiError? = try {
        session.auth.dropConnection(connectionId)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        e.toUiError()
    }

    fun since(connection: ConnectionDto): String = parseInstant(connection.createdAt)?.formatDateTime() ?: "?"
}
