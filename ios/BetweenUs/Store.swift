import SwiftUI
import SwiftData
import Observation
import UniformTypeIdentifiers
import ImageIO
import UIKit
import UserNotifications

@Model
final class LocalRecord {
    @Attribute(.unique) var key: String
    var kind: String
    var payload: Data
    init(key: String, kind: String, payload: Data) {
        self.key = key
        self.kind = kind
        self.payload = payload
    }
}

enum SchemaOne: VersionedSchema {
    static let versionIdentifier = Schema.Version(1, 0, 0)
    static var models: [any PersistentModel.Type] { [LocalRecord.self] }
}

enum DiaryMigrations: SchemaMigrationPlan {
    static var schemas: [any VersionedSchema.Type] { [SchemaOne.self] }
    static var stages: [MigrationStage] { [] }
}

struct DiaryMirrorScope: Hashable {
    let account: String
    let space: UUID
    init(account: String, space: UUID) throws {
        guard account.range(of: #"\A[a-z][a-z0-9_]{3,23}\z"#, options: .regularExpression) != nil else {
            throw DiaryError.invalid("共同手帐账号无效。")
        }
        self.account=account; self.space=space
    }
}

@MainActor
@Observable
final class DiaryStore {
    let mirrorScope: DiaryMirrorScope?
    private(set) var nativeRevision = UUID()
    @ObservationIgnored private(set) var lastCommitWasLocal = false
    private(set) var syncCheckpoint: Data?
    private(set) var retired = false
    private let syncCheckpointKey = "journal-checkpoint-v1"
    @ObservationIgnored private var runsAlerts: Bool
    private let container: ModelContainer
    private let context: ModelContext
    private let folder: URL
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    @ObservationIgnored private var backupBusy = false
    private(set) var snapshot = Snapshot()
    var error: String?
    private(set) var mediaBytes = 0
    @ObservationIgnored private var persistedRows: [String: LocalRecord] = [:]
    @ObservationIgnored private var alertJob: Task<Void, Never>?
    @ObservationIgnored private var alertGeneration = 0

    init(mirrorScope: DiaryMirrorScope? = nil) throws {
        self.mirrorScope=mirrorScope; self.runsAlerts=(mirrorScope == nil)
        let fm = FileManager.default
        let support = try fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        var root = support.appendingPathComponent("BetweenUs", isDirectory: true)
        if let mirrorScope {
            root=try AccountLocalFiles(support:support,owner:mirrorScope.account).directory(.mirror)
                .appendingPathComponent(mirrorScope.space.uuidString.lowercased(),isDirectory:true)
        }
        try fm.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try root.setResourceValues(values)
        folder = root.appendingPathComponent("Media", isDirectory: true)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        let schema = Schema(versionedSchema: SchemaOne.self)
        let config = ModelConfiguration(schema: schema, url: root.appendingPathComponent("Diary.store"), cloudKitDatabase: .none)
        let store = try ModelContainer(for: schema, migrationPlan: DiaryMigrations.self, configurations: [config])
        container = store
        let editing = ModelContext(store)
        editing.autosaveEnabled = false
        context = editing
        try reload()
        pruneMedia(keeping: snapshot.photoIDs)
    }

