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

// KHANDAQ (parity GRP-05): docs/GROUP-SETTINGS.md on the desktop: the rules of a group's settings
// and of its refusals against every vector of tools/groups/group_settings_vectors.json, read where
// the repository keeps it; then what the profile keeps of the passwords of joins.

#include "src/model/air/airgroupsettings.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airnewmemberhistory.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <limits>

#ifndef KHANDAQ_GROUP_SETTINGS_VECTORS
#error "KHANDAQ_GROUP_SETTINGS_VECTORS names tools/groups/group_settings_vectors.json"
#endif

using Air::GroupJoinRefusals;
using Air::GroupRefusal;

namespace {

QByteArray chatId(char with)
{
    return QByteArray(32, with);
}

QString field(const QJsonObject& object, const char* name)
{
    return object.value(QLatin1String(name)).toString();
}

bool reasonOf(const QString& name, GroupRefusal* reason)
{
    if (name == QLatin1String("unknown")) {
        *reason = GroupRefusal::Unknown;
    } else if (name == QLatin1String("peer_limit")) {
        *reason = GroupRefusal::PeerLimit;
    } else if (name == QLatin1String("invalid_password")) {
        *reason = GroupRefusal::InvalidPassword;
    } else {
        return false;
    }
    return true;
}

} // namespace

class TestAirGroupSettings : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void constantsAreTheContracts();
    void peerLimitVectors();
    void fullVectors();
    void passwordVectors();
    void refusalVectors();
    void aRefusedGroupIsTriedAgainOnlyInItsTime();
    void aWrongPasswordOfAGroupWeWereNeverInWaitsForThePerson();
    void refusalsOfOneGroupAreNotAnothers();
    void passwordsAreStoredAndReadBack();
    void aBadLineOfStoredPasswordsIsSkipped();
    void historyForNewMembersIsOfferedToTheFounderAlone();
    void historyForNewMembersSaysTheNoteOfTheValueShown();

private:
    QJsonArray cases(const char* name) const;

    QJsonObject doc;
};

void TestAirGroupSettings::initTestCase()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_SETTINGS_VECTORS));
    QVERIFY2(file.open(QIODevice::ReadOnly), "not read: " KHANDAQ_GROUP_SETTINGS_VECTORS);
    doc = QJsonDocument::fromJson(file.readAll()).object();
    QCOMPARE(doc.value(QStringLiteral("contract_version")).toInt(), 1);
}

QJsonArray TestAirGroupSettings::cases(const char* name) const
{
    return doc.value(QLatin1String(name)).toArray();
}

void TestAirGroupSettings::constantsAreTheContracts()
{
    const QJsonObject constants = doc.value(QStringLiteral("constants")).toObject();
    QCOMPARE(constants.value(QStringLiteral("password_limit_bytes")).toInt(),
             Air::groupPasswordLimitBytes);
    QCOMPARE(constants.value(QStringLiteral("peer_limit_max")).toInt(), Air::groupPeerLimitMax);
    QCOMPARE(constants.value(QStringLiteral("peer_limit_max_chars")).toInt(),
             Air::groupPeerLimitMaxChars);
    const QJsonArray retries = constants.value(QStringLiteral("retry_seconds")).toArray();
    QCOMPARE(retries.size(), static_cast<int>(GroupJoinRefusals::retryDelays));
    for (int i = 0; i < retries.size(); ++i) {
        QCOMPARE(static_cast<qint64>(retries.at(i).toInt()) * 1000,
                 GroupJoinRefusals::retryDelaysMs[i]);
    }
}

void TestAirGroupSettings::peerLimitVectors()
{
    QVERIFY(cases("peer_limit_cases").size() >= 40);
    for (const QJsonValue& value : cases("peer_limit_cases")) {
        const QJsonObject c = value.toObject();
        const int limit = Air::groupPeerLimit(field(c, "text"));
        const int expected = c.value(QStringLiteral("expect")).toInt();
        QVERIFY2(limit == expected,
                 qPrintable(QStringLiteral("%1: %2").arg(field(c, "id")).arg(limit)));
    }
}

void TestAirGroupSettings::fullVectors()
{
    QVERIFY(!cases("full_cases").isEmpty());
    for (const QJsonValue& value : cases("full_cases")) {
        const QJsonObject c = value.toObject();
        const bool full = Air::isGroupFull(c.value(QStringLiteral("peers")).toInt(),
                                           c.value(QStringLiteral("limit")).toInt());
        QVERIFY2(full == c.value(QStringLiteral("expect")).toBool(), qPrintable(field(c, "id")));
    }
}

