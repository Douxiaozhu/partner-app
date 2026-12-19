import Foundation

enum AppCopy {
    private static let lock=NSLock()
    nonisolated(unsafe) private static var active:SupportedLocale = .simplified
    static var current:SupportedLocale {
        get { lock.lock();defer {lock.unlock()};return active }
        set { lock.lock();defer {lock.unlock()};active=newValue }
    }

    private static let catalogs: [String: [String: String]] = {
        guard let url = Bundle.main.url(forResource: "Translations", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let map = try? JSONDecoder().decode([String: [String: String]].self, from: data) else { return [:] }
        return map
    }()

    static func text(_ key: String, in locale: SupportedLocale = current) -> String {
        catalogs[locale.rawValue]?[key] ?? key
    }
}

func L(_ key: String) -> String { AppCopy.text(key) }
func LF(_ key: String, _ values: String...) -> String {
    let template = L(key)
    // Substitute against the original template, not text inserted from private records.
    var result = ""
    var i = template.startIndex
    while i < template.endIndex {
        if template[i] == "{", let end = template[i...].firstIndex(of: "}"),
           let slot = Int(template[template.index(after: i)..<end]), values.indices.contains(slot) {
            result += values[slot]
            i = template.index(after: end)
        } else { result.append(template[i]); i = template.index(after: i) }
    }
    return result
}


extension String {
    var clean: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var identityKey: String {
        clean.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
            .folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: Locale(identifier: "en_US_POSIX"))
    }
}

enum DiaryError: LocalizedError {
    case invalid(String)
    var errorDescription: String? {
        if case let .invalid(message) = self { return L(message) }; return nil
    }
}

protocol Entry: Codable, Identifiable where ID == UUID {
    static var storageKind: String { get }
    var id: UUID { get set }
}

/// Compute a SwiftData row delta before encoding. Record order is not persisted.
struct RecordChanges<Value: Entry & Equatable> {
    let changed: [Value]
    let removed: [UUID]

    init(previous: [Value], next: [Value]) {
        if previous == next {
            changed = []
            removed = []
            return
        }
        var prior = Dictionary(uniqueKeysWithValues: previous.map { ($0.id, $0) })
        changed = next.filter { prior.removeValue(forKey: $0.id) != $0 }
        removed = Array(prior.keys)
    }
}

struct Profile: Codable, Equatable {
    var first = ""
    var second = ""
    var start: Date?
    var startLocalDate: String?
    var firstPhoto: UUID?
    var secondPhoto: UUID?
    var theme = "玫瑰粉"
    var locked = false
    var language: SupportedLocale?
    var mainCurrency: String?
    var automaticRates: Bool?
    var archivedAt: Date?

    /// Keep the picked calendar day stable when a synced diary opens in another time zone.
    func relationshipStart(calendar: Calendar = DiaryCalendar.calendar) -> Date? {
        guard let start, let startLocalDate,
              startLocalDate.range(of: #"\A[0-9]{4}-[0-9]{2}-[0-9]{2}\z"#, options: .regularExpression) != nil else { return start }
        let fields = startLocalDate.split(separator: "-").compactMap { Int($0) }
        guard fields.count == 3, fields[0] > 0 else { return start }
        let day = DateComponents(year: fields[0], month: fields[1], day: fields[2], hour: 12)
        guard day.isValidDate(in: calendar) else { return start }
        return calendar.date(from: day) ?? start
    }

    mutating func setRelationshipStart(_ date: Date?, calendar: Calendar = DiaryCalendar.calendar) {
        start = date
        startLocalDate = date.flatMap { value in
            let day = calendar.dateComponents([.year, .month, .day], from: value)
            guard let year = day.year, (1...9999).contains(year),
                  let month = day.month, let dayOfMonth = day.day else { return nil }
            return String(format: "%04d-%02d-%02d", year, month, dayOfMonth)
        }
    }

    var reportingCurrency: String { mainCurrency ?? "CNY" }
    var usesAutomaticRates: Bool { automaticRates ?? true }
}

struct Place: Entry, Hashable {
    static let storageKind = "place"
    var id = UUID()
    var name = ""
    var city = ""
    var category = "其他"
    var note = ""
    var latitude: Double?
    var longitude: Double?
    var streetAddress: String?
    var applePlaceID: String?

