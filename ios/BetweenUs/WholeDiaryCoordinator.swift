import Foundation
import Observation
import CryptoKit
import Network

@MainActor @Observable final class WholeDiaryCoordinator {
    typealias Wire=SyncPilotWire
    typealias Pull=WholeDiaryPull
    typealias Packet=WholeDiaryProjection.Packet
    private struct SavedSession: Codable, Equatable { let username:String; let token:String }
    private struct Identity: Equatable {
        let session:SavedSession
        let scope:Pull.Scope
        let circle:String
        var consentSlot:String { "journal-consent:" + scope.account + ":" + scope.space }
        var seedSlot:String { "journal-seeded:" + scope.account + ":" + scope.space }
        func proof(_ purpose:String) throws -> String {
            try SharedCipher.diaryID(collection:purpose,stableID:scope.account + ":" + scope.space,circle:circle)
        }
    }
    private(set) var generation=UUID()
    enum Phase { case idle, unpaired, waiting, transferring, synced, attention, limited }
    private(set) var phase = Phase.idle
    private(set) var message = ""
    private(set) var refreshing = false
    private(set) var mayConfirm=false
    private(set) var receivingFromStart=false
    private(set) var receiveMessage=""
    @ObservationIgnored private var receiveIdentity:Identity?
    @ObservationIgnored private var receiveCheckpoint:Pull.Checkpoint?
    @ObservationIgnored private var checkpoint:Pull.Checkpoint?
    @ObservationIgnored private var checking=false
    @ObservationIgnored private var retry=Wire.JournalRetry()
    @ObservationIgnored private var monitorRun:UUID?
    @ObservationIgnored private var pollDelay:Task<Void,Error>?
    @ObservationIgnored private var deliveryTask:Task<Void,Never>?
    @ObservationIgnored private var deliveryID:UUID?
    @ObservationIgnored private var pendingWork = false
    private struct PhotoMemo: Sendable {
        let size: Int
        let modified: Date
        let pieces: [Packet]
    }
    @ObservationIgnored private var projectionCache: (scope: Pull.Scope, revision: UUID, packets: [String: Packet], digests: [String: String])?
    @ObservationIgnored private var photoMemo: [URL: PhotoMemo] = [:]
    @ObservationIgnored private var cleanedStaging = false
    @ObservationIgnored private var cleanedStagingOwners: Set<String> = []

    // Keep normal background checks out of the UI. Only views displaying these values observe them.
    private func report(_ newPhase: Phase, _ text: String) {
        if phase != newPhase { phase = newPhase }
        if message != text { message = text }
    }

    func requestSync() {
        guard !refreshing, !receivingFromStart, !mayConfirm else { return }
        if phase == .limited && retry.deadline > Date() { return }
        refreshing = true
        wakeForBinding()
    }

    func revisionChanged(in store: DiaryStore) {
        // Installing a verified download changes the same revision as a local edit.
        // It must not cause another upload or replace the success status with "pending".
        if store.mirrorScope != nil {
            guard store.lastCommitWasLocal else { return }
            if phase != .limited { report(.transferring, "已保存在本机，等待同步。") }
        }
        wakeForBinding()
    }

    func wakeForBinding() {
        retry.wake()
        pollDelay?.cancel()
    }


