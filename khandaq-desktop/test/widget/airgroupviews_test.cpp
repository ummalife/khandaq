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

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airqr.h"
#include "src/model/air/airyou.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircomposer.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airgroupsetup.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airnewgroup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QClipboard>
#include <QDialog>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QInputMethodEvent>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QPainter>
#include <QPointer>
#include <QRegularExpression>
#include <QScrollArea>
#include <QScrollBar>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QTranslator>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>

#include <functional>
#include <limits>
#include <memory>

using AirStrings::Text;

namespace {

const QString groupKey =
    QStringLiteral("8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1");
/**
 * KHANDAQ (GRP-30): the links of groupKey as tools/links/link_vectors_check.py builds them: with no
 * name, with "Study circle", with its check broken, and of a version newer than this app's.
 */
const QString groupLink =
    QStringLiteral("https://khandaq.org/g#1.") + groupKey + QStringLiteral(".AF2188");
const QString namedGroupLink = QStringLiteral("https://khandaq.org/g#1.") + groupKey
                               + QStringLiteral(".U3R1ZHkgY2lyY2xl.65C8CF");
const QString damagedGroupLink =
    QStringLiteral("https://khandaq.org/g#1.") + groupKey + QStringLiteral(".AF2180");
const QString newerGroupLink =
    QStringLiteral("https://khandaq.org/g#2.") + groupKey + QStringLiteral(".8AFC12");
/**
 * KHANDAQ (GRP-30): a person's whole ID with a correct check (test/model/airmodel_test.cpp), and
 * their link with no name, in its web and its app form.
 */
const QString personId =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5");
const QString personLink =
    QStringLiteral("https://khandaq.org/u#1.") + personId + QStringLiteral(".6F5E43");
const QString personAppLink =
    QStringLiteral("khandaq://u/1.") + personId + QStringLiteral(".6F5E43");

Air::InviteCandidate candidate(int friendId, const QString& name, bool online)
{
    Air::InviteCandidate result;
    result.friendId = friendId;
    result.name = name;
    result.online = online;
    result.publicKey = QString(64, QLatin1Char(static_cast<char>('A' + friendId % 6)));
    return result;
}

Air::GroupMember member(quint32 peerId, const QString& name, Air::GroupRole role, bool online,
                        bool isSelf = false)
{
    Air::GroupMember result;
    result.peerId = peerId;
    result.name = name;
    result.role = role;
    result.online = online;
    result.isSelf = isSelf;
    result.publicKey = QString::number(peerId).repeated(64).left(64);
    return result;
}

/** A key of 64 hexadecimal characters of its own for each number (member() repeats from 11 on). */
QString keyOf(int number)
{
    return QStringLiteral("%1").arg(number, 64, 16, QLatin1Char('0')).toUpper();
}

/** You (Amina) and count - 1 others, "Member 02" on, all online and members, in roster order. */
QVector<Air::GroupMember> crowd(int count)
{
    QVector<Air::GroupMember> members;
    for (int i = 1; i <= count; ++i) {
        Air::GroupMember one =
            member(static_cast<quint32>(i),
                   i == 1 ? QStringLiteral("Amina")
                          : QStringLiteral("Member %1").arg(i, 2, 10, QLatin1Char('0')),
                   Air::GroupRole::Member, true, i == 1);
        one.publicKey = keyOf(i);
        members.append(one);
    }
    return Air::sortedRoster(members);
}

/** The scroll area of a fold panel that holds this part of its page. */
QScrollArea* scrollerOf(const QWidget* panel, const QWidget* part)
{
    for (QScrollArea* const area : panel->findChildren<QScrollArea*>()) {
        if (area->widget() && area->widget()->isAncestorOf(part)) {
            return area;
        }
    }
    return nullptr;
}

/** The first member row wholly on the screen of the scroller, and where its top is on it. */
const AirMemberRow* firstRowOnScreen(const QScrollArea* scroller, int* top)
{
    const AirMemberRow* first = nullptr;
    int firstTop = 0;
    for (const AirMemberRow* const row : scroller->widget()->findChildren<AirMemberRow*>()) {
        if (!row->isVisibleTo(scroller->widget())) {
            continue;
        }
        const int y = row->mapTo(scroller->viewport(), QPoint(0, 0)).y();
        if (y >= 0 && (!first || y < firstTop)) {
            first = row;
            firstTop = y;
        }
    }
    *top = firstTop;
    return first;
}

/** The row of the member with this key, or null. */
AirMemberRow* rowOf(const QWidget* dossier, const QString& key)
{
    for (AirMemberRow* const row : dossier->findChildren<AirMemberRow*>()) {
        if (row->member().publicKey == key) {
            return row;
        }
    }
    return nullptr;
}

/** The texts of the menu that opens next, a separator as "-"; the menu is closed unchosen. */
QStringList menuTexts(const std::function<void()>& open)
{
    QStringList texts;
    QTimer::singleShot(0, [&texts] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        for (const QAction* action : menu->actions()) {
            texts.append(action->isSeparator() ? QStringLiteral("-") : action->text());
        }
        menu->close();
    });
    open();
    return texts;
}

/** An open dossier of count members over a window it has to scroll in from 20 or so. */
struct CrowdedDossier
{
    QWidget host;
    AirGroupDossier* dossier = nullptr;
    AirGroupInfo info;

    explicit CrowdedDossier(int count)
    {
        host.resize(1100, 640);
        dossier = new AirGroupDossier(&host);
        host.show();
        info.name = QStringLiteral("Study circle");
        info.groupKey = groupKey;
        info.privacy = Air::GroupPrivacy::Open;
        info.members = crowd(count);
        info.reach = Air::GroupReach::make(count, count, count - 1, true);
        dossier->setInfo(info);
        dossier->open();
    }

    AirTextField* search() const
    {
        return dossier->findChild<AirTextField*>(QStringLiteral("groupMemberSearch"));
    }

    /** What GroupChatForm hands the dossier at its next refresh. */
    void refresh()
    {
        info.members = Air::sortedRoster(info.members);
        int online = 0;
        for (const Air::GroupMember& one : info.members) {
            online += one.online && !one.isSelf;
        }
        info.reach = Air::GroupReach::make(info.members.size(), info.members.size(), online, true);
        dossier->setInfo(info);
        // The layouts, the rows shown and the panel placed again, as the event loop has them.
        QTest::qWait(100);
    }
};

/** KHANDAQ (parity GRP-05): a group of two of ours, with a password and a limit of 100. */
AirGroupInfo foundedGroup()
{
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Founder;
    info.privacy = Air::GroupPrivacy::Open;
    info.members =
        Air::sortedRoster({member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true),
                           member(2, QStringLiteral("Mariam"), Air::GroupRole::Member, true)});
    info.reach = Air::GroupReach::make(2, 2, 1, true);
    info.setup.connected = true;
    info.setup.password = QStringLiteral("sesame");
    info.setup.peerLimit = 100;
    info.setup.peers = 2;
    return info;
}

template <typename T>
T* part(const QObject* parent, const char* name)
{
    T* const found = parent->findChild<T*>(QLatin1String(name));
    if (!found) {
        qWarning() << "No part called" << name;
    }
    return found;
}

/** Whether some label under parent shows exactly this text. */
bool showsText(const QWidget* parent, const QString& text)
{
    for (const QLabel* label : parent->findChildren<QLabel*>()) {
        if (label->text() == text && label->isVisibleTo(parent)) {
            return true;
        }
    }
    return false;
}

/** KHANDAQ (GRP-30): the words of every toast over the window of widget, the newest last. */
QStringList toasts(const QWidget* widget)
{
    QStringList words;
    for (const AirToast* const toast : widget->window()->findChildren<AirToast*>()) {
        words.append(toast->text());
    }
    return words;
}

/**
 * KHANDAQ (GRP-30): what the QR code of the dialog that open shows reads as, by the quirc of the
 * app, which is then closed; empty when no dialog opens. The white the code is drawn on is narrower
 * than the four modules a reader wants round it: the picture gets a margin of its own first.
 */
QStringList shownQr(const std::function<void()>& open)
{
    QStringList texts;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, [&texts, &poll] {
        auto* const dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget());
        if (!dialog) {
            return;
        }
        poll.stop();
        constexpr int margin = 64;
        for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
#if QT_VERSION >= QT_VERSION_CHECK(5, 15, 0)
            QImage drawn = label->pixmap(Qt::ReturnByValue).toImage();
#else
            QImage drawn = label->pixmap() ? label->pixmap()->toImage() : QImage();
#endif
            if (drawn.isNull()) {
                continue;
            }
            drawn.setDevicePixelRatio(1);
            QImage ground(drawn.width() + 2 * margin, drawn.height() + 2 * margin,
                          QImage::Format_RGB32);
            ground.fill(Qt::white);
            QPainter painter(&ground);
            painter.drawImage(QPoint(margin, margin), drawn);
            painter.end();
            const QImage gray = ground.convertToFormat(QImage::Format_Grayscale8);
            for (const QByteArray& code : Air::qrDecode()(gray)) {
                texts.append(QString::fromUtf8(code));
            }
        }
        dialog->reject();
    });
    poll.start();
    open();
    return texts;
}

/**
 * KHANDAQ (GRP-30): opens Share link of the dossier and takes one of its items, as a click on it
 * does; false when the button, its menu or the item is not there.
 */
bool shareLink(QWidget* dossier, const char* item)
{
    auto* const button = dossier->findChild<AirButton*>(QStringLiteral("groupShareLink"));
    if (!button) {
        return false;
    }
    button->click();
    // An item that opens a dialog runs its loop, in which the menu can go.
    const QPointer<QMenu> menu = dossier->findChild<QMenu*>(QStringLiteral("groupShareMenu"));
    if (!menu) {
        return false;
    }
    QAction* const action = menu->findChild<QAction*>(QLatin1String(item));
    if (!action) {
        menu->close();
        QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
        return false;
    }
    action->trigger();
    if (menu) {
        menu->close();
    }
    // The menu goes with its close: the next one is found, not this one.
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    return true;
}

/**
 * KHANDAQ (GRP-30): the name of the file Save QR code of Share link suggests; the dialog's stand-in
 * keeps the path it is given and chooses nothing, as Cancel, so nothing is saved. A real dialog
 * writes into the settings of the computer when it closes (test/common/systemdialogguard.cpp).
 */
QString suggestedQrFileName(AirGroupDossier* dossier)
{
    QString name;
    const auto systemDialog = dossier->askPath;
    dossier->askPath = [&name](QWidget*, const QString&, const QString& path, const QString&) {
        name = QFileInfo(path).fileName();
        return QString();
    };
    shareLink(dossier, "groupSaveQr");
    dossier->askPath = systemDialog;
    return name;
}

/**
 * KHANDAQ (inbox #81): whether the tile shows a photo of this one colour: the middle of a tile
 * with initials has the tone or the letters.
 */
bool wearsPhoto(AirTile* tile, const QColor& colour)
{
    const QImage image = tile->grab().toImage();
    const QColor middle = image.pixelColor(image.width() / 2, image.height() / 2);
    return qAbs(middle.red() - colour.red()) <= 2 && qAbs(middle.green() - colour.green()) <= 2
           && qAbs(middle.blue() - colour.blue()) <= 2;
}

/** Whether the widget paints anything by itself, its children and background left out. */
bool paintsOnItsOwn(QWidget* widget)
{
    QImage image(widget->size(), QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    widget->render(&image, QPoint(), QRegion(), QWidget::RenderFlags());
    for (int y = 0; y < image.height(); ++y) {
        const auto* const line = reinterpret_cast<const QRgb*>(image.constScanLine(y));
        for (int x = 0; x < image.width(); ++x) {
            if (qAlpha(line[x]) != 0) {
                return true;
            }
        }
    }
    return false;
}

/** A window with a list column on its left, which New group covers, as in the main window. */
struct Window
{
    QWidget host;
    QWidget* column = nullptr;
    std::unique_ptr<AirNewGroup> panel;
    QVector<Air::InviteCandidate> contacts;
    QStringList groups;
    /** KHANDAQ (parity GRP-05): the groups of the list that refused our password. */
    QStringList refused;

    Window()
    {
        host.resize(1000, 760);
        column = new QWidget(&host);
        column->setGeometry(0, 60, 352, 700);
        contacts = {candidate(1, QStringLiteral("Mariam Hasanova"), true),
                    candidate(2, QStringLiteral("Yusuf Karimov"), false),
                    candidate(3, QStringLiteral("Ibrahim Aliev"), true)};
        AirNewGroup::Lookup lookup;
        lookup.candidates = [this] { return contacts; };
        lookup.hasGroup = [this](const QString& key) { return groups.contains(key); };
        lookup.asksPassword = [this](const QString& key) { return refused.contains(key); };
        panel.reset(new AirNewGroup(lookup, column, &host));
        host.show();
    }

    bool shows(const char* name) const
    {
        return part<QWidget>(panel.get(), name)->isVisibleTo(panel.get());
    }

    /** The invitation rows in the order of the list. */
    QList<QAbstractButton*> inviteRows() const
    {
        return panel->findChildren<QAbstractButton*>(QStringLiteral("inviteRow"));
    }
};

/**
 * KHANDAQ (parity GRP-05): the parts of the page that a layout or wrapped words make shorter than
 * they ask for at their width, by name, with what each has and asks: empty when all stand whole.
 */
QStringList cutShort(const QWidget* page)
{
    QStringList cut;
    for (QWidget* const one : page->findChildren<QWidget*>()) {
        if (!one->isVisibleTo(page) || (!one->layout() && !qobject_cast<QLabel*>(one))) {
            continue;
        }
        const int asks = one->hasHeightForWidth() ? one->heightForWidth(one->width())
                                                  : one->sizeHint().height();
        if (one->height() < asks) {
            const auto* const label = qobject_cast<QLabel*>(one);
            cut.append(QStringLiteral("%1 \"%2\" %3 < %4 at %5")
                           .arg(one->objectName(), label ? label->text().left(24) : QString())
                           .arg(one->height())
                           .arg(asks)
                           .arg(one->width()));
        }
    }
    return cut;
}

/** The texts of the menu that opens next, a separator as "-"; the menu is closed unchosen. */
QStringList popupTexts(const std::function<void()>& open)
{
    QStringList texts;
    QTimer::singleShot(0, [&texts] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        for (const QAction* action : menu->actions()) {
            texts.append(action->isSeparator() ? QStringLiteral("-") : action->text());
        }
        menu->close();
    });
    open();
    return texts;
}

/** Chooses the item with these words in the menu that opens next, as a person does: then Return. */
void choosePopup(const QString& words, const std::function<void()>& open)
{
    QTimer::singleShot(0, [words] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        for (QAction* const action : menu->actions()) {
            if (action->text() == words) {
                menu->setActiveAction(action);
            }
        }
        QTest::keyClick(menu, Qt::Key_Return);
    });
    open();
}

} // namespace

class TestAirGroupViews : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void newGroupStartsOpenToAnyoneWithTheKeyAndWaitsForAName();
    void newGroupCreatesWithTheChoiceAndOfflineContactsToo();
    void joiningTakesAWholeKeyAndKnowsTheGroupsInTheList();
    void aPersonsIdInTheKeyFieldStaysAsItCame();
    void aLinkOfOursThatDoesNotOpenSaysTheKeyIsBad();
    void hexPastAKeyStaysAsItCameAndSaysTheKeyIsBad();
    void aTextWithMoreThanHexInItStaysAsItCame();
    void aKeyInFullWidthCharactersJoins();
    void fullWidthCharactersTypedGoInAsTheOrdinaryOnes();
    void joiningTakesAPasswordOfAtMost32Bytes();
    void aGroupThatRefusedOurPasswordIsJoinedAgainWithAnother();
    void inviteListKeepsTheChoiceByKey();
    void inviteListShowsWhoIsInTheGroupAlready();
    void readOnlyBarTakesThePlaceOfTheField();
    void composerOffersTheEmojiAtTheEndOfTheField();
    void composerSendSaysSaveWhileANoteIsEdited();
    void composerRecordsAVoiceNoteInPlaceOfTheField();
    void composerPausesAVoiceNoteAndLetsItGoOn();
    void composerWrapsALongHintWithoutWideningTheColumn();
    void dossierSaysTheRoleAndListsTheMembers();
    void dossierSetsYourNameInTheGroup();
    void dossierAsksForNoNameTheRulesRefuse();
    void dossierOffersRenameWhereTheRoleMayButNotForTheCommunity();
    void theFounderChangesTheSettingsAndTheMembersReadThem();
    void theSettingsShowWhatTheGroupHoldsUntilItTakesAChange();
    void aPasswordIsSavedOnlyWhenItFits();
    void aMemberLimitIsANumberFrom1To65535();
    void theSettingsWaitWhileTheGroupIsDisconnected();
    void thePasswordAndTheLimitComeRightAfterWhoCanJoin();
    void theSettingsSayWhatTheViewVectorsSay();
    void aJoinThatWaitsSaysWhoToAskForAnInvitation();
    void thePasswordPromptTakesWhatFitsAndJoins();
    void aGroupThatNeverSyncedSharesNoKey();
    void theSettingsAMemberReadsStandWhole();
    void aMemberIsToldWhoWritesInTheGroup();
    void theHistoryIsClearedAndItsServiceMessagesRemovedOnceAsked();
    void memberMenuIsTheSameFromTheRowAndFromTheirName();
    void theMemberMenuFollowsRuleTwoAndOpensThePageAndTheBot();
    void theMembersOwnPageSaysTheirKeyTheirLinkAndTheirItems();
    void leavingAsksWhetherTheHistoryStays();
    void aGroupWeLeftShowsItsKeyItsMembersAndDelete();
    void anOpenGroupSharesItsLinkUnderItsKey();
    void aGroupWeLeftSharesItsLinkAndItsQrCode();
    void theLinkSaysUnderItThatThePasswordIsNotInIt();
    void theLinkOfAGroupCarriesItsNameIntoItsInvitationAndItsFile();
    void aGroupByInvitationOnlySharesNoKeyAndItsFounderOpensIt();
    void aContactsPrivateConversationShowsNoKeyInTheGroup();
    void privateThreadTellsAnObserverWhyItCannotAnswer();
    void privateThreadSendsAtMost1371Bytes();
    void aPrivateMessageThatWaitsSaysItIsInTransit();
    void theDossierSaysNoPresenceWhileOurNodeIsNotOnline();
    void aMemberWithAContactWearsTheirPhotoOnEveryTile();
    void yourOwnRowWearsYourTileInInk();
    void mentionListTakesTheKeysOfTheFieldWhileItShows();
    void aChangeOfPresenceLeavesTheDossierWhereItWasScrolled();
    void aMemberWhoComesAboveTheScreenMovesNoRowOnIt();
    void theMemberOnTopWhoGoesOfflineTakesTheScreenNowhere();
    void theSearchOfTheMembersStaysWhileTheDossierIsOpen();
    void theMembersNotSeenForLongStandUnderTheirHeading();
    void theDossierSaysTheGroupsWallpaperAfterNotifications();
    void aMemberKnownFromBeforeIsOfferedWhatAKeyAllowsAndKeepsTheFocus();
    void aRowKeptThroughANewLanguageSaysItAndTurnsWithIt();
    void historyForNewMembersIsTheFoundersChoiceWithItsNote();
    void autoDeleteMyMessagesStandsAfterTheHistoryForEveryWriter();
    void aListHiddenFromUsShowsTheFounderTheModeratorsAndYou();
    void hideTheMemberListIsTheSwitchOfTheFounderAndTheModerators();
    void aMemberTheListHidesHasNoAddToContactsAndAShorterKeyNote();
};

void TestAirGroupViews::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

/**
 * Every opening starts with Open to anyone with the group key chosen (0.2.56), and Create says why
 * it waits. By invitation only stays to be chosen, and says that the key lets nobody in.
 */
void TestAirGroupViews::newGroupStartsOpenToAnyoneWithTheKeyAndWaitsForAName()
{
    Window window;
    window.panel->openCreate();
    QVERIFY(window.panel->isOpen());
    auto* const inviteOnly = part<QAbstractButton>(window.panel.get(), "newGroupInviteOnly");
    auto* const open = part<QAbstractButton>(window.panel.get(), "newGroupOpen");
    QVERIFY(open->isChecked());
    QVERIFY(!inviteOnly->isChecked());
    QVERIFY(inviteOnly->isEnabled());
    QCOMPARE(inviteOnly->accessibleDescription(),
             AirStrings::groupPrivacyNote(Air::GroupPrivacy::InviteOnly));
    auto* const create = part<AirButton>(window.panel.get(), "newGroupCreate");
    auto* const why = part<QLabel>(window.panel.get(), "newGroupWhy");
    QVERIFY(!create->isEnabled());
    QCOMPARE(why->text(), AirStrings::text(Text::NewGroupNameFirst));
    QVERIFY(window.shows("newGroupWhy"));

    // A pasted line break becomes a space: the name is one line.
    auto* const name = part<AirTextField>(window.panel.get(), "newGroupName");
    QVERIFY(name->edit()->hasFocus() || !QApplication::focusWidget());
    name->edit()->setFocus();
    QApplication::clipboard()->setText(QStringLiteral("Book\nclub"));
    name->edit()->paste();
    QCOMPARE(name->text(), QStringLiteral("Book club"));
    QVERIFY(create->isEnabled());
    QVERIFY(!window.shows("newGroupWhy"));

    // Past 48 bytes the name cannot go, and Enter does not create it.
    name->edit()->insertPlainText(QString(40, QLatin1Char('a')));
    QVERIFY(!create->isEnabled());
    QCOMPARE(why->text(), AirStrings::text(Text::NewGroupNameTooLong));
    int requests = 0;
    QObject::connect(window.panel.get(), &AirNewGroup::createRequested, window.panel.get(),
                     [&requests] { ++requests; });
    QTest::keyClick(name->edit(), Qt::Key_Return);
    QCOMPARE(requests, 0);

    // The other choice, then closed and opened again: the panel is fresh.
    inviteOnly->click();
    QVERIFY(inviteOnly->isChecked());
    QVERIFY(!open->isChecked());
    window.panel->close();
    QVERIFY(!window.panel->isOpen());
    window.panel->openCreate();
    QCOMPARE(name->text(), QString());
    QVERIFY(open->isChecked());
    QVERIFY(!inviteOnly->isChecked());
    QVERIFY(!create->isEnabled());
}

/** Create hands over the name, the choice and the contacts chosen, those offline too (0.2.60). */
void TestAirGroupViews::newGroupCreatesWithTheChoiceAndOfflineContactsToo()
{
    Window window;
    // "To new group" in Mariam's menu: she comes chosen.
    window.panel->openCreate(window.contacts.at(0).publicKey.toLower());
    auto* const create = part<AirButton>(window.panel.get(), "newGroupCreate");
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 1));

    // Those online first, then by name. Yusuf is offline: he can be chosen, and his row says
    // that the invitation waits for him.
    QList<QAbstractButton*> rows = window.inviteRows();
    QCOMPARE(rows.size(), 3);
    QCOMPARE(rows.at(0)->accessibleName(), QStringLiteral("Ibrahim Aliev"));
    QCOMPARE(rows.at(1)->accessibleName(), QStringLiteral("Mariam Hasanova"));
    QCOMPARE(rows.at(2)->accessibleName(), QStringLiteral("Yusuf Karimov"));
    QVERIFY(!rows.at(0)->isChecked());
    QVERIFY(rows.at(1)->isChecked());
    QVERIFY(rows.at(2)->isEnabled());
    QVERIFY(rows.at(1)->accessibleDescription().isEmpty());
    QCOMPARE(rows.at(2)->accessibleDescription(), AirStrings::text(Text::InviteWhenOnline));

    rows.at(0)->click();
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 2));
    rows.at(0)->click();
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 1));
    rows.at(2)->click();
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 2));

    QString createdName;
    Air::GroupPrivacy createdPrivacy = Air::GroupPrivacy::Open;
    QVector<Air::InviteCandidate> invited;
    int requests = 0;
    QObject::connect(window.panel.get(), &AirNewGroup::createRequested, window.panel.get(),
                     [&](const QString& name, Air::GroupPrivacy privacy,
                         const QVector<Air::InviteCandidate>& chosen) {
                         ++requests;
                         createdName = name;
                         createdPrivacy = privacy;
                         invited = chosen;
                     });
    part<QAbstractButton>(window.panel.get(), "newGroupInviteOnly")->click();
    auto* const name = part<AirTextField>(window.panel.get(), "newGroupName");
    name->edit()->setFocus();
    QTest::keyClicks(name->edit(), QStringLiteral("  Book  club "));
    QVERIFY(create->isEnabled());
    create->click();
    QCOMPARE(requests, 1);
    QCOMPARE(createdName, QStringLiteral("Book club"));
    QCOMPARE(createdPrivacy, Air::GroupPrivacy::InviteOnly);
    QCOMPARE(invited.size(), 2);
    QCOMPARE(invited.at(0).name, QStringLiteral("Mariam Hasanova"));
    QCOMPARE(invited.at(1).name, QStringLiteral("Yusuf Karimov"));
    QVERIFY(!invited.at(1).online);

    // toxcore refused it: the form stays as it was, with the reason.
    window.panel->createFailed();
    QVERIFY(window.panel->isOpen());
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::NewGroupFailed)));
    QCOMPARE(name->text(), QStringLiteral("  Book  club "));

    // Mariam goes offline before Create: she stays chosen, her invitation will wait too.
    window.contacts[0].online = false;
    window.panel->refreshCandidates();
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 2));
    rows = window.inviteRows();
    QCOMPARE(rows.size(), 3);
    QCOMPARE(rows.at(1)->accessibleName(), QStringLiteral("Mariam Hasanova"));
    QVERIFY(rows.at(1)->isEnabled());
    QVERIFY(rows.at(1)->isChecked());

    // Yusuf is gone from toxcore, with no friend number: nothing to send it over, he is let go.
    window.contacts[1].friendId = -1;
    window.panel->refreshCandidates();
    QCOMPARE(create->text(), AirStrings::text(Text::NewGroupCreateInvite, 1));
    rows = window.inviteRows();
    QCOMPARE(rows.at(2)->accessibleName(), QStringLiteral("Yusuf Karimov"));
    QVERIFY(!rows.at(2)->isEnabled());
    QVERIFY(rows.at(2)->accessibleDescription().isEmpty());
}

