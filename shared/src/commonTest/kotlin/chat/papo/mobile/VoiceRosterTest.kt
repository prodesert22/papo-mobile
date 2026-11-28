package chat.papo.mobile

import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.VoiceRoster
import chat.papo.mobile.chat.voiceRoster
import kotlin.test.Test
import kotlin.test.assertEquals

/** Quem aparece embaixo de um canal de voz na lista: até cinco pessoas por nome, e quantas sobram. */
class VoiceRosterTest {
    private fun user(id: String, username: String, nickname: String? = null) =
        User(id, username, nickname, null, null, banned = false, roleColor = null, avatarVersion = 0)

    private val users = listOf(
        user("u1", "zeca"),
        user("u2", "bruna"),
        user("u3", "caio", nickname = "Alfredo"),
        user("u4", "Dora"),
        user("u5", "elisa"),
        user("u6", "fabio"),
        user("u7", "gil"),
    ).associateBy { it.id }

    @Test
    fun poucasPessoasAparecemTodasPorNomeSemSobra() {
        assertEquals(VoiceRoster(listOf("u3", "u2", "u1"), 0), voiceRoster(setOf("u1", "u2", "u3"), users))
    }

    @Test
    fun cincoPessoasCabemSemOMais() {
        assertEquals(VoiceRoster(listOf("u3", "u2", "u4", "u5", "u1"), 0), voiceRoster(setOf("u1", "u2", "u3", "u4", "u5"), users))
    }

    @Test
    fun aPartirDaSextaPessoaViraOMais() {
        val roster = voiceRoster(users.keys, users)
        // Ordem do nome sem diferenciar maiúsculas: Alfredo, bruna, Dora, elisa, fabio; sobram gil e zeca.
        assertEquals(listOf("u3", "u2", "u4", "u5", "u6"), roster.shown)
        assertEquals(2, roster.more)
    }

    @Test
    fun quemOAppNaoConheceVaiParaOFimPeloId() {
        val roster = voiceRoster(setOf("x9", "u1", "x2"), users)
        assertEquals(listOf("u1", "x2", "x9"), roster.shown)
    }

    @Test
    fun canalVazioNaoMostraNinguem() {
        assertEquals(VoiceRoster(emptyList(), 0), voiceRoster(emptySet(), users))
    }
}
