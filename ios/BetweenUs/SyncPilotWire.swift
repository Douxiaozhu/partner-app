import Foundation
#if canImport(CommonCrypto)
import CommonCrypto
#endif
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

enum SyncPilotWire {
    /// A foreground wake can supersede an old connection failure, but never a server limit.
    struct JournalRetry {
        enum Link { case offline, wifi, cellular, other }
        private var link: Link?
        private var failures = 0
        private var throttled = false
        private(set) var deadline = Date.distantPast
        private(set) var revision = 0

        mutating func wake() {
            revision &+= 1
            if !throttled { succeeded() }
        }
        mutating func resumed() {
            link = nil
            wake()
        }
        mutating func changed(to newLink: Link) -> Bool {
            defer { link = newLink }
            guard let link, link != newLink, newLink != .offline else { return false }
            wake()
            return true
        }
        mutating func succeeded() {
            deadline = .distantPast
            failures = 0
            throttled = false
        }
        mutating func failed(attempt: Int, rateLimited: Bool, now: Date = Date()) -> Bool {
            guard rateLimited || attempt == revision else { return false }
            guard rateLimited || !throttled || now>=deadline else {return false}
            failures = rateLimited ? 0 : min(4, failures + 1)
            throttled = rateLimited
            deadline = now.addingTimeInterval(rateLimited ? 70 : [0,6,16,32,64][failures])
            return true
        }
    }

    static let titles = ["测试：湖边散步", "测试：周末电影", "测试：下午茶", "测试：时间已调整"]
    static let kinds = ["date", "plan"]
    static let dedicated = "https://partner-sync.shidoudou.ccwu.cc"
    // A second HTTPS origin must be verified to serve the same production accounts and journals.
    // Never populate this from a response, user input, an invite or the synthetic test endpoint.
    static let backupOrigin: String? = "https://partner-shared-space.pages.dev"
    // A verified v6 relay is preferred over both legacy contact routes when configured.
    static let contactPreferredOrigin: String? = "https://partner-contact-direct.pages.dev"
    // Both custom domains serve the same Pages project and production Worker routes.
    private static let secondaryDomain = "https://sync2.shidoudou.ccwu.cc"
    static let contactAlternate = contactPreferredOrigin ?? secondaryDomain
    private static let serviceRoutes = ServiceRoutes(backup: backupOrigin, preferBackup: true)
    private static let contactRoutes = ServiceRoutes(backup:contactAlternate,preferBackup:contactPreferredOrigin != nil,contactOnly:true)
    static var usingBackup: Bool { serviceRoutes.usingBackup }
    static var diaryHost: String { serviceRoutes.preferredHost }
    static var contactHost: String { contactRoutes.preferredHost }

    static func networkChanged() {
        serviceRoutes.reset()
        contactRoutes.reset()
    }
    @MainActor private static var lastLink:JournalRetry.Link?
    @MainActor static func observed(_ link:JournalRetry.Link) {
        defer {lastLink=link}
        guard let lastLink,lastLink != link else {return}
        networkChanged()
    }
    private static let requestTimeout: TimeInterval = 12
    private static let host = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
    struct Problem: LocalizedError {
        let status: Int
        let code: String
        let diagnostic: String?
        init(status: Int, code: String, diagnostic: String? = nil) {
            self.status = status; self.code = code; self.diagnostic = diagnostic
        }
        var errorDescription: String? {
            switch code {
            case "endpoint": L("请输入此版支持的同步专用 HTTPS 地址（不带路径）。")
            case "key": L("请输入完整的 64 位口令或密钥。")
            case "date": L("请输入有效的日期（yyyy-MM-dd）。")
            case "invalid_credentials": L("登录信息不正确，请重新核对。")
            case "invalid_password": L("密码至少需要 6 个字符，且不能超过 256 字节。")
            case "password_mismatch": L("两次输入的密码不一致。")
            case "password_not_configured": L("账号尚未设置密码。请用备用密钥登录后设置。")
            case "password_changed": L("密码已在其他设备更新，请重试。")
            case "password_auth_failed", "invalid_proof", "bad_password": L("伴侣 ID 或密码不正确。")
            case "already_bound": L("此账号已经绑定，请刷新绑定状态。")
            case "own_invite_pending": L("请先撤销自己生成的绑定码，再使用对方的绑定码。")
            case "not_pending": L("没有待使用的绑定码。")
            case "invalid_pairing_text": L("请复制以 partner3. 开头的完整绑定码，不要填写账号恢复密钥。")
            case "space_changed": L("绑定已变化，请刷新绑定状态后再试。")
            case "consent_required": L("两边都确认启用同步后，才能读取共同手帐。")
            case "pair_required": L("请先和另一半绑定。")
            case "edit_conflict": L("对方刚修改过同一条记录，没有覆盖对方的内容。")
            case "invalid_invite_or_already_bound": L("绑定码已使用、已过期，或账号已经绑定。")
            case "space_limit": L("共同手帐已达当前记录上限。")
            case "slow_down": L("操作太频繁，请稍后再试。")
            case "bad_login": L("账号或登录密钥不正确。")
            case "invalid_registration": L("注册口令与账号不匹配。")
            case "already_registered": L("该账号已注册，请用原来的登录密钥。")
            case "login_required": L("登录已失效，请重新登录。")
            case "account_number_taken": L("这个伴侣 ID 已被使用，请换一个。")
            case "account_number_locked": L("伴侣 ID 创建后不能更改。")
            case "invalid_account_number": L("伴侣 ID 需为 6–12 位数字，且不以 0 开头。")
            case "invalid_display_name": L("请填写 1–32 个字符的用户名，不含控制字符。")
            case "invalid_avatar": L("头像格式不正确或图片过大，请重新选择。")
            case "invalid_profile": L("请检查用户名、账号 ID 和头像。")
            case "account_setup_required": L("账号服务暂不可用，你的本地记录没有更改。")
            case "invalid_invite": L("邀请码不正确、已过期或已使用。")
            case "already_paired": L("已绑定，请刷新。")
            case "not_paired": L("请先完成绑定。")
            case "record_conflict": L("对方已改过这条记录。本次没有覆盖对方；可以放弃待发送改动后刷新。")
            case "pilot_full": L("测试同步已达记录上限。")
            case "unexpected_response": diagnostic.map { LF("服务器返回了无法识别的响应。\n{0}",$0) }
                ?? LF("服务器返回了无法识别的响应（HTTP {0}）。",String(status))
            case "setup_required": L("同步服务尚未完成配置。")
            default: LF("同步服务未接受操作（HTTP {0}）。",String(status))
            }
        }
    }
    /// UI-only classification. Do not expose URL, request body or error descriptions.
    static func connectionMessage(_ error: Error) -> String? {
        if let p = error as? Problem, (500...599).contains(p.status) {
            return "同步服务暂不可用，请稍后再试。"
        }
        guard let url = error as? URLError else { return nil }
        switch url.code {
        case .cannotFindHost, .dnsLookupFailed: return "系统 DNS 暂时无法解析同步地址。请稍后重试或切换网络。"
        case .timedOut: return "连接同步服务器超时。请稍后重试或切换网络。"
        case .notConnectedToInternet, .cannotConnectToHost, .networkConnectionLost,
             .dataNotAllowed, .internationalRoamingOff: return "当前网络无法连接同步服务器。"
        case .secureConnectionFailed, .serverCertificateHasBadDate, .serverCertificateUntrusted,
             .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid:
            return "无法验证同步服务器的安全连接。"
        default: return nil
        }
    }

