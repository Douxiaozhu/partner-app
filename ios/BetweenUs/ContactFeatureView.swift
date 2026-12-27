import SwiftUI
import CryptoKit
import UIKit
import Network

extension SyncPilotWire {
    /// Watch only while a foreground task owns the stream. A first satisfied path
    /// is the initial state, not a second request on every screen appearance.
    static func pathChanges() -> AsyncStream<JournalRetry.Link> {
        AsyncStream { output in
            let monitor=NWPathMonitor()
            monitor.pathUpdateHandler={ path in
                let link:JournalRetry.Link=path.status != .satisfied ? .offline :
                    path.usesInterfaceType(.wifi) ? .wifi : path.usesInterfaceType(.cellular) ? .cellular : .other
                output.yield(link)
            }
            output.onTermination={ _ in monitor.cancel() }
            monitor.start(queue:DispatchQueue(label:"partner.connection"))
        }
    }
}

struct ContactChatResume: Codable {
    let sessionHash: String
    let scope: ContactLocationWire.Scope
    static func slot(_ username: String) -> String { "chat-scope-v1:" + username }
    var legacyAudience: ContactChat.LegacyAudience {
        .init(space:scope.space,actor:scope.actor,peer:scope.peer)
    }

    static func pendingStore(_ token:String) -> ContactChat.DeliveryStore {
        let digest = SHA256.hash(data: Data(token.utf8)).map { String(format:"%02x",$0) }.joined()
        return .init(sessionHash:digest,get:SharedKeychain.get,put:SharedKeychain.put)
    }

    static func client(_ scope:ContactChat.Scope, token:String) -> ContactChat.Client {
        .init(scope:scope,request:{ path,data in
            do {return (200,try await SyncPilotWire.contact(path,body:data,token:token))}
            catch let problem as SyncPilotWire.Problem {throw ContactChat.Failure.rejected(problem.status,problem.code)}
        })
    }

    /// The diary coordinator has just checked the signed-in account's current binding.
    /// Only an already submitted, retryable message may trigger a contact request here.
    @MainActor static func continueDelivery(owner:String, token:String, space:String, circle:String,
                                           composer:ContactChat.ComposerMemory, authorized:() -> Bool) async {
        guard !Task.isCancelled, authorized(), composer.needsForegroundCheck(owner:owner, space:space),
              let raw = try? SharedKeychain.get(slot(owner)),
              let previous = try? JSONDecoder().decode(Self.self,from:Data(raw.utf8)),
              previous.scope.space == space else {return}
        let store = pendingStore(token)
        guard previous.sessionHash == store.sessionHash,
              let audience = try? ContactChat.Scope(space:space,actor:previous.scope.actor,peer:previous.scope.peer,
                                                    circle:circle,cacheOwner:owner),
              let lease = composer.resume(owner:owner,scope:audience,store:store),
              let item = composer.pendingForForeground(in:lease) else {return}
        do {
            let status = try await SyncPilotWire.contact("/v6/contact/status",
                body:JSONEncoder().encode(["space":space]),token:token)
            guard !Task.isCancelled, authorized(), composer.isCurrent(lease) else {return}
            guard try JSONDecoder().decode(ContactLocationWire.Scope.self,from:status) == previous.scope else {
                composer.stopAutomaticDelivery()
                return
            }
            try await composer.catchUpAndDeliver(item,in:lease,client:client(audience,token:token),
                                                  disk:.shared,authorized:authorized)
        } catch {
            guard !Task.isCancelled, authorized(), composer.isCurrent(lease) else {return}
            let status:Int?
            if case let .rejected(code,_)? = error as? ContactChat.Failure {status=code}
            else {status=(error as? SyncPilotWire.Problem)?.status}
            if status == 429 { composer.limited(in:lease) }
            else if !ContactChat.transient(error), !(500...599).contains(status ?? 0) {
                composer.stopAutomaticDelivery()
            }
        }
    }
}

