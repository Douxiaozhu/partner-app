import SwiftUI
import UIKit
import MapKit

/// Paired chat with encrypted on-device history and foreground catch-up.
struct ContactChatPanel: View {
    let client: ContactChat.Client
    let selfID: String
    let draftMemory: ContactChat.ComposerMemory
    let composerLease: ContactChat.ComposerMemory.Lease
    let invalidated: (Int, String) -> Void
    @Environment(\.scenePhase) private var phase
    @State private var messages:[ContactChat.Message]=[]
    @State private var cursor:Int64=0
    @State private var shownCount=100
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
    @State private var jumpTo: Int64?
    @State private var showLocationPicker = false
    @State private var selectedLocation: MapPlaceChoice?
    @State private var confirmLocation = false
    @State private var mapOpenFailed = false
    @State private var locationSession: UUID?

    private var outgoing: Color { scheme == .dark ? Color(red: 0.13, green: 0.30, blue: 0.24) : Color(red: 0.85, green: 0.96, blue: 0.82) }
    private var incoming: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    private var chatBackground: Color { Color(uiColor: .systemGroupedBackground) }
    private var needsJumpButton: Bool {
        guard let last = messages.last else { return false }
        return !visibleRows.isEmpty && !visibleRows.contains(last.seq)
    }
    private var chattingUnobscured: Bool {
        phase == .active && !showSearch && !showLocationPicker && !confirmLocation && !mapOpenFailed
    }
    private var canSend: Bool {
        hydrated && !busy && pending == nil && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && outgoingBytes <= ContactChat.messageByteLimit
    }
    private var outgoingBytes:Int {
        ContactChat.messageBytes(ContactChat.QuoteText.compose(draft,quoting:replyTo?.text))
    }

