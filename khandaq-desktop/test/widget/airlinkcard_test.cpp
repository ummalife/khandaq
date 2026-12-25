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

// KHANDAQ (links, task 11): the card a link opens (docs/LINKS.md §7): the six states of a person
// and the two of a group, a link that does not open, and the invariants every client keeps: nothing
// without a tap, one request for two taps, Unblock does not add, the card on screen is kept (§14.3).
// KHANDAQ (GRP-30): the window joins a group of a card through Join a group, read in its code.

#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/friend.h"
#include "src/model/links/linkrouter.h"
#include "src/model/links/links.h"
#include "src/model/names/namerules.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airlinkcard.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#ifndef KHANDAQ_LINK_VECTORS
#error "KHANDAQ_LINK_VECTORS names tools/links/link_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_REPOSITORY
#error "KHANDAQ_REPOSITORY names the root of the repository (cmake/Testing.cmake)"
#endif

using AirStrings::Text;
using Links::CardState;
using Links::Relation;

namespace {
const QString isaId = QStringLiteral(
    "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A");
const QString isaKey = isaId.left(64);
const QString selfId = QStringLiteral(
    "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B21A2B3C4DC9B4");
const QString groupKey =
    QStringLiteral("C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604");

Links::Link linkTo(const QString& id, const QString& name = QString())
{
    return Links::parseLink(Links::buildLink(QStringLiteral("u"), id, name));
}

Links::Link groupLinkTo(const QString& key, const QString& name = QString())
{
    return Links::parseLink(Links::buildLink(QStringLiteral("g"), key, name));
}

/** A window with a list column the card covers, and what the app knows of everyone. */
struct Window
{
    QWidget host;
    QWidget* column = nullptr;
    std::unique_ptr<AirLinkCard> card;
    QHash<QString, Relation> people;
    QHash<QString, Relation> groups;
    QHash<QString, QString> names;
    /** The name we saved. */
    QString ownName = QStringLiteral("Maryam");
    /** Everything the card asked the app to do, in order. */
    QStringList calls;

    Window()
    {
        host.resize(1000, 700);
        column = new QWidget(&host);
        column->setGeometry(0, 60, 352, 640);
        AirLinkCard::Lookup lookup;
        lookup.ownPublicKey = [] { return selfId.left(64); };
        lookup.ownName = [this] { return ownName; };
        lookup.personRelation = [this](const QString& key) {
            return people.value(key, Relation::None);
        };
        lookup.groupRelation = [this](const QString& key) {
            return groups.value(key, Relation::None);
        };
        lookup.localName = [this](const QString& key) { return names.value(key); };
        card.reset(new AirLinkCard(lookup, column, &host));
        QObject::connect(card.get(), &AirLinkCard::addRequested,
                         [this](const QString& id) { calls << QStringLiteral("add ") + id; });
        QObject::connect(card.get(), &AirLinkCard::unblockRequested, [this](const QString& key) {
            calls << QStringLiteral("unblock ") + key;
            // As Widget does: the block goes, nothing else.
            people.remove(key);
        });
        QObject::connect(card.get(), &AirLinkCard::openChatRequested,
                         [this](const QString& key) { calls << QStringLiteral("chat ") + key; });
        QObject::connect(card.get(), &AirLinkCard::acceptRequested,
                         [this](const QString& key) { calls << QStringLiteral("accept ") + key; });
        QObject::connect(card.get(), &AirLinkCard::openGroupRequested,
                         [this](const QString& key) { calls << QStringLiteral("group ") + key; });
        QObject::connect(card.get(), &AirLinkCard::joinRequested,
                         [this](const QString& key) { calls << QStringLiteral("join ") + key; });
        QObject::connect(card.get(), &AirLinkCard::enterIdRequested,
                         [this] { calls << QStringLiteral("enter id"); });
        QObject::connect(card.get(), &AirLinkCard::updateRequested,
                         [this] { calls << QStringLiteral("update"); });
        host.show();
    }

