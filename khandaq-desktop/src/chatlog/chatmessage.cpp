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

#include "chatmessage.h"
#include "airbubble.h"
#include "chatlinecontentproxy.h"
#include "textformatter.h"
#include "content/filetransferwidget.h"
#include "content/image.h"
#include "content/notificationicon.h"
#include "content/spinner.h"
#include "content/airlabel.h"
#include "content/airlocationcard.h"
#include "content/airsystemline.h"
#include "content/text.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airlongtext.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagelinks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airtypescale.h"
#include "src/net/locationmaploader.h"
#include "src/persistence/emojirules.h"
#include "src/platform/interfacescale.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/translator.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"

#include <QDebug>
#include <QLocale>

#include <algorithm>

#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/persistence/history.h"

#define NAME_COL_WIDTH 90.0


ChatMessage::ChatMessage(DocumentCache& documentCache_, Settings& settings_,
    Style& style_)
    : documentCache{documentCache_}
    , settings{settings_}
    , style{style_}
{
}

ChatMessage::~ChatMessage() = default;

namespace {
/**
 * The time of an entry: hours and minutes, no seconds, in the digits of the app's language
 * (DESIGN.md, Bubbles: Meta). KHANDAQ (parity MSG-31): on the system's clock, 12 or 24 hours, in
 * the words of the app's language (docs/MESSAGE-TIME-AND-EDITS.md 2).
 */
QString entryTime(const QDateTime& date)
{
    return date.isValid()
               ? AirStrings::messageTimeText(date.toLocalTime().time(), Translator::locale())
               : QString();
}

/**
 * The ink of an author's name: their tone, or ink-2 for none. KHANDAQ (X-6, docs/TEXT-FORMATTING.md
 * section 7): the bubble's ink in a group while Colored names in groups is off.
 */
AirLabel::Ink authorInk(const ChatMessage::AirLook& look)
{
    if (look.tone < 0) {
        return AirLabel::Ink::Ink2;
    }
    return look.namesInInk ? AirLabel::Ink::Ink : AirLabel::Ink::Tone;
}

/**
 * The author and the time of an entry: contents 0 and 2. KHANDAQ (task 16, design/DESIGN.md "Typography"): both are
 * uses of the message size (author-name, message-meta), as message text is.
 */
AirLabel* authorLabel(const ChatMessage::AirLook& look, const Settings& settings)
{
    auto* const author = new AirAuthorName(look.who, authorInk(look), look.tone);
    author->setRole(look.role);
    author->setUse(AirTokens::TypeUse::AuthorName, settings);
    return author;
}

AirLabel* timeLabel(const QDateTime& date)
{
    return new AirLabel(entryTime(date), AirTokens::TextRole::Caption, AirLabel::Ink::Ink3, -1, true);
}

/** The time of an entry in a bubble, at the message size. A service line keeps the interface's (timeLabel). */
AirLabel* metaLabel(const QDateTime& date, const Settings& settings)
{
    AirLabel* const time = timeLabel(date);
    time->setUse(AirTokens::TypeUse::MessageMeta, settings);
    return time;
}

/** The quote of a reply, its name and words at the message size (quote-name, quote-text). */
AirQuote* quoteOf(const ChatMessage::AirLook& look, const QString& preview,
                  const Settings& settings)
{
    // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the message it quotes says now.
    auto* const quoted =
        new AirQuote(look.quoted, preview.isEmpty() || look.quoteWords.isEmpty() ? preview
                                                                                   : look.quoteWords);
    quoted->setDeleted(look.quoteDeleted);
    quoted->setCircle(look.quoteCircle, look.quoteCirclePath);
    quoted->setNamed(look.quoteNamed);
    quoted->setNameInInk(look.namesInInk);
    quoted->followMessageSize(settings);
    return quoted;
}

/**
 * KHANDAQ (owner, 28.11.2026): an entry its author changed says so before its time, as Telegram's
 * "edited 14:17", no longer on a line of its own under the text.
 */
QString editedLead(const Air::EntryMarks& marks)
{
    return marks.edited ? AirStrings::text(AirStrings::Text::MessageEdited) : QString();
}

/** Where the reactions under an entry take their pictures: where the messages take theirs. */
const SmileyPack* reactionPictures(const SmileyPack& smileyPack, const Settings& settings)
{
    return settings.getUseEmoticons() ? &smileyPack : nullptr;
}
} // namespace

