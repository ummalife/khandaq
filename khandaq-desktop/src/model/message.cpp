/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "message.h"
#include "friend.h"
#include "src/core/core.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airmodel.h"

#include <algorithm>
#include <cassert>
#include <utility>

namespace {
    /** The least room the first part keeps for the words of a reply: one UTF-8 character. */
    constexpr uint64_t replyWordsRoom = 4;
    /** How far ahead of the clock a last stamp may be and still be followed (Air::EntryStamps). */
    constexpr qint64 entryStampLeadMs = 1000;

    QStringList splitMessage(const QString& message, uint64_t maxLength)
    {
        QStringList splittedMsgs;
        QByteArray ba_message{message.toUtf8()};
        // KHANDAQ (0.2.58): the head of a reply (Air::replyHead) stays whole at the start of the
        // first part, with words after it: no part is cut inside the head or right after it, so
        // the first part is the reply and the parts after it plain text. A head too long to leave
        // room for words is cut as any text is; its quote takes 600 bytes at most
        // (Air::replyQuote), so only a name of hundreds of bytes could make it so long.
        const int headLength = Air::replyHeadLength(message);
        uint64_t keep =
            headLength > 0 ? static_cast<uint64_t>(message.left(headLength).toUtf8().size()) : 0;
        if (keep + replyWordsRoom > maxLength) {
            keep = 0;
        }
        const auto outsideHead = [&keep](int splitPos) {
            return splitPos > 0 && static_cast<uint64_t>(splitPos) >= keep;
        };
        while (static_cast<uint64_t>(ba_message.size()) > maxLength) {
            int splitPos = ba_message.lastIndexOf('\n', maxLength - 1);

            if (!outsideHead(splitPos)) {
                splitPos = ba_message.lastIndexOf(' ', maxLength - 1);
            }

            if (!outsideHead(splitPos)) {
                constexpr uint8_t firstOfMultiByteMask = 0xC0;
                constexpr uint8_t multiByteMask = 0x80;
                splitPos = maxLength;
                // don't split a utf8 character
                if ((ba_message[splitPos] & multiByteMask) == multiByteMask) {
                    while ((ba_message[splitPos] & firstOfMultiByteMask) != firstOfMultiByteMask) {
                        --splitPos;
                    }
                }
                --splitPos;
            }
            splittedMsgs.append(QString::fromUtf8(ba_message.left(splitPos + 1)));
            ba_message = ba_message.mid(splitPos + 1);
            // The parts after the first are plain text.
            keep = 0;
        }

        splittedMsgs.append(QString::fromUtf8(ba_message));
        return splittedMsgs;
    }
}
void MessageProcessor::SharedParams::onUserNameSet(const QString& username)
{
    QString sanename = username;
    sanename.remove(QRegularExpression("[\\t\\n\\v\\f\\r\\x0000]"));
    // Without Unicode properties \b only knows ASCII letters, so a Cyrillic or Arabic name never
    // matched and its owner was never told about a mention.
    const auto options =
        QRegularExpression::CaseInsensitiveOption | QRegularExpression::UseUnicodePropertiesOption;
    nameMention = QRegularExpression("\\b" + QRegularExpression::escape(username) + "\\b", options);
    sanitizedNameMention =
        QRegularExpression("\\b" + QRegularExpression::escape(sanename) + "\\b", options);
}

/**
 * @brief Set the public key on which a message should be highlighted
 * @param pk ToxPk in its hex string form
 */
void MessageProcessor::SharedParams::setPublicKey(const QString& pk)
{
    // no sanitization needed, we expect a ToxPk in its string form
    pubKeyMention = QRegularExpression("\\b" + pk + "\\b",
                                       QRegularExpression::CaseInsensitiveOption);
}

MessageProcessor::MessageProcessor(const MessageProcessor::SharedParams& sharedParams_)
    : sharedParams(sharedParams_)
{}

/**
 * @brief Converts an outgoing message into one (or many) sanitized Message(s)
 */