    enum Route: String {
        case health, register, login, logout, me, records
        case invite = "pair/invite", join = "pair/join"
    }
    static func endpoint(_ input: String) throws -> String {
        var value = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.hasSuffix("/") { value.removeLast() }
        guard value == dedicated || value.range(of: #"\Ahttps://"# + host + #"\."# + host + #"\.workers\.dev\z"#, options: .regularExpression) != nil
        else { throw Problem(status: 0, code: "endpoint") }
        return value
    }
    static func key(_ input: String) throws -> String {
        let v = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard v.range(of: #"\A[0-9a-f]{64}\z"#, options: .regularExpression) != nil
        else { throw Problem(status: 0, code: "key") }
        return v
    }
    static func day(_ input: String) throws -> String {
        let value = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.range(of: #"\A20[0-9]{2}-[0-9]{2}-[0-9]{2}\z"#, options: .regularExpression) != nil
        else { throw Problem(status: 0, code: "date") }
        let fields = value.split(separator: "-").compactMap { Int($0) }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let parts = DateComponents(year: fields[0], month: fields[1], day: fields[2])
        guard parts.isValidDate(in: cal) else { throw Problem(status: 0, code: "date") }
        return value
    }
    static func today() -> String {
        let c = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: Date())
        return String(format: "%04d-%02d-%02d", c.year ?? 2026, c.month ?? 1, c.day ?? 1)
    }
    struct Record: Codable, Identifiable, Sendable {
        let id: String
        let kind: String
        let title: String
        let day: String
        let version: Int
        let deleted: Int
    }
    struct Draft: Codable, Sendable {
        let id: String
        let base: Int
        let deleted: Bool
        let kind: String?
        let title: String?
        let day: String?
        init(previous: Record?, kind: String, title: String, day: String, delete: Bool) throws {
            guard kinds.contains(kind), titles.contains(title), !delete || previous != nil else {
                throw Problem(status: 400, code: "bad_record")
            }
            self.id = previous?.id ?? UUID().uuidString.lowercased()
            self.base = previous?.version ?? 0
            self.deleted = delete
            self.kind = delete ? nil : kind
            self.title = delete ? nil : title
            self.day = delete ? nil : try SyncPilotWire.day(day)
        }
    }
    struct Reply: Decodable, Sendable {
        var ok: Bool?
        var mode: String?
        var version: Int?
        var ready: Bool?
        var slot: String?
        var loginKey: String?
        var token: String?
        var invite: String?
        var bound: Bool?
        var records: [Record]?
        var id: String?
        var error: String?
    }
    static func checkHealth(_ reply: Reply) throws {
        guard reply.ok == true, reply.mode == "synthetic-only", reply.version == 2 else {
            throw Problem(status: 200, code: "unexpected_response")
        }
        guard reply.ready == true else { throw Problem(status: 503, code: "setup_required") }
    }
    private static let responseLimit = 1_048_576

    /// Collect bounded URLSession delegate chunks rather than resuming an async
    /// iterator once per byte. The delegate also rejects redirects for bearer requests.
    private final class Transport: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        struct Read {
            var data = Data()
            var tooLarge = false
            var prefixComplete=false
            let limit:Int
            let acceptPrefix:Bool
            let continuation: CheckedContinuation<(Data, URLResponse), Error>
        }
        private let lock = NSLock()
        private var reads: [Int: Read] = [:]

        func begin(_ task: URLSessionDataTask, limit:Int, acceptPrefix:Bool, continuation: CheckedContinuation<(Data, URLResponse), Error>) {
            lock.lock(); defer { lock.unlock() }
            reads[task.taskIdentifier] = Read(limit:limit,acceptPrefix:acceptPrefix,continuation:continuation)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            lock.lock()
            let id = dataTask.taskIdentifier
            if let reading=reads[id],data.count>reading.limit-reading.data.count {
                if reading.acceptPrefix {
                    if !reading.prefixComplete {
                        reads[id]?.data.append(data.prefix(reading.limit-reading.data.count))
                        reads[id]?.prefixComplete=true
                    }
                } else {reads[id]?.tooLarge=true}
                lock.unlock()
                dataTask.cancel()
                return
            }
            if reads[id]?.tooLarge == false { reads[id]?.data.append(data) }
            lock.unlock()
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            lock.lock()
            let read = reads.removeValue(forKey: task.taskIdentifier)
            lock.unlock()
            guard let read else { return }
            if read.tooLarge { read.continuation.resume(throwing: Problem(status: 0, code: "unexpected_response")) }
            else if read.prefixComplete,let response=task.response {read.continuation.resume(returning:(read.data,response))}
            else if let error {
                // A DNS error is only safe to replay for a write if no body was sent,
                // and no HTTP response has arrived. A later failure is ambiguous.
                if let urlError = error as? URLError, ServiceRoutes.dnsFailure(urlError),
                   task.originalRequest?.httpMethod != "GET", task.countOfBytesSent != 0 || task.response != nil {
                    read.continuation.resume(throwing: URLError(.networkConnectionLost))
                } else { read.continuation.resume(throwing: error) }
            }
            else if let response = task.response { read.continuation.resume(returning: (read.data, response)) }
            else { read.continuation.resume(throwing: Problem(status: 0, code: "unexpected_response")) }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
    private final class InFlight: @unchecked Sendable {
        private let lock = NSLock()
        private var task: URLSessionDataTask?
        private var cancelled = false

        func start(_ task: URLSessionDataTask) {
            lock.lock()
            self.task = task
            let cancelled = self.cancelled
            lock.unlock()
            if cancelled { task.cancel() }
            task.resume()
        }
        func cancel() {
            lock.lock()
            cancelled = true
            let task = self.task
            lock.unlock()
            task?.cancel()
        }
    }
    private static let transportDelegate = Transport()
    private static let session = ephemeralSession(delegate:transportDelegate)
    private static func ephemeralSession(delegate:Transport, resourceTimeout:TimeInterval = 20) -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = requestTimeout
        configuration.timeoutIntervalForResource = resourceTimeout
        return URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
    }
    /// A replacement creates fresh native connections, without touching the
    /// system resolver, external URL requests or writes that are still in flight.
    private final class ServiceSession: @unchecked Sendable {
        private let delegate=Transport()
        private let session:URLSession
        init(resourceTimeout:TimeInterval = 20) {session=ephemeralSession(delegate:delegate,resourceTimeout:resourceTimeout)}
        deinit {session.finishTasksAndInvalidate()}
        func load(_ request:URLRequest,limit:Int) async throws -> (Data,URLResponse) {
            defer {withExtendedLifetime(self) {}}
            return try await boundedData(for:request,limit:limit,acceptPrefix:false,session:session,delegate:delegate)
        }
    }
    // Keep image upload and model latency separate from the diary's deadline and connection pool.
    private static let aiSession = ServiceSession(resourceTimeout:45)
    private static let aiProbeSession = ServiceSession(resourceTimeout:10)
    static func aiData(for request:URLRequest,limit:Int) async throws -> (Data,URLResponse) {
        let session = request.httpMethod == "GET" ? aiProbeSession : aiSession
        return try await session.load(request,limit:limit)
    }

    // Delegate reads are indexed by session-local task id. Do not share the delegate
    // with the short-lived journal and chat requests.
    private static let vaultDelegate=Transport()
    private static let vaultSession:URLSession = {
        let config=URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies=false
        config.httpCookieStorage=nil
        config.urlCredentialStorage=nil
        config.urlCache=nil
        config.timeoutIntervalForRequest=120
        config.timeoutIntervalForResource=120
        return URLSession(configuration:config,delegate:vaultDelegate,delegateQueue:nil)
    }()
    static func diagnostic(_ status: Int, ray: String?, type: String?, origin: String?, mitigated: String?,
                           contentType: String?, body: String?) -> String {
        let validRay = ray.flatMap { $0.range(of: #"\A[a-fA-F0-9]{8,40}-[A-Z]{3}\z"#, options: .regularExpression) == nil ? nil : $0 }
        var cfType = type.flatMap { $0.range(of: #"\A[0-9]{3,4}\z"#, options: .regularExpression) == nil ? nil : $0 }
        if cfType == nil, let body, body.utf8.count <= 8_192,
           body.range(of: #"(?i)\berror(?:\s+code)?\s*[:#]?\s*1010\b"#, options: .regularExpression) != nil { cfType = "1010" }
        let source: String
        if mitigated?.lowercased() == "challenge" { source = L("Cloudflare 验证页") }
        else if let cfType { source = LF("Cloudflare 错误 {0}",cfType) }
        else { source = validRay != nil ? L("经过 Cloudflare，拦截来源未确认") : L("未识别拦截来源") }
        let mime = contentType?.lowercased()
        let format = mime == nil ? L("未知") : mime?.contains("json") == true ? "JSON" : mime?.contains("html") == true ? "HTML" : L("其他")
        var result = ["HTTP \(status)", source, format]
        if cfType != nil, let origin, origin.range(of: #"\A[A-Za-z0-9_.-]{1,36}\z"#, options: .regularExpression) != nil { result.append(origin) }
        if let validRay { result.append("Ray " + validRay) }
        return result.joined(separator: " · ")
    }
    static func inviteCode(_ raw: String) throws -> String {
        let pattern = #"\Apartner3\.[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\.[0-9a-f]{64}\.[0-9a-f]{64}\z"#
        guard raw.utf8.count <= 4096 else { throw Problem(status: 0, code: "invalid_pairing_text") }
        let candidates = raw.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { $0.hasPrefix("partner3.") }
        guard candidates.count == 1, let code = candidates.first, code.range(of: pattern, options: .regularExpression) != nil else {
            throw Problem(status: 0, code: "invalid_pairing_text")
        }
        return code
    }
    struct SharedReply: Decodable, Sendable {
        var ok: Bool?
        var version: Int?
        var mode: String?
        var ready: Bool?
        var session: String?
        var username: String?
        var bound: Bool?
        var space: String?
        var role: String?
        var ownsPendingInvite: Bool { bound == false && role == "owner" && space != nil }
        var invite: String?
        var expires: Int64?
        var id: String?
        var entries: [EncryptedEntry]?
        var deleted: Bool?
        var error: String?
    }
    struct EncryptedEntry: Decodable, Sendable {
        let id: String
        let version: Int
        let cipher: String?
        let deleted: Int
    }
    enum SharedRoute: String {
        case health, register, login, logout, me, invite, join, entries, leave
        case cancelInvite = "cancel_invite"
        case deleteAccount = "delete_account"
        case blockReport = "block_report"
    }
    static func shared(_ route: SharedRoute, body: Data? = nil, token: String? = nil) async throws -> SharedReply {
        let result = try await transport(dedicated,"/v3/" + route.rawValue,body:body,token:token)
        return try JSONDecoder().decode(SharedReply.self, from: result)
    }
    /// Narrow, additive paired contact API. Never takes a caller-selected host or path.
    static func contact(_ path: String, body: Data, token: String) async throws -> Data {
        guard ["/v6/contact/status", "/v6/contact/chat/send", "/v6/contact/chat/poll", "/v6/contact/chat/receipts",
               "/v6/contact/location/start", "/v6/contact/location/update",
               "/v6/contact/location/stop", "/v6/contact/location/peer"].contains(path),
              body.count <= 6_700 else { throw Problem(status: 0, code: "unexpected_response") }
        let data = try await transport(dedicated, path, body: body, token: token)
        guard data.count <= 192 * 1024 else { throw Problem(status: 0, code: "unexpected_response") }
        return data
    }
    static func call(_ host: String, _ route: Route, body: Data? = nil, token: String? = nil) async throws -> Reply {
        let result = try await transport(host,"/api/" + route.rawValue,body:body,token:token)
        return try JSONDecoder().decode(Reply.self, from: result)
    }
    static func boundedData(for request:URLRequest,limit:Int,acceptPrefix:Bool=false) async throws -> (Data,URLResponse) {
        try await boundedData(for:request,limit:limit,acceptPrefix:acceptPrefix,session:session,delegate:transportDelegate)
    }
    private static func boundedData(for request:URLRequest,limit:Int,acceptPrefix:Bool,session:URLSession,
                                    delegate:Transport) async throws -> (Data,URLResponse) {
        let flight=InFlight()
        return try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation()
            return try await withCheckedThrowingContinuation {continuation in
                let task=session.dataTask(with:request)
                delegate.begin(task,limit:limit,acceptPrefix:acceptPrefix,continuation:continuation)
                flight.start(task)
            }
        },onCancel:{ flight.cancel() })
    }

    struct VaultReply:Sendable {
        let packet:Data
        let etag:String
    }
    static let vaultLimit=64*1024*1024
    private static func vaultTag(_ value:String) -> Bool {
        value.range(of:#"\A"[A-Za-z0-9._-]{1,128}"\z"#,options:.regularExpression) != nil
    }

    /// The private vault lives only on the compiled-in relay. It is never routed
    /// through the shared diary, contact Worker, or a backup-supplied endpoint.
    static func vault(account:String,token:String,digest:String,packet:Data?=nil,etag:String?=nil,
                      load: (@Sendable (URLRequest,Int) async throws -> (Data,URLResponse))?=nil) async throws -> VaultReply {
        try Task.checkCancellation()
        let invalid=Problem(status:0,code:"unexpected_response")
        let pattern = #"\Ahttps://(?:"# + host + #"\.)+[a-z]{2,63}\z"#
        guard let origin=contactPreferredOrigin,origin != dedicated,origin != backupOrigin,origin != secondaryDomain,
              origin.utf8.count<=261,
              origin.range(of:pattern,options:.regularExpression) != nil,
              let url=URL(string:origin+"/v1/private/ios"),try accountNumber(account)==account,
              try key(token)==token,digest.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil,
              etag.map(vaultTag) != false,packet != nil || etag==nil else {throw invalid}
        var request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:120)
        request.httpShouldHandleCookies=false
        request.setValue("no-store",forHTTPHeaderField:"Cache-Control")
        request.setValue("Bearer "+token,forHTTPHeaderField:"Authorization")
        request.setValue(account,forHTTPHeaderField:"X-Partner-Account")
        request.setValue(digest,forHTTPHeaderField:"X-Partner-Vault")
        request.setValue("application/octet-stream",forHTTPHeaderField:"Accept")
        if let packet {
            guard (32...vaultLimit).contains(packet.count) else {throw Problem(status:413,code:"too_large")}
            request.httpMethod="PUT"
            request.httpBody=packet
            request.setValue(String(packet.count),forHTTPHeaderField:"Content-Length")
            request.setValue(String(packet.count),forHTTPHeaderField:"X-Partner-Bytes")
            request.setValue("application/octet-stream",forHTTPHeaderField:"Content-Type")
            request.setValue(etag ?? "*",forHTTPHeaderField:etag==nil ? "If-None-Match":"If-Match")
        }
        let limit=packet==nil ? vaultLimit : 16_384
        let result:(Data,URLResponse)
        if let load {result=try await load(request,limit)}
        else {result=try await boundedData(for:request,limit:limit,acceptPrefix:false,session:vaultSession,delegate:vaultDelegate)}
        try Task.checkCancellation()
        guard let http=result.1 as? HTTPURLResponse,http.url==url,result.0.count<=limit else {throw invalid}
        guard http.statusCode==200 || (packet != nil && http.statusCode==201) else {
            throw Problem(status:http.statusCode,code:"vault")
        }
        guard let tag=http.value(forHTTPHeaderField:"ETag"),vaultTag(tag) else {throw invalid}
        if packet==nil {
            guard http.mimeType?.lowercased()=="application/octet-stream",result.0.count>=32 else {throw invalid}
        }
        return VaultReply(packet:result.0,etag:tag)
    }

    /// Route only the fixed Partner APIs. URLSession keeps normal hostname/SNI verification
    /// on each host. Never change the logical origin used by account and journal storage.
    final class ServiceRoutes: @unchecked Sendable {
        private let backup: String?
        private let contactOnly: Bool
        private let origins: [String]
        private let lock = NSLock()
        // No account identifiers, request bodies or credentials in the route cache.
        private var validUntil: ContinuousClock.Instant?
        private var preferredOrigin: String?
        private var failedWrite: (origin:String, until:ContinuousClock.Instant)?
        private var issued = 0, settled = 0
        private var saltGraceUsed=false
        private var rejectedOrigins=[String:ContinuousClock.Instant]()
        private var native:ServiceSession?
        private var limitedUntil=[String:ContinuousClock.Instant]()

        private func nativeSession() -> ServiceSession {
            lock.lock(); defer {lock.unlock()}
            if let native {return native}
            let next=ServiceSession()
            native=next
            return next
        }

        // Scope cooling to a service, never a username, object or query string.
        private func scope(_ path:String) -> String {
            if path.hasPrefix("/v6/contact/media/") {return "media"}
            if path.hasPrefix("/v6/contact/") {return "contact"}
            if path.hasPrefix("/v5/") {return "account"}
            if path=="/v4/profile" || path=="/v4/register" {return "profile"}
            if path.hasPrefix("/v3/") {return "pair"}
            return "journal"
        }
        private func permitted(_ path:String,at now:ContinuousClock.Instant) throws {
            lock.lock();defer {lock.unlock()}
            if let until=limitedUntil[scope(path)],now<until {throw Problem(status:429,code:"slow_down")}
        }
        private func cool(_ path:String,until:ContinuousClock.Instant) {
            lock.lock();defer {lock.unlock()}
            let key=scope(path)
            limitedUntil[key]=max(until,limitedUntil[key] ?? until)
        }
        private static func cooldown(_ reply:HTTPURLResponse,_ data:Data) -> Int? {
            let header=reply.value(forHTTPHeaderField:"Retry-After")
            struct Failure:Decodable {let error:String}
            let limit=reply.statusCode==429 || (reply.statusCode>=400 && data.count<=16_384 &&
                (try? JSONDecoder().decode(Failure.self,from:data))?.error=="slow_down")
            guard limit || header != nil else {return nil}
            var seconds=70
            if let header {
                if let numeric=Int(header) {seconds=max(seconds,min(numeric,86_400))}
                else {
                    let formatter=DateFormatter()
                    formatter.locale=Locale(identifier:"en_US_POSIX")
                    formatter.timeZone=TimeZone(secondsFromGMT:0)
                    formatter.dateFormat="EEE, dd MMM yyyy HH:mm:ss zzz"
                    if let date=formatter.date(from:header) {
                        seconds=max(seconds,Int(min(date.timeIntervalSinceNow.rounded(.up),86_400)))
                    }
                }
            }
            return seconds
        }

        typealias Loader = @Sendable (URLRequest,Int) async throws -> (Data,URLResponse)
        func liveLoad(_ request:URLRequest,_ limit:Int,now:@Sendable ()->ContinuousClock.Instant = {.now},
                      load:Loader?=nil) async throws -> (Data,URLResponse) {
            try Task.checkCancellation()
            guard let url=request.url,origins.contains(where:{url.absoluteString.hasPrefix($0+"/")}),
                  request.value(forHTTPHeaderField:"Host")==nil else {throw Problem(status:0,code:"endpoint")}
            try permitted(url.path,at:now())
            let result:(Data,URLResponse)
            if let load {result=try await load(request,limit)}
            else {result=try await nativeSession().load(request,limit:limit)}
            if let http=result.1 as? HTTPURLResponse,http.url==url,
               let seconds=Self.cooldown(http,result.0) {
                cool(url.path,until:now().advanced(by:.seconds(seconds)))
            }
            try Task.checkCancellation()
            return result
        }

        init(backup: String?, preferBackup: Bool = false, contactOnly: Bool = false) {
            self.contactOnly = contactOnly
            let pattern = #"\Ahttps://(?:"# + host + #"\.)+[a-z]{2,63}\z"#
            if let backup, backup != dedicated, backup.utf8.count <= 261,
               !contactOnly || (backup == contactAlternate && backup != backupOrigin),
               backup.range(of: pattern, options: .regularExpression) != nil {
                self.backup = backup
            } else { self.backup = nil }
            var routes = [dedicated]
            if let other = self.backup {
                routes.insert(other, at: preferBackup ? 0 : 1)
                if (contactOnly ? other == contactPreferredOrigin : other == backupOrigin),
                   !routes.contains(secondaryDomain) {
                    routes.append(secondaryDomain)
                }
            }
            origins = routes
        }

        // Read only while holding lock. Return to the configured default after the preference expires.
        private func preferred(at now: ContinuousClock.Instant) -> String {
            guard let until = validUntil, until > now, let preferredOrigin else { return origins[0] }
            return preferredOrigin
        }
        var usingBackup: Bool {
            lock.lock(); defer { lock.unlock() }
            return preferred(at: .now) == backup
        }
        var preferredHost: String {
            lock.lock(); defer { lock.unlock() }
            return URL(string: preferred(at: .now))?.host ?? ""
        }

        func reset() {
            lock.lock(); defer { lock.unlock() }
            // An old in-flight response must not repin the previous network's route.
            settled = issued
            validUntil = nil
            preferredOrigin = nil
            failedWrite = nil
            rejectedOrigins.removeAll()
            native=nil
            // A link handoff does not lift a server's Retry-After limit.
        }

        private func exhausted(ticket:Int) {
            lock.lock(); defer {lock.unlock()}
            guard ticket>settled else {return}
            settled=ticket
            validUntil=nil;preferredOrigin=nil;failedWrite=nil
            native=nil
        }

        private func rejectAlternative(_ origin:String,ticket:Int,at now:ContinuousClock.Instant) {
            lock.lock();defer {lock.unlock()}
            guard ticket>settled else {return}
            rejectedOrigins[origin]=now.advanced(by:.seconds(120))
        }

        private func needsProbe(at now: ContinuousClock.Instant) -> Bool {
            lock.lock(); defer { lock.unlock() }
            return validUntil.map { $0 <= now } ?? true
        }

        private func preference(at now: ContinuousClock.Instant) -> (order: [String], ticket: Int) {
            lock.lock(); defer { lock.unlock() }
            issued &+= 1
            let first = preferred(at: now)
            var order = [first] + origins.filter { $0 != first }
            rejectedOrigins=rejectedOrigins.filter {$0.value>now}
            order.removeAll {rejectedOrigins[$0] != nil}
            if let failedWrite, failedWrite.until > now {
                if let position=order.firstIndex(of:failedWrite.origin) {
                    order.append(order.remove(at:position))
                }
            }
            return (order, issued)
        }

        private func selected(origin: String, at now: ContinuousClock.Instant, ticket: Int, loginSalt:Bool=false) {
            lock.lock(); defer { lock.unlock() }
            // Ignore a late completion if a concurrent call already changed routes.
            guard ticket > settled else { return }
            settled = ticket
            // Repeated background pulls must not keep an alternate route selected forever.
            if origin == origins[0] || origin != preferred(at: now) || validUntil == nil {
                validUntil = now.advanced(by: .seconds(120))
                saltGraceUsed=false
            } else if loginSalt,!saltGraceUsed,let until=validUntil,until<now.advanced(by:.seconds(8)) {
                // One short grace period keeps the login POST on the salt's
                // verified route. Polling and repeated sign-ins cannot renew it.
                validUntil=now.advanced(by:.seconds(8))
                saltGraceUsed=true
            }
            preferredOrigin = origin
            failedWrite = nil
        }

        fileprivate static func dnsFailure(_ error: URLError) -> Bool {
            error.code == .cannotFindHost || error.code == .dnsLookupFailed
        }

        private func forgetRoute(_ origin:String, at now:ContinuousClock.Instant, ticket:Int) {
            lock.lock(); defer {lock.unlock()}
            guard ticket>settled else {return}
            settled=ticket
            validUntil=nil
            // Only affect a subsequent independent operation. No replay of this request.
            failedWrite=(origin,now.advanced(by:.seconds(30)))
        }

        private static func retryableGateway(_ http: HTTPURLResponse, _ data: Data) -> Bool {
            guard [502,503,504,520,521,522,523,524].contains(http.statusCode),
                  http.value(forHTTPHeaderField: "Retry-After") == nil else { return false }
            struct Failure: Decodable { let error: String }
            if data.count <= 16_384, let body = try? JSONDecoder().decode(Failure.self, from: data),
               ["setup_required", "slow_down"].contains(body.error) { return false }
            return true
        }

        private static let contactHealth = "/v6/contact/health"

        private func probePath(for path: String) -> String? {
            if contactOnly { return Self.contactHealth }
            switch path {
            case "/v5/register": return SyncService.account.rawValue
            case "/v4/register", "/v3/register", "/v3/login", "/v3/invite", "/v3/join": return SyncService.pairing.rawValue
            default: return nil
            }
        }

        private func recoveryProbe(for path:String) -> String? {
            if contactOnly {return path==Self.contactHealth ? nil:Self.contactHealth}
            switch path {
            case "/v5/password/salt":return SyncService.account.rawValue
            case "/v3/me","/v4/profile":return SyncService.pairing.rawValue
            case "/v4/journal/status":return SyncService.journal.rawValue
            default:return nil
            }
        }

        private enum ProbeEvent:Sendable {
            case start(Int),timeout,ready(String),retry(String,URLError.Code),gateway(String,Int),rejected(String,Error)
        }
        private func health(_ path:String,origin:String,timeout:TimeInterval,load:Loader) async throws -> ProbeEvent {
            // Construct the probe from scratch. Never inherit caller headers, bytes or query.
            guard path==Self.contactHealth || SyncService(rawValue:path) != nil,
                  origins.contains(origin),let url=URL(string:origin+path) else {
                throw Problem(status:0,code:"endpoint")
            }
            var request=try jsonRequest(dedicated,path)
            request.url=url
            request.httpShouldHandleCookies=false
            request.timeoutInterval=timeout
            try Task.checkCancellation()
            do {
                let (data,response)=try await load(request,8192)
                try Task.checkCancellation()
                guard let http=response as? HTTPURLResponse,http.url==request.url,data.count<=8192 else {
                    throw Problem(status:0,code:"unexpected_response")
                }
                if let cooldown=Self.cooldown(http,data) {
                    cool(path,until:ContinuousClock.now.advanced(by:.seconds(cooldown)))
                    throw Problem(status:429,code:"slow_down")
                }
                if Self.retryableGateway(http,data) {return .gateway(origin,http.statusCode)}
                guard http.statusCode==200,http.mimeType?.lowercased()=="application/json" else {
                    throw Problem(status:http.statusCode,code:"unexpected_response")
                }
                guard try ready(path,data) else {throw Problem(status:503,code:"setup_required")}
                return .ready(origin)
            } catch let error as URLError {
                try Task.checkCancellation()
                guard Self.dnsFailure(error) || [.timedOut,.networkConnectionLost,.cannotConnectToHost].contains(error.code)
                else {throw error}
                return .retry(origin,error.code)
            }
        }

        /// One anonymous request on a healthy link. Only a stall or a transport
        /// failure starts the next public GET. A successful response chooses a
        /// single destination for the subsequent account or contact operation.
        fileprivate func choose(_ path:String,stagger:Duration,now:() -> ContinuousClock.Instant = { .now },
                                load:@escaping Loader) async throws {
            guard contactOnly ? path == Self.contactHealth : SyncService(rawValue:path) != nil else {
                throw Problem(status:0,code:"endpoint")
            }
            try Task.checkCancellation()
            try permitted(path,at:now())
            let plan=preference(at:now())
            guard let preferred=plan.order.first else {throw Problem(status:0,code:"unexpected_response")}
            let origin=try await withThrowingTaskGroup(of:ProbeEvent.self,returning:String.self) { group in
                defer {group.cancelAll()}
                // Some system resolvers wait twice for ~5s. Leave enough time for
                // TLS and a first byte, while alternatives still start promptly.
                group.addTask {try await Task.sleep(for:.seconds(18));return .timeout}
                for step in 1..<plan.order.count {
                    group.addTask {try await Task.sleep(for:stagger*step);return .start(step)}
                }
                var started=0,active=0
                var preferredPending=true
                var stop:Error?
                func launch() {
                    let index=started
                    let origin=plan.order[index]
                    started+=1;active+=1
                    group.addTask { [self] in
                        do {return try await health(path,origin:origin,timeout:index==0 ? 16:13,load:load)}
                        catch {
                            try Task.checkCancellation()
                            if index==0 || error is CancellationError {throw error}
                            if let issue=error as? Problem,issue.status != 429,issue.code != "slow_down" {
                                return .rejected(origin,issue)
                            }
                            if let issue=error as? URLError,
                               [.secureConnectionFailed,.serverCertificateUntrusted,.serverCertificateHasBadDate,
                                .serverCertificateHasUnknownRoot,.serverCertificateNotYetValid,.clientCertificateRejected,
                                .clientCertificateRequired,.badServerResponse].contains(issue.code) {
                                return .rejected(origin,issue)
                            }
                            throw error
                        }
                    }
                }
                launch()
                while let event=try await group.next() {
                    try Task.checkCancellation()
                    switch event {
                    case .ready(let chosen):
                        if stop==nil || chosen==preferred {return chosen}
                    case .start(let step):
                        if stop==nil,step==started {launch()}
                    case .timeout:
                        exhausted(ticket:plan.ticket)
                        throw URLError(.timedOut)
                    case .rejected(let origin,let reason):
                        // A failing speculative alternative must not cancel an
                        // already-started preferred TLS exchange. From this point
                        // only the preferred host may win; no new probes start.
                        rejectAlternative(origin,ticket:plan.ticket,at:now())
                        guard preferredPending else {throw reason}
                        stop=reason
                    case .retry(let failed,_),.gateway(let failed,_):
                        if failed==preferred {preferredPending=false}
                        if let stop {
                            if !preferredPending {throw stop}
                            continue
                        }
                        active-=1
                        if started<plan.order.count {launch()}
                        else if active==0 {
                            exhausted(ticket:plan.ticket)
                            if case .gateway(_,let status)=event {throw Problem(status:status,code:"unexpected_response")}
                            if case .retry(_,let code)=event {throw URLError(code)}
                        }
                    }
                }
                throw CancellationError()
            }
            try Task.checkCancellation()
            let finished=now()
            try permitted(path,at:finished)
            selected(origin:origin,at:finished,ticket:plan.ticket)
            guard !needsProbe(at:finished) else {throw URLError(.networkConnectionLost)}
        }

        fileprivate func ready(_ path: String, _ data: Data) throws -> Bool {
            if let service = SyncService(rawValue: path) { return try service.ready(data) }
            struct ContactHealth: Decodable { let ok, readReceipts: Bool; let version: Int }
            guard path == Self.contactHealth,
                  let reply = try? JSONDecoder().decode(ContactHealth.self, from: data), reply.version == 1
            else { throw Problem(status: 200, code: "unexpected_response") }
            return reply.ok && reply.readReceipts
        }

        func response(for request: URLRequest, limit: Int, isolation: isolated (any Actor)? = #isolation,
                      now: () -> ContinuousClock.Instant = { .now },
                      quickProbe:Loader?=nil,stagger:Duration = .milliseconds(2500),
                      load: (URLRequest, Int) async throws -> (Data, URLResponse)) async throws -> (Data, HTTPURLResponse) {
            let invalid = Problem(status: 0, code: "endpoint")
            guard let original = request.url?.absoluteString, original.hasPrefix(dedicated + "/"),
                  request.value(forHTTPHeaderField: "Host") == nil, request.httpBodyStream == nil else { throw invalid }
            let suffix = original.dropFirst(dedicated.count)
            let path = String(suffix.prefix { $0 != "?" })
            guard ["/v3/", "/v4/", "/v5/", "/v6/contact/"].contains(where: { path.hasPrefix($0) }),
                  contactOnly == path.hasPrefix("/v6/contact/"),
                  !path.contains("."), !path.contains("%"), !path.contains("//"), !suffix.contains("#") else { throw invalid }
            // A cold, reset or expired route needs an anonymous check before
            // the account number or session token goes to any one origin.
            let read = request.httpMethod == "GET" && request.httpBody == nil
            if let quickProbe {
                try permitted(path,at:now())
                let health=request.httpMethod=="POST" ? probePath(for:path) :
                    (read ? recoveryProbe(for:path):nil)
                if backup != nil,let health,needsProbe(at:now()) {
                    try await choose(health,stagger:stagger,now:now,load:quickProbe)
                }
            } else if backup != nil, request.httpMethod == "POST",
               let health = probePath(for: path), needsProbe(at: now()) {
                var probe = try jsonRequest(dedicated, health)
                probe.httpShouldHandleCookies = false
                let (data, http) = try await response(for: probe, limit: 8192, isolation: isolation, now: now, load: load)
                try Task.checkCancellation()
                if http.statusCode == 429 { throw Problem(status: 429, code: "slow_down") }
                guard http.statusCode == 200, http.mimeType?.lowercased() == "application/json" else {
                    throw Problem(status: http.statusCode, code: "unexpected_response")
                }
                guard try ready(health, data) else { throw Problem(status: 503, code: "setup_required") }
            }
            let plan = preference(at: now())
            let smallRead = read && request.value(forHTTPHeaderField: "Accept") != "application/octet-stream"
            let started = now()
            for (index, origin) in plan.order.enumerated() {
                try Task.checkCancellation()
                var candidate = request
                guard let url = URL(string: origin + suffix) else { throw invalid }
                candidate.url = url
                // Some direct China Mobile handshakes take over 9 seconds. Give the
                // preferred origin extra time, then bound the remaining route attempts.
                if smallRead && plan.order.count > 1 {
                    let publicCheck = path == Self.contactHealth || SyncService(rawValue:path) != nil
                    let seconds: TimeInterval = index == 0 ? (publicCheck ? 16 : 11) : (plan.order.count == 3 ? 7 : 9)
                    let elapsed=started.duration(to:now()).components
                    let remaining=24-Double(elapsed.seconds)-Double(elapsed.attoseconds)/1e18
                    guard remaining>0.1 else {exhausted(ticket:plan.ticket);throw URLError(.timedOut)}
                    candidate.timeoutInterval = min(request.timeoutInterval, seconds,remaining)
                }
                func canSwitch() -> Bool {
                    index + 1 < plan.order.count && started.duration(to: now()) < .seconds(24)
                }
                do {
                    let (data, response) = try await load(candidate, limit)
                    try Task.checkCancellation()
                    guard let http = response as? HTTPURLResponse, http.url == candidate.url,
                          !(300..<400).contains(http.statusCode), data.count <= limit else {
                        throw Problem(status: (response as? HTTPURLResponse)?.statusCode ?? 0, code: "unexpected_response")
                    }
                    if Self.retryableGateway(http, data) {
                        if read, canSwitch() { continue }
                        if read {exhausted(ticket:plan.ticket)}
                        else { forgetRoute(origin,at:now(),ticket:plan.ticket) }
                    }
                    if (200..<300).contains(http.statusCode),
                       http.mimeType?.lowercased() == request.value(forHTTPHeaderField: "Accept") {
                        let health = path == Self.contactHealth || SyncService(rawValue: path) != nil
                        if !health || (http.statusCode == 200 && (try? ready(path, data)) == true) {
                            selected(origin: origin, at: now(), ticket: plan.ticket,loginSalt:path=="/v5/password/salt")
                        }
                    }
                    return (data,http)
                } catch let error as URLError {
                    try Task.checkCancellation()
                    let retryRead = read && [.networkConnectionLost, .timedOut, .cannotConnectToHost].contains(error.code)
                    // Never replay an ambiguous POST. The next independent operation
                    // selects a working route using an anonymous GET before sending.
                    if !read,
                       [.networkConnectionLost,.cannotConnectToHost,.timedOut,.notConnectedToInternet].contains(error.code) {
                        forgetRoute(origin,at:now(),ticket:plan.ticket)
                    }
                    guard Self.dnsFailure(error) || retryRead else {throw error}
                    guard canSwitch() else {exhausted(ticket:plan.ticket);throw error}
                }
            }
            throw invalid
        }
    }

    static func routes(for request: URLRequest) -> ServiceRoutes {
        request.url?.path.hasPrefix("/v6/contact/") == true ? contactRoutes : serviceRoutes
    }

    static func serviceData(for request: URLRequest, limit: Int) async throws -> (Data, HTTPURLResponse) {
        let routes=routes(for:request)
        let fetch:ServiceRoutes.Loader = {try await routes.liveLoad($0,$1)}
        return try await routes.response(for:request,limit:limit,quickProbe:fetch,load:fetch)
    }

    /// Explicit sender action only. Fixed public hosts, no cookies/auth/referer, no redirects, bounded HTML.
    static func publicChatLinkHTML(_ url:URL,hosts:Set<String>,limit:Int) async throws -> Data {
        // This helper admits only the app's fixed default set even if a caller passes a broader set.
        let recognized:Set<String>=["www.apple.com","apple.com","support.apple.com","developer.apple.com","music.apple.com",
            "github.com","docs.github.com","youtube.com","www.youtube.com","en.wikipedia.org","zh.wikipedia.org","ja.wikipedia.org","ko.wikipedia.org"]
        guard let checked=URLComponents(url:url,resolvingAgainstBaseURL:false),
              checked.scheme?.lowercased()=="https",checked.user==nil,checked.password==nil,
              checked.port==nil || checked.port==443,let host=url.host(percentEncoded:true)?.lowercased(),
              recognized.contains(host),hosts.contains(host),(1...96*1024).contains(limit)
        else {throw URLError(.badURL)}
        var request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:8)
        request.httpShouldHandleCookies=false
        request.setValue("text/html",forHTTPHeaderField:"Accept")
        let (html,response)=try await boundedData(for:request,limit:limit,acceptPrefix:true)
        guard let http=response as? HTTPURLResponse,http.url==url,http.statusCode==200,
              http.mimeType?.lowercased()=="text/html" else {throw URLError(.badServerResponse)}
        return html
    }

    /// Public track metadata only. No login headers, cookies, redirects or app content.
    static func publicMusicData(_ url:URL,limit:Int,acceptPrefix:Bool) async throws -> Data {
        guard let query=URLComponents(url:url,resolvingAgainstBaseURL:false),
              query.scheme=="https",query.user==nil,query.password==nil,query.port==nil,
              ["itunes.apple.com","open.spotify.com","music.163.com","y.qq.com"].contains(query.host ?? ""),
              (1...responseLimit).contains(limit) else {throw URLError(.badURL)}
        let request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:9)
        let (bytes,response)=try await boundedData(for:request,limit:limit,acceptPrefix:acceptPrefix)
        guard let checked=response as? HTTPURLResponse,(200..<300).contains(checked.statusCode) else {throw URLError(.badServerResponse)}
        return bytes
    }

    private static func jsonRequest(_ host: String, _ path: String) throws -> URLRequest {
        guard let url = URL(string: try endpoint(host) + path) else {
            throw Problem(status: 0, code: "endpoint")
        }
        let check = path == "/v6/contact/health" || SyncService(rawValue:path) != nil
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: check ? 16 : requestTimeout)
        request.setValue("PartnerSync-iOS/1.0", forHTTPHeaderField: "User-Agent")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
        return request
    }

    private static func transport(_ host: String, _ path: String, body: Data?, token: String?, method: String? = nil) async throws -> Data {
        var request = try jsonRequest(host, path)
        if let token { request.setValue("Bearer " + (try key(token)), forHTTPHeaderField: "Authorization") }
        if let body {
            request.httpMethod = method ?? "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        let (data,response): (Data, URLResponse)
        if host == dedicated && !path.hasPrefix("/api/") {
            (data,response) = try await serviceData(for: request, limit: responseLimit)
        } else {
            // The synthetic test harness has its own credentials and must never switch hosts.
            (data,response) = try await boundedData(for: request, limit: responseLimit)
        }
        let http = response as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        let mime = response.mimeType?.lowercased()
        func unexpected() -> Problem {
            var providerCode = http?.value(forHTTPHeaderField: "CF-Error-Type")
            if providerCode == nil, data.count <= 8192, mime?.contains("json") == true,
               let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
               object["ray_id"] != nil {
                let candidate = object["code"] as? String ?? (object["code"] as? Int).map { String($0) }
                if candidate?.range(of: #"\A1[0-9]{3}\z"#, options: .regularExpression) != nil { providerCode = candidate }
            }
            let details = diagnostic(code, ray: http?.value(forHTTPHeaderField: "CF-Ray"), type: providerCode,
                origin: http?.value(forHTTPHeaderField: "CF-Error-Origin"), mitigated: http?.value(forHTTPHeaderField: "CF-Mitigated"),
                contentType: mime, body: data.count <= 8192 ? String(data: data, encoding: .utf8) : nil)
            return Problem(status: code, code: "unexpected_response", diagnostic: details)
        }
        guard data.count <= responseLimit, !(300..<400).contains(code), mime == "application/json" else { throw unexpected() }
        guard (200..<300).contains(code) else {
            struct ErrorReply: Decodable { let error: String? }
            if let error = (try? JSONDecoder().decode(ErrorReply.self, from: data))?.error, error.range(of: #"\A[a-z][a-z_]{1,35}\z"#, options: .regularExpression) != nil {
                throw Problem(status: code, code: error)
            }
            throw unexpected()
        }
        return data
    }
}

extension SyncPilotWire {
    enum SyncService: String, CaseIterable {
        case account = "/v5/password/health"
        case pairing = "/v3/health"
        case journal = "/v4/health"

        var title: String {
            switch self {
            case .account: L("账号登录")
            case .pairing: L("伴侣绑定")
            case .journal: L("手帐同步")
            }
        }

        fileprivate func ready(_ data: Data) throws -> Bool {
            struct Health: Decodable {
                let ready: Bool
                let iterations, version: Int?
                let ok, storeFeatures: Bool?
                let mode: String?
            }
            let unexpected = Problem(status: 200, code: "unexpected_response")
            guard let reply = try? JSONDecoder().decode(Health.self, from: data) else { throw unexpected }
            switch self {
            case .account:
                guard reply.iterations == Password.iterations else { throw unexpected }
            case .pairing:
                guard reply.ok == true, reply.version == 3, reply.mode == "partner-shared" else { throw unexpected }
                if reply.storeFeatures == false { return false }
            case .journal:
                guard reply.ok == true, reply.version == 4 else { throw unexpected }
            }
            return reply.ready
        }
    }

    enum ProbeState: Equatable {
        case checking, ready, skipped, limited
        case failed(String)
    }

    enum ProtectedService: CaseIterable {
        case media, vault
        var title: String { self == .media ? L("聊天附件") : L("私人云备份") }
        var configured: Bool { self == .media || contactPreferredOrigin != nil }
    }

    /// A 401 login_required proves the anonymous probe reached the authentication
    /// boundary only. Never send an account, space, bearer, vault identifier or file.
    @MainActor static func checkProtectedService(_ service: ProtectedService,
        load: (URLRequest, Int) async throws -> (Data, URLResponse) = { request,limit in
            if request.url?.path=="/v1/private/ios" {return try await boundedData(for:request,limit:limit)}
            return try await contactRoutes.liveLoad(request,limit)
        }
    ) async -> ProbeState {
        guard service.configured, !Task.isCancelled else { return .skipped }
        do {
            let media = service == .media
            let path = media ? "/v6/contact/media/capabilities" : "/v1/private/ios"
            var request = try jsonRequest(dedicated, path)
            request.httpShouldHandleCookies = false
            request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
            let bytes: Data, http: HTTPURLResponse
            if media {
                (bytes, http) = try await contactRoutes.response(for: request, limit: 8192, load: load)
            } else {
                guard let origin = contactPreferredOrigin, ![dedicated, secondaryDomain, backupOrigin].contains(origin),
                      let url = URL(string: origin + path), url.scheme == "https", url.path == path,
                      url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else { return .skipped }
                request.url = url
                try Task.checkCancellation()
                let result = try await load(request, 8192)
                guard let response = result.1 as? HTTPURLResponse, response.url == url else { return .failed(L("服务未就绪")) }
                (bytes, http) = (result.0, response)
            }
            try Task.checkCancellation()
            if http.statusCode == 429 { return .limited }
            struct Denial: Decodable { let error: String }
            guard http.statusCode == 401, http.mimeType?.lowercased() == "application/json",
                  http.value(forHTTPHeaderField:"Cache-Control")?.lowercased().contains("no-store") == true,
                  bytes.count <= 8192, (try? JSONDecoder().decode(Denial.self, from: bytes))?.error == "login_required"
            else { return .failed(LF("服务器返回了无法识别的响应（HTTP {0}）。", String(http.statusCode))) }
            return .ready
        } catch {
            if Task.isCancelled || error is CancellationError { return .skipped }
            return .failed(L(connectionMessage(error) ?? "当前网络无法连接同步服务器。"))
        }
    }

    /// Check the actual contact Worker anonymously and independently of the journal origin.
    @MainActor static func checkContactService(
        stagger:Duration = .milliseconds(2500),
        load: @escaping ServiceRoutes.Loader = { try await contactRoutes.liveLoad($0,$1) }
    ) async -> ProbeState {
        do {
            try await contactRoutes.choose("/v6/contact/health",stagger:stagger,load:load)
            return .ready
        } catch {
            if Task.isCancelled || error is CancellationError { return .skipped }
            if let issue = error as? Problem {return issue.status == 429 ? .limited : .failed(L("服务未就绪"))}
            return .failed(L(connectionMessage(error) ?? "当前网络无法连接同步服务器。"))
        }
    }

    /// Run the same anonymous staggered checks as sign-in. Each successful
    /// health response is the diagnostic itself, without another network trip.
    @MainActor static func checkServices(
        routes: ServiceRoutes = serviceRoutes, stagger: Duration = .milliseconds(2500),
        load: ServiceRoutes.Loader? = nil,
        update: (SyncService, ProbeState) -> Void
    ) async {
        let fetch: ServiceRoutes.Loader = load ?? { try await routes.liveLoad($0,$1) }
        var stop = false
        for service in SyncService.allCases {
            guard !Task.isCancelled else { return }
            if stop { update(service, .skipped); continue }
            update(service, .checking)
            do {
                try await routes.choose(service.rawValue,stagger:stagger,load:fetch)
                update(service, .ready)
            } catch {
                guard !Task.isCancelled, !(error is CancellationError) else { return }
                if let issue = error as? Problem, issue.status == 429 || issue.code == "slow_down" {
                    stop = true
                    update(service, .limited)
                } else if let issue = error as? Problem, issue.code == "setup_required" {
                    update(service, .failed(L("服务未就绪")))
                } else if let issue = error as? Problem, issue.status > 0 {
                    // Only expose the numeric HTTP status, never a gateway body or headers.
                    update(service, .failed(LF("服务器返回了无法识别的响应（HTTP {0}）。", String(issue.status))))
                } else {
                    stop = true
                    update(service, .failed(L(connectionMessage(error) ?? "当前网络无法连接同步服务器。")))
                }
            }
        }
    }
}

extension SyncPilotWire {
    // Additive transport kept separate from the currently shipping v3 screens.
    struct DiaryReply: Decodable, Sendable {
        struct Row: Decodable, Sendable {
            let id: String
            let version: Int
            let seq: Int
            let cipher: String
            let deleted: Int
        }
        let space: String?
        let consented: Bool?
        let ready: Bool?
        let imported: Bool?
        let live: Bool?
        let rows: [Row]?
        let cursor: Int?
        let more: Bool?
        let id: String?
        let version: Int?
        let seq: Int?
    }
    private static func journalScope(_ space: String) throws -> String {
        guard space.range(of: #"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z"#, options: .regularExpression) != nil else {
            throw Problem(status: 0, code: "space_changed")
        }; return space
    }
    // A regex with a 250000 upper bound traps in Swift's matcher on macOS 15.
    // Check the same wire length and Base64URL alphabet before storage and upload.
    static func hasDiaryCipherFormat(_ cipher: String) -> Bool {
        let bytes = cipher.utf8
        guard (39...250_000).contains(bytes.count) else { return false }
        return bytes.allSatisfy { byte in
            switch byte {
            case 65...90, 97...122, 48...57, 45, 95: return true // A-Z, a-z, 0-9, - and _
            default: return false
            }
        }
    }
    static func diaryStatus(token: String) async throws -> DiaryReply {
        try await diary("status", token: token)
    }
    static func diaryConsent(space: String, token: String) async throws -> DiaryReply {
        try await diary("consent", body: JSONEncoder().encode(["space":journalScope(space)]), token: token)
    }
    static func diaryFinishImport(space: String, token: String) async throws -> DiaryReply {
        try await diary("finish_import", body: JSONEncoder().encode(["space":journalScope(space)]), token: token)
    }
    static func diaryPull(space: String, after: Int, token: String) async throws -> DiaryReply {
        guard (0...999_999_999_999_999).contains(after) else { throw Problem(status: 0, code: "invalid_cursor") }
        return try await diary("pull?space=\(journalScope(space))&after=\(after)", token: token)
    }
    static func diaryPush(space: String, id: String, base: Int, cipher: String, deleted: Bool, token: String) async throws -> DiaryReply {
        struct Mutation: Encodable { let space: String; let id: String; let base: Int; let cipher: String; let deleted: Bool }
        guard try key(id) == id, (0..<1_000_000_000).contains(base), !deleted || base>0,
              hasDiaryCipherFormat(cipher) else {
            throw Problem(status: 0, code: "bad_entry")
        }
        let mutation = Mutation(space:try journalScope(space), id:id, base:base, cipher:cipher, deleted:deleted)
        return try await diary("push", body:JSONEncoder().encode(mutation), token:token)
    }
    private static func diary(_ route: String, body: Data? = nil, token: String) async throws -> DiaryReply {
        let result = try await transport(dedicated, "/v4/journal/" + route, body: body, token: token)
        return try JSONDecoder().decode(DiaryReply.self, from: result)
    }
}


extension SyncPilotWire {
    struct AccountProfile: Codable, Equatable, Sendable {
        let displayName: String?
        let accountNumber: String?
        let avatar: String?

        enum CodingKeys: String, CodingKey { case displayName, accountNumber, avatar }

        func encode(to encoder: Encoder) throws {
            var box = encoder.container(keyedBy: CodingKeys.self)
            if let displayName { try box.encode(displayName, forKey: .displayName) } else { try box.encodeNil(forKey: .displayName) }
            if let accountNumber { try box.encode(accountNumber, forKey: .accountNumber) } else { try box.encodeNil(forKey: .accountNumber) }
            if let avatar { try box.encode(avatar, forKey: .avatar) } else { try box.encodeNil(forKey: .avatar) }
        }
    }

    struct AccountRegistration: Codable, Equatable, Sendable {
        let displayName: String
        let accountNumber: String
        let key: String
    }

    static func accountNumber(_ input: String) throws -> String {
        let raw = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard raw.range(of: #"\A[1-9][0-9]{5,11}\z"#, options: .regularExpression) != nil else {
            throw Problem(status: 0, code: "invalid_account_number")
        }
        return raw
    }

    static func displayName(_ input: String) throws -> String {
        let raw = input.trimmingCharacters(in: .whitespacesAndNewlines).precomposedStringWithCanonicalMapping
        guard (1...32).contains(raw.unicodeScalars.count),
              !raw.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) || CharacterSet.newlines.contains($0) })
        else { throw Problem(status: 0, code: "invalid_display_name") }
        return raw
    }

    static func createAccount(displayName: String, accountNumber: String, key raw: String) async throws -> SharedReply {
        let body = try JSONEncoder().encode(AccountRegistration(displayName: self.displayName(displayName),
            accountNumber: self.accountNumber(accountNumber), key: key(raw)))
        return try JSONDecoder().decode(SharedReply.self,
            from: await transport(dedicated, "/v4/register", body: body, token: nil))
    }

    static func accountProfile(token: String) async throws -> AccountProfile {
        let data = try await transport(dedicated, "/v4/profile", body: nil, token: token)
        return try decodedAccountProfile(data)
    }

    static func saveAccountProfile(displayName: String, accountNumber: String, avatar: String?, token: String) async throws -> AccountProfile {
        if let avatar, !isAccountAvatar(avatar) { throw Problem(status: 0, code: "invalid_avatar") }
        let profile = AccountProfile(displayName: try self.displayName(displayName),
                                     accountNumber: try self.accountNumber(accountNumber), avatar: avatar)
        let body = try JSONEncoder().encode(profile)
        let data = try await transport(dedicated, "/v4/profile", body: body, token: token, method: "PUT")
        let result = try decodedAccountProfile(data)
        guard result == profile else {
            throw Problem(status: 200, code: "unexpected_response")
        }
        return result
    }

    static func decodedAccountProfile(_ json: Data) throws -> AccountProfile {
        let doc = try JSONSerialization.jsonObject(with: json) as? [String: Any]
        guard let doc, doc.keys.contains("displayName"), doc.keys.contains("accountNumber"), doc.keys.contains("avatar")
        else { throw Problem(status: 200, code: "unexpected_response") }
        let profile = try JSONDecoder().decode(AccountProfile.self, from: json)
        switch (profile.displayName, profile.accountNumber) {
        case let (.some(name), .some(number)):
            guard try displayName(name) == name, try accountNumber(number) == number else {
                throw Problem(status: 200, code: "unexpected_response")
            }
        case (nil, nil):
            guard profile.avatar == nil else { throw Problem(status: 200, code: "unexpected_response") }
        default:
            throw Problem(status: 200, code: "unexpected_response")
        }
        if let avatar = profile.avatar, !isAccountAvatar(avatar) { throw Problem(status: 200, code: "unexpected_response") }
        return profile
    }

    static func isAccountAvatar(_ value: String) -> Bool {
        guard (16...100_000).contains(value.utf8.count), let bytes = Data(base64Encoded: value),
              bytes.count >= 8, bytes.count <= 75_000, bytes.base64EncodedString() == value
        else { return false }
        return bytes.prefix(3).elementsEqual([255,216,255]) && bytes.suffix(2).elementsEqual([255,217])
    }
}

extension SyncPilotWire {
    enum Password {
        static let iterations = 600_000

        static func normalized(_ raw: String, creating: Bool = false) throws -> String {
            let value = raw.precomposedStringWithCanonicalMapping
            let minimum = creating ? 6 : 1
            guard value.unicodeScalars.count >= minimum, value.utf8.count <= 256 else {
                throw Problem(status: 0, code: "invalid_password")
            }
            return value
        }

        static func validatedNew(_ raw: String, confirmation: String) throws -> String {
            let value = try normalized(raw, creating: true)
            guard value.utf8.elementsEqual(try normalized(confirmation, creating: true).utf8) else {
                throw Problem(status: 0, code: "password_mismatch")
            }
            return value
        }

        static func saltBytes(_ value: String) throws -> [UInt8] {
            guard value.range(of: #"\A[0-9a-f]{32}\z"#, options: .regularExpression) != nil else {
                throw Problem(status: 0, code: "unexpected_response")
            }
            let hex = Array(value.utf8)
            func digit(_ value: UInt8) -> UInt8 { value < 97 ? value - 48 : value - 87 }
            return stride(from: 0, to: hex.count, by: 2).map { (digit(hex[$0]) << 4) | digit(hex[$0 + 1]) }
        }

        static func proof(_ raw: String, salt value: String) throws -> String {
            let password = try normalized(raw)
            let salt = try saltBytes(value)
            #if canImport(CommonCrypto)
            var output = [UInt8](repeating: 0, count: 32)
            let result = password.withCString { chars in
                salt.withUnsafeBufferPointer { salt in
                    output.withUnsafeMutableBufferPointer { output in
                        CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), chars, password.utf8.count,
                          salt.baseAddress, salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                          UInt32(iterations), output.baseAddress, output.count)
                    }
                }
            }
            guard result == kCCSuccess else { throw Problem(status: 0, code: "password_derivation_failed") }
            return output.map { String(format: "%02x", $0) }.joined()
            #else
            throw Problem(status: 0, code: "password_derivation_failed")
            #endif
        }

        // Keep the KDF off the main actor; neither plaintext nor its proof is saved.
        static func derive(_ raw: String, salt: String) async throws -> String {
            try await Task.detached(priority: .userInitiated) { try proof(raw, salt: salt) }.value
        }
    }

