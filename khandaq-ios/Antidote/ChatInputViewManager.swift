// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import Foundation
import MobileCoreServices
import Photos
import PhotosUI
import UIKit
import os

/// KHANDAQ (task 48): the pause in typing after which the draft of a chat's field is written, and "not typing" goes in
/// a chat with a person: 4 s after the field last changed, or as soon as the app leaves the screen, as it may be ended
/// while away. A send and the screen leaving write the draft themselves and stop the pause. A group wrote its draft at
/// every character, a write of the profile each, and every write of an encrypted profile keeps more of its file
/// decrypted in the app's memory. Main thread.
final class ChatTypingPause {
    /// How long the field stays as it is before its draft is written.
    static let seconds: TimeInterval = 4

    private var timer: Timer?
    private var ended: (() -> Void)?
    private var observers: [NSObjectProtocol] = []

    init() {
        let center = NotificationCenter.default
        for name in [Notification.Name.UIApplicationWillResignActive, .UIApplicationDidEnterBackground] {
            observers.append(center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.endNow()
            })
        }
    }

    deinit {
        timer?.invalidate()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    /// Whether the field changed since the pause last ended or stopped: its draft is not written yet.
    var isWaiting: Bool {
        return ended != nil
    }

    /// The field changed: `ended` runs once it stays as it is for `seconds`, or as the app leaves the screen.
    func restart(_ ended: @escaping () -> Void) {
        timer?.invalidate()
        self.ended = ended
        timer = Timer.scheduledTimer(timeInterval: ChatTypingPause.seconds, closure: { [weak self] _ in
            self?.endNow()
        }, repeats: false)
    }

    /// What waits for the pause runs now, once.
    func endNow() {
        guard let ended = ended else {
            return
        }
        stop()
        ended()
    }

    /// Nothing waits for the pause any more.
    func stop() {
        timer?.invalidate()
        timer = nil
        ended = nil
    }
}

fileprivate let videoSendQueue = DispatchQueue(label: "khandaq.video.send", qos: .userInitiated)
/// KHANDAQ (large media): photos are encoded as JPEG here, one after another, so their file messages
/// keep the order they were chosen in.
fileprivate let imageEncodeQueue = DispatchQueue(label: "khandaq.image.encode", qos: .userInitiated)

/**
    Manager responsible for sending messages and files, updating typing notification,
    saving entered text in database.
 */
class ChatInputViewManager: NSObject {
    /// The most photos and videos one send takes: the Gallery picks up to this many, and "Add" on the send
    /// preview picks more until there are this many (tester 8265). KHANDAQ (task 14, 03.12.2026): as many as an album
    /// holds, 20 (DESIGN-media-albums.md 1.1).
    static let mediaPerSendLimit = MediaAlbum.maxCount

    fileprivate var chat: OCTChat!
    fileprivate weak var inputView: ChatInputView?
    fileprivate let theme: Theme

    fileprivate weak var submanagerChats: OCTSubmanagerChats!
    fileprivate weak var submanagerFiles: OCTSubmanagerFiles!
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate weak var presentingViewController: UIViewController!

    fileprivate let typingPause = ChatTypingPause()
    /// KHANDAQ (review 0.2.56): the video this chat prepares, by its entry (VideoPreparationBoard, MED-14) and its
    /// preparation. The preprocessor and the board serve every chat: this one stops and takes away only its own.
    fileprivate var videoSend: (banner: Int, preparation: Int)?
    fileprivate var isVideoSendInProgress: Bool {
        return videoSend != nil
    }
    fileprivate let voiceRecorder = GroupVoiceMessageRecorder()
    fileprivate var voiceHold = VoiceHoldGate()
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): the circles of this chat, recorded with the button switched to the
    /// camera and sent with their tag as the Tox file id.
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

    var outgoingTextComposer: ((String) -> String)?

    /// KHANDAQ (28.11.2026): the reply a file sent now carries, once per send, at the person's action (a voice note
    /// recorded, Send under a picked file or on the preview): it closes the reply bar and gives the header the first
    /// file of the send goes with (ChatReplyController.takeFileReplyHeader); nil while no reply is chosen.
    var fileReplyHeaderTaker: (() -> String?)?
    /// KHANDAQ (28.11.2026): while a message of yours is edited in the field, the send button saves it and the draft
    /// of the chat stays the one the field held before (ChatMessageEditor).
    weak var messageEditor: ChatMessageEditor?

    // KHANDAQ design (Figma): set by the chat controller to share the current location once from the
    // "+" attachment menu. When nil (e.g. groups), the Геолокация item is hidden.
    var onShareLocation: (() -> Void)?

    /// KHANDAQ (redesign stage 2): called on the main queue when the network refuses a text outright
    /// (a message for a person who is offline is not refused: the core keeps it for them). Return true
    /// when the screen keeps the text with "Not sent. Retry" itself; the field is then cleared and no
    /// alert is shown. The text is the one that went out, with its reply header.
    var onSendFailed: ((String, NSError?) -> Bool)?

    /// submanagerChats is held weakly, as it may have gone already (KHANDAQ 17.12.2026: the chat screen holds it as an
    /// optional).
    init(inputView: ChatInputView,
         theme: Theme,
         chat: OCTChat,
         submanagerChats: OCTSubmanagerChats?,
         submanagerFiles: OCTSubmanagerFiles,
         submanagerObjects: OCTSubmanagerObjects,
         presentingViewController: UIViewController) {

        self.chat = chat
        self.theme = theme
        self.inputView = inputView
        self.submanagerChats = submanagerChats
        self.submanagerFiles = submanagerFiles
        self.submanagerObjects = submanagerObjects
        self.presentingViewController = presentingViewController

        super.init()

        inputView.delegate = self
        inputView.text = chat.enteredText ?? ""
        // KHANDAQ (redesign v2, C04): the live wave of a voice recording reads the recorder's own level on the timer's
        // tick (GroupVoiceMessageRecorder.currentLevel): nil while paused or with nothing recording.
        inputView.recordingLevel = { [weak self] in
            return self?.voiceRecorder.currentLevel()
        }
        // KHANDAQ (#15): 1:1 chats get the same input bar as groups (attach + hold-to-record voice).
        inputView.cameraButtonEnabled = true
        // KHANDAQ (0.2.60): a pasted photo goes through the preview, as one from the library.
        inputView.onPasteImages = { [weak self] images in
            self?.presentMediaPreview(items: images.map { .image($0, fileName: nil) })
        }
        inputView.voiceButtonEnabled = true
        // KHANDAQ (task 26): circles go to a person. KHANDAQ (task 30, docs/VIDEO-MESSAGES.md sections 1 and 4): and are
        // kept in Saved Messages with their tag; the button stayed the microphone there before.
        inputView.videoMessagesEnabled = true
    }

    deinit {
        // KHANDAQ (review 0.2.56): only the video of this chat. A screen that went away stopped whatever
        // video was being prepared and took whatever banner was up down, those of another chat too.
        cancelVideoSend()
        endUserInteraction()
    }
}

