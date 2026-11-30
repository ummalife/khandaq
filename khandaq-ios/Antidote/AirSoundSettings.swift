// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// KHANDAQ (sound sets, 30.11.2026): Settings > Notifications > Sounds > Sound set (docs/SOUNDS.md, rule 9). The list
// of sets plays a set's notification when it is tapped; the choice is this device's own.

extension SoundSet {
    /// The set's name as the lists show it (docs/SOUNDS.md, "Sound sets").
    var localizedName: String {
        switch self {
            case .drops:
                return String(localized: "sound_set_drops")
            case .clicks:
                return String(localized: "sound_set_clicks")
            case .wood:
                return String(localized: "sound_set_wood")
            case .paper:
                return String(localized: "sound_set_paper")
            case .bubbles:
                return String(localized: "sound_set_bubbles")
        }
    }
}

/// What plays a list's preview: the app's player, or a quiet one in tests.
protocol SoundPreviewing: AnyObject {
    func preview(_ set: SoundSet)
    func stopPreview()
}

extension AlertAudioPlayer: SoundPreviewing {
}

/// A list to pick one sound from, in the rows of the app's other choices (AirChoiceRow): the chosen row is marked, a
/// tap picks the row and plays its sound, and a tap on the chosen row plays it again. Leaving the list stops a preview
/// that still plays (docs/SOUNDS.md, rules 9 and 10).
final class AirSoundChoiceController: AirScrollController {
    struct Choice: Equatable {
        /// What is stored when the row is picked.
        let id: String
        let title: String
        /// The set whose notification the row plays; nil plays nothing.
        let preview: SoundSet?
    }

    /// Called with the id of the row picked, also when it was the chosen one already.
    var onPick: ((String) -> Void)?

    let choices: [Choice]
    private(set) var chosenId: String
    private let note: String?
    private let player: SoundPreviewing
    private var rows: [String: AirChoiceRow] = [:]

    init(title: String, choices: [Choice], chosenId: String, note: String?, player: SoundPreviewing = AlertAudioPlayer.shared) {
        self.choices = choices
        self.chosenId = chosenId
        self.note = note
        self.player = player
        super.init(nibName: nil, bundle: nil)
        self.title = title
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.sound-choice.screen"
        var list: [UIView] = []
        for choice in choices {
            let row = AirChoiceRow(title: choice.title)
            row.accessibilityIdentifier = "settings.sound-choice." + (choice.id.isEmpty ? "default" : choice.id)
            row.onTap { [weak self] in
                self?.pick(choice.id)
            }
            rows[choice.id] = row
            list.append(row)
        }
        addSection(nil, rows: list, note: note)
        showChosen()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        player.stopPreview()
    }

    /// Closes the list where it was presented on its own (a chat's "Choose sound").
    @objc func closeTapped() {
        dismiss(animated: true, completion: nil)
    }

    /// Picks the row of `id` and plays it, as a tap on it does.
    func pick(_ id: String) {
        guard let choice = choices.first(where: { $0.id == id }) else {
            return
        }
        chosenId = id
        showChosen()
        if let set = choice.preview {
            player.preview(set)
        }
        else {
            player.stopPreview()
        }
        onPick?(id)
    }

    /// Whether the row of `id` shows as the chosen one.
    func isMarked(_ id: String) -> Bool {
        return rows[id]?.isSelected ?? false
    }

    private func showChosen() {
        for choice in choices {
            rows[choice.id]?.isSelected = choice.id == chosenId
        }
    }
}

extension AirSoundChoiceController {
    /// Settings > Notifications > Sound set: the sets in the order of docs/SOUNDS.md, the chosen one marked; a pick is
    /// stored at once.
    static func soundSetList(userDefaults: UserDefaultsManager = UserDefaultsManager(),
                             player: SoundPreviewing = AlertAudioPlayer.shared) -> AirSoundChoiceController {
        let choices = SoundSet.allCases.map { Choice(id: $0.rawValue, title: $0.localizedName, preview: $0) }
        let controller = AirSoundChoiceController(title: String(localized: "air_settings_sound_set"),
                                                  choices: choices,
                                                  chosenId: userDefaults.soundSet.rawValue,
                                                  note: String(localized: "air_settings_sound_set_note"),
                                                  player: player)
        controller.onPick = { id in
            userDefaults.soundSet = SoundSet(id: id)
        }
        return controller
    }

    /// KHANDAQ (a chat's own sound, 30.11.2026): a chat's "Choose sound" (docs/SOUNDS.md, rule 10): Default with the
    /// global set's name, each set by name, then No sound. Default plays the global set, No sound plays nothing; a pick
    /// is stored at once through `onPick`.
    static func chatSoundList(chosen: ChatSound, globalSet: SoundSet, player: SoundPreviewing = AlertAudioPlayer.shared,
                              onPick: @escaping (ChatSound) -> Void) -> AirSoundChoiceController {
        var choices = [Choice(id: ChatSound.standard.stored,
                              title: String(localized: "chat_sound_default_format", globalSet.localizedName),
                              preview: globalSet)]
        choices += SoundSet.allCases.map { Choice(id: ChatSound.set($0).stored, title: $0.localizedName, preview: $0) }
        choices.append(Choice(id: ChatSound.noSound.stored, title: String(localized: "chat_sound_none"), preview: nil))
        let controller = AirSoundChoiceController(title: String(localized: "chat_notify_choose_sound"),
                                                  choices: choices,
                                                  chosenId: chosen.stored,
                                                  note: nil,
                                                  player: player)
        controller.onPick = { id in
            onPick(ChatSound(stored: id))
        }
        return controller
    }
}
