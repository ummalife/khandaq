// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class ChatGenericFileCellModel: ChatMovableDateCellModel {
    enum State {
        case waitingConfirmation
        /// KHANDAQ (0.2.57): the transfer was under way when the connection went; it goes on by itself from
        /// `transferProgress` once the person is back (OCTMessageFilePausedByConnection).
        case waitingConnection
        case loading
        case paused
        case cancelled
        case done
    }

    /// KHANDAQ (0.2.57): the state of a file that waits for an accept. One the lost connection cut
    /// (`cutByConnection`) waits for the connection with its bar until it is offered again: ours, offered again
    /// while the person is online (`offered`: it has a transfer again), waits for them to accept it.
    static func waitingState(cutByConnection: Bool, outgoing: Bool, offered: Bool) -> State {
        return (cutByConnection && !(outgoing && offered)) ? .waitingConnection : .waitingConfirmation
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the state of a group file under way. One whose other end is not
    /// in the group (`cutByConnection`, OCTMessageFilePausedByConnection) waits for it with its bar and goes on by
    /// itself once it is back: a member's whose sender left, and ours whose members all left in the middle of its send.
    static func groupLoadingState(cutByConnection: Bool) -> State {
        return cutByConnection ? .waitingConnection : .loading
    }

    var state: State = .waitingConfirmation
    var fileName: String?
    var fileSize: String?
    var fileSizeBytes: Int64 = 0
    var fileUTI: String?
    /// KHANDAQ: Telegram-style caption rendered under the media in the same cell.
    var caption: String?
    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the query of an open search, highlighted in the caption.
    var searchHighlight: String?
    /// KHANDAQ (task 24): the caption was edited: the time says "edited", as a text's does.
    var captionEdited = false
    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): the caption is ours and did not go with its file:
    /// "not sent" under its words, and VoiceOver says so after them.
    var captionNotSent = false
    /// KHANDAQ (inbox #137): "Preview only: ..." for a picture a new member got as a preview (rule 31); nil otherwise.
    var previewOnlyNote: String?
    /// KHANDAQ (28.11.2026): the message a file sent as a reply answers, quoted over the attachment (ChatReplyQuoting).
    var replyMeta: MessageReplyHelper.ReplyMeta?
    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): whom a forwarded file, album or circle came
    /// from, "Forwarded from" and the name over it, from its line (ForwardLineLog, ForwardHeaders.shownLine); nil for
    /// none.
    var forwardedLine: String?
    var onReplyQuoteTap: (() -> Void)?
    /// KHANDAQ (#192, 0.2.61): the reactions under the file, photo or voice note, as chips; none for none.
    var reactionChips: [AirReactionChip] = []
    /// The reactions in words ("❤️ 2  👍"), nil for none: what VoiceOver says of the chips.
    var reactionsDisplay: String? {
        return ChatReactionsFormat.display(of: reactionChips)
    }

    var startLoadingHandle: (() -> Void)?
    /// KHANDAQ (02.12.2026, inbox #106): the file is of Khandaq Community, here already, and waits for the tap
    /// (KhandaqCommunity.shapeEntry): `startLoadingHandle` shows it, so the entry says Show, not Accept, which told of
    /// a file still to come.
    var showsOnTap = false
    var cancelHandle: (() -> Void)?
    var retryHandle: (() -> Void)?
    var pauseOrResumeHandle: (() -> Void)?
    var openHandle: (() -> Void)?
    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the person asked for this video of theirs before its bytes (a tap
    /// on its box, Accept, Resume, Download again): a screen reader hears when it is all here (TheirVideosAskedFor); nil
    /// for any other file.
    var askedForHandle: (() -> Void)?

    // KHANDAQ (redesign stage 3, E8): the entry in the transcript.
    /// The size of the photo or video preview, known before the image is loaded so the row has its
    /// height at once; nil for a file shown by its name.
    var previewSize: CGSize?
    /// The other person of a conversation with one person, for "Waits for Yusuf to come online"; nil
    /// in a group.
    var personName: String?
    var personOnline = true
    /// KHANDAQ (inbox #106, task 14): a file of the person asked for again that they did not offer again in time.
    var notSentAgain = false
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a file of a group's history whose author
    /// nobody confirmed: its notes say "its sender" (AirFileEntryText.make), and personName is nil.
    var senderNamesNobody = false
    /// KHANDAQ (UX-1, NET-01): the state of our own node while our file into a group waits on this device for it
    /// (ChatGroupController.waitForOwnNode): the entry says it in the words of the line under the field. Nil otherwise.
    var ownNodeWait: AirNetworkState?
    /// KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs drawn as media before its bytes
    /// are here: its box (previewSize) with a mark in its middle and nothing of the file; nil for the rest.
    var placeholder: LargeFileRules.TheirFileKind?
    /// KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the poster the BEGIN of that file sent, blurred, and
    /// the length of a video it said; nil when it said none (and the poster in Khandaq Community before Show).
    var beforePoster: UIImage?
    var beforeLength: String?
    /// KHANDAQ (task 24, section 11.2): why a file of theirs stopped coming, said by its entry; nil when nothing is said.
    var stoppedNote: LargeFileRules.StoppedNote?
    /// KHANDAQ (MED-14): a video of ours being made smaller before it goes (VideoPreparationEntryView): its line says so
    /// in place of what moved. Nil for the rest.
    var preparingNote: String?
    /// The share already moved, for the bar before the first progress report (a group keeps it).
    var transferProgress: Float = 0
    /// KHANDAQ (task 14, part 2): the id of the message of the file, whose line of a file under way outlives the cells
    /// that show it (AirTransferLines); nil for an entry without one.
    var transferId: String?

    var isVoiceMessage = false
    var voiceMessageId: String?
    var voiceTransferProgress: Float = 0
    var voiceDuration: TimeInterval = 0
    var voicePlayToggleHandle: (() -> Void)?
    // KHANDAQ (Android parity): scrub the voice note (the share 0 to 1 along the wave)
    var voiceSeekHandle: ((Float) -> Void)?

    /// KHANDAQ (tester 8263): an audio file that is here (VoiceMessageHelper.isInlineAudioFile), not a voice
    /// note: it plays in its entry with the player of the voice notes and the voice handles, at its own
    /// speed, and keeps its name row, a tap on which opens it in QuickLook (share, save, another app).
    var isAudioFile = false

    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): a circle, by its tag: its length; nil for any other file.
    var circleMs: Int?
    /// The file of a circle that can play: theirs once it came whole, ours from the start; nil before.
    var circlePath: String?

    /// The entry has the player: a voice note, or an audio file.
    var playsInline: Bool {
        return isVoiceMessage || isAudioFile
    }

    /// KHANDAQ (task 26, #893): the actions of the entry do nothing once `alive` says the conversation's managers went.
    func guardHandles(_ alive: @escaping () -> Bool) {
        func guarded(_ handle: (() -> Void)?) -> (() -> Void)? {
            guard let handle = handle else {
                return nil
            }
            return {
                if alive() {
                    handle()
                }
            }
        }
        startLoadingHandle = guarded(startLoadingHandle)
        cancelHandle = guarded(cancelHandle)
        retryHandle = guarded(retryHandle)
        pauseOrResumeHandle = guarded(pauseOrResumeHandle)
        openHandle = guarded(openHandle)
        askedForHandle = guarded(askedForHandle)
    }
}
