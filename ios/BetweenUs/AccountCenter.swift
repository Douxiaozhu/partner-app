import SwiftUI
import PhotosUI
import CoreTransferable
import UniformTypeIdentifiers
import ImageIO
import UIKit
import Combine

@MainActor
final class PartnerAccount: ObservableObject {
    typealias Wire = SyncPilotWire
    struct Session: Codable, Equatable {
        let username: String
        let token: String
    }

    let chatComposer = ContactChat.ComposerMemory()
    private var deletedOwners: Set<String> = []
    @Published private(set) var session: Session?
    @Published private(set) var profile: Wire.AccountProfile?
    @Published private(set) var loading = false
    @Published private(set) var loadError: String?
    @Published private(set) var newlyCreated = false
    @Published private(set) var arrival = false
    func finishArrival() { arrival = false }
    @Published private(set) var passwordConfigured: Bool?

    func signOut() async throws -> Bool {
        guard let previous=session else {return true}
        try SharedKeychain.put("session",nil)
        chatComposer.discardAccount(previous.username)
        try readStoredSession()
        return (try? await Wire.shared(.logout,body:Data("{}".utf8),token:previous.token)) != nil
    }

    func readStoredSession() throws {
        restoreSession(try Self.storedSession())
    }

    nonisolated static func storedSession() throws -> Session? {
        let saved: Session?
        if let raw = try SharedKeychain.get("session") {
            let current = try JSONDecoder().decode(Session.self, from: Data(raw.utf8))
            guard try SharedCipher.username(current.username) == current.username,
                  try Wire.key(current.token) == current.token else {
                throw Wire.Problem(status: 0, code: "login_required")
            }
            saved = current
        } else { saved = nil }
        return saved
    }

    func restoreSession(_ saved:Session?) {
        applySession(saved.flatMap { deletedOwners.contains($0.username) ? nil : $0 })
    }

    func retireDeletedAccount(_ username: String) {
        deletedOwners.insert(username)
        chatComposer.discardAccount(username)
        if session?.username==username { applySession(nil) }
    }

    private func applySession(_ saved: Session?) {
        chatComposer.updateAccount(saved?.username)
        if session != saved {
            profile = nil
            passwordConfigured = nil
            loadError = nil
            loading = false
            newlyCreated = false
            arrival = false
            session = saved
        }
    }

    func observeChatBinding(username: String, token: String, space: String?, replacing former: String? = nil) {
        guard session == Session(username: username, token: token) else { return }
        chatComposer.observeBinding(owner: username, space: space, onlyIfSpace: former)
    }

    private struct PendingSignup: Codable {
        let key: String
        let salt: String
    }

    func register(name: String, number: String, password: String, confirmation: String) async throws {
        let number = try Wire.accountNumber(number), name = try Wire.displayName(name)
        let value = try Wire.Password.validatedNew(password, confirmation: confirmation)
        let pendingName = "pending-password-account:" + number
        let pending: PendingSignup
        let storedSignup = try SharedKeychain.get(pendingName)
        if let raw = storedSignup {
            pending = try JSONDecoder().decode(PendingSignup.self, from: Data(raw.utf8))
        } else {
            pending = PendingSignup(key: try SharedCipher.newKey(), salt: String(try SharedCipher.newKey().prefix(32)))
            try SharedKeychain.put(pendingName, String(decoding: JSONEncoder().encode(pending), as: UTF8.self))
        }
        let proof = try await Wire.Password.derive(value, salt: pending.salt)
        do {
            let reply = try await Wire.registerWithPassword(displayName: name, number: number, recoveryKey: pending.key,
                                                             salt: pending.salt, proof: proof)
            try use(reply, key: pending.key, wasNew: true)
            passwordConfigured = true
            try? SharedKeychain.put(pendingName, nil)
        } catch let problem as Wire.Problem where problem.code == "account_number_taken" {
            guard storedSignup != nil else {
                try? SharedKeychain.put(pendingName, nil)
                throw problem
            }
            // Only resume a lost registration response for this exact on-device request.
            guard let currentSalt = try? await Wire.fetchPasswordSalt(number: number), currentSalt == pending.salt else {
                throw problem
            }
            let reply = try await Wire.passwordLogin(number: number, password: value, salt: currentSalt)
            try use(reply, key: pending.key, wasNew: true)
            passwordConfigured = true
            try? SharedKeychain.put(pendingName, nil)
        }
    }

    func signIn(number: String, password: String) async throws {
        let id = try Wire.accountNumber(number)
        let value = try Wire.Password.normalized(password)
        let salt = try await Wire.fetchPasswordSalt(number: id)
        let reply = try await Wire.passwordLogin(number: id, password: value, salt: salt)
        let slot = "pending-password-account:" + id
        var matched: String?
        if let raw = try? SharedKeychain.get(slot),
           let pending = try? JSONDecoder().decode(PendingSignup.self, from: Data(raw.utf8)),
           pending.salt == salt { matched = try Wire.key(pending.key) }
        try use(reply, key: matched)
        if matched != nil { try? SharedKeychain.put(slot, nil) }
        passwordConfigured = true
    }

    func changePassword(new: String, confirmation: String, current: String?, recovery: String?) async throws {
        guard let identity = session else { throw Wire.Problem(status: 401, code: "login_required") }
        guard let number = profile?.accountNumber else { throw Wire.Problem(status: 0, code: "invalid_account_number") }
        let value = try Wire.Password.validatedNew(new, confirmation: confirmation)
        let salt = String(try SharedCipher.newKey().prefix(32))
        let proof = try await Wire.Password.derive(value, salt: salt)
        var currentProof: String?
        if let current {
            let existingSalt = try await Wire.fetchPasswordSalt(number: number)
            currentProof = try await Wire.Password.derive(current, salt: existingSalt)
        }
        let recoveryKey = try recovery.map(Wire.key)
        guard session == identity else { throw CancellationError() }
        try await Wire.updatePassword(number: number, salt: salt, proof: proof, currentProof: currentProof,
                                      recoveryKey: recoveryKey, token: identity.token)
        guard session == identity else { throw CancellationError() }
        passwordConfigured = true
    }

    func signIn(identifier: String, rawKey: String) async throws {
        let id = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalized = id.first?.isNumber == true ? try Wire.accountNumber(id) : try SharedCipher.username(id)
        let key = try Wire.key(rawKey)
        let reply = try await loginReply(identifier: normalized, key: key)
        try use(reply, key: key, legacyFallback: normalized.first?.isNumber == false ? normalized : nil)
    }

