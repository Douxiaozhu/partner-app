import CryptoKit
import Foundation

/// Additional media sends use the old, encrypted text stream for a small typed pointer.
enum ChatMediaCodec {
    static let prefix = "[partner:media:v1]\n"
    static let domain = "partner-contact-v1/media"
    static let maxPacket = 8 * 1024 * 1024
    static let maxPlain = maxPacket - 28
    static let maxVoiceMs = 60_000
    static let maxPhotos = 3

    enum Failure: Error, Equatable { case format, unavailable, tooLarge, expired }
    enum Kind: String, Codable, Sendable { case photos, voice }
    struct Pointer: Codable, Equatable, Hashable, Sendable {
        let id: String
        let bytes: Int
        let sha256: String
        var valid: Bool { ChatMediaCodec.validID(id) && (1...maxPlain).contains(bytes) && ChatMediaCodec.validDigest(sha256) }
    }

    struct Manifest: Codable, Equatable, Sendable {
        let type: Kind
        let durationMs: Int?
        let items: [Pointer]

        var valid: Bool {
            guard Set(items.map(\.id)).count==items.count, items.allSatisfy(\.valid) else {return false}
            switch type {
            case .photos: return durationMs==nil && (1...maxPhotos).contains(items.count)
            case .voice: return items.count==1 && durationMs.map{(1...maxVoiceMs).contains($0)}==true
            }
        }

        func text() throws -> String {
            let encoder=JSONEncoder()
            encoder.outputFormatting=[.sortedKeys]
            guard valid,let json=String(data:try encoder.encode(self),encoding:.utf8) else {throw Failure.format}
            return prefix+json
        }

        static func parse(_ text:String) -> Self? {
            guard text.hasPrefix(prefix),text.utf8.count<=1_280 else {return nil}
            let raw=Data(text.dropFirst(prefix.count).utf8)
            guard let json=(try? JSONSerialization.jsonObject(with:raw)) as? [String:Any],
                  let parsed=try? JSONDecoder().decode(Self.self,from:raw),parsed.valid,
                  Set(json.keys)==(parsed.type == .photos ? ["type","items"] : ["type","durationMs","items"]),
                  let rows=json["items"] as? [[String:Any]],
                  rows.allSatisfy({ Set($0.keys)==["id","bytes","sha256"] }) else {return nil}
            return parsed
        }
    }

    struct Capabilities: Decodable, Equatable, Sendable {
        let wireProtocol: String
        let maxPhotos: Int
        let maxVoiceMs: Int
        let maxObjectBytes: Int
        enum CodingKeys: String, CodingKey {
            case wireProtocol="protocol", maxPhotos, maxVoiceMs, maxObjectBytes
        }
        var allowed: Bool {
            wireProtocol=="partner-contact-media-v1" && (1...ChatMediaCodec.maxPhotos).contains(maxPhotos)
                && (1...ChatMediaCodec.maxVoiceMs).contains(maxVoiceMs) && (29...ChatMediaCodec.maxPacket).contains(maxObjectBytes)
        }
    }

    struct Acknowledgment: Decodable, Sendable {
        let id: String
        let bytes: Int
        let sha256: String
        let expiresAt: Int64
        func accepts(_ pointer:Pointer, now:Int64) -> Bool {
            pointer.id==id && bytes==pointer.bytes+28 && sha256==pointer.sha256 && expiresAt>now
        }
    }

    struct SealedObject: Sendable {
        let pointer: Pointer
        let packet: Data
    }

    struct Draft: Sendable {
        let manifest: Manifest
        let objects: [SealedObject]
    }

    struct Audience: Sendable {
        let pair: String
        let actor: String
        let peer: String
        fileprivate let key: SymmetricKey

        init(circle:String,pair:String,actor:String,peer:String) throws {
            guard validID(pair), validID(actor), validID(peer), actor != peer, let raw=hex(circle),raw.count==32 else {throw Failure.format}
            self.pair=pair;self.actor=actor;self.peer=peer
            key=HKDF<SHA256>.deriveKey(inputKeyMaterial:SymmetricKey(data:raw),salt:Data(pair.utf8),
                info:Data(domain.utf8),outputByteCount:32)
        }

