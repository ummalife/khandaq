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


#include "aircommunitycard.h"

#include "src/model/air/aircommunity.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airwraplabel.h"
#include "src/widget/translator.h"

#include <QDebug>
#include <QEvent>
#include <QHBoxLayout>
#include <QLabel>
#include <QPainter>
#include <QScrollArea>
#include <QVBoxLayout>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The card's own margin round its plate: 16 from the sides of the log, 8 above, 4 below. */
const QMargins outside(Space::s16, Space::s8, Space::s16, Space::s4);
/** The padding inside the plate. */
const int inside = Space::s12;
} // namespace

AirCommunityCard::AirCommunityCard(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("communityHint"));
    title = new QLabel(this);
    title->setObjectName(QStringLiteral("communityHintTitle"));
    title->setTextFormat(Qt::PlainText);
    title->setWordWrap(true);
    words = new AirWrapLabel();
    words->setObjectName(QStringLiteral("communityHintWords"));
    words->setTextFormat(Qt::PlainText);
    scroll = new QScrollArea(this);
    scroll->setObjectName(QStringLiteral("communityHintScroll"));
    scroll->setFrameShape(QFrame::NoFrame);
    scroll->setWidgetResizable(true);
    scroll->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroll->setWidget(words);
    gotIt = new AirButton(AirButton::Kind::Ink, this);
    gotIt->setObjectName(QStringLiteral("communityHintGotIt"));

    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(outside.left() + inside, outside.top() + inside, outside.right() + inside,
                               outside.bottom() + inside);
    column->setSpacing(Space::s4);
    column->addWidget(title);
    column->addWidget(scroll);
    auto* const actions = new QHBoxLayout();
    actions->setContentsMargins(0, Space::s4, 0, 0);
    actions->addStretch(1);
    actions->addWidget(gotIt);
    column->addLayout(actions);

    connect(gotIt, &AirButton::clicked, this, [this] {
        qDebug() << "Community card: Got it";
        hide();
        emit dismissed();
    });
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirCommunityCard::restyle);
    Translator::registerHandler(std::bind(&AirCommunityCard::retranslate, this), this);
    if (parent) {
        parent->installEventFilter(this);
    }
    restyle();
    retranslate();
}

AirCommunityCard::~AirCommunityCard()
{
    Translator::unregister(this);
}

void AirCommunityCard::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    AirPaint::box(painter, QRectF(rect().marginsRemoved(outside)), Radius::card, air().color(Color::Sunken),
                  QColor());
}

bool AirCommunityCard::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == parentWidget() && event->type() == QEvent::Resize) {
        fitHeight();
    }
    return QWidget::eventFilter(watched, event);
}

void AirCommunityCard::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    fitHeight();
}

void AirCommunityCard::fitHeight()
{
    const int textWidth = std::max(1, width() - outside.left() - outside.right() - 2 * inside);
    const int full = words->heightForWidth(textWidth);
    int room = full;
    if (parentWidget()) {
        const int share = static_cast<int>(parentWidget()->height() * heightShare);
        const int around = outside.top() + outside.bottom() + 2 * inside + title->heightForWidth(textWidth)
                           + gotIt->sizeHint().height() + 2 * Space::s4 + Space::s4;
        room = std::min(full, std::max(words->fontMetrics().lineSpacing(), share - around));
    }
    if (scroll->maximumHeight() != room || scroll->minimumHeight() != room) {
        scroll->setFixedHeight(room);
        scroll->setVerticalScrollBarPolicy(room < full ? Qt::ScrollBarAsNeeded : Qt::ScrollBarAlwaysOff);
    }
}

void AirCommunityCard::restyle()
{
    QFont strong = air().font(TextRole::Label);
    strong.setWeight(QFont::DemiBold);
    title->setFont(strong);
    AirPaint::textColor(title, air().color(Color::Ink));
    QFont plain = air().font(TextRole::Label);
    plain.setWeight(QFont::Normal);
    words->setFont(plain);
    AirPaint::textColor(words, air().color(Color::Ink2));
    // The scroll area is the plate's: nothing of its own.
    scroll->setStyleSheet(QStringLiteral("QScrollArea, QScrollArea > QWidget > QWidget { background: transparent; }"));
    fitHeight();
    update();
}

void AirCommunityCard::retranslate()
{
    const QString name = Names::isolate(QString::fromLatin1(Air::Community::name));
    title->setText(AirStrings::text(Text::CommunityHintTitle));
    words->setText(AirStrings::text(Text::CommunityHintCard).arg(name));
    gotIt->setText(AirStrings::text(Text::CommunityHintGotIt));
    setAccessibleName(title->text());
    setAccessibleDescription(words->text());
    fitHeight();
}
