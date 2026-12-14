import Foundation

enum ExpenseKind: String, Codable, CaseIterable, Identifiable {
    case date = "约会", gift = "送礼"
    var id: String { rawValue }
    var icon: String { self == .gift ? "gift" : "receipt" }
}

struct Expense: Entry, Hashable {
    static let storageKind = "expense"
    var id = UUID()
    var kind = ExpenseKind.gift
    var title = ""
    var amount = Decimal(0)
    var currency = Locale.current.currency?.identifier ?? "CNY"
    var date = Date.now
    var dateID: UUID?
    var category = "其他"
    var note = ""
    var exchange: FXQuote?
    var fxDay: String?
    var photos: [UUID]?

    static let dateCategories = ["餐饮", "交通", "电影", "门票", "购物", "住宿", "礼物", "其他"]

    func validate(dateIDs: Set<UUID>) -> Bool {
        guard !title.clean.isEmpty, !amount.isNaN, amount > 0,
              amount <= Decimal(999_999_999), date.timeIntervalSinceReferenceDate.isFinite,
              SpendingMath.validCurrency(currency), (exchange?.valid ?? true), (fxDay.map(FXMath.isDay) ?? true) else { return false }
        switch kind {
        case .date: return dateID.map(dateIDs.contains) == true && Self.dateCategories.contains(category) && (photos?.isEmpty ?? true)
        case .gift: return dateID == nil && category == "礼物" && (photos?.count ?? 0) <= 12 && Set(photos ?? []).count == (photos?.count ?? 0)
        }
    }
}

struct DiaryTodo: Entry, Hashable {
    static let storageKind = "todo"
    var id = UUID()
    var title = ""
    var note = ""
    var created = Date.now
    var due: Date?
    var notify = false
    var done = false

    var valid: Bool {
        !title.clean.isEmpty && created.timeIntervalSinceReferenceDate.isFinite &&
            (due.map { $0.timeIntervalSinceReferenceDate.isFinite && abs($0.timeIntervalSinceReferenceDate) < 10_000_000_000 } ?? !notify)
    }

    func scheduledAt(now: Date) -> Date? {
        guard valid, notify, !done, let due, due > now else { return nil }
        return due
    }

    func calendarDraft() -> CalendarDraft? {
        due.map { CalendarDraft(title: title, start: $0, place: nil, duration: 30 * 60) }
    }

    static func notificationQueue(_ items: [DiaryTodo], now: Date, limit: Int = 24) -> [(id: UUID, due: Date)] {
        guard limit > 0 else { return [] }
        var candidates: [(id: UUID, due: Date)] = []
        for item in items {
            if let due = item.scheduledAt(now: now) {
                candidates.append((id: item.id, due: due))
            }
        }
        candidates.sort { lhs, rhs in
            if lhs.due == rhs.due { return lhs.id.uuidString < rhs.id.uuidString }
            return lhs.due < rhs.due
        }
        return Array(candidates.prefix(limit))
    }
}

struct ExpenseTotal: Identifiable, Equatable {
    let currency: String
    let amount: Decimal
    var id: String { currency }
}

struct SpendingLine: Identifiable {
    static let legacyTitleKey = "旧版记录的金额"
    let expense: Expense
    let legacy: Bool
    var id: String { "\(legacy ? "legacy" : "item"):\(expense.id.uuidString)" }
}

enum SpendingMath {
    static func validCurrency(_ code: String) -> Bool {
        code.utf8.count == 3 && code.utf8.allSatisfy { (65...90).contains($0) }
    }

    /// Accept the device keyboard's or app language's decimal separator, plus a dot, but no grouping.
    static func parse(_ raw: String, locale: Locale = .current, appLocale: Locale? = nil) -> Decimal? {
        let separators = Set([locale.decimalSeparator, appLocale?.decimalSeparator].compactMap { $0 })
        let text = separators.reduce(raw.clean) { value, separator in
            separator.isEmpty || separator == "." ? value : value.replacingOccurrences(of: separator, with: ".")
        }
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        guard (1...2).contains(parts.count),
              parts.contains(where: { !$0.isEmpty }),
              parts[0].count <= 9, (parts.count == 1 || parts[1].count <= 4),
              parts.allSatisfy({ part in part.utf8.allSatisfy { (48...57).contains($0) } }),
              let amount = Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")), amount > 0,
              amount <= Decimal(999_999_999) else { return nil }
        return amount
    }

    static func totals(_ expenses: [Expense]) -> [ExpenseTotal] {
        var groups: [String: Decimal] = [:]
        for expense in expenses { groups[expense.currency, default: 0] += expense.amount }
        return groups.keys.sorted().map { ExpenseTotal(currency: $0, amount: groups[$0] ?? 0) }
    }
}

extension Snapshot {
    func spending(kind: ExpenseKind? = nil, dateID: UUID? = nil) -> [SpendingLine] {
        var values = expenses.map { SpendingLine(expense: $0, legacy: false) }
        // Existing totals remain visible and counted exactly once in the original currency.
        values += dates.compactMap { item in
            guard let amount = item.cost else { return nil }
            return SpendingLine(expense: Expense(id: item.id, kind: .date, title: SpendingLine.legacyTitleKey,
                amount: amount, currency: item.currency, date: item.when, dateID: item.id, exchange: item.legacyExchange, fxDay: item.legacyExpenseDay), legacy: true)
        }
        return values.filter { (kind == nil || $0.expense.kind == kind) && (dateID == nil || $0.expense.dateID == dateID) }
            .sorted {
                if $0.expense.date != $1.expense.date { return $0.expense.date > $1.expense.date }
                return $0.id < $1.id
            }
    }
}

