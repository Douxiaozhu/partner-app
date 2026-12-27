import SwiftUI
import MapKit

private extension Place {
    var wishlistAddress: String? { [streetAddress ?? "", city].map(\.clean).first { !$0.isEmpty } }
}

func planCountdownText(from now: Date, to target: Date) -> String {
    guard let remaining = PlanCountdown(from: now, to: target) else { return L("原定时间已过") }
    let locale = AppCopy.current.locale
    let hours = remaining.hours.formatted(.number.locale(locale))
    let minutes = remaining.minutes.formatted(.number.locale(locale))
    if remaining.days > 0 {
        return LF("还有 {0} 天 {1} 小时 {2} 分钟", remaining.days.formatted(.number.locale(locale)), hours, minutes)
    }
    return LF("还有 {0} 小时 {1} 分钟", hours, minutes)
}

struct PlansView: View {
    enum Page: String, CaseIterable, Identifiable {
        case dates = "约会", places = "想去", goals = "愿望", todos = "待办"
        var id: String { rawValue }
    }
    @Environment(DiaryStore.self) private var store
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var page: Page
    init(initial: Page = .dates) { _page = State(initialValue: initial) }
    @State private var addPlan = false
    @State private var addWish = false
    @State private var addGoal = false
    @State private var addTodo = false
    @State private var batch = false
    @State private var random: Wishlist?
    @State private var unfinished = false
    @State private var category = ""
    @State private var wishSearch = ""
    @FocusState private var wishSearchFocused: Bool
    @State private var goalCategory = ""
    @State private var dateFilter = false
    @State private var selectedDay = Date.now
    private var data: Snapshot { store.snapshot }

