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

// KHANDAQ (task 16, stage 3): the wallpaper of every chat under the log (design/DESIGN.md, "Chat
// backgrounds"): a tile drawn once and repeated, two kept at most; no crossing darker than one
// stroke; the black side plain black; the same layer in Arabic as in English; never moving with the
// lines; the entry drawn as it is written. Part 2: a chat's own wallpaper, a solid colour of each side,
// Reset for this chat, a chat that goes taking its entry, and aurora at the soft share of the ink.

#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwallpaperlayer.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QImage>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPainter>
#include <QScreen>
#include <QScrollBar>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QWindow>
#include <QtMath>
#include <QtTest/QtTest>

#include <algorithm>
#include <memory>
#include <tuple>

namespace {
namespace Spec = AirTokens::Backgrounds;
namespace Wallpaper = Air::Wallpaper;
using AirTokens::Color;
using AirTokens::Side;

ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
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

Message textAt(const QString& content, qint64 timeMs, const QByteArray& wireId)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    message.wireId = wireId;
    return message;
}

Wallpaper::Palette paletteOf(AirTokens::Theme theme, Side side)
{
    Wallpaper::Palette palette = Wallpaper::Palette();
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        palette[static_cast<size_t>(index)] =
            AirTokens::palettes[static_cast<int>(theme)][static_cast<int>(side)][index];
    }
    return palette;
}

Wallpaper::Entry patternEntry(Wallpaper::Pattern pattern, double intensity = Spec::defaultIntensity)
{
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Pattern;
    entry.pattern = pattern;
    entry.intensity = intensity;
    return entry;
}

Wallpaper::Entry gradientEntry(Wallpaper::Gradient gradient)
{
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Gradient;
    entry.gradient = gradient;
    return entry;
}

/** The wallpapers of the tiles, in their order, with their ids. */
QVector<QPair<QString, Wallpaper::Entry>> everyWallpaper()
{
    QVector<QPair<QString, Wallpaper::Entry>> out;
    out.append({QStringLiteral("none"), Wallpaper::Entry()});
    out.append({QStringLiteral("gradient"), gradientEntry(Wallpaper::Gradient::Linear)});
    out.append({QStringLiteral("radial"), gradientEntry(Wallpaper::Gradient::Radial)});
    for (int index = 0; index < Spec::patternCount; ++index) {
        out.append({QLatin1String(Spec::patternIds[index]),
                    patternEntry(static_cast<Wallpaper::Pattern>(index))});
    }
    return out;
}

/** A wallpaper painted alone into a picture of size, at a screen scale. */
QImage painted(const AirWallpaper::Look& look, const QSize& size, qreal ratio)
{
    QImage image(qCeil(size.width() * ratio), qCeil(size.height() * ratio),
                 QImage::Format_ARGB32_Premultiplied);
    image.setDevicePixelRatio(ratio);
    image.fill(Qt::magenta);
    QPainter painter(&image);
    const QRect area(QPoint(0, 0), size);
    AirWallpaper::paint(painter, area, area, look, ratio);
    return image;
}

/**
 * What one stroke over the ground is: a texel of the ink at full opacity laid at the alpha,
 * composed as the painter composes a tile.
 */
QRgb oneStroke(const AirWallpaper::Look& look)
{
    QImage ink(1, 1, QImage::Format_ARGB32_Premultiplied);
    ink.fill(QColor::fromRgb(look.ink));
    QImage image(1, 1, QImage::Format_ARGB32_Premultiplied);
    image.fill(QColor::fromRgb(look.ground));
    QPainter painter(&image);
    painter.setOpacity(look.alpha);
    painter.fillRect(QRect(0, 0, 1, 1), QBrush(ink));
    painter.end();
    return image.pixel(0, 0);
}

bool between(int value, int a, int b)
{
    return value >= std::min(a, b) - 1 && value <= std::max(a, b) + 1;
}

/** The window as its backing store holds it: what the view copied on a scroll included. */
QImage onScreen(QWidget* window)
{
    QScreen* const screen = window->windowHandle() ? window->windowHandle()->screen() : nullptr;
    return screen ? screen->grabWindow(window->winId()).toImage() : QImage();
}
} // namespace

