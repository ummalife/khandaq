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

#include "src/model/air/airmodel.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QFontMetricsF>
#include <QCursor>
#include <QGraphicsSceneHoverEvent>
#include <QGuiApplication>
#include <QPainter>
#include <QTextBoundaryFinder>
#include <QTextLayout>

#include <algorithm>
#include <cmath>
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

/** The height of a line of the row: a caption's. */
qreal lineHeight()
{
    return air().lineHeight(TextRole::Caption);
}

/** The least room a cut name keeps: a few letters and the ellipsis. */
constexpr qreal leastNameRoom = 40;
} // namespace

AirSystemLine::AirSystemLine(const Air::SystemRow& row_)
    : row{row_}
    , shown{row_}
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
    shown = row_;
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
        // A name that opens is set apart, a step bolder: the words take another room.
        prepareGeometryChange();
        layOut();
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

int AirSystemLine::lineCount() const
{
    return layout ? layout->lineCount() : 0;
}

QString AirSystemLine::shownText() const
{
    return withoutMarks(shown.text());
}

QFont AirSystemLine::wordsFont() const
{
    // The caption, 12 px, in the weight of service text.
    QFont font = air().font(TextRole::Caption);
    font.setWeight(QFont::Normal);
    return font;
}

Air::SystemRow AirSystemLine::cutNames(qreal room) const
{
    Air::SystemRow cut = row;
    const QFontMetricsF metrics(nameFont());
    for (Air::SystemRowPart& part : cut.parts) {
        if (part.kind != Air::SystemRowPart::Kind::Name) {
            continue;
        }
        const QString name = metrics.elidedText(part.plain, Qt::ElideRight, room);
        if (name != part.plain) {
            // The words of the name are those Air::systemRowName made safe; isolated, as they were.
            part.text = Air::isolated(name);
        }
    }
    return cut;
}

QFont AirSystemLine::nameFont() const
{
    QFont font = wordsFont();
    // One step bolder than the words: the weight of a label, as the name over a message has.
    font.setWeight(QFont::Medium);
    return font;
}

void AirSystemLine::layOutWords()
{
    layout.reset(new QTextLayout(shown.text(), wordsFont()));
    QTextOption option;
    option.setWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
    // The words of the row are the interface's, in its direction, in the middle of the plate.
    option.setTextDirection(QGuiApplication::layoutDirection());
    option.setAlignment(Qt::AlignHCenter);
    layout->setTextOption(option);
    // The words in ink-2; a name that opens its member's menu in the member's tone, the one their
    // name over a message takes (Air::toneIndex of the key), a step bolder. A name that opens
    // nothing reads as the words around it.
    QVector<QTextLayout::FormatRange> formats;
    QTextLayout::FormatRange words;
    words.start = 0;
    words.length = shown.text().size();
    words.format.setForeground(air().color(Color::Ink2));
    formats.append(words);
    const QVector<Air::SystemRowName> shownNames = shown.names();
    for (int i = 0; i < shownNames.size(); ++i) {
        if (!opening.value(i)) {
            continue;
        }
        QTextLayout::FormatRange name;
        name.start = shownNames.at(i).start;
        name.length = shownNames.at(i).length;
        name.format.setForeground(air().tone(Air::toneIndex(shownNames.at(i).key)));
        name.format.setFontWeight(QFont::Medium);
        formats.append(name);
    }
    layout->setFormats(formats);
    // Each line in the height the type scale gives it, its words in the middle of it.
    qreal y = 0;
    widest = 0;
    layout->beginLayout();
    for (QTextLine line = layout->createLine(); line.isValid(); line = layout->createLine()) {
        line.setLineWidth(brokenIn);
        line.setPosition(QPointF(0, y + (lineHeight() - line.height()) / 2));
        y += lineHeight();
        widest = std::max(widest, std::ceil(line.naturalTextWidth()));
    }
    layout->endLayout();
    height = y;
}

