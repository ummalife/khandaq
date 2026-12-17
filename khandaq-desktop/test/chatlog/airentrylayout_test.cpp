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

// KHANDAQ (01.12.2026, #102): an entry in its bubble (DESIGN.md, "Bubbles"): as wide as what it
// holds, ours at the end edge of the column and theirs at its start edge; "edited", the time and
// the mark of ours at the end of the last line of the text when it has room for them, on a line of
// their own under it otherwise (ChatLine::layoutEntry).

#include "src/chatlog/airbubble.h"
#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/airtileitem.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/content/airlocationcard.h"
#include "src/chatlog/content/airsystemline.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/content/text.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airbegintail.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airmediabox.h"
#include "src/model/air/airtypescale.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airlongtext.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagelinks.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airsystemrow.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/friend.h"
#include "src/model/names/namerules.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airlistview.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFontDatabase>
#include <QFontMetricsF>
#include <QGraphicsScene>
#include <QImage>
#include <QPainter>
#include <QPointer>
#include <QRawFont>
#include <QScrollBar>
#include <QSet>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextBlock>
#include <QTextCharFormat>
#include <QTextDocument>
#include <QTextFragment>
#include <QtTest/QtTest>

#include <algorithm>
#include <cmath>
#include <iterator>
#include <map>
#include <memory>
#include <tuple>
#include <utility>
#include <vector>

using AirTokens::Color;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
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

const QDateTime fiveOClock(QDate(2026, 11, 28), QTime(17, 5));

/**
 * KHANDAQ (13.12.2026): a time as a bubble writes it, on the clock of this computer: "17:05" on one
 * of 24 hours, "5:05 PM" on one of 12, as Windows in English has.
 */
QString bubbleTime(const QTime& time)
{
    return AirStrings::messageTimeText(time, Translator::locale());
}

/** KHANDAQ (13.12.2026): a face of the system has the character point: an emoji is drawn as one, not as a box. */
bool aFaceOfTheSystemDraws(uint point)
{
    for (const QString& family : QFontDatabase().families()) {
        if (QRawFont::fromFont(QFont(family)).supportsCharacter(point)) {
            return true;
        }
    }
    return false;
}

ChatMessage::AirLook member(const QString& name, int tone)
{
    ChatMessage::AirLook look;
    look.who = name;
    look.tone = tone;
    look.spokenWho = name;
    return look;
}

ChatMessage::AirLook ours(Air::EntryStatus status)
{
    ChatMessage::AirLook look;
    look.who = AirStrings::text(AirStrings::Text::You);
    look.tone = Air::youTone;
    look.spokenWho = look.who;
    look.own = true;
    look.hasMark = true;
    look.status = status;
    return look;
}

/**
 * KHANDAQ (02.12.2026, inbox #113): look, of an entry whose header names name, as the chat reads it
 * (ChatWidget::lookOf, Air::showForward).
 */
ChatMessage::AirLook forwarded(ChatMessage::AirLook look, const QString& name)
{
    look.forward.kind = Air::ForwardLine::Kind::Said;
    look.forward.name = name;
    return look;
}

/** What the bubble of an entry holds: the bubble without its padding. */
QRectF insideOf(const ChatLine& entry)
{
    return entry.bubbleRect().adjusted(Space::s12, Space::s6, -Space::s12, -Space::s6);
}

/** A bubble of that inside, as tall as its line: whole pixels. */
qreal bubbleHeight(qreal inside)
{
    return std::ceil(Space::s6 + inside + Space::s6);
}

/** The place of an entry that is a run of its own. */
AirBubble::Place runOfOne()
{
    AirBubble::Place place;
    place.corners = AirBubble::sameCorners(AirTokens::Radius::bubble);
    return place;
}

/** The parts of a laid-out entry the meta is checked against, in the scene. */
struct Placed
{
    QRectF body;
    QRectF time;
    QRectF mark;
    /** The last line of the text and its baseline, in the scene; null for a body not of words. */
    QRectF lastLine;
    qreal lastBaseline = 0;
    qreal timeBaseline = 0;
    QRectF line;
};

Placed placed(const ChatLine& entry)
{
    Placed parts;
    const ChatLineContent* const body = entry.getContent(1);
    parts.body = body->sceneBoundingRect();
    const auto* const time = qobject_cast<const AirLabel*>(entry.getContent(2));
    parts.time = time->sceneBoundingRect();
    parts.timeBaseline = parts.time.top() + time->baseline();
    const auto* const mark = qobject_cast<const AirMark*>(entry.getContent(3));
    if (mark && mark->isVisible()) {
        parts.mark = mark->sceneBoundingRect();
    }
    QRectF last;
    qreal baseline = 0;
    const auto* const words = qobject_cast<const Text*>(body);
    const auto* const system = qobject_cast<const AirSystemLine*>(body);
    if (words ? words->lastTextLine(&last, &baseline)
              : system && system->lastTextLine(&last, &baseline)) {
        parts.lastLine = last.translated(parts.body.topLeft());
        parts.lastBaseline = parts.body.top() + baseline;
    }
    parts.line = entry.sceneBoundingRect();
    return parts;
}

/** The first content of line of the type Part: a quote, the notes. */
template <typename Part>
Part* partOf(const ChatLine& line)
{
    for (int column = 0; line.getContent(column); ++column) {
        if (auto* const part = qobject_cast<Part*>(line.getContent(column))) {
            return part;
        }
    }
    return nullptr;
}

/** KHANDAQ (X-6): takes the links a click opens (QDesktopServices::setUrlHandler): no browser in a test. */
class UrlCatcher : public QObject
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

/** How many pixels of image are exactly color. */
int pixelsOf(const QImage& image, const QColor& color)
{
    int count = 0;
    for (int y = 0; y < image.height(); ++y) {
        for (int x = 0; x < image.width(); ++x) {
            count += image.pixelColor(x, y).rgb() == color.rgb() ? 1 : 0;
        }
    }
    return count;
}

/** A part of an entry as it paints itself. */
QImage drawn(ChatLineContent& part, const QColor& ground)
{
    QImage image(part.boundingRect().size().toSize(), QImage::Format_ARGB32_Premultiplied);
    image.fill(ground);
    QPainter painter(&image);
    part.paint(&painter, nullptr, nullptr);
    return image;
}

/** How far the pixel of area closest to color is from it, its channels taken together. */
int distanceTo(const QImage& image, const QRect& area, const QColor& color)
{
    int closest = 3 * 255;
    const QRect inside = area.intersected(image.rect());
    for (int y = inside.top(); y <= inside.bottom(); ++y) {
        for (int x = inside.left(); x <= inside.right(); ++x) {
            const QColor pixel = image.pixelColor(x, y);
            closest = std::min(closest, std::abs(pixel.red() - color.red())
                                            + std::abs(pixel.green() - color.green())
                                            + std::abs(pixel.blue() - color.blue()));
        }
    }
    return closest;
}

/** count paragraphs of about 100 chars, each a line of words with its number, as a long note. */
QString longNote(int count)
{
    QString text;
    for (int i = 0; i < count; ++i) {
        if (i > 0) {
            text += QLatin1Char('\n');
        }
        QString line = QStringLiteral("Paragraph %1").arg(i);
        while (line.size() < 94) {
            line += QStringLiteral(" words");
        }
        text += line;
    }
    return text;
}

/** A text whose document the test looks into. */
class OpenText : public Text
{
public:
    using Text::Text;

    /** How the document sets the fragment that holds words; an empty format while none does. */
    QTextCharFormat formatOf(const QString& words) const
    {
        if (doc == nullptr) {
            return QTextCharFormat();
        }
        for (QTextBlock block = doc->begin(); block.isValid(); block = block.next()) {
            for (QTextBlock::Iterator at = block.begin(); at != block.end(); ++at) {
                if (at.fragment().text().contains(words)) {
                    return at.fragment().charFormat();
                }
            }
        }
        return QTextCharFormat();
    }
};

/** The words of an entry, content 1, while they are a text. */
Text* wordsOf(const ChatLine& entry)
{
    return qobject_cast<Text*>(entry.getContent(1));
}

/**
 * KHANDAQ (30.11.2026): a session log that knows some of its entries for private messages of a
 * group, as ChatHistory knows them by their marks (Air::PrivateEntry).
 */
class PrivateEntriesLog : public SessionChatLog
{
public:
    PrivateEntriesLog(const ICoreIdHandler& idHandler, FriendList& friends, GroupList& groups)
        : SessionChatLog(idHandler, friends, groups)
    {
    }

    Air::PrivateEntry privateEntry(ChatLogIdx idx) const override
    {
        const auto found = privates.find(idx);
        return found == privates.end() ? Air::PrivateEntry() : found->second;
    }

    std::map<ChatLogIdx, Air::PrivateEntry> privates;
};
} // namespace

class TestAirEntryLayout : public QObject
{
    Q_OBJECT
public:
    explicit TestAirEntryLayout(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void aBubbleIsAsWideAsItsWordsAtItsEdgeOfTheColumn();
    void theWidestBubbleFollowsTheColumnAndTheMessageSize();
    void theWordsTakeTheLineSpacingOfTheProfile();
    void aNewChoiceOfTheLinesAndTheArabicFacesReachesTheEntriesInTheLog();
    void aTextIsMeasuredOnceForAWidth();
    void theWordsAreFormattedAsTextFormattingSays();
    void codeIsInAFaceOfFixedPitch();
    void hideTheMarksKeepsALinkWholeWhereItLeads();
    void aQuoteLineIsInTheMetaInk();
    void aSearchMatchStandsWhereTheWordsAreDrawn();
    void theCaptionOfAnAlbumIsFormattedAndItsLinksOpen();
    void aNameInTheCaptionOfAnAlbumIsTextNotMarkup();
    void aNewChoiceOfTextFormattingDrawsTheWordsAgain();
    void coloredNamesInGroupsOffPutsTheNamesInTheInk();
    void theMetaStandsOnTheLastLineWhenItFits();
    void theMetaTakesALineOfItsOwnWhenTheLastLineIsFull();
    void aRightToLeftParagraphHasItsMetaUnderItInALeftToRightInterface();
    void theMirrorInARightToLeftInterface();
    void anEditedEntrySaysSoBeforeItsTime();
    void aDrawnEntryTakesTheTimeItWasWritten();
    void ourMarkStandsAfterTheTimeWhileItShows();
    void theMetaTakesTheColoursOfItsBubble();
    void linksAndMentionsTakeTheColoursOfTheirBubble();
    void aGroupEntryHasItsNameInItsBubbleAndItsTileAtTheLastOne();
    void aNameTakesTwoLinesAtMostAndTheRoleAfterIt();
    void theLinesOfTheLogKeepTheirGaps();
    void aLargeEmojiStandsWithoutABubble();
    void aLargeEmojiHasTheColoursOfItsPlateAndOfItsSide();
    void aLargeEmojiIsARunOfItsOwn();
    void theQuoteAndTheReactionsStayAboveAndBelow();
    void theQuoteTakesTheColoursOfItsBubbleAndTheToneOfItsAuthor();
    void theWordsOfAForwardStandUnderALineOfTheirOwn();
    void anEditMakesAForwardAndUnmakesOne();
    void aBodyThatIsNotWordsKeepsClearOfTheMeta();
    void aCallStandsOnTheSideOfWhoCalled();
    void aPlaceFillsItsBubbleWithItsMap();
    void anAlbumFillsItsBubbleAndItsMetaStandsOverIt();
    void theTimeOverAnAlbumIsAPlateItsCellsKeepClearOf();
    void theCaptionOfAnAlbumStandsInItsBubble();
    void aNarrowPictureTakesTheBoxOfThreeByFour();
    void theGlyphsOfFilesAndCallsStandOnThePlateOfTheirBubble();
    void aFileEntryKeepsClearOfTheMeta();
    void aFileSentAsAReplyHasItsQuoteAboveTheCard();
    void aCaptionStandsInThePhotosRun();
    void aPhotoWeSendShowsWholeAtTheFootOfTheLog();
    void theListNamesWhoWroteLastInAGroupAndAPhotoByItsKind();
    void anEntryWhoseAuthorNothingProvedNamesNobody();
    void anEntryShownTakesTheNameItsAuthorHasNow();
    void quotesAndMentionsNameMembersAsThisDeviceDoes();
    void anAlbumQuoteNamesWhomItAnswersAsThisDeviceDoes();
    void theNameOfAKeyWeHadInTheGroupOpensNoMenu();
    void ourTextInAGroupHasOneCheckOnceItWentAndTwoOnceConfirmed();
    void aVideoShowsItsFirstPictureWithAPlayMark();
    void aVideoOfAMemberBeforeItsBytesStandsWholeInItsBubble();
    void aMemberFileBeforeItsBytesDrawsWhatItsBeginSaid();
    void aLongTextShowsItsStartAndReadMoreTheRest();
    void readMoreAndASearchShowTheRestInTheTranscript();
    void aSearchFindsTheWordsUnderTheLineOfAForward();
    void daysTheUnreadMarkAndServiceLinesStandOnPlates();
    void theDayOverTheLogStandsOnTheSamePlate();
    void aSystemRowStandsCompactInTheMiddleAndSetsItsNamesApart();
    void screenshots();
    void systemRowScreenshots();

private:
    ChatMessage::Ptr message(const ChatMessage::AirLook& look, const QString& words,
                             const Air::EntryMarks& marks = Air::EntryMarks{},
                             const QDateTime& when = fiveOClock);
    /** An album of three photos that wait, with the words of its caption or none. */
    ChatMessage::Ptr album(CoreFile& files, const ChatMessage::AirLook& look,
                           const QString& caption);
    /** Laid out width wide at the top of the scene, its words kept as when in view. */
    void layOut(ChatLine& entry, qreal width, bool authorShown = false);
    /**
     * The start of text whose last line leaves less room than the meta needs, cut at the end of a
     * word when wholeWords asks for it; empty when no start of it does.
     */
    QString fullLastLine(const ChatMessage::AirLook& look, const QString& text, qreal width,
                         bool wholeWords = false);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
};

void TestAirEntryLayout::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    settings.reset(new Settings(messages));
    // The test draws emoji with the font, as the pack is not loaded here.
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
}

void TestAirEntryLayout::init()
{
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

void TestAirEntryLayout::cleanup()
{
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

void TestAirEntryLayout::cleanupTestCase()
{
    documents.reset();
    smileys.reset();
    settings.reset();
}

ChatMessage::Ptr TestAirEntryLayout::message(const ChatMessage::AirLook& look,
                                             const QString& words, const Air::EntryMarks& marks,
                                             const QDateTime& when)
{
    return ChatMessage::createChatMessage(look, look.who, words, ChatMessage::NORMAL, when, marks,
                                          *documents, *smileys, *settings, style);
}

ChatMessage::Ptr TestAirEntryLayout::album(CoreFile& files, const ChatMessage::AirLook& look,
                                           const QString& caption)
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x21');
    tag.count = 3;
    QVector<AirAlbumGrid::Cell> cells(tag.count);
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        ToxFile photo(static_cast<uint32_t>(10 + index), 0,
                      QStringLiteral("sea %1.jpg").arg(index), QString(), 64000,
                      ToxFile::RECEIVING);
        photo.resumeFileId = Air::Album::makeTag(tag);
        cells[index].here = true;
        cells[index].file = photo;
    }
    auto* const grid = new AirAlbumGrid(files, *settings, style, messages);
    grid->setConversation(false, look.who, true);
    grid->setAlbum(cells, caption);
    return ChatMessage::createAlbumMessage(look, grid, fiveOClock, Air::EntryMarks{}, QString(),
                                           *documents, *smileys, *settings, style);
}

void TestAirEntryLayout::layOut(ChatLine& entry, qreal width, bool authorShown)
{
    entry.setAuthorShown(authorShown);
    for (int column = 0; column < entry.getColumnCount(); ++column) {
        ChatLineContent* const part = entry.getContent(column);
        // A place would fetch its map once in view.
        if (!qobject_cast<AirLocationCard*>(part)) {
            part->visibilityChanged(true);
        }
    }
    entry.layout(width, QPointF(0, 0));
}

QString TestAirEntryLayout::fullLastLine(const ChatMessage::AirLook& look, const QString& text,
                                         qreal width, bool wholeWords)
{
    // One letter more at a time: the last line grows to the end of the bubble before it wraps.
    for (int length = 1; length <= text.size(); ++length) {
        const QString words = text.left(length);
        const bool wordEnds = length == text.size() || text.at(length) == QLatin1Char(' ');
        if (words.endsWith(QLatin1Char(' ')) || (wholeWords && !wordEnds)) {
            continue;
        }
        const ChatMessage::Ptr entry = message(look, words);
        layOut(*entry, width);
        const Placed parts = placed(*entry);
        if (!parts.lastLine.isNull() && parts.time.top() >= parts.body.bottom()) {
            return words;
        }
    }
    return QString();
}

/**
 * @brief A bubble is as wide as its name, its words and the meta after them need, 12 px of padding
 * at its sides and 6 over and under; theirs at the start edge of the column and ours at its end
 * edge, 16 px from it. The column is the whole log at any width (inbox #138): in a wide window
 * theirs stand at its left edge and ours at its right one, as in Telegram. Inside a pixel, as the
 * widths of the words are whole.
 */
void TestAirEntryLayout::aBubbleIsAsWideAsItsWordsAtItsEdgeOfTheColumn()
{
    const QString words = QStringLiteral("See you at five");
    for (const qreal width : {600.0, 1200.0, 1568.0}) {
        const AirBubble::Column column = AirBubble::columnOf(width);
        const ChatMessage::Ptr theirs = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*theirs, width);
        const Placed parts = placed(*theirs);
        const QRectF bubble = theirs->bubbleRect();
        const QRectF inside = insideOf(*theirs);
        QCOMPARE(bubble.left(), column.start + Space::s16);
        QCOMPARE(bubble.left(), qreal(Space::s16));
        QCOMPARE(bubble.top(), 0.0);
        QCOMPARE(parts.body.topLeft(), inside.topLeft());
        QCOMPARE(bubble.height(), bubbleHeight(parts.body.height()));
        QCOMPARE(parts.line.height(), bubble.height());
        const qreal natural = std::ceil(parts.lastLine.width());
        QVERIFY2(std::abs(inside.width() - (natural + Space::s8 + parts.time.width())) < 1.0,
                 qPrintable(QStringLiteral("%1 px for words of %2 and a time of %3")
                                .arg(inside.width())
                                .arg(natural)
                                .arg(parts.time.width())));
        // The author is named where a run starts; a wider name makes the bubble wider.
        QVERIFY(!theirs->getContent(0)->isVisible());

        const ChatMessage::Ptr our = message(ours(Air::EntryStatus::Delivered), words);
        layOut(*our, width);
        QCOMPARE(our->bubbleRect().right(), column.start + column.width - Space::s16);
        QCOMPARE(our->bubbleRect().right(), width - Space::s16);
        QVERIFY(our->bubbleRect().width() > bubble.width());
        // "You" is drawn nowhere.
        QVERIFY(!our->getContent(0)->isVisible());
    }
}

/**
 * @brief A long text breaks its lines in the widest bubble, the smaller of 0.8 of the column and
 * 520 px in proportion with the message size, and the bubble ends with the longest of them; beside
 * a tile it leaves the tile its room.
 */
void TestAirEntryLayout::theWidestBubbleFollowsTheColumnAndTheMessageSize()
{
    const QString words =
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays at "
                       "home until the weekend, when we come back for it with the second car");
    struct Case
    {
        qreal width;
        qreal scale;
        bool tile;
        qreal widest;
    };
    for (const Case& one : {Case{600, 1.0, false, 480}, Case{1200, 1.0, false, 520},
                            Case{1200, 1.5, false, 780}, Case{300, 1.0, false, 240},
                            Case{150, 1.0, false, 118}, Case{150, 1.0, true, 82}}) {
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        entry->setMessageScale(one.scale);
        entry->setTileColumn(one.tile);
        layOut(*entry, one.width);
        const QRectF bubble = entry->bubbleRect();
        const Placed parts = placed(*entry);
        QVERIFY2(
            bubble.width() <= one.widest,
            qPrintable(QStringLiteral("%1 px in a log of %2").arg(bubble.width()).arg(one.width)));
        // The words took the room: no longer line fits, but for the word that went to the next.
        QVERIFY2(bubble.width() > one.widest * 0.6, qPrintable(QString::number(bubble.width())));
        // Two lines at least, however the face spaces them (IBM Plex under FreeType puts a line
        // 20 px below the one before it, 21 px high): the last line starts below the first.
        QVERIFY(parts.lastLine.top() >= parts.body.top() + parts.lastLine.height() / 2);
        QCOMPARE(parts.body.width(), insideOf(*entry).width());
        QCOMPARE(bubble.left(), AirBubble::columnOf(one.width).start + Space::s16
                                    + (one.tile ? AirBubble::tileRoom() : 0.0));
    }
}

/**
 * @brief KHANDAQ (task 16, stage 4): the words of a message take the line spacing of the profile:
 * Compact and Relaxed lines in proportion to Normal, which is the face's own line.
 */
void TestAirEntryLayout::theWordsTakeTheLineSpacingOfTheProfile()
{
    const QString words =
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays at "
                       "home until the weekend, when we come back for it with the second car");
    const Air::TypeScale::Spacing spacings[] = {Air::TypeScale::Spacing::Compact,
                                                Air::TypeScale::Spacing::Normal,
                                                Air::TypeScale::Spacing::Relaxed};
    qreal heights[3] = {0, 0, 0};
    for (int index = 0; index < 3; ++index) {
        AppearanceDocument::Text text;
        text.spacing = spacings[index];
        settings->setMessageText(text);
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*entry, 600);
        heights[index] = placed(*entry).body.height();
    }
    settings->setMessageText(AppearanceDocument::Text());
    QVERIFY2(heights[0] < heights[1] && heights[1] < heights[2],
             qPrintable(QStringLiteral("%1 %2 %3")
                            .arg(heights[0])
                            .arg(heights[1])
                            .arg(heights[2])));
    for (const int index : {0, 2}) {
        const qreal expected = Air::TypeScale::lineMultiple(spacings[index]);
        QVERIFY2(qAbs(heights[index] / heights[1] - expected) < 0.05,
                 qPrintable(QStringLiteral("%1 of Normal, the ratio %2")
                                .arg(heights[index] / heights[1])
                                .arg(expected)));
    }
}

/**
 * @brief KHANDAQ (task 16, hand pass 08.12.2026): a new choice of the line spacing, and of the face
 * of Arabic with the system's Latin, reaches the entries already in the log with the font the log
 * gives them (GenericChatForm::onMessageTextChanged, ChatWidget::fontChanged), as the message size
 * and Heavier do: each is then as tall as an entry made after the choice. By hand on macOS a
 * message of four lines kept its Normal lines after Relaxed until the log was made again.
 */
void TestAirEntryLayout::aNewChoiceOfTheLinesAndTheArabicFacesReachesTheEntriesInTheLog()
{
    const QString words =
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays at "
                       "home until the weekend, when we come back for it with the second car");
    const auto heightOf = [this](const ChatMessage::Ptr& entry) {
        layOut(*entry, 600);
        return placed(*entry).body.height();
    };
    settings->setMessageText(AppearanceDocument::Text());
    const ChatMessage::Ptr before = message(member(QStringLiteral("Amina"), 2), words);
    const qreal normal = heightOf(before);
    for (const Air::TypeScale::Spacing spacing :
         {Air::TypeScale::Spacing::Relaxed, Air::TypeScale::Spacing::Compact}) {
        AppearanceDocument::Text text;
        text.spacing = spacing;
        settings->setMessageText(text);
        before->fontChanged(ChatMessage::bodyFont(*settings));
        const qreal changed = heightOf(before);
        const qreal made = heightOf(message(member(QStringLiteral("Amina"), 2), words));
        QVERIFY2(qAbs(changed - normal) > 1.0,
                 qPrintable(QStringLiteral("%1 px at Normal and after the choice").arg(normal)));
        QCOMPARE(changed, made);
    }

    // The runs of Arabic script with the system's Latin: Plex Sans Arabic, then Naskh, whose line
    // is taller (27.2 against 24.0 at 16 px).
    const QString arabic =
        QStringLiteral("بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ، السَّلَامُ عَلَيْكُمْ وَرَحْمَةُ اللَّهِ، "
                       "نلتقي يوم الجمعة بعد الصلاة إن شاء الله ونحمل الكتب معنا");
    AppearanceDocument::Text plex;
    plex.latin = QStringLiteral("system");
    plex.arabic = QStringLiteral("plex");
    settings->setMessageText(plex);
    const ChatMessage::Ptr inPlex = message(member(QStringLiteral("Amina"), 2), arabic);
    const qreal plexHeight = heightOf(inPlex);
    AppearanceDocument::Text naskh = plex;
    naskh.arabic = QStringLiteral("naskh");
    settings->setMessageText(naskh);
    inPlex->fontChanged(ChatMessage::bodyFont(*settings));
    const qreal changed = heightOf(inPlex);
    const qreal made = heightOf(message(member(QStringLiteral("Amina"), 2), arabic));
    settings->setMessageText(AppearanceDocument::Text());
    QVERIFY2(made > plexHeight + 1.0,
             qPrintable(QStringLiteral("%1 px in Plex, %2 in Naskh").arg(plexHeight).arg(made)));
    QCOMPARE(changed, made);
}

/**
 * @brief The natural width of a text is measured once for a width: again within the same one, and
 * within a narrower one that still holds its lines, it is the same without a layout; other words
 * are measured anew.
 */
void TestAirEntryLayout::aTextIsMeasuredOnceForAWidth()
{
    const ChatMessage::Ptr entry = message(
        member(QStringLiteral("Amina"), 2),
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays here"));
    Text* const words = wordsOf(*entry);
    if (words == nullptr) {
        QFAIL("The entry shows no words");
    }
    words->visibilityChanged(true);
    const ChatLineContent::Measure wide = words->measureWithin(300);
    QVERIFY(wide.width <= 300);
    QVERIFY(wide.width > 200);
    QVERIFY(wide.lastLine <= wide.width);
    QVERIFY(wide.runsWithInterface);
    QCOMPARE(words->measureWithin(300).width, wide.width);
    QCOMPARE(words->measureWithin(wide.width).width, wide.width);
    // As wide as it was measured, its lines lie as they were measured.
    words->setWidth(static_cast<float>(wide.width));
    const qreal height = words->boundingRect().height();
    QCOMPARE(words->boundingRect().width(), wide.width);
    words->setWidth(300);
    QCOMPARE(words->boundingRect().height(), height);
    // A narrower one breaks them anew.
    const ChatLineContent::Measure narrow = words->measureWithin(140);
    QVERIFY(narrow.width <= 140);
    words->setWidth(140);
    QVERIFY(words->boundingRect().height() > height);
    // On one line it is as wide as it is in any wider room.
    words->setText(QStringLiteral("Short"));
    const qreal one = words->measureWithin(300).width;
    QVERIFY(one < 140);
    QCOMPARE(words->measureWithin(700).width, one);
}

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md sections 4 and 5): the words of a message under each choice of Settings >
 * Chats > Text formatting: code on the bubble's plate under Keep the marks and Hide the marks, none under Off; the
 * marks taken out under Hide the marks, so the words are narrower. Before X-6 code was a fixed grey on no plate.
 */
void TestAirEntryLayout::theWordsAreFormattedAsTextFormattingSays()
{
    const AirStyle& air = AirStyle::instance();
    const AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    const QString words = QStringLiteral("Salam *bold* and `make` now");
    const auto drawnUnder = [&](Settings::StyleType type, int* plate) {
        settings->setStylePreference(type);
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*entry, 600);
        Text* const text = wordsOf(*entry);
        if (text == nullptr) {
            return qreal(-1);
        }
        *plate = pixelsOf(drawn(*text, air.color(inks.fill)), air.color(inks.plate));
        return text->boundingRect().width();
    };
    int keepPlate = 0;
    int hidePlate = 0;
    int offPlate = 0;
    const qreal keep = drawnUnder(Settings::StyleType::WITH_CHARS, &keepPlate);
    const qreal hide = drawnUnder(Settings::StyleType::WITHOUT_CHARS, &hidePlate);
    const qreal off = drawnUnder(Settings::StyleType::NONE, &offPlate);
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
    QVERIFY(keep > 0 && hide > 0 && off > 0);
    QVERIFY2(keepPlate > 50, qPrintable(QString::number(keepPlate)));
    QVERIFY2(hidePlate > 50, qPrintable(QString::number(hidePlate)));
    QCOMPARE(offPlate, 0);
    QVERIFY2(hide < keep, qPrintable(QStringLiteral("%1 %2").arg(hide).arg(keep)));
}

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): code is in IBM Plex Mono (Text::setCodeFaces): eight narrow
 * letters take the room of eight wide ones, as they never do in the face of the words.
 */