    private func reload() throws {
        let rows = try context.fetch(FetchDescriptor<LocalRecord>())
        var initial = Snapshot()
        func read<T: Entry>(_ type: T.Type) throws -> [T] {
            try rows.filter { $0.kind == T.storageKind }.map { row in
                let value = try decoder.decode(type, from: row.payload)
                guard row.key == "\(T.storageKind):\(value.id.uuidString)" else {
                    throw DiaryError.invalid("发现不一致的本地记录。没有删除任何数据。")
                }
                return value
            }
        }
        let supported = Set(["profile", Place.storageKind, DateEntry.storageKind, Plan.storageKind,
                             Wishlist.storageKind, Goal.storageKind, SpecialDay.storageKind, Journal.storageKind,
                             Expense.storageKind, DiaryTodo.storageKind])
        guard rows.allSatisfy({
            if $0.kind == syncCheckpointKey { return mirrorScope != nil && $0.key == syncCheckpointKey && $0.payload.count <= 2*1024*1024 }
            return supported.contains($0.kind) && ($0.kind != "profile" || $0.key == "profile")
        }) else {
            throw DiaryError.invalid("本地数据包含不支持的版本。没有删除任何数据。")
        }
        if let p = rows.first(where: { $0.key == "profile" }) { initial.profile = try decoder.decode(Profile.self, from: p.payload) }
        initial.places = try read(Place.self)
        initial.dates = try read(DateEntry.self)
        initial.plans = try read(Plan.self)
        initial.wishes = try read(Wishlist.self)
        initial.goals = try read(Goal.self)
        initial.special = try read(SpecialDay.self)
        initial.journals = try read(Journal.self)
        initial.expenses = try read(Expense.self)
        initial.todos = try read(DiaryTodo.self)
        try initial.validate()
        persistedRows = Dictionary(uniqueKeysWithValues: rows.map { ($0.key, $0) })
        syncCheckpoint=persistedRows[syncCheckpointKey]?.payload
        snapshot = initial
    }

    /// Save the confirmed base without mutating the corresponding native record.
    /// The user may have edited or deleted it while the request was in flight.
    func saveSyncCheckpoint(_ payload: Data) throws {
        guard !retired, mirrorScope != nil, payload.count <= 2 * 1024 * 1024 else { throw WholeDiaryPull.failure() }
        guard syncCheckpoint != payload else { return }
        let row = persistedRows[syncCheckpointKey] ?? LocalRecord(key: syncCheckpointKey, kind: syncCheckpointKey, payload: payload)
        let exists = persistedRows[syncCheckpointKey] != nil
        if exists { row.payload = payload } else { context.insert(row) }
        do { try context.save() }
        catch { context.rollback(); throw error }
        persistedRows[syncCheckpointKey] = row
        syncCheckpoint = payload
    }

    func report(_ error: any Error) { self.error = L(error.localizedDescription) }

    func edit(media: [UUID: Data] = [:], _ change: (inout Snapshot) throws -> Void) throws {
        guard !retired else { throw DiaryError.invalid("手帐或账号已变化，已取消本次同步。") }
        guard snapshot.archivedAt == nil else { throw DiaryError.invalid("手帐已封存，只能浏览约会历史。") }
        guard !backupBusy else { throw DiaryError.invalid("正在处理备份，请稍后再修改手帐。") }
        var draft = snapshot
        try change(&draft)
        if mirrorScope != nil && draft.archivedAt != snapshot.archivedAt {throw DiaryError.invalid("封存仅适用于私人手帐。")}
        try commit(draft, media: media)
    }

    func retireDeletedAccount() {
        retired=true
        _=suspendLocalAlerts()
    }

    func suspendLocalAlerts() -> Task<Void, Never>? {
        runsAlerts=false
        alertGeneration += 1
        return alertJob
    }

    func resumeLocalAlerts(after prior: Task<Void,Never>?) {
        let own=alertJob
        alertJob=Task { if let own { await own.value }; if let prior { await prior.value } }
        runsAlerts=true
        syncLocalAlerts()
    }

    func replaceMirror(_ candidate: PreparedBackup, expecting revision: UUID,
                       checkpoint: Data? = nil, stillAuthorized: @MainActor () -> Bool) async throws {
        func checkScope() throws {
            guard !retired, mirrorScope != nil, nativeRevision == revision, stillAuthorized() else {
                throw DiaryError.invalid("手帐或账号已变化，已取消本次同步。")
            }
        }
        try checkScope()
        guard !backupBusy else { throw DiaryError.invalid("正在处理手帐，请稍后再同步。") }
        try candidate.snapshot.validate()
        backupBusy=true
        defer { backupBusy=false }
        let target=folder
        let work=Task.detached(priority:.userInitiated) {
            for id in candidate.snapshot.photoIDs {
                try Task.checkCancellation()
                let file=BackupTransfer.photoURL(in:candidate.folder.url,id:id)
                let bytes=try Data(contentsOf:file,options:.mappedIfSafe)
                guard Self.validImage(bytes) else { throw DiaryError.invalid("共同手帐照片无效，未更改本机手帐。") }
            }
            return try BackupTransfer.installMedia(candidate,into:target)
        }
        let installed=try await withTaskCancellationHandler(operation:{try await work.value},onCancel:{work.cancel()})
        do {
            try Task.checkCancellation()
            try checkScope()
            try commit(candidate.snapshot,media:[:],checkpoint:checkpoint)
        } catch {
            await Task.detached(priority:.utility) { BackupTransfer.remove(installed) }.value
            throw error
        }
    }

