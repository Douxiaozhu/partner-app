import Foundation

/// Explicit application-support ownership. A single validated account can never resolve to the
/// private diary, a sibling account, offline tracks, or the entire sync/cache root.
struct AccountLocalFiles: Sendable {
    enum Group: CaseIterable {
        case outbox, journalStaging, mirror, footprints, cycles, aiHistory
    }
    let support: URL
    let owner: String

    init(support: URL, owner: String) throws {
        guard Self.isAccount(owner) else { throw CocoaError(.fileWriteInvalidFileName) }
        self.support=support
        self.owner=owner
    }

    static func isAccount(_ value: String) -> Bool {
        value.range(of:#"\A[a-z][a-z0-9_]{3,23}\z"#,options:.regularExpression) != nil
    }

    private func components(_ group: Group) -> [String] {
        switch group {
        case .outbox: return ["BetweenUs","JournalSync","journal-v4-outbox",owner]
        case .journalStaging: return ["BetweenUs","JournalSync","staging",owner]
        case .mirror: return ["BetweenUs","SharedMirrors",owner]
        case .aiHistory: return ["PartnerAIHistory-v1", owner]
        case .cycles: return ["PartnerCycles-v1", owner]
        case .footprints: return ["BetweenUsPrivateFootprints-v1",Self.footprintSubdirectory(owner)]
        }
    }

    // "offline" was reserved for private tracks. An account with that spelling must not address it.
    static func footprintSubdirectory(_ account: String?) -> String {
        guard let account else { return "offline" }
        return account == "offline" ? "account-offline" : account
    }

    func directory(_ group: Group) -> URL {
        components(group).reduce(support) { $0.appendingPathComponent($1,isDirectory:true) }
    }

    /// Attempt all independent groups even if one fails. No path or account data is logged.
    func removePairedData() -> Bool {
        var complete=true
        for group in Group.allCases {
            do { try Self.remove(components(group),below:support,lastIsDirectory:true) }
            catch { complete=false }
        }
        return complete
    }

    static func remove(_ components: [String], below root: URL, lastIsDirectory: Bool) throws {
        guard !components.isEmpty,
              components.allSatisfy({ !$0.isEmpty && $0 != "." && $0 != ".." && !$0.contains("/") && !$0.contains("\0") })
        else { throw CocoaError(.fileWriteInvalidFileName) }
        let fm=FileManager.default
        let trustedRoot=root.resolvingSymlinksInPath().standardizedFileURL
        var target=trustedRoot
        for (index,component) in components.enumerated() {
            target=target.appendingPathComponent(component)
            let kinds: [FileAttributeKey:Any]
            do { kinds=try fm.attributesOfItem(atPath:target.path) }
            catch let issue as CocoaError where [.fileNoSuchFile,.fileReadNoSuchFile].contains(issue.code) { return }
            let expected: FileAttributeType=lastIsDirectory || index < components.count-1 ? .typeDirectory : .typeRegular
            // lstat-style attributes on each step prevent following a symlink into another account.
            guard kinds[.type] as? FileAttributeType == expected else { throw CocoaError(.fileWriteInvalidFileName) }
        }
        try fm.removeItem(at:target)
    }
}
