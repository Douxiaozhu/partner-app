import CoreLocation
import EventKit
import SwiftUI

struct DiaryCalendarTarget: Identifiable {
    let id: String
    let name: String
    let account: String
}

@MainActor
final class PlanCalendarSync {
    static let shared = PlanCalendarSync()
    private let calendarStore = EKEventStore()

    func authorizeAndList() async throws -> [DiaryCalendarTarget] {
        let firstAccess=EKEventStore.authorizationStatus(for:.event) != .fullAccess
        guard try await calendarStore.requestFullAccessToEvents() else {
            throw DiaryError.invalid(L("日历权限未开启。你仍然可以只保存手帐计划。"))
        }
        if firstAccess {calendarStore.reset()}
        let result = calendarStore.calendars(for: .event).filter(\.allowsContentModifications).map {
            DiaryCalendarTarget(id: $0.calendarIdentifier, name: $0.title, account: $0.source.title)
        }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        guard !result.isEmpty else { throw DiaryError.invalid(L("没有找到可写入的日历。")) }
        return result
    }

    func create(_ plans: [Plan], in target: String, diary: Snapshot) throws -> [UUID: CalendarPlanLink] {
        guard EKEventStore.authorizationStatus(for: .event) == .fullAccess else {
            throw DiaryError.invalid(L("缺少日历同步权限。"))
        }
        guard let calendar = calendarStore.calendar(withIdentifier: target), calendar.allowsContentModifications else {
            throw DiaryError.invalid(L("所选日历现在不可写入。请重新选择。"))
        }
        var prepared: [(UUID, UUID, EKEvent)] = []
        do {
            for plan in plans where plan.calendarLink == nil && plan.state.active {
                let marker = UUID()
                let event = EKEvent(eventStore: calendarStore)
                event.calendar = calendar
                event.url = CalendarPlanLink(eventID: "", marker: marker).url
                populate(event, plan: plan, diary: diary)
                try calendarStore.save(event, span: .thisEvent, commit: false)
                prepared.append((plan.id, marker, event))
            }
            try calendarStore.commit()
        } catch { calendarStore.reset(); throw error }
        var links: [UUID: CalendarPlanLink] = [:]
        for (id, marker, event) in prepared {
            if let identifier = event.eventIdentifier, !identifier.isEmpty {
                links[id] = CalendarPlanLink(eventID: identifier, marker: marker)
            }
        }
        return links
    }

    func update(_ plan: Plan, diary: Snapshot) throws {
        guard let link = plan.calendarLink else { return }
        let event = try ownedEvent(link)
        populate(event, plan: plan, diary: diary)
        try calendarStore.save(event, span: .thisEvent, commit: true)
    }

    func remove(_ link: CalendarPlanLink) throws {
        try calendarStore.remove(try ownedEvent(link), span: .thisEvent, commit: true)
    }

    /// Batch delete only events carrying the original ownership marker.
    /// Preflight all identifiers before touching EventKit so one stale link cannot
    /// produce a partial deletion. The EventKit write is separate from SwiftData.
    func removeOwned(_ links: [CalendarPlanLink]) throws {
        let events = try Set(links).map { try ownedEvent($0) }
        do {
            for event in events { try calendarStore.remove(event, span: .thisEvent, commit: false) }
            try calendarStore.commit()
        } catch {
            calendarStore.reset()
            throw error
        }
    }

    private func ownedEvent(_ link: CalendarPlanLink) throws -> EKEvent {
        guard EKEventStore.authorizationStatus(for: .event) == .fullAccess else {
            throw DiaryError.invalid(L("缺少日历同步权限。"))
        }
        // Read only the known identifier, and confirm the app-generated ownership marker before modifying.
        guard let event = calendarStore.event(withIdentifier: link.eventID), event.url == link.url else {
            throw DiaryError.invalid(L("原日历事件找不到或已变更。不会改动其他日历事件。"))
        }
        return event
    }

