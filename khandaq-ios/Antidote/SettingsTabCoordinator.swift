// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SafariServices
import MobileCoreServices

private struct Options {
    static let ToShowKey = "ToShowKey"

    enum Controller {
        case advancedSettings
        case appearance
        case yourColours
        case chatWallpaper
        case chats
        /// KHANDAQ (PRS-02): Settings > Privacy, from the empty filter Online under Nobody.
        case privacy
    }
}

protocol SettingsTabCoordinatorDelegate: class {
    func settingsTabCoordinatorRecreateCoordinatorsStack(_ coordinator: SettingsTabCoordinator, options: CoordinatorOptions)
}

class SettingsTabCoordinator: ActiveSessionNavigationCoordinator {
    weak var delegate: SettingsTabCoordinatorDelegate?
    weak var sessionCoordinator: ActiveSessionCoordinator?
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!
    fileprivate weak var toxManager: OCTManager!

    fileprivate var documentInteractionController: UIDocumentInteractionController?
    /// KHANDAQ (PRF-02): the picker of the place of a backup, while it is up.
    fileprivate var backupPlace: AirBackupPlaceDelegate?
    /// KHANDAQ (task 18, I4): the sheets behind Settings > Privacy > Lock, while it is open.
    fileprivate var lockFlow: AirLockSettingsFlow?
    /// KHANDAQ (redesign v2, C11 `settings`): My profile as the profile card opens it, on this tab's stack, so that Back
    /// comes back to Settings; the session answers what it asks (Log out, Delete, a new name or photo).
    fileprivate lazy var profileCoordinator: ProfileTabCoordinator = {
        let coordinator = ProfileTabCoordinator(theme: theme, toxManager: toxManager, navigationController: navigationController)
        coordinator.delegate = sessionCoordinator
        return coordinator
    }()

    /// `navigationController`: on the phone the stack of the tab Settings, its main screen at the root.
    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects, toxManager: OCTManager, navigationController: UINavigationController? = nil) {
        self.submanagerObjects = submanagerObjects
        self.toxManager = toxManager
        if let navigationController = navigationController {
            super.init(theme: theme, navigationController: navigationController)
        }
        else {
            super.init(theme: theme)
        }
        // KHANDAQ (task 45, NET-08): Bootstrap nodes asks for its restart from Settings > Network and from the network
        // screen the chat list opens alike.
        NotificationCenter.default.addObserver(self, selector: #selector(ownNodesRestartRequested),
                                               name: .khandaqOwnNodesRestart, object: nil)
    }

    /// KHANDAQ (task 45, NET-08): the restart that applies Only my nodes, as Use UDP's: the network starts again and
    /// Settings > Network is in front. One already on its way is not asked for twice.
    @objc func ownNodesRestartRequested() {
        guard !ToxOptionsRestartScheduler.isRestartInProgress else {
            return
        }
        ToxOptionsRestartScheduler.requestRestart(from: makeAdvancedController(), delegate: self)
    }

    override func startWithOptions(_ options: CoordinatorOptions?) {
        installRootViewController(makeMainController())
        pushStoredScreen(from: options)
    }

    /// KHANDAQ (redesign v2, the tabs): Settings is a tab, its main screen the root of its stack (startWithOptions):
    /// it comes back to it, and a rebuilt stack (a language change) with the screen that asked for it.
    func pushSettings(options: CoordinatorOptions?, animated: Bool) {
        navigationController.popToRootViewController(animated: animated)
        pushStoredScreen(from: options)
    }

    /// What `pushSettings` takes to come back to Settings > Appearance, where the theme and the
    /// language change and the interface is rebuilt.
    static var appearanceOptions: CoordinatorOptions {
        return [Options.ToShowKey: Options.Controller.appearance]
    }

    /// The same for Settings > Appearance > Your colours, which Apply makes again in the colours applied.
    static var yourColoursOptions: CoordinatorOptions {
        return [Options.ToShowKey: Options.Controller.yourColours]
    }

    /// The same for Settings > Appearance > Chat wallpaper, which Apply makes again on the wallpaper applied.
    static var chatWallpaperOptions: CoordinatorOptions {
        return [Options.ToShowKey: Options.Controller.chatWallpaper]
    }

    /// KHANDAQ (X-6): the same for Settings > Chats, where Text formatting and Colored names in groups make the app
    /// again, so every message is drawn in the new choice.
    static var chatsOptions: CoordinatorOptions {
        return [Options.ToShowKey: Options.Controller.chats]
    }

    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): Settings > Privacy, where Who sees that I'm online stands: the
    /// button of the empty filter Online while Nobody is chosen there.
    static var privacyOptions: CoordinatorOptions {
        return [Options.ToShowKey: Options.Controller.privacy]
    }
}

