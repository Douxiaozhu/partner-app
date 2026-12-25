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
        guard AccountLocalFiles.isAccount(user) else { throw CocoaError(.fileWriteInvalidFileName) }
        let query:[String:Any]=[kSecClass as String:kSecClassGenericPassword,kSecAttrService as String:service,
            kSecMatchLimit as String:kSecMatchLimitAll,kSecReturnAttributes as String:true]
        var raw:CFTypeRef?
        let status=SecItemCopyMatching(query as CFDictionary,&raw)
        if status==errSecItemNotFound{return}
        guard status==errSecSuccess,let records=raw as? [[String:Any]] else{throw SharedCipher.Failure(reason:"无法确认本机密钥已清除。")}
        var clean=true
        for row in records {
            guard let n=row[kSecAttrAccount as String] as? String else { clean=false;continue }
            do {
                if n=="session" {
                    if let raw=try get(n),
                       try JSONDecoder().decode(PartnerAccount.Session.self,from:Data(raw.utf8)).username==user { try put(n,nil) }
                } else if n==ContactChatResume.slot(user) || n==ContactChat.DeliveryStore.slot(user)
                            || n=="account:"+user || n=="ai-history:"+user || n.hasPrefix("cycleShare:"+user+":") || n.hasPrefix("circle:"+user+":")
                            || n.hasPrefix("edit:"+user+":") || n.hasPrefix("journal-consent:"+user+":")
                            || n.hasPrefix("journal-seeded:"+user+":") || n.hasPrefix("journal-source:"+user+":")
                            || n=="private-vault-ios-v1:"+user {
                    try put(n,nil)
                }
            } catch { clean=false }
        }
        if !clean { throw SharedCipher.Failure(reason:"无法确认本机密钥已清除。") }
    }

}

@MainActor
struct PartnerBindingView: View {
    typealias Wire=SyncPilotWire
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(WholeDiaryCoordinator.self) private var journal
    @EnvironmentObject private var onlineAccount: PartnerAccount
    @State private var consentOpen=false
    @State private var receiveOpen=false
    @State private var bindingAction: Bool?
    @State private var bindingDialog = false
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
    @State private var bindingEpoch=UUID()
    @State private var statusCheck=UUID()
    @State private var leftAt:ContinuousClock.Instant?
    @State private var confirmation:String?
    @State private var confirmOpen=false
    @State private var reportOpen=false
    @State private var deletePasswordOpen=false
    @State private var deletePasswordInput=""
    @Environment(\.scenePhase) private var scene
    private let empty=Data("{}".utf8)

