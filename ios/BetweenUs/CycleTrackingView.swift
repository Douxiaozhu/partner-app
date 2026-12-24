import SwiftUI
import UIKit

private let coral = Color(red: 1, green: 0.40, blue: 0.34)
private let violet = Color(uiColor: UIColor { style in
    style.userInterfaceStyle == .dark
        ? UIColor(red: 0.78, green: 0.54, blue: 1, alpha: 1)
        : UIColor(red: 0.57, green: 0.18, blue: 0.92, alpha: 1)
})
private let flows = ["未记录", "有出血", "量少", "量中", "量多", "点滴出血"]
private let symptoms = ["腹部绞痛", "腰背痛", "头痛", "乳房胀痛", "腹胀", "疲劳", "食欲变化", "情绪变化", "恶心", "痤疮"]
private let tests = ["未记录", "阴性", "阳性", "结果不明确"]
private let influences = ["怀孕", "哺乳", "使用避孕措施"]
private let stages = ["未记录", "围绝经期", "绝经期"]
private let privacyText = "仅保存在本机，不与伴侣共享，不进入手帐备份。卸载后可能丢失。"

// Keep only the small set of language/format pairs, never the records being displayed.
@MainActor private var cycleDateFormats: [String: DateFormatter] = [:]

@MainActor private func dayText(_ day: Int, _ pattern: String = "MMMd") -> String {
    let locale = AppCopy.current.locale
    let key = locale.identifier + "/" + pattern
    if let existing = cycleDateFormats[key] { return existing.string(from: CycleDay.date(day)) }
    let formatter = DateFormatter()
    formatter.locale = locale
    formatter.calendar = CycleDay.calendar
    formatter.timeZone = CycleDay.calendar.timeZone
    formatter.setLocalizedDateFormatFromTemplate(pattern)
    cycleDateFormats[key] = formatter
    return formatter.string(from: CycleDay.date(day))
}

private func choiceSummary(_ keys: [String], _ flags: Int) -> String {
    let selected = keys.indices.filter { flags & (1 << $0) != 0 }
    guard let first = selected.first else { return "" }
    if selected.count == 1 { return L(keys[first]) }
    return LF("{0}，还有 {1} 个", L(keys[first]), String(selected.count - 1))
}

private struct CycleMark: View {
    let entry: CycleLog.Entry
    let forecast: Bool
    let size: CGFloat
    var body: some View {
        ZStack {
            if entry.period { Circle().fill(coral) }
            else if forecast {
                Canvas { context, size in
                    var stripes = Path()
                    for x in stride(from: -size.height, through: size.width, by: 5) {
                        stripes.move(to: CGPoint(x: x, y: size.height))
                        stripes.addLine(to: CGPoint(x: x + size.height, y: 0))
                    }
                    context.stroke(stripes, with: .color(coral), lineWidth: 2.4)
                }.background(coral.opacity(0.12)).clipShape(Circle())
            }
        }.frame(width: size, height: size)
    }
}

@MainActor private func dayLabel(_ day: Int, _ item: CycleLog.Entry, _ forecast: Bool) -> String {
    var labels = [dayText(day, "yMMMEd")]
    if item.flow > 0 { labels.append(L(flows[item.flow])) }
    if item.extra { labels.append(L("其他数据")) }
    if forecast && !item.period { labels.append(L("预计开始范围")) }
    return labels.joined(separator: ", ")
}