private extension SettingsTabCoordinator {
    func makeMainController() -> SettingsMainController {
        let controller = SettingsMainController(theme: theme, submanagerObjects: submanagerObjects,
                                                submanagerUser: toxManager.user)
        controller.delegate = self
        return controller
    }

    func makeAdvancedController() -> SettingsAdvancedController {
        let controller = SettingsAdvancedController(theme: theme)
        controller.delegate = self
        controller.sessionCoordinator = sessionCoordinator
        return controller
    }

    func pushStoredScreen(from options: CoordinatorOptions?) {
        guard let toShow = options?[Options.ToShowKey] as? Options.Controller else {
            return
        }
        // The screen under it has not loaded its view yet (the stack is built again after a change of
        // theme or language), so its own "chevron only" is not set when the back button is made.
        navigationController.topViewController?.navigationItem.backButtonDisplayMode = .minimal
        switch toShow {
            case .advancedSettings:
                navigationController.pushViewController(makeAdvancedController(), animated: false)
            case .appearance:
                navigationController.pushViewController(AirAppearanceController(), animated: false)
            case .yourColours:
                let appearance = AirAppearanceController()
                navigationController.pushViewController(appearance, animated: false)
                appearance.navigationItem.backButtonDisplayMode = .minimal
                navigationController.pushViewController(AirYourColoursController(), animated: false)
            case .chatWallpaper:
                let appearance = AirAppearanceController()
                navigationController.pushViewController(appearance, animated: false)
                appearance.navigationItem.backButtonDisplayMode = .minimal
                navigationController.pushViewController(AirChatWallpaperController(), animated: false)
            case .chats:
                navigationController.pushViewController(AirChatsController(submanagerObjects: submanagerObjects),
                                                         animated: false)
            case .privacy:
                navigationController.pushViewController(makePrivacyController(), animated: false)
        }
    }
}

extension SettingsTabCoordinator: SettingsMainControllerDelegate {
    func settingsMainControllerShowProfile(_ controller: SettingsMainController) {
        profileCoordinator.pushProfile(animated: true)
    }

