// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (inbox #122): a forward to several chats at once (docs/DESIGN-forward-multi.md, sections 4 to 6): the chats
/// the picker lists and in what order, what a tap on one does, what goes to each chat chosen, and what the person is
/// told after Send. The cases the clients share are tools/forward-targets/forward_target_vectors.json
/// (ForwardTargetVectorsTests). No UIKit, no core.
enum ForwardTargets {
    /// How many chats one forward goes to at most (decision F2). The words that say it write the number
    /// ("air_forward_full"), so a change of it changes them too.
    static let maxChats = 20

    enum Kind: String {
        case saved
        case person
        case group
    }

    /// Why the picker never lists a chat.
    enum Gone: String {
        case none
        /// A group we left.
        case left
        /// A key we blocked.
        case blocked
        /// A request we have not accepted.
        case request
        /// An old conference.
        case conference
        /// A friend that only relays.
        case relay
    }

    /// A chat the picker of a forward may show.
    struct Chat: Equatable {
        let id: String
        let kind: Kind
        let title: String
        let pinned: Bool
        /// Where among the pins: 0 for the one pinned last; -1 for a chat the app pins (Khandaq Community).
        let pinIndex: Int
        /// When its latest message is, in milliseconds; 0 for a contact without a conversation.
        let latestMs: Int64
        /// Why it takes no forward now, in the words of its own hint ("Read only"): its row is dimmed and takes no mark.
        /// Empty when it takes one; a person offline does, their texts wait.
        let refusal: String
        let gone: Gone
        /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the place chosen for a group with topics, which
        /// Send writes into; nil for any other chat, and for a group before its place is chosen. The vectors know none.
        var place: ForumTopicPlace? = nil
        /// The title of that place, as the row of the group in the picker says it under its own.
        var placeTitle: String? = nil

        var dimmed: Bool {
            return !refusal.isEmpty
        }
    }

    // MARK: - The rows

    /// A title or a search as the search compares them: decomposed, its marks taken off, in small letters.
    static func fold(_ text: String) -> String {
        let kept = text.decomposedStringWithCanonicalMapping.unicodeScalars.filter { scalar in
            switch scalar.properties.generalCategory {
                case .nonspacingMark, .spacingMark, .enclosingMark:
                    return false
                default:
                    return true
            }
        }
        var view = String.UnicodeScalarView()
        view.append(contentsOf: kept)
        return String(view).lowercased()
    }

    /// Whether a search finds `title`: `query`, trimmed, in any part of it, case and marks folded.
    static func titleMatches(_ title: String, query: String?) -> Bool {
        let needle = fold((query ?? "").trimmingCharacters(in: .whitespacesAndNewlines))
        return needle.isEmpty || fold(title).contains(needle)
    }

    /// The order of section 4: Saved Messages, the chats pinned (the one pinned last first, then those the app pins),
    /// the conversations by their latest message, the newest first, then the contacts without one; ties by the folded
    /// title, the title, then the id, in UTF-16 code units.
    static func precedes(_ first: Chat, _ second: Chat) -> Bool {
        let a = place(first)
        let b = place(second)
        if a != b {
            return a.lexicographicallyPrecedes(b)
        }
        let foldedA = fold(first.title)
        let foldedB = fold(second.title)
        if foldedA != foldedB {
            return foldedA.utf16.lexicographicallyPrecedes(foldedB.utf16)
        }
        if first.title != second.title {
            return first.title.utf16.lexicographicallyPrecedes(second.title.utf16)
        }
        return first.id.utf16.lexicographicallyPrecedes(second.id.utf16)
    }

    private static func place(_ chat: Chat) -> [Int64] {
        if chat.kind == .saved {
            return [0, 0, 0]
        }
        if chat.pinned {
            return [1, chat.pinIndex >= 0 ? Int64(chat.pinIndex) : Int64(1 << 30), 0]
        }
        if chat.latestMs > 0 {
            return [2, 0, -chat.latestMs]
        }
        return [3, 0, 0]
    }

    private static func listed(_ chat: Chat, privateOf: String?) -> Bool {
        return chat.gone == .none && chat.id != privateOf
    }

    /// The rows of the picker (section 4), in the order of `precedes`: never a chat that is gone, nor `privateOf`, the
    /// group of a private message forwarded; those whose title holds `query`, folded and trimmed; every one for none.
    static func rows(_ chats: [Chat], privateOf: String?, query: String?) -> [Chat] {
        return chats.filter { listed($0, privateOf: privateOf) && titleMatches($0.title, query: query) }
            .sorted(by: precedes)
    }

    /// The chats of `chosen` still marked, in the order they were marked: those the picker lists (a search hides no
    /// mark), so a chat that went takes its mark with it.
    static func marked(_ chosen: [String], chats: [Chat], privateOf: String?) -> [String] {
        let ids = Set(chats.filter { listed($0, privateOf: privateOf) }.map { $0.id })
        return chosen.filter { ids.contains($0) }
    }

    // MARK: - A tap

    /// What a tap on a row of the picker did.
    enum Tap: String {
        case marked
        case unmarked
        /// `maxChats` are marked already: nothing changed, and the picker says so.
        case full
        /// The row takes no forward now: nothing changed.
        case dimmed
        /// KHANDAQ (GRP-16, section 8): a group with topics asks for its place first: nothing changed, and the picker
        /// offers its places. The picker's choice says it, never `tap`; the vectors know none.
        case place
    }

