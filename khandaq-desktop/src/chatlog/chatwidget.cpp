/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "chatwidget.h"
#include "airbubbleitem.h"
#include "airtileitem.h"
#include "chatalbums.h"
#include "chatfilelines.h"
#include "src/model/names/namerules.h"
#include "src/model/air/airresumelog.h"
#include "chatlinecontent.h"
#include "chatlinecontentproxy.h"
#include "chatmessage.h"
#include "chatsearchstepper.h"
#include "content/airalbumgrid.h"
#include "content/aircircletile.h"
#include "content/airlabel.h"
#include "content/airlocationcard.h"
#include "content/airsystemline.h"
#include "content/filetransferwidget.h"
#include "content/text.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airsystemrow.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/sessionchatlog.h"
#include "src/widget/air/airaccessible.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"
#include "src/widget/style.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/settings.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airphoto.h"
#include "src/chatlog/chatlinestorage.h"
#include <iostream>

#include <QAbstractButton>
#include <QAccessible>
#include <QAction>
#include <QApplication>
#include <QClipboard>
#include <QContextMenuEvent>
#include <QDebug>
#include <QExposeEvent>
#include <QFutureWatcher>
#include <QGraphicsProxyWidget>
#include <QLabel>
#include <QLocale>
#include <QMouseEvent>
#include <QPainter>
#include <QScrollBar>
#include <QShortcut>
#include <QTimer>
#include <QVariantAnimation>
#include <QWindow>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <cassert>
#include <iterator>
#include <set>


namespace
{

// Maximum number of rendered messages at any given time
int constexpr maxWindowSize = 300;
// Amount of messages to purge when removing messages
int constexpr windowChunkSize = 100;

/**
 * KHANDAQ (MED-19, 14.12.2026): a file of the log that stands as a circle, by the rules of its
 * tile (FileTransferWidget): its name, size and tag, and a build that reads video.
 */
bool isCircleItem(const ChatLogItem& item)
{
    if (item.getContentType() != ChatLogItem::ContentType::fileTransfer) {
        return false;
    }
    const ToxFile& file = item.getContentAsFile().file;
    return Air::VideoMessage::kindOf(file.fileName,
                                     static_cast<qint64>(file.progress.getFileSize()),
                                     file.resumeFileId)
               .isCircle()
           && AirVideoFrame::canRead();
}

template <class T>
T clamp(T x, T min, T max)
{
    if (x > max)
        return max;
    if (x < min)
        return min;
    return x;
}

/** "Today", "Yesterday" or the date: the day mark above the first entry of a day. */
ChatMessage::Ptr createDateMessage(QDateTime timestamp, DocumentCache& documentCache,
    Settings& settings, Style& style)
{
    const QString code = settings.getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    const QString dateText = AirStrings::dayMarkText(timestamp.date(), QDate::currentDate(), locale);
    return ChatMessage::createDayMark(dateText, documentCache, settings, style);
}

ChatMessage::MessageType messageTypeOf(const ChatMessage::AirLook& look,
                                       const ChatLogMessage& chatLogMessage)
{
    // KHANDAQ (26.11.2026): a mention of the key the group knows us by marks it too, also once it
    // comes back from the history without the marks the dispatcher gave it.
    const bool bSelfMentioned =
        look.mentionsYou
        || std::any_of(chatLogMessage.message.metadata.begin(),
                       chatLogMessage.message.metadata.end(), [](const MessageMetadata& metadata) {
                           return metadata.type == MessageMetadataType::selfMention;
                       });

    if (bSelfMentioned) {
        return ChatMessage::MessageType::ALERT;
    }
    return chatLogMessage.message.isAction ? ChatMessage::MessageType::ACTION
                                           : ChatMessage::MessageType::NORMAL;
}

ChatMessage::Ptr createMessage(const ChatMessage::AirLook& look, const QString& displayName,
                               const ChatLogMessage& chatLogMessage, DocumentCache& documentCache,
                               SmileyPack& smileyPack, Settings& settings, Style& style)
{
    // KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): when a text of a person says it
    // was sent, never after it came: the bubble said when it came, the phones another time.
    const auto timestamp = shownTime(chatLogMessage.message);
    return ChatMessage::createChatMessage(look, displayName, chatLogMessage.message.content,
                                          messageTypeOf(look, chatLogMessage), timestamp,
                                          chatLogMessage.marks, documentCache, smileyPack, settings,
                                          style);
}

/** Returns whether a line drawn before may have changed its height: an edit, a reaction. */
bool renderMessageRaw(const ChatMessage::AirLook& look, const QString& displayName,
                      const ChatLogMessage& chatLogMessage, ChatLine::Ptr& chatLine,
                      DocumentCache& documentCache, SmileyPack& smileyPack, Settings& settings,
                      Style& style)
{
    // HACK: This is kind of gross, but there's not an easy way to fit this into
    // the existing architecture. This shouldn't ever fail since we should only
    // correlate ChatMessages created here, however a logic bug could turn into
    // a crash due to this dangerous cast. The alternative would be to make
    // ChatLine a QObject which I didn't think was worth it.
    auto chatMessage = static_cast<ChatMessage*>(chatLine.get());

    if (chatMessage) {
        // KHANDAQ (owner, 28.11.2026): a mark that comes or goes moves the time beside it.
        const bool markChanged = chatMessage->setStatus(look.status);
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text of a member that
        // waited is drawn when it comes, and its author's packet 02 69 dates it after that.
        const bool timeChanged = chatMessage->setTime(shownTime(chatLogMessage.message));
        const bool authorChanged = chatMessage->updateAuthor(look);
        // KHANDAQ (names, 30.11.2026): the quote names whom it answers as this device does now.
        const bool quoteNameChanged = chatMessage->setQuoted(look.quoted);
        const bool bodyChanged = chatMessage->updateMessage(
            chatLogMessage.message.content, messageTypeOf(look, chatLogMessage),
            chatLogMessage.marks, smileyPack, look.mentions);
        // KHANDAQ (28.11.2026, inbox #10): a reply to a message deleted here says so.
        const bool quoteChanged = chatMessage->setQuoteDeleted(look.quoteDeleted);
        chatMessage->setQuoteNamed(look.quoteNamed);
        // KHANDAQ (task 26): a reply to a video message quotes it round.
        const bool quoteRound = chatMessage->setQuoteCircle(look.quoteCircle, look.quoteCirclePath);
        // KHANDAQ (B1): what the message it quotes says now.
        const bool quoteWords = chatMessage->setQuoteWords(look.quoteWords);
        chatMessage->setQuoteNameInInk(look.namesInInk);
        return markChanged || timeChanged || authorChanged || bodyChanged || quoteChanged
               || quoteNameChanged || quoteRound || quoteWords;
    }
    chatLine =
        createMessage(look, displayName, chatLogMessage, documentCache, smileyPack, settings, style);
    return false;
}

/**
 * @return Chat message message type (info/warning) for the given system message
 * @param[in] systemMessage
 */
ChatMessage::SystemMessageType getChatMessageType(const SystemMessage& systemMessage)
{
    switch (systemMessage.messageType)
    {
    case SystemMessageType::fileSendFailed:
    case SystemMessageType::messageSendFailed:
    case SystemMessageType::unexpectedCallEnd:
        return ChatMessage::ERROR;
    case SystemMessageType::userJoinedGroup:
    case SystemMessageType::userLeftGroup:
    case SystemMessageType::peerNameChanged:
    case SystemMessageType::peerStateChange:
    case SystemMessageType::titleChanged:
    case SystemMessageType::cleared:
    case SystemMessageType::outgoingCall:
    case SystemMessageType::incomingCall:
    case SystemMessageType::callEnd:
    case SystemMessageType::selfJoinedGroup:
    case SystemMessageType::selfLeftGroup:
    case SystemMessageType::autoDeleteChanged:
    case SystemMessageType::memberListChanged:
        return ChatMessage::INFO;
    }

    return ChatMessage::INFO;
}

ChatLogIdx firstItemAfterDate(QDate date, const IChatLog& chatLog)
{
    auto idxs = chatLog.getDateIdxs(date, 1);
    if (idxs.size()) {
        return idxs[0].idx;
    } else {
        return chatLog.getNextIdx();
    }
}

/**
 * @brief Applies a function for each line in between first and last in storage.
 *
 * @note Undefined behavior if first appears after last
 * @note If first or last is not seen in storage it is assumed that they point
 * to elements past the edge of our rendered storage. We will iterate from the
 * beginning or to the end in these cases
 */
template <typename Fn>
void forEachLineIn(ChatLine::Ptr first, ChatLine::Ptr last, ChatLineStorage& storage, Fn f)
{
    auto startIt = storage.find(first);

    if (startIt == storage.end()) {
        startIt = storage.begin();
    }

    auto endIt = storage.find(last);
    if (endIt != storage.end()) {
        endIt++;
    }

    for (auto it = startIt; it != endIt; ++it) {
        f(*it);
    }
}

/** A text or a file of ours, under either of our keys; groupSelf may be empty. */
bool isOwnEntry(const ChatLogItem& item, const ToxPk& self, const ToxPk& groupSelf)
{
    const ToxPk& sender = item.getSender();
    return item.getContentType() != ChatLogItem::ContentType::systemMessage
           && (sender == self || (!groupSelf.isEmpty() && sender == groupSelf));
}

/**
 * KHANDAQ (beta ideas 2026-11-20): an entry of the kinds a conversation counts as unread while it
 * is not in front (Widget::newFriendMessageAlert, Widget::newGroupMessageAlert): a text or a file
 * of someone else, or a call of theirs.
 */
bool countsAsUnread(const ChatLogItem& item, const ToxPk& self, const ToxPk& groupSelf)
{
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
    case ChatLogItem::ContentType::fileTransfer:
        return !isOwnEntry(item, self, groupSelf);
    case ChatLogItem::ContentType::systemMessage: {
        Air::CallEntry call;
        return Air::callEntryOf(item.getContentAsSystemMessage(), &call)
               && (call.outcome == Air::CallOutcome::Missed
                   || call.outcome == Air::CallOutcome::Incoming);
    }
    }
    return false;
}

/** How many entries the history reads at once while firstUnreadIdx goes back. */
constexpr size_t unreadReadAhead = 100;

/**
 * KHANDAQ (29.11.2026, review): whether place (IChatLog::entriesDated) is where the entry at idx
 * stands. One the log does not hold is counted for only when idx is not held either, which the
 * reply of a line the transcript draws never is.
 */
bool placeIs(const IChatLog& log, const IChatLog::DatedPlace& place, ChatLogIdx idx)
{
    if (place.row < 0) {
        return place.idx == idx;
    }
    return idx < place.idx && log.idxOf(place) == idx;
}

/**
 * KHANDAQ (MED-29): how far from the time of its row the gallery looks for the entry of a file:
 * the entry stands at that time, and its id tells it from every other.
 */
constexpr qint64 fileEntryWindowMs = 60 * 1000;

/** KHANDAQ (29.11.2026, owner item 2): every entry IChatLog::entriesDated finds. */
bool anyEntry(const ChatLogItem& item)
{
    std::ignore = item;
    return true;
}

/** KHANDAQ (01.12.2026, inbox #109): an entry the head of a reply may name. */
struct DatedEntry
{
    IChatLog::DatedPlace place;
    Air::ReplyRow row;
    /** Its part of an album, and what tells the caption of a photo. */
    Air::Album::Row part;
    /** A photo or a video, by its name. */
    bool pictured;
    /** A text as it came. */
    QString raw;
    /** KHANDAQ (02.12.2026, inbox #115): whose it is, and whether the group was told it. */
    ToxPk sender;
    QString displayName;
    bool confirmed;
    bool toAll;
    /** The name of a file, and whether it is an item of an album. */
    QString fileName;
    bool ofAlbum;
    /** KHANDAQ (B1): the tag of an item of an album, what it holds and whether it has a caption. */
    Air::Album::Tag albumTag;
    /**
     * KHANDAQ (task 26): a video message (Air::VideoMessage::kindOf), and where its file is once it
     * is here; empty before.
     */
    bool circle;
    QString circlePath;
    /**
     * KHANDAQ (MED-29): the id of a file, and of an item of an album the words of the album's
     * caption as they came (ChatWidget::albumCaptionOf).
     */
    QByteArray fileId;
    QString captionRaw;
};

/** KHANDAQ (01.12.2026, inbox #109): whether the words of raw stand under no quote or forward. */
bool saysItsOwnWords(const QString& raw)
{
    return !Air::readMessageText(raw).reply
           && Air::forwardHeaders(AirStrings::transcriptWords(raw)).bodyStart == 0;
}

/**
 * KHANDAQ (01.12.2026, inbox #109): the entries dated from fromMs to toMs that keep takes, in the
 * order the transcript of kind shows them. A photo or a video says the words of the caption that
 * stands under it there (ChatWidget::isCaptionOf), and an item of an album those of the album's.
 */
std::vector<DatedEntry> entriesSaying(const IChatLog& log, ChatWidget::Kind kind, qint64 fromMs,
                                      qint64 toMs, const IChatLog::EntryFilter& keep,
                                      const ToxPk& self, const ToxPk& groupSelf)
{
    const bool person = kind == ChatWidget::Kind::Person;
    std::vector<DatedEntry> entries;
    log.entriesDated(fromMs, toMs, keep,
                     [&](const IChatLog::DatedPlace& place, const ChatLogItem& item) {
                         const bool forOne = place.row < 0
                                                 ? !log.privateEntry(place.idx).isNull()
                                                 : place.forOne;
                         DatedEntry entry{place,
                                          ChatWidget::replyRowOf(item, self, groupSelf),
                                          Air::Album::Row(),
                                          false,
                                          QString(),
                                          item.getSender(),
                                          item.getDisplayName(),
                                          !item.isAuthorUnconfirmed(),
                                          !forOne,
                                          QString(),
                                          false,
                                          Air::Album::Tag(),
                                          false,
                                          QString(),
                                          QByteArray(),
                                          QString()};
                         if (ChatAlbums::rowOf(item, forOne, person, -1, &entry.part)) {
                             if (entry.part.file) {
                                 const ToxFile& file = item.getContentAsFile().file;
                                 entry.fileId = file.resumeFileId;
                                 entry.fileName = file.fileName;
                                 entry.pictured = Air::Album::isMedia(file.fileName);
                                 entry.ofAlbum = Air::Album::readTag(
                                     file.resumeFileId, Air::Album::Where::File, &entry.albumTag);
                                 // KHANDAQ (task 26): a reply to it quotes it round.
                                 entry.circle =
                                     Air::VideoMessage::kindOf(
                                         file.fileName,
                                         static_cast<qint64>(file.progress.getFileSize()),
                                         file.resumeFileId)
                                         .isCircle()
                                     && AirVideoFrame::canRead();
                                 const bool here = file.status == ToxFile::FINISHED
                                                   || file.direction == ToxFile::SENDING;
                                 entry.circlePath =
                                     entry.circle && here ? file.filePath : QString();
                             } else {
                                 entry.raw = item.getContentAsMessage().message.content;
                             }
                         }
                         entries.push_back(entry);
                     });
    if (kind == ChatWidget::Kind::Group) {
        // As DisplayOrder stands them: by their time, then by their index.
        std::stable_sort(entries.begin(), entries.end(),
                         [](const DatedEntry& a, const DatedEntry& b) {
                             return a.part.timeMs < b.part.timeMs;
                         });
    }

    QVector<Air::Album::Row> parts;
    for (DatedEntry& entry : entries) {
        entry.part.n = parts.size();
        parts.append(entry.part);
    }
    std::vector<bool> inAlbum(entries.size(), false);
    const Air::Album::Assembly albums = Air::Album::assemble(person, 0, parts);
    for (const Air::Album::Grid& grid : albums.grids) {
        QVector<qint64> files = grid.items;
        files += grid.copies;
        for (const qint64 file : files) {
            if (file < 0) {
                continue;
            }
            inAlbum[static_cast<size_t>(file)] = true;
            if (grid.caption >= 0) {
                entries[static_cast<size_t>(file)].captionRaw =
                    entries[static_cast<size_t>(grid.caption)].raw;
                entries[static_cast<size_t>(file)].row.words =
                    entries[static_cast<size_t>(grid.caption)].row.words;
                // KHANDAQ (B1): and whether they were edited.
                entries[static_cast<size_t>(file)].row.wordsEdited =
                    entries[static_cast<size_t>(grid.caption)].row.wordsEdited;
            }
        }
        if (grid.caption >= 0) {
            inAlbum[static_cast<size_t>(grid.caption)] = true;
        }
    }
    for (size_t i = 0; i + 1 < entries.size(); ++i) {
        DatedEntry& photo = entries[i];
        const DatedEntry& text = entries[i + 1];
        const qint64 apart = text.part.timeMs - photo.part.timeMs;
        if (photo.pictured && text.part.plain && text.part.author == photo.part.author && apart >= 0
            && apart <= Air::captionWindowMs && !inAlbum[i] && !inAlbum[i + 1]
            && saysItsOwnWords(text.raw)) {
            photo.row.words = text.row.words;
            photo.row.wordsEdited = text.row.wordsEdited;
        }
    }
    return entries;
}

/**
 * KHANDAQ (29.11.2026, owner): the round button over the foot of the transcript after a click on a
 * quote (ChatWidget::goBack): a chevron on the raised ground, as the iOS button to the latest
 * messages (AirJumpButton). Its name is what a screen reader says, and its tooltip.
 */
class TrailButton : public QAbstractButton
{
public:
    explicit TrailButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::TabFocus);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        return QSize(AirTokens::Size::control, AirTokens::Size::control);
    }

protected:
    void paintEvent(QPaintEvent* event) override
    {
        std::ignore = event;
        using AirTokens::Color;
        const AirStyle& air = AirStyle::instance();
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box = rect();
        const qreal radius = box.height() / 2;
        const Color ground = isDown() ? Color::Selected : hovered ? Color::Sunken : Color::Raised;
        AirPaint::box(painter, box, radius, air.color(ground), air.color(Color::Line));
        const QColor ink = air.color(hovered || isDown() ? Color::Ink : Color::Ink2);
        const int side = AirTokens::Size::icon;
        const QPixmap chevron =
            air.icon(QStringLiteral("chevron-down"), ink, side, devicePixelRatioF());
        painter.drawPixmap(QPointF(box.center().x() - side / 2.0, box.center().y() - side / 2.0),
                           chevron);
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, radius);
        }
        // KHANDAQ (inbox #123): the new messages below, as a row draws its unread count, over the
        // top end corner (DESIGN-resume-position.md section 6).
        const int count = property("newBelow").toInt();
        if (count <= 0) {
            return;
        }
        QFont strong = air.font(AirTokens::TextRole::Caption);
        strong.setWeight(QFont::DemiBold);
        const QString digits = AirPaint::countText(count);
        const int height = AirTokens::Size::badge;
        const int width = std::max(height, QFontMetrics(strong).horizontalAdvance(digits)
                                               + 2 * AirTokens::Space::s6);
        const QRectF badge(isRightToLeft() ? 0 : rect().width() - width, 0, width, height);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air.color(Color::Ink));
        painter.drawRoundedRect(badge, height / 2.0, height / 2.0);
        painter.setFont(strong);
        painter.setPen(air.color(Color::OnInk));
        painter.drawText(badge, Qt::AlignCenter, digits);
    }

    void enterEvent(QEvent* event) override
    {
        hovered = true;
        update();
        QAbstractButton::enterEvent(event);
    }

    void leaveEvent(QEvent* event) override
    {
        hovered = false;
        update();
        QAbstractButton::leaveEvent(event);
    }

private:
    bool hovered = false;
};

} // namespace

constexpr size_t ChatWidget::unreadLookBack;
constexpr int ChatWidget::unreadSlackSecs;
constexpr int ChatWidget::lightMs;


ChatWidget::ChatWidget(IChatLog& chatLog_, const Core& core_, DocumentCache& documentCache_,
                       SmileyPack& smileyPack_, Settings& settings_, Style& style_,
                       IMessageBoxManager& messageBoxManager_, QWidget* parent, Kind kind)
    : QGraphicsView(parent)
    , selectionRectColor{style_.getColor(Style::ColorPalette::SelectText)}
    , chatLog(chatLog_)
    , core(core_)
    , chatLineStorage(new ChatLineStorage(kind == Kind::Group))
    , displayOrder(new DisplayOrder(chatLog_, kind == Kind::Group))
    , documentCache(documentCache_)
    , smileyPack{smileyPack_}
    , settings(settings_)
    , style{style_}
    , messageBoxManager{messageBoxManager_}
{
    personChat = kind == Kind::Person;
    groupChat = kind == Kind::Group;
    notesChat = kind == Kind::Notes;
    // Every entry an element of its own for a screen reader, with what the phones say for it.
    AirAccessible::install();

    // Create the scene
    busyScene = new QGraphicsScene(this);
    scene = new QGraphicsScene(this);
    scene->setItemIndexMethod(QGraphicsScene::BspTreeIndex);
    setScene(scene);

    busyNotification = ChatMessage::createBusyNotification(documentCache, settings, style);
    busyNotification->addToScene(busyScene);
    busyNotification->visibilityChanged(true);

    // Cfg.
    setInteractive(true);
    setAcceptDrops(false);
    setAlignment(Qt::AlignTop | Qt::AlignLeft);
    setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    setDragMode(QGraphicsView::NoDrag);
    setViewportUpdateMode(MinimalViewportUpdate);
    setContextMenuPolicy(Qt::CustomContextMenu);
    setBackgroundBrush(AirStyle::instance().color(AirTokens::Color::ChatGround));

    // The selection rect for multi-line selection
    selGraphItem = scene->addRect(0, 0, 0, 0, selectionRectColor.darker(120), selectionRectColor);
    selGraphItem->setZValue(-1.0); // behind all other items

    // copy action (ie. Ctrl+C)
    copyAction = new QAction(this);
    copyAction->setIcon(QIcon::fromTheme("edit-copy"));
    copyAction->setShortcut(QKeySequence::Copy);
    copyAction->setEnabled(false);
    connect(copyAction, &QAction::triggered, this, [this]() { copySelectedText(); });
    addAction(copyAction);

    // Ctrl+Insert shortcut
    QShortcut* copyCtrlInsShortcut = new QShortcut(QKeySequence(Qt::CTRL + Qt::Key_Insert), this);
    connect(copyCtrlInsShortcut, &QShortcut::activated, this, [this]() { copySelectedText(); });

    // select all action (ie. Ctrl+A)
    selectAllAction = new QAction(this);
    selectAllAction->setIcon(QIcon::fromTheme("edit-select-all"));
    selectAllAction->setShortcut(QKeySequence::SelectAll);
    connect(selectAllAction, &QAction::triggered, this, [this]() { selectAll(); });
    addAction(selectAllAction);

    // This timer is used to scroll the view while the user is
    // moving the mouse past the top/bottom edge of the widget while selecting.
    selectionTimer = new QTimer(this);
    selectionTimer->setInterval(1000 / 30);
    selectionTimer->setSingleShot(false);
    connect(selectionTimer, &QTimer::timeout, this, &ChatWidget::onSelectionTimerTimeout);

    // Background worker
    // Updates the layout of all chat-lines after a resize
    workerTimer = new QTimer(this);
    workerTimer->setSingleShot(false);
    workerTimer->setInterval(5);
    connect(workerTimer, &QTimer::timeout, this, &ChatWidget::onWorkerTimeout);

    // A file entry that grows or shrinks moves the lines after it, once per turn of the loop.
    resizedLater = new QTimer(this);
    resizedLater->setSingleShot(true);
    resizedLater->setInterval(0);
    connect(resizedLater, &QTimer::timeout, this, &ChatWidget::layoutResizedLines);
    // KHANDAQ (task 26): which circle autoplays, chosen once things have settled.
    circleChoice = new QTimer(this);
    circleChoice->setSingleShot(true);
    circleChoice->setInterval(0);
    connect(circleChoice, &QTimer::timeout, this, &ChatWidget::chooseCircleAutoplay);
    // One that played with sound and stopped gives the autoplay back; so does less motion asked for.
    connect(&AirCirclePlayer::instance(), &AirCirclePlayer::modeChanged, circleChoice,
            QOverload<>::of(&QTimer::start));
    connect(&AirStyle::instance(), &AirStyle::changed, circleChoice, QOverload<>::of(&QTimer::start));

    // KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles one after another. The players
    // tell of starts, pauses, stops and ends; this conversation finds the next one in its log.
    chainWait = new QTimer(this);
    chainWait->setSingleShot(true);
    chainWait->setInterval(static_cast<int>(Air::PlayNext::waitMs));
    connect(chainWait, &QTimer::timeout, this, &ChatWidget::endChainWait);
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    connect(&voices, &AirVoicePlayer::changed, this, [this](const QString& path) {
        followPlayer(path, AirVoicePlayer::instance().isPlaying(path));
    });
    connect(&voices, &AirVoicePlayer::playedToEnd, this, &ChatWidget::playedToEnd);
    connect(&voices, &AirVoicePlayer::stopped, this, &ChatWidget::cutChain);
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    connect(&circles, &AirCirclePlayer::modeChanged, this, [this](const QString& path) {
        followPlayer(path, AirCirclePlayer::instance().mode(path) == AirCirclePlayer::Mode::Sound);
    });
    connect(&circles, &AirCirclePlayer::playedToEnd, this,
            [this](const QString& path) { playedToEnd(path, -1); });
    // A hand on the bar stops the log's move to the next one.
    connect(verticalScrollBar(), &QScrollBar::sliderPressed, this, [this] {
        if (chainScroll) {
            chainScroll->stop();
        }
    });

    // KHANDAQ (30.11.2026): an album still moving is drawn for what is here once it turns quiet.
    albums.reset(new ChatAlbums(chatLog, personChat));
    // KHANDAQ (15.12.2026, inbox #171): and the lines of the forwarded files among them.
    fileLines.reset(new ChatFileLines(chatLog, personChat));
    albumsQuiet = new QTimer(this);
    albumsQuiet->setSingleShot(true);
    connect(albumsQuiet, &QTimer::timeout, this, [this] { refreshAlbums({}); });

    // This timer is used to detect multiple clicks
    multiClickTimer = new QTimer(this);
    multiClickTimer->setSingleShot(true);
    multiClickTimer->setInterval(QApplication::doubleClickInterval());
    connect(multiClickTimer, &QTimer::timeout, this, &ChatWidget::onMultiClickTimeout);

    // selection
    connect(this, &ChatWidget::selectionChanged, this, [this]() {
        copyAction->setEnabled(hasTextToBeCopied());
        copySelectedText(true);
    });

    connect(&style, &Style::themeReload, this, &ChatWidget::reloadTheme);
    // KHANDAQ (01.12.2026, #102): the log stands on the ground of a conversation (chat-ground, the
    // ground a theme or Your colours set; task 16). KHANDAQ (task 16, stage 3): and on the
    // wallpaper of every chat over it.
    connect(&AirStyle::instance(), &AirStyle::changed, this, &ChatWidget::followWallpaper);
    connect(&settings, &Settings::chatWallpaperChanged, this, &ChatWidget::followWallpaper);

    // KHANDAQ (29.11.2026, owner): the round button that goes back from the message a quote led
    // to, over the foot of the view (goBack). It stands in the viewport, so a screen reader finds
    // it after the lines there; the lines move under it (scrollContentsBy).
    trailButton = new TrailButton(viewport());
    trailButton->setObjectName(QStringLiteral("replyTrail"));
    trailButton->hide();
    connect(trailButton, &QAbstractButton::clicked, this, &ChatWidget::goBack);

    reloadTheme();
    retranslateUi();
    Translator::registerHandler(std::bind(&ChatWidget::retranslateUi, this), this);

    connect(this, &ChatWidget::renderFinished, this, &ChatWidget::onRenderFinished);
    seenEnd = chatLog_.getNextIdx();
    connect(&chatLog_, &IChatLog::itemUpdated, this, &ChatWidget::onMessageUpdated);
    connect(&chatLog_, &IChatLog::targetDeleted, this, &ChatWidget::onTargetDeleted);
    // KHANDAQ (GRP-09, 10.12.2026): a member hidden or shown again: every line drawn is drawn
    // anew, theirs folded or back in its place, the reactions with them.
    connect(&chatLog_, &IChatLog::shownChanged, this, &ChatWidget::refreshNamedParts);
    // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md): the search of the conversation, through the whole
    // of it, a message a step, as the transcript stands them; it looks again as entries come,
    // change or go while it is open.
    searchStepper = new ChatSearchStepper(chatLog_, kind == Kind::Group, this);
    connect(&chatLog_, &IChatLog::itemUpdated, searchStepper, &ChatSearchStepper::entryChanged);
    connect(&chatLog_, &IChatLog::shownChanged, searchStepper, &ChatSearchStepper::entriesChanged);
    connect(&chatLog_, &IChatLog::cleared, searchStepper, &ChatSearchStepper::entriesChanged);
    connect(&chatLog_, &IChatLog::targetDeleted, searchStepper, &ChatSearchStepper::entriesChanged);
    connect(searchStepper, &ChatSearchStepper::bringUp, this, &ChatWidget::bringUpFound);
    connect(searchStepper, &ChatSearchStepper::shownQueryChanged, this,
            &ChatWidget::markSearchPlacesOfAll);
    connect(searchStepper, &ChatSearchStepper::stepsChanged, this, [this] {
        // With one of the desktop's own options on, the bar says what its own search found.
        if (searchStepper->isOn()) {
            emit searchStepsChanged();
        }
    });
    connect(verticalScrollBar(), &QScrollBar::valueChanged, this, &ChatWidget::onScrollValueChanged);
    // KHANDAQ (beta ideas 2026-11-20): a scroll of the person's own (the wheel, the keys, the bar)
    // ends the rest on "Unread messages". KHANDAQ (29.11.2026, owner): one to the end of the chat
    // ends the way back from a quote; the bar stands where it goes, its value follows.
    connect(verticalScrollBar(), &QScrollBar::actionTriggered, this, [this]() {
        restsOnUnread = false;
        noteTouch();
        if (trailOpen && atTheEnd(verticalScrollBar()->sliderPosition())) {
            closeTrail();
        }
    });
    // KHANDAQ (01.12.2026, inbox #104): the bar held, before it moves.
    connect(verticalScrollBar(), &QScrollBar::sliderPressed, this, &ChatWidget::noteTouch);
    // Back at the end by anything else, with no reply to go back to, the way back is done; lines
    // drawn again move the view on its way to where it goes, and do not count. KHANDAQ (inbox
    // #123): the button down shows above the end and goes at it, the way back open or not.
    connect(verticalScrollBar(), &QScrollBar::valueChanged, this, [this]() {
        if (renderCompletionFns.empty()) {
            updateTrailButton();
        }
    });

    // KHANDAQ (30.11.2026, inbox #72): the last 100 places of the transcript (DisplayOrder).
    const DisplayPos end = displayOrder->end();
    renderMessages(displayOrder->clampedAdd(end, -100), end);

    followExposure(QGuiApplication::platformName() == QLatin1String("cocoa"));
}

