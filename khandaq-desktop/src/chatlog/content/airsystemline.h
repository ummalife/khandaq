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

#include "../chatlinecontent.h"

#include "src/model/air/airsystemrow.h"

#include <QFont>
#include <QString>
#include <QVector>

#include <functional>
#include <memory>

class QTextLayout;

/**
 * KHANDAQ (30.11.2026, owner task 9): the words of a system row of the transcript (Air::SystemRow),
 * laid out as plain text: no markup is read in them. A name whose member a click may open stands
 * apart for the eye (the member's tone, as their name over a message, a step bolder, among words
 * in ink-2), for the pointer (a hand over it) and for a screen reader (ChatWidget::systemNames);
 * which names do is the transcript's to say (setOpens), by the key, as for the name over a
 * message. KHANDAQ (01.12.2026, #102): the words stand centred in the caption on the plate of their
 * line (ChatLine), on two lines at most: a longer row has its names cut. They select and copy as a
 * text does.
 */
class AirSystemLine : public ChatLineContent
{
    Q_OBJECT
public:
    explicit AirSystemLine(const Air::SystemRow& row);
    ~AirSystemLine() override;

    /** The words anew: the row in a new language; its names open as setOpens last said. */
    void setRow(const Air::SystemRow& row);
    const Air::SystemRow& getRow() const;
    /**
     * Which names open their member's menu: those of a key opens says yes to. Returns whether any
     * changed.
     */
    bool setOpens(const std::function<bool(const QString& key)>& opens);

    /**
     * The names of the row, in the order of its words (Air::SystemRow::names), where they stand in
     * the words shown (shownText): a cut name is shorter there, and keeps its whole name.
     */
    const QVector<Air::SystemRowName>& names() const;
    /** Whether the name at index opens its member's menu. */
    bool opens(int index) const;
    /** The name under pos, in the coordinates of this item, that opens a menu; -1 for none. */
    int openingNameAt(QPointF pos) const;
    /**
     * Where the name at index stands, in the coordinates of this item: the box of its words on the
     * first line it takes; null while the row is not laid out.
     */
    QRectF nameRect(int index) const;
    /** The last line as it is laid out, as Text::lastTextLine has it; false before the layout. */
    bool lastTextLine(QRectF* box, qreal* baseline) const;
    /** How many lines the words take as laid out; 0 before the layout. */
    int lineCount() const;
    /** The words as they show, the names cut to fit, without the marks of isolation. */
    QString shownText() const;

    /** The lines a row takes at most while its names can be cut to fit. */
    static constexpr int maxLines = 2;

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getText() const override;
    QString getSpokenText() const override;
    qreal getAscent() const override;
    void reloadTheme() override;

    void selectionMouseMove(QPointF scenePos) override;
    void selectionStarted(QPointF scenePos) override;
    void selectionCleared() override;
    void selectionDoubleClick(QPointF scenePos) override;
    void selectionTripleClick(QPointF scenePos) override;
    void selectionFocusChanged(bool focusIn) override;
    bool isOverSelection(QPointF scenePos) const override;
    QString getSelectedText() const override;

protected:
    void hoverMoveEvent(QGraphicsSceneHoverEvent* event) override;
    void hoverLeaveEvent(QGraphicsSceneHoverEvent* event) override;

private:
    QFont wordsFont() const;
    QFont nameFont() const;
    /** The row with each name cut to room wide at most, with an ellipsis at its end. */
    Air::SystemRow cutNames(qreal room) const;
    /** Lays out shown in the room the lines are broken in. */
    void layOutWords();
    void layOut();
    /** How far from the start of the layout's line the item lies: the lines are centred in both. */
    qreal shift() const;
    /** The position in the words under pos (item coordinates); -1 off them. */
    int positionAt(QPointF pos, bool onChar) const;
    int selectionStart() const;
    int selectionStop() const;

    Air::SystemRow row;
    /** The row as it shows: its names cut while it would take more than maxLines lines. */
    Air::SystemRow shown;
    QVector<Air::SystemRowName> rowNames;
    QVector<bool> opening;
    std::function<bool(const QString& key)> opensKey;
    std::unique_ptr<QTextLayout> layout;
    qreal width = 0;
    /**
     * KHANDAQ (#102): the room the lines are broken in, and the widest of them: the item is as wide
     * as its words, and between the two the lines lie as they lay.
     */
    qreal brokenIn = 0;
    qreal widest = 0;
    qreal height = 0;
    int selectionAnchor = -1;
    int selectionEnd = -1;
    bool selectionHasFocus = true;
};
