import SwiftUI

struct AIChatView: View {
    var allowRecords = true
    var localOnly = false
    @Environment(DiaryStore.self) private var store: DiaryStore?
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var writing: Bool
    @State private var channel = AIChat.Channel.local
    @State private var setup = false
    @State private var country: AIChat.PilotCountry?
    @State private var pilot: AIChat.Pilot?
    @State private var tone = AIChat.Tone.warm
    @State private var draft = ""
    @State private var bubbles = [Bubble]()
    @State private var history = [AIChat.Pair]()
    @State private var publicQuestions = [String]()
    @State private var otherDraft = ""
    private var direct: Bool { pilot?.direct == true }
    private var asking: Bool { pilot?.automatic == true }
    @State private var choice: AIChat.Selection?
    @State private var job: Task<Void, Never>?
    @State private var pending: AIChat.TextRequest?
    @State private var showSources = false
    @State private var confirmClear = false
    @State private var issue: String?
    @State private var topicsVisible = true

    private struct Bubble: Identifiable {
        let id = UUID()
        let text: String
        let source: String?
    }
    private let tint = Color(red: 0.37, green: 0.31, blue: 0.84)
    private var modeName: String {
        guard let pilot else { return channel.title }
        if pilot.direct { return L("DeepSeek 在线聊天") }
        return pilot.automatic ? L("Gemini 私人内测") : L("Gemini 免费内测")
    }
    private var notice: String {
        switch channel {
        case .local: L("本机模式只识别常见话题，退出页面后对话清空。")
        case .guided: asking ? L("发送本次提问和最近两条问题。请勿输入私人信息。") : L("只发送通用选项，原文留在本机。")
        case .original: L("只有确认过的原文会发给 Gemini。退出本页会清空对话。")
        }
    }
    private var text: String { draft.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var blocked: String? {
        guard asking, !text.isEmpty else { return nil }
        if direct {
            if text.utf16.count > 1200 { return L("这段文字较长，请复制需要的部分，最多 1200 个字符。") }
            return AIChat.Question.allowed(text,direct:true) ? nil : L("请去掉私人信息、凭据或链接后再发送。")
        }
        if text.utf16.count > 600 { return L("请将普通问题缩短到 600 个字符以内。") }
        return AIChat.Question.allowed(text) ? nil : L("请改成不含隐私、链接或换行的普通问题。未发送。")
    }
    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                VStack(alignment:.leading,spacing:3) {
                    Label(modeName,systemImage:channel == .local ? "iphone" : "globe").fontWeight(.semibold)
                    Text(notice).foregroundStyle(.secondary)
                }.frame(maxWidth:.infinity,alignment:.leading)
                if pilot != nil {
                    Menu {
                        Picker(L("回复语气"),selection:$tone) {
                            ForEach(AIChat.Tone.allCases,id:\.self) { value in Text(value.title).tag(value) }
                        }
                    } label: {
                        HStack(spacing:4) {
                            Text(tone.title).fontWeight(.medium)
                            Image(systemName:"chevron.down")
                        }.frame(minHeight:44)
                    }.accessibilityLabel(L("回复语气")).accessibilityValue(tone.title).disabled(job != nil)
                }
            }.font(.caption).padding(.horizontal).padding(.vertical,6).background(.bar)
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(spacing: 14) {
                        if bubbles.isEmpty && job == nil { introduction }
                        ForEach(bubbles) { item in bubble(item) }
                        if job != nil {
                            HStack {
                                ProgressView()
                                Text(L("正在回复…")).font(.callout)
                                Spacer()
                                Button(L("停止回复")) { stop(restore:true) }
                            }
                        }
                        if let issue {
                            VStack(alignment:.leading,spacing:8) {
                                Text(issue).font(.callout).foregroundStyle(.secondary)
                                HStack {
                                    if !text.isEmpty && blocked == nil { Button(L("重试")) { submit(text) } }
                                    if channel != .local { Button(L("本机回复")) { setChannel(.local) } }
                                }.buttonStyle(.bordered)
                            }.frame(maxWidth:.infinity,alignment:.leading)
                        }
                        Color.clear.frame(height: 1).id("end")
                    }.padding(.horizontal,16).padding(.top,16)
                }
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: bubbles.last?.id) { _, _ in
                    withAnimation(reduceMotion ? nil : .easeOut(duration:0.2)) { reader.scrollTo("end",anchor:.bottom) }
                }
                .onChange(of: issue) { _, _ in if issue != nil { reader.scrollTo("end",anchor:.bottom) } }
                .onChange(of: writing) { _, focus in if focus && !bubbles.isEmpty { reader.scrollTo("end",anchor:.bottom) } }
            }
            if job == nil {
                if text.isEmpty {
                    suggestions
                } else if asking {
                    if let blocked {
                        Label(blocked,systemImage:"lock.shield")
                            .font(.caption).foregroundStyle(.secondary)
                            .frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,18).padding(.top,6)
                    }
                } else if channel == .guided && text.utf16.count <= 1200 {
                    let topic = AIChat.select(text,after:choice)?.topic
                    Label(topic.map { "Gemini · " + L($0.question) } ?? L("本机回复"),
                          systemImage:topic == nil ? "iphone" : "globe")
                        .font(.caption).foregroundStyle(.secondary)
                        .frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,18).padding(.top,6)
                }
            }
            composer
        }
        .background(Color(uiColor:.systemGroupedBackground))
        .navigationTitle(L("AI 聊天")).navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement:.topBarTrailing) {
                Menu {
                    Section(L("回答方式")) {
                        ForEach(AIChat.Channel.allCases.filter { $0.available },id:\.self) { mode in
                            Button { setChannel(mode) } label: {
                                Label(mode.title,systemImage:mode == channel && pilot == nil ? "checkmark" : mode == .local ? "iphone" : "globe")
                            }.disabled(!mode.available || job != nil)
                        }
                    }
                    if !localOnly, let build = AIChat.Pilot.bundled {
                        Button {
                            usePrivateChat()
                        } label: {
                            Label(L("DeepSeek 在线聊天"),systemImage:pilot?.direct == true ? "checkmark" : "globe")
                        }.disabled(job != nil || pilot?.origin == build.origin)
                    } else if !localOnly && hasPrivateBuild {
                        Button {
                            usePrivateChat()
                        } label: {
                            Label(L("Gemini 私人内测"),systemImage:pilot?.automatic == true ? "checkmark" : "lock.shield")
                        }.disabled(job != nil || account.session == nil)
                    }
                    if AIChat.Pilot.bundled == nil {
                        Button {
                            writing = false
                            country = nil
                            setup = true
                        } label: {
                            Label(L("按设备授权（美国或日本）"),systemImage:pilot?.automatic == false ? "checkmark" : "lock.shield")
                        }.disabled(job != nil)
                    }
                    if channel != .original && !direct {
                        Button(L("离线预览原文"),systemImage:"doc.text.magnifyingglass") {
                            guard !text.isEmpty else { issue = L("请先在输入框中写一条消息。"); return }
                            writing = false
                            issue = nil
                            pending = AIChat.TextRequest(language:AppCopy.current,message:text,history:[])
                        }.disabled(job != nil)
                    }
                    Button(L("清空对话"),systemImage:"trash",role:.destructive) { confirmClear = true }
                } label: { Image(systemName:"ellipsis") }.accessibilityLabel(L("选项"))
            }
        }
        .confirmationDialog(L("清空这次 AI 对话？"),isPresented:$confirmClear,titleVisibility:.visible) {
            Button(L("清空对话"),role:.destructive) { clear() }
        } message: { Text(L("只清空本页的问答和草稿。")) }
        .sheet(isPresented:$setup) { pilotSetup }
        .sheet(isPresented:$showSources) {
            if allowRecords, !asking, let store { ChatSourcePicker(snapshot:store.snapshot,insert:insert) }
        }
        .sheet(isPresented:Binding(get:{pending != nil},set:{if !$0 { pending = nil }})) {
            if let original = pending {
                NavigationStack {
                    ScrollView {
                        VStack(alignment:.leading,spacing:16) {
                            Text(channel == .original
                                ? L("以下原文和最多三轮问答将经伴侣的服务器发给 Gemini。请只发送你有权分享的内容。")
                                : L("仅供预览，未发送。这是当前输入框中的文字，先前的本机对话不会加入。"))
                                .font(.callout).foregroundStyle(.secondary)
                            Text(verbatim:original.preview).textSelection(.enabled)
                        }.frame(maxWidth:.infinity,alignment:.leading).padding()
                    }.navigationTitle(channel == .original ? L("发送前预览") : L("离线预览原文")).navigationBarTitleDisplayMode(.inline)
                        .toolbar { ToolbarItem(placement:.cancellationAction) { Button(channel == .original ? L("取消") : L("完成")) { pending = nil } } }
                        .safeAreaInset(edge:.bottom) {
                            if channel == .original && channel.available {
                                Button(L("发给 Gemini")) {
                                    guard original == pending, channel == .original, scene == .active else { return }
                                    pending = nil
                                    send(original.message,request:.original(original),selection:nil)
                                }.buttonStyle(.borderedProminent).padding()
                            }
                        }
                }.privacySensitive()
            }
        }
        .privacySensitive()
        .onChange(of:account.session, initial:true) { _, _ in
            clear()
            if !localOnly { usePrivateChat() }
        }
        .onChange(of:scene) { _, phase in
            if phase == .background { setup = false; pending = nil; showSources = false; stop(restore:true) }
        }
        .onDisappear { clear() }
    }

    private var pilotSetup: some View {
        NavigationStack {
            Form {
                Section {
                    Text(L("仅限身在美国或日本、年满 18 岁的开发人员。请按实际所在地获取授权行，请勿输入 API 密钥。"))
                }
                if account.session == nil {
                    Text(L("请登录后重试，或使用本机模拟。"))
                } else if let access = AIChat.Pilot(slug:AIChat.Pilot.qaSubdomain,token:account.session?.token) {
                    Section {
                        ForEach(AIChat.PilotCountry.allCases,id:\.self) { option in
                            Button {
                                country = option
                            } label: {
                                HStack {
                                    Text(option.title)
                                    Spacer()
                                    Image(systemName:country == option ? "checkmark.circle.fill" : "circle")
                                }
                            }
                            .accessibilityAddTraits(country == option ? .isSelected : [])
                        }
                    } header: { Text(L("实际测试地区")) }
                      footer: { Text(L("服务器会核对网络所在地区。更换地区后需要重新授权。")) }
                    if let country {
                        Section {
                            Text(verbatim:access.approvalLine(for:country)).font(.callout.monospaced())
                                .textSelection(.enabled).fixedSize(horizontal:false,vertical:true)
                            Text(verbatim:access.origin).font(.footnote.monospaced()).foregroundStyle(.secondary)
                        } header: { Text(verbatim:"PILOT_REVIEW") }
                          footer: { Text(L("管理员核实后可复制整行到 Cloudflare，授权自当天起有效七个 UTC 日。切换模式不会发送数据。")) }
                    }
                    Button(L("使用话题模式")) {
                        guard scene == .active, job == nil else { return }
                        switchAccess(access)
                        channel = .guided
                        history.removeAll()
                        choice = nil
                        issue = nil
                        topicsVisible = true
                        setup = false
                    }.disabled(country == nil)
                }
            }.navigationTitle(L("Gemini 免费内测")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement:.cancellationAction) { Button(L("取消")) { setup = false } } }
        }.privacySensitive()
    }
    private var introduction: some View {
        VStack(spacing:12) {
            Image(systemName:"sparkles").font(.system(size:32,weight:.medium)).foregroundStyle(.white)
                .frame(width:72,height:72)
                .background(LinearGradient(colors:[.indigo,.purple,.pink],startPoint:.topLeading,endPoint:.bottomTrailing),in:Circle())
                .shadow(color:tint.opacity(0.18),radius:12,y:6).padding(.bottom,6)
            Text(L("今天想聊点什么？")).font(.title2.bold())
            Text(L("试试下面的话题，也可以自己输入。")).font(.subheadline).foregroundStyle(Color.partnerDetail)
            ForEach(0..<3,id:\.self) { index in
                let question = asking ? L(AIChat.Question.starters[index]) : AIChat.starter(AIChat.starters[index])
                let icons = asking ? ["sun.max","text.quote","camera"] : ["calendar","bubble.left.and.bubble.right","heart.text.square"]
                Button { submit(question) } label: {
                    HStack(spacing:14) {
                        Image(systemName:icons[index])
                            .font(.title3).foregroundStyle(tint).frame(width:24)
                        Text(question).font(.body.weight(.medium)).foregroundStyle(.primary)
                        Spacer()
                        Image(systemName:"arrow.up.right").font(.footnote.bold()).foregroundStyle(Color.partnerDetail)
                    }.multilineTextAlignment(.leading).padding(17)
                        .modifier(PartnerSurface(radius: 20, tint: tint))
                }.buttonStyle(DiaryTileStyle()).disabled(!text.isEmpty)
            }
            if let pilot {
                VStack(spacing:4) {
                    if pilot.automatic {
                        if pilot.direct {
                            Text(L("经 Cloudflare 发给 DeepSeek。请勿发送私人内容。"))
                        } else {
                            Text(L("首次联网发送时自动绑定本机。仅限获准的美国成年开发人员。"))
                        }
                        if !pilot.direct { Text(L("Google 可能保存或人工审核问答。手帐和私聊请留在本机，不要粘贴到这里。")) }
                    } else {
                        Text(L("Google 可能保存或人工审核通用提示和回复。未识别的话题由本机回复。"))
                    }
                }.font(.footnote).foregroundStyle(Color.partnerDetail).multilineTextAlignment(.center).padding(.top,4)
            } else if !AIChat.Channel.original.available {
                Text(L("本机回复不会上传你输入的文字。"))
                    .font(.footnote).foregroundStyle(Color.partnerDetail).multilineTextAlignment(.center).padding(.top,4)
            }
        }.padding(.top,22)
    }
    private func bubble(_ item: Bubble) -> some View {
        let mine = item.source == nil
        return HStack(alignment:.top,spacing:9) {
            if mine { Spacer(minLength:34) }
            else { Image(systemName:"sparkles").foregroundStyle(tint).padding(.top,3).accessibilityHidden(true) }
            VStack(alignment:.leading,spacing:5) {
                if let source = item.source { Text(source).font(.caption.weight(.semibold)).foregroundStyle(Color.partnerDetail) }
                Text(verbatim:item.text).foregroundStyle(mine ? .white : Color.primary)
                    .textSelection(.enabled).padding(.horizontal,15).padding(.vertical,12)
                    .background(mine ? tint : Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:21))
            }
            if !mine { Spacer(minLength:24) }
        }
    }
    private var suggestions: some View {
        ScrollView(.horizontal,showsIndicators:false) {
            HStack(spacing:8) {
                if asking && !publicQuestions.isEmpty {
                    ForEach(AIChat.followups,id:\.self) { key in Button(L(key)) { submit(L(key)) } }
                    Button(L("切换话题")) { publicQuestions.removeAll() }
                } else if topicsVisible || (choice == nil && channel != .original) || bubbles.isEmpty {
                    ForEach(Array(AIChat.starters.dropFirst(bubbles.isEmpty ? 3 : 0)),id:\.self) { id in
                        Button(AIChat.starter(id)) { submit(AIChat.starter(id)) }
                    }
                } else {
                    ForEach(AIChat.followups,id:\.self) { key in Button(L(key)) { submit(L(key)) } }
                    Button(L("切换话题")) { topicsVisible = true }
                }
            }.buttonStyle(.bordered).buttonBorderShape(.capsule).font(.subheadline).padding(.horizontal,14)
        }.padding(.vertical,6)
    }
    private var composer: some View {
        HStack(alignment:.bottom,spacing:10) {
            if allowRecords && store != nil && !asking {
                Button { writing = false; showSources = true } label: {
                    Image(systemName:"plus").font(.title3).frame(width:44,height:44)
                        .background(Color(uiColor:.secondarySystemGroupedBackground),in:Circle())
                }.accessibilityLabel(L("添加手帐文字")).disabled(job != nil)
            }
            TextField(L("输入消息"),text:$draft,axis:.vertical)
                .lineLimit(1...5).focused($writing).disabled(job != nil)
                .autocorrectionDisabled().textInputAutocapitalization(.sentences)
                .padding(.horizontal,16).padding(.vertical,12)
                .background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:23))
            Button { submit(text) } label: {
                Image(systemName:"arrow.up").font(.title3.bold()).foregroundStyle(.white).frame(width:44,height:44)
                    .background(tint,in:Circle()).opacity(text.isEmpty || job != nil || blocked != nil ? 0.38 : 1)
            }.accessibilityLabel(L("发送消息")).disabled(text.isEmpty || job != nil || blocked != nil)
        }.padding(.horizontal,14).padding(.vertical,10).background(.bar)
    }
    private func insert(_ value: String) {
        guard !asking else { return }
        let combined = text.isEmpty ? value : text + "\n" + value
        guard combined.utf16.count <= 1200 else {
            issue = L("这段文字较长，请复制需要的部分，最多 1200 个字符。")
            return
        }
        draft = combined
        issue = nil
    }
    private var hasPrivateBuild: Bool {
        guard let url = Bundle.main.url(forResource:"PartnerQAInvite",withExtension:"txt"),
              let size = try? url.resourceValues(forKeys:[.fileSizeKey]).fileSize else { return false }
        return size == 64
    }
    // Switching modes must never move a local draft or imported text into public QA.
    private func switchAccess(_ next: AIChat.Pilot?) {
        if asking != (next?.automatic == true) {
            let previous = draft
            draft = otherDraft
            otherDraft = previous
        }
        pilot = next
        publicQuestions.removeAll()
    }
    private func usePrivateChat() {
        guard job == nil else { return }
        issue = nil
        var access: AIChat.Pilot?
        if !localOnly, let build = AIChat.Pilot.bundled {
            access = build
        } else if let token = account.session?.token,
           let url = Bundle.main.url(forResource:"PartnerQAInvite",withExtension:"txt"),
           let invitation = try? String(contentsOf:url,encoding:.utf8), invitation.utf8.count == 64 {
            let slot = "partner-ai-install-v1"
            do {
                let saved = try SharedKeychain.get(slot)
                let credential = try saved ?? SharedCipher.newKey()
                if saved == nil { try SharedKeychain.put(slot,credential) }
                access = AIChat.Pilot.installed(token:token,device:credential,invitation:invitation)
            } catch { issue = L("在线回复暂不可用，请稍后重试。") }
        }
        switchAccess(access)
        channel = access == nil ? .local : .guided
        choice = nil
        history.removeAll()
        topicsVisible = true
    }
    private func setChannel(_ mode: AIChat.Channel) {
        guard mode.available, job == nil, mode != channel || pilot != nil else { return }
        switchAccess(nil)
        channel = mode
        history.removeAll()
        issue = nil
        choice = nil
        topicsVisible = true
    }
    private func submit(_ question: String) {
        guard scene == .active, !question.isEmpty, job == nil, pending == nil else { return }
        guard question.utf16.count <= 1200 else {
            issue = L("这段文字较长，请复制需要的部分，最多 1200 个字符。")
            return
        }
        issue = nil
        if channel == .original {
            let request = AIChat.TextRequest(language:AppCopy.current,message:question,history:history)
            guard request.valid else { issue = AIChat.Failure(status:400).message; return }
            writing = false
            draft = question
            pending = request
            return
        }
        if asking {
            guard let item = AIChat.Question(question,context:publicQuestions,language:AppCopy.current,tone:tone,direct:direct) else {
                issue = direct ? L("请去掉私人信息、凭据或链接后再发送。") : L("请改成不含隐私、链接或换行的普通问题。未发送。")
                return
            }
            send(question,request:.question(item),selection:nil)
            return
        }
        let next = AIChat.select(question, after:choice)
        if channel == .guided, let next {
            send(question,request:.guided(next,AppCopy.current),selection:next)
        } else {
            draft = ""
            choice = next ?? choice
            topicsVisible = next == nil
            append(question, source:nil)
            append(next?.reply ?? AIChat.fallback(question),source:L("本机回复"))
        }
    }
    private func append(_ text:String, source:String?) {
        if bubbles.count >= 60 { bubbles.removeFirst(2) }
        bubbles.append(Bubble(text:text,source:source))
    }
    private func send(_ question:String,request:AIChat.Request,selection:AIChat.Selection?) {
        guard job == nil, request.channel == channel, channel.available || (pilot != nil && channel == .guided) else { return }
        let session = direct ? nil : account.session, access = pilot, requestedTone = tone
        draft = ""
        append(question,source:nil)
        job = Task { @MainActor in
            do {
                let answer = try await AIChat.remote(request,token:session?.token,pilot:access,tone:requestedTone)
                guard !Task.isCancelled, access?.direct == true || session == account.session else { return }
                job = nil
                if case let .question(item) = request {
                    publicQuestions = Array((item.context + [item.question]).suffix(2))
                } else if request.channel == .original {
                    history.append(.init(question:question,answer:answer.text))
                    history = Array(history.suffix(3))
                }
                choice = selection
                topicsVisible = false
                append(answer.text,source:answer.live ? (access?.direct == true ? "DeepSeek" : "Gemini") : L("本机模拟回复"))
            } catch {
                guard !Task.isCancelled, access?.direct == true || session == account.session else { return }
                stop(restore:true)
                if access?.direct == true, [401,403].contains((error as? AIChat.Failure)?.status ?? 0) {
                    issue = AIChat.Failure(status:403).message
                } else if pilot?.automatic == true, (error as? AIChat.Failure)?.status == 403 {
                    issue = L("请检查所在地区和设备授权。邀请可能已过期或被另一台设备使用，可切换到本机回复。")
                } else {
                    issue = (error as? AIChat.Failure)?.message ?? L("在线回复暂不可用，请稍后重试。")
                }
            }
        }
    }
    private func stop(restore:Bool) {
        guard let task = job else { return }
        task.cancel()
        job = nil
        if restore, bubbles.last?.source == nil { draft = bubbles.popLast()?.text ?? "" }
    }
    private func clear() {
        stop(restore:false)
        publicQuestions.removeAll()
        otherDraft = ""
        draft = ""
        pending = nil
        setup = false
        showSources = false
        issue = nil
        bubbles.removeAll()
        history.removeAll()
        choice = nil
        topicsVisible = true
    }
}

