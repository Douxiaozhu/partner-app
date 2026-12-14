import CoreFoundation
import SwiftUI
import UniformTypeIdentifiers
import UIKit

struct LoveCardView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    @State private var preview:UIImage?
    @State private var rendering=false
    @State private var document: LoveCardPNG?
    @State private var exporting = false
    @State private var result: String?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { context in
            let copy = LoveCardCopy(LoveCardStats(snapshot: store.snapshot, asOf: context.date))
            let accent = ThemePalette.find(workspace.device.theme).hex
            ScrollView {
                VStack(spacing: 18) {
                    Group {
                        if let preview {Image(uiImage:preview).resizable().scaledToFit()}
                        else {ProgressView().frame(minHeight:210)}
                    }
                    .accessibilityLabel(Text(verbatim:copy.accessibleSummary))
                    .task(id:copy.accessibleSummary + String(accent)) {
                        let next=await Task.detached(priority:.userInitiated) {LoveCardArtwork.preview(copy,accent:accent)}.value
                        if !Task.isCancelled {preview=next}
                    }
                    Button {
                        render(LoveCardStats(snapshot: store.snapshot, asOf: .now))
                    } label: {
                        Label(L("导出 PNG 图片"), systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity, minHeight: 40)
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(exporting || rendering)
                    Text(L("图片只含统计数字和生成日期，不含昵称、照片、地点名称或手帐内容。保存到「在我的 iPhone 上」可留在本机。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxWidth: 440)
                .padding(18)
                .frame(maxWidth: .infinity)
            }
        }
        .navigationTitle(L("恋爱统计卡"))
        .navigationBarTitleDisplayMode(.inline)
        .fileExporter(isPresented: $exporting, document: document, contentType: .png,
                      defaultFilename: L("伴侣-恋爱统计卡")) { outcome in
            document = nil
            switch outcome {
            case .success: result = L("恋爱统计卡已存到你选择的位置。")
            case .failure(let error):
                if (error as NSError).code != NSUserCancelledError {
                    result = error.localizedDescription
                }
            }
        }
        .alert(L("导出恋爱统计卡"), isPresented: Binding(get: { result != nil }, set: { if !$0 { result = nil } })) {
            Button(L("好"), role: .cancel) { result = nil }
        } message: { Text(result ?? "") }
    }

    @MainActor
    private func render(_ data: LoveCardStats) {
        guard !rendering,!exporting else {return}
        rendering=true
        let accent=ThemePalette.find(workspace.device.theme).hex
        let copy=LoveCardCopy(data)
        Task { @MainActor in
            defer {rendering=false}
            let bytes=await Task.detached(priority:.userInitiated){LoveCardArtwork.png(copy,accent:accent)}.value
            if !Task.isCancelled {document=LoveCardPNG(data:bytes);exporting=true}
        }
    }
}

private struct LoveCardCopy:Sendable {
    let brand: String
    let header: String
    let value: String
    let stamp: String
    let metrics: [(label: String, value: String)]

    init(_ data: LoveCardStats) {
        let locale = AppCopy.current.locale
        func number(_ value: Int) -> String { value.formatted(.number.locale(locale)) }
        brand = L("伴侣")
        header = L("我们在一起")
        value = data.daysTogether.map { LF("{0} 天", number($0)) } ?? L("还没设置开始日期")
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = DiaryCalendar.calendar
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        stamp = LF("截至 {0}", formatter.string(from: data.asOf))
        metrics = [(L("约会次数"), number(data.dateCount)),
                   (L("去过的地点"), number(data.visitedCount)),
                   (L("达成的愿望"), number(data.goalsCount))]
    }

    var accessibleSummary: String {
        ([brand, "\(header) \(value)"] + metrics.map { "\($0.label) \($0.value)" } + [stamp])
            .joined(separator: " · ")
    }
}

/// Uses the same coordinates, accent blend, ornaments and metric order as Android 2.0.
private enum LoveCardArtwork {
    private static let bounds = CGRect(x: 0, y: 0, width: CGFloat(LoveCardDesign.width), height: CGFloat(LoveCardDesign.height))

    static func preview(_ copy: LoveCardCopy, accent: UInt32) -> UIImage {
        renderer(opaque: false).image { draw($0.cgContext, copy: copy, accent: accent, rounded: true) }
    }

    static func png(_ copy: LoveCardCopy, accent: UInt32) -> Data {
        renderer(opaque: true).pngData { draw($0.cgContext, copy: copy, accent: accent, rounded: false) }
    }

    private static func renderer(opaque: Bool) -> UIGraphicsImageRenderer {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = opaque
        format.preferredRange = .standard
        return UIGraphicsImageRenderer(size: bounds.size, format: format)
    }

    private static func rgb(_ hex: UInt32) -> UIColor {
        UIColor(red: CGFloat((hex >> 16) & 255) / 255,
                green: CGFloat((hex >> 8) & 255) / 255,
                blue: CGFloat(hex & 255) / 255, alpha: 1)
    }

    private static func draw(_ ctx: CGContext, copy: LoveCardCopy, accent: UInt32, rounded: Bool) {
        ctx.saveGState()
        defer { ctx.restoreGState() }
        if rounded {
            ctx.addPath(UIBezierPath(roundedRect: bounds, cornerRadius: 72).cgPath)
            ctx.clip()
        }
        let start = rgb(LoveCardDesign.tint(accent, whitePercent: 94)).cgColor
        let end = rgb(LoveCardDesign.tint(accent, whitePercent: 72)).cgColor
        if let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB),
                                     colors: [start, end] as CFArray, locations: [0, 1]) {
            ctx.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: bounds.maxX, y: bounds.maxY), options: [])
        } else {
            ctx.setFillColor(start)
            ctx.fill(bounds)
        }
        ctx.setStrokeColor(UIColor.white.withAlphaComponent(170.0 / 255).cgColor)
        ctx.setLineWidth(3)
        for radius: CGFloat in [315, 285] {
            ctx.strokeEllipse(in: CGRect(x: 1030 - radius, y: 125 - radius, width: 2 * radius, height: 2 * radius))
        }

        line(copy.brand, x: 76, baseline: 109, size: 43, width: 540, bold: true)
        let heart = CGMutablePath()
        heart.move(to: CGPoint(x: 1047, y: 128))
        heart.addCurve(to: CGPoint(x: 983, y: 64), control1: CGPoint(x: 1009, y: 102), control2: CGPoint(x: 983, y: 88))
        heart.addCurve(to: CGPoint(x: 1047, y: 55), control1: CGPoint(x: 983, y: 37), control2: CGPoint(x: 1017, y: 26))
        heart.addCurve(to: CGPoint(x: 1111, y: 64), control1: CGPoint(x: 1077, y: 26), control2: CGPoint(x: 1111, y: 37))
        heart.addCurve(to: CGPoint(x: 1047, y: 128), control1: CGPoint(x: 1111, y: 88), control2: CGPoint(x: 1085, y: 102))
        heart.closeSubpath()
        ctx.setFillColor(rgb(accent).cgColor)
        ctx.addPath(heart)
        ctx.fillPath()

        line(copy.header, x: 76, baseline: 258, size: 51, width: 1048, bold: false)
        line(copy.value, x: 76, baseline: 399, size: 108, width: 1048, bold: true)

        ctx.setFillColor(UIColor.white.withAlphaComponent(159.0 / 255).cgColor)
        ctx.addPath(UIBezierPath(roundedRect: CGRect(x: 76, y: 488, width: 1048, height: 277), cornerRadius: 46).cgPath)
        ctx.fillPath()
        for (index, metric) in copy.metrics.enumerated() {
            let x = CGFloat(120 + index * 345)
            if index > 0 {
                ctx.setStrokeColor(UIColor.black.withAlphaComponent(35.0 / 255).cgColor)
                ctx.setLineWidth(2)
                ctx.move(to: CGPoint(x: x - 35, y: 555))
                ctx.addLine(to: CGPoint(x: x - 35, y: 700))
                ctx.strokePath()
            }
            line(metric.value, x: x, baseline: 612, size: 64, width: 240, bold: true)
            line(metric.label, x: x, baseline: 684, size: 39, width: 260, bold: false)
        }
        line(copy.stamp, x: 76, baseline: 863, size: 35, width: 1048, bold: false)
    }

    private static func line(_ text: String, x: CGFloat, baseline: CGFloat, size: CGFloat, width: CGFloat, bold: Bool) {
        let weight: UIFont.Weight = bold ? .bold : .regular
        let value = text as NSString
        var font = UIFont.systemFont(ofSize: size, weight: weight)
        let measured = value.size(withAttributes: [.font: font]).width
        if measured > width {
            font = UIFont.systemFont(ofSize: size * width / measured, weight: weight)
        }
        value.draw(at: CGPoint(x: x, y: baseline - font.ascender),
                   withAttributes: [.font: font, .foregroundColor: rgb(0x17131B)])
    }
}

private struct LoveCardPNG: FileDocument {
    static var readableContentTypes: [UTType] { [.png] }
    let data: Data
    init(data: Data) { self.data = data }
    init(configuration: ReadConfiguration) throws {
        guard let contents = configuration.file.regularFileContents else {
            throw DiaryError.invalid(L("无法读取 PNG 图片。"))
        }
        data = contents
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

