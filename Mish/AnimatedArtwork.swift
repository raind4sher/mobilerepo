import AVFoundation
import CoreMedia
import MediaPlayer
import SwiftUI
import UIKit

/// Builds the 3:4 album art used by the iOS 26 Lock Screen Now Playing view,
/// plus a short looping zoom video for it. The zoom effect lives only on the
/// lock screen; the in-app player shows a static picture and a gradient.
final class MishAnimatedArtworkStore {
    static let shared = MishAnimatedArtworkStore()

    private let previews = NSCache<NSString, UIImage>()
    private let lock = NSLock()
    private var animatedArtworks: [String: Any] = [:]

    private lazy var directory: URL = {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = caches.appendingPathComponent("MishAnimatedArtwork", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }()

    /// Stable id for one cover picture; the system uses this to notice artwork changes.
    func artworkID(for image: UIImage) -> String {
        guard let data = image.jpegData(compressionQuality: 0.4) else {
            return "mish-art-\(UInt(bitPattern: ObjectIdentifier(image).hashValue))"
        }
        var hash: UInt64 = 0xcbf29ce484222325
        for byte in data {
            hash ^= UInt64(byte)
            hash = hash &* 0x100000001b3
        }
        return "mish-art-" + String(hash, radix: 16)
    }

    /// Cached 3:4 aspect-fill crop for one artwork image.
    func previewImage(for image: UIImage, id: String) -> UIImage {
        let key = id as NSString
        if let cached = previews.object(forKey: key) {
            return cached
        }
        let cropped = Self.crop3x4(image)
        previews.setObject(cropped, forKey: key)
        return cropped
    }

    /// Aspect-fill crop of any image into a 900 x 1200 (3:4) canvas.
    nonisolated static func crop3x4(_ image: UIImage) -> UIImage {
        let target = CGSize(width: 900, height: 1200)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in
            let width = max(image.size.width, 1)
            let height = max(image.size.height, 1)
            let scale = max(target.width / width, target.height / height)
            let scaledWidth = width * scale
            let scaledHeight = height * scale
            let rect = CGRect(
                x: (target.width - scaledWidth) / 2,
                y: (target.height - scaledHeight) / 2,
                width: scaledWidth,
                height: scaledHeight
            )
            image.draw(in: rect)
        }
    }

    @available(iOS 26.0, *)
    func nowPlayingArtwork(for image: UIImage) -> MPMediaItemAnimatedArtwork? {
        guard MPNowPlayingInfoCenter.supportedAnimatedArtworkKeys.contains(
            MPNowPlayingInfoProperty3x4AnimatedArtwork
        ) else {
            return nil
        }

        let id = artworkID(for: image)
        lock.lock()
        if let cached = animatedArtworks[id] as? MPMediaItemAnimatedArtwork {
            lock.unlock()
            return cached
        }
        lock.unlock()

        let preview = previewImage(for: image, id: id)
        let art = MPMediaItemAnimatedArtwork(
            artworkID: id,
            previewImageRequestHandler: { (_: CGSize) async -> UIImage? in
                preview
            },
            videoAssetFileURLRequestHandler: { (_: CGSize) async -> URL? in
                await MishAnimatedArtworkStore.shared.videoURL(for: image, id: id)
            }
        )

        lock.lock()
        animatedArtworks[id] = art
        lock.unlock()
        return art
    }

    /// Local 3:4 looping mp4 for this artwork. Made on demand and cached.
    func videoURL(for image: UIImage, id: String) async -> URL? {
        let file = directory.appendingPathComponent("\(id).mp4")
        if FileManager.default.fileExists(atPath: file.path) {
            return file
        }

        let preview = previewImage(for: image, id: id)
        let temp = directory.appendingPathComponent("\(id)-\(UUID().uuidString).mp4")
        guard await Self.writeLoopVideo(image: preview, to: temp) else {
            return nil
        }

        do {
            if FileManager.default.fileExists(atPath: file.path) {
                try? FileManager.default.removeItem(at: temp)
                return file
            }
            try FileManager.default.moveItem(at: temp, to: file)
            return file
        } catch {
            try? FileManager.default.removeItem(at: temp)
            return FileManager.default.fileExists(atPath: file.path) ? file : nil
        }
    }

