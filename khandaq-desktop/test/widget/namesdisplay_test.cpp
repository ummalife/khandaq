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
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"
#include "src/platform/traynotify.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/tool/messageboxmanager.h"
#include "src/widget/translator.h"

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
#include <QTextLayout>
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
    void aCroppingLabelShowsText();
    void aMessageBoxShowsText();
    void aLinuxNotificationBodyIsEscaped();
    void anExecutableIsNamedAsItShows();
    void anInvisibleCharacterHidesNoExtension();
    void anIncomingFileIsNamedAsItShows();
    void aNameInASentenceKeepsItsOrder();
    void aPercentInANameStaysInIt();
    void aNameInOurWordsIsIsolatedInEveryLanguage();
    void theMarkOfAKeyStaysAsWrittenInALabelWrittenRightToLeft();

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

/**
 * UX-1 (task 13, the places of the audit): a name, or a quote, inside our words stands between FSI
 * and PDI wherever the desktop puts it, in every language of the app (NAMES.md §6.2): the title of
 * the bar of a reply, the words of a reaction, and what a screen reader says of an invitation, a
 * request from a member of a group, a row of the list, a hit of the search, an entry, a member and
 * a private message of a group. An Arabic name in an English and a Russian interface, a Latin one
 * in an Arabic interface.
 */
void TestNamesDisplay::aNameInOurWordsIsIsolatedInEveryLanguage()
{
    using AirStrings::Text;
    struct Case
    {
        QString language;
        QString name;
        QString group;
    };
    const QString arabic = QStringLiteral("بلال رحمن");
    const QString arabicGroup = QStringLiteral("حلقة دراسية");
    const QString latin = QStringLiteral("Bilal Rahman");
    const QString latinGroup = QStringLiteral("Study circle");
    const QString key(64, QLatin1Char('A'));
    for (const Case& one : {Case{QStringLiteral("en"), arabic, arabicGroup},
                            Case{QStringLiteral("ru"), arabic, arabicGroup},
                            Case{QStringLiteral("ar"), latin, latinGroup}}) {
        Translator::translate(one.language);
        const QString name = one.name;
        const QString isolated = Names::isolate(name);
        // The value is there, and wherever it is, it stands between the marks.
        const auto kept = [](const QString& words, const QString& value) {
            return words.count(value) > 0 && words.count(value) == words.count(Names::isolate(value));
        };
        const QByteArray where = one.language.toUtf8();
        if (one.language != QLatin1String("en")) {
            // The words are those of the language asked for.
            QVERIFY2(AirStrings::text(Text::SpokenReply) != QStringLiteral("In reply to %1"),
                     where.constData());
        }

        const QString title = AirStrings::replyTitle(name, false);
        QCOMPARE(title, AirStrings::text(Text::SpokenReply).arg(isolated));
        QVERIFY2(kept(AirStrings::spokenQuote(
                          Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, name), QStringLiteral("Hi")),
                      name),
                 where.constData());
        QCOMPARE(AirStrings::reactionWords(QStringLiteral("👍"), Air::MessageEffect::Anchor::Text, name),
                 AirStrings::text(Text::NotifyReactedText).arg(QStringLiteral("👍"), isolated));

        // An invitation names who invites, twice while they are away, and the group.
        const QString invitation = AirStrings::spokenRequest(
            Air::Request::invitation(QStringLiteral("ab12"), key, one.group, name, false,
                                     QStringLiteral("11:52"), 1000));
        QVERIFY2(kept(invitation, name) && invitation.count(isolated) == 2, qPrintable(invitation));
        QVERIFY2(kept(invitation, one.group), qPrintable(invitation));
        const QString offer = AirStrings::spokenRequest(
            Air::Request::fromMember(key, name, one.group, QStringLiteral("12:06"), 3000));
        QVERIFY2(kept(offer, name) && kept(offer, one.group), qPrintable(offer));
        QVERIFY2(offer.contains(AirStrings::text(Text::GroupContactFrom).arg(Names::isolate(one.group))),
                 qPrintable(offer));

        Air::Entry row;
        row.title = name;
        row.preview = QStringLiteral("See you");
        QVERIFY2(AirStrings::spokenRow(row).startsWith(isolated), qPrintable(AirStrings::spokenRow(row)));
        Air::MessageHit hit;
        hit.title = name;
        hit.snippet = QStringLiteral("See you");
        QVERIFY2(AirStrings::spokenMessageHit(hit).startsWith(isolated), where.constData());
        QVERIFY2(AirStrings::spokenEntry(name, QStringLiteral("12:07"), QStringLiteral("See you"),
                                         Air::EntryStatus::None, false)
                     .startsWith(isolated + QStringLiteral(", ")),
                 where.constData());

        QWidget host;
        QVector<Air::GroupMember> members;
        for (const QString& who : {name, one.group}) {
            Air::GroupMember member;
            member.peerId = static_cast<quint32>(members.size() + 1);
            member.name = who;
            member.online = true;
            member.publicKey = QString::number(members.size() + 1).repeated(64);
            members.append(member);
        }

        AirMemberRow member(members.first(), true, &host);
        QVERIFY2(member.accessibleName().startsWith(isolated + QStringLiteral(", "))
                     || member.accessibleName().startsWith(isolated + QStringLiteral("، ")),
                 qPrintable(member.accessibleName()));
        QVERIFY2(kept(member.accessibleName(), name), qPrintable(member.accessibleName()));

        AirPrivateThread thread(&host);
        thread.showMember(name, key);
        Air::LocalStore::PrivateLine line;
        line.peerKey = key;
        line.text = QStringLiteral("See you");
        line.date = 1764600000000;
        thread.setLines({line});
        QStringList said;
        for (const QWidget* const widget : thread.findChildren<QWidget*>()) {
            if (widget->accessibleDescription() == line.text) {
                said.append(widget->accessibleName());
            }
        }
        QCOMPARE(said.size(), 1);
        QVERIFY2(kept(said.first(), name), qPrintable(said.first()));
    }
    Translator::translate(QStringLiteral("en"));
}

