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

#include "src/persistence/lockstore.h"
#include "src/persistence/locktries.h"
#include "src/platform/bootclock.h"

#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QtTest/QtTest>

/**
 * KHANDAQ (task 18, D2): the wrong tries and the running clock of the lock against
 * tools/spaces/spaces_vectors.json (delay, clocks, autolock), and where they are kept.
 */
namespace {
using namespace LockTries;

QJsonArray group(const char* name)
{
    QFile file(QStringLiteral(KHANDAQ_SPACES_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QLatin1String(name)).toArray();
}

int remainingOf(const QJsonValue& value)
{
    return value.isNull() ? -1 : value.toInt();
}

/** What an attempt gave against what the vectors say, as one line that names what differs. */
QString differs(const Attempt& got, const QJsonObject& want)
{
    QStringList wrong;
    if (got.accepted != want.value(QStringLiteral("accepted")).toBool()) {
        wrong << QStringLiteral("accepted");
    }
    if (got.n != want.value(QStringLiteral("n")).toInt()) {
        wrong << QStringLiteral("n %1").arg(got.n);
    }
    if (got.wait != static_cast<qint64>(want.value(QStringLiteral("wait")).toDouble())) {
        wrong << QStringLiteral("wait %1").arg(got.wait);
    }
    if (got.erase != want.value(QStringLiteral("erase")).toBool()) {
        wrong << QStringLiteral("erase");
    }
    if (got.remaining != remainingOf(want.value(QStringLiteral("remaining")))) {
        wrong << QStringLiteral("remaining %1").arg(got.remaining);
    }
    return wrong.join(QStringLiteral(", "));
}

qint64 number(const QJsonObject& object, const char* key)
{
    return static_cast<qint64>(object.value(QLatin1String(key)).toDouble());
}

/** A second place in memory, as the credential store would be. */
struct MemoryPlace
{
    QHash<QString, QString> values;
    LockStore::Place place()
    {
        LockStore::Place made;
        made.load = [this](const QString& name, QString& value) {
            if (!values.contains(name)) {
                return false;
            }
            value = values.value(name);
            return true;
        };
        made.save = [this](const QString& name, const QString& value) {
            values.insert(name, value);
            return true;
        };
        return made;
    }
};
} // namespace

class TestLockTries : public QObject
{
    Q_OBJECT
private slots:
    void theDelaysAndTheBudgetAreTheVectors();
    void theBudgetsDayEndsAt24HoursOfRunningTime();
    void theRunningClockIsTheVectors();
    void autoLockIsTheVectors();
    void aRecordIsReadBackAndATamperedOneIsNot();
    void theCopyGivesTheLargerCountAndWaitAndTheSmallerTime();
    void theStoreKeepsTheTriesAndCountsATamperedRecordAsFive();
    void theStoreWithoutASecondPlaceKeepsItsKeyInAFile();
    void aRecordThatFailsMakesNoWaitLongerThanItsStep();
    void theBootClockGoesOnAndKeepsItsBoot();
};

void TestLockTries::theDelaysAndTheBudgetAreTheVectors()
{
    const QJsonArray cases = group("delay");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        Tries tries(one.value(QStringLiteral("erase_on")).toBool());
        int step = 0;
        for (const QJsonValue& tryValue : one.value(QStringLiteral("tries")).toArray()) {
            const QJsonObject want = tryValue.toObject();
            const Attempt got = tries.attempt(number(want, "at"), want.value(QStringLiteral("right")).toBool());
            const QString wrong = differs(got, want);
            QVERIFY2(wrong.isEmpty(), qPrintable(QStringLiteral("%1, try %2: %3")
                                                     .arg(one.value(QStringLiteral("name")).toString())
                                                     .arg(step)
                                                     .arg(wrong)));
            ++step;
        }
    }
}

/** The budget's edge: a wrong try exactly 24 hours old no longer counts. Right PINs between them keep n at 1, so
 * that only the budget can make a try wait. */
void TestLockTries::theBudgetsDayEndsAt24HoursOfRunningTime()
{
    const auto nineteenThenOneAt = [](qint64 last) -> Attempt {
        Tries tries;
        for (int i = 0; i < budgetTries - 1; ++i) {
            tries.attempt(i, false);
            tries.attempt(i, true);
        }
        return tries.attempt(last, false);
    };
    QCOMPARE(nineteenThenOneAt(budgetWindow - 1).wait, longWait);
    QCOMPARE(nineteenThenOneAt(budgetWindow).wait, qint64(0));
    QCOMPARE(nineteenThenOneAt(budgetWindow).n, 1);
}

