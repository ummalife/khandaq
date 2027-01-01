// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import UniformTypeIdentifiers

protocol LoginCoordinatorDelegate: class {
    /// `options` start the session: first launch ends in the command line.
    func loginCoordinatorDidLogin(_ coordinator: LoginCoordinator, manager: OCTManager, password: String, options: CoordinatorOptions?)
}

/// Everything before a profile is open (redesign stage 4, E19 and E20): first launch in three steps,
/// sign-in, and moving a profile in from a file (Files, the share sheet, or Settings after logging out).
class LoginCoordinator: NSObject {
    weak var delegate: LoginCoordinatorDelegate?

    fileprivate let window: UIWindow
    fileprivate let theme: Theme
    fileprivate let navigationController: UINavigationController

    /// A profile made on first launch, open while its ID shows on the last step.
    fileprivate var created: (manager: OCTManager, password: String)?
    /// The file being moved in.
    fileprivate var importing: ImportedFile?
    /// The page the import started from: another file starts over from there.
    fileprivate weak var importOrigin: UIViewController?
    /// The copy the app was handed for the import, and the first of the pages about it. KHANDAQ (21.12.2026): once they
    /// are left, or the file is no profile, it goes: a profile that was not moved in stayed on the device.
    fileprivate var handedCopy: URL?
    fileprivate weak var firstImportPage: UIViewController?
    /// Whether that page has come onto the screen.
    fileprivate var importIsShown = false

    /// A profile save is a few kilobytes, a large one a few megabytes: anything bigger is not one.
    fileprivate static let maxImportBytes = 16 * 1024 * 1024

    init(theme: Theme, window: UIWindow) {
        self.window = window
        self.theme = theme

        switch InterfaceIdiom.current() {
            case .iPhone:
                self.navigationController = PortraitNavigationController(navigationBarClass: nil, toolbarClass: nil)
            case .iPad:
                self.navigationController = KhandaqNavigationController(navigationBarClass: nil, toolbarClass: nil)
        }

        super.init()

        let appearance = UINavigationBarAppearance()
        appearance.configureWithTransparentBackground()
        appearance.backgroundColor = KQColor.bg
        appearance.shadowColor = .clear
        let bar = navigationController.navigationBar
        bar.standardAppearance = appearance
        bar.scrollEdgeAppearance = appearance
        bar.compactAppearance = appearance
        bar.tintColor = KQColor.ink
        navigationController.delegate = self
    }
}

private struct ImportedFile {
    let url: URL
    let data: Data
    let fileName: String
    let encrypted: Bool
    var password: String?
    var preview: ProfileFilePreview?
}

private enum ProfileOpenResult {
    case opened(OCTManager)
    case failed(ProfileOpenFailure)
}

// MARK: TopCoordinatorProtocol
extension LoginCoordinator: TopCoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
        navigationController.setViewControllers([makeRootController()], animated: false)
        window.rootViewController = navigationController
    }

    func handleLocalNotification(_ notification: UILocalNotification) {
        // nop
    }

    func handleNotificationUserInfo(_ userInfo: [AnyHashable: Any]) {
        // nop: not logged in
    }

    /// A profile file opened in Khandaq from the share sheet, or chosen in Settings before logging out.
    func handleInboxURL(_ url: URL) {
        guard url.isProfileURL() else {
            // KHANDAQ (21.12.2026): there is no chat to send another file to.
            OpenedFileCopies.remove(url)
            return
        }
        importOrigin = navigationController.viewControllers.first
        beginImport(url)
    }
}

// MARK: - First launch
private extension LoginCoordinator {
    func makeRootController() -> UIViewController {
        let profiles = signInProfiles()
        guard !profiles.isEmpty else {
            return makeNameController()
        }
        let last = UserDefaultsManager().lastActiveProfile
        let selected = profiles.firstIndex { $0.name == last } ?? 0
        return makeSignInController(profiles: profiles, selected: selected)
    }

