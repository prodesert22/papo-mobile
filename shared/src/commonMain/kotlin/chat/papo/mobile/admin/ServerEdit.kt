package chat.papo.mobile.admin

import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.chat.passwordProblems
import chat.papo.mobile.data.api.ImageChange
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.media.ReducedImage
import kotlin.io.encoding.Base64

/** O maior nome de servidor que o `PATCH /server` aceita, contado em pontos de código como ele conta (runas). */
const val SERVER_NAME_MAX = 32

/**
 * O maior tamanho, em bytes UTF-8, da senha do servidor. O servidor a guarda com bcrypt, que recusa mais de 72 bytes, e a
 * recusa chega como um 500 sem motivo: por isso o app confere antes de enviar.
 */
const val SERVER_PASSWORD_MAX_BYTES = 72

/** O que o formulário faz com o ícone do servidor. */
sealed interface IconEdit {
    /** Mantém o ícone que o servidor tem. */
    data object Keep : IconEdit

    /** Remove o ícone ao salvar. */
    data object Remove : IconEdit

    /** Troca o ícone pela [image], já reduzida, no [format] que o servidor espera (`GIF`, `JPEG`, `PNG` ou `WEBP`). */
    class Replace(val image: ReducedImage, val format: String) : IconEdit
}

/**
 * O que a pessoa digitou e escolheu no formulário do servidor. [password] é segredo (regra 5): `toString` não a mostra, e quem
 * guarda este valor a zera assim que o pedido sai.
 */
data class ServerDraft(
    val name: String = "",
    val icon: IconEdit = IconEdit.Keep,
    /** Como o servidor ficará: público (sem senha de entrada) ou fechado (com ela). */
    val public: Boolean = true,
    /** A senha de entrada nova; vazia não muda nada num servidor que já é fechado. */
    val password: String = "",
) {
    override fun toString(): String =
        "ServerDraft(name=$name, icon=${icon::class.simpleName}, public=$public, password=${if (password.isEmpty()) "" else "***"})"

    companion object {
        /** O formulário que mostra o servidor como ele está, sem mudança nenhuma. */
        fun of(server: ServerDto) = ServerDraft(name = server.name, public = server.public)
    }
}

/** Por que um nome não serve para o servidor. */
enum class ServerNameProblem { Empty, TooLong }

/** Por que a senha do formulário não serve. */
sealed interface ServerPasswordProblem {
    /** Um servidor público que passa a fechado precisa de senha. */
    data object Required : ServerPasswordProblem

    /** Passa de [SERVER_PASSWORD_MAX_BYTES] bytes. */
    data object TooLong : ServerPasswordProblem

    /** Falta algo da política do servidor (tamanho, maiúscula, símbolo); o servidor pode exigir mais. */
    data class Weak(val problems: List<PasswordProblem>) : ServerPasswordProblem
}

/** O que o servidor recusaria no formulário; está tudo certo quando [name] e [password] são nulos. */
data class ServerDraftProblems(val name: ServerNameProblem?, val password: ServerPasswordProblem?) {
    val none: Boolean get() = name == null && password == null
}

/** Se o nome, sem os espaços das pontas, serve de nome de servidor (1 a [SERVER_NAME_MAX] caracteres); nulo se serve. */
fun serverNameProblem(name: String): ServerNameProblem? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> ServerNameProblem.Empty
        codePointLength(trimmed) > SERVER_NAME_MAX -> ServerNameProblem.TooLong
        else -> null
    }
}

/**
 * O que está errado em [draft], o formulário de um servidor que hoje é [base]. A senha só conta quando o servidor ficará
 * fechado, porque um servidor público a ignora: sem nada digitado ela só falta ([ServerPasswordProblem.Required]) se o
 * servidor era público, e senão a atual é mantida.
 */
fun serverDraftProblems(base: ServerDto, draft: ServerDraft): ServerDraftProblems =
    ServerDraftProblems(serverNameProblem(draft.name), serverPasswordProblem(base.public, draft))

private fun serverPasswordProblem(wasPublic: Boolean, draft: ServerDraft): ServerPasswordProblem? {
    if (draft.public) return null
    val password = draft.password
    if (password.isEmpty()) return if (wasPublic) ServerPasswordProblem.Required else null
    if (password.encodeToByteArray().size > SERVER_PASSWORD_MAX_BYTES) return ServerPasswordProblem.TooLong
    return passwordProblems(password).takeIf { it.isNotEmpty() }?.let { ServerPasswordProblem.Weak(it) }
}

/**
 * O corpo de `PATCH /server`: só o que mudou em relação ao servidor lido. Cada campo nulo (ou [IconEdit.Keep]) fica fora do
 * pedido, e o servidor mantém o valor dele. [password] é segredo: `toString` não o mostra.
 */
class ServerPatch(
    val name: String?,
    val icon: IconEdit,
    val public: Boolean?,
    val password: String?,
) {
    /** Nada mudou: não há o que enviar. */
    val isEmpty: Boolean get() = name == null && icon == IconEdit.Keep && public == null && password == null

    /**
     * Salvar encerra todas as sessões do servidor, a desta conta inclusive: o servidor compara a senha guardada antes e depois, e
     * ela muda ao fechar o servidor, ao abri-lo e ao trocar a senha. Mandar a mesma senha que já vale é a única exceção, e o app
     * não tem como saber (o servidor guarda só o hash), então trata toda senha enviada como troca.
     */
    val endsSessions: Boolean get() = public != null || password != null

    override fun toString(): String =
        "ServerPatch(name=$name, icon=${icon::class.simpleName}, public=$public, password=${if (password == null) null else "***"})"
}

/** O pedido de [AdminApi.patchServer] para este ícone; a imagem vai em base64, o que só se faz ao enviar. */
fun IconEdit.toImageChange(): ImageChange = when (this) {
    IconEdit.Keep -> ImageChange.Keep
    IconEdit.Remove -> ImageChange.Remove
    is IconEdit.Replace -> ImageChange.Replace(Base64.encode(image.bytes), format)
}

/** O que mudou em [draft] em relação ao [base] lido do servidor. */
fun serverPatch(base: ServerDto, draft: ServerDraft): ServerPatch {
    val trimmed = draft.name.trim()
    return ServerPatch(
        name = trimmed.takeUnless { draft.name == base.name || it == base.name },
        // Sem ícone no servidor não há o que remover.
        icon = if (draft.icon == IconEdit.Remove && base.iconBlob.isNullOrEmpty()) IconEdit.Keep else draft.icon,
        public = draft.public.takeIf { it != base.public },
        // Um servidor público ignora a senha; num fechado, vazia mantém a atual.
        password = draft.password.takeIf { !draft.public && it.isNotEmpty() },
    )
}
