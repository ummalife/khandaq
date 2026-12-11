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

// KHANDAQ (GRP-10, 12.12.2026): version 2 of docs/GROUP-SETTINGS.md on the desktop: every
// `invitation` case of tools/groups/group_settings_v2_vectors.json through Air::GroupInvitation
// and the refusals of Air::GroupJoinRefusals, as the core takes their steps, and every `view` case
// through Air::groupSettingsView; then the white space of section 2 and what the profile keeps of
// the joins that wait.

#include "src/model/air/airgroupsettings.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QtTest/QtTest>

#ifndef KHANDAQ_GROUP_SETTINGS_V2_VECTORS
#error "KHANDAQ_GROUP_SETTINGS_V2_VECTORS names tools/groups/group_settings_v2_vectors.json"
#endif

using Air::GroupInvitation;
using Air::GroupJoinRefusals;
using Air::GroupRefusal;
using Air::GroupSettingsView;

namespace {

QByteArray chatId(char with)
{
    return QByteArray(32, with);
}

QString actionName(GroupInvitation::Action action)
{
    switch (action) {
    case GroupInvitation::Action::Card:
        return QStringLiteral("card");
    case GroupInvitation::Action::Take:
        return QStringLiteral("take");
    case GroupInvitation::Action::TakeByItself:
        return QStringLiteral("takeByItself");
    case GroupInvitation::Action::Leave:
        return QStringLiteral("leave");
    case GroupInvitation::Action::JoinById:
        return QStringLiteral("joinById");
    case GroupInvitation::Action::RefuseTooLong:
        return QStringLiteral("refuseTooLong");
    case GroupInvitation::Action::RefuseEmpty:
        return QStringLiteral("refuseEmpty");
    }
    return QString();
}

/** A text of the vectors, null where they hold null. */
QString textOf(const QJsonValue& value)
{
    return value.isString() ? value.toString() : QString();
}

/** What a step is expected to leave, against what it left; empty when they agree. */
QString differs(const QJsonObject& expected, const QStringList& did, const QString& password,
                bool told, int waitSeconds, const GroupInvitation& invitation)
{
    QStringList wrong;
    QStringList expectedDid;
    for (const QJsonValue& action : expected.value(QStringLiteral("do")).toArray()) {
        expectedDid.append(action.toString());
    }
    if (did != expectedDid) {
        wrong.append(QStringLiteral("do %1 for %2").arg(did.join(','), expectedDid.join(',')));
    }
    const QJsonValue expectedPassword = expected.value(QStringLiteral("password"));
    const bool passwordWrong = expectedPassword.isNull()
                                   ? !password.isNull()
                                   : password.isNull() || password != expectedPassword.toString();
    if (passwordWrong) {
        wrong.append(QStringLiteral("password"));
    }
    if (told != expected.value(QStringLiteral("told")).toBool()) {
        wrong.append(QStringLiteral("told"));
    }
    const QJsonValue expectedWait = expected.value(QStringLiteral("wait"));
    if ((expectedWait.isNull() ? -1 : expectedWait.toInt()) != waitSeconds) {
        wrong.append(QStringLiteral("wait %1").arg(waitSeconds));
    }
    const QString offer = invitation.asks ? QStringLiteral("enterPassword") : QString();
    if (offer != textOf(expected.value(QStringLiteral("offer")))) {
        wrong.append(QStringLiteral("offer"));
    }
    const QString held = textOf(expected.value(QStringLiteral("held")));
    if (held.isNull() ? !invitation.held.isEmpty() : invitation.held != held) {
        wrong.append(QStringLiteral("held"));
    }
    // The core says the line while the join waits, naming the inviter.
    const QString line = textOf(expected.value(QStringLiteral("line")));
    if (line.isNull() ? invitation.waits : (!invitation.waits || invitation.line != line)) {
        wrong.append(QStringLiteral("line"));
    }
    return wrong.join(QStringLiteral("; "));
}

} // namespace

class TestAirGroupInvitation : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void invitationVectors();
    void viewVectors();
    void whiteSpaceIsTheContracts();
    void aRefusalForAnotherReasonLeavesThePasswordHeld();
    void nothingHeldIsAnEmptyInvitation();
    void waitingJoinsAreStoredAndReadBack();
    void aBadLineOfWaitingJoinsIsSkipped();

