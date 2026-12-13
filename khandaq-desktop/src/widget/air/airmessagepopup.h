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

#include "src/widget/air/airtokens.h"

#include <QAbstractButton>
#include <QIcon>
#include <QPixmap>
#include <QPointer>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QWidget>

#include <functional>

class QVariantAnimation;
class QVBoxLayout;

/**
 * KHANDAQ (wave 1, 30.11.2026): one action of the menu of a message: its icon at the start, its
 * words, and Delete in the danger colour. A row without an icon of the set (Edit) draws a pencil in
 * the stroke of the set.
 */
class AirMessageMenuRow : public QAbstractButton
{
    Q_OBJECT
public:
    AirMessageMenuRow(const QString& iconName, qreal rotation, bool danger, const QString& words,
                      QWidget* parent = nullptr);

    QSize sizeHint() const override;
    /** The name of the icon of the set it wears: for the tests. */
    QString iconOfSet() const;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    QString iconName;
    qreal rotation = 0;
    bool danger = false;
    bool hovered = false;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message, as Telegram's (spec-wave1 B): the reactions
 * on a plate of their own over it, then the actions, each with its icon, on a panel rounded as a
 * sheet and lifted by the shadow of the tokens, and under a hairline, on a message of ours between
 * two people, when it was read. It comes from a scale of 0.96 to 1 and from transparent in the
 * state time, on the out curve; it goes in the tap time, by transparency. With less motion it only
 * fades, in 120 ms at most. A click outside closes it at once, as any menu. KHANDAQ (inbox #135,
 * 04.12.2026): so does a press on the popup beside its plates, in the room the reactions leave
 * beside a narrower panel or in the margins of the shadow, the way a click outside does.
 *
 * An action runs once the menu is gone, so that a dialog it opens takes the focus from the window.
 */
class AirMessagePopup : public QWidget
{
    Q_OBJECT
public:
    struct Action
    {
        Action() = default;
        Action(const QString& iconName_, qreal rotation_, const QString& words_, bool danger_,
               bool apart_, std::function<void()> run_);

        QString iconName;
        /** The icon turned by so many degrees: the arrow of the set points to Reply or Forward. */
        qreal rotation = 0;
        QString words;
        bool danger = false;
        /** A hairline over it: Quote and Copy link address stand apart from the actions. */
        bool apart = false;
        std::function<void()> run;
    };

    explicit AirMessagePopup(QWidget* parent);
    ~AirMessagePopup() override;

    /** The emoji over the menu, ours marked; choosing one runs onReact. None: no plate. */
    void setReactions(const QStringList& emoji, const QString& own,
                      std::function<void(const QString&)> onReact);
    /**
     * KHANDAQ (parity MSG-07, DESIGN-emoji.md 5): every emoji the rules offer. When set, a button
     * at the end of the reactions opens them in the place of the reactions and the actions, one
     * surface at a time; choosing one runs onReact and closes the menu, as a quick one does.
     */
    void setEveryReaction(const QStringList& emoji);
    /**
     * KHANDAQ (parity MSG-07): the picture each emoji of the reactions and of the list stands as,
     * the pack's as on the chips under messages; one with none, and all without this, is written
     * in the emoji font.
     */
    void setEmojiPictures(std::function<QIcon(const QString&)> pictureOf);
    void setActions(const QVector<Action>& actions);
    /**
     * The line under the actions: an icon of the set and the words; empty words, no line.
     * KHANDAQ (parity MSG-30): the icon in ink, the colour of the mark it stands for in the log.
     */
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 4): a line of its own under the line
     * of delivery, or alone where there is none: a timer and "Deletes in 6 days".
     */
    void setExpiry(const QString& iconName, const QString& words);
    void setFooter(const QString& iconName, const QString& words,
                   AirTokens::Color ink = AirTokens::Color::Ink3);

    /** Shows the menu with its corner at globalPos, turned in from the edges of the screen. */
    void popup(const QPoint& globalPos);
    /** Fades the menu out, then runs then (when set) and closes it. */
    void dismiss(std::function<void()> then = {});

    /** The rows of the actions, in their order: for the tests and the screen readers. */
    QVector<AirMessageMenuRow*> actionRows() const;

signals:
    /** The menu closed, with or without an action. */
    void closed();

protected:
    void keyPressEvent(QKeyEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void hideEvent(QHideEvent* event) override;
    void paintEvent(QPaintEvent* event) override;

private:
    void build();
    void setProgress(qreal progress);
    /** The picture of an emoji (setEmojiPictures), or none. */
    QIcon pictureOf(const QString& emoji) const;
    /** The list of every reaction in the place of the reactions and the actions. */
    void showEveryReaction();
    /** Arrows in the list of every reaction: Left and Right by one, Up and Down by a row. */
    bool moveInList(int key);

    QVector<Action> actions;
    QStringList reactions;
    QString ownReaction;
    std::function<void(const QString&)> onReact;
    QString footerIcon;
    QString footerWords;
    QString expiryIcon;
    QString expiryWords;
    AirTokens::Color footerInk = AirTokens::Color::Ink3;

    QWidget* reactionPlate = nullptr;
    QWidget* menuPlate = nullptr;
    QStringList everyReaction;
    std::function<QIcon(const QString&)> emojiPicture;
    QWidget* listPlate = nullptr;
    QVector<QAbstractButton*> listButtons;
    QVector<AirMessageMenuRow*> rows;
    /** The menu as it stands, painted scaled while it comes. */
    QPixmap shot;
    /** Where the menu grows from, in its own coordinates. */
    QPointF origin;
    qreal progress = 1;
    bool lensOn = false;
    QPointer<QVariantAnimation> motion;
    bool closing = false;
};
