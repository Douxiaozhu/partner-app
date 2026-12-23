import SwiftUI
import CoreLocation
import Combine

/// No tracks enter shared diaries or ordinary export files. Only separately
/// authorized, account-bound private archives include saved observations.
enum PrivateDateFootprints {
    static func url(date: UUID, account: String?) throws -> URL {
        try directory(account:account).appendingPathComponent(date.uuidString.lowercased()).appendingPathExtension("json")
    }
    static func directory(account:String?) throws -> URL {
        if let account, !AccountLocalFiles.isAccount(account) { throw CocoaError(.fileWriteInvalidFileName) }
        let fm = FileManager.default
        let parent = try fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        var root = parent.appendingPathComponent("BetweenUsPrivateFootprints-v1", isDirectory: true)
        try fm.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.complete])
        guard try root.resourceValues(forKeys:[.isSymbolicLinkKey]).isSymbolicLink==false else {throw PrivateTracks.Failure.invalid}
        var excluded = URLResourceValues()
        excluded.isExcludedFromBackup = true
        // Fail closed rather than write to an unprotected backup folder.
        try root.setResourceValues(excluded)
        let owner = root.appendingPathComponent(AccountLocalFiles.footprintSubdirectory(account), isDirectory: true)
        try fm.createDirectory(at: owner, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.complete])
        guard try owner.resourceValues(forKeys:[.isSymbolicLinkKey]).isSymbolicLink==false else {throw PrivateTracks.Failure.invalid}
        return owner
    }
    static func read(_ file: URL) throws -> [DateFootprintSampler.Point] {
        guard FileManager.default.fileExists(atPath: file.path) else { return [] }
        let stat = try file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey, .isSymbolicLinkKey])
        guard stat.isRegularFile == true, stat.isSymbolicLink == false, let size = stat.fileSize, (1...24_000).contains(size)
        else { throw CocoaError(.fileReadCorruptFile) }
        let points = try JSONDecoder().decode([DateFootprintSampler.Point].self, from: Data(contentsOf: file))
        guard PrivateTracks.valid(points)
        else { throw CocoaError(.fileReadCorruptFile) }
        return points
    }
    static func write(_ points: [DateFootprintSampler.Point], to file: URL) throws {
        try JSONEncoder().encode(points).write(to: file, options: [.atomic, .completeFileProtection])
        NotificationCenter.default.post(name:PrivateTracks.changed,object:nil)
    }
    static func clear(_ file: URL) throws {
        if FileManager.default.fileExists(atPath: file.path) { try FileManager.default.removeItem(at: file) }
        NotificationCenter.default.post(name:PrivateTracks.changed,object:nil)
    }
}

