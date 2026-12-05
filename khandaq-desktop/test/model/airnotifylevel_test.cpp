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

// KHANDAQ (task 18, D6): the four levels of notifications (docs/DESIGN-spaces.md 9.2) against the cases every client
// reads, where the repository keeps them (tools/spaces/spaces_vectors.json, "notify"). The words each level makes
// are in notificationgenerator_test.

#include "src/model/air/airnotifylevel.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_SPACES_VECTORS
#error "KHANDAQ_SPACES_VECTORS names tools/spaces/spaces_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::Notify;

namespace {
QJsonArray notifyCases()
{
    QFile file(QStringLiteral(KHANDAQ_SPACES_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonArray();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("notify")).toArray();
}

/** A level by its name in the vectors; false when the name is none of the four. */
bool levelNamed(const QString& name, Level* level)
{
    const QHash<QString, Level> levels{{QStringLiteral("off"), Level::Off},
                                       {QStringLiteral("no_text"), Level::NoText},
                                       {QStringLiteral("no_sender"), Level::NoSender},
                                       {QStringLiteral("normal"), Level::Normal}};
    if (!levels.contains(name)) {
        return false;
    }
    *level = levels.value(name);
    return true;
}

bool eventNamed(const QString& name, Event* event)
{
    const QHash<QString, Event> events{{QStringLiteral("message"), Event::Message},
                                       {QStringLiteral("group_message"), Event::GroupMessage},
                                       {QStringLiteral("reaction"), Event::Reaction},
                                       {QStringLiteral("group_reaction"), Event::GroupReaction},
                                       {QStringLiteral("call"), Event::Call},
                                       {QStringLiteral("file"), Event::File},
                                       {QStringLiteral("group_file"), Event::GroupFile}};
    if (!events.contains(name)) {
        return false;
    }
    *event = events.value(name);
    return true;
}

QString titleName(Title title)
{
    switch (title) {
    case Title::Sender:
        return QStringLiteral("sender");
    case Title::Group:
        return QStringLiteral("group");
    case Title::Khandaq:
        break;
    }
    return QStringLiteral("khandaq");
}

QString bodyName(Body body)
{
    switch (body) {
    case Body::Text:
        return QStringLiteral("text");
    case Body::Reaction:
        return QStringLiteral("reaction");
    case Body::FileKind:
        return QStringLiteral("file_kind");
    case Body::NewMessage:
        return QStringLiteral("new_message");
    case Body::NewReaction:
        return QStringLiteral("new_reaction");
    case Body::IncomingCall:
        return QStringLiteral("incoming_call");
    case Body::NewFile:
        break;
    }
    return QStringLiteral("new_file");
}
} // namespace

class TestAirNotifyLevel : public QObject
{
    Q_OBJECT
private slots:
    void everyCaseOfTheVectorsShowsWhatItSays();
    void aStoredLevelReadsBackAndAnotherIsNormal();
    void hideMessageTextMapsToNoText();
};

void TestAirNotifyLevel::everyCaseOfTheVectorsShowsWhatItSays()
{
    const QJsonArray cases = notifyCases();
    // Every level with every event, in the main space and the second.
    QCOMPARE(cases.size(), 4 * 7 * 2);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString name = item.value(QStringLiteral("level")).toString() + QLatin1Char('/')
                             + item.value(QStringLiteral("event")).toString() + QLatin1Char('/')
                             + (item.value(QStringLiteral("second_space")).toBool() ? QStringLiteral("second")
                                                                                     : QStringLiteral("main"));
        Level level = Level::Normal;
        Event event = Event::Message;
        QVERIFY2(levelNamed(item.value(QStringLiteral("level")).toString(), &level), qPrintable(name));
        QVERIFY2(eventNamed(item.value(QStringLiteral("event")).toString(), &event), qPrintable(name));
        const Shown made = shown(level, event, item.value(QStringLiteral("second_space")).toBool());
        const QJsonValue expected = item.value(QStringLiteral("shown"));
        if (expected.isNull()) {
            QVERIFY2(!made.shown, qPrintable(name));
            continue;
        }
        const QJsonObject want = expected.toObject();
        QVERIFY2(made.shown, qPrintable(name));
        QCOMPARE(titleName(made.title), want.value(QStringLiteral("title")).toString());
        QCOMPARE(bodyName(made.body), want.value(QStringLiteral("body")).toString());
        QCOMPARE(made.author, want.value(QStringLiteral("author")).toBool());
        QCOMPARE(made.avatar, want.value(QStringLiteral("avatar")).toString() == QStringLiteral("sender"));
        QVERIFY2(made.avatar || want.value(QStringLiteral("avatar")).isNull(), qPrintable(name));
        const QJsonValue publicVersion = want.value(QStringLiteral("public"));
        QCOMPARE(made.publicVersion, !publicVersion.isNull());
        if (made.publicVersion) {
            QCOMPARE(publicVersion.toObject().value(QStringLiteral("title")).toString(), QStringLiteral("khandaq"));
            QCOMPARE(publicVersion.toObject().value(QStringLiteral("body")).toString(),
                     QStringLiteral("new_message"));
        }
    }
}

/** What Settings stores reads back as itself; a number of no level, of a newer build or a broken file, is Normal. */
void TestAirNotifyLevel::aStoredLevelReadsBackAndAnotherIsNormal()
{
    for (const Level level : {Level::Off, Level::NoText, Level::NoSender, Level::Normal}) {
        QCOMPARE(levelOf(static_cast<int>(level)), level);
    }
    QCOMPARE(levelOf(-1), Level::Normal);
    QCOMPARE(levelOf(4), Level::Normal);
    QCOMPARE(levelOf(99), Level::Normal);
}

/** DESIGN-spaces.md 9.2: Hide message text on is No text, off is Normal. */
void TestAirNotifyLevel::hideMessageTextMapsToNoText()
{
    QCOMPARE(levelOfHide(true), Level::NoText);
    QCOMPARE(levelOfHide(false), Level::Normal);
}

QTEST_GUILESS_MAIN(TestAirNotifyLevel)
#include "airnotifylevel_test.moc"
