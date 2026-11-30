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

#include "airsystemline.h"

#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QCursor>
#include <QGraphicsSceneHoverEvent>
#include <QGuiApplication>
#include <QPainter>
#include <QStyle>
#include <QTextBoundaryFinder>
#include <QTextLayout>

#include <algorithm>
#include <tuple>

using AirTokens::Color;
using AirTokens::TextRole;

namespace {
AirStyle& air()
{
    return AirStyle::instance();
}

/** The words of the row without the marks that isolate its names, as a copy takes them. */
QString withoutMarks(QString words)
{
    words.remove(QChar(Air::isolateOpen));
    words.remove(QChar(Air::isolateClose));
    return words;
}
} // namespace

AirSystemLine::AirSystemLine(const Air::SystemRow& row_)
    : row{row_}
    , rowNames{row_.names()}
    , opening(rowNames.size(), false)
{
    // The pointer is a hand over a name that opens a menu.
    setAcceptHoverEvents(true);
}

AirSystemLine::~AirSystemLine() = default;

void AirSystemLine::setRow(const Air::SystemRow& row_)
{
    prepareGeometryChange();
    row = row_;
    rowNames = row.names();
    // A name of the new words opens a menu as one of its key did.
    opening = QVector<bool>(rowNames.size(), false);
    setOpens(opensKey);
    selectionAnchor = -1;
    selectionEnd = -1;
    layOut();
    update();
}

const Air::SystemRow& AirSystemLine::getRow() const
{
    return row;
}

bool AirSystemLine::setOpens(const std::function<bool(const QString& key)>& opens_)
{
    opensKey = opens_;
    bool changed = false;
    for (int i = 0; i < rowNames.size(); ++i) {
        const QString& key = rowNames.at(i).key;
        const bool opens = !key.isEmpty() && opens_ && opens_(key);
        changed = changed || opening.at(i) != opens;
        opening[i] = opens;
    }
    if (changed) {
        update();
    }
    return changed;
}

const QVector<Air::SystemRowName>& AirSystemLine::names() const
{
    return rowNames;
}

bool AirSystemLine::opens(int index) const
{
    return opening.value(index, false);
}

QFont AirSystemLine::wordsFont() const
{
    return air().font(TextRole::Caption);
}

void AirSystemLine::layOut()
{
    if (width <= 0) {
        layout.reset();
        size = QSizeF();
        return;
    }
    layout.reset(new QTextLayout(row.text(), wordsFont()));
    QTextOption option;
    option.setWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
    // The words of the row are the interface's, in its direction, at its start edge.
    const Qt::LayoutDirection direction = QGuiApplication::layoutDirection();
    option.setTextDirection(direction);
    option.setAlignment(QStyle::visualAlignment(direction, Qt::AlignLeft));
    layout->setTextOption(option);
    // Each line in the height the type scale gives it, its words in the middle of it.
    const qreal lineHeight = air().lineHeight(TextRole::Caption);
    qreal y = 0;
    layout->beginLayout();
    for (QTextLine line = layout->createLine(); line.isValid(); line = layout->createLine()) {
        line.setLineWidth(width);
        line.setPosition(QPointF(0, y + (lineHeight - line.height()) / 2));
        y += lineHeight;
    }
    layout->endLayout();
    size = QSizeF(width, y);
}

int AirSystemLine::positionAt(QPointF pos, bool onChar) const
{
    if (!layout || layout->lineCount() == 0) {
        return -1;
    }
    const qreal lineHeight = air().lineHeight(TextRole::Caption);
    const int index = qBound(0, static_cast<int>(pos.y() / lineHeight), layout->lineCount() - 1);
    const QTextLine line = layout->lineAt(index);
    return line.xToCursor(pos.x(), onChar ? QTextLine::CursorOnCharacter
                                          : QTextLine::CursorBetweenCharacters);
}

int AirSystemLine::openingNameAt(QPointF pos) const
{
    if (!layout || !boundingRect().contains(pos)) {
        return -1;
    }
    const qreal lineHeight = air().lineHeight(TextRole::Caption);
    const int lineIndex = static_cast<int>(pos.y() / lineHeight);
    if (lineIndex < 0 || lineIndex >= layout->lineCount()) {
        return -1;
    }
    // Off the words of the line there is no name, whatever char lies nearest.
    const QTextLine line = layout->lineAt(lineIndex);
    const QRectF words = line.naturalTextRect();
    if (pos.x() < words.left() || pos.x() > words.right()) {
        return -1;
    }
    const int position = line.xToCursor(pos.x(), QTextLine::CursorOnCharacter);
    for (int i = 0; i < rowNames.size(); ++i) {
        const Air::SystemRowName& name = rowNames.at(i);
        if (opening.at(i) && position >= name.start && position < name.start + name.length) {
            return i;
        }
    }
    return -1;
}

