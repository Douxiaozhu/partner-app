import Foundation
import CoreFoundation

/// Pure record projection. Callers must separately verify consent, decrypt and check IDs,
/// stage the complete graph and all photos, then commit without overwriting newer local edits.
enum WholeDiaryProjection {
    static let sections = ["places", "dates", "plans", "wishes", "goals", "special", "journals", "expensesV2", "todosV2"]
    static let profileKeys: Set<String> = ["first", "second", "start", "startLocalDate", "firstPhoto", "secondPhoto"]
    static let maxPlain = 185_000
    static let chunkSize = 128 * 1024
    static let maxProjectedBytes = 64 * 1024 * 1024

    /// Keep old peers' blank-profile packet accepted; on this device it has no native digest.
    static func isBlankProfile(_ packet: Packet) throws -> Bool {
        guard packet.collection == "profile",
              let raw = try dictionary(packet.plaintext)["value"] as? [String: Any] else { return false }
        return try normalized(raw, in: "profile").isEmpty
    }

    static func order(_ collection: String, deleting: Bool) -> Int {
        if deleting {
            if collection == "dates" { return 5 }
            if collection == "places" { return 6 }
            if collection == "media" { return 7 }
            return 4
        }
        if collection == "media" { return 0 }
        if collection == "places" { return 1 }
        if collection == "dates" { return 2 }
        return 3
    }

    struct Packet: Hashable, Sendable {
        let collection: String
        let stableID: String
        let plaintext: Data
    }

    static func fail() -> DiaryError { .invalid("共同手帐记录或照片格式不兼容，本机内容没有更改。") }