ChatWidget::~ChatWidget()
{
    Translator::unregister(this);

    // Remove chatlines from scene
    for (ChatLine::Ptr l : *chatLineStorage)
        l->removeFromScene();

    if (busyNotification)
        busyNotification->removeFromScene();

    if (typingNotification)
        typingNotification->removeFromScene();

    if (unreadMark)
        unreadMark->removeFromScene();
}

void ChatWidget::clearSelection()
{
    if (selectionMode == SelectionMode::None)
        return;

    forEachLineIn(selFirstRow, selLastRow, *chatLineStorage, [&] (ChatLine::Ptr& line) {
        line->selectionCleared();
    });

    selFirstRow.reset();
    selLastRow.reset();
    selClickedCol = -1;
    selClickedRow.reset();

    selectionMode = SelectionMode::None;
    emit selectionChanged();

    updateMultiSelectionRect();
}

QRect ChatWidget::getVisibleRect() const
{
    return mapToScene(viewport()->rect()).boundingRect().toRect();
}

void ChatWidget::updateSceneRect()
{
    setSceneRect(calculateSceneRect());
}

void ChatWidget::layout(int start, int end, qreal width)
{
    if (chatLineStorage->empty())
        return;

    qreal h = 0.0;
    // KHANDAQ (01.12.2026, #102): the last line shown before the one placed: the gap over a line
    // is between the two.
    const ChatLine* shownBefore = nullptr;

    // Line at start-1 is considered to have the correct position. All following lines are
    // positioned in respect to this line. A collapsed line takes no room, not even a gap.
    if (start - 1 >= 0 && start - 1 < static_cast<int>(chatLineStorage->size())) {
        h = (*chatLineStorage)[start - 1]->sceneBoundingRect().bottom();
        for (int i = start - 1; i >= 0 && !shownBefore; --i) {
            const ChatLine* const line = (*chatLineStorage)[i].get();
            shownBefore = line->isCollapsed() ? nullptr : line;
        }
    }

    start = clamp<int>(start, 0, chatLineStorage->size());
    end = clamp<int>(end + 1, 0, chatLineStorage->size());

    const qreal messageScale =
        AirBubble::scaleOf(ChatMessage::bodyFont(settings),
                           AirStyle::instance().font(AirTokens::TextRole::Body));
    const auto place = [&](ChatLine* line) {
        if (!line->isCollapsed()) {
            line->followPhoto(shownBefore);
            h += shownBefore ? line->gapUnder(*shownBefore) : 0.0;
        }
        line->setMessageScale(messageScale);
        line->layout(width, QPointF(0.0, h));
        if (!line->isCollapsed()) {
            h = line->sceneBoundingRect().bottom();
            shownBefore = line;
        }
    };

    // KHANDAQ (beta ideas 2026-11-20): "Unread messages" takes its room over its entry.
    const ChatLine* const unreadEntry = unreadEntryLine();
    for (int i = start; i < end; ++i) {
        ChatLine* const line = (*chatLineStorage)[i].get();
        if (line == unreadEntry) {
            place(unreadMark.get());
        }
        place(line);
    }
}

void ChatWidget::mousePressEvent(QMouseEvent* ev)
{
    QGraphicsView::mousePressEvent(ev);
    noteTouch();

    if (ev->button() == Qt::LeftButton) {
        clickPos = ev->pos();
        clearSelection();
        authorPressed = authorNameAt(mapToScene(ev->pos()), pressedAuthor);
        pressedMention = mentionAt(mapToScene(ev->pos()));
        ChatLine::Ptr systemLine;
        pressedSystemName = -1;
        pressedSystemLine.reset();
        if (systemNameAt(mapToScene(ev->pos()), &systemLine, &pressedSystemName)) {
            pressedSystemLine = systemLine;
        }
        quotePressed = quoteAt(mapToScene(ev->pos()), pressedQuote);
        pressedMore = readMoreAt(mapToScene(ev->pos()));
        // KHANDAQ (voice knob, 29.11.2026): the knob of a voice note took the press. That is no
        // click of the transcript, nor one of a double or a triple click, and its drag selects
        // nothing (mouseMoveEvent).
        const auto* const proxy =
            qobject_cast<ChatLineContentProxy*>(getContentFromPos(mapToScene(ev->pos())));
        const auto* const file =
            proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
        knobPressed = file != nullptr && file->holdsPointer();
        if (knobPressed) {
            clickCount = 0;
            return;
        }
    } else {
        // KHANDAQ (0.2.58): only left clicks add up to a double or a triple click. A right click
        // opens the chat menu, which takes the release, so the multi-click timer never restarted
        // and every third right click (Reply among them) selected the text under the pointer.
        clickCount = 0;
        lastClickButton = ev->button();
        return;
    }

    if (lastClickButton == ev->button()) {
        // Counts only single clicks and first click of doule click
        clickCount++;
    }
    else {
        clickCount = 1; // restarting counter
        lastClickButton = ev->button();
    }
    lastClickPos = ev->pos();

    // Triggers on odd click counts
    handleMultiClickEvent();
}

void ChatWidget::mouseReleaseEvent(QMouseEvent* ev)
{
    QGraphicsView::mouseReleaseEvent(ev);

    setSelectionScroll(AutoScrollDirection::NoDirection);

    multiClickTimer->start();

    // KHANDAQ (parity 28.11.2026): a press and a release on the words of the same Read more show
    // the whole text, once this event is done: the whole words replace the text of the entry.
    if (ev->button() == Qt::LeftButton && !pressedMore.expired()) {
        const ChatLine::Ptr line = pressedMore.lock();
        pressedMore.reset();
        if (selectionMode == SelectionMode::None && readMoreAt(mapToScene(ev->pos())) == line) {
            const std::weak_ptr<ChatLine> weak = line;
            QTimer::singleShot(0, this, [this, weak] {
                if (const ChatLine::Ptr shown = weak.lock()) {
                    showWholeText(shown);
                }
            });
            return;
        }
    }

    // KHANDAQ (26.11.2026): so does a press and a release on the same mention, under the pointer.
    if (ev->button() == Qt::LeftButton && !pressedMention.isEmpty()) {
        const QString key = pressedMention;
        pressedMention.clear();
        if (selectionMode == SelectionMode::None && mentionAt(mapToScene(ev->pos())) == key) {
            const QPoint at = viewport()->mapToGlobal(ev->pos());
            QTimer::singleShot(0, this, [this, key, at] { emit mentionClicked(key, at); });
            return;
        }
    }

    // KHANDAQ (30.11.2026, owner task 9): so does a press and a release on the same name in a
    // system row: the member's menu, as from their name over a message.
    if (ev->button() == Qt::LeftButton && !pressedSystemLine.expired()) {
        const ChatLine::Ptr line = pressedSystemLine.lock();
        const int index = pressedSystemName;
        pressedSystemLine.reset();
        pressedSystemName = -1;
        ChatLine::Ptr released;
        int at = -1;
        if (selectionMode == SelectionMode::None
            && systemNameAt(mapToScene(ev->pos()), &released, &at) && released == line
            && at == index && openSystemName(line, index)) {
            return;
        }
    }

    // KHANDAQ (28.11.2026, owner item 2): so does a press and a release on the same quote: it goes
    // to the message it quotes, once this event is done. A drag that selects goes nowhere.
    if (ev->button() == Qt::LeftButton && quotePressed) {
        quotePressed = false;
        ChatLogIdx quoted{0};
        if (selectionMode == SelectionMode::None && quoteAt(mapToScene(ev->pos()), quoted)
            && quoted == pressedQuote) {
            QTimer::singleShot(0, this, [this, quoted] { followQuote(quoted); });
            return;
        }
    }

    // KHANDAQ (0.2.58): a press and a release on the same author's name, with no selection made
    // between them, opens the member's menu under the name. It opens once this event is done: the
    // menu runs a loop of its own.
    if (ev->button() != Qt::LeftButton || !authorPressed) {
        return;
    }
    authorPressed = false;
    ChatLogIdx idx{0};
    QRectF name;
    if (selectionMode != SelectionMode::None || !authorNameAt(mapToScene(ev->pos()), idx, &name)
        || idx != pressedAuthor) {
        return;
    }
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const QPoint anchor =
        viewport()->mapToGlobal(mapFromScene(rightToLeft ? name.bottomRight() : name.bottomLeft()));
    QTimer::singleShot(0, this, [this, idx, anchor] { emit authorClicked(idx, anchor); });
}

void ChatWidget::mouseMoveEvent(QMouseEvent* ev)
{
    QGraphicsView::mouseMoveEvent(ev);

    QPointF scenePos = mapToScene(ev->pos());

    if (!(ev->buttons() & Qt::LeftButton)) {
        // KHANDAQ (power, 01.12.2026): the button went up where the view heard nothing of it.
        setSelectionScroll(AutoScrollDirection::NoDirection);
    }

    if ((ev->buttons() & Qt::LeftButton) && !knobPressed) {
        // autoscroll
        if (ev->pos().y() < 0)
            setSelectionScroll(AutoScrollDirection::Up);
        else if (ev->pos().y() > height())
            setSelectionScroll(AutoScrollDirection::Down);
        else
            setSelectionScroll(AutoScrollDirection::NoDirection);

        // select
        if (selectionMode == SelectionMode::None
            && (clickPos - ev->pos()).manhattanLength() > QApplication::startDragDistance()) {
            QPointF sceneClickPos = mapToScene(clickPos.toPoint());
            ChatLine::Ptr line = findLineByPosY(scenePos.y());

            ChatLineContent* content = getContentFromPos(sceneClickPos);
            if (content) {
                selClickedRow = line;
                selClickedCol = content->getColumn();
                selFirstRow = line;
                selLastRow = line;

                content->selectionStarted(sceneClickPos);

                selectionMode = SelectionMode::Precise;

                // ungrab mouse grabber
                if (scene->mouseGrabberItem())
                    scene->mouseGrabberItem()->ungrabMouse();
            } else if (line.get()) {
                selClickedRow = line;
                selFirstRow = selClickedRow;
                selLastRow = selClickedRow;

                selectionMode = SelectionMode::Multi;
            }
        }

        if (selectionMode != SelectionMode::None) {
            ChatLineContent* content = getContentFromPos(scenePos);
            ChatLine::Ptr line = findLineByPosY(scenePos.y());

            // KHANDAQ (#102): a selection in the words of one entry follows the pointer beside them
            // and over the meta: the words do not take the whole column any more.
            if (selClickedCol >= 0 && line.get() && line == selClickedRow
                && (!content || content->getColumn() == 2
                    || qobject_cast<const AirMark*>(content))) {
                content = line->getContent(selClickedCol);
            }

            if (content) {
                int col = content->getColumn();

                if (line == selClickedRow && col == selClickedCol) {
                    selectionMode = SelectionMode::Precise;

                    content->selectionMouseMove(scenePos);
                    selGraphItem->hide();
                } else if (col != selClickedCol) {
                    selectionMode = SelectionMode::Multi;

                    line->selectionCleared();
                }
            } else if (line.get()) {
                if (line != selClickedRow) {
                    selectionMode = SelectionMode::Multi;
                    line->selectionCleared();
                }
            } else {
                return;
            }

            auto selClickedIt = chatLineStorage->find(selClickedRow);
            auto lineIt = chatLineStorage->find(line);
            if (lineIt > selClickedIt)
                selLastRow = line;

            if (lineIt <= selClickedIt)
                selFirstRow = line;

            updateMultiSelectionRect();
        }

        emit selectionChanged();
    }
}

// Much faster than QGraphicsScene::itemAt()!
ChatLineContent* ChatWidget::getContentFromPos(QPointF scenePos) const
{
    if (chatLineStorage->empty())
        return nullptr;

    auto itr =
        std::lower_bound(chatLineStorage->begin(), chatLineStorage->end(), scenePos.y(), ChatLine::lessThanBSRectBottom);

    // find content
    if (itr != chatLineStorage->end() && (*itr)->sceneBoundingRect().contains(scenePos))
        return (*itr)->getContent(scenePos);

    return nullptr;
}

bool ChatWidget::isOverSelection(QPointF scenePos) const
{
    if (selectionMode == SelectionMode::Precise) {
        ChatLineContent* content = getContentFromPos(scenePos);

        if (content)
            return content->isOverSelection(scenePos);
    } else if (selectionMode == SelectionMode::Multi) {
        if (selGraphItem->rect().contains(scenePos))
            return true;
    }

    return false;
}

qreal ChatWidget::useableWidth() const
{
    return width() - verticalScrollBar()->sizeHint().width() - margins.right() - margins.left();
}

void ChatWidget::insertChatlines(std::map<ChatLogIdx, ChatLine::Ptr> chatLines)
{
    insertChatlines(std::move(chatLines), false);
}

void ChatWidget::insertChatlines(std::map<ChatLogIdx, ChatLine::Ptr> chatLines, bool keepView)
{
    if (chatLines.empty())
        return;

    // KHANDAQ (30.11.2026, inbox #72): at the end by where the lines stand, not by their indexes: a
    // row a member of a group relays comes last and stands among the lines drawn, at its time.
    bool allLinesAtEnd = true;
    for (auto const& chatLine : chatLines) {
        const QDateTime time = chatLog.at(chatLine.first).getTimestamp();
        if (!chatLineStorage->standsLast(chatLine.first, time)) {
            allLinesAtEnd = false;
            break;
        }
    }
    auto startLineSize = chatLineStorage->size();
    // What the view shows, to keep it where it is (keepView): the line at its top, where it stood
    // and where the bar was.
    const bool stickToBtm = stickToBottom();
    const int valueBefore = verticalScrollBar()->value();
    const ChatLine::Ptr anchorLine = findLineByPosY(mapToScene(0, 0).y());
    const qreal anchorTopBefore = anchorLine ? anchorLine->sceneBoundingRect().top() : 0.0;
    std::vector<ChatLine::Ptr> added;

    QGraphicsScene::ItemIndexMethod oldIndexMeth = scene->itemIndexMethod();
    scene->setItemIndexMethod(QGraphicsScene::NoIndex);

    for (auto const& chatLine : chatLines) {
        auto idx = chatLine.first;
        auto const& l = chatLine.second;

        chatLineStorage->insertChatMessage(idx, chatLog.at(idx).getTimestamp(), l);
        added.push_back(l);

#if (QT_VERSION >= QT_VERSION_CHECK(5, 15, 0))
        auto date = chatLog.at(idx).getTimestamp().date().startOfDay();
#else
        auto date = QDateTime(chatLog.at(idx).getTimestamp().date());
#endif

        if (!chatLineStorage->contains(date)) {
            // If there is no dateline for the given date we need to insert it
            // above the line we'd like to insert.
            auto dateLine = createDateMessage(date, documentCache, settings, style);
            chatLineStorage->insertDateLine(date, dateLine);
            dateLine->addToScene(scene);
            dateLine->visibilityChanged(false);
            added.push_back(dateLine);
        }

        l->addToScene(scene);

        // Optimization copied from previous implementation of upwards
        // rendering. This will be changed when we call updateVisibility
        // later
        l->visibilityChanged(false);
    }

    scene->setItemIndexMethod(oldIndexMeth);

    // New lines may also open a day whose mark was folded, or close a run of one author.
    const size_t firstMoved = applyEntryFlags();
    if (firstMoved < startLineSize) {
        startLineSize = firstMoved;
    }

    // If all insertions are at the bottom we can get away with only rendering
    // the updated lines, otherwise we need to go through the resize workflow to
    // re-layout everything asynchronously.
    //
    // NOTE: This can make flow from the callers a little frustrating as you
    // have to rely on the onRenderFinished callback to continue doing any work,
    // even if all rendering is done synchronously
    if (allLinesAtEnd) {
        // partial refresh
        layout(startLineSize, chatLineStorage->size(), useableWidth());
        updateSceneRect();

        if (stickToBtm)
            scrollToBottom();

        checkVisibility();
        updateTypingNotification();
        updateMultiSelectionRect();

        emit renderFinished();
    } else if (keepView && !workerTimer->isActive()) {
        // KHANDAQ (30.11.2026, inbox #72): an entry the log just told of that stands among the
        // lines drawn: laid out from where it stands on, at once; the view keeps what it showed
        // where it was, the foot stays at the foot, and a view that rests on "Unread messages"
        // stays on it.
        for (const ChatLine::Ptr& line : added) {
            const auto found = chatLineStorage->find(line);
            const auto linePos = std::distance(chatLineStorage->begin(), found);
            startLineSize = std::min(startLineSize, static_cast<size_t>(linePos));
        }
        layout(static_cast<int>(startLineSize), static_cast<int>(chatLineStorage->size()),
               useableWidth());
        updateSceneRect();

        if (restsOnUnread) {
            restOnUnread();
        } else if (stickToBtm) {
            scrollToBottom();
        } else if (anchorLine) {
            verticalScrollBar()->setValue(
                valueBefore + qRound(anchorLine->sceneBoundingRect().top() - anchorTopBefore));
        }

        checkVisibility();
        updateTypingNotification();
        updateMultiSelectionRect();

        emit renderFinished();
    } else {
        startResizeWorker();
    }
}

bool ChatWidget::stickToBottom() const
{
    return verticalScrollBar()->value() == verticalScrollBar()->maximum();
}

void ChatWidget::scrollToBottom()
{
    restsOnUnread = false;
    updateSceneRect();
    verticalScrollBar()->setValue(verticalScrollBar()->maximum());
}

void ChatWidget::startResizeWorker()
{
    if (chatLineStorage->empty())
        return;

    // KHANDAQ (01.12.2026, #102): it lays out what stands in its place.
    endArrivals();

    // (re)start the worker
    if (!workerTimer->isActive()) {
        // these values must not be reevaluated while the worker is running
        workerStb = stickToBottom();

        if (!visibleLines.empty())
            workerAnchorLine = visibleLines.first();
    }

    // switch to busy scene displaying the busy notification if there is a lot
    // of text to be resized
    int txt = 0;
    for (ChatLine::Ptr line : *chatLineStorage) {
        if (txt > 500000)
            break;
        for (ChatLineContent* content : line->content)
            txt += content->getText().size();
    }
    if (txt > 500000)
        setScene(busyScene);

    workerLastIndex = 0;
    workerTimer->start();

    verticalScrollBar()->hide();
}

void ChatWidget::mouseDoubleClickEvent(QMouseEvent* ev)
{
    QPointF scenePos = mapToScene(ev->pos());
    // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.7): on the words, the time and the marks,
    // a large emoji or the bubble of a message that takes a reaction, the double-tap reaction in
    // place of a word chosen; the count starts again, so a third click chooses no paragraph. What
    // acts on a click kept it at the first one; a drag that chose words keeps them.
    if (ev->button() == Qt::LeftButton && selectionMode == SelectionMode::None && quickReaction) {
        ChatLogIdx idx{0};
        if (Air::QuickReaction::reacts(quickReactionPartAt(scenePos, &idx), true)
            && quickReaction(idx)) {
            clickCount = 0;
            lastClickButton = ev->button();
            return;
        }
    }
    ChatLineContent* content = getContentFromPos(scenePos);
    ChatLine::Ptr line = findLineByPosY(scenePos.y());

    if (content) {
        content->selectionDoubleClick(scenePos);
        selClickedCol = content->getColumn();
        selClickedRow = line;
        selFirstRow = line;
        selLastRow = line;
        selectionMode = SelectionMode::Precise;

        emit selectionChanged();
    }

    if (lastClickButton == ev->button()) {
        // Counts the second click of double click
        clickCount++;
    }
    else {
        clickCount = 1; // restarting counter
        lastClickButton = ev->button();
    }
    lastClickPos = ev->pos();

    // Triggers on even click counts
    handleMultiClickEvent();
}

QString ChatWidget::getSelectedText() const
{
    if (selectionMode == SelectionMode::Precise) {
        return selClickedRow->content[selClickedCol]->getSelectedText();
    } else if (selectionMode == SelectionMode::Multi) {
        // build a nicely formatted message
        QString out;

        forEachLineIn(selFirstRow, selLastRow, *chatLineStorage, [&](ChatLine::Ptr& line) {
            if (line->isCollapsed() || line->content[1]->getText().isEmpty())
                return;

            //: Copied text of several messages: in place of the time of one that has not gone yet
            QString timestamp = line->content[2]->getText().isEmpty() ? tr("in transit")
                                                                      : line->content[2]->getText();
            QString author = line->content[0]->getText();
            QString msg = line->content[1]->getText();

            out +=
                QString(out.isEmpty() ? QStringLiteral("[%2] %1: %3") : QStringLiteral("\n[%2] %1: %3")).arg(author, timestamp, msg);
        });

        return out;
    }

    return QString();
}

std::vector<ChatLine::Ptr> ChatWidget::spokenLines() const
{
    std::vector<ChatLine::Ptr> spoken;
    spoken.reserve(chatLineStorage->size() + 1);
    const ChatLine* const unreadEntry = unreadEntryLine();
    for (size_t i = 0; i < chatLineStorage->size(); ++i) {
        const ChatLine::Ptr& line = (*chatLineStorage)[i];
        // KHANDAQ (beta ideas 2026-11-20): "Unread messages" is said before its entry.
        if (line && line.get() == unreadEntry) {
            spoken.push_back(unreadMark);
        }
        if (line && !line->isCollapsed()) {
            spoken.push_back(line);
        }
    }
    return spoken;
}

QRect ChatWidget::viewportRectOf(const ChatLine& line) const
{
    return mapFromScene(line.sceneBoundingRect()).boundingRect();
}

bool ChatWidget::isEmpty() const
{
    return chatLineStorage->empty();
}

bool ChatWidget::hasTextToBeCopied() const
{
    return selectionMode != SelectionMode::None;
}

/**
 * @brief Finds the chat line object at a position on screen
 * @param pos Position on screen in global coordinates
 * @sa getContentFromPos()
 */
ChatLineContent* ChatWidget::getContentFromGlobalPos(QPoint pos) const
{
    return getContentFromPos(mapToScene(mapFromGlobal(pos)));
}

bool ChatWidget::entryAtGlobalPos(QPoint pos, ChatLogIdx& idx) const
{
    if (!chatLineStorage->hasIndexedMessage()) {
        return false;
    }
    const QPointF scenePos = mapToScene(mapFromGlobal(pos));
    const ChatLine::Ptr line = findLineByPosY(scenePos.y());
    if (!line || line->isCollapsed()) {
        return false;
    }
    const QRectF bounds = line->sceneBoundingRect();
    if (scenePos.y() < bounds.top() || scenePos.y() > bounds.bottom()) {
        return false;
    }
    const bool wholeRow = choosing || askedByKey;
    return (wholeRow || line->showsAt(scenePos)) && idxOfLine(line, idx);
}

bool ChatWidget::idxOfLine(const ChatLine::Ptr& line, ChatLogIdx& idx) const
{
    if (!line || !chatLineStorage->hasIndexedMessage()) {
        return false;
    }
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (chatLineStorage->contains(i) && (*chatLineStorage)[i] == line) {
            idx = i;
            return true;
        }
    }
    return false;
}

bool ChatWidget::selectedRange(ChatLogIdx& first, ChatLogIdx& last) const
{
    if (selectionMode != SelectionMode::Multi || !selFirstRow || !selLastRow) {
        return false;
    }
    if (!idxOfLine(selFirstRow, first) || !idxOfLine(selLastRow, last)) {
        return false;
    }
    // KHANDAQ (30.11.2026, inbox #72): the one whose line stands first, first.
    if (chatLineStorage->find(selLastRow) < chatLineStorage->find(selFirstRow)) {
        std::swap(first, last);
    }
    return true;
}

bool ChatWidget::selectedEntries(std::vector<ChatLogIdx>* entries) const
{
    ChatLogIdx first{0};
    ChatLogIdx last{0};
    if (!entries || !selectedRange(first, last)) {
        return false;
    }
    entries->clear();
    const auto from = chatLineStorage->find(first);
    const auto to = std::next(chatLineStorage->find(last));
    for (auto it = from; it != to; ++it) {
        ChatLogIdx idx{0};
        if (idxOfLine(*it, idx)) {
            entries->push_back(idx);
        }
    }
    return true;
}

bool ChatWidget::selectedEntry(ChatLogIdx& idx) const
{
    // The text of an entry is its content 1; a selection that spans entries is Multi.
    if (selectionMode != SelectionMode::Precise || selClickedCol != 1 || !selClickedRow
        || selClickedRow->isCollapsed()) {
        return false;
    }
    return idxOfLine(selClickedRow, idx);
}

void ChatWidget::setGroupSelfKey(const ToxPk& key)
{
    if (groupSelfKey == key) {
        return;
    }
    groupSelfKey = key;
    refreshAuthorNames();
    // KHANDAQ (names, 01.12.2026): and a quote of ours says "You" (quotedAuthorAt).
    refreshNamedParts();
}

void ChatWidget::setGroupPreviousKeys(const QVector<ToxPk>& keys)
{
    if (groupPreviousKeys == keys) {
        return;
    }
    groupPreviousKeys = keys;
    refreshAuthorNames();
    refreshNamedParts();
}

void ChatWidget::setMentionMembers(const QVector<Air::GroupMember>& members)
{
    // Only what names a member counts: a member who comes online draws nothing again.
    QStringList names;
    for (const Air::GroupMember& member : members) {
        names.append(member.publicKey + QLatin1Char('\n') + member.name + QLatin1Char('\n')
                     + member.handleName + QLatin1Char('\n')
                     + QString::number(static_cast<int>(member.role)));
    }
    mentionMembers = members;
    if (names == mentionNames) {
        return;
    }
    mentionNames = names;
    refreshNamedParts();
}

void ChatWidget::setMemberPhotos(const QHash<QString, QPixmap>& photos)
{
    memberPhotos = photos;
    if (!chatLineStorage->hasIndexedMessage()) {
        return;
    }
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (!chatLineStorage->contains(i)) {
            continue;
        }
        ChatLine& line = *(*chatLineStorage)[i];
        if (line.tileItem()) {
            showTile(line, chatLog.at(i), true);
        }
    }
}

void ChatWidget::setReplyAuthors(std::function<Air::QuotedAuthor(const QString& keyEnd)> authorOf)
{
    replyAuthors = std::move(authorOf);
    refreshNamedParts();
}

void ChatWidget::setOwnNames(std::function<QString(const ChatLogItem& item)> nameOf)
{
    ownNames = std::move(nameOf);
    refreshNamedParts();
}

void ChatWidget::setPreviewFiles(std::function<bool(const QByteArray& fileId)> isPreview)
{
    previewFiles = std::move(isPreview);
}

void ChatWidget::setColorizedNames(bool enable)
{
    // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): a new choice reaches every name on the
    // screen at once.
    if (colorizeNames == enable) {
        return;
    }
    colorizeNames = enable;
    refreshNamedParts();
}

void ChatWidget::refreshNamedParts()
{
    for (auto& found : quotesFound) {
        found.second.authorKnown = false;
    }
    if (!chatLineStorage->hasIndexedMessage()) {
        return;
    }
    std::vector<ChatLogIdx> shown;
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (chatLineStorage->contains(i)) {
            shown.push_back(i);
        }
    }
    renderEntries(shown, true);
}

bool ChatWidget::opensAuthorMenu(const ChatLogItem& item) const
{
    // KHANDAQ (K-01, 29.11.2026, inbox #72): nor the menu of an author nothing proved.
    if (item.getContentType() == ChatLogItem::ContentType::systemMessage
        || item.isAuthorUnconfirmed()) {
        return false;
    }
    return opensMemberMenu(item.getSender());
}

bool ChatWidget::opensMemberMenu(const ToxPk& key) const
{
    return groupChat && !key.isEmpty() && key != core.getSelfPublicKey()
           && (groupSelfKey.isEmpty() || key != groupSelfKey) && !groupPreviousKeys.contains(key);
}

bool ChatWidget::openSystemNames(ChatLine& line, const ChatLogItem& item)
{
    auto* const words = qobject_cast<AirSystemLine*>(line.getContent(1));
    if (!words) {
        return false;
    }
    // A row nothing proved names nobody, as an entry does (K-01); none is made so, but none opens.
    if (item.isAuthorUnconfirmed()) {
        return words->setOpens(nullptr);
    }
    const QPointer<ChatWidget> view(this);
    return words->setOpens(
        [view](const QString& key) { return view && view->opensMemberMenu(ToxPk(key)); });
}

bool ChatWidget::systemNameAt(QPointF scenePos, ChatLine::Ptr* line, int* index) const
{
    const ChatLine::Ptr found = findLineByPosY(scenePos.y());
    if (!found || found->isCollapsed()) {
        return false;
    }
    const auto* const words = qobject_cast<const AirSystemLine*>(found->getContent(1));
    if (!words || !words->isVisible()) {
        return false;
    }
    const int at = words->openingNameAt(words->mapFromScene(scenePos));
    if (at < 0) {
        return false;
    }
    *line = found;
    *index = at;
    return true;
}

std::vector<ChatWidget::SystemName> ChatWidget::systemNames(const ChatLine& line) const
{
    std::vector<SystemName> names;
    const auto* const words = qobject_cast<const AirSystemLine*>(line.getContent(1));
    if (!words || !words->isVisible() || line.isCollapsed()) {
        return names;
    }
    for (int i = 0; i < words->names().size(); ++i) {
        if (!words->opens(i)) {
            continue;
        }
        SystemName name;
        name.index = i;
        name.name = words->names().at(i).name;
        name.rect = mapFromScene(words->mapRectToScene(words->nameRect(i))).boundingRect();
        names.push_back(name);
    }
    return names;
}

