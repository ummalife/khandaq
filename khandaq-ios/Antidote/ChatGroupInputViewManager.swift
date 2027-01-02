// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import Foundation
import MobileCoreServices
import Photos
import PhotosUI
import UIKit

/// KHANDAQ (large media): photos are prepared for a group (scaled, encoded as JPEG) here, one after
/// another, off the main queue.
fileprivate let groupImageEncodeQueue = DispatchQueue(label: "khandaq.group.image.encode", qos: .userInitiated)

class ChatGroupInputViewManager: NSObject {
    fileprivate var chat: OCTChat!
    fileprivate weak var inputView: ChatInputView?
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups!
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!
    fileprivate weak var presentingViewController: UIViewController!
    /// KHANDAQ (review 0.2.56): the video this group prepares, by its entry (VideoPreparationBoard, MED-14) and its
    /// preparation. The preprocessor and the board serve every chat: this one stops and takes away only its own.
    fileprivate var videoSend: (banner: Int, preparation: Int)?
    fileprivate var isVideoSendInProgress: Bool {
        return videoSend != nil
    }
    fileprivate let voiceRecorder = GroupVoiceMessageRecorder()
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): the circles of this group, recorded with the button switched to the
    /// camera and sent with their tag as the group file's id.
    fileprivate lazy var videoSession: VideoMessageSession = {
        let session = VideoMessageSession(host: presentingViewController?.view, presenter: presentingViewController,
                                          field: inputView) { [weak self] circle in
            self?.sendCircle(circle)
        }
        session.onMinute = { [weak self] in
            self?.inputView?.endRecordingAtTheMinute()
        }
        session.onCannotRecord = { [weak self] in
            self?.inputView?.abortActiveRecordingIfNeeded()
        }
        return session
    }()
    fileprivate var voiceHold = VoiceHoldGate()
    /// KHANDAQ (task 48): the draft is written once the field rests, as in a chat with a person (ChatTypingPause), not
    /// at each character.
    fileprivate let typingPause = ChatTypingPause()

    var outgoingTextComposer: ((String) -> String)?
    /// KHANDAQ (28.11.2026): the caption of media: the block of the members it mentions, never a reply's header, which
    /// went with the file (fileReplyHeaderTaker). nil sends the caption as it is.
    var captionTextComposer: ((String) -> String)?
    /// KHANDAQ (28.11.2026): the reply a file sent now carries, once per send, at the person's action (a voice note
    /// recorded, Send under a picked file or on the preview): it closes the reply bar and gives the header the first
    /// file of the send goes with (ChatReplyController.takeFileReplyHeader); nil while no reply is chosen.
    var fileReplyHeaderTaker: (() -> String?)?
    /// KHANDAQ (28.11.2026): while a message of yours is edited in the field, the send button saves it and the draft
    /// of the group stays the one the field held before (ChatMessageEditor).
    weak var messageEditor: ChatMessageEditor?
    /// KHANDAQ (task 14, part 2): the cap of a group file this device sends (LargeFileRules.groupSendCapBytes): 2 GiB
    /// with v2 sending on (MED-16), 200 MiB with it off. A test sets either cap to reach its path.
    var groupSendCapBytes = LargeFileRules.groupSendCapBytes()
    /// KHANDAQ (task 14, part 2): told the question before a long send as it comes up, for a test.
    var longSendAsked: ((AirLongSend.Question) -> Void)?
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47, decision 5): the place of the screen the field writes in.
    /// A topic's field shows and keeps the topic's own draft (ForumTopicScreens.draft); General's, the feed's and that of
    /// a group without topics, General's (OCTChat.enteredText), as before topics.
    let place: ForumTopicPlace
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, 12.2 rules 2 and 3): the topic the text of the field goes
    /// into, asked as Send is pressed, before the reply is taken into the text (outgoingTextComposer): that of the
    /// message its reply answers, else the place's (ForumTopicPlace.sendsInto); nil, or none set, for General. Its
    /// block opens every part, which holds the 1348 bytes left after it.
    var outgoingTopic: (() -> String?)?
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): the topic of the place on screen, which the location
    /// pin goes into, as it takes no reply; nil, or none set, for General.
    var placeTopic: (() -> String?)?
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 57 and 58): on the feed, the draft of the place that keeps
    /// the field's text and the reply over it, for this opening (ForumTopicFeedDraft); nil on any other place.
    private(set) var feedDraft: ForumTopicFeedDraft?
    /// KHANDAQ (GRP-16, rules 57 and 58): the reply over the field now, which the feed keeps with its text, and a text
    /// of the feed that did not go comes back with; nil, or none set, for none.
    var pendingReply: (() -> MessageReplyHelper.ReplyMeta?)?
    /// KHANDAQ (GRP-16, rule 58): puts the reply of a text of the feed that did not go back over the field, which holds
    /// that text again.
    var replyBack: ((MessageReplyHelper.ReplyMeta) -> Void)?

    init(inputView: ChatInputView,
         chat: OCTChat,
         submanagerGroups: OCTSubmanagerGroups,
         submanagerObjects: OCTSubmanagerObjects,
         presentingViewController: UIViewController,
         place: ForumTopicPlace = .group) {

        self.chat = chat
        self.place = place
        self.inputView = inputView
        self.submanagerGroups = submanagerGroups
        self.submanagerObjects = submanagerObjects
        self.presentingViewController = presentingViewController

        super.init()

        inputView.delegate = self
        let opened = ForumTopicScreens.draft(of: place, in: chat)
        inputView.text = opened ?? ""
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 58): an opening of the feed starts from the draft of
        // General, the text the field holds now.
        if place == .feed {
            feedDraft = ForumTopicFeedDraft(chat: chat, opened: opened, objects: submanagerObjects)
        }
        // KHANDAQ (redesign v2, C04): the live wave of a voice recording reads the recorder's own level on the timer's
        // tick (GroupVoiceMessageRecorder.currentLevel): nil while paused or with nothing recording.
        inputView.recordingLevel = { [weak self] in
            return self?.voiceRecorder.currentLevel()
        }
        inputView.cameraButtonEnabled = true
        inputView.voiceButtonEnabled = true
        // KHANDAQ (task 26): circles go into a group as any group file.
        inputView.videoMessagesEnabled = true
        // KHANDAQ (0.2.60): a pasted photo goes through the preview, as one from the library; up to as many as one
        // send takes (wave 1, 30.11.2026). KHANDAQ (task 14, 03.12.2026): the preview takes that many and says why it
        // left the rest out, as for a person's chat (DESIGN-media-albums.md 1.1).
        inputView.onPasteImages = { [weak self] images in
            self?.presentMediaPreview(items: images.map { .image($0, fileName: nil) })
        }
    }

    deinit {
        // KHANDAQ (task 48): a draft typed less than the pause ago is written as the field goes.
        if typingPause.isWaiting {
            saveEnteredText()
        }
    }

    /// The draft of the group, what the field holds, written now: once the field rests (ChatTypingPause), as the screen
    /// leaves (ChatGroupController), after a send. Nothing waits for the pause after it. KHANDAQ (GRP-16, rule 47): the
    /// draft of the place of the screen (ForumTopicScreens.keepDraft).
    func saveEnteredText() {
        typingPause.stop()
        // KHANDAQ (task 48): written once the field rests, the draft may come after the group was left or deleted, or
        // after the profile's managers or the field went (all held weakly): a field gone leaves the draft written
        // before it, as in a chat with a person.
        // KHANDAQ (28.11.2026): while the field holds an edit, the draft is what it held before.
        guard let submanagerObjects = submanagerObjects, !chat.isInvalidated,
              let text = messageEditor?.draftWhileEditing ?? inputView?.text else {
            return
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 57): the feed's with the reply over it, into the draft of
        // one place (ForumTopicFeedDraft); after a send, the field empty and the reply taken, the draft that held the
        // text loses it.
        if let feed = feedDraft {
            feed.save(text, reply: pendingReply?() ?? nil)
            return
        }
        ForumTopicScreens.keepDraft(text, of: place, in: chat, objects: submanagerObjects)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 53 and 60): whether `topic` takes nothing of ours now
    /// (ForumTopicScreens.closedToUs); if so, the line under the field says "The topic is closed", and nothing is sent.
    fileprivate func refusedAsClosed(_ topic: String?) -> Bool {
        guard let chat = chat, ForumTopicScreens.closedToUs(topic, in: chat, groups: submanagerGroups) else {
            return false
        }
        inputView?.hintView?.showNotice(String(localized: "air_forum_topic_closed"))
        return true
    }
}