private:
    QJsonArray cases(const char* name) const;

    QJsonObject doc;
};

void TestAirGroupInvitation::initTestCase()
{
    // The Windows node runs this test far from the repository: the vectors come with it.
    const QString elsewhere = qEnvironmentVariable("KHANDAQ_GROUP_SETTINGS_V2_VECTORS");
    QFile file(elsewhere.isEmpty() ? QStringLiteral(KHANDAQ_GROUP_SETTINGS_V2_VECTORS) : elsewhere);
    QVERIFY2(file.open(QIODevice::ReadOnly), "not read: " KHANDAQ_GROUP_SETTINGS_V2_VECTORS);
    doc = QJsonDocument::fromJson(file.readAll()).object();
    QCOMPARE(doc.value(QStringLiteral("contract_version")).toInt(), 2);
    QCOMPARE(doc.value(QStringLiteral("password_limit_bytes")).toInt(),
             Air::groupPasswordLimitBytes);
}

QJsonArray TestAirGroupInvitation::cases(const char* name) const
{
    return doc.value(QStringLiteral("cases")).toObject().value(QLatin1String(name)).toArray();
}

/**
 * Each step as Core takes it: an invitation, Join (with a password), a refusal, Enter password,
 * the sync or the leave; the refusals forgotten where the core forgets them (a take, a join by its
 * ID, the sync, the leave), and the time after a refusal read from GroupJoinRefusals.
 */
void TestAirGroupInvitation::invitationVectors()
{
    const QJsonArray all = cases("invitation");
    QCOMPARE(all.size(), 16);
    int steps = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QByteArray name = c.value(QStringLiteral("name")).toString().toUtf8();
        const QJsonArray events = c.value(QStringLiteral("steps")).toArray();
        const QJsonArray expects = c.value(QStringLiteral("expect")).toArray();
        QVERIFY2(!events.isEmpty() && events.size() == expects.size(), name.constData());

        GroupInvitation invitation;
        invitation.held = textOf(c.value(QStringLiteral("held")));
        invitation.waits = c.value(QStringLiteral("waits")).toBool();
        GroupJoinRefusals refusals;
        qint64 nowMs = 1000;
        for (int i = 0; i < events.size(); ++i) {
            const QJsonObject step = events.at(i).toObject();
            const QString event = step.value(QStringLiteral("event")).toString();
            GroupInvitation::Step did;
            bool told = false;
            int waitSeconds = -1;
            if (event == QLatin1String("invited")) {
                did = invitation.invited(step.value(QStringLiteral("from")).toString());
            } else if (event == QLatin1String("join")) {
                did = invitation.join(textOf(step.value(QStringLiteral("typed"))));
            } else if (event == QLatin1String("enter")) {
                did = invitation.enter(step.value(QStringLiteral("typed")).toString());
            } else if (event == QLatin1String("refused")) {
                const bool forPassword = step.value(QStringLiteral("reason")).toString()
                                         == QLatin1String("invalid_password");
                const GroupRefusal reason =
                    forPassword ? GroupRefusal::InvalidPassword : GroupRefusal::PeerLimit;
                // A group taken by an invitation, never synced: no member of it.
                told = refusals.note(chatId('a'), reason, false, nowMs);
                invitation.refused(forPassword);
                // Tried again by itself, or not: when, to the second, asked of copies.
                for (const qint64 delay : GroupJoinRefusals::retryDelaysMs) {
                    GroupJoinRefusals probe = refusals;
                    if (probe.takeDue(nowMs + delay - 1).isEmpty()
                        && !probe.takeDue(nowMs + delay).isEmpty()) {
                        waitSeconds = static_cast<int>(delay / 1000);
                        break;
                    }
                }
                GroupJoinRefusals never = refusals;
                QVERIFY2(waitSeconds >= 0
                             || never.takeDue(nowMs + 7LL * 24 * 3600 * 1000).isEmpty(),
                         name.constData());
            } else if (event == QLatin1String("synced") || event == QLatin1String("left")) {
                invitation.reset();
                refusals.forget(chatId('a'));
            } else {
                QFAIL(qPrintable(
                    QStringLiteral("%1: event %2").arg(QString::fromUtf8(name), event)));
            }
            QStringList actions;
            for (const GroupInvitation::Action action : did.actions) {
                actions.append(actionName(action));
            }
            if (actions.contains(QStringLiteral("take"))
                || actions.contains(QStringLiteral("takeByItself"))
                || actions.contains(QStringLiteral("joinById"))) {
                refusals.forget(chatId('a'));
            }
            const QString wrong = differs(expects.at(i).toObject(), actions, did.password, told,
                                          waitSeconds, invitation);
            QVERIFY2(wrong.isEmpty(),
                     qPrintable(QStringLiteral("%1, step %2: %3")
                                    .arg(QString::fromUtf8(name))
                                    .arg(i + 1)
                                    .arg(wrong)));
            ++steps;
        }
    }
    QVERIFY(steps >= 60);
}

