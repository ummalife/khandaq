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

#include "customtextdocument.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/style.h"

#include <QDebug>
#include <QIcon>
#include <QPixmap>
#include <QUrl>

CustomTextDocument::CustomTextDocument(SmileyPack& smileyPack_,
    Settings& settings_, QObject* parent)
    : QTextDocument(parent)
    , smileyPack(smileyPack_)
    , settings(settings_)
{
    setUndoRedoEnabled(false);
    setUseDesignMetrics(false);
}

void CustomTextDocument::setEmojiSide(int side)
{
    emojiSide = side;
}

QVariant CustomTextDocument::loadResource(int type, const QUrl& name)
{
    if (type == QTextDocument::ImageResource && name.scheme() == "key") {
        const int side = emojiSide > 0 ? emojiSide : settings.getEmojiFontPointSize();
        QSize size = QSize(side, side);
        QString fileName = QUrl::fromPercentEncoding(name.toEncoded()).mid(4).toHtmlEscaped();

        std::shared_ptr<QIcon> icon = smileyPack.getAsIcon(fileName);
        emoticonIcons.append(icon);
        QPixmap picture = icon->pixmap(size);
        const qreal ratio = picture.devicePixelRatio();
        const QSize full = size * ratio;
        if (emojiSide > 0 && !picture.isNull() && picture.width() < full.width()
            && picture.height() < full.height()) {
            // A pack may hold pictures smaller than an emoji that stands alone.
            picture = picture.scaled(full, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            picture.setDevicePixelRatio(ratio);
        }
        return picture;
    }

    return QTextDocument::loadResource(type, name);
}