bool ChatWidget::openSystemName(const ChatLine::Ptr& line, int index)
{
    const auto* const words =
        line ? qobject_cast<const AirSystemLine*>(line->getContent(1)) : nullptr;
    if (!words || !words->opens(index)) {
        return false;
    }
    const Air::SystemRowName& name = words->names().at(index);
    // Under the name, at its start edge, as the menu of an author's name stands.
    const QRectF shown = words->mapRectToScene(words->nameRect(index));
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const QPoint anchor = viewport()->mapToGlobal(
        mapFromScene(rightToLeft ? shown.bottomRight() : shown.bottomLeft()));
    const QString key = name.key;
    const QString shownName = name.name;
    // Once the event that asked is done: the menu runs a loop of its own.
    QTimer::singleShot(0, this, [this, key, shownName, anchor] {
        emit memberNameClicked(key, shownName, anchor);
    });
    return true;
}

QString ChatWidget::mentionAt(QPointF scenePos) const
{
    if (!groupChat) {
        return QString();
    }
    const auto* const text = qobject_cast<const Text*>(getContentFromPos(scenePos));
    if (!text) {
        return QString();
    }
    return Air::mentionLinkKey(text->anchorAt(scenePos));
}

ChatLine::Ptr ChatWidget::readMoreAt(QPointF scenePos) const
{
    const auto* const more = qobject_cast<const AirReadMore*>(getContentFromPos(scenePos));
    if (!more || !more->textRect().contains(more->mapFromScene(scenePos))) {
        return ChatLine::Ptr();
    }
    return findLineByPosY(scenePos.y());
}

bool ChatWidget::authorNameAt(QPointF scenePos, ChatLogIdx& idx, QRectF* name) const
{
    if (!groupChat) {
        return false;
    }
    const ChatLine::Ptr line = findLineByPosY(scenePos.y());
    if (!line || line->isCollapsed() || line->getLayout() != ChatLine::Layout::AirEntry) {
        return false;
    }
    QRectF shown;
    const auto* const author = qobject_cast<AirLabel*>(line->getContent(0));
    if (author && line->isAuthorShown() && author->opensMenu() && author->isVisible()) {
        shown = author->mapRectToScene(author->textRect());
    }
    // KHANDAQ (#102): and their tile, beside the last bubble of the run.
    const AirTileItem* const tile = line->tileItem();
    if (!shown.contains(scenePos) && tile && tile->opensMenu()) {
        shown = tile->sceneBoundingRect();
    }
    if (!shown.contains(scenePos) || !idxOfLine(line, idx)) {
        return false;
    }
    if (name) {
        *name = shown;
    }
    return true;
}

void ChatWidget::refreshAuthorNames()
{
    if (!chatLineStorage->hasIndexedMessage()) {
        return;
    }
    bool resized = false;
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (!chatLineStorage->contains(i)) {
            continue;
        }
        const ChatLine::Ptr& line = (*chatLineStorage)[i];
        if (auto* const author = qobject_cast<AirLabel*>(line->getContent(0))) {
            author->setOpensMenu(line->getLayout() == ChatLine::Layout::AirEntry
                                 && opensAuthorMenu(chatLog.at(i)));
        }
        // KHANDAQ (30.11.2026, owner task 9): so does a name in a system row, by the same keys.
        resized = openSystemNames(*line, chatLog.at(i)) || resized;
    }
    // KHANDAQ (#102): a name that opens is a step bolder, and the plate as wide as the words.
    if (resized) {
        forceRelayout();
    }
}

void ChatWidget::clear()
{
    endArrivals();
    clearSelection();
    // KHANDAQ (beta ideas 2026-11-20): "Unread messages" goes with the entries, KHANDAQ
    // (29.11.2026, owner) as does the way back from a quote, and what the quotes were found.
    dropUnreadMark();
    closeTrail();
    // KHANDAQ (01.12.2026, inbox #102): and the menu of a message.
    dropMenu();
    quotesFound.clear();
    // KHANDAQ (29.11.2026, inbox #66): and what it showed stays away until a jump asks for it
    // (windowFloor).
    clearedEnd = chatLog.getNextIdx();
    displayOrder->setFloor(clearedEnd);
    drawnToEnd = true;

    QVector<ChatLine::Ptr> savedLines;

    for (auto it = chatLineStorage->begin(); it != chatLineStorage->end();) {
        if (!isActiveFileTransfer(*it)) {
            (*it)->removeFromScene();
            it = chatLineStorage->erase(it);
        } else {
            it++;
        }
    }

    visibleLines.clear();

    checkVisibility();
    updateSceneRect();
}

void ChatWidget::copySelectedText(bool toSelectionBuffer) const
{
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji: Khandaq never hands one on.
    QString text = getSelectedText();
    if (!text.isNull()) {
        text = EmojiRules::typed(text);
    }
    QClipboard* clipboard = QApplication::clipboard();

    if (clipboard && !text.isNull())
        clipboard->setText(text, toSelectionBuffer ? QClipboard::Selection : QClipboard::Clipboard);
}

void ChatWidget::setTypingNotificationVisible(bool visible)
{
    typingShown = visible;
    if (typingNotification.get()) {
        typingNotification->setVisible(visible);
        updateTypingNotification();
        updateSceneRect();
    }
}

void ChatWidget::scrollToLine(ChatLine::Ptr line)
{
    if (!line.get())
        return;

    restsOnUnread = false;
    updateSceneRect();
    verticalScrollBar()->setValue(line->sceneBoundingRect().top());
}

void ChatWidget::selectAll()
{
    if (chatLineStorage->empty())
        return;

    clearSelection();

    selectionMode = SelectionMode::Multi;
    selFirstRow = chatLineStorage->front();;
    selLastRow = chatLineStorage->back();

    emit selectionChanged();
    updateMultiSelectionRect();
}

void ChatWidget::fontChanged(const QFont& font)
{
    for (ChatLine::Ptr l : *chatLineStorage) {
        l->fontChanged(font);
    }
    if (unreadMark) {
        unreadMark->fontChanged(font);
    }
}

void ChatWidget::reloadTheme()
{
    setStyleSheet(style.getStylesheet("chatArea/chatArea.css", settings));
    followWallpaper();
    selectionRectColor = style.getColor(Style::ColorPalette::SelectText);
    selGraphItem->setBrush(QBrush(selectionRectColor));
    selGraphItem->setPen(QPen(selectionRectColor.darker(120)));
    setTypingNotification();

    for (ChatLine::Ptr l : *chatLineStorage) {
        l->reloadTheme();
    }
    if (unreadMark) {
        unreadMark->reloadTheme();
    }
    // KHANDAQ (01.12.2026, #102): a bubble is as wide as its words, and the links of the dark theme
    // are bold.
    forceRelayout();
}

void ChatWidget::startSearch(const QString& phrase, const ParameterSearch& parameter)
{
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 2): a search takes the log: no chain goes on.
    cutChain();
    disableSearchText();
    // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md): the search of the contract, unless one of the
    // desktop's own options is on (section 5): then the desktop finds by its own rule, below.
    if (parameter.filter == FilterSearch::None) {
        // A query typed is a touch of the person's, found or not.
        noteTouch();
        searchStepper->start(phrase, parameter.period, parameter.date);
        return;
    }
    searchStepper->stop();

    bool bForwardSearch = false;
    switch (parameter.period) {
    case PeriodSearch::WithTheFirst: {
        bForwardSearch = true;
        searchPos.logIdx = chatLog.getFirstIdx();
        searchPos.numMatches = 0;
        break;
    }
    case PeriodSearch::WithTheEnd:
    case PeriodSearch::None: {
        bForwardSearch = false;
        searchPos.logIdx = chatLog.getNextIdx();
        searchPos.numMatches = 0;
        break;
    }
    case PeriodSearch::AfterDate: {
        bForwardSearch = true;
        searchPos.logIdx = firstItemAfterDate(parameter.date, chatLog);
        searchPos.numMatches = 0;
        break;
    }
    case PeriodSearch::BeforeDate: {
        bForwardSearch = false;
        searchPos.logIdx = firstItemAfterDate(parameter.date, chatLog);
        searchPos.numMatches = 0;
        break;
    }
    }

    if (bForwardSearch) {
        onSearchDown(phrase, parameter);
    } else {
        onSearchUp(phrase, parameter);
    }
}

void ChatWidget::onSearchUp(const QString& phrase, const ParameterSearch& parameter)
{
    if (parameter.filter == FilterSearch::None) {
        stepSearch(phrase, true);
        return;
    }
    // KHANDAQ (30.11.2026, inbox #72): a group's up its transcript as it shows the entries.
    auto result = displayOrder->byTime() ? searchInOrder(phrase, parameter, false)
                                         : chatLog.searchBackward(searchPos, phrase, parameter);
    handleSearchResult(result, SearchDirection::Up);
}

void ChatWidget::onSearchDown(const QString& phrase, const ParameterSearch& parameter)
{
    if (parameter.filter == FilterSearch::None) {
        stepSearch(phrase, false);
        return;
    }
    auto result = displayOrder->byTime() ? searchInOrder(phrase, parameter, true)
                                         : chatLog.searchForward(searchPos, phrase, parameter);
    handleSearchResult(result, SearchDirection::Down);
}

void ChatWidget::stepSearch(const QString& phrase, bool older)
{
    noteTouch();
    if (!searchStepper->isOn() || searchStepper->typed() != phrase) {
        disableSearchText();
        searchStepper->start(phrase);
        searchStepper->lookNow();
        return;
    }
    if (older) {
        searchStepper->stepOlder();
    } else {
        searchStepper->stepNewer();
    }
}

Air::ChatSearch::Steps ChatWidget::searchSteps() const
{
    return searchStepper->steps();
}

bool ChatWidget::searchStandsAt(ChatLogIdx* idx) const
{
    return searchStepper->standsAt(idx);
}

void ChatWidget::bringUpFound(ChatLogIdx idx)
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return;
    }
    if (!chatLineStorage->contains(idx)) {
        // Drawn first, the history loaded down to it.
        reachIdx(idx, [this, idx](const ChatLine::Ptr&) { bringUpFound(idx); });
        return;
    }
    // KHANDAQ (parity 28.11.2026): a long text whose start holds no place of the query shows all of
    // it: the places stand out in the words drawn.
    const ChatLine::Ptr line = (*chatLineStorage)[idx];
    const auto* const entry = static_cast<const ChatMessage*>(line.get());
    const ChatLogItem& item = chatLog.at(idx);
    if (entry->showsTextStart() && item.getContentType() == ChatLogItem::ContentType::message) {
        const QVector<QPair<int, int>> places = Air::ChatSearch::places(
            searchStepper->shownQuery(),
            Air::entryWords(item.getContentAsMessage().message.content));
        if (!places.isEmpty()
            && places.first().first + places.first().second > entry->textStartEnd()) {
            showWholeText(line);
        }
    }
    showEntryThen(idx, [this](const ChatLine::Ptr& shown) {
        // KHANDAQ (parity 28.11.2026): a place deep in a long text comes into view, a third of the
        // way down, not only the start of its entry.
        auto* const text = qobject_cast<Text*>(shown->getContent(1));
        if (!text || text->searchPlaces().isEmpty()) {
            return;
        }
        const int first = text->searchPlaces().first().first;
        const qreal placeTop = text->sceneBoundingRect().top() + text->lineTopAt(first);
        const qreal viewTop = verticalScrollBar()->value();
        const qreal third = viewport()->height() / 3.0;
        if (placeTop < viewTop || placeTop > viewTop + 2.0 * third) {
            verticalScrollBar()->setValue(qRound(placeTop - third));
        }
    });
}

void ChatWidget::markSearchPlaces(ChatLogIdx idx, const ChatLine::Ptr& line)
{
    auto* const text = line ? qobject_cast<Text*>(line->getContent(1)) : nullptr;
    if (!text || line->getLayout() != ChatLine::Layout::AirEntry) {
        return;
    }
    QVector<QPair<int, int>> places;
    if (idx >= chatLog.getFirstIdx() && idx < chatLog.getNextIdx()
        && chatLog.at(idx).getContentType() == ChatLogItem::ContentType::message) {
        const QString query = searchStepper->shownQuery();
        if (!query.isEmpty()) {
            places = Air::ChatSearch::places(
                query, Air::entryWords(chatLog.at(idx).getContentAsMessage().message.content));
        } else if (regexpPlace.found && regexpPlace.idx == idx) {
            places.append(qMakePair(regexpPlace.start, regexpPlace.length));
        }
    }
    // In the words drawn: a place in the line of a forward stands over the text, not in it, and
    // one past the start a long text shows is not drawn; Hide the marks took marks out before it.
    const auto* const entry = static_cast<const ChatMessage*>(line.get());
    QVector<QPair<int, int>> drawn;
    for (const QPair<int, int>& place : places) {
        const int typed = place.first - entry->textStart();
        if (typed < 0
            || (entry->showsTextStart() && place.first + place.second > entry->textStartEnd())) {
            continue;
        }
        const int start = entry->drawnPosition(typed);
        drawn.append(qMakePair(start, entry->drawnPosition(typed + place.second) - start));
    }
    text->setSearchPlaces(drawn);
}

void ChatWidget::markSearchPlacesOfAll()
{
    for (const ChatLogIdx idx : chatLineStorage->entries()) {
        markSearchPlaces(idx, (*chatLineStorage)[idx]);
    }
}

const DisplayOrder& ChatWidget::wholeOrder()
{
    if (clearedEnd == ChatLogIdx(0)) {
        searchOrder.reset();
        return *displayOrder;
    }
    if (!searchOrder) {
        searchOrder.reset(new DisplayOrder(chatLog, displayOrder->byTime()));
    }
    return *searchOrder;
}

SearchResult ChatWidget::searchInOrder(const QString& phrase, const ParameterSearch& parameter,
                                       bool forward)
{
    SearchResult none;
    none.found = false;
    const DisplayOrder& order = wholeOrder();
    const DisplayPos begin = order.begin();
    const DisplayPos end = order.end();
    if (begin >= end) {
        return none;
    }
    const QRegularExpression regexp = SessionChatLog::searchRegexp(phrase, parameter.filter);
    size_t numMatches = searchPos.numMatches;
    DisplayPos at = end - 1;
    if (searchPos.logIdx < chatLog.getFirstIdx() || searchPos.logIdx >= chatLog.getNextIdx()) {
        // From the end of the chat, as the log searches from an index it does not hold.
        if (forward) {
            return none;
        }
        numMatches = 0;
    } else {
        at = order.posOf(searchPos.logIdx);
    }
    // The entry at a place, looked into as the log looks into it; the next ones whole.
    SearchResult found;
    const auto matchAt = [&](DisplayPos place) -> bool {
        const ChatLogIdx idx = order.idxAt(place);
        found.found = false;
        if (chatLog.isShown(idx)) {
            found = SessionChatLog::searchIn(chatLog.at(idx), regexp, numMatches, forward);
            found.pos.logIdx = idx;
        }
        numMatches = 0;
        return found.found;
    };

    if (forward) {
        for (; at < end; ++at) {
            if (matchAt(at)) {
                return found;
            }
        }
        return none;
    }
    for (;;) {
        for (const DisplayPos placed = order.placedBegin(); at >= placed; at = at - 1) {
            if (matchAt(at)) {
                return found;
            }
            if (at == begin) {
                return none;
            }
        }
        // Before the places found: a match the log finds before the entries the order has read,
        // reading a history for it, or one among those that wait for a place. The order reaches
        // back to it, and every entry that stands after it is placed then.
        bool any = false;
        ChatLogIdx candidate{0};
        const ChatLogIdx readFrom = order.readFrom();
        if (readFrom.get() > begin.get()) {
            std::ignore = chatLog.at(readFrom - 1);
            const SearchResult earlier =
                chatLog.searchBackward(SearchPos{readFrom - 1, 0}, phrase, parameter);
            if (earlier.found && earlier.pos.logIdx < readFrom) {
                candidate = earlier.pos.logIdx;
                any = true;
            }
        }
        for (const ChatLogIdx idx : order.waiting()) {
            if (!chatLog.isShown(idx)
                || !SessionChatLog::searchIn(chatLog.at(idx), regexp, 0, false).found) {
                continue;
            }
            if (!any || order.standsBefore(candidate, idx)) {
                candidate = idx;
                any = true;
            }
        }
        if (!any) {
            return none;
        }
        std::ignore = order.posOf(candidate);
    }
}

void ChatWidget::handleSearchResult(SearchResult result, SearchDirection direction)
{
    noteTouch();
    if (!result.found) {
        emit messageNotFoundShow(direction);
        return;
    }

    disableSearchText();

    searchPos = result.pos;
    // KHANDAQ (inbox #114): the match stands out in the words drawn, as the places of the
    // contract do (markSearchPlaces), whenever its line is drawn again.
    regexpPlace.found = true;
    regexpPlace.idx = result.pos.logIdx;
    regexpPlace.start = static_cast<int>(result.start);
    regexpPlace.length = static_cast<int>(result.len);

    auto selectText = [this, result] {
        // With fast changes our callback could become invalid, ensure that the
        // index we want to view is still actually visible
        if (!chatLineStorage->contains(searchPos.logIdx))
            return;

        auto msg = (*chatLineStorage)[searchPos.logIdx];
        // KHANDAQ (parity 28.11.2026): a match past the start of a long text shows all of it.
        const auto* const entry = static_cast<const ChatMessage*>(msg.get());
        if (entry->showsTextStart()
            && result.start + result.len > static_cast<size_t>(entry->textStartEnd())) {
            showWholeText(msg);
        }
        scrollToLine(msg);

        // KHANDAQ (01.12.2026, #102): the message found is lit, as one a quote leads to; a part of
        // an album with the line that draws it, and (inbox #109) a caption with its photo.
        lightUp(linesShowing(searchPos.logIdx));

        // KHANDAQ (28.11.2026): a place is a card, not a text: the search brings it into view.
        // KHANDAQ (01.12.2026, #102): and so it does a match in the line of a forward.
        auto text = qobject_cast<Text*>(msg->getContent(1));
        // KHANDAQ (X-6): in the words drawn, without the marks Hide the marks took out before it.
        markSearchPlaces(searchPos.logIdx, msg);
        if (text && !text->searchPlaces().isEmpty()) {
            const int start = text->searchPlaces().first().first;
            // KHANDAQ (parity 28.11.2026): a match deep in a long text comes into view, a third
            // of the way down, not only the start of its entry.
            const qreal matchTop = text->sceneBoundingRect().top() + text->lineTopAt(start);
            const qreal third = viewport()->height() / 3.0;
            if (matchTop - third > msg->sceneBoundingRect().top()) {
                verticalScrollBar()->setValue(qRound(matchTop - third));
            }
        }
    };

    // If the requested element is visible the render completion callback will
    // not be called, we need to figure out which path we're going to take
    // before we take it.
    if (chatLineStorage->contains(searchPos.logIdx)) {
        jumpToIdx(searchPos.logIdx);
        selectText();
    } else {
        renderCompletionFns.push_back(selectText);
        jumpToIdx(searchPos.logIdx);
    }

}

void ChatWidget::forceRelayout()
{
    startResizeWorker();
}

void ChatWidget::checkVisibility()
{
    if (chatLineStorage->empty())
        return;

    // find first visible line
    auto lowerBound = std::lower_bound(chatLineStorage->begin(), chatLineStorage->end(), getVisibleRect().top(),
                                       ChatLine::lessThanBSRectBottom);

    // find last visible line
    auto upperBound = std::lower_bound(lowerBound, chatLineStorage->end(), getVisibleRect().bottom(),
                                       ChatLine::lessThanBSRectTop);

    const ChatLine::Ptr lastLineBeforeVisible = lowerBound == chatLineStorage->begin()
        ? ChatLine::Ptr()
        : *std::prev(lowerBound);

    // KHANDAQ (01.12.2026, #102): those that move up with a message of ours (arrive) show over the
    // top of the view on their way.
    const auto firstDrawn = std::lower_bound(chatLineStorage->begin(), lowerBound,
                                             getVisibleRect().top() - arrivalReach,
                                             ChatLine::lessThanBSRectBottom);

    // set visibilty
    QList<ChatLine::Ptr> newVisibleLines;
    for (auto itr = firstDrawn; itr != upperBound; ++itr) {
        newVisibleLines.append(*itr);

        if (!visibleLines.contains(*itr))
            (*itr)->visibilityChanged(true);

        visibleLines.removeOne(*itr);
    }

    // these lines are no longer visible
    for (ChatLine::Ptr line : visibleLines)
        line->visibilityChanged(false);

    visibleLines = newVisibleLines;

    if (lowerBound != upperBound) {
        emit firstVisibleLineChanged(lastLineBeforeVisible, *lowerBound);
    }
    // KHANDAQ (task 19 B, 03.12.2026): what now stands on the screen may be seen.
    scheduleBadgeCheck();
    // KHANDAQ (task 26): and the circle that autoplays may be another one.
    circleChoice->start();
    // KHANDAQ (inbox #123): and the new messages below that now stand in view are no more.
    if (!unseenBelow.empty()) {
        const QRect view = viewport()->rect();
        bool changed = false;
        for (auto it = unseenBelow.begin(); it != unseenBelow.end();) {
            const auto line = chatLineStorage->contains(*it) ? (*chatLineStorage)[*it] : ChatLine::Ptr();
            const QRect at = line ? viewportRectOf(*line) : QRect();
            if (line && Air::Resume::isSeen(at.top(), at.top() + at.height(), view.top(),
                                            view.top() + view.height())) {
                it = unseenBelow.erase(it);
                changed = true;
            } else {
                ++it;
            }
        }
        if (changed) {
            updateTrailButton();
        }
    }
}

void ChatWidget::scrollContentsBy(int dx, int dy)
{
    QGraphicsView::scrollContentsBy(dx, dy);
    // KHANDAQ (task 16, stage 3): a wallpaper stays where it is, so the view is painted afresh
    // while one is drawn. The viewport does not fill its background, so Qt paints what scrolls
    // anew already; this holds should it ever copy what it scrolls.
    if (!wallpaperLook.plain()) {
        viewport()->update();
    }
    // KHANDAQ (29.11.2026, owner): the lines carry the widgets of the viewport along; the round
    // button stays at the foot.
    placeTrailButton();
    // The view moves what it shows by copying it; the focus ring stays where it is, so the view
    // is painted afresh while the ring shows.
    if (AirPaint::keyboardFocus(this)) {
        viewport()->update();
    }
    // KHANDAQ (01.12.2026, #102): away from the end it shows what is on its way in its place.
    if (!stickToBottom()) {
        endArrivals();
    }
    checkVisibility();
}

void ChatWidget::resizeEvent(QResizeEvent* ev)
{
    bool stb = stickToBottom();

    if (ev->size().width() != ev->oldSize().width()) {
        startResizeWorker();
        stb = false; // let the resize worker handle it
    }

    QGraphicsView::resizeEvent(ev);

    // KHANDAQ (beta ideas 2026-11-20): a view that starts at "Unread messages" keeps it at the top;
    // a layout under way goes back there as it ends.
    if (restsOnUnread) {
        if (!workerTimer->isActive())
            restOnUnread();
    } else if (stb) {
        scrollToBottom();
    }

    // KHANDAQ (inbox #114): taller with nothing scrolled (the bar of a search closed over it), the
    // view shows lines it did not: they are drawn, not left as empty bubbles until a scroll.
    if (ev->size().width() == ev->oldSize().width()
        && ev->size().height() > ev->oldSize().height()) {
        checkVisibility();
    }

    updateBusyNotification();
    placeTrailButton();
}

void ChatWidget::updateMultiSelectionRect()
{
    if (selectionMode == SelectionMode::Multi && selFirstRow && selLastRow) {
        QRectF selBBox;
        selBBox = selBBox.united(selFirstRow->sceneBoundingRect());
        selBBox = selBBox.united(selLastRow->sceneBoundingRect());

        if (selGraphItem->rect() != selBBox)
            scene->invalidate(selGraphItem->rect());

        selGraphItem->setRect(selBBox);
        selGraphItem->show();
    } else {
        selGraphItem->hide();
    }
}

void ChatWidget::updateTypingNotification()
{
    ChatLine* notification = typingNotification.get();
    if (!notification)
        return;

    qreal posY = 0.0;

    if (!chatLineStorage->empty())
        posY = chatLineStorage->back()->sceneBoundingRect().bottom() + lineSpacing;

    notification->layout(useableWidth(), QPointF(0.0, posY));
}

void ChatWidget::updateBusyNotification()
{
    // repoisition the busy notification (centered)
    busyNotification->layout(useableWidth(), getVisibleRect().topLeft()
                                                    + QPointF(0, getVisibleRect().height() / 2.0));
}

ChatLine::Ptr ChatWidget::findLineByPosY(qreal yPos) const
{
    auto itr = std::lower_bound(chatLineStorage->begin(), chatLineStorage->end(), yPos, ChatLine::lessThanBSRectBottom);

    if (itr != chatLineStorage->end())
        return *itr;

    return ChatLine::Ptr();
}

void ChatWidget::removeLines(DisplayPos begin, DisplayPos end)
{
    if (!chatLineStorage->hasIndexedMessage()) {
        // No indexed lines to remove
        return;
    }

    // KHANDAQ (28.11.2026): the lines of [begin, end), as every caller means them. Clamped to the
    // last line and one past it, a window moved up that kept its end (setRenderedWindowStart)
    // lost its newest entry: a jump to an entry not drawn, a quote's among them, left the newest
    // message out of the transcript until it was opened again.
    const DisplayPos pastLast = windowEnd();
    begin = clamp<DisplayPos>(begin, windowBegin(), pastLast);
    end = clamp<DisplayPos>(end, windowBegin(), pastLast);

    // KHANDAQ (30.11.2026, inbox #72): the entries whose places fall there, one by one: a day mark
    // goes with the last entry of its day (ChatLineStorage::erase), and the mark of the day after
    // stays. Every line from the first of them to the last went before, the mark of a day whose
    // first entries stayed among them.
    for (const ChatLogIdx idx : chatLineStorage->entries()) {
        const DisplayPos pos = displayOrder->posOf(idx);
        if (pos < begin || pos >= end) {
            continue;
        }
        const auto it = chatLineStorage->find(idx);
        (*it)->removeFromScene();
        chatLineStorage->erase(it);
    }
    // KHANDAQ (beta ideas 2026-11-20): "Unread messages" goes out of sight with its entry, until
    // the entry is drawn again.
    if (unreadMark && !chatLineStorage->contains(unreadIdx)) {
        unreadMark->setVisible(false);
    }

    // We need to re-layout anything that is after any line we removed. We could
    // probably be smarter and try to only re-render anything under what we
    // removed, but with the sliding window there doesn't seem to be much need
    if (chatLineStorage->hasIndexedMessage() && begin < windowEnd()) {
        layout(0, chatLineStorage->size(), useableWidth());
    }
}

QRectF ChatWidget::calculateSceneRect() const
{
    qreal bottom = (chatLineStorage->empty() ? 0.0 : chatLineStorage->back()->sceneBoundingRect().bottom());

    if (typingNotification.get() != nullptr && typingShown)
        bottom += typingNotification->sceneBoundingRect().height() + lineSpacing;

    // KHANDAQ (29.11.2026, review): while the round button back from a quote shows, the
    // transcript ends its height lower, so the last entry, its time and marks with it, comes out
    // above the button at the end.
    if (trailOpen && trailButton) {
        bottom += trailButton->sizeHint().height() + AirTokens::Space::s16;
    }
    // KHANDAQ (task 19 B, 03.12.2026): and so for the buttons to the next mention and reaction.
    bottom += badgeButtonsRoom();

    return QRectF(-margins.left(), -margins.top(), useableWidth(),
                  bottom + margins.bottom() + margins.top());
}

/**
 * KHANDAQ (power, 01.12.2026): the timer runs only while a selection goes past an edge. It ran 30
 * times a second in every conversation for as long as the app did.
 */
void ChatWidget::setSelectionScroll(AutoScrollDirection direction)
{
    selectionScrollDir = direction;
    if (direction == AutoScrollDirection::NoDirection) {
        selectionTimer->stop();
    } else if (!selectionTimer->isActive()) {
        selectionTimer->start();
    }
}

void ChatWidget::onSelectionTimerTimeout()
{
    const int scrollSpeed = 10;

    switch (selectionScrollDir) {
    case AutoScrollDirection::Up:
        verticalScrollBar()->setValue(verticalScrollBar()->value() - scrollSpeed);
        break;
    case AutoScrollDirection::Down:
        verticalScrollBar()->setValue(verticalScrollBar()->value() + scrollSpeed);
        break;
    default:
        break;
    }
}

void ChatWidget::onWorkerTimeout()
{
    // Fairly arbitrary but
    // large values will make the UI unresponsive
    const int stepSize = 50;

    layout(workerLastIndex, workerLastIndex + stepSize, useableWidth());
    workerLastIndex += stepSize;

    // done?
    if (workerLastIndex >= chatLineStorage->size()) {
        workerTimer->stop();

        // switch back to the scene containing the chat messages
        setScene(scene);

        // make sure everything gets updated
        updateSceneRect();
        checkVisibility();
        updateTypingNotification();
        updateMultiSelectionRect();

        // scroll; KHANDAQ (beta ideas 2026-11-20): a view that starts at "Unread messages" goes
        // back there
        if (restsOnUnread)
            restOnUnread();
        else if (workerStb)
            scrollToBottom();
        else
            scrollToLine(workerAnchorLine);

        // don't keep a Ptr to the anchor line
        workerAnchorLine = ChatLine::Ptr();

        // hidden during busy screen
        verticalScrollBar()->show();

        emit renderFinished();
    }
}

void ChatWidget::onMultiClickTimeout()
{
    clickCount = 0;
}

