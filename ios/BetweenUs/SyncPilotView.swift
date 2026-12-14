#if DEBUG
import SwiftUI
import CryptoKit
import UIKit

/// This test view cannot read DiaryStore or interact with EventKit.
@MainActor
struct SyncPilotView: View {
    typealias Wire = SyncPilotWire
    @State private var server = Wire.dedicated
    @State private var slot = "a"
    @State private var secret = ""
    @State private var joinCode = ""
    @State private var shownCode = ""
    @State private var caption = ""
    @State private var status = ""
    @State private var busy = false
    @State private var bound = false
    @State private var host = ""
    @State private var token: String?
    @State private var owner = ""
    @State private var pending: Wire.Draft?
    @State private var editing: Wire.Record?
    @State private var records: [Wire.Record] = []
    @State private var kind = Wire.kinds[0]
    @State private var title = Wire.titles[0]
    @State private var day = Wire.today()
    @State private var confirmDrop = false
    @State private var confirmDelete = false
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL
    private let emptyObject = Data("{}".utf8)

    var body: some View {
        Form {
            Section {
                Text("仅同步预设测试记录，不读取现有手帐、照片或系统日历。")
                if !status.isEmpty { Text(status).foregroundStyle(.secondary).textSelection(.enabled) }
                if busy { ProgressView("正在处理…") }
            }
            if token == nil { signIn }
            else if !bound { binding }
            else { shared }
            if !shownCode.isEmpty, phase == .active {
                Section(caption) {
                    Text(shownCode).font(.system(.footnote, design: .monospaced)).textSelection(.enabled)
                    Button("复制") {
                        let expires = Date().addingTimeInterval(90)
                        UIPasteboard.general.setItems([["public.utf8-plain-text": shownCode]],
                            options: [.localOnly: true, .expirationDate: expires])
                        status = "已复制，剪贴板将在 90 秒后过期。请只私下发送。"
                    }
                }
            }
            if token != nil { Button("退出登录", role: .destructive) { logout() }.disabled(busy) }
        }
        .navigationTitle("双人同步测试")
        .onChange(of: phase) { _, newValue in
            if newValue == .background { shownCode = ""; secret = ""; joinCode = "" }
        }
        .alert("放弃待发送改动？", isPresented: $confirmDrop) {
            Button("取消", role: .cancel) {}
            Button("放弃", role: .destructive) { discard() }
        } message: { Text("如果改动已到达服务器，放弃重试不会撤回已同步的记录。") }
        .alert("删除这条共享测试记录？", isPresented: $confirmDelete) {
            Button("取消", role: .cancel) {}
            Button("删除", role: .destructive) { queue(delete: true) }
        } message: { Text("双方都将看不到这条测试记录。") }
    }

