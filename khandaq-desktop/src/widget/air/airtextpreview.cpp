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

#include "airtextpreview.h"

#include "src/chatlog/airbubble.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/documentcache.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QDateTime>
#include <QGraphicsScene>
#include <QPainter>
#include <QResizeEvent>
#include <QtMath>

using namespace AirTokens;

namespace {
/** The width the preview asks for, and lays its entries out at until it has one of its own. */
constexpr int preferredWidth = 520;

ChatMessage::AirLook theirs(const QString& name, int tone)
{
    ChatMessage::AirLook look;
    look.who = name;
    look.tone = tone;
    look.spokenWho = name;
    return look;
}

ChatMessage::AirLook ours()
{
    ChatMessage::AirLook look;
    look.who = AirStrings::text(AirStrings::Text::You);
    look.tone = Air::youTone;
    look.spokenWho = look.who;
    look.own = true;
    look.hasMark = true;
    look.status = Air::EntryStatus::Seen;
    return look;
}
} // namespace

AirTextPreview::AirTextPreview(Settings& settings_, QWidget* parent)
    : QGraphicsView(parent)
    , settings{settings_}
    , smileys{new SmileyPack(settings_)}
    , documents{new DocumentCache(*smileys, settings_)}
    , scene{new QGraphicsScene(this)}
{
    setObjectName(QStringLiteral("settingsTextPreview"));
    setFrameShape(QFrame::NoFrame);
    setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    setVerticalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    setFocusPolicy(Qt::NoFocus);
    setInteractive(false);
    setAlignment(Qt::AlignLeft | Qt::AlignTop);
    setRenderHint(QPainter::Antialiasing);
    setRenderHint(QPainter::TextAntialiasing);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    setScene(scene);
    connect(&settings, &Settings::messageTextChanged, this, &AirTextPreview::refill);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirTextPreview::refill);
    refill();
}

AirTextPreview::~AirTextPreview()
{
    for (const ChatMessage::Ptr& entry : entries) {
        entry->removeFromScene();
    }
    entries.clear();
}

QSize AirTextPreview::sizeHint() const
{
    return QSize(preferredWidth, height);
}

void AirTextPreview::drawIn(const Air::Derive::Palette* drawn)
{
    colours = drawn;
    refill();
    viewport()->update();
}

void AirTextPreview::drawOver(const AirWallpaper::Look& look)
{
    overWallpaper = true;
    under = look;
    viewport()->update();
}

void AirTextPreview::drawOverNothing()
{
    overWallpaper = false;
    viewport()->update();
}

const AirWallpaper::Look* AirTextPreview::wallpaper() const
{
    return overWallpaper ? &under : nullptr;
}

void AirTextPreview::drawBackground(QPainter* painter, const QRectF& rect)
{
    if (!overWallpaper) {
        QGraphicsView::drawBackground(painter, rect);
        return;
    }
    // The view is the wallpaper's area: its top left corner is where the first tile starts.
    const QRect exposed =
        mapFromScene(rect).boundingRect().adjusted(-1, -1, 1, 1) & viewport()->rect();
    painter->save();
    painter->resetTransform();
    AirWallpaper::paint(*painter, exposed, viewport()->rect(), under, viewport()->devicePixelRatioF());
    painter->restore();
}

void AirTextPreview::paintEvent(QPaintEvent* event)
{
    const AirStyle::Drawing drawing(colours);
    QGraphicsView::paintEvent(event);
}

void AirTextPreview::showEvent(QShowEvent* event)
{
    QGraphicsView::showEvent(event);
    if (stale) {
        refill();
    }
}

void AirTextPreview::refill()
{
    if (!isVisible()) {
        stale = true;
        return;
    }
    stale = false;
    // The entries take their colours as they are made and laid out: in the colours given, if any.
    const AirStyle::Drawing drawing(colours);
    for (const ChatMessage::Ptr& entry : entries) {
        entry->removeFromScene();
    }
    entries.clear();
    // KHANDAQ (task 16, stage 2b, part 3): the ground of a conversation, which Your colours set.
    setBackgroundBrush(AirStyle::instance().color(Color::ChatGround));
    setAccessibleName(AirStrings::text(AirStrings::Text::SettingsTextPreview));
    const QDate day = QDate::currentDate();
    const auto at = [day](int minute) { return QDateTime(day, QTime(10, minute)); };
    const Air::EntryMarks none;
    entries.push_back(ChatMessage::createChatMessage(
        theirs(QStringLiteral("Amina"), 2), QStringLiteral("Amina"),
        QStringLiteral("السَّلَامُ عَلَيْكُمْ وَرَحْمَةُ اللهِ، peace be upon you"), ChatMessage::NORMAL,
        at(2), none, *documents, *smileys, settings, style));
    entries.push_back(ChatMessage::createChatMessage(
        ours(), ours().who, QStringLiteral("Ва алейкум ас-салям! Как дела?"), ChatMessage::NORMAL,
        at(3), none, *documents, *smileys, settings, style));
    entries.push_back(ChatMessage::createChatMessage(
        theirs(QStringLiteral("Amina"), 2), QStringLiteral("Amina"),
        QStringLiteral("Alhamdulillah, all is well. Увидимся в пятницу?"), ChatMessage::NORMAL,
        at(4), none, *documents, *smileys, settings, style));
    for (const ChatMessage::Ptr& entry : entries) {
        entry->addToScene(scene);
    }
    layOut();
}

void AirTextPreview::resizeEvent(QResizeEvent* event)
{
    QGraphicsView::resizeEvent(event);
    if (event->size().width() != event->oldSize().width()) {
        layOut();
    }
}

void AirTextPreview::layOut()
{
    const AirStyle::Drawing drawing(colours);
    const qreal width = viewport()->width() > 0 ? viewport()->width() : preferredWidth;
    // As the log lays its lines out (ChatWidget::layout): the scale of the bubbles follows the
    // message size, and a line keeps its gap under the one before.
    const qreal scale = AirBubble::scaleOf(ChatMessage::bodyFont(settings),
                                           AirStyle::instance().font(TextRole::Body));
    qreal y = Space::s8;
    const ChatLine* before = nullptr;
    for (const ChatMessage::Ptr& entry : entries) {
        for (int column = 0; column < entry->getColumnCount(); ++column) {
            entry->getContent(column)->visibilityChanged(true);
        }
        entry->followPhoto(before);
        y += before ? entry->gapUnder(*before) : 0.0;
        entry->setMessageScale(scale);
        entry->layout(width, QPointF(0.0, y));
        y = entry->sceneBoundingRect().bottom();
        before = entry.get();
    }
    const int laid = qCeil(y + Space::s8);
    scene->setSceneRect(0.0, 0.0, width, laid);
    if (laid != height) {
        height = laid;
        setFixedHeight(height);
        updateGeometry();
    }
}
