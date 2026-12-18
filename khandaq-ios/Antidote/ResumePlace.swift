// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (inbox #123): where a chat opens again (docs/DESIGN-resume-position.md): the reading place a chat keeps when
/// it is left, where it opens next time, and the button down with the count of the messages of others below. The cases
/// the clients share are tools/resume-position/resume_vectors.json (ResumePlaceVectorsTests). The rule needs no UIKit.
enum ResumePlace {
    /// The badge of the button down says "99+" past it.
    static let countCap = 99

    enum Kind {
        case message
        case day
        case service
        case unread
    }

    /// A row of the log as it stands on the screen, in points, from the top of the log as the person sees it.
    struct Row {
        let kind: Kind
        /// A message's id; nil for a plate or a service line.
        let id: String?
        let top: Double
        let bottom: Double
    }

    /// "At the end", or the anchor, how far its top stands below the top of the visible part, and its time.
    struct Place: Equatable {
        static let end = Place(atEnd: true, anchor: nil, offset: 0, time: 0)

        let atEnd: Bool
        let anchor: String?
        let offset: Double
        /// The anchor's time, in seconds since 1970, for an anchor that went (section 5); 0 when not known.
        let time: Double

        init(atEnd: Bool, anchor: String?, offset: Double, time: Double) {
            let end = atEnd || (anchor ?? "").isEmpty
            self.atEnd = end
            self.anchor = end ? nil : anchor
            self.offset = end ? 0 : offset
            self.time = end ? 0 : time
        }

        static func at(_ anchor: String, offset: Double, time: Double) -> Place {
            return Place(atEnd: false, anchor: anchor, offset: offset, time: time)
        }

        func with(time anchorTime: Double) -> Place {
            return atEnd ? self : Place(atEnd: false, anchor: anchor, offset: offset, time: anchorTime)
        }
    }

    /// What the chat list knows of a chat when it is opened from its row.
    struct RowFacts {
        let unread: Int
        let mentionTarget: String?
        let reactionTarget: String?
    }

    /// A message the chat holds, by its id and its time, in the order of the log.
    struct Held {
        let id: String
        let time: Double
    }

    enum At {
        case unread
        case mention
        case reaction
        case place
        case end
    }

    struct OpenAt {
        let at: At
        /// The message it opens at (mention, reaction, place); nil otherwise.
        let message: String?
        let offset: Double
        /// The kept place goes (the history cleared).
        let forget: Bool
    }

    /// A message of the log for the button down: whose it is, whether it was seen already, where it stands.
    struct Shown {
        let id: String
        let ours: Bool
        let seen: Bool
        let top: Double
        let bottom: Double
    }

    struct Button {
        let shown: Bool
        let count: Int
        let text: String
    }

    /// At least half of the row, or of the log when the row is taller than the log, inside the visible part.
    static func isSeen(rowTop: Double, rowBottom: Double, viewTop: Double, viewBottom: Double) -> Bool {
        if rowBottom <= rowTop || viewBottom <= viewTop {
            return false
        }
        let inside = min(rowBottom, viewBottom) - max(rowTop, viewTop)
        return inside * 2 >= min(rowBottom - rowTop, viewBottom - viewTop)
    }

    /// The reading place of the log as it stands: the end while its newest message is seen (an empty log too), else
    /// the first message row from the top that is seen, with how far its top stands below the top of the visible
    /// part. The time is the caller's to add (Place.with(time:)).
    static func place(rows: [Row], viewTop: Double, viewBottom: Double) -> Place {
        let messages = rows.filter { $0.kind == .message && $0.id != nil }
        guard let newest = messages.last else {
            return .end
        }
        if isSeen(rowTop: newest.top, rowBottom: newest.bottom, viewTop: viewTop, viewBottom: viewBottom) {
            return .end
        }
        for row in messages where isSeen(rowTop: row.top, rowBottom: row.bottom, viewTop: viewTop,
                                         viewBottom: viewBottom) {
            return Place.at(row.id ?? "", offset: row.top - viewTop, time: 0)
        }
        // Nothing seen (the log between two rows): the first message below the top of the visible part.
        let target = messages.first { $0.top >= viewTop } ?? newest
        return Place.at(target.id ?? "", offset: target.top - viewTop, time: 0)
    }

    /// Where a chat opened from its row stands (sections 4 and 5).
    static func openAt(row: RowFacts, kept: Place?, messages: [Held], cleared: Bool) -> OpenAt {
        if cleared {
            return OpenAt(at: .end, message: nil, offset: 0, forget: true)
        }
        if row.unread > 0 {
            return OpenAt(at: .unread, message: nil, offset: 0, forget: false)
        }
        if let mention = row.mentionTarget, !mention.isEmpty {
            return OpenAt(at: .mention, message: mention, offset: 0, forget: false)
        }
        if let reaction = row.reactionTarget, !reaction.isEmpty {
            return OpenAt(at: .reaction, message: reaction, offset: 0, forget: false)
        }
        guard let kept = kept, !kept.atEnd, !messages.isEmpty else {
            return OpenAt(at: .end, message: nil, offset: 0, forget: false)
        }
        if let held = messages.first(where: { $0.id == kept.anchor }) {
            return OpenAt(at: .place, message: held.id, offset: kept.offset, forget: false)
        }
        // The anchor went: the newest message not later than it, the later one of two of the same time.
        var older: Held?
        for held in messages where held.time <= kept.time {
            if let current = older, held.time < current.time {
                continue
            }
            older = held
        }
        guard let before = older else {
            return OpenAt(at: .end, message: nil, offset: 0, forget: false)
        }
        return OpenAt(at: .place, message: before.id, offset: kept.offset, forget: false)
    }

