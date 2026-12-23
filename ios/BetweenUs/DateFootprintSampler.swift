import Foundation

/// Private, foreground-only sampling policy. Contains no networking or diary sync.
struct DateFootprintSampler {
    static let intervalMs: Int64 = 300_000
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
        due=monotonicMs
        return true
    }
    mutating func stop(){due=nil}
    mutating func offer(_ fix: Point,dateID: UUID,monotonicMs: Int64,wallMs: Int64,manual: Bool=false) -> Bool {
        guard self.dateID==dateID,let next=due,(manual || monotonicMs>=next),
              (0...Int64.max-Self.intervalMs).contains(monotonicMs),
              MeetLocationFix.accepts(latitude:fix.lat,longitude:fix.lon,accuracy:fix.accuracy),
              fix.measured>lastMeasured,MeetLocationFix.fresh(measured:fix.measured,now:wallMs),
              points.count<Self.maxPoints else {return false}
        points.append(fix)
        lastMeasured=fix.measured
        due=points.count==Self.maxPoints ? nil : (monotonicMs>=next ? monotonicMs+Self.intervalMs : next)
        return true
    }
}

/// Saved observations only. Reading an archive never starts the sampler.
struct PrivateTracks:Codable,Sendable {
    enum Failure:Error { case invalid,conflict,tooLarge }
    private let local:[String:[DateFootprintSampler.Point]]
    private let owner:[String:[DateFootprintSampler.Point]]
    var count:Int {local.count+owner.count}
    static let changed=Notification.Name("PartnerPrivateTracksChanged")
    static func valid(_ points:[DateFootprintSampler.Point]) -> Bool {
        points.count<=DateFootprintSampler.maxPoints &&
        points.allSatisfy {(-90...90).contains($0.lat) && (-180...180).contains($0.lon)
            && (1...4_102_444_800_000).contains($0.measured) && (0..<100_000).contains($0.accuracy)} &&
        zip(points,points.dropFirst()).allSatisfy {$0.0.measured<$0.1.measured}
    }
    private static func id(_ text:String) throws -> UUID {
        guard let parsed=UUID(uuidString:text),parsed.uuidString.lowercased()==text else {throw Failure.invalid}
        return parsed
    }
    static func capture(local:URL,owner:URL,dates:Set<UUID>) throws -> Data {
        var remaining=64*1024*1024
        func scan(_ folder:URL, restricted:Bool) throws -> [String:[DateFootprintSampler.Point]] {
            var rows=[String:[DateFootprintSampler.Point]]()
            for url in try FileManager.default.contentsOfDirectory(at:folder,includingPropertiesForKeys:nil) where url.pathExtension=="json" {
                try Task.checkCancellation()
                let key=url.deletingPathExtension().lastPathComponent
                let value=try id(key)
                if restricted && !dates.contains(value) {continue}
                let stat=try url.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
                guard stat.isRegularFile==true,stat.isSymbolicLink==false,
                      let size=stat.fileSize,(1...24_000).contains(size) else {throw Failure.invalid}
                remaining-=size
                guard remaining>=0 else {throw Failure.tooLarge}
                let points=try JSONDecoder().decode([DateFootprintSampler.Point].self,from:Data(contentsOf:url))
                guard valid(points) else {throw Failure.invalid}
                if !points.isEmpty {rows[key]=points}
            }
            return rows
        }
        let tracks=try PrivateTracks(local:scan(local,restricted:true),owner:scan(owner,restricted:false))
        let encoder=JSONEncoder()
        encoder.outputFormatting=[.sortedKeys,.withoutEscapingSlashes]
        return try encoder.encode(tracks)
    }
    static func decode(_ bytes:Data,dates:Set<UUID>) throws -> PrivateTracks {
        let result=try JSONDecoder().decode(Self.self,from:bytes)
        for (key,points) in result.local {
            guard dates.contains(try id(key)),valid(points) else {throw Failure.invalid}
        }
        for (key,points) in result.owner {
            _=try id(key)
            guard valid(points) else {throw Failure.invalid}
        }
        return result
    }
    /// Never replace existing track files. The caller rolls back the new files if
    /// installing the associated diary fails or the user's authorization expires.
    func install(local:URL,owner:URL) throws -> [URL] {
        var installed=[URL]()
        do {
            for (folder,rows) in [(local,self.local),(owner,self.owner)] {
                for (key,points) in rows {
                    try Task.checkCancellation()
                    _=try Self.id(key)
                    let file=folder.appendingPathComponent(key).appendingPathExtension("json")
                    if FileManager.default.fileExists(atPath:file.path) {
                        let stat=try file.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
                        guard stat.isRegularFile==true,stat.isSymbolicLink==false,
                              let size=stat.fileSize,(1...24_000).contains(size),
                              try JSONDecoder().decode([DateFootprintSampler.Point].self,from:Data(contentsOf:file))==points
                        else {throw Failure.conflict}
                        continue
                    }
                    let bytes=try JSONEncoder().encode(points)
                    guard bytes.count<=24_000 else {throw Failure.invalid}
                    #if canImport(UIKit)
                    try bytes.write(to:file,options:[.withoutOverwriting,.completeFileProtection])
                    #else
                    try bytes.write(to:file,options:.withoutOverwriting)
                    #endif
                    installed.append(file)
                }
            }
            return installed
        } catch {
            for file in installed {try? FileManager.default.removeItem(at:file)}
            throw error
        }
    }
}
