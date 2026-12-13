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

#include "airmessagepopup.h"

#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"

#include <QGraphicsDropShadowEffect>
#include <QGridLayout>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QScreen>
#include <QScrollArea>
#include <QScrollBar>
#include <QVBoxLayout>
#include <QVariantAnimation>

#include <algorithm>
#include <utility>

using AirTokens::Color;
using AirTokens::TextRole;
namespace Elevation = AirTokens::Elevation;
namespace Motion = AirTokens::Motion;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The smallest scale the menu comes from. */
constexpr qreal fromScale = 0.96;
/** The widest and the narrowest the panel of actions stands. */
constexpr int widestMenu = 320;
constexpr int narrowestMenu = 200;
/** The size of an emoji over the menu. */
constexpr int emojiPixels = 20;
/**
 * KHANDAQ (parity MSG-07): the list of every reaction, as wide as the reactions with their button
 * and five and a half rows high, as on iOS (B2), so that a row cut in half says it scrolls.
 */
constexpr int listColumns = 8;
constexpr qreal listRowsShown = 5.5;
/** The icon of Edit, which the set has none of: a pencil, in its 24-unit box. */
const QString pencilName = QStringLiteral("edit");

/** A rect of a row given from its start: mirrored in a right-to-left interface. */
QRect fromStart(const QWidget* widget, const QRect& rect)
{
    if (!widget->isRightToLeft()) {
        return rect;
    }
    return QRect(widget->width() - rect.x() - rect.width(), rect.y(), rect.width(), rect.height());
}

/** A pencil stroked as the icons of the set, in rect. */
void drawPencil(QPainter& painter, const QRectF& rect, const QColor& color)
{
    const qreal unit = rect.width() / 24.0;
    painter.save();
    painter.translate(rect.topLeft());
    painter.scale(unit, unit);
    QPen pen(color, Stroke::icon);
    pen.setCapStyle(Qt::RoundCap);
    pen.setJoinStyle(Qt::RoundJoin);
    painter.setPen(pen);
    painter.setBrush(Qt::NoBrush);
    QPainterPath pencil;
    pencil.moveTo(4.5, 19.5);
    pencil.lineTo(5.5, 15.5);
    pencil.lineTo(16, 5);
    pencil.lineTo(19, 8);
    pencil.lineTo(8.5, 18.5);
    pencil.closeSubpath();
    pencil.moveTo(13.5, 7.5);
    pencil.lineTo(16.5, 10.5);
    painter.drawPath(pencil);
    painter.restore();
}

/** The rounded ground of a part of the menu, lifted by the shadow of its elevation. */
class Plate : public QWidget
{
public:
    Plate(QWidget* parent, int radius_)
        : QWidget(parent)
        , radius{radius_}
    {
        auto* const effect = new QGraphicsDropShadowEffect(this);
        effect->setOffset(Elevation::lift.x, Elevation::lift.y);
        effect->setBlurRadius(Elevation::lift.blur);
        effect->setColor(air().color(Color::Shadow));
        setGraphicsEffect(effect);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(QPen(air().color(Color::Line), Stroke::hairline));
        painter.setBrush(air().color(Color::Raised));
        const qreal half = Stroke::hairline / 2.0;
        const QRectF box = QRectF(rect()).adjusted(half, half, -half, -half);
        const qreal corner = std::min<qreal>(radius, box.height() / 2.0);
        painter.drawRoundedRect(box, corner, corner);
    }

private:
    int radius;
};

/** A hairline between the parts of the menu. */
class Hairline : public QWidget
{
public:
    explicit Hairline(QWidget* parent)
        : QWidget(parent)
    {
        setFixedHeight(Space::s8 + 1);
        setAttribute(Qt::WA_TransparentForMouseEvents);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.fillRect(QRect(Space::s12, Space::s4, width() - 2 * Space::s12, 1),
                         air().color(Color::Line));
    }
};

/** The line under the actions: when the message was read, or how far it got. */
class FooterLine : public QWidget
{
public:
    FooterLine(const QString& iconName_, const QString& words_, Color iconInk_, QWidget* parent)
        : QWidget(parent)
        , iconName{iconName_}
        , words{words_}
        , iconInk{iconInk_}
    {
        setAttribute(Qt::WA_TransparentForMouseEvents);
        setAccessibleName(words);
    }