    private static func dictionary(_ data: Data) throws -> [String: Any] {
        guard let value = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw fail() }
        return value
    }

    private static func uuid(_ raw: Any?) -> String? {
        guard let raw = raw as? String, let id = UUID(uuidString: raw), id.uuidString.caseInsensitiveCompare(raw) == .orderedSame else { return nil }
        return id.uuidString.lowercased()
    }

    private static func normalized(_ source: [String: Any], in section: String) throws -> [String: Any] {
        var row = source.filter { !($0.value is NSNull) }
        if section == "profile" {
            row = row.filter { profileKeys.contains($0.key) }
            for f in ["first", "second"] where (row[f] as? String)?.isEmpty == true { row.removeValue(forKey: f) }
        }
        let civilField = section == "profile" ? "startLocalDate" : section == "special" ? "localDate" : nil
        if let civilField, let raw = row[civilField] {
            guard let civil = raw as? String,
                  civil.range(of: #"\A[0-9]{4}-[0-9]{2}-[0-9]{2}\z"#, options: .regularExpression) != nil else { throw fail() }
            let parts = civil.split(separator: "-").compactMap { Int($0) }
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = TimeZone(secondsFromGMT: 0)!
            guard parts.count == 3, parts[0] > 0,
                  DateComponents(year: parts[0], month: parts[1], day: parts[2]).isValidDate(in: calendar) else { throw fail() }
        }
        if section == "plans" { row.removeValue(forKey: "calendarLink") }
        if section == "special", let old = row.removeValue(forKey: "remind"), row["notify"] == nil { row["notify"] = old }
        for key in ["id", "place", "dateID", "dateLink", "firstPhoto", "secondPhoto"] where row[key] != nil {
            if (row[key] as? String)?.isEmpty == true && key != "id" { row.removeValue(forKey: key); continue }
            guard let id = uuid(row[key]) else { throw fail() }
            row[key] = id
        }
        if let photos = row["photos"] {
            guard let values = photos as? [Any] else { throw fail() }
            row["photos"] = try values.map { guard let id = uuid($0) else { throw fail() }; return id }
        }
        if section == "goals", let tasks = row["tasks"] as? [[String: Any]] {
            row["tasks"] = try tasks.map { try normalized($0, in: "subtask") }
        }
        if section == "dates", let tags = row["photoAdded"] {
            guard let values = tags as? [Any], values.count.isMultiple(of: 2) else { throw fail() }
            var ordered: [String: Int64] = [:]
            for i in stride(from: 0, to: values.count, by: 2) {
                guard let key = uuid(values[i]), let time = values[i + 1] as? Int64,
                      ordered.updateValue(time, forKey: key) == nil else { throw fail() }
            }
            row["photoAdded"] = ordered.keys.sorted().flatMap { key -> [Any] in [key, ordered[key]!] }
        }
        return row
    }

    static func packet(_ section: String, stableID: String, value: [String: Any]) throws -> Packet {
        let data = try JSONSerialization.data(withJSONObject: ["collection": section, "value":value], options: [.sortedKeys, .withoutEscapingSlashes])
        guard data.count <= maxPlain else { throw fail() }
        return Packet(collection: section, stableID: stableID, plaintext: data)
    }

    static func privateGift(_ packet: Packet) throws -> Bool {
        guard packet.collection == "expensesV2" else { return false }
        let raw = try dictionary(packet.plaintext)["value"] as? [String: Any]
        return raw?["kind"] as? String == ExpenseKind.gift.rawValue
    }

    static func records(_ input: Snapshot) throws -> (packets: [Packet], photoIDs: Set<UUID>) {
        var source = input
        source.journals.removeAll { $0.unlock != nil }
        // Gift-only assets are removed before enumerating reachable photo UUIDs.
        source.expenses.removeAll { $0.kind == .gift }
        source.profile.archivedAt = nil
        var json = try BackupInterop.metadata(snapshot: source, flavor: .android)
        json.append(125)
        guard let object = try dictionary(json)["snapshot"] as? [String: Any],
              let profile = object["profile"] as? [String: Any] else { throw fail() }
        var result: [Packet] = []
        let sharedProfile = try normalized(profile, in: "profile")
        if !sharedProfile.isEmpty {
            result.append(try packet("profile", stableID: "main", value: sharedProfile))
        }
        for section in sections {
            for raw in object[section] as? [[String: Any]] ?? [] {
                let value = try normalized(raw, in: section)
                guard let id = uuid(value["id"]) else { throw fail() }
                result.append(try packet(section, stableID: id, value: value))
            }
        }
        return (result, source.photoIDs)
    }

    static func scanPhoto(_ bytes: Data, id: UUID, yield: (Packet) throws -> Void) throws {
        guard !bytes.isEmpty, bytes.count <= BackupTransfer.androidImageLimit else { throw fail() }
        let key = id.uuidString.lowercased()
        let count = (bytes.count + chunkSize - 1) / chunkSize
        for index in 0..<count {
            let offset = index * chunkSize
            let part = bytes.subdata(in: offset..<min(offset + chunkSize, bytes.count))
            try yield(packet("media", stableID: key + ":" + String(index), value: ["id":key, "index":index, "count":count, "data":part.base64EncodedString()]))
        }
    }

    private static func placeKey(_ value:[String:Any]) throws -> [String] {
        guard let id=uuid(value["id"]),let uid=UUID(uuidString:id),let name=value["name"] as? String else {throw fail()}
        return Place(id:uid,name:name,city:value["city"] as? String ?? "",
            latitude:value["latitude"] as? Double,longitude:value["longitude"] as? Double,
            streetAddress:value["streetAddress"] as? String,applePlaceID:value["applePlaceID"] as? String).matchKey
    }

    private static func civilFields(_ collection:String) -> (instant:String,day:String)? {
        switch collection {
        case "profile": ("start","startLocalDate")
        case "special": ("date","localDate")
        default: nil
        }
    }

    private static func packetValue(_ packet:Packet) throws -> [String:Any] {
        guard let v=try dictionary(packet.plaintext)["value"] as? [String:Any] else {throw fail()}
        return v
    }

    static func retainingCivilDates(_ native:Packet,from remote:Packet)throws -> Packet {
        guard native.collection==remote.collection,native.stableID==remote.stableID else {throw fail()}
        guard let fields=civilFields(native.collection) else {return native}
        var row=try packetValue(native)
        let older=try packetValue(remote)
        if let civil=older[fields.day] as? String,let prior=older[fields.instant] as? NSNumber,
           let current=row[fields.instant] as? NSNumber,prior==current,row[fields.day]==nil {
            row[fields.day]=civil
            return try packet(native.collection,stableID:native.stableID,value:row)
        }
        return native
    }

    static func recoveredDigest(_ accepted:Packet,deleted:Bool,queuedNativeDigest:String?,
                                currentNativeDigest:String?,hash:(Data)->String) throws -> String? {
        if try deleted || isBlankProfile(accepted) {return nil}
        if let queuedNativeDigest {return queuedNativeDigest}
        // Legacy outbox files lacked provenance. Only remove a carried field when
        // doing so reconstructs the exact current native projection; real edits must remain detectable.
        if let fields=civilFields(accepted.collection),let currentNativeDigest {
            var row=try packetValue(accepted)
            if row.removeValue(forKey:fields.day) != nil {
                let original=try packet(accepted.collection,stableID:accepted.stableID,value:row)
                if hash(original.plaintext)==currentNativeDigest {return currentNativeDigest}
            }
        }
        return hash(accepted.plaintext)
    }

    struct GraphChange {
        let id:String
        let packet:Packet
        let deleted:Bool
    }

    private struct Vertex:Hashable {
        let collection:String
        let id:String
    }
    private struct GraphRow {
        let vertex:Vertex
        let references:Set<Vertex>
        let alias:[String]?
    }
    private static func graphRow(_ packet:Packet)throws -> GraphRow? {
        guard packet.collection != "media",try !privateGift(packet) else {return nil}
        let row=try packetValue(packet)
        let linkage=[("place","places"),("dateLink","dates"),("dateID","dates")]
        let refs=Set(linkage.compactMap { field,section in uuid(row[field]).map { Vertex(collection:section,id:$0) } })
        return GraphRow(vertex:Vertex(collection:packet.collection,id:packet.stableID),references:refs,
                        alias:packet.collection=="places" ? try placeKey(row) : nil)
    }

    /// Close conflicts over both native and cloud relations before transmitting a mutation or
    /// rebuilding the local mirror. The final cloud graph is evaluated using newer child writes,
    /// not just the previous version of the child. The server sees encrypted rows, so this is a
    /// client preflight over the authenticated snapshot, not a server transaction.
    static func frozenComponent(initial:Set<String>,local:[String:Packet],remote:[String:Packet],
                                pending:[GraphChange]) throws -> Set<String> {
        guard !initial.isEmpty || pending.contains(where:{$0.packet.collection != "media"}) else {return []}
        let native=try local.compactMapValues(graphRow)
        let cloud=try remote.compactMapValues(graphRow)
        let changes=try pending.compactMap { change -> (GraphChange,GraphRow)? in
            guard let row=try graphRow(change.packet) else {return nil}; return (change,row)
        }
        var byVertex:[Vertex:Set<String>]=[:], byAlias:[[String]:String]=[:], edges:[String:Set<String>]=[:]
        func connect(_ a:String,_ b:String) {
            guard a != b else {return}; edges[a,default:[]].insert(b);edges[b,default:[]].insert(a)
        }
        let versions=Array(native)+Array(cloud)+changes.map { (key:$0.0.id,value:$0.1) }
        for (id,row) in versions {
            byVertex[row.vertex,default:[]].insert(id)
            if let alias=row.alias {
                if let other=byAlias[alias] {connect(id,other)} else {byAlias[alias]=id}
            }
        }
        for (id,row) in versions {
            for ref in row.references {for target in byVertex[ref] ?? [] {connect(id,target)}}
        }
        var frozen=initial
        var frontier=Array(initial)
        func expand() {
            while let id=frontier.popLast() {
                for next in edges[id] ?? [] where frozen.insert(next).inserted {frontier.append(next)}
            }
        }
        expand()
        while true {
            var after=cloud
            for (change,row) in changes where !frozen.contains(change.id) {
                if change.deleted {after.removeValue(forKey:change.id)}
                else {after[change.id]=row}
            }
            let live=Set(after.values.map(\.vertex))
            var references=Set(after.values.flatMap(\.references))
            for (id,row) in native where frozen.contains(id) {references.formUnion(row.references)}
            for (change,row) in changes where !frozen.contains(change.id) {
                if change.deleted ? references.contains(row.vertex) : !row.references.isSubset(of:live) {
                    if frozen.insert(change.id).inserted {frontier.append(change.id)}
                }
            }
            if frontier.isEmpty {return frozen}
            expand()
        }
    }

    /// Match the existing iOS place identity before strict backup validation. Only transport
    /// projection is normalized; local backups keep exactly their original records.
    private static func canonicalizePlaces(_ rows: inout [String: [[String: Any]]]) throws {
        var canonical: [[String: Any]] = [], byKey: [[String]: String] = [:], aliases: [String: String] = [:]
        let places = (rows["places"] ?? []).sorted { ($0["id"] as? String ?? "") < ($1["id"] as? String ?? "") }
        for value in places {
            guard let id=uuid(value["id"]) else {throw fail()}
            let match=try placeKey(value)
            if let preferred=byKey[match] {aliases[id]=preferred}
            else {byKey[match]=id;canonical.append(value)}
        }
        guard !aliases.isEmpty else { return }
        rows["places"] = canonical
        for section in ["dates", "plans", "wishes"] {
            guard let current = rows[section] else { continue }
            rows[section] = current.map { row in
                var row = row
                if let id = row["place"] as? String, let preferred = aliases[id] { row["place"] = preferred }
                return row
            }
        }
    }

    /// A complete merged view, NOT one pull page. Stage/verify all media before calling the platform store.
    static func snapshot(_ packets: [Packet], keeping local: Snapshot) throws -> Snapshot {
        var payload: [String: Any] = ["profile": ["first":"", "second":""]]
        var bySection: [String: [[String:Any]]] = [:]
        var ids = Set<String>()
        for packet in packets where packet.collection != "media" {
            guard packet.plaintext.count <= maxPlain else { throw fail() }
            let object = try dictionary(packet.plaintext)
            guard object.count == 2, object["collection"] as? String == packet.collection,
                  let raw = object["value"] as? [String:Any], ids.insert(packet.collection + ":" + packet.stableID).inserted else { throw fail() }
            var value = try normalized(raw, in: packet.collection)
            if packet.collection == "profile" {
                guard packet.stableID == "main" else { throw fail() }
                if value["first"] == nil { value["first"] = "" }
                if value["second"] == nil { value["second"] = "" }
                payload["profile"] = value
            } else {
                guard sections.contains(packet.collection), uuid(value["id"]) == packet.stableID,
                      packet.collection != "journals" || value["unlock"] == nil else { throw fail() }
                if packet.collection == "expensesV2", value["kind"] as? String == ExpenseKind.gift.rawValue { continue }
                bySection[packet.collection, default: []].append(value)
            }
        }
        try canonicalizePlaces(&bySection)
        for section in sections { payload[section] = bySection[section] ?? [] }
        let data = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys])
        var next = try BackupInterop.snapshot(from: data, flavor: BackupFlavor.android.rawValue, version: 3)
        next.profile.locked = local.profile.locked
        next.profile.theme = local.profile.theme
        next.profile.language = local.profile.language
        next.profile.mainCurrency = local.profile.mainCurrency
        next.profile.automaticRates = local.profile.automaticRates
        next.profile.archivedAt = local.profile.archivedAt
        next.journals += local.journals.filter { $0.unlock != nil }
        let oldPlans = Dictionary(uniqueKeysWithValues: local.plans.map { ($0.id, $0) })
        for i in next.plans.indices {
            if var prior = oldPlans[next.plans[i].id] {
                let link = prior.calendarLink
                prior.calendarLink = nil
                if prior == next.plans[i] { next.plans[i].calendarLink = link }
            }
        }
        try next.validate()
        return next
    }
}
extension WholeDiaryProjection {
    struct PhotoChunk: Sendable {
        let id: UUID
        let index: Int
        let count: Int
        let bytes: Data
    }
    static func incoming(_ plaintext: Data, deleted: Bool) throws -> (Packet, PhotoChunk?) {
        guard plaintext.count <= maxPlain else { throw fail() }
        let object = try dictionary(plaintext)
        guard object.count == (deleted ? 3 : 2), let section = object["collection"] as? String,
              let value = object["value"] as? [String:Any],
              sections.contains(section) || section == "profile" || section == "media" else { throw fail() }
        if deleted {
            guard let flag = object["deleted"] as? NSNumber, CFGetTypeID(flag) == CFBooleanGetTypeID(), flag.boolValue,
                  value.count == 1, let id = value["id"] as? String else { throw fail() }
            switch section {
            case "profile": guard id == "main" else { throw fail() }
            case "media":
                let parts = id.split(separator:":", omittingEmptySubsequences:false)
                guard parts.count == 2, uuid(String(parts[0])) == String(parts[0]), let index = Int(parts[1]), (0..<72).contains(index), String(index) == String(parts[1]) else { throw fail() }
            default: guard uuid(id) == id else { throw fail() }
            }
            return (Packet(collection:section,stableID:id,plaintext:plaintext),nil)
        }
        guard object["deleted"] == nil else { throw fail() }
        if section == "media" {
            guard value.count == 4, let s = uuid(value["id"]), let id = UUID(uuidString:s),
                  let index = value["index"] as? Int, let count = value["count"] as? Int,
                  (1...72).contains(count), (0..<count).contains(index),
                  let text = value["data"] as? String, let bytes = Data(base64Encoded:text), bytes.base64EncodedString() == text,
                  (1...chunkSize).contains(bytes.count), index == count - 1 || bytes.count == chunkSize else { throw fail() }
            let packet = Packet(collection: section, stableID: s + ":" + String(index), plaintext:plaintext)
            return (packet, PhotoChunk(id:id,index:index,count:count,bytes:bytes))
        }
        let stableID: String
        if section == "profile" { stableID = "main" }
        else { guard let id = uuid(value["id"]) else { throw fail() }; stableID = id }
        guard section != "journals" || value["unlock"] == nil else { throw fail() }
        let canonical = try packet(section,stableID:stableID,value:normalized(value,in:section))
        return (canonical,nil)
    }
    static func assemble(_ chunks: [PhotoChunk], for id: UUID) throws -> Data {
        guard let total = chunks.first?.count, (1...72).contains(total), chunks.count == total else { throw fail() }
        let sorted = chunks.sorted { $0.index < $1.index }
        guard sorted.enumerated().allSatisfy({ $0.offset == $0.element.index && $0.element.count == total && $0.element.id == id }) else { throw fail() }
        var bytes = Data()
        for chunk in sorted { bytes.append(chunk.bytes) }
        guard (1...BackupTransfer.androidImageLimit).contains(bytes.count) else { throw fail() }
        return bytes
    }
}
