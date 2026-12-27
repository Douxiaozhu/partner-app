import SwiftUI
import AVFoundation
import Photos
import PhotosUI
import ImageIO
import LocalAuthentication
import UIKit
import Combine
import UserNotifications

@main
@MainActor
struct BetweenUsApp: App {
    @UIApplicationDelegateAdaptor(LocalAlertRouter.self) private var alerts
    @State private var workspace: DiaryWorkspace?
    @State private var journal=WholeDiaryCoordinator()
    @StateObject private var account = PartnerAccount()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var requireAccount = false
    private let enrollmentPreference = "partner.require-account-on-this-install.v1"
    @State private var bootError: String?
    @State private var opening=false
    @State private var preparingHome=false
    @State private var curtain=PrivacyCurtain()
    @State private var navigationSession=UUID()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            Group {
                if let workspace {
                    Group {
                        if requireAccount && (account.session == nil || account.arrival) {
                            NavigationStack { AccountWelcomeView(canClose: false) }
                                .transition(.opacity)
                        } else {
                            RootView(alerts: alerts).id(navigationSession)
                                .environment(workspace.active).environment(workspace).environment(journal)
                                .transition(.opacity)
                        }
                    }
                    .environmentObject(account)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.31), value: account.session != nil && !account.arrival)
                    .tint(themeColor(workspace.device.theme))
                    .environment(\.partnerControlFill, themeColor(workspace.device.theme, filled: true))
                    .environment(\.locale,workspace.device.language.locale)
                    .onChange(of:workspace.device.language,initial:true) { _,language in
                        AppCopy.current=language
                        workspace.active.syncLocalAlerts()
                    }
                    .onReceive(NotificationCenter.default.publisher(for:UIScene.willDeactivateNotification)) { note in
                        if SnapshotShield.hides(lockEnabled:workspace.device.locked,phase:.inactive),
                           let scene=note.object as? UIWindowScene { curtain.show(in:scene) }
                    }
                    // UIKit snapshots after this notification returns; do not rely solely on a later SwiftUI render.
                    .onReceive(NotificationCenter.default.publisher(for:UIScene.didEnterBackgroundNotification)) { note in
                        if let scene=note.object as? UIWindowScene { curtain.show(in:scene) }
                    }
                    .onReceive(NotificationCenter.default.publisher(for:UIScene.didActivateNotification)) { note in
                        if let scene=note.object as? UIWindowScene { curtain.hide(in:scene) }
                    }
                    .onReceive(NotificationCenter.default.publisher(for:UIScene.didDisconnectNotification)) { note in
                        if let scene=note.object as? UIWindowScene { curtain.hide(in:scene) }
                    }
                    .onChange(of:phase,initial:true) { _,scene in
                        if scene == .active {curtain.hideActivated()}
                    }
                    .onChange(of:workspace.active.mirrorScope) { previous,next in
                        if let previous,next != previous {
                            // Discard privileged sheets only when an authenticated mirror is lost or replaced.
                            navigationSession=UUID()
                        }
                    }
                    .onChange(of: account.session) { before,after in
                        if let before,before.username != after?.username {navigationSession=UUID()}
                        journal.authChanged(workspace:workspace)
                    }
                } else if let bootError {
                    ContentUnavailableView {
                        Label(L("无法打开手帐"), systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(LF("{0}\n没有删除或重置本地数据。", L(bootError)))
                    } actions: {
                        Button(L("重试")) {Task {await open()}}.buttonStyle(.borderedProminent)
                    }
                } else {
                    VStack(spacing:18) {
                        Image(systemName:"heart.fill").font(.system(size:42)).foregroundStyle(.pink.gradient)
                            .accessibilityHidden(true)
                        ProgressView(preparingHome ? L("正在准备首页…") : L("正在打开本地手帐…"))
                    }.frame(maxWidth:.infinity,maxHeight:.infinity)
                }
            }.task {
                if workspace == nil && bootError == nil { await open() }
            }
        }
    }

    private func open() async {
        guard workspace==nil,!opening else {return}
        opening=true
        defer {opening=false}
        bootError=nil
        preparingHome=false
        do {
            let preferences = UserDefaults.standard
            let persisted = preferences.object(forKey: enrollmentPreference) as? Bool
            let support = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                      appropriateFor: nil, create: true)
            // Determine the install cohort before DiaryStore can create an empty store.
            let oldStore = support.appendingPathComponent("BetweenUs/Diary.store").path
            let required = persisted ?? !FileManager.default.fileExists(atPath: oldStore)
            // Freeze the original install cohort before a first-time open creates any files.
            if persisted == nil { preferences.set(required, forKey: enrollmentPreference) }
            let opened=try await DiaryStore.openLocal()
            preparingHome=true
            // Fail closed if the app lock cannot be read. A missing session alone
            // must not prevent access to an existing offline diary.
            let (lock,saved)=try await Task.detached(priority:.userInitiated) {
                (try DeviceSettings.startupLock(),try? PartnerAccount.storedSession())
            }.value
            let ready=try DiaryWorkspace(local:opened,lock:lock)
            requireAccount=required
            account.restoreSession(saved)
            workspace=ready
        } catch { bootError = error.localizedDescription }
    }
}

