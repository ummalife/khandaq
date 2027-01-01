// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreGraphics
import Foundation
import ImageIO
import UIKit

/// KHANDAQ (task 14, docs/LARGE-FILES.md): the rules of files up to 2 GB that every client keeps the same, as Android
/// (LargeFileRules) and the desktop (Air::LargeFiles) have them: what a size may do, the words of a time left, the
/// speed, the notice for old members, the requests for missing chunks and the question before a long send. The packet
/// of a v2 offer is objcTox's (OCTLargeFileRules). AntidoteTests runs them against
/// tools/large-files/large_file_vectors.json.
enum LargeFileRules {
    static let capBytes = Int64(kOCTLargeFileCapBytes)
    static let v1GroupCapBytes = Int64(kOCTLargeFileV1GroupCapBytes)
    static let chunkPayload = Int64(kOCTLargeFileChunkPayload)
    static let noticeHoldMs: Int64 = 10_000
    static let nackRequests = 24
    static let nackWindowMs: Int64 = 600_000
    static let nackIndices = 256
    static let rateAlpha = 0.3
    static let etaAfterSeconds: Int64 = 3
    static let spaceMarginMinBytes: Int64 = 100_000_000
    /// KHANDAQ (task 24, D2, section 3): a send to a group that takes longer than this asks first, with its time.
    static let longSendAskSeconds: Int64 = 15 * 60
    /// The pace of the group's files of a sender: all of them at 512 KiB/s, a packet once a member, and 64 KiB/s for what
    /// goes over relays, a packet once (objcTox kOCTNgcUploadBytesPerSecond, kOCTNgcRelayedUploadBytesPerSecond).
    static let paceBytesPerSecond: Int64 = 524_288
    static let relayPaceBytesPerSecond: Int64 = 65_536

    /// What becomes of a file of a size (vectors verdicts).
    enum Verdict: Equatable {
        case empty
        case tooLarge
        /// To a person: it goes.
        case send
        /// To a group, as every client takes it.
        case v1
        /// To a group, as the v2 offer with the notice for old members.
        case v2
    }

    static func personVerdict(_ sizeBytes: Int64) -> Verdict {
        if sizeBytes <= 0 {
            return .empty
        }
        return sizeBytes > capBytes ? .tooLarge : .send
    }

    static func groupVerdict(_ sizeBytes: Int64) -> Verdict {
        if sizeBytes <= 0 {
            return .empty
        }
        if sizeBytes > capBytes {
            return .tooLarge
        }
        return sizeBytes <= v1GroupCapBytes ? .v1 : .v2
    }

    /// The chunks of a group file: 58,116 for 2 GiB.
    static func chunks(_ sizeBytes: Int64) -> Int64 {
        return (max(0, sizeBytes) + chunkPayload - 1) / chunkPayload
    }

    /// The free space a file needs before it is accepted or copied: its size and max(5 %, 100 MB).
    static func freeSpaceNeeded(_ sizeBytes: Int64) -> Int64 {
        return sizeBytes + max(sizeBytes * 5 / 100, spaceMarginMinBytes)
    }

    /// Whether `freeBytes` (nil: not known) leaves room for a file of `sizeBytes`: an unknown room does.
    static func hasRoom(_ sizeBytes: Int64, freeBytes: Int64?) -> Bool {
        guard sizeBytes > 0, let freeBytes = freeBytes else {
            return true
        }
        return freeBytes >= freeSpaceNeeded(sizeBytes)
    }

    /// Percent done: the floor, and never 100 before the last byte.
    static func percent(done doneBytes: Int64, of sizeBytes: Int64) -> Int {
        if sizeBytes <= 0 {
            return 0
        }
        if doneBytes >= sizeBytes {
            return 100
        }
        return Int(min(99, max(0, doneBytes) * 100 / sizeBytes))
    }

    /// The words of a time left (vectors etaWords): 45 s or less is less than a minute; otherwise whole minutes,
    /// rounded half up, under an hour; hours and minutes under a day; then more than a day.
    struct EtaWords: Equatable {
        enum Kind: Equatable {
            case lessThanMinute
            case minutes
            case hoursMinutes
            case moreThanDay
        }

