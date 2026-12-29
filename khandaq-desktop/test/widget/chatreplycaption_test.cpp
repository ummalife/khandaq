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

// KHANDAQ (01.12.2026, inbox #109): a reply to a photo or a video with a caption quotes the
// caption, and a click on that quote brings the picture and its caption to the middle together and
// lights both: the cases the clients share, read where the repository keeps them
// (tools/replies/reply_vectors.json), on a transcript that draws them, then what those do not say.
// KHANDAQ (02.12.2026, inbox #115): and whom the head of a reply names, as a reply begun names them
// and as the line over its quote shows them ("heads" there).
// KHANDAQ (02.12.2026, inbox #113): and a forward: what a chat tells the writer of one
// (GenericChatForm::forwardEntries, Air::writeForward), and how it shows one, in Saved Messages
// above all (the "glue" of tools/forwards/forward_vectors.json; test_airforward reads its cases).

#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airforwardtargets.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airsource.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airreplytarget.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/systemmessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/form/genericchatform.h"
#include "src/widget/form/notesform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoreidhandler.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"

#include <QApplication>
#include <QColor>
#include <QDateTime>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTranslator>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <functional>
#include <initializer_list>
#include <iterator>
#include <map>
#include <memory>
#include <set>
#include <tuple>
#include <utility>
#include <vector>

#ifndef KHANDAQ_REPLY_VECTORS
#error "KHANDAQ_REPLY_VECTORS names tools/replies/reply_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_CAPTION_VECTORS
#error "KHANDAQ_CAPTION_VECTORS names tools/chatlist-line/caption_vectors.json"
#endif

namespace {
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

/** A chat that starts a reply as its menu does. */
class ReplyingForm : public GenericChatForm
{
public:
    using GenericChatForm::GenericChatForm;

    bool replyTo(ChatLogIdx idx, const QString& words = QString())
    {
        return startReply(idx, words);
    }

protected:
    void onScreenshotClicked() override {}
    void onAttachClicked() override {}
};

/**
 * KHANDAQ (02.12.2026, inbox #115): a chat that names whom a reply answers as the chat of a person
 * and that of a group do (ChatForm::replyAuthorOf, GroupChatForm::replyAuthorOf): us by the key it
 * knows us by and the name we gave ourselves, anybody else by the name they gave themselves.
 */
class NamingForm : public ReplyingForm
{
public:
    using ReplyingForm::ReplyingForm;

    /** The key of our profile, and the one the chat knows us by. */
    ToxPk selfKey;
    ToxPk ourKey;
    /** Our name, as we gave it. */
    QString ourName;
    /** The names the others gave themselves, by their keys. */
    std::map<QString, QString> names;
    /**
     * KHANDAQ (02.12.2026, inbox #113): the chat a forward comes from and the title of its group,
     * as NotesForm and GroupChatForm say them.
     */
    Air::ForwardWhere where = Air::ForwardWhere::Person;
    QString title;

    /** KHANDAQ (inbox #113): Forward on the entries, as the menu and the bar of the chosen start it. */
    using GenericChatForm::forwardEntries;
    /**
     * KHANDAQ (inbox #113): the transcript names the author of a forward an older version wrote
     * with its word for them by their own name, as ChatForm and GroupChatForm tell it.
     */
    void tellOwnNames()
    {
        chatWidget->setOwnNames([this](const ChatLogItem& item) { return replyAuthorOf(item).name; });
    }

protected:
    Air::ForwardWhere forwardsFrom() const override
    {
        return where;
    }
    QString forwardGroupTitle() const override
    {
        return title;
    }
    ReplyAuthor replyAuthorOf(const ChatLogItem& item) const override
    {
        ReplyAuthor author;
        if (item.getSender() == selfKey) {
            author.self = true;
            author.key = ourKey;
            author.name = ourName;
            return author;
        }
        author.key = item.getSender();
        const auto found = names.find(author.key.toString());
        author.name = Names::cleanIncomingName(found == names.end() ? QString() : found->second);
        return author;
    }
};

/**
 * KHANDAQ (inbox #153): a chat that records what a forward hands its send paths, as ChatForm,
 * GroupChatForm and NotesForm send them.
 */
class TakingForm : public NamingForm
{
public:
    using NamingForm::NamingForm;

    QStringList sent;

protected:
    void sendPreparedFiles(const QStringList& paths) override
    {
        sent.append(QStringLiteral("files ") + paths.join(QLatin1Char(',')));
    }
    void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum) override
    {
        sent.append((asAlbum ? QStringLiteral("album ") : QStringLiteral("files ")) + paths.join(QLatin1Char(','))
                    + QStringLiteral(" caption ") + caption);
    }
    // KHANDAQ (inbox #171): a forwarded file or album with its line.
    void sendForwardedWithLine(const QStringList& paths, const QString& line, bool asAlbum) override
    {
        sent.append((asAlbum ? QStringLiteral("album ") : QStringLiteral("files "))
                    + paths.join(QLatin1Char(',')) + QStringLiteral(" line ") + line);
    }
};

/** Who the quote of a reply names, by the end of a key (ChatWidget::setReplyAuthors). */
using ReplyAuthors = std::function<Air::QuotedAuthor(const QString& keyEnd)>;

/** KHANDAQ (inbox #113): what Forward on the entries at places hands the window. */
QVector<Air::ForwardItem> forwardOf(NamingForm& form, std::initializer_list<int> places)
{
    QVector<Air::ForwardItem> handed;
    const QMetaObject::Connection connection =
        QObject::connect(&form, &GenericChatForm::forwardRequested,
                         [&handed](const QVector<Air::ForwardItem>& items, bool) { handed = items; });
    std::vector<ChatLogIdx> entries;
    for (const int place : places) {
        entries.emplace_back(static_cast<size_t>(place));
    }
    form.forwardEntries(entries);
    QObject::disconnect(connection);
    return handed;
}

/** What each of items writes in English (Air::writeForward), to people or to Saved Messages. */
QStringList writtenOf(const QVector<Air::ForwardItem>& items, bool toSaved)
{
    QStringList written;
    for (const Air::ForwardItem& item : items) {
        written.append(Air::writeForward(item.row, toSaved, Air::englishForwardWords()));
    }
    return written;
}

/** A header as this desktop writes it in English: whom it names, nobody for none, and the group. */
QString headerOf(const QString& name, const QString& group = QString())
{
    const QString inGroup = group.isEmpty() ? QString() : Air::forwardDot() + Names::isolate(group);
    return Air::forwardMark()
           + (name.isEmpty() ? QStringLiteral("Forwarded") + inGroup
                             : QStringLiteral("Forwarded from %1").arg(Names::isolate(name) + inGroup))
           + QLatin1Char('\n');
}

/** What the line over the words of a forward says on line (empty for none); "no line" for no place for one. */
QString forwardLineOver(const ChatLine& line)
{
    for (int column = 0;; ++column) {
        ChatLineContent* const part = line.getContent(column);
        if (!part) {
            return QStringLiteral("no line");
        }
        if (const auto* const forward = qobject_cast<AirForwardLine*>(part)) {
            return forward->getSpokenText();
        }
    }
}

/** "Forwarded from" and name, isolated, as a line over a forward says it in English. */
QString forwardedFrom(const QString& name)
{
    return QStringLiteral("Forwarded from ") + Names::isolate(name);
}

/** Whom a quote names, as a comparison that fails says it. */
QString describe(const Air::QuotedAuthor& author)
{
    QString kind;
    switch (author.kind) {
    case Air::QuotedAuthor::Kind::Unknown:
        kind = QStringLiteral("nobody known");
        break;
    case Air::QuotedAuthor::Kind::Unconfirmed:
        kind = QStringLiteral("an author nobody confirmed");
        break;
    case Air::QuotedAuthor::Kind::Header:
        kind = QStringLiteral("the name that came");
        break;
    case Air::QuotedAuthor::Kind::Person:
        kind = QStringLiteral("somebody known");
        break;
    case Air::QuotedAuthor::Kind::Us:
        kind = QStringLiteral("us");
        break;
    }
    return QStringLiteral("%1 \"%2\" in tone %3").arg(kind, author.name).arg(author.tone);
}

/** The quote over line; null for none. */
AirQuote* quoteIn(const ChatLine& line)
{
    for (int column = 0;; ++column) {
        ChatLineContent* const part = line.getContent(column);
        if (!part) {
            return nullptr;
        }
        if (auto* const quote = qobject_cast<AirQuote*>(part)) {
            return quote;
        }
    }
}

/**
 * The words of a writer in a language the clients out there do not read, made up: every word of
 * the Air screen between guillemets, its plural forms too.
 */
class StandInWords : public QTranslator
{
public:
    QString translate(const char* context, const char* sourceText, const char* disambiguation,
                      int n) const override
    {
        std::ignore = disambiguation;
        std::ignore = n;
        if (QLatin1String(context) != QLatin1String(AirStrings::context)) {
            return QString();
        }
        return QStringLiteral("\u00AB") + QString::fromUtf8(sourceText) + QStringLiteral("\u00BB");
    }

    bool isEmpty() const override
    {
        return false;
    }
};

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_REPLY_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the cases of the line of a chat's row over
 * a picture and its caption, where the repository keeps them.
 */