    func makeNameController() -> AirFirstNameController {
        let controller = AirFirstNameController()
        controller.onNext = { [weak self] name, photo in
            self?.showPasswordStep(name: name, photo: photo)
        }
        controller.onMoveProfile = { [weak self, weak controller] in
            self?.pickProfileFile(from: controller)
        }
        // KHANDAQ (redesign v2, C01 `start`): an invitation pasted on the first page waits in the router while there is
        // no profile, and opens once the profile is made and open: the path the ID page took.
        controller.onInvitation = { link in
            KhandaqLinkRouter.shared.receive(link)
        }
        return controller
    }

    func showPasswordStep(name: String, photo: Data?) {
        let controller = AirPasswordChoiceController(step: 2, mainTitle: String(localized: "air_first_create"))
        controller.onChoose = { [weak self, weak controller] choice in
            guard let self = self, let controller = controller else {
                return
            }
            self.createProfile(name: name, photo: photo, choice: choice, page: controller)
        }
        navigationController.pushViewController(controller, animated: true)
    }

    /// Makes the profile, opens it and shows its ID. A profile that did not open is removed again: it
    /// was new and empty, nothing is lost. The photo chosen on the first page becomes its avatar.
    func createProfile(name: String, photo: Data?, choice: AirPasswordChoiceController.Choice, page: AirPasswordChoiceController) {
        page.setBusy(String(localized: "air_first_creating"))
        let profiles = ProfileManager()
        let folder = ProfileFolderName.make(from: name, existing: profiles.allProfileNames, fallback: String(localized: "air_first_default_folder"))
        do {
            try profiles.createProfileWithName(folder)
        }
        catch let error as NSError {
            page.showFailure(String(localized: "air_first_create_failed"), details: ErrorAlert.details(of: error))
            return
        }
        let path = profiles.pathForProfileWithName(folder)
        let secret: String
        switch choice {
            case .password(let password):
                secret = password
            case .deviceKey:
                guard let key = ProfileDeviceKey.create(profilePath: path) else {
                    try? ProfileManager().deleteProfileWithName(folder)
                    page.showFailure(String(localized: "air_first_keychain_failed"), details: nil)
                    return
                }
                secret = key
        }

        open(folder, secret: secret) { [weak self, weak page] result in
            guard let self = self else {
                return
            }
            switch result {
                case .opened(let manager):
                    AirFirstNameController.keep(name: name, photo: photo, in: manager.user)
                    ThemeAppearance.startNewProfile(manager.objects)
                    // Kept at once: if the app is closed on the last step, the profile opens by itself.
                    UserDefaultsManager().lastActiveProfile = folder
                    KeychainManager().toxPasswordForActiveAccount = secret
                    self.created = (manager, secret)
                    self.showIdStep(address: manager.user.userAddress, name: name)
                case .failed(let failure):
                    try? ProfileManager().deleteProfileWithName(folder)
                    page?.showFailure(failure.text, details: failure.details, said: failure.said)
            }
        }
    }

    func showIdStep(address: String, name: String) {
        // KHANDAQ (links, task 11): the QR code and Share hold the profile's link. KHANDAQ (redesign v2, C01): the
        // invitation is pasted on the first page now; it waits in the router and opens its card once the profile is up.
        let controller = AirIdReadyController(address: address, link: KhandaqLink.ownLink(address: address, name: name), name: name)
        controller.onAddFirstPerson = { [weak self] in
            // An invitation pasted on the first page opens its card: no keyboard on the command line under it.
            self?.finishFirstLaunch(focusCommandLine: KhandaqLinkRouter.shared.store.pending == nil)
        }
        // KHANDAQ (redesign v2, C01): Done in the bar goes in as an invitation does, without the command line's keyboard.
        controller.onDone = { [weak self] in
            self?.finishFirstLaunch(focusCommandLine: false)
        }
        navigationController.setViewControllers([controller], animated: true)
    }

    func finishFirstLaunch(focusCommandLine: Bool = true) {
        guard let created = created else {
            return
        }
        self.created = nil
        delegate?.loginCoordinatorDidLogin(self,
                                           manager: created.manager,
                                           password: created.password,
                                           options: [ActiveSessionCoordinator.focusCommandLineKey: focusCommandLine])
    }
}