    private func session() throws -> SavedSession? {
        guard let saved=try SharedKeychain.get("session") else { return nil }
        let result=try JSONDecoder().decode(SavedSession.self,from:Data(saved.utf8))
        guard try SharedCipher.username(result.username)==result.username, try Wire.key(result.token)==result.token else { throw Pull.failure() }
        return result
    }
    private func localIdentity(_ saved:SavedSession, space:String) throws -> Identity? {
        let scope=try Pull.Scope(account:saved.username,space:space)
        guard let circle=try SharedKeychain.get("circle:" + saved.username + ":" + space) else { return nil }
        guard try SharedCipher.normalizedKey(circle)==circle else { throw Pull.failure() }
        return Identity(session:saved,scope:scope,circle:circle)
    }
    func authChanged(workspace:DiaryWorkspace) {
        cancelDelivery()
        generation=UUID(); checkpoint=nil; projectionCache=nil; photoMemo=[:]; mayConfirm=false
        finishReceive(nil)
        refreshing=false
        report(.idle, "")
        retry=Wire.JournalRetry()
        wakeForBinding()
        workspace.parkShared()
    }
    // The invite creator and accepter each explicitly agree in the binding action.
    // Save before revealing or consuming the invite; retries and app restarts are safe.
    static func rememberBindingAgreement(account: String, space: String, circle: String) throws {
        let scope = try Pull.Scope(account: account, space: space)
        let stored = "journal-consent:" + scope.account + ":" + scope.space
        let proof = try SharedCipher.diaryID(collection: "local-consent-v4",
                                            stableID: scope.account + ":" + scope.space, circle: circle)
        try SharedKeychain.put(stored, proof)
        if let epoch=try SharedKeychain.get("private-restore-version") {
            try SharedKeychain.put("journal-source:"+scope.account+":"+scope.space,epoch)
        }
    }
    func consent(account:String, space:String, token:String, workspace:DiaryWorkspace) throws {
        guard let saved=try session(), saved.username==account, saved.token==token,
              let current=try localIdentity(saved,space:space) else { throw Pull.failure() }
        try Self.rememberBindingAgreement(account: account, space: space, circle: current.circle)
        authChanged(workspace:workspace)
        report(.waiting, "已启用自动同步，正在检查绑定状态。")
    }
    func receiveFromStart(account:String, space:String, token:String) throws {
        guard !receivingFromStart else { return }
        guard let saved=try session(), saved.username==account, saved.token==token,
              let id=try localIdentity(saved,space:space),
              try SharedKeychain.get(id.consentSlot)==id.proof("local-consent-v4") else {
            throw DiaryError.invalid("请确认当前绑定和同步密钥后再试。")
        }
        receiveIdentity=id
        receiveCheckpoint=nil
        receivingFromStart=true
        receiveMessage="正在准备从头接收云端记录…"
        wakeForBinding()
    }
    private func finishReceive(_ result:String?) {
        receiveIdentity=nil
        receiveCheckpoint=nil
        receivingFromStart=false
        receiveMessage=result ?? ""
    }
    private func ensure(_ id:Identity, activation:UUID) throws {
        try Task.checkCancellation()
        guard generation==activation, try session()==id.session,
              try localIdentity(id.session,space:id.scope.space)==id,
              try SharedKeychain.get(id.consentSlot)==id.proof("local-consent-v4") else { throw CancellationError() }
    }
    func foreground(workspace:DiaryWorkspace, account:PartnerAccount) async {
        let activation=generation
        let monitor=NWPathMonitor()
        let run=UUID();monitorRun=run
        retry.resumed()
        monitor.pathUpdateHandler={ [weak self] path in
            let link: Wire.JournalRetry.Link = path.status != .satisfied ? .offline :
                path.usesInterfaceType(.wifi) ? .wifi : path.usesInterfaceType(.cellular) ? .cellular : .other
            DispatchQueue.main.async { [weak self] in
                guard let self,self.generation==activation,self.monitorRun==run else {return}
                Wire.observed(link)
                if self.retry.changed(to: link) {self.pollDelay?.cancel()}
            }
        }
        monitor.start(queue:DispatchQueue(label:"partner.diary.connection"))
        defer {
            monitor.cancel()
            if monitorRun==run {monitorRun=nil;refreshing=false;cancelDelivery()}
        }
        while !Task.isCancelled && generation==activation && monitorRun==run {
            let wake=retry.revision
            if !checking && Date()>=retry.deadline {
                checking=true
                let requested = refreshing
                defer {
                    if requested && monitorRun == run { refreshing=false }
                }
                do {
                    pendingWork = false
                    try await tick(workspace:workspace,activation:activation,account:account)
                    if generation==activation,monitorRun==run,!Task.isCancelled,retry.revision==wake {retry.succeeded()}
                }
                catch is CancellationError { }
                catch let problem as Wire.Problem {
                    if generation==activation && !Task.isCancelled {
                        let slow=problem.code=="slow_down" || problem.status==429
                        if slow || problem.status>=500 {
                            waitToRetry(attempt:wake,rateLimited:slow)
                            checking=false
                            continue
                        }
                        if ["login_required","pair_required","space_changed","consent_required"].contains(problem.code) {
                            checkpoint=nil; workspace.parkShared(); mayConfirm=false
                        }
                        if receivingFromStart && problem.status != 429 {
                            finishReceive("重新接收未完成。本机记录未被覆盖，请核对网络和绑定状态后重试。")
                        }
                        report(.attention, problem.code=="edit_conflict" ? "双方修改了同一条记录。两边的改动都保留，没有覆盖。" : problem.localizedDescription)
                    }
                }
                catch let error as URLError {
                    if generation==activation && !Task.isCancelled && error.code != .cancelled {
                        waitToRetry(attempt:wake,rateLimited:false,detail:SyncPilotWire.connectionMessage(error))
                    }
                }
                catch {
                    if generation==activation && !Task.isCancelled {
                        if receivingFromStart {
                            let detail=(error as? DiaryError)?.errorDescription
                            finishReceive(detail ?? "重新接收未完成。本机记录未被覆盖，请检查网络或重试。")
                        }
                        report(.attention, "同步未完成。原手帐和本机修改已保留，请检查网络或重试。")
                    }
                }
                checking=false
                // A new foreground task may have found this request still running.
                if monitorRun != run { pollDelay?.cancel(); return }
            }
            if Task.isCancelled || generation != activation {return}
            if retry.revision != wake {continue}
            let untilRetry = retry.deadline.timeIntervalSinceNow
            let interval: Duration
            if untilRetry > 0 {
                // Sleep directly to the retry deadline. Edits and link changes still wake us.
                interval = .seconds(min(70, untilRetry))
            } else {
                interval = pendingWork ? .milliseconds(250) : .seconds(16)
            }
            let sleeper=Task { try await Task.sleep(for: interval) }
            pollDelay=sleeper
            _ = await withTaskCancellationHandler(operation:{await sleeper.result},onCancel:{sleeper.cancel()})
            if monitorRun==run {pollDelay=nil}
        }
    }
    private func waitToRetry(attempt:Int,rateLimited:Bool,detail:String?=nil) {
        guard retry.failed(attempt:attempt,rateLimited:rateLimited) else { return }
        if rateLimited { refreshing=false }
        report(rateLimited ? .limited : .attention,
               detail ?? (rateLimited ? "同步请求过多，稍后自动重试。" : "网络暂不可用，稍后自动重试。本机改动已保留。"))
        if receivingFromStart { receiveMessage="连接暂不稳定，稍后自动继续接收。" }
    }