    private func commit(_ draft: Snapshot, media: [UUID: Data], checkpoint: Data? = nil) throws {
        if let checkpoint, mirrorScope == nil || checkpoint.count > 2*1024*1024 {
            throw DiaryError.invalid("同步检查点超出范围。")
        }
        try draft.validate()
        let previous = snapshot
        let currentPhotos = previous.photoIDs
        let desired = draft.photoIDs
        let fm = FileManager.default
        var newlyWritten: [URL] = []
        var inserted: [String: LocalRecord] = [:]
        var removedKeys: [String] = []
        do {
            let touchedPhotos = desired.subtracting(currentPhotos).union(desired.intersection(media.keys))
            for id in touchedPhotos {
                let url = mediaURL(id)
                if let bytes = media[id] {
                    guard Self.validImage(bytes) else { throw DiaryError.invalid("有一张照片无效或太大。") }
                    if fm.fileExists(atPath: url.path) {
                        guard try Data(contentsOf: url) == bytes else {
                            throw DiaryError.invalid("照片标识与现有照片冲突；现有数据未被覆盖。")
                        }
                    } else {
                        try bytes.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                        newlyWritten.append(url)
                    }
                } else if !fm.fileExists(atPath: url.path) {
                    throw DiaryError.invalid("无法找到需要保存的一张照片。")
                }
            }

            func write(_ key: String, kind: String, payload: Data) {
                if let row = persistedRows[key] { row.payload = payload }
                else {
                    let row = LocalRecord(key: key, kind: kind, payload: payload)
                    context.insert(row)
                    inserted[key] = row
                }
            }
            func apply<T: Entry & Equatable>(_ prior: [T], _ next: [T]) throws {
                let delta = RecordChanges(previous: prior, next: next)
                let kind = T.storageKind
                for id in delta.removed {
                    let key = "\(kind):\(id.uuidString)"
                    if let row = persistedRows[key] {
                        context.delete(row)
                        removedKeys.append(key)
                    }
                }
                for value in delta.changed {
                    try write("\(kind):\(value.id.uuidString)", kind: kind, payload: encoder.encode(value))
                }
            }
            if draft.profile != previous.profile || persistedRows["profile"] == nil {
                try write("profile", kind: "profile", payload: encoder.encode(draft.profile))
            }
            try apply(previous.places, draft.places)
            try apply(previous.dates, draft.dates)
            try apply(previous.plans, draft.plans)
            try apply(previous.wishes, draft.wishes)
            try apply(previous.goals, draft.goals)
            try apply(previous.special, draft.special)
            try apply(previous.journals, draft.journals)
            try apply(previous.expenses, draft.expenses)
            try apply(previous.todos, draft.todos)
            if let checkpoint { write(syncCheckpointKey,kind:syncCheckpointKey,payload:checkpoint) }
            if context.hasChanges { try context.save() }
            for (key, row) in inserted { persistedRows[key] = row }
            for key in removedKeys { persistedRows.removeValue(forKey: key) }
            if let checkpoint { syncCheckpoint=checkpoint }
            lastCommitWasLocal = checkpoint == nil
            snapshot = draft; nativeRevision=UUID()
        } catch {
            context.rollback()
            for file in newlyWritten { try? fm.removeItem(at: file) }
            throw error
        }
        if currentPhotos != desired { pruneMedia(keeping: desired) }
        syncLocalAlerts()
    }