// MARK: - Sign-in
private extension LoginCoordinator {
    func signInProfiles() -> [AirSignInProfile] {
        let profiles = ProfileManager()
        return profiles.allProfileNames.map { name in
            let path = profiles.pathForProfileWithName(name)
            let encrypted = OCTManagerConfiguration.configurationWithBaseDirectory(path).map { ProfileOpening.isEncrypted($0) } ?? false
            let key = ProfileDeviceKey.lookup(profilePath: path)
            return AirSignInProfile(name: name, needsPassword: encrypted && key == nil, keyMissing: encrypted && key == .missing)
        }
    }

    func makeSignInController(profiles: [AirSignInProfile], selected: Int) -> AirSignInController {
        let controller = AirSignInController(profiles: profiles, selected: selected)
        controller.onSignIn = { [weak self, weak controller] profile, password in
            guard let controller = controller else {
                return
            }
            self?.signIn(profile, password: password, page: controller)
        }
        controller.onCreateProfile = { [weak self] in
            guard let self = self else {
                return
            }
            self.navigationController.pushViewController(self.makeNameController(), animated: true)
        }
        controller.onMoveProfile = { [weak self, weak controller] in
            self?.pickProfileFile(from: controller)
        }
        controller.onDeleteProfile = { [weak self] profile in
            self?.deleteProfile(profile.name)
        }
        return controller
    }

    func signIn(_ profile: AirSignInProfile, password: String?, page: AirSignInController) {
        let path = ProfileManager().pathForProfileWithName(profile.name)
        let secret: String
        if let password = password {
            secret = password
        }
        else if let key = ProfileDeviceKey.lookup(profilePath: path) {
            switch key {
                case .found(let value):
                    secret = value
                case .missing:
                    // Made without a password on another iPhone, or the keychain was reset: no try opens
                    // it here, so the page says so and offers the ways on (stage 5).
                    page.showKeyMissing()
                    return
                case .unavailable:
                    // The keychain cannot be read before the first unlock after a restart.
                    page.showFailure(.noAccess(details: "\(ProfileOpening.errorDomain) 4"))
                    return
            }
        }
        else {
            // A file that is not encrypted yet (an old profile): it gets a password or a key first.
            choosePasswordForUnencrypted(profile.name)
            return
        }

        page.setBusy(true)
        open(profile.name, secret: secret) { [weak self, weak page] result in
            switch result {
                case .opened(let manager):
                    if password != nil {
                        // KHANDAQ (DESIGN-spaces.md 13.1): the password typed, once it opened the profile, answered
                        // the app leaving the screen before it, and stands for the PIN of the lock.
                        PinAuthorizationCoordinator.answeredBeforeSession()
                    }
                    else {
                        // KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.1): a profile opened by its key
                        // on this phone, after Log out or at a start, answers nothing: its session, which starts
                        // without asking, puts the lock up first whatever the interval, as a start of the app does.
                        PinAuthorizationCoordinator.owedLock = .longAgo
                    }
                    self?.enter(manager, profile: profile.name, password: secret)
                case .failed(.wrongPassword) where password == nil:
                    // A key from this keychain that does not fit the profile is no key for it either.
                    page?.showKeyMissing()
                case .failed(let failure):
                    page?.showFailure(failure)
                    self?.showKeepNewer(failure, over: page)
            }
        }
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md, D1): a profile a newer version wrote: its screen over the page, whose words under
    /// the field stay when it goes.
    func showKeepNewer(_ failure: ProfileOpenFailure, over page: UIViewController?) {
        guard case .newerThanApp = failure, let page = page else {
            return
        }
        AirKeepNewerController.present(over: page)
    }

    func choosePasswordForUnencrypted(_ name: String) {
        let controller = AirPasswordChoiceController(step: nil, mainTitle: String(localized: "air_signin_go"))
        controller.onChoose = { [weak self, weak controller] choice in
            guard let self = self, let controller = controller else {
                return
            }
            let path = ProfileManager().pathForProfileWithName(name)
            let secret: String
            switch choice {
                case .password(let password):
                    secret = password
                case .deviceKey:
                    guard let key = ProfileDeviceKey.create(profilePath: path) else {
                        controller.showFailure(String(localized: "air_first_keychain_failed"), details: nil)
                        return
                    }
                    secret = key
            }
            controller.setBusy(String(localized: "air_signin_opening"))
            self.open(name, secret: secret) { [weak self, weak controller] result in
                switch result {
                    case .opened(let manager):
                        self?.enter(manager, profile: name, password: secret)
                    case .failed(let failure):
                        if case .deviceKey = choice {
                            ProfileDeviceKey.remove(profilePath: path)
                        }
                        controller?.showFailure(failure.text, details: failure.details, said: failure.said)
                        self?.showKeepNewer(failure, over: controller)
                }
            }
        }
        navigationController.pushViewController(controller, animated: true)
    }

