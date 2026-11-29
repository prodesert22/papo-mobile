package chat.papo.mobile.admin

/** O que a tela de administração mostra, dadas as áreas que a conta pode ver agora e a aba que está selecionada. */
sealed interface AdminAccess {
    /**
     * Mostra [area]. [lostSelected] é verdadeiro quando a aba selecionada deixou de ser permitida e [area] é a primeira
     * que sobrou: a tela avisa que a pessoa perdeu o acesso à outra.
     */
    data class Show(val area: AdminArea, val lostSelected: Boolean) : AdminAccess

    /** Nenhuma área sobrou (permissão perdida, ou ainda desconhecida): a tela avisa e fecha. */
    data object None : AdminAccess
}

/**
 * A aba que vale: [selected] enquanto ela estiver entre as [allowed] (na ordem das abas); senão a primeira permitida; sem
 * nenhuma, [AdminAccess.None]. Quem chama passa as áreas de [adminAreas], então `Unknown` já vem de fora, escondido.
 */
fun adminAccess(allowed: List<AdminArea>, selected: AdminArea): AdminAccess = when {
    selected in allowed -> AdminAccess.Show(selected, lostSelected = false)
    allowed.isNotEmpty() -> AdminAccess.Show(allowed.first(), lostSelected = true)
    else -> AdminAccess.None
}
