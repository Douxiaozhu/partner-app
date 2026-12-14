import SwiftUI
import Security
import UIKit

enum SharedKeychain {
    static let service="Partner-Shared-Sync-v3"
    static func get(_ name:String)throws->String? {
        var q:[String:Any]=[kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:service,kSecAttrAccount as String:name]
        q[kSecReturnData as String]=true;q[kSecMatchLimit as String]=kSecMatchLimitOne
        var raw:CFTypeRef?
        let status=SecItemCopyMatching(q as CFDictionary,&raw)
        if status==errSecItemNotFound{return nil}
        guard status==errSecSuccess,let data=raw as? Data,let value=String(data:data,encoding:.utf8)else{throw SharedCipher.Failure(reason:"无法读取本机保存的密钥。")}
        return value
    }
    static func put(_ name:String,_ value:String?)throws {
        let query:[String:Any]=[kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:service,kSecAttrAccount as String:name]
        if let value {
            let data=Data(value.utf8)
            var status=SecItemUpdate(query as CFDictionary,[kSecValueData as String:data] as CFDictionary)
            if status==errSecItemNotFound {
                var item=query;item[kSecValueData as String]=data;item[kSecAttrAccessible as String]=kSecAttrAccessibleWhenUnlockedThisDeviceOnly
                status=SecItemAdd(item as CFDictionary,nil)
            }
            guard status==errSecSuccess else{throw SharedCipher.Failure(reason:"无法安全保存到本机。")}
        }else{
            let status=SecItemDelete(query as CFDictionary)
            guard status==errSecSuccess||status==errSecItemNotFound else{throw SharedCipher.Failure(reason:"无法从本机删除登录态。")}
        }
    }
    static func forget(_ user:String) throws {
        let query:[String:Any]=[kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:service,
            kSecMatchLimit as String:kSecMatchLimitAll,kSecReturnAttributes as String:true]
        var raw:CFTypeRef?
        let status=SecItemCopyMatching(query as CFDictionary,&raw)
        if status==errSecItemNotFound{return}
        guard status==errSecSuccess,let records=raw as? [[String:Any]] else{throw SharedCipher.Failure(reason:"无法确认本机密钥已清除。")}
        for row in records {
            if let k=row[kSecAttrAccount as String],let n=k as? String,
               n=="session" || n=="chat-scope-v1:"+user || n=="account:"+user || n.hasPrefix("circle:"+user+":") || n.hasPrefix("edit:"+user+":") || n.hasPrefix("journal-consent:"+user+":") || n.hasPrefix("journal-seeded:"+user+":") {
                try put(n,nil)
            }
        }
    }

}

@MainActor
struct PartnerBindingView: View {
    typealias Wire=SyncPilotWire
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var journal: WholeDiaryCoordinator
    @EnvironmentObject private var onlineAccount: PartnerAccount
    @State private var consentOpen=false
    @State private var receiveOpen=false
    @State private var bindingAction: Bool?
    @State private var bindingDialog = false
    private struct Note: Codable { var title:String;var day:String;var notes:String;var kind:String }
    private struct Row: Identifiable { let id:String;let version:Int;let note:Note }
    private struct Mutation:Codable {
        let space:String;let id:String;let base:Int;let cipher:String?;let deleted:Bool
        enum CodingKeys:String,CodingKey{case space,id,base,cipher,deleted}
        func encode(to e:Encoder)throws{
            var c=e.container(keyedBy:CodingKeys.self)
            try c.encode(space,forKey:.space);try c.encode(id,forKey:.id);try c.encode(base,forKey:.base)
            if let cipher{try c.encode(cipher,forKey:.cipher)}else{try c.encodeNil(forKey:.cipher)}
            try c.encode(deleted,forKey:.deleted)
        }
    }
    @State private var incoming=""
    @State private var restoreCircle=""
    @State private var status=""
    @State private var account=""
    @State private var token:String?
    @State private var space:String?
    @State private var circle:String?
    @State private var showBackup=""
    @State private var backupTitle=""
    @State private var outgoingInvite=""
    @State private var inviteExpires:Date?
    @State private var bound=false
    @State private var busy=false
    @State private var pending=false
    @State private var selected:Row?
    @State private var rows:[Row]=[]
    @State private var title=""
    @State private var day=Wire.today()
    @State private var notes=""
    @State private var kind="plan"
    @State private var confirmation:String?
    @State private var confirmOpen=false
    @State private var reportOpen=false
    @State private var deletePasswordOpen=false
    @State private var deletePasswordInput=""
    @Environment(\.scenePhase) private var scene
    private let kinds = [("plan","计划"),("date","约会"),("place","想去"),("wish","共同愿望")]
    private let empty=Data("{}".utf8)

