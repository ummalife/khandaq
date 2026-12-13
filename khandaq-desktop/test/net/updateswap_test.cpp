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

#include "src/net/updateinstaller.h"
#include "test/net/updatetestkit.h"

#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QProcess>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#if defined(Q_OS_UNIX)
#include <unistd.h>
#endif

/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): Update on a copy that macOS or Linux lets Khandaq replace,
 * from the verified download to the new copy started: a portable bundle and a portable Linux folder
 * swapped by the person's own rights with their settings and profiles carried across, and a copy
 * that is not theirs to replace swapped as root after the system's question. Every copy is a copy
 * made by the test in a folder of its own; osascript and pkexec are programs of the test that run
 * the step as the person who runs the test and answer as the real ones do (the password is never
 * asked here).
 */
class TestUpdateSwap : public QObject
{
    Q_OBJECT

private slots:
    void init();
    void cleanup();

    void swapsAPortableBundleAndCarriesTheProfile();
    void swapsAPortableLinuxFolder();
    void asksTheSystemForACopyThatIsNotThePersons();
    void aNoLeavesEverythingAsItWas();
    void rootRefusesAnArchiveChangedAfterTheCheck();
    void leavesTheFileWhenTheSystemCannotAsk();
    void asksOnlyOnceNothingIsBusy();

private:
    struct Copy
    {
        UpdatePlatform::Kind kind;
        QString root;
        /** Where the copy keeps the person's entries. */
        QString own;
        QString archive;
        UpdateManifest::Entry entry;
    };
    /** The copy of kind in a folder of its own, its settings and a profile beside its program when
     * portable, and the verified download of the next version, already where the installer keeps
     * it. */
    Copy make(UpdatePlatform::Kind kind, bool portable);
    UpdateInstaller::Setup setupFor(const Copy& copy, bool portable) const;
    /** osascript or pkexec of the test, beside the others. */
    QString asker(UpdatePlatform::Kind kind) const;
    static bool write(const QString& path, const QByteArray& content, bool program = false);
    static QByteArray read(const QString& path);
    static bool reaches(UpdateInstaller& installer, UpdateInstaller::Stage stage);

    std::unique_ptr<QTemporaryDir> temp;
    QString parent;
    QString record;
    QString opener;
    FakeUpdateSettings settings;
    /** Stands for Khandaq: the helper waits until it has ended. */
    std::unique_ptr<QProcess> khandaq;
};

namespace {
const QString awkwardName = QStringLiteral("My Apps 'x' $HOME & Прил بر");
const QString profile = QStringLiteral("My profile 2");

/** Stands for osascript: notes the line and the words of the question, answers no when told to,
 * makes the folder of the copy writable as root would find it, runs the line, and answers as
 * osascript does. */
constexpr char fakeOsascript[] = R"script(#!/bin/sh
here="$(dirname "$0")"
line=""
words=""
for word in "$@"; do
    line="$words"
    words="$word"
done
printf '%s' "$words" > "$here/prompt"
if [ -e "$here/decline" ]; then
    echo "0:148: execution error: User canceled. (-128)" >&2
    exit 1
fi
if [ -e "$here/tamper" ]; then
    printf 'x' >> "$KHQ_TEST_ARCHIVE"
fi
chmod u+w "$KHQ_TEST_PARENT"
out="$(/bin/sh -c "$line" 2> "$here/errors")"
code="$?"
if [ "$code" -ne 0 ]; then
    echo "0:148: execution error: refused ($code)" >&2
    exit 1
fi
printf '%s\n' "$out"
)script";

/** The same for pkexec, which passes the exit code of what it ran on. */
constexpr char fakePkexec[] = R"script(#!/bin/sh
here="$(dirname "$0")"
printf '%s' "$1" > "$here/program"
if [ -e "$here/decline" ]; then
    exit 126
fi
if [ -e "$here/tamper" ]; then
    printf 'x' >> "$KHQ_TEST_ARCHIVE"
fi
chmod u+w "$KHQ_TEST_PARENT"
exec "$@"
)script";
} // namespace

bool TestUpdateSwap::write(const QString& path, const QByteArray& content, bool program)
{
    if (!QDir().mkpath(QFileInfo(path).absolutePath())) {
        return false;
    }
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(content) != content.size()) {
        return false;
    }
    file.close();
    return !program
           || file.setPermissions(QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
}

