import SwiftUI
import LocalAuthentication
import UniformTypeIdentifiers
import UserNotifications
import UIKit

struct SettingsView: View {
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var account: PartnerAccount

    var body: some View {
        List {
            Section(L("账户")) {
                NavigationLink { AccountCenterView() } label: {
                    HStack(spacing: 14) {
                        AccountAvatarView(avatar: account.profile?.avatar, side: 60)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(account.profile?.displayName ?? L(account.session == nil ? "注册或登录" : "我的账号"))
                                .font(.title3.weight(.semibold)).foregroundStyle(.primary)
                                .fixedSize(horizontal: false, vertical: true)
                            Text(account.profile?.accountNumber.map { LF("伴侣 ID：{0}", $0) }
                                 ?? L(account.session == nil ? "创建你的伴侣账号" : "头像与账号资料"))
                                .font(.subheadline).foregroundStyle(Color.partnerDetail)
                        }
                    }.padding(.vertical, 10)
                }.accessibilityIdentifier("partner.us.account")
                if account.session != nil {
                    NavigationLink { PartnerBindingView() } label: { Label(L("绑定另一半"), systemImage: "person.2") }
                        .labelStyle(PartnerSettingsLabel(color: .blue))
                }
            }
            Section(L("设置")) {
                NavigationLink { AppSettingsView() } label: {
                    Label(L("应用设置"), systemImage: "gearshape")
                }.labelStyle(PartnerSettingsLabel(color: .gray))
                .accessibilityIdentifier("partner.us.settings")
            }
            Section(L("记录与统计")) {
                NavigationLink { SpecialDaysView() } label: { Label(L("纪念日、生日与提醒"), systemImage: "gift") }
                    .labelStyle(PartnerSettingsLabel(color: .pink))
                NavigationLink { SpendingView() } label: { Label(L("约会与礼物支出"), systemImage: "receipt") }
                    .labelStyle(PartnerSettingsLabel(color: .green))
                NavigationLink { DateStatsView().navigationTitle(L("约会统计")) } label: { Label(L("完整约会统计"), systemImage: "chart.bar.xaxis") }
                    .labelStyle(PartnerSettingsLabel(color: .blue))
            }
            Section(L("回顾与收藏")) {
                NavigationLink { AnnualView() } label: { Label(L("年度恋爱报告"), systemImage: "chart.bar") }
                    .labelStyle(PartnerSettingsLabel(color: .indigo))
                NavigationLink { AchievementsView() } label: { Label(L("恋爱成就"), systemImage: "star") }
                    .labelStyle(PartnerSettingsLabel(color: .orange))
                NavigationLink { JournalsView(capsules: false) } label: {
                    Label {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(L("恋爱日记"))
                            Text(L("那年今日")).font(.caption).foregroundStyle(Color.partnerDetail)
                        }
                    } icon: { Image(systemName: "book.closed") }
                }.labelStyle(PartnerSettingsLabel(color: .brown))
                NavigationLink { JournalsView(capsules: true).environment(workspace.original) } label: { Label(L("时光胶囊"), systemImage: "clock") }
                    .labelStyle(PartnerSettingsLabel(color: .purple))
                NavigationLink { LoveCardView() } label: { Label(L("恋爱统计卡"), systemImage: "heart") }
                    .labelStyle(PartnerSettingsLabel(color: .pink))
            }
        }.listStyle(.insetGrouped).navigationTitle(L("我们"))
        .task(id: account.session?.token) {
            if account.profile == nil { await account.refresh() }
        }
    }
}

