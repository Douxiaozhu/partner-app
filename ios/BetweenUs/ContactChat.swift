import Foundation
import CryptoKit
import Observation

/// Pair-scoped encrypted text chat, intentionally separate from the diary, location and backups.
/// Audience fields come from the authenticated /v6/contact/status reply, never the editor.
enum ContactChat {
    static let maximumCursor: Int64 = 9_007_199_254_740_991
    enum Kind: String, Sendable {
        case chat, location
        fileprivate var domain: String { "partner-contact-v1/" + rawValue }
        fileprivate var maxPlain: Int { self == .chat ? 4_000 : 800 }
        fileprivate var maxWire: Int { self == .chat ? 5_500 : 1_200 }
    }

    enum Failure: LocalizedError {
        case badScope, empty, tooLong, badResponse, invalidCipher, rejected(Int, String)
        var errorDescription: String? {
            switch self {
            case .badScope: return "聊天的绑定状态已变化，请重新打开。"
            case .empty: return "请输入消息。"
            case .tooLong: return "消息太长，请分成几条发送。"
            case .badResponse, .invalidCipher: return "无法安全读取聊天数据。"
            case let .rejected(_, code):
                switch code {
                case "not_found": return "聊天暂未开放。"
                case "pair_required", "space_changed", "login_required": return "登录或绑定已失效，请重新打开。"
                case "slow_down": return "发送太快，请稍后再试。"
                case "chat_full": return "聊天记录已达目前的保存上限。"
                default: return "暂时无法发送或接收消息。"
                }
            }
        }
        var invalidatesScope: Bool {
            guard case let .rejected(status, code) = self else { return false }
            return [401, 404].contains(status) || ["space_changed", "pair_required", "login_required", "consent_required"].contains(code)
        }

        var terminalSend: Bool {
            switch self {
            case .empty, .tooLong, .badScope: return true
            case .rejected(_, let code):
                return ["chat_full", "bad_message", "bad_request", "invalid_cipher", "id_conflict", "message_id_conflict"].contains(code)
            default: return false
            }
        }
    }

    struct Scope: Sendable {
        let space: String
        let actor: String
        let peer: String
        let cacheOwner: String?
        fileprivate let key: SymmetricKey

        init(space: String, actor: String, peer: String, circle: String, cacheOwner: String? = nil) throws {
            guard ContactChat.validID(space), ContactChat.validID(actor), ContactChat.validID(peer),
                  actor != peer, cacheOwner.map(AccountLocalFiles.isAccount) ?? true else { throw Failure.badScope }
            self.space = space
            self.actor = actor
            self.peer = peer
            self.cacheOwner = cacheOwner
            self.key = try ContactChat.key(.chat, circle: circle, space: space)
        }
        fileprivate func aad(_ sender: String, _ id: String) throws -> Data {
            guard sender == actor || sender == peer else { throw Failure.badScope }
            return try ContactChat.aad(.chat, space: space, sender: sender, id: id, tick: 0)
        }
    }

    /// A chronological anchor, not a pixel position or a copy of message contents.
    struct ConversationViewport: Equatable {
        static let batchSize=100
        let anchor: Int64? // nil means follow the newest message
        let revealedCount: Int

        static func capture(messages:[Message],visible:Set<Int64>,revealedCount:Int) -> Self? {
            guard let oldest=messages.first?.seq, let newest=messages.last?.seq,
                  let first=visible.min(), (oldest...newest).contains(first) else { return nil }
            return .init(anchor:visible.contains(newest) ? nil : first,revealedCount:revealedCount)
        }

        func fitting(_ messages:[Message]) -> Self {
            let count=max(Self.batchSize,min(10_000,revealedCount))
            guard let anchor, let index=messages.firstIndex(where:{$0.seq==anchor}) else {
                return .init(anchor:nil,revealedCount:count)
            }
            return .init(anchor:anchor,revealedCount:max(count,messages.count-index))
        }
    }

    struct ConversationPresentation {
        var search=""
        var viewport: ConversationViewport?
    }

    /// Only network errors can schedule automatic delivery. A server rejection or a
    /// certificate failure leaves the pending message under the sender's control.
    static func transient(_ error:Error) -> Bool {
        // A relay can lose its upstream response after the Worker has committed.
        // Only authenticated catch-up and reuse of the identical wire ID permit retry.
        if case let .rejected(status,code)? = error as? Failure {
            return [502,503,504].contains(status) && ["contact_unavailable","upstream_unavailable"].contains(code)
        }
        guard let code=(error as? URLError)?.code else {return false}
        switch code {
        case .cannotFindHost,.dnsLookupFailed,.notConnectedToInternet,.networkConnectionLost,.timedOut,.cannotConnectToHost: return true
        default: return false
        }
    }

    /// The first retry requires a completed, authenticated catch-up. Later attempts back off.
    /// Only an explicit Send can create a plan. Never retry a policy rejection or TLS failure.
    struct DeliveryRetry {
        private var attempts=0
        private var deadline:ContinuousClock.Instant?
        private var expires:ContinuousClock.Instant?
        mutating func failed(_ error:Error, now:ContinuousClock.Instant = .now) {
            guard transient(error),attempts<3 else {deadline=nil;return}
            if expires==nil {expires=now.advanced(by:.seconds(900))}
            deadline=now.advanced(by:.seconds([2,10,30][attempts]))
        }
        func due(now:ContinuousClock.Instant = .now) -> Bool {
            guard let deadline,let expires else {return false}
            return now>=deadline && now<expires
        }
        mutating func take(now:ContinuousClock.Instant = .now) -> Bool {
            guard due(now:now) else {return false}
            self.deadline=nil
            attempts+=1
            return true
        }
        struct Timing: Codable {
            let attempts: Int
            let due: Date
            let expires: Date
        }
        func timing(now: ContinuousClock.Instant = .now, wall: Date = Date()) -> Timing? {
            guard let deadline, let expires, now < expires else { return nil }
            func date(_ instant: ContinuousClock.Instant) -> Date {
                let t = now.duration(to: instant).components
                return wall.addingTimeInterval(Double(t.seconds) + Double(t.attoseconds) / 1e18)
            }
            return Timing(attempts: attempts, due: date(deadline), expires: date(expires))
        }
        mutating func restore(_ timing: Timing, now: ContinuousClock.Instant = .now, wall: Date = Date()) {
            let remaining = timing.expires.timeIntervalSince(wall)
            guard (0..<3).contains(timing.attempts), remaining > 0, remaining <= 900,
                  timing.due <= timing.expires else { return }
            attempts = timing.attempts
            deadline = now.advanced(by:.seconds(max(0, timing.due.timeIntervalSince(wall))))
            expires = now.advanced(by:.seconds(remaining))
        }
    }

