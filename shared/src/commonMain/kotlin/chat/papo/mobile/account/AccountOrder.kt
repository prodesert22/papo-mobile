package chat.papo.mobile.account

/**
 * As contas na ordem de [ids] (a do arrastar na barra de servidores). As que não estão em [ids], porque entraram enquanto a
 * pessoa arrastava, vão para o fim na ordem em que vieram; um id sem conta (a que saiu da lista) é ignorado.
 */
fun List<Account>.arrangedBy(ids: List<String>): List<Account> {
    val index = ids.withIndex().associate { it.value to it.index }
    // A ordenação é estável: as que ficam de fora mantêm a ordem entre si.
    return sortedBy { index[it.id] ?: Int.MAX_VALUE }
}

/**
 * [this] com [moving] tirado do lugar dele e posto no de [target], empurrando os do meio: cada troca do arrastar. Sem um dos
 * dois na lista, ela volta igual.
 */
fun List<String>.moved(moving: String, target: String): List<String> {
    val from = indexOf(moving)
    val to = indexOf(target)
    if (from < 0 || to < 0 || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}