extension ChatGroupInputViewManager: ChatInputViewDelegate {
    func chatInputViewRecordingDidLock(_ view: ChatInputView) {
        if view.recordingIsVideo {
            videoSession.recordingLocked()
        }
    }

    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): a circle goes into the group as any group file, its tag as
    /// the file's id, with the reply the field holds.
    fileprivate func sendCircle(_ circle: VideoMessageOutgoing) {
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 8): a circle is media: the dates of its container go too.
        guard OutgoingMedia.cleanCircle(atPath: circle.path) else {
            circle.discard()
            UIAlertController.showErrorWithMessage(String(localized: "video_send_preparation_failed"), retryBlock: nil)
            return
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, 12.4 rule 13): into the topic of the message its reply
        // answers, else the place's, read before the reply is taken; its tag carries it.
        let topic: String? = outgoingTopic?() ?? nil
        // KHANDAQ (GRP-16, rules 53 and 60): none into a topic closed to us.
        guard !refusedAsClosed(topic) else {
            circle.discard()
            return
        }
        if sendFileAtPath(circle.path, replyHeader: fileReplyHeaderTaker?(),
                          msgIdHex: ForumTopicWriting.fileId(circle.tagHex, in: topic)) {
            AlertAudioPlayer.shared.playMessageSent()
        }
        // The core moved the file into its uploads: what is left of it here goes.
        circle.discard()
    }

    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {
        if view.recordingIsVideo {
            videoSession.recordingBegan()
            return
        }
        // Stage 5: with the microphone denied the hold sent nothing, without a word; it says why and
        // offers Settings, as a call does (E9, E21). The first hold asks iOS, and the answer comes after
        // the hold: the recording starts only while the hold is on (VoiceHoldGate).
        let hold = voiceHold.begin()
        MediaPermission.requestMicrophoneAccess(from: presentingViewController) { [weak self, weak view] granted in
            guard granted else {
                // KHANDAQ (UX-1, MED-05): a recording begun by a tap stays on the bar until it is ended; with the
                // microphone not allowed nothing records, so the bar goes.
                view?.abortActiveRecordingIfNeeded()
                return
            }
            guard let self = self, self.voiceHold.mayRecord(for: hold) else {
                return
            }

            do {
                try self.voiceRecorder.startRecording()
            }
            catch {
                handleErrorWithType(.sendFileToFriend, error: error as NSError)
            }
        }
    }

    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {
        if view.recordingIsVideo {
            videoSession.recordingEnded(cancelled: cancelled, locked: view.lastRecordingWasLocked)
            return
        }
        voiceHold.end()
        if cancelled {
            voiceRecorder.cancelRecording()
            return
        }
        // KHANDAQ (#voice-iphone11): send only the FINALIZED recording (delegate callback).
        voiceRecorder.finishRecording { [weak self] url in
            guard let self = self, let url = url else {
                return
            }
            // KHANDAQ (28.11.2026): a voice note recorded with the reply bar open answers that message.
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, 12.4 rule 12): it goes into the topic of that
            // message, else the place's, read before the reply is taken, its id the topic tag.
            let topic: String? = self.outgoingTopic?() ?? nil
            // KHANDAQ (GRP-16, rules 53 and 60): none into a topic closed to us; the recording goes.
            guard !self.refusedAsClosed(topic) else {
                try? FileManager.default.removeItem(at: url)
                return
            }
            if self.sendFileAtPath(url.path, replyHeader: self.fileReplyHeaderTaker?(),
                                   msgIdHex: ForumTopicWriting.fileId(nil, in: topic)) {
                AlertAudioPlayer.shared.playMessageSent()
            }
        }
    }

    // KHANDAQ (tester 8249): pause and resume of a hands-free recording.
    func chatInputViewVoiceRecordDidPause(_ view: ChatInputView) {
        voiceRecorder.pauseRecording()
    }

    func chatInputViewVoiceRecordDidResume(_ view: ChatInputView) {
        voiceRecorder.resumeRecording()
    }

    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 53 and 60): nothing is picked for a topic closed to us,
        // that of the message the reply answers, else the place's.
        let topic: String? = outgoingTopic?() ?? nil
        guard !refusedAsClosed(topic) else {
            return
        }
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): the menu of the paperclip of a chat with a person, Gallery,
        // Camera, File, Location; it was the system's sheet, Camera first. KHANDAQ (redesign stage 3, E8): the size a
        // group takes is said over the items, before a file is chosen, not only in the refusal after it.
        let kinds = ChatAttachMenu.items(camera: ChatAttachMenu.deviceHasCamera, location: true)
        let items = AttachmentMenuController.items(for: kinds) { [weak self] kind in
            guard let self = self else {
                return
            }
            switch kind {
                case .gallery:
                    self.presentPhotoLibraryPicker()
                case .camera:
                    self.presentCameraPicker()
                case .file:
                    self.presentDocumentPicker()
                case .location:
                    LocationSharingCoordinator.shared.shareCurrentLocationOnce(to: self)
            }
        }
        let note = ChatAttachMenu.showsGroupLimit(inGroup: true) ? AirFileLimits.groupHint : nil
        let menu = AttachmentMenuController(theme: ThemeAppearance.resolvedTheme(), items: items, note: note,
                                            sourceView: cameraView)
        presentingViewController.present(menu, animated: true, completion: nil)
    }

    private func presentCameraPicker() {
        MediaPermission.requestCameraAccess(from: presentingViewController) { [weak self] granted in
            guard granted, let self = self else {
                return
            }

            let controller = UIImagePickerController()
            controller.delegate = self
            controller.sourceType = .camera
            controller.mediaTypes = [kUTTypeImage as String, kUTTypeMovie as String]
            // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): the camera records at its highest, and the
            // video is fitted into the box of Camera quality before it goes (RecordedVideoShrink). It recorded at medium.
            controller.videoQuality = .typeHigh
            self.presentingViewController.present(controller, animated: true, completion: nil)
        }
    }

    func chatInputViewSendButtonPressed(_ view: ChatInputView) {
        if let editor = messageEditor, editor.isEditing {
            editor.submit()
            return
        }
        let text = view.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else {
            return
        }

        // KHANDAQ (GRP-16, rule 53): read before the composer takes the reply into the text.
        let topic: String? = outgoingTopic?() ?? nil
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 53 and 60): a topic closed to us takes nothing of ours, a
        // reply into it begun before it closed either: the text stays in the field with its reply; with the reply taken
        // off, it goes to the place on screen.
        guard !refusedAsClosed(topic) else {
            return
        }
        // KHANDAQ (GRP-16, rule 58): the reply of the text, with which one of the feed that did not go comes back.
        let reply: MessageReplyHelper.ReplyMeta? = pendingReply?() ?? nil
        let outgoing = outgoingTextComposer?(text) ?? text

        // KHANDAQ (long texts): toxcore refuses a group message longer than 1372 bytes, so a longer text
        // goes as several, in order.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): as the messages of section 2, of up to 4096 characters each, the
        // header of a reply and the block of the members it mentions in the first and counted in none, each in parts of
        // up to 1372 bytes cut as 7.2 says, handed to the group whole with the time it was written (GroupWholeSend).
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): in a topic each part holds 1348 bytes, its
        // block opening it.
        sendWhole(outgoing,
                  as: AirTextLimit.groupMessages(ofComposed: outgoing, body: text,
                                                 room: AirGroupComposeLimit.room(inTopic: topic)),
                  topic: topic,
                  reply: reply,
                  clearing: view)
    }

    /// Hands `outgoing` to the group whole as `messages` (GroupWholeSend), into `topic` (nil: General). With `view`,
    /// the field it was typed in: the field is cleared once the text was taken, and a part refused after the first puts
    /// the words from that part on back into it (docs/LONG-TEXTS.md 7.1). KHANDAQ (GRP-16, docs/DESIGN-group-topics.md
    /// rules 57 and 58): on the feed what did not go, from the first part on too, goes back with `reply`, the reply of
    /// the text, to the draft rule 58 gives it (feedTextBack).
    private func sendWhole(_ outgoing: String, as messages: [AirTextLimit.GroupCut], topic: String? = nil,
                           reply: MessageReplyHelper.ReplyMeta? = nil, clearing view: ChatInputView? = nil) {
        guard let groups = submanagerGroups, let chat = chat, !chat.isInvalidated else {
            return
        }
        let whole = outgoing as NSString
        let rows = messages.flatMap { $0.parts }
        GroupWholeSend.send(outgoing, as: messages, to: chat, with: groups, topic: topic, taken: {
            guard let view = view else {
                return
            }
            DispatchQueue.main.async {
                view.text = ""
                self.saveEnteredText()
                // KHANDAQ (sounds, 29.11.2026): message_out, once for the send (docs/SOUNDS.md, rule 2).
                AlertAudioPlayer.shared.playMessageSent()
            }
        }, refused: { part, error in
            DispatchQueue.main.async {
                if let view = view, let feed = self.feedDraft {
                    // The first part refused: the field still holds the whole text, as it was typed.
                    if part == 0 {
                        self.feedTextBack(view.text, reply: reply, feed: feed, field: view)
                    }
                    else if rows.indices.contains(part) {
                        self.feedTextBack(whole.substring(from: rows[part].lowerBound), reply: reply, feed: feed,
                                          field: view)
                    }
                }
                else if let view = view, part > 0, rows.indices.contains(part) {
                    view.text = whole.substring(from: rows[part].lowerBound)
                    self.saveEnteredText()
                }
                // E21: without an error the words still say what failed.
                handleErrorWithType(.sendMessageToFriend, error: error as NSError?)
            }
        })
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): `text` of the feed that did not go, and
    /// `reply`, the reply it answered: the drafts that held the field's text lose it, as after a send, and it goes to
    /// the draft rule 58 gives it (ForumTopicFeedDraft.refused). The field holds it again only when that is General's,
    /// the feed's own, the reply of a topic back over it; else the field is empty, and the topic's screen shows it.
    private func feedTextBack(_ text: String, reply: MessageReplyHelper.ReplyMeta?, feed: ForumTopicFeedDraft,
                              field view: ChatInputView) {
        feed.sent()
        guard feed.refused(text, reply: reply) == .general else {
            view.text = ""
            return
        }
        if let reply = reply, ForumTopicFeedDraft.answersTopic(reply) {
            replyBack?(reply)
        }
        view.text = text
        feed.took()
    }

    func chatInputViewTextDidChange(_ view: ChatInputView) {
        // KHANDAQ (task 48): written once the field rests (saveEnteredText), not at each character.
        typingPause.restart { [weak self] in
            self?.saveEnteredText()
        }
    }
}

