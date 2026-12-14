import SwiftUI
import CryptoKit

/// Loads contact capabilities only when a signed-in user opens the corresponding screen.
/// Never creates a pair, requests location, or starts sharing automatically.
struct ContactFeatureView: View {
    enum Mode {
        case chat, meetup
        var title: String { self == .chat ? "两人聊天" : "约会碰面" }
    }
    private struct Ready {
        let token: String
        let scope: ContactLocationWire.Scope
        let circle: String
    }
    private struct CachedScope: Codable {
        let sessionHash: String
        let scope: ContactLocationWire.Scope
    }
    let mode: Mode
    private func cacheSlot(_ username: String) -> String { "chat-scope-v1:" + username }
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
    private struct LoadKey: Equatable { let token: String?; let retry: UUID }
    private var loadKey: LoadKey { .init(token: phase == .active ? account.session?.token : nil, retry: retry) }

    var body: some View {
        Group {
            if let ready, ready.token == account.session?.token {
                content(ready)
            } else if loading {
                ProgressView("正在连接…")
            } else {
                ContentUnavailableView {
                    Label(mode.title, systemImage: mode == .chat ? "bubble.left.and.bubble.right" : "location")
                } description: {
                    Text(issue.isEmpty ? "先登录并绑定另一半。" : issue)
                } actions: {
                    if account.session == nil {
                        NavigationLink { AccountCenterView() } label: { Text("注册或登录") }
                    } else {
                        NavigationLink { PartnerBindingView() } label: { Text("查看绑定") }
                        Button("重试") { retry = UUID() }
                    }
                }
            }
        }
        .navigationTitle(mode.title)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: loadKey) {
            guard loadKey.token != nil, ready?.token != loadKey.token || mode == .chat else { return }
            await load()
        }
        .onChange(of: phase) { _, value in if value == .background && mode == .meetup { clear() } }
        .onDisappear { clear() }
    }

    @ViewBuilder private func content(_ context: Ready) -> some View {
        if mode == .chat {
            if let scope = try? ContactChat.Scope(space: context.scope.space, actor: context.scope.actor,
                                                   peer: context.scope.peer, circle: context.circle) {
                ContactChatPanel(client: .init(scope: scope, request: { path, data in
                    (200, try await SyncPilotWire.contact(path, body: data, token: context.token))
                }), selfID: context.scope.actor, invalidated: {
                    guard account.session?.token == context.token else { return }
                    if let username = account.session?.username { forgetCachedScope(username) }
                    issue = "登录或绑定已变化，请重新确认。"
                }).id([context.scope.space, context.scope.actor, context.scope.peer].joined(separator: ":"))
            }
        } else {
            MeetLocationPanel(wire: ContactLocationWire(scope: context.scope, request: { path, data in
                try await SyncPilotWire.contact(path, body: data, token: context.token)
            }), circle: context.circle)
        }
    }

    private func clear() { runID = nil; loading = false; ready = nil; issue = "" }

    private func load() async {
        guard !Task.isCancelled, phase == .active, let saved = account.session else { return }
        if mode == .chat,
           let raw = try? SharedKeychain.get(cacheSlot(saved.username)),
           let cached = try? JSONDecoder().decode(CachedScope.self, from: Data(raw.utf8)),
           cached.sessionHash == digest(saved.token),
           let circle = try? SharedKeychain.get("circle:" + saved.username + ":" + cached.scope.space),
           (try? ContactChat.Scope(space: cached.scope.space, actor: cached.scope.actor,
                                   peer: cached.scope.peer, circle: circle)) != nil {
            ready = Ready(token: saved.token, scope: cached.scope, circle: circle)
        } else { ready = nil }
        let run = UUID()
        runID = run
        loading = true
        issue = ""
        defer { if runID == run { loading = false } }
        do {
            let reply = try await SyncPilotWire.shared(.me, token: saved.token)
            guard runID == run, account.session?.token == saved.token, phase == .active else { return }
            guard reply.bound == true, let space = reply.space, SharedCipher.isID(space) else {
                forgetCachedScope(saved.username)
                issue = "绑定另一半后才能使用。"; return
            }
            guard let circle = try SharedKeychain.get("circle:" + saved.username + ":" + space) else {
                forgetCachedScope(saved.username)
                issue = "这台手机需要先恢复手帐同步密钥。"; return
            }
            if let ready, ready.scope.space != space { forgetCachedScope(saved.username) }
            let json = try JSONEncoder().encode(["space": space])
            let raw = try await SyncPilotWire.contact("/v6/contact/status",body:json,token:saved.token)
            let scope = try JSONDecoder().decode(ContactLocationWire.Scope.self, from: raw)
            guard scope.space == space else { throw ContactChat.Failure.badScope }
            _ = try ContactChat.Scope(space: scope.space, actor: scope.actor, peer: scope.peer, circle: circle)
            guard !Task.isCancelled, runID == run, account.session?.token == saved.token, phase == .active else { return }
            if mode == .chat,
               let bytes = try? JSONEncoder().encode(CachedScope(sessionHash: digest(saved.token), scope: scope)) {
                try? SharedKeychain.put(cacheSlot(saved.username), String(decoding: bytes, as: UTF8.self))
            }
            ready = Ready(token: saved.token, scope: scope, circle: circle)
        } catch {
            guard !Task.isCancelled, runID == run else { return }
            if let problem = error as? SyncPilotWire.Problem {
                if [401,403].contains(problem.status) || ["space_changed","pair_required","login_required"].contains(problem.code) {
                    forgetCachedScope(saved.username)
                }
                if problem.status == 404 { issue = "这项功能暂未开放。" }
                else if [401,403].contains(problem.status) || problem.code == "space_changed" {
                    issue = "登录或绑定已变化，请重新确认。"
                } else { issue = "暂时无法连接，稍后重试。" }
            } else { issue = "暂时无法连接，稍后重试。" }
        }
    }

    private func forgetCachedScope(_ username: String) {
        guard mode == .chat else { return }
        try? SharedKeychain.put(cacheSlot(username), nil)
        if let ready, let scope = try? ContactChat.Scope(space: ready.scope.space, actor: ready.scope.actor,
                                                         peer: ready.scope.peer, circle: ready.circle) {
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
    var body: some View {
        List {
            Section {
                NavigationLink {
                    ContactFeatureView(mode: .chat)
                } label: {
                    Label(L("两人聊天"), systemImage: "bubble.left.and.bubble.right")
                }.accessibilityIdentifier("partner.chat.open")
            }
            Section {
                NavigationLink {
                    PartnerSharedAlbum()
                } label: {
                    Label(L("共享相册"), systemImage: "photo.on.rectangle.angled")
                }.accessibilityIdentifier("partner.album.open")
            } footer: {
                Text(L("只共享你主动添加的照片。"))
            }
        }.navigationTitle(L("聊天"))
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
