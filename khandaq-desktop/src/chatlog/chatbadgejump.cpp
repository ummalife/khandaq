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

/*
 * KHANDAQ (task 19 B, 03.12.2026): what the transcript does with the new reactions to our messages
 * and the unread mentions of us (docs/DESIGN-chatlist-badges.md): an entry seen on the screen
 * leaves them (§1), and a round button for each kind over the foot of the view goes to the first
 * of its kind in the log (§5). Members of ChatWidget, kept apart from the rest of the transcript.
 */

#include "chatwidget.h"

#include "chatalbums.h"
#include "chatlinestorage.h"
#include "src/model/air/airalbum.h"
#include "src/model/chatbadgebook.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"

#include <QAbstractButton>
#include <QContextMenuEvent>
#include <QMenu>
#include <QPainter>
#include <QScrollBar>
#include <QTimer>
#include <QWindow>

#include <algorithm>
#include <cmath>
#include <functional>
#include <tuple>

namespace {

/** How far the count of a round button stands out over its top end corner. */
constexpr int jumpOverhang = AirTokens::Size::badge / 2;

/**
 * A round button over the foot of the transcript, as the one back from a quote (TrailButton), with
 * "@" or an emoji in place of the chevron, and the count of its kind over its top end corner, as
 * the unread count of a row is drawn (DESIGN-chatlist-badges.md §5). Its menu is told by menu.
 */
class BadgeJumpButton : public QAbstractButton
{
public:
    BadgeJumpButton(QWidget* parent, bool emoji_)
        : QAbstractButton(parent)
        , emoji{emoji_}
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::TabFocus);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        // The round part, and the half of the count that stands out over its top end corner.
        return QSize(AirTokens::Size::control + jumpOverhang,
                     AirTokens::Size::control + jumpOverhang);
    }

    /** Where the round part stands in the button. */
    QRect roundRect() const
    {
        const int side = AirTokens::Size::control;
        return QRect(isRightToLeft() ? jumpOverhang : 0, jumpOverhang, side, side);
    }

    void setMark(const QString& glyph_, int count_)
    {
        if (glyph == glyph_ && count == count_) {
            return;
        }
        glyph = glyph_;
        count = count_;
        update();
    }

    int shownCount() const
    {
        return count;
    }

    std::function<void(const QPoint& globalPos)> menu;

protected:
    bool hitButton(const QPoint& pos) const override
    {
        return rect().contains(pos);
    }

    void paintEvent(QPaintEvent* event) override
    {
        std::ignore = event;
        using AirTokens::Color;
        const AirStyle& air = AirStyle::instance();
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box = roundRect();
        const qreal radius = box.height() / 2;
        const Color ground = isDown() ? Color::Selected : hovered ? Color::Sunken : Color::Raised;
        AirPaint::box(painter, box, radius, air.color(ground), air.color(Color::Line));
        if (emoji) {
            QFont font(SmileyPack::emojiFontFamily());
            font.setPixelSize(AirTokens::Size::icon);
            painter.setFont(font);
            painter.setPen(air.color(Color::Ink));
        } else {
            QFont font = air.font(AirTokens::TextRole::Body);
            font.setWeight(QFont::DemiBold);
            painter.setFont(font);
            painter.setPen(air.color(hovered || isDown() ? Color::Ink : Color::Ink2));
        }
        painter.drawText(box, Qt::AlignCenter | Qt::TextSingleLine, glyph);
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, radius);
        }
        if (count <= 0) {
            return;
        }
        // The count as a row draws its unread count: ink ground, digits in on-ink.
        QFont strong = air.font(AirTokens::TextRole::Caption);
        strong.setWeight(QFont::DemiBold);
        const QString digits = AirPaint::countText(count);
        const int height = AirTokens::Size::badge;
        const int width = std::max(height, QFontMetrics(strong).horizontalAdvance(digits)
                                               + 2 * AirTokens::Space::s6);
        const QRectF badge(isRightToLeft() ? 0 : rect().width() - width, 0, width, height);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air.color(Color::Ink));
        painter.drawRoundedRect(badge, height / 2.0, height / 2.0);
        painter.setFont(strong);
        painter.setPen(air.color(Color::OnInk));
        painter.drawText(badge, Qt::AlignCenter, digits);
    }

    void contextMenuEvent(QContextMenuEvent* event) override
    {
        if (menu) {
            menu(event->globalPos());
        }
        event->accept();
    }

    void enterEvent(QEvent* event) override
    {
        hovered = true;
        update();
        QAbstractButton::enterEvent(event);
    }

    void leaveEvent(QEvent* event) override
    {
        hovered = false;
        update();
        QAbstractButton::leaveEvent(event);
    }