    var body: some View {
        VStack(spacing: 0) {
            Group {
                if typeSize.isAccessibilitySize { pagePicker.pickerStyle(.menu) }
                else { pagePicker.pickerStyle(.segmented) }
            }
            .padding(.horizontal, 16).padding(.vertical, 8)
            List {
                switch page {
                case .dates: planSection
                case .places: wishlistSection
                case .goals: goalSection
                case .todos: TodoListContent()
                }
            }
            .listStyle(.insetGrouped)
            .scrollDismissesKeyboard(.interactively)
            .animation(reduced ? nil : .smooth(duration: 0.23), value: dateFilter)
            .id(page)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .onChange(of: page) { _, page in if page != .places { wishSearchFocused = false } }
        .sensoryFeedback(.selection, trigger: page)
        .navigationTitle(L("计划"))
        .toolbar { ToolbarItem(placement: .primaryAction) {
            Button(L("添加"), systemImage: "plus") {
                switch page {
                case .dates: addPlan = true
                case .places: addWish = true
                case .goals: addGoal = true
                case .todos: addTodo = true
                }
            }.accessibilityIdentifier("partner.plans.add")
        } }
        .sheet(isPresented: $addPlan) { PlanEditor() }
        .sheet(isPresented: $batch) { BatchPlanEditor() }
        .sheet(isPresented: $addWish) { WishEditor(initialCategory: category) }
        .sheet(isPresented: $addGoal) { GoalEditor() }
        .sheet(isPresented: $addTodo) { TodoEditor() }
        .sheet(item: $random) { wish in
            NavigationStack {
                WishDetail(id: wish.id)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { random = nil } } }
            }
        }
    }

    private var pagePicker: some View {
        Picker(L("计划模块"), selection: $page) {
            ForEach(Page.allCases) { Text(L($0.rawValue)).tag($0) }
        }
        .accessibilityIdentifier("partner.plans.section")
    }

    @ViewBuilder private var planSection: some View {
        let visible = data.plans.filter { !dateFilter || DiaryCalendar.calendar.isDate($0.when, inSameDayAs: selectedDay) }
        let active = visible.filter(\.state.active).sorted { $0.when < $1.when }
        let ended = visible.filter { !$0.state.active }.sorted { $0.when > $1.when }
        Section {
            Toggle(isOn: $dateFilter) {
                Label(L("按日期查看"), systemImage: "calendar")
                    .labelStyle(PartnerSettingsLabel(color: .blue))
            }
            .accessibilityIdentifier("partner.plans.date-filter")
            if dateFilter { DatePicker(L("计划日期"), selection: $selectedDay, displayedComponents: .date).datePickerStyle(.graphical) }
            Button(L("批量添加约会"), systemImage: "calendar.badge.plus") { batch = true }
                .labelStyle(PartnerSettingsLabel(color: .indigo))
                .accessibilityIdentifier("partner.plans.batch")
        }
        Section(L("待发生")) {
            if active.isEmpty {
                if dateFilter { Text(L("这一天没有约会计划。")).foregroundStyle(.secondary) }
                else { Button(L("安排约会"), systemImage: "calendar.badge.plus") { addPlan = true } }
            }
            ForEach(active) { item in planRow(item) }
        }
        if !ended.isEmpty { Section(L("已结束")) { ForEach(ended) { item in planRow(item) } } }
    }

    private func planRow(_ item: Plan) -> some View {
        NavigationLink { PlanDetail(id: item.id) } label: {
            PartnerDatedRow(date: item.when, title: item.title,
                            subtitle: "\(item.when.diaryStamp) · \(L(item.state.rawValue))",
                            tint: item.state.active ? .blue : .secondary)
        }
    }

    @ViewBuilder private var wishlistSection: some View {
        let results = data.visitChecklist(search: wishSearch, category: category)
        let canWrite = data.archivedAt == nil
        let filtering = !wishSearch.clean.isEmpty || !category.isEmpty
        Section(L("打卡清单")) {
            if canWrite {
                Button {
                    wishSearchFocused = false
                    addWish = true
                } label: {
                    EntryLink(title: L("添加想去的地方"), subtitle: L("餐厅、咖啡馆、景点，先收藏再安排。"), icon: "mappin.and.ellipse")
                }
                .accessibilityIdentifier("partner.plans.places.add")
            }
            if !data.wishes.isEmpty {
                Label {
                    TextField(L("搜索店名、地址或备注"), text: $wishSearch)
                        .focused($wishSearchFocused)
                        .submitLabel(.search)
                        .onSubmit { wishSearchFocused = false }
                        .accessibilityIdentifier("partner.plans.places.search")
                } icon: { Image(systemName: "magnifyingglass").foregroundStyle(.secondary) }
            }
        }
        if !data.wishes.isEmpty {
            Section {
                Picker(L("地点分类"), selection: $category) {
                    Text(L("全部")).tag("")
                    ForEach(Place.categories, id: \.self) { Text(L($0)).tag($0) }
                }
                Button(L("随机挑一个"), systemImage: "dice") { random = results.pending.randomElement() }.disabled(results.pending.isEmpty)
                if filtering && results.pending.isEmpty && results.visited.isEmpty {
                    Button(L("清除筛选"), systemImage: "arrow.counterclockwise") { category = ""; wishSearch = "" }
                }
            }
        }
        Section(L("想去")) {
            if results.pending.isEmpty {
                Text(filtering ? L("没有符合条件的地点。") : L("暂无待打卡地点。")).foregroundStyle(.secondary)
            }
            ForEach(results.pending) { item in wishRow(item) }
        }
        if !results.visited.isEmpty { Section(L("已经去过")) { ForEach(results.visited) { item in wishRow(item) } } }
    }

    private func wishRow(_ item: Wishlist) -> some View {
        NavigationLink { WishDetail(id: item.id) } label: {
            let place = data.place(item.place)
            let subtitle = [place.map { L($0.category) }, place?.wishlistAddress,
                            LF("优先级：{0}", L(item.priority))].compactMap { $0 }.joined(separator: " · ")
            EntryLink(title: data.name(item.place), subtitle: subtitle,
                      icon: item.done ? "checkmark.circle" : (place?.category == "餐厅" ? "fork.knife" : "mappin.and.ellipse"))
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if data.archivedAt == nil {
                Button {
                    do { try store.edit { $0.setWishVisited(item.id, visited: !item.done) } }
                    catch { store.report(error) }
                } label: {
                    Label(L(item.done ? "改回想去" : "标记去过"), systemImage: item.done ? "arrow.uturn.backward" : "checkmark")
                }.tint(item.done ? .blue : .green)
            }
        }
    }

    @ViewBuilder private var goalSection: some View {
        let categories = Set(data.goals.map(\.category)).sorted()
        Section {
            Toggle(L("只看尚未完成"), isOn: $unfinished)
            Picker(L("分类"), selection: $goalCategory) {
                Text(L("全部")).tag("")
                ForEach(categories, id: \.self) { Text(L($0)).tag($0) }
            }
        }
        let values = data.goals.filter {
            (!unfinished || $0.state != .done) && (goalCategory.isEmpty || !categories.contains(goalCategory) || $0.category == goalCategory)
        }
        Section(L("目标")) {
            if values.isEmpty { Text(L("还没有符合条件的共同愿望。")).foregroundStyle(.secondary) }
            ForEach(values) { goal in
                NavigationLink { GoalDetail(id: goal.id) } label: {
                    VStack(alignment: .leading, spacing: 7) {
                        EntryLink(title: goal.title, subtitle: "\(L(goal.category)) · \(L(goal.state.rawValue))", icon: "star.circle")
                        ProgressView(value: goal.progress)
                    }
                }
            }
        }
    }
}