namespace {
/** Where the line draws the character at index of text, laid out right to left, from its left. */
qreal drawnAt(const QString& text, int index)
{
    QTextLayout layout(text, QApplication::font());
    QTextOption option;
    option.setTextDirection(Qt::RightToLeft);
    layout.setTextOption(option);
    layout.beginLayout();
    QTextLine line = layout.createLine();
    line.setLineWidth(1000);
    layout.endLayout();
    return line.cursorToX(index);
}
} // namespace

/**
 * KHANDAQ (task 25, batch 0): the label of a member or a contact with no name, and a name with the
 * mark of its key, read "#A1B2C3" at their end when written right to left, not "A1B2C3#": on the
 * screen the mark stands between FSI and PDI (Names::shownKeyMark). What the label is on the wire,
 * and in the vectors of the names, does not change.
 */
void TestNamesDisplay::theMarkOfAKeyStaysAsWrittenInALabelWrittenRightToLeft()
{
    const QString fsi(QChar(0x2068));
    const QString pdi(QChar(0x2069));
    const QString member = QStringLiteral("عضو #A1B2C3");
    const QString named = QStringLiteral("أمينة #A1B2C3");
    const QString persian = QStringLiteral("عضو #00FF9A");
    const QString mark = fsi + QStringLiteral("#A1B2C3") + pdi;
    QCOMPARE(Names::shownKeyMark(member), QStringLiteral("عضو ") + mark);
    QCOMPARE(Names::shownKeyMark(named), QStringLiteral("أمينة ") + mark);
    QCOMPARE(Names::shownKeyMark(persian),
             QStringLiteral("عضو ") + fsi + QStringLiteral("#00FF9A") + pdi);
    // Shown once is shown: nothing more is put in.
    QCOMPARE(Names::shownKeyMark(Names::shownKeyMark(member)), Names::shownKeyMark(member));
    // A label written left to right, and words with no mark of a key, stay as they are.
    for (const QString& same :
         {QStringLiteral("Member #A1B2C3"), QStringLiteral("Amina #A1B2C3"), QStringLiteral("عضو"),
          QStringLiteral("عضو #A1B2"), QStringLiteral("عضو #a1b2c3"), QStringLiteral("عضو#A1B2C3"),
          QStringLiteral("#A1B2C3"), QString()}) {
        QCOMPARE(Names::shownKeyMark(same), same);
    }
    // The label as fallbackLabel writes it is what the wire and the vectors keep.
    const QString key(64, QLatin1Char('A'));
    QVERIFY(!Names::fallbackLabel(key, Names::Role::Member).contains(fsi));

    // Drawn right to left: the sign of the mark stands before its digits, to their left, as in
    // "#A1B2C3"; without the marks the line puts it after them.
    const int sign = member.indexOf(QLatin1Char('#'));
    QVERIFY2(drawnAt(member, sign) > drawnAt(member, sign + 1), "the plain label is not turned");
    const QString shown = Names::shownKeyMark(member);
    const int shownSign = shown.indexOf(QLatin1Char('#'));
    QVERIFY2(drawnAt(shown, shownSign) < drawnAt(shown, shownSign + 1),
             "the sign of the mark is not before its digits");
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