QFont ChatMessage::bodyFont(Settings& settings)
{
    // KHANDAQ (task 16, stage 4): the message size and Heavier of the profile, the clamp counted
    // in the pixels the scale of the interface draws.
    const AppearanceDocument::Text text = settings.getMessageText();
    return AirStyle::instance().messageFont(text.messageSize, text.heavier,
                                            InterfaceScale::inForce() / 100.0, text.latin,
                                            text.arabic);
}

ChatLineContent* ChatMessage::createBody(const QString& rawMessage, const QString& sender,
                                         MessageType type, bool whole, int bodyStart, int& startEnd,
                                         QVector<int>& hiddenUnits,
                                         const QVector<Air::Mention>& mentions,
                                         DocumentCache& documentCache, SmileyPack& smileyPack,
                                         Settings& settings, Style& style)
{
    startEnd = -1;
    hiddenUnits.clear();
    // KHANDAQ (28.11.2026): a place shows its map and coordinates, as on the phones, never the
    // words it travels as ("khandaq-location:LAT,LON"). An action keeps the words of its line.
    Air::Location place;
    if (type != ACTION && Air::messageLocation(rawMessage, place)) {
        return new AirLocationCard(place, &settings, style, LocationMapLoader::instance());
    }

    const QString words = AirStrings::transcriptWords(rawMessage);
    // KHANDAQ (#102): the header of a forward stands on a line of its own.
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, without the emoji the rules hide
    // (Hide emoji of living beings decides of the living ones); "Emoji hidden" in the meta ink when
    // nothing visible is left of them. The history keeps them as they came.
    const bool hideLiving = settings.getHideLivingEmoji();
    const bool hiddenNote = type != ACTION && EmojiRules::hiddenNote(words.mid(bodyStart), hideLiving);
    const QString shown = hiddenNote ? AirStrings::text(AirStrings::Text::EmojiHidden)
                                     : EmojiRules::drawn(words.mid(bodyStart), hideLiving);
    // KHANDAQ (parity 28.11.2026, Android #247): all the formatting and the layout below cost as
    // much as the words are long, so long words show their start until Read more.
    Air::LongTextCut head;
    head.end = shown.size();
    head.next = shown.size();
    if (!whole && Air::isLongText(shown)) {
        head = Air::longTextHead(shown);
        startEnd = bodyStart + head.end;
    }
    // KHANDAQ (names, 30.11.2026, NAMES.md §4): only the mentions of members by their handles here
    // stand out (AirLook::mentions). The start shows the mentions it holds whole.
    QString headWords = shown.left(head.end);
    QVector<Air::MentionSpan> spans = Air::mentionSpans(shown, mentions);
    spans.erase(std::remove_if(spans.begin(), spans.end(),
                               [&head](const Air::MentionSpan& span) {
                                   return span.start + span.length > head.end;
                               }),
                spans.end());
    if (type == NORMAL && !hiddenNote && AirBubble::largeEmojiCount(EmojiRules::drawn(words, hideLiving)) > 0) {
        // KHANDAQ (#102): emoji and nothing else: no line before them or after.
        headWords = headWords.trimmed();
        spans.clear();
    }

    QString text;
    if (hiddenNote) {
        text = QStringLiteral("<span class=\"quote\">%1</span>").arg(headWords.toHtmlEscaped());
    } else {
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md): the words formatted as the choice of Settings >
        // Chats says, found on the words themselves, never on their HTML (section 9 of the
        // contract): the links the bubble draws and the mentions are never marks and stay whole
        // under Hide the marks; words longer than Air::TextFormat::wordsMax are drawn as under Off.
        // The start before Read more is formatted on its own.
        QVector<Air::TextFormat::Range> linkRanges;
        QVector<Air::TextFormat::Range> mentionRanges;
        QVector<TextFormatter::Anchor> anchors;
        for (const Air::MessageLink& link : Air::bubbleLinks(headWords)) {
            linkRanges.append({link.start, static_cast<int>(link.address.size())});
            anchors.append({link.start, static_cast<int>(link.address.size()), link.target, false});
        }
        for (const Air::MentionSpan& span : spans) {
            mentionRanges.append({span.start, span.length});
            // Each mention a link to the member; ink and bold (the stylesheet's "mention"), so it
            // holds on both themes and on the ground of a mention of you.
            anchors.append({span.start, span.length, Air::mentionLink(span.key), true});
        }
        const auto mode = static_cast<Air::TextFormat::Mode>(settings.getStylePreference());
        Air::TextFormat::Shown formatted = Air::TextFormat::shown(headWords, linkRanges, mentionRanges, mode);
        if (type == ACTION) {
            // The first line of an action follows its sender's name: it is no quote line, so that
            // a quote and an action may stand together.
            for (int unit = 0; unit < formatted.quote.size() && headWords.at(unit) != QLatin1Char('\n'); ++unit) {
                formatted.quote[unit] = false;
            }
        }
        for (int unit = 0; unit < formatted.hidden.size(); ++unit) {
            if (formatted.hidden.at(unit)) {
                hiddenUnits.append(unit);
            }
        }
        const bool pictures = settings.getUseEmoticons();
        text = TextFormatter::wordsHtml(formatted, anchors, [&smileyPack, pictures](const QString& escaped) {
            return pictures ? smileyPack.smileyfied(escaped) : escaped;
        });
    }
    auto textType = Text::NORMAL;
    // The start ends in an ellipsis when more words follow it, as on the phones.
    if (head.next < shown.size()) {
        text += QChar(0x2026);
    }

    switch (type) {
    case NORMAL:
        text = wrapDiv(text, "msg");
        break;
    case ACTION:
        textType = Text::ACTION;
        text = wrapDiv(QString("%1 %2").arg(sender.toHtmlEscaped(), text), "action");
        break;
    case ALERT:
        text = wrapDiv(text, "alert");
        break;
    }

    // Note: Eliding cannot be enabled for RichText items. (QTBUG-17207)
    // A copy takes the words the entry shows, never the markup of a reply. KHANDAQ (task 27): nor an
    // emoji the rules remove (EmojiRules::typed).
    const QString copied = EmojiRules::typed(words);
    auto* const body =
        new Text(documentCache, settings, style, text, bodyFont(settings), false,
                 type == ACTION ? QString("%1 %2").arg(sender, copied) : copied, textType);
    body->setDocumentMargin(0);
    // KHANDAQ (task 16, stage 4): the line spacing of the profile, on the words of the message; with
    // the system's face for Latin, Arabic takes the faces of its own choice by runs, whatever the
    // interface face of this desktop draws (design/DESIGN.md, "Appearance"). Each new font the log
    // gives the words reads both again (Text::followMessageText).
    body->followMessageText();
    // KHANDAQ (owner, 28.11.2026): each paragraph by its own direction, as on the phones: an
    // Arabic one stands at the right in an English interface, and its time goes under it, as the
    // last line has no room left at its end (ChatLine::layoutAir).
    body->setOwnDirection(true);
    return body;
}

