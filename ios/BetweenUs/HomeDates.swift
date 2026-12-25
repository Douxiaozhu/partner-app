import SwiftUI
import Charts
import UIKit

struct HomeView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage(HomeSummaryCard.storageKey) private var storedSummary = HomeSummaryCard.defaultSelection
    @State private var add = false
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var planning = false
    @State private var editProfile = false
    @State private var gift: Expense?
    private var diary: Snapshot { store.snapshot }
    private func nextAnniversary(now: Date) -> (String, Date)? {
        var dates = diary.special.compactMap { item in
            DiaryCalendar.next(item.date, yearly: item.yearly, from: now).map { (item.title, $0) }
        }
        if let start = diary.profile.relationshipStart(),
           let anniversary = DiaryCalendar.nextRelationshipAnniversary(start, from: now) {
            dates.append((L("恋爱纪念日"), anniversary))
        }
        return dates.min { ($0.1, $0.0) < ($1.1, $1.0) }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                summary
                if !diary.dates.isEmpty || !diary.plans.isEmpty || !diary.special.isEmpty || diary.profile.relationshipStart() != nil {
                    section("近期重点") { highlights }
                }
                NavigationLink {
                    if AIChat.Pilot.bundled != nil { GeminiChat(allowRecords:true).toolbarVisibility(.hidden, for:.tabBar) }
                    else { PartnerAIView() }
                } label: {
                    highlight(AIChat.Pilot.bundled == nil ? L("AI 灵感") : L("AI 聊天"), detail: AIChat.Pilot.bundled == nil ? L("安排约会、寻找美食，或写一句纪念日祝福") : L("Gemini 在线聊天"),
                              footnote: AIChat.Pilot.bundled == nil && PartnerAI.origin.isEmpty ? L("本机模拟 · 离线可用") : "",
                              icon: "sparkles", color: .indigo, linked: true)
                }.buttonStyle(DiaryTileStyle())
                    .accessibilityIdentifier("partner.home.ai")
                NavigationLink { CycleTrackingView() } label: {
                    highlight(L("经期追踪"), detail: L("记录经期和症状，查看周期变化"),
                              footnote: L("可与伴侣共享"), icon: "drop.fill", color: .pink, linked: true)
                }.buttonStyle(DiaryTileStyle())
                    .accessibilityIdentifier("partner.home.cycle")
                section("定位") {
                    NavigationLink { ContactFeatureView(mode: .meetup) } label: {
                        highlight(L("约会碰面"), detail: L("与另一半限时共享位置"),
                                  footnote: L("默认不共享"), icon: "location.fill", color: .blue, linked: true)
                    }.buttonStyle(DiaryTileStyle())
                        .accessibilityIdentifier("partner.home.meet")
                }
                let recentPhotos = Array(diary.recentDatePhotos.prefix(12))
                if !recentPhotos.isEmpty {
                    section("最近约会照片") { PhotoStrip(ids: recentPhotos) }
                }
                section("快捷入口") { quickActions }
            }
            .frame(maxWidth: 680)
            .padding(.horizontal, 18).padding(.top, 7).padding(.bottom, 26)
            .frame(maxWidth: .infinity)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle(L("首页"))
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink { HomeSummarySettings() } label: {
                    Label(L("编辑首页摘要"), systemImage: "slider.horizontal.3")
                }.accessibilityIdentifier("partner.home.customize")
            }
        }
        .sheet(isPresented: $editProfile) { ProfileEditor() }
        .sheet(isPresented: $add) { DateEditor() }
        .sheet(isPresented: $planning) { PlanEditor() }
        .sheet(item: $gift) { ExpenseEditor(initial: $0) }
    }

    private var primaryActions: some View {
        ViewThatFits(in: .horizontal) {
            if typeSize < .xxLarge {
                HStack(spacing: 10) {
                    dateButton.fixedSize(horizontal: true, vertical: false).frame(maxWidth: .infinity)
                    planButton.fixedSize(horizontal: true, vertical: false).frame(maxWidth: .infinity)
                }
            }
            VStack(spacing: 10) {
                dateButton
                planButton
            }
        }
        .controlSize(.large).buttonBorderShape(.capsule)
    }

    private var dateButton: some View {
        Button { add = true } label: {
            Label(L("记录约会"), systemImage: "plus")
                .font(.headline).frame(maxWidth: .infinity, minHeight: 30)
        }.buttonStyle(.glassProminent).accessibilityIdentifier("partner.home.date")
    }

    private var planButton: some View {
        Button { planning = true } label: {
            Label(L("安排约会"), systemImage: "calendar.badge.plus")
                .font(.headline).frame(maxWidth: .infinity, minHeight: 30)
        }.buttonStyle(.glass).accessibilityIdentifier("partner.home.plan")
    }

    private func section<Content: View>(_ heading: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L(heading)).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                .padding(.leading, 2).padding(.bottom, 1)
            content()
        }
    }

    @ViewBuilder private var highlights: some View {
        if let recent = diary.dates.min(by: DateEntry.newestFirst) {
            NavigationLink { DateDetail(id: recent.id) } label: {
                highlight(L("最近约会"), detail: recent.title,
                          footnote: recent.when.diaryStamp, icon: "calendar.heart", color: .pink, linked: true)
            }.buttonStyle(DiaryTileStyle())
        }
        TimelineView(.everyMinute) { timeline in
            let anniversary = nextAnniversary(now: timeline.date)
            let upcoming = diary.plans.lazy.filter { $0.state.active && $0.when >= timeline.date }
            if let plan = upcoming.min(by: { $0.when < $1.when }) {
                let countdown = planCountdownText(from: timeline.date, to: plan.when)
                NavigationLink { PlanDetail(id: plan.id) } label: {
                    highlight(L("下一次约会"), detail: plan.title, footnote: countdown + " · " + plan.when.diaryStamp,
                              icon: "hourglass", color: .blue, linked: true)
                }.buttonStyle(DiaryTileStyle())
            } else if diary.dates.isEmpty && anniversary == nil {
                Button { planning = true } label: {
                    highlight(L("下一次约会"), detail: L("安排约会"), footnote: "", icon: "calendar.badge.plus", color: .blue, linked: true)
                }.buttonStyle(DiaryTileStyle())
            }
            if let anniversary {
                let days = DiaryCalendar.days(from: timeline.date, to: anniversary.1)
                let countdown = days == 0 ? L("今天") : LF("还有 {0} 天", days.formatted(.number.locale(AppCopy.current.locale)))
                NavigationLink { SpecialDaysView() } label: {
                    highlight(L("下一个纪念日"), detail: anniversary.0,
                              footnote: countdown + " · " + anniversary.1.diaryDay,
                              icon: "gift", color: .purple, linked: true)
                }.buttonStyle(DiaryTileStyle())
            }
        }
    }

    private func highlight(_ title: String, detail: String, footnote: String,
                           icon: String, color: Color, linked: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                cardLabel(title, icon: icon, color: color)
                if linked {
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary).accessibilityHidden(true)
                }
            }
            Text(detail).font(.headline).foregroundStyle(.primary)
            if !footnote.isEmpty { Text(footnote).font(.subheadline).foregroundStyle(.secondary) }
        }
        .modifier(HealthSummarySurface())
        .accessibilityElement(children: .combine)
    }

    private var quickActions: some View {
        VStack(alignment: .leading, spacing: 0) {
            NavigationLink {
                TodoHub()
            } label: {
                actionRow(L("待办提醒"), subtitle: LF("{0} 项待完成", diary.todos.filter { !$0.done }.count.formatted()), icon: "checklist")
            }.buttonStyle(DiaryTileStyle())
            Divider().padding(.vertical, 3)
            Button {
                gift = Expense(kind: .gift, currency: workspace.original.snapshot.profile.reportingCurrency, category: "礼物")
            } label: {
                actionRow(L("记一笔礼物"), icon: "gift")
            }.buttonStyle(DiaryTileStyle())
            Divider().padding(.vertical, 3)
            NavigationLink {
                LoveCardView()
            } label: {
                actionRow(L("恋爱统计卡"), subtitle: L("把今天的数字留成一张卡片"), icon: "rectangle.stack.badge.plus")
            }.buttonStyle(DiaryTileStyle())
        }.modifier(HealthSummarySurface())
    }

    private func actionRow(_ title: String, subtitle: String = "", icon: String) -> some View {
        HStack {
            EntryLink(title: title, subtitle: subtitle, icon: icon)
            Spacer(minLength: 8)
            Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary).accessibilityHidden(true)
        }.frame(minHeight: 44).contentShape(Rectangle())
    }

    private func cardLabel(_ text: String, icon: String, color: Color) -> some View {
        Label {
            Text(text).foregroundStyle(.primary)
        } icon: {
            Image(systemName: icon).foregroundStyle(color).accessibilityHidden(true)
        }.font(.subheadline.weight(.semibold))
    }

    private func hero(now: Date) -> some View {
        let p = diary.profile
        let accent = themeColor(p.theme)
        return Button { editProfile = true } label: {
            VStack(alignment: .leading, spacing: 13) {
                HStack(alignment: .center, spacing: 4) {
                    VStack(alignment: .leading, spacing: 9) {
                        cardLabel(L("在一起"), icon: "heart.fill", color: accent)
                        if let start = p.relationshipStart() {
                            let days = DiaryCalendar.togetherDays(from: start, to: now)
                            Text(LF("{0} 天", days.formatted(.number.locale(AppCopy.current.locale))))
                                .font(.system(.largeTitle, design: .rounded, weight: .bold)).monospacedDigit()
                                .contentTransition(reduced ? .identity : .numericText(value: Double(days)))
                                .animation(reduced ? nil : .smooth(duration: 0.32), value: days)
                                .accessibilityLabel(LF("已经在一起 {0} 天", days.formatted(.number.locale(AppCopy.current.locale))))
                        } else {
                            Text(L("从哪天开始？")).font(.title2.bold())
                            Label(L("设置开始日期"), systemImage: "calendar.badge.plus")
                                .font(.subheadline.weight(.medium)).foregroundStyle(.tint)
                        }
                    }.layoutPriority(1)
                    Spacer(minLength: 0)
                    if typeSize < .xxLarge {
                        Image(systemName: "heart.fill")
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(accent)
                            .frame(width: 64, height: 64)
                            .background(accent.opacity(0.12), in: .circle)
                            .accessibilityHidden(true)
                    }
                }
                if let start = p.relationshipStart() {
                    let duration = DiaryCalendar.togetherDuration(from: start, to: now)
                    Text(relationshipSubtitle(duration, start: start))
                        .font(.subheadline).foregroundStyle(.secondary)
                }
                if !p.first.clean.isEmpty || !p.second.clean.isEmpty || p.firstPhoto != nil || p.secondPhoto != nil {
                    Divider()
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 16) { couple(p) }
                        VStack(alignment: .leading, spacing: 10) { couple(p) }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(20)
            .background {
                RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .fill(Color(uiColor: .secondarySystemGroupedBackground))
                    .overlay {
                        RoundedRectangle(cornerRadius: 26, style: .continuous)
                            .fill(LinearGradient(colors: [accent.opacity(0.04), accent.opacity(0.16)],
                                                 startPoint: .bottomLeading, endPoint: .topTrailing))
                    }
            }
            .accessibilityElement(children: .combine)
        }.buttonStyle(DiaryTileStyle()).accessibilityHint(L("编辑恋爱资料"))
            .accessibilityIdentifier("partner.home.relationship")
    }

    private func relationshipSubtitle(_ duration: DateComponents, start: Date) -> String {
        let since = LF("始于 {0}", start.diaryDay)
        guard (duration.year ?? 0) > 0 || (duration.month ?? 0) > 0 else { return since }
        var calendar = DiaryCalendar.calendar
        calendar.locale = AppCopy.current.locale
        let formatter = DateComponentsFormatter()
        formatter.calendar = calendar
        formatter.allowedUnits = [.year, .month, .day]
        formatter.unitsStyle = .full
        formatter.zeroFormattingBehavior = .dropAll
        guard let text = formatter.string(from: duration), !text.isEmpty else { return since }
        return text + " · " + since
    }

    @ViewBuilder private func couple(_ p: Profile) -> some View {
        avatar(p.firstPhoto, text: p.first.clean.isEmpty ? L("我") : p.first)
        avatar(p.secondPhoto, text: p.second.clean.isEmpty ? L("另一半") : p.second)
    }

    private func avatar(_ photo: UUID?, text: String) -> some View {
        HStack(spacing: 7) {
            if let photo { DiaryPhoto(id: photo, side: 30).clipShape(.circle).accessibilityHidden(true) }
            else { Image(systemName: "person.crop.circle.fill").font(.title3).foregroundStyle(.tint).accessibilityHidden(true) }
            Text(text).font(.subheadline.weight(.medium))
        }.accessibilityElement(children: .combine)
    }

    // Keep the spending totals and static counters out of the minute timer.
    private var summary: some View {
        let visible = HomeSummaryCard.selected(in: storedSummary)
        return VStack(alignment: .leading, spacing: 14) {
            if visible.contains(.together) {
                TimelineView(.everyMinute) { hero(now: $0.date) }
            }
            primaryActions
            HomeJournalStatus()
            if visible.isEmpty {
                NavigationLink { HomeSummarySettings() } label: {
                    actionRow(L("编辑首页摘要"), subtitle: L("没有显示的摘要卡片"), icon: "slider.horizontal.3")
                        .modifier(HealthSummarySurface())
                }.buttonStyle(DiaryTileStyle())
            }
            let counts = visible.filter { $0 != .together && $0.spendingKind == nil }
            let columns = typeSize.isAccessibilitySize ? [GridItem(.flexible())] :
                [GridItem(.adaptive(minimum: 140), spacing: 10, alignment: .top)]
            if !counts.isEmpty {
                LazyVGrid(columns: columns, alignment: .leading, spacing: 10) {
                    ForEach(counts) { card in
                        switch card {
                        case .monthDates, .yearDates, .futurePlans:
                            TimelineView(.everyMinute) { metric(card, now: $0.date) }
                        default:
                            metric(card, now: .now)
                        }
                    }
                }
            }
            ForEach(visible.filter { $0.spendingKind != nil }) { card in
                if let kind = card.spendingKind { spendingCard(card, kind: kind) }
            }
        }
    }

    private func metric(_ card: HomeSummaryCard, now: Date) -> some View {
        let (value, unit) = card.count(in: diary, now: now)
        return NavigationLink { destination(for: card) } label: {
            VStack(alignment: .leading, spacing: 8) {
                cardLabel(L(card.title), icon: card.icon, color: card.symbolColor)
                Text(LF(unit, value.formatted())).font(.title2.bold()).monospacedDigit()
                    .contentTransition(reduced ? .identity : .numericText(value: Double(value)))
                    .animation(reduced ? nil : .smooth(duration: 0.28), value: value)
            }
            .modifier(HealthSummarySurface())
            .accessibilityElement(children: .combine)
        }.buttonStyle(DiaryTileStyle())
    }

    @ViewBuilder private func destination(for card: HomeSummaryCard) -> some View {
        switch card {
        case .dates: DatesView()
        case .monthDates, .yearDates: DateStatsView().navigationTitle(L("约会统计"))
        case .visited: PlacesView()
        case .openTodos: TodoHub()
        case .journals: JournalsView(capsules: false)
        case .doneGoals, .openGoals: PlansView(initial: .goals)
        case .openWishes: PlansView(initial: .places)
        case .futurePlans: PlansView()
        case .together: ProfileEditor()
        case .dateSpend, .giftSpend: SpendingView()
        }
    }

    private func spendingCard(_ card: HomeSummaryCard, kind: ExpenseKind) -> some View {
        let source = kind == .gift ? workspace.original.snapshot : diary
        let totals = SpendingMath.totals(source.spending(kind: kind).map(\.expense))
        return NavigationLink { SpendingView() } label: {
            VStack(alignment: .leading, spacing: 7) {
                HStack {
                    cardLabel(L(card.title), icon: card.icon, color: card.symbolColor)
                    Spacer()
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary).accessibilityHidden(true)
                }
                if totals.isEmpty {
                    Text(L("这里还没有支出。")).font(.subheadline).foregroundStyle(.secondary)
                }
                ForEach(Array(totals.prefix(3))) { total in
                    Text(total.amount.formatted(.currency(code: total.currency)))
                        .font(.headline.monospacedDigit()).foregroundStyle(.primary)
                }
                if totals.count > 3 {
                    Text(LF("另有 {0} 种币种，到账本查看", (totals.count - 3).formatted()))
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }.modifier(HealthSummarySurface())
                .accessibilityElement(children: .combine)
        }.buttonStyle(DiaryTileStyle())
    }
}