class TestChatWallpaper : public QObject
{
    Q_OBJECT
public:
    explicit TestChatWallpaper(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void aTileIsDrawnOncePerPatternScaleAndScreenScaleTwoKeptAtMost();
    void whereStrokesCrossTheTileIsNoDarkerThanOneStroke();
    void noneAndAGradientOnTheBlackSideArePlainBlack();
    void theWallpaperLayerIsTheSameInArabicAsInEnglish();
    void theWallpaperStaysWhereItIsAsTheLogScrolls();
    void theLogDrawsTheEntryAsItIsWritten();
    void conversationShots();
    void aChatsOwnWallpaperWinsAnotherChatDrawsEveryChats();
    void aChatThatGoesTakesItsWallpaperAClearedHistoryKeepsIt();
    void auroraTakesTheSoftShareOfTheInk();
    void conversationPairShots();

private:
    /** A chat with a person of count messages, theirs and ours by turns, with the plate of a day over it. */
    void open(int count);
    /** Two chats side by side, with the person and with Omar, each with the plate of a day over it. */
    void openPair(int count);
    /** count messages of a chat with from, theirs and ours by turns. */
    void fill(SessionChatLog& chatLog, const ToxPk& from, int count);
    /** The plate of a day over a log, as a chat form stands them, into a column of parent. */
    ChatWidget* column(QWidget* parent, QBoxLayout* into, SessionChatLog& chatLog,
                       AirDayPlate** dayPlate);
    void settle();
    void setWallpaper(const Wallpaper::Entry& entry);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    FriendList friendList;
    GroupList groupList;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<SessionChatLog> otherLog;
    std::unique_ptr<QWidget> host;
    AirDayPlate* plate = nullptr;
    ChatWidget* view = nullptr;
    AirDayPlate* otherPlate = nullptr;
    ChatWidget* otherView = nullptr;
    const ToxPk person = keyOf(0x33);
    const ToxPk omar = keyOf(0x44);
    size_t nextDispatch = 0;
};

void TestChatWallpaper::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        return;
    }
    Q_INIT_RESOURCE(translations);
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    Friend* const amina = friendList.addFriend(0, person, *settings);
    QVERIFY(amina);
    amina->setName(QStringLiteral("Amina"));
    Friend* const other = friendList.addFriend(1, omar, *settings);
    QVERIFY(other);
    other->setName(QStringLiteral("Omar"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatWallpaper::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatWallpaper::cleanup()
{
    view = nullptr;
    plate = nullptr;
    otherView = nullptr;
    otherPlate = nullptr;
    host.reset();
    log.reset();
    otherLog.reset();
    if (settings) {
        settings->setChatWallpaper(Wallpaper::Entry());
        settings->resetChatWallpaperOf(person.toString());
        settings->resetChatWallpaperOf(omar.toString());
        settings->setAppearanceTheme(QStringLiteral("air"));
        settings->setBlackBackground(false);
        settings->setThemeMode(Settings::ThemeMode::Light);
    }
    Translator::translate(QStringLiteral("en"));
}

void TestChatWallpaper::setWallpaper(const Wallpaper::Entry& entry)
{
    settings->setChatWallpaper(entry);
    QCoreApplication::processEvents();
}

void TestChatWallpaper::fill(SessionChatLog& chatLog, const ToxPk& from, int count)
{
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - (count + 10) * 60000LL;
    const QString words[] = {QStringLiteral("Assalamu alaikum! Are we still on for Friday?"),
                             QStringLiteral("Wa alaikum assalam, yes, after the prayer."),
                             QStringLiteral("I will bring the books we talked about, and the tea."),
                             QStringLiteral("Отлично, до встречи."),
                             QStringLiteral("السلام عليكم، نلتقي يوم الجمعة إن شاء الله"),
                             QStringLiteral("See you there.")};
    for (int i = 0; i < count; ++i) {
        const Message message =
            textAt(words[i % 6], start + i * 60000LL, QByteArray::number(i).rightJustified(32, '0'));
        if (i % 2 == 0) {
            chatLog.onMessageReceived(from, message);
        } else {
            const DispatchedMessageId id(nextDispatch++);
            chatLog.onMessageSent(id, message);
            chatLog.onMessageComplete(id);
        }
    }
}

ChatWidget* TestChatWallpaper::column(QWidget* parent, QBoxLayout* into, SessionChatLog& chatLog,
                                      AirDayPlate** dayPlate)
{
    auto* const layout = new QVBoxLayout();
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(0);
    // As a chat form stands them: the plate of the day over the log, one wallpaper under both.
    auto* const over = new AirDayPlate(parent);
    over->setText(QStringLiteral("Friday"));
    auto* const under = new ChatWidget(chatLog, *core, *documents, *smileys, *settings, style,
                                       messages, parent, ChatWidget::Kind::Person);
    under->setWallpaperPlate(over);
    over->setGround([under, over](QPainter& painter, const QRect& rect) {
        under->paintWallpaper(painter, over, rect);
    });
    layout->addWidget(over);
    layout->addWidget(under);
    into->addLayout(layout, 1);
    *dayPlate = over;
    return under;
}

void TestChatWallpaper::open(int count)
{
    view = nullptr;
    plate = nullptr;
    otherView = nullptr;
    otherPlate = nullptr;
    host.reset();
    log.reset(new SessionChatLog(*core, friendList, groupList));
    fill(*log, person, count);
    host.reset(new QWidget());
    auto* const layout = new QHBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(0);
    view = column(host.get(), layout, *log, &plate);
    // KHANDAQ (task 16, stage 3, part 2): the chat's key, as GenericChatForm gives it.
    view->setWallpaperChat(person.toString());
    host->resize(560, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
}

void TestChatWallpaper::openPair(int count)
{
    view = nullptr;
    plate = nullptr;
    otherView = nullptr;
    otherPlate = nullptr;
    host.reset();
    log.reset(new SessionChatLog(*core, friendList, groupList));
    otherLog.reset(new SessionChatLog(*core, friendList, groupList));
    fill(*log, person, count);
    fill(*otherLog, omar, count);
    host.reset(new QWidget());
    host->setAutoFillBackground(true);
    QPalette parting = host->palette();
    parting.setColor(QPalette::Window, Qt::black);
    host->setPalette(parting);
    auto* const layout = new QHBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(8);
    view = column(host.get(), layout, *log, &plate);
    view->setWallpaperChat(person.toString());
    otherView = column(host.get(), layout, *otherLog, &otherPlate);
    otherView->setWallpaperChat(omar.toString());
    host->resize(1128, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
}

void TestChatWallpaper::settle()
{
    QElapsedTimer waited;
    waited.start();
    QRectF lastScene;
    int lastValue = -1;
    int steadyFor = 0;
    while (steadyFor < 3 && waited.elapsed() < 10000) {
        QTest::qWait(50);
        const QRectF scene = view->sceneRect();
        const int value = view->verticalScrollBar()->value();
        steadyFor = scene == lastScene && value == lastValue ? steadyFor + 1 : 0;
        lastScene = scene;
        lastValue = value;
    }
    QVERIFY2(steadyFor >= 3, "The transcript kept laying its lines out");
}

/**
 * design/DESIGN.md, "Performance": one tile bitmap per pattern, scale and screen scale, drawn once
 * and repeated; the current and the previous kept, no more.
 */
void TestChatWallpaper::aTileIsDrawnOncePerPatternScaleAndScreenScaleTwoKeptAtMost()
{
    AirWallpaper::Tiles& tiles = AirWallpaper::Tiles::shared();
    tiles.clear();
    const QRgb ink = qRgb(0x5f, 0x66, 0x76);
    const QImage first = tiles.tile(Wallpaper::Pattern::Khatam, 1.0, 1.0, ink);
    QCOMPARE(first.size(), QSize(48, 48));
    std::ignore = tiles.tile(Wallpaper::Pattern::Khatam, 1.0, 1.0, ink);
    QCOMPARE(tiles.made(), 1);
    QCOMPARE(tiles.tile(Wallpaper::Pattern::Khatam, 1.5, 1.0, ink).size(), QSize(72, 72));
    QCOMPARE(tiles.made(), 2);
    QCOMPARE(tiles.tile(Wallpaper::Pattern::Khatam, 1.0, 2.0, ink).size(), QSize(96, 96));
    QCOMPARE(tiles.made(), 3);
    QCOMPARE(tiles.kept(), 2);
    std::ignore = tiles.tile(Wallpaper::Pattern::Khatam, 1.0, 2.0, ink);
    QCOMPARE(tiles.made(), 3);
    // The first went when the third came.
    std::ignore = tiles.tile(Wallpaper::Pattern::Khatam, 1.0, 1.0, ink);
    QCOMPARE(tiles.made(), 4);
    QCOMPARE(tiles.kept(), 2);
    // Honeycomb's tile is 1.5 by 0.866 units, in whole pixels.
    QCOMPARE(tiles.tile(Wallpaper::Pattern::Honeycomb, 1.0, 2.0, ink).size(), QSize(144, 83));

    // A view paints many times from one tile.
    const AirWallpaper::Look look =
        AirWallpaper::lookOf(patternEntry(Wallpaper::Pattern::Zellij),
                             paletteOf(AirTokens::Theme::Air, Side::Light), false);
    tiles.clear();
    for (int round = 0; round < 5; ++round) {
        std::ignore = painted(look, QSize(300, 200), 2.0);
    }
    QCOMPARE(tiles.made(), 1);
    // The soft ones and the gradients: once per size of their area, at most 1 MB, two kept.
    AirWallpaper::Layers& layers = AirWallpaper::Layers::shared();
    layers.clear();
    const AirWallpaper::Look dunes =
        AirWallpaper::lookOf(patternEntry(Wallpaper::Pattern::Dunes),
                             paletteOf(AirTokens::Theme::Air, Side::Light), false);
    for (int round = 0; round < 3; ++round) {
        std::ignore = painted(dunes, QSize(1600, 1200), 2.0);
    }
    QCOMPARE(layers.made(), 1);
    QImage big = layers.layer(dunes, QSize(1600, 1200), 2.0);
    QVERIFY(big.sizeInBytes() <= 1024 * 1024);
    std::ignore = painted(dunes, QSize(800, 600), 2.0);
    std::ignore = painted(dunes, QSize(400, 300), 2.0);
    QCOMPARE(layers.made(), 3);
    QCOMPARE(layers.kept(), 2);
}

/**
 * The strokes and dots of a tile are drawn once at full opacity, the tile then laid at the ink's alpha: no pixel of
 * any pattern stands darker than one stroke over the ground, where strokes cross or where neighbours meet.
 */
void TestChatWallpaper::whereStrokesCrossTheTileIsNoDarkerThanOneStroke()
{
    for (const Side side : {Side::Light, Side::Dark}) {
        const Wallpaper::Palette palette = paletteOf(AirTokens::Theme::Air, side);
        for (int index = 0; index < Spec::patternCount; ++index) {
            if (Spec::patterns[index].kind != Spec::PatternKind::Tile) {
                continue;
            }
            for (const double scale : {0.75, 1.0, 1.5}) {
                Wallpaper::Entry entry = patternEntry(static_cast<Wallpaper::Pattern>(index), 1.0);
                entry.scale = scale;
                const AirWallpaper::Look look =
                    AirWallpaper::lookOf(entry, palette, side != Side::Light);
                const QImage image = painted(look, QSize(240, 200), 2.0);
                const QRgb ground = look.ground;
                const QRgb stroke = oneStroke(look);
                int strokes = 0;
                for (int y = 0; y < image.height(); ++y) {
                    for (int x = 0; x < image.width(); ++x) {
                        const QRgb pixel = image.pixel(x, y);
                        const bool ok = between(qRed(pixel), qRed(ground), qRed(stroke))
                                        && between(qGreen(pixel), qGreen(ground), qGreen(stroke))
                                        && between(qBlue(pixel), qBlue(ground), qBlue(stroke));
                        if (!ok) {
                            QFAIL(qPrintable(
                                QStringLiteral("%1 at %2: %3,%4 is %5, ground %6, one stroke %7")
                                    .arg(QLatin1String(Spec::patternIds[index]))
                                    .arg(scale)
                                    .arg(x)
                                    .arg(y)
                                    .arg(QColor(pixel).name(), QColor(ground).name(),
                                         QColor(stroke).name())));
                        }
                        strokes += pixel == stroke ? 1 : 0;
                    }
                }
                QVERIFY2(strokes > 0, qPrintable(QStringLiteral("%1 at %2 shows no stroke of %3")
                                                     .arg(QLatin1String(Spec::patternIds[index]))
                                                     .arg(scale)
                                                     .arg(QColor(stroke).name())));
            }
        }
    }
}

/** A ground of lightness 0 has no gradient and no wallpaper of none: the black side stays black, the log too. */
void TestChatWallpaper::noneAndAGradientOnTheBlackSideArePlainBlack()
{
    const Wallpaper::Palette black = paletteOf(AirTokens::Theme::Air, Side::Black);
    for (const Wallpaper::Entry& entry :
         {Wallpaper::Entry(), gradientEntry(Wallpaper::Gradient::Linear),
          gradientEntry(Wallpaper::Gradient::Radial)}) {
        const AirWallpaper::Look look = AirWallpaper::lookOf(entry, black, true);
        QVERIFY(look.plain());
        const QImage image = painted(look, QSize(120, 160), 2.0);
        for (int y = 0; y < image.height(); ++y) {
            for (int x = 0; x < image.width(); ++x) {
                QCOMPARE(image.pixel(x, y), qRgb(0, 0, 0));
            }
        }
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    settings->setThemeMode(Settings::ThemeMode::Dark);
    settings->setBlackBackground(true);
    open(0);
    if (QTest::currentTestFailed()) {
        return;
    }
    plate->show();
    for (const Wallpaper::Gradient gradient :
         {Wallpaper::Gradient::Linear, Wallpaper::Gradient::Radial}) {
        setWallpaper(gradientEntry(gradient));
        QVERIFY(view->wallpaper().plain());
        // The log, and the strip of the plate beside its plate of the day.
        const QImage shownLog = view->grab().toImage();
        for (int y = 0; y < shownLog.height(); y += 2) {
            for (int x = 0; x < shownLog.width(); x += 2) {
                QCOMPARE(QColor(shownLog.pixel(x, y)).name(), QStringLiteral("#000000"));
            }
        }
        const QImage strip =
            plate->grab(QRect(0, 0, plate->plateRect().left() - 1, plate->height())).toImage();
        for (int y = 0; y < strip.height(); ++y) {
            for (int x = 0; x < strip.width(); ++x) {
                QCOMPARE(QColor(strip.pixel(x, y)).name(), QStringLiteral("#000000"));
            }
        }
    }
}

/** A wallpaper never mirrors: the log and its plate draw the same layer in Arabic as in English. */
void TestChatWallpaper::theWallpaperLayerIsTheSameInArabicAsInEnglish()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(0);
    if (QTest::currentTestFailed()) {
        return;
    }
    plate->setText(QString());
    plate->show();
    for (const Wallpaper::Entry& entry :
         {patternEntry(Wallpaper::Pattern::Brand, 1.0), patternEntry(Wallpaper::Pattern::Arcs, 1.0),
          patternEntry(Wallpaper::Pattern::Aurora, 1.0),
          patternEntry(Wallpaper::Pattern::Dunes, 1.0), gradientEntry(Wallpaper::Gradient::Radial)}) {
        setWallpaper(entry);
        host->setLayoutDirection(Qt::LeftToRight);
        QCoreApplication::processEvents();
        const QImage english = host->grab().toImage();
        host->setLayoutDirection(Qt::RightToLeft);
        QCoreApplication::processEvents();
        const QImage arabic = host->grab().toImage();
        QVERIFY2(english == arabic,
                 qPrintable(Wallpaper::toJson(entry).value(QStringLiteral("kind")).toString()));
        // The plate's strip and the log's are one wallpaper: the tile goes on across the seam.
        QVERIFY(!view->wallpaper().plain());
    }
    host->setLayoutDirection(Qt::LeftToRight);
}

/**
 * Under the log and never moving with it: what the window shows beside the bubbles is the same after a scroll, in
 * the picture painted afresh and in what the window holds, where the view copies what it scrolls.
 */
void TestChatWallpaper::theWallpaperStaysWhereItIsAsTheLogScrolls()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    setWallpaper(patternEntry(Wallpaper::Pattern::Lines, 1.0));
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    QScrollBar* const bar = view->verticalScrollBar();
    QVERIFY(bar->maximum() > 300);
    // The edge of the start side, where no bubble reaches.
    const QRect edge(0, plate->isVisible() ? plate->height() : 0, 4, 400);
    const auto edgeOf = [&edge](const QImage& picture) {
        const qreal ratio = picture.devicePixelRatio();
        return picture.copy(QRect(edge.topLeft() * ratio, edge.size() * ratio));
    };
    const QImage painted = edgeOf(host->grab().toImage());
    const QImage held = edgeOf(onScreen(host.get()));
    QVERIFY(!held.isNull());
    for (const int step : {-77, -110, 53}) {
        bar->setValue(bar->value() + step);
        QTest::qWait(60);
        QVERIFY2(edgeOf(host->grab().toImage()) == painted, "the wallpaper moved with the lines");
        QVERIFY2(edgeOf(onScreen(host.get())) == held,
                 "the window kept a copy of the wallpaper moved");
    }
}

/**
 * The log draws the entry as it is written, never fitted (the fit is the screen's), and follows a
 * new choice and a new palette at once.
 */
void TestChatWallpaper::theLogDrawsTheEntryAsItIsWritten()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(4);
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY(view->wallpaper().plain());
    QCOMPARE(view->backgroundBrush().color(), AirStyle::instance().color(Color::ChatGround));
    settings->setAppearanceTheme(QStringLiteral("contrast"));
    Wallpaper::Entry honeycomb = patternEntry(Wallpaper::Pattern::Honeycomb, 1.0);
    honeycomb.brightness = 0.2;
    setWallpaper(honeycomb);
    QVERIFY(view->wallpaper().entry == honeycomb);
    const QRgb chatGround = AirStyle::instance().color(Color::ChatGround).rgb();
    QCOMPARE(view->wallpaper().ground, Wallpaper::groundOf(chatGround, 0.2));
    // Another theme: the same entry over its ground.
    settings->setAppearanceTheme(QStringLiteral("sand"));
    QCOMPARE(view->wallpaper().ground,
             Wallpaper::groundOf(AirStyle::instance().color(Color::ChatGround).rgb(), 0.2));
    // Restore: none again, on chat-ground.
    settings->restoreDefaultAppearance();
    QCoreApplication::processEvents();
    QVERIFY(view->wallpaper().plain());
    QCOMPARE(view->wallpaper().entry.kind, Wallpaper::Kind::None);
}

/**
 * A conversation on each wallpaper, light, dark and black, English and Arabic, at the default
 * settings, drawn into the folder KHANDAQ_WALLPAPER_SHOTS names.
 */
void TestChatWallpaper::conversationShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_WALLPAPER_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_WALLPAPER_SHOTS names no folder for the pictures");
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QVERIFY(QDir().mkpath(folder));
    const QDir into(folder);
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        const bool arabic = QLatin1String(language) == QLatin1String("ar");
        for (const char* const side : {"light", "dark", "black"}) {
            settings->setThemeMode(QLatin1String(side) == QLatin1String("light")
                                       ? Settings::ThemeMode::Light
                                       : Settings::ThemeMode::Dark);
            settings->setBlackBackground(QLatin1String(side) == QLatin1String("black"));
            open(6);
            if (QTest::currentTestFailed()) {
                return;
            }
            host->setLayoutDirection(arabic ? Qt::RightToLeft : Qt::LeftToRight);
            plate->show();
            for (const auto& wallpaper : everyWallpaper()) {
                setWallpaper(wallpaper.second);
                QTest::qWait(20);
                const QString name =
                    QStringLiteral("conv-%1-%2-%3.png")
                        .arg(QLatin1String(language), QLatin1String(side), wallpaper.first);
                QVERIFY2(host->grab().save(into.filePath(name)), qPrintable(name));
            }
        }
    }
}

