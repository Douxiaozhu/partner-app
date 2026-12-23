import Foundation
import CoreFoundation
#if canImport(CryptoKit)
import CryptoKit
#endif

/// Private, account-bound iPhone archives have their own key and authenticated
/// domain. Nothing from this envelope is accepted as a shared diary or vice versa.
enum PrivateArchive {
    enum Failure:Error {case tooLarge,invalid,conflict}
    static let maximum=64*1024*1024
    #if canImport(CryptoKit)
    struct Packet:Sendable {
        let bytes:Data
        let fingerprint:String
        let sealedHash:String
    }
    struct Pending:Sendable,Codable,Equatable {
        let fingerprint:String
        let sealedHash:String
        func received(_ data:Data) -> Bool {digest(data)==sealedHash}
    }
    struct Credential:Sendable {
        private let key:SymmetricKey
        private let context:Data
        let digest:String

        static func generate() -> String {
            SymmetricKey(size:.bits256).withUnsafeBytes {hex($0)}
        }
        init(number:String,secret:String) throws {
            guard number.range(of:#"\A[1-9][0-9]{5,11}\z"#,options:.regularExpression) != nil,
                  secret.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil else {throw Failure.invalid}
            var raw=Data()
            var text=secret[...]
            while !text.isEmpty {
                guard let byte=UInt8(text.prefix(2),radix:16) else {throw Failure.invalid}
                raw.append(byte)
                text=text.dropFirst(2)
            }
            digest=hex(SHA256.hash(data:raw))
            key=SymmetricKey(data:raw)
            context=Data(("partner/private/ios/v1/"+number).utf8)
        }
        func seal(_ bytes:Data) throws -> Data {
            guard bytes.count<=maximum-28 else {throw Failure.tooLarge}
            guard let packet=try AES.GCM.seal(bytes,using:key,authenticating:context).combined,packet.count>=32 else {
                throw Failure.invalid
            }
            return packet
        }
        func open(_ packet:Data) throws -> Data {
            guard (32...maximum).contains(packet.count) else {throw Failure.invalid}
            guard let clear=try? AES.GCM.open(AES.GCM.SealedBox(combined:packet),using:key,authenticating:context)
            else {throw Failure.invalid}
            return clear
        }
    }
    private static func hex<S:Sequence>(_ bytes:S) -> String where S.Element==UInt8 {
        bytes.map{String(format:"%02x",$0)}.joined()
    }
    static func digest(_ data:Data) -> String {hex(SHA256.hash(data:data))}

    /// Store commits enforce immutable photo IDs. Canonicalize only the top-level
    /// rows (SwiftData fetch order is unspecified), preserving photo and track order.
    static func fingerprint(_ snapshot:Snapshot,tracks:Data) throws -> String {
        var value=snapshot
        value.profile.locked=false
        for i in value.plans.indices {value.plans[i].calendarLink=nil}
        value.places.sort{$0.id.uuidString<$1.id.uuidString}
        value.dates.sort{$0.id.uuidString<$1.id.uuidString}
        value.plans.sort{$0.id.uuidString<$1.id.uuidString}
        value.wishes.sort{$0.id.uuidString<$1.id.uuidString}
        value.goals.sort{$0.id.uuidString<$1.id.uuidString}
        value.special.sort{$0.id.uuidString<$1.id.uuidString}
        value.journals.sort{$0.id.uuidString<$1.id.uuidString}
        value.expenses.sort{$0.id.uuidString<$1.id.uuidString}
        value.todos.sort{$0.id.uuidString<$1.id.uuidString}
        let encoder=JSONEncoder()
        encoder.outputFormatting=[.sortedKeys,.withoutEscapingSlashes]
        return digest(Data((digest(try encoder.encode(value))+digest(tracks)).utf8))
    }