    /// The badge's text of a count: "" for none, "99+" past the cap; the caller puts it in the app's digits.
    static func countText(_ count: Int) -> String {
        if count <= 0 {
            return ""
        }
        return count > countCap ? "\(countCap)+" : "\(count)"
    }

    /// The button down: shown while the newest message is not seen and the log shows the chat (hidden: Select, a
    /// search that filters it, the files alone); its count is the messages of others below the visible part not seen
    /// yet.
    static func button(messages: [Shown], viewTop: Double, viewBottom: Double, hidden: Bool) -> Button {
        let rows = messages.map { Row(kind: .message, id: $0.id, top: $0.top, bottom: $0.bottom) }
        let shown = !hidden && !place(rows: rows, viewTop: viewTop, viewBottom: viewBottom).atEnd
        if !shown {
            return Button(shown: false, count: 0, text: "")
        }
        let count = messages.filter {
            !$0.ours && !$0.seen && $0.top >= viewTop
                && !isSeen(rowTop: $0.top, rowBottom: $0.bottom, viewTop: viewTop, viewBottom: viewBottom)
        }.count
        return Button(shown: true, count: count, text: countText(count))
    }
}

/// KHANDAQ (inbox #123): the reading place each chat keeps on this device (docs/DESIGN-resume-position.md section 7),
/// next to its pins (ChatPinStore), by the chat's id, in the store of the profile open now (SpaceDefaults.current: a
/// second space keeps its own): the anchor's uniqueIdentifier, its time and its offset. The end keeps nothing. A chat
/// that goes (its history cleared, the chat deleted, the contact removed or blocked, the group left) takes its place
/// along, and its screen, closing after that, writes none until the chat is opened again (opened(chat:)).
enum ResumePlaceStore {
    /// The chats gone in this run, whose screen may still close after them. Main thread.
    private static var gone = Set<String>()

    static func key(forChat chatId: String) -> String {
        return "khandaq_resume_place_\(chatId)"
    }

    /// The place kept for the chat, the end for none or a damaged value.
    static func place(forChat chatId: String,
                      in defaults: ProfileKeyValues = SpaceDefaults.current) -> ResumePlace.Place {
        guard let kept = defaults.object(forKey: key(forChat: chatId)) as? [String: Any],
              let anchor = kept["anchor"] as? String, !anchor.isEmpty,
              let offset = (kept["offset"] as? NSNumber)?.doubleValue, offset.isFinite,
              let time = (kept["time"] as? NSNumber)?.doubleValue, time.isFinite else {
            return .end
        }
        return ResumePlace.Place.at(anchor, offset: offset, time: time)
    }

    /// The chat's place from now on; the end forgets it. A chat gone in this run writes nothing until it opens again.
    static func save(_ place: ResumePlace.Place, forChat chatId: String,
                     in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty, !gone.contains(chatId) else {
            return
        }
        guard !place.atEnd, let anchor = place.anchor else {
            defaults.removeObject(forKey: key(forChat: chatId))
            return
        }
        defaults.set(["anchor": anchor, "offset": place.offset, "time": place.time], forKey: key(forChat: chatId))
    }

    /// The chat is open again: a place it leaves is kept.
    static func opened(chat chatId: String) {
        gone.remove(chatId)
    }

    /// The chat went (section 5): its place goes, and a screen of it that closes after this writes none.
    static func chatGone(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty else {
            return
        }
        gone.insert(chatId)
        defaults.removeObject(forKey: key(forChat: chatId))
    }
}

/// KHANDAQ (inbox #123): what the two chat screens do round ResumePlace in their log, a flipped table whose row 0 is
/// the newest message, at its foot: the place read off the rows on the screen, and a row put back at its offset with
/// no motion. Every position is the one the person sees, in the window's points; the top of a row is the top of its
/// message, under the day or unread plate its cell may carry (that plate may not be there next time).
enum ResumePlaceTable {
    /// A row of the log: its message's id and time, and whether it is a service line, which is no anchor.
    struct Entry {
        let id: String
        let time: Double
        let service: Bool
    }