/// Loads contact capabilities only when a signed-in user opens the corresponding screen.
/// Never creates a pair, requests location, or starts sharing automatically.
struct ContactFeatureView: View {
    enum Mode {
        case chat, meetup
        var title:String {L(self == .chat ? "两人聊天" : "约会碰面")}
    }
    private struct Ready {
        let token: String
        let scope: ContactLocationWire.Scope
        let circle: String
        let composerLease: ContactChat.ComposerMemory.Lease?
    }
    let mode: Mode
    private func digest(_ token: String) -> String {
        SHA256.hash(data: Data(token.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.scenePhase) private var phase
    @State private var ready: Ready?
    @State private var issue = ""
    @State private var loading = false
    @State private var retry = UUID()
    @State private var runID: UUID?
    @State private var verified: UUID?
    @State private var reconnectAfter: Int?
    private struct LoadKey: Equatable { let token: String?; let retry: UUID }
    private var loadKey: LoadKey { .init(token: phase == .active ? account.session?.token : nil, retry: retry) }

    var body: some View {
        Group {
            if let ready, ready.token == account.session?.token,
               ready.composerLease.map(account.chatComposer.isCurrent) != false {
                content(ready)
            } else if loading {
                ProgressView(L("正在连接…"))
            } else {
                ContentUnavailableView {
                    Label(mode.title, systemImage: mode == .chat ? "bubble.left.and.bubble.right" : "location")
                } description: {
                    Text(L(issue.isEmpty ? "先登录并绑定另一半。" : issue))
                } actions: {
                    if account.session == nil {
                        NavigationLink { AccountCenterView() } label: { Text(L("注册或登录")) }
                    } else {
                        NavigationLink { PartnerBindingView() } label: { Text(L("查看绑定")) }
                        Button(L("重试")) { retry = UUID() }
                    }
                }
            }
        }
        .navigationTitle(mode.title)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: loadKey) {
            guard loadKey.token != nil, ready?.token != loadKey.token || mode == .chat else { return }
            await load()
            var attempts=0
            while mode == .chat,let seconds=reconnectAfter,!Task.isCancelled {
                do {try await Task.sleep(for:.seconds(min(70,seconds << attempts)))} catch {return}
                guard !Task.isCancelled,phase == .active,account.session?.token == loadKey.token else {return}
                attempts=min(3,attempts+1)
                await load()
            }
        }
        .task(id: loadKey.token) {
            guard mode == .chat,let token=loadKey.token else {return}
            var signal=SyncPilotWire.JournalRetry()
            for await link in SyncPilotWire.pathChanges() {
                guard !Task.isCancelled,phase == .active,account.session?.token==token else {return}
                SyncPilotWire.observed(link)
                if signal.changed(to:link),reconnectAfter != 70 {reconnect()}
            }
        }
        .onChange(of: phase) { _, value in
            if value != .active {verified=nil}
            if value == .background && mode == .meetup { clear() }
        }
        .onDisappear {
            if mode == .meetup {clear()}
            else {runID=nil;loading=false} // A chat-owned camera/gallery cover is not a scope revocation.
        }
    }

    @ViewBuilder private func content(_ context: Ready) -> some View {
        if mode == .chat {
            if let owner=account.session?.username, let lease=context.composerLease,
               let scope = try? ContactChat.Scope(space: context.scope.space, actor: context.scope.actor,
                                                  peer: context.scope.peer, circle: context.circle, cacheOwner: owner) {
                ContactChatPanel(client:ContactChatResume.client(scope,token:context.token),
                    selfID:context.scope.actor,draftMemory:account.chatComposer,
                    composerLease: lease, media:(try? ChatMediaCodec.Audience(circle:context.circle,pair:scope.space,
                        actor:scope.actor,peer:scope.peer)).map { ChatMediaTransport.live(audience:$0,token:context.token) },
                    generation:verified,authorizeMedia:{
                        account.session?.token==context.token && ready?.composerLease==lease &&
                            account.chatComposer.isCurrent(lease)
                    }, authorized:{
                        verified != nil && account.session?.token==context.token &&
                            ready?.composerLease==lease && account.chatComposer.isCurrent(lease)
                    }, reconnect:{
                        if verified != nil,ready?.composerLease==lease,account.session?.token==context.token {reconnect()}
                    }, invalidated: { status, code in
                    guard let saved=account.session, saved.token==context.token,
                          account.chatComposer.isCurrent(lease) else {return}
                    invalidate(saved,status:status,code:code,space:context.scope.space)
                }).id(lease.identity)
            }
        } else {
            MeetLocationPanel(wire: ContactLocationWire(scope: context.scope, request: { path, data in
                try await SyncPilotWire.contact(path, body: data, token: context.token)
            }), circle: context.circle)
        }
    }

    // Release view/network state when navigating, not the account-scoped composer.
    private func clear() { runID = nil; loading = false; ready = nil; issue = "" }

    private func reconnect() {
        verified=nil
        retry=UUID()
    }

    private func chatReady(_ saved: PartnerAccount.Session, scope: ContactLocationWire.Scope, circle: String) -> Ready? {
        let pending = ContactChatResume.pendingStore(saved.token)
        guard let checked = try? ContactChat.Scope(space: scope.space, actor: scope.actor, peer: scope.peer, circle: circle),
              let lease = account.chatComposer.resume(owner:saved.username,scope:checked,store:pending) else { return nil }
        return Ready(token: saved.token, scope: scope, circle: circle, composerLease: lease)
    }

    private func load() async {
        guard !Task.isCancelled, phase == .active, let saved = account.session else { return }
        reconnectAfter=nil
        verified=nil
        if mode == .chat,
           let raw = try? SharedKeychain.get(ContactChatResume.slot(saved.username)),
           let cached = try? JSONDecoder().decode(ContactChatResume.self, from: Data(raw.utf8)),
           cached.sessionHash == digest(saved.token),
           let circle = try? SharedKeychain.get("circle:" + saved.username + ":" + cached.scope.space),
           let cachedReady = chatReady(saved, scope: cached.scope, circle: circle) {
            ready = cachedReady
        } else if ready?.token != saved.token { ready = nil }
        let run = UUID()
        runID = run
        loading = true
        issue = ""
        defer { if runID == run { loading = false } }
        do {
            let reply = try await SyncPilotWire.shared(.me, token: saved.token)
            guard !Task.isCancelled, runID == run, account.session?.token == saved.token, phase == .active else { return }
            if reply.bound == false {
                account.observeChatBinding(username:saved.username,token:saved.token,space:nil)
                forgetCachedScope(saved.username, discardHistory:true)
                issue = "绑定另一半后才能使用。"; return
            }
            guard reply.bound == true, let space = reply.space, SharedCipher.isID(space) else { throw ContactChat.Failure.badResponse }
            account.observeChatBinding(username:saved.username,token:saved.token,space:space)
            guard let circle = try SharedKeychain.get("circle:" + saved.username + ":" + space) else {
                forgetCachedScope(saved.username)
                issue = "这台手机需要先恢复手帐同步密钥。"; return
            }
            if let ready, ready.scope.space != space { forgetCachedScope(saved.username, discardHistory:true) }
            let json = try JSONEncoder().encode(["space": space])
            let raw = try await SyncPilotWire.contact("/v6/contact/status",body:json,token:saved.token)
            let scope = try JSONDecoder().decode(ContactLocationWire.Scope.self, from: raw)
            guard scope.space == space else { throw ContactChat.Failure.badScope }
            _ = try ContactChat.Scope(space: scope.space, actor: scope.actor, peer: scope.peer, circle: circle)
            guard !Task.isCancelled, runID == run, account.session?.token == saved.token, phase == .active else { return }
            if mode == .chat {
                guard try SharedKeychain.get("circle:" + saved.username + ":" + space)==circle,
                      let refreshed = chatReady(saved, scope: scope, circle: circle) else { return }
                if let bytes = try? JSONEncoder().encode(ContactChatResume(sessionHash: digest(saved.token), scope: scope)) {
                    try? SharedKeychain.put(ContactChatResume.slot(saved.username), String(decoding: bytes, as: UTF8.self))
                }
                ready = refreshed
                verified=run
            } else {
                ready = Ready(token: saved.token, scope: scope, circle: circle, composerLease: nil)
            }
        } catch {
            guard !Task.isCancelled, runID == run,account.session==saved,phase == .active else { return }
            if ContactChat.transient(error) {reconnectAfter=5}
            if let problem = error as? SyncPilotWire.Problem {
                if problem.status==429 {reconnectAfter=70}
                if (500...599).contains(problem.status) {reconnectAfter=10}
                if [401,404].contains(problem.status) || ["space_changed","pair_required","login_required","consent_required"].contains(problem.code) {
                    invalidate(saved,status:problem.status,code:problem.code)
                } else { issue = "暂时无法连接，稍后重试。" }
            } else { issue = SyncPilotWire.connectionMessage(error) ?? "暂时无法连接，稍后重试。" }
        }
    }

    private func invalidate(_ saved: PartnerAccount.Session, status: Int, code: String, space: String? = nil) {
        guard account.session==saved else {return}
        if mode == .chat {account.chatComposer.stopAutomaticDelivery()}
        let bindingLost = ["space_changed","pair_required"].contains(code)
        if bindingLost {
            account.observeChatBinding(username:saved.username,token:saved.token,space:nil,replacing:space ?? ready?.scope.space)
        }
        forgetCachedScope(saved.username,discardHistory:bindingLost)
        runID=nil;loading=false;verified=nil;reconnectAfter=nil
        if status==401 && code=="login_required",
           let raw=try? SharedKeychain.get("session"),
           (try? JSONDecoder().decode(PartnerAccount.Session.self,from:Data(raw.utf8)))==saved {
            try? SharedKeychain.put("session",nil)
            try? account.readStoredSession()
        }
        issue=status==404 ? "这项功能暂未开放。" : "登录或绑定已变化，请重新确认。"
    }

    private func forgetCachedScope(_ username: String, discardHistory: Bool=false) {
        if mode != .chat {ready=nil;return}
        try? SharedKeychain.put(ContactChatResume.slot(username), nil)
        if discardHistory, let ready, let scope = try? ContactChat.Scope(space: ready.scope.space, actor: ready.scope.actor,
                                                         peer: ready.scope.peer, circle: ready.circle, cacheOwner: username) {
            Task { await ContactChat.HistoryDisk.shared.remove(scope) }
        }
        ready = nil
    }
}


// One photo per record avoids making simultaneous additions by two partners overwrite an album.
// Keep the existing journal/media wire format so older clients can still receive these photos.
extension Journal {
    static let sharedAlbumMarker = "[partner:shared-album-photo:v1]"
    var isSharedAlbumPhoto: Bool {
        unlock == nil && title == "共享相册" && body == Self.sharedAlbumMarker && photos.count == 1
    }
}

struct PartnerChatHub: View {
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                PartnerPair(stack: typeSize >= .xxLarge, minimumWidth: 145) {
                    NavigationLink {
                        ContactFeatureView(mode: .chat)
                            .toolbarVisibility(.hidden,for:.tabBar)
                    } label: {
                        chatCard(L("两人聊天"), detail: L("查看历史消息，继续和对方聊天。"),
                                 symbol: "bubble.left.and.bubble.right.fill", tint: .accentColor)
                    }.accessibilityIdentifier("partner.chat.open")
                    NavigationLink {
                        Group {
                            if AIChat.Pilot.bundled != nil { GeminiChat(allowRecords:true) }
                            else { AIChatView() }
                        }.toolbarVisibility(.hidden,for:.tabBar)
                    } label: {
                        chatCard(L("AI 聊天"), detail: L("AI 对话不会共享给伴侣。"),
                                 symbol: "sparkles", tint: .blue)
                    }.accessibilityIdentifier("partner.ai.chat")
                }
                VStack(alignment: .leading, spacing: 12) {
                    Text(L("快捷入口")).font(.title3.weight(.bold)).accessibilityAddTraits(.isHeader)
                        .padding(.horizontal, 4)
                    VStack(spacing: 0) {
                        NavigationLink { CycleTrackingView() } label: {
                            chatHubRow(L("经期共享"), detail: L("记录和预测经期，按需与伴侣共享。"),
                                       symbol: "drop.fill", tint: .pink)
                        }.accessibilityIdentifier("partner.shared.cycle")
                        rule
                        NavigationLink { PartnerSharedAlbum() } label: {
                            chatHubRow(L("共享相册"), detail: L("只共享你主动添加的照片。"),
                                       symbol: "photo.on.rectangle.angled", tint: .indigo)
                        }.accessibilityIdentifier("partner.album.open")
                        rule
                        NavigationLink { PartnerSharedMusic() } label: {
                            chatHubRow(L("共享歌单"), detail: L("把想分享的歌放在一起。"),
                                       symbol: "music.note.list", tint: .red)
                        }.accessibilityIdentifier("partner.music.open")
                        rule
                        NavigationLink { ContactFeatureView(mode: .meetup) } label: {
                            chatHubRow(L("约会碰面"), detail: L("与另一半限时共享位置"),
                                       symbol: "location.fill", tint: .teal)
                        }.accessibilityIdentifier("partner.shared.meetup")
                        rule
                        NavigationLink { PartnerAIView() } label: {
                            chatHubRow(L("AI 灵感"), detail: L("安排约会、寻找美食，或写一句纪念日祝福"),
                                       symbol: "lightbulb.fill", tint: .orange)
                        }.accessibilityIdentifier("partner.shared.ideas")
                    }
                    .modifier(PartnerSurface())
                }
            }
            .buttonStyle(DiaryTileStyle())
            .frame(maxWidth: 680)
            .padding(.horizontal, 18).padding(.top, 8).padding(.bottom, 24)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle(L("共享"))
    }

    private var rule: some View {
        Divider().padding(.leading, 69)
    }

    private func chatCard(_ title: String, detail: String, symbol: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Image(systemName: symbol).font(.system(size: 21, weight: .semibold))
                    .foregroundStyle(.white).frame(width: 46, height: 46)
                    .background(tint.gradient, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                    .accessibilityHidden(true)
                Spacer(minLength: 6)
                PartnerChevron()
            }.padding(.bottom, 8)
            Text(title).font(.title3.bold()).foregroundStyle(.primary)
            Text(detail).font(.subheadline).foregroundStyle(Color.partnerDetail)
        }
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(17)
        .modifier(PartnerSurface(radius: 24, tint: tint))
        .accessibilityElement(children: .combine)
    }

    private func chatHubRow(_ title: String, detail: String, symbol: String, tint: Color) -> some View {
        HStack(spacing: 13) {
            PartnerBadge(symbol: symbol, color: tint, side: 40)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline).foregroundStyle(.primary)
                Text(detail).font(.subheadline).foregroundStyle(Color.partnerDetail)
            }
            .multilineTextAlignment(.leading)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            PartnerChevron()
        }
        .padding(.horizontal, 16).padding(.vertical, 14)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

