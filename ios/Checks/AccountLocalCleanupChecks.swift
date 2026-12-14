import Foundation

@main struct AccountLocalCleanupChecks {
    static func main() async throws {
        let fm=FileManager.default
        let support=fm.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try fm.createDirectory(at:support,withIntermediateDirectories:true)
        defer { try? fm.removeItem(at:support) }
        func save(_ url: URL) throws {
            try fm.createDirectory(at:url.deletingLastPathComponent(),withIntermediateDirectories:true)
            try Data([17]).write(to:url)
        }

        let account=try AccountLocalFiles(support:support,owner:"account_a")
        let another=try AccountLocalFiles(support:support,owner:"account_ab")
        let reserved=try AccountLocalFiles(support:support,owner:"offline")
        let privateDiary=support.appendingPathComponent("BetweenUs/Diary.store")
        let privateTrack=support.appendingPathComponent("BetweenUsPrivateFootprints-v1/offline/private.json")
        let ownerlessLegacyStage=support.appendingPathComponent("BetweenUs/JournalSync/PartnerBackup-Legacy/x")
        for target in [privateDiary,privateTrack,ownerlessLegacyStage] { try save(target) }
        for group in AccountLocalFiles.Group.allCases {
            try save(account.directory(group).appendingPathComponent("owned"))
            try save(another.directory(group).appendingPathComponent("foreign"))
        }
        for invalid in ["","../account_ab","acc/other","acc\u{0000}","account_A"] {
            precondition((try? AccountLocalFiles(support:support,owner:invalid))==nil)
        }
        precondition(account.removePairedData() && account.removePairedData())
        for group in AccountLocalFiles.Group.allCases {
            precondition(!fm.fileExists(atPath:account.directory(group).path))
            precondition(fm.fileExists(atPath:another.directory(group).appendingPathComponent("foreign").path))
        }
        try save(reserved.directory(.footprints).appendingPathComponent("registered"))
        precondition(reserved.removePairedData())
        for target in [privateDiary,privateTrack,ownerlessLegacyStage] { precondition(fm.fileExists(atPath:target.path)) }
        try fm.createSymbolicLink(at:account.directory(.mirror),withDestinationURL:another.directory(.mirror))
        try save(account.directory(.outbox).appendingPathComponent("clear despite other error"))
        precondition(!account.removePairedData())
        precondition(!fm.fileExists(atPath:account.directory(.outbox).path))
        precondition(fm.fileExists(atPath:another.directory(.mirror).appendingPathComponent("foreign").path))
        print("PASS: account cleanup is idempotent, rejects symlinks, and keeps other accounts, offline tracks and the private diary")

        let chat=ContactChat.HistoryDisk(directory:support.appendingPathComponent("isolated-chat"))
        let alice="22222222-2222-4222-8222-222222222222"
        let bob="33333333-3333-4333-8333-333333333333"
        let circle=String(repeating:"a",count:64)
        let oldSpace="11111111-1111-4111-8111-111111111111"
        let otherOldSpace="44444444-4444-4444-8444-444444444444"
        let knownDelete="55555555-5555-4555-8555-555555555555"
        let row=ContactChat.Message(id:UUID().uuidString.lowercased(),seq:1,sender:alice,text:"Synthetic chat",sent:1)
        let page=ContactChat.Page(messages:[row],cursor:1,more:false)
        let legacy=try ContactChat.Scope(space:oldSpace,actor:alice,peer:bob,circle:circle)
        let own=try ContactChat.Scope(space:oldSpace,actor:alice,peer:bob,circle:circle,cacheOwner:account.owner)
        let ownOtherSpace=try ContactChat.Scope(space:knownDelete,actor:alice,peer:bob,circle:circle,cacheOwner:account.owner)
        let otherFlat=try ContactChat.Scope(space:otherOldSpace,actor:alice,peer:bob,circle:circle)
        let otherNew=try ContactChat.Scope(space:otherOldSpace,actor:alice,peer:bob,circle:circle,cacheOwner:another.owner)
        let knownFlat=try ContactChat.Scope(space:knownDelete,actor:alice,peer:bob,circle:circle)
        for scope in [legacy,otherNew,otherFlat,ownOtherSpace,knownFlat] {
            _=try await chat.append(page,after:0,in:scope)
        }
        let migrated=await chat.read(own)
        let noFlatCopy=await chat.read(legacy)
        precondition(migrated.messages==[row] && noFlatCopy.messages.isEmpty)
        let wiped=await chat.removeAccount(account.owner,knownLegacy:[.init(space:knownDelete,actor:alice,peer:bob)])
        precondition(wiped)
        let cleared=await chat.read(own)
        let clearedSecond=await chat.read(ownOtherSpace)
        let clearedKnown=await chat.read(knownFlat)
        let keptOther=await chat.read(otherNew)
        let keptFlat=await chat.read(otherFlat)
        precondition(cleared.messages.isEmpty && clearedSecond.messages.isEmpty && clearedKnown.messages.isEmpty)
        precondition(keptOther.messages==[row] && keptFlat.messages==[row])
        do {
            _=try await chat.append(page,after:0,in:own)
            preconditionFailure("deleted account history was recreated by a stale callback")
        } catch ContactChat.Failure.badScope {}
        print("PASS: authenticated legacy chat migration, all owned histories and exact legacy removal, no late writes")

        let event=CalendarPlanLink(eventID:"synthetic-event",marker:UUID())
        let linked=Plan(title:"Test linked plan",calendarLink:event)
        var item=linked
        do {
            try item.transition(to:.cancelled,removingEvent:{ _ in throw CocoaError(.fileReadNoSuchFile) })
            preconditionFailure("missing calendar event didn't report error")
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {}
        precondition(item==linked)
        try item.transition(to:.cancelled) // explicit diary-only fallback
        precondition(item.state == .cancelled && item.calendarLink==nil)
        var called=0
        item=linked
        try item.transition(to:.completed,removingEvent:{ _ in called+=1 })
        precondition(called==0 && item.state == .completed && item.calendarLink==event)
        item=linked
        try item.transition(to:.cancelled,removingEvent:{ precondition($0==event);called+=1 })
        precondition(called==1 && item.calendarLink==nil)
        precondition(!SnapshotShield.hides(lockEnabled:false,phase:.inactive))
        precondition(SnapshotShield.hides(lockEnabled:true,phase:.inactive))
        precondition(SnapshotShield.hides(lockEnabled:false,phase:.background))
        precondition(SnapshotShield.hides(lockEnabled:true,phase:.background))
        precondition(!SnapshotShield.hides(lockEnabled:true,phase:.foreground))
        print("PASS: missing calendar event is recoverable by diary-only cancellation; background shielding policy verified")
    }
}
