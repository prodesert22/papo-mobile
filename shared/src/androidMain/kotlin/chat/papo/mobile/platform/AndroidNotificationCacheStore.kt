package chat.papo.mobile.platform

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import chat.papo.mobile.chat.AvatarShrinker
import chat.papo.mobile.chat.NotificationCacheStore
import chat.papo.mobile.media.fitWithin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * O arquivo do cache das notificações (`NotificationCache`), cifrado com AES-256-GCM por uma chave própria do Android Keystore.
 *
 * Exceção às regras 7 e 8, por decisão do mantenedor: a chave **não exige a digital** ([KeyGenParameterSpec.Builder.setUserAuthenticationRequired]
 * fica desligado), para um push com o app bloqueado, sem sessão e sem a chave mestra, poder ler nomes e fotos. O que a protege é o
 * Keystore (a chave não sai dele; o arquivo sozinho não abre) e [requireUnlockedDevice]: com a tela do aparelho trancada por
 * PIN, padrão ou digital o Keystore recusa a chave, e o cache fica sem leitura nem escrita até o aparelho ser destrancado, como
 * os demais dados do app. A chave mestra, os bancos e o cache de mídia continuam atrás da digital.
 *
 * Um arquivo só (`files/<nome>.bin`, no diretório privado do app): `versão (1) | nonce (12) | texto cifrado e etiqueta`, com a versão
 * e o nome do cofre como dados autenticados. O nonce é sorteado pelo Keystore a cada gravação. Grava por [AtomicFile]: o novo
 * conteúdo, já cifrado, vai para um arquivo temporário e só então troca o antigo.
 *
 * Um arquivo adulterado, truncado ou de uma chave que se perdeu é apagado e conta como vazio; um arquivo que só não abre porque o
 * aparelho está trancado fica, e o erro sobe. [name] define o arquivo e o alias da chave; os testes usam outro.
 *
 * Não usa `EncryptedFile`/`EncryptedSharedPreferences` (`androidx.security:security-crypto`, descontinuado): eles amarram o
 * conteúdo a uma chave mestra do Jetpack e a um esquema de chaves em Tink que este arquivo, de um formato só, não precisa, e a
 * biblioteca já não recebe correções (regra 13).
 */
class AndroidNotificationCacheStore(
    private val context: Context,
    name: String = "notification-cache",
    // Desligado por decisão do mantenedor: o push chega quase sempre com a tela do aparelho trancada, e o cache só guarda
    // o que a notificação já mostra na tela de bloqueio. O arquivo fica no armazenamento que só abre depois do primeiro
    // desbloqueio desde que o aparelho ligou.
    private val requireUnlockedDevice: Boolean = false,
) : NotificationCacheStore {
    private val file = AtomicFile(File(context.filesDir, "$name.bin"))
    private val alias = "papo.$name"
    private val aad = "papo.$name.v$VERSION".encodeToByteArray()
    private val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        val raw = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return@withContext null
        }
        if (raw.size < HEADER + TAG_BYTES || raw[0] != VERSION) return@withContext discard()
        try {
            val key = existingKey() ?: return@withContext discard()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, raw, 1, NONCE_BYTES))
            cipher.updateAAD(aad)
            cipher.doFinal(raw, HEADER, raw.size - HEADER)
        } catch (_: KeyPermanentlyInvalidatedException) {
            discard()
        } catch (_: AEADBadTagException) {
            discard()
        } catch (e: GeneralSecurityException) {
            // A chave recusada com o aparelho trancado não diz nada do arquivo: ele fica. Com o aparelho destrancado, nada abre mais.
            if (deviceLocked()) throw e
            discard()
        }
    }

    override suspend fun write(content: ByteArray) {
        withContext(Dispatchers.IO) {
            val cipher = try {
                encryptCipher(existingKey() ?: generateKey())
            } catch (_: KeyPermanentlyInvalidatedException) {
                // A chave não vale mais (o aparelho a invalidou): o arquivo dela também não, e se recomeça com uma nova.
                delete()
                encryptCipher(generateKey())
            }
            cipher.updateAAD(aad)
            val sealed = cipher.doFinal(content)
            check(cipher.iv.size == NONCE_BYTES) { "o Keystore não sorteou um nonce de $NONCE_BYTES bytes" }
            val stream = file.startWrite()
            try {
                stream.write(byteArrayOf(VERSION) + cipher.iv + sealed)
                file.finishWrite(stream)
            } catch (e: IOException) {
                file.failWrite(stream)
                throw e
            }
        }
    }

    override fun delete() {
        file.delete()
        runCatching { if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias) }
    }

    /** O arquivo não vale mais (adulterado, truncado, sem a chave): sai com a chave, e o cache recomeça vazio. */
    private fun discard(): ByteArray? {
        delete()
        return null
    }

    private fun deviceLocked(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true

    private fun encryptCipher(key: SecretKey): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    private fun existingKey(): SecretKey? = keyStore.getKey(alias, null) as? SecretKey

    /**
     * A chave do cache: AES-256, sem autenticação do usuário. Não pede StrongBox: ele é lento para um arquivo de até uns
     * 1,5 MB lido a cada push, e o que ele acrescenta (proteção contra o sistema comprometido) não muda o que esta chave promete.
     */
    private fun generateKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setUnlockedDeviceRequired(requireUnlockedDevice)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        const val KEY_BITS = 256

        /** Versão e nonce, antes do texto cifrado. */
        const val HEADER = 1 + NONCE_BYTES
    }
}

/**
 * Reduz a imagem de quem escreve para o cache das notificações: lado maior de [SIZE_PX] px, WebP com perda. Decodifica já no
 * tamanho final (a imagem inteira nunca existe na memória) e só em memória; o resultado tem uns poucos KB.
 */
class AndroidAvatarShrinker : AvatarShrinker {
    override suspend fun shrink(image: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(image))) { decoder, info, _ ->
                val target = fitWithin(info.size.width, info.size.height, SIZE_PX)
                decoder.setTargetSize(target.width, target.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: IOException) {
            // `ImageDecoder.DecodeException`: não é imagem, está cortada ou o formato não é suportado.
            return@withContext null
        }
        try {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        /** O mesmo lado que o ícone das notificações usa: guardar mais que isso não aparece. */
        const val SIZE_PX = NotificationAvatarIcon.SIZE_PX

        private const val QUALITY = 80
    }
}