/** The key field takes a key in any usual shape; a group in the list opens instead of joining. */
void TestAirGroupViews::joiningTakesAWholeKeyAndKnowsTheGroupsInTheList()
{
    Window window;
    window.panel->openJoin(QStringLiteral("khandaq:group:") + groupKey.toLower());
    QVERIFY(window.panel->isOpen());
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    QCOMPARE(key->text(), Air::keyGroups(groupKey).join(QLatin1Char(' ')));
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(join->isEnabled());
    QVERIFY(!window.shows("joinGroupOpen"));
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& joined) { joins.append(joined); });
    join->click();
    QCOMPARE(joins, QStringList{groupKey});

    // A part of a key waits, and says what a key is.
    window.panel->openJoin(groupKey.left(20));
    QVERIFY(!join->isEnabled());
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));

    // Creating and joining are one panel: the links go between the two pages.
    part<AirButton>(window.panel.get(), "joinGroupCreateLink")->click();
    QVERIFY(window.shows("newGroupName"));
    QVERIFY(!window.shows("joinGroupKey"));
    part<AirButton>(window.panel.get(), "newGroupJoinLink")->click();
    QVERIFY(window.shows("joinGroupKey"));
    QCOMPARE(key->text(), QString());

    // The group is in the list already: it opens instead.
    window.groups.append(groupKey);
    window.panel->openJoin(groupKey);
    QVERIFY(!join->isEnabled());
    QVERIFY(window.shows("joinGroupOpen"));
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinAlready)));
    QStringList opens;
    QObject::connect(window.panel.get(), &AirNewGroup::openGroupRequested, window.panel.get(),
                     [&opens](const QString& opened) { opens.append(opened); });
    part<AirButton>(window.panel.get(), "joinGroupOpen")->click();
    QCOMPARE(opens, QStringList{groupKey});
    QVERIFY(!window.panel->isOpen());
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): a person's whole ID, bare, in groups of four, after
 * tox: or in their link, stays in the key field as it came, from any opening and from Paste, and
 * Join waits: New contact reads it as theirs, never as the key of a group (the phones' PERSON_ID).
 * A key typed over it goes into groups again.
 */
void TestAirGroupViews::aPersonsIdInTheKeyFieldStaysAsItCame()
{
    // The words of Android's air_join_key_person.
    QCOMPARE(QString::fromUtf8(AirStrings::source(Text::JoinKeyPerson)),
             QStringLiteral("This is a person's ID, not a group key. ")
                 + QStringLiteral("A person is added with New contact."));
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& joined) { joins.append(joined); });
    const QStringList people{personLink, personAppLink, QStringLiteral("tox:") + personId, personId,
                             Air::groupedHex(personId)};
    for (const QString& person : people) {
        window.panel->openJoin(person);
        QCOMPARE(key->text(), person);
        QVERIFY(!join->isEnabled());
        QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyPerson)));
        QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
        join->click();
        QTest::keyClick(key->edit(), Qt::Key_Return);
        QVERIFY(joins.isEmpty());

        // Pasted over the start of a key, it takes the place of what was there.
        key->setText(groupKey.left(8));
        QApplication::clipboard()->setText(person);
        key->edit()->paste();
        QCOMPARE(key->text(), person);
        QVERIFY(!join->isEnabled());
    }

    // A key typed over it goes into groups of four again.
    key->edit()->setFocus();
    key->edit()->selectAll();
    QTest::keyClicks(key->edit(), groupKey.left(9).toLower());
    QCOMPARE(key->text(), Air::groupedHex(groupKey.left(9)));
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 6): a link of ours that does not open, damaged, cut short
 * or of a newer version, gives no key, though its body holds one: it stays as it came, and Join
 * waits with the words of a key that is not one. The same group's link of today gives its key.
 */
void TestAirGroupViews::aLinkOfOursThatDoesNotOpenSaysTheKeyIsBad()
{
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    // The group is in the list: a key taken out of these would offer to open it.
    window.groups.append(groupKey);
    const QStringList refused{damagedGroupLink,
                              QStringLiteral("https://khandaq.org/g#1.") + groupKey, newerGroupLink,
                              QStringLiteral("tox:") + groupKey + QStringLiteral("ABCD")};
    for (const QString& link : refused) {
        window.panel->openJoin(link);
        QCOMPARE(key->text(), link);
        QVERIFY(!join->isEnabled());
        QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
        QVERIFY(!window.shows("joinGroupOpen"));
    }

    window.groups.clear();
    window.panel->openJoin(namedGroupLink);
    QCOMPARE(key->text(), Air::keyGroups(groupKey).join(QLatin1Char(' ')));
    QVERIFY(join->isEnabled());
    QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): hex past a key's 64 characters that is not a person's
 * whole 76, opened, pasted or typed, stays in the key field as it came, and Join waits with the
 * words of a key that is not one (Android's NOT_KEY); the field took its first 64 once. Taken
 * back to 64, it is the key again.
 */
void TestAirGroupViews::hexPastAKeyStaysAsItCameAndSaysTheKeyIsBad()
{
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& joined) { joins.append(joined); });
    const QString more = groupKey + personId;
    for (const int length : {65, 75, 77, 140}) {
        const QString hex = more.left(length);
        for (const QString& text : {hex, Air::groupedHex(hex)}) {
            window.panel->openJoin(text);
            QCOMPARE(key->text(), text);
            QVERIFY(!join->isEnabled());
            QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
            QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinKeyPerson)));
            join->click();
            QTest::keyClick(key->edit(), Qt::Key_Return);
            QVERIFY(joins.isEmpty());

            // Pasted over the start of a key, it takes the place of what was there.
            key->setText(groupKey.left(8));
            QApplication::clipboard()->setText(text);
            key->edit()->paste();
            QCOMPARE(key->text(), text);
            QVERIFY(!join->isEnabled());
        }
    }

    // One more character typed after a whole key stays, and Join waits; taken back, the key joins.
    window.panel->openJoin(groupKey);
    const QString grouped = Air::keyGroups(groupKey).join(QLatin1Char(' '));
    QCOMPARE(key->text(), grouped);
    QVERIFY(join->isEnabled());
    key->edit()->setFocus();
    key->edit()->moveCursor(QTextCursor::End);
    QTest::keyClicks(key->edit(), QStringLiteral("A"));
    QCOMPARE(key->text(), grouped + QStringLiteral("A"));
    QVERIFY(!join->isEnabled());
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
    QTest::keyClick(key->edit(), Qt::Key_Backspace);
    QCOMPARE(key->text(), grouped);
    QVERIFY(join->isEnabled());
    QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
}

namespace {
/** Hex typed full width, as a Chinese or Japanese keyboard gives it: U+FF10 for 0, U+FF21 for A. */
QString fullWidth(const QString& hex, bool lower = false)
{
    QString wide;
    for (const QChar c : hex) {
        const bool digit = c >= QLatin1Char('0') && c <= QLatin1Char('9');
        const int first = digit ? 0xFF10 : (lower ? 0xFF41 : 0xFF21);
        const int offset = c.unicode() - (digit ? '0' : 'A');
        wide.append(QChar(static_cast<char16_t>(first + offset)));
    }
    return wide;
}
} // namespace

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): as on both phones (AirGroupKeyVerdict.of), a text with
 * more than hex in it that holds no link of a group of today or of a person gives no key, though a
 * key or an ID stands in it: a sentence around one, a full stop after one, an invisible character
 * inside one, a prefix that is not a group's, another site's address, words. Opened or pasted, it
 * stays in the key field as it came, and Join waits with the words of a key that is not one;
 * letters past F typed after the start of a key stay too. Before, the field took the key or the ID
 * out of such a text.
 */
void TestAirGroupViews::aTextWithMoreThanHexInItStaysAsItCame()
{
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    // The group is in the list: a key taken out of these would offer to open it.
    window.groups.append(groupKey);
    const QStringList texts{
        QStringLiteral("the key: ") + groupKey + QStringLiteral(", join us"),
        groupKey + QLatin1Char('.'),
        QStringLiteral("my ID: ") + personId,
        groupKey.left(32) + QChar(0x200D) + groupKey.mid(32),
        QChar(0xFEFF) + groupKey,
        QStringLiteral("tox:") + groupKey,
        QStringLiteral("khandaq:") + groupKey,
        QStringLiteral("tox-id:") + personId,
        QStringLiteral("https://example.org/g#1.") + groupKey + QStringLiteral(".AF2188"),
        QStringLiteral("Hiking club")};
    for (const QString& text : texts) {
        window.panel->openJoin(text);
        QCOMPARE(key->text(), text);
        QVERIFY(!join->isEnabled());
        QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
        QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinKeyPerson)));
        QVERIFY(!window.shows("joinGroupOpen"));

        // Pasted over the start of a key, it takes the place of what was there.
        key->setText(groupKey.left(8));
        QApplication::clipboard()->setText(text);
        key->edit()->paste();
        QCOMPARE(key->text(), text);
        QVERIFY(!join->isEnabled());
    }

    // Letters past F typed after the start of a key stay, and go with Backspace.
    window.panel->openJoin(groupKey.left(8));
    const QString start = Air::groupedHex(groupKey.left(8));
    QCOMPARE(key->text(), start);
    key->edit()->setFocus();
    key->edit()->moveCursor(QTextCursor::End);
    QTest::keyClicks(key->edit(), QStringLiteral("xyz"));
    QCOMPARE(key->text(), start + QStringLiteral("xyz"));
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinKeyBad)));
    for (int i = 0; i < 3; ++i) {
        QTest::keyClick(key->edit(), Qt::Key_Backspace);
    }
    QCOMPARE(key->text(), start);
}

/**
 * KHANDAQ (GRP-30): the full-width letters and digits of a Chinese or Japanese keyboard are the
 * ordinary ones, as on both phones: a key in them, in upper or lower case, with ideographic spaces
 * between its groups, opened or pasted, goes into the key field in groups of four and joins, and
 * a group in the list opens. Before, the field took nothing of them.
 */
void TestAirGroupViews::aKeyInFullWidthCharactersJoins()
{
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& joined) { joins.append(joined); });
    const QString grouped = Air::keyGroups(groupKey).join(QLatin1Char(' '));
    const QString wide = fullWidth(groupKey);
    window.panel->openJoin(wide);
    QCOMPARE(key->text(), grouped);
    QVERIFY(join->isEnabled());
    join->click();
    QCOMPARE(joins, QStringList{groupKey});

    // Pasted over the start of a key, it takes the place of what was there.
    window.panel->openJoin();
    const QStringList pasted{fullWidth(groupKey, true), Air::keyGroups(wide).join(QChar(0x3000))};
    for (const QString& text : pasted) {
        key->setText(groupKey.left(8));
        QApplication::clipboard()->setText(text);
        key->edit()->paste();
        QCOMPARE(key->text(), grouped);
        QVERIFY(join->isEnabled());
    }

    // The group is in the list already: it opens instead.
    window.groups.append(groupKey);
    window.panel->openJoin(wide);
    QVERIFY(!join->isEnabled());
    QVERIFY(window.shows("joinGroupOpen"));
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinAlready)));
}

/**
 * KHANDAQ (GRP-30): full-width letters and digits typed one by one, as the input method of a
 * Chinese or Japanese keyboard commits them, or pasted as the rest of a key, go into the key field
 * as the ordinary ones, in groups of four with the caret after the last, and the whole key joins.
 * Before, the field kept none of them.
 */
void TestAirGroupViews::fullWidthCharactersTypedGoInAsTheOrdinaryOnes()
{
    Window window;
    window.panel->openJoin();
    auto* const key = part<AirTextField>(window.panel.get(), "joinGroupKey");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(key);
    QVERIFY(join);
    key->edit()->setFocus();
    for (const QChar c : fullWidth(groupKey.left(9), true)) {
        QInputMethodEvent commit;
        commit.setCommitString(QString(c));
        QApplication::sendEvent(key->edit(), &commit);
    }
    QCOMPARE(key->text(), Air::groupedHex(groupKey.left(9)));
    QCOMPARE(key->edit()->textCursor().position(), key->text().size());
    QVERIFY(!join->isEnabled());

    // The rest of the key pasted after it goes on from there.
    QApplication::clipboard()->setText(fullWidth(groupKey.mid(9)));
    key->edit()->moveCursor(QTextCursor::End);
    key->edit()->paste();
    QCOMPARE(key->text(), Air::groupedHex(groupKey));
    QVERIFY(join->isEnabled());
}

/** KHANDAQ (parity GRP-05): a group is joined with its password, which no later opening keeps. */
void TestAirGroupViews::joiningTakesAPasswordOfAtMost32Bytes()
{
    Window window;
    window.panel->openJoin(groupKey);
    auto* const password = part<AirSecretField>(window.panel.get(), "joinGroupPassword");
    auto* const note = part<QLabel>(window.panel.get(), "joinGroupPasswordNote");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(window.shows("joinGroupPassword"));
    QCOMPARE(note->text(), AirStrings::text(Text::JoinPasswordNote));
    QCOMPARE(password->edit()->echoMode(), QLineEdit::Password);
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& key, const QString& typed) {
                         joins << key << typed;
                     });
    // None is none.
    join->click();
    QCOMPARE(joins, (QStringList{groupKey, QString()}));
    joins.clear();

    QTest::keyClicks(password->edit(), QString(33, QLatin1Char('a')));
    QVERIFY(!join->isEnabled());
    QCOMPARE(note->text(), AirStrings::text(Text::GroupPasswordTooLong));
    // 17 letters of two bytes each are 34 bytes: too long, though they are fewer than 32.
    password->clear();
    password->edit()->insert(QString(17, QChar(0x0439)));
    QVERIFY(!join->isEnabled());
    QCOMPARE(note->text(), AirStrings::text(Text::GroupPasswordTooLong));
    QTest::keyClick(password->edit(), Qt::Key_Return);
    QVERIFY(joins.isEmpty());

    // The ends are cleaned, and Enter joins.
    password->clear();
    QTest::keyClicks(password->edit(), QStringLiteral("  open sesame "));
    QVERIFY(join->isEnabled());
    QCOMPARE(note->text(), AirStrings::text(Text::JoinPasswordNote));
    QTest::keyClick(password->edit(), Qt::Key_Return);
    QCOMPARE(joins, (QStringList{groupKey, QStringLiteral("open sesame")}));

    // The next opening has none of it.
    window.panel->close();
    window.panel->openJoin(groupKey);
    QCOMPARE(password->text(), QString());
}

/** KHANDAQ (parity GRP-05): the only group in the list joining by key takes. */
void TestAirGroupViews::aGroupThatRefusedOurPasswordIsJoinedAgainWithAnother()
{
    Window window;
    window.groups.append(groupKey);
    window.panel->openJoin(groupKey);
    auto* const password = part<AirSecretField>(window.panel.get(), "joinGroupPassword");
    auto* const join = part<AirButton>(window.panel.get(), "joinGroupJoin");
    QVERIFY(!join->isEnabled());
    QVERIFY(!window.shows("joinGroupPassword"));
    window.panel->close();

    window.refused.append(groupKey);
    window.panel->openJoin(groupKey);
    QVERIFY(window.shows("joinGroupPassword"));
    QVERIFY(window.shows("joinGroupOpen"));
    QVERIFY(showsText(window.panel.get(), AirStrings::text(Text::JoinAsksPassword)));
    QVERIFY(!showsText(window.panel.get(), AirStrings::text(Text::JoinAlready)));
    // No password is no other password.
    QVERIFY(!join->isEnabled());
    QStringList joins;
    QObject::connect(window.panel.get(), &AirNewGroup::joinRequested, window.panel.get(),
                     [&joins](const QString& key, const QString& typed) {
                         joins << key << typed;
                     });
    QTest::keyClicks(password->edit(), QStringLiteral("sesame"));
    QVERIFY(join->isEnabled());
    join->click();
    QCOMPARE(joins, (QStringList{groupKey, QStringLiteral("sesame")}));
}

/** A friend number is a slot of one session: the choice goes by key, and only while online. */
void TestAirGroupViews::inviteListKeepsTheChoiceByKey()
{
    QWidget host;
    host.resize(400, 600);
    auto* const list = new AirInviteList(&host);
    list->setGeometry(0, 0, 352, 600);
    host.show();
    QVector<Air::InviteCandidate> contacts = {candidate(0, QStringLiteral("Amina"), true),
                                              candidate(1, QStringLiteral("Bilal"), true),
                                              candidate(2, QStringLiteral("Yusuf"), false)};
    list->setCandidates(contacts);
    QSignalSpy choices(list, &AirInviteList::choiceChanged);
    list->choose(contacts.at(1).publicKey);
    QCOMPARE(list->chosen().size(), 1);
    QCOMPARE(list->chosen().first().name, QStringLiteral("Bilal"));
    // Yusuf is offline: he is chosen as well, his invitation waits for him (0.2.60). Twice is once.
    list->choose(contacts.at(2).publicKey);
    QCOMPARE(list->chosen().size(), 2);
    QCOMPARE(list->chosen().last().name, QStringLiteral("Yusuf"));
    QCOMPARE(choices.count(), 2);
    list->choose(contacts.at(2).publicKey);
    QCOMPARE(choices.count(), 2);

    // The same contacts again: nothing is rebuilt, the choice stays.
    const QList<QAbstractButton*> before =
        list->findChildren<QAbstractButton*>(QStringLiteral("inviteRow"));
    list->setCandidates(contacts);
    QCOMPARE(list->findChildren<QAbstractButton*>(QStringLiteral("inviteRow")), before);
    QCOMPARE(choices.count(), 2);

    // A new session gives Bilal another friend number: the choice follows his key.
    contacts[1].friendId = 7;
    list->setCandidates(contacts);
    QCOMPARE(list->chosen().size(), 2);
    QCOMPARE(list->chosen().first().friendId, 7);

    // Bilal goes offline: he stays chosen, his invitation will wait.
    contacts[1].online = false;
    list->setCandidates(contacts);
    QCOMPARE(list->chosen().size(), 2);
    QCOMPARE(choices.count(), 2);

    // Yusuf is gone from toxcore, with no friend number: the choice lets him go.
    contacts[2].friendId = -1;
    list->setCandidates(contacts);
    QCOMPARE(list->chosen().size(), 1);
    QCOMPARE(list->chosen().first().name, QStringLiteral("Bilal"));
    QCOMPARE(choices.count(), 3);
    QCOMPARE(choices.last().at(0).toInt(), 1);

    // From eight contacts on, a search by name.
    auto* const search = part<AirTextField>(list, "inviteSearch");
    QVERIFY(!search->isVisibleTo(list));
    for (int index = 3; index < 8; ++index) {
        Air::InviteCandidate more = candidate(index, QStringLiteral("Contact %1").arg(index), true);
        more.publicKey = QString::number(index).repeated(64);
        contacts.append(more);
    }
    list->setCandidates(contacts);
    QVERIFY(search->isVisibleTo(list));
    search->edit()->setFocus();
    QTest::keyClicks(search->edit(), QStringLiteral("amina"));
    const QList<QAbstractButton*> found =
        list->findChildren<QAbstractButton*>(QStringLiteral("inviteRow"));
    QCOMPARE(found.size(), 1);
    QCOMPARE(found.first()->accessibleName(), QStringLiteral("Amina"));
}

/**
 * KHANDAQ (29.11.2026, inbox #70): a contact in the group already stays in the list, after those
 * who can be chosen, says so and cannot be chosen; one chosen who turns out to be in it is let go,
 * as the list is open when the packet comes, and one no longer in it can be chosen again.
 */
void TestAirGroupViews::inviteListShowsWhoIsInTheGroupAlready()
{
    QWidget host;
    host.resize(400, 600);
    auto* const list = new AirInviteList(&host);
    list->setGeometry(0, 0, 352, 600);
    host.show();
    QVector<Air::InviteCandidate> contacts = {candidate(0, QStringLiteral("Amina"), true),
                                              candidate(1, QStringLiteral("Bilal"), false)};
    contacts[0].alreadyMember = true;
    list->setCandidates(contacts);
    QList<QAbstractButton*> rows =
        list->findChildren<QAbstractButton*>(QStringLiteral("inviteRow"));
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows.at(0)->accessibleName(), QStringLiteral("Bilal"));
    QCOMPARE(rows.at(0)->accessibleDescription(), AirStrings::text(Text::InviteWhenOnline));
    QVERIFY(rows.at(0)->isEnabled());
    QCOMPARE(rows.at(1)->accessibleName(), QStringLiteral("Amina"));
    QCOMPARE(rows.at(1)->accessibleDescription(), AirStrings::text(Text::InviteAlreadyMember));
    QVERIFY(!rows.at(1)->isEnabled());

    // Neither a click nor a choice takes her.
    QSignalSpy choices(list, &AirInviteList::choiceChanged);
    QTest::mouseClick(rows.at(1), Qt::LeftButton);
    list->choose(contacts.at(0).publicKey);
    QVERIFY(list->chosen().isEmpty());
    QCOMPARE(choices.count(), 0);

    // Bilal is chosen, and then found in the group too: he is let go.
    list->choose(contacts.at(1).publicKey);
    QCOMPARE(list->chosen().size(), 1);
    contacts[1].alreadyMember = true;
    list->setCandidates(contacts);
    QVERIFY(list->chosen().isEmpty());
    QCOMPARE(choices.count(), 2);
    QCOMPARE(choices.last().at(0).toInt(), 0);

    // Amina is not in the group any more: she can be chosen again.
    contacts[0].alreadyMember = false;
    list->setCandidates(contacts);
    rows = list->findChildren<QAbstractButton*>(QStringLiteral("inviteRow"));
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows.first()->accessibleName(), QStringLiteral("Amina"));
    QVERIFY(rows.first()->isEnabled());
    QVERIFY(rows.first()->accessibleDescription().isEmpty());
    list->choose(contacts.at(0).publicKey);
    QCOMPARE(list->chosen().size(), 1);
    QCOMPARE(list->chosen().first().name, QStringLiteral("Amina"));
}

/** An observer sees why they cannot write and whom to ask; the field comes back with the right. */
void TestAirGroupViews::readOnlyBarTakesThePlaceOfTheField()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const composer = new AirComposer(field, &host);
    composer->setGeometry(0, 0, 700, 300);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const bar = part<QWidget>(composer, "composerReadOnly");
    auto* const ask = part<AirButton>(composer, "composerReadOnlyAction");
    QVERIFY(!composer->isReadOnly());
    QVERIFY(!bar->isVisible());
    QVERIFY(field->isVisible());
    // The composer draws the field's frame itself.
    QVERIFY(paintsOnItsOwn(composer));

    const QString why = AirStrings::groupReadOnlyText(Air::ComposeRight::Observer);
    QVERIFY(!why.isEmpty());
    composer->setReadOnly(why, AirStrings::groupAskText(Air::ComposeRight::Observer));
    QVERIFY(composer->isReadOnly());
    QVERIFY(bar->isVisible());
    QVERIFY(!field->isVisible());
    // No frame of the hidden field under the bar, whose edge would show around its corners.
    QVERIFY(!paintsOnItsOwn(composer));
    QCOMPARE(bar->accessibleName(), why);
    QCOMPARE(ask->text(), AirStrings::text(Text::GroupAskModerator));
    QVERIFY(ask->isEnabled());
    auto* const waitReason = part<QLabel>(composer, "composerReadOnlyWhy");
    QVERIFY(!waitReason->isVisible());
    QSignalSpy asks(composer, &AirComposer::readOnlyActionRequested);
    ask->click();
    QCOMPARE(asks.count(), 1);

    // Nobody known to ask: the button stays and says why it waits, under it.
    composer->setReadOnly(why, AirStrings::groupAskText(Air::ComposeRight::ModeratorsOnly),
                          AirStrings::text(Text::GroupAskNobody));
    QVERIFY(ask->isVisible());
    QVERIFY(!ask->isEnabled());
    QCOMPARE(ask->toolTip(), AirStrings::text(Text::GroupAskNobody));
    QVERIFY(waitReason->isVisible());
    QCOMPARE(waitReason->text(), AirStrings::text(Text::GroupAskNobody));
    QVERIFY(waitReason->geometry().top() > ask->geometry().bottom());

    // An observer: toxcore refuses their private messages too.
    composer->setReadOnly(why, AirStrings::groupAskText(Air::ComposeRight::Observer),
                          AirStrings::groupAskUnavailableText(Air::ComposeRight::Observer, false));
    QVERIFY(!ask->isEnabled());
    QCOMPARE(waitReason->text(), AirStrings::text(Text::GroupObserverNoPrivate));

    // Only the founder writes: the founder is the one to ask.
    composer->setReadOnly(AirStrings::groupReadOnlyText(Air::ComposeRight::FounderOnly),
                          AirStrings::groupAskText(Air::ComposeRight::FounderOnly));
    QCOMPARE(ask->text(), AirStrings::text(Text::GroupAskFounder));
    QVERIFY(ask->isEnabled());
    QVERIFY(!waitReason->isVisible());

    composer->setReadOnly(QString(), QString());
    QVERIFY(!composer->isReadOnly());
    QVERIFY(!bar->isVisible());
    QVERIFY(field->isVisible());
    QVERIFY(paintsOnItsOwn(composer));
}

