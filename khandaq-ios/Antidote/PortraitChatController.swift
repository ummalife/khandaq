// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// Chat screens use an inverted UITableView (Y-flip) for bottom-anchored scrolling.
/// Landscape rotation corrupts that rendering (blurred / washed-out cells), so chat stays portrait until
/// the message list is refactored without a table-level flip transform.
class PortraitChatController: KeyboardNotificationController {
    /// KHANDAQ (TF 143032): the log is to be reloaded on the next turn of the loop (rowGoneFromTheSource(of:)).
    private var reloadForGoneRowPending = false

    override var shouldAutorotate: Bool {
        // KHANDAQ (task 23): upright on a phone; an iPad turns.
        return InterfaceIdiom.turnsOnTablet
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        return InterfaceIdiom.uprightOnPhone
    }

    /// KHANDAQ (TF 143032): the cell of a row the log's table still holds and its messages no longer have. The messages
    /// are live Realm results: a write of the profile on the main thread (a message deleted here, the history cleared, a
    /// retraction from the other side) is in them at once, and the table hears of it from their notification, a turn of
    /// the loop or more later. A pass of its layout in between asks for the rows it holds, past the new end. The row is
    /// empty, and the table is told again on the next turn of the loop; the notification tells it too, and a second
    /// reload of the same rows does no harm.
    func rowGoneFromTheSource(of tableView: UITableView) -> UITableViewCell {
        if !reloadForGoneRowPending {
            reloadForGoneRowPending = true
            DispatchQueue.main.async { [weak self, weak tableView] in
                guard let self = self else {
                    return
                }
                self.reloadForGoneRowPending = false
                guard self.isViewLoaded else {
                    return
                }
                tableView?.reloadData()
            }
        }
        return PortraitChatController.emptyRow()
    }

    /// A row of the log that draws nothing and takes no tap.
    static func emptyRow() -> UITableViewCell {
        let blank = UITableViewCell()
        blank.backgroundColor = .clear
        blank.contentView.backgroundColor = .clear
        blank.selectionStyle = .none
        blank.isUserInteractionEnabled = false
        return blank
    }

    // MARK: - KHANDAQ (TF 143033): the rows of the log by the messages they were drawn with

    /// The id of the message each cell of the log was drawn with (noteDrawn(_:as:)), for as long as the cell lives.
    private let drawnMessageIds = NSMapTable<UITableViewCell, NSString>.weakToStrongObjects()

    /// KHANDAQ (MSG-45, task 52): how many times a message was looked for in the messages of the log by its id
    /// (loggedEntry(withId:)), each a search of it in them; the tests count them.
    private(set) var logLookups = 0

    /// The messages picked in the log while it is in editing, by id, in the order they were picked. Delete, Copy and
    /// Forward act on those still here (pickedEntries()), at whatever rows they stand by then.
    private(set) var pickedMessageIds: [String] = [] {
        didSet {
            if pickedMessageIds != oldValue {
                pickedMessagesChanged()
            }
        }
    }

    /// KHANDAQ (redesign v2, C03 Select): the messages picked changed; a screen whose bar counts them says so
    /// (ChatPrivateController).
    func pickedMessagesChanged() {
    }

    /// The messages of the log, in which the messages of its rows are found again by id; each screen gives its own.
    var logMessages: Results<OCTMessageAbstract>? {
        return nil
    }

    /// KHANDAQ (14.12.2026, inbox #168, docs/DESIGN-forward-multi.md 9): how Forward of the Select bar opens the picker
    /// over this screen: false when it did not open (files not here yet say so). `sent` runs once Send went; Cancel and
    /// a swipe down leave the choice as it was. A test puts a stand-in here, the picker needing the app's session.
    var presentsForwardPicker: (_ picked: [MessageForwarder.Picked], _ over: UIViewController,
                                _ sent: @escaping () -> Void) -> Bool = { picked, controller, sent in
        return MessageForwarder.present(picked, from: controller, sent: sent)
    }

    /// `cell` draws the message with `messageId`; nil for a row that draws none.
    func noteDrawn(_ cell: UITableViewCell, as messageId: String?) {
        if let messageId = messageId {
            drawnMessageIds.setObject(messageId as NSString, forKey: cell)
        }
        else {
            drawnMessageIds.removeObject(forKey: cell)
        }
    }

    /// The id of the message `cell` was last drawn with.
    func drawnMessageId(of cell: UITableViewCell) -> String? {
        return drawnMessageIds.object(forKey: cell) as String?
    }

    /// KHANDAQ (APP-13 i17): the cell on the screen that draws the message with `messageId` now, nil when none does;
    /// found among the cells drawn, the table not asked, which would lay out its rows before it heard of a change.
    func cellOnScreen(drawing messageId: String) -> UITableViewCell? {
        let cells = drawnMessageIds.keyEnumerator().allObjects.compactMap { $0 as? UITableViewCell }
        return cells.first { drawnMessageId(of: $0) == messageId && SpokenGate.shows($0) }
    }