private enum HomeSummaryCard: String, CaseIterable, Identifiable {
    case together, dates, monthDates = "month_dates", yearDates = "year_dates", visited,
         doneGoals = "done_goals", openGoals = "open_goals", openWishes = "open_wishes",
         futurePlans = "future_plans", openTodos = "open_todos", journals,
         dateSpend = "date_spend", giftSpend = "gift_spend"

    static let storageKey = "betweenus.homeSummaryCards.v1"
    static let defaultSelection = "together,dates,month_dates,visited,done_goals"
    var id: String { rawValue }

    static func selected(in raw: String) -> [Self] {
        let keys = Set(raw.split(separator: ",").map(String.init))
        return allCases.filter { keys.contains($0.rawValue) }
    }

    var title: String {
        switch self {
        case .together: "在一起的天数"
        case .dates: "累计约会"
        case .monthDates: "本月约会"
        case .yearDates: "今年约会"
        case .visited: "去过的地点"
        case .doneGoals: "完成的共同愿望"
        case .openGoals: "未完成的愿望"
        case .openWishes: "想去的地点"
        case .futurePlans: "未来约会计划"
        case .openTodos: "未完成的待办"
        case .journals: "恋爱日记"
        case .dateSpend: "累计约会支出"
        case .giftSpend: "累计礼物支出"
        }
    }

