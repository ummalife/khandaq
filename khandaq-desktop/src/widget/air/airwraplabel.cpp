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

#include "airwraplabel.h"

#include <QFontMetricsF>
#include <QPainter>
#include <QStyle>
#include <QTextLayout>

#include <algorithm>
#include <cmath>

AirWrapLabel::AirWrapLabel(QWidget* parent)
    : QLabel(parent)
{
    setTextFormat(Qt::PlainText);
    // The height for the width of a wrapped label, by which the layouts measure it.
    setWordWrap(true);
}

QSize AirWrapLabel::sizeHint() const
{
    // What a wrapped QLabel asks for: 80 average characters wide, or a half or a quarter of
    // that for a text of a few lines.
    const QFontMetrics metrics = fontMetrics();
    const int width = std::min(metrics.averageCharWidth() * 80, maximumWidth()) - margins().width();
    QSize size = laidOut(width);
    if (size.height() < 4 * metrics.lineSpacing() && size.width() > width / 2) {
        size = laidOut(width / 2);
    }
    if (size.height() < 2 * metrics.lineSpacing() && size.width() > width / 4) {
        size = laidOut(width / 4);
    }
    return (size + margins()).expandedTo(minimumSize());
}

QSize AirWrapLabel::minimumSizeHint() const
{
    // As narrow as its widest character: no word makes it, or its column, any wider.
    const int narrowest = laidOut(0, QTextOption::WrapAnywhere).width();
    return QSize(narrowest, laidOut(QWIDGETSIZE_MAX).height()) + margins();
}

int AirWrapLabel::heightForWidth(int width) const
{
    return laidOut(width - margins().width()).height() + margins().height();
}

void AirWrapLabel::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    drawFrame(&painter);
    const QRectF area = contentsRect();
    QTextLayout textLayout;
    const qreal height = layOut(textLayout, area.width()).height();
    qreal top = area.top();
    if (alignment() & Qt::AlignBottom) {
        top += area.height() - height;
    } else if (alignment() & Qt::AlignVCenter) {
        top += (area.height() - height) / 2;
    }
    painter.setPen(QPen(palette().brush(foregroundRole()), 1));
    textLayout.draw(&painter, QPointF(area.left(), top));
}

QSize AirWrapLabel::margins() const
{
    const QMargins around = contentsMargins();
    return QSize(around.left() + around.right(), around.top() + around.bottom());
}

QSize AirWrapLabel::laidOut(int width, QTextOption::WrapMode wrap) const
{
    QTextLayout textLayout;
    const QSizeF size = layOut(textLayout, width, wrap);
    return QSize(static_cast<int>(std::ceil(size.width())),
                 static_cast<int>(std::ceil(size.height())));
}

QSizeF AirWrapLabel::layOut(QTextLayout& textLayout, qreal width, QTextOption::WrapMode wrap) const
{
    // The text as QPainter::drawText has it from a QLabel: a line break starts a line, a tab
    // or a carriage return is a space, and it reads in the direction of its own script.
    QString words = text();
    words.replace(QLatin1Char('\r'), QLatin1Char(' '));
    words.replace(QLatin1Char('\t'), QLatin1Char(' '));
    words.replace(QLatin1Char('\n'), QChar::LineSeparator);
    const Qt::LayoutDirection direction = words.isRightToLeft() ? Qt::RightToLeft : Qt::LeftToRight;
    QTextOption option(QStyle::visualAlignment(direction, alignment()) & Qt::AlignHorizontal_Mask);
    option.setTextDirection(direction);
    option.setWrapMode(wrap);
    textLayout.setText(words);
    textLayout.setFont(font());
    textLayout.setTextOption(option);

    const qreal leading = QFontMetricsF(font()).leading();
    qreal height = -leading;
    qreal widest = 0;
    textLayout.beginLayout();
    for (QTextLine line = textLayout.createLine(); line.isValid(); line = textLayout.createLine()) {
        line.setLineWidth(width);
        // Each line starts on a whole pixel.
        height = std::ceil(height + leading);
        line.setPosition(QPointF(0, height));
        height += line.ascent() + line.descent();
        widest = std::max(widest, line.naturalTextWidth());
    }
    textLayout.endLayout();
    return QSizeF(widest, std::max<qreal>(0, height));
}
