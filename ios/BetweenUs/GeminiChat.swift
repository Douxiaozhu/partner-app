import SwiftUI
import CryptoKit
import PhotosUI
import ImageIO
import UIKit

// Persist text only. Each account and the pre-login guest have independent,
// device-protected archives. Only the active thread's last two questions go out.
private struct GeminiThread: Codable, Identifiable {
    struct Turn: Codable, Identifiable {
        var id = UUID()
        let question: String
        let reply: String
        let includedImage: Bool
    }
    var id = UUID()
    var turns = [Turn]()
    var updated = Date()
    var title: String { String((turns.first?.question ?? "").prefix(48)).replacingOccurrences(of:"\n",with:" ") }
}

private enum GeminiArchive {
    static func file(_ owner:String?) throws -> URL {
        let root = try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,
                                               appropriateFor:nil,create:true)
        let folder = try owner.map { try AccountLocalFiles(support:root,owner:$0).directory(.aiHistory) }
            ?? root.appendingPathComponent("PartnerAIHistory-v1/device-only")
        return folder.appendingPathComponent("threads.v1")
    }
    static func key(_ owner:String?, create:Bool) throws -> SymmetricKey {
        let slot = "ai-history:" + (owner ?? "device-only")
        if let raw = try SharedKeychain.get(slot), let bytes = Data(base64Encoded:raw), bytes.count == 32 {
            return SymmetricKey(data:bytes)
        }
        guard create else { throw CocoaError(.fileReadCorruptFile) }
        let value = SymmetricKey(size:.bits256)
        try SharedKeychain.put(slot,value.withUnsafeBytes { Data($0).base64EncodedString() })
        return value
    }
    static func load(_ owner:String?) throws -> [GeminiThread] {
        let path = try file(owner)
        guard FileManager.default.fileExists(atPath:path.path) else { return [] }
        let data = try Data(contentsOf:path)
        guard data.count < 8_000_000 else { throw CocoaError(.fileReadCorruptFile) }
        let plain = try AES.GCM.open(AES.GCM.SealedBox(combined:data),using:key(owner,create:false))
        return try JSONDecoder().decode([GeminiThread].self,from:plain)
    }
    static func save(_ threads:[GeminiThread], owner:String?) throws {
        let url = try file(owner)
        var directory = url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try directory.setResourceValues(flags)
        let data = try JSONEncoder().encode(threads)
        guard let encrypted = try AES.GCM.seal(data,using:key(owner,create:true)).combined else { throw CocoaError(.fileWriteUnknown) }
        try encrypted.write(to:url,options:[.atomic,.completeFileProtection])
    }
}

private enum GeminiPhoto {
    static func encoded(_ data:Data) -> Data? {
        guard data.count <= 20_000_000, let source = CGImageSourceCreateWithData(data as CFData,nil),
              CGImageSourceGetCount(source) > 0 else { return nil }
        // Leave enough upload time for a slow cellular link. Preserve resolution for text first.
        for edge in [960,640] {
            let config:[CFString:Any] = [kCGImageSourceCreateThumbnailFromImageAlways:true,
                kCGImageSourceCreateThumbnailWithTransform:true,kCGImageSourceThumbnailMaxPixelSize:edge]
            guard let pixels=CGImageSourceCreateThumbnailAtIndex(source,0,config as CFDictionary) else {return nil}
            let image=UIImage(cgImage:pixels)
            for quality in edge==960 ? [0.83,0.71,0.60] : [0.74,0.60,0.46,0.30] {
                if let jpeg=image.jpegData(compressionQuality:quality),jpeg.count<=160*1024 {return jpeg}
            }
        }
        return nil
    }
}

