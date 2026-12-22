import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

@main
struct SyncPilotChecks {
    static func checkJournalRetry() {
        let now = Date(timeIntervalSince1970: 100)
        var retry = SyncPilotWire.JournalRetry()
        retry.resumed()
        precondition(!retry.changed(to: .wifi))
        let started = retry.revision
        precondition(!retry.changed(to: .wifi))
        precondition(retry.changed(to: .cellular))
        precondition(!retry.failed(attempt: started, rateLimited: false, now: now))
        precondition(retry.deadline < now)
        let cellular = retry.revision
        precondition(retry.failed(attempt: cellular, rateLimited: false, now: now))
        precondition(retry.deadline == now.addingTimeInterval(32))
        precondition(retry.failed(attempt: cellular, rateLimited: false, now: retry.deadline))
        precondition(retry.deadline == now.addingTimeInterval(96))
        precondition(!retry.changed(to: .offline))
        precondition(retry.changed(to: .wifi) && retry.deadline < now)
        let beforeEdit = retry.revision
        retry.wake()
        precondition(!retry.failed(attempt: beforeEdit, rateLimited: false, now: now))
        precondition(retry.failed(attempt: beforeEdit, rateLimited: true, now: now))
        retry.resumed()
        precondition(!retry.changed(to: .offline))
        precondition(retry.changed(to: .wifi))
        precondition(retry.deadline == now.addingTimeInterval(70))
        retry.succeeded()
        precondition(retry.deadline < now)
        print("PASS: journal handoff, reconnect, stale failure, local save and rate limit")
    }
    @MainActor static func checkServices() async {
        typealias Wire = SyncPilotWire
        typealias Service = Wire.SyncService
        typealias State = Wire.ProbeState
        let replies: [Service: String] = [
            .account: #"{"ready":true,"iterations":600000}"#,
            .pairing: #"{"ok":true,"version":3,"mode":"partner-shared","ready":true,"storeFeatures":true}"#,
            .journal: #"{"ok":true,"version":4,"ready":true}"#
        ]
        let routes = ["/v5/password/health", "/v3/health", "/v4/health"]
        precondition(Service.allCases.map(\.rawValue) == routes)
        func run(expected: Int, reply: (Service) throws -> (Int, String, String)) async -> [Service: State] {
            var count = 0
            var results: [Service: State] = [:]
            await Wire.checkServices(load: { request, limit in
                let service = Service.allCases[count]
                count += 1
                precondition(results[service] == .checking && limit == 8192)
                precondition(request.url?.absoluteString == Wire.dedicated + service.rawValue)
                precondition(request.httpBody == nil && request.httpMethod == "GET" && !request.httpShouldHandleCookies)
                precondition(request.value(forHTTPHeaderField: "Authorization") == nil && request.timeoutInterval == 5)
                let (status, mime, body) = try reply(service)
                let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil,
                                               headerFields: ["Content-Type": mime])!
                return (Data(body.utf8), response)
            }, update: { results[$0] = $1 })
            precondition(count == expected)
            return results
        }
        let json = "application/json"
        let valid = await run(expected: 3) { (200, json, replies[$0]!) }
        precondition(valid.count == 3 && valid.values.allSatisfy { $0 == .ready })
        let partial = await run(expected: 3) { service in
            switch service {
            case .account: return (200, json, #"{"ready":"true","iterations":600000}"#)
            case .pairing: return (200, json, replies[service]!.replacingOccurrences(of: "true}", with: "false}"))
            case .journal: return (200, json, replies[.pairing]!)
            }
        }
        let invalid = State.failed(LF("服务器返回了无法识别的响应（HTTP {0}）。", "200"))
        precondition(partial == [.account: invalid, .pairing: .failed(L("服务未就绪")), .journal: invalid])
        let limited = await run(expected: 2) { $0 == .pairing ? (429, "text/html", "private") : (200, json, replies[$0]!) }
        precondition(limited == [.account: .ready, .pairing: .limited, .journal: .skipped])
        let offline = await run(expected: 1) { _ in throw URLError(.timedOut, userInfo: [NSLocalizedDescriptionKey: "private"]) }
        precondition(offline == [.account: .failed(L("连接同步服务器超时。")), .pairing: .skipped, .journal: .skipped])
        let gateway = await run(expected: 3) { _ in (401, "text/html", "private") }
        precondition(gateway.values.allSatisfy { $0 == .failed(LF("服务器返回了无法识别的响应（HTTP {0}）。", "401")) })
        let cancelled = await Task { @MainActor in
            await run(expected: 1) { service in
                withUnsafeCurrentTask { $0?.cancel() }
                return (200, json, replies[service]!)
            }
        }.value
        precondition(cancelled == [.account: .checking])
        print("PASS: anonymous service checks, partial readiness, HTTP redaction, timeout, rate limit and cancellation")
    }