extension ChatInputViewManager: ChatInputViewDelegate {
    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {
        // KHANDAQ (redesign v2, C04): the kit's sheet of attachments from below (AttachmentMenuController).
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): Gallery, Camera, File, Location, as in a group; no Audio, which
        // was the document picker limited to audio: File takes an audio file as it takes any file.
        let shareLocation = onShareLocation
        let kinds = ChatAttachMenu.items(camera: ChatAttachMenu.deviceHasCamera, location: shareLocation != nil)
        let items = AttachmentMenuController.items(for: kinds) { [weak self] kind in
            switch kind {
                case .gallery:
                    self?.presentPhotoLibraryPicker()
                case .camera:
                    self?.presentCameraPicker()
                case .file:
                    self?.presentDocumentFilePicker()
                case .location:
                    shareLocation?()
            }
        }
        let menu = AttachmentMenuController(theme: theme, items: items, sourceView: cameraView)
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

        let outgoing = outgoingTextComposer?(text) ?? text

        // KHANDAQ: Saved Messages is a friend-less local chat — store, don't transfer over Tox.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): in notes of up to 4096 characters, as a message is cut.
        if chat.isSavedMessages {
            submanagerObjects.addSavedNotes(outgoing, to: chat)
            AlertAudioPlayer.shared.playMessageSent()
            view.text = ""
            endUserInteraction()
            return
        }

        // KHANDAQ (long texts): a text longer than one message goes as several, in order, through
        // OCTSubmanagerChatsImpl.m -> sendMessagePartsToChat(). The field is cleared once the core has
        // taken a part or kept a refused one with "Retry"; one wake-up signal covers every part.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md section 2): a message holds 4096 characters; objcTox sends a longer one
        // than one Tox message whole in chunks, or in parts of one Tox message each.
        let parts = AirTextLimit.messages(ofComposed: outgoing, body: text)
        var cleared = false
        var alerted = false
        var pushScheduled = false
        let clearField = {
            guard !cleared else {
                return
            }
            cleared = true
            view.text = ""
            self.endUserInteraction()
        }
        submanagerChats.sendMessageParts(to: chat, parts: parts, type: .normal, successBlock: { _, _ in
            DispatchQueue.main.async {
                clearField()
                guard !pushScheduled else {
                    return
                }
                pushScheduled = true
                // KHANDAQ (sounds, 29.11.2026): message_out, once for the send (docs/SOUNDS.md, rule 2).
                AlertAudioPlayer.shared.playMessageSent()
                // The signal goes also once this screen is gone, and does not keep the screen until then.
                DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak submanagerChats = self.submanagerChats, chat = self.chat] in
                    // The contact (and with it the chat) may have been removed in the meantime.
                    guard let submanagerChats = submanagerChats, let chat = chat, !chat.isInvalidated else {
                        return
                    }
                    os_log("PUSH:10_seconds")
                    submanagerChats.sendMessagePush(to: chat)
                }
            }
        }, failureBlock: { error, index in
            DispatchQueue.main.async {
                let part = parts.indices.contains(index) ? parts[index] : outgoing
                if let keep = self.onSendFailed, keep(part, error as NSError?) {
                    clearField()
                    return
                }
                guard !alerted else {
                    return
                }
                alerted = true
                // E21: without an error the words still say what failed.
                handleErrorWithType(.sendMessageToFriend, error: error as NSError?)
            }
        })
    }

    /// KHANDAQ (redesign stage 2): "Retry" for a refused text: the same call as the send button, with
    /// the same wake-up signal ten seconds later. `completion` runs on the main queue with true once the
    /// core has taken the message. KHANDAQ (APP-13 i17): `taken` is told the id of the message the core took, as it
    /// takes it, before the log hears of it; last, so that a trailing closure is still `completion`.
    func resend(_ outgoing: String, completion: @escaping (Bool) -> Void, taken: ((String) -> Void)? = nil) {
        guard !chat.isSavedMessages else {
            completion(false)
            return
        }
        submanagerChats.sendMessage(to: chat, text: outgoing, type: .normal, successBlock: { message in
            if let taken = taken, let message = message, !message.isInvalidated, let id = message.uniqueIdentifier {
                taken(id)
            }
            DispatchQueue.main.async {
                completion(true)
            }
            // The signal goes also once this screen is gone, and does not keep the screen until then.
            DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak submanagerChats = self.submanagerChats, chat = self.chat] in
                // The contact (and with it the chat) may have been removed in the meantime.
                guard let submanagerChats = submanagerChats, let chat = chat, !chat.isInvalidated else {
                    return
                }
                os_log("PUSH:10_seconds")
                submanagerChats.sendMessagePush(to: chat)
            }
        }, failureBlock: { _ in
            DispatchQueue.main.async {
                completion(false)
            }
        })
    }

    func chatInputViewTextDidChange(_ view: ChatInputView) {
        // KHANDAQ (task 28): a field emptied by the person says at once that nothing is being typed, as a send does: it
        // said "typing" again, and "not typing" went only with the inactivity timer, 4 s later.
        guard !view.text.isEmpty else {
            endUserInteraction()
            return
        }
        // KHANDAQ (ideas 1): Settings > Privacy > Show that I'm typing; never from the Saved chat. The
        // "not typing" of endUserInteraction still goes: toxcore sends it only after a "typing" left.
        // KHANDAQ (28.11.2026): an edit is not a new message on its way.
        if messageEditor?.isEditing != true,
           AirTypingGate.mayAnnounce(typingOn: UserDefaultsManager().sendTypingIndicator, isSaved: chat.isSavedMessages) {
            try? submanagerChats.setIsTyping(true, in: chat)
        }
        typingPause.restart { [weak self] in
            self?.endUserInteraction()
        }
    }

    // KHANDAQ (#15): hold-to-record voice for 1:1 chats (mirrors the group input bar).
    // Stage 5: with the microphone denied the hold showed its recording bar and sent nothing, without a
    // word; it says why and offers Settings, as a call does (E9, E21). The first hold asks iOS, and the
    // answer comes after the hold: the recording starts only while the hold is on (VoiceHoldGate).
    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {
        if view.recordingIsVideo {
            videoSession.recordingBegan()
            return
        }
        let hold = voiceHold.begin()
        MediaPermission.requestMicrophoneAccess(from: presentingViewController) { [weak self, weak view] granted in
            guard let self = self else { return }
            guard granted else {
                VoiceDebugHUD.shared.log("✖︎ mic DENIED")
                // KHANDAQ (UX-1, MED-05): a recording begun by a tap stays on the bar until it is ended; with the
                // microphone not allowed nothing records, so the bar goes.
                view?.abortActiveRecordingIfNeeded()
                return
            }
            guard self.voiceHold.mayRecord(for: hold) else {
                VoiceDebugHUD.shared.log("mic allowed after the hold ended: not recording")
                return
            }

            do {
                try self.voiceRecorder.startRecording()
            }
            catch {
                VoiceDebugHUD.shared.log("✖︎ startRecording threw: \(error.localizedDescription)")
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
            VoiceDebugHUD.shared.log("• record ended: CANCELLED (slide/short)")
            voiceRecorder.cancelRecording()
            return
        }
        // KHANDAQ (#voice-iphone11): wait for the finalized file (delegate) before sending, so a
        // slow device (iPhone 11) doesn't hand over a half-written file that gets dropped.
        voiceRecorder.finishRecording { [weak self] url in
            guard let self = self, let url = url else {
                VoiceDebugHUD.shared.log("✖︎ no file from recorder → nothing sent")
                return
            }
            // KHANDAQ (28.11.2026): a voice note recorded with the reply bar open answers that message.
            let replyHeader = self.fileReplyHeaderTaker?()
            if self.chat.isSavedMessages {
                VoiceDebugHUD.shared.log("→ Saved: storing copy")
                // KHANDAQ (task 14, part 2): the recording is ours to give away: moved, off the main thread.
                self.keepInSaved([(.path(url.path, move: true), url.lastPathComponent)], replyHeader: replyHeader,
                                 playsSound: true)
                return
            }
            VoiceDebugHUD.shared.log("→ sendFile to friend…")
            // KHANDAQ (sounds, 29.11.2026): the core refuses a file inside the call, or takes it.
            var refused = false
            self.submanagerFiles.sendFile(atPath: url.path, moveToUploads: true, replyHeader: replyHeader, to: self.chat) { error in
                refused = true
                VoiceDebugHUD.shared.log("✖︎ sendFile error: \(error.localizedDescription)")
                handleErrorWithType(.sendFileToFriend, error: error as NSError)
            }
            if !refused {
                AlertAudioPlayer.shared.playMessageSent()
            }
        }
    }

    func chatInputViewRecordingDidLock(_ view: ChatInputView) {
        if view.recordingIsVideo {
            videoSession.recordingLocked()
        }
    }

    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): a circle goes as any file does, its tag as its Tox file id,
    /// with the reply the field holds; to a person who is offline it waits as any file waits. KHANDAQ (task 30, section
    /// 4): in Saved Messages it is kept as a saved file, its tag the id it is kept under, and nothing is sent.
    fileprivate func sendCircle(_ circle: VideoMessageOutgoing) {
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 8): a circle is media: the dates of its container go too.
        guard OutgoingMedia.cleanCircle(atPath: circle.path) else {
            circle.discard()
            UIAlertController.showErrorWithMessage(String(localized: "video_send_preparation_failed"), retryBlock: nil)
            return
        }
        let replyHeader = fileReplyHeaderTaker?()
        if chat.isSavedMessages {
            // Moved into the saved files off the main thread; its folder goes once it is kept (or could not be).
            keepInSaved([(.path(circle.path, move: true), (circle.path as NSString).lastPathComponent)],
                        replyHeader: replyHeader, playsSound: true, fileIdHex: circle.tagHex) {
                circle.discard()
            }
            return
        }
        var refused = false
        submanagerFiles.sendFile(atPath: circle.path, moveToUploads: true, replyHeader: replyHeader, fileIdHex: circle.tagHex,
                                 to: chat) { error in
            refused = true
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
        }
        // The core moved the file into its uploads: what is left of it here goes.
        circle.discard()
        if !refused {
            AlertAudioPlayer.shared.playMessageSent()
        }
    }

    // KHANDAQ (tester 8249): pause and resume of a hands-free recording.
    func chatInputViewVoiceRecordDidPause(_ view: ChatInputView) {
        voiceRecorder.pauseRecording()
    }

    func chatInputViewVoiceRecordDidResume(_ view: ChatInputView) {
        voiceRecorder.resumeRecording()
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

extension ChatInputViewManager: UIImagePickerControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String : Any]) {
        presentingViewController.dismiss(animated: true, completion: nil)