    private func loginReply(identifier: String, key: String) async throws -> Wire.SharedReply {
        try await Wire.shared(.login, body: JSONEncoder().encode(["username": identifier, "key": key]))
    }

    private func use(_ reply: Wire.SharedReply, key: String?, wasNew: Bool = false, legacyFallback: String? = nil) throws {
        guard reply.ok != false, let username = reply.username ?? legacyFallback, let token = reply.session,
              try SharedCipher.username(username) == username, try Wire.key(token) == token else {
            throw Wire.Problem(status: 200, code: "unexpected_response")
        }
        let saved = Session(username: username, token: token)
        if let key { try SharedKeychain.put("account:" + username, key) }
        try SharedKeychain.put("session", String(decoding: JSONEncoder().encode(saved), as: UTF8.self))
        try readStoredSession()
        newlyCreated = wasNew
        arrival = true
    }

    func refresh() async {
        guard let identity = session, !loading else { return }
        loading = true; loadError = nil
        defer { if session == identity { loading = false } }
        do {
            let incoming = try await Wire.accountProfile(token: identity.token)
            try Task.checkCancellation()
            guard session == identity else { return }
            profile = incoming
            if let configured = try? await Wire.passwordStatus(token: identity.token), session == identity, !Task.isCancelled {
                passwordConfigured = configured
            }
        } catch is CancellationError { }
        catch {
            guard session == identity, !Task.isCancelled else { return }
            expireIfNeeded(error, identity: identity)
            if session == identity { loadError = Self.message(error) }
        }
    }

    func saveProfile(name: String, number: String, avatar: String?) async throws {
        guard let identity = session else { throw Wire.Problem(status: 401, code: "login_required") }
        do {
            let result = try await Wire.saveAccountProfile(displayName: name, accountNumber: number, avatar: avatar, token: identity.token)
            guard session == identity else { throw CancellationError() }
            profile = result
            loadError = nil
        } catch {
            expireIfNeeded(error, identity: identity)
            throw error
        }
    }

    private func expireIfNeeded(_ error: Error, identity: Session) {
        guard session == identity, let problem = error as? Wire.Problem, problem.code == "login_required" else { return }
        do {
            try SharedKeychain.put("session", nil)
            try readStoredSession()
        } catch { loadError = Self.message(error) }
    }

    func recoveryKey() throws -> String {
        guard let session, let key = try SharedKeychain.get("account:" + session.username) else {
            throw SharedCipher.Failure(reason: "本机没有备用恢复密钥。可在仍保存该密钥的设备上查看。")
        }
        return try Wire.key(key)
    }

    func dismissedRecoveryTip() { newlyCreated = false }

    static func message(_ error: Error) -> String {
        if let problem = error as? Wire.Problem { return problem.localizedDescription }
        if let connection = Wire.connectionMessage(error) { return L(connection) }
        if let problem = error as? SharedCipher.Failure { return problem.localizedDescription }
        return L("操作未完成，请检查网络后重试。原有手帐不会受影响。")
    }
}

private struct AvatarImport: Transferable {
    let encoded: String
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .image) { received in
            let permitted = try received.file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
            guard permitted.isRegularFile == true, let size = permitted.fileSize, (1...50 * 1024 * 1024).contains(size),
                  let source = CGImageSourceCreateWithURL(received.file as CFURL,
                    [kCGImageSourceShouldCache: false] as CFDictionary),
                  let thumb = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                    kCGImageSourceShouldCacheImmediately: true,
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceThumbnailMaxPixelSize: 512
                  ] as CFDictionary) else {
                throw SyncPilotWire.Problem(status: 0, code: "invalid_avatar")
            }

            let side = min(thumb.width, thumb.height)
            guard side > 0, let face = thumb.cropping(to: CGRect(x: (thumb.width - side) / 2,
                y: (thumb.height - side) / 2, width: side, height: side)) else {
                throw SyncPilotWire.Problem(status: 0, code: "invalid_avatar")
            }
            for dimension in [512, 384, 256, 192] {
                let width = min(side, dimension)
                // Redraw into a fresh opaque sRGB bitmap; the selected original's metadata is not uploaded.
                guard let context = CGContext(data: nil, width: width, height: width, bitsPerComponent: 8,
                    bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                    bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { continue }
                let rect = CGRect(x: 0, y: 0, width: width, height: width)
                context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
                context.fill(rect)
                context.interpolationQuality = .high
                context.draw(face, in: rect)
                guard let bitmap = context.makeImage() else { continue }
                let output = NSMutableData()
                if let encoder = CGImageDestinationCreateWithData(output, UTType.jpeg.identifier as CFString, 1, nil) {
                    CGImageDestinationAddImage(encoder, bitmap, [kCGImageDestinationLossyCompressionQuality: 0.8] as CFDictionary)
                    if CGImageDestinationFinalize(encoder) {
                        let encoded = (output as Data).base64EncodedString()
                        if SyncPilotWire.isAccountAvatar(encoded) { return AvatarImport(encoded: encoded) }
                    }
                }
            }
            throw SyncPilotWire.Problem(status: 0, code: "invalid_avatar")
        }
    }
}

private actor AvatarDecodeCache {
    static let shared=AvatarDecodeCache()
    private let images:NSCache<NSString,CGImage> = {
        let value=NSCache<NSString,CGImage>();value.countLimit=24;value.totalCostLimit=8*1024*1024;return value
    }()

    func decode(_ avatar:String) -> DecodedDiaryPhoto? {
        if Task.isCancelled {return nil}
        let key=avatar as NSString
        if let saved=images.object(forKey:key) {return DecodedDiaryPhoto(image:saved)}
        guard SyncPilotWire.isAccountAvatar(avatar),let bytes=Data(base64Encoded:avatar),
              let source=CGImageSourceCreateWithData(bytes as CFData,nil),
              let image=CGImageSourceCreateThumbnailAtIndex(source,0,[
                kCGImageSourceCreateThumbnailFromImageAlways:true,
                kCGImageSourceCreateThumbnailWithTransform:true,
                kCGImageSourceThumbnailMaxPixelSize:256,
                kCGImageSourceShouldCacheImmediately:true
              ] as CFDictionary) else {return nil}
        images.setObject(image,forKey:key,cost:image.bytesPerRow * image.height)
        return DecodedDiaryPhoto(image:image)
    }
}