    static func main() async throws {
        checkJournalRetry()
        await checkServices()
        let salt = "00112233445566778899aabbccddeeff"
        guard (try? SyncPilotWire.Password.saltBytes(salt).count) == 16,
              (try? SyncPilotWire.Password.saltBytes("INVALID")) == nil,
              (try? SyncPilotWire.Password.validatedNew("short", confirmation: "short")) == nil,
              (try? SyncPilotWire.Password.validatedNew("061428", confirmation: "061428")) == "061428",
              (try? SyncPilotWire.Password.validatedNew("061428", confirmation: "061429")) == nil,
              (try? SyncPilotWire.Password.validatedNew("1234🌐", confirmation: "1234🌐")) == nil,
              (try? SyncPilotWire.Password.validatedNew("12345🌐", confirmation: "12345🌐")) == "12345🌐",
              (try? SyncPilotWire.Password.normalized("061428")) == "061428",
              (try? SyncPilotWire.Password.validatedNew(String(repeating: "🌐", count: 70),
                  confirmation: String(repeating: "🌐", count: 70))) == nil,
              (try? SyncPilotWire.Password.validatedNew("matching?Not1", confirmation: "matching?Not2")) == nil,
              (try? SyncPilotWire.Password.validatedNew("  a B c D f G ", confirmation: "  a B c D f G ")) == "  a B c D f G " else {
            fatalError("Account password normalization/validation regression")
        }
        #if canImport(CommonCrypto)
        guard (try? SyncPilotWire.Password.proof("Cafe\u{0301}--HumanOnly7", salt: salt)) ==
                "f53ee04341464a588f086db54eb2b943385d0713a3bbf56ef074d9952335937e",
              (try? SyncPilotWire.Password.proof("061428", salt: salt)) ==
                "660dfdc8ba89d8ca1d37aff350ebc2fe612aa1e2a9716c08e517f4f3a5261af7",
              (try? SyncPilotWire.Password.proof("PartnerTest!42", salt: salt)) ==
                "84b309085426b5d0ef77f4fd58168e66761c302d2ff7b957685fccb2eedf90a9" else {
            fatalError("Password KDF fixture mismatch")
        }
        print("Partner password Unicode and ASCII KDF vectors OK")
        #endif

        typealias W = SyncPilotWire
        let owner = try JSONDecoder().decode(W.SharedReply.self, from: Data(#"{"space":"11111111-1111-4111-8111-111111111111","role":"owner","bound":false}"#.utf8))
        let unpaired = try JSONDecoder().decode(W.SharedReply.self, from: Data(#"{"space":null,"role":null,"bound":false}"#.utf8))
        precondition(owner.ownsPendingInvite && !unpaired.ownsPendingInvite)
        let host = "https://sample.couple.workers.dev"
        let modes: [(URLError.Code, String)] = [
            (.dnsLookupFailed,"找不到同步服务器的地址。"), (.timedOut,"连接同步服务器超时。"),
            (.notConnectedToInternet,"当前网络无法连接同步服务器。"),
            (.serverCertificateUntrusted,"无法验证同步服务器的安全连接。")
        ]
        for (code,expected) in modes {
            let error = URLError(code,userInfo:[NSLocalizedDescriptionKey:"synthetic secret"])
            precondition(W.connectionMessage(error) == expected)
        }
        precondition(W.connectionMessage(URLError(.cancelled)) == nil)
        precondition(W.connectionMessage(W.Problem(status:503,code:"setup_required")) != nil)
        precondition(W.connectionMessage(W.Problem(status:403,code:"pair_required")) == nil)
        let clean = try W.endpoint(" " + host + "/\n")
        precondition(clean == host)
        for v in ["http://sample.couple.workers.dev", host+"/x", host+"?x=1", host+"#note",
                  host+":443", host+"@example.com", "https://workers.dev", host+".evil.test", "https://sample..workers.dev"] {
            precondition((try? W.endpoint(v)) == nil)
        }
        let goodDay = try W.day("2028-02-29")
        precondition(goodDay == "2028-02-29")
        for date in ["2026-02-29", "2026-11-31", "2026-1-1", "2026-13-01"] {
            precondition((try? W.day(date)) == nil)
        }
        let longKey = String(repeating: "a", count: 64)
        let key = try W.key(longKey)
        precondition(key == longKey)
        precondition((try? W.key("short")) == nil)
        let draft = try W.Draft(previous: nil, kind: "plan", title: W.titles[0], day: "2026-12-11", delete: false)
        let wire = try JSONEncoder().encode(draft)
        let actual = try JSONSerialization.jsonObject(with: wire) as? [String: Any] ?? [:]
        precondition(Set(actual.keys) == Set(["id", "kind", "title", "day", "base", "deleted"]))
        let cached = try JSONDecoder().decode(W.Draft.self, from: wire)
        precondition(cached.id == draft.id && cached.base == 0)
        let row = W.Record(id: draft.id, kind: "plan", title: W.titles[0], day: "2026-12-11", version: 1, deleted: 0)
        let deletion = try W.Draft(previous: row, kind: row.kind, title: row.title, day: "", delete: true)
        let deleteFields = try JSONSerialization.jsonObject(with: JSONEncoder().encode(deletion)) as? [String: Any] ?? [:]
        precondition(Set(deleteFields.keys) == Set(["id", "base", "deleted"]))
        precondition((try? W.Draft(previous: nil, kind: "plan", title: "真实笔记", day: "2026-12-11", delete: false)) == nil)
        let health = try JSONDecoder().decode(W.Reply.self, from: Data(#"{"ok":true,"mode":"synthetic-only","version":2,"ready":true}"#.utf8))
        try W.checkHealth(health)
        let other = try JSONDecoder().decode(W.Reply.self, from: Data(#"{"ok":true}"#.utf8))
        do { try W.checkHealth(other); fatalError("invalid health response was accepted") }
        catch let e as W.Problem { precondition(e.code == "unexpected_response") }
        let ray = "abcdabcdef567890-HKG"
        let diagnosed = W.diagnostic(403, ray: ray, type: "1010", origin: "edge", mitigated: nil, contentType: "text/html", body: "")
        precondition(diagnosed.contains("Cloudflare 错误 1010") && diagnosed.contains(ray))
        let challenge = W.diagnostic(403, ray: nil, type: nil, origin: nil, mitigated: "challenge", contentType: "text/html", body: "secret")
        precondition(challenge.contains("Cloudflare 验证页") && !challenge.contains("secret"))
        let unknown = W.diagnostic(403, ray: "secret", type: "secret", origin: "secret", mitigated: nil, contentType: "test/secret", body: "secret")
        precondition(unknown.contains("未识别拦截来源") && !unknown.contains("secret"))
        let transit = W.diagnostic(403, ray: ray, type: nil, origin: nil, mitigated: nil, contentType: "text/html", body: "")
        precondition(transit.contains("拦截来源未确认"))
        let legacy = W.diagnostic(403, ray: nil, type: nil, origin: nil, mitigated: nil, contentType: "text/plain", body: "error code: 1010")
        precondition(legacy.contains("错误 1010"))
        let custom = try W.endpoint(W.dedicated + "/")
        precondition(custom == W.dedicated)
        precondition((try? W.endpoint(W.dedicated + ".example.com")) == nil)
        precondition((try? W.endpoint(W.dedicated + "/api/health")) == nil)
        let invitation = "partner3.12345678-abcd-4abc-8abc-123456789012." + String(repeating: "a", count: 64) + "." + String(repeating: "b", count: 64)
        let bare = try W.inviteCode(invitation)
        let legacyShare = try W.inviteCode("在伴侣内粘贴绑定码。\r\n  " + invitation + "  ")
        precondition(bare == invitation)
        precondition(legacyShare == invitation)
        precondition((try? W.inviteCode(String(invitation.dropLast()))) == nil)
        precondition((try? W.inviteCode(invitation + "\n" + invitation)) == nil)
        precondition((try? W.inviteCode(String(repeating: "a", count: 64))) == nil)
        precondition((try? W.inviteCode(invitation + ".")) == nil)

        let number = try W.accountNumber(" 27123456 ")
        precondition(number == "27123456")
        for bad in ["12345", "012345", "1234567890123", "１２３４５６", "1e2345", "12 3456", "123456\n2"] {
            precondition((try? W.accountNumber(bad)) == nil)
        }
        let sameName = try W.displayName(" 晚安 ")
        precondition(sameName == "晚安")
        for bad in ["", "   ", "ab\ncd", "abc\u{0000}", String(repeating: "星", count: 33)] {
            precondition((try? W.displayName(bad)) == nil)
        }
        let one = W.AccountRegistration(displayName: sameName, accountNumber: number, key: longKey)
        let two = W.AccountRegistration(displayName: sameName, accountNumber: "27123457", key: String(repeating: "b", count: 64))
        precondition(one.displayName == two.displayName && one.accountNumber != two.accountNumber)
        let reg = try JSONSerialization.jsonObject(with: JSONEncoder().encode(one)) as? [String: Any] ?? [:]
        precondition(Set(reg.keys) == ["displayName", "accountNumber", "key"])
        let answer = try JSONDecoder().decode(W.SharedReply.self, from: Data(("{\"ok\":true,\"username\":\"partnertest\",\"session\":\"" + longKey + "\"}").utf8))
        precondition(answer.username == "partnertest" && answer.session == longKey)
        let empty = try W.decodedAccountProfile(Data(#"{"displayName":null,"accountNumber":null,"avatar":null}"#.utf8))
        precondition(empty.displayName == nil && empty.accountNumber == nil)
        let populated = try W.decodedAccountProfile(Data(#"{"displayName":"晚安","accountNumber":"27123456","avatar":null}"#.utf8))
        precondition(populated.displayName == sameName && populated.accountNumber == number && populated.avatar == nil)
        let removal = try JSONSerialization.jsonObject(with: JSONEncoder().encode(populated)) as? [String: Any]
        precondition(removal?["avatar"] is NSNull)
        for bad in [#"{}"#, #"{"displayName":"晚安","avatar":null}"#, #"{"displayName":"晚安","accountNumber":27123456,"avatar":null}"#,
                    #"{"displayName":"晚安","accountNumber":"07123456","avatar":null}"#,
                    #"{"displayName":null,"accountNumber":"27123456","avatar":null}"#,
                    #"{"displayName":"晚安","accountNumber":"27123456","avatar":"not_a_jpeg"}"#] {
            precondition((try? W.decodedAccountProfile(Data(bad.utf8))) == nil)
        }
        let representation = Data([255, 216, 255, 219, 1, 2, 3, 4, 5, 6, 255, 217]).base64EncodedString()
        precondition(W.isAccountAvatar(representation) && !W.isAccountAvatar(representation + " "))
        precondition(!W.isAccountAvatar("data:image/jpeg;base64," + representation))
        precondition(!W.isAccountAvatar(String(repeating: "A", count: 100_004)))
        print("PASS: 37 existing Swift sync checks plus account ID, display name, registration, legacy response and avatar protocol checks")

    }
}