        var kind: Kind = .lessThanMinute
        var hours: Int64 = 0
        var minutes: Int64 = 0
    }

    static func etaWords(_ seconds: Int64) -> EtaWords {
        var words = EtaWords()
        if seconds <= 45 {
            return words
        }
        let minutes = (seconds + 30) / 60
        if minutes < 60 {
            words.kind = .minutes
            words.minutes = max(1, minutes)
        }
        else if minutes < 24 * 60 {
            words.kind = .hoursMinutes
            words.hours = minutes / 60
            words.minutes = minutes % 60
        }
        else {
            words.kind = .moreThanDay
        }
        return words
    }

    /// Seconds left, or nil while there are none to show: the first 3 s of a pass, and a speed of 0.
    static func etaSeconds(size sizeBytes: Int64, done doneBytes: Int64, bytesPerSecond: Double,
                           elapsedSeconds: Int64) -> Int64? {
        if elapsedSeconds < etaAfterSeconds || bytesPerSecond <= 0 {
            return nil
        }
        return Int64((Double(max(0, sizeBytes - doneBytes)) / bytesPerSecond).rounded(.up))
    }

    /// KHANDAQ (MED-16, section 5): a transfer here stops when the app is suspended; above this time left a file of
    /// ours says "Keep Khandaq open until the file is sent".
    static let keepOpenOverSeconds: Int64 = 300

    /// Whether a file of ours, to a person or a group, says "Keep Khandaq open until the file is sent": while it moves
    /// and its time left (`etaSeconds`, nil while there is none) is over 300 s; paused, ended or cancelled it does not.
    static func saysKeepOpen(moving: Bool, etaSeconds: Int64?) -> Bool {
        guard moving, let seconds = etaSeconds else {
            return false
        }
        return seconds > keepOpenOverSeconds
    }

    /// The speed of a transfer: an exponential average of samples a second apart, the first taken as it is; a second
    /// with nothing is a sample of 0. One meter a pass: a resume starts a new one.
    struct RateMeter {
        private var speed: Double = -1

        /// The speed after the bytes of one more second.
        @discardableResult
        mutating func sample(_ bytesThisSecond: Int64) -> Double {
            let bytes = Double(bytesThisSecond)
            speed = speed < 0 ? bytes : LargeFileRules.rateAlpha * bytes + (1 - LargeFileRules.rateAlpha) * speed
            return speed
        }

        /// The speed so far, 0 before the first sample.
        var rate: Double {
            return max(0, speed)
        }
    }

    /// When a group text whose hash a v2 BEGIN named is shown: nil when it is hidden (its BEGIN came before it, or
    /// within 10 s after it), otherwise 10 s after it came. `beginAtMs` is nil while no BEGIN came.
    static func noticeShownAt(textAtMs: Int64, beginAtMs: Int64?) -> Int64? {
        if let beginAtMs = beginAtMs, beginAtMs <= textAtMs + noticeHoldMs {
            return nil
        }
        return textAtMs + noticeHoldMs
    }

    /// The REQUESTs one receiver sends for one file: at most 24 in a window of 10 minutes that starts again at each
    /// progress, a missing chunk that came.
    struct NackWindow {
        private var sent: [Int64] = []
        private var windowStartMs: Int64 = 0

        mutating func progress(atMs: Int64) {
            windowStartMs = atMs
            sent.removeAll()
        }

        /// Whether a REQUEST may go now; one that may is counted.
        mutating func request(atMs: Int64) -> Bool {
            sent.removeAll { $0 < windowStartMs || $0 <= atMs - LargeFileRules.nackWindowMs }
            if sent.count >= LargeFileRules.nackRequests {
                return false
            }
            sent.append(atMs)
            return true
        }
    }