void TestAirEntryLayout::codeIsInAFaceOfFixedPitch()
{
    settings->setStylePreference(Settings::StyleType::WITHOUT_CHARS);
    const auto widthOf = [&](const QString& words) {
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*entry, 600);
        return wordsOf(*entry)->boundingRect().width();
    };
    const qreal narrow = widthOf(QStringLiteral("`iiiiiiii`"));
    const qreal wide = widthOf(QStringLiteral("`MMMMMMMM`"));
    const qreal narrowWords = widthOf(QStringLiteral("iiiiiiii"));
    const qreal wideWords = widthOf(QStringLiteral("MMMMMMMM"));
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
    QVERIFY2(std::abs(narrow - wide) <= 1, qPrintable(QStringLiteral("%1 %2").arg(narrow).arg(wide)));
    QVERIFY(wideWords - narrowWords > 20);
}

/**
 * KHANDAQ (X-6, section 3.6): the links are found on the words as typed, so Hide the marks draws the link of
 * "*https://example.com/page*" whole from the start of the line and it leads where Copy Link copies from; under Keep
 * the mark stands before it and is no part of it.
 */
void TestAirEntryLayout::hideTheMarksKeepsALinkWholeWhereItLeads()
{
    const QString page = QStringLiteral("https://example.com/page");
    const QString words = QStringLiteral("*") + page + QStringLiteral("* ends here");
    QCOMPARE(Air::linkToCopy(Air::messageLinks(words), QString()), page);
    for (const Settings::StyleType type : {Settings::StyleType::WITHOUT_CHARS, Settings::StyleType::WITH_CHARS}) {
        settings->setStylePreference(type);
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*entry, 600);
        Text* const text = wordsOf(*entry);
        if (text == nullptr) {
            QFAIL("The entry shows no words");
        }
        const QRectF box = text->sceneBoundingRect();
        const qreal line = box.top() + text->lineTopAt(0) + 8;
        QSet<QString> anchors;
        for (qreal x = box.left() + 1; x < box.right() - 1; x += 2) {
            anchors.insert(text->anchorAt(QPointF(x, line)));
        }
        anchors.remove(QString());
        QCOMPARE(anchors, (QSet<QString>{page}));
        const QString atStart = text->anchorAt(QPointF(box.left() + 1, line));
        QCOMPARE(atStart, type == Settings::StyleType::WITHOUT_CHARS ? page : QString());
        QCOMPARE(Air::linkToCopy(Air::messageLinks(words), page), page);
    }
    // A mark inside a link is no mark (the formatter gets the links the bubble draws): the "_" of the link of
    // "_x https://example.com/a_.b c" closes nothing, so Hide the marks draws it as typed, as wide as Keep the marks
    // does (the reference agrees; "_https://..._" would be underlined and no link, section 3.6).
    const QString inside = QStringLiteral("_x https://example.com/a_.b c");
    qreal widths[2] = {0, 0};
    int at = 0;
    for (const Settings::StyleType type : {Settings::StyleType::WITH_CHARS, Settings::StyleType::WITHOUT_CHARS}) {
        settings->setStylePreference(type);
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), inside);
        layOut(*entry, 600);
        widths[at++] = wordsOf(*entry)->boundingRect().width();
    }
    QCOMPARE(widths[1], widths[0]);
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
}

/** KHANDAQ (X-6, section 3.8): a line that starts with ">" is in the bubble's meta ink, under every choice. */
void TestAirEntryLayout::aQuoteLineIsInTheMetaInk()
{
    const AirStyle& air = AirStyle::instance();
    const AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    const QColor ink = air.color(inks.ink);
    const QColor meta = air.color(inks.meta);
    for (const Settings::StyleType type : {Settings::StyleType::NONE, Settings::StyleType::WITH_CHARS}) {
        settings->setStylePreference(type);
        const ChatMessage::Ptr quote = message(member(QStringLiteral("Amina"), 2), QStringLiteral("> said so"));
        const ChatMessage::Ptr plain = message(member(QStringLiteral("Amina"), 2), QStringLiteral("said so"));
        layOut(*quote, 600);
        layOut(*plain, 600);
        Text* const quoted = wordsOf(*quote);
        Text* const words = wordsOf(*plain);
        if (quoted == nullptr || words == nullptr) {
            QFAIL("The entries show no words");
        }
        const QImage quoteShot = drawn(*quoted, air.color(inks.fill));
        const QImage plainShot = drawn(*words, air.color(inks.fill));
        QVERIFY(distanceTo(plainShot, plainShot.rect(), ink) < 60);
        QVERIFY(distanceTo(quoteShot, quoteShot.rect(), meta) < 60);
        QVERIFY2(distanceTo(quoteShot, quoteShot.rect(), ink) > 90,
                 qPrintable(QString::number(distanceTo(quoteShot, quoteShot.rect(), ink))));
    }
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
}

/**
 * KHANDAQ (X-6): the search finds a match in the words as typed; the words drawn lack the marks Hide the marks took
 * out before it (ChatWidget::handleSearchResult selects it there).
 */
void TestAirEntryLayout::aSearchMatchStandsWhereTheWordsAreDrawn()
{
    settings->setStylePreference(Settings::StyleType::WITHOUT_CHARS);
    const ChatMessage::Ptr hidden = message(member(QStringLiteral("Amina"), 2), QStringLiteral("*hi* there"));
    QCOMPARE(hidden->drawnPosition(0), 0);
    QCOMPARE(hidden->drawnPosition(2), 1);
    QCOMPARE(hidden->drawnPosition(5), 3);
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
    const ChatMessage::Ptr kept = message(member(QStringLiteral("Amina"), 2), QStringLiteral("*hi* there"));
    QCOMPARE(kept->drawnPosition(5), 5);
}

/**
 * KHANDAQ (X-6, section 2, MSG-27): the caption of an album is formatted as a text is, its code on the plate, and
 * a click on its link opens it (it was plain text without links, section 9 before X-6).
 */
void TestAirEntryLayout::theCaptionOfAnAlbumIsFormattedAndItsLinksOpen()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const AirStyle& air = AirStyle::instance();
    const AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    const QString page = QStringLiteral("https://example.com/page");
    const QString caption = QStringLiteral("`sea` ") + page;
    UrlCatcher catcher;
    QDesktopServices::setUrlHandler(QStringLiteral("https"), &catcher, "open");
    for (const Settings::StyleType type : {Settings::StyleType::WITHOUT_CHARS, Settings::StyleType::NONE}) {
        settings->setStylePreference(type);
        const ChatMessage::Ptr entry = album(*core->getCoreFile(), member(QStringLiteral("Amina"), 2), caption);
        layOut(*entry, 600);
        const auto* const proxy = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
        QWidget* const words = proxy ? proxy->getWidget()->findChild<QWidget*>(QStringLiteral("albumCaption")) : nullptr;
        if (words == nullptr) {
            QFAIL("The album shows no caption");
        }
        QCOMPARE(qobject_cast<AirAlbumGrid*>(proxy->getWidget())->caption(), caption);
        const int plate = pixelsOf(words->grab().toImage(), air.color(inks.plate));
        if (type == Settings::StyleType::NONE) {
            QCOMPARE(plate, 0);
        } else {
            QVERIFY2(plate > 30, qPrintable(QString::number(plate)));
        }
        catcher.opened.clear();
        for (int y = 4; y < words->height() && catcher.opened.isEmpty(); y += 8) {
            for (int x = 2; x < words->width() && catcher.opened.isEmpty(); x += 3) {
                QTest::mouseClick(words, Qt::LeftButton, Qt::NoModifier, QPoint(x, y));
            }
        }
        QCOMPARE(catcher.opened, (QList<QUrl>{QUrl(page)}));
        if (type == Settings::StyleType::WITHOUT_CHARS) {
            // A new theme draws its plate and its links in the colours of that theme.
            settings->setThemeMode(Settings::ThemeMode::Dark);
            AirStyle::instance().follow(*settings, style, nullptr);
            const int dark = pixelsOf(words->grab().toImage(), air.color(inks.plate));
            settings->setThemeMode(Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            QVERIFY2(dark > 30, qPrintable(QString::number(dark)));
        }
    }
    QDesktopServices::unsetUrlHandler(QStringLiteral("https"));
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
}

/**
 * KHANDAQ (13.12.2026, NAMES.md section 6.1): a name written into the caption of an album, as anybody may write
 * "<b>Amina</b> & co", stands there as typed: the caption is rich text of its own (the links, the styles of
 * TEXT-FORMATTING.md), whose words are escaped, so no tag of theirs becomes markup.
 */
void TestAirEntryLayout::aNameInTheCaptionOfAnAlbumIsTextNotMarkup()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const QString caption = QStringLiteral("<b>Amina</b> & co <i>Bilal</i> &amp;");
    const ChatMessage::Ptr entry = album(*core->getCoreFile(), member(QStringLiteral("Amina"), 2), caption);
    layOut(*entry, 600);
    const auto* const proxy = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
    QWidget* const words = proxy ? proxy->getWidget()->findChild<QWidget*>(QStringLiteral("albumCaption")) : nullptr;
    const QTextDocument* const document = words ? words->findChild<QTextDocument*>() : nullptr;
    if (document == nullptr) {
        QFAIL("The album shows no caption");
    }
    QCOMPARE(document->toPlainText(), caption);
    for (QTextBlock block = document->begin(); block.isValid(); block = block.next()) {
        for (QTextBlock::iterator it = block.begin(); !it.atEnd(); ++it) {
            const QTextCharFormat format = it.fragment().charFormat();
            QVERIFY2(format.fontWeight() <= QFont::Normal && !format.fontItalic(), qPrintable(it.fragment().text()));
        }
    }
}

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): a new choice reaches an entry already drawn: the log draws its
 * shown entries again (ChatWidget::refreshNamedParts), and the words of the same message are drawn anew in the new
 * choice (before X-6 nothing listened to it and only the messages drawn after it changed).
 */
void TestAirEntryLayout::aNewChoiceOfTextFormattingDrawsTheWordsAgain()
{
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
    const QString words = QStringLiteral("say *hi* to `make`");
    const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
    layOut(*entry, 600);
    const qreal kept = wordsOf(*entry)->boundingRect().width();
    QVERIFY(!entry->updateMessage(words, ChatMessage::NORMAL, Air::EntryMarks{}, *smileys, {}));
    settings->setStylePreference(Settings::StyleType::WITHOUT_CHARS);
    QVERIFY(entry->updateMessage(words, ChatMessage::NORMAL, Air::EntryMarks{}, *smileys, {}));
    layOut(*entry, 600);
    QVERIFY(wordsOf(*entry)->boundingRect().width() < kept);
    QCOMPARE(entry->drawnPosition(5), 4);
    settings->setStylePreference(Settings::StyleType::WITH_CHARS);
}

/**
 * KHANDAQ (X-6, section 7): Colored names in groups is on at first; off, the author over a run and the name of a
 * quote are in the bubble's ink; an author nobody confirmed stays in the meta ink, and the switch is about groups
 * (the look of a chat with a person never asks for the ink: ChatWidget::renderItem).
 */
void TestAirEntryLayout::coloredNamesInGroupsOffPutsTheNamesInTheInk()
{
    QVERIFY(settings->getEnableGroupChatsColor());
    const AirStyle& air = AirStyle::instance();
    const AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    for (const bool inInk : {false, true}) {
        ChatMessage::AirLook look = member(QStringLiteral("Bilal"), 4);
        look.quoted = Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, QStringLiteral("Amina"), 2);
        look.namesInInk = inInk;
        const ChatMessage::Ptr entry = message(look, QStringLiteral("> no\nyes"));
        layOut(*entry, 600);
        const auto* const author = qobject_cast<const AirLabel*>(entry->getContent(0));
        auto* const quote = partOf<AirQuote>(*entry);
        if (author == nullptr || quote == nullptr) {
            QFAIL("The entry has no author or no quote");
        }
        QCOMPARE(author->paintedColor().rgb(), (inInk ? air.color(inks.ink) : air.tone(4)).rgb());
        QCOMPARE(quote->nameColor().rgb(), (inInk ? air.color(inks.ink) : air.tone(2)).rgb());
        // A message of the same entry, its name ink changed in place.
        entry->setQuoteNameInInk(!inInk);
        QCOMPARE(quote->nameColor().rgb(), (!inInk ? air.color(inks.ink) : air.tone(2)).rgb());
    }
    ChatMessage::AirLook nobody = member(QStringLiteral("Bilal"), -1);
    nobody.namesInInk = true;
    const ChatMessage::Ptr unconfirmed = message(nobody, QStringLiteral("hi"));
    layOut(*unconfirmed, 600);
    const auto* const author = qobject_cast<const AirLabel*>(unconfirmed->getContent(0));
    QVERIFY(author != nullptr);
    QCOMPARE(author->paintedColor().rgb(), air.color(inks.meta).rgb());
}

/**
 * @brief A short line, and two lines whose last one is short: the time stands on the last line at
 * the end edge of the bubble, 8 px or more after the words and on their baseline, and takes no
 * height of its own.
 */
void TestAirEntryLayout::theMetaStandsOnTheLastLineWhenItFits()
{
    const qreal width = 600;
    for (const QString& words :
         {QStringLiteral("See you at five"), QStringLiteral("The bus leaves the square\nat six")}) {
        const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), words);
        layOut(*entry, width);
        const Placed parts = placed(*entry);
        QVERIFY(!parts.lastLine.isNull());
        QCOMPARE(parts.time.right(), insideOf(*entry).right());
        QVERIFY(parts.time.left() >= parts.lastLine.right() + Space::s8);
        QVERIFY2(std::abs(parts.timeBaseline - parts.lastBaseline) < 0.01,
                 qPrintable(QStringLiteral("the time's baseline %1 is not the text's %2")
                                .arg(parts.timeBaseline)
                                .arg(parts.lastBaseline)));
        QVERIFY(parts.time.bottom() <= parts.line.bottom());
        QCOMPARE(parts.line.height(), bubbleHeight(parts.body.height()));
    }
    // The second has two lines, the time is on the lower one; the upper one makes the bubble wide.
    const ChatMessage::Ptr twoLines = message(member(QStringLiteral("Amina"), 2),
                                              QStringLiteral("The bus leaves the square\nat six"));
    layOut(*twoLines, width);
    const Placed parts = placed(*twoLines);
    QVERIFY(parts.lastLine.top() > parts.body.top());
    QVERIFY(parts.time.top() > parts.body.top() + parts.lastLine.height() / 2);
    QVERIFY(parts.time.left() > parts.lastLine.right() + Space::s8);
}

/**
 * @brief A last line that leaves less than 8 px and the meta within the widest bubble: the meta
 * takes a line of its own right under the text, at the end edge, as tall as itself.
 */
void TestAirEntryLayout::theMetaTakesALineOfItsOwnWhenTheLastLineIsFull()
{
    const qreal width = 420;
    const ChatMessage::AirLook amina = member(QStringLiteral("Amina"), 2);
    const QString words = fullLastLine(
        amina,
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays at home "
                       "until the weekend"),
        width);
    QVERIFY2(!words.isEmpty(), "no text fills its last line");

    const ChatMessage::Ptr entry = message(amina, words);
    layOut(*entry, width);
    const Placed parts = placed(*entry);
    QCOMPARE(parts.time.right(), insideOf(*entry).right());
    QCOMPARE(parts.time.top(), parts.body.bottom());
    QCOMPARE(parts.line.height(), bubbleHeight(parts.body.height() + parts.time.height()));
    QVERIFY(entry->bubbleRect().width() <= AirBubble::widestOf(width, 1.0, 0.0));

    // One letter less leaves the room, and the time goes back up.
    const ChatMessage::Ptr shorter = message(amina, words.left(words.size() - 1));
    layOut(*shorter, width);
    const Placed before = placed(*shorter);
    if (before.body.height() == parts.body.height()) {
        QVERIFY(before.time.top() < before.body.bottom());
    }

    // Ours: the meta is the time and the mark, and takes the mark's height.
    const QString oursFull =
        fullLastLine(ours(Air::EntryStatus::Delivered), QStringLiteral("We are taking the tent, "
                                                                       "the stove and two lamps, "
                                                                       "and the rest stays home"),
                     width);
    QVERIFY(!oursFull.isEmpty());
    const ChatMessage::Ptr our = message(ours(Air::EntryStatus::Delivered), oursFull);
    layOut(*our, width);
    const Placed ourParts = placed(*our);
    QVERIFY(!ourParts.mark.isNull());
    QCOMPARE(ourParts.mark.right(), insideOf(*our).right());
    QCOMPARE(ourParts.mark.top(), ourParts.body.bottom());
    QCOMPARE(ourParts.line.height(), bubbleHeight(ourParts.body.height() + Size::mark));
}

/**
 * @brief An Arabic paragraph in a left-to-right interface stands at the right of its bubble, by its
 * own direction: its meta goes under it, whatever room its line leaves.
 */
void TestAirEntryLayout::aRightToLeftParagraphHasItsMetaUnderItInALeftToRightInterface()
{
    const qreal width = 600;
    const ChatMessage::Ptr entry =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("نلتقي بعد صلاة العصر"));
    layOut(*entry, width);
    const Placed parts = placed(*entry);
    QVERIFY(!parts.lastLine.isNull());
    QVERIFY2(parts.lastLine.right() > insideOf(*entry).right() - 1,
             "the paragraph is not at the right");
    QCOMPARE(parts.time.right(), insideOf(*entry).right());
    QCOMPARE(parts.time.top(), parts.body.bottom());
    // The bubble is at the start edge, as any of theirs.
    QCOMPARE(entry->bubbleRect().left(), qreal(Space::s16));

    // A paragraph in each direction: the last one decides.
    const ChatMessage::Ptr mixed = message(member(QStringLiteral("Amina"), 2),
                                           QStringLiteral("نلتقي بعد صلاة العصر\nAt the gate"));
    layOut(*mixed, width);
    const Placed mixedParts = placed(*mixed);
    QVERIFY(mixedParts.time.top() < mixedParts.body.bottom());
    QVERIFY(std::abs(mixedParts.timeBaseline - mixedParts.lastBaseline) < 0.01);
}

/**
 * @brief In an Arabic interface theirs stand at the right edge and ours at the left one; the meta
 * stands at the left end of the bubble: on the last line of an Arabic paragraph, which stands at
 * the right, and under an English one, which stands at the left.
 */
void TestAirEntryLayout::theMirrorInARightToLeftInterface()
{
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    const qreal width = 600;
    const ChatMessage::Ptr arabic =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("نلتقي بعد صلاة العصر"));
    layOut(*arabic, width, true);
    const Placed parts = placed(*arabic);
    QCOMPARE(arabic->bubbleRect().right(), width - Space::s16);
    // The author and the text at the right of the bubble.
    QCOMPARE(arabic->getContent(0)->sceneBoundingRect().right(), insideOf(*arabic).right());
    QCOMPARE(parts.body.right(), insideOf(*arabic).right());
    QCOMPARE(parts.time.left(), insideOf(*arabic).left());
    QVERIFY(parts.time.right() + Space::s8 <= parts.lastLine.left());
    QVERIFY(std::abs(parts.timeBaseline - parts.lastBaseline) < 0.01);

    const ChatMessage::Ptr english =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("See you at five"));
    layOut(*english, width);
    const Placed englishParts = placed(*english);
    QVERIFY(englishParts.lastLine.left() < englishParts.body.left() + 1);
    QCOMPARE(englishParts.time.left(), insideOf(*english).left());
    QCOMPARE(englishParts.time.top(), englishParts.body.bottom());

    // Emoji have no direction of their own: they run as the interface does, from the right, and
    // the time stands on their line.
    const ChatMessage::Ptr emoji =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("\U0001F44D \U0001F389 !"));
    layOut(*emoji, width);
    const Placed emojiParts = placed(*emoji);
    QVERIFY(emojiParts.lastLine.right() > emojiParts.body.right() - 1);
    QVERIFY(std::abs(emojiParts.timeBaseline - emojiParts.lastBaseline) < 0.01);
    QCOMPARE(emojiParts.time.left(), insideOf(*emoji).left());

    // Figures are read left to right in every language: the coordinates of a place keep their
    // order, start at the left, and have the time under them, as English does.
    const ChatMessage::Ptr figures =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("39.92077, 32.85411"));
    layOut(*figures, width);
    const Placed figureParts = placed(*figures);
    QVERIFY(figureParts.lastLine.left() < figureParts.body.left() + 1);
    QCOMPARE(figureParts.time.left(), insideOf(*figures).left());
    QCOMPARE(figureParts.time.top(), figureParts.body.bottom());

    // Ours: at the left edge, the mark at the end, the time after it in the direction of the
    // interface.
    const ChatMessage::Ptr our =
        message(ours(Air::EntryStatus::Delivered), QStringLiteral("نلتقي بعد صلاة العصر"));
    layOut(*our, width);
    const Placed ourParts = placed(*our);
    QCOMPARE(our->bubbleRect().left(), qreal(Space::s16));
    QCOMPARE(ourParts.mark.left(), insideOf(*our).left());
    QCOMPARE(ourParts.time.left(), ourParts.mark.right() + Space::s4);

    // The tile of a group stands at the right of its bubbles.
    const ChatMessage::Ptr inGroup =
        message(member(QStringLiteral("Amina"), 2), QStringLiteral("نلتقي بعد صلاة العصر"));
    inGroup->setTileColumn(true);
    QVERIFY(inGroup->setTileShown(true));
    layOut(*inGroup, width);
    QCOMPARE(inGroup->bubbleRect().right(), width - Space::s16 - AirBubble::tileRoom());
    QCOMPARE(inGroup->tileItem()->sceneBoundingRect().right(), width - Space::s16);
}

/**
 * @brief "edited" stands before the time, 4 px apart, and no longer on a line under the text; a
 * copy takes the time without it, a screen reader still says it once.
 */
void TestAirEntryLayout::anEditedEntrySaysSoBeforeItsTime()
{
    const qreal width = 600;
    Air::EntryMarks edited;
    edited.edited = true;
    const ChatMessage::Ptr entry =
        message(ours(Air::EntryStatus::Delivered), QStringLiteral("Five is fine"), edited);
    layOut(*entry, width);
    auto* const time = qobject_cast<AirLabel*>(entry->getContent(2));
    const QString word = AirStrings::text(AirStrings::Text::MessageEdited);
    QCOMPARE(time->getLead(), word);
    QCOMPARE(time->getText(), bubbleTime(fiveOClock.time()));
    const QFontMetricsF caption(AirStyle::instance().font(AirTokens::TextRole::Caption));
    QCOMPARE(time->naturalWidth(), caption.horizontalAdvance(word) + Space::s4
                                       + caption.horizontalAdvance(bubbleTime(fiveOClock.time())));

    const Placed parts = placed(*entry);
    QCOMPARE(parts.mark.right(), insideOf(*entry).right());
    QCOMPARE(parts.time.right(), parts.mark.left() - Space::s4);
    QVERIFY(std::abs(parts.timeBaseline - parts.lastBaseline) < 0.01);
    // No line of its own under the text.
    QCOMPARE(partOf<AirEntryNotes>(*entry)->boundingRect().height(), 0.0);
    QCOMPARE(parts.line.height(), bubbleHeight(parts.body.height()));
    QCOMPARE(entry->spokenText().count(word), 1);

    // The word comes and goes with the edit, and the line is laid out again for it.
    QVERIFY(entry->updateMarks(Air::EntryMarks{}));
    QCOMPARE(time->getLead(), QString());
    QVERIFY(!entry->updateMarks(Air::EntryMarks{}));
    QVERIFY(entry->updateMarks(edited));
    QCOMPARE(time->getLead(), word);
}

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): an entry drawn when its text came
 * takes the time its author's packet 02 69 says it was written, and is laid out again only when the
 * time it shows changes.
 */
void TestAirEntryLayout::aDrawnEntryTakesTheTimeItWasWritten()
{
    const QDateTime came(QDate(2026, 11, 28), QTime(10, 5));
    const QDateTime written(QDate(2026, 11, 28), QTime(9, 58));
    const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2),
                                           QStringLiteral("Written with no network"),
                                           Air::EntryMarks{}, came);
    layOut(*entry, 600);
    auto* const time = qobject_cast<AirLabel*>(entry->getContent(2));
    QVERIFY(time);
    QCOMPARE(time->getText(), bubbleTime(came.time()));
    QVERIFY(!entry->setTime(came));
    QVERIFY(entry->setTime(written));
    QCOMPARE(time->getText(), bubbleTime(written.time()));
    QVERIFY(!entry->setTime(written));
}

/**
 * @brief Our mark stands at the far end, the time 4 px before it; a mark with no state has no
 * glyph, and the time stands at the end by itself.
 */
void TestAirEntryLayout::ourMarkStandsAfterTheTimeWhileItShows()
{
    const qreal width = 600;
    const ChatMessage::Ptr entry =
        message(ours(Air::EntryStatus::Transit), QStringLiteral("On my way"));
    layOut(*entry, width);
    Placed parts = placed(*entry);
    QVERIFY(!parts.mark.isNull());
    QCOMPARE(parts.mark.right(), insideOf(*entry).right());
    QCOMPARE(parts.time.right(), parts.mark.left() - Space::s4);
    // The mark stands in the middle of the time.
    QCOMPARE(parts.mark.center().y(), parts.time.center().y());

    QVERIFY(entry->setStatus(Air::EntryStatus::None));
    layOut(*entry, width);
    parts = placed(*entry);
    QVERIFY(parts.mark.isNull());
    QCOMPARE(parts.time.right(), insideOf(*entry).right());
    QVERIFY(!entry->setStatus(Air::EntryStatus::None));
    QVERIFY(entry->setStatus(Air::EntryStatus::Failed));
    QVERIFY(!entry->setStatus(Air::EntryStatus::Transit));
}

/**
 * @brief The time is in the meta colour of its bubble, and so are one check and two of a message
 * that went; the clock that waits, two checks of one that was seen and the mark of one refused are
 * in colours of their own, in both themes.
 */
void TestAirEntryLayout::theMetaTakesTheColoursOfItsBubble()
{
    struct Case
    {
        Air::EntryStatus status;
        Color color;
    };
    const std::vector<Case> cases = {{Air::EntryStatus::Transit, Color::Transit},
                                     {Air::EntryStatus::Sending, Color::BubbleOwnMeta},
                                     {Air::EntryStatus::Sent, Color::BubbleOwnMeta},
                                     {Air::EntryStatus::Delivered, Color::BubbleOwnMeta},
                                     {Air::EntryStatus::Seen, Color::MarkSeen},
                                     {Air::EntryStatus::Failed, Color::Danger}};
    for (const bool dark : {true, false}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const AirStyle& air = AirStyle::instance();
        for (const Case& one : cases) {
            const ChatMessage::Ptr entry = message(ours(one.status), QStringLiteral("On my way"));
            const auto* const mark = qobject_cast<const AirMark*>(entry->getContent(3));
            const auto* const time = qobject_cast<const AirLabel*>(entry->getContent(2));
            if (mark == nullptr || time == nullptr) {
                QFAIL("An entry of ours has no mark or no time");
            }
            QCOMPARE(mark->paintedColor(), air.color(one.color));
            QCOMPARE(time->paintedColor(), air.color(Color::BubbleOwnMeta));
        }
        const ChatMessage::Ptr theirs =
            message(member(QStringLiteral("Amina"), 2), QStringLiteral("On my way"));
        const auto* const theirTime = qobject_cast<const AirLabel*>(theirs->getContent(2));
        if (theirTime == nullptr) {
            QFAIL("An entry has no time");
        }
        QCOMPARE(theirTime->paintedColor(), air.color(Color::BubbleOtherMeta));
    }
}

/**
 * @brief In a bubble a link is in its link colour and underlined, a mention in its ink, bold and
 * not underlined, a line quoted with ">" in its meta, an action in its ink as the words around it;
 * Read more is in its meta. Outside one they keep the colours of the log.
 */