    QSize sizeHint() const override
    {
        const QFontMetrics metrics(air().font(TextRole::Caption));
        return QSize(Space::s12 + Size::iconSmall + Space::s8
                         + metrics.horizontalAdvance(words) + Space::s16,
                     Size::controlSmall);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QColor ink = air().color(Color::Ink3);
        const QRect icon = fromStart(this, QRect(Space::s12, (height() - Size::iconSmall) / 2,
                                                 Size::iconSmall, Size::iconSmall));
        painter.drawPixmap(icon.topLeft(), air().icon(iconName, air().color(iconInk),
                                                      Size::iconSmall, devicePixelRatioF()));
        const int textStart = Space::s12 + Size::iconSmall + Space::s8;
        const QRect text =
            fromStart(this, QRect(textStart, 0, width() - textStart - Space::s12, height()));
        painter.setFont(air().font(TextRole::Caption));
        painter.setPen(ink);
        painter.drawText(text, Qt::AlignVCenter | Qt::AlignLeading, words);
    }

private:
    QString iconName;
    QString words;
    Color iconInk = Color::Ink3;
};

/**
 * An emoji over the menu: ours stands on the selected ground. KHANDAQ (parity MSG-07): its
 * picture, when it has one, as the chips under messages draw it; the emoji in the font else.
 */
class ReactionButton : public QAbstractButton
{
public:
    ReactionButton(const QString& emoji, bool own_, const QIcon& picture, QWidget* parent)
        : QAbstractButton(parent)
        , own{own_}
    {
        setText(emoji);
        setIcon(picture);
        setCheckable(false);
        setFocusPolicy(Qt::StrongFocus);
        setCursor(Qt::PointingHandCursor);
        setFixedSize(Size::control, Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QColor ground = own       ? air().color(Color::Selected)
                              : hovered ? air().color(Color::Sunken)
                                        : QColor();
        if (ground.isValid()) {
            painter.setPen(Qt::NoPen);
            painter.setBrush(ground);
            painter.drawEllipse(QRectF(rect()).adjusted(1, 1, -1, -1));
        }
        if (!icon().isNull()) {
            icon().paint(&painter, QRect((width() - emojiPixels) / 2, (height() - emojiPixels) / 2,
                                         emojiPixels, emojiPixels));
        } else {
            QFont font = painter.font();
            font.setPixelSize(emojiPixels);
            painter.setFont(font);
            painter.setPen(air().color(Color::Ink));
            painter.drawText(rect(), Qt::AlignCenter, text());
        }
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, QRectF(rect()), Size::control / 2.0);
        }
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
    bool own = false;
    bool hovered = false;
};

/** The button at the end of the reactions that opens every one: a chevron on a sunken round. */
class EveryReactionButton : public QAbstractButton
{
public:
    explicit EveryReactionButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setFocusPolicy(Qt::StrongFocus);
        setCursor(Qt::PointingHandCursor);
        setFixedSize(Size::control, Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(underMouse() ? Color::Line : Color::Sunken));
        painter.drawEllipse(QRectF(rect()).adjusted(Space::s4, Space::s4, -Space::s4, -Space::s4));
        const int icon = Size::iconSmall;
        const QPixmap chevron = air().icon(QStringLiteral("chevron-down"), air().color(Color::Ink2),
                                           icon, devicePixelRatioF());
        painter.drawPixmap((width() - icon) / 2, (height() - icon) / 2, chevron);
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, QRectF(rect()), Size::control / 2.0);
        }
    }
};
} // namespace

AirMessageMenuRow::AirMessageMenuRow(const QString& iconName_, qreal rotation_, bool danger_,
                                     const QString& words, QWidget* parent)
    : QAbstractButton(parent)
    , iconName{iconName_}
    , rotation{rotation_}
    , danger{danger_}
{
    setText(words);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
}

QSize AirMessageMenuRow::sizeHint() const
{
    const QFontMetrics metrics(air().font(TextRole::Body));
    return QSize(Space::s16 + Size::iconSmall + Space::s12 + metrics.horizontalAdvance(text())
                     + Space::s24,
                 Size::chip);
}

QString AirMessageMenuRow::iconOfSet() const
{
    return iconName;
}

