// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// Files, photos and voice notes as entries of the transcript (E8). An attachment weighs no more than a
// line of text, a photo excepted: a file is its name and size, and while it moves a bar with how much
// is left and the action it waits for; a voice note is its play button, its wave and its length in tabular
// figures. The cells are ChatIncomingFileCell and ChatOutgoingFileCell.

/// What can be done with a file entry now. An action shows only when the conversation gave the entry
/// its handle: a group has no pause, and a file another member sends to a group arrives by itself.
enum AirFileAction: Equatable {
    case accept
    /// KHANDAQ (02.12.2026, inbox #106): a file of Khandaq Community that is here already shows on the tap.
    case show
    case decline
    case pause
    case resume
    case cancel
    case retry
}

/// The bar, the words under the name and the actions of a file entry in one state of its transfer.
struct AirFileEntryText: Equatable {
    /// How much of the file has moved, for the bar; nil when nothing is moving.
    var progress: Float?
    /// What the file waits for, or how much is left.
    var note: String?
    /// The note says the transfer failed (red) rather than how it goes (grey).
    var noteIsProblem = false
    /// What a screen reader hears after the name and the size, which nothing on the screen says: that a file of
    /// Khandaq Community that is here already waits for the tap (#106). Nil for the rest.
    var spokenNote: String?
    var actions: [AirFileAction] = []

    /// `progress` is the share moved so far, 0 to 1. `personName` is the other person of a conversation
    /// with one person, nil in a group; `personOnline` says whether they are online now. `ownNodeWait` is the state of
    /// our own node while our file into a group waits on this device for it (ChatGroupController.waitForOwnNode), nil
    /// for any other file. `senderNamesNobody`: the file is of a group's history whose author nobody confirmed (GRP-29,
    /// DESIGN-ngc-signed-history-sync.md section 13, rule 5), and its notes say "its sender", never a name.
    static func make(state: ChatGenericFileCellModel.State,
                     incoming: Bool,
                     bytesTotal: Int64,
                     progress: Float,
                     available: Set<AirFileAction>,
                     personName: String?,
                     personOnline: Bool,
                     ownNodeWait: AirNetworkState? = nil,
                     notSentAgain: Bool = false,
                     movingNote: String? = nil,
                     stopped: LargeFileRules.StoppedNote? = nil,
                     sizeInNote: Bool = false,
                     senderNamesNobody: Bool = false) -> AirFileEntryText {
        var text = AirFileEntryText()
        let wanted: [AirFileAction]
        switch state {
            case .waitingConfirmation:
                if incoming {
                    // The size is on the line above; "Accept" is the whole message. A file of Khandaq Community that
                    // is here already offers Show instead (#106).
                    wanted = [.show, .accept, .decline]
                    if available.contains(.show) {
                        text.spokenNote = String(localized: "air_file_waits_tap")
                    }
                    // KHANDAQ (task 24, section 11.1): a box stands where the line of the size was.
                    if sizeInNote, bytesTotal > 0 {
                        text.note = AirByteSize.text(bytesTotal)
                    }
                }
                else {
                    if let name = personName, !name.isEmpty {
                        let format = personOnline ? "air_file_waits_accept_format" : "air_file_waits_online_format"
                        text.note = String(localized: format, name)
                    }
                    else if let ownNode = ownNodeWait.flatMap(AirComposeHint.ownNode) {
                        // KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): ours into a group
                        // waits in transit for our own node, in the words of the line under the field, as on Android and
                        // the desktop: nothing is known of the members then.
                        text.note = ownNode.text
                    }
                    wanted = [.cancel]
                }
            case .waitingConnection:
                // What has moved stays on the bar; it is waiting, never failed.
                text.progress = clamped(progress)
                text.note = String(localized: "air_file_waits_connection")
                wanted = [.cancel]
            case .loading:
                text.progress = clamped(progress)
                // KHANDAQ (task 14, part 2): what moved, its speed and its time left once its line has them
                // (AirTransferLine).
                text.note = movingNote ?? leftText(bytesTotal: bytesTotal, progress: progress)
                wanted = [.pause, .cancel]
            case .paused:
                text.note = String(localized: "air_file_paused")
                wanted = [.resume, .cancel]
            case .cancelled:
                text.note = String(localized: incoming ? "air_file_failed_incoming" : "air_file_failed_outgoing")
                // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): asked for it again, its sender did not
                // offer it within 30 s (OCTSubmanagerFiles.fileWasNotSentAgain).
                if incoming, notSentAgain, senderNamesNobody {
                    text.note = String(localized: "air_file_not_sent_again")
                }
                else if incoming, notSentAgain, let name = personName, !name.isEmpty {
                    text.note = String(localized: "air_file_not_sent_again_format", name)
                }
                // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): why it stopped, by the first that holds.
                else if incoming, let stopped = stopped {
                    text.note = LargeFileRules.stoppedText(stopped, sender: senderNamesNobody ? nil : personName ?? "")
                }
                text.noteIsProblem = true
                wanted = [.retry]
            case .done:
                wanted = []
        }
        text.actions = wanted.filter { available.contains($0) }
        return text
    }

    /// "1.2 MB left"; nil while the size is unknown.
    static func leftText(bytesTotal: Int64, progress: Float) -> String? {
        guard bytesTotal > 0 else {
            return nil
        }
        let left = Int64((Double(bytesTotal) * Double(1 - clamped(progress))).rounded(.up))
        return String(localized: "air_file_left_format", AirByteSize.text(left))
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md sections 6 and 7): the line of a file under way, "1.2 GB of 2.1 GB,
    /// 3.4 MB/s, 5 min left", once it has a time left; what is left before ("900 MB left"); nil while its size is
    /// unknown. Sizes and speed in decimal units.
    /// KHANDAQ (MED-16, section 5): a file of ours (`outgoing`) says under it "Keep Khandaq open until the file is
    /// sent" while its time left is over 5 minutes (LargeFileRules.saysKeepOpen).
    static func movingText(bytesTotal: Int64, done: Int64, figures: LargeFileRules.TransferPass.Figures,
                           outgoing: Bool = false) -> String? {
        guard bytesTotal > 0 else {
            return nil
        }
        let moved = min(max(0, done), bytesTotal)
        guard let seconds = figures.etaSeconds else {
            return String(localized: "air_file_left_format", AirByteSize.text(bytesTotal - moved))
        }
        let line = String(localized: "air_file_moving_format",
                          AirByteSize.text(moved),
                          AirByteSize.text(bytesTotal),
                          AirByteSize.text(Int64(figures.bytesPerSecond.rounded())),
                          etaText(seconds))
        guard outgoing, LargeFileRules.saysKeepOpen(moving: true, etaSeconds: seconds) else {
            return line
        }
        return line + "\n" + String(localized: "air_file_keep_open")
    }