void TestAirEntryLayout::linksAndMentionsTakeTheColoursOfTheirBubble()
{
    const QString html =
        QStringLiteral("<p class=\"msg\">See <a href=\"https://khandaq.org\">the site</a>, "
                       "<a class=\"mention\" href=\"kqmention:1\">@amina</a> "
                       "<span class=quote>&gt; before </span><span class=action>waves</span></p>");
    const std::vector<AirBubble::Fill> fills = {AirBubble::Fill::Own, AirBubble::Fill::Other,
                                                AirBubble::Fill::Mention, AirBubble::Fill::Private};
    for (const bool dark : {true, false}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const AirStyle& air = AirStyle::instance();
        for (const AirBubble::Fill fill : fills) {
            const AirBubble::Inks inks = AirBubble::inksOf(fill);
            OpenText words(*documents, *settings, style, html, ChatMessage::bodyFont(*settings));
            words.setBubbleInks(inks);
            words.visibilityChanged(true);
            words.setWidth(400);
            const QTextCharFormat link = words.formatOf(QStringLiteral("the site"));
            QVERIFY(link.isAnchor());
            QVERIFY(link.fontUnderline());
            QCOMPARE(link.foreground().color(), air.color(inks.link));
            const QTextCharFormat mention = words.formatOf(QStringLiteral("@amina"));
            QVERIFY(mention.isAnchor());
            QVERIFY(!mention.fontUnderline());
            QVERIFY(mention.fontWeight() >= QFont::DemiBold);
            QCOMPARE(mention.foreground().color(), air.color(inks.ink));
            QCOMPARE(words.formatOf(QStringLiteral("before")).foreground().color(),
                     air.color(inks.meta));
            QCOMPARE(words.formatOf(QStringLiteral("waves")).foreground().color(),
                     air.color(inks.ink));

            AirReadMore more(true);
            QCOMPARE(more.paintedColor(), air.color(Color::Ink2));
            more.setBubbleInks(inks);
            QCOMPARE(more.paintedColor(), air.color(inks.meta));
        }
    }
}

/**
 * @brief In a group the bubbles of another member start after the column of the tile, 16 + 28 + 8,
 * whichever of the run shows it; the first names them on its first line, 2 px over the text, the
 * last has their tile beside it, its bottom level with the bubble's, under which the reactions
 * stand. What is said of the entry stays: who, when, the words.
 */
void TestAirEntryLayout::aGroupEntryHasItsNameInItsBubbleAndItsTileAtTheLastOne()
{
    const qreal width = 600;
    const qreal start = Space::s16 + Size::tileCompact + Space::s8;
    const ChatMessage::Ptr first = message(member(QStringLiteral("Bilal Rahman"), 4),
                                           QStringLiteral("Who brings the water?"));
    QVERIFY(first->setTileColumn(true));
    QVERIFY(!first->setTileColumn(true));
    layOut(*first, width, true);
    const ChatLineContent* const author = first->getContent(0);
    const Placed parts = placed(*first);
    QCOMPARE(first->bubbleRect().left(), start);
    QVERIFY(author->isVisible());
    QCOMPARE(author->pos(), insideOf(*first).topLeft());
    QCOMPARE(parts.body.left(), insideOf(*first).left());
    QCOMPARE(parts.body.top(), author->sceneBoundingRect().bottom() + Space::s2);
    QCOMPARE(parts.time.right(), insideOf(*first).right());
    QVERIFY(first->tileItem() == nullptr);
    // Spoken as before: who, when, the words.
    QCOMPARE(first->spokenText(),
             AirStrings::spokenEntry(QStringLiteral("Bilal Rahman"), bubbleTime(fiveOClock.time()),
                                     QStringLiteral("Who brings the water?"),
                                     Air::EntryStatus::None, false));

    Air::EntryMarks reacted;
    reacted.react(QStringLiteral("person-1"), QStringLiteral("\U0001F44D"), true);
    const ChatMessage::Ptr last = message(member(QStringLiteral("Bilal Rahman"), 4),
                                          QStringLiteral("And the bread?"), reacted);
    last->setTileColumn(true);
    QVERIFY(last->setTileShown(true));
    QVERIFY(!last->setTileShown(true));
    layOut(*last, width);
    const AirTileItem* const tile = last->tileItem();
    if (tile == nullptr) {
        QFAIL("The last bubble of the run has no tile");
    }
    const QRectF shown = tile->sceneBoundingRect();
    QCOMPARE(last->bubbleRect().left(), start);
    QCOMPARE(shown.left(), qreal(Space::s16));
    QCOMPARE(shown.size(), QSizeF(Size::tileCompact, Size::tileCompact));
    QCOMPARE(shown.bottom(), last->bubbleRect().bottom());
    QVERIFY(last->sceneBoundingRect().bottom() > last->bubbleRect().bottom());
    QVERIFY(last->setTileShown(false));
    QVERIFY(last->tileItem() == nullptr);

    // Ours have neither the tile nor its column.
    const ChatMessage::Ptr our = message(ours(Air::EntryStatus::Sent), QStringLiteral("I do"));
    layOut(*our, width);
    QCOMPARE(our->bubbleRect().right(), width - Space::s16);
    QVERIFY(our->tileItem() == nullptr);
}

/**
 * @brief The name over a run takes its author's tone and the label at 600, on at most two lines,
 * also one word too long for a line; a founder or a moderator has the role after it, in words, the
 * name isolated. A copy takes the name alone.
 */
void TestAirEntryLayout::aNameTakesTwoLinesAtMostAndTheRoleAfterIt()
{
    const qreal width = 300;
    ChatMessage::AirLook amina = member(QStringLiteral("Amina"), 2);
    amina.role = AirStrings::groupRoleText(Air::GroupRole::Moderator);
    const ChatMessage::Ptr entry = message(amina, QStringLiteral("Ok"));
    layOut(*entry, width, true);
    const auto* const name = qobject_cast<const AirAuthorName*>(entry->getContent(0));
    if (name == nullptr) {
        QFAIL("The entry has no author");
    }
    QCOMPARE(name->getText(), QStringLiteral("Amina"));
    QCOMPARE(name->getRole(), amina.role);
    QCOMPARE(AirStrings::groupAuthorText(QStringLiteral("Amina"), amina.role),
             Names::isolate(QStringLiteral("Amina")) + QStringLiteral(", moderator"));
    QCOMPARE(name->paintedColor(), AirStyle::instance().tone(2));
    const int line = AirStyle::instance().lineHeight(AirTokens::TextRole::Label);
    QCOMPARE(name->boundingRect().height(), qreal(line));
    // The name and the role are wider than the words: the bubble is as wide as they are.
    QCOMPARE(insideOf(*entry).width(), name->textRect().width());

    // The role goes with the rights, and the line is laid out again for it.
    ChatMessage::AirLook plain = amina;
    plain.role.clear();
    QVERIFY(entry->updateAuthor(plain));
    QVERIFY(!entry->updateAuthor(plain));
    QVERIFY(name->getRole().isEmpty());

    const QString longName =
        QStringLiteral("Abdurrahman Nematullah Muhammad Yusuf Ibrahim Abdulkarim of Samarkand");
    const ChatMessage::Ptr longer = message(member(longName, 3), QStringLiteral("Ok"));
    layOut(*longer, width, true);
    QCOMPARE(longer->getContent(0)->boundingRect().height(), qreal(2 * line));
    QVERIFY(longer->bubbleRect().width() <= AirBubble::widestOf(width, 1.0, 0.0));
    QCOMPARE(placed(*longer).body.top(),
             longer->getContent(0)->sceneBoundingRect().bottom() + Space::s2);

    const ChatMessage::Ptr oneWord =
        message(member(QString(90, QLatin1Char('w')), 3), QStringLiteral("Ok"));
    layOut(*oneWord, width, true);
    QCOMPARE(oneWord->getContent(0)->boundingRect().height(), qreal(2 * line));
    QVERIFY(oneWord->bubbleRect().width() <= AirBubble::widestOf(width, 1.0, 0.0));
}

/**
 * @brief The log of a group: 2 px between the bubbles of a run and 8 between runs, 8 around the
 * day, 2 between the rows nobody wrote; the name on the first bubble of a run, the tile at its
 * last, which opens the member, and neither over ours.
 */
void TestAirEntryLayout::theLinesOfTheLogKeepTheirGaps()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    const ToxPk amina(QByteArray(ToxPk::size, '\x11'));
    const ToxPk bilal(QByteArray(ToxPk::size, '\x22'));
    const auto said = [&](const ToxPk& author, const QString& words, int seconds) {
        Message text;
        text.content = words;
        text.isAction = false;
        text.timestamp = noon.addSecs(seconds);
        log.onRelayedMessageReceived(author,
                                     author == amina ? QStringLiteral("Amina")
                                                     : QStringLiteral("Bilal"),
                                     text, false);
    };
    said(amina, QStringLiteral("First"), 0);
    said(amina, QStringLiteral("Second"), 30);
    said(bilal, QStringLiteral("Third"), 60);
    said(core->getSelfPublicKey(), QStringLiteral("Fourth"), 90);
    said(core->getSelfPublicKey(), QStringLiteral("Fifth"), 500);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    Air::GroupMember member;
    member.publicKey = amina.toString();
    member.name = QStringLiteral("Amina");
    member.role = Air::GroupRole::Founder;
    transcript.setMentionMembers({member});
    const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
    // The day, then the five, laid out for the width of the window.
    QCOMPARE(lines.size(), size_t{6});
    QTRY_VERIFY_WITH_TIMEOUT(lines.back()->bubbleRect().right() <= 560.0 - Space::s16, 5000);
    const auto gapOver = [&lines](size_t at) {
        return lines[at]->sceneBoundingRect().top() - lines[at - 1]->sceneBoundingRect().bottom();
    };
    QCOMPARE(gapOver(1), qreal(Space::s8));
    QCOMPARE(gapOver(2), qreal(Space::s2));
    QCOMPARE(gapOver(3), qreal(Space::s8));
    QCOMPARE(gapOver(4), qreal(Space::s8));
    // Ours, more than five minutes apart.
    QCOMPARE(gapOver(5), qreal(Space::s8));
    const QVector<bool> named = {true, false, true, false, false};
    const QVector<bool> tiled = {false, true, true, false, false};
    for (int i = 0; i < named.size(); ++i) {
        const ChatLine& line = *lines[static_cast<size_t>(i) + 1];
        QCOMPARE(line.isAuthorShown(), named.at(i));
        QCOMPARE(line.getContent(0)->isVisible(), named.at(i));
        QCOMPARE(line.tileItem() != nullptr, tiled.at(i));
    }
    // The corners of the author's side that face a bubble of the run.
    QCOMPARE(lines[1]->bubbleItem()->corners().bottomLeft, qreal(AirTokens::Radius::bubbleInner));
    QCOMPARE(lines[2]->bubbleItem()->corners().topLeft, qreal(AirTokens::Radius::bubbleInner));
    QCOMPARE(lines[2]->bubbleItem()->corners().topRight,
             AirBubble::fitted(AirBubble::sameCorners(AirTokens::Radius::bubble),
                               lines[2]->bubbleRect().size())
                 .topRight);
    // Her role after her name, and her tile with her initials, which opens her menu.
    const auto* const name = qobject_cast<const AirAuthorName*>(lines[1]->getContent(0));
    if (name == nullptr) {
        QFAIL("The run has no name");
    }
    QCOMPARE(name->getRole(), AirStrings::groupRoleText(Air::GroupRole::Founder));
    const AirTileItem* const tile = lines[2]->tileItem();
    if (tile == nullptr) {
        QFAIL("The run has no tile");
    }
    QVERIFY(tile->opensMenu());
    QCOMPARE(tile->shownFace().title, QStringLiteral("Amina"));
    QCOMPARE(tile->shownFace().tone, Air::toneIndex(amina.toString()));
    QVERIFY(tile->shownFace().photo.isNull());
    QPixmap photo(64, 64);
    photo.fill(Qt::red);
    QHash<QString, QPixmap> photos;
    photos.insert(amina.toString(), photo);
    transcript.setMemberPhotos(photos);
    QVERIFY(!tile->shownFace().photo.isNull());

    // A press and a release on the tile open the member under it.
    ChatLogIdx opened{99};
    QPoint under;
    connect(&transcript, &ChatWidget::authorClicked, &transcript,
            [&opened, &under](ChatLogIdx idx, QPoint at) {
                opened = idx;
                under = at;
            });
    const QRectF where = tile->sceneBoundingRect();
    const QPoint click = transcript.mapFromScene(where.center());
    QTest::mouseClick(transcript.viewport(), Qt::LeftButton, Qt::NoModifier, click);
    QTRY_COMPARE_WITH_TIMEOUT(opened, ChatLogIdx{1}, 2000);
    const QPoint corner = transcript.mapFromScene(where.bottomLeft());
    QCOMPARE(under, transcript.viewport()->mapToGlobal(corner));
}

/**
 * @brief One to three emoji and nothing else stand without a bubble, 40 px big in proportion with
 * the message size, at the edge of their author; the meta on a plate 2 px under them, at their end
 * edge, or from their start when the plate of someone else is the wider one. With a letter, a
 * fourth emoji, a quote, or said privately, they stand in a bubble.
 */
void TestAirEntryLayout::aLargeEmojiStandsWithoutABubble()
{
    const qreal width = 600;
    const ChatMessage::AirLook amina = member(QStringLiteral("Amina"), 2);
    const QString thumb = QStringLiteral("\U0001F44D");
    // What stands around the emoji does not count, and takes no line of its own.
    const ChatMessage::Ptr theirs = message(amina, thumb + QLatin1Char('\n'));
    QVERIFY(theirs->isLargeEmoji());
    layOut(*theirs, width);
    const Placed parts = placed(*theirs);
    QCOMPARE(parts.body.topLeft(), QPointF(Space::s16, 0));
    QVERIFY2(parts.body.height() >= Size::emojiDesk && parts.body.height() < 2 * Size::emojiDesk,
             qPrintable(QString::number(parts.body.height())));
    const AirBubbleItem* const plate = theirs->plateItem();
    if (plate == nullptr) {
        QFAIL("A large emoji has no plate for its time");
    }
    QCOMPARE(plate->box().top(), parts.body.bottom() + Space::s2);
    QCOMPARE(plate->box().left(), qMax(parts.body.left(),
                                       parts.body.right() - plate->box().width()));
    QCOMPARE(parts.time, plate->box().adjusted(Space::s10, Space::s4, -Space::s10, -Space::s4));
    QCOMPARE(parts.line.height(), std::ceil(plate->box().bottom()));
    QCOMPARE(plate->corners().topLeft, qMin<qreal>(AirTokens::Radius::bubble,
                                                   plate->box().height() / 2));
    // What a selection takes is what was written.
    QCOMPARE(wordsOf(*theirs)->getText(), thumb + QLatin1Char('\n'));

    const ChatMessage::Ptr three =
        message(amina, QStringLiteral("\U0001F44D\U0001F389\U0001F44D"));
    QVERIFY(three->isLargeEmoji());
    layOut(*three, width);
    const Placed threeParts = placed(*three);
    QCOMPARE(threeParts.body.left(), qreal(Space::s16));
    QVERIFY(threeParts.body.width() > 2 * parts.body.width());
    const AirBubbleItem* const threePlate = three->plateItem();
    if (threePlate == nullptr) {
        QFAIL("Three emoji have no plate for their time");
    }
    // KHANDAQ (13.12.2026): the plate stands at the end of the emoji and starts no further to the start than they
    // do. Drawn as emoji they are wider than the plate of their time; where no face of the system draws them (the
    // Linux builder image, wine) each is a narrow box, and a time of 12 hours ("5:05 PM") may be wider.
    QCOMPARE(threePlate->box().left(),
             qMax(threeParts.body.left(), threeParts.body.right() - threePlate->box().width()));
    if (aFaceOfTheSystemDraws(0x1F44D)) {
        QVERIFY2(threePlate->box().width() < threeParts.body.width(),
                 qPrintable(QStringLiteral("plate %1 (time \"%2\"), three emoji %3")
                                .arg(threePlate->box().width())
                                .arg(bubbleTime(fiveOClock.time()))
                                .arg(threeParts.body.width())));
        QCOMPARE(threePlate->box().right(), threeParts.body.right());
    }

    // Ours end at the end edge, the plate with them.
    const ChatMessage::Ptr our = message(ours(Air::EntryStatus::Seen), thumb);
    layOut(*our, width);
    const Placed ourParts = placed(*our);
    const AirBubbleItem* const ourPlate = our->plateItem();
    if (ourPlate == nullptr) {
        QFAIL("A large emoji of ours has no plate for its meta");
    }
    QCOMPARE(ourParts.body.right(), width - Space::s16);
    QCOMPARE(ourPlate->box().right(), ourParts.body.right());
    QCOMPARE(ourParts.mark.right(), ourPlate->box().right() - Space::s10);
    QCOMPARE(ourPlate->box().height(), qreal(Size::mark + 2 * Space::s4));

    // In proportion with the message size.
    const ChatMessage::Ptr bigger = message(amina, thumb);
    bigger->setMessageScale(1.5);
    layOut(*bigger, width);
    QVERIFY(placed(*bigger).body.height() >= 1.5 * Size::emojiDesk);

    // In a group: the name over it, the tile level with the plate, the reactions under it.
    Air::EntryMarks reacted;
    reacted.react(QStringLiteral("person-1"), QStringLiteral("\U0001F44D"), true);
    const ChatMessage::Ptr inGroup = message(amina, thumb, reacted);
    inGroup->setTileColumn(true);
    inGroup->setTileShown(true);
    layOut(*inGroup, width, true);
    const qreal start = Space::s16 + AirBubble::tileRoom();
    const QRectF name = inGroup->getContent(0)->sceneBoundingRect();
    const Placed groupParts = placed(*inGroup);
    QCOMPARE(name.topLeft(), QPointF(start, 0));
    QCOMPARE(groupParts.body.topLeft(), QPointF(start, name.bottom() + Space::s2));
    const AirBubbleItem* const groupPlate = inGroup->plateItem();
    const AirTileItem* const tile = inGroup->tileItem();
    if (groupPlate == nullptr || tile == nullptr) {
        QFAIL("A large emoji in a group has no plate or no tile");
    }
    QCOMPARE(tile->sceneBoundingRect().bottom(), std::ceil(groupPlate->box().bottom()));
    QCOMPARE(partOf<AirEntryNotes>(*inGroup)->sceneBoundingRect().top(),
             std::ceil(groupPlate->box().bottom()));

    // None of these is one.
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    ChatMessage::AirLook privately = amina;
    privately.privateNote = QStringLiteral("Privately to you: other members don't see this");
    const ChatMessage::Ptr action =
        ChatMessage::createChatMessage(amina, amina.who, thumb, ChatMessage::ACTION, fiveOClock,
                                       Air::EntryMarks{}, *documents, *smileys, *settings, style);
    const std::vector<ChatMessage::Ptr> inBubbles = {
        message(amina, QStringLiteral("\U0001F44D!")),
        message(amina, QStringLiteral("\U0001F44D\U0001F44D\U0001F44D\U0001F44D")),
        message(amina, Air::replyHead(meta) + thumb), message(privately, thumb), action};
    for (const ChatMessage::Ptr& entry : inBubbles) {
        QVERIFY(!entry->isLargeEmoji());
        layOut(*entry, width);
        QVERIFY(entry->plateItem() == nullptr);
        QVERIFY(entry->bubbleItem()->fill().alpha() == 255);
        QCOMPARE(placed(*entry).time.right(), insideOf(*entry).right());
    }

    // An edit makes one of words, and words of one.
    QVERIFY(theirs->updateMessage(QStringLiteral("Yes"), ChatMessage::NORMAL, Air::EntryMarks{},
                                  *smileys));
    layOut(*theirs, width);
    QVERIFY(!theirs->isLargeEmoji());
    QVERIFY(theirs->plateItem() == nullptr);
    QCOMPARE(placed(*theirs).time.right(), insideOf(*theirs).right());
    QVERIFY(theirs->updateMessage(thumb, ChatMessage::NORMAL, Air::EntryMarks{}, *smileys));
    layOut(*theirs, width);
    QVERIFY(theirs->isLargeEmoji());
    QVERIFY(theirs->plateItem() != nullptr);

    // Mirrored.
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    const ChatMessage::Ptr mirrored = message(amina, thumb);
    layOut(*mirrored, width);
    const QRectF mirroredBody = placed(*mirrored).body;
    const AirBubbleItem* const mirroredPlate = mirrored->plateItem();
    if (mirroredPlate == nullptr) {
        QFAIL("A large emoji has no plate in an Arabic interface");
    }
    QCOMPARE(mirroredBody.right(), width - Space::s16);
    QCOMPARE(mirroredPlate->box().right(),
             qMin(mirroredBody.right(), mirroredBody.left() + mirroredPlate->box().width()));
}

/**
 * @brief The time of a large emoji and its checks are in ink-2 on their plate, the other marks keep
 * their colours; its bubble has no fill until it is selected, then the selected one of its side.
 */
void TestAirEntryLayout::aLargeEmojiHasTheColoursOfItsPlateAndOfItsSide()
{
    struct Case
    {
        Air::EntryStatus status;
        Color color;
    };
    const std::vector<Case> cases = {{Air::EntryStatus::Transit, Color::Transit},
                                     {Air::EntryStatus::Sent, Color::Ink2},
                                     {Air::EntryStatus::Delivered, Color::Ink2},
                                     {Air::EntryStatus::Seen, Color::MarkSeen},
                                     {Air::EntryStatus::Failed, Color::Danger}};
    const QString thumb = QStringLiteral("\U0001F44D");
    for (const bool dark : {true, false}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const AirStyle& air = AirStyle::instance();
        for (const Case& one : cases) {
            const ChatMessage::Ptr entry = message(ours(one.status), thumb);
            layOut(*entry, 600);
            const auto* const mark = qobject_cast<const AirMark*>(entry->getContent(3));
            const auto* const time = qobject_cast<const AirLabel*>(entry->getContent(2));
            const AirBubbleItem* const plate = entry->plateItem();
            if (mark == nullptr || time == nullptr || plate == nullptr) {
                QFAIL("A large emoji of ours has no mark, no time or no plate");
            }
            QCOMPARE(mark->paintedColor(), air.color(one.color));
            QCOMPARE(time->paintedColor(), air.color(Color::Ink2));
            QCOMPARE(plate->fill(), air.color(Color::ServicePlate));
        }
        for (const bool own : {true, false}) {
            const ChatMessage::Ptr entry =
                message(own ? ours(Air::EntryStatus::Sent) : member(QStringLiteral("Amina"), 2),
                        thumb);
            layOut(*entry, 600);
            const AirBubbleItem* const bubble = entry->bubbleItem();
            if (bubble == nullptr) {
                QFAIL("A large emoji has nothing to take the selected fill");
            }
            QCOMPARE(bubble->fill().alpha(), 0);
            QVERIFY(bubble->box().contains(placed(*entry).body));
            // The corners of a bubble, fitted to its box as every bubble's are: a system without
            // a face for the emoji (the Linux builder image has none) draws it narrower than twice
            // the radius.
            QCOMPARE(bubble->corners().topLeft,
                     AirBubble::fitted(AirBubble::sameCorners(AirTokens::Radius::bubble),
                                       bubble->box().size())
                         .topLeft);
            QCOMPARE(entry->bubbleRect(), bubble->box());
        }
    }
}

/**
 * @brief A large emoji ends the run before it and starts none: in a group each side of it is named
 * anew, 8 px apart, and has its tile.
 */
void TestAirEntryLayout::aLargeEmojiIsARunOfItsOwn()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    const ToxPk amina(QByteArray(ToxPk::size, '\x11'));
    const QStringList said = {QStringLiteral("First"), QStringLiteral("\U0001F44D"),
                              QStringLiteral("Third")};
    for (int i = 0; i < said.size(); ++i) {
        Message text;
        text.content = said.at(i);
        text.isAction = false;
        text.timestamp = noon.addSecs(i * 10);
        log.onRelayedMessageReceived(amina, QStringLiteral("Amina"), text, false);
    }
    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
    QCOMPARE(lines.size(), size_t{4});
    QTRY_VERIFY_WITH_TIMEOUT(lines.back()->bubbleRect().right() <= 560.0 - Space::s16, 5000);
    for (size_t at = 1; at < lines.size(); ++at) {
        QCOMPARE(lines[at]->isLargeEmoji(), at == 2);
        QVERIFY(lines[at]->isAuthorShown());
        QVERIFY(lines[at]->tileItem() != nullptr);
        QVERIFY(!lines[at]->runPlace().joinsAbove);
        QVERIFY(!lines[at]->runPlace().joinsBelow);
        QCOMPARE(lines[at]->sceneBoundingRect().top() - lines[at - 1]->sceneBoundingRect().bottom(),
                 qreal(Space::s8));
    }
}

/**
 * @brief The quote of a reply stays over the text, inside the bubble, and the reactions under the
 * bubble: the meta belongs to the last line of the text, above the chips.
 */
void TestAirEntryLayout::theQuoteAndTheReactionsStayAboveAndBelow()
{
    const qreal width = 600;
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    Air::EntryMarks reacted;
    reacted.react(QStringLiteral("person-1"), QStringLiteral("\U0001F44D"), true);
    const ChatMessage::Ptr entry =
        message(ours(Air::EntryStatus::Seen), Air::replyHead(meta) + QStringLiteral("Five is fine"),
                reacted);
    layOut(*entry, width);
    const QRectF quote = partOf<AirQuote>(*entry)->sceneBoundingRect();
    const QRectF notes = partOf<AirEntryNotes>(*entry)->sceneBoundingRect();
    const Placed parts = placed(*entry);
    QVERIFY(quote.height() > 0);
    QCOMPARE(quote.topLeft(), insideOf(*entry).topLeft());
    QCOMPARE(parts.body.top(), quote.bottom() + Space::s4);
    QVERIFY(std::abs(parts.timeBaseline - parts.lastBaseline) < 0.01);
    QCOMPARE(notes.top(), entry->bubbleRect().bottom());
    // Under ours they end at the end edge of the bubble, 4 px below it; under theirs they start at
    // its start edge.
    const QRectF chip = partOf<AirEntryNotes>(*entry)->plates().first().translated(notes.topLeft());
    QCOMPARE(chip.right(), entry->bubbleRect().right());
    QCOMPARE(chip.top(), entry->bubbleRect().bottom() + Space::s4);
    const ChatMessage::Ptr theirs =
        message(member(QStringLiteral("Bilal"), 4), QStringLiteral("Five is fine"), reacted);
    layOut(*theirs, width);
    const QPointF theirNotes = partOf<AirEntryNotes>(*theirs)->sceneBoundingRect().topLeft();
    QCOMPARE(partOf<AirEntryNotes>(*theirs)->plates().first().translated(theirNotes).left(),
             theirs->bubbleRect().left());

    // More of them than fit go on in rows within the widest bubble, however narrow theirs is.
    Air::EntryMarks many;
    const int mostEmoji = Air::EntryMarks::maxEmoji;
    for (int i = 0; i < mostEmoji; ++i) {
        // KHANDAQ (task 27): hearts from U+1F493 on, which every reader sees whatever the setting; the
        // faces from U+1F600 hold 😈, which no chip draws (docs/DESIGN-emoji.md).
        const uint codePoint = 0x1F493u + static_cast<uint>(i);
        const QString emoji = QString::fromUcs4(&codePoint, 1);
        for (int person = 0; person < 2; ++person) {
            many.react(QStringLiteral("person-%1-%2").arg(i).arg(person), emoji, true);
        }
    }
    const ChatMessage::Ptr crowded =
        message(ours(Air::EntryStatus::Seen), QStringLiteral("Ok"), many);
    layOut(*crowded, 320);
    const QRectF rows = partOf<AirEntryNotes>(*crowded)->sceneBoundingRect();
    QVERIFY(rows.width() <= AirBubble::widestOf(320, 1.0, 0.0));
    QVERIFY(rows.width() > crowded->bubbleRect().width());
    QCOMPARE(rows.right(), crowded->bubbleRect().right());
    QCOMPARE(partOf<AirEntryNotes>(*crowded)->plates().size(), mostEmoji);
    QCOMPARE(crowded->sceneBoundingRect().bottom(), rows.bottom());

    // With the meta on a line of its own, the chips come under the bubble all the same.
    const QString full = fullLastLine(
        ours(Air::EntryStatus::Seen),
        QStringLiteral("We are taking the tent, the stove and two lamps, and the rest stays home "
                       "until the weekend comes"),
        width);
    QVERIFY(!full.isEmpty());
    const ChatMessage::Ptr longer = message(ours(Air::EntryStatus::Seen), full, reacted);
    layOut(*longer, width);
    const Placed longParts = placed(*longer);
    QCOMPARE(longParts.mark.top(), longParts.body.bottom());
    QCOMPARE(partOf<AirEntryNotes>(*longer)->sceneBoundingRect().top(),
             longer->bubbleRect().bottom());
}

/**
 * @brief KHANDAQ (#102): the quote stands on the plate of its bubble, its name in the label type
 * and the tone of whom it quotes, or in meta when nobody here has them, and the words in the ink on
 * two lines of the caption at most; the bubble is as wide as it.
 */