void AirMessageMenuRow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRectF ground = QRectF(rect()).adjusted(Space::s4, 0, -Space::s4, 0);
    if (hovered || isDown()) {
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(isDown() ? Color::Selected : Color::Sunken));
        painter.drawRoundedRect(ground, Radius::control, Radius::control);
    }
    const QColor ink = danger ? air().color(Color::Danger) : air().color(Color::Ink);
    const QColor iconInk = danger ? ink : air().color(Color::Ink2);
    const QRect icon = fromStart(this, QRect(Space::s16, (height() - Size::iconSmall) / 2,
                                             Size::iconSmall, Size::iconSmall));
    if (iconName == pencilName) {
        drawPencil(painter, QRectF(icon), iconInk);
    } else if (!iconName.isEmpty()) {
        painter.save();
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        painter.translate(QRectF(icon).center());
        painter.rotate(isRightToLeft() ? -rotation : rotation);
        painter.drawPixmap(QPointF(-Size::iconSmall / 2.0, -Size::iconSmall / 2.0),
                           air().icon(iconName, iconInk, Size::iconSmall, devicePixelRatioF()));
        painter.restore();
    }
    const int textStart = Space::s16 + Size::iconSmall + Space::s12;
    const QRect words =
        fromStart(this, QRect(textStart, 0, width() - textStart - Space::s16, height()));
    painter.setFont(air().font(TextRole::Body));
    painter.setPen(ink);
    painter.drawText(words, Qt::AlignVCenter | Qt::AlignLeading,
                     painter.fontMetrics().elidedText(text(), Qt::ElideRight, words.width()));
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, ground, Radius::control);
    }
}

void AirMessageMenuRow::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirMessageMenuRow::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

AirMessagePopup::Action::Action(const QString& iconName_, qreal rotation_, const QString& words_,
                                bool danger_, bool apart_, std::function<void()> run_)
    : iconName{iconName_}
    , rotation{rotation_}
    , words{words_}
    , danger{danger_}
    , apart{apart_}
    , run{std::move(run_)}
{
}

AirMessagePopup::AirMessagePopup(QWidget* parent)
    : QWidget(parent, Qt::Popup | Qt::FramelessWindowHint | Qt::NoDropShadowWindowHint)
{
    setAttribute(Qt::WA_TranslucentBackground);
    setAttribute(Qt::WA_DeleteOnClose);
    setObjectName(QStringLiteral("messageMenu"));
}

AirMessagePopup::~AirMessagePopup() = default;

void AirMessagePopup::setReactions(const QStringList& emoji, const QString& own,
                                   std::function<void(const QString&)> react)
{
    reactions = emoji;
    ownReaction = own;
    onReact = std::move(react);
}

void AirMessagePopup::setEveryReaction(const QStringList& emoji)
{
    everyReaction = emoji;
}

void AirMessagePopup::setEmojiPictures(std::function<QIcon(const QString&)> pictureOf)
{
    emojiPicture = std::move(pictureOf);
}

QIcon AirMessagePopup::pictureOf(const QString& emoji) const
{
    return emojiPicture ? emojiPicture(emoji) : QIcon();
}

void AirMessagePopup::setActions(const QVector<Action>& chosen)
{
    actions = chosen;
}

void AirMessagePopup::setFooter(const QString& iconName, const QString& words,
                                AirTokens::Color ink)
{
    footerIcon = iconName;
    footerWords = words;
    footerInk = ink;
}

void AirMessagePopup::setExpiry(const QString& iconName, const QString& words)
{
    expiryIcon = iconName;
    expiryWords = words;
}

QVector<AirMessageMenuRow*> AirMessagePopup::actionRows() const
{
    return rows;
}

