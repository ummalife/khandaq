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

#include "src/model/air/airmodel.h"

#include <QAbstractButton>
#include <QString>
#include <QVector>
#include <QWidget>

class AirTextField;
class AirTile;
class QButtonGroup;
class QScrollArea;
class QVBoxLayout;

/** KHANDAQ (wave 1, 30.11.2026): a chat a forward can go to: its tile and its name, one chosen. */
class AirChatPickerRow : public QAbstractButton
{
    Q_OBJECT
public:
    AirChatPickerRow(const Air::Entry& entry, QWidget* parent = nullptr);

    const QString& entryId() const;

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    QString id;
    AirTile* tile = nullptr;
    bool hovered = false;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the chats a forward can go to (spec-wave1 B, item 6), in the
 * dialog of Forward: a search by name, then the rows in the order Air::forwardTargets gives,
 * Saved Messages first. One is chosen at a time, the first at the start; Forward of the dialog
 * sends to it.
 */
class AirChatPicker : public QWidget
{
    Q_OBJECT
public:
    explicit AirChatPicker(QWidget* parent = nullptr);
    ~AirChatPicker() override;

    void setTargets(const QVector<Air::Entry>& chats);
    /** The id of the chosen row: "saved", "f:" and a public key, or "c:" and a conference id; empty when none is shown. */
    QString chosenId() const;
    /** Chooses the row with this id, when it is shown. */
    void choose(const QString& entryId);

private:
    void retranslate();
    void rebuild();

    QVector<Air::Entry> targets;
    QString query;
    QString chosen;
    AirTextField* search = nullptr;
    QScrollArea* scroll = nullptr;
    QWidget* rowsHolder = nullptr;
    QVBoxLayout* rows = nullptr;
    QButtonGroup* group = nullptr;
};