    /// The words of a time left (LargeFileRules.etaWords): "less than a minute", "5 min", "1 h 30 min", "more than a
    /// day", the minutes and the hours in the plural forms of the language.
    static func etaText(_ seconds: Int64) -> String {
        let words = LargeFileRules.etaWords(seconds)
        switch words.kind {
            case .lessThanMinute:
                return String(localized: "air_eta_less_than_minute")
            case .minutes:
                return String(localized: "air_eta_minutes_format", Int(words.minutes))
            case .hoursMinutes:
                return String(localized: "air_eta_hours_minutes_format",
                              String(localized: "air_eta_hours_format", Int(words.hours)),
                              String(localized: "air_eta_minutes_format", Int(words.minutes)))
            case .moreThanDay:
                return String(localized: "air_eta_more_than_day")
        }
    }

    /// KHANDAQ (12.12.2026, docs/NAMES.md section 8): the name a file's row shows and VoiceOver says, the word File
    /// for a file without one (an empty name, or only an extension such as ".pdf"), never the size alone.
    static func shownName(_ name: String) -> String {
        let shown = KhandaqNames.shownFileName(name)
        return shown.isEmpty ? String(localized: "media_label_file") : shown
    }

    static func title(for action: AirFileAction, incoming: Bool) -> String {
        switch action {
            case .accept:
                return String(localized: "air_file_accept")
            case .show:
                return String(localized: "air_file_show")
            case .decline:
                return String(localized: "air_file_decline")
            case .pause:
                return String(localized: "air_file_pause")
            case .resume:
                return String(localized: "air_file_resume")
            case .cancel:
                return String(localized: "air_file_cancel")
            case .retry:
                return String(localized: incoming ? "air_file_retry_incoming" : "air_file_retry_outgoing")
        }
    }

    /// The mark of our own file: two checks once the person has it all, one when it left, a clock while
    /// it waits for them or moves, red when it failed.
    static func status(state: ChatGenericFileCellModel.State, delivered: Bool, personOnline: Bool) -> AirEntryStatus {
        switch state {
            case .done:
                return delivered ? .delivered : .sent
            case .waitingConfirmation:
                return personOnline ? .sending : .transit
            case .waitingConnection:
                return .transit
            case .loading, .paused:
                return .sending
            case .cancelled:
                return .failed
        }
    }

    private static func clamped(_ value: Float) -> Float {
        return max(0, min(1, value.isFinite ? value : 0))
    }
}

/// A size in the app's language ("12.6 MB", "154 KB"), counted in thousands as the Files app counts.
/// ByteCountFormatter follows the system language, which the language chosen in the app does not change.
enum AirByteSize {
    private struct Unit {
        let bytes: Double
        let fractionDigits: Int
        let format: String
    }

    private static let units = [
        Unit(bytes: 1, fractionDigits: 0, format: "air_size_bytes_format"),
        Unit(bytes: 1_000, fractionDigits: 0, format: "air_size_kb_format"),
        Unit(bytes: 1_000_000, fractionDigits: 1, format: "air_size_mb_format"),
        Unit(bytes: 1_000_000_000, fractionDigits: 2, format: "air_size_gb_format"),
    ]

    static func text(_ bytes: Int64, locale: Locale = AppLanguage.locale) -> String {
        let value = Double(max(0, bytes))
        var index = 0
        while index + 1 < units.count && value >= units[index + 1].bytes {
            index += 1
        }
        var amount = rounded(value / units[index].bytes, digits: units[index].fractionDigits)
        // "1 MB", not "1,000 KB", when the amount rounds up to the next unit.
        if amount >= 1000 && index + 1 < units.count {
            index += 1
            amount = rounded(value / units[index].bytes, digits: units[index].fractionDigits)
        }
        let unit = units[index]
        return String(localized: unit.format, number(amount, digits: unit.fractionDigits, locale: locale))
    }

    private static func rounded(_ value: Double, digits: Int) -> Double {
        let scale = pow(10, Double(digits))
        return (value * scale).rounded(.toNearestOrAwayFromZero) / scale
    }

    private static func number(_ value: Double, digits: Int, locale: Locale) -> String {
        let formatter = NumberFormatter()
        formatter.locale = locale
        formatter.numberStyle = .decimal
        formatter.minimumFractionDigits = 0
        formatter.maximumFractionDigits = digits
        formatter.roundingMode = .halfUp
        return formatter.string(from: NSNumber(value: value)) ?? String(Int(value))
    }
}

/// How large a file the transport takes, said before the file is chosen.
enum AirFileLimits {
    /// KHANDAQ (task 14): a group file travels in NGC custom packets, capped at 200 MiB while v2 sending is off and at the
    /// one cap of 2 GiB while it is on (LargeFileRules.groupSendCapBytes, objcTox OCTLargeFileRules.sendVersionOfSize);
    /// a larger one is refused here before it is moved or sent.
    static let groupCapBytes: Int64 = LargeFileRules.groupSendCapBytes()

    /// The group cap in the words, in MB: 2000 ("2 GB") with v2 sending on, 200 with it off.
    static let groupMaxMegabytes: Int64 = shownBytes(groupCapBytes) / 1_000_000

