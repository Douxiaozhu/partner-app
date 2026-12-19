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

    let restaurant = Place(name: "Café Moon", city: "苏州", category: "餐厅", streetAddress: "湖滨路 18 号")
    let park = Place(name: "North Park", city: "苏州", category: "公园")
    let saved = Wishlist(place: restaurant.id, note: "靠窗座位", priority: "高", photos: [UUID()])
    let checked = Wishlist(place: park.id, done: true)
    let dinner = DateEntry(title: "Dinner", place: restaurant.id)
    var checklist = Snapshot()
    checklist.places = [restaurant, park]
    checklist.wishes = [saved, checked]
    try require(checklist.visitChecklist(search: "", category: "").pending == [saved] &&
                checklist.visitChecklist(search: "", category: "").visited == [checked], "checklist separates pending and visited")
    try require(checklist.visitChecklist(search: " CAFE   苏州 湖滨路 靠窗 ", category: "餐厅").pending == [saved],
                "checklist searches names, city, address and notes across accents and case")
    try require(checklist.visitChecklist(search: "park", category: "餐厅").visited.isEmpty,
                "category and search must both match on visited items")
    try require(checklist.setWishVisited(saved.id, visited: true) && checklist.dates.isEmpty && checklist.wishes[0].dateLink == nil,
                "marking visited on its own never creates a date")
    try require(checklist.wishes[0].photos == saved.photos && checklist.wishes[0].note == saved.note && checklist.wishes[0].priority == saved.priority,
                "check-in preserves saved metadata")
    try require(checklist.setWishVisited(saved.id, visited: false) && !checklist.setWishVisited(saved.id, visited: false),
                "reopening a saved place is safe to retry")
    checklist.dates = [dinner]
    try require(checklist.setWishVisited(saved.id, visited: true) && checklist.wishes[0].dateLink == dinner.id,
                "check-in links a single actual existing visit")
    try require(checklist.setWishVisited(saved.id, visited: false) && checklist.wishes[0] == saved && checklist.dates == [dinner],
                "reopening only clears the wish link and never deletes a date")
    let now = Date(timeIntervalSince1970: 0)
    let draft = Plan.draft(at: restaurant, now: now)
    try require(draft.title == restaurant.name && draft.place == restaurant.id && draft.when > now && checklist.plans.isEmpty,
                "a plan draft prefills a saved place but does not save itself")
    try checklist.validate()
    let decoded = try JSONDecoder().decode(Snapshot.self, from: JSONEncoder().encode(checklist))
    try require(decoded.wishes == [saved, checked], "checklist uses the existing snapshot representation")
    print("10 places checklist domain checks passed")
}