struct AppSettingsView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    @State private var editProfile = false
    @State private var status: String?
    @State private var pending: PreparedBackup?
    @State private var showRestore = false
    @State private var importBackup = false
    @State private var backupStage: String?
    @State private var clearScope: ClearScope?
    @State private var clearConfirm = false
    @State private var authenticationBusy = false
    @State private var fileError: String?
    private var diary: Snapshot { store.snapshot }
    private var clearIncludesCalendar: Bool {
        (clearScope == .plans || clearScope == .all) && diary.plans.contains { $0.calendarLink != nil }
    }

    enum ClearScope: String, CaseIterable {
        case dates = "全部约会", plans = "全部约会计划", wishes = "全部想去记录",
             goals = "全部共同愿望", places = "全部地点", special = "全部特殊日",
             journals = "全部日记与时光胶囊", expenses = "全部支出", todos = "全部待办", all = "所有记录与设置"
    }

    var body: some View {
        List {
            Section {
                Link(L("隐私政策"), destination: URL(string: SharedCipher.host + "/privacy")!)
                Link(L("支持"), destination: URL(string: SharedCipher.host + "/support")!)
            }
            accountSection
            Section(L("个性化")) {
                NavigationLink { HomeSummarySettings() } label: { Label(L("编辑首页摘要"), systemImage: "slider.horizontal.3") }
                    .labelStyle(PartnerSettingsLabel(color: .blue))
                NavigationLink { AppearanceSettings() } label: { Label(L("语言与颜色"), systemImage: "paintpalette") }
                    .labelStyle(PartnerSettingsLabel(color: .purple))
                NavigationLink { MoneyPreferences() } label: { Label(L("主币与汇率"), systemImage: "arrow.left.arrow.right") }
                    .labelStyle(PartnerSettingsLabel(color: .green))
            }
            storageSection
            Section {
                NavigationLink { ArchiveSettingsView() } label: {
                    Label(L("封存手帐"), systemImage: "archivebox")
                }.labelStyle(PartnerSettingsLabel(color: .orange))
            }
            #if DEBUG
            Section(L("安装提醒")) {
                Text(L("免费签名到期前建议导出备份。重新运行时使用同一个 Personal Team 和 Bundle ID，不要先删除手机上的 App。"))
                    .font(.footnote).foregroundStyle(.secondary)
            }
            #endif
        }
        .listStyle(.insetGrouped)
        .navigationTitle(L("设置"))
        .sheet(isPresented: $editProfile) { ProfileEditor() }
        .fileImporter(isPresented: $importBackup, allowedContentTypes: [.json]) { result in
            switch result {
            case .success(let url):
                backupStage = L("正在检查备份…")
                Task { @MainActor in
                    defer { backupStage = nil }
                    do {
                        pending = try await store.readBackup(url)
                        showRestore = true
                    } catch { if !(error is CancellationError) { fileError = L(error.localizedDescription) } }
                }
            case .failure(let error):
                if (error as NSError).code != NSUserCancelledError { fileError = L(error.localizedDescription) }
            }
        }
        .alert(L("确认用备份替换当前手帐？"), isPresented: $showRestore) {
            Button(L("取消"), role: .cancel) { pending = nil }
            Button(L("替换当前记录"), role: .destructive) { restore() }
        } message: {
            if let pending {
                let summary = LF("已校验 {0} 次约会、{1} 张照片、{2} 笔支出明细和 {3} 项待办。此操作会替换当前记录，不会合并。还没导出现有记录的话，请先取消并备份。", String(describing: pending.snapshot.dates.count), String(describing: pending.photoCount), String(describing: pending.snapshot.expenses.count), String(describing: pending.snapshot.todos.count))
                let archivalWarning = pending.snapshot.archivedAt == nil ? "" : "\n\n" + L("这份备份已封存。恢复后只可浏览历史，不能编辑。")
                Text(summary + archivalWarning)
            }
        }
        .alert(LF("清除{0}？", clearScope.map { L($0.rawValue) } ?? L("数据")), isPresented: $clearConfirm) {
            Button(L("取消"), role: .cancel) { clearScope = nil }
            if clearIncludesCalendar {
                Button(L("保留日历事件，仅清除手帐"), role: .destructive) { clear(removeCalendarEvents: false) }
                Button(L("清除手帐及已同步的日历事件"), role: .destructive) { clear(removeCalendarEvents: true) }
            } else {
                Button(L("永久清除"), role: .destructive) { clear(removeCalendarEvents: false) }
            }
        } message: {
            let warning = L("无法撤销。系统不会自动保留一份可恢复的副本，请先导出你需要的记录。")
            let calendar = clearIncludesCalendar ? "\n\n" + L("已同步的 Apple 日历事件可保留，也可与手帐计划一起清除。只会删除由本 App 同步的事件。") : ""
            let lock = clearScope == .all && workspace.device.locked ? "\n\n" + L("此操作需要设备身份验证，清除后应用锁仍保持开启。") : ""
            Text(warning + calendar + lock)
        }
        .alert(L("操作结果"), isPresented: Binding(get: { status != nil || fileError != nil },
                                                set: { if !$0 { status = nil; fileError = nil } })) {
            Button(L("好")) { status = nil; fileError = nil }
        } message: { Text(fileError ?? status ?? "") }
    }

    private var accountSection: some View {
        Section(L("私人手帐")) {
            Button { editProfile = true } label: {
                HStack(spacing: 12) {
                    if let id = diary.profile.firstPhoto { DiaryPhoto(id: id, side: 42) }
                    EntryLink(title: L("昵称与头像"), subtitle: diary.profile.relationshipStart()?.diaryDay ?? L("尚未设置恋爱开始日期"), icon: "person.crop.circle")
                }
            }.buttonStyle(.plain)
            DeviceLockButton().disabled(authenticationBusy)
        }
    }

    private var storageSection: some View {
        Section {
            LabeledContent(L("本地照片"), value: LF("{0} 张", String(describing: diary.photoIDs.count)))
            LabeledContent(L("照片占用"), value: ByteCountFormatter.string(fromByteCount: Int64(store.mediaBytes), countStyle: .file))
            NavigationLink {PrivateBackupSettings()} label: {
                Label(L("私人云备份"),systemImage:"lock.icloud")
            }
            DiaryBackupAction(title: "导出本地备份", prominent: false)
                .disabled(backupStage != nil)
            Button(L("从备份恢复"), systemImage:"square.and.arrow.down") {importBackup=true}
                .disabled(backupStage != nil || store.mirrorScope != nil)
            if let backupStage { ProgressView(backupStage) }
            Menu {
                ForEach(ClearScope.allCases, id: \.self) { scope in
                    Button(L(scope.rawValue), role: .destructive) { clearScope = scope; clearConfirm = true }
                }
            } label: { Label(L("清除本地数据…"), systemImage: "trash").foregroundStyle(.red) }
                .disabled(authenticationBusy || store.mirrorScope != nil)
        } header: { Text(L("本地存储与备份")) } footer: {
            Text(L("绑定并启用同步后，双方可查看和编辑加密同步的手帐。礼物开支和时光胶囊不会共享。本地导出的备份未加密，请妥善保管。"))
            if store.mirrorScope != nil {Text(L("绑定期间不能批量清除或从文件覆盖手帐。"))}
        }
    }

    private func verifyOwner(reason: String) async throws -> Bool {
        let context = LAContext()
        var problem: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &problem) else {
            throw DiaryError.invalid("无法验证设备身份。请先在系统设置中启用设备密码、面容或指纹。")
        }
        return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)
    }

    private func authenticationWasCancelled(_ error: any Error) -> Bool {
        guard let code = (error as? LAError)?.code else { return false }
        return code == .userCancel || code == .systemCancel || code == .appCancel
    }

    private func restore() {
        guard let file = pending,store.mirrorScope==nil,workspace.active === store else {pending=nil;return}
        pending = nil
        backupStage = L("正在恢复备份…")
        Task { @MainActor in
            defer { backupStage = nil }
            do {
                try await store.restore(file)
                status = L("备份已恢复。")
            } catch { if !(error is CancellationError) { fileError = L(error.localizedDescription) } }
        }
    }

    private func clear(removeCalendarEvents: Bool) {
        guard let scope = clearScope,!authenticationBusy,store.mirrorScope==nil,workspace.active === store else {clearScope=nil;return}
        clearScope = nil
        authenticationBusy = true
        Task { @MainActor in
            defer { authenticationBusy = false }
            var calendarsRemoved = false
            do {
                if scope == .all && workspace.device.locked {
                    guard try await verifyOwner(reason: L("验证身份后永久清除手帐")) else { return }
                }
                guard workspace.active === store,store.mirrorScope==nil else {return}
                try store.edit { data in
                    let links = removeCalendarEvents && (scope == .all || scope == .plans)
                        ? data.plans.compactMap(\.calendarLink) : []
                    switch scope {
                    case .dates:
                        data.dates.map(\.id).forEach { data.removeDate($0) }
                    case .plans: data.plans.removeAll()
                    case .wishes: data.wishes.removeAll()
                    case .goals: data.goals.removeAll()
                    case .places:
                        guard data.dates.isEmpty && data.wishes.isEmpty && data.plans.allSatisfy({ $0.place == nil }) else {
                            throw DiaryError.invalid("仍有约会、想去记录或计划关联到地点。请先处理这些记录。")
                        }
                        data.places.removeAll()
                    case .special: data.special.removeAll()
                    case .journals: data.journals.removeAll { !$0.isSharedAlbumPhoto && !$0.isSharedSong }
                    case .expenses:
                        data.expenses.removeAll()
                        for i in data.dates.indices { data.dates[i].cost = nil }
                    case .todos: data.todos.removeAll()
                    case .all: data.resetPreservingDeviceLock()
                    }
                    if !links.isEmpty {
                        // Validate the local draft before committing a separate EventKit transaction.
                        try data.validate()
                        try PlanCalendarSync.shared.removeOwned(links)
                        calendarsRemoved = true
                    }
                }
                status = LF("已清除{0}。", L(scope.rawValue))
            } catch where authenticationWasCancelled(error) { }
            catch {
                let message = L(error.localizedDescription)
                fileError = calendarsRemoved
                    ? L("日历事件已删除，但手帐未能清除。请重试并选择保留日历事件。") + "\n" + message
                    : message
            }
        }
    }

}