struct GeminiChat: View {
    let allowRecords: Bool
    @EnvironmentObject private var account:PartnerAccount
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduce
    @FocusState private var focus:Bool
    @State private var list=[GeminiThread]()
    @State private var thread=GeminiThread()
    @State private var draft=""
    @State private var owner:String?
    @State private var storageReady=false
    @State private var panel=false
    @State private var accountSheet=false
    @State private var removing:GeminiThread?
    @State private var error:String?
    @State private var lastIssue:AIChat.LinkIssue?
    @State private var showConnection=false
    @State private var tone=AIChat.Tone.warm
    @State private var sendTask:Task<Void,Never>?
    @State private var selected:PhotosPickerItem?
    @State private var picking=false
    @State private var photo:Data?
    @State private var isReading=false
    @State private var showLocal=false
    private var dark:Bool {scheme == .dark}
    private var paper:Color { dark ? Color(white:0.085) : .white }
    private var fill:Color {dark ? Color(white:0.165) : Color(red:0.947,green:0.956,blue:0.977)}
    private var accent:Color { dark ? Color(red:0.65,green:0.79,blue:1) : Color(red:0.09,green:0.30,blue:0.68) }
    private var trimmed:String {draft.trimmingCharacters(in:.whitespacesAndNewlines)}
    private var busy:Bool {sendTask != nil}
    private var name:String? {account.profile?.displayName}
    private func drawer(_ open:Bool) {
        focus=false
        withAnimation(reduce ? nil : .snappy(duration:0.26)) {panel=open}
    }

    var body:some View {
        ZStack(alignment:.trailing) {
            paper.ignoresSafeArea()
            VStack(spacing:0) {
                header
                if thread.turns.isEmpty && !busy { welcome } else { conversation }
                if let error {
                    Text(error).font(.footnote).foregroundStyle(.secondary)
                        .padding(.horizontal).padding(.vertical,6)
                }
                if let issue=lastIssue,!busy {
                    VStack(spacing:2) {
                        Text(issue.message).font(.footnote).multilineTextAlignment(.center)
                        HStack(spacing:22) {
                            Button(L("检查 AI 连接")) {focus=false;showConnection=true}
                            if issue.retry {Button(L("重试")) {send()}}
                        }.font(.footnote.bold()).frame(minHeight:36)
                    }.padding(.horizontal,15).padding(.vertical,5)
                        .background(fill,in:RoundedRectangle(cornerRadius:16))
                        .padding(.horizontal,14).accessibilityElement(children:.contain)
                }
                composer
            }.accessibilityHidden(panel)
            if panel {
                Color.black.opacity(0.28).ignoresSafeArea().onTapGesture {drawer(false)}
                history.transition(.move(edge:.trailing)).accessibilityAddTraits(.isModal)
            }
        }
        .simultaneousGesture(DragGesture(minimumDistance:28).onEnded { v in
            if abs(v.translation.width) > 1.6*abs(v.translation.height) {
                if v.translation.width < -65 { drawer(true) }
                if v.translation.width > 65 { drawer(false) }
            }
        })
        .toolbar(.hidden,for:.navigationBar)
        .privacySensitive()
        .onChange(of:account.session?.username,initial:true) { _,user in
            reset(); owner=user; list=[];storageReady=false
            do {list=try GeminiArchive.load(user); storageReady=true}
            catch {self.error=L("无法读取本机记录。原数据未改动。")}
        }
        .onChange(of:phase) { _,mode in if mode == .background {cancel();focus=false} }
        .onDisappear {cancel()}
        .photosPicker(isPresented:$picking,selection:$selected,matching:.images)
        .task(id:selected) {
            guard let item=selected else {return}
            isReading=true
            defer {if !Task.isCancelled {isReading=false}}
            let data=try? await item.loadTransferable(type:Data.self)
            guard !Task.isCancelled else {return}
            let bytes=await Task.detached(priority:.userInitiated) { data.flatMap(GeminiPhoto.encoded) }.value
            guard !Task.isCancelled,selected==item else {return}
            photo=bytes;selected=nil;isReading=false
            error=bytes==nil ? L("图片无法处理，请选择较小的图片。") : nil
        }
        .onChange(of:draft) {_,_ in lastIssue=nil}
        .onChange(of:photo) {_,_ in lastIssue=nil}
        .sheet(isPresented:$showConnection) { GeminiConnectionCheck() }
        .sheet(isPresented:$accountSheet) { profile }
        .sheet(isPresented:$showLocal) {
            NavigationStack {
                AIChatView(allowRecords:allowRecords,localOnly:true)
                    .toolbar { ToolbarItem(placement:.cancellationAction) { Button(L("关闭")) { showLocal=false } } }
            }
        }
        .alert(L("删除这段对话？"),isPresented:Binding(get:{removing != nil},set:{if !$0 {removing=nil}})) {
            Button(L("取消"),role:.cancel) {}
            Button(L("删除"),role:.destructive) {
                guard let old=removing else {return}
                if thread.id==old.id {reset()}
                list.removeAll {$0.id==old.id}; persist()
            }
        }
    }
    private var header:some View {
        HStack(spacing:0) {
            Button {dismiss()} label:{ Image(systemName:"chevron.left").frame(width:38,height:46) }.accessibilityLabel(L("返回"))
            Button {drawer(true)} label:{ Image(systemName:"line.3.horizontal").frame(width:44,height:46) }.accessibilityLabel(L("聊天历史"))
            Spacer()
            Menu {
                Text("Gemini 3.1 Flash-Lite")
                Picker(L("回复语气"),selection:$tone) {
                    ForEach(AIChat.Tone.allCases,id:\.self) { item in Text(item.title).tag(item) }
                }
                if allowRecords {
                    NavigationLink(L("AI 灵感")) { PartnerAIView().toolbar(.visible,for:.navigationBar) }
                }
                Button(L("检查 AI 连接"),systemImage:"network") {focus=false;showConnection=true}
                Button(L("本机回复"),systemImage:"iphone") {showLocal=true}
            } label: {
                HStack(spacing:5) {
                    Text("Gemini").font(.system(size:19,weight:.medium))
                    Image(systemName:"chevron.down").font(.caption.bold())
                }.frame(minHeight:44)
            }.disabled(busy)
            Spacer()
            Button {reset()} label:{ Image(systemName:"square.and.pencil").frame(width:42,height:46) }.accessibilityLabel(L("新对话"))
            Button {accountSheet=true} label:{
                AccountAvatarView(avatar:account.profile?.avatar,side:34).frame(width:44,height:46)
            }.accessibilityLabel(L("账户"))
        }.padding(.horizontal,8).foregroundStyle(.primary)
    }
    private var welcome:some View {
        ScrollView {
            VStack(alignment:.leading,spacing:14) {
                Text(name.map { LF("你好，{0}",$0) } ?? L("你好"))
                    .font(.system(size:34,weight:.medium))
                    .foregroundStyle(LinearGradient(colors:[.blue,.indigo,Color(red:0.82,green:0.35,blue:0.55)],startPoint:.leading,endPoint:.trailing))
                Text(L("今天想聊点什么？")).font(.system(size:28,weight:.medium)).padding(.bottom,13)
                ForEach(Array(AIChat.Question.starters.enumerated()),id:\.offset) { index,key in
                    Button {draft=L(key);focus=true} label: {
                        HStack {
                            Image(systemName:["sun.max","pencil.line","camera"][index]).foregroundStyle(accent)
                            Text(L(key)).font(.subheadline.weight(.medium))
                        }.padding(.horizontal,17).padding(.vertical,13)
                            .background(Capsule().stroke(.secondary.opacity(0.3)))
                    }.buttonStyle(.plain)
                }
            }.padding(.horizontal,26).frame(maxWidth:.infinity,alignment:.leading)
                .padding(.top,focus ? 22 : 82).padding(.bottom,20)
        }.scrollDismissesKeyboard(.interactively)
    }