    func settingsMainControllerShowNetworkState(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirNetworkController(theme: theme), animated: true)
    }

    func settingsMainControllerShowAppearance(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirAppearanceController(), animated: true)
    }

    func settingsMainControllerShowLanguage(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirLanguageController(), animated: true)
    }

    func settingsMainControllerShowNotifications(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirNotificationsController(), animated: true)
    }

    func settingsMainControllerShowSounds(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirSoundsController(), animated: true)
    }

    func settingsMainControllerShowChats(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirChatsController(submanagerObjects: submanagerObjects), animated: true)
    }

    func settingsMainControllerShowDataAndStorage(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirDataStorageController(), animated: true)
    }

    func settingsMainControllerShowCalls(_ controller: SettingsMainController) {
        navigationController.pushViewController(AirCallsController(), animated: true)
    }

    // KHANDAQ (redesign stage 3): Settings > Privacy > Blocked.
    func settingsMainControllerShowPrivacy(_ controller: SettingsMainController) {
        navigationController.pushViewController(makePrivacyController(), animated: true)
    }

    /// Settings > Privacy, with what its rows open and change.
    fileprivate func makePrivacyController() -> AirPrivacyController {
        let privacy = AirPrivacyController()
        privacy.onShowBlocked = { [weak self] in
            self?.navigationController.pushViewController(AirBlockedKeysController(), animated: true)
        }
        // KHANDAQ (GRP-09): Settings > Privacy > Hidden in groups.
        privacy.onShowHidden = { [weak self] in
            self?.navigationController.pushViewController(AirHiddenMembersController(submanagerObjects: self?.submanagerObjects),
                                                          animated: true)
        }
        privacy.onReadReceiptsChange = { [weak self] on in
            self?.toxManager?.chats.setSendsSeenReceipts(on)
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 10): the default timer, and Apply to chats.
        privacy.autoDeleteBook = toxManager?.chats.autoDelete
        privacy.onApplyAutoDelete = { [weak self, weak privacy] in
            guard let self = self, let manager = self.toxManager, let privacy = privacy else {
                return
            }
            AutoDeleteApply.present(manager: manager, from: privacy)
        }
        privacy.onShowLock = { [weak self] in
            guard let self = self else {
                return
            }
            let flow = AirLockSettingsFlow(theme: self.theme, objects: self.submanagerObjects,
                                           navigationController: self.navigationController)
            self.lockFlow = flow
            self.navigationController.pushViewController(flow.makeController(), animated: true)
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): objcTox keeps the choice with its mark and tells the
        // contacts and the groups online now; the screens open show presence the new way at once.
        privacy.onOnlineSeenChoose = { [weak self] setting in
            guard let user = self?.toxManager?.user else {
                return
            }
            user.onlineSeenBy = setting.rawValue
            OnlineSeenNow.update(from: user)
        }
        return privacy
    }

    func settingsMainControllerShowTransfer(_ controller: SettingsMainController) {
        let transfer = AirTransferController()
        transfer.onExport = { [weak self] screen in
            self?.exportProfile(from: screen)
        }
        transfer.onImport = { [weak self] screen in
            self?.importProfile(from: screen)
        }
        navigationController.pushViewController(transfer, animated: true)
    }

    func settingsMainControllerShowAdvancedSettings(_ controller: SettingsMainController) {
        navigationController.pushViewController(makeAdvancedController(), animated: true)
    }

    /// KHANDAQ (task 19C, SET-06): Help, with the questions and answers, as on Android and the desktop.
    func settingsMainControllerShowHelp(_ controller: SettingsMainController) {
        let help = AirHelpController()
        help.onShowFaq = { [weak self] in
            guard let self = self else {
                return
            }
            self.navigationController.pushViewController(FAQController(theme: self.theme), animated: true)
        }
        navigationController.pushViewController(help, animated: true)
    }

    func settingsMainControllerShowAboutScreen(_ controller: SettingsMainController) {
        let controller = SettingsAboutController(theme: theme)
        controller.delegate = self

        navigationController.pushViewController(controller, animated: true)
    }

    #if DEBUG
    func settingsMainControllerShowDebug(_ controller: SettingsMainController) {
        let debug = AirDebugController(theme: theme)
        debug.sessionCoordinator = sessionCoordinator
        navigationController.pushViewController(debug, animated: true)
    }
    #endif
}