    /// Renders a short seamless zoom clip (4s, 24fps, 720x960).
    nonisolated private static func writeLoopVideo(image: UIImage, to outputURL: URL) async -> Bool {
        guard let cgImage = image.cgImage else { return false }

        let width = 720
        let height = 960
        let fps: Int32 = 24
        let frameCount = Int(fps) * 4

        guard let writer = try? AVAssetWriter(outputURL: outputURL, fileType: .mp4) else {
            return false
        }

        let settings: [String: Any] = [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: 1_500_000,
                AVVideoProfileLevelKey: AVVideoProfileLevelH264MainAutoLevel,
                AVVideoMaxKeyFrameIntervalKey: Int(fps)
            ]
        ]
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
        input.expectsMediaDataInRealTime = false

        let bufferAttributes: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferCGImageCompatibilityKey as String: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true
        ]
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: input,
            sourcePixelBufferAttributes: bufferAttributes
        )

        guard writer.canAdd(input) else { return false }
        writer.add(input)
        guard writer.startWriting() else { return false }
        writer.startSession(atSourceTime: .zero)

        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.noneSkipFirst.rawValue
            | CGBitmapInfo.byteOrder32Little.rawValue

        var wroteAllFrames = true
        for frame in 0..<frameCount {
            while !input.isReadyForMoreMediaData {
                if writer.status != .writing { break }
                try? await Task.sleep(nanoseconds: 5_000_000)
            }
            guard writer.status == .writing, let pool = adaptor.pixelBufferPool else {
                wroteAllFrames = false
                break
            }

            var pixelBuffer: CVPixelBuffer?
            guard CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pixelBuffer) == kCVReturnSuccess,
                  let buffer = pixelBuffer else {
                wroteAllFrames = false
                break
            }

            CVPixelBufferLockBaseAddress(buffer, [])
            if let base = CVPixelBufferGetBaseAddress(buffer),
               let context = CGContext(
                    data: base,
                    width: width,
                    height: height,
                    bitsPerComponent: 8,
                    bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
                    space: colorSpace,
                    bitmapInfo: bitmapInfo
               ) {
                // Smooth zoom out and back, so the loop has no visible jump.
                let progress = Double(frame) / Double(frameCount)
                let zoom = 1.0 + 0.08 * (1 - cos(2 * .pi * progress)) / 2.0
                let drawWidth = Double(width) * zoom
                let drawHeight = Double(height) * zoom
                let rect = CGRect(
                    x: (Double(width) - drawWidth) / 2,
                    y: (Double(height) - drawHeight) / 2,
                    width: drawWidth,
                    height: drawHeight
                )
                context.interpolationQuality = .high
                context.draw(cgImage, in: rect)
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])

            let time = CMTime(value: CMTimeValue(frame), timescale: fps)
            if !adaptor.append(buffer, withPresentationTime: time) {
                wroteAllFrames = false
                break
            }
        }

        input.markAsFinished()
        writer.endSession(atSourceTime: CMTime(value: CMTimeValue(frameCount), timescale: fps))
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            writer.finishWriting {
                continuation.resume()
            }
        }

        guard wroteAllFrames, writer.status == .completed else {
            try? FileManager.default.removeItem(at: outputURL)
            return false
        }
        return true
    }
}

/// In-app backdrop for the full-screen player: a static, blurred copy of the
/// album art fading into a dark gradient (Apple Music style). It does not move.
/// The zoom video is only used by the iOS 26 Lock Screen Now Playing view.
struct MishStaticArtworkBackground: View {
    let artwork: UIImage

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black

                Image(uiImage: artwork)
                    .resizable()
                    .scaledToFill()
                    .frame(width: geo.size.width, height: geo.size.height)
                    .blur(radius: 60)
                    .clipped()

                LinearGradient(
                    colors: [
                        Color.black.opacity(0.42),
                        Color.black.opacity(0.50),
                        Color.black.opacity(0.74)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .clipped()
        }
        .ignoresSafeArea()
    }
}