    template <typename T>
    T* part(const char* name) const
    {
        T* const found = card->findChild<T*>(QLatin1String(name));
        if (!found) {
            qWarning() << "No part called" << name;
        }
        return found;
    }

    AirButton* action() const
    {
        return part<AirButton>("linkCardAction");
    }
    QString status() const
    {
        QLabel* const label = part<QLabel>("linkCardStatus");
        return label->isVisibleTo(card.get()) ? label->text() : QString();
    }
    /** The title of the panel, its one label of its own. */
    QString title() const
    {
        const QList<QLabel*> own = card->findChildren<QLabel*>(QString(), Qt::FindDirectChildrenOnly);
        return own.isEmpty() ? QString() : own.first()->text();
    }
    QString shownName() const
    {
        return part<QLabel>("linkCardName")->text();
    }
    bool hintShown() const
    {
        return part<QLabel>("linkCardHint")->isVisibleTo(card.get());
    }
    bool actionShown() const
    {
        return action()->isVisibleTo(card.get());
    }
    void tap()
    {
        action()->click();
    }
};

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_LINK_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};
} // namespace

class TestAirLinkCard : public QObject
{
    Q_OBJECT
public:
    explicit TestAirLinkCard(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void sixStatesOfAPerson();
    void onlyTheFriendListMakesAContact();
    void contactsThatLookAlikeShowTheirKeys();
    void twoStatesOfAGroup();
    void nothingHappensWithoutATap();
    void nothingHappensWhenAPendingLinkIsDelivered();
    void twoTapsSendOneRequest();
    void aRequestThatFailedCanBeSentAgain();
    void unblockDoesNotAdd();
    void acceptAndJoinGoOncePerTap();
    void joiningFromTheCardGoesThroughJoinAGroup();
    void theCardOnScreenIsKept();
    void namesComeFromTheLinkOnlyAsAHint();
    void namesShowAsTheNameRulesCleanThem();
    void aLinkThatDoesNotOpenSaysWhy();

private:
    const QString home;
};

void TestAirLinkCard::sixStatesOfAPerson()
{
    Window w;
    const struct
    {
        // cppcheck-suppress uninitMemberVarNoCtor
        Relation relation;
        CardState state;
        bool hasStatus;
        Text status;
        bool hasAction;
        Text action;
    } rows[] = {
        {Relation::Blocked, CardState::Blocked, true, Text::LinkBlocked, true, Text::Unblock},
        // KHANDAQ (CNT-01): a contact's chat opens on Send a message (docs/LINKS.md).
        {Relation::Friend, CardState::Contact, false, Text::LinkSelf, true, Text::LinkSendMessage},
        {Relation::RequestSent, CardState::RequestSent, true, Text::LinkRequestSent, true,
         Text::NcOpenChat},
        {Relation::RequestReceived, CardState::RequestReceived, true, Text::LinkRequestReceived,
         true, Text::LinkAcceptRequest},
        {Relation::None, CardState::NotContact, false, Text::LinkSelf, true, Text::LinkAddContact},
    };
    for (const auto& row : rows) {
        w.people.insert(isaKey, row.relation);
        w.card->showLink(linkTo(isaId));
        const QString where = Links::toString(row.state);
        QVERIFY2(w.card->isOpen(), qPrintable(where));
        QVERIFY2(w.card->card().state == row.state, qPrintable(where));
        QCOMPARE(w.status(), row.hasStatus ? AirStrings::text(row.status) : QString());
        QCOMPARE(w.actionShown(), row.hasAction);
        // The card of a contact as a picture, with KHANDAQ_THEME_SHOTS naming a folder.
        const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
        if (!folder.isEmpty() && row.state == CardState::Contact) {
            QVERIFY(QTest::qWaitForWindowExposed(&w.host));
            // Once it slid in.
            QTest::qWait(600);
            const QString shot = QDir(folder).filePath(QStringLiteral("link-card-contact.png"));
            QVERIFY(w.card->grab().save(shot));
        }
        QCOMPARE(w.action()->text(), AirStrings::text(row.action));
        QVERIFY(w.action()->isEnabled());
        QCOMPARE(w.part<QLabel>("linkCardKey")->text(), QStringLiteral("#529308"));
    }
    // Your own link, with whatever antispam: no action at all.
    const QString ownOtherNospam = selfId.left(64) + QStringLiteral("0BADF00D");
    QString check;
    {
        // The checksum of the key with that nospam.
        const QByteArray bytes = QByteArray::fromHex(ownOtherNospam.toLatin1());
        quint8 even = 0;
        quint8 odd = 0;
        for (int i = 0; i < bytes.size(); ++i) {
            (i % 2 ? odd : even) ^= static_cast<quint8>(bytes.at(i));
        }
        check = QString::fromLatin1(QByteArray(1, char(even)).toHex().toUpper()
                                    + QByteArray(1, char(odd)).toHex().toUpper());
    }
    for (const QString& id : {selfId, ownOtherNospam + check}) {
        w.card->showLink(linkTo(id, QStringLiteral("Someone else")));
        QVERIFY(w.card->card().state == CardState::Self);
        QCOMPARE(w.status(), AirStrings::text(Text::LinkSelf));
        QVERIFY(!w.actionShown());
        QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Maryam")));
        QVERIFY(!w.hintShown());
    }
    QVERIFY(w.calls.isEmpty());
}

/**
 * The relation the main window gives the card, over the stores it keeps (§7): a member a removed
 * contact was met as stays in AirLocal (memberOfContact, #463), and makes no contact; only the
 * friend list does, and our request on its way is a contact the list shows as pending.
 */
void TestAirLinkCard::onlyTheFriendListMakesAContact()
{
    // AirLocal and the friend list keep their state through the settings of this computer: the
    // test runs only when they lie in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    QuietMessages messages;
    Settings settings(messages);
    AirLocal local(settings);
    FriendList friends;
    const ToxPk key(isaKey);
    bool pending = false;
    const auto relation = [&] {
        return AirLinkCard::personRelationOf(key, local, friends,
                                             [&pending](const Friend&) { return pending; });
    };
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::None));

    // Met in a group as a member and once a contact: the link stays, the contact is gone.
    Air::LocalStore::MemberContact member;
    member.groupKey = groupKey;
    member.memberKey = selfId.left(64);
    member.contactKey = isaKey;
    member.memberName = QStringLiteral("Isa");
    member.confirmed = true;
    local.keepMemberContact(member);
    QCOMPARE(local.memberOfContact(key).memberKey, member.memberKey);
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::None));
    QCOMPARE(Links::toString(Links::contactCard(relation()).state),
             Links::toString(CardState::NotContact));
    local.forget(key);
    QCOMPARE(local.memberContact(groupKey, member.memberKey), member);
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::None));

    // In the friend list: a contact, or our request on its way.
    Friend* const frnd = friends.addFriend(7, key, settings);
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::Friend));
    pending = true;
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::RequestSent));
    pending = false;
    // Removed from the list: none again, though AirLocal still knows the member.
    friends.removeFriend(key, settings, true);
    delete frnd;
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::None));

    // Their request waits; a block comes first.
    QVERIFY(local.addRequest(key, QStringLiteral("Salam")));
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::RequestReceived));
    local.block(key);
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::Blocked));
    local.unblock(isaKey);
    local.removeRequest(key);
    QCOMPARE(Links::toString(relation()), Links::toString(Relation::None));
}

