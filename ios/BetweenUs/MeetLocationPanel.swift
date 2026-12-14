import SwiftUI
import MapKit

/// A user-started, foreground-only location lease. No point is written to the diary.
struct MeetLocationPanel: View {
    let wire: ContactLocationWire
    let circle: String
    @Environment(\.scenePhase) private var phase
    @State private var sensor:MeetLocationCollector?
    @State private var generation: UUID?
    @State private var lease: ContactLocationWire.Lease?
    @State private var seq = 0
    @State private var uploading = false
    @State private var issue = ""
    @State private var confirm = false
    @State private var visiblePoint: ContactLocationWire.Fix?
    @State private var visibleUntil: ContinuousClock.Instant?
    @State private var deadline: ContinuousClock.Instant?
    @State private var camera:MapCameraPosition = .automatic
    @State private var retryAfter:ContinuousClock.Instant?

    var body: some View {
        List {
            Section {
                if let point=visiblePoint, let until=visibleUntil, ContinuousClock.now<until {
                    let coordinate=CLLocationCoordinate2D(latitude:point.lat,longitude:point.lon)
                    let approximate=point.approximate || point.accuracy>100
                    let title=L(approximate ? "对方的大致位置" : "对方的位置")
                    Map(position:$camera) {
                        Marker(title,coordinate:coordinate)
                        if approximate {
                            MapCircle(center:coordinate,radius:point.accuracy)
                                .foregroundStyle(Color.accentColor.opacity(0.16))
                                .stroke(Color.accentColor.opacity(0.5),lineWidth:1)
                        }
                    }.frame(height:220)
                    Text(title)
                    Text(L("本次位置仅供碰面参考。")).foregroundStyle(.secondary)
                    Button(L("打开地图导航"),systemImage:"location") {
                        guard phase == .active,ContinuousClock.now<until else {return}
                        let item=MKMapItem(location:CLLocation(latitude:point.lat,longitude:point.lon),address:nil)
                        item.name=title
                        if !item.openInMaps(launchOptions:[MKLaunchOptionsDirectionsModeKey:MKLaunchOptionsDirectionsModeWalking]) {
                            issue="无法打开地图"
                        }
                    }
                } else {
                    Label(L("对方暂无可用的实时位置"),systemImage:"location.slash")
                }
            } header: { Text(L("对方的位置")) }
            Section {
                if generation != nil {
                    Label(L(lease == nil ? "正在等待有效定位…" : "你的实时位置正在共享"),systemImage:"location.fill")
                    if let deadline {
                        TimelineView(.periodic(from:.now,by:1)) { _ in
                            let seconds=max(0,Int(ContinuousClock.now.duration(to:deadline).components.seconds))
                            Text(LF("剩余约 {0} 分钟",String((seconds + 59) / 60))).foregroundStyle(.secondary)
                        }
                    }
                    Button(L("停止共享"),role:.destructive){end(.stopped)}
                } else {
                    Button(L("共享我的位置 · 30 分钟")){ confirm=true }
                }
                if !issue.isEmpty { Text(L(issue)).foregroundStyle(.secondary) }
            } header: { Text(L("我的位置")) }
              footer: { Text(L("仅绑定的另一半可见。退出本页、锁屏或到期停止发送，不保存轨迹。")) }
        }
        .opacity(phase == .active ? 1 : 0)
        .accessibilityHidden(phase != .active)
        .navigationTitle(L("约会碰面"))
        .confirmationDialog(L("共享我的实时位置？"),isPresented:$confirm,titleVisibility:.visible) {
            Button(L("开始共享")){begin()}
            Button(L("取消"),role:.cancel){}
        } message: {
            Text(L("只会分享你的位置，不会开启对方的定位。离开本页会停止。"))
        }
        .task(id:phase == .active) {
            guard phase == .active else { return }
            while !Task.isCancelled {
                await refreshPeer()
                try? await Task.sleep(for:.seconds(8))
            }
        }
        .task(id:visibleUntil) {
            guard let until=visibleUntil else {return}
            do {try await ContinuousClock().sleep(until:until)} catch {return}
            if visibleUntil==until {forgetPeer()}
        }
        .onChange(of:phase){_,current in
            if current == .background {end(.background);forgetPeer()}
        }
        .onDisappear {end(.background);forgetPeer()}
    }