    private func cancelDelivery() {
        deliveryTask?.cancel()
        deliveryTask=nil
        deliveryID=nil
    }
    private func resumeDelivery(_ id:Identity, activation:UUID, account:PartnerAccount) {
        guard deliveryTask == nil, let run = monitorRun else {return}
        let ticket=UUID()
        deliveryID=ticket
        deliveryTask=Task { @MainActor [weak self] in
            guard let self else {return}
            defer { if self.deliveryID==ticket { self.deliveryTask=nil;self.deliveryID=nil } }
            await ContactChatResume.continueDelivery(owner:id.session.username,token:id.session.token,
                space:id.scope.space,circle:id.circle,composer:account.chatComposer) {
                self.monitorRun == run && self.generation == activation && self.deliveryID == ticket &&
                account.session?.token == id.session.token && account.session?.username == id.session.username &&
                (try? self.session()) == id.session &&
                (try? self.localIdentity(id.session,space:id.scope.space)) == id
            }
        }
    }
    private func privateFolder() throws -> URL {
        let manager=FileManager.default
        let root=try manager.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
        var folder=root.appendingPathComponent("BetweenUs",isDirectory:true).appendingPathComponent("JournalSync",isDirectory:true)
        try manager.createDirectory(at:folder,withIntermediateDirectories:true,attributes:[.protectionKey:FileProtectionType.complete])
        var options=URLResourceValues();options.isExcludedFromBackup=true;try folder.setResourceValues(options)
        if !cleanedStaging {
            cleanedStaging=true
            pruneAbandonedStaging(in:folder)
        }
        return folder
    }

    private func pruneAbandonedStaging(in folder: URL) {
        // Only remove stale temporary directories made by this sync implementation.
        let manager=FileManager.default
        let keys:Set<URLResourceKey>=[.isDirectoryKey,.isSymbolicLinkKey,.contentModificationDateKey]
        let cutoff=Date().addingTimeInterval(-24*60*60)
        for child in (try? manager.contentsOfDirectory(at:folder,includingPropertiesForKeys:Array(keys))) ?? [] {
            guard child.lastPathComponent.hasPrefix("PartnerBackup-"),
                  UUID(uuidString:String(child.lastPathComponent.dropFirst("PartnerBackup-".count))) != nil,
                  let values=try? child.resourceValues(forKeys:keys),values.isDirectory==true,values.isSymbolicLink != true,
                  let modified=values.contentModificationDate,modified<cutoff else {continue}
            try? manager.removeItem(at:child)
        }
    }

    private func privateStagingFolder(_ owner: String) throws -> URL {
        _=try privateFolder() // marks the shared parent backup-excluded and prunes old temporary folders
        let fm=FileManager.default
        let support=try fm.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
        let folder=try AccountLocalFiles(support:support,owner:owner).directory(.journalStaging)
        try fm.createDirectory(at:folder,withIntermediateDirectories:true,attributes:[.protectionKey:FileProtectionType.complete])
        if cleanedStagingOwners.insert(owner).inserted { pruneAbandonedStaging(in:folder) }
        return folder
    }

    private func tick(workspace:DiaryWorkspace, activation:UUID, account:PartnerAccount) async throws {
        guard let saved=try session() else {
            checkpoint=nil;workspace.parkShared();mayConfirm=false;report(.idle, "");if receivingFromStart { finishReceive("绑定或同步权限已变化，请核对后再试。") };return
        }
        let me=try await Wire.shared(.me,token:saved.token)
        try Task.checkCancellation()
        guard activation==generation, try session()==saved else { throw CancellationError() }
        if me.bound == false {
            account.observeChatBinding(username:saved.username,token:saved.token,space:nil)
        } else if me.bound == true, let space=me.space, SharedCipher.isID(space) {
            account.observeChatBinding(username:saved.username,token:saved.token,space:space)
        }
        guard me.bound==true,let space=me.space else {
            checkpoint=nil;workspace.parkShared();mayConfirm=false;report(.unpaired, "请先和另一半绑定。");if receivingFromStart { finishReceive("绑定或同步权限已变化，请核对后再试。") };return
        }
        guard let id=try localIdentity(saved,space:space) else {
            checkpoint=nil;workspace.parkShared();mayConfirm=false;report(.attention, "先恢复这台设备上的手帐同步密钥。");if receivingFromStart { finishReceive("绑定或同步权限已变化，请核对后再试。") };return
        }
        resumeDelivery(id,activation:activation,account:account)
        guard try SharedKeychain.get(id.consentSlot)==id.proof("local-consent-v4") else {
            checkpoint=nil;workspace.parkShared();mayConfirm=true;report(.waiting, "确认后才会加密共享这台设备的旧记录和照片。");if receivingFromStart { finishReceive("绑定或同步权限已变化，请核对后再试。") };return
        }
        mayConfirm=false
        var power=try await Wire.diaryStatus(token:saved.token)
        try ensure(id,activation:activation)
        guard power.space==space else { throw Wire.Problem(status:409,code:"space_changed") }
        if let requested=receiveIdentity {
            guard requested==id, power.consented==true, power.ready==true, power.live==true else {
                finishReceive("双方完成首次同步后，才能从头接收。")
                return
            }
            try await rebuildLocalMirror(id:id,workspace:workspace,activation:activation,status:power)
            return
        }
        if power.consented != true {
            power=try await Wire.diaryConsent(space:space,token:saved.token)
            try ensure(id,activation:activation)
            guard power.space==space,power.consented==true else { throw Pull.failure() }
        }
        guard power.ready==true else { report(.waiting, "你已确认，等另一半确认后才会上传。");return }
        guard let uuid=UUID(uuidString:space) else { throw Pull.failure() }
        let lease=try workspace.prepareVerified(account:saved.username,space:uuid)
        if checkpoint?.scope != id.scope { checkpoint=nil }
        let root=try privateFolder()
        let inbox=try await Pull.fetch(scope:id.scope,circle:id.circle,token:id.session.token,after:checkpoint,statusBefore:power,stagingRoot:try privateStagingFolder(id.scope.account))
        try ensure(id,activation:activation)
        checkpoint=inbox
        guard inbox.complete else { pendingWork=true;report(.transferring, "正在下载并验证共同手帐…");return }
        try await reconcile(inbox,id:id,lease:lease,workspace:workspace,root:root,activation:activation)
    }
}