QJsonObject captionVectors()
{
    QFile file(QStringLiteral(KHANDAQ_CAPTION_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/**
 * KHANDAQ (inbox #256): the one case of the line the desktop shows otherwise, by its name there.
 * The desktop does not follow docs/MESSAGE-TIME-AND-EDITS.md 2.4.4 yet: it keeps a text of a
 * person by when it came, so words that came 9 s after a photo they say came before stand after
 * it, a second after it, and are its caption, in the conversation and in the row alike.
 */
QString notOnTheDesktopYet()
{
    return QStringLiteral("Words that came right after the photo but waited 9 s after the second "
                          "they say are not its caption.");
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

QString textIn(const QJsonObject& object, const QString& name)
{
    return object.value(name).toString();
}

/** The name a case of the heads knows somebody by: the one they gave themselves. */
QString nameIn(const QJsonObject& known, const QString& author)
{
    return textIn(known.value(author).toObject(), QStringLiteral("name"));
}

/** A log that knows which of its texts are for one member of the group. */
class CaseLog : public SessionChatLog
{
public:
    using SessionChatLog::SessionChatLog;

    Air::PrivateEntry privateEntry(ChatLogIdx idx) const override
    {
        const auto found = privates.find(idx);
        return found == privates.end() ? Air::PrivateEntry() : found->second;
    }

    std::map<ChatLogIdx, Air::PrivateEntry> privates;
};

/**
 * KHANDAQ (02.12.2026, inbox #115): a log that holds the newest entries and reads the older ones by
 * their time from a history, stored, as ChatHistory does: those stand before the ones it holds.
 */
class HistoryLog : public CaseLog
{
public:
    HistoryLog(const CaseLog& stored_, ChatLogIdx next, const ICoreIdHandler& idHandler,
               FriendList& friends, GroupList& groups)
        : CaseLog(next, idHandler, friends, groups)
        , stored{stored_}
    {
    }

    void entriesDated(qint64 fromMs, qint64 toMs, const EntryFilter& keep,
                      const EntryTaker& take) const override
    {
        for (ChatLogIdx row = stored.getFirstIdx(); row < stored.getNextIdx(); ++row) {
            const ChatLogItem& item = stored.at(row);
            const qint64 timeMs = timeMsOf(item.getTimestamp());
            if (item.getContentType() == ChatLogItem::ContentType::systemMessage
                || timeMs < fromMs || timeMs > toMs || !keep(item)) {
                continue;
            }
            take(DatedPlace(getFirstIdx(), static_cast<int64_t>(row.get()),
                            !stored.privateEntry(row).isNull()),
                 item);
        }
        CaseLog::entriesDated(fromMs, toMs, keep, take);
    }

private:
    const CaseLog& stored;
};

const QString seaWords = QStringLiteral("The sea this morning");

/** KHANDAQ (task 14, 03.12.2026): the right edge of the cells of a grid, as it lays them out. */
int rightOfCells(const AirAlbumGrid& grid)
{
    int right = 0;
    for (const FileTransferWidget* const cell : grid.findChildren<FileTransferWidget*>()) {
        right = qMax(right, cell->geometry().right() + 1);
    }
    return right;
}
constexpr qint64 minute = 60000;
} // namespace

class TestChatReplyCaption : public QObject
{
    Q_OBJECT
public:
    explicit TestChatReplyCaption(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    void everyCaseOfTheVectors_data();
    void everyCaseOfTheVectors();
    void everyCaseOfTheForwards_data();
    void everyCaseOfTheForwards();
    void aReplyNamesThePictureAndSaysItsCaption_data();
    void aReplyNamesThePictureAndSaysItsCaption();
    void theWholeBubbleIsLit();
    void aReplyOrAForwardUnderAPhotoIsNotItsCaption();
    void anUnconfirmedTextKeepsItsHeadUnderAnUnconfirmedPhoto();
    void everyCaseOfTheHeads_data();
    void everyCaseOfTheHeads();
    void aWriterInAnotherLanguageQuotesAFileByTheEnglishLabel();
    void languageShots();
    void aQuoteSaysItsAuthorAnewWhenItsMessageComesOrChanges();
    void everyCaseOfTheEdits_data();
    void everyCaseOfTheEdits();
    void aQuoteSaysTheWordsNowOnceItsMessageIsEdited();
    void theTestersNoteInSavedMessagesQuotesItsEdit();
    void aHeadOfBeforeTheIdLostItsWordsFindsItsMessage();
    void aQuoteNamesItsAuthorAsTheirOwnMessageComes();
    void aForwardNamesItsAuthorByTheNameTheyGaveThemselves();
    void ourOwnMessageGoesUnderOurNameAndIntoSavedMessagesWithoutAHeader();
    void theWordForYouIsShownAndNeverWritten();
    void aServiceLineAndAnAuthorNobodyConfirmedGoAsOfNobody();
    void theTitleOfAGroupGoesIntoSavedMessagesOnly();
    void aKeptForwardStandsAtTheSideOfWhomItNamesAndInTheirRun();
    void aFileOfAMemberIsShownAndNamedByWhenItWasSent();
    void theLineOverAForwardSaysWhomItsHeaderNames();
    void forwardScreenshots();
    void anAlbumIsForwardedAsOneAlbum();
    void aFileIsForwardedUnderTheNameItCameWith();
    void aPictureGoesWithItsCaption();
    void thePlateOfAPinnedPictureSaysItsCaption();
    void anAlbumOfUpToTwentyIsOneEntryAsWideAsTheChat_data();
    void anAlbumOfUpToTwentyIsOneEntryAsWideAsTheChat();
    void aForwardedFileSaysWhomItCameFromOnBothSides();
    void inAGroupTheLineIsTheFirstTextOfItsAuthorWithin5s();
    void inAGroupTheWordsOfAPicturesLineThatCameAfterItAreItsCaption();
    void aFileKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames();
    void everyCaseOfTheCaptionVectors_data();
    void everyCaseOfTheCaptionVectors();
    void theRowShowsAReplyOrTheLineOfAForwardAsItsOwn();

private:
    using Kind = ChatWidget::Kind;

    /** A log with room for count entries. */
    void makeLog(int count);
    void putText(int place, const ToxPk& author, qint64 timeMs, const QString& words,
                 const QByteArray& wireId = QByteArray());
    /**
     * A text of author into a log, under the name sender they came by; KHANDAQ (B1): with marks,
     * edited since it came.
     */
    void putText(CaseLog& into, int place, const ToxPk& author, const QString& sender,
                 qint64 timeMs, const QString& words, const QByteArray& wireId,
                 const Air::EntryMarks& marks = Air::EntryMarks(), qint64 sentAtMs = 0);
    /** A file that came, or went, whole; with an empty path one that is not here. */
    void putFile(int place, const ToxPk& author, qint64 timeMs, const QString& name,
                 const QString& path, const QByteArray& fileId = QByteArray());
    void putFile(CaseLog& into, int place, const ToxPk& author, const QString& sender,
                 qint64 timeMs, const QString& name, const QString& path,
                 const QByteArray& fileId);
    void putPhoto(int place, const ToxPk& author, qint64 timeMs);
    /** The entry of a row of a case, at its place in the log. */
    void putRow(int place, const QJsonObject& row, bool group);
    /**
     * The same into a log, under the name sender; the words of a text after head, the head of a
     * reply.
     */
    void putRow(CaseLog& into, int place, const QJsonObject& row, bool group,
                const QString& sender, const QString& head = QString());
    /** The author a case names. */
    ToxPk authorOf(const QString& author) const;
    /**
     * KHANDAQ (02.12.2026, inbox #115): the key the author a case names has in its chat; a group
     * knows us by a key of its own.
     */
    ToxPk keyIn(const QString& author, bool group) const;
    /** Writes a photo of one colour; its path. */
    QString photo(const QString& fileName);
    /** Writes a video; its path. */
    QString video(const QString& fileName);

    /** The transcript of log, which names the authors of quotes as authors does. */
    void open(Kind kind, ReplyAuthors authors = ReplyAuthors());
    /** Takes the transcript, its logs and the person of a case away. */
    void close();
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    /**
     * The lines drawn, by the places of their entries in the log. KHANDAQ (inbox #171):
     * drawNothing, the places of lines of forwarded files that draw nothing.
     */
    std::map<int, ChatLine::Ptr> lines(const std::set<int>& drawNothing = {}) const;
    /** KHANDAQ (inbox #113): what the line over the forward at place says (forwardLineOver). */
    QString forwardLineAt(int place) const;
    /**
     * Whether every photo and video that no album draws shows its picture. One is read once it is
     * drawn on the screen.
     */
    bool picturesShown(const std::set<int>& drawNothing = {}) const;
    /** The place of the entry in whose bubble the one at place is shown; -1 while it is in none. */
    int shownBy(int place) const;
    /** The places of the entries whose bubbles are lit. */
    QVector<int> lit() const;
    /** The places of the entries in the bubble of the one at place. */
    QVector<int> bubbleOf(int place) const;
    /** How far the middle of what these entries are drawn in stands from that of the view. */
    qreal offCentre(const QVector<int>& places) const;
    /** Whom the quote over the entry at place names (describe); what stands there when none. */
    QString quoteOver(int place) const;
    /**
     * KHANDAQ (B1): what a screen reader says of the quote over the entry at place, its words as
     * the quote shows them; what stands there when none.
     */
    QString quoteSaysAt(int place) const;

    /**
     * KHANDAQ (02.12.2026, inbox #115): a reply begun to each message of a case of the heads: the
     * key and the name its head carries, and what stands over the field.
     */
    void writeHeads(const QJsonObject& one);
    /**
     * What the quote of each of reads shows, in a chat that holds the messages of the case, or
     * that reads them from its history (shown false). A read answered by a row of the case is read
     * alone, under that row; the others each under a reply of its own.
     */
    void readHeads(const QJsonObject& one, const QVector<QJsonObject>& reads, bool shown);
    /**
     * KHANDAQ (02.12.2026, inbox #113): the chat of chat over the log, which knows us as Ibrahim
     * and Maryam by the name they gave themselves; on the screen when show.
     */
    std::unique_ptr<NamingForm> formOf(const Chat* chat, NotesDispatcher& dispatcher, bool show);
    /** Who the quote names in the chat of the person of a case, as ChatForm says. */
    ReplyAuthors contactOf(const QJsonObject& known);
    /** The same in a group, as GroupChatForm says. */
    ReplyAuthors membersOf(const QJsonObject& known) const;
    /** Whom the line over the quote of read names (describe). */
    QString overQuote(const QJsonObject& read, bool group) const;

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
    QTemporaryDir files;
    /** The person of a case of the heads (contactOf). */
    std::unique_ptr<Friend> contact;
    /** The history log reads what it does not hold from (HistoryLog). */
    std::unique_ptr<CaseLog> stored;
    std::unique_ptr<CaseLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    const ToxPk maryam = keyOf(0x22);
    const ToxPk yusuf = keyOf(0x33);
    /** A member without a name, and somebody nobody here knows. */
    const ToxPk nameless = keyOf(0x44);
    const ToxPk stranger = keyOf(0x55);
    /** The key a group knows us by. */
    const ToxPk groupSelf = keyOf(0x77);
    /** When the entries start: yesterday at noon, so that none of them meets a day mark. */
    qint64 start = 0;
};

void TestChatReplyCaption::initTestCase()
{
    QVERIFY2(!vectors().value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/replies/reply_vectors.json was not read: " KHANDAQ_REPLY_VECTORS);
    QVERIFY2(!vectors()
                  .value(QStringLiteral("heads"))
                  .toObject()
                  .value(QStringLiteral("cases"))
                  .toArray()
                  .isEmpty(),
             "tools/replies/reply_vectors.json has no heads: " KHANDAQ_REPLY_VECTORS);
    QVERIFY2(!captionVectors().value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/chatlist-line/caption_vectors.json was not read: " KHANDAQ_CAPTION_VECTORS);
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/')) || !files.isValid()) {
        return;
    }
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    Friend* const listed = friendList.addFriend(0, maryam, *settings);
    QVERIFY(listed);
    listed->setName(QStringLiteral("Maryam"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatReplyCaption::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatReplyCaption::init()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript with files");
    }
    start = QDateTime(QDate::currentDate().addDays(-1), QTime(12, 0)).toMSecsSinceEpoch();
}

void TestChatReplyCaption::cleanup()
{
    close();
}

void TestChatReplyCaption::close()
{
    view = nullptr;
    host.reset();
    log.reset();
    stored.reset();
    contact.reset();
}

void TestChatReplyCaption::makeLog(int count)
{
    log.reset(new CaseLog(ChatLogIdx(static_cast<size_t>(count)), *core, friendList, groupList));
}

void TestChatReplyCaption::putText(int place, const ToxPk& author, qint64 timeMs,
                                   const QString& words, const QByteArray& wireId)
{
    putText(*log, place, author, QStringLiteral("Maryam"), timeMs, words, wireId);
}

void TestChatReplyCaption::putText(CaseLog& into, int place, const ToxPk& author,
                                   const QString& sender, qint64 timeMs, const QString& words,
                                   const QByteArray& wireId, const Air::EntryMarks& marks,
                                   qint64 sentAtMs)
{
    Message message;
    message.isAction = false;
    message.content = words;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    message.wireId = wireId;
    // KHANDAQ (inbox #198): a text of a person that says when it was sent (its msgV3 trailer).
    if (sentAtMs > 0) {
        message.sentAt = QDateTime::fromMSecsSinceEpoch(sentAtMs);
    }
    into.insertCompleteMessageAtIdx(ChatLogIdx(static_cast<size_t>(place)), author, sender,
                                    ChatLogMessage{MessageState::complete, message, marks,
                                                   QStringList()});
}

void TestChatReplyCaption::putFile(int place, const ToxPk& author, qint64 timeMs,
                                   const QString& name, const QString& path,
                                   const QByteArray& fileId)
{
    putFile(*log, place, author, QStringLiteral("Maryam"), timeMs, name, path, fileId);
}

void TestChatReplyCaption::putFile(CaseLog& into, int place, const ToxPk& author,
                                   const QString& sender, qint64 timeMs, const QString& name,
                                   const QString& path, const QByteArray& fileId)
{
    const qint64 size = path.isEmpty() ? 64000 : QFileInfo(path).size();
    ToxFile file(static_cast<uint32_t>(100 + place), 0, name, path, static_cast<uint64_t>(size),
                 author == core->getSelfPublicKey() ? ToxFile::SENDING : ToxFile::RECEIVING);
    file.status = path.isEmpty() ? ToxFile::INITIALIZING : ToxFile::FINISHED;
    file.resumeFileId =
        fileId.isEmpty() ? QByteArray(32, static_cast<char>(0x10 + place)) : fileId;
    into.insertFileAtIdx(ChatLogIdx(static_cast<size_t>(place)), author, sender,
                         ChatLogFile{QDateTime::fromMSecsSinceEpoch(timeMs), file,
                                     Air::EntryMarks()});
}

void TestChatReplyCaption::putPhoto(int place, const ToxPk& author, qint64 timeMs)
{
    const QString name = QStringLiteral("photo %1.png").arg(place);
    putFile(place, author, timeMs, name, photo(name));
}

void TestChatReplyCaption::putRow(int place, const QJsonObject& row, bool group)
{
    putRow(*log, place, row, group, QStringLiteral("Maryam"));
}

void TestChatReplyCaption::putRow(CaseLog& into, int place, const QJsonObject& row, bool group,
                                  const QString& sender, const QString& head)
{
    const ToxPk author = authorOf(textIn(row, QStringLiteral("author")));
    // KHANDAQ (inbox #162): a row that came by the history of a group ("arrived") is kept by the
    // time of its record, as ChatHistory::onMessageSynced keeps it (Air::syncedTextTimeMs).
    // KHANDAQ (inbox #198): a text of a person that came late is kept by when it came, with when
    // its trailer says it was sent (Message::sentAt), as FriendMessageDispatcher keeps it.
    const bool late = !group && row.contains(QStringLiteral("arrived"));
    const qint64 timeMs =
        start + numberIn(row, late ? QStringLiteral("arrived") : QStringLiteral("ms"));
    const qint64 sentAtMs = late ? start + numberIn(row, QStringLiteral("ms")) : 0;
    const QString kind = textIn(row, QStringLiteral("kind"));
    // KHANDAQ (02.12.2026, inbox #115): a file of the heads has a name of its own.
    const QString named = textIn(row, QStringLiteral("name"));
    QByteArray id;
    if (row.contains(QStringLiteral("album"))) {
        const QJsonObject album = row.value(QStringLiteral("album")).toObject();
        Air::Album::Tag tag;
        tag.albumId = QByteArray(Air::Album::albumIdBytes,
                                 static_cast<char>(0x40 + numberIn(album, QStringLiteral("of"))));
        tag.index = static_cast<int>(numberIn(album, QStringLiteral("index")));
        tag.count = static_cast<int>(numberIn(album, QStringLiteral("count")));
        // KHANDAQ (inbox #256): how many of its items are videos, as the cases of the line say.
        tag.videos = static_cast<int>(numberIn(album, QStringLiteral("videos")));
        tag.hasCaption = album.value(QStringLiteral("caption")).toBool();
        id = Air::Album::makeTag(tag);
    }
    // KHANDAQ (inbox #256): a place is a text whose words are its coordinates.
    if (kind == QStringLiteral("text") || kind == QStringLiteral("place")) {
        // The id of a text: the msgV3 one between two people, the one of toxcore in a group.
        if (id.isEmpty()) {
            id = QByteArray(group ? 4 : 32, static_cast<char>(1 + place));
        }
        // KHANDAQ (B1): a text of the edits, edited since it came.
        Air::EntryMarks marks;
        marks.edited = row.value(QStringLiteral("edited")).toBool();
        marks.editedAt = marks.edited ? static_cast<quint32>(timeMs / 1000 + 60) : 0;
        putText(into, place, author, sender, timeMs, head + textIn(row, QStringLiteral("words")),
                id, marks, sentAtMs);
    } else if (kind == QStringLiteral("video")) {
        const QString name = named.isEmpty() ? QStringLiteral("video %1.mp4").arg(place) : named;
        putFile(into, place, author, sender, timeMs, name, video(name), id);
    } else if (kind == QStringLiteral("voice")) {
        // KHANDAQ (inbox #256): a voice note and a video message not here yet, known by their
        // names, a video message by its tag too (docs/VIDEO-MESSAGES.md section 3).
        putFile(into, place, author, sender, timeMs, QStringLiteral("voice_%1.file.m4a").arg(place),
                QString(), id);
    } else if (kind == QStringLiteral("circle")) {
        const QByteArray four(4, static_cast<char>(0x0a + place));
        const QByteArray twenty(20, static_cast<char>(0x30 + place));
        const QString circle = Air::VideoMessage::fileName(four);
        const int side = Air::VideoMessage::sidePx;
        const QByteArray tag = Air::VideoMessage::writeTag(12000, side, twenty);
        putFile(into, place, author, sender, timeMs, circle, QString(), tag);
    } else if (kind == QStringLiteral("file")) {
        const QString name = named.isEmpty() ? QStringLiteral("report.pdf") : named;
        putFile(into, place, author, sender, timeMs, name,
                photo(QStringLiteral("report of %1").arg(place)), id);
    } else {
        const QString name = named.isEmpty() ? QStringLiteral("photo %1.png").arg(place) : named;
        putFile(into, place, author, sender, timeMs, name, photo(name), id);
    }
    if (!row.value(QStringLiteral("confirmed")).toBool()) {
        into.markAuthorUnconfirmed(ChatLogIdx(static_cast<size_t>(place)));
    }
    if (row.value(QStringLiteral("private")).toBool()) {
        Air::PrivateEntry entry;
        entry.ours = textIn(row, QStringLiteral("author")) == QStringLiteral("me");
        entry.peerKey = (entry.ours ? maryam : author).toString();
        entry.peerName = QStringLiteral("Maryam");
        into.privates[ChatLogIdx(static_cast<size_t>(place))] = entry;
    }
}

ToxPk TestChatReplyCaption::authorOf(const QString& author) const
{
    if (author == QStringLiteral("me")) {
        return core->getSelfPublicKey();
    }
    if (author == QStringLiteral("A")) {
        return maryam;
    }
    if (author == QStringLiteral("C")) {
        return nameless;
    }
    return author == QStringLiteral("X") ? stranger : yusuf;
}

ToxPk TestChatReplyCaption::keyIn(const QString& author, bool group) const
{
    return author == QStringLiteral("me") && group ? groupSelf : authorOf(author);
}

QString TestChatReplyCaption::photo(const QString& fileName)
{
    const QString path = files.filePath(fileName);
    QImage picture(QSize(300, 200), QImage::Format_RGB32);
    picture.fill(QColor(0x20, 0x40, 0xd0));
    return QFile::exists(path) || picture.save(path, "PNG") ? path : QString();
}

QString TestChatReplyCaption::video(const QString& fileName)
{
    const QString path = files.filePath(fileName);
    const QString made = QStringLiteral(":/videos/video-halves.mp4");
    return QFile::exists(path) || QFile::copy(made, path) ? path : QString();
}

void TestChatReplyCaption::open(Kind kind, ReplyAuthors authors)
{
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), kind);
    if (kind == Kind::Group) {
        view->setGroupSelfKey(groupSelf);
    }
    if (authors) {
        view->setReplyAuthors(std::move(authors));
    }
    layout->addWidget(view);
    host->resize(560, 760);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
}

void TestChatReplyCaption::settle()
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

QString TestChatReplyCaption::forwardLineAt(int place) const
{
    const std::map<int, ChatLine::Ptr> drawn = lines();
    const auto found = drawn.find(place);
    return found == drawn.end() ? QStringLiteral("not drawn") : forwardLineOver(*found->second);
}

std::map<int, ChatLine::Ptr> TestChatReplyCaption::lines(const std::set<int>& drawNothing) const
{
    std::vector<ChatLine::Ptr> drawn;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        if (line && line->getLayout() == ChatLine::Layout::AirEntry) {
            drawn.push_back(line);
        }
    }
    std::map<int, ChatLine::Ptr> found;
    size_t next = 0;
    for (int place = 0; place < static_cast<int>(log->getNextIdx().get()); ++place) {
        // KHANDAQ (B1): an entry deleted here draws nothing.
        if (!log->isShown(ChatLogIdx(static_cast<size_t>(place)))) {
            continue;
        }
        // A part of an album draws nothing: its anchor draws the album.
        const Air::Album::Grid* const album =
            view->albumOf(ChatLogIdx(static_cast<size_t>(place)));
        if ((album && album->anchor != place) || drawNothing.count(place) != 0) {
            continue;
        }
        if (next < drawn.size()) {
            found[place] = drawn[next];
        }
        ++next;
    }
    return next == drawn.size() ? found : std::map<int, ChatLine::Ptr>();
}

bool TestChatReplyCaption::picturesShown(const std::set<int>& drawNothing) const
{
    const std::map<int, ChatLine::Ptr> drawn = lines(drawNothing);
    for (const auto& one : drawn) {
        const ChatLogIdx idx(static_cast<size_t>(one.first));
        const ChatLogItem& item = log->at(idx);
        if (item.getContentType() != ChatLogItem::ContentType::fileTransfer || view->albumOf(idx)) {
            continue;
        }
        const ToxFile& file = item.getContentAsFile().file;
        const ChatLineContent* const body = one.second->getContent(1);
        if (Air::Album::isMedia(file.fileName) && !file.filePath.isEmpty()
            && (!body || body->picture().height <= 0)) {
            return false;
        }
    }
    return !drawn.empty();
}

int TestChatReplyCaption::shownBy(int place) const
{
    const Air::Album::Grid* const album = view->albumOf(ChatLogIdx(static_cast<size_t>(place)));
    const std::map<int, ChatLine::Ptr> drawn = lines();
    const auto own = drawn.find(album ? static_cast<int>(album->anchor) : place);
    if (own == drawn.end() || (own->second->standsUnderPhoto() && own == drawn.begin())) {
        return -1;
    }
    return own->second->standsUnderPhoto() ? std::prev(own)->first : own->first;
}

QVector<int> TestChatReplyCaption::lit() const
{
    QVector<int> places;
    for (const auto& one : lines()) {
        const AirBubbleItem* const bubble = one.second->bubbleItem();
        if (bubble && bubble->light() > 0) {
            places.append(one.first);
        }
    }
    return places;
}

QVector<int> TestChatReplyCaption::bubbleOf(int place) const
{
    QVector<int> places;
    for (const auto& one : lines()) {
        if (shownBy(one.first) == place) {
            places.append(one.first);
        }
    }
    return places;
}

qreal TestChatReplyCaption::offCentre(const QVector<int>& places) const
{
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QRectF bounds;
    for (const int place : places) {
        bounds = bounds.united(drawn.at(place)->sceneBoundingRect());
    }
    return qAbs(view->mapFromScene(bounds.center()).y() - view->viewport()->height() / 2.0);
}

QString TestChatReplyCaption::quoteOver(int place) const
{
    const std::map<int, ChatLine::Ptr> drawn = lines();
    const auto line = drawn.find(place);
    if (line == drawn.end()) {
        return QStringLiteral("no line");
    }
    const AirQuote* const quote = quoteIn(*line->second);
    return quote ? describe(quote->quotedAuthor()) : QStringLiteral("no quote");
}

QString TestChatReplyCaption::quoteSaysAt(int place) const
{
    const std::map<int, ChatLine::Ptr> drawn = lines();
    const auto line = drawn.find(place);
    if (line == drawn.end()) {
        return QStringLiteral("no line");
    }
    const AirQuote* const quote = quoteIn(*line->second);
    return quote ? quote->getSpokenText() : QStringLiteral("no quote");
}

void TestChatReplyCaption::everyCaseOfTheVectors_data()
{
    QTest::addColumn<QJsonObject>("one");
    for (const QJsonValue& value : vectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(textIn(one, QStringLiteral("says")))) << one;
    }
}

void TestChatReplyCaption::everyCaseOfTheForwards_data()
{
    QTest::addColumn<QJsonObject>("one");
    const QJsonArray all = vectors().value(QStringLiteral("forwards")).toArray();
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(textIn(one, QStringLiteral("says")))) << one;
    }
}

/**
 * KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): the cases of texts forwarded right
 * after a picture, as every case of the vectors: a forwarded text is never a caption, and the plain
 * caption a forward of a picture sends after it is one.
 */
void TestChatReplyCaption::everyCaseOfTheForwards()
{
    everyCaseOfTheVectors();
}

/**
 * Every case on a transcript that draws it: which bubble shows each message, the words a reply to
 * each quotes, the bubble each head leads to, and that it is lit whole, and alone.
 */