struct DeviceLockButton:View {
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(\.scenePhase) private var phase
    @State private var busy=false
    @State private var attempt=UUID()
    @State private var issue:String?

    var body:some View {
        Button(L(workspace.device.locked ? "关闭应用锁" : "开启应用锁"),systemImage:"lock.shield",action:change)
            .disabled(busy)
            .onChange(of:phase){ _,value in if value == .background {attempt=UUID()} }
            .alert(L("无法完成操作"),isPresented:Binding(get:{issue != nil},set:{if !$0 {issue=nil}})) {
                Button(L("好"),role:.cancel){issue=nil}
            } message:{Text(issue ?? "")}
    }

    private func change() {
        guard !busy else {return}
        busy=true
        let desired = !workspace.device.locked
        let id=UUID()
        attempt=id
        Task { @MainActor in
            defer {busy=false}
            do {
                let context=LAContext()
                let reason=L(desired ? "确认开启手帐应用锁" : "确认关闭手帐应用锁")
                guard try await context.evaluatePolicy(.deviceOwnerAuthentication,localizedReason:reason),
                      id==attempt,phase != .background else {return}
                try workspace.device.setLockAfterVerification(desired)
            } catch {
                let quiet:[LAError.Code]=[.userCancel,.systemCancel,.appCancel]
                if id==attempt,(error as? LAError).map({!quiet.contains($0.code)}) ?? true {issue=L(error.localizedDescription)}
            }
        }
    }
}

