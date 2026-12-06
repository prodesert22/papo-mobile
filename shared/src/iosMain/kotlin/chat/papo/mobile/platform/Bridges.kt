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
class FlowSubscription internal constructor(private val job: Job) {
    fun close() = job.cancel()
}

object Flows {
    /**
     * Entrega cada valor de [flow] a [onEach] na thread principal, até [FlowSubscription.close]. Um `StateFlow` entrega o valor
     * atual logo na assinatura. O tipo do valor some na passagem para o Objective-C: o Swift converte com `as!`.
     */
    fun watch(flow: Flow<*>, onEach: (Any?) -> Unit): FlowSubscription {
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { flow.collect { onEach(it) } }
        return FlowSubscription(job)
    }
}

/**
 * O dono do [ViewModelStore] de uma tela. A tela em Swift guarda o handle e chama [close] ao sair: o store limpa o ViewModel,
 * que cancela o `viewModelScope` e fecha o que abriu. Cada tela tem a sua subclasse, com o ViewModel no tipo certo: um
 * parâmetro genérico chegaria ao Swift com uma nulidade que depende do limite superior.
 */
open class ScreenHandle internal constructor(private val store: ViewModelStore) {
    fun close() = store.clear()
}

/** Cria [VM] num store próprio, pela mesma fábrica que o `viewModel {}` do Compose usa. */
internal inline fun <reified VM : ViewModel> storedViewModel(crossinline make: () -> VM): Pair<VM, ViewModelStore> {
    val store = ViewModelStore()
    val factory = viewModelFactory { initializer { make() } }
    return ViewModelProvider.create(store, factory)[VM::class] to store
}