/**
 * KHANDAQ (0.2.60): users could not send emoji from the computer. The button sits between the field
 * and Send, in the Tab order too, and asks for the choice above itself; it goes with the field.
 */
void TestAirGroupViews::composerOffersTheEmojiAtTheEndOfTheField()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const composer = new AirComposer(field, &host);
    composer->setGeometry(0, 0, 700, 300);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const emoji = part<QAbstractButton>(composer, "composerEmoji");
    auto* const attach = part<QAbstractButton>(composer, "composerAttach");
    QVERIFY(emoji->isVisible());
    QCOMPARE(emoji->accessibleName(), AirStrings::text(Text::ComposeEmoji));
    QCOMPARE(emoji->toolTip(), AirStrings::text(Text::ComposeEmoji));
    const QRect fieldBox(field->mapTo(composer, QPoint()), field->size());
    const QRect emojiBox(emoji->mapTo(composer, QPoint()), emoji->size());
    const QRect attachBox(attach->mapTo(composer, QPoint()), attach->size());
    QVERIFY(attachBox.right() < fieldBox.left());
    QVERIFY(fieldBox.right() < emojiBox.left());
    // Tab goes from the field (past its own viewport) to the emoji: the order the row shows.
    QWidget* next = field->nextInFocusChain();
    while (next && field->isAncestorOf(next)) {
        next = next->nextInFocusChain();
    }
    QCOMPARE(next, static_cast<QWidget*>(emoji));

    QSignalSpy asks(composer, &AirComposer::emojiRequested);
    emoji->click();
    QCOMPARE(asks.count(), 1);
    QCOMPARE(asks.first().at(0).toPoint(), emoji->mapToGlobal(QPoint(emoji->width() / 2, 0)));

    // A read-only group hides the field and the emoji with it; a build without a set hides it.
    composer->setReadOnly(AirStrings::groupReadOnlyText(Air::ComposeRight::Observer),
                          AirStrings::groupAskText(Air::ComposeRight::Observer));
    QVERIFY(!emoji->isVisible());
    composer->setReadOnly(QString(), QString());
    QVERIFY(emoji->isVisible());
    composer->setEmojiVisible(false);
    QVERIFY(!emoji->isVisible());
}

/** KHANDAQ (beta feedback 2026-11-22): Send reads "Save" while a saved message is edited. */
void TestAirGroupViews::composerSendSaysSaveWhileANoteIsEdited()
{
    QWidget host;
    auto* const composer = new AirComposer(new QTextEdit(), &host);
    auto* const send = part<QAbstractButton>(composer, "composerSend");
    QCOMPARE(send->text(), AirStrings::text(Text::ComposeSend));
    QSignalSpy asks(composer, &AirComposer::sendRequested);
    composer->setSaving(true);
    QCOMPARE(send->text(), AirStrings::text(Text::ComposeSave));
    QVERIFY(send->isEnabled());
    send->click();
    QCOMPARE(asks.count(), 1);
    composer->setSaving(false);
    QCOMPARE(send->text(), AirStrings::text(Text::ComposeSend));
}

/**
 * The microphone follows the emoji (0.2.60). While a note is recorded its bar stands where the
 * field was and the cross where the paperclip was; Send and Enter send the note, the cross and Esc
 * cancel it, and the field comes back with its draft.
 */
void TestAirGroupViews::composerRecordsAVoiceNoteInPlaceOfTheField()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const composer = new AirComposer(field, &host);
    composer->setGeometry(0, 0, 700, 300);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const voice = part<QAbstractButton>(composer, "composerVoice");
    auto* const emoji = part<QAbstractButton>(composer, "composerEmoji");
    auto* const attach = part<QAbstractButton>(composer, "composerAttach");
    auto* const cancel = part<QAbstractButton>(composer, "composerVoiceCancel");
    auto* const send = part<QAbstractButton>(composer, "composerSend");
    auto* const recording = part<QWidget>(composer, "composerRecording");
    auto* const time = part<QLabel>(composer, "composerRecordingTime");
    auto* const bar = part<AirProgressBar>(composer, "composerRecordingBar");
    QVERIFY(voice->isVisible());
    QVERIFY(!cancel->isVisible());
    QVERIFY(!recording->isVisible());
    QCOMPARE(voice->accessibleName(), AirStrings::text(Text::ComposeVoice));
    QCOMPARE(voice->toolTip(), AirStrings::text(Text::ComposeVoice));
    const QRect emojiBox(emoji->mapTo(composer, QPoint()), emoji->size());
    const QRect voiceBox(voice->mapTo(composer, QPoint()), voice->size());
    const QRect sendBox(send->mapTo(composer, QPoint()), send->size());
    QVERIFY(emojiBox.right() < voiceBox.left());
    QVERIFY(voiceBox.right() < sendBox.left());
    // Tab: the emoji, the microphone, Send, as the row shows them.
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    emoji->setFocus();
    QVERIFY(emoji->hasFocus());
    QTest::keyClick(emoji, Qt::Key_Tab);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(voice));
    QTest::keyClick(voice, Qt::Key_Tab);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(send));

    // The microphone asks; the form starts the note.
    QSignalSpy asks(composer, &AirComposer::voiceRequested);
    voice->click();
    QCOMPARE(asks.count(), 1);
    QVERIFY(!composer->isRecording());

    field->setPlainText(QStringLiteral("a draft"));
    field->setFocus();
    composer->setRecording(true);
    QVERIFY(composer->isRecording());
    QVERIFY(recording->isVisible());
    QVERIFY(cancel->isVisible());
    QVERIFY(!field->isVisible());
    QVERIFY(!attach->isVisible());
    QVERIFY(!emoji->isVisible());
    QVERIFY(!voice->isVisible());
    QVERIFY(send->hasFocus());
    QCOMPARE(time->text(), QStringLiteral("0:00"));
    QCOMPARE(cancel->accessibleName(), AirStrings::text(Text::ComposeVoiceCancel));
    const QRect cancelBox(cancel->mapTo(composer, QPoint()), cancel->size());
    const QRect barBox(recording->mapTo(composer, QPoint()), recording->size());
    QVERIFY(cancelBox.right() < barBox.left());
    composer->setRecordingTime(83500, 0.25);
    QCOMPARE(time->text(), QStringLiteral("1:23"));
    QCOMPARE(bar->progress(), 0.25);
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Text::ComposeRecording)));
    QVERIFY(recording->accessibleName().endsWith(QStringLiteral("1:23")));

    QSignalSpy texts(composer, &AirComposer::sendRequested);
    QSignalSpy notes(composer, &AirComposer::voiceSendRequested);
    QSignalSpy cancels(composer, &AirComposer::voiceCancelRequested);
    send->click();
    QCOMPARE(notes.count(), 1);
    QCOMPARE(texts.count(), 0);
    QTest::keyClick(send, Qt::Key_Return);
    QCOMPARE(notes.count(), 2);
    QTest::keyClick(send, Qt::Key_Escape);
    QCOMPARE(cancels.count(), 1);
    cancel->click();
    QCOMPARE(cancels.count(), 2);
    // While Send waits (a group where nobody would get it), Enter does not send the note either.
    composer->setSendBlocked(true);
    QTest::keyClick(composer, Qt::Key_Return);
    QCOMPARE(notes.count(), 2);
    composer->setSendBlocked(false);

    composer->setRecording(false);
    QVERIFY(!composer->isRecording());
    QVERIFY(field->isVisible());
    QVERIFY(attach->isVisible());
    QVERIFY(emoji->isVisible());
    QVERIFY(voice->isVisible());
    QVERIFY(!cancel->isVisible());
    QVERIFY(!recording->isVisible());
    QCOMPARE(field->toPlainText(), QStringLiteral("a draft"));
    send->click();
    QCOMPARE(texts.count(), 1);
    QCOMPARE(notes.count(), 2);

    // A form without the paperclip or the microphone (notes) keeps them hidden after a note.
    composer->setAttachVisible(false);
    composer->setVoiceVisible(false);
    QVERIFY(!voice->isVisible());
    composer->setRecording(true);
    composer->setRecording(false);
    QVERIFY(!attach->isVisible());
    QVERIFY(!voice->isVisible());
    QVERIFY(emoji->isVisible());
}

/**
 * KHANDAQ (beta feedback 2026-11-22): while a note is recorded, a voice note's round button stands
 * where the microphone was: two bars to pause, the triangle to go on, named for each, and the bar
 * says that the recording is paused. A new note starts unpaused.
 */
void TestAirGroupViews::composerPausesAVoiceNoteAndLetsItGoOn()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const composer = new AirComposer(field, &host);
    composer->setGeometry(0, 0, 700, 300);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const pause = part<AirPlayButton>(composer, "composerVoicePause");
    auto* const send = part<QAbstractButton>(composer, "composerSend");
    auto* const recording = part<QWidget>(composer, "composerRecording");
    QVERIFY(!pause->isVisible());

    composer->setRecording(true);
    QVERIFY(pause->isVisible());
    QVERIFY(pause->isEnabled());
    QVERIFY(pause->isPlaying());
    QCOMPARE(pause->accessibleName(), AirStrings::text(Text::ComposeVoicePause));
    QCOMPARE(pause->toolTip(), AirStrings::text(Text::ComposeVoicePause));
    const QRect barBox(recording->mapTo(composer, QPoint()), recording->size());
    const QRect pauseBox(pause->mapTo(composer, QPoint()), pause->size());
    const QRect sendBox(send->mapTo(composer, QPoint()), send->size());
    QVERIFY(barBox.right() < pauseBox.left());
    QVERIFY(pauseBox.right() < sendBox.left());
    // Tab: the cross, the pause, Send.
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    auto* const cancel = part<QAbstractButton>(composer, "composerVoiceCancel");
    cancel->setFocus();
    QTest::keyClick(cancel, Qt::Key_Tab);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(pause));
    QTest::keyClick(pause, Qt::Key_Tab);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(send));

    // The button asks; the form pauses the note and says so.
    QSignalSpy asks(composer, &AirComposer::voicePauseRequested);
    pause->click();
    QCOMPARE(asks.count(), 1);
    QCOMPARE(asks.last().at(0).toBool(), true);
    QVERIFY(pause->isPlaying());
    composer->setRecordingPaused(true);
    QVERIFY(!pause->isPlaying());
    QCOMPARE(pause->accessibleName(), AirStrings::text(Text::ComposeVoiceResume));
    QCOMPARE(pause->toolTip(), AirStrings::text(Text::ComposeVoiceResume));
    composer->setRecordingTime(12000, 0.04);
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Text::ComposeRecordingPaused)));
    QVERIFY(recording->accessibleName().endsWith(QStringLiteral("0:12")));
    QTest::keyClick(pause, Qt::Key_Space);
    QCOMPARE(asks.count(), 2);
    QCOMPARE(asks.last().at(0).toBool(), false);
    composer->setRecordingPaused(false);
    QCOMPARE(pause->accessibleName(), AirStrings::text(Text::ComposeVoicePause));
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Text::ComposeRecording)));
    QVERIFY(!recording->accessibleName().startsWith(
        AirStrings::text(Text::ComposeRecordingPaused)));
    // Enter on the pause sends the note, as from Send.
    QSignalSpy notes(composer, &AirComposer::voiceSendRequested);
    QTest::keyClick(pause, Qt::Key_Return);
    QCOMPARE(notes.count(), 1);
    QCOMPARE(asks.count(), 2);

    // No microphone for the note: nothing to pause.
    composer->setRecordingPaused(false, false);
    QVERIFY(!pause->isEnabled());
    composer->setRecordingPaused(true);
    composer->setRecording(false);
    QVERIFY(!pause->isVisible());
    composer->setRecording(true);
    QVERIFY(pause->isEnabled());
    QVERIFY(pause->isPlaying());
    QCOMPARE(pause->accessibleName(), AirStrings::text(Text::ComposeVoicePause));
    composer->setRecording(false);
}

/**
 * KHANDAQ (inbox #80): the line under the field may not fit the narrowest chat column (beside the
 * list, 775 - 352 px). It wraps, as on the phones, and breaks a word too long for the line as
 * well: long words neither widen the composer nor cut off the words after them. One line, or none,
 * keeps the height it had; more lift the field. (Since task 19A the line names nobody; a long line
 * still comes, in a language with long words or with a long name of a group.)
 */
void TestAirGroupViews::composerWrapsALongHintWithoutWideningTheColumn()
{
    QWidget host;
    auto* const column = new QVBoxLayout(&host);
    column->setContentsMargins(0, 0, 0, 0);
    // The transcript over the composer takes the height the composer leaves.
    column->addStretch(1);
    auto* const field = new QTextEdit();
    auto* const composer = new AirComposer(field, &host);
    column->addWidget(composer);
    host.resize(420, 300);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const hint = part<QLabel>(composer, "composerHint");
    QVERIFY(hint);
    const auto settle = [] {
        // Each layout between the label and the window asks the next one up in an event of its own.
        for (int pass = 0; pass < 8; ++pass) {
            QCoreApplication::processEvents();
        }
    };
    const auto say = [&](const QString& words) {
        composer->setHint(words, Air::ComposeHint::Dot::Transit);
        settle();
    };
    const auto fieldTop = [&] { return field->mapTo(&host, QPoint()).y(); };
    const QString oneLineHint = AirStrings::composeHintText(
        Air::ComposeHint::make(false, true, Air::NetworkState::Connecting));
    const auto waiting = [](const QString& words) {
        return QStringLiteral("Waits in transit: ") + words + QStringLiteral(". It will go on its own");
    };

    say(oneLineHint);
    const int oneLine = composer->height();
    const int top = fieldTop();
    const int narrowest = composer->minimumSizeHint().width();
    composer->setHint(QString(), Air::ComposeHint::Dot::None);
    settle();
    QCOMPARE(composer->height(), oneLine);

    // 64 characters each, the second a single word wider than the line.
    const QString spaced =
        QStringLiteral("Isa ibn Abdurrahman al-Hashimi, Windows desktop, the home office");
    const QString oneWord =
        QStringLiteral("IsaAbdurrahmanAlHashimiWindowsDesktopAtTheHomeOfficeNearTheDoors");
    QVERIFY(hint->fontMetrics().horizontalAdvance(oneWord) > hint->width());
    for (const QString& name : {spaced, oneWord}) {
        say(waiting(name));
        QVERIFY2(hint->text().contains(name), qPrintable(hint->text()));
        QVERIFY2(composer->height() > oneLine, qPrintable(name));
        // Every line shows, the words after the name too, and the column stays as wide.
        QVERIFY2(hint->height() >= hint->heightForWidth(hint->width()), qPrintable(name));
        QCOMPARE(composer->minimumSizeHint().width(), narrowest);
        QCOMPARE(host.width(), 420);
        QCOMPARE(fieldTop(), top - (composer->height() - oneLine));
    }

    say(oneLineHint);
    QCOMPARE(composer->height(), oneLine);
    QCOMPARE(fieldTop(), top);
}

/** The dossier says your role in words and lists everyone, you included, by role. */
void TestAirGroupViews::dossierSaysTheRoleAndListsTheMembers()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Founder;
    info.privacy = Air::GroupPrivacy::Open;
    info.members =
        Air::sortedRoster({member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true),
                           member(2, QStringLiteral("Mariam"), Air::GroupRole::Moderator, true),
                           member(3, QStringLiteral("Li Wei"), Air::GroupRole::Member, false),
                           member(4, QStringLiteral("Ibrahim"), Air::GroupRole::Observer, true)});
    info.reach = Air::GroupReach::make(4, 4, 2, true, info.privacy);
    dossier->setInfo(info);
    dossier->open();
    QVERIFY(dossier->isOpen());

    QCOMPARE(part<QLabel>(dossier, "groupRole")->text(),
             AirStrings::groupRoleExplanation(Air::GroupRole::Founder, Air::GroupVoice::All));
    QCOMPARE(part<QLabel>(dossier, "groupKey")->text(), Air::keyLines(groupKey));
    QCOMPARE(part<QLabel>(dossier, "groupPrivacy")->text(),
             AirStrings::groupPrivacyText(Air::GroupPrivacy::Open));
    // KHANDAQ (inbox #105): of an open group how many this device has seen, and no total; by
    // invitation only who gets a message now, and of how many.
    QVERIFY(showsText(dossier, AirStrings::groupHeaderText(info.reach)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupMembersSeen).arg(4)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupWhoGetsNowOpenNote).arg(2)));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupWhoGetsNow)));
    info.privacy = Air::GroupPrivacy::InviteOnly;
    info.reach = Air::GroupReach::make(4, 4, 2, true, info.privacy);
    dossier->setInfo(info);
    QVERIFY(showsText(dossier, AirStrings::groupHeaderText(info.reach)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupWhoGetsNow)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupWhoGetsNowNote).arg(2).arg(3)));

    // Your own row says who you are and opens nothing; the others open their actions.
    const QList<QAbstractButton*> self =
        dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMemberSelf"));
    QCOMPARE(self.size(), 1);
    QCOMPARE(self.first()->focusPolicy(), Qt::NoFocus);
    QVERIFY(self.first()->accessibleName().startsWith(
        AirStrings::text(Text::GroupMemberYou).arg(QStringLiteral("\u2068Amina\u2069"))));
    QList<QAbstractButton*> rows =
        dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"));
    QCOMPARE(rows.size(), 3);
    QCOMPARE(rows.first()->accessibleName(),
             AirStrings::text(Text::GroupMemberStatus)
                 .arg(QStringLiteral("\u2068Mariam\u2069"),
                      AirStrings::groupMemberStatusText(info.members.at(1))));
    // No search for four members.
    QVERIFY(!part<QWidget>(dossier, "groupMemberSearch")->isVisibleTo(dossier));

    // An observer reads the members, not who gets a message.
    info.selfRole = Air::GroupRole::Observer;
    dossier->setInfo(info);
    QCOMPARE(part<QLabel>(dossier, "groupRole")->text(),
             AirStrings::groupRoleExplanation(Air::GroupRole::Observer, Air::GroupVoice::All));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupMembers)));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupWhoGetsNow)));
    info.reach = Air::GroupReach::make(4, 4, 2, true, Air::GroupPrivacy::Open);
    dossier->setInfo(info);
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupMembersSeen).arg(4)));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupWhoGetsNowOpenNote).arg(2)));

    // Leave asks once, over the window, and only the verb leaves. KHANDAQ (GRP-19): the verb keeps
    // the history.
    QSignalSpy leaves(dossier, &AirGroupDossier::leaveRequested);
    part<AirButton>(dossier, "groupLeave")->click();
    QCOMPARE(leaves.count(), 0);
    auto* const dialog = host.findChild<AirDialog*>();
    QVERIFY(dialog);
    part<AirButton>(dialog, "dialogConfirm")->click();
    QCOMPARE(leaves.count(), 1);
    QCOMPARE(leaves.at(0).at(0).toBool(), true);
    QVERIFY(!dossier->isOpen());
}

/**
 * KHANDAQ (beta feedback 2026-11-22): the dossier shows our name in the group, with the note that
 * the profile name stays, and asks for a new one on Enter or when the field loses the focus. An
 * emptied field, the same name or Esc ask nothing, and a refresh keeps what is being typed.
 */
void TestAirGroupViews::dossierSetsYourNameInTheGroup()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfName = QStringLiteral("Amina");
    info.members = {member(1, QStringLiteral("Amina"), Air::GroupRole::Member, true, true)};
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();

    auto* const field = part<AirTextField>(dossier, "groupSelfName");
    QVERIFY(field);
    QVERIFY(field->isVisibleTo(dossier));
    QCOMPARE(field->text(), QStringLiteral("Amina"));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupSelfName)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupSelfNameNote)));
    QCOMPARE(field->edit()->accessibleName(), AirStrings::text(Text::GroupSelfName));

    // Enter asks for the name, trimmed, and the field shows the one the group took.
    QSignalSpy asked(dossier, &AirGroupDossier::selfNameRequested);
    const QMetaObject::Connection answer =
        QObject::connect(dossier, &AirGroupDossier::selfNameRequested, dossier,
                         [&](const QString& name) {
                             info.selfName = name;
                             dossier->setInfo(info);
                         });
    field->edit()->setFocus();
    QVERIFY(field->edit()->hasFocus());
    field->setText(QStringLiteral("  Sister Amina "));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(asked.count(), 1);
    QCOMPARE(asked.at(0).at(0).toString(), QStringLiteral("Sister Amina"));
    QCOMPARE(field->text(), QStringLiteral("Sister Amina"));

    // A refresh while it is being edited keeps what is typed; Esc takes it back and asks nothing,
    // and the dossier stays.
    field->setText(QStringLiteral("Umm"));
    dossier->setInfo(info);
    QCOMPARE(field->text(), QStringLiteral("Umm"));
    QTest::keyClick(field->edit(), Qt::Key_Escape);
    QCOMPARE(field->text(), QStringLiteral("Sister Amina"));
    QVERIFY(dossier->isOpen());

    // Typing stops at the bytes toxcore takes for a name.
    QTest::keyClicks(field->edit(), QString(Air::nameLimitBytes, QLatin1Char('a')));
    QCOMPARE(field->text().toUtf8().size(), Air::nameLimitBytes);
    QTest::keyClick(field->edit(), Qt::Key_Escape);

    // An emptied field takes the name back; the same name asks nothing.
    field->setText(QStringLiteral("   "));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(field->text(), QStringLiteral("Sister Amina"));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(asked.count(), 1);

    // Leaving the field asks as well; a name the group refused leaves the one it has.
    QObject::disconnect(answer);
    field->setText(QStringLiteral("Amina Bakr"));
    part<AirButton>(dossier, "groupLeave")->setFocus();
    QCOMPARE(asked.count(), 2);
    QCOMPARE(asked.at(1).at(0).toString(), QStringLiteral("Amina Bakr"));
    QCOMPARE(field->text(), QStringLiteral("Sister Amina"));
}

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.3, §3.5): a name the rules refuse is not asked for, by
 * Enter or by leaving the field; the field keeps it with the error under it, where the hint was. A
 * name from before the rules shows with its error, and Fix puts it in the field as the rules clean
 * it, asking for nothing until Enter.
 */
void TestAirGroupViews::dossierAsksForNoNameTheRulesRefuse()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfName = QStringLiteral("Amina");
    info.members = {member(1, QStringLiteral("Amina"), Air::GroupRole::Member, true, true)};
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();
    auto* const field = part<AirTextField>(dossier, "groupSelfName");
    QSignalSpy asked(dossier, &AirGroupDossier::selfNameRequested);

    const QString wrong = QStringLiteral("<b>Amina</b>");
    const QString error = Names::errorText(Names::validateOwnName(wrong));
    field->edit()->setFocus();
    field->edit()->selectAll();
    field->edit()->insertPlainText(wrong);
    QTRY_VERIFY(showsText(dossier, error));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupSelfNameNote)));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    part<AirButton>(dossier, "groupLeave")->setFocus();
    QCOMPARE(asked.count(), 0);
    QCOMPARE(field->text(), wrong);
    // Mended, the hint is back at once.
    field->edit()->setFocus();
    field->edit()->selectAll();
    field->edit()->insertPlainText(QStringLiteral("Umm Ali"));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupSelfNameNote)));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(asked.count(), 1);
    QCOMPARE(asked.at(0).at(0).toString(), QStringLiteral("Umm Ali"));

    // A name from before the rules.
    const QString old = QStringLiteral("Amina") + QChar(0x200B) + QStringLiteral("2");
    info.selfName = old;
    part<AirButton>(dossier, "groupLeave")->setFocus();
    dossier->setInfo(info);
    QCOMPARE(field->text(), old);
    const QString oldError = Names::errorText(Names::validateOwnName(old));
    QVERIFY(showsText(dossier, oldError));
    dossier->offerSelfNameFix();
    QCOMPARE(field->text(), QStringLiteral("Amina2"));
    QVERIFY(field->edit()->hasFocus());
    QVERIFY(showsText(dossier, oldError));
    part<AirButton>(dossier, "groupLeave")->setFocus();
    QCOMPARE(asked.count(), 1);
    QCOMPARE(field->text(), QStringLiteral("Amina2"));
    field->edit()->setFocus();
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(asked.count(), 2);
    QCOMPARE(asked.at(1).at(0).toString(), QStringLiteral("Amina2"));
}

/**
 * KHANDAQ (inbox #13, 27.11): a group has one name, and Rename in its dossier changes it in the
 * head of the chat, where your role may set the topic, which toxcore refuses otherwise: the founder
 * and the moderators, and while the topic lock is off everyone but an observer. Khandaq Community
 * keeps its name and offers no Rename.
 */
