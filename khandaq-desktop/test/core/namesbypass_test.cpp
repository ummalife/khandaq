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

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/groupinvite.h"
#include "src/model/names/namerules.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <cstdint>
#include <limits>
#include <memory>
#include <tuple>

namespace {
struct RawName
{
    QString id;
    QByteArray bytes;
    /** sanitize_incoming_name of the bytes, as the vectors give it; "" for the fallback label. */
    QString clean;
};

const QString contactKey =
    QStringLiteral("ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789");
} // namespace

/**
 * KHANDAQ (names, 30.11.2026): NAMES.md §12.2. The raw bytes of every name of
 * tools/names/name_vectors.json go into the callbacks toxcore calls (Core::onFriendNameChange,
 * Core::onGroupPeerNameChange, Core::onGroupInvite), on a core that is never started, and on into
 * the models the views read (Friend, Group): what they show is checked, not what a helper returns.
 */
class TestNamesBypass : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void aContactShowsTheNameCleaned();
    void aMemberShowsTheNameCleaned();
    void aZeroByteEndsNoName();
    void anInvitationKeepsTheWholeGroupName();
    void twoMembersOfOneNameAreBothListed();
    void aGroupNameShowsDisplaySafe();

private:
    ToxCorePtr makeCore();

    MockSettings settings;
    MockBootstrapListGenerator nodes;
    QVector<RawName> names;
};

ToxCorePtr TestNamesBypass::makeCore()
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(QByteArray(), settings, nodes, &error);
}

void TestNamesBypass::initTestCase()
{
    Q_INIT_RESOURCE(namevectors);
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);

    QFile file(QStringLiteral(":/names-test/name_vectors.json"));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    for (const QJsonValue& value : vectors.value(QStringLiteral("cases")).toArray()) {
        const QJsonObject vector = value.toObject();
        RawName name;
        name.id = vector.value(QStringLiteral("id")).toString();
        if (vector.contains(QStringLiteral("input_hex"))) {
            name.bytes = QByteArray::fromHex(vector.value(QStringLiteral("input_hex")).toString().toLatin1());
        } else if (vector.contains(QStringLiteral("input"))) {
            name.bytes = vector.value(QStringLiteral("input")).toString().toUtf8();
        } else {
            // A lone surrogate (input_utf16) has no UTF-8 bytes: no peer can send it.
            continue;
        }
        name.clean = vector.value(QStringLiteral("incoming")).toObject().value(QStringLiteral("name")).toString();
        names.append(name);
    }
    // Every bytes case, the markup ones among them, and every other case as its UTF-8.
    QVERIFY(names.size() >= 130);
}

void TestNamesBypass::aContactShowsTheNameCleaned()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    // Static: the lambda below reads it without a capture, as every compiler takes it.
    static constexpr uint32_t friendNumber = 7;
    Friend contact(friendNumber, ToxPk(QByteArray::fromHex(contactKey.toLatin1())));
    int told = 0;
    // As Widget::onFriendUsernameChanged hands it on: as it came.
    QObject::connect(core.get(), &Core::friendUsernameChanged, &contact,
                     [&told, &contact](uint32_t number, const QString& name) {
                         QCOMPARE(number, friendNumber);
                         ++told;
                         contact.setName(name);
                     });
    for (const RawName& name : names) {
        told = 0;
        Core::onFriendNameChange(core->getTox(), friendNumber,
                                 reinterpret_cast<const uint8_t*>(name.bytes.constData()),
                                 static_cast<size_t>(name.bytes.size()), core.get());
        QCOMPARE(told, 1);
        const QString expected = name.clean.isEmpty() || Names::isPlaceholderName(name.clean)
                                     ? QStringLiteral("Contact #456789")
                                     : name.clean;
        QVERIFY2(contact.getDisplayedName() == expected, qPrintable(name.id));
        QVERIFY2(contact.getUserName() == expected, qPrintable(name.id));
        // Kept as it came (NAMES.md §5.4).
        QVERIFY2(contact.rawNameForStorage() == Names::decodeWire(name.bytes), qPrintable(name.id));
    }
}

