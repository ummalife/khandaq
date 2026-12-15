// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit
import SnapKit
import QuickLook
import MobileCoreServices

/**
 Everything a chat has ever received or sent as a file, in one place, split into documents, audio
 and voice notes (KHANDAQ, user request 17.08 — Android got the same three folders).

 Voice notes are deliberately excluded from the audio list: a voice note is an .m4a too, so putting
 it in both would make "voice" a duplicate of "audio" instead of a separate place to look.
 */
final class ChatAttachmentsController: UIViewController {
    enum Kind: Int, CaseIterable {
        case documents
        case audio
        case voice

        var title: String {
            switch self {
                case .documents: return String(localized: "attachments_documents")
                case .audio: return String(localized: "attachments_audio")
                case .voice: return String(localized: "attachments_voice")
            }
        }
    }

    fileprivate let theme: Theme
    fileprivate let chat: OCTChat
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!

    fileprivate var messages: Results<OCTMessageAbstract>!
    fileprivate var messagesToken: RLMNotificationToken?

    fileprivate var kind: Kind = .documents
    fileprivate var rows: [OCTMessageAbstract] = []

    fileprivate var segmentedControl: UISegmentedControl!
    fileprivate var tableView: UITableView!
    fileprivate var placeholderLabel: UILabel!

    fileprivate var previewController: QuickLookPreviewController?
    fileprivate var previewDataSource: AttachmentPreviewDataSource?

    init(theme: Theme, chat: OCTChat, submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.chat = chat
        self.submanagerObjects = submanagerObjects

        super.init(nibName: nil, bundle: nil)

        title = String(localized: "attachments_title")
        edgesForExtendedLayout = UIRectEdge()

        // Only transfers that finished have a file on disk to show; an outgoing cancelled one still
        // has its local copy, which is why the preview data source accepts it too.
        // KHANDAQ (GRP-09): not the files of the members hidden here. KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4; the audit
        // of MSG-34, 2k): nor a file past its end, before the sweep takes it.
        let files = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil", chat.uniqueIdentifier)
        let predicate = AutoDeleteSweeper.shown(AirHiddenMembers.shown(files))
        // KHANDAQ (0.2.56): in the conversation's order (OCTMessageAbstract.chatOrderSortDescriptors).
        messages = submanagerObjects.messages(predicate: predicate)
                .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        messagesToken?.invalidate()
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = theme.colorForType(.NormalBackground)

        createSegmentedControl()
        createTableView()
        createPlaceholder()
        installConstraints()

        reload()

        messagesToken = messages.addNotificationBlock { [weak self] _ in
            self?.reload()
        }
    }
}

// MARK: - Views

private extension ChatAttachmentsController {
    func createSegmentedControl() {
        segmentedControl = UISegmentedControl(items: Kind.allCases.map { $0.title })
        segmentedControl.selectedSegmentIndex = kind.rawValue
        segmentedControl.tintColor = theme.colorForType(.LinkText)
        segmentedControl.addTarget(self,
                                   action: #selector(ChatAttachmentsController.kindChanged),
                                   for: .valueChanged)
        view.addSubview(segmentedControl)
    }

    func createTableView() {
        tableView = UITableView()
        tableView.dataSource = self
        tableView.delegate = self
        tableView.backgroundColor = theme.colorForType(.NormalBackground)
        tableView.rowHeight = 60.0
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "attachment")
        view.addSubview(tableView)
    }

    func createPlaceholder() {
        placeholderLabel = UILabel()
        placeholderLabel.text = String(localized: "attachments_empty")
        placeholderLabel.textColor = theme.colorForType(.EmptyScreenPlaceholderText)
        placeholderLabel.textAlignment = .center
        placeholderLabel.numberOfLines = 0
        view.addSubview(placeholderLabel)
    }

    func installConstraints() {
        segmentedControl.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(12.0)
            $0.leading.equalTo(view).offset(16.0)
            $0.trailing.equalTo(view).offset(-16.0)
        }

        tableView.snp.makeConstraints {
            $0.top.equalTo(segmentedControl.snp.bottom).offset(12.0)
            $0.leading.trailing.bottom.equalTo(view)
        }

        placeholderLabel.snp.makeConstraints {
            $0.center.equalTo(tableView)
            $0.leading.greaterThanOrEqualTo(view).offset(24.0)
            $0.trailing.lessThanOrEqualTo(view).offset(-24.0)
        }
    }
}

// MARK: - Data

private extension ChatAttachmentsController {
    @objc func kindChanged() {
        kind = Kind(rawValue: segmentedControl.selectedSegmentIndex) ?? .documents
        reload()
    }

    func reload() {
        rows = (0..<messages.count).compactMap { messages[$0] }.filter { matches($0) }
        tableView.reloadData()
        placeholderLabel.isHidden = !rows.isEmpty
    }

