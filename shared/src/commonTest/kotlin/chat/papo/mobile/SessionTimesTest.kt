package chat.papo.mobile

import chat.papo.mobile.data.api.SessionTimes
import chat.papo.mobile.data.api.sessionTimes
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Os instantes do token de sessão lidos do JWT, e a hora de renová-lo. */
class SessionTimesTest {
    private fun jwt(body: String) = "cabecalho." + Base64.UrlSafe.encode(body.encodeToByteArray()).trimEnd('=') + ".assinatura"

    @Test
    fun leOsInstantesDoToken() {
        assertEquals(SessionTimes(1_000, 87_400), sessionTimes(jwt("""{"sub":"u1","jti":"c1","iat":1000,"exp":87400}""")))
        // Qualquer tamanho de corpo: o base64 do JWT vem sem o preenchimento.
        assertEquals(SessionTimes(1, 2), sessionTimes(jwt("""{"iat":1,"exp":2}""")))
        assertEquals(SessionTimes(1, 2), sessionTimes(jwt("""{"iat":1,"exp":2,"a":1}""")))
        assertEquals(SessionTimes(1, 2), sessionTimes(jwt("""{"iat":1,"exp":2,"ab":1}""")))
        // Número com casas decimais, como algumas bibliotecas escrevem.
        assertEquals(SessionTimes(1_000, 2_000), sessionTimes(jwt("""{"iat":1000.5,"exp":2000.0}""")))
    }

    @Test
    fun oQueNaoEUmTokenComOsDoisInstantesNaoTemHoraDeRenovar() {
        assertNull(sessionTimes("jwt"))
        assertNull(sessionTimes("um.dois"))
        assertNull(sessionTimes("a.b.c.d"))
        assertNull(sessionTimes("a.!!!.c"))
        assertNull(sessionTimes(jwt("isto não é JSON")))
        assertNull(sessionTimes(jwt("[1,2]")))
        assertNull(sessionTimes(jwt("""{"iat":1000}""")))
        assertNull(sessionTimes(jwt("""{"exp":2000}""")))
        assertNull(sessionTimes(jwt("""{"iat":"ontem","exp":"amanhã"}""")))
        assertNull(sessionTimes(jwt("""{"iat":{"a":1},"exp":2000}""")))
        // Vence antes de ser emitido: não dá para confiar.
        assertNull(sessionTimes(jwt("""{"iat":2000,"exp":2000}""")))
        assertNull(sessionTimes(jwt("""{"iat":2000,"exp":1000}""")))
    }

    @Test
    fun aRenovacaoEQuatroHorasAntesDeVencerOuUmSextoDaValidadeCurta() {
        val day = 24 * 3600L
        assertEquals(20 * 3600L, SessionTimes(0, day).renewAt)
        assertEquals(1_000 + 20 * 3600L, SessionTimes(1_000, 1_000 + day).renewAt)
        // Validade de 30 dias: ainda quatro horas antes.
        assertEquals(30 * day - 4 * 3600, SessionTimes(0, 30 * day).renewAt)
        // Validade curta (90 s, a do servidor de teste): 15 s antes.
        assertEquals(75, SessionTimes(0, 90).renewAt)
    }
}
