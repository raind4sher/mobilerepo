import Foundation
import AVFoundation
import CoreMedia
import SwiftUI

struct ResolvedAudio {
    let title: String
    let artist: String
    let album: String
    let durationMs: Double
    let artworkURL: String?
    let fileExtension: String
    let streamURL: URL?
    let hlsInitURL: URL?
    let hlsSegmentURLs: [URL]
}

enum AudioResolveError: LocalizedError {
    case message(String)

    var errorDescription: String? {
        switch self {
        case .message(let text): return text
        }
    }
}

/// Finds audio for YouTube and SoundCloud links without any extra service.
/// YouTube: Android VR player response, best AAC (m4a) audio stream.
/// SoundCloud: public client id + resolve, then direct stream or joined HLS AAC.
enum MishAudioResolver {
    private static let browserUA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private static let ytUA = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; GB) gzip"

    static func extractLink(_ input: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: "https?://[^\\s<>\"']+") else { return nil }
        let ns = input as NSString
        guard let match = regex.firstMatch(in: input, range: NSRange(location: 0, length: ns.length)) else { return nil }
        var link = ns.substring(with: match.range)
        let trailing: Set<Character> = [".", ",", ";", ")", "]", "}", "\"", "'"]
        while let last = link.last, trailing.contains(last) { link.removeLast() }
        return link.contains("://") ? link : nil
    }

    static func resolve(_ input: String) async throws -> ResolvedAudio {
        guard let link = extractLink(input), let url = URL(string: link) else {
            throw AudioResolveError.message("Paste a YouTube or SoundCloud link.")
        }
        let host = (url.host ?? "").lowercased()
        if host == "youtu.be" || host.hasSuffix("youtube.com") || host.hasSuffix("youtube-nocookie.com") {
            return try await resolveYouTube(url)
        }
        if host.hasSuffix("soundcloud.com") {
            return try await resolveSoundCloud(url)
        }
        throw AudioResolveError.message("Only YouTube and SoundCloud links work right now.")
    }

    static func fetchArtwork(_ url: URL) async -> Data? {
        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        request.setValue(browserUA, forHTTPHeaderField: "User-Agent")
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
        return data
    }

    // MARK: - HTTP

    private static func fetchData(_ url: URL, method: String = "GET", body: Data? = nil,
                                  headers: [String: String] = [:]) async throws -> (Data, URL) {
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.httpBody = body
        request.timeoutInterval = 30
        request.setValue(browserUA, forHTTPHeaderField: "User-Agent")
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await URLSession.shared.data(for: request)
        } catch {
            throw AudioResolveError.message("Could not reach the server. Check your connection and try again.")
        }
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            throw AudioResolveError.message("The link could not be loaded (HTTP \(code)).")
        }
        return (data, response.url ?? url)
    }

    private static func firstMatch(in text: String, pattern: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let ns = text as NSString
        guard let match = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              match.numberOfRanges > 1 else { return nil }
        return ns.substring(with: match.range(at: 1))
    }

    private static func allMatches(in text: String, pattern: String) -> [String] {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        let ns = text as NSString
        return regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
            .map { ns.substring(with: $0.range) }
    }

    // MARK: - YouTube

    private static func youtubeID(_ url: URL) -> String? {
        if (url.host ?? "").lowercased() == "youtu.be" {
            let part = url.pathComponents.filter { $0 != "/" }.first
            if let part, part.count >= 6 { return part }
        }
        if let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
           let value = comps.queryItems?.first(where: { $0.name == "v" })?.value, value.count >= 6 {
            return value
        }
        let parts = url.pathComponents.filter { $0 != "/" }
        if let index = parts.firstIndex(where: { ["shorts", "embed", "live", "v"].contains($0) }),
           index + 1 < parts.count, parts[index + 1].count >= 6 {
            return parts[index + 1]
        }
        return nil
    }

    /// YouTube checks some phones with "sign in to confirm you're not a bot", so try a few apps.
    private static let ytClients: [(client: [String: Any], userAgent: String, headers: [String: String])] = [
        (
            [
                "clientName": "ANDROID_VR",
                "clientVersion": "1.62.27",
                "androidSdkVersion": 32,
                "osName": "Android",
                "osVersion": "12",
                "deviceMake": "Oculus",
                "deviceModel": "Quest 3",
                "hl": "en",
                "gl": "US",
            ],
            ytUA,
            [:]
        ),
        (
            [
                "clientName": "IOS",
                "clientVersion": "20.49.3",
                "deviceMake": "Apple",
                "deviceModel": "iPhone16,2",
                "osName": "iPhone",
                "osVersion": "18.1.0.22B83",
                "hl": "en",
                "gl": "US",
            ],
            "com.google.ios.youtube/20.49.3 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
            ["X-Youtube-Client-Name": "5", "X-Youtube-Client-Version": "20.49.3"]
        ),
        (
            [
                "clientName": "ANDROID",
                "clientVersion": "20.11.38",
                "androidSdkVersion": 35,
                "osName": "Android",
                "osVersion": "15",
                "hl": "en",
                "gl": "US",
            ],
            "com.google.android.youtube/20.11.38 (Linux; U; Android 15) gzip",
            ["X-Youtube-Client-Name": "3", "X-Youtube-Client-Version": "20.11.38"]
        ),
    ]

    private static func bestAudioURL(_ json: [String: Any]) -> String? {
        let formats = (json["streamingData"] as? [String: Any])?["adaptiveFormats"] as? [[String: Any]] ?? []
        var bestURL: String?
        var bestBitrate = -1.0
        for format in formats {
            let mime = format["mimeType"] as? String ?? ""
            guard mime.hasPrefix("audio/"), mime.contains("mp4"),
                  let stream = format["url"] as? String, !stream.isEmpty else { continue }
            let bitrate = (format["bitrate"] as? Double) ?? Double(format["bitrate"] as? Int ?? 0)
            if bitrate > bestBitrate {
                bestBitrate = bitrate
                bestURL = stream
            }
        }
        return bestURL
    }

    private static func resolveYouTube(_ url: URL) async throws -> ResolvedAudio {
        guard let id = youtubeID(url) else {
            throw AudioResolveError.message("That YouTube link has no video id.")
        }
        let endpoint = URL(string: "https://www.youtube.com/youtubei/v1/player?key=AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w")!
        var chosenJSON: [String: Any]?
        var lastReason: String?
        for client in ytClients {
            let payload: [String: Any] = [
                "videoId": id,
                "context": ["client": client.client],
                "contentCheckOk": true,
                "racyCheckOk": true,
            ]
            guard let body = try? JSONSerialization.data(withJSONObject: payload) else { continue }
            var headers = ["Content-Type": "application/json", "User-Agent": client.userAgent]
            for (key, value) in client.headers { headers[key] = value }
            guard let (data, _) = try? await fetchData(endpoint, method: "POST", body: body, headers: headers),
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { continue }
            let status = (json["playabilityStatus"] as? [String: Any])?["status"] as? String ?? ""
            if status == "OK" {
                if bestAudioURL(json) != nil {
                    chosenJSON = json
                    break
                }
                lastReason = "No downloadable audio for this video."
            } else {
                let reason = (((json["playabilityStatus"] as? [String: Any])?["reason"] as? String) ?? "")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !reason.isEmpty { lastReason = reason }
            }
        }
        guard let json = chosenJSON, let streamString = bestAudioURL(json),
              let streamURL = URL(string: streamString) else {
            let reason = lastReason ?? ""
            let lower = reason.lowercased()
            if lower.contains("sign in") || lower.contains("bot") {
                throw AudioResolveError.message("YouTube wants a sign-in check for this phone right now. Try again in a bit, or use another link.")
            }
            throw AudioResolveError.message(reason.isEmpty ? "YouTube will not play this video." : reason)
        }
        let details = json["videoDetails"] as? [String: Any]
        let rawTitle = (details?["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let rawArtist = (details?["author"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let length = (details?["lengthSeconds"] as? String).flatMap { Double($0) } ?? 0
        var artwork = "https://i.ytimg.com/vi/\(id)/hqdefault.jpg"
        if let thumbs = (details?["thumbnail"] as? [String: Any])?["thumbnails"] as? [[String: Any]] {
            var width = -1
            for thumb in thumbs {
                let w = (thumb["width"] as? Int) ?? (thumb["width"] as? Double).map { Int($0) } ?? 0
                if w >= width, let candidate = thumb["url"] as? String, !candidate.isEmpty {
                    width = w
                    artwork = candidate
                }
            }
        }
        return ResolvedAudio(
            title: rawTitle.isEmpty ? "YouTube audio" : rawTitle,
            artist: rawArtist.isEmpty ? "Unknown Artist" : rawArtist,
            album: "YouTube",
            durationMs: length * 1000,
            artworkURL: artwork,
            fileExtension: "m4a",
            streamURL: streamURL,
            hlsInitURL: nil,
            hlsSegmentURLs: []
        )
    }

    // MARK: - SoundCloud

    private static func resolveSoundCloud(_ url: URL) async throws -> ResolvedAudio {
        let (pageData, finalURL) = try await fetchData(url)
        let html = String(data: pageData, encoding: .utf8) ?? ""
        let clientPattern = "client_id[=:\"]+\"?([A-Za-z0-9]{20,})"
        var clientID = firstMatch(in: html, pattern: clientPattern)
        if clientID == nil {
            let assets = allMatches(in: html, pattern: "https://a-v2\\.sndcdn\\.com/assets/[^\"']+\\.js")
            for asset in Array(assets.prefix(12)) {
                guard let assetURL = URL(string: asset) else { continue }
                if let (jsData, _) = try? await fetchData(assetURL),
                   let js = String(data: jsData, encoding: .utf8),
                   let found = firstMatch(in: js, pattern: clientPattern) {
                    clientID = found
                    break
                }
            }
        }
        guard let cid = clientID else {
            throw AudioResolveError.message("Could not read SoundCloud right now. Try again.")
        }
        var resolveComps = URLComponents(string: "https://api-v2.soundcloud.com/resolve")!
        resolveComps.queryItems = [
            URLQueryItem(name: "url", value: finalURL.absoluteString),
            URLQueryItem(name: "client_id", value: cid),
        ]
        guard let resolveURL = resolveComps.url else {
            throw AudioResolveError.message("That SoundCloud track could not be found.")
        }
        let resolveData: Data
        do {
            (resolveData, _) = try await fetchData(resolveURL)
        } catch {
            throw AudioResolveError.message("That SoundCloud track could not be found.")
        }
        guard let json = try? JSONSerialization.jsonObject(with: resolveData) as? [String: Any] else {
            throw AudioResolveError.message("That SoundCloud track could not be found.")
        }
        let kind = json["kind"] as? String ?? ""
        if kind != "track" {
            throw AudioResolveError.message("Paste one SoundCloud song link, not a playlist.")
        }
        let title = ((json["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? "SoundCloud audio"
        let artist = (((json["user"] as? [String: Any])?["username"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? "Unknown Artist"
        let duration = (json["duration"] as? Double)
            ?? Double(json["duration"] as? Int ?? 0)
        let art = soundCloudArtwork(json["artwork_url"] as? String)
            ?? soundCloudArtwork((json["user"] as? [String: Any])?["artwork_url"] as? String)
        let transcodings = ((json["media"] as? [String: Any])?["transcodings"] as? [[String: Any]]) ?? []
        var progressive: [[String: Any]] = []
        var hlsSq: [[String: Any]] = []
        var hlsLq: [[String: Any]] = []
        var hlsOther: [[String: Any]] = []
        var encrypted = false
        for item in transcodings {
            guard let format = item["format"] as? [String: Any] else { continue }
            let proto = format["protocol"] as? String ?? ""
            let mime = format["mime_type"] as? String ?? ""
            if proto.contains("encrypted") {
                encrypted = true
                continue
            }
            if proto == "progressive" {
                progressive.append(item)
            } else if proto == "hls" && mime.hasPrefix("audio/mp4") {
                if (item["quality"] as? String) == "sq" { hlsSq.append(item) } else { hlsLq.append(item) }
            } else if proto == "hls" && (mime.contains("mpeg") || mime.contains("mp3")) {
                hlsOther.append(item)
            }
        }
        let candidates = progressive + hlsSq + hlsLq + hlsOther
        if candidates.isEmpty {
            let policy = json["policy"] as? String ?? ""
            if encrypted {
                throw AudioResolveError.message("This SoundCloud track is protected and cannot be downloaded.")
            }
            if policy == "BLOCK" || policy == "SNIP" {
                throw AudioResolveError.message("This SoundCloud track is blocked or not available to download in your region.")
            }
            throw AudioResolveError.message("This SoundCloud track has no downloadable audio.")
        }
        let trackAuth = json["track_authorization"] as? String
        var chosen: [String: Any]?
        var streamURL: URL?
        for item in candidates {
            guard let raw = item["url"] as? String, var comps = URLComponents(string: raw) else { continue }
            var items = [URLQueryItem(name: "client_id", value: cid)]
            if let auth = trackAuth, !auth.isEmpty {
                items.append(URLQueryItem(name: "track_authorization", value: auth))
            }
            comps.queryItems = items
            guard let infoURL = comps.url,
                  let (infoData, _) = try? await fetchData(infoURL),
                  let info = try? JSONSerialization.jsonObject(with: infoData) as? [String: Any],
                  let streamString = info["url"] as? String,
                  let url = URL(string: streamString) else { continue }
            chosen = item
            streamURL = url
            break
        }
        guard let chosenItem = chosen, let finalStreamURL = streamURL else {
            throw AudioResolveError.message("This SoundCloud track cannot be streamed right now. Try another track.")
        }
        let chosenFormat = chosenItem["format"] as? [String: Any]
        let protocolKind = chosenFormat?["protocol"] as? String ?? ""
        let mime = chosenFormat?["mime_type"] as? String ?? ""
        let ext = (mime.contains("mpeg") || mime.contains("mp3")) ? "mp3" : "m4a"
        if protocolKind == "progressive" {
            return ResolvedAudio(
                title: title, artist: artist, album: "SoundCloud", durationMs: duration,
                artworkURL: art, fileExtension: ext, streamURL: finalStreamURL,
                hlsInitURL: nil, hlsSegmentURLs: []
            )
        }
        let playlistData: Data
        do {
            (playlistData, _) = try await fetchData(finalStreamURL)
        } catch {
            throw AudioResolveError.message("This SoundCloud track cannot be streamed right now. Try another track.")
        }
        let playlist = String(data: playlistData, encoding: .utf8) ?? ""
        var initURL: URL?
        if let initString = firstMatch(in: playlist, pattern: "#EXT-X-MAP:URI=\"([^\"]+)\"") {
            initURL = URL(string: initString, relativeTo: finalStreamURL)?.absoluteURL
        }
        var segments: [URL] = []
        for line in playlist.split(whereSeparator: { $0 == "\n" || $0 == "\r" }) {
            let lineText = line.trimmingCharacters(in: .whitespaces)
            if lineText.isEmpty || lineText.hasPrefix("#") { continue }
            if let segment = URL(string: lineText, relativeTo: finalStreamURL)?.absoluteURL {
                segments.append(segment)
            }
        }
        guard !segments.isEmpty else {
            throw AudioResolveError.message("This SoundCloud track cannot be streamed right now. Try another track.")
        }
        return ResolvedAudio(
            title: title, artist: artist, album: "SoundCloud", durationMs: duration,
            artworkURL: art, fileExtension: ext, streamURL: nil,
            hlsInitURL: initURL, hlsSegmentURLs: segments
        )
    }

    /// SoundCloud serves 500x500 art at -t500x500; -t500 gives a 404.
    private static func soundCloudArtwork(_ raw: String?) -> String? {
        guard let raw = raw, raw.hasPrefix("http") else { return nil }
        guard let regex = try? NSRegularExpression(
            pattern: "-(?:large|badge|small|tiny|crop|original)(\\.(?:jpe?g|png))",
            options: [.caseInsensitive]) else { return raw }
        let range = NSRange(location: 0, length: (raw as NSString).length)
        return regex.stringByReplacingMatches(in: raw, range: range, withTemplate: "-t500x500$1")
    }
}

// MARK: - Downloads

enum DownloadState: Equatable {
    case waiting, resolving, downloading, done, failed
}

struct DownloadItem: Identifiable, Equatable {
    let id = UUID()
    let link: String
    var title: String = ""
    var artist: String = ""
    var state: DownloadState = .waiting
    var progress: Double = 0
    var error: String? = nil
}

@MainActor
final class DownloadCenter: ObservableObject {
    @Published var items: [DownloadItem] = []

    func enqueue(_ raw: String, refresh: @escaping () -> Void) -> Bool {
        guard let link = MishAudioResolver.extractLink(raw) else { return false }
        let item = DownloadItem(link: link)
        items.append(item)
        let id = item.id
        Task { await run(id: id, link: link, refresh: refresh) }
        return true
    }

    func dismiss(_ id: UUID) {
        items.removeAll { $0.id == id && ($0.state == .done || $0.state == .failed) }
    }

    func clearFinished() {
        items.removeAll { $0.state == .done || $0.state == .failed }
    }

    private func update(_ id: UUID, _ change: (inout DownloadItem) -> Void) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        change(&items[index])
    }

    private func run(id: UUID, link: String, refresh: @escaping () -> Void) async {
        update(id) { $0.state = .resolving }
        let resolved: ResolvedAudio
        do {
            resolved = try await MishAudioResolver.resolve(link)
        } catch {
            let message = error.localizedDescription
            update(id) {
                $0.state = .failed
                $0.error = message
            }
            return
        }
        update(id) {
            $0.state = .downloading
            $0.title = resolved.title
            $0.artist = resolved.artist
            $0.progress = 0
        }
        do {
            let fileURL = try await downloadFile(resolved: resolved, id: id)
            var artwork: Data?
            if let art = resolved.artworkURL, let artURL = URL(string: art) {
                artwork = await MishAudioResolver.fetchArtwork(artURL)
                if artwork == nil, art.contains("-t500x500"),
                   let fallback = URL(string: art.replacingOccurrences(of: "-t500x500", with: "-large")) {
                    artwork = await MishAudioResolver.fetchArtwork(fallback)
                }
            }
            await embedMetadata(fileURL: fileURL, resolved: resolved, artwork: artwork)
            update(id) {
                $0.state = .done
                $0.progress = 1
            }
            refresh()
        } catch {
            let message = error.localizedDescription
            update(id) {
                $0.state = .failed
                $0.error = message
            }
        }
    }

    private func downloadFile(resolved: ResolvedAudio, id: UUID) async throws -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = docs.appendingPathComponent("Downloads", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var base = Self.safeName("\(resolved.artist) - \(resolved.title)")
        if base.isEmpty { base = "mish-download" }
        var target = dir.appendingPathComponent("\(base).\(resolved.fileExtension)")
        var n = 2
        while FileManager.default.fileExists(atPath: target.path) {
            target = dir.appendingPathComponent("\(base) (\(n)).\(resolved.fileExtension)")
            n += 1
        }
        let temp = dir.appendingPathComponent("tmp-\(id.uuidString).\(resolved.fileExtension)")
        try? FileManager.default.removeItem(at: temp)
        FileManager.default.createFile(atPath: temp.path, contents: nil)
        let handle = try FileHandle(forWritingTo: temp)
        do {
            if let streamURL = resolved.streamURL {
                let (data, _) = try await URLSession.shared.data(from: streamURL)
                if data.isEmpty { throw AudioResolveError.message("The download came back empty.") }
                try handle.write(contentsOf: data)
            } else {
                let total = Double(resolved.hlsSegmentURLs.count + (resolved.hlsInitURL == nil ? 0 : 1))
                var done = 0.0
                if let initURL = resolved.hlsInitURL {
                    let (data, _) = try await URLSession.shared.data(from: initURL)
                    try handle.write(contentsOf: data)
                    done += 1
                    let fraction = total > 0 ? done / total : 0
                    update(id) { $0.progress = fraction }
                }
                for segment in resolved.hlsSegmentURLs {
                    try Task.checkCancellation()
                    let (data, _) = try await URLSession.shared.data(from: segment)
                    try handle.write(contentsOf: data)
                    done += 1
                    let fraction = total > 0 ? done / total : 0
                    update(id) { $0.progress = fraction }
                }
            }
            try handle.close()
        } catch {
            try? handle.close()
            try? FileManager.default.removeItem(at: temp)
            throw error
        }
        try? FileManager.default.removeItem(at: target)
        try FileManager.default.moveItem(at: temp, to: target)
        return target
    }

    /// Writes title, artist, album and cover into the m4a so Mish and other apps read them.
    private func embedMetadata(fileURL: URL, resolved: ResolvedAudio, artwork: Data?) async {
        guard resolved.fileExtension == "m4a" else { return }
        let asset = AVURLAsset(url: fileURL)
        var metadata: [AVMetadataItem] = []
        func textItem(_ identifier: AVMetadataIdentifier, _ value: String) -> AVMetadataItem {
            let item = AVMutableMetadataItem()
            item.identifier = identifier
            item.value = value as NSString
            item.extendedLanguageTag = "und"
            return item
        }
        if !resolved.title.isEmpty { metadata.append(textItem(.commonIdentifierTitle, resolved.title)) }
        if !resolved.artist.isEmpty { metadata.append(textItem(.commonIdentifierArtist, resolved.artist)) }
        if !resolved.album.isEmpty { metadata.append(textItem(.commonIdentifierAlbumName, resolved.album)) }
        if let artwork {
            let art = AVMutableMetadataItem()
            art.identifier = .commonIdentifierArtwork
            art.value = artwork as NSData
            art.dataType = kCMMetadataBaseDataType_JPEG as String
            art.extendedLanguageTag = "und"
            metadata.append(art)
        }
        guard let export = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetPassthrough) else { return }
        let out = fileURL.deletingLastPathComponent().appendingPathComponent("tag-\(UUID().uuidString).m4a")
        try? FileManager.default.removeItem(at: out)
        export.outputURL = out
        export.outputFileType = .m4a
        export.metadata = metadata
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            export.exportAsynchronously {
                continuation.resume()
            }
        }
        guard export.status == .completed else {
            try? FileManager.default.removeItem(at: out)
            return
        }
        do {
            _ = try FileManager.default.replaceItemAt(fileURL, withItemAt: out)
        } catch {
            try? FileManager.default.removeItem(at: out)
        }
    }

    private static func safeName(_ raw: String) -> String {
        let bad = CharacterSet(charactersIn: "\\/:*?\"<>|\n\r\t")
        let cleaned = raw.components(separatedBy: bad).joined(separator: " ")
            .split(whereSeparator: { $0 == " " }).joined(separator: " ")
            .trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        return String(cleaned.prefix(80))
    }
}

// MARK: - Download view

struct DownloadView: View {
    @ObservedObject var center: DownloadCenter
    @EnvironmentObject var player: PlayerModel
    @Environment(\.dismiss) private var dismiss
    @State private var link = ""
    @State private var hint: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text("Paste a YouTube or SoundCloud song link. Mish saves the song on your phone and adds it to your library.")
                        .font(.system(size: 12))
                        .foregroundColor(.mishDim)

                    TextField("YouTube or SoundCloud link", text: $link)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                        .foregroundColor(.white)
                        .padding(12)
                        .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))

                    Button {
                        if center.enqueue(link, refresh: { player.rescanLibrary() }) {
                            link = ""
                            hint = nil
                        } else {
                            hint = "Paste a YouTube or SoundCloud link first."
                        }
                    } label: {
                        Text("Download")
                            .font(.system(size: 14, weight: .semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(Capsule().fill(Color.mishGreen))
                            .foregroundColor(Color(hex: 0x101410))
                    }
                    .disabled(link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .opacity(link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0.45 : 1)

                    if let hint {
                        Text(hint)
                            .font(.system(size: 12))
                            .foregroundColor(.red)
                    }

                    if !center.items.isEmpty {
                        HStack {
                            Text("DOWNLOADS")
                                .font(.system(size: 11, weight: .heavy))
                                .tracking(1.4)
                                .foregroundColor(.mishGreen)
                            Spacer()
                            if center.items.contains(where: { $0.state == .done || $0.state == .failed }) {
                                Button("Clear done") { center.clearFinished() }
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundColor(.white.opacity(0.7))
                            }
                        }
                        ForEach(Array(center.items.reversed())) { item in
                            downloadRow(item)
                        }
                    }

                    Text("YouTube and SoundCloud send AAC audio. Mish saves the best stream as an m4a file, so it plays offline and stays in your library.")
                        .font(.system(size: 11))
                        .foregroundColor(.mishDim)
                }
                .padding(20)
            }
            .background(Color(hex: 0x0D0D11).ignoresSafeArea())
            .navigationTitle("Download audio")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
            .preferredColorScheme(.dark)
        }
    }

    @ViewBuilder
    private func downloadRow(_ item: DownloadItem) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.title.isEmpty ? item.link : item.title)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Text(statusText(item))
                        .font(.system(size: 11))
                        .foregroundColor(item.state == .failed ? .red : .mishDim)
                }
                Spacer()
                if item.state == .done || item.state == .failed {
                    Button("Dismiss") { center.dismiss(item.id) }
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(.mishGreen)
                }
            }
            if item.state == .downloading {
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.white.opacity(0.12))
                        Capsule()
                            .fill(Color.mishGreen)
                            .frame(width: max(2, geo.size.width * CGFloat(min(max(item.progress, 0), 1))))
                    }
                }
                .frame(height: 4)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14))
    }

    private func statusText(_ item: DownloadItem) -> String {
        switch item.state {
        case .waiting: return "Waiting…"
        case .resolving: return "Finding the song…"
        case .downloading: return "Downloading \(Int(item.progress * 100))%"
        case .done: return "Saved to your library"
        case .failed: return item.error ?? "Download failed."
        }
    }
}