void TestLockTries::theRunningClockIsTheVectors()
{
    const QJsonArray cases = group("clocks");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        Lock lock(one.value(QStringLiteral("erase_on")).toBool());
        int step = 0;
        for (const QJsonValue& stepValue : one.value(QStringLiteral("steps")).toArray()) {
            const QJsonObject want = stepValue.toObject();
            const QString what = want.value(QStringLiteral("do")).toString();
            const QByteArray boot = want.value(QStringLiteral("boot")).toString().toUtf8();
            const qint64 mono = number(want, "mono");
            const qint64 wall = number(want, "wall");
            if (what == QLatin1String("show")) {
                qint64 running = 0;
                const qint64 left = lock.show(boot, mono, wall, &running);
                QVERIFY2(left == number(want, "left") && running == number(want, "running"),
                         qPrintable(QStringLiteral("%1, step %2: left %3, running %4").arg(name).arg(step).arg(left).arg(running)));
            } else {
                const Attempt got = lock.attempt(boot, mono, wall, what == QLatin1String("right"));
                QString wrong = differs(got, want);
                if (got.running != number(want, "running")) {
                    wrong += QStringLiteral(" running %1").arg(got.running);
                }
                QVERIFY2(wrong.isEmpty(), qPrintable(QStringLiteral("%1, step %2: %3").arg(name).arg(step).arg(wrong)));
            }
            ++step;
        }
    }
}

void TestLockTries::autoLockIsTheVectors()
{
    const QJsonArray cases = group("autolock");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonValue leftMono = one.value(QStringLiteral("left_mono"));
        const QJsonValue nowMono = one.value(QStringLiteral("now_mono"));
        const bool due = autolockDue(one.value(QStringLiteral("interval")).toInt(), number(one, "left_wall"),
                                     !leftMono.isNull(), static_cast<qint64>(leftMono.toDouble()),
                                     number(one, "now_wall"), !nowMono.isNull(), static_cast<qint64>(nowMono.toDouble()),
                                     one.value(QStringLiteral("screen_off")).toBool(),
                                     one.value(QStringLiteral("lock_at_screen_off")).toBool());
        QVERIFY2(due == one.value(QStringLiteral("due")).toBool(),
                 qPrintable(QString::fromUtf8(QJsonDocument(one).toJson(QJsonDocument::Compact))));
    }
    QVERIFY(autolockDue(45, 0, true, 0, 0, true, 0, false, true));
}

void TestLockTries::aRecordIsReadBackAndATamperedOneIsNot()
{
    const QByteArray key(32, '\x11');
    Lock lock(true);
    // Six wrong tries, each after the wait of the one before.
    for (int i = 0; i < 6; ++i) {
        lock.attempt(QByteArrayLiteral("boot-a"), 100 + i * 100, 0, false);
    }
    const QByteArray record = serialize(lock, key);
    Lock read(true);
    QVERIFY(deserialize(record, key, read));
    QCOMPARE(read.tries.n, 6);
    QCOMPARE(read.tries.until, lock.tries.until);
    QCOMPARE(read.tries.wrongTimes, lock.tries.wrongTimes);
    QCOMPARE(read.clock.boot, lock.clock.boot);
    QCOMPARE(read.clock.written, lock.clock.written);
    QCOMPARE(read.clock.monoBase, lock.clock.monoBase);

    for (const int at : {12, record.size() / 2, record.size() - 1}) {
        QByteArray tampered = record;
        tampered[at] = static_cast<char>(tampered.at(at) ^ 1);
        Lock untouched(true);
        QVERIFY2(!deserialize(tampered, key, untouched), qPrintable(QString::number(at)));
    }
    Lock other(true);
    QVERIFY(!deserialize(record, QByteArray(32, '\x12'), other));
    QCOMPARE(failedRecord(false).tries.n, 5);
}

void TestLockTries::theCopyGivesTheLargerCountAndWaitAndTheSmallerTime()
{
    Lock copied;
    copied.tries.n = 7;
    copied.tries.until = 900;
    copied.clock.written = 400;
    const QByteArray copy = copyBytes(copied);

    Lock lock;
    lock.tries.n = 3;
    lock.tries.until = 100;
    lock.clock.written = 500;
    QVERIFY(takeCopy(copy, lock, true));
    QCOMPARE(lock.tries.n, 7);
    QCOMPARE(lock.tries.until, qint64(900));
    QCOMPARE(lock.clock.written, qint64(400));

    Lock ahead;
    ahead.tries.n = 9;
    ahead.tries.until = 2000;
    ahead.clock.written = 300;
    QVERIFY(takeCopy(copy, ahead, true));
    QCOMPARE(ahead.tries.n, 9);
    QCOMPARE(ahead.tries.until, qint64(2000));
    QCOMPARE(ahead.clock.written, qint64(300));
    QVERIFY(!takeCopy(QByteArrayLiteral("not a copy"), ahead, true));

    // No record read: the copy's running time as it is, not the 0 of a record that knows none.
    Lock failed = failedRecord(false);
    QVERIFY(takeCopy(copy, failed, false));
    QCOMPARE(failed.tries.n, 7);
    QCOMPARE(failed.tries.until, qint64(900));
    QCOMPARE(failed.clock.written, qint64(400));
}