struct AccountAvatarView: View {
    let avatar:String?
    let side:CGFloat
    @State private var image:UIImage?
    @State private var loaded:String?
    var body:some View {
        Group {
            if loaded==avatar,let image {
                Image(uiImage:image).resizable().scaledToFill()
            } else {
                ZStack {
                    Circle().fill(.tint.opacity(0.12))
                    Image(systemName:"person.crop.circle.fill").font(.system(size:side*0.52,weight:.medium))
                        .symbolRenderingMode(.hierarchical).foregroundStyle(.tint)
                }
            }
        }
        .frame(width:side,height:side)
        .clipShape(.circle)
        .overlay {Circle().strokeBorder(.primary.opacity(0.07))}
        .accessibilityHidden(true)
        .task(id:avatar) {
            guard let selected=avatar else {image=nil;loaded=nil;return}
            let decoded=await AvatarDecodeCache.shared.decode(selected)
            guard !Task.isCancelled else {return}
            image=decoded.map{UIImage(cgImage:$0.image)}
            loaded=selected
        }
    }
}

// A short, finite spring. This view never starts a repeating animation or a timer.
struct PartnerMark: View {
    var complete = false
    var compact = false
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var arrived = false
    private var finalPose: Bool { arrived || reduced }
    private var size: CGFloat { compact ? 0.63 : 1 }

    var body: some View {
        ZStack {
            Circle().fill(RadialGradient(colors: [.pink.opacity(0.15), .clear], center: .center,
                                          startRadius: 0, endRadius: 63))
                .frame(width: 126, height: 126)
            heart(72, colors: [Color(red: 1, green: 0.83, blue: 0.78), .pink.opacity(0.70)])
                .rotationEffect(.degrees(finalPose ? -17 : -38))
                .offset(x: finalPose ? -18 : -39, y: finalPose ? -6 : 12)
            ZStack {
                heart(88, colors: [Color(red: 1, green: 0.68, blue: 0.56), .pink, Color(red: 0.80, green: 0.20, blue: 0.40)])
                    .rotationEffect(.degrees(complete ? 0 : (finalPose ? 10 : 33)))
                if complete {
                    ArrivalTick().trim(from: 0, to: finalPose ? 1 : 0)
                        .stroke(.white, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                        .frame(width: 32, height: 24).offset(y: -4)
                        .animation(reduced ? nil : .easeOut(duration: 0.24).delay(0.24), value: arrived)
                }
            }.offset(x: finalPose ? 17 : 39, y: finalPose ? 7 : 21)
            Group {
                Image(systemName: "sparkle").font(.system(size: 19)).foregroundStyle(.tint).offset(x: 52, y: -42)
                Image(systemName: "sparkle").font(.system(size: 13)).foregroundStyle(.orange).offset(x: -54, y: 26)
                Image(systemName: "sparkle").font(.system(size: 8)).foregroundStyle(.tint).offset(x: -63, y: -14)
            }
            .scaleEffect(finalPose ? 1 : 0.1)
            .opacity(finalPose ? 1 : 0)
            .animation(reduced ? nil : .spring(duration: 0.38, bounce: 0.32).delay(0.13), value: arrived)
        }
        .frame(width: 180, height: 126)
        .scaleEffect(size * (finalPose ? 1 : 0.72))
        .opacity(finalPose ? 1 : 0)
        .frame(width: 180 * size, height: 126 * size)
        .animation(reduced ? nil : .spring(duration: 0.56, bounce: 0.24), value: arrived)
        .onAppear { arrived = true }
        .accessibilityHidden(true).allowsHitTesting(false)
    }

    private func heart(_ width: CGFloat, colors: [Color]) -> some View {
        Image(systemName: "heart.fill").resizable().scaledToFit()
            .foregroundStyle(LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing))
            .frame(width: width, height: width)
            .overlay(alignment: .topLeading) {
                Capsule().fill(.white.opacity(0.64)).frame(width: width * 0.16, height: 3)
                    .rotationEffect(.degrees(-35)).offset(x: width * 0.13, y: width * 0.19)
            }
            .shadow(color: .pink.opacity(0.18), radius: 8, y: 6)
    }
}

private struct ArrivalTick: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: 0, y: rect.midY))
        path.addLine(to: CGPoint(x: rect.width * 0.34, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.maxX, y: 0))
        return path
    }
}

struct AccountWelcomeView: View {
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scene
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var scheme
    let canClose: Bool
    private enum Stage: Int { case identity, create, login, recovery, success }
    private enum Field: Hashable { case name, number, login, key, password, confirmation }
    @State private var stage = Stage.identity
    @State private var forward = true
    @State private var name = ""
    @State private var number = ""
    @State private var login = ""
    @State private var key = ""
    @State private var password = ""
    @State private var confirmation = ""
    @State private var error: String?
    @State private var invalid: Field?
    @State private var busy = false
    @State private var entered = false
    @State private var failures = 0
    @State private var stepChanges = 0
    @AccessibilityFocusState private var headingFocused: Bool
    @FocusState private var focus: Field?
    private var registering: Bool { stage == .identity || stage == .create }
    private var completed: Bool { account.arrival && account.session != nil }
    private var current: Stage { completed ? .success : stage }
    private var transition: AnyTransition {
        if reduced { return .identity }
        return .asymmetric(
            insertion: .offset(x: forward ? 16 : -16, y: 4).combined(with: .opacity),
            removal: .offset(x: forward ? -9 : 9).combined(with: .opacity)
        )
    }
    private var title: String {
        switch current {
        case .identity: L("创建伴侣账号")
        case .create: L("设置密码")
        case .login: L("欢迎回来")
        case .recovery: L("备用登录")
        case .success: L(account.newlyCreated ? "账号已创建" : "已登录")
        }
    }
    private var note: String {
        switch current {
        case .identity: L("取个名字，再选一个登录用的 ID。")
        case .create: LF("伴侣 ID：{0}", number)
        case .login: L("用伴侣 ID 和密码回到你的手帐。")
        case .recovery: L("使用备用密钥登录已有账号。")
        case .success: L(account.newlyCreated ? "可以在「我们」中备份恢复密钥。" : "欢迎回来")
        }
    }
    private var actionTitle: String {
        switch current {
        case .identity: L("继续")
        case .create: L("创建账号")
        case .success: L("进入伴侣")
        default: L("登录")
        }
    }