        guard let type = info[UIImagePickerControllerMediaType] as? String else {
            showMediaPickFailed()
            return
        }

        loadPreviewItems(fromImagePickerInfo: info, mediaType: type,
                         recordedHere: picker.sourceType == .camera) { [weak self] items, error in
            guard let self = self else {
                return
            }
            if items.isEmpty {
                PickedMediaLoader.showProblem(error)
                return
            }
            self.presentMediaPreview(items: items)
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        presentingViewController.dismiss(animated: true, completion: nil)
    }
}

extension ChatInputViewManager: UINavigationControllerDelegate {}

@available(iOS 14.0, *)
extension ChatInputViewManager: PHPickerViewControllerDelegate {
    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        presentingViewController.dismiss(animated: true, completion: nil)

        guard !results.isEmpty else {
            return
        }

        loadPreviewItems(fromPickerResults: results) { [weak self] loaded in
            guard let self = self else {
                return
            }
            // KHANDAQ (task 14): what was not taken is named, why too: a video over the limit, one that
            // did not come from iCloud. It said "Couldn't take the file", or nothing when others came.
            if loaded.items.isEmpty {
                PickedMediaLoader.showProblem(loaded.problem)
                return
            }
            self.presentMediaPreview(items: loaded.items, problem: loaded.problem)
        }
    }
}

extension ChatInputViewManager {
    func endUserInteraction() {
        typingPause.stop()
        // After the contact is removed from the conversation the chat is gone from Realm.
        guard !chat.isInvalidated else {
            return
        }
        // KHANDAQ (03.12.2026): the submanagers are held weakly, and this runs from deinit too: a screen that outlives
        // its profile's manager (the profile closed or switched while the screen is still held) has nobody left to
        // tell. Unwrapping one that had gone crashed the app as the screen went.
        // KHANDAQ (task 28): never from the Saved chat (AirTypingGate): it has no friend, and objcTox takes friend number
        // 0 for it, so its "not typing" went to the first contact of the profile.
        if let submanagerChats = submanagerChats, !chat.isSavedMessages {
            try? submanagerChats.setIsTyping(false, in: chat)
        }
        if let submanagerObjects = submanagerObjects, let inputView = inputView {
            // KHANDAQ (28.11.2026): while the field holds an edit, the draft is what it held before.
            submanagerObjects.change(chat, enteredText: messageEditor?.draftWhileEditing ?? inputView.text)
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos shared to this chat from another app open the
    /// send preview, as from the attach sheet, once nothing stands over the chat.
    func presentHandedMedia() {
        guard let chat = chat, !chat.isInvalidated, let chatId = chat.uniqueIdentifier else {
            return
        }
        SharedMediaHandoff.shared.deliver(toChat: chatId, over: presentingViewController) { [weak self] handed in
            // A shared video over the limit is refused as a picked one is (MED-14): named over the preview, or alone.
            guard !handed.items.isEmpty else {
                PickedMediaLoader.showProblem(handed.problem)
                return
            }
            self?.presentMediaPreview(items: handed.items, problem: handed.problem, caption: handed.caption)
        }
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file of a share to this chat that was not read is said
        // under the field once nothing stands over the chat, after the preview of the share's photos.
        SharedMediaHandoff.shared.deliverNotice(toChat: chatId, over: presentingViewController) { [weak self] words in
            self?.inputView?.hintView?.showNotice(words)
        }
    }
}

extension ChatInputViewManager: UIDocumentPickerDelegate {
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

        // KHANDAQ (#135): send the picked audio file. Saved Messages stores it locally.
        if chat.isSavedMessages {
            // KHANDAQ (task 14, part 2): copied off the main thread; the file stays reachable until its copy ends.
            let held = url.startAccessingSecurityScopedResource()
            keepInSaved([(.path(url.path, move: false), url.lastPathComponent)], replyHeader: fileReplyHeaderTaker?(),
                        playsSound: true) {
                if held {
                    url.stopAccessingSecurityScopedResource()
                }
            }
            return
        }

        // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): one over the cap is refused at once, named, with its size
        // and the limit, before anything of it is copied and without the sound of a send.
        if let refusal = AirFileLimits.personRefusal(forFileAt: url.path) {
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusal, retryBlock: nil)
            return
        }
        // KHANDAQ (ideas 1): it leaves on Send under its name and size (AirPickedFile). Saved Messages
        // above keeps it on this device, so nothing is sent by mistake there.
        guard let source = (inputView as UIView?) ?? presentingViewController?.view else {
            return
        }
        let sheet = AirPickedFile.confirmation(for: url, source: source) { [weak self] in
            self?.sendPickedFile(at: url)
        }
        presentingViewController.present(sheet, animated: true, completion: nil)
    }