    func deleteProfile(_ name: String) {
        do {
            try ProfileManager().deleteProfileWithName(name)
        }
        catch let error as NSError {
            handleErrorWithType(.deleteProfile, error: error)
            return
        }
        // KHANDAQ (0.2.64): the push previews go with the profile (its contacts' keys stop opening anything here).
        // Another profile's contacts get new keys the next time they connect.
        OCTPushPreview.resetAll()
        let userDefaults = UserDefaultsManager()
        if userDefaults.lastActiveProfile == name {
            userDefaults.lastActiveProfile = nil
            KeychainManager().deleteActiveAccountData()
        }
        navigationController.setViewControllers([makeRootController()], animated: false)
    }

    /// Hands the open profile to the app: the session starts and the screen opens into Air.
    func enter(_ manager: OCTManager, profile: String, password: String, options: CoordinatorOptions? = nil) {
        UserDefaultsManager().lastActiveProfile = profile
        // KHANDAQ (#15): profiles made without a name published "Khandaq" as their name in groups and
        // showed "(null)" in invitations. Seed it from the profile's name once.
        // KHANDAQ (names, docs/NAMES.md §3.4): the folder's name, cleaned, and only when that leaves a valid name.
        if (manager.user.userName() ?? "").isEmpty, let name = OwnNameCheck.implicitName(fromProfile: profile) {
            _ = try? manager.user.setUserName(name)
        }
        delegate?.loginCoordinatorDidLogin(self, manager: manager, password: password, options: options)
    }

    /// Opens a profile with its password or key. What objcTox would get wrong is checked first: a save
    /// it cannot read, and a history key left without a history by an earlier wrong password.
    func open(_ profile: String, secret: String, completion: @escaping (ProfileOpenResult) -> Void) {
        let path = ProfileManager().pathForProfileWithName(profile)
        guard let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(path) else {
            completion(.failed(.noAccess(details: "\(ProfileOpening.errorDomain) 5")))
            return
        }
        if let failure = ProfileOpening.unreadableFile(configuration) {
            completion(.failed(failure))
            return
        }
        ProfileOpening.removeKeyWithoutHistory(configuration)
        let historyExisted = ProfileOpening.historyExists(configuration)
        let saveData = ProfileOpening.saveData(configuration)

        ToxFactory.createToxWithConfiguration(configuration, encryptPassword: secret, successBlock: { manager in
            completion(.opened(manager))
        }, failureBlock: { error in
            log("LoginCoordinator: the profile did not open, \(ErrorAlert.details(of: error as NSError))")
            // Telling a wrong password from a damaged key may run scrypt: not on the main thread.
            DispatchQueue.global(qos: .userInitiated).async {
                let failure = ProfileOpenFailure.from(error as NSError, saveData: saveData, password: secret, historyExisted: historyExisted)
                DispatchQueue.main.async {
                    completion(.failed(failure))
                }
            }
        })
    }
}