    var icon: String {
        switch self {
        case .together, .dates: "heart.fill"
        case .monthDates: "calendar"
        case .yearDates: "calendar.circle.fill"
        case .visited: "mappin.circle.fill"
        case .doneGoals: "checkmark.seal.fill"
        case .openGoals: "sparkles"
        case .openWishes: "map.fill"
        case .futurePlans: "calendar.badge.clock"
        case .openTodos: "checklist"
        case .journals: "book.closed.fill"
        case .dateSpend: "receipt.fill"
        case .giftSpend: "gift.fill"
        }
    }

    var symbolColor: Color {
        switch self {
        case .together, .dates, .giftSpend: .pink
        case .monthDates, .yearDates: .orange
        case .visited, .openWishes, .futurePlans: .blue
        case .doneGoals, .openGoals, .journals: .purple
        case .openTodos, .dateSpend: .teal
        }
    }

    var spendingKind: ExpenseKind? {
        switch self {
        case .dateSpend: .date
        case .giftSpend: .gift
        default: nil
        }
    }

    func count(in diary: Snapshot, now: Date) -> (Int, String) {
        switch self {
        case .dates: (diary.dates.count, "{0} 次")
        case .monthDates: (DiaryCalendar.count(diary.dates, component: .month, now: now), "{0} 次")
        case .yearDates: (DiaryCalendar.count(diary.dates, component: .year, now: now), "{0} 次")
        case .visited: (Set(diary.dates.compactMap(\.place)).count, "{0} 个")
        case .doneGoals: (diary.goals.filter { $0.state == .done }.count, "{0} 项")
        case .openGoals: (diary.goals.filter { $0.state != .done }.count, "{0} 项")
        case .openWishes: (diary.wishes.filter { !$0.done }.count, "{0} 个")
        case .futurePlans: (diary.plans.lazy.filter { $0.state.active && $0.when >= now }.count, "{0} 项")
        case .openTodos: (diary.todos.filter { !$0.done }.count, "{0} 项")
        case .journals: (diary.journals.filter { !$0.isSharedAlbumPhoto && !$0.isSharedSong && $0.unlock==nil }.count, "{0} 篇")
        case .together, .dateSpend, .giftSpend: (0, "{0} 项")
        }
    }
}