private struct CycleTimeline: View {
    @Binding var selected: Int
    let today: Int
    let log: CycleLog
    let estimate: CycleLog.Estimate
    let change: (Int) -> Void
    @GestureState private var drag: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduced
    private var weekdayLetters: [String] {
        var c = CycleDay.calendar
        c.locale = AppCopy.current.locale
        return c.veryShortStandaloneWeekdaySymbols
    }
    private func move(_ offset: Int) {
        withAnimation(reduced ? nil : .snappy(duration: 0.24)) {
            selected = min(today + 90, max(CycleDay.earliest, selected + offset))
        }
    }
    var body: some View {
        VStack(spacing: 0) {
            Button { move(today-selected) } label: {
                let sameYear = CycleDay.calendar.isDate(CycleDay.date(selected), equalTo: CycleDay.date(today), toGranularity: .year)
                Text(dayText(selected, sameYear ? "MMMd" : "yMMMd") + (today == selected ? " " + L("今天") : ""))
                    .font(.title3.weight(.semibold)).foregroundStyle(.primary)
                    .contentTransition(.numericText())
            }.buttonStyle(.plain).accessibilityHint(L("回到今天"))
            Divider().opacity(0.4).padding(.top, 6)
            Image(systemName: "arrowtriangle.down.fill").font(.system(size: 11)).accessibilityHidden(true)
            GeometryReader { proxy in
                let step = max(39, min(59, proxy.size.width / 8.1))
                let names = weekdayLetters
                HStack(spacing: 0) {
                    ForEach((selected-10)...(selected+10), id: \.self) { day in
                        let active = day == selected
                        let item = log.entry(day)
                        let forecast = estimate.contains(day)
                        Button {
                            if active && day <= today { change(day) } else { move(day-selected) }
                        } label: {
                            VStack(spacing: 7) {
                                Text(names[CycleDay.weekday(day)])
                                    .font(.system(size: 13, weight: active ? .semibold : .regular))
                                    .foregroundStyle(active ? Color(uiColor: .systemBackground) : .secondary)
                                    .frame(width: 21, height: 21)
                                    .background(Circle().fill(active ? Color.primary : .clear))
                                VStack(spacing: 6) {
                                    CycleMark(entry: item, forecast: forecast, size: active ? step * 0.83 : step * 0.68)
                                    Circle().fill(item.extra ? violet : .clear).frame(width: active ? 12 : 10, height: active ? 12 : 10)
                                }
                                .frame(width: active ? step : step * 0.88, height: active ? step * 1.53 : step * 1.37)
                                .background(Color(uiColor: .secondarySystemBackground), in: Capsule())
                            }.frame(width: step, height: 120, alignment: .top).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                            .accessibilityLabel(dayLabel(day, item, forecast))
                            .accessibilityAddTraits(active ? .isSelected : [])
                            .opacity(day < CycleDay.earliest || day > today + 90 ? 0 : 1)
                    }
                }
                .position(x: proxy.size.width / 2 + drag, y: 60)
                .simultaneousGesture(DragGesture(minimumDistance: 12)
                    .updating($drag) { value, offset, _ in
                        if abs(value.translation.width) > abs(value.translation.height) {
                            offset = min(5*step, max(-5*step, value.translation.width))
                        }
                    }.onEnded { value in
                        guard abs(value.translation.width) > abs(value.translation.height) else { return }
                        let delta = Int((-value.predictedEndTranslation.width / step).rounded())
                        move(min(7, max(-7, delta)))
                    })
            }.clipped().frame(height: 128)
        }
        .padding(.top, 24).padding(.bottom, 12)
    }
}

struct CycleTrackingView: View {
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.scenePhase) private var phase
    @State private var log = CycleLog()
    @State private var file: CycleFile?
    @State private var loaded = false
    @State private var owner: String?
    @State private var selected = CycleDay.local()
    @State private var today = CycleDay.local()
    @State private var editor: Editor?
    @State private var error = false
    @State private var historyExpanded = false
    private enum Editor: String, Identifiable {
        case period, symptoms, test, calendar, options, factors, stage
        var id: String { rawValue }
    }

