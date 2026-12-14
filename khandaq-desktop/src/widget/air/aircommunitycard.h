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

#include <QWidget>

class AirButton;
class AirWrapLabel;
class QLabel;
class QScrollArea;

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card at the top of the chat of Khandaq
 * Community: what the group is, why the person is in it and what they can do, with Got it. It
 * stands in the column of the transcript under the pinned bar, above the messages, and does not
 * scroll with them. The group's form decides when it shows (Air::Community::hintOf); Got it emits
 * dismissed, and the card hides itself.
 */
class AirCommunityCard : public QWidget
{
    Q_OBJECT
public:
    explicit AirCommunityCard(QWidget* parent = nullptr);
    ~AirCommunityCard() override;

    /** The card takes at most this share of the height of the chat it stands in; its words scroll. */
    static constexpr double heightShare = 0.4;

signals:
    void dismissed();

protected:
    void paintEvent(QPaintEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    void restyle();
    void retranslate();
    /** Holds the words to heightShare of the chat (the parent), the title and Got it in sight. */
    void fitHeight();

    QLabel* title = nullptr;
    AirWrapLabel* words = nullptr;
    QScrollArea* scroll = nullptr;
    AirButton* gotIt = nullptr;
};
