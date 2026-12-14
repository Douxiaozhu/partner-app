import Foundation

/// Keychain choice takes precedence over historical per-diary fields, including "off".
enum DeviceLockPreference {
    static func storedChoice(_ value:String?) throws -> Bool? {
        switch value {
        case nil:return nil
        case "on":return true
        case "off":return false
        default:throw DiaryError.invalid("无法安全读取应用锁设置。")
        }
    }
    static func shouldMigrate(_ choice:Bool?,legacyLocked:Bool) -> Bool {
        choice==nil && legacyLocked
    }
}

enum SupportedLocale: String, CaseIterable, Identifiable, Codable {
    case simplified = "zh-Hans", traditional = "zh-Hant", english = "en", japanese = "ja", korean = "ko"
    var id: String { rawValue }
    var label: String {
        switch self {
        case .simplified: "简体中文"
        case .traditional: "繁體中文"
        case .english: "English"
        case .japanese: "日本語"
        case .korean: "한국어"
        }
    }
    static func preferred(_ languages:[String]) -> Self {
        for input in languages {
            let value=input.lowercased().replacingOccurrences(of:"_",with:"-")
            let parts=value.split(separator:"-")
            switch parts.first {
            case "zh": return parts.contains("hant") || (!parts.contains("hans") && parts.contains(where:{ ["tw","hk","mo"].contains($0) })) ? .traditional : .simplified
            case "en": return .english
            case "ja": return .japanese
            case "ko": return .korean
            default: continue
            }
        }
        return .simplified
    }

    var locale: Locale { Locale(identifier: rawValue.replacingOccurrences(of: "-", with: "_")) }
}

struct ThemePalette: Identifiable {
    let id: String
    let hex: UInt32
    let cardStart: UInt32
    let cardEnd: UInt32
    let cardInk: UInt32
    static let all = [
        ThemePalette(id: "玫瑰粉", hex: 0xBD4774, cardStart: 0xFFEDE8, cardEnd: 0xF2BCD6, cardInk: 0x632945),
        ThemePalette(id: "薰衣草紫", hex: 0x7850A8, cardStart: 0xFAEBFC, cardEnd: 0xC9C2F5, cardInk: 0x4A2E63),
        ThemePalette(id: "蜜桃橙", hex: 0xBC593B, cardStart: 0xFFF0CF, cardEnd: 0xFABFB8, cardInk: 0x663036),
        ThemePalette(id: "海盐蓝", hex: 0x2A709D, cardStart: 0xEDF9FF, cardEnd: 0xB6D6F2, cardInk: 0x173D60),
        ThemePalette(id: "薄荷绿", hex: 0x33775F, cardStart: 0xEFFAF1, cardEnd: 0xAEE2C5, cardInk: 0x194D3A),
        ThemePalette(id: "莓果红", hex: 0xA63C57, cardStart: 0xFFF0F1, cardEnd: 0xE7A3B7, cardInk: 0x63213A),
        ThemePalette(id: "夜空蓝", hex: 0x4A5BA2, cardStart: 0x293156, cardEnd: 0x45518C, cardInk: 0xF6F3FF),
        ThemePalette(id: "奶茶棕", hex: 0x896047, cardStart: 0xFBF2E6, cardEnd: 0xDDBA9E, cardInk: 0x5B3728),
        ThemePalette(id: "湖水青", hex: 0x28737C, cardStart: 0xE7FAF8, cardEnd: 0xA5DAD9, cardInk: 0x184951),
        ThemePalette(id: "石墨灰", hex: 0x566273, cardStart: 0xEFF2F6, cardEnd: 0xC1CCD9, cardInk: 0x283748)
    ]
    static func find(_ id: String) -> ThemePalette { all.first(where: { $0.id == id }) ?? all[0] }
}

/// Android 2.0's statistics card uses a 1200×930 canvas and mixes the selected accent with white.
enum LoveCardDesign {
    static let width = 1200
    static let height = 930

    static func tint(_ accent: UInt32, whitePercent: UInt32) -> UInt32 {
        let white = min(100, whitePercent)
        var result: UInt32 = 0
        for shift in [0, 8, 16] {
            let value = (accent >> shift) & 255
            let mixed = (value * (100 - white) + 255 * white + 50) / 100
            result |= mixed << shift
        }
        return result
    }
}

enum DiaryMoney {
    static let codes = ["CNY", "USD", "HKD", "JPY", "KRW", "EUR", "GBP", "CAD", "AUD", "SGD", "CHF", "NZD", "THB", "SEK"]
}

