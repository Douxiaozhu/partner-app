import Foundation
@main struct WholeDiaryDeltaChecks {
    static func main() {
        func check(_ expected:WholeDiaryDelta.Next,_ base:Int,_ original:String?,_ now:Int,_ dead:Bool,_ mine:String?,_ equal:Bool) {
            precondition(WholeDiaryDelta.plan(baseVersion:base,baseLocal:original,remoteVersion:now,tombstone:dead,local:mine,sameAsRemote:equal)==expected)
        }
        check(.remote,1,"base",2,false,"base",false)
        check(.push,2,"base",2,false,"local",false)
        check(.delete,2,"base",2,false,nil,false)
        check(.conflict,2,"base",3,false,"local",false)
        check(.conflict,1,nil,2,true,"from stale backup",false)
        check(.conflict,2,"base",1,false,"base",true)
        check(.nothing,2,"base",3,false,"matches server",true)
        check(.push,0,nil,0,false,"new",false)
        let initial = ["note": WholeDiaryDelta.Applied(version: 1, localDigest: "base")]
        let a = WholeDiaryDelta.acknowledged(initial, id: "note", base: 1, version: 2, localDigest: "first edit")!
        check(.push, a["note"]!.version, a["note"]!.localDigest, 2, false, "second edit", false)
        let b = WholeDiaryDelta.acknowledged(a, id: "new", base: 0, version: 1, localDigest: "new record")!
        check(.delete, b["new"]!.version, b["new"]!.localDigest, 1, false, nil, false)
        precondition(WholeDiaryDelta.acknowledged(a, id: "note", base: 1, version: 2, localDigest: "later edit") == a)
        precondition(WholeDiaryDelta.acknowledged(a, id: "note", base: 0, version: 1, localDigest: nil) == nil)
        precondition(WholeDiaryDelta.acknowledged(a, id: "note", base: 2, version: 4, localDigest: nil) == nil)
        let old = ["note": WholeDiaryDelta.Applied(version: 2, localDigest: "base"),
                   "photo": WholeDiaryDelta.Applied(version: 1, localDigest: "old part")]
        func receive(_ mine:[String:String],_ remote:[String:Int]) -> WholeDiaryDelta.ReceiveGate {
            WholeDiaryDelta.receiveGate(base:old,local:mine,remote:remote,photoChunks:["photo"])
        }
        precondition(receive(["note":"base"],["note":3,"photo":1,"new":1]) == .allow)
        precondition(receive(["note":"base"],["note":1,"photo":1]) == .incomplete)
        precondition(receive(["note":"base"],["note":3]) == .incomplete)
        precondition(receive(["note":"edited"],["note":3,"photo":1]) == .pendingLocal)
        precondition(receive([:],["note":3,"photo":1]) == .pendingLocal)
        precondition(receive(["note":"base","new-local":"draft"],["note":3,"photo":1]) == .pendingLocal)
        precondition(WholeDiaryDelta.receiveGate(base:[:],local:[:],remote:["note":2],photoChunks:[]) == .allow)
        print("PASS: local drafts/deletions, incomplete cloud snapshots, and restoring missing photo chunks")
        print("PASS: accepted edits and quick deletes remain queued with the correct base; duplicate ACK is idempotent")
        print("PASS: Swift diff keeps edits and tombstones safe")
    }
}