extension ChatGroupInputViewManager: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String: Any]) {
        picker.dismiss(animated: true, completion: nil)

        let mediaType = info[UIImagePickerControllerMediaType] as? String ?? kUTTypeImage as String

        if isMovieMediaType(mediaType) {
            sendMovie(imagePickerInfo: info, recordedHere: picker.sourceType == .camera)
            return
        }

        if let image = (info[UIImagePickerControllerEditedImage] ?? info[UIImagePickerControllerOriginalImage]) as? UIImage {
            presentMediaPreview(items: [.image(image, fileName: nil)])
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true, completion: nil)
    }
}

extension ChatGroupInputViewManager: UIDocumentPickerDelegate {
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else {
            return
        }

        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }

        // KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): an empty file is refused at once, by its name, before its
        // question and its Send, as one to a person is.
        if let refusal = AirFileLimits.emptyRefusal(forFileAt: url.path) {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusal,
                                            retryBlock: nil)
            return
        }
        // KHANDAQ (ideas 1): it leaves on Send under its name and size (AirPickedFile).
        guard let source = (inputView as UIView?) ?? presentingViewController?.view else {
            return
        }
        // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a file the group takes that would take more than 15
        // minutes to reach everyone (task 24, D2) asks first, with that time, and may go to a person instead; any other
        // leaves on Send under its name and size, once the pace of the group is read.
        let plan = LargeFileRules.longSendPlan(sizes: [AirFileLimits.byteCount(atPath: url.path) ?? 0],
                                               groupCapBytes: groupSendCapBytes)
        let confirm: () -> Void = { [weak self] in
            guard let self = self, let presenter = self.presentingViewController else {
                return
            }
            let sheet = AirPickedFile.confirmation(for: url, source: source) { [weak self] in
                self?.sendPickedFile(at: url)
            }
            presenter.present(sheet, animated: true, completion: nil)
        }
        guard let groups = submanagerGroups, let chat = chat, !chat.isInvalidated else {
            confirm()
            return
        }
        AirLongSend.weigh(plan, single: (url.lastPathComponent, plan.largestBytes), chat: chat, groups: groups) {
            [weak self] question in
            guard let question = question else {
                confirm()
                return
            }
            self?.askLongSend(question, source: source, send: { [weak self] in
                self?.sendPickedFile(at: url)
            }, personal: { presenter in
                _ = MessageForwarder.presentPersonalSend(paths: [url.path], from: presenter)
            })
        }
    }

    /// KHANDAQ (task 14, part 2; task 24, D2): the question before a long send, once the pace of the group was read:
    /// Send, Send in a personal chat, Cancel.
    func askLongSend(_ question: AirLongSend.Question,
                     source: UIView?,
                     send: @escaping () -> Void,
                     personal: @escaping (UIViewController) -> Void) {
        guard let presenter = presentingViewController else {
            return
        }
        let sheet = AirLongSend.sheet(question, source: source, send: send, personal: { [weak presenter] in
            guard let presenter = presenter else {
                return
            }
            personal(presenter)
        })
        longSendAsked?(question)
        presenter.present(sheet, animated: true, completion: nil)
    }

    /// The file picked with File, once Send was tapped under its name.
    private func sendPickedFile(at url: URL) {
        // The group may have been left while the question was up.
        guard submanagerGroups != nil, !chat.isInvalidated else {
            return
        }
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }

        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, 12.4 rule 12): the topic it goes into, read before the
        // reply is taken: that of the message the reply answers, else the place's; its id the topic tag.
        let topic: String? = outgoingTopic?() ?? nil
        // KHANDAQ (GRP-16, rules 53 and 60): none into a topic closed to us since the paperclip.
        guard !refusedAsClosed(topic) else {
            return
        }
        // KHANDAQ (28.11.2026): with the reply bar open the file answers that message.
        let replyHeader = fileReplyHeaderTaker?()
        // KHANDAQ (task 14): a file over what goes is refused here, with its name, its size and the limit, and
        // without the sound: a file over the cap of a group was refused by the core after it had been moved out of its
        // place, as "File is too large (max 200 MB).". KHANDAQ (MED-26, docs/MEDIA-METADATA.md section 1): a video
        // chosen with File is a file as any other: it goes byte for byte up to the cap of the group, as to a person and
        // as on Android and the desktop, never made smaller.
        let bytes = AirFileLimits.byteCount(atPath: url.path)
        let cap = AirFileLimits.groupCapBytes
        if let bytes = bytes, bytes > cap {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"),
                                            message: AirFileLimits.tooLargeText(name: url.lastPathComponent, bytes: bytes, capBytes: cap),
                                            retryBlock: nil)
            return
        }

        if sendFileAtPath(url.path, replyHeader: replyHeader, msgIdHex: ForumTopicWriting.fileId(nil, in: topic)) {
            AlertAudioPlayer.shared.playMessageSent()
        }
    }
}

