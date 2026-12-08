import Shared
import SwiftUI

/// A tela do app bloqueado, como a `LockScreen` do Compose: pede o Face ID assim que aparece e deixa o botão para tentar de novo.
struct LockView: View {
    let lock: AppLock
    let state: LockStateLocked
    /// O que mais sai em "apagar dados" além do que o `AppLock` apaga (o compartilhamento à espera).
    var onReset: () -> Void = {}
    @State private var confirmReset = false

    private var prompt: AuthPrompt {
        AuthPrompt(title: L("lock_prompt_title"), subtitle: L("lock_prompt_subtitle"))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer()
            Text(verbatim: "papo")
                .font(.system(size: 36, weight: .regular))
                .foregroundStyle(Brand.accent)
            Spacer().frame(height: 20)
            Text(L("lock_title"))
                .font(.title.weight(.semibold))
            Spacer().frame(height: 8)
            Text(state.error ?? L("ios_lock_body"))
                .font(.body)
                .foregroundStyle(state.error != nil ? Brand.error : Brand.muted)
            Spacer().frame(height: 32)
            Button {
                Task { try? await lock.unlock(prompt: prompt) }
            } label: {
                Text(L("lock_unlock")).frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.borderedProminent)
            .disabled(state.authenticating)
            .accessibilityIdentifier("lock.unlock")
            if state.error != nil {
                Button(role: .destructive) {
                    confirmReset = true
                } label: {
                    Text(L("lock_reset")).frame(maxWidth: .infinity, minHeight: 44)
                }
            }
        }
        .padding(.horizontal, 28)
        .padding(.vertical, 32)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(Brand.background.ignoresSafeArea())
        .task {
            if state.error == nil { try? await lock.unlock(prompt: prompt) }
        }
        .alert(L("lock_reset_title"), isPresented: $confirmReset) {
            Button(L("lock_reset_confirm"), role: .destructive) {
                onReset()
                Task { try? await lock.resetLocalData() }
            }
            Button(L("action_cancel"), role: .cancel) {}
        } message: {
            Text(L("lock_reset_body"))
        }
    }
}