struct FXQuote: Codable, Hashable {
    var from: String
    var to: String
    var requested: String
    var observed: String
    var rate: Decimal

    var valid: Bool {
        SpendingMath.validCurrency(from) && SpendingMath.validCurrency(to) &&
            FXMath.isDay(requested) && FXMath.isDay(observed) && observed <= requested && rate > 0 && !rate.isNaN
    }
    func matches(currency: String, base: String, when: Date, calendar: Calendar = DiaryCalendar.calendar) -> Bool {
        matches(currency: currency, base: base, day: FXMath.day(when, calendar: calendar))
    }
    func matches(currency: String, base: String, day: String) -> Bool {
        valid && from == currency && to == base && requested == day
    }

}

enum FXMath {
    static func day(_ date: Date, calendar: Calendar = DiaryCalendar.calendar) -> String {
        let fields = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", fields.year ?? 0, fields.month ?? 0, fields.day ?? 0)
    }
    static func isDay(_ day: String) -> Bool {
        let p = day.split(separator: "-", omittingEmptySubsequences: false)
        return p.count == 3 && p[0].count == 4 && p[1].count == 2 && p[2].count == 2 &&
            p.allSatisfy { part in part.utf8.allSatisfy { (48...57).contains($0) } }
    }

    /// A prior fixing remains usable for estimates, but is provisional through the next local day.
    static func isProvisional(_ quote: FXQuote, now: Date = .now,
                              calendar: Calendar = DiaryCalendar.calendar) -> Bool {
        guard quote.valid, quote.observed < quote.requested,
              let yesterday = calendar.date(byAdding: .day, value: -1, to: now) else { return false }
        let today = day(now, calendar: calendar)
        return quote.requested <= today && quote.requested >= day(yesterday, calendar: calendar)
    }

    static func needsLookup(_ quote: FXQuote?, currency: String, base: String, day: String,
                            now: Date = .now, calendar: Calendar = DiaryCalendar.calendar) -> Bool {
        guard currency != base else { return false }
        guard let quote, quote.matches(currency: currency, base: base, day: day) else { return true }
        return isProvisional(quote, now: now, calendar: calendar)
    }

    /// A small RFC 4180 reader; the data portal returns quoted text columns as well as the needed values.
    static func csv(_ source: String) -> [[String]] {
        var output: [[String]] = [], row: [String] = []
        var field = "", quoted = false
        let chars = Array(source)
        var i = 0
        while i < chars.count {
            let ch = chars[i]
            if ch == "\"" {
                if quoted && i + 1 < chars.count && chars[i + 1] == "\"" { field.append("\""); i += 1 }
                else { quoted.toggle() }
            } else if ch == "," && !quoted {
                row.append(field); field = ""
            } else if (ch == "\n" || ch == "\r\n" || ch == "\r") && !quoted {
                row.append(field)
                if row.contains(where: { !$0.isEmpty }) { output.append(row) }
                row = []; field = ""
                if ch == "\r" && i + 1 < chars.count && chars[i + 1] == "\n" { i += 1 }
            } else { field.append(ch) }
            i += 1
        }
        if !field.isEmpty || !row.isEmpty { row.append(field); output.append(row) }
        return output
    }

    static func extract(_ source: String, from: String, to: String, request: String, earliest: String) -> FXQuote? {
        let rows = csv(source)
        guard let header = rows.first?.map({ $0.replacingOccurrences(of: "\u{FEFF}", with: "") }),
              let currency = header.firstIndex(of: "CURRENCY"),
              let time = header.firstIndex(of: "TIME_PERIOD"),
              let value = header.firstIndex(of: "OBS_VALUE") else { return nil }
        var values: [String: [String: Decimal]] = [:]
        for row in rows.dropFirst() where row.count > max(currency, max(time, value)) {
            let code = row[currency].clean.uppercased()
            let day = row[time].clean
            guard code == from || code == to, isDay(day), day >= earliest, day <= request,
                  let rate = Decimal(string: row[value].clean, locale: Locale(identifier: "en_US_POSIX")), rate > 0, !rate.isNaN else { continue }
            values[day, default: [:]][code] = rate
        }
        for day in values.keys.sorted(by: >) {
            guard let group = values[day], let a = (from == "EUR" ? Decimal(1) : group[from]),
                  let b = (to == "EUR" ? Decimal(1) : group[to]) else { continue }
            let result = FXQuote(from: from, to: to, requested: request, observed: day, rate: b / a)
            if result.valid { return result }
        }
        return nil
    }
}

