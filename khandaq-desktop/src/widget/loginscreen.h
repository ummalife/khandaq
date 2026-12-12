/*
    Copyright © 2015-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/


#pragma once

#include "src/model/air/airstart.h"
#include "src/persistence/profilebackuprestore.h"
#include "src/persistence/profilefile.h"

#include <QDialog>
#include <QPointer>
#include <QShortcut>
#include <QVector>

#include <atomic>
#include <functional>
#include <memory>

class AirButton;
class AirFieldNote;
class AirNameCheck;
class AirIdParts;
class AirIconButton;
class AirPageStack;
class AirProgressBar;
class AirQrCard;
class AirRadioRow;
class AirSecretField;
class AirStepProgress;
class AirSwitch;
class AirTextField;
class AirYouPhoto;
class QLabel;
class QScrollArea;
class QVBoxLayout;
class QVariantAnimation;
class Settings;
class Style;

/**
 * The start window (E19, E20): first launch in three steps, sign-in, and moving a profile in from
 * another device. It is 560 px wide in the middle of the screen; once a profile is open it grows
 * into the frame of the main window, which takes its place (Nexus::showLogin).
 *
 * First launch asks for the name the people you add will see, then whether the profile gets a
 * password, saying before the choice what each means on this computer, then shows the ID ready to
 * share. Sign-in shows the profile's name and its password field, and the other profiles of this
 * device as a list. Why a profile did not open stands under the field. Moving a profile in reads
 * the file first: its password, then its name and ID, then it is copied here and opened.
 */
class LoginScreen : public QDialog
{
    Q_OBJECT

public:
    LoginScreen(Settings& settings, Style& style, const QString& initialProfileName = QString(),
                QWidget* parent = nullptr);
    ~LoginScreen() override;

    /** The profile set to open at start did not: its sign-in says why under the field. */
    void showFailure(const QString& profileName, const Air::OpenFailure& failure);
    /**
     * Starts moving in the profile file at path: from Settings, or a file opened with the app.
     * KHANDAQ (beta ideas 2026-11-20): false, and nothing changes, while the window grows into the
     * main window or a page is busy.
     */
    bool moveIn(const QString& path);
    /**
     * KHANDAQ (PRF-02): the profile Import profile began from, by its name and public key: a backup
     * of that ID takes its place rather than coming beside it (docs/PROFILE-BACKUP.md 6.5).
     */
    void knowImportOrigin(const QString& profileName, const QString& publicKey);
    /** Files of a profile deleted from You that stayed on disk, named over the window once it shows. */
    void tellLeftovers(const QStringList& files);
    /**
     * Grows the window into frame, the place of the main window, its words fading first; then
     * runs then. With less motion, or while the window is hidden, then runs at once.
     */
    void growInto(const QRect& frame, const std::function<void()>& then);