// MARK: - Moving a profile in
private extension LoginCoordinator {
    func pickProfileFile(from page: UIViewController?) {
        importOrigin = page ?? navigationController.viewControllers.first
        #if DEBUG
        if let url = AirDemoImportFile.makeIfAsked() {
            beginImport(url)
            return
        }
        // KHANDAQ (PRF-02): the walk of a restore in the simulator hands over its backup (-kq-backup-import <path>), as
        // the picker hands over a copy.
        if let path = UserDefaults.standard.string(forKey: "kq-backup-import") {
            let copy = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent((path as NSString).lastPathComponent)
            try? FileManager.default.removeItem(at: copy)
            if (try? FileManager.default.copyItem(at: URL(fileURLWithPath: path), to: copy)) != nil {
                beginImport(copy)
                return
            }
        }
        #endif
        // A copy: the file in Files stays as it is, the copy is the app's to remove.
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [UTType.data], asCopy: true)
        picker.delegate = self
        navigationController.present(picker, animated: true, completion: nil)
    }

    func beginImport(_ url: URL) {
        if url != handedCopy {
            dropHandedCopy()
        }
        handedCopy = url
        // KHANDAQ (PRF-02): a backup is told by its first bytes, whatever its size or name.
        if url.isBackupURL() {
            beginRestore(url)
            return
        }
        let fileName = url.lastPathComponent
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        guard size <= LoginCoordinator.maxImportBytes else {
            showImportProblem(String(localized: "air_import_not_profile"), details: nil)
            return
        }
        guard let data = try? Data(contentsOf: url) else {
            showImportProblem(String(localized: "air_signin_no_access"), details: "\(ProfileOpening.errorDomain) 6")
            return
        }
        let encrypted = ProfileFileReader.isEncrypted(data)
        importing = ImportedFile(url: url, data: data, fileName: fileName, encrypted: encrypted, password: nil, preview: nil)

        guard encrypted else {
            switch ProfileFileReader.read(data, password: nil) {
                case .preview(let preview):
                    importing?.preview = preview
                    showImportPreview(preview, first: true)
                case .failure:
                    showImportProblem(String(localized: "air_import_not_profile"), details: nil)
            }
            return
        }
        let page = AirImportPasswordController(fileName: fileName)
        page.onRead = { [weak self, weak page] password in
            guard let page = page else {
                return
            }
            self?.readImport(password: password, page: page)
        }
        page.onOtherFile = { [weak self] in
            self?.pickProfileFile(from: self?.importOrigin)
        }
        showFirstImportPage(page)
    }

    /// The first page of an import stands right after the page it started from.
    func showFirstImportPage(_ page: UIViewController) {
        var stack = navigationController.viewControllers
        if let origin = importOrigin, let index = stack.firstIndex(of: origin) {
            stack = Array(stack.prefix(through: index))
        }
        firstImportPage = page
        importIsShown = false
        navigationController.setViewControllers(stack + [page], animated: true)
    }

    func readImport(password: String, page: AirImportPasswordController) {
        guard let file = importing else {
            return
        }
        page.setBusy(true)
        DispatchQueue.global(qos: .userInitiated).async { [weak self, weak page] in
            let outcome = ProfileFileReader.read(file.data, password: password)
            DispatchQueue.main.async {
                switch outcome {
                    case .preview(let preview):
                        page?.setBusy(false)
                        self?.importing?.password = password
                        self?.importing?.preview = preview
                        self?.showImportPreview(preview, first: false)
                    case .failure(let failure):
                        page?.showFailure(failure)
                }
            }
        }
    }

    func showImportPreview(_ preview: ProfileFilePreview, first: Bool) {
        let choiceFollows = importing?.encrypted == false
        let page = AirImportPreviewController(preview: preview,
                                              mainTitle: String(localized: choiceFollows ? "air_first_next" : "air_import_confirm"))
        page.onConfirm = { [weak self, weak page] in
            guard let page = page else {
                return
            }
            self?.confirmImport(page)
        }
        page.onOtherFile = { [weak self] in
            self?.pickProfileFile(from: self?.importOrigin)
        }
        if first {
            showFirstImportPage(page)
        }
        else {
            navigationController.pushViewController(page, animated: true)
        }
    }

    func showImportProblem(_ problem: String, details: String?) {
        importing = nil
        dropHandedCopy()
        let page = AirImportProblemController(problem: problem, details: details)
        page.onOtherFile = { [weak self] in
            self?.pickProfileFile(from: self?.importOrigin)
        }
        showFirstImportPage(page)
    }

    func confirmImport(_ page: AirImportPreviewController) {
        guard let file = importing else {
            return
        }
        if file.encrypted, let password = file.password {
            moveIn(file, choice: .password(password), busy: { [weak page] busy in
                page?.setBusy(busy)
            }, fail: { [weak page] failure in
                page?.showFailure(failure)
            })
            return
        }
        // A file without a password gets one, or the key of this iPhone, before it is moved in.
        let choice = AirPasswordChoiceController(step: nil, mainTitle: String(localized: "air_import_confirm"))
        choice.onChoose = { [weak self, weak choice] answer in
            self?.moveIn(file, choice: answer, busy: { busy in
                choice?.setBusy(busy ? String(localized: "air_import_moving") : nil)
            }, fail: { failure in
                choice?.showFailure(failure.text, details: failure.details, said: failure.said)
            })
        }
        navigationController.pushViewController(choice, animated: true)
    }

    /// Makes the profile's folder (with its key first, when it has no password), writes the save into
    /// it and opens it. If it does not open, the folder goes again and the file stays where it was, so
    /// trying again is the same as the first time.
    func moveIn(_ file: ImportedFile,
                choice: AirPasswordChoiceController.Choice,
                busy: @escaping (Bool) -> Void,
                fail: @escaping (ProfileOpenFailure) -> Void) {
        guard let preview = file.preview else {
            return
        }
        busy(true)
        let profiles = ProfileManager()
        let fallback = (file.fileName as NSString).deletingPathExtension
        let folder = ProfileFolderName.make(from: preview.name, existing: profiles.allProfileNames, fallback: fallback)
        let failed: (ProfileOpenFailure) -> Void = { failure in
            try? ProfileManager().deleteProfileWithName(folder)
            fail(failure)
        }
        do {
            try profiles.createProfileWithName(folder)
        }
        catch let error as NSError {
            fail(.other(title: String(localized: "air_import_failed_title"), message: nil, details: ErrorAlert.details(of: error)))
            return
        }
        let path = profiles.pathForProfileWithName(folder)
        let secret: String
        switch choice {
            case .password(let password):
                secret = password
            case .deviceKey:
                guard let key = ProfileDeviceKey.create(profilePath: path) else {
                    failed(.other(title: String(localized: "air_first_keychain_failed"), message: nil, details: "\(ProfileOpening.errorDomain) 7"))
                    return
                }
                secret = key
        }
        guard let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(path) else {
            failed(.noAccess(details: "\(ProfileOpening.errorDomain) 5"))
            return
        }
        do {
            try file.data.write(to: URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile), options: .atomic)
        }
        catch let error as NSError {
            failed(.noAccess(details: ErrorAlert.details(of: error)))
            return
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rules 2 and 6): the profile's store is made as it opens, so
        // the folder keeps this moment until then; objcTox sets the mark `changed` from it before toxcore starts.
        if !OCTOnlineSeen.noteImport(in: path, at: Date()) {
            log("Import: the time of the import could not be noted; the setting of who sees the profile online stays unmarked")
        }

        open(folder, secret: secret) { [weak self] result in
            switch result {
                case .opened(let manager):
                    ThemeAppearance.startNewProfile(manager.objects)
                    OpenedFileCopies.remove(file.url)
                    self?.importing = nil
                    self?.enter(manager, profile: folder, password: secret)
                case .failed(let failure):
                    failed(failure)
            }
        }
    }
}