    /// The file picked with File or Audio, once Send was tapped under its name.
    private func sendPickedFile(at url: URL) {
        // The contact may have been removed while the question was up.
        guard !chat.isInvalidated else {
            return
        }
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }
        var refused = false
        submanagerFiles.sendFile(atPath: url.path, moveToUploads: true, replyHeader: fileReplyHeaderTaker?(), to: chat) { error in
            refused = true
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
        }
        if !refused {
            AlertAudioPlayer.shared.playMessageSent()
        }
    }
}

/// Saved Messages keeps its files on this device, in a folder of their own; a file shared from another
/// app into Saved Messages goes there too (stage 5).
extension ChatInputViewManager {
    /// Persistent dir for files kept only in Saved Messages (no Tox transfer).
    static func savedFilesDirectory() -> URL? {
        // KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1): the second space keeps them in its own folder, sealed.
        if OpenSpace.current != nil {
            return SpaceFiles.appFolder("KhandaqSaved", staging: false)
        }
        guard let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        let dir = base.appendingPathComponent("KhandaqSaved", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true, attributes: nil)
        return dir
    }

    /// A file already in the folder of Saved files, recorded as a message of the Saved Messages `chat`; with
    /// `replyHeader` (KHANDAQ 28.11.2026), kept with the reply bar open, it answers that message.
    static func recordSavedFile(atPath path: String, fileName: String, to chat: OCTChat, objects: OCTSubmanagerObjects,
                                replyHeader: String? = nil, fileIdHex: String? = nil) {
        // KHANDAQ (task 18, I8): the size of what it holds, a sealed copy of a sealed file of the space included.
        let size = SpaceMedia.plainSize(path) ?? 0
        let uti = (fileName as NSString).pathExtension.isEmpty ? nil :
            UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension,
                                                  (fileName as NSString).pathExtension as CFString, nil)?.takeRetainedValue() as String?
        // KHANDAQ (task 18, I8; DESIGN-spaces.md F12): in the open second space the file is kept sealed under its key,
        // and nothing of it stays plain; a copy of one of its sealed files is sealed already.
        if OCTSpaceFiles.isInSpace(path) && !OCTSpaceFiles.isSealedFile(atPath: path) {
            _ = OCTSpaceFiles.sealFile(atPath: path, toPath: path, keepPlainCopy: false)
        }
        // KHANDAQ (task 30): a circle keeps its tag as the id of its row, so it stands round as one sent does.
        let message: OCTMessageAbstract? = fileIdHex == nil
            ? objects.addSavedFileMessage(withPath: path, fileName: fileName, fileSize: size, fileUTI: uti, to: chat)
            : objects.addSavedFileMessage(withPath: path, fileName: fileName, fileSize: size, fileUTI: uti,
                                          fileIdHex: fileIdHex, to: chat)
        if let replyHeader = replyHeader, let message = message {
            objects.setReplyHeader(replyHeader, onSavedFileMessage: message)
        }
    }
}

