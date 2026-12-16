// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import Foundation

/// Cross-platform voice message detection (Android uses `.file.m4a` in the wire filename).
enum VoiceMessageHelper {
    /// KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"; tools/video-messages voiceNames):
    /// a voice note by the one rule of every client (OCTPushPreview.isVoiceNoteName), on the name the file came with,
    /// or on the last part of the path it is kept at when it has none. Before, any name with `.file.m4a` inside it was
    /// one, a picture named `x.file.m4a.jpg` too. KHANDAQ (MED-06, 16.12.2026): never by that path when it has a name:
    /// a file is kept under its name made safe to show (OCTFileTools displaySafeFileName: its edges trimmed), and a
    /// file named "voice_1A2B3C4D.file.m4a " (a space after it) was a voice note by the name it was kept under.
    static func isVoiceMessage(fileName: String?, filePath: String?) -> Bool {
        if let fileName = fileName, !fileName.isEmpty {
            return OCTPushPreview.isVoiceNoteName(fileName)
        }
        return isVoiceMessagePath(filePath)
    }

    /// Strict test used ONLY to decide whether a file may be fetched WITHOUT the user asking.
    ///
    /// KHANDAQ (internal audit 2026-08-22). `isVoiceMessage` matches the marker anywhere in the
    /// name, which is right for deciding how to LABEL a bubble and wrong for deciding what to
    /// download by itself: `photo.file.m4a.jpg` satisfied it, so any accepted contact could have a
    /// file of arbitrary type and up to 20 MB written to the device over cellular data while the
    /// attachment setting said Never. The name is attacker-chosen and cannot carry that weight.
    ///
    /// So the auto-fetch test requires the exact suffix the sending side produces
    /// (`makeOutgoingFileName`), not a substring, and a size a voice note actually has.
    /// KHANDAQ (14.12.2026): labelling asks the same rule now, the one of every client
    /// (OCTPushPreview.isVoiceNoteName); the size is what fetching adds.
    static func isAutoFetchableVoiceNote(fileName: String?, fileSize: OCTToxFileSize) -> Bool {
        return OCTPushPreview.isVoiceNoteName(fileName) && fileSize > 0 && fileSize <= maxAutoFetchVoiceNoteSize
    }

    /// A minute of the AAC the recorder produces is well under 1 MB; 4 MB is generous for a voice
    /// note and small enough that abusing the exemption is not worth anyone's while.
    static let maxAutoFetchVoiceNoteSize: OCTToxFileSize = 4 * 1024 * 1024

    /// A voice note by the last part of `path`, after its last `/` (OCTPushPreview.isVoiceNoteName).
    static func isVoiceMessagePath(_ path: String?) -> Bool {
        guard let path = path, !path.isEmpty else {
            return false
        }
        let name = path.range(of: "/", options: .backwards).map { String(path[$0.upperBound...]) } ?? path
        return OCTPushPreview.isVoiceNoteName(name)
    }

    static func displayFileName(for fileName: String?) -> String {
        isVoiceMessage(fileName: fileName, filePath: nil)
            ? String(localized: "voice_message_label")
            : (fileName ?? "")
    }

    /// Outgoing voice files must use the Android-compatible suffix.
    static func makeOutgoingFileName(prefix: String = "voice") -> String {
        "\(prefix)_\(UUID().uuidString.prefix(8)).file.m4a"
    }

    static func audioDuration(at path: String) -> TimeInterval {
        // KHANDAQ (task 18, I8): read in memory in the open second space.
        guard FileManager.default.fileExists(atPath: path),
              let player = SpaceMedia.audioPlayer(path) else {
            return 0
        }

        return player.duration
    }

    /// KHANDAQ (tester 8263): the formats an audio file plays in its entry in, with the player of the voice
    /// notes (AVAudioPlayer reads them on every iOS the app runs on). Another one (.ogg, .opus, .amr...)
    /// stays a file that opens in QuickLook, which says what it is and can hand it to another app.
    static let inlineAudioExtensions: Set<String> = ["mp3", "m4a", "m4b", "aac", "wav", "aif", "aiff", "aifc", "caf", "flac"]

    /// KHANDAQ (tester 8263): a file of music or speech that plays in its entry, as a voice note does, at its
    /// own speed; it had opened in QuickLook, the screen of the system. A voice note is not one.
    static func isInlineAudioFile(fileName: String?, filePath: String?) -> Bool {
        guard !isVoiceMessage(fileName: fileName, filePath: filePath) else {
            return false
        }
        var ext = ((fileName ?? "") as NSString).pathExtension
        if ext.isEmpty {
            ext = ((filePath ?? "") as NSString).pathExtension
        }
        return inlineAudioExtensions.contains(ext.lowercased())
    }

    private static let durationCache = NSCache<NSString, NSNumber>()

    /// KHANDAQ (task 18, I9): another space opens: the lengths of its audio files go.
    static func forgetDurations() {
        durationCache.removeAllObjects()
    }

    /// The length of the audio file at `path`, read once: an entry is set up again on every reload, and a
    /// file of music is larger than a voice note. A file that is not read (yet) is not remembered.
    static func cachedAudioDuration(at path: String) -> TimeInterval {
        if let known = durationCache.object(forKey: path as NSString) {
            return known.doubleValue
        }
        let duration = audioDuration(at: path)
        if duration > 0 {
            durationCache.setObject(NSNumber(value: duration), forKey: path as NSString)
        }
        return duration
    }
}
