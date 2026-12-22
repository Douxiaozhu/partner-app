import SwiftUI
import Charts

// Match Snapshot.orderedDates after narrowing the rows to a year or anniversary.
private func newestFirst(_ lhs: DateEntry, _ rhs: DateEntry) -> Bool {
    lhs.when == rhs.when ? lhs.id.uuidString < rhs.id.uuidString : lhs.when > rhs.when
}

private struct AnnualSummary {
    let years: [Int]
    let dates: [DateEntry]
    let completed: Int
    let photoCount: Int
    let preview: [UUID]

    init(_ snapshot: Snapshot, year: Int, calendar: Calendar, now: Date = .now) {
        var available = Set([year, calendar.component(.year, from: now)])
        dates = snapshot.dates.filter { entry in
            let entryYear = calendar.component(.year, from: entry.when)
            available.insert(entryYear)
            return entryYear == year
        }.sorted(by: newestFirst)
        var total = 0
        for goal in snapshot.goals {
            guard let date = goal.completedAt else { continue }
            let goalYear = calendar.component(.year, from: date)
            available.insert(goalYear)
            if goalYear == year { total += 1 }
        }
        years = available.sorted(by: >)
        completed = total
        var seen = Set<UUID>()
        var strip: [UUID] = []
        for entry in dates {
            for id in entry.photos where seen.insert(id).inserted {
                if strip.count < 24 { strip.append(id) }
            }
        }
        photoCount = seen.count
        preview = strip
    }
}

struct AnnualView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var year = DiaryCalendar.calendar.component(.year, from: .now)

    var body: some View {
        let calendar = DiaryCalendar.calendar
        let summary = AnnualSummary(store.snapshot, year: year, calendar: calendar)
        let end = calendar.date(from: DateComponents(year: year, month: 12, day: 31, hour: 23, minute: 59, second: 59)) ?? .now
        return List {
            Section { Picker(L("年份"), selection: $year) { ForEach(summary.years, id: \.self) { Text(String($0)).tag($0) } } }
            Section(LF("{0} 年，我们一起", String(describing: String(year)))) {
                LabeledContent(L("约会"), value: LF("{0} 次", String(describing: summary.dates.count)))
                LabeledContent(L("去过不同地点"), value: LF("{0} 个", String(describing: Set(summary.dates.compactMap(\.place)).count)))
                LabeledContent(L("留下约会照片"), value: LF("{0} 张", String(describing: summary.photoCount)))
                LabeledContent(L("完成共同愿望"), value: LF("{0} 件", String(describing: summary.completed)))
            }
            .contentTransition(.numericText())
            .animation(reduceMotion ? nil : .smooth(duration: 0.25), value: year)
            Section(L("每月约会")) {
                Chart(DiaryCalendar.counts(summary.dates, ending: end)) { item in
                    BarMark(x: .value(L("月份"), item.date, unit: .month), y: .value(L("约会次数"), item.count)).foregroundStyle(.tint)
                }.frame(height: 180)
            }
            if !summary.preview.isEmpty { Section(L("这一年的照片")) { PhotoStrip(ids: summary.preview) } }
        }.navigationTitle(L("年度恋爱报告"))
    }
}

struct AchievementsView: View {
    @Environment(DiaryStore.self) private var store
    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { timeline in
            achievements(now: timeline.date)
        }.navigationTitle(L("恋爱成就"))
    }

    private func achievements(now: Date) -> some View {
        let dates = store.snapshot.dates.count
        let places = Set(store.snapshot.dates.compactMap(\.place)).count
        let days = store.snapshot.profile.relationshipStart().map { DiaryCalendar.togetherDays(from: $0, to: now) } ?? 0
        let values: [(String, String, Int, Int)] = [
            ("第一次约会", "heart", dates, 1), ("第 10 次约会", "calendar.heart", dates, 10),
            ("第 50 次约会", "heart.circle", dates, 50), ("恋爱 100 天", "sun.max", days, 100),
            ("恋爱 365 天", "sparkles", days, 365), ("去过 10 个地点", "map", places, 10)
        ]
        return List {
            ForEach(values.indices, id: \.self) { index in
                let item = values[index]
                VStack(alignment: .leading, spacing: 8) {
                    EntryLink(title: L(item.0), subtitle: item.2 >= item.3 ? L("已达成") : "\(item.2) / \(item.3)", icon: item.1)
                    ProgressView(value: Double(min(item.2, item.3)), total: Double(item.3))
                }.accessibilityElement(children: .combine)
            }
        }
    }
}

struct JournalsView: View {
    @Environment(DiaryStore.self) private var store
    let capsules: Bool
    @State private var edit = false
    @State private var showHistory = false