void ChatWidget::onMessageUpdated(ChatLogIdx idx)
{
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 4): the next one the chain waits for may be here
    // now, once its entry has taken the change.
    if (chain.waiting && idx == chain.waitIdx) {
        QTimer::singleShot(0, this, &ChatWidget::checkChainWait);
    }
    // KHANDAQ (29.11.2026, review): an entry that comes or changes may be the message a quote
    // names, or no more; one on the way back that went, the button may lead to the end now. KHANDAQ
    // (02.12.2026, inbox #115): and such a quote may name somebody else.
    std::vector<ChatLogIdx> entries = forgetQuotesNear(idx);
    // KHANDAQ (30.11.2026): an album waits 90 s for its items from the last move of one.
    if (idx < chatLog.getNextIdx()
        && chatLog.at(idx).getContentType() == ChatLogItem::ContentType::fileTransfer) {
        albums->moved(idx, QDateTime::currentMSecsSinceEpoch());
    }
    if (trailOpen && std::find(trail.begin(), trail.end(), idx) != trail.end()) {
        updateTrailButton();
    }
    // KHANDAQ (beta feedback 2026-11-22): what we send shows at the foot, wherever the transcript
    // was; what others send moves it only while it rests there, as before.
    const bool isNew = idx >= seenEnd;
    const bool ours = isNew && sentFromHere(chatLog, idx, seenEnd, core.getSelfPublicKey());
    if (isNew) {
        seenEnd = idx + 1;
    }
    if (ours) {
        // A layout under way ends there too, not at the line it kept in view.
        workerStb = true;
        // KHANDAQ (29.11.2026, owner): and the way back from a quote is forgotten.
        closeTrail();
        noteTouch();
    }
    const bool inPlace = restsOnUnread || stickToBottom();
    if (shouldRenderMessage(idx)) {
        // KHANDAQ (01.12.2026, #102): what comes while the end is in view moves to its place.
        const bool arrives = isNew && !chatLineStorage->contains(idx) && showsArrivals();
        const int scrolledBefore = verticalScrollBar()->value();
        // KHANDAQ (30.11.2026, inbox #72): a row a member relays may stand among the lines drawn:
        // the view keeps what it shows. KHANDAQ (04.12.2026, inbox #67): what the view missed
        // before it comes with it.
        comesAfterTheLines(idx, &entries);
        entries.push_back(idx);
        renderEntries(entries, true);
        if (ours) {
            scrollToBottom();
        }
        if (arrives) {
            arrive(idx, verticalScrollBar()->value() - scrolledBefore);
        }
    } else {
        if (!entries.empty()) {
            renderEntries(entries, true);
        }
        if (ours) {
            // The lines drawn are far up the conversation: they move to its end first.
            renderCompletionFns.push_back([this] { scrollToBottom(); });
            setRenderedWindowEnd(displayOrder->end());
        }
    }
    if (isNew && !ours) {
        catchUp(inPlace);
        // KHANDAQ (inbox #123): one the end did not show as it came is new below until seen.
        if (!inPlace && idx < chatLog.getNextIdx()
            && chatLog.at(idx).getContentType() != ChatLogItem::ContentType::systemMessage) {
            unseenBelow.insert(idx);
            updateTrailButton();
        }
    }
}

void ChatWidget::renderMessage(ChatLogIdx idx)
{
    renderEntries({idx}, false);
}

void ChatWidget::renderMessages(DisplayPos begin, DisplayPos end)
{
    std::vector<ChatLogIdx> entries;
    for (auto pos = begin; pos < end; ++pos) {
        entries.push_back(displayOrder->idxAt(pos));
    }
    renderEntries(entries, false);
}

void ChatWidget::renderEntries(const std::vector<ChatLogIdx>& entries, bool keepView)
{
    refreshAlbums(entries);
    auto linesToRender = std::map<ChatLogIdx, ChatLine::Ptr>();

    bool updated = false;
    for (size_t k = 0; k < entries.size(); ++k) {
        const ChatLogIdx i = entries[k];
        bool alreadyRendered = chatLineStorage->contains(i);

        auto chatMessage = alreadyRendered ? (*chatLineStorage)[i] : ChatLine::Ptr();
        renderItem(i, chatLog.at(i), colorizeNames, chatMessage);

        if (!alreadyRendered) {
            linesToRender.insert({i, chatMessage});
        } else {
            updated = true;
        }
    }

    insertChatlines(linesToRender, keepView);
    // A line that changed in place may have left the log (cancelled, failed, waiting in the tray).
    if (updated && linesToRender.empty()) {
        refreshEntries();
    }
}

void ChatWidget::setRenderedWindowStart(DisplayPos begin)
{
    // KHANDAQ (29.11.2026, inbox #66): no window reaches back over what the view was cleared of.
    // KHANDAQ (30.11.2026, inbox #72): by places in the order the transcript shows (DisplayOrder).
    begin = std::max(begin, displayOrder->begin());

    // End of the window is pre-determined as a hardcoded window size relative
    // to the start
    auto end = displayOrder->clampedAdd(begin, maxWindowSize);
    // KHANDAQ (04.12.2026, inbox #67): a window that reaches the end of the chat draws what comes.
    drawnToEnd = end == displayOrder->end();

    // Use invalid + equal DisplayPos to force a full re-render if we do not
    // have an indexed message to compare to
    DisplayPos currentStart = DisplayPos(-1);
    DisplayPos currentEnd = DisplayPos(-1);

    if (chatLineStorage->hasIndexedMessage()) {
        currentStart = windowBegin();
        currentEnd = windowEnd();
    }

    // If the window is already where we have no work to do
    if (currentStart == begin) {
        // KHANDAQ (04.12.2026, inbox #67): but for what it holds and the view missed at its end:
        // the way back to the end of what we send drew nothing in a chat of less than a window.
        if (currentEnd < end) {
            renderMessages(currentEnd, end);
            return;
        }
        emit renderFinished();
        return;
    }

    // NOTE: This is more than an optimization, this is important for
    // selection consistency. If we re-create lines that are already rendered
    // the selXXXRow members will now be pointing to the wrong ChatLine::Ptr!
    // Please be sure to test selection logic when scrolling around loading
    // boundaries if changing this logic.
    if (begin < currentEnd && begin > currentStart) {
        // Remove leading lines
        removeLines(currentStart, begin);
        renderMessages(currentEnd, end);
    }
    else if (end <= currentEnd && end > currentStart) {
        // Remove trailing lines
        removeLines(end, currentEnd);
        renderMessages(begin, currentStart);
    }
    else {
        removeLines(currentStart, currentEnd);
        renderMessages(begin, end);
    }
}

void ChatWidget::setRenderedWindowEnd(DisplayPos end)
{
    // Off by 1 since the maxWindowSize is not inclusive
    auto start = displayOrder->clampedAdd(end, -maxWindowSize + 1);

    setRenderedWindowStart(start);
}

void ChatWidget::onRenderFinished()
{
    // We have to back these up before we run them, because people might queue
    // on _more_ items on top of the ones we want. If they do this while we're
    // iterating we can hit some memory corruption issues
    auto renderCompletionFnsLocal = renderCompletionFns;
    renderCompletionFns.clear();

    while (renderCompletionFnsLocal.size()) {
        renderCompletionFnsLocal.back()();
        renderCompletionFnsLocal.pop_back();
    }

    // NOTE: this is a regression from previous behavior. We used to be able to
    // load an infinite amount of chat and copy paste it out. Now we limit the
    // user to 300 elements and any time the elements change our selection gets
    // invalidated. This could be improved in the future but for now I  do not
    // believe this is a serious usage impediment. Chats can be exported if a
    // user really needs more than 300 messages to be copied
    if (chatLineStorage->find(selFirstRow) == chatLineStorage->end() ||
        chatLineStorage->find(selLastRow) == chatLineStorage->end() ||
        chatLineStorage->find(selClickedRow) == chatLineStorage->end())
    {
        // FIXME: Segfault when selecting while scrolling down
        clearSelection();
    }
}

void ChatWidget::onScrollValueChanged(int value)
{
    if (!chatLineStorage->hasIndexedMessage()) {
        // This could be a little better. On a cleared screen we should probably
        // be able to scroll, but this makes the rest of this function easier
        return;
    }

    // When we hit the end of our scroll bar we change the content that's in the
    // viewport. In this process our scroll value may end up changing again! We
    // avoid this by changing our scroll position to match where it was before
    // started our viewport change, but we need to filter out any intermediate
    // scroll events triggered before we get to that point
    if (!scrollMonitoringEnabled) {
        return;
    }

    if (value == verticalScrollBar()->minimum())
    {
        // KHANDAQ (29.11.2026, inbox #66): the top of a cleared view draws nothing from before the
        // clear. The bar comes to it by itself whenever the lines or the view change height, as
        // when the person comes online and the tray of waiting messages goes; a line kept by the
        // clear (an active file) may stand before it.
        // KHANDAQ (30.11.2026, inbox #72): by places in the order the transcript shows.
        const DisplayPos top = windowBegin();
        auto idx = std::max(displayOrder->clampedAdd(top, -static_cast<int>(windowChunkSize)),
                            displayOrder->begin());

        if (idx < top) {
            auto currentTop = (*chatLineStorage)[chatLineStorage->frontIdx()];

            renderCompletionFns.push_back([this, currentTop] {
                scrollToLine(currentTop);
                scrollMonitoringEnabled = true;
            });

            scrollMonitoringEnabled = false;
            setRenderedWindowStart(idx);
        }

    }
    else if (value == verticalScrollBar()->maximum())
    {
        const DisplayPos pastBottom = windowEnd();
        auto idx = displayOrder->clampedAdd(pastBottom - 1, static_cast<int>(windowChunkSize));

        if (idx != pastBottom) {
            // FIXME: This should be the top line
            auto currentBottomIdx = chatLineStorage->backIdx();
            auto currentTopPx = mapToScene(0, 0).y();
            auto currentBottomPx = (*chatLineStorage)[currentBottomIdx]->sceneBoundingRect().bottom();
            auto bottomOffset = currentBottomPx - currentTopPx;

            renderCompletionFns.push_back([this, currentBottomIdx, bottomOffset] {
                auto it = chatLineStorage->find(currentBottomIdx);
                if (it != chatLineStorage->end()) {
                    updateSceneRect();
                    verticalScrollBar()->setValue((*it)->sceneBoundingRect().bottom() - bottomOffset);
                    scrollMonitoringEnabled = true;
                }
            });

            scrollMonitoringEnabled = false;
            setRenderedWindowEnd(idx);
        }
    }
}

void ChatWidget::handleMultiClickEvent()
{
    // Ignore single or double clicks
    if (clickCount < 2)
        return;

    switch (clickCount) {
    case 3:
        QPointF scenePos = mapToScene(lastClickPos);
        ChatLineContent* content = getContentFromPos(scenePos);
        ChatLine::Ptr line = findLineByPosY(scenePos.y());

        if (content) {
            content->selectionTripleClick(scenePos);
            selClickedCol = content->getColumn();
            selClickedRow = line;
            selFirstRow = line;
            selLastRow = line;
            selectionMode = SelectionMode::Precise;

            emit selectionChanged();
        }
        break;
    }
}

bool ChatWidget::event(QEvent* ev)
{
    // KHANDAQ (task 19 B, 03.12.2026): its window in front again, what it shows may be seen.
    if (ev->type() == QEvent::WindowActivate) {
        scheduleBadgeCheck();
    } else if (ev->type() == QEvent::WindowDeactivate) {
        checkBadgesSeen(true);
    }
    // KHANDAQ (task 26, section 5): a circle autoplays only while its window is the active one.
    if (ev->type() == QEvent::WindowActivate || ev->type() == QEvent::WindowDeactivate) {
        circleChoice->start();
    }
    if (ev->type() != QEvent::ContextMenu) {
        return QGraphicsView::event(ev);
    }
    // KHANDAQ (01.12.2026, #102): the menu key comes here and the pointer to the viewport. The menu
    // it opens may run a loop of its own, in which the view goes.
    const QPointer<ChatWidget> alive(this);
    const bool asked = askedByKey;
    askedByKey = static_cast<QContextMenuEvent*>(ev)->reason() == QContextMenuEvent::Keyboard;
    const bool taken = QGraphicsView::event(ev);
    if (alive) {
        askedByKey = asked;
    }
    return taken;
}

void ChatWidget::showEvent(QShowEvent* event)
{
    // The default implementation calls centerOn - for some reason - causing
    // the scrollbar to move.
    // KHANDAQ (01.12.2026, inbox #104): back on the screen, but not in a window shown while it is
    // minimized: the system shows it (a spontaneous event) once it is restored.
    if (event->spontaneous() || !window()->isMinimized()) {
        endAbsence();
    }
    watchWindow(exposureTold ? window()->windowHandle() : nullptr);
    circleChoice->start();
}

void ChatWidget::hideEvent(QHideEvent* event)
{
    // KHANDAQ (task 26, section 5): leaving the conversation stops its circle. KHANDAQ (task 29,
    // docs/PLAY-NEXT.md section 0): a window minimised (a hide of the system) leaves nothing: a
    // circle with sound plays on there, as a voice note does, and only an autoplay stops (it plays
    // in an active window only).
    if (event->spontaneous()) {
        circleChoice->start();
    } else {
        stopOwnCircles();
    }
    // KHANDAQ (task 29, section 2): either way the conversation is no longer open: the end of what
    // plays starts nothing.
    cutChain();
    // KHANDAQ (inbox #123): the chat is left (another one opens, the window goes): its reading
    // place is kept while the lines still stand where they stood.
    if (placeKeep) {
        placeKeep(readingPlace());
    }
    // KHANDAQ (power, 01.12.2026): the release of a button held as the chat went may never come.
    setSelectionScroll(AutoScrollDirection::NoDirection);
    // KHANDAQ (task 16, stage 3, part 3): a closed conversation keeps nothing of its photo (design/DESIGN.md,
    // "Performance"); it is cut again when it shows.
    dropWallpaperCut();
    watchWindow(nullptr);
    noteAbsence();
    // KHANDAQ (beta ideas 2026-11-20): "Unread messages" stays while the conversation is open:
    // another one opening takes it away; a window minimized is hidden by the system and keeps it.
    // KHANDAQ (29.11.2026, owner): so does the way back from a quote.
    if (!event->spontaneous()) {
        dropUnreadMark();
        // KHANDAQ (inbox #123): opening a chat reads it all (DESIGN-resume-position.md, R2).
        unseenBelow.clear();
        closeTrail();
        // KHANDAQ (01.12.2026, inbox #102): and the menu of a message, a window of its own.
        dropMenu();
    }
    endArrivals();
    // Purge accumulated lines from the chatlog. We do not purge messages while
    // the chatlog is open because it causes flickers. When a user leaves the
    // chat we take the opportunity to remove old messages. If a user only has
    // one friend this could end up accumulating chat logs until they restart
    // qTox, but that isn't a regression from previously released behavior.

    auto numLinesToRemove = chatLineStorage->size() > maxWindowSize
        ? chatLineStorage->size() - maxWindowSize
        : 0;

    if (numLinesToRemove > 0) {
        removeLines(windowBegin(), windowBegin() + numLinesToRemove);
        startResizeWorker();
    }
}

void ChatWidget::setWallpaperPlate(QWidget* plate)
{
    wallpaperPlate = plate;
}

void ChatWidget::setWallpaperChat(const QString& chatKey)
{
    if (chatKey != wallpaperChat) {
        wallpaperChat = chatKey;
        followWallpaper();
    }
}

const AirWallpaper::Look& ChatWidget::wallpaper() const
{
    return wallpaperLook;
}

void ChatWidget::followWallpaper()
{
    // Once per choice and palette, never per draw (design/DESIGN.md, "Performance"). The log draws
    // the entry as it is written: the fit is the screen's (design/DESIGN.md, "Chat backgrounds").
    // KHANDAQ (task 16, stage 3, part 2): the chat's own entry, else the wallpaper of every chat.
    // KHANDAQ (task 16, stage 3, part 3): a photo whose file is not in the folder draws as none (drawn_background).
    const Air::Wallpaper::Entry entry = settings.getDrawnChatWallpaperOf(wallpaperChat).entry;
    AirWallpaper::Look look =
        AirWallpaper::lookOf(entry, AirWallpaper::paletteInForce(), AirStyle::instance().isDark());
    const QString file = entry.kind == Air::Wallpaper::Kind::Photo
                             ? settings.getWallpaperPhotoPath(entry.photo)
                             : QString();
    if (file != wallpaperFile) {
        // Another photo, or none: the cut of the one before goes at once.
        dropWallpaperCut();
        wallpaperFile = file;
    }
    look.picture = wallpaperPicture;
    wallpaperLook = look;
    setBackgroundBrush(QColor::fromRgb(look.ground));
    viewport()->update();
    if (QWidget* const plate = wallpaperPlate.data()) {
        plate->update();
    }
}

QImage ChatWidget::wallpaperCut() const
{
    return wallpaperPicture;
}

void ChatWidget::wantWallpaperCut()
{
    if (wallpaperFile.isEmpty() || !isVisible()) {
        return;
    }
    const qreal ratio = devicePixelRatioF();
    const QSize area = wallpaperArea().size();
    const QSize wanted(qRound(area.width() * ratio), qRound(area.height() * ratio));
    if (wanted.isEmpty() || wanted == wallpaperPicture.size()) {
        return;
    }
    if (wallpaperPicture.isNull()) {
        // None yet: at once, so the photo shows as the conversation opens.
        cutWallpaper();
        return;
    }
    // A new size: the cut before is drawn aspect-filled meanwhile, and cut again once the size settles.
    if (!wallpaperCutTimer) {
        wallpaperCutTimer = new QTimer(this);
        wallpaperCutTimer->setSingleShot(true);
        wallpaperCutTimer->setInterval(120);
        connect(wallpaperCutTimer, &QTimer::timeout, this, &ChatWidget::cutWallpaper);
    }
    if (!wallpaperCutTimer->isActive()) {
        wallpaperCutTimer->start();
    }
}

void ChatWidget::cutWallpaper()
{
    if (wallpaperFile.isEmpty() || !isVisible() || wallpaperCutting) {
        return;
    }
    const qreal ratio = devicePixelRatioF();
    const QSize area = wallpaperArea().size();
    const QSize wanted(qRound(area.width() * ratio), qRound(area.height() * ratio));
    if (wanted.isEmpty() || wanted == wallpaperPicture.size()) {
        return;
    }
    // Off the main thread, from the stored file at that size and no other: one picture of the view.
    wallpaperCutting = true;
    const quint64 round = ++wallpaperCutRound;
    const QString file = wallpaperFile;
    auto* const watcher = new QFutureWatcher<QImage>(this);
    connect(watcher, &QFutureWatcher<QImage>::finished, this, [this, watcher, round, file] {
        watcher->deleteLater();
        wallpaperCutting = false;
        if (round != wallpaperCutRound || file != wallpaperFile || !isVisible()) {
            return;
        }
        const QImage cut = watcher->result();
        if (cut.isNull()) {
            qWarning() << "Wallpaper photo: the stored picture could not be decoded";
            return;
        }
        wallpaperPicture = cut;
        wallpaperLook.picture = wallpaperPicture;
        viewport()->update();
        if (QWidget* const plate = wallpaperPlate.data()) {
            plate->update();
        }
        // The area moved on while it was cut: once more.
        wantWallpaperCut();
    });
    watcher->setFuture(
        QtConcurrent::run(&Air::fileReads(), [file, wanted] { return Air::Photo::cut(file, wanted); }));
}

void ChatWidget::dropWallpaperCut()
{
    ++wallpaperCutRound;
    if (wallpaperCutTimer) {
        wallpaperCutTimer->stop();
    }
    wallpaperPicture = QImage();
    wallpaperLook.picture = QImage();
}

QRect ChatWidget::wallpaperArea() const
{
    QRect area(mapToGlobal(QPoint(0, 0)), size());
    const QWidget* const plate = wallpaperPlate.data();
    if (plate && plate->isVisible()) {
        area.setTop(std::min(area.top(), plate->mapToGlobal(QPoint(0, 0)).y()));
    }
    return area;
}

void ChatWidget::paintWallpaper(QPainter& painter, const QWidget* widget, const QRect& rect) const
{
    const QRect area = wallpaperArea().translated(-widget->mapToGlobal(QPoint(0, 0)));
    AirWallpaper::paint(painter, rect, area, wallpaperLook, widget->devicePixelRatioF());
}

void ChatWidget::drawBackground(QPainter* painter, const QRectF& rect)
{
    // KHANDAQ (task 16, stage 3, part 3): a photo is cut from its file to the size of the area it fills.
    wantWallpaperCut();
    if (wallpaperLook.plain()) {
        QGraphicsView::drawBackground(painter, rect);
        return;
    }
    // Under the lines, in the coordinates of the viewport: it never moves with them, nor mirrors.
    const QRect exposed =
        mapFromScene(rect).boundingRect().adjusted(-1, -1, 1, 1) & viewport()->rect();
    painter->save();
    painter->resetTransform();
    paintWallpaper(*painter, viewport(), exposed);
    painter->restore();
}

void ChatWidget::drawForeground(QPainter* painter, const QRectF& rect)
{
    QGraphicsView::drawForeground(painter, rect);
    if (!AirPaint::keyboardFocus(this)) {
        return;
    }
    // In the coordinates of the viewport: the ring stands at its edge, whatever is scrolled.
    painter->save();
    painter->resetTransform();
    AirPaint::focusRing(*painter, QRectF(viewport()->rect()), AirTokens::Radius::control);
    painter->restore();
}

void ChatWidget::focusInEvent(QFocusEvent* ev)
{
    QGraphicsView::focusInEvent(ev);
    viewport()->update();

    if (selectionMode != SelectionMode::None) {
        selGraphItem->setBrush(QBrush(selectionRectColor));

        auto endIt = chatLineStorage->find(selLastRow);
        // Increase by one since this selLastRow is inclusive, not exclusive
        // like our loop expects
        if (endIt != chatLineStorage->end()) {
            endIt++;
        }

        for (auto it = chatLineStorage->begin(); it != chatLineStorage->end() && it != endIt; ++it)
            (*it)->selectionFocusChanged(true);
    }
}

void ChatWidget::focusOutEvent(QFocusEvent* ev)
{
    QGraphicsView::focusOutEvent(ev);
    viewport()->update();

    if (selectionMode != SelectionMode::None) {
        selGraphItem->setBrush(QBrush(selectionRectColor.lighter(120)));

        auto endIt = chatLineStorage->find(selLastRow);
        // Increase by one since this selLastRow is inclusive, not exclusive
        // like our loop expects
        if (endIt != chatLineStorage->end()) {
            endIt++;
        }

        for (auto it = chatLineStorage->begin(); it != chatLineStorage->end() && it != endIt; ++it)
            (*it)->selectionFocusChanged(false);
    }
}

void ChatWidget::wheelEvent(QWheelEvent *event)
{
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 6): the person scrolls the log: a move to the next
    // one stops, and none starts while the wheel or the touchpad still turns.
    lastWheel.start();
    if (chainScroll) {
        chainScroll->stop();
    }
    QGraphicsView::wheelEvent(event);
    checkVisibility();
}

void ChatWidget::retranslateUi()
{
    copyAction->setText(tr("Copy"));
    selectAllAction->setText(tr("Select all"));
    // What a screen reader says when Tab brings the focus to the messages.
    setAccessibleName(AirStrings::text(AirStrings::Text::TranscriptName));
    updateBadgeButtons();

    // A language written the other way turns the transcript around: the texts take the new start
    // edge and the lines are laid out again.
    const Qt::LayoutDirection direction = QGuiApplication::layoutDirection();
    const bool turned = direction != lineDirection;
    if (turned) {
        lineDirection = direction;
        for (ChatLine::Ptr l : *chatLineStorage) {
            l->reloadTheme();
        }
        // KHANDAQ (01.12.2026, #102): and the corners of their bubbles.
        applyEntryFlags();
    }

    // The words the transcript writes itself come in the new language at once: the day marks
    // ("Today", "Yesterday", a date) and "You" over your own messages.
    const QString code = settings.getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    const QDate today = QDate::currentDate();
    bool renamed = false;
    for (const auto& day : chatLineStorage->dateLines()) {
        if (auto* const label = qobject_cast<AirLabel*>(day.first->getContent(0))) {
            label->setText(AirStrings::dayMarkText(day.second.date(), today, locale));
            renamed = true;
        }
    }
    if (unreadMark) {
        if (auto* const label = qobject_cast<AirLabel*>(unreadMark->getContent(0))) {
            label->setText(AirStrings::text(AirStrings::Text::TranscriptUnread));
            renamed = true;
        }
    }
    if (chatLineStorage->hasIndexedMessage()) {
        const QString you = AirStrings::text(AirStrings::Text::You);
        const QString unconfirmed = AirStrings::text(AirStrings::Text::AuthorUnconfirmed);
        const ToxPk self = core.getSelfPublicKey();
        for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
            if (!chatLineStorage->contains(i)) {
                continue;
            }
            const ChatLogItem& item = chatLog.at(i);
            if (item.getContentType() == ChatLogItem::ContentType::systemMessage) {
                // The words of a call entry.
                Air::CallEntry call;
                auto* const line = qobject_cast<AirCallLine*>((*chatLineStorage)[i]->getContent(1));
                if (line && Air::callEntryOf(item.getContentAsSystemMessage(), &call)) {
                    line->setText(AirStrings::callEntryText(call));
                    renamed = true;
                }
                // KHANDAQ (30.11.2026, owner task 9): and the words of a system row, its names
                // where the pattern of the language has them.
                auto* const words =
                    qobject_cast<AirSystemLine*>((*chatLineStorage)[i]->getContent(1));
                if (words) {
                    words->setRow(Air::systemRow(item.getContentAsSystemMessage()));
                    renamed = true;
                }
                continue;
            }
            // KHANDAQ (K-01, 29.11.2026): and "Author not confirmed" over a relayed entry.
            const bool nobody = item.isAuthorUnconfirmed();
            if (item.getSender() != self && !nobody) {
                continue;
            }
            if (auto* const label = qobject_cast<AirLabel*>((*chatLineStorage)[i]->getContent(0))) {
                label->setText(nobody ? unconfirmed : you);
                renamed = true;
            }
        }
    }
    if (turned || renamed) {
        forceRelayout();
    }
    // KHANDAQ (names, 01.12.2026): and the names the transcript makes itself, a fallback label
    // ("Member #A1B2C3") and the "You" of a quote of ours, in the new language (NAMES.md §5.2).
    refreshNamedParts();
    // KHANDAQ (29.11.2026, owner): the round button is named in the new language too.
    updateTrailButton();
}

bool ChatWidget::isActiveFileTransfer(ChatLine::Ptr l)
{
    int count = l->getColumnCount();
    for (int i = 0; i < count; ++i) {
        ChatLineContent* content = l->getContent(i);
        ChatLineContentProxy* proxy = qobject_cast<ChatLineContentProxy*>(content);
        if (!proxy)
            continue;

        QWidget* widget = proxy->getWidget();
        FileTransferWidget* transferWidget = qobject_cast<FileTransferWidget*>(widget);
        if (transferWidget && transferWidget->isActive())
            return true;
    }

    return false;
}

void ChatWidget::setTypingNotification()
{
    typingNotification = ChatMessage::createTypingNotification(documentCache, settings, style);
    typingNotification->visibilityChanged(true);
    typingNotification->setVisible(false);
    typingNotification->addToScene(scene);
    updateTypingNotification();
}


void ChatWidget::renderItem(ChatLogIdx idx, const ChatLogItem& item, bool colorizeNames_,
                            ChatLine::Ptr& chatMessage)
{
    ChatMessage::AirLook look = lookOf(idx, item);
    // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): Colored names in groups off puts the author
    // over a run and the name of a quote in the bubble's ink; the tiles keep their tones.
    look.namesInInk = groupChat && !colorizeNames_;

    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message: {
        // KHANDAQ (GRP-09, 10.12.2026): without the reactions of the members hidden here.
        ChatLogMessage chatLogMessage = item.getContentAsMessage();
        chatLogMessage.marks = chatLog.shownMarks(chatLogMessage.marks);

        if (renderMessageRaw(look, item.getDisplayName(), chatLogMessage, chatMessage,
                             documentCache, smileyPack, settings, style)) {
            resizedLines.push_back(chatMessage);
            resizedLater->start();
        }

        break;
    }
    case ChatLogItem::ContentType::fileTransfer: {
        const auto& file = item.getContentAsFile();
        if (!renderAlbum(idx, look, item, chatMessage)) {
            // KHANDAQ (GRP-24): a file of a member says when it was sent (shownTime).
            renderFile(look, file.file, shownTime(file), chatLog.shownMarks(file.marks),
                       chatMessage);
            tellSender(item, look.who, chatMessage);
        }
        break;
    }
    case ChatLogItem::ContentType::systemMessage: {
        const auto& systemMessage = item.getContentAsSystemMessage();

        // A call is an entry of its own: one row per call, with its length or how it went.
        Air::CallEntry call;
        if (Air::callEntryOf(systemMessage, &call)) {
            chatMessage = ChatMessage::createCallEntry(AirStrings::callEntryText(call),
                                                       isOurs(item), systemMessage.timestamp,
                                                       documentCache, settings, style);
            break;
        }
        auto chatMessageType = getChatMessageType(systemMessage);
        chatMessage = ChatMessage::createChatInfoMessage(Air::systemRow(systemMessage),
            chatMessageType, systemMessage.timestamp, documentCache, settings,
            style);
        // KHANDAQ (30.11.2026, owner task 9): a name in it opens the member's menu as their name
        // over a message does.
        openSystemNames(*chatMessage, item);
        break;
    }
    }

    // Whether the line names its author is applyEntryFlags' to say, once its neighbours are drawn.

    // KHANDAQ (0.2.58): in a group the name over someone else's message or file opens their menu.
    if (auto* const author = qobject_cast<AirLabel*>(chatMessage->getContent(0))) {
        author->setOpensMenu(chatMessage->getLayout() == ChatLine::Layout::AirEntry
                             && opensAuthorMenu(item));
    }
    // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the places of an open search stand out
    // in every message drawn that it finds.
    markSearchPlaces(idx, chatMessage);
}

