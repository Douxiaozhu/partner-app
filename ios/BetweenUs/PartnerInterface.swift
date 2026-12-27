import SwiftUI

extension Color {
    /// Readable on both tinted cards and grouped system surfaces.
    static let partnerDetail = Color(uiColor: UIColor { traits in
        let dark = traits.userInterfaceStyle == .dark
        let high = traits.accessibilityContrast == .high
        return UIColor(white: dark ? (high ? 0.96 : 0.78) : (high ? 0.18 : 0.36), alpha: 1)
    })
}


extension EnvironmentValues {
    @Entry var partnerControlFill: Color = .accentColor
}

/// The system uses a white label on a prominent button even when the dark-mode accent is pale.
struct PartnerProminent: ViewModifier {
    @Environment(\.partnerControlFill) private var fill

    func body(content: Content) -> some View {
        content.buttonStyle(.glassProminent).tint(fill)
    }
}

/// Each child keeps its whole hit area, even when a translation needs a second row.
struct PartnerPair: Layout {
    let stack: Bool
    var minimumWidth: CGFloat = 136
    var spacing: CGFloat = 12
    var fitTitles = false

    private func sizes(width: CGFloat?, items: Subviews) -> [CGSize] {
        let ideal = fitTitles ? items.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0 : 0
        let limit = max(minimumWidth, ideal)
        let available = width.flatMap { $0.isFinite ? max(0, $0) : nil } ?? (limit * 2 + spacing)
        let horizontal = !stack && items.count == 2 && available >= limit * 2 + spacing
        let column = horizontal ? (available - spacing) / 2 : available
        var result = items.map { item in
            CGSize(width: column, height: item.sizeThatFits(.init(width: column, height: nil)).height)
        }
        if horizontal {
            let commonHeight = max(result[0].height, result[1].height)
            result[0].height = commonHeight
            result[1].height = commonHeight
        }
        return result
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = sizes(width: proposal.width, items: subviews)
        guard let first = rows.first else { return .zero }
        if rows.count == 2, !stack,
           proposal.width.map({ !$0.isFinite || first.width < $0 }) ?? true {
            return CGSize(width: first.width * 2 + spacing, height: first.height)
        }
        return CGSize(width: first.width, height: rows.reduce(0) { $0 + $1.height } + CGFloat(rows.count - 1) * spacing)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let rows = sizes(width: bounds.width, items: subviews)
        var point = bounds.origin
        for (item, size) in zip(subviews, rows) {
            item.place(at: point, anchor: .topLeading, proposal: .init(size))
            if size.width < bounds.width { point.x += size.width + spacing }
            else { point.y += size.height + spacing }
        }
    }
}

/// The same border and corner treatment works for both raised and inset surfaces.
struct PartnerSurface: ViewModifier {
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.accessibilityReduceTransparency) private var solid
    var radius: CGFloat = 22
    var tint: Color = .clear

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content.background {
            shape.fill(Color(uiColor: .secondarySystemGroupedBackground))
                .overlay {
                    if !solid {
                        shape.fill(LinearGradient(colors: [tint.opacity(0.13), tint.opacity(0.035)],
                                                  startPoint: .topLeading, endPoint: .bottomTrailing))
                    }
                }
                .overlay { shape.strokeBorder(.primary.opacity(contrast == .increased ? 0.32 : 0.045), lineWidth: 1) }
        }.contentShape(shape)
    }
}

struct PartnerBadge: View {
    let symbol: String
    let color: Color
    var side: CGFloat = 34
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: side * 0.49, weight: .semibold))
            .foregroundStyle(contrast == .increased ? Color.primary : color)
            .frame(width: side, height: side)
            .background(color.opacity(contrast == .increased ? 0.08 : 0.13),
                        in: RoundedRectangle(cornerRadius: side * 0.31, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Settings keep native NavigationLink behavior and the system disclosure indicator.
struct PartnerSettingsLabel: LabelStyle {
    let color: Color
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorSchemeContrast) private var contrast

    func makeBody(configuration: Configuration) -> some View {
        HStack(alignment: typeSize.isAccessibilitySize ? .top : .center, spacing: 13) {
            configuration.icon.font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white).frame(width: 31, height: 31)
                .background((contrast == .increased ? Color.black : color).gradient,
                            in: RoundedRectangle(cornerRadius: 8.5, style: .continuous))
                .accessibilityHidden(true)
            configuration.title
                .foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(.rect)
    }
}

/// A calendar leaf or a real thumbnail, never two visual markers for the same entry.
struct PartnerDatedRow: View {
    let date: Date
    let title: String
    let subtitle: String
    var photo: UUID?
    var tint: Color = .accentColor
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        HStack(alignment: typeSize.isAccessibilitySize ? .top : .center, spacing: 13) {
            Group {
                if let photo {
                    DiaryPhoto(id: photo, side: 50)
                } else {
                    VStack(spacing: 1) {
                        Text(date.formatted(.dateTime.month(.abbreviated).locale(AppCopy.current.locale)))
                            .font(.system(size: 11, weight: .bold, design: .rounded))
                            .foregroundStyle(tint).lineLimit(1).minimumScaleFactor(0.7)
                        Text(date.formatted(.dateTime.day().locale(AppCopy.current.locale)))
                            .font(.system(size: 19, weight: .bold, design: .rounded)).monospacedDigit()
                            .foregroundStyle(.primary)
                    }
                    .frame(width: 50, height: 50)
                    .background(tint.opacity(0.10))
                }
            }
            .clipShape(.rect(cornerRadius: 14))
            .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.body.weight(.semibold)).foregroundStyle(.primary)
                Text(subtitle).font(.subheadline).foregroundStyle(Color.partnerDetail)
            }
            .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

/// Decorative, local artwork. No dates or names are drawn into the background.
struct TogetherHearts: View {
    let color: Color

    var body: some View {
        ZStack {
            Circle().fill(color.opacity(0.10)).frame(width: 77, height: 77)
            Circle().stroke(color.opacity(0.18), lineWidth: 1).frame(width: 91, height: 91)
            Image(systemName: "heart.fill").font(.system(size: 36))
                .foregroundStyle(color.opacity(0.44)).rotationEffect(.degrees(-18)).offset(x: -16, y: -5)
            Image(systemName: "heart.fill").font(.system(size: 45))
                .foregroundStyle(color.gradient).rotationEffect(.degrees(14)).offset(x: 10, y: 8)
                .shadow(color: color.opacity(0.22), radius: 6, y: 5)
            Image(systemName: "sparkle").font(.system(size: 12))
                .foregroundStyle(color).offset(x: 26, y: -30)
            Image(systemName: "sparkle").font(.system(size: 9))
                .foregroundStyle(color.opacity(0.7)).offset(x: -35, y: 21)
        }
        .frame(width: 96, height: 92)
        .accessibilityHidden(true)
    }
}

struct PartnerChevron: View {
    var body: some View {
        Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(.tertiary).accessibilityHidden(true)
    }
}