private struct PartnerSharedAlbum: View {
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(DiaryStore.self) private var store
    @EnvironmentObject private var account: PartnerAccount
    @State private var editing = false
    @State private var selection: PhotoSelection?
    @State private var pendingRemoval: UUID?
    private var canUse: Bool {
        guard let scope = store.mirrorScope else { return false }
        return workspace.active === store && scope.account == account.session?.username
    }
    private var photos: [Journal] {
        guard canUse else { return [] }
        return store.snapshot.journals.filter(\.isSharedAlbumPhoto).sorted {
            $0.when == $1.when ? $0.id.uuidString < $1.id.uuidString : $0.when > $1.when
        }
    }

    var body: some View {
        Group {
            if !canUse {
                ContentUnavailableView(L("共享相册暂不可用"), systemImage: "person.2",
                    description: Text(L("请先绑定另一半，等待手帐完成首次同步。")))
            } else if photos.isEmpty {
                ContentUnavailableView(L("还没有共享照片"), systemImage: "photo.on.rectangle.angled",
                    description: Text(L("点右上角添加，只会分享你选中的照片。")))
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 12)], spacing: 12) {
                        ForEach(photos) { item in
                            if let id = item.photos.first {
                                Button { selection = PhotoSelection(id: id, ids: photos.compactMap { $0.photos.first }) } label: {
                                    DiaryPhoto(id: id, side: 96)
                                }.buttonStyle(.plain)
                                    .contextMenu {
                                        Button(L("从共享相册删除"), systemImage: "trash", role: .destructive) {
                                            pendingRemoval = item.id
                                        }
                                    }
                            }
                        }
                    }.padding()
                }
            }
        }.navigationTitle(L("共享相册"))
            .toolbar {
                if canUse {
                    ToolbarItem(placement: .primaryAction) {
                        Button(L("添加照片"), systemImage: "plus") { editing = true }.labelStyle(.iconOnly)
                    }
                }
            }
            .sheet(isPresented: $editing) { AlbumAddPhotos(target: store) }
            .fullScreenCover(item: $selection) { PhotoFullscreen(selection: $0) }
            .onChange(of: canUse) { _, allowed in
                if !allowed { editing = false; selection = nil; pendingRemoval = nil }
            }
            .confirmationDialog(L("双方都会移除这张共享照片。"),
                isPresented: Binding(get: { pendingRemoval != nil }, set: { if !$0 { pendingRemoval = nil } }),
                titleVisibility: .visible) {
                Button(L("删除"), role: .destructive) {
                    guard canUse, let id = pendingRemoval else { return }
                    do { try store.edit { $0.journals.removeAll { $0.id == id && $0.isSharedAlbumPhoto } } }
                    catch { store.report(error) }
                    pendingRemoval = nil
                }
            }
    }
}