struct PlanDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var editing: Plan?
    @State private var conversion: Plan?
    @State private var postponed = false
    @State private var confirmDelete = false
    @State private var confirmCancelSync = false
    @State private var confirmUnlink = false
    @State private var showLink = false

    var body: some View {
        Group {
            if let item = store.snapshot.plans.first(where: { $0.id == id }) {
                List {
                    Section(L("安排")) {
                        LabeledContent(L("时间"), value: item.when.diaryStamp)
                        LabeledContent(L("地点"), value: store.snapshot.name(item.place))
                        LabeledContent(L("状态"), value: L(item.state.rawValue))
                        if item.state.active {
                            TimelineView(.periodic(from: .now, by: 60)) { timeline in
                                LabeledContent(L("倒计时"), value: planCountdownText(from: timeline.date, to: item.when))
                            }
                        }
                        if let activity = item.calendarActivity, !activity.clean.isEmpty {
                            LabeledContent(L("活动安排"), value: activity)
                        }
                        if !item.details.isEmpty {
                            VStack(alignment: .leading, spacing: 5) {
                                Text(L("私人备注")).font(.caption).foregroundStyle(.secondary)
                                Text(item.details)
                            }
                        }
                    }
                    if item.state.active || item.calendarLink != nil {
                        if item.calendarLink == nil {
                            CalendarExportSection(draft: CalendarDraft(title: item.title, start: item.when, place: store.snapshot.place(item.place),
                                activity: item.calendarActivity, duration: Double(item.exportDuration * 60)))
                            Section(L("Apple 日历同步")) {
                                Button(L("同步到 Apple 日历"), systemImage: "arrow.triangle.2.circlepath") { showLink = true }
                            }
                        } else {
                            Section(L("Apple 日历同步")) {
                                Label(L("此计划已关联"), systemImage: "link.circle.fill")
                                Button(L("更新已关联事件"), systemImage: "arrow.clockwise") { refresh(item) }
                                Button(L("解除同步，不删除日历事件"), role: .destructive) { confirmUnlink = true }
                            }
                        }
                    }
                    Section(L("操作")) {
                        if let record = item.dateLink {
                            NavigationLink(L("查看关联约会")) { DateDetail(id: record) }
                        } else if item.state != .cancelled {
                            Button(L("转成约会记录"), systemImage: "heart.text.clipboard") { conversion = item }
                        }
                        if item.state.active {
                            Button(L("标记完成"), systemImage: "checkmark.circle") { setState(.completed) }
                            Button(L("推迟并改期"), systemImage: "clock.arrow.circlepath") { postponed = true; editing = item }
                            Button(L("取消计划"), role: .destructive) {
                                if item.calendarLink != nil { confirmCancelSync = true } else { setState(.cancelled) }
                            }
                        }
                        if item.state == .cancelled { Button(L("重新安排")) { postponed = true; editing = item } }
                        Button(L("删除计划"), role: .destructive) { confirmDelete = true }
                    }
                }.navigationTitle(item.title).toolbar {
                    ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { postponed = false; editing = item } }
                }
            } else { ContentUnavailableView(L("计划不存在"), systemImage: "calendar.badge.exclamationmark") }
        }
        .sheet(item: $editing) { PlanEditor(existing: $0, reschedule: postponed) }
        .sheet(item: $conversion) { DateEditor(plan: $0) }
        .sheet(isPresented: $showLink) { LinkOnePlanView(id: id) }
        .confirmationDialog(L("删除计划？已关联的日历事件也将删除。"), isPresented: $confirmDelete, titleVisibility: .visible) {
            Button(L("删除计划"), role:.destructive) {deletePlan(removeCalendarEvent:true)}
            if store.snapshot.plans.first(where:{$0.id==id})?.calendarLink != nil {
                Button(L("只删除手帐计划，保留日历事件"),role:.destructive) {deletePlan(removeCalendarEvent:false)}
            }
        }
        .confirmationDialog(L("取消会移除已关联的日历事件。"), isPresented: $confirmCancelSync, titleVisibility: .visible) {
            Button(L("取消并移除日历事件"), role: .destructive) { setState(.cancelled) }
            Button(L("仅取消手帐计划，忽略日历事件"), role: .destructive) { setState(.cancelled, removeCalendarEvent:false) }
        }
        .confirmationDialog(L("解除后，日历里的原事件会保留。"), isPresented: $confirmUnlink, titleVisibility: .visible) {
            Button(L("解除同步"), role: .destructive) {
                do { try store.edit { data in
                    if let i = data.plans.firstIndex(where: { $0.id == id }) { data.plans[i].calendarLink = nil }
                } } catch { store.report(error) }
            }
        }
    }

    private func refresh(_ item: Plan) {
        do { try PlanCalendarSync.shared.update(item, diary: store.snapshot) }
        catch { store.report(error) }
    }

    private func deletePlan(removeCalendarEvent:Bool) {
        do {
            if removeCalendarEvent,let link = store.snapshot.plans.first(where: { $0.id == id })?.calendarLink {
                try PlanCalendarSync.shared.remove(link)
                try store.edit { draft in
                    if let i = draft.plans.firstIndex(where: { $0.id == id }) { draft.plans[i].calendarLink = nil }
                }
            }
            try store.edit { $0.plans.removeAll { $0.id == id } }
            dismiss()
        } catch { store.report(error) }
    }

    private func setState(_ state: PlanState, removeCalendarEvent: Bool = true) {
        guard var item=store.snapshot.plans.first(where:{$0.id==id}) else {return}
        do {
            let remove: ((CalendarPlanLink) throws -> Void)? = removeCalendarEvent ? { try PlanCalendarSync.shared.remove($0) } : nil
            try item.transition(to:state,removingEvent:remove)
            try store.edit { data in
                if let index=data.plans.firstIndex(where:{$0.id==id}) { data.plans[index]=item }
            }
        } catch { store.report(error) }
    }
}

