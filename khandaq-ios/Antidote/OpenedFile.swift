// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (21.12.2026): the copies iOS makes of the files opened in Khandaq from other apps. Each lands in
/// Documents/Inbox, a folder of the system's own where nothing else is kept: a file that goes to a chat is moved out of
/// it into the uploads of its profile, so no message has its file there. A copy goes as soon as its question is over,
/// whatever the answer; one left behind (an app closed in the middle of the question, a version that left them) goes at a
/// later start.
enum OpenedFileCopies {
    /// A copy that lies longer than this is nobody's: a question does not outlive its app.
    static let longest: TimeInterval = 24 * 60 * 60

    static var folder: URL {
        return FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Inbox", isDirectory: true)
    }

    /// The copy goes, unless it has gone to a chat already. Nothing outside the app's own container is ever removed.
    static func remove(_ url: URL) {
        let home = URL(fileURLWithPath: NSHomeDirectory()).resolvingSymlinksInPath().path + "/"
        guard url.isFileURL, url.resolvingSymlinksInPath().path.hasPrefix(home) else {
            return
        }
        try? FileManager.default.removeItem(at: url)
    }

    /// The copies that lie in `folder` for longer than `longest`. By the moment each came there, not by its own dates: a
    /// copy keeps those of the file it was made of, and a letter of last year opened a minute ago would look left behind.
    static func leftBehind(in folder: URL = OpenedFileCopies.folder, now: Date = Date()) -> [URL] {
        let dates: Set<URLResourceKey> = [.addedToDirectoryDateKey, .attributeModificationDateKey]
        let copies = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: Array(dates))) ?? []
        return copies.filter { copy in
            guard let values = try? copy.resourceValues(forKeys: dates),
                  let came = [values.addedToDirectoryDate, values.attributeModificationDate].compactMap({ $0 }).max() else {
                return false
            }
            return now.timeIntervalSince(came) > longest
        }
    }

    /// At a start: the copies left behind go, except one that a message of the open profile shows. There should be none:
    /// each way a file goes to a chat moves it first, and has since the first release.
    static func clean(objects: OCTSubmanagerObjects, folder: URL = OpenedFileCopies.folder, now: Date = Date()) {
        let left = leftBehind(in: folder, now: now)
        guard !left.isEmpty else {
            return
        }
        let messages = objects.messages(predicate: NSPredicate(format: "messageFile.internalFilePath CONTAINS %@", "/Inbox/"))
        let shown = (0..<messages.count).compactMap { messages[$0].messageFile?.filePath() }.map(plain)
        for copy in left {
            let path = plain(copy.path)
            if !shown.contains(where: { $0 == path || $0.hasPrefix(path + "/") }) {
                remove(copy)
            }
        }
    }

    private static func plain(_ path: String) -> String {
        return URL(fileURLWithPath: path).resolvingSymlinksInPath().path
    }
}