    var body:some View{
        Form{
            Section{
                Text("绑定后，直接在原来的页面查看和编辑手帐。")
                if busy{ProgressView("正在处理…")}
                if !status.isEmpty{Text(status).foregroundStyle(.secondary)}
            }
            if token == nil {
                if !busy {
                    Section {
                        NavigationLink { AccountCenterView() } label: { Label(L("注册或登录"), systemImage: "person.crop.circle") }
                    } footer: { Text("登录账号后才能绑定另一半。") }
                }
            } else {
                if !bound{pairSection}
                if bound&&circle != nil{
                    Section("同步状态"){
                        if !journal.message.isEmpty { Text(journal.message) }
                        if journal.mayConfirm {
                            Button("启用自动同步"){consentOpen=true}
                        } else {
                            if journal.receivingFromStart { ProgressView() }
                            if !journal.receiveMessage.isEmpty { Text(journal.receiveMessage).foregroundStyle(.secondary) }
                            Button("从头接收云端记录") { receiveOpen=true }
                                .disabled(journal.receivingFromStart || busy)
                                .accessibilityIdentifier("partner.journal.receiveFromStart")
                        }
                    }
                }
                if bound&&circle == nil{keyRestoreSection}
                accountSection
            }
            if scene == .active && !showBackup.isEmpty{
                Section(backupTitle){
                    Text(showBackup).font(.system(.footnote,design:.monospaced)).textSelection(.enabled)
                    Button("复制"){
                        UIPasteboard.general.setItems([["public.utf8-plain-text":showBackup]],
                            options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    }
                    Button("隐藏"){showBackup=""}
                }
            }
        }
        .disabled(busy)
        .navigationTitle("绑定另一半")
        .task(id: onlineAccount.session?.token) { resume() }
        .task(id: scene == .active ? token : nil) {
            guard scene == .active, token != nil else { return }
            while !Task.isCancelled {
                do { try await Task.sleep(for:.seconds(10)) } catch { return }
                if !Task.isCancelled && !busy && token != nil {
                    run { try await refresh() }
                }
            }
        }
        .onChange(of:scene){_,phase in
            if phase != .active{showBackup="";incoming="";restoreCircle="";deletePasswordInput=""}
            if phase == .active && token != nil && !busy { run { try await refresh() } }
        }
        .confirmationDialog(confirmation ?? "", isPresented:$confirmOpen,titleVisibility:.visible){
            Button("确认",role:.destructive){
                switch confirmation {
                case "删除这条共同记录？": save(delete:true)
                case "解除绑定后，双方都不能再在线查看旧空间。": leave()
                case "放弃这项待发送改动？": discard()
                case "永久删除账号和相关线上数据？": deleteAccount()
                default:break
                }
                confirmation=nil
            }
            Button("取消",role:.cancel){confirmation=nil}
        } message: {
            if confirmation == "永久删除账号和相关线上数据？" {
                Text("你和另一半将无法再访问已同步的线上手帐，且无法撤销。私人手帐和对方的账号不会被删。")
            }
        }
        .alert(L("输入密码以删除账号"), isPresented: $deletePasswordOpen) {
            SecureField(L("密码"), text: $deletePasswordInput).textContentType(.password)
            Button(L("取消"), role: .cancel) { deletePasswordInput = "" }
            Button(L("永久删除账号"), role: .destructive) {
                let password = deletePasswordInput
                deletePasswordInput = ""
                deleteAccount(password: password)
            }.disabled(deletePasswordInput.isEmpty)
        } message: {
            Text(L("此操作不可撤销。私人手帐和对方的账号不会被删。"))
        }
        .confirmationDialog(bindingAction == true ? "生成绑定码并同意同步？" : "绑定并同意同步？",
                            isPresented: $bindingDialog, titleVisibility: .visible) {
            Button(bindingAction == true ? "同意并生成绑定码" : "同意并绑定") {
                let creating = bindingAction == true
                bindingAction = nil
                if creating { createInvite() } else { join() }
            }
            Button("取消", role: .cancel) { bindingAction = nil }
        } message: {
            Text("双方同意绑定后，现有手帐和之后的修改自动同步。对方可以查看和编辑。账号姓名、账号头像和本机礼物开销（含照片）不会共享。")
        }
        .confirmationDialog("为已有绑定启用自动同步？",isPresented:$consentOpen,titleVisibility:.visible) {
            Button("同意并自动同步") {
                guard bound,let space,let token else {return}
                run { try journal.consent(account:account,space:space,token:token,workspace:workspace) }
            }
            Button("取消",role:.cancel){}
        } message: {
            Text("双方确认后，原手帐中的约会、日记、计划、地点、开支、照片和资料会加密合并。另一半能查看和编辑。本机礼物开销及照片、时光胶囊、系统日历和设备设置不会共享；原手帐保留。")
        }
        .confirmationDialog("从头接收云端记录？",isPresented:$receiveOpen,titleVisibility:.visible) {
            Button("开始接收") {
                guard bound,let space,let token else {return}
                run { try journal.receiveFromStart(account:account,space:space,token:token) }
            }
            Button("取消",role:.cancel){}
        } message: {
            Text("仅在这台 iPhone 重新下载和验证云端手帐。不解绑、不清空原手帐，也不要求另一半重传。本机有未同步的修改时会停止，不会覆盖。接收期间请保持 App 打开。")
        }
        .confirmationDialog("屏蔽或举报对方",isPresented:$reportOpen,titleVisibility:.visible){
            Button("仅屏蔽",role:.destructive){block(nil)}
            Button("举报骚扰并屏蔽",role:.destructive){block("harassment")}
            Button("举报不当内容并屏蔽",role:.destructive){block("inappropriate")}
            Button("举报垃圾信息并屏蔽",role:.destructive){block("spam")}
            Button("取消",role:.cancel){}
        } message:{Text("屏蔽后将停止两人的手帐同步。举报只发送类别和相关账号标识，不发送记录正文。")}

    }
    private var pairSection:some View {
        Section("绑定另一半"){
            Button(outgoingInvite.isEmpty ? "生成绑定码" : "重新生成绑定码"){bindingAction = true; bindingDialog = true}
            if scene == .active && !outgoingInvite.isEmpty {
                Text("绑定码已生成，30 分钟内有效。重新生成会使旧码失效。").font(.footnote)
                Button("复制绑定码"){
                    UIPasteboard.general.setItems([["public.utf8-plain-text":outgoingInvite]],
                        options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    status="绑定码已复制，请只发给另一半。"
                }
                ShareLink(item:outgoingInvite) {
                    Label("发送绑定码",systemImage:"square.and.arrow.up")
                }
            }
            SecureField("输入对方发来的完整绑定码",text:$incoming).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("确认绑定"){bindingAction = false; bindingDialog = true}.disabled(incoming.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
            Button("刷新绑定状态"){run{try await refresh()}}
            Button("撤销未使用的绑定码"){run{_ = try await rpc(.cancelInvite,empty);clearInvite();try await refresh()}}
        }
    }
    private var keyRestoreSection:some View{
        Section("恢复手帐同步密钥"){
            SecureField("粘贴你备份的手帐同步密钥",text:$restoreCircle).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("恢复并刷新"){
                let raw=restoreCircle
                run{
                    guard bound, let s=space, let token else {return}
                    let owner=account
                    let slot=circleKey(s)
                    let candidate=try SharedCipher.normalizedKey(raw)
                    let previous=try SharedKeychain.get(slot)
                    if previous != candidate {
                        let current=try await Wire.diaryStatus(token:token)
                        guard current.space==s, current.consented==true, current.ready==true else {
                            throw SharedCipher.Failure(reason:"请等两边确认同步后再恢复密钥。")
                        }
                        let scope=try WholeDiaryPull.Scope(account:owner,space:s)
                        let verified=try await WholeDiaryPull.fetch(scope:scope,circle:candidate,token:token,pageBudget:1,statusBefore:current)
                        if verified.IDs().isEmpty, previous != nil {
                            throw SharedCipher.Failure(reason:"云端暂没有记录能验证新密钥，本机原密钥已保留。")
                        }
                        guard account==owner,self.token==token,space==s,bound,try SharedKeychain.get(slot)==previous else {
                            throw CancellationError()
                        }
                        let agreement="journal-consent:" + owner + ":" + s
                        let priorAgreement=try SharedKeychain.get(agreement)
                        do {
                            try SharedKeychain.put(slot,candidate)
                            try WholeDiaryCoordinator.rememberBindingAgreement(account:owner,space:s,circle:candidate)
                        } catch {
                            try? SharedKeychain.put(slot,previous)
                            try? SharedKeychain.put(agreement,priorAgreement)
                            throw error
                        }
                        journal.authChanged(workspace:workspace)
                    }
                    restoreCircle=""
                    try await refresh()
                }
            }
        }
    }
    private var recordsSection:some View{
        Group{
            Section(selected == nil ? "新建共同记录" : "编辑共同记录"){
                Picker("类型",selection:$kind){ForEach(kinds.indices,id:\.self){i in Text(kinds[i].1).tag(kinds[i].0)}}
                TextField("标题",text:$title)
                TextField("日期 yyyy-MM-dd",text:$day).keyboardType(.numbersAndPunctuation)
                TextField("备注（两个人都能看到）",text:$notes,axis:.vertical)
                Button("保存到共同空间"){save(delete:false)}.disabled(pending)
                if selected != nil{
                    Button("新建一条"){select(nil)}
                    Button("删除当前记录",role:.destructive){askConfirm("删除这条共同记录？")}.disabled(pending)
                }
            }
            if pending{
                Section("有改动待发送"){
                    Button("重试待发送改动"){run{try await flush()}}
                    Button("放弃待发送改动",role:.destructive){askConfirm("放弃这项待发送改动？")}
                }
            }
            Section("两个人的记录"){
                Button("刷新共同记录"){run{try await refresh()}}
                if rows.isEmpty{Text("还没有共同记录。").foregroundStyle(.secondary)}
                ForEach(rows){row in
                    Button{select(row)}label:{VStack(alignment:.leading){Text(row.note.title);Text(row.note.day).foregroundStyle(.secondary).font(.footnote)}}
                }
            }
        }
    }
    private var accountSection:some View{
        Section(L("账户安全")) {
            Button(L("备份备用恢复密钥")){showKey("account:"+account,L("备用恢复密钥 · 请妥善保管"))}
            if let space,bound {
                Button("备份手帐同步密钥"){showKey(circleKey(space),"手帐同步密钥 · 请单独备份")}.disabled(circle==nil)
                Button("屏蔽或举报对方",role:.destructive){reportOpen=true}
                Button("解除绑定",role:.destructive){askConfirm("解除绑定后，双方都不能再在线查看旧空间。")}
            }
            Link("隐私政策", destination: URL(string: SharedCipher.host + "/privacy")!)
            Link("支持", destination: URL(string: SharedCipher.host + "/support")!)
            Button("永久删除账号",role:.destructive){askConfirm("永久删除账号和相关线上数据？")}
            Button("退出登录",role:.destructive){logout()}
        }
    }
    private func askConfirm(_ message:String){confirmation=message;confirmOpen=true}
    private func run(_ action:@escaping @MainActor () async throws -> Void){
        guard !busy else{return};busy=true
        Task { @MainActor in
            defer{busy=false}
            do{try await action()}
            catch let problem as Wire.Problem{
                if problem.code=="login_required"{try? SharedKeychain.put("session",nil);reset()}
                status=problem.localizedDescription
            }catch let problem as SharedCipher.Failure{
                status=problem.localizedDescription
            }catch{status="操作未完成。请检查连接或核对本机密钥；已存的待发送项可以重试。"}
        }
    }
    private func rpc(_ route:Wire.SharedRoute,_ data:Data?=nil) async throws -> Wire.SharedReply{
        try await Wire.shared(route,body:data,token:token)
    }
    private func resume(){
        run{
            guard let r = onlineAccount.session else { token = nil; account = ""; return }
            account=r.username;token=r.token
            try await refresh()
        }
    }
    private func circleKey(_ s:String)->String{"circle:"+account+":"+s}
    private func pendingKey(_ s:String)->String{"edit:"+account+":"+s}
    private func refresh() async throws {
        let r=try await rpc(.me)
        if let inviteExpires, inviteExpires <= Date() { clearInvite() }
        guard let paired=r.bound else{throw Wire.Problem(status:200,code:"unexpected_response")}
        if space != r.space || !paired { select(nil) }
        if bound && (!paired || space != r.space) {journal.authChanged(workspace:workspace)}
        if paired && !bound {journal.wakeForBinding()}
        space=r.space;bound=paired;rows=[];circle=nil;pending=false
        if paired { clearInvite() }
        guard paired,let s=space,SharedCipher.isID(s) else{status="等待和另一半绑定。";return}
        guard let key=try SharedKeychain.get(circleKey(s)) else{status="已绑定，但这台设备还缺手帐同步密钥。";return}
        circle=key
        status="已绑定。返回首页即可查看手帐同步状态。"
    }
    private func createInvite(){
        run{
            let r=try await rpc(.invite,empty)
            guard let s=r.space,SharedCipher.isID(s),let invite=r.invite else{throw Wire.Problem(status:200,code:"unexpected_response")}
            let name=circleKey(s)
            let circle:String
            if let stored=try SharedKeychain.get(name){circle=stored}
            else{circle=try SharedCipher.newKey();try SharedKeychain.put(name,circle)}
            try WholeDiaryCoordinator.rememberBindingAgreement(account: account, space: s, circle: circle)
            outgoingInvite=try SharedCipher.bundle(space:s,invite:invite,spaceKey:circle)
            inviteExpires=r.expires.map { Date(timeIntervalSince1970: Double($0) / 1000) }
            status="绑定码已生成，请复制或发送给另一半。"
        }
    }
    private func clearInvite(){outgoingInvite="";inviteExpires=nil}
    private func join(){
        let raw=incoming
        run{
            let b=try SharedCipher.splitBundle(raw)
            let owner=account
            guard let sessionToken=token else {throw Wire.Problem(status:401,code:"login_required")}
            let id=circleKey(b.space)
            let agreement="journal-consent:" + owner + ":" + b.space
            let former=try SharedKeychain.get(id), formerAgreement=try SharedKeychain.get(agreement)
            if let former,former != b.spaceKey {
                let status=try await Wire.shared(.me,token:sessionToken)
                guard status.bound==false, account==owner, token==sessionToken else {
                    throw SharedCipher.Failure(reason:"绑定码与本机已保存的手帐同步密钥不一致。")
                }
            }
            let writtenAgreement=try SharedCipher.diaryID(collection:"local-consent-v4",stableID:owner + ":" + b.space,circle:b.spaceKey)
            do {
                try SharedKeychain.put(id,b.spaceKey)
                try SharedKeychain.put(agreement,writtenAgreement)
            } catch {
                try? SharedKeychain.put(id,former)
                try? SharedKeychain.put(agreement,formerAgreement)
                throw error
            }
            let r:Wire.SharedReply
            do { r=try await Wire.shared(.join,body:JSONEncoder().encode(["invite":b.invite]),token:sessionToken) }
            catch let problem as Wire.Problem where (400..<500).contains(problem.status) {
                // Retain the tentative material on ambiguity: the earlier request might have joined.
                if let state=try? await Wire.shared(.me,token:sessionToken), state.bound==false,
                   account==owner, token==sessionToken, try SharedKeychain.get(id)==b.spaceKey,
                   try SharedKeychain.get(agreement)==writtenAgreement {
                    try SharedKeychain.put(id,former)
                    try SharedKeychain.put(agreement,formerAgreement)
                }
                throw problem
            }
            guard r.space==b.space,account==owner,token==sessionToken else{throw Wire.Problem(status:200,code:"unexpected_response")}
            incoming="";showBackup=""
            journal.wakeForBinding()
            try await refresh()
        }
    }
    private func select(_ row:Row?){
        selected=row;title=row?.note.title ?? "";day=row?.note.day ?? Wire.today()
        notes=row?.note.notes ?? "";kind=row?.note.kind ?? "plan"
    }
    private func save(delete:Bool){
        guard bound,let s=space,let key=circle,(!delete||selected != nil) else{return}
        let id=selected?.id ?? UUID().uuidString.lowercased(),base=selected?.version ?? 0
        let draft=Note(title:title.trimmingCharacters(in:.whitespacesAndNewlines),day:day,notes:notes,kind:kind)
        run{
            guard try SharedKeychain.get(pendingKey(s))==nil else{throw SharedCipher.Failure(reason:"请先处理待发送改动。")}
            let ciphertext:String?
            if delete{ciphertext=nil}
            else{
                guard (1...120).contains(draft.title.count),draft.notes.count <= 1500 else{throw SharedCipher.Failure(reason:"请输入标题，备注不要超过 1500 字。")}
                var valid=draft;valid.day=try Wire.day(draft.day)
                ciphertext=try SharedCipher.seal(space:s,id:id,key:key,plaintext:JSONEncoder().encode(valid))
            }
            let operation=Mutation(space:s,id:id,base:base,cipher:ciphertext,deleted:delete)
            let raw=try JSONEncoder().encode(operation)
            try SharedKeychain.put(pendingKey(s),String(decoding:raw,as:UTF8.self))
            pending=true;try await flush()
        }
    }
    private func flush() async throws {
        guard let s=space,let raw=try SharedKeychain.get(pendingKey(s)) else{pending=false;return}
        let data=Data(raw.utf8),op=try JSONDecoder().decode(Mutation.self,from:data)
        let response=try await rpc(.entries,data)
        guard response.id==op.id,response.version==op.base+1 else{throw Wire.Problem(status:200,code:"unexpected_response")}
        try SharedKeychain.put(pendingKey(s),nil);pending=false;select(nil);try await refresh()
    }
    private func discard(){run{if let s=space{try SharedKeychain.put(pendingKey(s),nil)};pending=false;select(nil);try await refresh()}}
    private func leave(){run{if let s=space{_ = try await rpc(.leave,JSONEncoder().encode(["space":s]))};showBackup="";try await refresh()}}
    private func block(_ category:String?){
        run{
            guard let s=space else{return}
            let payload:[String:Any]=["space":s,"category":(category as Any?) ?? NSNull()]
            _ = try await rpc(.blockReport,JSONSerialization.data(withJSONObject:payload))
            showBackup="";try await refresh()
        }
    }
    private func deleteAccount(password: String? = nil){
        let u=account
        if password == nil {
            if onlineAccount.passwordConfigured == true {
                deletePasswordInput = ""; deletePasswordOpen = true; return
            }
            if (try? SharedKeychain.get("account:" + u)) == nil && onlineAccount.profile?.accountNumber != nil {
                deletePasswordInput = ""; deletePasswordOpen = true; return
            }
        }
        run{
            if let password {
                guard let id = onlineAccount.profile?.accountNumber else { throw Wire.Problem(status: 0, code: "invalid_account_number") }
                try await Wire.deleteWithPassword(number: id, password: password)
            } else {
                guard let key=try SharedKeychain.get("account:"+u) else{
                    throw SharedCipher.Failure(reason:"本机未保存备用恢复密钥。")
                }
                let body=try JSONSerialization.data(withJSONObject:["username":onlineAccount.profile?.accountNumber ?? u,"key":key,"confirm":true])
                let r=try await Wire.shared(.deleteAccount,body:body)
                guard r.deleted==true else{throw Wire.Problem(status:200,code:"unexpected_response")}
            }
            var local=true
            do{try SharedKeychain.forget(u)}catch{local=false}
            reset()
            status=local ? "账号和相关线上数据已删除，私人手帐不受影响。" : "线上账号已删除；本机登录信息未确认清除。"
        }
    }
    private func logout(){
        run{
            let oldToken=token
            try SharedKeychain.put("session",nil);reset()
            let remote=(try? await Wire.shared(.logout,body:empty,token:oldToken)) != nil
            status=remote ? "已退出登录。" : "本机已退出，未能确认线上会话撤销。"
        }
    }
    private func showKey(_ name:String,_ label:String){
        run{guard let value=try SharedKeychain.get(name) else{throw SharedCipher.Failure(reason:"本机没有此密钥。")};showBackup=value;backupTitle=label}
    }
    private func reset(){try? onlineAccount.readStoredSession();journal.authChanged(workspace:workspace);clearInvite();token=nil;account="";space=nil;bound=false;circle=nil;showBackup="";incoming="";rows=[];pending=false;select(nil)}
}
