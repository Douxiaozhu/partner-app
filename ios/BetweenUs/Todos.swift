import EventKit
import SwiftUI
import UserNotifications

enum TodoAlerts {
    private static let prefix = "betweenus-todo-"

    @MainActor static func request() async throws -> Bool {
        try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
    }

    @MainActor static func refresh(_ items: [DiaryTodo], now: Date = .now) async throws {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        let existing = await center.pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix(prefix) }
        let allowed = settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
        let due = allowed ? DiaryTodo.notificationQueue(items, now: now) : []
        let selected = Set(due.map { prefix + $0.id.uuidString })
        center.removePendingNotificationRequests(withIdentifiers: existing.filter { !selected.contains($0) })
        for item in due {
            let interval = item.due.timeIntervalSinceNow
            guard interval > 0 else { continue }
            let message = UNMutableNotificationContent()
            message.title = L("伴侣")
            message.body = L("有一个待办到时间了。")
            message.sound = .default
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, interval), repeats: false)
            try await center.add(UNNotificationRequest(identifier: prefix + item.id.uuidString, content: message, trigger: trigger))
        }
    }
}

struct TodoHub: View {
    @Environment(DiaryStore.self) private var store
    @State private var add = false
    var body: some View {
        List { TodoListContent() }
            .navigationTitle(L("待办提醒"))
            .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("新增待办"), systemImage: "plus") { add = true } } }
            .sheet(isPresented: $add) { TodoEditor() }
    }
}

/// Reusable both in the Plans tab and on the shortcut from Home.
struct TodoListContent: View {
    @Environment(DiaryStore.self) private var store
    var body: some View {
        let active = store.snapshot.todos.filter { !$0.done }.sorted { a, b in
            if a.due != b.due { return (a.due ?? .distantFuture) < (b.due ?? .distantFuture) }
            return a.created > b.created
        }
        let completed = store.snapshot.todos.filter(\.done).sorted { $0.created > $1.created }
        Section {
            if active.isEmpty { Text(L("还没有待办。用右上角的＋添加一件事。")).foregroundStyle(.secondary) }
            ForEach(active) { item in
                row(item).swipeActions(edge: .leading, allowsFullSwipe: false) {
                    Button(L("完成"), systemImage: "checkmark") { change(item, finished: true) }.tint(.green)
                }
            }
        } header: { Text(L("待完成")) } footer: {
            if !active.isEmpty { Text(L("点开可以编辑，或复制到 Apple 日历与提醒事项。")) }
        }
        if !completed.isEmpty {
            Section(L("已完成")) {
                ForEach(completed) { item in
                    row(item).swipeActions(edge: .leading, allowsFullSwipe: false) {
                        Button(L("恢复待办"), systemImage: "arrow.uturn.backward") { change(item, finished: false) }.tint(.blue)
                    }
                }
            }
        }
    }

    private func row(_ item: DiaryTodo) -> some View {
        NavigationLink { TodoDetail(id: item.id) } label: {
            let due = item.due?.diaryStamp ?? L("未设时间")
            EntryLink(title: item.title, subtitle: item.notify && !item.done ? due + L(" · 本机提醒") : due,
                      icon: item.done ? "checkmark.circle.fill" : "circle")
        }
    }

    private func change(_ item: DiaryTodo, finished: Bool) {
        do {
            try store.edit { data in
                guard let i = data.todos.firstIndex(where: { $0.id == item.id }) else { return }
                data.todos[i].done = finished
            }
        } catch { store.report(error) }
    }
}

