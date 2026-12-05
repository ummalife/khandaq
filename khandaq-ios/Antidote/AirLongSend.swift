// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a send to a group that holds a file of more than 500 MB asks
/// first, once for the send, with the time it takes at the pace of the sender, as Android's GroupLongSend and the
/// desktop's GroupChatForm::askLongSend: Send, Send in a personal chat, Cancel. While v2 sending is off a group takes
/// 200 MiB (LargeFileRules.groupSendCapBytes), so nothing asks yet.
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

    /// The question from below, its verbs over Cancel (AirConfirm); `personal` is offered only when the question allows.
    static func sheet(_ question: Question,
                      source: UIView?,
                      send: @escaping () -> Void,
                      personal: @escaping () -> Void) -> UIAlertController {
        let sheet = UIAlertController(title: question.title, message: question.message, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_compose_send"), style: .default) { _ in
            send()
        })
        if question.offersPersonal {
            sheet.addAction(UIAlertAction(title: String(localized: "air_long_send_personal"), style: .default) { _ in
                personal()
            })
        }
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        AirConfirm.place(sheet, at: source)
        return sheet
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