void TestChatReplyCaption::everyCaseOfTheVectors()
{
    QFETCH(QJsonObject, one);
    const bool group = one.value(QStringLiteral("group")).toBool();
    const QJsonArray rows = one.value(QStringLiteral("log")).toArray();
    std::map<int, int> placeOf;
    makeLog(rows.size());
    for (int place = 0; place < rows.size(); ++place) {
        const QJsonObject row = rows.at(place).toObject();
        if (textIn(row, QStringLiteral("kind")) == QStringLiteral("video")
            && !AirVideoFrame::canRead()) {
            QSKIP("This FFmpeg cannot read a video");
        }
        placeOf[static_cast<int>(numberIn(row, QStringLiteral("row")))] = place;
        putRow(place, row, group);
    }
    open(group ? Kind::Group : Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY2(!lines().empty(), "The transcript draws other lines");
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    settle();

    const QJsonObject shown = one.value(QStringLiteral("shownBy")).toObject();
    QCOMPARE(shown.size(), rows.size());
    for (const auto& row : placeOf) {
        const int anchor = shown.value(QString::number(row.first)).toInt();
        QTRY_COMPARE(shownBy(row.second), placeOf.at(anchor));
    }

    for (const QJsonValue& value : one.value(QStringLiteral("quotes")).toArray()) {
        const QJsonObject ask = value.toObject();
        const int place = placeOf.at(static_cast<int>(numberIn(ask, QStringLiteral("row"))));
        const ChatLogIdx idx(static_cast<size_t>(place));
        QString words;
        if (!ask.value(QStringLiteral("quotes")).isNull()) {
            const int said = placeOf.at(static_cast<int>(numberIn(ask, QStringLiteral("quotes"))));
            words = AirStrings::quotedWords(
                textIn(rows.at(said).toObject(), QStringLiteral("words")));
        }
        const ChatLogItem& item = log->at(idx);
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
            QCOMPARE(view->captionWords(idx), words);
        } else {
            QCOMPARE(AirStrings::quotedWords(item.getContentAsMessage().message.content), words);
        }
    }

    const ToxPk self = core->getSelfPublicKey();
    for (const QJsonValue& value : one.value(QStringLiteral("taps")).toArray()) {
        const QJsonObject tap = value.toObject();
        Air::ReplyMeta head;
        const int id = static_cast<int>(numberIn(tap, QStringLiteral("id")));
        if (id != 0) {
            head.localId =
                ChatWidget::replyLocalId(log->at(ChatLogIdx(static_cast<size_t>(placeOf.at(id)))));
        }
        const QString author = textIn(tap, QStringLiteral("author"));
        if (!author.isEmpty()) {
            const bool ours = author == QStringLiteral("me") && group;
            head.authorKey = Air::keyTail((ours ? groupSelf : authorOf(author)).toString());
        }
        head.timeMs = start + numberIn(tap, QStringLiteral("ms"));
        head.words = textIn(tap, QStringLiteral("words"));

        ChatLogIdx found{0};
        const bool names = ChatWidget::replyTargetIdx(*log, group ? Kind::Group : Kind::Person,
                                                      log->getNextIdx(), head, self,
                                                      group ? groupSelf : ToxPk(), &found);
        const QJsonValue leadsTo = tap.value(QStringLiteral("leadsTo"));
        QCOMPARE(names, !leadsTo.isNull());
        if (!names) {
            continue;
        }
        const int leads = placeOf.at(leadsTo.toInt());
        QCOMPARE(shownBy(static_cast<int>(found.get())), leads);
        view->showEntry(found);
        QTRY_COMPARE(lit(), bubbleOf(leads));
    }
}

void TestChatReplyCaption::aReplyNamesThePictureAndSaysItsCaption_data()
{
    QTest::addColumn<bool>("inGroup");
    QTest::newRow("a group") << true;
    QTest::newRow("a person") << false;
}

/**
 * What the form sends: the id, the time and the key of the picture with the words of its caption,
 * the first item of an album among them; the label of one without a caption, and of one that is
 * not here, whose caption stands for itself.
 */
void TestChatReplyCaption::aReplyNamesThePictureAndSaysItsCaption()
{
    QFETCH(bool, inGroup);
    makeLog(10);
    putPhoto(0, maryam, start);
    putText(1, maryam, start + 300, seaWords, QByteArray(inGroup ? 4 : 32, '\x01'));
    putPhoto(2, maryam, start + minute);
    putText(3, maryam, start + 2 * minute, QStringLiteral("Good morning"),
            QByteArray(inGroup ? 4 : 32, '\x02'));
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x41');
    tag.count = 2;
    tag.hasCaption = true;
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        const QString name = QStringLiteral("photo %1.png").arg(4 + index);
        putFile(4 + index, maryam, start + 3 * minute + index * 700, name, photo(name),
                Air::Album::makeTag(tag));
    }
    tag.index = -1;
    putText(6, maryam, start + 3 * minute + 1200, QStringLiteral("The dunes"),
            inGroup ? QByteArray(4, '\x03') : Air::Album::makeTag(tag));
    putFile(7, maryam, start + 4 * minute, QStringLiteral("late.png"), QString());
    putText(8, maryam, start + 4 * minute + 300, QStringLiteral("Not here yet"),
            QByteArray(inGroup ? 4 : 32, '\x04'));
    putText(9, yusuf, start + 5 * minute, QStringLiteral("The newest words"),
            QByteArray(inGroup ? 4 : 32, '\x05'));

    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList members;
    Group group(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Family"), false,
                QStringLiteral("me"), groupQuery, idHandler, members);
    const Chat* const chat =
        inGroup ? static_cast<const Chat*>(&group) : friendList.findFriend(maryam);
    QVERIFY(chat);
    NotesDispatcher dispatcher(nullptr);
    ReplyingForm form(*core, chat, *log, dispatcher, *documents, *smileys, *settings, style,
                      messages, friendList, groupList);
    // So tall that every picture is drawn.
    form.resize(640, 1600);
    form.setVisible(true);
    auto* const bar = form.findChild<ChatQuotePreview*>();
    view = form.findChild<ChatWidget*>();
    QVERIFY(bar);
    QVERIFY(view);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    QTRY_COMPARE_WITH_TIMEOUT(shownBy(1), 0, 5000);

    // A lambda takes no default argument (-Wpedantic, fatal in the strict Windows build).
    const auto saysGiven = [&](int place, const QString& words, const QString& given) {
        const ChatLogIdx idx(static_cast<size_t>(place));
        const ChatLogItem& item = log->at(idx);
        QVERIFY(form.replyTo(idx, given));
        const Air::ReplyMeta& meta = bar->reply();
        QCOMPARE(meta.words, words);
        QCOMPARE(meta.localId, ChatWidget::replyLocalId(item));
        QCOMPARE(meta.timeMs, item.getTimestamp().toMSecsSinceEpoch());
        QCOMPARE(meta.authorKey, maryam.toString());
        bar->clearQuote();
    };
    const auto says = [&](int place, const QString& words) { saysGiven(place, words, QString()); };
    const QString photoLabel = AirStrings::quotedFileWords(QStringLiteral("photo.png"));
    says(0, seaWords);
    says(1, seaWords);
    says(2, photoLabel);
    says(3, QStringLiteral("Good morning"));
    says(4, QStringLiteral("The dunes"));
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo not here yet stands in its box,
    // its caption under it, and a reply to it quotes its caption; it quoted "Photo".
    says(7, QStringLiteral("Not here yet"));
    says(8, QStringLiteral("Not here yet"));
    // The words its caller gives it: the label of an album without a caption.
    saysGiven(4, QStringLiteral("Album: 2 photos"), QStringLiteral("Album: 2 photos"));
    view = nullptr;
}

/**
 * The picture and its caption come to the middle together and are lit together, whichever of the
 * two a quote names; the next jump takes the light away from both. KHANDAQ (task 24): so are a
 * photo that is not here yet, which stands in its box, and its words.
 */
void TestChatReplyCaption::theWholeBubbleIsLit()
{
    constexpr int count = 60;
    constexpr int photoAt = 30;
    constexpr int laterAt = 40;
    makeLog(count);
    for (int place = 0; place < count; ++place) {
        const qint64 timeMs = start + place * minute;
        if (place == photoAt) {
            putPhoto(place, maryam, timeMs);
        } else if (place == photoAt + 1) {
            putText(place, maryam, timeMs - minute + 300, seaWords);
        } else if (place == laterAt) {
            putFile(place, maryam, timeMs, QStringLiteral("late.png"), QString());
        } else if (place == laterAt + 1) {
            putText(place, maryam, timeMs - minute + 300, QStringLiteral("Not here yet"));
        } else {
            putText(place, place % 2 == 0 ? maryam : core->getSelfPublicKey(), timeMs,
                    QStringLiteral("Words of entry %1.").arg(place));
        }
    }
    open(Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    // The photo is read as it is drawn.
    const QVector<int> bubble{photoAt, photoAt + 1};
    view->showEntry(ChatLogIdx(static_cast<size_t>(photoAt)));
    QTRY_COMPARE_WITH_TIMEOUT(bubbleOf(photoAt), bubble, 15000);
    settle();

    for (const int place : bubble) {
        view->showEntry(ChatLogIdx(static_cast<size_t>(place)));
        QTRY_COMPARE(lit(), bubble);
        QTRY_VERIFY2(offCentre(bubble) <= 1.0,
                     qPrintable(QString::number(offCentre(bubble))));
    }
    view->showEntry(ChatLogIdx(static_cast<size_t>(laterAt)));
    QTRY_COMPARE(lit(), (QVector<int>{laterAt, laterAt + 1}));
    view->showEntry(ChatLogIdx(static_cast<size_t>(laterAt + 1)));
    QTRY_COMPARE(lit(), (QVector<int>{laterAt, laterAt + 1}));
    view->showEntry(ChatLogIdx(size_t{10}));
    QTRY_COMPARE(lit(), QVector<int>{10});
}

/** Words under a quote of their own, or under the line of a forward, stand for themselves. */
void TestChatReplyCaption::aReplyOrAForwardUnderAPhotoIsNotItsCaption()
{
    Air::ReplyMeta answered;
    answered.authorKey = yusuf.toString();
    answered.timeMs = start - minute;
    answered.authorName = QStringLiteral("Yusuf");
    answered.words = QStringLiteral("Are you there?");
    makeLog(4);
    putPhoto(0, maryam, start);
    putText(1, maryam, start + 300, Air::replyHead(answered) + seaWords);
    putPhoto(2, maryam, start + minute);
    putText(3, maryam, start + minute + 300,
            Air::forwardMark() + QStringLiteral("Forwarded from Yusuf\n") + seaWords);
    open(Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    settle();
    for (int place = 0; place < 4; ++place) {
        QCOMPARE(shownBy(place), place);
    }
    QCOMPARE(view->captionWords(ChatLogIdx(size_t{0})), QString());
    QCOMPARE(view->captionWords(ChatLogIdx(size_t{2})), QString());

    // Their words are dated a moment after the photo, and the head says the moment of the words.
    Air::ReplyMeta head;
    head.authorKey = Air::keyTail(maryam.toString());
    head.words = seaWords;
    head.timeMs = start;
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyTargetIdx(*log, Kind::Person, log->getNextIdx(), head,
                                       core->getSelfPublicKey(), ToxPk(), &found));
    QCOMPARE(found, ChatLogIdx(size_t{1}));
}

/**
 * Whose words an author who is not confirmed said, nobody knows: each of two such entries in a row
 * says so over itself, the words after a photo too (K-01).
 */
void TestChatReplyCaption::anUnconfirmedTextKeepsItsHeadUnderAnUnconfirmedPhoto()
{
    makeLog(2);
    putPhoto(0, maryam, start);
    putText(1, maryam, start + 300, seaWords, QByteArray(4, '\x01'));
    log->markAuthorUnconfirmed(ChatLogIdx(size_t{0}));
    log->markAuthorUnconfirmed(ChatLogIdx(size_t{1}));
    open(Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    settle();
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(drawn.size(), size_t{2});
    QVERIFY(drawn.at(0)->isAuthorShown());
    QVERIFY(drawn.at(1)->isAuthorShown());
    QCOMPARE(shownBy(1), 1);
}

void TestChatReplyCaption::everyCaseOfTheHeads_data()
{
    QTest::addColumn<QJsonObject>("one");
    QTest::addColumn<bool>("shown");
    const QJsonArray all = vectors()
                               .value(QStringLiteral("heads"))
                               .toObject()
                               .value(QStringLiteral("cases"))
                               .toArray();
    for (int at = 0; at < all.size(); ++at) {
        const QJsonObject one = all.at(at).toObject();
        // Two cases say the same: their places tell them apart.
        const QString says =
            QString::number(at + 1) + QStringLiteral(". ") + textIn(one, QStringLiteral("says"));
        QTest::newRow(qPrintable(says)) << one << true;
        if (!one.value(QStringLiteral("reads")).toArray().isEmpty()) {
            QTest::newRow(qPrintable(says + QStringLiteral(" Read from the history.")))
                << one << false;
        }
    }
}

/**
 * KHANDAQ (02.12.2026, inbox #115): every case of the heads. A reply begun to each message of the
 * case, and what the quote of each head shows: those under replies of their own together, each one
 * a row of the case answers alone; in a chat that holds the messages of the case, and in one that
 * reads them from its history.
 */
void TestChatReplyCaption::everyCaseOfTheHeads()
{
    QFETCH(QJsonObject, one);
    QFETCH(bool, shown);
    if (shown) {
        writeHeads(one);
        if (QTest::currentTestFailed()) {
            return;
        }
    }
    QVector<QJsonObject> together;
    for (const QJsonValue& value : one.value(QStringLiteral("reads")).toArray()) {
        const QJsonObject read = value.toObject();
        if (read.value(QStringLiteral("reply")).isNull()) {
            together.append(read);
            continue;
        }
        close();
        readHeads(one, {read}, shown);
        if (QTest::currentTestFailed()) {
            return;
        }
    }
    if (!together.isEmpty()) {
        close();
        readHeads(one, together, shown);
    }
}

/**
 * KHANDAQ (task 25, batch 0, decision 5 of docs/APP-LANGUAGES.md), heads.labelsOnTheWire: a writer
 * whose interface speaks a language the clients out there do not read quotes a photo, a video, a
 * voice message and an album by the English label, whatever its own words for them (made up here),
 * and the bar over the field keeps its own words; a writer in en, ru, ar or zh by the label of its
 * translation. Every label is one the receivers of today read. The desktop quotes a sound and any
 * other file by its name in every language, so it writes no "Audio" and no "File".
 */
void TestChatReplyCaption::aWriterInAnotherLanguageQuotesAFileByTheEnglishLabel()
{
    Q_INIT_RESOURCE(translations);
    const QJsonObject heads = vectors().value(QStringLiteral("heads")).toObject();
    QStringList read;
    for (const QJsonValue& language : heads.value(QStringLiteral("wireLanguages")).toArray()) {
        read.append(language.toString());
    }
    QCOMPARE(read, (QStringList{QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"),
                                QStringLiteral("zh")}));
    StandInWords standIn;
    int cases = 0;
    for (const QJsonValue& value : heads.value(QStringLiteral("labelsOnTheWire")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString language = one.value(QStringLiteral("language")).toString();
        const QString words = one.value(QStringLiteral("words")).toString();
        const QString what = one.value(QStringLiteral("says")).toString();
        QVERIFY2(Air::wireLanguage(language) == one.value(QStringLiteral("wordsIn")).toString(),
                 qPrintable(what));
        const bool readEverywhere = read.contains(language);
        Translator::translate(language == QLatin1String("zh") ? QStringLiteral("zh_CN") : language);
        if (!readEverywhere) {
            QCoreApplication::installTranslator(&standIn);
        }
        QString carried;
        QString shown;
        const QString kind = one.value(QStringLiteral("kind")).toString();
        if (one.contains(QStringLiteral("kind"))) {
            // KHANDAQ (MSG-02): a sound by its kind ("Audio", not "Adhan.mp3") and a file without a
            // name as "File", as the phones quote them; another file goes by its name (below).
            const QString voice = QStringLiteral("voice_E4954286.file.m4a");
            const QString name = kind == QLatin1String("photo")   ? QStringLiteral("Garden.jpg")
                                 : kind == QLatin1String("video") ? QStringLiteral("Garden.mp4")
                                 : kind == QLatin1String("audio") ? QStringLiteral("Adhan.mp3")
                                 : kind == QLatin1String("file")  ? QString()
                                                                  : voice;
            carried = AirStrings::wireQuotedFileWords(name);
            shown = AirStrings::quotedFileWords(name);
        } else {
            const int photos = one.value(QStringLiteral("photos")).toInt();
            const int videos = one.value(QStringLiteral("videos")).toInt();
            carried = AirStrings::wireAlbumText(photos + videos, videos);
            shown = AirStrings::albumText(photos + videos, videos);
        }
        QCoreApplication::removeTranslator(&standIn);
        QVERIFY2(carried == words, qPrintable(what + QStringLiteral(": ") + carried));
        QVERIFY2(Air::isFileLabel(carried) || Air::isAlbumLabel(carried), qPrintable(what));
        if (readEverywhere) {
            QCOMPARE(shown, carried);
        } else {
            // The writer's own words, after the mark of direction a language written right to
            // left puts before words that start in Latin (AirStrings::inAppDirection).
            QVERIFY2(shown.startsWith(QStringLiteral("\u00AB"))
                         || shown.startsWith(QStringLiteral("\u200F\u00AB")),
                     qPrintable(what + QStringLiteral(": ") + shown));
        }
        ++cases;
    }
    QVERIFY(cases >= 11);
    // A file with a name goes by it; one that is only an extension has none (NAMES.md section 8).
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral("Notes.pdf")), QStringLiteral("Notes.pdf"));
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("Notes.pdf")), QStringLiteral("Notes.pdf"));
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral(".pdf")), QStringLiteral("File"));
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral("   ")), QStringLiteral("File"));
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral("Talk.FLAC")), QStringLiteral("Audio"));
    // A voice note stays a voice note, and an audio file this build cannot play is still a sound.
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral("voice_E4954286.file.m4a")),
             QStringLiteral("Voice message"));
    QCOMPARE(AirStrings::wireQuotedFileWords(QStringLiteral("Lecture.wma")), QStringLiteral("Audio"));
    // What GenericChatForm::canReplyTo asks of a file: a quote. A file without a name had none, so no
    // reply was offered to it.
    QVERIFY(!Air::replyQuote(AirStrings::quotedFileWords(QString())).isEmpty());

    // Through the form: a reply to a photo carries the English label, the bar says its own words.
    makeLog(1);
    putPhoto(0, maryam, start);
    NotesDispatcher dispatcher(nullptr);
    NamingForm form(*core, friendList.findFriend(maryam), *log, dispatcher, *documents, *smileys,
                    *settings, style, messages, friendList, groupList);
    form.selfKey = core->getSelfPublicKey();
    form.resize(640, 800);
    form.setVisible(true);
    auto* const bar = form.findChild<ChatQuotePreview*>();
    view = form.findChild<ChatWidget*>();
    QVERIFY(bar);
    QVERIFY(view);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    Translator::translate(QStringLiteral("de"));
    QCoreApplication::installTranslator(&standIn);
    const bool replied = form.replyTo(ChatLogIdx(0));
    const QString carriedWords = bar->reply().words;
    const QString barWords = bar->quoteText();
    QCoreApplication::removeTranslator(&standIn);
    Translator::translate(QStringLiteral("en"));
    view = nullptr;
    QVERIFY(replied);
    QCOMPARE(carriedWords, QStringLiteral("Photo"));
    QCOMPARE(barWords, QStringLiteral("\u00ABPhoto\u00BB"));
}