ChatMessage::Ptr ChatMessage::createChatMessage(const AirLook& look, const QString& sender,
                                                const QString& rawMessage, MessageType type,
                                                const QDateTime& date, const Air::EntryMarks& marks,
                                                DocumentCache& documentCache, SmileyPack& smileyPack,
                                                Settings& settings, Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->spokenWho = look.spokenWho;
    msg->mentionsYou = type == ALERT;
    msg->rawText = rawMessage;
    msg->mentions = look.mentions;
    msg->quoted = look.quoted;
    msg->quoteRaw = rawMessage;
    msg->quoteNow = look.quoteWords;
    msg->senderName = sender;
    msg->messageType = type;
    msg->editable = true;
    if (type == ACTION) {
        msg->setAsAction();
    }
    msg->forwardLine = look.forward;
    msg->readForward();

    const Air::MessageText read = Air::readMessageText(rawMessage);
    msg->setLayout(Layout::AirEntry);
    msg->addColumn(authorLabel(look, settings), ColumnFormat());
    msg->drawnStyle = static_cast<int>(settings.getStylePreference());
    msg->addColumn(createBody(rawMessage, sender, type, false, msg->bodyStart, msg->startEnd,
                              msg->hiddenUnits, msg->mentions, documentCache, smileyPack, settings,
                              style),
                   ColumnFormat());
    AirLabel* const time = metaLabel(date, settings);
    time->setLead(editedLead(marks));
    msg->addColumn(time, ColumnFormat());
    if (look.hasMark) {
        msg->addColumn(new AirMark(look.status), ColumnFormat());
    }
    // Every message keeps a place for a quote and notes: an edit or a reaction may come later.
    const int quote = msg->getColumnCount();
    msg->addColumn(quoteOf(look, read.reply ? read.replyPreview : QString(), settings),
                   ColumnFormat());
    msg->addColumn(new AirEntryNotes(marks, reactionPictures(smileyPack, settings)), ColumnFormat());
    msg->setEntryParts(quote, quote + 1);
    // KHANDAQ (#102): and for the line of a forward, which an edit may make of it.
    auto* const forward = new AirForwardLine(QString());
    forward->setUse(AirTokens::TypeUse::ForwardLine, settings);
    msg->addColumn(forward, ColumnFormat());
    msg->setForwardPart(msg->getColumnCount() - 1);
    msg->showForward();
    // KHANDAQ (parity 28.11.2026): Read more, while the words show their start; an edit may make
    // them long later.
    msg->addColumn(new AirReadMore(msg->startEnd >= 0), ColumnFormat());
    msg->setMorePart(msg->getColumnCount() - 1);
    // KHANDAQ (26.11.2026): a private message of a group says so on its first line, on its ground.
    if (!look.privateNote.isEmpty()) {
        msg->addColumn(new AirPrivateNote(look.privateNote), ColumnFormat());
        msg->setPrivatePart(msg->getColumnCount() - 1);
    }
    msg->updateBubble(look.own);
    msg->updateLargeEmoji();
    return msg;
}

