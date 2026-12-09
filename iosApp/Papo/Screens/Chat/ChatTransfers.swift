import Shared
import SwiftUI

/// Um arquivo que a conversa está baixando a pedido da pessoa (o botão de baixar de um anexo): o nome para o aviso e quanto
/// já chegou.
@MainActor
final class ChatTransfer: ObservableObject, Identifiable {
    let id: String
    let fileName: String
    @Published private(set) var received: Int64 = 0
    /// O tamanho total, ou -1 enquanto não se sabe.
    @Published private(set) var total: Int64 = -1
    fileprivate var fetch: MediaFetch?

    init(id: String, fileName: String) {
        self.id = id
        self.fileName = fileName
    }

    /// De 0 a 1, ou nil sem o total (a barra corre sem fim).
    var fraction: Double? {
        total > 0 ? min(1, Double(received) / Double(total)) : nil
    }

    fileprivate func update(received: Int64, total: Int64) {
        self.received = received
        self.total = total
    }
}

/// Os downloads que a conversa faz a pedido de quem usa (baixar um anexo para levá-lo a outro app), como o `ChatTransfers` do
/// Android: rodam no escopo da tela, continuam se o cartão rolar para fora e acabam se a conversa fechar. O aviso flutuante
/// ([TransferPopup]) mostra o mais recente, com a barra e o botão de cancelar. O mesmo arquivo não começa duas vezes. Também
/// é dono do [MediaFetcher] da conversa, que as imagens tocadas para baixar usam ([InlineFetch]).
@MainActor
final class ChatTransfers: ObservableObject {
    @Published private(set) var running: [ChatTransfer] = []
    /// O arquivo pronto para a folha de compartilhar do sistema; a tela da conversa a apresenta e o limpa ao fechar.
    @Published var sharing: SharedFile?
    /// O resultado de um download que não deu certo, ou que foi cancelado, para o aviso da conversa.
    @Published var notice: String?

    let fetcher: MediaFetcher

    init(session: AccountSession) {
        fetcher = MediaFetcher(session: session)
    }

    deinit {
        fetcher.close()
    }

    func isRunning(_ key: String) -> Bool {
        running.contains { $0.id == key }
    }

    /// Baixa [attachment] e, quando chega inteiro, entrega os bytes a [then]. Nada é gravado antes disso (regra 8).
    func download(key: String, fileName: String, messageId: String, attachment: AttachmentDto, then: @escaping (Data) -> Void) {
        guard !isRunning(key) else { return }
        let transfer = ChatTransfer(id: key, fileName: fileName)
        running.append(transfer)
        transfer.fetch = fetcher.attachment(
            messageId: messageId,
            attachment: attachment,
            onProgress: { [weak transfer] received, total in
                MainActor.assumeIsolated { transfer?.update(received: received.int64Value, total: total.int64Value) }
            },
            onDone: { [weak self, weak transfer] data in
                MainActor.assumeIsolated {
                    guard let self, let transfer else { return }
                    self.running.removeAll { $0 === transfer }
                    if let data { then(data) } else { self.notice = L("video_download_failed") }
                }
            }
        )
    }

    /// Interrompe [transfer]: o pedido é cancelado e nada fica guardado.
    func cancel(_ transfer: ChatTransfer) {
        transfer.fetch?.cancel()
        transfer.fetch = nil
        running.removeAll { $0 === transfer }
        notice = L("transfer_cancelled")
    }

    /// Entrega o arquivo à folha de compartilhar do sistema, numa pasta temporária que sai quando a folha fecha.
    func share(_ data: Data, name: String) {
        if let file = SharedFile.write(data, name: name) {
            sharing = file
        } else {
            notice = L("viewer_share_failed")
        }
    }
}

private struct ChatTransfersKey: EnvironmentKey {
    static let defaultValue: ChatTransfers? = nil
}

extension EnvironmentValues {
    /// Os downloads da conversa aberta; nil fora de uma conversa.
    var chatTransfers: ChatTransfers? {
        get { self[ChatTransfersKey.self] }
        set { self[ChatTransfersKey.self] = newValue }
    }
}