extension WholeDiaryCoordinator {
    private struct Change {
        let id:String; let base:Int; let packet:Packet; let deleted:Bool
        var localDigest:String? = nil
    }
    private nonisolated static func digest(_ data:Data) -> String {
        SHA256.hash(data:data).map { String(format:"%02x",$0) }.joined()
    }
    private func fingerprint(_ packets:[String:Packet]) -> String {
        let line=packets.keys.sorted().map { id in id + "=" + Self.digest(packets[id]!.plaintext) }.joined(separator:"\n")
        return Self.digest(Data(line.utf8))
    }
    private func project(_ source:Snapshot, circle:String, imageFiles:[UUID:URL], reuse:Bool=false) async throws -> [String:Packet] {
        let current = generation
        let previous = reuse ? photoMemo : [:]
        let work=Task.detached(priority:.utility) {
            var fresh:[URL:PhotoMemo]=[:]
            let native=try WholeDiaryProjection.records(source)
            var all:[String:Packet]=[:], bytes=0
            func append(_ packet:Packet) throws {
                try Task.checkCancellation()
                let key=try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:circle)
                bytes += packet.plaintext.count
                guard bytes<=WholeDiaryProjection.maxProjectedBytes,all.count<8192,all.updateValue(packet,forKey:key)==nil else { throw Pull.failure() }
            }
            for packet in native.packets {try append(packet)}
            for id in native.photoIDs.sorted(by:{$0.uuidString<$1.uuidString}) {
                try Task.checkCancellation()
                guard let file=imageFiles[id] else {throw Pull.failure()}
                let info=try file.resourceValues(forKeys:[.fileSizeKey,.contentModificationDateKey])
                guard let size=info.fileSize,(1...BackupTransfer.androidImageLimit).contains(size) else {throw Pull.failure()}
                if let old=previous[file],old.size==size,old.modified==info.contentModificationDate {
                    for packet in old.pieces {try append(packet)}
                    fresh[file]=old
                } else {
                    let photo=try Data(contentsOf:file,options:.mappedIfSafe)
                    guard photo.count==size,DiaryStore.validImage(photo) else {throw Pull.failure()}
                    var packets:[Packet]=[]
                    try WholeDiaryProjection.scanPhoto(photo,id:id) { packet in try append(packet);packets.append(packet) }
                    if reuse,let modified=info.contentModificationDate {
                        fresh[file]=PhotoMemo(size:size,modified:modified,pieces:packets)
                    }
                }
            }
            return (all,fresh)
        }
        let (records,fresh)=try await withTaskCancellationHandler(operation:{try await work.value},onCancel:{work.cancel()})
        if reuse,current==generation,!Task.isCancelled {photoMemo=fresh}
        return records
    }
    private func imageURLs(_ snapshot:Snapshot, at store:DiaryStore) -> [UUID:URL] {
        Dictionary(uniqueKeysWithValues:snapshot.photoIDs.map { ($0,store.mediaURL($0)) })
    }
    private func rebuildLocalMirror(id:Identity,workspace:DiaryWorkspace,activation:UUID,status:Wire.DiaryReply) async throws {
        try ensure(id,activation:activation)
        guard let space=UUID(uuidString:id.scope.space) else {throw Pull.failure()}
        let lease=try workspace.prepareVerified(account:id.scope.account,space:space)
        let mirror=lease.store, revision=mirror.nativeRevision
        let original=workspace.original, originalRevision=original.nativeRevision
        let before=mirror.snapshot
        let base=try mirror.syncCheckpoint.map {try JSONDecoder().decode(WholeDiaryDelta.Checkpoint.self,from:$0)}
        let root=try privateFolder()
        let outbox=try WholeDiaryOutbox(privateRoot:root,account:id.scope.account,space:id.scope.space)
        let stop=DiaryError.invalid("这台 iPhone 还有未同步或未核对的更改，已停止重新接收。本机记录未被覆盖。")
        guard try outbox.pending().isEmpty else {throw stop}
        if base==nil {
            guard try WholeDiaryProjection.records(before).packets.isEmpty else {throw stop}
            let old=original.snapshot
            if try !WholeDiaryProjection.records(old).packets.isEmpty {
                let projected=try await project(old,circle:id.circle,imageFiles:imageURLs(old,at:original))
                let expected=try id.proof("first-seed-v4") + ":" + fingerprint(projected)
                guard try SharedKeychain.get(id.seedSlot)==expected else {throw stop}
            }
        }
        try ensure(id,activation:activation)
        // Receivers never replay pending changes or call upload/initial import endpoints.
        let full=try await Pull.fetch(scope:id.scope,circle:id.circle,token:id.session.token,after:receiveCheckpoint,statusBefore:status,stagingRoot:try privateStagingFolder(id.scope.account))
        try ensure(id,activation:activation)
        receiveCheckpoint=full
        guard full.complete else {
            pendingWork=true
            receiveMessage="正在从头下载并核对云端记录…"
            return
        }
        guard full.serverLive else {throw Pull.failure()}
        guard mirror.nativeRevision==revision, original.nativeRevision==originalRevision else {throw stop}
        let mine=try WholeDiaryProjection.records(before)
        var digests:[String:String]=[:]
        for packet in mine.packets {
            let key=try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:id.circle)
            digests[key]=Self.digest(packet.plaintext)
        }
        let versions=Dictionary(uniqueKeysWithValues:full.IDs().compactMap { key in full.revision(for:key).map { (key,$0) } })
        let photoChunks=Set(full.IDs().filter {full.hasPhotoPart($0)})
        let decision=WholeDiaryDelta.receiveGate(base:base?.records ?? [:],local:digests,remote:versions,photoChunks:photoChunks)
        guard decision != .incomplete else {throw Pull.failure()}
        guard decision == .allow else {throw stop}
        var settings=base==nil ? original.snapshot : before
        if base==nil {
            settings.profile.archivedAt=nil // The original's private archive remains untouched.
            settings.expenses=before.expenses.filter {$0.kind == .gift}
            settings.journals.removeAll {$0.unlock != nil}
            settings.journals += before.journals.filter {$0.unlock != nil}
        }
        let privateIDs=Set(settings.expenses.filter {$0.kind == .gift}.flatMap { $0.photos ?? [] })
            .union(settings.journals.filter {$0.unlock != nil}.flatMap(\.photos))
        let localPhotos=Dictionary(uniqueKeysWithValues:privateIDs.map {($0,mirror.mediaURL($0))})
        receiveMessage="正在验证并恢复本机的共享记录…"
        try await apply(full,id:id,lease:lease,workspace:workspace,activation:activation,
                        snapshot:settings,mirrorVersion:revision,originalRevision:originalRevision,localOnlyPhotos:localPhotos)
        try ensure(id,activation:activation)
        checkpoint=full
        report(.synced, "本机已同步。")
        finishReceive("已从头接收完成。可返回首页、计划或回忆查看。")
    }

    private func same(_ packet:Packet, id:String, in inbox:Pull.Checkpoint) throws -> Bool {
        if let remote=inbox.packet(id) { return remote.plaintext==packet.plaintext }
        guard let part=try inbox.photoPart(id) else {return false}
        let normalized=try WholeDiaryProjection.packet("media",stableID:part.id.uuidString.lowercased()+":"+String(part.index),value:[
            "id":part.id.uuidString.lowercased(),"index":part.index,"count":part.count,"data":part.bytes.base64EncodedString()])
        return normalized.plaintext==packet.plaintext
    }
    private func stale() -> Wire.Problem { .init(status:409,code:"edit_conflict") }
    private func body(_ change:Change) throws -> Data {
        if !change.deleted { return change.packet.plaintext }
        return try JSONSerialization.data(withJSONObject:["collection":change.packet.collection,"value":["id":change.packet.stableID],"deleted":true],options:[.sortedKeys,.withoutEscapingSlashes])
    }
    private func confirmedBase(_ store:DiaryStore,id:String,base:Int,version:Int,digest:String?) throws {
        guard let payload=store.syncCheckpoint else {throw stale()}
        let prior=try JSONDecoder().decode(WholeDiaryDelta.Checkpoint.self,from:payload)
        guard let acknowledged=WholeDiaryDelta.acknowledged(prior.records,id:id,base:base,version:version,localDigest:digest) else {throw stale()}
        if acknowledged != prior.records {
            try store.saveSyncCheckpoint(JSONEncoder().encode(WholeDiaryDelta.Checkpoint(records:acknowledged)))
        }
    }

    /// Establish the base for requests whose response was lost or whose app crashed after
    /// server commit. Never advance the pull cursor from a push receipt.
    private func recoverAcknowledgements(_ inbox:Pull.Checkpoint,identity:Identity,outbox:WholeDiaryOutbox,
                                          permitted:[String:Packet],nativeDigests:[String:String],store:DiaryStore) throws {
        for item in try outbox.evidence() {
            let queued=item.op
            let remote=inbox.revision(for:queued.id) ?? 0
            guard remote > queued.base else {continue}
            if remote==queued.base+1 {
                let plain=try SharedCipher.openDiary(space:queued.space,id:queued.id,version:remote,circle:identity.circle,wire:queued.cipher)
                let (packet,_)=try WholeDiaryProjection.incoming(plain,deleted:queued.deleted)
                guard try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:identity.circle)==queued.id else {throw stale()}
                if try !WholeDiaryProjection.privateGift(packet),
                   packet.collection != "media" || permitted[queued.id]?.collection == "media",
                   try queued.deleted ? inbox.isTombstone(queued.id) : same(packet,id:queued.id,in:inbox) {
                    let acceptedDigest=try WholeDiaryProjection.recoveredDigest(packet,deleted:queued.deleted,
                        queuedNativeDigest:queued.nativeDigest,currentNativeDigest:nativeDigests[queued.id],hash:Self.digest)
                    try confirmedBase(store,id:queued.id,base:queued.base,version:remote,digest:acceptedDigest)
                }
            }
            try outbox.finishEvidence(item)
        }
        for queued in try outbox.pending() {
            let plain=try SharedCipher.openDiary(space:queued.space,id:queued.id,version:queued.base+1,circle:identity.circle,wire:queued.cipher)
            let (packet,_)=try WholeDiaryProjection.incoming(plain,deleted:queued.deleted)
            guard try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:identity.circle)==queued.id else {throw stale()}
            if try WholeDiaryProjection.privateGift(packet)
                || (packet.collection == "media" && permitted[queued.id]?.collection != "media") {
                try outbox.quarantine(queued)
                continue
            }
            let remote=inbox.revision(for:queued.id) ?? 0
            if remote == queued.base { continue }
            if remote == queued.base + 1,
               try queued.deleted ? inbox.isTombstone(queued.id) : same(packet,id:queued.id,in:inbox) {
                let acceptedDigest=try WholeDiaryProjection.recoveredDigest(packet,deleted:queued.deleted,
                    queuedNativeDigest:queued.nativeDigest,currentNativeDigest:nativeDigests[queued.id],hash:Self.digest)
                try confirmedBase(store,id:queued.id,base:queued.base,version:remote,digest:acceptedDigest)
                guard try outbox.acknowledge(queued,id:queued.id,version:remote) else {throw stale()}
            } else {
                // The server changed independently. Do not replay the request using an obsolete base.
                try outbox.quarantine(queued)
            }
        }
    }

    private func transmit(_ changes:[Change], inbox:Pull.Checkpoint, identity:Identity, activation:UUID,
                          outbox:WholeDiaryOutbox, permitted:[String:Packet], stillNative:() -> Bool, store:DiaryStore?=nil, isSeed:Bool=false) async throws -> Bool {
        try ensure(identity,activation:activation)
        guard stillNative() else {throw stale()}
        let byID=Dictionary(uniqueKeysWithValues:changes.map {($0.id,$0)})
        var resumable:[String:WholeDiaryOutbox.Queued]=[:]
        for queued in try outbox.pending() {
            let decrypted=try SharedCipher.openDiary(space:queued.space,id:queued.id,version:queued.base+1,circle:identity.circle,wire:queued.cipher)
            let (packet,_)=try WholeDiaryProjection.incoming(decrypted,deleted:queued.deleted)
            guard try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:identity.circle)==queued.id else {throw stale()}
            if try WholeDiaryProjection.privateGift(packet)
                || (packet.collection == "media" && permitted[queued.id]?.collection != "media") {
                // Older builds may have queued a gift or an attachment only reachable through a gift.
                // Keep its sealed local file; it is never replayed by the new client.
                try outbox.quarantine(queued)
                continue
            }
            let remote=inbox.revision(for:queued.id) ?? 0
            if !isSeed {
                guard remote==queued.base else {throw stale()} // recovery already handled accepted/stale operations
                if let planned=byID[queued.id],planned.base==queued.base,planned.deleted==queued.deleted,try body(planned)==decrypted {
                    resumable[queued.id]=queued
                } else { try outbox.removeUnsent(queued,remoteVersion:remote) }
                continue
            }
            if remote==queued.base+1 {
                let seen = queued.deleted ? inbox.isTombstone(queued.id) : try same(packet,id:queued.id,in:inbox)
                let retainedProfile = isSeed && queued.base==0 && packet.collection=="profile" && inbox.packet(queued.id) != nil
                guard seen || retainedProfile,try outbox.acknowledge(queued,id:queued.id,version:remote) else {throw stale()}
                continue
            }
            guard remote==queued.base,let planned=byID[queued.id],planned.base==queued.base,planned.deleted==queued.deleted,
                  try body(planned)==decrypted else {throw stale()}
            resumable[queued.id]=queued
        }
        func weight(_ change:Change) -> Int {
            WholeDiaryProjection.order(change.packet.collection,deleting:change.deleted)
        }
        var count=0
        for change in changes.sorted(by:{ weight($0)==weight($1) ? $0.id<$1.id : weight($0)<weight($1) }).prefix(8) {
            try ensure(identity,activation:activation)
            guard stillNative() else {throw stale()}
            guard try !WholeDiaryProjection.privateGift(change.packet) else { throw Pull.failure() }
            let operation:WholeDiaryOutbox.Queued
            if let saved=resumable[change.id] { operation=saved }
            else {
                let cipher=try SharedCipher.sealDiary(space:identity.scope.space,id:change.id,version:change.base+1,circle:identity.circle,plaintext:body(change))
                operation = .init(space:identity.scope.space,id:change.id,base:change.base,cipher:cipher,deleted:change.deleted,nativeDigest:change.localDigest)
                try outbox.hold(operation)
            }
            let reply:Wire.DiaryReply
            do {
                reply=try await Wire.diaryPush(space:operation.space,id:operation.id,base:operation.base,cipher:operation.cipher,deleted:operation.deleted,token:identity.session.token)
            } catch let problem as Wire.Problem where !isSeed && problem.code == "edit_conflict" {
                // Pull again before making any assumption about the winning edit or its dependencies.
                return true
            }
            try ensure(identity,activation:activation)
            guard reply.id==operation.id,reply.version==operation.base+1,let sequence=reply.seq,sequence>inbox.cursor else {throw stale()}
            if let store { try confirmedBase(store,id:operation.id,base:operation.base,version:operation.base+1,digest:change.localDigest) }
            guard try outbox.acknowledge(operation,id:operation.id,version:operation.base+1) else {throw stale()}
            count += 1
            if !stillNative() { break }
        }
        return count>0
    }
}

