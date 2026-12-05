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
#include <QImage>
#include <QVector>

class QPainter;

/**
 * KHANDAQ (task 16, stage 2b, part 2): a theme card of Settings > Appearance (design/DESIGN.md,
 * "Themes on the clients"): the theme on the side in force, its chat ground with a bubble of
 * theirs and one of ours with the seen mark, both the bubble of the log (AirBubble: its inks, its
 * corners, its padding, the seen glyph of the meta) at the default text settings drawn at 0.75, and
 * the theme's name under it. The card of the palette in force (or the one previewed) has a ring of
 * ink. The card and its name are one button, "Theme: <name>" to a screen reader, checked when
 * marked.
 */
class AirThemeCard : public QAbstractButton
{
    Q_OBJECT
public:
    /** The scale of the bubbles in a card (design/DESIGN.md, "The card, measured"). */
    static constexpr qreal bubbleScale = 0.75;

    explicit AirThemeCard(AirTokens::Theme theme, QWidget* parent = nullptr);

    AirTokens::Theme theme() const;
    void setMarked(bool marked);
    bool isMarked() const;
    /** The words under the card, and what a screen reader hears. */
    void retranslate();

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

    /**
     * The conversation of a card, size theme-card by theme-card-height, as it is painted: the
     * theme on its light side, or on its dark side, black when asked; theirs at the start of
     * rightToLeft.
     */
    static QImage conversation(AirTokens::Theme theme, bool dark, bool black, bool rightToLeft,
                               qreal devicePixelRatio);

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    /** A click says the theme; whether the card is marked is for the palette to say. */
    void nextCheckState() override;

private:
    static void paintConversation(QPainter& painter, const QRectF& box, AirTokens::Theme theme,
                                  bool dark, bool black, bool rightToLeft, qreal devicePixelRatio);

    AirTokens::Theme cardTheme;
};

/**
 * The six cards in the order of tokens.json, 8 apart: in one row when the room takes them, else
 * wrapped to the width given in rows as even as they can be, 8 apart both ways. A click on a card
 * says its theme.
 */
class AirThemeCards : public QWidget
{
    Q_OBJECT
public:
    explicit AirThemeCards(QWidget* parent = nullptr);

    /** Marks the card of theme, and no other. */
    void mark(AirTokens::Theme theme);
    /** KHANDAQ (task 16, stage 2b, part 3): marks no card, while a person's colours are the theme. */
    void clearMark();
    AirThemeCard* card(AirTokens::Theme theme) const;
    void retranslate();

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;

signals:
    void picked(AirTokens::Theme theme);

protected:
    void resizeEvent(QResizeEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    /** How many cards stand in a row at width. */
    int perRow(int width) const;
    void place();

    QVector<AirThemeCard*> cards;
};
