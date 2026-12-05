// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import MobileCoreServices
import os

private struct Constants {
    static let MaxFileSizeWiFi: OCTToxFileSize = 200 * 1024 * 1024
    static let MaxFileSizeWWAN: OCTToxFileSize = 200 * 1024 * 1024
}

class AutomationCoordinator: NSObject {
    fileprivate weak var submanagerFiles: OCTSubmanagerFiles!

    fileprivate var fileMessagesToken: RLMNotificationToken?
    fileprivate let userDefaults = UserDefaultsManager()
    fileprivate let reachability = Reach()

    /// KHANDAQ (task 14, part 2): the notices for old members of this session (LargeFileNotices).
    let largeFileNotices = LargeFileNotices()

    init(submanagerObjects: OCTSubmanagerObjects, submanagerFiles: OCTSubmanagerFiles,
         submanagerGroups: OCTSubmanagerGroups? = nil) {
        self.submanagerFiles = submanagerFiles

        super.init()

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

        // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): a file of a member of a group follows the rule
        // of a phone too: the choice, Wi-Fi, 200 MiB, a voice note on any network. One it does not take waits in its row
        // for a tap. A file of Khandaq Community comes and is held there until Show (KhandaqCommunity) up to 200 MiB, and
        // one over it waits for a tap (AirAutoDownload.groupFileComes).
        submanagerGroups?.groupFileComesByItself = { [weak self] chat, fileName, fileSize in
            guard let self = self else {
                return false
            }
            return AirAutoDownload.groupFileComes(community: KhandaqCommunity.isCommunity(chat),
                                                  choice: self.userDefaults.autodownloadImages,
                                                  onWiFi: self.usingWiFi(),
                                                  size: fileSize,
                                                  voiceNote: VoiceMessageHelper.isAutoFetchableVoiceNote(
                                                      fileName: fileName, fileSize: fileSize))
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

    /// Whether the person's rule takes this file of theirs by itself now: the setting, the voice note
    /// exemption and the size caps.
    func shouldAutoAccept(_ message: OCTMessageAbstract) -> Bool {
        let usingWiFi = self.usingWiFi()
        os_log("AutomationCoordinator:usingWiFi=%d", usingWiFi)

        // KHANDAQ (#156): voice notes are part of core messaging (Telegram-style) — fetched from
        // accepted friends even when the attachment-autodownload setting says Never (the default until
        // 0.2.57, still the person's choice to make), which would otherwise leave incoming voice bubbles
        // permanently unloadable.
        //
        // KHANDAQ (internal audit 2026-08-22): the test is now the strict one, and the exemption is
        // narrower than it was.
        //
        // It used to accept any name CONTAINING ".file.m4a" up to 20 MB, so `photo.file.m4a.jpg`
        // qualified: a contact could push arbitrary content of any type onto the device, over
        // cellular, while the user's setting said Never. The name comes from the sender and decides
        // nothing on its own any more — the suffix must be exactly the one the sending side writes,
        // and the size must be one a voice note actually has.
        //
        // The exemption also no longer overrides "Wi-Fi only". Never is about consent and is worth
        // overriding for core messaging; Wi-Fi only is about the user's data plan, and silently
        // spending someone's cellular allowance is not a thing to do on their behalf.
        let isVoiceNote = VoiceMessageHelper.isAutoFetchableVoiceNote(
            fileName: message.messageFile!.fileName,
            fileSize: message.messageFile!.fileSize)

        switch userDefaults.autodownloadImages {
            case .Never:
                if !isVoiceNote {
                    return false
                }
            case .UsingWiFi:
                if !usingWiFi {
                    return false
                }
            case .Always:
                break
        }

        // HINT: now we apply autodownload to all files, not only images
        // if !UTTypeConformsTo(message.messageFile!.fileUTI as CFString? ?? "" as CFString, kUTTypeImage) {
        //    // download images only
        //    return
        // }

        // skip too large files
        if usingWiFi {
            if message.messageFile!.fileSize > Constants.MaxFileSizeWiFi {
                return false
            }
        }
        else {
            if message.messageFile!.fileSize > Constants.MaxFileSizeWWAN {
                return false
            }
        }

        return true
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

    /// KHANDAQ (task 14, part 2): whether a file of a member of a group comes by itself. Khandaq Community's comes, to be
    /// held until Show, up to 200 MiB under every choice, and one over it waits for a tap (KhandaqCommunity
    /// .heldWhenItComes); any other group's follows the rule of a phone.
    static func groupFileComes(community: Bool,
                               choice: UserDefaultsManager.AutodownloadImages,
                               onWiFi: Bool,
                               size: OCTToxFileSize,
                               voiceNote: Bool) -> Bool {
        if community {
            return KhandaqCommunity.heldWhenItComes(Int64(size))
        }
        return phoneTakes(choice: choice, onWiFi: onWiFi, size: size, voiceNote: voiceNote)
    }
}