struct ArchiveSettingsView: View {
    @Environment(DiaryStore.self) private var store
    @State private var confirm = false

    var body: some View {
        List {
            Section {
                Text(L("封存后只浏览以前的约会、照片和开支。不再新增、编辑或删除记录，也不再发送提醒。旧数据不会删除。"))
                DiaryBackupAction(title: "先导出备份")
            } footer: { Text(L("导出不会触发封存。封存后 App 内没有解除入口。")) }
            Section {
                Button(L("继续封存…"), role: .destructive) { confirm = true }
            }
        }
        .navigationTitle(L("封存手帐"))
        .confirmationDialog(L("确定封存这本手帐？"), isPresented: $confirm, titleVisibility: .visible) {
            Button(L("确认封存"), role: .destructive) {
                do { try store.edit { try $0.archive() } }
                catch { store.report(error) }
            }
            Button(L("取消"), role: .cancel) {}
        } message: {
            Text(L("封存后只保留约会历史的浏览，不能再恢复为可编辑手帐。"))
        }
    }
}

private struct DiaryBackupAction: View {
    @Environment(DiaryStore.self) private var store
    let title: String
    var prominent = true
    @State private var chooseFormat = false
    @State private var preparing = false
    @State private var prepared: BackupExport?
    @State private var didPick = false
    @State private var didExport = false

