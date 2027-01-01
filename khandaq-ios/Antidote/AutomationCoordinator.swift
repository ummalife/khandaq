// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import MobileCoreServices
import os

class AutomationCoordinator: NSObject {
    fileprivate weak var submanagerFiles: OCTSubmanagerFiles!

    fileprivate var fileMessagesToken: RLMNotificationToken?
    fileprivate let userDefaults = UserDefaultsManager()
    fileprivate let reachability = Reach()
    /// KHANDAQ (GRP-09): the members hidden when the store last told of a change, and what a change of them touches.
    fileprivate var hiddenKeys: [String] = []
    fileprivate var hiddenObserver: NSObjectProtocol?
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects?
    fileprivate weak var submanagerGroups: OCTSubmanagerGroups?
    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the files that would have come by themselves and wait for want
    /// of room, said once this session.
    fileprivate var toldNoRoom = Set<String>()

    /// KHANDAQ (task 14, part 2): the notices for old members of this session (LargeFileNotices).
    let largeFileNotices = LargeFileNotices()

    init(submanagerObjects: OCTSubmanagerObjects, submanagerFiles: OCTSubmanagerFiles,
         submanagerGroups: OCTSubmanagerGroups? = nil, submanagerChats: OCTSubmanagerChats? = nil) {
        self.submanagerFiles = submanagerFiles
        self.submanagerObjects = submanagerObjects
        self.submanagerGroups = submanagerGroups

        super.init()

        // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md section 3): objcTox asks which members are hidden here
        // (their files wait for a tap, their offers and reactions tell of nothing, the 190/03 sets leave their groups
        // out); a hide or a show marks their private messages read and sends those sets again.
        submanagerChats?.groupHiddenMemberKeys = {
            return AirLocalStore.shared.hiddenMemberKeys
        }
        hiddenKeys = AirLocalStore.shared.hiddenMemberKeys
        hiddenObserver = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared,
                                                                queue: .main) { [weak self] _ in
            self?.hiddenMembersMayHaveChanged()
        }

        // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice for old members of a member's file of v2 is
        // hidden where its BEGIN came, also after a restart, and held for it 10 s when it comes first; its alert waits
        // with it.
        let notices = largeFileNotices
        notices.storedHas = { AirLocalStore.shared.hasNoticeBegin($0) }
        notices.store = { AirLocalStore.shared.markNoticeBegin($0) }
        submanagerGroups?.largeFileNoticeNamed = { chat, sender, hash in
            notices.beginCame(LargeFileNotices.key(group: chat.groupChatIdHex ?? "", sender: sender, noticeHash: hash),
                              atMs: LargeFileNotices.nowMs())
        }
        // KHANDAQ (task 14, part 2): a file of ours over 200 MiB goes as v2 behind its switch, with its notice for old
        // members, which goes once a file, also across a restart; our own copy that history sync brings is hidden too.
        submanagerGroups?.largeFileV2Send = LargeFileRules.groupV2Send
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a file of ours in the fields of its BEGIN,
        // behind its switch.
        submanagerGroups?.groupCaptionFieldsSend = LargeFileRules.groupCaptionFieldsSend
        submanagerGroups?.largeFileNoticeText = { name, size in
            LargeFileNotices.noticeText(fileName: name, bytes: Int64(size))
        }
        submanagerGroups?.largeFileNoticeWent = { AirLocalStore.shared.hasNoticeSent($0) }
        submanagerGroups?.largeFileNoticeSent = { chat, msgIdHex, selfKey, hash in
            AirLocalStore.shared.markNoticeSent(msgIdHex)
            notices.beginCame(LargeFileNotices.key(group: chat.groupChatIdHex ?? "", sender: selfKey, noticeHash: hash),
                              atMs: LargeFileNotices.nowMs())
        }
        submanagerGroups?.largeFileNoticeFate = { chat, sender, text, textAtMs, synced, released in
            let key = LargeFileNotices.key(group: chat.groupChatIdHex ?? "", sender: sender,
                                           noticeHash: OCTLargeFileRules.noticeHash(text: text))
            let fate: LargeFileNotices.Fate
            if synced {
                fate = notices.syncedTextCame(key, text: text)
            }
            else if released {
                fate = notices.release(key, textAtMs: textAtMs)
            }
            else {
                fate = notices.textCame(key, text: text, atMs: textAtMs)
            }
            switch fate {
            case .show:
                return OCTLargeFileNoticeFate.show.rawValue
            case .hide:
                return OCTLargeFileNoticeFate.hide.rawValue
            case .hold:
                return OCTLargeFileNoticeFate.hold.rawValue
            }
        }
        // KHANDAQ (PWR-01 step 4, inbox #87): a member's text holds toxcore's pace only when it is for us; what it
        // notifies is decided apart, as always.
        submanagerGroups?.groupMessageHoldsPace = GroupMessagePace.textHolds
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 8): the JPEG of a group's photo goes cleaned as any picture does
        // (docs/MEDIA-METADATA.md section 4): UIKit writes an Exif of its own.
        submanagerGroups?.groupPhotoClean = { try? MediaMetadata.strip($0) }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours that waited for its group whole goes in the
        // parts the app cuts it in as it goes, its head whole in the first (AirTextLimit.groupParts(ofWaiting:)).
        submanagerGroups?.partsOfGroupText = { AirTextLimit.groupParts(ofWaiting: $0) }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, docs/LONG-TEXTS.md 7.1): a text of a topic waits
        // whole with its block once, then its parts without theirs (ForumTopicWriting.words(ofParts:)).
        submanagerGroups?.textOfGroupParts = { ForumTopicWriting.words(ofParts: $0) }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a file of ours is dated as a text of ours of one message,
        // and the rows of its caption, which objcTox dates after it, keep the floors of the texts of ours: no text of
        // ours stands among them, nor a file of ours among the messages of a text.
        if let groups = submanagerGroups {
            GroupWholeSend.shareFloors(with: groups)
        }

        // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): a file of a member of a group follows the rule
        // of a phone too: the choice, Wi-Fi, 200 MiB, a voice note on any network. One it does not take waits in its row
        // for a tap. A file of another member of Khandaq Community waits for a tap under every choice, a voice note too
        // (decision X-5, 10.12.2026, as on Android; AirAutoDownload.groupFileComes).
        submanagerGroups?.groupFileComesByItself = { [weak self] chat, fileName, fileSize in
            guard let self = self, self.groupFileComesByRule(chat: chat, fileName: fileName, fileSize: fileSize) else {
                return false
            }
            return self.hasRoomToComeByItself(key: "\(chat.uniqueIdentifier ?? "")/\(fileName)/\(fileSize)",
                                              name: fileName, size: fileSize)
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the same rule, without the room and
        // saying nothing: a file of another member this phone holds goes to a member that asks it alone only while the
        // rule would take that file by itself now.
        submanagerGroups?.groupFileWouldComeByItself = { [weak self] chat, fileName, fileSize in
            return self?.groupFileComesByRule(chat: chat, fileName: fileName, fileSize: fileSize) ?? false
        }
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file given up for want of room for what it misses
        // says the room it needs over the screen, as a file that waits for room does.
        submanagerGroups?.groupFileNoRoom = { _, fileName, missingBytes in
            if let words = AirFileLimits.noRoomText(name: fileName, sizeBytes: missingBytes) {
                AirFileLimits.sayOverTheScreen(words)
            }
        }

        // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): a blocked person's ask for a file of ours again
        // is not answered.
        submanagerFiles.friendBlockedPolicy = { publicKey in
            AirLocalStore.shared.isBlocked(publicKey: publicKey)
        }

        // KHANDAQ (0.2.57): a file of theirs offered again after the connection went (no new message, so no
        // insertion below) goes by the same rule as a new one.
        submanagerFiles.reofferAutoAcceptPolicy = { [weak self] message in
            return self?.shouldAutoAccept(message) ?? false
        }

        let predicate = NSPredicate(format: "senderUniqueIdentifier != nil AND messageFile != nil")
        let results = submanagerObjects.messages(predicate: predicate)
        fileMessagesToken = results.addNotificationBlock { [unowned self] change in
            switch change {
                case .initial:
                    break
                case .update(let results, _, let insertions, _):
                    guard let results = results else {
                        break
                    }

                    for index in insertions {
                        let message = results[index]
                        self.proceedNewFileMessage(message)
                    }
                case .error(let error):
                    os_log("AutomationCoordinator:realm:error:%{public}@", String(describing: error))
            }
        }
    }

    // KHANDAQ (leak): invalidate the Realm observer on teardown. Without this the token (and its
    // [unowned self] block) leaked on every session logout, and a file message arriving mid-dealloc
    // could fire on a dead instance and crash.
    deinit {
        fileMessagesToken?.invalidate()
        if let observer = hiddenObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// KHANDAQ (GRP-09): a member hidden or shown again: their private messages in the group are read (3.3 rule 2,
    /// 3.4), and our 190/03 sets go again (3.3 rule 8).
    func hiddenMembersMayHaveChanged(now: Date = Date()) {
        let current = AirLocalStore.shared.hiddenMemberKeys
        let changed = Set(current).symmetricDifference(hiddenKeys)
        hiddenKeys = current
        guard !changed.isEmpty, let objects = submanagerObjects, let groups = submanagerGroups else {
            return
        }
        AirHiddenMembers.markPrivateRead(of: Array(changed), at: now, objects: objects, groups: groups)
        groups.groupMembersHiddenChanged()
    }
}

extension AutomationCoordinator: CoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        // nop
    }
}

private extension AutomationCoordinator {
    func proceedNewFileMessage(_ message: OCTMessageAbstract) {
        guard shouldAutoAccept(message) else {
            return
        }

        // workaround for deadlock in objcTox https://github.com/Antidote-for-Tox/objcTox/issues/51
        let delayTime = DispatchTime.now() + Double(Int64(0.0 * Double(NSEC_PER_SEC))) / Double(NSEC_PER_SEC)
        DispatchQueue.main.asyncAfter(deadline: delayTime) { [weak self] in
            self?.submanagerFiles.acceptFileTransfer(message, failureBlock: nil)
        }
    }

