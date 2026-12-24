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
                let service = Service(rawValue: request.url!.path)!
                count += 1
                precondition(results[service] == .checking && limit == 8192)
                let origin = request.url?.host
                if count == 1 {
                    let preferred = Wire.backupOrigin ?? Wire.dedicated
                    precondition(request.url?.absoluteString == preferred + service.rawValue)
                    precondition(Wire.usingBackup == (Wire.backupOrigin != nil))
                }
                precondition(origin == URL(string: Wire.dedicated)?.host ||
                             (origin != nil && origin == Wire.backupOrigin.flatMap { URL(string: $0)?.host }))
                precondition(request.httpBody == nil && request.httpMethod == "GET" && !request.httpShouldHandleCookies)
                precondition(request.value(forHTTPHeaderField: "Authorization") == nil && request.timeoutInterval == 12)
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
        let offline = await run(expected: Wire.backupOrigin == nil ? 1 : 2) { _ in
            throw URLError(.timedOut, userInfo: [NSLocalizedDescriptionKey: "private"])
        }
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

    // Use an injected loader with reserved test names. Never make a real network request.
    static func checkServiceRoutes() async throws {
        typealias Routes = SyncPilotWire.ServiceRoutes
        let primary = SyncPilotWire.dedicated, alternate = "https://alternate.example"
        func request(_ path: String, method: String = "GET") -> URLRequest {
            var req = URLRequest(url: URL(string: primary + path)!)
            req.httpMethod = method
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            if method != "GET" {
                req.httpBody = Data("{}".utf8)
                req.setValue("Bearer fixture", forHTTPHeaderField: "Authorization")
            }
            return req
        }
        func reply(_ req: URLRequest, status: Int = 200, url: URL? = nil) -> (Data, URLResponse) {
            (Data("{}".utf8), HTTPURLResponse(url: url ?? req.url!, statusCode: status, httpVersion: nil,
                                            headerFields: ["Content-Type":"application/json"])!)
        }
        let path = "/v5/password/salt?accountNumber=123456"
        let get = request(path), post = request("/v5/login", method: "POST")
        let routes = Routes(backup: alternate)
        var now = ContinuousClock.now, calls = 0
        _ = try await routes.response(for: get, limit: 8192, now: { now }) { req, limit in
            calls += 1
            precondition(limit == 8192 && req.url?.absoluteString == (calls == 1 ? primary : alternate) + path)
            if calls == 1 { throw URLError(.cannotFindHost) }
            return reply(req)
        }
        precondition(calls == 2)
        _ = try await routes.response(for: post, limit: 8192, now: { now }) { req, _ in
            calls += 1
            precondition(req.url?.absoluteString == alternate + "/v5/login")
            precondition(req.value(forHTTPHeaderField: "Authorization") == "Bearer fixture")
            precondition(req.httpBody == post.httpBody && req.httpMethod == "POST")
            return reply(req)
        }
        precondition(calls == 3)
        now = now.advanced(by: .seconds(121))
        _ = try await routes.response(for: get, limit: 8192, now: { now }) { req, _ in
            precondition(req.url == get.url); return reply(req)
        }

        func exhaust(_ req: URLRequest, _ code: URLError.Code, attempts: Int,
                     backup: String? = alternate, duration: Duration = .zero) async {
            var count = 0
            do {
                let subject = Routes(backup: backup)
                _ = try await subject.response(for: req, limit: 64, now: { now }) { next, _ in
                    count += 1
                    precondition(next.url?.host == (count == 1 ? get.url?.host : URL(string: alternate)?.host))
                    precondition(next.httpBody == req.httpBody && next.httpMethod == req.httpMethod)
                    now = now.advanced(by: duration)
                    throw URLError(code)
                }
                preconditionFailure()
            } catch { precondition((error as? URLError)?.code == code && count == attempts) }
        }
        for invalid in [nil, primary, "http://alternate.example", "https://user@alternate.example", "https://192.0.2.1",
                        alternate + "/path", alternate + "?x=1", alternate + ":443", alternate + "#t"] {
            await exhaust(get, .cannotFindHost, attempts: 1, backup: invalid)
        }
        for code: URLError.Code in [.networkConnectionLost, .timedOut, .cannotConnectToHost, .cannotFindHost, .dnsLookupFailed] {
            await exhaust(get, code, attempts: 2)
        }
        await exhaust(get, .networkConnectionLost, attempts: 1, duration: .seconds(4))
        for code: URLError.Code in [.serverCertificateUntrusted, .secureConnectionFailed, .cancelled,
                                    .notConnectedToInternet, .badServerResponse] {
            await exhaust(get, code, attempts: 1)
        }
        for write in [post, request("/v3/join", method: "POST"), request("/v4/journal/push", method: "POST"),
                      request("/v5/password", method: "PUT")] {
            await exhaust(write, .dnsLookupFailed, attempts: 2)
            for code: URLError.Code in [.timedOut, .networkConnectionLost, .cannotConnectToHost, .secureConnectionFailed] {
                await exhaust(write, code, attempts: 1)
            }
        }
        let apiOnly = Routes(backup: alternate, preferBackup: true)
        precondition(apiOnly.usingBackup && !Routes(backup: nil, preferBackup: true).usingBackup)
        // A first-party API can prefer the verified second origin even if contact remains separate.
        // A failed anonymous health check may select the primary, but no write may be replayed.
        let pairing = #"{"ok":true,"version":3,"mode":"partner-shared","ready":true,"storeFeatures":true}"#
        let account = #"{"ready":true,"iterations":600000}"#
        for first in ["/v5/register", "/v3/login", "/v3/register", "/v4/register"] {
            let cold = Routes(backup: alternate, preferBackup: true)
            let write = request(first, method: "POST")
            let service = first.hasPrefix("/v5/") ? "/v5/password/health" : "/v3/health"
            var sequence: [String] = []
            for _ in 0..<2 {
                _ = try await cold.response(for: write, limit: 1200, now: { now }) { next, limit in
                    sequence.append(next.url!.absoluteString)
                    if next.httpMethod == "GET" {
                        precondition(limit == 8192 && next.httpBody == nil && !next.httpShouldHandleCookies)
                        precondition(next.value(forHTTPHeaderField: "Authorization") == nil)
                        if sequence.count == 1 { throw URLError(.networkConnectionLost) }
                        return (Data((first.hasPrefix("/v5/") ? account : pairing).utf8), reply(next).1)
                    }
                    precondition(limit == 1200 && next.httpBody == write.httpBody && next.httpMethod == "POST")
                    return reply(next)
                }
            }
            precondition(sequence == [alternate + service, primary + service, primary + first, primary + first])
            precondition(!cold.usingBackup)
            now = now.advanced(by: .seconds(121))
            _ = try await cold.response(for: get, limit: 1200, now: { now }) { next, _ in
                precondition(next.url?.absoluteString == alternate + path)
                return reply(next)
            }
            precondition(cold.usingBackup)
        }
        let register = request("/v5/register", method: "POST")
        for (status,body,code) in [(429,"{}","slow_down"),(200,"{}","unexpected_response"),
                                  (200,#"{"ready":false,"iterations":600000}"#,"setup_required")] {
            calls = 0
            do {
                _ = try await apiOnly.response(for: register, limit: 1200) { next, _ in
                    calls += 1
                    precondition(next.url?.absoluteString == alternate + "/v5/password/health" && next.httpMethod == "GET")
                    return (Data(body.utf8), reply(next, status: status).1)
                }
                preconditionFailure()
            } catch let problem as SyncPilotWire.Problem { precondition(problem.code == code && calls == 1) }
        }
        let coldCancelled = await Task {
            do {
                _ = try await apiOnly.response(for: register, limit: 1200) { req, _ in
                    precondition(req.httpMethod == "GET")
                    withUnsafeCurrentTask { $0?.cancel() }
                    return (Data(account.utf8),reply(req).1)
                }
            } catch is CancellationError { return true }
            catch { return false }
            return false
        }.value
        precondition(coldCancelled)
        calls = 0
        do {
            _ = try await apiOnly.response(for: register, limit: 1200) { req, _ in
                calls += 1
                if calls == 1 {
                    precondition(req.httpMethod == "GET")
                    return (Data(account.utf8), reply(req).1)
                }
                precondition(req.httpMethod == "POST" && req.url?.absoluteString == alternate + "/v5/register")
                throw URLError(.timedOut)
            }
            preconditionFailure()
        } catch let error as URLError { precondition(error.code == .timedOut && calls == 2) }
        print("PASS: contact isolation, alternative-first routing, anonymous first-write checks, backoff and cancellation")
        // A preferred route that becomes unreachable gets exactly one attempt on the original origin.
        for (failing, succeeding) in [(primary,alternate), (alternate,primary)] {
            calls = 0
            _ = try await routes.response(for: get, limit: 64) { req, _ in
                calls += 1
                if calls == 1 {
                    precondition(req.url?.absoluteString == failing + path)
                    throw URLError(.cannotConnectToHost)
                }
                precondition(req.url?.absoluteString == succeeding + path)
                return reply(req)
            }
            precondition(calls == 2)
            _ = try await routes.response(for: post, limit: 64) { req, _ in
                precondition(req.url?.absoluteString == succeeding + "/v5/login")
                return reply(req)
            }
        }
        for status in [200, 302, 401, 429, 503] {
            calls = 0
            do {
                let (_, response) = try await routes.response(for: get, limit: 64) { req, _ in
                    calls += 1
                    return reply(req, status: status, url: status == 200 ? URL(string: alternate + path) : nil)
                }
                precondition(status >= 400 && response.statusCode == status)
            } catch let p as SyncPilotWire.Problem {
                precondition((status == 200 || status == 302) && p.code == "unexpected_response")
            }
            precondition(calls == 1)
        }
        for foreign in [primary + "/api/login", "https://music.apple.com/v3/me", alternate + "/v4/profile",
                        primary + "/v3/../v6/contact/status", primary + "/v5/%2E%2E/v6/contact/status",
                        primary + "/v6/contact/chat/send", primary + "/v6/contact/media/fixture",
                        primary + ".example/v3/login", primary + "/v30/me", primary + ":443/v4/profile"] {
            do {
                _ = try await routes.response(for: URLRequest(url: URL(string: foreign)!), limit: 64) { _, _ in
                    preconditionFailure("Unexpected route")
                }
                preconditionFailure()
            } catch let p as SyncPilotWire.Problem { precondition(p.code == "endpoint") }
        }
        let cancelled = await Task {
            var attempts = 0
            do {
                _ = try await routes.response(for: get, limit: 64) { _, _ in
                    attempts += 1
                    withUnsafeCurrentTask { $0?.cancel() }
                    throw URLError(.cannotFindHost)
                }
            } catch is CancellationError { return attempts == 1 }
            catch { return false }
            return false
        }.value
        precondition(cancelled)
        print("PASS: fixed service routes, DNS recovery, short preference, read-only retry, cancellation and no ambiguous write replay")
    }

    static func checkContactRoutes() async throws {
        typealias W = SyncPilotWire
        let relay=W.contactPreferredOrigin != nil
        let primary=relay ? W.contactAlternate : W.dedicated
        let fallback=relay ? W.dedicated : W.contactAlternate, health = "/v6/contact/health"
        let valid = #"{"ok":true,"version":1,"readReceipts":true}"#
        let status = "/v6/contact/status", chat = "/v6/contact/chat/send", media = "/v6/contact/media/fixture"
        func request(_ path: String, write: Bool) -> URLRequest {
            var req = URLRequest(url: URL(string: W.dedicated + path)!)
            req.httpMethod = write ? "POST" : "GET"
            req.httpBody = write ? Data("fixture".utf8) : nil
            req.setValue("Bearer fixture", forHTTPHeaderField: "Authorization")
            req.setValue("pair", forHTTPHeaderField: "X-Partner-Space")
            req.setValue(write ? "application/json" : "application/octet-stream", forHTTPHeaderField: "Accept")
            return req
        }
        func reply(_ req: URLRequest, _ code: Int = 200, _ text: String = "{}") -> (Data, URLResponse) {
            let mime = req.value(forHTTPHeaderField: "Accept")!
            return (Data(text.utf8), HTTPURLResponse(url: req.url!, statusCode: code, httpVersion: nil,
                                                   headerFields: ["Content-Type":mime])!)
        }
        let worker = W.routes(for: request(status, write: true))
        let api = W.routes(for: request("/v3/me", write: false))
        let before = W.usingBackup
        precondition(worker !== api)
        for untrusted in [nil, W.backupOrigin, "http://fixture.example", "https://evil.example/path"] {
            let single = W.ServiceRoutes(backup: untrusted, preferBackup: true, contactOnly: true)
            var calls = 0
            _ = try await single.response(for: request(chat, write: true), limit: 64) { req, _ in
                calls += 1
                precondition(req.url?.absoluteString == W.dedicated + chat)
                return reply(req)
            }
            precondition(calls == 1 && !single.usingBackup)
        }
        precondition(W.contactAlternate != W.backupOrigin && worker.usingBackup == relay)
        if !relay {precondition(fallback=="https://sync2.shidoudou.ccwu.cc")}
        var now = ContinuousClock.now, seen: [String] = []
        for path in [status, chat, media] {
            let write = request(path, write: true)
            precondition(W.routes(for: write) === worker)
            _ = try await worker.response(for: write, limit: 64, now: { now }) { req, limit in
                seen.append(req.url!.absoluteString)
                if req.url?.path == health {
                    precondition(req.httpMethod == "GET" && limit == 8192 && req.httpBody == nil)
                    precondition(req.value(forHTTPHeaderField: "Authorization") == nil && !req.httpShouldHandleCookies)
                    precondition(req.value(forHTTPHeaderField: "X-Partner-Space") == nil)
                    if seen.count == 1 { throw URLError(.networkConnectionLost) }
                    return reply(req, 200, valid)
                }
                precondition(req.httpMethod == "POST" && req.httpBody == write.httpBody && limit == 64)
                precondition(req.value(forHTTPHeaderField: "X-Partner-Space") == "pair")
                return reply(req)
            }
            precondition(worker.usingBackup != relay && W.usingBackup == before)
        }
        precondition(seen == [primary + health, fallback + health, fallback + status, fallback + chat, fallback + media])
        for code: URLError.Code in [.networkConnectionLost, .timedOut, .cannotConnectToHost, .secureConnectionFailed] {
            var calls = 0
            do {
                _ = try await worker.response(for: request(chat, write: true), limit: 64, now: { now }) { req, _ in
                    if req.url?.path==health {
                        if req.url?.absoluteString==primary+health {throw URLError(.cannotFindHost)}
                        return reply(req,200,valid)
                    }
                    calls += 1
                    precondition(req.url?.absoluteString == fallback + chat)
                    throw URLError(code)
                }
                preconditionFailure()
            } catch { precondition((error as? URLError)?.code == code && calls == 1) }
            precondition(worker.usingBackup == (code == .secureConnectionFailed ? !relay:relay))
        }
        now = now.advanced(by: .seconds(121))
        seen.removeAll()
        _ = try await worker.response(for: request(media, write: false), limit: 64, now: { now }) { req, _ in
            seen.append(req.url!.absoluteString)
            if seen.count == 1 { throw URLError(.timedOut) }
            return reply(req)
        }
        precondition(seen == [primary + media, fallback + media])
        for (code, body) in [(429,valid), (200,"{}"), (200,#"{"ok":false,"version":1,"readReceipts":true}"#)] {
            let fresh = W.ServiceRoutes(backup:W.contactAlternate,preferBackup:relay,contactOnly:true)
            var calls = 0
            do {
                _ = try await fresh.response(for: request(status, write: true), limit: 64) { req, _ in
                    calls += 1
                    precondition(req.url?.absoluteString == primary + health)
                    return reply(req, code, body)
                }
                preconditionFailure()
            } catch let error as W.Problem {
                precondition(calls == 1 && (code != 429 || error.code == "slow_down"))
            }
        }
        precondition(W.usingBackup == before)
        let probe = await W.checkContactService { req, limit in
            precondition(req.url?.absoluteString == fallback + health && limit == 8192)
            precondition(req.httpMethod == "GET" && req.httpBody == nil && !req.httpShouldHandleCookies)
            precondition(req.value(forHTTPHeaderField: "Authorization") == nil)
            return reply(req, 200, valid)
        }
        let limited = await W.checkContactService { req, _ in reply(req, 429) }
        let bad = await W.checkContactService { req, _ in reply(req, 200, #"{"ok":true,"version":4}"#) }
        precondition(probe == .ready && limited == .limited && bad != .ready)
        print("PASS: separate contact Worker routes, anonymous health preflight, chat replay protection, media fallback and expiry")
    }

    static func checkVault() async throws {
        typealias W=SyncPilotWire
        let number="123456",token=String(repeating:"a",count:64),digest=String(repeating:"b",count:64)
        let packet=Data(repeating:13,count:40)
        let tag="\"fixture-one_23.4\""
        guard let relay=W.contactPreferredOrigin else {
            do {
                _=try await W.vault(account:number,token:token,digest:digest,packet:packet) {_,_ in
                    preconditionFailure("disabled vault must not route to the legacy Worker")
                }
                preconditionFailure()
            } catch is W.Problem {}
            print("PASS: vault remains offline when no private endpoint is compiled")
            return
        }
        for prior in [nil,tag] as [String?] {
            let value=try await W.vault(account:number,token:token,digest:digest,packet:packet,etag:prior) {request,limit in
                precondition(request.url?.absoluteString==relay+"/v1/private/ios")
                precondition(request.timeoutInterval==120 && request.httpBody==packet && request.httpMethod=="PUT")
                precondition(request.value(forHTTPHeaderField:"X-Partner-Account")==number)
                precondition(request.value(forHTTPHeaderField:"X-Partner-Vault")==digest)
                precondition(request.value(forHTTPHeaderField:"X-Partner-Bytes")=="40")
                precondition(request.value(forHTTPHeaderField:"Content-Length")=="40")
                precondition(request.value(forHTTPHeaderField:"If-Match")==prior)
                precondition(request.value(forHTTPHeaderField:"If-None-Match")==((prior==nil) ? "*" : nil))
                precondition(request.value(forHTTPHeaderField:"Cache-Control")=="no-store")
                precondition(request.value(forHTTPHeaderField:"Authorization")=="Bearer "+token)
                precondition(!request.httpShouldHandleCookies && limit==16_384)
                return (Data(),HTTPURLResponse(url:request.url!,statusCode:prior==nil ? 201:200,httpVersion:nil,
                                              headerFields:["ETag":tag])!)
            }
            precondition(value.etag==tag)
        }
        let result=try await W.vault(account:number,token:token,digest:digest) {request,limit in
            precondition(request.httpMethod=="GET" && request.httpBody==nil && limit==64*1024*1024)
            precondition(request.value(forHTTPHeaderField:"If-None-Match")==nil)
            return (packet,HTTPURLResponse(url:request.url!,statusCode:200,httpVersion:nil,
                       headerFields:["ETag":tag,"Content-Type":"application/octet-stream"])!)
        }
        precondition(result.packet==packet && result.etag==tag)
        for status in [200,302,404,412,413,429] {
            do {
                _=try await W.vault(account:number,token:token,digest:digest) {request,_ in
                    precondition(request.url?.absoluteString==relay+"/v1/private/ios")
                    return (packet,HTTPURLResponse(url:request.url!,statusCode:status,httpVersion:nil,
                             headerFields:["ETag":"invalid","Content-Type":"application/octet-stream"])!)
                }
                preconditionFailure()
            } catch let error as W.Problem {precondition(error.status==(status==200 ? 0:status))}
        }
        for bad in ["*","\"invalid space\"","\"long"+String(repeating:"0",count:129)+"\"","W/"+tag] {
            do {
                _=try await W.vault(account:number,token:token,digest:digest,packet:packet,etag:bad) {_,_ in preconditionFailure()}
                preconditionFailure()
            } catch is W.Problem {}
        }
        print("PASS: fixed private endpoint, bounded encrypted PUT/GET, no cookies, explicit lengths, ETag checks and no unconditional overwrite")
    }

    static func main() async throws {
        checkJournalRetry()
        await checkServices()
        try await checkServiceRoutes()
        try await checkContactRoutes()
        try await checkVault()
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
