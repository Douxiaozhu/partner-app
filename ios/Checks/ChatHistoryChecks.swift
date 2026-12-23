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
        let next = ContactChat.Message(id: UUID().uuidString.lowercased(),seq:77,sender:alice,text:"New arrival",sent:1010)
        let overlapping=try await reopened.append(.init(messages:[peer,next],cursor:77,more:false),after:17,in:scope)
        precondition(overlapping.messages == [demo,peer,next])
        try await reopened.saveReceipts(peerRead:[17,59,777],localSeen:[59,17,999],in:scope)
        let receiptHistory=await ContactChat.HistoryDisk(directory:folder).read(scope)
        precondition(receiptHistory.peerRead==[17] && receiptHistory.localSeen==[59])
        let replayed = ContactChat.Message(id:next.id,seq:78,sender:alice,text:next.text,sent:1011)
        let once = try await reopened.append(.init(messages:[replayed],cursor:78,more:false),after:77,in:scope)
        precondition(once.messages==[demo,peer,next] && once.cursor==78)
        let consumed = await ContactChat.HistoryDisk(directory:folder).read(scope)
        precondition(consumed.cursor==78 && consumed.messages.count==3)
        let conflict = ContactChat.Message(id:next.id,seq:79,sender:alice,text:"different",sent:1012)
        do {
            _=try await reopened.append(.init(messages:[conflict],cursor:79,more:false),after:78,in:scope)
            preconditionFailure("same sender reused a wire ID for different content")
        } catch ContactChat.Failure.badResponse {}
        let collision = ContactChat.Message(id:next.id,seq:79,sender:bob,text:"peer",sent:1013)
        let both = try await reopened.append(.init(messages:[collision],cursor:79,more:false),after:78,in:scope)
        precondition(both.cursor==79 && both.messages==[demo,peer,next,collision])
        print("PASS: same-sender ID replay suppressed across relaunch, conflicting body rejected, independent peer ID retained")
        let discarded=ContactChat.Message(id:UUID().uuidString.lowercased(),seq:78,sender:alice,text:"Before cap",sent:1020)
        let batch=(79...10_080).map { seq in ContactChat.Message(id:UUID().uuidString.lowercased(),seq:Int64(seq),sender:alice,text:"Cache capacity",sent:1020) }
        let capped=try await reopened.append(.init(messages:[discarded]+batch,cursor:10_080,more:false),after:77,in:scope)
        precondition(capped.messages.count==10_000 && capped.messages.first?.seq==81 && capped.cursor==10_080)
        precondition(capped.localSeen==[] && capped.peerRead==[])
        let url = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).first!
        var bytes = try Data(contentsOf: url)
        precondition(bytes.range(of: Data(demo.text.utf8)) == nil)
        bytes[bytes.startIndex] ^= 1
        try bytes.write(to: url)
        let corrupt = await reopened.read(scope)
        precondition(corrupt.cursor == 0 && corrupt.messages.isEmpty)
        await reopened.remove(scope)
        precondition(!FileManager.default.fileExists(atPath: url.path))
        print("PASS: overlapped pages, encrypted receipt state, and old-row cache eviction")
        print("PASS: offline cache roundtrip, replay, cursor, isolation, ciphertext and corrupt-file recovery")
    }
}