void TestLockTries::theStoreKeepsTheTriesAndCountsATamperedRecordAsFive()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    MemoryPlace memory;
    LockStore store(folder.path(), memory.place(), false);
    QCOMPARE(store.load().tries.n, 0);

    Lock lock;
    for (int i = 0; i < 3; ++i) {
        lock.attempt(QByteArrayLiteral("boot-a"), 10 + i, 0, false);
    }
    QVERIFY(store.save(lock));
    QCOMPARE(store.load().tries.n, 3);

    // The record changed by hand: n = 5, and the copy's count where it is larger.
    QFile record(store.statePath());
    QVERIFY(record.open(QIODevice::ReadWrite));
    QByteArray bytes = record.readAll();
    bytes[bytes.size() / 2] = static_cast<char>(bytes.at(bytes.size() / 2) ^ 1);
    record.seek(0);
    record.write(bytes);
    record.close();
    QCOMPARE(store.load().tries.n, 5);

    // The record removed: as a record that fails, and the copy keeps a larger count.
    for (int i = 0; i < 5; ++i) {
        lock.attempt(QByteArrayLiteral("boot-a"), 20 + i * 4000, 0, false);
    }
    QCOMPARE(lock.tries.n, 8);
    QVERIFY(store.save(lock));
    QVERIFY(QFile::remove(store.statePath()));
    const Lock afterRemoval = store.load();
    QCOMPARE(afterRemoval.tries.n, 8);
    QCOMPARE(afterRemoval.tries.until, lock.tries.until);
}

/**
 * After a long running time, a wait, a right PIN, and a record that then fails its HMAC: the lock counts n = 5 and
 * goes on from the copy's running time, so no wait is left over and none is longer than its step. Counting the
 * running time from 0 against the copy would have made a wait as long as all the time before it.
 */
void TestLockTries::aRecordThatFailsMakesNoWaitLongerThanItsStep()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    MemoryPlace memory;
    LockStore store(folder.path(), memory.place(), false);
    const QByteArray boot = QByteArrayLiteral("boot-a");
    Lock lock;
    // Days of running time, then five wrong tries: a wait of 30 s.
    const qint64 start = 9 * 24 * 3600;
    lock.clock.write(boot, 0);
    for (int i = 0; i < 5; ++i) {
        lock.attempt(boot, start + i, 0, false);
    }
    QCOMPARE(lock.tries.n, 5);
    QVERIFY(store.save(lock));

    // The record fails during the wait: what is left is at most the step, not the days before it.
    QFile record(store.statePath());
    QVERIFY(record.open(QIODevice::ReadWrite));
    QByteArray bytes = record.readAll();
    bytes[bytes.size() - 1] = static_cast<char>(bytes.at(bytes.size() - 1) ^ 1);
    record.seek(0);
    record.write(bytes);
    record.close();
    Lock duringWait = store.load();
    QCOMPARE(duringWait.tries.n, 5);
    const qint64 left = duringWait.show(boot, start + 10, 0);
    QVERIFY2(left <= stepWait(5), qPrintable(QString::number(left)));

    // A right PIN after the wait, saved, then the record fails again, on a new boot: no wait at all.
    QVERIFY(lock.attempt(boot, start + 60, 0, true).accepted);
    QVERIFY(store.save(lock));
    QVERIFY(QFile::remove(store.statePath()));
    Lock afterRight = store.load();
    QCOMPARE(afterRight.show(QByteArrayLiteral("boot-b"), 3, 0), qint64(0));
    QCOMPARE(afterRight.attempt(QByteArrayLiteral("boot-b"), 4, 0, false).accepted, true);
}

void TestLockTries::theStoreWithoutASecondPlaceKeepsItsKeyInAFile()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    LockStore store(folder.path(), LockStore::Place(), false);
    Lock lock;
    lock.attempt(QByteArrayLiteral("boot-a"), 10, 0, false);
    QVERIFY(store.save(lock));
    QVERIFY(QFile::exists(QDir(folder.path()).filePath(QStringLiteral("lock.state-key"))));
    QCOMPARE(store.load().tries.n, 1);
}

void TestLockTries::theBootClockGoesOnAndKeepsItsBoot()
{
    const qint64 first = BootClock::monotonicSeconds();
    const QByteArray boot = BootClock::bootId();
    QTest::qWait(1100);
    QVERIFY(BootClock::monotonicSeconds() >= first + 1);
    QCOMPARE(BootClock::bootId(), boot);
#if defined(Q_OS_MAC) || defined(Q_OS_LINUX)
    QVERIFY(!boot.isEmpty());
#endif
    QVERIFY(first > 0);
}

QTEST_GUILESS_MAIN(TestLockTries)
#include "locktries_test.moc"