    private var signIn: some View {
        Section("测试账号") {
            TextField("同步服务器 HTTPS 地址", text: $server)
                .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("检查同步连接") {
                run {
                    let h = try Wire.endpoint(server)
                    try await check(h)
                    status = "同步服务和数据库可达；尚未测试双向同步。"
                }
            }
            Button("用浏览器打开测试版") {
                do {
                    let endpoint = try Wire.endpoint(server)
                    if let url = URL(string: endpoint + "/") { openURL(url) }
                } catch {
                    status = error.localizedDescription
                }
            }
            Picker("账号", selection: $slot) {
                Text("测试账号 A").tag("a")
                Text("测试账号 B").tag("b")
            }
            SecureField("注册口令或登录密钥", text: $secret)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("注册测试账号") { auth(register: true) }
            Button("登录") { auth(register: false) }
        }.disabled(busy)
    }
    private var binding: some View {
        Section("账号 \(slot.uppercased()) · 等待绑定") {
            Button("刷新绑定状态") { run { try await refresh() } }
            if slot == "a" {
                Button("生成绑定邀请码") {
                    run {
                        let p = try await call(.invite, emptyObject)
                        shownCode = try Wire.key(p.invite ?? "")
                        caption = "绑定邀请码（1 小时有效，只发给 B）"
                    }
                }
            } else {
                SecureField("输入 A 的绑定邀请码", text: $joinCode)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("确认绑定") {
                    run {
                        _ = try await call(.join, JSONEncoder().encode(["invite": Wire.key(joinCode)]))
                        joinCode = ""
                        try await refresh()
                    }
                }
            }
        }.disabled(busy)
    }
    private var shared: some View {
        Group {
            Section(editing == nil ? "新建测试记录" : "编辑测试记录") {
                Picker("类型", selection: $kind) {
                    Text("约会").tag("date")
                    Text("计划").tag("plan")
                }
                Picker("预设标题", selection: $title) {
                    ForEach(Wire.titles, id: \.self) { Text($0).tag($0) }
                }
                TextField("日期 yyyy-MM-dd", text: $day).keyboardType(.numbersAndPunctuation)
                Button("保存并同步") { queue(delete: false) }
                    .disabled(pending != nil)
                if editing != nil {
                    Button("新建另一条测试记录") { edit(nil) }
                    Button("删除这条测试记录", role: .destructive) { confirmDelete = true }.disabled(pending != nil)
                }
            }
            if let pending {
                Section("有 1 项改动待发送") {
                    Text(pending.deleted ? "删除记录" : "\(pending.day ?? "") · \(pending.title ?? "")")
                    Button("重试待发送记录") { run { try await flush() } }
                    Button("放弃待发送改动", role: .destructive) { confirmDrop = true }
                }
            }
            Section("已共享的测试记录") {
                Button("刷新共享记录") { run { try await refresh() } }
                if records.isEmpty { Text("暂无共享测试记录。").foregroundStyle(.secondary) }
                ForEach(records) { row in
                    Button {
                        edit(row)
                    } label: {
                        VStack(alignment: .leading) {
                            Text(row.title)
                            Text("\(row.day) · \(row.kind == "date" ? "约会" : "计划") · v\(row.version)")
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }.disabled(busy)
    }

    private func run(_ block: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await block() }
            catch let e as Wire.Problem {
                if e.code == "login_required" { reset() }
                status = e.localizedDescription
            } catch {
                status = "本次操作没完成，可能是连接超时或本机存储不可用。待发送改动如已保存，可重新登录后重试。"
            }
        }
    }
    private func check(_ url: String) async throws {
        try Wire.checkHealth(await Wire.call(url, .health))
    }
    private func call(_ endpoint: Wire.Route, _ data: Data? = nil) async throws -> Wire.Reply {
        try await Wire.call(host, endpoint, body: data, token: token)
    }
    private func auth(register: Bool) {
        let proposed = server, selected = slot, value = secret
        run {
            let url = try Wire.endpoint(proposed), key = try Wire.key(value)
            try await check(url)
            let payload = try JSONEncoder().encode(["slot": selected, (register ? "code" : "key"): key])
            let reply = try await Wire.call(url, register ? .register : .login, body: payload)
            if register {
                shownCode = try Wire.key(reply.loginKey ?? "")
                secret = shownCode
                caption = "登录密钥（注册口令不可重复使用）"
                status = "注册成功，请先保存登录密钥，再点「登录」。"
            } else {
                let session = try Wire.key(reply.token ?? "")
                let account = SHA256.hash(data: Data("\(url)\n\(selected)\n\(key)".utf8))
                    .map { String(format: "%02x", $0) }.joined()
                let cached = try await Task.detached { try Self.readDraft(account) }.value
                pending = cached
                owner = account
                host = url
                token = session
                secret = ""
                shownCode = ""
                try await refresh()
            }
        }
    }
    private func refresh() async throws {
        let account = try await call(.me)
        guard let paired = account.bound else { throw Wire.Problem(status: 200, code: "unexpected_response") }
        bound = paired
        if paired {
            guard let list = try await call(.records).records else { throw Wire.Problem(status: 200, code: "unexpected_response") }
            records = list.filter { $0.deleted == 0 && Wire.titles.contains($0.title) && Wire.kinds.contains($0.kind) }
            shownCode = ""
        }
        status = paired ? "已更新测试记录。" : "已登录，等待绑定。"
    }
    private func edit(_ record: Wire.Record?) {
        editing = record
        kind = record?.kind ?? Wire.kinds[0]
        title = record?.title ?? Wire.titles[0]
        day = record?.day ?? Wire.today()
    }
    private func queue(delete: Bool) {
        guard pending == nil, bound else { return }
        let account = owner
        run {
            let draft = try Wire.Draft(previous: editing, kind: kind, title: title, day: day, delete: delete)
            try await Task.detached { try Self.writeDraft(draft, account: account) }.value
            pending = draft
            try await flush()
        }
    }
    private func flush() async throws {
        guard let draft = pending, bound else { return }
        let account = owner
        let result = try await call(.records, JSONEncoder().encode(draft))
        guard result.id == draft.id, result.version == draft.base + 1 else {
            throw Wire.Problem(status: 200, code: "unexpected_response")
        }
        try await Task.detached { try Self.deleteDraft(account) }.value
        pending = nil
        edit(nil)
        try await refresh()
    }
    private func discard() {
        let account = owner
        run {
            try await Task.detached { try Self.deleteDraft(account) }.value
            pending = nil
            edit(nil)
            try await refresh()
        }
    }
    private func logout() {
        run {
            var revoked = false
            do { _ = try await call(.logout, emptyObject); revoked = true } catch { }
            reset()
            status = revoked ? "已退出登录。" : "本机已退出，未能确认服务器会话已撤销。"
        }
    }
    private func reset() {
        token = nil; bound = false; host = ""; owner = ""; secret = ""; joinCode = ""; shownCode = ""
        records = []; pending = nil; edit(nil)
    }

    private nonisolated static func draftLocation(_ account: String) throws -> URL {
        let fm = FileManager.default
        var dir = try fm.url(for: .applicationSupportDirectory, in: .userDomainMask,
                             appropriateFor: nil, create: true).appendingPathComponent("SyntheticSyncPilot", isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        var options = URLResourceValues()
        options.isExcludedFromBackup = true
        try dir.setResourceValues(options)
        return dir.appendingPathComponent(account + ".json")
    }
    private nonisolated static func readDraft(_ account: String) throws -> Wire.Draft? {
        do { return try JSONDecoder().decode(Wire.Draft.self, from: Data(contentsOf: draftLocation(account))) }
        catch let e as CocoaError where e.code == .fileReadNoSuchFile { return nil }
    }
    private nonisolated static func writeDraft(_ draft: Wire.Draft, account: String) throws {
        try JSONEncoder().encode(draft).write(to: draftLocation(account), options: [.atomic, .completeFileProtection])
    }
    private nonisolated static func deleteDraft(_ account: String) throws {
        do { try FileManager.default.removeItem(at: draftLocation(account)) }
        catch let e as CocoaError where e.code == .fileNoSuchFile { }
    }
}

#endif