QRectF AirSystemLine::nameRect(int index) const
{
    if (!layout || index < 0 || index >= rowNames.size()) {
        return QRectF();
    }
    const Air::SystemRowName& name = rowNames.at(index);
    const int end = name.start + name.length;
    const qreal lineHeight = air().lineHeight(TextRole::Caption);
    for (int i = 0; i < layout->lineCount(); ++i) {
        const QTextLine line = layout->lineAt(i);
        const int from = std::max(name.start, line.textStart());
        const int to = std::min(end, line.textStart() + line.textLength());
        if (from >= to) {
            continue;
        }
        // Every edge of every char of it: a name in the other direction runs the other way.
        qreal left = line.cursorToX(from);
        qreal right = left;
        for (int position = from + 1; position <= to; ++position) {
            const qreal x = line.cursorToX(position);
            left = std::min(left, x);
            right = std::max(right, x);
        }
        return QRectF(left, i * lineHeight, right - left, lineHeight);
    }
    return QRectF();
}

bool AirSystemLine::lastTextLine(QRectF* box, qreal* baseline) const
{
    if (!layout || layout->lineCount() == 0) {
        return false;
    }
    const QTextLine line = layout->lineAt(layout->lineCount() - 1);
    *box = line.naturalTextRect();
    *baseline = line.y() + line.ascent();
    return true;
}

void AirSystemLine::setWidth(float width_)
{
    if (qFuzzyCompare(width, static_cast<qreal>(width_)) && layout) {
        return;
    }
    prepareGeometryChange();
    width = width_;
    layOut();
}

QRectF AirSystemLine::boundingRect() const
{
    return QRectF(QPointF(0, 0), size);
}

void AirSystemLine::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;
    if (!layout) {
        return;
    }
    QVector<QTextLayout::FormatRange> selections;
    if (selectionEnd >= 0 && selectionStop() > selectionStart()) {
        QTextLayout::FormatRange selected;
        selected.start = selectionStart();
        selected.length = selectionStop() - selectionStart();
        selected.format.setBackground(air().color(Color::Selected));
        selected.format.setForeground(air().color(selectionHasFocus ? Color::Ink : Color::Ink2));
        selections.append(selected);
    }
    painter->setPen(air().color(Color::Ink));
    layout->draw(painter, QPointF(0, 0), selections);
}

QString AirSystemLine::getText() const
{
    return row.plainText();
}

QString AirSystemLine::getSpokenText() const
{
    return row.plainText();
}

qreal AirSystemLine::getAscent() const
{
    return layout && layout->lineCount() > 0 ? layout->lineAt(0).ascent() : 0.0;
}

void AirSystemLine::reloadTheme()
{
    // The face follows the direction of the interface (Plex Sans Arabic first in Arabic).
    prepareGeometryChange();
    layOut();
    update();
}

int AirSystemLine::selectionStart() const
{
    return std::min(selectionAnchor, selectionEnd);
}

int AirSystemLine::selectionStop() const
{
    return std::max(selectionAnchor, selectionEnd);
}

void AirSystemLine::selectionMouseMove(QPointF scenePos)
{
    const int position = positionAt(mapFromScene(scenePos), false);
    if (position >= 0) {
        selectionEnd = position;
    }
    update();
}

void AirSystemLine::selectionStarted(QPointF scenePos)
{
    const int position = positionAt(mapFromScene(scenePos), false);
    if (position >= 0) {
        selectionAnchor = position;
        selectionEnd = position;
    }
}

void AirSystemLine::selectionCleared()
{
    // The anchor stays, as a text keeps it.
    selectionEnd = -1;
    update();
}

void AirSystemLine::selectionDoubleClick(QPointF scenePos)
{
    const int position = positionAt(mapFromScene(scenePos), true);
    if (position < 0) {
        return;
    }
    const QString words = row.text();
    QTextBoundaryFinder finder(QTextBoundaryFinder::Word, words);
    finder.setPosition(position);
    const int start = finder.isAtBoundary() ? position : finder.toPreviousBoundary();
    finder.setPosition(position);
    const int end = finder.toNextBoundary();
    selectionAnchor = std::max(0, start);
    selectionEnd = end < 0 ? words.size() : end;
    update();
}

void AirSystemLine::selectionTripleClick(QPointF scenePos)
{
    std::ignore = scenePos;
    selectionAnchor = 0;
    selectionEnd = row.text().size();
    update();
}

void AirSystemLine::selectionFocusChanged(bool focusIn)
{
    selectionHasFocus = focusIn;
    update();
}

bool AirSystemLine::isOverSelection(QPointF scenePos) const
{
    const int position = positionAt(mapFromScene(scenePos), false);
    return selectionEnd >= 0 && selectionStart() < position && selectionStop() >= position;
}

QString AirSystemLine::getSelectedText() const
{
    if (selectionEnd < 0) {
        return QString();
    }
    return withoutMarks(row.text().mid(selectionStart(), selectionStop() - selectionStart()));
}

void AirSystemLine::hoverMoveEvent(QGraphicsSceneHoverEvent* event)
{
    // The other words keep the pointer of the transcript, as a text does.
    if (openingNameAt(event->pos()) >= 0) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
    }
}

void AirSystemLine::hoverLeaveEvent(QGraphicsSceneHoverEvent* event)
{
    std::ignore = event;
    unsetCursor();
}