    var body: some View {
        Group {
            if preparing { ProgressView(L("正在准备备份…")) }
            else if prominent { button.modifier(PartnerProminent()) }
            else { button }
        }
        .confirmationDialog(L("选择备份格式"), isPresented: $chooseFormat, titleVisibility: .visible) {
            Button(L("iPhone 完整备份")) { prepare(.ios) }
            Button(L("安卓兼容备份")) { prepare(.android) }
            Button(L("取消"), role: .cancel) {}
        } message: {
            Text(L("安卓预览版请选兼容备份。两种备份都未加密。"))
        }
        .sheet(item: $prepared, onDismiss: { didExport = didPick; didPick = false }) { file in
            BackupSavePicker(file: file.file) { success in didPick = success; prepared = nil }
        }
        .alert(L("备份已导出。"), isPresented: $didExport) { Button(L("好"), role: .cancel) {} }
    }

    private var button: some View {
        Button(L(title), systemImage: "square.and.arrow.up") { chooseFormat = true }
    }

    private func prepare(_ flavor: BackupFlavor) {
        preparing = true
        Task { @MainActor in
            defer { preparing = false }
            do { prepared = try await store.exportBackup(flavor: flavor) }
            catch { if !(error is CancellationError) { store.report(error) } }
        }
    }
}

private struct BackupSavePicker: UIViewControllerRepresentable {
    let file: URL
    let finished: @MainActor (Bool) -> Void

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forExporting: [file], asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: UIDocumentPickerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(finished: finished) }

    @MainActor final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let finished: @MainActor (Bool) -> Void
        init(finished: @escaping @MainActor (Bool) -> Void) { self.finished = finished }

        nonisolated func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            let didSave = !urls.isEmpty
            Task { @MainActor in finished(didSave) }
        }

        nonisolated func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            Task { @MainActor in finished(false) }
        }
    }
}

struct ArchiveHistoryView: View {
    @Environment(DiaryStore.self) private var store

    var body: some View {
        List {
            Section {
                Label(L("手帐已封存"), systemImage: "archivebox.fill").font(.headline)
                if let archived = store.snapshot.archivedAt {
                    Text(LF("封存于 {0} · 仅浏览", archived.diaryDay)).foregroundStyle(.secondary)
                }
            }
            Section(L("约会历史")) {
                if store.snapshot.dates.isEmpty {
                    Text(L("还没有约会记录")).foregroundStyle(.secondary)
                }
                ForEach(store.snapshot.orderedDates) { item in
                    NavigationLink { DateDetail(id: item.id) } label: { DateRow(item: item) }
                }
            }
            Section {
                NavigationLink {AccountCenterView()} label:{Label(L("账户"),systemImage:"person.crop.circle")}
                DeviceLockButton()
                Link(L("隐私政策"),destination:URL(string:SharedCipher.host + "/privacy")!)
                DiaryBackupAction(title: "导出完整备份")
                NavigationLink {PrivateBackupSettings()} label: {
                    Label(L("私人云备份"),systemImage:"lock.icloud")
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(L("约会历史"))
    }
}

struct ProfileEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var profile = Profile()
    @State private var first = PhotoDraft()
    @State private var second = PhotoDraft()
    @State private var loaded = false
    @State private var errorText: String?

    var body: some View {
        NavigationStack {
            Form {
                Section(L("我")) {
                    TextField(L("我的昵称"), text: $profile.first)
                    PhotoEditor(value: $first, limit: 1, label: "选一张头像")
                }
                Section(L("另一半")) {
                    TextField(L("另一半的昵称"), text: $profile.second)
                    PhotoEditor(value: $second, limit: 1, label: "选一张头像")
                }
                Section(L("恋爱开始日期")) {
                    Toggle(L("记录恋爱开始日期"), isOn: Binding(get: { profile.start != nil }, set: { profile.setRelationshipStart($0 ? .now : nil) }))
                    if profile.start != nil {
                        DatePicker(L("恋爱开始日"), selection: Binding(get: { min(profile.relationshipStart() ?? .now, .now) }, set: { profile.setRelationshipStart($0) }), in: ...Date.now, displayedComponents: .date)
                    }
                }
                if let errorText { Text(errorText).foregroundStyle(.red) }
            }.animation(reduced ? nil : .smooth(duration: 0.23), value: profile.start != nil)
                .navigationTitle(L("编辑恋爱资料")).navigationBarTitleDisplayMode(.inline)
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: !loaded || first.importing || second.importing) }
        }.onAppear {
            guard !loaded else { return }
            loaded = true; profile = store.snapshot.profile
            first = PhotoDraft([profile.firstPhoto].compactMap { $0 })
            second = PhotoDraft([profile.secondPhoto].compactMap { $0 })
        }
    }

