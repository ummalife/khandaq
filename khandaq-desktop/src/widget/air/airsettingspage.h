/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "src/widget/air/airlockflow.h"
#include "src/widget/air/airsettings.h"

#include "src/model/air/airnetwork.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"

#include <QIcon>
#include <QJsonObject>
#include <QPointer>
#include <QStringList>
#include <QWidget>

#include <functional>
#include <utility>
#include <vector>

class AirColoursPage;
class AirExportPage;
class AirImportPage;
class AirWallpaperPage;
class AirLocal;
class AirSource;
class AirSwitch;
class AirThemeCards;
class ContentLayout;
class IProfileInfo;
class Profile;
class QAbstractButton;
class QLabel;
class QScrollArea;
class QStackedWidget;
class QUrl;
class QVBoxLayout;
class QVariantAnimation;
class Settings;
class UpdateCheck;

/**
 * Settings (E18), in the content column with the list of chats beside it: the sections on the start
 * side, what the chosen one holds beside them (design/redesign/02-plan.md, E18, desktop). The
 * sections go by task, in the order and under the names of every client (DESIGN.md, "Settings on
 * the phone"; task 19C, SET-06): Appearance, Notifications, Sounds, Privacy, Chats, Data and storage,
 * Calls, Profile transfer, Network, Startup, Help and About. Rows have their value at the end; a
 * consequence is said under a row only where there is one. A question is asked over the window and an
 * outcome is said in a toast.
 */
class AirSettingsPage : public QWidget
{
    Q_OBJECT
public:
    enum class Section
    {
        Appearance,
        Notifications,
        /** KHANDAQ (sounds v2, 30.11.2026): Sound set and Sounds in chat (docs/SOUNDS.md, rule 9). */
        Sounds,
        Privacy,
        /** KHANDAQ (task 19C, SET-06): how chats show messages, out of Appearance. */
        Chats,
        /** KHANDAQ (task 19C, SET-06): Download attachments and its folder, out of Network. */
        Storage,
        Calls,
        Transfer,
        Network,
        /** Startup: the start with the computer, the Khandaq icon, the windows, Away when idle. */
        Window,
        /** KHANDAQ (task 19C, SET-13): the questions and answers, and Report a problem. */
        Help,
        About,
    };

    /**
     * callsForm is the form of the call devices (the Audio and video tab of the old settings),
     * shown under Calls as it is; the page takes it over. updateCheck is null in builds without
     * the update check. profile is null only in the tests of the page, where turning Keep chat
     * history off erases no history.
     */
    AirSettingsPage(Settings& settings, Profile* profile, IProfileInfo& profileInfo, AirLocal& airLocal,
                    QWidget* callsForm, UpdateCheck* updateCheck, QWidget* parent = nullptr);
    ~AirSettingsPage() override;

    /** Puts the page into the content column of contentLayout and shows it. */
    void showIn(ContentLayout* contentLayout);
    /** Whether the page is on screen; its window is brought to attention when it is. */
    bool isShown() const;
    void showSection(Section section);
    Section currentSection() const;
    /**
     * The section a name gives: appearance, notifications, sounds, privacy, chats, data, calls,
     * transfer, network, window (Startup), help or about, as the walk and the object names of the
     * sections say them.
     */
    static bool sectionNamed(const QString& name, Section* section);
    /**
     * Moves the profile file at path in (E20): the app logs out of the profile open now, and the
     * start window asks for the file's password if it has one and shows its name and ID before
     * the profile is copied here. asked: the person agreed to log out already; otherwise the
     * question comes over anchor first. A file that holds no profile is said over anchor, and
     * false comes back.
     */
    static bool moveProfileIn(QWidget* anchor, IProfileInfo& info, const QString& path, bool asked);
    /** Reads every setting on the page again. */
    void refresh();
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 50): the line under the state of the node: what the state means; held,
     * the words of the proxy's field at fault (refusal), or, once its fields are right, that the next login takes
     * them. Reconnect is not offered while it holds: it would do nothing.
     */
    static QString nodeLine(Air::NetworkState state, bool held, const QString& refusal);
    /**
     * The node whose state Network shows, and how to ask it to connect again. The section follows
     * the node while it is on screen.
     */
    void setNode(AirSource* source, std::function<void()> reconnect);
    /** KHANDAQ (task 16, stage 2b, part 3): the page of Your colours, in the stack beside the sections. */
    AirColoursPage* yourColours() const;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): how Privacy > Hidden in groups learns who each hidden key is
     * (AirHiddenMembers::setFinder).
     */
    void setHiddenMemberFinder(std::function<AirHiddenMembers::Who(const QString& key)> finder);
    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4.3): Settings > Chats > Double-click
     * reaction offers every emoji a reaction may be behind the last button of its bar, as the menu
     * of a message does, and shows them as pictures where it gives one (an empty icon: the emoji
     * font). Without it the bar offers the quick reactions alone.
     */
    void setReactionChoices(std::function<QStringList()> every,
                            std::function<QIcon(const QString&)> pictures);
    /** KHANDAQ (task 16, stage 3): the page of Chat wallpaper, in the stack beside the sections. */
    AirWallpaperPage* chatWallpaper() const;
    /** KHANDAQ (task 16, stage 5): the pages of Export appearance and Import appearance, beside the sections. */
    AirExportPage* exportAppearance() const;
    AirImportPage* importAppearance() const;
    /**
     * KHANDAQ (task 16, stage 5): a look a link of kind "a" gave (the router): Appearance, then Import appearance
     * with its preview. Nothing is applied until Apply.
     */
    void previewAppearance(const QJsonObject& look);

    /**
     * KHANDAQ (task 19C, G-20): how Report a problem hands its mail over, true when an app took
     * it, and where its words go when none did: the system's, or a test's own.
     */
    std::function<bool(const QUrl&)> openMail;
    std::function<void(const QString&)> copyText;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10, rule 3): Apply to chats under the default
     * timer: the window opens the picker of chats, over anchor.
     */
    std::function<void(QWidget* anchor)> applyAutoDeleteToChats;