    /// A tap on the row of `chat`: its mark taken away, or given when it may have one (section 5).
    static func tap(_ chosen: inout [String], _ chat: Chat) -> Tap {
        if let index = chosen.firstIndex(of: chat.id) {
            chosen.remove(at: index)
            return .unmarked
        }
        if chat.dimmed {
            return .dimmed
        }
        if chosen.count >= maxChats {
            return .full
        }
        chosen.append(chat.id)
        return .marked
    }

    // MARK: - The plan

    /// What the plan knows of a message forwarded.
    struct Fact: Equatable {
        enum Kind: String {
            case text
            case file
            case album
            case location
        }

        let kind: Kind
        /// It was deleted since the picker opened (or its file is no longer on this device).
        let gone: Bool
    }

    /// One thing Send hands a chat.
    struct Send: Equatable {
        enum Kind: String {
            case comment
            case text
            case file
            case album
        }

        let kind: Kind
        /// The message it is, by its place among the messages forwarded; -1 for the comment.
        let message: Int
        /// A text written for Saved Messages, not for people (ForwardHeaders.goes).
        let toSaved: Bool
        /// The words of the comment, trimmed; "" for any other.
        let words: String
    }

    /// What Send hands one chat, in its order.
    struct ChatPlan: Equatable {
        let id: String
        let sends: [Send]
    }

    struct Plan: Equatable {
        /// The chats that get something, in the order they were marked.
        let chats: [ChatPlan]
        /// The messages deleted since the picker opened, which are left out.
        let deleted: Int
    }

    /// What Send sends (section 5): to each chat of `chosen`, in the order they were marked, `comment` first when it
    /// has words (trimmed), then every message still there, in the order given, each as a message of its own: a text (a
    /// location is one) under one header for Saved Messages or for people, a file, an album. A chat that would get
    /// nothing is left out.
    static func plan(_ chosen: [Chat], messages: [Fact], comment: String?) -> Plan {
        let words = (comment ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let deleted = messages.filter { $0.gone }.count
        var chats: [ChatPlan] = []
        for chat in chosen {
            var sends: [Send] = []
            if !words.isEmpty {
                sends.append(Send(kind: .comment, message: -1, toSaved: false, words: words))
            }
            for (index, message) in messages.enumerated() where !message.gone {
                switch message.kind {
                    case .file:
                        sends.append(Send(kind: .file, message: index, toSaved: false, words: ""))
                    case .album:
                        sends.append(Send(kind: .album, message: index, toSaved: false, words: ""))
                    case .text, .location:
                        sends.append(Send(kind: .text, message: index, toSaved: chat.kind == .saved, words: ""))
                }
            }
            if !sends.isEmpty {
                chats.append(ChatPlan(id: chat.id, sends: sends))
            }
        }
        return Plan(chats: chats, deleted: deleted)
    }

    // MARK: - The result

    /// What one chat came to.
    struct Outcome: Equatable {
        let id: String
        /// Its title, as the toast names it.
        let title: String
        /// Something went there, or waits in transit.
        let went: Bool
        /// Why something did not, in the words of that chat; "" when everything went.
        let refusal: String
    }

    /// A line of the toast after Send.
    struct ToastLine: Equatable {
        enum Kind: String {
            /// "Forwarded to chats: 3".
            case forwarded
            /// "Not sent to «Lessons»: Read only".
            case notSent
            /// "A deleted message was not forwarded".
            case deleted
            /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): "The file was not sent. Try again": a file of a
            /// share to several chats that was not read.
            case notRead
        }

        let kind: Kind
        let count: Int
        let title: String
        let refusal: String
    }

    /// What the person is told after Send (section 6).
    struct Result: Equatable {
        /// The chat that opens: the one chosen, when it was one and took something; nil to stay.
        let open: String?
        let lines: [ToastLine]
        /// The toast stays until it is closed: it names a chat, or says a file of a share was not sent.
        let held: Bool
        /// The sent sound plays, once: something went.
        let sound: Bool
    }

    /// One chat chosen that took something opens; else the person stays. The toast counts the chats something went to,
    /// when more than one was chosen; names each chat that did not take all of it, with why; and says when a message
    /// deleted meanwhile was left out. `notRead`: a file of the share was not read (SYS-01), said once, last.
    static func result(_ outcomes: [Outcome], deleted: Int, notRead: Bool = false) -> Result {
        let went = outcomes.filter { $0.went }.count
        let one = outcomes.count == 1
        var lines: [ToastLine] = []
        if !one && went > 0 {
            lines.append(ToastLine(kind: .forwarded, count: went, title: "", refusal: ""))
        }
        var named = false
        for outcome in outcomes where !outcome.went || !outcome.refusal.isEmpty {
            lines.append(ToastLine(kind: .notSent, count: 0, title: outcome.title, refusal: outcome.refusal))
            named = true
        }
        if deleted > 0 {
            lines.append(ToastLine(kind: .deleted, count: 0, title: "", refusal: ""))
        }
        if notRead {
            lines.append(ToastLine(kind: .notRead, count: 0, title: "", refusal: ""))
        }
        let open = (one && went > 0) ? outcomes[0].id : nil
        return Result(open: open, lines: lines, held: named || notRead, sound: went > 0)
    }
}
