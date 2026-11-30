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

#include "src/core/corefile.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"
#include "src/platform/traynotify.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/tool/messageboxmanager.h"

#include <QApplication>
#include <QDesktopServices>
#include <QDir>
#include <QFileInfo>
#include <QImage>
#include <QLabel>
#include <QMessageBox>
#include <QTemporaryDir>
#include <QTextBlock>
#include <QTextDocument>
#include <QTimer>
#include <QUrl>
#include <QtTest/QtTest>

#include <memory>

namespace {
/** The picture a name of markup points at: big, so a label that loads it grows with it. */
constexpr int probeWidth = 300;
constexpr int probeHeight = 200;

/** Whether a rich text document holds an image, a link or a font size of its own. */
bool hasMarkup(const QString& html)
{
    QTextDocument document;
    document.setHtml(html);
    for (QTextBlock block = document.begin(); block.isValid(); block = block.next()) {
        for (auto it = block.begin(); !it.atEnd(); ++it) {
            const QTextCharFormat format = it.fragment().charFormat();
            if (format.isImageFormat() || format.isAnchor() || format.hasProperty(QTextFormat::FontSizeAdjustment)) {
                return true;
            }
        }
    }
    return false;
}

/** Opens nothing: QDesktopServices::openUrl comes here for file: URLs while a test runs. */
class FileOpener : public QObject
{
    Q_OBJECT
public:
    QList<QUrl> opened;

public slots:
    void open(const QUrl& url)
    {
        opened.append(url);
    }
};
} // namespace

/**
 * KHANDAQ (names, 30.11.2026): what the views make of a name, a group name or a file name another
 * person chose (docs/NAMES.md §6, §8): text, never markup, in its own direction inside a sentence,
 * on one line. The findings of the audit of stage 1 on the desktop, one by one.
 */
class TestNamesDisplay : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanupTestCase();
    void aMemberTooltipIsText();
    void aCroppingLabelShowsText();
    void aMessageBoxShowsText();
    void aLinuxNotificationBodyIsEscaped();
    void anExecutableIsNamedAsItShows();
    void anInvisibleCharacterHidesNoExtension();
    void anIncomingFileIsNamedAsItShows();
    void aNameInASentenceKeepsItsOrder();
    void aPercentInANameStaysInIt();

private:
    QTemporaryDir folder;
    QString probe;
    FileOpener opener;
};

void TestNamesDisplay::initTestCase()
{
    QVERIFY(folder.isValid());
    probe = folder.filePath(QStringLiteral("probe.png"));
    QImage picture(probeWidth, probeHeight, QImage::Format_RGB32);
    picture.fill(Qt::red);
    QVERIFY(picture.save(probe));
    // Nothing the tests do may open a file on this computer.
    QDesktopServices::setUrlHandler(QStringLiteral("file"), &opener, "open");
}

void TestNamesDisplay::cleanupTestCase()
{
    QDesktopServices::unsetUrlHandler(QStringLiteral("file"));
}

/** Audit D-1: the tooltip of a member's tile in the strip of a group (AirGetNowBand). */
void TestNamesDisplay::aMemberTooltipIsText()
{
    const QStringList names{QStringLiteral("<img src=\"file://%1\">").arg(probe),
                            QStringLiteral("<a href=\"https://evil.example/login\">Khandaq Support</a>"),
                            QStringLiteral("<font size=7 color=red>SUPPORT</font>")};
    QWidget host;
    auto* const band = new AirGetNowBand(&host);
    QVector<Air::GroupMember> members;
    for (int index = 0; index < names.size(); ++index) {
        Air::GroupMember member;
        member.peerId = static_cast<quint32>(index + 1);
        member.name = names.at(index);
        member.online = true;
        member.publicKey = QString::number(index + 1).repeated(64);
        members.append(member);
    }
    band->setMembers(members);
    const QList<AirTile*> tiles = band->findChildren<AirTile*>();
    QCOMPARE(tiles.size(), names.size());
    for (int index = 0; index < names.size(); ++index) {
        const QString tip = tiles.at(index)->toolTip();
        // A tooltip is shown by a label that guesses its format (QTipLabel, Qt::AutoText).
        QLabel shown;
        shown.setText(tip);
        QTextDocument document;
        document.setHtml(tip);
        QVERIFY2(document.toPlainText() == names.at(index), qPrintable(names.at(index)));
        QVERIFY2(!hasMarkup(tip), qPrintable(names.at(index)));
        QVERIFY2(shown.sizeHint().height() < probeHeight / 2, qPrintable(names.at(index)));
    }
}

/** NAMES.md §6.1: a cropping label shows a name as it is written (the rows of the list, the header). */
void TestNamesDisplay::aCroppingLabelShowsText()
{
    CroppingLabel label;
    QCOMPARE(label.textFormat(), Qt::PlainText);
    label.resize(600, 40);
    label.setText(QStringLiteral("<b>Admin</b>"));
    QCOMPARE(label.text(), QStringLiteral("<b>Admin</b>"));
    CroppingLabel big;
    big.resize(600, 40);
    big.setText(QStringLiteral("<font size=7>SUPPORT</font>"));
    CroppingLabel plain;
    plain.resize(600, 40);
    plain.setText(QStringLiteral("SUPPORT"));
    // sizeHint is public on QWidget only; through it, the label's own is called.
    const QWidget& bigWidget = big;
    const QWidget& plainWidget = plain;
    QCOMPARE(bigWidget.sizeHint().height(), plainWidget.sizeHint().height());
}