/// Separate, opaque non-key windows sit above sheets and photo full-screen covers.
@MainActor private final class PrivacyCurtain {
    private var windows:[ObjectIdentifier:UIWindow]=[:]
    func show(in scene: UIWindowScene) {
        let key=ObjectIdentifier(scene)
        guard windows[key]==nil,scene.activationState != .unattached else {return}
        let window=UIWindow(windowScene:scene)
        window.windowLevel=UIWindow.Level(rawValue:UIWindow.Level.alert.rawValue+1)
        window.isUserInteractionEnabled=false
        let controller=UIViewController()
        controller.view.backgroundColor = .systemBackground
        controller.view.isAccessibilityElement=false
        window.rootViewController=controller
        window.backgroundColor = .systemBackground
        windows[key]=window
        window.isHidden=false
    }
    func hide(in scene: UIWindowScene) {
        windows.removeValue(forKey:ObjectIdentifier(scene))?.isHidden=true
    }
    func hideActivated() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes
            where scene.activationState == .foregroundActive { hide(in:scene) }
    }
}

@MainActor
final class LocalAlertRouter: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate, ObservableObject {
    @Published var pendingDateID: UUID?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                          didReceive response: UNNotificationResponse,
                                          withCompletionHandler completionHandler: @escaping () -> Void) {
        let request = response.notification.request
        if request.identifier.hasPrefix("betweenus-expense-"),
           let value = request.content.userInfo["expenseDate"] as? String,
           let id = UUID(uuidString: value) {
            Task { @MainActor [weak self] in self?.pendingDateID = id }
        }
        completionHandler()
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                          willPresent notification: UNNotification,
                                          withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list, .sound])
    }
}

private struct DateAlertRoute: Identifiable { let id: UUID }

/// Both panels live under one navigation title and one fixed segmented control.
private struct MemoriesAndPlacesView: View {
    private enum Section: Hashable { case memories, places }
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var section: Section = .memories
    @State private var visitedPlaces = false
    @State private var addDate = false
    @State private var addPlace = false
    @State private var filterPlaces = false

    var body: some View {
        VStack(spacing: 0) {
            Group {
                if typeSize.isAccessibilitySize { sections.pickerStyle(.menu) }
                else { sections.pickerStyle(.segmented) }
            }
            .accessibilityIdentifier("partner.memories.sections")
            .frame(maxWidth: 520)
            .padding(.horizontal, 18).padding(.vertical, 8)
            .frame(maxWidth: .infinity)
            .background(Color(uiColor: .systemGroupedBackground))
            .zIndex(1)

            ZStack {
                DatesView(embedded: true)
                    .modifier(MemoryPageVisibility(active: section == .memories))
                if visitedPlaces || section == .places {
                    PlacesView(embedded: true, active: section == .places,
                               addRequest: $addPlace, filterRequest: $filterPlaces)
                        .modifier(MemoryPageVisibility(active: section == .places))
                }
            }.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle(L(section == .memories ? "回忆" : "足迹"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if section == .memories {
                    NavigationLink {
                        JournalsView(capsules: false)
                    } label: { Label(L("日记"), systemImage: "book.closed") }
                } else {
                    Button(L("筛选"), systemImage: "line.3.horizontal.decrease") { filterPlaces = true }
                }
                Button(L(section == .memories ? "记录约会" : "添加地点"), systemImage: "plus") {
                    if section == .memories { addDate = true }
                    else { addPlace = true }
                }
            }
        }
        .sensoryFeedback(.selection, trigger: section)
        .onChange(of: section) { _, value in if value == .places { visitedPlaces = true } }
        .sheet(isPresented: $addDate) { DateEditor() }
    }

    private var sections: some View {
        Picker(L("回忆和足迹"), selection: $section) {
            Text(L("回忆")).tag(Section.memories)
            Text(L("足迹")).tag(Section.places)
        }
    }
}

private struct MemoryPageVisibility: ViewModifier {
    let active: Bool
    func body(content: Content) -> some View {
        content.opacity(active ? 1 : 0)
            .allowsHitTesting(active).accessibilityHidden(!active)
            .transaction(value: active) { $0.animation = nil }
    }
}


struct RootView: View {
    @ObservedObject var alerts: LocalAlertRouter
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    @Environment(WholeDiaryCoordinator.self) private var journal
    @EnvironmentObject private var account: PartnerAccount
    private var isLocked: Bool { workspace.device.locked }
    private var unlocked:Bool { workspace.device.unlocked }
    @Environment(\.scenePhase) private var scene
    @State private var authBusy = false
    @State private var unlockAttempt = UUID()
    @State private var unlockIssue:String?
    @State private var route: DateAlertRoute?
    private enum MainTab: Hashable { case home, plans, chat, memories, us }
    @State private var activeTab: MainTab = .home

