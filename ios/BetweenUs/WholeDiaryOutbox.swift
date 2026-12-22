import Foundation

/// One account/space's pending encrypted wire operations, not diary contents or credentials.
struct WholeDiaryOutbox {
    struct Queued: Codable, Equatable, Sendable {
        let space: String
        let id: String
        let base: Int
        let cipher: String
        let deleted: Bool
        // Only local crash-recovery metadata; request serialization still selects wire fields explicitly.
        var nativeDigest: String? = nil
    }
    private let root: URL
    private let space: String
    private let manager = FileManager.default
    private let maximum = 251_000
    private static let evidenceName = #"\A[0-9a-f]{64}\.retry-[0-9a-f-]{36}\z"#
    private func fail() -> DiaryError { .invalid("无法安全处理待同步数据，原手帐未改动。") }
    // The caller supplies the private, backup-excluded Application Support directory.
    init(privateRoot: URL, account: String, space: String) throws {
        guard account.range(of: #"\A[a-z][a-z0-9_]{3,23}\z"#, options:.regularExpression) != nil,
              space.range(of: #"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#, options:.regularExpression) != nil else {
            throw DiaryError.invalid("共同手帐范围无效。")
        }
        self.space=space
        self.root=privateRoot.resolvingSymlinksInPath().appendingPathComponent("journal-v4-outbox",isDirectory:true)
            .appendingPathComponent(account,isDirectory:true).appendingPathComponent(space,isDirectory:true)
    }
    // Only the caller's private root may be aliased. Check each component before
    // following it, including on an already open queue. Only absence means empty.
    private func exists(_ url: URL, as expected: FileAttributeType) throws -> Bool {
        let attributes: [FileAttributeKey: Any]
        do { attributes = try manager.attributesOfItem(atPath:url.path) }
        catch let error as CocoaError where [.fileNoSuchFile, .fileReadNoSuchFile].contains(error.code) {
            return false
        }
        guard attributes[.type] as? FileAttributeType == expected else { throw fail() }
        return true
    }
    private func queueExists() throws -> Bool {
        let owner = root.deletingLastPathComponent()
        for directory in [owner.deletingLastPathComponent(), owner, root] {
            guard try exists(directory, as:.typeDirectory) else { return false }
        }
        return true
    }
    private func file(_ id: String) throws -> URL {
        guard id.range(of: #"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil else { throw fail() }
        return root.appendingPathComponent(id).appendingPathExtension("json")
    }
    private func validate(_ op: Queued) throws -> URL {
        guard op.space==space, (0..<1_000_000_000).contains(op.base), !op.deleted||op.base>0,
              op.nativeDigest.map({$0.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil}) ?? true,
              !op.deleted || op.nativeDigest == nil,
              op.cipher.utf8.count % 4 != 1,
              op.cipher.range(of: #"\A[A-Za-z0-9_-]{39,250000}\z"#,options:.regularExpression) != nil else { throw fail() }
        return try file(op.id)
    }
    private func read(_ url: URL, history: Bool = false) throws -> Queued {
        let parent = url.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL.path
        let expectedParent = root.resolvingSymlinksInPath().standardizedFileURL.path
        guard parent == expectedParent else { throw fail() }
        if history, url.lastPathComponent.range(of:Self.evidenceName,options:.regularExpression) == nil { throw fail() }
        // Recheck the file itself, even if its URL cached metadata before a network round trip.
        let attributes = try manager.attributesOfItem(atPath:url.path)
        guard attributes[.type] as? FileAttributeType == .typeRegular,
              let size = attributes[.size] as? NSNumber, (1...maximum).contains(size.intValue) else { throw fail() }
        let operation=try JSONDecoder().decode(Queued.self,from:Data(contentsOf:url))
        let expected = try validate(operation)
        if history {
            guard url.lastPathComponent.hasPrefix(operation.id + ".retry-") else { throw fail() }
        } else if expected.lastPathComponent != url.lastPathComponent { throw fail() }
        return operation
    }
    private func paths() throws -> [URL] {
        guard try queueExists() else { return [] }
        let files=try manager.contentsOfDirectory(at:root,includingPropertiesForKeys:[.fileSizeKey],options:[.skipsHiddenFiles])
            .filter { $0.lastPathComponent.range(of: #"\A[0-9a-f]{64}\.json\z"#,options:.regularExpression) != nil }
        guard files.count<=8192 else {throw fail()}
        return files.sorted { $0.lastPathComponent<$1.lastPathComponent }
    }
    // Retain a private, sealed copy, but never put it back in the replay queue.
    func quarantine(_ blocked: Queued) throws {
        let target = try validate(blocked)
        guard try queueExists(), try read(target) == blocked else { throw fail() }
        let parked = target.deletingPathExtension().appendingPathExtension("private-" + UUID().uuidString.lowercased())
        try manager.moveItem(at: target, to: parked)
    }

    // All calls are serialized by the per-scope coordinator.
    func pending() throws -> [Queued] { try paths().map { try read($0) } }
    func hold(_ op: Queued) throws {
        let target=try validate(op)
        if try queueExists(), try exists(target, as:.typeRegular) {
            guard try read(target)==op else { throw fail() }
            return
        }
        let bytes=try JSONEncoder().encode(op)
        let known=try paths()
        let used=try known.reduce(0){ total,url in total+(try url.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? maximum) }
        guard bytes.count<=maximum, known.count<8192, used+bytes.count<=68*1024*1024 else { throw fail() }
        try manager.createDirectory(at:root,withIntermediateDirectories:true)
        #if os(iOS)
        try bytes.write(to:target,options:[.atomic,.completeFileProtection])
        #else
        try bytes.write(to:target,options:.atomic)
        #endif
    }
    /// Only use after an authenticated complete pull proved the request was not accepted.
    /// A newer native edit is already durable and can recreate the operation after a crash.
    func removeUnsent(_ queued: Queued, remoteVersion: Int) throws {
        let target = try validate(queued)
        guard remoteVersion == queued.base, try queueExists(), try read(target) == queued else { throw fail() }
        // A timed-out HTTP request can still commit after our pull. Preserve sealed evidence
        // separately; this file can never be replayed as an active operation.
        let evidence = target.deletingPathExtension().appendingPathExtension("retry-" + UUID().uuidString.lowercased())
        try manager.moveItem(at: target, to: evidence)
    }

    struct Evidence {
        let file: URL
        let op: Queued
    }
    func evidence() throws -> [Evidence] {
        guard try queueExists() else { return [] }
        let entries=try manager.contentsOfDirectory(at:root,includingPropertiesForKeys:[.fileSizeKey,.contentModificationDateKey],
                                                    options:[.skipsHiddenFiles])
            .filter { $0.lastPathComponent.range(of:Self.evidenceName,options:.regularExpression) != nil }
        var total=0
        var latest:[Evidence]=[]
        for url in entries.sorted(by: { lhs,rhs in
            let a=(try? lhs.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            let b=(try? rhs.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            return a > b
        }) {
            let size=try url.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? maximum
            if latest.count >= 256 || total + size > 16 * 1024 * 1024 {
                guard try exists(url, as:.typeRegular) else { throw fail() }
                try manager.removeItem(at:url)
                continue
            }
            total+=size
            latest.append(.init(file:url,op:try read(url,history:true)))
        }
        return latest
    }
    func finishEvidence(_ evidence: Evidence) throws {
        guard try queueExists(), try read(evidence.file,history:true)==evidence.op else {throw fail()}
        try manager.removeItem(at:evidence.file)
    }

    @discardableResult
    func acknowledge(_ sent:Queued, id:String, version:Int)throws -> Bool {
        let target=try validate(sent)
        guard sent.id==id, version==sent.base+1, try queueExists(),
              try exists(target, as:.typeRegular), try read(target)==sent else {return false}
        try manager.removeItem(at:target)
        return true
    }
}

@MainActor
struct WholeDiarySender {
    struct Acknowledgement { let id: String; let version: Int }
    let outbox: WholeDiaryOutbox
    let stillAuthorized: () -> Bool
    let send: (WholeDiaryOutbox.Queued) async throws -> Acknowledgement

    func flush(maximum: Int) async throws -> Int {
        guard (1...32).contains(maximum) else {throw DiaryError.invalid("同步请求批次无效。")}
        try ensure()
        var count=0
        for operation in try outbox.pending().prefix(maximum) {
            try ensure()
            let answer=try await send(operation)
            try ensure()
            guard try outbox.acknowledge(operation,id:answer.id,version:answer.version) else {
                throw DiaryError.invalid("同步确认不匹配，稍后自动重试。")
            }
            count += 1
        }
        return count
    }

    private func ensure() throws {
        try Task.checkCancellation()
        guard stillAuthorized() else {throw DiaryError.invalid("共同手帐登录或绑定已变化。")}
    }
}
