package chat.papo.mobile.platform

import java.io.ByteArrayInputStream
import java.security.GeneralSecurityException
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPublicKey

/**
 * Se [signature] é a assinatura SHA256withRSA de [data] com a chave do [certificate] (X.509 em DER), como o
 * `tools/SignUpdate.java` a faz. Qualquer erro vale como "não confere".
 */
internal fun isUpdateSignedBy(certificate: ByteArray, data: ByteArray, signature: ByteArray): Boolean = try {
    val key = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certificate)).publicKey
    key is RSAPublicKey && Signature.getInstance("SHA256withRSA").run {
        initVerify(key)
        update(data)
        verify(signature)
    }
} catch (_: GeneralSecurityException) {
    false
}
