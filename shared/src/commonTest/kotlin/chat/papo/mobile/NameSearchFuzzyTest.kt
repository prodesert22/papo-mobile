package chat.papo.mobile

import chat.papo.mobile.chat.isSubsequence
import chat.papo.mobile.chat.searchByName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** O último critério da busca de nomes: as letras na ordem, com buracos, a partir de 3 letras. */
class NameSearchFuzzyTest {
    private val names = listOf("cantorvivo", "Lu Moraes", "José Lima", "ana", "bruna")

    private fun search(query: String) = searchByName(query, names) { listOf(it) }

    @Test
    fun letraEsquecidaAindaAcha() {
        assertEquals(listOf("cantorvivo"), search("cantr"))
        assertEquals(listOf("José Lima"), search("jsl"))
    }

    @Test
    fun casamentoExatoVemAntesDoAproximado() {
        // "ana" casa inteiro com "ana" e por subsequência com "bruna"? Não: b-r-u-n-a não tem "a" antes do "n".
        assertEquals(listOf("ana"), search("ana"))
        // "una": contém em "bruna" (rank 3) e por subsequência em "Lu Moraes"? l-u-m-o-r-a-e-s não tem "n": não casa.
        assertEquals(listOf("bruna"), search("una"))
        // "lma": subsequência em "José Lima" (l-i-m-a) e em "Lu Moraes" (l-u-m-o-r-a); os dois vêm, na ordem de entrada.
        assertEquals(listOf("Lu Moraes", "José Lima"), search("lma"))
    }

    @Test
    fun menosDeTresLetrasNaoUsaOAproximado() {
        // "ja" não está junto em nenhum nome; com 2 letras a subsequência (j…a em "José Lima") não vale.
        assertEquals(emptyList(), search("ja"))
        assertEquals(listOf("José Lima"), search("jsa"))
    }

    @Test
    fun nomeDeContaNaoUsaOAproximado() {
        // "eco" acharia e(xemplo)-c(om)-o(m) no nome da conta; ali só o casamento exato vale.
        val accounts = listOf("ana @ papo.exemplo.com")
        assertEquals(emptyList(), searchByName("eco", accounts, fuzzy = false) { listOf(it) })
        assertEquals(accounts, searchByName("eco", accounts) { listOf(it) })
        assertEquals(accounts, searchByName("papo", accounts, fuzzy = false) { listOf(it) })
    }

    @Test
    fun ordemDasLetrasImporta() {
        assertTrue(isSubsequence("abc", "axbxc"))
        assertFalse(isSubsequence("acb", "abc"))
        assertTrue(isSubsequence("", "abc"))
        assertFalse(isSubsequence("abcd", "abc"))
    }
}