    var body: some View {
        Group {
            if !loaded || owner != account.session?.username {
                ProgressView()
            } else if file == nil {
                ContentUnavailableView {
                    Label(L("经期追踪"), systemImage: "lock.fill")
                } description: { Text(L("无法读取本机记录。原数据未改动。")) }
                  actions: { Button(L("重试"), action: load) }
            } else {
                ScrollViewReader { reader in
                    content.onChange(of: selected) { _, _ in
                        reader.scrollTo("cycleTimeline", anchor: .top)
                    }
                }
            }
        }
        .privacySensitive()
        .navigationTitle(L("经期追踪"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { editor = .calendar } label: { Image(systemName: "calendar.badge.plus") }
                    .accessibilityLabel(L("添加经期")).disabled(file == nil)
            }
        }
        .onAppear(perform: load)
        .onChange(of: account.session?.username) { editor = nil; load() }
        .onChange(of: phase) { _, next in if next == .active { refreshDay() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in refreshDay() }
        .sheet(item: $editor) { mode in
            CycleEditor(initial: log, selected: selected, today: today, mode: mode, save: commit)
        }
        .alert(L("保存失败，请重新打开后再试。"), isPresented: $error) { Button(L("好"), role: .cancel) {} }
    }

    private var content: some View {
        let periods = log.history(through: today)
        let forecast = log.estimate(periods, today: today)
        let item = log.entry(selected)
        return ScrollView {
            VStack(spacing: 0) {
                CycleTimeline(selected: $selected, today: today, log: log, estimate: forecast) { day in
                    var next = log
                    next.toggle(day, today: today)
                    commit(next)
                }
                .id("cycleTimeline")
                Divider().opacity(0.4)
                VStack(alignment: .leading, spacing: 0) {
                    HStack {
                        Text(L("记录")).font(.title2.bold())
                        Spacer()
                        Button(L("选项")) { editor = .options }.tint(.blue)
                    }.padding(.horizontal, 18)
                    if selected > today {
                        Text(L("未来日期仅供查看。")).foregroundStyle(.secondary).padding()
                    } else {
                        caption("出血", color: coral)
                        row("经期", value: item.flow == 0 ? "" : L(flows[item.flow]), color: coral, mode: .period)
                            .background(coral.opacity(0.09), in: RoundedRectangle(cornerRadius: 23))
                        caption("其他数据", color: violet)
                        VStack(spacing: 0) {
                            row("症状", value: choiceSummary(symptoms, item.symptoms), color: violet, mode: .symptoms)
                            Divider().padding(.leading, 18)
                            row("妊娠测试结果", value: item.test == 0 ? "" : L(tests[item.test]), color: violet, mode: .test)
                        }.background(violet.opacity(0.09), in: RoundedRectangle(cornerRadius: 23))
                    }
                    row("月经周期因素", value: choiceSummary(influences, log.factors), color: .primary,
                        mode: .factors, subtitle: "添加怀孕、哺乳或避孕信息")
                        .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 22))
                        .padding(.top, 24)
                    row("绝经阶段", value: log.stage == 0 ? "" : L(stages[log.stage]), color: .primary,
                        mode: .stage, subtitle: "添加围绝经期或绝经期信息")
                        .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 22))
                        .padding(.top, 10)
                    Text(L("轻扫切换日期，轻点选中的圆圈标记或取消经期。")).font(.footnote)
                        .foregroundStyle(.secondary).padding(.horizontal, 12).padding(.top, 12)
                }.padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 22)
                overview(periods, forecast)
            }
        }
    }

    private func caption(_ title: String, color: Color) -> some View {
        HStack(spacing: 5) {
            Circle().fill(color).frame(width: 9, height: 9)
            Text(L(title)).font(.caption.weight(.semibold)).foregroundStyle(color)
        }.padding(.horizontal, 19).padding(.top, 15).padding(.bottom, 6)
    }
    private func row(_ title: String, value: String, color: Color, mode: Editor, subtitle: String? = nil) -> some View {
        Button { editor = mode } label: {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(L(title)).font(.body.weight(.medium))
                    if let subtitle { Text(L(subtitle)).font(.subheadline).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 4)
                if value.isEmpty { Image(systemName: "plus").font(.body.weight(.medium)).foregroundStyle(color) }
                else { Text(value).fontWeight(.medium).multilineTextAlignment(.trailing).foregroundStyle(color) }
            }.padding(.horizontal, 18).padding(.vertical, 13).frame(minHeight: 50)
                .contentShape(Rectangle())
        }.buttonStyle(.plain)
    }

    private func overview(_ history: [CycleLog.Period], _ estimate: CycleLog.Estimate) -> some View {
        VStack(alignment: .leading, spacing: 13) {
            Text(L("摘要")).font(.title2.bold())
            VStack(alignment: .leading, spacing: 10) {
                Label(L("下次月经"), systemImage: "drop.fill").font(.headline).foregroundStyle(coral)
                switch estimate {
                case .paused: Text(L("已暂停预测。请查看选项和周期因素。"))
                case .few: Text(L("记录至少三次经期的开始日后显示估算。"))
                case .uneven: Text(L("近期记录间隔差异较大，暂不预测。"))
                case .expired: Text(L("预计范围已过，请核对或补记经期。"))
                case let .range(first, last, median):
                    Text(dayText(first,"yMMMd") + " – " + dayText(last,"yMMMd")).font(.headline)
                    Text(LF("预计开始范围 · 周期间隔中位数 {0} 天",String(median))).font(.subheadline)
                    Button(L("查看预测日期")) { selected = max(today, first) }.tint(.blue)
                }
                Text(L("按最近最多六个周期间隔估算，仅供参考，不能用于避孕或诊断。"))
                    .font(.footnote).foregroundStyle(.secondary)
            }.frame(maxWidth: .infinity, alignment: .leading).padding().background(.background, in: RoundedRectangle(cornerRadius: 22))
            HStack {
                Text(L("经期历史")).font(.headline)
                Spacer()
                if history.count > 3 {
                    Button(L(historyExpanded ? "收起" : "显示全部")) { historyExpanded.toggle() }.tint(.blue)
                }
            }.padding(.top, 8)
            LazyVStack(spacing: 0) {
                if history.isEmpty {
                    Button(L("添加经期")) { editor = .calendar }.tint(.blue).padding()
                }
                ForEach(Array(history.reversed().prefix(historyExpanded ? history.count : 3)), id: \.start) { period in
                    Button { selected = period.start; editor = .calendar } label: {
                        HStack {
                            Circle().fill(coral).frame(width: 10, height: 10)
                            Text(dayText(period.start, "yMMMd"))
                            Spacer()
                            Text(LF("已记录 {0} 天", String(period.count))).foregroundStyle(.secondary)
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }.padding()
                    }.buttonStyle(.plain)
                }
            }.background(.background, in: RoundedRectangle(cornerRadius: 22))
            Text(L(privacyText)).font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 4)
        }.frame(maxWidth: .infinity, alignment: .leading).padding(20)
            .background(Color(uiColor: .systemGroupedBackground))
    }

    private func refreshDay() {
        let now = CycleDay.local()
        if now != today { editor = nil; today = now; selected = now }
    }
    private func load() {
        refreshDay()
        defer { loaded = true }
        owner = account.session?.username
        do {
            let root = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                    appropriateFor: nil, create: true)
            let path = try CycleFile(root: root, owner: owner)
            log = try path.load()
            file = path
        } catch { log = CycleLog(); file = nil }
    }
    private func commit(_ next: CycleLog) {
        editor = nil
        guard let file, owner == account.session?.username, today == CycleDay.local() else { load(); return }
        do { try file.replace(next, previous: log); log = next }
        catch { self.error = true; load() }
    }
}