void TestAirEntryLayout::theQuoteTakesTheColoursOfItsBubbleAndTheToneOfItsAuthor()
{
    const qreal width = 900;
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("The bus leaves the square at half past six");
    const QString answer = Air::replyHead(meta) + QStringLiteral("Ok");
    Air::ReplyMeta longer = meta;
    longer.words = meta.words + QStringLiteral(", the second one at seven, ") + meta.words
                   + QStringLiteral(", and the third one at eight, so nobody has to run for it");
    const AirStyle& air = AirStyle::instance();
    const int label = air.lineHeight(AirTokens::TextRole::Label);
    const int caption = air.lineHeight(AirTokens::TextRole::Caption);
    for (const bool dark : {true, false}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        for (const bool own : {true, false}) {
            ChatMessage::AirLook look =
                own ? ours(Air::EntryStatus::Sent) : member(QStringLiteral("Bilal"), 4);
            look.quoted = Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person,
                                            QStringLiteral("Amina"), 2);
            const ChatMessage::Ptr entry = message(look, answer);
            layOut(*entry, width);
            auto* const quote = partOf<AirQuote>(*entry);
            if (quote == nullptr) {
                QFAIL("A reply has no quote");
            }
            const QRectF plate = quote->boundingRect();
            QCOMPARE(plate.height(), qreal(Space::s4 + label + Space::s2 + caption + Space::s4));
            QCOMPARE(insideOf(*entry).width(), plate.width());

            const AirBubble::Inks inks =
                AirBubble::inksOf(own ? AirBubble::Fill::Own : AirBubble::Fill::Other);
            QCOMPARE(quote->nameColor(), air.tone(2));
            const QImage shot = drawn(*quote, air.color(inks.fill));
            QCOMPARE(shot.pixelColor(3, shot.height() / 2).rgb(), air.color(inks.plate).rgb());
            const QRect nameLine(Space::s8, Space::s4, shot.width() - 2 * Space::s8, label);
            const QRect wordsLine(Space::s8, Space::s4 + label + Space::s2,
                                  shot.width() - 2 * Space::s8, caption);
            QVERIFY(distanceTo(shot, nameLine, air.tone(2)) < 90);
            QVERIFY(distanceTo(shot, wordsLine, air.color(inks.ink)) < 90);

            // Us, somebody nobody here has, and an author nobody confirmed.
            entry->setQuoted(Air::QuotedAuthor(Air::QuotedAuthor::Kind::Us, QString(),
                                               Air::youTone));
            QCOMPARE(quote->nameColor(), air.tone(Air::youTone));
            entry->setQuoted(Air::QuotedAuthor(Air::QuotedAuthor::Kind::Header,
                                               QStringLiteral("Amina")));
            QCOMPARE(quote->nameColor(), air.color(inks.meta));
            entry->setQuoted(Air::QuotedAuthor(Air::QuotedAuthor::Kind::Unconfirmed));
            QCOMPARE(quote->nameColor(), air.color(inks.meta));

            const ChatMessage::Ptr second =
                message(look, Air::replyHead(longer) + QStringLiteral("Ok"));
            layOut(*second, width);
            const AirQuote* const secondQuote = partOf<AirQuote>(*second);
            if (secondQuote == nullptr) {
                QFAIL("A reply has no quote");
            }
            const QRectF twoLines = secondQuote->boundingRect();
            QCOMPARE(twoLines.height(),
                     qreal(Space::s4 + label + Space::s2 + 2 * caption + Space::s4));
            QVERIFY(second->bubbleRect().width() <= AirBubble::widestOf(760, 1.0, 0.0));
            QVERIFY(twoLines.width() <= insideOf(*second).width());
        }
    }
    // Deleted here it says so in place of the words, on one line, and the bubble follows.
    ChatMessage::AirLook look = member(QStringLiteral("Bilal"), 4);
    const ChatMessage::Ptr entry = message(look, Air::replyHead(longer) + QStringLiteral("Ok"));
    layOut(*entry, width);
    const qreal before = entry->bubbleRect().width();
    QVERIFY(entry->setQuoteDeleted(true));
    QVERIFY(!entry->setQuoteDeleted(true));
    layOut(*entry, width);
    QVERIFY(entry->bubbleRect().width() < before);
    QCOMPARE(partOf<AirQuote>(*entry)->boundingRect().height(),
             qreal(Space::s4 + label + Space::s2 + caption + Space::s4));
    // And one that answers nothing has none.
    const ChatMessage::Ptr plain = message(look, QStringLiteral("Ok"));
    QVERIFY(!plain->setQuoteDeleted(true));
}

/**
 * @brief KHANDAQ (#102): who wrote what a forward carries stands on a line of its own over the
 * quote and the words, after the name and the private note, in the label type and the meta of its
 * bubble. The text shows the words alone; a copy and a screen reader take all of what travels, as
 * before.
 */
void TestAirEntryLayout::theWordsOfAForwardStandUnderALineOfTheirOwn()
{
    const qreal width = 600;
    const AirStyle& air = AirStyle::instance();
    const qreal label = air.lineHeight(AirTokens::TextRole::Label);
    const QString header = Air::forwardMark() + QStringLiteral("Forwarded from Amina\n");
    const QString words = QStringLiteral("See you at five");
    const QString said = AirStrings::text(AirStrings::Text::ForwardedFrom)
                             .arg(Names::isolate(QStringLiteral("Amina")));
    const ChatMessage::Ptr plain = message(ours(Air::EntryStatus::Sent), words);
    layOut(*plain, width);
    QCOMPARE(plain->textStart(), 0);
    QVERIFY(partOf<AirForwardLine>(*plain)->boundingRect().isEmpty());

    const ChatMessage::Ptr entry =
        message(forwarded(ours(Air::EntryStatus::Sent), QStringLiteral("Amina")), header + words);
    layOut(*entry, width);
    const auto* const line = partOf<AirForwardLine>(*entry);
    if (line == nullptr) {
        QFAIL("A forward has no line");
    }
    QCOMPARE(line->getSpokenText(), said);
    QCOMPARE(line->paintedColor(), air.color(Color::BubbleOwnMeta));
    const QRectF over = line->sceneBoundingRect();
    const Placed parts = placed(*entry);
    QCOMPARE(over.top(), insideOf(*entry).top());
    QCOMPARE(over.height(), label);
    QCOMPARE(parts.body.top(), over.bottom() + Space::s4);
    // As tall as the words alone; the header is not among them.
    QCOMPARE(parts.body.height(), placed(*plain).body.height());
    QVERIFY(insideOf(*entry).width() >= std::ceil(line->naturalWidth()));
    QCOMPARE(entry->textStart(), header.size());
    QCOMPARE(wordsOf(*entry)->getText(), header + words);
    QVERIFY(entry->spokenText().contains((header + words).simplified()));
    QVERIFY(!entry->spokenText().contains(said));

    // After the name and the private note, before the quote.
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("When do we meet");
    ChatMessage::AirLook look =
        forwarded(member(QStringLiteral("Bilal"), 4), QStringLiteral("Amina"));
    look.privateNote = AirStrings::text(AirStrings::Text::PrivateNoteToYou);
    const ChatMessage::Ptr heads = message(look, Air::replyHead(meta) + header + words);
    layOut(*heads, width, true);
    const QRectF name = heads->getContent(0)->sceneBoundingRect();
    const QRectF note = partOf<AirPrivateNote>(*heads)->sceneBoundingRect();
    const QRectF forward = partOf<AirForwardLine>(*heads)->sceneBoundingRect();
    const QRectF quote = partOf<AirQuote>(*heads)->sceneBoundingRect();
    QCOMPARE(note.top(), name.bottom() + Space::s2);
    QCOMPARE(forward.top(), note.bottom() + Space::s4);
    QCOMPARE(quote.top(), forward.bottom() + Space::s4);
    QCOMPARE(placed(*heads).body.top(), quote.bottom() + Space::s4);

    // An emoji that was forwarded is not a large one; an action and a header alone are words.
    const ChatMessage::Ptr emoji =
        message(ours(Air::EntryStatus::Sent), header + QStringLiteral("\U0001F44D"));
    QVERIFY(!emoji->isLargeEmoji());
    QVERIFY(emoji->textStart() > 0);
    const ChatMessage::Ptr alone = message(ours(Air::EntryStatus::Sent), header);
    QCOMPARE(alone->textStart(), 0);
    const ChatMessage::Ptr action =
        ChatMessage::createChatMessage(look, look.who, header + words, ChatMessage::ACTION,
                                       fiveOClock, Air::EntryMarks{}, *documents, *smileys,
                                       *settings, style);
    // KHANDAQ (inbox #113): whatever the chat reads, an action shows no line.
    QCOMPARE(action->textStart(), 0);
    QVERIFY(partOf<AirForwardLine>(*action)->getSpokenText().isEmpty());
    // KHANDAQ (inbox #113): a header the chat shows no line for (one that names us in Saved
    // Messages) is hidden all the same.
    const ChatMessage::Ptr hidden = message(ours(Air::EntryStatus::Sent), header + words);
    QCOMPARE(hidden->textStart(), header.size());
    QVERIFY(partOf<AirForwardLine>(*hidden)->getSpokenText().isEmpty());

    // A name too long for the bubble is cut on its one line.
    const QString longest =
        QStringLiteral("Abdurrahman ibn Muhammad al Kinani of the northern gate");
    const ChatMessage::Ptr longName = message(forwarded(ours(Air::EntryStatus::Sent), longest),
                                              Air::forwardMark() + QStringLiteral("Forwarded from ")
                                                  + longest + QLatin1Char('\n') + words);
    layOut(*longName, 260);
    const QRectF cut = partOf<AirForwardLine>(*longName)->boundingRect();
    QCOMPARE(cut.size(), QSizeF(insideOf(*longName).width(), label));

    // Long words are cut where they were without the header.
    const QString note300 = longNote(300);
    const ChatMessage::Ptr longWords = message(look, note300);
    const ChatMessage::Ptr longForward = message(look, header + note300);
    QVERIFY(longForward->showsTextStart());
    QCOMPARE(longForward->textStartEnd(), header.size() + longWords->textStartEnd());

    // From the right in a right-to-left interface.
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    const ChatMessage::Ptr mirrored =
        message(forwarded(ours(Air::EntryStatus::Sent), QStringLiteral("Amina")), header + words);
    layOut(*mirrored, width);
    QCOMPARE(partOf<AirForwardLine>(*mirrored)->sceneBoundingRect().right(),
             insideOf(*mirrored).right());
}

/** @brief KHANDAQ (#102): an edit may put the header of a forward over the words or take it off. */
void TestAirEntryLayout::anEditMakesAForwardAndUnmakesOne()
{
    const QString header = Air::forwardMark() + QStringLiteral("Forwarded from Amina\n");
    const QString words = QStringLiteral("See you at five");
    const ChatMessage::Ptr entry = message(ours(Air::EntryStatus::Sent), words);
    const auto* const line = partOf<AirForwardLine>(*entry);
    if (line == nullptr) {
        QFAIL("A message keeps no place for the line of a forward");
    }
    layOut(*entry, 600);
    const qreal before = entry->bubbleRect().height();
    // KHANDAQ (inbox #113): as the chat draws it again, the look it reads from the words first.
    entry->updateAuthor(forwarded(ours(Air::EntryStatus::Sent), QStringLiteral("Amina")));
    QVERIFY(entry->updateMessage(header + words, ChatMessage::NORMAL, Air::EntryMarks{}, *smileys));
    layOut(*entry, 600);
    QVERIFY(!line->getSpokenText().isEmpty());
    QCOMPARE(entry->textStart(), header.size());
    QVERIFY(entry->bubbleRect().height() > before);
    entry->updateAuthor(ours(Air::EntryStatus::Sent));
    QVERIFY(entry->updateMessage(words, ChatMessage::NORMAL, Air::EntryMarks{}, *smileys));
    layOut(*entry, 600);
    QVERIFY(line->getSpokenText().isEmpty());
    QCOMPARE(entry->textStart(), 0);
    QCOMPARE(entry->bubbleRect().height(), before);
}

/**
 * @brief A call and a place are not words: the body keeps 8 px clear of the meta, which stands
 * at the far end at the foot of the body.
 */
void TestAirEntryLayout::aBodyThatIsNotWordsKeepsClearOfTheMeta()
{
    for (const qreal width : {600.0, 240.0}) {
        const ChatMessage::Ptr call = ChatMessage::createCallEntry(
            QStringLiteral("Call, 4:12"), false, fiveOClock, *documents, *settings, style);
        layOut(*call, width);
        const Placed parts = placed(*call);
        QVERIFY(parts.lastLine.isNull());
        // The glyph stands on its plate, 36 px a side.
        QCOMPARE(parts.body.height(), qreal(Size::control));
        QCOMPARE(parts.time.right(), insideOf(*call).right());
        QCOMPARE(parts.time.bottom(), parts.body.bottom());
        QCOMPARE(parts.body.right(), parts.time.left() - Space::s8);
        QCOMPARE(parts.line.height(), bubbleHeight(parts.body.height()));
        QCOMPARE(call->bubbleRect().left(), qreal(Space::s16));
    }
    // A call of ours stands at the end edge.
    const ChatMessage::Ptr ourCall = ChatMessage::createCallEntry(
        QStringLiteral("No answer"), true, fiveOClock, *documents, *settings, style);
    layOut(*ourCall, 600);
    QCOMPARE(ourCall->bubbleRect().right(), 600.0 - Space::s16);
}

/**
 * @brief KHANDAQ (#102): a call stands at the end edge when its row says that we called, else at
 * the start edge: so does an answered one of a build before 0.2.99, whose row does not say.
 */
void TestAirEntryLayout::aCallStandsOnTheSideOfWhoCalled()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    const QString name = QStringLiteral("Amina");
    const QString length = QStringLiteral("Call duration: 47s");
    const SystemMessage::Args byUs = Air::answeredCallArgs(name, 47, length, Air::Caller::Us);
    const SystemMessage::Args byThem = Air::answeredCallArgs(name, 47, length, Air::Caller::Them);
    const SystemMessage::Args unanswered = Air::unansweredCallArgs(name);
    // Of older builds: the length in words, and the start of a call.
    const SystemMessage::Args olderAnswered = {name, length, QString(), QString()};
    const SystemMessage::Args olderStart = {name, QString(), QString(), QString()};
    struct Call
    {
        SystemMessageType type;
        SystemMessage::Args args;
        bool own;
    };
    const std::vector<Call> calls = {
        {SystemMessageType::callEnd, olderAnswered, false},
        {SystemMessageType::unexpectedCallEnd, olderAnswered, false},
        {SystemMessageType::callEnd, byUs, true},
        {SystemMessageType::unexpectedCallEnd, byUs, true},
        {SystemMessageType::callEnd, byThem, false},
        {SystemMessageType::unexpectedCallEnd, byThem, false},
        {SystemMessageType::incomingCall, unanswered, false},
        {SystemMessageType::outgoingCall, unanswered, true},
        {SystemMessageType::outgoingCall, olderStart, true},
        {SystemMessageType::incomingCall, olderStart, false},
    };

    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        FriendList friends;
        GroupList groups;
        SessionChatLog log(*core, friends, groups);
        QDateTime when(QDate(2026, 11, 28), QTime(12, 0));
        for (const Call& call : calls) {
            SystemMessage row;
            row.messageType = call.type;
            row.timestamp = when;
            row.args = call.args;
            log.addSystemMessage(row);
            when = when.addSecs(600);
        }
        ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages,
                              nullptr, ChatWidget::Kind::Person);
        transcript.resize(560, 800);
        transcript.show();
        QVERIFY(QTest::qWaitForWindowExposed(&transcript));
        const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
        // The day, then the calls.
        QCOMPARE(lines.size(), calls.size() + 1);
        for (size_t i = 0; i < calls.size(); ++i) {
            const ChatLine::Ptr line = lines[i + 1];
            QVERIFY(line);
            QCOMPARE(line->isOwn(), calls[i].own);
            const bool atTheRight = calls[i].own != rightToLeft;
            QTRY_COMPARE_WITH_TIMEOUT(atTheRight
                                          ? transcript.sceneRect().width()
                                                - line->bubbleRect().right()
                                          : line->bubbleRect().left(),
                                      qreal(Space::s16), 5000);
        }
    }
}

/**
 * @brief KHANDAQ (#102): the map of a place fills its bubble from edge to edge, which is as wide as
 * it; the words under it keep 12 px off the sides, and the time ends the line of the coordinates,
 * on its baseline. A name over it keeps its padding.
 */
void TestAirEntryLayout::aPlaceFillsItsBubbleWithItsMap()
{
    const ChatMessage::Ptr place = message(member(QStringLiteral("Amina"), 2),
                                           QStringLiteral("khandaq-location:55.75580,37.61730"));
    const auto* const card = qobject_cast<const AirLocationCard*>(place->getContent(1));
    if (card == nullptr) {
        QFAIL("The place has no card");
    }
    for (const bool named : {false, true}) {
        layOut(*place, 600, named);
        const Placed parts = placed(*place);
        const QRectF bubble = place->bubbleRect();
        QCOMPARE(bubble.left(), qreal(Space::s16));
        QCOMPARE(bubble.width(), qreal(Air::LocationMap::width));
        QCOMPARE(parts.body.left(), bubble.left());
        QCOMPARE(parts.body.width(), bubble.width());
        const qreal over = parts.body.top() - bubble.top();
        if (named) {
            const QRectF name = place->getContent(0)->sceneBoundingRect();
            QCOMPARE(name.topLeft(), insideOf(*place).topLeft());
            QCOMPARE(parts.body.top(), name.bottom() + Space::s2);
        } else {
            QCOMPARE(over, 0.0);
        }
        QCOMPARE(bubble.height(), std::ceil(over + parts.body.height() + Space::s6));
        QCOMPARE(parts.time.right(), bubble.right() - Space::s12);
        QVERIFY(std::abs(parts.timeBaseline - (parts.body.top() + card->lastBaseline())) < 0.01);
        QVERIFY(place->plateItem() == nullptr);
        QVERIFY(place->veilItem() == nullptr);
    }
}

/**
 * @brief KHANDAQ (#102): an album without words fills its bubble from edge to edge and is cut by
 * its outline. Its meta stands over it on one plate, 6 px from the bottom and the end edge, in the
 * colours of what stands over a picture; what covers it while it is selected stands between them.
 */
void TestAirEntryLayout::anAlbumFillsItsBubbleAndItsMetaStandsOverIt()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const AirStyle& air = AirStyle::instance();
    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        const ChatMessage::Ptr entry =
            album(*core->getCoreFile(), ours(Air::EntryStatus::Seen), QString());
        entry->setRunPlace(runOfOne());
        layOut(*entry, 600);
        const Placed parts = placed(*entry);
        const QRectF bubble = entry->bubbleRect();
        QCOMPARE(bubble.width(), qreal(AirAlbumGrid::gridWidth));
        QCOMPARE(parts.body, bubble);
        QCOMPARE(rightToLeft ? bubble.left() : 600.0 - bubble.right(), qreal(Space::s16));

        const AirBubbleItem* const bubbleItem = entry->bubbleItem();
        const AirBubbleItem* const plate = entry->plateItem();
        const AirBubbleItem* const veil = entry->veilItem();
        if (bubbleItem == nullptr || plate == nullptr || veil == nullptr) {
            QFAIL("The album has no bubble, no plate or no veil");
        }
        const QRectF box = plate->box();
        QCOMPARE(bubble.bottom() - box.bottom(), qreal(Space::s6));
        QCOMPARE(rightToLeft ? box.left() - bubble.left() : bubble.right() - box.right(),
                 qreal(Space::s6));
        QCOMPARE(plate->corners().topLeft, box.height() / 2);
        QCOMPARE(plate->fill(), air.color(Color::MediaShade));
        const QRectF inside = box.adjusted(Space::s6, Space::s2, -Space::s6, -Space::s2);
        QVERIFY(inside.adjusted(-0.01, -0.01, 0.01, 0.01).contains(parts.time));
        QVERIFY(inside.adjusted(-0.01, -0.01, 0.01, 0.01).contains(parts.mark));
        const auto* const time = qobject_cast<const AirLabel*>(entry->getContent(2));
        const auto* const mark = qobject_cast<const AirMark*>(entry->getContent(3));
        if (time == nullptr || mark == nullptr) {
            QFAIL("The album has no time or no mark");
        }
        QCOMPARE(time->paintedColor(), air.color(Color::FixedWhite));
        QCOMPARE(mark->paintedColor(), air.color(Color::MediaSeen));

        QCOMPARE(veil->box(), bubble);
        QVERIFY(veil->corners() == bubbleItem->corners());
        QCOMPARE(veil->fill().alpha(), 0);
        const ChatLineContent* const body = entry->getContent(1);
        QVERIFY(bubbleItem->zValue() < body->zValue());
        QVERIFY(body->zValue() < veil->zValue());
        QVERIFY(veil->zValue() < plate->zValue());
        QVERIFY(plate->zValue() < time->zValue());
        QCOMPARE(time->zValue(), mark->zValue());

        const auto* const proxy = qobject_cast<const ChatLineContentProxy*>(body);
        if (proxy == nullptr) {
            QFAIL("The album has no grid");
        }
        const QImage shot = proxy->getWidget()->grab().toImage();
        QCOMPARE(shot.pixelColor(0, 0).alpha(), 0);
        QCOMPARE(shot.pixelColor(shot.width() - 1, 0).alpha(), 0);
        QCOMPARE(shot.pixelColor(0, shot.height() - 1).alpha(), 0);
        QCOMPARE(shot.pixelColor(20, 2).alpha(), 255);
    }
}

/**
 * @brief KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plate of the time over an album without
 * a caption is told to its grid, where the line stands it, and the marks of the cells keep clear of
 * it; under a caption the time stands under the grid and is no plate over it.
 */
void TestAirEntryLayout::theTimeOverAnAlbumIsAPlateItsCellsKeepClearOf()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool captioned : {false, true}) {
            const ChatMessage::Ptr entry = album(*core->getCoreFile(), ours(Air::EntryStatus::Seen),
                                                 captioned ? QStringLiteral("At the sea") : QString());
            entry->setRunPlace(runOfOne());
            layOut(*entry, 600);
            QCoreApplication::processEvents();
            const ChatLineContent* const body = entry->getContent(1);
            const auto* const proxy = qobject_cast<const ChatLineContentProxy*>(body);
            const auto* const grid = proxy ? qobject_cast<const AirAlbumGrid*>(proxy->getWidget()) : nullptr;
            if (grid == nullptr) {
                QFAIL("The album has no grid");
            }
            if (captioned) {
                QVERIFY2(grid->timePlate().isEmpty(), "the time under a caption is a plate over the grid");
                continue;
            }
            const AirBubbleItem* const plate = entry->plateItem();
            if (plate == nullptr) {
                QFAIL("The album has no plate under its time");
            }
            const QRectF time = plate->box().translated(-body->pos());
            QCOMPARE(grid->timePlate(), time);
            int under = 0;
            for (const FileTransferWidget* const cell : grid->findChildren<FileTransferWidget*>()) {
                const QRectF mine = time.translated(-QPointF(cell->pos()));
                if (!mine.intersects(QRectF(QPointF(), QSizeF(cell->geometry().size())))) {
                    continue;
                }
                ++under;
                const Air::Album::PlacedMarks placed = cell->placedCellMarks();
                QVERIFY2(placed.mark.isEmpty() || !placed.mark.intersects(mine),
                         "the time covers the mark of a cell");
            }
            QVERIFY2(under > 0, "the time stands over no cell");
        }
    }
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

/**
 * @brief KHANDAQ (#102): the caption of an album stands in its bubble under the grid, 12 px off the
 * sides, and the time of it all ends the last line of the words as of a text; words that run the
 * other way have it under them. Nothing stands over the grid then.
 */
void TestAirEntryLayout::theCaptionOfAnAlbumStandsInItsBubble()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const QString arabic = QStringLiteral("\u0639\u0646\u062F \u0627\u0644\u0628\u062D\u0631");
    for (const QString& caption : {QStringLiteral("At the sea"), arabic}) {
        const ChatMessage::Ptr entry =
            album(*core->getCoreFile(), member(QStringLiteral("Amina"), 2), caption);
        layOut(*entry, 600);
        const Placed parts = placed(*entry);
        const QRectF bubble = entry->bubbleRect();
        QVERIFY(entry->plateItem() == nullptr);
        QVERIFY(entry->veilItem() == nullptr);
        QCOMPARE(bubble.width(), qreal(AirAlbumGrid::gridWidth));
        QCOMPARE(parts.body.topLeft(), bubble.topLeft());
        QCOMPARE(parts.body.width(), bubble.width());
        int grid = 0;
        std::ignore = Air::Album::drawnCells(3, AirAlbumGrid::gridWidth, false, &grid);
        QVERIFY(parts.body.height() > grid + Space::s6);
        QCOMPARE(parts.time.right(), bubble.right() - Space::s12);
        const ChatLineContent* const body = entry->getContent(1);
        if (caption == arabic) {
            QCOMPARE(parts.time.top(), parts.body.bottom());
            QCOMPARE(bubble.bottom(), std::ceil(parts.time.bottom() + Space::s6));
        } else {
            const qreal wordsBaseline = parts.body.top() + body->lastBaseline();
            QVERIFY(std::abs(parts.timeBaseline - wordsBaseline) < 0.01);
            QCOMPARE(bubble.bottom(), parts.body.bottom() + Space::s6);
        }
    }
}

/**
 * @brief KHANDAQ (#102; inbox #170 and #177, docs/MEDIA-BOX.md): a picture narrower than 3:4 takes
 * the box of 3:4, 300 wide whatever its pixels, and fills its bubble from edge to edge, its middle
 * shown; the words under it stand in a row. It stood at its own size in the middle of the least
 * bubble, on its plate, the words under it one under the other.
 */
void TestAirEntryLayout::aNarrowPictureTakesTheBoxOfThreeByFour()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("tower.png"));
    QImage tower(40, 200, QImage::Format_RGB32);
    tower.fill(Qt::red);
    QVERIFY(tower.save(path));
    ToxFile file(1, 0, QStringLiteral("tower.png"), path,
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;
    const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
        member(QStringLiteral("Amina"), 2), *core->getCoreFile(), file, fiveOClock,
        Air::EntryMarks{}, *documents, *smileys, *settings, style, messages);
    const auto* const proxy = qobject_cast<const ChatLineContentProxy*>(entry->getContent(1));
    QWidget* const card = proxy ? proxy->getWidget() : nullptr;
    const QWidget* const picture =
        card ? card->findChild<QWidget*>(QStringLiteral("filePreview")) : nullptr;
    if (picture == nullptr) {
        QFAIL("The picture has no entry");
    }
    entry->setRunPlace(runOfOne());
    layOut(*entry, 600);
    card->grab();
    QTRY_VERIFY_WITH_TIMEOUT(picture->isVisibleTo(card), 5000);
    layOut(*entry, 600);

    std::vector<const AirButton*> actions;
    int widest = 0;
    for (const AirButton* const button : card->findChildren<AirButton*>()) {
        if (button->isVisibleTo(card)) {
            actions.push_back(button);
            widest = std::max(widest, button->width());
        }
    }
    QCOMPARE(actions.size(), size_t{2});
    QCOMPARE(actions.back()->pos().y(), actions.front()->pos().y());
    QVERIFY(widest < Air::MediaBox::widest);
    QCOMPARE(card->width(), Air::MediaBox::widest);
    QCOMPARE(entry->bubbleRect().width(), qreal(card->width()));
    QCOMPARE(picture->size(), QSize(Air::MediaBox::widest, Air::MediaBox::highest));
    QCOMPARE(picture->pos(), QPoint(0, 0));

    // The picture from edge to edge, cut by the outline of its bubble at its corners only.
    const QImage shot = card->grab().toImage();
    QCOMPARE(shot.pixelColor(0, 0).alpha(), 0);
    QCOMPARE(shot.pixelColor(4, 100).rgba(), QColor(Qt::red).rgba());
    QCOMPARE(shot.pixelColor(shot.width() - 5, 100).rgba(), QColor(Qt::red).rgba());
    QCOMPARE(shot.pixelColor(shot.width() / 2, 100).rgba(), QColor(Qt::red).rgba());
}

/**
 * @brief KHANDAQ (#102): the glyph of a file and that of a call stand on the plate of their bubble,
 * 36 px a side, of our side and of theirs, in both themes.
 */