/**
 * KHANDAQ (task 25, batch 0): a conversation in a language, light: a message of theirs, a file of
 * theirs with its size and time, and our reply to the message under its quote, the people writing in
 * the script of the language, mirrored when it is written right to left. KHANDAQ_LANGUAGE_SHOTS names a folder, KHANDAQ_SHOT_LANGUAGES the
 * languages, separated by commas (ar, fa and hi when it names none).
 */
void TestChatReplyCaption::languageShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_LANGUAGE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_LANGUAGE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    Q_INIT_RESOURCE(translations);
    const QString named = qEnvironmentVariable("KHANDAQ_SHOT_LANGUAGES");
    const QStringList languages =
        (named.isEmpty() ? QStringLiteral("ar,fa,hi") : named).split(QLatin1Char(','));
    // A file of 2.4 MB to show its size.
    const QString notes = files.filePath(QStringLiteral("Notes.pdf"));
    {
        QFile file(notes);
        QVERIFY(file.open(QIODevice::WriteOnly));
        QVERIFY(file.write(QByteArray(2400000, 'k')) == 2400000);
    }
    for (const QString& language : languages) {
        Translator::translate(language);
        QStringList words{QStringLiteral("Will you bring the book tomorrow?"),
                          QStringLiteral("Yes, at five, insha'Allah")};
        if (language == QLatin1String("ar")) {
            words = QStringList{QStringLiteral("هل ستحضر الكتاب غدًا؟"),
                     QStringLiteral("نعم، عند الخامسة إن شاء الله")};
        } else if (language == QLatin1String("fa")) {
            words = QStringList{QStringLiteral("فردا کتاب را می‌آوری؟"),
                     QStringLiteral("بله، ساعت پنج ان‌شاءالله")};
        } else if (language == QLatin1String("hi")) {
            words = QStringList{QStringLiteral("क्या तुम कल किताब लाओगे?"),
                     QStringLiteral("हाँ, पाँच बजे, इंशाअल्लाह")};
        }
        Air::ReplyMeta asked;
        asked.authorKey = maryam.toString();
        asked.timeMs = start;
        asked.authorName = QStringLiteral("Maryam");
        asked.words = words.at(0);
        makeLog(3);
        putText(0, maryam, start, words.at(0));
        putFile(1, maryam, start + minute, QStringLiteral("Notes.pdf"), notes);
        putText(2, core->getSelfPublicKey(), start + 2 * minute,
                Air::replyHead(asked) + words.at(1));
        open(Kind::Person);
        if (QTest::currentTestFailed()) {
            return;
        }
        host->setLayoutDirection(QGuiApplication::layoutDirection());
        host->resize(560, 520);
        settle();
        const QString name = QStringLiteral("conversation-%1.png").arg(language);
        QVERIFY2(host->grab().save(QDir(folder).filePath(name)), qPrintable(name));
        close();
    }
    Translator::translate(QStringLiteral("en"));
}

void TestChatReplyCaption::writeHeads(const QJsonObject& one)
{
    const bool group = one.value(QStringLiteral("group")).toBool();
    const QJsonObject known = one.value(QStringLiteral("known")).toObject();
    const QJsonArray rows = one.value(QStringLiteral("log")).toArray();
    std::map<int, int> placeOf;
    makeLog(rows.size());
    for (int place = 0; place < rows.size(); ++place) {
        const QJsonObject row = rows.at(place).toObject();
        placeOf[static_cast<int>(numberIn(row, QStringLiteral("row")))] = place;
        putRow(*log, place, row, group, nameIn(known, textIn(row, QStringLiteral("author"))));
    }

    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList members;
    Group chatGroup(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Family"), false,
                    QStringLiteral("me"), groupQuery, idHandler, members);
    const Chat* const chat =
        group ? static_cast<const Chat*>(&chatGroup) : friendList.findFriend(maryam);
    QVERIFY(chat);
    NotesDispatcher dispatcher(nullptr);
    NamingForm form(*core, chat, *log, dispatcher, *documents, *smileys, *settings, style,
                    messages, friendList, groupList);
    form.selfKey = core->getSelfPublicKey();
    form.ourKey = keyIn(QStringLiteral("me"), group);
    form.ourName = nameIn(known, QStringLiteral("me"));
    for (auto who = known.begin(); who != known.end(); ++who) {
        if (who.key() != QStringLiteral("me")) {
            form.names[authorOf(who.key()).toString()] = nameIn(known, who.key());
        }
    }
    form.resize(640, 1600);
    form.setVisible(true);
    auto* const bar = form.findChild<ChatQuotePreview*>();
    view = form.findChild<ChatWidget*>();
    QVERIFY(bar);
    QVERIFY(view);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);

    for (const QJsonValue& value : one.value(QStringLiteral("writes")).toArray()) {
        const QJsonObject write = value.toObject();
        const int row = static_cast<int>(numberIn(write, QStringLiteral("row")));
        QVERIFY(form.replyTo(ChatLogIdx(static_cast<size_t>(placeOf.at(row)))));
        const Air::ReplyMeta& meta = bar->reply();
        const QJsonValue author = write.value(QStringLiteral("author"));
        QCOMPARE(meta.authorKey,
                 author.isNull() ? QString() : keyIn(author.toString(), group).toString());
        QCOMPARE(meta.authorName, textIn(write, QStringLiteral("name")));
        // KHANDAQ (inbox #162): the time it carries is when the message was sent, as its entry is
        // dated: a row of the history of a group by the time of its record (putRow).
        if (write.contains(QStringLiteral("ms"))) {
            QCOMPARE(meta.timeMs, start + numberIn(write, QStringLiteral("ms")));
        }
        const QString over = bar->repliesToSelf()               ? QStringLiteral("you")
                             : bar->replyAuthorName().isEmpty() ? QStringLiteral("message")
                                                                : QStringLiteral("name");
        QCOMPARE(over, textIn(write, QStringLiteral("over")));
        bar->clearQuote();
    }
    view = nullptr;
}

void TestChatReplyCaption::readHeads(const QJsonObject& one, const QVector<QJsonObject>& reads,
                                     bool shown)
{
    const bool group = one.value(QStringLiteral("group")).toBool();
    const QJsonObject known = one.value(QStringLiteral("known")).toObject();
    const QJsonArray rows = one.value(QStringLiteral("log")).toArray();
    // The row of the case that is the reply of the read; 0 for replies of their own.
    const int answered =
        reads.size() == 1 ? reads.first().value(QStringLiteral("reply")).toInt() : 0;
    const int replies = answered == 0 ? reads.size() : 0;
    if (shown) {
        makeLog(rows.size() + replies);
    } else {
        // The log holds the replies alone, the newest entries, and reads the rest from its history.
        const int held = answered != 0 ? 1 : replies;
        stored.reset(new CaseLog(ChatLogIdx(static_cast<size_t>(rows.size() + replies - held)),
                                 *core, friendList, groupList));
        log.reset(new HistoryLog(*stored, ChatLogIdx(static_cast<size_t>(held)), *core,
                                 friendList, groupList));
    }
    // Where each row of the case stands: its log, and its place there.
    std::map<int, std::pair<CaseLog*, int>> where;
    int inHistory = 0;
    for (int at = 0; at < rows.size(); ++at) {
        const QJsonObject row = rows.at(at).toObject();
        const int number = static_cast<int>(numberIn(row, QStringLiteral("row")));
        CaseLog& into = shown || number == answered ? *log : *stored;
        const int place = shown ? at : number == answered ? 0 : inHistory++;
        where[number] = std::make_pair(&into, place);
        if (number != answered) {
            putRow(into, place, row, group, nameIn(known, textIn(row, QStringLiteral("author"))));
        }
    }
    // The head of a read as it travels; its id is that of the row this device gave it.
    const auto headOf = [&](const QJsonObject& read) {
        Air::ReplyMeta head;
        const int id = static_cast<int>(numberIn(read, QStringLiteral("id")));
        if (id != 0) {
            const std::pair<CaseLog*, int>& row = where.at(id);
            head.localId = ChatWidget::replyLocalId(
                row.first->at(ChatLogIdx(static_cast<size_t>(row.second))));
        }
        const QJsonValue author = read.value(QStringLiteral("author"));
        if (!author.isNull()) {
            head.authorKey = keyIn(author.toString(), group).toString();
        }
        head.authorName = textIn(read, QStringLiteral("name"));
        head.timeMs = start + numberIn(read, QStringLiteral("ms"));
        head.words = textIn(read, QStringLiteral("words"));
        return head;
    };

    std::vector<int> replyPlaces;
    if (answered != 0) {
        for (const QJsonValue& value : rows) {
            const QJsonObject row = value.toObject();
            if (numberIn(row, QStringLiteral("row")) == answered) {
                const int place = where.at(answered).second;
                putRow(*log, place, row, group,
                       nameIn(known, textIn(row, QStringLiteral("author"))),
                       Air::replyHead(headOf(reads.first())));
                replyPlaces.push_back(place);
            }
        }
    } else {
        // Each far from the while of every head. Ours when its head names a message by its id: an
        // id is of a row on the device that wrote the reply.
        const int first = shown ? rows.size() : 0;
        for (int at = 0; at < reads.size(); ++at) {
            const QJsonObject& read = reads.at(at);
            const bool ours = numberIn(read, QStringLiteral("id")) != 0;
            const int place = first + at;
            putText(*log, place, ours ? core->getSelfPublicKey() : maryam,
                    nameIn(known, ours ? QStringLiteral("me") : QStringLiteral("A")),
                    start + (10 + at) * minute,
                    Air::replyHead(headOf(read)) + QStringLiteral("Thank you"),
                    QByteArray(group ? 4 : 32, static_cast<char>(0x40 + place)));
            replyPlaces.push_back(place);
        }
    }

    open(group ? Kind::Group : Kind::Person, group ? membersOf(known) : contactOf(known));
    if (QTest::currentTestFailed()) {
        return;
    }
    for (size_t at = 0; at < replyPlaces.size(); ++at) {
        const QJsonObject& read = reads.at(static_cast<int>(at));
        // With the head, so that a failure says which.
        const QString asked =
            QString::fromUtf8(QJsonDocument(read).toJson(QJsonDocument::Compact))
            + QStringLiteral(": ");
        QTRY_COMPARE(asked + quoteOver(replyPlaces[at]), asked + overQuote(read, group));
    }
}

ReplyAuthors TestChatReplyCaption::contactOf(const QJsonObject& known)
{
    // As the list of contacts keeps them: the alias this device gave, as it was, and their name.
    const QJsonObject person = known.value(QStringLiteral("A")).toObject();
    contact.reset(new Friend(0, maryam, textIn(person, QStringLiteral("alias")),
                             textIn(person, QStringLiteral("name"))));
    const Friend* const f = contact.get();
    return [f](const QString& keyEnd) {
        const QString key = f->getPublicKey().toString();
        if (!Air::isEndOfKey(keyEnd, key)) {
            return Air::QuotedAuthor();
        }
        const QString name =
            Air::quotedName(f->getDisplayedName(),
                            f->hasAlias() ? f->getNameWithoutSuffix() : QString(), key,
                            Names::fallbackLabel(key, Names::Role::Contact));
        return Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, name, Air::toneIndex(key));
    };
}

ReplyAuthors TestChatReplyCaption::membersOf(const QJsonObject& known) const
{
    // By the name each gave themselves, as FriendList::decideNickname shows a member who is no
    // contact.
    std::vector<std::pair<QString, QString>> members;
    for (auto who = known.begin(); who != known.end(); ++who) {
        if (who.key() == QStringLiteral("me")) {
            continue;
        }
        const QString key = authorOf(who.key()).toString();
        members.emplace_back(
            key, Names::shownName(nameIn(known, who.key()), key, Names::Role::Member));
    }
    return [members](const QString& keyEnd) {
        for (const auto& member : members) {
            if (Air::isEndOfKey(keyEnd, member.first)) {
                return Air::QuotedAuthor(
                    Air::QuotedAuthor::Kind::Person,
                    Air::quotedName(member.second, QString(), member.first,
                                    Names::fallbackLabel(member.first, Names::Role::Member)),
                    Air::toneIndex(member.first));
            }
        }
        return Air::QuotedAuthor();
    };
}

QString TestChatReplyCaption::overQuote(const QJsonObject& read, bool group) const
{
    using Named = Air::QuotedAuthor::Kind;
    const QString shows = textIn(read, QStringLiteral("shows"));
    if (shows == QStringLiteral("you")) {
        return describe(Air::QuotedAuthor(Named::Us, QString(), Air::youTone));
    }
    if (shows == QStringLiteral("unconfirmed")) {
        return describe(Air::QuotedAuthor(Named::Unconfirmed));
    }
    if (shows == QStringLiteral("unknown")) {
        return describe(Air::QuotedAuthor(Named::Unknown));
    }
    if (shows == QStringLiteral("header")) {
        return describe(Air::QuotedAuthor(Named::Header, textIn(read, QStringLiteral("said"))));
    }
    const QString key = authorOf(textIn(read, QStringLiteral("of"))).toString();
    const QString name =
        shows == QStringLiteral("label")
            ? Names::fallbackLabel(key, group ? Names::Role::Member : Names::Role::Contact)
            : textIn(read, QStringLiteral("said"));
    return describe(Air::QuotedAuthor(Named::Person, name, Air::toneIndex(key)));
}

/**
 * KHANDAQ (02.12.2026, inbox #115): a quote whose head names nobody says whose its message is once
 * that message comes and its author is confirmed, and no more once its words are others; asked
 * again, it says the same. A quote of a message of another while stays as it was, and every head
 * stays as it came.
 */
void TestChatReplyCaption::aQuoteSaysItsAuthorAnewWhenItsMessageComesOrChanges()
{
    using Named = Air::QuotedAuthor::Kind;
    const QString lesson = QStringLiteral("Is the lesson at nine?");
    // The replies stand before the message, so that the transcript shows the entries in the
    // order of the log.
    const qint64 asked = start + 10 * minute;
    Air::ReplyMeta toNobody;
    toNobody.timeMs = asked;
    toNobody.words = lesson;
    Air::ReplyMeta toBilal;
    toBilal.authorKey = yusuf.toString();
    toBilal.authorName = QStringLiteral("Bilal");
    toBilal.timeMs = start;
    toBilal.words = QStringLiteral("Good morning");
    const QString atTen = Air::replyHead(toNobody) + QStringLiteral("At ten");
    const QString toYou = Air::replyHead(toBilal) + QStringLiteral("Good morning to you");
    makeLog(3);
    putText(*log, 0, yusuf, QStringLiteral("Bilal"), start, QStringLiteral("Good morning"),
            QByteArray(4, '\x01'));
    putText(*log, 1, yusuf, QStringLiteral("Bilal"), start + minute, atTen, QByteArray(4, '\x02'));
    putText(*log, 2, maryam, QStringLiteral("Amina"), start + 2 * minute, toYou,
            QByteArray(4, '\x03'));
    QJsonObject known;
    known.insert(QStringLiteral("A"),
                 QJsonObject{{QStringLiteral("name"), QStringLiteral("Amina")}});
    known.insert(QStringLiteral("B"),
                 QJsonObject{{QStringLiteral("name"), QStringLiteral("Bilal")}});
    open(Kind::Group, membersOf(known));
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString unconfirmed = describe(Air::QuotedAuthor(Named::Unconfirmed));
    const QString bilal = describe(Air::QuotedAuthor(Named::Person, QStringLiteral("Bilal"),
                                                     Air::toneIndex(yusuf.toString())));
    const QString amina = describe(Air::QuotedAuthor(Named::Person, QStringLiteral("Amina"),
                                                     Air::toneIndex(maryam.toString())));
    QTRY_COMPARE(quoteOver(1), unconfirmed);
    QTRY_COMPARE(quoteOver(2), bilal);

    // It comes late, from a member who relays it: nothing proved who wrote it.
    Message late;
    late.isAction = false;
    late.content = lesson;
    late.timestamp = QDateTime::fromMSecsSinceEpoch(asked);
    late.wireId = QByteArray(4, '\x04');
    log->onRelayedMessageReceived(maryam, QStringLiteral("Amina"), late, true);
    settle();
    QTRY_COMPARE(quoteOver(1), unconfirmed);

    // Its author's own copy confirms it.
    QCOMPARE(log->confirmAuthor(maryam, late.wireId, lesson), 1);
    QTRY_COMPARE(quoteOver(1), amina);
    view->refreshNamedParts();
    settle();
    QTRY_COMPARE(quoteOver(1), amina);

    // Its author changes its words.
    Air::MessageEffect edit;
    edit.kind = Air::MessageEffect::Kind::Edit;
    edit.anchor = Air::MessageEffect::Anchor::Text;
    edit.anchorId = late.wireId;
    edit.time = static_cast<quint32>(asked / 1000 + 60);
    edit.text = QStringLiteral("Is the lesson at ten?");
    QVERIFY(log->applyEffect(maryam, edit, groupSelf, true).change
            == SessionChatLog::EffectResult::Change::Edited);
    QTRY_COMPARE(quoteOver(1), unconfirmed);
    QCOMPARE(quoteOver(2), bilal);
    QCOMPARE(log->at(ChatLogIdx(size_t{1})).getContentAsMessage().message.content, atTen);
    QCOMPARE(log->at(ChatLogIdx(size_t{2})).getContentAsMessage().message.content, toYou);
}

void TestChatReplyCaption::everyCaseOfTheEdits_data()
{
    QTest::addColumn<QJsonObject>("one");
    const QJsonArray cases =
        vectors().value(QStringLiteral("edits")).toObject().value(QStringLiteral("cases")).toArray();
    QVERIFY(cases.size() > 20);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(textIn(one, QStringLiteral("says")))) << one;
    }
}

/**
 * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): every case of the edits ("edits" of the
 * vectors) in a transcript on the screen: the quote over a reply under each head says the words now
 * of the message it quotes, the words it carries, the label of a picture whose caption was saved
 * empty, or that the message was deleted here. A row of the case deleted here is taken from the log
 * as a deletion takes it, its mark kept. A reply stands an hour on, or at the time the case gives it
 * between two people (a group stands its entries by their time, which lines() does not follow).
 */