private struct AlbumAddPhotos: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var account: PartnerAccount
    let target: DiaryStore
    @State private var draft = PhotoDraft()
    @State private var issue: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    PhotoEditor(value: $draft, limit: 12, allowsCamera: false)
                } footer: {
                    Text(L("保存后，选中的照片会同步给已绑定的另一半。"))
                }
                if let issue { Text(issue).foregroundStyle(.red) }
            }.navigationTitle(L("添加照片"))
                .toolbar { EditorActions(save: save, cancel: { dismiss() },
                                          disabled: draft.importing || draft.ids.isEmpty) }
        }
    }

    private func save() {
        guard workspace.active === target, let scope = target.mirrorScope,
              scope.account == account.session?.username,
              !draft.importing, !draft.ids.isEmpty else { return }
        do {
            let records = draft.ids.map {
                Journal(title: "共享相册", body: Journal.sharedAlbumMarker, photos: [$0])
            }
            try target.edit(media: draft.data) { $0.journals.append(contentsOf: records) }
            dismiss()
        } catch { issue = error.localizedDescription }
    }
}

extension Journal {
    var isSharedSong: Bool {
        title == MusicLink.journalTitle && unlock == nil && photos.isEmpty && body.hasPrefix(MusicLink.journalMarker)
    }
    var sharedSong: MusicLink.Song? {
        guard isSharedSong else { return nil }
        return try? JSONDecoder().decode(MusicLink.Song.self, from: Data(body.dropFirst(MusicLink.journalMarker.count).utf8))
    }
}