private extension SettingsTabCoordinator {
    /// KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 8, W1 to W4): the encrypted backup first, the .tox file under it.
    func exportProfile(from controller: UIViewController) {
        // KHANDAQ (task 18, S2): the second space's file is not exported (OpenSpace.offersProfileActions).
        guard OpenSpace.offersProfileActions else {
            return
        }
        let sheet = UIAlertController(title: String(localized: "export_profile"),
                                      message: String(localized: "air_backup_export_line"), preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: String(localized: "air_backup_make"), style: .default) { [weak self] _ in
            self?.showBackupSheet()
        })
        sheet.addAction(UIAlertAction(title: String(localized: "air_backup_export_tox"), style: .default) { [weak self] _ in
            self?.exportToxFile(from: controller)
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        AirConfirm.place(sheet, at: controller.view)
        navigationController.present(sheet, animated: true, completion: nil)
    }

    /// The sheet of a backup (W5 to W13). A profile without a password can make one: the backup's password protects
    /// the save it carries (10.3).
    func showBackupSheet() {
        guard let manager = toxManager else {
            return
        }
        let sizes = ProfileBackupExport.gather(manager: manager, choice: ProfileBackupExport.Choice(includeFiles: true,
                                                                                                     includePhotos: true))
        let photos = (sizes?.chatPhotos.values.reduce(Int64(0)) { $0 + ProfileBackupRestore.fileSize($1) } ?? 0)
            + (AirAppearanceExport.photo()?.bytes ?? 0)
        let page = AirBackupController(filesBytes: sizes?.filesBytes ?? 0, photosBytes: photos)
        page.onMake = { [weak self, weak page] password, choice in
            guard let page = page else {
                return
            }
            self?.makeBackup(password: password, choice: choice, page: page)
        }
        navigationController.pushViewController(page, animated: true)
    }

    /// Writes the backup into the app's temporary folder off the main thread, then asks where to keep it; the temporary
    /// file goes either way. Nothing of a backup that did not finish stays anywhere.
    func makeBackup(password: String, choice: ProfileBackupExport.Choice, page: AirBackupController) {
        guard let manager = toxManager, let snapshot = ProfileBackupExport.gather(manager: manager, choice: choice) else {
            page.showFailure(String(localized: "air_backup_not_written"))
            return
        }
        let url = URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
            .appendingPathComponent(ProfileBackupExport.fileName(Date()))
        page.setBusy(true)
        DispatchQueue.global(qos: .userInitiated).async { [weak self, weak page] in
            var failure: String?
            do {
                try? FileManager.default.removeItem(at: url)
                guard FileManager.default.createFile(atPath: url.path, contents: nil),
                      let handle = FileHandle(forWritingAtPath: url.path) else {
                    throw ProfileBackup.Refusal(.notWritten, "create")
                }
                defer {
                    try? handle.close()
                }
                _ = try ProfileBackupExport.write(snapshot, choice: choice, to: ProfileBackup.FileSink(handle),
                                                  password: password)
            }
            catch {
                try? FileManager.default.removeItem(at: url)
                let code = (error as NSError).code
                let full = code == NSFileWriteOutOfSpaceError || code == Int(ENOSPC)
                    || ProfileBackupRestore.spaceRefusal(need: snapshot.filesBytes, at: url.deletingLastPathComponent()) != nil
                failure = String(localized: full ? "air_backup_no_space" : "air_backup_not_written")
            }
            DispatchQueue.main.async {
                guard let page = page else {
                    try? FileManager.default.removeItem(at: url)
                    return
                }
                if let failure = failure {
                    page.showFailure(failure)
                    return
                }
                page.setBusy(false)
                self?.chooseBackupPlace(url, page: page)
            }
        }
    }

    func chooseBackupPlace(_ url: URL, page: AirBackupController) {
        #if DEBUG
        // KHANDAQ (PRF-02): the walk of a backup in the simulator names the place (-kq-backup-export <path>), as the
        // picker would.
        if let path = UserDefaults.standard.string(forKey: "kq-backup-export") {
            let place = URL(fileURLWithPath: path)
            try? FileManager.default.removeItem(at: place)
            let saved = (try? FileManager.default.copyItem(at: url, to: place)) != nil
            try? FileManager.default.removeItem(at: url)
            if saved {
                backupKept(page: page)
            }
            return
        }
        #endif
        let picker = UIDocumentPickerViewController(forExporting: [url], asCopy: true)
        let delegate = AirBackupPlaceDelegate(url: url) { [weak self, weak page] saved in
            try? FileManager.default.removeItem(at: url)
            self?.backupPlace = nil
            if saved, let page = page {
                self?.backupKept(page: page)
            }
        }
        backupPlace = delegate
        picker.delegate = delegate
        navigationController.present(picker, animated: true, completion: nil)
    }

    /// Back to Export profile's page, where W15 says the backup is made.
    func backupKept(page: AirBackupController) {
        let stack = navigationController.viewControllers
        if let index = stack.firstIndex(of: page), index > 0 {
            navigationController.popToViewController(stack[index - 1], animated: true)
        }
        AirToast.show(String(localized: "air_backup_created"), in: navigationController.view)
    }

    func exportToxFile(from controller: UIViewController) {
        // The file of a profile without a password opens only with the key of this iPhone: elsewhere
        // it is of no use. Said first, with the way out (stage 4).
        guard !ProfileDeviceKey.activeProfileHasKey else {
            let sheet = AirConfirm.sheet(title: String(localized: "air_export_needs_password_title"),
                                         message: String(localized: "air_export_needs_password_message"),
                                         verb: String(localized: "air_password_set_action"),
                                         style: .default,
                                         source: controller.view) { [weak self] in
                self?.presentSetPassword()
            }
            navigationController.present(sheet, animated: true, completion: nil)
            return
        }
        do {
            let path = try toxManager.exportToxSaveFile()
            let name = UserDefaultsManager().lastActiveProfile ?? "profile"

            documentInteractionController = UIDocumentInteractionController(url: URL(fileURLWithPath: path))
            documentInteractionController!.delegate = self
            documentInteractionController!.name = "\(name).tox"
            documentInteractionController!.presentOptionsMenu(
                from: controller.view.frame,
                in: controller.view,
                animated: true
            )
        }
        catch let error as NSError {
            handleErrorWithType(.exportProfile, error: error)
        }
    }

    /// Asks first: importing logs out of this profile, which then waits for its password. From below,
    /// with the verb on the button (E21).
    func importProfile(from controller: UIViewController) {
        let message = ProfileDeviceKey.activeProfileHasKey ? "air_settings_import_message_device" : "air_settings_import_message"
        let sheet = AirConfirm.sheet(title: String(localized: "import_profile"),
                                     message: String(localized: message),
                                     verb: String(localized: "air_settings_import_action"),
                                     style: .default,
                                     source: controller.view) { [weak self] in
            self?.presentToxProfileImportPicker()
        }
        navigationController.present(sheet, animated: true, completion: nil)
    }
}

extension SettingsTabCoordinator: UIDocumentInteractionControllerDelegate {
    func documentInteractionControllerViewControllerForPreview(_ controller: UIDocumentInteractionController) -> UIViewController {
        return navigationController
    }

