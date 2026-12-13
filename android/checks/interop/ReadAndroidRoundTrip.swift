import Foundation

@main
struct ReadAndroidRoundTrip {
    static func main() throws {
        let app = URL(fileURLWithPath: CommandLine.arguments[1])
        let root = URL(fileURLWithPath: CommandLine.arguments[2], isDirectory: true)
        let result = try BackupTransfer.read(file: app, parent: root, checkImage: { !$0.isEmpty })
        let diary = result.snapshot
        guard let appointment = diary.dates.first,
              appointment.endsAt.map({ milliseconds($0)==1768127056789 }) == true,
              milliseconds(appointment.when)==1768123456789,
              appointment.expenseReminder == true,
              diary.dates.count==2, diary.dates[1].noExpense == true,
              diary.archivedAt.map({ milliseconds($0)==1768127057789 }) == true,
              diary.expenses.first?.amount == Decimal(string: "0.000001"),
              let photo=diary.expenses.first?.photos?.first,
              appointment.photoAdded?[photo].map({ milliseconds($0)==1768123459789 }) == true,
              diary.photoIDs.count == 1,
              diary.special.first?.remind == true,
              diary.goals.first?.tasks.count == 1,
              diary.plans.first?.durationMinutes == 75 else {
            throw DiaryError.invalid("Android/Apple compatibility fields did not round-trip")
        }
        print("PASS: actual Swift v5 writer → Android Java v3 model/writer → Swift v3 reader preserves portable fields.")
    }
    static func milliseconds(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970*1000).rounded()) }
}