    /// One small, device-only Keychain item per account. The double envelope binds the
    /// ciphertext and retry permission to the exact owner, pair, sender, peer and circle.
    /// Unsent drafts, location messages, tokens and attachment bytes are never stored here.
    struct DeliveryStore {
        let sessionHash: String
        let get: (String) throws -> String?
        let put: (String, String?) throws -> Void
        static func slot(_ owner: String) -> String { "chat-pending-v1:" + owner }
        struct Record: Codable {
            let pending: Pending
            let sessionHash: String
            let timing: DeliveryRetry.Timing?
        }
        private func context(_ owner: String, _ scope: Scope) -> Data {
            Data(["partner-chat-pending-v1",owner,scope.space,scope.actor,scope.peer].joined(separator:"\n").utf8)
        }
        private func key(_ scope: Scope, _ aad: Data) -> SymmetricKey {
            HKDF<SHA256>.deriveKey(inputKeyMaterial:scope.key,salt:aad,info:Data("pending-at-rest".utf8),outputByteCount:32)
        }
        func read(owner: String, scope: Scope) throws -> (Record, String)? {
            guard let raw = try get(Self.slot(owner)) else { return nil }
            let aad = context(owner, scope)
            guard raw.utf8.count <= 16_384, let bytes = Data(base64Encoded: raw) else { throw Failure.invalidCipher }
            let clear = try AES.GCM.open(AES.GCM.SealedBox(combined:bytes),using:key(scope,aad),authenticating:aad)
            let saved = try JSONDecoder().decode(Record.self,from:clear)
            let wire = saved.pending
            guard wire.space == scope.space, wire.sender == scope.actor else { throw Failure.badScope }
            return try (saved, ContactChat.open(scope,sender:wire.sender,id:wire.id,cipher:wire.cipher))
        }
        func write(_ pending: Pending?, timing: DeliveryRetry.Timing?, owner: String, scope: Scope) throws {
            let slot = Self.slot(owner)
            guard let pending else { try put(slot,nil); return }
            let aad = context(owner, scope)
            let record = Record(pending:pending,sessionHash:sessionHash,timing:timing)
            let payload = try JSONEncoder().encode(record)
            guard let bytes = try AES.GCM.seal(payload,using:key(scope,aad),authenticating:aad).combined else {
                throw Failure.invalidCipher
            }
            try put(slot,bytes.base64EncodedString())
        }
    }

    /// Drafts and search stay in memory. Only explicit Send actions can persist a sealed item.
    /// A revoked lease cannot mutate a newer conversation with the same participants.
    @MainActor @Observable final class ComposerMemory {
        struct Lease: Equatable {
            fileprivate let owner: String
            fileprivate let space: String
            fileprivate let actor: String
            fileprivate let peer: String
            fileprivate let key: SymmetricKey
            let identity = UUID()
        }
        struct Sending {
            let wire: Pending
            let text: String
            fileprivate let clearsDraft: Bool
            fileprivate let draft: String
            fileprivate let quoteID: String?

            // A fixed location always requires an explicit tap, even when
            // carried in a quoted reply or restored from an older outbox.
            var manualOnly: Bool {
                QuoteText.split(text).body.hasPrefix(LocationText.prefix)
            }
        }
        struct Snapshot {
            fileprivate(set) var draft = ""
            fileprivate(set) var quote: Message?
            fileprivate(set) var pending: Sending?
            fileprivate(set) var busy = false
            fileprivate(set) var storageFailed = false
        }

        private var owner: String?
        private var signedIn = false
        private var bindingKnown = false
        private var knownSpace: String?
        private var lease: Lease?
        private var snapshot = Snapshot()
        @ObservationIgnored private var retry = DeliveryRetry()
        @ObservationIgnored private var currentAuthorization=UUID()
        @ObservationIgnored private var sendAuthorization:UUID?
        @ObservationIgnored private var presentation = ConversationPresentation()
        @ObservationIgnored private var delivery: (store: DeliveryStore, scope: Scope)?
        @ObservationIgnored private var visibleView: UUID?
        @ObservationIgnored private var limitedUntil: ContinuousClock.Instant?
        @ObservationIgnored private var checkedUnopened = false

        func opened(_ view: UUID, in access: Lease) {
            if isCurrent(access) { visibleView = view }
        }
        func closed(_ view: UUID) {
            if visibleView == view { visibleView = nil }
        }
        func limited(in access: Lease) {
            if isCurrent(access) { limitedUntil = .now.advanced(by:.seconds(70)) }
        }
        var limited: Bool { limitedUntil.map { $0 > .now } ?? false }

        /// At most one Keychain lookup per unopened account/space. Once chat has
        /// opened, the live composer itself is authoritative until it is revoked.
        func needsForegroundCheck(owner username:String, space:String) -> Bool {
            guard signedIn, owner == username, bindingKnown, knownSpace == space,
                  visibleView == nil, !limited else {return false}
            if let lease { return lease.space == space && pendingForForeground(in:lease) != nil }
            guard !checkedUnopened else {return false}
            checkedUnopened=true
            return true
        }
        func pendingForForeground(in access: Lease, now:ContinuousClock.Instant = .now) -> Sending? {
            guard isCurrent(access), visibleView == nil, !limited, !snapshot.busy, retry.due(now:now),
                  let item=snapshot.pending, !item.manualOnly else { return nil }
            return item
        }

        /// Called only after the foreground coordinator revalidates membership and
        /// contact scope. Never mark messages read while the chat screen is closed.
        func catchUpAndDeliver(_ item:Sending, in access:Lease, client:Client, disk:HistoryDisk,
                               now:() -> ContinuousClock.Instant = { .now },
                               authorized:() -> Bool) async throws {
            func current() -> Bool {
                !Task.isCancelled && pendingForForeground(in:access,now:now())?.wire == item.wire &&
                client.scope.actor == access.actor && client.scope.peer == access.peer &&
                client.scope.space == access.space && client.scope.key == access.key &&
                client.scope.cacheOwner == access.owner && authorized()
            }
            guard current() else {return}
            var history=await disk.read(client.scope)
            guard current(), !reconcile(history.messages,in:access) else {return}
            // Continue a long backlog at the next diary tick rather than starving sync.
            for _ in 0..<4 {
                guard current() else {return}
                let page=try await client.poll(after:history.cursor)
                guard current() else {return}
                if !page.messages.isEmpty {
                    history=try await disk.append(page,after:history.cursor,in:client.scope)
                    guard current(), !reconcile(history.messages,in:access) else {return}
                }
                if page.more {continue}
                guard current(), begin(item,in:access,automatic:true,now:now()) else {return}
                do {
                    _ = try await client.send(item.wire)
                    _ = accepted(item,in:access)
                } catch {
                    let terminal=(error as? Failure)?.terminalSend == true
                    _ = failed(item,terminal:terminal,in:access,error:error,now:now())
                    throw error
                }
                return
            }
        }

