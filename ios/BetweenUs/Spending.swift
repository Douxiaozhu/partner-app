import AVFoundation
import SwiftUI
import UIKit

struct DateSpendingSection: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    let entry: DateEntry
    @State private var editing: Expense?

    var body: some View {
        let archived = store.snapshot.archivedAt != nil
        let entries = store.snapshot.spending(kind: .date, dateID: entry.id)
        let totals = SpendingMath.totals(entries.map(\.expense))
        let conversion = SpendingConversion(entries, base: workspace.original.snapshot.profile.reportingCurrency)
        Section {
            if entries.count > 0 { ConversionSummary(summary: conversion) }
            ForEach(totals) { total in
                LabeledContent(LF("合计（{0}）", String(describing: total.currency)), value: total.amount.formatted(.currency(code: total.currency)))
            }
            ForEach(entries) { line in
                if line.legacy || archived { ExpenseRow(expense: line.expense, legacy: line.legacy) }
                else {
                    Button { editing = line.expense } label: { ExpenseRow(expense: line.expense) }.buttonStyle(.plain)
                }
            }
            if entry.noExpense == true {
                Label(L("本次无开支"), systemImage: "checkmark.circle.fill")
                    .foregroundStyle(.secondary)
            }
            if !archived {
                Button(L("添加一笔约会支出"), systemImage: "plus.circle") {
                    editing = Expense(kind: .date, currency: workspace.original.snapshot.profile.reportingCurrency, date: entry.when, dateID: entry.id, category: "餐饮")
                }
                if entry.noExpense == true {
                    Button(L("撤销无开支标记"), systemImage: "arrow.uturn.backward") { markNoExpense(false) }
                } else if !store.snapshot.hasDateExpense(entry.id) && (entry.endsAt ?? entry.when) <= Date.now {
                    Button(L("本次无开支"), systemImage: "checkmark.circle") { markNoExpense(true) }
                }
            }
        } header: { Text(L("这次约会的支出")) } footer: {
            if !archived && entry.cost != nil {
                Text(L("旧版金额仍计入合计。若要改成逐笔明细，请先在约会「编辑」里关闭旧版金额，再补录分项，避免重复计算。"))
            }
        }
        .sheet(item: $editing) { ExpenseEditor(initial: $0) }
    }

    private func markNoExpense(_ value: Bool) {
        do { try store.edit { try $0.setNoDateExpense(entry.id, noExpense: value) } }
        catch { store.report(error) }
    }
}

struct PendingExpensesView: View {
    @Environment(DiaryStore.self) private var store

    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { timeline in
            let dates = store.snapshot.pendingDateExpenses(now: timeline.date)
            if dates.isEmpty {
                ContentUnavailableView(L("没有待补开支"), systemImage: "checkmark.circle")
            } else {
                List { PendingDateExpensesSection(entries: dates) }
            }
        }
        .navigationTitle(L("待补开支"))
    }
}

private struct PendingDateExpensesSection: View {
    let entries: [DateEntry]

    var body: some View {
        if !entries.isEmpty {
            Section(L("待补开支")) {
                ForEach(entries) { entry in
                    NavigationLink { DateDetail(id: entry.id) } label: {
                        EntryLink(title: entry.title, subtitle: (entry.endsAt ?? entry.when).diaryStamp, icon: "receipt")
                    }
                }
            }
        }
    }
}