private struct PartnerSharedMusic: View {
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(DiaryStore.self) private var store
    @EnvironmentObject private var account: PartnerAccount
    @State private var edit = false
    @State private var copied: UUID?
    @State private var pendingRemoval: UUID?
    private var allowed: Bool {
        guard let scope = store.mirrorScope else { return false }
        return workspace.active === store && scope.account == account.session?.username
    }
    private struct Row: Identifiable {
        let record: Journal
        let song: MusicLink.Song
        var id: UUID { record.id }
    }
    private var music: [Row] {
        guard allowed else { return [] }
        return store.snapshot.journals.sorted { $0.when > $1.when }.compactMap { record in
            record.sharedSong.map { Row(record: record, song: $0) }
        }
    }
    var body: some View {
        Group {
            if !allowed {
                ContentUnavailableView(L("共享歌单暂不可用"), systemImage: "person.2",
                    description: Text(L("请先绑定另一半，等待手帐完成首次同步。")))
            } else if music.isEmpty {
                ContentUnavailableView(L("还没有歌曲"), systemImage: "music.note.list",
                    description: Text(L("点右上角粘贴一首歌的分享链接。")))
            } else {
                List {
                    ForEach(music) { entry in
                        let record = entry.record
                        let song = entry.song
                        VStack(alignment: .leading, spacing: 6) {
                            Text(song.title).font(.headline)
                            Text([song.artist, song.version].filter { !$0.isEmpty }.joined(separator: " · "))
                                .font(.subheadline).foregroundStyle(.secondary)
                            Button(copied == record.id ? L("已复制") : L("复制搜索词"), systemImage: "doc.on.doc") {
                                UIPasteboard.general.string = song.search
                                copied = record.id
                            }.buttonStyle(.borderless)
                        }.padding(.vertical, 4)
                            .swipeActions(allowsFullSwipe: false) {
                                Button(L("删除"), systemImage: "trash", role: .destructive) { pendingRemoval = record.id }
                            }
                    }
                }
            }
        }.navigationTitle(L("共享歌单"))
            .toolbar {
                if allowed {
                    ToolbarItem(placement: .primaryAction) {
                        Button(L("添加歌曲"), systemImage: "plus") { edit = true }.labelStyle(.iconOnly)
                    }
                }
            }
            .sheet(isPresented: $edit) { PartnerMusicEditor(target: store) }
            .onChange(of: allowed) { _, value in if !value { edit = false; pendingRemoval = nil } }
            .confirmationDialog(L("双方都会移除这首歌。"),
                isPresented: Binding(get: { pendingRemoval != nil }, set: { if !$0 { pendingRemoval = nil } }),
                titleVisibility: .visible) {
                Button(L("删除"), role: .destructive) {
                    guard allowed, let id = pendingRemoval else { return }
                    do { try store.edit { $0.journals.removeAll { $0.id == id && $0.isSharedSong } } }
                    catch { store.report(error) }
                    pendingRemoval = nil
                }
            }
    }
}