struct TodoDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var edit: DiaryTodo?
    @State private var reminder: DiaryTodo?
    @State private var askDelete = false
    @State private var didExport = false

    var body: some View {
        Group {
            if let item = store.snapshot.todos.first(where: { $0.id == id }) {
                List {
                    Section(L("待办信息")) {
                        LabeledContent(L("状态"), value: L(item.done ? "已完成" : "待完成"))
                        LabeledContent(L("提醒时间"), value: item.due?.diaryStamp ?? L("未设置"))
                        LabeledContent(L("手帐通知"), value: L(item.notify && !item.done ? "已设定" : "未设定"))
                        if !item.note.isEmpty { Text(item.note) }
                        Button(L(item.done ? "恢复为待办" : "标记完成"), systemImage: "checkmark.circle") { toggle(item) }
                    }
                    if let draft = item.calendarDraft() {
                        CalendarExportSection(draft: draft)
                    } else {
                        Section(L("日历")) {
                            Button(L("先设置时间"), systemImage: "calendar.badge.clock") { edit = item }
                        }
                    }
                    Section {
                        Button(L(didExport ? "再次添加到提醒事项…" : "添加到 Apple 提醒事项"),
                               systemImage: "checklist") { reminder = item }
                        if didExport { Label(L("已添加到提醒事项"), systemImage: "checkmark.circle").font(.footnote).foregroundStyle(.secondary) }
                    } header: { Text(L("提醒事项")) } footer: {
                        Text(L("只复制标题和已设置的日期，不发送备注。首次添加需授权并选择列表；不会读取现有待办内容，也不会双向同步。"))
                    }
                    Section { Button(L("删除待办"), role: .destructive) { askDelete = true } }
                }
                .navigationTitle(item.title)
                .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { edit = item } } }
            } else { ContentUnavailableView(L("待办已移除"), systemImage: "checklist") }
        }
        .sheet(item: $edit) { TodoEditor(existing: $0) }
        .sheet(item: $reminder) { item in
            ReminderExportView(item: item, previousExport: didExport) { didExport = true }
        }
        .confirmationDialog(L("删除这项待办？已复制到其他 App 的内容不会删除。"), isPresented: $askDelete, titleVisibility: .visible) {
            Button(L("删除待办"), role: .destructive) {
                do { try store.edit { $0.todos.removeAll { $0.id == id } }; dismiss() }
                catch { store.report(error) }
            }
        }
    }

    private func toggle(_ value: DiaryTodo) {
        do {
            var changed = value
            changed.done.toggle()
            try store.edit { $0.put(changed, in: \.todos) }
        } catch { store.report(error) }
    }
}

struct TodoEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let existing: DiaryTodo?
    @State private var item: DiaryTodo
    @State private var warning: String?
    @State private var saving = false

    init(existing: DiaryTodo? = nil) {
        self.existing = existing
        _item = State(initialValue: existing ?? DiaryTodo())
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(L("要做的事")) {
                    TextField(L("例如：订下周的餐厅"), text: $item.title)
                    TextField(L("备注（可选）"), text: $item.note, axis: .vertical).lineLimit(2...6)
                }
                Section {
                    Toggle(L("设置日期和时间"), isOn: Binding(get: { item.due != nil }, set: {
                        item.due = $0 ? .now.addingTimeInterval(3600) : nil
                        if !$0 { item.notify = false }
                    }))
                    if item.due != nil {
                        DatePicker(L("时间"), selection: Binding(get: { item.due ?? .now }, set: { item.due = $0 }))
                        if !item.done { Toggle(L("到时发本机通知"), isOn: $item.notify) }
                    }
                } footer: {
                    Text(L("本机通知不显示待办标题或备注。手帐会优先安排最近的 24 项待办通知。"))
                }
                if let warning { Section { Text(warning).foregroundStyle(.red) } }
            }
            .navigationTitle(L(existing == nil ? "新增待办" : "编辑待办"))
            .navigationBarTitleDisplayMode(.inline)
            .interactiveDismissDisabled(saving)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { dismiss() }.disabled(saving) }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("保存"), action: save).disabled(saving || item.title.clean.isEmpty)
                }
            }
        }
    }

    private func save() {
        guard !saving else {return}
        saving = true
        var value = item
        value.title = value.title.clean
        if value.notify, !value.done, (value.due ?? .distantPast) <= .now {
            warning = L("本机通知的时间要在未来。如果只是补记一项过去的待办，可关掉本机通知后保存。")
            saving = false
            return
        }
        Task { @MainActor in
            defer { saving = false }
            do {
                if value.notify && !value.done {
                    guard try await TodoAlerts.request() else {
                        item.notify = false
                        warning = L("通知权限未开启。可以在系统设置中授权，或直接保存待办而不发送本机通知。")
                        return
                    }
                }
                try store.edit { $0.put(value, in: \.todos) }
                dismiss()
            } catch { warning = L(error.localizedDescription) }
        }
    }
}