/**
 * design/DESIGN.md, "A wallpaper for one chat, in detail": the conversation draws its chat's own
 * entry (its key in any case, written in upper case), another chat the wallpaper of every chat; a
 * solid colour shows the colour of the side drawn; Reset for this chat gives the conversation the
 * wallpaper of every chat at once.
 */
void TestChatWallpaper::aChatsOwnWallpaperWinsAnotherChatDrawsEveryChats()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    const Wallpaper::Entry dots = patternEntry(Wallpaper::Pattern::Dots);
    const Wallpaper::Entry zellij = patternEntry(Wallpaper::Pattern::Zellij, 0.8);
    setWallpaper(dots);
    settings->setChatWallpaperOf(person.toString().toLower(), zellij);
    openPair(4);
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY(view->wallpaper().entry == zellij);
    QVERIFY(otherView->wallpaper().entry == dots);
    const QJsonObject chats = QJsonDocument::fromJson(settings->getAppearanceDocument())
                                  .object()
                                  .value(QStringLiteral("chats"))
                                  .toObject();
    QCOMPARE(chats.keys(), QStringList{person.toString().toUpper()});

    // A solid colour of its own: the colour of the side drawn, as written.
    const Wallpaper::Entry solid = Wallpaper::read(QJsonDocument::fromJson(
        R"({"kind":"solid","colour":{"light":"#f4e9dc","dark":"#1e2622"},"brightness":0})").object());
    settings->setChatWallpaperOf(person.toString(), solid);
    QCoreApplication::processEvents();
    QVERIFY(view->wallpaper().entry == solid);
    QCOMPARE(view->wallpaper().ground, qRgb(0xf4, 0xe9, 0xdc));
    QCOMPARE(view->backgroundBrush().color().rgb(), qRgb(0xf4, 0xe9, 0xdc));
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QCoreApplication::processEvents();
    QCOMPARE(view->wallpaper().ground, qRgb(0x1e, 0x26, 0x22));
    QVERIFY(otherView->wallpaper().entry == dots);
    settings->setThemeMode(Settings::ThemeMode::Light);

    // Reset for this chat: at once, the wallpaper of every chat again.
    settings->resetChatWallpaperOf(person.toString());
    QCoreApplication::processEvents();
    QVERIFY(view->wallpaper().entry == dots);
    QVERIFY(!settings->getChatWallpaperOf(person.toString()).chat);
    // {"kind": "none"} of a chat is the plain ground there, whatever every chat has.
    settings->setChatWallpaperOf(omar.toString(), Wallpaper::Entry());
    QCoreApplication::processEvents();
    QVERIFY(otherView->wallpaper().plain());
    QVERIFY(view->wallpaper().entry == dots);
}

/**
 * A chat that goes takes its wallpaper along: a contact removed for good (FriendList::removeFriend,
 * Settings::removeFriendSettings), a group left or deleted (Widget::discardGroup resets its key);
 * a contact taken off a list for a moment (fake) and a cleared history keep it.
 */
void TestChatWallpaper::aChatThatGoesTakesItsWallpaperAClearedHistoryKeepsIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    const Wallpaper::Entry zellij = patternEntry(Wallpaper::Pattern::Zellij, 0.8);
    const Wallpaper::Entry radial = gradientEntry(Wallpaper::Gradient::Radial);
    settings->setChatWallpaperOf(person.toString(), zellij);
    open(4);
    if (QTest::currentTestFailed()) {
        return;
    }
    // Clearing the history keeps it.
    std::ignore = log->clearHistory();
    QVERIFY(settings->getChatWallpaperOf(person.toString()).chat);
    QVERIFY(view->wallpaper().entry == zellij);

    const ToxPk passing = keyOf(0x55);
    const ToxPk leaving = keyOf(0x56);
    std::unique_ptr<Friend> first(friendList.addFriend(5, passing, *settings));
    std::unique_ptr<Friend> second(friendList.addFriend(6, leaving, *settings));
    settings->setChatWallpaperOf(passing.toString(), radial);
    settings->setChatWallpaperOf(leaving.toString(), radial);
    // Both leave the list before anything is checked: the test owns them from here on.
    friendList.removeFriend(passing, *settings, true);
    const bool passingKept = settings->getChatWallpaperOf(passing.toString()).chat;
    QSignalSpy changed(settings.get(), &Settings::chatWallpaperChanged);
    friendList.removeFriend(leaving, *settings, false);
    QVERIFY(passingKept);
    QVERIFY(!settings->getChatWallpaperOf(leaving.toString()).chat);
    QCOMPARE(changed.count(), 1);
    // The other chats keep theirs.
    QVERIFY(settings->getChatWallpaperOf(person.toString()).chat);
    QVERIFY(settings->getChatWallpaperOf(passing.toString()).chat);

    // A group's, under its chat id in any case: every spelling goes.
    const QString group = QStringLiteral("ab12").repeated(16);
    settings->setChatWallpaperOf(group, radial);
    settings->resetChatWallpaperOf(group.toUpper());
    QVERIFY(!settings->getChatWallpaperOf(group).chat);
    settings->resetChatWallpaperOf(passing.toString());
    const QJsonObject document = QJsonDocument::fromJson(settings->getAppearanceDocument()).object();
    QCOMPARE(document.value(QStringLiteral("chats")).toObject().keys(),
             QStringList{person.toString()});
}

