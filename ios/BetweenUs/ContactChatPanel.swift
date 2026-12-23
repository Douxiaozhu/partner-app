import SwiftUI
import UIKit
import MapKit
import PhotosUI
import AVFoundation

/// Paired chat with encrypted on-device history and foreground catch-up.
struct ContactChatPanel: View {
    let client: ContactChat.Client
    let selfID: String
    let draftMemory: ContactChat.ComposerMemory
    let composerLease: ContactChat.ComposerMemory.Lease
    let media: ChatMediaTransport?
    let generation: UUID?
    let authorizeMedia: @MainActor () -> Bool
    let authorized: @MainActor () -> Bool
    let reconnect: @MainActor () -> Void
    let invalidated: (Int, String) -> Void
    @Environment(\.scenePhase) private var phase
    @State private var messages:[ContactChat.Message]=[]
    @State private var cursor:Int64=0
    @State private var shownCount=ContactChat.ConversationViewport.batchSize
    @State private var hydrated=false
    @State private var shouldKeepBottom=true
    private typealias Sending = ContactChat.ComposerMemory.Sending
    private var composerSnapshot: ContactChat.ComposerMemory.Snapshot { draftMemory.read(composerLease) }
    private var draft: String { composerSnapshot.draft }
    private var replyTo: ContactChat.Message? { composerSnapshot.quote }
    private var pending: Sending? { composerSnapshot.pending }
    private var busy: Bool { composerSnapshot.busy }
    private var draftBinding: Binding<String> {
        Binding(get: { draft }, set: { draftMemory.edit($0, in: composerLease) })
    }
    private struct Confirmed: Identifiable {
        let id:String
        let text:String
        let seq:Int64
    }
    @State private var confirmed:[Confirmed]=[]
    @State private var pendingRefresh = false
    @State private var pollDelay:Task<Void,Error>?
    @State private var error=""
    @State private var reconnecting=false
    @State private var viewID:UUID?
    @State private var pollID:UUID?
    @State private var readOperation:UUID?
    @State private var lastReadRequest:ContinuousClock.Instant?
    @State private var visibleRows:Set<Int64>=[]
    @State private var pendingSeen:Set<Int64>=[]
    @State private var recordedSeen:Set<Int64>=[]
    @State private var readByPeer:Set<Int64>=[]
    @FocusState private var typing:Bool

    @Environment(\.colorScheme) private var scheme
    @Environment(\.calendar) private var calendar
    @Environment(\.locale) private var locale
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showSearch = false
    @State private var query = ""
    @State private var rememberedViewport: ContactChat.ConversationViewport?
    @State private var stableViewport: ContactChat.ConversationViewport?
    @State private var restoreAnchor: Int64?
    @State private var jumpTo: Int64?
    @State private var showLocationPicker = false
    @State private var selectedLocation: MapPlaceChoice?
    @State private var confirmLocation = false
    @State private var mapOpenFailed = false
    @State private var locationSession: UUID?
    @State private var mediaCaps: ChatMediaCodec.Capabilities?
    @State private var capFinished=false
    @State private var mediaCache=ChatMediaCodec.Cache()
    @State private var mediaDraft: ChatMediaCodec.Draft?
    @State private var mediaWire: ContactChat.Pending?
    @State private var mediaSession: String?
    @State private var mediaPermit: ChatMediaCodec.UploadPermit?
    @State private var mediaCommitting=false
    @State private var mediaChecked=false
    @State private var mediaSubmitted=false
    @State private var uploading=false
    @State private var mediaRetry=ContactChat.DeliveryRetry()
    @State private var mediaWork: UUID?
    @State private var mediaTask: Task<Void,Never>?
    @State private var albumOpen=false
    @State private var selectedPhotos:[PhotosPickerItem]=[]
    @State private var cameraOpen=false
    @State private var cameraPin: UUID?
    @State private var gallery: ChatMediaGallery.Selection?
    @State private var voice=ChatVoiceSession()
    @State private var quoteUnavailable=false
    @State private var dismissedPreview:URL?
    @State private var richPreview:ContactChat.LinkCard?
    @State private var linkJob:Task<Void,Never>?
    @State private var linkRun:UUID?
    @Environment(\.openURL) private var openURL

    private var outgoing: Color { scheme == .dark ? Color(red: 0.13, green: 0.30, blue: 0.24) : Color(red: 0.85, green: 0.96, blue: 0.82) }
    private var incoming: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    private var chatBackground: Color { Color(uiColor: .systemGroupedBackground) }
    private var needsJumpButton: Bool {
        guard let last = messages.last else { return false }
        return !visibleRows.isEmpty && !visibleRows.contains(last.seq)
    }
    private var followsLatest: Bool {
        guard let last = messages.last else { return true }
        return visibleRows.contains(last.seq) || (visibleRows.isEmpty && shouldKeepBottom)
    }
    private var chattingUnobscured: Bool {
        phase == .active && !showSearch && !showLocationPicker && !confirmLocation && !mapOpenFailed
            && !albumOpen && !cameraOpen && gallery==nil
    }
    private var canSend: Bool {
        hydrated && !busy && pending == nil && mediaWork==nil && voice.state != .recording && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && outgoingBytes <= ContactChat.messageByteLimit
    }
    private var outgoingBytes:Int {
        ContactChat.messageBytes(ContactChat.QuoteText.compose(wireDraft,quoting:replyTo.map{displayText($0.text)}))
    }