struct SpendingView: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    @State private var kind: ExpenseKind?
    @State private var monthOnly = false
    @State private var editing: Expense?
    @State private var updating = false
    @State private var status: String?

    var body: some View {
        let month = DiaryCalendar.calendar.dateInterval(of: .month, for: .now)
        let dates = kind == .gift ? [] : store.snapshot.spending(kind: .date)
        let gifts = kind == .date ? [] : workspace.original.snapshot.spending(kind: .gift)
        let entries = (dates + gifts).sorted { $0.expense.date > $1.expense.date }.filter { line in
            !monthOnly || (month.map { line.expense.date >= $0.start && line.expense.date < $0.end } ?? false)
        }
        let totals = SpendingMath.totals(entries.map(\.expense))
        let conversion = SpendingConversion(entries, base: workspace.original.snapshot.profile.reportingCurrency)
        let archived = store.snapshot.archivedAt != nil
        TimelineView(.periodic(from: .now, by: 60)) { timeline in
            List {
                if !archived {
                    let outstanding = store.snapshot.pendingDateExpenses(now: timeline.date)
                    Section {
                        NavigationLink { PendingExpensesView() } label: {
                            EntryLink(title: L("待补开支"), subtitle: outstanding.isEmpty
                                      ? L("没有待补开支") : LF("{0} 次约会待补", outstanding.count.formatted()),
                                      icon: "receipt")
                        }
                    }
                }
                if !entries.isEmpty {
                    Section {
                        ConversionSummary(summary: conversion)
                        let retryable = entries.filter { line in
                            let e = line.expense
                            return FXMath.needsLookup(e.exchange, currency: e.currency, base: conversion.base,
                                                      day: e.rateDay(), now: timeline.date)
                        }
                        if !archived && !retryable.isEmpty {
                            Button(L(updating ? "正在查询汇率…" : "补查历史汇率"), systemImage: "arrow.clockwise") {
                                updating = true
                                Task { @MainActor in
                                    defer { updating = false }
                                    let currentBase={workspace.original.snapshot.profile.reportingCurrency}
                                    let dateFailures=await store.updateRates(retryable.filter{$0.expense.kind == .date},base:conversion.base,currentBase:currentBase)
                                    let giftFailures=await workspace.original.updateRates(retryable.filter{$0.expense.kind == .gift},base:conversion.base,currentBase:currentBase)
                                    let failures = dateFailures + giftFailures
                                    status = failures == 0 ? L("本批汇率已查询。") : LF("有 {0} 笔暂时无法换算。", "\(failures)")
                                }
                            }.disabled(updating)
                        }
                        if let status { Text(status).font(.footnote).foregroundStyle(.secondary) }
                    } header: { Text(L("主币统计")) } footer: {
                        Text(L("仅合计已换算金额。汇率来自欧洲央行参考价，不代表实际结算金额。"))
                    }
                }
                Section {
                    Picker(L("账本"), selection: $kind) {
                        Text(L("全部")).tag(nil as ExpenseKind?)
                        ForEach(ExpenseKind.allCases) { Text(L($0.rawValue)).tag(Optional($0)) }
                    }.pickerStyle(.segmented)
                    Toggle(L("仅显示本月"), isOn: $monthOnly)
                }
                Section {
                    if totals.isEmpty { Text(L("这里还没有支出。")).foregroundStyle(.secondary) }
                    ForEach(totals) { total in
                        LabeledContent(total.currency, value: total.amount.formatted(.currency(code: total.currency)))
                    }
                } header: { Text(L("支出合计")) } footer: { Text(L("每种货币分别计算，不自动换汇。")) }
                Section(L("明细")) {
                    ForEach(entries) { line in
                        if line.expense.kind == .date, let id = line.expense.dateID {
                            NavigationLink { DateDetail(id: id) } label: { ExpenseRow(expense: line.expense, legacy: line.legacy) }
                        } else if line.expense.kind == .gift {
                            NavigationLink { GiftDetail(id:line.expense.id) } label: {
                                ExpenseRow(expense:line.expense).environment(workspace.original)
                            }
                        } else {
                            ExpenseRow(expense: line.expense)
                        }
                    }
                }
            }
        }
        .navigationTitle(L("支出记录"))
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                if !archived {
                    Button(L("记一笔礼物"), systemImage: "gift") {
                        editing = Expense(kind: .gift, currency: workspace.original.snapshot.profile.reportingCurrency, category: "礼物")
                    }
                }
            }
        }
        .sheet(item: $editing) { ExpenseEditor(initial: $0) }
    }
}

struct ExpenseRow: View {
    @Environment(DiaryWorkspace.self) private var workspace
    let expense: Expense
    var legacy = false

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            if let photo = expense.photos?.first {
                DiaryPhoto(id: photo, side: 40).accessibilityHidden(true)
            } else {
                Image(systemName: expense.kind.icon).foregroundStyle(.tint).accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(legacy ? L(SpendingLine.legacyTitleKey) : expense.title).font(.body.weight(.medium))
                Text("\(expense.date.diaryDay) · \(legacy ? L("旧版约会") : L(expense.category))")
                    .font(.caption).foregroundStyle(.secondary)
                if let quote=expense.exchange,quote.from==expense.currency,quote.to==workspace.original.snapshot.profile.reportingCurrency {
                    let converted = (expense.amount * quote.rate).formatted(.currency(code: quote.to))
                    Text(LF("约 {0} · 汇率日期 {1}", converted, quote.observed))
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
            Spacer()
            Text(expense.amount.formatted(.currency(code: expense.currency)))
                .font(.subheadline.monospacedDigit())
        }
        .accessibilityElement(children: .combine)
    }
}

