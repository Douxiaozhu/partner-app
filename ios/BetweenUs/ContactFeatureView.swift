import SwiftUI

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
    let mode: Mode
    var leaveChat: (() -> Void)? = nil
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
        .toolbar {
            if let leaveChat {
                ToolbarItem(placement:.topBarLeading) {
                    Button(action:leaveChat) { Label(L("返回"),systemImage:"chevron.left") }
                        .accessibilityIdentifier("partner.chat.back")
                }
            }
        }
        .task(id: loadKey) {
            guard let token = loadKey.token, ready?.token != token else { return }
            await load()
        }
        .onChange(of: phase) { _, value in if value == .background { clear() } }
        .onDisappear { clear() }
    }

    @ViewBuilder private func content(_ context: Ready) -> some View {
        if mode == .chat {
            if let scope = try? ContactChat.Scope(space: context.scope.space, actor: context.scope.actor,
                                                   peer: context.scope.peer, circle: context.circle) {
                ContactChatPanel(client: .init(scope: scope, request: { path, data in
                    (200, try await SyncPilotWire.contact(path, body: data, token: context.token))
                }), selfID: context.scope.actor)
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
        ready = nil
        let run = UUID()
        runID = run
        loading = true
        issue = ""
        defer { if runID == run { loading = false } }
        do {
            let reply = try await SyncPilotWire.shared(.me, token: saved.token)
            guard runID == run, account.session?.token == saved.token, phase == .active else { return }
            guard reply.bound == true, let space = reply.space, SharedCipher.isID(space) else {
                issue = "绑定另一半后才能使用。"; return
            }
            guard let circle = try SharedKeychain.get("circle:" + saved.username + ":" + space) else {
                issue = "这台手机需要先恢复手帐同步密钥。"; return
            }
            let json = try JSONEncoder().encode(["space": space])
            let raw = try await SyncPilotWire.contact("/v6/contact/status",body:json,token:saved.token)
            let scope = try JSONDecoder().decode(ContactLocationWire.Scope.self, from: raw)
            guard scope.space == space else { throw ContactChat.Failure.badScope }
            _ = try ContactChat.Scope(space: scope.space, actor: scope.actor, peer: scope.peer, circle: circle)
            guard !Task.isCancelled, runID == run, account.session?.token == saved.token, phase == .active else { return }
            ready = Ready(token: saved.token, scope: scope, circle: circle)
        } catch {
            guard !Task.isCancelled, runID == run else { return }
            if let problem = error as? SyncPilotWire.Problem {
                if problem.status == 404 { issue = "这项功能暂未开放。" }
                else if [401,403].contains(problem.status) || problem.code == "space_changed" {
                    issue = "登录或绑定已变化，请重新确认。"
                } else { issue = "暂时无法连接，稍后重试。" }
            } else { issue = "暂时无法连接，稍后重试。" }
        }
    }
}