// MARK: - Restoring a backup (KHANDAQ PRF-02, docs/PROFILE-BACKUP.md sections 6 and 8)
private extension LoginCoordinator {
    /// A backup: refused by its first bytes when it is of version 1 or newer, else its password (W18 to W20).
    func beginRestore(_ url: URL) {
        importing = nil
        if let refusal = ProfileBackupRestore.refusalOfHead(ProfileBackupRestore.firstBytes(of: url)) {
            showImportProblem(LoginCoordinator.restoreText(of: refusal), details: refusal.code.rawValue)
            return
        }
        let page = AirImportPasswordController(fileName: url.lastPathComponent, backup: true)
        page.onRead = { [weak self, weak page] password in
            guard let page = page else {
                return
            }
            self?.readBackup(url, password: password, page: page)
        }
        page.onOtherFile = { [weak self] in
            self?.pickProfileFile(from: self?.importOrigin)
        }
        showFirstImportPage(page)
    }

    /// The password and what the backup holds, off the main thread (Argon2id), and whether its profile is here.
    func readBackup(_ url: URL, password: String, page: AirImportPasswordController) {
        page.setBusy(true)
        DispatchQueue.global(qos: .userInitiated).async { [weak self, weak page] in
            let outcome: Result<(ProfileBackupRestore.Summary, String?), ProfileBackup.Refusal>
            do {
                let summary = try ProfileBackupRestore.openBackup(url, password: password)
                outcome = .success((summary, ProfileBackupRestore.folderOfProfile(withKey: summary.publicKey)))
            }
            catch let refusal as ProfileBackup.Refusal {
                outcome = .failure(refusal)
            }
            catch {
                outcome = .failure(ProfileBackup.Refusal(.notWritten, "\(error)"))
            }
            DispatchQueue.main.async {
                switch outcome {
                    case .success(let (summary, here)):
                        page?.setBusy(false)
                        self?.showRestoreSummary(url, password: password, summary: summary, here: here)
                    case .failure(let refusal):
                        if refusal.code == .wrongPassword {
                            page?.showFailure(.wrongPassword)
                        } else {
                            page?.showRefusal(LoginCoordinator.restoreText(of: refusal), code: refusal.code.rawValue)
                        }
                }
            }
        }
    }

