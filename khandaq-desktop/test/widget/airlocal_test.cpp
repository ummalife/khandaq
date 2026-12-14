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

#include "src/core/toxpk.h"
#include "src/model/air/airlocalstore.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVector>
#include <QtTest/QtTest>

#include <memory>

namespace {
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

const ToxPk contactKey(QByteArray(32, '\x3c'));
const QString groupKey = ToxPk(QByteArray(32, '\x1d')).toString();
const QString memberKey = ToxPk(QByteArray(32, '\x6b')).toString();
} // namespace

/**
 * KHANDAQ (01.12.2026): the store AirLocal keeps on this computer, as the screens hear of it.
 */
class TestAirLocal : public QObject
{
    Q_OBJECT
public:
    explicit TestAirLocal(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void aRemovedContactStaysTheMemberAndTheGroupScreensHear();

private:
    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<AirLocal> local;
    /** The keys AirLocal::changed told of, in order. */
    QVector<ToxPk> told;
};

void TestAirLocal::initTestCase()
{
    // AirLocal keeps its store through the settings of the Khandaq of this computer: the test runs
    // only when they lie in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
}

void TestAirLocal::init()
{
    settings.reset(new Settings(messages));
    local.reset(new AirLocal(*settings));
    told.clear();
    connect(local.get(), &AirLocal::changed, this,
            [this](const ToxPk& publicKey) { told.append(publicKey); });
}

void TestAirLocal::cleanup()
{
    local.reset();
    settings.reset();
}

/**
 * A member of a group who became a contact keeps being that member when the contact is removed, as
 * on iOS and Android. Every screen shows the link only while the key is a contact; a group screen
 * that shows the member as the contact looks again when AirLocal::changed tells of the key, even
 * when the member is all this computer keeps about them.
 */
void TestAirLocal::aRemovedContactStaysTheMemberAndTheGroupScreensHear()
{
    // A contact by their request, before their whole ID came over the group: the link is all
    // that is kept about them.
    Air::LocalStore::MemberContact member;
    member.groupKey = groupKey;
    member.memberKey = memberKey;
    member.contactKey = contactKey.toString();
    member.memberName = QStringLiteral("Group member");
    // KHANDAQ (SEC-08): a link, which its contact confirmed.
    member.confirmed = true;
    local->keepMemberContact(member);
    QCOMPARE(local->memberOfContact(contactKey).memberKey, memberKey);
    QVERIFY(told.isEmpty());

    local->forget(contactKey);
    QCOMPARE(told, QVector<ToxPk>{contactKey});
    QCOMPARE(local->memberContact(groupKey, memberKey), member);

    // Kept in the settings too, for the same key added back.
    local.reset(new AirLocal(*settings));
    QCOMPARE(local->memberContact(groupKey, memberKey), member);

    // A key nothing is kept about tells no one.
    told.clear();
    connect(local.get(), &AirLocal::changed, this,
            [this](const ToxPk& publicKey) { told.append(publicKey); });
    local->forget(ToxPk(QByteArray(32, '\x7e')));
    QVERIFY(told.isEmpty());
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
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
    TestAirLocal test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airlocal_test.moc"