void TestAirGroupInvitation::viewVectors()
{
    const QJsonArray all = cases("view");
    QCOMPARE(all.size(), 11);
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QByteArray name = c.value(QStringLiteral("name")).toString().toUtf8();
        const QJsonObject group = c.value(QStringLiteral("group")).toObject();
        const QJsonObject expected = c.value(QStringLiteral("expect")).toObject();
        const GroupSettingsView view = Air::groupSettingsView(
            group.value(QStringLiteral("founder")).toBool(),
            group.value(QStringLiteral("connected")).toBool(),
            !group.value(QStringLiteral("password")).toString().isEmpty(),
            group.value(QStringLiteral("peerLimit")).toInt(),
            group.value(QStringLiteral("peers")).toInt(),
            group.value(QStringLiteral("asksPassword")).toBool());

        const QJsonArray rows = expected.value(QStringLiteral("rows")).toArray();
        QVERIFY2(!rows.isEmpty(), name.constData());
        const QJsonObject password = rows.at(0).toObject();
        QCOMPARE(password.value(QStringLiteral("row")).toString(), QStringLiteral("password"));
        const QString said = password.value(QStringLiteral("value")).toString();
        const GroupSettingsView::Password shown =
            said == QLatin1String("set")       ? GroupSettingsView::Password::Set
            : said == QLatin1String("refused") ? GroupSettingsView::Password::Refused
                                               : GroupSettingsView::Password::None;
        QVERIFY2(view.password == shown, name.constData());
        QVERIFY2(view.opens == password.value(QStringLiteral("opens")).toBool(), name.constData());
        QVERIFY2(view.enabled == password.value(QStringLiteral("enabled")).toBool(),
                 name.constData());
        QVERIFY2(view.enterPassword == password.value(QStringLiteral("enterPassword")).toBool(),
                 name.constData());

        QVERIFY2(view.limitRow == (rows.size() == 2), name.constData());
        if (rows.size() == 2) {
            const QJsonObject limit = rows.at(1).toObject();
            QCOMPARE(limit.value(QStringLiteral("row")).toString(), QStringLiteral("limit"));
            const QJsonValue number = limit.value(QStringLiteral("value"));
            QVERIFY2(view.limit == (number.isNull() ? 0 : number.toInt()), name.constData());
            QVERIFY2(view.opens == limit.value(QStringLiteral("opens")).toBool(), name.constData());
            QVERIFY2(view.enabled == limit.value(QStringLiteral("enabled")).toBool(),
                     name.constData());
        }
        QStringList notes;
        if (view.passwordNote) {
            notes.append(QStringLiteral("passwordNote"));
        }
        if (view.full) {
            notes.append(QStringLiteral("full"));
        }
        QStringList expectedNotes;
        for (const QJsonValue& note : expected.value(QStringLiteral("notes")).toArray()) {
            expectedNotes.append(note.toString());
        }
        QVERIFY2(notes == expectedNotes, name.constData());
    }
}

/**
 * Section 2, rule 2: Zs, Zl, Zp and U+0009 to U+000D around it go, nothing else; U+0085, which
 * QString::trimmed() took as well, stays, as on iOS and in the reference.
 */
