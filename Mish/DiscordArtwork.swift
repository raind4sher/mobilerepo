import Foundation

actor DiscordArtworkCache {
    static let shared = DiscordArtworkCache()
    private var cache: [String: String] = [:]   // "" = looked up, nothing found

    func url(artist: String, album: String, title: String) async -> String? {
        let key = "\(artist)|\(album)|\(title)".lowercased()
        if let hit = cache[key] { return hit.isEmpty ? nil : hit }

        let hasAlbum = !album.isEmpty && album != "Unknown Album"
        let term = hasAlbum ? "\(artist) \(album)" : "\(artist) \(title)"
        let entity = hasAlbum ? "album" : "song"

        var comps = URLComponents(string: "https://itunes.apple.com/search")!
        comps.queryItems = [
            .init(name: "term", value: term),
            .init(name: "entity", value: entity),
            .init(name: "limit", value: "5")
        ]

        var found = ""
        if let url = comps.url,
           let (data, _) = try? await URLSession.shared.data(from: url),
           let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let results = json["results"] as? [[String: Any]] {
            for r in results {
                let name = (r["artistName"] as? String) ?? ""
                guard name.localizedCaseInsensitiveContains(artist)
                   || artist.localizedCaseInsensitiveContains(name),
                      let art = r["artworkUrl100"] as? String else { continue }
                found = art.replacingOccurrences(of: "100x100bb", with: "600x600bb")
                break
            }
        }
        cache[key] = found
        return found.isEmpty ? nil : found
    }
}