    var body: some View {
        let calendar = DiaryCalendar.calendar
        let items = store.snapshot.journals.filter { ($0.unlock != nil) == capsules && !$0.isSharedAlbumPhoto && !$0.isSharedSong }.sorted { $0.when > $1.when }
        let today = calendar.dateComponents([.year, .month, .day], from: Date.now)
        func onThisDay(_ date: Date) -> Bool {
            let day = calendar.dateComponents([.year, .month, .day], from: date)
            guard let year = day.year, let current = today.year else { return false }
            return year < current && day.month == today.month && day.day == today.day
        }
        let earlier = capsules ? [] : items.filter { onThisDay($0.when) }
        let earlierDates = capsules ? [] : store.snapshot.dates.filter { onThisDay($0.when) }.sorted(by: newestFirst)
        return List {
            if !capsules {
                Section(L("那年今日")) {
                    Toggle(L("只看往年同一天"), isOn: $showHistory)
                    if earlier.isEmpty && earlierDates.isEmpty { Text(L("还没有往年同一天的记录。")).foregroundStyle(.secondary) }
                    ForEach(earlier) { journalRow($0) }
                    ForEach(earlierDates) { item in NavigationLink { DateDetail(id: item.id) } label: { DateRow(item: item) } }
                }
            }
            if !showHistory {
                Section(capsules ? L("写给未来的信") : L("记下普通但想念的一天")) {
                    if items.isEmpty { Text(L(capsules ? "还没有时光胶囊。" : "还没有恋爱日记。")).foregroundStyle(.secondary) }
                    ForEach(items) { journalRow($0) }
                }
            }
        }.navigationTitle(L(capsules ? "时光胶囊" : "恋爱日记"))
            .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("新增"), systemImage: "plus") { edit = true } } }
            .sheet(isPresented: $edit) { JournalEditor(capsule: capsules) }
    }

    private func journalRow(_ item: Journal) -> some View {
        NavigationLink { JournalDetail(id: item.id) } label: {
            EntryLink(title: item.title, subtitle: item.unlock.map { LF("开启日期 · {0}", $0.diaryDay) } ?? item.when.diaryDay,
                      icon: item.unlock == nil ? "book.closed" : "envelope")
        }
    }
}

struct JournalDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var edit: Journal?
    @State private var remove = false
    var body: some View {
        Group {
            if let item = store.snapshot.journals.first(where: { $0.id == id }) {
                TimelineView(.periodic(from: .now, by: 60)) { timeline in
                    let sealed = item.unlock.map { $0 > timeline.date } ?? false
                    List {
                        if sealed {
                            Section { EntryLink(title: L("这封信尚未到开启时间"), subtitle: item.unlock?.diaryStamp ?? "", icon: "lock") }
                        } else {
                            Section(item.when.diaryDay) { Text(item.body).textSelection(.enabled) }
                            if !item.photos.isEmpty { Section(L("照片")) { PhotoStrip(ids: item.photos) } }
                        }
                        Section { Button(L("删除记录"), role: .destructive) { remove = true } }
                    }.navigationTitle(item.title)
                        .toolbar { if !sealed { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { edit = item } } } }
                }
            } else { ContentUnavailableView(L("记录不存在"), systemImage: "doc") }
        }.sheet(item: $edit) { JournalEditor(existing: $0, capsule: $0.unlock != nil) }
            .confirmationDialog(L("删除这条记录？"), isPresented: $remove, titleVisibility: .visible) {
                Button(L("删除"), role: .destructive) {
                    do { try store.edit { $0.journals.removeAll { $0.id == id } }; dismiss() } catch { store.report(error) }
                }
            }
    }
}

struct JournalEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let existing: Journal?
    let capsule: Bool
    @State private var draft: Journal
    @State private var photos: PhotoDraft
    @State private var warning: String?

    init(existing: Journal? = nil, capsule: Bool) {
        self.existing = existing
        self.capsule = capsule
        _draft = State(initialValue: existing ?? Journal(unlock: capsule ? DiaryCalendar.calendar.date(byAdding: .day, value: 30, to: .now) : nil))
        _photos = State(initialValue: PhotoDraft(existing?.photos ?? []))
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField(L("标题"), text: $draft.title)
                if capsule {
                    if existing == nil {
                        DatePicker(L("开启日期与时间"), selection: Binding(get: { draft.unlock ?? .now }, set: { draft.unlock = $0 }), in: Date.now...)
                    } else if let date = draft.unlock { LabeledContent(L("开启日期"), value: date.diaryStamp) }
                } else {
                    DatePicker(L("记录日期"), selection: $draft.when, in: ...Date.now, displayedComponents: .date)
                }
                TextField(L(capsule ? "写给未来的我们" : "今天想记住什么？"), text: $draft.body, axis: .vertical).lineLimit(5...14)
                PhotoEditor(value: $photos, limit: 12)
                if capsule {
                    Text(L("开启时间只限制 App 内的阅读，不是加密封存。导出的备份包含原文。")).font(.footnote).foregroundStyle(.secondary)
                }
                if let warning { Text(warning).foregroundStyle(.red) }
            }.navigationTitle(L(capsule ? "时光胶囊" : "恋爱日记")).navigationBarTitleDisplayMode(.inline)
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: photos.importing || draft.title.clean.isEmpty || draft.body.clean.isEmpty) }
        }
    }

    private func save() {
        do {
            var item = draft
            item.title = item.title.clean
            item.photos = photos.ids
            if capsule && existing == nil && (item.unlock ?? .distantPast) <= .now {
                throw DiaryError.invalid("请选择未来的开启时间。")
            }
            try store.edit(media: photos.data) { $0.put(item, in: \.journals) }
            dismiss()
        } catch { warning = L(error.localizedDescription) }
    }
}