/** NAMES.md §5.5 in the list of contacts: a name that looks like another's shows its key too. */
void TestAirLinkCard::contactsThatLookAlikeShowTheirKeys()
{
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    QuietMessages messages;
    Settings settings(messages);
    FriendList friends;
    const ToxPk isa(isaKey);
    const ToxPk other(selfId.left(64));
    Friend* const first = friends.addFriend(1, isa, settings);
    Friend* const second = friends.addFriend(2, other, settings);
    first->setName(QStringLiteral("Захра"));
    second->setName(QStringLiteral("3ахра"));
    friends.markSharedNames();
    QCOMPARE(first->getDisplayedName(), QStringLiteral("Захра") + Names::keySuffix(isaKey));
    QCOMPARE(second->getDisplayedName(),
             QStringLiteral("3ахра") + Names::keySuffix(selfId.left(64)));
    // Only the comparison folds: the name itself is as it was.
    QCOMPARE(second->getNameWithoutSuffix(), QStringLiteral("3ахра"));
    second->setName(QStringLiteral("2ахра"));
    friends.markSharedNames();
    QCOMPARE(first->getDisplayedName(), QStringLiteral("Захра"));
    QCOMPARE(second->getDisplayedName(), QStringLiteral("2ахра"));
    for (Friend* const contact : {first, second}) {
        friends.removeFriend(contact->getPublicKey(), settings, true);
        delete contact;
    }
}

