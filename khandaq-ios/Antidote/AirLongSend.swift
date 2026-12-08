// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a send to a group that takes more than 15 minutes at the
/// pace of the sender asks first, once for the send, with that time (task 24, D2: by the time, no longer by a file of
/// more than 500 MB), as Android's GroupLongSend and the desktop's GroupChatForm::askLongSend: Send, Send in a personal
/// chat, Cancel.
enum AirLongSend {
    /// What the question says.
    struct Question: Equatable {
        let title: String
        let message: String
        /// Send in a personal chat is there only when every file fits one.
        let offersPersonal: Bool
    }

    /// The question of `plan`, the files of a send; `single`, the name and size of its file when it holds one. `members`
    /// the members a file goes to now (at least one), `relayed` whether one of them is over a relay.
    static func question(plan: LargeFileRules.LongSendPlan,
                         single: (name: String, bytes: Int64)?,
                         members: Int,
                         relayed: Bool) -> Question {
        var lines: [String] = []
        if let single = single {
            lines.append(NameDisplay.isolate(NameDisplay.fileName(single.name)) + " (" + AirByteSize.text(single.bytes) + ")")
        }
        let seconds = LargeFileRules.longSendSeconds(size: plan.bytes, members: members, relayed: relayed)
        if LargeFileRules.etaWords(seconds).kind == .moreThanDay {
            lines.append(String(localized: "air_long_send_more_than_day"))
        }
        else {
            lines.append(String(localized: "air_long_send_about_format", AirFileEntryText.etaText(seconds)))
        }
        if !plan.fitsPersonal {
            lines.append(String(localized: "air_long_send_personal_cap_format", AirByteSize.text(AirFileLimits.shownBytes(LargeFileRules.capBytes))))
        }
        return Question(title: String(localized: "air_long_send_title"),
                        message: lines.joined(separator: "\n"),
                        offersPersonal: plan.fitsPersonal)
    }

    /// KHANDAQ (task 24, D2): weighs `plan` against the members `chat` has now and whether one is over a relay, read
    /// off the main thread (groupFilePace). `decided` runs on the main queue with the question when the send takes more
    /// than 15 minutes and with nil when it goes without one; at once, with nil, for a send of nothing.
    static func weigh(_ plan: LargeFileRules.LongSendPlan,
                      single: (name: String, bytes: Int64)?,
                      chat: OCTChat,
                      groups: OCTSubmanagerGroups,
                      decided: @escaping (Question?) -> Void) {
        guard plan.files > 0, !chat.isInvalidated else {
            decided(nil)
            return
        }
        groups.groupFilePace(for: chat) { members, relayed in
            let members = max(1, Int(members))
            guard plan.asks(members: members, relayed: relayed) else {
                decided(nil)
                return
            }
            decided(question(plan: plan, single: single, members: members, relayed: relayed))
        }
    }