/// O download em andamento, flutuando sobre o pé da conversa: o nome do arquivo, a barra (cheia até onde chegou, ou correndo
/// enquanto não se sabe o tamanho), "12,3 MB de 33,1 MB" e Cancelar.
struct TransferPopup: View {
    @ObservedObject var transfers: ChatTransfers

    var body: some View {
        if let transfer = transfers.running.last {
            TransferPopupRow(transfer: transfer) { transfers.cancel(transfer) }
        }
    }
}

private struct TransferPopupRow: View {
    @ObservedObject var transfer: ChatTransfer
    let onCancel: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                Image(systemName: "arrow.down.circle").foregroundStyle(Brand.accent)
                Text(L("transfer_downloading", transfer.fileName))
                    .font(.subheadline)
                    .lineLimit(1)
                    .truncationMode(.middle)
                Spacer(minLength: 8)
                Button(L("action_cancel"), action: onCancel)
                    .font(.subheadline.weight(.semibold))
                    .accessibilityIdentifier("transfer.cancel")
            }
            if let fraction = transfer.fraction {
                ProgressView(value: fraction)
                Text(L("viewer_download_progress", Self.bytes(transfer.received), Self.bytes(transfer.total)))
                    .font(.caption2)
                    .foregroundStyle(Brand.muted)
            } else {
                ProgressView()
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
        .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
        .padding(.horizontal, 12)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.updatesFrequently)
    }

    private static func bytes(_ count: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: count, countStyle: .file)
    }
}

/// O que uma imagem ou um embed toca para baixar mostra enquanto o arquivo chega: a fração (nil sem o total) e o cancelar. O
/// aviso de um download cancelado nunca volta, e um que chega depois de cancelado é ignorado.
@MainActor
final class InlineFetch: ObservableObject {
    @Published private(set) var fraction: Double?
    @Published private(set) var active = false
    private var fetch: MediaFetch?
    private var generation = 0

    /// Começa o download que [begin] abre (ele recebe por onde avisar o andamento e o fim). [done] recebe os bytes, ou nil se
    /// falhou.
    func start(
        _ begin: (_ onProgress: @escaping (KotlinLong, KotlinLong) -> Void, _ onDone: @escaping (Data?) -> Void) -> MediaFetch,
        done: @escaping (Data?) -> Void
    ) {
        cancel()
        generation += 1
        let mine = generation
        active = true
        fraction = nil
        fetch = begin(
            { [weak self] received, total in
                MainActor.assumeIsolated {
                    guard let self, self.generation == mine, total.int64Value > 0 else { return }
                    self.fraction = min(1, Double(received.int64Value) / Double(total.int64Value))
                }
            },
            { [weak self] data in
                MainActor.assumeIsolated {
                    guard let self, self.generation == mine else { return }
                    self.active = false
                    self.fetch = nil
                    done(data)
                }
            }
        )
    }

    func cancel() {
        generation += 1
        fetch?.cancel()
        fetch = nil
        active = false
        fraction = nil
    }
}

/// O anel de andamento de um download tocado, com o X que o cancela: sobre a imagem, legível em qualquer fundo. Sem o total o
/// anel gira (parado, com "Reduzir movimento").
struct ProgressRing: View {
    let fraction: Double?
    let onCancel: () -> Void
    @State private var turning = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button(action: onCancel) {
            ZStack {
                Circle().stroke(Color.white.opacity(0.3), lineWidth: 3)
                if let fraction {
                    Circle()
                        .trim(from: 0, to: max(0.04, fraction))
                        .stroke(Color.white, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                } else {
                    Circle()
                        .trim(from: 0, to: 0.28)
                        .stroke(Color.white, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(turning ? 270 : -90))
                }
                Image(systemName: "xmark")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.white)
            }
            .frame(width: 40, height: 40)
            .padding(6)
            .background(Color.black.opacity(0.55), in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L("action_cancel"))
        .accessibilityIdentifier("download.cancel")
        .onAppear {
            guard fraction == nil, !reduceMotion else { return }
            withAnimation(.linear(duration: 1).repeatForever(autoreverses: false)) { turning = true }
        }
    }
}
