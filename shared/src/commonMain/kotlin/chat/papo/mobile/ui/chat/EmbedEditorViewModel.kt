package chat.papo.mobile.ui.chat

import androidx.lifecycle.ViewModel
import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormField
import chat.papo.mobile.chat.withField
import chat.papo.mobile.chat.withFieldChanged
import chat.papo.mobile.chat.withFieldMoved
import chat.papo.mobile.chat.withoutField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * O formulário do editor de embed de uma conversa. Mora no armazém da conversa, que sobrevive a girar o aparelho e é
 * esvaziado ao travar o app: o que foi digitado e as imagens escolhidas na galeria (só referências) não ficam em
 * memória depois do bloqueio. Quem fecha o editor chama [reset].
 */
class EmbedEditorViewModel : ViewModel() {
    private val _form = MutableStateFlow(EmbedForm())
    val form: StateFlow<EmbedForm> = _form.asStateFlow()

    /** O próximo id de campo: cada campo tem o seu para a tela o seguir quando ele muda de lugar. */
    private var nextFieldId = 0

    fun change(edit: (EmbedForm) -> EmbedForm) = _form.update(edit)

    fun addField() = _form.update { it.withField(EmbedFormField(nextFieldId++)) }

    fun removeField(id: Int) = _form.update { it.withoutField(id) }

    fun changeField(id: Int, edit: (EmbedFormField) -> EmbedFormField) = _form.update { it.withFieldChanged(id, edit) }

    fun moveField(id: Int, by: Int) = _form.update { it.withFieldMoved(id, by) }

    fun reset() {
        _form.value = EmbedForm()
    }
}