    @State private var leftAt:ContinuousClock.Instant?

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: 22) {
                    header.id("top").diaryEntrance(entered, delay: 0)
                    VStack(spacing: 14) {
                        if !completed {
                            inputs.transition(transition)
                        }
                        actions
                    }
                    .id(current)
                    .transition(transition)
                    .diaryEntrance(entered, delay: 0.045)
                }
                .padding(.horizontal, 22).padding(.top, canClose ? 6 : 24).padding(.bottom, 24)
                .frame(maxWidth: 500).frame(maxWidth: .infinity)
            }
            .onChange(of: current) { _, _ in
                headingFocused = true
                withAnimation(reduced ? nil : .smooth(duration: 0.25)) {
                    proxy.scrollTo("top", anchor: .top)
                }
            }
            .onChange(of: failures) { _, _ in
                if invalid == nil { withAnimation(reduced ? nil : .smooth(duration: 0.21)) { proxy.scrollTo("notice", anchor: .center) } }
            }
        }
        .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively)
        .animation(reduced ? nil : .smooth(duration: 0.32), value: completed)
        .background {
            LinearGradient(colors: [.pink.opacity(scheme == .dark ? 0.13 : 0.09), .clear, .clear],
                startPoint: .topLeading, endPoint: .bottomTrailing)
                .background(Color(uiColor: .systemGroupedBackground)).ignoresSafeArea()
        }
        .privacySensitive().interactiveDismissDisabled(busy)
        .onAppear { entered = true }
        .task(id:scene == .active) {
            guard scene == .active else {return}
            for await link in SyncPilotWire.pathChanges() {
                guard !Task.isCancelled,scene == .active else {return}
                // A network change only clears route state. Never resubmit credentials.
                SyncPilotWire.observed(link)
            }
        }
        .onChange(of:scene) { _,phase in
            if phase == .background {leftAt=ContinuousClock.now;focus=nil}
            if phase == .active {
                if let leftAt,leftAt.duration(to:ContinuousClock.now) > .seconds(120) {clearSecrets()}
                leftAt=nil
            }
        }
        .onDisappear { clearSecrets(); if canClose && completed { account.finishArrival() } }
        .sensoryFeedback(.selection, trigger: stepChanges)
        .sensoryFeedback(.error, trigger: failures)
        .sensoryFeedback(.success, trigger: completed) { _, new in new }
        .toolbar {
            if canClose {
                ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { close() }.disabled(busy) }
            }
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                if focus == .number {
                    Button(L("继续")) { if stage == .identity { submit() } else { focus = .password } }
                }
                Button(L("完成")) { focus = nil }
            }
        }
    }

    private var header: some View {
        VStack(spacing: 12) {
            PartnerMark(complete: completed, compact: typeSize.isAccessibilitySize)
                .id(completed)
            if registering && !completed {
                HStack(spacing: 5) {
                    Capsule().fill(.tint).frame(width: 30, height: 4)
                    Capsule().fill(.tint.opacity(0.18)).frame(width: 30, height: 4)
                        .overlay(alignment: .leading) {
                            Capsule().fill(.tint).frame(width: stage == .create ? 30 : 0, height: 4)
                        }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(L(stage == .identity ? "第 1 步，共 2 步" : "第 2 步，共 2 步"))
            }
            VStack(spacing: 8) {
                Text(title)
                    .font(.system(.largeTitle, design: .rounded, weight: .bold))
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityFocused($headingFocused)
                Text(note).font(.body).foregroundStyle(Color.partnerDetail).fixedSize(horizontal: false, vertical: true)
            }
            .id(current).transition(transition).multilineTextAlignment(.center)
        }
    }

    private var inputs: some View {
        VStack(alignment: .leading, spacing: 16) {
            if stage == .identity {
                field(.name,"用户名","person") {
                    TextField(L("请输入用户名"), text: tracking($name)).textContentType(.nickname)
                        .submitLabel(.next).onSubmit { focus = .number }.accessibilityIdentifier("partner.register.name")
                }
            }
            if stage == .identity || stage == .login {
                field(.number,"伴侣 ID","number") {
                    TextField(L(stage == .login ? "请输入伴侣 ID" : "6–12 位数字，不以 0 开头"), text: tracking($number))
                        .textContentType(.username).keyboardType(.numberPad)
                        .accessibilityIdentifier(stage == .login ? "partner.login.identifier" : "partner.register.number")
                }
            }
            if stage == .create || stage == .login {
                field(.password,"密码","lock") {
                    SecureField(L("请输入密码"), text: tracking($password))
                        .textContentType(stage == .create ? .newPassword : .password)
                        .submitLabel(stage == .create ? .next : .go)
                        .onSubmit { if stage == .create { focus = .confirmation } else { submit() } }
                        .accessibilityIdentifier(stage == .create ? "partner.register.password" : "partner.login.password")
                }
            }
            if stage == .create {
                field(.confirmation,"确认密码","lock.shield") {
                    SecureField(L("再次输入密码"), text: tracking($confirmation)).textContentType(.newPassword)
                        .submitLabel(.go).onSubmit { submit() }.accessibilityIdentifier("partner.register.confirmPassword")
                }
                let good = (try? SyncPilotWire.Password.normalized(password, creating: true)) != nil
                let same = good && (try? SyncPilotWire.Password.validatedNew(password, confirmation: confirmation)) != nil
                Label(L(same ? "两次密码一致" : good ? "密码长度符合要求" : "至少 6 个字符"),
                      systemImage: good ? "checkmark.circle.fill" : "info.circle")
                    .font(.footnote).foregroundStyle(good ? Color.green : Color.secondary)
                    .contentTransition(.opacity).animation(reduced ? nil : .easeOut(duration: 0.18), value: same)
            }
            if stage == .recovery {
                field(.login,"伴侣 ID 或旧版登录名","person") {
                    TextField(L("伴侣 ID 或旧版登录名"), text: tracking($login)).textContentType(.username)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .submitLabel(.next).onSubmit { focus = .key }.accessibilityIdentifier("partner.recovery.identifier")
                }
                field(.key,"备用恢复密钥","key") {
                    SecureField(L("备用恢复密钥"), text: tracking($key)).textInputAutocapitalization(.never)
                        .autocorrectionDisabled().submitLabel(.go).onSubmit { submit() }.accessibilityIdentifier("partner.login.key")
                }
            }
        }
        .padding(18)
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: .rect(cornerRadius: 24))
        .overlay {
            RoundedRectangle(cornerRadius: 24)
                .strokeBorder(.primary.opacity(scheme == .dark ? 0.09 : 0.06), lineWidth: 1)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
        .disabled(busy)
    }

    private func field<Content: View>(_ id: Field, _ title: String, _ symbol: String,
                                      @ViewBuilder input: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            Label {
                Text(L(title)).font(.subheadline.weight(.medium))
            } icon: {
                Image(systemName: symbol).font(.subheadline.weight(.semibold))
                    .foregroundStyle(invalid == id ? Color.red : Color.accentColor)
            }.accessibilityHidden(true)
            input().focused($focus, equals: id).font(.body).accessibilityLabel(L(title))
                .padding(.horizontal, 14).padding(.vertical, 13).frame(minHeight: 50)
                .background(Color(uiColor: .tertiarySystemFill), in: .rect(cornerRadius: 14))
                .overlay {
                    RoundedRectangle(cornerRadius: 14)
                        .strokeBorder(invalid == id ? Color.red : Color.accentColor.opacity(focus == id ? 0.85 : 0), lineWidth: 1.5)
                }
                .animation(reduced ? nil : .easeOut(duration: 0.16), value: focus == id)
            if invalid == id, let error { errorLabel(error) }
        }
    }
    private func errorLabel(_ text: String) -> some View {
        Label(text, systemImage: "exclamationmark.circle.fill").font(.footnote)
            .foregroundStyle(.red).accessibilityIdentifier("partner.account.error")
    }
    private var actions: some View {
        VStack(spacing: 6) {
            if invalid == nil, let error { errorLabel(error).id("notice").padding(.bottom, 6) }
            Button(action: submit) {
                HStack(spacing: 8) {
                    Text(busy ? L("正在处理…") : actionTitle)
                        .font(.headline).contentTransition(.opacity)
                    if busy {
                        ProgressView().tint(.white).accessibilityHidden(true)
                    } else if !typeSize.isAccessibilitySize {
                        Image(systemName: completed ? "checkmark" : "arrow.right")
                            .font(.subheadline.weight(.semibold)).accessibilityHidden(true)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 30)
                .animation(reduced ? nil : .smooth(duration: 0.20), value: busy)
            }
            .modifier(PartnerProminent()).buttonBorderShape(.capsule).controlSize(.large)
            .buttonSizing(.flexible)
            .accessibilityIdentifier("partner.account.submit")
            if !completed {
                if stage == .identity || stage == .login {
                    secondary(stage == .identity ? "已有账号？去登录" : "没有账号？去注册",
                              id: "partner.account.changeMode") { change(stage == .identity ? .login : .identity) }
                    VStack(spacing: 0) {
                        if AIChat.Pilot.bundled != nil {
                            NavigationLink {
                                GeminiChat(allowRecords:false)
                            } label: {
                                shortcut(L("DeepSeek 在线聊天"), icon: "bubble.left.and.bubble.right.fill", color: .blue)
                            }
                            .accessibilityIdentifier("partner.account.directChat")
                            Divider().padding(.leading, 60)
                        }
                        NavigationLink {
                            PartnerAIView(access: .preview)
                        } label: {
                            shortcut(L("离线体验 AI 灵感"), icon: "sparkles", color: .indigo)
                        }
                        .accessibilityIdentifier("partner.account.offlineIdeas")
                    }
                    .buttonStyle(DiaryTileStyle())
                    .modifier(PartnerSurface(radius: 20))
                }
                if stage == .create { secondary("上一步", id: "partner.account.back") { change(.identity) } }
                if stage == .login { secondary("使用备用恢复密钥", id: "partner.account.recoveryMode") { change(.recovery) } }
                if stage == .recovery { secondary("返回密码登录", id: "partner.account.changeMode") { change(.login) } }
                PartnerPair(stack: typeSize >= .xxLarge, minimumWidth: 118, fitTitles: true) {
                    if stage == .identity, let privacy = URL(string: SharedCipher.host + "/privacy") {
                        Link(destination: privacy) {
                            Text(L("隐私政策")).foregroundStyle(Color.partnerDetail)
                                .frame(maxWidth: .infinity, minHeight: 44).contentShape(.rect)
                        }
                    }
                    SyncConnectionButton(expand: true) { focus = nil }
                }
                .font(.footnote.weight(.medium))
            }
        }.disabled(busy)
    }
    private func shortcut(_ title: String, icon: String, color: Color) -> some View {
        HStack(spacing: 12) {
            PartnerBadge(symbol: icon, color: color)
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
            Spacer(minLength: 2)
            PartnerChevron()
        }
        .padding(.vertical, 10).padding(.horizontal, 14).contentShape(.rect)
    }
    private func secondary(_ title: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(L(title)).font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44).contentShape(.rect)
        }.accessibilityIdentifier(id)
    }
    private func tracking(_ binding: Binding<String>) -> Binding<String> {
        Binding(get: { binding.wrappedValue }, set: { text in
            binding.wrappedValue = text
            if error != nil { error = nil; invalid = nil }
        })
    }
    private func clearSecrets() { key = ""; password = ""; confirmation = "" }
    private func close() {
        account.finishArrival()
        if canClose { dismiss() }
    }
    private func change(_ next: Stage) {
        guard !busy else { return }
        focus = nil; clearSecrets(); error = nil; invalid = nil
        if next == .recovery { login = number }
        if stage == .recovery, let id = try? SyncPilotWire.accountNumber(login) { number = id }
        forward = next.rawValue > stage.rawValue
        stepChanges += 1
        withAnimation(reduced ? nil : .smooth(duration: 0.33, extraBounce: 0)) { stage = next }
    }
    private func show(_ issue: Error, field: Field?) {
        invalid = field; error = PartnerAccount.message(issue); failures += 1
        focus = field
        if let error { UIAccessibility.post(notification: .announcement, argument: error) }
    }
    private func submit() {
        guard !busy else { return }
        if completed { close(); return }
        var field = Field.name
        do {
            if registering { name = try SyncPilotWire.displayName(name) }
            if stage != .recovery {
                field = .number; number = try SyncPilotWire.accountNumber(number)
            }
            if stage == .identity { change(.create); return }
            if stage == .create {
                field = .password; _ = try SyncPilotWire.Password.normalized(password, creating: true)
                field = .confirmation; _ = try SyncPilotWire.Password.validatedNew(password, confirmation: confirmation)
            } else if stage == .login {
                field = .password; _ = try SyncPilotWire.Password.normalized(password)
            } else {
                field = .login
                let id = login.trimmingCharacters(in: .whitespacesAndNewlines)
                if id.first?.isNumber == true { _ = try SyncPilotWire.accountNumber(id) }
                else { _ = try SharedCipher.username(id) }
                field = .key; _ = try SyncPilotWire.key(key)
            }
        } catch { show(error, field: field); return }
        focus = nil; busy = true; error = nil; invalid = nil
        let request = stage, username = name, id = number, value = password, repeated = confirmation
        let legacy = login, recovery = key
        Task { @MainActor in
            defer { busy = false }
            do {
                switch request {
                case .create: try await account.register(name: username, number: id, password: value, confirmation: repeated)
                case .login: try await account.signIn(number: id, password: value)
                case .recovery: try await account.signIn(identifier: legacy, rawKey: recovery)
                default: return
                }
                clearSecrets()
            } catch {
                busy = false
                if request == .create, let issue = error as? SyncPilotWire.Problem,
                   ["account_number_taken", "invalid_account_number", "invalid_display_name"].contains(issue.code) {
                    change(.identity)
                    show(issue, field: issue.code == "invalid_display_name" ? .name : .number)
                } else { show(error, field: nil) }
            }
        }
    }
}