    static let categories = ["餐厅", "咖啡馆", "公园", "影院", "景点", "商场", "城市", "其他"]
}

struct DateEntry: Entry, Hashable {
    static let storageKind = "date"
    var id = UUID()
    var title = ""
    var when = Date()
    var place: UUID?
    var kind = "其他"
    var cost: Decimal?
    var currency = Locale.current.currency?.identifier ?? "CNY"
    var story = ""
    var rating = 0
    var highlight = ""
    var photos: [UUID] = []

    var photoAdded: [UUID: Date]?
    var legacyExchange: FXQuote?
    var legacyExpenseDay: String?
    var calendarActivity: String?

    var endsAt: Date?
    var expenseReminder: Bool?
    var noExpense: Bool?

    static let categories = ["吃饭", "看电影", "逛街", "散步", "旅游", "运动", "居家", "其他"]
}

enum PlanState: String, Codable, CaseIterable, Identifiable {
    case pending = "待安排", postponed = "已推迟", completed = "已完成", cancelled = "已取消"
    var id: String { rawValue }
    var active: Bool { self == .pending || self == .postponed }
}

struct Plan: Entry, Hashable {
    static let storageKind = "plan"
    var id = UUID()
    var title = ""
    var when = Date().addingTimeInterval(3600)
    var place: UUID?
    var details = ""
    var state = PlanState.pending
    var dateLink: UUID?
    var calendarActivity: String?
    var durationMinutes: Int?
    var calendarLink: CalendarPlanLink?

    static func draft(at place: Place, now: Date = .now) -> Plan {
        Plan(title: place.name, when: now.addingTimeInterval(3600), place: place.id)
    }
}

struct Wishlist: Entry, Hashable {
    static let storageKind = "wish"
    var id = UUID()
    var place: UUID?
    var note = ""
    var priority = "普通"
    var photos: [UUID] = []
    var done = false
    var dateLink: UUID?
    static let priorities = ["低", "普通", "高"]
}

enum GoalState: String, Codable, CaseIterable, Identifiable {
    case todo = "未完成", doing = "进行中", done = "已完成"
    var id: String { rawValue }
}

struct Subtask: Codable, Hashable, Identifiable {
    var id = UUID()
    var title = ""
    var done = false
}

struct Goal: Entry, Hashable {
    static let storageKind = "goal"
    var id = UUID()
    var title = ""
    var category = "生活"
    var deadline: Date?
    var state = GoalState.todo
    var notes = ""
    var photos: [UUID] = []
    var tasks: [Subtask] = []
    var completedAt: Date?

    var progress: Double {
        if state == .done { return 1 }
        return tasks.isEmpty ? 0 : Double(tasks.filter(\.done).count) / Double(tasks.count)
    }
}

struct SpecialDay: Entry, Hashable {
    static let storageKind = "anniversary"
    var id = UUID()
    var title = ""
    var date = Date()
    var localDate: String?
    var yearly = true
    var remind = false
}

struct Journal: Entry, Hashable {
    static let storageKind = "journal"
    var id = UUID()
    var title = ""
    var when = Date()
    var body = ""
    var photos: [UUID] = []
    var unlock: Date?
}

struct Snapshot: Codable {
    var profile = Profile()
    var places: [Place] = []
    var dates: [DateEntry] = []
    var plans: [Plan] = []
    var wishes: [Wishlist] = []
    var goals: [Goal] = []
    var special: [SpecialDay] = []
    var journals: [Journal] = []

    // Missing in v1 backups; synthesized Codable uses decodeIfPresent for these fields.
    private var expensesV2: [Expense]?
    private var todosV2: [DiaryTodo]?
    var expenses: [Expense] {
        get { expensesV2 ?? [] }
        set { expensesV2 = newValue }
    }
    var todos: [DiaryTodo] {
        get { todosV2 ?? [] }
        set { todosV2 = newValue }
    }


    var archivedAt: Date? { profile.archivedAt }

    mutating func resetPreservingDeviceLock() {
        let locked = profile.locked
        self = Snapshot()
        profile.locked = locked
    }