    private func save() {
        do {
            try store.edit(media: first.data.merging(second.data) { current, _ in current }) { data in
                data.profile.first = profile.first.clean
                data.profile.second = profile.second.clean
                data.profile.firstPhoto = first.ids.first
                data.profile.secondPhoto = second.ids.first
                data.profile.startLocalDate = profile.startLocalDate
                data.profile.start = profile.start
            }
            dismiss()
        } catch { errorText = L(error.localizedDescription) }
    }
}

struct SpecialDaysView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.scenePhase) private var scene
    @Environment(\.openURL) private var openURL
    @State private var noticeStatus: UNAuthorizationStatus?
    @State private var edit: SpecialDay?
    @State private var remove: SpecialDay?
    @State private var confirm = false

    var body: some View {
        List {
            if let start = store.snapshot.profile.relationshipStart() {
                Section {
                    TimelineView(.periodic(from: .now, by: 60)) { context in
                        let next = DiaryCalendar.nextRelationshipAnniversary(start, from: context.date)
                        EntryLink(title: L("恋爱纪念日"), subtitle: next?.diaryDay ?? "", icon: "heart.circle")
                    }
                    if noticeStatus == .notDetermined {
                        Button(L("开启纪念日通知"), systemImage: "bell") {
                            Task { @MainActor in
                                do {
                                    _ = try await AnniversaryAlerts.request()
                                    await updateNoticeStatus()
                                    store.syncLocalAlerts()
                                } catch { store.report(error) }
                            }
                        }
                    } else if noticeStatus == .denied, let url = URL(string: UIApplication.openSettingsURLString) {
                        Button(L("前往系统设置管理通知"), systemImage: "bell.slash") { openURL(url) }
                    }
                } footer: {
                    Text(L("系统通知已开启时，也会提醒恋爱周年纪念日。"))
                }
            }
            Section {
                if store.snapshot.special.isEmpty { Text(L("添加一个生日或纪念日。")).foregroundStyle(.secondary) }
                ForEach(store.snapshot.special.sorted { ($0.date, $0.title) < ($1.date, $1.title) }) { day in
                    Button { edit = day } label: {
                        let next = DiaryCalendar.next(day.date, yearly: day.yearly, from: .now)
                        EntryLink(title: day.title, subtitle: next?.diaryDay ?? LF("已过去 · {0}", day.date.diaryDay), icon: day.remind ? "bell" : "gift")
                    }.buttonStyle(.plain)
                    .swipeActions { Button(L("删除"), role: .destructive) { remove = day; confirm = true } }
                }
            } footer: {
                Text(L("提醒在本机当天上午 9:00 发出，不显示私人标题。2 月 29 日在非闰年按 2 月 28 日处理，这类提醒请每年打开 App 更新。"))
            }
        }
        .navigationTitle(L("特别的日子"))
        .task(id: scene) {
            if scene == .active { await updateNoticeStatus() }
        }
        .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("添加"), systemImage: "plus") { edit = SpecialDay() } } }
        .sheet(item: $edit) { SpecialDayEditor(initial: $0) }
        .confirmationDialog(L("删除这个特别的日子？"), isPresented: $confirm, titleVisibility: .visible) {
            Button(L("删除"), role: .destructive) { delete() }
        }
    }

    @MainActor private func updateNoticeStatus() async {
        noticeStatus = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    private func delete() {
        guard let remove else { return }
        do {
            try store.edit { $0.special.removeAll { $0.id == remove.id } }
            Task { @MainActor in
                store.syncLocalAlerts()
            }
        } catch { store.report(error) }
    }
}

