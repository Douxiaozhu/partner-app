import SwiftUI
import UIKit
import MapKit

/// Paired chat with encrypted on-device history and foreground catch-up.
struct ContactChatPanel: View {
    let client: ContactChat.Client
    let selfID: String
    let invalidated: () -> Void
    @Environment(\.scenePhase) private var phase
    @State private var messages:[ContactChat.Message]=[]
    @State private var cursor:Int64=0
    @State private var shownCount=100
    @State private var hydrated=false
    @State private var shouldKeepBottom=true
    @State private var draft=""
    @State private var pending:ContactChat.Pending?
    @State private var pendingLocation = false
    @State private var busy=false
    @State private var error=""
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
    @State private var replyTo: ContactChat.Message?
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
    }

    var body: some View {
        VStack(spacing: 0) {
            if phase == .active {
                conversation
                composer
            } else {
                chatBackground
            }
        }
        .background(chatBackground)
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
                sendPayload(payload, quoted: nil)
            }
            Button(L("取消"), role: .cancel) { selectedLocation = nil }
        } message: { choice in
            Text(choice.name + "\n" + L("对方将能查看这个位置，位置会保留在聊天记录中。"))
        }
        .alert(L("无法打开地图"), isPresented: $mapOpenFailed) {
            Button(L("关闭"), role: .cancel) {}
        }
        .onChange(of: chattingUnobscured) { _, visible in if visible { queueVisible() } }
        .onAppear {viewID=UUID()}
        .onDisappear {viewID=nil;clearSession()}
        .onChange(of:phase){_,current in
            if current == .background { viewID=UUID(); clearSession() }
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
            if !hydrated { messages = saved.messages; cursor = saved.cursor; hydrated = true }
            while !Task.isCancelled {
                let more=await refresh(id)
                if !more {await receipts(id)}
                try? await Task.sleep(for:more ? .milliseconds(30) : .seconds(5))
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
                    ForEach(messages.suffix(shownCount).indices, id: \.self) { index in
                        let item = messages[index]
                        VStack(spacing: 7) {
                            if ContactChat.startsTimeGroup(item.sent,
                                after: index > 0 ? messages[index - 1].sent : nil, calendar: calendar) {
                                timeGroup(item.sent)
                            }
                            bubble(item)
                        }.id(item.seq)
                    }
                    if hydrated && messages.isEmpty {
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
            .task(id: jumpTo) {
                guard let id = jumpTo else { return }
                await Task.yield()
                guard !Task.isCancelled, jumpTo == id else { return }
                proxy.scrollTo(id, anchor: .center)
                jumpTo = nil
            }
        }
    }

    private var composer: some View {
        VStack(spacing: 7) {
            if !error.isEmpty {
                Text(L(error)).font(.footnote).foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
            }
            if pending != nil && !busy {
                HStack {
                    Text(L("重试不会重复发送。")).font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button(L("重试")) { send() }.font(.footnote.weight(.semibold))
                }
            }
            if let replyTo {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("引用消息")).font(.caption.weight(.semibold))
                        Text(ContactChat.QuoteText.excerpt(replyTo.text)).font(.footnote)
                            .foregroundStyle(.secondary).lineLimit(2)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Button(L("取消引用"), systemImage: "xmark") { self.replyTo = nil }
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
                TextField(L("输入消息"), text: $draft, axis: .vertical)
                    .lineLimit(1...5)
                    .focused($typing).disabled(pending != nil)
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
            VStack(alignment: .trailing, spacing: 5) {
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
                    Button(L("回复"), systemImage: "arrowshape.turn.up.left") { replyTo = item; typing = true }
                        .disabled(pending != nil)
                    Button(L("复制消息"), systemImage: "doc.on.doc") { UIPasteboard.general.string = text.body }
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
            }.navigationTitle(L("搜索聊天记录")).navigationBarTitleDisplayMode(.inline)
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

    private func clearSession(){
        selectedLocation=nil;showLocationPicker=false;confirmLocation=false;mapOpenFailed=false;locationSession=nil
        pollID=nil;readOperation=nil;lastReadRequest=nil;typing=false
        visibleRows=[];pendingSeen=[];recordedSeen=[];readByPeer=[]
        messages=[]
        cursor=0;shownCount=100;hydrated=false;shouldKeepBottom=true
        draft=""
        replyTo=nil;showSearch=false;query="";jumpTo=nil
        pending=nil
        pendingLocation=false
        busy=false
        error=""
    }

    private func send() { sendPayload(draft, quoted: replyTo?.text) }

    private func sendPayload(_ payload: String, quoted: String?) {
        guard let id=viewID, phase == .active, hydrated, !busy else {return}
        let isLocation = ContactChat.LocationText.parse(payload) != nil || pendingLocation
        do {
            let outgoing=ContactChat.QuoteText.compose(payload, quoting: quoted)
            let item=try pending ?? client.prepare(outgoing)
            pending=item
            pendingLocation=isLocation
            busy=true
            Task {
                do {
                    _ = try await client.send(item)
                    guard id==viewID else {return}
                    busy=false
                    pending=nil
                    pendingLocation=false
                    typing=false
                    if !isLocation { draft=""; replyTo=nil }
                    error=""
                    _ = await refresh(id)
                } catch {
                    guard id==viewID else {return}
                    busy=false
                    handle(error)
                }
            }
        } catch { self.error="消息为空或太长，请缩短后再发。" }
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
                if let last = messages.last?.seq, !visibleRows.contains(last), !visibleRows.isEmpty {
                    // Keep the rows being read mounted when new messages arrive above the live edge.
                    shownCount += saved.messages.count - messages.count
                }
                messages = saved.messages
                cursor = saved.cursor
            }
            if pending==nil {error=""}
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
        guard !Task.isCancelled, viewID==id, chattingUnobscured, readOperation==nil else {return}
        let seen=Array(pendingSeen.sorted().prefix(32))
        let own=messages.reversed().filter {$0.sender==selfID && !readByPeer.contains($0.seq)}
        let watch=Array((own.filter {visibleRows.contains($0.seq)}+own.filter {!visibleRows.contains($0.seq)}).prefix(32).map(\.seq))
        guard !seen.isEmpty || !watch.isEmpty else {return}
        let now=ContinuousClock().now
        if let lastReadRequest, lastReadRequest.duration(to:now) < .milliseconds(1_400) {return}
        lastReadRequest=now
        let run=UUID();readOperation=run
        defer { if readOperation==run {readOperation=nil} }
        do {
            let result=try await client.readReceipts(seen:seen,watch:watch)
            guard !Task.isCancelled,phase == .active,viewID==id else {return}
            let retained=Set(messages.map(\.seq))
            pendingSeen.subtract(seen);recordedSeen.formUnion(seen.filter(retained.contains))
            readByPeer.formUnion(result.intersection(retained))
        } catch {
            // A receipt failure must never block encrypted message delivery.
        }
    }

    private func handle(_ issue: Error) {
        let rejected = (issue as? ContactChat.Failure)?.invalidatesScope == true
        let wire = issue as? SyncPilotWire.Problem
        if rejected || wire.map({ [401,403].contains($0.status) || ["space_changed","pair_required","login_required"].contains($0.code) }) == true {
            viewID=nil
            clearSession()
            invalidated()
        } else {
            error=pending == nil ? "连接不稳定，稍后重试。" : "还没收到发送确认，可以重试。"
        }
    }
}
