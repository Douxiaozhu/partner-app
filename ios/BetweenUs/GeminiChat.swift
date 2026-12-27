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
        var provider: String?
    }
    var id = UUID()
    var turns = [Turn]()
    var updated = Date()
    var pinned: Bool?
    var customTitle: String?
    var title: String { customTitle ?? String((turns.first?.question ?? "").prefix(48)).replacingOccurrences(of:"\n",with:" ") }
}

private struct HistoryHit: Identifiable {
    let thread: GeminiThread
    let snippet: String?
    let turnID: UUID?
    var id: UUID { thread.id }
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
    @Environment(\.dynamicTypeSize) private var typeSize
    @FocusState private var focus:Bool
    @State private var list=[GeminiThread]()
    @State private var thread=GeminiThread()
    @State private var draft=""
    @State private var owner:String?
    @State private var storageReady=false
    @State private var panel=false
    @State private var searching=false
    @State private var query=""
    @FocusState private var searchFocus:Bool
    @GestureState(resetTransaction: Transaction(animation:.snappy(duration:0.23))) private var drag:CGFloat=0
    @State private var destination:UUID?
    @State private var jump=UUID()
    @State private var accountSheet=false
    @State private var removing:GeminiThread?
    @State private var renaming:GeminiThread?
    @State private var newTitle=""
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
    private func showHistory(_ open:Bool, search:Bool=false) {
        focus=false
        searchFocus=false
        query=""
        withAnimation(reduce ? nil : .snappy(duration:0.25)) {
            panel=open
            searching=open && search
        }
    }

    private func pageSwipe(width:CGFloat) -> some Gesture {
        DragGesture(minimumDistance:18,coordinateSpace:.global).updating($drag) { value,state,_ in
            let x=value.translation.width
            guard !reduce,abs(x)>1.6*abs(value.translation.height) else {return}
            state=panel ? max(-width,min(0,x)) : min(width,max(0,x))
        }.onEnded { value in
            if AIChat.History.shouldSwitch(showingHistory:panel,x:value.translation.width,
                                           y:value.translation.height,width:width) {
                showHistory(!panel)
            }
        }
    }