    var body:some View{
        Form{
            Section{
                Text(L("绑定后，直接在原来的页面查看和编辑手帐。"))
                if busy{ProgressView(L("正在处理…"))}
                if !status.isEmpty{Text(L(status)).foregroundStyle(.secondary)}
            }
            if token == nil {
                if !busy {
                    Section {
                        NavigationLink { AccountCenterView() } label: { Label(L("注册或登录"), systemImage: "person.crop.circle") }
                    } footer: { Text(L("登录账号后才能绑定另一半。")) }
                }
            } else {
                if !bound{pairSection}
                if bound&&circle != nil{
                    Section(L("同步状态")){
                        if !journal.message.isEmpty { Text(L(journal.message)) }
                        if journal.mayConfirm {
                            Button(L("启用自动同步")){consentOpen=true}
                        } else {
                            Button {
                                journal.requestSync()
                            } label: {
                                HStack {
                                    Label(L("立即同步"), systemImage:"arrow.triangle.2.circlepath")
                                    Spacer()
                                    if journal.refreshing { ProgressView().controlSize(.small) }
                                }
                            }
                            .disabled(journal.refreshing || journal.receivingFromStart || journal.phase == .limited)
                            .accessibilityIdentifier("partner.journal.syncNow")
                            if journal.receivingFromStart { ProgressView() }
                            if !journal.receiveMessage.isEmpty { Text(L(journal.receiveMessage)).foregroundStyle(.secondary) }
                            Button(L("从头接收云端记录")) { receiveOpen=true }
                                .disabled(journal.receivingFromStart || journal.refreshing || busy)
                                .accessibilityIdentifier("partner.journal.receiveFromStart")
                        }
                    }
                }
                if bound{keyRestoreSection}
                accountSection
            }
            if scene == .active && !showBackup.isEmpty{
                Section(L(backupTitle)){
                    Text(showBackup).font(.system(.footnote,design:.monospaced)).textSelection(.enabled)
                    Button(L("复制")){
                        UIPasteboard.general.setItems([["public.utf8-plain-text":showBackup]],
                            options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    }
                    Button(L("隐藏")){showBackup=""}
                }
            }
        }
        .disabled(busy)
        .navigationTitle(L("绑定另一半"))
        .task(id: onlineAccount.session?.token) { resume() }
        .task(id: scene == .active ? token : nil) {
            guard scene == .active, token != nil else { return }
            while !Task.isCancelled {
                if !busy {
                    do {try await refresh(background:true)}
                    catch let problem as Wire.Problem where problem.status==401 && problem.code=="login_required" {
                        if !Task.isCancelled {expireSession()}
                    } catch {}
                }
                do {try await Task.sleep(for:.seconds(10))} catch {return}
            }
        }
        .onChange(of:scene){_,phase in
            if phase != .active {showBackup=""}
            if phase == .background {leftAt=ContinuousClock.now}
            if phase == .active {
                if let leftAt,leftAt.duration(to:ContinuousClock.now) > .seconds(120) {incoming="";restoreCircle="";deletePasswordInput=""}
                leftAt=nil
            }
        }
        .confirmationDialog(L(confirmation ?? ""), isPresented:$confirmOpen,titleVisibility:.visible){
            Button(L("确认"),role:.destructive){
                switch confirmation {
                case "解除绑定后，双方都不能再在线查看旧空间。": leave()
                case "永久删除账号和线上手帐？": deleteAccount()
                default:break
                }
                confirmation=nil
            }
            Button(L("取消"),role:.cancel){confirmation=nil}
        } message: {
            if confirmation == "永久删除账号和线上手帐？" {
                Text(L("你和另一半将无法再访问已同步的线上手帐，且无法撤销。私人手帐和对方的账号不会被删。") + "\n" + L("删除账号后，云端仍保留加密的私人备份，但无法再通过原账号恢复。") + "\n" + L("本机上该账号的经期记录也会被删除。"))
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
            Text(L("此操作不可撤销。私人手帐和对方的账号不会被删。") + "\n" + L("删除账号后，云端仍保留加密的私人备份，但无法再通过原账号恢复。") + "\n" + L("本机上该账号的经期记录也会被删除。"))
        }
        .confirmationDialog(L(bindingAction == true ? "生成绑定码并同意同步？" : "绑定并同意同步？"),
                            isPresented: $bindingDialog, titleVisibility: .visible) {
            Button(L(bindingAction == true ? "同意并生成绑定码" : "同意并绑定")) {
                let creating = bindingAction == true
                bindingAction = nil
                if creating { createInvite() } else { join() }
            }
            Button(L("取消"), role: .cancel) { bindingAction = nil }
        } message: {
            Text(L("双方同意绑定后，现有手帐和之后的修改自动同步。对方可以查看和编辑。账号姓名、账号头像和本机礼物开销（含照片）不会共享。"))
        }
        .confirmationDialog(L("为已有绑定启用自动同步？"),isPresented:$consentOpen,titleVisibility:.visible) {
            Button(L("同意并自动同步")) {
                guard bound,let space,let token else {return}
                run { try journal.consent(account:account,space:space,token:token,workspace:workspace) }
            }
            Button(L("取消"),role:.cancel){}
        } message: {
            Text(L("双方确认后，原手帐中的约会、日记、计划、地点、开支、照片和资料会加密合并。另一半能查看和编辑。本机礼物开销及照片、时光胶囊、系统日历和设备设置不会共享；原手帐保留。"))
        }
        .confirmationDialog(L("从头接收云端记录？"),isPresented:$receiveOpen,titleVisibility:.visible) {
            Button(L("开始接收")) {
                guard bound,let space,let token else {return}
                run { try journal.receiveFromStart(account:account,space:space,token:token) }
            }
            Button(L("取消"),role:.cancel){}
        } message: {
            Text(L("仅在这台 iPhone 重新下载和验证云端手帐。不解绑、不清空原手帐，也不要求另一半重传。本机有未同步的修改时会停止，不会覆盖。接收期间请保持 App 打开。"))
        }
        .confirmationDialog(L("屏蔽或举报对方"),isPresented:$reportOpen,titleVisibility:.visible){
            Button(L("仅屏蔽"),role:.destructive){block(nil)}
            Button(L("举报骚扰并屏蔽"),role:.destructive){block("harassment")}
            Button(L("举报不当内容并屏蔽"),role:.destructive){block("inappropriate")}
            Button(L("举报垃圾信息并屏蔽"),role:.destructive){block("spam")}
            Button(L("取消"),role:.cancel){}
        } message:{Text(L("屏蔽后将停止两人的手帐同步。举报只发送类别和相关账号标识，不发送记录正文。"))}

    }
    private var pairSection:some View {
        Section(L("绑定另一半")){
            Button(L(outgoingInvite.isEmpty ? "生成绑定码" : "重新生成绑定码")){bindingAction = true; bindingDialog = true}
            if scene == .active && !outgoingInvite.isEmpty {
                Text(L("绑定码已生成，30 分钟内有效。重新生成会使旧码失效。")).font(.footnote)
                Button(L("复制绑定码")){
                    UIPasteboard.general.setItems([["public.utf8-plain-text":outgoingInvite]],
                        options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    status="绑定码已复制，请只发给另一半。"
                }
                ShareLink(item:outgoingInvite) {
                    Label(L("发送绑定码"),systemImage:"square.and.arrow.up")
                }
            }
            SecureField(L("输入对方发来的完整绑定码"),text:$incoming).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button(L("确认绑定")){bindingAction = false; bindingDialog = true}.disabled(incoming.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
            Button(L("刷新绑定状态")){run{try await refresh()}}
            Button(L("撤销未使用的绑定码")){run{_ = try await rpc(.cancelInvite,empty);clearInvite();try await refresh()}}
        }
    }
    private var keyRestoreSection:some View{
        Section(L("恢复手帐同步密钥")){
            SecureField(L("粘贴你备份的手帐同步密钥"),text:$restoreCircle).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button(L("恢复并刷新")){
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
    private var accountSection:some View{
        Section(L("账户安全")) {
            Button(L("备份备用恢复密钥")){showKey("account:"+account,L("备用恢复密钥 · 请妥善保管"))}
            if let space,bound {
                Button(L("备份手帐同步密钥")){showKey(circleKey(space),"手帐同步密钥 · 请单独备份")}.disabled(circle==nil)
                Button(L("屏蔽或举报对方"),role:.destructive){reportOpen=true}
                Button(L("解除绑定"),role:.destructive){askConfirm("解除绑定后，双方都不能再在线查看旧空间。")}
            }
            Link(L("隐私政策"), destination: URL(string: SharedCipher.host + "/privacy")!)
            Link(L("支持"), destination: URL(string: SharedCipher.host + "/support")!)
            Button(L("永久删除账号"),role:.destructive){askConfirm("永久删除账号和线上手帐？")}
            Button(L("退出登录"),role:.destructive){logout()}
        }
    }
    private func askConfirm(_ message:String){confirmation=message;confirmOpen=true}
    private func run(_ action:@escaping @MainActor () async throws -> Void){
        guard !busy else{return};busy=true;bindingEpoch=UUID()
        Task { @MainActor in
            defer{busy=false}
            do{try await action()}
            catch let problem as Wire.Problem{
                if problem.status==401 && problem.code=="login_required"{expireSession()}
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
    private func refresh(background:Bool=false) async throws {
        guard let requestedToken=token else {return}
        let epoch=bindingEpoch
        let request=UUID()
        statusCheck=request
        let r:Wire.SharedReply
        do {r=try await Wire.shared(.me,token:requestedToken)}
        catch {
            guard !Task.isCancelled,token==requestedToken,epoch==bindingEpoch,statusCheck==request,(!background || !busy) else {return}
            throw error
        }
        guard !Task.isCancelled,token==requestedToken,epoch==bindingEpoch,statusCheck==request,(!background || !busy) else {return}
        if let inviteExpires,inviteExpires<=Date() {clearInvite()}
        guard let paired=r.bound else {throw Wire.Problem(status:200,code:"unexpected_response")}
        if !paired || r.space.map(SharedCipher.isID) == true {
            onlineAccount.observeChatBinding(username:account,token:requestedToken,space:paired ? r.space : nil)
        }
        let changed=space != r.space || bound != paired
        if bound && (!paired || space != r.space) {journal.authChanged(workspace:workspace)}
        if paired && !bound {journal.wakeForBinding()}
        if background,!changed {return}
        space=r.space;bound=paired;circle=nil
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
                    if state.ownsPendingInvite && problem.status == 409 {
                        throw Wire.Problem(status:409,code:"own_invite_pending")
                    }
                }
                throw problem
            }
            guard r.space==b.space,account==owner,token==sessionToken else{throw Wire.Problem(status:200,code:"unexpected_response")}
            onlineAccount.observeChatBinding(username:owner,token:sessionToken,space:b.space)
            incoming="";showBackup=""
            journal.wakeForBinding()
            try await refresh()
        }
    }
    private func leave() {
        run {
            guard let s=space, let requestedToken=token else { return }
            let owner=account
            _ = try await rpc(.leave,JSONEncoder().encode(["space":s]))
            onlineAccount.observeChatBinding(username:owner,token:requestedToken,space:nil,replacing:s)
            showBackup="";try await refresh()
        }
    }
    private func block(_ category:String?){
        run{
            guard let s=space,let requestedToken=token else{return}
            let owner=account
            let payload:[String:Any]=["space":s,"category":(category as Any?) ?? NSNull()]
            _ = try await rpc(.blockReport,JSONSerialization.data(withJSONObject:payload))
            onlineAccount.observeChatBinding(username:owner,token:requestedToken,space:nil,replacing:s)
            showBackup="";try await refresh()
        }
    }
    private func deleteAccount(password: String? = nil){
        let u=account
        guard onlineAccount.session?.username==u else {return}
        if password == nil {
            if onlineAccount.passwordConfigured == true {
                deletePasswordInput = ""; deletePasswordOpen = true; return
            }
            if (try? SharedKeychain.get("account:" + u)) == nil && onlineAccount.profile?.accountNumber != nil {
                deletePasswordInput = ""; deletePasswordOpen = true; return
            }
        }
        let number=onlineAccount.profile?.accountNumber
        func legacyChat() -> ContactChat.LegacyAudience? {
            guard let raw=try? SharedKeychain.get(ContactChatResume.slot(u)),
                  let cache=try? JSONDecoder().decode(ContactChatResume.self,from:Data(raw.utf8)) else { return nil }
            return cache.legacyAudience
        }
        run {
            let former=legacyChat()
            if let password {
                guard let number else { throw Wire.Problem(status:0,code:"invalid_account_number") }
                try await Wire.deleteWithPassword(number:number,password:password)
            } else {
                guard let key=try SharedKeychain.get("account:"+u) else {
                    throw SharedCipher.Failure(reason:"本机未保存备用恢复密钥。")
                }
                let body=try JSONSerialization.data(withJSONObject:["username":number ?? u,"key":key,"confirm":true])
                let r=try await Wire.shared(.deleteAccount,body:body)
                guard r.deleted==true else{throw Wire.Problem(status:200,code:"unexpected_response")}
            }

            let legacy=Set([former,legacyChat()].compactMap { $0 })
            let wasCurrent=onlineAccount.session?.username==u
            onlineAccount.retireDeletedAccount(u)
            workspace.retireDeletedAccount(u)
            if wasCurrent { journal.authChanged(workspace:workspace) }

            var keychainClean=true
            do { try SharedKeychain.forget(u) } catch { keychainClean=false }
            async let chatClean=ContactChat.HistoryDisk.shared.removeAccount(u,knownLegacy:legacy)
            let filesClean=await Task.detached(priority:.utility) {
                guard let support=try? FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,
                                                              appropriateFor:nil,create:false),
                      let files=try? AccountLocalFiles(support:support,owner:u) else { return false }
                return files.removePairedData()
            }.value
            let historyClean=await chatClean
            clearBindingFields()
            status=keychainClean && filesClean && historyClean
                ? "账号和线上手帐已删除。私人手帐和云端加密备份仍保留。"
                : "线上账号已删除；部分本机账号资料未确认清除。"
        }
    }
    private func logout(){
        run{
            let remote=try await onlineAccount.signOut()
            reset()
            status=remote ? "已退出登录。" : "本机已退出，未能确认线上会话撤销。"
        }
    }
    private func showKey(_ name:String,_ label:String){
        run{guard let value=try SharedKeychain.get(name) else{throw SharedCipher.Failure(reason:"本机没有此密钥。")};showBackup=value;backupTitle=label}
    }
    private func expireSession() {
        guard let raw=try? SharedKeychain.get("session"),
              let current=try? JSONDecoder().decode(PartnerAccount.Session.self,from:Data(raw.utf8)),
              current.token==token else {return}
        try? SharedKeychain.put("session",nil)
        reset()
    }

    private func reset(){
        try? onlineAccount.readStoredSession();journal.authChanged(workspace:workspace)
        clearBindingFields()
    }

    private func clearBindingFields() {
        clearInvite()
        bindingEpoch=UUID();token=nil;account="";space=nil;bound=false;circle=nil;showBackup="";incoming="";restoreCircle="";deletePasswordInput=""
    }
}