    /// What the backup holds (W21, W22), or that its profile is here already (W24, Replace).
    func showRestoreSummary(_ url: URL, password: String, summary: ProfileBackupRestore.Summary, here: String?) {
        var body = ProfileBackupRestore.summaryLine(summary)
        body += " " + String(localized: here == nil ? "air_restore_beside" : "air_restore_same_id")
        let page = AirImportPreviewController(preview: ProfileFilePreview(name: summary.selfName, address: summary.address),
                                              mainTitle: String(localized: here == nil ? "air_restore_verb" : "air_restore_replace"),
                                              title: String(localized: "air_restore_question"), body: body)
        page.onConfirm = { [weak self] in
            self?.showRestoreChoice(url, password: password, summary: summary, here: here)
        }
        page.onOtherFile = { [weak self] in
            self?.pickProfileFile(from: self?.importOrigin)
        }
        navigationController.pushViewController(page, animated: true)
    }

    /// The restored profile's own password, or this iPhone's key; never the backup's (6.6).
    func showRestoreChoice(_ url: URL, password: String, summary: ProfileBackupRestore.Summary, here: String?) {
        let choice = AirPasswordChoiceController(step: nil, mainTitle: String(localized: "air_restore_verb"))
        choice.onChoose = { [weak self, weak choice] answer in
            guard let choice = choice else {
                return
            }
            self?.runRestore(url, password: password, summary: summary, here: here, answer: answer, page: choice)
        }
        navigationController.pushViewController(choice, animated: true)
    }

    func runRestore(_ url: URL, password: String, summary: ProfileBackupRestore.Summary, here: String?,
                    answer: AirPasswordChoiceController.Choice, page: AirPasswordChoiceController) {
        let profiles = ProfileManager()
        let folder = here ?? ProfileFolderName.make(from: summary.selfName, existing: profiles.allProfileNames,
                                                    fallback: (url.lastPathComponent as NSString).deletingPathExtension)
        let secret: ProfileBackupRestore.Secret
        switch answer {
            case .password(let typed):
                secret = .password(typed)
            case .deviceKey:
                secret = .deviceKey
        }
        let request = ProfileBackupRestore.Request(url: url, backupPassword: password, folder: folder, secret: secret,
                                                   replace: here != nil)
        let screenLongest = Int(max(UIScreen.main.nativeBounds.width, UIScreen.main.nativeBounds.height))
        page.setBusy(String(localized: "air_restore_running"))
        DispatchQueue.global(qos: .userInitiated).async { [weak self, weak page] in
            let result: Result<ProfileBackupRestore.Outcome, ProfileBackup.Refusal>
            do {
                result = .success(try ProfileBackupRestore.restore(request, screenLongest: screenLongest))
            }
            catch let refusal as ProfileBackup.Refusal {
                result = .failure(refusal)
            }
            catch {
                result = .failure(ProfileBackup.Refusal(.notWritten, "\(error)"))
            }
            DispatchQueue.main.async {
                switch result {
                    case .failure(let refusal):
                        page?.showFailure(LoginCoordinator.restoreText(of: refusal), details: refusal.code.rawValue)
                    case .success(let outcome):
                        self?.openRestored(folder, url: url, outcome: outcome, page: page)
                }
            }
        }
    }