    struct PasswordStatus: Decodable, Sendable { let configured: Bool }
    private struct PasswordSalt: Decodable { let salt: String }

    static func fetchPasswordSalt(number: String) async throws -> String {
        let number = try accountNumber(number)
        let result = try await transport(dedicated, "/v5/password/salt?accountNumber=\(number)", body: nil, token: nil)
        let salt = try JSONDecoder().decode(PasswordSalt.self, from: result).salt
        _ = try Password.saltBytes(salt)
        return salt
    }

    static func passwordStatus(token: String) async throws -> Bool {
        try JSONDecoder().decode(PasswordStatus.self,
            from: await transport(dedicated, "/v5/password/status", body: nil, token: token)).configured
    }

    static func registerWithPassword(displayName name: String, number: String, recoveryKey: String, salt: String, proof: String) async throws -> SharedReply {
        _ = try Password.saltBytes(salt)
        let body = try JSONEncoder().encode([
            "displayName": displayName(name), "accountNumber": accountNumber(number), "key": key(recoveryKey),
            "salt": salt, "proof": key(proof)
        ])
        return try JSONDecoder().decode(SharedReply.self,
            from: await transport(dedicated, "/v5/register", body: body, token: nil))
    }

    static func passwordLogin(number: String, password: String, salt: String) async throws -> SharedReply {
        let number = try accountNumber(number)
        let proof = try await Password.derive(password, salt: salt)
        let body = try JSONEncoder().encode(["accountNumber": number, "proof": proof])
        do {
            return try JSONDecoder().decode(SharedReply.self,
                from: await transport(dedicated, "/v5/login", body: body, token: nil))
        } catch let problem as Problem where problem.code == "invalid_credentials" {
            throw Problem(status: problem.status, code: "password_auth_failed")
        }
    }