    mutating func archive(now: Date = .now) throws {
        guard archivedAt == nil, now.timeIntervalSinceReferenceDate.isFinite else {
            throw DiaryError.invalid("手帐已经封存，或封存日期无效。")
        }
        profile.archivedAt = now
    }

    private var datesWithExpense: Set<UUID> {
        Set(expenses.filter { $0.kind == .date }.compactMap(\.dateID))
    }

    func hasDateExpense(_ id: UUID) -> Bool {
        dates.first { $0.id == id }?.cost != nil || datesWithExpense.contains(id)
    }

    func pendingDateExpenses(now: Date = .now) -> [DateEntry] {
        guard archivedAt == nil else { return [] }
        let linked = datesWithExpense
        return dates.filter {
            ($0.endsAt ?? $0.when) <= now && $0.noExpense != true && $0.cost == nil && !linked.contains($0.id)
        }.sorted {
            let a = $0.endsAt ?? $0.when, b = $1.endsAt ?? $1.when
            return a == b ? $0.id.uuidString < $1.id.uuidString : a > b
        }
    }

    func expenseReminderQueue(now: Date = .now, limit: Int = 12) -> [(id: UUID, due: Date)] {
        guard archivedAt == nil, limit > 0 else { return [] }
        let linked = datesWithExpense
        return dates.compactMap { entry -> (id: UUID, due: Date)? in
            guard entry.expenseReminder == true, entry.noExpense != true, entry.cost == nil,
                  !linked.contains(entry.id), let end = entry.endsAt, end > entry.when,
                  end >= now.addingTimeInterval(-86_400) else { return nil }
            return (entry.id, end)
        }.sorted { a,b in a.due == b.due ? a.id.uuidString < b.id.uuidString : a.due < b.due }
         .prefix(limit).map { $0 }
    }

    mutating func setNoDateExpense(_ id: UUID, noExpense: Bool, now: Date = .now) throws {
        guard archivedAt == nil, let i = dates.firstIndex(where: { $0.id == id }) else {
            throw DiaryError.invalid("手帐已封存，或这条约会已不存在。")
        }
        if noExpense {
            guard (dates[i].endsAt ?? dates[i].when) <= now, !hasDateExpense(id) else {
                throw DiaryError.invalid("约会还没结束，或已经有开支记录。")
            }
        }
        dates[i].noExpense = noExpense ? true : nil
    }

    var photoIDs: Set<UUID> {
        var ids = Set([profile.firstPhoto, profile.secondPhoto].compactMap { $0 })
        for group in dates.map(\.photos) + wishes.map(\.photos) + goals.map(\.photos) + journals.map(\.photos) + expenses.compactMap(\.photos) {
            ids.formUnion(group)
        }
        return ids
    }