void TestAirGroupSettings::passwordVectors()
{
    QVERIFY(!cases("password_cases").isEmpty());
    for (const QJsonValue& value : cases("password_cases")) {
        const QJsonObject c = value.toObject();
        const QString typed = field(c, "typed");
        const QJsonObject expected = c.value(QStringLiteral("expect")).toObject();
        const QByteArray id = field(c, "id").toUtf8();
        QVERIFY2(Air::cleanGroupPassword(typed) == field(expected, "clean"), id.constData());
        QVERIFY2(Air::groupPasswordBytes(typed).size()
                     == expected.value(QStringLiteral("bytes")).toInt(),
                 id.constData());
        QVERIFY2(Air::groupPasswordFits(typed) == expected.value(QStringLiteral("fits")).toBool(),
                 id.constData());
        // KHANDAQ (batch 0.2.111): the bytes toxcore gets, the same on every client (Android read them with GetStringUTFChars before).
        QVERIFY2(Air::groupPasswordBytes(typed).toHex() == field(expected, "utf8").toLatin1(), id.constData());
    }
}

void TestAirGroupSettings::refusalVectors()
{
    QVERIFY(!cases("refusal_cases").isEmpty());
    for (const QJsonValue& value : cases("refusal_cases")) {
        const QJsonObject c = value.toObject();
        const QByteArray id = field(c, "id").toUtf8();
        const QJsonArray reasons = c.value(QStringLiteral("reasons")).toArray();
        const QJsonObject expected = c.value(QStringLiteral("expect")).toObject();
        const QJsonArray told = expected.value(QStringLiteral("told")).toArray();
        const QJsonArray waits = expected.value(QStringLiteral("wait_seconds")).toArray();
        QVERIFY2(!reasons.isEmpty() && told.size() == reasons.size()
                     && waits.size() == reasons.size(),
                 id.constData());
        const bool member = c.value(QStringLiteral("member")).toBool();
        GroupJoinRefusals refusals;
        qint64 nowMs = 1000;
        for (int i = 0; i < reasons.size(); ++i) {
            GroupRefusal reason = GroupRefusal::Unknown;
            QVERIFY2(reasonOf(reasons.at(i).toString(), &reason), id.constData());
            QVERIFY2(refusals.note(chatId('a'), reason, member, nowMs) == told.at(i).toBool(),
                     id.constData());
            QVERIFY2(refusals.holds(chatId('a')), id.constData());
            if (waits.at(i).isNull()) {
                // A week on, it still waits for the person.
                QVERIFY2(refusals.takeDue(nowMs + 7LL * 24 * 3600 * 1000).isEmpty(),
                         id.constData());
                continue;
            }
            const qint64 waitMs = static_cast<qint64>(waits.at(i).toInt()) * 1000;
            QVERIFY2(refusals.takeDue(nowMs + waitMs - 1).isEmpty(), id.constData());
            QVERIFY2(refusals.takeDue(nowMs + waitMs) == QList<QByteArray>{chatId('a')},
                     id.constData());
            nowMs += waitMs;
        }
    }
}

void TestAirGroupSettings::aRefusedGroupIsTriedAgainOnlyInItsTime()
{
    GroupJoinRefusals refusals;
    QVERIFY(!refusals.holds(chatId('a')));
    QVERIFY(refusals.takeDue(0).isEmpty());

    QVERIFY(refusals.note(chatId('a'), GroupRefusal::PeerLimit, true, 0));
    QCOMPARE(refusals.takeDue(20000), QList<QByteArray>{chatId('a')});
    // Nobody answered that try: the next one is not a turn of the loop later.
    QVERIFY(refusals.holds(chatId('a')));
    QVERIFY(refusals.takeDue(20001).isEmpty());
    QVERIFY(refusals.takeDue(20000 + 599999).isEmpty());
    QCOMPARE(refusals.takeDue(20000 + 600000), QList<QByteArray>{chatId('a')});

    refusals.forget(chatId('a'));
    QVERIFY(!refusals.holds(chatId('a')));
    QVERIFY(refusals.takeDue(100000000).isEmpty());
    // After that it is a first refusal again.
    QVERIFY(refusals.note(chatId('a'), GroupRefusal::PeerLimit, true, 100000000));
    QCOMPARE(refusals.takeDue(100020000), QList<QByteArray>{chatId('a')});
}

void TestAirGroupSettings::aWrongPasswordOfAGroupWeWereNeverInWaitsForThePerson()
{
    GroupJoinRefusals refusals;
    QVERIFY(refusals.note(chatId('a'), GroupRefusal::InvalidPassword, false, 0));
    QVERIFY(refusals.asksPassword(chatId('a')));
    QVERIFY(refusals.holds(chatId('a')));
    QVERIFY(refusals.takeDue(std::numeric_limits<qint64>::max()).isEmpty());

    // A full group asks no password.
    QVERIFY(refusals.note(chatId('a'), GroupRefusal::PeerLimit, false, 0));
    QVERIFY(!refusals.asksPassword(chatId('a')));
    refusals.forget(chatId('a'));
    QVERIFY(!refusals.asksPassword(chatId('a')));
}