struct PlanEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var item: Plan
    @State private var name = ""
    @State private var mapPlace: MapPlaceChoice?
    @State private var city = ""
    @State private var validation: String?
    let existing: Plan?
    let reschedule: Bool

    init(existing: Plan? = nil, reschedule: Bool = false, suggestedPlace: Place? = nil, suggestion: Plan? = nil) {
        self.existing = existing
        self.reschedule = reschedule
        var initial = existing ?? suggestion ?? suggestedPlace.map { Plan.draft(at: $0) } ?? Plan()
        if reschedule && initial.when <= .now { initial.when = .now.addingTimeInterval(3600) }
        _item = State(initialValue: initial)
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField(L("约会或旅行标题"), text: $item.title)
                DatePicker(L("安排时间"), selection: $item.when)
                Stepper(value: Binding(get: { item.exportDuration }, set: { item.durationMinutes = $0 }), in: 15...480, step: 15) {
                    Text(LF("每次 {0} 分钟", "\(item.exportDuration)"))
                }
                PlaceFields(id: $item.place, name: $name, city: $city, mapChoice: $mapPlace, required: false)
                Section {
                    TextField(L("例如：先吃晚饭，再去看电影"), text: Binding(get: { item.calendarActivity ?? "" }, set: { item.calendarActivity = $0 }), axis: .vertical)
                        .lineLimit(2...6)
                    if let existing, !existing.details.clean.isEmpty, (item.calendarActivity?.clean ?? "").isEmpty {
                        Button(L("从原计划备注复制")) { item.calendarActivity = existing.details.clean }
                    }
                } header: { Text(L("活动安排")) } footer: { Text(L("添加到 Apple 日历时会预填这段文字。")) }
                Section(L("私人备注")) {
                    TextField(L("仅保存在手帐里"), text: $item.details, axis: .vertical).lineLimit(2...6)
                }
                if let validation { Text(validation).foregroundStyle(.red) }
            }.navigationTitle(L(reschedule ? "重新排期" : (existing == nil ? "添加计划" : "编辑计划")))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: item.title.clean.isEmpty) }
        }
    }

    private func save() {
        do {
            var plan = item
            plan.title = plan.title.clean
            if reschedule { plan.state = item.state == .cancelled ? .pending : .postponed }
            if (existing == nil || reschedule) && plan.when < .now {
                throw DiaryError.invalid(L("请选择未来的时间。"))
            }
            try store.edit { data in
                if let mapPlace { plan.place = try data.resolve(mapPlace) }
                else if plan.place == nil && !name.clean.isEmpty { plan.place = try data.resolve(name: name, city: city) }
                data.put(plan, in: \.plans)
            }
            if plan.calendarLink != nil {
                do { try PlanCalendarSync.shared.update(plan, diary: store.snapshot) }
                catch { store.error = L("手帐已更新，日历没有更新。") + "\n" + error.localizedDescription }
            }
            dismiss()
        } catch { validation = L(error.localizedDescription) }
    }
}

