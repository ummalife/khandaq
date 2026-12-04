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

#include "src/chatlog/chatselection.h"

#include <QAbstractButton>
#include <QString>
#include <QWidget>

#include <functional>

class AirButton;
class AirIconButton;
class QLabel;

/**
 * KHANDAQ (wave 1, 30.11.2026): the bar over the transcript of a conversation with a pinned
 * message (spec-wave1 B, item 3): the pin, "Pinned Message" and the start of its words in one
 * line. A click brings the message to the middle of the transcript and makes it glow; the cross
 * unpins it. KHANDAQ (inbox #110, 04.12.2026): it shows one of the pins of the chat, and its
 * title counts them when there are several ("Pinned Message 2 of 3", AirStrings::pinnedTitle).
 */
class AirPinnedBar : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirPinnedBar(QWidget* parent = nullptr);
    ~AirPinnedBar() override;

    /** What the bar says of the message: the start of its words, or what kind of file it is. */
    void setPreview(const QString& preview);
    QString preview() const;
    /** KHANDAQ (inbox #110): the bar shows pin number of count, 1 the pin made earliest. */
    void setNumbers(int number, int count);

    QSize sizeHint() const override;

signals:
    void unpinRequested();

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    void retranslate();

    QString shown;
    int shownNumber = 1;
    int pinCount = 1;
    AirIconButton* unpin = nullptr;
    bool hovered = false;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the marks beside the messages while some are chosen (ChatSelection):
 * a column at the start of the transcript with the square mark of each message the view shows,
 * filled once it is chosen. It follows the view (setEntries); a click on a mark chooses its
 * message, as a click on the message does.
 */
class AirSelectionGutter : public QWidget
{
    Q_OBJECT
public:
    struct Shown
    {
        ChatLogIdx idx{0};
        /** Where the message stands, top and bottom, in the coordinates of the gutter. */
        int top = 0;
        int bottom = 0;
    };

    AirSelectionGutter(const ChatSelection& selection, QWidget* parent = nullptr);

    void setEntries(const QVector<Shown>& entries);

    QSize sizeHint() const override;

signals:
    void toggled(ChatLogIdx idx);

protected:
    void paintEvent(QPaintEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;

private:
    QRect markOf(const Shown& entry) const;

    const ChatSelection& selection;
    QVector<Shown> entries;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the bar under a choice of messages, in place of the field: how
 * many are chosen, Forward, Delete and Copy as the choice allows them (ChatSelection::offerFor),
 * and Cancel, which Esc does too.
 */
class AirSelectionBar : public QWidget
{
    Q_OBJECT
public:
    explicit AirSelectionBar(QWidget* parent = nullptr);
    ~AirSelectionBar() override;

    void setChoice(int count, const ChatSelection::Offer& offer);

signals:
    void forwardRequested();
    void deleteRequested();
    void copyRequested();
    void cancelRequested();

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    void retranslate();

    int count = 0;
    QLabel* countLabel = nullptr;
    AirButton* forwardButton = nullptr;
    AirButton* deleteButton = nullptr;
    AirButton* copyButton = nullptr;
    AirButton* cancelButton = nullptr;
};
