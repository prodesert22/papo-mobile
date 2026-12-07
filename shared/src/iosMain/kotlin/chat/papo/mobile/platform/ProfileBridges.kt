package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.chat.UserProfile
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.ui.profile.EditProfileViewModel
import chat.papo.mobile.ui.profile.PendingCrop
import chat.papo.mobile.ui.profile.ProfileViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import kotlin.coroutines.resume

class ProfileHandle internal constructor(val viewModel: ProfileViewModel, store: ViewModelStore) : ScreenHandle(store)

class EditProfileHandle internal constructor(val viewModel: EditProfileViewModel, store: ViewModelStore) : ScreenHandle(store)

/** As telas de perfil do app iOS. */
object ProfileScreens {
    fun profile(session: AccountSession, userId: String): ProfileHandle {
        val (viewModel, store) = storedViewModel { ProfileViewModel(session, userId) }
        return ProfileHandle(viewModel, store)
    }

    fun editProfile(session: AccountSession, resizer: ImageResizer): EditProfileHandle {
        val (viewModel, store) = storedViewModel { EditProfileViewModel(session, IosImageReducer(resizer), Dispatchers.IO) }
        return EditProfileHandle(viewModel, store)
    }

    /** A data em que a conta foi criada, pelo `core/Time.kt`; null se o servidor não a mandou. */
    fun memberSince(profile: UserProfile): String? = profile.memberSince?.formatDate()

    /**
     * O recorte centrado de [pending] na proporção do tipo: o iOS ainda não tem a tela de recorte do Android, e a imagem
     * escolhida segue com o centro dela. A região é a que o `CropRequest` descreve (de 0 a 1, sem girar).
     */
    fun centerCrop(pending: PendingCrop): CropRequest {
        val kind = pending.kind
        val target = kind.aspectWidth.toFloat() / kind.aspectHeight
        val source = pending.width.toFloat() / pending.height
        return if (source > target) {
            val width = target / source
            CropRequest(quarterTurns = 0, left = (1f - width) / 2f, top = 0f, width = width, height = 1f)
        } else {
            val height = source / target
            CropRequest(quarterTurns = 0, left = 0f, top = (1f - height) / 2f, width = 1f, height = height)
        }
    }
}

/** O catálogo de emojis Unicode que o app traz, para o seletor; null se não pôde ser lido (nada lança para o Swift). */
object IosEmoji {
    @Throws(CancellationException::class)
    suspend fun catalog(): UnicodeEmojiCatalog? = try {
        UnicodeEmojis.get()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

/** O resultado de [ImageResizer.reduce]: a imagem pronta, ou [refusal] dizendo por que ela não serve. */
class ResizeResult(
    val data: NSData?,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val animated: Boolean,
    val refusal: ImageRefusal?,
)

/**
 * A redução de imagem do perfil, em Swift (ImageIO e UIKit): lê o tamanho já na orientação do EXIF, recorta, reduz e
 * recodifica sem metadados, em memória. Termina pelos `completion`, em qualquer thread; o [IosImageReducer] os transforma em
 * `suspend`, que o Swift não implementa.
 */
interface ImageResizer {
    fun inspect(data: NSData, completion: (SourceImageInfo?) -> Unit)

    fun reduce(data: NSData, kind: ProfileImageKind, crop: CropRequest?, completion: (ResizeResult) -> Unit)
}

/** [ImageReducer] sobre o [ImageResizer] do Swift. */
class IosImageReducer(private val resizer: ImageResizer) : ImageReducer {
    override suspend fun inspect(source: ByteArray): SourceImageInfo? = suspendCancellableCoroutine { continuation ->
        resizer.inspect(source.toNSData()) { if (continuation.isActive) continuation.resume(it) }
    }

    override suspend fun reduce(source: ByteArray, kind: ProfileImageKind, crop: CropRequest?): ImageReduction {
        val result = suspendCancellableCoroutine { continuation ->
            resizer.reduce(source.toNSData(), kind, crop) { if (continuation.isActive) continuation.resume(it) }
        }
        result.refusal?.let { return ImageReduction.Refused(it) }
        val data = result.data ?: return ImageReduction.Refused(ImageRefusal.NotAnImage)
        return ImageReduction.Ready(ReducedImage(data.toByteArray(), result.mimeType, result.width, result.height, result.animated))
    }
}
