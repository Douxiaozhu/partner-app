import Foundation

/// Transport-independent location lease. The UI provides the existing authenticated, HTTPS contact request.
struct ContactLocationWire {
    struct Scope: Codable, Equatable, Sendable { let space: String; let actor: String; let peer: String }
    struct Lease: Decodable, Sendable { let space: String; let lease: String; let expires: Int64; let now: Int64 }
    struct Peer: Decodable, Sendable {
        let sender: String
        let lease: String
        let tick: Int
        let cipher: String
        let received: Int64
        let expires: Int64
        let availableUntil: Int64
    }
    struct Current: Decodable, Sendable { let space: String; let now: Int64; let point: Peer? }
    struct Fix: Codable, Sendable {
        let lat: Double; let lon: Double; let accuracy: Double; let measured: Int64; let approximate: Bool
        var valid: Bool {
            MeetLocationFix.accepts(latitude:lat,longitude:lon,accuracy:accuracy)
                && (1...MeetLocationFix.maxTimestampMs).contains(measured)
        }
        func fresh(at timestamp:Int64) -> Bool {
            valid && MeetLocationFix.fresh(measured:measured,now:timestamp)
        }
    }
    enum Issue: Error { case invalidReply }
    /// Monotonic local deadline. Do not use phone wall clock to keep expired data visible.
    static func remaining(_ response: Current, scope: Scope) throws -> Duration? {
        guard response.space == scope.space else { throw Issue.invalidReply }
        guard let point = response.point else { return nil }
        guard point.sender == scope.peer, UUID(uuidString:point.lease) != nil, point.tick > 0,
              point.received <= response.now && point.availableUntil <= point.expires,
              point.received > 0 && response.now > 0 && point.availableUntil > response.now,
              point.availableUntil - response.now <= 45_000 else { throw Issue.invalidReply }
        return .milliseconds(point.availableUntil - response.now)
    }

    typealias Request = (_ path: String, _ json: Data) async throws -> Data
    let scope: Scope
    let request: Request
    func start() async throws -> Lease {
        let value: Lease = try await call("start", [:])
        guard value.space == scope.space, UUID(uuidString:value.lease) != nil, value.now > 0, value.expires > value.now,
              value.expires - value.now <= 1_800_000 else { throw Issue.invalidReply }
        return value
    }
    func update(_ lease: Lease, tick: Int, cipher: String) async throws {
        struct Ack: Decodable { let space: String; let expires: Int64 }
        let value: Ack = try await call("update", ["lease":lease.lease,"tick":tick,"cipher":cipher])
        guard value.space == scope.space, value.expires == lease.expires else { throw Issue.invalidReply }
    }
    func stop(_ lease: Lease) async throws {
        struct Ack: Decodable { let space: String; let stopped: Bool }
        let value: Ack = try await call("stop", ["lease":lease.lease])
        guard value.space == scope.space, value.stopped else { throw Issue.invalidReply }
    }
    func peer() async throws -> Current {
        let value: Current = try await call("peer", [:])
        _ = try Self.remaining(value, scope:scope)
        return value
    }
    private func call<T: Decodable>(_ path: String, _ data: [String:Any]) async throws -> T {
        var payload=data
        payload["space"]=scope.space
        let body=try JSONSerialization.data(withJSONObject:payload)
        let response=try await request("/v6/contact/location/" + path,body)
        return try JSONDecoder().decode(T.self,from:response)
    }
}
