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
    @StateObject private var journal=WholeDiaryCoordinator()
    @StateObject private var account = PartnerAccount()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var requireAccount = false
    private let enrollmentPreference = "partner.require-account-on-this-install.v1"
    @State private var bootError: String?

    var body: some Scene {
        WindowGroup {
            Group {
                if let workspace {
                    Group {
                        if requireAccount && (account.session == nil || account.arrival) {
                            NavigationStack { AccountWelcomeView(canClose: false) }
                                .transition(.opacity)
                        } else {
                            RootView(alerts: alerts).id(ObjectIdentifier(workspace.active))
                                .environment(workspace.active).environment(workspace).environmentObject(journal)
                                .transition(.opacity)
                        }
                    }
                    .environmentObject(account)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.31), value: account.session != nil && !account.arrival)
                    .tint(themeColor(workspace.active.snapshot.profile.theme))
                    .onChange(of: account.session) { _, _ in journal.authChanged(workspace: workspace) }
                } else if let bootError {
                    ContentUnavailableView {
                        Label(L("无法打开手帐"), systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(LF("{0}\n没有删除或重置本地数据。", L(bootError)))
                    } actions: {
                        Button(L("重试"), action: open).buttonStyle(.borderedProminent)
                    }
                } else {
                    ProgressView(L("正在打开本地手帐…"))
                }
            }.task {
                if workspace == nil && bootError == nil { open() }
            }
        }
    }

    private func open() {
        bootError = nil
        do {
            let preferences = UserDefaults.standard
            let persisted = preferences.object(forKey: enrollmentPreference) as? Bool
            let support = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                      appropriateFor: nil, create: true)
            // Determine the install cohort before DiaryStore can create an empty store.
            let oldStore = support.appendingPathComponent("BetweenUs/Diary.store").path
            let required = persisted ?? !FileManager.default.fileExists(atPath: oldStore)
            let opened = try DiaryStore()
            if persisted == nil { preferences.set(required, forKey: enrollmentPreference) }
            requireAccount = required
            // A keychain read problem should not take existing private, offline records away.
            try? account.readStoredSession()
            AppCopy.current = opened.snapshot.profile.language ?? .simplified
            workspace = DiaryWorkspace(local:opened)
        } catch { bootError = error.localizedDescription }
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
    @EnvironmentObject private var journal: WholeDiaryCoordinator
    private var isLocked: Bool { workspace.original.snapshot.profile.locked || store.snapshot.profile.locked }
    @Environment(\.scenePhase) private var scene
    @State private var unlocked = false
    @State private var authBusy = false
    @State private var unlockAttempt = UUID()
    @State private var language = AppCopy.current
    @State private var route: DateAlertRoute?
    private enum MainTab: Hashable { case home, plans, chat, memories, us }
    @State private var activeTab: MainTab = .home
    @State private var tabBeforeChat: MainTab = .home

    var body: some View {
        Group {
            if !isLocked || unlocked {
                if store.snapshot.archivedAt != nil {
                    NavigationStack { ArchiveHistoryView() }
                } else {
                    TabView(selection:$activeTab) {
                        Tab(L("首页"), systemImage: "house", value:MainTab.home) { NavigationStack { HomeView() } }
                        Tab(L("计划"), systemImage: "calendar", value:MainTab.plans) { NavigationStack { PlansView() } }
                        Tab(L("聊天"), systemImage: "bubble.left.and.bubble.right", value:MainTab.chat) {
                            NavigationStack { ContactFeatureView(mode:.chat,leaveChat:{ activeTab=tabBeforeChat }) }
                        }
                        Tab(L("回忆"), systemImage: "photo.on.rectangle", value:MainTab.memories) { NavigationStack { MemoriesAndPlacesView() } }
                        Tab(L("我们"), systemImage: "heart", value:MainTab.us) { NavigationStack { SettingsView() } }
                    }.onChange(of:activeTab) { _, next in if next != .chat { tabBeforeChat=next } }
                }
            } else {
                ContentUnavailableView {
                    Label(L("伴侣"), systemImage: "lock.shield")
                } description: {
                    Text(L("用面容、指纹或设备密码打开私人手帐。"))
                } actions: {
                    Button(L(authBusy ? "验证中…" : "解锁"), systemImage: "lock.open") { authenticate() }
                        .buttonStyle(.borderedProminent).disabled(authBusy)
                }
            }
        }
        .id(language)
        .environment(\.locale, language.locale)
        .onChange(of: store.snapshot.profile.language) { _, value in
            let resolved = value ?? .simplified
            AppCopy.current = resolved
            language = resolved
        }
        .tint(themeColor(store.snapshot.profile.theme))
        .overlay {
            if scene != .active && isLocked {
                Rectangle().fill(.background).ignoresSafeArea()
            }
        }
        .task { store.syncLocalAlerts(); openExpenseAlert() }
        .task(id: (scene == .active && (!isLocked || unlocked)) ? journal.generation : nil) {
            guard scene == .active, !isLocked || unlocked else {return}
            await journal.foreground(workspace:workspace)
        }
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
                unlocked = false
                if isLocked { route = nil }
            }
            if value == .active { store.syncLocalAlerts(); openExpenseAlert() }
        }
        .onChange(of: isLocked) { _, value in if value { unlocked = false; route = nil } }
        .alert(L("无法完成操作"), isPresented: Binding(get: { store.error != nil }, set: { if !$0 { store.error = nil } })) {
            Button(L("好"), role: .cancel) { store.error = nil }
        } message: { Text(store.error ?? "") }
    }

    private func openExpenseAlert() {
        guard scene == .active, let id = alerts.pendingDateID,
              !isLocked || unlocked else { return }
        alerts.pendingDateID = nil
        guard store.snapshot.archivedAt == nil, store.snapshot.dates.contains(where: { $0.id == id }) else { return }
        route = DateAlertRoute(id: id)
    }

    private func authenticate() {
        guard !authBusy else { return }
        authBusy = true
        let attempt = UUID()
        unlockAttempt = attempt
        Task { @MainActor in
            defer { authBusy = false }
            do {
                let accepted = try await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: L("解锁你的私人恋爱手帐"))
                guard unlockAttempt == attempt, scene != .background else { return }
                unlocked = accepted
            } catch {
                if unlockAttempt == attempt && (error as? LAError)?.code != .userCancel { store.report(error) }
            }
        }
    }
}

