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

#include "src/model/air/airforwardtargets.h"

#include <QAbstractButton>
#include <QHash>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QWidget>

class AirTextField;
class AirTile;
class QLabel;
class QScrollArea;
class QVBoxLayout;

/**
 * KHANDAQ (wave 1, 30.11.2026): a chat a forward can go to: its tile and its name. KHANDAQ (inbox
 * #122): and its round mark at the end edge, filled while it is chosen; a chat that takes no
 * forward now is dimmed, says why under its name and has no mark.
 */
class AirChatPickerRow : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirChatPickerRow(const Air::ForwardChat& chat, QWidget* parent = nullptr);

    const QString& entryId() const;
    /** The chat again, its title or why it takes no forward changed while the picker is open. */
    void setChat(const Air::ForwardChat& chat);
    void setMarked(bool marked);
    bool isDimmed() const;

    QSize sizeHint() const override;

signals:
    /** A double click: the row is chosen and the forward goes. */
    void doubleClicked();

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;
    void mouseDoubleClickEvent(QMouseEvent* event) override;
    /** The picker decides the mark (Air::forwardTap), not the click. */
    void nextCheckState() override;

private:
    void describe();

    QString id;
    QString refusal;
    AirTile* tile = nullptr;
    bool hovered = false;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the chats a forward can go to (spec-wave1 B, item 6), in the
 * dialog of Forward. KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md): as Telegram's, several at
 * once. A search by name, focused as it opens, then the rows in the order of Air::forwardRows,
 * which they keep while it is open. A click or Space marks a row and another takes the mark away,
 * up to Air::forwardMaxChats; Up and Down go along the rows, Enter sends once one is chosen, a
 * double click chooses a row and sends. Under the rows, once one is chosen, the bar: the names
 * of the chats chosen, and a comment that goes before the messages, with the room it has left.
 */
class AirChatPicker : public QWidget
{
    Q_OBJECT
public:
    explicit AirChatPicker(QWidget* parent = nullptr);
    ~AirChatPicker() override;

    /** The chats as the picker opens, the group of a private message forwarded left out. */
    void setChats(const QVector<Air::ForwardChat>& chats, const QString& privateOf = QString());
    /**
     * The chats again while it is open: each row keeps its place and takes its new facts; a chat
     * that went goes, and its mark with it; a new chat is not added.
     */
    void updateChats(const QVector<Air::ForwardChat>& chats);
    /** The chats chosen, in the order they were chosen ("saved", "f:<key>", "c:<group id>"). */
    QStringList chosenIds() const;
    /** The words of the comment, as typed. */
    QString comment() const;
    /** The title of a chat of the picker; empty for none. */
    QString titleOf(const QString& entryId) const;
    /** A click on the row of entryId (Air::forwardTap); a chat past the most says so. */
    Air::ForwardTap tap(const QString& entryId);
    /** The ids of the rows shown now, in their order. */
    QStringList shownIds() const;
    void focusSearch();
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): one chat at a time, and no
     * comment (Send in a personal chat): a click moves the mark (Air::oneChatTap).
     */
    void setOneChat(bool one);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10, rule 3): no comment under the names of the
     * chats chosen (Apply to chats sends nothing).
     */
    void setCommentShown(bool shown);

signals:
    /** A chat was chosen or no longer is: Send counts them. */
    void choiceChanged();
    /** Enter or a double click: the forward goes, when a chat is chosen. */
    void sendAsked();
    /** The bar came or went, or the comment took another line: the dialog lays itself out again. */
    void heightChanged();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    void retranslate();
    void rebuild();
    void refreshBar();
    void refreshCounter();
    void moveFocus(QWidget* from, int step);
    QVector<AirChatPickerRow*> shownRows() const;

    /** Every chat listed, in the order they were given as it opened. */
    QVector<Air::ForwardChat> ordered;
    QString privateOf;
    QStringList chosen;
    bool oneChat = false;
    bool commentShown = true;
    QString query;
    QHash<QString, AirChatPickerRow*> rowsById;
    AirTextField* search = nullptr;
    QScrollArea* scroll = nullptr;
    QWidget* rowsHolder = nullptr;
    QVBoxLayout* rows = nullptr;
    QLabel* none = nullptr;
    QWidget* bar = nullptr;
    QLabel* names = nullptr;
    AirTextField* commentField = nullptr;
    QLabel* counter = nullptr;
};