    /// The question from below, its verbs over Cancel (AirConfirm); `personal` is offered only when the question
    /// allows, `cancel` runs on Cancel.
    static func sheet(_ question: Question,
                      source: UIView?,
                      send: @escaping () -> Void,
                      personal: @escaping () -> Void,
                      cancel: (() -> Void)? = nil) -> UIAlertController {
        let sheet = UIAlertController(title: question.title, message: question.message, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_compose_send"), style: .default) { _ in
            send()
        })
        if question.offersPersonal {
            sheet.addAction(UIAlertAction(title: String(localized: "air_long_send_personal"), style: .default) { _ in
                personal()
            })
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel) { _ in
            cancel?()
        })
        AirConfirm.place(sheet, at: source)
        return sheet
    }

    // MARK: - KHANDAQ (task 24, D2): the photos and videos of a send preview, and the files of a share

    /// The name the question says for the one item of a send: a video's own, a photo's when it has one.
    static func name(of item: MediaSendPreviewItem) -> String? {
        switch item {
        case .image(_, let fileName):
            return fileName
        case .video(let url, let fileName):
            return fileName ?? url.lastPathComponent
        }
    }

    /// The bytes each photo and video of a send preview goes with to a group: a photo as the group encodes it
    /// (`photoBytes`, or what the preview counted for it already in `countedPhotos`), a video as it is expected to be
    /// once prepared (VideoSendPreprocessor.expectedBytes, 0 for one that is refused). Weighed off the main queue;
    /// `weighed` runs on the main one.
    static func bytes(of items: [MediaSendPreviewItem],
                      countedPhotos: [Int64?],
                      photoBytes: @escaping (UIImage) -> Int64?,
                      weighed: @escaping ([Int64]) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            var sizes: [Int64] = []
            for (index, item) in items.enumerated() {
                switch item {
                case .image(let image, _):
                    if index < countedPhotos.count, let counted = countedPhotos[index] {
                        sizes.append(counted)
                    }
                    else {
                        sizes.append(autoreleasepool { photoBytes(image) } ?? 0)
                    }
                case .video(let url, _):
                    sizes.append(VideoSendPreprocessor.expectedBytes(ofVideoAt: url))
                }
            }
            DispatchQueue.main.async {
                weighed(sizes)
            }
        }
    }

    /// The files of a share to one group (ActiveSessionCoordinator.sendSharePayload), weighed as a file from File is.
    /// They are moved out of the share's inbox, which is cleared before an answer comes, each into a folder of its own
    /// under its name. `send` gets them when they go to the group: at once when the send asks nothing, or on Send; Send
    /// in a personal chat sends them as a person's files; Cancel, or a question that cannot be shown, removes them and
    /// sends nothing. `root`: what the question is shown over, once nothing is going away there.
    static func sendShared(_ paths: [String],
                           to chat: OCTChat,
                           groups: OCTSubmanagerGroups,
                           root: @escaping () -> UIViewController?,
                           send: @escaping ([String]) -> Void,
                           asked: ((Question) -> Void)? = nil) {
        let held = hold(paths)
        let plan = LargeFileRules.longSendPlan(sizes: held.map { AirFileLimits.byteCount(atPath: $0) ?? 0 },
                                               groupCapBytes: LargeFileRules.groupSendCapBytes())
        let single: (name: String, bytes: Int64)? = held.count == 1
            ? (name: (held[0] as NSString).lastPathComponent, bytes: plan.largestBytes) : nil
        weigh(plan, single: single, chat: chat, groups: groups) { question in
            guard let question = question else {
                send(held)
                return
            }
            whenFree(over: root(), tries: 20) { host in
                guard let host = host else {
                    release(held)
                    return
                }
                let sheet = AirLongSend.sheet(question, source: host.view, send: {
                    send(held)
                }, personal: { [weak host] in
                    guard let host = host, MessageForwarder.presentPersonalSend(paths: held, from: host) else {
                        release(held)
                        return
                    }
                }, cancel: {
                    release(held)
                })
                asked?(question)
                host.present(sheet, animated: true, completion: nil)
            }
        }
    }

    /// The folder the files of a share wait in for the answer.
    static var heldRoot: URL {
        return FileManager.default.temporaryDirectory.appendingPathComponent("khandaq-long-send", isDirectory: true)
    }

    /// Each file moved into a folder of its own under `heldRoot`, under its name; one that cannot be moved stays where
    /// it is.
    static func hold(_ paths: [String]) -> [String] {
        return paths.map { path in
            let source = URL(fileURLWithPath: path)
            let folder = heldRoot.appendingPathComponent(UUID().uuidString, isDirectory: true)
            let target = folder.appendingPathComponent(source.lastPathComponent)
            do {
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try FileManager.default.moveItem(at: source, to: target)
                return target.path
            }
            catch {
                try? FileManager.default.removeItem(at: folder)
                return path
            }
        }
    }

    /// The files `hold` moved, and their folders, go; a path outside `heldRoot` is left alone.
    static func release(_ held: [String]) {
        let root = heldRoot.standardizedFileURL.path + "/"
        for path in held where URL(fileURLWithPath: path).standardizedFileURL.path.hasPrefix(root) {
            try? FileManager.default.removeItem(at: URL(fileURLWithPath: path).deletingLastPathComponent())
        }
    }

    /// `then` gets the controller on top over `root` once nothing over it is going away (nil when there is no root, or
    /// it is still busy after `tries` waits).
    static func whenFree(over root: UIViewController?, tries: Int, then: @escaping (UIViewController?) -> Void) {
        guard var top = root else {
            then(nil)
            return
        }
        while let shown = top.presentedViewController, !shown.isBeingDismissed {
            top = shown
        }
        guard let leaving = top.presentedViewController else {
            then(top)
            return
        }
        if let transition = leaving.transitionCoordinator {
            transition.animate(alongsideTransition: nil) { _ in
                DispatchQueue.main.async {
                    whenFree(over: root, tries: tries, then: then)
                }
            }
            return
        }
        guard tries > 0 else {
            then(nil)
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            whenFree(over: root, tries: tries - 1, then: then)
        }
    }

    /// Why the files of Send in a personal chat do not go to `friend`: one this device blocked, or no friend of ours now,
    /// says "%1 is blocked on this device: the files were not sent."; nil when they go.
    static func personalRefusal(friend: OCTFriend?, name: String, isBlocked: (String) -> Bool) -> String? {
        guard let friend = friend, !friend.isInvalidated, !isBlocked(friend.publicKey) else {
            return String(localized: "air_long_send_blocked_format", NameDisplay.isolate(name))
        }
        return nil
    }
}