private:
    const bool emoji;
    QString glyph;
    int count = 0;
    bool hovered = false;
};

BadgeJumpButton* jumpButton(QAbstractButton* button)
{
    return static_cast<BadgeJumpButton*>(button);
}

/** The entries an album's grid draws besides its anchor: its items, copies and caption. */
QVector<qint64> gridRows(const Air::Album::Grid& grid)
{
    QVector<qint64> rows = grid.items;
    rows += grid.cells;
    rows += grid.copies;
    rows.append(grid.caption);
    return rows;
}

} // namespace

void ChatWidget::setBadges(ChatBadgeBook* book, const QString& chatKey)
{
    if (badgeBook) {
        disconnect(badgeBook, nullptr, this, nullptr);
    }
    badgeBook = book;
    badgeChatKey = chatKey;
    if (!badgeTimer) {
        badgeTimer = new QTimer(this);
        badgeTimer->setSingleShot(true);
        badgeTimer->setInterval(badgeSeenDelayMs);
        connect(badgeTimer, &QTimer::timeout, this, [this] { checkBadgesSeen(); });

        auto* const mention = new BadgeJumpButton(viewport(), false);
        mention->setObjectName(QStringLiteral("nextMention"));
        mention->hide();
        mention->menu = [this](const QPoint& at) { showBadgeMenu(Air::BadgeKind::Mention, at); };
        connect(mention, &QAbstractButton::clicked, this,
                [this] { showNextBadge(Air::BadgeKind::Mention); });
        mentionButton = mention;

        auto* const reaction = new BadgeJumpButton(viewport(), true);
        reaction->setObjectName(QStringLiteral("nextReaction"));
        reaction->hide();
        reaction->menu = [this](const QPoint& at) { showBadgeMenu(Air::BadgeKind::Reaction, at); };
        connect(reaction, &QAbstractButton::clicked, this,
                [this] { showNextBadge(Air::BadgeKind::Reaction); });
        reactionButton = reaction;
    }
    if (badgeBook) {
        connect(badgeBook, &ChatBadgeBook::changed, this, [this](const QString& changedKey) {
            if (changedKey == badgeChatKey) {
                scheduleBadgeCheck();
                updateBadgeButtons(badgeTimer->isActive());
            }
        });
    }
    scheduleBadgeCheck();
    updateBadgeButtons(badgeTimer->isActive());
}

bool ChatWidget::badgesOnScreen() const
{
    const QWidget* const top = window();
    return isVisible() && !away && top->isActiveWindow() && !top->isMinimized();
}

void ChatWidget::scheduleBadgeCheck()
{
    if (!badgeTimer || badgeTimer->isActive() || !badgeBook
        || badgeBook->summary(badgeChatKey).isEmpty() || !badgesOnScreen()) {
        return;
    }
    badgeTimer->start();
}

void ChatWidget::checkBadgesSeen(bool leaving)
{
    if (!badgeTimer || !badgeBook) {
        return;
    }
    if (leaving) {
        // Only a look that was due: the view was on the screen when it was asked for.
        if (!badgeTimer->isActive()) {
            return;
        }
        badgeTimer->stop();
    } else if (!badgesOnScreen()) {
        updateBadgeButtons();
        return;
    }
    if (!badgeBook->summary(badgeChatKey).isEmpty() && !chatLineStorage->empty()) {
        lookForSeenBadges();
    }
    // A button held back for this look shows now, unless all its marks were on the screen.
    updateBadgeButtons();
}