void TestAirGroupSettings::refusalsOfOneGroupAreNotAnothers()
{
    GroupJoinRefusals refusals;
    QVERIFY(refusals.note(chatId('b'), GroupRefusal::Unknown, false, 0));
    QVERIFY(refusals.note(chatId('a'), GroupRefusal::Unknown, false, 0));
    QVERIFY(!refusals.holds(chatId('c')));
    QCOMPARE(refusals.takeDue(20000), (QList<QByteArray>{chatId('a'), chatId('b')}));
    refusals.forget(chatId('a'));
    QVERIFY(refusals.holds(chatId('b')));
}

void TestAirGroupSettings::passwordsAreStoredAndReadBack()
{
    QHash<QByteArray, QByteArray> passwords;
    QCOMPARE(Air::GroupPasswords::store(passwords), QString());
    QVERIFY(Air::GroupPasswords::parseStore(QString()).isEmpty());

    passwords.insert(chatId('\xAB'), QStringLiteral("two words").toUtf8());
    passwords.insert(chatId('\x01'), QByteArray(Air::groupPasswordLimitBytes, 'x'));
    const QString stored = Air::GroupPasswords::store(passwords);
    QCOMPARE(Air::GroupPasswords::parseStore(stored), passwords);
    // One line a group, and the same text for the same passwords.
    QCOMPARE(stored.split(QLatin1Char('\n')).size(), 2);
    QCOMPARE(Air::GroupPasswords::store(Air::GroupPasswords::parseStore(stored)), stored);
    // The password is not in it as it was typed.
    QVERIFY(!stored.contains(QStringLiteral("two words")));
}

void TestAirGroupSettings::aBadLineOfStoredPasswordsIsSkipped()
{
    const QString id = QString::fromLatin1(chatId('\xAB').toHex());
    const QStringList bad{
        QStringLiteral("not a line"),
        id,
        id + QStringLiteral(" "),
        id + QStringLiteral(" 6"),
        id + QStringLiteral(" zz"),
        id + QStringLiteral(" 61 62"),
        id.left(62) + QStringLiteral(" 61"),
        id + QLatin1Char(' ') + QString(66, QLatin1Char('6')),
    };
    for (const QString& line : bad) {
        QVERIFY2(Air::GroupPasswords::parseStore(line).isEmpty(), qPrintable(line));
    }
    // A good line after them is read, and the first of two for one group stands.
    const QString good = id + QStringLiteral(" 61\r\n") + id + QStringLiteral(" 62");
    const QHash<QByteArray, QByteArray> read =
        Air::GroupPasswords::parseStore(bad.join(QLatin1Char('\n')) + QLatin1Char('\n') + good);
    QCOMPARE(read.size(), 1);
    QCOMPARE(read.value(chatId('\xAB')), QByteArray("a"));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): History for new members is the founder's alone, moderators
 * included in "anyone else", and never Khandaq Community's (docs/DESIGN-history-new-members.md,
 * rules 2 and 4); what it shows is Visible only for a value held as Visible: one never heard is
 * Hidden (rule 3).
 */
void TestAirGroupSettings::historyForNewMembersIsOfferedToTheFounderAlone()
{
    namespace Setting = Air::NewMemberHistorySetting;
    namespace NMH = Air::NewMemberHistory;
    QVERIFY(Setting::offered(chatId('\x11'), true));
    QVERIFY(!Setting::offered(chatId('\x11'), false));
    QVERIFY(!Setting::offered(Air::Community::chatId(), true));
    QVERIFY(!Setting::offered(Air::Community::chatId(), false));

    QVERIFY(Setting::isVisible(NMH::settingVisible));
    QVERIFY(!Setting::isVisible(NMH::settingHidden));
    QVERIFY(!Setting::isVisible(NMH::settingUnknown));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): the note under the choices is the one of the value shown
 * (section 6): Visible with 500 and 7 in it; Hidden as a group anyone joins with its key still
 * gets its last hours, and a group by invitation nothing.
 */
void TestAirGroupSettings::historyForNewMembersSaysTheNoteOfTheValueShown()
{
    namespace Setting = Air::NewMemberHistorySetting;
    using Note = Setting::Note;
    QCOMPARE(Setting::noteOf(true, true), Note::Visible);
    QCOMPARE(Setting::noteOf(true, false), Note::Visible);
    QCOMPARE(Setting::noteOf(false, true), Note::HiddenPublic);
    QCOMPARE(Setting::noteOf(false, false), Note::HiddenPrivate);

    QCOMPARE(Setting::noteText(Note::Visible),
             QStringLiteral("New members get up to 500 messages of the last 7 days from a member "
                            "who is online."));
    QCOMPARE(Setting::noteText(Note::HiddenPublic),
             QStringLiteral("New members get only the messages of about the last 2 hours."));
    QCOMPARE(Setting::noteText(Note::HiddenPrivate),
             QStringLiteral("New members get no earlier messages."));
    // The numbers are the contract's.
    QCOMPARE(Air::NewMemberHistory::mostRows, 500);
    QCOMPARE(Air::NewMemberHistory::windowSeconds, Q_INT64_C(7) * 86400);
}

QTEST_GUILESS_MAIN(TestAirGroupSettings)
#include "airgroupsettings_test.moc"