private struct PartnerMusicEditor: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var account: PartnerAccount
    let target: DiaryStore
    @State private var raw = ""
    @State private var song = MusicLink.Song()
    @State private var loading = false
    @State private var note = ""
    @State private var saveIssue: String?
    @State private var autoFill = MusicLink.Song()
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L("粘贴歌曲链接"), text: $raw, axis: .vertical)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    if loading { ProgressView(L("正在识别歌曲…")) }
                    else if !note.isEmpty { Text(L(note)).font(.footnote).foregroundStyle(.secondary) }
                }
                Section {
                    TextField(L("歌名"), text: $song.title)
                    TextField(L("歌手"), text: $song.artist)
                    TextField(L("版本（选填）"), text: $song.version)
                } footer: {
                    Text(L("复制歌名、歌手和版本，在你自己的音乐 App 里搜索。"))
                }
                if let saveIssue { Text(L(saveIssue)).foregroundStyle(.red) }
            }.navigationTitle(L("添加歌曲"))
                .toolbar { EditorActions(save: add, cancel: { dismiss() },
                    disabled: loading || MusicLink.clean(song.title).isEmpty || MusicLink.clean(song.artist).isEmpty) }
                .task(id: raw) { await identify(raw) }
        }
    }

    private func identify(_ input: String) async {
        if song.title == autoFill.title { song.title = "" }
        if song.artist == autoFill.artist { song.artist = "" }
        if song.version == autoFill.version { song.version = "" }
        song.source = ""; autoFill = .init(); note = ""; loading = false
        guard !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        guard let track = MusicLink.track(input) else { note = "识别不了这个链接，可手动填写。"; return }
        song.source = track.url.absoluteString
        loading = true
        defer { if raw == input { loading = false } }
        do {
            try await Task.sleep(for: .milliseconds(450))
            let found = try await MusicLink.resolve(track)
            guard !Task.isCancelled, raw == input else { return }
            if song.title.isEmpty { song.title = found.title }
            if song.artist.isEmpty { song.artist = found.artist }
            if song.version.isEmpty { song.version = found.version }
            autoFill = found
            note = found.version.isEmpty ? "已识别歌名和歌手，未发现明确的版本标签。" : "已识别，请核对后添加。"
        } catch {
            if !Task.isCancelled, raw == input { note = "这个平台没有返回完整曲目信息，可手动填写。" }
        }
    }

    private func add() {
        guard workspace.active === target, let scope = target.mirrorScope, scope.account == account.session?.username,
              !loading else { return }
        let clean = MusicLink.Song(title: MusicLink.clean(song.title), artist: MusicLink.clean(song.artist),
                                  version: MusicLink.clean(song.version), source: MusicLink.track(raw)?.url.absoluteString ?? "")
        guard !clean.title.isEmpty, !clean.artist.isEmpty else { return }
        if let track = MusicLink.track(clean.source),
           target.snapshot.journals.compactMap(\.sharedSong).compactMap({ MusicLink.track($0.source) })
               .contains(where: { $0.provider == track.provider && $0.id == track.id }) {
            saveIssue = "这首歌已经在歌单里。"; return
        }
        do {
            let data = try JSONEncoder().encode(clean)
            let record = Journal(title: MusicLink.journalTitle,
                                 body: MusicLink.journalMarker + String(decoding: data, as: UTF8.self))
            try target.edit { $0.journals.append(record) }
            dismiss()
        } catch { saveIssue = error.localizedDescription }
    }
}