/**
 * Aurora's shapes take the soft share of the ink's alpha (half of it, as the waves): in the middle
 * of a shape no other reaches, the colour over the ground at that share and no more.
 */
void TestChatWallpaper::auroraTakesTheSoftShareOfTheInk()
{
    Wallpaper::Pattern aurora = Wallpaper::Pattern::Khatam;
    QVERIFY(Wallpaper::patternOf(QStringLiteral("aurora"), &aurora));
    AirWallpaper::Look look;
    look.entry = patternEntry(aurora, 1.0);
    look.ground = qRgb(255, 255, 255);
    look.own = qRgb(255, 0, 0);
    look.seen = qRgb(0, 0, 255);
    look.ink = qRgb(0, 0, 0);
    look.alpha = Wallpaper::patternAlpha(1.0);
    AirWallpaper::Layers::shared().clear();
    const QSize size(400, 300);
    const QImage image = painted(look, size, 1.0);
    const Spec::PatternSpec& spec = Spec::patterns[static_cast<int>(aurora)];
    int checked = 0;
    for (int index = spec.firstBlob; index < spec.firstBlob + spec.blobCount; ++index) {
        const Spec::Blob& blob = Spec::blobs[index];
        // Only a middle no other shape reaches tells one shape's alpha.
        bool alone = true;
        for (int other = spec.firstBlob; other < spec.firstBlob + spec.blobCount; ++other) {
            const Spec::Blob& shape = Spec::blobs[other];
            const double dx = (blob.x - shape.x) / shape.rx;
            const double dy = (blob.y - shape.y) / shape.ry;
            alone = alone && (other == index || dx * dx + dy * dy >= 1.0);
        }
        if (!alone) {
            continue;
        }
        const QRgb colour = blob.role == Spec::BlobRole::Own ? look.own : look.seen;
        const QRgb want = Air::Derive::composite(
            Wallpaper::withAlpha(colour, look.alpha * Spec::inkAlphaSoft), look.ground);
        const QPoint at(qRound(blob.x * size.width()), qRound(blob.y * size.height()));
        const QRgb got = image.pixel(at);
        QVERIFY2(std::abs(qRed(got) - qRed(want)) <= 2 && std::abs(qGreen(got) - qGreen(want)) <= 2
                     && std::abs(qBlue(got) - qBlue(want)) <= 2,
                 qPrintable(QStringLiteral("shape %1: %2, the soft share gives %3")
                                .arg(index)
                                .arg(QColor(got).name(), QColor(want).name())));
        ++checked;
    }
    QVERIFY(checked >= 2);
}