    /// The entry `cell` was drawn with, found again by the id of its message, wherever it stands now; nil once the
    /// message is gone. An action on a row reads its message here, not at the row the table gives the cell: the
    /// messages are live Realm results, and a write of the profile on the main thread (a message deleted here, a
    /// retraction from the other side) moves the rows under the table before it hears of it, a turn of the loop or
    /// more later. Read by its row, Delete, Edit or Forward then took the message next to the one touched, or, in a
    /// group, Realm threw for a row past the new end.
    func drawnEntry(of cell: UITableViewCell) -> (message: OCTMessageAbstract, storageIndex: Int)? {
        return drawnMessageId(of: cell).flatMap { loggedEntry(withId: $0) }
    }

    /// The messages picked that are still here, in the order they were picked; those gone meanwhile are passed over.
    func pickedEntries() -> [(message: OCTMessageAbstract, storageIndex: Int)] {
        return pickedMessageIds.compactMap { loggedEntry(withId: $0) }
    }

    /// The cell that shows the message with `messageId` now: `cell` while it still draws it, else the row in sight
    /// that does. A menu stays open over the log, whose reload may give its cell another message meanwhile.
    func shownCell<Cell: UITableViewCell>(drawing messageId: String?, preferring cell: Cell, in table: UITableView?) -> Cell? {
        guard let messageId = messageId else {
            return nil
        }
        if drawnMessageId(of: cell) == messageId {
            return cell
        }
        return table?.visibleCells.first { drawnMessageId(of: $0) == messageId } as? Cell
    }

    /// The message `cell` draws picked and its row marked: Select in the menu of the message.
    func pickMessage(drawnBy cell: UITableViewCell, in table: UITableView) {
        guard let messageId = drawnMessageId(of: cell) else {
            return
        }
        pick(messageId)
        if let indexPath = table.indexPath(for: cell) {
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        }
    }

    /// The row at `indexPath` was marked by a tap in editing: the message it draws is picked. A row that draws none
    /// is not marked, nor one that takes no part in Select (canEditRowAt: a caption folded into its photo, a service
    /// line), whatever UIKit lets a tap on it do (20.12.2026).
    func pickRow(at indexPath: IndexPath, of table: UITableView) {
        guard table.isEditing else {
            return
        }
        guard table.dataSource?.tableView?(table, canEditRowAt: indexPath) != false,
              let cell = table.cellForRow(at: indexPath), let messageId = drawnMessageId(of: cell) else {
            table.deselectRow(at: indexPath, animated: false)
            return
        }
        pick(messageId)
    }

    /// The row at `indexPath` was unmarked by a tap in editing: the message it draws is no longer picked.
    func unpickRow(at indexPath: IndexPath, of table: UITableView) {
        guard table.isEditing, let cell = table.cellForRow(at: indexPath), let messageId = drawnMessageId(of: cell) else {
            return
        }
        pickedMessageIds.removeAll { $0 == messageId }
    }

    /// Nothing picked: the log goes into editing or out of it.
    func forgetPickedMessages() {
        pickedMessageIds.removeAll()
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the messages with these ids
    /// went at their end: the choice lets them go, and Select stays with the rest.
    func forgetPicked(_ messageIds: [String]) {
        guard !messageIds.isEmpty else {
            return
        }
        let gone = Set(messageIds)
        pickedMessageIds.removeAll { gone.contains($0) }
    }

    /// The row of `cell`, about to show, marked while the message it draws is picked, and only then. UIKit keeps the
    /// marks by row, so they stayed at their rows when the rows moved, and a reload of the log took them all off.
    func markIfPicked(_ cell: UITableViewCell, at indexPath: IndexPath, in table: UITableView) {
        guard table.isEditing else {
            return
        }
        let picked = drawnMessageId(of: cell).map { pickedMessageIds.contains($0) } ?? false
        let marked = table.indexPathsForSelectedRows?.contains(indexPath) ?? false
        if picked, !marked {
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        }
        else if !picked, marked {
            table.deselectRow(at: indexPath, animated: false)
        }
    }

    private func pick(_ messageId: String) {
        if !pickedMessageIds.contains(messageId) {
            pickedMessageIds.append(messageId)
        }
    }

    /// The message with `messageId` among the messages of the log and where it stands in them; nil once it is gone.
    /// KHANDAQ (MSG-45, task 52): found by its key, no query of the log run for it (a query of the log of a group of
    /// 30 000 texts held the main thread some 30 ms); whether it is of the log, and its place, the search of it in them
    /// tells.
    private func loggedEntry(withId messageId: String) -> (message: OCTMessageAbstract, storageIndex: Int)? {
        logLookups += 1
        guard let messages = logMessages, let message = messages.object(forPrimaryKey: messageId) else {
            return nil
        }
        let storageIndex = messages.indexOfObject(message)
        return storageIndex >= 0 ? (message, storageIndex) : nil
    }
}

extension UITableView {
    /// KHANDAQ (UX-1, NET-01; TF 143033): whether the table holds as many rows as its source has. A write of the profile
    /// on the main thread is in a chat's messages at once, and the table hears of it on a later turn of the loop; an
    /// update of the table in between that does not tell it of the rows (reloadRows, an empty performBatchUpdates) makes
    /// UIKit throw on the count.
    var holdsTheRowsOfItsSource: Bool {
        guard let source = dataSource else {
            return false
        }
        return (0..<numberOfSections).allSatisfy { section in
            numberOfRows(inSection: section) == source.tableView(self, numberOfRowsInSection: section)
        }
    }

