import Foundation

@main
struct Apple5Fixture {
    static func main() throws {
        let fm = FileManager.default
        let path = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        try fm.createDirectory(at: path, withIntermediateDirectories: true)
        let source = try BackupTransfer.read(
            file: URL(fileURLWithPath: "Checks/Fixtures/android-1.7-v3.json"),
            parent: path, checkImage: { !$0.isEmpty })
        var snapshot = source.snapshot
        let date = snapshot.dates[0]
        snapshot.expenses[0].amount = Decimal(string: "0.000001")!
        let photo = try required(snapshot.expenses[0].photos?.first, "missing photo")
        snapshot.dates[0].photos = [photo]
        snapshot.dates[0].photoAdded = [photo: date.when.addingTimeInterval(3)]
        snapshot.dates.append(DateEntry(id: UUID(uuidString: "A1000000-0000-0000-0000-000000000006")!, title: "没有开支", when: date.when.addingTimeInterval(-7200), place: date.place, noExpense: true))
        snapshot.special = [SpecialDay(title: "测试周年", date: date.when.addingTimeInterval(86400), yearly: true, remind: true)]
        snapshot.wishes = [Wishlist(place: date.place, note: "保留的想去事项", priority: "高", photos: [photo])]
        snapshot.goals = [Goal(title: "陪伴", notes: "保留的愿望", photos: [photo], tasks: [Subtask(title: "待办子任务")])]
        snapshot.journals = [Journal(title: "时光胶囊", when: date.when, body: "测试正文", unlock: date.when.addingTimeInterval(3600))]
        snapshot.plans = [Plan(title: "计划", when: date.when.addingTimeInterval(7200), details: "私人备注",
                               calendarActivity: "散步", durationMinutes: 75,
                               calendarLink: CalendarPlanLink(eventID: "local event", marker: UUID()))]
        let flavor: BackupFlavor = CommandLine.arguments.count > 2 && CommandLine.arguments[2] == "android" ? .android : .ios
        let generated = try BackupTransfer.write(snapshot: snapshot, flavor: flavor, mediaFolder: source.folder.url,
                                                  parent: path, filename: "swift-generated", checkImage: { !$0.isEmpty })
        try fm.copyItem(at: generated.file, to: path.appendingPathComponent("swift-generated.json"))
    }

    static func required<T>(_ value: T?, _ note: String) throws -> T {
        guard let value else { throw DiaryError.invalid(note) }
        return value
    }
}