void TestChatReplyCaption::everyCaseOfTheEdits()
{
    QFETCH(QJsonObject, one);
    const bool group = one.value(QStringLiteral("group")).toBool();
    const QJsonArray rows = one.value(QStringLiteral("log")).toArray();
    const QJsonArray quotes = one.value(QStringLiteral("quotes")).toArray();
    QJsonObject known;
    known.insert(QStringLiteral("A"), QJsonObject{{QStringLiteral("name"), QStringLiteral("Amina")}});
    known.insert(QStringLiteral("B"), QJsonObject{{QStringLiteral("name"), QStringLiteral("Bilal")}});
    known.insert(QStringLiteral("me"), QJsonObject{{QStringLiteral("name"), QStringLiteral("Yusuf")}});
    makeLog(rows.size() + quotes.size());
    std::map<int, int> placeOf;
    for (int at = 0; at < rows.size(); ++at) {
        const QJsonObject row = rows.at(at).toObject();
        placeOf[static_cast<int>(numberIn(row, QStringLiteral("row")))] = at;
        putRow(*log, at, row, group, nameIn(known, textIn(row, QStringLiteral("author"))));
    }
    for (int at = 0; at < rows.size(); ++at) {
        if (rows.at(at).toObject().value(QStringLiteral("deleted")).toBool()) {
            QVERIFY(log->removeEntry(ChatLogIdx(static_cast<size_t>(at))).change
                    == SessionChatLog::EffectResult::Change::Deleted);
        }
    }
    for (int at = 0; at < quotes.size(); ++at) {
        const QJsonObject read = quotes.at(at).toObject();
        Air::ReplyMeta head;
        const int id = static_cast<int>(numberIn(read, QStringLiteral("id")));
        if (id != 0) {
            head.localId = ChatWidget::replyLocalId(
                log->at(ChatLogIdx(static_cast<size_t>(placeOf.at(id)))));
        }
        const QJsonValue author = read.value(QStringLiteral("author"));
        if (!author.isNull()) {
            head.authorKey = keyIn(author.toString(), group).toString();
        }
        head.timeMs = start + numberIn(read, QStringLiteral("ms"));
        head.words = textIn(read, QStringLiteral("words"));
        // Ours when its head names a message by its id: an id is of a row on the device that wrote
        // the reply.
        const bool ours = id != 0;
        const QJsonValue when = read.value(QStringLiteral("at"));
        const qint64 timeMs = !group && !when.isNull() ? start + numberIn(read, QStringLiteral("at"))
                                                        : start + 60 * minute + at * 1000;
        const int place = rows.size() + at;
        putText(*log, place, ours ? core->getSelfPublicKey() : maryam,
                nameIn(known, ours ? QStringLiteral("me") : QStringLiteral("A")), timeMs,
                Air::replyHead(head) + QStringLiteral("Thank you"),
                QByteArray(group ? 4 : 32, static_cast<char>(0x40 + place)));
    }
    open(group ? Kind::Group : Kind::Person, group ? membersOf(known) : contactOf(known));
    if (QTest::currentTestFailed()) {
        return;
    }
    for (int at = 0; at < quotes.size(); ++at) {
        const QJsonObject read = quotes.at(at).toObject();
        const std::map<int, ChatLine::Ptr> drawn = lines();
        const auto line = drawn.find(rows.size() + at);
        QVERIFY2(line != drawn.end(), "the reply is not drawn");
        const AirQuote* const quote = quoteIn(*line->second);
        QVERIFY2(quote, "the reply shows no quote");
        const QString from = textIn(read, QStringLiteral("from"));
        const QString shows = textIn(read, QStringLiteral("shows"));
        // A label is in English in the vectors: here in the words of this build, as it shows one.
        const QRegularExpressionMatch album =
            QRegularExpression(QStringLiteral("^Album: (\\d+) photos?$")).match(shows);
        const QString label =
            shows == QStringLiteral("Photo")   ? AirStrings::quotedFileWords(QStringLiteral("a.png"))
            : shows == QStringLiteral("Video") ? AirStrings::quotedFileWords(QStringLiteral("a.mp4"))
            : album.hasMatch()                 ? AirStrings::albumText(album.captured(1).toInt(), 0)
                                               : shows;
        const QString words = from == QStringLiteral("deleted")
                                  ? AirStrings::text(AirStrings::Text::ReplyDeleted)
                                  : AirStrings::shownQuote(from == QStringLiteral("label") ? label : shows);
        const QString asked =
            QString::fromUtf8(QJsonDocument(read).toJson(QJsonDocument::Compact))
            + QStringLiteral(": ");
        QTRY_COMPARE(asked + quoteSaysAt(rows.size() + at),
                     asked + AirStrings::spokenQuote(quote->quotedAuthor(), words));
        // KHANDAQ (B1, section 6.2, 10): "You" over a message of ours for certain, an edited one too.
        const QString you = QStringLiteral("you");
        const QString notYou = QStringLiteral("not you");
        QCOMPARE(asked + (quote->quotedAuthor().kind == Air::QuotedAuthor::Kind::Us ? you : notYou),
                 asked + (read.value(QStringLiteral("you")).toBool() ? you : notYou));
    }
}

/**
 * KHANDAQ (B1): an edit that comes while the reply is on the screen draws its quote again with the
 * words now, a text's and a caption's; a caption saved empty, which goes as a delete, leaves the
 * label of its photo; the message deleted says so.
 */
void TestChatReplyCaption::aQuoteSaysTheWordsNowOnceItsMessageIsEdited()
{
    const QString lesson = QStringLiteral("Is the lesson at nine?");
    Air::ReplyMeta toLesson;
    toLesson.authorKey = maryam.toString();
    toLesson.timeMs = start;
    toLesson.words = lesson;
    Air::ReplyMeta toCaption;
    toCaption.authorKey = maryam.toString();
    toCaption.timeMs = start + minute;
    toCaption.words = seaWords;
    makeLog(5);
    putText(*log, 0, maryam, QStringLiteral("Amina"), start, lesson, QByteArray(4, '\x01'));
    const QString name = QStringLiteral("photo 1.png");
    putFile(*log, 1, maryam, QStringLiteral("Amina"), start + minute, name, photo(name),
            QByteArray(32, '\x21'));
    putText(*log, 2, maryam, QStringLiteral("Amina"), start + minute + 300, seaWords,
            QByteArray(4, '\x02'));
    putText(*log, 3, yusuf, QStringLiteral("Bilal"), start + 2 * minute,
            Air::replyHead(toLesson) + QStringLiteral("Yes"), QByteArray(4, '\x03'));
    putText(*log, 4, yusuf, QStringLiteral("Bilal"), start + 3 * minute,
            Air::replyHead(toCaption) + QStringLiteral("Lovely"), QByteArray(4, '\x04'));
    QJsonObject known;
    known.insert(QStringLiteral("A"), QJsonObject{{QStringLiteral("name"), QStringLiteral("Amina")}});
    known.insert(QStringLiteral("B"), QJsonObject{{QStringLiteral("name"), QStringLiteral("Bilal")}});
    open(Kind::Group, membersOf(known));
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto says = [this](int place, const QString& words) {
        const std::map<int, ChatLine::Ptr> drawn = lines();
        const auto line = drawn.find(place);
        const AirQuote* const quote = line == drawn.end() ? nullptr : quoteIn(*line->second);
        return quote ? AirStrings::spokenQuote(quote->quotedAuthor(), words) : QStringLiteral("none");
    };
    QTRY_COMPARE(quoteSaysAt(3), says(3, lesson));
    QTRY_COMPARE(quoteSaysAt(4), says(4, seaWords));

    // Its author changes the words of the text, then of the caption.
    Air::MessageEffect edit;
    edit.kind = Air::MessageEffect::Kind::Edit;
    edit.anchor = Air::MessageEffect::Anchor::Text;
    edit.anchorId = QByteArray(4, '\x01');
    edit.time = static_cast<quint32>(start / 1000 + 60);
    edit.text = QStringLiteral("Is the lesson at ten?");
    QVERIFY(log->applyEffect(maryam, edit, groupSelf, true).change
            == SessionChatLog::EffectResult::Change::Edited);
    QTRY_COMPARE(quoteSaysAt(3), says(3, QStringLiteral("Is the lesson at ten?")));
    QCOMPARE(quoteSaysAt(4), says(4, seaWords));
    edit.anchorId = QByteArray(4, '\x02');
    edit.time = static_cast<quint32>((start + minute) / 1000 + 60);
    edit.text = QStringLiteral("The sea this evening");
    QVERIFY(log->applyEffect(maryam, edit, groupSelf, true).change
            == SessionChatLog::EffectResult::Change::Edited);
    QTRY_COMPARE(quoteSaysAt(4), says(4, QStringLiteral("The sea this evening")));

    // The caption saved empty goes as the delete of its text; then the text quoted is deleted.
    QVERIFY(log->removeEntry(ChatLogIdx(size_t{2})).change
            == SessionChatLog::EffectResult::Change::Deleted);
    QTRY_COMPARE(quoteSaysAt(4), says(4, AirStrings::quotedFileWords(name)));
    QVERIFY(log->removeEntry(ChatLogIdx(size_t{0})).change
            == SessionChatLog::EffectResult::Change::Deleted);
    QTRY_COMPARE(quoteSaysAt(3), says(3, AirStrings::text(AirStrings::Text::ReplyDeleted)));
    // The heads stay as they came.
    QVERIFY(log->at(ChatLogIdx(size_t{3})).getContentAsMessage().message.content.startsWith(
        Air::replyHead(toLesson)));
}

/**
 * KHANDAQ (B1): the tester's report of 11.12.2026 in Saved Messages, through the form, in the
 * tester's own words: a note sent, a reply to it, then the note edited as its menu starts an edit:
 * the quote of the reply says the words now, and the reply keeps the head it was sent with. Saved
 * Messages offer no Reply on the desktop yet (docs/PARITY.md MSG-29): the reply goes with the head a
 * reply begun to the note carries (GenericChatForm::startReply). With KHANDAQ_QUOTE_EDIT_SHOTS the
 * form is drawn into that folder before and after the edit.
 */
void TestChatReplyCaption::theTestersNoteInSavedMessagesQuotesItsEdit()
{
    NotesChat chat;
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<SessionChatLog> notes =
        makeNotesLog(nullptr, dispatcher, *core, friendList, groupList);
    NotesForm form(*core, chat, *notes, dispatcher, *documents, *smileys, *settings, style, messages,
                   friendList, groupList);
    form.resize(640, 900);
    form.setVisible(true);
    ChatTextEdit* const field = form.findChild<ChatTextEdit*>();
    QVERIFY(field);
    view = form.findChild<ChatWidget*>();
    QVERIFY(view);
    const QString folder = qEnvironmentVariable("KHANDAQ_QUOTE_EDIT_SHOTS");
    const auto shoot = [&form, &folder](const QString& name) {
        if (!folder.isEmpty()) {
            QDir().mkpath(folder);
            QVERIFY(form.grab().save(QDir(folder).filePath(name + QStringLiteral(".png"))));
        }
    };
    // The quote over the one reply of the transcript, as a screen reader says it.
    const auto quoteSays = [this](const QString& words) {
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const AirQuote* const quote = line ? quoteIn(*line) : nullptr;
            if (quote && !quote->getSpokenText().isEmpty()) {
                return quote->getSpokenText() + QStringLiteral(" / ")
                       + AirStrings::spokenQuote(quote->quotedAuthor(), words);
            }
        }
        return QStringLiteral("no quote");
    };
    const auto same = [](const QString& said) {
        return said.section(QStringLiteral(" / "), 0, 0) == said.section(QStringLiteral(" / "), 1);
    };

    std::ignore = dispatcher.sendMessage(false, QStringLiteral("Тест1"));
    const ChatLogIdx note{notes->getNextIdx().get() - 1};
    Air::ReplyMeta toNote;
    toNote.localId = ChatWidget::replyLocalId(notes->at(note));
    toNote.authorKey = core->getSelfPublicKey().toString();
    toNote.timeMs = notes->at(note).getTimestamp().toMSecsSinceEpoch();
    toNote.words = QStringLiteral("Тест1");
    std::ignore = dispatcher.sendMessage(false, Air::replyHead(toNote) + QStringLiteral("Тест2"));
    const ChatLogIdx reply{notes->getNextIdx().get() - 1};
    QCOMPARE(reply.get(), note.get() + 1);
    const QString sent = notes->at(reply).getContentAsMessage().message.content;
    Air::ReplyMeta head;
    QVERIFY(Air::readReplyHead(sent, &head));
    QCOMPARE(head.words, QStringLiteral("Тест1"));
    settle();
    QTRY_VERIFY2(same(quoteSays(QStringLiteral("Тест1"))), qPrintable(quoteSays(QStringLiteral("Тест1"))));
    shoot(QStringLiteral("saved-1-reply-sent"));

    form.startEdit(note);
    field->setPlainText(QStringLiteral("Тест111"));
    QTest::keyClick(field, Qt::Key_Return);
    QCOMPARE(notes->at(note).getContentAsMessage().message.content, QStringLiteral("Тест111"));
    QVERIFY(notes->at(note).getContentAsMessage().marks.edited);
    settle();
    // Drawn as it stands within a while, whatever it says, then asked.
    QElapsedTimer waited;
    waited.start();
    while (!same(quoteSays(QStringLiteral("Тест111"))) && waited.elapsed() < 5000) {
        QTest::qWait(50);
    }
    shoot(QStringLiteral("saved-2-after-edit"));
    QVERIFY2(same(quoteSays(QStringLiteral("Тест111"))), qPrintable(quoteSays(QStringLiteral("Тест111"))));
    QCOMPARE(notes->at(reply).getContentAsMessage().message.content, sent);
    view = nullptr;
}

/**
 * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10): the id of a reply written here no
 * longer reads the words of a text, so an edit leaves it as it was and the quote still says "You"
 * by it. A head written with the id of before, which hashed the words, finds its message by its
 * words and its time, leads to it and says "You"; once the message is edited, by the edit.
 */
void TestChatReplyCaption::aHeadOfBeforeTheIdLostItsWordsFindsItsMessage()
{
    const ToxPk self = core->getSelfPublicKey();
    const QString lesson = QStringLiteral("Is the lesson at nine?");
    makeLog(3);
    putText(*log, 0, self, QStringLiteral("Ibrahim"), start, lesson, QByteArray(32, '\x01'));
    const ChatLogItem& item = log->at(ChatLogIdx(size_t{0}));
    const qint64 now = ChatWidget::replyLocalId(item);
    QCOMPARE(now, Air::stableLocalId(self.toString() + QLatin1Char('|') + QString::number(start)
                                     + QLatin1Char('|')));
    Air::ReplyMeta before;
    before.localId = Air::stableLocalId(self.toString() + QLatin1Char('|') + QString::number(start)
                                        + QLatin1Char('|') + lesson);
    before.authorKey = self.toString();
    before.authorName = QStringLiteral("Ibrahim");
    before.timeMs = start;
    before.words = lesson;
    Air::ReplyMeta written = before;
    written.localId = now;
    putText(*log, 1, self, QStringLiteral("Ibrahim"), start + minute,
            Air::replyHead(before) + QStringLiteral("Yes"), QByteArray(32, '\x02'));
    putText(*log, 2, self, QStringLiteral("Ibrahim"), start + 2 * minute,
            Air::replyHead(written) + QStringLiteral("At ten?"), QByteArray(32, '\x03'));
    open(Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString you = describe(Air::QuotedAuthor(Air::QuotedAuthor::Kind::Us, QString(), Air::youTone));
    QTRY_COMPARE(quoteOver(1), you);
    QTRY_COMPARE(quoteOver(2), you);
    ChatLogIdx found{0};
    Air::ReplyMeta head;
    QVERIFY(Air::readReplyHead(log->at(ChatLogIdx(size_t{1})).getContentAsMessage().message.content, &head));
    QVERIFY(ChatWidget::replyTargetIdx(*log, Kind::Person, ChatLogIdx(size_t{1}), head, self, ToxPk(), &found));
    QCOMPARE(found.get(), size_t{0});

    // Edited: both still say "You", and the words now.
    QVERIFY(log->editOwnMessage(ChatLogIdx(size_t{0}), false, QStringLiteral("Is the lesson at ten?"),
                                static_cast<quint32>(start / 1000 + 60)));
    const auto saysNow = [this] {
        const std::map<int, ChatLine::Ptr> drawn = lines();
        const auto line = drawn.find(1);
        const AirQuote* const quote = line == drawn.end() ? nullptr : quoteIn(*line->second);
        return quote ? AirStrings::spokenQuote(quote->quotedAuthor(), QStringLiteral("Is the lesson at ten?"))
                     : QStringLiteral("none");
    };
    QTRY_COMPARE(quoteSaysAt(1), saysNow());
    QCOMPARE(quoteOver(1), you);
    QCOMPARE(quoteOver(2), you);
}

void TestChatReplyCaption::aQuoteNamesItsAuthorAsTheirOwnMessageComes()
{
    // KHANDAQ (02.12.2026, #115 review): what was found for a quote goes when an entry near the
    // time it names comes (forgetQuotesNear): the message, from its author, names them at once.
    using Named = Air::QuotedAuthor::Kind;
    const QString lesson = QStringLiteral("Is the lesson at nine?");
    const qint64 asked = start + 10 * minute;
    Air::ReplyMeta toNobody;
    toNobody.timeMs = asked;
    toNobody.words = lesson;
    makeLog(1);
    putText(*log, 0, yusuf, QStringLiteral("Bilal"), start + minute,
            Air::replyHead(toNobody) + QStringLiteral("At ten"), QByteArray(4, '\x02'));
    QJsonObject known;
    known.insert(QStringLiteral("A"),
                 QJsonObject{{QStringLiteral("name"), QStringLiteral("Amina")}});
    known.insert(QStringLiteral("B"),
                 QJsonObject{{QStringLiteral("name"), QStringLiteral("Bilal")}});
    open(Kind::Group, membersOf(known));
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_COMPARE(quoteOver(0), describe(Air::QuotedAuthor(Named::Unconfirmed)));

    Message came;
    came.isAction = false;
    came.content = lesson;
    came.timestamp = QDateTime::fromMSecsSinceEpoch(asked);
    came.wireId = QByteArray(4, '\x04');
    log->onRelayedMessageReceived(maryam, QStringLiteral("Amina"), came);
    settle();
    QTRY_COMPARE(quoteOver(0), describe(Air::QuotedAuthor(Named::Person, QStringLiteral("Amina"),
                                                          Air::toneIndex(maryam.toString()))));
}

std::unique_ptr<NamingForm> TestChatReplyCaption::formOf(const Chat* chat,
                                                         NotesDispatcher& dispatcher, bool show)
{
    std::unique_ptr<NamingForm> form(new NamingForm(*core, chat, *log, dispatcher, *documents,
                                                    *smileys, *settings, style, messages,
                                                    friendList, groupList));
    form->selfKey = core->getSelfPublicKey();
    form->ourKey = form->selfKey;
    form->ourName = QStringLiteral("Ibrahim");
    form->names[maryam.toString()] = QStringLiteral("Maryam");
    form->tellOwnNames();
    if (show) {
        form->resize(640, 900);
        form->setVisible(true);
        view = form->findChild<ChatWidget*>();
        settle();
    }
    return form;
}

/**
 * KHANDAQ (02.12.2026, inbox #113): a forward names the author of a message by the name they gave
 * themselves, as this device knows them by their key (replyAuthorOf), never by the name the log
 * shows them by (an alias), and one with no name of their own by the label of their key; Saved
 * Messages keep whose it is too.
 */
void TestChatReplyCaption::aForwardNamesItsAuthorByTheNameTheyGaveThemselves()
{
    makeLog(1);
    putText(*log, 0, maryam, QStringLiteral("Mum"), start, seaWords, QByteArray());
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, false);
    QVector<Air::ForwardItem> items = forwardOf(*form, {0});
    QCOMPARE(items.size(), 1);
    QVERIFY(!items.at(0).row.ours);
    QVERIFY(items.at(0).row.confirmed);
    const QStringList named{headerOf(QStringLiteral("Maryam")) + seaWords};
    QCOMPARE(writtenOf(items, false), named);
    QCOMPARE(writtenOf(items, true), named);

    // A contact who gave themselves no name, or one the rules clean to nothing.
    for (const QString& none : {QString(), QStringLiteral("  ")}) {
        form->names[maryam.toString()] = none;
        items = forwardOf(*form, {0});
        const QStringList labelled{
            headerOf(Names::fallbackLabel(maryam.toString(), Names::Role::Contact)) + seaWords};
        QCOMPARE(writtenOf(items, false), labelled);
        QCOMPARE(writtenOf(items, true), labelled);
    }
}