func themeColor(_ theme: String) -> Color {
    let hex = ThemePalette.find(theme).hex
    return Color(red: Double((hex >> 16) & 255) / 255,
                 green: Double((hex >> 8) & 255) / 255, blue: Double(hex & 255) / 255)
}

extension Date {
    var diaryDay: String { formatted(.dateTime.year().month().day().locale(AppCopy.current.locale)) }
    var diaryStamp: String { formatted(.dateTime.year().month().day().hour().minute().locale(AppCopy.current.locale)) }
}

struct EntryLink: View {
    let title: String
    let subtitle: String
    let icon: String
    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.body.weight(.medium))
                if !subtitle.isEmpty { Text(subtitle).font(.subheadline).foregroundStyle(.secondary) }
            }
        } icon: {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold)).foregroundStyle(.tint)
                .frame(width: 30, height: 30)
                .background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 8))
                .accessibilityHidden(true)
        }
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

private struct DecodedDiaryPhoto: @unchecked Sendable {
    // CGImage is immutable. UIKit views and UIImage wrappers stay on the main actor.
    let image: CGImage
}

private actor DiaryImageCache {
    static let shared = DiaryImageCache()
    private let cache: NSCache<NSString, CGImage> = {
        let cache = NSCache<NSString, CGImage>()
        cache.countLimit = 100
        cache.totalCostLimit = 24 * 1024 * 1024
        return cache
    }()

    func read(url: URL, data: Data?, pixels: Int, cacheResult: Bool) -> DecodedDiaryPhoto? {
        if Task.isCancelled { return nil }
        return autoreleasepool {
            let attrs = data == nil ? try? FileManager.default.attributesOfItem(atPath: url.path) : nil
            let identity = data == nil
                ? "\(attrs?[.systemFileNumber] ?? "-"):\(attrs?[.modificationDate] ?? "-"):\(attrs?[.size] ?? "-")"
                : "draft"
            let key = "\(url.path)|\(identity)|\(pixels)" as NSString
            if cacheResult, let image = cache.object(forKey: key) { return DecodedDiaryPhoto(image: image) }
            let options = [kCGImageSourceShouldCache: false] as CFDictionary
            let source = data.flatMap { CGImageSourceCreateWithData($0 as CFData, options) }
                ?? CGImageSourceCreateWithURL(url as CFURL, options)
            guard let source, let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceThumbnailMaxPixelSize: pixels
            ] as CFDictionary) else { return nil }
            if cacheResult { cache.setObject(image, forKey: key, cost: image.bytesPerRow * image.height) }
            return DecodedDiaryPhoto(image: image)
        }
    }
}