@available(iOS 14.0, *)
extension ChatGroupInputViewManager: PHPickerViewControllerDelegate {
    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true, completion: nil)

        guard !results.isEmpty else {
            return
        }

        // KHANDAQ (large media): the banner while it loads, unless a video is being prepared and its
        // banner is up. The picker's temporary URL is only valid until the provider's completion
        // returns, so the loader copies a video into app storage inside it (PickedMediaLoader).
        // KHANDAQ (wave 1, 30.11.2026): all that was picked, up to as many as one send takes.
        PickedMediaLoader.load(Array(results.prefix(ChatInputViewManager.mediaPerSendLimit)),
                               movieTypes: movieTypeIdentifiers(),
                               bannerHost: isVideoSendInProgress ? nil : presentingViewController,
                               message: String(localized: "media_pick_loading")) { [weak self] loaded in
            guard let self = self else {
                return
            }
            // KHANDAQ (task 14): what was not taken is named, why too; nothing taken and no reason said nothing.
            if !loaded.items.isEmpty {
                self.presentMediaPreview(items: loaded.items, problem: loaded.problem)
            }
            else {
                PickedMediaLoader.showProblem(loaded.problem)
            }
        }
    }
}

extension ChatGroupInputViewManager: MediaSendPreviewControllerDelegate {
    func mediaSendPreviewControllerDidCancel(_ controller: MediaSendPreviewController) {
        controller.dismiss(animated: true, completion: nil)
    }

    func mediaSendPreviewController(_ controller: MediaSendPreviewController,
                                    didConfirm items: [MediaSendPreviewItem],
                                    caption: String) {
        let asAlbum = controller.sendsAsAlbum
        let countedPhotos = items.map { item -> Int64? in
            if case .image = item {
                return controller.countedBytes(of: item)
            }
            return nil
        }
        controller.dismiss(animated: true) { [weak self] in
            self?.sendOrAskPreviewItems(items, countedPhotos: countedPhotos, caption: caption, asAlbum: asAlbum)
        }
    }

