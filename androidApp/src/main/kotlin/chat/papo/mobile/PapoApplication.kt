package chat.papo.mobile

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import chat.papo.mobile.platform.ActivityHolder
import chat.papo.mobile.platform.AndroidCallPresentation
import chat.papo.mobile.platform.AndroidPushTokens
import chat.papo.mobile.platform.CallService
import chat.papo.mobile.platform.NotificationActionHost
import chat.papo.mobile.platform.createAndroidGraph

class PapoApplication : Application(), NotificationActionHost {
    override val activities = ActivityHolder()

    /** A janela flutuante e a notificação da chamada; a `MainActivity` se liga a ela. Só existe depois de [onCreate] (precisa do contexto). */
    lateinit var callPresentation: AndroidCallPresentation
        private set

    override lateinit var graph: AppGraph
        private set

    /** O token do FCM; o serviço de push o alimenta e as contas o leem. Só existe depois de [onCreate] (precisa do contexto). */
    lateinit var pushTokens: AndroidPushTokens
        private set

    /** O idioma do aparelho mudou: o processo volta ao idioma escolhido no app (notificações e serviços leem o do processo). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::graph.isInitialized) graph.language?.apply()
    }

    override fun onCreate() {
        super.onCreate()
        pushTokens = AndroidPushTokens(this)
        callPresentation = AndroidCallPresentation(this, activities)
        graph = createAndroidGraph(
            this, activities, R.drawable.ic_stat_notification, R.color.push_notification_color, R.raw.aboutlibraries, pushTokens, callPresentation,
            klipyApiKey = BuildConfig.KLIPY_API_KEY,
        )
        CallService.hangupHandler = { graph.currentSession()?.calls?.leave() }
        CallService.muteHandler = { graph.currentSession()?.calls?.toggleMute() }

        // O bloqueio automático conta o tempo com o app inteiro fora da tela,
        // não a cada troca de Activity.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = graph.onForeground()
                override fun onStop(owner: LifecycleOwner) = graph.onBackground()
            },
        )
    }
}