extension WholeDiaryCoordinator {
    private func reconcile(_ inbox:Pull.Checkpoint,id:Identity,lease:DiaryWorkspace.Lease,workspace:DiaryWorkspace,
                           root:URL,activation:UUID) async throws {
        try ensure(id,activation:activation)
        guard inbox.complete, inbox.scope==id.scope else {throw Pull.failure()}
        let outbox=try WholeDiaryOutbox(privateRoot:root,account:id.scope.account,space:id.scope.space)
        let store=lease.store
        let mirrorVersion=store.nativeRevision
        var prior=try store.syncCheckpoint.map { try JSONDecoder().decode(WholeDiaryDelta.Checkpoint.self,from:$0) }
        var unchangedOriginal:UUID?
        var winnerNotice=""
        var conflicts=Set<String>()
        var overlay:[String:Packet]=[:]
        if prior==nil {
            guard try WholeDiaryProjection.records(store.snapshot).packets.isEmpty else {throw stale()}
            // An old, unfinished invitation never grants permission to seed a
            // newly restored private diary. Existing mirrors have their own base.
            if let epoch=try SharedKeychain.get("private-restore-version"),
               try SharedKeychain.get(id.seedSlot)==nil,
               try SharedKeychain.get("journal-source:"+id.scope.account+":"+id.scope.space) != epoch {
                mayConfirm=true
                report(.waiting,"确认后才会加密共享这台设备的旧记录和照片。")
                return
            }
            let original=workspace.original
            let originalVersion=original.nativeRevision
            let starting=original.snapshot
            let seed=try await project(starting,circle:id.circle,imageFiles:imageURLs(starting,at:original))
            try ensure(id,activation:activation)
            guard original.nativeRevision==originalVersion,store.nativeRevision==mirrorVersion else {throw stale()}
            let originalProof=try id.proof("first-seed-v4") + ":" + fingerprint(seed)
            let previously=try SharedKeychain.get(id.seedSlot)
            if let previously,previously != originalProof {
                report(.attention, "首次同步后，原手帐又有修改。两边都保留，未替换本机记录。")
                return
            }
            unchangedOriginal=originalVersion
            if previously==nil {
                var offered=seed
                let card=try SharedCipher.diaryID(collection:"profile",stableID:"main",circle:id.circle)
                if let local=offered[card],inbox.hasLiveRecord(card),try !same(local,id:card,in:inbox) {
                    offered.removeValue(forKey:card)
                    var noAvatars=starting;noAvatars.profile.firstPhoto=nil;noAvatars.profile.secondPhoto=nil
                    let remaining=try WholeDiaryProjection.records(noAvatars).photoIDs
                    let avatars=Set([starting.profile.firstPhoto,starting.profile.secondPhoto].compactMap{$0}).subtracting(remaining)
                    for photo in avatars {
                        let prefix=photo.uuidString.lowercased()+":"
                        offered=offered.filter { $0.value.collection != "media" || !$0.value.stableID.hasPrefix(prefix) }
                    }
                    winnerNotice="双方资料不同，保留先合并的共同资料；你的原资料仍在本机。"
                }
                var plan:[Change]=[]
                for (key,packet) in offered {
                    if inbox.revision(for:key) != nil {
                        guard try same(packet,id:key,in:inbox) else {throw stale()}
                    } else { plan.append(Change(id:key,base:0,packet:packet,deleted:false)) }
                }
                if try await transmit(plan,inbox:inbox,identity:id,activation:activation,outbox:outbox,permitted:offered,stillNative:{
                    original.nativeRevision==originalVersion && store.nativeRevision==mirrorVersion
                },isSeed:true) {
                    pendingWork=true
                    report(.transferring, winnerNotice.isEmpty ? "正在上传这台设备的历史记录和照片…" : winnerNotice)
                    return
                }
                try ensure(id,activation:activation)
                guard original.nativeRevision==originalVersion else {throw stale()}
                let finish=try await Wire.diaryFinishImport(space:id.scope.space,token:id.session.token)
                try ensure(id,activation:activation)
                guard finish.space==id.scope.space,finish.imported==true,original.nativeRevision==originalVersion else {throw stale()}
                try SharedKeychain.put(id.seedSlot,originalProof)
            }
            guard inbox.serverLive else {report(.waiting, "本机旧记录已合并，等另一半完成后自动在首页显示。");return}
        } else {
            guard inbox.serverLive else {return}
            let current=store.snapshot
            let local:[String:Packet], digests:[String:String]
            if let cached=projectionCache,cached.scope==id.scope,cached.revision==mirrorVersion { local=cached.packets;digests=cached.digests }
            else {
                local=try await project(current,circle:id.circle,imageFiles:imageURLs(current,at:store),reuse:true)
                digests=local.mapValues{Self.digest($0.plaintext)}
                try ensure(id,activation:activation)
                guard store.nativeRevision==mirrorVersion else {throw stale()}
                projectionCache=(id.scope,mirrorVersion,local,digests)
            }
            try recoverAcknowledgements(inbox,identity:id,outbox:outbox,permitted:local,nativeDigests:digests,store:store)
            guard let payload=store.syncCheckpoint else {throw stale()}
            let base=try JSONDecoder().decode(WholeDiaryDelta.Checkpoint.self,from:payload)
            prior=base
            var plan:[Change]=[]
            for key in Set(base.records.keys).union(local.keys).union(inbox.IDs()) {
                if let remote = inbox.packet(key), try WholeDiaryProjection.privateGift(remote) { continue }
                let was=base.records[key]
                let packet=local[key]
                let remote=inbox.revision(for:key) ?? 0
                let live=inbox.hasLiveRecord(key)
                let digest=digests[key]
                let equal:Bool
                if let was, was.version==remote, was.localDigest==digest { equal=true }
                else { equal=try packet.map { try same($0,id:key,in:inbox) }
                    ?? (!live || (try inbox.packet(key).map { try WholeDiaryProjection.isBlankProfile($0) } ?? false)) }
                let choice=WholeDiaryDelta.plan(baseVersion:was?.version ?? 0,baseLocal:was?.localDigest,remoteVersion:remote,
                                                tombstone:inbox.isTombstone(key),local:digest,sameAsRemote:equal)
                switch choice {
                case .nothing,.remote:break
                case .conflict:
                    guard remote >= was?.version ?? 0 else {throw Pull.failure()}
                    conflicts.insert(key)
                case .push:
                    guard let packet else {throw stale()}
                    let preserve=try inbox.packet(key).map { try WholeDiaryProjection.retainingCivilDates(packet,from:$0) } ?? packet
                    plan.append(Change(id:key,base:remote,packet:preserve,deleted:false,localDigest:digest))
                case .delete:
                    if inbox.hasPhotoPart(key) {continue}
                    guard let record=inbox.packet(key) else {throw stale()}
                    if record.collection=="profile" {
                        let blank=try WholeDiaryProjection.packet("profile",stableID:"main",value:["first":"","second":""])
                        plan.append(Change(id:key,base:remote,packet:blank,deleted:false))
                    } else { plan.append(Change(id:key,base:remote,packet:record,deleted:true)) }
                }
            }
            if !conflicts.isEmpty || plan.contains(where:{$0.packet.collection != "media"}) {
                let cloud=Dictionary(uniqueKeysWithValues:inbox.IDs().compactMap {key in inbox.packet(key).map{(key,$0)}})
                let pending=plan.map{WholeDiaryProjection.GraphChange(id:$0.id,packet:$0.packet,deleted:$0.deleted)}
                conflicts=try WholeDiaryProjection.frozenComponent(initial:conflicts,local:local,remote:cloud,pending:pending)
                plan.removeAll{conflicts.contains($0.id)}
                overlay=local.filter{conflicts.contains($0.key)}
            }
            if try await transmit(plan,inbox:inbox,identity:id,activation:activation,outbox:outbox,permitted:local,stillNative:{store.nativeRevision==mirrorVersion},store:store) {
                pendingWork=true
                report(.transferring, "正在同步本机修改…");return
            }
            guard store.nativeRevision==mirrorVersion else {pendingWork=true;return}
            if workspace.active === store,
               inbox.IDs().allSatisfy({conflicts.contains($0) || base.records[$0]?.version==inbox.revision(for:$0)}),
               base.records.keys.allSatisfy({inbox.revision(for:$0) != nil}) {
                report(conflicts.isEmpty ? .synced : .attention, conflicts.isEmpty ? "共同手帐已同步。" : "有记录在两边同时改过。本机与云端版本都保留，其他记录仍可同步。")
                return
            }
        }
        try ensure(id,activation:activation)
        guard inbox.serverLive,store.nativeRevision==mirrorVersion else {throw stale()}
        var deviceBook=prior==nil ? workspace.original.snapshot : store.snapshot
        if prior==nil {deviceBook.profile.archivedAt=nil}
        do {
            try await apply(inbox,id:id,lease:lease,workspace:workspace,activation:activation,
                            snapshot:deviceBook,mirrorVersion:mirrorVersion,originalRevision:unchangedOriginal,
                            localOnlyPhotos:conflicts.isEmpty ? nil : imageURLs(deviceBook,at:store),
                            retaining:conflicts,overlay:overlay,prior:prior)
        } catch is DiaryError where !conflicts.isEmpty {
            // A dependency (e.g. a conflicting deletion of a place referenced by a remote date)
            // can make the combined view invalid. Keep the existing local graph intact.
            report(.attention, "有记录在两边同时改过。本机版本已保留，关联记录暂未合并。")
            return
        }
        if !conflicts.isEmpty { report(.attention, "有记录在两边同时改过。本机与云端版本都保留，其他记录仍可同步。") }
        else { report(.synced, winnerNotice.isEmpty ? "共同手帐已同步，原手帐未被覆盖。" : winnerNotice) }
    }

