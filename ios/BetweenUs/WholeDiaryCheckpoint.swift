import Foundation

/// Authenticated in-memory inbox. No visible store or disk checkpoint is changed by a partial pull.
enum WholeDiaryPull {
    struct Scope: Equatable, Sendable {
        let account: String
        let space: String
        init(account: String, space: String) throws {
            guard try SharedCipher.username(account) == account, SharedCipher.isID(space) else { throw WholeDiaryPull.failure() }
            self.account=account; self.space=space
        }
    }
    fileprivate struct Saved: Sendable {
        let version: Int
        let deleted: Bool
        let text: WholeDiaryProjection.Packet?
        let photo: WholeDiaryProjection.PhotoChunk?
        let cost: Int
    }
    struct Checkpoint: Sendable {
        let scope: Scope
        let cursor: Int
        let serverLive: Bool
        let complete: Bool
        fileprivate let proof: String
        fileprivate let rows: [String:Saved]
        fileprivate let size: Int
        func revision(for id: String) -> Int? { rows[id]?.version }
        func hasLiveRecord(_ id: String) -> Bool { rows[id]?.deleted == false }
        func packet(_ id: String) -> WholeDiaryProjection.Packet? { rows[id]?.text }
        func photoPart(_ id: String) -> WholeDiaryProjection.PhotoChunk? { rows[id]?.photo }
        func IDs() -> [String] { rows.keys.sorted() }
        func isTombstone(_ id: String) -> Bool { rows[id]?.deleted == true }
    }
    typealias Status = (String) async throws -> SyncPilotWire.DiaryReply
    typealias Page = (String, Int, String) async throws -> SyncPilotWire.DiaryReply
    static func failure() -> DiaryError { .invalid("共同手帐同步数据不完整或已变化。本机手帐未改动。") }

    private static func accepts(_ status: SyncPilotWire.DiaryReply, scope: Scope) -> Bool {
        status.space == scope.space && status.consented == true && status.ready == true &&
            status.imported != nil && status.live != nil && (status.live != true || status.imported == true)
    }

    static func fetch(scope: Scope, circle: String, token: String, after base: Checkpoint? = nil, pageBudget: Int = 9,
                      status: Status = { try await SyncPilotWire.diaryStatus(token:$0) },
                      page: Page = { try await SyncPilotWire.diaryPull(space:$0,after:$1,token:$2) }) async throws -> Checkpoint {
        let proof=try SharedCipher.diaryID(collection:"checkpoint",stableID:scope.space,circle:circle)
        if let base, base.scope != scope || base.proof != proof { throw failure() }
        try Task.checkCancellation()
        let initial=try await status(token)
        guard accepts(initial,scope:scope) else { throw failure() }
        guard (1...20).contains(pageBudget) else {throw failure()}
        var terminal=false
        var rows=base?.rows ?? [:], cursor=base?.cursor ?? 0, size=base?.size ?? 0
        for _ in 0..<pageBudget {
            try Task.checkCancellation()
            let response=try await page(scope.space,cursor,token)
            guard response.space==scope.space, let incoming=response.rows, incoming.count<=3,
                  let returned=response.cursor, let more=response.more,
                  returned==(incoming.last?.seq ?? cursor), (cursor...999_999_999_999_999).contains(returned),
                  !more || incoming.count==3 else { throw failure() }
            var previous=cursor
            var seen=Set<String>()
            for row in incoming {
                try Task.checkCancellation()
                guard row.seq>previous, row.seq<=returned, seen.insert(row.id).inserted,
                      (1...1_000_000_000).contains(row.version), row.version<=row.seq,
                      row.deleted==0 || (row.deleted==1 && row.version>=2) else { throw failure() }
                previous=row.seq
                if let known=rows[row.id] {
                    guard row.version>known.version, !known.deleted else { throw failure() }
                }
                let deleted=(row.deleted==1)
                let plain=try SharedCipher.openDiary(space:scope.space,id:row.id,version:row.version,circle:circle,wire:row.cipher)
                let (packet,photo)=try WholeDiaryProjection.incoming(plain,deleted:deleted)
                let authenticatedID=try SharedCipher.diaryID(collection:packet.collection,stableID:packet.stableID,circle:circle)
                guard authenticatedID==row.id else { throw failure() }
                size=size-(rows[row.id]?.cost ?? 0)+plain.count
                guard size<=64*1024*1024, rows[row.id] != nil || rows.count<8192 else { throw failure() }
                rows[row.id]=Saved(version:row.version,deleted:deleted,text:(!deleted && photo==nil) ? packet : nil,
                                   photo:photo,cost:plain.count)
            }
            cursor=returned
            if !more { terminal=true; break }
        }
        try Task.checkCancellation()
        let current=try await status(token)
        guard accepts(current,scope:scope) else { throw failure() }
        try Task.checkCancellation()
        return Checkpoint(scope:scope,cursor:cursor,serverLive:terminal && initial.live==true && current.live==true,complete:terminal,proof:proof,rows:rows,size:size)
    }

    /// Call only after resolving local/remote changes. Caller rechecks lease and local revision before installing.
    static func prepare(_ checkpoint: Checkpoint, scope: Scope, keeping settings: Snapshot, privateParent: URL,
                        checkImage: @escaping @Sendable (Data)->Bool, localOnlyPhotos:[UUID:URL]? = nil) async throws -> PreparedBackup {
        guard checkpoint.scope==scope, checkpoint.complete, checkpoint.serverLive else { throw failure() }
        let worker=Task.detached(priority:.userInitiated) {
            try Task.checkCancellation()
            var safe=settings
            if localOnlyPhotos==nil { safe.journals.removeAll { $0.unlock != nil } }
            let packets=checkpoint.rows.sorted(by: { $0.key<$1.key }).compactMap { $0.value.text }
            var snapshot=try WholeDiaryProjection.snapshot(packets,keeping:safe)
            if localOnlyPhotos != nil {
                snapshot.expenses += settings.expenses.filter {$0.kind == .gift}
                try snapshot.validate()
            }
            let mustDownload=try WholeDiaryProjection.records(snapshot).photoIDs
            let chunks=Dictionary(grouping:checkpoint.rows.values.compactMap { $0.photo },by: { $0.id })
            let folder=try BackupTemporaryFolder(parent:privateParent)
            for id in snapshot.photoIDs {
                try Task.checkCancellation()
                let data:Data
                if let group=chunks[id] { data=try WholeDiaryProjection.assemble(group,for:id) }
                else if !mustDownload.contains(id), let native=localOnlyPhotos?[id],
                        let size=try native.resourceValues(forKeys:[.fileSizeKey]).fileSize,
                        (1...BackupTransfer.androidImageLimit).contains(size) {
                    data=try Data(contentsOf:native,options:.mappedIfSafe)
                }else {throw failure()}
                guard checkImage(data) else { throw failure() }
                let url=BackupTransfer.photoURL(in:folder.url,id:id)
                #if os(iOS)
                try data.write(to:url,options:[.atomic,.completeFileProtection])
                #else
                try data.write(to:url,options:.atomic)
                #endif
            }
            try Task.checkCancellation()
            return PreparedBackup(snapshot:snapshot,folder:folder)
        }
        return try await withTaskCancellationHandler(operation:{try await worker.value},onCancel:{worker.cancel()})
    }
}