        private func persist(in access: Lease, now: ContinuousClock.Instant = .now) {
            guard let delivery, access == lease else { return }
            let current = snapshot.pending
            if current?.manualOnly == true { return }
            do {
                try delivery.store.write(current?.wire, timing:retry.timing(now:now),owner:access.owner,scope:delivery.scope)
                snapshot.storageFailed = false
            } catch { snapshot.storageFailed = true }
        }

        func updateAccount(_ username: String?) {
            if let username, username != owner {
                discardCurrent()
                bindingKnown = false
                knownSpace = nil
                owner = username
            }
            // A transient authentication expiry hides the composer without giving it to any other account.
            if username==nil {stopAutomaticDelivery()}
            signedIn = username != nil
        }

        func stopAutomaticDelivery() {
            retry=DeliveryRetry()
            currentAuthorization=UUID()
            if let lease, snapshot.pending != nil { persist(in:lease) }
        }

        func discardAccount(_ username: String) {
            guard owner == username else { return }
            discardCurrent()
            bindingKnown = false
            knownSpace = nil
            owner = nil
            signedIn = false
        }

        func observeBinding(owner username: String, space: String?, onlyIfSpace former: String? = nil) {
            guard signedIn, owner == username else { return }
            if let former, (knownSpace ?? lease?.space) != former { return }
            let formerSpace = lease?.space ?? knownSpace
            bindingKnown = true
            knownSpace = space
            if formerSpace != space { discardCurrent() }
        }

        func resume(owner username: String, scope: Scope, store: DeliveryStore? = nil) -> Lease? {
            guard signedIn, owner == username, !bindingKnown || knownSpace == scope.space else { return nil }
            if let lease, lease.space == scope.space, lease.actor == scope.actor, lease.peer == scope.peer,
               lease.key == scope.key {
                if let store, delivery?.store.sessionHash != store.sessionHash {
                    stopAutomaticDelivery()
                    delivery = (store,scope)
                }
                return lease
            }
            discardCurrent()
            let new = Lease(owner: username, space: scope.space, actor: scope.actor, peer: scope.peer, key:scope.key)
            lease = new
            if let store, AccountLocalFiles.isAccount(username) {
                delivery = (store,scope)
                if let (saved,text) = try? store.read(owner:username, scope:scope) {
                    let restored = Sending(wire:saved.pending,text:text,clearsDraft:false,draft:"",quoteID:nil)
                    guard !restored.manualOnly else { return new }
                    snapshot.pending = restored
                    if saved.sessionHash == store.sessionHash, let timing = saved.timing {
                        retry.restore(timing)
                    }
                }
            }
            return new
        }

        func sessionHash(in access: Lease) -> String? {
            isCurrent(access) ? delivery?.store.sessionHash : nil
        }
        func isCurrent(_ access: Lease) -> Bool { signedIn && lease == access }

        func read(_ access: Lease) -> Snapshot { isCurrent(access) ? snapshot : Snapshot() }

        func presentation(for access: Lease) -> ConversationPresentation {
            isCurrent(access) ? presentation : ConversationPresentation()
        }

        func rememberSearch(_ value:String, in access: Lease) {
            guard isCurrent(access) else {return}
            presentation.search=String(value.prefix(4_000))
        }

        func rememberViewport(_ viewport:ConversationViewport, in access:Lease) {
            guard isCurrent(access) else {return}
            presentation.viewport=viewport
        }

        func edit(_ value: String, in access: Lease) {
            guard isCurrent(access) else { return }
            snapshot.draft = value
        }

        func quote(_ message: Message?, in access: Lease) {
            guard isCurrent(access), snapshot.pending == nil else { return }
            if let message, message.sender != access.actor && message.sender != access.peer { return }
            snapshot.quote = message
        }

        func enqueue(_ wire: Pending, text: String, clearsDraft: Bool, in access: Lease) -> Sending? {
            guard isCurrent(access), snapshot.pending == nil, !snapshot.busy,
                  wire.space == access.space, wire.sender == access.actor else { return nil }
            let item = Sending(wire: wire, text: text, clearsDraft: clearsDraft,
                               draft: snapshot.draft, quoteID: snapshot.quote?.id)
            snapshot.pending = item
            retry = DeliveryRetry()
            return item
        }

        func begin(_ item: Sending, in access: Lease, automatic: Bool = false, now:ContinuousClock.Instant = .now) -> Bool {
            guard isCurrent(access), snapshot.pending?.wire == item.wire, !snapshot.busy else { return false }
            if automatic {
                guard snapshot.pending?.manualOnly == false, retry.take(now:now) else {return false}
            } else { retry=DeliveryRetry() }
            sendAuthorization=currentAuthorization
            snapshot.busy = true
            // Save the original wire ID before sending. A crash during an ambiguous send
            // restores a manual retry only. A later transient error can authorize catch-up.
            persist(in:access,now:now)
            return true
        }

        /// A peer may choose the same public message id. A conflict for our sender id
        /// must not acknowledge a different plaintext or trigger an automatic resend.
        func reconcile(_ messages:[Message], in access:Lease) -> Bool {
            guard isCurrent(access),let item=snapshot.pending,
                  let row=messages.first(where:{usesPendingID($0,item.wire)}) else {return false}
            guard row.text.utf8.elementsEqual(item.text.utf8) else {stopAutomaticDelivery();return false}
            return accepted(item,in:access)
        }

        /// A verified acknowledgment can arrive after navigation or system auth expiry. It must
        /// never clear a draft edited since send or a different lease's replacement draft.
        func accepted(_ item: Sending, in access: Lease) -> Bool {
            guard lease == access, snapshot.pending?.wire == item.wire else { return false }
            if item.clearsDraft, snapshot.draft == item.draft, snapshot.quote?.id == item.quoteID {
                snapshot.draft = ""
                snapshot.quote = nil
            }
            snapshot.pending = nil
            snapshot.busy = false
            retry=DeliveryRetry()
            persist(in:access)
            return true
        }