void TestNamesBypass::aMemberShowsTheNameCleaned()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int groupNumber = core->createGroup(QStringLiteral("Names"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(groupNumber >= 0);
    const uint32_t peer = core->getGroupSelfPeerId(groupNumber);
    QVERIFY(peer != std::numeric_limits<uint32_t>::max());
    const ToxPk peerKey = core->getGroupPeerPk(groupNumber, static_cast<int>(peer));
    QVERIFY(!peerKey.isEmpty());
    // The key the group knows us by is not the one of the profile: the group shows the name it
    // gets like any member's.
    QVERIFY(peerKey != core->getSelfPublicKey());

    FriendList friends;
    Group group(groupNumber, core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                QStringLiteral("Names"), false, QString(), *core, *core, friends);
    const QString fallback = QStringLiteral("Member #") + peerKey.toString().right(6).toUpper();
    int told = 0;
    // As Widget::onGroupPeerNameChanged hands it on: as it came.
    QObject::connect(core.get(), &Core::groupPeerNameChanged, &group,
                     [&told, &group, &peerKey](int number, const ToxPk& key, const QString& name) {
                         std::ignore = number;
                         QCOMPARE(key, peerKey);
                         ++told;
                         group.updateUsername(key, name);
                     });
    for (const RawName& name : names) {
        told = 0;
        Core::onGroupPeerNameChange(core->getTox(), static_cast<uint32_t>(groupNumber), peer,
                                    reinterpret_cast<const uint8_t*>(name.bytes.constData()),
                                    static_cast<size_t>(name.bytes.size()), core.get());
        QCOMPARE(told, 1);
        const QString expected = name.clean.isEmpty() || Names::isPlaceholderName(name.clean)
                                     ? fallback
                                     : name.clean;
        QVERIFY2(group.resolveToxPk(peerKey) == expected, qPrintable(name.id));
        QVERIFY2(group.getPeerList().value(peerKey) == expected, qPrintable(name.id));
    }
}

void TestNamesBypass::aZeroByteEndsNoName()
{
    // Before: "Alice\0<b>Admin</b>" was "Alice" here, the whole string on the phones.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QString raw;
    // The test is the context: the core lives in a thread of its own, which never runs here.
    QObject::connect(core.get(), &Core::friendUsernameChanged, this,
                     [&raw](uint32_t number, const QString& name) {
                         std::ignore = number;
                         raw = name;
                     });
    const QByteArray bytes("Alice\0<b>Admin</b>", 18);
    Core::onFriendNameChange(core->getTox(), 1, reinterpret_cast<const uint8_t*>(bytes.constData()),
                             static_cast<size_t>(bytes.size()), core.get());
    QCOMPARE(raw.size(), 18);
    QCOMPARE(raw.at(5), QChar(0));
    Friend contact(1, ToxPk(QByteArray::fromHex(contactKey.toLatin1())));
    contact.setName(raw);
    QCOMPARE(contact.getDisplayedName(), QStringLiteral("Alice b Admin b"));
}

void TestNamesBypass::anInvitationKeepsTheWholeGroupName()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QList<GroupInvite> invites;
    QObject::connect(core.get(), &Core::groupInviteReceived, this,
                     [&invites](const GroupInvite& invite) { invites.append(invite); });
    // An invitation into a group we are not in: its data starts with the chat ID.
    const QByteArray data(TOX_GROUP_CHAT_ID_SIZE + 64, '\x5A');
    const QByteArray name("Family\0\xE2\x80\xAE" "fdp.exe", 16);
    Core::onGroupInvite(core->getTox(), 3, reinterpret_cast<const uint8_t*>(data.constData()),
                        static_cast<size_t>(data.size()),
                        reinterpret_cast<const uint8_t*>(name.constData()),
                        static_cast<size_t>(name.size()), core.get());
    QCOMPARE(invites.size(), 1);
    QCOMPARE(invites.first().getGroupName(), Names::decodeWire(name));
    QCOMPARE(invites.first().getGroupName().size(), 14);
}

