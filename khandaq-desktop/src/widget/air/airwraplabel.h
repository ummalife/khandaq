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

#include <QLabel>
#include <QTextOption>

class QTextLayout;

/**
 * KHANDAQ (inbox #62): words in full on as many lines as they take. It breaks between words where
 * a wrapped QLabel does, on the same lines, and inside a word too long for its line (a link, a key,
 * a name without spaces), which a QLabel keeps whole: such a word made its column wider than the
 * window gave it, which cut what stood beside it at the edge. Plain words, shown and never
 * selected; the rest is the QLabel's: the text, the font, the colour, the alignment. The status
 * message of the dossier, and (inbox #80) the line under the message field.
 */
class AirWrapLabel : public QLabel
{
    Q_OBJECT
public:
    explicit AirWrapLabel(QWidget* parent = nullptr);

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
    int heightForWidth(int width) const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    QSize margins() const;
    QSize laidOut(int width,
                  QTextOption::WrapMode wrap = QTextOption::WrapAtWordBoundaryOrAnywhere) const;
    /**
     * Lays the text out in lines of width, one under another as QPainter::drawText places the
     * lines of a QLabel; the size they take.
     */
    QSizeF layOut(QTextLayout& textLayout, qreal width,
                  QTextOption::WrapMode wrap = QTextOption::WrapAtWordBoundaryOrAnywhere) const;
};