#Preview("注册") {
    NavigationStack { AccountWelcomeView(canClose: false) }
        .environmentObject(PartnerAccount()).tint(themeColor("玫瑰粉"))
}

private struct SyncConnectionButton: View {
    var expand = false
    var prepare: () -> Void = {}
    @State private var presented = false

    var body: some View {
        Button {
            prepare()
            presented = true
        } label: {
            Label(L("检查同步连接"), systemImage: "network")
                .frame(maxWidth: expand ? .infinity : nil, minHeight: 44)
                .contentShape(.rect)
        }
        .accessibilityIdentifier("partner.account.checkConnection")
        .sheet(isPresented: $presented) {
            SyncConnectionPanel().presentationDetents([.medium, .large])
        }
    }
}

private struct SyncConnectionPanel: View {
    typealias Service = SyncPilotWire.SyncService
    typealias Protected = SyncPilotWire.ProtectedService
    typealias Status = SyncPilotWire.ProbeState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var states: [Service: Status] = [:]
    @State private var elapsed: [Service: Int] = [:]
    @State private var contactStatus: Status?
    @State private var contactElapsed: Int?
    @State private var protectedStates: [Protected: Status] = [:]
    @State private var protectedElapsed: [Protected: Int] = [:]
    @State private var diaryHost: String?
    @State private var contactHost: String?
    @State private var operation: Task<Void, Never>?