void TestAirGroupViews::dossierOffersRenameWhereTheRoleMayButNotForTheCommunity()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Reading circle");
    info.groupKey = groupKey;
    info.selfName = QStringLiteral("Amina");
    info.selfRole = Air::GroupRole::Founder;
    info.members = {member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true)};
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();

    QVERIFY(showsText(dossier, QStringLiteral("Reading circle")));
    auto* const rename = part<AirButton>(dossier, "groupRename");
    QVERIFY(rename->isVisibleTo(dossier));
    QCOMPARE(rename->text(), AirStrings::text(Text::DossierRename));

    // The topic lock is on in a new group.
    const auto offers = [&](Air::GroupRole role, bool locked) {
        info.selfRole = role;
        info.topicLocked = locked;
        dossier->setInfo(info);
        return rename->isVisibleTo(dossier);
    };
    QVERIFY(offers(Air::GroupRole::Moderator, true));
    QVERIFY(!offers(Air::GroupRole::Member, true));
    QVERIFY(!offers(Air::GroupRole::Observer, true));
    QVERIFY(offers(Air::GroupRole::Member, false));
    QVERIFY(!offers(Air::GroupRole::Observer, false));
    QVERIFY(offers(Air::GroupRole::Founder, true));

    // The field is in the head of the chat: the dossier folds away for it.
    QSignalSpy renames(dossier, &AirGroupDossier::renameRequested);
    rename->click();
    QCOMPARE(renames.count(), 1);
    QVERIFY(!dossier->isOpen());

    info.name = QString::fromLatin1(Air::Community::name);
    info.groupKey = QString::fromLatin1(Air::Community::chatIdHex);
    dossier->setInfo(info);
    dossier->open();
    QVERIFY(showsText(dossier, QString::fromLatin1(Air::Community::name)));
    QVERIFY(!rename->isVisibleTo(dossier));
    QVERIFY(!offers(Air::GroupRole::Member, false));

    // Another group again: Rename is back.
    info.name = QStringLiteral("Book club");
    info.groupKey = groupKey;
    QVERIFY(offers(Air::GroupRole::Founder, true));
}

/** KHANDAQ (parity GRP-05): the founder alone has the controls, and nobody else the password. */
void TestAirGroupViews::theFounderChangesTheSettingsAndTheMembersReadThem()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    dossier->setInfo(info);
    dossier->open();

    const char* const controls[] = {"groupVoiceAll",      "groupVoiceModerators",
                                    "groupVoiceFounder",  "groupTopicLock",
                                    "groupPasswordField", "groupPasswordSave",
                                    "groupPasswordRemove", "groupLimitField",
                                    "groupLimitSave"};
    const char* const words[] = {"groupVoice", "groupLimit"};
    for (const char* const control : controls) {
        QVERIFY2(part<QWidget>(dossier, control)->isVisibleTo(dossier), control);
    }
    for (const char* const word : words) {
        QVERIFY2(!part<QWidget>(dossier, word)->isVisibleTo(dossier), word);
    }
    // KHANDAQ (GRP-10, GROUP-SETTINGS.md section 6): Set or None for the founder too, the field
    // under it.
    QVERIFY(part<QWidget>(dossier, "groupPassword")->isVisibleTo(dossier));
    QCOMPARE(part<QLabel>(dossier, "groupPassword")->text(),
             AirStrings::text(Text::GroupPasswordSet));
    QCOMPARE(part<AirButton>(dossier, "groupPasswordRemove")->text(),
             AirStrings::text(Text::GroupPasswordRemove));
    QVERIFY(part<QAbstractButton>(dossier, "groupVoiceAll")->isChecked());
    QVERIFY(part<AirSwitch>(dossier, "groupTopicLock")->isChecked());
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupNameLock)));
    auto* const password = part<AirSecretField>(dossier, "groupPasswordField");
    QCOMPARE(password->text(), QStringLiteral("sesame"));
    QCOMPARE(password->edit()->echoMode(), QLineEdit::Password);
    QCOMPARE(part<AirTextField>(dossier, "groupLimitField")->text(), QStringLiteral("100"));
    QVERIFY(!part<QWidget>(dossier, "groupSetupNote")->isVisibleTo(dossier));
    QVERIFY(!part<QWidget>(dossier, "groupLimitNote")->isVisibleTo(dossier));

    for (const Air::GroupRole role :
         {Air::GroupRole::Moderator, Air::GroupRole::Member, Air::GroupRole::Observer}) {
        info.selfRole = role;
        dossier->setInfo(info);
        for (const char* const control : controls) {
            QVERIFY2(!part<QWidget>(dossier, control)->isVisibleTo(dossier), control);
        }
        QCOMPARE(part<QLabel>(dossier, "groupVoice")->text(),
                 AirStrings::text(Text::GroupVoiceAll));
        QCOMPARE(part<QLabel>(dossier, "groupPassword")->text(),
                 AirStrings::text(Text::GroupPasswordSet));
        QCOMPARE(part<QLabel>(dossier, "groupLimit")->text(), QStringLiteral("100"));
        QCOMPARE(part<QLabel>(dossier, "groupSetupNote")->text(),
                 AirStrings::text(Text::GroupSettingsFounder));
        QVERIFY(part<QWidget>(dossier, "groupSetupNote")->isVisibleTo(dossier));
        // Not even in a field nobody sees.
        QCOMPARE(password->text(), QString());
    }
    info.voice = Air::GroupVoice::Moderators;
    info.setup.password.clear();
    dossier->setInfo(info);
    QCOMPARE(part<QLabel>(dossier, "groupVoice")->text(),
             AirStrings::text(Text::GroupVoiceModerators));
    QCOMPARE(part<QLabel>(dossier, "groupPassword")->text(),
             AirStrings::text(Text::GroupPasswordNone));

    // A group whose members refused our password asks for another, and the dossier folds for it.
    QVERIFY(!part<QWidget>(dossier, "groupPasswordEnter")->isVisibleTo(dossier));
    info.setup.asksPassword = true;
    dossier->setInfo(info);
    QCOMPARE(part<QLabel>(dossier, "groupPassword")->text(),
             AirStrings::text(Text::GroupBadPassword));
    QSignalSpy asks(dossier, &AirGroupDossier::passwordAsked);
    part<AirButton>(dossier, "groupPasswordEnter")->click();
    QCOMPARE(asks.count(), 1);
    QVERIFY(!dossier->isOpen());

    // Khandaq Community keeps its name: the lock is of its topic.
    info.groupKey = QString::fromLatin1(Air::Community::chatIdHex);
    info.selfRole = Air::GroupRole::Founder;
    dossier->setInfo(info);
    dossier->open();
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupTopicLock)));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupNameLock)));
}

/** KHANDAQ (parity GRP-05): a choice goes back until setInfo brings it. */
void TestAirGroupViews::theSettingsShowWhatTheGroupHoldsUntilItTakesAChange()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    dossier->setInfo(info);
    dossier->open();

    QVector<Air::GroupVoice> voices;
    QObject::connect(dossier, &AirGroupDossier::voiceChangeRequested, dossier,
                     [&voices](Air::GroupVoice voice) { voices.append(voice); });
    auto* const all = part<QAbstractButton>(dossier, "groupVoiceAll");
    auto* const moderators = part<QAbstractButton>(dossier, "groupVoiceModerators");
    auto* const founder = part<QAbstractButton>(dossier, "groupVoiceFounder");
    // What it is already is no change.
    all->click();
    QVERIFY(voices.isEmpty());
    moderators->click();
    QCOMPARE(voices, QVector<Air::GroupVoice>{Air::GroupVoice::Moderators});
    QVERIFY(all->isChecked());
    QVERIFY(!moderators->isChecked());
    founder->click();
    QCOMPARE(voices.last(), Air::GroupVoice::Founder);
    QVERIFY(all->isChecked());
    info.voice = Air::GroupVoice::Founder;
    dossier->setInfo(info);
    QVERIFY(founder->isChecked());
    QVERIFY(!all->isChecked());

    QVector<bool> locks;
    QObject::connect(dossier, &AirGroupDossier::topicLockChangeRequested, dossier,
                     [&locks](bool locked) { locks.append(locked); });
    auto* const lock = part<AirSwitch>(dossier, "groupTopicLock");
    lock->click();
    QCOMPARE(locks, QVector<bool>{false});
    QVERIFY(lock->isChecked());
    info.topicLocked = false;
    dossier->setInfo(info);
    QVERIFY(!lock->isChecked());
    lock->click();
    QCOMPARE(locks.last(), true);
    QVERIFY(!lock->isChecked());
}

/** KHANDAQ (parity GRP-05): 32 bytes, its ends cleaned; what is typed stays until it is saved. */
void TestAirGroupViews::aPasswordIsSavedOnlyWhenItFits()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    info.setup.password.clear();
    dossier->setInfo(info);
    dossier->open();

    QStringList saved;
    QObject::connect(dossier, &AirGroupDossier::passwordChangeRequested, dossier,
                     [&saved](const QString& password) { saved.append(password); });
    auto* const field = part<AirSecretField>(dossier, "groupPasswordField");
    auto* const note = part<QLabel>(dossier, "groupPasswordNote");
    auto* const save = part<AirButton>(dossier, "groupPasswordSave");
    auto* const remove = part<AirButton>(dossier, "groupPasswordRemove");
    QVERIFY(!save->isEnabled());
    QVERIFY(!remove->isVisibleTo(dossier));

    QTest::keyClicks(field->edit(), QString(33, QLatin1Char('a')));
    QVERIFY(!save->isEnabled());
    QCOMPARE(note->text(), AirStrings::text(Text::GroupPasswordTooLong));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QVERIFY(saved.isEmpty());
    QTest::keyClick(field->edit(), Qt::Key_Backspace);
    QCOMPARE(note->text(), AirStrings::text(Text::GroupPasswordNote));
    QVERIFY(save->isEnabled());
    // Something else of the group changed: what is typed stays.
    dossier->setInfo(info);
    QCOMPARE(field->text(), QString(32, QLatin1Char('a')));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(saved, QStringList{QString(32, QLatin1Char('a'))});

    // Not saved, it goes with the dossier.
    dossier->close();
    QCOMPARE(field->text(), QString());
    dossier->open();
    QTest::keyClicks(field->edit(), QStringLiteral(" sesame  "));
    save->click();
    QCOMPARE(saved.last(), QStringLiteral("sesame"));
    info.setup.password = QStringLiteral("sesame");
    dossier->setInfo(info);
    QCOMPARE(field->text(), QStringLiteral("sesame"));
    QVERIFY(!save->isEnabled());
    QVERIFY(remove->isVisibleTo(dossier));

    // Remove asks for none, and so does saving an empty field.
    remove->click();
    QCOMPARE(saved.last(), QString());
    QCOMPARE(saved.size(), 3);
    field->edit()->selectAll();
    QTest::keyClick(field->edit(), Qt::Key_Backspace);
    QVERIFY(save->isEnabled());
    save->click();
    QCOMPARE(saved.size(), 4);
    QCOMPARE(saved.last(), QString());
}

/** KHANDAQ (parity GRP-05): no other is saved, and a full group says that it is full. */
void TestAirGroupViews::aMemberLimitIsANumberFrom1To65535()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    dossier->setInfo(info);
    dossier->open();

    QVector<int> saved;
    QObject::connect(dossier, &AirGroupDossier::peerLimitChangeRequested, dossier,
                     [&saved](int limit) { saved.append(limit); });
    auto* const field = part<AirTextField>(dossier, "groupLimitField");
    auto* const note = part<QLabel>(dossier, "groupLimitNote");
    auto* const save = part<AirButton>(dossier, "groupLimitSave");
    QVERIFY(!save->isEnabled());
    const auto type = [field](const QString& text) {
        field->edit()->selectAll();
        QTest::keyClick(field->edit(), Qt::Key_Backspace);
        QTest::keyClicks(field->edit(), text);
    };
    for (const QString& wrong : {QStringLiteral("0"), QStringLiteral("65536"),
                                 QStringLiteral("-5"), QStringLiteral("12a")}) {
        type(wrong);
        QVERIFY2(!save->isEnabled(), qPrintable(wrong));
        QVERIFY2(note->isVisibleTo(dossier), qPrintable(wrong));
        QCOMPARE(note->text(), AirStrings::text(Text::GroupLimitRange));
        QTest::keyClick(field->edit(), Qt::Key_Return);
        QVERIFY2(saved.isEmpty(), qPrintable(wrong));
    }
    // An emptied field is said to be none once it is asked to be saved.
    type(QString());
    QVERIFY(!note->isVisibleTo(dossier));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QVERIFY(note->isVisibleTo(dossier));
    QVERIFY(saved.isEmpty());

    type(QStringLiteral("65535"));
    QVERIFY(!note->isVisibleTo(dossier));
    QVERIFY(save->isEnabled());
    save->click();
    QCOMPARE(saved, QVector<int>{65535});
    type(QStringLiteral("1"));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(saved.last(), 1);
    info.setup.peerLimit = 1;
    dossier->setInfo(info);
    QVERIFY(!save->isEnabled());
    QCOMPARE(field->text(), QStringLiteral("1"));

    // toxcore lets nobody in once as many are in as the limit says, or more.
    QCOMPARE(info.setup.peers, 2);
    QVERIFY(note->isVisibleTo(dossier));
    QCOMPARE(note->text(), AirStrings::text(Text::GroupLimitFull));
    info.setup.peerLimit = 3;
    dossier->setInfo(info);
    QVERIFY(!note->isVisibleTo(dossier));
    info.setup.peerLimit = 2;
    info.selfRole = Air::GroupRole::Member;
    dossier->setInfo(info);
    QVERIFY(note->isVisibleTo(dossier));
    // Not known yet: no number stands for it.
    info.setup.peerLimit = 0;
    dossier->setInfo(info);
    QVERIFY(!part<QWidget>(dossier, "groupLimit")->isVisibleTo(dossier));
    QVERIFY(!note->isVisibleTo(dossier));
}

/** KHANDAQ (parity GRP-05): toxcore takes no change then, and the settings say why. */
void TestAirGroupViews::theSettingsWaitWhileTheGroupIsDisconnected()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    info.setup.connected = false;
    dossier->setInfo(info);
    dossier->open();
    for (const char* const control :
         {"groupVoiceAll", "groupVoiceModerators", "groupVoiceFounder", "groupTopicLock",
          "groupPasswordField", "groupPasswordSave", "groupPasswordRemove", "groupLimitField",
          "groupLimitSave"}) {
        QVERIFY2(!part<QWidget>(dossier, control)->isEnabled(), control);
    }
    QCOMPARE(part<QLabel>(dossier, "groupSetupNote")->text(),
             AirStrings::text(Text::GroupSettingsOffline));
    QVERIFY(part<QWidget>(dossier, "groupSetupNote")->isVisibleTo(dossier));

    info.setup.connected = true;
    dossier->setInfo(info);
    QVERIFY(part<QWidget>(dossier, "groupVoiceFounder")->isEnabled());
    QVERIFY(!part<QWidget>(dossier, "groupSetupNote")->isVisibleTo(dossier));
}

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6): the password and the member limit stand
 * right after Who can join and before Who can write, for the founder and for a member alike.
 */
void TestAirGroupViews::thePasswordAndTheLimitComeRightAfterWhoCanJoin()
{
    QWidget host;
    host.resize(1100, 1400);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    for (const Air::GroupRole role : {Air::GroupRole::Founder, Air::GroupRole::Member}) {
        info.selfRole = role;
        dossier->setInfo(info);
        dossier->open();
        const bool founder = role == Air::GroupRole::Founder;
        const auto top = [dossier](const char* name) {
            return part<QWidget>(dossier, name)->mapTo(dossier, QPoint()).y();
        };
        const int join = top(founder ? "groupPrivacySwitch" : "groupPrivacy");
        const int password = top("groupPassword");
        const int limit = top(founder ? "groupLimitField" : "groupLimit");
        const int write = top(founder ? "groupVoiceAll" : "groupVoice");
        const QString tops =
            QStringLiteral("%1 %2 %3 %4").arg(join).arg(password).arg(limit).arg(write);
        QVERIFY2(join < password && password < limit && limit < write, qPrintable(tops));
        // The founder's field stands under the value.
        if (founder) {
            QVERIFY(password < top("groupPasswordField"));
            QVERIFY(top("groupPasswordField") < limit);
        }
        dossier->close();
    }
}

/**
 * KHANDAQ (GRP-10): every `view` case of tools/groups/group_settings_v2_vectors.json through the
 * settings of the dossier: the value of Group password, Enter password, the founder's place of the
 * password and its controls on or off, the row of the limit and its number, and the notes.
 */
void TestAirGroupViews::theSettingsSayWhatTheViewVectorsSay()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_SETTINGS_V2_VECTORS));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonArray views = QJsonDocument::fromJson(file.readAll())
                                 .object()
                                 .value(QStringLiteral("cases"))
                                 .toObject()
                                 .value(QStringLiteral("view"))
                                 .toArray();
    QCOMPARE(views.size(), 11);
    QWidget host;
    host.resize(700, 1200);
    auto* const setup = new AirGroupSetup(&host);
    setup->resize(600, 1100);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    for (const QJsonValue& value : views) {
        const QJsonObject c = value.toObject();
        const QByteArray name = c.value(QStringLiteral("name")).toString().toUtf8();
        const QJsonObject group = c.value(QStringLiteral("group")).toObject();
        const QJsonObject expected = c.value(QStringLiteral("expect")).toObject();
        AirGroupSetupInfo info;
        info.founder = group.value(QStringLiteral("founder")).toBool();
        info.connected = group.value(QStringLiteral("connected")).toBool();
        const QString password = group.value(QStringLiteral("password")).toString();
        info.hasPassword = !password.isEmpty();
        // As the conversation hands it: the password itself to the founder alone.
        info.password = info.founder ? password : QString();
        info.peerLimit = group.value(QStringLiteral("peerLimit")).toInt();
        info.peers = group.value(QStringLiteral("peers")).toInt();
        info.asksPassword = group.value(QStringLiteral("asksPassword")).toBool();
        setup->revert();
        setup->setInfo(info);

        const QJsonArray rows = expected.value(QStringLiteral("rows")).toArray();
        const QJsonObject passwordRow = rows.at(0).toObject();
        const QString shown = passwordRow.value(QStringLiteral("value")).toString();
        auto* const valueLabel = part<QLabel>(setup, "groupPassword");
        QVERIFY2(valueLabel->isVisibleTo(setup), name.constData());
        const Text valueWords = shown == QLatin1String("set")       ? Text::GroupPasswordSet
                                : shown == QLatin1String("refused") ? Text::GroupBadPassword
                                                                    : Text::GroupPasswordNone;
        QVERIFY2(valueLabel->text() == AirStrings::text(valueWords), name.constData());
        QVERIFY2(part<QWidget>(setup, "groupPasswordEnter")->isVisibleTo(setup)
                     == passwordRow.value(QStringLiteral("enterPassword")).toBool(),
                 name.constData());
        const bool opens = passwordRow.value(QStringLiteral("opens")).toBool();
        const bool enabled = passwordRow.value(QStringLiteral("enabled")).toBool();
        auto* const field = part<AirSecretField>(setup, "groupPasswordField");
        QVERIFY2(field->isVisibleTo(setup) == opens, name.constData());
        QVERIFY2(field->text() == (opens ? password : QString()), name.constData());
        if (opens) {
            QVERIFY2(field->isEnabled() == enabled, name.constData());
            QVERIFY2(part<QWidget>(setup, "groupPasswordRemove")->isVisibleTo(setup)
                         == !password.isEmpty(),
                     name.constData());
        }

        const bool limitRow = rows.size() == 2;
        QVERIFY2(part<QWidget>(setup, "groupLimit")->parentWidget()->isVisibleTo(setup) == limitRow,
                 name.constData());
        if (limitRow) {
            const QJsonValue number = rows.at(1).toObject().value(QStringLiteral("value"));
            const QString said = number.isNull() ? QString() : QString::number(number.toInt());
            if (opens) {
                QVERIFY2(part<AirTextField>(setup, "groupLimitField")->text() == said,
                         name.constData());
                QVERIFY2(part<QWidget>(setup, "groupLimitField")->isEnabled() == enabled,
                         name.constData());
            } else {
                QVERIFY2(part<QLabel>(setup, "groupLimit")->text()
                             == AirStrings::appNumber(number.toInt()),
                         name.constData());
            }
        }
        QStringList notes;
        if (part<QWidget>(setup, "groupPasswordNote")->isVisibleTo(setup)) {
            notes.append(QStringLiteral("passwordNote"));
        }
        auto* const limitNote = part<QLabel>(setup, "groupLimitNote");
        if (limitNote->isVisibleTo(setup)
            && limitNote->text() == AirStrings::text(Text::GroupLimitFull)) {
            notes.append(QStringLiteral("full"));
        }
        QStringList expectedNotes;
        for (const QJsonValue& note : expected.value(QStringLiteral("notes")).toArray()) {
            expectedNotes.append(note.toString());
        }
        QVERIFY2(notes == expectedNotes, qPrintable(QString::fromUtf8(name) + QLatin1Char(' ')
                                                    + notes.join(QLatin1Char(','))));
    }
}

/**
 * KHANDAQ (GRP-10, section 4, rule 9.4): while the join after Enter password waits, Group password
 * says who to ask for an invitation, to a member; nothing of the kind otherwise.
 */
void TestAirGroupViews::aJoinThatWaitsSaysWhoToAskForAnInvitation()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    info.selfRole = Air::GroupRole::Member;
    info.setup.password.clear();
    info.setup.hasPassword = true;
    dossier->setInfo(info);
    dossier->open();
    auto* const waits = part<QLabel>(dossier, "groupPasswordWaits");
    QVERIFY(!waits->isVisibleTo(dossier));

    info.setup.joinWaits = AirStrings::groupJoinWaitsText(QStringLiteral("Amina"));
    dossier->setInfo(info);
    QVERIFY(waits->isVisibleTo(dossier));
    QCOMPARE(waits->text(), AirStrings::text(Text::GroupAskInviter)
                                .arg(QStringLiteral("⁨Amina⁩")));
    QVERIFY(part<QWidget>(dossier, "groupPassword")->mapTo(dossier, QPoint()).y()
            < waits->mapTo(dossier, QPoint()).y());
    info.setup.joinWaits = AirStrings::groupJoinWaitsText(QString());
    dossier->setInfo(info);
    QCOMPARE(waits->text(), AirStrings::text(Text::GroupAskMember));

    // The founder is refused by nobody, and waits for no invitation.
    info.selfRole = Air::GroupRole::Founder;
    dossier->setInfo(info);
    QVERIFY(!waits->isVisibleTo(dossier));
}

/**
 * KHANDAQ (GRP-10, section 4, rules 9.1 and 9.3): Join with a password takes an empty field (it is
 * Join); Enter password does not. Past 32 bytes, once the white space around it is off, Join is
 * off and the field says why; Join hands over what was typed. A group this device synced says
 * first that it is joined again as a new member.
 */
void TestAirGroupViews::thePasswordPromptTakesWhatFitsAndJoins()
{
    QWidget host;
    host.resize(900, 700);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    using Kind = AirGroupPasswordPrompt::Kind;
    QVERIFY(AirGroupPasswordPrompt::canJoin(QString(), Kind::Invitation));
    QVERIFY(AirGroupPasswordPrompt::canJoin(QStringLiteral("   "), Kind::Invitation));
    QVERIFY(!AirGroupPasswordPrompt::canJoin(QStringLiteral("   "), Kind::Enter));
    QVERIFY(!AirGroupPasswordPrompt::canJoin(QString(33, QLatin1Char('x')), Kind::Invitation));
    QVERIFY(AirGroupPasswordPrompt::canJoin(QStringLiteral(" ") + QString(32, QLatin1Char('x'))
                                                + QStringLiteral("\t"),
                                            Kind::Enter));
    // 16 Arabic letters are 32 bytes; 17 are 34.
    QVERIFY(AirGroupPasswordPrompt::canJoin(QString(16, QChar(0x0628)), Kind::Enter));
    QVERIFY(!AirGroupPasswordPrompt::canJoin(QString(17, QChar(0x0628)), Kind::Enter));

    for (const Kind kind : {Kind::Invitation, Kind::Enter, Kind::EnterAsNewMember}) {
        QStringList joined;
        AirDialog* const dialog = AirGroupPasswordPrompt::ask(
            &host, kind, [&joined](const QString& typed) { joined.append(typed); });
        QVERIFY(dialog);
        QTRY_VERIFY(dialog->isVisible());
        auto* const verb = dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm"));
        auto* const field = part<AirSecretField>(dialog, "groupPasswordPromptField");
        auto* const note = part<QLabel>(dialog, "groupPasswordPromptNote");
        QVERIFY(verb);
        QCOMPARE(verb->text(), AirStrings::text(Text::InviteJoin));
        QCOMPARE(field->edit()->echoMode(), QLineEdit::Password);
        QCOMPARE(field->edit()->placeholderText(), AirStrings::text(Text::JoinPasswordHint));
        QCOMPARE(field->edit()->accessibleName(), AirStrings::text(Text::GroupPassword));
        QVERIFY(showsText(dialog, AirStrings::text(kind == Kind::Invitation
                                                       ? Text::InviteJoinPassword
                                                       : Text::GroupEnterPassword)));
        QCOMPARE(showsText(dialog, AirStrings::text(Text::GroupRejoinNewMember)),
                 kind == Kind::EnterAsNewMember);
        QCOMPARE(verb->isEnabled(), kind == Kind::Invitation);
        QVERIFY(!note->isVisibleTo(dialog));

        QTest::keyClicks(field->edit(), QString(33, QLatin1Char('x')));
        QVERIFY(!verb->isEnabled());
        QVERIFY(note->isVisibleTo(dialog));
        QCOMPARE(note->text(), AirStrings::text(Text::GroupPasswordTooLong));
        QTest::keyClick(field->edit(), Qt::Key_Return);
        QVERIFY(joined.isEmpty());
        QTest::keyClick(field->edit(), Qt::Key_Backspace);
        QVERIFY(verb->isEnabled());
        QVERIFY(!note->isVisibleTo(dialog));
        QTest::keyClick(field->edit(), Qt::Key_Return);
        QCOMPARE(joined, QStringList{QString(32, QLatin1Char('x'))});
        QTRY_VERIFY(host.findChildren<AirDialog*>().isEmpty());
    }
}

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 6): before the group synced here toxcore
 * holds a default privacy, public, which is none of the group's: the key is neither shown nor
 * copied nor shared, and Who can join waits; once it synced, the group's privacy is said.
 */