void ChatWidget::lookForSeenBadges()
{
    // The lines drawn, those of the rendered window only, each looked up in a set (§8).
    const QRectF view = getVisibleRect();
    QStringList seen;
    const auto note = [&](ChatLogIdx idx) {
        if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
            return;
        }
        const QString key = ChatBadgeBook::entryKeyOf(badgeChatKey, chatLog.at(idx));
        if (!key.isEmpty() && badgeBook->holds(badgeChatKey, key) && !seen.contains(key)) {
            seen.append(key);
        }
    };
    for (const ChatLogIdx idx : chatLineStorage->entries()) {
        const ChatLine::Ptr& line = (*chatLineStorage)[idx];
        if (!line) {
            continue;
        }
        const QRectF place = line->sceneBoundingRect();
        if (!Air::rowSeen(static_cast<qint64>(std::floor(place.top())),
                          static_cast<qint64>(std::ceil(place.bottom())),
                          static_cast<qint64>(std::floor(view.top())),
                          static_cast<qint64>(std::ceil(view.bottom())), true)) {
            continue;
        }
        note(idx);
        // An album is drawn by the line of its anchor: what it shows is seen with it.
        if (const Air::Album::Grid* const grid = albums->gridAt(idx)) {
            for (const qint64 row : gridRows(*grid)) {
                if (row >= 0) {
                    note(ChatLogIdx(static_cast<size_t>(row)));
                }
            }
        }
    }
    if (!seen.isEmpty()) {
        badgeBook->seen(badgeChatKey, seen);
    }
}

bool ChatWidget::showFirstBadge()
{
    if (!badgeBook) {
        return false;
    }
    const Air::BadgeSummary& summary = badgeBook->summary(badgeChatKey);
    switch (Air::openAt(0, summary.mentions > 0, summary.reactions > 0)) {
    case Air::OpenAt::Mention:
        return showNextBadge(Air::BadgeKind::Mention);
    case Air::OpenAt::Reaction:
        return showNextBadge(Air::BadgeKind::Reaction);
    case Air::OpenAt::Unread:
    case Air::OpenAt::End:
        break;
    }
    return false;
}

bool ChatWidget::showNextBadge(Air::BadgeKind kind)
{
    if (!badgeBook) {
        return false;
    }
    const bool mention = kind == Air::BadgeKind::Mention;
    // A mark whose message the log no longer has goes, and the next one is tried; a few at most,
    // as each costs a look in the history.
    for (int tries = 0; tries < 8; ++tries) {
        const Air::BadgeSummary& summary = badgeBook->summary(badgeChatKey);
        const QString target = mention ? summary.mentionTarget : summary.reactionTarget;
        const qint64 timeMs = mention ? summary.mentionTargetMs : summary.reactionTargetMs;
        if (target.isEmpty()) {
            return false;
        }
        // Found by its time, wherever it stands, and nothing loads for it but itself (as a quote
        // is followed).
        bool found = false;
        IChatLog::DatedPlace place(ChatLogIdx(0));
        chatLog.entriesDated(
            timeMs, timeMs,
            [this, &target](const ChatLogItem& item) {
                return ChatBadgeBook::entryKeyOf(badgeChatKey, item) == target;
            },
            [&found, &place](const IChatLog::DatedPlace& at, const ChatLogItem& item) {
                std::ignore = item;
                if (!found) {
                    found = true;
                    place = at;
                }
            });
        if (found) {
            showEntry(chatLog.idxOf(place));
            return true;
        }
        badgeBook->drop(badgeChatKey, target);
    }
    return false;
}

void ChatWidget::markBadgesRead(Air::BadgeKind kind)
{
    if (badgeBook) {
        badgeBook->clear(badgeChatKey, kind);
    }
}