void TestAirLinkCard::twoStatesOfAGroup()
{
    Window w;
    w.card->showLink(groupLinkTo(groupKey, QStringLiteral("Tafsir circle")));
    QVERIFY(w.card->card().state == CardState::NotMember);
    QCOMPARE(w.action()->text(), AirStrings::text(Text::LinkJoinGroup));
    QCOMPARE(w.title(), AirStrings::text(Text::LinkGroupCardTitle));
    w.groups.insert(groupKey, Relation::Member);
    w.names.insert(groupKey, QStringLiteral("Tafsir"));
    w.card->refresh();
    QVERIFY(w.card->card().state == CardState::Member);
    QCOMPARE(w.action()->text(), AirStrings::text(Text::JoinOpen));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Tafsir")));
    QVERIFY(!w.hintShown());
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("group ") + groupKey});
    QVERIFY(!w.card->isOpen());
}

void TestAirLinkCard::nothingHappensWithoutATap()
{
    // Every route vector, as the app is ready to show it: the card shows, says and offers, and
    // nothing is sent, joined, accepted, unblocked or opened.
    const QJsonObject doc = vectors();
    QVERIFY(!doc.isEmpty());
    Window w;
    int cards = 0;
    for (const QJsonValue& value : doc.value(QStringLiteral("route_cases")).toArray()) {
        const QJsonObject c = value.toObject();
        const QJsonObject state = c.value(QStringLiteral("state")).toObject();
        const Links::Decision decision =
            Links::decide(c.value(QStringLiteral("link")).toString(), Links::AppState::Ready);
        const Relation relation = Links::relationFromString(
            state.value(QStringLiteral("relation")).toString(QStringLiteral("none")));
        if (decision.what == Links::Decision::Do::ShowCard) {
            if (decision.link.isPerson()) {
                w.people.insert(decision.link.publicKey, relation);
            } else {
                w.groups.insert(decision.link.groupKey, relation);
            }
            w.card->showLink(decision.link);
            w.card->refresh();
            ++cards;
        } else if (decision.what == Links::Decision::Do::ShowError) {
            w.card->showError(decision.message);
        }
        QVERIFY2(w.calls.isEmpty(), qPrintable(c.value(QStringLiteral("id")).toString()));
    }
    QVERIFY(cards >= 10);
}

void TestAirLinkCard::nothingHappensWhenAPendingLinkIsDelivered()
{
    // A link that came at the start window opens its card after sign-in, once, and that is all.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Window w;
    Links::PendingLinkStore store(dir.filePath(QStringLiteral("pending-link.json")));
    bool ready = false;
    Links::Router router(store, [&ready] { return ready; }, [] { return qint64(1764547200); });
    int shown = 0;
    router.setHandler(QStringLiteral("u"), [&](const Links::Link& link) {
        ++shown;
        w.card->showLink(link);
    });
    router.open(Links::buildLink(QStringLiteral("u"), isaId, QStringLiteral("Isa")));
    QVERIFY(!w.card->isOpen());
    ready = true;
    QVERIFY(router.deliverPending());
    QVERIFY(!router.deliverPending());
    QCOMPARE(shown, 1);
    QVERIFY(w.card->isOpen());
    QVERIFY(w.card->card().state == CardState::NotContact);
    QVERIFY(w.calls.isEmpty());
}