void TestAirGroupViews::aGroupThatNeverSyncedSharesNoKey()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    info.selfRole = Air::GroupRole::Member;
    info.privacy = Air::GroupPrivacy::Open;
    info.privacyKnown = false;
    info.setup.peerLimit = 0;
    dossier->setInfo(info);
    dossier->open();
    for (const char* const hidden :
         {"groupKey", "groupCopyKey", "groupKeyHidden", "groupPrivacyNote", "groupLimit"}) {
        QVERIFY2(!part<QWidget>(dossier, hidden)->isVisibleTo(dossier), hidden);
    }
    QVERIFY(!showsText(dossier, AirStrings::groupPrivacyText(Air::GroupPrivacy::Open)));
    QCOMPARE(part<QLabel>(dossier, "groupPrivacy")->text(),
             AirStrings::text(Text::NetworkTitleConnecting));
    QVERIFY(part<QWidget>(dossier, "groupPrivacy")->isVisibleTo(dossier));
    // Its copy gives nothing either, however it is reached.
    QApplication::clipboard()->setText(QStringLiteral("before"));
    part<AirButton>(dossier, "groupCopyKey")->click();
    QCOMPARE(QApplication::clipboard()->text(), QStringLiteral("before"));

    info.privacyKnown = true;
    info.setup.peerLimit = 100;
    dossier->setInfo(info);
    QVERIFY(part<QWidget>(dossier, "groupKey")->isVisibleTo(dossier));
    QVERIFY(part<QWidget>(dossier, "groupCopyKey")->isVisibleTo(dossier));
    QCOMPARE(part<QLabel>(dossier, "groupPrivacy")->text(),
             AirStrings::groupPrivacyText(Air::GroupPrivacy::Open));
    QVERIFY(part<QWidget>(dossier, "groupPrivacyNote")->isVisibleTo(dossier));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): History for new members in the founder's settings
 * (docs/DESIGN-history-new-members.md, rules 2, 3, 4 and 7): Hidden until a value is held, the note
 * of the value shown under the two choices, and off while the group is disconnected. A choice
 * shows at once and is told with the chat id of the group, once; Hidden over a value never heard
 * is a choice too. Nobody but the founder sees it, and nobody at all in Khandaq Community.
 */
/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 1): Auto-delete my messages, after History for
 * new members, for every member who may write (not only the founder): its value, and the choices it
 * asks for under it.
 */
void TestAirGroupViews::autoDeleteMyMessagesStandsAfterTheHistoryForEveryWriter()
{
    QWidget host;
    host.resize(600, 900);
    auto* const column = new QVBoxLayout(&host);
    auto* const setup = new AirGroupSetup(&host);
    column->addWidget(setup);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupSetupInfo info;
    info.connected = true;
    info.groupChatId = QByteArray::fromHex(groupKey.toLatin1());
    setup->setInfo(info);
    auto* const row = part<AirButton>(setup, "groupAutoDelete");
    QVERIFY(!row->isVisibleTo(&host));
    info.offersAutoDelete = true;
    setup->setInfo(info);
    QVERIFY(row->isVisibleTo(&host));
    QVERIFY(showsText(setup, AirStrings::text(Text::AutoDeleteTitleOwn)));
    QCOMPARE(row->text(), AirStrings::text(Text::AutoDeleteOff));
    info.autoDeleteOwn = 7 * 24 * 3600;
    setup->setInfo(info);
    QCOMPARE(row->text(), AirStrings::autoDeletePeriod(7 * 24 * 3600));
    QCOMPARE(row->accessibleName(), AirStrings::text(Text::AutoDeleteTitleOwn));
    QSignalSpy asked(setup, &AirGroupSetup::autoDeleteMenuRequested);
    row->click();
    QCOMPARE(asked.count(), 1);
}

void TestAirGroupViews::historyForNewMembersIsTheFoundersChoiceWithItsNote()
{
    namespace Setting = Air::NewMemberHistorySetting;
    namespace NMH = Air::NewMemberHistory;
    QWidget host;
    host.resize(600, 900);
    auto* const column = new QVBoxLayout(&host);
    auto* const setup = new AirGroupSetup(&host);
    column->addWidget(setup);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));

    AirGroupSetupInfo info;
    info.founder = true;
    info.connected = true;
    info.groupChatId = QByteArray::fromHex(groupKey.toLatin1());
    info.privacy = Air::GroupPrivacy::Open;
    setup->setInfo(info);
    auto* const visible = part<AirRadioRow>(setup, "groupHistoryVisible");
    auto* const hidden = part<AirRadioRow>(setup, "groupHistoryHidden");
    auto* const note = part<QLabel>(setup, "groupHistoryNote");
    QVERIFY(visible->isVisibleTo(&host) && hidden->isVisibleTo(&host));
    QVERIFY(showsText(setup, AirStrings::text(Text::GroupNewMemberHistory)));
    QCOMPARE(visible->text(), AirStrings::text(Text::GroupNewMemberHistoryVisible));
    QCOMPARE(hidden->text(), AirStrings::text(Text::GroupNewMemberHistoryHidden));
    QVERIFY(hidden->isChecked());
    QVERIFY(visible->isEnabled() && hidden->isEnabled());
    QCOMPARE(note->text(), Setting::noteText(Setting::Note::HiddenPublic));
    info.privacy = Air::GroupPrivacy::InviteOnly;
    setup->setInfo(info);
    QCOMPARE(note->text(), Setting::noteText(Setting::Note::HiddenPrivate));

    // A choice: shown at once with its note, and told with the group's chat id, once.
    QSignalSpy chosen(setup, &AirGroupSetup::newMemberHistoryChosen);
    visible->click();
    QCOMPARE(chosen.count(), 1);
    QCOMPARE(chosen.at(0).at(0).toByteArray(), info.groupChatId);
    QCOMPARE(chosen.at(0).at(1).toBool(), true);
    QVERIFY(visible->isChecked());
    QCOMPARE(note->text(), Setting::noteText(Setting::Note::Visible));
    visible->click();
    QCOMPARE(chosen.count(), 1);
    // What setInfo brings is what is shown.
    info.newMemberHistory = NMH::settingHidden;
    setup->setInfo(info);
    QVERIFY(hidden->isChecked());
    info.newMemberHistory = NMH::settingVisible;
    setup->setInfo(info);
    QVERIFY(visible->isChecked());
    hidden->click();
    QCOMPARE(chosen.count(), 2);
    QCOMPARE(chosen.at(1).at(1).toBool(), false);
    // Hidden chosen over a value never heard is told: members may hold Visible from before.
    info.newMemberHistory = NMH::settingUnknown;
    setup->setInfo(info);
    hidden->click();
    QCOMPARE(chosen.count(), 3);
    QCOMPARE(chosen.at(2).at(1).toBool(), false);

    // Disconnected: the choices wait, as the other settings do, and the note under them says why.
    info.connected = false;
    setup->setInfo(info);
    QVERIFY(!visible->isEnabled() && !hidden->isEnabled());
    QVERIFY(part<QWidget>(setup, "groupSetupNote")->isVisibleTo(&host));
    visible->click();
    QCOMPARE(chosen.count(), 3);
    QVERIFY(hidden->isChecked());

    // Nobody else, and nobody at all in Khandaq Community.
    info.connected = true;
    for (const bool founder : {false, true}) {
        info.founder = founder;
        info.groupChatId = founder ? Air::Community::chatId()
                                   : QByteArray::fromHex(groupKey.toLatin1());
        info.community = founder;
        setup->setInfo(info);
        QVERIFY(!visible->isVisibleTo(&host) && !hidden->isVisibleTo(&host));
        QVERIFY(!note->isVisibleTo(&host));
    }
    // A group whose chat id is not known yet: nothing to name, nothing offered.
    info.community = false;
    info.groupChatId.clear();
    setup->setInfo(info);
    QVERIFY(!visible->isVisibleTo(&host));
    QCOMPARE(chosen.count(), 3);
}

/**
 * KHANDAQ (parity GRP-05): what a member reads of the settings stands whole: every part of the
 * dossier is as tall as it asks at its width, in Russian and in Arabic, in one column and in two,
 * and when its words grow larger. The words of who joins have no gap of their own under them.
 */
void TestAirGroupViews::theSettingsAMemberReadsStandWhole()
{
    for (const QString& language : {QStringLiteral("ru"), QStringLiteral("ar")}) {
        Translator::translate(language);
        for (const int width : {560, 1100}) {
            for (const bool larger : {false, true}) {
                const QString where = QStringLiteral("%1, %2 px%3: ")
                                          .arg(language)
                                          .arg(width)
                                          .arg(larger ? QStringLiteral(", larger") : QString());
                QWidget host;
                host.resize(width, 900);
                auto* const dossier = new AirGroupDossier(&host);
                host.show();
                QVERIFY(QTest::qWaitForWindowExposed(&host));
                AirGroupInfo info = foundedGroup();
                info.selfRole = Air::GroupRole::Member;
                info.voice = Air::GroupVoice::Moderators;
                dossier->setInfo(info);
                dossier->open();
                const QWidget* const page = dossier->findChild<QScrollArea*>()->widget();
                if (larger) {
                    for (QLabel* const label : page->findChildren<QLabel*>()) {
                        QFont font = label->font();
                        font.setPointSizeF(font.pointSizeF() * 1.5);
                        label->setFont(font);
                    }
                }
                // The layouts and the panel placed again, as the event loop has them.
                QTest::qWait(100);
                const QStringList cut = cutShort(page);
                QVERIFY2(cut.isEmpty(), qPrintable(where + cut.join(QStringLiteral("; "))));
                const QLabel* const privacy = part<QLabel>(dossier, "groupPrivacy");
                const QLabel* const note = part<QLabel>(dossier, "groupPrivacyNote");
                QVERIFY2(privacy->height() == privacy->heightForWidth(privacy->width()),
                         qPrintable(where + QString::number(privacy->height())));
                QVERIFY2(note->y() - privacy->geometry().bottom() - 1 == AirTokens::Space::s6,
                         qPrintable(where + QString::number(note->y() - privacy->geometry().bottom())));
            }
        }
    }
    Translator::translate(QStringLiteral("en"));
}

/**
 * KHANDAQ (parity GRP-05): the role of a member says they write only where the group lets them,
 * and agrees with who can write in the settings under it.
 */
void TestAirGroupViews::aMemberIsToldWhoWritesInTheGroup()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    info.selfRole = Air::GroupRole::Member;
    info.voice = Air::GroupVoice::All;
    dossier->setInfo(info);
    dossier->open();
    auto* const role = part<QLabel>(dossier, "groupRole");
    auto* const voice = part<QLabel>(dossier, "groupVoice");
    QCOMPARE(role->text(), AirStrings::text(Text::GroupYouMember));
    QCOMPARE(voice->text(), AirStrings::text(Text::GroupVoiceAll));

    info.voice = Air::GroupVoice::Moderators;
    dossier->setInfo(info);
    QCOMPARE(role->text(), AirStrings::text(Text::GroupReadOnlyModerators));
    QCOMPARE(voice->text(), AirStrings::text(Text::GroupVoiceModerators));
    info.voice = Air::GroupVoice::Founder;
    dossier->setInfo(info);
    QCOMPARE(role->text(), AirStrings::text(Text::GroupReadOnlyFounder));
    QCOMPARE(voice->text(), AirStrings::text(Text::GroupVoiceFounder));

    // The founder opens it to everyone again.
    info.voice = Air::GroupVoice::All;
    dossier->setInfo(info);
    QCOMPARE(role->text(), AirStrings::text(Text::GroupYouMember));
}

/**
 * KHANDAQ (parity GRP-06): a member of any role clears the history of the group on this device, and
 * removes its service messages, each asked once; with none of those there is no such button.
 */
void TestAirGroupViews::theHistoryIsClearedAndItsServiceMessagesRemovedOnceAsked()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const auto openDialog = [&host]() -> AirDialog* {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return dialog;
            }
        }
        return nullptr;
    };
    AirGroupInfo info = foundedGroup();
    info.selfRole = Air::GroupRole::Observer;
    dossier->setInfo(info);
    dossier->open();
    auto* const system = part<AirButton>(dossier, "groupRemoveSystem");
    QVERIFY(!system->isVisibleTo(dossier));
    info.systemMessages = 12;
    dossier->setInfo(info);
    QVERIFY(system->isVisibleTo(dossier));
    QCOMPARE(system->text(), AirStrings::text(Text::GroupRemoveSystem).arg(12));

    QSignalSpy removals(dossier, &AirGroupDossier::removeSystemMessagesRequested);
    QSignalSpy clears(dossier, &AirGroupDossier::clearHistoryRequested);
    system->click();
    AirDialog* dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupRemoveSystemMessage)));
    part<AirButton>(dialog, "dialogCancel")->click();
    QCOMPARE(removals.count(), 0);
    system->click();
    dialog = openDialog();
    QVERIFY(dialog);
    part<AirButton>(dialog, "dialogConfirm")->click();
    QCOMPARE(removals.count(), 1);
    QVERIFY(dossier->isOpen());
    info.systemMessages = 0;
    dossier->setInfo(info);
    QVERIFY(!system->isVisibleTo(dossier));

    auto* const clear = part<AirButton>(dossier, "groupClearHistory");
    clear->click();
    dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupClearHistoryMessage)));
    part<AirButton>(dialog, "dialogCancel")->click();
    QCOMPARE(clears.count(), 0);
    QVERIFY(dossier->isOpen());
    clear->click();
    dialog = openDialog();
    QVERIFY(dialog);
    part<AirButton>(dialog, "dialogConfirm")->click();
    QCOMPARE(clears.count(), 1);
    QCOMPARE(removals.count(), 1);
    QVERIFY(!dossier->isOpen());
}

/**
 * KHANDAQ (task 16, stage 3, part 2): Wallpaper, a section right after Notifications: its button says
 * the group's own wallpaper, or Same as all chats, and asks for the group's Wallpaper page as the
 * dossier folds away.
 */
void TestAirGroupViews::theDossierSaysTheGroupsWallpaperAfterNotifications()
{
    CrowdedDossier open(4);
    AirGroupDossier* const dossier = open.dossier;
    auto* const wallpaper = part<AirButton>(dossier, "groupWallpaper");
    QVERIFY(wallpaper);
    QCOMPARE(wallpaper->text(), QStringLiteral("Same as all chats"));
    open.info.wallpaper = QStringLiteral("Zellij");
    dossier->setInfo(open.info);
    QCOMPARE(wallpaper->text(), QStringLiteral("Zellij"));
    QCOMPARE(wallpaper->accessibleName(), QStringLiteral("Wallpaper"));
    const auto top = [dossier](const char* name) {
        const QWidget* const widget = dossier->findChild<QWidget*>(QLatin1String(name));
        return widget ? widget->mapTo(dossier, QPoint()).y() : -1;
    };
    QVERIFY(top("groupNotifications") > 0);
    QVERIFY(top("groupWallpaper") > top("groupNotifications"));
    QVERIFY(top("groupWallpaper") < top("groupFiles"));
    QSignalSpy asked(dossier, &AirGroupDossier::wallpaperRequested);
    wallpaper->click();
    QCOMPARE(asked.count(), 1);
    QVERIFY(!dossier->isOpen());
}

/**
 * KHANDAQ (0.2.58): a member's row and their name over a message in the transcript open the same
 * menu. Someone no longer in the group gets what a key still allows: Mute and Hide. KHANDAQ
 * (26.11.2026): their key in the group adds nobody, so the menu has no Copy key: it offers Add to
 * contacts, or, for a member who is a contact, Open the conversation and Copy ID.
 */
/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rules 1 and 6): Leave the group asks once,
 * "Leave %1?" with what leaving means, then Leave and keep the history and Leave and delete the
 * history, both in the danger colours, and Cancel, which Enter and Esc choose; the line under Leave
 * says that the person chooses.
 */
void TestAirGroupViews::leavingAsksWhetherTheHistoryStays()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    const auto openDialog = [&host]() -> AirDialog* {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return dialog;
            }
        }
        return nullptr;
    };
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::Open;
    info.members = {member(1, QStringLiteral("Amina"), Air::GroupRole::Member, true, true)};
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupLeaveNote)));
    QSignalSpy leaves(dossier, &AirGroupDossier::leaveRequested);

    part<AirButton>(dossier, "groupLeave")->click();
    AirDialog* dialog = openDialog();
    QVERIFY(dialog);
    QCOMPARE(dialog->accessibleName(),
             AirStrings::text(Text::GroupLeaveTitle).arg(QStringLiteral("\u2068Study circle\u2069")));
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupLeaveMessage)));
    auto* const keep = part<AirButton>(dialog, "dialogConfirm");
    auto* const remove = part<AirButton>(dialog, "dialogChoice0");
    QCOMPARE(keep->text(), AirStrings::text(Text::GroupLeaveKeep));
    QCOMPARE(remove->text(), AirStrings::text(Text::GroupLeaveDelete));
    QCOMPARE(keep->currentKind(), AirButton::Kind::Danger);
    QCOMPARE(remove->currentKind(), AirButton::Kind::Danger);
    // Cancel has the focus: Enter takes it, and nothing leaves.
    QCOMPARE(QApplication::focusWidget(), part<QWidget>(dialog, "dialogCancel"));
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Return);
    QTRY_VERIFY(!openDialog());
    QCOMPARE(leaves.count(), 0);

    // Leave and delete the history.
    dossier->open();
    part<AirButton>(dossier, "groupLeave")->click();
    dialog = openDialog();
    QVERIFY(dialog);
    part<AirButton>(dialog, "dialogChoice0")->click();
    QCOMPARE(leaves.count(), 1);
    QCOMPARE(leaves.at(0).at(0).toBool(), false);

    // A group by invitation only: a new invitation brings you back.
    info.privacy = Air::GroupPrivacy::InviteOnly;
    dossier->setInfo(info);
    dossier->open();
    QTRY_VERIFY(!openDialog());
    part<AirButton>(dossier, "groupLeave")->click();
    dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupLeavePrivateMessage)));
    QTest::keyClick(dialog, Qt::Key_Escape);
    QTRY_VERIFY(!openDialog());
    QCOMPARE(leaves.count(), 1);
}

/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2, and section 7, rule 1): the dossier of
 * a group we left shows its name, its key as it shared it and the members this device saw last, whose
 * rows open nothing, with Delete in place of Leave the group, asked as rule 5 asks it; nothing a member
 * does (your name, your role, who can join, the settings, notifications, wallpaper, Invite).
 */
void TestAirGroupViews::aGroupWeLeftShowsItsKeyItsMembersAndDelete()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const auto openDialog = [&host]() -> AirDialog* {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return dialog;
            }
        }
        return nullptr;
    };
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::Open;
    info.left = true;
    Air::GroupMember mariam = member(2, QStringLiteral("Mariam"), Air::GroupRole::Member, false);
    mariam.listed = false;
    info.members = {mariam};
    info.reach = Air::GroupReach::make(0, 1, 0, false);
    dossier->setInfo(info);
    dossier->open();

    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupLeftBar)));
    QVERIFY(part<QWidget>(dossier, "groupKey")->isVisibleTo(dossier));
    QVERIFY(part<QWidget>(dossier, "groupCopyKey")->isVisibleTo(dossier));
    for (const char* name : {"groupSelfName", "groupRole", "groupPrivacy", "groupPrivacySwitch",
                             "groupInvite", "groupNotifications", "groupWallpaper", "groupRename"}) {
        QVERIFY2(!part<QWidget>(dossier, name)->isVisibleTo(dossier), name);
    }
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupLeaveNote)));
    auto* const end = part<AirButton>(dossier, "groupLeave");
    QCOMPARE(end->text(), AirStrings::text(Text::Delete));

    // Their row says who they are and opens nothing.
    const QList<QAbstractButton*> rows =
        dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"));
    QCOMPARE(rows.size(), 1);
    QVERIFY(rows.first()->testAttribute(Qt::WA_TransparentForMouseEvents));
    QCOMPARE(rows.first()->focusPolicy(), Qt::NoFocus);
    bool menuOpened = false;
    QTimer::singleShot(0, [&menuOpened] {
        if (auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget())) {
            menuOpened = true;
            menu->close();
        }
    });
    dossier->showMemberMenu(mariam, host.mapToGlobal(QPoint(200, 300)), info, false);
    QVERIFY(!menuOpened);

    // Delete asks once: "Delete %1?", what goes, Delete.
    QSignalSpy leaves(dossier, &AirGroupDossier::leaveRequested);
    QSignalSpy deletes(dossier, &AirGroupDossier::deleteRequested);
    end->click();
    AirDialog* dialog = openDialog();
    QVERIFY(dialog);
    QCOMPARE(dialog->accessibleName(),
             AirStrings::text(Text::GroupDeleteTitle).arg(QStringLiteral("\u2068Study circle\u2069")));
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupDeleteMessage)));
    part<AirButton>(dialog, "dialogConfirm")->click();
    QCOMPARE(deletes.count(), 1);
    QCOMPARE(leaves.count(), 0);

    // A group left that knew nobody says no search found nobody.
    info.members.clear();
    dossier->setInfo(info);
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupNobodyFound)));
    info.members = {mariam};
    dossier->setInfo(info);

    // Joined again: a member's dossier, the rows open their menus again.
    info.left = false;
    info.selfRole = Air::GroupRole::Member;
    mariam.listed = true;
    mariam.online = true;
    info.members = {mariam};
    dossier->setInfo(info);
    QCOMPARE(end->text(), AirStrings::text(Text::GroupLeave));
    QVERIFY(part<QWidget>(dossier, "groupSelfName")->isVisibleTo(dossier));
    const QList<QAbstractButton*> back =
        dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"));
    QCOMPARE(back.size(), 1);
    QVERIFY(!back.first()->testAttribute(Qt::WA_TransparentForMouseEvents));
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): the dossier of an open group has Copy link and Share
 * link under Copy key and Invite, and its QR code is the link, named as GroupChatForm names it
 * (AirGroupInfo::linkName: no name here). Share link offers what Share profile does, in its words:
 * the invitation, the QR code as a picture and as a file. A group by invitation only, or one that
 * never synced here, has none of it, however it is reached.
 */
void TestAirGroupViews::anOpenGroupSharesItsLinkUnderItsKey()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::Open;
    info.members =
        Air::sortedRoster({member(1, QStringLiteral("Amina"), Air::GroupRole::Member, true, true)});
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();

    auto* const copyLink = part<AirButton>(dossier, "groupCopyLink");
    auto* const share = part<AirButton>(dossier, "groupShareLink");
    auto* const qr = part<AirButton>(dossier, "groupQr");
    QVERIFY(copyLink);
    QVERIFY(share);
    QVERIFY(qr);
    QVERIFY(copyLink->isVisibleTo(dossier));
    QVERIFY(share->isVisibleTo(dossier));
    QVERIFY(qr->isVisibleTo(dossier));
    QCOMPARE(copyLink->text(), AirStrings::text(Text::YouCopyLink));
    // Under Copy key and Invite, side by side.
    const auto top = [dossier](const QWidget* one) { return one->mapTo(dossier, QPoint()).y(); };
    QVERIFY(top(part<QWidget>(dossier, "groupInvite")) < top(copyLink));
    QCOMPARE(top(share), top(copyLink));

    QApplication::clipboard()->setText(QStringLiteral("before"));
    copyLink->click();
    QCOMPARE(QApplication::clipboard()->text(), groupLink);
    QVERIFY(toasts(dossier).contains(AirStrings::text(Text::YouLinkCopied)));
    QCOMPARE(shownQr([qr] { qr->click(); }), QStringList{groupLink});

    // Share link: the three ways of Share profile.
    share->click();
    QMenu* const menu = dossier->findChild<QMenu*>(QStringLiteral("groupShareMenu"));
    QVERIFY(menu);
    QStringList items;
    for (const QAction* const action : menu->actions()) {
        items.append(action->objectName() + QLatin1Char(' ') + action->text());
    }
    menu->close();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    const QStringList offered{
        QStringLiteral("groupCopyInvitation ") + AirStrings::text(Text::YouCopyInvitation),
        QStringLiteral("groupCopyQr ") + AirStrings::text(Text::YouCopyQr),
        QStringLiteral("groupSaveQr ") + AirStrings::text(Text::YouSaveQr)};
    QCOMPARE(items, offered);
    QVERIFY(shareLink(dossier, "groupCopyInvitation"));
    QVERIFY(QApplication::clipboard()->text().endsWith(QLatin1Char(' ') + groupLink));
    QVERIFY(toasts(dossier).contains(AirStrings::text(Text::YouInvitationCopied)));
    QVERIFY(shareLink(dossier, "groupCopyQr"));
    // Twelve pixels a module with the quiet zone, as the code of Share profile.
    QCOMPARE(QApplication::clipboard()->image().convertToFormat(QImage::Format_RGB32),
             Air::qrImage(Air::qrModules(groupLink), 12).convertToFormat(QImage::Format_RGB32));
    QVERIFY(toasts(dossier).contains(AirStrings::text(Text::YouQrCopied)));
    QCOMPARE(suggestedQrFileName(dossier), QStringLiteral("Khandaq.png"));

    // By invitation only, then before the group synced here.
    for (const bool synced : {true, false}) {
        info.privacy = synced ? Air::GroupPrivacy::InviteOnly : Air::GroupPrivacy::Open;
        info.privacyKnown = synced;
        dossier->setInfo(info);
        const char* const where = synced ? "by invitation only" : "never synced";
        QVERIFY2(!copyLink->isVisibleTo(dossier), where);
        QVERIFY2(!share->isVisibleTo(dossier), where);
        QVERIFY2(!qr->isVisibleTo(dossier), where);
        QApplication::clipboard()->setText(QStringLiteral("before"));
        copyLink->click();
        QCOMPARE(QApplication::clipboard()->text(), QStringLiteral("before"));
        QVERIFY2(shownQr([qr] { qr->click(); }).isEmpty(), where);
    }
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): a group left with its history shares its link wherever
 * it shows its key, as on the phones: Copy link, Share link and the QR code, which is the link; the
 * line on its password is not said there. Left by invitation only, it shares neither.
 */