    func validate() throws {
        func unique<T: Entry>(_ values: [T]) -> Bool { Set(values.map(\.id)).count == values.count }
        func named(_ text: String) -> Bool { !text.clean.isEmpty }
        let placesByID = Set(places.map(\.id))
        let datesByID = Set(dates.map(\.id))
        let datePlaces = dates.reduce(into: [UUID: UUID]()) { result, entry in result[entry.id] = entry.place }
        let planLinks = plans.compactMap(\.dateLink)
        let placeLinks = dates.map(\.place) + plans.map(\.place) + wishes.map(\.place)
        let identities = places.map(\.matchKey)
        let mapIDs = places.compactMap { $0.applePlaceID?.clean }.filter { !$0.isEmpty }
        guard unique(places), unique(dates), unique(plans), unique(wishes), unique(goals), unique(special), unique(journals), unique(expenses), unique(todos),
              Set(planLinks).count == planLinks.count, Set(identities).count == identities.count,
              Set(mapIDs).count == mapIDs.count,
              placeLinks.compactMap({ $0 }).allSatisfy(placesByID.contains),
              (planLinks + wishes.compactMap(\.dateLink)).allSatisfy(datesByID.contains),
              ThemePalette.all.contains(where: { $0.id == profile.theme }),
              DiaryMoney.codes.contains(profile.reportingCurrency) else {
            throw DiaryError.invalid("数据有重复项目、无法找到的关联记录，或不支持的设置。")
        }
        let recordedExpenses = datesWithExpense
        guard (archivedAt?.timeIntervalSinceReferenceDate.isFinite ?? true),
              dates.allSatisfy({ entry in
                  entry.when.timeIntervalSinceReferenceDate.isFinite &&
                  (entry.endsAt.map { $0.timeIntervalSinceReferenceDate.isFinite && $0 > entry.when } ?? (entry.expenseReminder != true)) &&
                  (entry.noExpense != true || (entry.cost == nil && !recordedExpenses.contains(entry.id)))
              }) else { throw DiaryError.invalid("封存状态、约会时间或开支状态无效。") }
        for place in places {
            guard named(place.name) else { throw DiaryError.invalid("地点名称不能为空。") }
            switch (place.latitude, place.longitude) {
            case (nil, nil): break
            case let (lat?, lon?) where lat.isFinite && lon.isFinite && (-90...90).contains(lat) && (-180...180).contains(lon): break
            default: throw DiaryError.invalid("经纬度不完整或超出范围。")
            }
        }
        guard dates.allSatisfy({ named($0.title) && $0.place != nil && (0...5).contains($0.rating)
            && ($0.cost.map { !$0.isNaN && $0 >= 0 } ?? true) && $0.currency.utf8.count == 3 && $0.currency.utf8.allSatisfy { (65...90).contains($0) } && ($0.legacyExchange?.valid ?? true) && ($0.legacyExpenseDay.map(FXMath.isDay) ?? true) }),
              plans.allSatisfy({ named($0.title) && ($0.dateLink == nil || $0.state == .completed)
                  && (15...480).contains($0.exportDuration) && ($0.calendarLink?.valid ?? true) }),
              wishes.allSatisfy({ item in item.place != nil && Wishlist.priorities.contains(item.priority) && (item.dateLink.map { item.done && datePlaces[$0] == item.place } ?? true) }),
              goals.allSatisfy({ named($0.title) && Set($0.tasks.map(\.id)).count == $0.tasks.count
                  && $0.tasks.allSatisfy { named($0.title) } && ($0.state == .done) == ($0.completedAt != nil) }),
              expenses.allSatisfy({ $0.validate(dateIDs: datesByID) }), todos.allSatisfy(\.valid),
              special.allSatisfy({ named($0.title) }),
              journals.allSatisfy({ named($0.title) && named($0.body) }) else {
            throw DiaryError.invalid("有必填信息未填写，或有不合法的状态。")
        }
    }

    var orderedDates: [DateEntry] {
        dates.sorted { a, b in a.when == b.when ? a.id.uuidString < b.id.uuidString : a.when > b.when }
    }

    var recentDatePhotos: [UUID] {
        var timeline: [UUID: Date] = [:]
        for event in dates {
            for id in event.photos {
                let time = event.photoAdded?[id] ?? event.when
                timeline[id] = max(timeline[id] ?? time, time)
            }
        }
        return timeline.keys.sorted {
            let lhs = timeline[$0] ?? .distantPast, rhs = timeline[$1] ?? .distantPast
            return lhs == rhs ? $0.uuidString < $1.uuidString : lhs > rhs
        }
    }
    func upcomingPlans(now: Date) -> [Plan] {
        plans.filter { $0.state.active && $0.when >= now }.sorted { $0.when < $1.when }
    }

    func place(_ id: UUID?) -> Place? { places.first { $0.id == id } }
    func name(_ id: UUID?) -> String { place(id)?.name ?? L("未选地点") }
    func visits(_ id: UUID) -> [DateEntry] { orderedDates.filter { $0.place == id } }

    mutating func put<T: Entry>(_ value: T, in key: WritableKeyPath<Snapshot, [T]>) {
        if let expense = value as? Expense, expense.kind == .date,
           let dateID = expense.dateID, let index = dates.firstIndex(where: { $0.id == dateID }) {
            dates[index].noExpense = nil
        }
        if let index = self[keyPath: key].firstIndex(where: { $0.id == value.id }) {
            self[keyPath: key][index] = value
        } else { self[keyPath: key].append(value) }
    }

