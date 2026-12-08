package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.chat.IncomingShare
import chat.papo.mobile.chat.ShareGroup
import chat.papo.mobile.chat.ShareRequests
import chat.papo.mobile.chat.filterShareGroups
import chat.papo.mobile.chat.nameFor
import chat.papo.mobile.chat.sharedText
import chat.papo.mobile.data.api.FileUnavailableException
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.ui.share.ShareTargetViewModel
import platform.Foundation.NSData

class ShareTargetsHandle internal constructor(val viewModel: ShareTargetViewModel, store: ViewModelStore) : ScreenHandle(store)

/**
 * O "Compartilhar com o Papo" do iOS sobre o mesmo código do Android: a extensão de compartilhamento deixa o que recebeu numa
 * pasta do App Group (`ShareInbox`, em Swift), o app a lê para a memória e entrega aqui, e daí em diante é o `ShareRequests`
 * e o `ChatViewModel.receiveShare` de sempre: a escolha do destino lê só o que as sessões já têm, e o envio sai pelo compositor.
 * Nada daqui abre rede nem guarda conta, cookie ou chave no App Group.
 */
object ShareScreens {
    /** A escolha do destino; [withFiles] tira os canais onde o anexo foi negado. */
    fun targets(accounts: AccountManager, withFiles: Boolean): ShareTargetsHandle {
        val (viewModel, store) = storedViewModel { ShareTargetViewModel(accounts, withFiles) }
        return ShareTargetsHandle(viewModel, store)
    }

    /** [groups] filtrados pela busca da tela e, se [accountId] não é nulo, só pela conta dele. */
    fun filter(groups: List<ShareGroup>, query: String, accountId: String?): List<ShareGroup> =
        filterShareGroups(groups, query, accountId)

    /**
     * O compartilhamento que a pasta da extensão trouxe, ou null se não sobra nada. [text] passa pela mesma limpeza do Android
     * (sem espaços nas pontas, até 64 KiB). [files] são os arquivos que couberam na pasta; [extra] conta os que a extensão
     * deixou de copiar, para o resumo da tela dizer quantos vieram.
     */
    fun incoming(text: String?, files: List<OutgoingFile>, extra: Int): IncomingShare? {
        val shared = sharedText(text)
        val skipped = extra.coerceAtLeast(0)
        if (shared == null && files.isEmpty() && skipped == 0) return null
        return IncomingShare(shared, files.size + skipped) { files }
    }

    /** Um arquivo lido para a memória, com o nome limpo como o do Android (sem pasta nem controles, no máximo 128 caracteres). */
    fun file(data: NSData, name: String, mimeType: String): OutgoingFile =
        OutgoingFiles.fromData(data, nameFor(name, mimeType), mimeType)

    /**
     * O lugar de um arquivo que a extensão não copiou (passaria dos limites de uma mensagem) ou que não pôde ser lido. Leva o
     * tamanho de verdade, para o compositor recusá-lo com o aviso certo; e, se algum dia entrasse, o envio fica bloqueado.
     */
    fun placeholder(name: String, mimeType: String, size: Long): OutgoingFile {
        val clean = nameFor(name, mimeType)
        return OutgoingFile(
            name = clean,
            mimeType = mimeType,
            size = size.coerceAtLeast(0),
            open = { throw FileUnavailableException(clean) },
            unavailable = true,
        )
    }

    /**
     * Esquece o que ainda espera destino ou conversa, como ao apagar os dados locais. Não serve de resposta ao bloqueio: o
     * compartilhamento que chega com o app bloqueado espera na memória pelo desbloqueio, como no Android, e um bloqueio que
     * acontece na mesma hora em que ele chega o apagaria antes de a pessoa vê-lo.
     */
    fun discardAll(requests: ShareRequests) {
        requests.pending.value?.let(requests::discard)
        requests.delivered.value?.let { requests.take(it.accountId, it.channelId) }
    }
}