struct HomeSummarySettings: View {
    @AppStorage(HomeSummaryCard.storageKey) private var storedSummary = HomeSummaryCard.defaultSelection

    var body: some View {
        List {
            Section {
                LabeledContent(L("已选卡片"), value: LF("{0} 张", HomeSummaryCard.selected(in: storedSummary).count.formatted()))
                Button(L("恢复默认选择"), systemImage: "arrow.counterclockwise") {
                    storedSummary = HomeSummaryCard.defaultSelection
                }
            } footer: {
                Text(L("开关立即生效，仅改变此设备的首页显示，不会删除任何记录。"))
            }
            cards("相处与约会", [.together, .dates, .monthDates, .yearDates, .visited])
            cards("计划与回忆", [.doneGoals, .openGoals, .openWishes, .futurePlans, .openTodos, .journals])
            cards("支出", [.dateSpend, .giftSpend])
        }
        .listStyle(.insetGrouped)
        .navigationTitle(L("编辑首页摘要"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func cards(_ heading: String, _ options: [HomeSummaryCard]) -> some View {
        Section(L(heading)) {
            ForEach(options) { card in
                Toggle(isOn: Binding {
                    HomeSummaryCard.selected(in: storedSummary).contains(card)
                } set: { show in
                    var selected = Set(HomeSummaryCard.selected(in: storedSummary))
                    if show { selected.insert(card) } else { selected.remove(card) }
                    storedSummary = HomeSummaryCard.allCases.filter { selected.contains($0) }.map(\.rawValue).joined(separator: ",")
                }) {
                    Label(L(card.title), systemImage: card.icon)
                }
            }
        }
    }
}

/// Observe only the sync details on this row. The diary and its totals stay put while polling.
private struct HomeJournalStatus: View {
    @Environment(WholeDiaryCoordinator.self) private var journal
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize

    private var symbol: String {
        if journal.receivingFromStart || journal.refreshing { return "arrow.triangle.2.circlepath" }
        switch journal.phase {
        case .idle, .transferring: return "arrow.triangle.2.circlepath"
        case .unpaired: return "person.2"
        case .waiting, .limited: return "clock"
        case .attention: return "exclamationmark.circle"
        case .synced: return "checkmark.circle.fill"
        }
    }
    private var detail: String {
        if journal.receivingFromStart { return L(journal.receiveMessage) }
        if journal.refreshing || journal.message.isEmpty { return L("正在连接…") }
        return L(journal.message)
    }
    private var color: Color {
        if journal.refreshing || journal.receivingFromStart { return .accentColor }
        switch journal.phase {
        case .synced: return .green
        case .attention, .limited: return .orange
        default: return .accentColor
        }
    }
    var body: some View {
        if account.session != nil {
            NavigationLink {
                PartnerBindingView()
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: symbol)
                        .font(.title3.weight(.medium))
                        .foregroundStyle(color)
                        .frame(width: 34, height: 34)
                        .background(color.opacity(0.11), in: Circle())
                        .contentTransition(reduced ? .identity : .symbolEffect(.replace))
                        .animation(reduced ? nil : .smooth(duration: 0.22), value: symbol)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(L(journal.phase == .unpaired ? "绑定另一半" : "同步状态"))
                            .font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                        Text(detail).font(.footnote).foregroundStyle(.secondary)
                            .lineLimit(typeSize.isAccessibilitySize ? nil : 2)
                            .contentTransition(reduced ? .identity : .opacity)
                            .animation(reduced ? nil : .smooth(duration: 0.18), value: detail)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary).accessibilityHidden(true)
                }
                .padding(.horizontal, 14).padding(.vertical, 11)
                .background(Color(uiColor: .secondarySystemGroupedBackground),
                            in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .accessibilityElement(children: .combine)
            }
            .buttonStyle(DiaryTileStyle())
            .accessibilityIdentifier("partner.home.journal")
        }
    }
}

private struct HealthSummarySurface: ViewModifier {
    func body(content: Content) -> some View {
        content
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .background(Color(uiColor: .secondarySystemGroupedBackground),
                        in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}

struct DatesView: View {
    enum Mode: String, CaseIterable, Identifiable {
        case timeline = "时间线", calendar = "日历", photos = "相册", statistics = "统计"
        var id: String { rawValue }
    }
    @Environment(DiaryStore.self) private var store
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduced
    var embedded = false
    @State private var mode = Mode.timeline
    @State private var add = false

    var body: some View {
        VStack(spacing: 0) {
            Group {
                if typeSize.isAccessibilitySize { modePicker.pickerStyle(.menu) }
                else { modePicker.pickerStyle(.segmented) }
            }
            .padding(.horizontal, 16).padding(.vertical, 8)
            ZStack {
                switch mode {
            case .timeline:
                if store.snapshot.dates.isEmpty {
                    ContentUnavailableView {
                        Label(L("还没有约会记录"), systemImage: "calendar.heart")
                    } actions: {
                        Button(L("记录约会"), systemImage: "plus") { add = true }.buttonStyle(.glassProminent)
                    }
                } else {
                    List {
                        ForEach(store.snapshot.orderedDates) { item in
                            NavigationLink { DateDetail(id: item.id) } label: { DateRow(item: item) }
                        }
                    }.listStyle(.insetGrouped)
                }
            case .calendar: DateCalendarView()
            case .photos: PhotoWall(dates: store.snapshot.orderedDates)
            case .statistics: DateStatsView()
                }
            }
            .animation(reduced ? nil : .easeInOut(duration: 0.18), value: mode)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .sensoryFeedback(.selection, trigger: mode)
        .modifier(StandaloneDiaryTitle(embedded: embedded, title: L("回忆")))
        .toolbar {
            if !embedded {
                ToolbarItemGroup(placement: .primaryAction) {
                    NavigationLink {
                        JournalsView(capsules: false)
                    } label: { Label(L("日记"), systemImage: "book.closed") }
                    Button(L("记录约会"), systemImage: "plus") { add = true }
                }
            }
        }.sheet(isPresented: $add) { DateEditor() }
    }

    private var modePicker: some View {
        Picker(L("约会视图"), selection: $mode) {
            ForEach(Mode.allCases) { Text(L($0.rawValue)).tag($0) }
        }
        .accessibilityIdentifier("partner.memories.section")
    }
}

struct DateRow: View {
    @Environment(DiaryStore.self) private var store
    let item: DateEntry
    var body: some View {
        HStack(spacing: 12) {
            if let photo = item.photos.first { DiaryPhoto(id: photo, side: 48) }
            EntryLink(title: item.title, subtitle: "\(item.homeDateRange) · \(store.snapshot.name(item.place))", icon: "heart.text.clipboard")
        }
    }
}

private extension DateEntry {
    // Same tie-break as Snapshot.orderedDates for highlights and calendar rows.
    static func newestFirst(_ lhs: Self, _ rhs: Self) -> Bool {
        lhs.when == rhs.when ? lhs.id.uuidString < rhs.id.uuidString : lhs.when > rhs.when
    }

    var homeDateRange: String {
        guard let endsAt, endsAt > when else { return when.diaryStamp }
        let end = DiaryCalendar.calendar.isDate(when, inSameDayAs: endsAt)
            ? endsAt.formatted(.dateTime.hour().minute().locale(AppCopy.current.locale))
            : endsAt.diaryStamp
        return LF("{0} 至 {1}", when.diaryStamp, end)
    }
}

struct DateDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var edit: DateEntry?
    @State private var confirm = false
    private var archived: Bool { store.snapshot.archivedAt != nil }

    var body: some View {
        Group {
            if let item = store.snapshot.dates.first(where: { $0.id == id }) {
                List {
                    Section(L("这一天")) {
                        LabeledContent(L("开始时间"), value: item.when.diaryStamp)
                        if let end = item.endsAt { LabeledContent(L("结束时间"), value: end.diaryStamp) }
                        if let place = item.place {
                            if archived {
                                Label(store.snapshot.name(place), systemImage: "mappin")
                            } else {
                                NavigationLink { PlaceDetail(id: place) } label: { Label(store.snapshot.name(place), systemImage: "mappin") }
                            }
                        }
                        LabeledContent(L("类型"), value: L(item.kind))
                        if let activity = item.calendarActivity, !activity.clean.isEmpty {
                            LabeledContent(L("活动安排"), value: activity)
                        }
                        if item.rating > 0 { LabeledContent(L("心情"), value: "\(item.rating) / 5") }
                    }
                    if !item.story.isEmpty { Section(L("当天的故事")) { Text(item.story) } }
                    if !item.highlight.isEmpty { Section(L("特别想记住")) { Text(item.highlight) } }
                    if !item.photos.isEmpty { Section(L("照片")) { PhotoStrip(ids: item.photos) } }
                    DateSpendingSection(entry: item)
                    if !archived {
                        Section(L("足迹")) {
                            NavigationLink { DateFootprintPanel(dateID: item.id) } label: {
                                Label(L("私密约会足迹"), systemImage: "location.circle")
                            }.accessibilityIdentifier("partner.date.footprint")
                            NavigationLink { ContactFeatureView(mode: .meetup) } label: {
                                Label(L("约会碰面"), systemImage: "location")
                            }.accessibilityIdentifier("partner.date.meet")
                        }
                        let duration = item.endsAt.map { $0.timeIntervalSince(item.when) } ?? 3600
                        CalendarExportSection(draft: CalendarDraft(title: item.title, start: item.when,
                            place: store.snapshot.place(item.place), activity: item.exportedActivity, duration: duration))
                        Section { Button(L("删除这次约会"), role: .destructive) { confirm = true } }
                    }
                }
                .navigationTitle(item.title)
                .toolbar {
                    if !archived { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { edit = item } } }
                }
            } else { ContentUnavailableView(L("这条约会已删除"), systemImage: "calendar.badge.exclamationmark") }
        }
        .sheet(item: $edit) { item in if !archived { DateEditor(existing: item) } }
        .confirmationDialog(L("删除这次约会及其支出？地点资料会保留。"), isPresented: $confirm, titleVisibility: .visible) {
            if !archived { Button(L("删除约会"), role: .destructive) {
                do { try store.edit { $0.removeDate(id) }; dismiss() } catch { store.report(error) }
            } }
        }
    }
}

struct DateEditor: View {
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var item: DateEntry
    @State private var photos: PhotoDraft
    @State private var newPlace = ""
    @State private var mapPlace: MapPlaceChoice?
    @State private var city = ""
    @State private var expanded: Bool
    @State private var validation: String?
    @State private var includeExpense = false
    @State private var expenseTitle = ""
    @State private var expenseAmount = ""
    @State private var expenseCurrency: String?
    @State private var expenseCategory = "餐饮"
    let existing: DateEntry?
    let planID: UUID?