/**
 * KHANDAQ (02.12.2026, inbox #113): ours goes to people under our own name and into Saved Messages
 * as the words alone; a forward of ours goes on with its header; a note of Saved Messages is ours.
 */
void TestChatReplyCaption::ourOwnMessageGoesUnderOurNameAndIntoSavedMessagesWithoutAHeader()
{
    const ToxPk self = core->getSelfPublicKey();
    makeLog(2);
    putText(0, self, start, seaWords);
    putText(1, self, start + minute, headerOf(QStringLiteral("Amina")) + QStringLiteral("Salam"));
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, false);
    QVector<Air::ForwardItem> items = forwardOf(*form, {0, 1});
    QCOMPARE(items.size(), 2);
    QVERIFY(items.at(0).row.ours);
    const QString amina = headerOf(QStringLiteral("Amina")) + QStringLiteral("Salam");
    QCOMPARE(writtenOf(items, false),
             (QStringList{headerOf(QStringLiteral("Ibrahim")) + seaWords, amina}));
    QCOMPARE(writtenOf(items, true), (QStringList{seaWords, amina}));

    form->where = Air::ForwardWhere::Saved;
    items = forwardOf(*form, {0});
    QVERIFY(items.at(0).row.ours);
    QCOMPARE(writtenOf(items, false), QStringList{headerOf(QStringLiteral("Ibrahim")) + seaWords});
}

/**
 * KHANDAQ (02.12.2026, inbox #113): "Forwarded from you" stands over a forward of ours that an
 * older version wrote with its word for us, and the author of theirs is named by their own name;
 * neither word is ever written, and nobody is named by one.
 */
void TestChatReplyCaption::theWordForYouIsShownAndNeverWritten()
{
    const ToxPk self = core->getSelfPublicKey();
    const QString salam = QStringLiteral("Salam");
    makeLog(2);
    putText(0, self, start, Air::forwardMark() + QStringLiteral("\u0412\u044b\n") + seaWords);
    // The log shows her by another name, as it shows a contact by an alias.
    putText(*log, 1, maryam, QStringLiteral("Mum"), start + minute,
            Air::forwardMark() + QStringLiteral("You\n") + salam, QByteArray());
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, true);
    if (QTest::currentTestFailed()) {
        return;
    }
    std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(drawn.size(), size_t{2});
    QVERIFY(drawn.at(0)->isOwn());
    QCOMPARE(forwardLineOver(*drawn.at(0)), AirStrings::text(AirStrings::Text::ForwardedFromYou));
    QCOMPARE(forwardLineOver(*drawn.at(1)), forwardedFrom(QStringLiteral("Maryam")));

    QVector<Air::ForwardItem> items = forwardOf(*form, {0, 1});
    QCOMPARE(writtenOf(items, false), (QStringList{headerOf(QStringLiteral("Ibrahim")) + seaWords,
                                                   headerOf(QStringLiteral("Maryam")) + salam}));
    QCOMPARE(writtenOf(items, true),
             (QStringList{seaWords, headerOf(QStringLiteral("Maryam")) + salam}));

    // Somebody who calls themselves our word for us is named by the label of their key.
    form->names[maryam.toString()] = QStringLiteral("You");
    view->refreshNamedParts();
    const QString label = Names::fallbackLabel(maryam.toString(), Names::Role::Contact);
    QTRY_COMPARE(forwardLineAt(1), forwardedFrom(label));
    items = forwardOf(*form, {1});
    QCOMPARE(writtenOf(items, false), QStringList{headerOf(label) + salam});
}

/**
 * KHANDAQ (02.12.2026, inbox #113): a member whose authorship nobody confirmed goes as of nobody,
 * with the group into Saved Messages only; a service line goes not at all.
 */
void TestChatReplyCaption::aServiceLineAndAnAuthorNobodyConfirmedGoAsOfNobody()
{
    makeLog(2);
    SystemMessage joined;
    joined.messageType = SystemMessageType::userJoinedGroup;
    joined.timestamp = QDateTime::fromMSecsSinceEpoch(start);
    joined.args = {QStringLiteral("Yusuf"), QString(), QString(), QString()};
    log->insertSystemMessageAtIdx(ChatLogIdx(size_t{0}), joined);
    putText(1, yusuf, start + minute, QStringLiteral("Salam"));
    log->markAuthorUnconfirmed(ChatLogIdx(size_t{1}));
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList members;
    Group lessons(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Lessons"), false,
                  QStringLiteral("me"), groupQuery, idHandler, members);
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(&lessons, dispatcher, false);
    form->where = Air::ForwardWhere::Group;
    form->title = QStringLiteral("Lessons");
    const QVector<Air::ForwardItem> items = forwardOf(*form, {0, 1});
    QCOMPARE(items.size(), 1);
    QVERIFY(!items.at(0).row.confirmed);
    QCOMPARE(writtenOf(items, false), QStringList{headerOf(QString()) + QStringLiteral("Salam")});
    QCOMPARE(writtenOf(items, true),
             QStringList{headerOf(QString(), QStringLiteral("Lessons")) + QStringLiteral("Salam")});
}

/**
 * KHANDAQ (02.12.2026, inbox #113): the title of a group goes with a member's message into Saved
 * Messages, which stay here, and to nobody else; a row Saved Messages keep with it goes to people
 * without it.
 */
void TestChatReplyCaption::theTitleOfAGroupGoesIntoSavedMessagesOnly()
{
    const QString salam = QStringLiteral("Salam");
    makeLog(2);
    putText(0, maryam, start, salam);
    putText(1, core->getSelfPublicKey(), start + minute,
            Air::forwardMark() + QStringLiteral("Amina") + Air::forwardDot()
                + QStringLiteral("Lessons\n") + salam);
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList members;
    Group lessons(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Lessons"), false,
                  QStringLiteral("me"), groupQuery, idHandler, members);
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(&lessons, dispatcher, false);
    form->where = Air::ForwardWhere::Group;
    form->title = QStringLiteral("Lessons");
    QVector<Air::ForwardItem> items = forwardOf(*form, {0});
    QCOMPARE(writtenOf(items, false), QStringList{headerOf(QStringLiteral("Maryam")) + salam});
    QCOMPARE(writtenOf(items, true),
             QStringList{headerOf(QStringLiteral("Maryam"), QStringLiteral("Lessons")) + salam});

    form->where = Air::ForwardWhere::Saved;
    form->title.clear();
    items = forwardOf(*form, {1});
    QCOMPARE(writtenOf(items, false), QStringList{headerOf(QStringLiteral("Amina")) + salam});
    QCOMPARE(writtenOf(items, true),
             QStringList{headerOf(QStringLiteral("Amina"), QStringLiteral("Lessons")) + salam});
}

/**
 * KHANDAQ (02.12.2026, inbox #113): every row of Saved Messages is ours, but one kept with a header
 * stands at the side of whom it names, in their run, under the line that names them; one whose
 * header an older version wrote with its word for us stays ours, with no line.
 */
void TestChatReplyCaption::aKeptForwardStandsAtTheSideOfWhomItNamesAndInTheirRun()
{
    const ToxPk self = core->getSelfPublicKey();
    const QString salam = QStringLiteral("Salam");
    makeLog(5);
    putText(0, self, start, seaWords);
    putText(1, self, start + minute, headerOf(QStringLiteral("Amina")) + salam);
    // As Android keeps it: the name alone.
    putText(2, self, start + 2 * minute,
            Air::forwardMark() + QStringLiteral("Amina\nIs the lesson at nine?"));
    putText(3, self, start + 3 * minute, headerOf(QStringLiteral("Bilal")) + salam);
    putText(4, self, start + 4 * minute, Air::forwardMark() + QStringLiteral("\u0412\u044b\n") + salam);
    open(Kind::Notes);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(drawn.size(), size_t{5});
    QVERIFY(drawn.at(0)->isOwn());
    QVERIFY(!drawn.at(1)->isOwn());
    QVERIFY(!drawn.at(2)->isOwn());
    QVERIFY(!drawn.at(3)->isOwn());
    QVERIFY(drawn.at(4)->isOwn());
    // Amina's two in one run, Bilal's in one of his own, and ours apart from both.
    QVERIFY(!drawn.at(0)->runPlace().joinsBelow);
    QVERIFY(!drawn.at(1)->runPlace().joinsAbove);
    QVERIFY(drawn.at(1)->runPlace().joinsBelow);
    QVERIFY(drawn.at(2)->runPlace().joinsAbove);
    QVERIFY(!drawn.at(2)->runPlace().joinsBelow);
    QVERIFY(!drawn.at(3)->runPlace().joinsAbove);
    QVERIFY(!drawn.at(3)->runPlace().joinsBelow);
    QVERIFY(!drawn.at(4)->runPlace().joinsAbove);
    QCOMPARE(forwardLineOver(*drawn.at(0)), QString());
    QCOMPARE(forwardLineOver(*drawn.at(1)), forwardedFrom(QStringLiteral("Amina")));
    QCOMPARE(forwardLineOver(*drawn.at(2)), forwardedFrom(QStringLiteral("Amina")));
    QCOMPARE(forwardLineOver(*drawn.at(3)), forwardedFrom(QStringLiteral("Bilal")));
    QCOMPARE(forwardLineOver(*drawn.at(4)), QString());
    // The header is no part of the words shown; a line of an entry is a message (lines()).
    const auto* const hidden = static_cast<const ChatMessage*>(drawn.at(4).get());
    QCOMPARE(hidden->textStart(), (Air::forwardMark() + QStringLiteral("\u0412\u044b\n")).size());
}

/**
 * KHANDAQ (02.12.2026, inbox #113): the line over a forward says whom its header names, whoever's
 * message it is; a header an older version of the author wrote with its word for them names them
 * by their own name, or by the label of their key when nobody confirmed them.
 */
void TestChatReplyCaption::theLineOverAForwardSaysWhomItsHeaderNames()
{
    const QString salam = QStringLiteral("Salam");
    makeLog(4);
    putText(0, maryam, start, headerOf(QStringLiteral("Omar")) + salam);
    putText(1, maryam, start + minute, Air::forwardMark() + QStringLiteral("You\n") + salam);
    putText(*log, 2, yusuf, QStringLiteral("Yusuf"), start + 2 * minute,
            Air::forwardMark() + QStringLiteral("\u0412\u044b\n") + salam, QByteArray());
    log->markAuthorUnconfirmed(ChatLogIdx(size_t{2}));
    putText(*log, 3, yusuf, QStringLiteral("Yusuf"), start + 3 * minute,
            Air::forwardMark() + QStringLiteral("Bilal") + Air::forwardDot()
                + QStringLiteral("Lessons\n") + salam,
            QByteArray());
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList members;
    Group lessons(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Lessons"), false,
                  QStringLiteral("me"), groupQuery, idHandler, members);
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(&lessons, dispatcher, true);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(drawn.size(), size_t{4});
    QCOMPARE(forwardLineOver(*drawn.at(0)), forwardedFrom(QStringLiteral("Omar")));
    QCOMPARE(forwardLineOver(*drawn.at(1)), forwardedFrom(QStringLiteral("Maryam")));
    QCOMPARE(forwardLineOver(*drawn.at(2)),
             forwardedFrom(Names::fallbackLabel(yusuf.toString(), Names::Role::Member)));
    QCOMPARE(forwardLineOver(*drawn.at(3)), forwardedFrom(QStringLiteral("Bilal")) + Air::forwardDot()
                                                + Names::isolate(QStringLiteral("Lessons")));
    // A name the author gives themselves anew is said anew.
    form->names[maryam.toString()] = QStringLiteral("Maryam Ali");
    view->refreshNamedParts();
    QTRY_COMPARE(forwardLineAt(1), forwardedFrom(QStringLiteral("Maryam Ali")));
}

/**
 * KHANDAQ (02.12.2026, inbox #113): forwards kept in Saved Messages, each at the side of whom it
 * names under the line that names them, and forwards in a group, in both themes; drawn into the
 * folder KHANDAQ_TRANSCRIPT_SHOTS names.
 */
void TestChatReplyCaption::forwardScreenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    // The other slots draw in the light theme.
    struct LightAgain
    {
        Settings& settings;
        ~LightAgain()
        {
            settings.setThemeMode(Settings::ThemeMode::Light);
        }
    } lightAgain{*settings};
    const ToxPk self = core->getSelfPublicKey();
    const QString salam = QStringLiteral("Salam");
    const QString you = Air::forwardMark() + QStringLiteral("\u0412\u044b\n");
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        const QString theme = dark ? QStringLiteral("dark") : QStringLiteral("light");

        makeLog(5);
        putText(0, self, start, seaWords);
        putText(1, self, start + minute, headerOf(QStringLiteral("Amina")) + salam);
        putText(2, self, start + 2 * minute,
                Air::forwardMark() + QStringLiteral("Amina\nIs the lesson at nine?"));
        putText(3, self, start + 3 * minute,
                Air::forwardMark() + QStringLiteral("Bilal") + Air::forwardDot()
                    + QStringLiteral("Lessons\n") + salam);
        putText(4, self, start + 4 * minute, you + QStringLiteral("See you at nine"));
        open(Kind::Notes);
        if (QTest::currentTestFailed()) {
            return;
        }
        const QString saved =
            QDir(folder).filePath(QStringLiteral("forwards-saved-%1.png").arg(theme));
        QVERIFY2(host->grab().toImage().save(saved), qPrintable(saved));
        close();

        makeLog(4);
        putText(0, maryam, start, headerOf(QStringLiteral("Omar")) + salam);
        putText(1, maryam, start + minute, Air::forwardMark() + QStringLiteral("You\n") + salam);
        putText(*log, 2, yusuf, QStringLiteral("Yusuf"), start + 2 * minute, you + salam, QByteArray());
        log->markAuthorUnconfirmed(ChatLogIdx(size_t{2}));
        putText(*log, 3, yusuf, QStringLiteral("Yusuf"), start + 3 * minute,
                Air::forwardMark() + QStringLiteral("Bilal") + Air::forwardDot()
                    + QStringLiteral("Lessons\n") + salam,
                QByteArray());
        {
            MockGroupQuery groupQuery;
            MockCoreIdHandler idHandler;
            FriendList members;
            Group lessons(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Lessons"),
                          false, QStringLiteral("me"), groupQuery, idHandler, members);
            NotesDispatcher dispatcher(nullptr);
            const std::unique_ptr<NamingForm> form = formOf(&lessons, dispatcher, true);
            if (QTest::currentTestFailed()) {
                return;
            }
            const QString group =
                QDir(folder).filePath(QStringLiteral("forwards-group-%1.png").arg(theme));
            QVERIFY2(form->grab().toImage().save(group), qPrintable(group));
        }
        close();
    }
}

/**
 * KHANDAQ (inbox #122, DESIGN-forward-multi.md G5): Forward on an album hands the window one album,
 * its files in the order of the album and its caption, which goes on under a new album id; not its
 * files one by one and its caption as a text of its own. Chosen with words before it, the words go
 * first, as they stand in the log.
 */
/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): Forward on a file hands the window the
 * name it came with beside the file on this device, which the chat it goes to sends it under: a
 * group's voice note whose name was taken is kept as "voice_1A2B3C4D.file (1).m4a" here, and went
 * on under that name before, a file to every client and no voice note.
 */
void TestChatReplyCaption::aFileIsForwardedUnderTheNameItCameWith()
{
    makeLog(1);
    const QString path = files.filePath(QStringLiteral("voice_1A2B3C4D.file (1).m4a"));
    {
        QFile out(path);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(QByteArray(4000, 'v')), qint64{4000});
    }
    putFile(0, maryam, start, QStringLiteral("voice_1A2B3C4D.file.m4a"), path, QByteArray());
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, true);

    const QVector<Air::ForwardItem> items = forwardOf(*form, {0});
    QCOMPARE(items.size(), 1);
    QCOMPARE(items.first().filePath, path);
    QCOMPARE(items.first().fileName, QStringLiteral("voice_1A2B3C4D.file.m4a"));
    const Air::ForwardPlan plan =
        Air::forwardPlan({QStringLiteral("f:A1")}, Air::forwardFactsOf(items, nullptr), QString());
    QCOMPARE(plan.chats.size(), 1);
    const QVector<Air::ForwardPiece> pieces =
        Air::forwardPieces(plan.chats.first(), items, Air::englishForwardWords());
    QCOMPARE(pieces.size(), 1);
    QCOMPARE(pieces.first().names, QStringList{QStringLiteral("voice_1A2B3C4D.file.m4a")});
}