void TestAirGroupInvitation::whiteSpaceIsTheContracts()
{
    const QString nextLine(QChar(0x0085));
    QCOMPARE(Air::cleanGroupPassword(nextLine + QStringLiteral("secret") + nextLine),
             nextLine + QStringLiteral("secret") + nextLine);
    QCOMPARE(Air::cleanGroupPassword(QStringLiteral("  　  secret\t\r\n\u000B\u000C")),
             QStringLiteral("secret"));
    QCOMPARE(Air::cleanGroupPassword(QStringLiteral(" se cr et ")), QStringLiteral("se cr et"));
    // A character outside the Basic Multilingual Plane is not taken apart.
    const QString emoji = QString::fromUtf8("\xF0\x9F\x94\x91");
    QCOMPARE(Air::cleanGroupPassword(QStringLiteral(" ") + emoji + QStringLiteral(" ")), emoji);
    QCOMPARE(Air::groupPeerLimit(nextLine + QStringLiteral("5")), 0);
    QCOMPARE(Air::groupPeerLimit(QStringLiteral("　 5\t")), 5);
}

void TestAirGroupInvitation::aRefusalForAnotherReasonLeavesThePasswordHeld()
{
    GroupInvitation invitation;
    invitation.card = QStringLiteral("Amina");
    const GroupInvitation::Step took = invitation.join(QStringLiteral(" secret "));
    QCOMPARE(took.password, QStringLiteral("secret"));
    QCOMPARE(invitation.inviter, QStringLiteral("Amina"));
    invitation.refused(false);
    QCOMPARE(invitation.held, QStringLiteral("secret"));
    QVERIFY(!invitation.asks);
    invitation.refused(true);
    QVERIFY(invitation.held.isEmpty());
    QVERIFY(invitation.asks);
    // Enter password, offered: the inviter is named while the join waits.
    const GroupInvitation::Step entered = invitation.enter(QStringLiteral("right"));
    const QVector<GroupInvitation::Action> leaveAndJoin{GroupInvitation::Action::Leave,
                                                        GroupInvitation::Action::JoinById};
    QCOMPARE(entered.actions, leaveAndJoin);
    QVERIFY(invitation.waits);
    QCOMPARE(invitation.line, QStringLiteral("Amina"));
}

void TestAirGroupInvitation::nothingHeldIsAnEmptyInvitation()
{
    GroupInvitation invitation;
    QVERIFY(invitation.isEmpty());
    invitation.join(QString());
    QVERIFY(invitation.isEmpty());
    invitation.refused(true);
    QVERIFY(!invitation.isEmpty());
    invitation.reset();
    QVERIFY(invitation.isEmpty());
    invitation.held = QStringLiteral("x");
    QVERIFY(!invitation.isEmpty());
}

void TestAirGroupInvitation::waitingJoinsAreStoredAndReadBack()
{
    const QString amina =
        QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855");
    const QHash<QByteArray, QString> lines{{chatId('a'), amina}, {chatId('b'), QString()}};
    const QString stored = Air::WaitingGroupJoins::store(lines);
    // In one order whatever the hash holds, the key in upper case.
    QCOMPARE(stored, QString::fromLatin1(chatId('a').toHex()).toUpper() + QLatin1Char(' ') + amina
                         + QLatin1Char('\n') + QString::fromLatin1(chatId('b').toHex()).toUpper());
    const QHash<QByteArray, QString> read = Air::WaitingGroupJoins::parseStore(stored);
    QCOMPARE(read.size(), 2);
    QCOMPARE(read.value(chatId('a')), amina);
    QVERIFY(read.contains(chatId('b')));
    QVERIFY(read.value(chatId('b')).isEmpty());
    QCOMPARE(Air::WaitingGroupJoins::store({}), QString());
    QVERIFY(Air::WaitingGroupJoins::parseStore(QString()).isEmpty());
}

void TestAirGroupInvitation::aBadLineOfWaitingJoinsIsSkipped()
{
    const QString good = QString::fromLatin1(chatId('a').toHex());
    const QString key = QString(64, QLatin1Char('A'));
    const QStringList lines{
        good.left(62),                                          // not a chat id
        good + QLatin1Char(' ') + key.left(62),                 // not a key
        good + QLatin1Char(' ') + key + QStringLiteral(" x"),   // more than two parts
        QStringLiteral("zz") + good.mid(2),                     // not hex
        QString::fromLatin1(chatId('b').toHex()) + QLatin1Char(' ') + key,
    };
    const QHash<QByteArray, QString> read =
        Air::WaitingGroupJoins::parseStore(lines.join(QLatin1Char('\n')));
    QCOMPARE(read.size(), 1);
    QCOMPARE(read.value(chatId('b')), key);
}

QTEST_GUILESS_MAIN(TestAirGroupInvitation)
#include "airgroupinvitation_test.moc"
