import SwiftUI
import MapKit

extension Place {
    var coordinate: CLLocationCoordinate2D? {
        guard let latitude, let longitude else { return nil }
        return CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }
}

struct StandaloneDiaryTitle: ViewModifier {
    let embedded: Bool
    let title: String
    func body(content: Content) -> some View {
        if embedded { content }
        else { content.navigationTitle(title) }
    }
}

struct PlacesView: View {
    var embedded = false
    var active = true
    var addRequest: Binding<Bool>? = nil
    var filterRequest: Binding<Bool>? = nil
    @FocusState private var searchFocused: Bool
    @Environment(DiaryStore.self) private var store
    @State private var map = false
    @State private var askMap = false
    @State private var add = false
    @State private var city = ""
    @State private var category = ""
    @State private var search = ""
    @State private var period = 0
    @State private var repeatsOnly = false
    @State private var filters = false

    private var diary: Snapshot { store.snapshot }
    private var grouped: [UUID: [DateEntry]] {
        var result: [UUID: [DateEntry]] = [:]
        for date in diary.dates {
            if let place = date.place { result[place, default: []].append(date) }
        }
        return result
    }
    private var cities: [String] { Set(diary.places.map(\.city).filter { !$0.isEmpty }).sorted() }
    private func filtered(_ visits: [UUID: [DateEntry]]) -> [Place] {
        return diary.places.filter { place in
            let records = visits[place.id] ?? []
            let periodMatches: Bool
            switch period {
            case 1: periodMatches = DiaryCalendar.count(records, component: .month) > 0
            case 2: periodMatches = DiaryCalendar.count(records, component: .year) > 0
            default: periodMatches = true
            }
            return (city.isEmpty || city == place.city) && (category.isEmpty || category == place.category) &&
                (search.clean.isEmpty || "\(place.name) \(place.city) \(place.streetAddress ?? "") \(place.note)".localizedStandardContains(search.clean)) &&
                (!repeatsOnly || records.count > 1) && periodMatches
        }.sorted { a, b in
            let lhs = visits[a.id]?.count ?? 0
            let rhs = visits[b.id]?.count ?? 0
            if lhs != rhs { return lhs > rhs }
            return a.name.localizedStandardCompare(b.name) == .orderedAscending
        }
    }

