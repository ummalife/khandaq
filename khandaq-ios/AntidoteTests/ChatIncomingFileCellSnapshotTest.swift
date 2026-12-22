// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import MobileCoreServices
@testable import Antidote

/// A file, a photo or a voice note someone sends us, as a bubble (owner, 01.12.2026, bubbles): the name and the size, the
/// bar and what is left while it moves, and the action it waits for.
class ChatIncomingFileCellSnapshotTest: CellSnapshotTest {
    func testWaitingState() {
        verify(.waitingConfirmation)
    }

    func testLoading() {
        verify(.loading, progress: 0.43)
    }

    func testPaused() {
        verify(.paused, progress: 0.43)
    }

    func testCancelled() {
        verify(.cancelled)
    }

    func testDone() {
        verify(.done)
    }

    func testDoneWithImage() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.previewSize = image.size
        model.caption = "The gate at the north end"
        verifyFileCell(ChatIncomingFileCell(), model: model, preview: image)
    }

    func testVoiceNote() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "voice.m4a", bytes: 48_000, uti: "com.apple.m4a-audio")
        model.isVoiceMessage = true
        model.voiceDuration = 14
        verifyFileCell(ChatIncomingFileCell(), model: model)
    }

    /// KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): a file a search of the conversation found by its name, with its
    /// caption: the places of the query in both, in the kit's mark, as the words of a bubble show them.
    func testAFileFoundByItsNameShowsThePlacesOfTheQuery() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "route-plan.pdf")
        model.caption = "The plan for Friday"
        model.searchHighlight = "plan"
        verifyFileCell(ChatIncomingFileCell(), model: model)
    }

    /// KHANDAQ (28.11.2026, groups-2811 SPEC item 2): a voice note sent as a reply has the quote of the message it
    /// answers over it, as a text reply has.
    func testVoiceNoteSentAsAReplyQuotesItsMessage() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "voice.m4a", bytes: 48_000, uti: "com.apple.m4a-audio")
        model.isVoiceMessage = true
        model.voiceDuration = 14
        model.replyMeta = replyQuote()
        verifyFileCell(ChatIncomingFileCell(), model: model)
    }

    /// VoiceOver says whom and what the voice note answers before it says the note.
    func testAVoiceNoteSentAsAReplySaysWhatItAnswersFirst() throws {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "voice.m4a", bytes: 48_000, uti: "com.apple.m4a-audio")
        model.isVoiceMessage = true
        model.voiceDuration = 14
        model.replyMeta = replyQuote()
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)

        let quote = try XCTUnwrap(MessageReplyHelper.spokenQuote(replyQuote()))
        XCTAssertTrue(quote.contains("Yusuf") && quote.contains("Are we still on for tonight?"), quote)
        let value = (cell.accessibilityElements?.first as? UIAccessibilityElement)?.accessibilityValue ?? ""
        XCTAssertTrue(value.hasPrefix(quote + ", " + String(localized: "air_voice_spoken")), "VoiceOver says: \(value)")
    }

    /// A file on the way keeps Pause and Cancel side by side, alone, with a reply and in a cell that showed a reply
    /// before: a quote kept hidden in the body left them laid out at a stale width, Cancel at the far end. KHANDAQ
    /// (redesign v2, C05 files): they are the kit's glyph buttons now, 8 apart.
    func testPauseAndCancelStaySideBySideWithAndWithoutAReply() throws {
        let reused = ChatIncomingFileCell()
        for (cell, replies) in [(ChatIncomingFileCell(), [false]), (ChatIncomingFileCell(), [true]), (reused, [true, false])] {
            for reply in replies {
                let model = fileEntry(ChatIncomingFileCellModel(), state: .loading)
                model.replyMeta = reply ? replyQuote() : nil
                cell.setupWithTheme(theme, model: model)
                let progressObject = MockedChatProgressProtocol()
                cell.progressObject = progressObject
                progressObject.updateProgress?(0.43)
                layoutAsTheLogDoes(cell)
            }
            let what = replies.map { $0 ? "a reply" : "a file" }.joined(separator: " after ")
            let pause = try XCTUnwrap(firstView(in: cell, identifier: "air.file.pause"), what)
            let cancel = try XCTUnwrap(firstView(in: cell, identifier: "air.file.cancel"), what)
            let pauseFits = pause.sizeThatFits(CGSize(width: 200, height: 200)).width
            XCTAssertEqual(pause.bounds.width, pauseFits, accuracy: 0.5, "Pause hugs its word: \(what)")
            let gap = cancel.convert(cancel.bounds, to: cell).minX - pause.convert(pause.bounds, to: cell).maxX
            XCTAssertEqual(gap, KQSpace.x8, accuracy: 0.5, "Cancel follows Pause: \(what)")
            XCTAssertEqual(cancel.convert(cancel.bounds, to: cell).midY, pause.convert(pause.bounds, to: cell).midY, accuracy: 0.5,
                           "Cancel is beside Pause: \(what)")
        }
    }

    private func firstView(in root: UIView, identifier: String) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for view in root.subviews {
            if let found = firstView(in: view, identifier: identifier) {
                return found
            }
        }
        return nil
    }

    private func replyQuote() -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Yusuf"
        meta.previewText = "Are we still on for tonight?"
        return meta
    }

    func testVoiceNoteWaitsForAccept() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .waitingConfirmation, name: "voice.m4a", bytes: 48_000, uti: "com.apple.m4a-audio")
        model.isVoiceMessage = true
        verifyFileCell(ChatIncomingFileCell(), model: model)
    }

    /// KHANDAQ (owner, 29.11.2026, "like WhatsApp, with a ruler and a round knob"): the knob of a note paused
    /// halfway stands in the middle of the wave, on the edge of the part played; testVoiceNote has it at the start
    /// of a note not played yet.
    func testVoiceNotePausedHalfway() {
        verifyVoiceNote(ChatIncomingFileCell(), model: voiceEntry(ChatIncomingFileCellModel()), at: 0.5)
    }

    /// In the dark the knob is in the light ink of the part played, at the start and halfway.
    func testVoiceNoteInTheDark() {
        verifyVoiceNoteInTheDark(ChatIncomingFileCell(), model: voiceEntry(ChatIncomingFileCellModel()), at: 0)
    }

    func testVoiceNotePausedHalfwayInTheDark() {
        verifyVoiceNoteInTheDark(ChatIncomingFileCell(), model: voiceEntry(ChatIncomingFileCellModel()), at: 0.5)
    }

    /// Under a finger the knob grows to 18 points and the length says the time under it: 0:04 of the 14 seconds.
    func testVoiceNoteUnderAFinger() {
        verifyVoiceNote(ChatIncomingFileCell(), model: voiceEntry(ChatIncomingFileCellModel()), at: 0.3, dragged: true)
    }

    /// KHANDAQ (tester 21.11, 8255): a file of another member of a group, alone in its run: their name over it and
    /// their tile beside it, level with its bottom, as beside a text.
    func testGroupFileOfAnotherMemberHasTheirTile() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done)
        model.authorText = "Bilal"
        model.authorColor = AirTone.color(at: 4)
        model.authorTile = AirAuthorTile(style: .person(initials: "B", tone: 4), shows: true, onTap: nil)
        verifyFileCell(ChatIncomingFileCell(), model: model)
    }

    /// A photo of another member at the end of their run: the preview gives way to the column of the tile.
    func testGroupPhotoOfAnotherMemberHasTheirTile() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.previewSize = image.size
        model.authorTile = AirAuthorTile(style: .person(initials: "B", tone: 4), shows: true, onTap: nil)
        verifyFileCell(ChatIncomingFileCell(), model: model, preview: image)
    }

    // MARK: KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the box of their video, before its bytes and once here.

    /// A video before its bytes that waits for its tap: Play in the middle of its box.
    func testAVideoBeforeItsBytesWaitsForItsTap() {
        verifyFileCell(ChatIncomingFileCell(), model: videoBox(.waitingConfirmation))
    }

    /// One on its way: the ring of the share that came, as the bar under it.
    func testAVideoBeforeItsBytesComes() {
        verifyFileCell(ChatIncomingFileCell(), model: videoBox(.loading), progress: 0.43)
    }

    /// One that stopped coming: Download again.
    func testAVideoBeforeItsBytesStopped() {
        verifyFileCell(ChatIncomingFileCell(), model: videoBox(.cancelled))
    }

    /// A video that is here, no frame of which could be read: Play on the plate of a video.
    func testAVideoThatIsHereWithNoFrame() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "lesson.mp4", bytes: 48_000_000,
                              uti: "public.mpeg-4")
        model.previewSize = CGSize(width: 4, height: 3)
        verifyVideo(model, frame: nil)
    }

    /// A video that is here over a light frame, as the owner's of 22.12.2026 was: Play stands out on it, its length in
    /// its corner.
    func testAVideoThatIsHereOverALightFrame() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "lesson.mp4", bytes: 48_000_000,
                              uti: "public.mpeg-4")
        model.previewSize = CGSize(width: 360, height: 416)
        // No `throws` on a test with pictures: its selector would end in "AndReturnError:", a colon in their names.
        guard let scene = try? ChatPhotoTests.scene(360, 416, light: true) else {
            XCTFail("no light frame of 360 by 416")
            return
        }
        verifyVideo(model, frame: UIImage(cgImage: scene))
    }
}

