import SwiftUI
import PencilKit
import PhotosUI

/// Signature pad (wireframe frame 6): draw with PencilKit, or use a
/// photo of a paper signature. Both are first-class input methods —
/// they stay buttons, not menu items. Saves through SignatureStore.
struct SignaturePadView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var canvas = PKCanvasView()
    @State private var photoItem: PhotosPickerItem?
    @State private var hasInk = false
    var onSaved: () -> Void = {}

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                Text("Sign inside the box")
                    .font(Hand.font(18))
                CanvasRepresentable(canvas: canvas, hasInk: $hasInk)
                    .frame(height: 240)
                    .penBox()
                    .padding(.horizontal, 16)
                HStack(spacing: 12) {
                    Button("Clear") {
                        canvas.drawing = PKDrawing()
                        hasInk = false
                    }
                    .buttonStyle(PenButtonStyle())
                    PhotosPicker(selection: $photoItem, matching: .images) {
                        Text("Use a photo")
                    }
                    .buttonStyle(PenButtonStyle())
                    .accessibilityIdentifier("signature-photo")
                }
                Spacer()
            }
            .padding(.top, 16)
            .navigationTitle("Signature")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { saveDrawing() }
                        .disabled(!hasInk)
                        .accessibilityIdentifier("signature-save")
                }
            }
            .onChange(of: photoItem) { item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let image = UIImage(data: data) {
                        SignatureStore.save(SignatureStore.trimmed(image))
                        onSaved()
                        dismiss()
                    }
                }
            }
        }
    }

    private func saveDrawing() {
        let bounds = canvas.bounds
        guard bounds.width > 0 else { return }
        let image = canvas.drawing.image(from: bounds, scale: 2)
        SignatureStore.save(SignatureStore.trimmed(image))
        onSaved()
        dismiss()
    }
}

private struct CanvasRepresentable: UIViewRepresentable {
    let canvas: PKCanvasView
    @Binding var hasInk: Bool

    func makeUIView(context: Context) -> PKCanvasView {
        canvas.drawingPolicy = .anyInput
        canvas.tool = PKInkingTool(.pen, color: .black, width: 3)
        canvas.backgroundColor = .white
        canvas.delegate = context.coordinator
        return canvas
    }

    func updateUIView(_ uiView: PKCanvasView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(hasInk: $hasInk) }

    final class Coordinator: NSObject, PKCanvasViewDelegate {
        @Binding var hasInk: Bool
        init(hasInk: Binding<Bool>) { _hasInk = hasInk }
        func canvasViewDrawingDidChange(_ canvasView: PKCanvasView) {
            hasInk = !canvasView.drawing.strokes.isEmpty
        }
    }
}