    var body: some View {
        VStack(spacing: 0) {
            conversation
            composer
        }
        .background(chatBackground)
        .overlay { if phase != .active { chatBackground.ignoresSafeArea() } }
        .accessibilityHidden(phase != .active)
        .allowsHitTesting(phase == .active)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(L("搜索聊天记录"), systemImage: "magnifyingglass") {
                    typing = false; query = ""; showSearch = true
                }.labelStyle(.iconOnly).disabled(messages.isEmpty)
                    .accessibilityIdentifier("partner.chat.search")
            }
        }
        .sheet(isPresented: $showSearch) { searchSheet }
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
        .alert(L("无法打开地图"), isPresented: $mapOpenFailed) {
            Button(L("关闭"), role: .cancel) {}
        }
        .onChange(of: chattingUnobscured) { _, visible in
            guard visible,let id=viewID else {return}
            queueVisible()
            Task {await receipts(id)}
        }
        .onAppear {viewID=UUID()}
        .onDisappear {viewID=nil;clearPresentation()}
        .onChange(of:phase){_,current in
            if current != .active {pollDelay?.cancel()}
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
            if !hydrated || saved.cursor > cursor { acceptHistory(saved) }
            while !Task.isCancelled,viewID==id,phase == .active {
                pendingRefresh=false
                let more=await refresh(id)
                if !more { Task { await receipts(id) } }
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
                            shownCount += 100
                            if let first { jumpTo = first }
                        }.font(.footnote).padding(.bottom, 4)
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
                        if let seq = messages.last?.seq {
                            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { proxy.scrollTo(seq, anchor: .bottom) }
                        }
                    }.labelStyle(.iconOnly).buttonStyle(.borderedProminent).tint(.secondary)
                        .buttonBorderShape(.circle).padding(10)
                }
            }
            .onScrollTargetVisibilityChange(idType: Int64.self, threshold: 0.20) { visibleRows = Set($0) }
            .onChange(of: messages.last?.seq) { old, last in
                if let last, old == nil || (shouldKeepBottom && visibleRows.isEmpty)
                            || old.map(visibleRows.contains) == true || messages.last?.sender == selfID {
                    proxy.scrollTo(last, anchor: .bottom)
                }
            }
            .onChange(of: pending?.wire.id) { _, value in
                if value != nil { proxy.scrollTo("live-chat-edge",anchor:.bottom) }
            }
            .onChange(of: typing) { _, value in
                if value {proxy.scrollTo("live-chat-edge",anchor:.bottom)}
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
            Text(ContactChat.LocationText.summary(body).map { location in location == "位置" ? L(location) : location } ?? body)
            Text(L(caption)).font(.caption2).foregroundStyle(.secondary)
        }.padding(.horizontal,11).padding(.vertical,8).background(outgoing,in:.rect(cornerRadius:13))
            .frame(maxWidth:.infinity,alignment:.trailing)
    }

    private var composer: some View {
        VStack(spacing: 7) {
            if outgoingBytes >= 3_650, !draft.isEmpty {
                Text("\(outgoingBytes) / \(ContactChat.messageByteLimit) B")
                    .font(.caption2).foregroundStyle(outgoingBytes > ContactChat.messageByteLimit ? Color.red : Color.secondary)
                    .frame(maxWidth:.infinity,alignment:.trailing)
            }
            if !error.isEmpty || reconnecting {
                Text(L(error.isEmpty ? "连接不稳定，稍后重试。" : error))
                    .font(.footnote).foregroundStyle(.secondary).frame(maxWidth:.infinity,alignment:.leading)
            }
            if pending != nil && !busy {
                HStack {
                    Text(L("重试不会重复发送。")).font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button(L("重试")) { if let pending { transmit(pending) } }.font(.footnote.weight(.semibold))
                    Button(L("放弃"), role:.cancel) {
                        draftMemory.abandonPending(in:composerLease)
                        error="已停止重试。若对方已经收到，不会撤回该消息。"
                    }.font(.footnote)
                }
            }
            if let replyTo {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("引用消息")).font(.caption.weight(.semibold))
                        Text(ContactChat.QuoteText.excerpt(replyTo.text)).font(.footnote)
                            .foregroundStyle(.secondary).lineLimit(2)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Button(L("取消引用"), systemImage: "xmark") { draftMemory.quote(nil, in: composerLease) }
                        .font(.footnote).labelStyle(.iconOnly).padding(5).disabled(pending != nil)
                }.padding(8).background(.quaternary.opacity(0.45), in: .rect(cornerRadius: 12))
            }
            HStack(alignment: .bottom, spacing: 9) {
                Menu {
                    Button(L("位置"), systemImage: "mappin.and.ellipse") {
                        typing = false
                        locationSession = viewID
                        showLocationPicker = true
                    }
                } label: {
                    Image(systemName: "plus").font(.system(size: 19, weight: .medium))
                        .frame(width: 44, height: 44)
                        .background(.quaternary, in: Circle())
                }
                .disabled(!hydrated || busy || pending != nil || showSearch)
                .accessibilityLabel(L("添加附件"))
                TextField(L("输入消息"), text: draftBinding, axis: .vertical)
                    .lineLimit(1...5)
                    .focused($typing)
                    .padding(.horizontal, 14).padding(.vertical, 9)
                    .frame(minHeight: 44)
                    .background(Color(uiColor: .secondarySystemGroupedBackground), in: .rect(cornerRadius: 20))
                    .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(.quaternary) }
                    .accessibilityIdentifier("partner.chat.composer")
                Button(action: send) {
                    Group {
                        if busy { ProgressView().tint(.white) }
                        else { Image(systemName: "arrow.up").font(.system(size: 17, weight: .bold)) }
                    }
                    .frame(width: 44, height: 44)
                    .foregroundStyle(.white)
                    .background(canSend ? Color.accentColor : Color.secondary.opacity(0.34), in: Circle())
                }.buttonStyle(.plain).disabled(!canSend).accessibilityLabel(L("发送"))
                    .accessibilityIdentifier("partner.chat.send")
            }
        }.padding(.horizontal, 12).padding(.top, 8).padding(.bottom, 5)
            .background(.bar)
            .overlay(alignment: .top) { Divider() }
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
                if let quote = text.quote {
                    HStack(spacing: 6) {
                        RoundedRectangle(cornerRadius: 1.5).fill(Color.accentColor).frame(width: 3)
                        Text(quote).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                    }.fixedSize(horizontal: false, vertical: true)
                        .padding(7)
                        .background(.black.opacity(scheme == .dark ? 0.18 : 0.04), in: .rect(cornerRadius: 7))
                }
                if let location = ContactChat.LocationText.parse(text.body) {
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
                    Text(text.body).font(.body).fixedSize(horizontal: false, vertical: true)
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
                .contextMenu {
                    Button(L("回复"), systemImage: "arrowshape.turn.up.left") { draftMemory.quote(item, in: composerLease); typing = true }
                        .disabled(pending != nil)
                    Button(L("复制消息"), systemImage: "doc.on.doc") {
                        let copy=ContactChat.LocationText.parse(text.body)?.clipboardText(fallback:L("位置")) ?? text.body
                        UIPasteboard.general.setItems([["public.utf8-plain-text":copy]],
                            options:[.localOnly:true,.expirationDate:Date().addingTimeInterval(90)])
                    }
                }
            if !own { Spacer(minLength: 36) }
        }.frame(maxWidth: .infinity, alignment: own ? .trailing : .leading)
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
                .searchable(text: $query, prompt: Text(L("搜索聊天记录")))
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("关闭")) { showSearch = false } } }
        }
    }

    private func searchBody(_ item: ContactChat.Message) -> String {
        let body = ContactChat.QuoteText.split(item.text).body
        return ContactChat.LocationText.summary(body) ?? body
    }

    private func confirmSelectedLocation() {
        if selectedLocation == nil { locationSession = nil } else { confirmLocation = true }
    }

    private func clearPresentation(){
        selectedLocation=nil;showLocationPicker=false;confirmLocation=false;mapOpenFailed=false;locationSession=nil
        pollID=nil;readOperation=nil;lastReadRequest=nil;typing=false
        visibleRows=[];pendingSeen=[];recordedSeen=[];readByPeer=[]
        messages=[]
        cursor=0;shownCount=100;hydrated=false;shouldKeepBottom=true
        showSearch=false;query="";jumpTo=nil
        confirmed=[]
        pendingRefresh=false
        pollDelay?.cancel()
        pollDelay=nil
        error=""
        reconnecting=false
    }

    private func send() { sendPayload(draft,quoted:replyTo?.text,clearsDraft:true) }

    private func sendPayload(_ payload:String,quoted:String?,clearsDraft:Bool) {
        guard viewID != nil,phase == .active,hydrated,!busy,pending==nil else {return}
        do {
            let outgoing=ContactChat.QuoteText.compose(payload,quoting:quoted)
            let wire=try client.prepare(outgoing)
            if let operation=draftMemory.enqueue(wire,text:outgoing,clearsDraft:clearsDraft,in:composerLease) {
                transmit(operation)
            }
        } catch {self.error=error.localizedDescription}
    }

    private func transmit(_ item:Sending) {
        guard let id=viewID,phase == .active,draftMemory.begin(item,in:composerLease) else {return}
        error=""
        Task {
            do {
                let ack=try await client.send(item.wire)
                guard draftMemory.accepted(item,in:composerLease),id==viewID else {return}
                if !messages.contains(where:{ContactChat.usesPendingID($0,item.wire)}) {
                    confirmed.append(.init(id:ack.id,text:item.text,seq:ack.seq))
                }
                requestRefresh()
            } catch {
                let failure=error as? ContactChat.Failure
                guard draftMemory.failed(item,terminal:failure?.terminalSend==true,in:composerLease) else {return}
                if id==viewID {
                    handle(error,sending:true)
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
        if let pending,saved.messages.contains(where:{ContactChat.usesPendingID($0,pending.wire)}),
           draftMemory.accepted(pending,in:composerLease) { error="" }
    }

    private func refresh(_ id: UUID) async -> Bool {
        guard pollID==nil else {return false}
        let run=UUID();pollID=run
        defer { if pollID==run { pollID=nil } }
        let from=cursor
        do{
            let page=try await client.poll(after:from)
            guard !Task.isCancelled, phase == .active, viewID==id, cursor==from else {return false}
            if !page.messages.isEmpty {
                let saved = try await ContactChat.HistoryDisk.shared.append(page, after: from, in: client.scope)
                guard !Task.isCancelled, phase == .active, viewID == id, cursor == from else { return false }
                acceptHistory(saved)
            }
            reconnecting=false
            return page.more
        } catch {
            if !Task.isCancelled && viewID==id {handle(error)}
            return false
        }
    }

    private func queueVisible(){
        guard chattingUnobscured else { return }
        for item in messages where item.sender != selfID && visibleRows.contains(item.seq) && !recordedSeen.contains(item.seq) {
            pendingSeen.insert(item.seq)
        }
    }

    private func receipts(_ id:UUID) async {
        guard !Task.isCancelled,viewID==id,chattingUnobscured,readOperation==nil else {return}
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
            guard !Task.isCancelled,viewID==id,chattingUnobscured,readOperation==run else {return}
            queueVisible()
            let seen=Array(pendingSeen.sorted().prefix(32))
            let own=messages.reversed().filter {$0.sender==selfID && !readByPeer.contains($0.seq)}
            let watch=Array((own.filter {visibleRows.contains($0.seq)}+own.filter {!visibleRows.contains($0.seq)}).prefix(32).map(\.seq))
            guard !seen.isEmpty || !watch.isEmpty else {return}
            lastReadRequest=ContinuousClock().now
            do {
                let result=try await client.readReceipts(seen:seen,watch:watch)
                guard !Task.isCancelled,phase == .active,viewID==id else {return}
                let retained=Set(messages.map(\.seq))
                pendingSeen.subtract(seen);recordedSeen.formUnion(seen.filter(retained.contains))
                readByPeer.formUnion(result.intersection(retained))
                try? await ContactChat.HistoryDisk.shared.saveReceipts(peerRead:result,localSeen:Set(seen),in:client.scope)
            } catch {
                // A receipt failure must never block encrypted message delivery.
                return
            }
        } while !pendingSeen.isEmpty
    }

    private func handle(_ issue:Error,sending:Bool=false) {
        let contact=issue as? ContactChat.Failure
        if case let .rejected(status,code)?=contact,contact?.invalidatesScope==true {
            viewID=nil
            clearPresentation()
            invalidated(status,code)
        } else if sending,contact?.terminalSend==true {
            error=issue.localizedDescription
        } else if sending {
            error=(contact == nil ? nil : contact?.errorDescription) ?? "还没收到发送确认，可以重试。"
        } else {
            reconnecting=true
        }
    }
}