    /// Whether the person's rule takes this file of theirs by itself now: the rule of a phone
    /// (AirAutoDownload.personFileComes).
    func shouldAutoAccept(_ message: OCTMessageAbstract) -> Bool {
        guard let file = message.messageFile else {
            return false
        }
        let usingWiFi = self.usingWiFi()
        os_log("AutomationCoordinator:usingWiFi=%d", usingWiFi)

        guard AirAutoDownload.personFileComes(choice: userDefaults.autodownloadImages,
                                              onWiFi: usingWiFi,
                                              fileName: file.fileName,
                                              size: file.fileSize) else {
            return false
        }
        return hasRoomToComeByItself(key: message.uniqueIdentifier ?? "\(file.fileName ?? "")/\(file.fileSize)",
                                     name: file.fileName, size: file.fileSize)
    }

    /// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): the downloads rule for a file of a member of a
    /// group, before the room it needs: the choice, Wi-Fi, 200 MiB, a voice note on any network; none of another member
    /// of Khandaq Community.
    func groupFileComesByRule(chat: OCTChat, fileName: String, fileSize: OCTToxFileSize) -> Bool {
        return AirAutoDownload.groupFileComes(community: KhandaqCommunity.isCommunity(chat),
                                              choice: userDefaults.autodownloadImages,
                                              onWiFi: usingWiFi(),
                                              size: fileSize,
                                              voiceNote: VoiceMessageHelper.isAutoFetchableVoiceNote(
                                                  fileName: fileName, fileSize: fileSize))
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a file that would come by itself needs the room of any other;
    /// without it, it waits for a tap and says the room it needs, once a session for the file `key`.
    func hasRoomToComeByItself(key: String, name: String?, size: Int64) -> Bool {
        guard let words = AirFileLimits.noRoomText(name: name, sizeBytes: size) else {
            return true
        }
        if toldNoRoom.insert(key).inserted {
            AirFileLimits.sayOverTheScreen(words)
        }
        return false
    }

    func usingWiFi() -> Bool
    {
        switch reachability.connectionStatus() {
            case .offline:
                return false
            case .unknown:
                return false
            case .online(let type):
                switch type {
                    case .wwan:
                        return false
                    case .wiFi:
                        return true
                }
        }
    }
}

/// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2, "Automatic download"): the rule of a phone for a file of
/// theirs, vectors autoDownload (device "phone"): Never takes voice notes alone, Wi-Fi only takes up to the phone limit on
/// Wi-Fi and voice notes elsewhere, Always up to the phone limit anywhere; a voice note (by its name) of up to 4 MiB
/// comes under every choice and on any network. A file of exactly the limit comes. Khandaq Community's waits for a tap.
enum AirAutoDownload {
    /// The phone limit: the v1 cap of a group file, said "200 MB".
    static let phoneLimit: OCTToxFileSize = 200 * 1024 * 1024
    static let voiceNoteLimit: OCTToxFileSize = 4 * 1024 * 1024

    static func phoneTakes(choice: UserDefaultsManager.AutodownloadImages,
                           onWiFi: Bool,
                           size: OCTToxFileSize,
                           voiceNote: Bool,
                           community: Bool = false) -> Bool {
        guard size > 0, size <= 2048 * 1024 * 1024, !community else {
            return false
        }
        if voiceNote && size <= voiceNoteLimit {
            return true
        }
        switch choice {
            case .Never:
                return false
            case .UsingWiFi:
                return onWiFi && size <= phoneLimit
            case .Always:
                return size <= phoneLimit
        }
    }

    /// KHANDAQ (MED-17, parity audit 10.12): whether a person's file of theirs comes by itself: the rule of a phone, its
    /// voice note known by its name and size (VoiceMessageHelper). A voice note comes under "Wi-Fi only" off Wi-Fi too, as
    /// in a group and on Android: this path kept its own rule, which held a person's voice note there.
    static func personFileComes(choice: UserDefaultsManager.AutodownloadImages,
                                onWiFi: Bool,
                                fileName: String?,
                                size: OCTToxFileSize) -> Bool {
        return phoneTakes(choice: choice,
                          onWiFi: onWiFi,
                          size: size,
                          voiceNote: VoiceMessageHelper.isAutoFetchableVoiceNote(fileName: fileName, fileSize: size))
    }

    /// KHANDAQ (task 14, part 2): whether a file of a member of a group comes by itself: the rule of a phone. A file of
    /// another member of Khandaq Community never does, under every choice, a voice note too: it waits for a tap, which
    /// fetches it (decision X-5, 10.12.2026, SPEC-community item 6, as on Android). It came and was held until Show up to
    /// 200 MiB.
    static func groupFileComes(community: Bool,
                               choice: UserDefaultsManager.AutodownloadImages,
                               onWiFi: Bool,
                               size: OCTToxFileSize,
                               voiceNote: Bool) -> Bool {
        return phoneTakes(choice: choice, onWiFi: onWiFi, size: size, voiceNote: voiceNote, community: community)
    }
}