    init(existing: DateEntry? = nil, plan: Plan? = nil) {
        self.existing = existing
        self.planID = plan?.id
        var initial = existing ?? DateEntry(title: plan?.title ?? "", when: min(plan?.when ?? .now, .now),
                                          place: plan?.place, story: plan?.details ?? "", calendarActivity: plan?.calendarActivity)
        if existing == nil {
            initial.endsAt = initial.when.addingTimeInterval(Double(plan?.exportDuration ?? 60) * 60)
        }
        _item = State(initialValue: initial)
        _photos = State(initialValue: PhotoDraft(initial.photos))
        _expanded = State(initialValue: existing != nil || plan != nil)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L("约会标题"), text: $item.title)
                    DatePicker(L("开始时间"), selection: $item.when, in: ...Date.now)
                    Toggle(L("记录结束时间"), isOn: Binding(get: { item.endsAt != nil }, set: { enabled in
                        item.endsAt = enabled ? item.when.addingTimeInterval(3600) : nil
                        if !enabled { item.expenseReminder = nil }
                    }))
                    if item.endsAt != nil {
                        DatePicker(L("结束时间"), selection: Binding(get: {
                            item.endsAt ?? item.when.addingTimeInterval(3600)
                        }, set: { item.endsAt = $0 }), in: item.when...)
                    }
                    PlaceFields(id: $item.place, name: $newPlace, city: $city, mapChoice: $mapPlace)
                    TextField(L("活动安排，例如 19:00 看电影"), text: Binding(get: { item.calendarActivity ?? "" }, set: { item.calendarActivity = $0 }), axis: .vertical)
                        .lineLimit(1...4)
                } header: { Text(L("快速记录")) } footer: {
                    Text(L("活动安排可预填到 Apple 日历；下面的故事和照片不会复制。"))
                }
                inlineSpending
                Section {
                    DisclosureGroup(L("照片、故事与更多"), isExpanded: $expanded) {
                        Picker(L("约会类型"), selection: $item.kind) {
                            ForEach(DateEntry.categories, id: \.self) { Text(L($0)).tag($0) }
                        }
                        if existing?.cost != nil {
                            Toggle(L("保留旧版记录的金额"), isOn: Binding(get: { item.cost != nil }, set: { item.cost = $0 ? existing?.cost : nil }))
                        }
                        if item.cost != nil {
                            TextField(L("金额"), value: Binding(get: { item.cost ?? 0 }, set: { item.cost = $0 }), format: .number)
                                .keyboardType(.decimalPad)
                            CurrencyMenu(code: $item.currency)
                        }
                        Picker(L("心情评分"), selection: $item.rating) {
                            Text(L("不评分")).tag(0)
                            ForEach(1...5, id: \.self) { Text("\($0) / 5").tag($0) }
                        }
                        TextField(L("当天发生的故事"), text: $item.story, axis: .vertical).lineLimit(2...6)
                        TextField(L("特别值得记住的事"), text: $item.highlight, axis: .vertical).lineLimit(1...5)
                        PhotoEditor(value: $photos)
                    }
                }
                if let validation { Section { Text(validation).foregroundStyle(.red) } }
            }
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle(L(planID != nil ? "转为约会记录" : (existing == nil ? "记录约会" : "编辑约会")))
            .navigationBarTitleDisplayMode(.inline)
            .onChange(of: item.when) { _, start in
                if let end = item.endsAt, end <= start { item.endsAt = start.addingTimeInterval(3600) }
            }
            .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: store.snapshot.archivedAt != nil || photos.importing || item.title.clean.isEmpty || (item.place == nil && mapPlace == nil && newPlace.clean.isEmpty)) }
        }
    }

    private var inlineSpending: some View {
        Section {
            Toggle(L("同时记录一笔支出"), isOn: $includeExpense)
            if includeExpense {
                TextField(L("项目，例如晚餐"), text: $expenseTitle)
                TextField(L("金额"), text: $expenseAmount).keyboardType(.decimalPad)
                CurrencyMenu(code: Binding(get: {
                    expenseCurrency ?? workspace.original.snapshot.profile.reportingCurrency
                }, set: { expenseCurrency = $0 }))
                Picker(L("类别"), selection: $expenseCategory) {
                    ForEach(Expense.dateCategories, id: \.self) { Text(L($0)).tag($0) }
                }
            }
            Toggle(L("约会结束后提醒记录支出"), isOn: Binding(get: {
                item.expenseReminder == true
            }, set: { item.expenseReminder = $0 ? true : nil }))
                .disabled(item.endsAt == nil)
        } header: { Text(L("约会支出")) } footer: {
            Text(L(item.endsAt == nil
                   ? "设置结束时间后可开启支出提醒。保存后仍可在约会详情逐笔补记。"
                   : "未记录支出时可在约会结束后收到通知。保存后仍可在约会详情逐笔补记。"))
        }
    }

    private func save() {
        guard store.snapshot.archivedAt == nil else { return }
        do {
            var updated = item
            updated.title = updated.title.clean
            updated.photos = photos.ids
            let now = Date.now
            if let end = updated.endsAt, end <= updated.when {
                throw DiaryError.invalid(L("结束时间必须晚于开始时间。"))
            }
            if updated.endsAt == nil { updated.expenseReminder = nil }
            let newExpense: Expense?
            if includeExpense {
                let title = expenseTitle.clean
                guard !title.isEmpty else { throw DiaryError.invalid(L("请输入支出项目。")) }
                guard let amount = SpendingMath.parse(expenseAmount, appLocale: AppCopy.current.locale) else {
                    throw DiaryError.invalid(L("请输入大于 0 的有效金额，最多 4 位小数。"))
                }
                let currency = expenseCurrency ?? workspace.original.snapshot.profile.reportingCurrency
                newExpense = Expense(kind: .date, title: title, amount: amount, currency: currency, date: updated.when,
                                     dateID: updated.id, category: expenseCategory, fxDay: FXMath.day(updated.when))
                updated.noExpense = nil
            } else { newExpense = nil }
            var datesAdded: [UUID: Date] = [:]
            for id in photos.ids {
                datesAdded[id] = updated.photoAdded?[id] ?? (photos.data[id] == nil ? updated.when : now)
            }
            updated.photoAdded = datesAdded
            updated.currency = updated.currency.clean.uppercased()
            if updated.cost == nil { updated.currency = workspace.original.snapshot.profile.reportingCurrency }
            if updated.cost != nil {
                updated.legacyExpenseDay = existing?.when == updated.when
                    ? (existing?.legacyExpenseDay ?? FXMath.day(updated.when)) : FXMath.day(updated.when)
            }
            if updated.cost == nil || updated.legacyExchange?.matches(currency: updated.currency, base: workspace.original.snapshot.profile.reportingCurrency, day: updated.legacyExpenseDay ?? FXMath.day(updated.when)) != true {
                updated.legacyExchange = nil
            }
            try store.edit(media: photos.data) { data in
                if let mapPlace { updated.place = try data.resolve(mapPlace) }
                else if updated.place == nil { updated.place = try data.resolve(name: newPlace, city: city) }
                if let planID { try data.convert(planID, to: updated) }
                else {
                    data.put(updated, in: \.dates)
                    for index in data.wishes.indices where data.wishes[index].dateLink == updated.id && data.wishes[index].place != updated.place {
                        data.wishes[index].dateLink = nil
                    }
                }
                if let newExpense { data.put(newExpense, in: \.expenses) }
            }
            if updated.cost != nil { store.autoPrice(updated.id,legacy:true,preferences:workspace.original) }
            if let newExpense { store.autoPrice(newExpense.id,preferences:workspace.original) }
            if updated.expenseReminder == true,
               store.snapshot.expenseReminderQueue(now: now, limit: Int.max).contains(where: { $0.id == updated.id }) {
                Task { await store.requestExpenseReminderPermission() }
            }
            UISelectionFeedbackGenerator().selectionChanged()
            dismiss()
        } catch { validation = L(error.localizedDescription) }
    }
}