signals:
    /** The light or dark tray icon was chosen: the icons are drawn again. */
    void trayIconChanged();
    /** Restart was chosen for a new interface size: Khandaq closes and starts again. */
    void restartRequested();
    /** Check now in About: the band of a new version comes back for what the check finds. */
    void updateCheckRequested();
    /** Update in About: the newer version the check found is downloaded and put in place. */
    void updateInstallRequested();
    /**
     * KHANDAQ (sounds v2, 30.11.2026): a set was picked in Sound set: its notification plays once,
     * whatever Sound and Sounds in chat say (docs/SOUNDS.md, rule 9).
     */
    void soundPreviewRequested(const QString& set);
    /** The page or the section Sounds went off screen: a preview that still plays stops. */
    void soundPreviewStopped();
    /** KHANDAQ (task 18, D3): the lock of this computer was set, changed or taken off. */
    void lockChanged();
    /**
     * KHANDAQ (task 18, D10): Erase everything was held, or the tenth wrong PIN in a row with erasing on was typed in
     * a question of the lock: everything of this computer is to go.
     */
    void eraseRequested();
    /** KHANDAQ (task 18, D8): Delete this space was confirmed with its PIN: the second space is to stop and go. */
    void spaceDeleteRequested();
    /**
     * KHANDAQ (task 16, stage 5): a link pasted into Import appearance that is a person's, a group's or one refused
     * by its envelope: the router shows what it is (docs/LINKS.md §7).
     */
    void linkOpened(const QString& text);
    /** A pasted link of an appearance whose look is refused: the link's error screen says message. */
    void linkRefused(const QString& message);

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    void showEvent(QShowEvent* event) override;
    void hideEvent(QHideEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    using Words = std::function<QString()>;

    struct Page
    {
        Section section{};
        AirStrings::Text title{};
        QAbstractButton* button = nullptr;
        QScrollArea* scroller = nullptr;
        QWidget* content = nullptr;
        QVBoxLayout* column = nullptr;
    };

    Page& addPage(Section section, AirStrings::Text title);
    /**
     * KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", rule 4): a page that a row of
     * section opens beside the sections, as Your colours does: Back, which returns to the section, then its title.
     * Its button is Back; it stands in no list of sections.
     */
    Page& addSubPage(Section section, const QString& name, AirStrings::Text title);
    /** The scroller, the content and the column of a page, named settingsPane_ and name. */
    void makePane(Page& page, const QString& name);
    /** Brings in the page of a row, which rises into place as the pages of Appearance do. */
    void openSubPage(QScrollArea* pane);
    /** Back on a page of a row: its section again. */
    void closeSubPage(Section section);
    /** A row that opens the page of pane, with value at its end; named name. */
    QWidget* forwardRow(QVBoxLayout* rows, const Words& title, const Words& value, QScrollArea* pane,
                        const QString& name);
    /** A group of rows, under its title when it has one, as wide as a measure of text at most. */
    QVBoxLayout* group(Page& page, const Words& title, const QString& name);
    QLabel* label(AirTokens::TextRole role, AirTokens::Color color, QWidget* parent,
                  const Words& words);
    /** A row: its words on the start side, what it is set to at the end; below, when given,
     * under its words. */
    QWidget* row(QVBoxLayout* rows, const Words& title, const Words& detail, QWidget* control,
                 QWidget* below = nullptr);
    AirSwitch* switchRow(QVBoxLayout* rows, const Words& title, const Words& detail,
                         const std::function<bool()>& read, const std::function<void(bool)>& write,
                         const std::function<bool()>& enabled = nullptr);
    /** A row whose value opens a menu of choices under it; detail, when it says something, under
     * the title, and below, when given, under its words. */
    QWidget* menuRow(QVBoxLayout* rows, const Words& title, const Words& value,
                     const std::function<void(QWidget* anchor)>& open,
                     const Words& detail = nullptr, QWidget* below = nullptr);
    /** Choices side by side under their title, one under another when they do not fit. */
    QWidget* segmentRow(QVBoxLayout* rows, const Words& title, const std::vector<Words>& choices,
                        const std::function<int()>& read, const std::function<void(int)>& write);
    QLabel* note(QVBoxLayout* rows, const Words& words);
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rules 47 and 50): the words of the field that makes the proxy switched on
     * unusable, as the phones say them; empty while it is off or can be used.
     */
    QString proxyRefusal() const;
    /** A whole number in a field, with the words of pattern ("%1 MB") round it when it has one;
     * special is said in place of the smallest number ("Never" for 0). */
    QWidget* numberRow(QVBoxLayout* rows, const Words& title, const Words& pattern,
                       const QString& name, int minimum, int maximum, const std::function<int()>& read,
                       const std::function<void(int)>& write, const Words& special = nullptr);

    void buildAppearance();
    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme cards, Black background in the dark theme,
     * and the bar of a theme previewed (design/DESIGN.md, "Themes on the clients").
     */
    void buildThemes(Page& page);
    void buildTextSettings(Page& page);
    /** A tap on a card: the window in its theme, and the bar; the card in force cancels. */
    void pickTheme(AirTokens::Theme theme);
    /** Apply: the theme previewed is written into the profile. */
    void applyTheme();
    /** Cancel, or leaving Appearance, the settings or the window: the theme in force is back. */
    void cancelTheme();
    /** The bar and the cards as the palette in force says. */
    void showThemeState();
    /** Lays the bar over the bottom of Appearance. */
    void placePreviewBar();
    void askRestoreAppearance();
    /**
     * KHANDAQ (task 16, stage 2b, part 3): Your colours, a page in place of Appearance
     * (design/DESIGN.md, "Your colours"); Back comes back to Appearance and writes nothing.
     */
    void openColours();
    void closeColours();
    /**
     * KHANDAQ (task 16, stage 3): Chat wallpaper, a page in place of Appearance (design/DESIGN.md,
     * "Chat backgrounds"); Back comes back to Appearance and writes nothing.
     */
    void openWallpaper();
    void closeWallpaper();
    /** KHANDAQ (task 16, stage 5): Export appearance and Import appearance, pages in place of Appearance. */
    void openExport();
    void closeExport();
    void openImport();
    void closeImport();
    /** Language, a row of the list of sections after Appearance that opens its menu. */
    void addLanguageEntry();
    void buildNotifications();
    void buildSounds();
    void buildPrivacy();
    /**
     * KHANDAQ (task 18, D3): Settings > Privacy > Lock (DESIGN-spaces.md 13.1, 13.2), a page of its own since the
     * contract of 10.12.2026 (K5), its rows in the order and the words of 13.2.
     */
    void buildLock(Page& page);
    /** KHANDAQ (task 18, D6): the four levels of this profile's notifications (DESIGN-spaces.md 9.2). */
    void openNotifyLevelMenu(QWidget* anchor);
    void openLockIntervalMenu(QWidget* anchor);
    void openLockFormatMenu(QWidget* anchor);
    /** Where the lock is kept, for its questions (AirLockFlow). */
    AirLockFlow::Place lockPlace();
    /** KHANDAQ (task 18, D8): the open profile is the second space's. */
    bool inSpace() const;
    /** The end of a question of the lock: the rows read again, and the window told when it changed. */
    void lockFlowDone(bool changed);
    void buildChats();
    void buildStorage();
    void buildCalls(QWidget* form);
    void buildTransfer();
    void buildNetwork();
    /** The state of the node in words, first in Network (DESIGN.md, "Network state on the phone"). */
    void buildNodeState(Page& page);
    void buildWindow();
    void buildHelp();
    void buildAbout(UpdateCheck* updateCheck);

    void retranslate();
    void restyle();
    void alignLabels();
    /** Enables the rows whose setting depends on another one, and says why where it does. */
    void refreshStates();
    void arrangeNavigation();
    /** Moves to the section before or after the current one, as Up and Down do in the list. */
    void stepSection(int step);
    /**
     * Brings pane in as the section shown: it rises into place from below when it lies further down
     * the list (down), from above when higher up, and fades in; with less motion it only fades.
     */
    void slideIn(QWidget* pane, bool down);
    /** A toast over the window, while the page is on screen. */
    void say(const QString& text);
    QPoint menuPoint(QWidget* anchor) const;

    void openLanguageMenu(QWidget* anchor);
    /** KHANDAQ (K5, X-2): Interface size, its presets and Exact size, after Message size. */
    void buildInterfaceSize(Page& page);
    /** The interface size: stored at once, in force after a restart, which it offers. */
    void chooseInterfaceSize(double percent);
    /** The largest interface size the screen of the window has room for, 100 at least. */
    double largestInterfaceSize() const;
    void openSmileyMenu(QWidget* anchor);
    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4.3): the bar of the menu of a message under
     * Double-click reaction, the one chosen marked as ours, the full list behind its last button,
     * Off under it; a pick is kept at once.
     */
    void openDoubleClickReactionMenu(QWidget* anchor);
    /** KHANDAQ (MSG-45): kept is what the profile keeps now, an emoji or Air::QuickReaction::off. */
    void keepDoubleClickReaction(const QString& kept);
    /** The sets of chat sounds, the chosen one marked: a pick is kept and heard once. */
    void openSoundSetMenu(QWidget* anchor);
    void chooseDownloadFolder();
    void askHistoryErase();
    void askImport();
    void importProfile(const QString& path);
    /** Shows the state of the node now; a new state cross-fades while the section is on screen. */
    void refreshNode(bool crossFade);
    /** Lays the words shown now over the group and fades them out while the new ones come in. */
    void crossFadeNode();
    /** The log for support: the state of the node in counts, then the log file of the app. */
    QString supportLog() const;
    void saveLog();
    void copyLog();
    /** KHANDAQ (28.11.2026, C10): the network as the node says it, as text on the clipboard. */
    void copyDiagnostics();
    void askRestoreNetwork();

    Settings& settings;
    Profile* profile;
    IProfileInfo& profileInfo;
    AirLocal& airLocal;
    /** The detail lines that change with the state of the settings, with their words. */
    std::vector<std::pair<QLabel*, Words>> details;
    QWidget* navigation = nullptr;
    QLabel* navigationTitle = nullptr;
    QVBoxLayout* navigationColumn = nullptr;
    /** Language, in the list of sections. */
    QWidget* languageEntry = nullptr;
    QStackedWidget* stack = nullptr;
    std::vector<Page> pages;
    /** KHANDAQ (K5, X-2): the pages rows open (Lock, Blocked, Hidden in groups), each under its section. */
    std::vector<Page> subPages;
    /** The form of the call devices, the old one: its fields get the focus ring of the page. */
    QPointer<QWidget> deviceForm;
    /** The slide of the section coming in, while it runs. */
    QPointer<QVariantAnimation> slide;
    /** Puts the words of the page in the language of the interface. */
    std::vector<std::function<void()>> wordings;
    /** Reads what the page shows from the settings. */
    std::vector<std::function<void()>> readers;
    /** Enables what depends on another setting. */
    std::vector<std::function<void()>> enablers;

    QPointer<AirSource> nodeSource;
    std::function<void()> reconnectNode;
    QWidget* nodeGroup = nullptr;
    QWidget* nodeDot = nullptr;
    QLabel* nodeTitle = nullptr;
    QLabel* nodeMeaning = nullptr;
    QLabel* nodeInternet = nullptr;
    QLabel* nodeLink = nullptr;
    QLabel* nodeCount = nullptr;
    QAbstractButton* reconnectButton = nullptr;
    /** What the group says now, to tell a new state from a count that moved. */
    Air::NetworkReport shownNode;
    bool nodeShown = false;
    /** The cross-fade of a new state, while it runs. */
    QPointer<QVariantAnimation> nodeFade;

    /** KHANDAQ (task 16, stage 2b, part 2): the theme cards, and the bar of a theme previewed. */
    AirThemeCards* themeCards = nullptr;
    QScrollArea* appearanceScroller = nullptr;
    QWidget* previewBar = nullptr;
    /** As tall as the bar, under the last row of Appearance while the bar is up: it hides none. */
    QWidget* previewRoom = nullptr;
    /** Your colours, in the stack beside the sections. */
    AirColoursPage* coloursPage = nullptr;
    /** KHANDAQ (GRP-09): Privacy > Hidden in groups (setHiddenMemberFinder). */
    AirHiddenMembers* hiddenMembers = nullptr;
    /** KHANDAQ (MSG-45): setReactionChoices. */
    std::function<QStringList()> reactionEvery;
    std::function<QIcon(const QString&)> reactionPictures;
    /** Chat wallpaper, in the stack beside the sections. */
    AirWallpaperPage* wallpaperPage = nullptr;
    /** Export appearance and Import appearance, in the stack beside the sections. */
    AirExportPage* exportPage = nullptr;
    AirImportPage* importPage = nullptr;
};