    private func begin() {
        guard phase == .active,generation == nil else {return}
        let collector=MeetLocationCollector()
        sensor=collector
        let local=UUID()
        generation=local
        issue=""
        retryAfter=nil
        seq=0
        collector.onFix = { id, point in
            let fix=ContactLocationWire.Fix(lat:point.latitude,lon:point.longitude,accuracy:point.horizontalAccuracy,
                                          measured:point.capturedAtEpochMillis,approximate:point.approximate)
            guard phase == .active,generation==id,!uploading,fix.valid,
                  retryAfter.map({ContinuousClock.now >= $0}) ?? true else {return}
            uploading=true
            Task { await submit(id,fix:fix) }
        }
        collector.onEnd = { id,reason in
            guard generation==id else {return}
            end(reason)
        }
        if !collector.start(id:local,durationSeconds:1800,preferPrecise:true),generation==local {end(.unavailable)}
    }

    private func end(_ reason:MeetLocationCollector.EndReason) {
        let wasActive=generation != nil
        let old=lease
        generation=nil
        deadline=nil
        lease=nil
        uploading=false
        retryAfter=nil
        let current=sensor
        sensor=nil
        current?.onFix=nil
        current?.onEnd=nil
        current?.stop()
        if wasActive {
            switch reason {
            case .stopped: issue=""
            case .background: issue="离开前台后已停止共享。"
            case .expired: issue="共享已到期。"
            case .permissionDenied: issue="没有获得定位权限，已停止共享。"
            case .permissionChanged: issue="定位权限或精度已变化，已停止共享。"
            case .unavailable: issue="定位暂不可用，已停止共享。"
            }
        }
        if let old {Task {try? await wire.stop(old)}}
    }

    private func submit(_ id:UUID,fix:ContactLocationWire.Fix) async {
        defer {if generation==id {uploading=false}}
        do {
            guard phase == .active,generation==id else {return}
            let active:ContactLocationWire.Lease
            if let lease {active=lease}
            else {
                let start=ContinuousClock.now
                active=try await wire.start()
                guard generation==id else {try? await wire.stop(active);return}
                lease=active
                deadline=start.advanced(by:.milliseconds(active.expires-active.now))
            }
            guard generation==id else {return}
            guard phase == .active else {return}
            guard let deadline,ContinuousClock.now<deadline else {end(.expired);return}
            seq+=1
            let cipher=try ContactChat.seal(kind:.location,circle:circle,space:wire.scope.space,sender:wire.scope.actor,
                id:active.lease,tick:Int64(seq),clear:JSONEncoder().encode(fix))
            try await wire.update(active,tick:seq,cipher:cipher)
            if generation==id {issue="";retryAfter=nil}
        } catch {
            guard generation==id else {return}
            if let problem=error as? SyncPilotWire.Problem,
               (400..<500).contains(problem.status),problem.status != 429,problem.code != "unexpected_response" {
                end(.unavailable)
                issue=problem.localizedDescription
            } else {
                // Keep the foreground sensor/lease for a brief outage; do not invent an active pin.
                retryAfter=ContinuousClock.now.advanced(by:.seconds(6))
                issue="连接不稳定，正在重试位置共享。"
            }
        }
    }

    private func forgetPeer() {
        visiblePoint=nil
        visibleUntil=nil
    }

    private func refreshPeer() async {
        do {
            let began=ContinuousClock.now
            let response=try await wire.peer()
            guard !Task.isCancelled,phase == .active else {return}
            guard let point=response.point,let duration=try ContactLocationWire.remaining(response,scope:wire.scope) else {
                forgetPeer();return
            }
            let until=began.advanced(by:duration)
            guard ContinuousClock.now<until else {forgetPeer();return}
            let clear=try ContactChat.open(kind:.location,circle:circle,space:wire.scope.space,sender:point.sender,
                id:point.lease,tick:Int64(point.tick),cipher:point.cipher)
            let fix=try JSONDecoder().decode(ContactLocationWire.Fix.self,from:clear)
            guard fix.fresh(at:point.received) else {throw ContactLocationWire.Issue.invalidReply}
            if visiblePoint==nil {
                let delta=max(0.02,fix.accuracy/40_000)
                camera = .region(MKCoordinateRegion(center:.init(latitude:fix.lat,longitude:fix.lon),
                                                   span:.init(latitudeDelta:delta,longitudeDelta:delta)))
            }
            visiblePoint=fix
            visibleUntil=until
        } catch {
            guard !Task.isCancelled else {return}
            if let problem=error as? SyncPilotWire.Problem,
               [401,403,404].contains(problem.status),problem.code != "unexpected_response" {
                forgetPeer()
                end(.unavailable)
            }
            // An existing verified peer pin retains its original expiry, never extended on error.
        }
    }
}