void TestAirEntryLayout::theGlyphsOfFilesAndCallsStandOnThePlateOfTheirBubble()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    for (const bool dark : {true, false}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        for (const bool own : {true, false}) {
            const AirBubble::Inks inks =
                AirBubble::inksOf(own ? AirBubble::Fill::Own : AirBubble::Fill::Other);
            const QRgb plate = AirStyle::instance().color(inks.plate).rgba();
            ToxFile file(1, 0, QStringLiteral("a.pdf"), QString(), 2048,
                         own ? ToxFile::SENDING : ToxFile::RECEIVING);
            const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
                own ? ours(Air::EntryStatus::Sent) : member(QStringLiteral("Amina"), 2),
                *core->getCoreFile(), file, fiveOClock, Air::EntryMarks{}, *documents, *smileys,
                *settings, style, messages);
            layOut(*entry, 600);
            const auto* const proxy =
                qobject_cast<const ChatLineContentProxy*>(entry->getContent(1));
            if (proxy == nullptr) {
                QFAIL("The file has no entry");
            }
            const QImage shot = proxy->getWidget()->grab().toImage();
            QCOMPARE(shot.pixelColor(Size::control / 2, 3).rgba(), plate);

            const ChatMessage::Ptr call = ChatMessage::createCallEntry(
                QStringLiteral("Call, 4:12"), own, fiveOClock, *documents, *settings, style);
            layOut(*call, 600);
            QImage line(Size::control, Size::control, QImage::Format_ARGB32_Premultiplied);
            line.fill(Qt::transparent);
            QPainter painter(&line);
            call->getContent(1)->paint(&painter, nullptr, nullptr);
            painter.end();
            QCOMPARE(line.pixelColor(Size::control / 2, 3).rgba(), plate);
            QCOMPARE(line.pixelColor(0, 0).alpha(), 0);
        }
    }
}

/**
 * @brief A file entry keeps clear of the meta too: as wide as its line, the meta stands 8 px after
 * it at its foot; one that fills the widest bubble has it on a line of its own under it.
 */
void TestAirEntryLayout::aFileEntryKeepsClearOfTheMeta()
{
    // A file entry needs the files of a core: one that is never started or told of a node, so it
    // stays off every network.
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const QString longName = QStringLiteral("Everything we take along to the lake.pdf");
    for (const QString& name : {QStringLiteral("a.pdf"), longName}) {
        ToxFile file(1, 0, name, QString(), 2048, ToxFile::RECEIVING);
        file.status = ToxFile::FINISHED;
        const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
            member(QStringLiteral("Amina"), 2), *core->getCoreFile(), file, fiveOClock,
            Air::EntryMarks{}, *documents, *smileys, *settings, style, messages);
        const auto* const card = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
        QVERIFY(card);
        layOut(*entry, 400);
        const Placed parts = placed(*entry);
        // Nothing of the room of its proxy is left under the card in a bubble.
        QCOMPARE(parts.body.height(), qreal(card->getWidget()->height()));
        QCOMPARE(parts.body.topLeft(), insideOf(*entry).topLeft());
        QCOMPARE(parts.time.right(), insideOf(*entry).right());
        if (name == longName) {
            QCOMPARE(parts.body.width(), insideOf(*entry).width());
            QCOMPARE(entry->bubbleRect().width(), AirBubble::widestOf(400, 1.0, 0.0));
            QCOMPARE(parts.time.top(), parts.body.bottom());
            QCOMPARE(parts.line.height(),
                     bubbleHeight(parts.body.height() + parts.time.height()));
        } else {
            QCOMPARE(parts.body.right(), parts.time.left() - Space::s8);
            QCOMPARE(parts.time.bottom(), parts.body.bottom());
            QCOMPARE(parts.line.height(), bubbleHeight(parts.body.height()));
        }
    }
}

/**
 * @brief KHANDAQ (28.11.2026): a file sent as a reply (SPEC 28.11, item 2) shows the quote above
 * its card as a text reply shows it above its words, and is said "In reply to" as a text is. A
 * file whose reply comes after it was drawn takes the quote then; one without takes no room for it.
 */
void TestAirEntryLayout::aFileSentAsAReplyHasItsQuoteAboveTheCard()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("A1B2C3D4");
    meta.timeMs = 1795867200000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    ToxFile file(1, 0, QStringLiteral("voice_1A2B3C4D.file.m4a"), QString(), 2048, ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;
    file.replyHeader = Air::replyHead(meta);
    ChatMessage::AirLook bilal = member(QStringLiteral("Bilal"), 4);
    bilal.quoted =
        Air::QuotedAuthor(Air::QuotedAuthor::Kind::Header, QStringLiteral("Amina"));
    const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
        bilal, *core->getCoreFile(), file, fiveOClock, Air::EntryMarks{}, *documents, *smileys,
        *settings, style, messages);
    QVERIFY(qobject_cast<ChatLineContentProxy*>(entry->getContent(1)));
    const AirQuote* const quote = partOf<AirQuote>(*entry);
    QVERIFY(quote);
    layOut(*entry, 600);
    const QRectF plate = quote->sceneBoundingRect();
    const Placed parts = placed(*entry);
    QVERIFY(plate.height() > 0);
    QCOMPARE(plate.left(), insideOf(*entry).left());
    QCOMPARE(parts.body.top(), plate.bottom() + Space::s4);
    QVERIFY(parts.body.right() <= parts.time.left() - Space::s8
            || parts.time.top() >= parts.body.bottom());
    QVERIFY2(entry->spokenText().contains(
                 AirStrings::spokenQuote(bilal.quoted, QStringLiteral("See you at five"))),
             qPrintable(entry->spokenText()));

    ToxFile plain = file;
    plain.replyHeader.clear();
    const ChatMessage::Ptr later = ChatMessage::createFileTransferMessage(
        bilal, *core->getCoreFile(), plain, fiveOClock, Air::EntryMarks{}, *documents, *smileys,
        *settings, style, messages);
    layOut(*later, 600);
    // The part is checked before it is read: GCC's -Wnull-dereference (an error in the strict Windows
    // build) takes partOf's cast for one that may give null.
    const AirQuote* const hidden = partOf<AirQuote>(*later);
    QVERIFY(hidden);
    QVERIFY(hidden->boundingRect().isEmpty());
    const qreal without = later->sceneBoundingRect().height();
    QVERIFY(!later->spokenText().contains(QStringLiteral("Amina")));
    QVERIFY(later->updateFileReply(file.replyHeader));
    layOut(*later, 600);
    QCOMPARE(later->sceneBoundingRect().height(), entry->sceneBoundingRect().height());
    QVERIFY(later->sceneBoundingRect().height() > without);
    QVERIFY(!later->updateFileReply(file.replyHeader));
}

/**
 * @brief KHANDAQ (inbox #44): the words a member sends with a photo stand in the photo's run, the
 * author named once over both, as the phones draw a caption in the photo's bubble
 * (Air::isCaption); a photo after them goes on in the run, and so do words within five minutes
 * (KHANDAQ #102: a run is whatever one author sends, five minutes and a day apart at most). The
 * picture of the transcript goes to KHANDAQ_TRANSCRIPT_SHOTS when it names a folder.
 */
void TestAirEntryLayout::aCaptionStandsInThePhotosRun()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const auto keyOf = [](uint8_t fill) {
        uint8_t bytes[ToxPk::size];
        std::fill(std::begin(bytes), std::end(bytes), fill);
        return ToxPk(bytes);
    };
    const QString bilalName = QStringLiteral("Bilal Rahman");
    const ToxPk amina = keyOf(0x11);
    const ToxPk bilal = keyOf(0x22);
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");

    for (const bool dark : {false, true}) {
        if (dark && folder.isEmpty()) {
            break;
        }
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        FriendList friends;
        GroupList groups;
        friends.addFriend(1, amina, *settings)->setName(QStringLiteral("Amina"));
        friends.addFriend(2, bilal, *settings)->setName(bilalName);
        SessionChatLog log(*core, friends, groups);
        const auto said = [&log](const ToxPk& author, const QString& words, const QDateTime& when) {
            Message message;
            message.content = words;
            message.isAction = false;
            message.timestamp = when;
            log.onMessageReceived(author, message);
        };
        // A photo comes in its file entry, dated as it comes.
        const auto photo = [&log, &bilal, &dir](uint32_t number, const QColor& color) {
            const QString name = QStringLiteral("IMG_000%1.png").arg(number);
            const QString path = dir.filePath(name);
            QImage picture(480, 320, QImage::Format_RGB32);
            picture.fill(color);
            QPainter painter(&picture);
            painter.fillRect(QRect(0, 200, 480, 120), color.darker(160));
            painter.end();
            QVERIFY2(picture.save(path), qPrintable(path));
            ToxFile file(number, 2, name, path, static_cast<uint64_t>(QFileInfo(path).size()),
                         ToxFile::RECEIVING);
            log.onFileUpdated(bilal, file);
            file.status = ToxFile::FINISHED;
            log.onFileUpdated(bilal, file);
        };
        said(amina, QStringLiteral("Did you get to the lake?"),
             QDateTime::currentDateTime().addSecs(-60));
        photo(1, QColor(0x4f, 0x8a, 0xc9));
        said(bilal, QStringLiteral("We are here, the water is warm"),
             QDateTime::currentDateTime().addSecs(1));
        photo(2, QColor(0x5d, 0xa0, 0x6b));
        said(bilal, QStringLiteral("Come at five, the boat waits for us"),
             QDateTime::currentDateTime().addSecs(30));

        ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages,
                              nullptr, ChatWidget::Kind::Group);
        transcript.resize(560, 1100);
        transcript.show();
        QVERIFY(QTest::qWaitForWindowExposed(&transcript));
        // ChatWidget keeps its scene under a name of its own.
        QGraphicsScene* const stage = transcript.QGraphicsView::scene();
        // The names that show: Bilal's over the first photo, and nothing more in his run.
        const auto shownNames = [stage](const QString& name) {
            int shown = 0;
            for (QGraphicsItem* const item : stage->items()) {
                if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                    continue;
                }
                const auto* const label = qobject_cast<AirLabel*>(static_cast<ChatLineContent*>(item));
                if (label && label->getText() == name) {
                    ++shown;
                }
            }
            return shown;
        };
        QTRY_COMPARE_WITH_TIMEOUT(shownNames(QStringLiteral("Amina")), 1, 5000);
        QTRY_COMPARE_WITH_TIMEOUT(shownNames(bilalName), 1, 5000);

        // KHANDAQ (#102): once the photo over it is there, the caption goes on in its bubble, as
        // wide as it, right under it, with the time of both; the others stand for themselves.
        std::vector<ChatLine::Ptr> entries;
        size_t captionAt = 0;
        for (const ChatLine::Ptr& line : transcript.spokenLines()) {
            if (line->getLayout() != ChatLine::Layout::AirEntry) {
                continue;
            }
            if (line->spokenText().contains(QStringLiteral("the water is warm"))) {
                captionAt = entries.size();
            }
            entries.push_back(line);
        }
        QCOMPARE(entries.size(), size_t{5});
        QVERIFY(captionAt > 0);
        const ChatLine::Ptr photoLine = entries[captionAt - 1];
        const ChatLine::Ptr captionLine = entries[captionAt];
        QTRY_VERIFY_WITH_TIMEOUT(photoLine->goesOnInCaption(), 5000);
        QTRY_VERIFY_WITH_TIMEOUT(captionLine->standsUnderPhoto(), 5000);
        const QRectF photoBox = photoLine->bubbleRect();
        const QRectF captionBox = captionLine->bubbleRect();
        QCOMPARE(captionBox.left(), photoBox.left());
        QCOMPARE(captionBox.width(), photoBox.width());
        QCOMPARE(captionLine->sceneBoundingRect().top(), photoLine->sceneBoundingRect().bottom());
        const AirBubbleItem* const photoBubble = photoLine->bubbleItem();
        const AirBubbleItem* const captionBubble = captionLine->bubbleItem();
        if (photoBubble == nullptr || captionBubble == nullptr) {
            QFAIL("A photo or its caption has no bubble");
        }
        QCOMPARE(photoBubble->corners().bottomLeft, 0.0);
        QCOMPARE(photoBubble->corners().bottomRight, 0.0);
        QCOMPARE(captionBubble->corners().topLeft, 0.0);
        QCOMPARE(captionBubble->corners().topRight, 0.0);
        QVERIFY(!photoLine->getContent(2)->isVisible());
        QVERIFY(captionLine->getContent(2)->isVisible());
        for (size_t at = 0; at < entries.size(); ++at) {
            QCOMPARE(entries[at]->goesOnInCaption(), at + 1 == captionAt);
            QCOMPARE(entries[at]->standsUnderPhoto(), at == captionAt);
        }
        if (folder.isEmpty()) {
            continue;
        }
        QVERIFY(QDir().mkpath(folder));
        // The pictures come in off the window's thread.
        QTest::qWait(1500);
        qreal bottom = 0;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() == ChatLineContent::ChatLineContentType && item->isVisible()) {
                bottom = std::max(bottom, item->sceneBoundingRect().bottom());
            }
        }
        const QRectF area(0, 0, transcript.viewport()->width(), bottom + Space::s8);
        const qreal scale = 2;
        QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                     QImage::Format_ARGB32_Premultiplied);
        image.setDevicePixelRatio(scale);
        image.fill(AirStyle::instance().color(Color::Bg));
        QPainter painter(&image);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::TextAntialiasing);
        stage->render(&painter, area, area);
        painter.end();
        const QString path = QDir(folder).filePath(
            QStringLiteral("caption-%1.png").arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
        QVERIFY2(image.save(path), qPrintable(path));
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief Inbox #125 (Windows 0.2.98): only the top of a photo we sent stood over the field. A
 * photo we send shows whole at the foot of the log once its picture is read, which makes its entry
 * taller after the log went to its end.
 */
void TestAirEntryLayout::aPhotoWeSendShowsWholeAtTheFootOfTheLog()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x11});
    const ToxPk amina(bytes);
    const ToxPk self = core->getSelfPublicKey();
    FriendList friends;
    GroupList groups;
    friends.addFriend(1, amina, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog log(*core, friends, groups);
    for (int i = 0; i < 30; ++i) {
        Message message;
        message.content = QStringLiteral("Line %1 of what came before the photo").arg(i);
        message.isAction = false;
        message.timestamp = QDateTime::currentDateTime().addSecs(i - 60);
        log.onMessageReceived(i % 2 ? self : amina, message);
    }

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Person);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QScrollBar* const bar = transcript.verticalScrollBar();
    QTRY_VERIFY_WITH_TIMEOUT(bar->maximum() > 0 && bar->value() == bar->maximum(), 5000);

    const QString path = dir.filePath(QStringLiteral("IMG_0125.png"));
    QImage picture(1200, 900, QImage::Format_RGB32);
    picture.fill(QColor(0x1f, 0x2a, 0x55));
    QVERIFY2(picture.save(path), qPrintable(path));
    ToxFile file(7, 1, QFileInfo(path).fileName(), path,
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::SENDING);
    log.onFileUpdated(self, file);
    file.status = ToxFile::TRANSMITTING;
    log.onFileUpdated(self, file);

    const auto photoLine = [&transcript]() -> ChatLine::Ptr {
        const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
        return lines.empty() ? ChatLine::Ptr() : lines.back();
    };
    QTRY_VERIFY_WITH_TIMEOUT(photoLine() && photoLine()->isOwn(), 5000);
    const auto foot = [&transcript]() {
        return transcript.mapToScene(QPoint(0, transcript.viewport()->height())).y();
    };
    // The picture is read off the window's thread once the entry is drawn; then it is as tall as
    // the photo, and the whole of it stands in view.
    QTRY_VERIFY_WITH_TIMEOUT(photoLine()->sceneBoundingRect().height() > 150, 5000);
    QTRY_VERIFY_WITH_TIMEOUT(photoLine()->sceneBoundingRect().bottom() <= foot() + 0.5, 3000);
    QCOMPARE(bar->value(), bar->maximum());
    QVERIFY2(photoLine()->sceneBoundingRect().bottom() <= foot() + 0.5,
             qPrintable(QStringLiteral("photo %1..%2, view ends at %3")
                            .arg(photoLine()->sceneBoundingRect().top())
                            .arg(photoLine()->sceneBoundingRect().bottom())
                            .arg(foot())));
}

/**
 * @brief KHANDAQ (parity 28.11.2026): in the list of chats the row of a group says who wrote its
 * last entry ("Bilal Rahman: Photo"), and a photo or a video reads as one, not as "File:
 * IMG_0412.jpg", as on the phones. Our own entry in a group stands alone, after its mark. The rows
 * read their entries as AirSource does; the picture goes to KHANDAQ_TRANSCRIPT_SHOTS when it names
 * a folder.
 */
void TestAirEntryLayout::theListNamesWhoWroteLastInAGroupAndAPhotoByItsKind()
{
    const auto row = [](const QString& id, Air::EntryKind kind, const QString& title,
                        const QString& preview, qint64 activity, int tone) {
        Air::Entry entry;
        entry.id = id;
        entry.kind = kind;
        entry.title = title;
        entry.reach = kind == Air::EntryKind::Group ? Air::Reach::group(3) : Air::Reach::direct();
        entry.preview = preview;
        entry.activity = activity;
        entry.tone = tone;
        entry.timeText = QStringLiteral("14:%1").arg(activity / 100, 2, 10, QLatin1Char('0'));
        return entry;
    };
    Air::Entry photo = row(QStringLiteral("c:") + QString(64, QLatin1Char('1')),
                           Air::EntryKind::Group, QStringLiteral("Weekend camp"),
                           AirStrings::groupRowWords(
                               AirStrings::fileWords(QStringLiteral("IMG_0412.jpg")),
                               QStringLiteral("Bilal Rahman"), QString(64, QLatin1Char('B'))),
                           5000, 3);
    photo.unreadCount = 2;
    Air::Entry video = row(QStringLiteral("f:") + QString(64, QLatin1Char('A')),
                           Air::EntryKind::Direct, QStringLiteral("Amina"),
                           AirStrings::fileWords(QStringLiteral("VID_20261128_1405.mp4")), 4000, 2);
    video.unreadCount = 1;
    // Ours: the words alone, after the mark.
    Air::Entry ours = row(QStringLiteral("c:") + QString(64, QLatin1Char('2')),
                          Air::EntryKind::Group, QStringLiteral("Thursday circle"),
                          AirStrings::messageWords(QStringLiteral("The tent is in the car")), 3000,
                          5);
    ours.lastDelivery = Air::Delivery::Delivered;
    // An author the group did not know yet: the fallback label, as over the entry.
    const QString unknownKey =
        QStringLiteral("9C41D7E2A0B35F68C1D24E7A9B03F5C6D8E1A2B4C6D8E0F1A3B5C7D9E1F3A5B7");
    const Air::Entry unnamed = row(
        QStringLiteral("c:") + QString(64, QLatin1Char('3')), Air::EntryKind::Group,
        QStringLiteral("Book club"),
        AirStrings::groupRowWords(AirStrings::messageWords(QStringLiteral("Chapter four next")),
                                  unknownKey, unknownKey),
        2000, 1);
    // KHANDAQ (names, 30.11.2026): the name isolated before the words (NAMES.md §6.2).
    QCOMPARE(photo.preview, Names::isolate(QStringLiteral("Bilal Rahman")) + QStringLiteral(": Photo"));
    QCOMPARE(video.preview, QStringLiteral("Video"));
    QCOMPARE(ours.preview, QStringLiteral("The tent is in the car"));
    QCOMPARE(unnamed.preview,
             Names::isolate(QStringLiteral("Member #F3A5B7")) + QStringLiteral(": Chapter four next"));

    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        return;
    }
    QVERIFY(QDir().mkpath(folder));
    const QVector<Air::Entry> rows{photo, video, ours, unnamed};
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        AirListView list;
        list.resize(352, 300);
        list.show();
        list.setSnapshot(Air::build(rows, {}, {}, Air::Filter::All, QString()), QString());
        // The rows come in as they fade in.
        QTest::qWait(600);
        const qreal scale = 2;
        QImage image(list.size() * scale, QImage::Format_ARGB32_Premultiplied);
        image.setDevicePixelRatio(scale);
        image.fill(AirStyle::instance().color(Color::Bg));
        QPainter painter(&image);
        list.render(&painter, QPoint(), QRegion(), QWidget::DrawChildren);
        painter.end();
        const QString path = QDir(folder).filePath(
            QStringLiteral("list-row-%1.png")
                .arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
        QVERIFY2(image.save(path), qPrintable(path));
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief KHANDAQ (K-01, 29.11.2026, inbox #72): an entry a member relayed whose author nothing
 * proved says "Author not confirmed" in ink-2 over its words, opens no menu, and stands in a run
 * of its own, apart from the entries of the author it names, as on iOS; the row of the group in
 * the list names it so too. The author's own copy names it: their name, their tone, their menu,
 * and their run.
 */
void TestAirEntryLayout::anEntryWhoseAuthorNothingProvedNamesNobody()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x22});
    const ToxPk bilal(bytes);
    const QString bilalName = QStringLiteral("Bilal Rahman");
    const QString nobody = QStringLiteral("Author not confirmed");
    FriendList friends;
    GroupList groups;
    friends.addFriend(2, bilal, *settings)->setName(bilalName);
    SessionChatLog log(*core, friends, groups);
    // A minute apart on one day: one run, once the author is proved.
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    Message live;
    live.content = QStringLiteral("Who brings the water?");
    live.isAction = false;
    live.timestamp = noon;
    log.onMessageReceived(bilal, live);
    Message relayed;
    relayed.content = QStringLiteral("I bring the water");
    relayed.isAction = false;
    relayed.timestamp = noon.addSecs(60);
    relayed.wireId = Air::groupWireId(0x0A0B0C0D);
    log.onRelayedMessageReceived(bilal, bilalName, relayed, true);
    const ChatLogIdx relayedIdx{1};
    QVERIFY(log.at(relayedIdx).isAuthorUnconfirmed());
    const QString words = AirStrings::messageWords(relayed.content);
    QCOMPARE(AirSource::rowWords(log.at(relayedIdx), true, words),
             Names::isolate(QStringLiteral("Author not confirmed"))
                 + QStringLiteral(": I bring the water"));

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto labelsWith = [stage](const QString& text) {
        std::vector<AirLabel*> found;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const label = qobject_cast<AirLabel*>(static_cast<ChatLineContent*>(item));
            if (label && label->getText() == text) {
                found.push_back(label);
            }
        }
        return found;
    };
    QTRY_COMPARE_WITH_TIMEOUT(labelsWith(nobody).size(), size_t{1}, 5000);
    QCOMPARE(labelsWith(bilalName).size(), size_t{1});
    // The label is followed by a QPointer, to see that the proof names this one; it is read once
    // each time, and checked: GCC's -Wnull-dereference (an error in the strict Windows build)
    // cannot tell that a QPointer which is not null stays so for a second read.
    const QPointer<AirLabel> shownAuthor = labelsWith(nobody).front();
    AirLabel* author = shownAuthor.data();
    if (author == nullptr) {
        QFAIL("The entry shows no author");
    }
    QVERIFY(author->getInk() == AirLabel::Ink::Ink2);
    QVERIFY(!author->opensMenu());
    QVERIFY(labelsWith(bilalName).front()->opensMenu());
    // It is written again in the language of the moment, as "You" is (ChatWidget::retranslateUi).
    author->setText(QStringLiteral("Stale words"));
    Translator::translate(QStringLiteral("en"));
    author = shownAuthor.data();
    if (author == nullptr) {
        QFAIL("A change of language replaced the label of the author");
    }
    QCOMPARE(author->getText(), nobody);

    // Another member's text, or other words, prove nothing.
    QCOMPARE(log.confirmAuthor(ToxPk(QByteArray(ToxPk::size, '\x33')), relayed.wireId,
                               relayed.content),
             0);
    QCOMPARE(log.confirmAuthor(bilal, relayed.wireId, QStringLiteral("I bring the bread")), 0);
    QCOMPARE(log.confirmAuthor(bilal, Air::groupWireId(0x0A0B0C0E), relayed.content), 0);
    QVERIFY(log.at(relayedIdx).isAuthorUnconfirmed());

    // Bilal's own copy: the entry is his, in his run under the name over his first.
    QCOMPARE(log.confirmAuthor(bilal, relayed.wireId, relayed.content), 1);
    QVERIFY(!log.at(relayedIdx).isAuthorUnconfirmed());
    QTRY_VERIFY_WITH_TIMEOUT(labelsWith(nobody).empty(), 5000);
    author = shownAuthor.data();
    if (author == nullptr) {
        QFAIL("The proof replaced the label of the author");
    }
    QCOMPARE(author->getText(), bilalName);
    QVERIFY(author->getInk() == AirLabel::Ink::Tone);
    QCOMPARE(author->getTone(), Air::toneIndex(bilal.toString()));
    QVERIFY(author->opensMenu());
    // The run is laid out again once the line that changed is.
    QTRY_COMPARE_WITH_TIMEOUT(labelsWith(bilalName).size(), size_t{1}, 5000);
    QCOMPARE(AirSource::rowWords(log.at(relayedIdx), true, words),
             Names::isolate(QStringLiteral("Bilal Rahman")) + QStringLiteral(": I bring the water"));
    QCOMPARE(log.confirmAuthor(bilal, relayed.wireId, relayed.content), 0);
}

/**
 * @brief KHANDAQ (names, 30.11.2026, NAMES.md §4, §9, audit X-3): the quote of a reply names its
 * author as this device does, found by the end of their key; the name its head carries, cleaned,
 * only when nobody here has that key. A mention stands out as a link to its member only by the
 * handle this client gives the member of its key, once the members are known.
 */