void TestChatReplyCaption::anAlbumIsForwardedAsOneAlbum()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x61');
    tag.count = 3;
    tag.hasCaption = true;
    makeLog(5);
    putText(0, maryam, start, seaWords, QByteArray(32, '\x01'));
    // The items come in another order than the album's.
    QStringList paths;
    for (int index = 0; index < tag.count; ++index) {
        paths.append(QString());
    }
    int place = 1;
    for (const int index : {2, 0, 1}) {
        tag.index = index;
        const QString name = QStringLiteral("dune %1.png").arg(index);
        paths[index] = photo(name);
        putFile(place++, maryam, start + minute + 700 * index, name, paths.at(index),
                Air::Album::makeTag(tag));
    }
    tag.index = -1;
    putText(4, maryam, start + minute + 3000, QStringLiteral("The dunes"), Air::Album::makeTag(tag));
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, true);
    QTRY_VERIFY_WITH_TIMEOUT(view->albumOf(ChatLogIdx(size_t{2})), 5000);

    // Forward on the album, as its menu starts it, from any of its items.
    for (const int at : {2, 1, 4}) {
        const QVector<Air::ForwardItem> items = forwardOf(*form, {at});
        QCOMPARE(items.size(), 1);
        QCOMPARE(items.first().albumPaths, paths);
        QVERIFY(items.first().filePath.isEmpty());
        QCOMPARE(items.first().row.text, QStringLiteral("The dunes"));
        QVERIFY(!items.first().row.ours);
    }

    // The words and the album chosen together: two messages, the words first.
    const QVector<Air::ForwardItem> both = forwardOf(*form, {0, 3, 4});
    QCOMPARE(both.size(), 2);
    QCOMPARE(writtenOf({both.first()}, false),
             QStringList{headerOf(QStringLiteral("Maryam")) + seaWords});
    QCOMPARE(both.last().albumPaths, paths);
    view = nullptr;
}

/**
 * KHANDAQ (inbox #153, DESIGN-forward-multi.md section 5): Forward on a photo hands the window the
 * photo with the caption the transcript shows under it, chosen alone or with its caption, and the
 * entries of both, read again at Send; a later text chosen with it goes as a message of its own.
 * The chat it goes to sends the file and then the caption, as its Send of a picture with a caption
 * does; a file without a caption goes as before.
 */
void TestChatReplyCaption::aPictureGoesWithItsCaption()
{
    const QString winter = QStringLiteral("How is your winter going?");
    makeLog(4);
    putText(0, maryam, start, seaWords, QByteArray(32, '\x01'));
    const QString path = photo(QStringLiteral("winter.png"));
    putFile(1, maryam, start + minute, QStringLiteral("winter.png"), path, QByteArray());
    putText(2, maryam, start + minute + 300, winter, QByteArray(32, '\x02'));
    putText(3, maryam, start + 2 * minute, QStringLiteral("Salam"), QByteArray(32, '\x03'));
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, true);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    ChatLogIdx caption{0};
    QTRY_VERIFY_WITH_TIMEOUT(view->captionOf(ChatLogIdx(size_t{1}), &caption), 5000);
    QCOMPARE(caption, ChatLogIdx(size_t{2}));

    const QVector<Air::ForwardItem> alone = forwardOf(*form, {1});
    QCOMPARE(alone.size(), 1);
    QCOMPARE(alone.first().filePath, path);
    QCOMPARE(alone.first().row.text, winter);
    QCOMPARE(alone.first().entries, (QVector<qint64>{1, 2}));
    const QVector<Air::ForwardItem> withIt = forwardOf(*form, {1, 2});
    QCOMPARE(withIt.size(), 1);
    QCOMPARE(withIt.first().row.text, winter);
    const QVector<Air::ForwardItem> withText = forwardOf(*form, {1, 3});
    QCOMPARE(withText.size(), 2);
    QCOMPARE(withText.first().row.text, winter);
    QCOMPARE(writtenOf({withText.last()}, false), QStringList{headerOf(QStringLiteral("Maryam")) + QStringLiteral("Salam")});

    // The pieces of a chat: the file with its caption, which the chat sends right after it.
    const Air::ForwardPlan plan =
        Air::forwardPlan({QStringLiteral("f:A1")}, Air::forwardFactsOf(alone, nullptr), QString());
    QCOMPARE(plan.chats.size(), 1);
    const QVector<Air::ForwardPiece> pieces =
        Air::forwardPieces(plan.chats.first(), alone, Air::englishForwardWords());
    QCOMPARE(pieces.size(), 1);
    QCOMPARE(pieces.first().kind, Air::ForwardPiece::Kind::File);
    QCOMPARE(pieces.first().text, winter);
    QCOMPARE(pieces.first().line, headerOf(QStringLiteral("Maryam")) + winter);
    view = nullptr;

    TakingForm taking(*core, friendList.findFriend(maryam), *log, dispatcher, *documents, *smileys,
                      *settings, style, messages, friendList, groupList);
    Air::ForwardPiece file;
    file.kind = Air::ForwardPiece::Kind::File;
    file.paths = QStringList{path};
    taking.takeForward({pieces.first(), file});
    // KHANDAQ (inbox #171): with its line, which names the one it came from and holds its caption.
    QCOMPARE(taking.sent, (QStringList{QStringLiteral("files ") + path + QStringLiteral(" line ")
                                           + headerOf(QStringLiteral("Maryam")) + winter,
                                       QStringLiteral("files ") + path}));
}

/**
 * KHANDAQ (inbox #153, design/DESIGN.md "Pinned messages"): the plate of a pinned photo says the
 * start of the caption under it, as its bubble does; a photo without one says what kind of file it
 * is, as before. It said the file of the photo.
 */
void TestChatReplyCaption::thePlateOfAPinnedPictureSaysItsCaption()
{
    Translator::translate(QStringLiteral("en"));
    const QString winter = QStringLiteral("How is your winter going?");
    makeLog(5);
    putFile(0, maryam, start, QStringLiteral("winter.png"), photo(QStringLiteral("winter.png")), QByteArray());
    putText(1, maryam, start + 300, winter, QByteArray(32, '\x02'));
    putFile(2, maryam, start + minute, QStringLiteral("dune.png"), photo(QStringLiteral("dune.png")), QByteArray());
    // A text forwarded right after a photo is not its caption (inbox #153).
    putFile(3, maryam, start + 2 * minute, QStringLiteral("sea.png"), photo(QStringLiteral("sea.png")),
            QByteArray());
    const QString forwarded = QStringLiteral("\u21AA Forwarded from Abdu-Rauf\nI like the minimal style");
    putText(4, maryam, start + 2 * minute + 500, forwarded, QByteArray(32, '\x04'));
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form = formOf(friendList.findFriend(maryam), dispatcher, true);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    const QString chatId = QStringLiteral("f:") + maryam.toString();
    AirLocal local(*settings);
    local.setPinnedMessages(chatId, {Air::PinnedMessage{start, maryam.toString()}});
    form->setPinStore(&local, chatId);
    AirPinnedBar* const bar = form->findChild<AirPinnedBar*>();
    QVERIFY(bar);
    QVERIFY(bar->isVisible());
    QCOMPARE(bar->preview(), winter);

    local.setPinnedMessages(chatId, {Air::PinnedMessage{start + minute, maryam.toString()}});
    form->setPinStore(&local, chatId);
    QVERIFY(bar->preview() != winter);
    QVERIFY(!bar->preview().contains(QStringLiteral("dune")));
    local.setPinnedMessages(chatId, {Air::PinnedMessage{start + 2 * minute, maryam.toString()}});
    form->setPinStore(&local, chatId);
    QVERIFY2(!bar->preview().contains(QStringLiteral("minimal")), qPrintable(bar->preview()));
    form->setPinStore(nullptr, QString());
    view = nullptr;
}

void TestChatReplyCaption::anAlbumOfUpToTwentyIsOneEntryAsWideAsTheChat_data()
{
    QTest::addColumn<bool>("inGroup");
    QTest::addColumn<int>("count");
    QTest::newRow("15 to a person, shuffled") << false << 15;
    QTest::newRow("20 in a group, among words of another") << true << 20;
}

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2, 4.1): an album of up to 20 photos and
 * videos, a third of them videos, is one entry of the transcript, its caption under it: 15 to a
 * person that came in a shuffled order, 20 of a member of a group with the words of another between
 * them. Its grid is as wide as a bubble of the chat may be, at most 480 px, and is laid out again
 * whenever the window changes its width, its cells filling it from edge to edge.
 */
void TestChatReplyCaption::anAlbumOfUpToTwentyIsOneEntryAsWideAsTheChat()
{
    QFETCH(bool, inGroup);
    QFETCH(int, count);
    const int videos = (count + 2) / 3;
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x52');
    tag.count = count;
    tag.videos = videos;
    tag.hasCaption = true;
    // The index of the item at each place of the log; in a person's chat a shuffled order.
    QVector<int> order;
    for (int index = 0; index < count; ++index) {
        order.append(inGroup ? index : (index * 7) % count);
    }
    const int between = inGroup ? count / 6 : 0;
    makeLog(count + between + 1);
    int place = 0;
    QVector<int> theirs;
    int anchorPlace = -1;
    for (const int index : order) {
        tag.index = index;
        const qint64 at = start + 600 * index;
        const QString name = index % 3 == 0 ? QStringLiteral("clip %1.mp4").arg(index)
                                            : QStringLiteral("trip %1.png").arg(index);
        if (index == 0) {
            anchorPlace = place;
        }
        putFile(place, maryam, at, name, index % 3 == 0 ? video(name) : photo(name),
                Air::Album::makeTag(tag));
        ++place;
        if (inGroup && index % 6 == 5) {
            theirs.append(place);
            putText(place, yusuf, at + 300, QStringLiteral("nice %1").arg(place),
                    QByteArray(4, static_cast<char>(place)));
            ++place;
        }
    }
    tag.index = -1;
    putText(place, maryam, start + 600 * (count - 1) + 2000, QStringLiteral("The whole trip"),
            inGroup ? QByteArray(4, '\x7e') : Air::Album::makeTag(tag));
    QCOMPARE(place + 1, static_cast<int>(log->getNextIdx().get()));

    open(inGroup ? Kind::Group : Kind::Person);
    const ChatLogIdx anchor(static_cast<size_t>(anchorPlace));
    const Air::Album::Grid* const album = view->albumOf(anchor);
    QVERIFY(album);
    QCOMPARE(album->anchor, static_cast<qint64>(anchorPlace));
    QCOMPARE(album->shape.count, count);
    QCOMPARE(album->shape.videos, videos);
    QCOMPARE(album->caption, static_cast<qint64>(place));
    // One entry for the album, one for each of the words of the other member.
    QTRY_COMPARE_WITH_TIMEOUT(static_cast<int>(lines().size()), 1 + theirs.size(), 5000);
    AirAlbumGrid* const grid = view->albumGridAt(anchor);
    QVERIFY(grid);
    QCOMPARE(grid->findChildren<FileTransferWidget*>().size(), count);
    QCOMPARE(grid->caption(), QStringLiteral("The whole trip"));

    // As wide as the chat lets it be, at most 480 px, and laid out again with the window.
    int last = -1;
    for (const int width : {900, 560, 420, 900}) {
        host->resize(width, 760);
        settle();
        QVERIFY2(grid->width() <= AirAlbumGrid::gridWidth, qPrintable(QString::number(width)));
        QCOMPARE(rightOfCells(*grid), grid->width());
        QCOMPARE(grid->height(), grid->heightForWidth(grid->width()));
        if (width == 900) {
            QCOMPARE(grid->width(), AirAlbumGrid::gridWidth);
        } else {
            QVERIFY(grid->width() < last);
        }
        last = grid->width();
    }
    view = nullptr;
}

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file says whom it
 * came from over itself, from its line, joined by its tag between two people wherever it stands;
 * the line of a photo stands under it as its caption, without its header, and the line of any other
 * file draws nothing; ours says it too. A forward of it goes on under the header its row writes.
 * Before, it stood as a message of the sender's own, on both sides, with nothing to say whose it
 * was.
 */
void TestChatReplyCaption::aForwardedFileSaysWhomItCameFromOnBothSides()
{
    const QByteArray sea = QByteArray::fromHex("0102030405060708");
    const QByteArray waves = QByteArray::fromHex("0807060504030201");
    const QByteArray dune = QByteArray::fromHex("0909090909090909");
    const QString theSea = QStringLiteral("The sea");
    makeLog(7);
    const QString path = photo(QStringLiteral("sea.png"));
    putFile(0, maryam, start, QStringLiteral("sea.png"), path,
            Air::FileLine::makeTag(sea, Air::FileLine::fileIndex));
    putText(1, maryam, start + 300, headerOf(QStringLiteral("Omar")) + theSea,
            Air::FileLine::makeTag(sea, Air::FileLine::lineIndex));
    // A voice note whose line came first, a minute before it: its header alone, which draws
    // nothing.
    putText(2, maryam, start + minute, Air::forwardMark() + QStringLiteral("Forwarded from Bilal"),
            Air::FileLine::makeTag(waves, Air::FileLine::lineIndex));
    // Here, so that a forward takes it (a file still coming goes nowhere).
    const QString voicePath = files.filePath(QStringLiteral("voice_1A2B3C4D.file.m4a"));
    {
        QFile voice(voicePath);
        QVERIFY(voice.open(QIODevice::WriteOnly));
        voice.write(QByteArray(2048, 'v'));
    }
    putFile(3, maryam, start + 2 * minute, QStringLiteral("voice_1A2B3C4D.file.m4a"), voicePath,
            Air::FileLine::makeTag(waves, Air::FileLine::fileIndex));
    // Ours, forwarded from here: the line over it too.
    const ToxPk self = core->getSelfPublicKey();
    putFile(*log, 4, self, QStringLiteral("Ibrahim"), start + 3 * minute,
            QStringLiteral("dune.png"), photo(QStringLiteral("dune.png")),
            Air::FileLine::makeTag(dune, Air::FileLine::fileIndex));
    putText(*log, 5, self, QStringLiteral("Ibrahim"), start + 3 * minute + 200,
            Air::forwardMark() + QStringLiteral("Forwarded from Amina"),
            Air::FileLine::makeTag(dune, Air::FileLine::lineIndex));
    // A forwarded text after a photo without a tag stays a text of its own (inbox #153).
    putText(6, maryam, start + 3 * minute + 400, headerOf(QStringLiteral("Omar")) + seaWords,
            QByteArray(32, '\x06'));
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<NamingForm> form =
        formOf(friendList.findFriend(maryam), dispatcher, true);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown({2, 5}), 15000);
    if (QTest::currentTestFailed()) {
        return;
    }
    ChatLogIdx line{0};
    QVERIFY(view->fileLineOf(ChatLogIdx(size_t{0}), &line));
    QCOMPARE(line, ChatLogIdx(size_t{1}));
    QVERIFY(view->fileLineOf(ChatLogIdx(size_t{3}), &line));
    QCOMPARE(line, ChatLogIdx(size_t{2}));
    QVERIFY(!view->fileLineOf(ChatLogIdx(size_t{6}), &line));
    ChatLogIdx caption{0};
    QTRY_VERIFY_WITH_TIMEOUT(view->captionOf(ChatLogIdx(size_t{0}), &caption), 5000);
    QCOMPARE(caption, ChatLogIdx(size_t{1}));
    QCOMPARE(view->captionWords(ChatLogIdx(size_t{0})), theSea);

    const std::map<int, ChatLine::Ptr> drawn = lines({2, 5});
    QCOMPARE(drawn.size(), size_t{5});
    QCOMPARE(forwardLineOver(*drawn.at(0)), forwardedFrom(QStringLiteral("Omar")));
    QVERIFY(!drawn.at(0)->isOwn());
    // The words of its line are its caption, under no second header.
    QCOMPARE(forwardLineOver(*drawn.at(1)), QString());
    QCOMPARE(forwardLineOver(*drawn.at(3)), forwardedFrom(QStringLiteral("Bilal")));
    QCOMPARE(forwardLineOver(*drawn.at(4)), forwardedFrom(QStringLiteral("Amina")));
    QVERIFY(drawn.at(4)->isOwn());
    QCOMPARE(forwardLineOver(*drawn.at(6)), forwardedFrom(QStringLiteral("Omar")));

    // A forward of the photo: its line goes with it, never as a text of its own, and the header of
    // the forward names the one it came from.
    const QVector<Air::ForwardItem> items = forwardOf(*form, {0});
    QCOMPARE(items.size(), 1);
    QCOMPARE(items.first().line, headerOf(QStringLiteral("Omar")) + theSea);
    QCOMPARE(items.first().row.text, theSea);
    QCOMPARE(items.first().entries, (QVector<qint64>{0, 1}));
    const QVector<Air::ForwardItem> voice = forwardOf(*form, {3});
    QCOMPARE(voice.size(), 1);
    QCOMPARE(voice.first().entries, (QVector<qint64>{3, 2}));
    const Air::ForwardPlan plan =
        Air::forwardPlan({QStringLiteral("f:A1")}, Air::forwardFactsOf(items, nullptr), QString());
    const QVector<Air::ForwardPiece> pieces =
        Air::forwardPieces(plan.chats.first(), items, Air::englishForwardWords());
    QCOMPARE(pieces.size(), 1);
    QCOMPARE(pieces.first().line, headerOf(QStringLiteral("Maryam")) + theSea);
    view = nullptr;

    TakingForm taking(*core, friendList.findFriend(maryam), *log, dispatcher, *documents, *smileys,
                      *settings, style, messages, friendList, groupList);
    taking.takeForward({pieces.first()});
    QCOMPARE(taking.sent, QStringList{QStringLiteral("files ") + path + QStringLiteral(" line ")
                                      + pieces.first().line});
}

/**
 * KHANDAQ (inbox #171): in a group a text has no id its sender chose: the line of a file is the
 * first text of its author dated 0 to 5 s after it that opens with header lines, past another
 * member's text and a private message, never later than that.
 */