    func openRestored(_ folder: String, url: URL, outcome: ProfileBackupRestore.Outcome,
                      page: AirPasswordChoiceController?) {
        open(folder, secret: outcome.secret) { [weak self, weak page] result in
            switch result {
                case .opened(let manager):
                    OpenedFileCopies.remove(url)
                    self?.enter(manager, profile: folder, password: outcome.secret)
                    ProfileBackupRestore.announce(outcome)
                case .failed(let failure):
                    page?.showFailure(failure.text, details: failure.details, said: failure.said)
                    self?.showKeepNewer(failure, over: page)
            }
        }
    }

    /// The words of a refusal (section 9).
    static func restoreText(of refusal: ProfileBackup.Refusal) -> String {
        switch refusal.code {
            case .notBackup:
                return String(localized: "air_import_not_profile")
            case .androidV1:
                return String(localized: "air_restore_android_v1")
            case .newer:
                return String(localized: "air_restore_newer")
            case .wrongPassword:
                return String(localized: "air_signin_wrong_password")
            case .damaged:
                return String(localized: "air_restore_damaged")
            case .space:
                let parts = refusal.detail.split(separator: ":").compactMap { Int64($0) }
                let need = parts.first ?? 0
                let free = parts.count > 1 ? parts[1] : 0
                return String(localized: "air_restore_no_room_format", AirByteSize.text(need),
                              AirByteSize.text(free))
            case .cancelled, .notWritten:
                return String(localized: "air_import_failed_title")
        }
    }
}

private extension LoginCoordinator {
    /// The copy the app was handed (the share sheet's Inbox, the picker's copy, the walk's file) goes with nothing moved
    /// in from it.
    func dropHandedCopy() {
        if let copy = handedCopy {
            OpenedFileCopies.remove(copy)
        }
        handedCopy = nil
    }
}

// MARK: - UIDocumentPickerDelegate
extension LoginCoordinator: UIDocumentPickerDelegate {
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else {
            return
        }
        beginImport(url)
    }
}

// MARK: - UINavigationControllerDelegate
extension LoginCoordinator: UINavigationControllerDelegate {
    /// KHANDAQ (21.12.2026): back at the page the import started from, by its button or a swipe. A page shown before the
    /// first one of this import came is one it replaces.
    func navigationController(_ navigationController: UINavigationController, didShow viewController: UIViewController,
                              animated: Bool) {
        if let page = firstImportPage, navigationController.viewControllers.contains(page) {
            importIsShown = true
            return
        }
        guard importIsShown else {
            return
        }
        importIsShown = false
        importing = nil
        dropHandedCopy()
    }

    /// The pages slide in the direction of travel as every push does; with reduced motion they fade.
    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController,
                              to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        return UIAccessibilityIsReduceMotionEnabled() ? AirFadeTransition() : nil
    }
}

#if DEBUG
/// The UI tests cannot drive the Files picker. With UI_TESTING and DEMO_IMPORT_FILE the picker hands
/// over a real profile file made on the spot instead: a new Tox identity with a made-up name, sealed
/// with the test password, so the real reading of a file is what the walk sees.
enum AirDemoImportFile {
    static let password = "пароль1234"
    static let name = "Амина Юсупова"

    static func makeIfAsked() -> URL? {
        let arguments = ProcessInfo.processInfo.arguments
        guard arguments.contains("UI_TESTING"), arguments.contains("DEMO_IMPORT_FILE") else {
            return nil
        }
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        guard let tox = try? OCTTox(options: options, savedData: nil) else {
            return nil
        }
        try? tox.setNickname(name)
        guard let sealed = try? OCTToxEncryptSave.encryptData(tox.save(), withPassphrase: password) else {
            return nil
        }
        let url = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("amina.tox")
        do {
            try sealed.write(to: url, options: .atomic)
        }
        catch {
            return nil
        }
        return url
    }
}
#endif
