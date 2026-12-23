import Foundation

extension DomainSmoke {
    static func testPortableBackups() throws {
        let fm = FileManager.default
        let folder = fm.temporaryDirectory.appendingPathComponent("Partner-transfer-tests-" + UUID().uuidString)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: folder) }
        let fixtures = URL(fileURLWithPath: "Checks/Fixtures", isDirectory: true)
        let jpeg: (Data) -> Bool = { $0.prefix(2).elementsEqual([255, 216]) && $0.suffix(2).elementsEqual([255, 217]) }
        for version in 1...3 {
            let source = fixtures.appendingPathComponent("ios-original-v\(version).json")
            let historical = try BackupTransfer.read(file: source, parent: folder, checkImage: jpeg)
            try check(historical.photoCount == 1 && historical.snapshot.dates.count == 1, "read actual iOS v\(version) format")
        }

        let source = fixtures.appendingPathComponent("android-1.7-v3.json")
        let old = try BackupTransfer.read(file: source, parent: folder, checkImage: jpeg)
        let model = old.snapshot
        let at = Date(timeIntervalSince1970: 1_768_123_456.789)
        let end = at.addingTimeInterval(3600)
        try check(model.profile.start == at.addingTimeInterval(-31_536_000), "Android profile date interpreted in Unix milliseconds")
        try check(model.dates.first?.when == at && model.dates.first?.endsAt == end, "Android start/end convert exactly once")
        try check(model.dates.first?.expenseReminder == true, "Android date-expense reminder survives")
        try check(model.archivedAt == end.addingTimeInterval(1), "Android archivedAt flows into iOS profile")
        try check(model.expenses.first?.photos?.count == 1 && model.expenses.first?.amount == Decimal(string: "12.3401"), "Android gift photos and decimal value survive")
        try check(model.dates.first?.cost == Decimal(string: "18.50") && model.dates.first?.story == "", "Android legacy amount and iOS defaults")
        try check(model.todos.first?.created == at && model.todos.first?.due == end, "Android todo dates and missing fields")
        try check(old.photoCount == 1 && model.profile.firstPhoto == model.dates.first?.photos.first, "one photo shared across a profile, date and gift")

        #if canImport(CryptoKit)
        let secret=PrivateArchive.Credential.generate()
        let key=try PrivateArchive.Credential(number:"123456",secret:secret)
        let different=try PrivateArchive.Credential(number:"123457",secret:secret)
        let wrong=try PrivateArchive.Credential(number:"123456",secret:PrivateArchive.Credential.generate())
        let zero=try PrivateArchive.Credential(number:"123456",secret:String(repeating:"0",count:64))
        try check(secret.count==64 && secret != key.digest && zero.digest=="66687aadf862bd776c8fc18b8e9f8e20089714856ee233b3902a591d0d5f2925",
                  "private recovery key is distinct from the cloud identifier, which hashes raw key bytes")
        let tracks=Data(#"{"owner":{},"local":{"synthetic":[]}}"#.utf8)
        let packet=try PrivateArchive.pack(model,media:old.folder.url,tracks:tracks,credential:key,previous:nil,checkImage:jpeg)!
        let random=try PrivateArchive.pack(model,media:old.folder.url,tracks:tracks,credential:key,previous:nil,checkImage:jpeg)!
        let same=try PrivateArchive.pack(model,media:old.folder.url,tracks:tracks,credential:key,previous:packet.fingerprint,checkImage:jpeg)
        let changed=try PrivateArchive.fingerprint(model,tracks:Data())
        let pending=PrivateArchive.Pending(fingerprint:packet.fingerprint,sealedHash:packet.sealedHash)
        try check(pending.received(packet.bytes) && !pending.received(random.bytes),
                  "a missing acknowledgement requires the exact cloud ciphertext, not matching metadata alone")
        try check(packet.bytes != random.bytes && packet.fingerprint==random.fingerprint && same==nil && changed != packet.fingerprint,
                  "fresh nonce, private change detection, track-only changes and unchanged-book suppression")
        let unpacked=try PrivateArchive.unpack(packet.bytes,credential:key,checkImage:jpeg)
        let verify=try PrivateArchive.fingerprint(unpacked.diary.snapshot,tracks:unpacked.tracks)
        try check(unpacked.tracks==tracks && unpacked.diary.photoCount==1 && unpacked.diary.snapshot.expenses==model.expenses
                  && verify==packet.fingerprint,"private gift, photo, saved tracks and snapshot round trip")
        try check(unpacked.diary.folder.privateCloud && !old.folder.privateCloud,
                  "private unpack selects protected staging while ordinary imports keep their default")
        let stagedPhoto = BackupTransfer.photoURL(in: unpacked.diary.folder.url, id: try unwrap(model.profile.firstPhoto))
        let privateRestore = folder.appendingPathComponent("PrivateRestore", isDirectory: true)
        try fm.createDirectory(at: privateRestore, withIntermediateDirectories: false)
        let installedPhoto = try unwrap(BackupTransfer.installMedia(unpacked.diary, into: privateRestore).first)
        try check(fm.contentsEqual(atPath: stagedPhoto.path, andPath: installedPhoto.path),
                  "installing private media preserves both the staging and restored files")
        #if canImport(UIKit)
        try check(unpacked.diary.folder.writingOptions.contains(.completeFileProtection) &&
                  old.folder.writingOptions.contains(.completeFileProtectionUntilFirstUserAuthentication),
                  "cloud and ordinary imports use different temporary protection classes")
        #if !targetEnvironment(simulator)
        func protection(_ url: URL) throws -> FileProtectionType? {
            try fm.attributesOfItem(atPath: url.path)[.protectionKey] as? FileProtectionType
        }
        try check(protection(stagedPhoto) == .complete &&
                  protection(installedPhoto) == .completeUntilFirstUserAuthentication,
                  "decrypted temporary photos stay protected while restored files match the diary")
        #endif
        #endif
        var corruptedPacket=packet.bytes
        corruptedPacket[13] ^= 1
        try expectFailure("private archive rejects tampering") {_=try key.open(corruptedPacket)}
        try expectFailure("private archive rejects a different account using the same key") {_=try different.open(packet.bytes)}
        try expectFailure("private archive rejects the wrong recovery key") {_=try wrong.open(packet.bytes)}
        #endif

        for flavor in [BackupFlavor.ios, .android] {
            let output = try BackupTransfer.write(snapshot: model, flavor: flavor, mediaFolder: old.folder.url,
                                                  parent: folder, filename: flavor.rawValue, checkImage: jpeg)
            let wire = try unwrap(JSONSerialization.jsonObject(with: Data(contentsOf: output.file)) as? [String: Any])
            try check(wire["format"] as? String == flavor.rawValue && wire["version"] as? Int == flavor.version,
                      "outgoing \(flavor) format and version")
            let again = try BackupTransfer.read(file: output.file, parent: folder, checkImage: jpeg)
            try check(again.snapshot.archivedAt == model.archivedAt && again.snapshot.dates == model.dates &&
                      again.snapshot.expenses == model.expenses && again.snapshot.todos == model.todos,
                      "streaming \(flavor) round trip keeps relations, money, attachments and timestamps")
            if flavor == .android {
                let snapshot = try unwrap(wire["snapshot"] as? [String: Any])
                let entries = try unwrap(snapshot["dates"] as? [[String: Any]])
                try check(entries.first?["when"] as? Int64 == 1_768_123_456_789 &&
                          entries.first?["dateEnd"] as? Int64 == 1_768_127_056_789 &&
                          entries.first?["endsAt"] == nil && entries.first?["cost"] as? String == "18.5",
                          "Android writer emits exact legacy keys, epoch and ASCII decimal strings")
            }
        }

        let restored = folder.appendingPathComponent("Media", isDirectory: true)
        try fm.createDirectory(at: restored, withIntermediateDirectories: true)
        let installed = try BackupTransfer.installMedia(old, into: restored)
        try check(installed.count == 1, "staged media can install without an in-memory media dictionary")
        try check(BackupTransfer.installMedia(old, into: restored).isEmpty, "identical existing media is preserved")
        let conflicting = try unwrap(installed.first)
        let hostile = Data([255, 216, 1, 3, 255, 217])
        try hostile.write(to: conflicting)
        try expectFailure("staged restore rejects an existing UUID with different bytes") {
            _ = try BackupTransfer.installMedia(old, into: restored)
        }
        try check(Data(contentsOf: conflicting) == hostile, "failed restore does not replace conflicting local bytes")

        var corrupted = try unwrap(JSONSerialization.jsonObject(with: Data(contentsOf: source)) as? [String: Any])
        let corruptFile = folder.appendingPathComponent("corrupt.json")
        func reject(_ name: String) throws {
            try JSONSerialization.data(withJSONObject: corrupted, options: [.sortedKeys]).write(to: corruptFile)
            try expectFailure(name) { _ = try BackupTransfer.read(file: corruptFile, parent: folder, checkImage: jpeg) }
        }
        let media = corrupted["media"]
        corrupted["media"] = [:]
        try reject("backup with missing referenced photo cannot restore")
        corrupted["media"] = media
        corrupted["version"] = 4
        try reject("unknown Android version rejected by normalized codec")
        corrupted["version"] = 3
        var snapshot = try unwrap(corrupted["snapshot"] as? [String: Any])
        var dates = try unwrap(snapshot["dates"] as? [[String: Any]])
        dates[0]["dateEnd"] = dates[0]["when"]
        snapshot["dates"] = dates
        corrupted["snapshot"] = snapshot
        try reject("backups with invalid time ranges fail before restore")

        var text = try String(contentsOf: source, encoding: .utf8)
        try "\(text) []".write(to: corruptFile, atomically: true, encoding: .utf8)
        try expectFailure("trailing bytes rejected") { _ = try BackupTransfer.read(file: corruptFile, parent: folder, checkImage: jpeg) }
        text = text.replacingOccurrences(of: "\"version\": 3", with: "\"version\": 3, \"version\": 3")
        try text.write(to: corruptFile, atomically: true, encoding: .utf8)
        try expectFailure("duplicate backup root fields rejected") { _ = try BackupTransfer.read(file: corruptFile, parent: folder, checkImage: jpeg) }

        // Regression: preserve decimal inputs directly, not through an IEEE-754 NSNumber.
        let expenseID="11111111-1111-4111-8111-111111111111"
        let precise=Data("""
        {"profile":{},"expensesV2":[{"id":"\(expenseID)","kind":"送礼","title":"Test","amount":19.99,"currency":"USD","date":1700000000000,"exchange":{"from":"USD","to":"CNY","requested":"2023-11-14","observed":"2023-11-14","rate":7.123456789123456}}]}
        """.utf8)
        let parsed=try BackupInterop.snapshot(from:precise,flavor:BackupFlavor.android.rawValue,version:3)
        try check(parsed.expenses.first?.amount==Decimal(string:"19.99"),"Android numeric amount preserves exact 19.99")
        try check(parsed.expenses.first?.exchange?.rate==Decimal(string:"7.123456789123456"),"Android numeric rate preserves precision")
        let encoded=try BackupInterop.metadata(snapshot:parsed,flavor:.android)
        try check(String(decoding:encoded,as:UTF8.self).contains("7.123456789123456"),"cross-platform backup output preserves exact FX rate")
        let invalid=Data(String(decoding:precise,as:UTF8.self).replacingOccurrences(of:"19.99",with:"\".\"").utf8)
        try expectFailure("reject decimal point with no digits") {_ = try BackupInterop.snapshot(from:invalid,flavor:BackupFlavor.android.rawValue,version:3)}
        try check(SupportedLocale.preferred(["de-DE","zh-TW"]) == .traditional && SupportedLocale.preferred(["de","ja-JP"]) == .japanese && SupportedLocale.preferred(["zh-Hans-HK"]) == .simplified,"first-launch locale selects the first supported language correctly")
        var wrap=try unwrap(JSONSerialization.jsonObject(with:Data(contentsOf:source)) as? [String:Any])
        let originals=try unwrap(wrap["media"] as? [String:String])
        wrap["media"]=originals.mapValues{String($0.prefix(8)) + "\r\n" + $0.dropFirst(8)}
        try JSONSerialization.data(withJSONObject:wrap).write(to:corruptFile)
        let wrapped=try BackupTransfer.read(file:corruptFile,parent:folder,checkImage:jpeg)
        try check(wrapped.photoCount==1,"base64 wrapped with CRLF still imports")

        let explicitOff=try DeviceLockPreference.storedChoice("off")
        try check(explicitOff==false && !DeviceLockPreference.shouldMigrate(explicitOff,legacyLocked:true),"explicit unlock wins over a stale locked mirror")
        try check(DeviceLockPreference.shouldMigrate(nil,legacyLocked:true) && !DeviceLockPreference.shouldMigrate(nil,legacyLocked:false),"legacy locked diaries migrate to device lock once")
        try expectFailure("unknown stored app lock fails closed") {_ = try DeviceLockPreference.storedChoice("unexpected")}
        // Construct a v4 Apple-epoch backup (before gift images and archival state were shipped).
        var v4 = model
        v4.profile.archivedAt = nil
        v4.dates[0].endsAt = nil
        v4.dates[0].expenseReminder = nil
        v4.expenses[0].photos = nil
        let originalPhoto = try unwrap(v4.profile.firstPhoto)
        let mediaData = try Data(contentsOf: BackupTransfer.photoURL(in: old.folder.url, id: originalPhoto))
        let bytes = try JSONEncoder().encode(Backup(version: 4, snapshot: v4, media: [originalPhoto.uuidString: mediaData]))
        try bytes.write(to: corruptFile)
        let apple4 = try BackupTransfer.read(file: corruptFile, parent: folder, checkImage: jpeg)
        try check(apple4.snapshot.dates.first?.when == at, "read native v4 without changing Apple seconds")
    }
}