/**
 * @brief A line of the log that nobody wrote: a new member, a new name. Its words stand where the
 * text of the entries stands, without an author. KHANDAQ (30.11.2026, owner task 9): as plain text,
 * never markup, a name of a member apart (AirSystemLine).
 */
ChatMessage::Ptr ChatMessage::createChatInfoMessage(const Air::SystemRow& row,
                                                    SystemMessageType type, const QDateTime& date,
                                                    DocumentCache& documentCache, Settings& settings,
                                                    Style& style)
{
    std::ignore = type;
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));

    // KHANDAQ (owner task 9): compact, in the middle of the column (Layout::AirSystem).
    msg->setLayout(Layout::AirSystem);
    msg->addColumn(new AirLabel(QString(), AirTokens::TextRole::Label, AirLabel::Ink::Ink2, -1, false),
                   ColumnFormat());
    msg->addColumn(new AirSystemLine(row), ColumnFormat());
    msg->addColumn(timeLabel(date), ColumnFormat());
    msg->setAuthorShown(false);
    return msg;
}

ChatMessage::Ptr ChatMessage::createFileTransferMessage(
    const AirLook& look, CoreFile& coreFile, ToxFile file, const QDateTime& date,
    const Air::EntryMarks& marks, DocumentCache& documentCache, SmileyPack& smileyPack,
    Settings& settings, Style& style, IMessageBoxManager& messageBoxManager)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->spokenWho = look.spokenWho;

    msg->setLayout(Layout::AirEntry);
    msg->addColumn(authorLabel(look, settings), ColumnFormat());
    // KHANDAQ (#102): as wide as the bubble gives it (ChatLine::layoutEntry).
    auto* const entry =
        new FileTransferWidget(nullptr, coreFile, file, settings, style, messageBoxManager);
    msg->addColumn(new ChatLineContentProxy(entry, 0, 1.0f),
                   ColumnFormat(1.0, ColumnFormat::VariableSize));
    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a video message stands round, without a
    // bubble, and says who sent it as one element (section 6).
    if (entry->isCircle()) {
        msg->setCircle(true);
        entry->setCircleAuthor(look.own ? QString() : look.spokenWho);
    }
    msg->addColumn(metaLabel(date, settings), ColumnFormat());
    // A file of ours to a person takes the mark a message takes, at the far end of the text.
    if (look.hasMark) {
        msg->addColumn(new AirMark(look.status), ColumnFormat());
    }
    // KHANDAQ (28.11.2026): every file keeps a place for the quote of a reply, as a message does:
    // the reply a file of someone else was sent as may come after the file.
    const int quote = msg->getColumnCount();
    const Air::MessageText reply = Air::readMessageText(file.replyHeader);
    msg->quoted = look.quoted;
    msg->quoteRaw = file.replyHeader;
    msg->quoteNow = look.quoteWords;
    msg->addColumn(quoteOf(look, reply.reply ? reply.replyPreview : QString(), settings),
                   ColumnFormat());
    // A file is not edited, but people react to it.
    Air::EntryMarks reactions = marks;
    reactions.edited = false;
    msg->addColumn(new AirEntryNotes(reactions, reactionPictures(smileyPack, settings)),
                   ColumnFormat());
    msg->setEntryParts(quote, quote + 1);
    // KHANDAQ (15.12.2026, inbox #171, docs/DESIGN-forward-multi.md 5.1): and the line of a
    // forward, which says whom a forwarded file came from, from its line.
    auto* const forward = new AirForwardLine(QString());
    forward->setUse(AirTokens::TypeUse::ForwardLine, settings);
    msg->addColumn(forward, ColumnFormat());
    msg->setForwardPart(msg->getColumnCount() - 1);
    msg->forwardOfFile = true;
    msg->forwardLine = look.forward;
    msg->showForward();
    msg->updateBubble(look.own);

    return msg;
}