    private func populate(_ event: EKEvent, plan: Plan, diary: Snapshot) {
        let place = diary.place(plan.place)
        let draft = CalendarDraft(title: plan.title, start: plan.when, place: place, activity: plan.calendarActivity,
                                  duration: Double(plan.exportDuration * 60))
        event.title = draft.title
        event.startDate = draft.start
        event.endDate = draft.end
        event.notes = draft.notes
        event.location = draft.location
        event.structuredLocation = nil
        if let title = draft.location, let latitude = draft.latitude, let longitude = draft.longitude {
            let pin = EKStructuredLocation(title: title)
            pin.geoLocation = CLLocation(latitude: latitude, longitude: longitude)
            event.structuredLocation = pin
        }
    }
}

struct BatchPlanEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var activity = ""
    @State private var start = Date.now.addingTimeInterval(86400)
    @State private var weekday = DiaryCalendar.calendar.component(.weekday, from: .now.addingTimeInterval(86400))
    @State private var count = 4
    @State private var spacing = 1
    @State private var duration = 60
    @State private var place: UUID?
    @State private var name = ""
    @State private var city = ""
    @State private var mapPlace: MapPlaceChoice?
    @State private var sync = false
    @State private var targets: [DiaryCalendarTarget] = []
    @State private var target: String?
    @State private var warning: String?
    @State private var working = false
    @State private var savedCount: Int?
    @State private var confirmWrite = false

    private var rule: WeeklyPlanSpec { WeeklyPlanSpec(from: start, weekday: weekday, interval: spacing, count: count, duration: duration) }
    private var preview: [Date] { rule.occurrences(now: .now) }
    private var selected: DiaryCalendarTarget? { targets.first { $0.id == target } }

    var body: some View {
        NavigationStack {
            Form {
                Section(L("计划内容")) {
                    TextField(L("计划标题"), text: $title)
                    TextField(L("活动安排"), text: $activity, axis: .vertical)
                    PlaceFields(id: $place, name: $name, city: $city, mapChoice: $mapPlace, required: false)
                }.disabled(savedCount != nil)
                scheduleSection.disabled(savedCount != nil)
                previewSection
                calendarSection.disabled(savedCount != nil)
                if let warning { Section { Text(warning).foregroundStyle(.secondary) } }
            }
            .navigationTitle(L("批量添加约会"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L(savedCount == nil ? "取消" : "关闭")) { dismiss() }.disabled(working)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if savedCount == nil {
                        Button(L("生成")) {
                            if sync { confirmWrite = true } else { save() }
                        }.disabled(working || title.clean.isEmpty || preview.isEmpty || (sync && selected == nil))
                    }
                }
            }
            .interactiveDismissDisabled(working)
            .confirmationDialog(L("创建计划并写入所选日历？"), isPresented: $confirmWrite, titleVisibility: .visible) {
                Button(L("确认生成并同步"), action: save)
            } message: {
                if let selected { Text("\(selected.name) · \(selected.account)") }
            }
        }
    }

    private var scheduleSection: some View {
        Section(L("重复规则")) {
            DatePicker(L("从哪天开始"), selection: $start)
            Picker(L("固定星期"), selection: $weekday) {
                ForEach([2, 3, 4, 5, 6, 7, 1], id: \.self) { value in
                    Text(weekdayLabels[value - 1]).tag(value)
                }
            }
            Stepper(value: $spacing, in: 1...4) { Text(LF("每隔 {0} 周", "\(spacing)")) }
            Stepper(value: $count, in: 1...52) { Text(LF("生成 {0} 次", "\(count)")) }
            Stepper(value: $duration, in: 15...480, step: 15) { Text(LF("每次 {0} 分钟", "\(duration)")) }
        }
    }

    private var weekdayLabels: [String] {
        var calendar = DiaryCalendar.calendar
        calendar.locale = AppCopy.current.locale
        return calendar.weekdaySymbols
    }

    private var previewSection: some View {
        Section(L("生成前预览")) {
            if preview.isEmpty { Text(L("没有可用的未来日期。")) }
            ForEach(Array(preview.prefix(6)), id: \.self) { value in Text(value.diaryStamp) }
            if preview.count > 6 { Text(LF("另有 {0} 次", "\(preview.count - 6)")).foregroundStyle(.secondary) }
            if let savedCount { Text(LF("已保存 {0} 条新计划", "\(savedCount)")) }
        }
    }

    private var calendarSection: some View {
        Section {
            Toggle(L("同时同步到 Apple 日历"), isOn: $sync)
            if sync {
                if targets.isEmpty {
                    Button(L("授权并选择日历"), action: loadCalendars).disabled(working)
                } else {
                    Picker(L("目标日历"), selection: $target) {
                        Text(L("请选择")).tag(nil as String?)
                        ForEach(targets) { value in Text("\(value.name) · \(value.account)").tag(Optional(value.id)) }
                    }
                }
            }
        } footer: {
            Text(L("每次约会是独立日历事件。手帐改期或取消会尝试更新已关联事件，不会读取或改动无关事件，也不会从日历反向同步。共享日历可能让其他人看到约会内容。"))
        }
    }

    private func loadCalendars() {
        working = true
        Task { @MainActor in
            defer { working = false }
            do { targets = try await PlanCalendarSync.shared.authorizeAndList(); target = nil }
            catch { warning = L(error.localizedDescription) }
        }
    }

    private func save() {
        guard savedCount == nil else { return }
        working = true
        defer { working = false }
        warning = nil
        var ids: [UUID] = []
        do {
            try store.edit { data in
                var existing = place
                if let mapPlace { existing = try data.resolve(mapPlace) }
                else if existing == nil && !name.clean.isEmpty { existing = try data.resolve(name: name, city: city) }
                ids = try data.addBatch(spec: rule, title: title, place: existing, activity: activity, now: .now)
            }
        } catch { warning = L(error.localizedDescription); return }
        savedCount = ids.count
        guard !ids.isEmpty else { warning = L("相同计划已存在，没有重复添加。"); return }
        guard sync, let target else { return }
        do {
            let all = store.snapshot.plans.filter { ids.contains($0.id) }
            let links = try PlanCalendarSync.shared.create(all, in: target, diary: store.snapshot)
            try store.edit { data in
                for i in data.plans.indices {
                    if let link = links[data.plans[i].id] { data.plans[i].calendarLink = link }
                }
            }
            if links.count == ids.count {
                warning = LF("已同步 {0} 条到 Apple 日历。", "\(links.count)")
            } else {
                warning = L("日历已接收写入，但部分关联无法保存。请先在日历核对，避免重复添加。")
            }
        } catch {
            warning = L("手帐计划仍在。请先检查系统日历是否已写入，不要直接重复同步。") + "\n" + error.localizedDescription
        }
    }
}