struct SpendingConversion {
    let amount: Decimal
    let base: String
    let included: Int
    let missing: Int

    init(_ entries: [SpendingLine], base: String, calendar: Calendar = DiaryCalendar.calendar) {
        var total = Decimal(0), missing = 0
        for line in entries {
            let e = line.expense
            if e.currency == base { total += e.amount }
            else if let rate = e.exchange, rate.matches(currency: e.currency, base: base, day: e.rateDay(calendar: calendar)) {
                total += e.amount * rate.rate
            } else { missing += 1 }
        }
        self.amount = total
        self.base = base
        self.included = entries.count - missing
        self.missing = missing
    }
}

struct PlanCountdown: Equatable {
    let days: Int
    let hours: Int
    let minutes: Int

    init?(from now: Date, to target: Date) {
        let seconds = target.timeIntervalSince(now)
        guard seconds > 0, seconds.isFinite, seconds < Double(Int.max / 2) else { return nil }
        let wholeDays = Int(seconds / 86_400)
        // Keep even 23:59:59 below one full day, while still displaying a final partial minute.
        let remainingMinutes = min(1_439, Int(ceil((seconds - Double(wholeDays) * 86_400) / 60)))
        days = wholeDays
        hours = remainingMinutes / 60
        minutes = remainingMinutes % 60
    }
}

struct WeeklyPlanSpec {
    var from: Date
    var weekday: Int
    var interval: Int
    var count: Int
    var duration: Int

    func occurrences(now: Date, calendar: Calendar = DiaryCalendar.calendar) -> [Date] {
        guard (1...7).contains(weekday), (1...4).contains(interval), (1...52).contains(count),
              (15...480).contains(duration) else { return [] }
        let currentWeekday = calendar.component(.weekday, from: from)
        let days = (weekday - currentWeekday + 7) % 7
        guard var first = calendar.date(byAdding: .day, value: days, to: from) else { return [] }
        if first < now {
            guard let next = calendar.date(byAdding: .day, value: interval * 7, to: first), next >= now else { return [] }
            first = next
        }
        return (0..<count).compactMap { calendar.date(byAdding: .day, value: $0 * interval * 7, to: first) }
    }
}

struct CalendarPlanLink: Codable, Equatable, Hashable {
    var eventID: String
    var marker: UUID

    var valid: Bool { !eventID.clean.isEmpty }
    var url: URL? { URL(string: "betweenus-plan://event/\(marker.uuidString)") }
}

enum SnapshotShield {
    enum Phase { case foreground, inactive, background }
    static func hides(lockEnabled: Bool, phase: Phase) -> Bool {
        phase == .background || (lockEnabled && phase == .inactive)
    }
}

extension Plan {
    /// A nil event action is the explicit diary-only choice. Never keep a link on a cancelled plan.
    mutating func transition(to next: PlanState, removingEvent: ((CalendarPlanLink) throws -> Void)? = nil) throws {
        if next == .cancelled, let link=calendarLink {
            try removingEvent?(link)
            calendarLink=nil
        }
        state=next
    }

    var exportDuration: Int { durationMinutes ?? 60 }
    var calendarDraft: CalendarDraft { CalendarDraft(title: title, start: when, place: nil, activity: calendarActivity, duration: Double(exportDuration * 60)) }
}

extension Snapshot {
    mutating func addBatch(spec: WeeklyPlanSpec, title: String, place: UUID?, activity: String, now: Date,
                           calendar: Calendar = DiaryCalendar.calendar) throws -> [UUID] {
        guard !title.clean.isEmpty else { throw DiaryError.invalid("请填写计划标题。") }
        let dates = spec.occurrences(now: now, calendar: calendar)
        guard !dates.isEmpty else { throw DiaryError.invalid("没有可以生成的未来日期。") }
        var created: [UUID] = []
        for time in dates {
            let duplicate = plans.contains {
                $0.state != .cancelled && $0.place == place &&
                    $0.title.identityKey == title.identityKey && abs($0.when.timeIntervalSince(time)) < 60
            }
            guard !duplicate else { continue }
            let item = Plan(title: title.clean, when: time, place: place, calendarActivity: activity.clean, durationMinutes: spec.duration)
            plans.append(item)
            created.append(item.id)
        }
        return created
    }
}



extension Expense {
    func rateDay(calendar: Calendar = DiaryCalendar.calendar) -> String {
        fxDay ?? FXMath.day(date, calendar: calendar)
    }
}