void TestAirGroupViews::aGroupWeLeftSharesItsLinkAndItsQrCode()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::Open;
    info.left = true;
    info.setup.hasPassword = true;
    dossier->setInfo(info);
    dossier->open();

    const char* const shared[] = {"groupCopyKey", "groupCopyLink", "groupShareLink", "groupQr"};
    for (const char* const name : shared) {
        const QWidget* const one = part<QWidget>(dossier, name);
        QVERIFY2(one && one->isVisibleTo(dossier), name);
    }
    const QWidget* const note = part<QWidget>(dossier, "groupLinkPasswordNote");
    QVERIFY(note);
    QVERIFY(!note->isVisibleTo(dossier));
    part<AirButton>(dossier, "groupCopyLink")->click();
    QCOMPARE(QApplication::clipboard()->text(), groupLink);
    auto* const qr = part<AirButton>(dossier, "groupQr");
    QCOMPARE(shownQr([qr] { qr->click(); }), QStringList{groupLink});

    info.privacy = Air::GroupPrivacy::InviteOnly;
    dossier->setInfo(info);
    for (const char* const name : shared) {
        QVERIFY2(!part<QWidget>(dossier, name)->isVisibleTo(dossier), name);
    }
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): under Share link, that the password is not in the
 * link, while the group has one as its settings say it: to the founder who set it, and to a member
 * told that one is set; never without one, in a group we left or in one by invitation only.
 */
void TestAirGroupViews::theLinkSaysUnderItThatThePasswordIsNotInIt()
{
    QWidget host;
    host.resize(1100, 1400);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info = foundedGroup();
    dossier->setInfo(info);
    dossier->open();
    auto* const note = part<QLabel>(dossier, "groupLinkPasswordNote");
    QVERIFY(note);
    QVERIFY(note->isVisibleTo(dossier));
    // The words of Android's link_group_password_note.
    QCOMPARE(QString::fromUtf8(AirStrings::source(Text::GroupLinkNoPassword)),
             QStringLiteral("The password is not in the link: send it separately."));
    QCOMPARE(note->text(), AirStrings::text(Text::GroupLinkNoPassword));
    const auto top = [dossier](const QWidget* one) { return one->mapTo(dossier, QPoint()).y(); };
    QVERIFY(top(part<QWidget>(dossier, "groupShareLink")) < top(note));

    // A member is told only that there is one.
    info.selfRole = Air::GroupRole::Member;
    info.setup.password.clear();
    info.setup.hasPassword = true;
    dossier->setInfo(info);
    QVERIFY(note->isVisibleTo(dossier));
    info.setup.hasPassword = false;
    dossier->setInfo(info);
    QVERIFY(!note->isVisibleTo(dossier));

    // Left, or by invitation only, though the settings said one.
    info.setup.hasPassword = true;
    for (const bool left : {true, false}) {
        info.left = left;
        info.privacy = left ? Air::GroupPrivacy::Open : Air::GroupPrivacy::InviteOnly;
        dossier->setInfo(info);
        QVERIFY2(!note->isVisibleTo(dossier), left ? "left" : "by invitation only");
    }
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md sections 5 and 13): the link of an open group carries the name
 * GroupChatForm gives it (AirGroupInfo::linkName) into Copy link, its QR code and its invitation,
 * which says it as Android's GroupLink.shareText does; with no name, it invites to the group. Save
 * QR code suggests that name for its file, one a file can carry, and writes the picture Copy QR
 * code copies, or says that it could not.
 */
void TestAirGroupViews::theLinkOfAGroupCarriesItsNameIntoItsInvitationAndItsFile()
{
    // The words of Android's link_group_share, link_group_share_text_format and
    // link_group_share_text_unnamed_format.
    QCOMPARE(QString::fromUtf8(AirStrings::source(Text::GroupShareLink)),
             QStringLiteral("Share link"));
    QCOMPARE(QString::fromUtf8(AirStrings::source(Text::GroupInvitationText)),
             QStringLiteral("Join «%1» on Khandaq: %2"));
    QCOMPARE(QString::fromUtf8(AirStrings::source(Text::GroupInvitationUnnamed)),
             QStringLiteral("Join the group on Khandaq: %1"));
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.linkName = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::Open;
    info.members =
        Air::sortedRoster({member(1, QStringLiteral("Amina"), Air::GroupRole::Member, true, true)});
    info.reach = Air::GroupReach::make(1, 1, 0, true);
    dossier->setInfo(info);
    dossier->open();
    QCOMPARE(part<AirButton>(dossier, "groupShareLink")->text(),
             AirStrings::text(Text::GroupShareLink));

    part<AirButton>(dossier, "groupCopyLink")->click();
    QCOMPARE(QApplication::clipboard()->text(), namedGroupLink);
    auto* const qr = part<AirButton>(dossier, "groupQr");
    QCOMPARE(shownQr([qr] { qr->click(); }), QStringList{namedGroupLink});
    QVERIFY(shareLink(dossier, "groupCopyInvitation"));
    QCOMPARE(QApplication::clipboard()->text(),
             AirStrings::text(Text::GroupInvitationText)
                 .arg(Names::isolate(QStringLiteral("Study circle")), namedGroupLink));
    QCOMPARE(suggestedQrFileName(dossier), QStringLiteral("Study circle.png"));
    // What a file cannot be named, and a name of nothing but dots.
    info.linkName = QStringLiteral("Study/circle: 2025?");
    dossier->setInfo(info);
    QCOMPARE(suggestedQrFileName(dossier), QStringLiteral("Study_circle_ 2025_.png"));
    info.linkName = QStringLiteral("..");
    dossier->setInfo(info);
    QCOMPARE(suggestedQrFileName(dossier), QStringLiteral("Khandaq.png"));

    info.linkName.clear();
    dossier->setInfo(info);
    part<AirButton>(dossier, "groupCopyLink")->click();
    QCOMPARE(QApplication::clipboard()->text(), groupLink);
    QVERIFY(shareLink(dossier, "groupCopyInvitation"));
    QCOMPARE(QApplication::clipboard()->text(),
             AirStrings::text(Text::GroupInvitationUnnamed).arg(groupLink));
    QCOMPARE(suggestedQrFileName(dossier), QStringLiteral("Khandaq.png"));

    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString path = folder.filePath(QStringLiteral("circle.png"));
    dossier->applySaveQr(path);
    QCOMPARE(QImage(path).convertToFormat(QImage::Format_RGB32),
             Air::qrImage(Air::qrModules(groupLink), 12).convertToFormat(QImage::Format_RGB32));
    QVERIFY(toasts(dossier).contains(AirStrings::text(Text::YouQrSaved)));
    dossier->applySaveQr(folder.filePath(QStringLiteral("none/circle.png")));
    AirDialog* notice = nullptr;
    for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            notice = dialog;
        }
    }
    QVERIFY(notice);
    QVERIFY(showsText(notice, AirStrings::text(Text::YouQrSaveFailedTitle)));
    QVERIFY(showsText(notice, AirStrings::text(Text::YouNotWritable)));
    QVERIFY(!QFileInfo::exists(folder.filePath(QStringLiteral("none/circle.png"))));
}

void TestAirGroupViews::memberMenuIsTheSameFromTheRowAndFromTheirName()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Founder;
    info.privacy = Air::GroupPrivacy::Open;
    const Air::GroupMember liWei = member(3, QStringLiteral("Li Wei"), Air::GroupRole::Member, true);
    info.members = Air::sortedRoster(
        {member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true),
         member(2, QStringLiteral("Mariam"), Air::GroupRole::Moderator, true), liWei});
    info.mutedMembers.insert(liWei.publicKey);
    info.reach = Air::GroupReach::make(3, 3, 2, true);
    dossier->setInfo(info);
    dossier->open();

    // The texts of the menu that opens next, a separator as "-"; the menu is closed unchosen.
    const auto menuOf = [](const std::function<void()>& open) {
        QStringList texts;
        QTimer::singleShot(0, [&texts] {
            auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
            if (!menu) {
                return;
            }
            for (const QAction* action : menu->actions()) {
                texts.append(action->isSeparator() ? QStringLiteral("-") : action->text());
            }
            menu->close();
        });
        open();
        return texts;
    };

    QStringList roleActions;
    for (const Air::MemberAction action :
         Air::memberActions(Air::GroupRole::Member, Air::GroupRole::Founder)) {
        roleActions.append(AirStrings::memberActionText(action));
    }
    QVERIFY(!roleActions.isEmpty());
    // KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 2): Key and link after Hide.
    const QStringList expected =
        QStringList{AirStrings::text(Text::GroupWritePrivately),
                    AirStrings::text(Text::GroupContactAdd),
                    AirStrings::text(Text::GroupMemberUnmute),
                    AirStrings::text(Text::GroupMemberHide),
                    AirStrings::text(Text::GroupMemberDetails), QStringLiteral("-")}
        + roleActions;

    // From the row of the member.
    QAbstractButton* row = nullptr;
    for (QAbstractButton* const candidate :
         dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"))) {
        if (candidate->accessibleName().startsWith(QStringLiteral("\u2068Li Wei\u2069"))) {
            row = candidate;
        }
    }
    QVERIFY(row);
    QCOMPARE(menuOf([row] { row->click(); }), expected);

    // From their name in the transcript: the same menu.
    const QPoint underName = host.mapToGlobal(QPoint(200, 300));
    QCOMPARE(menuOf([&] { dossier->showMemberMenu(liWei, underName, info); }), expected);

    // A member who is a contact: their conversation, and their whole ID to copy.
    Air::LocalStore::MemberContact contact;
    contact.groupKey = groupKey;
    contact.memberKey = liWei.publicKey;
    contact.contactKey = QString(64, QLatin1Char('C'));
    contact.address = QString(76, QLatin1Char('C'));
    contact.memberName = liWei.name;
    info.memberContacts.insert(liWei.publicKey, contact);
    QCOMPARE(menuOf([&] { dossier->showMemberMenu(liWei, underName, info); }),
             QStringList({AirStrings::text(Text::GroupWritePrivately),
                          AirStrings::text(Text::GroupContactOpen),
                          AirStrings::text(Text::YouCopyId),
                          AirStrings::text(Text::GroupMemberUnmute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::text(Text::GroupMemberDetails), QStringLiteral("-")})
                 + roleActions);
    QStringList opened;
    QObject::connect(dossier, &AirGroupDossier::openContactRequested, dossier,
                     [&opened](const QString& contactKey) { opened.append(contactKey); });
    QTimer::singleShot(0, [] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        for (QAction* const action : menu->actions()) {
            if (action->text() == AirStrings::text(Text::GroupContactOpen)) {
                menu->setActiveAction(action);
            }
        }
        QTest::keyClick(menu, Qt::Key_Return);
    });
    dossier->showMemberMenu(liWei, underName, info);
    QCOMPARE(opened, QStringList{contact.contactKey});

    // No longer in the group: what a key still allows, nothing that needs them in it; a contact
    // still opens.
    info.hiddenMembers.insert(liWei.publicKey);
    QCOMPARE(menuOf([&] { dossier->showMemberMenu(liWei, underName, info, false); }),
             (QStringList{AirStrings::text(Text::GroupContactOpen),
                          AirStrings::text(Text::YouCopyId),
                          AirStrings::text(Text::GroupMemberUnmute),
                          AirStrings::text(Text::GroupMemberShow),
                          AirStrings::text(Text::GroupMemberDetails)}));
    // KHANDAQ (29.11.2026): Add to contacts as well: the offer waits for them to be back.
    info.memberContacts.clear();
    QCOMPARE(menuOf([&] { dossier->showMemberMenu(liWei, underName, info, false); }),
             (QStringList{AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberUnmute),
                          AirStrings::text(Text::GroupMemberShow),
                          AirStrings::text(Text::GroupMemberDetails)}));

    // Mute from the name asks for the same change as from the row.
    int mutes = 0;
    QString mutedKey;
    bool mutedTo = true;
    QObject::connect(dossier, &AirGroupDossier::memberMuteRequested, dossier,
                     [&](const Air::GroupMember& muted, bool on) {
                         ++mutes;
                         mutedKey = muted.publicKey;
                         mutedTo = on;
                     });
    QTimer::singleShot(0, [] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        // Chosen as a person chooses it: the action becomes the current one and Return takes it.
        for (QAction* const action : menu->actions()) {
            if (action->text() == AirStrings::text(Text::GroupMemberUnmute)) {
                menu->setActiveAction(action);
            }
        }
        QTest::keyClick(menu, Qt::Key_Return);
    });
    dossier->showMemberMenu(liWei, underName, info, false);
    QCOMPARE(mutes, 1);
    QCOMPARE(mutedKey, liWei.publicKey);
    QVERIFY(!mutedTo);
}

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rules 2 and 6): an observer writes nobody
 * privately; a test client who is not a contact has What is this bot?, which opens Automated client
 * with their key and Copy key; Key and link asks for the member's own page.
 */
void TestAirGroupViews::theMemberMenuFollowsRuleTwoAndOpensThePageAndTheBot()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Observer;
    info.privacy = Air::GroupPrivacy::Open;
    const Air::GroupMember amina = member(4, QStringLiteral("Amina"), Air::GroupRole::Member, true);
    // The name a test client gave itself is read, not the one the roster shows (a key's end beside
    // a name two members share).
    Air::GroupMember bot = member(5, QStringLiteral("tt2 15 (5555)"), Air::GroupRole::Member, true);
    bot.handleName = QStringLiteral("tt2 15");
    info.members = Air::sortedRoster(
        {member(1, QStringLiteral("Self"), Air::GroupRole::Moderator, true, true), amina, bot});
    info.reach = Air::GroupReach::make(3, 3, 3, true);
    dossier->setInfo(info);
    const QPoint at = host.mapToGlobal(QPoint(200, 300));

    // m14: an observer, whose private message toxcore refuses.
    QCOMPARE(popupTexts([&] { dossier->showMemberMenu(amina, at, info); }),
             (QStringList{AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::text(Text::GroupMemberDetails)}));

    // m18: a test client, we a moderator.
    info.selfRole = Air::GroupRole::Moderator;
    QCOMPARE(popupTexts([&] { dossier->showMemberMenu(bot, at, info); }),
             (QStringList{AirStrings::text(Text::GroupWritePrivately),
                          AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::text(Text::GroupMemberDetails),
                          AirStrings::text(Text::GroupMemberBotInfo), QStringLiteral("-"),
                          AirStrings::memberActionText(Air::MemberAction::MakeObserver),
                          AirStrings::memberActionText(Air::MemberAction::Remove)}));
    // m16: in the roster but not listed by toxcore now (after a start): what their key allows.
    Air::GroupMember away = member(6, QStringLiteral("Omar"), Air::GroupRole::Member, false);
    away.listed = false;
    QCOMPARE(popupTexts([&] { dossier->showMemberMenu(away, at, info); }),
             (QStringList{AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::text(Text::GroupMemberDetails)}));
    // m19: their name on a contact is no bot.
    AirGroupInfo asContact = info;
    Air::LocalStore::MemberContact contact;
    contact.groupKey = groupKey;
    contact.memberKey = bot.publicKey;
    contact.contactKey = QString(64, QLatin1Char('C'));
    asContact.memberContacts.insert(bot.publicKey, contact);
    QVERIFY(!popupTexts([&] { dossier->showMemberMenu(bot, at, asContact); })
                 .contains(AirStrings::text(Text::GroupMemberBotInfo)));

    // What is this bot?: Automated client, their key in this group, and Copy key.
    choosePopup(AirStrings::text(Text::GroupMemberBotInfo),
                [&] { dossier->showMemberMenu(bot, at, info); });
    AirDialog* botWindow = nullptr;
    QTRY_VERIFY([&] {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->accessibleName() == AirStrings::text(Text::GroupMemberBotTitle)) {
                botWindow = dialog;
            }
        }
        return botWindow != nullptr;
    }());
    QStringList said;
    for (const QLabel* const label : botWindow->findChildren<QLabel*>()) {
        said.append(label->text());
    }
    QVERIFY2(said.contains(AirStrings::text(Text::GroupMemberBotBody).arg(bot.publicKey)),
             qPrintable(said.join(QLatin1Char('|'))));
    QStringList buttons;
    for (const AirButton* const button : botWindow->findChildren<AirButton*>()) {
        if (button->isVisibleTo(botWindow)) {
            buttons.append(button->text());
        }
    }
    QVERIFY2(buttons.contains(AirStrings::text(Text::DossierCopyKey)),
             qPrintable(buttons.join(QLatin1Char('|'))));
    botWindow->cancel();

    // Key and link asks the chat for their own page.
    QStringList pages;
    QObject::connect(dossier, &AirGroupDossier::memberPageRequested, dossier,
                     [&pages](const Air::GroupMember& asked) { pages.append(asked.publicKey); });
    choosePopup(AirStrings::text(Text::GroupMemberDetails),
                [&] { dossier->showMemberMenu(amina, at, info); });
    QCOMPARE(pages, QStringList{amina.publicKey});

    // m6: our own row opens nothing.
    QVERIFY(popupTexts([&] { dossier->showMemberMenu(info.members.first(), at, info); }).isEmpty());
}

/**
 * KHANDAQ (GRP-02, section 7, rule 5): the member's own page: their name; their role, presence and
 * "muted"; Link while this computer reaches them, in the words of a contact's dossier; their key in
 * this group in groups of four with Copy key; the items of their menu but Key and link. It follows
 * them: offline, the Link goes.
 */
void TestAirGroupViews::theMembersOwnPageSaysTheirKeyTheirLinkAndTheirItems()
{
    AirMemberPage page;
    page.resize(520, 700);
    Air::GroupMember amina = member(4, QStringLiteral("Amina"), Air::GroupRole::Member, true);
    using Item = Air::MemberItem;
    const QVector<Item> items{Item::Write, Item::Add,  Item::Unmute,       Item::Hide,
                              Item::Details, Item::MakeObserver, Item::Remove};
    page.setMember(amina, true, true, Air::MemberLink::Direct, items, true, false);
    page.show();
    QVERIFY(QTest::qWaitForWindowExposed(&page));
    const auto label = [&page](const char* name) {
        return page.findChild<QLabel*>(QString::fromLatin1(name));
    };
    QCOMPARE(label("groupMemberPageName")->text(), QStringLiteral("Amina"));
    QCOMPARE(label("groupMemberPageStatus")->text(),
             AirStrings::groupMemberPageStatusText(amina, true, true));
    QVERIFY(label("groupMemberPageStatus")->text().endsWith(AirStrings::text(Text::GroupMemberMutedWord)));
    QVERIFY(label("groupMemberPageLink")->isVisibleTo(&page));
    QCOMPARE(label("groupMemberPageLink")->text(), AirStrings::text(Text::DossierLinkDirect));
    QCOMPARE(label("groupMemberPageKey")->text(), Air::keyLines(amina.publicKey));
    QVERIFY(page.findChild<AirButton*>(QStringLiteral("groupMemberPageCopyKey"))->isVisibleTo(&page));
    const auto itemTexts = [&page] {
        QStringList texts;
        for (const AirButton* const button :
             page.findChildren<AirButton*>(QStringLiteral("groupMemberPageItem"))) {
            texts.append(button->text());
        }
        return texts;
    };
    QCOMPARE(itemTexts(),
             (QStringList{AirStrings::text(Text::GroupWritePrivately),
                          AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberUnmute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::memberActionText(Air::MemberAction::MakeObserver),
                          AirStrings::memberActionText(Air::MemberAction::Remove)}));
    QVector<Item> chosen;
    QObject::connect(&page, &AirMemberPage::itemChosen, &page,
                     [&chosen](Item item) { chosen.append(item); });
    page.findChildren<AirButton*>(QStringLiteral("groupMemberPageItem")).first()->click();
    QCOMPARE(chosen, QVector<Item>{Item::Write});

    // Through a relay, then offline: the Link says so, then goes; the items follow them.
    page.setMember(amina, true, false, Air::MemberLink::Relay, items, true, false);
    QCOMPARE(label("groupMemberPageLink")->text(), AirStrings::text(Text::DossierLinkRelay));
    amina.online = false;
    page.setMember(amina, true, false, Air::MemberLink::None,
                   {Item::Add, Item::Mute, Item::Hide, Item::Details}, true, false);
    QVERIFY(!label("groupMemberPageLink")->isVisibleTo(&page));
    QCOMPARE(label("groupMemberPageStatus")->text(), AirStrings::groupMemberStatusText(amina, true));
    QCOMPARE(itemTexts(),
             (QStringList{AirStrings::text(Text::GroupContactAdd),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide)}));

    // KHANDAQ (GRP-02, rule 5): a contact, a confirmed link: Open the conversation and Copy ID, and
    // no key in the group with its sentence (DESIGN-contact-ids.md section 2).
    page.setMember(amina, true, false, Air::MemberLink::None,
                   {Item::Open, Item::CopyId, Item::Mute, Item::Hide, Item::Details}, false, false);
    QVERIFY(!label("groupMemberPageKey")->isVisibleTo(&page));
    QVERIFY(!page.findChild<AirButton*>(QStringLiteral("groupMemberPageCopyKey"))
                 ->isVisibleTo(&page));
    for (const QLabel* const shown : page.findChildren<QLabel*>()) {
        QVERIFY2(!shown->isVisibleTo(&page)
                     || shown->text() != AirStrings::text(Text::GroupMemberKeyNote),
                 qPrintable(shown->objectName()));
    }
    QCOMPARE(itemTexts(),
             (QStringList{AirStrings::memberItemText(Item::Open),
                          AirStrings::memberItemText(Item::CopyId),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide)}));
    QVERIFY(!label("groupMemberPageKeptLink")->isVisibleTo(&page));
    // KHANDAQ (inbox #161): a link kept before the proof waits for its contact: the line, naming
    // nobody, and the key as for anyone who is not a contact.
    page.setMember(amina, true, false, Air::MemberLink::None,
                   {Item::Add, Item::Mute, Item::Hide, Item::Details}, true, true);
    QVERIFY(label("groupMemberPageKeptLink")->isVisibleTo(&page));
    QCOMPARE(label("groupMemberPageKeptLink")->text(), AirStrings::text(Text::GroupMemberKeptLink));
    QVERIFY(label("groupMemberPageKey")->isVisibleTo(&page));
    // Not a contact again (the link went): the key comes back, and no line of a kept link.
    page.setMember(amina, true, false, Air::MemberLink::None,
                   {Item::Add, Item::Mute, Item::Hide, Item::Details}, true, false);
    QVERIFY(label("groupMemberPageKey")->isVisibleTo(&page));
    QVERIFY(!label("groupMemberPageKeptLink")->isVisibleTo(&page));
}

/**
 * KHANDAQ (GRP-02, DESIGN-contact-ids.md section 2): the private conversation with a member who is
 * a contact, a confirmed link, offers Open the conversation and leaves their key in the group, its
 * sentence and Copy key out; a member who is not one has them, with Add to contacts.
 */
void TestAirGroupViews::aContactsPrivateConversationShowsNoKeyInTheGroup()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const thread = new AirPrivateThread(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const QString peerKey(64, QLatin1Char('B'));
    thread->showMember(QStringLiteral("Bilal"), peerKey);
    thread->open();
    const auto keyParts = [thread] {
        return QVector<QWidget*>{part<QLabel>(thread, "groupPrivateKeyTitle"),
                                 part<QLabel>(thread, "groupPrivateKey"),
                                 part<QLabel>(thread, "groupPrivateKeyNote"),
                                 part<AirButton>(thread, "groupPrivateCopyKey")};
    };
    auto* const contact = part<AirButton>(thread, "groupPrivateContact");
    for (QWidget* const shown : keyParts()) {
        QVERIFY(shown->isVisibleTo(thread));
    }
    QCOMPARE(part<QLabel>(thread, "groupPrivateKeyNote")->text(),
             AirStrings::text(Text::GroupMemberKeyNote));
    QCOMPARE(contact->text(), AirStrings::text(Text::GroupContactAdd));

    thread->setContact(true);
    for (QWidget* const hidden : keyParts()) {
        QVERIFY(!hidden->isVisibleTo(thread));
    }
    QVERIFY(contact->isVisibleTo(thread));
    QCOMPARE(contact->text(), AirStrings::text(Text::GroupContactOpen));

    // Another member: not a contact until the chat says so.
    thread->showMember(QStringLiteral("Mariam"), QString(64, QLatin1Char('C')));
    for (QWidget* const shown : keyParts()) {
        QVERIFY(shown->isVisibleTo(thread));
    }
    QCOMPARE(contact->text(), AirStrings::text(Text::GroupContactAdd));
}

/**
 * A group by invitation only is joined by invitation, never with its key: its dossier shows, copies
 * and shares no key, says so in one line and keeps Invite. Its founder alone has the switch that
 * opens it to anyone with the key, asked once, and that closes it again; the switch shows what
 * toxcore holds, not the click.
 */
