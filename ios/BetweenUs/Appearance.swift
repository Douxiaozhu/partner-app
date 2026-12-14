import SwiftUI
import UIKit

enum AppCopy {
    private static let lock=NSLock()
    nonisolated(unsafe) private static var active:SupportedLocale = .simplified
    static var current:SupportedLocale {
        get { lock.lock();defer {lock.unlock()};return active }
        set { lock.lock();defer {lock.unlock()};active=newValue }
    }

    private static let catalogs: [String: [String: String]] = {
        guard let url = Bundle.main.url(forResource: "Translations", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let map = try? JSONDecoder().decode([String: [String: String]].self, from: data) else { return [:] }
        return map
    }()

    static func text(_ key: String, in locale: SupportedLocale = current) -> String {
        catalogs[locale.rawValue]?[key] ?? key
    }
}

func L(_ key: String) -> String { AppCopy.text(key) }
func LF(_ key: String, _ values: String...) -> String {
    let template = L(key)
    // Substitute against the original template, not text inserted from private records.
    var result = ""
    var i = template.startIndex
    while i < template.endIndex {
        if template[i] == "{", let end = template[i...].firstIndex(of: "}"),
           let slot = Int(template[template.index(after: i)..<end]), values.indices.contains(slot) {
            result += values[slot]
            i = template.index(after: end)
        } else { result.append(template[i]); i = template.index(after: i) }
    }
    return result
}

private struct IconChoice: Identifiable {
    let id: String
    let name: String
    let systemName: String?
    func previewName(dark: Bool) -> String { "Preview" + id + (dark ? "Dark" : "") }