    private var limited: Bool {
        states.values.contains(.limited) || contactStatus == .limited || protectedStates.values.contains(.limited)
    }
    private var summary: String {
        if operation != nil || states.isEmpty { return L("正在检查连接…") }
        if limited { return L("操作太频繁，请稍后再试。") }
        if contactStatus == .ready && Service.allCases.allSatisfy({ states[$0] == .ready }) &&
            Protected.allCases.allSatisfy({ !$0.configured || protectedStates[$0] == .ready }) {
            return L("服务可达。此次检查未登录账号，也未收发手帐记录。")
        }
        return L("本次检查未使用账号或手帐数据。可切换无线局域网和移动数据后再试。")
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(Service.allCases, id: \.self) { service in
                        row(service.title, states[service], elapsed[service])
                    }
                    row(L("聊天"), contactStatus, contactElapsed)
                    ForEach(Protected.allCases.filter(\.configured), id: \.self) { service in
                        row(service.title, protectedStates[service], protectedElapsed[service], protected: true)
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 5) {
                        if let diaryHost { Text(LF("账号与手帐优先线路 · {0}", diaryHost)) }
                        if let contactHost { Text(LF("聊天优先线路 · {0}", contactHost)) }
                        Text(summary)
                        Text(L("仅检查服务入口，不会上传或下载附件与备份。"))
                    }
                }
                if operation == nil && !states.isEmpty && !limited {
                    Button(L("重试"), systemImage: "arrow.clockwise", action: check)
                }
            }
            .navigationTitle(L("检查同步连接"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(operation == nil ? L("关闭") : L("取消")) { stop(); dismiss() }
                }
            }
        }
        .onAppear { if states.isEmpty { check() } }
        .onDisappear { stop() }
    }

    private func row(_ title: String, _ status: Status?, _ milliseconds: Int?, protected: Bool = false) -> some View {
        HStack(spacing: 14) {
            Group {
                switch status {
                case .checking: ProgressView()
                case .ready: Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
                case .failed, .limited: Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                case .skipped, nil: Image(systemName: "minus.circle").foregroundStyle(.secondary)
                }
            }.frame(width: 24).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.body.weight(.medium))
                Group {
                    switch status {
                    case .checking: Text(L("正在检查连接…"))
                    case .ready: Text(protected ? L("已到达登录验证入口") : L("连接正常"))
                    case .failed(let message): Text(message)
                    case .limited: Text(L("操作太频繁，请稍后再试。"))
                    case .skipped: Text(L("未检查"))
                    case nil: Text("…")
                    }
                }.font(.subheadline).foregroundStyle(.secondary)
            }
            if let ms = milliseconds {
                Spacer(minLength: 0)
                Text(verbatim: "\(ms) ms").font(.caption.monospacedDigit()).foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
        .animation(reduced ? nil : .smooth(duration: 0.2), value: status)
    }

    private func check() {
        guard operation == nil else { return }
        states = [:]
        elapsed = [:]
        contactStatus = nil
        contactElapsed = nil
        protectedStates = [:]
        protectedElapsed = [:]
        diaryHost = nil
        contactHost = nil
        operation = Task { @MainActor in
            let began = ContinuousClock.now
            var start = began
            await SyncPilotWire.checkServices(update: { service, result in
                let now = ContinuousClock.now
                switch result {
                case .checking: start = now
                case .skipped: break
                default:
                    let delta = start.duration(to: now).components
                    elapsed[service] = max(1, Int(delta.seconds * 1000 + delta.attoseconds / 1_000_000_000_000_000))
                }
                states[service] = result
            })
            guard !Task.isCancelled else { return }
            if states.values.contains(.limited) || began.duration(to: .now) > .seconds(25) {
                contactStatus = .skipped
            } else {
                contactStatus = .checking
                let contactStart = ContinuousClock.now
                let status = await SyncPilotWire.checkContactService()
                guard !Task.isCancelled else { return }
                let delta = contactStart.duration(to: .now).components
                contactElapsed = max(1, Int(delta.seconds * 1000 + delta.attoseconds / 1_000_000_000_000_000))
                contactStatus = status
            }
            for service in Protected.allCases where service.configured {
                guard !Task.isCancelled else { return }
                if limited || began.duration(to: .now) > .seconds(25) {
                    protectedStates[service] = .skipped
                    continue
                }
                protectedStates[service] = .checking
                let start = ContinuousClock.now
                let result = await SyncPilotWire.checkProtectedService(service)
                guard !Task.isCancelled else { return }
                let delta = start.duration(to: .now).components
                protectedElapsed[service] = max(1, Int(delta.seconds * 1000 + delta.attoseconds / 1_000_000_000_000_000))
                protectedStates[service] = result
            }
            guard !Task.isCancelled else { return }
            diaryHost = SyncPilotWire.diaryHost
            contactHost = SyncPilotWire.contactHost
            operation = nil
        }
    }

    private func stop() {
        operation?.cancel()
        operation = nil
    }
}