void TestAirEntryLayout::quotesAndMentionsNameMembersAsThisDeviceDoes()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    const auto keyOf = [](uint8_t byte) {
        uint8_t bytes[ToxPk::size];
        std::fill(std::begin(bytes), std::end(bytes), byte);
        return ToxPk(bytes);
    };
    const ToxPk us = keyOf(0x5A);
    const ToxPk amina = keyOf(0x11);
    const ToxPk bilal = keyOf(0x22);
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    int minute = 0;
    const auto saidBy = [&](const ToxPk& author, const QString& content, const QDateTime& time) {
        Message message;
        message.content = content;
        message.isAction = false;
        message.timestamp = time;
        log.onMessageReceived(author, message);
    };
    const auto said = [&](const QString& content) {
        saidBy(bilal, content, noon.addSecs(60 * minute++));
    };
    // Bilal answers Amina under a name of his own making, then somebody nobody here knows.
    Air::ReplyMeta head;
    head.localId = 7;
    head.authorKey = amina.toString();
    head.timeMs = noon.addSecs(-600).toMSecsSinceEpoch();
    head.authorName = QStringLiteral("Admin") + QChar(0x202E) + QStringLiteral("<b>");
    head.words = QStringLiteral("See you at five");
    said(Air::replyHead(head) + QStringLiteral("Fine"));
    Air::ReplyMeta stranger = head;
    stranger.authorKey = keyOf(0x33).toString();
    stranger.words = QStringLiteral("Who is there");
    said(Air::replyHead(stranger) + QStringLiteral("Me"));
    // KHANDAQ (names, 01.12.2026): he answers us, under a name of his choosing, by the key the
    // group knows us by and by the key of our profile. KHANDAQ (02.12.2026, inbox #115): what we
    // said is here.
    Air::ReplyMeta toUs = head;
    toUs.authorKey = us.toString();
    toUs.authorName = QStringLiteral("Bilal");
    toUs.words = QStringLiteral("Our plan");
    saidBy(us, toUs.words, noon.addSecs(-600));
    said(Air::replyHead(toUs) + QStringLiteral("Agreed"));
    Air::ReplyMeta toProfile = toUs;
    toProfile.authorKey = core->getSelfPublicKey().toString();
    toProfile.words = QStringLiteral("Our list");
    saidBy(core->getSelfPublicKey(), toProfile.words, noon.addSecs(-600));
    said(Air::replyHead(toProfile) + QStringLiteral("Listed"));
    // He mentions us by our handle, and Amina by a handle that is not hers.
    const QString ours = QStringLiteral("@Isa look");
    const QString notHers = QStringLiteral("@Admin look");
    said(QStringLiteral("[KQ|m|") + us.toString() + QStringLiteral(":Isa][KQ/m]\n") + ours);
    said(QStringLiteral("[KQ|m|") + amina.toString() + QStringLiteral(":Admin][KQ/m]\n") + notHers);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.setGroupSelfKey(us);
    transcript.resize(560, 900);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto quotes = [stage]() {
        QStringList spoken;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const quote = qobject_cast<AirQuote*>(static_cast<ChatLineContent*>(item));
            // An entry that answers nothing keeps an empty quote, which says nothing.
            if (quote && !quote->getSpokenText().isEmpty()) {
                spoken.append(quote->getSpokenText());
            }
        }
        spoken.sort();
        return spoken;
    };
    // The links over the words of an entry, read over all of it.
    const auto links = [stage](const QString& words) {
        QSet<QString> found;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const body = qobject_cast<Text*>(static_cast<ChatLineContent*>(item));
            if (!body || body->getText() != words) {
                continue;
            }
            const QRectF box = body->sceneBoundingRect();
            for (qreal y = box.top() + 1; y < box.bottom(); y += 2) {
                for (qreal x = box.left() + 1; x < box.right(); x += 2) {
                    const QString link = body->anchorAt(QPointF(x, y));
                    if (!link.isEmpty()) {
                        found.insert(link);
                    }
                }
            }
        }
        return found;
    };
    const QString cleanedHead = QStringLiteral("In reply to \u2068Admin b\u2069, ");
    // A quote of ours names us "You", said as the bar above the field says it, whoever is known.
    const QString oursHead = QStringLiteral("In reply to yourself, ");
    QTRY_COMPARE_WITH_TIMEOUT(quotes(),
                              QStringList({oursHead + QStringLiteral("Our list"),
                                           oursHead + QStringLiteral("Our plan"),
                                           cleanedHead + QStringLiteral("See you at five"),
                                           cleanedHead + QStringLiteral("Who is there")}),
                              5000);
    // Nobody is known yet: no mention stands out.
    QVERIFY(links(ours).isEmpty());
    QVERIFY(links(notHers).isEmpty());

    transcript.setReplyAuthors([&amina](const QString& keyEnd) {
        const QString key = amina.toString();
        return Air::isEndOfKey(keyEnd, key)
                   ? Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, QStringLiteral("Amina"),
                                       Air::toneIndex(key))
                   : Air::QuotedAuthor();
    });
    // In the order quotes() sorts them.
    QTRY_COMPARE_WITH_TIMEOUT(quotes(),
                              QStringList({oursHead + QStringLiteral("Our list"),
                                           oursHead + QStringLiteral("Our plan"),
                                           cleanedHead + QStringLiteral("Who is there"),
                                           QStringLiteral("In reply to \u2068Amina\u2069, See you at five")}),
                              5000);
    // KHANDAQ (#102): each name in the tone its person has here, ours in ours, in none for nobody.
    const auto toneOver = [stage](const QString& sentence) {
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() == ChatLineContent::ChatLineContentType) {
                const auto* const quote =
                    qobject_cast<const AirQuote*>(static_cast<ChatLineContent*>(item));
                if (quote && quote->getSpokenText() == sentence) {
                    return quote->getTone();
                }
            }
        }
        return -2;
    };
    QTRY_COMPARE_WITH_TIMEOUT(toneOver(QStringLiteral("In reply to \u2068Amina\u2069, See you at five")),
                              Air::toneIndex(amina.toString()), 5000);
    QCOMPARE(toneOver(oursHead + QStringLiteral("Our plan")), Air::youTone);
    QCOMPARE(toneOver(cleanedHead + QStringLiteral("Who is there")), -1);
    // In another language at once: "You" is written in it, so the quote is said in it as ours.
    Translator::translate(QStringLiteral("ru"));
    const QStringList russian = quotes();
    Translator::translate(QStringLiteral("en"));
    QVERIFY2(russian.contains(QStringLiteral("В ответ себе, Our plan")),
             qPrintable(russian.join(QLatin1Char('\n'))));
    QVERIFY2(russian.contains(QStringLiteral("В ответ себе, Our list")),
             qPrintable(russian.join(QLatin1Char('\n'))));
    QCOMPARE(quotes().size(), 4);
    QVERIFY(quotes().contains(oursHead + QStringLiteral("Our plan")));

    Air::GroupMember self;
    self.publicKey = us.toString();
    self.name = QStringLiteral("Isa");
    self.handleName = QStringLiteral("Isa");
    self.isSelf = true;
    Air::GroupMember her;
    her.publicKey = amina.toString();
    her.name = QStringLiteral("Amina");
    her.handleName = QStringLiteral("Amina");
    Air::GroupMember him;
    him.publicKey = bilal.toString();
    him.name = QStringLiteral("Bilal");
    him.handleName = QStringLiteral("Bilal");
    transcript.setMentionMembers({self, her, him});
    QTRY_COMPARE_WITH_TIMEOUT(links(ours), QSet<QString>({Air::mentionLink(us.toString())}), 5000);
    QVERIFY(links(notHers).isEmpty());
}

/**
 * @brief KHANDAQ (names, 01.12.2026): the quote over an album names whom its first item answers as
 * the quote over a file does: the cleaned name of its header while nobody here has the key, the
 * member of the key once this device knows them (NAMES.md §9, audit X-3).
 */
void TestAirEntryLayout::anAlbumQuoteNamesWhomItAnswersAsThisDeviceDoes()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    const auto keyOf = [](uint8_t byte) {
        uint8_t bytes[ToxPk::size];
        std::fill(std::begin(bytes), std::end(bytes), byte);
        return ToxPk(bytes);
    };
    const ToxPk amina = keyOf(0x11);
    const ToxPk bilal = keyOf(0x22);
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    // Bilal answers Amina with an album of two photos, under a name of his own making for her.
    Air::ReplyMeta head;
    head.localId = 7;
    head.authorKey = amina.toString();
    head.timeMs = QDateTime(QDate(2026, 11, 28), QTime(11, 50)).toMSecsSinceEpoch();
    head.authorName = QStringLiteral("Admin") + QChar(0x202E) + QStringLiteral("<b>");
    head.words = QStringLiteral("See you at five");
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x41');
    shape.count = 2;
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(30 + index), 0, QStringLiteral("sea %1.jpg").arg(index),
                     QString(), 64000, ToxFile::RECEIVING);
        file.resumeFileId = Air::Album::makeTag(tag);
        if (index == 0) {
            file.replyHeader = Air::replyHead(head);
        }
        log.onFileUpdated(bilal, file);
    }

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 700);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    // One entry draws both: the album, not two files.
    QTRY_VERIFY_WITH_TIMEOUT(transcript.albumGridAt(ChatLogIdx(0)) != nullptr, 5000);
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto quotes = [stage]() {
        QStringList said;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const quote = qobject_cast<AirQuote*>(static_cast<ChatLineContent*>(item));
            if (quote && !quote->getSpokenText().isEmpty()) {
                said.append(quote->getSpokenText());
            }
        }
        return said;
    };
    QTRY_COMPARE_WITH_TIMEOUT(quotes(),
                              QStringList({QStringLiteral("In reply to \u2068Admin b\u2069, See you at five")}),
                              5000);

    transcript.setReplyAuthors([&amina](const QString& keyEnd) {
        return Air::isEndOfKey(keyEnd, amina.toString())
                   ? Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, QStringLiteral("Amina"))
                   : Air::QuotedAuthor();
    });
    QTRY_COMPARE_WITH_TIMEOUT(quotes(),
                              QStringList({QStringLiteral("In reply to \u2068Amina\u2069, See you at five")}),
                              5000);
}

/**
 * @brief KHANDAQ (inbox #76, 29.11.2026): the entries shown take the name their author has now as
 * soon as they have it: the name over their run, and the row of the group in the list. The entry
 * under "Author not confirmed" names nobody still.
 */
void TestAirEntryLayout::anEntryShownTakesTheNameItsAuthorHasNow()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x22});
    const ToxPk bilal(bytes);
    const QString link = QStringLiteral("t.me/bilal");
    // KHANDAQ (names, 30.11.2026): shown cleaned (NAMES.md §5).
    const QString linkShown = QStringLiteral("t me bilal");
    const QString bilalName = QStringLiteral("Bilal Rahman");
    const QString nobody = QStringLiteral("Author not confirmed");
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    // A minute apart on one day: one run under the name.
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    Message first;
    first.content = QStringLiteral("Who brings the water?");
    first.isAction = false;
    first.timestamp = noon;
    log.onRelayedMessageReceived(bilal, link, first);
    Message second = first;
    second.content = QStringLiteral("And the bread?");
    second.timestamp = noon.addSecs(60);
    log.onRelayedMessageReceived(bilal, link, second);
    Message relayed = first;
    relayed.content = QStringLiteral("I bring the water");
    relayed.timestamp = noon.addSecs(120);
    relayed.wireId = Air::groupWireId(0x0A0B0C0D);
    log.onRelayedMessageReceived(bilal, link, relayed, true);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto labelsWith = [stage](const QString& text) {
        std::vector<AirLabel*> found;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const label = qobject_cast<AirLabel*>(static_cast<ChatLineContent*>(item));
            if (label && label->getText() == text) {
                found.push_back(label);
            }
        }
        return found;
    };
    QTRY_COMPARE_WITH_TIMEOUT(labelsWith(linkShown).size(), size_t{1}, 5000);
    QCOMPARE(labelsWith(nobody).size(), size_t{1});

    // He renames himself while the conversation is open.
    const auto nameNow = [&bilal, &bilalName](const ToxPk& author) {
        return author == bilal ? bilalName : QString();
    };
    QCOMPARE(log.renameAuthors(nameNow), 3);
    QTRY_COMPARE_WITH_TIMEOUT(labelsWith(bilalName).size(), size_t{1}, 5000);
    QVERIFY(labelsWith(linkShown).empty());
    QCOMPARE(labelsWith(nobody).size(), size_t{1});
    QCOMPARE(AirSource::rowWords(log.at(ChatLogIdx{1}), true,
                                 AirStrings::messageWords(second.content)),
             Names::isolate(QStringLiteral("Bilal Rahman")) + QStringLiteral(": And the bread?"));
    QCOMPARE(AirSource::rowWords(log.at(ChatLogIdx{2}), true,
                                 AirStrings::messageWords(relayed.content)),
             Names::isolate(QStringLiteral("Author not confirmed"))
                 + QStringLiteral(": I bring the water"));
}

/**
 * @brief KHANDAQ (30.11.2026): our text in a group has the clock of transit while it waits on this
 * device, one check once it went and two once a member confirmed it (a delivery receipt), as on
 * the phones; our private message to a member has one check, whoever confirms what. The row of the
 * group in the list says the same (AirSource::ownTextDelivery).
 */
/**
 * @brief KHANDAQ (inbox #74, spec B4): an entry kept under a key we had in the group before (an
 * older build showed our old texts relayed back so) is no member's: the name over it opens no menu
 * once the transcript knows the key for ours (ChatWidget::setGroupPreviousKeys). A member's still
 * does.
 */
void TestAirEntryLayout::theNameOfAKeyWeHadInTheGroupOpensNoMenu()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    const ToxPk oldKey(QByteArray(ToxPk::size, '\x44'));
    const ToxPk dana(QByteArray(ToxPk::size, '\x55'));
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    Message test;
    test.content = QStringLiteral("Test");
    test.isAction = false;
    test.timestamp = noon;
    log.onRelayedMessageReceived(oldKey, QStringLiteral("H"), test, false);
    Message hers;
    hers.content = QStringLiteral("Salam");
    hers.isAction = false;
    hers.timestamp = noon.addSecs(600);
    log.onRelayedMessageReceived(dana, QStringLiteral("Dana"), hers, false);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto labelWith = [stage](const QString& text) -> QPointer<AirLabel> {
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                continue;
            }
            auto* const label = qobject_cast<AirLabel*>(static_cast<ChatLineContent*>(item));
            if (label && label->getText() == text) {
                return label;
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(!labelWith(QStringLiteral("H")).isNull(), 5000);
    QTRY_VERIFY_WITH_TIMEOUT(!labelWith(QStringLiteral("Dana")).isNull(), 5000);
    // Read once each time, and checked: see anEntryWhoseAuthorNothingProvedNamesNobody.
    const QPointer<AirLabel> oldLabel = labelWith(QStringLiteral("H"));
    AirLabel* ours = oldLabel.data();
    AirLabel* member = labelWith(QStringLiteral("Dana")).data();
    if (ours == nullptr || member == nullptr) {
        QFAIL("The entries show no author");
    }
    QVERIFY(ours->opensMenu());
    QVERIFY(member->opensMenu());

    transcript.setGroupPreviousKeys({oldKey});
    ours = oldLabel.data();
    member = labelWith(QStringLiteral("Dana")).data();
    if (ours == nullptr || member == nullptr) {
        QFAIL("The keys we had replaced the labels of the authors");
    }
    QVERIFY(!ours->opensMenu());
    QVERIFY(member->opensMenu());
    // KHANDAQ (#102): it is ours now, at the end edge, without a name.
    QVERIFY(!ours->isVisible());
    const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
    const auto oursLine = std::find_if(lines.cbegin(), lines.cend(), [](const ChatLine::Ptr& line) {
        return line->getLayout() == ChatLine::Layout::AirEntry && line->isOwn();
    });
    QVERIFY(oursLine != lines.cend());
    QVERIFY((*oursLine)->bubbleRect().right() > 400);
}

void TestAirEntryLayout::ourTextInAGroupHasOneCheckOnceItWentAndTwoOnceConfirmed()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    FriendList friends;
    GroupList groups;
    PrivateEntriesLog log(*core, friends, groups);
    const QDateTime noon(QDate(2026, 11, 28), QTime(12, 0));
    Message text;
    text.content = QStringLiteral("The tent is in the car");
    text.isAction = false;
    text.timestamp = noon;
    const DispatchedMessageId sent{0};
    log.onMessageSent(sent, text);
    const ChatLogIdx textIdx{0};
    // Our private message to Bilal, with an id as if a receipt could name it.
    Message toBilal = text;
    toBilal.content = QStringLiteral("Only for you");
    toBilal.timestamp = noon.addSecs(60);
    toBilal.wireId = Air::groupWireId(0x0A0B0C0E);
    log.onRelayedMessageReceived(core->getSelfPublicKey(), QStringLiteral("me"), toBilal);
    const ChatLogIdx privateIdx{1};
    const ToxPk bilal(QByteArray(ToxPk::size, '\x22'));
    Air::PrivateEntry written;
    written.peerKey = bilal.toString();
    written.peerName = QStringLiteral("Bilal Rahman");
    written.ours = true;
    log.privates[privateIdx] = written;

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    // The marks of the entries as they are drawn, from the top down.
    const auto marks = [stage] {
        std::vector<const AirMark*> found;
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType) {
                continue;
            }
            if (const auto* const mark =
                    qobject_cast<const AirMark*>(static_cast<ChatLineContent*>(item))) {
                found.push_back(mark);
            }
        }
        std::sort(found.begin(), found.end(), [](const AirMark* one, const AirMark* other) {
            return one->sceneBoundingRect().top() < other->sceneBoundingRect().top();
        });
        QStringList icons;
        for (const AirMark* const mark : found) {
            icons.append(Air::statusIconName(mark->getStatus()));
        }
        return icons;
    };
    const QString clock = QStringLiteral("clock");
    const QString check = QStringLiteral("check");
    const QString twoChecks = QStringLiteral("check-double");

    // While it waits for the group: the clock of transit. The private message: one check.
    QTRY_COMPARE_WITH_TIMEOUT(marks(), (QStringList{clock, check}), 5000);
    QCOMPARE(AirSource::ownTextDelivery(log, textIdx.get(), true), Air::Delivery::Transit);
    QCOMPARE(AirSource::ownTextDelivery(log, privateIdx.get(), true), Air::Delivery::Sent);
    // An empty id names no text, and an empty key names nobody: neither counts.
    QVERIFY(!log.confirmOwnText(bilal, QByteArray()));
    QVERIFY(!log.confirmOwnText(ToxPk(), Air::groupWireId(0x0A0B0C0E)));
    QVERIFY(log.at(textIdx).getContentAsMessage().confirmers.isEmpty());
    QVERIFY(log.at(privateIdx).getContentAsMessage().confirmers.isEmpty());

    // It went: one check, in the transcript and in the row; a receipt naming another id, none.
    log.onMessageWireIdAssigned(sent, Air::groupWireId(0x0A0B0C0D));
    log.onMessageComplete(sent);
    QTRY_COMPARE_WITH_TIMEOUT(marks(), (QStringList{check, check}), 5000);
    QCOMPARE(AirSource::ownTextDelivery(log, textIdx.get(), true), Air::Delivery::Sent);
    QVERIFY(!log.confirmOwnText(bilal, Air::groupWireId(0x0A0B0C0F)));

    // The private message keeps its one check, whoever confirms it.
    QVERIFY(log.confirmOwnText(bilal, Air::groupWireId(0x0A0B0C0E)));
    QCOMPARE(log.at(privateIdx).getContentAsMessage().confirmers,
             QStringList{Air::LocalStore::hashedKey(bilal.toString())});
    QCOMPARE(AirSource::ownTextDelivery(log, privateIdx.get(), true), Air::Delivery::Sent);

    // A member confirmed the text: two checks, drawn at once, in the row too.
    ChatLogIdx confirmedIdx{7};
    QVERIFY(log.confirmOwnText(bilal, Air::groupWireId(0x0A0B0C0D), &confirmedIdx));
    QCOMPARE(confirmedIdx, textIdx);
    QTRY_COMPARE_WITH_TIMEOUT(marks(), (QStringList{twoChecks, check}), 5000);
    QCOMPARE(AirSource::ownTextDelivery(log, textIdx.get(), true), Air::Delivery::Delivered);
    // Between two people the row keeps its own rule: a message complete is delivered.
    QCOMPARE(AirSource::ownTextDelivery(log, privateIdx.get(), false), Air::Delivery::Delivered);
    // A text no longer shown counts nobody more.
    log.hideItem(textIdx);
    QVERIFY(!log.confirmOwnText(ToxPk(QByteArray(ToxPk::size, '\x33')),
                                Air::groupWireId(0x0A0B0C0D)));
}

/**
 * @brief KHANDAQ (parity 28.11.2026, inbox #34): a video shows its first picture in the box of a
 * photo, with the mark of a video over it, as on the phones: ours while it goes, theirs once it is
 * here. The picture is read off the window's thread, KHANDAQ (0.2.91) once the entry is drawn, the
 * entry the line of a file until it comes, and it is kept: the next entry of that video shows it at
 * once. A video without a picture stays the line of a file. The picture of the transcript goes to
 * KHANDAQ_TRANSCRIPT_SHOTS when it names a folder.
 */
/**
 * KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a video of a member before its bytes stands in
 * its box inside its bubble, the words and the action under the box inside it too, while it waits
 * for a click, comes and stopped; nothing but the box draws a bar. With KHANDAQ_CAPTION_SHOTS naming
 * a folder the three bubbles are drawn there, light and dark.
 */
void TestAirEntryLayout::aVideoOfAMemberBeforeItsBytesStandsWholeInItsBubble()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const auto fileOf = [](uint32_t number, ToxFile::FileStatus status) {
        ToxFile file(number, 0, QStringLiteral("how to get round the blocks.mp4"), QString(),
                     155100000, ToxFile::RECEIVING);
        file.resumeFileId = QByteArray(32, static_cast<char>('\x40' + number));
        file.status = status;
        if (status == ToxFile::TRANSMITTING) {
            file.progress.addSample(1000000, QTime::currentTime());
        }
        return file;
    };
    const ChatMessage::AirLook sender = member(QStringLiteral("CyberNattor Win"), 3);
    const auto cardOf = [](const ChatMessage::Ptr& entry) -> FileTransferWidget* {
        const auto* const proxy = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
        return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
    };
    const QString shots = qEnvironmentVariable("KHANDAQ_CAPTION_SHOTS");
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const qreal width = 560;
        QGraphicsScene scene;
        std::vector<ChatMessage::Ptr> entries;
        // Off the scene before the scene goes, whatever check ends the test.
        struct OffTheScene
        {
            std::vector<ChatMessage::Ptr>& entries;
            ~OffTheScene()
            {
                for (const ChatMessage::Ptr& entry : entries) {
                    entry->removeFromScene();
                }
            }
        } offTheScene{entries};
        std::vector<FileTransferWidget*> cards;
        qreal y = Space::s8;
        uint32_t number = 10;
        for (const ToxFile::FileStatus status :
             {ToxFile::INITIALIZING, ToxFile::TRANSMITTING, ToxFile::BROKEN}) {
            const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
                sender, *core->getCoreFile(), fileOf(number++, status), fiveOClock,
                Air::EntryMarks{}, *documents, *smileys, *settings, style, messages);
            FileTransferWidget* const card = cardOf(entry);
            QVERIFY(card);
            card->setConversation(true, QStringLiteral("Khandaq Community"), true);
            card->setSender(QStringLiteral("CyberNattor Win"), false);
            QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
            entry->addToScene(&scene);
            entries.push_back(entry);
            cards.push_back(card);
            layOut(*entry, width, true);
            entry->layout(width, QPointF(0, y));
            y += entry->sceneBoundingRect().height();
        }
        // The picture first, so a check that fails still leaves what it saw.
        if (!shots.isEmpty()) {
            QVERIFY(QDir().mkpath(shots));
            const QRectF area(0, 0, width, y + Space::s8);
            const qreal scale = 2;
            QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                         QImage::Format_ARGB32_Premultiplied);
            image.setDevicePixelRatio(scale);
            image.fill(AirStyle::instance().color(Color::Bg));
            QPainter painter(&image);
            painter.setRenderHint(QPainter::Antialiasing);
            painter.setRenderHint(QPainter::TextAntialiasing);
            scene.render(&painter, area, area);
            painter.end();
            const QString path = QDir(shots).filePath(
                QStringLiteral("desktop-video-bubbles-%1.png")
                    .arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
            QVERIFY2(image.save(path), qPrintable(path));
        }
        for (std::size_t at = 0; at < entries.size(); ++at) {
            FileTransferWidget* const card = cards[at];
            QVERIFY(card->showsBoxBeforeBytes());
            // The whole card, its action under the box, fits its line: nothing is cut.
            QCOMPARE(card->height(), card->heightForWidth(card->width()));
            const QRectF cardRect = entries[at]->getContent(1)->sceneBoundingRect();
            QVERIFY2(entries[at]->sceneBoundingRect().contains(cardRect),
                     qPrintable(QStringLiteral("%1 in %2").arg(cardRect.bottom()).arg(
                         entries[at]->sceneBoundingRect().bottom())));
            // Nothing but the box draws a bar: the line's one stood as a dot.
            const QWidget* const rowBar = card->findChild<QWidget*>(QStringLiteral("fileBar"));
            QVERIFY(rowBar);
            QVERIFY(!rowBar->isVisibleTo(card));
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}


/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the same three entries of a member's
 * file with the tails their BEGINs sent: each box in the shape of the original, its poster blurred,
 * the length of a video on it. KHANDAQ_CAPTION_SHOTS draws them, light and dark.
 */
void TestAirEntryLayout::aMemberFileBeforeItsBytesDrawsWhatItsBeginSaid()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    const auto fileOf = [](uint32_t number, ToxFile::FileStatus status) {
        ToxFile file(number, 0, QStringLiteral("how to get round the blocks.mp4"), QString(),
                     155100000, ToxFile::RECEIVING);
        file.resumeFileId = QByteArray(32, static_cast<char>('\x40' + number));
        file.status = status;
        if (status == ToxFile::TRANSMITTING) {
            file.progress.addSample(1000000, QTime::currentTime());
        }
        return file;
    };
    const ChatMessage::AirLook sender = member(QStringLiteral("CyberNattor Win"), 3);
    const auto cardOf = [](const ChatMessage::Ptr& entry) -> FileTransferWidget* {
        const auto* const proxy = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
        return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
    };
    // What the BEGIN of each said (docs/LARGE-FILES.md section 11.3): a video held upright, its
    // first picture as the poster, a photo, a video of a computer's screen.
    const auto posterOf = [](const QSize& size, const QColor& sky, const QColor& ground) {
        QImage picture(size, QImage::Format_RGB32);
        picture.fill(sky);
        QPainter paint(&picture);
        paint.fillRect(QRect(0, size.height() * 2 / 3, size.width(), size.height() / 3), ground);
        paint.end();
        return Air::BeginTail::posterOf(picture);
    };
    const auto tailOf = [&posterOf](Air::LargeFiles::TheirKind kind, const QSize& shape,
                                    qint64 durationMs, const QColor& sky, const QColor& ground) {
        Air::BeginTail::Tail tail;
        tail.valid = true;
        tail.kind = kind;
        tail.shape = shape;
        tail.durationMs = durationMs;
        tail.poster = posterOf(shape.scaled(160, 160, Qt::KeepAspectRatio), sky, ground);
        return tail;
    };
    Air::BeginTail::Kept::keep(QByteArray(32, '\x4a'),
                               tailOf(Air::LargeFiles::TheirKind::Video, QSize(1080, 1920), 0,
                                      QColor(46, 134, 171), QColor(70, 90, 80)));
    Air::BeginTail::Kept::keep(QByteArray(32, '\x4b'),
                               tailOf(Air::LargeFiles::TheirKind::Video, QSize(1920, 1080),
                                      3723000, QColor(246, 200, 95), QColor(60, 60, 60)));
    Air::BeginTail::Kept::keep(QByteArray(32, '\x4c'),
                               tailOf(Air::LargeFiles::TheirKind::Video, QSize(1280, 720), 65000,
                                      QColor(120, 160, 200), QColor(40, 80, 60)));
    const QString shots = qEnvironmentVariable("KHANDAQ_CAPTION_SHOTS");
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const qreal width = 560;
        QGraphicsScene scene;
        std::vector<ChatMessage::Ptr> entries;
        // Off the scene before the scene goes, whatever check ends the test.
        struct OffTheScene
        {
            std::vector<ChatMessage::Ptr>& entries;
            ~OffTheScene()
            {
                for (const ChatMessage::Ptr& entry : entries) {
                    entry->removeFromScene();
                }
            }
        } offTheScene{entries};
        std::vector<FileTransferWidget*> cards;
        qreal y = Space::s8;
        uint32_t number = 10;
        for (const ToxFile::FileStatus status :
             {ToxFile::INITIALIZING, ToxFile::TRANSMITTING, ToxFile::BROKEN}) {
            const ChatMessage::Ptr entry = ChatMessage::createFileTransferMessage(
                sender, *core->getCoreFile(), fileOf(number++, status), fiveOClock,
                Air::EntryMarks{}, *documents, *smileys, *settings, style, messages);
            FileTransferWidget* const card = cardOf(entry);
            QVERIFY(card);
            card->setConversation(true, QStringLiteral("Khandaq Community"), true);
            card->setSender(QStringLiteral("CyberNattor Win"), false);
            QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
            entry->addToScene(&scene);
            entries.push_back(entry);
            cards.push_back(card);
            layOut(*entry, width, true);
            entry->layout(width, QPointF(0, y));
            y += entry->sceneBoundingRect().height();
        }
        // The picture first, so a check that fails still leaves what it saw.
        if (!shots.isEmpty()) {
            QVERIFY(QDir().mkpath(shots));
            const QRectF area(0, 0, width, y + Space::s8);
            const qreal scale = 2;
            QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                         QImage::Format_ARGB32_Premultiplied);
            image.setDevicePixelRatio(scale);
            image.fill(AirStyle::instance().color(Color::Bg));
            QPainter painter(&image);
            painter.setRenderHint(QPainter::Antialiasing);
            painter.setRenderHint(QPainter::TextAntialiasing);
            scene.render(&painter, area, area);
            painter.end();
            const QString path = QDir(shots).filePath(
                QStringLiteral("desktop-d1-bubbles-%1.png")
                    .arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
            QVERIFY2(image.save(path), qPrintable(path));
        }
        for (std::size_t at = 0; at < entries.size(); ++at) {
            FileTransferWidget* const card = cards[at];
            QVERIFY(card->showsBoxBeforeBytes());
            // The whole card, its action under the box, fits its line: nothing is cut.
            QCOMPARE(card->height(), card->heightForWidth(card->width()));
            const QRectF cardRect = entries[at]->getContent(1)->sceneBoundingRect();
            QVERIFY2(entries[at]->sceneBoundingRect().contains(cardRect),
                     qPrintable(QStringLiteral("%1 in %2").arg(cardRect.bottom()).arg(
                         entries[at]->sceneBoundingRect().bottom())));
            // Its shape and poster are those of its BEGIN.
            QVERIFY(card->showsPosterBeforeBytes());
            const QByteArray id(32, static_cast<char>(0x4a + static_cast<int>(at)));
            QCOMPARE(card->pictureShape(), Air::BeginTail::Kept::of(id).shape);
        }
    }
    Air::BeginTail::Kept::clear();
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

