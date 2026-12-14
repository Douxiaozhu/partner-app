import Foundation

@main struct ChatHistoryChecks {
    static func main() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let space = "11111111-1111-4111-8111-111111111111"
        let alice = "22222222-2222-4222-8222-222222222222"
        let bob = "33333333-3333-4333-8333-333333333333"
        let circle = String(repeating: "a", count: 64)
        let scope = try ContactChat.Scope(space: space, actor: alice, peer: bob, circle: circle)
        let other = try ContactChat.Scope(space: space, actor: bob, peer: alice, circle: circle)
        let wrongKey = try ContactChat.Scope(space: space, actor: alice, peer: bob, circle: String(repeating: "b", count: 64))
        let disk = ContactChat.HistoryDisk(directory: folder)
        let demo = ContactChat.Message(id: UUID().uuidString.lowercased(), seq: 17, sender: alice, text: "Synthetic cache message", sent: 999)
        let peer = ContactChat.Message(id: UUID().uuidString.lowercased(), seq: 59, sender: bob, text: "Synthetic reply", sent: 1000)
        let page = ContactChat.Page(messages: [demo], cursor: 17, more: false)
        let tail = ContactChat.Page(messages: [peer], cursor: 59, more: false)
        let first = try await disk.append(page, after: 0, in: scope)
        precondition(first.messages == [demo])
        do {
            _ = try await disk.append(tail, after: 18, in: scope)
            preconditionFailure("skipped the persisted cursor")
        } catch ContactChat.Failure.badResponse {}
        let second = try await disk.append(tail, after: 17, in: scope)
        precondition(second.messages == [demo, peer])
        let reopened = ContactChat.HistoryDisk(directory: folder)
        let saved = await reopened.read(scope)
        precondition(saved.cursor == 59 && saved.messages == [demo, peer])
        let replay = try await reopened.append(tail, after: 17, in: scope)
        precondition(replay.messages == [demo, peer])
        let isolated = await reopened.read(other)
        let unreadable = await reopened.read(wrongKey)
        precondition(isolated.messages.isEmpty && unreadable.messages.isEmpty)
        let url = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).first!
        var bytes = try Data(contentsOf: url)
        precondition(bytes.range(of: Data(demo.text.utf8)) == nil)
        bytes[bytes.startIndex] ^= 1
        try bytes.write(to: url)
        let corrupt = await reopened.read(scope)
        precondition(corrupt.cursor == 0 && corrupt.messages.isEmpty)
        await reopened.remove(scope)
        precondition(!FileManager.default.fileExists(atPath: url.path))
        print("PASS: offline cache roundtrip, replay, cursor, isolation, ciphertext and corrupt-file recovery")
    }
}