ChatMessage::AirLook ChatWidget::lookOf(ChatLogIdx idx, const ChatLogItem& item) const
{
    ChatMessage::AirLook look;
    // KHANDAQ (26.11.2026): a private message with a member stands apart in the feed of the group,
    // and a mention of our key in it marks a message as one that mentions us.
    Air::PrivateEntry entry;
    if (groupChat && item.getContentType() == ChatLogItem::ContentType::message) {
        entry = chatLog.privateEntry(idx);
        if (!entry.isNull()) {
            look.privateNote = entry.ours ? AirStrings::text(AirStrings::Text::PrivateNoteTo)
                                                .arg(Names::isolate(Names::keptName(
                                                    entry.peerName, entry.peerKey,
                                                    Names::Role::Member)))
                                          : AirStrings::text(AirStrings::Text::PrivateNoteToYou);
        }
        // KHANDAQ (names, 30.11.2026, NAMES.md §4): a mention stands out, and marks a message that
        // mentions us, only by the handle this client gives the member of its key.
        look.mentions = Air::knownMentions(
            Air::readMentions(item.getContentAsMessage().message.content), mentionMembers);
        const QString selfKey = groupSelfKey.toString().toUpper();
        look.mentionsYou = !groupSelfKey.isEmpty()
                           && std::any_of(look.mentions.cbegin(), look.mentions.cend(),
                                          [&selfKey](const Air::Mention& mention) {
                                              return mention.key == selfKey;
                                          });
    }
    look.own = isOurs(item);
    signLook(look, item);
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        // KHANDAQ (02.12.2026, inbox #113): the line over the words of a forward; the label of the
        // key of an author with no name of their own is the one this chat gives them.
        const auto& message = item.getContentAsMessage();
        look.forward = forwardOf(item, messageTypeOf(look, message) == ChatMessage::ACTION).line;
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded picture stands under it as its
        // caption; its file says whom it came from.
        if (isPictureLine(idx)) {
            look.forward = Air::ForwardLine();
        }
    } else if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file, or
        // album, says whom it came from, from its line.
        look.forward = lineOverFile(idx).line;
    }
    if (look.forward.kind == Air::ForwardLine::Kind::AuthorLabel) {
        look.forward.name = Names::shownKeyMark(
            Names::fallbackLabel(item.getSender().toString(),
                                 groupChat ? Names::Role::Member : Names::Role::Contact));
    }
    const bool isSelf = item.getSender() == core.getSelfPublicKey();
    const ChatLogItem::ContentType type = item.getContentType();
    // KHANDAQ (MED-19, 14.12.2026): and a circle of ours in a group, the clock while it waits.
    look.hasMark = isSelf
                   && ((personChat
                        && (type == ChatLogItem::ContentType::message
                            || type == ChatLogItem::ContentType::fileTransfer))
                       || (groupChat
                           && (type == ChatLogItem::ContentType::message || isCircleItem(item))));
    look.status = look.hasMark ? statusOf(item, !entry.isNull()) : Air::EntryStatus::None;
    // KHANDAQ (28.11.2026, inbox #10): a reply to a message deleted here says so. KHANDAQ
    // (29.11.2026, review) Its quote leads only where its head names the message by its time
    // (replyTargetIdx). KHANDAQ (names, 01.12.2026): the quote over an album is its first item's.
    const ChatLogIdx reply = quotingIdx(idx);
    Air::ReplyMeta head;
    const bool named = replyHeadOf(chatLog.at(reply), &head);
    look.quoteNamed = named && head.timeMs > 0;
    look.quoteDeleted = named && quoteDeletedAt(reply, head);
    look.quoted = named ? quotedAuthorAt(reply, head) : Air::QuotedAuthor();
    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a reply to a video message quotes it as
    // a small circle.
    look.quoteCircle = named && quotedCircleAt(reply, head, &look.quoteCirclePath);
    // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): and what it says now, once the message
    // it quotes was edited.
    look.quoteWords = named && !look.quoteDeleted ? quoteWordsAt(reply, head) : QString();
    return look;
}

void ChatWidget::signLook(ChatMessage::AirLook& look, const ChatLogItem& item) const
{
    if (item.getSender() == core.getSelfPublicKey()) {
        look.who = AirStrings::text(AirStrings::Text::You);
        look.tone = Air::youTone;
        // Notes are all yours: a screen reader says no author over them either.
        look.spokenWho = notesChat ? QString() : look.who;
    } else if (item.isAuthorUnconfirmed()) {
        // KHANDAQ (K-01, 29.11.2026, inbox #72): a member relayed it and nothing proved who wrote
        // it: neither the name nor the tone of the author it names, as on the phones.
        look.who = AirStrings::text(AirStrings::Text::AuthorUnconfirmed);
        look.tone = -1;
        look.spokenWho = look.who;
    } else {
        // KHANDAQ (0.2.63): an author a group relayed an entry of before it knew them has no name
        // yet: the start of their key stands for them until it does (ChatHistory::nameUnnamedAuthors).
        const QString key = item.getSender().toString();
        const QString name = groupChat && Air::authorUnnamed(item.getDisplayName(), key)
                                 ? Air::unnamedAuthorName(key)
                                 : item.getDisplayName();
        look.who = Names::shownKeyMark(Air::authorName(name, personChat));
        look.tone = Air::toneIndex(key);
        look.role = roleWordOf(item.getSender());
        look.spokenWho = name;
    }
}

QString ChatWidget::roleWordOf(const ToxPk& key) const
{
    if (!groupChat || mentionMembers.isEmpty()) {
        return QString();
    }
    const QString memberKey = key.toString().toUpper();
    const auto member = std::find_if(mentionMembers.cbegin(), mentionMembers.cend(),
                                     [&memberKey](const Air::GroupMember& one) {
                                         return one.publicKey == memberKey;
                                     });
    const bool stands = member != mentionMembers.cend()
                        && (member->role == Air::GroupRole::Founder
                            || member->role == Air::GroupRole::Moderator);
    return stands ? AirStrings::groupRoleText(member->role) : QString();
}

bool ChatWidget::showTile(ChatLine& line, const ChatLogItem& item, bool shown) const
{
    const bool changed = line.setTileShown(shown);
    AirTileItem* const tile = line.tileItem();
    if (!tile) {
        return changed;
    }
    AirTile::Face face;
    if (item.isAuthorUnconfirmed()) {
        face.kind = AirTile::Kind::Unconfirmed;
    } else {
        ChatMessage::AirLook look;
        signLook(look, item);
        face.title = look.who;
        face.tone = look.tone;
        face.photo = memberPhotos.value(item.getSender().toString().toUpper());
    }
    tile->setFace(face);
    tile->setOpensMenu(opensAuthorMenu(item));
    return changed;
}

bool ChatWidget::isOurKeyTail(const QString& tail) const
{
    // By the key of our profile, the one the group knows us by or one it knew us by before.
    bool ours = tail == Air::keyTail(core.getSelfPublicKey().toString())
                || (!groupSelfKey.isEmpty() && tail == Air::keyTail(groupSelfKey.toString()));
    for (const ToxPk& previous : groupPreviousKeys) {
        ours = ours || tail == Air::keyTail(previous.toString());
    }
    return ours;
}

bool ChatWidget::isOurKey(const ToxPk& key) const
{
    return notesChat || key == core.getSelfPublicKey()
           || (groupChat
               && ((!groupSelfKey.isEmpty() && key == groupSelfKey)
                   || groupPreviousKeys.contains(key)));
}

ChatLogIdx ChatWidget::quotingIdx(ChatLogIdx idx) const
{
    const Air::Album::Grid* const album = albums->gridAt(idx);
    return album && !album->items.isEmpty() && album->items.at(0) >= 0
               ? ChatLogIdx(static_cast<size_t>(album->items.at(0)))
               : idx;
}

Air::QuotedAuthor ChatWidget::replyAuthorOf(const QString& keyEnd) const
{
    return replyAuthors && !keyEnd.isEmpty() ? replyAuthors(keyEnd) : Air::QuotedAuthor();
}

QVector<Air::ReplyNear> ChatWidget::nearbyOf(ChatLogIdx reply, qint64 timeMs) const
{
    QVector<Air::ReplyNear> nearby;
    // A head without a time names no message (replyTargetIdx).
    if (timeMs <= 0) {
        return nearby;
    }
    const ToxPk self = core.getSelfPublicKey();
    const ToxPk ourKey = groupSelfKey.isEmpty() ? self : groupSelfKey;
    const Kind kind = personChat ? Kind::Person : notesChat ? Kind::Notes : Kind::Group;
    // As far on as the captions of the photos among them may stand (inbox #109).
    constexpr qint64 captionsMs = Air::replySameTimeMs + Air::captionWindowMs;
    for (const DatedEntry& entry : entriesSaying(chatLog, kind, timeMs - Air::replySameTimeMs,
                                                 timeMs + captionsMs, anyEntry, self,
                                                 groupSelfKey)) {
        if (entry.row.distanceTo(timeMs) > Air::replySameTimeMs
            || placeIs(chatLog, entry.place, reply)) {
            continue;
        }
        Air::ReplyNear one;
        one.row = entry.row;
        one.ours = isOurKey(entry.sender);
        one.authorKey = (one.ours ? ourKey : entry.sender).toString();
        one.confirmed = entry.confirmed;
        one.toAll = entry.toAll;
        one.file = entry.part.file;
        one.fileName = entry.fileName;
        one.ofAlbum = entry.ofAlbum;
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 6): a photo or a video, as a quote
        // names it without a caption, and its time as a deletion here is dated.
        if (entry.part.file && !entry.circle && (entry.ofAlbum || entry.pictured)) {
            one.pictureLabel = entry.ofAlbum
                                   ? AirStrings::albumText(entry.albumTag.count, entry.albumTag.videos)
                                   : AirStrings::quotedFileWords(entry.fileName);
            one.albumHasCaption = entry.ofAlbum && entry.albumTag.hasCaption;
        }
        one.timeMs = entry.row.sentMs;
        if (!one.ours) {
            // By the whole key; an author who is not here by the name over their entry (signLook).
            const Air::QuotedAuthor author = replyAuthorOf(one.authorKey);
            const bool unnamed =
                groupChat && Air::authorUnnamed(entry.displayName, one.authorKey);
            one.name =
                author.kind == Air::QuotedAuthor::Kind::Person
                    ? author.name
                    : Air::quotedName(unnamed ? Air::unnamedAuthorName(one.authorKey)
                                              : entry.displayName,
                                      QString(), one.authorKey,
                                      Names::fallbackLabel(one.authorKey,
                                                           personChat ? Names::Role::Contact
                                                                      : Names::Role::Member));
        }
        nearby.append(one);
    }
    return nearby;
}

ChatWidget::QuoteFound& ChatWidget::quoteFoundAt(ChatLogIdx idx, const Air::ReplyMeta& head) const
{
    QuoteFound& found = quotesFound[idx.get()];
    const Air::ReplyMeta& known = found.head;
    if (known.timeMs != head.timeMs || known.authorKey != head.authorKey
        || known.authorName != head.authorName || known.words != head.words
        || known.localId != head.localId) {
        found = QuoteFound();
        found.head = head;
    }
    return found;
}

Air::QuotedAuthor ChatWidget::quotedAuthorAt(ChatLogIdx idx, const Air::ReplyMeta& head) const
{
    const QuoteFound& known = quoteFoundAt(idx, head);
    if (known.authorKnown) {
        return known.author;
    }
    bool read = false;
    Air::ReplyChat chat;
    chat.isOurs = [this](const QString& tail) { return isOurKeyTail(tail); };
    chat.personOf = [this](const QString& tail) { return replyAuthorOf(tail); };
    chat.nearby = [this, idx, &head, &read] {
        read = true;
        return nearbyOf(idx, head.timeMs);
    };
    const ChatLogItem& item = chatLog.at(idx);
    const bool ourReply = isOurs(item) && !item.isAuthorUnconfirmed();
    const Air::QuotedAuthor author = Air::quotedAuthor(head, chat, ourReply);
    // What was found without the history is as quickly found again.
    if (read) {
        QuoteFound& found = quoteFoundAt(idx, head);
        found.author = author;
        found.authorKnown = true;
    }
    return author;
}

bool ChatWidget::quotedCircleAt(ChatLogIdx idx, const Air::ReplyMeta& head, QString* path) const
{
    path->clear();
    // A head without a time names no message (replyTargetIdx).
    if (head.timeMs <= 0) {
        return false;
    }
    const QuoteFound& known = quoteFoundAt(idx, head);
    if (known.circleKnown) {
        *path = known.circlePath;
        return known.circle;
    }
    // Among the entries dated near the time it names, as the author of a quote is found (nearbyOf):
    // nothing loads for it.
    const Kind kind = personChat ? Kind::Person : notesChat ? Kind::Notes : Kind::Group;
    constexpr qint64 captionsMs = Air::replySameTimeMs + Air::captionWindowMs;
    QVector<Air::ReplyRow> rows;
    std::vector<DatedEntry> candidates;
    for (const DatedEntry& entry :
         entriesSaying(chatLog, kind, head.timeMs - Air::replySameTimeMs, head.timeMs + captionsMs,
                       anyEntry, core.getSelfPublicKey(), groupSelfKey)) {
        if (entry.row.distanceTo(head.timeMs) <= Air::replySameTimeMs
            && !placeIs(chatLog, entry.place, idx)) {
            rows.append(entry.row);
            candidates.push_back(entry);
        }
    }
    const int best = Air::findReplyTarget(rows, head);
    QuoteFound& found = quoteFoundAt(idx, head);
    found.circleKnown = true;
    found.circle = best >= 0 && candidates[static_cast<size_t>(best)].circle;
    found.circlePath = found.circle ? candidates[static_cast<size_t>(best)].circlePath : QString();
    *path = found.circlePath;
    return found.circle;
}

Air::EntryStatus ChatWidget::statusOf(const ChatLogItem& item, bool privateEntry) const
{
    // KHANDAQ (0.2.57): a read receipt of the person marks every one of our messages and files up
    // to the time of the one it names (Air::seenStatus).
    const auto seen = [this](const QDateTime& time) {
        return personChat && seenUpToMs >= 0 && time.toMSecsSinceEpoch() <= seenUpToMs;
    };
    if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const ChatLogFile& file = item.getContentAsFile();
        if (groupChat) {
            // KHANDAQ (MED-19, 14.12.2026): a circle of ours, the clock while it waits.
            return isCircleItem(item) ? Air::groupCircleStatus(file.file.status)
                                      : Air::EntryStatus::None;
        }
        // Two checks once the person has all of it, a clock while it waits or moves.
        return Air::seenStatus(Air::fileStatus(file.file, personOnline), seen(file.timestamp));
    }
    if (item.getContentType() != ChatLogItem::ContentType::message) {
        return Air::EntryStatus::None;
    }
    const MessageState state = item.getContentAsMessage().state;
    if (groupChat) {
        // KHANDAQ (30.11.2026): two checks once a member confirmed it, as on the phones.
        return Air::groupTextStatus(state == MessageState::pending, state == MessageState::broken,
                                    privateEntry, item.getContentAsMessage().confirmers.size());
    }
    // toxcore takes a message as soon as the person is online, so a pending one has left this
    // computer then: there is no "sending" state on the desktop.
    return Air::seenStatus(Air::directTextStatus(false, state == MessageState::complete,
                                                 state == MessageState::broken, true, personOnline),
                           seen(item.getContentAsMessage().message.timestamp));
}

Air::EntryStatus ChatWidget::markAt(ChatLogIdx idx) const
{
    if (!personChat || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()
        || !chatLog.isShown(idx)) {
        return Air::EntryStatus::None;
    }
    const ChatLogItem& item = chatLog.at(idx);
    const ChatLogItem::ContentType type = item.getContentType();
    if (item.getSender() != core.getSelfPublicKey()
        || (type != ChatLogItem::ContentType::message
            && type != ChatLogItem::ContentType::fileTransfer)) {
        return Air::EntryStatus::None;
    }
    return statusOf(item, false);
}

bool ChatWidget::isCollapsedAt(ChatLogIdx idx) const
{
    if (!chatLog.isShown(idx) || albums->hides(idx) || isBareFileLine(idx)) {
        return true;
    }
    if (!personChat || personOnline) {
        return false;
    }
    // While the person is offline, our messages waiting for them are in the tray instead.
    const ChatLogItem& item = chatLog.at(idx);
    return item.getContentType() == ChatLogItem::ContentType::message
           && item.getSender() == core.getSelfPublicKey()
           && item.getContentAsMessage().state == MessageState::pending;
}

namespace {
/** The file entry of a line, or null for a line of another kind. */
FileTransferWidget* fileEntryOf(const ChatLine& line)
{
    auto* const proxy = qobject_cast<ChatLineContentProxy*>(line.getContent(1));
    return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
}

/** KHANDAQ (30.11.2026): the grid of an album a line draws, or null for a line of another kind. */
AirAlbumGrid* albumGridOf(const ChatLine& line)
{
    auto* const proxy = qobject_cast<ChatLineContentProxy*>(line.getContent(1));
    return proxy ? qobject_cast<AirAlbumGrid*>(proxy->getWidget()) : nullptr;
}

/** KHANDAQ (#102): what the mark of a line says; None for a line without one. */
Air::EntryStatus markOf(const ChatLine& line)
{
    const auto* const mark = qobject_cast<AirMark*>(line.getContent(3));
    return mark ? mark->getStatus() : Air::EntryStatus::None;
}
} // namespace

void ChatWidget::chooseCircleAutoplay()
{
    QVector<double> shares;
    QStringList paths;
    const bool shown = isVisible() && !window()->isMinimized();
    const QRectF view = getVisibleRect();
    for (const ChatLine::Ptr& line : (shown ? visibleLines : QList<ChatLine::Ptr>())) {
        FileTransferWidget* const entry = fileEntryOf(*line);
        if (!entry || !entry->isCircle() || entry->circlePath().isEmpty()) {
            continue;
        }
        const QGraphicsProxyWidget* const proxy = entry->graphicsProxyWidget();
        const QRectF box = proxy ? proxy->sceneBoundingRect() : QRectF();
        const QRectF seen = box.intersected(view);
        const double whole = box.width() * box.height();
        shares.append(whole > 0 ? seen.width() * seen.height() / whole : 0.0);
        paths.append(entry->circlePath());
    }
    AirCirclePlayer& player = AirCirclePlayer::instance();
    const AirCirclePlayer::SystemAsks asked = player.systemAsks();
    Air::VideoMessage::AutoplayConditions now;
    now.reducedMotion = asked.reducedMotion;
    now.powerSaver = asked.powerSaver;
    now.windowActive = window()->isActiveWindow();
    const int pick = Air::VideoMessage::autoplayChoice(shares, now);
    if (pick >= 0) {
        player.setAutoplay(paths.at(pick));
        return;
    }
    // None of this chat: one of it that autoplayed stops; one of another chat is not this one's.
    const QString autoplaying = player.autoplaying();
    if (!autoplaying.isEmpty() && (paths.contains(autoplaying) || !shown)) {
        stopOwnCircles();
    }
}

void ChatWidget::stopOwnCircles()
{
    AirCirclePlayer& player = AirCirclePlayer::instance();
    for (const ChatLine::Ptr& line : visibleLines) {
        FileTransferWidget* const entry = fileEntryOf(*line);
        const QString path = entry && entry->isCircle() ? entry->circlePath() : QString();
        if (!path.isEmpty() && player.mode(path) != AirCirclePlayer::Mode::Rest) {
            player.stop(path);
        }
    }
}

namespace {
/** KHANDAQ (task 29): how long after a turn of the wheel the person may still be scrolling. */
constexpr qint64 handScrollQuietMs = 300;

/** KHANDAQ (task 29, docs/PLAY-NEXT.md section 1): where the bytes of a file are, for a chain. */
Air::PlayNext::Bytes chainBytesOf(const ToxFile& file)
{
    using Air::PlayNext::Bytes;
    // Ours are here, even when sending them failed.
    if (file.direction == ToxFile::SENDING) {
        return Bytes::Here;
    }
    switch (file.status) {
    case ToxFile::FINISHED:
        return Bytes::Here;
    case ToxFile::TRANSMITTING:
        return Bytes::Coming;
    case ToxFile::PAUSED:
        // Paused by its sender or its connection, it goes on by itself; paused here, not.
        return file.pauseStatus.localPaused() ? Bytes::Stopped : Bytes::Coming;
    case ToxFile::INITIALIZING:
        // An offer that waits for Accept, Download or Show: one that comes by itself is accepted
        // as it is offered.
        return Bytes::Tap;
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
        break;
    }
    return Bytes::Stopped;
}
} // namespace

void ChatWidget::followPlayer(const QString& path, bool playsNow)
{
    if (path.isEmpty()) {
        return;
    }
    if (!playsNow) {
        // Paused, stopped or ended: an end is told right after (playedToEnd).
        if (path == chain.playing) {
            chain.playing.clear();
        }
        return;
    }
    if (path == chain.playing) {
        return;
    }
    // A start or a resume, by the person or by the chain: a chain from it, and a wait for another
    // one ends.
    endChainWait();
    ++chain.generation;
    chain.playing = path;
    chain.last = path;
    chain.cut = false;
    chain.ours = chainEntryOf(path, &chain.idx);
}

void ChatWidget::cutChain()
{
    chain.cut = true;
    ++chain.generation;
    endChainWait();
}

void ChatWidget::endChainWait()
{
    chain.waiting = false;
    chainWait->stop();
}

void ChatWidget::playedToEnd(const QString& path, qint64 seekLeftMs)
{
    if (path.isEmpty() || path != chain.last || !chain.ours) {
        return;
    }
    chain.ours = false;
    const bool open = openForChain() && !chain.cut;
    if (!Air::PlayNext::goesOn(Air::PlayNext::How::End, seekLeftMs, open)) {
        return;
    }
    const ChatLogIdx ended = chain.idx;
    // Deleted as it played, or gone from the log: the chain ends.
    if (ended < chatLog.getFirstIdx() || ended >= chatLog.getNextIdx() || !chatLog.isShown(ended)) {
        return;
    }
    chain.endedSeen = false;
    chain.endedFocused = false;
    if (chatLineStorage->contains(ended)) {
        if (const ChatLine::Ptr& line = (*chatLineStorage)[ended]) {
            const QRectF box = line->sceneBoundingRect();
            const QRectF view = mapToScene(viewport()->rect()).boundingRect();
            chain.endedSeen = Air::PlayNext::isSeen(Air::PlayNext::Span{box.top(), box.bottom()},
                                                    Air::PlayNext::Span{view.top(), view.bottom()});
            if (FileTransferWidget* const entry = fileEntryOf(*line)) {
                chain.endedFocused = entry->playerHasFocus();
            }
        }
    }
    // The first voice note or circle below, in the order the log shows, in the log as it stands.
    for (DisplayPos pos = displayOrder->clampedAdd(displayOrder->posOf(ended), 1);
         pos < displayOrder->end(); ++pos) {
        const ChatLogIdx idx = displayOrder->idxAt(pos);
        switch (Air::PlayNext::stepAt(chainRowOf(idx))) {
        case Air::PlayNext::Step::Pass:
            continue;
        case Air::PlayNext::Step::Play:
            startChained(idx);
            return;
        case Air::PlayNext::Step::Wait:
            chain.waiting = true;
            chain.waitIdx = idx;
            chainWait->start();
            return;
        case Air::PlayNext::Step::End:
            return;
        }
    }
}

bool ChatWidget::chainEntryOf(const QString& path, ChatLogIdx* idx) const
{
    if (!chatLineStorage->hasIndexedMessage()) {
        return false;
    }
    for (const ChatLogIdx at : chatLineStorage->entries()) {
        const ChatLine::Ptr& line = (*chatLineStorage)[at];
        FileTransferWidget* const entry = line ? fileEntryOf(*line) : nullptr;
        if (!entry) {
            continue;
        }
        // A voice note by its name, a circle by its tile: an audio file starts no chain.
        const bool chained = entry->isCircle()
                                 ? entry->circlePath() == path
                                 : Air::isVoiceNote(entry->file().fileName)
                                       && entry->file().filePath == path;
        if (chained) {
            *idx = at;
            return true;
        }
    }
    return false;
}

Air::PlayNext::Row ChatWidget::chainRowOf(ChatLogIdx idx) const
{
    using Air::PlayNext::Kind;
    Air::PlayNext::Row row;
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        row.kind = Kind::Service;
        return row;
    }
    // A message the log does not show: a hidden member's, deleted, or cancelled.
    row.hidden = !chatLog.isShown(idx);
    const ChatLogItem& item = chatLog.at(idx);
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        row.kind = Kind::Text;
        return row;
    case ChatLogItem::ContentType::systemMessage:
        row.kind = Kind::Service;
        return row;
    case ChatLogItem::ContentType::fileTransfer:
        break;
    }
    const ToxFile& file = item.getContentAsFile().file;
    switch (Air::fileKindOf(file.fileName, static_cast<qint64>(file.progress.getFileSize()),
                            file.resumeFileId)) {
    case Air::FileKind::Voice:
        row.kind = Kind::Voice;
        break;
    case Air::FileKind::Circle:
        // A build that reads no video shows it as the video it is (FileTransferWidget).
        row.kind = AirVideoFrame::canRead() ? Kind::Circle : Kind::Video;
        break;
    case Air::FileKind::Video:
        row.kind = Kind::Video;
        break;
    case Air::FileKind::Photo:
        row.kind = Kind::Photo;
        break;
    case Air::FileKind::File:
        // An audio file too: it has its own player and is not chained.
        row.kind = Kind::File;
        break;
    }
    row.bytes = chainBytesOf(file);
    return row;
}

bool ChatWidget::openForChain() const
{
    const QWidget* const top = window();
    return isVisible() && top && !top->isMinimized();
}

bool ChatWidget::scrolledByHand() const
{
    return verticalScrollBar()->isSliderDown()
           || selectionScrollDir != AutoScrollDirection::NoDirection
           || (lastWheel.isValid() && lastWheel.elapsed() < handScrollQuietMs);
}

void ChatWidget::checkChainWait()
{
    if (!chain.waiting) {
        return;
    }
    if (!openForChain()) {
        endChainWait();
        return;
    }
    const Air::PlayNext::Step step = Air::PlayNext::stepAt(chainRowOf(chain.waitIdx));
    if (step == Air::PlayNext::Step::Wait) {
        return;
    }
    // Whole: it plays; stopped, or gone from the log: the chain ends at it.
    const ChatLogIdx idx = chain.waitIdx;
    endChainWait();
    if (step == Air::PlayNext::Step::Play) {
        startChained(idx);
    }
}

void ChatWidget::startChained(ChatLogIdx idx)
{
    const int generation = chain.generation;
    reachIdx(idx, [this, generation](const ChatLine::Ptr& line) { playChained(line, generation); });
}

void ChatWidget::playChained(const ChatLine::Ptr& line, int generation)
{
    // Anything that came since the end (a start, a cut) has the last word.
    if (generation != chain.generation || !line || choosing || !openForChain()) {
        return;
    }
    FileTransferWidget* const entry = fileEntryOf(*line);
    if (!entry) {
        return;
    }
    const bool circle = entry->isCircle();
    const ToxFile& file = entry->file();
    const QString path = circle ? entry->circlePath() : file.filePath;
    if (path.isEmpty()) {
        return;
    }
    // Section 6: the log follows only a person who follows, taking a circle at the size it plays at.
    updateSceneRect();
    const QRectF view = mapToScene(viewport()->rect()).boundingRect();
    QRectF box = line->sceneBoundingRect();
    if (circle && entry->circleTile()) {
        box.setBottom(box.bottom()
                      + qMax(0, Air::VideoMessage::grownSide - entry->circleTile()->side()));
    }
    const Air::PlayNext::Follow follow = Air::PlayNext::follow(
        Air::PlayNext::Span{view.top(), view.bottom()}, chain.endedSeen,
        Air::PlayNext::Span{box.top(), box.bottom()}, circle, scrolledByHand(),
        AirStyle::instance().reducedMotion());
    // A circle plays in its tile only: one out of view ends the chain at it.
    if (!follow.plays) {
        return;
    }
    if (follow.move) {
        scrollChainTo(follow.top, follow.animate);
    }
    const bool focused = chain.endedFocused;
    // As a tap would play it (section 5): a voice note from its start at the speed of the notes, a
    // circle from its start with sound, grown, at 1x.
    if (circle) {
        AirCirclePlayer::instance().toggle(path, file.resumeFileId,
                                           file.direction == ToxFile::RECEIVING);
    } else {
        AirVoicePlayer::instance().toggle(path);
    }
    sayNext(circle);
    // Section 7: the keyboard focus goes with it, so Space pauses what plays.
    if (focused) {
        entry->focusPlayer();
    }
}

void ChatWidget::scrollChainTo(qreal top, bool animate)
{
    if (chainScroll) {
        chainScroll->stop();
    }
    QScrollBar* const bar = verticalScrollBar();
    const qreal now = mapToScene(viewport()->rect()).boundingRect().top();
    const int target = qBound(bar->minimum(), bar->value() + qRound(top - now), bar->maximum());
    restsOnUnread = false;
    if (!animate || target == bar->value()) {
        // With reduced motion a placement, with no motion.
        bar->setValue(target);
        return;
    }
    const AirStyle& air = AirStyle::instance();
    auto* const motion = new QVariantAnimation(this);
    motion->setStartValue(bar->value());
    motion->setEndValue(target);
    motion->setDuration(air.duration(AirTokens::Motion::layout));
    motion->setEasingCurve(air.easeStandard());
    connect(motion, &QVariantAnimation::valueChanged, bar,
            [bar](const QVariant& value) { bar->setValue(value.toInt()); });
    chainScroll = motion;
    motion->start(QAbstractAnimation::DeleteWhenStopped);
}

void ChatWidget::sayNext(bool circle)
{
    // As a toast reaches a screen reader (QAccessible::Alert), with nothing shown: a label with no
    // text and no size to speak of, its name the words.
    if (!chainWords) {
        chainWords = new QLabel(this);
        chainWords->setObjectName(QStringLiteral("playNextWords"));
        chainWords->setAttribute(Qt::WA_TransparentForMouseEvents);
        chainWords->setFocusPolicy(Qt::NoFocus);
        chainWords->setGeometry(0, 0, 1, 1);
    }
    chainWords->setAccessibleName(AirStrings::text(circle ? AirStrings::Text::PlayNextVideo
                                                          : AirStrings::Text::PlayNextVoice));
    chainWords->show();
    QAccessibleEvent alert(chainWords, QAccessible::Alert);
    QAccessible::updateAccessibility(&alert);
}