    bool event(QEvent* event) final;

signals:
    void windowStateChanged(Qt::WindowStates states);
    void autoLoginChanged(bool state);
    /**
     * fileName names the files of the new profile; selfName is what its contacts see. The password
     * is empty for a profile without one; autoLogin keeps it in the system credential store.
     * KHANDAQ (beta ideas 2026-11-20): photo is the one chosen with the name, ready to set
     * (ProfileInfo::readAvatar); empty when it was skipped.
     */
    void createNewProfile(const QString& fileName, const QString& selfName, const QString& pass,
                          bool autoLogin, const QByteArray& photo);
    void loadProfile(const QString& name, const QString& pass, bool withoutProxy);
    /**
     * The profile is open and the window can give way to the main window: at once after sign-in,
     * after the last step of first launch. addFirstPerson opens New contact there.
     */
    void readyToOpen(bool addFirstPerson);
    /**
     * KHANDAQ (links, task 11): a link pasted on the last step of first launch (docs/LINKS.md
     * §9.2), for the main window, which opens right after it with the link's card.
     */
    void invitationPasted(const QString& link);

public slots:
    void onProfileLoaded();
    /** The profile is made; id is its ID, for the last step of first launch. */
    void onProfileCreated(const QString& id);
    void onProfileLoadFailed(const Air::OpenFailure& failure);
    void onAutoLoginChanged(bool state);

protected:
    void closeEvent(QCloseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void paintEvent(QPaintEvent* event) override;

private:
    class Page;

    Page* makePage(const QString& objectName);
    void buildNamePage();
    void buildPasswordPage();
    void buildIdPage();
    void buildSignInPage();
    void buildImportPages();

    /** Opens page over the one open now; Back comes back to that one. */
    void go(Page* page);
    /** Opens page with nothing to go back to: the pages before it are left for good. */
    void restart(Page* page);
    void goBack();
    bool canGoBack(const Page* page) const;
    /** What a page that is left forgets: a password typed on it. */
    void leave(Page* page);
    void arrived(QWidget* page);
    /** The main button of page, and why it waits when it does. */
    void refreshMain(Page* page);
    /** KHANDAQ (05.12.2026): the accessible name of the window, as the page shown says it (design/DESIGN.md). */
    void nameWindow();
    void setBusy(Page* page, bool busy);
    /** Enter in a field, or the main button: the page goes on when it can. */
    void submit(Page* page);

    QStringList profileNames() const;
    /** Every name the files of the profiles folder take, so a new profile clashes with none. */
    QStringList takenNames() const;
    void startFirstLaunch(bool replaceHistory);
    void showSignIn(const QString& chosen, bool replaceHistory);
    void buildProfileRows(const QStringList& names);
    void chooseProfile(const QString& name);
    /** Sign-in for the chosen profile: its name, its field when it has a password, its switch. */
    void refreshSignIn();
    void refreshPasswordChoice();
    void keepNameWithin();
    /** A click on the photo of step 1: a picture to choose, or, once there is one, a menu. */
    void offerPhoto();
    /** The picture dialog of You; what it gives is made a photo as You makes it. */
    void choosePhoto();
    void keepPhoto(const QByteArray& photo);
    /** The photo of step 1 and its words, from chosenPhoto. */
    void refreshPhoto();
    void create();
    void signIn(bool withoutProxy);
    void showOpenFailure(const Air::OpenFailure& failure, bool shake);
    void askForgot();
    /** KHANDAQ (task 18, X4): a profile with a password is deleted with its password. */
    void askDelete(const QString& name);
    void deleteWithPassword(const QString& name, const QString& password);
    /**
     * KHANDAQ (task 18, X4): Forgot the password, then Delete this profile: erased without its password, once the
     * verb is held down (DESIGN-spaces.md, section 11).
     */
    void askErase(const QString& name);
    void deleteProfile(const QString& name);
    void showProfileMenu(const QString& name, const QPoint& globalPos);
    void share();
    void saveQr();
    void chooseFile();
    void readImport();
    void showPreview(const ProfileFile::Contents& contents);
    void showImportProblem(const ProfileFile::Contents& contents);
    void confirmMoveIn();
    // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md sections 6, 8 and 9): restoring a backup.
    void buildBackupPages();
    void readBackup();
    void showBackupRefusal(const ProfileBackup::Refusal& refusal);
    void showRestore();
    void askRestorePassword();
    void restoreBackup();
    void restored(const ProfileBackup::Outcome& outcome, const QString& password);
    QString backupRefusalText() const;
    void endRestore();
    void finishFirstLaunch(bool addFirstPerson);
    /** KHANDAQ (links, task 11): reads the clipboard, on the tap only, for an invitation link. */
    void pasteInvitation();
    /** Your link with the name chosen at first launch; a tox: link if it cannot be built. */
    QString createdLink() const;

    void restyle();
    void retranslateUi();
#ifdef KHANDAQ_SCREENSHOT_HOOK
    void playShotHook();
    void runStartScript(const QString& path);
#endif

    Settings& settings;
    QShortcut quitShortcut;
    QWidget* content = nullptr;
    AirPageStack* stack = nullptr;
    QVector<Page*> pages;
    QVector<Page*> history;

    Page* namePage = nullptr;
    AirTextField* nameField = nullptr;
    AirButton* nameMoveButton = nullptr;
    QString typedName;
    /** KHANDAQ (names, 30.11.2026, NAMES.md §3.3): what is wrong with the name, under it. */
    AirFieldNote* nameNote = nullptr;
    AirNameCheck* nameCheck = nullptr;
    /** KHANDAQ (beta ideas 2026-11-20): the photo that can come with the name. */
    AirYouPhoto* namePhoto = nullptr;
    /** The photo chosen, a PNG ready to set; empty while none is. */
    QByteArray chosenPhoto;

    Page* passwordPage = nullptr;
    AirRadioRow* setRow = nullptr;
    AirRadioRow* skipRow = nullptr;
    QWidget* secretBox = nullptr;
    AirSecretField* passField = nullptr;
    AirSecretField* repeatField = nullptr;
    AirFieldNote* passNote = nullptr;
    QWidget* createAutoLoginRow = nullptr;
    AirSwitch* createAutoLogin = nullptr;
    QLabel* createAutoLoginLabel = nullptr;
    QLabel* createAutoLoginNote = nullptr;
    AirFieldNote* createNote = nullptr;

    Page* idPage = nullptr;
    AirQrCard* qrCard = nullptr;
    AirIdParts* idParts = nullptr;
    AirButton* shareButton = nullptr;
    /** KHANDAQ (links, task 11): "Have an invitation link?", Paste, and why a paste did not do. */
    QLabel* inviteQuestion = nullptr;
    AirButton* pasteInviteButton = nullptr;
    QLabel* inviteError = nullptr;
    QString createdId;
    QString createdName;
    /** The name of the files of the profile made, for the picture of its QR code. */
    QString createdFile;
    bool idRevealed = false;

    Page* signInPage = nullptr;
    AirSecretField* signInField = nullptr;
    AirFieldNote* signInNote = nullptr;
    AirButton* forgotButton = nullptr;
    AirButton* withoutProxyButton = nullptr;
    QWidget* signInAutoLoginRow = nullptr;
    AirSwitch* signInAutoLogin = nullptr;
    QLabel* signInAutoLoginLabel = nullptr;
    QLabel* signInAutoLoginNote = nullptr;
    QWidget* profilesBox = nullptr;
    QLabel* profilesTitle = nullptr;
    QWidget* profilesPlate = nullptr;
    QVBoxLayout* profilesList = nullptr;
    QLabel* profilesNote = nullptr;
    QVector<AirRadioRow*> profileRows;
    AirButton* signInCreateButton = nullptr;
    AirButton* signInMoveButton = nullptr;
    QString chosenProfile;
    bool chosenEncrypted = false;

    Page* importPasswordPage = nullptr;
    AirSecretField* importField = nullptr;
    AirFieldNote* importNote = nullptr;
    Page* previewPage = nullptr;
    QLabel* previewNameTitle = nullptr;
    QLabel* previewName = nullptr;
    AirIdParts* previewId = nullptr;
    AirButton* otherFileButton = nullptr;
    Page* problemPage = nullptr;
    QString importPath;
    QString importPassword;
    ProfileFile::Contents importContents;
    /** The name the profile moved in got here, while it is being opened. */
    QString movingIn;

    Page* backupPasswordPage = nullptr;
    AirSecretField* backupField = nullptr;
    AirFieldNote* backupNote = nullptr;
    Page* restorePage = nullptr;
    Page* restoringPage = nullptr;
    AirProgressBar* restoreBar = nullptr;
    /** Step 2's page asks for the password of the profile restored, not of a new one. */
    bool restoring = false;
    /** The backup's password, held only while the restore needs it. */
    QString backupPassword;
    ProfileBackup::Summary backupSummary;
    /** Why the backup was refused, for the problem page; none for a profile file's problem. */
    ProfileBackup::Refusal backupRefusal;
    qint64 backupNeedBytes = 0;
    qint64 backupFreeBytes = 0;
    QString restoreName;
    bool restoreReplace = false;
    QString importOriginName;
    QString importOriginKey;
    std::shared_ptr<std::atomic<bool>> restoreCancel;
    /** A restore is under way: another file waits until it ends. */
    bool restoreRunning = false;
    /** The profile a restore put in place, while it opens. */
    QString restoredProfile;

    /** The page waiting on a profile to open or be made, if any. */
    Page* busyPage = nullptr;
    bool growing = false;
    QPointer<QVariantAnimation> growth;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /** The old login hook made a profile: it opens without the last step of first launch. */
    bool hookOpensAtOnce = false;
#endif
};
