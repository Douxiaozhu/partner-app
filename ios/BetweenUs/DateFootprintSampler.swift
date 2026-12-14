import Foundation

/// Private, foreground-only sampling policy. Contains no networking or diary sync.
struct DateFootprintSampler {
    static let intervalMs: Int64 = 300_000
    static let maxPoints = 96
    struct Point: Codable, Equatable, Sendable {
        let lat: Double, lon: Double, accuracy: Double
        let measured: Int64
    }
    private(set) var points: [Point] = []
    private(set) var dateID: UUID?
    private var due: Int64?
    var nextMonotonicMs: Int64? { due }
    private var lastMeasured: Int64 = 0

    /// Restore is deliberately absent. Each date starts only from a user action.
    mutating func start(dateID: UUID, monotonicMs: Int64) -> Bool {
        // A stopped sampler can retain a draft review; a different date gets its own sampler.
        guard due == nil, (0...Int64.max-Self.intervalMs).contains(monotonicMs),
              self.dateID == nil || self.dateID == dateID, points.count < Self.maxPoints else {return false}
        self.dateID=dateID
        due=monotonicMs
        return true
    }
    mutating func stop(){due=nil}
    mutating func offer(_ fix: Point,dateID: UUID,monotonicMs: Int64,wallMs: Int64,manual: Bool=false) -> Bool {
        guard self.dateID==dateID,let next=due,(manual || monotonicMs>=next),
              (0...Int64.max-Self.intervalMs).contains(monotonicMs),
              MeetLocationFix.accepts(latitude:fix.lat,longitude:fix.lon,accuracy:fix.accuracy),
              fix.measured>lastMeasured,MeetLocationFix.fresh(measured:fix.measured,now:wallMs),
              points.count<Self.maxPoints else {return false}
        points.append(fix)
        lastMeasured=fix.measured
        due=points.count==Self.maxPoints ? nil : (monotonicMs>=next ? monotonicMs+Self.intervalMs : next)
        return true
    }
}
