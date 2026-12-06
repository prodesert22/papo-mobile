package chat.papo.mobile

import chat.papo.mobile.chat.PasswordCheck
import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.chat.ResetLink
import chat.papo.mobile.chat.checkNewPassword
import chat.papo.mobile.chat.parseResetLink
import chat.papo.mobile.chat.passwordProblems
import chat.papo.mobile.chat.redactSecrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PasswordsTest {
    @Test
    fun senhaQueServeNaoTemProblemas() {
        assertEquals(emptyList(), passwordProblems("Senha@123"))
        assertEquals(emptyList(), passwordProblems("Abcdefg!"))
    }

    @Test
    fun cadaRegraFaltandoApareceSozinha() {
        assertEquals(listOf(PasswordProblem.TooShort), passwordProblems("Ab@1"))
        assertEquals(listOf(PasswordProblem.NoUppercase), passwordProblems("senha@123"))
        assertEquals(listOf(PasswordProblem.NoSymbol), passwordProblems("Senha1234"))
    }

    @Test
    fun todasAsRegrasFaltandoVemNaOrdemDaTela() {
        assertEquals(listOf(PasswordProblem.TooShort, PasswordProblem.NoUppercase, PasswordProblem.NoSymbol), passwordProblems("abc"))
        assertEquals(listOf(PasswordProblem.TooShort, PasswordProblem.NoUppercase, PasswordProblem.NoSymbol), passwordProblems(""))
    }

    @Test
    fun tamanhoContaCodePointsEEspacoEOutrasMarcasSaoSimbolo() {
        // 7 code points: o emoji de dois chars conta uma vez só (e é o símbolo), mas ainda falta um.
        assertEquals(listOf(PasswordProblem.TooShort), passwordProblems("Abcde😀f"))
        // 8 code points, com o emoji como símbolo.
        assertEquals(emptyList(), passwordProblems("Abcde😀fg"))
        assertEquals(emptyList(), passwordProblems("Senha 123"))
        assertEquals(emptyList(), passwordProblems("Áreas_123"))
    }

    @Test
    fun maiusculaAcentuadaContaEDigitoNaoESimbolo() {
        assertEquals(emptyList(), passwordProblems("ébcdefgÉ!"))
        assertEquals(listOf(PasswordProblem.NoUppercase, PasswordProblem.NoSymbol), passwordProblems("abcdefgh12"))
    }

    @Test
    fun substitutoSolitarioNaoQuebra() {
        assertEquals(emptyList(), passwordProblems("Abcdefg\uD83D"))
    }

    @Test
    fun conferirSenhaNovaPedeFortePrimeiroDepoisIgual() {
        assertEquals(PasswordCheck.Ok, checkNewPassword("Senha@123", "Senha@123"))
        assertEquals(PasswordCheck.Mismatch, checkNewPassword("Senha@123", "Senha@124"))
        assertEquals(PasswordCheck.Weak(listOf(PasswordProblem.NoUppercase)), checkNewPassword("senha@123", "senha@123"))
        assertEquals(PasswordCheck.Weak(listOf(PasswordProblem.NoUppercase)), checkNewPassword("senha@123", "outra"))
    }

    private val token = "abcDEF_123-xyz"

    @Test
    fun linkCompletoDevolveOToken() {
        assertEquals(ResetLink(token), parseResetLink("https://api.papo.test/passwordchange/$token"))
    }

    @Test
    fun oEnderecoDoLinkNaoImporta() {
        // O backend monta todo link com o endereço fixo do site, seja qual for o servidor.
        assertEquals(ResetLink(token), parseResetLink("  https://Papo.Cyberasilo.Online/passwordchange/$token  "))
        assertEquals(ResetLink(token), parseResetLink("http://api.papo.test:8080/passwordchange/$token"))
        assertEquals(ResetLink(token), parseResetLink("http://[::1]:8080/passwordchange/$token"))
    }

    @Test
    fun valeOUltimoSegmentoDepoisDePasswordchangeComBarraFinalConsulta() {
        assertEquals(ResetLink(token), parseResetLink("https://api.papo.test/app/passwordchange/$token/"))
        assertEquals(ResetLink(token), parseResetLink("https://api.papo.test/passwordchange/$token?a=b#c"))
        assertEquals(ResetLink("b2"), parseResetLink("https://api.papo.test/passwordchange/a1/b2"))
    }

    @Test
    fun tokenCruValeComEspacosNasPontas() {
        assertEquals(ResetLink(token), parseResetLink(token))
        assertEquals(ResetLink(token), parseResetLink("  $token\n"))
    }

    @Test
    fun lixoVaiParaNulo() {
        assertNull(parseResetLink(""))
        assertNull(parseResetLink("   "))
        assertNull(parseResetLink("não é um link"))
        assertNull(parseResetLink("abc def"))
        assertNull(parseResetLink("tok=en"))
        assertNull(parseResetLink("https://api.papo.test/passwordchange/"))
        assertNull(parseResetLink("https://api.papo.test/passwordchange"))
        assertNull(parseResetLink("https://api.papo.test/outro/$token"))
        assertNull(parseResetLink("https://api.papo.test/"))
        assertNull(parseResetLink("https://api.papo.test"))
        assertNull(parseResetLink("https://api.papo.test/passwordchange/tok en"))
    }

    @Test
    fun linkSemEsquemaHttpOuComEnderecoInvalidoVaiParaNulo() {
        assertNull(parseResetLink("ftp://api.papo.test/passwordchange/$token"))
        assertNull(parseResetLink("javascript://api.papo.test/passwordchange/$token"))
        assertNull(parseResetLink("api.papo.test/passwordchange/$token"))
        assertNull(parseResetLink("https://user:senha@api.papo.test/passwordchange/$token"))
        assertNull(parseResetLink("https://ap i.papo.test/passwordchange/$token"))
    }

    @Test
    fun tokenAte256CaracteresEMaisQueIssoNao() {
        val limit = "a".repeat(256)
        assertEquals(ResetLink(limit), parseResetLink(limit))
        assertEquals(ResetLink(limit), parseResetLink("https://api.papo.test/passwordchange/$limit"))
        assertNull(parseResetLink("a".repeat(257)))
        assertNull(parseResetLink("https://api.papo.test/passwordchange/${"a".repeat(257)}"))
    }

    @Test
    fun tokenForaDoAlfabetoDeUrlNaoPassa() {
        assertNull(parseResetLink("abc+def"))
        assertNull(parseResetLink("abc="))
        assertNull(parseResetLink("abç"))
        assertNull(parseResetLink("https://api.papo.test/passwordchange/abc.def"))
    }

    @Test
    fun redacaoTiraSegredosEIgnoraOsCurtos() {
        assertEquals("a senha … falhou e o token …", redactSecrets("a senha Senha@123 falhou e o token tok-abc", "Senha@123", "tok-abc"))
        assertEquals("sem segredo", redactSecrets("sem segredo", "xyz", ""))
        assertEquals("…e …", redactSecrets("abcde abcd", "abcd"))
    }
}