    /// The count of the new messages below over the top end corner of a down button, as the jump buttons of task
    /// 19 B carry theirs (ChatBadgeJumpButton); the button says the count, so the badge says nothing itself.
    /// `container` holds the badge when the button clips what stands past its round (the group's); by default the
    /// button itself, whose hiding then hides the badge with it.
    static func addCountBadge(to button: UIView, in container: UIView? = nil) -> AirCountBadge {
        let badge = AirCountBadge()
        // KHANDAQ (redesign v2, C03): the kit's counter, on the action colour, as a row's.
        badge.apply(.counter)
        badge.isUserInteractionEnabled = false
        badge.isAccessibilityElement = false
        badge.setCount(0, animated: false)
        (container ?? button).addSubview(badge)
        badge.snp.makeConstraints {
            $0.centerY.equalTo(button.snp.top).offset(KQSpace.x2)
            $0.centerX.equalTo(button.snp.trailing).offset(-KQSpace.x2)
        }
        return badge
    }

    /// The part of the window the log shows.
    static func visibleRect(of table: UITableView) -> CGRect {
        return table.convert(table.bounds, to: nil)
    }

    /// Where the message of a row laid out stands on the screen; nil for a row not laid out or of no height.
    static func messageRect(ofRow row: Int, in table: UITableView) -> CGRect? {
        let path = IndexPath(row: row, section: 0)
        guard row >= 0, row < table.numberOfRows(inSection: 0) else {
            return nil
        }
        var rect = table.convert(table.rectForRow(at: path), to: nil)
        guard rect.height > 0 else {
            return nil
        }
        if let cell = table.cellForRow(at: path) as? ChatMovableDateCell {
            let marks = min(rect.height, cell.marksHeight(logWidth: table.bounds.width))
            rect.origin.y += marks
            rect.size.height -= marks
        }
        return rect.height > 0 ? rect : nil
    }

    /// The reading place of the log as it stands (section 2): the end while its newest message is seen, else the first
    /// message from the top at least half seen, with its offset; folded rows (of no height) are none.
    static func place(of table: UITableView, entry: (Int) -> Entry?) -> ResumePlace.Place {
        let view = visibleRect(of: table)
        let paths = (table.indexPathsForVisibleRows ?? []).filter { $0.section == 0 }
        guard table.numberOfRows(inSection: 0) > 0, !paths.isEmpty else {
            return .end
        }
        var rows: [(row: ResumePlace.Row, time: Double)] = []
        for path in paths {
            guard let rect = messageRect(ofRow: path.row, in: table), let one = entry(path.row) else {
                continue
            }
            rows.append((ResumePlace.Row(kind: one.service ? .service : .message, id: one.id,
                                         top: Double(rect.minY), bottom: Double(rect.maxY)), one.time))
        }
        rows.sort { $0.row.top < $1.row.top }
        // The newest message is the first row of some height (the rows folded into it have none); not laid out, it
        // stands below what the log shows, and the log is not at its end.
        var newest = 0
        while newest < table.numberOfRows(inSection: 0) - 1
            && table.rectForRow(at: IndexPath(row: newest, section: 0)).height == 0 {
            newest += 1
        }
        var all = rows.map { $0.row }
        if !paths.contains(where: { $0.row == newest }) {
            let below = Double(view.maxY) + Double(view.height) + 1
            all.append(ResumePlace.Row(kind: .message, id: "", top: below, bottom: below + 1))
        }
        let place = ResumePlace.place(rows: all, viewTop: Double(view.minY), viewBottom: Double(view.maxY))
        guard !place.atEnd, let anchor = place.anchor,
              let time = rows.first(where: { $0.row.id == anchor })?.time else {
            return .end
        }
        return place.with(time: time)
    }

    /// Puts the message of a row at `offset` points below the top of what the log shows, with no motion: the row is
    /// brought in, then the log moves by what is left, as far as it can. The heights of rows not laid out yet are
    /// estimates, and the log may load more history as it moves: each pass measures the row again, until it stands
    /// where it should or the log can move no further.
    static func put(row: Int, offset: Double, in table: UITableView) {
        guard row >= 0, row < table.numberOfRows(inSection: 0) else {
            return
        }
        let path = IndexPath(row: row, section: 0)
        table.scrollToRow(at: path, at: .middle, animated: false)
        table.layoutIfNeeded()
        for _ in 0..<8 {
            guard row < table.numberOfRows(inSection: 0) else {
                return
            }
            let shown = (table.indexPathsForVisibleRows ?? []).contains(path)
            guard shown, let rect = messageRect(ofRow: row, in: table) else {
                table.scrollToRow(at: path, at: .middle, animated: false)
                table.layoutIfNeeded()
                continue
            }
            let wanted = visibleRect(of: table).minY + CGFloat(offset)
            let delta = wanted - rect.minY
            if abs(delta) < 0.5 {
                return
            }
            // The log is flipped: a larger offset moves its rows down on the screen.
            let inset = table.adjustedContentInset
            let lowest = -inset.top
            let highest = max(lowest, table.contentSize.height - table.bounds.height + inset.bottom)
            let next = min(highest, max(lowest, table.contentOffset.y + delta))
            if abs(next - table.contentOffset.y) < 0.5 {
                return
            }
            table.contentOffset = CGPoint(x: table.contentOffset.x, y: next)
            table.layoutIfNeeded()
        }
    }
}