    func requestExpenseReminderPermission() async {
        guard snapshot.archivedAt == nil else { return }
        do {
            let center = UNUserNotificationCenter.current()
            let current = await center.notificationSettings()
            if current.authorizationStatus == .notDetermined {
                let granted = try await center.requestAuthorization(options: [.alert, .sound])
                if !granted {
                    error = L("约会已保存。通知未开启，不会收到开支提醒。")
                }
            } else if current.authorizationStatus == .denied {
                error = L("约会已保存。通知未开启，不会收到开支提醒。")
            }
        } catch { report(error) }
        syncLocalAlerts()
    }

    func syncLocalAlerts() {
        guard runsAlerts else { return }
        alertGeneration += 1
        let generation = alertGeneration
        let previous = alertJob
        alertJob = Task { @MainActor [weak self] in
            if let previous { await previous.value }
            guard let self, self.runsAlerts, self.alertGeneration == generation else { return }
            let day = self.snapshot
            if day.archivedAt != nil {
                let center = UNUserNotificationCenter.current()
                center.removeAllPendingNotificationRequests()
                center.removeAllDeliveredNotifications()
                return
            }
            do { try await TodoAlerts.refresh(day.todos) } catch { self.report(error) }
            do { try await AnniversaryAlerts.refresh(day.special, relationshipStart: day.profile.relationshipStart()) } catch { self.report(error) }
            do { try await DateExpenseAlerts.refresh(day) } catch { self.report(error) }
        }
    }

    func mediaURL(_ id: UUID) -> URL { folder.appendingPathComponent(id.uuidString).appendingPathExtension("jpg") }

    private func pruneMedia(keeping: Set<UUID>) {
        let fm = FileManager.default
        var remainingBytes = 0
        let files = (try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey, .isRegularFileKey], options: [.skipsHiddenFiles])) ?? []
        for file in files where file.pathExtension == "jpg" {
            guard let id = UUID(uuidString: file.deletingPathExtension().lastPathComponent),
                  let values = try? file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey]),
                  values.isRegularFile == true else { continue }
            if !keeping.contains(id) {
                do { try fm.removeItem(at: file); continue } catch {}
            }
            remainingBytes += values.fileSize ?? 0
        }
        mediaBytes = remainingBytes
    }

    nonisolated static func validImage(_ data: Data) -> Bool {
        autoreleasepool {
            guard (4...12 * 1024 * 1024).contains(data.count),
                  data.prefix(2).elementsEqual([255, 216]),
                  data.suffix(2).elementsEqual([255, 217]),
                  let source = CGImageSourceCreateWithData(data as CFData, [
                      kCGImageSourceShouldCache: false
                  ] as CFDictionary),
                  let imageType = CGImageSourceGetType(source),
                  (imageType as String) == UTType.jpeg.identifier,
                  let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
                  let width = properties[kCGImagePropertyPixelWidth] as? Int,
                  let height = properties[kCGImagePropertyPixelHeight] as? Int,
                  (1...3000).contains(width), (1...3000).contains(height),
                  CGImageSourceGetStatus(source) == .statusComplete else { return false }
            let small = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceThumbnailMaxPixelSize: 64,
                kCGImageSourceShouldCacheImmediately: true
            ] as CFDictionary)
            return small != nil && CGImageSourceGetStatusAtIndex(source, 0) == .statusComplete
        }
    }

    nonisolated static func normalizedPhoto(_ data: Data) throws -> Data {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 2200
              ] as CFDictionary) else {
            throw DiaryError.invalid("这张照片暂时无法读取。请确认照片已下载到手机。")
        }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(output as CFMutableData, UTType.jpeg.identifier as CFString, 1, nil) else {
            throw DiaryError.invalid("无法创建本地照片。")
        }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: 0.82] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw DiaryError.invalid("无法保存本地照片。") }
        return output as Data
    }

    func exportBackup(flavor: BackupFlavor) async throws -> BackupExport {
        guard !backupBusy else { throw DiaryError.invalid("正在处理备份，请稍后再修改手帐。") }
        backupBusy = true
        defer { backupBusy = false }
        let current = snapshot, media = folder
        let filename = (flavor == .ios ? "Partner-iOS-" : "Partner-Android-") + FXMath.day(.now)
        let work = Task.detached(priority: .userInitiated) {
            try BackupTransfer.write(snapshot: current, flavor: flavor, mediaFolder: media,
                                     parent: FileManager.default.temporaryDirectory, filename: filename,
                                     checkImage: Self.validImage)
        }
        return try await withTaskCancellationHandler(operation: { try await work.value }, onCancel: { work.cancel() })
    }

    func readBackup(_ url: URL) async throws -> PreparedBackup {
        let work = Task.detached(priority: .userInitiated) {
            let accessed = url.startAccessingSecurityScopedResource()
            defer { if accessed { url.stopAccessingSecurityScopedResource() } }
            let coordinator = NSFileCoordinator()
            var coordinationError: NSError?
            var result: Result<PreparedBackup, Error>?
            coordinator.coordinate(readingItemAt: url, options: [], error: &coordinationError) { source in
                result = Result {
                    try BackupTransfer.read(file: source, parent: FileManager.default.temporaryDirectory,
                                            checkImage: Self.validImage)
                }
            }
            if let coordinationError { throw coordinationError }
            guard let result else { throw DiaryError.invalid("备份不是有效的文件。") }
            return try result.get()
        }
        return try await withTaskCancellationHandler(operation: { try await work.value }, onCancel: { work.cancel() })
    }

    func restore(_ backup: PreparedBackup) async throws {
        guard mirrorScope == nil else { throw DiaryError.invalid("请在私人手帐中恢复备份。") }
        guard snapshot.archivedAt == nil else { throw DiaryError.invalid("手帐已封存，不能替换历史记录。") }
        guard !backupBusy else { throw DiaryError.invalid("正在处理备份，请稍后再修改手帐。") }
        backupBusy = true
        defer { backupBusy = false }
        var replacement = backup.snapshot
        replacement.profile.locked = snapshot.profile.locked
        for i in replacement.plans.indices { replacement.plans[i].calendarLink = nil }
        let target = folder
        let work = Task.detached(priority: .userInitiated) { try BackupTransfer.installMedia(backup, into: target) }
        let installed = try await withTaskCancellationHandler(operation: { try await work.value }, onCancel: { work.cancel() })
        do {
            try Task.checkCancellation()
            try commit(replacement, media: [:])
        } catch {
            await Task.detached(priority: .utility) { BackupTransfer.remove(installed) }.value
            throw error
        }
    }

}