size_t ChatWidget::applyEntryFlags()
{
    captions.clear();
    const size_t count = chatLineStorage->size();
    if (!chatLineStorage->hasIndexedMessage()) {
        return count;
    }

    std::map<const ChatLine*, ChatLogIdx> idxOf;
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (chatLineStorage->contains(i)) {
            idxOf.insert({(*chatLineStorage)[i].get(), i});
        }
    }

    size_t firstMoved = count;
    const auto moved = [&firstMoved](size_t position) {
        firstMoved = std::min(firstMoved, position);
    };

    // The day mark folds away with the last entry of its day that the log shows.
    size_t dayPosition = count;
    bool dayHasEntries = false;
    const auto closeDay = [&]() {
        if (dayPosition < count && (*chatLineStorage)[dayPosition]->setCollapsed(!dayHasEntries)) {
            moved(dayPosition);
        }
    };

    // KHANDAQ (01.12.2026, #102): what stands one under another, the days and the unread mark among
    // them, for the runs of bubbles.
    struct Standing
    {
        AirBubble::RunEntry entry;
        /** Null for a mark, which has no place in a run. */
        ChatLine* line;
        size_t position;
        ChatLogIdx idx;
    };
    AirBubble::RunEntry mark;
    mark.stands = AirBubble::Stands::Mark;
    std::vector<Standing> standing;
    standing.reserve(count + 1);

    for (size_t position = 0; position < count; ++position) {
        ChatLine* line = (*chatLineStorage)[position].get();
        if (line->getLayout() == ChatLine::Layout::AirDay) {
            closeDay();
            dayPosition = position;
            dayHasEntries = false;
            standing.push_back({mark, nullptr, position, ChatLogIdx{0}});
            continue;
        }
        const auto found = idxOf.find(line);
        if (found == idxOf.end()) {
            continue;
        }

        const ChatLogIdx idx = found->second;
        const bool collapsed = isCollapsedAt(idx);
        if (line->setCollapsed(collapsed)) {
            moved(position);
        }
        // KHANDAQ (01.12.2026, #102): a line drawn anew is as chosen as its message.
        line->setChosen(chosen.count(idx) != 0);
        if (collapsed) {
            continue;
        }
        dayHasEntries = true;

        const ChatLogItem& item = chatLog.at(idx);
        const bool isSelf = item.getSender() == core.getSelfPublicKey();
        const ChatLogItem::ContentType type = item.getContentType();
        if (unreadMark && idx == unreadIdx) {
            standing.push_back({mark, nullptr, position, ChatLogIdx{0}});
        }
        standing.push_back({runEntryOf(*line, item), line, position, idx});
        if (personChat && isSelf
            && (type == ChatLogItem::ContentType::message
                || type == ChatLogItem::ContentType::fileTransfer)
            && static_cast<ChatMessage*>(line)->setStatus(statusOf(item, false))) {
            moved(position);
        }
    }
    closeDay();

    // KHANDAQ (#102): the words under a photo are its caption, in its bubble, when nothing else
    // stands between the two, as their own quote, and one fill is right for both.
    const auto saysNothing = [](const ChatLineContent* part) {
        return !part || part->getSpokenText().isEmpty();
    };
    const auto isCaptioned = [this, &saysNothing](const Standing& photo, const Standing& words) {
        return fileEntryOf(*photo.line) && photo.line->bubbleFill() == words.line->bubbleFill()
               && saysNothing(words.line->quotePart()) && saysNothing(words.line->forwardPart())
               && isCaptionOf(photo.idx, words.idx);
    };
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    for (size_t i = 0; i < standing.size(); ++i) {
        const Standing& here = standing[i];
        if (!here.line) {
            continue;
        }
        const Standing* const above = i > 0 ? &standing[i - 1] : nullptr;
        const Standing* const below = i + 1 < standing.size() ? &standing[i + 1] : nullptr;
        const AirBubble::Place place =
            AirBubble::placeOf(here.entry, above ? &above->entry : nullptr,
                               below ? &below->entry : nullptr, rightToLeft);
        if (here.line->setRunPlace(place)) {
            moved(here.position);
        }
        const bool captioned = place.joinsBelow && below && isCaptioned(here, *below);
        if (captioned) {
            captions[here.idx] = below->idx;
        }
        const Air::EntryStatus state = markOf(*here.line);
        const bool tellsMark =
            captioned && (state == Air::EntryStatus::None || state == markOf(*below->line));
        const bool captionMoved = here.line->setCaptionOfAbove(
            place.joinsAbove && above && isCaptioned(*above, here));
        if (here.line->setCaptionBelow(captioned, tellsMark) || captionMoved) {
            moved(here.position);
        }
        // In a group the first bubble of a run of someone else names them; with one person, and
        // over ours, the side says who wrote it. KHANDAQ (inbox #44): a photo's caption stands in
        // the photo's run.
        const bool theirs = groupChat && !here.entry.own
                            && here.line->getLayout() == ChatLine::Layout::AirEntry;
        const bool named = theirs && !place.joinsAbove
                           && !(above && above->line && isCaptionOf(above->idx, here.idx));
        if (here.line->setAuthorShown(named)) {
            moved(here.position);
        }
        // And the last one has their tile beside it, whose column the others of them leave empty.
        const ChatLogItem& item = chatLog.at(here.idx);
        const bool written = item.getContentType() != ChatLogItem::ContentType::systemMessage;
        const bool columnMoved = here.line->setTileColumn(theirs);
        if (showTile(*here.line, item, theirs && written && !place.joinsBelow) || columnMoved) {
            moved(here.position);
        }
    }
    // KHANDAQ (01.12.2026, inbox #102): the message of the open menu may be drawn by another line
    // now, or be gone.
    refreshMenuTint();
    return firstMoved;
}

void ChatWidget::refreshEntries()
{
    const size_t firstMoved = applyEntryFlags();
    if (firstMoved >= chatLineStorage->size()) {
        return;
    }
    const bool stickToBtm = stickToBottom();
    layout(static_cast<int>(firstMoved), static_cast<int>(chatLineStorage->size()), useableWidth());
    updateSceneRect();
    // KHANDAQ (beta ideas 2026-11-20): as for a photo that grew (layoutResizedLines).
    if (restsOnUnread) {
        restOnUnread();
    } else if (stickToBtm) {
        scrollToBottom();
    }
    checkVisibility();
    updateTypingNotification();
    updateMultiSelectionRect();
}

void ChatWidget::setPersonOnline(bool online)
{
    if (personOnline == online) {
        return;
    }
    personOnline = online;
    refreshEntries();
    refreshFileEntries();
}

void ChatWidget::setNetwork(Air::NetworkState state)
{
    if (network == state) {
        return;
    }
    network = state;
    refreshFileEntries();
}

void ChatWidget::setSeenUpTo(qint64 timeMs)
{
    if (seenUpToMs == timeMs) {
        return;
    }
    seenUpToMs = timeMs;
    refreshEntries();
}

void ChatWidget::setPersonName(const QString& name)
{
    if (personName == name) {
        return;
    }
    personName = name;
    refreshFileEntries();
}

void ChatWidget::tellSender(const ChatLogItem& item, const QString& name, const ChatLine::Ptr& line)
{
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): in a group a file says why it stopped by
    // the member who sent it.
    if (personChat || !line) {
        return;
    }
    if (FileTransferWidget* const entry = fileEntryOf(*line)) {
        entry->setSender(name, !memberOnline || memberOnline(item.getSender()));
    }
}

void ChatWidget::setMemberOnline(std::function<bool(const ToxPk& member)> isOnline)
{
    memberOnline = std::move(isOnline);
    refreshSenders();
}

void ChatWidget::setQuickReaction(std::function<bool(ChatLogIdx idx)> react)
{
    quickReaction = std::move(react);
}

namespace {
/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.3): the part of a file's entry or an album at
 * at, in the coordinates of the widget the line shows them in.
 */
Air::QuickReaction::Part partOfWidgetAt(const QWidget& widget, const QPoint& at)
{
    using Part = Air::QuickReaction::Part;
    if (const auto* const grid = qobject_cast<const AirAlbumGrid*>(&widget)) {
        if (!grid->linkAt(at).isEmpty()) {
            return Part::Link;
        }
        // The words of its caption, and the room around the cells, are the bubble's.
        return grid->cellAt(at) >= 0 ? Part::Picture : Part::Words;
    }
    const auto* const file = qobject_cast<const FileTransferWidget*>(&widget);
    if (!file) {
        return Part::Words;
    }
    // A video message is its round tile, all of it.
    if (file->circleTile()) {
        return Part::Circle;
    }
    for (const QWidget* child = widget.childAt(at); child && child != &widget;
         child = child->parentWidget()) {
        // The player of a voice note is a control from its button to its wave.
        if (qobject_cast<const QAbstractButton*>(child) || qobject_cast<const AirVoiceNote*>(child)) {
            return Part::Button;
        }
        if (child->objectName() == QLatin1String("filePreview")) {
            return Part::Picture;
        }
    }
    return Part::FileRow;
}
} // namespace

Air::QuickReaction::Part ChatWidget::quickReactionPartAt(QPointF scenePos, ChatLogIdx* idx) const
{
    using Part = Air::QuickReaction::Part;
    const ChatLine::Ptr line = findLineByPosY(scenePos.y());
    if (!line || line->isCollapsed() || line->getLayout() != ChatLine::Layout::AirEntry
        || !line->showsAt(scenePos) || !idxOfLine(line, *idx)) {
        return Part::None;
    }
    // What a click opens first, as the press and the release of the transcript find it.
    ChatLogIdx other{0};
    if (authorNameAt(scenePos, other)) {
        return Part::Name;
    }
    if (!mentionAt(scenePos).isEmpty()) {
        return Part::Mention;
    }
    if (quoteAt(scenePos, other)) {
        return Part::Quote;
    }
    if (readMoreAt(scenePos)) {
        return Part::ReadMore;
    }
    ChatLineContent* const content = line->getContent(scenePos);
    if (!content) {
        // The bubble around the words, or the plate the meta of a large emoji stands on.
        const AirBubbleItem* const plate = line->plateItem();
        return plate && plate->isVisible() && plate->box().contains(scenePos) ? Part::Meta
                                                                               : Part::Words;
    }
    // A quote that leads nowhere is a quote still; the chips stand under the bubble.
    if (content == line->quotePart()) {
        return Part::Quote;
    }
    if (content == line->notesPart()) {
        const auto* const notes = qobject_cast<const AirEntryNotes*>(content);
        const QPointF at = content->mapFromScene(scenePos);
        if (notes) {
            for (const QRectF& chip : notes->plates()) {
                if (chip.contains(at)) {
                    return Part::Chip;
                }
            }
        }
        return Part::None;
    }
    if (const auto* const text = qobject_cast<const Text*>(content)) {
        if (!text->anchorAt(scenePos).isEmpty()) {
            return Part::Link;
        }
        return line->isLargeEmoji() ? Part::LargeEmoji : Part::Words;
    }
    if (const auto* const author = qobject_cast<const AirAuthorName*>(content)) {
        return author->textRect().contains(author->mapFromScene(scenePos)) ? Part::Name
                                                                           : Part::Words;
    }
    if (qobject_cast<const AirMark*>(content)) {
        return Part::Meta;
    }
    // The time, and "edited" before it (ChatMessage puts them in its third part).
    if (content == line->getContent(2)) {
        if (const auto* const time = qobject_cast<const AirLabel*>(content)) {
            return time->leadRect().contains(time->mapFromScene(scenePos)) ? Part::Edited
                                                                            : Part::Meta;
        }
    }
    if (qobject_cast<const AirLocationCard*>(content)) {
        return Part::Location;
    }
    if (const auto* const proxy = qobject_cast<const ChatLineContentProxy*>(content)) {
        const QWidget* const widget = proxy->getWidget();
        const QGraphicsProxyWidget* const shown = widget ? widget->graphicsProxyWidget() : nullptr;
        if (shown) {
            return partOfWidgetAt(*widget, shown->mapFromScene(scenePos).toPoint());
        }
        return Part::FileRow;
    }
    // The line over a forward, the note of a private message: words of the bubble.
    return Part::Words;
}

void ChatWidget::refreshSenders()
{
    if (personChat || !memberOnline) {
        return;
    }
    for (const ChatLogIdx idx : chatLineStorage->entries()) {
        if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
            continue;
        }
        const ChatLine::Ptr line = (*chatLineStorage)[idx];
        FileTransferWidget* const entry = line ? fileEntryOf(*line) : nullptr;
        if (entry) {
            const ChatLogItem& item = chatLog.at(idx);
            entry->setSender(item.getDisplayName(), memberOnline(item.getSender()));
        }
    }
}

void ChatWidget::refreshFileEntries()
{
    for (const ChatLine::Ptr& line : *chatLineStorage) {
        if (FileTransferWidget* const entry = fileEntryOf(*line)) {
            entry->setConversation(!personChat, personName, personOnline, network);
        } else if (AirAlbumGrid* const grid = albumGridOf(*line)) {
            grid->setConversation(!personChat, personName, personOnline, network);
        }
    }
}

void ChatWidget::layoutResizedLines()
{
    size_t first = chatLineStorage->size();
    for (const std::weak_ptr<ChatLine>& weak : resizedLines) {
        const ChatLine::Ptr line = weak.lock();
        if (!line) {
            continue;
        }
        const auto found = chatLineStorage->find(line);
        if (found != chatLineStorage->end()) {
            first = std::min(first, static_cast<size_t>(found - chatLineStorage->begin()));
        }
    }
    resizedLines.clear();
    if (first >= chatLineStorage->size()) {
        return;
    }
    const bool stickToBtm = stickToBottom();
    layout(static_cast<int>(first), static_cast<int>(chatLineStorage->size()), useableWidth());
    updateSceneRect();
    // KHANDAQ (beta ideas 2026-11-20): a photo above "Unread messages" that grew keeps the line at
    // the top of a view that starts there.
    if (restsOnUnread) {
        restOnUnread();
    } else if (stickToBtm) {
        scrollToBottom();
    }
    checkVisibility();
    updateTypingNotification();
    updateMultiSelectionRect();
}

bool ChatWidget::showWholeText(const ChatLine::Ptr& line)
{
    const auto found = chatLineStorage->find(line);
    if (found == chatLineStorage->end()
        || !static_cast<ChatMessage*>(line.get())->showWholeText(smileyPack)) {
        return false;
    }
    // KHANDAQ (inbox #114): the whole words show the places of a search past the start too.
    ChatLogIdx idx{0};
    if (idxOfLine(line, idx)) {
        markSearchPlaces(idx, line);
    }
    layout(static_cast<int>(found - chatLineStorage->begin()),
           static_cast<int>(chatLineStorage->size()), useableWidth());
    updateSceneRect();
    checkVisibility();
    updateTypingNotification();
    updateMultiSelectionRect();
    return true;
}

void ChatWidget::renderFile(const ChatMessage::AirLook& look, ToxFile file, QDateTime timestamp,
                            const Air::EntryMarks& marks, ChatLine::Ptr& chatMessage)
{
    if (!chatMessage) {
        CoreFile* coreFile = core.getCoreFile();
        assert(coreFile);
        chatMessage = ChatMessage::createFileTransferMessage(look, *coreFile, file, timestamp,
                                                             marks, documentCache, smileyPack,
                                                             settings, style, messageBoxManager);
        FileTransferWidget* const entry = fileEntryOf(*chatMessage);
        assert(entry);
        entry->setConversation(!personChat, personName, personOnline, network);
        // KHANDAQ (inbox #137): a preview of the history for new members says so (rule 31).
        entry->setPreviewOnly(previewFiles && previewFiles(file.resumeFileId));
        const std::weak_ptr<ChatLine> weak = chatMessage;
        connect(entry, &FileTransferWidget::heightChanged, this, [this, weak] {
            resizedLines.push_back(weak);
            resizedLater->start();
        });
        connect(entry, &FileTransferWidget::heldFileAccepted, this, &ChatWidget::heldFileAccepted);
        connect(entry, &FileTransferWidget::groupFileSendCancelled, this,
                &ChatWidget::groupFileSendCancelled);
        connect(entry, &FileTransferWidget::groupFileSentAgain, this,
                &ChatWidget::groupFileSentAgain);
        connect(entry, &FileTransferWidget::groupFileWanted, this, &ChatWidget::groupFileWanted);
        // KHANDAQ (task 26): a circle that came is one more that may autoplay.
        if (entry->isCircle()) {
            connect(entry, &FileTransferWidget::circleChanged, circleChoice,
                    QOverload<>::of(&QTimer::start));
        }
    } else {
        FileTransferWidget* const entry = fileEntryOf(*chatMessage);
        assert(entry);
        entry->onFileTransferUpdate(file);
        auto* const line = static_cast<ChatMessage*>(chatMessage.get());
        const bool markChanged = line->setStatus(look.status);
        const bool authorChanged = line->updateAuthor(look);
        // KHANDAQ (names, 30.11.2026): the quote names whom it answers as this device does now.
        const bool quoteNameChanged = line->setQuoted(look.quoted);
        // KHANDAQ (28.11.2026): the reply a file of someone else was sent as came after it.
        const bool replyChanged = line->updateFileReply(file.replyHeader) || quoteNameChanged;
        const bool quoteChanged = line->setQuoteDeleted(look.quoteDeleted);
        line->setQuoteNamed(look.quoteNamed);
        const bool quoteRound = line->setQuoteCircle(look.quoteCircle, look.quoteCirclePath);
        // KHANDAQ (B1): what the message it quotes says now.
        const bool quoteWords = line->setQuoteWords(look.quoteWords);
        if (line->updateMarks(marks) || authorChanged || markChanged || replyChanged
            || quoteChanged || quoteRound || quoteWords) {
            resizedLines.push_back(chatMessage);
            resizedLater->start();
        }
    }
}

Air::RunKey ChatWidget::runKeyOf(const ChatLogItem& item) const
{
    const bool isSelf = item.getSender() == core.getSelfPublicKey();
    // KHANDAQ (K-01, 29.11.2026, inbox #72): an entry under "Author not confirmed" is a run apart
    // from the entries of the author it names, so it keeps that header, as on iOS (runAuthor).
    QString author = isSelf ? QString()
                     : item.isAuthorUnconfirmed()
                         ? QStringLiteral("unattributed:") + item.getSender().toString()
                         : item.getSender().toString();
    // KHANDAQ (02.12.2026, inbox #113): a text kept in Saved Messages with a header that names
    // somebody else is in the run of whom it names, so that two people's forwards stand apart, as
    // on Android (AirTranscript.runAuthor).
    if (notesChat && item.getContentType() == ChatLogItem::ContentType::message) {
        const Air::ForwardShown forward = forwardOf(item, item.getContentAsMessage().message.isAction);
        if (!forward.ours && forward.line.kind == Air::ForwardLine::Kind::Said) {
            author =
                QStringLiteral("said:") + forward.line.name + QLatin1Char('\n') + forward.line.group;
        }
    }
    // KHANDAQ (15.12.2026, inbox #171): and a file kept there with its line.
    if (notesChat && item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const auto kept = keptLines.find(item.getContentAsFile().file.resumeFileId);
        if (kept != keptLines.end() && !kept->second.ours
            && kept->second.line.kind == Air::ForwardLine::Kind::Said) {
            author = QStringLiteral("said:") + kept->second.line.name + QLatin1Char('\n')
                     + kept->second.line.group;
        }
    }
    return Air::RunKey(author, item.getTimestamp(),
                       item.getContentType() == ChatLogItem::ContentType::message);
}

bool ChatWidget::isOurs(const ChatLogItem& item) const
{
    // KHANDAQ (02.12.2026, inbox #113): every row of Saved Messages is ours, but a text kept there
    // with a header stands at the side of whom it names (Air::showForward).
    if (notesChat && item.getContentType() == ChatLogItem::ContentType::message) {
        return forwardOf(item, item.getContentAsMessage().message.isAction).ours;
    }
    // KHANDAQ (15.12.2026, inbox #171): and a file kept there with its line.
    if (notesChat && item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const auto kept = keptLines.find(item.getContentAsFile().file.resumeFileId);
        if (kept != keptLines.end()) {
            return kept->second.ours;
        }
    }
    return isOursByKey(item);
}

Air::ForwardShown ChatWidget::forwardOf(const ChatLogItem& item, bool action) const
{
    Air::ForwardShown shown;
    shown.ours = isOursByKey(item);
    if (action || item.getContentType() != ChatLogItem::ContentType::message) {
        return shown;
    }
    const QString& content = item.getContentAsMessage().message.content;
    if (!content.contains(Air::forwardMark())) {
        return shown;
    }
    const Air::ForwardWhere where = notesChat   ? Air::ForwardWhere::Saved
                                    : groupChat ? Air::ForwardWhere::Group
                                                : Air::ForwardWhere::Person;
    // Whose an entry nothing proved is, nobody knows (K-01): no name of theirs over it.
    return Air::showForward(where, shown.ours, !item.isAuthorUnconfirmed(),
                            AirStrings::transcriptWords(content),
                            [this, &item] { return ownNames ? ownNames(item) : QString(); });
}

bool ChatWidget::isOursByKey(const ChatLogItem& item) const
{
    if (item.getContentType() == ChatLogItem::ContentType::systemMessage) {
        // A call stands on the side of who called. The row of an answered one of a build before
        // 0.2.99 does not say: it stands with those of the person.
        Air::CallEntry call;
        return Air::callEntryOf(item.getContentAsSystemMessage(), &call)
               && (notesChat || call.caller == Air::Caller::Us);
    }
    const ToxPk& sender = item.getSender();
    if (notesChat || sender == core.getSelfPublicKey()) {
        return true;
    }
    // Whose an entry that nothing proved is, nobody knows, whatever key it names (K-01).
    return !item.isAuthorUnconfirmed() && isOurKey(sender);
}

AirBubble::RunEntry ChatWidget::runEntryOf(const ChatLine& line, const ChatLogItem& item) const
{
    AirBubble::RunEntry entry;
    entry.key = runKeyOf(item);
    entry.own = isOurs(item);
    if (line.getLayout() == ChatLine::Layout::AirSystem) {
        entry.stands = AirBubble::Stands::Service;
        return entry;
    }
    const bool call = item.getContentType() == ChatLogItem::ContentType::systemMessage;
    if (entry.own) {
        // Whichever of our keys it carries.
        entry.key.author = QString();
    } else if (personChat || call) {
        // With a person there is one other, and the row of a call names nobody.
        entry.key.author = QStringLiteral("person");
    }
    entry.alone = line.privatePart() || line.isLargeEmoji()
                  || (!call && !entry.own && item.isAuthorUnconfirmed());
    return entry;
}

bool ChatWidget::isCaptionOf(ChatLogIdx fileIdx, ChatLogIdx idx) const
{
    const ChatLogItem& fileItem = chatLog.at(fileIdx);
    const ChatLogItem& item = chatLog.at(idx);
    if (fileItem.getContentType() != ChatLogItem::ContentType::fileTransfer
        || item.getContentType() != ChatLogItem::ContentType::message) {
        return false;
    }
    const Message& message = item.getContentAsMessage().message;
    if (message.isAction || (groupChat && !chatLog.privateEntry(idx).isNull())) {
        return false;
    }
    // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded picture's
    // caption is the words of its line; it takes no other, and a line is no other picture's.
    ChatLogIdx line{0};
    if (fileLines->lineOf(fileIdx, &line)) {
        return line == idx && isPictureLine(idx);
    }
    ChatLogIdx file{0};
    if (fileLines->fileOf(idx, &file)
        || Air::FileLine::saysALineFollows(fileItem.getContentAsFile().file.resumeFileId)
        || (personChat && Air::FileLine::isLineTag(message.wireId))) {
        return false;
    }
    // KHANDAQ (01.12.2026): nobody knows whose words an author who is not confirmed said (K-01).
    if (fileItem.isAuthorUnconfirmed() || item.isAuthorUnconfirmed()) {
        return false;
    }
    return Air::isCaption(runKeyOf(fileItem), fileItem.getContentAsFile().file.fileName,
                          runKeyOf(item), message.content);
}

bool ChatWidget::shouldRenderMessage(ChatLogIdx idx) const
{
    // KHANDAQ (29.11.2026, inbox #66): an entry the view was cleared of is not drawn by a change to
    // it (a receipt, an edit, a reaction), into an empty view either.
    if (chatLineStorage->contains(idx)) {
        return true;
    }
    if (idx < windowFloor()) {
        return false;
    }
    if (chatLineStorage->empty()) {
        return true;
    }
    // KHANDAQ (04.12.2026, inbox #67): not only right after a line drawn: one entry the view missed
    // kept every later one away, ours too, until the chat was cleared.
    if (comesAfterTheLines(idx, nullptr)) {
        return true;
    }
    if (!displayOrder->byTime()) {
        return chatLineStorage->contains(idx - 1) && idx + 1 == chatLog.getNextIdx();
    }
    // KHANDAQ (30.11.2026, inbox #72): in a group, where it stands: right after the lines drawn at
    // the end of the chat, or among them (a row a member relays, at its time). One older than every
    // entry the order has placed stands before the lines drawn: it is drawn once they reach it.
    if (!displayOrder->placed(idx)) {
        return false;
    }
    const DisplayPos pos = displayOrder->posOf(idx);
    const DisplayPos end = displayOrder->end();
    const bool last = pos + 1 == end;
    const bool afterDrawn =
        pos > displayOrder->begin() && chatLineStorage->contains(displayOrder->idxAt(pos - 1));
    const bool beforeDrawn = !last && chatLineStorage->contains(displayOrder->idxAt(pos + 1));
    return (afterDrawn && (last || beforeDrawn)) || (pos == displayOrder->begin() && beforeDrawn);
}

ChatLogIdx ChatWidget::windowFloor() const
{
    return std::max(chatLog.getFirstIdx(), clearedEnd);
}

bool ChatWidget::comesAfterTheLines(ChatLogIdx idx, std::vector<ChatLogIdx>* missed) const
{
    if (!drawnToEnd || !chatLineStorage->hasIndexedMessage() || chatLineStorage->contains(idx)
        || idx < windowFloor() || !displayOrder->placed(idx)) {
        return false;
    }
    // Past the last line drawn and what the view was cleared of.
    const DisplayPos from = std::max(windowEnd(), displayOrder->begin());
    const DisplayPos pos = displayOrder->posOf(idx);
    if (pos < from) {
        return false;
    }
    if (missed) {
        for (DisplayPos at = from; at < pos; ++at) {
            const ChatLogIdx before = displayOrder->idxAt(at);
            if (before >= windowFloor() && !chatLineStorage->contains(before)) {
                missed->push_back(before);
            }
        }
    }
    return true;
}

Air::Resume::Place ChatWidget::readingPlace() const
{
    if (!chatLineStorage->hasIndexedMessage() || atTheEnd(verticalScrollBar()->value())) {
        return Air::Resume::Place();
    }
    QVector<Air::Resume::Row> rows;
    QHash<QString, qint64> times;
    for (const auto& shown : shownEntries()) {
        const ChatLogItem& item = chatLog.at(shown.first);
        Air::Resume::Row row;
        row.kind = item.getContentType() == ChatLogItem::ContentType::systemMessage
                       ? Air::Resume::Row::Kind::Service
                       : Air::Resume::Row::Kind::Message;
        row.id = QString::number(shown.first.get());
        row.top = shown.second.top();
        row.bottom = shown.second.top() + shown.second.height();
        rows.append(row);
        times.insert(row.id, IChatLog::timeMsOf(item.getTimestamp()));
    }
    // The newest message of the chat stands below what the view shows: the log is not at its end.
    Air::Resume::Row newest;
    newest.id = QStringLiteral("newest");
    newest.top = 2.0 * viewport()->height() + 1;
    newest.bottom = newest.top + 1;
    rows.append(newest);
    Air::Resume::Place place = Air::Resume::place(rows, 0, viewport()->height());
    if (place.atEnd || place.anchor == newest.id) {
        return Air::Resume::Place();
    }
    place.time = times.value(place.anchor);
    return place;
}

void ChatWidget::setPlaceKeeper(std::function<Air::Resume::Place()> kept,
                                std::function<void(const Air::Resume::Place&)> keep)
{
    placeKept = std::move(kept);
    placeKeep = std::move(keep);
}

bool ChatWidget::restoreReadingPlace()
{
    if (!placeKept) {
        return false;
    }
    const Air::Resume::Place place = placeKept();
    if (place.atEnd) {
        return false;
    }
    ChatLogIdx idx(0);
    const bool found = Air::Resume::findEntry(chatLog, place, &idx);
    if (!found) {
        // Nothing of it is left: the place goes, and the chat stands at its end.
        if (placeKeep) {
            placeKeep(Air::Resume::Place());
        }
        return false;
    }
    const qreal offset = place.offset;
    reachIdx(idx, [this, offset](const ChatLine::Ptr& line) {
        // A placement, not a scroll: the anchor's top at its offset below the top of the view.
        verticalScrollBar()->setValue(qRound(line->sceneBoundingRect().top() - offset));
        updateTrailButton();
    });
    return true;
}

int ChatWidget::newBelowCount() const
{
    return static_cast<int>(unseenBelow.size());
}

bool ChatWidget::standsBefore(ChatLogIdx idx, ChatLogIdx other) const
{
    return displayOrder->standsBefore(idx, other);
}

DisplayPos ChatWidget::windowBegin() const
{
    // A line the clear kept (an active file) stands before the order, at its index.
    return std::min(displayOrder->posOf(chatLineStorage->frontIdx()),
                    displayOrder->posOf(chatLineStorage->firstIdx()));
}

DisplayPos ChatWidget::windowEnd() const
{
    return displayOrder->posOf(chatLineStorage->backIdx()) + 1;
}

void ChatWidget::disableSearchText()
{
    // KHANDAQ (inbox #114): the match of the desktop's own rule stands out no more.
    if (!regexpPlace.found) {
        return;
    }
    regexpPlace.found = false;
    if (chatLineStorage->contains(regexpPlace.idx)) {
        markSearchPlaces(regexpPlace.idx, (*chatLineStorage)[regexpPlace.idx]);
    }
}

void ChatWidget::removeSearchPhrase()
{
    disableSearchText();
    // KHANDAQ (inbox #114): the search closed: it looks for nothing and says nothing.
    searchStepper->stop();
}

void ChatWidget::jumpToDate(QDate date) {
    auto idx = firstItemAfterDate(date, chatLog);
    jumpToIdx(idx);
}

void ChatWidget::jumpToIdx(ChatLogIdx idx)
{
    noteTouch();
    // KHANDAQ (30.11.2026, inbox #72): the end of the chat is its last entry as the transcript
    // shows it.
    if (idx == chatLog.getNextIdx()) {
        idx = displayOrder->idxAt(displayOrder->end() - 1);
    }
    reachIdx(idx, [this](const ChatLine::Ptr& line) { scrollToLine(line); });
}