        func failed(_ item: Sending, terminal: Bool, in access: Lease, error:Error?=nil,
                    now:ContinuousClock.Instant = .now) -> Bool {
            guard lease == access, snapshot.pending?.wire == item.wire else { return false }
            snapshot.busy = false
            if let error,!terminal,signedIn,sendAuthorization==currentAuthorization,snapshot.pending?.manualOnly==false {
                retry.failed(error,now:now)
            } else {retry=DeliveryRetry()}
            if terminal { snapshot.pending = nil }
            persist(in:access,now:now)
            return true
        }

        func abandonPending(in access: Lease) {
            guard isCurrent(access), !snapshot.busy else { return }
            if let delivery {
                do { try delivery.store.write(nil,timing:nil,owner:access.owner,scope:delivery.scope) }
                catch { snapshot.storageFailed=true; return }
            }
            snapshot.pending = nil
            snapshot.storageFailed=false
            retry=DeliveryRetry()
        }

        private func discardCurrent() {
            if let delivery, let lease, snapshot.pending != nil {
                try? delivery.store.write(nil,timing:nil,owner:lease.owner,scope:delivery.scope)
            }
            delivery=nil
            checkedUnopened=false
            visibleView=nil
            limitedUntil=nil
            retry=DeliveryRetry()
            lease = nil
            snapshot = Snapshot()
            presentation = ConversationPresentation()
        }
    }

    /// Cache snapshots live outside the diary, exports and iCloud. Each checked pair/account
    /// gets a separate encrypted file; the cache key has a distinct HKDF domain from wire chat.
    struct History: Codable, Sendable {
        var messages: [Message] = []
        // Optional fields keep existing encrypted v1 cache files readable.
        var peerRead: Set<Int64>?
        var localSeen: Set<Int64>?
        // A repeated wire ID may occupy a later sequence. Remember that we consumed
        // it without showing another bubble or asking for that sequence indefinitely.
        var consumedThrough: Int64?
        var cursor: Int64 { consumedThrough ?? messages.last?.seq ?? 0 }
    }

    struct LegacyAudience: Hashable, Sendable {
        let space: String
        let actor: String
        let peer: String

        fileprivate var context: Data {
            Data(["partner-local-chat-v1", space, actor, peer].joined(separator: "\n").utf8)
        }

        fileprivate var filename: String? {
            guard ContactChat.validID(space), ContactChat.validID(actor), ContactChat.validID(peer), actor != peer else { return nil }
            return SHA256.hash(data:context).map { String(format:"%02x",$0) }.joined() + ".sealed"
        }
    }

    actor HistoryDisk {
        static let shared = HistoryDisk()
        private let directory: URL?
        private var retiredOwners: Set<String> = []
        init(directory: URL? = nil) { self.directory = directory }

        private func root() throws -> URL {
            if let directory { return directory }
            return try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
                .appendingPathComponent("ChatHistory-v1",isDirectory:true)
        }

        private func audience(_ scope: Scope) -> LegacyAudience { .init(space:scope.space,actor:scope.actor,peer:scope.peer) }

        private func file(_ scope: Scope, legacy: Bool=false) throws -> URL {
            guard let name=audience(scope).filename else { throw Failure.badScope }
            var folder=try root()
            if !legacy, let owner=scope.cacheOwner {
                folder=folder.appendingPathComponent("accounts",isDirectory:true).appendingPathComponent(owner,isDirectory:true)
            }
            return folder.appendingPathComponent(name)
        }

        private func context(_ scope: Scope) -> Data { audience(scope).context }

        private func usable(_ scope: Scope) -> Bool {
            scope.cacheOwner.map { !retiredOwners.contains($0) } ?? true
        }

        private func key(_ scope: Scope) -> SymmetricKey {
            HKDF<SHA256>.deriveKey(inputKeyMaterial: scope.key, salt: context(scope),
                                  info: Data("history-at-rest".utf8), outputByteCount: 32)
        }

        func read(_ scope: Scope) -> History {
            guard usable(scope), let url=try? file(scope) else { return History() }
            if let saved=readFile(url,scope:scope) { return saved }
            if scope.cacheOwner != nil, let legacy=try? file(scope,legacy:true), let saved=readFile(legacy,scope:scope) {
                // Do not discard the legacy cache until the authenticated copy is safely written.
                do { try write(saved,in:scope); try FileManager.default.removeItem(at:legacy) } catch {}
                return saved
            }
            return History()
        }

        private func readFile(_ url: URL, scope: Scope) -> History? {
            guard let count = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                  count <= 135 * 1024 * 1024,
                  let bytes = try? Data(contentsOf: url),
                  let box = try? AES.GCM.SealedBox(combined: bytes),
                  let json = try? AES.GCM.open(box, using: key(scope), authenticating: context(scope)),
                  let saved = try? JSONDecoder().decode(History.self, from: json),
                  saved.messages.count <= 10_000 else { return nil }
            var last: Int64 = 0
            for row in saved.messages {
                guard row.seq > last, ContactChat.positive(row.seq), ContactChat.positive(row.sent),
                      ContactChat.validID(row.id), row.sender == scope.actor || row.sender == scope.peer else { return nil }
                last = row.seq
            }
            guard saved.cursor >= last, saved.cursor <= maximumCursor else { return nil }
            return saved
        }

        /// Persist only a contiguous poll result; never advance past a message that was only acknowledged.
        func append(_ page: Page, after cursor: Int64, in scope: Scope) throws -> History {
            guard usable(scope) else { throw Failure.badScope }
            var saved = read(scope)
            if saved.cursor >= page.cursor { return saved }
            guard saved.cursor >= cursor, page.messages.last?.seq == page.cursor else { throw Failure.badResponse }
            let oldCursor = saved.cursor
            var previous=cursor
            struct Identity: Hashable {
                let sender: String
                let id: String
                init(_ message: Message) { sender=message.sender; id=message.id }
            }
            var known: [Identity:String] = [:]
            for row in saved.messages { known[Identity(row)] = row.text }
            for message in page.messages {
                guard message.seq > previous, ContactChat.positive(message.seq), ContactChat.positive(message.sent),
                      ContactChat.validID(message.id), message.sender==scope.actor || message.sender==scope.peer else {
                    throw Failure.badResponse
                }
                previous=message.seq
                guard message.seq > oldCursor else { continue }
                let identity = Identity(message)
                if let existing = known[identity] {
                    guard existing.utf8.elementsEqual(message.text.utf8) else { throw Failure.badResponse }
                    continue
                }
                known[identity] = message.text
                saved.messages.append(message)
            }
            saved.consumedThrough = page.cursor == saved.messages.last?.seq ? nil : page.cursor
            if saved.messages.count > 10_000 { saved.messages.removeFirst(saved.messages.count - 10_000) }
            filterReceipts(&saved,in:scope)
            try write(saved,in:scope)
            return saved
        }

        private func filterReceipts(_ saved: inout History, in scope: Scope) {
            let mine=Set(saved.messages.filter { $0.sender==scope.actor }.map(\.seq))
            let theirs=Set(saved.messages.filter { $0.sender==scope.peer }.map(\.seq))
            saved.peerRead?.formIntersection(mine)
            saved.localSeen?.formIntersection(theirs)
        }

        func saveReceipts(peerRead: Set<Int64>, localSeen: Set<Int64>, in scope: Scope) throws {
            guard usable(scope) else { throw Failure.badScope }
            guard !peerRead.isEmpty || !localSeen.isEmpty else { return }
            var saved=read(scope)
            let updatedRead=(saved.peerRead ?? []).union(peerRead)
            let updatedSeen=(saved.localSeen ?? []).union(localSeen)
            guard saved.peerRead != updatedRead || saved.localSeen != updatedSeen else {return}
            saved.peerRead=updatedRead;saved.localSeen=updatedSeen
            filterReceipts(&saved,in:scope)
            if saved.cursor>0 {try write(saved,in:scope)}
        }

        func mediaQueue(_ scope:Scope) throws -> URL {
            guard usable(scope), scope.cacheOwner != nil else { throw Failure.badScope }
            return try file(scope).appendingPathExtension("media")
        }

        func prepareFolder(_ url: URL) throws {
            var folder = url.deletingLastPathComponent()
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var excluded = URLResourceValues()
            excluded.isExcludedFromBackup = true
            try folder.setResourceValues(excluded)
        }

        private func write(_ saved: History, in scope: Scope) throws {
            let url = try file(scope)
            try prepareFolder(url)
            let payload = try JSONEncoder().encode(saved)
            guard let bytes = try AES.GCM.seal(payload, using: key(scope), authenticating: context(scope)).combined else {
                throw Failure.invalidCipher
            }
            try bytes.write(to: url, options: [.atomic, .completeFileProtection])
        }

        func remove(_ scope: Scope) {
            if let queue=try? mediaQueue(scope) {
                try? FileManager.default.removeItem(at:queue)
            }
            if let url=try? file(scope) { try? FileManager.default.removeItem(at:url) }
            if scope.cacheOwner != nil, let legacy=try? file(scope,legacy:true) { try? FileManager.default.removeItem(at:legacy) }
        }

        func removeAccount(_ owner: String, knownLegacy: Set<LegacyAudience>) -> Bool {
            guard AccountLocalFiles.isAccount(owner) else { return false }
            retiredOwners.insert(owner) // a delayed callback must not recreate deleted files
            guard let root=try? root() else { return false }
            var complete=true
            do { try AccountLocalFiles.remove(["accounts",owner],below:root,lastIsDirectory:true) }
            catch { complete=false }
            for scope in knownLegacy {
                guard let name=scope.filename else { complete=false;continue }
                do { try AccountLocalFiles.remove([name],below:root,lastIsDirectory:false) }
                catch { complete=false }
            }
            return complete
        }
    }