    var body: some View {
        Group {
            if !isLocked || unlocked {
                if store.snapshot.archivedAt != nil {
                    NavigationStack { ArchiveHistoryView() }
                } else {
                    TabView(selection:$activeTab) {
                        Tab(L("首页"), systemImage: "house", value:MainTab.home) { NavigationStack { HomeView() } }
                        Tab(L("计划"), systemImage: "calendar", value:MainTab.plans) { NavigationStack { PlansView() } }
                        Tab(L("共享"), systemImage: "person.2", value:MainTab.chat) {
                            NavigationStack { PartnerChatHub() }
                        }
                        Tab(L("回忆"), systemImage: "photo.on.rectangle", value:MainTab.memories) { NavigationStack { MemoriesAndPlacesView() } }
                        Tab(L("我们"), systemImage: "heart", value:MainTab.us) { NavigationStack { SettingsView() } }
                    }
                }
            } else {
                ContentUnavailableView {
                    Label(L("伴侣"), systemImage: "lock.shield")
                } description: {
                    Text(unlockIssue ?? L("用面容、指纹或设备密码打开私人手帐。"))
                } actions: {
                    Button(L(authBusy ? "验证中…" : "解锁"), systemImage: "lock.open") { authenticate() }
                        .modifier(PartnerProminent()).disabled(authBusy)
                }
            }
        }
        .tint(themeColor(workspace.device.theme))
        .scrollDismissesKeyboard(.interactively)
        .overlay {
            if scene != .active && isLocked {
                Rectangle().fill(.background).ignoresSafeArea()
            }
        }
        .task { store.syncLocalAlerts(); openExpenseAlert() }
        .task(id: (scene == .active && (!isLocked || unlocked)) ? journal.generation : nil) {
            guard scene == .active, !isLocked || unlocked else {return}
            await journal.foreground(workspace:workspace,account:account)
        }
        .background {
            if scene == .active,!isLocked || unlocked,let session=account.session,
               SyncPilotWire.contactPreferredOrigin != nil {
                PrivateBackupRunner(session:session,cloud:workspace.privateCloud)
                    .id(PrivateArchive.digest(Data(session.token.utf8)))
            }
        }
        .onChange(of: store.nativeRevision) { _, _ in journal.revisionChanged(in:store);openExpenseAlert() }
        .onChange(of:ObjectIdentifier(store)) { _,_ in openExpenseAlert() }
        .onChange(of: alerts.pendingDateID) { _, _ in openExpenseAlert() }
        .onChange(of: unlocked) { _, _ in openExpenseAlert() }
        .onChange(of: store.snapshot.archivedAt) { _, archived in
            if archived != nil { route = nil; alerts.pendingDateID = nil }
        }
        .sheet(item: $route) { item in
            NavigationStack {
                DateDetail(id: item.id)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { route = nil } }
                    }
            }
        }
        .onChange(of: scene) { _, value in
            if value == .background {
                unlockAttempt = UUID()
                workspace.device.unlocked = false
                if isLocked { route = nil }
            }
            if value == .active { store.syncLocalAlerts(); openExpenseAlert() }
        }
        .task(id: errorKey) { await showReportedError() }
    }

    private var errorKey:String? {
        guard scene == .active,!isLocked || unlocked else {return nil}
        return store.error ?? workspace.original.error
    }

    @MainActor private func showReportedError() async {
        guard let message=errorKey else {return}
        let source=store.error != nil ? store : workspace.original
        for _ in 0..<30 {
            guard !Task.isCancelled,errorKey==message else {return}
            if let window=UIApplication.shared.connectedScenes.compactMap({$0 as? UIWindowScene})
                .first(where:{$0.activationState == .foregroundActive})?.keyWindow,
               var top=window.rootViewController {
                while let presented=top.presentedViewController {top=presented}
                if !(top is UIAlertController),!top.isBeingPresented,!top.isBeingDismissed,
                   top.viewIfLoaded?.window != nil {
                    let alert=UIAlertController(title:L("无法完成操作"),message:message,preferredStyle:.alert)
                    alert.addAction(UIAlertAction(title:L("好"),style:.cancel){ _ in
                        if source.error==message {source.error=nil}
                    })
                    top.present(alert,animated:true)
                    return
                }
            }
            do {try await Task.sleep(for:.milliseconds(180))} catch {return}
        }
    }

    private func openExpenseAlert() {
        guard scene == .active, let id = alerts.pendingDateID,
              !isLocked || unlocked,store.snapshot.archivedAt == nil,
              store.snapshot.dates.contains(where: { $0.id == id }) else { return }
        alerts.pendingDateID = nil
        route = DateAlertRoute(id: id)
    }

    private func authenticate() {
        guard !authBusy else { return }
        authBusy = true
        unlockIssue=nil
        let attempt = UUID()
        unlockAttempt = attempt
        Task { @MainActor in
            defer { authBusy = false }
            do {
                let accepted = try await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: L("解锁你的私人恋爱手帐"))
                guard unlockAttempt == attempt, scene != .background else { return }
                workspace.device.unlocked=accepted
            } catch {
                let quiet:[LAError.Code]=[.userCancel,.systemCancel,.appCancel]
                if unlockAttempt==attempt,(error as? LAError).map({!quiet.contains($0.code)}) ?? true {
                    // Surface sign-in errors on the lock screen rather than behind it.
                    unlockIssue=L(error.localizedDescription)
                }
            }
        }
    }
}

