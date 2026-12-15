// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import MobileCoreServices
@testable import Antidote

/// Our own file or photo as a bubble (owner, 01.12.2026, bubbles): what it waits for, the bar while it moves, and the time
/// with the status mark.
class ChatOutgoingFileCellSnapshotTest: CellSnapshotTest {
    func testWaitingState() {
        verify(.waitingConfirmation)
    }

    func testWaitingForSomeoneAway() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .waitingConfirmation)
        model.personName = "Yusuf"
        model.personOnline = false
        verifyFileCell(ChatOutgoingFileCell(), model: model)
    }

    /// KHANDAQ (UX-1, NET-01): ours into a group that waits on this device for our own node, with no network: no bar, and
    /// the words of the line under the field.
    func testWaitingInAGroupForOurOwnNode() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .loading)
        ChatGroupController.waitForOwnNode(model, ownNode: .offline)
        verifyFileCell(ChatOutgoingFileCell(), model: model)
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
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done)
        model.delivered = true
        verifyFileCell(ChatOutgoingFileCell(), model: model)
    }

    /// A name that takes the whole bubble leaves the time its place beside the size, under it.
    func testALongNameLeavesTheTimeBesideTheSize() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "Minutes of the general meeting of the north gate residents, 2026.pdf")
        model.delivered = true
        verifyFileCell(ChatOutgoingFileCell(), model: model)
    }

    func testWaitingStateWithImage() {
        verifyImage(.waitingConfirmation)
    }

    func testLoadingWithImage() {
        verifyImage(.loading, progress: 0.43)
    }

    func testPausedWithImage() {
        verifyImage(.paused, progress: 0.43)
    }

    func testCancelledWithImage() {
        verifyImage(.cancelled)
    }

    func testDoneWithImage() {
        verifyImage(.done)
    }

    /// A caption of the other direction stands at the far side and its time under it; a picture of ours in a run has the
    /// inner corners of its side.
    func testAPhotoWithACaptionInsideARun() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.delivered = true
        model.seen = true
        model.previewSize = image.size
        model.caption = "مرحبا"
        model.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)
        verifyFileCell(ChatOutgoingFileCell(), model: model, preview: image)
    }

    /// The length of a video is in its top start corner, the time in its bottom end corner, both on the same plate.
    func testAVideoHasItsLengthAndItsTimeOverIt() {
        for rightToLeft in [false, true] {
            let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.mp4", bytes: 3_140_000, uti: "public.mpeg-4")
            model.delivered = true
            model.seen = true
            model.previewSize = CGSize(width: 1080, height: 1920)
            let cell = ChatOutgoingFileCell()
            cell.setupWithTheme(theme, model: model)
            cell.setButtonImage(image)
            cell.setVideoPlayOverlay()
            cell.setVideoDurationLabel("0:14")
            verifyOnTheLog(cell, style: .light, identifier: rightToLeft ? "rtl" : "ltr", rightToLeft: rightToLeft)
        }
    }

    /// A photo far taller than wide takes the box of 3:4, 300 wide, and shows its middle (docs/MEDIA-BOX.md); it stood
    /// narrower than the narrowest bubble, in the middle of it on the plate.
    func testANarrowPhotoTakesTheBoxOfThreeByFour() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.delivered = true
        model.previewSize = CGSize(width: 100, height: 1000)
        verifyFileCell(ChatOutgoingFileCell(), model: model, preview: image)
    }

    /// KHANDAQ (28.11.2026, groups-2811 SPEC item 2): our photo sent as a reply has the quote of the message it answers
    /// over it, as a text reply has.
    func testAPhotoSentAsAReplyQuotesItsMessage() {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.personName = "Yusuf"
        model.delivered = true
        model.previewSize = image.size
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Send me a photo of the gate"
        model.replyMeta = meta
        verifyFileCell(ChatOutgoingFileCell(), model: model, preview: image)
    }

    /// KHANDAQ (owner, 29.11.2026, "like WhatsApp, with a ruler and a round knob"): our voice note has the knob of
    /// theirs, at the start of a note not played yet and halfway through one paused there, in the light and in the
    /// dark.
    func testVoiceNote() {
        verifyVoiceNote(ChatOutgoingFileCell(), model: voiceNote(), at: 0)
    }

    func testVoiceNotePausedHalfway() {
        verifyVoiceNote(ChatOutgoingFileCell(), model: voiceNote(), at: 0.5)
    }

    func testVoiceNoteInTheDark() {
        verifyVoiceNoteInTheDark(ChatOutgoingFileCell(), model: voiceNote(), at: 0)
    }

    func testVoiceNotePausedHalfwayInTheDark() {
        verifyVoiceNoteInTheDark(ChatOutgoingFileCell(), model: voiceNote(), at: 0.5)
    }
}

private extension ChatOutgoingFileCellSnapshotTest {
    func verify(_ state: ChatGenericFileCellModel.State, progress: Float? = nil) {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: state)
        model.personName = "Yusuf"
        verifyFileCell(ChatOutgoingFileCell(), model: model, progress: progress)
    }

    func verifyImage(_ state: ChatGenericFileCellModel.State, progress: Float? = nil) {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: state, name: "icon.png", bytes: 3_140, uti: kUTTypePNG as String)
        model.personName = "Yusuf"
        model.previewSize = image.size
        verifyFileCell(ChatOutgoingFileCell(), model: model, progress: progress, preview: image)
    }

    /// Our voice note to one person, delivered.
    func voiceNote() -> ChatOutgoingFileCellModel {
        let model = voiceEntry(ChatOutgoingFileCellModel())
        model.personName = "Yusuf"
        model.delivered = true
        return model
    }
}