    var body:some View {
        GeometryReader { proxy in
            let width=proxy.size.width
            let offset=min(width,max(0,(panel ? width : 0)+drag))
            ZStack {
                paper.ignoresSafeArea()
                if panel || drag>0 {
                    history(width:width)
                        .frame(width:width,height:proxy.size.height)
                        .background(paper)
                        .offset(x:offset-width)
                        .allowsHitTesting(panel)
                        .accessibilityHidden(!panel)
                        .transition(.move(edge:.leading))
                }
                VStack(spacing:0) {
                    VStack(spacing:0) {
                        header(width:width)
                        if thread.turns.isEmpty && !busy { welcome } else { conversation }
                    }
                    .frame(maxWidth:.infinity,maxHeight:.infinity)
                    .contentShape(Rectangle()).simultaneousGesture(pageSwipe(width:width))
                    notices
                    composer.disabled(panel)
                }
                .frame(width:width,height:proxy.size.height)
                .background(paper)
                .offset(x:offset)
                .allowsHitTesting(!panel)
                .accessibilityHidden(panel)
                .zIndex(1)
            }.clipped()
        }
        .toolbar(.hidden,for:.navigationBar)
        .navigationBarBackButtonHidden(true)
        .accessibilityAction(.escape) {if panel {showHistory(false)} else {dismiss()}}
        .privacySensitive()
        .onChange(of:account.session?.username,initial:true) { _,user in
            showHistory(false);removing=nil;renaming=nil;newTitle="";destination=nil
            reset(); owner=user; list=[];storageReady=false
            do {list=try GeminiArchive.load(user); storageReady=true}
            catch {self.error=L("无法读取本机记录。原数据未改动。")}
        }
        .onChange(of:phase) { _,mode in
            if mode == .background {cancel();focus=false;searchFocus=false;query="";searching=false}
        }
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
        .alert(L("重命名"),isPresented:Binding(get:{renaming != nil},set:{if !$0 {renaming=nil}}),presenting:renaming) { item in
            TextField(L("对话名称"),text:$newTitle)
            Button(L("取消"),role:.cancel) {}
            Button(L("完成")) {
                let name=newTitle.trimmingCharacters(in:.whitespacesAndNewlines)
                if !name.isEmpty { change(item) { $0.customTitle=String(name.prefix(48)) } }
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
    @ViewBuilder private var notices:some View {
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
                }.font(.footnote.bold()).controlSize(.regular).buttonStyle(.bordered).frame(minHeight:44)
            }.padding(.horizontal,15).padding(.vertical,5)
                .background(fill,in:RoundedRectangle(cornerRadius:16))
                .padding(.horizontal,14).accessibilityElement(children:.contain)
        }
    }
    private func header(width:CGFloat) -> some View {
        HStack(spacing:0) {
            Button {dismiss()} label:{ Image(systemName:"chevron.left").frame(width:44,height:46) }.accessibilityLabel(L("返回"))
            Button {showHistory(true)} label:{ Image(systemName:"line.3.horizontal").frame(width:44,height:46) }.accessibilityLabel(L("聊天历史")).accessibilityIdentifier("partner.gemini.history")
            Spacer()
            Menu {
                Text("DeepSeek Flash")
                if !thread.turns.isEmpty {Button(L("新对话"),systemImage:"square.and.pencil") {reset()}}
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
                    Text("DeepSeek").font(.headline).lineLimit(1).minimumScaleFactor(0.7)
                    Image(systemName:"chevron.down").font(.caption.bold())
                }.frame(minHeight:44)
            }.disabled(busy)
            Spacer()
            Button {showHistory(true,search:true)} label:{ Image(systemName:"magnifyingglass").frame(width:44,height:46) }
                .accessibilityLabel(L("搜索对话")).accessibilityIdentifier("partner.gemini.search")
            if (!thread.turns.isEmpty || busy) && width >= 370 && typeSize < .xxLarge {
                Button {reset()} label:{ Image(systemName:"square.and.pencil").frame(width:44,height:46) }
                    .accessibilityLabel(L("新对话"))
            }
            Button {accountSheet=true} label:{
                AccountAvatarView(avatar:account.profile?.avatar,side:34).frame(width:44,height:46)
            }.accessibilityLabel(L("账户"))
        }.padding(.horizontal,8).foregroundStyle(.primary)
    }
    private var welcome:some View {
        ScrollView {
            VStack(alignment:.center,spacing:14) {
                Image(systemName:"sparkle").font(.system(size:40))
                    .symbolEffect(.bounce,value:!reduce && focus)
                    .foregroundStyle(LinearGradient(colors:[.blue,.indigo,.pink],startPoint:.bottomLeading,endPoint:.topTrailing))
                    .accessibilityHidden(true)
                Text(name.map { LF("你好，{0}",$0) } ?? L("你好"))
                    .font(.largeTitle.weight(.medium)).lineLimit(2).minimumScaleFactor(0.75)
                    .foregroundStyle(LinearGradient(colors:[.blue,.indigo,Color(red:0.82,green:0.35,blue:0.55)],startPoint:.leading,endPoint:.trailing))
                Text(L("今天想聊点什么？")).font(.title.weight(.medium)).padding(.bottom,14)
                ForEach(Array(AIChat.Question.starters.enumerated()),id:\.offset) { index,key in
                    Button {draft=L(key);focus=true} label: {
                        HStack {
                            Image(systemName:["sun.max","pencil.line","camera"][index]).foregroundStyle(accent)
                            Text(L(key)).font(.subheadline.weight(.medium)).fixedSize(horizontal:false,vertical:true)
                        }.multilineTextAlignment(.leading)
                            .padding(.horizontal,17).padding(.vertical,13)
                            .frame(minHeight:48).background(fill,in:RoundedRectangle(cornerRadius:25))
                            .contentShape(.rect(cornerRadius:25))
                    }.buttonStyle(DiaryTileStyle())
                }
            }.padding(.horizontal,22).frame(maxWidth:.infinity).multilineTextAlignment(.center)
                .padding(.top,focus ? 12 : 62).padding(.bottom,20)
        }.scrollDismissesKeyboard(.immediately)
    }


    private var conversation:some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment:.leading,spacing:22) {
                    ForEach(thread.turns) { item in
                        VStack(alignment:.leading,spacing:20) {
                            question(item.question,image:item.includedImage)
                            HStack(alignment:.top,spacing:12) {
                                Image(systemName:"sparkle").foregroundStyle(accent).font(.title2)
                                VStack(alignment:.leading,spacing:4) {
                                    Text(item.reply).lineSpacing(4).textSelection(.enabled)
                                    Button {UIPasteboard.general.string=item.reply} label:{
                                        Image(systemName:"doc.on.doc").frame(width:44,height:44)
                                    }.accessibilityLabel(L("复制回复")).foregroundStyle(.secondary)
                                }
                            }
                        }.id(item.id)
                    }
                    if busy {
                        question(trimmed.isEmpty ? L("请描述这张图片。") : trimmed,image:photo != nil)
                        HStack {
                            Image(systemName:"sparkles").symbolEffect(.pulse,isActive:!reduce)
                            Text(L("正在回复")).font(.subheadline)
                        }.foregroundStyle(accent).accessibilityElement(children:.combine)
                    }
                    Color.clear.frame(height:2).id("end")
                }.padding(.horizontal,20).padding(.vertical,16)
            }.scrollDismissesKeyboard(.interactively)
                .task(id:jump) {
                    await Task.yield()
                    guard !Task.isCancelled else {return}
                    if let destination {reader.scrollTo(destination,anchor:.top)}
                    else {reader.scrollTo("end",anchor:.bottom)}
                }
                .onChange(of:busy) { _,_ in if destination == nil {reader.scrollTo("end",anchor:.bottom)} }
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
            Text(L("经 Cloudflare 发给 DeepSeek。请勿发送私人内容。"))
                .font(.caption).multilineTextAlignment(.center).foregroundStyle(Color.partnerDetail)
            VStack(alignment:.leading,spacing:6) {
                if let photo, let ui=UIImage(data:photo) {
                    Image(uiImage:ui).resizable().scaledToFill().frame(width:88,height:78)
                        .clipShape(RoundedRectangle(cornerRadius:16))
                        .overlay(alignment:.topTrailing) {
                            Button {self.photo=nil} label:{
                                Image(systemName:"xmark.circle.fill").font(.title2).symbolRenderingMode(.palette)
                                    .foregroundStyle(.white,.black.opacity(0.6)).frame(width:44,height:44).contentShape(.rect)
                            }.accessibilityLabel(L("移除图片")).disabled(busy)
                        }.padding(.leading,6)
                }
                if !busy {
                    TextField(L("问问 DeepSeek"),text:$draft,axis:.vertical).focused($focus)
                        .lineLimit(1...5).frame(minHeight:40).padding(.horizontal,13)
                        .accessibilityIdentifier("partner.gemini.compose")
                }
                HStack {
                    if isReading {ProgressView().frame(width:44,height:44)}
                    else {
                        Button { focus=false;picking=true } label:{
                            Image(systemName:"plus").font(.title2).frame(width:44,height:44)
                        }.accessibilityLabel(L("添加图片")).disabled(busy)
                    }
                    Menu {
                        Picker(L("回复语气"),selection:$tone) {
                            ForEach(AIChat.Tone.allCases,id:\.self) { item in Text(item.title).tag(item) }
                        }
                    } label:{
                        HStack(spacing:6) {
                            Image(systemName:"slider.horizontal.3")
                            if typeSize < .xxLarge { Text(tone.title).lineLimit(1) }
                        }.font(.subheadline.weight(.medium)).padding(.horizontal,10)
                            .frame(minWidth:44,minHeight:44).background(paper,in:Capsule())
                    }.disabled(busy).accessibilityLabel(L("回复语气")).accessibilityValue(tone.title)
                    Spacer(minLength:0)
                    if draft.count>1000 {Text("\(draft.count) / 1200").font(.caption2).foregroundStyle(.secondary)}
                    Button { if busy {cancel()} else {send()} } label:{
                        Image(systemName:busy ? "stop.fill" : "arrow.up").font(.body.bold())
                            .frame(width:44,height:44).background(!busy && (isReading || (trimmed.isEmpty && photo == nil)) ? Color.secondary.opacity(0.38) : accent,in:Circle())
                            .foregroundStyle(dark ? .black : .white)
                    }.accessibilityLabel(busy ? L("停止") : L("发送"))
                        .accessibilityIdentifier("partner.gemini.send")
                        .disabled(!busy && (isReading || (trimmed.isEmpty && photo == nil)))
                }
            }.padding(11).background(fill,in:RoundedRectangle(cornerRadius:29))
        }.padding(.horizontal,14).padding(.bottom,8).foregroundStyle(.primary)
    }
    private var matches:[HistoryHit] {
        let term=query.trimmingCharacters(in:.whitespacesAndNewlines)
        return list.sorted { $0.pinned == true && $1.pinned != true }.compactMap { item in
            if term.isEmpty || (item.customTitle?.localizedCaseInsensitiveContains(term) == true) {return HistoryHit(thread:item,snippet:nil,turnID:nil)}
            for turn in item.turns.reversed() {
                if let text=AIChat.History.snippet(in:turn.question,matching:term)
                    ?? AIChat.History.snippet(in:turn.reply,matching:term) {
                    return HistoryHit(thread:item,snippet:text,turnID:turn.id)
                }
            }
            return nil
        }
    }

    private var historyHeader:some View {
        HStack(spacing:6) {
            if searching {
                HStack(spacing:10) {
                    Image(systemName:"magnifyingglass").foregroundStyle(.secondary)
                    TextField(L("搜索问题和回复"),text:$query)
                        .accessibilityIdentifier("partner.history.query")
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .focused($searchFocus).submitLabel(.search)
                        .onSubmit {searchFocus=false}
                        .task {
                            if !reduce {try? await Task.sleep(for:.milliseconds(245))}
                            if !Task.isCancelled,searching,panel {searchFocus=true}
                        }
                    if !query.isEmpty {
                        Button {query="";searchFocus=true} label:{Image(systemName:"xmark.circle.fill").foregroundStyle(.secondary)}
                            .accessibilityLabel(L("清除搜索"))
                    }
                }.padding(.horizontal,15).frame(minHeight:46).background(fill,in:Capsule())
                Button(L("取消")) {query="";searchFocus=false;searching=false}
                    .foregroundStyle(accent).padding(.horizontal,6).frame(minHeight:44)
            } else {
                Button {showHistory(false)} label:{Image(systemName:"arrow.right").frame(width:44,height:44)}
                    .accessibilityLabel(L("返回对话")).accessibilityIdentifier("partner.history.return")
                Text(L("聊天历史")).font(.title2.weight(.semibold))
                Spacer()
                Button {searching=true} label:{Image(systemName:"magnifyingglass").font(.title3).frame(width:44,height:44)}
                    .accessibilityLabel(L("搜索对话")).accessibilityIdentifier("partner.history.search")
            }
        }.padding(.horizontal,14).padding(.vertical,7)
    }

    private func history(width:CGFloat) -> some View {
        let results=matches
        let filtering = !query.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty
        return VStack(spacing:0) {
            historyHeader
            ScrollView {
                LazyVStack(alignment:.leading,spacing:4) {
                    if !searching {
                        Button { reset();showHistory(false) } label: {
                            Label(L("新对话"),systemImage:"square.and.pencil")
                                .font(.headline).foregroundStyle(accent).padding(.horizontal,18).padding(.vertical,15)
                                .frame(maxWidth:.infinity,alignment:.leading).background(fill,in:Capsule())
                        }.padding(.vertical,10)
                    }
                    if results.isEmpty {
                        VStack(spacing:12) {
                            Image(systemName:filtering ? "magnifyingglass" : "bubble.left.and.bubble.right")
                                .font(.system(size:31,weight:.medium)).foregroundStyle(accent)
                                .frame(width:76,height:76).background(fill,in:Circle())
                            Text(L(filtering ? "没有找到匹配的对话" : "还没有对话")).font(.title3.weight(.medium))
                            Text(L(filtering ? "换个关键词试试" : "发出问题并收到回复后，对话会出现在这里。"))
                                .font(.subheadline).foregroundStyle(.secondary)
                        }.multilineTextAlignment(.center).frame(maxWidth:.infinity)
                            .padding(.horizontal).padding(.vertical,64)
                    } else {
                        Text(L(filtering ? "搜索结果" : "最近的对话")).font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary).padding(.leading,12).padding(.vertical,12)
                        ForEach(results) { hit in historyRow(hit) }
                    }
                    if !searching {
                        Text(L("本机保留最近 20 段对话，每段最多 24 轮，不保存图片。"))
                            .font(.caption).foregroundStyle(.secondary).padding(.horizontal,12).padding(.vertical,22)
                    }
                }.padding(.horizontal,16).frame(maxWidth:.infinity,alignment:.leading)
            }.scrollDismissesKeyboard(.interactively)
                .contentShape(Rectangle()).simultaneousGesture(pageSwipe(width:width))
        }.buttonStyle(.plain).accessibilityElement(children:.contain)
            .accessibilityIdentifier("partner.history.page")
    }

    private func historyRow(_ hit:HistoryHit) -> some View {
        let item=hit.thread
        let active=item.id==thread.id
        return HStack(spacing:1) {
            Button {
                if !active {reset();thread=item}
                destination=hit.turnID;jump=UUID()
                showHistory(false)
            } label: {
                HStack(spacing:14) {
                    Image(systemName:item.pinned == true ? "pin.fill" : active ? "bubble.left.fill" : "bubble.left")
                        .foregroundStyle(active ? accent : .secondary)
                    VStack(alignment:.leading,spacing:5) {
                        Text(item.title).font(.body.weight(.medium)).lineLimit(1)
                        if let snippet=hit.snippet {
                            Text(snippet).font(.subheadline).lineLimit(2).foregroundStyle(.secondary)
                        } else {
                            Text(item.updated,style:.date).foregroundStyle(.secondary).font(.caption)
                        }
                    }
                }.padding(12).frame(maxWidth:.infinity,alignment:.leading).contentShape(Rectangle())
            }
            .contextMenu { historyActions(item) }
            Menu {
                historyActions(item)
            } label:{
                Image(systemName:"ellipsis").frame(width:44,height:48).foregroundStyle(.secondary)
            }.accessibilityLabel(L("选项"))
        }.background(active ? accent.opacity(0.10) : .clear,in:RoundedRectangle(cornerRadius:18))
    }

    @ViewBuilder private func historyActions(_ item:GeminiThread) -> some View {
        Button(L(item.pinned == true ? "取消置顶":"置顶"),systemImage:item.pinned == true ? "pin.slash":"pin") {
            change(item) { $0.pinned = item.pinned != true }
        }
        Button(L("重命名"),systemImage:"pencil") { newTitle=item.title;renaming=item }
        Button(L("删除"),systemImage:"trash",role:.destructive) {removing=item}
    }
    private func change(_ item:GeminiThread, update:(inout GeminiThread)->Void) {
        guard owner == account.session?.username,let index=list.firstIndex(where:{$0.id==item.id}) else {return}
        update(&list[index])
        if item.id==thread.id {thread=list[index]}
        persist()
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
        cancel();destination=nil;thread=GeminiThread();error=nil;lastIssue=nil;showConnection=false;draft="";photo=nil;selected=nil;isReading=false;focus=false
    }
    private func send() {
        guard !busy,!isReading,owner==account.session?.username,let pilot=AIChat.Pilot.bundled,
              !trimmed.isEmpty || photo != nil else {return}
        let text=trimmed.isEmpty ? L("请描述这张图片。") : trimmed
        let image=photo != nil, requestedTone=tone, current=thread.id
        guard let input=AIChat.Question(text,context:thread.turns.suffix(2).filter { $0.provider == "deepseek" }.map(\.question),
                                        language:AppCopy.current,tone:tone,direct:true,image:photo) else {
            error=L("请去掉私人信息、凭据或链接后再发送。");return
        }
        error=nil;lastIssue=nil;focus=false
        destination=nil
        sendTask=Task { @MainActor in
            defer { if !Task.isCancelled {sendTask=nil} }
            do {
                let answer=try await AIChat.remote(.question(input),token:nil,pilot:pilot,tone:requestedTone)
                guard !Task.isCancelled,owner==account.session?.username,thread.id==current else {return}
                thread.turns.append(.init(question:text,reply:answer.text,includedImage:image,provider:answer.live ? "deepseek":"mock"))
                thread.turns=Array(thread.turns.suffix(24));thread.updated=Date()
                list.removeAll {$0.id==thread.id};list.insert(thread,at:0);list=Array(list.prefix(20))
                draft="";photo=nil;jump=UUID();persist()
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
                Text(L("仅检查手机到 Cloudflare 的连接。不发送问题或图片，也不调用 DeepSeek。"))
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
