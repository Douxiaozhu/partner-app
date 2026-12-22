import Foundation
@main struct WholeDiaryOutboxChecks {
    // Write synchronously so a trap on a CI runner cannot hide the last test phase.
    private static func report(_ message: String) {
        FileHandle.standardError.write(Data("Outbox: \(message)\n".utf8))
    }
    static func check(_ condition:Bool,file:StaticString = #fileID,line:UInt = #line) {
        if !condition {
            report("check failed at \(file):\(line)")
            exit(1)
        }
    }
    private static func expectRejection(line: UInt = #line, _ action: () throws -> Void) throws {
        do { try action(); check(false, line:line) }
        catch is DiaryError {}
    }
    private static func checkCipherBounds(_ box: WholeDiaryOutbox, space: String, id: String) throws {
        func operation(_ cipher: String) -> WholeDiaryOutbox.Queued {
            .init(space:space, id:id, base:0, cipher:cipher, deleted:false)
        }
        let minimum = String(repeating:"Az0-_",count:7) + "bY9_"
        let maximum = String(repeating:"a",count:250_000)
        for cipher in [minimum, maximum] {
            let op = operation(cipher)
            try box.hold(op)
            check(try box.pending() == [op])
            check(try box.acknowledge(op,id:id,version:1))
        }
        for invalid in [String(minimum.dropLast()), maximum+"aa", minimum+"=", minimum+"+",
                        minimum+"/", minimum+"\n", minimum+"中"] {
            check(!SyncPilotWire.hasDiaryCipherFormat(invalid))
            try expectRejection { try box.hold(operation(invalid)) }
        }
        // Unpadded Base64URL cannot have a length of 1 modulo 4.
        try expectRejection { try box.hold(operation(minimum+"aa")) }
        check(try box.pending().isEmpty)
        print("PASS: diary cipher length limits, Base64URL alphabet and invalid residual length")
    }
    @MainActor static func main() async {
        do { try await run() }
        catch {
            // Never include operation data, account names or filesystem paths in CI.
            report("unexpected \(type(of:error)), code \((error as NSError).code)")
            exit(1)
        }
    }
    @MainActor private static func run() async throws {
        report("enqueue and reopen")
        let directory=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer {try? FileManager.default.removeItem(at:directory)}
        let scope="11111111-1111-4111-8111-111111111111"
        let id=String(repeating:"a",count:64)
        let op=WholeDiaryOutbox.Queued(space:scope,id:id,base:0,cipher:String(repeating:"b",count:40),deleted:false)
        let other=WholeDiaryOutbox.Queued(space:scope,id:id,base:0,cipher:String(repeating:"c",count:40),deleted:false)
        let one=try WholeDiaryOutbox(privateRoot:directory,account:"alice",space:scope)
        try one.hold(op)
        try one.hold(op)
        let reopened=try WholeDiaryOutbox(privateRoot:directory,account:"alice",space:scope)
        let second=try WholeDiaryOutbox(privateRoot:directory,account:"bobby",space:scope)
        report("account isolation and matching acknowledgements")
        check(try reopened.pending()==[op]);check(try second.pending().isEmpty)
        do{try reopened.hold(other);preconditionFailure("Replaced uncertain operation")}catch is DiaryError{}
        check(try !reopened.acknowledge(other,id:id,version:1))
        check(try !reopened.acknowledge(op,id:id,version:2))
        check(try reopened.acknowledge(op,id:id,version:1))
        check(try reopened.pending().isEmpty)
        try checkCipherBounds(reopened,space:scope,id:id)
        report("lost response and retry")
        try one.hold(op)
        var valid=true, sends=0
        let sender=WholeDiarySender(outbox:reopened,stillAuthorized:{valid},send:{request in
            sends += 1
            check(request == op)
            if sends == 1 {throw DiaryError.invalid("模拟收到确认前掉线")}
            return .init(id:id,version:1)
        })
        do{_ = try await sender.flush(maximum:1);preconditionFailure("Expected response loss")}catch is DiaryError{}
        check(try reopened.pending()==[op])
        valid=false
        do{_ = try await sender.flush(maximum:1);preconditionFailure("Expected stale lease to stop")}catch is DiaryError{}
        check(sends==1)
        valid=true
        let sent=try await sender.flush(maximum:1)
        check(sent==1 && sends==2)
        report("authorization changes during upload")
        try one.hold(other)
        let stale=WholeDiarySender(outbox:one,stillAuthorized:{valid},send:{request in
            check(request == other)
            valid=false
            return .init(id:id,version:1)
        })
        do { _ = try await stale.flush(maximum:1); preconditionFailure("Accepted stale response") }
        catch is DiaryError {}
        check(!valid)
        check(try reopened.pending()==[other])
        valid=true
        report("private operation quarantine")
        try one.hold(other)
        try reopened.quarantine(other)
        check(try one.pending().isEmpty)
        // Enumerate the known queue directory rather than all subpaths of the temporary root.
        let queue = directory.appendingPathComponent("journal-v4-outbox/alice/" + scope, isDirectory: true)
        let parked = try FileManager.default.contentsOfDirectory(at:queue,includingPropertiesForKeys:nil)
            .filter { $0.lastPathComponent.hasPrefix(other.id + ".private-") }
        check(parked.count == 1)
        let sealed = try Data(contentsOf:parked[0])
        check(try JSONDecoder().decode(WholeDiaryOutbox.Queued.self,from:sealed) == other)
        check(try await sender.flush(maximum:1) == 0)
        report("unconfirmed operation replacement")
        try one.hold(op)
        do {
            try reopened.removeUnsent(op,remoteVersion:1)
            preconditionFailure("Discarded an operation on an unverified base")
        } catch is DiaryError {}
        try reopened.removeUnsent(op,remoteVersion:0)
        check(try one.pending().isEmpty)
        let previous = try one.evidence()
        check(previous.map(\.op) == [op])
        try reopened.hold(other)
        check(try reopened.pending()==[other])
        check(try reopened.evidence().map(\.op)==[op])
        report("late acknowledgement cleanup")
        try reopened.finishEvidence(previous[0])
        check(try reopened.evidence().isEmpty)
        check(try reopened.pending()==[other])
        report("native digest persistence")
        let originalDigest=String(repeating:"d",count:64)
        let scopedID=String(repeating:"e",count:64)
        let provenance=WholeDiaryOutbox.Queued(space:scope,id:scopedID,base:1,cipher:String(repeating:"f",count:40),
                                              deleted:false,nativeDigest:originalDigest)
        try reopened.hold(provenance)
        let retained=try one.pending().first(where:{$0.id==scopedID})
        check(retained?.nativeDigest==originalDigest)
        try one.removeUnsent(provenance,remoteVersion:1)
        let uncertain=try reopened.evidence().first(where:{$0.op.id==scopedID})
        check(uncertain?.op.nativeDigest==originalDigest)
        report("account directory isolation")
        if let uncertain {
            let owner=queue.deletingLastPathComponent()
            let sibling=owner.deletingLastPathComponent().appendingPathComponent("bobby")
            try FileManager.default.createSymbolicLink(at:sibling,withDestinationURL:owner)
            try expectRejection { _ = try second.pending() }
            try expectRejection { _ = try second.evidence() }
            try expectRejection { try second.hold(provenance) }
            try expectRejection { try second.quarantine(other) }
            try expectRejection { try second.removeUnsent(other,remoteVersion:0) }
            try expectRejection { try second.finishEvidence(uncertain) }
            try expectRejection { _ = try second.acknowledge(other,id:id,version:1) }
            try FileManager.default.removeItem(at:sibling)
            check(try second.pending().isEmpty)
            // Both owners have valid queues with the same space, ID and sealed operation.
            try second.hold(provenance)
            try second.removeUnsent(provenance,remoteVersion:1)
            try expectRejection { try second.finishEvidence(uncertain) }
            check(try second.evidence().map(\.op)==[provenance])
            check(try one.pending()==[other])
            check(try one.evidence().map(\.op)==[provenance])

            // A saved URL can be stale by the time the acknowledgement arrives.
            let saved=queue.appendingPathComponent("saved")
            let fm=FileManager.default
            try fm.moveItem(at:uncertain.file,to:saved)
            try fm.createSymbolicLink(at:uncertain.file,withDestinationURL:saved)
            try expectRejection { try one.finishEvidence(uncertain) }
            try expectRejection { _ = try one.evidence() }
            try fm.removeItem(at:uncertain.file)
            try fm.moveItem(at:saved,to:uncertain.file)
        }
        report("private root alias")
        let alias = directory.appendingPathComponent("alias")
        try FileManager.default.createSymbolicLink(at:alias,withDestinationURL:directory)
        let aliasOutbox = try WholeDiaryOutbox(privateRoot:alias,account:"alice",space:scope)
        let throughAlias = try aliasOutbox.evidence().first(where:{$0.op.id==scopedID})
        check(throughAlias != nil)
        if let throughAlias { try reopened.finishEvidence(throughAlias) }
        check(try aliasOutbox.evidence().isEmpty)
        check(try second.evidence().map(\.op)==[provenance])
        print("PASS: private root aliases work while redirected queues and foreign evidence are rejected")
        print("PASS: a stale in-flight response cannot remove a pending operation")
        print("PASS: superseded unsent operation allows replacement and retains sealed late-ACK evidence")
        print("PASS: sealed private legacy operation removed from replay but kept locally")
        print("PASS: iOS outbox isolation, relaunch, exact retry and verified acknowledgement")
    }
}