ChatMessage::Ptr ChatMessage::createAlbumMessage(const AirLook& look, QWidget* grid,
                                                const QDateTime& date, const Air::EntryMarks& marks,
                                                const QString& replyHeader,
                                                DocumentCache& documentCache,
                                                SmileyPack& smileyPack, Settings& settings,
                                                Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->spokenWho = look.spokenWho;

    // The columns of a file entry (createFileTransferMessage), so that everything that reads a
    // file's line reads an album's the same way.
    msg->setLayout(Layout::AirEntry);
    msg->addColumn(authorLabel(look, settings), ColumnFormat());
    msg->addColumn(new ChatLineContentProxy(grid, 0, 1.0f),
                   ColumnFormat(1.0, ColumnFormat::VariableSize));
    // KHANDAQ (task 24): its caption may be edited, and its time says so then (updateMarks).
    AirLabel* const time = metaLabel(date, settings);
    time->setLead(editedLead(marks));
    msg->addColumn(time, ColumnFormat());
    msg->editable = true;
    if (look.hasMark) {
        msg->addColumn(new AirMark(look.status), ColumnFormat());
    }
    const int quote = msg->getColumnCount();
    const Air::MessageText reply = Air::readMessageText(replyHeader);
    // KHANDAQ (names, 01.12.2026): the quote names whom it answers as a file's quote does.
    msg->quoted = look.quoted;
    msg->quoteRaw = replyHeader;
    msg->quoteNow = look.quoteWords;
    msg->addColumn(quoteOf(look, reply.reply ? reply.replyPreview : QString(), settings),
                   ColumnFormat());
    Air::EntryMarks reactions = marks;
    reactions.edited = false;
    msg->addColumn(new AirEntryNotes(reactions, reactionPictures(smileyPack, settings)),
                   ColumnFormat());
    msg->setEntryParts(quote, quote + 1);
    // KHANDAQ (15.12.2026, inbox #171, docs/DESIGN-forward-multi.md 5.1): and the line of a
    // forward, which says whom a forwarded file came from, from its line.
    auto* const forward = new AirForwardLine(QString());
    forward->setUse(AirTokens::TypeUse::ForwardLine, settings);
    msg->addColumn(forward, ColumnFormat());
    msg->setForwardPart(msg->getColumnCount() - 1);
    msg->forwardOfFile = true;
    msg->forwardLine = look.forward;
    msg->showForward();
    msg->updateBubble(look.own);
    return msg;
}

ChatMessage::Ptr ChatMessage::createCallEntry(const QString& words, bool own, const QDateTime& date,
                                              DocumentCache& documentCache, Settings& settings,
                                              Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->setLayout(Layout::AirEntry);
    msg->addColumn(new AirLabel(QString(), AirTokens::TextRole::Label, AirLabel::Ink::Ink2, -1, false),
                   ColumnFormat());
    msg->addColumn(new AirCallLine(words), ColumnFormat());
    msg->addColumn(metaLabel(date, settings), ColumnFormat());
    msg->setAuthorShown(false);
    msg->updateBubble(own);
    return msg;
}

ChatMessage::Ptr ChatMessage::createDayMark(const QString& text, DocumentCache& documentCache,
                                            Settings& settings, Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->setLayout(Layout::AirDay);
    // Three contents, as every line of the log has: a copied selection skips a line whose
    // content 1 says nothing.
    msg->addColumn(new AirPlateLabel(text, AirLabel::Ink::Ink2), ColumnFormat());
    msg->addColumn(new AirLabel(QString(), AirTokens::TextRole::Caption, AirLabel::Ink::Ink3, -1, false),
                   ColumnFormat());
    msg->addColumn(new AirLabel(QString(), AirTokens::TextRole::Caption, AirLabel::Ink::Ink3, -1, false),
                   ColumnFormat());
    return msg;
}

