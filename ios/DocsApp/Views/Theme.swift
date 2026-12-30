import SwiftUI

/// Hand-drawn visual style, mirroring the Android app (Den's order,
/// 2026-12-24): Patrick Hand type, pure white paper, zero color, no
/// shadows, pen-outline controls, black marker-fill for primary /
/// selected, monospaced filenames, forced light appearance.
enum Hand {
    static func font(_ size: CGFloat) -> Font {
        .custom("Patrick Hand", size: size)
    }
    static let ink = Color.black
    static let paper = Color.white
    static let faint = Color(white: 0.45)
}

/// Pen outline: 2pt black stroke on a slightly irregular radius,
/// white fill — the wireframe control form.
struct PenBox: ViewModifier {
    var fill: Color = .white
    var lineWidth: CGFloat = 2
    func body(content: Content) -> some View {
        content
            .background(
                RoundedRectangle(cornerRadius: 6)
                    .fill(fill)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 6)
                    .stroke(Color.black, lineWidth: lineWidth)
            )
    }
}

/// Offset second outline — the sketchy "drawn twice" card edge.
struct SketchCard: ViewModifier {
    func body(content: Content) -> some View {
        content
            .background(Color.white)
            .overlay(
                RoundedRectangle(cornerRadius: 6)
                    .stroke(Color.black, lineWidth: 1.6)
            )
            .background(
                RoundedRectangle(cornerRadius: 6)
                    .stroke(Color.black.opacity(0.35), lineWidth: 1)
                    .offset(x: 3, y: 3)
            )
    }
}

/// Black marker-fill primary button.
struct MarkerButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(Hand.font(19))
            .foregroundStyle(.white)
            .padding(.horizontal, 18)
            .padding(.vertical, 10)
            .background(
                RoundedRectangle(cornerRadius: 6)
                    .fill(Color.black.opacity(configuration.isPressed ? 0.75 : 1))
            )
    }
}

/// Pen-outline secondary button.
struct PenButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(Hand.font(17))
            .foregroundStyle(.black)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .modifier(PenBox(fill: configuration.isPressed ? Color(white: 0.92) : .white))
    }
}

extension View {
    func penBox(fill: Color = .white, lineWidth: CGFloat = 2) -> some View {
        modifier(PenBox(fill: fill, lineWidth: lineWidth))
    }
    func sketchCard() -> some View { modifier(SketchCard()) }
}