void ChatWidget::reachIdx(ChatLogIdx idx, const std::function<void(const ChatLine::Ptr&)>& then)
{
    if (chatLineStorage->contains(idx)) {
        then((*chatLineStorage)[idx]);
        return;
    }

    // KHANDAQ (29.11.2026, inbox #66): a jump to an entry the view was cleared of (a search, a
    // date, a quote) brings the history back: the view is a whole transcript again.
    if (idx < clearedEnd) {
        clearedEnd = ChatLogIdx(0);
        displayOrder->setFloor(clearedEnd);
    }

    // If the requested idx is not currently rendered we need to request a
    // render and jump to the requested line after the render completes
    afterRender(idx, then);

    // If the chatlog is empty it's likely the user has just cleared. In this
    // case it makes more sense to present the jump as if we're coming from the
    // bottom. KHANDAQ (30.11.2026, inbox #72): by its place in the order the transcript shows.
    const DisplayPos pos = displayOrder->posOf(idx);
    if (chatLineStorage->hasIndexedMessage() && pos >= windowEnd()) {
        setRenderedWindowEnd(displayOrder->clampedAdd(pos, windowChunkSize));
    }
    else {
        setRenderedWindowStart(displayOrder->clampedAdd(pos, -windowChunkSize));
    }
}

void ChatWidget::afterRender(ChatLogIdx idx, const std::function<void(const ChatLine::Ptr&)>& then)
{
    renderCompletionFns.push_back([this, idx, then] {
        if (chatLineStorage->contains(idx)) {
            then((*chatLineStorage)[idx]);
        }
    });
}

void ChatWidget::showEntry(ChatLogIdx idx)
{
    showEntryThen(idx, {});
}

bool ChatWidget::showFileEntry(const QByteArray& fileId, bool ours, qint64 timeMs)
{
    if (fileId.isEmpty()) {
        return false;
    }
    const ToxFile::FileDirection direction = ours ? ToxFile::SENDING : ToxFile::RECEIVING;
    bool found = false;
    ChatLogIdx idx{0};
    chatLog.entriesDated(
        timeMs - fileEntryWindowMs, timeMs + fileEntryWindowMs,
        [&fileId, direction](const ChatLogItem& item) -> bool {
            if (item.getContentType() != ChatLogItem::ContentType::fileTransfer) {
                return false;
            }
            const ToxFile& file = item.getContentAsFile().file;
            return file.direction == direction && file.resumeFileId == fileId;
        },
        [this, &found, &idx](const IChatLog::DatedPlace& place, const ChatLogItem&) {
            if (!found) {
                idx = chatLog.idxOf(place);
                found = true;
            }
        });
    if (!found || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return false;
    }
    showEntry(idx);
    return true;
}

QString ChatWidget::albumCaptionOf(const QByteArray& fileId, qint64 timeMs) const
{
    if (!Air::Album::readTag(fileId, Air::Album::Where::File)) {
        return QString();
    }
    const Kind kind = personChat ? Kind::Person : notesChat ? Kind::Notes : Kind::Group;
    // As far on as the caption of an album may stand, as a quote of its item looks (nearbyOf).
    constexpr qint64 captionsMs = Air::replySameTimeMs + Air::captionWindowMs;
    for (const DatedEntry& entry :
         entriesSaying(chatLog, kind, timeMs - Air::replySameTimeMs, timeMs + captionsMs, anyEntry,
                       core.getSelfPublicKey(), groupSelfKey)) {
        if (!entry.part.file || entry.fileId != fileId) {
            continue;
        }
        if (entry.captionRaw.isEmpty()) {
            return QString();
        }
        // As the log hands the caption to the viewer of the album (KHANDAQ inbox #171: a forwarded
        // album's caption is its line).
        const QString said = AirStrings::transcriptWords(entry.captionRaw);
        return AirStrings::emojiLine(Air::FileLine::readTag(fileId).forwarded
                                         ? Air::FileLine::lineWords(said)
                                         : said);
    }
    return QString();
}

void ChatWidget::showEntryThen(ChatLogIdx idx,
                               const std::function<void(const ChatLine::Ptr&)>& then)
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return;
    }
    noteTouch();
    const auto show = [this, idx, then](const ChatLine::Ptr& line) {
        // KHANDAQ (01.12.2026, #102): a part of an album stands in the bubble of its anchor, and
        // (inbox #109) a caption in that of its photo.
        const std::vector<ChatLine::Ptr> lines = linesShowing(idx);
        centreOn(lines);
        lightUp(lines);
        if (then) {
            then(line);
        }
    };
    if (!chatLineStorage->contains(idx)) {
        reachIdx(idx, show);
        return;
    }
    // The bar at either end draws the entries past the lines drawn and keeps the view on what it
    // showed (onScrollValueChanged): an entry whose middle the view cannot reach yet gets them
    // first.
    updateSceneRect();
    const qreal middle = middleOf(linesShowing(idx));
    // KHANDAQ (30.11.2026, inbox #72): by places in the order the transcript shows.
    if (middle < verticalScrollBar()->minimum() && windowBegin() > displayOrder->begin()) {
        afterRender(idx, show);
        setRenderedWindowStart(
            displayOrder->clampedAdd(windowBegin(), -static_cast<int>(windowChunkSize)));
        return;
    }
    if (middle > verticalScrollBar()->maximum() && windowEnd() < displayOrder->end()) {
        afterRender(idx, show);
        setRenderedWindowEnd(
            displayOrder->clampedAdd(windowEnd() - 1, static_cast<int>(windowChunkSize)));
        return;
    }
    show((*chatLineStorage)[idx]);
}

qreal ChatWidget::middleOf(const std::vector<ChatLine::Ptr>& lines) const
{
    QRectF bounds;
    for (const ChatLine::Ptr& line : lines) {
        bounds = bounds.united(line->sceneBoundingRect());
    }
    const qreal view = viewport()->height();
    return bounds.height() >= view ? bounds.top() : bounds.center().y() - view / 2.0;
}

void ChatWidget::centreOn(const std::vector<ChatLine::Ptr>& lines)
{
    restsOnUnread = false;
    updateSceneRect();
    verticalScrollBar()->setValue(qRound(middleOf(lines)));
}

qreal ChatWidget::lightLevelAt(int elapsedMs, bool still)
{
    if (elapsedMs < 0 || elapsedMs >= lightMs) {
        return 0.0;
    }
    if (still) {
        return 1.0;
    }
    constexpr int third = lightMs / 3;
    const QEasingCurve ease = AirStyle::instance().easeStandard();
    qreal level = 1.0;
    if (elapsedMs < third) {
        level = ease.valueForProgress(static_cast<qreal>(elapsedMs) / third);
    } else if (elapsedMs > lightMs - third) {
        const int going = elapsedMs - (lightMs - third);
        level = 1.0 - ease.valueForProgress(static_cast<qreal>(going) / third);
    }
    return qBound<qreal>(0.0, level, 1.0);
}

void ChatWidget::lightUp(const std::vector<ChatLine::Ptr>& lines)
{
    endLight();
    if (lines.empty()) {
        return;
    }
    // With less motion it stands still for the same while, as on the phones.
    const bool still = AirStyle::instance().reducedMotion();
    litLines.assign(lines.cbegin(), lines.cend());
    setLight(lightLevelAt(0, still));
    auto* const fade = new QVariantAnimation(this);
    fade->setDuration(lightMs);
    fade->setStartValue(0);
    fade->setEndValue(static_cast<int>(lightMs));
    connect(fade, &QVariantAnimation::valueChanged, this, [this, still](const QVariant& value) {
        setLight(lightLevelAt(value.toInt(), still));
    });
    connect(fade, &QVariantAnimation::finished, this, &ChatWidget::endLight);
    lightFade = fade;
    fade->start();
}

void ChatWidget::endLight()
{
    if (lightFade) {
        lightFade->stop();
        lightFade->deleteLater();
        lightFade = nullptr;
    }
    setLight(0.0);
    litLines.clear();
}

void ChatWidget::setLight(qreal level)
{
    for (const std::weak_ptr<ChatLine>& weak : litLines) {
        if (const ChatLine::Ptr lit = weak.lock()) {
            lit->setLight(level);
        }
    }
}

void ChatWidget::tintForMenu(ChatLogIdx idx, AirMessagePopup* menu)
{
    endMenuTint();
    if (!menu || !menu->isVisible()) {
        return;
    }
    tintMenu = menu;
    tintIdx = idx;
    const auto menuGone = [this, menu] {
        // Not a menu whose place another one took.
        if (!tintMenu || tintMenu.data() == menu) {
            endMenuTint();
        }
    };
    connect(menu, &AirMessagePopup::closed, this, menuGone);
    connect(menu, &QObject::destroyed, this, menuGone);
    refreshMenuTint();
    // The light of a jump to the same message gives way to the tint.
    const ChatLine::Ptr line = tintLine.lock();
    const bool lit = line
                     && std::any_of(litLines.cbegin(), litLines.cend(),
                                    [&line](const std::weak_ptr<ChatLine>& weak) {
                                        return weak.lock() == line;
                                    });
    if (lit) {
        endLight();
    }
}

void ChatWidget::refreshMenuTint()
{
    if (!tintMenu) {
        return;
    }
    // Deleted or retracted: its menu goes with it.
    if (tintIdx < chatLog.getFirstIdx() || tintIdx >= chatLog.getNextIdx()
        || !chatLog.isShown(tintIdx)) {
        dropMenu();
        return;
    }
    const ChatLine::Ptr line = lineDrawing(tintIdx);
    const ChatLine::Ptr tinted = tintLine.lock();
    if (tinted && tinted != line) {
        tinted->setMenuTint(false);
    }
    tintLine = line;
    if (!line) {
        return;
    }
    // A selection the tint would hide stays visible instead.
    const bool hidesSelection =
        std::any_of(line->content.cbegin(), line->content.cend(),
                    [](const ChatLineContent* part) { return part->menuTintHidesSelection(); });
    line->setMenuTint(!hidesSelection);
}

void ChatWidget::endMenuTint()
{
    tintMenu = nullptr;
    if (const ChatLine::Ptr tinted = tintLine.lock()) {
        tinted->setMenuTint(false);
    }
    tintLine.reset();
}

void ChatWidget::dropMenu()
{
    AirMessagePopup* const menu = tintMenu.data();
    endMenuTint();
    if (menu) {
        // Once what took the message away is done: a menu gives the focus back as it closes.
        QTimer::singleShot(0, menu, [menu] { menu->dismiss(); });
    }
}

ChatLine::Ptr ChatWidget::lineDrawing(ChatLogIdx idx) const
{
    // The line of its anchor draws the whole album.
    const ChatLogIdx drawnAt = albums->anchorOf(idx);
    return chatLineStorage->contains(drawnAt) ? (*chatLineStorage)[drawnAt] : ChatLine::Ptr();
}

std::vector<ChatLine::Ptr> ChatWidget::linesShowing(ChatLogIdx idx) const
{
    ChatLine::Ptr line = lineDrawing(idx);
    if (!line && chatLineStorage->contains(idx)) {
        line = (*chatLineStorage)[idx];
    }
    if (!line) {
        return {};
    }
    using Backwards = std::reverse_iterator<ChatLineStorage::iterator>;
    const auto shown = [](const ChatLine::Ptr& other) { return !other->isCollapsed(); };
    const auto end = chatLineStorage->end();
    const auto at = chatLineStorage->find(line);
    if (line->standsUnderPhoto()) {
        const Backwards rend(chatLineStorage->begin());
        const auto photo = std::find_if(Backwards(at), rend, shown);
        if (photo != rend) {
            return {*photo, line};
        }
    } else if (line->goesOnInCaption() && at != end) {
        const auto caption = std::find_if(std::next(at), end, shown);
        if (caption != end) {
            return {line, *caption};
        }
    }
    return {line};
}

void ChatWidget::showChoice(bool active, const std::vector<ChatLogIdx>& entries)
{
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 2): Select takes the log: no chain goes on.
    if (active) {
        cutChain();
    }
    choosing = active;
    // KHANDAQ (task 19 B, 03.12.2026): the buttons to the next mention and reaction hide in Select.
    updateBadgeButtons();
    chosen = std::set<ChatLogIdx>(entries.begin(), entries.end());
    // KHANDAQ (MSG-09): the words under a picture are chosen with it, as one bubble; a line drawn
    // anew reads this too.
    for (const ChatLogIdx idx : entries) {
        ChatLogIdx caption{0};
        if (!albums->gridOf(idx) && captionOf(idx, &caption)) {
            chosen.insert(caption);
        }
        // KHANDAQ (15.12.2026, inbox #171): and the line of a forwarded file.
        ChatLogIdx line{0};
        if (fileLines->lineOf(idx, &line)) {
            chosen.insert(line);
        }
    }
    for (const ChatLogIdx idx : chatLineStorage->entries()) {
        if (const ChatLine::Ptr& line = (*chatLineStorage)[idx]) {
            line->setChosen(chosen.count(idx) != 0);
        }
    }
}

namespace {
/** KHANDAQ (01.12.2026, #102): a message on its way to its place, and the lines it moves along. */
struct Arrival
{
    std::weak_ptr<ChatLine> line;
    std::vector<std::weak_ptr<ChatLine>> over;
    /** How much lower than their places they start. */
    qreal rise = 0.0;
    qreal logRise = 0.0;
    /** How much of the way is left, 1 to 0; 0 before it starts. */
    qreal left = 0.0;

    void setLeft(qreal part);
};

void Arrival::setLeft(qreal part)
{
    // By the difference: a line may move up with several at once.
    const qreal by = logRise * (part - left);
    left = part;
    if (const ChatLine::Ptr arriving = line.lock()) {
        arriving->setArrival(rise * left, 1.0 - left);
    }
    for (const std::weak_ptr<ChatLine>& one : over) {
        if (const ChatLine::Ptr moved = one.lock()) {
            moved->drawLower(by);
        }
    }
}

/** How far from now the time is of a row a member relays from the history of a group: it stands. */
constexpr qint64 historySecs = 60;
} // namespace

bool ChatWidget::showsArrivals() const
{
    return isVisible() && !workerTimer->isActive() && stickToBottom()
           && selectionMode == SelectionMode::None;
}

void ChatWidget::arrive(ChatLogIdx idx, int scrolled)
{
    const ChatLine::Ptr line =
        chatLineStorage->contains(idx) ? (*chatLineStorage)[idx] : ChatLine::Ptr();
    // Not one that stands among others or waits in the tray, nor a line nobody wrote.
    if (!line || line != chatLineStorage->back() || line->isCollapsed()
        || line->getLayout() != ChatLine::Layout::AirEntry || !stickToBottom()) {
        return;
    }
    const QDateTime sent = chatLog.at(idx).getTimestamp();
    if (qAbs(sent.secsTo(QDateTime::currentDateTime())) >= historySecs) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    const bool own = line->isOwn();
    const QRectF place = line->sceneBoundingRect();
    const auto arrival = std::make_shared<Arrival>();
    arrival->line = line;
    if (!air.reducedMotion()) {
        const qreal foot = mapToScene(QPoint(0, viewport()->height())).y();
        arrival->rise =
            AirBubble::riseOf(own, place.height(), qMax(0.0, foot - place.bottom()));
        arrival->logRise = AirBubble::logRiseOf(own, scrolled, arrival->rise);
    }
    if (arrival->logRise > 0) {
        arrivalReach += arrival->logRise;
        const qreal top = mapToScene(QPoint(0, 0)).y() - arrivalReach;
        for (auto it = std::lower_bound(chatLineStorage->begin(), chatLineStorage->end(), top,
                                        ChatLine::lessThanBSRectBottom);
             it != chatLineStorage->end() && *it != line; ++it) {
            arrival->over.push_back(*it);
        }
        if (unreadMark) {
            arrival->over.push_back(unreadMark);
        }
        checkVisibility();
    }
    arrival->setLeft(1.0);

    auto* const motion = new QVariantAnimation(this);
    motion->setStartValue(1.0);
    motion->setEndValue(0.0);
    motion->setDuration(air.duration(own ? AirTokens::Motion::layout : AirTokens::Motion::state));
    motion->setEasingCurve(air.easeOut());
    connect(motion, &QVariantAnimation::valueChanged, this,
            [arrival](const QVariant& value) { arrival->setLeft(value.toReal()); });
    connect(motion, &QVariantAnimation::finished, this, [this, motion, arrival] {
        arrivals.removeOne(motion);
        arrivalReach = arrivals.isEmpty() ? 0.0 : arrivalReach - arrival->logRise;
        arrival->setLeft(0.0);
        checkVisibility();
    });
    arrivals.append(motion);
    motion->start(QAbstractAnimation::DeleteWhenStopped);
}

void ChatWidget::endArrivals()
{
    const QVector<QVariantAnimation*> moving = arrivals;
    for (QVariantAnimation* const motion : moving) {
        motion->setCurrentTime(motion->duration());
    }
}

bool ChatWidget::quoteLeads(const ChatLine& line) const
{
    if (line.isCollapsed() || line.getLayout() != ChatLine::Layout::AirEntry) {
        return false;
    }
    const auto* const quote = qobject_cast<const AirQuote*>(line.quotePart());
    return quote && quote->leads();
}

bool ChatWidget::followQuoteOf(const ChatLine::Ptr& line)
{
    ChatLogIdx idx{0};
    if (!line || !quoteLeads(*line) || !idxOfLine(line, idx)) {
        return false;
    }
    followQuote(idx);
    return true;
}

bool ChatWidget::quoteAt(QPointF scenePos, ChatLogIdx& idx) const
{
    const ChatLine::Ptr line = findLineByPosY(scenePos.y());
    if (!line || !quoteLeads(*line)) {
        return false;
    }
    const ChatLineContent* const quote = line->quotePart();
    if (!quote || !quote->isVisible() || !quote->sceneBoundingRect().contains(scenePos)) {
        return false;
    }
    return idxOfLine(line, idx);
}

void ChatWidget::followQuote(ChatLogIdx idx)
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return;
    }
    const ToxPk self = core.getSelfPublicKey();
    const ChatLogIdx reply = quotingIdx(idx);
    Air::ReplyMeta head;
    const bool named = replyHeadOf(chatLog.at(reply), &head);
    // The quote of a message deleted here leads nowhere (lookOf).
    if (named && quoteDeletedAt(reply, head)) {
        return;
    }
    ChatLogIdx found{0};
    const Kind kind = personChat ? Kind::Person : notesChat ? Kind::Notes : Kind::Group;
    if (named && replyTargetIdx(chatLog, kind, reply, head, self, groupSelfKey, &found)) {
        showEntry(found);
        // KHANDAQ (29.11.2026, owner): the round button over the foot of the view comes back here,
        // KHANDAQ (29.11.2026, review) once the view leaves the end of the chat for the message.
        if (!renderCompletionFns.empty() || !atTheEnd(verticalScrollBar()->value())) {
            leaveReply(idx);
        }
        return;
    }
    AirToast::post(this, AirStrings::text(AirStrings::Text::ReplyTargetMissing));
}

void ChatWidget::goBack()
{
    // KHANDAQ (29.11.2026, review): a press while the lines for the one before are drawn is none:
    // the place it went to would come after the place of the next (onRenderFinished).
    if (!renderCompletionFns.empty()) {
        return;
    }
    // The latest reply first; one the log no longer shows is passed over.
    while (!trail.empty()) {
        const ChatLogIdx reply = trail.back();
        trail.pop_back();
        if (goesBackTo(reply)) {
            showEntry(reply);
            updateTrailButton();
            return;
        }
    }
    // Then the end of the chat, and the way back is done.
    closeTrail();
    toTheEnd();
}

const std::vector<ChatLogIdx>& ChatWidget::replyTrail() const
{
    return trail;
}

void ChatWidget::leaveReply(ChatLogIdx idx)
{
    // Twice from the same reply is one way back to it.
    if (trail.empty() || trail.back() != idx) {
        trail.push_back(idx);
    }
    const bool opens = !trailOpen;
    trailOpen = true;
    updateTrailButton();
    // KHANDAQ (inbox #123): above the end the button shows already, so the room of the way back
    // (calculateSceneRect) comes with the way back, not with the button.
    if (opens) {
        updateSceneRect();
    }
}

void ChatWidget::closeTrail()
{
    trail.clear();
    trailOpen = false;
    updateTrailButton();
}

bool ChatWidget::goesBackTo(ChatLogIdx idx) const
{
    return idx >= chatLog.getFirstIdx() && idx < chatLog.getNextIdx() && chatLog.isShown(idx);
}

void ChatWidget::updateTrailButton()
{
    if (!trailButton) {
        return;
    }
    // KHANDAQ (29.11.2026, review): by the reply it goes back to, one the log still shows.
    const bool toReply = std::any_of(trail.begin(), trail.end(),
                                     [this](ChatLogIdx reply) { return goesBackTo(reply); });
    const bool atEnd = atTheEnd(verticalScrollBar()->value());
    if (!toReply && atEnd) {
        trail.clear();
        trailOpen = false;
    }
    // KHANDAQ (inbox #123): the button down shows whenever the end is not in view, with the
    // messages of others below not seen yet (DESIGN-resume-position.md section 6).
    if (atEnd) {
        unseenBelow.clear();
    }
    const int newBelow = toReply ? 0 : newBelowCount();
    if (trailButton->property("newBelow").toInt() != newBelow) {
        trailButton->setProperty("newBelow", newBelow);
        trailButton->update();
    }
    const QString name = toReply ? AirStrings::text(AirStrings::Text::ReplyTrailBack)
                                 : AirStrings::latestSpoken(newBelow);
    if (trailButton->accessibleName() != name) {
        trailButton->setAccessibleName(name);
        trailButton->setToolTip(name);
    }
    const bool shown = trailOpen || (!atEnd && chatLineStorage->hasIndexedMessage());
    // It is put at the foot as it comes; scrollContentsBy and resizeEvent keep it there.
    if (shown == trailButton->isHidden()) {
        if (shown) {
            placeTrailButton();
        }
        trailButton->setVisible(shown);
        // The transcript ends lower while it shows (calculateSceneRect).
        updateSceneRect();
        placeBadgeButtons();
    }
}

void ChatWidget::placeTrailButton()
{
    if (!trailButton) {
        return;
    }
    // At the end corner of the view, over the message field, as on iOS.
    const QRect area = viewport()->rect();
    const QSize size = trailButton->sizeHint();
    const int margin = AirTokens::Space::s16;
    const int x = isRightToLeft() ? area.left() + margin : area.right() + 1 - margin - size.width();
    const int y = area.bottom() + 1 - margin - size.height();
    trailButton->setGeometry(QRect(QPoint(x, y), size));
    // KHANDAQ (task 19 B, 03.12.2026): the buttons to the next mention and reaction over it.
    placeBadgeButtons();
}

bool ChatWidget::atTheEnd(int position) const
{
    // The foot of the lines drawn is not the end of the chat while its newest entries are not.
    // KHANDAQ (30.11.2026, inbox #72): the newest entry as the transcript shows it.
    return position >= verticalScrollBar()->maximum()
           && (!chatLineStorage->hasIndexedMessage() || windowEnd() >= displayOrder->end());
}

void ChatWidget::toTheEnd()
{
    noteTouch();
    if (!chatLineStorage->hasIndexedMessage() || windowEnd() >= displayOrder->end()) {
        scrollToBottom();
        return;
    }
    // The lines drawn are far up the conversation: they move to its end first, as for a message
    // sent from here (onMessageUpdated).
    renderCompletionFns.push_back([this] { scrollToBottom(); });
    setRenderedWindowEnd(displayOrder->end());
}

void ChatWidget::onTargetDeleted()
{
    quotesFound.clear();
    if (!chatLineStorage->hasIndexedMessage()) {
        return;
    }
    for (auto i = chatLineStorage->firstIdx(); i <= chatLineStorage->lastIdx(); ++i) {
        if (!chatLineStorage->contains(i)) {
            continue;
        }
        const ChatLogIdx reply = quotingIdx(i);
        Air::ReplyMeta head;
        if (!replyHeadOf(chatLog.at(reply), &head)) {
            continue;
        }
        const ChatLine::Ptr line = (*chatLineStorage)[i];
        // Every line of an entry is one of renderItem's (renderMessageRaw).
        auto* const message = static_cast<ChatMessage*>(line.get());
        if (!message) {
            continue;
        }
        // KHANDAQ (02.12.2026, inbox #115): and what named its author went with it.
        const bool renamed = message->setQuoted(quotedAuthorAt(reply, head));
        // KHANDAQ (task 26): and whether it quotes a video message.
        QString circlePath;
        const bool circle = quotedCircleAt(reply, head, &circlePath);
        const bool rounded = message->setQuoteCircle(circle, circlePath);
        const bool deleted = quoteDeletedAt(reply, head);
        // KHANDAQ (B1): and what it says now: the label of a picture whose caption went.
        const bool reworded = message->setQuoteWords(deleted ? QString() : quoteWordsAt(reply, head));
        if (message->setQuoteDeleted(deleted) || renamed || rounded || reworded) {
            resizedLines.push_back(line);
            resizedLater->start();
        }
    }
}

bool ChatWidget::quoteDeletedAt(ChatLogIdx idx, const Air::ReplyMeta& head) const
{
    if (head.timeMs <= 0) {
        return false;
    }
    const QuoteFound& known = quoteFoundAt(idx, head);
    if (known.deletedKnown) {
        return known.deleted;
    }
    const bool deleted =
        replyTargetDeleted(chatLog, idx, head, core.getSelfPublicKey(), groupSelfKey);
    QuoteFound& found = quoteFoundAt(idx, head);
    found.deleted = deleted;
    found.deletedKnown = true;
    return deleted;
}

QString ChatWidget::quoteWordsAt(ChatLogIdx idx, const Air::ReplyMeta& head) const
{
    if (head.timeMs <= 0) {
        return QString();
    }
    const QuoteFound& known = quoteFoundAt(idx, head);
    if (known.wordsKnown) {
        return known.words;
    }
    // The messages deleted here are read once, when a picture asks whether its caption went.
    bool read = false;
    QVector<Air::DeletedTarget> deleted;
    const auto deletedWithin = [this, &read, &deleted](qint64 fromMs, qint64 toMs) {
        if (!read) {
            deleted = chatLog.deletedTargets();
            read = true;
        }
        return std::any_of(deleted.cbegin(), deleted.cend(),
                           [fromMs, toMs](const Air::DeletedTarget& target) {
                               return target.timeMs >= fromMs && target.timeMs <= toMs;
                           });
    };
    const QString words = Air::quotedWordsNow(head, nearbyOf(idx, head.timeMs), deletedWithin);
    QuoteFound& found = quoteFoundAt(idx, head);
    found.words = words;
    found.wordsKnown = true;
    return words;
}

std::vector<ChatLogIdx> ChatWidget::forgetQuotesNear(ChatLogIdx idx)
{
    std::vector<ChatLogIdx> drawn;
    if (quotesFound.empty() || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return drawn;
    }
    // The entries dated within replySameTimeMs of the time a head names tell whether its message
    // is still here (replyTargetDeleted). KHANDAQ (02.12.2026, inbox #115): and whose it is, with
    // the captions of the photos among them (nearbyOf).
    const QDateTime time = chatLog.at(idx).getTimestamp();
    const qint64 ms = time.isValid() ? time.toMSecsSinceEpoch() : 0;
    if (ms <= 0) {
        return drawn;
    }
    for (auto known = quotesFound.begin(); known != quotesFound.end();) {
        const qint64 later = ms - known->second.head.timeMs;
        if (later < -Air::replySameTimeMs
            || later > Air::replySameTimeMs + Air::captionWindowMs) {
            ++known;
            continue;
        }
        const ChatLogIdx line = albums->anchorOf(ChatLogIdx(known->first));
        // KHANDAQ (B1): and a quote whose words it found, which may say others now.
        if ((known->second.authorKnown || known->second.wordsKnown) && line != idx
            && chatLineStorage->contains(line)) {
            drawn.push_back(line);
        }
        known = quotesFound.erase(known);
    }
    return drawn;
}

QString ChatWidget::captionWords(ChatLogIdx idx) const
{
    ChatLogIdx caption{0};
    if (!captionOf(idx, &caption)) {
        return QString();
    }
    // KHANDAQ (inbox #171): the words of a line, without its header.
    return Air::FileLine::lineWords(
        AirStrings::quotedWords(chatLog.at(caption).getContentAsMessage().message.content));
}

QString ChatWidget::captionWordsByRule(ChatLogIdx idx) const
{
    if (albums->gridOf(idx)) {
        return captionWords(idx);
    }
    const ChatLogIdx next(idx.get() + 1);
    if (idx < chatLog.getFirstIdx() || next >= chatLog.getNextIdx() || !chatLog.isShown(next)
        || !isCaptionOf(idx, next)) {
        return QString();
    }
    return Air::FileLine::lineWords(
        AirStrings::quotedWords(chatLog.at(next).getContentAsMessage().message.content));
}

bool ChatWidget::captionOf(ChatLogIdx idx, ChatLogIdx* caption) const
{
    ChatLogIdx found{0};
    if (const Air::Album::Grid* const album = albums->gridOf(idx)) {
        if (album->caption < 0) {
            return false;
        }
        found = ChatLogIdx(static_cast<size_t>(album->caption));
    } else {
        // The caption of a photo that is not here yet stands for itself.
        const auto joined = captions.find(idx);
        const ChatLine::Ptr line = lineDrawing(idx);
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (joined == captions.end() || !body || body->picture().height <= 0) {
            return false;
        }
        found = joined->second;
    }
    if (found < chatLog.getFirstIdx() || found >= chatLog.getNextIdx()
        || chatLog.at(found).getContentType() != ChatLogItem::ContentType::message) {
        return false;
    }
    *caption = found;
    return true;
}

bool ChatWidget::fileLineOf(ChatLogIdx idx, ChatLogIdx* line) const
{
    return fileLines->lineOf(idx, line);
}

Air::ForwardShown ChatWidget::fileLineShown(const ChatLogItem& fileItem,
                                            const ChatLogItem& lineItem) const
{
    const Air::ForwardWhere where = notesChat   ? Air::ForwardWhere::Saved
                                    : groupChat ? Air::ForwardWhere::Group
                                                : Air::ForwardWhere::Person;
    return Air::showForwardLine(
        where, isOursByKey(fileItem), !fileItem.isAuthorUnconfirmed(),
        AirStrings::transcriptWords(lineItem.getContentAsMessage().message.content),
        [this, &fileItem] { return ownNames ? ownNames(fileItem) : QString(); });
}