ChatMessage::Ptr ChatMessage::createUnreadMark(const QString& text, DocumentCache& documentCache,
                                               Settings& settings, Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    msg->setLayout(Layout::AirUnread);
    // KHANDAQ (#102): as a day mark in ink; three contents, as it has.
    msg->addColumn(new AirPlateLabel(text, AirLabel::Ink::Ink), ColumnFormat());
    for (int i = 0; i < 2; ++i) {
        msg->addColumn(new AirLabel(QString(), AirTokens::TextRole::Caption, AirLabel::Ink::Ink3,
                                    -1, false),
                       ColumnFormat());
    }
    return msg;
}

ChatMessage::Ptr ChatMessage::createTypingNotification(DocumentCache& documentCache,
        Settings& settings, Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));

    QFont baseFont = bodyFont(settings);

    // Note: "[user]..." is just a placeholder. The actual text is set in
    // ChatForm::setFriendTyping()
    //
    // FIXME: Due to circumstances, placeholder is being used in a case where
    // user received typing notifications constantly since contact came online.
    // This causes "[user]..." to be displayed in place of user nick, as long
    // as user will keep typing. Issue #1280
    msg->addColumn(new NotificationIcon(settings, style, QSize(18, 18)),
                   ColumnFormat(NAME_COL_WIDTH, ColumnFormat::FixedSize, ColumnFormat::Right));
    msg->addColumn(new Text(documentCache, settings, style, "[user]...", baseFont, false, ""),
                   ColumnFormat(1.0, ColumnFormat::VariableSize, ColumnFormat::Left));

    return msg;
}

/**
 * @brief Create message placeholder while chatform restructures text
 *
 * It can take a while for chatform to resize large amounts of text, thus
 * a message placeholder is needed to inform users about it.
 *
 * @return created message
 */
ChatMessage::Ptr ChatMessage::createBusyNotification(DocumentCache& documentCache,
        Settings& settings, Style& style)
{
    ChatMessage::Ptr msg = ChatMessage::Ptr(new ChatMessage(documentCache, settings, style));
    QFont baseFont = bodyFont(settings);
    baseFont.setPixelSize(baseFont.pixelSize() + 2);
    baseFont.setBold(true);

    msg->addColumn(new Text(documentCache, settings, style, QObject::tr("Reformatting text...", "Waiting for text to be reformatted"), baseFont, false, ""),
                   ColumnFormat(1.0, ColumnFormat::VariableSize, ColumnFormat::Center));

    return msg;
}

bool ChatMessage::setStatus(Air::EntryStatus status)
{
    auto* mark = qobject_cast<AirMark*>(getContent(3));
    if (!mark) {
        return false;
    }
    const bool wasShown = mark->isShown();
    mark->setStatus(status);
    return mark->isShown() != wasShown;
}

bool ChatMessage::setTime(const QDateTime& date)
{
    auto* const time =
        getLayout() == Layout::AirEntry ? qobject_cast<AirLabel*>(getContent(2)) : nullptr;
    const QString shown = entryTime(date);
    if (!time || time->getText() == shown) {
        return false;
    }
    time->setText(shown);
    return true;
}

bool ChatMessage::updateMessage(const QString& rawMessage, MessageType type,
                                const Air::EntryMarks& marks, SmileyPack& smileyPack,
                                const QVector<Air::Mention>& known)
{
    bool resized = updateMarks(marks);
    // KHANDAQ (#102): the line of a forward is in the language of now.
    resized = showForward() || resized;
    // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): a new choice of Text formatting draws the
    // words again, at once.
    const int formatting = static_cast<int>(settings.getStylePreference());
    if ((rawMessage == rawText && type == messageType && known == mentions && formatting == drawnStyle)
        || getLayout() != Layout::AirEntry) {
        return resized;
    }
    drawnStyle = formatting;
    // Its author changed the words, or the members it mentions are known now (KHANDAQ, names,
    // 30.11.2026): the text is drawn again, and so is the quote it opens with.
    rawText = rawMessage;
    mentions = known;
    quoteRaw = rawMessage;
    // As createChatMessage gives them.
    messageType = type;
    action = type == ACTION;
    mentionsYou = type == ALERT;
    updateBubble(isOwn());
    updateLargeEmoji();
    readForward();
    replaceContent(1, createBody(rawMessage, senderName, messageType, wholeText, bodyStart,
                                 startEnd, hiddenUnits, mentions, documentCache, smileyPack,
                                 settings, style));
    if (auto* const more = qobject_cast<AirReadMore*>(morePart())) {
        more->setShown(startEnd >= 0);
    }
    showForward();
    showQuote();
    return true;
}