/** Audit, Low: a message box of the start (no window yet) guessed rich text ("Remove history of %1"). */
void TestNamesDisplay::aMessageBoxShowsText()
{
    MessageBoxManager manager(nullptr);
    Qt::TextFormat format = Qt::AutoText;
    QString text;
    QTimer::singleShot(0, this, [&format, &text] {
        auto* const box = qobject_cast<QMessageBox*>(QApplication::activeModalWidget());
        QVERIFY(box);
        format = box->textFormat();
        text = box->text();
        box->reject();
    });
    const QString name = QStringLiteral("<img src=\"file://%1\">").arg(probe);
    QVERIFY(!manager.askQuestion(QStringLiteral("Confirmation"), name));
    QCOMPARE(format, Qt::PlainText);
    QCOMPARE(text, name);
}

/** Audit D-2: the body of a notification on Linux goes to a service that reads markup. */
void TestNamesDisplay::aLinuxNotificationBodyIsEscaped()
{
    const QString body =
        QStringLiteral("<a href=\"https://evil.example\">Support</a>: <img src=\"file:///etc/x\"> & more");
    const QString sent = TrayNotify::markupSafeBody(body);
    QVERIFY(!sent.contains(QLatin1Char('<')));
    QVERIFY(!sent.contains(QLatin1Char('>')));
    QTextDocument document;
    document.setHtml(sent);
    QCOMPARE(document.toPlainText(), body);
    QVERIFY(!hasMarkup(sent));
}

/** Audit X-1: the warning before an executable opens names it as it shows, in its own order. */
void TestNamesDisplay::anExecutableIsNamedAsItShows()
{
    QWidget window;
    window.resize(800, 600);
    auto* const manager = new MessageBoxManager(&window);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    const QString raw = QStringLiteral("invoice") + QChar(0x202E) + QStringLiteral("fdp.exe");
    manager->confirmExecutableOpen(QFileInfo(folder.filePath(raw)));
    auto* const dialog = window.findChild<AirDialog*>();
    QVERIFY(dialog);
    QStringList words;
    for (const QLabel* label : dialog->findChildren<QLabel*>()) {
        words.append(label->text());
    }
    const QString said = words.join(QLatin1Char('\n'));
    QVERIFY(!said.contains(QChar(0x202E)));
    QVERIFY2(said.contains(Names::isolate(QStringLiteral("invoicefdp.exe"))), qPrintable(said));
    QVERIFY(opener.opened.isEmpty());
    delete dialog;
}

/** NAMES.md §8: the extension the warning looks at is the one the name shows. */
void TestNamesDisplay::anInvisibleCharacterHidesNoExtension()
{
    QWidget window;
    window.resize(800, 600);
    auto* const manager = new MessageBoxManager(&window);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    const QString raw = QStringLiteral("report.exe") + QChar(0x2060);
    manager->confirmExecutableOpen(QFileInfo(folder.filePath(raw)));
    QVERIFY(window.findChild<AirDialog*>());
    QVERIFY(opener.opened.isEmpty());
}

/** Audit X-1 and NAMES.md §8: a file that comes is named display-safe on every system. */
void TestNamesDisplay::anIncomingFileIsNamedAsItShows()
{
    const QByteArray rlo("invoice\xE2\x80\xAE" "fdp.exe");
    QCOMPARE(CoreFile::incomingFileName(rlo), QStringLiteral("invoicefdp.exe"));
    QCOMPARE(CoreFile::incomingFileName(QByteArray("plan\nB.pdf")), QStringLiteral("plan B.pdf"));
    QCOMPARE(CoreFile::incomingFileName(QByteArray("Nul\0x.txt", 9)), QStringLiteral("Nulx.txt"));
    QCOMPARE(CoreFile::incomingFileName(QByteArray("report.pdf")), QStringLiteral("report.pdf"));
    // Its kind follows the name it shows.
    QCOMPARE(Air::fileKindOf(CoreFile::incomingFileName(QByteArray("cat.jpg\xE2\x80\x8B"))),
             Air::FileKind::Photo);
}

/** Audit X-1: a name in a sentence keeps the words after it in their order (NAMES.md §6.2). */
void TestNamesDisplay::aNameInASentenceKeepsItsOrder()
{
    const QString eve = QStringLiteral("Eve") + QChar(0x202E);
    const QString row = AirStrings::groupRowWords(QStringLiteral("hello"), eve, QString(64, QLatin1Char('A')));
    QVERIFY2(row.startsWith(Names::isolate(Names::keptName(eve, QString(64, QLatin1Char('A')),
                                                             Names::Role::Member))),
             qPrintable(row));
    QVERIFY(row.endsWith(QStringLiteral(": hello")));
    QVERIFY(AirStrings::memberActionTitle(Air::MemberAction::Remove, QStringLiteral("Eve"))
                .contains(Names::isolate(QStringLiteral("Eve"))));
    QVERIFY(AirStrings::fileWords(QStringLiteral("plan.pdf")).contains(Names::isolate(QStringLiteral("plan.pdf"))));
}

/** Audit, Low: a chained .arg() put the next value into a "%1" of a name. */
void TestNamesDisplay::aPercentInANameStaysInIt()
{
    const QString name = QStringLiteral("a%1b.txt");
    QDir dir(folder.path());
    const QString first = dir.filePath(name);
    const QString path = Air::freeFilePath(folder.path(), name, [first](const QString& candidate) {
        return candidate == first;
    });
    QCOMPARE(QFileInfo(path).fileName(), QStringLiteral("a%1b (1).txt"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestNamesDisplay test;
    return QTest::qExec(&test, argc, argv);
}

#include "namesdisplay_test.moc"