    /// The speed and the time left of one file under way, as its entry shows them (section 6; Android TransferRates, the
    /// desktop's Air::LargeFiles::TransferPass). One pass from the first bytes seen moving until the file stops: a resume
    /// starts a new one, as does a fall of its bytes. The bytes between two looks count evenly for each whole second
    /// between them, so a second with nothing is a sample of 0. The time left shows from 3 s into the pass, while the
    /// speed is 1 kB/s or more.
    struct TransferPass {
        /// The seconds of one gap counted at most: 30 samples of 0 leave 0.002 % of a speed.
        static let mostSamplesAtOnce: Int64 = 30
        /// A speed under 1 kB/s is as good as 0 for the time left.
        static let stillBytesPerSecond = 1000.0

        struct Figures: Equatable {
            /// Bytes a second, 0 before the first second of a pass.
            var bytesPerSecond = 0.0
            /// Seconds left, nil while there is none to show.
            var etaSeconds: Int64?
        }

        private var started = false
        private var startMs: Int64 = 0
        private var seenAtMs: Int64 = 0
        private var seenBytes: Int64 = 0
        private var meter = RateMeter()

        /// The file stands at `done` of `size` bytes at `nowMs` (a steady clock), moving.
        mutating func moving(nowMs: Int64, done: Int64, size: Int64) -> Figures {
            if !started || done < seenBytes || nowMs < seenAtMs {
                started = true
                startMs = nowMs
                seenAtMs = nowMs
                seenBytes = done
                meter = RateMeter()
            }
            let gapMs = nowMs - seenAtMs
            let seconds = gapMs / 1000
            if seconds >= 1 {
                let perSecond = Int64((Double(done - seenBytes) * 1000 / Double(gapMs)).rounded())
                for _ in 0 ..< min(seconds, Self.mostSamplesAtOnce) {
                    meter.sample(perSecond)
                }
                seenAtMs = nowMs
                seenBytes = done
            }
            var figures = Figures()
            figures.bytesPerSecond = meter.rate
            if figures.bytesPerSecond >= Self.stillBytesPerSecond {
                figures.etaSeconds = LargeFileRules.etaSeconds(size: size, done: done,
                                                               bytesPerSecond: figures.bytesPerSecond,
                                                               elapsedSeconds: (nowMs - startMs) / 1000)
            }
            return figures
        }

        /// It stopped: its next bytes start a new pass.
        mutating func stopped() {
            started = false
        }
    }

    /// When the entry of a file under way is drawn again (section 6; Android EntryRefresh, the desktop's
    /// Air::LargeFiles::EntryRedraw). The bytes its transfer reports draw it at most twice a second; while none come, it is
    /// drawn once a second, and only while it is on screen, so its speed falls and its time left goes; one back on screen
    /// is drawn at once. Nothing runs for a file that does not move.
    struct EntryRedraw {
        static let bytesEveryMs: Int64 = 500
        static let stillEveryMs: Int64 = 1000

        private var drawnMs: Int64 = -1
        private var moves = false
        private var shownNow = false

        /// Its transfer says bytes came at `nowMs` (a steady clock): whether it is drawn now.
        func bytesCame(nowMs: Int64) -> Bool {
            return drawnMs < 0 || nowMs - drawnMs >= Self.bytesEveryMs || nowMs < drawnMs
        }

        /// It was drawn at `nowMs`, its file moving or not.
        mutating func drawn(nowMs: Int64, moving: Bool) {
            drawnMs = nowMs
            moves = moving
        }

        /// It came on screen, or went off it: whether it is drawn now, back on screen and moving.
        mutating func onScreen(_ shown: Bool) -> Bool {
            let back = shown && !shownNow && moves
            shownNow = shown
            return back
        }

        /// Whether its clock of a second runs: its file moves and it is on screen.
        var ticks: Bool {
            return moves && shownNow
        }

        /// Its clock at `nowMs`: whether it is drawn now, nothing having drawn it for a second.
        func tick(nowMs: Int64) -> Bool {
            return ticks && (nowMs - drawnMs >= Self.stillEveryMs || nowMs < drawnMs)
        }
    }

