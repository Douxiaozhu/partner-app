import Foundation

enum MusicLink {
    enum Provider: String, Codable, Sendable {
        case apple = "Apple Music", spotify = "Spotify", netease = "网易云音乐", qq = "QQ 音乐"
    }
    struct Song: Codable, Sendable, Equatable {
        var title = ""
        var artist = ""
        var version = ""
        var source = ""
        var search: String { [title, artist, version].filter { !$0.isEmpty }.joined(separator: " ") }
    }
    struct Track: Sendable {
        let provider: Provider
        let url: URL
        let id: String
        let country: String?
        var request: URL {
            guard provider == .apple else { return url }
            var result = URLComponents()
            result.scheme = "https"; result.host = "itunes.apple.com"; result.path = "/lookup"
            result.queryItems = [URLQueryItem(name: "id", value: id), URLQueryItem(name: "country", value: country)]
            return result.url!
        }
    }
    enum Failure: Error { case invalid, unavailable }
    static let journalTitle = "共享歌单"
    static let journalMarker = "[partner:shared-song:v1]"

    static func track(_ input: String) -> Track? {
        guard let range = input.range(of: #"https://[^\s<>《》【】「」，“”]+"#, options: .regularExpression),
              let url = URLComponents(string: String(input[range]).trimmingCharacters(in: CharacterSet(charactersIn: ").,!;，。！）"))),
              url.scheme == "https", url.user == nil, url.password == nil, url.port == nil else { return nil }
        let parts = url.path.split(separator: "/").map(String.init)
        let query = url.queryItems ?? []
        func value(_ name: String) -> String? {
            let matches = query.filter { $0.name == name }
            return matches.count == 1 ? matches[0].value : nil
        }
        func matches(_ value: String?, _ pattern: String) -> Bool {
            value?.range(of: pattern, options: .regularExpression) != nil
        }
        func make(_ provider: Provider, _ host: String, _ path: String, _ id: String,
                  country: String? = nil, key: String? = nil) -> Track? {
            var root = URLComponents()
            root.scheme = "https"; root.host = host; root.path = path
            if let key { root.queryItems = [URLQueryItem(name: key, value: id)] }
            return root.url.map { Track(provider: provider, url: $0, id: id, country: country) }
        }
        switch url.host?.lowercased() {
        case "music.apple.com", "itunes.apple.com":
            guard parts.count >= 3, parts.count <= 4, matches(parts[0], #"^[a-zA-Z]{2}$"#),
                  let last = parts.last, matches(last, #"^[0-9]{1,18}$"#) else { return nil }
            let country = parts[0].lowercased()
            if parts[1] == "album", let id = value("i"), matches(id, #"^[0-9]{1,18}$"#) {
                return make(.apple, "music.apple.com", "/\(country)/album/\(last)", id, country: country, key: "i")
            }
            if parts[1] == "song" && !query.contains(where: { $0.name == "i" }) {
                return make(.apple, "music.apple.com", "/\(country)/song/\(last)", last, country: country)
            }
        case "open.spotify.com":
            var tail = parts
            if let first = tail.first, matches(first, #"^intl-[a-zA-Z-]{2,10}$"#) { tail.removeFirst() }
            if tail.count == 2, tail[0] == "track", matches(tail[1], #"^[A-Za-z0-9]{22}$"#) {
                return make(.spotify, "open.spotify.com", "/track/"+tail[1], tail[1])
            }
        case "music.163.com", "y.music.163.com":
            // Older copied NetEase links encode the song route in the URL fragment.
            if let fragment = url.fragment, fragment.hasPrefix("/song?"), url.path.isEmpty || url.path == "/" {
                return track("https://music.163.com"+fragment)
            }
            if ["/song", "/m/song"].contains(url.path), let id = value("id"), matches(id, #"^[0-9]{1,18}$"#) {
                return make(.netease, "music.163.com", "/song", id, key: "id")
            }
        case "y.qq.com":
            if parts.count == 4, parts.prefix(3).joined(separator: "/") == "n/ryqq/songDetail",
               matches(parts[3], #"^[A-Za-z0-9]{10,24}$"#) {
                return make(.qq, "y.qq.com", "/n/ryqq/songDetail/"+parts[3], parts[3])
            }
            if url.path == "/n/yqq/song.html", let id = value("songmid"), matches(id, #"^[A-Za-z0-9]{10,24}$"#) {
                return make(.qq, "y.qq.com", "/n/ryqq/songDetail/"+id, id)
            }
        default: break
        }
        return nil
    }

    static func splitTitle(_ name: String) -> (title: String, version: String) {
        let markers = #"(?i)(?:\blive\b|\bremast(?:er|ered)\b|\bremix\b|\bacoustic\b|\bdemo\b|\bversion\b|\bmix\b|\bradio edit\b|\binstrumental\b|现场|現場|演唱会|演唱會|重制|重製|混音|纯音乐|純音樂|伴奏|翻唱|版)"#
        let original = clean(name)
        let variants = [#"^(.+?)\s*[（(\[]([^()（）\[\]]{1,85})[）)\]]$"#, #"^(.+?)\s+[-–—]\s+(.{1,85})$"#]
        for pattern in variants {
            guard let r = try? NSRegularExpression(pattern: pattern),
                  let m = r.firstMatch(in: original, range: NSRange(original.startIndex..., in: original)),
                  let a = Range(m.range(at: 1), in: original), let b = Range(m.range(at: 2), in: original),
                  original[b].range(of: markers, options: .regularExpression) != nil else { continue }
            return (clean(String(original[a])), clean(String(original[b])))
        }
        return (original, "")
    }

    static func clean(_ value: String) -> String {
        String(value.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ").prefix(240))
    }
    private static func entityText(_ input: String) -> String {
        var value = input
        if let scanner = try? NSRegularExpression(pattern: #"&#(x[0-9a-fA-F]{1,6}|[0-9]{1,7});"#) {
            for item in scanner.matches(in: input, range: NSRange(input.startIndex..., in: input)).reversed() {
                guard let whole = Range(item.range, in: value), let piece = Range(item.range(at: 1), in: value) else { continue }
                let n = String(value[piece])
                if let i = n.hasPrefix("x") ? UInt32(n.dropFirst(), radix: 16) : UInt32(n), let scalar = UnicodeScalar(i) {
                    value.replaceSubrange(whole, with: String(scalar))
                }
            }
        }
        for (key, replacement) in [("&quot;", "\""), ("&apos;", "'"), ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " "), ("&amp;", "&")] {
            value = value.replacingOccurrences(of: key, with: replacement)
        }
        return clean(value)
    }
    static func metadata(_ data: Data, for track: Track) throws -> Song {
        var title = "", artist = ""
        if track.provider == .apple {
            struct Row: Decodable {
                let trackId: Int64?
                let kind: String?
                let trackName: String?
                let artistName: String?
            }
            struct Reply: Decodable { let results: [Row] }
            let rows = try JSONDecoder().decode(Reply.self, from: data).results
            guard let row = rows.first(where: { $0.kind == "song" && $0.trackId.map(String.init) == track.id })
            else { throw Failure.unavailable }
            title = row.trackName ?? ""; artist = row.artistName ?? ""
        } else {
            let html = String(decoding: data, as: UTF8.self)
            let tags = try NSRegularExpression(pattern: #"<meta\b[^>]{0,3500}>"#, options: .caseInsensitive)
            let attrs = try NSRegularExpression(pattern: #"([A-Za-z0-9:_-]+)\s*=\s*("[^"]*"|'[^']*')"#)
            var meta: [String: [String]] = [:]
            for tag in tags.matches(in: html, range: NSRange(html.startIndex..., in: html)) {
                guard let range = Range(tag.range, in: html) else { continue }
                let raw = String(html[range])
                var fields: [String: String] = [:]
                for match in attrs.matches(in: raw, range: NSRange(raw.startIndex..., in: raw)) {
                    guard let k = Range(match.range(at: 1), in: raw), let v = Range(match.range(at: 2), in: raw) else { continue }
                    fields[String(raw[k]).lowercased()] = entityText(String(raw[v].dropFirst().dropLast()))
                }
                if let name = fields["property"] ?? fields["name"], let content = fields["content"], !content.isEmpty {
                    meta[name.lowercased(), default: []].append(content)
                }
            }
            guard let canonical = meta["og:url"]?.first, MusicLink.track(canonical)?.id == track.id,
                  MusicLink.track(canonical)?.provider == track.provider else { throw Failure.unavailable }
            title = meta["og:title"]?.first ?? ""
            let fields = meta["music:musician_description"] ?? meta["og:music:artist"] ?? []
            artist = fields.joined(separator: " / ")
        }
        let parsed = splitTitle(title)
        guard !parsed.title.isEmpty, !clean(artist).isEmpty else { throw Failure.unavailable }
        return Song(title: parsed.title, artist: clean(artist), version: parsed.version, source: track.url.absoluteString)
    }

    static func resolve(_ track: Track) async throws -> Song {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 9
        configuration.timeoutIntervalForResource = 12
        configuration.httpShouldSetCookies = false
        let session = URLSession(configuration: configuration, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let (stream, response) = try await session.bytes(from: track.request)
        guard let response = response as? HTTPURLResponse, (200..<300).contains(response.statusCode)
        else { throw Failure.unavailable }
        let maximum = track.provider == .apple ? 128 * 1024 : 768 * 1024
        var data = Data()
        for try await byte in stream {
            if data.count == maximum { break }
            data.append(byte)
        }
        return try metadata(data, for: track)
    }
    private final class NoRedirect: NSObject, URLSessionTaskDelegate, Sendable {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}
