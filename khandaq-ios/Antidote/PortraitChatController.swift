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
        return false
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        return .portrait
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
}

extension UITableView {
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
    /// put on the newest message once the scroll is over. With motion reduced or animations off it goes there at once.
    func scrollToNewestRow(animated: Bool) {
        guard numberOfSections > 0, numberOfRows(inSection: 0) > 0 else {
            return
        }
        // A fling, or a scroll under way, would move the log again on its next frame.
        setContentOffset(contentOffset, animated: false)
        let end = CGPoint(x: contentOffset.x, y: -adjustedContentInset.top)
        guard animated, UIView.areAnimationsEnabled, !UIAccessibilityIsReduceMotionEnabled(),
              contentOffset.y > end.y + 1 else {
            contentOffset = end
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
            let end = -self.adjustedContentInset.top
            if self.contentOffset.y > end + 0.5 {
                self.setContentOffset(CGPoint(x: self.contentOffset.x, y: end), animated: false)
            }
        }
    }
}