struct WishDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var edit: Wishlist?
    @State private var remove = false
    @State private var planPlace: Place?
    var body: some View {
        Group {
            if let wish = store.snapshot.wishes.first(where: { $0.id == id }) {
                let place = store.snapshot.place(wish.place)
                let canWrite = store.snapshot.archivedAt == nil
                List {
                    Section(L("愿望地点")) {
                        LabeledContent(L("优先级"), value: L(wish.priority))
                        LabeledContent(L("状态"), value: L(wish.done ? "已经去过" : "想去"))
                        if let place {
                            LabeledContent(L("类型"), value: L(place.category))
                            if let address = place.streetAddress?.clean, !address.isEmpty {
                                LabeledContent(L("地址"), value: address)
                            } else if !place.city.clean.isEmpty {
                                LabeledContent(L("城市"), value: place.city.clean)
                            }
                            NavigationLink(L("查看地点资料")) { PlaceDetail(id: place.id) }
                            if let coordinate = place.coordinate {
                                Button(L("打开地图"), systemImage: "map") {
                                    let mapItem = MKMapItem(location: CLLocation(latitude: coordinate.latitude, longitude: coordinate.longitude), address: nil)
                                    mapItem.name = place.name
                                    if !mapItem.openInMaps(launchOptions: nil) { store.report(DiaryError.invalid("无法打开地图")) }
                                }
                            }
                        }
                        if !wish.note.isEmpty { Text(wish.note) }
                        if !wish.photos.isEmpty { PhotoStrip(ids: wish.photos) }
                    }
                    Section {
                        if let id = wish.dateLink { NavigationLink(L("查看约会回忆")) { DateDetail(id: id) } }
                        if canWrite {
                            if !wish.done, let place {
                                Button(L("安排约会"), systemImage: "calendar.badge.plus") { planPlace = place }
                            }
                            Button(L(wish.done ? "改回想去" : "标记去过"), systemImage: "checkmark.circle") {
                                do { try store.edit { $0.setWishVisited(wish.id, visited: !wish.done) } }
                                catch { store.report(error) }
                            }
                            if wish.done && wish.dateLink == nil { Button(L("选一条约会来关联")) { edit = wish } }
                            Button(L("删除想去记录"), role: .destructive) { remove = true }
                        }
                    }
                }.navigationTitle(store.snapshot.name(wish.place))
                    .toolbar { if canWrite { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { edit = wish } } } }
            } else { ContentUnavailableView(L("愿望地点不存在"), systemImage: "mappin.slash") }
        }
        .sheet(item: $edit) { WishEditor(existing: $0) }
        .sheet(item: $planPlace) { PlanEditor(suggestedPlace: $0) }
        .confirmationDialog(L("删除这条想去记录？不会删除地点或约会。"), isPresented: $remove, titleVisibility: .visible) {
            Button(L("删除"), role: .destructive) {
                do { try store.edit { $0.wishes.removeAll { $0.id == id } }; dismiss() } catch { store.report(error) }
            }
        }
    }
}

