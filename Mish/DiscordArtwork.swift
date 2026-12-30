import UIKit
import CryptoKit

actor DiscordArtworkCache {
    static let shared = DiscordArtworkCache()

    // true = temporary litterbox links, false = permanent links
    private let useLitterbox = false
    private let litterboxTime = "72h"
    private let linkLifetime: TimeInterval = 70 * 3600

    private struct Entry: Codable { var url: String; var expires: Date? }
    private var cache: [String: Entry] = [:]
    private var loaded = false
    private let defaultsKey = "mish.discordArtCache.v1"

    func url(artist: String, album: String, title: String, artwork: UIImage?) async -> String? {
        loadIfNeeded()

        // 1. the track's own embedded art, uploaded once and cached by content hash
        if let artwork, let jpeg = Self.prepare(artwork) {
            let key = "art:" + Self.sha256(jpeg)
            if let hit = lookup(key) { return hit }
            if let uploaded = await upload(jpeg) {
                store(key, uploaded,
                      expires: useLitterbox ? Date().addingTimeInterval(linkLifetime) : nil)
                return uploaded
            }
        }

        // 2. fallback: look the cover up online
        return await itunes(artist: artist, album: album, title: title)
    }

    // MARK: upload
    private func upload(_ jpeg: Data) async -> String? {
        // catbox first; it rejects uploads from some networks now, so try other hosts too
        if let url = await uploadCatbox(jpeg) { return url }
        if let url = await uploadPomf(jpeg) { return url }
        if let url = await uploadEnvs(jpeg) { return url }
        return nil
    }

    private func uploadCatbox(_ jpeg: Data) async -> String? {
        if useLitterbox {
            guard let url = await multipart(
                endpoint: "https://litterbox.catbox.moe/resources/internals/api.php",
                fields: [("reqtype", "fileupload"), ("time", litterboxTime)],
                fileField: "fileToUpload",
                jpeg: jpeg
            ) else { return nil }
            return url.hasPrefix("https://") ? url : nil
        }
        guard let reply = await multipart(
            endpoint: "https://catbox.moe/user/api.php",
            fields: [("reqtype", "fileupload")],
            fileField: "fileToUpload",
            jpeg: jpeg
        ) else { return nil }
        return reply.hasPrefix("https://") ? reply : nil
    }

    private func uploadPomf(_ jpeg: Data) async -> String? {
        guard let reply = await multipart(
            endpoint: "https://pomf2.lain.la/upload.php",
            fields: [],
            fileField: "files[]",
            jpeg: jpeg
        ) else { return nil }
        guard let data = reply.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let files = json["files"] as? [[String: Any]],
              let url = files.first?["url"] as? String,
              url.hasPrefix("https://") else { return nil }
        return url
    }

    private func uploadEnvs(_ jpeg: Data) async -> String? {
        guard let reply = await multipart(
            endpoint: "https://envs.sh",
            fields: [],
            fileField: "file",
            jpeg: jpeg
        ) else { return nil }
        guard reply.hasPrefix("https://"), !reply.contains(" ") else { return nil }
        return reply
    }

    private func multipart(
        endpoint: String,
        fields: [(String, String)],
        fileField: String,
        jpeg: Data
    ) async -> String? {
        guard let url = URL(string: endpoint) else { return nil }

        let boundary = "mish-\(UUID().uuidString)"
        var body = Data()
        func field(_ name: String, _ value: String) {
            body.append(Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n".utf8))
        }
        for (name, value) in fields { field(name, value) }
        body.append(Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(fileField)\"; filename=\"cover.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".utf8))
        body.append(jpeg)
        body.append(Data("\r\n--\(boundary)--\r\n".utf8))

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 15
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")

        guard let (data, resp) = try? await URLSession.shared.upload(for: req, from: body),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let reply = String(data: data, encoding: .utf8)?
                  .trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
        return reply
    }

    // MARK: iTunes fallback
    private func itunes(artist: String, album: String, title: String) async -> String? {
        let hasAlbum = !album.isEmpty && album != "Unknown Album"
        let key = "itunes:\(artist)|\(album)|\(title)".lowercased()
        if let hit = lookup(key) { return hit.isEmpty ? nil : hit }

        var comps = URLComponents(string: "https://itunes.apple.com/search")!
        comps.queryItems = [
            .init(name: "term", value: hasAlbum ? "\(artist) \(album)" : "\(artist) \(title)"),
            .init(name: "entity", value: hasAlbum ? "album" : "song"),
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
        // remember misses for a day so we don't hammer the API
        store(key, found, expires: found.isEmpty ? Date().addingTimeInterval(86_400) : nil)
        return found.isEmpty ? nil : found
    }

    // MARK: image prep
    private static func prepare(_ image: UIImage) -> Data? {
        let side: CGFloat = 600
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format)
        let img = renderer.image { _ in
            let s = max(side / image.size.width, side / image.size.height)
            let w = image.size.width * s, h = image.size.height * s
            image.draw(in: CGRect(x: (side - w) / 2, y: (side - h) / 2, width: w, height: h))
        }
        return img.jpegData(compressionQuality: 0.82)
    }

    private static func sha256(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    // MARK: cache
    private func lookup(_ key: String) -> String? {
        guard let e = cache[key] else { return nil }
        if let exp = e.expires, exp < Date() { cache[key] = nil; return nil }
        return e.url
    }

    private func store(_ key: String, _ url: String, expires: Date?) {
        cache[key] = Entry(url: url, expires: expires)
        if cache.count > 300 {
            let oldest = cache.sorted {
                ($0.value.expires ?? .distantFuture) < ($1.value.expires ?? .distantFuture)
            }.prefix(50)
            for item in oldest { cache[item.key] = nil }
        }
        if let data = try? JSONEncoder().encode(cache) {
            UserDefaults.standard.set(data, forKey: defaultsKey)
        }
    }

    private func loadIfNeeded() {
        guard !loaded else { return }
        loaded = true
        if let data = UserDefaults.standard.data(forKey: defaultsKey),
           let saved = try? JSONDecoder().decode([String: Entry].self, from: data) {
            cache = saved.filter { ($0.value.expires ?? .distantFuture) > Date() }
        }
    }
}
