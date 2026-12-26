import Foundation

func L(_ text:String) -> String {text}
enum WholeDiaryProjection {static let maxPlain=180000}
enum SharedKeychain {
    static var values=[String:String]()
    static func get(_ key:String) throws -> String? {values[key]}
    static func put(_ key:String,_ value:String?) throws {values[key]=value}
}
enum SyncPilotWire {
    static func inviteCode(_ raw:String) throws -> String {throw CocoaError(.fileReadUnsupportedScheme)}
    enum Path {case me,entries}
    struct EncryptedEntry:Codable {
        let id:String
        let version:Int
        let cipher:String?
        let deleted:Int
    }
    struct Response {
        var username:String?="bravo"
        var space:String?=SyncPilotWire.space
        var role:String?="mate"
        var bound:Bool?=true
        var id:String?
        var version:Int?
        var entries:[EncryptedEntry]?
    }
    static let space="00000000-1234-4123-8123-000000000001"
    static var rows=[EncryptedEntry]()
    static var writes=0
    static func shared(_ path:Path,body:Data?=nil,token:String) async throws -> Response {
        precondition(token=="mock")
        if path == .me {return Response()}
        guard let body else {return Response(entries:rows)}
        let data=try JSONSerialization.jsonObject(with:body) as! [String:Any]
        let id=data["id"] as! String,base=data["base"] as! Int
        precondition(data.count==5 && data["space"] as? String == space && data["deleted"] as? Bool == false)
        precondition(SharedCipher.isID(id) && (rows.first {$0.id==id}?.version ?? 0)==base)
        rows.removeAll {$0.id==id}
        rows.append(.init(id:id,version:base+1,cipher:data["cipher"] as? String,deleted:0))
        writes+=1
        return Response(id:id,version:base+1)
    }
}

@main enum AppleCyclePeer {
    static func main() async throws {
        let file=URL(fileURLWithPath:CommandLine.arguments[2])
        let space=SyncPilotWire.space
        let key=String(repeating:"ab",count:32)
        SharedKeychain.values["circle:bravo:"+space]=key
        SyncPilotWire.rows=try JSONDecoder().decode([SyncPilotWire.EncryptedEntry].self,from:Data(contentsOf:file))
        let service=CycleSharing(owner:"bravo",token:"mock")
        var log=CycleLog()
        for n in [17972,18000,18028,18056] {log.set(.init(flow:3,symptoms:301,test:2),on:n,today:18060)}
        let history=log.history(through:18060)
        precondition(log.estimate(history,today:18060) == .paused)
        var ordinary=log
        ordinary.set(.init(flow:3,symptoms:301,test:1),on:18056,today:18060)
        precondition(ordinary.window(history,today:18060)?.reference == 18071)
        let check=try await service.sync(log:log,action:.refresh)
        precondition(SyncPilotWire.writes==0)
        if CommandLine.arguments[1]=="end" {
            precondition(check.peer==nil && check.otherDevice)
            print("PASS iOS hides revoked Android records, unaffected own snapshot")
            return
        }
        let peer=check.peer!
        precondition(peer.entries.count==700 && peer.factors==7 && peer.stage==2 && !peer.predict)
        precondition(peer.entry(18699)==CycleLog.Entry(flow:5,symptoms:1023,test:3))
        do {
            _=try await service.sync(log:log,action:.start("old"))
            fatalError("different pairing")
        } catch CycleSharing.Failure.unpaired {}
        let sent=try await service.sync(log:log,action:.start(space))
        precondition(sent.active && !sent.otherDevice && SyncPilotWire.writes==1)
        _=try await service.sync(log:log,action:.refresh)
        precondition(SyncPilotWire.writes==1)
        try JSONEncoder().encode(SyncPilotWire.rows).write(to:file)
        let root=try CycleSharing.id(key,space,"owner",0)
        SyncPilotWire.rows=SyncPilotWire.rows.map { row in
            row.id==root ? .init(id:row.id,version:row.version,cipher:"invalid",deleted:0) : row
        }
        do {
            _=try await service.sync(log:log,action:.refresh)
            fatalError("damaged peer data")
        }catch {}
        precondition(SyncPilotWire.writes==1)
        print("PASS Android to Swift, 700 intact days after failed update, bad ciphertext, binding isolation")
    }
}
