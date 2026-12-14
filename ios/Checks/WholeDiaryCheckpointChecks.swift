import Foundation
@main struct WholeDiaryCheckpointChecks {
    static func main() async throws {
        let space="11111111-1111-4111-8111-111111111111"
        let scope=try WholeDiaryPull.Scope(account:"alice",space:space)
        let other=try WholeDiaryPull.Scope(account:"bobby",space:space)
        func response(_ json: [String:Any])throws->SyncPilotWire.DiaryReply {
            try JSONDecoder().decode(SyncPilotWire.DiaryReply.self,from:JSONSerialization.data(withJSONObject:json))
        }
        func state(_ live:Bool)throws->SyncPilotWire.DiaryReply {
            try response(["space":space,"ready":true,"consented":true,"imported":live,"live":live])
        }
        let phase=try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-a-live-token",status:{_ in try state(false)},
            page:{_,cursor,_ in try response(["space":space,"rows":[],"cursor":cursor,"more":false])})
        precondition(phase.cursor==0 && !phase.serverLive)
        do {
            _ = try await WholeDiaryPull.prepare(phase,scope:scope,keeping:Snapshot(),privateParent:FileManager.default.temporaryDirectory,checkImage:{_ in true})
            preconditionFailure("Incomplete import mounted")
        }catch is DiaryError{}
        do {
            _ = try await WholeDiaryPull.fetch(scope:other,circle:"test",token:"not-a-live-token",after:phase,status:{_ in preconditionFailure("Wrong account reached network")})
            preconditionFailure("Cross-account checkpoint reused")
        }catch is DiaryError{}
        do {
            _ = try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-a-live-token",status:{_ in try state(true)},
                page:{_,cursor,_ in try response(["space":space,"rows":[],"cursor":cursor+1,"more":true])})
            preconditionFailure("Invalid cursor accepted")
        }catch is DiaryError{}
        let recordID="a1234567-1111-4111-8111-111111111111"
        let enc=try JSONSerialization.data(withJSONObject:["collection":"journals","value":["id":recordID,"title":"测试回忆","when":1700000000000,"body":"fixture","photos":[] as [String]]]).base64EncodedString()
        let key=try SharedCipher.diaryID(collection:"journals",stableID:recordID,circle:"test")
        let row:[String:Any]=["id":key,"version":2,"seq":4,"cipher":enc,"deleted":0]
        let staged=try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-a-live-token",status:{_ in try state(true)},
            page:{_,_,_ in try response(["space":space,"rows":[row],"cursor":4,"more":false])})
        precondition(staged.cursor==4 && staged.revision(for:key)==2)
        let child=try await WholeDiaryPull.prepare(staged,scope:scope,keeping:Snapshot(),privateParent:FileManager.default.temporaryDirectory,checkImage:{_ in true})
        precondition(child.snapshot.journals.count==1)
        let rebuilt=try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-a-live-token",after:nil,status:{_ in try state(true)},
            page:{_,cursor,_ in
                precondition(cursor==0,"a manual rebuild must request from revision zero")
                return try response(["space":space,"rows":[row],"cursor":4,"more":false])
            })
        let rebuiltBook=try await WholeDiaryPull.prepare(rebuilt,scope:scope,keeping:Snapshot(),
            privateParent:FileManager.default.temporaryDirectory,checkImage:{_ in true},localOnlyPhotos:[:])
        precondition(rebuiltBook.snapshot.journals.first?.title=="测试回忆")
        let replacement=try WholeDiaryProjection.packet("journals",stableID:recordID,value:["id":recordID,"title":"保留本机版本","when":1700000000000,"body":"conflict","photos":[] as [String]])
        let concurrent=try await WholeDiaryPull.prepare(staged,scope:scope,keeping:Snapshot(),
            privateParent:FileManager.default.temporaryDirectory,checkImage:{_ in true},retaining:[key],overlay:[key:replacement])
        precondition(concurrent.snapshot.journals.first?.title=="保留本机版本")
        let keptDelete=try await WholeDiaryPull.prepare(staged,scope:scope,keeping:Snapshot(),
            privateParent:FileManager.default.temporaryDirectory,checkImage:{_ in true},retaining:[key])
        precondition(keptDelete.snapshot.journals.isEmpty && staged.hasLiveRecord(key))
        let photoID=UUID(uuidString:"c1111111-1111-4111-8111-111111111111")!
        let bytes=Data([255,216,12,13,255,217])
        let stageRoot=try BackupTemporaryFolder(parent:FileManager.default.temporaryDirectory)
        var media:[WholeDiaryProjection.Packet]=[]
        try WholeDiaryProjection.scanPhoto(bytes,id:photoID) { media.append($0) }
        let chunk=media[0]
        let photoKey=try SharedCipher.diaryID(collection:"media",stableID:chunk.stableID,circle:"test")
        let photoRow:[String:Any]=["id":photoKey,"version":1,"seq":1,"cipher":chunk.plaintext.base64EncodedString(),"deleted":0]
        let knownStatus=try state(true)
        let photoInbox=try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-live",statusBefore:knownStatus,stagingRoot:stageRoot.url,
            status:{_ in try state(true)},page:{_,_,_ in try response(["space":space,"rows":[photoRow],"cursor":1,"more":false])})
        precondition(photoInbox.hasPhotoPart(photoKey))
        let piece=try photoInbox.photoPart(photoKey)
        precondition(piece?.bytes==bytes)
        let folders=try FileManager.default.contentsOfDirectory(at:stageRoot.url,includingPropertiesForKeys:nil)
        precondition(folders.count==1)
        let stagedFiles=try FileManager.default.contentsOfDirectory(at:folders[0],includingPropertiesForKeys:nil)
        let raw=try Data(contentsOf:stagedFiles[0])
        precondition(stagedFiles.count==1 && raw==bytes)
        var bad=row
        bad["seq"]=5
        do {
            _ = try await WholeDiaryPull.fetch(scope:scope,circle:"test",token:"not-a-live-token",after:staged,status:{_ in try state(true)},
                page:{_,_,_ in try response(["space":space,"rows":[bad],"cursor":5,"more":false])})
            preconditionFailure("Non-increasing version accepted")
        }catch is DiaryError{}
        print("PASS: conflict overlay preserves local edit/delete; remote remains intact; pulled photo chunks staged on disk")
        print("PASS: iOS queue/pull guards and staged reconstruction with local protocol fixture (not live network)")
    }
}
