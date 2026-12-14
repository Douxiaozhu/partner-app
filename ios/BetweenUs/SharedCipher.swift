import CryptoKit
import Foundation
import Security

enum SharedCipher {
    static let host = "https://partner-sync.shidoudou.ccwu.cc"
    struct Failure: LocalizedError {
        let reason: String
        var errorDescription: String? { L(reason) }
    }
    static func newKey() throws -> String {
        var bytes = [UInt8](repeating: 0, count: 32)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else {
            throw Failure(reason: "无法生成安全密钥。")
        }
        return bytes.map { String(format: "%02x", $0) }.joined()
    }
    static func normalizedKey(_ input: String) throws -> String {
        let key = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard key.range(of: #"\A[0-9a-f]{64}\z"#, options: .regularExpression) != nil else {
            throw Failure(reason: "请填写完整的同步密钥。")
        }
        return key
    }
    static func username(_ raw: String) throws -> String {
        let result = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard result.range(of: #"\A[a-z][a-z0-9_]{3,23}\z"#, options: .regularExpression) != nil else {
            throw Failure(reason: "用户名用 4–24 位英文字母、数字或下划线，开头必须是字母。")
        }
        return result
    }
    static func isID(_ value: String) -> Bool {
        value.range(of: #"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#, options: .regularExpression) != nil
    }
    static func bundle(space: String, invite: String, spaceKey: String) throws -> String {
        guard isID(space) else { throw Failure(reason: "绑定编号无效。") }
        return "partner3." + space + "." + (try normalizedKey(invite)) + "." + (try normalizedKey(spaceKey))
    }
    static func splitBundle(_ raw: String) throws -> (space: String, invite: String, spaceKey: String) {
        let parts = try SyncPilotWire.inviteCode(raw).split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4, parts[0] == "partner3", isID(String(parts[1])) else { throw Failure(reason: "请复制完整的绑定码。") }
        return (String(parts[1]),try normalizedKey(String(parts[2])), try normalizedKey(String(parts[3])))
    }
    private static func key(_ raw: String) throws -> SymmetricKey {
        let chars = Array(try normalizedKey(raw))
        return SymmetricKey(data: Data(stride(from: 0, to: 64, by: 2).compactMap { UInt8(String(chars[$0...$0+1]),radix:16) }))
    }
    private static func aad(space: String, id: String) throws -> Data {
        let re = #"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#
        guard [space,id].allSatisfy({ $0.range(of: re, options: .regularExpression) != nil }) else {
            throw Failure(reason: "同步记录编号无效。")
        }
        return Data("partner-shared-v3\n\(space)\n\(id)".utf8)
    }
    static func seal(space: String, id: String, key rawKey: String, plaintext: Data) throws -> String {
        guard plaintext.count <= 6000 else { throw Failure(reason: "这条记录太长，缩短文字后再保存。") }
        let encrypted = try AES.GCM.seal(plaintext, using: key(rawKey), authenticating: aad(space: space,id:id))
        guard let bytes = encrypted.combined else { throw Failure(reason: "无法加密这条记录。") }
        return bytes.base64EncodedString().replacingOccurrences(of:"+",with:"-").replacingOccurrences(of:"/",with:"_").replacingOccurrences(of:"=",with:"")
    }
    static func open(space: String, id: String, key rawKey: String, ciphertext: String) throws -> Data {
        guard ciphertext.range(of: #"\A[A-Za-z0-9_-]{39,8200}\z"#, options: .regularExpression) != nil else {
            throw Failure(reason: "共享密文格式无效。")
        }
        var raw = ciphertext.replacingOccurrences(of:"-",with:"+").replacingOccurrences(of:"_",with:"/")
        raw += String(repeating:"=",count:(4 - raw.count % 4) % 4)
        guard let data = Data(base64Encoded: raw) else { throw Failure(reason: "共享密文已损坏。") }
        return try AES.GCM.open(AES.GCM.SealedBox(combined:data),using:key(rawKey),authenticating:aad(space:space,id:id))
    }
}

extension SharedCipher {
    static func diaryID(collection: String, stableID: String, circle: String) throws -> String {
        let mac = HMAC<SHA256>.authenticationCode(for: Data("record:\(collection):\(stableID)".utf8), using: try key(circle))
        return mac.map { String(format:"%02x",$0) }.joined()
    }
    private static func diaryAAD(space: String, id: String, version: Int) throws -> Data {
        guard isID(space), try normalizedKey(id) == id, (1...1_000_000_000).contains(version) else { throw Failure(reason:"共同手帐记录编号无效。") }
        return Data("partner-journal-v4\n\(space)\n\(id)\n\(version)".utf8)
    }
    static func sealDiary(space: String, id: String, version: Int, circle: String, plaintext: Data) throws -> String {
        guard !plaintext.isEmpty, plaintext.count <= WholeDiaryProjection.maxPlain else { throw Failure(reason:"共同手帐记录太长。") }
        let result = try AES.GCM.seal(plaintext, using: key(circle), authenticating: diaryAAD(space:space,id:id,version:version))
        guard let bytes = result.combined else { throw Failure(reason:"无法加密共同手帐。") }
        return bytes.base64EncodedString().replacingOccurrences(of:"+",with:"-").replacingOccurrences(of:"/",with:"_").replacingOccurrences(of:"=",with:"")
    }
    static func openDiary(space: String, id: String, version: Int, circle: String, wire: String) throws -> Data {
        guard (39...250_000).contains(wire.utf8.count), wire.utf8.allSatisfy({ (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 45 || $0 == 95 }) else { throw Failure(reason:"共同手帐记录密文无效。") }
        var raw = wire.replacingOccurrences(of:"-",with:"+").replacingOccurrences(of:"_",with:"/")
        raw += String(repeating:"=",count:(4 - raw.count % 4) % 4)
        guard let data = Data(base64Encoded:raw), (29...WholeDiaryProjection.maxPlain+28).contains(data.count) else { throw Failure(reason:"共同手帐记录密文无效。") }
        return try AES.GCM.open(AES.GCM.SealedBox(combined:data), using:key(circle), authenticating:diaryAAD(space:space,id:id,version:version))
    }
}
