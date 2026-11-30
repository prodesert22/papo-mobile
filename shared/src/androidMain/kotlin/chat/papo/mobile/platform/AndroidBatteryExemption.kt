package chat.papo.mobile.platform

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import chat.papo.mobile.chat.BatteryExemption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A isenção da otimização de bateria do Android ([PowerManager.isIgnoringBatteryOptimizations]). O pedido é o do próprio
 * sistema (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`): uma caixa de diálogo em que a pessoa escolhe; o app não muda nada
 * sozinho. Sem a caixa (alguns aparelhos a removem), abre a lista de apps das configurações de bateria.
 */
class AndroidBatteryExemption(context: Context, private val activities: ActivityHolder) : BatteryExemption {
    private val app = context.applicationContext
    private val power = app.getSystemService(PowerManager::class.java)
    private val _exempt = MutableStateFlow(read())

    override val exempt: StateFlow<Boolean> = _exempt.asStateFlow()

    override fun refresh() {
        _exempt.value = read()
    }

    @SuppressLint("BatteryLife")
    override fun request() {
        if (launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${app.packageName}")))) return
        launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun read(): Boolean = power?.isIgnoringBatteryOptimizations(app.packageName) == true

    private fun launch(intent: Intent): Boolean = try {
        val activity = activities.current
        if (activity != null) {
            activity.startActivity(intent)
        } else {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