    static func pack(_ snapshot:Snapshot,media:URL,tracks:Data,credential:Credential,previous:String?,
                     checkImage:(Data)->Bool) throws -> Packet? {
        try Task.checkCancellation()
        let identity=try fingerprint(snapshot,tracks:tracks)
        guard identity != previous else {return nil}
        let exported=try BackupTransfer.write(snapshot:snapshot,flavor:.ios,mediaFolder:media,
            parent:FileManager.default.temporaryDirectory,filename:"private",checkImage:checkImage,privateCloud:true)
        defer {try? FileManager.default.removeItem(at:exported.file)}
        try Task.checkCancellation()
        let bytes=try Data(contentsOf:exported.file,options:.mappedIfSafe)
        guard tracks.count <= maximum-32-bytes.count else {throw Failure.tooLarge}
        // A big-endian track length, saved observations and the complete iOS file
        // are authenticated together. Local and Android export formats stay intact.
        var size=UInt32(tracks.count).bigEndian
        var payload=withUnsafeBytes(of:&size){Data($0)}
        payload.reserveCapacity(bytes.count+tracks.count+4)
        payload.append(tracks)
        payload.append(bytes)
        let sealed=try credential.seal(payload)
        try Task.checkCancellation()
        return Packet(bytes:sealed,fingerprint:identity,sealedHash:digest(sealed))
    }
    static func unpack(_ packet:Data,credential:Credential,checkImage:(Data)->Bool) throws -> (diary:PreparedBackup,tracks:Data) {
        try Task.checkCancellation()
        let clear=try credential.open(packet)
        let size=clear.prefix(4).reduce(0){($0<<8)+Int($1)}
        guard size<clear.count-4 else {throw Failure.invalid}
        let tracks=Data(clear.dropFirst(4).prefix(size))
        let diary=clear.dropFirst(size+4)
        try Task.checkCancellation()
        let folder=try BackupTemporaryFolder(parent:FileManager.default.temporaryDirectory,privateCloud:true)
        let file=folder.url.appendingPathComponent("private.json")
        defer {withExtendedLifetime(folder) {try? FileManager.default.removeItem(at:file)}}
        try diary.write(to:file,options:folder.writingOptions)
        return try (BackupTransfer.read(file:file,parent:FileManager.default.temporaryDirectory,
                                        checkImage:checkImage,privateCloud:true),tracks)
    }
    #endif
}

enum BackupFlavor: String, Sendable {
    case ios = "between-us-local-backup"
    case android = "between-us-android-backup"

    var version: Int { self == .ios ? Backup.version : 3 }
}

/// Only scalar metadata and snapshot records go through JSONDecoder. Photo bodies stay in files.
enum BackupInterop {
    private static let sections = ["places", "dates", "plans", "wishes", "goals", "special", "journals", "expensesV2", "todosV2"]

    // JSONSerialization may hold a JSON number in a binary floating-point NSNumber.
    // Read money directly as Decimal first and carry it through the interop rewrite.
    private struct ExactFields:Decodable {
        struct Exact:Decodable {
            let decimal:Decimal
            init(from decoder:any Decoder) throws {
                let value=try decoder.singleValueContainer()
                if let text=try? value.decode(String.self) {
                    guard text.range(of:#"\A(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)\z"#,options:.regularExpression) != nil,
                          let parsed=Decimal(string:text,locale:Locale(identifier:"en_US_POSIX")),!parsed.isNaN else {
                        throw DiaryError.invalid("备份金额无效。")
                    }
                    decimal=parsed
                } else {decimal=try value.decode(Decimal.self)}
            }
        }
        struct Rate:Decodable {let rate:Exact?}
        struct DateRow:Decodable {let cost:Exact?;let legacyExchange:Rate?}
        struct ExpenseRow:Decodable {let amount:Exact?;let exchange:Rate?}
        let dates:[DateRow]?
        let expensesV2:[ExpenseRow]?
    }

