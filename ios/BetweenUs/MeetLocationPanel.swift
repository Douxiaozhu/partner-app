import SwiftUI
import MapKit

/// Staged screen, intentionally separate from the journal store.
struct MeetLocationPanel: View {
    let wire: ContactLocationWire
    let circle: String
    @Environment(\.scenePhase) private var phase
    @State private var sensor = MeetLocationCollector()
    @State private var generation: UUID?
    @State private var lease: ContactLocationWire.Lease?
    @State private var seq = 0
    @State private var uploading = false
    @State private var issue = ""
    @State private var confirm = false
    @State private var visiblePoint: ContactLocationWire.Fix?
    @State private var visibleUntil: ContinuousClock.Instant?
    @State private var precisionNote = ""
    @State private var deadline: ContinuousClock.Instant?

    var body: some View {
        TimelineView(.periodic(from:.now,by:1)) { _ in
            List {
                Section {
                    if let point = visiblePoint, let until = visibleUntil, ContinuousClock.now < until {
                        let coordinate = CLLocationCoordinate2D(latitude:point.lat,longitude:point.lon)
                        Map(initialPosition:.region(MKCoordinateRegion(center:coordinate,
                            span:MKCoordinateSpan(latitudeDelta:0.02,longitudeDelta:0.02)))) {
                            Marker(precisionNote,coordinate:coordinate)
                        }
                        .id("\(point.lat),\(point.lon)")
                        .frame(height:220)
                        Text(precisionNote)
                        Text("本次位置仅供碰面参考。").foregroundStyle(.secondary)
                    } else {
                        Label("对方暂无可用的实时位置",systemImage:"location.slash")
                    }
                } header: { Text("对方的位置") }
                Section {
                    if generation != nil {
                        Label(lease == nil ? "正在等待有效定位…" : "你的实时位置正在共享",systemImage:"location.fill")
                        if let deadline {
                            let seconds=max(0,Int(ContinuousClock.now.duration(to:deadline).components.seconds))
                            Text("剩余约 \((seconds + 59) / 60) 分钟").foregroundStyle(.secondary)
                        }
                        Button("停止共享",role:.destructive){end()}
                    } else {
                        Button("共享我的位置 · 30 分钟"){ confirm=true }
                    }
                    if !issue.isEmpty { Text(issue).foregroundStyle(.secondary) }
                } header: { Text("我的位置") }
                  footer: { Text("仅绑定的另一半可见。退出本页、锁屏或到期停止发送，不保存轨迹。") }
            }
        }
        .opacity(phase == .active ? 1 : 0)
        .accessibilityHidden(phase != .active)
        .navigationTitle("约会碰面")
        .confirmationDialog("共享我的实时位置？",isPresented:$confirm,titleVisibility:.visible) {
            Button("开始共享"){begin()}
            Button("取消",role:.cancel){}
        } message: {
            Text("只会分享你的位置，不会开启对方的定位。离开本页会停止。")
        }
        .task(id:phase == .active) {
            guard phase == .active else { return }
            while !Task.isCancelled {
                await refreshPeer()
                try? await Task.sleep(for:.seconds(8))
            }
        }
        .onChange(of:phase){_,current in
            if current == .background {
                end()
                visiblePoint=nil
                visibleUntil=nil
            }
        }
        .onDisappear {
            end()
            visiblePoint=nil
            visibleUntil=nil
        }
    }

    private func begin() {
        guard phase == .active, generation == nil else {return}
        let local=UUID()
        generation=local
        issue=""
        seq=0
        sensor.onFix = { id, point in
            let wireFix = ContactLocationWire.Fix(lat:point.latitude,lon:point.longitude,accuracy:point.horizontalAccuracy,measured:point.capturedAtEpochMillis,approximate:point.approximate)
            guard generation == id, !uploading, wireFix.valid else {return}
            uploading=true
            Task { await submit(id,fix:wireFix) }
        }
        sensor.onEnd = { id, _ in
            guard generation == id else {return}
            if lease == nil {issue="没有取得有效位置，请检查系统定位权限。"}
            end()
        }
        if !sensor.start(id:local,durationSeconds:1800,preferPrecise:true),generation == local {
            end()
            issue="目前无法开启共享，请检查定位权限。"
        }
    }

    private func end() {
        let old=lease
        generation=nil
        deadline=nil
        lease=nil
        uploading=false
        sensor.stop()
        if let old {
            Task { try? await wire.stop(old) }
        }
    }

    private func submit(_ id: UUID, fix: ContactLocationWire.Fix) async {
        defer { if generation == id {uploading=false} }
        do {
            guard generation == id else {return}
            let active: ContactLocationWire.Lease
            if let lease { active=lease }
            else {
                let start=ContinuousClock.now
                active=try await wire.start()
                guard generation == id else { try? await wire.stop(active); return }
                lease=active
                deadline=start.advanced(by:.milliseconds(active.expires-active.now))
            }
            guard generation == id, let deadline, ContinuousClock.now < deadline else {
                end()
                return
            }
            seq+=1
            let cipher=try ContactChat.seal(kind:.location,circle:circle,space:wire.scope.space,sender:wire.scope.actor,
                id:active.lease,tick:Int64(seq),clear:JSONEncoder().encode(fix))
            try await wire.update(active,tick:seq,cipher:cipher)
            if generation == id {issue=""}
        } catch {
            guard generation == id else {return}
            end()
            issue="连接中断，共享已停止。请手动重新开启。"
        }
    }

    private func refreshPeer() async {
        do {
            let began=ContinuousClock.now
            let response=try await wire.peer()
            guard !Task.isCancelled, phase == .active else {return}
            guard let point=response.point, let duration=try ContactLocationWire.remaining(response,scope:wire.scope) else {
                visiblePoint=nil
                visibleUntil=nil
                return
            }
            let until=began.advanced(by:duration)
            guard ContinuousClock.now < until else {visiblePoint=nil;visibleUntil=nil;return}
            let clear=try ContactChat.open(kind:.location,circle:circle,space:wire.scope.space,sender:point.sender,
                id:point.lease,tick:Int64(point.tick),cipher:point.cipher)
            let fix=try JSONDecoder().decode(ContactLocationWire.Fix.self,from:clear)
            guard fix.valid else {throw ContactLocationWire.Issue.invalidReply}
            visiblePoint=fix
            visibleUntil=until
            precisionNote=fix.approximate || fix.accuracy>100 ? "对方的大致位置" : "对方的位置"
        } catch {
            if !Task.isCancelled {
                visiblePoint=nil
                visibleUntil=nil
            }
        }
    }
}