struct WishEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var item: Wishlist
    @State private var photos: PhotoDraft
    @State private var name = ""
    @State private var mapPlace: MapPlaceChoice?
    @State private var city = ""
    @State private var category: String
    @State private var validation: String?
    let existing: Wishlist?
    init(existing: Wishlist? = nil, initialCategory: String = "其他") {
        self.existing = existing
        _item = State(initialValue: existing ?? Wishlist())
        _photos = State(initialValue: PhotoDraft(existing?.photos ?? []))
        _category = State(initialValue: Place.categories.contains(initialCategory) ? initialCategory : "其他")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(L("地点")) {
                    PlaceFields(id: $item.place, name: $name, city: $city, mapChoice: $mapPlace)
                    if item.place == nil {
                        Picker(L("新地点类型"), selection: $category) {
                            ForEach(Place.categories, id: \.self) { Text(L($0)).tag($0) }
                        }
                    }
                    Picker(L("优先级"), selection: $item.priority) { ForEach(Wishlist.priorities, id: \.self) { Text(L($0)).tag($0) } }
                    TextField(L("备注"), text: $item.note, axis: .vertical).lineLimit(2...5)
                    PhotoEditor(value: $photos, limit: 8)
                }
                Section(L("到访")) {
                    Toggle(L("已经去过"), isOn: $item.done)
                    if item.done, let place = item.place {
                        Picker(L("关联约会"), selection: $item.dateLink) {
                            Text(L("暂不关联")).tag(nil as UUID?)
                            ForEach(store.snapshot.visits(place)) { date in Text("\(date.title) · \(date.when.diaryDay)").tag(Optional(date.id)) }
                        }
                    }
                }
                if let validation { Text(validation).foregroundStyle(.red) }
            }.navigationTitle(L(existing == nil ? "添加想去的地方" : "编辑想去记录"))
                .navigationBarTitleDisplayMode(.inline)
                .onChange(of: item.place) { _, _ in item.dateLink = nil }
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: photos.importing || (item.place == nil && mapPlace == nil && name.clean.isEmpty)) }
        }
    }

    private func save() {
        do {
            var wish = item
            wish.photos = photos.ids
            if !wish.done { wish.dateLink = nil }
            try store.edit(media: photos.data) { data in
                if wish.place == nil {
                    let count = data.places.count
                    if let mapPlace { wish.place = try data.resolve(mapPlace) }
                    else { wish.place = try data.resolve(name: name, city: city) }
                    if data.places.count > count { data.places[data.places.count - 1].category = category }
                }
                data.put(wish, in: \.wishes)
            }
            dismiss()
        } catch { validation = L(error.localizedDescription) }
    }
}