    // Encode NSDecimalNumber through Decimal, not JSONSerialization's NSNumber path.
    // This also avoids changing timestamps, booleans or wire key spelling.
    private struct Rewrite:Encodable {
        let value:Any
        func encode(to encoder:any Encoder) throws {
            var out=encoder.singleValueContainer()
            if value is NSNull {try out.encodeNil()}
            else if let object=value as? [String:Any] {try out.encode(object.mapValues{Rewrite(value:$0)})}
            else if let list=value as? [Any] {try out.encode(list.map{Rewrite(value:$0)})}
            else if let text=value as? String {try out.encode(text)}
            else if let decimal=value as? NSDecimalNumber {try out.encode(decimal.decimalValue)}
            else if let number=value as? NSNumber {
                if CFGetTypeID(number)==CFBooleanGetTypeID() {try out.encode(number.boolValue)}
                else if ["f","d"].contains(String(cString:number.objCType)) {try out.encode(number.doubleValue)}
                else {try out.encode(number.int64Value)}
            } else {throw DiaryError.invalid("备份格式无效。")}
        }
    }
    private static func rewrite(_ value:[String:Any]) throws -> Data {
        let encoder=JSONEncoder()
        encoder.outputFormatting=[.sortedKeys,.withoutEscapingSlashes]
        return try encoder.encode(Rewrite(value:value))
    }
    private static func retainRate(_ value:inout [String:Any],key:String,rate:Decimal?) {
        guard let rate,var quote=value[key] as? [String:Any] else {return}
        quote["rate"]=NSDecimalNumber(decimal:rate)
        value[key]=quote
    }

    static func metadata(snapshot: Snapshot, flavor: BackupFlavor, now: Date = .now) throws -> Data {
        var portable = snapshot
        portable.profile.locked = false
        for i in portable.plans.indices { portable.plans[i].calendarLink = nil }
        try portable.validate()
        let encoder = JSONEncoder()
        let created: String
        if flavor == .android {
            encoder.dateEncodingStrategy = .custom { date, out in
                var c = out.singleValueContainer()
                let ms = date.timeIntervalSince1970 * 1000
                guard ms.isFinite, abs(ms) <= 11_000_000_000_000 else {
                    throw DiaryError.invalid("备份日期无效。")
                }
                try c.encode(Int64(ms.rounded()))
            }
            let ms = now.timeIntervalSince1970 * 1000
            guard ms.isFinite, abs(ms) <= 11_000_000_000_000 else { throw DiaryError.invalid("备份日期无效。") }
            created = String(Int64(ms.rounded()))
        } else { created = String(now.timeIntervalSinceReferenceDate) }
        var content = try encoder.encode(portable)
        if flavor == .android {
            var object = try dictionary(content)
            var profile = object["profile"] as? [String: Any] ?? [:]
            profile.removeValue(forKey: "locked")
            if let archived = profile.removeValue(forKey: "archivedAt") { object["archivedAt"] = archived }
            object["profile"] = profile
            var rows = object["dates"] as? [[String: Any]] ?? []
            for i in rows.indices {
                if let end = rows[i].removeValue(forKey: "endsAt") {
                    guard let finish = end as? NSNumber, let start = rows[i]["when"] as? NSNumber,
                          finish.int64Value > start.int64Value else { throw DiaryError.invalid("备份日期无效。") }
                    rows[i]["dateEnd"] = end
                }
                if let cost=portable.dates[i].cost {rows[i]["cost"]=try androidAmount(cost)}
                retainRate(&rows[i],key:"legacyExchange",rate:portable.dates[i].legacyExchange?.rate)
            }
            object["dates"] = rows
            var expenses = object["expensesV2"] as? [[String: Any]] ?? []
            for i in expenses.indices {
                expenses[i]["amount"]=try androidAmount(portable.expenses[i].amount)
                retainRate(&expenses[i],key:"exchange",rate:portable.expenses[i].exchange?.rate)
            }
            if object["expensesV2"] != nil { object["expensesV2"] = expenses }
            var days = object["special"] as? [[String: Any]] ?? []
            for i in days.indices {
                if let reminder = days[i]["remind"] { days[i]["notify"] = reminder }
            }
            object["special"] = days
            content = try rewrite(object)
        }
        guard content.count <= BackupTransfer.maximumSnapshot else { throw DiaryError.invalid("备份记录过大。") }
        var metadata = Data("{\"format\":\"\(flavor.rawValue)\",\"version\":\(flavor.version),\"created\":\(created),\"snapshot\":".utf8)
        metadata.append(content)
        return metadata
    }

