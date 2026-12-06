package chat.papo.mobile.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * O dispatcher de E/S da plataforma ([chat.papo.mobile.core.AppDispatchers.io]), para as telas que leem um arquivo escolhido
 * (o provedor do sistema bloqueia a thread). O `Dispatchers.IO` não existe no código comum (só na JVM e no nativo), por isso
 * ele vem da plataforma pelo `PapoApp`. Sem quem o forneça (uma prévia), vale o `Default`.
 */
val LocalIoDispatcher = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.Default }
