import Foundation

struct CheckFailure: LocalizedError {
    let note: String
    var errorDescription: String? { note }
}

@main
struct ProjectCheck {
    static func main() throws {
        let german = Locale(identifier: "de_DE")
        let chinese = Locale(identifier: "zh_CN")
        guard SpendingMath.parse("12,50", locale: german, appLocale: chinese) == Decimal(12.5),
              SpendingMath.parse("12.50", locale: german, appLocale: chinese) == Decimal(12.5),
              SpendingMath.parse("12,50", locale: chinese, appLocale: german) == Decimal(12.5),
              SpendingMath.parse("1,234.50", locale: german, appLocale: chinese) == nil,
              SpendingMath.parse("12,50,9", locale: german, appLocale: chinese) == nil else {
            throw CheckFailure(note: "Expense amount must accept either locale's decimal separator and reject grouped or mixed amounts")
        }
        print("PASS: mixed system/app language expense decimal entry and invalid separator combinations.")
        let project = URL(fileURLWithPath: "BetweenUs.xcodeproj/project.pbxproj")
        let input = try Data(contentsOf: project)
        var format = PropertyListSerialization.PropertyListFormat.openStep
        let value = try PropertyListSerialization.propertyList(from: input, options: [], format: &format)
        guard let root = value as? [String: Any], format == .openStep,
              let objects = root["objects"] as? [String: [String: Any]],
              let rootID = root["rootObject"] as? String,
              let node = objects[rootID], node["isa"] as? String == "PBXProject",
              let targetIDs = node["targets"] as? [String], targetIDs.count == 1,
              let targetID = targetIDs.first, let target = objects[targetID],
              target["productType"] as? String == "com.apple.product-type.application",
              let phases = target["buildPhases"] as? [String],
              let sources = phases.compactMap({ objects[$0] }).first(where: { $0["isa"] as? String == "PBXSourcesBuildPhase" }),
              let resources = phases.compactMap({ objects[$0] }).first(where: { $0["isa"] as? String == "PBXResourcesBuildPhase" }) else {
            throw CheckFailure(note: "Invalid or missing project and app target")
        }

        func filePaths(_ phase: [String: Any]) throws -> [String] {
            guard let ids = phase["files"] as? [String] else { throw CheckFailure(note: "Missing phase file list") }
            return try ids.map { id in
                guard let ref = objects[id]?["fileRef"] as? String, let file = objects[ref] else {
                    throw CheckFailure(note: "Invalid build file reference: \(id)")
                }
                if let path = file["path"] as? String, FileManager.default.fileExists(atPath: "BetweenUs/" + path) {
                    return path
                }
                if file["isa"] as? String == "PBXVariantGroup", let name = file["name"] as? String {
                    return name
                }
                throw CheckFailure(note: "Missing build resource or source file: \(id)")
            }
        }

        let listed = try filePaths(sources)
        let provided = try FileManager.default.contentsOfDirectory(atPath: "BetweenUs").filter { $0.hasSuffix(".swift") }
        guard Set(listed) == Set(provided), listed.count == provided.count,
              try Set(filePaths(resources)) == Set(["Assets.xcassets", "Translations.json", "InfoPlist.strings", "PrivacyInfo.xcprivacy", "PartnerQAInvite.txt"]),
              try Data(contentsOf:URL(fileURLWithPath:"BetweenUs/PartnerQAInvite.txt")) == Data("disabled\n".utf8),
              let configID = target["buildConfigurationList"] as? String,
              let configs = objects[configID]?["buildConfigurations"] as? [String],
              configs.count == 2 else {
            throw CheckFailure(note: "Missing or duplicate sources, assets, or configurations")
        }
        for id in configs {
            guard let settings = objects[id]?["buildSettings"] as? [String: Any],
                  settings["IPHONEOS_DEPLOYMENT_TARGET"] as? String == "26.0",
                  settings["CODE_SIGN_STYLE"] as? String == "Automatic",
                  settings["INFOPLIST_KEY_CFBundleDisplayName"] as? String == "伴侣",
                  settings["PRODUCT_BUNDLE_IDENTIFIER"] as? String == (ProcessInfo.processInfo.environment["PARTNER_EXPECTED_BUNDLE_ID"] ?? "app.betweenus.offlinediary"),
                  settings["INFOPLIST_KEY_NSFaceIDUsageDescription"] != nil,
                  settings["INFOPLIST_KEY_NSCameraUsageDescription"] != nil,
                  settings["CODE_SIGN_ENTITLEMENTS"] == nil,
                  settings["INFOPLIST_KEY_NSRemindersFullAccessUsageDescription"] != nil,
                  settings["INFOPLIST_KEY_NSCalendarsUsageDescription"] == nil,
                  settings["INFOPLIST_KEY_NSCalendarsFullAccessUsageDescription"] != nil,
                  (settings["ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES"] as? [String])?.count == 5,
                  settings["INFOPLIST_KEY_NSCalendarsWriteOnlyAccessUsageDescription"] == nil,
                  settings["DEVELOPMENT_TEAM"] == nil else {
                throw CheckFailure(note: "Unexpected device/signing settings")
            }
        }
        let expectedNames = ["zh-Hans": "伴侣", "zh-Hant": "伴侶", "en": "Partner", "ja": "パートナー", "ko": "연인"]
        guard let variant = objects.values.first(where: {
            $0["isa"] as? String == "PBXVariantGroup" && $0["name"] as? String == "InfoPlist.strings"
        }), let children = variant["children"] as? [String], children.count == expectedNames.count,
        let regionList = node["knownRegions"] as? [String], Set(expectedNames.keys).isSubset(of: regionList),
        node["developmentRegion"] as? String == "zh-Hans" else {
            throw CheckFailure(note: "Missing localized display-name variant group or development region")
        }
        let table = try JSONDecoder().decode([String: [String: String]].self,
                         from: Data(contentsOf: URL(fileURLWithPath: "BetweenUs/Translations.json")))
        var seen = Set<String>()
        for child in children {
            guard let ref = objects[child], let locale = ref["name"] as? String,
                  let path = ref["path"] as? String, path == "\(locale).lproj/InfoPlist.strings",
                  let expected = expectedNames[locale], seen.insert(locale).inserted else {
                throw CheckFailure(note: "Unexpected locale reference")
            }
            let raw = try Data(contentsOf: URL(fileURLWithPath: "BetweenUs/" + path))
            let properties = try PropertyListSerialization.propertyList(from: raw, options: [], format: nil) as? [String: String]
            guard properties?["CFBundleDisplayName"] == expected,
                  locale == "zh-Hans" || table[locale]?["伴侣"] == expected else {
                throw CheckFailure(note: "Desktop and in-app names disagree: \(locale)")
            }
        }
        print("PASS: five production display names are valid.")
        let scheme = try String(contentsOfFile: "BetweenUs.xcodeproj/xcshareddata/xcschemes/BetweenUs.xcscheme", encoding: .utf8)
        guard scheme.contains("BlueprintIdentifier=\"\(targetID)\""), scheme.contains("container:BetweenUs.xcodeproj") else {
            throw CheckFailure(note: "Shared scheme does not point at the app")
        }
        print("PASS: OpenStep project parsed; \(listed.count) Swift files, asset catalog, two configurations, and scheme references are valid.")
    }
}

