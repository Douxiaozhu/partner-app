import Foundation

func runFrameworkDomainChecks() throws {
    func require(_ value: @autoclosure () -> Bool, _ message: String) throws {
        guard value() else { throw DiaryError.invalid("Framework domain check failed: " + message) }
    }
    let a = DateEntry(title: "a")
    let b = DateEntry(title: "b")
    var renamed = a
    renamed.title = "updated"
    let c = DateEntry(title: "new")
    let unchanged = RecordChanges(previous: [a, b], next: [a, b])
    let reorder = RecordChanges(previous: [a, b], next: [b, a])
    let update = RecordChanges(previous: [a, b], next: [renamed, b])
    let mixed = RecordChanges(previous: [a, b], next: [renamed, c])
    try require(unchanged.changed.isEmpty && unchanged.removed.isEmpty, "unchanged rows are not encoded")
    try require(reorder.changed.isEmpty && reorder.removed.isEmpty, "reorder alone never mutates stored rows")
    try require(update.changed == [renamed] && update.removed.isEmpty, "single row update is isolated")
    try require(mixed.changed == [renamed, c] && mixed.removed == [b.id], "insert/update/remove delta")

    var protected = Snapshot()
    protected.profile.locked = true
    protected.profile.first = "private text"
    protected.profile.firstPhoto = UUID()
    protected.dates = [a]
    protected.resetPreservingDeviceLock()
    try require(protected.profile.locked && protected.profile.first.isEmpty, "clear keeps lock without personal settings")
    try require(protected.dates.isEmpty && protected.photoIDs.isEmpty, "clear removes records and photo links")
    var unprotected = Snapshot()
    unprotected.resetPreservingDeviceLock()
    try require(!unprotected.profile.locked, "clear does not turn on lock")
    print("7 incremental persistence and reset domain checks passed")
}