    /// A readable text fallback on older devices, including existing Android clients.
    /// It is not a new wire type and does not claim a server-verified reference.
    enum QuoteText {
        static let prefix = "↪ "
        static func split(_ text: String) -> (quote: String?, body: String) {
            guard text.hasPrefix(prefix), let end = text.range(of: "\n\n"),
                  end.lowerBound > text.startIndex else { return (nil, text) }
            let quote = String(text[..<end.lowerBound].dropFirst(prefix.count))
            let body = String(text[end.upperBound...])
            guard !quote.isEmpty, quote.count <= 84, !quote.contains("\n"), !body.isEmpty else { return (nil, text) }
            return (quote, body)
        }

        static func excerpt(_ text: String) -> String {
            let body = split(text).body
            let value = (LocationText.summary(body) ?? body).split(whereSeparator: \.isWhitespace).joined(separator: " ")
            return value.count <= 80 ? value : String(value.prefix(79)) + "…"
        }

        // Legacy wire is exactly {"text":...}. Resolve a jump only when the local earlier
        // history contains one unambiguous match rather than inventing a server reference.
        static func target(for quote:String,before seq:Int64,in history:[Message],presentation:(String)->String) -> Int64? {
            var match:Int64?
            for row in history where row.seq<seq {
                let candidate=excerpt(presentation(row.text))
                guard candidate==quote else {continue}
                guard match==nil else {return nil}
                match=row.seq
            }
            return match
        }

        static func acceptsSwipe(horizontal:Double,vertical:Double,startsAt:Double) -> Bool {
            startsAt>=44 && horizontal>=52 && horizontal>abs(vertical)*1.8
        }

        static func compose(_ text: String, quoting quote: String?) -> String {
            guard let quote, !quote.isEmpty else { return text }
            return prefix + excerpt(quote) + "\n\n" + text
        }
    }

    /// Local inspection only: no previews are fetched from the network or attached to messages.
    struct WebLink: Equatable {
        let url: URL
        let raw: String
        let host: String
        let path: String
        static func first(in text:String) -> Self? {
            let bounded=String(text.prefix(4_096))
            // Prose punctuation remains in the unmodified original message.
            let pattern=#"(?i)(?<![\w:/])https://[^\s<>"“”]+"#
            guard let scan=try? NSRegularExpression(pattern:pattern) else {return nil}
            for candidate in scan.matches(in:bounded,range:NSRange(bounded.startIndex...,in:bounded)) {
                guard let range=Range(candidate.range,in:bounded) else {continue}
                var raw=String(bounded[range])
                while let last=raw.last,".,!?。！？、，;；".contains(last) {raw.removeLast()}
                for (end,start) in [(")","("),("]","[")] {
                    while raw.hasSuffix(end),raw.filter({String($0)==end}).count>raw.filter({String($0)==start}).count {raw.removeLast()}
                }
                guard raw.utf8.count<=2_048,!raw.contains("\\"),
                      !raw.unicodeScalars.contains(where:{[.control,.format,.lineSeparator,.paragraphSeparator].contains($0.properties.generalCategory)}),
                      let components=URLComponents(string:raw),components.scheme?.lowercased()=="https",
                      components.user==nil,components.password==nil,
                      let url=components.url,let domain=url.host(percentEncoded:true)?.lowercased(),
                      domain.range(of:#"\A(?=.{1,253}\z)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\z"#,options:.regularExpression) != nil,
                      components.port.map({(1...65_535).contains($0)}) ?? true else {continue}
                let path=components.percentEncodedPath
                let suffix=path.isEmpty ? "/" : path
                let display=suffix.count>80 ? String(suffix.prefix(79))+"…" : suffix
                let host=components.port.map{"\(domain):\($0)"} ?? domain
                return .init(url:url,raw:raw,host:host,path:display)
            }
            return nil
        }
    }