    static let all = [
        IconChoice(id: "Rose", name: "经典红心", systemName: nil),
        IconChoice(id: "Indigo", name: "雾靛蓝", systemName: "IconIndigo"),
        IconChoice(id: "Pearl", name: "珍珠白", systemName: "IconPearl"),
        IconChoice(id: "Mint", name: "薄荷青", systemName: "IconMint"),
        IconChoice(id: "Night", name: "午夜", systemName: "IconNight"),
        IconChoice(id: "Apricot", name: "杏桃", systemName: "IconApricot")
    ]
}

struct AppearanceSettings: View {
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var icon = IconChoice.all[0]
    @State private var theme = ThemePalette.all[0].id
    @State private var locale = SupportedLocale.simplified
    @State private var previewDark = false
    @State private var ready = false
    @State private var working = false
    @State private var warning: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 23) {
                Text(L("外观预览")).font(.title2.bold())
                preview.environment(\.colorScheme, previewDark ? .dark : .light)
                    .animation(reduced ? nil : .smooth(duration: 0.24), value: previewDark)
                    .animation(reduced ? nil : .smooth(duration: 0.24), value: locale)
                    .animation(reduced ? nil : .smooth(duration: 0.24), value: theme)
                Toggle(L("深色预览"), isOn: $previewDark)
                Picker(L("界面语言"), selection: $locale) {
                    ForEach(SupportedLocale.allCases) { value in Text(value.label).tag(value) }
                }.pickerStyle(.menu).tint(themeColor(theme))
                Text(L("主题颜色")).font(.title3.bold())
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 90))], spacing: 10) {
                    ForEach(ThemePalette.all) { choice in
                        Button {
                            withAnimation(reduced ? nil : .spring(duration: 0.33, bounce: 0.18)) { theme = choice.id }
                        } label: {
                            VStack(spacing: 7) {
                                Circle().fill(themeColor(choice.id)).frame(width: 36, height: 36)
                                    .scaleEffect(theme == choice.id ? 1.09 : 1)
                                    .overlay { if theme == choice.id { Image(systemName: "checkmark").bold().foregroundStyle(.white) } }
                                Text(L(choice.id)).font(.caption)
                            }.frame(maxWidth: .infinity)
                        }.buttonStyle(.plain).accessibilityAddTraits(theme == choice.id ? .isSelected : [])
                    }
                }
                Text(L("主屏幕图标")).font(.title3.bold())
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 92))], spacing: 16) {
                    ForEach(IconChoice.all) { choice in iconButton(choice) }
                }
                Text(L("预览示例不会写入手帐。轻点右上角「确定」保存更改。"))
                    .font(.footnote).foregroundStyle(.secondary)
            }.padding(18)
        }
        .navigationTitle(L("语言与颜色")).navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(L("确定"), action: apply)
                    .buttonStyle(.borderedProminent)
                    .tint(themeColor(theme))
                    .disabled(!ready || working)
            }
        }
        .alert(L("无法保存外观设置"), isPresented: Binding(get: { warning != nil }, set: { if !$0 { warning = nil } })) {
            Button(L("好"), role: .cancel) { warning = nil }
        } message: {
            Text(warning ?? "")
        }
        .sensoryFeedback(.selection, trigger: theme) { old, new in ready && old != new }
        .onAppear { load() }
    }

    private var preview: some View {
        HStack(spacing: 14) {
            Image(icon.previewName(dark: previewDark)).resizable().scaledToFit().frame(width: 63, height: 63).clipShape(.rect(cornerRadius: 15))
            VStack(alignment: .leading, spacing: 4) {
                Text(AppCopy.text("伴侣", in: locale)).font(.headline)
                Text(AppCopy.text("纪念日预览", in: locale)).font(.subheadline).foregroundStyle(.secondary)
                Text(AppCopy.text("仅供预览", in: locale)).font(.caption.weight(.semibold)).foregroundStyle(themeColor(theme))
            }
            Spacer(minLength: 0)
        }.padding()
            .frame(maxWidth: .infinity, alignment: .leading)
            .glassEffect(.regular.tint(themeColor(theme).opacity(0.22)), in: RoundedRectangle(cornerRadius: 23))
            .padding(.vertical, 4)
    }

    private func iconButton(_ choice: IconChoice) -> some View {
        Button {
            withAnimation(reduced ? nil : .smooth(duration: 0.24)) { icon = choice }
        } label: {
            VStack(spacing: 7) {
                Image(choice.previewName(dark: previewDark)).resizable().scaledToFit().frame(width: 56, height: 56)
                    .clipShape(.rect(cornerRadius: 13))
                    .overlay(alignment: .bottomTrailing) {
                        if icon.id == choice.id {
                            Image(systemName: "checkmark.circle.fill").foregroundStyle(themeColor(theme), Color.white)
                        }
                    }
                Text(L(choice.name)).font(.caption)
            }.frame(maxWidth: .infinity, minHeight: 88)
        }.buttonStyle(.glass).accessibilityAddTraits(icon.id == choice.id ? .isSelected : [])
    }

    private func load() {
        guard !ready else { return }
        theme = workspace.device.theme
        locale = workspace.device.language
        let active = UIApplication.shared.alternateIconName
        icon = IconChoice.all.first { $0.systemName == active } ?? IconChoice.all[0]
        ready = true
    }

    private func apply() {
        guard ready, !working else { return }
        warning = nil
        working = true
        let chosen = icon.systemName
        let nextTheme = theme
        let nextLocale = locale
        if chosen == UIApplication.shared.alternateIconName {
            finish(theme: nextTheme, language: nextLocale, note: nil)
        } else if !UIApplication.shared.supportsAlternateIcons {
            finish(theme: nextTheme, language: nextLocale, note: L("当前设备不支持切换主屏幕图标；主题和语言可照常应用。"))
        } else {
            UIApplication.shared.setAlternateIconName(chosen) { issue in
                Task { @MainActor in
                    finish(theme: nextTheme, language: nextLocale, note: issue?.localizedDescription)
                }
            }
        }
    }

    private func finish(theme: String, language: SupportedLocale, note: String?) {
        defer { working = false }
        workspace.device.applyAppearance(theme:theme,language:language)
        workspace.active.syncLocalAlerts()
        if let note {workspace.active.error=note}
        dismiss()
    }
}


// Only animate the first reveal. Content remains fully available with Reduce Motion.
private struct DiaryEntrance: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduced
    let visible: Bool
    let delay: Double
    func body(content: Content) -> some View {
        content.opacity(visible || reduced ? 1 : 0)
            .offset(y: visible || reduced ? 0 : 9)
            .allowsHitTesting(visible || reduced)
            .accessibilityHidden(!visible && !reduced)
            .animation(reduced ? nil : .smooth(duration: 0.36).delay(delay), value: visible)
    }
}
extension View {
    func diaryEntrance(_ visible: Bool, delay: Double) -> some View {
        modifier(DiaryEntrance(visible: visible, delay: delay))
    }
}

struct DiaryTileStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduced
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.contentShape(Rectangle())
            .scaleEffect(!reduced && configuration.isPressed ? 0.977 : 1)
            .opacity(configuration.isPressed ? 0.8 : 1)
            .animation(reduced ? nil : .smooth(duration: 0.18), value: configuration.isPressed)
    }
}
