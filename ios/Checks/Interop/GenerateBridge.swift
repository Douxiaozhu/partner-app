import Foundation

@main
struct GenerateBridge {
    static func main() throws {
        let fm = FileManager.default
        let path = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        try fm.createDirectory(at: path, withIntermediateDirectories: true)
        let fixture = URL(fileURLWithPath: "Checks/Fixtures/android-1.7-v3.json")
        let source = try BackupTransfer.read(file: fixture, parent: path, checkImage: { !$0.isEmpty })
        var modified = source.snapshot
        modified.expenses[0].amount = Decimal(string:"0.000001")!
        let generated = try BackupTransfer.write(snapshot: modified, flavor: .android, mediaFolder: source.folder.url,
                                                  parent: path, filename: "swift-generated", checkImage: { !$0.isEmpty })
        try fm.copyItem(at: generated.file, to: path.appendingPathComponent("swift-generated.json"))
        print("Swift-generated Android-native transfer fixture exported.")
    }
}