QByteArray TestUpdateSwap::read(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

bool TestUpdateSwap::reaches(UpdateInstaller& installer, UpdateInstaller::Stage stage)
{
    return QTest::qWaitFor([&installer, stage] { return installer.stage() == stage; }, 30000);
}

void TestUpdateSwap::init()
{
    temp.reset(new QTemporaryDir);
    QVERIFY(temp->isValid());
    parent = temp->filePath(awkwardName);
    QVERIFY(QDir().mkpath(parent));
    record = temp->filePath(QStringLiteral("started.txt"));
    opener = temp->filePath(QStringLiteral("opener.sh"));
    // In place of /usr/bin/open, which would start what it is given.
    QVERIFY(write(opener, "#!/bin/sh\nprintf '%s' \"$1\" > '" + record.toUtf8() + "'\n", true));
    settings = FakeUpdateSettings{};
    khandaq.reset(new QProcess);
    khandaq->start(QStringLiteral("/bin/sleep"), {QStringLiteral("60")});
    QVERIFY(khandaq->waitForStarted());
}

void TestUpdateSwap::cleanup()
{
    if (khandaq) {
        khandaq->kill();
        khandaq->waitForFinished(10000);
        khandaq.reset();
    }
    // A test that ended early may leave the folder of the copy closed.
    QFile::setPermissions(parent, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
    qunsetenv("KHQ_TEST_PARENT");
    qunsetenv("KHQ_TEST_ARCHIVE");
    temp.reset();
}

TestUpdateSwap::Copy TestUpdateSwap::make(UpdatePlatform::Kind kind, bool portable)
{
    Copy copy;
    copy.kind = kind;
    const bool mac = kind == UpdatePlatform::Kind::MacZip;
    const QString release = temp->filePath(QStringLiteral("release"));
    if (mac) {
        // The owner's name for it; the release's zip holds khandaq.app.
        copy.root = parent + QStringLiteral("/Khandaq Desktop.app");
        copy.own = copy.root + QStringLiteral("/Contents/MacOS");
        write(copy.root + QStringLiteral("/Contents/Info.plist"), "<plist/>\n");
        write(copy.own + QStringLiteral("/khandaq"), "old", true);
        write(release + QStringLiteral("/khandaq.app/Contents/Info.plist"), "<plist/>\n");
        write(release + QStringLiteral("/khandaq.app/Contents/MacOS/khandaq"), "new", true);
    } else {
        copy.root = parent + QStringLiteral("/khandaq");
        copy.own = copy.root;
        write(copy.own + QStringLiteral("/khandaq"),
              "#!/bin/sh\nprintf old > '" + record.toUtf8() + "'\n", true);
        write(copy.own + QStringLiteral("/khandaq.bin"), "old");
        write(release + QStringLiteral("/khandaq"),
              "#!/bin/sh\nprintf new > '" + record.toUtf8() + "'\n", true);
        write(release + QStringLiteral("/khandaq.bin"), "new");
        write(release + QStringLiteral("/lib/libkhandaq.so"), "new");
    }
    if (portable) {
        write(copy.own + QStringLiteral("/khandaq.ini"), "[Advanced]\nmakeToxPortable=true\n");
        write(copy.own + QLatin1Char('/') + profile + QStringLiteral(".tox"), "the key");
        write(copy.own + QLatin1Char('/') + profile + QStringLiteral(".db"), "the history");
        write(copy.own + QStringLiteral("/avatars/friend.png"), "a photo");
    }
    copy.entry.version.major = 0;
    copy.entry.version.minor = 3;
    copy.entry.version.patch = 0;
    copy.entry.file = mac ? QStringLiteral("khandaq-macos.zip")
                          : QStringLiteral("khandaq-linux-x86_64-portable.tar.gz");
    // Where the installer keeps the verified download: it is used without a request.
    copy.archive = temp->filePath(QStringLiteral("My 'downloads'/0.3.0/") + copy.entry.file);
    QDir().mkpath(QFileInfo(copy.archive).absolutePath());
    const int made =
        mac ? QProcess::execute(QStringLiteral("/usr/bin/ditto"),
                                {QStringLiteral("-c"), QStringLiteral("-k"), QStringLiteral("--keepParent"),
                                 release + QStringLiteral("/khandaq.app"), copy.archive})
            : QProcess::execute(QStringLiteral("tar"),
                                {QStringLiteral("-czf"), copy.archive, QStringLiteral("-C"), release,
                                 QStringLiteral("khandaq"), QStringLiteral("khandaq.bin"),
                                 QStringLiteral("lib")});
    QFile bytes(copy.archive);
    if (made == 0 && bytes.open(QIODevice::ReadOnly)) {
        const QByteArray all = bytes.readAll();
        copy.entry.size = all.size();
        copy.entry.sha256 = QCryptographicHash::hash(all, QCryptographicHash::Sha256);
    }
    return copy;
}

UpdateInstaller::Setup TestUpdateSwap::setupFor(const Copy& copy, bool portable) const
{
    UpdateInstaller::Setup made;
    made.manifest = QUrl(QStringLiteral("http://127.0.0.1:9/downloads/khandaq-update.json"));
    made.layout.kind = copy.kind;
    made.layout.root = copy.root;
    UpdateManifest::parseVersion(QStringLiteral("0.2.110"), made.running);
    made.downloads = temp->filePath(QStringLiteral("My 'downloads'"));
    made.portable = portable;
    made.opener = opener;
    made.pid = khandaq->processId();
    made.adminPrompt = QStringLiteral("Khandaq wants to update to version %1.");
    return made;
}

QString TestUpdateSwap::asker(UpdatePlatform::Kind kind) const
{
    const bool mac = kind == UpdatePlatform::Kind::MacZip;
    const QString path = temp->filePath(mac ? QStringLiteral("tools/osascript") : QStringLiteral("tools/pkexec"));
    write(path, mac ? fakeOsascript : fakePkexec, true);
    return path;
}

void TestUpdateSwap::swapsAPortableBundleAndCarriesTheProfile()
{
#if defined(Q_OS_MACOS)
    const Copy copy = make(UpdatePlatform::Kind::MacZip, true);
    QVERIFY(copy.entry.size > 0);
    // The lock of the profile in use, which Khandaq removes as it quits.
    QVERIFY(write(copy.own + QLatin1Char('/') + profile + QStringLiteral(".lock"), "4242"));
    UpdateInstaller::Setup setup = setupFor(copy, true);
    // No question is needed for a copy that is the person's: osascript would say so.
    setup.osascript = asker(copy.kind);
    UpdateInstaller installer(settings, setup);
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Restarting));
    QCOMPARE(quit.count(), 1);
    QVERIFY(!QFileInfo::exists(temp->filePath(QStringLiteral("tools/prompt"))));
    // Nothing moves while Khandaq runs.
    QTest::qWait(500);
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq")), QByteArray("old"));
    QVERIFY(QFile::remove(copy.own + QLatin1Char('/') + profile + QStringLiteral(".lock")));
    khandaq->kill();
    QVERIFY(khandaq->waitForFinished(10000));
    QVERIFY(QTest::qWaitFor([this] { return QFileInfo::exists(record); }, 30000));
    QCOMPARE(QString::fromUtf8(read(record)), copy.root);
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq")), QByteArray("new"));
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq.ini")), QByteArray("[Advanced]\nmakeToxPortable=true\n"));
    QCOMPARE(read(copy.own + QLatin1Char('/') + profile + QStringLiteral(".tox")), QByteArray("the key"));
    QCOMPARE(read(copy.own + QLatin1Char('/') + profile + QStringLiteral(".db")), QByteArray("the history"));
    QCOMPARE(read(copy.own + QStringLiteral("/avatars/friend.png")), QByteArray("a photo"));
    // The old bundle, marked, holds nothing of the person's: the next start removes it.
    const QStringList left = UpdatePlatform::leftovers(copy.kind, copy.root);
    QCOMPARE(left.size(), 1);
    QCOMPARE(QDir(left.first() + QStringLiteral("/Contents/MacOS")).entryList(QDir::Files | QDir::Dirs | QDir::NoDotAndDotDot | QDir::Hidden),
             QStringList{QStringLiteral("khandaq")});
#else
    QSKIP("ditto unpacks the bundle on macOS only");
#endif
}