    struct LinkCard: Equatable, Codable {
        static let prefix="[partner:link:v1]\n"
        static let maxHTML=96*1024
        static let previewHosts:Set<String>=["www.apple.com","apple.com","support.apple.com","developer.apple.com","music.apple.com",
            "github.com","docs.github.com","youtube.com","www.youtube.com","en.wikipedia.org","zh.wikipedia.org","ja.wikipedia.org","ko.wikipedia.org"]
        let url:String
        let title:String
        let summary:String

        var link:WebLink? {
            guard let value=WebLink.first(in:url),value.raw==url else {return nil}
            return value
        }

        var valid:Bool {
            link.map(Self.mayPreview)==true && !title.isEmpty && title==Self.clean(title,limit:180)
                && summary==Self.clean(summary,limit:520)
        }

        static func mayPreview(_ link:WebLink) -> Bool {
            guard let host=link.url.host(percentEncoded:true)?.lowercased(),
                  link.url.port==nil || link.url.port==443 else {return false}
            return previewHosts.contains(host)
        }

        func payload() -> String? {
            guard valid,let data=try? JSONEncoder().encode(self),let raw=String(data:data,encoding:.utf8) else {return nil}
            return Self.prefix+raw
        }

        static func parse(_ text:String) -> Self? {
            guard text.hasPrefix(prefix),text.utf8.count<=3_500 else {return nil}
            let raw=Data(text.dropFirst(prefix.count).utf8)
            guard let shape=(try? JSONSerialization.jsonObject(with:raw)) as? [String:Any],
                  Set(shape.keys)==["url","title","summary"],
                  let result=try? JSONDecoder().decode(Self.self,from:raw),result.valid else {return nil}
            return result
        }

