import Foundation
@main struct MusicLinkChecks {
    static func main() async throws {
        let apple = MusicLink.track("分享 https://music.apple.com/us/album/example/1620500261?i=1620500653&itsct=private")!
        precondition(apple.id == "1620500653" && apple.url.absoluteString.hasSuffix("1620500261?i=1620500653"))
        precondition(apple.request.absoluteString.contains("country=us"))
        precondition(MusicLink.track("https://music.apple.com/us/album/example/1620500261") == nil)
        precondition(MusicLink.track("https://music.apple.com/us/album/example/1?i=8&i=9") == nil)
        precondition(MusicLink.track("https://music.apple.com.evil.example/us/song/1") == nil)
        let result = Data(#"{"results":[{"trackId":999,"kind":"song","trackName":"Wrong","artistName":"Wrong"},{"trackId":1620500653,"kind":"song","trackName":"Example (Live)","artistName":"Artist"}]}"#.utf8)
        let song = try MusicLink.metadata(result, for: apple)
        precondition(song.title == "Example" && song.artist == "Artist" && song.version == "Live")
        let netease = MusicLink.track("https://music.163.com/#/song?id=185809&userid=99")!
        precondition(netease.url.absoluteString == "https://music.163.com/song?id=185809")
        let spotify = MusicLink.track("https://open.spotify.com/intl-en/track/4cOdK2wGLETKBW3PvgPWqT?si=private")!
        let html = """
        <meta content="https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT" property="og:url">
        <meta content="An Artist &amp; Co." name="music:musician_description">
        <meta property="og:title" content="Song &#x26; Then - 2011 Remaster">
        """
        let publicSong = try MusicLink.metadata(Data(html.utf8), for: spotify)
        precondition(publicSong.search == "Song & Then An Artist & Co. 2011 Remaster")
        precondition(MusicLink.splitTitle("Song (feat. Somebody)").version.isEmpty)
        precondition(MusicLink.track("https://y.qq.com/n/ryqq/songDetail/0039MnYb0qxYhV")?.provider == .qq)
        do {
            _ = try MusicLink.metadata(Data(html.utf8), for: netease)
            preconditionFailure("mismatched provider accepted")
        } catch MusicLink.Failure.unavailable {}
        let raw="""
          <meta property="og:url" content="http://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT">
          <meta property="og:title" content="Warm &#X2605;">
          <meta property="music:musician_description" content="Artist">
        """
        let normalized=try MusicLink.metadata(Data(raw.utf8),for:spotify)
        precondition(normalized.title=="Warm ★" && normalized.artist=="Artist")
        print("PASS: link validation, canonical IDs, explicit versions, provider metadata, and mismatch rejection")
        if CommandLine.arguments.contains("--live") {
            for link in [apple, spotify, netease] {
                do { let metadata = try await MusicLink.resolve(link); print("LIVE \(link.provider.rawValue): \(metadata.title) / \(metadata.artist)") }
                catch { print("LIVE \(link.provider.rawValue): unavailable on this network") }
            }
        }
    }
}