struct SpecialDayEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State var initial: SpecialDay
    @State private var saving = false
    @State private var warning: String?
    var body: some View {
        NavigationStack {
            Form {
                TextField(L("名称，例如生日或周年纪念"), text: $initial.title)
                DatePicker(L("日期"), selection: $initial.date, displayedComponents: .date)
                Toggle(L("每年重复"), isOn: $initial.yearly)
                Toggle(L("当天上午提醒"), isOn: $initial.remind)
                if let warning { Text(warning).foregroundStyle(.red) }
            }.navigationTitle(L("编辑特别日期")).navigationBarTitleDisplayMode(.inline)
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: saving || initial.title.clean.isEmpty) }
        }
    }

    private func save() {
        guard !saving else {return}
        saving = true
        Task { @MainActor in
            defer { saving = false }
            do {
                var day = initial
                day.title = day.title.clean
                if store.snapshot.special.first(where: { $0.id == day.id })?.date != day.date { day.localDate = nil }
                if day.remind {
                    let authorized = try await AnniversaryAlerts.request()
                    guard authorized else {
                        initial.remind = false
                        warning = L("系统未授予通知权限。你仍可保存日期，也可去系统设置开启通知。")
                        return
                    }
                }
                try store.edit { $0.put(day, in: \.special) }
                store.syncLocalAlerts()
                dismiss()
            } catch { warning = L(error.localizedDescription) }
        }
    }
}


private struct PrivateBackupSettings:View {
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var account:PartnerAccount
    @Environment(\.scenePhase) private var phase
    @State private var proposed=""
    @State private var recovery=""
    @State private var preview:PrivateCloudBackup.Preview?
    @State private var confirming=false
    @State private var issue=""
    @State private var operation:Task<Void,Never>?
    private var cloud:PrivateCloudBackup {workspace.privateCloud}

    var body:some View {
        Form {
            if SyncPilotWire.contactPreferredOrigin==nil {
                Section {Label(L("此版本尚未接入私人云备份服务。"),systemImage:"icloud.slash")}
            } else if let session=account.session,let number=account.profile?.accountNumber {
                controls(session,number)
            } else {
                Section {
                    if let session=account.session,cloud.enabled {
                        Text(summary)
                        Button(L("暂停自动备份")) {
                            do {try cloud.pause(session:session,account:account);issue=""} catch {failed(error)}
                        }
                    }
                    if account.loading {ProgressView()}
                    NavigationLink {AccountCenterView()} label:{Label(L("注册或登录"),systemImage:"person.circle")}
                    if account.session != nil {Button(L("重试")) {Task {await account.refresh()}}}
                }
            }
            if operation != nil {ProgressView(L("正在检查备份…"))}
            if !issue.isEmpty {Text(issue).font(.footnote)}
            Section {
                Text(L("仅备份本机私人手帐、礼物、时光胶囊、照片和已保存的个人足迹。不会开启定位，也不会向另一半分享。"))
                Text(L("每个账号保留一份加密的 iPhone 备份。恢复需要本人登录和恢复密钥，密钥丢失后无法恢复。"))
                Text(L("应用解锁并在前台时自动备份。重新登录后须再次开启。暂停不会删除云端副本。"))
                Text(L("删除账号后，云端仍保留加密的私人备份，但无法再通过原账号恢复。"))
            }.font(.footnote).foregroundStyle(.secondary)
        }
        .navigationTitle(L("私人云备份"))
        .allowsHitTesting(phase == .active)
        .opacity(phase == .active ? 1:0)
        .accessibilityHidden(phase != .active)
        .task(id:account.session?.token) {
            if SyncPilotWire.contactPreferredOrigin != nil,account.profile==nil {await account.refresh()}
        }
        .onChange(of:phase) {_,value in if value == .background {clear()}}
        .onChange(of:account.session) {_,_ in clear()}
        .onDisappear {clear()}
        .alert(L("确认用备份替换当前手帐？"),isPresented:$confirming) {
            Button(L("取消"),role:.cancel) {preview=nil}
            Button(L("替换当前记录"),role:.destructive) {restore()}
        } message:{
            if let preview {
                let summary=LF("此操作会替换本机私人手帐，不会合并。备份含 {0} 篇日记、{1} 张照片和 {2} 组足迹。请先导出现有记录。",
                    String(preview.diary.snapshot.journals.count),String(preview.diary.photoCount),String(preview.points.count))
                let warning=preview.diary.snapshot.archivedAt==nil ? "" : "\n\n"+L("这份备份已封存。恢复后只可浏览历史，不能编辑。")
                Text(summary+warning)
            }
        }
    }