func themeColor(_ theme: String, filled: Bool = false) -> Color {
    let hex = ThemePalette.find(theme).hex
    return Color(uiColor: UIColor { traits in
        // Match the Android accent in dark mode without changing the saved palette or exports.
        let dark = traits.userInterfaceStyle == .dark
        let high = traits.accessibilityContrast == .high
        func channel(_ shift: UInt32) -> CGFloat {
            let base = CGFloat((hex >> shift) & 255) / 255
            if filled { return base * (high ? 0.77 : 0.96) }
            return dark ? base + (1 - base) * (high ? 0.62 : 0.46) : base * (high ? 0.8 : 1)
        }
        return UIColor(red: channel(16), green: channel(8), blue: channel(0), alpha: 1)
    })
}

extension Date {
    var diaryDay: String { formatted(.dateTime.year().month().day().locale(AppCopy.current.locale)) }
    var diaryStamp: String { formatted(.dateTime.year().month().day().hour().minute().locale(AppCopy.current.locale)) }
}

struct EntryLink: View {
    let title: String
    let subtitle: String
    let icon: String
    var tint: Color = .accentColor
    @Environment(\.dynamicTypeSize) private var typeSize
    var body: some View {
        HStack(alignment:typeSize.isAccessibilitySize ? .top : .center, spacing:12) {
            PartnerBadge(symbol: icon, color: tint)
            VStack(alignment:.leading,spacing:4) {
                Text(title).font(.body.weight(.medium))
                if !subtitle.isEmpty { Text(subtitle).font(.subheadline).foregroundStyle(Color.partnerDetail) }
            }.multilineTextAlignment(.leading).fixedSize(horizontal:false,vertical:true)
        }
        .frame(maxWidth:.infinity,minHeight:subtitle.isEmpty ? 44 : 52,alignment:.leading)
        .contentShape(Rectangle()).accessibilityElement(children:.combine)
    }
}

struct PhotoDraft {
    var importing = false
    var ids: [UUID] = []
    var data: [UUID: Data] = [:]
    init(_ ids: [UUID] = []) { self.ids = ids }
    mutating func insert(_ bytes: Data, limit: Int) {
        guard ids.count < limit else { return }
        let id = UUID()
        ids.append(id)
        data[id] = bytes
    }
    mutating func remove(_ id: UUID) {
        ids.removeAll { $0 == id }
        data.removeValue(forKey: id)
    }
}

struct DecodedDiaryPhoto: @unchecked Sendable {
    // CGImage is immutable. UIKit views and UIImage wrappers stay on the main actor.
    let image: CGImage
    var fromCache = false
}