    /// KHANDAQ (task 24, D2, docs/LARGE-FILES.md section 3): the photos and videos of the preview go at once, or ask
    /// first when they would take more than 15 minutes to reach everyone, counted as the group gets them (a photo as
    /// the group encodes it, a video as it is expected once made smaller); Send in a personal chat hands them with the
    /// caption to the send preview of the person chosen.
    func sendOrAskPreviewItems(_ items: [MediaSendPreviewItem], countedPhotos: [Int64?], caption: String,
                               asAlbum: Bool) {
        guard !items.isEmpty, let groups = submanagerGroups, let chat = chat, !chat.isInvalidated else {
            sendConfirmedPreviewItems(items, caption: caption, asAlbum: asAlbum)
            return
        }
        AirLongSend.bytes(of: items, countedPhotos: countedPhotos, photoBytes: { image in
            GroupImagePreparer.jpegDataForGroupUpload(from: image).map { Int64($0.count) }
        }) { [weak self] sizes in
            guard let self = self, !chat.isInvalidated else {
                return
            }
            let plan = LargeFileRules.longSendPlan(sizes: sizes, groupCapBytes: self.groupSendCapBytes)
            let single: (name: String, bytes: Int64)? = items.count == 1
                ? AirLongSend.name(of: items[0]).map { (name: $0, bytes: sizes[0]) } : nil
            AirLongSend.weigh(plan, single: single, chat: chat, groups: groups) { [weak self] question in
                guard let self = self else {
                    return
                }
                guard let question = question else {
                    self.sendConfirmedPreviewItems(items, caption: caption, asAlbum: asAlbum)
                    return
                }
                // A question that cannot be shown (the screen went) sends nothing.
                self.askLongSend(question, source: (self.inputView as UIView?) ?? self.presentingViewController?.view,
                                 send: { [weak self] in
                    self?.sendConfirmedPreviewItems(items, caption: caption, asAlbum: asAlbum)
                }, personal: { presenter in
                    _ = MessageForwarder.presentPersonalMedia(items, caption: caption, from: presenter)
                })
            }
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos shared to this chat from another app open the
    /// send preview, as from the attach sheet, once nothing stands over the chat.
    func presentHandedMedia() {
        // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): what is shared to a group waits for the screen of
        // the place it went into, by the key of that place (ForumTopicPlace.chatKey): a topic's own; General's, which
        // the feed's screen takes too, and that of a group without topics, the chat's id.
        guard let chat = chat, !chat.isInvalidated, let chatId = chat.uniqueIdentifier else {
            return
        }
        let key = place.chatKey(chatId)
        SharedMediaHandoff.shared.deliver(toChat: key, over: presentingViewController) { [weak self] handed in
            // A shared video over the limit is refused as a picked one is (MED-14): named over the preview, or alone.
            guard !handed.items.isEmpty else {
                PickedMediaLoader.showProblem(handed.problem)
                return
            }
            self?.presentMediaPreview(items: handed.items, problem: handed.problem)
        }
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file of a share to this chat that was not read is said
        // under the field once nothing stands over the chat, after the preview of the share's photos.
        SharedMediaHandoff.shared.deliverNotice(toChat: key, over: presentingViewController) { [weak self] words in
            self?.inputView?.hintView?.showNotice(words)
        }
    }

    /// `problem`: what of the choice was not taken, said over the preview once it is up (task 14).
    func presentMediaPreview(items: [MediaSendPreviewItem], problem: Error? = nil) {
        presentingViewController.view.endEditing(true)
        let controller = mediaPreview(items: items)
        presentingViewController.present(controller, animated: true) {
            if let problem = problem {
                PickedMediaLoader.showProblem(problem)
            }
        }
    }

    /// The send preview of `items` as the group opens it, this manager its delegate.
    func mediaPreview(items: [MediaSendPreviewItem]) -> MediaSendPreviewController {
        // KHANDAQ (wave 1, 30.11.2026): the send preview of the group takes as many photos and videos as a chat with
        // a person does, and "Add" picks more up to that. KHANDAQ (media albums): it refuses the 21st with a word, and
        // two to twenty go as one album; its size counts the photos as the group encodes them.
        let controller = MediaSendPreviewController(items: items,
                                                    maxItemCount: ChatInputViewManager.mediaPerSendLimit,
                                                    offersAlbum: true)
        controller.imageByteCount = { image in
            GroupImagePreparer.jpegDataForGroupUpload(from: image).map { Int64($0.count) }
        }
        controller.captionRoom = captionRoom()
        controller.delegate = self
        return controller
    }

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): whether a caption, trimmed, has room in the fields of the
    /// first BEGIN of the last file of a send, where it goes there: where rule 7 decides for a file sent to the group
    /// now (OCTSubmanagerGroups ownFileSentNowDecidedByRule7(in:)), asked as the preview opens; its words alone in the
    /// rows a send writes them in, the block of its topic opening each, as the send leaves out the block of the members
    /// it mentions where that block would take their room (captionAtSend); in the fields of a tail of v1 for every
    /// photo and video, whatever the version of the file that goes: a picked video may be made larger than 200 MiB
    /// (VideoSendPreprocessor.goesAsExport), and a caption with room in a tail of v1 has room in a BEGIN of v2 too. nil
    /// where it goes as before.
    private func captionRoom() -> ((String) -> Bool)? {
        guard let groups = submanagerGroups, let chat = chat, !chat.isInvalidated,
              groups.ownFileSentNowDecidedByRule7(in: chat) else {
            return nil
        }
        return { [weak self] caption in
            guard let self = self else {
                return true
            }
            let topic: String? = self.outgoingTopic?() ?? nil
            let messages = Self.captionRows(caption, of: caption, in: topic).map { Data($0.utf8) }
            return OCTBeginCaption.captionHasRoom(messages: messages, version: kOCTLargeFileVersionV1)
        }
    }

    /// KHANDAQ (wave 1, 30.11.2026): the items go one after another in their order, with one message_out and the
    /// caption under the last file that went (GroupMediaBatch, as Android's OutgoingAttachmentQueue.stageGroupBatch).
    /// KHANDAQ (media albums, DESIGN-media-albums.md 2.5): `asAlbum`, two to twenty go as one album: each file under its tag,
    /// in the order of the preview, the caption after the offer of the last; the album wakes once, at item 0, and its
    /// caption wakes nobody.
    func sendConfirmedPreviewItems(_ items: [MediaSendPreviewItem], caption: String, asAlbum: Bool = false) {
        guard !items.isEmpty else {
            return
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53, 12.4): the topic the send goes into, read as it is
        // confirmed, before the bar gives its reply to the first file: that of the message the reply answers, else the
        // place's. Each file carries it in its id, and the caption opens every part with its block.
        let topic: String? = outgoingTopic?() ?? nil
        // KHANDAQ (GRP-16, rules 53 and 60): none into a topic closed to us, from the paperclip, a paste or a share.
        guard !refusedAsClosed(topic) else {
            return
        }
        // KHANDAQ (28.11.2026): with the reply bar open the first file of the send answers that message.
        let replyHeader = fileReplyHeaderTaker?()
        let groups: OCTSubmanagerGroups? = submanagerGroups
        let chat = self.chat
        let trimmedCaption = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        let videoCount = items.filter { if case .video = $0 { return true } else { return false } }.count
        let plan = asAlbum ? MediaAlbum.plan(count: items.count, videos: videoCount, hasCaption: !trimmedCaption.isEmpty) : nil
        if let plan = plan {
            OCTPushPreview.setAlbumCaption(trimmedCaption.isEmpty ? nil : trimmedCaption, forAlbumIdHex: plan.shape.album)
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): the id the core gave each
        // file of the send as it took it, and the last item it took: the file the caption goes with.
        var fileIds: [Int: String] = [:]
        var lastStaged: Int?
        var steps = GroupMediaBatch.Steps(stage: { [self] index, replyHeader, staged, settled in
            stageBatchItem(items[index], replyHeader: replyHeader,
                           msgIdHex: ForumTopicWriting.fileId(plan?.itemIds[index], in: topic), staged: { result in
                               if case .staged = result {
                                   lastStaged = index
                               }
                               staged(result)
                           }, handed: { id in
                               fileIds[index] = id
                           }, settled: settled)
        }, holdCaption: { [self] caption in
            holdCaptionRows(caption, topic: topic)
        }, releaseCaption: { identifiers in
            // The screen may be gone by the time the last file's offer goes: the core and the group are not.
            guard let groups = groups, let chat = chat, !chat.isInvalidated else {
                return
            }
            groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: plan == nil)
        }, sendCaption: { [self] caption in
            // KHANDAQ (GRP-28, rule 7, 29.12.2026): its rows not written held, the core takes it first as the caption
            // of the last file of the send, by its id: under rule 7 it goes only under that file, or not at all.
            if let groups = groups, let chat = chat, !chat.isInvalidated, let last = lastStaged,
               let fileId = fileIds[last],
               groups.sendGroupCaptionUnderRule7(withParts: captionParts(caption, topic: topic),
                                                 ofFileWithMsgIdHex: fileId, to: chat, wakeAway: plan == nil) {
                return
            }
            // The caption of an album wakes nobody, also when it goes at once.
            if plan != nil, let groups = groups, let chat = chat, !chat.isInvalidated,
               let identifiers = holdCaptionRows(caption, topic: topic), !identifiers.isEmpty {
                groups.releaseHeldGroupMessages(withIdentifiers: identifiers, in: chat, wakeAway: false)
                return
            }
            sendCaptionMessage(caption, topic: topic)
        }, playSent: {
            AlertAudioPlayer.shared.playMessageSent()
        })
        steps.sendText = { [self] caption in
            sendCaptionAsText(caption, topic: topic)
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): until the Send ends, each of its files keeps the room of
        // the rows of its caption after it (GroupWholeSend.datedFile), as the caption goes under the last file handed
        // over: a text of ours sent while a later item of the Send is prepared stands after the whole caption.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): the rows as the caption of a topic is written,
        // each with its block.
        if !trimmedCaption.isEmpty, let chat = chat, !chat.isInvalidated,
           let room = GroupWholeSend.filesWithCaption(rows: captionParts(trimmedCaption, topic: topic).count,
                                                      in: chat) {
            steps.ended = {
                GroupWholeSend.endRoom(room)
            }
        }
        GroupMediaBatch(count: items.count, caption: caption, replyHeader: replyHeader, steps: steps).start()
    }