void TestAirLinkCard::twoTapsSendOneRequest()
{
    Window w;
    w.card->showLink(linkTo(isaId));
    w.tap();
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("add ") + isaId});
    QVERIFY(!w.action()->isEnabled());
    QCOMPARE(w.card->awaitedKey(), isaKey);
    // The app knows nothing new yet (the list has not caught up): still no second request.
    w.card->refresh();
    w.tap();
    QCOMPARE(w.calls.size(), 1);

    // Core said it went: the card turns to Request sent, whose one action opens the chat.
    w.card->requestSent(isaKey);
    QVERIFY(w.card->card().state == CardState::RequestSent);
    QCOMPARE(w.status(), AirStrings::text(Text::LinkRequestSent));
    QCOMPARE(w.action()->text(), AirStrings::text(Text::NcOpenChat));
    QVERIFY(w.action()->isEnabled());
    QVERIFY(w.card->awaitedKey().isEmpty());
    w.tap();
    QCOMPARE(w.calls, (QStringList{QStringLiteral("add ") + isaId, QStringLiteral("chat ") + isaKey}));
    QVERIFY(!w.card->isOpen());
}

void TestAirLinkCard::aRequestThatFailedCanBeSentAgain()
{
    Window w;
    w.card->showLink(linkTo(isaId));
    w.tap();
    // Not ours: nothing changes.
    w.card->requestFailed(selfId.left(64));
    QVERIFY(!w.action()->isEnabled());
    w.card->requestFailed(isaKey);
    QVERIFY(w.action()->isEnabled());
    QLabel* const failure = w.part<QLabel>("linkCardFailure");
    QVERIFY(failure->isVisibleTo(w.card.get()));
    QCOMPARE(failure->text(), AirStrings::text(Text::NcSendFailed));
    w.tap();
    QCOMPARE(w.calls, (QStringList{QStringLiteral("add ") + isaId, QStringLiteral("add ") + isaId}));
    QVERIFY(!failure->isVisibleTo(w.card.get()));
}

void TestAirLinkCard::unblockDoesNotAdd()
{
    Window w;
    w.people.insert(isaKey, Relation::Blocked);
    w.card->showLink(linkTo(isaId));
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("unblock ") + isaKey});
    QVERIFY(w.card->card().state == CardState::NotContact);
    QCOMPARE(w.action()->text(), AirStrings::text(Text::LinkAddContact));
    QVERIFY(w.card->isOpen());
}

void TestAirLinkCard::acceptAndJoinGoOncePerTap()
{
    Window w;
    w.people.insert(isaKey, Relation::RequestReceived);
    w.card->showLink(linkTo(isaId));
    w.tap();
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("accept ") + isaKey});
    QCOMPARE(w.card->awaitedKey(), isaKey);
    // Accepted: a contact now, and the button is free for its own action.
    w.people.insert(isaKey, Relation::Friend);
    w.card->refresh();
    QVERIFY(w.card->card().state == CardState::Contact);
    QVERIFY(w.action()->isEnabled());

    w.calls.clear();
    w.card->showLink(groupLinkTo(groupKey));
    w.tap();
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("join ") + groupKey});
    w.card->joinFailed();
    QVERIFY(w.action()->isEnabled());
    QCOMPARE(w.part<QLabel>("linkCardFailure")->text(), AirStrings::text(Text::InviteJoinFailed));
    w.tap();
    QCOMPARE(w.calls.size(), 2);
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7, docs/GROUP-SETTINGS.md section 4): Join the group on
 * the card of a group's link opens Join a group with its key, which asks for a password the founder
 * set before anything is sent, as both phones do (Android GroupLinkReadTest); it joins nothing
 * itself. The card goes first: the focus it gives back to the command line then goes on to that
 * form.
 */
