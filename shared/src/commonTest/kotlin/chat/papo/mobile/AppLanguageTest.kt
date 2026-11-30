package chat.papo.mobile

import chat.papo.mobile.core.LanguageChoice
import chat.papo.mobile.ui.settings.AppEntry
import chat.papo.mobile.ui.settings.appEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A escolha do idioma do app: como ela se grava e quando o item aparece nas configurações. */
class AppLanguageTest {
    @Test
    fun cadaEscolhaVoltaDaSuaMarca() {
        for (choice in LanguageChoice.entries) assertEquals(choice, LanguageChoice.fromTag(choice.tag))
    }

    @Test
    fun semMarcaOuComMarcaDesconhecidaSegueOAparelho() {
        assertEquals(LanguageChoice.System, LanguageChoice.fromTag(null))
        assertEquals(LanguageChoice.System, LanguageChoice.fromTag(""))
        assertEquals(LanguageChoice.System, LanguageChoice.fromTag("fr"))
        assertEquals(LanguageChoice.System, LanguageChoice.fromTag("PT"))
    }

    @Test
    fun asMarcasSaoOsIdiomasDoApp() {
        assertEquals(listOf("", "pt", "en", "es"), LanguageChoice.entries.map { it.tag })
    }

    @Test
    fun oItemDeIdiomaSoApareceQuandoAPlataformaDeixaEFicaLogoDepoisDaAparencia() {
        assertFalse(AppEntry.Language in appEntries(systemSettings = true))
        val entries = appEntries(systemSettings = true, language = true)
        assertTrue(AppEntry.Language in entries)
        assertEquals(entries.indexOf(AppEntry.Appearance) + 1, entries.indexOf(AppEntry.Language))
    }
}