struct DateCalendarView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.timeZone) private var timeZone
    @State private var month = DiaryCalendar.calendar.dateInterval(of: .month, for: .now)?.start ?? .now

    var body: some View {
        var calendar = DiaryCalendar.calendar
        calendar.timeZone = timeZone
        let interval = calendar.dateInterval(of: .month, for: month)
        let start = interval?.start ?? month
        let end = interval?.end ?? calendar.date(byAdding: .month, value: 1, to: start) ?? start
        let firstColumn = (calendar.component(.weekday, from: start) + 7 - calendar.firstWeekday) % 7
        let actual = calendar.range(of: .day, in: .month, for: start) ?? (1..<29)
        let visible = [Date?](repeating: nil, count: firstColumn) + actual.map {
            calendar.date(byAdding: .day, value: $0 - 1, to: start).map { calendar.startOfDay(for: $0) }
        }
        // Only order entries for the displayed month. Picking another day stays inside the page.
        let records = store.snapshot.dates.filter { $0.when >= start && $0.when < end }.sorted(by: DateEntry.newestFirst)
        let byDay = Dictionary(grouping: records) { calendar.startOfDay(for: $0.when) }
        var localized = calendar
        localized.locale = AppCopy.current.locale
        let symbols = localized.shortWeekdaySymbols
        let offset = calendar.firstWeekday - 1
        let labels = Array(symbols.dropFirst(offset)) + Array(symbols.prefix(offset))
        return DateCalendarPage(month: $month, calendar: calendar, visible: visible, weekdayLabels: labels, dayRecords: byDay)
    }
}