void TestAirGroupViews::aGroupByInvitationOnlySharesNoKeyAndItsFounderOpensIt()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const auto openDialog = [&host]() -> AirDialog* {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return dialog;
            }
        }
        return nullptr;
    };
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.privacy = Air::GroupPrivacy::InviteOnly;
    info.selfRole = Air::GroupRole::Member;
    info.members = Air::sortedRoster(
        {member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true),
         member(2, QStringLiteral("Mariam"), Air::GroupRole::Member, true, true)});
    info.reach = Air::GroupReach::make(2, 2, 1, true);
    dossier->setInfo(info);
    dossier->open();

    // A member: no key in any form, the line in its place, Invite, and the words.
    auto* const key = part<QLabel>(dossier, "groupKey");
    QVERIFY(!key->isVisibleTo(dossier));
    QVERIFY(key->text().isEmpty());
    QVERIFY(key->accessibleDescription().isEmpty());
    QVERIFY(!part<QWidget>(dossier, "groupCopyKey")->isVisibleTo(dossier));
    for (const AirButton* const button : dossier->findChildren<AirButton*>()) {
        QVERIFY2(!button->isVisibleTo(dossier)
                     || button->text() != AirStrings::text(Text::DossierQr),
                 "a QR button shows");
    }
    const QRegularExpression space(QStringLiteral("\\s"));
    for (const QLabel* const label : dossier->findChildren<QLabel*>()) {
        QVERIFY2(!QString(label->text()).remove(space).contains(groupKey),
                 qPrintable(label->objectName()));
    }
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupKeyHidden)));
    QVERIFY(part<QWidget>(dossier, "groupInvite")->isVisibleTo(dossier));
    QVERIFY(part<QWidget>(dossier, "groupPrivacy")->isVisibleTo(dossier));
    QVERIFY(showsText(dossier, AirStrings::groupPrivacyNote(Air::GroupPrivacy::InviteOnly)));
    auto* const privacySwitch = part<AirSwitch>(dossier, "groupPrivacySwitch");
    QVERIFY(!privacySwitch->isVisibleTo(dossier));

    // Leaving says that only a new invitation brings you back.
    part<AirButton>(dossier, "groupLeave")->click();
    AirDialog* dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupLeavePrivateMessage)));
    part<AirButton>(dialog, "dialogCancel")->click();
    QVERIFY(!openDialog());

    // The founder: the switch in place of the words, off.
    info.selfRole = Air::GroupRole::Founder;
    info.members = Air::sortedRoster(
        {member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true),
         member(2, QStringLiteral("Mariam"), Air::GroupRole::Member, true)});
    dossier->setInfo(info);
    QVERIFY(privacySwitch->isVisibleTo(dossier));
    QVERIFY(!privacySwitch->isChecked());
    QCOMPARE(privacySwitch->accessibleName(), AirStrings::text(Text::PrivacyOpen));
    QVERIFY(!part<QWidget>(dossier, "groupPrivacy")->isVisibleTo(dossier));
    QVERIFY(!key->isVisibleTo(dossier));

    // Opening is asked once; until the group takes it, the switch stays off.
    QVector<Air::GroupPrivacy> changes;
    QObject::connect(dossier, &AirGroupDossier::privacyChangeRequested, dossier,
                     [&changes](Air::GroupPrivacy privacy) { changes.append(privacy); });
    privacySwitch->click();
    QVERIFY(!privacySwitch->isChecked());
    QCOMPARE(changes.size(), 0);
    dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(showsText(dialog, AirStrings::text(Text::GroupOpenMessage)));
    part<AirButton>(dialog, "dialogCancel")->click();
    QCOMPARE(changes.size(), 0);
    privacySwitch->click();
    dialog = openDialog();
    QVERIFY(dialog);
    part<AirButton>(dialog, "dialogConfirm")->click();
    QCOMPARE(changes.size(), 1);
    QCOMPARE(changes.takeFirst(), Air::GroupPrivacy::Open);
    QVERIFY(!privacySwitch->isChecked());

    // toxcore took it: the key with Copy and QR, and the switch on.
    info.privacy = Air::GroupPrivacy::Open;
    dossier->setInfo(info);
    QVERIFY(privacySwitch->isChecked());
    QVERIFY(key->isVisibleTo(dossier));
    QCOMPARE(key->text(), Air::keyLines(groupKey));
    QVERIFY(part<QWidget>(dossier, "groupCopyKey")->isVisibleTo(dossier));
    QVERIFY(!part<QWidget>(dossier, "groupKeyHidden")->isVisibleTo(dossier));
    QVERIFY(showsText(dossier, AirStrings::groupPrivacyNote(Air::GroupPrivacy::Open)));

    // Closing it again goes without a question, and waits for toxcore as well.
    privacySwitch->click();
    QVERIFY(!openDialog());
    QCOMPARE(changes.size(), 1);
    QCOMPARE(changes.takeFirst(), Air::GroupPrivacy::InviteOnly);
    QVERIFY(privacySwitch->isChecked());
}

/**
 * toxcore lets an observer send nothing in the group, private messages included: the thread keeps
 * what the member wrote and says why there is no field, and the text typed before stays.
 */
void TestAirGroupViews::privateThreadTellsAnObserverWhyItCannotAnswer()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const thread = new AirPrivateThread(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const QString peerKey(64, QLatin1Char('A'));
    Air::LocalStore::PrivateLine line;
    line.groupKey = groupKey;
    line.peerKey = peerKey;
    line.text = QStringLiteral("Wa alaykum as-salam! I will give you the word after Friday.");
    line.date = QDateTime::currentMSecsSinceEpoch();
    thread->showMember(QStringLiteral("Mariam"), peerKey);
    thread->setLines({line});
    thread->open();

    auto* const field = part<AirTextField>(thread, "groupPrivateField");
    auto* const send = part<AirButton>(thread, "groupPrivateSend");
    auto* const blocked = part<QLabel>(thread, "groupPrivateBlocked");
    QVERIFY(thread->isWritable());
    QVERIFY(field->isVisibleTo(thread));
    QVERIFY(!blocked->isVisibleTo(thread));
    QSignalSpy sends(thread, &AirPrivateThread::sendRequested);
    field->edit()->setFocus();
    QTest::keyClicks(field->edit(), QStringLiteral("Salam"));
    QVERIFY(send->isEnabled());

    const QString reason = AirStrings::text(Text::GroupObserverNoPrivate);
    thread->setWritable(false, reason);
    QVERIFY(!thread->isWritable());
    QVERIFY(!field->isVisibleTo(thread));
    QVERIFY(!send->isVisibleTo(thread));
    QVERIFY(blocked->isVisibleTo(thread));
    QCOMPARE(blocked->text(), reason);
    QVERIFY(showsText(thread, line.text));
    // Enter reaches nothing that sends.
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(sends.count(), 0);

    // The role comes back: the field with what was typed.
    thread->setWritable(true);
    QVERIFY(field->isVisibleTo(thread));
    QVERIFY(!blocked->isVisibleTo(thread));
    QCOMPARE(field->text(), QStringLiteral("Salam"));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(sends.count(), 1);
    QCOMPARE(sends.at(0).at(1).toString(), QStringLiteral("Salam"));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, #110): a private message sent while our own node is not online waits
 * on this computer: its line says it is in transit, in the colour of waiting, until it goes.
 */
void TestAirGroupViews::aPrivateMessageThatWaitsSaysItIsInTransit()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const thread = new AirPrivateThread(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const QString peerKey(64, QLatin1Char('A'));
    Air::LocalStore::PrivateLine line;
    line.groupKey = groupKey;
    line.peerKey = peerKey;
    line.ours = true;
    line.text = QStringLiteral("Salam, shall we meet after Asr?");
    line.date = QDateTime::currentMSecsSinceEpoch();
    line.waiting = true;
    thread->showMember(QStringLiteral("Mariam"), peerKey);
    thread->setLines({line});
    thread->open();

    const QString transit = AirStrings::deliveryText(Air::Delivery::Transit);
    auto* const mark = thread->findChild<QLabel*>(QStringLiteral("privateLineTransit"));
    QVERIFY(mark);
    QCOMPARE(mark->text(), transit);
    QVERIFY(mark->isVisibleTo(thread));
    QVERIFY(showsText(thread, line.text));
    const QList<QWidget*> parts = thread->findChildren<QWidget*>();
    QVERIFY(std::any_of(parts.cbegin(), parts.cend(), [&transit](const QWidget* part) {
        return part->accessibleName().endsWith(transit);
    }));

    // It went: the time alone again.
    line.waiting = false;
    thread->setLines({line});
    QVERIFY(!thread->findChild<QLabel*>(QStringLiteral("privateLineTransit")));
    // The layout shows the new line a turn of the event loop later.
    QTRY_VERIFY(showsText(thread, line.text));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): toxcore counts
 * a group connected, and its members online, for a while after the network goes. While our own
 * node is not online the head of the dossier says its state, as the header does, with no count;
 * nobody gets a message now, and the line under the members says the message waits; a member's
 * row says the role alone, with no dot. The same members say their presence again once it is back.
 */
void TestAirGroupViews::theDossierSaysNoPresenceWhileOurNodeIsNotOnline()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Founder;
    info.privacy = Air::GroupPrivacy::InviteOnly;
    // As GroupChatForm gives them then (Air::membersWhileOwnNode): nobody online but us.
    info.members = Air::sortedRoster(Air::membersWhileOwnNode(
        {member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true),
         member(2, QStringLiteral("Mariam"), Air::GroupRole::Moderator, true),
         member(3, QStringLiteral("Li Wei"), Air::GroupRole::Member, false)},
        false));
    info.reach = Air::GroupReach::make(3, 3, 0, true, info.privacy);
    info.network = Air::NetworkState::Offline;
    dossier->setInfo(info);
    dossier->open();

    QVERIFY(showsText(dossier, AirStrings::networkTitle(Air::NetworkState::Offline)));
    QVERIFY(!showsText(dossier, AirStrings::groupHeaderText(info.reach)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupMembers)));
    QVERIFY(!showsText(dossier, AirStrings::text(Text::GroupWhoGetsNow)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::ComposeHintSelfOffline)));
    QList<QAbstractButton*> rows =
        dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"));
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows.first()->accessibleName(),
             AirStrings::text(Text::GroupMemberStatus)
                 .arg(QStringLiteral("\u2068Mariam\u2069"),
                      AirStrings::groupRoleText(Air::GroupRole::Moderator)));
    for (QAbstractButton* row : rows) {
        QVERIFY(!row->accessibleName().contains(AirStrings::text(Text::GroupMemberOffline)));
    }
    info.network = Air::NetworkState::Connecting;
    dossier->setInfo(info);
    QVERIFY(showsText(dossier, AirStrings::networkTitle(Air::NetworkState::Connecting)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::ComposeHintSelfConnecting)));

    // Back, with the same members: their presence again, and who gets a message now.
    info.network = Air::NetworkState::Direct;
    dossier->setInfo(info);
    QVERIFY(showsText(dossier, AirStrings::groupHeaderText(info.reach)));
    QVERIFY(showsText(dossier, AirStrings::text(Text::GroupWhoGetsNow)));
    rows = dossier->findChildren<QAbstractButton*>(QStringLiteral("groupMember"));
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows.first()->accessibleName(),
             AirStrings::text(Text::GroupMemberStatus)
                 .arg(QStringLiteral("\u2068Mariam\u2069"),
                      AirStrings::groupMemberStatusText(info.members.at(1))));
    QVERIFY(rows.first()->accessibleName().contains(AirStrings::text(Text::GroupMemberOffline)));
}

/**
 * KHANDAQ (30.11.2026): a private message holds 1371 bytes, one less than a group message, since
 * every released toxcore refuses one of 1372 when it arrives (Air::groupPrivateMessageLimitBytes).
 * From 1372 on Send waits, the counter says by how much, and Enter sends nothing.
 */
void TestAirGroupViews::privateThreadSendsAtMost1371Bytes()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const thread = new AirPrivateThread(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    thread->showMember(QStringLiteral("Mariam"), QString(64, QLatin1Char('A')));
    thread->open();

    auto* const field = part<AirTextField>(thread, "groupPrivateField");
    auto* const send = part<AirButton>(thread, "groupPrivateSend");
    QSignalSpy sends(thread, &AirPrivateThread::sendRequested);
    field->edit()->setFocus();
    // Bytes of UTF-8, not letters: 685 Cyrillic letters and a full stop are 1371 bytes.
    const QString fits = QString(685, QChar(0x0436)) + QLatin1Char('.');
    field->edit()->setPlainText(fits);
    QVERIFY(send->isEnabled());

    field->edit()->moveCursor(QTextCursor::End);
    QTest::keyClicks(field->edit(), QStringLiteral("!"));
    QCOMPARE(field->text().toUtf8().size(), 1372);
    QVERIFY(!send->isEnabled());
    QVERIFY(showsText(thread, AirStrings::groupCounterText(-1)));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(sends.count(), 0);

    // Back within the limit, with no byte left, it goes whole.
    QTest::keyClick(field->edit(), Qt::Key_Backspace);
    QVERIFY(send->isEnabled());
    QVERIFY(showsText(thread, AirStrings::groupCounterText(0)));
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QCOMPARE(sends.count(), 1);
    QCOMPARE(sends.at(0).at(1).toString(), fits);
}

/**
 * KHANDAQ (26.11.2026): the members to mention over the field. The field keeps the keyboard: while
 * the list shows, Up and Down move the choice round the ends, Enter and Tab take it without a line
 * break or a tab in the field, Escape closes the list; once it is closed the keys are the field's
 * again. A click takes a row; the choice stays on its member while what is offered changes.
 */
/**
 * KHANDAQ (inbox #81): the member we traded IDs with through the group wears the photo of their
 * contact wherever the group draws a tile of them: the rows of the dossier and the mention list,
 * under the name they have in the group. A member we traded nothing with keeps the initials, and so
 * does that member again once their contact is removed (GroupChatForm::memberPhotos leaves them
 * out).
 */
/**
 * KHANDAQ (APP-08, design/DESIGN.md, Colour, theme_vectors.json `tile`): among the members your own
 * row wears your initials `on-ink` on `ink`, as the "you" block does and as on the phones; anyone
 * else's are in their tone on `sunken`. A row that turns from you to another member, or back,
 * changes its tile with it.
 */
void TestAirGroupViews::yourOwnRowWearsYourTileInInk()
{
    const auto near = [](const QColor& one, const QColor& other) {
        return qAbs(one.red() - other.red()) <= 2 && qAbs(one.green() - other.green()) <= 2
               && qAbs(one.blue() - other.blue()) <= 2;
    };
    // The ground of a tile, at the middle of its top, inside its outline and above its letters;
    // and whether any of its pixels has the colour of its letters.
    const auto groundOf = [](AirTile* tile) {
        const QImage image = tile->grab().toImage();
        return image.pixelColor(image.width() / 2, image.height() / 6);
    };
    const auto hasLettersOf = [&near](AirTile* tile, const QColor& ink) {
        const QImage image = tile->grab().toImage();
        for (int y = image.height() / 4; y < image.height() * 3 / 4; ++y) {
            for (int x = image.width() / 4; x < image.width() * 3 / 4; ++x) {
                if (near(image.pixelColor(x, y), ink)) {
                    return true;
                }
            }
        }
        return false;
    };
    const AirStyle& style = AirStyle::instance();
    const QColor ink = style.color(AirTokens::Color::Ink);
    const QColor onInk = style.color(AirTokens::Color::OnInk);
    const QColor sunken = style.color(AirTokens::Color::Sunken);

    QWidget host;
    host.resize(420, 120);
    const Air::GroupMember you =
        member(1, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true);
    const Air::GroupMember other =
        member(2, QStringLiteral("Maryam"), Air::GroupRole::Member, true);
    auto* const yours = new AirMemberRow(you, true, &host);
    auto* const theirs = new AirMemberRow(other, true, &host);
    yours->setGeometry(0, 0, 420, yours->sizeHint().height());
    theirs->setGeometry(0, 60, 420, theirs->sizeHint().height());
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirTile* const yourTile = yours->findChild<AirTile*>();
    AirTile* const theirTile = theirs->findChild<AirTile*>();
    QVERIFY(yourTile && theirTile);
    // The two rows as a picture, with KHANDAQ_THEME_SHOTS naming a folder.
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (!folder.isEmpty()) {
        QVERIFY(host.grab().save(QDir(folder).filePath(QStringLiteral("members-own-row.png"))));
    }

    QVERIFY2(near(groundOf(yourTile), ink), qPrintable(groundOf(yourTile).name()));
    QVERIFY(hasLettersOf(yourTile, onInk));
    QVERIFY2(near(groundOf(theirTile), sunken), qPrintable(groundOf(theirTile).name()));
    QVERIFY(!hasLettersOf(theirTile, onInk));

    // The row kept for another member, and back.
    QVERIFY(yours->setMember(other, true));
    QVERIFY(near(groundOf(yourTile), sunken));
    QVERIFY(yours->setMember(you, true));
    QVERIFY(near(groundOf(yourTile), ink));
}

void TestAirGroupViews::aMemberWithAContactWearsTheirPhotoOnEveryTile()
{
    const QColor colour(20, 180, 90);
    QPixmap photo(64, 64);
    photo.fill(colour);
    const Air::GroupMember traded =
        member(2, QStringLiteral("Maryam"), Air::GroupRole::Member, true);
    const Air::GroupMember stranger =
        member(3, QStringLiteral("Yusuf"), Air::GroupRole::Member, true);
    const QHash<QString, QPixmap> photos{{traded.publicKey, photo}};

    QWidget host;
    host.resize(1000, 600);
    auto* const field = new QTextEdit(&host);
    field->setGeometry(0, 540, 600, 60);
    auto* const mentions = new AirMentionList(field, &host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));

    // The mention list.
    QVector<Air::MentionChoice> choices;
    for (const Air::GroupMember& one : {traded, stranger}) {
        Air::MentionChoice choice;
        choice.member = one;
        choice.handle = one.name;
        choices.append(choice);
    }
    mentions->setChoices(choices, photos);
    mentions->setGeometry(0, 0, 360, mentions->sizeHint().height());
    const QList<AirTile*> offered = mentions->findChildren<AirTile*>();
    QCOMPARE(offered.size(), 2);
    QVERIFY(wearsPhoto(offered.at(0), colour));
    QVERIFY(!wearsPhoto(offered.at(1), colour));
    mentions->setChoices(choices);
    QVERIFY(!wearsPhoto(offered.at(0), colour));

    // The rows of the dossier, made once and kept while the members stay as they were.
    CrowdedDossier dossier(3);
    QVERIFY(QTest::qWaitForWindowExposed(&dossier.host));
    const auto rowOf = [&dossier](const QString& key) -> AirMemberRow* {
        for (AirMemberRow* const row : dossier.dossier->findChildren<AirMemberRow*>()) {
            if (row->member().publicKey == key) {
                return row;
            }
        }
        return nullptr;
    };
    const auto tileOf = [&rowOf](const QString& key) -> AirTile* {
        AirMemberRow* const row = rowOf(key);
        return row ? row->findChild<AirTile*>() : nullptr;
    };
    QVERIFY(tileOf(keyOf(2)));
    QVERIFY(!wearsPhoto(tileOf(keyOf(2)), colour));
    AirMemberRow* const before = rowOf(keyOf(2));
    dossier.info.memberPhotos.insert(keyOf(2), photo);
    dossier.refresh();
    QCOMPARE(rowOf(keyOf(2)), before);
    QVERIFY(wearsPhoto(tileOf(keyOf(2)), colour));
    QVERIFY(!wearsPhoto(tileOf(keyOf(3)), colour));
    QVERIFY(!wearsPhoto(tileOf(keyOf(1)), colour));
    // A member who comes makes the rows again: the photo stays with its member.
    Air::GroupMember newcomer = member(4, QStringLiteral("Zaynab"), Air::GroupRole::Member, true);
    newcomer.publicKey = keyOf(4);
    dossier.info.members.append(newcomer);
    dossier.refresh();
    QVERIFY(rowOf(keyOf(4)));
    QVERIFY(wearsPhoto(tileOf(keyOf(2)), colour));
    QVERIFY(!wearsPhoto(tileOf(keyOf(4)), colour));
    // The contact is removed: the initials again, in the row kept.
    dossier.info.memberPhotos.clear();
    dossier.refresh();
    QVERIFY(!wearsPhoto(tileOf(keyOf(2)), colour));
}