fileprivate extension ChatInputViewManager {
    // KHANDAQ (Figma iOS page): pick any document and send it as a file (same delegate/send path).
    func presentDocumentFilePicker() {
        let controller = UIDocumentPickerViewController(documentTypes: [kUTTypeItem as String], in: .import)
        controller.delegate = self
        presentingViewController.present(controller, animated: true, completion: nil)
    }

    func presentPhotoLibraryPicker() {
        if #available(iOS 14.0, *) {
            let controller = PickedMediaLoader.libraryPicker(selectionLimit: Self.mediaPerSendLimit, delegate: self)
            presentingViewController.present(controller, animated: true, completion: nil)
        } else if UIImagePickerController.isSourceTypeAvailable(.photoLibrary) {
            let controller = UIImagePickerController()
            controller.delegate = self
            controller.sourceType = .photoLibrary
            controller.mediaTypes = [kUTTypeImage as String, kUTTypeMovie as String]
            controller.videoQuality = .typeMedium
            presentingViewController.present(controller, animated: true, completion: nil)
        }
    }

    func sendImage(imagePickerInfo: [String : Any]) {
        if let image = (imagePickerInfo[UIImagePickerControllerEditedImage] ?? imagePickerInfo[UIImagePickerControllerOriginalImage]) as? UIImage {
            sendImageData(image, fileName: fileNameFromImageInfo(imagePickerInfo))
            return
        }

        if let imageURL = imagePickerInfo[UIImagePickerControllerImageURL] as? URL {
            let accessing = imageURL.startAccessingSecurityScopedResource()
            defer {
                if accessing {
                    imageURL.stopAccessingSecurityScopedResource()
                }
            }

            if let data = try? Data(contentsOf: imageURL) {
                sendFileData(data, fileName: imageURL.lastPathComponent)
                return
            }
            if let image = UIImage(contentsOfFile: imageURL.path) {
                sendImageData(image, fileName: imageURL.lastPathComponent)
                return
            }
        }

        if let asset = imagePickerInfo[UIImagePickerControllerPHAsset] as? PHAsset {
            sendImageFromPHAsset(asset, fallbackFileName: fileNameFromImageInfo(imagePickerInfo))
            return
        }

        showMediaPickFailed()
    }

    func sendMovie(imagePickerInfo: [String : Any]) {
        if let url = imagePickerInfo[UIImagePickerControllerMediaURL] as? URL {
            enqueueVideoSend(from: url)
            return
        }

        if let asset = imagePickerInfo[UIImagePickerControllerPHAsset] as? PHAsset, asset.mediaType == .video {
            sendMovieFromPHAsset(asset)
            return
        }

        showMediaPickFailed()
    }

    /// `replyHeader` goes with the first video only (KHANDAQ 28.11.2026: the first file of a send carries the reply).
    func enqueueVideoSendSequence(_ videos: [(url: URL, fileName: String?)], caption: String = "", replyHeader: String? = nil) {
        guard !videos.isEmpty else {
            if !caption.isEmpty {
                sendCaptionMessage(caption)
            }
            return
        }

        // KHANDAQ (#204-A): Saved Messages is a LOCAL self-chat with no Tox size limit, so a video does
        // NOT need the AVAssetExportSession transcode pipeline. That async pipeline was the silent-failure
        // point: a failed export (or a failed copy, said nowhere then) left NO
        // message and NO error. Store the picked video directly, exactly like photos/documents do.
        // KHANDAQ (task 14, part 2): copied off the main thread, one at a time, the caption after them; a copy that
        // fails is said (keepInSaved).
        if chat.isSavedMessages {
            // #204-B: prefer the original picked name over the UUID staging name.
            keepInSaved(videos.map { (.path($0.url.path, move: false), $0.fileName ?? $0.url.lastPathComponent) },
                        replyHeader: replyHeader, caption: caption)
            return
        }

        var remaining = videos
        var reply = replyHeader
        // KHANDAQ (review 0.2.56): the sequence does not keep the screen. It did, so a screen that went
        // away stopped none of its videos, and the next one was put up on a screen no longer there.
        func sendNext(with manager: ChatInputViewManager) {
            guard !remaining.isEmpty else {
                return
            }
            let video = remaining.removeFirst()
            // The last video carries the caption so it lands right after that video's file message.
            let itemCaption = remaining.isEmpty ? caption : ""
            let itemReply = reply
            reply = nil
            manager.enqueueVideoSend(from: video.url, caption: itemCaption, replyHeader: itemReply) { [weak manager] cancelled in
                guard !cancelled, let manager = manager else {
                    return
                }
                sendNext(with: manager)
            }
        }
        sendNext(with: self)
    }

    func sendPreparedVideo(at url: URL, caption: String = "", replyHeader: String? = nil, fileIdHex: String? = nil) {
        let path = url.path
        videoSendQueue.async { [weak self] in
            guard let self = self else {
                return
            }

            DispatchQueue.main.async {
                let trimmed = caption.trimmingCharacters(in: .whitespacesAndNewlines)
                if self.chat.isSavedMessages {
                    self.keepInSaved([(.path(path, move: false), url.lastPathComponent)], replyHeader: replyHeader,
                                     caption: trimmed)
                    return
                }
                // sendFile creates the file message synchronously, so the caption sent right after pairs.
                self.submanagerFiles.sendFile(atPath: path, moveToUploads: true, replyHeader: replyHeader, fileIdHex: fileIdHex,
                                              to: self.chat) { error in
                    handleErrorWithType(.sendFileToFriend, error: error as NSError)
                }
                if !trimmed.isEmpty {
                    self.sendCaptionMessage(trimmed)
                }
            }
        }
    }

    /// `replyHeader`: the reply of the video, which goes with it again on Retry. KHANDAQ (task 14, DESIGN-media-albums.md
    /// 2.5): `fileIdHex`, the id of an item of an album, which it goes under again, so that it keeps its cell.
    func showVideoSendError(_ error: Error, retryURL: URL?, replyHeader: String? = nil, fileIdHex: String? = nil) {
        let message = (error as? LocalizedError)?.errorDescription ?? String(localized: "video_send_preparation_failed")
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): a video that could not be cleaned does not go as one;
        // it may go as a file, as it is, when the person says so.
        if case VideoSendError.notMedia(let kept)? = error as? VideoSendError {
            OutgoingMedia.offerAsFiles([kept], reason: message, send: { [weak self] in
                self?.sendKeptVideoAsFile(kept, replyHeader: replyHeader, fileIdHex: fileIdHex)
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
                self?.enqueueVideoSend(from: url, replyHeader: replyHeader, fileIdHex: fileIdHex)
            }
        }

        UIAlertController.showErrorWithMessage(message, retryBlock: retryBlock)
    }

    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): the video that could not go as one, sent as a file, as it
    /// is, under the id it was to go under; refused as a person's file over the cap is.
    func sendKeptVideoAsFile(_ kept: URL, replyHeader: String?, fileIdHex: String?) {
        guard let files = submanagerFiles, let chat = chat, !chat.isInvalidated else {
            try? FileManager.default.removeItem(at: kept)
            return
        }
        if let refusal = AirFileLimits.personRefusal(forFileAt: kept.path) {
            try? FileManager.default.removeItem(at: kept)
            UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusal, retryBlock: nil)
            return
        }
        var refused = false
        files.sendFile(atPath: kept.path, moveToUploads: true, replyHeader: replyHeader, fileIdHex: fileIdHex, to: chat) { error in
            refused = true
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
        }
        if !refused {
            AlertAudioPlayer.shared.playMessageSent()
        }
    }

    func sendMovieFile(at url: URL) {
        enqueueVideoSend(from: url)
    }

    /// KHANDAQ (large media): the JPEG is encoded off the main queue (a full-size photo takes a
    /// noticeable moment, and the preview hands over up to twenty); the file message is created on the main
    /// queue after the ones before it. `completion` runs there after it, unless the chat is gone by then.
    func sendImageData(_ image: UIImage, fileName: String?, replyHeader: String? = nil, fileIdHex: String? = nil,
                       completion: (() -> Void)? = nil) {
        imageEncodeQueue.async {
            // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 4): cleaned of what UIKit writes of its own.
            let data = autoreleasepool {
                OutgoingMedia.cleanedPhoto(UIImageJPEGRepresentation(image, 0.9))
            }
            DispatchQueue.main.async {
                guard self.submanagerFiles != nil, !self.chat.isInvalidated else {
                    return
                }
                if let data = data {
                    // KHANDAQ (media albums): a name an album made distinct is kept as it is. KHANDAQ (wave 10.12,
                    // docs/MEDIA-METADATA.md section 7): any other goes as `photo_` and eight hex digits, not under the
                    // name of its source, which a camera makes of the moment it was taken.
                    let mediaName = OutgoingMedia.name(.photo, fileExtension: "jpg")
                    let name = fileIdHex == nil ? mediaName : (fileName ?? mediaName)
                    self.sendFileData(data, fileName: name, replyHeader: replyHeader, fileIdHex: fileIdHex)
                }
                else {
                    self.showMediaPickFailed()
                }
                completion?()
            }
        }
    }

    func sendFileData(_ data: Data, fileName: String, replyHeader: String? = nil, fileIdHex: String? = nil) {
        if chat.isSavedMessages {
            keepInSaved([(.data(data), fileName)], replyHeader: replyHeader)
            return
        }

        submanagerFiles.send(data, withFileName: fileName, replyHeader: replyHeader, fileIdHex: fileIdHex, to: chat) { (error: Error) in
            handleErrorWithType(.sendFileToFriend, error: error as NSError)
        }
    }

    /// KHANDAQ (media albums, DESIGN-media-albums.md 2.5 and 5.6): the items one after another in the order of the
    /// preview, each with its tag as its Tox file id and a name of its own, the reply on item 0; then the caption with its
    /// tag as its msgV3 id. The wake of item 0 says what the album holds and carries the caption; the rest wake nobody.
    /// A video called off stops the album; one that could not be prepared leaves its cell out.
    func sendAlbum(_ items: [MediaSendPreviewItem], caption: String, plan: MediaAlbum.Plan, replyHeader: String?) {
        OCTPushPreview.setAlbumCaption(caption.isEmpty ? nil : caption, forAlbumIdHex: plan.shape.album)
        let names = MediaAlbum.distinctNames(items.map { item -> String in
            switch item {
                case .image:
                    // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 7).
                    return OutgoingMedia.name(.photo, fileExtension: "jpg")
                case .video(let url, let fileName):
                    return fileName ?? url.lastPathComponent
            }
        })
        var next = 0
        var handed = 0
        func sendNext(with manager: ChatInputViewManager?) {
            guard let manager = manager, !manager.chat.isInvalidated else {
                return
            }
            guard next < items.count else {
                manager.sendAlbumCaption(caption, plan: plan, anyItemWent: handed > 0)
                return
            }
            let index = next
            next += 1
            let reply = index == 0 ? replyHeader : nil
            switch items[index] {
                case .image(let image, _):
                    manager.sendImageData(image, fileName: names[index], replyHeader: reply, fileIdHex: plan.itemIds[index]) {
                        [weak manager] in
                        handed += 1
                        sendNext(with: manager)
                    }
                case .video(let url, _):
                    manager.enqueueVideoSend(from: url, replyHeader: reply, fileIdHex: plan.itemIds[index]) { [weak manager] cancelled in
                        guard !cancelled else {
                            // The rest of the album stays here, as a cancelled sequence of videos does.
                            if handed > 0 {
                                manager?.sendAlbumCaption(caption, plan: plan, anyItemWent: true)
                            }
                            return
                        }
                        handed += 1
                        sendNext(with: manager)
                    }
            }
        }
        sendNext(with: self)
    }

    /// The caption of an album, after its items: with its tag; as a plain text when no item went.
    private func sendAlbumCaption(_ caption: String, plan: MediaAlbum.Plan, anyItemWent: Bool) {
        guard !caption.isEmpty else {
            return
        }
        guard anyItemWent, let captionId = plan.captionId else {
            sendCaptionMessage(caption)
            return
        }
        submanagerChats.sendAlbumCaption(to: chat, text: caption, messageIdHex: captionId, successBlock: { [weak self] message in
            if let message = message {
                self?.submanagerObjects.markMessage(asCaption: message)
            }
        }, failureBlock: { error in
            if let error = error as NSError? {
                handleErrorWithType(.sendMessageToFriend, error: error)
            }
        })
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): files kept in Saved Messages, copied off the main
    /// thread one at a time after those of every send before (SavedMessagesQueue), the first with `replyHeader`, then
    /// `caption` as their caption. "Saving to Saved Messages" while they still copy after 1 s, and how many failed
    /// once they all ended; the sound of a send, when `playsSound`, once any of them is kept. `whenDone` then.
    /// `fileIdHex` (task 30): the id the first file is kept under, a circle's tag; nil keeps none, as before.
    func keepInSaved(_ files: [(source: SavedMessagesQueue.Step.Source, fileName: String)], replyHeader: String?,
                     caption: String = "", playsSound: Bool = false, fileIdHex: String? = nil,
                     whenDone: (() -> Void)? = nil) {
        guard let chat = self.chat, let objects = submanagerObjects else {
            whenDone?()
            return
        }
        var steps = files.enumerated().map { index, file -> SavedMessagesQueue.Step in
            let reply = index == 0 ? replyHeader : nil
            let id = index == 0 ? fileIdHex : nil
            return .file(file.source, named: file.fileName) { path in
                guard let path = path, !chat.isInvalidated else {
                    return
                }
                Self.recordSavedFile(atPath: path, fileName: file.fileName, to: chat, objects: objects, replyHeader: reply,
                                     fileIdHex: id)
            }
        }
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a copy without room for it is refused at once, with the
        // room it needs; nothing of a send whose every file is refused is kept.
        let roomy = SavedMessagesQueue.withRoom(steps)
        if !roomy.refused.isEmpty {
            if let view = presentingViewController?.view {
                _ = AirToast.show(roomy.refused.joined(separator: "\n"), in: view)
            }
            if roomy.kept.isEmpty {
                whenDone?()
                return
            }
        }
        steps = roomy.kept
        let words = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        if !words.isEmpty {
            // KHANDAQ (task 50): a caption longer than a note is kept as several; the first is the caption of the files.
            steps.append(.text {
                guard !chat.isInvalidated, let message = objects.addSavedNotes(words, to: chat).first else {
                    return
                }
                objects.markMessage(asCaption: message)
            })
        }
        let place = { [weak self] () -> UIView? in
            return self?.presentingViewController?.view
        }
        SavedMessagesQueue.shared.run(steps, slow: {
            if let view = place() {
                _ = AirToast.show(String(localized: "air_saved_saving"), in: view)
            }
        }, done: { count, failed in
            if playsSound && count > failed {
                AlertAudioPlayer.shared.playMessageSent()
            }
            if failed > 0, let view = place() {
                _ = AirToast.show(SavedMessagesQueue.failedText(failed: failed, of: count), in: view)
            }
            whenDone?()
        })
    }

    func sendImageFromPHAsset(_ asset: PHAsset, fallbackFileName: String?) {
        let options = PHImageRequestOptions()
        options.deliveryMode = .highQualityFormat
        options.isNetworkAccessAllowed = true

        PHImageManager.default().requestImageData(for: asset, options: options) { [weak self] data, _, _, info in
            guard let strongSelf = self else {
                return
            }

            DispatchQueue.main.async {
                if let data = data {
                    var fileName = fallbackFileName
                    if fileName == nil || fileName!.isEmpty {
                        if let resource = PHAssetResource.assetResources(for: asset).first {
                            fileName = resource.originalFilename
                        }
                    }
                    if let image = UIImage(data: data) {
                        strongSelf.sendImageData(image, fileName: fileName)
                        return
                    }
                    strongSelf.sendFileData(data, fileName: Self.normalizedImageFileName(fileName))
                    return
                }

                if (info?[PHImageCancelledKey] as? Bool) == true {
                    return
                }

                PHImageManager.default().requestImage(for: asset,
                                                      targetSize: PHImageManagerMaximumSize,
                                                      contentMode: .aspectFit,
                                                      options: options) { image, _ in
                    DispatchQueue.main.async {
                        guard let image = image else {
                            strongSelf.showMediaPickFailed()
                            return
                        }
                        strongSelf.sendImageData(image, fileName: fallbackFileName)
                    }
                }
            }
        }
    }

    func sendMovieFromPHAsset(_ asset: PHAsset) {
        guard let resource = PHAssetResource.assetResources(for: asset).first(where: { $0.type == .video || $0.type == .fullSizeVideo }) else {
            showMediaPickFailed()
            return
        }

        let ext = (resource.originalFilename as NSString).pathExtension
        let tempURL = URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(ext.isEmpty ? "mov" : ext)

        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true

        PHAssetResourceManager.default().writeData(for: resource, toFile: tempURL, options: options) { [weak self] error in
            guard let strongSelf = self else {
                return
            }

            if let error = error {
                os_log("sendMovieFromPHAsset:export_failed %{public}@", error.localizedDescription)
                DispatchQueue.main.async {
                    strongSelf.showVideoSendError(error, retryURL: nil)
                }
                return
            }

            DispatchQueue.main.async {
                strongSelf.enqueueVideoSend(from: tempURL)
            }
        }
    }

    func isImageMediaType(_ type: String) -> Bool {
        UTTypeConformsTo(type as CFString, kUTTypeImage)
    }

    func isMovieMediaType(_ type: String) -> Bool {
        let cfType = type as CFString
        return UTTypeConformsTo(cfType, kUTTypeMovie)
            || UTTypeConformsTo(cfType, kUTTypeVideo)
            || UTTypeConformsTo(cfType, kUTTypeMPEG4)
    }

    func movieTypeIdentifiers() -> [String] {
        PickedMediaLoader.movieTypes
    }

    /// KHANDAQ (task 55): `recordedHere`, a video the camera of this chat recorded (stagePickerVideo).
    func stageVideoURL(_ sourceURL: URL, recordedHere: Bool = false,
                       completion: @escaping (Result<URL, Error>) -> Void) {
        videoSendQueue.async {
            autoreleasepool {
                do {
                    let staged = try VideoSendPreprocessor.shared.stagePickerVideo(at: sourceURL, recordedHere: recordedHere)
                    DispatchQueue.main.async {
                        completion(.success(staged))
                    }
                } catch {
                    DispatchQueue.main.async {
                        completion(.failure(error))
                    }
                }
            }
        }
    }

    func showMediaPickFailed() {
        UIAlertController.showWithTitle(String(localized: "error_failed_pick_media"),
                                        message: String(localized: "error_try_again_message"),
                                        retryBlock: nil)
    }

    /// `problem`: what of the choice was not taken, said over the preview once it is up (task 14).
    /// `caption`: what the caption field starts with (KHANDAQ task 24, D2: the files of a group's send that went to a
    /// person).
    func presentMediaPreview(items: [MediaSendPreviewItem], problem: Error? = nil, caption: String = "") {
        // KHANDAQ: dismiss the chat input keyboard before showing the media-send preview. Otherwise the
        // still-active keyboard overlapped the preview / caption editor when sending video with a caption.
        presentingViewController.view.endEditing(true)
        // KHANDAQ (tester 8265): "Add" on the preview picks more for the same send, up to what the Gallery takes.
        // KHANDAQ (media albums): two to twenty go as one album to a person; Saved Messages keeps them as before.
        let controller = MediaSendPreviewController(items: items, maxItemCount: Self.mediaPerSendLimit,
                                                    offersAlbum: !chat.isSavedMessages)
        controller.delegate = self
        controller.initialCaption = caption
        presentingViewController.present(controller, animated: true) {
            if let problem = problem {
                PickedMediaLoader.showProblem(problem)
            }
        }
    }

    /// KHANDAQ (large media): the banner while the items load (unless a video is being prepared and its
    /// banner is up), in the order they were chosen. The providers answer on queues of their own, and
    /// all of them appended to one array here. Not called back after Cancel on the banner.
    @available(iOS 14.0, *)
    func loadPreviewItems(fromPickerResults results: [PHPickerResult], completion: @escaping (PickedMediaLoader.Loaded) -> Void) {
        PickedMediaLoader.load(results,
                               movieTypes: movieTypeIdentifiers(),
                               bannerHost: isVideoSendInProgress ? nil : presentingViewController,
                               message: String(localized: "media_pick_loading"),
                               completion: completion)
    }

    /// KHANDAQ (task 55): `recordedHere`, what the camera of this chat recorded, not what was picked from the library.
    func loadPreviewItems(fromImagePickerInfo info: [String: Any], mediaType: String, recordedHere: Bool = false,
                          completion: @escaping ([MediaSendPreviewItem], Error?) -> Void) {
        var items: [MediaSendPreviewItem] = []

        if isImageMediaType(mediaType) {
            if let image = (info[UIImagePickerControllerEditedImage] ?? info[UIImagePickerControllerOriginalImage]) as? UIImage {
                items.append(.image(image, fileName: fileNameFromImageInfo(info)))
                completion(items, nil)
                return
            }

            if let imageURL = info[UIImagePickerControllerImageURL] as? URL {
                let accessing = imageURL.startAccessingSecurityScopedResource()
                defer {
                    if accessing {
                        imageURL.stopAccessingSecurityScopedResource()
                    }
                }

                if let image = UIImage(contentsOfFile: imageURL.path) {
                    items.append(.image(image, fileName: imageURL.lastPathComponent))
                    completion(items, nil)
                    return
                }
            }

            if let asset = info[UIImagePickerControllerPHAsset] as? PHAsset {
                let options = PHImageRequestOptions()
                options.deliveryMode = .highQualityFormat
                options.isNetworkAccessAllowed = true
                PHImageManager.default().requestImage(for: asset,
                                                      targetSize: PHImageManagerMaximumSize,
                                                      contentMode: .aspectFit,
                                                      options: options) { image, _ in
                    DispatchQueue.main.async {
                        if let image = image {
                            completion([.image(image, fileName: self.fileNameFromImageInfo(info))], nil)
                        } else {
                            completion([], nil)
                        }
                    }
                }
                return
            }

            completion([], nil)
            return
        }

        if isMovieMediaType(mediaType) {
            if let url = info[UIImagePickerControllerMediaURL] as? URL {
                let originalName = url.lastPathComponent
                stageVideoURL(url, recordedHere: recordedHere) { result in
                    switch result {
                    case .success(let staged):
                        completion([.video(staged, fileName: originalName)], nil)
                    case .failure(let error):
                        // KHANDAQ (task 14): why, with the name: too large, too long, no room.
                        completion([], error)
                    }
                }
                return
            }

            if let asset = info[UIImagePickerControllerPHAsset] as? PHAsset, asset.mediaType == .video {
                guard let resource = PHAssetResource.assetResources(for: asset).first(where: { $0.type == .video || $0.type == .fullSizeVideo }) else {
                    completion([], nil)
                    return
                }

                let ext = (resource.originalFilename as NSString).pathExtension
                let tempURL = URL(fileURLWithPath: NSTemporaryDirectory())
                    .appendingPathComponent(UUID().uuidString)
                    .appendingPathExtension(ext.isEmpty ? "mov" : ext)

                let options = PHAssetResourceRequestOptions()
                options.isNetworkAccessAllowed = true
                // Saved Messages keeps a video of any size (#204-A); read here, on the main queue, for Realm.
                let weighed = !chat.isSavedMessages
                PHAssetResourceManager.default().writeData(for: resource, toFile: tempURL, options: options) { error in
                    // KHANDAQ (task 14): the copy is weighed as a picked one is (stagePickerVideo): a video over
                    // the cap was refused only after Send and its sound. A copy that failed names the video.
                    let refusal: Error?
                    if let error = error {
                        try? FileManager.default.removeItem(at: tempURL)
                        refusal = VideoSendError.picked(error, name: resource.originalFilename)
                    }
                    else {
                        refusal = weighed
                            ? VideoSendPreprocessor.shared.refusal(forPickedVideoAt: tempURL, name: resource.originalFilename)
                            : nil
                        if refusal != nil {
                            try? FileManager.default.removeItem(at: tempURL)
                        }
                    }
                    DispatchQueue.main.async {
                        if let refusal = refusal {
                            completion([], refusal)
                        } else {
                            completion([.video(tempURL, fileName: resource.originalFilename)], nil)
                        }
                    }
                }
                return
            }
        }

        completion([], nil)
    }
}

