package chat.papo.mobile

import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.platform.AdminAreaItem
import chat.papo.mobile.platform.AdminCenteredReducer
import chat.papo.mobile.platform.AdminScreens
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A ponte da administração do iOS: a escolha da aba e o recorte central que o redutor do iOS não faz sozinho. */
class AdminBridgesTest {
    private fun area(name: String) = AdminAreaItem(name, "admin_area_${name.lowercase()}", "admin_area_${name.lowercase()}_summary")

    @Test
    fun firstAllowedAreaIsShownWhenNoneWasChosenYet() {
        val choice = AdminScreens.choose(listOf(area("Roles"), area("Audit")), "")
        assertEquals("Roles", choice.selected)
        assertFalse(choice.lost)
        assertFalse(choice.none)
    }

    @Test
    fun chosenAreaStaysWhileTheAccountStillSeesIt() {
        val choice = AdminScreens.choose(listOf(area("Roles"), area("Audit")), "Audit")
        assertEquals("Audit", choice.selected)
        assertFalse(choice.lost)
        assertFalse(choice.none)
    }

    @Test
    fun lostAreaFallsBackToTheFirstOneAndSaysSo() {
        val choice = AdminScreens.choose(listOf(area("Roles"), area("Audit")), "Webhooks")
        assertEquals("Roles", choice.selected)
        assertTrue(choice.lost)
        assertFalse(choice.none)
    }

    @Test
    fun noAreaLeftMeansNone() {
        assertTrue(AdminScreens.choose(emptyList(), "Roles").none)
        assertTrue(AdminScreens.choose(emptyList(), "").none)
    }

    @Test
    fun anUnknownAreaNameCountsAsNoneChosen() {
        val choice = AdminScreens.choose(listOf(area("Emojis")), "Nonsense")
        assertEquals("Emojis", choice.selected)
        assertFalse(choice.lost)
    }

    /** O redutor de dentro: guarda o recorte que recebeu e devolve uma imagem pronta, ou o que o teste mandou. */
    private class FakeReducer(private val info: SourceImageInfo?) : ImageReducer {
        var crops = mutableListOf<CropRequest?>()
        var inspected = 0

        override suspend fun inspect(source: ByteArray): SourceImageInfo? {
            inspected++
            return info
        }

        override suspend fun reduce(source: ByteArray, kind: ProfileImageKind, crop: CropRequest?): ImageReduction {
            crops += crop
            return ImageReduction.Ready(ReducedImage(source, "image/jpeg", 1, 1, animated = false))
        }
    }

    private val bytes = ByteArray(4)

    @Test
    fun landscapeImageIsCroppedAtTheCenterForAnAvatar() = runTest {
        val inner = FakeReducer(SourceImageInfo(1000, 500, animated = false))
        AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Avatar, null)
        // O maior quadrado que cabe em 1000 x 500 é o de 500 x 500, começando em x = 250.
        assertEquals(CropRequest(0, 0.25f, 0f, 0.5f, 1f), inner.crops.single())
    }

    @Test
    fun portraitImageIsCroppedAtTheCenterForAnEmoji() = runTest {
        val inner = FakeReducer(SourceImageInfo(400, 800, animated = false))
        AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Emoji, null)
        assertEquals(CropRequest(0, 0f, 0.25f, 1f, 0.5f), inner.crops.single())
    }

    @Test
    fun theCropThePersonChoseIsKept() = runTest {
        val inner = FakeReducer(SourceImageInfo(1000, 500, animated = false))
        val chosen = CropRequest(1, 0.1f, 0.2f, 0.3f, 0.4f)
        AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Avatar, chosen)
        assertEquals(chosen, inner.crops.single())
        assertEquals(0, inner.inspected)
    }

    @Test
    fun anAnimationGoesThroughWithoutACrop() = runTest {
        val inner = FakeReducer(SourceImageInfo(1000, 500, animated = true))
        AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Avatar, null)
        assertNull(inner.crops.single())
    }

    @Test
    fun whatTheDeviceCannotOpenIsRefusedWithoutReducing() = runTest {
        val inner = FakeReducer(null)
        val result = AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Avatar, null)
        assertEquals(ImageRefusal.NotAnImage, assertIs<ImageReduction.Refused>(result).reason)
        assertTrue(inner.crops.isEmpty())
    }

    @Test
    fun anImageTooSmallForTheAspectIsRefused() = runTest {
        val inner = FakeReducer(SourceImageInfo(2, 1, animated = false))
        val result = AdminCenteredReducer(inner).reduce(bytes, ProfileImageKind.Banner, null)
        assertEquals(ImageRefusal.NotAnImage, assertIs<ImageReduction.Refused>(result).reason)
        assertTrue(inner.crops.isEmpty())
    }
}