void AirSystemLine::layOut()
{
    if (brokenIn <= 0) {
        layout.reset();
        widest = 0;
        height = 0;
        return;
    }
    // KHANDAQ (owner task 9): two lines at most. A row that takes more has its names cut, each at
    // the end of its own words with an ellipsis, so the words of the row stay whole; a column too
    // narrow even for cut names keeps every line.
    shown = row;
    layOutWords();
    qreal room = brokenIn;
    while (layout->lineCount() > maxLines && room > leastNameRoom) {
        room = std::max(leastNameRoom, room * 0.8);
        shown = cutNames(room);
        layOutWords();
    }
    rowNames = shown.names();
}

qreal AirSystemLine::shift() const
{
    return (width - brokenIn) / 2;
}

int AirSystemLine::positionAt(QPointF pos, bool onChar) const
{
    if (!layout || layout->lineCount() == 0) {
        return -1;
    }
    const int index = qBound(0, static_cast<int>(pos.y() / lineHeight()), layout->lineCount() - 1);
    const QTextLine line = layout->lineAt(index);
    return line.xToCursor(pos.x() - shift(), onChar ? QTextLine::CursorOnCharacter
                                                    : QTextLine::CursorBetweenCharacters);
}

int AirSystemLine::openingNameAt(QPointF pos) const
{
    if (!layout || !boundingRect().contains(pos)) {
        return -1;
    }
    const int lineIndex = static_cast<int>(pos.y() / lineHeight());
    if (lineIndex < 0 || lineIndex >= layout->lineCount()) {
        return -1;
    }
    // Off the words of the line there is no name, whatever char lies nearest.
    const QTextLine line = layout->lineAt(lineIndex);
    const QRectF words = line.naturalTextRect();
    const qreal x = pos.x() - shift();
    if (x < words.left() || x > words.right()) {
        return -1;
    }
    const int position = line.xToCursor(x, QTextLine::CursorOnCharacter);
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
        return QRectF(shift() + left, i * lineHeight(), right - left, lineHeight());
    }
    return QRectF();
}

bool AirSystemLine::lastTextLine(QRectF* box, qreal* baseline) const
{
    if (!layout || layout->lineCount() == 0) {
        return false;
    }
    const QTextLine line = layout->lineAt(layout->lineCount() - 1);
    *box = line.naturalTextRect().translated(shift(), 0);
    *baseline = line.y() + line.ascent();
    return true;
}

void AirSystemLine::setWidth(float width_)
{
    const qreal wanted = static_cast<qreal>(width_);
    if (layout && qFuzzyCompare(1.0 + width, 1.0 + wanted)) {
        return;
    }
    prepareGeometryChange();
    width = wanted;
    if (!layout || width > brokenIn || width < widest) {
        brokenIn = width;
        layOut();
    }
}

ChatLineContent::Measure AirSystemLine::measureWithin(qreal most)
{
    if (!layout || !qFuzzyCompare(1.0 + brokenIn, 1.0 + most)) {
        prepareGeometryChange();
        brokenIn = most;
        layOut();
    }
    Measure measure;
    measure.width = std::min(most, widest);
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirSystemLine::boundingRect() const
{
    return QRectF(0, 0, width, height);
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
        // KHANDAQ (#102, the redesign v2, 17.12.2026): the plate is as light as a selected ground, so
        // what is chosen stands as a selection does: on the accent in its own ink while the row has the
        // focus, else on the chosen ground of our bubble in the ink. Not on line-strong: a border's
        // colour, which no text reads on in the kit v2.
        selected.format.setBackground(
            air().color(selectionHasFocus ? Color::Accent : Color::BubbleOwnSelected));
        selected.format.setForeground(air().color(selectionHasFocus ? Color::OnAccent : Color::Ink));
        selections.append(selected);
    }
    layout->draw(painter, QPointF(shift(), 0), selections);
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
    // The face follows the direction of the interface (Plex Sans Arabic first in Arabic), and the
    // inks follow the theme.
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
    const QString words = shown.text();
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
    selectionEnd = shown.text().size();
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
    // All of the row is all of its words, names cut or not.
    if (selectionStart() == 0 && selectionStop() >= shown.text().size()) {
        return row.plainText();
    }
    return withoutMarks(shown.text().mid(selectionStart(), selectionStop() - selectionStart()));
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