enum AnniversaryAlerts {
    private static let prefix = "betweenus-day-"

    @MainActor static func request() async throws -> Bool {
        let center = UNUserNotificationCenter.current()
        return try await center.requestAuthorization(options: [.alert, .sound])
    }

    @MainActor static func refresh(_ days: [SpecialDay], relationshipStart: Date?, now: Date = .now) async throws {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        let existing = await center.pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix(prefix) }
        guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else {
            center.removePendingNotificationRequests(withIdentifiers: existing)
            return
        }
        let calendar = DiaryCalendar.calendar
        struct Occurrence {
            let id: String
            let at: Date
            let original: Date
            let yearly: Bool
            let relationship: Bool
        }
        func upcomingTime(nextDay: (Date) -> Date?, yearly: Bool) -> Date? {
            guard let day = nextDay(now),
                  let at = calendar.date(bySettingHour: 9, minute: 0, second: 0, of: day) else { return nil }
            if at > now { return at }
            guard yearly, let tomorrow = calendar.date(byAdding: .day, value: 1, to: now),
                  let next = nextDay(tomorrow) else { return nil }
            return calendar.date(bySettingHour: 9, minute: 0, second: 0, of: next)
        }
        let list = days.filter(\.remind).compactMap { day -> Occurrence? in
            guard let time = upcomingTime(nextDay: { cursor in
                DiaryCalendar.next(day.date, yearly: day.yearly, from: cursor, calendar: calendar)
            }, yearly: day.yearly) else { return nil }
            return Occurrence(id: prefix + day.id.uuidString, at: time, original: day.date,
                              yearly: day.yearly, relationship: false)
        }
        var relationship: Occurrence?
        if let start = relationshipStart,
           let at = upcomingTime(nextDay: { cursor in
               DiaryCalendar.nextRelationshipAnniversary(start, from: cursor, calendar: calendar)
           }, yearly: true) {
            relationship = Occurrence(id: prefix + "relationship", at: at, original: start, yearly: true, relationship: true)
        }
        var selected = Array(list.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.prefix(relationship == nil ? 24 : 23))
        if let relationship { selected.append(relationship) }
        let requested = Set(selected.map(\.id))
        center.removePendingNotificationRequests(withIdentifiers: existing.filter { !requested.contains($0) })
        for item in selected {
            let message = UNMutableNotificationContent()
            message.title = L("我们的纪念日")
            message.body = item.relationship ? L("今天是你们的恋爱周年纪念日。") : L("今天有一个特别的日子。")
            message.sound = .default
            // February 29 uses an individually scheduled date for the Feb 28 fallback.
            let original = calendar.dateComponents([.month, .day], from: item.original)
            let endOfNextCycle = calendar.date(byAdding: .year, value: 1, to: now) ?? .distantFuture
            let recurring = item.yearly && !(original.month == 2 && original.day == 29) && item.at <= endOfNextCycle
            let fields: Set<Calendar.Component> = recurring ? [.month, .day, .hour, .minute] : [.year, .month, .day, .hour, .minute]
            let components = calendar.dateComponents(fields, from: item.at)
            try await center.add(UNNotificationRequest(identifier: item.id, content: message,
                trigger: UNCalendarNotificationTrigger(dateMatching: components, repeats: recurring)))
        }
    }

}


