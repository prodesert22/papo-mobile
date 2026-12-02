package chat.papo.mobile

import chat.papo.mobile.account.Account
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.account.arrangedBy
import chat.papo.mobile.account.moved
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountOrderTest {
    private fun account(id: String) = Account(
        id = id,
        server = ServerUrl("https://$id.test"),
        userId = "u",
        username = "ana",
        nickname = null,
        serverName = id,
        serverIcon = null,
        label = null,
        color = null,
        sessionExpired = false,
    )

    @Test
    fun arrastarParaBaixoEmpurraOsDoMeioParaCima() {
        assertEquals(listOf("b", "c", "a", "d"), listOf("a", "b", "c", "d").moved("a", "c"))
    }

    @Test
    fun arrastarParaCimaEmpurraOsDoMeioParaBaixo() {
        assertEquals(listOf("d", "a", "b", "c"), listOf("a", "b", "c", "d").moved("d", "a"))
    }

    @Test
    fun semUmDosDoisOuParadoAListaNaoMuda() {
        val ids = listOf("a", "b")
        assertEquals(ids, ids.moved("x", "a"))
        assertEquals(ids, ids.moved("a", "x"))
        assertEquals(ids, ids.moved("a", "a"))
    }

    @Test
    fun asContasSeguemAOrdemDoArrastar() {
        val accounts = listOf(account("a"), account("b"), account("c"))
        assertEquals(listOf("c", "a", "b"), accounts.arrangedBy(listOf("c", "a", "b")).map { it.id })
    }

    @Test
    fun contaQueEntrouDuranteOArrastarVaiParaOFimEIdSemContaSome() {
        val accounts = listOf(account("a"), account("novo1"), account("b"), account("novo2"))
        assertEquals(listOf("b", "a", "novo1", "novo2"), accounts.arrangedBy(listOf("b", "saiu", "a")).map { it.id })
    }
}
