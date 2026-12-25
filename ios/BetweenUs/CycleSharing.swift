import Foundation

/// A separate, opt-in v3 snapshot. Never part of a diary journal, export or AI request.
struct CycleSharing {
    struct Snapshot: Codable {
        let v: Int
        let predict: Bool
        let factors, stage: Int
        let days: [[Int]]
        init(_ log:CycleLog) {
            v=1;predict=log.predict;factors=log.factors;stage=log.stage
            days=log.entries.keys.sorted().map { day in
                let e=log.entry(day)
                return [day,e.flow,e.symptoms,e.test]
            }
        }
        func decode() throws -> CycleLog {
            var result=CycleLog()
            result.predict=predict;result.factors=factors;result.stage=stage
            guard v==1, result.valid else {throw Failure.invalid}
            for row in days {
                guard row.count==4,(CycleDay.earliest...100000).contains(row[0]),
                      result.entries[row[0]]==nil else {throw Failure.invalid}
                let entry=CycleLog.Entry(flow:row[1],symptoms:row[2],test:row[3])
                guard entry.valid, entry != .init() else {throw Failure.invalid}
                result.set(entry,on:row[0],today:100000)
            }
            return result
        }
    }
    enum Failure: Error {case invalid, unpaired, missingKey, conflict, capacity}
    struct Result {
        let space:String
        let peer:CycleLog?
        let active, otherDevice:Bool
    }
    enum Action:Equatable {case refresh, start(String)}
    static func consent(_ owner:String,_ space:String) -> String { "cycleShare:"+owner+":"+space }
    static func id(_ key:String,_ space:String,_ role:String,_ slot:Int) throws -> String {
        let hex=try SharedCipher.diaryID(collection:"cycle-v1",stableID:"\(space):\(role):\(slot)",circle:key)
        return "\(hex.prefix(8))-\(hex.dropFirst(8).prefix(4))-4\(hex.dropFirst(13).prefix(3))-8\(hex.dropFirst(17).prefix(3))-\(hex.dropFirst(20).prefix(12))"
    }
    let owner, token:String
    private typealias Row=SyncPilotWire.EncryptedEntry

    func sync(log:CycleLog,action:Action) async throws -> Result {
        let me=try await SyncPilotWire.shared(.me,token:token)
        guard me.bound==true, me.username==nil || me.username==owner,
              let space=me.space,SharedCipher.isID(space),let role=me.role,["owner","mate"].contains(role)
        else {throw Failure.unpaired}
        if case .start(let agreed)=action,agreed != space {throw Failure.unpaired}
        try Task.checkCancellation()
        guard let circle=try SharedKeychain.get("circle:"+owner+":"+space) else {throw Failure.missingKey}
        let feed=try await SyncPilotWire.shared(.entries,token:token)
        try Task.checkCancellation()
        guard feed.space==space,let rows=feed.entries,rows.count<=100 else {throw Failure.invalid}
        var indexed=[String:Row]()
        for row in rows {
            guard indexed[row.id]==nil,row.version>0,row.version<=1_000_000_000 else {throw Failure.invalid}
            indexed[row.id]=row
        }
        func address(_ role:String,_ slot:Int) throws -> String {try Self.id(circle,space,role,slot)}
        func root(_ role:String) throws -> String {
            guard let row=indexed[try address(role,0)] else {return "C0"}
            return try read(row,circle)
        }
        func read(_ row:Row,_ key:String) throws -> String {
            guard row.deleted==0,let cipher=row.cipher,
                  let value=String(data:try SharedCipher.open(space:space,id:row.id,key:key,ciphertext:cipher),encoding:.utf8)
            else {throw Failure.invalid}
            return value
        }
        func snapshot(_ root:String,_ role:String) throws -> CycleLog? {
            if root=="C0" {return nil}
            var json=""
            if root.hasPrefix("C1:") {json=String(root.dropFirst(3))}
            else {
                let fields=root.components(separatedBy:":")
                guard fields.count==4,fields[0]=="C2",let bank=Int(fields[1]),(0...1).contains(bank),
                      let count=Int(fields[2]),(2...22).contains(count) else {throw Failure.invalid}
                for i in 1...count {
                    guard let row=indexed[try address(role,bank*22+i)] else {throw Failure.invalid}
                    json += try read(row,fields[3])
                }
            }
            return try JSONDecoder().decode(Snapshot.self,from:Data(json.utf8)).decode()
        }
        let slot=Self.consent(owner,space)
        let permission=try SharedKeychain.get(slot)
        let original=try root(role)
        var version=indexed[try address(role,0)]?.version ?? 0
        var active=original != "C0",otherDevice=active && permission != String(version)
        func write(_ n:Int,_ text:String,_ key:String) async throws -> Int {
            try Task.checkCancellation()
            guard try SharedKeychain.get(slot)==permission,
                  try SharedKeychain.get("circle:"+owner+":"+space)==circle else {throw Failure.conflict}
            let id=try address(role,n)
            let base=indexed[id]?.version ?? 0
            let encrypted=try SharedCipher.seal(space:space,id:id,key:key,plaintext:Data(text.utf8))
            let data=try JSONSerialization.data(withJSONObject:["space":space,"id":id,"base":base,
                                                                "deleted":false,"cipher":encrypted])
            let ack=try await SyncPilotWire.shared(.entries,body:data,token:token)
            guard ack.id==id,ack.version==base+1 else {throw Failure.conflict}
            return base+1
        }
        if permission=="stop" {
            if active {_ = try await write(0,"C0",circle)}
            try SharedKeychain.put(slot,nil)
            active=false;otherDevice=false
        } else if action == .start(space) || (active && !otherDevice) {
            guard log.valid else {throw Failure.invalid}
            let previous=try snapshot(original,role)
            if previous != log {
                let encoded=try JSONEncoder().encode(Snapshot(log))
                guard encoded.count<=22*5500 else {throw Failure.capacity}
                var header="C1:"+String(decoding:encoded,as:UTF8.self)
                if encoded.count>5500 {
                    // Two banks: commit only the manifest after every staged piece has succeeded.
                    let bank=original.hasPrefix("C2:0:") ? 1 : 0
                    let key=try SharedCipher.newKey()
                    let count=(encoded.count+5499)/5500
                    for i in 0..<count {
                        let bytes=encoded[i*5500..<min(encoded.count,i*5500+5500)]
                        _ = try await write(bank*22+i+1,String(decoding:bytes,as:UTF8.self),key)
                    }
                    header="C2:\(bank):\(count):\(key)"
                }
                version=try await write(0,header,circle)
            }
            guard try SharedKeychain.get(slot)==permission else {throw Failure.conflict}
            try SharedKeychain.put(slot,String(version))
            active=true;otherDevice=false
        } else if !active, permission != nil {try SharedKeychain.put(slot,nil)}
        try Task.checkCancellation()
        let mate=role=="owner" ? "mate":"owner"
        let peer=try snapshot(root(mate),mate)
        return .init(space:space,peer:peer,active:active,otherDevice:otherDevice)
    }
}
