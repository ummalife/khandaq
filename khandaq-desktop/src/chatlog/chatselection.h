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

#include "src/model/air/airmessagemenu.h"
#include "src/model/ichatlog.h"

#include <QObject>
#include <QString>
#include <QVector>

#include <functional>
#include <set>
#include <vector>

/**
 * KHANDAQ (wave 1, 30.11.2026): the messages chosen in a conversation (spec-wave1 B, item 8), as
 * Telegram has them: Select in the menu of a message starts the choice with it, a click adds a
 * message or takes it away, and the last one taken away, Esc or Cancel end it. Forward, Delete and
 * Copy act on all of them, in the order of the conversation. It knows the messages by their
 * place in the log only: the marks beside the messages and the bar under them draw it
 * (AirSelectionGutter, AirSelectionBar), and the view fills the bubbles of the chosen ones
 * (ChatWidget::showChoice, KHANDAQ 01.12.2026, #102).
 */
class ChatSelection : public QObject
{
    Q_OBJECT
public:
    explicit ChatSelection(QObject* parent = nullptr);

    bool isActive() const;
    /** Starts the choice with idx chosen; a choice going on takes idx in. */
    void start(ChatLogIdx idx);
    /** Chooses idx, or takes it away when it was chosen; the last one taken away ends the choice. */
    void toggle(ChatLogIdx idx);
    /** A message that went (deleted) leaves the choice. */
    void forget(ChatLogIdx idx);
    void end();

    bool contains(ChatLogIdx idx) const;
    int count() const;
    /** The messages chosen, by their index: the order of the log. */
    std::vector<ChatLogIdx> inOrder() const;
    /**
     * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the messages chosen in the order standsBefore
     * gives, the one the transcript shows them in (ChatWidget::standsBefore): in a group a row
     * relayed after newer ones goes at its time.
     */
    std::vector<ChatLogIdx>
    inOrder(const std::function<bool(ChatLogIdx, ChatLogIdx)>& standsBefore) const;

    /** What the bar under a choice offers. */
    struct Offer
    {
        bool forward = false;
        bool remove = false;
        bool copy = false;
    };
    /**
     * Forward when every message can go on, Delete when every one can be deleted, Copy when one
     * has words at least: the actions each menu would offer (Air::messageActions).
     */
    static Offer offerFor(const QVector<Air::MessageFacts>& chosenFacts);
    /** The words of the messages that have some, in their order, a blank line between two. */
    static QString copiedText(const QStringList& words);

signals:
    /** The choice started, changed or ended. */
    void changed();

private:
    std::set<ChatLogIdx> chosen;
    bool active = false;
};