private struct GiftDetail: View {
    @Environment(DiaryWorkspace.self) private var workspace
    private var store: DiaryStore { workspace.original }
    @State private var editing: Expense?
    let id: UUID

    var body: some View {
        Group {
            if let item = store.snapshot.expenses.first(where: { $0.id == id && $0.kind == .gift }) {
                List {
                    Section {
                        ExpenseRow(expense:item).environment(store)
                        if !item.note.isEmpty { Text(item.note).foregroundStyle(.secondary) }
                    }
                    if let ids = item.photos, !ids.isEmpty {
                        Section(L("礼物照片")) { PhotoStrip(ids: ids).environment(store) }
                    }
                }
                .navigationTitle(item.title)
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        if store.snapshot.archivedAt == nil {
                            Button(L("编辑礼物")) { editing = item }
                        }
                    }
                }
            } else {
                ContentUnavailableView(L("已删除这笔礼物支出"), systemImage: "gift")
            }
        }
        .sheet(item: $editing) { ExpenseEditor(initial: $0) }
    }
}

struct ExpenseEditor: View {
    @Environment(DiaryStore.self) private var activeStore
    @Environment(DiaryWorkspace.self) private var workspace
    private var store: DiaryStore { gift ? workspace.original : activeStore }
    @Environment(\.dismiss) private var dismiss
    @State private var item: Expense
    @State private var amount: String
    @State private var photos: PhotoDraft
    @State private var validation: String?
    @State private var status: String?
    @State private var askDelete = false
    @State private var showingCamera = false
    @State private var cameraBusy = false
    private let photoLimit = 12

    init(initial: Expense) {
        _item = State(initialValue: initial)
        _photos = State(initialValue: PhotoDraft(initial.photos ?? []))
        let separator = Locale.current.decimalSeparator ?? "."
        let value = NSDecimalNumber(decimal: initial.amount).stringValue
        _amount = State(initialValue: initial.amount > 0 ? value.replacingOccurrences(of: ".", with: separator) : "")
    }

    private var exists: Bool { store.snapshot.expenses.contains { $0.id == item.id } }
    private var gift: Bool { item.kind == .gift }
    private var cannotSave: Bool {
        store.snapshot.archivedAt != nil || item.title.clean.isEmpty || amount.clean.isEmpty || photos.importing || cameraBusy
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(L(gift ? "礼物" : "约会支出")) {
                    TextField(L(gift ? "礼物名称" : "项目，例如晚餐"), text: $item.title)
                    DatePicker(L("支出日期"), selection: $item.date, in: ...Date.now, displayedComponents: .date)
                    if !gift {
                        Picker(L("类别"), selection: $item.category) {
                            ForEach(Expense.dateCategories, id: \.self) { Text(L($0)).tag($0) }
                        }
                    }
                }
                Section {
                    TextField(L("金额"), text: $amount).keyboardType(.decimalPad)
                    CurrencyMenu(code: $item.currency)
                    TextField(L(gift ? "送给谁、场合或备注（可选）" : "备注（可选）"), text: $item.note, axis: .vertical)
                } footer: { Text(L("金额不输入千位分隔符。不同货币不会合并计算。")) }
                if gift {
                    Section(L("礼物照片")) {
                        PhotoEditor(value: $photos, limit: photoLimit, label: "从相册选图", allowsCamera: false)
                            .environment(store)
                        Button(L("拍照"), systemImage: "camera") { openCamera() }
                            .disabled(cameraBusy || photos.importing || photos.ids.count >= photoLimit)
                    }
                }
                if let validation { Section { Text(validation).foregroundStyle(.red) } }
                if let status { Section { Text(status).foregroundStyle(.secondary) } }
                if !gift && !exists {
                    Section {
                        Button(L("保存并记下一笔"), systemImage: "plus.circle") { save(continueEditing: true) }
                            .disabled(cannotSave)
                    }
                }
                if exists && store.snapshot.archivedAt == nil { Section { Button(L("删除这笔支出"), role: .destructive) { askDelete = true } } }
            }
            .navigationTitle(L(exists ? "编辑支出" : (gift ? "记录礼物支出" : "记录约会支出")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { EditorActions(save: { save() }, cancel: { dismiss() }, disabled: cannotSave) }
            .fullScreenCover(isPresented: $showingCamera) {
                GiftCamera { result in
                    showingCamera = false
                    switch result {
                    case .photo(let image): receivePhoto(image)
                    case .cancelled: break
                    case .failed: validation = L("无法读取拍摄的照片。")
                    }
                }.ignoresSafeArea()
            }
            .confirmationDialog(L("删除这笔支出？"), isPresented: $askDelete, titleVisibility: .visible) {
                Button(L("删除支出"), role: .destructive) {
                    do { try store.edit { $0.expenses.removeAll { $0.id == item.id } }; dismiss() }
                    catch { validation = L(error.localizedDescription) }
                }
            }
        }
    }