    /// KHANDAQ (task 14, part 2, section 3): whether this device sends a group file over 200 MiB, as v2. On since
    /// 1.4.42 (MED-16, section 8): every client takes v2 since release 0.2.102, and an older one shows the notice that
    /// comes with it. Android LargeFileRules.GROUP_V2_SEND is on too; the desktop's Air::LargeFiles::groupV2Send stays
    /// off until its own next release.
    static let groupV2Send = true

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): whether the caption of a group file of ours, and the line of
    /// a forward of it, go in the fields of the file's BEGIN where rule 7 decides for the file as its first BEGIN goes
    /// (DESIGN-ngc-signed-history-sync.md section 12 rule 7). Off until the readers of iOS and the desktop are in the
    /// stores, as Android GroupCaptionFields.SEND; off, a caption goes there as before.
    static let groupCaptionFieldsSend = false

    /// The cap of a group file this device sends: the one cap while v2 sending is on, the cap of v1 while it is off.
    static func groupSendCapBytes(v2Send: Bool = groupV2Send) -> Int64 {
        return v2Send ? capBytes : v1GroupCapBytes
    }

    /// What a send to a group asks first (section 3; the desktop's Air::LargeFiles::longSendPlan): the bytes of the files
    /// that go, the largest of them, and whether every one fits a personal chat. A file over the group's cap, or of no
    /// size, is refused by the send itself, and neither asks nor counts.
    struct LongSendPlan: Equatable {
        var files = 0
        var bytes: Int64 = 0
        var largestBytes: Int64 = 0
        var fitsPersonal = true

        /// KHANDAQ (task 24, D2): whether the send asks first, to `members` (at least one), over a relay to one of them
        /// or not: when it takes more than 15 minutes, whatever the size of its files; a send of nothing never asks.
        func asks(members: Int, relayed: Bool) -> Bool {
            return files > 0 && LargeFileRules.longSendAsks(seconds: seconds(members: members, relayed: relayed))
        }

        /// The seconds it takes at the pace of the sender (longSendSeconds).
        func seconds(members: Int, relayed: Bool) -> Int64 {
            return LargeFileRules.longSendSeconds(size: bytes, members: members, relayed: relayed)
        }
    }

    static func longSendPlan(sizes: [Int64], groupCapBytes: Int64, personCapBytes: Int64 = capBytes) -> LongSendPlan {
        var plan = LongSendPlan()
        for size in sizes where size > 0 && size <= groupCapBytes {
            plan.files += 1
            plan.bytes += size
            plan.largestBytes = max(plan.largestBytes, size)
            if size > personCapBytes {
                plan.fitsPersonal = false
            }
        }
        return plan
    }

    /// KHANDAQ (task 24, D2, section 3): whether a send to a group that takes `seconds` at the pace of the sender asks
    /// first: when it takes more than 15 minutes.
    static func longSendAsks(seconds: Int64) -> Bool {
        return seconds > longSendAskSeconds
    }

    /// The seconds a send to a group of `sizeBytes` in all takes at the pace of the sender: its packets once a member,
    /// to `members` (at least 1), and once over the relays when one of them is reached over a relay. An estimate.
    static func longSendSeconds(size sizeBytes: Int64, members: Int, relayed: Bool) -> Int64 {
        let size = max(0, sizeBytes)
        var seconds = (size * Int64(max(1, members)) + paceBytesPerSecond - 1) / paceBytesPerSecond
        if relayed {
            seconds = max(seconds, (size + relayPaceBytesPerSecond - 1) / relayPaceBytesPerSecond)
        }
        return seconds
    }
}

/// KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a file of theirs before its bytes are here, and why one stopped.
extension LargeFileRules {
    /// What a file of theirs is before its bytes are here, by its name (vectors: fileKind).
    enum TheirFileKind: Equatable {
        case photo
        case video
        case file
    }

    static let photoNames: Set<String> = ["jpg", "jpeg", "png", "gif", "webp", "heic", "heif", avif]
    static let videoNames: Set<String> = ["mp4", "mov", "m4v", "3gp", "3gpp", "webm", "mkv", "avi"]