    /// One item of a GroupMediaBatch: a photo encoded for the group, a video prepared, then handed to the core.
    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): `handed` hears the id the core gave its file, as stageFileAtPath tells it.
    private func stageBatchItem(_ item: MediaSendPreviewItem,
                                replyHeader: String?,
                                msgIdHex: String?,
                                staged: @escaping (GroupMediaBatch.Staged) -> Void,
                                handed: @escaping (String) -> Void,
                                settled: @escaping () -> Void) {
        switch item {
        case .image(let image, _):
            sendImageData(image, replyHeader: replyHeader, msgIdHex: msgIdHex, handed: handed, settled: settled,
                          staged: staged)
        case .video(let url, _):
            enqueueVideoSend(from: url, replyHeader: replyHeader, msgIdHex: msgIdHex, handed: handed, settled: settled,
                             staged: staged)
        }
    }

    /// The caption's rows under the last file, written now and held for its offer: their identifiers, nil when the
    /// core could not write them (the caption then goes once that file settles). KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md 12.2 rule 2): of the topic of its files, every part opening with its block in the
    /// room left after it.
    private func holdCaptionRows(_ text: String, topic: String?) -> [String]? {
        guard submanagerGroups != nil, let chat = chat, !chat.isInvalidated else {
            return nil
        }
        return submanagerGroups.addHeldGroupCaption(withParts: captionParts(text, topic: topic), to: chat)
    }

    /// The rows of a caption under its file: its parts of up to 1372 bytes, with the block of the members it mentions
    /// (captionAtSend). KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): of `topic`, that of its files
    /// (nil: General), every part opening with its block in the room left after it.
    func captionParts(_ text: String, topic: String?) -> [String] {
        return Self.captionRows(captionAtSend(text, topic: topic), of: text, in: topic)
    }

    /// KHANDAQ (GRP-38, docs/PARITY.md; GRP-37, docs/LARGE-FILES.md 11.4, Too long): the caption of a send of files as
    /// it goes, `words` after the block of the members they mention (captionTextComposer); with groupCaptionFieldsSend
    /// on, `words` alone, the handles naming the members as words, where the block would take from the fields of a
    /// BEGIN of v1 or of v2 the room the words alone have there, in the rows of `topic` (nil: General), as Android's
    /// MediaSendPreviewHelper.groupCaptionAtSend gives it.
    func captionAtSend(_ words: String, topic: String?) -> String {
        let outgoing = captionTextComposer?(words) ?? words
        guard outgoing != words, submanagerGroups?.groupCaptionFieldsSend == true else {
            return outgoing
        }
        let alone = Self.captionRows(words, of: words, in: topic).map { Data($0.utf8) }
        let composed = Self.captionRows(outgoing, of: words, in: topic).map { Data($0.utf8) }
        let takesRoom = [kOCTLargeFileVersionV1, kOCTLargeFileVersionV2].contains { version in
            OCTBeginCaption.captionHasRoom(messages: alone, version: version)
                && !OCTBeginCaption.captionHasRoom(messages: composed, version: version)
        }
        return takesRoom ? words : outgoing
    }

    /// The rows of a caption of `words`, as `outgoing` puts them together: its parts in the room a message of `topic`
    /// has, every part opening with the block of `topic` (nil: General).
    private static func captionRows(_ outgoing: String, of words: String, in topic: String?) -> [String] {
        let parts = AirComposeLimit.parts(ofComposed: outgoing, body: words,
                                          maxBytes: AirGroupComposeLimit.room(inTopic: topic))
        return ForumTopicWriting.open(parts, in: topic)
    }

    // Sends the caption text right after the media and flags it so it renders merged into the bubble.
    // A caption longer than one message goes as several: the first is the caption, the rest follow it.
    // KHANDAQ (28.11.2026): with the block of the members it mentions, without a reply's header (captionAtSend).
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): of `topic`, that of its files (nil: General), every
    // part opening with its block in the room left after it.
    func sendCaptionMessage(_ text: String, topic: String? = nil) {
        let outgoing = captionAtSend(text, topic: topic)
        let parts = AirComposeLimit.parts(ofComposed: outgoing, body: text,
                                          maxBytes: AirGroupComposeLimit.room(inTopic: topic))
        sendCaptionParts(ForumTopicWriting.open(parts, in: topic), from: 0)
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): with no file of its send that went, a caption is a text of ours,
    /// whole, with the block of the members it mentions (captionAtSend). KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md 12.2 rules 2 and 3): into `topic`, that its files were to go into (nil: General),
    /// every part opening with its block in the room left after it.
    func sendCaptionAsText(_ caption: String, topic: String?) {
        let outgoing = captionAtSend(caption, topic: topic)
        sendWhole(outgoing, as: AirTextLimit.groupMessages(ofComposed: outgoing, body: caption,
                                                           room: AirGroupComposeLimit.room(inTopic: topic)),
                  topic: topic)
    }

    private func sendCaptionParts(_ parts: [String], from index: Int) {
        guard parts.indices.contains(index) else {
            return
        }
        submanagerGroups.sendMessage(to: chat, text: parts[index], type: .normal, successBlock: { [weak self] message in
            if index == 0, let message = message {
                self?.submanagerObjects.markMessage(asCaption: message)
            }
            DispatchQueue.main.async {
                self?.sendCaptionParts(parts, from: index + 1)
            }
        }, failureBlock: { error in
            DispatchQueue.main.async {
                if let error = error as NSError? {
                    handleErrorWithType(.sendMessageToFriend, error: error)
                }
            }
        })
    }
}

// KHANDAQ (task 50, MSG-44): a file of a send of picked media handed to the core, as GroupMediaBatch takes it.
extension ChatGroupInputViewManager {
    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): sendFileAtPath, by what became of the file, as a
    /// GroupMediaBatch takes it: `.staged` once the core took it; `.refused` when it was refused for its size, its own
    /// cause, and its caption may still go as a text of ours; `.stopped` when the core refused it on the spot for the
    /// group (we left it, it is gone, we may not send there) or for this device (it could not be moved into its place
    /// or sealed): a caption as a text would meet the same refusal, and the one alert of the file says why.
    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): `.skipped` when it is empty, said by its name and never handed
    /// to the core: the files after it go. KHANDAQ (GRP-28, rule 7, 29.12.2026): `handed` hears, on the main queue,
    /// the id the core gave the file, from the row it tells of it as it took it or offered it.
    func stageFileAtPath(_ filePath: String, replyHeader: String? = nil, msgIdHex: String? = nil,
                         handed: ((String) -> Void)? = nil,
                         settled: (() -> Void)? = nil) -> GroupMediaBatch.Staged {
        if let empty = AirFileLimits.emptyRefusal(forFileAt: filePath) {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: empty,
                                            retryBlock: nil)
            settled?()
            return .skipped
        }
        // KHANDAQ (task 14): a file over the cap of a group is refused here, named and weighed, on every way it comes
        // (File, a share, a forward): the core moved it out of its place first, then refused it as "File is too large
        // (max 200 MB).".
        if let refusal = AirFileLimits.groupRefusal(forFileAt: filePath) {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusal, retryBlock: nil)
            settled?()
            return .refused
        }
        var refused = false
        // Why, when the core refused it inside the call.
        var refusal: NSError?
        // KHANDAQ (inbox #77): a caption goes right after the file's offer, as from Android and the desktop: a member
        // takes a text of the file's author 0 to 5 s after the offer for its caption, and once the whole file had gone,
        // over a slow relay, it came as a message of its own. A file that waits for the group has no offer yet: its
        // caption goes from the success block, at once, and waits behind it, as before. A caption is the batch's
        // (GroupMediaBatch), which this tells once; on the main queue, where the blocks run.
        var settledOnce = false
        let settle = {
            guard !settledOnce else {
                return
            }
            settledOnce = true
            settled?()
        }
        submanagerGroups.sendFile(atPath: filePath, to: chat, moveToUploads: true, replyHeader: replyHeader, msgIdHex: msgIdHex,
                                  offeredBlock: { row in
            if let id = MessageForwarder.fileIdHex(of: row) {
                handed?(id)
            }
            settle()
        }, successBlock: { row in
            if let id = MessageForwarder.fileIdHex(of: row) {
                handed?(id)
            }
            // The file message now exists, so a caption sent now lands right after it and merges into its bubble.
            DispatchQueue.main.async { settle() }
        }, failureBlock: { error in
            refused = true
            refusal = error as NSError?
            DispatchQueue.main.async {
                settle()
                guard let error = error as NSError? else {
                    UIAlertController.showErrorWithMessage(String(localized: "group_file_send_failed"), retryBlock: nil)
                    return
                }

                if ChatGroupInputViewManager.isRefusedForItsSize(error) {
                    UIAlertController.showErrorWithMessage(String(localized: "group_file_too_large"), retryBlock: nil)
                    return
                }

                // Only toxcore's errors carry its codes. An imported enum takes any number, so every other error
                // was read as a custom packet's too: the transfer's cancel (4 of OCTNgcGroupFileTransferErrorDomain)
                // said "You do not have permission to send messages in this group." The rest go to errorAlert.
                if error.domain == kOCTToxErrorDomain,
                   let customError = OCTToxErrorGroupSendCustomPacket(rawValue: error.code) {
                    let (title, message) = customError.strings()
                    UIAlertController.showWithTitle(title, message: message, retryBlock: nil)
                    return
                }

                handleErrorWithType(.sendFileToFriend, error: error)
            }
        })
        guard refused else {
            return .staged
        }
        return ChatGroupInputViewManager.isRefusedForItsSize(refusal) ? .refused : .stopped
    }

    /// Whether the core refused a file for its size (FileTooLarge of OCTNgcGroupFileTransferErrorDomain).
    static func isRefusedForItsSize(_ error: NSError?) -> Bool {
        return error?.domain == "OCTNgcGroupFileTransferErrorDomain" && error?.code == 1
    }
}

