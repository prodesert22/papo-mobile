import Shared
import SwiftUI

/// A tela de recorte da foto de perfil e do banner, sobre o `CropGeometry` do Android: arrastar move, a pinça e o controle
/// ampliam (até 8×), girar dá um quarto de volta no sentido horário, e a moldura tem a proporção do servidor. O recorte é
/// feito depois, pelo `EditProfileViewModel`, a partir do `CropRequest`.
struct ImageCropperView: View {
    let pending: PendingCrop
    let onConfirm: (CropRequest) -> Void
    let onCancel: () -> Void

    @State private var image: UIImage?
    @State private var state = CropState(quarterTurns: 0, zoom: 1, centerX: 0.5, centerY: 0.5)
    @State private var lastDrag: CGSize = .zero
    @State private var lastMagnification: CGFloat = 1

    var body: some View {
        NavigationStack {
            GeometryReader { area in
                let frame = CropGeometryKt.cropFrameSize(
                    areaWidth: Float(area.size.width),
                    areaHeight: Float(area.size.height),
                    aspectWidth: pending.kind.aspectWidth,
                    aspectHeight: pending.kind.aspectHeight,
                    margin: 24
                )
                if let frame, let image {
                    let geometry = CropGeometry(
                        imageWidth: pending.width,
                        imageHeight: pending.height,
                        frameWidth: frame.width,
                        frameHeight: frame.height
                    )
                    cropArea(image: image, geometry: geometry, frame: frame, area: area.size)
                } else {
                    ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .background(Color.black.ignoresSafeArea())
            .navigationTitle(L("crop_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("crop_cancel"), action: onCancel) }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("crop_confirm")) {
                        let geometry = CropGeometry(
                            imageWidth: pending.width,
                            imageHeight: pending.height,
                            frameWidth: Float(lastFrame.width),
                            frameHeight: Float(lastFrame.height)
                        )
                        onConfirm(geometry.request(state: state))
                    }
                    .disabled(image == nil || lastFrame.width <= 0)
                    .accessibilityIdentifier("crop.confirm")
                }
            }
        }
        .task {
            guard image == nil, let decoded = UIImage(data: Bytes.shared.toData(bytes: pending.bytes)) else { return }
            // A medida do recorte é a da imagem em pé: uma foto com orientação no EXIF é redesenhada em pé antes.
            if decoded.imageOrientation == .up {
                image = decoded
            } else {
                let format = UIGraphicsImageRendererFormat()
                format.scale = 1
                image = UIGraphicsImageRenderer(size: decoded.size, format: format).image { _ in decoded.draw(at: .zero) }
            }
        }
    }

    /// O tamanho da moldura do último desenho (o pedido de recorte usa a mesma conta da tela).
    @State private var lastFrame = CGSize.zero

    private func cropArea(image: UIImage, geometry: CropGeometry, frame: FrameSize, area: CGSize) -> some View {
        let scale = CGFloat(geometry.scale(state: state))
        let width = CGFloat(geometry.rotatedWidth(quarterTurns: state.quarterTurns)) * scale
        let height = CGFloat(geometry.rotatedHeight(quarterTurns: state.quarterTurns)) * scale
        let offset = CGSize(width: (0.5 - CGFloat(state.centerX)) * width, height: (0.5 - CGFloat(state.centerY)) * height)
        let frameSize = CGSize(width: CGFloat(frame.width), height: CGFloat(frame.height))
        return VStack(spacing: 12) {
            ZStack {
                Image(uiImage: rotated(image, turns: Int(state.quarterTurns)))
                    .resizable()
                    .frame(width: width, height: height)
                    .offset(offset)
                // Fora da moldura fica escurecido; a moldura é o que vai para o servidor.
                Rectangle()
                    .fill(Color.black.opacity(0.55))
                    .mask {
                        Rectangle()
                            .overlay { Rectangle().frame(width: frameSize.width, height: frameSize.height).blendMode(.destinationOut) }
                            .compositingGroup()
                    }
                    .allowsHitTesting(false)
                Rectangle()
                    .stroke(Color.white, lineWidth: 1.5)
                    .frame(width: frameSize.width, height: frameSize.height)
                    .allowsHitTesting(false)
            }
            .frame(width: area.width, height: max(0, area.height - 110))
            .clipped()
            .contentShape(Rectangle())
            .gesture(drag(geometry).simultaneously(with: pinch(geometry)))
            .accessibilityLabel(L("crop_area"))
            .onAppear { lastFrame = frameSize }
            .onChange(of: frameSize) { _, size in lastFrame = size }

            HStack(spacing: 12) {
                Text(L("crop_zoom")).foregroundStyle(.white)
                Slider(value: Binding(
                    get: { Double(CropGeometryKt.zoomToSlider(zoom: state.zoom)) },
                    set: { state = geometry.withZoom(state: state, zoom: CropGeometryKt.sliderToZoom(slider: Float($0))) }
                ))
                .accessibilityLabel(L("crop_zoom"))
                .accessibilityValue("\(state.percent)%")
                Text("\(state.percent)%").font(.caption.monospacedDigit()).foregroundStyle(.white).frame(width: 48)
            }
            .padding(.horizontal)
            HStack(spacing: 24) {
                Button { state = geometry.rotate(state: state) } label: { Label(L("crop_rotate"), systemImage: "rotate.right") }
                Button { state = geometry.reset(state: state) } label: { Label(L("crop_reset"), systemImage: "arrow.counterclockwise") }
            }
            .foregroundStyle(.white)
        }
    }

    private func drag(_ geometry: CropGeometry) -> some Gesture {
        DragGesture()
            .onChanged { value in
                let dx = value.translation.width - lastDrag.width
                let dy = value.translation.height - lastDrag.height
                lastDrag = value.translation
                state = geometry.transform(state: state, panX: Float(dx), panY: Float(dy), zoomFactor: 1, focusX: 0, focusY: 0)
            }
            .onEnded { _ in lastDrag = .zero }
    }

    private func pinch(_ geometry: CropGeometry) -> some Gesture {
        MagnificationGesture()
            .onChanged { value in
                let factor = value / lastMagnification
                lastMagnification = value
                state = geometry.transform(state: state, panX: 0, panY: 0, zoomFactor: Float(factor), focusX: 0, focusY: 0)
            }
            .onEnded { _ in lastMagnification = 1 }
    }

    /// A imagem com [turns] quartos de volta no sentido horário, só na orientação (sem redesenhar).
    private func rotated(_ image: UIImage, turns: Int) -> UIImage {
        guard let cg = image.cgImage else { return image }
        let orientation: UIImage.Orientation
        switch turns % 4 {
        case 1: orientation = .right
        case 2: orientation = .down
        case 3: orientation = .left
        default: orientation = .up
        }
        return UIImage(cgImage: cg, scale: 1, orientation: orientation)
    }
}
