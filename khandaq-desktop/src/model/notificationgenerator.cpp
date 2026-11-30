/*
    Copyright © 2020 by The qTox Project Contributors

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

#include "notificationgenerator.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/translator.h"

#include <QCollator>

namespace
{
    size_t getNumMessages(
        const QHash<const Friend*, size_t>& friendNotifications,
        const QHash<const Group* , size_t>& groupNotifications)
    {
        auto numMessages = std::accumulate(friendNotifications.begin(), friendNotifications.end(), 0);
        numMessages = std::accumulate(groupNotifications.begin(), groupNotifications.end(), numMessages);

        return numMessages;
    }

    size_t getNumChats(
        const QHash<const Friend*, size_t>& friendNotifications,
        const QHash<const Group* , size_t>& groupNotifications)
    {
        return friendNotifications.size() + groupNotifications.size();
    }

    QString generateMultiChatTitle(size_t numMessages)
    {
        // "3 new messages": the chats they came from follow, by name.
        return AirStrings::text(AirStrings::Text::NotifyNewMessages, static_cast<int>(numMessages));
    }

    template <typename T>
    QString generateSingleChatTitle(
        const QHash<T, size_t> numNotifications,
        T contact)
    {
        if (numNotifications[contact] > 1)
        {
            return AirStrings::text(AirStrings::Text::NotifyMessagesFrom,
                                    static_cast<int>(numNotifications[contact]))
                .arg(Names::isolate(contact->getDisplayedName()));
        }
        else
        {
            return contact->getDisplayedName();
        }
    }

    QString generateTitle(
        const QHash<const Friend*, size_t>& friendNotifications,
        const QHash<const Group* , size_t>& groupNotifications,
        const Friend* f)
    {
        auto numChats = getNumChats(friendNotifications, groupNotifications);
        if (numChats > 1)
        {
            return generateMultiChatTitle(getNumMessages(friendNotifications, groupNotifications));
        }
        else
        {
            return generateSingleChatTitle(friendNotifications, f);
        }
    }

    QString generateTitle(
        const QHash<const Friend*, size_t>& friendNotifications,
        const QHash<const Group* , size_t>& groupNotifications,
        const Group* g)
    {
        auto numChats = getNumChats(friendNotifications, groupNotifications);
        if (numChats > 1)
        {
            return generateMultiChatTitle(getNumMessages(friendNotifications, groupNotifications));
        }
        else
        {
            return generateSingleChatTitle(groupNotifications, g);
        }
    }

    QString generateContent(
        const QHash<const Friend*, size_t>& friendNotifications,
        const QHash<const Group*, size_t>& groupNotifications,
        QString lastMessage,
        const ToxPk& sender)
    {
        assert(friendNotifications.size() > 0 || groupNotifications.size() > 0);

        auto numChats = getNumChats(friendNotifications, groupNotifications);
        if (numChats > 1) {
            // Copy all names into a vector to simplify formatting logic between
            // multiple lists
            std::vector<QString> displayNames;
            displayNames.reserve(numChats);

            for (auto it = friendNotifications.begin(); it != friendNotifications.end(); ++it) {
                displayNames.push_back(it.key()->getDisplayedName());
            }

            for (auto it = groupNotifications.begin(); it != groupNotifications.end(); ++it) {
                displayNames.push_back(it.key()->getDisplayedName());
            }

            assert(displayNames.size() > 0);

            // Lexiographically sort all display names to ensure consistent formatting
            QCollator collator;
            std::sort(displayNames.begin(), displayNames.end(), [&] (const QString& a, const QString& b) {
                return collator.compare(a, b) < 1;
            });

            auto it = displayNames.begin();

            QString ret = *it;

            // Each name isolated, so an RLO in one does not turn the list after it around.
            ret = Names::isolate(ret);
            while (++it != displayNames.end()) {
                ret += ", " + Names::isolate(*it);
            }

            return ret;
        }
        else {
            if (groupNotifications.size() == 1) {
                // KHANDAQ (group notify parity, 2026-11-20): a member who left is in the peer list
                // no more, and the line began with ": ". The words alone then, as the band in the
                // window says them (Widget::showGroupBand).
                const QString name = groupNotifications.begin().key()->resolveToxPk(sender);
                return name.isEmpty() ? lastMessage
                                      : Names::isolate(name) + QStringLiteral(": ") + lastMessage;
            }

            return lastMessage;
        }
    }

    QPixmap getSenderAvatar(Profile* profile, const ToxPk& sender)
    {
        return profile ? profile->loadAvatar(sender) : QPixmap();
    }
} // namespace

NotificationGenerator::NotificationGenerator(
    INotificationSettings const& notificationSettings_,
    Profile* profile_)
    : notificationSettings(notificationSettings_)
    , profile(profile_)
{}

NotificationGenerator::~NotificationGenerator() = default;

NotificationData NotificationGenerator::friendMessageNotification(const Friend* f, const QString& message)
{
    friendNotifications[f]++;

    NotificationData ret;

    if (notificationSettings.getNotifyHide()) {
        ret.title = AirStrings::text(AirStrings::Text::NotifyNewMessage);
        return ret;
    }

    ret.title = generateTitle(friendNotifications, groupNotifications, f);
    ret.message = generateContent(friendNotifications, groupNotifications, message, f->getPublicKey());
    ret.pixmap = getSenderAvatar(profile, f->getPublicKey());

    return ret;
}

NotificationData NotificationGenerator::groupMessageNotification(const Group* g, const ToxPk& sender, const QString& message)
{
    groupNotifications[g]++;

    NotificationData ret;

    if (notificationSettings.getNotifyHide()){
        ret.title = AirStrings::text(AirStrings::Text::NotifyNewGroupMessage);
        return ret;
    }

    ret.title = generateTitle(friendNotifications, groupNotifications, g);
    ret.message = generateContent(friendNotifications, groupNotifications, message, sender);
    ret.pixmap = getSenderAvatar(profile, sender);

    return ret;
}

NotificationData NotificationGenerator::fileTransferNotification(const Friend* f, const QString& filename, size_t fileSize)
{
    friendNotifications[f]++;

    NotificationData ret;

    if (notificationSettings.getNotifyHide()) {
        ret.title = AirStrings::text(AirStrings::Text::NotifyIncomingFile);
        return ret;
    }

    // KHANDAQ (0.2.64): a voice note, a video or a photo by its kind, as the push previews of the
    // phones say it (Air::fileKindOf); any other file by its name.
    const QString kind = AirStrings::fileKindWords(filename);
    auto numChats = getNumChats(friendNotifications, groupNotifications);
    auto numMessages = getNumMessages(friendNotifications, groupNotifications);
    if (numChats > 1 || numMessages > 1)
    {
        ret.title = generateTitle(friendNotifications, groupNotifications, f);
        ret.message = generateContent(friendNotifications, groupNotifications,
                                      kind.isEmpty() ? AirStrings::fileWords(filename) : kind,
                                      f->getPublicKey());
    }
    else
    {
        // The person, then the file with its size: "File: plan.pdf (5.2 MB)", "Voice message
        // (43 KB)", "Video (5.2 MB)", "Photo (1.1 MB)".
        ret.title = f->getDisplayedName();
        const QString size = QStringLiteral(" (")
                             + AirStrings::byteSizeText(static_cast<qint64>(fileSize),
                                                        Translator::locale())
                             + QLatin1Char(')');
        ret.message = kind.isEmpty()
                          ? AirStrings::text(AirStrings::Text::FileMessage)
                                .arg(Names::isolate(filename) + size)
                          : kind + size;
    }

    ret.pixmap = getSenderAvatar(profile, f->getPublicKey());

    return ret;
}

NotificationData NotificationGenerator::groupInvitationNotification(const Friend* from,
                                                                    const QString& groupName)
{
    NotificationData ret;

    // An invitation is a notification of its own kind (E22): who invites, then to what.
    if (notificationSettings.getNotifyHide()) {
        ret.title = AirStrings::text(AirStrings::Text::InviteTag);
        return ret;
    }

    ret.title = from->getDisplayedName();
    // The name of the group as it came in the invitation: display-safe (NAMES.md §8).
    const QString shownGroup = Names::sanitizeDisplayText(groupName);
    ret.message = shownGroup.isEmpty()
                      ? AirStrings::text(AirStrings::Text::NotifyInvite)
                      : AirStrings::text(AirStrings::Text::NotifyInviteTo)
                            .arg(Names::isolate(shownGroup));
    ret.pixmap = getSenderAvatar(profile, from->getPublicKey());

    return ret;
}

NotificationData NotificationGenerator::friendRequestNotification(const ToxPk& sender, const QString& message)
{
    // A request is a notification of its own kind (E22), as its card says it: the person's words,
    // never their key, which says nothing to anyone.
    Q_UNUSED(sender)
    NotificationData ret;
    ret.title = AirStrings::text(AirStrings::Text::RequestTag);

    if (notificationSettings.getNotifyHide()) {
        return ret;
    }

    ret.message = message;

    return ret;
}

NotificationData NotificationGenerator::friendReactionNotification(const Friend* f,
                                                                   const QString& reaction)
{
    // KHANDAQ (0.2.64): a reaction stands alone, as a request does: it is no message, so it takes
    // no place in the counts of messages ("2 messages from Maryam"), and the next message counts
    // as before. With message text off it says only that there is one, and from nobody.
    NotificationData ret;

    if (notificationSettings.getNotifyHide()) {
        ret.title = AirStrings::text(AirStrings::Text::NotifyNewReaction);
        return ret;
    }

    ret.title = f->getDisplayedName();
    ret.message = reaction;
    ret.pixmap = getSenderAvatar(profile, f->getPublicKey());

    return ret;
}

NotificationData NotificationGenerator::groupReactionNotification(const Group* g,
                                                                  const ToxPk& sender,
                                                                  const QString& reaction)
{
    NotificationData ret;

    if (notificationSettings.getNotifyHide()) {
        ret.title = AirStrings::text(AirStrings::Text::NotifyNewReaction);
        return ret;
    }

    // The group, then who reacted and the words, as a message of the group says it.
    ret.title = g->getDisplayedName();
    const QString name = g->resolveToxPk(sender);
    ret.message = name.isEmpty() ? reaction : Names::isolate(name) + QStringLiteral(": ") + reaction;
    ret.pixmap = getSenderAvatar(profile, sender);

    return ret;
}

void NotificationGenerator::onNotificationActivated()
{
    friendNotifications = {};
    groupNotifications = {};
}