// KHANDAQ (media albums): what Send of the preview sends, internal for MediaAlbumOldClientTests.
extension ChatInputViewManager {
    /// `completion` runs on the main queue once the video went, failed or was cancelled (true). `replyHeader`: the
    /// reply the video answers (KHANDAQ 28.11.2026, fileReplyHeaderTaker).
    func enqueueVideoSend(from sourceURL: URL, caption: String = "", replyHeader: String? = nil, fileIdHex: String? = nil,
                          completion: ((_ cancelled: Bool) -> Void)? = nil) {
        guard !isVideoSendInProgress else {
            showVideoSendError(VideoSendError.busy, retryURL: sourceURL, replyHeader: replyHeader, fileIdHex: fileIdHex)
            completion?(false)
            return
        }
        guard let chat = chat, !chat.isInvalidated else {
            completion?(false)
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
                // Over, unless Cancel let another video of this chat start already.
                if self?.videoSend?.banner == banner {
                    self?.videoSend = nil
                }

                // KHANDAQ (large media): a cancelled preparation has nothing to send, and a cancelled
                // video ends its sequence.
                if case .failure(let error) = result, VideoSendError.isCancellation(error) {
                    completion?(true)
                    return
                }

                guard let self = self else {
                    completion?(false)
                    return
                }

                switch result {
                case .success(let preparedURL):
                    self.sendPreparedVideo(at: preparedURL, caption: caption, replyHeader: replyHeader, fileIdHex: fileIdHex)
                case .failure(let error):
                    self.showVideoSendError(error, retryURL: sourceURL, replyHeader: replyHeader, fileIdHex: fileIdHex)
                }

                completion?(false)
            }
        })
        videoSend = (banner: banner, preparation: preparation)
    }

    /// Stops the video this chat prepares and takes its entry away, so that another one can start at
    /// once; with `banner`, only while that entry's video is the one in progress.
    func cancelVideoSend(banner: Int? = nil) {
        guard let videoSend = videoSend, banner == nil || banner == videoSend.banner else {
            return
        }
        self.videoSend = nil
        VideoSendPreprocessor.shared.cancelPreparation(videoSend.preparation)
        VideoPreparationBoard.shared.end(videoSend.banner)
    }

    func sendConfirmedPreviewItems(_ items: [MediaSendPreviewItem], caption: String, asAlbum: Bool = false) {
        // KHANDAQ (sounds, 29.11.2026): one message_out for the whole send, as it goes: a photo is encoded and
        // a video prepared first, and the Retry of a video that failed to prepare stays quiet.
        if !items.isEmpty {
            AlertAudioPlayer.shared.playMessageSent()
        }
        let trimmedCaption = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (28.11.2026): with the reply bar open the first file of the send answers that message: the first
        // photo, the first video when there is none; the caption goes as a plain text (sendCaptionMessage).
        let replyHeader = items.isEmpty ? nil : fileReplyHeaderTaker?()

        // KHANDAQ (media albums, DESIGN-media-albums.md 2.5): one album, in the order of the preview.
        let videoCount = items.filter { if case .video = $0 { return true } else { return false } }.count
        if asAlbum, !chat.isSavedMessages,
           let plan = MediaAlbum.plan(count: items.count, videos: videoCount, hasCaption: !trimmedCaption.isEmpty) {
            sendAlbum(items, caption: trimmedCaption, plan: plan, replyHeader: replyHeader)
            return
        }

        var images: [(image: UIImage, fileName: String?)] = []
        var videos: [(url: URL, fileName: String?)] = []
        for item in items {
            switch item {
            case .image(let image, let fileName):
                images.append((image, fileName))
            case .video(let url, let fileName):
                videos.append((url, fileName))
            }
        }

        let afterPhotos = { [weak self] in
            guard let self = self else {
                return
            }
            if videos.isEmpty {
                // The photos' file messages exist by now, so the caption pairs with the last one.
                if !trimmedCaption.isEmpty {
                    self.sendCaptionMessage(trimmedCaption)
                }
                return
            }

            // Video prep is async — let the LAST video carry the caption so it follows the video's file message.
            self.enqueueVideoSendSequence(videos, caption: trimmedCaption, replyHeader: images.isEmpty ? replyHeader : nil)
        }

        guard let last = images.indices.last else {
            afterPhotos()
            return
        }
        for (index, photo) in images.enumerated() {
            sendImageData(photo.image, fileName: photo.fileName, replyHeader: index == 0 ? replyHeader : nil,
                          completion: index == last ? afterPhotos : nil)
        }
    }
}

