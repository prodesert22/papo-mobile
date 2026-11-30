package chat.papo.mobile.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Abre a tela do app nas configurações do sistema, onde a pessoa libera uma permissão que negou de vez (microfone, câmera). */
internal fun Context.openAppSettings() {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        applicationContext.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // Um aparelho sem a tela de configurações do app: não há para onde levar.
    }
}