    static func updatePassword(number: String, salt: String, proof: String, currentProof: String?, recoveryKey: String?, token: String) async throws {
        _ = try Password.saltBytes(salt)
        let fields: [String: Any] = [
            "accountNumber": try accountNumber(number), "salt": salt, "proof": try key(proof),
            "currentProof": try currentProof.map(key).map { $0 as Any } ?? NSNull(),
            "recoveryKey": try recoveryKey.map(key).map { $0 as Any } ?? NSNull()
        ]
        let result = try await transport(dedicated, "/v5/password", body: JSONSerialization.data(withJSONObject: fields), token: token, method: "PUT")
        guard try JSONDecoder().decode(PasswordStatus.self, from: result).configured else { throw Problem(status: 200, code: "unexpected_response") }
    }

    static func deleteWithPassword(number: String, password: String) async throws {
        let number = try accountNumber(number)
        let salt = try await fetchPasswordSalt(number: number)
        let proof = try await Password.derive(password, salt: salt)
        let body = try JSONSerialization.data(withJSONObject: ["accountNumber": number, "proof": proof, "confirm": true])
        do {
            let result = try await transport(dedicated, "/v5/delete-account", body: body, token: nil)
            guard try JSONDecoder().decode(SharedReply.self, from: result).deleted == true else {
                throw Problem(status: 200, code: "unexpected_response")
            }
        } catch let problem as Problem where problem.code == "invalid_credentials" {
            throw Problem(status: problem.status, code: "password_auth_failed")
        }
    }
}