    private func openCamera() {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            validation = L("此设备没有可用的相机，请从相册选图。")
            return
        }
        cameraBusy = true
        Task { @MainActor in
            defer { cameraBusy = false }
            let allowed: Bool
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: allowed = true
            case .notDetermined: allowed = await AVCaptureDevice.requestAccess(for: .video)
            default: allowed = false
            }
            if allowed { showingCamera = true }
            else { validation = L("相机权限未开启，请从相册选图或在系统设置中允许相机访问。") }
        }
    }

    private func receivePhoto(_ photo:UIImage) {
        guard !photos.importing,photos.ids.count<photoLimit else {return}
        photos.importing=true
        Task { @MainActor in
            defer {photos.importing=false}
            guard let jpeg=await CapturedPhotoJPEG.convert(photo) else {
                validation=L("无法读取拍摄的照片。");return
            }
            guard !Task.isCancelled else {return}
            photos.insert(jpeg,limit:photoLimit)
            validation=nil
        }
    }

    private func save(continueEditing: Bool = false) {
        guard !cannotSave else { return }
        guard let parsed = SpendingMath.parse(amount, appLocale: AppCopy.current.locale) else {
            validation = L("请输入大于 0 的有效金额，最多 4 位小数。")
            return
        }
        var entry = item
        entry.title = entry.title.clean
        entry.amount = parsed
        entry.currency = entry.currency.clean.uppercased()
        guard SpendingMath.validCurrency(entry.currency) else {
            validation = L("货币代码需要三个英文字母，例如 CNY。")
            return
        }
        if let original = store.snapshot.expenses.first(where: { $0.id == entry.id }), original.date == entry.date {
            entry.fxDay = original.rateDay()
        } else { entry.fxDay = FXMath.day(entry.date) }
        if entry.exchange?.matches(currency: entry.currency, base: workspace.original.snapshot.profile.reportingCurrency, day: entry.rateDay()) != true {
            entry.exchange = nil
        }
        if gift { entry.photos = photos.ids.isEmpty ? nil : photos.ids }
        do {
            try store.edit(media: gift ? photos.data : [:]) { $0.put(entry, in: \.expenses) }
            store.autoPrice(entry.id,preferences:workspace.original)
            if continueEditing && !gift {
                item = Expense(kind: .date, currency: entry.currency, date: entry.date,
                               dateID: entry.dateID, category: entry.category)
                amount = ""
                validation = nil
                status = L("已保存这笔开支。")
            } else { dismiss() }
        } catch { validation = L(error.localizedDescription) }
    }
}



enum GiftCameraResult {
    case photo(UIImage), cancelled, failed
}

struct GiftCamera: UIViewControllerRepresentable {
    let finish: (GiftCameraResult) -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            return UIHostingController(rootView: ContentUnavailableView {
                Label(L("此设备没有可用的相机，请从相册选图。"), systemImage: "camera")
            } description: {
                EmptyView()
            } actions: {
                Button(L("关闭")) { finish(.cancelled) }
            })
        }
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.cameraCaptureMode = .photo
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(finish: finish) }

    final class Coordinator: NSObject, UINavigationControllerDelegate, UIImagePickerControllerDelegate {
        let finish: (GiftCameraResult) -> Void
        init(finish: @escaping (GiftCameraResult) -> Void) { self.finish = finish }
        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { finish(.cancelled) }
        func imagePickerController(_ picker: UIImagePickerController,
                                   didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            guard let image = info[.originalImage] as? UIImage else { finish(.failed); return }
            finish(.photo(image))
        }
    }
}

struct ConversionSummary: View {
    let summary: SpendingConversion
    var body: some View {
        if summary.included > 0 {
            LabeledContent(L("主币估算"), value: summary.amount.formatted(.currency(code: summary.base)))
        }
        if summary.missing > 0 {
            Text(LF("{0} 笔未换算，不计入主币合计。", "\(summary.missing)"))
                .font(.footnote).foregroundStyle(.secondary)
        }
    }
}