/// KHANDAQ (21.12.2026): what becomes of a file opened in Khandaq from another app: the question (a profile to move in, a
/// contact, a group), the step after it, and its end. Cancel, a tap beside and a swipe down end it at any step, and then
/// its copy leaves the device (OpenedFileCopies); so it does when the file could not go. Cancel of the question, Cancel
/// of moving a profile in and a swipe down left it there for good. A step comes over whatever is on the screen: where a
/// screen was open over the tabs already, no question came at all and the copy stayed. KHANDAQ (GRP-16, docs/DESIGN-
/// forward-multi.md section 8): a group with topics asks for its place in a sheet over the list of groups, whose Cancel
/// and swipe go back to the list instead.
final class OpenedFileQuestion {
    /// What the app does with an answer. A file is taken out of the folder before `toPerson` and `toGroup` return.
    struct Answers {
        /// Nil for a file that is no profile, and in a space that takes none.
        let moveIn: ((URL) -> Void)?
        let toPerson: (URL, OCTFriend) -> Void
        /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): with the place chosen for a group with topics; nil
        /// for a group without.
        let toGroup: (URL, OCTChat, ForumTopicPlace?) -> Void
    }

    private let file: URL
    private let objects: OCTSubmanagerObjects
    /// Which groups we left: Send to group does not list them.
    private let groups: OCTSubmanagerGroups
    private let theme: Theme
    /// What the steps stand over.
    private let root: () -> UIViewController?
    private let answers: Answers
    /// It ends once: a file of the same name opened after it has its copy at the same place.
    private var isOver = false

    init(file: URL, objects: OCTSubmanagerObjects, groups: OCTSubmanagerGroups, theme: Theme,
         root: @escaping () -> UIViewController?, answers: Answers) {
        self.file = file
        self.objects = objects
        self.groups = groups
        self.theme = theme
        self.root = root
        self.answers = answers
    }

    /// Over with no answer as well, when what it stood over goes (a space that closes by itself).
    deinit {
        end()
    }

    /// Each step keeps the question until it is answered: the actions of an alert, a list as its `userInfo`.
    func ask() {
        show { host in
            let sheet = UIAlertController(title: nil, message: self.file.lastPathComponent, preferredStyle: .actionSheet)
            if let moveIn = self.answers.moveIn {
                sheet.addAction(UIAlertAction(title: String(localized: "air_share_import_action"), style: .default) { _ in
                    self.askToMoveIn(moveIn)
                })
            }
            sheet.addAction(UIAlertAction(title: String(localized: "file_send_to_contact"), style: .default) { _ in
                self.choosePerson()
            })
            sheet.addAction(UIAlertAction(title: String(localized: "file_send_to_group"), style: .default) { _ in
                self.chooseGroup()
            })
            sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel) { _ in
                self.end()
            })
            AirConfirm.place(sheet, at: host.view)
            return sheet
        }
    }

    /// Moving a profile in from a file logs out of this one first: said before it happens (E21), in the words of
    /// Settings > Transfer.
    private func askToMoveIn(_ moveIn: @escaping (URL) -> Void) {
        let message = ProfileDeviceKey.activeProfileHasKey ? "air_settings_import_message_device" : "air_settings_import_message"
        show { host in
            AirConfirm.sheet(title: String(localized: "import_profile"),
                             message: String(localized: message),
                             verb: String(localized: "air_share_import_verb"),
                             style: .default,
                             source: host.view,
                             cancel: { self.end() }) {
                // The pages of the import take the copy from here on (LoginCoordinator).
                self.isOver = true
                moveIn(self.file)
            }
        }
    }

    private func choosePerson() {
        let list = FriendSelectController(submanagerObjects: objects, userInfo: self)
        list.delegate = self
        list.title = String(localized: "file_send_to_contact")
        show { _ in AirPickSheet.around(list) }
    }

    private func chooseGroup() {
        let list = GroupSelectController(theme: theme, submanagerObjects: objects, submanagerGroups: groups,
                                         userInfo: self)
        list.delegate = self
        list.title = String(localized: "file_send_to_group")
        show { _ in AirPickSheet.around(list) }
    }

    /// A step over whatever is on the screen, once nothing there is on its way off. With no place for it the question is
    /// over.
    private func show(_ step: @escaping (UIViewController) -> UIViewController) {
        AirLongSend.whenFree(over: root(), tries: 20) { host in
            guard let host = host else {
                self.end()
                return
            }
            host.present(step(host), animated: true, completion: nil)
        }
    }

    /// The chat that was chosen takes the file once nothing stands over the tabs. A file it refused is in the folder
    /// still, and goes.
    private func hand(_ give: @escaping () -> Void) {
        let done = {
            give()
            self.end()
        }
        guard let tabs = root(), tabs.presentedViewController != nil else {
            done()
            return
        }
        tabs.dismiss(animated: true, completion: done)
    }

    /// Cancel of a list, or a swipe that took it away already.
    private func leave(_ list: UIViewController) {
        end()
        if list.presentingViewController != nil {
            list.dismiss(animated: true, completion: nil)
        }
    }

    private func end() {
        guard !isOver else {
            return
        }
        isOver = true
        OpenedFileCopies.remove(file)
    }
}

extension OpenedFileQuestion: FriendSelectControllerDelegate {
    func friendSelectController(_ controller: FriendSelectController, didSelectFriend friend: OCTFriend) {
        hand {
            if !friend.isInvalidated {
                self.answers.toPerson(self.file, friend)
            }
        }
    }

    func friendSelectControllerCancel(_ controller: FriendSelectController) {
        leave(controller)
    }
}

extension OpenedFileQuestion: GroupSelectControllerDelegate {
    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): a group with topics asks for its place first, in the
    /// sheet of a forward over the list, with the places the picker of a forward offers: General first, a topic closed
    /// to us dimmed. The place chosen goes with the file; Cancel and a swipe of the sheet leave the list, which answers
    /// again. A group without topics, or with no place to offer, takes the file as before.
    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat) {
        let places = ForumTopicScreens.hasTopics(chat, groups: groups)
            ? ForwardPicker.Place.places(of: chat, groups: groups, objects: objects) : []
        guard !places.isEmpty else {
            give(chat, at: nil)
            return
        }
        let title = controller.shown.first { $0.chat === chat }?.title ?? ""
        let sheet = ForwardPlaceSheet(group: title, places: places, left: { [weak controller] in
            controller?.answerAgain()
        }) { place in
            self.give(chat, at: place.place)
        }
        show { _ in sheet }
    }

    /// The group chosen takes the file, with `place`, once nothing stands over the tabs.
    private func give(_ chat: OCTChat, at place: ForumTopicPlace?) {
        hand {
            if !chat.isInvalidated {
                self.answers.toGroup(self.file, chat, place)
            }
        }
    }

    func groupSelectControllerCancel(_ controller: GroupSelectController) {
        leave(controller)
    }
}
