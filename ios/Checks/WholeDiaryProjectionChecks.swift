import Foundation
@main struct WholeDiaryProjectionChecks {
    static func main() throws {
        let time = Date(timeIntervalSince1970: 1_798_000_000)
        var local = Snapshot()
        local.profile.theme = "海盐蓝"
        local.profile.locked = true
        local.profile.first = "甲"
        local.profile.start = time
        local.profile.startLocalDate = "2026-12-24"
        local.special = [SpecialDay(title: "生日", date: time, localDate: "2026-12-24")]
        let place = try local.resolve(name: "测试地点", city: "苏州")
        let photo = UUID()
        local.dates = [DateEntry(title: "测试约会", when: time, place: place, photos: [photo], photoAdded: [photo:time])]
        let capsulePhoto = UUID()
        local.journals = [Journal(title: "未解锁", when: time, body: "不得进入同步", photos: [capsulePhoto], unlock: time.addingTimeInterval(1e7))]
        let giftPhoto = UUID()
        let gift = Expense(kind: .gift, title: "私密礼物", amount: 99, currency: "CNY",
                           date: time, category: "礼物", note: "礼物备注", photos: [giftPhoto])
        let meal = Expense(kind: .date, title: "约会餐饮", amount: 25, currency: "CNY",
                           date: time, dateID: local.dates[0].id, category: "餐饮")
        local.expenses = [gift, meal]
        let encoded = try WholeDiaryProjection.records(local)
        precondition(encoded.photoIDs == Set([photo]))
        precondition(encoded.packets.count == 5)
        precondition(!encoded.photoIDs.contains(giftPhoto))
        precondition(!encoded.packets.contains { $0.stableID == gift.id.uuidString.lowercased() })
        let plain = encoded.packets.map { String(decoding: $0.plaintext, as: UTF8.self) }.joined()
        precondition(!plain.contains("theme") && !plain.contains("locked") && !plain.contains("不得进入同步"))
        precondition(!plain.contains("礼物备注") && plain.contains("约会餐饮"))
        let legacyGift = try WholeDiaryProjection.packet("expensesV2", stableID: gift.id.uuidString.lowercased(), value: [
            "id": gift.id.uuidString.lowercased(), "kind": "送礼", "photos": [giftPhoto.uuidString]
        ])
        let projected = try WholeDiaryProjection.snapshot(encoded.packets + [legacyGift], keeping: local)
        precondition(projected.expenses.count == 1 && projected.expenses[0].kind == .date)
        precondition(local.expenses.count == 2)
        precondition(projected.profile.locked && projected.profile.theme == local.profile.theme && projected.profile.start == time)
        precondition(projected.dates == local.dates && projected.journals == local.journals)
        let reencoded=try WholeDiaryProjection.records(projected).packets
        for collection in ["profile","special"] {
            precondition(encoded.packets.first { $0.collection == collection } == reencoded.first { $0.collection == collection })
        }
        let blank=try WholeDiaryProjection.packet("profile",stableID:"main",value:["first":"","second":""])
        let canonicalBlank=try WholeDiaryProjection.incoming(blank.plaintext,deleted:false).0
        let blankCheck=try WholeDiaryProjection.isBlankProfile(canonicalBlank)
        precondition(blankCheck)
        let empty=try WholeDiaryProjection.snapshot([blank],keeping:local)
        let emptyProjection=try WholeDiaryProjection.records(empty)
        precondition(emptyProjection.packets.isEmpty)
        let one=UUID(uuidString:"11111111-1111-4111-8111-111111111111")!
        let two=UUID(uuidString:"22222222-2222-4222-8222-222222222222")!
        let different=UUID(uuidString:"33333333-3333-4333-8333-333333333333")!
        var left=Snapshot()
        left.places=[Place(id:one,name:"Café",city:"杭州"),Place(id:different,name:"Café",city:"杭州",streetAddress:"另一家")]
        var right=Snapshot()
        right.places=[Place(id:two,name:"Ｃafe",city:"杭州")]
        right.dates=[DateEntry(title:"约会",when:time,place:two)]
        right.plans=[Plan(title:"计划",when:time,place:two)]
        right.wishes=[Wishlist(place:two)]
        let leftPackets=try WholeDiaryProjection.records(left).packets
        let rightPackets=try WholeDiaryProjection.records(right).packets
        let deduped=try WholeDiaryProjection.snapshot(rightPackets + leftPackets,keeping:Snapshot())
        precondition(Set(deduped.places.map(\.id)) == [one,different])
        precondition(deduped.dates.first?.place==one && deduped.plans.first?.place==one && deduped.wishes.first?.place==one)
        left.places=[Place(id:one,name:"第一名称",applePlaceID:"same")]
        right.places=[Place(id:two,name:"第二名称",applePlaceID:"same")]
        let mapA=try WholeDiaryProjection.records(left).packets
        let mapB=try WholeDiaryProjection.records(right).packets
        let byAppleID=try WholeDiaryProjection.snapshot(mapA+mapB,keeping:Snapshot())
        precondition(byAppleID.places.map(\.id)==[one] && byAppleID.dates.first?.place==one)
        precondition(["media","places","dates","plans"].map { WholeDiaryProjection.order($0,deleting:false) } == [0,1,2,3])
        precondition(["expensesV2","dates","places"].map { WholeDiaryProjection.order($0,deleting:true) } == [4,5,6])

        var parts: [WholeDiaryProjection.Packet] = []
        let bytes = Data(repeating: 14, count: WholeDiaryProjection.chunkSize + 1)
        try WholeDiaryProjection.scanPhoto(bytes, id: photo) { parts.append($0) }
        precondition(parts.count == 2 && parts[1].stableID == photo.uuidString.lowercased() + ":1")
        let decoded = try parts.map { try WholeDiaryProjection.incoming($0.plaintext, deleted:false).1! }
        let assembled = try WholeDiaryProjection.assemble(decoded.reversed(), for:photo)
        precondition(assembled == bytes)
        do {
            _ = try WholeDiaryProjection.snapshot(encoded.packets.filter { $0.collection != "places" }, keeping: local)
            preconditionFailure("Dangling relation accepted")
        } catch is DiaryError {}
        print("PASS: cross-client civil dates, blank profile, deterministic aliases and push ordering")
        print("PASS: Swift projections, local-only settings/capsules, photo chunks, missing references")
    }
}