    /// KHANDAQ (task 14): a cap as the words say it, as Android (OutgoingFileLimit.shownBytes) and the
    /// desktop (Air::shownLimitBytes) do: counted in binary units, written in the decimal units every size
    /// is shown in (200 MiB says "200 MB", 2 GiB "2 GB"). That is a little under the cap, so no file the
    /// words allow is refused. A cap of no whole unit is said as it is.
    static func shownBytes(_ capBytes: Int64) -> Int64 {
        let gib: Int64 = 1 << 30
        let mib: Int64 = 1 << 20
        if capBytes >= gib, capBytes % gib == 0 {
            return capBytes / gib * 1_000_000_000
        }
        if capBytes >= mib, capBytes % mib == 0 {
            return capBytes / mib * 1_000_000
        }
        return capBytes
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 8): why a file of 200 MiB or more to a person was called off at
    /// its offer by their earlier Android: "Their Khandaq takes files up to 200 MB.", as Android and the desktop
    /// say it.
    static var theirLimitText: String {
        return String(localized: "air_file_their_limit_format",
                      AirByteSize.text(shownBytes(Int64(kOCTLargeFileEarlierAndroidRefusesFromBytes))))
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the free bytes of the volume the app keeps its files on, as
    /// the system counts them for what the person asked for; nil when it does not say. The tests set their own.
    static var freeBytes: () -> Int64? = {
        let home = URL(fileURLWithPath: NSHomeDirectory(), isDirectory: true)
        let values = try? home.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        return values?.volumeAvailableCapacityForImportantUsage
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md sections 2 and 7): why a file of `sizeBytes` is not accepted, copied or
    /// made smaller now: "Not enough space: video.mp4 needs 2.25 GB, 1.1 GB free.", the name isolated. Nil while there
    /// is room for it (its size and max(5 %, 100 MB), LargeFileRules.hasRoom) or the room is not known.
    static func noRoomText(name: String?, sizeBytes: Int64, freeBytes: Int64? = AirFileLimits.freeBytes()) -> String? {
        guard let free = freeBytes, !LargeFileRules.hasRoom(sizeBytes, freeBytes: free) else {
            return nil
        }
        return String(localized: "air_file_no_space_format", NameDisplay.isolate(NameDisplay.fileName(name)),
                      AirByteSize.text(LargeFileRules.freeSpaceNeeded(sizeBytes)), AirByteSize.text(max(0, free)))
    }

    /// Says `words` in a toast over the screen in front: a file that waits for room, a copy refused for want of it.
    /// KHANDAQ (DESIGN-spaces.md 7.1): in the app's own window, never a lock's, whichever window is key: the name of a
    /// file never shows over the lock.
    static func sayOverTheScreen(_ words: String) {
        DispatchQueue.main.async {
            guard let window = AppDelegate.shared.window else {
                return
            }
            AirToast.show(words, in: window)
        }
    }

    /// KHANDAQ (task 14): why a file over the limit was not sent, as the other clients say it: "video.mp4
    /// (412.3 MB) is too large: a file can be up to 200 MB.", the name isolated. `capBytes` is the cap
    /// that refused it; a size not known says the limit alone.
    static func tooLargeText(name: String?, bytes: Int64?, capBytes: Int64) -> String {
        let limit = AirByteSize.text(shownBytes(capBytes))
        let shownName = NameDisplay.fileName(name)
        guard !shownName.isEmpty, let bytes = bytes, bytes > 0 else {
            return String(localized: "air_file_too_large_unnamed_format", limit)
        }
        return String(localized: "air_file_too_large_format", NameDisplay.isolate(shownName), AirByteSize.text(bytes), limit)
    }

    /// The size of the file at `path`, or nil when it cannot be read.
    static func byteCount(atPath path: String) -> Int64? {
        guard let size = (try? FileManager.default.attributesOfItem(atPath: path))?[.size] as? NSNumber else {
            return nil
        }
        return size.int64Value
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): why a file of 0 bytes was not sent, as the desktop says it:
    /// "notes.txt is empty: there is nothing to send.", the name isolated; never as too large.
    static func emptyText(name: String) -> String {
        return String(localized: "air_file_empty_format", NameDisplay.isolate(NameDisplay.fileName(name)))
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): why the file at `path` is refused before the core takes it
    /// when it is empty, named (`name`, else the file's own); nil when it has bytes or cannot be read.
    static func emptyRefusal(forFileAt path: String, name: String? = nil) -> String? {
        guard byteCount(atPath: path) == 0 else {
            return nil
        }
        return emptyText(name: name ?? (path as NSString).lastPathComponent)
    }

    /// Why the file at `path` is refused in a group before the core takes it: empty (MED-14), or over the group cap,
    /// named (`name`, else the file's own) and weighed; nil when it is neither. On every way a file comes into a
    /// group: File, a share, a forward.
    static func groupRefusal(forFileAt path: String, name: String? = nil) -> String? {
        if let empty = emptyRefusal(forFileAt: path, name: name) {
            return empty
        }
        guard let bytes = byteCount(atPath: path), bytes > groupCapBytes else {
            return nil
        }
        return tooLargeText(name: name ?? (path as NSString).lastPathComponent, bytes: bytes, capBytes: groupCapBytes)
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the one cap of a file to a person, 2 GiB (objcTox
    /// kOCTLargeFileCapBytes): a file of exactly it goes, one byte more is refused.
    static let personCapBytes: Int64 = LargeFileRules.capBytes

    /// Why the file at `path` is refused to a person before the core takes it or anything of it is copied: empty
    /// (MED-14), or over the cap, named (`name`, else the file's own) and weighed; nil when it is neither. On every way
    /// a file goes to a person: File, Audio, a share, a forward.
    static func personRefusal(forFileAt path: String, name: String? = nil) -> String? {
        if let empty = emptyRefusal(forFileAt: path, name: name) {
            return empty
        }
        guard let bytes = byteCount(atPath: path), bytes > personCapBytes else {
            return nil
        }
        return tooLargeText(name: name ?? (path as NSString).lastPathComponent, bytes: bytes, capBytes: personCapBytes)
    }

    /// "A group takes files up to 200 MB", next to the choice of a file.
    static var groupHint: String {
        return String(localized: "air_group_file_limit_format", AirByteSize.text(groupMaxMegabytes * 1_000_000))
    }
}

/// KHANDAQ (ideas 1): a file picked with File or Audio leaves once the person has seen which one it is and
/// tapped Send: its name over its size, from below (AirConfirm). It used to leave the moment it was
/// picked, so a tap on the wrong row of the Files browser sent that file.
enum AirPickedFile {
    /// The question for the file at `url`, read while the picker's access to it holds; `send` runs on Send.
    static func confirmation(for url: URL, source: UIView, send: @escaping () -> Void) -> UIAlertController {
        return AirConfirm.sheet(title: url.lastPathComponent,
                                message: sizeText(of: url),
                                verb: String(localized: "air_compose_send"),
                                style: .default,
                                source: source,
                                perform: send)
    }

    /// The size of the file at `url` as a file entry says it; nil when it cannot be read.
    static func sizeText(of url: URL) -> String? {
        guard let bytes = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize else {
            return nil
        }
        return AirByteSize.text(Int64(bytes))
    }
}

/// The bar of a transfer in design/system's terms (.kq-bar): a round track on the plate of its bubble and the part done
/// in the action colour of the bubble (redesign v2, C05 files). A new value slides there smoothly; with Reduce Motion
/// it jumps.
final class AirProgressBar: UIView {
    private let fill = UIView()
    private(set) var progress: Float = 0
    /// The bubble the bar stands in.
    var ground = AirBubbleFill.other {
        didSet {
            applyColors()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        clipsToBounds = true
        layer.cornerRadius = KQSize.bar / 2
        fill.layer.cornerRadius = KQSize.bar / 2
        addSubview(fill)
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func setProgress(_ value: Float, animated: Bool) {
        let clamped = max(0, min(1, value.isFinite ? value : 0))
        let changed = clamped != progress
        progress = clamped
        guard changed else {
            return
        }
        if animated && window != nil && !UIAccessibilityIsReduceMotionEnabled() {
            UIView.animate(withDuration: KQMotion.layout,
                           delay: 0,
                           options: [.curveEaseOut, .beginFromCurrentState, .allowUserInteraction],
                           animations: { self.layoutFill() },
                           completion: nil)
        }
        else {
            setNeedsLayout()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layoutFill()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func layoutFill() {
        let width = bounds.width * CGFloat(progress)
        // The fill grows from the start of the line: the left in English, the right in Arabic.
        let leftToRight = effectiveUserInterfaceLayoutDirection == .leftToRight
        fill.frame = CGRect(x: leftToRight ? 0 : bounds.width - width, y: 0, width: width, height: bounds.height)
    }

    private func applyColors() {
        backgroundColor = ground.plate
        fill.backgroundColor = ground.link
    }
}

/// KHANDAQ (redesign v2, C05 files): the glyph of a file by the kind its name says, on the plate of its entry: a
/// document, an archive, a sheet, anything else. The name decides nothing else (AirFileEntryText.make).
enum AirFileGlyph {
    static let document: Set<String> = ["pdf", "doc", "docx", "odt", "rtf", "txt", "md", "pages", "epub"]
    static let archive: Set<String> = ["zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz"]
    static let sheet: Set<String> = ["xls", "xlsx", "ods", "csv", "tsv", "numbers"]

    /// The name of the kit's glyph for a file named `name`.
    static func icon(for name: String) -> String {
        guard let ending = AirFileEntryText.typeOf(name) else {
            return "file"
        }
        if document.contains(ending) {
            return "file-text"
        }
        if archive.contains(ending) {
            return "file-archive"
        }
        if sheet.contains(ending) {
            return "file-spreadsheet"
        }
        return "file"
    }
}

extension AirFileEntryText {
    /// KHANDAQ (redesign v2, C05 files): the type a file's name ends in, in small letters ("pdf" of "Route.PDF"); nil
    /// for a name without one, for a name that is only a type (".pdf", shown as File) and for an ending too long or not
    /// of letters and digits to be one.
    static func typeOf(_ name: String) -> String? {
        let shown = KhandaqNames.shownFileName(name)
        guard let dot = shown.lastIndex(of: "."), dot != shown.startIndex else {
            return nil
        }
        let ending = shown[shown.index(after: dot)...]
        guard !ending.isEmpty, ending.count <= 8,
              ending.unicodeScalars.allSatisfy({ CharacterSet.alphanumerics.contains($0) }) else {
            return nil
        }
        return ending.lowercased()
    }

    /// The type as the line under the name shows it, before the size: "PDF". Latin capitals whatever the language, so
    /// that "pdf" never turns into a Turkish dotted capital.
    static func typeText(_ name: String) -> String? {
        return typeOf(name).map { $0.uppercased(with: Locale(identifier: "en_US_POSIX")) }
    }
}

/// KHANDAQ (redesign v2, C05 files): an action of a file entry as the kit draws it inside a bubble: a pill 44 high
/// with the corners of an iOS button, filled in the action colour for what the file waits for (Accept, Show) and
/// tinted on the plate of its bubble for the rest; Pause, Resume and Cancel of a transfer are square glyph buttons at
/// the end of the line under the bar. Pressed it fades to 72 %, as the kit's buttons do. Placed by frames, as the rest
/// of the bubble is.
final class AirFileActionButton: UIControl {
    enum Look: Equatable {
        case filled
        case tinted
        case glyph(String)
    }

    let look: Look
    private let titleLabel = UILabel()
    private let glyphView = UIImageView()
    private var fill = AirBubbleFill.other

    init(title: String, look: Look) {
        self.look = look
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        layer.cornerRadius = KQRadius.buttonIos
        layer.cornerCurve = .continuous

        titleLabel.text = title
        titleLabel.font = KQFont.font(.button)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textAlignment = .center
        titleLabel.numberOfLines = 0
        titleLabel.isUserInteractionEnabled = false
        titleLabel.isAccessibilityElement = false

        glyphView.contentMode = .scaleAspectFit
        glyphView.isUserInteractionEnabled = false
        glyphView.isAccessibilityElement = false
        if case .glyph(let name) = look {
            glyphView.image = AirIcon.image(name)
            titleLabel.isHidden = true
        }
        else {
            glyphView.isHidden = true
        }
        addSubview(titleLabel)
        addSubview(glyphView)
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            apply()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    /// The bubble the button stands in.
    func show(on fill: AirBubbleFill) {
        self.fill = fill
        apply()
    }

    private func apply() {
        alpha = isHighlighted ? AirButton.pressedAlpha : 1
        switch look {
            case .filled:
                backgroundColor = KQColor.accent
                titleLabel.textColor = KQColor.onAccent
            case .tinted, .glyph:
                backgroundColor = fill.plate
                titleLabel.textColor = fill.link
                glyphView.tintColor = fill.link
        }
    }

    /// A glyph button is the square of a touch target; a pill is its words with the room around them, at least as high
    /// as a touch target and at most `size` wide.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        if case .glyph = look {
            return CGSize(width: KQSize.targetIos, height: KQSize.targetIos)
        }
        let words = titleLabel.sizeThatFits(CGSize(width: max(0, size.width - 2 * KQSpace.x16),
                                                   height: CGFloat.greatestFiniteMagnitude))
        return CGSize(width: min(size.width, ceil(words.width) + 2 * KQSpace.x16),
                      height: max(KQSize.targetIos, ceil(words.height) + 2 * KQSpace.x8))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        glyphView.frame = CGRect(x: ((bounds.width - KQSize.icon) / 2).rounded(.down),
                                 y: ((bounds.height - KQSize.icon) / 2).rounded(.down),
                                 width: KQSize.icon, height: KQSize.icon)
        titleLabel.frame = bounds.insetBy(dx: KQSpace.x16, dy: KQSpace.x8)
    }
}

/// A file without a preview, or the transfer of a photo under its preview (redesign v2, C05 files): the glyph of its
/// kind on a plate 40 by 44, the name over its type and its size beside it; under them the bar, the line of what is
/// left or of what went wrong with Pause, Resume and Cancel at its end, and the actions while the file is not here. It
/// is placed by frames, as the rest of the bubble is (AirBubbleBody).
final class AirFileRowView: UIView {
    /// One of the actions was tapped.
    var onAction: ((AirFileAction) -> Void)?
    /// KHANDAQ (redesign v2, C05 files): under a photo or a video the transfer takes the width of the picture, so its
    /// glyphs stand at the bubble's end edge; under a voice note it keeps its narrowest bar.
    var underPicture = false {
        didSet {
            setNeedsLayout()
        }
    }

    private let iconPlate = UIView()
    private let iconView = UIImageView()
    private let nameLabel = UILabel()
    private let typeLabel = UILabel()
    private let sizeLabel = UILabel()
    private let bar = AirProgressBar()
    private let noteGlyph = UIImageView()
    private let noteLabel = UILabel()
    private var actions: [AirFileAction] = []
    /// The buttons of `actions`, in their order.
    private var actionButtons: [AirFileActionButton] = []
    private var glyphActions = false
    private var showsHead = true
    private var noteIsProblem = false
    private var incoming = true
    private var fill = AirBubbleFill.other
    private var spokenNote: String?
    /// The query of a search open in the conversation whose places the name shows (markName), nil for none.
    private var nameQuery: String?
    private var sizeFontCategory = UIApplication.shared.preferredContentSizeCategory

    /// The narrowest bar under a preview, where its bubble has the room.
    private static let barWidth: CGFloat = 200
    /// The side of the glyph of a failure before its words.
    private static let noteGlyphSide: CGFloat = 16

    override init(frame: CGRect) {
        super.init(frame: frame)

        iconPlate.layer.cornerRadius = KQRadius.fileGlyph
        iconPlate.layer.cornerCurve = .continuous
        iconPlate.isUserInteractionEnabled = false
        iconView.image = AirIcon.image("file")
        iconView.contentMode = .scaleAspectFit
        iconView.isAccessibilityElement = false

        nameLabel.font = KQFont.font(.label, weight: 600)
        nameLabel.adjustsFontForContentSizeCategory = true
        nameLabel.lineBreakMode = .byTruncatingMiddle
        nameLabel.numberOfLines = 1
        nameLabel.isAccessibilityElement = false

        typeLabel.font = KQFont.font(.caption)
        typeLabel.adjustsFontForContentSizeCategory = true
        typeLabel.isAccessibilityElement = false

        sizeLabel.font = KQFont.tabular(KQFont.font(.caption))
        sizeLabel.isAccessibilityElement = false

        noteGlyph.image = AirIcon.image("circle-alert")
        noteGlyph.contentMode = .scaleAspectFit
        noteGlyph.isAccessibilityElement = false

        noteLabel.font = KQFont.font(.caption)
        noteLabel.adjustsFontForContentSizeCategory = true
        noteLabel.numberOfLines = 0
        noteLabel.isAccessibilityElement = false

        [iconPlate, iconView, nameLabel, typeLabel, sizeLabel, bar, noteGlyph, noteLabel].forEach { addSubview($0) }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// `showsHead` is false under a preview, which already shows what the file is. `searched` is the query of a search
    /// open in the conversation, nil for none.
    func configure(name: String, size: String, text: AirFileEntryText, incoming: Bool, showsHead: Bool,
                   searched: String? = nil) {
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != sizeFontCategory {
            sizeFontCategory = category
            sizeLabel.font = KQFont.tabular(KQFont.font(.caption))
        }
        nameLabel.text = AirFileEntryText.shownName(name)
        // The word that stands for a file with no name of its own (File) is not what a search found it by.
        nameQuery = KhandaqNames.shownFileName(name).isEmpty ? nil : searched
        markName()
        typeLabel.text = AirFileEntryText.typeText(name)
        sizeLabel.text = size
        iconView.image = AirIcon.image(AirFileGlyph.icon(for: name))
        self.showsHead = showsHead
        [iconPlate, iconView, nameLabel, sizeLabel].forEach { $0.isHidden = !showsHead }
        typeLabel.isHidden = !showsHead || (typeLabel.text ?? "").isEmpty

        bar.isHidden = text.progress == nil
        bar.setProgress(text.progress ?? 0, animated: false)

        noteLabel.text = text.note
        noteLabel.isHidden = (text.note ?? "").isEmpty
        spokenNote = text.spokenNote
        noteIsProblem = text.noteIsProblem
        noteGlyph.isHidden = noteLabel.isHidden || !noteIsProblem
        noteLabel.textColor = noteIsProblem ? KQColor.danger : fill.meta

        // Pause, Resume, and Cancel beside them or under a bar, are the glyphs of a transfer under way.
        let glyphs = text.actions.contains(.pause) || text.actions.contains(.resume) || text.progress != nil
        if text.actions != actions || incoming != self.incoming || glyphs != glyphActions {
            self.incoming = incoming
            glyphActions = glyphs
            setActions(text.actions)
        }
        setNeedsLayout()
    }

    /// A new share has moved: the bar slides and the note says what is left. The bar and a note show from the first share
    /// on (AirFileEntryText.make), so the row keeps its height, but for the line "Keep Khandaq open until the file is
    /// sent" under a file of ours (MED-16): true when the note has another count of lines than before, and the row
    /// another height.
    @discardableResult
    func updateProgress(_ progress: Float, note: String?) -> Bool {
        bar.setProgress(progress, animated: true)
        if bar.isHidden {
            bar.isHidden = false
            setNeedsLayout()
        }
        guard let note = note else {
            return false
        }
        let linesBefore = noteLabel.isHidden ? nil : (noteLabel.text ?? "").components(separatedBy: "\n").count
        noteLabel.text = note
        if noteLabel.isHidden {
            noteLabel.isHidden = false
            noteGlyph.isHidden = !noteIsProblem
            setNeedsLayout()
        }
        guard let before = linesBefore, before != note.components(separatedBy: "\n").count else {
            return false
        }
        setNeedsLayout()
        return true
    }

    /// The actions for VoiceOver, in order, as custom actions of the whole entry.
    var spokenActions: [(AirFileAction, String)] {
        return zip(actions, actionButtons).map { ($0.0, $0.1.accessibilityLabel ?? "") }
    }

    /// What the row says to VoiceOver: the name, the size, how much is left or what it waits for.
    var spokenText: String {
        var parts: [String] = []
        if showsHead {
            parts.append(contentsOf: [nameLabel.text, sizeLabel.text].compactMap { $0 }.filter { !$0.isEmpty })
        }
        if !noteLabel.isHidden, let note = noteLabel.text, !note.isEmpty {
            parts.append(note)
        }
        if let spokenNote = spokenNote, !spokenNote.isEmpty {
            parts.append(spokenNote)
        }
        return parts.joined(separator: SpokenJoin.current.parts)
    }

    private func isGlyph(_ action: AirFileAction) -> Bool {
        switch action {
            case .pause, .resume:
                return true
            case .cancel:
                return glyphActions
            case .accept, .show, .decline, .retry:
                return false
        }
    }

    private func look(of action: AirFileAction) -> AirFileActionButton.Look {
        switch action {
            case .pause:
                return .glyph("pause")
            case .resume:
                return .glyph("play")
            case .cancel where glyphActions:
                return .glyph("x")
            case .accept, .show:
                return .filled
            case .decline, .cancel, .retry:
                return .tinted
        }
    }

    private func setActions(_ wanted: [AirFileAction]) {
        actionButtons.forEach { $0.removeFromSuperview() }
        actions = wanted
        actionButtons = wanted.map { action in
            let button = AirFileActionButton(title: AirFileEntryText.title(for: action, incoming: incoming),
                                             look: look(of: action))
            button.accessibilityIdentifier = "air.file.\(AirFileRowView.identifier(for: action))"
            button.addTarget(self, action: #selector(actionTapped(_:)), for: .touchUpInside)
            button.show(on: fill)
            addSubview(button)
            return button
        }
    }

    @objc private func actionTapped(_ sender: AirFileActionButton) {
        guard let index = actionButtons.firstIndex(where: { $0 === sender }), index < actions.count else {
            return
        }
        onAction?(actions[index])
    }

    /// KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3; Android's AirFileEntry): a file a search finds by its name shows
    /// the places of the query in it, in the kit's mark as a bubble's words show them (MessageSearchHighlighter.mark);
    /// the name is at 600 already. Again after a change of colours, which a label lays over all of its words.
    private func markName() {
        guard let query = nameQuery, let name = nameLabel.text else {
            return
        }
        // The label's own font, ink and cut in the middle for the rest of the name.
        let paragraph = NSMutableParagraphStyle()
        paragraph.lineBreakMode = nameLabel.lineBreakMode
        paragraph.alignment = nameLabel.textAlignment
        var attributes: [NSAttributedString.Key: Any] = [.foregroundColor: fill.ink, .paragraphStyle: paragraph]
        if let font = nameLabel.font {
            attributes[.font] = font
        }
        let words = NSMutableAttributedString(string: name, attributes: attributes)
        if !MessageSearchHighlighter.mark(words, query: query).isEmpty {
            nameLabel.attributedText = words
        }
    }

    private func applyColors() {
        iconPlate.backgroundColor = fill.plate
        iconView.tintColor = fill.link
        nameLabel.textColor = fill.ink
        markName()
        typeLabel.textColor = fill.meta
        sizeLabel.textColor = fill.meta
        noteGlyph.tintColor = KQColor.danger
        noteLabel.textColor = noteIsProblem ? KQColor.danger : fill.meta
        bar.ground = fill
        actionButtons.forEach { $0.show(on: fill) }
    }

    // MARK: Layout

    /// Where everything stands in a row at most `width` wide, the room it takes, and how wide its lowest line is.
    private func layout(width: CGFloat) -> (parts: [(view: UIView, frame: CGRect)], size: AirBubbleBodySize) {
        let unbounded = CGFloat.greatestFiniteMagnitude
        var parts = [(view: UIView, frame: CGRect)]()
        var taken: CGFloat = 0
        var lastLine: CGFloat = 0
        var metaLine: AirBubbleMetaLine?
        var y: CGFloat = 0
        func add(_ view: UIView, _ frame: CGRect) {
            parts.append((view, frame))
        }

        let glyphButtons = zip(actions, actionButtons).filter { isGlyph($0.0) }.map { $0.1 }
        let pills = zip(actions, actionButtons).filter { !isGlyph($0.0) }.map { $0.1 }
        let saysTransfer = !bar.isHidden || !noteLabel.isHidden || !actionButtons.isEmpty

        if showsHead {
            let plate = CGSize(width: KQSize.fileGlyphWidth, height: KQSize.fileGlyphHeight)
            let start = plate.width + KQSpace.x12
            let column = max(0, width - start)
            let name = nameLabel.sizeThatFits(CGSize(width: unbounded, height: unbounded))
            let typeSize = typeLabel.isHidden ? CGSize.zero : typeLabel.sizeThatFits(CGSize(width: unbounded, height: unbounded))
            let size = sizeLabel.sizeThatFits(CGSize(width: unbounded, height: unbounded))
            let nameWidth = min(ceil(name.width), column)
            let typeWidth = min(ceil(typeSize.width), column)
            let gap = typeWidth > 0 && ceil(size.width) > 0 ? KQSpace.x8 : 0
            let sizeWidth = min(ceil(size.width), max(0, column - typeWidth - gap))
            let lineHeight = max(ceil(typeSize.height), ceil(size.height))
            let words = ceil(name.height) + KQSpace.x2 + lineHeight
            let height = max(plate.height, words)
            add(iconPlate, CGRect(x: 0, y: ((height - plate.height) / 2).rounded(.down), width: plate.width, height: plate.height))
            add(iconView, CGRect(x: (plate.width - KQSize.icon) / 2, y: ((height - KQSize.icon) / 2).rounded(.down),
                                 width: KQSize.icon, height: KQSize.icon))
            let top = ((height - words) / 2).rounded(.down)
            let second = top + ceil(name.height) + KQSpace.x2
            add(nameLabel, CGRect(x: start, y: top, width: nameWidth, height: ceil(name.height)))
            if !typeLabel.isHidden {
                add(typeLabel, CGRect(x: start, y: second, width: typeWidth, height: lineHeight))
            }
            add(sizeLabel, CGRect(x: start + typeWidth + gap, y: second, width: sizeWidth, height: lineHeight))
            let lineWidth = typeWidth + gap + sizeWidth
            taken = start + max(nameWidth, lineWidth)
            lastLine = start + lineWidth
            // KHANDAQ (redesign v2, C05 files; the kit's chat mockup, Android's AirFileEntry.setMetaAnchor): the meta of
            // the file ends the line of its type and size, on that line's baseline, where the line leaves it the room
            // (AirBubbleLayout); the words stand in the middle of their line's height.
            let sizeFont = sizeLabel.font ?? KQFont.tabular(KQFont.font(.caption))
            metaLine = AirBubbleMetaLine(end: start + lineWidth,
                                         baseline: second + (lineHeight - ceil(size.height)) / 2 + sizeFont.ascender)
            y = height
            // A file not here yet takes the width of its bubble, as its bar and its buttons want the room.
            if saysTransfer {
                taken = width
            }
        }
        else if underPicture && saysTransfer {
            taken = width
        }
        else if !bar.isHidden {
            taken = min(width, AirFileRowView.barWidth)
        }

        let glyphSizes = glyphButtons.map { $0.sizeThatFits(CGSize(width: width, height: unbounded)) }
        let glyphsWidth = glyphSizes.reduce(0) { $0 + $1.width } + CGFloat(max(0, glyphSizes.count - 1)) * KQSpace.x8
        let noteRoom = noteGlyph.isHidden ? 0 : AirFileRowView.noteGlyphSide + KQSpace.x6
        if !showsHead {
            if !noteLabel.isHidden {
                let words = ceil(noteLabel.sizeThatFits(CGSize(width: width, height: unbounded)).width)
                taken = max(taken, min(width, noteRoom + words + (glyphSizes.isEmpty ? 0 : KQSpace.x8 + glyphsWidth)))
            }
            taken = max(taken, min(width, glyphsWidth))
        }
        let pillSizes = pills.map { $0.sizeThatFits(CGSize(width: width, height: unbounded)) }
        let pillFlow = AirReactionFlow.layout(pillSizes, width: width, gap: KQSpace.x8, endAligned: false, rightToLeft: false)
        if !pillSizes.isEmpty && !showsHead {
            taken = max(taken, min(width, pillFlow.size.width))
        }

        if !bar.isHidden {
            y += y > 0 ? KQSpace.x12 : 0
            add(bar, CGRect(x: 0, y: y, width: taken, height: KQSize.bar))
            y += KQSize.bar
            lastLine = taken
        }

        // The line under the bar: what is left or what went wrong at its start, the glyphs of the transfer at its end;
        // the glyphs go under the words when both do not fit.
        if !noteLabel.isHidden || !glyphSizes.isEmpty {
            y += y > 0 ? KQSpace.x8 : 0
            let besideGlyphs = glyphSizes.isEmpty ? taken : taken - glyphsWidth - KQSpace.x8
            let wordsRoom = max(0, besideGlyphs - noteRoom)
            var note = CGSize.zero
            if !noteLabel.isHidden {
                let fits = noteLabel.sizeThatFits(CGSize(width: wordsRoom, height: unbounded))
                note = CGSize(width: min(wordsRoom, ceil(fits.width)), height: ceil(fits.height))
            }
            let natural = noteLabel.isHidden ? 0 : ceil(noteLabel.sizeThatFits(CGSize(width: unbounded, height: unbounded)).width)
            let together = !glyphSizes.isEmpty && (noteLabel.isHidden || (wordsRoom >= min(natural, 2 * KQSize.targetIos)))
            if glyphSizes.isEmpty || together {
                let lineHeight = max(note.height, glyphSizes.isEmpty ? 0 : KQSize.targetIos)
                if !noteLabel.isHidden {
                    let noteY = y + ((lineHeight - note.height) / 2).rounded(.down)
                    if !noteGlyph.isHidden {
                        let side = AirFileRowView.noteGlyphSide
                        add(noteGlyph, CGRect(x: 0, y: noteY + ((min(note.height, noteLabel.font.lineHeight) - side) / 2).rounded(.down),
                                              width: side, height: side))
                    }
                    add(noteLabel, CGRect(x: noteRoom, y: noteY, width: note.width, height: note.height))
                    lastLine = noteRoom + note.width
                }
                var x = taken - glyphsWidth
                for (button, size) in zip(glyphButtons, glyphSizes) {
                    add(button, CGRect(x: x, y: y + ((lineHeight - size.height) / 2).rounded(.down), width: size.width, height: size.height))
                    x += size.width + KQSpace.x8
                    lastLine = taken
                }
                y += lineHeight
            }
            else {
                let full = noteLabel.sizeThatFits(CGSize(width: max(0, taken - noteRoom), height: unbounded))
                let noteSize = CGSize(width: min(max(0, taken - noteRoom), ceil(full.width)), height: ceil(full.height))
                if !noteGlyph.isHidden {
                    let side = AirFileRowView.noteGlyphSide
                    add(noteGlyph, CGRect(x: 0, y: y + ((min(noteSize.height, noteLabel.font.lineHeight) - side) / 2).rounded(.down),
                                          width: side, height: side))
                }
                add(noteLabel, CGRect(x: noteRoom, y: y, width: noteSize.width, height: noteSize.height))
                y += noteSize.height + KQSpace.x8
                // The glyphs at the end of a line of their own; one under the other where even that is too narrow.
                let flow = AirReactionFlow.layout(glyphSizes, width: max(taken, glyphSizes.map { $0.width }.max() ?? 0),
                                                  gap: KQSpace.x8, endAligned: true, rightToLeft: false)
                let shift = max(0, taken - flow.size.width)
                for (button, frame) in zip(glyphButtons, flow.frames) {
                    add(button, frame.offsetBy(dx: shift, dy: y))
                }
                y += flow.size.height
                lastLine = taken
            }
        }

        if !pillSizes.isEmpty {
            y += y > 0 ? KQSpace.x12 : 0
            var lowest: CGFloat = 0
            for (button, frame) in zip(pills, pillFlow.frames) {
                add(button, frame.offsetBy(dx: 0, dy: y))
                if frame.maxY >= pillFlow.size.height - 0.5 {
                    lowest = max(lowest, frame.maxX)
                }
            }
            y += pillFlow.size.height
            lastLine = lowest
        }
        let whole = AirBubbleBodySize(size: CGSize(width: taken, height: y), lastLine: lastLine, metaLine: metaLine)
        guard airRunsRightToLeft else {
            return (parts, whole)
        }
        let room = bounds.width
        return (parts.map { ($0.view, CGRect(x: room - $0.frame.maxX, y: $0.frame.minY, width: $0.frame.width, height: $0.frame.height)) }, whole)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        for part in layout(width: bounds.width).parts {
            part.view.frame = part.frame
        }
    }

    static func identifier(for action: AirFileAction) -> String {
        switch action {
            case .accept:
                return "accept"
            case .show:
                return "show"
            case .decline:
                return "decline"
            case .pause:
                return "pause"
            case .resume:
                return "resume"
            case .cancel:
                return "cancel"
            case .retry:
                return "retry"
        }
    }
}

extension AirFileRowView: AirBubbleBody {
    func bodySize(width: CGFloat, meta: CGSize) -> AirBubbleBodySize {
        return layout(width: width).size
    }

    func show(on fill: AirBubbleFill) {
        guard fill != self.fill else {
            return
        }
        self.fill = fill
        applyColors()
    }
}

/// What a file entry holds between the paddings of its bubble, one under the other: the player of a voice note or of an
/// audio file, and the row of a file or of a transfer. KHANDAQ (redesign v2, C05; Android's AirFileEntry.placeHead,
/// MED-06): an audio file that is no voice note has its row, the line of its name, over its player, its name before its
/// sound, as VoiceOver says them; under a voice note the row says its transfer.
final class AirFileBodyView: UIView, AirBubbleBody {
    let player: ChatVoiceMessageView
    let row: AirFileRowView
    /// The row stands over the player: an audio file with its name.
    var rowFirst = false {
        didSet {
            if rowFirst != oldValue {
                setNeedsLayout()
            }
        }
    }

    init(player: ChatVoiceMessageView, row: AirFileRowView) {
        self.player = player
        self.row = row
        super.init(frame: .zero)
        addSubview(player)
        addSubview(row)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether there is anything to show.
    var isEmpty: Bool {
        return player.isHidden && row.isHidden
    }

    private var bodies: [(UIView & AirBubbleBody)] {
        let order: [(UIView & AirBubbleBody)] = rowFirst ? [row, player] : [player, row]
        return order.filter { !$0.isHidden }
    }

    func bodySize(width: CGFloat, meta: CGSize) -> AirBubbleBodySize {
        var whole = AirBubbleBodySize(size: .zero, lastLine: 0)
        let shown = bodies
        for (index, body) in shown.enumerated() {
            // The meta stands beside the lowest one only.
            let size = body.bodySize(width: width, meta: index == shown.count - 1 ? meta : .zero)
            whole.size.width = max(whole.size.width, size.size.width)
            whole.size.height += size.size.height + (index > 0 ? KQSpace.x6 : 0)
            whole.lastLine = size.lastLine
            // The line of the file's type and size takes the meta when the file is the whole body, as on Android: a
            // voice note or an audio file over it keeps the meta where it was.
            if shown.count == 1, body === row {
                whole.metaLine = size.metaLine
            }
        }
        return whole
    }

    func show(on fill: AirBubbleFill) {
        player.show(on: fill)
        row.show(on: fill)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        var y: CGFloat = 0
        for body in bodies {
            let size = body.bodySize(width: bounds.width, meta: .zero).size
            body.frame = CGRect(x: 0, y: y, width: bounds.width, height: size.height)
            y += size.height + KQSpace.x6
        }
    }

    /// The touches of the player and of the actions reach past their views.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        return bounds.contains(point) || bodies.contains { $0.point(inside: convert(point, to: $0), with: event) }
    }
}