    func documentInteractionControllerViewForPreview(_ controller: UIDocumentInteractionController) -> UIView? {
        return navigationController.view
    }

    func documentInteractionControllerRectForPreview(_ controller: UIDocumentInteractionController) -> CGRect {
        return navigationController.view.frame
    }
}

extension SettingsTabCoordinator: UIDocumentPickerDelegate {
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else {
            return
        }

        guard url.isProfileURL() else {
            let alert = UIAlertController(
                title: nil,
                message: String(localized: "settings_import_profile_invalid_file"),
                preferredStyle: .alert
            )
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default, handler: nil))
            navigationController.present(alert, animated: true, completion: nil)
            return
        }

        // KHANDAQ (PRF-02): the profile it came from says its ID, so a backup of it is told apart (W24).
        if let name = UserDefaultsManager().lastActiveProfile, let manager = toxManager {
            ProfileBackupRestore.origin = (name, String(manager.user.userAddress.prefix(64)).uppercased())
        }
        sessionCoordinator?.logout(importToxProfileFromURL: url)
    }
}

/// KHANDAQ (PRF-02): says whether the backup was kept where the person chose, or not.
final class AirBackupPlaceDelegate: NSObject, UIDocumentPickerDelegate {
    private let url: URL
    private let done: (Bool) -> Void

    init(url: URL, done: @escaping (Bool) -> Void) {
        self.url = url
        self.done = done
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        done(!urls.isEmpty)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        done(false)
    }
}

extension SettingsTabCoordinator: SettingsAboutControllerDelegate {
    func settingsAboutControllerShowAcknowledgements(_ controller: SettingsAboutController) {
        let controller = TextViewController(
                resourceName: "antidote-acknowledgements",
                backgroundColor: theme.colorForType(.NormalBackground),
                titleColor: theme.colorForType(.NormalText),
                textColor: theme.colorForType(.NormalText))
        controller.title = String(localized: "settings_acknowledgements")

        navigationController.pushViewController(controller, animated: true)
    }
}

extension SettingsTabCoordinator: SettingsAdvancedControllerDelegate {
    func settingsAdvancedControllerToxOptionsChanged(_ controller: SettingsAdvancedController) {
        delegate?.settingsTabCoordinatorRecreateCoordinatorsStack(self, options: [
            Options.ToShowKey: Options.Controller.advancedSettings
        ])
    }
}

extension SettingsTabCoordinator: ChangePasswordControllerDelegate {
    func changePasswordControllerDidFinishPresenting(_ controller: ChangePasswordController) {
        navigationController.dismiss(animated: true, completion: nil)
    }
}

private extension SettingsTabCoordinator {
    func presentSetPassword() {
        let controller = ChangePasswordController(theme: theme, toxManager: toxManager)
        controller.delegate = self
        navigationController.present(KhandaqNavigationController(rootViewController: controller), animated: true, completion: nil)
    }

    func presentToxProfileImportPicker() {
        let picker = UIDocumentPickerViewController(documentTypes: [String(kUTTypeData)], in: .import)
        picker.delegate = self
        navigationController.present(picker, animated: true, completion: nil)
    }
}
