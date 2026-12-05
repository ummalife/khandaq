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


#include "airthemecards.h"

#include "src/chatlog/airbubble.h"
#include "src/model/air/airconversation.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"

#include <QEvent>
#include <QFontMetricsF>
#include <QPainter>
#include <QPainterPath>
#include <QResizeEvent>
#include <QtMath>

#include <algorithm>

using namespace AirTokens;

namespace {
/** Round the conversation: the ring of the marked card (2) and the 2 between it and the ground. */
constexpr int ringRoom = 4;
/** The sample of type in each bubble; not translated (design/DESIGN.md, "The card, measured"). */
const QString sample = QStringLiteral("Aa");

AirStyle& air()
{
    return AirStyle::instance();
}

QRect conversationRect()
{
    return QRect(ringRoom, ringRoom, Size::themeCard, Size::themeCardHeight);
}

QSize cardSize()
{
    return QSize(Size::themeCard + 2 * ringRoom,
                 ringRoom + Size::themeCardHeight + Space::s4 + air().lineHeight(TextRole::Label));
}
} // namespace

AirThemeCard::AirThemeCard(Theme theme, QWidget* parent)
    : QAbstractButton(parent)
    , cardTheme{theme}
{
    setObjectName(QStringLiteral("settingsThemeCard_")
                  + QLatin1String(themeIds[static_cast<int>(theme)]));
    setCheckable(true);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    AirPaint::followTheme(this);
    retranslate();
}

Theme AirThemeCard::theme() const
{
    return cardTheme;
}

void AirThemeCard::setMarked(bool marked)
{
    if (marked != isChecked()) {
        setChecked(marked);
        update();
    }
}

bool AirThemeCard::isMarked() const
{
    return isChecked();
}

void AirThemeCard::retranslate()
{
    const QString name = AirStrings::themeName(cardTheme);
    setText(name);
    setAccessibleName(AirStrings::text(AirStrings::Text::SettingsThemeCard).arg(name));
    updateGeometry();
    update();
}

QSize AirThemeCard::sizeHint() const
{
    return cardSize();
}

QSize AirThemeCard::minimumSizeHint() const
{
    return cardSize();
}

void AirThemeCard::nextCheckState() {}

QImage AirThemeCard::conversation(Theme theme, bool dark, bool black, bool rightToLeft,
                                  qreal devicePixelRatio)
{
    QImage image(qCeil(Size::themeCard * devicePixelRatio),
                 qCeil(Size::themeCardHeight * devicePixelRatio),
                 QImage::Format_ARGB32_Premultiplied);
    image.setDevicePixelRatio(devicePixelRatio);
    image.fill(Qt::transparent);
    QPainter painter(&image);
    paintConversation(painter, QRectF(0, 0, Size::themeCard, Size::themeCardHeight), theme, dark,
                      black, rightToLeft, devicePixelRatio);
    return image;
}

void AirThemeCard::paintConversation(QPainter& painter, const QRectF& box, Theme theme, bool dark,
                                     bool black, bool rightToLeft, qreal devicePixelRatio)
{
    const auto colour = [theme, dark, black](Color role) {
        return AirStyle::paletteColor(theme, dark, black, role);
    };
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::TextAntialiasing);
    QPainterPath ground;
    ground.addRoundedRect(box, Radius::card, Radius::card);
    painter.fillPath(ground, colour(Color::ChatGround));
    painter.setClipPath(ground);

    // The bubbles of the log at the default text settings (the body role at M), 8 from the edges
    // of the conversation, drawn at three quarters of their size.
    const QFont font = air().font(TextRole::Body);
    const qreal words = QFontMetricsF(font).horizontalAdvance(sample);
    const qreal line = air().lineHeight(TextRole::Body);
    // The padding of a bubble on the desktop (ChatLine::layoutAir): 12 at the sides, 6 above and
    // below.
    const qreal side = Space::s12;
    const qreal edge = Space::s6;
    const qreal height = 2 * edge + line;
    const qreal inner = (box.width() - 2 * Space::s8) / bubbleScale;
    painter.translate(box.left() + Space::s8, box.top() + Space::s8);
    painter.scale(bubbleScale, bubbleScale);

    const auto bubble = [&](AirBubble::Fill fill, qreal top, bool seen) {
        const AirBubble::Inks inks = AirBubble::inksOf(fill);
        const qreal width = 2 * side + words + (seen ? Space::s8 + Size::mark : 0.0);
        // Theirs at the start of the reading direction, ours at its end.
        const bool atRight = (fill == AirBubble::Fill::Own) != rightToLeft;
        const QRectF shape(atRight ? inner - width : 0.0, top, width, height);
        painter.fillPath(AirBubble::pathOf(shape, AirBubble::fitted(
                                                      AirBubble::sameCorners(Radius::bubble),
                                                      shape.size())),
                         colour(inks.fill));
        const QRectF wordsBox(rightToLeft ? shape.right() - side - words : shape.left() + side,
                              top + edge, words, line);
        painter.setFont(font);
        painter.setPen(colour(inks.ink));
        painter.drawText(wordsBox, Qt::AlignLeft | Qt::AlignVCenter, sample);
        if (!seen) {
            return;
        }
        // The seen glyph of the meta, as AirMark paints it, after the words on the reading side.
        const QPixmap glyph =
            air().icon(Air::statusIconName(Air::EntryStatus::Seen), colour(inks.seen),
                       Size::iconSmall, devicePixelRatio);
        const qreal markStart = rightToLeft ? shape.left() + side : wordsBox.right() + Space::s8;
        const qreal inset = (Size::mark - Size::iconSmall) / 2.0;
        const qreal markTop = top + edge + (line - Size::mark) / 2.0;
        painter.drawPixmap(QPointF(markStart + inset, markTop + inset), glyph);
    };
    bubble(AirBubble::Fill::Other, 0.0, false);
    bubble(AirBubble::Fill::Own, height + Space::s4 / bubbleScale, true);
    painter.restore();
}

