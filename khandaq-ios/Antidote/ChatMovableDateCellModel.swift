// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class ChatMovableDateCellModel: BaseCellModel {
    var dateString: String = ""

    // KHANDAQ (#99): the day over the first entry of it ("Today", "Yesterday", the date); nil for no mark.
    var dateSeparator: String?

    /// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md decision 3): in the feed of a group with topics, the title of
    /// the place over the first entry of each run of its messages: a topic's title, or General's word; nil for none.
    var placeTitle: String?

    // KHANDAQ (Figma): the "Unread messages" mark over this entry, set on the first unread incoming message when the
    // chat is opened.
    var unreadSeparator: Bool = false

    /// KHANDAQ (owner, 01.12.2026, bubbles): where the entry's bubble stands in its run (AirTranscript.place).
    var runPlace = AirBubbleRunPlace.alone

    /// Whose the entry is, as the conversation decided it for its row (ChatPrivateController.rowSide); nil leaves it to
    /// the kind of entry.
    var decidedSide: AirBubbleSide?

    /// Whose the entry is: the side its bubble stands on and the fill it takes.
    final var side: AirBubbleSide {
        return decidedSide ?? kindSide
    }

    /// Whose an entry of this kind is; a kind of entry that knows says so.
    var kindSide: AirBubbleSide {
        return .other
    }

    // KHANDAQ (redesign stage 3, E8 and E9): every entry of the log, a text, a file or a call, shows its time, and
    // says who wrote it to VoiceOver.
    var timeText = ""
    /// The author in the first bubble of another member's run in a group; nil for the bubbles that follow it, for ours
    /// and with one person, where the side says whose a bubble is.
    var authorText: String?
    var authorColor: UIColor = KQColor.ink2
    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): an entry of a group, whose names Colored names in groups
    /// colours (ChatGroupController.configureGroupEntry).
    var inGroup = false
    /// Who wrote it, for VoiceOver, on every entry of the run.
    var spokenAuthor = ""
    /// KHANDAQ (0.2.58): a tap on the author opens that member, with the author's label to point at. A group
    /// sets it over the entries of the other members it names; nil leaves the author a plain label.
    var onAuthorTap: ((UIView) -> Void)?
    /// KHANDAQ (tester 21.11, 8255): the tile of the member who wrote an entry of a group, as Telegram has it. A
    /// group sets it on the entries of the other members; nil (your own entries, a conversation with one person,
    /// a call) leaves the entry as it was.
    var authorTile: AirAuthorTile?
}
