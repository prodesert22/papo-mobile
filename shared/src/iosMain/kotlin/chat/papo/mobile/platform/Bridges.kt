package chat.papo.mobile.platform

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/*
 * A ponte do Kotlin para as telas em Swift, escrita à mão. O SKIE, que geraria isto, ainda não tem versão para o Kotlin 2.4 do
 * projeto (touchlab/SKIE#187), e o KMP-NativeCoroutines também segue a versão do compilador; as poucas funções abaixo bastam.
 */

/** Uma assinatura de [Flows.watch]: o Swift a fecha quando a tela sai (regra 7). */
class Subscription internal constructor(private val job: Job) {
    fun close() = job.cancel()
}

object Flows {
    /**
     * Entrega cada valor de [flow] a [onEach] na thread principal, até [Subscription.close]. Um `StateFlow` entrega o valor
     * atual logo na assinatura. O tipo do valor some na passagem para o Objective-C: o Swift converte com `as!`.
     */
    fun watch(flow: Flow<*>, onEach: (Any?) -> Unit): Subscription {
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { flow.collect { onEach(it) } }
        return Subscription(job)
    }
}

/**
 * Um ViewModel e o [ViewModelStore] que é dono dele. A tela em Swift guarda o handle e chama [close] ao sair: o store limpa o
 * ViewModel, que cancela o `viewModelScope` e fecha o que abriu.
 */
class ScreenHandle<VM : ViewModel> internal constructor(val viewModel: VM, private val store: ViewModelStore) {
    fun close() = store.clear()
}

/** Cria [VM] num store próprio, pela mesma fábrica que o `viewModel {}` do Compose usa. */
internal inline fun <reified VM : ViewModel> screenOf(crossinline make: () -> VM): ScreenHandle<VM> {
    val store = ViewModelStore()
    val factory = viewModelFactory { initializer { make() } }
    val viewModel = ViewModelProvider.create(store, factory)[VM::class]
    return ScreenHandle(viewModel, store)
}