/**
 * Two conversations side by side, the first with a wallpaper of its own (a pattern, then a solid
 * colour), the second with the wallpaper of every chat; light and dark, English and Arabic; and
 * aurora at its default on Air's light side. Into the folder KHANDAQ_WALLPAPER_SHOTS names.
 */
void TestChatWallpaper::conversationPairShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_WALLPAPER_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_WALLPAPER_SHOTS names no folder for the pictures");
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QVERIFY(QDir().mkpath(folder));
    const QDir into(folder);
    const Wallpaper::Entry solid = Wallpaper::read(QJsonDocument::fromJson(
        R"({"kind":"solid","colour":{"light":"#e7f8f4","dark":"#030e0b"}})").object());
    const std::pair<const char*, Wallpaper::Entry> own[] = {
        {"khatam", patternEntry(Wallpaper::Pattern::Khatam)}, {"solid", solid}};
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        for (const char* const side : {"light", "dark"}) {
            settings->setThemeMode(QLatin1String(side) == QLatin1String("light")
                                       ? Settings::ThemeMode::Light
                                       : Settings::ThemeMode::Dark);
            setWallpaper(patternEntry(Wallpaper::Pattern::Dots));
            for (const auto& chosen : own) {
                settings->setChatWallpaperOf(person.toString(), chosen.second);
                openPair(6);
                if (QTest::currentTestFailed()) {
                    return;
                }
                host->setLayoutDirection(QLatin1String(language) == QLatin1String("ar")
                                             ? Qt::RightToLeft
                                             : Qt::LeftToRight);
                plate->show();
                otherPlate->show();
                QTest::qWait(30);
                const QString name = QStringLiteral("pair-%1-%2-%3.png")
                                         .arg(QLatin1String(language), QLatin1String(side),
                                              QLatin1String(chosen.first));
                QVERIFY2(host->grab().save(into.filePath(name)), qPrintable(name));
            }
        }
    }
    settings->resetChatWallpaperOf(person.toString());
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::Light);
    Wallpaper::Pattern aurora = Wallpaper::Pattern::Khatam;
    QVERIFY(Wallpaper::patternOf(QStringLiteral("aurora"), &aurora));
    setWallpaper(Wallpaper::tileEntry(Wallpaper::Carried(), Wallpaper::Kind::Pattern,
                                      Wallpaper::Gradient::Linear, aurora));
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    plate->show();
    QTest::qWait(30);
    QVERIFY(host->grab().save(into.filePath(QStringLiteral("aurora-default-air-light.png"))));
}

int main(int argc, char* argv[])
{
    // The transcript needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The transcript needs a Settings, which reads and writes the settings of the home folder: the
    // test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestChatWallpaper test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatwallpaper_test.moc"
