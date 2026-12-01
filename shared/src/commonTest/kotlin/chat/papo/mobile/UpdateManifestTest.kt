package chat.papo.mobile

import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.update.UpdateException
import chat.papo.mobile.update.UpdateNotes
import chat.papo.mobile.update.UpdateOffer
import chat.papo.mobile.update.UpdateProblem
import chat.papo.mobile.update.isTrustedDownloadUrl
import chat.papo.mobile.update.parseUpdateManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateManifestTest {
    private val hash = "a1".repeat(32)
    private val downloads = ProjectRepository.DOWNLOADS_URL

    private fun manifest(
        packageName: String = "chat.papo.mobile",
        version: String = "0.13.0",
        code: Long = 130099,
        apks: String = """{"arm64-v8a":{"size":10,"sha256":"$hash"},"x86_64":{"size":20,"sha256":"$hash"},"universal":{"size":30,"sha256":"$hash"}}""",
        notes: String = """{"pt":["Um","Dois"],"en":["One","Two"],"es":["Uno","Dos"]}""",
    ) = """{"package":"$packageName","version":"$version","versionCode":$code,"apks":$apks,"notes":$notes,"futuro":1}"""

    private fun parse(text: String, installedCode: Long = 120399, abis: List<String> = listOf("arm64-v8a", "armeabi-v7a")): UpdateOffer =
        parseUpdateManifest(text.encodeToByteArray(), "0.13.0", "chat.papo.mobile", installedCode, abis)

    private fun assertProblem(problem: UpdateProblem, text: String, installedCode: Long = 120399, abis: List<String> = listOf("arm64-v8a")) {
        assertEquals(problem, assertFailsWith<UpdateException>(text) { parse(text, installedCode, abis) }.problem, text)
    }

    @Test
    fun manifestoValidoDaOApkDoAparelhoEAsNotas() {
        val offer = parse(manifest())

        assertEquals("0.13.0", offer.version)
        assertEquals("$downloads/v0.13.0/papo-mobile-0.13.0-arm64-v8a.apk", offer.apk.url)
        assertEquals(10, offer.apk.size)
        assertEquals(hash, offer.apk.sha256)
        assertEquals(listOf("One", "Two"), offer.notes.inLanguage("en"))
        assertEquals(listOf("Uno", "Dos"), offer.notes.inLanguage("es"))
    }

    @Test
    fun aPreferenciaDoAparelhoVemAntesEOUniversalSoNaFalta() {
        assertTrue(parse(manifest(), abis = listOf("x86_64", "arm64-v8a")).apk.url.endsWith("-x86_64.apk"))
        assertTrue(parse(manifest(), abis = listOf("riscv64")).apk.url.endsWith("-universal.apk"))
        assertProblem(UpdateProblem.Incompatible, manifest(apks = """{"x86_64":{"size":20,"sha256":"$hash"}}"""))
    }

    @Test
    fun idiomaSemNotasUsaOPortugues() {
        assertEquals(listOf("Um", "Dois"), parse(manifest()).notes.inLanguage("fr"))
        assertEquals(emptyList(), parse(manifest(notes = "{}")).notes.inLanguage("pt"))
    }

    @Test
    fun outroPacoteOutraVersaoOuVersaoQueNaoENovaERecusada() {
        assertProblem(UpdateProblem.Untrusted, manifest(packageName = "chat.papo.outro"))
        assertProblem(UpdateProblem.Untrusted, manifest(version = "0.12.0"))
        // Um manifesto legítimo, mas da versão instalada ou de uma anterior, não serve para voltar atrás.
        assertProblem(UpdateProblem.Untrusted, manifest(code = 120399))
        assertProblem(UpdateProblem.Untrusted, manifest(code = 100))
        assertProblem(UpdateProblem.Untrusted, manifest(), installedCode = 130099)
    }

    @Test
    fun conteudoForaDoFormatoERecusado() {
        for (text in listOf("", "{", "[]", """{"package":"chat.papo.mobile"}""", manifest(apks = "[]"), manifest(notes = "[]"))) {
            assertProblem(UpdateProblem.Untrusted, text)
        }
    }

    @Test
    fun tamanhoOuHashInvalidoERecusado() {
        for (size in listOf(0L, -1L, 301L * 1024 * 1024)) {
            assertProblem(UpdateProblem.Untrusted, manifest(apks = """{"arm64-v8a":{"size":$size,"sha256":"$hash"}}"""))
        }
        for (bad in listOf("", "a1", hash.uppercase(), "g" + hash.drop(1), hash + "0")) {
            assertProblem(UpdateProblem.Untrusted, manifest(apks = """{"arm64-v8a":{"size":10,"sha256":"$bad"}}"""))
        }
    }

    @Test
    fun asNotasDaVersaoInstaladaSaemDoArquivoDela() {
        val notes = UpdateNotes.parse("""{"pt":["Um"],"en":["One"],"es":["Uno"]}""")
        assertEquals(listOf("Uno"), notes?.inLanguage("es"))
        assertEquals(listOf("Um"), notes?.inLanguage("fr"))
        for (text in listOf("", " ", "{", "[]", "{}", """{"pt":[]}""", """{"en":["One"]}""", """{"pt":"Um"}""")) {
            assertNull(UpdateNotes.parse(text), text)
        }
    }

    @Test
    fun soOsDownloadsDoRepositorioEOsArquivosDoGitHubPassam() {
        val accepted = listOf(
            "$downloads/v0.13.0/update.json",
            "https://release-assets.githubusercontent.com/x/1?sp=r&sig=a%2Bb%3D",
            "https://objects.githubusercontent.com/x",
        )
        for (url in accepted) assertTrue(isTrustedDownloadUrl(url), url)

        val refused = listOf(
            "",
            "http://release-assets.githubusercontent.com/x",
            "HTTPS://release-assets.githubusercontent.com/x",
            "https://githubusercontent.com/x",
            "https://.githubusercontent.com/x",
            "https://evilgithubusercontent.com/x",
            "https://release-assets.githubusercontent.com.evil.example/x",
            "https://evil.example/.githubusercontent.com",
            "https://evil.example?.githubusercontent.com",
            "https://evil.example#.githubusercontent.com",
            "https://evil.example\\.githubusercontent.com/x",
            "https://user@release-assets.githubusercontent.com/x",
            "https://release-assets.githubusercontent.com:8443/x",
            "https://release-assets.githubusercontent.com/a b",
            "https://release-assets.githubusercontent.com/é",
            "https://release-assets.githubusercontent.com/\n",
            "https://release-assets.githubusercontent.com/" + "a".repeat(5000),
            "https://github.com/outro/papo-mobile/releases/download/v0.13.0/update.json",
            "${ProjectRepository.RELEASES_URL}/tag/v0.13.0",
            "$downloads/v0.13.0/../../../../../outro/x",
            "$downloads/v0.13.0/%2e%2e/x",
            "/relativo",
        )
        for (url in refused) assertFalse(isTrustedDownloadUrl(url), url)
    }
}