    private func apply(_ inbox:Pull.Checkpoint,id:Identity,lease:DiaryWorkspace.Lease,workspace:DiaryWorkspace,
                       activation:UUID,snapshot:Snapshot,mirrorVersion:UUID,originalRevision:UUID?,
                       localOnlyPhotos:[UUID:URL]?=nil,retaining:Set<String>=[],overlay:[String:Packet]=[:],
                       prior:WholeDiaryDelta.Checkpoint?=nil) async throws {
        let candidate=try await Pull.prepare(inbox,scope:id.scope,keeping:snapshot,privateParent:try privateStagingFolder(id.scope.account),
                                             checkImage:{ DiaryStore.validImage($0) },localOnlyPhotos:localOnlyPhotos,
                                             retaining:retaining,overlay:overlay)
        try ensure(id,activation:activation)
        let references=Dictionary(uniqueKeysWithValues:candidate.snapshot.photoIDs.map { ($0,BackupTransfer.photoURL(in:candidate.folder.url,id:$0)) })
        let matched=try await project(candidate.snapshot,circle:id.circle,imageFiles:references)
        for key in retaining where matched[key]?.plaintext != overlay[key]?.plaintext {
            // An alias rewrite must not transform the conflicted local branch invisibly.
            throw Pull.failure()
        }
        try ensure(id,activation:activation)
        var applied:[String:WholeDiaryDelta.Applied]=[:]
        for key in Set(inbox.IDs()).union(retaining) {
            if retaining.contains(key) { applied[key]=prior?.records[key];continue }
            guard let v=inbox.revision(for:key) else {throw stale()}
            applied[key] = .init(version:v,localDigest:matched[key].map{Self.digest($0.plaintext)})
        }
        let durability=try JSONEncoder().encode(WholeDiaryDelta.Checkpoint(records:applied))
        try await workspace.install(candidate,lease:lease,expecting:mirrorVersion,originalRevision:originalRevision,checkpoint:durability)
        try ensure(id,activation:activation)
    }
}