        static func fromHTML(_ data:Data, link:WebLink) -> Self? {
            guard data.count<=maxHTML,mayPreview(link) else {return nil}
            let html=String(decoding:data,as:UTF8.self)
            let head=html.range(of:"</head>",options:.caseInsensitive).map {String(html[..<$0.lowerBound])} ?? html
            let tag=try! NSRegularExpression(pattern:#"<meta\b[^>]{0,2500}>"#,options:.caseInsensitive)
            let attribute=try! NSRegularExpression(pattern:#"([a-zA-Z:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')"#)
            var title="",summary=""
            for match in tag.matches(in:head,range:NSRange(head.startIndex...,in:head)).prefix(180) {
                guard let position=Range(match.range,in:head) else {continue}
                let text=String(head[position])
                var fields:[String:String]=[:]
                for field in attribute.matches(in:text,range:NSRange(text.startIndex...,in:text)) {
                    guard let keyRange=Range(field.range(at:1),in:text),
                          let content=Range(field.range(at:2),in:text) ?? Range(field.range(at:3),in:text) else {continue}
                    fields[String(text[keyRange]).lowercased()]=String(text[content])
                }
                let key=(fields["property"] ?? fields["name"])?.lowercased()
                if key=="og:title",title.isEmpty {title=clean(unescape(fields["content"] ?? ""),limit:180)}
                if key=="og:description",summary.isEmpty {summary=clean(unescape(fields["content"] ?? ""),limit:520)}
            }
            if title.isEmpty,let titleExpr=try? NSRegularExpression(pattern:#"<title[^>]*>([^<]{1,500})</title>"#,options:.caseInsensitive),
               let first=titleExpr.firstMatch(in:head,range:NSRange(head.startIndex...,in:head)),let text=Range(first.range(at:1),in:head) {
                title=clean(unescape(String(head[text])),limit:180)
            }
            let result=Self(url:link.raw,title:title,summary:summary)
            return result.valid ? result : nil
        }

        private static func unescape(_ value:String) -> String {
            let basic=["&amp;":"&","&quot;":"\"","&#39;":"'","&apos;":"'","&lt;":"<","&gt;":">","&nbsp;":" "]
            let entity=try! NSRegularExpression(pattern:#"&(?:#x[0-9A-Fa-f]{1,6}|#[0-9]{1,7}|[A-Za-z]{2,8});"#)
            var result="", cursor=value.startIndex
            for found in entity.matches(in:value,range:NSRange(value.startIndex...,in:value)) {
                guard let range=Range(found.range,in:value) else {continue}
                result+=value[cursor..<range.lowerBound]
                let token=String(value[range])
                if let decoded=basic[token]{result+=decoded}
                else if token.hasPrefix("&#") {
                    let hex=token.hasPrefix("&#x"),n=token.dropFirst(hex ? 3 : 2).dropLast()
                    if let number=UInt32(n,radix:hex ? 16 : 10),let scalar=Unicode.Scalar(number) {result.unicodeScalars.append(scalar)}
                } else {result+=token}
                cursor=range.upperBound
            }
            result+=value[cursor...]
            return result
        }

        private static func clean(_ value:String,limit:Int) -> String {
            let scalars=value.unicodeScalars.filter { scalar in
                ![.control,.format,.surrogate].contains(scalar.properties.generalCategory)
                || CharacterSet.whitespacesAndNewlines.contains(scalar)
            }
            let wrapped=String(String.UnicodeScalarView(scalars)).split(whereSeparator:\.isWhitespace).joined(separator:" ")
            var bytes=0,result=""
            for character in wrapped {
                let piece=String(character),size=piece.utf8.count
                if bytes+size>limit {break}
                bytes+=size;result+=piece
            }
            return result.trimmingCharacters(in:.whitespacesAndNewlines)
        }
    }

    /// Typed location inside the already authenticated, encrypted text payload.
    /// No URLs or actions are accepted from message content.
    struct LocationText: Equatable {
        private static func unsafeScalar(_ scalar: Unicode.Scalar) -> Bool {
            switch scalar.properties.generalCategory {
            case .control, .format, .lineSeparator, .paragraphSeparator: return true
            default: return false
            }
        }
        static let prefix = "[partner:location:v1] "
        let latitude: Double
        let longitude: Double
        let label: String

        static func compose(latitude: Double, longitude: Double, name: String) -> String? {
            guard (-90...90).contains(latitude), (-180...180).contains(longitude) else { return nil }
            var label = ""
            for character in name {
                if String(character).unicodeScalars.contains(where: unsafeScalar)
                    || character.isNewline { continue }
                guard label.utf8.count + String(character).utf8.count <= 120 else { break }
                label.append(character)
            }
            label = label.trimmingCharacters(in: CharacterSet(charactersIn: " "))
            let marker = String(format: "%.6f,%.6f", locale: Locale(identifier: "en_US_POSIX"), latitude, longitude)
            return prefix + marker + (label.isEmpty ? "" : "\n" + label)
        }

        static func parse(_ text: String) -> Self? {
            guard text.hasPrefix(prefix), text.utf8.count <= 170 else { return nil }
            let pieces = text.dropFirst(prefix.count).split(separator: "\n", omittingEmptySubsequences: false)
            guard (1...2).contains(pieces.count),
                  pieces[0].range(of: #"\A-?[0-9]{1,3}(?:\.[0-9]{1,6})?,-?[0-9]{1,3}(?:\.[0-9]{1,6})?\z"#,
                                  options: .regularExpression) != nil else { return nil }
            let coords = pieces[0].split(separator: ",")
            guard coords.count == 2, let lat = Double(coords[0]), let lon = Double(coords[1]),
                  (-90...90).contains(lat), (-180...180).contains(lon) else { return nil }
            let label = pieces.count > 1 ? String(pieces[1]) : ""
            guard pieces.count == 1 || label.contains(where: { $0 != " " }) else { return nil }
            guard label.utf8.count <= 120,
                  !label.unicodeScalars.contains(where: unsafeScalar),
                  !label.contains(where: \.isNewline) else { return nil }
            return Self(latitude: lat, longitude: lon, label: label)
        }

        func clipboardText(fallback: String) -> String {
            let value=String(format:"%.6f, %.6f",locale:Locale(identifier:"en_US_POSIX"),latitude,longitude)
            return (label.isEmpty ? fallback : label) + "\n" + value
        }

        static func summary(_ text: String) -> String? {
            guard let location = parse(text) else { return nil }
            return location.label.isEmpty ? "位置" : location.label
        }
    }

    static func startsTimeGroup(_ current: Int64, after previous: Int64?, calendar: Calendar) -> Bool {
        guard let previous, current >= previous else { return true }
        let date = Date(timeIntervalSince1970: Double(current) / 1_000)
        let prior = Date(timeIntervalSince1970: Double(previous) / 1_000)
        return current - previous >= 5 * 60 * 1_000 || !calendar.isDate(date, inSameDayAs: prior)
    }

    static let messageByteLimit = 4_000
    static func encodedMessage(_ text: String) throws -> Data {
        let encoder=JSONEncoder()
        encoder.outputFormatting = [.withoutEscapingSlashes]
        return try encoder.encode(Text(text:text))
    }
    static func messageBytes(_ text: String) -> Int { (try? encodedMessage(text).count) ?? Int.max }
    static func usesPendingID(_ message: Message, _ pending: Pending) -> Bool {
        message.id == pending.id && message.sender == pending.sender
    }

    struct Pending: Codable, Sendable, Equatable {
        let space: String
        let sender: String
        let id: String
        let cipher: String
    }
    struct Receipt: Decodable, Sendable { let space: String; let id: String; let seq: Int64; let sent: Int64 }
    struct Message: Codable, Sendable, Identifiable, Equatable {
        let id: String
        let seq: Int64
        let sender: String
        let text: String
        let sent: Int64
    }

    /// Look up the handful of visible rows by ordered sequence instead of walking
    /// the entire history each time a bubble enters or leaves the viewport.
    static func visible(_ sequences: Set<Int64>, in messages: [Message]) -> [Message] {
        sequences.sorted(by: >).compactMap { target in
            var lo = 0, hi = messages.count
            while lo < hi {
                let mid = lo + (hi-lo)/2
                if messages[mid].seq < target { lo = mid + 1 } else { hi = mid }
            }
            guard lo < messages.count, messages[lo].seq == target else { return nil }
            return messages[lo]
        }
    }
    static func receiptWatch(in messages: [Message], actor: String, read: Set<Int64>,
                             visible sequences: Set<Int64>) -> [Int64] {
        var watch = visible(sequences, in:messages).filter { $0.sender == actor && !read.contains($0.seq) }
            .prefix(32).map(\.seq)
        guard watch.count < 32 else { return watch }
        for item in messages.reversed() where item.sender == actor && !read.contains(item.seq) && !sequences.contains(item.seq) {
            watch.append(item.seq)
            if watch.count == 32 { break }
        }
        return watch
    }
    struct Page: Sendable { let messages: [Message]; let cursor: Int64; let more: Bool }
    private struct Envelope: Decodable { let seq: Int64; let sender: String; let id: String; let cipher: String; let sent: Int64 }
    private struct WirePage: Decodable { let space: String; let rows: [Envelope]; let cursor: Int64; let more: Bool }
    private struct Text: Codable { let text: String }
    private struct SendWire: Encodable { let space: String; let id: String; let cipher: String }
    private struct PollWire: Encodable { let space: String; let after: Int64 }
    private struct ReadWire: Encodable { let space: String; let seen: [Int64]; let watch: [Int64] }
    private struct ReadReply: Decodable { let space: String; let read: [Int64] }
    private struct Problem: Decodable { let error: String }

    struct Client: Sendable {
        /// Checked transport is supplied by the app for reuse with its dedicated HTTPS endpoint.
        /// Endpoint consists only of one of the literal paths below. The caller binds bearer auth.
        typealias Request = @Sendable (_ path: String, _ postJSON: Data) async throws -> (status: Int, json: Data)
        let scope: Scope
        let request: Request

        init(scope: Scope, request: @escaping Request) { self.scope = scope; self.request = request }

        func prepare(_ text: String) throws -> Pending {
            let id = UUID().uuidString.lowercased()
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw Failure.empty }
            let clear = try ContactChat.encodedMessage(text)
            guard clear.count <= messageByteLimit else { throw Failure.tooLong }
            let cipher = try ContactChat.seal(.chat, key: scope.key, aad: scope.aad(scope.actor, id), clear: clear)
            return Pending(space: scope.space, sender: scope.actor, id: id, cipher: cipher)
        }

        /// Retry this exact value after transient errors. Persist only the sealed Pending, not text.
        func send(_ pending: Pending) async throws -> Receipt {
            guard pending.space == scope.space, pending.sender == scope.actor else { throw Failure.badScope }
            _ = try ContactChat.open(scope, sender: pending.sender, id: pending.id, cipher: pending.cipher)
            let receipt: Receipt = try await perform("/v6/contact/chat/send",
                SendWire(space: pending.space, id: pending.id, cipher: pending.cipher))
            guard receipt.space == scope.space, receipt.id == pending.id,
                  ContactChat.positive(receipt.seq), ContactChat.positive(receipt.sent) else { throw Failure.badResponse }
            return receipt
        }

        func poll(after: Int64) async throws -> Page {
            guard (0...maximumCursor).contains(after) else { throw Failure.badResponse }
            let result: WirePage = try await perform("/v6/contact/chat/poll", PollWire(space: scope.space, after: after))
            guard result.space == scope.space, result.rows.count <= 32,
                  !result.more || result.rows.count == 32 else { throw Failure.badResponse }
            var cursor = after
            var rows: [Message] = []
            for row in result.rows {
                guard row.seq > cursor, ContactChat.positive(row.seq), ContactChat.positive(row.sent) else { throw Failure.badResponse }
                let body = try ContactChat.open(scope, sender: row.sender, id: row.id, cipher: row.cipher)
                rows.append(Message(id: row.id, seq: row.seq, sender: row.sender, text: body, sent: row.sent))
                cursor = row.seq
            }
            guard result.cursor == cursor else { throw Failure.badResponse }
            return Page(messages: rows, cursor: cursor, more: result.more)
        }

        func readReceipts(seen: [Int64], watch: [Int64]) async throws -> Set<Int64> {
            func valid(_ ids:[Int64]) -> Bool {
                ids.count<=32 && Set(ids).count==ids.count && ids.allSatisfy(ContactChat.positive)
            }
            guard valid(seen),valid(watch) else { throw Failure.badResponse }
            let result:ReadReply=try await perform("/v6/contact/chat/receipts", ReadWire(space:scope.space,seen:seen,watch:watch))
            let allowed=Set(watch)
            guard result.space==scope.space,valid(result.read),result.read.allSatisfy(allowed.contains) else {throw Failure.badResponse}
            return Set(result.read)
        }

        private func perform<Input: Encodable, Output: Decodable>(_ path: String, _ input: Input) async throws -> Output {
            let (status, data) = try await request(path, JSONEncoder().encode(input))
            guard !data.isEmpty, data.count <= 192 * 1024 else { throw Failure.badResponse }
            if !(200...299).contains(status) {
                // Never surface a body from an error or proxy page in UI/logs.
                let code = (try? JSONDecoder().decode(Problem.self, from: data))?.error ?? ""
                let safe = code.range(of: #"\A[a-z0-9_]{0,48}\z"#, options: .regularExpression) == nil ? "" : code
                throw Failure.rejected(status, safe)
            }
            guard let object = try? JSONDecoder().decode(Output.self, from: data) else { throw Failure.badResponse }
            return object
        }
    }

    private static func positive(_ n: Int64) -> Bool { (1...maximumCursor).contains(n) }
    private static func validID(_ value: String) -> Bool {
        value.range(of: #"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#, options: .regularExpression) != nil
    }
    private static func encode(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
    static func seal(kind: Kind, circle: String, space: String, sender: String, id: String, tick: Int64, clear: Data) throws -> String {
        try seal(kind, key: key(kind, circle: circle, space: space), aad: aad(kind, space: space, sender: sender, id: id, tick: tick), clear: clear)
    }
    static func open(kind: Kind, circle: String, space: String, sender: String, id: String, tick: Int64, cipher: String) throws -> Data {
        try open(kind, key: key(kind, circle: circle, space: space), aad: aad(kind, space: space, sender: sender, id: id, tick: tick), cipher: cipher)
    }
    private static func key(_ kind: Kind, circle: String, space: String) throws -> SymmetricKey {
        guard validID(space), circle.range(of: #"\A[0-9a-f]{64}\z"#, options: .regularExpression) != nil else { throw Failure.badScope }
        let chars = Array(circle)
        let bytes = stride(from: 0, to: 64, by: 2).compactMap { UInt8(String(chars[$0...$0+1]), radix: 16) }
        guard bytes.count == 32 else { throw Failure.badScope }
        return HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: bytes), salt: Data(space.utf8),
                                      info: Data(kind.domain.utf8), outputByteCount: 32)
    }
    private static func aad(_ kind: Kind, space: String, sender: String, id: String, tick: Int64) throws -> Data {
        guard validID(space), validID(sender), validID(id), kind == .chat ? tick == 0 : (1...1_000_000).contains(tick)
        else { throw Failure.badScope }
        return Data([kind.domain, space, sender, id, String(tick)].joined(separator: "\n").utf8)
    }
    private static func seal(_ kind: Kind, key: SymmetricKey, aad: Data, clear: Data) throws -> String {
        guard !clear.isEmpty, clear.count <= kind.maxPlain else { throw Failure.tooLong }
        let sealed = try AES.GCM.seal(clear, using: key, authenticating: aad)
        guard let packed = sealed.combined else { throw Failure.invalidCipher }
        return encode(packed)
    }
    private static func open(_ kind: Kind, key: SymmetricKey, aad: Data, cipher: String) throws -> Data {
        guard (39...kind.maxWire).contains(cipher.utf8.count), cipher.utf8.count % 4 != 1,
              cipher.range(of: #"\A[A-Za-z0-9_-]+\z"#, options: .regularExpression) != nil else { throw Failure.invalidCipher }
        let raw = cipher.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        guard let packed = Data(base64Encoded: raw + String(repeating: "=", count: (4 - raw.count % 4) % 4)),
              (29...kind.maxPlain+28).contains(packed.count), encode(packed) == cipher,
              let opened = try? AES.GCM.open(AES.GCM.SealedBox(combined: packed), using: key, authenticating: aad)
        else { throw Failure.invalidCipher }
        return opened
    }
    static func open(_ scope: Scope, sender: String, id: String, cipher: String) throws -> String {
        let opened = try open(.chat, key: scope.key, aad: scope.aad(sender, id), cipher: cipher)
        guard let value = try? JSONSerialization.jsonObject(with: opened) as? [String: Any],
              value.count == 1, let text = value["text"] as? String,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw Failure.invalidCipher }
        return text
    }
}
