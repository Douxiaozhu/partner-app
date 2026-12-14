import SwiftUI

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

    var body:some View {
        VStack(spacing:0) {
            if phase == .active {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing:12) {
                            if messages.count > shownCount {
                                Button(L("查看更早的消息")) {
                                    let first = messages.suffix(shownCount).first?.seq
                                    shouldKeepBottom = false
                                    shownCount += 100
                                    if let first { proxy.scrollTo(first, anchor: .top) }
                                }.font(.footnote)
                            }
                            ForEach(messages.suffix(shownCount),id:\.seq) { row in
                                VStack(alignment:row.sender==selfID ? .trailing : .leading,spacing:3) {
                                    HStack(alignment:.top) {
                                        if row.sender == selfID { Spacer(minLength:36) }
                                        Text(row.text).textSelection(.enabled)
                                            .padding(10)
                                            .background(row.sender == selfID ? Color.accentColor.opacity(0.17) : Color.secondary.opacity(0.12),
                                                        in:RoundedRectangle(cornerRadius:14))
                                        if row.sender != selfID { Spacer(minLength:36) }
                                    }
                                    if row.sender==selfID {
                                        Text(readByPeer.contains(row.seq) ? "已读" : "已发送")
                                            .font(.caption2).foregroundStyle(.secondary).padding(.trailing,3)
                                    }
                                }.id(row.seq)
                            }
                            if hydrated && messages.isEmpty { Text("还没有消息").foregroundStyle(.secondary).padding(.top,28) }
                        }.scrollTargetLayout().padding()
                    }
                    .defaultScrollAnchor(.bottom)
                    .contentShape(Rectangle())
                    .simultaneousGesture(TapGesture().onEnded { typing = false })
                    .scrollDismissesKeyboard(.interactively)
                    .onScrollTargetVisibilityChange(idType:Int64.self,threshold:0.20) { visibleRows=Set($0) }
                    .onChange(of:messages.last?.seq){old,last in
                        if let last, old==nil || (shouldKeepBottom && visibleRows.isEmpty)
                                    || old.map(visibleRows.contains)==true || messages.last?.sender==selfID {
                            proxy.scrollTo(last,anchor:.bottom)
                        }
                    }
                }
                if !error.isEmpty {Text(error).font(.footnote).foregroundStyle(.secondary).padding(.horizontal)}
                if pending != nil && !busy {
                    HStack {
                        Button("重试"){send()}
                        Text("重试不会重复发送。").font(.footnote)
                    }.padding(8)
                }
                HStack {
                    TextField("输入消息",text:$draft,axis:.vertical).lineLimit(1...4)
                        .focused($typing).disabled(pending != nil)
                    Button("发送"){send()}.disabled(!hydrated || busy || pending != nil || draft.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
                }.padding()
            } else {
                Color.clear
            }
        }
        .onAppear {viewID=UUID()}
        .onDisappear {viewID=nil;clearSession()}
        .onChange(of:phase){_,current in
            if current == .background { viewID=UUID(); clearSession() }
        }
        .task(id:visibleRows) {
            guard let id=viewID, phase == .active else {return}
            try? await Task.sleep(for:.milliseconds(450))
            guard !Task.isCancelled,phase == .active,viewID==id else {return}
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

    private func clearSession(){
        pollID=nil;readOperation=nil;lastReadRequest=nil;typing=false
        visibleRows=[];pendingSeen=[];recordedSeen=[];readByPeer=[]
        messages=[]
        cursor=0;shownCount=100;hydrated=false;shouldKeepBottom=true
        draft=""
        pending=nil
        busy=false
        error=""
    }

    private func send(){
        guard let id=viewID, phase == .active, hydrated, !busy else {return}
        do {
            let item=try pending ?? client.prepare(draft)
            pending=item
            busy=true
            Task {
                do {
                    _ = try await client.send(item)
                    guard id==viewID else {return}
                    busy=false
                    pending=nil
                    typing=false
                    draft=""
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
        for item in messages where item.sender != selfID && visibleRows.contains(item.seq) && !recordedSeen.contains(item.seq) {
            pendingSeen.insert(item.seq)
        }
    }

    private func receipts(_ id:UUID) async {
        guard !Task.isCancelled, viewID==id, phase == .active, readOperation==nil else {return}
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
