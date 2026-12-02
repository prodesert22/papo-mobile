package chat.papo.mobile.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.Bundle

/**
 * O Papo no "Compartilhar" do sistema: recebe fotos, vídeos, documentos, links e texto de outros aplicativos e os repassa à
 * activity principal ([ShareIntents.forward]), que mostra onde enviá-los depois do bloqueio do app. Sem conteúdo e transparente
 * (tema `Theme.Papo.Invisible`), fora dos recentes e sem histórico: abre e fecha na mesma hora, na tarefa de quem compartilhou,
 * e o Papo aparece na tarefa dele.
 *
 * É exportada, como todo destino do "Compartilhar": o que vem no `Intent` passa por [ShareIntents.read] antes de qualquer uso, e
 * nada é lido nem enviado aqui.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Só na primeira criação: recriada, ela já repassou o que recebeu.
        if (savedInstanceState == null) {
            val forward = ShareIntents.read(this, intent)?.let { ShareIntents.forward(this, it) }
            if (forward != null) {
                try {
                    startActivity(forward)
                } catch (e: ActivityNotFoundException) {
                    // O app sem lançador não tem onde mostrar o compartilhamento: ele é ignorado.
                } catch (e: SecurityException) {
                    // O sistema recusou repassar uma concessão: o compartilhamento é ignorado, sem derrubar o app.
                }
            }
        }
        finish()
    }
}