private extension ChatGroupInputViewManager {
    func presentPhotoLibraryPicker() {
        if #available(iOS 14.0, *) {
            // KHANDAQ (wave 1, 30.11.2026): the picker of a chat with a person, up to as many photos and videos as one
            // send takes; the files as they are in the library (the app prepares every photo and a large video itself).
            let picker = PickedMediaLoader.libraryPicker(selectionLimit: ChatInputViewManager.mediaPerSendLimit,
                                                         delegate: self)
            presentingViewController.present(picker, animated: true, completion: nil)
            return
        }

        let controller = UIImagePickerController()
        controller.delegate = self
        controller.sourceType = .photoLibrary
        controller.mediaTypes = [kUTTypeImage as String, kUTTypeMovie as String]
        controller.videoQuality = .typeMedium
        presentingViewController.present(controller, animated: true, completion: nil)
    }

    func presentDocumentPicker() {
        let types = [kUTTypeItem as String]
        let controller = UIDocumentPickerViewController(documentTypes: types, in: .import)
        controller.delegate = self
        presentingViewController.present(controller, animated: true, completion: nil)
    }

    /// The file of `data` written where the core takes it from and handed to it: what became of it, as
    /// stageFileAtPath says. One that could not be written was refused by this device, as one the core could not move
    /// into its place (`.stopped`).
    func stageFileData(_ data: Data, fileName: String, replyHeader: String? = nil, msgIdHex: String? = nil,
                       handed: ((String) -> Void)? = nil,
                       settled: (() -> Void)? = nil) -> GroupMediaBatch.Staged {
        let tempURL = FileManager.default.temporaryDirectory.appendingPathComponent(fileName)

        do {
            try data.write(to: tempURL)
            return stageFileAtPath(tempURL.path, replyHeader: replyHeader, msgIdHex: msgIdHex, handed: handed,
                                   settled: settled)
        }
        catch {
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
            return .stopped
        }
    }
}

// KHANDAQ (task 50, MSG-44 I-A2): a photo of a send of picked media, encoded for the group and handed to the core;
// internal, as stageFileAtPath is, so that a test hands one over with no batch to tell.
extension ChatGroupInputViewManager {
    /// `staged` and `settled`: as GroupMediaBatch.Steps.stage says; with no `staged` the photo goes all the same.
    /// `handed`: as stageFileAtPath takes it.
    func sendImageData(_ image: UIImage, replyHeader: String? = nil, msgIdHex: String? = nil,
                       handed: ((String) -> Void)? = nil, settled: (() -> Void)? = nil,
                       staged: ((GroupMediaBatch.Staged) -> Void)? = nil) {
        // KHANDAQ (large media): scaling and encoding a full-size photo takes a noticeable moment; it
        // runs off the main queue, and the file goes out from the main queue as before.
        groupImageEncodeQueue.async {
            let data = autoreleasepool {
                GroupImagePreparer.jpegDataForGroupUpload(from: image)
            }
            DispatchQueue.main.async {
                guard self.submanagerGroups != nil, !self.chat.isInvalidated else {
                    staged?(.stopped)
                    return
                }
                guard let data = data else {
                    UIAlertController.showErrorWithMessage(String(localized: "group_file_send_failed"), retryBlock: nil)
                    staged?(.skipped)
                    return
                }

                // KHANDAQ (#47): unique per-send name. A fixed "photo.jpg" collided across sends (the temp
                // write path, and any name-keyed bookkeeping), which let a later photo appear in an earlier
                // photo's message. Videos already use a unique name and never swapped — mirror that.
                // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 7): the name every client gives media.
                // A file refused on the spot stops the batch: the next one would be refused too. KHANDAQ (task 50,
                // docs/LONG-TEXTS.md 7.1): the caption goes as a text, if no file went, only when the file was refused
                // for its size (stageFileAtPath). Handed over first: an optional call skips its argument when there is
                // nobody to tell (no `staged`).
                let outcome = self.stageFileData(data, fileName: OutgoingMedia.name(.photo, fileExtension: "jpg"),
                                                 replyHeader: replyHeader, msgIdHex: msgIdHex, handed: handed,
                                                 settled: settled)
                staged?(outcome)
            }
        }
    }
}

private extension ChatGroupInputViewManager {
    /// KHANDAQ (task 55): `recordedHere`, a video the camera of this group recorded (stagePickerVideo).
    func sendMovie(imagePickerInfo: [String: Any], recordedHere: Bool) {
        if let url = imagePickerInfo[UIImagePickerControllerMediaURL] as? URL {
            // KHANDAQ (ideas 1): to the preview as in a chat with one person (ChatInputViewManager
            // .loadPreviewItems): copied into the app's storage first, off the main queue, as the file is
            // the camera's. The preview had been handed the camera's own file, and a video too large to
            // prepare was refused only after Send.
            let originalName = url.lastPathComponent
            DispatchQueue.global(qos: .userInitiated).async {
                let staged = Result {
                    try VideoSendPreprocessor.shared.stagePickerVideo(at: url, recordedHere: recordedHere)
                }
                DispatchQueue.main.async { [weak self] in
                    switch staged {
                    case .success(let stagedURL):
                        self?.presentMediaPreview(items: [.video(stagedURL, fileName: originalName)])
                    case .failure(let error):
                        self?.showVideoSendError(error, retryURL: nil)
                    }
                }
            }
            return
        }

        if let asset = imagePickerInfo[UIImagePickerControllerPHAsset] as? PHAsset, asset.mediaType == .video {
            sendMovieFromPHAsset(asset)
            return
        }

        UIAlertController.showErrorWithMessage(String(localized: "group_file_send_failed"), retryBlock: nil)
    }