void AirMessagePopup::build()
{
    // The shadow needs room round the plates.
    const Elevation::Shadow& shadow = Elevation::lift;
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(shadow.blur, shadow.blur, shadow.blur, shadow.blur + shadow.y);
    outer->setSpacing(Space::s6);

    if (!reactions.isEmpty() && onReact) {
        reactionPlate = new Plate(this, Size::control);
        auto* const line = new QHBoxLayout(reactionPlate);
        line->setContentsMargins(Space::s4, Space::s4, Space::s4, Space::s4);
        line->setSpacing(Space::s2);
        for (const QString& emoji : reactions) {
            auto* const button =
                new ReactionButton(emoji, emoji == ownReaction, pictureOf(emoji), reactionPlate);
            line->addWidget(button);
            connect(button, &QAbstractButton::clicked, this, [this, emoji] {
                const auto react = onReact;
                dismiss([react, emoji] { react(emoji); });
            });
        }
        // KHANDAQ (parity MSG-07): the button at the end of the seven opens every emoji the rules
        // offer, in their place and in the place of the actions (B2 on iOS).
        if (!everyReaction.isEmpty()) {
            auto* const more = new EveryReactionButton(reactionPlate);
            more->setObjectName(QStringLiteral("reactionMore"));
            more->setAccessibleName(AirStrings::text(AirStrings::Text::ReactionMore));
            line->addWidget(more);
            connect(more, &QAbstractButton::clicked, this, &AirMessagePopup::showEveryReaction);
        }
        outer->addWidget(reactionPlate, 0, Qt::AlignLeading);
    }

    menuPlate = new Plate(this, Radius::sheet);
    auto* const column = new QVBoxLayout(menuPlate);
    column->setContentsMargins(0, Space::s6, 0, Space::s6);
    column->setSpacing(0);
    int widest = narrowestMenu;
    for (const Action& action : actions) {
        if (action.apart && !rows.isEmpty()) {
            column->addWidget(new Hairline(menuPlate));
        }
        auto* const row =
            new AirMessageMenuRow(action.iconName, action.rotation, action.danger, action.words,
                                  menuPlate);
        widest = std::max(widest, row->sizeHint().width());
        column->addWidget(row);
        rows.append(row);
        const std::function<void()> run = action.run;
        connect(row, &QAbstractButton::clicked, this, [this, run] { dismiss(run); });
    }
    if (!footerWords.isEmpty()) {
        column->addWidget(new Hairline(menuPlate));
        auto* const footer = new FooterLine(footerIcon, footerWords, footerInk, menuPlate);
        widest = std::max(widest, footer->sizeHint().width());
        column->addWidget(footer);
    }
    if (!expiryWords.isEmpty()) {
        if (footerWords.isEmpty()) {
            column->addWidget(new Hairline(menuPlate));
        }
        auto* const expiry =
            new FooterLine(expiryIcon, expiryWords, AirTokens::Color::Ink3, menuPlate);
        expiry->setObjectName(QStringLiteral("messageMenuExpiry"));
        widest = std::max(widest, expiry->sizeHint().width());
        column->addWidget(expiry);
    }
    menuPlate->setFixedWidth(std::min(widest, widestMenu));
    outer->addWidget(menuPlate);
    // The keyboard goes through the actions in their order (Up and Down, keyPressEvent).
    for (int i = 1; i < rows.size(); ++i) {
        setTabOrder(rows.at(i - 1), rows.at(i));
    }
}