    var body: some View {
        let visited = grouped
        let count = Set(diary.places.filter { visited[$0.id] != nil }.map(\.city.identityKey).filter { !$0.isEmpty }).count
        let visible = filtered(visited)
        List {
            Section {
                LabeledContent(L("去过的地点"), value: LF("{0} 个", String(describing: visited.count)))
                LabeledContent(L("去过的城市"), value: LF("{0} 座", String(describing: count)))
                LabeledContent(L("去过不止一次"), value: LF("{0} 个", String(describing: visited.values.filter { $0.count > 1 }.count)))
                Button(L("查看地图"), systemImage: "map") { askMap = true }
            }
            Section(L("地点")) {
                if embedded {
                    Label {
                        TextField(L("地点、城市或备注"), text: $search)
                            .focused($searchFocused)
                            .submitLabel(.search)
                            .onSubmit { searchFocused = false }
                            .accessibilityIdentifier("partner.footprints.search")
                    } icon: { Image(systemName: "magnifyingglass").foregroundStyle(.secondary) }
                }
                if visible.isEmpty {
                    if diary.places.isEmpty {
                        Button(L("添加地点"), systemImage: "mappin.and.ellipse") { (addRequest ?? $add).wrappedValue = true }
                    } else {
                        Text(L("没有符合筛选的地点。")).foregroundStyle(.secondary)
                        Button(L("清除筛选"), systemImage: "arrow.counterclockwise") {
                            category = ""; city = ""; period = 0; repeatsOnly = false; search = ""
                        }
                    }
                }
                ForEach(visible) { place in
                    NavigationLink { PlaceDetail(id: place.id) } label: {
                        let details = [place.city, L(place.category), LF("{0} 次到访", String(visited[place.id]?.count ?? 0))].filter { !$0.isEmpty }
                        EntryLink(title: place.name, subtitle: details.joined(separator: " · "), icon: "mappin.circle")
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .modifier(StandaloneDiaryTitle(embedded: embedded, title: L("足迹")))
        .modifier(FootprintSystemSearch(embedded: embedded, search: $search))
        .scrollDismissesKeyboard(.interactively)
        .onChange(of: active) { _, visible in if !visible { searchFocused = false } }
        .toolbar {
            if !embedded {
                ToolbarItemGroup(placement: .primaryAction) {
                    Button(L("筛选"), systemImage: "line.3.horizontal.decrease") { filters = true }
                    Button(L("添加地点"), systemImage: "plus") { add = true }
                }
            }
        }
        .sheet(isPresented: addRequest ?? $add) { PlaceEditor() }
        .sheet(isPresented: filterRequest ?? $filters) { filterSheet }
        .sheet(isPresented: $map) { NavigationStack { PlaceMap(places: visible.filter { visited[$0.id] != nil }) } }
        .confirmationDialog(L("Apple 地图可能需要联网加载底图。约会详情和照片不会发送到地图。"), isPresented: $askMap, titleVisibility: .visible) {
            Button(L("打开 Apple 地图底图")) { map = true }
        }
    }

    private var filterSheet: some View {
        NavigationStack {
            Form {
                Picker(L("城市"), selection: $city) {
                    Text(L("所有城市")).tag("")
                    ForEach(cities, id: \.self) { Text($0).tag($0) }
                }
                Picker(L("地点类型"), selection: $category) {
                    Text(L("全部类型")).tag("")
                    ForEach(Place.categories, id: \.self) { Text(L($0)).tag($0) }
                }
                Picker(L("到访时间"), selection: $period) {
                    Text(L("不限")).tag(0)
                    Text(L("本月")).tag(1)
                    Text(L("本年")).tag(2)
                }
                Toggle(L("仅显示重复到访"), isOn: $repeatsOnly)
                Button(L("重置筛选")) { city = ""; category = ""; period = 0; repeatsOnly = false }
            }.navigationTitle(L("筛选地点")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("完成")) { (filterRequest ?? $filters).wrappedValue = false } } }
        }.presentationDetents([.medium, .large])
    }
}

private struct FootprintSystemSearch: ViewModifier {
    let embedded: Bool
    @Binding var search: String
    func body(content: Content) -> some View {
        if embedded { content }
        else { content.searchable(text: $search, prompt: L("地点、城市或备注")) }
    }
}

struct PlaceMap: View {
    @Environment(\.dismiss) private var dismiss
    let places: [Place]
    @State private var selection: UUID?
    @State private var position: MapCameraPosition = .automatic

    var body: some View {
        let pinned = places.filter { $0.coordinate != nil }
        Group {
            if pinned.isEmpty {
                ContentUnavailableView(L("还没有可标记的足迹"), systemImage: "mappin.slash",
                    description: Text(L("在已到访地点的编辑页搜索并选择地图结果，再回来查看。")))
            } else {
                Map(position: $position, selection: $selection) {
                    ForEach(pinned) { place in
                        if let coordinate = place.coordinate { Marker(place.name, coordinate: coordinate).tag(place.id) }
                    }
                }.safeAreaInset(edge: .bottom) {
                    VStack(alignment: .leading, spacing: 7) {
                        if let selected = pinned.first(where: { $0.id == selection }) {
                            NavigationLink { PlaceDetail(id: selected.id) } label: {
                                Label(LF("查看「{0}」", String(describing: selected.name)), systemImage: "mappin.circle")
                            }.buttonStyle(.glassProminent)
                        } else { Text(L("点地图标记，查看关联约会。")).font(.subheadline) }
                        if places.count > pinned.count {
                            Text(LF("{0} 个地点没有坐标，仍可在列表查看。", String(describing: places.count - pinned.count))).font(.caption).foregroundStyle(.secondary)
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading).padding().background(.regularMaterial)
                }
            }
        }.navigationTitle(L("地图足迹")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { dismiss() } } }
    }
}

struct PlaceDetail: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var editing: Place?
    @State private var confirm = false
    @State private var merge = false
    @State private var mergeTarget: UUID?
    @State private var confirmMerge = false

    var body: some View {
        Group {
            if let place = store.snapshot.place(id) {
                let visits = store.snapshot.visits(id)
                let related = visits.flatMap(\.photos)
                List {
                    Section(L("地点信息")) {
                        LabeledContent(L("城市"), value: place.city.isEmpty ? L("未填写") : place.city)
                        LabeledContent(L("类型"), value: L(place.category))
                        LabeledContent(L("到访次数"), value: LF("{0} 次", String(describing: visits.count)))
                        if let first = visits.last { LabeledContent(L("首次到访"), value: first.when.diaryDay) }
                        if let last = visits.first { LabeledContent(L("最近到访"), value: last.when.diaryDay) }
                        if let address = place.streetAddress, !address.clean.isEmpty {
                            LabeledContent(L("地址"), value: address)
                        }
                        if place.coordinate != nil {
                            LabeledContent(L("地图标记"), value: L("已保存"))
                        }
                        if !place.note.isEmpty { Text(place.note) }
                    }
                    if !related.isEmpty { Section(L("地点照片")) { PhotoStrip(ids: related) } }
                    if !visits.isEmpty {
                        Section(L("关联约会")) {
                            ForEach(visits) { item in NavigationLink { DateDetail(id: item.id) } label: { DateRow(item: item) } }
                        }
                    }
                    Section {
                        if store.snapshot.places.count > 1 { Button(L("合并到另一个地点")) { mergeTarget = nil; merge = true } }
                        Button(L("删除地点"), role: .destructive) { confirm = true }
                    }
                }.navigationTitle(place.name)
                    .toolbar { ToolbarItem(placement: .primaryAction) { Button(L("编辑")) { editing = place } } }
            } else { ContentUnavailableView(L("地点已移除"), systemImage: "mappin.slash") }
        }
        .sheet(item: $editing) { PlaceEditor(existing: $0) }
        .sheet(isPresented: $merge) {
            NavigationStack {
                Form {
                    Section {
                        Picker(L("保留地点"), selection: $mergeTarget) {
                            Text(L("请选择")).tag(nil as UUID?)
                            ForEach(store.snapshot.places.filter { $0.id != id }) { place in
                                Text(place.calendarLabel ?? place.name).tag(Optional(place.id))
                            }
                        }
                    } footer: {
                        Text(L("会把当前地点的约会、计划和想去记录移到保留地点，不会删除约会。保留地点本身的名称、备注和坐标不变。"))
                    }
                    Button(L("合并地点"), role: .destructive) { confirmMerge = true }.disabled(mergeTarget == nil)
                }.navigationTitle(L("合并重复地点")).navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { merge = false } } }
                    .confirmationDialog(L("确认合并？此操作不可撤回。"), isPresented: $confirmMerge, titleVisibility: .visible) {
                        Button(L("确定合并"), role: .destructive) {
                            guard let mergeTarget else { return }
                            do {
                                try store.edit { try $0.mergePlace(id, into: mergeTarget) }
                                merge = false
                            } catch { store.report(error) }
                        }
                    }
            }
        }
        .confirmationDialog(L("删除地点？已关联的地点须先合并或解除关联。"), isPresented: $confirm, titleVisibility: .visible) {
            Button(L("删除地点"), role: .destructive) {
                do {
                    try store.edit { snapshot in
                        guard !snapshot.dates.contains(where: { $0.place == id }),
                              !snapshot.plans.contains(where: { $0.place == id }),
                              !snapshot.wishes.contains(where: { $0.place == id }) else {
                            throw DiaryError.invalid("此地点仍有约会、计划或愿望。可使用「合并到另一个地点」保留纪录。")
                        }
                        snapshot.places.removeAll { $0.id == id }
                    }
                    dismiss()
                } catch { store.report(error) }
            }
        }
    }
}