    private var conversation:some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment:.leading,spacing:22) {
                    ForEach(thread.turns) { item in
                        question(item.question,image:item.includedImage)
                        HStack(alignment:.top,spacing:12) {
                            Image(systemName:"sparkle").foregroundStyle(accent).font(.title2)
                            Text(item.reply).lineSpacing(4).textSelection(.enabled)
                        }
                    }
                    if busy {
                        question(trimmed.isEmpty ? L("请描述这张图片。") : trimmed,image:photo != nil)
                        ProgressView().tint(accent).accessibilityLabel(L("正在回复"))
                    }
                    Color.clear.frame(height:2).id("end")
                }.padding(.horizontal,20).padding(.vertical,16)
            }.scrollDismissesKeyboard(.interactively)
                .onChange(of:thread.turns.last?.id, initial:true) { _,_ in reader.scrollTo("end",anchor:.bottom) }
                .onChange(of:busy) { _,_ in reader.scrollTo("end",anchor:.bottom) }
                .onChange(of:focus) { _,active in if active {reader.scrollTo("end",anchor:.bottom)} }
        }
    }
    private func question(_ text:String,image:Bool) -> some View {
        HStack {
            Spacer(minLength:32)
            VStack(alignment:.trailing,spacing:6) {
                if image {Label(L("图片"),systemImage:"photo").font(.caption).foregroundStyle(.secondary)}
                Text(text).textSelection(.enabled)
            }.padding(15).background(fill,in:RoundedRectangle(cornerRadius:22))
        }
    }
    private var composer:some View {
        VStack(spacing:8) {
            Text(L("仅发送公开问题和非私人图片。免费服务可能由人工审核。"))
                .font(.caption2).multilineTextAlignment(.center).foregroundStyle(.secondary)
            VStack(alignment:.leading,spacing:6) {
                if let photo, let ui=UIImage(data:photo) {
                    Image(uiImage:ui).resizable().scaledToFill().frame(width:88,height:78)
                        .clipShape(RoundedRectangle(cornerRadius:16))
                        .overlay(alignment:.topTrailing) {
                            Button {self.photo=nil} label:{
                                Image(systemName:"xmark.circle.fill").font(.title2).symbolRenderingMode(.palette)
                                    .foregroundStyle(.white,.black.opacity(0.6)).padding(5)
                            }.accessibilityLabel(L("移除图片")).disabled(busy)
                        }.padding(.leading,6)
                }
                if !busy {
                    TextField(L("问问 Gemini"),text:$draft,axis:.vertical).focused($focus)
                        .lineLimit(1...5).padding(.horizontal,13).padding(.top,4)
                }
                HStack {
                    if isReading {ProgressView().frame(width:44,height:44)}
                    else {
                        Button { focus=false;picking=true } label:{
                            Image(systemName:"plus").font(.title2).frame(width:44,height:44)
                        }.accessibilityLabel(L("添加图片")).disabled(busy)
                    }
                    Spacer()
                    if draft.count>1000 {Text("\(draft.count) / 1200").font(.caption2).foregroundStyle(.secondary)}
                    Button { if busy {cancel()} else {send()} } label:{
                        Image(systemName:busy ? "stop.fill" : "arrow.up").font(.body.bold())
                            .frame(width:40,height:40).background(accent,in:Circle())
                            .foregroundStyle(dark ? .black : .white)
                    }.accessibilityLabel(busy ? L("停止") : L("发送"))
                        .disabled(!busy && (isReading || (trimmed.isEmpty && photo == nil)))
                }
            }.padding(11).background(fill,in:RoundedRectangle(cornerRadius:29))
        }.padding(.horizontal,14).padding(.bottom,8).foregroundStyle(.primary)
    }
    private var history:some View {
        VStack(alignment:.leading,spacing:16) {
            HStack {
                Text(L("聊天历史")).font(.title2.bold())
                Spacer()
                Button {drawer(false)} label:{Image(systemName:"xmark").frame(width:44,height:44)}
                    .accessibilityLabel(L("关闭"))
            }
            Button {reset();drawer(false)} label:{
                Label(L("新对话"),systemImage:"square.and.pencil").padding(15).frame(maxWidth:.infinity,alignment:.leading)
                    .background(paper,in:Capsule())
            }.foregroundStyle(accent)
            Text(L("本机保留最近 20 段对话，每段最多 24 轮，不保存图片。"))
                .font(.footnote).foregroundStyle(.secondary)
            ScrollView {
                LazyVStack(spacing:6) {
                    if list.isEmpty {
                        Text(L("还没有对话")).foregroundStyle(.secondary).padding(.top,36)
                    }
                    ForEach(list) { item in
                        HStack(spacing:2) {
                            Button {
                                if item.id != thread.id {reset();thread=item}
                                drawer(false)
                            } label:{
                                VStack(alignment:.leading,spacing:5) {
                                    Text(item.title).lineLimit(1)
                                    Text(item.updated,style:.date).foregroundStyle(.secondary).font(.caption)
                                }.padding(10).frame(maxWidth:.infinity,alignment:.leading).contentShape(Rectangle())
                            }
                            Button {removing=item} label:{
                                Image(systemName:"trash").frame(width:44,height:44)
                            }.accessibilityLabel(L("删除")).foregroundStyle(.secondary)
                        }.background(item.id==thread.id ? accent.opacity(0.12) : .clear,in:RoundedRectangle(cornerRadius:16))
                    }
                }
            }
        }.buttonStyle(.plain).padding(18).frame(maxWidth:340,maxHeight:.infinity)
            .containerRelativeFrame(.horizontal,alignment:.trailing) {length,_ in min(340,length*0.86)}
            .background(fill.ignoresSafeArea())
    }
    private var profile:some View {
        VStack(spacing:16) {
            AccountAvatarView(avatar:account.profile?.avatar,side:64)
            Text(name ?? L("本机访客")).font(.title3.bold())
            Text(L("头像和名字只在本机显示。仅发送当前问题、所选图片和本对话最近两个问题。"))
                .foregroundStyle(.secondary).font(.subheadline).multilineTextAlignment(.center)
            Button(L("关闭")) {accountSheet=false}.buttonStyle(.bordered)
        }.padding(25).presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
    }
    private func persist() {
        guard storageReady,owner==account.session?.username else {error=L("无法读取本机记录。原数据未改动。");return}
        do {try GeminiArchive.save(list,owner:owner)}
        catch {self.error=L("无法保存本机聊天历史。")}
    }
    private func cancel() {
        sendTask?.cancel();sendTask=nil
    }
    private func reset() {
        cancel();thread=GeminiThread();error=nil;lastIssue=nil;showConnection=false;draft="";photo=nil;selected=nil;isReading=false;focus=false
    }
    private func send() {
        guard !busy,!isReading,owner==account.session?.username,let pilot=AIChat.Pilot.bundled,
              !trimmed.isEmpty || photo != nil else {return}
        let text=trimmed.isEmpty ? L("请描述这张图片。") : trimmed
        let image=photo != nil, requestedTone=tone, current=thread.id
        guard let input=AIChat.Question(text,context:thread.turns.suffix(2).map(\.question),
                                        language:AppCopy.current,tone:tone,direct:true,image:photo) else {
            error=L("请去掉私人信息、凭据或链接后再发送。");return
        }
        error=nil;lastIssue=nil;focus=false
        sendTask=Task { @MainActor in
            defer { if !Task.isCancelled {sendTask=nil} }
            do {
                let answer=try await AIChat.remote(.question(input),token:nil,pilot:pilot,tone:requestedTone)
                guard !Task.isCancelled,owner==account.session?.username,thread.id==current else {return}
                thread.turns.append(.init(question:text,reply:answer.text,includedImage:image))
                thread.turns=Array(thread.turns.suffix(24));thread.updated=Date()
                list.removeAll {$0.id==thread.id};list.insert(thread,at:0);list=Array(list.prefix(20))
                draft="";photo=nil;persist()
            } catch {
                guard !Task.isCancelled,thread.id==current else {return}
                lastIssue=AIChat.LinkIssue(error)
            }
        }
    }
}


