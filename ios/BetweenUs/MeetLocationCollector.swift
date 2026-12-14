import CoreLocation
import Foundation
import UIKit

/// Foreground-only source for a user-authorized, separately authenticated meetup session.
/// Creating it, viewing a partner's pin, and returning to the app never begin collection.
@MainActor
final class MeetLocationCollector: NSObject, @preconcurrency CLLocationManagerDelegate {
    enum EndReason: Equatable {
        case stopped, background, expired, permissionDenied, permissionChanged, unavailable
    }

    var onFix: ((UUID, MeetLocationFix) -> Void)?
    var onEnd: ((UUID, EndReason) -> Void)?

    private struct Session {
        let id: UUID
        let startedAt: Date
        let deadline: ContinuousClock.Instant
        let preferPrecise: Bool
    }

    private var session: Session?
    private var manager: CLLocationManager?
    private var activePrecision: CLAccuracyAuthorization?
    private var timeout: Task<Void, Never>?
    private var lastDeliveredAt: Date?
    private var lastDeliveryTick: ContinuousClock.Instant?
    private let clock = ContinuousClock()

    override init() {
        super.init()
        NotificationCenter.default.addObserver(self, selector: #selector(didEnterBackground),
                                               name: UIApplication.didEnterBackgroundNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(didBecomeActive),
                                               name: UIApplication.didBecomeActiveNotification, object: nil)
    }

    /// Call only from an explicit button/confirmation, not when following the partner's pin.
    /// Provide the local generation before calling, so synchronous permission errors can be handled.
    @discardableResult
    func start(id: UUID, durationSeconds: Int = 1_800, preferPrecise: Bool) -> Bool {
        guard session == nil, UIApplication.shared.applicationState == .active,
              (1...1_800).contains(durationSeconds) else { return false }
        let next = Session(id: id, startedAt: Date(),
                           deadline: clock.now.advanced(by: .seconds(durationSeconds)),
                           preferPrecise: preferPrecise)
        session = next
        let sensor = CLLocationManager()
        sensor.desiredAccuracy = preferPrecise ? kCLLocationAccuracyBest : kCLLocationAccuracyKilometer
        sensor.distanceFilter = kCLDistanceFilterNone
        sensor.delegate = self
        manager = sensor
        timeout = Task { [weak self] in
            do { try await ContinuousClock().sleep(until: next.deadline) } catch { return }
            guard self?.session?.id == next.id else { return }
            self?.finish(.expired)
        }
        switch sensor.authorizationStatus {
        case .notDetermined:
            // The permission prompt can make the app inactive, but not backgrounded.
            sensor.requestWhenInUseAuthorization()
        default:
            refreshAuthorization(sensor)
        }
        return session?.id == id
    }

    /// Also call before allowing the app lock, unlinking, changing account, or leaving the share screen.
    func stop() {
        finish(.stopped)
    }

    @objc private func didEnterBackground() {
        finish(.background)
    }

    @objc private func didBecomeActive() {
        if let manager { refreshAuthorization(manager) }
    }

    private func finish(_ reason: EndReason) {
        let ending=session, callback=onEnd
        onFix=nil;onEnd=nil
        guard let ending else {return}
        session = nil
        timeout?.cancel()
        timeout = nil
        manager?.stopUpdatingLocation()
        manager?.delegate = nil
        manager = nil
        activePrecision = nil
        lastDeliveredAt = nil
        lastDeliveryTick = nil
        callback?(ending.id,reason)
    }

    private func refreshAuthorization(_ sensor: CLLocationManager) {
        guard sensor === manager, let current = session else { return }
        guard clock.now < current.deadline else { finish(.expired); return }
        switch sensor.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            // An old always grant is never used in the background; this app does not request it.
            let precision = sensor.accuracyAuthorization
            if let previous = activePrecision, previous != precision {
                finish(.permissionChanged)
            } else if activePrecision == nil && UIApplication.shared.applicationState == .active {
                activePrecision = precision
                sensor.startUpdatingLocation()
            }
        case .denied, .restricted:
            finish(.permissionDenied)
        case .notDetermined:
            if activePrecision != nil { finish(.permissionChanged) }
        @unknown default:
            finish(.permissionDenied)
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        refreshAuthorization(manager)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard manager === self.manager, session != nil else { return }
        if let code=(error as? CLError)?.code,[CLError.Code.locationUnknown,.network].contains(code) {return}
        finish((error as? CLError)?.code == .denied ? .permissionDenied : .unavailable)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard manager === self.manager, UIApplication.shared.applicationState == .active,
              let current = session, activePrecision != nil else { return }
        refreshAuthorization(manager)
        guard session?.id == current.id else { return }
        let tick = clock.now
        if let lastDeliveryTick, lastDeliveryTick.duration(to: tick) < .seconds(4) { return }
        let now = Date()
        let approximate = !current.preferPrecise || manager.accuracyAuthorization != .fullAccuracy
        for location in locations.sorted(by: { $0.timestamp > $1.timestamp }) {
            if let lastDeliveredAt, location.timestamp <= lastDeliveredAt { continue }
            guard let fix = MeetLocationFix.validate(
                latitude: location.coordinate.latitude, longitude: location.coordinate.longitude,
                horizontalAccuracy: location.horizontalAccuracy, capturedAt: location.timestamp,
                startedAt: current.startedAt, now: now, approximate: approximate
            ) else { continue }
            lastDeliveredAt = fix.capturedAt
            lastDeliveryTick = tick
            onFix?(current.id, fix)
            return
        }
    }
}