bool ChatMessage::showsTextStart() const
{
    return startEnd >= 0;
}

int ChatMessage::textStartEnd() const
{
    return startEnd;
}

int ChatMessage::textStart() const
{
    return bodyStart;
}

int ChatMessage::drawnPosition(int typed) const
{
    const auto before = std::lower_bound(hiddenUnits.cbegin(), hiddenUnits.cend(), typed);
    return typed - static_cast<int>(std::distance(hiddenUnits.cbegin(), before));
}

bool ChatMessage::showWholeText(SmileyPack& smileyPack)
{
    if (startEnd < 0) {
        return false;
    }
    wholeText = true;
    drawnStyle = static_cast<int>(settings.getStylePreference());
    replaceContent(1, createBody(rawText, senderName, messageType, wholeText, bodyStart, startEnd,
                                 hiddenUnits, mentions, documentCache, smileyPack, settings, style));
    if (auto* const more = qobject_cast<AirReadMore*>(morePart())) {
        more->setShown(false);
    }
    return true;
}

bool ChatMessage::updateMarks(const Air::EntryMarks& marks)
{
    auto* const notes = qobject_cast<AirEntryNotes*>(notesPart());
    const bool notesResized = notes && notes->setNotes(marks);
    // KHANDAQ (owner, 28.11.2026): "edited" before the time widens it, and the time may then
    // leave the last line of the text for a line of its own. A file is not edited.
    auto* const time = editable ? qobject_cast<AirLabel*>(getContent(2)) : nullptr;
    const bool timeResized = time && time->setLead(editedLead(marks));
    return notesResized || timeResized;
}

bool ChatMessage::updateFileReply(const QString& replyHeader)
{
    quoteRaw = replyHeader;
    return showQuote();
}

bool ChatMessage::setQuoted(const Air::QuotedAuthor& author)
{
    quoted = author;
    return showQuote();
}

bool ChatMessage::showQuote()
{
    auto* const quote = qobject_cast<AirQuote*>(quotePart());
    if (!quote) {
        return false;
    }
    const Air::MessageText read = Air::readMessageText(quoteRaw);
    // KHANDAQ (B1): what the message it quotes says now, in place of the words of its head.
    const QString words = quoteNow.isEmpty() ? read.replyPreview : quoteNow;
    return quote->setQuote(quoted, read.reply ? words : QString());
}

bool ChatMessage::setQuoteWords(const QString& words)
{
    if (quoteNow == words) {
        return false;
    }
    quoteNow = words;
    return showQuote();
}

void ChatMessage::readForward()
{
    // An action is one line of its author, whatever it opens with.
    bodyStart = messageType != ACTION && rawText.contains(Air::forwardMark())
                    ? Air::forwardHeaders(AirStrings::transcriptWords(rawText)).bodyStart
                    : 0;
}

bool ChatMessage::showForward()
{
    auto* const line = qobject_cast<AirForwardLine*>(forwardPart());
    // KHANDAQ (inbox #113): a header that names us in Saved Messages is hidden with no line.
    // KHANDAQ (inbox #171): a file's or an album's line is its line's (AirLook::forward).
    const QString words =
        bodyStart > 0 || forwardOfFile ? AirStrings::forwardLine(forwardLine) : QString();
    if (!line || line->getSpokenText() == words) {
        return false;
    }
    line->setText(words);
    return true;
}

bool ChatMessage::setQuoteDeleted(bool deleted)
{
    auto* const quote = qobject_cast<AirQuote*>(quotePart());
    return quote && quote->setDeleted(deleted);
}

bool ChatMessage::setQuoteCircle(bool circle, const QString& path)
{
    auto* const quote = qobject_cast<AirQuote*>(quotePart());
    return quote && quote->setCircle(circle, path);
}

void ChatMessage::setQuoteNamed(bool named)
{
    auto* const quote = qobject_cast<AirQuote*>(quotePart());
    if (quote) {
        quote->setNamed(named);
    }
}

void ChatMessage::setQuoteNameInInk(bool inInk)
{
    auto* const quote = qobject_cast<AirQuote*>(quotePart());
    if (quote) {
        quote->setNameInInk(inInk);
    }
}

