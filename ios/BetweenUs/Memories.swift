import SwiftUI
import Charts

struct AnnualView: View {
    @Environment(DiaryStore.self) private var store
    @State private var year = DiaryCalendar.calendar.component(.year, from: .now)
    private var calendar: Calendar { DiaryCalendar.calendar }
    private var data: Snapshot { store.snapshot }
    private var years: [Int] {
        let current = calendar.component(.year, from: .now)
        let available = data.dates.map(\.when) + data.goals.compactMap(\.completedAt)
        return Set([year, current] + available.map { calendar.component(.year, from: $0) }).sorted(by: >)
    }

    var body: some View {
        let dates = data.orderedDates.filter { calendar.component(.year, from: $0.when) == year }
        let completed = data.goals.filter { $0.completedAt.map { calendar.component(.year, from: $0) == year } ?? false }
        let end = calendar.date(from: DateComponents(year: year, month: 12, day: 31, hour: 23, minute: 59, second: 59)) ?? .now
        return List {
            Section { Picker(L("年份"), selection: $year) { ForEach(years, id: \.self) { Text(String($0)).tag($0) } } }
            Section(LF("{0} 年，我们一起", String(describing: String(year)))) {
                LabeledContent(L("约会"), value: LF("{0} 次", String(describing: dates.count)))
                LabeledContent(L("去过不同地点"), value: LF("{0} 个", String(describing: Set(dates.compactMap(\.place)).count)))
                LabeledContent(L("留下约会照片"), value: LF("{0} 张", String(describing: Set(dates.flatMap(\.photos)).count)))
                LabeledContent(L("完成共同愿望"), value: LF("{0} 件", String(describing: completed.count)))
            }
            Section(L("每月约会")) {
                Chart(DiaryCalendar.counts(dates, ending: end)) { item in
                    BarMark(x: .value(L("月份"), item.date, unit: .month), y: .value(L("约会次数"), item.count)).foregroundStyle(.tint)
                }.frame(height: 180)
            }
            if !dates.flatMap(\.photos).isEmpty { Section(L("这一年的照片")) { PhotoStrip(ids: Array(dates.flatMap(\.photos).prefix(24))) } }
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
        let items = store.snapshot.journals.filter { !$0.isSharedAlbumPhoto && !$0.isSharedSong && ($0.unlock != nil) == capsules }.sorted { $0.when > $1.when }
        let now = Date.now
        let earlier = items.filter {
            calendar.component(.year, from: $0.when) < calendar.component(.year, from: now) &&
            calendar.component(.month, from: $0.when) == calendar.component(.month, from: now) &&
            calendar.component(.day, from: $0.when) == calendar.component(.day, from: now)
        }
        let earlierDates = store.snapshot.orderedDates.filter {
            calendar.component(.year, from: $0.when) < calendar.component(.year, from: now) &&
            calendar.component(.month, from: $0.when) == calendar.component(.month, from: now) &&
            calendar.component(.day, from: $0.when) == calendar.component(.day, from: now)
        }
        List {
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