void AirThemeCard::paintEvent(QPaintEvent* event)
{
    Q_UNUSED(event)
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRect conversation = conversationRect();
    paintConversation(painter, conversation, cardTheme, air().isDark(), air().paletteBlack(),
                      layoutDirection() == Qt::RightToLeft, devicePixelRatioF());
    // The ring of the marked card, 2 outside the conversation; the focus ring in its place while
    // the keyboard is on the card.
    const QRectF ring = QRectF(conversation).adjusted(-ringRoom, -ringRoom, ringRoom, ringRoom);
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, ring, Radius::card + ringRoom);
    } else if (isMarked()) {
        AirPaint::focusRing(painter, ring, Radius::card + ringRoom, air().color(Color::Ink));
    }

    QFont font = air().font(TextRole::Label);
    if (isMarked()) {
        font.setWeight(QFont::DemiBold);
    }
    painter.setFont(font);
    painter.setPen(air().color(isMarked() ? Color::Ink : Color::Ink2));
    const QRect name(conversation.left(), conversation.bottom() + 1 + Space::s4,
                     conversation.width(), air().lineHeight(TextRole::Label));
    painter.drawText(name, Qt::AlignHCenter | Qt::AlignVCenter,
                     QFontMetrics(font).elidedText(text(), Qt::ElideRight, name.width()));
}

void AirThemeCard::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange || event->type() == QEvent::FontChange) {
        update();
    }
    QAbstractButton::changeEvent(event);
}

AirThemeCards::AirThemeCards(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("settingsThemeCards"));
    QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
    for (int index = 0; index < themeCount; ++index) {
        auto* const card = new AirThemeCard(static_cast<Theme>(index), this);
        cards.push_back(card);
        connect(card, &QAbstractButton::clicked, this,
                [this, card] { emit picked(card->theme()); });
    }
    // Tab goes through the cards in their order, whatever the direction.
    for (int index = 1; index < cards.size(); ++index) {
        setTabOrder(cards[index - 1], cards[index]);
    }
}

void AirThemeCards::mark(Theme theme)
{
    for (AirThemeCard* const card : cards) {
        card->setMarked(card->theme() == theme);
    }
}

void AirThemeCards::clearMark()
{
    for (AirThemeCard* const card : cards) {
        card->setMarked(false);
    }
}

AirThemeCard* AirThemeCards::card(Theme theme) const
{
    const int index = static_cast<int>(theme);
    return index >= 0 && index < cards.size() ? cards[index] : nullptr;
}

void AirThemeCards::retranslate()
{
    for (AirThemeCard* const card : cards) {
        card->retranslate();
    }
}

int AirThemeCards::perRow(int width) const
{
    // As many as the width takes, the rows then as even as they can be: 3 and 3 rather than 5 and 1.
    const int count = static_cast<int>(cards.size());
    const int fit = std::max(1, std::min(count, width / cardSize().width()));
    const int rows = (count + fit - 1) / fit;
    return (count + rows - 1) / rows;
}

QSize AirThemeCards::sizeHint() const
{
    return QSize(cardSize().width() * cards.size(), cardSize().height());
}

QSize AirThemeCards::minimumSizeHint() const
{
    return cardSize();
}

bool AirThemeCards::hasHeightForWidth() const
{
    return true;
}

int AirThemeCards::heightForWidth(int width) const
{
    const int across = perRow(width);
    const int rows = (static_cast<int>(cards.size()) + across - 1) / across;
    return rows * cardSize().height() + (rows - 1) * Space::s8;
}

void AirThemeCards::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    place();
}

void AirThemeCards::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange) {
        place();
    }
    QWidget::changeEvent(event);
}

void AirThemeCards::place()
{
    // The cards stand 8 apart: their rings take 4 on each side of a conversation, so the cards
    // touch across a row; rows are 8 apart.
    const QSize size = cardSize();
    const int across = perRow(width());
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    for (int index = 0; index < cards.size(); ++index) {
        const int column = index % across;
        const int row = index / across;
        const int x = rightToLeft ? width() - (column + 1) * size.width() : column * size.width();
        cards[index]->setGeometry(x, row * (size.height() + Space::s8), size.width(),
                                  size.height());
    }
}