@MainActor
private struct ReminderExportView: View {
    @Environment(\.dismiss) private var dismiss
    let item: DiaryTodo
    let previousExport: Bool
    let onSaved: () -> Void
    @State private var eventStore = EKEventStore()
    @State private var lists: [EKCalendar] = []
    @State private var selection: String?
    @State private var loading = false
    @State private var warning: String?

    var body: some View {
        NavigationStack {
            Form {
                Section(L("将复制")) {
                    LabeledContent(L("标题"), value: item.title)
                    LabeledContent(L("日期"), value: item.due?.diaryStamp ?? L("无"))
                    if previousExport { Text(L("再次添加会创建新副本。")).foregroundStyle(.secondary) }
                }
                Section {
                    if !lists.isEmpty {
                        Picker(L("保存到列表"), selection: $selection) {
                            Text(L("请选择")).tag(nil as String?)
                            ForEach(lists, id: \.calendarIdentifier) { list in
                                Text("\(list.title) · \(list.source.title)").tag(Optional(list.calendarIdentifier))
                            }
                        }
                    } else {
                        Button(L(loading ? "正在检查…" : "授权并选择提醒事项列表"), systemImage: "checklist", action: authorize)
                            .disabled(loading)
                    }
                } footer: {
                    Text(L("系统只提供「完全访问」权限。本 App 只获取可写列表名称并添加你确认的这一项，不读取里面的提醒。iCloud 或共享列表可能同步或共享该内容。"))
                }
                if let warning { Section { Text(warning).foregroundStyle(.red) } }
            }
            .navigationTitle(L("添加到提醒事项"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button(L("添加"), action: save).disabled(loading || selection == nil) }
            }
        }
    }

    private func authorize() {
        loading = true
        warning = nil
        Task { @MainActor in
            defer { loading = false }
            do {
                let firstAccess=EKEventStore.authorizationStatus(for:.reminder) != .fullAccess
                guard try await eventStore.requestFullAccessToReminders() else {
                    warning = L("提醒事项权限未开启，请到系统设置允许后再试。手帐里的待办不会受影响。")
                    return
                }
                if firstAccess {eventStore.reset()}
                lists = eventStore.calendars(for: .reminder).filter(\.allowsContentModifications)
                    .sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
                if lists.isEmpty { warning = L("没有可以写入的列表。请先在 Apple 提醒事项里创建一个列表。") }
                // Require an explicit list choice so a shared list is not selected by default.
                selection = nil
            } catch { warning = L(error.localizedDescription) }
        }
    }

    private func save() {
        guard let selected = lists.first(where: { $0.calendarIdentifier == selection }),
              selected.allowsContentModifications else {
            warning = L("请选择一个可写列表。")
            return
        }
        let reminder = EKReminder(eventStore: eventStore)
        reminder.title = item.title
        reminder.calendar = selected
        reminder.isCompleted = item.done
        if let due = item.due {
            let calendar = DiaryCalendar.calendar
            var components = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: due)
            components.timeZone = calendar.timeZone
            reminder.dueDateComponents = components
            if !item.done, due > .now { reminder.addAlarm(EKAlarm(absoluteDate: due)) }
        }
        do {
            try eventStore.save(reminder, commit: true)
            onSaved()
            dismiss()
        } catch { warning = L(error.localizedDescription) }
    }
}

