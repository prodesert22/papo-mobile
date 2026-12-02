package chat.papo.mobile

import chat.papo.mobile.media.AutoDownloadChoice
import chat.papo.mobile.media.AutoDownloadSettings
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.FixedNetwork
import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.media.decodeAutoMedia
import chat.papo.mobile.media.encodeAutoMedia
import chat.papo.mobile.media.networkKind
import chat.papo.mobile.security.AppPrefs
import kotlin.test.Test
import kotlin.test.assertEquals

/** O download automático de mídia: a rede de agora, os padrões e as escolhas gravadas nas preferências do app. */
class AutoDownloadTest {
    private class MemoryPrefs : AppPrefs {
        val values = HashMap<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    // A rede

    @Test
    fun wiFiSemCobrancaEWiFi() {
        assertEquals(NetworkKind.WiFi, networkKind(connected = true, notMetered = true, cellular = false, roaming = false))
    }

    @Test
    fun wiFiLimitadoContaComoDadosMoveis() {
        assertEquals(NetworkKind.Mobile, networkKind(connected = true, notMetered = false, cellular = false, roaming = false))
    }

    @Test
    fun celularNaOperadoraEDadosMoveis() {
        assertEquals(NetworkKind.Mobile, networkKind(connected = true, notMetered = false, cellular = true, roaming = false))
    }

    @Test
    fun celularForaDaOperadoraERoamingMesmoSemCobranca() {
        assertEquals(NetworkKind.Roaming, networkKind(connected = true, notMetered = false, cellular = true, roaming = true))
        assertEquals(NetworkKind.Roaming, networkKind(connected = true, notMetered = true, cellular = true, roaming = true))
    }

    @Test
    fun roamingSemCelularNaoERoaming() {
        // Só o celular tem operadora: um Wi‑Fi sem a capacidade de "fora de roaming" continua sendo Wi‑Fi.
        assertEquals(NetworkKind.WiFi, networkKind(connected = true, notMetered = true, cellular = false, roaming = true))
    }

    @Test
    fun semRedeValeARegraDosDadosMoveis() {
        assertEquals(NetworkKind.Mobile, networkKind(connected = false, notMetered = true, cellular = false, roaming = false))
    }

    // As escolhas

    @Test
    fun padraoComoNoWhatsApp() {
        val choice = AutoDownloadChoice.Default

        assertEquals(AutoMedia.entries.toSet(), choice.on(NetworkKind.WiFi))
        assertEquals(setOf(AutoMedia.Photos, AutoMedia.Links), choice.on(NetworkKind.Mobile))
        assertEquals(emptySet(), choice.on(NetworkKind.Roaming))
    }

    @Test
    fun semNadaGravadoValeOPadrao() {
        val settings = AutoDownloadSettings(MemoryPrefs(), FixedNetwork(NetworkKind.Mobile))

        assertEquals(AutoDownloadChoice.Default, settings.choice.value)
        assertEquals(NetworkKind.Mobile, settings.network.kind.value)
    }

    @Test
    fun cadaRedeGuardaASuaEscolhaEAsOutrasFicam() {
        val prefs = MemoryPrefs()
        val settings = AutoDownloadSettings(prefs, FixedNetwork())

        settings.set(NetworkKind.Mobile, setOf(AutoMedia.Videos))
        settings.set(NetworkKind.Roaming, setOf(AutoMedia.Links, AutoMedia.Photos))

        val expected = AutoDownloadChoice.Default.with(NetworkKind.Mobile, setOf(AutoMedia.Videos))
            .with(NetworkKind.Roaming, setOf(AutoMedia.Photos, AutoMedia.Links))
        assertEquals(expected, settings.choice.value)
        // Volta igual ao abrir o app de novo.
        assertEquals(expected, AutoDownloadSettings(prefs, FixedNetwork()).choice.value)
        assertEquals(setOf("media.autoDownload.mobile", "media.autoDownload.roaming"), prefs.values.keys)
    }

    @Test
    fun nenhumaCategoriaGravadaNaoVoltaAoPadrao() {
        val prefs = MemoryPrefs()
        AutoDownloadSettings(prefs, FixedNetwork()).set(NetworkKind.WiFi, emptySet())

        assertEquals(emptySet(), AutoDownloadSettings(prefs, FixedNetwork()).choice.value.on(NetworkKind.WiFi))
    }

    @Test
    fun gravaNaOrdemDasCategoriasEIgnoraOQueNaoConhece() {
        assertEquals("photos,videos,links", encodeAutoMedia(setOf(AutoMedia.Links, AutoMedia.Photos, AutoMedia.Videos)))
        assertEquals("", encodeAutoMedia(emptySet()))
        assertEquals(setOf(AutoMedia.Photos, AutoMedia.Links), decodeAutoMedia("links, photos,audio,"))
        assertEquals(emptySet(), decodeAutoMedia(""))
    }

    @Test
    fun valorGravadoEstranhoNaoDerrubaNada() {
        val prefs = MemoryPrefs().apply { values["media.autoDownload.mobile"] = "???" }

        assertEquals(emptySet(), AutoDownloadSettings(prefs, FixedNetwork()).choice.value.on(NetworkKind.Mobile))
    }
}