private actor DiaryImageCache {
    static let shared = DiaryImageCache()
    private let cache: NSCache<NSString, CGImage> = {
        let cache = NSCache<NSString, CGImage>()
        cache.countLimit = 100
        cache.totalCostLimit = 24 * 1024 * 1024
        return cache
    }()

    private let decoders:OperationQueue = {
        let queue=OperationQueue()
        queue.maxConcurrentOperationCount=3;queue.qualityOfService = .userInitiated
        return queue
    }()

    private struct Request {
        let firstReader: UUID
        let operation: BlockOperation
        var readers: [UUID: CheckedContinuation<DecodedDiaryPhoto?, Never>]
    }
    private var pending: [String: Request] = [:]

    func read(url: URL, data: Data?, pixels: Int, cacheResult: Bool) async -> DecodedDiaryPhoto? {
        guard !Task.isCancelled else { return nil }
        var identity = "draft"
        if data == nil {
            guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path) else { return nil }
            let modified = (attrs[.modificationDate] as? Date)?.timeIntervalSinceReferenceDate.bitPattern ?? 0
            identity = "\(attrs[.systemFileNumber] ?? "-"):\(modified):\(attrs[.size] ?? "-")"
        }
        let key = "\(url.path)|\(identity)|\(pixels)|\(cacheResult)"
        if cacheResult, let image = cache.object(forKey: key as NSString) {
            return DecodedDiaryPhoto(image: image, fromCache: true)
        }
        let reader = UUID()
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                guard !Task.isCancelled else { continuation.resume(returning: nil); return }
                if pending[key] != nil {
                    pending[key]?.readers[reader] = continuation
                    return
                }
                let operation = BlockOperation {
                    let result = Self.decode(url: url, data: data, pixels: pixels)
                    Task { await self.finish(key: key, firstReader: reader, result: result, cacheResult: cacheResult) }
                }
                // A photo opened full screen takes precedence over queued grid thumbnails.
                operation.queuePriority = cacheResult ? .normal : .veryHigh
                pending[key] = Request(firstReader: reader, operation: operation, readers: [reader: continuation])
                decoders.addOperation(operation)
            }
        } onCancel: {
            Task { await self.cancel(key: key, reader: reader) }
        }
    }

    private func cancel(key: String, reader: UUID) {
        guard let continuation = pending[key]?.readers.removeValue(forKey: reader) else { return }
        if pending[key]?.readers.isEmpty == true {
            pending.removeValue(forKey: key)?.operation.cancel()
        }
        continuation.resume(returning: nil)
    }

    private func finish(key: String, firstReader: UUID, result: DecodedDiaryPhoto?, cacheResult: Bool) {
        // A cancelled decode may complete after the same tile has reappeared.
        guard pending[key]?.firstReader == firstReader, let request = pending.removeValue(forKey: key) else { return }
        if cacheResult, let image = result?.image {
            cache.setObject(image, forKey: key as NSString, cost: image.bytesPerRow * image.height)
        }
        for continuation in request.readers.values { continuation.resume(returning: result) }
    }

    nonisolated private static func decode(url:URL,data:Data?,pixels:Int) -> DecodedDiaryPhoto? {
        autoreleasepool {
            let options = [kCGImageSourceShouldCache: false] as CFDictionary
            let source = data.flatMap { CGImageSourceCreateWithData($0 as CFData, options) }
                ?? CGImageSourceCreateWithURL(url as CFURL, options)
            guard let source, let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceThumbnailMaxPixelSize: pixels
            ] as CFDictionary) else { return nil }
            return DecodedDiaryPhoto(image: image)
        }
    }
}

struct DiaryPhoto: View {
    @Environment(DiaryStore.self) private var store
    let id: UUID
    var data: Data? = nil
    var side: CGFloat = 76
    var sourceURL:URL?=nil
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var displayScale
    @State private var thumbnail: (key: String, image: UIImage)?

    var body: some View {
        let url = sourceURL ?? store.mediaURL(id)
        let pixels = min(660, max(32, Int((side * displayScale / 32).rounded(.up)) * 32))
        let key = "\(url.path)|\(data != nil)|\(pixels)"
        Group {
            if let thumbnail, thumbnail.key == key {
                Image(uiImage: thumbnail.image).resizable().scaledToFill()
            } else {
                Rectangle().fill(.quaternary).overlay { Image(systemName: "photo").foregroundStyle(.secondary) }
            }
        }
        .frame(width: side, height: side)
        .clipShape(.rect(cornerRadius: 12))
        .accessibilityLabel(L("照片"))
        .task(id: key) {
            let result = await DiaryImageCache.shared.read(url: url, data: data, pixels: pixels, cacheResult: true)
            guard !Task.isCancelled else { return }
            guard let result else { thumbnail = nil; return }
            if thumbnail?.key == key, thumbnail?.image.cgImage === result.image { return }
            let fade = !reduceMotion && !result.fromCache && thumbnail?.key != key
            withAnimation(fade ? .easeOut(duration: 0.16) : nil) {
                thumbnail = (key, UIImage(cgImage: result.image))
            }
        }
    }
}

struct PhotoEditor: View {
    @Environment(DiaryStore.self) private var store
    @Binding var value: PhotoDraft
    var limit = 20
    var label = "添加照片"
    var allowsCamera = true
    @State private var showingCamera = false
    @State private var selection: [PhotosPickerItem] = []
    @State private var busy = false

