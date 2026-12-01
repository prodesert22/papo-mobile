package chat.papo.mobile

import android.content.pm.PackageInstaller
import chat.papo.mobile.platform.installProblem
import chat.papo.mobile.platform.isUpdateSignedBy
import chat.papo.mobile.update.UpdateProblem
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A assinatura do `update.json`, com a keystore de debug que vive no repositório (não é segredo). */
class UpdateSignatureTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
    private val keystoreFile = File(root, "androidApp/debug.keystore")
    private val password = "android"
    private val alias = "androiddebugkey"
    private val keys = KeyStore.getInstance(keystoreFile, password.toCharArray())
    private val certificate = keys.getCertificate(alias).encoded
    private val data = """{"version":"0.13.0"}""".encodeToByteArray()

    private fun sign(key: PrivateKey, algorithm: String = "SHA256withRSA"): ByteArray =
        Signature.getInstance(algorithm).run {
            initSign(key)
            update(data)
            sign()
        }

    @Test
    fun soPassaOQueAChaveDoCertificadoAssinou() {
        val key = keys.getKey(alias, password.toCharArray()) as PrivateKey
        val signature = sign(key)
        assertTrue(isUpdateSignedBy(certificate, data, signature))

        assertFalse(isUpdateSignedBy(certificate, data + 0x20, signature), "conteúdo alterado")
        assertFalse(isUpdateSignedBy(certificate, data, signature.copyOf().also { it[0] = (it[0] + 1).toByte() }), "assinatura alterada")
        assertFalse(isUpdateSignedBy(certificate, data, ByteArray(0)), "sem assinatura")
        assertFalse(isUpdateSignedBy(certificate, data, signature.copyOf(signature.size - 1)), "assinatura cortada")
        assertFalse(isUpdateSignedBy(certificate, data, sign(key, "SHA1withRSA")), "outro algoritmo")
        assertFalse(isUpdateSignedBy(ByteArray(10), data, signature), "certificado ilegível")

        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertFalse(isUpdateSignedBy(certificate, data, sign(other.private)), "outra chave")
    }

    @Test
    fun aFerramentaDaReleaseAssinaOQueOAppConfere() {
        val folder = Files.createTempDirectory("papo-sign").toFile()
        try {
            val file = File(folder, "update.json").apply { writeBytes(data) }
            val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, File(root, "tools/SignUpdate.java").path, file.path)
                .redirectErrorStream(true)
                .apply {
                    environment() += mapOf(
                        "PAPO_KEYSTORE_FILE" to keystoreFile.path,
                        "PAPO_KEYSTORE_PASSWORD" to password,
                        "PAPO_KEY_ALIAS" to alias,
                        "PAPO_KEY_PASSWORD" to password,
                    )
                }
                .start()
            val output = process.inputStream.readBytes().decodeToString()
            assertEquals(0, process.waitFor(), output)
            assertTrue(isUpdateSignedBy(certificate, file.readBytes(), File(folder, "update.json.sig").readBytes()))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun cadaFalhaDoInstaladorTemOSeuMotivo() {
        assertEquals(UpdateProblem.Cancelled, installProblem(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(UpdateProblem.Blocked, installProblem(PackageInstaller.STATUS_FAILURE_BLOCKED))
        assertEquals(UpdateProblem.Storage, installProblem(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertEquals(UpdateProblem.Incompatible, installProblem(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE))
        // Uma assinatura diferente da do app instalado chega como conflito.
        for (status in listOf(PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE, 99)) {
            assertEquals(UpdateProblem.Rejected, installProblem(status), "$status")
        }
    }
}