enum DateExpenseAlerts {
    static let prefix = "betweenus-expense-"
    private static let scheduledKey = "expense-alerts-scheduled-v1"

    @MainActor static func refresh(_ snapshot: Snapshot, now: Date = .now) async throws {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        let allowed = settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
        let possible = allowed ? snapshot.expenseReminderQueue(now: now, limit: Int.max) : []
        let existing = await center.pendingNotificationRequests()
        let delivered = await center.deliveredNotifications()
        let existingIDs = Set(existing.map(\.identifier).filter { $0.hasPrefix(prefix) })
        let deliveredIDs = Set(delivered.map { $0.request.identifier }.filter { $0.hasPrefix(prefix) })
        let preferences = UserDefaults.standard
        var scheduled = (preferences.dictionary(forKey: scheduledKey) as? [String: Double] ?? [:])
            .filter { $0.value >= now.timeIntervalSinceReferenceDate - 172_800 }
        let tagged = possible.map { reminder in
            (id: reminder.id, due: reminder.due, key: prefix + reminder.id.uuidString + "-" +
                String(reminder.due.timeIntervalSinceReferenceDate.bitPattern, radix: 16))
        }
        let eligible = Set(tagged.map(\.key))
        let jobs = tagged.filter { job in
            job.due > now || existingIDs.contains(job.key) ||
                (scheduled[job.key] == nil && !deliveredIDs.contains(job.key))
        }.prefix(12)
        let desired = Set(jobs.map(\.key))
        let dropped = existingIDs.subtracting(desired)
        center.removePendingNotificationRequests(withIdentifiers: Array(dropped))
        center.removeDeliveredNotifications(withIdentifiers: Array(deliveredIDs.subtracting(eligible)))
        // A future request canceled before its end may be reinstated, including as an overdue alert.
        for key in dropped where (scheduled[key] ?? 0) > now.timeIntervalSinceReferenceDate { scheduled.removeValue(forKey: key) }
        defer { preferences.set(scheduled, forKey: scheduledKey) }
        for job in jobs {
            if existingIDs.contains(job.key) { continue }
            let message = UNMutableNotificationContent()
            message.title = L("伴侣")
            message.body = L("约会已结束，记一下这次的开支吧。")
            message.sound = .default
            message.userInfo = ["expenseDate": job.id.uuidString]
            let delay = max(2, job.due.timeIntervalSinceNow)
            let request = UNNotificationRequest(identifier: job.key, content: message,
                trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false))
            try await center.add(request)
            scheduled[job.key] = max(job.due.timeIntervalSinceReferenceDate, now.timeIntervalSinceReferenceDate)
        }
    }
}


@MainActor @Observable final class DeviceSettings {
    private static let lockSlot="device-app-lock-v1"
    private let defaults:UserDefaults
    private var lockChoice:Bool?
    private(set) var language:SupportedLocale
    private(set) var theme:String
    var unlocked=false
    var locked:Bool {lockChoice ?? false}

