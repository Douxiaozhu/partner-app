import Foundation

/// Per-record comparison using the local digest and remote version stored in the same mirror commit.
enum WholeDiaryDelta {
    enum Next: Equatable { case nothing, remote, push, delete, conflict }
    struct Applied: Codable, Equatable, Sendable {
        let version: Int
        let localDigest: String?
    }
    struct Checkpoint: Codable, Sendable {
        let records: [String:Applied]
    }
    enum ReceiveGate: Equatable { case allow, pendingLocal, incomplete }
    /// Metadata digests identify local edits, including new or deleted photo references.
    /// Chunk bytes are immutable and validated during install; a missing local copy can be restored.
    static func receiveGate(base:[String:Applied],local:[String:String],remote:[String:Int],photoChunks:Set<String>) -> ReceiveGate {
        guard base.allSatisfy({ (remote[$0.key] ?? 0) >= $0.value.version }) else {return .incomplete}
        for key in Set(base.keys).union(local.keys) {
            if photoChunks.contains(key) && local[key]==nil {continue}
            if local[key] != base[key]?.localDigest {return .pendingLocal}
        }
        return .allow
    }
    static func plan(baseVersion: Int, baseLocal: String?, remoteVersion: Int,
                     tombstone: Bool, local: String?, sameAsRemote: Bool) -> Next {
        if baseVersion < 0 || remoteVersion < 0 || remoteVersion < baseVersion { return .conflict }
        if sameAsRemote { return .nothing }
        if local == baseLocal { return remoteVersion == baseVersion ? .nothing : .remote }
        if tombstone || remoteVersion != baseVersion { return .conflict }
        if local == nil { return baseVersion == 0 ? .nothing : .delete }
        return .push
    }
}