    var body: some View {
        if !value.ids.isEmpty {
            ScrollView(.horizontal) {
                LazyHStack(spacing: 12) {
                    ForEach(value.ids, id: \.self) { id in
                        DiaryPhoto(id: id, data: value.data[id]).overlay(alignment: .topTrailing) {
                            Button(L("移除照片"), systemImage: "xmark.circle.fill") { value.remove(id) }
                                .labelStyle(.iconOnly).buttonStyle(.bordered).buttonBorderShape(.circle)
                                .accessibilityLabel(L("移除照片"))
                        }
                    }
                }
            }.scrollIndicators(.hidden)
        }
        PhotosPicker(selection: $selection, maxSelectionCount: max(1, limit - value.ids.count),
                     matching: .images, photoLibrary: .shared()) {
            if busy { ProgressView(L("正在导入…")) }
            else { Label(L(label), systemImage: "photo.on.rectangle.angled") }
        }
        .disabled(busy || value.ids.count >= limit)
        .onChange(of: selection) { _, selected in
            guard !selected.isEmpty else { return }
            busy = true; value.importing = true
            Task { @MainActor in
                defer { busy = false; value.importing = false; selection = [] }
                for item in selected {
                    do {
                        guard let raw = try await item.loadTransferable(type: Data.self) else {
                            throw DiaryError.invalid(L("照片没有下载到设备，或不可读取。"))
                        }
                        let jpeg = try await Task.detached(priority: .userInitiated) { try DiaryStore.normalizedPhoto(raw) }.value
                        guard !Task.isCancelled else { return }
                        value.insert(jpeg, limit: limit)
                    } catch { store.report(error) }
                }
            }
        }
        if allowsCamera {
            Button(L("拍照"), systemImage: "camera") { requestCamera() }
                .disabled(busy || value.ids.count >= limit)
                .fullScreenCover(isPresented: $showingCamera) {
                    GiftCamera { result in
                        showingCamera = false
                        switch result {
                        case .cancelled: break
                        case .failed: store.report(DiaryError.invalid(L("无法读取拍摄的照片。")))
                        case .photo(let photo): insertCaptured(photo)
                        }
                    }.ignoresSafeArea()
                }
        }
    }

    private func requestCamera() {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            store.report(DiaryError.invalid(L("此设备没有可用的相机，请从相册选图。")))
            return
        }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            let allowed: Bool
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: allowed = true
            case .notDetermined: allowed = await AVCaptureDevice.requestAccess(for: .video)
            default: allowed = false
            }
            if allowed { showingCamera = true }
            else { store.report(DiaryError.invalid(L("相机权限未开启，请从相册选图或在系统设置中允许相机访问。"))) }
        }
    }

    private func insertCaptured(_ photo:UIImage) {
        guard !busy,value.ids.count<limit else {return}
        busy=true;value.importing=true
        Task { @MainActor in
            defer {busy=false;value.importing=false}
            guard let jpeg=await CapturedPhotoJPEG.convert(photo) else {
                store.report(DiaryError.invalid(L("无法读取拍摄的照片。")));return
            }
            if !Task.isCancelled {value.insert(jpeg,limit:limit)}
        }
    }

}

enum CapturedPhotoJPEG {
    static func convert(_ photo:UIImage) async -> Data? {
        await Task.detached(priority:.userInitiated) {
            let longest=max(photo.size.width,photo.size.height)
            guard longest.isFinite,longest>0 else {return nil}
            let ratio=min(1,2200/longest)
            let size=CGSize(width:max(1,(photo.size.width*ratio).rounded(.down)),height:max(1,(photo.size.height*ratio).rounded(.down)))
            let format=UIGraphicsImageRendererFormat()
            format.opaque=true;format.scale=1
            return UIGraphicsImageRenderer(size:size,format:format).jpegData(withCompressionQuality:0.85) { result in
                result.cgContext.setFillColor(UIColor.white.cgColor)
                result.cgContext.fill(CGRect(origin:.zero,size:size))
                photo.draw(in:CGRect(origin:.zero,size:size))
            }
        }.value
    }
}

private struct PhotoOrigin: Hashable {
    let id: UUID
    let month: Date?
}
struct PhotoSelection: Identifiable {
    let id: UUID
    let ids: [UUID]
    var month: Date? = nil
    var files:[UUID:URL]=[:]
}

struct PhotoStrip: View {
    @Namespace private var photoSpace
    var ids: [UUID]
    @State private var selected: PhotoSelection?

    private var uniqueIDs: [UUID] {
        var seen = Set<UUID>()
        return ids.filter { seen.insert($0).inserted }
    }

    var body: some View {
        let ordered = uniqueIDs
        if !ordered.isEmpty {
            ScrollView(.horizontal) {
                LazyHStack(spacing: 9) {
                    ForEach(ordered, id: \.self) { id in
                        Button { selected = PhotoSelection(id: id, ids: ordered) } label: { DiaryPhoto(id: id) }
                            .buttonStyle(DiaryTileStyle())
                            .matchedTransitionSource(id: PhotoOrigin(id: id, month: nil), in: photoSpace)
                    }
                }.padding(.vertical, 3)
            }.scrollIndicators(.hidden)
            .fullScreenCover(item: $selected) { selection in
                PhotoPresentation(selection: selection, space: photoSpace)
            }
        }
    }
}