    func sendMovieFromPHAsset(_ asset: PHAsset) {
        guard let resource = PHAssetResource.assetResources(for: asset).first(where: { $0.type == .video || $0.type == .fullSizeVideo }) else {
            UIAlertController.showErrorWithMessage(String(localized: "group_file_send_failed"), retryBlock: nil)
            return
        }

        let tempURL = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mov")
        let originalName = resource.originalFilename

        PHAssetResourceManager.default().writeData(for: resource, toFile: tempURL, options: nil) { [weak self] error in
            // KHANDAQ (task 14): weighed as a picked video is (stagePickerVideo), before the preview and Send.
            let refusal: Error?
            if let error = error {
                refusal = VideoSendError.picked(error, name: originalName)
            }
            else {
                refusal = VideoSendPreprocessor.shared.refusal(forPickedVideoAt: tempURL, name: originalName)
            }
            if refusal != nil {
                try? FileManager.default.removeItem(at: tempURL)
            }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }

                if let refusal = refusal {
                    self.showVideoSendError(refusal, retryURL: nil)
                    return
                }

                self.presentMediaPreview(items: [.video(tempURL, fileName: originalName)])
            }
        }
    }

    /// `replyHeader`: the reply the video answers (KHANDAQ 28.11.2026, fileReplyHeaderTaker). `staged` and `settled`:
    /// as GroupMediaBatch.Steps.stage says; a video that could not be prepared, or waits for another one of the group,
    /// is skipped, and one the person called off stops the batch. `handed`: as stageFileAtPath takes it.
    func enqueueVideoSend(from sourceURL: URL, replyHeader: String? = nil, msgIdHex: String? = nil,
                          handed: ((String) -> Void)? = nil, settled: (() -> Void)? = nil,
                          staged: ((GroupMediaBatch.Staged) -> Void)? = nil) {
        guard !isVideoSendInProgress else {
            showVideoSendError(VideoSendError.busy, retryURL: sourceURL, replyHeader: replyHeader, msgIdHex: msgIdHex)
            staged?(.skipped)
            return
        }
        // KHANDAQ (wave 1, 30.11.2026): a video of a batch comes after the files before it, and the screen that showed
        // its banner may be gone by then.
        guard presentingViewController != nil, let chat = chat, !chat.isInvalidated else {
            staged?(.skipped)
            return
        }

        // KHANDAQ (MED-14): the video stands in the chat from Send on, at the end of the log, with the bar of its
        // preparation and Cancel (VideoPreparationBoard); it was a banner over the log. Read only after start()
        // returned, by Cancel, the progress and the end of the job: by then it holds the entry's number.
        var banner = 0
        banner = VideoPreparationBoard.shared.start(chatId: chat.uniqueIdentifier,
                                                    fileName: String(localized: "media_label_video"),
                                                    bytes: VideoSendPreprocessor.fileBytes(at: sourceURL),
                                                    onCancel: { [weak self] in
            self?.cancelVideoSend(banner: banner)
        })

        let preparation = VideoSendPreprocessor.shared.prepareVideo(at: sourceURL, progress: { progress in
            VideoPreparationBoard.shared.update(banner, progress: progress)
        }, completion: { [weak self] result in
            DispatchQueue.main.async {
                VideoPreparationBoard.shared.end(banner)
                // Over, unless Cancel let another video of this group start already.
                if self?.videoSend?.banner == banner {
                    self?.videoSend = nil
                }

                // KHANDAQ (large media): a cancelled preparation has nothing to send, and a cancelled
                // video ends its sequence.
                if case .failure(let error) = result, VideoSendError.isCancellation(error) {
                    staged?(.stopped)
                    return
                }

                guard let self = self else {
                    staged?(.stopped)
                    return
                }

                switch result {
                case .success(let preparedURL):
                    // KHANDAQ (task 50, MSG-44 I-A2): handed over first, then told: on Retry there is nobody to
                    // tell (no `staged`), and an optional call skips its argument.
                    let outcome = self.stageFileAtPath(preparedURL.path, replyHeader: replyHeader, msgIdHex: msgIdHex,
                                                       handed: handed, settled: settled)
                    staged?(outcome)
                case .failure(let error):
                    self.showVideoSendError(error, retryURL: sourceURL, replyHeader: replyHeader, msgIdHex: msgIdHex)
                    staged?(.skipped)
                }
            }
        })
        videoSend = (banner: banner, preparation: preparation)
    }

    /// Stops the video this group prepares and takes its entry away, so that another one can start at
    /// once; with `banner`, only while that entry's video is the one in progress.
    func cancelVideoSend(banner: Int? = nil) {
        guard let videoSend = videoSend, banner == nil || banner == videoSend.banner else {
            return
        }
        self.videoSend = nil
        VideoSendPreprocessor.shared.cancelPreparation(videoSend.preparation)
        VideoPreparationBoard.shared.end(videoSend.banner)
    }

    /// `replyHeader`: the reply of the video, which goes with it again on Retry. KHANDAQ (task 14, DESIGN-media-albums.md
    /// 2.5): `msgIdHex`, the id of an item of an album, which it goes under again, so that it keeps its cell.
    func showVideoSendError(_ error: Error, retryURL: URL?, replyHeader: String? = nil, msgIdHex: String? = nil) {
        let message = (error as? LocalizedError)?.errorDescription ?? String(localized: "video_send_preparation_failed")
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): a video that could not be cleaned does not go as one;
        // it may go as a file, as it is, when the person says so.
        if case VideoSendError.notMedia(let kept)? = error as? VideoSendError {
            OutgoingMedia.offerAsFiles([kept], reason: message, send: { [weak self] in
                guard let self = self, self.submanagerGroups != nil, let chat = self.chat, !chat.isInvalidated else {
                    try? FileManager.default.removeItem(at: kept)
                    return
                }
                if self.sendFileAtPath(kept.path, replyHeader: replyHeader, msgIdHex: msgIdHex) {
                    AlertAudioPlayer.shared.playMessageSent()
                }
            }, cancel: {
                try? FileManager.default.removeItem(at: kept)
            })
            return
        }
        // KHANDAQ (task 14): a refusal a second try meets again says why under "The file wasn't sent", without Retry.
        if let videoError = error as? VideoSendError, videoError.isFinal {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: message, retryBlock: nil)
            return
        }
        let retryBlock: (() -> Void)? = retryURL.map { url in
            { [weak self] in
                self?.enqueueVideoSend(from: url, replyHeader: replyHeader, msgIdHex: msgIdHex)
            }
        }

        UIAlertController.showErrorWithMessage(message, retryBlock: retryBlock)
    }

    /// True unless the core refused the file on the spot (KHANDAQ sounds, 29.11.2026: it takes it, or refuses it
    /// inside the call). `settled` runs once, on the main queue: when the file's offer went, it waits for the group, or
    /// it failed.
    @discardableResult
    func sendFileAtPath(_ filePath: String, replyHeader: String? = nil, msgIdHex: String? = nil, settled: (() -> Void)? = nil) -> Bool {
        return stageFileAtPath(filePath, replyHeader: replyHeader, msgIdHex: msgIdHex, settled: settled) == .staged
    }

    func isMovieMediaType(_ type: String) -> Bool {
        let cfType = type as CFString
        return UTTypeConformsTo(cfType, kUTTypeMovie)
            || UTTypeConformsTo(cfType, kUTTypeVideo)
            || UTTypeConformsTo(cfType, kUTTypeMPEG4)
    }

    func movieTypeIdentifiers() -> [String] {
        [kUTTypeMovie as String, kUTTypeMPEG4 as String, kUTTypeVideo as String]
    }

    func requestMicrophoneAccess(completion: @escaping (Bool) -> Void) {
        let session = AVAudioSession.sharedInstance()
        let permission = session.recordPermission()

        if permission == .granted {
            completion(true)
            return
        }

        if permission == .denied {
            completion(false)
            return
        }

        session.requestRecordPermission { granted in
            DispatchQueue.main.async {
                completion(granted)
            }
        }
    }
}

// KHANDAQ: send a one-shot location into the group (parity with 1:1 + Android).
extension ChatGroupInputViewManager: LocationSharingChat {
    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text of ours as any other, handed to the group whole and dated
    /// after the text before it (GroupWholeSend).
    func sendLocationMessage(_ payload: String) {
        guard let groups = submanagerGroups, let chat = chat, !chat.isInvalidated else {
            return
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): into the place on screen, with the block of its
        // topic; none into a topic closed to us since the paperclip (rules 53 and 60).
        let topic: String? = placeTopic?() ?? nil
        guard !refusedAsClosed(topic) else {
            return
        }
        GroupWholeSend.send(payload, to: chat, with: groups, topic: topic, refused: { _, error in
            DispatchQueue.main.async {
                if let error = error as NSError? {
                    handleErrorWithType(.sendMessageToFriend, error: error)
                }
            }
        })
    }

    /// KHANDAQ (owner, 28.11): no fix of where you are came in time, so nothing was sent; said above the field.
    func locationSharingFailed() {
        guard let host = presentingViewController?.view else {
            return
        }
        AirToast.show(String(localized: "chat_location_failed"), in: host, above: inputView)
    }
}
