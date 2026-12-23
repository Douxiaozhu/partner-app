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
        #if canImport(CryptoKit)
        do {
            let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            defer {try? FileManager.default.removeItem(at:root)}
            let tracks=root.appendingPathComponent("local"),owner=root.appendingPathComponent("owner")
            for folder in [tracks,owner] {try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)}
            for (index,id) in [photo,capsulePhoto,giftPhoto].enumerated() {
                let bytes=Data([255,216,UInt8(index),255,217])
                try bytes.write(to:BackupTransfer.photoURL(in:root,id:id))
            }
            let record=DateFootprintSampler.Point(lat:35.123456,lon:121.654321,accuracy:12,measured:1_700_000_000_000)
            let data=try JSONEncoder().encode([record])
            try data.write(to:tracks.appendingPathComponent(local.dates[0].id.uuidString.lowercased()+".json"))
            // An observation associated with a shared date exists only in the owner's private folder.
            let sharedDate=UUID()
            try data.write(to:owner.appendingPathComponent(sharedDate.uuidString.lowercased()+".json"))
            let privateData=try PrivateTracks.capture(local:tracks,owner:owner,dates:[local.dates[0].id])
            let credential=try PrivateArchive.Credential(number:"123456",secret:PrivateArchive.Credential.generate())
            let jpeg:(Data)->Bool = { $0.count == 5 && $0.first == 255 && $0.last == 217 }
            let packet=try PrivateArchive.pack(local,media:root,tracks:privateData,credential:credential,previous:nil,checkImage:jpeg)!
            let restored=try PrivateArchive.unpack(packet.bytes,credential:credential,checkImage:jpeg)
            let decoded=try PrivateTracks.decode(restored.tracks,dates:Set(restored.diary.snapshot.dates.map(\.id)))
            precondition(decoded.count==2 && restored.diary.photoCount==3 && restored.diary.snapshot.photoIDs==local.photoIDs)
            precondition(restored.diary.snapshot.journals==local.journals && restored.diary.snapshot.expenses==local.expenses)
            let projected=try WholeDiaryProjection.records(restored.diary.snapshot)
            precondition(projected.photoIDs==[photo] && !plain.contains("35.123456") && !plain.contains(sharedDate.uuidString.lowercased()))
            print("PASS: private capsule, gift-only photos and both local and shared-date personal tracks round-trip outside the shared projection")
        }
        #endif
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
        try testLostCivilAcknowledgement()
        try testFrozenGraph()
        print("PASS: cross-client civil dates, blank profile, deterministic aliases and push ordering")
        print("PASS: Swift projections, local-only settings/capsules, photo chunks, missing references")
    }

    static func testLostCivilAcknowledgement() throws {
        typealias Projection=WholeDiaryProjection
        let instant:Int64=1_798_000_000_000
        let anniversary="11111111-1111-4111-8111-111111111111"
        for (type,stable,instantKey,dayKey,copy) in [
            ("profile","main","start","startLocalDate",["first":"改后的名字"]),
            ("special",anniversary,"date","localDate",["title":"新周年名称","id":anniversary])
        ] {
            var draft:[String:Any]=copy;draft[instantKey]=instant
            var peer=draft;peer[dayKey]="2026-12-24"
            let local=try Projection.packet(type,stableID:stable,value:draft)
            let cloud=try Projection.packet(type,stableID:stable,value:peer)
            let wire=try Projection.retainingCivilDates(local,from:cloud)
            precondition(wire==cloud && wire != local)
            // Distinguish change content without requiring CryptoKit in the pure test binary.
            let h:(Data)->String={$0.base64EncodedString()}
            let ongoing=try Projection.recoveredDigest(wire,deleted:false,queuedNativeDigest:h(local.plaintext),
                                                        currentNativeDigest:"newer native edit",hash:h)
            precondition(ongoing==h(local.plaintext))
            let legacy=try Projection.recoveredDigest(wire,deleted:false,queuedNativeDigest:nil,
                                                        currentNativeDigest:h(local.plaintext),hash:h)
            precondition(legacy==h(local.plaintext))
            let genuine=try Projection.recoveredDigest(wire,deleted:false,queuedNativeDigest:h(cloud.plaintext),
                                                        currentNativeDigest:h(local.plaintext),hash:h)
            precondition(genuine==h(cloud.plaintext))
            let unknown=try Projection.recoveredDigest(wire,deleted:false,queuedNativeDigest:nil,
                                                        currentNativeDigest:"newer native edit",hash:h)
            precondition(unknown==h(cloud.plaintext))
        }
        print("PASS: lost ACK retains native digest for Profile/SpecialDay with carried Android calendar dates")
    }

    static func testFrozenGraph() throws {
        typealias Projection=WholeDiaryProjection
        let a="11111111-1111-4111-8111-111111111111"
        let b="22222222-2222-4222-8222-222222222222"
        let c="33333333-3333-4333-8333-333333333333"
        let d="41111111-1111-4111-8111-111111111111"
        let e="51111111-1111-4111-8111-111111111111"
        let f="61111111-1111-4111-8111-111111111111"
        let n="71111111-1111-4111-8111-111111111111"
        func row(_ type:String,_ key:String,_ values:[String:Any])throws -> Projection.Packet {
            var body=values;body["id"]=key
            return try Projection.packet(type,stableID:key,value:body)
        }
        let old=try row("places",a,["name":"Blue  Bottle","city":"Su Zhou"])
        let alt=try row("places",b,["name":"Blue　Bottle","city":"Su  Zhou"])
        let other=try row("places",c,["name":"另一家"])
        let peerDate=try row("dates",d,["place":a])
        let updatedSame=try row("dates",d,["place":a,"title":"修改标题仍关联地点"])
        let moved=try row("dates",d,["place":c])
        let aliasDate=try row("dates",d,["place":b])
        let plan=try row("plans",e,["dateLink":d])
        let expense=try row("expensesV2",f,["kind":"约会","dateID":d])
        let note=try row("journals",n,["body":"unrelated"])
        let remove=Projection.GraphChange(id:"old",packet:old,deleted:true)
        let live=["old":old,"other":other,"date":peerDate,"plan":plan,"expense":expense]
        let protect=try Projection.frozenComponent(initial:[],local:["note":note],remote:live,pending:[remove,.init(id:"note",packet:note,deleted:false)])
        precondition(protect==["old","date","plan","expense"] && !protect.contains("note"))
        let stillLinked=try Projection.frozenComponent(initial:[],local:["date":updatedSame],remote:live,pending:[remove,.init(id:"date",packet:updatedSame,deleted:false)])
        precondition(stillLinked==protect)
        let safe=try Projection.frozenComponent(initial:[],local:["other":other,"date":moved],remote:live,pending:[remove,.init(id:"date",packet:moved,deleted:false)])
        precondition(safe.isEmpty)
        let aliases=try Projection.frozenComponent(initial:["old"],local:["old":old],
            remote:["old":old,"alias":alt,"date":aliasDate,"plan":plan,"expense":expense,"note":note],pending:[])
        precondition(aliases==["old","alias","date","plan","expense"])
        let clearDate=Projection.GraphChange(id:"date",packet:peerDate,deleted:true)
        let deleteDependents=try Projection.frozenComponent(initial:[],local:[:],remote:live,pending:[remove,clearDate,
            .init(id:"plan",packet:plan,deleted:true),.init(id:"expense",packet:expense,deleted:true)])
        precondition(deleteDependents.isEmpty)
        let missing=try Projection.frozenComponent(initial:[],local:["date":moved],remote:[:],pending:[.init(id:"date",packet:moved,deleted:false)])
        precondition(missing==["date"])
        // Stage the safe non-conflicted remote record while retaining a complete native component.
        let time=Date(timeIntervalSince1970:1_798_000_000)
        var native=Snapshot()
        native.places=[Place(id:UUID(uuidString:a)!,name:"Blue Bottle",city:"Su Zhou")]
        native.dates=[DateEntry(id:UUID(uuidString:d)!,title:"保留本机约会",when:time,place:UUID(uuidString:a)!)]
        let localPackets=try Projection.records(native).packets
        let incomingNote=try row("journals",n,["title":"远端日记","when":1_798_000_000_000 as Int64,"body":"unrelated","photos":[] as [String]])
        let staged=try Projection.snapshot(localPackets+[incomingNote],keeping:Snapshot())
        precondition(staged.dates.first?.title=="保留本机约会" && staged.journals.first?.title=="远端日记")
        print("PASS: freezing place/date aliases and child dependencies blocks orphan deletes without blocking unrelated records")
    }

}
