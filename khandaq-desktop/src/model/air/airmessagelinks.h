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

#pragma once

#include <QString>
#include <QVector>

namespace Air {

/**
 * KHANDAQ (parity MSG-06): the links of the words of a message, for Copy Link of its menu, as iOS
 * (ChatMessageLinks) and Android (AirMessageLinks) find them; the rule of the three clients is in
 * tools/messages/message_links.json (reference: message_links_check.py).
 */
struct MessageLink
{
    MessageLink() = default;
    MessageLink(int start_, const QString& address_, const QString& target_);

    /** Where it stands in the words. */
    int start = 0;
    /** The link as the words write it: no scheme is added to it and nothing in it is encoded. */
    QString address;
    /** Where the bubble leads from it (Text::getLinkAt): "http://" before "www.example.com". */
    QString target;
};

/**
 * What the bubble shows as a link of these words (the visible words, without the head of a reply),
 * in the order it stands in them: what a press opens is what is copied. The bubble draws no
 * Markdown, so a link in the label of "[label](address)" is its own, and the address glued to the
 * label is none. Only the start of words longer than maxLinkWords is searched.
 */
constexpr int maxLinkWords = 16000;
QVector<MessageLink> messageLinks(const QString& words);

/**
 * KHANDAQ (X-6): every link the bubble draws in these words, however long they are, where it stands
 * in them: the formatting draws a link whole (docs/TEXT-FORMATTING.md section 3.6) and leads where
 * Copy Link copies from.
 */
QVector<MessageLink> bubbleLinks(const QString& words);

/** The link whose target was pressed, when it is one of links; null for another, or for none. */
const MessageLink* pressedLink(const QVector<MessageLink>& links, const QString& target);

/** What Copy Link copies: the link pressed when the words have it, else the first; or nothing. */
QString linkToCopy(const QVector<MessageLink>& links, const QString& pressedTarget);

} // namespace Air