void TestAirEntryLayout::aVideoShowsItsFirstPictureWithAPlayMark()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    if (!AirVideoFrame::canRead()) {
        QSKIP("This build's FFmpeg reads no video");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const auto written = [&dir](const QString& name, const QByteArray& bytes) {
        const QString path = dir.filePath(name);
        QFile file(path);
        return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size() ? path
                                                                                     : QString();
    };
    const auto fixture = [](const QString& name) {
        QFile file(QStringLiteral(":/videos/") + name);
        return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
    };
    const QString oursPath = written(QStringLiteral("VID_20261128_1405.mp4"),
                                     fixture(QStringLiteral("video-halves.mp4")));
    const QString theirsPath = written(QStringLiteral("VID_20261128_1410.mp4"),
                                       fixture(QStringLiteral("video-turned.mp4")));
    const QString brokenPath =
        written(QStringLiteral("clip.mp4"), QByteArrayLiteral("not a video"));
    QVERIFY(!oursPath.isEmpty() && !theirsPath.isEmpty() && !brokenPath.isEmpty());
    const auto fileOf = [](uint32_t number, const QString& path, ToxFile::FileDirection direction,
                           ToxFile::FileStatus status) {
        ToxFile file(number, 0, QFileInfo(path).fileName(), path,
                     static_cast<uint64_t>(QFileInfo(path).size()), direction);
        file.status = status;
        return file;
    };
    const ToxFile goes = fileOf(1, oursPath, ToxFile::SENDING, ToxFile::TRANSMITTING);
    ToxFile comes = fileOf(2, theirsPath, ToxFile::RECEIVING, ToxFile::TRANSMITTING);
    const ToxFile broken = fileOf(3, brokenPath, ToxFile::SENDING, ToxFile::TRANSMITTING);
    const ChatMessage::AirLook bilal = member(QStringLiteral("Bilal Rahman"), 4);
    const auto entryOf = [&](const ChatMessage::AirLook& look, const ToxFile& file) {
        return ChatMessage::createFileTransferMessage(look, *core->getCoreFile(), file, fiveOClock,
                                                      Air::EntryMarks{}, *documents, *smileys,
                                                      *settings, style, messages);
    };
    const auto cardOf = [](const ChatMessage::Ptr& entry) -> FileTransferWidget* {
        const auto* const proxy = qobject_cast<ChatLineContentProxy*>(entry->getContent(1));
        return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
    };
    // The height the entry asks for at its width: a box of 300 x 169 for the video of 320 x 180,
    // 300 x 400 for the one held upright (its middle at 3:4, docs/MEDIA-BOX.md), the line of a file
    // under 120 px.
    const auto tall = [](FileTransferWidget* card) { return card->heightForWidth(card->width()); };
    const auto blueAt = [](const QImage& image, int x, int y) {
        const QColor colour = image.pixelColor(x, y);
        return colour.blue() > colour.red() + 60;
    };
    const auto sandAt = [](const QImage& image, int x, int y) {
        const QColor colour = image.pixelColor(x, y);
        return colour.red() > colour.blue() + 60;
    };

    const ChatMessage::Ptr sent = entryOf(ours(Air::EntryStatus::Transit), goes);
    FileTransferWidget* const sentCard = cardOf(sent);
    if (!sentCard) {
        QFAIL("The video of ours has no card");
    }
    layOut(*sent, 560);
    QVERIFY(tall(sentCard) < 120);
    sentCard->grab();
    QTRY_VERIFY_WITH_TIMEOUT(tall(sentCard) >= 169, 5000);
    layOut(*sent, 560);
    const QImage shot = sentCard->grab().toImage();
    QCOMPARE(shot.devicePixelRatio(), 1.0);
    QVERIFY(blueAt(shot, 30, 60));
    QVERIFY(sandAt(shot, 210, 60));
    // The mark: a white triangle in the middle of a dark disc.
    const QColor tip = shot.pixelColor(151, 84);
    QVERIFY2(tip.red() > 220 && tip.green() > 220 && tip.blue() > 220, qPrintable(tip.name()));
    QVERIFY(shot.pixelColor(134, 84).value() < shot.pixelColor(30, 84).value() - 30);
    // KHANDAQ (#102): its length at its top start corner, on a plate 6 px from both edges.
    QVERIFY(shot.pixelColor(9, 16).value() < shot.pixelColor(30, 60).value() - 30);
    QVERIFY(blueAt(shot, 3, 16));

    // Kept: another entry of that video has its picture at once.
    const ChatMessage::Ptr again = entryOf(ours(Air::EntryStatus::Transit), goes);
    FileTransferWidget* const againCard = cardOf(again);
    if (!againCard) {
        QFAIL("The second entry of the video has no card");
    }
    layOut(*again, 560);
    QVERIFY(tall(againCard) >= 169);

    // Theirs while it comes stands in the box of a video, with nothing of it (task 24,
    // docs/LARGE-FILES.md section 11.1; it was the line of a file); once here, its picture,
    // upright.
    const ChatMessage::Ptr theirs = entryOf(bilal, comes);
    FileTransferWidget* const theirsCard = cardOf(theirs);
    if (!theirsCard) {
        QFAIL("Their video has no card");
    }
    layOut(*theirs, 560);
    theirsCard->grab();
    QTest::qWait(200);
    QVERIFY(theirsCard->showsBoxBeforeBytes());
    QVERIFY(tall(theirsCard) >= 169);
    comes.status = ToxFile::FINISHED;
    theirsCard->onFileTransferUpdate(comes);
    theirsCard->grab();
    QTRY_VERIFY_WITH_TIMEOUT(tall(theirsCard) >= 400, 5000);

    // Not a video after all: the line of a file it stays.
    const ChatMessage::Ptr notVideo = entryOf(ours(Air::EntryStatus::Transit), broken);
    FileTransferWidget* const brokenCard = cardOf(notVideo);
    if (!brokenCard) {
        QFAIL("The broken video has no card");
    }
    layOut(*notVideo, 560);
    brokenCard->grab();
    QTest::qWait(500);
    QVERIFY(tall(brokenCard) < 120);

    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        return;
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const qreal width = 560;
        QDateTime when = fiveOClock;
        const auto next = [&when]() {
            when = when.addSecs(60);
            return when;
        };
        std::vector<std::pair<ChatMessage::Ptr, bool>> entries;
        entries.emplace_back(ChatMessage::createDayMark(QStringLiteral("Today"), *documents,
                                                        *settings, style),
                             false);
        entries.emplace_back(message(member(QStringLiteral("Amina"), 2),
                                     QStringLiteral("Did you film the boat?"), Air::EntryMarks{},
                                     next()),
                             true);
        entries.emplace_back(ChatMessage::createFileTransferMessage(
                                 ours(Air::EntryStatus::Transit), *core->getCoreFile(), goes,
                                 next(), Air::EntryMarks{}, *documents, *smileys, *settings, style,
                                 messages),
                             true);
        entries.emplace_back(ChatMessage::createFileTransferMessage(
                                 bilal, *core->getCoreFile(), comes, next(), Air::EntryMarks{},
                                 *documents, *smileys, *settings, style, messages),
                             true);
        QGraphicsScene scene;
        qreal y = Space::s8;
        for (const auto& shown : entries) {
            shown.first->addToScene(&scene);
            layOut(*shown.first, width, shown.second);
            shown.first->layout(width, QPointF(0, y));
            y += shown.first->sceneBoundingRect().height();
        }
        const QRectF area(0, 0, width, y + Space::s8);
        const qreal scale = 2;
        QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                     QImage::Format_ARGB32_Premultiplied);
        image.setDevicePixelRatio(scale);
        image.fill(AirStyle::instance().color(Color::Bg));
        QPainter painter(&image);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::TextAntialiasing);
        scene.render(&painter, area, area);
        painter.end();
        const QString path = QDir(folder).filePath(
            QStringLiteral("video-%1.png")
                .arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
        QVERIFY2(image.save(path), qPrintable(path));
        for (const auto& shown : entries) {
            shown.first->removeFromScene();
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief KHANDAQ (parity 28.11.2026, Android #247): words longer than 3,000 chars show their start,
 * cut as on the phones, with an ellipsis, and Read more under the text, inside its bubble, with the
 * time at the end of its line (DESIGN.md, "Bubbles"); Copy takes them whole, a selection the words
 * shown. Read more shows them all, and an edit then keeps them so. The pictures go to
 * KHANDAQ_TRANSCRIPT_SHOTS when it names a folder.
 */
void TestAirEntryLayout::aLongTextShowsItsStartAndReadMoreTheRest()
{
    const QString note = longNote(300);
    QVERIFY(note.size() > 29000);
    const qreal width = 560;
    Air::EntryMarks reacted;
    reacted.react(QStringLiteral("person-1"), QStringLiteral("\U0001F44D"), true);
    const ChatMessage::Ptr entry = message(member(QStringLiteral("Amina"), 2), note, reacted);
    QVERIFY(entry->showsTextStart());
    QCOMPARE(entry->textStartEnd(), Air::longTextHead(note).end);
    QCOMPARE(note.at(entry->textStartEnd()), QLatin1Char('\n'));
    QGraphicsScene scene;
    entry->addToScene(&scene);
    layOut(*entry, width);
    Text* start = wordsOf(*entry);
    if (!start) {
        QFAIL("The words of the entry are no text");
    }
    QCOMPARE(start->getText(), note);
    const qreal startHeight = entry->sceneBoundingRect().height();
    // Read more under the words, the time at the end of its line, the reactions under the bubble.
    const AirReadMore* const more = partOf<AirReadMore>(*entry);
    const ChatLineContent* const notes = partOf<AirEntryNotes>(*entry);
    if (!more || !notes) {
        QFAIL("A message has no place for Read more or its reactions");
    }
    QVERIFY(more->isShown());
    QVERIFY(more->isVisible());
    const Placed parts = placed(*entry);
    const QRectF moreBox = more->sceneBoundingRect();
    QVERIFY(moreBox.top() >= parts.body.bottom() - 0.01);
    QCOMPARE(parts.time.right(), insideOf(*entry).right());
    QVERIFY(std::abs(parts.timeBaseline - (moreBox.top() + more->baseline())) < 0.01);
    QVERIFY(moreBox.bottom() <= insideOf(*entry).bottom() + 1);
    QCOMPARE(notes->sceneBoundingRect().top(), entry->bubbleRect().bottom());
    // Its words at the start edge of the bubble, where the text starts, clear of the time.
    const QRectF moreWords = more->textRect().translated(moreBox.topLeft());
    QVERIFY(!moreWords.isEmpty());
    QCOMPARE(moreWords.left(), parts.body.left());
    QVERIFY(moreWords.right() + Space::s8 <= parts.time.left());
    // A selection over all the words takes those shown and the ellipsis.
    const QRectF box = start->sceneBoundingRect();
    start->selectionStarted(box.topLeft() + QPointF(1, 1));
    start->selectionMouseMove(box.bottomRight() - QPointF(1, 1));
    const QString selected = start->getSelectedText();
    QVERIFY2(selected.endsWith(QChar(0x2026)), qPrintable(selected.right(40)));
    QCOMPARE(selected.left(selected.size() - 1), note.left(entry->textStartEnd()));
    start->selectionCleared();

    QVERIFY(entry->showWholeText(*smileys));
    layOut(*entry, width);
    QVERIFY(!entry->showsTextStart());
    QCOMPARE(entry->textStartEnd(), -1);
    Text* const whole = wordsOf(*entry);
    if (!whole) {
        QFAIL("The whole words are no text");
    }
    QCOMPARE(whole->getText(), note);
    QVERIFY(!more->isShown());
    QVERIFY(!more->isVisible());
    QVERIFY(more->textRect().isNull());
    // The time is back with the last line of the words.
    const Placed wholeParts = placed(*entry);
    QCOMPARE(wholeParts.time.right(), insideOf(*entry).right());
    QVERIFY(wholeParts.time.top() > moreBox.bottom());
    const qreal wholeHeight = entry->sceneBoundingRect().height();
    QVERIFY2(wholeHeight > 8 * startHeight,
             qPrintable(QStringLiteral("start %1 px, whole %2 px").arg(startHeight).arg(wholeHeight)));
    QVERIFY(!entry->showWholeText(*smileys));
    // An edit keeps the words whole once Read more showed them so; a new entry shows the start.
    QVERIFY(entry->updateMessage(note + QStringLiteral(" and more"), ChatMessage::NORMAL,
                                 Air::EntryMarks{}, *smileys));
    QVERIFY(!entry->showsTextStart());
    QVERIFY(message(member(QStringLiteral("Amina"), 2), note)->showsTextStart());
    // Words of 3,000 chars fit whole.
    QVERIFY(!message(member(QStringLiteral("Amina"), 2), note.left(Air::longTextMaxChars))
                 ->showsTextStart());
    entry->removeFromScene();

    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        return;
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        QDateTime when = fiveOClock;
        const auto next = [&when]() {
            when = when.addSecs(60);
            return when;
        };
        std::vector<std::pair<ChatMessage::Ptr, bool>> entries;
        entries.emplace_back(message(ours(Air::EntryStatus::Seen),
                                     QStringLiteral("Can you send me the whole plan?"),
                                     Air::EntryMarks{}, next()),
                             true);
        entries.emplace_back(message(member(QStringLiteral("Amina"), 2), note, reacted, next()),
                             true);
        entries.emplace_back(message(ours(Air::EntryStatus::Delivered),
                                     QStringLiteral("Thank you, reading it now"), Air::EntryMarks{},
                                     next()),
                             true);
        QGraphicsScene shot;
        qreal y = Space::s8;
        for (const auto& shown : entries) {
            shown.first->addToScene(&shot);
            layOut(*shown.first, width, shown.second);
            shown.first->layout(width, QPointF(0, y));
            y += shown.first->sceneBoundingRect().height();
        }
        // The end of the start, Read more, the reactions and what comes after: the top of the
        // note is words.
        const QRectF noteBox = entries[1].first->sceneBoundingRect();
        const qreal top = noteBox.bottom() - 260;
        const QRectF area(0, top, width, y + Space::s8 - top);
        const qreal scale = 2;
        QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                     QImage::Format_ARGB32_Premultiplied);
        image.setDevicePixelRatio(scale);
        image.fill(AirStyle::instance().color(Color::Bg));
        QPainter painter(&image);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::TextAntialiasing);
        shot.render(&painter, QRectF(QPointF(0, 0), area.size()), area);
        painter.end();
        const QString path = QDir(folder).filePath(
            QStringLiteral("long-%1.png").arg(dark ? QStringLiteral("dark") : QStringLiteral("light")));
        QVERIFY2(image.save(path), qPrintable(path));
        for (const auto& shown : entries) {
            shown.first->removeFromScene();
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief KHANDAQ (parity 28.11.2026): in the transcript a click on Read more shows the whole text
 * where its start was, the view staying where it is; a search whose match lies past the start of a
 * long text shows all of it and brings the match into view.
 */
void TestAirEntryLayout::readMoreAndASearchShowTheRestInTheTranscript()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x11});
    const ToxPk amina(bytes);
    FriendList friends;
    GroupList groups;
    friends.addFriend(1, amina, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog log(*core, friends, groups);
    const auto said = [&log, &amina](const QString& words, int secondsAgo) {
        Message text;
        text.content = words;
        text.isAction = false;
        text.timestamp = QDateTime::currentDateTime().addSecs(-secondsAgo);
        log.onMessageReceived(amina, text);
    };
    QString searched = longNote(300);
    const int needleAt = 20000;
    searched.insert(needleAt, QStringLiteral("the needle we look for "));
    const QString clicked = longNote(250);
    said(searched, 30);
    said(QStringLiteral("Two long notes for the trip"), 20);
    said(clicked, 10);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Person);
    transcript.resize(560, 800);
    // Shown, the transcript lays its lines out again at its width, and ends at the foot.
    QSignalSpy laidOut(&transcript, &ChatWidget::renderFinished);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto wordsShowing = [stage](const QString& words) -> Text* {
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType) {
                continue;
            }
            auto* const text = qobject_cast<Text*>(static_cast<ChatLineContent*>(item));
            if (text && text->getText() == words) {
                return text;
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(!laidOut.isEmpty() && wordsShowing(clicked) && wordsShowing(searched),
                             5000);

    // The last entry ends in view, Read more under it.
    Text* const start = wordsShowing(clicked);
    if (!start) {
        QFAIL("The clicked note is not in the transcript");
    }
    const AirReadMore* more = nullptr;
    for (QGraphicsItem* const item : stage->items()) {
        if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
            continue;
        }
        const auto* const part = qobject_cast<const AirReadMore*>(static_cast<ChatLineContent*>(item));
        if (part && part->isShown()
            && std::abs(part->sceneBoundingRect().top() - start->sceneBoundingRect().bottom()) < 60) {
            more = part;
        }
    }
    if (!more) {
        QFAIL("The clicked note has no Read more under it");
    }
    const QPointF moreWords = more->mapToScene(more->textRect().center());
    const QPoint atMore = transcript.mapFromScene(moreWords);
    QVERIFY2(transcript.viewport()->rect().contains(atMore),
             qPrintable(QStringLiteral("%1,%2").arg(atMore.x()).arg(atMore.y())));
    const qreal startTop = start->sceneBoundingRect().top();
    const int scrolled = transcript.verticalScrollBar()->value();
    const qreal startHeight = start->sceneBoundingRect().height();
    QTest::mouseClick(transcript.viewport(), Qt::LeftButton, Qt::NoModifier, atMore);
    // The whole words replace the start once the click is done with it.
    const auto tallerThan = [&wordsShowing](const QString& words, qreal height) {
        const Text* const text = wordsShowing(words);
        return text && text->sceneBoundingRect().height() > 5 * height;
    };
    QTRY_VERIFY_WITH_TIMEOUT(tallerThan(clicked, startHeight), 5000);
    Text* const whole = wordsShowing(clicked);
    if (!whole) {
        QFAIL("The clicked note left the transcript");
    }
    // The words go on where the start was: the view did not move to the end of the text.
    QCOMPARE(whole->sceneBoundingRect().top(), startTop);
    QCOMPARE(transcript.verticalScrollBar()->value(), scrolled);
    QVERIFY(!more->isShown());

    // The needle lies past the start of the first note: a search shows all of it.
    const Text* const searchedStart = wordsShowing(searched);
    if (!searchedStart) {
        QFAIL("The searched note is not in the transcript");
    }
    const qreal searchedStartHeight = searchedStart->sceneBoundingRect().height();
    transcript.startSearch(QStringLiteral("needle"), ParameterSearch());
    QTRY_VERIFY_WITH_TIMEOUT(tallerThan(searched, searchedStartHeight), 5000);
    Text* const found = wordsShowing(searched);
    if (!found) {
        QFAIL("The searched note left the transcript");
    }
    // The match is in view.
    const qreal matchY = found->mapToScene(QPointF(0, found->lineTopAt(needleAt))).y();
    const qreal viewTop = transcript.mapToScene(QPoint(0, 0)).y();
    const qreal viewBottom = transcript.mapToScene(QPoint(0, transcript.viewport()->height())).y();
    QVERIFY2(matchY >= viewTop && matchY < viewBottom,
             qPrintable(QStringLiteral("match at %1, view %2 to %3")
                            .arg(matchY)
                            .arg(viewTop)
                            .arg(viewBottom)));
}

/**
 * @brief KHANDAQ (#102): a search counts from the start of the words that travel, and the text of a
 * forward shows them without their header: the match comes into view where the text has it.
 */