void AirMessagePopup::popup(const QPoint& globalPos)
{
    build();
    adjustSize();
    // The size it has with every part shown, kept while the parts hide behind the lens.
    setFixedSize(size());
    const QRect panel = menuPlate->geometry();
    QScreen* screen = QGuiApplication::screenAt(globalPos);
    if (!screen) {
        screen = QGuiApplication::primaryScreen();
    }
    const QRect room = screen ? screen->availableGeometry() : QRect(globalPos, size());
    // The corner of the panel at the pointer, the menu turned in from the edges: to the left of it
    // in a right-to-left interface, or where the screen ends.
    const bool towardsStart = isRightToLeft();
    int x = towardsStart ? globalPos.x() - panel.right() : globalPos.x() - panel.left();
    if (!towardsStart && x + panel.right() > room.right()) {
        x = globalPos.x() - panel.right();
    } else if (towardsStart && x + panel.left() < room.left()) {
        x = globalPos.x() - panel.left();
    }
    int y = globalPos.y() - panel.top();
    if (y + panel.bottom() > room.bottom()) {
        y = globalPos.y() - panel.bottom();
    }
    x = std::max(room.left() - panel.left(), std::min(x, room.right() - panel.right()));
    y = std::max(room.top(), std::min(y, room.bottom() - height()));
    move(x, y);
    origin = QPointF(mapFromGlobal(globalPos));

    const int duration = air().duration(Motion::state);
    // With less motion the menu only fades; else it grows from its corner as it shows.
    lensOn = !air().reducedMotion();
    if (lensOn) {
        shot = grab();
        for (QWidget* plate : {reactionPlate, menuPlate}) {
            if (plate) {
                plate->setVisible(false);
            }
        }
    }
    setProgress(0);
    show();
    if (!rows.isEmpty()) {
        rows.first()->setFocus(Qt::PopupFocusReason);
    }
    auto* const animation = new QVariantAnimation(this);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    animation->setDuration(duration);
    animation->setEasingCurve(air().easeOut());
    connect(animation, &QVariantAnimation::valueChanged, this,
            [this](const QVariant& value) { setProgress(value.toReal()); });
    connect(animation, &QVariantAnimation::finished, this, [this] {
        setProgress(1);
        if (lensOn) {
            lensOn = false;
            shot = QPixmap();
            for (QWidget* plate : {reactionPlate, menuPlate}) {
                if (plate) {
                    plate->setVisible(true);
                }
            }
            update();
        }
    });
    motion = animation;
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

void AirMessagePopup::showEveryReaction()
{
    if (listPlate || closing || !onReact || !reactionPlate) {
        return;
    }
    // The menu that still grows stands whole at once: the list takes its place.
    if (motion) {
        motion->stop();
    }
    lensOn = false;
    shot = QPixmap();
    setProgress(1);

    listPlate = new Plate(this, Radius::sheet);
    listPlate->setObjectName(QStringLiteral("reactionList"));
    listPlate->setAccessibleName(AirStrings::text(AirStrings::Text::ReactionList));
    auto* const frame = new QVBoxLayout(listPlate);
    frame->setContentsMargins(Space::s4, Space::s4, Space::s4, Space::s4);
    auto* const scroll = new QScrollArea(listPlate);
    scroll->setFrameShape(QFrame::NoFrame);
    scroll->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroll->setWidgetResizable(true);
    scroll->viewport()->setAutoFillBackground(false);
    auto* const grid = new QWidget(scroll);
    grid->setAutoFillBackground(false);
    auto* const cells = new QGridLayout(grid);
    cells->setContentsMargins(0, 0, 0, 0);
    cells->setSpacing(Space::s2);
    for (int i = 0; i < everyReaction.size(); ++i) {
        const QString emoji = everyReaction.at(i);
        auto* const button =
            new ReactionButton(emoji, emoji == ownReaction, pictureOf(emoji), grid);
        cells->addWidget(button, i / listColumns, i % listColumns);
        listButtons.append(button);
        connect(button, &QAbstractButton::clicked, this, [this, emoji] {
            const auto react = onReact;
            dismiss([react, emoji] { react(emoji); });
        });
    }
    scroll->setWidget(grid);
    const int cell = Size::control + Space::s2;
    const int bar = scroll->verticalScrollBar()->sizeHint().width();
    scroll->setFixedSize(listColumns * cell - Space::s2 + bar, qRound(listRowsShown * cell));
    frame->addWidget(scroll);

    // One surface at a time: the reactions and the actions give way to the list.
    const QPoint corner = mapToGlobal(reactionPlate->geometry().topLeft());
    for (QWidget* plate : {reactionPlate, menuPlate}) {
        if (plate) {
            plate->hide();
        }
    }
    static_cast<QVBoxLayout*>(layout())->insertWidget(0, listPlate, 0, Qt::AlignLeading);
    setMinimumSize(0, 0);
    setMaximumSize(QWIDGETSIZE_MAX, QWIDGETSIZE_MAX);
    layout()->activate();
    setFixedSize(sizeHint());
    // The list stands where the reactions stood, turned in from the edges of the screen.
    QScreen* screen = QGuiApplication::screenAt(corner);
    if (!screen) {
        screen = QGuiApplication::primaryScreen();
    }
    const QRect room = screen ? screen->availableGeometry() : QRect(corner, size());
    const QRect plate = listPlate->geometry();
    int x = corner.x() - plate.left();
    int y = corner.y() - plate.top();
    x = std::max(room.left() - plate.left(), std::min(x, room.right() - plate.right()));
    y = std::max(room.top() - plate.top(), std::min(y, room.bottom() - plate.bottom()));
    move(x, y);
    update();
    if (!listButtons.isEmpty()) {
        listButtons.first()->setFocus(Qt::PopupFocusReason);
    }
}

bool AirMessagePopup::moveInList(int key)
{
    const int at = listButtons.indexOf(qobject_cast<QAbstractButton*>(focusWidget()));
    if (at < 0) {
        return false;
    }
    // Left and Right follow the reading direction.
    const int forward = isRightToLeft() ? -1 : 1;
    int to = at;
    switch (key) {
    case Qt::Key_Left:
        to = at - forward;
        break;
    case Qt::Key_Right:
        to = at + forward;
        break;
    case Qt::Key_Up:
        to = at - listColumns;
        break;
    case Qt::Key_Down:
        to = at + listColumns;
        break;
    default:
        return false;
    }
    if (to >= 0 && to < listButtons.size()) {
        QAbstractButton* const button = listButtons.at(to);
        button->setFocus(Qt::TabFocusReason);
        if (auto* const scroll = listPlate->findChild<QScrollArea*>()) {
            scroll->ensureWidgetVisible(button, 0, Space::s4);
        }
    }
    return true;
}

void AirMessagePopup::setProgress(qreal value)
{
    progress = value;
    setWindowOpacity(std::max<qreal>(0.0, std::min<qreal>(1.0, value)));
    if (lensOn) {
        update();
    }
}

void AirMessagePopup::dismiss(std::function<void()> then)
{
    if (closing) {
        return;
    }
    closing = true;
    if (motion) {
        motion->stop();
    }
    auto* const animation = new QVariantAnimation(this);
    animation->setStartValue(windowOpacity());
    animation->setEndValue(0.0);
    animation->setDuration(air().duration(Motion::tap));
    connect(animation, &QVariantAnimation::valueChanged, this,
            [this](const QVariant& value) { setWindowOpacity(value.toReal()); });
    connect(animation, &QVariantAnimation::finished, this, [this, then] {
        close();
        // After the menu: a dialog the action opens takes the focus from the window.
        if (then) {
            then();
        }
    });
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

void AirMessagePopup::keyPressEvent(QKeyEvent* event)
{
    switch (event->key()) {
    case Qt::Key_Escape:
        dismiss();
        return;
    case Qt::Key_Down:
    case Qt::Key_Up:
        if (moveInList(event->key())) {
            return;
        }
        focusNextPrevChild(event->key() == Qt::Key_Down);
        return;
    case Qt::Key_Left:
    case Qt::Key_Right:
        if (moveInList(event->key())) {
            return;
        }
        QWidget::keyPressEvent(event);
        return;
    case Qt::Key_Return:
    case Qt::Key_Enter:
        if (auto* const button = qobject_cast<QAbstractButton*>(focusWidget())) {
            button->click();
        }
        return;
    default:
        QWidget::keyPressEvent(event);
    }
}

void AirMessagePopup::mousePressEvent(QMouseEvent* event)
{
    // KHANDAQ (inbox #135): the popup is as wide as its widest plate and has the room of the shadow
    // round them, all of it transparent; a press there is inside the popup, where Qt keeps a popup
    // open. It closes the menu with nothing run, as a press outside does. The plates are known by
    // where they stand, not by whether they show: they hide while the menu grows (the lens).
    const QPoint at = event->pos();
    // KHANDAQ (parity MSG-07): once the list of every reaction shows, it is the only plate.
    const bool onPlate = listPlate
                             ? listPlate->geometry().contains(at)
                             : (reactionPlate && reactionPlate->geometry().contains(at))
                                   || (menuPlate && menuPlate->geometry().contains(at));
    if (!onPlate && rect().contains(at)) {
        event->accept();
        dismiss();
        return;
    }
    QWidget::mousePressEvent(event);
}

void AirMessagePopup::hideEvent(QHideEvent* event)
{
    QWidget::hideEvent(event);
    if (!closing) {
        // Closed by a click outside: nothing runs.
        closing = true;
    }
    emit closed();
}

void AirMessagePopup::paintEvent(QPaintEvent*)
{
    if (!lensOn || shot.isNull()) {
        return;
    }
    QPainter painter(this);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    const qreal scale = fromScale + (1.0 - fromScale) * progress;
    painter.translate(origin);
    painter.scale(scale, scale);
    painter.translate(-origin);
    painter.drawPixmap(QPointF(0, 0), shot);
}
