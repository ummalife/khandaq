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

#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airreplytarget.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/form/genericchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/imessageboxmanager.h"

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
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <iterator>
#include <map>
#include <memory>
#include <tuple>
#include <vector>

#ifndef KHANDAQ_REPLY_VECTORS
#error "KHANDAQ_REPLY_VECTORS names tools/replies/reply_vectors.json (cmake/Testing.cmake)"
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

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_REPLY_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

QString textIn(const QJsonObject& object, const QString& name)
{
    return object.value(name).toString();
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

const QString seaWords = QStringLiteral("The sea this morning");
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
    void aReplyNamesThePictureAndSaysItsCaption_data();
    void aReplyNamesThePictureAndSaysItsCaption();
    void theWholeBubbleIsLit();
    void aReplyOrAForwardUnderAPhotoIsNotItsCaption();
    void anUnconfirmedTextKeepsItsHeadUnderAnUnconfirmedPhoto();

private:
    using Kind = ChatWidget::Kind;

    /** A log with room for count entries. */
    void makeLog(int count);
    void putText(int place, const ToxPk& author, qint64 timeMs, const QString& words,
                 const QByteArray& wireId = QByteArray());
    /** A file that came, or went, whole; with an empty path one that is not here. */
    void putFile(int place, const ToxPk& author, qint64 timeMs, const QString& name,
                 const QString& path, const QByteArray& fileId = QByteArray());
    void putPhoto(int place, const ToxPk& author, qint64 timeMs);
    /** The entry of a row of a case, at its place in the log. */
    void putRow(int place, const QJsonObject& row, bool group);
    /** The author a case names. */
    ToxPk authorOf(const QString& author) const;
    /** Writes a photo of one colour; its path. */
    QString photo(const QString& fileName);
    /** Writes a video; its path. */
    QString video(const QString& fileName);

    /** The transcript of log. */
    void open(Kind kind);
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    /** The lines drawn, by the places of their entries in the log. */
    std::map<int, ChatLine::Ptr> lines() const;
    /**
     * Whether every photo and video that no album draws shows its picture. One is read once it is
     * drawn on the screen.
     */
    bool picturesShown() const;
    /** The place of the entry in whose bubble the one at place is shown; -1 while it is in none. */
    int shownBy(int place) const;
    /** The places of the entries whose bubbles are lit. */
    QVector<int> lit() const;
    /** The places of the entries in the bubble of the one at place. */
    QVector<int> bubbleOf(int place) const;
    /** How far the middle of what these entries are drawn in stands from that of the view. */
    qreal offCentre(const QVector<int>& places) const;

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
    std::unique_ptr<CaseLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    const ToxPk maryam = keyOf(0x22);
    const ToxPk yusuf = keyOf(0x33);
    /** The key a group knows us by. */
    const ToxPk groupSelf = keyOf(0x77);
    /** When the entries start: yesterday at noon, so that none of them meets a day mark. */
    qint64 start = 0;
};