struct PlaceEditor: View {
    @Environment(DiaryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var place: Place
    @State private var validation: String?
    @State private var showMap = false
    let existing: Place?

    init(existing: Place? = nil) {
        self.existing = existing
        _place = State(initialValue: existing ?? Place())
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Button(L("在 Apple 地图搜索"), systemImage: "map") { showMap = true }
                    if place.coordinate != nil {
                        EntryLink(title: L("已选择地图标记"), subtitle: place.calendarLabel ?? place.name, icon: "mappin.circle.fill")
                        Button(L("移除标记，保留地点记录"), role: .destructive) {
                            place.latitude = nil; place.longitude = nil; place.applePlaceID = nil
                        }
                    }
                } header: { Text(L("在地图上定位")) } footer: {
                    Text(L("直接搜索和选择地图结果，不用输入经纬度。没网络时，也可以先保存下面的文字。"))
                }
                Section(L("地点资料")) {
                    TextField(L("地点名称"), text: $place.name)
                    TextField(L("城市"), text: $place.city)
                    if place.coordinate == nil {
                        TextField(L("地址（可选）"), text: Binding(get: { place.streetAddress ?? "" }, set: { place.streetAddress = $0 }))
                    } else if let address = place.streetAddress {
                        LabeledContent(L("已选地点地址"), value: address)
                    }
                    Picker(L("类型"), selection: $place.category) {
                        ForEach(Place.categories, id: \.self) { Text(L($0)).tag($0) }
                    }
                    TextField(L("备注"), text: $place.note, axis: .vertical).lineLimit(2...5)
                }
                if let validation { Section { Text(validation).foregroundStyle(.red) } }
            }
            .navigationTitle(L(existing == nil ? "添加地点" : "编辑地点"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { EditorActions(save: save, cancel: { dismiss() }, disabled: place.name.clean.isEmpty) }
            .sheet(isPresented: $showMap) {
                MapSearchPicker { choice in place = choice.filling(place) }
            }
        }
    }

    private func save() {
        do {
            var changed = place
            changed.name = changed.name.clean
            changed.city = changed.city.clean
            let address = changed.streetAddress?.clean ?? ""
            changed.streetAddress = address.isEmpty ? nil : address
            try store.edit { snapshot in
                guard !snapshot.places.contains(where: { $0.id != changed.id && $0.matches(changed) }) else {
                    throw DiaryError.invalid("已保存过这个地点。可以在足迹里合并重复记录，保留所有约会。")
                }
                snapshot.put(changed, in: \.places)
            }
            dismiss()
        } catch { validation = L(error.localizedDescription) }
    }
}