private struct DateCalendarPage: View {
    @Binding var month: Date
    let calendar: Calendar
    let visible: [Date?]
    let weekdayLabels: [String]
    let dayRecords: [Date: [DateEntry]]
    @State private var selected = DiaryCalendar.calendar.startOfDay(for: .now)
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Namespace private var selection

    var body: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 2), count: 7)
        let selectedDay = calendar.startOfDay(for: selected)
        let matches = dayRecords[selectedDay] ?? []
        return List {
            Section {
                ViewThatFits(in: .horizontal) {
                    HStack { monthTitle.fixedSize(); Spacer(); monthButtons }
                    VStack(alignment: .leading, spacing: 8) { monthTitle; monthButtons }
                }
                VStack(spacing: 4) {
                    LazyVGrid(columns: columns) {
                        ForEach(weekdayLabels.indices, id: \.self) { index in
                            Text(weekdayLabels[index]).font(.caption).foregroundStyle(.secondary)
                                .accessibilityHidden(true)
                        }
                    }
                    LazyVGrid(columns: columns, spacing: 4) {
                        ForEach(visible.indices, id: \.self) { index in
                            if let day = visible[index] {
                                dayButton(day, chosen: day == selectedDay)
                            } else { Color.clear.frame(minHeight: 44).accessibilityHidden(true) }
                        }
                    }
                    .animation(reduced ? nil : .smooth(duration: 0.22), value: selectedDay)
                }
            }
            Section(selected.diaryDay) {
                if matches.isEmpty { Text(L("这一天没有记录")).foregroundStyle(.secondary) }
                ForEach(matches) { item in NavigationLink { DateDetail(id: item.id) } label: { DateRow(item: item) } }
            }
        }
    }

    private var monthTitle: some View {
        Text(month.formatted(.dateTime.year().month().locale(AppCopy.current.locale)))
            .font(.headline).monospacedDigit()
            .contentTransition(reduced ? .identity : .opacity)
            .animation(reduced ? nil : .smooth(duration: 0.18), value: month)
    }

    private var monthButtons: some View {
        HStack(spacing: 8) {
            Button(L("上个月"), systemImage: "chevron.left") { step(-1) }.labelStyle(.iconOnly)
            Button(L("今天")) {
                let today = calendar.startOfDay(for: .now)
                month = calendar.dateInterval(of: .month, for: today)?.start ?? today
                selected = today
            }
            Button(L("下个月"), systemImage: "chevron.right") { step(1) }.labelStyle(.iconOnly)
        }
        .buttonStyle(.bordered)
    }

    private func dayButton(_ day: Date, chosen: Bool) -> some View {
        let count = dayRecords[day]?.count ?? 0
        let number = calendar.component(.day, from: day)
        return Button { selected = day } label: {
            VStack(spacing: 3) {
                Text(number.formatted()).font(.subheadline.monospacedDigit())
                    .fontWeight(chosen ? .semibold : .regular)
                Circle().fill(count > 0 ? Color.accentColor : .clear).frame(width: 5, height: 5)
            }
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
            .background {
                if chosen {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(Color.accentColor.opacity(0.19))
                        .matchedGeometryEffect(id: "day", in: selection)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(LF("{0}，{1} 次约会", day.diaryDay, count.formatted()))
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }

    private func step(_ value: Int) {
        if let next = calendar.date(byAdding: .month, value: value, to: month) {
            month = next
            selected = calendar.startOfDay(for: next)
        }
    }
}

struct DateStatsView: View {
    @Environment(DiaryStore.self) private var store
    private var diary: Snapshot { store.snapshot }

    var body: some View {
        List {
            Section(L("约会总览")) {
                LabeledContent(L("累计"), value: LF("{0} 次", String(describing: diary.dates.count)))
                LabeledContent(L("本周"), value: LF("{0} 次", String(describing: DiaryCalendar.count(diary.dates, component: .weekOfYear))))
                LabeledContent(L("本月"), value: LF("{0} 次", String(describing: DiaryCalendar.count(diary.dates, component: .month))))
                LabeledContent(L("本年"), value: LF("{0} 次", String(describing: DiaryCalendar.count(diary.dates, component: .year))))
                LabeledContent(L("第一次"), value: diary.dates.lazy.map(\.when).min()?.diaryDay ?? "—")
                LabeledContent(L("最近一次"), value: diary.dates.lazy.map(\.when).max()?.diaryDay ?? "—")
                LabeledContent(L("平均每月"), value: DiaryCalendar.average(diary.dates).formatted(.number.precision(.fractionLength(1))))
                LabeledContent(L("最常见类型"), value: popular(diary.dates.map(\.kind)).map(L) ?? "—")
                LabeledContent(L("最常去的地点"), value: topPlace)
            }
            Section(L("近 12 个月")) {
                Chart(DiaryCalendar.counts(diary.dates)) { item in
                    BarMark(x: .value(L("月份"), item.date, unit: .month), y: .value(L("约会次数"), item.count))
                        .foregroundStyle(.tint)
                        .accessibilityLabel(item.date.formatted(.dateTime.year().month()))
                        .accessibilityValue(LF("{0} 次", String(describing: item.count)))
                }.frame(height: 190)
            }
        }
    }

    private func popular(_ values: [String]) -> String? {
        let counts = values.reduce(into: [String: Int]()) { $0[$1, default: 0] += 1 }
        return counts.min { $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value }?.key
    }

    private var topPlace: String {
        let counts = diary.dates.reduce(into: [UUID: Int]()) { counts, entry in
            if let place = entry.place { counts[place, default: 0] += 1 }
        }
        guard let most = counts.values.max() else { return "—" }
        let names = Dictionary(diary.places.map { ($0.id, $0.name) }, uniquingKeysWith: { first, _ in first })
        return counts.compactMap { $0.value == most ? names[$0.key] ?? L("未选地点") : nil }.min() ?? "—"
    }
}