struct DiaryPhoto: View {
    @Environment(DiaryStore.self) private var store
    let id: UUID
    var data: Data? = nil
    var side: CGFloat = 76
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var thumbnail: UIImage?

    var body: some View {
        Group {
            if let thumbnail {
                Image(uiImage: thumbnail).resizable().scaledToFill()
            } else {
                Rectangle().fill(.quaternary).overlay { Image(systemName: "photo").foregroundStyle(.secondary) }
            }
        }
        .frame(width: side, height: side)
        .clipShape(.rect(cornerRadius: 12))
        .accessibilityLabel(L("照片"))
        .task(id: "\(id)-\(Int(side))") {
            thumbnail = nil
            let image = await DiaryImageCache.shared.read(url: store.mediaURL(id), data: data,
                                                         pixels: Int(min(660, side * 3)), cacheResult: true)
            guard !Task.isCancelled, let image else { return }
            let loaded = UIImage(cgImage: image.image)
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { thumbnail = loaded }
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
                HStack(spacing: 12) {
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

    private func insertCaptured(_ photo: UIImage) {
        guard value.ids.count < limit else { return }
        let dimension = max(photo.size.width, photo.size.height)
        guard dimension.isFinite && dimension > 0 else {
            store.report(DiaryError.invalid(L("无法读取拍摄的照片。"))); return
        }
        let factor = min(1, 2200 / dimension)
        let size = CGSize(width: max(1, floor(photo.size.width * factor)),
                          height: max(1, floor(photo.size.height * factor)))
        let format = UIGraphicsImageRendererFormat()
        format.opaque = true
        format.scale = 1
        let jpeg = UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.85) { context in
            UIColor.white.setFill()
            context.cgContext.fill(CGRect(origin: .zero, size: size))
            photo.draw(in: CGRect(origin: .zero, size: size))
        }
        value.insert(jpeg, limit: limit)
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
                    DiaryPhotoPage(id: id, active: page == id)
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
            let result = await DiaryImageCache.shared.read(url: store.mediaURL(id), data: nil,
                                                          pixels: 2200, cacheResult: false)
            guard !Task.isCancelled else { return }
            image = result.map { UIImage(cgImage: $0.image) }
            missing = result == nil
        }
    }
}

struct PhotoWall: View {
    @Environment(DiaryStore.self) private var store
    var dates: [DateEntry]
    @State private var selected: PhotoSelection?
    @Namespace private var photoSpace
    private var grid: [GridItem] { [GridItem(.adaptive(minimum: 96), spacing: 5)] }
    private struct Month: Identifiable {
        let id: Date
        let ids: [UUID]
    }
    private var albums: [Month] {
        let calendar = DiaryCalendar.calendar
        var events: [(at: Date, ids: [UUID])] = dates.filter { !$0.photos.isEmpty }.map { ($0.when, $0.photos) }
        for expense in store.snapshot.expenses where expense.kind == .gift {
            if let photos = expense.photos, !photos.isEmpty { events.append((expense.date, photos)) }
        }
        // Group one sorted pass instead of sorting all events again for every visible month and tap.
        var grouped: [Date: [UUID]] = [:]
        var known: [Date: Set<UUID>] = [:]
        for event in events.sorted(by: { $0.at > $1.at }) {
            guard let month = calendar.dateInterval(of: .month, for: event.at)?.start else { continue }
            for id in event.ids where known[month, default: []].insert(id).inserted {
                grouped[month, default: []].append(id)
            }
        }
        return grouped.keys.sorted(by: >).map { Month(id: $0, ids: grouped[$0] ?? []) }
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
                                        selected = PhotoSelection(id: id, ids: month.ids, month: month.id)
                                    } label: {
                                        Color.clear.aspectRatio(1, contentMode: .fit)
                                            .overlay { GeometryReader { geometry in
                                                DiaryPhoto(id: id, side: max(1, geometry.size.width))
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
        ToolbarItem(placement: .cancellationAction) { Button(L("取消"), action: cancel) }
        ToolbarItem(placement: .confirmationAction) { Button(L("保存"), action: save).disabled(disabled) }
    }
}

