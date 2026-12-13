import Foundation

/// Private, foreground-only sampling policy. Contains no networking or diary sync.
struct DateFootprintSampler {
    static let intervalMs: Int64 = 300_000
    static let maxFixAgeMs: Int64 = 30_000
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
        due=monotonicMs+Self.intervalMs
        return true
    }
    mutating func stop(){due=nil}
    mutating func offer(_ fix: Point, dateID: UUID, monotonicMs: Int64, wallMs: Int64) -> Bool {
        guard self.dateID==dateID, let next=due, monotonicMs>=next,
              monotonicMs<=Int64.max-Self.intervalMs,
              fix.lat.isFinite, fix.lon.isFinite, fix.accuracy.isFinite,
              (-90...90).contains(fix.lat), (-180...180).contains(fix.lon),
              fix.accuracy>=0 && fix.accuracy<100_000,
              fix.measured>lastMeasured, wallMs>=fix.measured, wallMs-fix.measured<=Self.maxFixAgeMs,
              points.count<Self.maxPoints else {return false}
        points.append(fix)
        lastMeasured=fix.measured
        due=points.count == Self.maxPoints ? nil : monotonicMs+Self.intervalMs
        return true
    }
}
