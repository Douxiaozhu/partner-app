import Foundation

@main struct ApplePeer {
    typealias Reply = SyncPilotWire.DiaryReply
    typealias Pull = WholeDiaryPull

    // stdin and stdout are private pipes to the in-memory Worker, never a network endpoint.
    static func exchange(_ request: String) throws -> Reply {
        FileHandle.standardOutput.write(Data((request + "\n").utf8))
        guard let line = readLine() else { throw Pull.failure() }
        return try JSONDecoder().decode(Reply.self, from:Data(line.utf8))
    }

    static func seed() throws -> Snapshot {
        let time = Date(timeIntervalSince1970: 1_798_000_000)
        var book = Snapshot()
        let place = try book.resolve(name:"测试公园", city:"杭州")
        book.wishes = [Wishlist(place:place, note:"一起去")]
        book.dates = [DateEntry(title:"散步", when:time, place:place)]
        book.expenses = [
            Expense(kind:.date, title:"午餐", amount:25, currency:"CNY", date:time,
                    dateID:book.dates[0].id, category:"餐饮"),
            Expense(kind:.gift, title:"私密礼物", amount:77, currency:"CNY", date:time,
                    category:"礼物", note:"仅 Apple 本机", photos:[UUID()])
        ]
        return book
    }

    @MainActor static func main() async throws {
        let binding = try SharedCipher.splitBundle(readLine() ?? "")
        let scope = try Pull.Scope(account:"apple", space:binding.space)
        let circle = binding.spaceKey
        let root = URL(fileURLWithPath:FileManager.default.currentDirectoryPath, isDirectory:true)
        let initial = CommandLine.arguments[1] == "seed"
        func queue() throws -> WholeDiaryOutbox {
            try WholeDiaryOutbox(privateRoot:root, account:scope.account, space:scope.space)
        }
        func pull(after: Pull.Checkpoint? = nil) async throws -> Pull.Checkpoint {
            try await Pull.fetch(scope:scope, circle:circle, token:"offline", after:after,
                status:{ _ in try exchange("status") },
                page:{ _, cursor, _ in try exchange("pull \(cursor)") })
        }

        let outbox = try queue()
        var book: Snapshot
        var base: Pull.Checkpoint?
        if initial {
            book = try seed()
        } else {
            let incoming = try await pull()
            precondition(incoming.complete && incoming.serverLive && incoming.cursor == 6)
            let prepared = try await Pull.prepare(incoming, scope:scope, keeping:Snapshot(),
                                                  privateParent:root, checkImage:{ _ in false })
            book = prepared.snapshot
            precondition(book.expenses.count == 1 && book.expenses[0].amount == 25)
            precondition(book.dates.count == 1 && book.dates[0].id == book.expenses[0].dateID)
            precondition(book.wishes.count == 1 && book.wishes[0].dateLink == book.dates[0].id)
            precondition(book.journals.count == 1 && book.journals[0].body == "安卓新增 🌿")
            precondition(book.journals[0].when == Date(timeIntervalSince1970:1_798_000_123))
            book.journals[0].body = "手机端已收到 🌿"
            precondition(book.setWishVisited(book.wishes[0].id, visited:false))
            base = incoming
        }

        let projection = try WholeDiaryProjection.records(book)
        precondition(projection.photoIDs.isEmpty && projection.packets.count == (initial ? 4 : 5))
        for packet in projection.packets {
            precondition(!String(decoding:packet.plaintext, as:UTF8.self).contains("仅 Apple 本机"))
            if !initial && !["journals","wishes"].contains(packet.collection) { continue }
            let id = try SharedCipher.diaryID(collection:packet.collection, stableID:packet.stableID, circle:circle)
            let version = base?.revision(for:id) ?? 0
            let cipher = try SharedCipher.sealDiary(space:scope.space, id:id, version:version+1,
                                                     circle:circle, plaintext:packet.plaintext)
            try outbox.hold(.init(space:scope.space, id:id, base:version, cipher:cipher, deleted:false))
        }
        var dropReceipt = initial
        func sender(_ box: WholeDiaryOutbox) -> WholeDiarySender {
            WholeDiarySender(outbox:box, stillAuthorized:{ true }, send:{ op in
                let result = try exchange(String(decoding:JSONEncoder().encode(op), as:UTF8.self))
                if dropReceipt { dropReceipt = false; throw URLError(.networkConnectionLost) }
                guard let id = result.id, let version = result.version else { throw Pull.failure() }
                return .init(id:id, version:version)
            })
        }
        if initial {
            let before = try outbox.pending()
            do { _ = try await sender(outbox).flush(maximum:4); preconditionFailure("Expected lost response") }
            catch let error as URLError where error.code == .networkConnectionLost {}
            let after = try queue().pending()
            precondition(before == after && after.count == 4)
        }
        let sent = try await sender(queue()).flush(maximum:4)
        let remaining = try outbox.pending()
        precondition(sent == (initial ? 4 : 2) && remaining.isEmpty)
        if let base {
            let updated = try await pull(after:base)
            precondition(updated.complete && updated.cursor == 8 && updated.IDs().count == 5)
            let next = try await Pull.prepare(updated, scope:scope, keeping:book,
                                              privateParent:root, checkImage:{ _ in false })
            precondition(next.snapshot.wishes == book.wishes && next.snapshot.journals == book.journals)
        }
    }
}