    static func snapshot(from raw: Data, flavor format: String, version: Int) throws -> Snapshot {
        guard let flavor = BackupFlavor(rawValue: format), (1...flavor.version).contains(version) else {
            throw DiaryError.invalid("不支持这个备份版本。原有数据未更改。")
        }
        let decoder = JSONDecoder()
        let data: Data
        if flavor == .android {
            decoder.dateDecodingStrategy = .custom { input in
                let value = try input.singleValueContainer().decode(Double.self)
                guard value.isFinite, abs(value) <= 11_000_000_000_000, value.rounded() == value else {
                    throw DiaryError.invalid("备份日期无效。")
                }
                return Date(timeIntervalSince1970: value / 1000)
            }
            data = try normalizeAndroid(raw)
        } else { data = raw }
        let decoded: Snapshot
        do { decoded = try decoder.decode(Snapshot.self, from: data) }
        catch let issue as DiaryError { throw issue }
        catch { throw DiaryError.invalid("无法读取备份。请选择本 App 导出的完整 JSON 文件。") }
        try decoded.validate()
        return decoded
    }

    private static func androidAmount(_ value: Decimal) throws -> String {
        let locale = Locale(identifier: "en_US_POSIX")
        let formatter = NumberFormatter()
        formatter.locale = locale
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.maximumIntegerDigits = 12
        formatter.maximumFractionDigits = 6
        guard let text = formatter.string(from: NSDecimalNumber(decimal: value)),
              text.range(of: #"^[0-9]{1,12}(\.[0-9]{1,6})?$"#, options: .regularExpression) != nil,
              Decimal(string: text, locale: locale) == value else { throw DiaryError.invalid("备份金额无效。") }
        return text
    }

    private static func dictionary(_ data: Data) throws -> [String: Any] {
        guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DiaryError.invalid("无法读取备份。请选择本 App 导出的完整 JSON 文件。")
        }
        return object
    }

    private static func normalizeAndroid(_ raw: Data) throws -> Data {
        var object = try dictionary(raw)
        let exact:ExactFields
        do {exact=try JSONDecoder().decode(ExactFields.self,from:raw)}
        catch {throw DiaryError.invalid("备份金额或汇率无效。")}
        guard var profile = object["profile"] as? [String: Any] else {
            throw DiaryError.invalid("无法读取备份。请选择本 App 导出的完整 JSON 文件。")
        }
        func valid(_ value: Any?) -> Any? { value is NSNull ? nil : value }
        func fallback(_ row: inout [String: Any], _ defaults: [String: Any]) {
            for (key, value) in defaults where valid(row[key]) == nil { row[key] = value }
        }
        fallback(&profile, ["first": "", "second": "", "theme": Profile().theme])
        profile["locked"] = false
        if let archive = valid(object.removeValue(forKey: "archivedAt")) { profile["archivedAt"] = archive }
        if let date = profile["start"] as? NSNumber, date.doubleValue == 0 { profile.removeValue(forKey: "start") }
        object["profile"] = profile

        for section in sections {
            let value = valid(object[section])
            guard value == nil || value is [[String: Any]] else {
                throw DiaryError.invalid("无法读取备份。请选择本 App 导出的完整 JSON 文件。")
            }
            var rows = value as? [[String: Any]] ?? []
            guard rows.count <= 30_000 else { throw DiaryError.invalid("备份记录过大。") }
            if (section=="dates" && rows.count != exact.dates?.count ?? 0)
                || (section=="expensesV2" && rows.count != exact.expensesV2?.count ?? 0) {
                throw DiaryError.invalid("备份记录格式不一致。")
            }
            for i in rows.indices {
                var row = rows[i]
                switch section {
                case "places":
                    fallback(&row, ["city": "", "category": "其他", "note": ""])
                case "dates":
                    fallback(&row, ["kind": "其他", "currency": "CNY", "story": "", "rating": 0, "highlight": "", "photos": []])
                    if let end = valid(row.removeValue(forKey: "dateEnd")) { row["endsAt"] = end }
                    if let saved=exact.dates?[i] {
                        if let cost=saved.cost {row["cost"]=NSDecimalNumber(decimal:cost.decimal)}
                        retainRate(&row,key:"legacyExchange",rate:saved.legacyExchange?.rate?.decimal)
                    }
                case "plans":
                    fallback(&row, ["details": "", "state": "待安排"])
                    row.removeValue(forKey: "calendarLink")
                case "wishes":
                    fallback(&row, ["note": "", "priority": "普通", "photos": [], "done": false])
                case "goals":
                    fallback(&row, ["category": "生活", "state": "未完成", "notes": "", "photos": [], "tasks": []])
                    if var tasks = row["tasks"] as? [[String: Any]] {
                        for j in tasks.indices { fallback(&tasks[j], ["done": false]) }
                        row["tasks"] = tasks
                    }
                case "special":
                    if let note = valid(row.removeValue(forKey: "notify")), valid(row["remind"]) == nil { row["remind"] = note }
                    fallback(&row, ["yearly": true, "remind": false])
                case "journals":
                    fallback(&row, ["body": "", "photos": []])
                case "expensesV2":
                    fallback(&row, ["category": (row["kind"] as? String) == "送礼" ? "礼物" : "其他", "note": ""])
                    if let saved=exact.expensesV2?[i] {
                        if let amount=saved.amount {row["amount"]=NSDecimalNumber(decimal:amount.decimal)}
                        retainRate(&row,key:"exchange",rate:saved.exchange?.rate?.decimal)
                    }
                case "todosV2":
                    fallback(&row, ["note": "", "notify": false, "done": false])
                default: break
                }
                rows[i] = row
            }
            object[section] = rows
        }
        return try rewrite(object)
    }
}

final class BackupTemporaryFolder: Sendable {
    let url: URL
    let privateCloud: Bool