struct LinkOnePlanView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var targets: [DiaryCalendarTarget] = []
    @State private var target: String?
    @State private var busy = false
    @State private var warning: String?
    @State private var committed = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if targets.isEmpty {
                        Button(L("授权并选择日历")) { load() }.disabled(busy)
                    } else {
                        Picker(L("目标日历"), selection: $target) {
                            Text(L("请选择")).tag(nil as String?)
                            ForEach(targets) { value in Text("\(value.name) · \(value.account)").tag(Optional(value.id)) }
                        }
                    }
                } footer: { Text(L("只写入你选的约会。共享日历可能让其他人看到活动内容。")) }
                if let warning { Section { Text(warning).foregroundStyle(.secondary) } }
            }
            .navigationTitle(L("同步到 Apple 日历")).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("确认同步"), action: save).disabled(busy || committed || target == nil)
                }
            }
        }
    }
    private func load() {
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { targets = try await PlanCalendarSync.shared.authorizeAndList() }
            catch { warning = L(error.localizedDescription) }
        }
    }
    private func save() {
        guard !committed, let target, let plan = store.snapshot.plans.first(where: { $0.id == id }),
              plan.calendarLink == nil, plan.state.active else { return }
        do {
            let links = try PlanCalendarSync.shared.create([plan], in: target, diary: store.snapshot)
            committed = true
            guard let link = links[id] else {
                warning = L("日历已接收写入，但部分关联无法保存。请先在日历核对，避免重复添加。")
                return
            }
            try store.edit { data in
                if let i = data.plans.firstIndex(where: { $0.id == id }) { data.plans[i].calendarLink = link }
            }
            dismiss()
        } catch { warning = L("手帐计划仍在。请先检查系统日历是否已写入，不要直接重复同步。") + "\n" + error.localizedDescription }
    }
}