private struct PhotoPresentation: View {
    @Environment(\.accessibilityReduceMotion) private var reduced
    let selection: PhotoSelection
    let space: Namespace.ID
    var body: some View {
        if reduced { PhotoFullscreen(selection: selection) }
        else {
            PhotoFullscreen(selection: selection)
                .navigationTransition(.zoom(sourceID: PhotoOrigin(id: selection.id, month: selection.month), in: space))
        }
    }
}

struct PhotoFullscreen: View {
    @Environment(\.dismiss) private var dismiss
    let selection: PhotoSelection
    @State private var page: UUID

    init(selection: PhotoSelection) {
        self.selection = selection
        _page = State(initialValue: selection.id)
    }

    var body: some View {
        NavigationStack {
            TabView(selection: $page) {
                ForEach(selection.ids, id: \.self) { id in
                    DiaryPhotoPage(id:id,active:page==id,sourceURL:selection.files[id])
                        .tag(id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: selection.ids.count > 1 ? .automatic : .never))
            .background(.black)
            .navigationTitle(selection.ids.count > 1 ? "\((selection.ids.firstIndex(of: page) ?? 0) + 1) / \(selection.ids.count)" : L("照片"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbarBackground(Color.black, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("关闭")) { dismiss() } } }
        }
    }
}

private struct DiaryPhotoPage: View {
    @Environment(DiaryStore.self) private var store
    let id: UUID
    let active: Bool
    let sourceURL:URL?
    @State private var image: UIImage?
    @State private var missing = false
    @State private var scale: CGFloat = 1
    @GestureState private var pinch: CGFloat = 1
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        GeometryReader { box in
            let zoom = min(max(scale * pinch, 1), 4)
            Group {
                if let image {
                    // At base zoom do not lay a horizontal ScrollView over the page swipe.
                    if scale > 1 {
                        ScrollView([.horizontal, .vertical]) {
                            Image(uiImage: image).resizable().scaledToFit()
                                .frame(width: box.size.width * zoom, height: box.size.height * zoom)
                        }.scrollIndicators(.hidden)
                    } else {
                        Image(uiImage: image).resizable().scaledToFit()
                            .frame(width: box.size.width, height: box.size.height)
                            .scaleEffect(zoom)
                    }
                } else if missing {
                    ContentUnavailableView(L("找不到照片"), systemImage: "photo").foregroundStyle(.white)
                } else {
                    ProgressView().tint(.white)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .frame(width: box.size.width, height: box.size.height)
            .clipped()
            .contentShape(Rectangle())
            .simultaneousGesture(MagnifyGesture().updating($pinch) { gesture, value, _ in
                value = gesture.magnification
            }.onEnded { gesture in
                scale = min(max(scale * gesture.magnification, 1), 4)
            })
            .onTapGesture(count: 2) { withAnimation(reduceMotion ? nil : .smooth(duration: 0.25)) { scale = scale > 1 ? 1 : 2 } }
        }
        .task(id: active) {
            guard active else { image = nil; missing = false; scale = 1; return }
            let result = await DiaryImageCache.shared.read(url: sourceURL ?? store.mediaURL(id), data: nil,
                                                          pixels: 2200, cacheResult: false)
            guard !Task.isCancelled else { return }
            image = result.map { UIImage(cgImage: $0.image) }
            missing = result == nil
        }
    }
}

struct PhotoWall: View {
    @Environment(DiaryStore.self) private var store
    @Environment(DiaryWorkspace.self) private var workspace
    var dates: [DateEntry]
    @State private var selected: PhotoSelection?
    @Namespace private var photoSpace
    private var grid: [GridItem] { [GridItem(.adaptive(minimum: 96), spacing: 5)] }
    private struct Month: Identifiable {
        let id: Date
        let ids:[UUID]
        let files:[UUID:URL]
    }
    private var albums: [Month] {
        let calendar = DiaryCalendar.calendar
        var events:[(at: Date, ids: [UUID], owner: DiaryStore)]=dates.filter{!$0.photos.isEmpty}.map{($0.when,$0.photos,store)}
        for expense in workspace.original.snapshot.expenses where expense.kind == .gift {
            if let photos=expense.photos,!photos.isEmpty {events.append((expense.date,photos,workspace.original))}
        }
        var grouped:[Date:[UUID]]=[:], files:[Date:[UUID:URL]]=[:]
        for event in events.sorted(by:{$0.at>$1.at}) {
            guard let month=calendar.dateInterval(of:.month,for:event.at)?.start else {continue}
            for id in event.ids where files[month]?[id]==nil {
                grouped[month,default:[]].append(id)
                files[month,default:[:]][id]=event.owner.mediaURL(id)
            }
        }
        return grouped.keys.sorted(by:>).map{Month(id:$0,ids:grouped[$0] ?? [],files:files[$0] ?? [:])}
    }