void TestAirLinkCard::joiningFromTheCardGoesThroughJoinAGroup()
{
    QFile file(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QString source = QString::fromUtf8(file.readAll()).simplified();
    const int start =
        source.indexOf(QStringLiteral("connect(linkCard, &AirLinkCard::joinRequested, this,"));
    QVERIFY(start >= 0);
    const int end =
        source.indexOf(QStringLiteral("connect(linkCard, &AirLinkCard::enterIdRequested"), start);
    QVERIFY(end > start);
    const QString join = source.mid(start, end - start);
    QVERIFY2(!join.contains(QStringLiteral("joinGroupByChatIdHex")), qPrintable(join));
    const int close = join.indexOf(QStringLiteral("linkCard->close();"));
    const int open = join.indexOf(QStringLiteral("openJoinGroup(groupKey);"));
    QVERIFY2(close >= 0 && open > close, qPrintable(join));
}

void TestAirLinkCard::theCardOnScreenIsKept()
{
    Window w;
    w.card->showLink(linkTo(isaId));
    w.tap();
    // The same person again, from another link to them: the same card, its tap still on its way.
    w.card->showLink(linkTo(isaId, QStringLiteral("Isa")));
    QVERIFY(!w.action()->isEnabled());
    w.tap();
    QCOMPARE(w.calls.size(), 1);
    QCOMPARE(w.card->parentWidget()->findChildren<AirLinkCard*>().size(), 1);
    // Someone else: a card for them, ready for its own tap.
    w.card->showLink(groupLinkTo(groupKey));
    QVERIFY(w.action()->isEnabled());
}

void TestAirLinkCard::namesComeFromTheLinkOnlyAsAHint()
{
    Window w;
    w.card->showLink(linkTo(isaId, QStringLiteral("Isa Dagestani")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Isa Dagestani")));
    QVERIFY(w.hintShown());
    QCOMPARE(w.part<QLabel>("linkCardHint")->text(), AirStrings::text(Text::LinkNameFromLink));
    // No name in the link: the end of the key, never a name made up.
    w.card->showLink(linkTo(isaId));
    QCOMPARE(w.shownName(), AirStrings::text(Text::LinkContactFallback).arg(QStringLiteral("#529308")));
    QVERIFY(!w.hintShown());
    // A contact: the name the list shows, not the one the link says.
    w.people.insert(isaKey, Relation::Friend);
    w.names.insert(isaKey, QStringLiteral("Isa from work"));
    w.card->showLink(linkTo(isaId, QStringLiteral("Bank support")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Isa from work")));
    QVERIFY(!w.hintShown());
    // A group without a name: its key's end.
    w.card->showLink(groupLinkTo(groupKey));
    QCOMPARE(w.shownName(), AirStrings::text(Text::LinkGroupFallback).arg(QStringLiteral("#FE6604")));
    // The whole ID, on a tap.
    w.card->showLink(linkTo(isaId));
    QLabel* const whole = w.part<QLabel>("linkCardWholeId");
    QVERIFY(!whole->isVisibleTo(w.card.get()));
    w.part<AirButton>("linkCardShowId")->click();
    QVERIFY(whole->isVisibleTo(w.card.get()));
    QCOMPARE(whole->text().remove(QLatin1Char(' ')).remove(QLatin1Char('\n')), isaId);
    QVERIFY(w.calls.isEmpty());
}

/**
 * KHANDAQ (names, 01.12.2026): a name on the card is cleaned by the name rules and isolated
 * (docs/NAMES.md §5.1, §6.2, LINKS.md §8): a person's from the link or ours by
 * sanitize_incoming_name, a group's by sanitize_display_text; a name of nothing is the label of the
 * key, and so is the label the list calls a contact with no name by.
 */
void TestAirLinkCard::namesShowAsTheNameRulesCleanThem()
{
    Window w;
    // The links of tools/links/link_vectors.json: web-u-name-html, web-u-name-rlo and
    // web-u-name-invisible-only.
    const QString web = QStringLiteral("https://khandaq.org/u#1.") + isaId;
    w.card->showLink(Links::parseLink(web + QStringLiteral(".PGI-SXNhPC9iPg.55C6AC")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("b Isa b")));
    QVERIFY(w.hintShown());
    w.card->showLink(Links::parseLink(web + QStringLiteral(".SXNh4oCuZ3BqLmV4ZQ.1554D1")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Isagpj exe")));
    w.card->showLink(Links::parseLink(web + QStringLiteral(".4oCL4oCL.9362F3")));
    QVERIFY(w.card->link().ok);
    QCOMPARE(w.shownName(), AirStrings::text(Text::LinkContactFallback).arg(QStringLiteral("#529308")));
    QVERIFY(!w.hintShown());

    // A contact the list calls by the label of their key has no name: the link's shows, as a hint.
    w.people.insert(isaKey, Relation::Friend);
    for (const QString& label : {QStringLiteral("Contact #529308"), isaKey.right(6)}) {
        w.names.insert(isaKey, label);
        w.card->showLink(linkTo(isaId, QStringLiteral("Isa")));
        QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Isa")));
        QVERIFY(w.hintShown());
    }
    // A name the list gives beside another of the same name keeps the end of the key.
    w.names.insert(isaKey, QStringLiteral("Isa #529308"));
    w.card->showLink(linkTo(isaId, QStringLiteral("Bank support")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Isa #529308")));
    QVERIFY(!w.hintShown());

    // Our own link: our saved name as the others see it.
    w.ownName = QStringLiteral("<b>Maryam</b>") + QChar(0x202E);
    w.card->showLink(linkTo(selfId));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("b Maryam b")));

    // A group: display-safe, from the link or from the list.
    const QString rlo = QString(QChar(0x202E));
    w.card->showLink(groupLinkTo(groupKey, QStringLiteral("Tafsir") + rlo + QStringLiteral(" circle")));
    QCOMPARE(w.shownName(), Names::isolate(QStringLiteral("Tafsir circle")));
    QVERIFY(w.hintShown());
    w.groups.insert(groupKey, Relation::Member);
    w.names.insert(groupKey, QStringLiteral("Reading") + rlo + QStringLiteral("\ncircle"));
    w.card->refresh();
    QCOMPARE(w.shownName(), Names::isolate(Names::sanitizeDisplayText(w.names.value(groupKey))));
    QVERIFY(!w.shownName().contains(rlo));
    QVERIFY(!w.hintShown());
    QVERIFY(w.calls.isEmpty());
}

void TestAirLinkCard::aLinkThatDoesNotOpenSaysWhy()
{
    Window w;
    w.card->showError(QStringLiteral("damaged"));
    QCOMPARE(w.status(), AirStrings::text(Text::LinkDamaged));
    QCOMPARE(w.title(), AirStrings::text(Text::LinkErrorTitle));
    QCOMPARE(w.action()->text(), AirStrings::text(Text::LinkEnterId));
    QVERIFY(w.calls.isEmpty());
    w.tap();
    QCOMPARE(w.calls, QStringList{QStringLiteral("enter id")});
    QVERIFY(!w.card->isOpen());

    w.card->showError(QStringLiteral("update"));
    QCOMPARE(w.status(), AirStrings::text(Text::LinkUpdate));
    w.tap();
    QCOMPARE(w.calls.last(), QStringLiteral("update"));

    w.card->showError(QStringLiteral("not_khandaq"));
    QCOMPARE(w.status(), AirStrings::text(Text::LinkNotKhandaq));
    QVERIFY(!w.actionShown());
    QCOMPARE(w.calls.size(), 2);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // AirLocal keeps its store through the settings of the home folder: the test gets a home of
    // its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestAirLinkCard test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airlinkcard_test.moc"
