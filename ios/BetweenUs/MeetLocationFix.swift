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

    static func validate(latitude: Double, longitude: Double, horizontalAccuracy: Double,
                         capturedAt: Date, startedAt: Date, now: Date,
                         approximate: Bool) -> Self? {
        let age = now.timeIntervalSince(capturedAt)
        let sinceStart = capturedAt.timeIntervalSince(startedAt)
        guard latitude.isFinite, longitude.isFinite, horizontalAccuracy.isFinite,
              (-90...90).contains(latitude), (-180...180).contains(longitude),
              (0...100_000).contains(horizontalAccuracy),
              sinceStart.isFinite, sinceStart >= 0,
              age.isFinite, (0...20).contains(age),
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