Air::ForwardShown ChatWidget::lineOverFile(ChatLogIdx idx) const
{
    const ChatLogItem& item = chatLog.at(idx);
    ChatLogIdx line{0};
    if (fileLines->lineOf(idx, &line)) {
        return fileLineShown(item, chatLog.at(line));
    }
    // A forwarded album: its caption is its line (flags bit 1 of its tags).
    const Air::Album::Grid* const grid = albums->gridAt(idx);
    if (grid && grid->caption >= 0
        && Air::FileLine::readTag(item.getContentAsFile().file.resumeFileId).forwarded) {
        const ChatLogIdx caption(static_cast<size_t>(grid->caption));
        if (chatLog.at(caption).getContentType() == ChatLogItem::ContentType::message) {
            return fileLineShown(item, chatLog.at(caption));
        }
    }
    Air::ForwardShown none;
    none.ours = isOursByKey(item);
    return none;
}

bool ChatWidget::isPictureLine(ChatLogIdx idx) const
{
    ChatLogIdx file{0};
    if (!fileLines->fileOf(idx, &file)) {
        return false;
    }
    const Air::FileKind kind = Air::fileKindOf(chatLog.at(file).getContentAsFile().file.fileName);
    const QString words = Air::FileLine::lineWords(
        AirStrings::transcriptWords(chatLog.at(idx).getContentAsMessage().message.content));
    return (kind == Air::FileKind::Photo || kind == Air::FileKind::Video)
           && !words.trimmed().isEmpty();
}

bool ChatWidget::isBareFileLine(ChatLogIdx idx) const
{
    ChatLogIdx file{0};
    return fileLines->fileOf(idx, &file) && !isPictureLine(idx);
}

bool ChatWidget::captionedFileOf(ChatLogIdx idx, ChatLogIdx* file) const
{
    for (const auto& joined : captions) {
        ChatLogIdx caption{0};
        if (joined.second == idx && captionOf(joined.first, &caption) && caption == idx) {
            *file = joined.first;
            return true;
        }
    }
    return false;
}

qint64 ChatWidget::replyLocalId(const ChatLogItem& item)
{
    QString shown;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10): never by its words, which an
        // edit changes, so that a reply written here still names it after one. A head of before
        // finds it by its words and time.
        break;
    case ChatLogItem::ContentType::fileTransfer:
        // A file is quoted by its name, as on the phones.
        shown = item.getContentAsFile().file.fileName;
        break;
    case ChatLogItem::ContentType::systemMessage:
        return 0;
    }
    return Air::stableLocalId(item.getSender().toString() + QLatin1Char('|')
                              + QString::number(item.getTimestamp().toMSecsSinceEpoch())
                              + QLatin1Char('|') + shown);
}

bool ChatWidget::replyHeadOf(const ChatLogItem& item, Air::ReplyMeta* head)
{
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return Air::readReplyHead(item.getContentAsMessage().message.content, head);
    case ChatLogItem::ContentType::fileTransfer:
        return Air::readReplyHead(item.getContentAsFile().file.replyHeader, head);
    case ChatLogItem::ContentType::systemMessage:
        return false;
    }
    return false;
}

Air::ReplyRow ChatWidget::replyRowOf(const ChatLogItem& item, const ToxPk& self,
                                     const ToxPk& groupSelf)
{
    Air::ReplyRow row;
    if (item.getContentType() == ChatLogItem::ContentType::systemMessage) {
        return row;
    }
    row.localId = replyLocalId(item);
    // The desktop dates an entry once: when it came, or one a group relays from its history when
    // it was sent. KHANDAQ (GRP-24): a file of a member when it says it was sent (datedTime), the
    // time the head of a reply to it carries on every device.
    const QDateTime time = datedTime(item);
    row.sentMs = time.isValid() ? time.toMSecsSinceEpoch() : 0;
    // A reply names us by the key the group knows us by, with a person by the key of our profile
    // (GroupChatForm::replyAuthorOf, ChatForm::replyAuthorOf).
    const ToxPk& author =
        isOwnEntry(item, self, groupSelf) && !groupSelf.isEmpty() ? groupSelf : item.getSender();
    row.authorTail = author.isEmpty() ? QString() : Air::keyTail(author.toString());
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        row.words = AirStrings::quotedWords(item.getContentAsMessage().message.content);
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): edited since it came.
        row.wordsEdited = item.getContentAsMessage().marks.edited;
    }
    return row;
}

bool ChatWidget::replyTargetIdx(const IChatLog& log, Kind kind, ChatLogIdx reply,
                                const Air::ReplyMeta& head, const ToxPk& self,
                                const ToxPk& groupSelf, ChatLogIdx* found)
{
    // KHANDAQ (29.11.2026, review): a head without a time names no entry here: a reply written
    // here names the entry by its id and its time, and the id of another device names none.
    const qint64 timeMs = head.timeMs;
    if (timeMs <= 0) {
        return false;
    }
    QVector<Air::ReplyRow> rows;
    std::vector<IChatLog::DatedPlace> rowPlaces;
    const auto bestOf = [&](qint64 apartMs, qint64 laterMs,
                            const IChatLog::EntryFilter& keep) -> int {
        rows.clear();
        rowPlaces.clear();
        for (const DatedEntry& entry : entriesSaying(log, kind, timeMs - apartMs, timeMs + laterMs,
                                                     keep, self, groupSelf)) {
            if (entry.row.distanceTo(timeMs) <= apartMs && !placeIs(log, entry.place, reply)) {
                rows.append(entry.row);
                rowPlaces.push_back(entry.place);
            }
        }
        return Air::findReplyTarget(rows, head);
    };
    // The entries dated near the time first, read by it wherever they stand: nothing loads. The
    // one there that bears the id, or says the words and is the author's, is the message. KHANDAQ
    // (inbox #109): they are read as far on as the captions of the photos among them may stand.
    constexpr qint64 captionsMs = Air::replySameTimeMs + Air::captionWindowMs;
    int best = bestOf(Air::replySameTimeMs, captionsMs, anyEntry);
    if (best < 0 || !Air::replyTargetSettled(rows.at(best), head)) {
        // Else they and those of the days round it that say the words, and the items of albums,
        // whose captions may.
        const QString quoted = head.words;
        best = bestOf(Air::replySameWordsMs, Air::replySameWordsMs,
                      [timeMs, &quoted](const ChatLogItem& item) -> bool {
                          // KHANDAQ (GRP-24): by the time it was looked for by above (datedTime):
                          // a file of a member that came late stands near the time of its head.
                          const qint64 later = datedTime(item).toMSecsSinceEpoch() - timeMs;
                          if (later >= -Air::replySameTimeMs && later <= captionsMs) {
                              return true;
                          }
                          switch (item.getContentType()) {
                          case ChatLogItem::ContentType::message:
                              return Air::quoteSays(
                                  quoted, AirStrings::quotedWords(
                                              item.getContentAsMessage().message.content));
                          case ChatLogItem::ContentType::fileTransfer:
                              return Air::Album::readTag(
                                  item.getContentAsFile().file.resumeFileId,
                                  Air::Album::Where::File);
                          case ChatLogItem::ContentType::systemMessage:
                              break;
                          }
                          return false;
                      });
    }
    if (best < 0) {
        return false;
    }
    if (found) {
        // KHANDAQ (29.11.2026, review): the index of the one found alone, which for one the log
        // does not hold costs a count of the history.
        *found = log.idxOf(rowPlaces[static_cast<size_t>(best)]);
    }
    return true;
}

bool ChatWidget::replyTargetDeleted(const IChatLog& log, ChatLogIdx reply,
                                    const Air::ReplyMeta& head, const ToxPk& self,
                                    const ToxPk& groupSelf)
{
    if (head.timeMs <= 0) {
        return false;
    }
    const QVector<Air::DeletedTarget> deleted = log.deletedTargets();
    const auto near = [&head](const Air::DeletedTarget& target) {
        return target.timeMs > 0 && qAbs(target.timeMs - head.timeMs) <= Air::replySameTimeMs;
    };
    if (std::none_of(deleted.begin(), deleted.end(), near)) {
        return false;
    }
    // KHANDAQ (29.11.2026, review): the entries dated near the time it names, read by it wherever
    // they stand, as a group relays an old message after the new ones: nothing loads for a reply
    // the transcript draws.
    QVector<Air::ReplyRow> rows;
    log.entriesDated(head.timeMs - Air::replySameTimeMs, head.timeMs + Air::replySameTimeMs,
                     anyEntry, [&](const IChatLog::DatedPlace& place, const ChatLogItem& item) {
                         if (!placeIs(log, place, reply)) {
                             rows.append(replyRowOf(item, self, groupSelf));
                         }
                     });
    return Air::replyTargetDeleted(head, deleted, rows);
}

void ChatWidget::markUnread(int count, const QDateTime& since)
{
    dropUnreadMark();
    ChatLogIdx idx{0};
    if (!firstUnreadIdx(chatLog, core.getSelfPublicKey(), groupSelfKey, count, since, &idx,
                        displayOrder->byTime(),
                        [this](ChatLogIdx entry) { return albums->anchorOf(entry); })) {
        return;
    }
    placeUnreadMark(idx, true);
}

void ChatWidget::placeUnreadMark(ChatLogIdx idx, bool moves)
{
    // KHANDAQ (29.11.2026, inbox #66): no mark over an entry the view was cleared of: it would draw
    // the entries before the clear again.
    if (idx < windowFloor()) {
        return;
    }
    unreadIdx = idx;
    unreadMark = ChatMessage::createUnreadMark(AirStrings::text(AirStrings::Text::TranscriptUnread),
                                               documentCache, settings, style);
    unreadMark->addToScene(scene);
    unreadMark->visibilityChanged(true);
    restsOnUnread = moves;

    if (chatLineStorage->contains(idx)) {
        relayoutFromEntry(idx);
        if (moves) {
            restOnUnread();
        }
        return;
    }

    // Drawn first, as a jump to an entry is (jumpToIdx); layout() sets the line over it.
    unreadMark->setVisible(false);
    if (!moves) {
        return;
    }
    renderCompletionFns.push_back([this] { restOnUnread(); });
    const DisplayPos pos = displayOrder->posOf(idx);
    if (chatLineStorage->hasIndexedMessage() && pos >= windowEnd()) {
        setRenderedWindowEnd(displayOrder->clampedAdd(pos, windowChunkSize));
    } else {
        setRenderedWindowStart(displayOrder->clampedAdd(pos, -windowChunkSize));
    }
}

static_assert(Air::absenceSlackMs == qint64{1000} * ChatWidget::unreadSlackSecs,
              "Unread entries are dated alike as a chat opens and as its window is back");

void ChatWidget::noteAbsence()
{
    // KHANDAQ (task 19 B, 03.12.2026): what stood seen on the screen until now still counts.
    checkBadgesSeen(true);
    const bool isLeft = !isVisibleTo(window());
    if (away && !isLeft) {
        return;
    }
    absence = Air::Absence();
    absenceMarked = false;
    // Hidden in its window: another chat opens there, and this one is left.
    away = !isLeft;
    if (away) {
        absence.nextArrival = static_cast<qint64>(chatLog.getNextIdx().get());
        absence.leftMs = QDateTime::currentMSecsSinceEpoch();
        absence.atEnd = atTheEnd(verticalScrollBar()->value());
    }
}

void ChatWidget::endAbsence()
{
    if (!away) {
        return;
    }
    away = false;
    absence.backMs = QDateTime::currentMSecsSinceEpoch();
    absence.catchesUp = core.cutOff();
    absence.touched = false;
    markAbsence(absence.backMs);
    scheduleBadgeCheck();
}

void ChatWidget::followExposure(bool told)
{
    exposureTold = told;
    watchWindow(told && isVisible() ? window()->windowHandle() : nullptr);
}

void ChatWidget::noteExposure(bool seen)
{
    if (seen) {
        endAbsence();
    } else {
        noteAbsence();
    }
}

void ChatWidget::watchWindow(QWindow* handle)
{
    // Read once into a plain pointer: GCC's -Wnull-dereference, an error in the Windows build,
    // cannot tell that a QPointer checked is still set when read again.
    QWindow* const before = watchedWindow.data();
    if (before == handle) {
        return;
    }
    if (before) {
        before->removeEventFilter(this);
    }
    watchedWindow = handle;
    if (handle) {
        handle->installEventFilter(this);
    }
}

bool ChatWidget::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == watchedWindow.data() && event->type() == QEvent::Expose) {
        // With no region the window system shows none of the window.
        noteExposure(!static_cast<QExposeEvent*>(event)->region().isEmpty());
    }
    return QGraphicsView::eventFilter(watched, event);
}

void ChatWidget::catchUp(bool inPlace)
{
    const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
    if (!Air::absenceGoesOn(absence, nowMs)) {
        return;
    }
    // A view taken elsewhere since the return is that of a person who reads there.
    absence.atEnd = absence.atEnd && inPlace;
    if (!absenceMarked) {
        markAbsence(nowMs);
    } else if (absence.atEnd) {
        restOnUnread();
    }
}

void ChatWidget::noteTouch()
{
    // The view rests at the line of a catch-up up to the first touch; that line moves it no more.
    if (absenceMarked && Air::absenceGoesOn(absence, QDateTime::currentMSecsSinceEpoch())) {
        restsOnUnread = false;
    }
    absence.touched = true;
}

void ChatWidget::markAbsence(qint64 nowMs)
{
    std::vector<ChatLogIdx> came;
    for (ChatLogIdx idx(static_cast<size_t>(absence.nextArrival)); idx < chatLog.getNextIdx();
         ++idx) {
        came.push_back(idx);
    }
    std::sort(came.begin(), came.end(),
              [this](ChatLogIdx idx, ChatLogIdx other) { return standsBefore(idx, other); });
    QVector<Air::AbsenceEntry> shown;
    for (const ChatLogIdx idx : came) {
        const ChatLogItem& item = chatLog.at(idx);
        Air::AbsenceEntry entry;
        entry.arrival = static_cast<qint64>(idx.get());
        entry.dateMs = IChatLog::timeMsOf(item.getTimestamp());
        entry.counts = chatLog.isShown(idx)
                       && countsAsUnread(item, core.getSelfPublicKey(), groupSelfKey);
        entry.entry = static_cast<qint64>(albums->anchorOf(idx).get());
        shown.append(entry);
    }
    const Air::AbsenceLine line = Air::absenceLineOf(shown, absence, nowMs);
    if (line.count == 0) {
        return;
    }
    absenceMarked = true;

    const int valueBefore = verticalScrollBar()->value();
    const ChatLine::Ptr anchorLine = findLineByPosY(mapToScene(0, 0).y());
    const qreal anchorTopBefore = anchorLine ? anchorLine->sceneBoundingRect().top() : 0.0;
    dropUnreadMark();
    placeUnreadMark(ChatLogIdx(static_cast<size_t>(line.entry)), line.moves);
    if (!line.moves && anchorLine) {
        verticalScrollBar()->setValue(
            valueBefore + qRound(anchorLine->sceneBoundingRect().top() - anchorTopBefore));
    }
}

bool ChatWidget::sentFromHere(const IChatLog& log, ChatLogIdx idx, ChatLogIdx knownEnd,
                              const ToxPk& self)
{
    if (idx < knownEnd || idx < log.getFirstIdx() || idx >= log.getNextIdx()) {
        return false;
    }
    const ChatLogItem& item = log.at(idx);
    if (item.getSender() != self) {
        return false;
    }
    const ChatLogItem::ContentType type = item.getContentType();
    if (type == ChatLogItem::ContentType::fileTransfer) {
        // A file that goes on from before, its entry of then not loaded, was not sent now.
        return !item.getContentAsFile().file.continued;
    }
    return type == ChatLogItem::ContentType::message;
}

bool ChatWidget::firstUnreadIdx(const IChatLog& log, const ToxPk& self, const ToxPk& groupSelf,
                                int count, const QDateTime& since, ChatLogIdx* idx, bool byTime,
                                const std::function<ChatLogIdx(ChatLogIdx)>& oneEntryOf)
{
    std::set<ChatLogIdx> counted;
    const QDateTime from = since.isValid() ? since.addSecs(-unreadSlackSecs) : QDateTime();
    const ChatLogIdx first = log.getFirstIdx();
    ChatLogIdx at = log.getNextIdx();
    // The history reads what it does not hold yet from the index asked down to what it holds, so
    // ahead in steps rather than one entry at a time.
    ChatLogIdx readFrom = at;
    bool found = false;
    qint64 foundMs = 0;
    for (size_t looked = 0; count > 0 && at > first && looked < unreadLookBack; ++looked) {
        at = at - 1;
        if (at < readFrom) {
            readFrom = at - first > unreadReadAhead ? at - unreadReadAhead : first;
            std::ignore = log.at(readFrom);
        }
        if (!log.isShown(at)) {
            continue;
        }
        const ChatLogItem& item = log.at(at);
        if (from.isValid() && item.getTimestamp() < from) {
            if (isOwnEntry(item, self, groupSelf)) {
                // Ours come in the order they were written, and nobody relays them to us.
                break;
            }
            continue;
        }
        if (!countsAsUnread(item, self, groupSelf)) {
            continue;
        }
        // KHANDAQ (30.11.2026): the entries of an album count once (oneEntryOf).
        const ChatLogIdx entry = oneEntryOf ? oneEntryOf(at) : at;
        if (!counted.insert(entry).second) {
            continue;
        }
        // KHANDAQ (30.11.2026, inbox #72): the line stands over the one of them shown first: by
        // time in a group, where one relayed among them stands at its own.
        const qint64 timeMs = IChatLog::timeMsOf(log.at(entry).getTimestamp());
        if (!found || !byTime || timeMs <= foundMs) {
            *idx = entry;
            foundMs = timeMs;
        }
        found = true;
        --count;
    }
    return found;
}

ChatLine* ChatWidget::unreadEntryLine() const
{
    return unreadMark && chatLineStorage->contains(unreadIdx) ? (*chatLineStorage)[unreadIdx].get()
                                                              : nullptr;
}

void ChatWidget::restOnUnread()
{
    restsOnUnread = unreadEntryLine() != nullptr;
    if (!restsOnUnread) {
        return;
    }
    updateSceneRect();
    // KHANDAQ (#102): with the gap the log keeps over its plate.
    verticalScrollBar()->setValue(
        qRound(unreadMark->sceneBoundingRect().top() - AirTokens::Space::s8));
}

void ChatWidget::dropUnreadMark()
{
    restsOnUnread = false;
    if (!unreadMark) {
        return;
    }
    unreadMark->removeFromScene();
    unreadMark.reset();
    if (chatLineStorage->contains(unreadIdx)) {
        relayoutFromEntry(unreadIdx);
    }
}

void ChatWidget::relayoutFromEntry(ChatLogIdx idx)
{
    // Its entry names its author for the line, or by the run again once the line goes.
    const auto entry = chatLineStorage->find(idx);
    const size_t position = static_cast<size_t>(std::distance(chatLineStorage->begin(), entry));
    const size_t from = std::min(applyEntryFlags(), position);
    layout(static_cast<int>(from), static_cast<int>(chatLineStorage->size()), useableWidth());
    updateSceneRect();
    checkVisibility();
    updateTypingNotification();
    updateMultiSelectionRect();
}

std::vector<std::pair<ChatLogIdx, QRect>> ChatWidget::shownEntries() const
{
    std::vector<std::pair<ChatLogIdx, QRect>> shown;
    if (!chatLineStorage->hasIndexedMessage()) {
        return shown;
    }
    const QRect seen = viewport()->rect();
    // KHANDAQ (30.11.2026, inbox #72): in the order the lines stand, by time in a group.
    for (const ChatLogIdx i : chatLineStorage->entries()) {
        const ChatLine::Ptr& line = (*chatLineStorage)[i];
        if (!line || line->isCollapsed()) {
            continue;
        }
        const QRect at = viewportRectOf(*line);
        if (at.intersects(seen)) {
            shown.emplace_back(i, at);
        }
    }
    return shown;
}

// ---- KHANDAQ (30.11.2026): albums of photos and videos (DESIGN-media-albums.md) ----

const Air::Album::Grid* ChatWidget::albumOf(ChatLogIdx idx) const
{
    return albums->gridOf(idx);
}

AirAlbumGrid* ChatWidget::albumGridAt(ChatLogIdx idx) const
{
    return chatLineStorage->contains(idx) ? albumGridOf(*(*chatLineStorage)[idx]) : nullptr;
}

void ChatWidget::refreshAlbums(const std::vector<ChatLogIdx>& entries)
{
    std::vector<ChatLogIdx> rows = chatLineStorage->entries();
    rows.insert(rows.end(), entries.cbegin(), entries.cend());
    // A few places around the lines drawn, in the order shown (by time in a group), so that an
    // album at the edge of the window is whole.
    if (chatLineStorage->hasIndexedMessage()) {
        constexpr int albumReach = 4 * Air::Album::maxCount;
        const DisplayPos low = displayOrder->clampedAdd(windowBegin(), -albumReach);
        const DisplayPos high = displayOrder->clampedAdd(windowEnd(), albumReach);
        for (DisplayPos pos = low; pos < high; ++pos) {
            rows.push_back(displayOrder->idxAt(pos));
        }
    }
    const ChatLogIdx floor = windowFloor();
    rows.erase(std::remove_if(rows.begin(), rows.end(),
                              [this, floor](ChatLogIdx idx) {
                                  return idx < floor || idx >= chatLog.getNextIdx();
                              }),
               rows.end());
    std::sort(rows.begin(), rows.end());
    rows.erase(std::unique(rows.begin(), rows.end()), rows.end());

    const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
    std::vector<ChatLogIdx> changed = albums->refresh(rows, nowMs);
    // KHANDAQ (15.12.2026, inbox #171): and the lines of the forwarded files among them; Saved
    // Messages keep how each file there stands, for its side and its run.
    const std::vector<ChatLogIdx> lined = fileLines->refresh(rows);
    changed.insert(changed.end(), lined.cbegin(), lined.cend());
    if (notesChat) {
        keptLines.clear();
        for (const ChatLogIdx idx : rows) {
            const ChatLogItem& item = chatLog.at(idx);
            if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
                const Air::ForwardShown shown = lineOverFile(idx);
                if (shown.bodyStart > 0) {
                    keptLines[item.getContentAsFile().file.resumeFileId] = shown;
                }
            }
        }
    }
    const qint64 quietAt = albums->quietAtMs();
    if (quietAt >= 0) {
        // A little after, so that it is quiet by then.
        albumsQuiet->start(static_cast<int>(qBound<qint64>(0, quietAt - nowMs + 50,
                                                            Air::Album::quietMs + 50)));
    } else {
        albumsQuiet->stop();
    }

    const std::set<ChatLogIdx> drawing(entries.cbegin(), entries.cend());
    std::set<ChatLogIdx> again(changed.cbegin(), changed.cend());
    for (const ChatLogIdx idx : entries) {
        const ChatLogIdx anchor = albums->anchorOf(idx);
        if (anchor != idx) {
            again.insert(anchor);
        }
    }
    bool redrawn = false;
    for (const ChatLogIdx idx : again) {
        if (drawing.count(idx) != 0 || !chatLineStorage->contains(idx)) {
            continue;
        }
        ChatLine::Ptr line = (*chatLineStorage)[idx];
        renderItem(idx, chatLog.at(idx), colorizeNames, line);
        redrawn = true;
    }
    if (redrawn) {
        refreshEntries();
    }
}

bool ChatWidget::renderAlbum(ChatLogIdx idx, const ChatMessage::AirLook& look,
                             const ChatLogItem& item, ChatLine::Ptr& chatMessage)
{
    const Air::Album::Grid* const grid = albums->gridAt(idx);
    AirAlbumGrid* drawn = chatMessage ? albumGridOf(*chatMessage) : nullptr;
    CoreFile* const coreFile = core.getCoreFile();
    assert(coreFile);
    const std::weak_ptr<ChatLine> weak = chatMessage;
    if (!grid) {
        if (drawn) {
            // The album went (its items deleted): the line is its file's again.
            auto* const entry = new FileTransferWidget(nullptr, *coreFile,
                                                       item.getContentAsFile().file, settings,
                                                       style, messageBoxManager);
            entry->setConversation(!personChat, personName, personOnline, network);
            // KHANDAQ (inbox #137): a preview of the history for new members says so.
            entry->setPreviewOnly(previewFiles
                                  && previewFiles(item.getContentAsFile().file.resumeFileId));
            connect(entry, &FileTransferWidget::heightChanged, this, [this, weak] {
                resizedLines.push_back(weak);
                resizedLater->start();
            });
            connect(entry, &FileTransferWidget::heldFileAccepted, this,
                    &ChatWidget::heldFileAccepted);
            connect(entry, &FileTransferWidget::groupFileSendCancelled, this,
                    &ChatWidget::groupFileSendCancelled);
            connect(entry, &FileTransferWidget::groupFileSentAgain, this,
                    &ChatWidget::groupFileSentAgain);
            connect(entry, &FileTransferWidget::groupFileWanted, this,
                    &ChatWidget::groupFileWanted);
            chatMessage->replaceContent(1, new ChatLineContentProxy(entry, 0, 1.0f));
        }
        return false;
    }

    QVector<AirAlbumGrid::Cell> cells;
    for (const qint64 cell : grid->cells) {
        AirAlbumGrid::Cell shown;
        const ChatLogIdx at(static_cast<size_t>(cell));
        if (cell >= 0
            && chatLog.at(at).getContentType() == ChatLogItem::ContentType::fileTransfer) {
            shown.here = true;
            shown.file = chatLog.at(at).getContentAsFile().file;
            // KHANDAQ (inbox #137): a preview of the history for new members says so.
            shown.previewOnly = previewFiles && previewFiles(shown.file.resumeFileId);
        }
        cells.append(shown);
    }
    // The reactions of all its items and of its caption together; the reply rides on item 0.
    QVector<Air::EntryMarks> marks;
    QString replyHeader = item.getContentAsFile().file.replyHeader;
    QVector<qint64> parts = grid->items;
    parts += grid->copies;
    for (const qint64 part : parts) {
        const ChatLogIdx at(static_cast<size_t>(part));
        if (part >= 0
            && chatLog.at(at).getContentType() == ChatLogItem::ContentType::fileTransfer) {
            marks.append(chatLog.shownMarks(chatLog.at(at).getContentAsFile().marks));
        }
    }
    const ChatLogItem& first = chatLog.at(quotingIdx(idx));
    if (first.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        replyHeader = first.getContentAsFile().file.replyHeader;
    }
    QString caption;
    bool captionEdited = false;
    if (grid->caption >= 0) {
        const ChatLogItem& words = chatLog.at(ChatLogIdx(static_cast<size_t>(grid->caption)));
        if (words.getContentType() == ChatLogItem::ContentType::message) {
            // KHANDAQ (task 27, docs/DESIGN-emoji.md): as drawn, without the emoji the rules hide.
            // KHANDAQ (15.12.2026, inbox #171): a forwarded album's caption is its line: its words,
            // the header over the album (lookOf).
            const QString said =
                AirStrings::transcriptWords(words.getContentAsMessage().message.content);
            caption = AirStrings::emojiLine(
                Air::FileLine::readTag(item.getContentAsFile().file.resumeFileId).forwarded
                    ? Air::FileLine::lineWords(said)
                    : said);
            marks.append(chatLog.shownMarks(words.getContentAsMessage().marks));
            captionEdited = words.getContentAsMessage().marks.edited;
        }
    }
    Air::EntryMarks merged = Air::Album::mergedMarks(marks);
    // KHANDAQ (task 24): an album whose caption was edited says so before its time, as a text does.
    merged.edited = captionEdited && !caption.trimmed().isEmpty();
    // The mark of an album of ours: two checks once every item has them.
    ChatMessage::AirLook albumLook = look;
    if (look.hasMark) {
        QVector<Air::EntryStatus> statuses;
        for (const qint64 part : grid->items) {
            if (part >= 0) {
                statuses.append(statusOf(chatLog.at(ChatLogIdx(static_cast<size_t>(part))), false));
            }
        }
        albumLook.status = Air::Album::mergedStatus(statuses);
    }

    const bool fresh = !chatMessage || !drawn;
    if (!drawn) {
        drawn = new AirAlbumGrid(*coreFile, settings, style, messageBoxManager);
        connect(drawn, &AirAlbumGrid::heldFileAccepted, this, &ChatWidget::heldFileAccepted);
        connect(drawn, &AirAlbumGrid::groupFileSendCancelled, this,
                &ChatWidget::groupFileSendCancelled);
        connect(drawn, &AirAlbumGrid::groupFileSentAgain, this, &ChatWidget::groupFileSentAgain);
        connect(drawn, &AirAlbumGrid::groupFileWanted, this, &ChatWidget::groupFileWanted);
    }
    drawn->setConversation(!personChat, personName, personOnline, network);
    drawn->setAlbum(cells, caption);
    if (!chatMessage) {
        // KHANDAQ (GRP-24): the album of a member says when its first file was sent (shownTime).
        chatMessage = ChatMessage::createAlbumMessage(albumLook, drawn,
                                                      shownTime(item.getContentAsFile()), merged,
                                                      replyHeader, documentCache, smileyPack,
                                                      settings, style);
    } else if (fresh) {
        chatMessage->replaceContent(1, new ChatLineContentProxy(drawn, 0, 1.0f));
    }
    const std::weak_ptr<ChatLine> line = chatMessage;
    if (fresh) {
        connect(drawn, &AirAlbumGrid::heightChanged, this, [this, line] {
            resizedLines.push_back(line);
            resizedLater->start();
        });
    }
    auto* const entry = static_cast<ChatMessage*>(chatMessage.get());
    const bool markChanged = entry->setStatus(albumLook.status);
    const bool authorChanged = entry->updateAuthor(albumLook);
    const bool quoteNameChanged = entry->setQuoted(albumLook.quoted);
    const bool replyChanged = entry->updateFileReply(replyHeader) || quoteNameChanged;
    const bool quoteChanged = entry->setQuoteDeleted(albumLook.quoteDeleted)
                              || entry->setQuoteCircle(albumLook.quoteCircle,
                                                       albumLook.quoteCirclePath)
                              // KHANDAQ (B1): what the message it quotes says now.
                              || entry->setQuoteWords(albumLook.quoteWords);
    entry->setQuoteNamed(albumLook.quoteNamed);
    if (entry->updateMarks(merged) || markChanged || authorChanged || replyChanged || quoteChanged
        || fresh) {
        resizedLines.push_back(chatMessage);
        resizedLater->start();
    }
    return true;
}