    /// KHANDAQ (media albums): whether the newest row of a chat's log shows. The rows drawn by the entry under them (an
    /// album's other items and its caption, a photo's caption; `isFolded`) have no height and lie on the end of the log,
    /// where UIKit may count them as out of sight, so the newest row that shows is the first one that stands for itself.
    /// A log without rows shows its end.
    func showsNewestRow(_ isFolded: (Int) -> Bool) -> Bool {
        let rows = numberOfSections > 0 ? numberOfRows(inSection: 0) : 0
        guard rows > 0, let visible = indexPathsForVisibleRows else {
            return true
        }
        var newest = 0
        while newest < rows - 1, isFolded(newest) {
            newest += 1
        }
        return visible.contains { $0.row <= newest }
    }

    /// KHANDAQ (#57): the newest message of a chat, row 0 at the top of the flipped log, brought to the bottom of the
    /// screen without stopping on the way. It was one animated scroll the whole way, over rows that a reload of the log
    /// (a group reloads it at each change of its messages) leaves at their estimated height: each one laid out on the
    /// way, taller than its estimate, moved the end of the scroll up, and it stopped short, a screen and more from the
    /// newest message. From farther than a screen the log is put a screen from the newest message at once and scrolls
    /// the rest, over rows laid out before the scroll; a log that a change of its messages reloads during the scroll is
    /// put on the newest message once the scroll is over. With motion reduced or animations off it goes there at once,
    /// and is laid out there and set again until it stays, as the scroll ends.
    func scrollToNewestRow(animated: Bool) {
        guard numberOfSections > 0, numberOfRows(inSection: 0) > 0 else {
            return
        }
        // A fling, or a scroll under way, would move the log again on its next frame.
        setContentOffset(contentOffset, animated: false)
        let end = CGPoint(x: contentOffset.x, y: -adjustedContentInset.top)
        guard animated, UIView.areAnimationsEnabled, !UIAccessibilityIsReduceMotionEnabled(),
              contentOffset.y > end.y + 1 else {
            // KHANDAQ (task 48): set there once, a log reloaded just before (a group's is at each change of its
            // messages) moved off its end with its next layout, by as much as the rows laid out there grew: your own
            // message sent from far up was left out of sight.
            contentOffset = end
            layoutIfNeeded()
            settleOnNewestRow()
            return
        }
        // The rows from the newest message to the screen are laid out before the scroll goes over them: a row laid out
        // during the scroll, of another height than its estimate, moves the log under it.
        let shown = indexPathsForVisibleRows?.min()
        let shownTop = shown.map { rectForRow(at: $0).minY - contentOffset.y } ?? 0
        contentOffset = end
        layoutIfNeeded()
        // The screen as it was, with the heights laid out now; a screen from the newest message when it was farther.
        // Its own rows are laid out with the first frame of the scroll: they move nothing above them.
        let was = shown.map { rectForRow(at: $0).minY - shownTop } ?? end.y
        contentOffset = CGPoint(x: end.x, y: min(max(was, end.y), end.y + bounds.height))
        setContentOffset(end, animated: true)
        // A change of the messages during the scroll reloads the log: the rows still on the way are at their estimated
        // height again, and the scroll ends short by as much as they grow, a screen or more with long messages. Once
        // the scroll is over the log is put on the newest message, unless a finger holds or flings it.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { [weak self] in
            guard let self = self, !self.isTracking, !self.isDecelerating, self.numberOfSections > 0,
                  self.numberOfRows(inSection: 0) > 0 else {
                return
            }
            self.settleOnNewestRow()
        }
    }

    /// Puts the log on its newest message and keeps it there while the rows it lays out at that place take their
    /// measured heights. Set there once, a log reloaded on its way moved off again with its next layout, by as much as
    /// those rows grew (219 points in a run under load, 5 December, inbox #118): the table keeps the row it last had
    /// first in sight where it stood as the heights change. Laid out at once and set again until it stays.
    func settleOnNewestRow() {
        for _ in 0..<4 {
            let end = -adjustedContentInset.top
            guard contentOffset.y > end + 0.5 else {
                return
            }
            setContentOffset(CGPoint(x: contentOffset.x, y: end), animated: false)
            layoutIfNeeded()
        }
    }
}