    @ViewBuilder private func controls(_ session:PartnerAccount.Session,_ number:String) -> some View {
        Section {
            Label(LF("伴侣 ID：{0}",number),systemImage:"person.crop.circle")
            Text(summary)
            if let date=cloud.lastSaved {LabeledContent(L("上次备份"),value:date.formatted(date:.abbreviated,time:.shortened))}
            if cloud.enabled {
                Button(L("立即备份")) {cloud.request()}.disabled(cloud.state == .working)
                Button(L("暂停自动备份")) {
                    do {try cloud.pause(session:session,account:account);issue=""} catch {failed(error)}
                }
            } else if proposed.isEmpty {
                Button(L("设置自动备份")) {
                    do {proposed=try cloud.proposedKey(session,number:number);recovery="";issue=""} catch {failed(error)}
                }.disabled(operation != nil)
            }
        }
        if !proposed.isEmpty {
            Section(L("恢复密钥")) {
                Text(proposed).font(.system(.footnote,design:.monospaced)).textSelection(.enabled).privacySensitive()
                Text(L("请将这 64 位密钥单独抄存。不要发给他人，也不要保存在共同手帐里。")).font(.footnote)
                Button(L("我已保存密钥，开启自动备份")) {
                    do {
                        try cloud.enable(proposed,number:number,session:session,account:account,workspace:workspace)
                        proposed="";issue=""
                    } catch {failed(error)}
                }
                Button(L("取消"),role:.cancel) {proposed=""}
            }
        } else if !cloud.enabled,workspace.original.snapshot.archivedAt==nil {
            Section(L("从云端恢复")) {
                SecureField(L("恢复密钥"),text:$recovery)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().privacySensitive()
                Button(L("下载并检查备份")) {
                    download(session,number)
                }.disabled(operation != nil || recovery.trimmingCharacters(in:.whitespacesAndNewlines).utf8.count != 64)
            }
        }
    }
    private var summary:String {
        switch cloud.state {
        case .off: return L("自动备份未开启")
        case .waiting: return L("等待备份")
        case .working: return L("正在加密备份…")
        case .saved: return L("私人手帐已备份")
        case .retry: return L("连接不稳定，稍后重试。")
        case .conflict: return L("云端已有不同备份，未覆盖。请暂停自动备份，用原密钥检查云端副本。")
        case .tooLarge: return L("加密备份超过 64 MiB，云端副本未更改。")
        case .failed: return L("无法完成私人云备份，请检查账号和网络后重试。")
        }
    }
    private func failed(_ error:Error) {
        if (error as? PrivateTracks.Failure) == .conflict {
            issue=L("本机已有不同的足迹，已停止恢复。")
        } else if (error as? SyncPilotWire.Problem)?.status==404 || (error as? PrivateArchive.Failure) == .invalid {
            issue=L("找不到对应的备份，请检查账号和恢复密钥。")
        } else {issue=L("无法完成私人云备份，请检查账号和网络后重试。")}
    }
    private func download(_ session:PartnerAccount.Session,_ number:String) {
        guard operation==nil else {return}
        let secret=recovery.trimmingCharacters(in:.whitespacesAndNewlines)
        recovery="";issue=""
        operation=Task {
            defer {if !Task.isCancelled {operation=nil}}
            do {
                let checked=try await cloud.preview(secret,number:number,session:session,account:account,workspace:workspace)
                try Task.checkCancellation()
                preview=checked;confirming=true
            } catch {if !Task.isCancelled {failed(error)}}
        }
    }
    private func restore() {
        guard let preview,operation==nil else {return}
        self.preview=nil
        operation=Task {
            defer {if !Task.isCancelled {operation=nil}}
            do {
                try await cloud.restore(preview,account:account,workspace:workspace)
                if !Task.isCancelled {issue=L("已恢复私人手帐，自动备份仍处于关闭状态。")}
            } catch {if !Task.isCancelled {failed(error)}}
        }
    }
    private func clear() {
        operation?.cancel();operation=nil
        proposed="";recovery="";preview=nil;confirming=false;issue=""
    }
}