    func matches(_ message: OCTMessageAbstract) -> Bool {
        guard let file = message.messageFile else {
            return false
        }

        let isVoice = VoiceMessageHelper.isVoiceMessage(fileName: file.fileName, filePath: file.filePath())
        switch kind {
            case .voice:
                return isVoice
            case .audio:
                return !isVoice && isAudio(file)
            case .documents:
                return !isVoice && !isAudio(file)
        }
    }

    func isAudio(_ file: OCTMessageFile) -> Bool {
        guard let uti = fileUTI(for: file) else {
            return false
        }
        return UTTypeConformsTo(uti as CFString, kUTTypeAudio)
    }

    func fileUTI(for file: OCTMessageFile) -> String? {
        if let uti = file.fileUTI, !uti.isEmpty {
            return uti
        }
        // KHANDAQ (names, docs/NAMES.md §8): the type of the name as it is shown.
        guard let name = NameDisplay.text(file.fileName) else {
            return nil
        }
        let ext = (name as NSString).pathExtension
        guard !ext.isEmpty,
              let uti = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension,
                                                              ext as CFString, nil)?
                      .takeRetainedValue() as String? else {
            return nil
        }
        return uti
    }

    func displayName(for message: OCTMessageAbstract) -> String {
        guard let file = message.messageFile else {
            return ""
        }
        return VoiceMessageHelper.displayFileName(for: NameDisplay.fileName(file.fileName))
    }
}

extension ChatAttachmentsController {
    /// The line under a file: its size and when it is dated (KHANDAQ GRP-24: the tests read it too).
    func subtitle(for message: OCTMessageAbstract) -> String {
        guard let file = message.messageFile else {
            return ""
        }
        // In the app's language and its digits (UX-1, CNT-10), which ByteCountFormatter ignores.
        let size = AirByteSize.text(file.fileSize)
        let formatter = DateFormatter()
        formatter.locale = AppLanguage.locale
        // KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.3, MSG-31): its time on the system's clock; the short
        // time style took the clock of the app's language.
        formatter.setLocalizedDateFormatFromTemplate(
            "yMMMd" + MessageClock.skeleton(twentyFourHours: MessageClock.twentyFourHours()))
        // KHANDAQ (GRP-24): a file of a member of a group by when it was sent, as its bubble says it.
        return "\(size) · \(formatter.string(from: message.shownDate()))"
    }
}

// MARK: - Table

extension ChatAttachmentsController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return rows.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "attachment", for: indexPath)
        let message = rows[indexPath.row]

        cell.backgroundColor = theme.colorForType(.NormalBackground)
        cell.textLabel?.text = displayName(for: message)
        cell.textLabel?.textColor = theme.colorForType(.NormalText)
        cell.detailTextLabel?.text = subtitle(for: message)
        cell.detailTextLabel?.textColor = theme.colorForType(.ChatListCellMessage)
        cell.accessoryType = .disclosureIndicator
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)

        let message = rows[indexPath.row]
        // KHANDAQ (0.2.57, SPEC-community item 6): a file of Khandaq Community that waits for Accept is not
        // here for the person yet; Accept is on its entry in the conversation.
        guard let file = message.messageFile,
              KhandaqCommunity.fileHold(of: message, in: chat) == .none,
              let path = file.filePath(),
              FileManager.default.fileExists(atPath: path) else {
            // A transfer that never finished has nothing on disk yet — say so rather than opening an
            // empty preview.
            UIAlertController.showWithTitle("", message: String(localized: "attachments_not_downloaded"),
                                            retryBlock: nil)
            return
        }

        let controller = QuickLookPreviewController()
        // KHANDAQ (task 18, I8; DESIGN-spaces.md F12): a file of the open second space opens from a copy made now and
        // removed with this viewer.
        guard let opened = SpaceMedia.openCopy(path, holder: controller) else {
            return
        }
        let dataSource = AttachmentPreviewDataSource(url: URL(fileURLWithPath: opened),
                                                    title: displayName(for: message))
        controller.dataSourceStorage = dataSource
        controller.dataSource = dataSource

        previewDataSource = dataSource
        previewController = controller
        QuickLookPreviewController.present(controller, from: self)
    }
}

/// A one-item QuickLook source: the attachments list opens exactly what was tapped.
private final class AttachmentPreviewDataSource: NSObject, QuickLookPreviewControllerDataSource {
    // Required by the protocol so the controller can be reached back from its source.
    weak var previewController: QuickLookPreviewController?

    private let item: AttachmentPreviewItem

    init(url: URL, title: String) {
        item = AttachmentPreviewItem(url: url, title: title)
        super.init()
    }

    func numberOfPreviewItems(in controller: QLPreviewController) -> Int {
        return 1
    }

    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem {
        return item
    }
}

private final class AttachmentPreviewItem: NSObject, QLPreviewItem {
    @objc var previewItemURL: URL?
    @objc var previewItemTitle: String?

    init(url: URL, title: String?) {
        previewItemURL = url
        previewItemTitle = title
    }
}