    /// KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF is a photo only where it can be decoded, iOS 16 and later
    /// (ImageIO reads it there); iOS 15 shows it as a file with its name, before and after its bytes, never as a box that
    /// stays empty.
    static let avif = "avif"

    static var decodesAVIF: Bool {
        if #available(iOS 16.0, *) {
            return true
        }
        return false
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG is a file on every client, before and after its bytes:
    /// the system draws no picture from such a file (UIImage), and a tap opens it in QuickLook. One by these names, in
    /// any case, or by its type, public.svg-image (ChatFileMediaLoader.isDrawnImage).
    static let svgNames: Set<String> = ["svg", "svgz"]

    /// By the letters after the last dot of the name, in any case; a name without a dot, or of a dot alone before
    /// them, is a file.
    static func kindBeforeBytes(of name: String?) -> TheirFileKind {
        kindBeforeBytes(of: name, decodesAVIF: decodesAVIF)
    }

    /// As `kindBeforeBytes(of:)` on a device that decodes AVIF (`decodesAVIF`) or not.
    static func kindBeforeBytes(of name: String?, decodesAVIF: Bool) -> TheirFileKind {
        let trimmed = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard let dot = trimmed.lastIndex(of: "."), dot != trimmed.startIndex else {
            return .file
        }
        let ext = trimmed[trimmed.index(after: dot)...].lowercased()
        if photoNames.contains(ext) {
            return (ext == avif && !decodesAVIF) ? .file : .photo
        }
        return videoNames.contains(ext) ? .video : .file
    }

    /// The box of a photo or a video whose shape is not known yet, width by height; nil for a file.
    static func boxBeforeShape(of kind: TheirFileKind) -> CGSize? {
        switch kind {
            case .photo:
                return CGSize(width: 4, height: 3)
            case .video:
                return CGSize(width: 16, height: 9)
            case .file:
                return nil
        }
    }

    /// Why a file of theirs stopped coming, by the first that holds (vectors: stoppedNote).
    enum StoppedNote: Equatable {
        /// The person stopped it here, or declined it.
        case byYou
        /// It was under way when the app was closed.
        case appClosed
        /// Its sender is offline now.
        case senderOffline
        /// Nothing came from its sender for a minute.
        case silence
    }

    static func stoppedNote(byYou: Bool, appClosed: Bool, senderOnline: Bool) -> StoppedNote {
        if byYou {
            return .byYou
        }
        if appClosed {
            return .appClosed
        }
        return senderOnline ? .silence : .senderOffline
    }

    /// The words of a note; `sender` is the sender as this device names them. KHANDAQ (GRP-29,
    /// DESIGN-ngc-signed-history-sync.md section 13, rule 5): nil for a file of a group's history whose author nobody
    /// confirmed, which names nobody outside its bubble: its notes say "its sender".
    static func stoppedText(_ note: StoppedNote, sender: String?) -> String {
        switch note {
            case .byYou:
                return String(localized: "air_file_stopped_by_you")
            case .appClosed:
                return String(localized: "air_file_stopped_app_closed")
            case .senderOffline:
                guard let sender = sender else {
                    return String(localized: "air_file_stopped_sender_offline")
                }
                return String(localized: "air_file_stopped_sender_offline_format", NameDisplay.isolate(sender))
            case .silence:
                guard let sender = sender else {
                    return String(localized: "air_file_stopped_silence")
                }
                return String(localized: "air_file_stopped_silence_format", NameDisplay.isolate(sender))
        }
    }
}

/// KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): a poster of theirs, as the box before its bytes draws it:
/// decoded only once OCTBeginTail.posterDrawn let it through and its header says 160 px a side at most, then blurred as
/// a wallpaper photo at its most (blur 24) and dimmed a fifth, so the white mark over it stands on any picture.
enum BeginTailPictures {
    static func blurred(poster: Data) -> UIImage? {
        let most = Int(OCTBeginTail.posterMaxSide())
        guard OCTBeginTail.posterDrawn(poster),
              let source = CGImageSourceCreateWithData(poster as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              (1...most).contains(width), (1...most).contains(height),
              let decoded = CGImageSourceCreateImageAtIndex(source, 0, nil),
              let sRGB = CGColorSpace(name: CGColorSpace.sRGB) else {
            return nil
        }
        let picture = ChatWallpaperPhotos.blurred(decoded, blur: 24) ?? decoded
        let area = CGRect(x: 0, y: 0, width: picture.width, height: picture.height)
        let bitmap = CGImageAlphaInfo.noneSkipLast.rawValue
        guard let canvas = CGContext(data: nil, width: picture.width, height: picture.height, bitsPerComponent: 8,
                                     bytesPerRow: 0, space: sRGB, bitmapInfo: bitmap) else {
            return UIImage(cgImage: picture)
        }
        canvas.draw(picture, in: area)
        canvas.setFillColor(KQColor.fixedBlack.withAlphaComponent(0.2).cgColor)
        canvas.fill(area)
        return canvas.makeImage().map { UIImage(cgImage: $0) }
    }
}

/// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the videos of theirs the person asked for before their bytes, in one
/// conversation, by message id: a tap on the box, Accept, Resume or Download again. None opens by itself once all its
/// bytes are here: a player taking the screen then would change it under what the person does meanwhile (WCAG 3.2.1,
/// 3.2.5). Its box shows its frame and Play, a tap opens it, and a screen reader hears "Video downloaded", after what it
/// is saying, while the bubble of the video is on the screen.
final class TheirVideosAskedFor {
    /// What the screen reader hears; the tests listen here.
    static var announce: (String) -> Void = { words in
        guard UIAccessibilityIsVoiceOverRunning() else {
            return
        }
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    /// `words` as an announcement spoken after what the screen reader is saying, never over it.
    static func queued(_ words: String) -> NSAttributedString {
        if #available(iOS 17.0, *) {
            return NSAttributedString(string: words, attributes: [
                NSAttributedStringKey.accessibilitySpeechAnnouncementPriority: UIAccessibilityPriority.low,
            ])
        }
        return NSAttributedString(string: words, attributes: [
            NSAttributedStringKey(rawValue: UIAccessibilitySpeechAttributeQueueAnnouncement): true,
        ])
    }

    private(set) var ids = Set<String>()

    /// The person asked for the video at `message`.
    func add(_ message: OCTMessageAbstract) {
        guard !message.isInvalidated, let id = message.uniqueIdentifier else {
            return
        }
        ids.insert(id)
    }

    /// The conversation shows again: a video asked for that came while it was away is not said later, at some change of
    /// its log; one still coming stays asked for.
    func shownAgain(_ objects: OCTSubmanagerObjects?) {
        heard(objects, from: nil) { _ in
            false
        }
    }

    /// After a change of the log: each video asked for whose bytes are all here now is said to be, once, where `onScreen`
    /// says its bubble stands on the screen; one that stopped coming, or went, is forgotten (asked for again, it is
    /// added again). KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): under a lock the words wait for it to go, and are said
    /// then if `log`, the conversation's, still shows (SpokenGate).
    func heard(_ objects: OCTSubmanagerObjects?, from log: UIView?, onScreen: (OCTMessageAbstract) -> Bool) {
        guard !ids.isEmpty, let objects = objects else {
            return
        }
        for id in ids {
            guard let message = objects.object(withUniqueIdentifier: id, for: .messageAbstract) as? OCTMessageAbstract,
                  !message.isInvalidated, let file = message.messageFile else {
                ids.remove(id)
                continue
            }
            switch file.fileType {
                case .ready:
                    ids.remove(id)
                    if onScreen(message) {
                        let words = String(localized: "air_file_video_downloaded")
                        SpokenGate.later(words, from: log) { _ in
                            TheirVideosAskedFor.announce(words)
                        }
                    }
                case .canceled:
                    ids.remove(id)
                default:
                    break
            }
        }
    }
}