extension CycleTrackingView {
    private struct CycleEditor: View {
        @Environment(\.dismiss) private var dismiss
        @State private var draft: CycleLog
        @State private var month: Int
        @State private var confirm = false
        let selected: Int
        let today: Int
        let mode: Editor
        let save: (CycleLog) -> Void

        init(initial: CycleLog, selected: Int, today: Int, mode: Editor, save: @escaping (CycleLog) -> Void) {
            _draft = State(initialValue: initial)
            _month = State(initialValue: CycleDay.first(selected))
            self.selected = selected
            self.today = today
            self.mode = mode
            self.save = save
        }
        private var title: String {
            switch mode {
            case .period: L("经期")
            case .symptoms: L("症状")
            case .test: L("妊娠测试结果")
            case .calendar: L("添加经期")
            case .options: L("选项")
            case .factors: L("月经周期因素")
            case .stage: L("绝经阶段")
            }
        }
        var body: some View {
            NavigationStack {
                Form {
                    switch mode {
                    case .calendar: calendar
                    case .options:
                        Section {
                            Toggle(L("月经预测"), isOn: $draft.predict)
                        } footer: { Text(L("记录周期因素或绝经阶段时会暂停预测。清除这些因素后可恢复。")) }
                        Section {
                            Button(L("清空经期追踪数据"), role: .destructive) { confirm = true }
                        } footer: { Text(L(privacyText)) }
                    case .stage, .factors:
                        Section {
                            if mode == .stage { choices(stages, value: $draft.stage) }
                            else { choices(influences, value: $draft.factors, multiple: true) }
                        } footer: { Text(L("记录周期因素或绝经阶段时会暂停预测。清除这些因素后可恢复。")) }
                    default:
                        Section(dayText(selected, "yMMMEd")) {
                            if mode == .period { choices(flows, value: field(\.flow)) }
                            if mode == .symptoms { choices(symptoms, value: field(\.symptoms), multiple: true) }
                            if mode == .test { choices(tests, value: field(\.test)) }
                        }
                        if draft.entry(selected) != CycleLog.Entry() {
                            Button(L("删除当天所有记录"), role: .destructive) { confirm = true }
                        }
                    }
                }
                .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) { Button(L("完成")) { save(draft) } }
                }
                .confirmationDialog(L("此操作无法撤销。"), isPresented: $confirm, titleVisibility: .visible) {
                    Button(L(mode == .options ? "清空经期追踪数据" : "删除当天所有记录"), role: .destructive) {
                        if mode == .options { save(CycleLog()) }
                        else { draft.set(.init(), on: selected, today: today); save(draft) }
                    }
                }
            }.privacySensitive()
        }
        private func field(_ path: WritableKeyPath<CycleLog.Entry, Int>) -> Binding<Int> {
            Binding(get: { draft.entry(selected)[keyPath: path] }, set: { value in
                var item = draft.entry(selected)
                item[keyPath: path] = value
                draft.set(item, on: selected, today: today)
            })
        }
        private func choices(_ keys: [String], value: Binding<Int>, multiple: Bool = false) -> some View {
            ForEach(keys.indices, id: \.self) { i in
                let active = multiple ? value.wrappedValue & (1 << i) != 0 : value.wrappedValue == i
                Button {
                    if multiple { value.wrappedValue ^= (1 << i) }
                    else { value.wrappedValue = i }
                } label: {
                    HStack {
                        Text(L(keys[i])).foregroundStyle(.primary)
                        Spacer()
                        if active { Image(systemName: "checkmark").foregroundStyle(.blue) }
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        private var calendar: some View {
            let start = CycleDay.weekday(month)
            let count = CycleDay.shift(month, 1) - month
            let estimate = draft.estimate(draft.history(through: today), today: today)
            var c = CycleDay.calendar
            c.locale = AppCopy.current.locale
            let names = c.veryShortStandaloneWeekdaySymbols
            return Section {
                HStack {
                    Button { month = CycleDay.shift(month, -1) } label: { Image(systemName: "chevron.left") }
                        .disabled(month <= CycleDay.earliest).accessibilityLabel(L("上个月"))
                    Spacer()
                    Text(dayText(month,"yMMMM")).font(.headline)
                    Spacer()
                    Button { month = CycleDay.shift(month, 1) } label: { Image(systemName: "chevron.right") }
                        .disabled(month >= CycleDay.first(today+90)).accessibilityLabel(L("下个月"))
                }.buttonStyle(.borderless)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(),spacing: 2),count: 7), spacing: 5) {
                    ForEach(0..<7, id:\.self) { i in Text(names[i]).font(.caption).foregroundStyle(.secondary) }
                    ForEach(0..<start, id:\.self) { _ in Color.clear.frame(height: 40) }
                    ForEach(month..<(month+count), id:\.self) { day in
                        let item = draft.entry(day)
                        Button { draft.toggle(day,today: today) } label: {
                            ZStack {
                                CycleMark(entry: item, forecast: estimate.contains(day), size: 32)
                                if day == today {
                                    Circle().strokeBorder(Color.primary, lineWidth: 1.4).frame(width: 34, height: 34)
                                }
                                Text(String(day-month+1)).font(.callout.weight(.medium))
                                    .foregroundStyle(item.period ? Color.white : day > today && !estimate.contains(day) ? Color.secondary : Color.primary)
                                if item.extra { Circle().fill(violet).frame(width: 5,height: 5).offset(y: 18) }
                            }.frame(maxWidth: .infinity, minHeight: 42).contentShape(Rectangle())
                        }.buttonStyle(.plain).disabled(day > today)
                            .accessibilityLabel(dayLabel(day, item, estimate.contains(day)))
                            .accessibilityAddTraits(item.period ? .isSelected : [])
                    }
                }
                Button(L("回到今天")) { month = CycleDay.first(today) }.tint(.blue)
            } footer: { Text(L("轻点可多选。实心为已记录，条纹为预计开始范围，紫点为其他记录。")) }
        }
    }
}