    var writingOptions: Data.WritingOptions {
        #if canImport(UIKit)
        return privateCloud ? [.atomic, .completeFileProtection]
                            : [.atomic, .completeFileProtectionUntilFirstUserAuthentication]
        #else
        return [.atomic]
        #endif
    }

    init(parent: URL, privateCloud: Bool = false) throws {
        self.privateCloud = privateCloud
        url = parent.appendingPathComponent("PartnerBackup-" + UUID().uuidString, isDirectory: true)
        #if canImport(UIKit)
        let protection: [FileAttributeKey: Any] = [
            .protectionKey: privateCloud ? FileProtectionType.complete : FileProtectionType.completeUntilFirstUserAuthentication
        ]
        #else
        let protection: [FileAttributeKey: Any] = [:]
        #endif
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: false, attributes: protection)
    }

    deinit {
        let target = url
        DispatchQueue.global(qos: .utility).async { try? FileManager.default.removeItem(at: target) }
    }
}

struct BackupExport: Identifiable, Sendable {
    let folder: BackupTemporaryFolder
    let file: URL
    var id: URL { file }
}

struct PreparedBackup: Sendable {
    let snapshot: Snapshot
    let folder: BackupTemporaryFolder
    var photoCount: Int { snapshot.photoIDs.count }
}

enum BackupTransfer {
    static let maximumSnapshot = 24 * 1024 * 1024
    static let maximumBackup = 256 * 1024 * 1024
    static let androidLegacyLimit = 72 * 1024 * 1024
    static let androidImageLimit = 9 * 1024 * 1024

    static func photoURL(in folder: URL, id: UUID) -> URL {
        folder.appendingPathComponent(id.uuidString).appendingPathExtension("jpg")
    }

    static func write(snapshot: Snapshot, flavor: BackupFlavor, mediaFolder: URL, parent: URL,
                      filename: String, checkImage: (Data) -> Bool, privateCloud:Bool=false,
                      progress: (Int, Int) -> Void = { _, _ in }) throws -> BackupExport {
        let temporary = try BackupTemporaryFolder(parent: parent, privateCloud: privateCloud)
        let file = temporary.url.appendingPathComponent(filename).appendingPathExtension("json")
        try Data().write(to: file, options: temporary.writingOptions)
        let handle = try FileHandle(forWritingTo: file)
        defer { try? handle.close() }
        let limit = flavor == .android ? androidLegacyLimit : maximumBackup
        var written = 0
        func write(_ data: Data) throws {
            if privateCloud,data.count>PrivateArchive.maximum-28-written {throw PrivateArchive.Failure.tooLarge}
            guard data.count <= limit - written else {
                throw DiaryError.invalid(flavor == .android ? "安卓兼容备份超过 72 MiB 上限。请改用完整备份。" : "备份超过 256 MB。")
            }
            try handle.write(contentsOf: data)
            written += data.count
        }
        try write(BackupInterop.metadata(snapshot: snapshot, flavor: flavor))
        try write(Data(",\"media\":{".utf8))
        let ids = snapshot.photoIDs.sorted { $0.uuidString < $1.uuidString }
        progress(0, ids.count)
        for (index, id) in ids.enumerated() {
            try Task.checkCancellation()
            try withPhotoPool {
                let source = photoURL(in: mediaFolder, id: id)
                guard let photo = try? Data(contentsOf: source, options: .mappedIfSafe), checkImage(photo) else {
                    throw DiaryError.invalid("有一张本地照片缺失或损坏。未导出不完整的备份。")
                }
                if flavor == .android, photo.count > androidImageLimit {
                    throw DiaryError.invalid("一张照片超过安卓兼容上限。请改用完整备份。")
                }
                try write(Data(((index == 0 ? "" : ",") + "\"\(id.uuidString)\":\"").utf8))
                try write(photo.base64EncodedData())
                try write(Data([34]))
            }
            progress(index + 1, ids.count)
        }
        try write(Data([125, 125]))
        try handle.synchronize()
        return BackupExport(folder: temporary, file: file)
    }