    mutating func resolve(name: String, city: String) throws -> UUID {
        guard !name.clean.isEmpty else { throw DiaryError.invalid("请选一个已有地点，或填写地点名称。") }
        let matches = places.filter {
            $0.name.identityKey == name.identityKey && (city.clean.isEmpty || $0.city.identityKey == city.identityKey)
        }
        if matches.count == 1 { return matches[0].id }
        if matches.count > 1 { throw DiaryError.invalid("有多个同名地点，请从已有地点中选择具体分店，或使用地图搜索。") }
        let place = Place(name: name.clean, city: city.clean)
        places.append(place)
        return place.id
    }

    /// Read-only checklist projection: visiting a place does not create a date or a footprint.
    func visitChecklist(search: String, category: String) -> (pending: [Wishlist], visited: [Wishlist]) {
        let placesByID = Dictionary(places.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let words = search.identityKey.split(separator: " ").map(String.init)
        var pending: [Wishlist] = []
        var visited: [Wishlist] = []
        for wish in wishes {
            let place = wish.place.flatMap { placesByID[$0] }
            guard category.isEmpty || place?.category == category else { continue }
            if !words.isEmpty {
                let rawCategory = place?.category ?? ""
                let fields = [place?.name ?? "", place?.city ?? "", place?.streetAddress ?? "", rawCategory,
                              L(rawCategory), place?.note ?? "", wish.note]
                let searchable = fields.joined(separator: " ").identityKey
                guard words.allSatisfy({ searchable.contains($0) }) else { continue }
            }
            if wish.done { visited.append(wish) } else { pending.append(wish) }
        }
        return (pending, visited)
    }

    @discardableResult
    mutating func setWishVisited(_ id: UUID, visited: Bool) -> Bool {
        guard let index = wishes.firstIndex(where: { $0.id == id }), wishes[index].done != visited else { return false }
        wishes[index].done = visited
        wishes[index].dateLink = nil
        if visited, let placeID = wishes[index].place {
            let candidates = visits(placeID)
            if candidates.count == 1 { wishes[index].dateLink = candidates[0].id }
        }
        return true
    }

    mutating func removeDate(_ id: UUID) {
        dates.removeAll { $0.id == id }
        expenses.removeAll { $0.dateID == id }
        for i in plans.indices where plans[i].dateLink == id { plans[i].dateLink = nil }
        for i in wishes.indices where wishes[i].dateLink == id { wishes[i].dateLink = nil }
    }

    mutating func mergePlace(_ from: UUID, into to: UUID) throws {
        guard from != to, place(from) != nil, place(to) != nil else {
            throw DiaryError.invalid("无法合并所选地点。")
        }
        for i in dates.indices where dates[i].place == from { dates[i].place = to }
        for i in plans.indices where plans[i].place == from { plans[i].place = to }
        for i in wishes.indices where wishes[i].place == from { wishes[i].place = to }
        places.removeAll { $0.id == from }
    }

    mutating func convert(_ id: UUID, to entry: DateEntry) throws {
        guard let i = plans.firstIndex(where: { $0.id == id }),
              plans[i].state != .cancelled, plans[i].dateLink == nil,
              !dates.contains(where: { $0.id == entry.id }) else {
            throw DiaryError.invalid("这条计划已取消或已生成过约会。")
        }
        put(entry, in: \.dates)
        plans[i].state = .completed
        plans[i].dateLink = entry.id
    }
}

struct MonthCount: Identifiable {
    let date: Date
    let count: Int
    var id: Date { date }
}

enum DiaryCalendar {
    static var calendar: Calendar {
        var value = Calendar(identifier: .gregorian)
        value.timeZone = .autoupdatingCurrent
        value.firstWeekday = 2
        value.minimumDaysInFirstWeek = 4
        return value
    }

    static func days(from start: Date, to end: Date, calendar: Calendar = DiaryCalendar.calendar) -> Int {
        max(0, calendar.dateComponents([.day], from: calendar.startOfDay(for: start), to: calendar.startOfDay(for: end)).day ?? 0)
    }

    /// Relationship totals include the first local date; a future start has not counted yet.
    static func togetherDays(from start: Date, to end: Date, calendar: Calendar = DiaryCalendar.calendar) -> Int {
        guard calendar.startOfDay(for: start) <= calendar.startOfDay(for: end) else { return 0 }
        return days(from: start, to: end, calendar: calendar) + 1
    }