    var body: some View {
        conversation
        .safeAreaInset(edge:.bottom,spacing:0) { composer }
        .background(chatBackground)
        .overlay { if phase != .active { chatBackground.ignoresSafeArea() } }
        .accessibilityHidden(phase != .active)
        .allowsHitTesting(phase == .active)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(L("搜索聊天记录"), systemImage: "magnifyingglass") {
                    typing = false; showSearch = true
                }.labelStyle(.iconOnly).disabled(messages.isEmpty)
                    .accessibilityIdentifier("partner.chat.search")
            }
        }
        .sheet(isPresented: $showSearch) { searchSheet }
        .photosPicker(isPresented:$albumOpen,selection:$selectedPhotos,maxSelectionCount:mediaCaps?.maxPhotos ?? 1,
                      selectionBehavior:.ordered,matching:.images,preferredItemEncoding:.current)
        .onChange(of:selectedPhotos) { _,items in
            guard !items.isEmpty else {return}
            selectedPhotos=[]
            importChatPhotos(items)
        }
        .fullScreenCover(isPresented:$cameraOpen,onDismiss:{cameraPin=nil}) {
            GiftCamera { result in
                let pin=cameraPin
                cameraOpen=false
                guard let pin,mediaAllowed(pin) else {return}
                switch result {
                case .cancelled: break
                case .failed: error="无法读取拍摄的照片。"
                case .photo(let image): importChatCapture(image,pin:pin)
                }
            }.ignoresSafeArea()
        }
        .fullScreenCover(item:$gallery) { selection in
            if let media {
                ChatMediaGallery(selection:selection,transport:media,cache:mediaCache,
                                 authorized:{mediaAllowed(selection.pin) && authorized()})
            }
        }
        .onReceive(NotificationCenter.default.publisher(for:AVAudioSession.interruptionNotification)) { _ in
            voice.cancel()
        }
        .onChange(of:voice.failed) { _,failed in if failed {error="无法完成语音录制。"} }
        .task(id:phase == .active && viewID != nil ? generation : nil) {
            guard let id=viewID,phase == .active,authorized() else {return}
            requestRefresh()
            await loadCapabilities(id)
            await restoreMedia(id)
        }

        .sheet(isPresented: $showLocationPicker, onDismiss: confirmSelectedLocation) {
            MapSearchPicker { choice in
                guard viewID == locationSession, phase == .active, choice.valid else { return }
                selectedLocation = choice
            }
        }
        .alert(L("发送位置"), isPresented: $confirmLocation, presenting: selectedLocation) { choice in
            Button(L("发送")) {
                guard locationSession == viewID,
                      let payload = ContactChat.LocationText.compose(latitude: choice.latitude,
                          longitude: choice.longitude, name: choice.name) else { return }
                selectedLocation = nil
                sendPayload(payload, quoted:nil, clearsDraft:false)
            }
            Button(L("取消"), role: .cancel) { selectedLocation = nil }
        } message: { choice in
            Text(choice.name + "\n" + L("对方将能查看这个位置，位置会保留在聊天记录中。"))
        }
        .alert(L("原消息不在当前聊天记录中，或有多条内容相同。"),isPresented:$quoteUnavailable) {
            Button(L("关闭"),role:.cancel) {}
        }
        .alert(L("无法打开地图"), isPresented: $mapOpenFailed) {
            Button(L("关闭"), role: .cancel) {}
        }
        .onChange(of: chattingUnobscured) { _, visible in
            guard visible,let id=viewID else {return}
            queueVisible()
            Task {await receipts(id)}
        }
        .onChange(of:draft) { _,text in
            if richPreview?.url != text.trimmingCharacters(in:.whitespacesAndNewlines) {richPreview=nil}
            if linkRun != nil {cancelLinkPreview()}
        }
        .onAppear {
            guard viewID==nil else {return}
            let view=UUID()
            viewID=view
            draftMemory.opened(view,in:composerLease)
            let resume=draftMemory.presentation(for:composerLease)
            query=resume.search
            rememberedViewport=resume.viewport
        }
        .onDisappear {
            guard !cameraOpen,gallery==nil,!albumOpen else {return}
            rememberPosition()
            if let viewID {draftMemory.closed(viewID)}
            viewID=nil
            clearPresentation()
        }
        .onChange(of:phase){_,current in
            if current != .active {
                pollDelay?.cancel()
                if voice.state == .recording {voice.cancel()}
                else {voice.stopPlayer()}
            }
            if current == .background {rememberPosition();resetMedia(keepCapabilities:true);cancelLinkPreview();richPreview=nil}
        }
        .task(id:visibleRows) {
            guard let id=viewID, chattingUnobscured else {return}
            try? await Task.sleep(for:.milliseconds(450))
            guard !Task.isCancelled,chattingUnobscured,viewID==id else {return}
            queueVisible()
            await receipts(id)
        }
        .task(id: phase == .active ? viewID : nil) {
            guard phase == .active, let id=viewID else {return}
            let saved = await ContactChat.HistoryDisk.shared.read(client.scope)
            guard !Task.isCancelled, viewID == id, phase == .active else { return }
            if !hydrated || saved.cursor > cursor {
                if !hydrated, let rememberedViewport {
                    let next=rememberedViewport.fitting(saved.messages)
                    shownCount=next.revealedCount
                    restoreAnchor=next.anchor
                    stableViewport=saved.messages.isEmpty ? nil : next
                    shouldKeepBottom=next.anchor==nil
                    self.rememberedViewport=nil
                }
                acceptHistory(saved)
            }
            while !Task.isCancelled,viewID==id,phase == .active {
                pendingRefresh=false
                let more=authorized() ? await refresh(id) : false
                if !more,authorized() { Task { await receipts(id) } }
                if pendingRefresh {continue}
                let delay=Task { try await Task.sleep(for:more ? .milliseconds(30) : .seconds(5)) }
                pollDelay=delay
                _ = await withTaskCancellationHandler(operation:{await delay.result},onCancel:{delay.cancel()})
            }
        }
    }

    private var conversation: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 8) {
                    if messages.count > shownCount {
                        Button(L("查看更早的消息")) {
                            let first = messages.suffix(shownCount).first?.seq
                            shouldKeepBottom = false
                            shownCount += ContactChat.ConversationViewport.batchSize
                            if let first { restoreAnchor = first }
                        }
                        .font(.footnote.weight(.semibold))
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.regular)
                        .padding(.bottom, 4)
                    }
                    ForEach(visibleMessages, id: \.message.seq) { row in
                        VStack(spacing: 7) {
                            if ContactChat.startsTimeGroup(row.message.sent,after:row.previous,calendar:calendar) {
                                timeGroup(row.message.sent)
                            }
                            bubble(row.message)
                        }.id(row.message.seq)
                    }
                    ForEach(confirmed) { item in statusBubble(item.text,caption:"已发送") }
                    if let pending {
                        statusBubble(pending.text,caption:busy ? "发送中…" : "未确认发送")
                    }
                    Color.clear.frame(height:1).id("live-chat-edge").accessibilityHidden(true)
                    if hydrated && messages.isEmpty && pending == nil && confirmed.isEmpty {
                        ContentUnavailableView(L("还没有消息"), systemImage: "bubble.left.and.bubble.right")
                    } else if !hydrated {
                        ProgressView().padding(.vertical, 26)
                    }
                }.scrollTargetLayout().padding(.horizontal, 13).padding(.vertical, 15)
            }
            .defaultScrollAnchor(.bottom)
            .contentShape(Rectangle())
            .simultaneousGesture(TapGesture().onEnded { typing = false })
            .scrollDismissesKeyboard(.interactively)
            .overlay(alignment: .bottomTrailing) {
                if needsJumpButton {
                    Button(L("回到最新消息"), systemImage: "chevron.down") {
                        shouldKeepBottom = true
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
                            proxy.scrollTo("live-chat-edge", anchor: .bottom)
                        }
                    }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.circle)
                    .controlSize(.large)
                    .padding(10)
                    .accessibilityIdentifier("partner.chat.latest")
                }
            }
            .onScrollTargetVisibilityChange(idType:Int64.self,threshold:0.20) { rows in
                let current=Set(rows)
                guard current != visibleRows else {return}
                visibleRows=current
                if restoreAnchor==nil, let viewport=ContactChat.ConversationViewport.capture(
                    messages:messages,visible:visibleRows,revealedCount:shownCount) { stableViewport=viewport }
            }
            .onChange(of: messages.last?.seq) { old, last in
                guard restoreAnchor==nil else {return}
                if let last, old == nil || (shouldKeepBottom && visibleRows.isEmpty)
                            || old.map(visibleRows.contains) == true || messages.last?.sender == selfID {
                    proxy.scrollTo(last, anchor: .bottom)
                }
            }
            .onChange(of: pending?.wire.id) { _, value in
                if value != nil { proxy.scrollTo("live-chat-edge",anchor:.bottom) }
            }
            .onChange(of: typing) { _, value in
                if value && followsLatest && restoreAnchor == nil {
                    proxy.scrollTo("live-chat-edge",anchor:.bottom)
                }
            }
            .task(id: restoreAnchor) {
                guard let seq=restoreAnchor else {return}
                await Task.yield()
                guard !Task.isCancelled,restoreAnchor==seq,viewID != nil else {return}
                proxy.scrollTo(seq,anchor:.top)
                await Task.yield()
                if restoreAnchor==seq { restoreAnchor=nil }
            }
            .task(id: jumpTo) {
                guard let id = jumpTo else { return }
                await Task.yield()
                guard !Task.isCancelled, jumpTo == id else { return }
                proxy.scrollTo(id, anchor: .center)
                jumpTo = nil
            }
        }
    }

    private struct ConversationRow {
        let message:ContactChat.Message
        let previous:Int64?
    }

    private var visibleMessages:[ConversationRow] {
        messages.indices.suffix(shownCount).map { index in
            ConversationRow(message:messages[index],previous:index>0 ? messages[index-1].sent : nil)
        }
    }

    private func statusBubble(_ message:String,caption:String) -> some View {
        let body=ContactChat.QuoteText.split(message).body
        return VStack(alignment:.trailing,spacing:4) {
            Text(displayText(body))
            Text(L(caption)).font(.caption2).foregroundStyle(.secondary)
        }.padding(.horizontal,11).padding(.vertical,8).background(outgoing,in:.rect(cornerRadius:13))
            .frame(maxWidth:.infinity,alignment:.trailing)
    }

    private var composer: some View {
        VStack(spacing: 7) {
            mediaDraftControls
            if outgoingBytes >= 3_650, !draft.isEmpty {
                Text("\(outgoingBytes) / \(ContactChat.messageByteLimit) B")
                    .font(.caption2).foregroundStyle(outgoingBytes > ContactChat.messageByteLimit ? Color.red : Color.secondary)
                    .frame(maxWidth:.infinity,alignment:.trailing)
            }
            if !error.isEmpty || reconnecting || generation==nil {
                Text(L(error.isEmpty ? "连接不稳定，稍后重试。" : error))
                    .font(.footnote).foregroundStyle(.secondary).frame(maxWidth:.infinity,alignment:.leading)
            }
            if composerSnapshot.storageFailed {
                Text(L("无法更新本机的待发消息。请在退出前核对发送状态。"))
                    .font(.footnote).foregroundStyle(.orange).frame(maxWidth:.infinity,alignment:.leading)
            }
            if pending != nil && !busy {
                HStack {
                    Text(L("重试不会重复发送。")).font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button(L("重试")) { if let pending { transmit(pending) } }.font(.footnote.weight(.semibold))
                    Button(L("放弃"), role:.cancel) {
                        draftMemory.abandonPending(in:composerLease)
                        if pending == nil {error="已停止重试。若对方已经收到，不会撤回该消息。"}
                    }.font(.footnote)
                }
            }
            if let preview=ContactChat.WebLink.first(in:draft),preview.url != dismissedPreview {
                VStack(alignment:.leading,spacing:4) {
                    HStack(alignment:.top,spacing:8) {
                        if let richPreview,richPreview.url==preview.raw {
                            richLinkLabel(richPreview,link:preview)
                        } else {
                            linkLabel(preview)
                        }
                        Spacer(minLength:5)
                        Button(L("关闭链接预览"),systemImage:"xmark") {
                            dismissedPreview=preview.url;richPreview=nil;cancelLinkPreview()
                        }.labelStyle(.iconOnly).frame(width:44,height:44)
                    }
                    if let working=linkRun {
                        ProgressView(L("正在生成链接预览…")).font(.caption).id(working)
                    } else if richPreview==nil,preview.raw==draft.trimmingCharacters(in:.whitespacesAndNewlines),
                              ContactChat.LinkCard.mayPreview(preview) {
                        Button(L("生成预览")) {prepareLinkPreview(preview)}.font(.caption.weight(.medium))
                    }
                }.padding(8).background(.quaternary.opacity(0.37),in:.rect(cornerRadius:12))
            }
            if let replyTo {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("引用消息")).font(.caption.weight(.semibold))
                        Text(ContactChat.QuoteText.excerpt(displayText(replyTo.text))).font(.footnote)
                            .foregroundStyle(.secondary).lineLimit(2)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Button(L("取消引用"), systemImage: "xmark") { draftMemory.quote(nil, in: composerLease) }
                        .font(.footnote).labelStyle(.iconOnly).frame(width:44,height:44)
                        .contentShape(Rectangle()).disabled(pending != nil)
                }.padding(8).background(.quaternary.opacity(0.45), in: .rect(cornerRadius: 12))
            }
            HStack(alignment:.bottom,spacing:9) {
                attachmentMenu
                messageInput.layoutPriority(1)
                composerAccessories
            }
        }.padding(.horizontal, 12).padding(.top, 8).padding(.bottom, 5)
            .background(.bar)
            .overlay(alignment: .top) { Divider() }
    }

    private var attachmentMenu: some View {
        Menu {
            if mediaCaps != nil {
                Button(L("从相册选图"),systemImage:"photo.on.rectangle") {
                    typing=false
                    voice.stopPlayer()
                    albumOpen=true
                }.disabled(!canStartMedia)
            }
            Button(L("位置"),systemImage:"mappin.and.ellipse") {
                typing=false
                locationSession=viewID
                showLocationPicker=true
            }
        } label: {
            Image(systemName:"plus").font(.system(size:19,weight:.medium))
                .frame(width:44,height:44)
                .background(.quaternary,in:Circle())
        }
        .disabled(!hydrated || busy || pending != nil || showSearch || mediaWork != nil || voice.state == .recording)
        .accessibilityLabel(L("添加附件"))
        .accessibilityIdentifier("partner.chat.attachments")
    }

    private var messageInput: some View {
        TextField(L("输入消息"),text:draftBinding,axis:.vertical)
            .lineLimit(1...5)
            .focused($typing)
            .padding(.horizontal,14).padding(.vertical,9)
            .frame(minHeight:44)
            .background(Color(uiColor:.secondarySystemGroupedBackground),in:.rect(cornerRadius:20))
            .overlay { RoundedRectangle(cornerRadius:20).strokeBorder(.quaternary) }
            .accessibilityIdentifier("partner.chat.composer")
    }

    private var composerAccessories: some View {
        let showMediaControls = mediaCaps != nil && !busy &&
            (voice.state == .recording || draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        return HStack(spacing: 6) {
            if showMediaControls {
                Button(action: openChatCamera) {
                    Image(systemName: "camera").frame(width: 44, height: 44)
                }.buttonStyle(.plain).accessibilityLabel(L("拍照")).disabled(!canStartMedia)
                Button(action: startVoice) {
                    Image(systemName: "mic").frame(width: 44, height: 44)
                }.buttonStyle(.plain).accessibilityLabel(L("录制语音")).disabled(!canStartMedia)
            } else {
                Button(action: send) {
                    Group {
                        if busy { ProgressView().tint(.white) }
                        else { Image(systemName: "arrow.up").font(.system(size: 17, weight: .bold)) }
                    }
                    .frame(width: 44, height: 44)
                    .foregroundStyle(.white)
                    .background(canSend ? Color.accentColor : Color.secondary.opacity(0.34), in: Circle())
                }
                .buttonStyle(.plain).disabled(!canSend).accessibilityLabel(L("发送"))
                .accessibilityIdentifier("partner.chat.send")
            }
        }
    }


    private var canStartMedia:Bool {
        mediaChecked && mediaCaps != nil && authorizeMedia() && hydrated && !busy && pending==nil
            && mediaWork==nil && mediaDraft==nil && voice.state == .idle
    }

    @ViewBuilder private var mediaDraftControls:some View {
        if mediaWork != nil {
            HStack {
                ProgressView(L("正在处理聊天附件…"))
                Spacer()
                Button(L("取消"),role:.cancel) {cancelSubmittedMedia()}.disabled(mediaCommitting)
            }.font(.footnote)
        } else if let mediaDraft {
            HStack {
                Text(mediaDraft.manifest.type == .photos
                     ? LF("待发送 {0} 张照片","\(mediaDraft.manifest.items.count)") : L("待发送语音"))
                Spacer()
                Button(L("取消"),role:.cancel) {cancelSubmittedMedia()}
                Button(L("发送")) {uploadMedia(mediaDraft)}.disabled(busy || pending != nil)
            }.font(.footnote)
        } else if voice.state == .recording {
            HStack {
                Image(systemName:"record.circle").foregroundStyle(.red)
                Text(L("正在录制语音…"))
                Text("\(voice.seconds) s").monospacedDigit()
                Spacer()
                Button(L("取消"),role:.cancel) {voice.cancel()}
                Button(L("停止录制")) {voice.stop()}
            }.font(.footnote)
        } else if case .preview(let ms)=voice.state {
            HStack {
                Button(L(voice.playing=="preview" ? "停止播放" : "试听语音"),systemImage:voice.playing=="preview" ? "stop.fill" : "play.fill") {
                    do { try voice.preview() } catch { self.error="无法播放语音。" }
                }
                Text(voiceDuration(ms)).monospacedDigit()
                Spacer()
                Button(L("取消"),role:.cancel) {voice.cancel()}
                Button(L("发送")) {prepareVoice(ms)}.disabled(busy || pending != nil)
            }.font(.footnote)
        }
    }

    private func displayText(_ text:String) -> String {
        let body=ContactChat.QuoteText.split(text).body
        if let manifest=ChatMediaCodec.Manifest.parse(body) {
            return manifest.type == .photos ? LF("{0} 张照片","\(manifest.items.count)") : L("语音消息")
        }
        if let card=ContactChat.LinkCard.parse(body) { return card.url }
        if let location=ContactChat.LocationText.summary(body) {
            return location=="位置" ? L(location) : location
        }
        return text
    }

    @ViewBuilder private func mediaBubble(_ manifest:ChatMediaCodec.Manifest,item:ContactChat.Message) -> some View {
        if let transport=media,mediaCaps != nil,let pin=viewID,authorizeMedia() {
            if manifest.type == .photos {
                ChatMediaPhotoStack(items:manifest.items,sender:item.sender,transport:transport,cache:mediaCache,
                                    generation:generation,authorized:{mediaAllowed(pin) && authorized()}) { selected in
                    guard mediaAllowed(pin) else {return}
                    typing=false
                    voice.stopPlayer()
                    gallery = .init(id:item.id,pin:pin,items:manifest.items,first:selected,sender:item.sender)
                }
            } else if let asset=manifest.items.first,let duration=manifest.durationMs {
                Button {
                    if voice.playing==item.id { voice.stopPlayer();return }
                    beginMediaWork(pin:pin) { run in
                        guard authorized() else {throw URLError(.notConnectedToInternet)}
                        let clear=try await transport.read(asset,sender:item.sender,cache:mediaCache)
                        guard mediaAllowed(pin,run:run),authorized() else {return}
                        try voice.play(clear,id:item.id,advertised:duration)
                    }
                } label: {
                    Label(voiceDuration(duration),systemImage:voice.playing==item.id ? "stop.circle.fill" : "play.circle.fill")
                        .frame(minWidth:92,minHeight:44,alignment:.leading)
                }.buttonStyle(.plain)
                    .disabled(mediaWork != nil || voice.state == .recording)
                    .accessibilityLabel(L(voice.playing==item.id ? "停止播放" : "播放语音"))
            }
        } else {
            Label(displayText(item.text),systemImage:manifest.type == .photos ? "photo.on.rectangle" : "waveform")
                .foregroundStyle(.secondary)
        }
    }

    private func voiceDuration(_ ms:Int) -> String { String(format:"%d:%02d",ms/60_000,(ms/1_000)%60) }

    private func loadCapabilities(_ id:UUID) async {
        guard !capFinished,let media else {return}
        var delay=5
        while mediaAllowed(id),authorized() {
            do {
                let value=try await media.capabilities()
                guard mediaAllowed(id),authorized() else {return}
                mediaCaps=value;capFinished=true
                return
            } catch let failure as ChatMediaTransport.Problem {
                guard mediaAllowed(id),authorized() else {return}
                if failure.invalidatesScope {handle(ContactChat.Failure.rejected(failure.status,failure.code))}
                if failure.status==404 {capFinished=true}
                guard failure.gatewayLost || failure.status==429 else {return}
                do {try await Task.sleep(for:.seconds(failure.status==429 ? 70 : delay))} catch {return}
                delay=min(60,delay*2)
            } catch {
                guard ContactChat.transient(error) else {return}
                do {try await Task.sleep(for:.seconds(delay))} catch {return}
                delay=min(60,delay*2)
            }
        }
    }

    private func mediaAllowed(_ pin:UUID,run:UUID?=nil) -> Bool {
        !Task.isCancelled && viewID==pin && authorizeMedia()
            && UIApplication.shared.applicationState == .active && (run==nil || mediaWork==run)
    }

    private func waitForForeground(_ pin:UUID,run:UUID) async -> Bool {
        // Camera/mic prompts can call back just before UIKit reports .active again.
        for _ in 0..<12 {
            if mediaAllowed(pin,run:run) {return true}
            guard !Task.isCancelled,viewID==pin,authorizeMedia(),mediaWork==run else {return false}
            do { try await Task.sleep(for:.milliseconds(50)) } catch {return false}
        }
        return false
    }

    private func beginMediaWork(pin:UUID,operation:@escaping @MainActor (UUID) async throws -> Void) {
        guard mediaAllowed(pin),mediaWork==nil else {return}
        let run=UUID()
        mediaWork=run;error=""
        mediaTask=Task { @MainActor in
            defer { if mediaWork==run {mediaWork=nil;mediaTask=nil} }
            do {try await operation(run)}
            catch {
                guard mediaAllowed(pin,run:run) else {return}
                if let issue=error as? ChatMediaTransport.Problem {
                    if issue.invalidatesScope {
                        handle(ContactChat.Failure.rejected(issue.status,issue.code))
                    } else if issue.status==404 || issue.status==410 {
                        self.error="这条聊天附件已过期或暂不可用。"
                    } else if issue.status==429 {
                        self.error="附件发送或读取过于频繁，请稍后再试。"
                    } else {
                        self.error="无法处理聊天附件，请重试。"
                    }
                } else if error as? ChatMediaCodec.Failure == .tooLarge {
                    self.error="聊天附件超出大小限制。"
                } else {self.error=SyncPilotWire.connectionMessage(error) ?? "无法处理聊天附件，请重试。"}
            }
        }
    }

    private func restoreMedia(_ id:UUID) async {
        guard !mediaChecked,mediaCaps != nil,mediaAllowed(id),authorized(),mediaDraft==nil,
              let session=draftMemory.sessionHash(in:composerLease) else {return}
        do {
            let restored=try await ContactChat.HistoryDisk.shared.restoreMedia(in:client.scope,session:session)
            guard mediaAllowed(id),authorized(),session==draftMemory.sessionHash(in:composerLease),
                  mediaDraft==nil,!mediaChecked else {return}
            mediaChecked=true
            guard let (record,batch,permit)=restored,permit.active else {return}
            mediaPermit=permit
            mediaWire=record.pending;mediaSession=session
            mediaDraft=batch;mediaSubmitted=true
            if let timing=record.timing {mediaRetry.restore(timing)}
            reconcileMedia(messages)
            requestRefresh()
        } catch {
            guard mediaAllowed(id),authorized() else {return}
            mediaChecked=true
            self.error="无法处理聊天附件，请重试。"
        }
    }

    private func reconcileMedia(_ history:[ContactChat.Message]) {
        guard let wire=mediaWire,let mediaDraft else {return}
        if pending?.wire==wire {clearMediaDraft();return}
        guard let row=history.first(where:{ContactChat.usesPendingID($0,wire)}) else {return}
        if let text=try? mediaDraft.manifest.text(),row.text.utf8.elementsEqual(text.utf8) {
            clearMediaDraft()
        } else {
            mediaRetry = .init()
            saveMediaRetry()
            error="无法处理聊天附件，请重试。"
        }
    }

    private func saveMediaRetry(remove:Bool=false) {
        guard let wire=mediaWire,let session=mediaSession else {return}
        let scope=client.scope,timing=mediaRetry.timing()
        Task {
            try? await ContactChat.HistoryDisk.shared.updateMedia(wire,in:scope,session:session,timing:timing,remove:remove)
        }
    }

    private func clearMediaDraft(erase:Bool=true) {
        if erase {saveMediaRetry(remove:true)}
        mediaWire=nil;mediaSession=nil;mediaPermit=nil
        mediaDraft=nil;mediaSubmitted=false;mediaRetry = .init()
    }

    private func cancelSubmittedMedia() {
        guard !mediaCommitting else {return}
        mediaTask?.cancel()
        mediaTask=nil;mediaWork=nil;uploading=false
        mediaRetry = .init()
        if let permit=mediaPermit {
            do {try permit.revoke()}
            catch {
                saveMediaRetry()
                self.error="无法处理聊天附件，请重试。"
                return
            }
        }
        clearMediaDraft()
    }

    private func resetMedia(keepCapabilities:Bool) {
        // Dismissing a view is not consent to discard an explicit Send. Let a
        // local commit finish without starting network work from the old view.
        let committing=mediaCommitting
        if !committing {
            if uploading {mediaRetry.failed(URLError(.networkConnectionLost));saveMediaRetry()}
            mediaTask?.cancel()
        }
        mediaTask=nil;mediaWork=nil;uploading=false;mediaCommitting=false
        if committing {mediaChecked=false}
        voice.cancel()
        albumOpen=false;selectedPhotos=[]
        cameraOpen=false;cameraPin=nil;gallery=nil
        if committing || !keepCapabilities || !mediaSubmitted {clearMediaDraft(erase:false)}
        let old=mediaCache
        mediaCache=ChatMediaCodec.Cache()
        Task {await old.clear()}
        if !keepCapabilities {mediaCaps=nil;capFinished=false;mediaChecked=false}
    }

    private func importChatPhotos(_ items:[PhotosPickerItem]) {
        guard let id=viewID,let media,let caps=mediaCaps,canStartMedia,(1...caps.maxPhotos).contains(items.count) else {return}
        beginMediaWork(pin:id) { run in
            var originals:[Data]=[]
            for item in items {
                guard await waitForForeground(id,run:run),
                      let image=try await item.loadTransferable(type:ChatPickerPhoto.self) else {throw ChatMediaCodec.Failure.format}
                guard mediaAllowed(id,run:run) else {return}
                originals.append(image.jpeg)
            }
            try await prepareMedia(originals,type:.photos,duration:nil,media:media,caps:caps,pin:id,run:run)
        }
    }

    private func openChatCamera() {
        guard canStartMedia,let pin=viewID else {return}
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            error="此设备没有可用的相机，请从相册选图。";return
        }
        typing=false
        beginMediaWork(pin:pin) { run in
            let allowed:Bool
            switch AVCaptureDevice.authorizationStatus(for:.video) {
            case .authorized: allowed=true
            case .notDetermined: allowed=await AVCaptureDevice.requestAccess(for:.video)
            default: allowed=false
            }
            guard await waitForForeground(pin,run:run) else {return}
            guard allowed else {error="相机权限未开启，请从相册选图或在系统设置中允许相机访问。";return}
            cameraPin=pin;cameraOpen=true
        }
    }

    private func importChatCapture(_ image:UIImage,pin:UUID) {
        guard let media,let caps=mediaCaps,mediaAllowed(pin) else {return}
        beginMediaWork(pin:pin) { run in
            guard let raw=await CapturedPhotoJPEG.convert(image),mediaAllowed(pin,run:run) else {throw ChatMediaCodec.Failure.format}
            let jpeg=try await Task.detached(priority:.userInitiated) { try ChatMediaPhoto.fromData(raw) }.value
            guard mediaAllowed(pin,run:run) else {return}
            try await prepareMedia([jpeg],type:.photos,duration:nil,media:media,caps:caps,pin:pin,run:run)
        }
    }

    private func startVoice() {
        guard canStartMedia,let pin=viewID,let caps=mediaCaps else {return}
        typing=false
        beginMediaWork(pin:pin) { run in
            let allowed=await AVAudioApplication.requestRecordPermission()
            guard await waitForForeground(pin,run:run) else {return}
            guard allowed else {error="麦克风权限未开启，请在系统设置中允许访问。";return}
            do {try voice.start(maximum:caps.maxVoiceMs)}
            catch {self.error="无法完成语音录制。"}
        }
    }

    private func prepareVoice(_ duration:Int) {
        guard let pin=viewID,let media,let caps=mediaCaps,let url=voice.sampleFile() else {return}
        voice.stopPlayer()
        beginMediaWork(pin:pin) { run in
            let bytes=try await Task.detached(priority:.userInitiated) {
                let stat=try url.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey])
                guard stat.isRegularFile==true,let size=stat.fileSize,(1...min(2*1024*1024,caps.maxObjectBytes-28)).contains(size)
                else {throw ChatMediaCodec.Failure.tooLarge}
                let bytes=try Data(contentsOf:url)
                guard ChatVoiceSession.m4a(bytes) else {throw ChatMediaCodec.Failure.format}
                return bytes
            }.value
            guard mediaAllowed(pin,run:run) else {return}
            try await prepareMedia([bytes],type:.voice,duration:duration,media:media,caps:caps,pin:pin,run:run)
            if mediaAllowed(pin,run:run),let mediaDraft {voice.cancel(); beginMediaUploadAfterPreview(mediaDraft,pin:pin,run:run)}
        }
    }

    private func beginMediaUploadAfterPreview(_ staged:ChatMediaCodec.Draft,pin:UUID,run:UUID) {
        // The user pressed Send on the preview; reuse the already sealed draft if uploading fails.
        guard mediaAllowed(pin,run:run) else {return}
        mediaWork=nil;mediaTask=nil
        uploadMedia(staged)
    }

    private func prepareMedia(_ data:[Data],type:ChatMediaCodec.Kind,duration:Int?,media:ChatMediaTransport,
                              caps:ChatMediaCodec.Capabilities,pin:UUID,run:UUID) async throws {
        guard mediaAllowed(pin,run:run) else {return}
        let staged=try await Task.detached(priority:.userInitiated) {
            try media.audience.prepare(data,type:type,durationMs:duration,limits:caps)
        }.value
        guard mediaAllowed(pin,run:run) else {return}
        clearMediaDraft()
        mediaDraft=staged
    }

    private func uploadMedia(_ staged:ChatMediaCodec.Draft, automatic:Bool=false) {
        guard let pin=viewID,let media,!busy,pending==nil,mediaCaps != nil,mediaWork==nil,
              mediaAllowed(pin),mediaDraft?.manifest==staged.manifest,
              let session=draftMemory.sessionHash(in:composerLease) else {return}
        if automatic {
            guard mediaSubmitted,mediaSession==session,mediaRetry.take() else {return}
        } else {mediaRetry = .init()}
        let reconcile=mediaSubmitted
        let commit:Task<(ContactChat.Pending,ChatMediaCodec.UploadPermit),Error>?
        if mediaWire==nil || mediaSession != session {
            // Start the local commit with the explicit Send, independently of
            // view lifetime. A detached view must never issue the network send.
            let sender=client
            commit=Task {
                let wire=try sender.prepare(staged.manifest.text())
                let permit=try await ContactChat.HistoryDisk.shared.storeMedia(staged,wire:wire,in:sender.scope,session:session)
                return (wire,permit)
            }
        } else {commit=nil}
        mediaSubmitted=true
        uploading=true
        mediaCommitting=commit != nil
        beginMediaWork(pin:pin) { run in
            guard mediaWork==run else {return}
            defer {if mediaWork==run {uploading=false;mediaCommitting=false}}
            do {
                let text=try staged.manifest.text()
                let wire:ContactChat.Pending
                if let commit {
                    let (saved,permit)=try await commit.value
                    guard mediaWork==run,session==draftMemory.sessionHash(in:composerLease) else {return}
                    wire=saved
                    mediaWire=wire;mediaSession=session;mediaPermit=permit;mediaCommitting=false
                } else if let saved=mediaWire,mediaSession==session {
                    wire=saved
                    try await ContactChat.HistoryDisk.shared.updateMedia(wire,in:client.scope,session:session,timing:nil)
                } else {return}
                for file in staged.objects {
                    guard mediaAllowed(pin,run:run),mediaPermit?.active==true,authorized(),session==draftMemory.sessionHash(in:composerLease) else {throw URLError(.notConnectedToInternet)}
                    if reconcile,try await media.alreadyUploaded(file) {continue}
                    guard mediaAllowed(pin,run:run),mediaPermit?.active==true,authorized(),session==draftMemory.sessionHash(in:composerLease) else {throw URLError(.notConnectedToInternet)}
                    try await media.upload(file)
                }
                guard mediaAllowed(pin,run:run),mediaPermit?.active==true,authorized(),session==draftMemory.sessionHash(in:composerLease) else {throw URLError(.notConnectedToInternet)}
                if sendPayload(text,quoted:nil,clearsDraft:false,prepared:wire) {clearMediaDraft()}
            } catch {
                guard mediaWork==run else {return}
                // A gateway may have lost the upload response. The next attempt
                // must read back the exact sealed object before considering a write.
                if (error as? ChatMediaTransport.Problem)?.gatewayLost == true {
                    mediaRetry.failed(URLError(.networkConnectionLost))
                    reconnect()
                } else {
                    mediaRetry.failed(error)
                    if ContactChat.transient(error) {reconnect()}
                }
                saveMediaRetry()
                throw error
            }
        }
    }

    private func timeGroup(_ ms: Int64) -> some View {
        let date = Date(timeIntervalSince1970: Double(ms) / 1_000)
        return Text(date.formatted(.dateTime.month(.abbreviated).day().hour().minute().locale(locale)))
            .font(.caption2.weight(.medium)).foregroundStyle(.secondary)
            .padding(.horizontal, 10).padding(.vertical, 4)
            .background(.thinMaterial, in: Capsule())
            .frame(maxWidth: .infinity).padding(.vertical, 4)
    }

    private func bubble(_ item: ContactChat.Message) -> some View {
        let own = item.sender == selfID
        let text = ContactChat.QuoteText.split(item.text)
        let date = Date(timeIntervalSince1970: Double(item.sent) / 1_000)
        let read = readByPeer.contains(item.seq)
        return HStack(alignment: .bottom) {
            if own { Spacer(minLength: 36) }
            VStack(alignment: own ? .trailing : .leading, spacing: 5) {
                if let quote=text.quote {
                    Button { jumpToQuote(quote,before:item.seq) } label:{
                        HStack(spacing:6) {
                            RoundedRectangle(cornerRadius:1.5).fill(Color.accentColor).frame(width:3)
                            Text(quote).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                        }.fixedSize(horizontal:false,vertical:true)
                            .padding(7)
                            .background(.black.opacity(scheme == .dark ? 0.18 : 0.04),in:.rect(cornerRadius:7))
                    }.buttonStyle(.plain).accessibilityHint(L("尝试查看被引用的消息"))
                }
                if let manifest=ChatMediaCodec.Manifest.parse(text.body) {
                    mediaBubble(manifest,item:item)
                } else if let card=ContactChat.LinkCard.parse(text.body),let link=card.link {
                    Button {openURL(link.url)} label:{richLinkLabel(card,link:link)}
                        .buttonStyle(.plain).padding(8)
                        .background(.primary.opacity(0.07),in:.rect(cornerRadius:10))
                        .accessibilityLabel(LF("打开链接：{0}",link.host))
                } else if let location = ContactChat.LocationText.parse(text.body) {
                    Button {
                        typing = false
                        let point = CLLocation(latitude: location.latitude, longitude: location.longitude)
                        let item = MKMapItem(location: point, address: nil)
                        item.name = location.label.isEmpty ? L("位置") : location.label
                        if !item.openInMaps(launchOptions: nil) { mapOpenFailed = true }
                    } label: {
                        Label {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(location.label.isEmpty ? L("位置") : location.label)
                                    .font(.subheadline.weight(.semibold)).lineLimit(3)
                                Text(L("打开地图")).font(.caption).foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: "mappin.and.ellipse")
                                .font(.title3.weight(.semibold)).foregroundStyle(Color.accentColor)
                                .frame(width: 38, height: 38)
                                .background(Color.accentColor.opacity(0.13), in: .rect(cornerRadius: 11))
                        }
                        .padding(.horizontal, 5).padding(.vertical, 3)
                        .frame(minHeight: 50, alignment: .leading)
                        .contentShape(Rectangle())
                    }.buttonStyle(.plain)
                } else {
                    Text(text.body).font(.body).fixedSize(horizontal:false,vertical:true)
                    if let link=ContactChat.WebLink.first(in:text.body) {
                        Button {openURL(link.url)} label:{linkLabel(link)}
                            .buttonStyle(.plain).padding(6)
                            .background(.primary.opacity(0.06),in:.rect(cornerRadius:8))
                            .accessibilityLabel(LF("打开链接：{0}",link.host))
                    }
                }
                HStack(spacing: 4) {
                    Text(date.formatted(.dateTime.hour().minute().locale(locale)))
                    if own {
                        Image(systemName: read ? "checkmark.circle.fill" : "checkmark")
                            .foregroundStyle(read ? Color.blue : Color.secondary)
                            .accessibilityLabel(L(read ? "已读" : "已发送"))
                    }
                }.font(.caption2).foregroundStyle(.secondary)
            }.padding(.horizontal, 11).padding(.vertical, 8)
                .fixedSize(horizontal: false, vertical: true)
                .background(own ? outgoing : incoming, in: .rect(cornerRadius: 13))
                .simultaneousGesture(DragGesture(minimumDistance:18,coordinateSpace:.global).onEnded { value in
                    let delta=value.translation
                    if ContactChat.QuoteText.acceptsSwipe(horizontal:Double(delta.width),
                         vertical:Double(delta.height),startsAt:Double(value.startLocation.x)) { reply(item) }
                })
                .contextMenu {
                    Button(L("回复"), systemImage: "arrowshape.turn.up.left") { reply(item) }
                        .disabled(pending != nil)
                    Button(L("复制消息"), systemImage: "doc.on.doc") {
                        let copy=ContactChat.LocationText.parse(text.body)?.clipboardText(fallback:L("位置")) ?? displayText(text.body)
                        UIPasteboard.general.setItems([["public.utf8-plain-text":copy]],
                            options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    }
                }
            if !own { Spacer(minLength: 36) }
        }.frame(maxWidth: .infinity, alignment: own ? .trailing : .leading)
    }

    private func reply(_ item:ContactChat.Message) {
        guard viewID != nil,phase == .active,authorizeMedia(),pending==nil,mediaWork==nil,voice.state != .recording else {return}
        draftMemory.quote(item,in:composerLease)
        typing=true
    }

    private func jumpToQuote(_ quote:String,before seq:Int64) {
        guard let target=ContactChat.QuoteText.target(for:quote,before:seq,in:messages,presentation:displayText),
              let index=messages.firstIndex(where:{$0.seq==target}) else {quoteUnavailable=true;return}
        typing=false
        shouldKeepBottom=false
        shownCount=max(shownCount,messages.count-index)
        jumpTo=target
    }

    private func linkLabel(_ preview:ContactChat.WebLink) -> some View {
        Label {
            VStack(alignment:.leading,spacing:2) {
                Text(preview.host).font(.footnote.weight(.semibold)).fixedSize(horizontal:false,vertical:true)
                Text(preview.path).font(.caption).foregroundStyle(.secondary).lineLimit(2)
            }
            .accessibilityElement(children:.combine)
        } icon:{Image(systemName:"link").foregroundStyle(Color.accentColor)}
    }

    private var wireDraft:String {
        let exact=draft.trimmingCharacters(in:.whitespacesAndNewlines)
        if let richPreview,richPreview.url==exact,let payload=richPreview.payload() {return payload}
        return draft
    }

    private func richLinkLabel(_ card:ContactChat.LinkCard,link:ContactChat.WebLink) -> some View {
        VStack(alignment:.leading,spacing:6) {
            Text(card.title).font(.subheadline.weight(.semibold)).lineLimit(2)
            if !card.summary.isEmpty {
                Text(card.summary).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
            }
            Label(link.host,systemImage:"link")
                .font(.caption.weight(.medium)).foregroundStyle(.secondary)
                .fixedSize(horizontal:false,vertical:true)
        }.frame(maxWidth:236,alignment:.leading).accessibilityElement(children:.combine)
    }

    private func prepareLinkPreview(_ preview:ContactChat.WebLink) {
        guard let pin=viewID,mediaAllowed(pin),linkRun==nil,ContactChat.LinkCard.mayPreview(preview),
              draft.trimmingCharacters(in:.whitespacesAndNewlines)==preview.raw else {return}
        let run=UUID()
        linkRun=run;error=""
        linkJob=Task { @MainActor in
            defer { if linkRun==run {linkRun=nil;linkJob=nil} }
            do {
                let source=try await SyncPilotWire.publicChatLinkHTML(preview.url,
                    hosts:ContactChat.LinkCard.previewHosts,limit:ContactChat.LinkCard.maxHTML)
                guard mediaAllowed(pin),linkRun==run else {return}
                let info=await Task.detached(priority:.utility) {ContactChat.LinkCard.fromHTML(source,link:preview)}.value
                guard mediaAllowed(pin),linkRun==run,draft.trimmingCharacters(in:.whitespacesAndNewlines)==preview.raw else {return}
                richPreview=info
                if info==nil {error="没有可用的网页摘要，仍可照常发送链接。"}
            } catch {
                if mediaAllowed(pin),linkRun==run {self.error="没有可用的网页摘要，仍可照常发送链接。"}
            }
        }
    }

    private func cancelLinkPreview() {
        linkJob?.cancel()
        linkJob=nil;linkRun=nil
    }

    private var searchSheet: some View {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let found = term.isEmpty ? [] : messages.reversed().filter {
            searchBody($0).localizedCaseInsensitiveContains(term)
        }
        return NavigationStack {
            List {
                if term.isEmpty {
                    Text(L("输入关键词，搜索本机已有消息。")).foregroundStyle(.secondary)
                } else if found.isEmpty {
                    Text(L("没有找到相关消息。")).foregroundStyle(.secondary)
                } else {
                    ForEach(found, id: \.seq) { item in
                        Button {
                            if let index = messages.firstIndex(where: { $0.seq == item.seq }) {
                                shownCount = max(shownCount, messages.count - index)
                                shouldKeepBottom = false
                                showSearch = false
                                jumpTo = item.seq
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(searchBody(item)).lineLimit(2)
                                Text(Date(timeIntervalSince1970: Double(item.sent) / 1_000)
                                    .formatted(.dateTime.month().day().hour().minute().locale(locale)))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }.overlay { if phase != .active { chatBackground.ignoresSafeArea() } }
                .accessibilityHidden(phase != .active)
                .navigationTitle(L("搜索聊天记录")).navigationBarTitleDisplayMode(.inline)
                .searchable(text: Binding(get:{query},set:{ value in
                    query=value
                    draftMemory.rememberSearch(value,in:composerLease)
                }), prompt: Text(L("搜索聊天记录")))
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("关闭")) { showSearch = false } } }
        }
    }

    private func searchBody(_ item: ContactChat.Message) -> String {
        let body = ContactChat.QuoteText.split(item.text).body
        return displayText(body)
    }

    private func confirmSelectedLocation() {
        if selectedLocation == nil { locationSession = nil } else { confirmLocation = true }
    }

    private func rememberPosition() {
        guard hydrated,let stableViewport else {return}
        draftMemory.rememberViewport(stableViewport,in:composerLease)
    }

    private func clearPresentation(){
        selectedLocation=nil;showLocationPicker=false;confirmLocation=false;mapOpenFailed=false;locationSession=nil
        pollID=nil;readOperation=nil;lastReadRequest=nil;typing=false
        visibleRows=[];pendingSeen=[];recordedSeen=[];readByPeer=[]
        messages=[]
        cursor=0;shownCount=ContactChat.ConversationViewport.batchSize;hydrated=false;shouldKeepBottom=true
        showSearch=false;query="";jumpTo=nil;restoreAnchor=nil;stableViewport=nil;rememberedViewport=nil
        quoteUnavailable=false;dismissedPreview=nil;richPreview=nil;cancelLinkPreview()
        resetMedia(keepCapabilities:false)
        confirmed=[]
        pendingRefresh=false
        pollDelay?.cancel()
        pollDelay=nil
        error=""
        reconnecting=false
    }

    private func send() { cancelLinkPreview();sendPayload(wireDraft,quoted:replyTo.map{displayText($0.text)},clearsDraft:true) }

    @discardableResult private func sendPayload(_ payload:String,quoted:String?,clearsDraft:Bool,prepared:ContactChat.Pending?=nil) -> Bool {
        guard viewID != nil,phase == .active,hydrated,!busy,pending==nil else {return false}
        guard !draftMemory.limited else {error="发送太快，请稍后再试。";return false}
        do {
            let outgoing=ContactChat.QuoteText.compose(payload,quoting:quoted)
            let wire=try prepared ?? client.prepare(outgoing)
            if let operation=draftMemory.enqueue(wire,text:outgoing,clearsDraft:clearsDraft,in:composerLease) {
                transmit(operation)
                return true
            }
        } catch {self.error=error.localizedDescription}
        return false
    }

    private func transmit(_ item:Sending,automatic:Bool=false) {
        guard !draftMemory.limited else {error="发送太快，请稍后再试。";return}
        guard let id=viewID,phase == .active,authorizeMedia(),
              draftMemory.begin(item,in:composerLease,automatic:automatic) else {return}
        error=""
        Task {
            do {
                guard mediaAllowed(id),authorized() else {throw URLError(.notConnectedToInternet)}
                let ack=try await client.send(item.wire)
                guard draftMemory.accepted(item,in:composerLease),id==viewID else {return}
                if !messages.contains(where:{ContactChat.usesPendingID($0,item.wire)}) {
                    confirmed.append(.init(id:ack.id,text:item.text,seq:ack.seq))
                }
                requestRefresh()
            } catch {
                let failure=error as? ContactChat.Failure
                guard draftMemory.failed(item,terminal:failure?.terminalSend==true,in:composerLease,error:error) else {return}
                if id==viewID {
                    handle(error,sending:true)
                    if ContactChat.transient(error) {reconnect()}
                    requestRefresh()
                } else if case let .rejected(status,code)?=failure,failure?.invalidatesScope==true {
                    invalidated(status,code)
                }
            }
        }
    }

    private func requestRefresh() {
        pendingRefresh=true
        pollDelay?.cancel()
    }

    private func acceptHistory(_ saved:ContactChat.History) {
        if let last=messages.last?.seq,!visibleRows.contains(last),!visibleRows.isEmpty {
            shownCount += saved.messages.reversed().prefix(while:{$0.seq>last}).count
        }
        messages=saved.messages;cursor=saved.cursor;hydrated=true
        let retained=Set(messages.map(\.seq))
        recordedSeen.formUnion(saved.localSeen ?? [])
        recordedSeen.formIntersection(retained)
        readByPeer.formUnion(saved.peerRead ?? [])
        readByPeer.formIntersection(retained)
        pendingSeen.formIntersection(retained)
        pendingSeen.subtract(recordedSeen)
        confirmed.removeAll { $0.seq <= saved.cursor }
        if draftMemory.reconcile(saved.messages,in:composerLease) {error=""}
        reconcileMedia(saved.messages)
    }

    private func refresh(_ id: UUID) async -> Bool {
        guard pollID==nil,mediaAllowed(id),authorized(),!draftMemory.limited else {return false}
        let run=UUID();pollID=run
        defer { if pollID==run { pollID=nil } }
        let from=cursor
        do{
            let page=try await client.poll(after:from)
            guard mediaAllowed(id),authorized(),cursor==from,pollID==run else {return false}
            if !page.messages.isEmpty {
                let saved = try await ContactChat.HistoryDisk.shared.append(page, after: from, in: client.scope)
                guard mediaAllowed(id),authorized(),cursor==from,pollID==run else {return false}
                acceptHistory(saved)
            }
            if reconnecting,pending==nil,!mediaSubmitted {error=""}
            reconnecting=false
            if !page.more,chattingUnobscured,!busy,mediaWork==nil {
                if let pending {
                    if !pending.manualOnly {transmit(pending,automatic:true)}
                } else if mediaSubmitted,let mediaDraft {uploadMedia(mediaDraft,automatic:true)}
            }
            return page.more
        } catch {
            if mediaAllowed(id),authorized() {
                handle(error)
                if ContactChat.transient(error) {reconnect()}
            }
            return false
        }
    }

    private func queueVisible(){
        guard chattingUnobscured else { return }
        for item in ContactChat.visible(visibleRows, in:messages) where item.sender != selfID && !recordedSeen.contains(item.seq) {
            pendingSeen.insert(item.seq)
        }
    }

    private func receipts(_ id:UUID) async {
        guard mediaAllowed(id),authorized(),chattingUnobscured,readOperation==nil,!draftMemory.limited else {return}
        let run=UUID();readOperation=run
        defer {if readOperation==run {readOperation=nil}}
        repeat {
            let now=ContinuousClock().now
            if let lastReadRequest {
                let delay=now.duration(to:lastReadRequest.advanced(by:.milliseconds(1_400)))
                if delay > .zero {
                    do {try await Task.sleep(for:delay)} catch {return}
                }
            }
            guard mediaAllowed(id),authorized(),chattingUnobscured,readOperation==run else {return}
            queueVisible()
            let seen=Array(pendingSeen.sorted().prefix(32))
            let watch=ContactChat.receiptWatch(in:messages,actor:selfID,read:readByPeer,visible:visibleRows)
            guard !seen.isEmpty || !watch.isEmpty else {return}
            lastReadRequest=ContinuousClock().now
            do {
                let result=try await client.readReceipts(seen:seen,watch:watch)
                guard mediaAllowed(id),authorized(),readOperation==run else {return}
                guard !seen.isEmpty || !result.isEmpty else {return}
                let retained=Set(messages.map(\.seq))
                pendingSeen.subtract(seen);recordedSeen.formUnion(seen.filter(retained.contains))
                readByPeer.formUnion(result.intersection(retained))
                try? await ContactChat.HistoryDisk.shared.saveReceipts(peerRead:result,localSeen:Set(seen),in:client.scope)
            } catch {
                // A receipt failure must never block encrypted message delivery.
                if case .rejected(429,_)? = error as? ContactChat.Failure { draftMemory.limited(in:composerLease) }
                return
            }
        } while !pendingSeen.isEmpty
    }

    private func handle(_ issue:Error,sending:Bool=false) {
        let contact=issue as? ContactChat.Failure
        if case let .rejected(status,code)?=contact,contact?.invalidatesScope==true {
            if let viewID {draftMemory.closed(viewID)}
            viewID=nil
            clearPresentation()
            invalidated(status,code)
        } else if case .rejected(429,_)?=contact {
            draftMemory.limited(in:composerLease)
            error="发送太快，请稍后再试。"
            reconnecting=true
        } else if sending,contact?.terminalSend==true {
            error=issue.localizedDescription
        } else if sending {
            error=contact?.errorDescription ?? SyncPilotWire.connectionMessage(issue) ?? "还没收到发送确认，可以重试。"
        } else {
            if let connection = SyncPilotWire.connectionMessage(issue) { error=connection }
            reconnecting=true
        }
    }
}