void TestUpdateSwap::swapsAPortableLinuxFolder()
{
#if defined(Q_OS_UNIX)
    const Copy copy = make(UpdatePlatform::Kind::LinuxPortable, true);
    QVERIFY(copy.entry.size > 0);
    UpdateInstaller::Setup setup = setupFor(copy, true);
    setup.pkexec = asker(copy.kind);
    UpdateInstaller installer(settings, setup);
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Restarting));
    QCOMPARE(quit.count(), 1);
    QVERIFY(!QFileInfo::exists(temp->filePath(QStringLiteral("tools/program"))));
    khandaq->kill();
    QVERIFY(khandaq->waitForFinished(10000));
    // The new launcher started, in the folder of the copy.
    QVERIFY(QTest::qWaitFor([this] { return QFileInfo::exists(record); }, 30000));
    QCOMPARE(read(record), QByteArray("new"));
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq.bin")), QByteArray("new"));
    QCOMPARE(read(copy.own + QStringLiteral("/lib/libkhandaq.so")), QByteArray("new"));
    QCOMPARE(read(copy.own + QLatin1Char('/') + profile + QStringLiteral(".tox")), QByteArray("the key"));
    QCOMPARE(read(copy.own + QStringLiteral("/avatars/friend.png")), QByteArray("a photo"));
    QCOMPARE(UpdatePlatform::leftovers(copy.kind, copy.root).size(), 1);
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdateSwap::asksTheSystemForACopyThatIsNotThePersons()
{
#if defined(Q_OS_UNIX)
    if (::geteuid() == 0) {
        QSKIP("Root may write in any folder: no copy is another's to it");
    }
    QList<UpdatePlatform::Kind> kinds{UpdatePlatform::Kind::LinuxPortable};
#if defined(Q_OS_MACOS)
    kinds.prepend(UpdatePlatform::Kind::MacZip);
#endif
    for (const UpdatePlatform::Kind kind : kinds) {
        cleanup();
        init();
        const bool mac = kind == UpdatePlatform::Kind::MacZip;
        const Copy copy = make(kind, true);
        QVERIFY(copy.entry.size > 0);
        UpdateInstaller::Setup setup = setupFor(copy, true);
        (mac ? setup.osascript : setup.pkexec) = asker(kind);
        // The folder of the copy is not the person's to write in, as /Applications is not a
        // standard user's.
        QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
        qputenv("KHQ_TEST_PARENT", parent.toUtf8());
        UpdateInstaller installer(settings, setup);
        QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
        installer.install(copy.entry);
        QVERIFY(reaches(installer, UpdateInstaller::Stage::Restarting));
        QCOMPARE(quit.count(), 1);
        if (mac) {
            // The question names Khandaq and the version, in the words of the interface.
            QCOMPARE(read(temp->filePath(QStringLiteral("tools/prompt"))),
                     QByteArray("Khandaq wants to update to version 0.3.0."));
        } else {
            QCOMPARE(read(temp->filePath(QStringLiteral("tools/program"))), QByteArray("/bin/sh"));
        }
        // Unpacked by "root" beside the copy; nothing moves while Khandaq runs.
        QTest::qWait(500);
        QCOMPARE(read(copy.own + (mac ? QStringLiteral("/khandaq") : QStringLiteral("/khandaq.bin"))),
                 QByteArray("old"));
        QVERIFY(!QFileInfo::exists(record));
        khandaq->kill();
        QVERIFY(khandaq->waitForFinished(10000));
        QVERIFY(QTest::qWaitFor([this] { return QFileInfo::exists(record); }, 30000));
        QCOMPARE(read(record), mac ? copy.root.toUtf8() : QByteArray("new"));
        QCOMPARE(read(copy.own + (mac ? QStringLiteral("/khandaq") : QStringLiteral("/khandaq.bin"))),
                 QByteArray("new"));
        QCOMPARE(read(copy.own + QLatin1Char('/') + profile + QStringLiteral(".tox")), QByteArray("the key"));
        QCOMPARE(read(copy.own + QLatin1Char('/') + profile + QStringLiteral(".db")), QByteArray("the history"));
        QCOMPARE(read(copy.own + QStringLiteral("/avatars/friend.png")), QByteArray("a photo"));
        // Root leaves nothing beside the copy for the person to clean up.
        QCOMPARE(QDir(parent).entryList(QDir::AllEntries | QDir::Hidden | QDir::NoDotAndDotDot),
                 QStringList{QFileInfo(copy.root).fileName()});
    }
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdateSwap::aNoLeavesEverythingAsItWas()
{
#if defined(Q_OS_UNIX)
    if (::geteuid() == 0) {
        QSKIP("Root may write in any folder: no copy is another's to it");
    }
    const Copy copy = make(UpdatePlatform::Kind::LinuxPortable, true);
    UpdateInstaller::Setup setup = setupFor(copy, true);
    setup.pkexec = asker(copy.kind);
    QVERIFY(write(temp->filePath(QStringLiteral("tools/decline")), ""));
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    qputenv("KHQ_TEST_PARENT", parent.toUtf8());
    UpdateInstaller installer(settings, setup);
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Failed));
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::Declined);
    QCOMPARE(quit.count(), 0);
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    QCOMPARE(QDir(parent).entryList(QDir::AllEntries | QDir::Hidden | QDir::NoDotAndDotDot),
             QStringList{QStringLiteral("khandaq")});
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq.bin")), QByteArray("old"));
    // The verified download stays: Update again asks again, and a yes goes on.
    QVERIFY(QFileInfo::exists(copy.archive));
    QVERIFY(QFile::remove(temp->filePath(QStringLiteral("tools/decline"))));
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Restarting));
    QCOMPARE(quit.count(), 1);