QAbstractButton* ChatWidget::badgeButton(Air::BadgeKind kind) const
{
    return kind == Air::BadgeKind::Mention ? mentionButton : reactionButton;
}

void ChatWidget::updateBadgeButtons(bool holdNew)
{
    if (!mentionButton || !reactionButton) {
        return;
    }
    static const Air::BadgeSummary none;
    const Air::BadgeSummary& summary = badgeBook ? badgeBook->summary(badgeChatKey) : none;
    // They hide in Select (§5). One held back waits for the look due, so a mark that comes on a
    // message on the screen, seen at once, shows no button for that moment.
    const bool mentions =
        summary.mentions > 0 && !choosing && !(holdNew && mentionButton->isHidden());
    const bool reactions =
        summary.reactions > 0 && !choosing && !(holdNew && reactionButton->isHidden());
    jumpButton(mentionButton)->setMark(QStringLiteral("@"), summary.mentions);
    jumpButton(reactionButton)->setMark(summary.emoji, summary.reactions);
    const auto name = [](QAbstractButton* button, AirStrings::Text text, int count) {
        const QString words = AirStrings::text(text).arg(AirStrings::appNumber(count));
        if (button->accessibleName() != words) {
            button->setAccessibleName(words);
            button->setToolTip(words);
        }
    };
    name(mentionButton, AirStrings::Text::NextMention, summary.mentions);
    name(reactionButton, AirStrings::Text::NextReaction, summary.reactions);
    if (mentionButton->isHidden() == mentions || reactionButton->isHidden() == reactions) {
        const bool stuck = stickToBottom();
        mentionButton->setVisible(mentions);
        reactionButton->setVisible(reactions);
        placeBadgeButtons();
        // The transcript ends lower while they show (calculateSceneRect); a view at its end stays
        // there, the newest entry above them.
        updateSceneRect();
        if (stuck) {
            verticalScrollBar()->setValue(verticalScrollBar()->maximum());
        }
    }
}

void ChatWidget::placeBadgeButtons()
{
    if (!mentionButton || !reactionButton) {
        return;
    }
    // At the end corner of the view, the @ under the reaction, both over the button back from a
    // quote while it shows (§5).
    const QRect area = viewport()->rect();
    const int margin = AirTokens::Space::s16;
    int bottom = area.bottom() + 1 - margin;
    if (trailButton && trailButton->isVisible()) {
        bottom -= trailButton->sizeHint().height() + AirTokens::Space::s8;
    }
    for (QAbstractButton* const button : {mentionButton, reactionButton}) {
        if (button->isHidden()) {
            continue;
        }
        const QSize size = button->sizeHint();
        const int round = AirTokens::Size::control;
        // The round part stands where the button back from a quote stands; the count stands out
        // over the margin.
        const int x = isRightToLeft() ? area.left() + margin - (size.width() - round)
                                      : area.right() + 1 - margin - round;
        button->setGeometry(QRect(QPoint(x, bottom - size.height()), size));
        bottom -= size.height() + AirTokens::Space::s8;
    }
}

int ChatWidget::badgeButtonsRoom() const
{
    int room = 0;
    for (QAbstractButton* const button : {mentionButton, reactionButton}) {
        if (button && !button->isHidden()) {
            room += button->sizeHint().height() + AirTokens::Space::s8;
        }
    }
    if (room > 0 && !(trailOpen && trailButton)) {
        room += AirTokens::Space::s16 - AirTokens::Space::s8;
    }
    return room;
}

void ChatWidget::showBadgeMenu(Air::BadgeKind kind, const QPoint& globalPos)
{
    auto* const menu = new QMenu(this);
    menu->setObjectName(QStringLiteral("badgeMenu"));
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->addAction(AirStrings::text(AirStrings::Text::MarkAllRead), this,
                    [this, kind] { markBadgesRead(kind); });
    menu->popup(globalPos);
}