void TestNamesBypass::twoMembersOfOneNameAreBothListed()
{
    // Audit D-3: a second member who takes the name of the first is listed beside them, each
    // with the end of their key; before, the one listed last hid the other.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int groupNumber = core->createGroup(QStringLiteral("Twins"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(groupNumber >= 0);
    FriendList friends;
    Group group(groupNumber, core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                QStringLiteral("Twins"), false, QString(), *core, *core, friends);
    const ToxPk first(QByteArray(ToxPk::size, '\x11'));
    const ToxPk second(QByteArray(ToxPk::size, '\x22'));
    QList<ToxPk> renamed;
    QObject::connect(&group, &Group::peerNameChanged, &group,
                     [&renamed](const ToxPk& key, const QString& oldName, const QString& newName) {
                         std::ignore = oldName;
                         std::ignore = newName;
                         renamed.append(key);
                     });
    group.updateUsername(first, QStringLiteral("Isa"));
    QCOMPARE(group.resolveToxPk(first), QStringLiteral("Isa"));
    // Look-alike bytes clean to the same name: a zero-width space inside it.
    group.updateUsername(second, QStringLiteral("I") + QChar(0x200B) + QStringLiteral("sa"));
    QCOMPARE(group.resolveToxPk(first), QStringLiteral("Isa #111111"));
    QCOMPARE(group.resolveToxPk(second), QStringLiteral("Isa #222222"));
    // KHANDAQ (inbox #138): the end of the key is no rename of the first Isa, nor its going.
    QCOMPARE(renamed, QList<ToxPk>{});
    group.updateUsername(second, QStringLiteral("Yusuf"));
    QCOMPARE(group.resolveToxPk(first), QStringLiteral("Isa"));
    QCOMPARE(group.resolveToxPk(second), QStringLiteral("Yusuf"));
    QCOMPARE(renamed, QList<ToxPk>{second});
    // A name that only looks like the other is marked too; its letters stay what they are.
    group.updateUsername(first, QStringLiteral("Oleg"));
    group.updateUsername(second, QStringLiteral("0leg"));
    QCOMPARE(group.resolveToxPk(first), QStringLiteral("Oleg #111111"));
    QCOMPARE(group.resolveToxPk(second), QStringLiteral("0leg #222222"));
    group.updateUsername(second, QStringLiteral("2leg"));
    QCOMPARE(group.resolveToxPk(first), QStringLiteral("Oleg"));
    QCOMPARE(group.resolveToxPk(second), QStringLiteral("2leg"));

    // As toxcore lists the members (Group::regeneratePeerList): two of the very same name are two.
    MockGroupQuery listing;
    listing.setOthers(2);
    listing.setOthersName(QStringLiteral("Isa"));
    Group listed(0, GroupId(0), QStringLiteral("Twins"), false, QString(), listing, *core, friends);
    listed.regeneratePeerList();
    const ToxPk one = listing.getGroupPeerPk(0, 1);
    const ToxPk two = listing.getGroupPeerPk(0, 2);
    QVERIFY(one != two);
    QVERIFY(listed.getPeerList().contains(one));
    QVERIFY(listed.getPeerList().contains(two));
    QCOMPARE(listed.getPeerList().size(), 3);
    QVERIFY(listed.resolveToxPk(one).startsWith(QStringLiteral("Isa #")));
    QVERIFY(listed.resolveToxPk(two).startsWith(QStringLiteral("Isa #")));
}

/**
 * NAMES.md §8: the name of a group is kept as it came and shown display-safe; audit (Low): the
 * title was cut at 128 UTF-16 units, between the two halves of an emoji.
 */
void TestNamesBypass::aGroupNameShowsDisplaySafe()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int groupNumber = core->createGroup(QStringLiteral("Names"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(groupNumber >= 0);
    FriendList friends;
    Group group(groupNumber, core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                QStringLiteral("Names"), false, QString(), *core, *core, friends);
    const QString raw = QStringLiteral("Family") + QChar(0x202E) + QStringLiteral("\n friends");
    group.setTitle(QString(), raw);
    QCOMPARE(group.getName(), raw);
    QCOMPARE(group.getDisplayedName(), QStringLiteral("Family friends"));
    // 127 letters and an emoji: the emoji goes whole.
    const QString emoji = QString::fromUtf8("\xF0\x9F\x98\x80");
    group.setTitle(QString(), QString(127, QLatin1Char('a')) + emoji);
    QCOMPARE(group.getName(), QString(127, QLatin1Char('a')));
    QVERIFY(!group.getDisplayedName().endsWith(QChar(0xD83D)));
}

QTEST_GUILESS_MAIN(TestNamesBypass)
#include "namesbypass_test.moc"