/// GPS is requested once each due tick, not continuously. No collection when left, locked or backgrounded.
@MainActor private final class PrivateFootprintSession: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    @Published private(set) var points: [DateFootprintSampler.Point] = []
    @Published private(set) var running = false
    @Published private(set) var issue = ""
    private var file: URL?
    private var sensor: CLLocationManager?
    private var timer: Task<Void,Never>?
    private var requestTimeout:Task<Void,Never>?
    private var observer: NSObjectProtocol?
    @Published private(set) var pending = false
    private var pendingManual = false
    private var window: ContinuousClock.Instant?
    private var dateID: UUID?
    private var previousAccuracy: CLAccuracyAuthorization?
    private var sampler = DateFootprintSampler()

    func load(date: UUID, owner: String?) {
        stop()
        file = nil
        dateID = date
        points = []
        issue = ""
        do {
            let target = try PrivateDateFootprints.url(date: date, account: owner)
            points = try PrivateDateFootprints.read(target)
            file = target
        } catch { issue = "无法读取此约会的本机采样资料。没有覆盖原数据。" }
    }
    func start() {
        guard file != nil, let dateID, UIApplication.shared.applicationState == .active, !running,
              points.count < DateFootprintSampler.maxPoints else { return }
        sampler = DateFootprintSampler()
        guard sampler.start(dateID: dateID, monotonicMs: tick) else { return }
        let manager = CLLocationManager()
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        sensor = manager
        manager.delegate = self
        running = true
        issue = ""
        observer = NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification,
            object: nil, queue: .main) { [weak self] _ in Task { @MainActor in self?.stop() } }
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        else { evaluate(manager) }
    }
    func stop() {
        running = false
        pending = false
        pendingManual=false
        window = nil
        sampler.stop()
        timer?.cancel()
        timer = nil
        requestTimeout?.cancel();requestTimeout=nil
        sensor?.stopUpdatingLocation()
        sensor?.delegate = nil
        sensor = nil
        if let observer { NotificationCenter.default.removeObserver(observer); self.observer = nil }
        previousAccuracy = nil
    }
    func clear() {
        stop()
        guard let file else { return }
        do { try PrivateDateFootprints.clear(file); points = []; issue = "" }
        catch { issue = "无法删除本机采样，请稍后重试。" }
    }
    private let origin=ContinuousClock.now
    private var tick:Int64 {
        let elapsed=origin.duration(to:ContinuousClock.now).components
        return elapsed.seconds * 1_000 + elapsed.attoseconds / 1_000_000_000_000_000
    }
    private var wall: Int64 { Int64(Date().timeIntervalSince1970 * 1_000) }
    private func evaluate(_ manager: CLLocationManager) {
        guard running, sensor === manager else { return }
        switch manager.authorizationStatus {
        case .authorizedAlways, .authorizedWhenInUse:
            if let previousAccuracy, previousAccuracy != manager.accuracyAuthorization {
                stop()
                issue = "定位精度已变化，采样已停止。"
            } else if timer == nil {
                previousAccuracy = manager.accuracyAuthorization
                timer = Task { [weak self,weak manager] in
                    var earliest:Int64=0
                    while !Task.isCancelled {
                        guard let manager,let self,self.running,self.sensor===manager,let due=self.sampler.nextMonotonicMs else {return}
                        let delay=max(due,earliest)-self.tick
                        if delay>0 {
                            do {try await Task.sleep(for:.milliseconds(delay))} catch {return}
                            continue
                        }
                        if UIApplication.shared.applicationState != .active {
                            do {try await Task.sleep(for:.milliseconds(200))} catch {return}
                            continue
                        }
                        self.evaluate(manager)
                        guard self.running else {return}
                        if self.requestSample(manager,manual:false) {earliest=self.tick+DateFootprintSampler.intervalMs}
                        else {
                            do {try await Task.sleep(for:.milliseconds(250))} catch {return}
                        }
                    }
                }
            }
        case .notDetermined: break
        default:
            stop()
            issue = "未获得使用 App 时的位置权限。"
        }
    }
    @discardableResult private func requestSample(_ manager:CLLocationManager,manual:Bool) -> Bool {
        guard running,sensor===manager,UIApplication.shared.applicationState == .active,
              manager.authorizationStatus == .authorizedAlways || manager.authorizationStatus == .authorizedWhenInUse else {return false}
        if pending,let window,ContinuousClock.now<=window {return false}
        pending=true;pendingManual=manual
        let closes=ContinuousClock.now.advanced(by:.seconds(30))
        window=closes
        requestTimeout?.cancel()
        requestTimeout=Task { [weak self] in
            do {try await ContinuousClock().sleep(until:closes)} catch {return}
            guard let self,self.window==closes else {return}
            self.pending=false;self.pendingManual=false;self.window=nil
            self.issue="本次没有有效位置，会等下一个采样时间。"
        }
        manager.requestLocation()
        return true
    }
    func sampleNow() {
        if let sensor {_ = requestSample(sensor,manual:true)}
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { evaluate(manager) }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard sensor === manager,pending else { return }
        requestTimeout?.cancel();requestTimeout=nil
        pending = false
        pendingManual=false
        window = nil
        if (error as? CLError)?.code == .denied { stop(); issue = "定位权限已关闭。" }
        else { issue = "暂时没有有效位置，会等下一个采样时间。"}
    }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard running, manager === sensor, pending, let window, ContinuousClock.now <= window,
              UIApplication.shared.applicationState == .active, let file, let dateID else { return }
        evaluate(manager)
        guard running else { return }
        let manual=pendingManual
        requestTimeout?.cancel();requestTimeout=nil
        pending = false
        pendingManual=false
        self.window = nil
        let now = Date()
        for value in locations.sorted(by: { $0.timestamp > $1.timestamp }) {
            guard let fix = MeetLocationFix.validate(latitude:value.coordinate.latitude,longitude:value.coordinate.longitude,
                horizontalAccuracy:value.horizontalAccuracy,capturedAt:value.timestamp,
                startedAt:now.addingTimeInterval(-30),now:now,approximate:manager.accuracyAuthorization != .fullAccuracy) else { continue }
            let point = DateFootprintSampler.Point(lat:fix.latitude,lon:fix.longitude,accuracy:fix.horizontalAccuracy,measured:fix.capturedAtEpochMillis)
            guard point.measured > (points.last?.measured ?? 0),
                  sampler.offer(point,dateID:dateID,monotonicMs:tick,wallMs:wall,manual:manual) else { continue }
            do {
                let updated = points + [point]
                try PrivateDateFootprints.write(updated, to: file)
                points = updated
                issue = ""
                if points.count >= DateFootprintSampler.maxPoints { stop(); issue = "已达到这次约会的采样上限。" }
            } catch { stop(); issue = "无法保存到本机，已停止采样。" }
            return
        }
        issue = "本次没有有效位置，会等下一个采样时间。"
    }
}

struct DateFootprintPanel: View {
    let dateID: UUID
    @Environment(DiaryStore.self) private var store
    @Environment(\.scenePhase) private var phase
    @StateObject private var session = PrivateFootprintSession()
    @State private var confirmStart = false
    @State private var confirmClear = false
    @State private var confirmSave = false
    @State private var picked: DateFootprintSampler.Point?
    @State private var label = ""
    @State private var info = ""
    private var belongsTo: String? { store.mirrorScope?.account }