void TestChatReplyCaption::inAGroupTheLineIsTheFirstTextOfItsAuthorWithin5s()
{
    const QByteArray sea = QByteArray::fromHex("0102030405060708");
    const QByteArray waves = QByteArray::fromHex("0807060504030201");
    makeLog(5);
    putFile(*log, 0, maryam, QStringLiteral("Maryam"), start, QStringLiteral("sea.png"),
            photo(QStringLiteral("sea.png")),
            Air::FileLine::makeTag(sea, Air::FileLine::fileIndex));
    putText(*log, 1, yusuf, QStringLiteral("Yusuf"), start + 100, QStringLiteral("Hello"),
            QByteArray());
    putText(*log, 2, maryam, QStringLiteral("Maryam"), start + 400,
            headerOf(QStringLiteral("Omar")) + QStringLiteral("The sea"), QByteArray());
    putFile(*log, 3, maryam, QStringLiteral("Maryam"), start + minute, QStringLiteral("late.png"),
            photo(QStringLiteral("late.png")),
            Air::FileLine::makeTag(waves, Air::FileLine::fileIndex));
    putText(*log, 4, maryam, QStringLiteral("Maryam"), start + minute + 5001,
            headerOf(QStringLiteral("Omar")) + QStringLiteral("Too late"), QByteArray());
    open(Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    ChatLogIdx line{0};
    QVERIFY(view->fileLineOf(ChatLogIdx(size_t{0}), &line));
    QCOMPARE(line, ChatLogIdx(size_t{2}));
    QVERIFY2(!view->fileLineOf(ChatLogIdx(size_t{3}), &line), "5 s and a millisecond after it");
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(forwardLineOver(*drawn.at(0)), forwardedFrom(QStringLiteral("Omar")));
    // Another's text stands between them: the words of the line stand on their own, its header
    // over the photo.
    QCOMPARE(forwardLineOver(*drawn.at(2)), QString());
    QCOMPARE(forwardLineOver(*drawn.at(3)), QString());
    QCOMPARE(forwardLineOver(*drawn.at(4)), forwardedFrom(QStringLiteral("Omar")));
}

/**
 * KHANDAQ (inbox #171, the pass by hand of 15.12.2026): in a group the words of a picture's line
 * that come while the picture is still on its way are its caption in its bubble once it is here,
 * under the line "Forwarded from" over it, as a member's file and its line come.
 */
void TestChatReplyCaption::inAGroupTheWordsOfAPicturesLineThatCameAfterItAreItsCaption()
{
    const QByteArray sea = QByteArray::fromHex("0102030405060708");
    makeLog(0);
    open(Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    // The photo comes as a member's file does: its offer first, its bytes after its line.
    const QString path = photo(QStringLiteral("sea.png"));
    ToxFile file(100, 0, QStringLiteral("sea.png"), QString(),
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    file.status = ToxFile::INITIALIZING;
    file.resumeFileId = Air::FileLine::makeTag(sea, Air::FileLine::fileIndex);
    log->onFileUpdated(maryam, file);
    Message line;
    line.isAction = false;
    line.content = headerOf(QStringLiteral("Omar")) + QStringLiteral("The sea");
    line.timestamp = QDateTime::fromMSecsSinceEpoch(QDateTime::currentMSecsSinceEpoch() + 400);
    log->onMessageReceived(maryam, line);
    file.status = ToxFile::FINISHED;
    file.filePath = path;
    log->onFileUpdated(maryam, file);
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    ChatLogIdx caption{0};
    QTRY_VERIFY_WITH_TIMEOUT(view->captionOf(ChatLogIdx(size_t{0}), &caption), 5000);
    QCOMPARE(caption, ChatLogIdx(size_t{1}));
    QCOMPARE(view->captionWords(ChatLogIdx(size_t{0})), QStringLiteral("The sea"));
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(forwardLineOver(*drawn.at(0)), forwardedFrom(QStringLiteral("Omar")));
}

/**
 * KHANDAQ (inbox #171): a file kept in Saved Messages with its line, the note after it, stands at
 * the side of whom its line names, under the line that names them, with the group; a file of ours
 * kept there stands at ours.
 */
void TestChatReplyCaption::aFileKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames()
{
    const ToxPk self = core->getSelfPublicKey();
    makeLog(4);
    putFile(*log, 0, self, QStringLiteral("Ibrahim"), start, QStringLiteral("sea.png"),
            photo(QStringLiteral("sea.png")),
            Air::FileLine::makeTag(QByteArray::fromHex("0102030405060708"),
                                   Air::FileLine::fileIndex));
    putText(*log, 1, self, QStringLiteral("Ibrahim"), start + 200,
            headerOf(QStringLiteral("Amina"), QStringLiteral("Lessons"))
                + QStringLiteral("The sea"),
            QByteArray());
    putFile(*log, 2, self, QStringLiteral("Ibrahim"), start + minute, QStringLiteral("dune.png"),
            photo(QStringLiteral("dune.png")), QByteArray());
    putText(*log, 3, self, QStringLiteral("Ibrahim"), start + minute + 200, QStringLiteral("Dates"),
            QByteArray());
    open(Kind::Notes);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QCOMPARE(drawn.size(), size_t{4});
    QVERIFY(!drawn.at(0)->isOwn());
    QCOMPARE(forwardLineOver(*drawn.at(0)),
             forwardedFrom(QStringLiteral("Amina")) + Air::forwardDot()
                 + Names::isolate(QStringLiteral("Lessons")));
    QVERIFY(drawn.at(2)->isOwn());
    QCOMPARE(forwardLineOver(*drawn.at(2)), QString());
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a voice note and an album of a member of a group,
 * sent at 15:19 by the time their packets say, that came at 16:30, stand where they came and say
 * 15:19: in the bubble, over the album, in the head of a reply written here; and a head another
 * device wrote by that time finds the voice note here, where one by the time it came finds none.
 */
void TestChatReplyCaption::aFileOfAMemberIsShownAndNamedByWhenItWasSent()
{
    const QDateTime sent = QDateTime::fromMSecsSinceEpoch(start).addSecs(3 * 3600 + 19 * 60);
    const QDateTime came = sent.addSecs(71 * 60);
    // The album went ten seconds after the voice note: beyond the while of a head (replySameTimeMs).
    const auto theirFile = [&](int place, const QString& name, const QString& path,
                               const QByteArray& fileId) {
        ToxFile file(static_cast<uint32_t>(100 + place), 0, name, path,
                     static_cast<uint64_t>(path.isEmpty() ? 6 : QFileInfo(path).size()),
                     ToxFile::RECEIVING);
        file.status = path.isEmpty() ? ToxFile::INITIALIZING : ToxFile::FINISHED;
        file.resumeFileId = fileId;
        file.sentTime = place == 0 ? sent : sent.addSecs(10);
        log->insertFileAtIdx(ChatLogIdx(static_cast<size_t>(place)), maryam,
                             QStringLiteral("Maryam"),
                             ChatLogFile{came.addMSecs(place), file, Air::EntryMarks()});
    };
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x24');
    tag.count = 2;
    makeLog(5);
    theirFile(0, QStringLiteral("voice.opus"), QString(), QByteArray(32, '\x31'));
    for (int index = 0; index < 2; ++index) {
        tag.index = index;
        const QString name = QStringLiteral("garden %1.png").arg(index);
        theirFile(1 + index, name, photo(name), Air::Album::makeTag(tag));
    }
    putText(3, maryam, came.addSecs(60).toMSecsSinceEpoch(), QStringLiteral("Salam"),
            QByteArray(4, '\x33'));
    putText(4, maryam, came.addSecs(120).toMSecsSinceEpoch(), QStringLiteral("Thank you"),
            QByteArray(4, '\x34'));

    // The head of a reply written here names it by when it was sent.
    {
        MockGroupQuery groupQuery;
        MockCoreIdHandler idHandler;
        FriendList members;
        Group chatGroup(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Family"), false,
                        QStringLiteral("me"), groupQuery, idHandler, members);
        NotesDispatcher dispatcher(nullptr);
        NamingForm form(*core, &chatGroup, *log, dispatcher, *documents, *smileys, *settings, style,
                        messages, friendList, groupList);
        form.selfKey = core->getSelfPublicKey();
        form.ourKey = groupSelf;
        form.ourName = QStringLiteral("Bilal");
        form.resize(640, 1600);
        form.setVisible(true);
        auto* const bar = form.findChild<ChatQuotePreview*>();
        QVERIFY(bar);
        QVERIFY(form.replyTo(ChatLogIdx(0)));
        QCOMPARE(bar->reply().timeMs, sent.toMSecsSinceEpoch());
    }

    // A head by when it was sent finds it; one by when it came finds nothing.
    Air::ReplyMeta head;
    head.authorKey = maryam.toString();
    head.authorName = QStringLiteral("Maryam");
    head.words = AirStrings::wireQuotedFileWords(QStringLiteral("voice.opus"));
    head.timeMs = sent.toMSecsSinceEpoch();
    ChatLogIdx found{99};
    QVERIFY(ChatWidget::replyTargetIdx(*log, ChatWidget::Kind::Group, ChatLogIdx(4), head,
                                       core->getSelfPublicKey(), groupSelf, &found));
    QCOMPARE(found, ChatLogIdx(0));
    head.timeMs = came.toMSecsSinceEpoch();
    QVERIFY(!ChatWidget::replyTargetIdx(*log, ChatWidget::Kind::Group, ChatLogIdx(4), head,
                                        core->getSelfPublicKey(), groupSelf, &found));

    // The bubble and the album say when they were sent, and stand where they came.
    open(Kind::Group, ReplyAuthors());
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString said = AirStrings::messageTimeText(sent.toLocalTime().time(), Translator::locale());
    QVERIFY(said != AirStrings::messageTimeText(came.toLocalTime().time(), Translator::locale()));
    const std::map<int, ChatLine::Ptr> drawn = lines();
    QVERIFY(drawn.count(0) == 1 && drawn.count(1) == 1);
    QVERIFY(drawn.at(0)->getContent(2));
    QCOMPARE(drawn.at(0)->getContent(2)->getText(), said);
    QVERIFY(view->albumOf(ChatLogIdx(1)));
    QVERIFY(drawn.at(1)->getContent(2));
    QCOMPARE(drawn.at(1)->getContent(2)->getText(), said);
}

void TestChatReplyCaption::everyCaseOfTheCaptionVectors_data()
{
    QTest::addColumn<QJsonObject>("one");
    const QJsonArray all = captionVectors().value(QStringLiteral("cases")).toArray();
    QVERIFY(!all.isEmpty());
    int otherwise = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        otherwise += textIn(one, QStringLiteral("says")) == notOnTheDesktopYet() ? 1 : 0;
        QTest::newRow(qPrintable(textIn(one, QStringLiteral("says")))) << one;
    }
    // The case the desktop shows otherwise is still among them, under its name.
    QCOMPARE(otherwise, 1);
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): every case of the line of a chat's row
 * over a picture and its caption, on a log built as the cases of the replies build theirs, in the
 * order the desktop keeps it: the glyph, the words, where the glyph stands in them, what a screen
 * reader hears and which entry is the caption; then that the conversation shows that caption with
 * its picture as one message, and words that are none as a message of their own. One case goes as
 * the desktop shows it (notOnTheDesktopYet).
 */
void TestChatReplyCaption::everyCaseOfTheCaptionVectors()
{
    // The words of the vectors are English, their plurals too ("2 photos"): the language is set
    // here, as the other tests that read words set it, so that this function run alone reads them
    // as the whole binary does.
    Translator::translate(QStringLiteral("en"));
    QFETCH(QJsonObject, one);
    const bool group = one.value(QStringLiteral("group")).toBool();
    const bool saved = one.value(QStringLiteral("saved")).toBool();
    const bool personChat = !group && !saved;
    // In the order the desktop keeps them: a text of a person that came late by when it came.
    QVector<QJsonObject> rows;
    for (const QJsonValue& value : one.value(QStringLiteral("log")).toArray()) {
        rows.append(value.toObject());
    }
    const auto keptAt = [group](const QJsonObject& row) {
        const bool late = !group && row.contains(QStringLiteral("arrived"));
        return numberIn(row, late ? QStringLiteral("arrived") : QStringLiteral("ms"));
    };
    const auto keptBefore = [&keptAt](const QJsonObject& a, const QJsonObject& b) {
        return keptAt(a) < keptAt(b);
    };
    std::stable_sort(rows.begin(), rows.end(), keptBefore);
    const auto senderOf = [](const QJsonObject& row) {
        return QStringLiteral("Member ") + textIn(row, QStringLiteral("author"));
    };
    std::map<int, int> placeOf;
    makeLog(rows.size());
    for (int place = 0; place < rows.size(); ++place) {
        const QJsonObject& row = rows.at(place);
        if (textIn(row, QStringLiteral("kind")) == QStringLiteral("video")
            && !AirVideoFrame::canRead()) {
            QSKIP("This FFmpeg cannot read a video");
        }
        placeOf[static_cast<int>(numberIn(row, QStringLiteral("row")))] = place;
        putRow(*log, place, row, group, senderOf(row));
    }
    const int last = rows.size() - 1;
    const size_t newest = static_cast<size_t>(last);
    const ChatLogItem& item = log->at(ChatLogIdx(newest));
    const bool named = group && item.getSender() != core->getSelfPublicKey();
    const AirSource::RowLine line = AirSource::rowLine(*log, 0, newest, named, personChat, group);

    const QJsonObject want = one.value(QStringLiteral("line")).toObject();
    const QString glyph = want.value(QStringLiteral("glyph")).toString();
    QJsonValue words = want.value(QStringLiteral("words"));
    QString spoken = textIn(want, QStringLiteral("spoken"));
    const QJsonValue captionRow = want.value(QStringLiteral("caption"));
    int caption = captionRow.isNull() ? -1 : placeOf.at(captionRow.toInt());
    if (textIn(one, QStringLiteral("says")) == notOnTheDesktopYet()) {
        // The words stand after the photo here, a second after it: its caption.
        QCOMPARE(textIn(rows.at(last), QStringLiteral("kind")), QStringLiteral("text"));
        caption = last;
        words = textIn(rows.at(last), QStringLiteral("words"));
        spoken = textIn(captionVectors(), QStringLiteral("spokenFormat"));
        spoken.replace(QStringLiteral("%1$s"), textIn(want, QStringLiteral("words")));
        spoken.replace(QStringLiteral("%2$s"), words.toString());
    }
    const QJsonValue author = want.value(QStringLiteral("author"));
    QCOMPARE(named, !author.isNull());
    if (named) {
        QCOMPARE(item.getSender(), authorOf(author.toString()));
    }
    QCOMPARE(line.glyph, glyph);
    QCOMPARE(line.caption, qint64{caption});
    if (words.isNull()) {
        // The line of the last message as before: what it says with nothing before it.
        CaseLog alone(ChatLogIdx(size_t{1}), *core, friendList, groupList);
        putRow(alone, 0, rows.at(last), group, senderOf(rows.at(last)));
        QCOMPARE(line.preview, AirSource::rowLine(alone, 0, 0, named, personChat, group).preview);
        QCOMPARE(line.spoken, QString());
    } else {
        const QString preview = AirSource::rowWords(item, named, words.toString());
        QCOMPARE(line.preview, preview);
        if (!glyph.isEmpty()) {
            QCOMPARE(line.glyphAt, preview.size() - words.toString().size());
        }
        // Empty while a screen reader hears the line as it reads.
        QCOMPARE(line.spoken.isEmpty() ? line.preview : line.spoken,
                 AirSource::rowWords(item, named, spoken));
    }

    open(saved ? Kind::Notes : group ? Kind::Group : Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY2(!lines().empty(), "The transcript draws other lines");
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    settle();
    if (caption >= 0) {
        // The conversation shows the caption with its picture, the one right before it, or with
        // its album, which its earliest item draws.
        int picture = -1;
        for (int place = 0; place < rows.size(); ++place) {
            if (textIn(rows.at(place), QStringLiteral("kind")) == QStringLiteral("text")) {
                continue;
            }
            if (glyph != QStringLiteral("images") ? place < caption : picture < 0) {
                picture = place;
            }
        }
        QTRY_COMPARE(shownBy(caption), picture);
    } else if (item.getContentType() == ChatLogItem::ContentType::message) {
        QTRY_COMPARE(shownBy(last), last);
    }
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md sections 5 and 7): the row shows a reply written right
 * after a photo, and the line of a photo forwarded with it, as their own lines, as before: neither
 * is a caption there. The conversation stands the reply apart and shows the words of the line
 * under the forwarded photo as its caption (inbox #171), where the row keeps the line of the
 * forward.
 */
void TestChatReplyCaption::theRowShowsAReplyOrTheLineOfAForwardAsItsOwn()
{
    const ToxPk author = authorOf(QStringLiteral("A"));
    Air::ReplyMeta answered;
    answered.authorKey = stranger.toString();
    answered.timeMs = start - minute;
    answered.authorName = QStringLiteral("Guest");
    answered.words = QStringLiteral("Are you there?");
    const QString reply = Air::replyHead(answered) + seaWords;
    const QByteArray forwardId = QByteArray::fromHex("0102030405060708");
    const QByteArray lineId = Air::FileLine::makeTag(forwardId, Air::FileLine::lineIndex);
    const QString forwardLine = headerOf(QStringLiteral("Guest")) + seaWords;
    const QString dune = QStringLiteral("dune.png");
    makeLog(4);
    putPhoto(0, author, start);
    putText(1, author, start + 300, reply);
    putFile(2, author, start + minute, dune, photo(dune),
            Air::FileLine::makeTag(forwardId, Air::FileLine::fileIndex));
    putText(3, author, start + minute + 300, forwardLine, lineId);
    // What each says with nothing before it.
    CaseLog alone(ChatLogIdx(size_t{2}), *core, friendList, groupList);
    putText(alone, 0, author, QStringLiteral("Guest"), start, reply, QByteArray());
    putText(alone, 1, author, QStringLiteral("Guest"), start + minute, forwardLine, lineId);
    const std::vector<std::pair<size_t, size_t>> placesAlone{{1, 0}, {3, 1}};
    for (const auto& place : placesAlone) {
        const AirSource::RowLine row = AirSource::rowLine(*log, 0, place.first, false, true, false);
        QCOMPARE(row.glyph, QString());
        QCOMPARE(row.spoken, QString());
        QCOMPARE(row.caption, qint64{-1});
        QCOMPARE(row.preview,
                 AirSource::rowLine(alone, place.second, place.second, false, true, false).preview);
    }

    open(Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_VERIFY_WITH_TIMEOUT(picturesShown(), 15000);
    settle();
    QCOMPARE(shownBy(1), 1);
    QTRY_COMPARE(shownBy(3), 2);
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
    TestChatReplyCaption test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatreplycaption_test.moc"