bool ChatMessage::updateAuthor(const AirLook& look)
{
    spokenWho = look.spokenWho;
    // KHANDAQ (task 26): a video message says who sent it in its own words.
    if (isCircle()) {
        const auto* const proxy = qobject_cast<ChatLineContentProxy*>(getContent(1));
        if (auto* const entry = proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget())
                                      : nullptr) {
            entry->setCircleAuthor(look.own ? QString() : look.spokenWho);
        }
    }
    // KHANDAQ (#102): a key we had in the group before makes it ours. KHANDAQ (inbox #113): the
    // line over a forward names its author once the chat knows their name.
    forwardLine = look.forward;
    const bool forwardChanged = showForward();
    const bool sideChanged = updateBubble(look.own) || forwardChanged;
    auto* const author = qobject_cast<AirLabel*>(getContent(0));
    if (!author) {
        return sideChanged;
    }
    // KHANDAQ (K-01, 29.11.2026, inbox #72): an entry under "Author not confirmed" takes the tone
    // of its author with their name once their copy proves it; a repaint, the height stays.
    author->setInk(authorInk(look), look.tone);
    auto* const named = qobject_cast<AirAuthorName*>(author);
    const bool roleChanged = named && named->setRole(look.role);
    if (author->getText() == look.who) {
        return sideChanged || roleChanged;
    }
    author->setText(look.who);
    return true;
}

bool ChatMessage::updateBubble(bool ours)
{
    using AirBubble::Fill;
    // A private message is private on either side, a mention of us in it changes nothing.
    const Fill filled = privatePart()          ? Fill::Private
                        : messageType == ALERT ? Fill::Mention
                        : ours                 ? Fill::Own
                                               : Fill::Other;
    return setBubble(filled, ours);
}

void ChatMessage::updateLargeEmoji()
{
    const Air::MessageText read = Air::readMessageText(rawText);
    const bool withQuote = read.reply && !read.replyPreview.isEmpty();
    // KHANDAQ (task 27): the words as drawn, without the emoji the rules hide.
    setLargeEmoji(messageType == NORMAL && !privatePart() && !withQuote
                  && AirBubble::largeEmojiCount(EmojiRules::drawn(AirStrings::transcriptWords(rawText),
                                                                  settings.getHideLivingEmoji()))
                         > 0);
}

QString ChatMessage::spokenText() const
{
    const auto spoken = [this](int column) {
        const ChatLineContent* const part = getContent(column);
        return part ? part->getSpokenText() : QString();
    };
    const auto spokenPart = [](const ChatLineContent* part) {
        return part ? part->getSpokenText() : QString();
    };
    switch (getLayout()) {
    case Layout::AirDay:
    case Layout::AirUnread:
        return spoken(0);
    // KHANDAQ (owner task 9): a system row says its words and its time, as it did as an entry.
    case Layout::AirSystem:
    case Layout::AirEntry: {
        const auto* const mark = qobject_cast<const AirMark*>(getContent(3));
        // KHANDAQ (26.11.2026): who gets a private message is said before its quote and words.
        const QString privateNote = spokenPart(privatePart());
        const QString quote = spokenPart(quotePart());
        // KHANDAQ (task 26, section 6): a video message names its author in its own words.
        return AirStrings::spokenEntry(
            isCircle() ? QString() : spokenWho, spoken(2), spoken(1),
            mark ? mark->getStatus() : Air::EntryStatus::None,
            mentionsYou,
            privateNote.isEmpty() || quote.isEmpty()
                ? privateNote + quote
                : privateNote + QStringLiteral(", ") + quote,
            spokenPart(notesPart()));
    }
    case Layout::Columns:
        break;
    }
    return ChatLine::spokenText();
}

QString ChatMessage::toString() const
{
    ChatLineContent* c = getContent(1);
    if (c)
        return c->getText();

    return QString();
}

bool ChatMessage::isAction() const
{
    return action;
}

void ChatMessage::setAsAction()
{
    action = true;
}

void ChatMessage::hideSender()
{
    ChatLineContent* c = getContent(0);
    if (c)
        c->hide();
}

void ChatMessage::hideDate()
{
    ChatLineContent* c = getContent(2);
    if (c)
        c->hide();
}

QString ChatMessage::wrapDiv(const QString& str, const QString& div)
{
    return QString("<p class=%1>%2</p>").arg(div, /*QChar(0x200E) + */ QString(str));
}
