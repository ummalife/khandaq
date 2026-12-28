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

#include "airgrouptopics.h"

namespace Air {
namespace GroupTopics {

QString opName(Op op)
{
    switch (op) {
    case Op::New:
        return QStringLiteral("new");
    case Op::Edit:
        return QStringLiteral("edit");
    case Op::Close:
        return QStringLiteral("close");
    case Op::Open:
        return QStringLiteral("open");
    }
    return QString();
}

QString outcomeName(Outcome outcome)
{
    switch (outcome) {
    case Outcome::Taken:
        return QStringLiteral("taken");
    case Outcome::Unchanged:
        return QStringLiteral("unchanged");
    case Outcome::Limit:
        return QStringLiteral("limit");
    case Outcome::Dropped:
        return QStringLiteral("dropped");
    case Outcome::NotEvent:
        return QStringLiteral("notEvent");
    }
    return QString();
}

QString reasonName(Reason reason)
{
    switch (reason) {
    case Reason::None:
        return QString();
    case Reason::Prefix:
        return QStringLiteral("prefix");
    case Reason::Length:
        return QStringLiteral("length");
    case Reason::Hex:
        return QStringLiteral("hex");
    case Reason::Zero:
        return QStringLiteral("zero");
    case Reason::End:
        return QStringLiteral("end");
    case Reason::Fields:
        return QStringLiteral("fields");
    case Reason::Id:
        return QStringLiteral("id");
    case Reason::Op:
        return QStringLiteral("op");
    case Reason::At:
        return QStringLiteral("at");
    case Reason::Icon:
        return QStringLiteral("icon");
    case Reason::Title:
        return QStringLiteral("title");
    case Reason::Opened:
        return QStringLiteral("opened");
    case Reason::Named:
        return QStringLiteral("named");
    case Reason::State:
        return QStringLiteral("state");
    case Reason::Empty:
        return QStringLiteral("empty");
    case Reason::NotThisPacket:
        return QStringLiteral("notThisPacket");
    case Reason::Kind:
        return QStringLiteral("kind");
    case Reason::IconLength:
        return QStringLiteral("iconLength");
    case Reason::TitleLength:
        return QStringLiteral("titleLength");
    case Reason::Private:
        return QStringLiteral("private");
    case Reason::Edit:
        return QStringLiteral("edit");
    case Reason::Confirmed:
        return QStringLiteral("confirmed");
    case Reason::Role:
        return QStringLiteral("role");
    case Reason::Future:
        return QStringLiteral("future");
    }
    return QString();
}

QString atJoinName(AtJoin what)
{
    switch (what) {
    case AtJoin::Nothing:
        return QStringLiteral("nothing");
    case AtJoin::State:
        return QStringLiteral("state");
    case AtJoin::List:
        return QStringLiteral("list");
    }
    return QString();
}

bool readOp(const QString& name, Op* op)
{
    const Op ops[] = {Op::New, Op::Edit, Op::Close, Op::Open};
    for (const Op each : ops) {
        if (name == opName(each)) {
            *op = each;
            return true;
        }
    }
    return false;
}

bool names(Op op)
{
    return op == Op::New || op == Op::Edit;
}

BlockRead readBlock(const QString& text)
{
    // Not here yet: rule 4.
    Q_UNUSED(text)
    return BlockRead();
}

QString withoutBlock(const QString& text)
{
    // Not here yet: rule 4.
    Q_UNUSED(text)
    return QString();
}

QString writeBlock(const QString& topic, const QString& text)
{
    // Not here yet: rule 1.
    Q_UNUSED(topic)
    Q_UNUSED(text)
    return QString();
}

bool isTopicId(const QString& id)
{
    // Not here yet: rule 4.
    Q_UNUSED(id)
    return false;
}

bool EventRead::isEvent() const
{
    return !event.topic.isEmpty();
}

EventRead readEvent(const QString& text)
{
    // Not here yet: rule 7.
    Q_UNUSED(text)
    return EventRead();
}

QString wireLanguage(const QString& language)
{
    // Not here yet: rule 6.
    Q_UNUSED(language)
    return QString();
}

QString sentence(Op op, const QString& title, const QString& language)
{
    // Not here yet: rule 6.
    Q_UNUSED(op)
    Q_UNUSED(title)
    Q_UNUSED(language)
    return QString();
}

QString writeEvent(const QString& topic, Op op, quint64 at, const QString& icon,
                   const QString& title, const QString& language, const QString& heldTitle)
{
    // Not here yet: rule 6.
    Q_UNUSED(topic)
    Q_UNUSED(op)
    Q_UNUSED(at)
    Q_UNUSED(icon)
    Q_UNUSED(title)
    Q_UNUSED(language)
    Q_UNUSED(heldTitle)
    return QString();
}

bool iconOk(const QString& icon)
{
    // Not here yet: rule 6.
    Q_UNUSED(icon)
    return false;
}

QString titleOf(const QByteArray& raw)
{
    // Not here yet: rule 6.
    Q_UNUSED(raw)
    return QString();
}

bool validUtf8(const QByteArray& bytes)
{
    // Not here yet: rule 6.
    Q_UNUSED(bytes)
    return false;
}

Topic topicOf(quint64 openedAt, const QByteArray& opener, quint64 namedAt, const QByteArray& icon,
              const QByteArray& title, quint64 stateAt, bool closed)
{
    Topic topic;
    topic.openedAt = openedAt;
    if (openedAt != 0 && opener.size() == keyBytes) {
        topic.opener = opener;
    }
    topic.namedAt = namedAt;
    if (namedAt != 0) {
        topic.icon = icon;
        topic.title = title;
    }
    topic.stateAt = stateAt;
    topic.closed = stateAt != 0 && closed;
    return topic;
}

bool Topic::opened() const
{
    return openedAt != 0;
}

bool Topic::named() const
{
    return namedAt != 0;
}

bool Topic::stated() const
{
    return stateAt != 0;
}

bool Topic::operator==(const Topic& other) const
{
    return openedAt == other.openedAt && opener == other.opener && namedAt == other.namedAt
           && icon == other.icon && title == other.title && stateAt == other.stateAt
           && closed == other.closed;
}

bool Topic::operator!=(const Topic& other) const
{
    return !(*this == other);
}

Topic ofEvent(const Event& event, const QByteArray& author)
{
    // Not here yet: rule 17.
    Q_UNUSED(event)
    Q_UNUSED(author)
    return Topic();
}

Topic merge(const Topic& held, const Topic& came)
{
    // Not here yet: rule 18.
    Q_UNUSED(held)
    Q_UNUSED(came)
    return Topic();
}

Offer offer(Held* held, const QString& id, const Topic& came)
{
    // Not here yet: rules 18 and 19.
    Q_UNUSED(held)
    Q_UNUSED(id)
    Q_UNUSED(came)
    return Offer();
}

quint64 writeAt(Op op, const Topic& held, quint64 nowS)
{
    // Not here yet: rule 20.
    Q_UNUSED(op)
    Q_UNUSED(held)
    Q_UNUSED(nowS)
    return 0;
}

QByteArray record(const QString& id, const Topic& topic)
{
    // Not here yet: rule 23.
    Q_UNUSED(id)
    Q_UNUSED(topic)
    return QByteArray();
}

bool RecordRead::reads() const
{
    return !id.isEmpty();
}

RecordRead readRecord(const QByteArray& data, int from)
{
    // Not here yet: rule 24.
    Q_UNUSED(data)
    Q_UNUSED(from)
    return RecordRead();
}

bool isOurs(const QByteArray& data)
{
    // Not here yet: rule 22.
    Q_UNUSED(data)
    return false;
}

bool PacketRead::reads() const
{
    return kind != 0;
}

PacketRead readPacket(const QByteArray& data)
{
    // Not here yet: rules 22 to 24.
    Q_UNUSED(data)
    return PacketRead();
}

QByteArray statePacket(quint8 kind, int count, const QByteArray& digest)
{
    // Not here yet: rule 22.
    Q_UNUSED(kind)
    Q_UNUSED(count)
    Q_UNUSED(digest)
    return QByteArray();
}

QByteArray topicPacket(bool last, const QString& id, const Topic& topic)
{
    // Not here yet: rule 23.
    Q_UNUSED(last)
    Q_UNUSED(id)
    Q_UNUSED(topic)
    return QByteArray();
}

QVector<QByteArray> answerPackets(const Held& held)
{
    // Not here yet: rule 31.
    Q_UNUSED(held)
    return QVector<QByteArray>();
}

QByteArray preimage(const Held& held)
{
    // Not here yet: rule 25.
    Q_UNUSED(held)
    return QByteArray();
}

QByteArray digest(const Held& held)
{
    // Not here yet: rule 25.
    Q_UNUSED(held)
    return QByteArray();
}

bool Taking::taken() const
{
    return outcome == Outcome::Taken;
}

QString Taking::reasonText() const
{
    return reads ? QStringLiteral("reads:") + reasonName(reason) : reasonName(reason);
}

Taking takeEvent(const EventRead& read, bool privateMessage, bool edit, bool history,
                 bool authorNamed, GroupModeration::Role role, quint64 nowS)
{
    // Not here yet: rule 9.
    Q_UNUSED(read)
    Q_UNUSED(privateMessage)
    Q_UNUSED(edit)
    Q_UNUSED(history)
    Q_UNUSED(authorNamed)
    Q_UNUSED(role)
    Q_UNUSED(nowS)
    return Taking();
}

Taking takePacket(const PacketRead& read, GroupModeration::Role role, quint64 nowS)
{
    // Not here yet: rule 26.
    Q_UNUSED(read)
    Q_UNUSED(role)
    Q_UNUSED(nowS)
    return Taking();
}

bool sends(GroupModeration::Role ourRole, int held, bool community)
{
    // Not here yet: rules 29, 31 and 41.
    Q_UNUSED(ourRole)
    Q_UNUSED(held)
    Q_UNUSED(community)
    return false;
}

AtJoin atJoin(GroupModeration::Role ourRole, int held, GroupModeration::Role peerRole, bool community)
{
    // Not here yet: rule 29.
    Q_UNUSED(ourRole)
    Q_UNUSED(held)
    Q_UNUSED(peerRole)
    Q_UNUSED(community)
    return AtJoin::Nothing;
}

qint64 joinDelayMs(qint64 jitterMs)
{
    // Not here yet: rule 29.
    Q_UNUSED(jitterMs)
    return 0;
}

QString Asking::state(const QString& manager, GroupModeration::Role role, const QString& theirs,
                      const QString& ours)
{
    // Not here yet: rule 30.
    Q_UNUSED(manager)
    Q_UNUSED(role)
    Q_UNUSED(theirs)
    Q_UNUSED(ours)
    return QString();
}

QString Asking::settled(const QString& ours)
{
    // Not here yet: rule 30.
    Q_UNUSED(ours)
    return QString();
}

QString Asking::asked() const
{
    return askedNow;
}

QString Asking::next(const QString& manager, const QString& theirs, const QString& ours)
{
    // Not here yet: rule 30.
    Q_UNUSED(manager)
    Q_UNUSED(theirs)
    Q_UNUSED(ours)
    Q_UNUSED(waiting)
    Q_UNUSED(asks)
    return QString();
}

bool AnswerPace::answers(const QString& peer, qint64 nowS)
{
    // Not here yet: rule 31.
    Q_UNUSED(peer)
    Q_UNUSED(nowS)
    Q_UNUSED(answered)
    return false;
}

bool answersAsk(GroupModeration::Role ourRole, int held, bool community, bool same,
                AnswerPace* pace, const QString& peer, qint64 nowS)
{
    // Not here yet: rule 31.
    Q_UNUSED(ourRole)
    Q_UNUSED(held)
    Q_UNUSED(community)
    Q_UNUSED(same)
    Q_UNUSED(pace)
    Q_UNUSED(peer)
    Q_UNUSED(nowS)
    return false;
}

QString fileTopic(const QByteArray& fileId, bool group)
{
    // Not here yet: rule 14.
    Q_UNUSED(fileId)
    Q_UNUSED(group)
    return QString();
}

QString standsIn(const Message& message)
{
    // Not here yet: rule 33.
    Q_UNUSED(message)
    return QString();
}

QStringList rows(const QMap<QString, quint64>& openedAt, const QMap<QString, qint64>& latestMs)
{
    // Not here yet: rule 35.
    Q_UNUSED(openedAt)
    Q_UNUSED(latestMs)
    return QStringList();
}

} // namespace GroupTopics
} // namespace Air