        private func aad(_ sender:String,_ id:String) throws -> Data {
            guard sender==actor || sender==peer, validID(id) else {throw Failure.format}
            return Data([domain,pair,sender,id].joined(separator:"\n").utf8)
        }

        func seal(_ clear:Data,id:String=UUID().uuidString.lowercased(),nonce:Data?=nil) throws -> SealedObject {
            guard (1...maxPlain).contains(clear.count) else {throw Failure.tooLarge}
            let iv=try nonce.map{try AES.GCM.Nonce(data:$0)}
            let box=try AES.GCM.seal(clear,using:key,nonce:iv,authenticating:aad(actor,id))
            guard let packet=box.combined else {throw Failure.format}
            return .init(pointer:.init(id:id,bytes:clear.count,sha256:digest(packet)),packet:packet)
        }

        func open(_ packet:Data, pointer:Pointer, sender:String) throws -> Data {
            guard pointer.valid,(29...maxPacket).contains(packet.count),packet.count==pointer.bytes+28,
                  digest(packet)==pointer.sha256 else {throw Failure.format}
            do {
                return try AES.GCM.open(AES.GCM.SealedBox(combined:packet),using:key,authenticating:aad(sender,pointer.id))
            } catch {throw Failure.format}
        }

        func prepare(_ originals:[Data],type:Kind,durationMs:Int?,limits:Capabilities) throws -> Draft {
            guard limits.allowed, (1...(type == .photos ? limits.maxPhotos : 1)).contains(originals.count),
                  durationMs.map({(1...limits.maxVoiceMs).contains($0)}) ?? (type == .photos),
                  originals.allSatisfy({(1...limits.maxObjectBytes-28).contains($0.count)}) else {throw Failure.tooLarge}
            let objects=try originals.map { chunk in try Task.checkCancellation();return try seal(chunk) }
            let manifest=Manifest(type:type,durationMs:durationMs,items:objects.map(\.pointer))
            guard manifest.valid else {throw Failure.format}
            return Draft(manifest:manifest,objects:objects)
        }
    }

    static func validID(_ id:String) -> Bool {
        id.utf8.count==36 && id.range(of:#"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#,options:.regularExpression) != nil
    }
    static func validDigest(_ value:String) -> Bool {
        value.utf8.count==64 && value.utf8.allSatisfy(isHex)
    }
    private static func isHex(_ c:UInt8) -> Bool { (48...57).contains(c) || (97...102).contains(c) }
    static func hex(_ text:String) -> Data? {
        let x=Array(text.utf8)
        guard !x.isEmpty,x.count % 2==0,x.allSatisfy(isHex) else {return nil}
        func nibble(_ c:UInt8) -> UInt8 { c<=57 ? c-48 : c-87 }
        return Data(stride(from:0,to:x.count,by:2).map { nibble(x[$0]) << 4 | nibble(x[$0+1]) })
    }
    static func digest(_ data:Data) -> String { SHA256.hash(data:data).map{String(format:"%02x",$0)}.joined() }

    /// One ephemeral, scope-owned cache of verified ciphertext only. Decrypted frames belong to visible views.
    actor Cache {
        private var entries:[String:Data]=[:]
        private var order:[String]=[]
        func read(_ key:String) -> Data? {
            guard let data=entries[key] else {return nil}
            order.removeAll{$0==key};order.append(key)
            return data
        }
        func put(_ data:Data,key:String) {
            guard !data.isEmpty,data.count<=maxPacket else {return}
            order.removeAll{$0==key}
            entries[key]=data;order.append(key)
            var total=entries.values.reduce(0){$0+$1.count}
            while order.count>9 || total>18*1024*1024 {
                total-=entries.removeValue(forKey:order.removeFirst())?.count ?? 0
            }
        }
        func clear() {entries=[:];order=[]}
    }
}