    static func togetherDuration(from start: Date, to end: Date, calendar: Calendar = DiaryCalendar.calendar) -> DateComponents {
        let first = calendar.startOfDay(for: start)
        let today = calendar.startOfDay(for: end)
        guard first <= today, let tomorrow = calendar.date(byAdding: .day, value: 1, to: today) else {
            return DateComponents(year: 0, month: 0, day: 0)
        }
        return calendar.dateComponents([.year, .month, .day], from: first, to: tomorrow)
    }

    static func next(_ date: Date, yearly: Bool, from now: Date, calendar: Calendar = DiaryCalendar.calendar) -> Date? {
        let today = calendar.startOfDay(for: now)
        let originalDay = calendar.startOfDay(for: date)
        if originalDay >= today { return originalDay }
        guard yearly else { return nil }
        let original = calendar.dateComponents([.month, .day], from: date)
        guard let month = original.month, let day = original.day else { return nil }
        let year = calendar.component(.year, from: today)
        for y in [year, year + 1] {
            if let first = calendar.date(from: DateComponents(year: y, month: month, day: 1)),
               let range = calendar.range(of: .day, in: .month, for: first),
               let result = calendar.date(byAdding: .day, value: min(day, range.count) - 1, to: first),
               result >= today { return result }
        }
        return nil
    }

    static func nextRelationshipAnniversary(_ start: Date, from now: Date,
                                            calendar: Calendar = DiaryCalendar.calendar) -> Date? {
        guard let firstEligible = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: start)) else {
            return nil
        }
        return next(start, yearly: true, from: max(firstEligible, now), calendar: calendar)
    }

    static func counts(_ dates: [DateEntry], months: Int = 12, ending now: Date = .now, calendar: Calendar = DiaryCalendar.calendar) -> [MonthCount] {
        guard months > 0, let end = calendar.dateInterval(of: .month, for: now)?.start else { return [] }
        var tallies: [Date: Int] = [:]
        for date in dates where date.when <= now {
            if let month = calendar.dateInterval(of: .month, for: date.when)?.start { tallies[month, default: 0] += 1 }
        }
        return (0..<months).reversed().compactMap { offset in
            calendar.date(byAdding: .month, value: -offset, to: end).map { MonthCount(date: $0, count: tallies[$0, default: 0]) }
        }
    }

    static func count(_ dates: [DateEntry], component: Calendar.Component, now: Date = .now, calendar: Calendar = DiaryCalendar.calendar) -> Int {
        guard let range = calendar.dateInterval(of: component, for: now) else { return 0 }
        return dates.filter { $0.when >= range.start && $0.when < range.end }.count
    }

    static func average(_ dates: [DateEntry], now: Date = .now, calendar: Calendar = DiaryCalendar.calendar) -> Double {
        let throughNow = dates.filter { $0.when <= now }
        guard let first = throughNow.map(\.when).min(),
              let a = calendar.dateInterval(of: .month, for: first)?.start,
              let b = calendar.dateInterval(of: .month, for: now)?.start else { return 0 }
        let monthCount = max(1, 1 + (calendar.dateComponents([.month], from: a, to: b).month ?? 0))
        return Double(throughNow.count) / Double(monthCount)
    }
}

struct Backup: Codable {
    static let format = "between-us-local-backup"
    static let version = 5
    var format = Backup.format
    var version = Backup.version
    var created = Date()
    var snapshot: Snapshot
    var media: [String: Data]
    func verifyStructure() throws {
        guard format == Backup.format, (1...Backup.version).contains(version) else {
            throw DiaryError.invalid("不支持这个备份版本。原有数据未更改。")
        }
        try snapshot.validate()
        guard Set(media.keys) == Set(snapshot.photoIDs.map(\.uuidString)) else {
            throw DiaryError.invalid("备份的照片文件不完整。原有数据未更改。")
        }
    }
}


/// Only basic event fields are copied. Private stories, photos, cost and goals stay in the diary.
struct CalendarDraft: Identifiable {
    let id = UUID()
    let title: String
    let start: Date
    let end: Date
    let location: String?
    let latitude: Double?
    let longitude: Double?
    let notes: String?

