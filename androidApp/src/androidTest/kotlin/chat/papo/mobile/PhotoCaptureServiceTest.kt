package chat.papo.mobile

import android.app.ActivityManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.platform.PhotoCapture
import chat.papo.mobile.platform.PhotoCaptureService
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertFalse

/**
 * O serviço que segura o processo enquanto a câmera do sistema está na frente. Uma captura que acaba logo depois de começar
 * pede o serviço e o para antes de ele subir; o `stopService` de um serviço que ainda não chamou `startForeground` faz o
 * sistema derrubar o processo (`ForegroundServiceDidNotStartInTimeException`), e então este teste nem termina: o
 * instrumentador relata "Process crashed".
 */
@RunWith(AndroidJUnit4::class)
class PhotoCaptureServiceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    @After
    fun clean() = PhotoCapture.store.cancel()

    @Test
    fun capturaQueAcabaAntesDeOServicoSubirNaoDerrubaOApp() {
        // Na thread principal, como no app: o pedido e a parada saem antes de `onStartCommand` rodar.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            PhotoCaptureService.start(context)
            PhotoCaptureService.stop(context)
        }
        // O sistema cobra o primeiro plano em alguns segundos; o processo tem de seguir vivo depois disso.
        Thread.sleep(SYSTEM_DEADLINE_MS)

        assertFalse(running(), "o serviço sobe, vê que não há captura e sai sozinho")
    }

    @Test
    fun repetirPedirEPararNaoDeixaOServicoDePe() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            repeat(5) {
                PhotoCaptureService.start(context)
                PhotoCaptureService.stop(context)
            }
        }
        Thread.sleep(SYSTEM_DEADLINE_MS)

        assertFalse(running())
    }

    @Test
    fun comACapturaEmCursoOServicoFicaEmPrimeiroPlanoEDesceComEla() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            PhotoCapture.store.begin()
            PhotoCaptureService.start(context)
        }
        waitFor { foreground() == true }

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            PhotoCapture.store.cancel()
            PhotoCaptureService.stop(context)
        }
        waitFor { !running() }
    }

    private fun waitFor(condition: () -> Boolean) {
        val limit = System.currentTimeMillis() + 10_000
        while (!condition()) {
            if (System.currentTimeMillis() > limit) throw AssertionError("a condição não valeu em 10 s")
            Thread.sleep(50)
        }
    }

    @Suppress("DEPRECATION") // getRunningServices ainda devolve os serviços do próprio app
    private fun service() = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(Int.MAX_VALUE)
        .firstOrNull { it.service.className == PhotoCaptureService::class.java.name && it.service.packageName == context.packageName }

    private fun running(): Boolean = service() != null

    /** Nulo sem o serviço; verdadeiro se ele está em primeiro plano. */
    private fun foreground(): Boolean? = service()?.foreground

    private companion object {
        /** Mais que o prazo do sistema para `startForeground` (5 s nas versões antigas, 10 s nas novas). */
        const val SYSTEM_DEADLINE_MS = 11_000L
    }
}