    static func read(file: URL, parent: URL, checkImage: (Data) -> Bool, privateCloud: Bool = false,
                     progress: (Int, Int) -> Void = { _, _ in }) throws -> PreparedBackup {
        let resource = try file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        guard resource.isRegularFile == true, let size = resource.fileSize, size <= maximumBackup else {
            throw DiaryError.invalid("无法读取备份大小，或文件超过 256 MB。")
        }
        let temporary = try BackupTemporaryFolder(parent: parent, privateCloud: privateCloud)
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        let stream = BackupJSONInput(handle)
        let decoder = JSONDecoder()
        try stream.require(123)
        var keys = Set<String>(), photoIDs = Set<UUID>()
        var format: String?, version: Int?, core: Data?
        var first = true
        progress(0, max(1, size))
        while try stream.peekNonspace() != 125 {
            if !first { try stream.require(44) }
            first = false
            let key = try decoder.decode(String.self, from: stream.string(limit: 128))
            guard keys.insert(key).inserted, keys.count <= 24 else { throw stream.invalid }
            try stream.require(58)
            switch key {
            case "format": format = try decoder.decode(String.self, from: stream.string(limit: 128))
            case "version": version = try decoder.decode(Int.self, from: stream.value(limit: 32))
            case "snapshot": core = try stream.value(limit: maximumSnapshot)
            case "media":
                try stream.require(123)
                var firstPhoto = true
                while try stream.peekNonspace() != 125 {
                    try Task.checkCancellation()
                    if !firstPhoto { try stream.require(44) }
                    firstPhoto = false
                    let key = try decoder.decode(String.self, from: stream.string(limit: 100))
                    guard let id = UUID(uuidString: key), photoIDs.insert(id).inserted, photoIDs.count <= 150_000 else { throw stream.invalid }
                    try stream.require(58)
                    try withPhotoPool {
                        // Escaped '/' from older JSONEncoder files can expand the raw token.
                        let encoded = try decoder.decode(String.self, from: stream.string(limit: 34 * 1024 * 1024))
                        let singleLine=encoded.replacingOccurrences(of:"\r",with:"").replacingOccurrences(of:"\n",with:"")
                        guard singleLine.utf8.count <= 16 * 1024 * 1024,
                              let bytes = Data(base64Encoded: singleLine), checkImage(bytes) else {
                            throw DiaryError.invalid("备份有损坏的照片。原有数据未更改。")
                        }
                        try bytes.write(to: photoURL(in: temporary.url, id: id), options: temporary.writingOptions)
                    }
                    progress(min(stream.position, size), max(1, size))
                }
                try stream.require(125)
            default: _ = try stream.value(limit: 256 * 1024)
            }
        }
        try stream.require(125)
        guard try stream.peekNonspace() == nil, let format, let version, let core, keys.contains("media") else { throw stream.invalid }
        let snapshot = try BackupInterop.snapshot(from: core, flavor: format, version: version)
        guard photoIDs == snapshot.photoIDs else {
            throw DiaryError.invalid("备份的照片文件不完整。原有数据未更改。")
        }
        progress(size, max(1, size))
        return PreparedBackup(snapshot: snapshot, folder: temporary)
    }