struct AccountCenterView: View {
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.scenePhase) private var scene
    @State private var showLogin = false
    @State private var showEditor = false
    @State private var showRecoverySheet = false
    @State private var showPasswordSheet = false
    @State private var signOutRequested=false
    @State private var signOutMessage:String?
    @State private var key = ""
    @State private var keyError: String?

    var body: some View {
        List {
            if let session = account.session {
                Section {
                    VStack(spacing: 12) {
                        AccountAvatarView(avatar: account.profile?.avatar, side: 88)
                        Text(account.profile?.displayName ?? L("我的账号")).font(.title2.bold()).multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)
                        Text(account.profile?.accountNumber.map { LF("伴侣 ID：{0}", $0) } ?? (account.profile != nil ? LF("旧版登录名：{0}", session.username) : L("账号资料")))
                            .font(.subheadline.monospacedDigit()).foregroundStyle(.secondary)
                    }.frame(maxWidth: .infinity).padding(.vertical, 16)
                    if let profile = account.profile {
                        Button { showEditor = true } label: {
                            Label(L(profile.accountNumber == nil ? "补充账号资料" : "编辑头像与用户名"), systemImage: "person.crop.circle.badge.pencil")
                        }.accessibilityIdentifier("partner.account.editProfile")
                    } else if account.loading { ProgressView(L("正在读取账号资料…")) }
                    if let error = account.loadError {
                        Text(error).font(.footnote).foregroundStyle(.secondary)
                        Button(L("重试")) { Task { await account.refresh() } }
                    }
                }
                Section {
                    NavigationLink { PartnerBindingView() } label: { Label(L("绑定另一半"), systemImage: "person.2") }
                    SyncConnectionButton()
                    if account.profile?.accountNumber != nil {
                        Button { showPasswordSheet = true } label: {
                            Label(L(account.passwordConfigured == true ? "修改密码" : "设置密码"), systemImage: "lock.rotation")
                        }.accessibilityIdentifier("partner.account.password")
                    } else if account.profile != nil {
                        Text(L("补充伴侣 ID 后可以设置密码。")).font(.footnote).foregroundStyle(.secondary)
                    }
                    Button { openRecovery() } label: { Label(L("备份备用恢复密钥"), systemImage: "key") }
                    Button(L("退出登录"),role:.destructive){signOutRequested=true}
                } footer: {
                    if account.newlyCreated { Text(L("忘记密码时可以用备用恢复密钥登录。建议妥善备份，不要发给别人。")) }
                }
            } else {
                Section {
                    VStack(spacing: 12) {
                        AccountAvatarView(avatar: nil, side: 76)
                        Text(L("登录伴侣")).font(.title3.bold())
                        Text(L("创建账号后，可绑定另一半并自动同步手帐。")).font(.subheadline).foregroundStyle(.secondary)
                    }.frame(maxWidth: .infinity).padding(.vertical, 12)
                    Button(L("注册或登录")) { showLogin = true }.accessibilityIdentifier("partner.account.openAuth")
                }
            }
        }.listStyle(.insetGrouped)
        .navigationTitle(L("账户"))
        .confirmationDialog(L("退出登录"),isPresented:$signOutRequested,titleVisibility:.visible) {
            Button(L("退出登录"),role:.destructive) {
                Task { @MainActor in
                    do {if try await !account.signOut() {signOutMessage=L("本机已退出，未能确认线上会话撤销。")}}
                    catch {signOutMessage=L(error.localizedDescription)}
                }
            }
            Button(L("取消"),role:.cancel){}
        } message:{Text(L("本机私人手帐不受影响。"))}
        .alert(L("操作结果"),isPresented:Binding(get:{signOutMessage != nil},set:{if !$0 {signOutMessage=nil}})) {
            Button(L("好")){signOutMessage=nil}
        } message:{Text(signOutMessage ?? "")}
        .task(id: account.session?.token) { await account.refresh() }
        .onChange(of: scene) { _, phase in
            if phase != .active { key = ""; showRecoverySheet = false }
        }
        .sheet(isPresented: $showEditor) {
            if let profile = account.profile {
                NavigationStack { AccountProfileEditor(profile: profile) }
                    .environmentObject(account)
            }
        }
        .sheet(isPresented: $showPasswordSheet) {
            NavigationStack { AccountPasswordEditor() }.environmentObject(account)
        }
        .sheet(isPresented: $showLogin) {
            NavigationStack { AccountWelcomeView(canClose: true) }.environmentObject(account)
        }
        .sheet(isPresented: $showRecoverySheet, onDismiss: { key = "" }) {
            NavigationStack {
                List {
                    Section {
                        Text(key).font(.footnote.monospaced()).textSelection(.enabled)
                        Button(L("复制登录密钥"), systemImage: "document.on.document") {
                            UIPasteboard.general.setItems([["public.utf8-plain-text": key]],
                              options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(90)])
                        }.disabled(key.isEmpty)
                    } footer: { Text(L("请把密钥备份到自己的密码管理器。它和绑定码不同，不要发给另一半。")) }
                }
                .navigationTitle(L("备份备用恢复密钥"))
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("关闭")) { showRecoverySheet = false } } }
            }
            .privacySensitive()
        }
        .alert(L("无法完成操作"), isPresented: Binding(get: { keyError != nil }, set: { if !$0 { keyError = nil } })) {
            Button(L("好"), role: .cancel) { keyError = nil }
        } message: { Text(keyError ?? "") }
    }

    private func openRecovery() {
        do { key = try account.recoveryKey(); account.dismissedRecoveryTip(); showRecoverySheet = true }
        catch { keyError = PartnerAccount.message(error) }
    }
}

private struct AccountProfileEditor: View {
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let lockedNumber: Bool
    @State private var name: String
    @State private var number: String
    @State private var avatar: String?
    @State private var selection: PhotosPickerItem?
    @State private var importing = false
    @State private var saving = false
    @State private var error: String?