#if defined(Q_OS_MACOS)
    // The same on macOS: osascript's answer to Cancel.
    cleanup();
    init();
    const Copy bundle = make(UpdatePlatform::Kind::MacZip, false);
    UpdateInstaller::Setup macSetup = setupFor(bundle, false);
    macSetup.osascript = asker(bundle.kind);
    QVERIFY(write(temp->filePath(QStringLiteral("tools/decline")), ""));
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    qputenv("KHQ_TEST_PARENT", parent.toUtf8());
    UpdateInstaller macInstaller(settings, macSetup);
    macInstaller.install(bundle.entry);
    QVERIFY(reaches(macInstaller, UpdateInstaller::Stage::Failed));
    QCOMPARE(macInstaller.failure(), UpdateInstaller::Failure::Declined);
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    QCOMPARE(QDir(parent).entryList(QDir::AllEntries | QDir::Hidden | QDir::NoDotAndDotDot),
             QStringList{QStringLiteral("Khandaq Desktop.app")});
#endif
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdateSwap::rootRefusesAnArchiveChangedAfterTheCheck()
{
#if defined(Q_OS_UNIX)
    if (::geteuid() == 0) {
        QSKIP("Root may write in any folder: no copy is another's to it");
    }
    const Copy copy = make(UpdatePlatform::Kind::LinuxPortable, true);
    UpdateInstaller::Setup setup = setupFor(copy, true);
    setup.pkexec = asker(copy.kind);
    // Another process of the person's changes the download while the system asks.
    QVERIFY(write(temp->filePath(QStringLiteral("tools/tamper")), ""));
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    qputenv("KHQ_TEST_PARENT", parent.toUtf8());
    qputenv("KHQ_TEST_ARCHIVE", copy.archive.toUtf8());
    UpdateInstaller installer(settings, setup);
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Failed));
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::Integrity);
    QCOMPARE(quit.count(), 0);
    QVERIFY(!QFileInfo::exists(copy.archive));
    QCOMPARE(QDir(parent).entryList(QDir::AllEntries | QDir::Hidden | QDir::NoDotAndDotDot),
             QStringList{QStringLiteral("khandaq")});
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq.bin")), QByteArray("old"));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdateSwap::leavesTheFileWhenTheSystemCannotAsk()
{
#if defined(Q_OS_UNIX)
    if (::geteuid() == 0) {
        QSKIP("Root may write in any folder: no copy is another's to it");
    }
    const Copy copy = make(UpdatePlatform::Kind::LinuxPortable, true);
    UpdateInstaller::Setup setup = setupFor(copy, true);
    // No pkexec on this system.
    setup.pkexec = temp->filePath(QStringLiteral("nowhere/pkexec"));
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    UpdateInstaller installer(settings, setup);
    installer.install(copy.entry);
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Manual));
    QCOMPARE(installer.file(), copy.archive);
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    QCOMPARE(read(copy.own + QStringLiteral("/khandaq.bin")), QByteArray("old"));
    // pkexec there but with no way to ask (127): the same.
    const QString tools = temp->filePath(QStringLiteral("answers"));
    QVERIFY(write(tools + QStringLiteral("/pkexec"), "#!/bin/sh\nexit 127\n", true));
    setup.pkexec = tools + QStringLiteral("/pkexec");
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    UpdateInstaller again(settings, setup);
    again.install(copy.entry);
    QVERIFY(reaches(again, UpdateInstaller::Stage::Manual));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdateSwap::asksOnlyOnceNothingIsBusy()
{
#if defined(Q_OS_UNIX)
    if (::geteuid() == 0) {
        QSKIP("Root may write in any folder: no copy is another's to it");
    }
    const Copy copy = make(UpdatePlatform::Kind::LinuxPortable, true);
    UpdateInstaller::Setup setup = setupFor(copy, true);
    setup.pkexec = asker(copy.kind);
    auto busy = std::make_shared<bool>(true);
    setup.busy = [busy] { return *busy; };
    QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
    qputenv("KHQ_TEST_PARENT", parent.toUtf8());
    UpdateInstaller installer(settings, setup);
    installer.install(copy.entry);
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    QTest::qWait(300);
    // A call: the system has not asked yet.
    QVERIFY(!QFileInfo::exists(temp->filePath(QStringLiteral("tools/program"))));
    *busy = false;
    installer.resume();
    QVERIFY(reaches(installer, UpdateInstaller::Stage::Restarting));
    QCOMPARE(read(temp->filePath(QStringLiteral("tools/program"))), QByteArray("/bin/sh"));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

QTEST_GUILESS_MAIN(TestUpdateSwap)
#include "updateswap_test.moc"