struct GoalDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var edit: Goal?
    @State private var remove = false
    var body: some View {
        Group {
            if let goal = store.snapshot.goals.first(where: { $0.id == id }) {
                List {
                    Section(L("进度")) {
                        LabeledContent(L("状态"), value: L(goal.state.rawValue))
                        LabeledContent(L("分类"), value: L(goal.category))
                        if let date = goal.deadline { LabeledContent(L("截止日"), value: date.diaryDay) }
                        ProgressView(value: goal.progress)
                        if let date = goal.completedAt { LabeledContent(L("完成日期"), value: date.diaryDay) }
                    }
                    if !goal.tasks.isEmpty {
                        Section(L("子任务")) {
                            ForEach(goal.tasks) { step in
                                Toggle(step.title, isOn: Binding(get: { step.done }, set: { done in
                                    update { changed in
                                        if let i = changed.tasks.firstIndex(where: { $0.id == step.id }) {
                                            changed.tasks[i].done = done
                                            if done && changed.state == .todo { changed.state = .doing }
                                        }
                                    }
                                })).disabled(goal.state == .done)
                            }
                        }
                    }
                    if !goal.notes.isEmpty { Section(L("备注与感想")) { Text(goal.notes) } }
                    if !goal.photos.isEmpty { Section(L("照片")) { PhotoStrip(ids: goal.photos) } }
                    Section {
                        Button(L(goal.state == .done ? "重新打开目标" : "完成目标"), systemImage: "checkmark.circle") {
                            update { item in
                                if item.state == .done { item.state = .doing; item.completedAt = nil }
                                else {
                                    item.state = .done; item.completedAt = .now
                                    for i in item.tasks.indices { item.tasks[i].done = true }
                                }
                            }
                        }
                        Button(L("删除目标"), role: .destructive) { remove = true }
                    }
                }.navigationTitle(goal.title)
                    .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { edit = goal } } }
            } else { ContentUnavailableView(L("目标不存在"), systemImage: "star.slash") }
        }
        .sheet(item: $edit) { GoalEditor(existing: $0) }
        .confirmationDialog(L("删除这条共同愿望？"), isPresented: $remove, titleVisibility: .visible) {
            Button(L("删除"), role: .destructive) {
                do { try store.edit { $0.goals.removeAll { $0.id == id } }; dismiss() } catch { store.report(error) }
            }
        }
    }

    private func update(_ change: (inout Goal) -> Void) {
        do {
            try store.edit { data in
                if let index = data.goals.firstIndex(where: { $0.id == id }) { change(&data.goals[index]) }
            }
        } catch { store.report(error) }
    }
}

struct GoalEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var goal: Goal
    @State private var photos: PhotoDraft
    @State private var validation: String?
    let existing: Goal?

    init(existing: Goal? = nil) {
        self.existing = existing
        _goal = State(initialValue: existing ?? Goal())
        _photos = State(initialValue: PhotoDraft(existing?.photos ?? []))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(L("目标")) {
                    TextField(L("想一起完成什么？"), text: $goal.title)
                    TextField(L("分类（如旅行、美食、生活）"), text: $goal.category)
                    Picker(L("状态"), selection: $goal.state) {
                        ForEach(GoalState.allCases) { Text(L($0.rawValue)).tag($0) }
                    }
                    Toggle(L("设置截止日"), isOn: Binding(get: { goal.deadline != nil }, set: { goal.deadline = $0 ? .now : nil }))
                    if goal.deadline != nil {
                        DatePicker(L("截止日"), selection: Binding(get: { goal.deadline ?? .now }, set: { goal.deadline = $0 }), displayedComponents: .date)
                    }
                }
                Section(L("子任务")) {
                    ForEach($goal.tasks) { $step in
                        HStack {
                            Toggle(L("完成"), isOn: $step.done).labelsHidden().toggleStyle(.switch)
                            TextField(L("子任务"), text: $step.title)
                        }
                    }.onDelete { goal.tasks.remove(atOffsets: $0) }
                    Button(L("添加子任务"), systemImage: "plus.circle") { goal.tasks.append(Subtask()) }
                }
                Section(L("备注与感想")) {
                    TextField(L("写下进展或感想"), text: $goal.notes, axis: .vertical).lineLimit(3...8)
                    PhotoEditor(value: $photos, limit: 12)
                }
                if let validation { Text(validation).foregroundStyle(.red) }
            }.navigationTitle(L(existing == nil ? "新增共同愿望" : "编辑共同愿望")).navigationBarTitleDisplayMode(.inline)
                .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: photos.importing || goal.title.clean.isEmpty) }
        }
    }

    private func save() {
        do {
            var item = goal
            item.title = item.title.clean
            item.category = item.category.clean.isEmpty ? "生活" : item.category.clean
            item.tasks = item.tasks.filter { !$0.title.clean.isEmpty }
            item.photos = photos.ids
            if item.state == .done {
                item.completedAt = item.completedAt ?? .now
                for i in item.tasks.indices { item.tasks[i].done = true }
            } else { item.completedAt = nil }
            try store.edit(media: photos.data) { $0.put(item, in: \.goals) }
            dismiss()
        } catch { validation = L(error.localizedDescription) }
    }
}

