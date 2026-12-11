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

#include <QImage>
#include <QPainterPath>
#include <QPointF>
#include <QRectF>
#include <QRgb>
#include <QSize>
#include <QString>
#include <QVector>

class QFont;
class QPainter;

/**
 * KHANDAQ (parity MED-02, 11.12.2026): Draw and write, the second edit of a photo before it is sent, as Android has it
 * (PhotoMarkupActivity, PhotoMarkupView and PhotoMarkupMath; iOS hands the photo to the markup of QuickLook). Lines
 * are drawn in one of six colours and words put on the photo are moved where they go. The marks are kept in the
 * pixels of the picture they are drawn on (Air::PhotoEdit::read), so the copy written has them where they were seen
 * on any screen; the line and the words are sized by the picture, so that they look the same on a small photo and on
 * a large one. What goes is a new JPEG of the picture with the marks drawn on it, as an edit of Air::PhotoEdit goes:
 * its pixels and the photo's colour profile alone. Nothing here logs.
 */
namespace Air {
namespace PhotoMarkup {

/** The most characters of one piece of words (Android's MAX_TEXT_CHARS). */
constexpr int mostTextChars = 120;

/** The colours of the swatches, in their order, as Android's: white, black, red, yellow, green, blue. */
enum class Colour
{
    White,
    Black,
    Red,
    Yellow,
    Green,
    Blue,
};

/** Every colour, in the order of the swatches. */
QVector<Colour> colours();
/** The colour drawn, opaque. */
QRgb rgbOf(Colour colour);

/** The width of a line in the picture's pixels: a 150th of its longer side, at least 2. */
qreal lineWidth(const QSize& picture);
/** The size of words in the picture's pixels: a 16th of its longer side, at least 12. */
qreal wordsSize(const QSize& picture);
/** The halo round words of colour, so they read on any photo: translucent white round a dark colour, else black. */
QRgb haloOf(QRgb colour);

/** One mark on the picture, in its pixels: a line, or words. */
struct Mark
{
    enum class Kind
    {
        Line,
        Words,
    };
    Kind kind = Kind::Line;
    QRgb colour = 0;
    /** Line: its width, and the points it went through, in their order. */
    qreal width = 0;
    QVector<QPointF> points;
    /** Words: what they say, their size and their middle. */
    QString text;
    qreal size = 0;
    QPointF at;
};

/** A line of colour on a picture of size, started at from. */
Mark line(QRgb colour, const QSize& picture, const QPointF& from);
/**
 * Words of colour on a picture of size, in its middle: typed without the spaces round it and cut at mostTextChars
 * (wordsOf). A mark with no text when nothing is left.
 */
Mark words(QRgb colour, const QString& typed, const QSize& picture);
/** typed without the spaces and line breaks round it, its line breaks spaces, withinLimit. */
QString wordsOf(const QString& typed);
/** typed, cut at mostTextChars characters (UTF-16, as Android's field counts them), never half of one. */
QString withinLimit(const QString& typed);

/**
 * The path of a line through points: through the middle of each step, so it is smooth however fast the pointer went,
 * to the last point; one point alone is a dot (a path a hundredth of a pixel long, which its round cap shows).
 */
QPainterPath pathOf(const QVector<QPointF>& points);
/** point kept on a picture of size. */
QPointF keptOn(const QPointF& point, const QSize& picture);

/** The face words are drawn in: face itself in bold, size pixels high. */
QFont fontOf(const QFont& face, qreal size);
/** The outline of words, their middle at their point: what is filled with their colour. */
QPainterPath wordsPath(const Mark& words, const QFont& face);
/** Where words take a press: their outline's box, padded by three tenths of their size round it. */
QRectF boxOf(const Mark& words, const QFont& face);
/** The words under point, the ones put last first, as they are drawn over the others; -1 for none. */
int wordsAt(const QVector<Mark>& marks, const QPointF& point, const QFont& face);

/** Draws mark onto painter, in the picture's pixels: a line with round ends, words over their halo. */
void paint(QPainter& painter, const Mark& mark, const QFont& face);
/** A copy of picture with marks drawn on it, in their order; picture itself is never drawn on. */
QImage drawn(const QImage& picture, const QVector<Mark>& marks, const QFont& face);

} // namespace PhotoMarkup
} // namespace Air
