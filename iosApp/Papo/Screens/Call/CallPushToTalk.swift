import Shared
import SwiftUI

/// "Apertar para falar" da chamada, como o `PushToTalk` do Android: a chave que liga o modo (só desta chamada, o Android também
/// não a guarda) e, ligado, o botão que abre o microfone enquanto é segurado. Quem decide tudo é o `CallController`: o modo
/// guarda o estado do microfone para voltar a ele ao desligar, e o `voice_mute` ao servidor sai com o ritmo dele.
///
/// Não há ajuste para isto nas configurações: no Android também não há, e a chave mora na própria chamada. A view é autônoma e
/// só precisa do controlador e do estado dele.
struct CallPushToTalk: View {
    let controller: CallController?
    let state: CallState
    /// Chamado a cada toque na chave, para a tela na horizontal adiar o sumiço dos controles.
    var onTouch: () -> Void = {}

    private var ready: Bool {
        state.phase == CallPhase.connected || state.phase == CallPhase.reconnecting
    }

    var body: some View {
        VStack(spacing: 8) {
            Toggle(isOn: Binding(
                get: { state.pushToTalk },
                set: { enabled in
                    onTouch()
                    controller?.setPushToTalk(enabled: enabled)
                }
            )) {
                Text(L("call_push_to_talk")).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
            }
            .tint(.green)
            .disabled(!ready)
            .accessibilityIdentifier("call.pushToTalk")
            if state.pushToTalk {
                CallHoldToTalkButton(talking: state.talking) { talking in
                    controller?.setTalking(talking: talking)
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }
}

/// O botão de falar: o microfone abre ao tocar e fecha ao soltar, ao arrastar o dedo para fora do botão, ao o toque ser cancelado
/// pelo sistema e quando a tela sai (como o `HoldToTalkButton` do Android). Com o leitor de tela ligado não se pode "segurar":
/// tocar duas vezes alterna.
struct CallHoldToTalkButton: View {
    let talking: Bool
    let onTalking: (Bool) -> Void

    /// Verdadeiro enquanto o dedo está sobre o botão; o sistema o devolve a falso quando o toque acaba ou é cancelado.
    @GestureState private var held = false

    var body: some View {
        let label = L(talking ? "call_push_to_talk_talking" : "call_push_to_talk_hold")
        GeometryReader { proxy in
            Text(label)
                .font(.headline)
                .foregroundStyle(talking ? Color.black : Color.white)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(talking ? Color.green : Color.white.opacity(0.18), in: Capsule())
                .contentShape(Capsule())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .updating($held) { value, isHeld, _ in
                            isHeld = CGRect(origin: .zero, size: proxy.size).contains(value.location)
                        }
                )
        }
        .frame(height: 64)
        .onChange(of: held) { _, now in onTalking(now) }
        .onDisappear { onTalking(false) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { onTalking(!talking) }
        .accessibilityIdentifier("call.holdToTalk")
    }
}