fileprivate extension ChatInputViewManager {
    /// KHANDAQ (28.11.2026): the caption of media goes as a plain text: a reply chosen for the send went with its
    /// first file (fileReplyHeaderTaker), and the composer of the field, which puts a reply's header in, is not asked.
    func sendCaptionMessage(_ text: String) {
        let outgoing = text

        // Saved Messages: friend-less local chat — store + flag locally, no Tox send. KHANDAQ (task 14, part 2): in its
        // turn after the files it is the caption of, which are copied off the main thread (keepInSaved).
        if chat.isSavedMessages {
            keepInSaved([], replyHeader: nil, caption: outgoing)
            return
        }

        // KHANDAQ (long texts): a caption longer than one message goes as several; the first is the
        // caption of the media, the rest follow it as texts. KHANDAQ (task 50): a message holds 4096 characters.
        let parts = AirTextLimit.messages(ofComposed: outgoing, body: text)
        var alerted = false
        submanagerChats.sendMessageParts(to: chat, parts: parts, type: .normal, successBlock: { [weak self] message, index in
            // Mark as caption so it renders merged into the preceding media bubble (Telegram-style).
            if index == 0, let message = message {
                self?.submanagerObjects.markMessage(asCaption: message)
            }
        }, failureBlock: { error, _ in
            DispatchQueue.main.async {
                guard !alerted else {
                    return
                }
                alerted = true
                // E21: without an error the words still say what failed.
                handleErrorWithType(.sendMessageToFriend, error: error as NSError?)
            }
        })
    }

    func fileNameFromImageInfo(_ info: [String: Any]) -> String? {
        guard let url = info[UIImagePickerControllerReferenceURL] as? URL else {
            return nil
        }

        let fetchResult = PHAsset.fetchAssets(withALAssetURLs: [url], options: nil)

        guard let asset = fetchResult.firstObject else {
            return nil
        }

        if #available(iOS 9.0, *) {
            if let resource = PHAssetResource.assetResources(for: asset).first {
                return resource.originalFilename
            }
        } else {
            // Fallback on earlier versions
            if let name = asset.value(forKey: "filename") as? String {
                return name
            }
        }

        return nil
    }

    /// Safe cross-platform name: ASCII, no spaces/colons, always `.jpg`.
    static func normalizedImageFileName(_ fileName: String?) -> String {
        if let fileName = fileName, !fileName.isEmpty {
            let base = (fileName as NSString).deletingPathExtension
            let sanitized = base
                .replacingOccurrences(of: "/", with: "-")
                .replacingOccurrences(of: ":", with: "-")
                .replacingOccurrences(of: " ", with: "_")
                .components(separatedBy: CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "._-")).inverted)
                .joined()
            if !sanitized.isEmpty {
                return sanitized + ".jpg"
            }
        }

        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd_HHmmss"
        return "Photo_\(formatter.string(from: Date())).jpg"
    }
}

extension ChatInputViewManager: MediaSendPreviewControllerDelegate {
    func mediaSendPreviewControllerDidCancel(_ controller: MediaSendPreviewController) {
        controller.dismiss(animated: true, completion: nil)
    }

    func mediaSendPreviewController(_ controller: MediaSendPreviewController,
                                    didConfirm items: [MediaSendPreviewItem],
                                    caption: String) {
        let asAlbum = controller.sendsAsAlbum
        controller.dismiss(animated: true) { [weak self] in
            self?.sendConfirmedPreviewItems(items, caption: caption, asAlbum: asAlbum)
        }
    }
}
