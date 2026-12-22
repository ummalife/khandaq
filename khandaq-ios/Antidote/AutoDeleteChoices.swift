// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 rule 2): the choices of a timer, a page: the title of its row, Off, 1 hour,
/// 1 day, 1 week, 1 month and Other period, the one held chosen, and the notes of section 11 rule 3 under them. Other
/// period opens the longer list (section 1 rule 1), where a period held that no list has stands chosen at the top. A pick
/// of another period is told to `onChoose` and the pages close; the period held changes nothing.
final class AutoDeleteChoicesController: AirScrollController {
    /// The period picked (0 for Off), once, as the pages close.
    var onChoose: ((Int64) -> Void)?

    let held: Int64
    /// The periods of this page, in order.
    let periods: [Int64]
    /// Whether the page ends with Other period: the first page.
    let offersOther: Bool
    private let notes: [String]
    private(set) var rows: [AirChoiceRow] = []
    private(set) var otherRow: AirChoiceRow?
    /// The page under the first one, where the pages go back to once a period is picked.
    private weak var opener: UIViewController?

    /// The first page.
    convenience init(title: String, held: Int64, notes: [String]) {
        self.init(title: title, held: held, periods: OCTAutoDelete.offered.map { $0.int64Value }, offersOther: true,
                  notes: notes)
    }

    private init(title: String, held: Int64, periods: [Int64], offersOther: Bool, notes: [String]) {
        self.held = held
        self.periods = periods
        self.offersOther = offersOther
        self.notes = notes
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        self.title = title
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The periods of Other period: a period held that no list has first, then the list (section 9 rule 2).
    static func otherPeriods(held: Int64) -> [Int64] {
        let other = OCTAutoDelete.other.map { $0.int64Value }
        let listed = OCTAutoDelete.offered.map { $0.int64Value } + other
        return listed.contains(held) ? other : [held] + other
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.autodelete.choices"
        rows = periods.map { period in
            let row = AirChoiceRow(title: AutoDeleteWords.name(period))
            row.accessibilityIdentifier = "air.autodelete.choice." + String(period)
            row.isSelected = period == held
            row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
            return row
        }
        var all = rows
        if offersOther {
            let other = AirChoiceRow(title: String(localized: "air_autodelete_other"))
            other.accessibilityIdentifier = "air.autodelete.choice.other"
            other.isSelected = !periods.contains(held)
            other.addTarget(self, action: #selector(otherTapped), for: .touchUpInside)
            otherRow = other
            all.append(other)
        }
        addSection(nil, rows: all, note: notes.isEmpty ? nil : notes.joined(separator: "\n\n"))
    }

    /// Pushed from `controller`, on its navigation stack.
    func show(from controller: UIViewController) {
        opener = controller
        controller.navigationController?.pushViewController(self, animated: true)
    }

    @objc private func rowTapped(_ row: AirChoiceRow) {
        guard let index = rows.firstIndex(where: { $0 === row }) else {
            return
        }
        pick(periods[index])
    }

    @objc private func otherTapped() {
        let page = AutoDeleteChoicesController(title: title ?? "", held: held,
                                               periods: AutoDeleteChoicesController.otherPeriods(held: held),
                                               offersOther: false, notes: notes)
        page.opener = opener
        page.onChoose = onChoose
        navigationController?.pushViewController(page, animated: true)
    }

    /// The period picked: told once it is another, and the pages close back to the screen that opened them.
    func pick(_ period: Int64) {
        let choose = onChoose
        if let opener = opener, let navigation = navigationController, navigation.viewControllers.contains(opener) {
            navigation.popToViewController(opener, animated: true)
        }
        else {
            navigationController?.popViewController(animated: true)
        }
        if period != held {
            choose?(period)
        }
    }
}

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 9 and 11 rule 3): what the row of a chat with a person and its choices say.
enum AutoDeleteNotes {
    /// The note under the row while our change is not confirmed: waiting, or not supported; nil once it is.
    static func pending(_ notice: OCTAutoDeleteNotice, personName: String) -> String? {
        switch notice {
            case .waiting:
                return String(localized: "air_autodelete_waiting", NameDisplay.isolate(personName))
            case .unsupported:
                return String(localized: "air_autodelete_unsupported", NameDisplay.isolate(personName))
            default:
                return nil
        }
    }

    /// The notes under the choices of a chat with a person: both of you, then what the person's app does, then older apps.
    static func person(_ notice: OCTAutoDeleteNotice, personName: String) -> [String] {
        return [String(localized: "air_autodelete_note_person"), pending(notice, personName: personName),
                String(localized: "air_autodelete_note_old")].compactMap { $0 }
    }
}

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 10 rule 3): Apply to chats, under the default timer of Settings > Privacy: the
/// picker of forwards (MSG-24) with several chosen at once, of the chats where this device may have a timer; Apply makes
/// the default the timer of each chat with a person chosen and our own timer in each group chosen, as a change made in
/// its row (not marked default).
enum AutoDeleteApply {
    /// The chats the picker lists: the chats with a person (a blocked contact dimmed by the picker as for a forward) and
    /// the groups but Khandaq Community (one where we may only read dimmed, "Read only", one we left gone, as for a
    /// forward).
    static func targets(_ all: [MessageForwarder.Target]) -> [MessageForwarder.Target] {
        return all.filter { target in
            switch target.chat.kind {
                case .person:
                    return true
                case .group:
                    return !KhandaqCommunity.isCommunity(target.octChat)
                default:
                    return false
            }
        }
    }

    static func present(manager: OCTManager, from controller: UIViewController) {
        guard let book = manager.chats.autoDelete else {
            return
        }
        let listed = targets(MessageForwarder.targets(manager: manager))
        var byId: [String: MessageForwarder.Target] = [:]
        var tiles: [String: (style: AirTileView.Style, photo: UIImage?)] = [:]
        for target in listed {
            byId[target.chat.id] = target
            tiles[target.chat.id] = target.tile
        }
        let picker = ForwardPicker(title: String(localized: "air_autodelete_apply"),
                                   chats: listed.map { $0.chat },
                                   tiles: tiles,
                                   people: MessageForwarder.people(of: listed),
                                   submanagerObjects: manager.objects,
                                   privateOf: nil,
                                   actionTitle: String(localized: "settings_theme_apply"),
                                   chosen: { chats, _ in
                                       let period = book.defaultPeriod
                                       for chosen in chats {
                                           guard let target = byId[chosen.id],
                                                 let chat = MessageForwarder.resolve(target, manager: manager) else {
                                               continue
                                           }
                                           if chat.isGroup {
                                               _ = book.setOwn(period: period, in: chat, byDefault: false)
                                           }
                                           else {
                                               _ = book.change(period: period, in: chat, byDefault: false)
                                           }
                                       }
                                   })
        controller.present(picker, animated: true, completion: nil)
    }
}
