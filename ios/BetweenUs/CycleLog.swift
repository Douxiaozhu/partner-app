import Foundation

/// A civil date is an integer day, never the instant at which a record was made.
/// Use the device zone only when determining today's civil date.
enum CycleDay {
    static let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(secondsFromGMT: 0)!
        return c
    }()
    static func local(_ instant: Date = Date(), zone: TimeZone = .current) -> Int {
        return Int(floor((instant.timeIntervalSince1970 + Double(zone.secondsFromGMT(for: instant))) / 86400))
    }
    static func date(_ day: Int) -> Date { Date(timeIntervalSince1970: Double(day) * 86400) }
    static func first(_ day: Int) -> Int { day - calendar.component(.day, from: date(day)) + 1 }
    static func shift(_ month: Int, _ amount: Int) -> Int {
        let value = calendar.date(byAdding: .month, value: amount, to: date(first(month)))!
        return Int(value.timeIntervalSince1970 / 86400)
    }
    static func weekday(_ day: Int) -> Int { calendar.component(.weekday, from: date(day)) - 1 }
    static let earliest = -25567 // January 1, 1900
}

/// Internal to the device. Never part of Snapshot, private backup, or AI requests.
struct CycleLog: Codable, Equatable {
    struct Entry: Codable, Equatable {
        var flow = 0            // 1 unspecified, 2 light, 3 medium, 4 heavy, 5 spotting
        var symptoms = 0        // ten independent switches
        var test = 0
        var period: Bool { (1...4).contains(flow) }
        var extra: Bool { symptoms != 0 || test != 0 || flow == 5 }
        var valid: Bool { (0...5).contains(flow) && (0..<1024).contains(symptoms) && (0...3).contains(test) }
    }
    struct Period: Equatable {
        let start: Int
        var last: Int
        var count: Int
    }
    enum Estimate: Equatable {
        case paused, few, uneven, expired
        case range(Int, Int, Int)
        func contains(_ day: Int) -> Bool {
            if case let .range(first, last, _) = self { return (first...last).contains(day) }
            return false
        }
    }

    private(set) var version = 1
    private(set) var entries: [Int: Entry] = [:]
    var predict = true
    var factors = 0             // pregnancy, lactation, contraceptive use
    var stage = 0               // unspecified, perimenopause, menopause
    var valid: Bool {
        version == 1 && (0..<8).contains(factors) && (0...2).contains(stage)
            && entries.allSatisfy { (CycleDay.earliest...100000).contains($0.key) && $0.value.valid && $0.value != Entry() }
    }

    func entry(_ day: Int) -> Entry { entries[day] ?? Entry() }
    mutating func set(_ value: Entry, on day: Int, today: Int) {
        guard day >= CycleDay.earliest, day <= today, value.valid else { return }
        entries[day] = value == Entry() ? nil : value
    }
    mutating func toggle(_ day: Int, today: Int) {
        var item = entry(day)
        item.flow = item.period ? 0 : 1
        set(item, on: day, today: today)
    }

    // One missed day does not split a period. Count only explicitly marked days.
    func history(through today: Int) -> [Period] {
        var periods: [Period] = []
        for day in entries.keys.sorted() where day <= today && entry(day).period {
            if let previous = periods.last, day - previous.last <= 2 {
                periods[periods.count-1].last = day
                periods[periods.count-1].count += 1
            } else {
                periods.append(Period(start: day, last: day, count: 1))
            }
        }
        return periods
    }

    struct Window: Equatable {
        let reference, intervals, spread, difference: Int
        var first: Int { reference - 5 }
        func contains(_ day: Int) -> Bool { (first...reference).contains(day) }
    }

    // This is a calendar reference only. It cannot establish whether ovulation occurred.
    func window(_ periods: [Period], today: Int) -> Window? {
        guard case let .range(start,_,median) = estimate(periods,today:today),
              periods.count >= 4, let latest = periods.last else { return nil }
        let starts = periods.suffix(7).map(\.start)
        let gaps = zip(starts.dropFirst(),starts).map { $0 - $1 }
        guard let low = gaps.min(), let high = gaps.max(), let recent = gaps.last,
              low >= 21, high <= 35, high - low <= 7 else { return nil }
        let result = Window(reference:latest.start + median - 13, intervals:gaps.count,
                            spread:high-low, difference:recent-median)
        guard latest.last < result.first, result.reference < start else { return nil }
        return result
    }

    /// A conservative display rule, not a clinical definition of regularity.
    func estimate(_ periods: [Period], today: Int) -> Estimate {
        guard predict, factors == 0, stage == 0 else { return .paused }
        let starts = periods.suffix(7).map(\.start)
        guard starts.count >= 3, let latest = periods.last else { return .few }
        guard !entries.contains(where: { $0.key >= latest.start && $0.key <= today && $0.value.test == 2 })
        else { return .paused }
        let gaps = zip(starts.dropFirst(), starts).map { $0 - $1 }.sorted()
        let low = gaps[0], high = gaps[gaps.count - 1]
        guard low >= 15, high <= 60, high - low <= 10 else { return .uneven }
        let median = (gaps[gaps.count/2] + gaps[(gaps.count-1)/2] + 1) / 2
        let start = latest.start + min(low, median - 2)
        let end = latest.start + max(high, median + 2)
        guard latest.last < start else { return .uneven }
        guard end >= today else { return .expired }
        return .range(start, end, median)
    }
}

/// The parent directory is excluded from backup before writing any data.
struct CycleFile {
    let directory: URL
    private var file: URL { directory.appendingPathComponent("log.json") }
    init(root: URL, owner: String?) throws {
        if let owner {
            directory = try AccountLocalFiles(support: root, owner: owner).directory(.cycles)
        } else {
            directory = root.appendingPathComponent("PartnerCycles-v1/device-only", isDirectory: true)
        }
    }
    private func verify(_ url: URL, type: FileAttributeType) throws -> Bool {
        do {
            let attrs = try FileManager.default.attributesOfItem(atPath: url.path)
            guard attrs[.type] as? FileAttributeType == type else { throw CocoaError(.fileReadCorruptFile) }
            return true
        } catch let error as CocoaError where [.fileReadNoSuchFile, .fileNoSuchFile].contains(error.code) {
            return false
        }
    }
    func load() throws -> CycleLog {
        guard try verify(directory.deletingLastPathComponent(), type: .typeDirectory),
              try verify(directory, type: .typeDirectory), try verify(file, type: .typeRegular) else { return CycleLog() }
        let value = try JSONDecoder().decode(CycleLog.self, from: Data(contentsOf: file))
        guard value.valid else { throw CocoaError(.fileReadCorruptFile) }
        return value
    }
    func replace(_ value: CycleLog, previous: CycleLog) throws {
        guard value.valid, try load() == previous else { throw CocoaError(.fileWriteUnknown) }
        let fm = FileManager.default
        if value == CycleLog() {
            if try verify(file, type: .typeRegular) { try fm.removeItem(at: file) }
            return
        }
        var folder = directory
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var resources = URLResourceValues()
        resources.isExcludedFromBackup = true
        try folder.setResourceValues(resources)
        let bytes = try JSONEncoder().encode(value)
        #if os(iOS)
        try bytes.write(to: file, options: [.atomic, .completeFileProtection])
        #else
        try bytes.write(to: file, options: .atomic)
        #endif
    }
}
