package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.findEveryone
import chat.papo.mobile.chat.findMentions
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.readAtMost
import chat.papo.mobile.ui.chat.ChatViewModel
import kotlinx.coroutines.CancellationException
import platform.Foundation.NSData

/** Um trecho do rascunho em unidades UTF-16 ([start] inclusivo, [end] exclusivo): a contagem do `NSString`. */
class DraftRange(val start: Int, val end: Int)

/** O que o compositor destaca no campo, pelas mesmas regras de `encodeMentions` do envio (o Android pinta o mesmo trecho). */
object ComposerMentions {
    /**
     * Os trechos de [text] que viram menção no envio: as pessoas ([ChatViewModel.picked] e o `@nome` único de quem usa o
     * servidor) e, com [everyoneAllowed], o `@everyone`. Em ordem de posição.
     */
    fun ranges(session: AccountSession, viewModel: ChatViewModel, text: String, everyoneAllowed: Boolean): List<DraftRange> =
        ranges(text, viewModel.picked, session.chat.users.value.values, everyoneAllowed)

    internal fun ranges(text: String, picked: Map<String, String>, users: Collection<User>, everyoneAllowed: Boolean): List<DraftRange> {
        if ('@' !in text) return emptyList()
        val people = findMentions(text, picked, users).map { DraftRange(it.start, it.end) }
        if (!everyoneAllowed) return people
        return (people + findEveryone(text).map { DraftRange(it.first, it.last + 1) }).sortedBy { it.start }
    }
}

/** A leitura que as prévias dos anexos pendentes pedem ao arquivo, só em memória (regra 8). */
object ComposerPreviews {
    /**
     * Os bytes de [file] para a prévia, ou null se ele passa de [maxBytes], não abre ou o provedor o perdeu. Não lança: a
     * prévia é um auxílio, e o cartão fica com o ícone do tipo.
     */
    @Throws(CancellationException::class)
    suspend fun bytes(file: OutgoingFile, maxBytes: Int): NSData? {
        if (file.unavailable) return null
        return try {
            file.readAtMost(maxBytes)?.toNSData()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