    init(title: String, start: Date, place: Place?, activity: String? = nil, duration: TimeInterval = 60 * 60) {
        self.title = title.clean.isEmpty ? "约会" : title.clean
        self.start = start
        self.end = start.addingTimeInterval(duration)
        self.location = place?.calendarLabel
        self.latitude = place?.latitude
        self.longitude = place?.longitude
        let detail = activity?.clean ?? ""
        self.notes = detail.isEmpty ? nil : detail
    }
}

struct LoveCardStats {
    let asOf: Date
    let daysTogether: Int?
    let dateCount: Int
    let visitedCount: Int
    let goalsCount: Int

    init(snapshot: Snapshot, asOf: Date, calendar: Calendar = DiaryCalendar.calendar) {
        self.asOf = asOf
        self.daysTogether = snapshot.profile.relationshipStart(calendar: calendar).map { DiaryCalendar.togetherDays(from: $0, to: asOf, calendar: calendar) }
        self.dateCount = snapshot.dates.count
        self.visitedCount = Set(snapshot.dates.compactMap(\.place)).count
        self.goalsCount = snapshot.goals.filter { $0.state == .done }.count
    }
}


/// A draft record copied only after the user explicitly chooses a map result and saves the form.
struct MapPlaceChoice: Identifiable, Equatable {
    let id = UUID()
    let name: String
    let city: String
    let address: String?
    let appleID: String?
    let latitude: Double
    let longitude: Double

    var valid: Bool {
        !name.clean.isEmpty && latitude.isFinite && longitude.isFinite &&
        (-90...90).contains(latitude) && (-180...180).contains(longitude)
    }

    func filling(_ place: Place) -> Place {
        var updated = place
        updated.name = name.clean
        updated.city = city.clean
        let street = address?.clean ?? ""
        updated.streetAddress = street.isEmpty ? nil : street
        let identifier = appleID?.clean ?? ""
        updated.applePlaceID = identifier.isEmpty ? nil : identifier
        updated.latitude = latitude
        updated.longitude = longitude
        return updated
    }
}

extension Place {
    /// Addresses keep different branches with a shared name distinct. Unaddressed pins use coordinates.
    var matchKey: [String] {
        if let id = applePlaceID?.clean, !id.isEmpty { return ["apple", id] }
        return geographicalKey
    }

    private var geographicalKey: [String] {
        let street = streetAddress?.identityKey ?? ""
        let detail: String
        if !street.isEmpty { detail = "address:" + street }
        else if let latitude, let longitude, latitude.isFinite, longitude.isFinite,
                (-90...90).contains(latitude), (-180...180).contains(longitude) {
            detail = "point:\(Int((latitude * 100_000).rounded())),\(Int((longitude * 100_000).rounded()))"
        } else { detail = "manual" }
        return [name.identityKey, city.identityKey, detail]
    }

    var calendarLabel: String? {
        let label = name.clean
        let street = streetAddress?.clean ?? ""
        let area = !street.isEmpty && street.identityKey != label.identityKey ? street : city.clean
        let values = [label, area].filter { !$0.isEmpty }
        var seen = Set<String>()
        let unique = values.filter { seen.insert($0.identityKey).inserted }
        return unique.isEmpty ? nil : unique.joined(separator: " · ")
    }

    func matches(_ another: Place) -> Bool {
        if let lhs = applePlaceID?.clean, let rhs = another.applePlaceID?.clean, !lhs.isEmpty, !rhs.isEmpty { return lhs == rhs }
        return geographicalKey == another.geographicalKey
    }
}

extension Snapshot {
    mutating func resolve(_ selection: MapPlaceChoice) throws -> UUID {
        guard selection.valid else { throw DiaryError.invalid("这个地图结果没有有效的位置。请重选。") }
        let draft = selection.filling(Place())
        // Re-selecting a previously saved map place does not overwrite its user-edited title or notes.
        if let matched = places.first(where: { $0.matches(draft) }) { return matched.id }
        places.append(draft)
        return draft.id
    }
}

extension DateEntry {
    var exportedActivity: String? {
        if let content = calendarActivity?.clean, !content.isEmpty { return content }
        return kind == "其他" ? nil : kind
    }
}