    static func installMedia(_ backup: PreparedBackup, into folder: URL) throws -> [URL] {
        let manager = FileManager.default
        var installed: [URL] = []
        do {
            for id in backup.snapshot.photoIDs {
                try Task.checkCancellation()
                let dst = photoURL(in: folder, id: id)
                let src = photoURL(in: backup.folder.url, id: id)
                if manager.fileExists(atPath: dst.path) {
                    guard manager.contentsEqual(atPath: src.path, andPath: dst.path) else {
                        throw DiaryError.invalid("照片标识与现有照片冲突；现有数据未被覆盖。")
                    }
                } else {
                    let pending = folder.appendingPathComponent(".backup-\(UUID().uuidString)")
                    defer { try? manager.removeItem(at: pending) }
                    try manager.copyItem(at: src, to: pending)
                    try manager.moveItem(at: pending, to: dst)
                    installed.append(dst)
                    #if canImport(UIKit)
                    // A copied file can inherit the strict temporary protection.
                    // Match existing diary photos only on newly installed files.
                    if backup.folder.privateCloud {
                        try manager.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                                                  ofItemAtPath: dst.path)
                    }
                    #endif
                }
            }
            return installed
        } catch {
            remove(installed)
            throw error
        }
    }

    static func remove(_ urls: [URL]) {
        for url in urls { try? FileManager.default.removeItem(at: url) }
    }

    private static func withPhotoPool<T>(_ task: () throws -> T) rethrows -> T {
        #if canImport(ObjectiveC)
        try autoreleasepool(invoking: task)
        #else
        try task()
        #endif
    }
}

private final class BackupJSONInput {
    let file: FileHandle
    private var data = Data()
    private var offset = 0
    private(set) var position = 0
    var invalid: DiaryError { .invalid("无法读取备份。请选择本 App 导出的完整 JSON 文件。") }

    init(_ file: FileHandle) { self.file = file }

    private func peek() throws -> UInt8? {
        if offset >= data.count {
            data = try file.read(upToCount: 65_536) ?? Data()
            offset = 0
        }
        return offset < data.count ? data[offset] : nil
    }

    private func take() throws -> UInt8? {
        guard let byte = try peek() else { return nil }
        position += 1
        guard position <= BackupTransfer.maximumBackup else { throw DiaryError.invalid("备份超过 256 MB。") }
        offset += 1
        return byte
    }

    func peekNonspace() throws -> UInt8? {
        while let b = try peek(), b == 32 || b == 9 || b == 10 || b == 13 { _ = try take() }
        return try peek()
    }

    func require(_ byte: UInt8) throws {
        guard try peekNonspace() == byte else { throw invalid }
        _ = try take()
    }

    func string(limit: Int) throws -> Data {
        try require(34)
        var output = Data([34])
        try consumeString(into: &output, limit: limit)
        return output
    }

    private func consumeString(into output: inout Data, limit: Int) throws {
        var escaped = false
        while let next = try take() {
            guard output.count < limit, next >= 32 else { throw invalid }
            output.append(next)
            if escaped { escaped = false }
            else if next == 34 { return }
            else if next == 92 { escaped = true }
        }
        throw invalid
    }

    func value(limit: Int) throws -> Data {
        guard let first = try peekNonspace() else { throw invalid }
        if first == 34 { return try string(limit: limit) }
        _ = try take()
        var output = Data([first])
        if first == 123 || first == 91 {
            var levels = [first == 123 ? UInt8(125) : UInt8(93)]
            while !levels.isEmpty {
                guard let next = try take(), output.count < limit else { throw invalid }
                output.append(next)
                switch next {
                case 34: try consumeString(into: &output, limit: limit)
                case 123, 91:
                    guard levels.count < 64 else { throw invalid }
                    levels.append(next == 123 ? 125 : 93)
                case 125, 93:
                    guard levels.removeLast() == next else { throw invalid }
                default: break
                }
            }
        } else {
            while let next = try peek(), ![9, 10, 13, 32, 44, 93, 125].contains(next) {
                guard output.count < limit else { throw invalid }
                _ = try take()
                output.append(next)
            }
        }
        return output
    }
}