    var body: some View {
        Form {
            Section {
                if session.running {
                    Label(L("正在前台采样"), systemImage:"record.circle").foregroundStyle(.red)
                    Button(L("立即记一个点")) { session.sampleNow() }.disabled(session.pending)
                    Button(L("停止采样"), role:.destructive) { session.stop() }
                } else {
                    Button(L("开始采样")) { confirmStart = true }
                        .disabled(session.points.count >= DateFootprintSampler.maxPoints)
                }
                if !session.issue.isEmpty { Text(L(session.issue)).foregroundStyle(.secondary) }
                if !info.isEmpty { Text(L(info)).foregroundStyle(.secondary) }
            } footer: {
                Text(L("约每 5 分钟采样一次，锁屏、离开本页或进入后台即停止。仅开启私人云备份后才会加密备份足迹，不与另一半共享。"))
            }
            Section(L("本机采样点")) {
                if session.points.isEmpty { Text(L("还没有采样点")).foregroundStyle(.secondary) }
                ForEach(session.points.reversed(), id: \.measured) { point in
                    Button {
                        session.stop()
                        picked=point
                        label=""
                    } label: {
                        VStack(alignment:.leading, spacing:4) {
                            Text(Date(timeIntervalSince1970:Double(point.measured) / 1_000).formatted(date:.abbreviated,time:.shortened))
                            Text(LF("{0}, {1} · 约 {2} 米",String(format:"%.5f",point.lat),String(format:"%.5f",point.lon),point.accuracy.formatted(.number.precision(.fractionLength(0)))))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                if !session.points.isEmpty { Button(L("删除全部采样点"),role:.destructive) { confirmClear=true } }
            }
        }
        .opacity(phase == .active ? 1 : 0)
        .accessibilityHidden(phase != .active)
        .navigationTitle(L("私密约会足迹"))
        .task(id:belongsTo) { if !store.retired { session.load(date:dateID,owner:belongsTo) } }
        .onChange(of: phase) { _, value in if value == .background { session.stop(); picked=nil } }
        .onChange(of: belongsTo) { _, _ in session.stop(); picked=nil }
        .onDisappear { session.stop(); picked=nil }
        .confirmationDialog(L("开始记录位置？"),isPresented:$confirmStart,titleVisibility:.visible) {
            Button(L("仅此次开始")) { session.start() }
            Button(L("取消"),role:.cancel){}
        } message: { Text(L("约每 5 分钟采样一次，锁屏、离开本页或进入后台即停止。仅开启私人云备份后才会加密备份足迹，不与另一半共享。")) }
        .confirmationDialog(L("删除此次约会的本机采样点？"),isPresented:$confirmClear,titleVisibility:.visible) {
            Button(L("删除"),role:.destructive) { session.clear() }
            Button(L("取消"),role:.cancel){}
        }
        .sheet(isPresented: Binding(get: {picked != nil}, set: {if !$0 {picked=nil}})) {
            NavigationStack {
                Form {
                    TextField(L("地点名称"), text:$label)
                    Text(L("确认后只会保存所选地点，替换此次约会的主地点。已绑定时，这个地点会按手帐规则同步给对方。"))
                        .font(.footnote).foregroundStyle(.secondary)
                    Button(L("确认设为约会地点")) { confirmSave=true }.disabled(label.clean.isEmpty || label.clean.count>80)
                }
                .opacity(phase == .active ? 1 : 0)
                .accessibilityHidden(phase != .active)
                .navigationTitle(L("使用这个位置"))
                .toolbar { ToolbarItem(placement:.cancellationAction) {Button(L("取消")){picked=nil}} }
                .confirmationDialog(L("保存此地点到约会手帐？"), isPresented:$confirmSave, titleVisibility:.visible) {
                    Button(L("保存地点")) { save() }
                    Button(L("取消"),role:.cancel) {}
                }
            }
        }
    }

    private func save() {
        guard let point=picked, session.points.contains(point), phase == .active,
              !label.clean.isEmpty, label.clean.count<=80 else {return}
        do {
            let place = Place(name:label.clean,latitude:point.lat,longitude:point.lon)
            try store.edit { book in
                guard let index=book.dates.firstIndex(where:{$0.id==dateID}) else {throw CocoaError(.fileNoSuchFile)}
                let resolved:UUID
                if let existing=book.places.first(where:{$0.matchKey==place.matchKey}) {resolved=existing.id}
                else {book.places.append(place);resolved=place.id}
                book.dates[index].place=resolved
                // Previously fulfilled wishlist links depend on the old date place.
                for i in book.wishes.indices where book.wishes[i].dateLink==dateID && book.wishes[i].place != resolved {
                    book.wishes[i].dateLink=nil
                }
            }
            info="已保存所选地点。其余采样点不会分享给另一半。"
            picked=nil
        } catch { info="无法保存地点，原记录未更改。"; picked=nil }
    }
}
