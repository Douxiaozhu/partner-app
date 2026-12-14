import Foundation

/// Pure, short-lived location value. There is deliberately no persistence API.
struct MeetLocationFix: Equatable, Sendable {
    let latitude: Double
    let longitude: Double
    let horizontalAccuracy: Double
    let approximate: Bool
    let capturedAt: Date

    var capturedAtEpochMillis: Int64 {
        Int64(capturedAt.timeIntervalSince1970 * 1_000)
    }

    static let minAgeMs:Int64 = -5_000
    static let maxAgeMs:Int64 = 30_000
    static let maxTimestampMs:Int64 = 4_102_444_800_000

    static func accepts(latitude:Double,longitude:Double,accuracy:Double) -> Bool {
        latRange.contains(latitude) && (-180...180).contains(longitude) && (0..<100_000).contains(accuracy)
    }
    private static let latRange = -90.0...90.0

    static func fresh(measured:Int64,now:Int64) -> Bool {
        guard (1...maxTimestampMs).contains(measured),(1...maxTimestampMs).contains(now) else {return false}
        return (minAgeMs...maxAgeMs).contains(now-measured)
    }

    static func validate(latitude: Double, longitude: Double, horizontalAccuracy: Double,
                         capturedAt: Date, startedAt: Date, now: Date,
                         approximate: Bool) -> Self? {
        let age = now.timeIntervalSince(capturedAt)
        let sinceStart = capturedAt.timeIntervalSince(startedAt)
        guard accepts(latitude:latitude,longitude:longitude,accuracy:horizontalAccuracy),
              sinceStart.isFinite,sinceStart >= 0,
              (Double(minAgeMs) / 1000...Double(maxAgeMs) / 1000).contains(age),
              (0...4_102_444_800).contains(capturedAt.timeIntervalSince1970)
        else { return nil }

        if approximate {
            // Avoid releasing a precise sample during an authorization downgrade.
            // A 0.02-degree cell has a diagonal shorter than the indicated 4 km.
            return Self(latitude: (latitude * 50).rounded() / 50,
                        longitude: (longitude * 50).rounded() / 50,
                        horizontalAccuracy: max(horizontalAccuracy, 4_000),
                        approximate: true, capturedAt: capturedAt)
        }
        return Self(latitude: latitude, longitude: longitude,
                    horizontalAccuracy: horizontalAccuracy,
                    approximate: false, capturedAt: capturedAt)
    }
}
