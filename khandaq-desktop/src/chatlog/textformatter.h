/*
    Copyright © 2017-2019 by The qTox Project Contributors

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

#pragma once

#include "src/model/air/airtextformat.h"

#include <QString>
#include <QVector>

#include <functional>

namespace TextFormatter
{
    QString highlightURI(const QString& message);

    /** KHANDAQ (X-6): a link or a mention of the words, where it stands in them (UTF-16) and where it leads. */
    struct Anchor
    {
        Anchor() = default;
        Anchor(int start_, int length_, const QString& href_, bool mention_)
            : start{start_}
            , length{length_}
            , href{href_}
            , mention{mention_}
        {
        }

        int start = 0;
        int length = 0;
        QString href;
        /** A mention of a member: ink and weight of its own (the stylesheet's a.mention). */
        bool mention = false;
    };

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md): the words a choice of Text formatting draws, as the
     * HTML of a bubble: the styles of `shown`, its quote lines, `anchors` on the units they cover,
     * the hidden units left out. `pictures` takes an escaped piece of words outside code and gives
     * it back with the pictures of its emoji (the smiley pack), or is empty for none.
     */
    QString wordsHtml(const Air::TextFormat::Shown& shown, const QVector<Anchor>& anchors,
                      const std::function<QString(const QString&)>& pictures);
} // namespace TextFormatter
