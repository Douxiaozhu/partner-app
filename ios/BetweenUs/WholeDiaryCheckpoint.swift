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
    fileprivate struct StoredPhotoPart: Sendable {
        let photoID: UUID
        let index: Int
        let count: Int
        let folder: BackupTemporaryFolder?
        let file: URL?
        let memory: Data?
        init(_ part: WholeDiaryProjection.PhotoChunk, folder: BackupTemporaryFolder?) throws {
            photoID=part.id;index=part.index;count=part.count; self.folder=folder
            if let folder {
                let output=folder.url.appendingPathComponent(part.id.uuidString + "-" + String(part.index))
                #if os(iOS)
                try part.bytes.write(to:output,options:[.atomic,.completeFileProtection])
                #else
                try part.bytes.write(to:output,options:.atomic)
                #endif
                file=output;memory=nil
            } else { file=nil;memory=part.bytes }
        }
        func load() throws -> WholeDiaryProjection.PhotoChunk {
            let bytes:Data
            if let file { bytes=try Data(contentsOf:file,options:.mappedIfSafe) }
            else if let memory { bytes=memory }
            else {throw WholeDiaryPull.failure()}
            guard (1...WholeDiaryProjection.chunkSize).contains(bytes.count) else {throw WholeDiaryPull.failure()}
            return .init(id:photoID,index:index,count:count,bytes:bytes)
        }
    }
    fileprivate struct Saved: Sendable {
        let version: Int
        let deleted: Bool
        let text: WholeDiaryProjection.Packet?
        let photo: StoredPhotoPart?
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
        func hasPhotoPart(_ id: String) -> Bool { rows[id]?.photo != nil }
        func photoPart(_ id: String) throws -> WholeDiaryProjection.PhotoChunk? { try rows[id]?.photo?.load() }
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
                      statusBefore: SyncPilotWire.DiaryReply? = nil, stagingRoot: URL? = nil, status: Status = { try await SyncPilotWire.diaryStatus(token:$0) },
                      page: Page = { try await SyncPilotWire.diaryPull(space:$0,after:$1,token:$2) }) async throws -> Checkpoint {
        let proof=try SharedCipher.diaryID(collection:"checkpoint",stableID:scope.space,circle:circle)
        if let base, base.scope != scope || base.proof != proof { throw failure() }
        try Task.checkCancellation()
        let initial:SyncPilotWire.DiaryReply
        if let statusBefore { initial=statusBefore } else { initial=try await status(token) }
        guard accepts(initial,scope:scope) else { throw failure() }
        guard (1...20).contains(pageBudget) else {throw failure()}
        var terminal=false
        var staging:BackupTemporaryFolder?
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
                guard size<=WholeDiaryProjection.maxProjectedBytes, rows[row.id] != nil || rows.count<8192 else { throw failure() }
                if photo != nil,staging==nil,let stagingRoot { staging=try BackupTemporaryFolder(parent:stagingRoot) }
                let stored=try photo.map { try StoredPhotoPart($0,folder:staging) }
                rows[row.id]=Saved(version:row.version,deleted:deleted,text:(!deleted && stored==nil) ? packet : nil,
                                   photo:stored,cost:plain.count)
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
                        checkImage: @escaping @Sendable (Data)->Bool, localOnlyPhotos:[UUID:URL]? = nil,
                        retaining:Set<String> = [], overlay:[String:WholeDiaryProjection.Packet] = [:]) async throws -> PreparedBackup {
        guard checkpoint.scope==scope, checkpoint.complete, checkpoint.serverLive else { throw failure() }
        let worker=Task.detached(priority:.userInitiated) {
            try Task.checkCancellation()
            var safe=settings
            if localOnlyPhotos==nil { safe.journals.removeAll { $0.unlock != nil } }
            let packets=checkpoint.rows.sorted(by: { $0.key<$1.key }).filter { !retaining.contains($0.key) }.compactMap { $0.value.text }
                + overlay.filter { retaining.contains($0.key) }.sorted { $0.key<$1.key }.map(\.value)
            var snapshot=try WholeDiaryProjection.snapshot(packets,keeping:safe)
            if localOnlyPhotos != nil {
                snapshot.expenses += settings.expenses.filter {$0.kind == .gift}
                try snapshot.validate()
            }
            let mustDownload=try WholeDiaryProjection.records(snapshot).photoIDs
            let originalReferences=retaining.isEmpty ? Set<UUID>() : settings.photoIDs
            let chunks=Dictionary(grouping:checkpoint.rows.values.compactMap { $0.photo },by: { $0.photoID })
            let folder=try BackupTemporaryFolder(parent:privateParent)
            for id in snapshot.photoIDs {
                try Task.checkCancellation()
                let data:Data
                if let group=chunks[id] { data=try WholeDiaryProjection.assemble(group.map { try $0.load() },for:id) }
                else if !mustDownload.contains(id) || originalReferences.contains(id), let native=localOnlyPhotos?[id],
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