void TestAirEntryLayout::aSearchFindsTheWordsUnderTheLineOfAForward()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x11});
    const ToxPk amina(bytes);
    FriendList friends;
    GroupList groups;
    friends.addFriend(1, amina, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog log(*core, friends, groups);
    // Headers of forwards, one over another, so that a match counted with them would be far from
    // where the text has it. KHANDAQ (02.12.2026, inbox #113): as many as a text shows so, each as
    // long as a header may be.
    QString header;
    for (int i = 0; i < Air::forwardMaxHeaders; ++i) {
        const QString said =
            QStringLiteral("Forwarded from somebody of quite a long name, %1 ").arg(i);
        header += Air::forwardMark() + said.leftJustified(Air::forwardHeaderMaxChars, QLatin1Char('x'))
                  + QLatin1Char('\n');
    }
    QString words = longNote(60);
    // Further from the start of the text and from its end than the view is tall.
    const int needleAt = 1200;
    words.insert(needleAt, QStringLiteral("the needle we look for "));
    Message text;
    text.content = header + words;
    text.isAction = false;
    text.timestamp = QDateTime::currentDateTime();
    log.onMessageReceived(amina, text);

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Person);
    transcript.resize(560, 400);
    QSignalSpy laidOut(&transcript, &ChatWidget::renderFinished);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    QGraphicsScene* const stage = transcript.QGraphicsView::scene();
    const auto shown = [stage, &text]() -> Text* {
        for (QGraphicsItem* const item : stage->items()) {
            if (item->type() != ChatLineContent::ChatLineContentType) {
                continue;
            }
            auto* const part = qobject_cast<Text*>(static_cast<ChatLineContent*>(item));
            if (part && part->getText() == text.content) {
                return part;
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(!laidOut.isEmpty() && shown(), 5000);
    const auto inView = [&transcript, &shown]() {
        const Text* const part = shown();
        if (part == nullptr) {
            return false;
        }
        const qreal matchY = part->mapToScene(QPointF(0, part->lineTopAt(needleAt))).y();
        const qreal viewTop = transcript.mapToScene(QPoint(0, 0)).y();
        return matchY >= viewTop && matchY < viewTop + transcript.viewport()->height();
    };
    // KHANDAQ (#102): the light of a message found, as of one a quote leads to.
    const auto lit = [stage]() {
        const QList<QGraphicsItem*> items = stage->items();
        return std::any_of(items.cbegin(), items.cend(), [](const QGraphicsItem* item) {
            const auto* const bubble = qgraphicsitem_cast<const AirBubbleItem*>(item);
            return bubble && bubble->light() > 0;
        });
    };
    // The transcript stands at its end, below the match.
    QTRY_VERIFY_WITH_TIMEOUT(!inView(), 5000);
    QVERIFY(!lit());
    transcript.startSearch(QStringLiteral("needle"), ParameterSearch());
    QTRY_VERIFY_WITH_TIMEOUT(inView(), 5000);
    QTRY_VERIFY(lit());
    QTRY_VERIFY_WITH_TIMEOUT(!lit(), 2 * ChatWidget::lightMs + 1000);
}

void TestAirEntryLayout::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);

    const ChatMessage::AirLook amina = member(QStringLiteral("Amina"), 2);
    const ChatMessage::AirLook bilal = member(QStringLiteral("Bilal Rahman"), 4);
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("56A1ADE4");
    meta.timeMs = 1764331500000;
    meta.authorName = amina.who;
    meta.words = QStringLiteral("The bus leaves the square at half past six, the second one at "
                                "seven, so we are in time");
    Air::EntryMarks edited;
    edited.edited = true;
    Air::EntryMarks reacted;
    reacted.react(QStringLiteral("person-1"), QStringLiteral("\U0001F44D"), true);
    reacted.react(QStringLiteral("person-2"), QStringLiteral("\U0001F44D"), true);
    reacted.react(QStringLiteral("person-3"), QStringLiteral("❤️"), true);
    const qreal width = 560;
    // A text whose last line is full, cut where a word ends when one of its starts fills it.
    const QString sentence = QStringLiteral("Please bring the tent, the stove, two lamps and the big pot "
                                        "for the evening meal by the lake");
    QString full = fullLastLine(amina, sentence, width, true);
    if (full.isEmpty()) {
        full = fullLastLine(amina, sentence, width);
    }
    QVERIFY(!full.isEmpty());

    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            const QColor ground = AirStyle::instance().color(Color::Bg);

            struct Shown
            {
                ChatMessage::Ptr entry;
                bool authorShown;
            };
            std::vector<Shown> entries;
            const auto add = [&](const ChatMessage::Ptr& entry, bool authorShown) {
                entries.push_back({entry, authorShown});
            };
            QDateTime when = fiveOClock;
            const auto next = [&when]() {
                when = when.addSecs(60);
                return when;
            };
            add(ChatMessage::createDayMark(QStringLiteral("Today"), *documents, *settings, style),
                false);
            add(message(amina, QStringLiteral("See you at five"), Air::EntryMarks{}, next()), true);
            add(message(amina, meta.words, Air::EntryMarks{}, next()), false);
            add(message(amina, full, Air::EntryMarks{}, next()), false);
            add(message(amina, QStringLiteral("نلتقي بعد صلاة العصر عند البوابة"),
                        Air::EntryMarks{}, next()),
                false);
            add(message(ours(Air::EntryStatus::Delivered), QStringLiteral("On my way"),
                        Air::EntryMarks{}, next()),
                true);
            add(message(ours(Air::EntryStatus::Seen), QStringLiteral("Five is fine, see you there"),
                        edited, next()),
                false);
            add(message(ours(Air::EntryStatus::Seen),
                        Air::replyHead(meta) + QStringLiteral("Then the second one"),
                        Air::EntryMarks{}, next()),
                false);
            // KHANDAQ (28.11.2026): a reply of ours after an edit: its quote over the new words.
            add(message(ours(Air::EntryStatus::Seen),
                        Air::replyHead(meta) + QStringLiteral("Then the one at seven, it is quieter"),
                        edited, next()),
                false);
            add(message(bilal, QStringLiteral("Who brings the water?"), reacted, next()), true);
            if (core) {
                ToxFile file(1, 0, QStringLiteral("route-to-the-camp.pdf"), QString(), 284000,
                             ToxFile::RECEIVING);
                file.status = ToxFile::FINISHED;
                add(ChatMessage::createFileTransferMessage(bilal, *core->getCoreFile(), file,
                                                           next(), Air::EntryMarks{}, *documents,
                                                           *smileys, *settings, style, messages),
                    false);
                // KHANDAQ (28.11.2026): a voice note sent as a reply, its quote over the card.
                ToxFile voice(2, 0, QStringLiteral("voice_5E6F7A8B.file.m4a"), QString(), 41000,
                              ToxFile::RECEIVING);
                voice.status = ToxFile::FINISHED;
                voice.replyHeader = Air::replyHead(meta);
                add(ChatMessage::createFileTransferMessage(bilal, *core->getCoreFile(), voice,
                                                           next(), Air::EntryMarks{}, *documents,
                                                           *smileys, *settings, style, messages),
                    false);
            }
            add(ChatMessage::createCallEntry(QStringLiteral("Call, 4:12"), false, next(),
                                             *documents, *settings, style),
                false);
            add(ChatMessage::createChatInfoMessage(
                    Air::fillSystemRow(QStringLiteral("The title is now Weekend camp"), {}),
                    ChatMessage::INFO, next(), *documents, *settings, style),
                false);
            add(message(ours(Air::EntryStatus::Transit), QStringLiteral("Leaving now"),
                        Air::EntryMarks{}, next()),
                true);

            QGraphicsScene scene;
            qreal y = Space::s8;
            for (const Shown& shown : entries) {
                shown.entry->addToScene(&scene);
                layOut(*shown.entry, width, shown.authorShown);
                shown.entry->layout(width, QPointF(0, y));
                y += shown.entry->sceneBoundingRect().height();
            }
            // The meta of each entry stays in the column.
            for (const Shown& shown : entries) {
                if (shown.entry->getLayout() != ChatLine::Layout::AirEntry) {
                    continue;
                }
                const Placed parts = placed(*shown.entry);
                QVERIFY(parts.time.left() >= Space::s16 - 0.01);
                QVERIFY(parts.time.right() <= width - Space::s16 + 0.01);
            }
            const QRectF area(0, 0, width, y + Space::s8);
            const qreal scale = 2;
            QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale),
                         QImage::Format_ARGB32_Premultiplied);
            image.setDevicePixelRatio(scale);
            image.fill(ground);
            QPainter painter(&image);
            painter.setRenderHint(QPainter::Antialiasing);
            painter.setRenderHint(QPainter::TextAntialiasing);
            scene.render(&painter, area, area);
            painter.end();
            const QString name =
                QStringLiteral("transcript-%1-%2")
                    .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"),
                         dark ? QStringLiteral("dark") : QStringLiteral("light"));
            const QString path = QDir(folder).filePath(name + QStringLiteral(".png"));
            QVERIFY2(image.save(path), qPrintable(path));
            for (const Shown& shown : entries) {
                shown.entry->removeFromScene();
            }
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief KHANDAQ (01.12.2026, #102): a day, the unread mark and a service line stand on a plate in
 * the middle of the column: the words 10 px from its sides and 4 from its top and bottom, its
 * corners 16 px round, at most half of its height; as wide as the words, at most the widest bubble,
 * then they wrap. The day is in ink-2 and the unread mark in ink, both at weight 500; a copy takes
 * neither. No side and no bubble.
 */
void TestAirEntryLayout::daysTheUnreadMarkAndServiceLinesStandOnPlates()
{
    const QString unreadWords = AirStrings::text(AirStrings::Text::TranscriptUnread);
    const ChatMessage::Ptr day =
        ChatMessage::createDayMark(QStringLiteral("Today"), *documents, *settings, style);
    const ChatMessage::Ptr unread =
        ChatMessage::createUnreadMark(unreadWords, *documents, *settings, style);
    const ChatMessage::Ptr info = ChatMessage::createChatInfoMessage(
        Air::fillSystemRow(QStringLiteral("The title is now Weekend camp"), {}), ChatMessage::INFO,
        fiveOClock, *documents, *settings, style);
    QVERIFY(info->getLayout() == ChatLine::Layout::AirSystem);
    struct Plated
    {
        ChatLine* line;
        int column;
    };
    const std::vector<Plated> marks = {{day.get(), 0}, {unread.get(), 0}, {info.get(), 1}};
    const qreal caption = AirStyle::instance().lineHeight(AirTokens::TextRole::Caption);
    // KHANDAQ (task 16, design/DESIGN.md "Appearance"): a role's line is a minimum. In a right-to-left interface Plex
    // Sans Arabic leads and draws the words, and its natural line is taller than the caption's.
    QFont arabicCaption = AirStyle::instance().font(AirTokens::TextRole::Caption);
    arabicCaption.setFamily(QString::fromLatin1(AirTokens::arabicFamily));
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    arabicCaption.setFamilies({QString::fromLatin1(AirTokens::arabicFamily)});
#endif
    const QFontMetricsF arabicMetrics(arabicCaption);
    const qreal arabicLine = std::max(caption, std::ceil(arabicMetrics.ascent() + arabicMetrics.descent()));
    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const qreal width : {600.0, 601.0, 1200.0, 160.0}) {
            const AirBubble::Column column = AirBubble::columnOf(width);
            for (const Plated& mark : marks) {
                mark.line->layout(width, QPointF(0, 40));
                const AirBubbleItem* const plate = mark.line->plateItem();
                if (plate == nullptr) {
                    QFAIL("The line has no plate");
                }
                const QRectF box = plate->box();
                QCOMPARE(mark.line->getContent(mark.column)->sceneBoundingRect(),
                         box.adjusted(Space::s10, Space::s4, -Space::s10, -Space::s4));
                QCOMPARE(mark.line->sceneBoundingRect(), QRectF(0, 40, width, box.height()));
                QVERIFY2(std::abs(box.center().x() - (column.start + column.width / 2)) <= 0.5,
                         qPrintable(QStringLiteral("a plate centred at %1 in a log of %2")
                                        .arg(QString::number(box.center().x()),
                                             QString::number(width))));
                QVERIFY(box.width() <= AirBubble::widestOf(column.width, 1.0, 0.0));
                const qreal radius = std::min<qreal>(AirTokens::Radius::bubble, box.height() / 2);
                QVERIFY(plate->corners() == AirBubble::sameCorners(radius));
                QVERIFY(mark.line->bubbleItem() == nullptr);
                QVERIFY(mark.line->bubbleRect().isEmpty());
                for (int part = 0; part < mark.line->getColumnCount(); ++part) {
                    QCOMPARE(mark.line->getContent(part)->isVisible(), part == mark.column);
                }
            }
            QCOMPARE(day->plateItem()->box().height(), (rightToLeft ? arabicLine : caption) + 2 * Space::s4);
        }
    }
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);

    // The words are of the caption at weight 500; more of them than the widest bubble holds wrap.
    QFont medium = AirStyle::instance().font(AirTokens::TextRole::Caption);
    medium.setWeight(QFont::Medium);
    for (const Plated& mark : {marks[0], marks[1]}) {
        const auto* const words = qobject_cast<const AirLabel*>(mark.line->getContent(0));
        if (words == nullptr) {
            QFAIL("The line has no words");
        }
        QCOMPARE(words->naturalWidth(),
                 QFontMetricsF(medium).horizontalAdvance(words->getSpokenText()));
        QCOMPARE(words->getText(), QString());
    }
    QCOMPARE(unread->getContent(0)->getSpokenText(), unreadWords);
    const ChatMessage::Ptr wide =
        ChatMessage::createUnreadMark(QStringLiteral("Unread messages of everybody in the camp"),
                                      *documents, *settings, style);
    wide->layout(160, QPointF(0, 0));
    const qreal wordsHeight = wide->getContent(0)->boundingRect().height();
    QVERIFY(wordsHeight >= 2 * caption);
    QCOMPARE(wide->plateItem()->box().height(), wordsHeight + 2 * Space::s4);
    // The widest bubble follows the message size.
    const QString many = QStringLiteral("Unread messages of everybody in the camp ").repeated(6);
    const ChatMessage::Ptr scaled =
        ChatMessage::createUnreadMark(many, *documents, *settings, style);
    scaled->layout(760, QPointF(0, 0));
    QVERIFY(scaled->plateItem()->box().width() <= 520);
    scaled->setMessageScale(1.1);
    scaled->layout(760, QPointF(0, 0));
    QVERIFY(scaled->plateItem()->box().width() > 520);

    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        for (const Plated& mark : marks) {
            QCOMPARE(mark.line->plateItem()->fill(),
                     AirStyle::instance().color(Color::ServicePlate));
        }
        const auto inkOf = [](const ChatLine& line) {
            const auto* const words = qobject_cast<const AirLabel*>(line.getContent(0));
            return words ? words->paintedColor() : QColor();
        };
        QCOMPARE(inkOf(*day), AirStyle::instance().color(Color::Ink2));
        QCOMPARE(inkOf(*unread), AirStyle::instance().color(Color::Ink));
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * @brief KHANDAQ (01.12.2026, #102): the day over a scrolled log is the plate of a day mark: as
 * tall, in the middle of the widget, on the ground of the log; a longer day than the widget holds
 * is cut.
 */
void TestAirEntryLayout::theDayOverTheLogStandsOnTheSamePlate()
{
    AirDayPlate day;
    day.setText(QStringLiteral("28.11.2026"));
    day.resize(600, day.sizeHint().height());
    const QRect plate = day.plateRect();
    QCOMPARE(plate.height(),
             AirStyle::instance().lineHeight(AirTokens::TextRole::Caption) + 2 * Space::s4);
    QVERIFY(std::abs(plate.left() - (600 - plate.right() - 1)) <= 1);
    QVERIFY(plate.top() > 0);
    const ChatMessage::Ptr mark =
        ChatMessage::createDayMark(day.text(), *documents, *settings, style);
    mark->layout(600, QPointF(0, 0));
    QVERIFY(std::abs(mark->plateItem()->box().width() - plate.width()) <= 1.0);
    const QImage image = day.grab().toImage();
    const qreal dpr = image.devicePixelRatio();
    const QPoint inside(qRound((plate.left() + Space::s6) * dpr),
                        qRound(plate.center().y() * dpr));
    QCOMPARE(image.pixelColor(inside), AirStyle::instance().color(Color::ServicePlate));
    QCOMPARE(image.pixelColor(QPoint(2, 2)), AirStyle::instance().color(Color::Bg));
    day.resize(60, day.height());
    QVERIFY(day.plateRect().width() <= 60 - 2 * Space::s16);
}

/**
 * @brief KHANDAQ (30.11.2026, owner task 9): the system rows of a group, as on the owner's
 * screenshot (three members joined, one after another) but compact: each on its plate (#102) in the
 * middle of the column, in the caption, 2 px from the next row, the time not shown. A name that
 * opens its member's menu is in their tone and a step bolder, the rest in ink-2, as a name of
 * before is; a row longer than two lines cuts its names, not its words.
 */
void TestAirEntryLayout::aSystemRowStandsCompactInTheMiddleAndSetsItsNamesApart()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    const auto keyOf = [](char byte) { return ToxPk(QByteArray(ToxPk::size, byte)); };
    const ToxPk bilal = keyOf('\x22');
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    QDateTime when = fiveOClock;
    const auto say = [&](const QString& words) {
        Message message;
        message.content = words;
        message.isAction = false;
        when = when.addSecs(60);
        message.timestamp = when;
        log.onMessageReceived(bilal, message);
    };
    const auto add = [&](SystemMessageType type, const SystemMessage::Args& args) {
        SystemMessage row;
        row.messageType = type;
        when = when.addSecs(60);
        row.timestamp = when;
        row.args = args;
        log.addSystemMessage(row);
    };
    const QString longName = QStringLiteral("Abdurrahman ibn Abdullah ibn Muhammad al-Qahtani")
                                 .repeated(3);
    say(QStringLiteral("Salam, who brings the water?"));
    add(SystemMessageType::userJoinedGroup,
        Air::withMemberKey({QStringLiteral("Usama")}, keyOf('\x44')));
    // The author of the messages around the rows: his name in a row and over a message.
    add(SystemMessageType::userJoinedGroup, Air::withMemberKey({QStringLiteral("Bilal")}, bilal));
    add(SystemMessageType::userJoinedGroup,
        Air::withMemberKey({QStringLiteral("Uncle")}, keyOf('\x66')));
    // A row of before: its name is words.
    add(SystemMessageType::userLeftGroup, {QStringLiteral("Yusuf")});
    add(SystemMessageType::userJoinedGroup, Air::withMemberKey({longName}, keyOf('\x77')));
    add(SystemMessageType::peerNameChanged,
        Air::withMemberKey({longName, longName + QStringLiteral(" the second")}, keyOf('\x77')));
    say(QStringLiteral("I bring the water"));

    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 600);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    std::vector<ChatLine::Ptr> lines;
    const auto rowsShown = [&] {
        lines = transcript.spokenLines();
        return static_cast<int>(
            std::count_if(lines.begin(), lines.end(), [](const ChatLine::Ptr& line) {
                return line->getLayout() == ChatLine::Layout::AirSystem;
            }));
    };
    QTRY_COMPARE_WITH_TIMEOUT(rowsShown(), 6, 5000);
    // The day mark, the message, the six rows, the message.
    QCOMPARE(lines.size(), size_t{9});
    const auto rowOf = [&lines](size_t at) {
        return qobject_cast<AirSystemLine*>(lines[at]->getContent(1));
    };
    for (size_t at = 2; at <= 7; ++at) {
        QVERIFY(rowOf(at));
    }

    const AirBubble::Column column =
        AirBubble::columnOf(lines[2]->sceneBoundingRect().width());
    const qreal middle = column.start + column.width / 2;
    const qreal lineHeight = AirStyle::instance().lineHeight(AirTokens::TextRole::Caption);
    // The entries of the transcript came a minute apart from 17:06: a row says one of their times.
    const auto saysATime = [](const QString& spoken) {
        for (int minute = 6; minute <= 14; ++minute) {
            if (spoken.contains(bubbleTime(QTime(17, minute)))) {
                return true;
            }
        }
        return false;
    };
    for (size_t at = 2; at <= 7; ++at) {
        const ChatLine& line = *lines[at];
        AirSystemLine* const row = rowOf(at);
        // The time stays in a copy and in what a screen reader says, and is not shown.
        QVERIFY(!line.getContent(2)->isVisible());
        QVERIFY(!line.getContent(0)->isVisible());
        QVERIFY2(saysATime(line.spokenText()), qPrintable(line.spokenText()));
        // The parts not shown are not laid out: they take no room, nor a press.
        QVERIFY(line.getContent(2)->boundingRect().isEmpty());
        QVERIFY(line.getContent(0)->boundingRect().isEmpty());
        // Each line of words in the middle of the column.
        QRectF last;
        qreal baseline = 0;
        QVERIFY(row->lastTextLine(&last, &baseline));
        const qreal centre = row->sceneBoundingRect().left() + last.center().x();
        QVERIFY2(std::abs(centre - middle) <= 1.0,
                 qPrintable(QStringLiteral("row %1 centred at %2, not %3")
                                .arg(QString::number(at), QString::number(centre),
                                     QString::number(middle))));
        QVERIFY(row->lineCount() >= 1);
        QVERIFY(row->lineCount() <= AirSystemLine::maxLines);
        // Its words are as wide as the longest of their lines, on their plate.
        const AirBubbleItem* const plate = line.plateItem();
        if (plate == nullptr) {
            QFAIL("A row has no plate");
        }
        QCOMPARE(row->sceneBoundingRect(),
                 plate->box().adjusted(Space::s10, Space::s4, -Space::s10, -Space::s4));
        QCOMPARE(row->boundingRect().height(), row->lineCount() * lineHeight);
        QCOMPARE(plate->fill(), AirStyle::instance().color(Color::ServicePlate));
        QVERIFY(last.left() >= -0.5);
        QVERIFY(last.right() <= row->boundingRect().width() + 0.5);
    }
    // The first row stands 8 px under the message, each next one 2 px under the plate of the one
    // before it, the message after them 8 px under the last.
    const ChatLine& message = *lines[1];
    QCOMPARE(lines[2]->sceneBoundingRect().top(),
             message.sceneBoundingRect().bottom() + Space::s8);
    QCOMPARE(lines[2]->sceneBoundingRect().height(),
             qreal(Space::s4) + lineHeight + qreal(Space::s4));
    for (size_t at = 3; at <= 7; ++at) {
        QCOMPARE(lines[at]->sceneBoundingRect().top(),
                 lines[at - 1]->sceneBoundingRect().bottom() + Space::s2);
    }
    QCOMPARE(lines[8]->sceneBoundingRect().top(),
             lines[7]->sceneBoundingRect().bottom() + Space::s8);

    // KHANDAQ (names, 01.12.2026): a name comes cleaned and no longer than the rules keep one
    // (docs/NAMES.md §5.1, 64 code points): the row of a name of 144 letters names what the rules
    // keep of it, whole, and the column holds it.
    const QString kept = Names::sanitizeIncomingName(longName);
    QVERIFY(!kept.isEmpty());
    QVERIFY(kept.size() < longName.size());
    const QString joinedWords = kept + QStringLiteral(" has joined the group");
    AirSystemLine* const capped = rowOf(6);
    QCOMPARE(capped->names().at(0).name, kept);
    QCOMPARE(capped->getText(), joinedWords);
    QVERIFY(capped->lineCount() <= AirSystemLine::maxLines);
    QVERIFY(rowOf(7)->lineCount() <= AirSystemLine::maxLines);

    // A long name is cut in a column too narrow for its row, and the words of the row stay whole
    // on two lines; the menu and a copy keep the whole name. Two lines of this column hold 80 % of
    // the words: the name has to give.
    const QFontMetricsF caption(AirStyle::instance().font(AirTokens::TextRole::Caption));
    const qreal narrow = caption.horizontalAdvance(joinedWords) * 0.4;
    AirSystemLine cut(capped->getRow());
    cut.setWidth(narrow);
    QCOMPARE(cut.lineCount(), 2);
    QVERIFY(cut.shownText().endsWith(QStringLiteral(" has joined the group")));
    QVERIFY(cut.shownText().contains(QChar(0x2026)));
    QVERIFY(cut.shownText().size() < cut.getText().size());
    QCOMPARE(cut.names().at(0).name, kept);
    QCOMPARE(cut.getText(), joinedWords);
    cut.selectionTripleClick(QPointF());
    QCOMPARE(cut.getSelectedText(), joinedWords);
    cut.selectionCleared();
    QVERIFY(!cut.nameRect(0).isEmpty());
    AirSystemLine twoCut(rowOf(7)->getRow());
    twoCut.setWidth(narrow);
    QVERIFY(twoCut.lineCount() <= 2);
    QVERIFY(twoCut.shownText().contains(QStringLiteral(" is now known as ")));
    QCOMPARE(twoCut.shownText().count(QChar(0x2026)), 2);

    // Measured once for a room, the lines lie as they lay in any room their words fit, centred in
    // it; a name is found where it is drawn.
    AirSystemLine measured(rowOf(2)->getRow());
    const qreal natural = measured.measureWithin(400).width;
    QVERIFY(natural > 0);
    QVERIFY(natural < 400);
    measured.setWidth(static_cast<float>(natural));
    QCOMPARE(measured.boundingRect(), QRectF(0, 0, natural, lineHeight));
    QRectF only;
    qreal onlyBaseline = 0;
    QVERIFY(measured.lastTextLine(&only, &onlyBaseline));
    QVERIFY(std::abs(only.center().x() - natural / 2) <= 0.5);
    QVERIFY(measured.nameRect(0).left() >= -0.5);
    QVERIFY(measured.nameRect(0).right() <= natural + 0.5);
    QCOMPARE(measured.measureWithin(400).width, natural);
    QCOMPARE(measured.boundingRect().width(), natural);

    // The inks: the scene drawn at twice its size, the inkiest pixel of a part of a row.
    const QColor ground = AirStyle::instance().color(Color::ServicePlate);
    const auto inkiest = [&](const QRectF& sceneArea) {
        const qreal scale = 2;
        QImage image(qCeil(sceneArea.width() * scale), qCeil(sceneArea.height() * scale),
                     QImage::Format_ARGB32_Premultiplied);
        image.setDevicePixelRatio(scale);
        image.fill(ground);
        QPainter painter(&image);
        painter.setRenderHint(QPainter::TextAntialiasing);
        transcript.QGraphicsView::scene()->render(&painter, QRectF(QPointF(0, 0), sceneArea.size()),
                                                  sceneArea);
        painter.end();
        QColor found = ground;
        int farthest = -1;
        for (int y = 0; y < image.height(); ++y) {
            for (int x = 0; x < image.width(); ++x) {
                const QColor pixel = image.pixelColor(x, y);
                const int distance = std::abs(pixel.red() - ground.red())
                                     + std::abs(pixel.green() - ground.green())
                                     + std::abs(pixel.blue() - ground.blue());
                if (distance > farthest) {
                    farthest = distance;
                    found = pixel;
                }
            }
        }
        return found;
    };
    const auto near = [](const QColor& a, const QColor& b) {
        return std::abs(a.red() - b.red()) <= 24 && std::abs(a.green() - b.green()) <= 24
               && std::abs(a.blue() - b.blue()) <= 24;
    };
    const QColor ink = AirStyle::instance().color(Color::Ink);
    const QColor ink2 = AirStyle::instance().color(Color::Ink2);
    const auto toneOf = [](const ToxPk& key) {
        return AirStyle::instance().tone(Air::toneIndex(key.toString()));
    };
    // A name that opens takes its member's tone, the one their name over a message takes.
    AirSystemLine* const usama = rowOf(2);
    QVERIFY(usama->opens(0));
    const QRectF usamaName = usama->mapRectToScene(usama->nameRect(0));
    QRectF usamaWords = usama->sceneBoundingRect();
    usamaWords.setLeft(usamaName.right() + 6);
    QVERIFY2(near(inkiest(usamaName), toneOf(keyOf('\x44'))),
             qPrintable(inkiest(usamaName).name()));
    QVERIFY(!near(inkiest(usamaName), ink));
    QVERIFY2(near(inkiest(usamaWords), ink2), qPrintable(inkiest(usamaWords).name()));
    // Bilal's name in a row is in the colour of his name over his message.
    AirSystemLine* const bilalRow = rowOf(3);
    QVERIFY(bilalRow->opens(0));
    const QRectF bilalName = bilalRow->mapRectToScene(bilalRow->nameRect(0));
    QVERIFY(message.getContent(0)->isVisible());
    const QColor authorInk = inkiest(message.getContent(0)->sceneBoundingRect());
    QVERIFY2(near(authorInk, toneOf(bilal)), qPrintable(authorInk.name()));
    QVERIFY2(near(inkiest(bilalName), authorInk),
             qPrintable(inkiest(bilalName).name() + QStringLiteral(" / ") + authorInk.name()));
    // Each member in their own tone: Uncle's is not Bilal's.
    AirSystemLine* const uncle = rowOf(4);
    QVERIFY(uncle->opens(0));
    const QRectF uncleName = uncle->mapRectToScene(uncle->nameRect(0));
    QVERIFY(!near(toneOf(keyOf('\x66')), toneOf(bilal)));
    QVERIFY2(near(inkiest(uncleName), toneOf(keyOf('\x66'))),
             qPrintable(inkiest(uncleName).name()));
    // The name of before reads as the words around it.
    AirSystemLine* const yusuf = rowOf(5);
    QVERIFY(!yusuf->opens(0));
    const QRectF yusufName = yusuf->mapRectToScene(yusuf->nameRect(0));
    QVERIFY2(near(inkiest(yusufName), ink2), qPrintable(inkiest(yusufName).name()));
    // A name that opens is a step bolder: it takes more room than the same name that does not.
    QFont words = AirStyle::instance().font(AirTokens::TextRole::Caption);
    words.setWeight(QFont::Normal);
    QFont bolder = words;
    bolder.setWeight(QFont::Medium);
    QVERIFY(usamaName.width() > QFontMetricsF(words).horizontalAdvance(QStringLiteral("Usama")));
    QVERIFY(std::abs(usamaName.width()
                     - QFontMetricsF(bolder).horizontalAdvance(QStringLiteral("Usama")))
            <= 1.0);

    // In both themes the two inks and every tone of a member read on the plate at AA, 4.5:1 and
    // more, and what is chosen of a row reads on the ground it is painted on.
    const auto luminance = [](const QColor& color) {
        const auto channel = [](qreal value) {
            return value <= 0.03928 ? value / 12.92 : std::pow((value + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * channel(color.redF()) + 0.7152 * channel(color.greenF())
               + 0.0722 * channel(color.blueF());
    };
    const auto contrast = [&luminance](const QColor& a, const QColor& b) {
        const qreal la = luminance(a);
        const qreal lb = luminance(b);
        return (std::max(la, lb) + 0.05) / (std::min(la, lb) + 0.05);
    };
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        const QColor plate = AirStyle::instance().color(Color::ServicePlate);
        QVERIFY(contrast(AirStyle::instance().color(Color::Ink), plate) >= 4.5);
        QVERIFY(contrast(AirStyle::instance().color(Color::Ink2), plate) >= 4.5);
        // What is chosen stands as a selection does (#102, the redesign v2): on the accent in its own
        // ink while the row has the focus, else on the chosen ground of our bubble in the ink; never on
        // line-strong, a border's colour. The row is painted at twice its size with all of it chosen:
        // how much of it is the ground, and the inkiest pixel of what stands on that ground.
        const QColor accent = AirStyle::instance().color(Color::Accent);
        const QColor onAccent = AirStyle::instance().color(Color::OnAccent);
        const QColor chosenGround = AirStyle::instance().color(Color::BubbleOwnSelected);
        const QColor border = AirStyle::instance().color(Color::LineStrong);
        const QColor inkOfTheme = AirStyle::instance().color(Color::Ink);
        QVERIFY(contrast(onAccent, accent) >= 4.5);
        QVERIFY(contrast(inkOfTheme, chosenGround) >= 4.5);
        AirSystemLine chosen(rowOf(2)->getRow());
        chosen.setWidth(400);
        chosen.selectionTripleClick(QPointF());
        QCOMPARE(chosen.getSelectedText(), chosen.getText());
        struct Painted
        {
            int groundPixels = 0;
            int borderPixels = 0;
            QColor inkiest;
        };
        const auto paintedOn = [&chosen, &border](const QColor& underneath) {
            const qreal scale = 2;
            const QRectF area = chosen.boundingRect();
            QImage image(qCeil(area.width() * scale), qCeil(area.height() * scale), QImage::Format_ARGB32);
            image.setDevicePixelRatio(scale);
            image.fill(Qt::transparent);
            QPainter painter(&image);
            painter.setRenderHint(QPainter::TextAntialiasing);
            painter.translate(-area.topLeft());
            chosen.paint(&painter, nullptr, nullptr);
            painter.end();
            Painted painted;
            int farthest = -1;
            for (int y = 0; y < image.height(); ++y) {
                for (int x = 0; x < image.width(); ++x) {
                    const QRgb pixel = image.pixel(x, y);
                    painted.groundPixels += pixel == underneath.rgb() ? 1 : 0;
                    painted.borderPixels += pixel == border.rgb() ? 1 : 0;
                    if (qAlpha(pixel) != 255) {
                        continue;
                    }
                    const int distance = std::abs(qRed(pixel) - underneath.red())
                                         + std::abs(qGreen(pixel) - underneath.green())
                                         + std::abs(qBlue(pixel) - underneath.blue());
                    if (distance > farthest) {
                        farthest = distance;
                        painted.inkiest = QColor(pixel);
                    }
                }
            }
            return painted;
        };
        const Painted focused = paintedOn(accent);
        QVERIFY(focused.groundPixels > 400);
        QCOMPARE(focused.borderPixels, 0);
        QVERIFY2(near(focused.inkiest, onAccent), qPrintable(focused.inkiest.name()));
        chosen.selectionFocusChanged(false);
        const Painted unfocused = paintedOn(chosenGround);
        QVERIFY(unfocused.groundPixels > 400);
        QCOMPARE(unfocused.borderPixels, 0);
        QVERIFY2(near(unfocused.inkiest, inkOfTheme), qPrintable(unfocused.inkiest.name()));
        QCOMPARE(paintedOn(accent).groundPixels, 0);
        for (int tone = 0; tone < AirTokens::toneCount; ++tone) {
            const qreal ratio = contrast(AirStyle::instance().tone(tone), plate);
            QVERIFY2(ratio >= 4.5, qPrintable(QStringLiteral("tone %1 at %2:1 in the %3 theme")
                                                  .arg(QString::number(tone + 1),
                                                       QString::number(ratio, 'f', 2),
                                                       dark ? QStringLiteral("dark")
                                                            : QStringLiteral("light"))));
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

/**
 * KHANDAQ (30.11.2026, owner task 9): pictures of the system rows in both themes and both
 * directions, the right-to-left ones in Arabic: one row, three in a row, two names, a long name and
 * an Arabic name, between two messages. Written only when KHANDAQ_TRANSCRIPT_SHOTS names a folder.
 */
void TestAirEntryLayout::systemRowScreenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the transcript");
    }
    Q_INIT_RESOURCE(translations);
    const auto keyOf = [](char byte) { return ToxPk(QByteArray(ToxPk::size, byte)); };
    for (const bool rightToLeft : {false, true}) {
        Translator::translate(rightToLeft ? QStringLiteral("ar") : QStringLiteral("en"));
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            FriendList friends;
            GroupList groups;
            SessionChatLog log(*core, friends, groups);
            QDateTime when = fiveOClock;
            const auto say = [&](const QString& words) {
                Message message;
                message.content = words;
                message.isAction = false;
                when = when.addSecs(60);
                message.timestamp = when;
                log.onMessageReceived(keyOf('\x22'), message);
            };
            const auto add = [&](SystemMessageType type, const QString& first,
                                 const QString& second, char key) {
                SystemMessage row;
                row.messageType = type;
                when = when.addSecs(60);
                row.timestamp = when;
                row.args = Air::withMemberKey({first, second}, keyOf(key));
                log.addSystemMessage(row);
                when = when.addSecs(60);
            };
            say(rightToLeft ? QStringLiteral("السلام عليكم، من يحضر الماء؟")
                            : QStringLiteral("Salam, who brings the water?"));
            add(SystemMessageType::userJoinedGroup, QStringLiteral("Amina"), QString(), '\x33');
            say(rightToLeft ? QStringLiteral("أنا") : QStringLiteral("I do"));
            add(SystemMessageType::userJoinedGroup, QStringLiteral("Usama"), QString(), '\x44');
            add(SystemMessageType::userJoinedGroup, QStringLiteral("Tester"), QString(), '\x55');
            add(SystemMessageType::userJoinedGroup, QStringLiteral("Uncle"), QString(), '\x66');
            add(SystemMessageType::peerNameChanged, QStringLiteral("Bilal"),
                QStringLiteral("Bilal Rahman"), '\x22');
            add(SystemMessageType::userJoinedGroup,
                QStringLiteral("Abdurrahman ibn Abdullah ibn Muhammad al-Qahtani").repeated(3),
                QString(), '\x77');
            add(SystemMessageType::userLeftGroup, QStringLiteral("عبد الرحمن"), QString(), '\x78');
            say(rightToLeft ? QStringLiteral("مرحبا") : QStringLiteral("Welcome"));

            ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages,
                                  nullptr, ChatWidget::Kind::Group);
            transcript.resize(560, 520);
            transcript.show();
            QVERIFY(QTest::qWaitForWindowExposed(&transcript));
            QTRY_VERIFY_WITH_TIMEOUT(transcript.spokenLines().size() >= 11, 5000);
            QTest::qWait(200);
            const QString name =
                QStringLiteral("system-rows-%1-%2")
                    .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"),
                         dark ? QStringLiteral("dark") : QStringLiteral("light"));
            const QString path = QDir(folder).filePath(name + QStringLiteral(".png"));
            QVERIFY2(transcript.viewport()->grab().save(path), qPrintable(path));
        }
    }
    Translator::translate(QStringLiteral("en"));
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

int main(int argc, char* argv[])
{
    // The entries need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The entries need a Settings, which reads and writes the settings of the home folder: the
    // test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them: the line heights are theirs.
    AirStyle::installFonts();
    TestAirEntryLayout test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airentrylayout_test.moc"
