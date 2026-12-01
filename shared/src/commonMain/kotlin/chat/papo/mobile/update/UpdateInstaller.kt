package chat.papo.mobile.update

import kotlinx.coroutines.flow.Flow

/** Por que a atualização parou; cada um tem a sua mensagem no popup. */
enum class UpdateProblem {
    /** Sem rede, tempo esgotado ou uma resposta inesperada do GitHub. */
    Network,

    /** A release não tem os arquivos de que o app precisa. */
    Unavailable,

    /** A assinatura, o pacote ou a versão não conferem. Não há como continuar. */
    Untrusted,

    /** O APK baixado não é o do manifesto assinado. */
    Corrupted,

    /** Falta espaço no aparelho. */
    Storage,

    /** A pessoa (ou o sistema, por ela) desistiu na confirmação. */
    Cancelled,

    /** O aparelho proíbe a instalação. */
    Blocked,

    /** O Android barrou porque não verificou quem desenvolve o app (a verificação de desenvolvedor do Google). */
    DeveloperVerification,

    /** Não há APK para este aparelho. */
    Incompatible,

    /** O Android recusou o APK (outra assinatura, arquivo inválido) ou a instalação falhou. */
    Rejected,
    ;

    /** Tentar de novo pode dar certo. */
    val canRetry: Boolean get() = this != Untrusted && this != Incompatible
}

/** A atualização parou por [problem]. Não leva texto nem endereço: só o motivo, que a interface traduz. */
class UpdateException(val problem: UpdateProblem, cause: Throwable? = null) : Exception("A atualização parou: $problem", cause)

/** O que o sistema informa de uma sessão já confirmada com [UpdateSession.commit]. */
sealed interface InstallEvent {
    val sessionId: Int

    /** O sistema espera a pessoa confirmar; [UpdateInstaller.showConfirmation] abre a tela dele. */
    data class NeedsConfirmation(override val sessionId: Int) : InstallEvent

    data class Failed(override val sessionId: Int, val problem: UpdateProblem) : InstallEvent
}

/**
 * O que a plataforma faz pela atualização do app: conferir a assinatura dos dados da versão nova e instalar o APK. O app não
 * guarda o APK em arquivo próprio: os bytes vão direto para a sessão de instalação do sistema (regra 8).
 */
interface UpdateInstaller {
    val packageName: String

    /** As arquiteturas que o aparelho roda, da preferida para a menos. */
    val abis: List<String>

    /** O que acontece com a sessão confirmada. Um sucesso não chega aqui: o sistema encerra o app para trocá-lo. */
    val events: Flow<InstallEvent>

    /** Se [signature] (SHA256withRSA) é de [data], com a chave do certificado com que este app foi instalado. Bloqueia. */
    fun isSignedLikeThisApp(data: ByteArray, signature: ByteArray): Boolean

    /**
     * Abre uma sessão para um APK deste pacote com [size] bytes, depois de descartar a que um download interrompido deixou.
     * Bloqueia. Lança [UpdateException].
     */
    fun openSession(size: Long): UpdateSession

    /** Abre a confirmação do sistema para a sessão [sessionId]; falso se ela ainda não chegou ou não há tela que a abra. */
    fun showConfirmation(sessionId: Int): Boolean
}

/** Uma sessão de instalação. Todos os métodos bloqueiam e lançam [UpdateException], menos [abandon], que não falha. Um dono por vez. */
interface UpdateSession {
    val id: Int

    /** Grava os primeiros [length] bytes de [bytes] a seguir aos que já foram. */
    fun write(bytes: ByteArray, length: Int)

    /** Termina a escrita e devolve o SHA-256 de tudo o que foi gravado. */
    fun finish(): ByteArray

    /** Entrega a sessão ao sistema, que confere o APK e pede a confirmação da pessoa. Só depois de o SHA-256 conferir. */
    fun commit()

    /** Descarta a sessão e o que foi gravado nela. */
    fun abandon()
}
