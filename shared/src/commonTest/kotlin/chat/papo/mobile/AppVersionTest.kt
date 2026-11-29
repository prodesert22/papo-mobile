package chat.papo.mobile

import chat.papo.mobile.core.AppVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppVersionTest {
    private fun v(text: String) = assertNotNull(AppVersion.parse(text), text)

    @Test
    fun leUmaVersaoFinalEUmBeta() {
        assertEquals(AppVersion(0, 11, 0), v("0.11.0"))
        assertEquals(AppVersion(0, 11, 0, 2), v("0.11.0-beta.2"))
    }

    @Test
    fun oVDaTagEOpcional() {
        assertEquals(v("1.2.3"), v("v1.2.3"))
        assertEquals(v("1.2.3-beta.4"), v("v1.2.3-beta.4"))
    }

    @Test
    fun textoForaDoFormatoNaoEVersao() {
        val invalid = listOf(
            "", "v", "1", "1.2", "1.2.3.4", "1.2.x", "latest", "V1.2.3", "vv1.2.3", " 1.2.3", "1.2.3 ", "1.2.3\n",
            "1.2.3-beta", "1.2.3-beta.", "1.2.3-rc.1", "1.2.3-beta.1-x", "1.2.3+build", "-1.2.3", "1.-2.3", "١.٢.٣",
        )
        for (text in invalid) assertNull(AppVersion.parse(text), text)
    }

    @Test
    fun respeitaOsLimitesDoVersionCode() {
        assertNotNull(AppVersion.parse("1.99.99-beta.98"))
        assertNull(AppVersion.parse("1.100.0"))
        assertNull(AppVersion.parse("1.0.100"))
        assertNull(AppVersion.parse("1.0.0-beta.0"))
        assertNull(AppVersion.parse("1.0.0-beta.99"))
    }

    @Test
    fun numeroQueEstouraOInteiroNaoEVersao() {
        assertNull(AppVersion.parse("99999999999.0.0"))
        assertNull(AppVersion.parse("1.0.0-beta.99999999999"))
    }

    @Test
    fun aMaiorPartePrimeiraDecide() {
        assertTrue(v("1.0.0") > v("0.99.99"))
        assertTrue(v("0.12.0") > v("0.11.9"))
        assertTrue(v("0.11.1") > v("0.11.0"))
        assertTrue(v("0.10.5") < v("0.11.0"))
    }

    @Test
    fun aFinalEMaiorQueQualquerBetaDoMesmoNumero() {
        assertTrue(v("0.11.0") > v("0.11.0-beta.2"))
        assertTrue(v("0.11.0-beta.98") < v("0.11.0"))
    }

    @Test
    fun umBetaDeUmNumeroMaiorGanhaDaFinalDeUmMenor() {
        assertTrue(v("0.11.0-beta.1") > v("0.10.5"))
        assertTrue(v("0.11.0-beta.1") < v("0.11.1"))
    }

    @Test
    fun entreBetasDoMesmoNumeroOMaiorNumeroGanha() {
        assertTrue(v("0.11.0-beta.10") > v("0.11.0-beta.9"))
        assertTrue(v("0.11.0-beta.1") < v("0.11.0-beta.2"))
    }

    @Test
    fun versoesIguaisComparamIguais() {
        assertEquals(0, v("0.11.0").compareTo(v("v0.11.0")))
        assertEquals(0, v("0.11.0-beta.2").compareTo(v("0.11.0-beta.2")))
    }

    @Test
    fun escreveOFormatoDoPapoVersion() {
        assertEquals("0.11.0", v("v0.11.0").toString())
        assertEquals("0.11.0-beta.2", v("v0.11.0-beta.2").toString())
        assertTrue(v("0.11.0-beta.2").isBeta)
        assertTrue(!v("0.11.0").isBeta)
    }
}