    init(legacy:Profile,defaults:UserDefaults = .standard) throws {
        self.defaults=defaults
        language=defaults.string(forKey:"partner.device.language").flatMap(SupportedLocale.init(rawValue:))
            ?? legacy.language ?? SupportedLocale.preferred(Locale.preferredLanguages)
        theme=ThemePalette.find(defaults.string(forKey:"partner.device.theme") ?? legacy.theme).id
        lockChoice=try DeviceLockPreference.storedChoice(SharedKeychain.get(Self.lockSlot))
        try preserveLegacyLock(legacy.locked)
        AppCopy.current=language
    }

    // Only migrate an older affirmative, and never overwrite an explicit choice.
    func preserveLegacyLock(_ old:Bool) throws {
        if DeviceLockPreference.shouldMigrate(lockChoice,legacyLocked:old) {
            try SharedKeychain.put(Self.lockSlot,"on")
            lockChoice=true
            unlocked=false
        }
    }

    func setLockAfterVerification(_ desired:Bool) throws {
        try SharedKeychain.put(Self.lockSlot,desired ? "on" : "off")
        unlocked=true
        lockChoice=desired
    }

    func applyAppearance(theme:String,language:SupportedLocale) {
        AppCopy.current=language
        defaults.set(language.rawValue,forKey:"partner.device.language")
        defaults.set(theme,forKey:"partner.device.theme")
        self.language=language
        self.theme=ThemePalette.find(theme).id
    }
}

@MainActor @Observable final class DiaryWorkspace {
    struct Lease {
        let claim: UUID
        let scope: DiaryMirrorScope
        let store: DiaryStore
    }
    let original: DiaryStore
    let device:DeviceSettings
    private(set) var active: DiaryStore
    @ObservationIgnored private var verified: Lease?
    @ObservationIgnored private var mirrors: [DiaryMirrorScope:DiaryStore]=[:]
    @ObservationIgnored private var retiredOwners: Set<String> = []
    init(local: DiaryStore) throws {
        original=local;active=local
        device=try DeviceSettings(legacy:local.snapshot.profile)
    }

    /// Requires a verified current session, scope and consent before calling. Does not mount an empty draft.
    func prepareVerified(account:String, space:UUID) throws -> Lease {
        guard !retiredOwners.contains(account) else { throw CancellationError() }
        let scope=try DiaryMirrorScope(account:account,space:space)
        if let verified, verified.scope==scope { return verified }
        parkShared()
        let store:DiaryStore
        if let existing=mirrors[scope] { store=existing }
        else { store=try DiaryStore(mirrorScope:scope); mirrors[scope]=store }
        try device.preserveLegacyLock(store.snapshot.profile.locked)
        let lease=Lease(claim:UUID(),scope:scope,store:store)
        verified=lease
        return lease
    }

    func install(_ candidate: PreparedBackup, lease: Lease, expecting mirrorRevision: UUID,
                 originalRevision: UUID? = nil, checkpoint: Data? = nil) async throws {
        func eligible() -> Bool {
            verified?.claim == lease.claim && (originalRevision.map { $0 == original.nativeRevision } ?? true)
        }
        try await lease.store.replaceMirror(candidate,expecting:mirrorRevision,checkpoint:checkpoint,stillAuthorized:eligible)
        guard eligible() else { throw DiaryError.invalid("共同手帐账号已变化。") }
        select(lease.store)
    }

    private func select(_ store: DiaryStore) {
        guard active !== store else { return }
        let finishing=active.suspendLocalAlerts()
        active=store
        store.resumeLocalAlerts(after:finishing)
    }

    func parkShared() { verified=nil; select(original) }

    func retireDeletedAccount(_ account: String) {
        retiredOwners.insert(account)
        let owned=mirrors.keys.filter { $0.account==account }
        for scope in owned { mirrors.removeValue(forKey:scope)?.retireDeletedAccount() }
        if active.mirrorScope?.account==account { select(original) }
        if verified?.scope.account==account { verified=nil }
    }
}
