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

#include "airphotomarkup.h"

#include <QColor>
#include <QFont>
#include <QFontMetricsF>
#include <QPainter>
#include <QPen>

#include <algorithm>

namespace Air {
namespace PhotoMarkup {

namespace {

/** The colours of Android's swatches (Color.WHITE, Color.BLACK and the four of Material it names). */
constexpr QRgb whiteRgb = 0xffffffffu;
constexpr QRgb blackRgb = 0xff000000u;
constexpr QRgb redRgb = 0xffe53935u;
constexpr QRgb yellowRgb = 0xfffdd835u;
constexpr QRgb greenRgb = 0xff43a047u;
constexpr QRgb blueRgb = 0xff1e88e5u;
/** The halo round words: translucent white round a dark colour, translucent black round a light one. */
constexpr QRgb lightHalo = 0xccffffffu;
constexpr QRgb darkHalo = 0xcc000000u;
/** A colour is dark below half of the most the weighted sum of its channels comes to (Android's 128 000). */
constexpr int darkBelow = 128000;
/** How far a dot reaches: a line this long, which its round cap shows as a dot. */
constexpr qreal dotLength = 0.01;
/** The room round words that still takes a press, in their size. */
constexpr qreal boxPadding = 0.3;
/** The halo: its outer and its inner part, as widths in the size of the words (Android's shadow of 0.08). */
constexpr qreal haloOuter = 0.16;
constexpr qreal haloInner = 0.08;

int longerSide(const QSize& picture)
{
    return std::max(picture.width(), picture.height());
}

bool isLineBreak(QChar c)
{
    return c == QLatin1Char('\n') || c == QLatin1Char('\r') || c == QChar(QChar::LineSeparator)
           || c == QChar(QChar::ParagraphSeparator);
}

} // namespace

QVector<Colour> colours()
{
    return {Colour::White, Colour::Black, Colour::Red, Colour::Yellow, Colour::Green, Colour::Blue};
}

QRgb rgbOf(Colour colour)
{
    switch (colour) {
    case Colour::White:
        return whiteRgb;
    case Colour::Black:
        return blackRgb;
    case Colour::Red:
        return redRgb;
    case Colour::Yellow:
        return yellowRgb;
    case Colour::Green:
        return greenRgb;
    case Colour::Blue:
        return blueRgb;
    }
    return whiteRgb;
}

qreal lineWidth(const QSize& picture)
{
    return std::max<qreal>(2, longerSide(picture) / 150.0);
}

qreal wordsSize(const QSize& picture)
{
    return std::max<qreal>(12, longerSide(picture) / 16.0);
}

QRgb haloOf(QRgb colour)
{
    const int weight = qRed(colour) * 299 + qGreen(colour) * 587 + qBlue(colour) * 114;
    return weight < darkBelow ? lightHalo : darkHalo;
}

Mark line(QRgb colour, const QSize& picture, const QPointF& from)
{
    Mark mark;
    mark.kind = Mark::Kind::Line;
    mark.colour = colour;
    mark.width = lineWidth(picture);
    mark.points.append(from);
    return mark;
}

QString wordsOf(const QString& typed)
{
    QString text = typed;
    for (QChar& c : text) {
        if (isLineBreak(c)) {
            c = QLatin1Char(' ');
        }
    }
    return withinLimit(text.trimmed()).trimmed();
}

QString withinLimit(const QString& typed)
{
    if (typed.size() <= mostTextChars) {
        return typed;
    }
    // Never the first half of a character outside the basic plane.
    return typed.left(typed.at(mostTextChars - 1).isHighSurrogate() ? mostTextChars - 1 : mostTextChars);
}

Mark words(QRgb colour, const QString& typed, const QSize& picture)
{
    Mark mark;
    mark.kind = Mark::Kind::Words;
    mark.colour = colour;
    mark.text = wordsOf(typed);
    mark.size = wordsSize(picture);
    mark.at = QPointF(picture.width() / 2.0, picture.height() / 2.0);
    return mark;
}

QPainterPath pathOf(const QVector<QPointF>& points)
{
    QPainterPath path;
    if (points.isEmpty()) {
        return path;
    }
    path.moveTo(points.first());
    for (int i = 1; i < points.size(); ++i) {
        const QPointF& last = points.at(i - 1);
        path.quadTo(last, (last + points.at(i)) / 2.0);
    }
    path.lineTo(points.size() > 1 ? points.last() : points.first() + QPointF(dotLength, 0));
    return path;
}

QPointF keptOn(const QPointF& point, const QSize& picture)
{
    return QPointF(std::max<qreal>(0, std::min<qreal>(picture.width(), point.x())),
                   std::max<qreal>(0, std::min<qreal>(picture.height(), point.y())));
}

QFont fontOf(const QFont& face, qreal size)
{
    QFont font(face);
    font.setBold(true);
    font.setPixelSize(std::max(1, qRound(size)));
    // The same outline at every scale: on the screen and in the copy written.
    font.setHintingPreference(QFont::PreferNoHinting);
    return font;
}

QPainterPath wordsPath(const Mark& words, const QFont& face)
{
    QPainterPath path;
    if (words.text.isEmpty()) {
        return path;
    }
    const QFont font = fontOf(face, words.size);
    const QFontMetricsF metrics(font);
    const qreal width = metrics.horizontalAdvance(words.text);
    // In the middle across, and the middle of their ascent and descent on their point, as Android draws them.
    const QPointF baseline(words.at.x() - width / 2.0, words.at.y() + (metrics.ascent() - metrics.descent()) / 2.0);
    path.addText(baseline, font, words.text);
    return path;
}

QRectF boxOf(const Mark& words, const QFont& face)
{
    if (words.text.isEmpty()) {
        return QRectF();
    }
    const QFontMetricsF metrics(fontOf(face, words.size));
    const qreal halfWidth = metrics.horizontalAdvance(words.text) / 2.0;
    const qreal pad = words.size * boxPadding;
    const qreal halfHeight = words.size / 2.0;
    return QRectF(QPointF(words.at.x() - halfWidth - pad, words.at.y() - halfHeight - pad),
                  QPointF(words.at.x() + halfWidth + pad, words.at.y() + halfHeight + pad));
}

int wordsAt(const QVector<Mark>& marks, const QPointF& point, const QFont& face)
{
    for (int i = marks.size() - 1; i >= 0; --i) {
        const Mark& mark = marks.at(i);
        if (mark.kind == Mark::Kind::Words && boxOf(mark, face).contains(point)) {
            return i;
        }
    }
    return -1;
}

void paint(QPainter& painter, const Mark& mark, const QFont& face)
{
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing, true);
    if (mark.kind == Mark::Kind::Line) {
        if (!mark.points.isEmpty()) {
            painter.setPen(QPen(QColor::fromRgba(mark.colour), mark.width, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
            painter.setBrush(Qt::NoBrush);
            painter.drawPath(pathOf(mark.points));
        }
        painter.restore();
        return;
    }
    const QPainterPath path = wordsPath(mark, face);
    if (!path.isEmpty()) {
        const QColor halo = QColor::fromRgba(haloOf(mark.colour));
        QColor outer = halo;
        outer.setAlphaF(halo.alphaF() / 2.0);
        painter.setBrush(Qt::NoBrush);
        painter.setPen(QPen(outer, mark.size * haloOuter, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        painter.drawPath(path);
        painter.setPen(QPen(halo, mark.size * haloInner, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        painter.drawPath(path);
        painter.fillPath(path, QColor::fromRgba(mark.colour));
    }
    painter.restore();
}

QImage drawn(const QImage& picture, const QVector<Mark>& marks, const QFont& face)
{
    if (picture.isNull()) {
        return QImage();
    }
    // The painter takes a copy of its own of a picture shared, even one already in that format.
    QImage copy = picture.convertToFormat(picture.hasAlphaChannel() ? QImage::Format_ARGB32_Premultiplied
                                                                     : QImage::Format_RGB32);
    if (copy.isNull()) {
        return QImage();
    }
    QPainter painter(&copy);
    for (const Mark& mark : marks) {
        paint(painter, mark, face);
    }
    painter.end();
    return copy;
}

} // namespace PhotoMarkup
} // namespace Air