/// This probe is entirely separate from a chat task and never resubmits it.
private struct GeminiConnectionCheck: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @State private var attempt=0
    @State private var result:Result<Int,AIChat.LinkIssue>?
    private var success:Bool { if case .success = result {return true};return false }

    var body:some View {
        NavigationStack {
            VStack(spacing:18) {
                if let result {
                    Image(systemName:success ? "checkmark.circle.fill" : "wifi.exclamationmark")
                        .font(.system(size:36)).foregroundStyle(success ? Color.green : .orange)
                    switch result {
                    case .success(let ms): Text(LF("已连接 AI 服务器，用时 {0} 毫秒。",String(ms))).font(.headline)
                    case .failure(let issue): Text(issue.message).font(.headline)
                    }
                } else {
                    ProgressView().controlSize(.large)
                    Text(L("正在检查 AI 服务器连接…"))
                }
                Text(L("仅检查手机到 Cloudflare 的连接。不发送问题或图片，也不调用 Gemini。"))
                    .font(.subheadline).foregroundStyle(.secondary)
                if result != nil {
                    Button(L("重新检查")) {result=nil;attempt+=1}.buttonStyle(.bordered)
                }
            }.multilineTextAlignment(.center).padding(22)
                .navigationTitle(L("检查 AI 连接"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {ToolbarItem(placement:.confirmationAction) {Button(L("关闭")) {dismiss()}}}
        }.presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
            .task(id:attempt) {
                guard let pilot=AIChat.Pilot.bundled else {result = .failure(.forbidden);return}
                do {
                    let ms=try await AIChat.checkConnection(pilot)
                    if !Task.isCancelled {result = .success(ms)}
                } catch {
                    if !Task.isCancelled {result = .failure(.init(error))}
                }
            }
            .onChange(of:phase) {_,p in if p == .background {dismiss()} }
    }
}