void TestChatReplyCaption::initTestCase()
{
    QVERIFY2(!vectors().value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/replies/reply_vectors.json was not read: " KHANDAQ_REPLY_VECTORS);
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
    Friend* const contact = friendList.addFriend(0, maryam, *settings);
    QVERIFY(contact);
    contact->setName(QStringLiteral("Maryam"));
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
    view = nullptr;
    host.reset();
    log.reset();
}

void TestChatReplyCaption::makeLog(int count)
{
    log.reset(new CaseLog(ChatLogIdx(static_cast<size_t>(count)), *core, friendList, groupList));
}

void TestChatReplyCaption::putText(int place, const ToxPk& author, qint64 timeMs,
                                   const QString& words, const QByteArray& wireId)
{
    Message message;
    message.isAction = false;
    message.content = words;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    message.wireId = wireId;
    log->insertCompleteMessageAtIdx(ChatLogIdx(static_cast<size_t>(place)), author,
                                    QStringLiteral("Maryam"),
                                    ChatLogMessage{MessageState::complete, message,
                                                   Air::EntryMarks(), QStringList()});
}

void TestChatReplyCaption::putFile(int place, const ToxPk& author, qint64 timeMs,
                                   const QString& name, const QString& path,
                                   const QByteArray& fileId)
{
    const qint64 size = path.isEmpty() ? 64000 : QFileInfo(path).size();
    ToxFile file(static_cast<uint32_t>(100 + place), 0, name, path, static_cast<uint64_t>(size),
                 author == core->getSelfPublicKey() ? ToxFile::SENDING : ToxFile::RECEIVING);
    file.status = path.isEmpty() ? ToxFile::INITIALIZING : ToxFile::FINISHED;
    file.resumeFileId =
        fileId.isEmpty() ? QByteArray(32, static_cast<char>(0x10 + place)) : fileId;
    log->insertFileAtIdx(ChatLogIdx(static_cast<size_t>(place)), author, QStringLiteral("Maryam"),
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
    const ToxPk author = authorOf(textIn(row, QStringLiteral("author")));
    const qint64 timeMs = start + numberIn(row, QStringLiteral("ms"));
    const QString kind = textIn(row, QStringLiteral("kind"));
    QByteArray id;
    if (row.contains(QStringLiteral("album"))) {
        const QJsonObject album = row.value(QStringLiteral("album")).toObject();
        Air::Album::Tag tag;
        tag.albumId = QByteArray(Air::Album::albumIdBytes,
                                 static_cast<char>(0x40 + numberIn(album, QStringLiteral("of"))));
        tag.index = static_cast<int>(numberIn(album, QStringLiteral("index")));
        tag.count = static_cast<int>(numberIn(album, QStringLiteral("count")));
        tag.hasCaption = album.value(QStringLiteral("caption")).toBool();
        id = Air::Album::makeTag(tag);
    }
    if (kind == QStringLiteral("text")) {
        // The id of a text: the msgV3 one between two people, the one of toxcore in a group.
        if (id.isEmpty()) {
            id = QByteArray(group ? 4 : 32, static_cast<char>(1 + place));
        }
        putText(place, author, timeMs, textIn(row, QStringLiteral("words")), id);
    } else if (kind == QStringLiteral("video")) {
        const QString name = QStringLiteral("video %1.mp4").arg(place);
        putFile(place, author, timeMs, name, video(name), id);
    } else if (kind == QStringLiteral("file")) {
        const QString name = QStringLiteral("report.pdf");
        putFile(place, author, timeMs, name, photo(QStringLiteral("report of %1").arg(place)), id);
    } else {
        const QString name = QStringLiteral("photo %1.png").arg(place);
        putFile(place, author, timeMs, name, photo(name), id);
    }
    if (!row.value(QStringLiteral("confirmed")).toBool()) {
        log->markAuthorUnconfirmed(ChatLogIdx(static_cast<size_t>(place)));
    }
    if (row.value(QStringLiteral("private")).toBool()) {
        Air::PrivateEntry entry;
        entry.ours = textIn(row, QStringLiteral("author")) == QStringLiteral("me");
        entry.peerKey = (entry.ours ? maryam : author).toString();
        entry.peerName = QStringLiteral("Maryam");
        log->privates[ChatLogIdx(static_cast<size_t>(place))] = entry;
    }
}

ToxPk TestChatReplyCaption::authorOf(const QString& author) const
{
    return author == QStringLiteral("me") ? core->getSelfPublicKey()
                                          : author == QStringLiteral("A") ? maryam : yusuf;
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

void TestChatReplyCaption::open(Kind kind)
{
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), kind);
    if (kind == Kind::Group) {
        view->setGroupSelfKey(groupSelf);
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

std::map<int, ChatLine::Ptr> TestChatReplyCaption::lines() const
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
        // A part of an album draws nothing: its anchor draws the album.
        const Air::Album::Grid* const album =
            view->albumOf(ChatLogIdx(static_cast<size_t>(place)));
        if (album && album->anchor != place) {
            continue;
        }
        if (next < drawn.size()) {
            found[place] = drawn[next];
        }
        ++next;
    }
    return next == drawn.size() ? found : std::map<int, ChatLine::Ptr>();
}

bool TestChatReplyCaption::picturesShown() const
{
    const std::map<int, ChatLine::Ptr> drawn = lines();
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

void TestChatReplyCaption::everyCaseOfTheVectors_data()
{
    QTest::addColumn<QJsonObject>("one");
    for (const QJsonValue& value : vectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(textIn(one, QStringLiteral("says")))) << one;
    }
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

    const auto says = [&](int place, const QString& words, const QString& given = QString()) {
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
    const QString photoLabel = AirStrings::quotedFileWords(QStringLiteral("photo.png"));
    says(0, seaWords);
    says(1, seaWords);
    says(2, photoLabel);
    says(3, QStringLiteral("Good morning"));
    says(4, QStringLiteral("The dunes"));
    says(7, photoLabel);
    says(8, QStringLiteral("Not here yet"));
    // The words its caller gives it: the label of an album without a caption.
    says(4, QStringLiteral("Album: 2 photos"), QStringLiteral("Album: 2 photos"));
    view = nullptr;
}

/**
 * The picture and its caption come to the middle together and are lit together, whichever of the
 * two a quote names; the next jump takes the light away from both. A photo that is not here stands
 * apart from its words.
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
    QTRY_COMPARE(lit(), QVector<int>{laterAt});
    view->showEntry(ChatLogIdx(static_cast<size_t>(laterAt + 1)));
    QTRY_COMPARE(lit(), QVector<int>{laterAt + 1});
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
