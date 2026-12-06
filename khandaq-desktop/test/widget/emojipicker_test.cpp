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

// KHANDAQ (task 27, docs/DESIGN-emoji.md): what the picker of the field and the menu of a message offer,
// against the classes of tools/emoji/emoji_vectors.json, with Hide emoji of living beings off and on;
// and their pictures in the folder KHANDAQ_EMOJI_SHOTS names. Written against what the desktop had
// before the rules too, so that it runs on the old code.

#include "src/model/air/airmessagemarks.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/emoticonswidget.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QDir>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPointer>
#include <QPushButton>
#include <QApplication>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#ifndef KHANDAQ_EMOJI_VECTORS
#error "KHANDAQ_EMOJI_VECTORS names tools/emoji/emoji_vectors.json (cmake/Testing.cmake)"
#endif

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
} // namespace

class TestEmojiPicker : public QObject
{
    Q_OBJECT
public:
    explicit TestEmojiPicker(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void thePickerOffersNoRemovedEmoji();
    void thePickerOffersNoLivingBeingWhileTheSettingIsOn();
    void theMenuOfAMessageOffersTheQuickReactionsOfTheRules();
    void pictures();

private:
    /** The emoji the picker of the field offers, with the setting as given. */
    QStringList offered(bool hiding);
    /** The class of the emoji in the vectors, in any spelling: the rules read one without U+FE0F. */
    QString kind(const QString& emoji) const;

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<SmileyPack> smileys;
    Style style;
    QHash<QString, QString> kinds;
};

void TestEmojiPicker::initTestCase()
{
    QFile file(QStringLiteral(KHANDAQ_EMOJI_VECTORS));
    if (!file.exists()) {
        QSKIP("tools/emoji is not in this checkout");
    }
    // A Settings reads and writes the settings of the Khandaq of this computer: the test runs only
    // when they lie in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonObject classes =
        QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("classes")).toObject();
    for (auto kind = classes.constBegin(); kind != classes.constEnd(); ++kind) {
        for (const QJsonValue& item : kind.value().toArray()) {
            kinds.insert(item.toString(), kind.key());
        }
    }
    QVERIFY(kinds.size() > 4000);
    settings.reset(new Settings(messages));
    settings->setSmileyPack(QStringLiteral(":/smileys/emojione/emoticons.xml"));
    smileys.reset(new SmileyPack(*settings));
    QCOMPARE(smileys->getEmoticons().size(), 832);
}

void TestEmojiPicker::cleanupTestCase()
{
    if (settings) {
        settings->setHideLivingEmoji(false);
    }
    smileys.reset();
    settings.reset();
}

QStringList TestEmojiPicker::offered(bool hiding)
{
    settings->setHideLivingEmoji(hiding);
    EmoticonsWidget picker(*smileys, *settings, style);
    QStringList out;
    for (const QPushButton* const button : picker.findChildren<QPushButton*>()) {
        const QString sequence = button->property("sequence").toString();
        if (!sequence.isEmpty()) {
            out.append(sequence);
        }
    }
    return out;
}

QString TestEmojiPicker::kind(const QString& emoji) const
{
    QString bare = emoji;
    bare.remove(QChar(0xFE0F));
    for (const QString& spelling : {emoji, bare, bare + QChar(0xFE0F)}) {
        if (kinds.contains(spelling)) {
            return kinds.value(spelling);
        }
    }
    return QString();
}

void TestEmojiPicker::thePickerOffersNoRemovedEmoji()
{
    const QStringList all = offered(false);
    QVERIFY(all.size() > 700);
    QStringList removed;
    QStringList letters;
    for (const QString& emoji : all) {
        // The pack spells two of its sets in letters first (祝, 秘): no emoji, no class.
        if (kind(emoji).isEmpty()) {
            letters.append(emoji);
        } else if (kind(emoji) == QLatin1String("removed")) {
            removed.append(emoji);
        }
    }
    QVERIFY2(letters.size() <= 2, qPrintable(letters.join(QLatin1Char(' '))));
    QCOMPARE(removed.join(QLatin1Char(' ')), QString());
    QCOMPARE(all.size(), 832 - 50);
}

void TestEmojiPicker::thePickerOffersNoLivingBeingWhileTheSettingIsOn()
{
    const QStringList all = offered(true);
    QStringList hidden;
    for (const QString& emoji : all) {
        if (!kind(emoji).isEmpty() && kind(emoji) != QLatin1String("shown")) {
            hidden.append(emoji);
        }
    }
    QCOMPARE(hidden.join(QLatin1Char(' ')), QString());
    // Hands, hearts and plants stay.
    for (const QString& kept : {QStringLiteral("👍"), QStringLiteral("🙏"), QStringLiteral("🌹"),
                                QStringLiteral("🔥"), QStringLiteral("🌙")}) {
        QVERIFY2(all.contains(kept) || all.contains(kept + QChar(0xFE0F)), qPrintable(kept));
    }
    QCOMPARE(all.size(), 832 - 248);
}

void TestEmojiPicker::theMenuOfAMessageOffersTheQuickReactionsOfTheRules()
{
    const QStringList off = Air::quickReactions(false);
    QCOMPARE(off.size(), 7);
    for (const QString& emoji : off) {
        QVERIFY2(kind(emoji) != QLatin1String("removed"), qPrintable(emoji));
    }
    for (const QString& emoji : Air::quickReactions(true)) {
        QVERIFY2(kind(emoji) == QLatin1String("shown"), qPrintable(emoji));
    }
    QCOMPARE(Air::quickReactions(true).size(), 4);
}

/** The picker and the menu's reactions with the setting off and on, drawn offscreen. */
void TestEmojiPicker::pictures()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_EMOJI_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_EMOJI_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool hiding : {false, true}) {
        const QString name = hiding ? QStringLiteral("on") : QStringLiteral("off");
        settings->setHideLivingEmoji(hiding);
        EmoticonsWidget picker(*smileys, *settings, style);
        picker.resize(picker.sizeHint());
        picker.show();
        QCoreApplication::processEvents();
        const QString pickerPath = QDir(folder).filePath(QStringLiteral("picker-%1.png").arg(name));
        QVERIFY2(picker.grab().save(pickerPath), qPrintable(pickerPath));

        // The menu of a message, as the chat opens it over itself (test_airmessagepopup), grown.
        QWidget host;
        host.resize(640, 480);
        host.show();
        QVERIFY(QTest::qWaitForWindowExposed(&host));
        QPointer<AirMessagePopup> menu = new AirMessagePopup(&host);
        menu->setReactions(Air::quickReactions(hiding), QString(), [](const QString&) {});
        QVector<AirMessagePopup::Action> actions;
        actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Copy"), false,
                                               false, [] {}));
        menu->setActions(actions);
        menu->popup(host.mapToGlobal(QPoint(40, 40)));
        QTest::qWait(800);
        QVERIFY(menu);
        const QString popupPath = QDir(folder).filePath(QStringLiteral("reactions-%1.png").arg(name));
        QVERIFY2(menu->grab().save(popupPath), qPrintable(popupPath));
        delete menu;
    }
    settings->setHideLivingEmoji(false);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // Settings keeps itself in the home folder: the test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestEmojiPicker test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}
#include "emojipicker_test.moc"
