package chat.papo.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.security.keystore.KeyInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.chat.CachedAuthorInput
import chat.papo.mobile.chat.CachedConversationInput
import chat.papo.mobile.chat.CachedServerInput
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationCache
import chat.papo.mobile.chat.NotificationCacheUpdate
import chat.papo.mobile.platform.AndroidAvatarShrinker
import chat.papo.mobile.platform.AndroidNotificationCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O arquivo do cache das notificações no Android Keystore de verdade, e o redutor de imagens. Usa um nome próprio ("teste"), sem
 * tocar no arquivo nem na chave do app instalado. A chave que não exige a digital abre sem pedir nada ao teste; o
 * aparelho de teste precisa estar destrancado (a chave só abre assim).
 */
@RunWith(AndroidJUnit4::class)
class NotificationCacheStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file get() = File(context.filesDir, "$NAME.bin")
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun store() = AndroidNotificationCacheStore(context, NAME)

    @Before
    @After
    fun clean() = store().delete()

    @Test
    fun semArquivoNaoHaNada() = runTest {
        assertNull(store().read())
    }

    @Test
    fun gravaELeDeNovoAteComOutraInstancia() = runTest {
        val content = "primeiro conteúdo".encodeToByteArray()

        store().write(content)

        assertContentEquals(content, store().read())
        val second = "segundo, maior que o primeiro ".repeat(500).encodeToByteArray()
        store().write(second)
        assertContentEquals(second, store().read())
    }

    @Test
    fun oArquivoNaoTemONomeEmClaroNemEmBase64() = runTest {
        val name = "Ana Souza Teste"
        store().write("""{"displayName":"$name"}""".encodeToByteArray())

        val raw = file.readBytes()
        val text = raw.toString(Charsets.ISO_8859_1)

        assertFalse(name in text)
        assertFalse(java.util.Base64.getEncoder().encodeToString(name.encodeToByteArray()).trimEnd('=') in text)
        assertFalse("displayName" in text)
    }

    @Test
    fun cadaGravacaoUsaUmNonceNovo() = runTest {
        val content = "mesmo conteúdo".encodeToByteArray()

        store().write(content)
        val first = file.readBytes()
        store().write(content)
        val second = file.readBytes()

        assertEquals(first.size, second.size)
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun arquivoAdulteradoValeComoVazioESaiComAChave() = runTest {
        store().write("conteúdo".encodeToByteArray())
        val raw = file.readBytes()
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 1).toByte()
        file.writeBytes(raw)

        assertNull(store().read())

        assertFalse(file.exists())
        assertFalse(keyStore.containsAlias(ALIAS))
        // E o cache recomeça: uma gravação nova com uma chave nova.
        store().write("de novo".encodeToByteArray())
        assertContentEquals("de novo".encodeToByteArray(), store().read())
    }

    @Test
    fun arquivoComOCabecalhoAdulteradoOuTruncadoValeComoVazio() = runTest {
        store().write("conteúdo".encodeToByteArray())
        val raw = file.readBytes()
        raw[3] = (raw[3].toInt() xor 1).toByte()
        file.writeBytes(raw)
        assertNull(store().read())
        assertFalse(file.exists())

        store().write("conteúdo".encodeToByteArray())
        file.writeBytes(file.readBytes().copyOf(10))
        assertNull(store().read())
        assertFalse(file.exists())

        store().write("conteúdo".encodeToByteArray())
        val wrongVersion = file.readBytes().also { it[0] = 9 }
        file.writeBytes(wrongVersion)
        assertNull(store().read())
        assertFalse(file.exists())
    }

    @Test
    fun arquivoSemAChaveValeComoVazio() = runTest {
        store().write("conteúdo".encodeToByteArray())
        keyStore.deleteEntry(ALIAS)

        assertNull(store().read())

        assertFalse(file.exists())
    }

    @Test
    fun apagarTiraOArquivoEAChave() = runTest {
        store().write("conteúdo".encodeToByteArray())
        assertTrue(file.exists())
        assertTrue(keyStore.containsAlias(ALIAS))

        store().delete()

        assertFalse(file.exists())
        assertFalse(keyStore.containsAlias(ALIAS))
        assertNull(store().read())
    }

    @Test
    fun aChaveNaoExigeADigitalNemOAparelhoDestrancado() = runTest {
        store().write("conteúdo".encodeToByteArray())

        val key = keyStore.getKey(ALIAS, null) as SecretKey
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo

        assertFalse(info.isUserAuthenticationRequired)
        assertEquals(256, info.keySize)
        // O cache precisa abrir com a tela trancada (decisão do mantenedor). O `KeyInfo.isUnlockedDeviceRequired` do emulador
        // (API 36) não reflete o que a chave pediu, então isso é conferido pelo comportamento, com a tela trancada, fora daqui.
    }

    @Test
    fun oCacheCompletoAcompanhaOArquivoCifradoEOsDadosVoltamEmOutraInstancia() = runTest {
        val photo = png(400, 300, Color.RED)
        fun cache() = NotificationCache(store(), AndroidAvatarShrinker(), Dispatchers.IO, { true }, { 1_800_000_000_000L })
        cache().update(
            "conta-a",
            NotificationCacheUpdate(
                server = CachedServerInput("CYBER DIVERGENTES", "eu", photo),
                conversations = mapOf("7a2e2c1b-2222-4222-8222-222222222222" to CachedConversationInput(ConversationKind.Channel, "geral", null)),
                authors = listOf(CachedAuthorInput("u:0b6f1c1a-4444-4444-8444-444444444444", "ana", "Ana Souza Teste", photo)),
            ),
        )

        val found = assertNotNull(cache().lookup("7a2e2c1b-2222-4222-8222-222222222222", "ana"))

        assertEquals("CYBER DIVERGENTES", found.server.name)
        assertEquals("Ana Souza Teste", found.author?.displayName)
        val image = assertNotNull(found.author?.image).bytes
        assertTrue(image.size <= NotificationCache.MAX_IMAGE_BYTES)
        assertFalse("Ana Souza Teste" in file.readBytes().toString(Charsets.ISO_8859_1))
    }

    // O redutor de imagens

    @Test
    fun oRedutorDeixaOLadoMaiorEm128pxEAImagemPequena() = runTest {
        val small = assertNotNull(AndroidAvatarShrinker().shrink(png(400, 300, Color.BLUE)))

        val bitmap = assertNotNull(BitmapFactory.decodeByteArray(small, 0, small.size))
        assertEquals(128, bitmap.width)
        assertEquals(96, bitmap.height)
        assertTrue(small.size <= NotificationCache.MAX_IMAGE_BYTES, "bytes: ${small.size}")
    }

    @Test
    fun oRedutorNaoAmpliaEDevolveNuloParaOQueNaoEImagem() = runTest {
        val shrinker = AndroidAvatarShrinker()

        val tiny = assertNotNull(shrinker.shrink(png(40, 30, Color.GREEN)))
        val bitmap = assertNotNull(BitmapFactory.decodeByteArray(tiny, 0, tiny.size))

        assertEquals(40, bitmap.width)
        assertNull(shrinker.shrink("isto não é uma imagem".encodeToByteArray()))
        assertNull(shrinker.shrink(ByteArray(0)))
    }

    private fun png(width: Int, height: Int, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private companion object {
        const val NAME = "notification-cache-teste"
        const val ALIAS = "papo.$NAME"
    }
}