std::vector<Message> MessageProcessor::processOutgoingMessage(bool isAction, QString const& content, ExtensionSet extensions)
{
    std::vector<Message> ret;

    const auto maxSendingSize = extensions[ExtensionType::messages]
        ? sharedParams.getMaxExtendedMessageSize()
        : sharedParams.getMaxCoreMessageSize();

    const auto splitMsgs = splitMessage(content, maxSendingSize);

    ret.reserve(splitMsgs.size());

    // The parts of one text share its date, as they did; two texts written within one millisecond
    // do not (Air::EntryStamps).
    QDateTime timestamp = stamps.nextNow();
    std::transform(splitMsgs.begin(), splitMsgs.end(), std::back_inserter(ret),
                   [&](const QString& part) {
                       Message message;
                       message.isAction = isAction;
                       message.content = part;
                       message.timestamp = timestamp;
                       // In theory we could limit this only to the extensions
                       // required but since Core owns the splitting logic it
                       // isn't trivial to do that now
                       message.extensionSet = extensions;
                       return message;
                   });

    return ret;
}

qint64 Air::EntryStamps::next(qint64 nowMs)
{
    const bool followLast = last >= nowMs && last - nowMs < entryStampLeadMs;
    last = followLast ? last + 1 : nowMs;
    return last;
}

QDateTime Air::EntryStamps::nextNow()
{
    const qint64 nowMs = clock ? clock() : QDateTime::currentMSecsSinceEpoch();
    return QDateTime::fromMSecsSinceEpoch(next(nowMs));
}

void Air::EntryStamps::setClock(std::function<qint64()> now)
{
    clock = std::move(now);
}

qint64 Air::shownTimeMs(bool ours, qint64 sentMs, qint64 arrivedMs)
{
    const qint64 sent = std::max<qint64>(0, sentMs);
    const qint64 came = std::max<qint64>(0, arrivedMs);
    if (ours || came == 0) {
        return sent > 0 ? sent : came;
    }
    return sent > 0 ? std::min(sent, came) : came;
}

QDateTime shownTime(const Message& message)
{
    if (!message.sentAt.isValid() || !message.timestamp.isValid()
        || message.sentAt >= message.timestamp) {
        return message.timestamp;
    }
    return message.sentAt;
}

/**
 * @brief Converts an incoming message into a sanitized Message
 */
Message MessageProcessor::processIncomingCoreMessage(bool isAction, QString const& message)
{
    QDateTime timestamp = stamps.nextNow();
    auto ret = Message{};
    ret.isAction = isAction;
    ret.content = message;
    ret.timestamp = timestamp;

    if (detectingMentions) {
        auto nameMention = sharedParams.getNameMention();
        auto sanitizedNameMention = sharedParams.getSanitizedNameMention();
        auto pubKeyMention = sharedParams.getPublicKeyMention();
        // Only the words the author wrote count: a reply's header and quote name whom it answers.
        // KHANDAQ (15.12.2026, inbox #171): and the header lines of a forward name whom it came
        // from: the line of a forwarded file that named us took the fill of a mention, and so stood
        // apart from its picture in a group.
        int ownStart = Air::ownWordsStart(ret.content);
        const Air::ForwardHeaders forward = Air::forwardLineHeaders(ret.content.mid(ownStart));
        if (!forward.said.isEmpty()) {
            ownStart += forward.bodyStart;
        }
        const QString ownWords = ret.content.mid(ownStart);

        for (auto const& mention : {nameMention, sanitizedNameMention, pubKeyMention}) {
            auto matchIt = mention.globalMatch(ownWords);
            if (!matchIt.hasNext()) {
                continue;
            }

            auto match = matchIt.next();

            auto pos = static_cast<size_t>(ownStart + match.capturedStart());
            auto length = static_cast<size_t>(match.capturedLength());

            // skip matches on empty usernames
            if (length == 0) {
                continue;
            }

            ret.metadata.push_back({MessageMetadataType::selfMention, pos, pos + length});
            break;
        }
    }

    return ret;
}

Message MessageProcessor::processIncomingExtMessage(const QString& content)
{
    // Note: detectingMentions not implemented here since mentions are only
    // currently useful in group messages which do not support extensions. If we
    // were to support mentions we would probably want to do something more
    // intelligent anyways
    assert(detectingMentions == false);
    auto message = Message();
    message.timestamp = stamps.nextNow();
    message.content = content;
    message.extensionSet |= ExtensionType::messages;

    return message;
}

QDateTime MessageProcessor::nextEntryTime()
{
    return stamps.nextNow();
}

void MessageProcessor::setClock(std::function<qint64()> now)
{
    stamps.setClock(std::move(now));
}