/// Opened only on explicit user action. Never read media, sealed letters, shared
/// album markers, playlists, location fields, cycle logs or account credentials.
private struct ChatSourcePicker: View {
    let snapshot: Snapshot
    let insert: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    private struct Item: Identifiable {
        let id: UUID
        let when: Date
        let body: String
        init(_ id:UUID,_ when:Date,_ fields:[String]) {
            self.id=id; self.when=when
            body=fields.filter { !$0.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty }.joined(separator:"\n")
        }
    }
    private var items: [Item] {
        var rows = snapshot.dates.map { Item($0.id,$0.when,[$0.title,$0.story,$0.highlight]) }
        rows += snapshot.plans.map { Item($0.id,$0.when,[$0.title,$0.details]) }
        rows += snapshot.journals.filter { $0.unlock == nil && !$0.isSharedAlbumPhoto && !$0.isSharedSong }
            .map { Item($0.id,$0.when,[$0.title,$0.body]) }
        return rows.filter { !$0.body.isEmpty }.sorted { $0.when > $1.when }
    }
    var body: some View {
        NavigationStack {
            List {
                Text(L("只将选中的文字放入输入框，编辑后再发送。")).font(.footnote).foregroundStyle(.secondary)
                let rows = items
                if rows.isEmpty { Text(L("还没有可选的约会、计划或日记。")) }
                ForEach(rows) { row in
                    Button { insert(row.body); dismiss() } label: {
                        VStack(alignment:.leading,spacing:6) {
                            Text(row.when.diaryDay).font(.caption).foregroundStyle(.secondary)
                            Text(verbatim:row.body).lineLimit(3).foregroundStyle(.primary)
                        }
                    }.buttonStyle(.plain)
                }
            }.navigationTitle(L("添加手帐文字")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement:.cancellationAction) { Button(L("取消")) { dismiss() } } }
        }.privacySensitive()
    }
}