    var body: some View {
        let months = albums
        if months.isEmpty {
            ContentUnavailableView(L("暂时没有照片"), systemImage: "photo.on.rectangle",
                                   description: Text(L("约会和礼物的照片都会在这里显示。")))
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    ForEach(months) { month in
                        VStack(alignment: .leading, spacing: 10) {
                            Text(month.id.formatted(.dateTime.year().month().locale(AppCopy.current.locale))).font(.title3.bold())
                            LazyVGrid(columns: grid, spacing: 5) {
                                ForEach(month.ids, id: \.self) { id in
                                    Button {
                                        selected = PhotoSelection(id:id,ids:month.ids,month:month.id,files:month.files)
                                    } label: {
                                        Color.clear.aspectRatio(1, contentMode: .fit)
                                            .overlay { GeometryReader { geometry in
                                                DiaryPhoto(id:id,side:max(1,geometry.size.width),sourceURL:month.files[id])
                                            } }
                                    }.buttonStyle(DiaryTileStyle())
                                        .matchedTransitionSource(id: PhotoOrigin(id: id, month: month.id), in: photoSpace)
                                }
                            }
                        }
                    }
                }.padding()
            }.fullScreenCover(item: $selected) { selection in
                PhotoPresentation(selection: selection, space: photoSpace)
            }
        }
    }
}

struct PlaceFields: View {
    @Environment(DiaryStore.self) private var store
    @Binding var id: UUID?
    @Binding var name: String
    @Binding var city: String
    @Binding var mapChoice: MapPlaceChoice?
    var required = true
    @State private var showMap = false

    var body: some View {
        Picker(L("已有地点"), selection: $id) {
            Text(L(required ? "选一个新地点" : "暂不选 / 新地点")).tag(nil as UUID?)
            ForEach(store.snapshot.places.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }) { place in
                Text(place.calendarLabel ?? place.name).tag(Optional(place.id))
            }
        }
        .onChange(of: id) { _, value in if value != nil { mapChoice = nil } }
        Button(L("在 Apple 地图搜索"), systemImage: "map") { showMap = true }
            .sheet(isPresented: $showMap) {
                MapSearchPicker { choice in
                    mapChoice = choice
                    id = nil
                }
            }
        if let mapChoice {
            EntryLink(title: mapChoice.name, subtitle: mapChoice.address ?? mapChoice.city, icon: "mappin.circle.fill")
            Button(L("改为手动记录")) {
                name = mapChoice.name
                city = mapChoice.city
                self.mapChoice = nil
            }
        } else if id == nil {
            TextField(L(required ? "或手动填写地点名称" : "或手动填写地点名称（可选）"), text: $name)
            TextField(L("城市（可选）"), text: $city)
        }
    }
}

struct EditorActions: ToolbarContent {
    let save: () -> Void
    let cancel: () -> Void
    var disabled = false
    var body: some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) {
            Button(L("取消"), systemImage: "xmark", action: cancel)
                .labelStyle(.iconOnly)
                .accessibilityIdentifier("partner.editor.cancel")
        }
        ToolbarItem(placement: .confirmationAction) {
            Button(L("保存"), systemImage: "checkmark", action: save)
                .labelStyle(.iconOnly).modifier(PartnerProminent())
                .accessibilityIdentifier("partner.editor.save")
                .disabled(disabled)
        }
    }
}


/// Kept separate from the shared diary lifecycle. Backgrounding or locking
/// destroys this task and cancels file preparation and any network request.
private struct PrivateBackupRunner:View {
    let session:PartnerAccount.Session
    let cloud:PrivateCloudBackup
    @Environment(DiaryWorkspace.self) private var workspace
    @EnvironmentObject private var account:PartnerAccount

    var body:some View {
        Color.clear.frame(width:0,height:0)
            .accessibilityHidden(true)
            .task(id:cloud.revision) {await cloud.foreground(session,account:account,workspace:workspace)}
            .task(id:cloud.enabled) {
                guard cloud.enabled else {return}
                var signal=SyncPilotWire.JournalRetry()
                for await link in SyncPilotWire.pathChanges() where signal.changed(to:link) {
                    guard !Task.isCancelled,account.session==session else {return}
                    cloud.request()
                }
            }
            .onChange(of:workspace.original.nativeRevision) { _,_ in cloud.changed() }
            .onReceive(NotificationCenter.default.publisher(for:PrivateTracks.changed)) { _ in
                cloud.changed(tracksChanged:true)
            }
    }
}