private extension ChatIncomingFileCellSnapshotTest {
    func verify(_ state: ChatGenericFileCellModel.State, progress: Float? = nil) {
        verifyFileCell(ChatIncomingFileCell(), model: fileEntry(ChatIncomingFileCellModel(), state: state), progress: progress)
    }

    /// A video of theirs of 48 MB before its bytes, in the box of a video (section 11.1).
    func videoBox(_ state: ChatGenericFileCellModel.State) -> ChatIncomingFileCellModel {
        let model = fileEntry(ChatIncomingFileCellModel(), state: state, name: "lesson.mp4", bytes: 48_000_000,
                              uti: "public.mpeg-4")
        model.placeholder = .video
        model.previewSize = LargeFileRules.boxBeforeShape(of: .video)
        return model
    }

    /// A video that is here as the chat draws it (ChatPrivateController.maybeLoadImageForCellAtPath): Play at once, and
    /// its frame and its length once they are read, where they can be.
    func verifyVideo(_ model: ChatGenericFileCellModel, frame: UIImage?, file: StaticString = #filePath, line: UInt = #line) {
        verifyRow({
            let cell = ChatIncomingFileCell()
            cell.setupWithTheme(theme, model: model)
            cell.setVideoPlayOverlay()
            if let frame = frame {
                cell.setButtonImage(frame)
                cell.setVideoPlayOverlay()
                cell.setVideoDurationLabel(String(timeInterval: 12))
            }
            return cell
        }, file: file, line: line)
    }
}