    init(profile: SyncPilotWire.AccountProfile) {
        _name = State(initialValue: profile.displayName ?? "")
        _number = State(initialValue: profile.accountNumber ?? "")
        _avatar = State(initialValue: profile.avatar)
        lockedNumber = profile.accountNumber != nil
    }

    var body: some View {
        Form {
            Section {
                VStack(spacing: 12) {
                    AccountAvatarView(avatar: avatar, side: 108)
                        .contentTransition(.opacity)
                    PhotosPicker(selection: $selection, matching: .images) {
                        Label(L("从照片选择头像"), systemImage: "photo.on.rectangle")
                            .font(.subheadline.weight(.semibold))
                    }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                        .accessibilityIdentifier("partner.account.chooseAvatar")
                    if importing { ProgressView(L("正在处理…")) }
                    if avatar != nil && !importing {
                        Button(L("移除头像"), role: .destructive) {
                            withAnimation(reduceMotion ? nil : .smooth(duration: 0.25)) { avatar = nil }
                        }.buttonStyle(.plain)
                    }
                }.frame(maxWidth: .infinity).padding(.vertical, 14)
            } footer: { Text(L("点保存后，仅上传你选中的头像缩略图，不上传原图。")) }
            Section(L("账号资料")) {
                TextField(L("用户名"), text: $name).textContentType(.nickname)
                if lockedNumber { LabeledContent(L("伴侣 ID"), value: number) }
                else {
                    TextField(L("6–12 位数字，不以 0 开头"), text: $number).keyboardType(.numberPad)
                        .accessibilityLabel(L("伴侣 ID"))
                }
            }
            if let error {
                Section { Label(error, systemImage: "exclamationmark.circle").foregroundStyle(.red) }
            }
        }
        .navigationTitle(L("编辑账号资料")).navigationBarTitleDisplayMode(.inline)
        .disabled(saving)
        .interactiveDismissDisabled(saving)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(L("取消")) { dismiss() }.disabled(saving)
            }
            ToolbarItem(placement: .confirmationAction) {
                if saving { ProgressView(L("正在处理…")) }
                else { Button(L("保存")) { save() }.disabled(importing || name.isEmpty || number.isEmpty) }
            }
        }
        .task(id: selection) {
            guard let item = selection else { return }
            importing = true; error = nil
            do {
                guard let loaded = try await item.loadTransferable(type: AvatarImport.self) else {
                    throw SyncPilotWire.Problem(status: 0, code: "invalid_avatar")
                }
                try Task.checkCancellation()
                if selection == item {
                    withAnimation(reduceMotion ? nil : .smooth(duration: 0.25)) { avatar = loaded.encoded }
                }
            } catch {
                if !Task.isCancelled, selection == item { self.error = L("无法读取这张照片，请重新选择。") }
            }
            if selection == item { importing = false; selection = nil }
        }
    }

    private func save() {
        guard !saving, !importing else { return }
        saving = true; error = nil
        Task { @MainActor in
            defer { saving = false }
            do { try await account.saveProfile(name: name, number: number, avatar: avatar); dismiss() }
            catch { self.error = PartnerAccount.message(error) }
        }
    }
}

@MainActor
private struct AccountPasswordEditor: View {
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scene
    @State private var useRecovery = false
    @State private var current = ""
    @State private var recovery = ""
    @State private var next = ""
    @State private var confirm = ""
    @State private var busy = false
    @State private var error: String?

    @State private var leftAt:ContinuousClock.Instant?

    var body: some View {
        Form {
            Section {
                if account.passwordConfigured == true && !useRecovery {
                    SecureField(L("当前密码"), text: $current).textContentType(.password).accessibilityIdentifier("partner.password.current")
                    Button(L("改用备用恢复密钥")) { current = ""; useRecovery = true }
                } else {
                    if availableStoredKey {
                        Label(L("用本机保存的备用恢复密钥验证"), systemImage: "checkmark.shield")
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else {
                        SecureField(L("备用恢复密钥"), text: $recovery)
                            .autocorrectionDisabled().textInputAutocapitalization(.never)
                            .accessibilityIdentifier("partner.password.recovery")
                    }
                    if account.passwordConfigured == true {
                        Button(L("改用当前密码")) { recovery = ""; useRecovery = false }
                    }
                }
            } header: { Text(L("验证身份")) }
            Section {
                SecureField(L("新密码"), text: $next).textContentType(.newPassword).accessibilityIdentifier("partner.password.new")
                SecureField(L("再次输入密码"), text: $confirm).textContentType(.newPassword)
            } footer: { Text(L("至少 6 个字符")) }
            if let error { Label(error, systemImage: "exclamationmark.circle").foregroundStyle(.red) }
            if busy { ProgressView(L("正在处理…")) }
        }
        .privacySensitive()
        .navigationTitle(L(account.passwordConfigured == true ? "修改密码" : "设置密码"))
        .navigationBarTitleDisplayMode(.inline).interactiveDismissDisabled(busy).disabled(busy)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { wipe(); dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(L("保存")) { save() }
                    .disabled(busy || next.isEmpty || confirm.isEmpty ||
                        (account.passwordConfigured == true && !useRecovery ? current.isEmpty : recovery.isEmpty && !availableStoredKey))
            }
        }
        .onChange(of:scene) { _,phase in
            if phase == .background {leftAt=ContinuousClock.now}
            if phase == .active {
                if let leftAt,leftAt.duration(to:ContinuousClock.now) > .seconds(120) {wipe()}
                leftAt=nil
            }
        }
    }

    private var availableStoredKey: Bool { (try? account.recoveryKey()) != nil }
    private func wipe() { current = ""; recovery = ""; next = ""; confirm = "" }

    private func save() {
        let changeWithCurrent = account.passwordConfigured == true && !useRecovery
        let authCurrent = changeWithCurrent ? current : nil
        let authRecovery = changeWithCurrent ? nil : !recovery.isEmpty ? recovery : try? account.recoveryKey()
        let proposed = next, confirmation = confirm
        guard authCurrent != nil || authRecovery != nil else { return }
        busy = true; error = nil
        Task { @MainActor in
            defer { busy = false }
            do {
                try await account.changePassword(new: proposed, confirmation: confirmation, current: authCurrent, recovery: authRecovery)
                wipe(); UINotificationFeedbackGenerator().notificationOccurred(.success); dismiss()
            } catch { self.error = PartnerAccount.message(error) }
        }
    }
}