void TestAirGroupViews::mentionListTakesTheKeysOfTheFieldWhileItShows()
{
    QWidget host;
    host.resize(600, 500);
    auto* const field = new QTextEdit(&host);
    field->setGeometry(0, 440, 600, 60);
    auto* const list = new AirMentionList(field, &host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    QVERIFY(!list->isVisible());

    QVector<Air::MentionChoice> choices;
    for (quint32 i = 1; i <= 8; ++i) {
        Air::MentionChoice choice;
        choice.member = member(i, QStringLiteral("Member %1").arg(i), Air::GroupRole::Member, true);
        choice.handle = QStringLiteral("Member_%1").arg(i);
        choices.append(choice);
    }
    QStringList taken;
    int dismissed = 0;
    QObject::connect(list, &AirMentionList::chosen, list,
                     [&taken](const Air::MentionChoice& choice) { taken.append(choice.handle); });
    QObject::connect(list, &AirMentionList::dismissed, list, [&dismissed] { ++dismissed; });

    list->setChoices(choices);
    QVERIFY(list->isVisible());
    // As many rows as fit at once; typing narrows the rest down.
    QCOMPARE(list->sizeHint().height(),
             AirMentionList::maxRows * AirTokens::Size::rowDeskCompact + 2 * AirTokens::Space::s4);
    list->setGeometry(0, 0, 360, list->sizeHint().height());
    QCOMPARE(list->choice().handle, QStringLiteral("Member_1"));

    QTest::keyClick(field, Qt::Key_Down);
    QCOMPARE(list->choice().handle, QStringLiteral("Member_2"));
    QTest::keyClick(field, Qt::Key_Up);
    QTest::keyClick(field, Qt::Key_Up);
    QCOMPARE(list->choice().handle, QStringLiteral("Member_6"));

    QTest::keyClick(field, Qt::Key_Tab);
    QTest::keyClick(field, Qt::Key_Return);
    QCOMPARE(taken, (QStringList{QStringLiteral("Member_6"), QStringLiteral("Member_6")}));
    QVERIFY(field->toPlainText().isEmpty());

    // The choice stays on its member while the members offered change.
    list->setChoices(choices.mid(3));
    QCOMPARE(list->choice().handle, QStringLiteral("Member_6"));

    // A click takes the row under it.
    QTest::mouseClick(list, Qt::LeftButton, Qt::NoModifier,
                      QPoint(list->width() / 2,
                             AirTokens::Space::s4 + AirTokens::Size::rowDeskCompact
                                 + AirTokens::Size::rowDeskCompact / 2));
    QCOMPARE(taken.last(), QStringLiteral("Member_5"));

    QTest::keyClick(field, Qt::Key_Escape);
    QCOMPARE(dismissed, 1);
    QVERIFY(!list->isVisible());
    // Closed, the keys are the field's again.
    QTest::keyClick(field, Qt::Key_Return);
    QCOMPARE(taken.size(), 3);
    QCOMPARE(field->toPlainText(), QStringLiteral("\n"));

    list->setChoices(choices.mid(0, 2));
    QVERIFY(list->isVisible());
    list->setChoices({});
    QVERIFY(!list->isVisible());
}

/**
 * KHANDAQ (inbox #52, parity with iOS 29.11): a big group brings its members again every few
 * seconds (GroupChatForm::refreshMembers). A change of presence leaves the dossier scrolled as it
 * was, the keyboard in the search field with nothing typed, and the rows on the screen where they
 * stood.
 */
void TestAirGroupViews::aChangeOfPresenceLeavesTheDossierWhereItWasScrolled()
{
    CrowdedDossier crowded(30);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    AirTextField* const search = crowded.search();
    QVERIFY(search->isVisibleTo(crowded.dossier));
    QScrollArea* const scroller = scrollerOf(crowded.dossier, search);
    QVERIFY(scroller);
    QScrollBar* const bar = scroller->verticalScrollBar();
    QTRY_VERIFY(bar->maximum() > 0);
    search->edit()->setFocus(Qt::MouseFocusReason);
    QTRY_VERIFY(search->edit()->hasFocus());
    // Scrolled down past the field, as the wheel does it.
    bar->setValue(bar->maximum() / 2);
    QTest::qWait(100);
    const int scrolled = bar->value();
    QVERIFY(scrolled > 0);
    int top = 0;
    const AirMemberRow* const onTop = firstRowOnScreen(scroller, &top);
    QVERIFY(onTop);
    const QString onTopKey = onTop->member().publicKey;

    // The last member goes offline, and comes back.
    for (const bool online : {false, true}) {
        crowded.info.members.last().online = online;
        crowded.refresh();
        QCOMPARE(bar->value(), scrolled);
        int topNow = 0;
        const AirMemberRow* const onTopNow = firstRowOnScreen(scroller, &topNow);
        QVERIFY(onTopNow);
        QCOMPARE(onTopNow->member().publicKey, onTopKey);
        QCOMPARE(topNow, top);
        QVERIFY(search->edit()->hasFocus());
    }
}

/**
 * KHANDAQ (inbox #52, parity with iOS 29.11): a member who comes above the rows on the screen, and
 * goes again, moves none of them: the first row on the screen stays where it stood.
 */
void TestAirGroupViews::aMemberWhoComesAboveTheScreenMovesNoRowOnIt()
{
    CrowdedDossier crowded(30);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    QScrollArea* const scroller = scrollerOf(crowded.dossier, crowded.search());
    QVERIFY(scroller);
    QScrollBar* const bar = scroller->verticalScrollBar();
    QTRY_VERIFY(bar->maximum() > 0);
    bar->setValue(bar->maximum() / 2);
    QTest::qWait(100);
    int top = 0;
    const AirMemberRow* const onTop = firstRowOnScreen(scroller, &top);
    QVERIFY(onTop);
    const QString onTopKey = onTop->member().publicKey;
    QVERIFY(onTop->member().name > QStringLiteral("Aaron"));

    // Aaron comes, the first of the members by name, and goes again.
    Air::GroupMember aaron = member(31, QStringLiteral("Aaron"), Air::GroupRole::Member, true);
    aaron.publicKey = keyOf(31);
    for (const bool comes : {true, false}) {
        if (comes) {
            crowded.info.members.append(aaron);
        } else {
            crowded.info.members.removeAll(aaron);
        }
        crowded.refresh();
        int topNow = 0;
        const AirMemberRow* const onTopNow = firstRowOnScreen(scroller, &topNow);
        QVERIFY(onTopNow);
        QCOMPARE(onTopNow->member().publicKey, onTopKey);
        QCOMPARE(topNow, top);
    }
}

/**
 * KHANDAQ (inbox #52, parity with iOS 29.11): the member of the first row on the screen goes
 * offline, and down the order: the screen stays with the rows that keep their place, not with them.
 */
void TestAirGroupViews::theMemberOnTopWhoGoesOfflineTakesTheScreenNowhere()
{
    CrowdedDossier crowded(30);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    QScrollArea* const scroller = scrollerOf(crowded.dossier, crowded.search());
    QVERIFY(scroller);
    QScrollBar* const bar = scroller->verticalScrollBar();
    QTRY_VERIFY(bar->maximum() > 0);
    bar->setValue(bar->maximum() / 2);
    QTest::qWait(100);
    int top = 0;
    const AirMemberRow* onTop = firstRowOnScreen(scroller, &top);
    QVERIFY(onTop);
    // Its top on the top of the screen, with no row cut above it.
    bar->setValue(bar->value() + top);
    QTest::qWait(100);
    onTop = firstRowOnScreen(scroller, &top);
    QVERIFY(onTop);
    QCOMPARE(top, 0);
    const QString goes = onTop->member().publicKey;
    const auto topOf = [scroller](const QString& key) {
        for (const AirMemberRow* const row : scroller->widget()->findChildren<AirMemberRow*>()) {
            if (row->isVisibleTo(scroller->widget()) && row->member().publicKey == key) {
                return row->mapTo(scroller->viewport(), QPoint(0, 0)).y();
            }
        }
        return -1;
    };
    // The row under theirs, and where it stands.
    QString under;
    int underTop = std::numeric_limits<int>::max();
    for (const AirMemberRow* const row : scroller->widget()->findChildren<AirMemberRow*>()) {
        const int y = row->mapTo(scroller->viewport(), QPoint(0, 0)).y();
        if (row->isVisibleTo(scroller->widget()) && y > 0 && y < underTop) {
            under = row->member().publicKey;
            underTop = y;
        }
    }
    QVERIFY(!under.isEmpty());

    for (Air::GroupMember& one : crowded.info.members) {
        if (one.publicKey == goes) {
            one.online = false;
        }
    }
    crowded.refresh();
    QCOMPARE(topOf(under), underTop);
    QVERIFY(topOf(goes) != 0);
}

/**
 * KHANDAQ (inbox #55, parity with iOS 29.11): the dossier offers the search from 20 members on and
 * keeps it while it is open: a member who goes takes it away neither before a search nor from under
 * one. A dossier opened with fewer than 20 members has none, as before, and what was typed before
 * it folded filters nothing.
 */
void TestAirGroupViews::theSearchOfTheMembersStaysWhileTheDossierIsOpen()
{
    CrowdedDossier crowded(20);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    AirTextField* const search = crowded.search();
    const auto rows = [&crowded] {
        int shown = 0;
        for (const AirMemberRow* const row : crowded.dossier->findChildren<AirMemberRow*>()) {
            shown += row->isVisibleTo(crowded.dossier) ? 1 : 0;
        }
        return shown;
    };
    QVERIFY(search->isVisibleTo(crowded.dossier));
    QCOMPARE(rows(), 20);

    // Before a search: Member 20 goes, and toxcore lists 19.
    crowded.info.members.removeLast();
    crowded.refresh();
    QVERIFY(search->isVisibleTo(crowded.dossier));
    QCOMPARE(rows(), 19);

    // Under a search: "Member 1" finds Member 10 to Member 19, and Member 19 goes.
    QTest::keyClicks(search->edit(), QStringLiteral("Member 1"));
    QTRY_COMPARE(rows(), 10);
    crowded.info.members.removeLast();
    crowded.refresh();
    QVERIFY(search->isVisibleTo(crowded.dossier));
    QCOMPARE(search->text(), QStringLiteral("Member 1"));
    QCOMPARE(rows(), 9);
    search->edit()->selectAll();
    QTest::keyClick(search->edit(), Qt::Key_Backspace);
    QTRY_COMPARE(rows(), 18);

    // Folded under a search and opened again with 18: no search, and none that filters.
    QTest::keyClicks(search->edit(), QStringLiteral("Member 1"));
    QTRY_COMPARE(rows(), 9);
    crowded.dossier->close();
    QTRY_VERIFY(!crowded.dossier->isVisible());
    crowded.dossier->open();
    crowded.refresh();
    QVERIFY(!search->isVisibleTo(crowded.dossier));
    QVERIFY(search->text().isEmpty());
    QCOMPARE(rows(), 18);
}

/**
 * KHANDAQ (inbox #105): the old members stand at the end of the list, under a heading that is there
 * with one of them under it only: not without any, nor once a search leaves none of them. The row
 * of an old member on the screen stays where it stood while a member comes over the heading.
 */
void TestAirGroupViews::theMembersNotSeenForLongStandUnderTheirHeading()
{
    CrowdedDossier crowded(30);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    const auto heading = [&crowded] {
        return crowded.dossier->findChild<QLabel*>(QStringLiteral("groupMembersOld"));
    };
    QVERIFY(!heading());

    // All but you, Member 02 and Member 03.
    for (Air::GroupMember& one : crowded.info.members) {
        one.old = one.publicKey > keyOf(3);
        one.listed = !one.old;
        one.online = !one.old;
    }
    crowded.refresh();
    QVERIFY(heading());
    QCOMPARE(heading()->text(), AirStrings::text(Text::GroupMembersOld));
    QVERIFY(heading()->isVisibleTo(crowded.dossier));
    for (const Air::GroupMember& one : crowded.info.members) {
        const AirMemberRow* const row = rowOf(crowded.dossier, one.publicKey);
        QVERIFY2(row, qPrintable(one.name));
        QVERIFY2((row->y() > heading()->y()) == one.old, qPrintable(one.name));
    }

    AirTextField* const search = crowded.search();
    QTest::keyClicks(search->edit(), QStringLiteral("Member 02"));
    QTRY_VERIFY(!heading());
    // "Member 0" finds Member 04 to Member 09 too.
    QTest::keyClick(search->edit(), Qt::Key_Backspace);
    QTRY_VERIFY(heading());
    search->edit()->selectAll();
    QTest::keyClick(search->edit(), Qt::Key_Backspace);
    QTRY_VERIFY(rowOf(crowded.dossier, keyOf(30)));

    // Aaron comes, the first of the members by name.
    QScrollArea* const scroller = scrollerOf(crowded.dossier, search);
    QVERIFY(scroller);
    QScrollBar* const bar = scroller->verticalScrollBar();
    QTRY_VERIFY(bar->maximum() > 0);
    bar->setValue(bar->maximum() * 3 / 4);
    QTest::qWait(100);
    int top = 0;
    const AirMemberRow* const onTop = firstRowOnScreen(scroller, &top);
    QVERIFY(onTop);
    QVERIFY(onTop->member().old);
    const QString onTopKey = onTop->member().publicKey;
    Air::GroupMember aaron = member(31, QStringLiteral("Aaron"), Air::GroupRole::Member, true);
    aaron.publicKey = keyOf(31);
    crowded.info.members.append(aaron);
    crowded.refresh();
    int topNow = 0;
    const AirMemberRow* const onTopNow = firstRowOnScreen(scroller, &topNow);
    QVERIFY(onTopNow);
    QCOMPARE(onTopNow->member().publicKey, onTopKey);
    QCOMPARE(topNow, top);
    QVERIFY(rowOf(crowded.dossier, aaron.publicKey)->y() < heading()->y());

    for (Air::GroupMember& one : crowded.info.members) {
        one.old = false;
    }
    crowded.refresh();
    QVERIFY(!heading());
}

/**
 * KHANDAQ (inbox #50, parity with iOS 29.11): a member known from before whom toxcore does not
 * list now is offered what a key allows, from their row as from their name over an entry: no
 * private message and no role to change until they reconnect. The members it does not list share
 * one peer number: an update that makes the rows again leaves the focus on the row of that member,
 * and no row takes it back once it went on to the search.
 */
void TestAirGroupViews::aMemberKnownFromBeforeIsOfferedWhatAKeyAllowsAndKeepsTheFocus()
{
    CrowdedDossier crowded(30);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    crowded.info.selfRole = Air::GroupRole::Founder;
    // The last five were members before the start, and toxcore does not list them yet.
    const int count = crowded.info.members.size();
    for (int index = count - 5; index < count; ++index) {
        Air::GroupMember& known = crowded.info.members[index];
        known.peerId = std::numeric_limits<quint32>::max();
        known.online = false;
        known.listed = false;
    }
    crowded.refresh();
    // The first of them in the list, and the first member toxcore lists.
    Air::GroupMember unlisted;
    Air::GroupMember listed;
    for (const Air::GroupMember& one : crowded.info.members) {
        if (!one.listed && unlisted.publicKey.isEmpty()) {
            unlisted = one;
        } else if (one.listed && !one.isSelf && listed.publicKey.isEmpty()) {
            listed = one;
        }
    }
    QVERIFY(!unlisted.publicKey.isEmpty());
    QVERIFY(listed.listed);
    // That member goes offline or comes back: the rows are shown again.
    const auto listedGoes = [&crowded, &listed](bool online) {
        for (Air::GroupMember& one : crowded.info.members) {
            if (one.publicKey == listed.publicKey) {
                one.online = online;
            }
        }
        crowded.refresh();
    };

    // The focus on the row of a member toxcore does not list stays with them, not with another
    // one of the peer number they share.
    rowOf(crowded.dossier, unlisted.publicKey)->setFocus(Qt::TabFocusReason);
    QTRY_VERIFY(rowOf(crowded.dossier, unlisted.publicKey)->hasFocus());
    listedGoes(false);
    AirMemberRow* const focusedRow = rowOf(crowded.dossier, unlisted.publicKey);
    QVERIFY(focusedRow);
    QVERIFY(focusedRow->hasFocus());
    // Once the focus went on to the search, the row it left does not take it back.
    AirTextField* const search = crowded.search();
    QVERIFY(search);
    search->edit()->setFocus(Qt::MouseFocusReason);
    QTRY_VERIFY(search->edit()->hasFocus());
    listedGoes(true);
    QVERIFY(search->edit()->hasFocus());

    // Their menu, from their row and from their name, offers what a key allows. KHANDAQ (GRP-02):
    // Key and link too, their own page.
    const QStringList keyOnly{AirStrings::text(Text::GroupContactAdd),
                              AirStrings::text(Text::GroupMemberMute),
                              AirStrings::text(Text::GroupMemberHide),
                              AirStrings::text(Text::GroupMemberDetails)};
    AirMemberRow* const unlistedRow = rowOf(crowded.dossier, unlisted.publicKey);
    QVERIFY(unlistedRow);
    QCOMPARE(menuTexts([unlistedRow] { unlistedRow->click(); }), keyOnly);
    const QPoint underName = crowded.host.mapToGlobal(QPoint(200, 300));
    QCOMPARE(menuTexts([&] { crowded.dossier->showMemberMenu(unlisted, underName, crowded.info); }),
             keyOnly);
    // A member toxcore lists is offered all of it.
    const QStringList all =
        menuTexts([&] { crowded.dossier->showMemberMenu(listed, underName, crowded.info); });
    QCOMPARE(all.value(0), AirStrings::text(Text::GroupWritePrivately));
    QVERIFY(all.contains(QStringLiteral("-")));
}

/**
 * KHANDAQ (task 19A, 03.12.2026): the dossier keeps a row for each member across its refreshes,
 * across a new language too: the row says it in the new language to a screen reader and its tile
 * stands at the start edge of the new direction.
 */
void TestAirGroupViews::aRowKeptThroughANewLanguageSaysItAndTurnsWithIt()
{
    CrowdedDossier crowded(5);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    QTest::qWait(50);
    const Air::GroupMember mariam = crowded.info.members.value(1);
    QVERIFY(!mariam.isSelf);
    const QPointer<AirMemberRow> row = rowOf(crowded.dossier, mariam.publicKey);
    QVERIFY(row);
    const QString englishHint = row->toolTip();
    QCOMPARE(englishHint, AirStrings::text(Text::GroupMemberHint));
    const auto tileStart = [&row] {
        const AirTile* const tile = row->findChild<AirTile*>();
        return tile && tile->geometry().center().x() < row->width() / 2;
    };
    QVERIFY(tileStart());

    struct English
    {
        ~English()
        {
            Translator::translate(QStringLiteral("en"));
        }
    } english;
    Translator::translate(QStringLiteral("ar"));
    QTest::qWait(100);
    QVERIFY2(row, "the row of the member was made again");
    QVERIFY(row->toolTip() != englishHint);
    QCOMPARE(row->toolTip(), AirStrings::text(Text::GroupMemberHint));
    QCOMPARE(row->accessibleDescription(), AirStrings::text(Text::GroupMemberHint));
    QCOMPARE(row->accessibleName(),
             AirStrings::text(Text::GroupMemberStatus)
                 .arg(Names::isolate(mariam.name), AirStrings::groupMemberStatusText(mariam, true)));
    QVERIFY(!tileStart());

    Translator::translate(QStringLiteral("en"));
    QTest::qWait(100);
    QVERIFY(row);
    QCOMPARE(row->toolTip(), englishHint);
    QVERIFY(tileStart());
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rules 18 to 20 and 22): a list hidden from an
 * ordinary member shows, in their order, the founder, the moderators and you, and the line that the
 * others are hidden under them; its numbers count everyone, its search finds and counts the rows it
 * shows, and the menu of a member it shows keeps Add to contacts.
 */
void TestAirGroupViews::aListHiddenFromUsShowsTheFounderTheModeratorsAndYou()
{
    CrowdedDossier crowded(25);
    QVERIFY(QTest::qWaitForWindowExposed(&crowded.host));
    for (Air::GroupMember& one : crowded.info.members) {
        if (one.publicKey == keyOf(2)) {
            one.role = Air::GroupRole::Founder;
        } else if (one.publicKey == keyOf(3)) {
            one.role = Air::GroupRole::Moderator;
        }
    }
    crowded.refresh();
    const auto rows = [&crowded] {
        QStringList shown;
        for (const AirMemberRow* const row : crowded.dossier->findChildren<AirMemberRow*>()) {
            if (row->isVisibleTo(crowded.dossier)) {
                shown.append(row->member().publicKey);
            }
        }
        shown.sort();
        return shown;
    };
    auto* const others = part<QLabel>(crowded.dossier, "groupMembersHidden");
    QCOMPARE(rows().size(), 25);
    QVERIFY(!others->isVisibleTo(crowded.dossier));
    const QString title = AirStrings::groupMembersTitle(crowded.info.reach, 25, true);
    const QString note = AirStrings::groupMembersNote(crowded.info.reach);
    QVERIFY(showsText(crowded.dossier, title));
    QVERIFY(showsText(crowded.dossier, note));

    crowded.info.listHidden = true;
    crowded.refresh();
    QCOMPARE(rows(), (QStringList{keyOf(1), keyOf(2), keyOf(3)}));
    QVERIFY(others->isVisibleTo(crowded.dossier));
    QCOMPARE(others->text(), AirStrings::text(Text::GroupHiddenListOthers));
    // Rule 19: the numbers are those of every member.
    QVERIFY(showsText(crowded.dossier, title));
    QVERIFY(showsText(crowded.dossier, note));
    // Rule 20: a search finds among the rows shown alone ("Member" names 24 members).
    AirTextField* const search = crowded.search();
    QVERIFY(search->isVisibleTo(crowded.dossier));
    QTest::keyClicks(search->edit(), QStringLiteral("Member"));
    QTRY_COMPARE(rows(), (QStringList{keyOf(2), keyOf(3)}));
    search->edit()->selectAll();
    QTest::keyClick(search->edit(), Qt::Key_Backspace);
    QTRY_COMPARE(rows().size(), 3);
    // Opened again, its search counts the 3 rows it shows: under 20, none.
    crowded.dossier->close();
    QTRY_VERIFY(!crowded.dossier->isVisible());
    crowded.dossier->open();
    crowded.refresh();
    QVERIFY(!search->isVisibleTo(crowded.dossier));
    QCOMPARE(rows().size(), 3);

    // Rule 22: the founder's menu keeps Add to contacts.
    const QPoint at = crowded.host.mapToGlobal(QPoint(200, 300));
    Air::GroupMember founder;
    for (const Air::GroupMember& one : crowded.info.members) {
        if (one.publicKey == keyOf(2)) {
            founder = one;
        }
    }
    QVERIFY(popupTexts([&] { crowded.dossier->showMemberMenu(founder, at, crowded.info); })
                .contains(AirStrings::text(Text::GroupContactAdd)));

    // Shown again: everyone, and no line.
    crowded.info.listHidden = false;
    crowded.refresh();
    QCOMPARE(rows().size(), 25);
    QVERIFY(!others->isVisibleTo(crowded.dossier));

    // A list that leaves nobody out says nothing of others.
    for (Air::GroupMember& one : crowded.info.members) {
        one.role = one.isSelf ? Air::GroupRole::Member : Air::GroupRole::Moderator;
    }
    crowded.info.listHidden = true;
    crowded.refresh();
    QCOMPARE(rows().size(), 25);
    QVERIFY(!others->isVisibleTo(crowded.dossier));
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list, with its note,
 * to the founder and the moderators of a group whose chat id is known, never in Khandaq Community;
 * on while the state held says hidden. A click shows the state held until setInfo brings the change,
 * and is told only while the group is connected; a moderator is told why it waits.
 */
void TestAirGroupViews::hideTheMemberListIsTheSwitchOfTheFounderAndTheModerators()
{
    QWidget host;
    host.resize(600, 900);
    auto* const column = new QVBoxLayout(&host);
    auto* const setup = new AirGroupSetup(&host);
    column->addWidget(setup);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));

    AirGroupSetupInfo info;
    info.manager = true;
    info.connected = true;
    info.groupChatId = QByteArray::fromHex(groupKey.toLatin1());
    setup->setInfo(info);
    auto* const hide = part<AirSwitch>(setup, "groupHiddenList");
    auto* const note = part<QLabel>(setup, "groupHiddenListNote");
    auto* const offline = part<QLabel>(setup, "groupHiddenListOffline");
    QVERIFY(hide->isVisibleTo(&host));
    QVERIFY(showsText(setup, AirStrings::text(Text::GroupHiddenListSwitch)));
    QCOMPARE(hide->accessibleName(), AirStrings::text(Text::GroupHiddenListSwitch));
    QVERIFY(note->isVisibleTo(&host));
    QCOMPARE(note->text(), AirStrings::text(Text::GroupHiddenListNote));
    QVERIFY(!offline->isVisibleTo(&host));
    QVERIFY(!hide->isChecked());
    QVERIFY(hide->isEnabled());

    QVector<bool> chosen;
    QByteArray chosenId;
    QObject::connect(setup, &AirGroupSetup::hiddenListChosen, setup,
                     [&chosen, &chosenId](const QByteArray& chatId, bool hidden) {
                         chosenId = chatId;
                         chosen.append(hidden);
                     });
    hide->click();
    QCOMPARE(chosen, QVector<bool>{true});
    QCOMPARE(chosenId, info.groupChatId);
    QVERIFY(!hide->isChecked());
    info.listHidden = true;
    setup->setInfo(info);
    QVERIFY(hide->isChecked());
    hide->click();
    QCOMPARE(chosen, (QVector<bool>{true, false}));
    QVERIFY(hide->isChecked());

    // Disconnected: it waits, and a moderator reads why under it; the founder under the settings.
    info.connected = false;
    setup->setInfo(info);
    QVERIFY(!hide->isEnabled());
    QVERIFY(offline->isVisibleTo(&host));
    QCOMPARE(offline->text(), AirStrings::text(Text::GroupSettingsOffline));
    hide->click();
    QCOMPARE(chosen.size(), 2);
    info.founder = true;
    setup->setInfo(info);
    QVERIFY(!offline->isVisibleTo(&host));
    QVERIFY(part<QWidget>(setup, "groupSetupNote")->isVisibleTo(&host));

    // Nobody else, nowhere in Khandaq Community, and not before the chat id is known.
    info.connected = true;
    info.founder = false;
    info.manager = false;
    setup->setInfo(info);
    QVERIFY(!hide->isVisibleTo(&host));
    QVERIFY(!note->isVisibleTo(&host));
    info.manager = true;
    info.community = true;
    info.groupChatId = Air::Community::chatId();
    setup->setInfo(info);
    QVERIFY(!hide->isVisibleTo(&host));
    info.community = false;
    info.groupChatId.clear();
    setup->setInfo(info);
    QVERIFY(!hide->isVisibleTo(&host));
    QCOMPARE(chosen.size(), 2);
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): the menu and the page of an ordinary
 * member of a list hidden from us offer no Add to contacts, and their key keeps the sentence without
 * "Use Add to contacts."; so does the conversation of their private messages, which offers no Add
 * either. A member who is a contact keeps Open the conversation.
 */
void TestAirGroupViews::aMemberTheListHidesHasNoAddToContactsAndAShorterKeyNote()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QStringLiteral("Study circle");
    info.groupKey = groupKey;
    info.selfRole = Air::GroupRole::Member;
    info.privacy = Air::GroupPrivacy::Open;
    const Air::GroupMember amina = member(4, QStringLiteral("Amina"), Air::GroupRole::Member, true);
    const Air::GroupMember omar = member(5, QStringLiteral("Omar"), Air::GroupRole::Moderator, true);
    info.members = Air::sortedRoster(
        {member(1, QStringLiteral("Self"), Air::GroupRole::Member, true, true), amina, omar});
    info.reach = Air::GroupReach::make(3, 3, 3, true);
    info.listHidden = true;
    dossier->setInfo(info);
    const QPoint at = host.mapToGlobal(QPoint(200, 300));
    QCOMPARE(popupTexts([&] { dossier->showMemberMenu(amina, at, info); }),
             (QStringList{AirStrings::text(Text::GroupWritePrivately),
                          AirStrings::text(Text::GroupMemberMute),
                          AirStrings::text(Text::GroupMemberHide),
                          AirStrings::text(Text::GroupMemberDetails)}));
    QVERIFY(popupTexts([&] { dossier->showMemberMenu(omar, at, info); })
                .contains(AirStrings::text(Text::GroupContactAdd)));

    // Their page: the key with the shorter sentence.
    AirMemberPage page;
    page.resize(520, 700);
    Air::MemberFacts facts = AirGroupDossier::memberFacts(amina, info, true);
    page.setMember(amina, true, false, Air::MemberLink::Direct, Air::memberItems(facts),
                   Air::memberPageShowsKey(facts), false);
    page.show();
    QVERIFY(QTest::qWaitForWindowExposed(&page));
    auto* const keyNote = part<QLabel>(&page, "groupMemberPageKeyNote");
    QVERIFY(keyNote->isVisibleTo(&page));
    QCOMPARE(keyNote->text(), AirStrings::text(Text::GroupMemberKeyNoteAlone));
    for (const AirButton* const button :
         page.findChildren<AirButton*>(QStringLiteral("groupMemberPageItem"))) {
        QVERIFY(button->text() != AirStrings::text(Text::GroupContactAdd));
    }
    // A list shown whole: the whole sentence, and Add to contacts.
    info.listHidden = false;
    facts = AirGroupDossier::memberFacts(amina, info, true);
    page.setMember(amina, true, false, Air::MemberLink::Direct, Air::memberItems(facts),
                   Air::memberPageShowsKey(facts), false);
    QCOMPARE(keyNote->text(), AirStrings::text(Text::GroupMemberKeyNote));

    // Their private messages: no Add, the shorter sentence; a contact keeps Open the conversation.
    auto* const thread = new AirPrivateThread(&host);
    thread->showMember(QStringLiteral("Amina"), amina.publicKey);
    thread->open();
    auto* const contact = part<AirButton>(thread, "groupPrivateContact");
    auto* const threadNote = part<QLabel>(thread, "groupPrivateKeyNote");
    QVERIFY(contact->isVisibleTo(thread));
    QCOMPARE(threadNote->text(), AirStrings::text(Text::GroupMemberKeyNote));
    QSignalSpy asked(thread, &AirPrivateThread::addContactRequested);
    thread->setContactOffered(false);
    QVERIFY(!contact->isVisibleTo(thread));
    QVERIFY(threadNote->isVisibleTo(thread));
    QCOMPARE(threadNote->text(), AirStrings::text(Text::GroupMemberKeyNoteAlone));
    contact->click();
    QCOMPARE(asked.count(), 0);
    thread->setContact(true);
    QVERIFY(contact->isVisibleTo(thread));
    QCOMPARE(contact->text(), AirStrings::text(Text::GroupContactOpen));
    // Another member: offered until the chat says otherwise.
    thread->showMember(QStringLiteral("Omar"), omar.publicKey);
    QVERIFY(contact->isVisibleTo(thread));
    QCOMPARE(contact->text(), AirStrings::text(Text::GroupContactAdd));
    QCOMPARE(threadNote->text(), AirStrings::text(Text::GroupMemberKeyNote));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirGroupViews test;
    return QTest::qExec(&test, argc, argv);
}

#include "airgroupviews_test.moc"
