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

#include "aircircletile.h"

#include "src/model/air/airvideomessage.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"

#include <QAccessible>
#include <QAccessibleWidget>
#include <QApplication>
#include <QFontMetricsF>
#include <QKeyEvent>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QTimer>
#include <QVariantAnimation>
#include <QtMath>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The radius of the dark disc of a glyph in the middle of the tile. */
constexpr qreal glyphRadius = 22.0;
/** How far the unread dot stands in from the corner of the square of the tile. */
constexpr qreal dotInset = 6.0;

/**
 * A screen reader hears the tile as one button: its words are the entry's, its action Play or
 * Pause, or what a tap does to its transfer.
 */
class TileAccessible : public QAccessibleWidget
{
public:
    explicit TileAccessible(AirCircleTile* subject)
        : QAccessibleWidget(subject, QAccessible::Button)
    {
    }

    QStringList actionNames() const override
    {
        return {pressAction()};
    }

    QString localizedActionName(const QString& action) const override
    {
        return action == pressAction() ? tile()->actionWords()
                                       : QAccessibleWidget::localizedActionName(action);
    }

    void doAction(const QString& action) override
    {
        if (action == pressAction()) {
            AirCircleTile* const subject = tile();
            QTimer::singleShot(0, subject, [subject] { subject->tap(); });
            return;
        }
        QAccessibleWidget::doAction(action);
    }

private:
    AirCircleTile* tile() const
    {
        return static_cast<AirCircleTile*>(widget());
    }
};

QAccessibleInterface* tileAccessible(const QString& key, QObject* object)
{
    if (key != QLatin1String("AirCircleTile")) {
        return nullptr;
    }
    AirCircleTile* const tile = qobject_cast<AirCircleTile*>(object);
    return tile ? new TileAccessible(tile) : nullptr;
}

/** The part of a picture of pixels that fills a square: its middle. */
QRectF squareOf(const QSize& pixels)
{
    const qreal side = qMin(pixels.width(), pixels.height());
    return QRectF((pixels.width() - side) / 2, (pixels.height() - side) / 2, side, side);
}

/** The text of a time on the plate: m:ss in the digits of the app. */
QString timeText(qint64 ms)
{
    return AirStrings::appDigits(Air::VideoMessage::lengthText(ms));
}
} // namespace

AirCircleTile::AirCircleTile(QWidget* parent)
    : QWidget(parent)
    , drawnSide(Air::VideoMessage::tileSide)
{
    setObjectName(QStringLiteral("circleTile"));
    setAttribute(Qt::WA_TranslucentBackground, true);
    setFocusPolicy(Qt::TabFocus);
    setCursor(Qt::PointingHandCursor);
    static const bool spoken = []() -> bool {
        QAccessible::installFactory(&tileAccessible);
        return true;
    }();
    Q_UNUSED(spoken)
    AirPaint::followTheme(this);
    AirCirclePlayer& player = AirCirclePlayer::instance();
    connect(&player, &AirCirclePlayer::changed, this, &AirCircleTile::onPlayer);
    connect(&player, &AirCirclePlayer::pictureChanged, this, [this](const QString& changed) {
        if (!filePath.isEmpty() && changed == filePath) {
            update();
        }
    });
    connect(&player, &AirCirclePlayer::playedToEnd, this, [this](const QString& ended) {
        if (!filePath.isEmpty() && ended == filePath) {
            // The dot goes once the mark is kept (AirCirclePlayer::setPlayedMarks).
            update();
        }
    });
    setFixedSize(side(), side());
}

AirCircleTile::~AirCircleTile()
{
    // A circle that plays stops with its tile: the entry went, or its conversation.
    AirCirclePlayer::instance().stop(filePath);
}

void AirCircleTile::setCircle(const QByteArray& fileId, qint64 durationMs_, bool theirs_)
{
    id = fileId;
    durationMs = durationMs_;
    theirs = theirs_;
    update();
}

void AirCircleTile::setPath(const QString& path_)
{
    if (filePath == path_) {
        return;
    }
    AirCirclePlayer::instance().stop(filePath);
    filePath = path_;
    followPlayer();
    update();
}

QString AirCircleTile::path() const
{
    return filePath;
}

void AirCircleTile::setTransfer(const QString& glyph_, double progress, const QString& sizeText)
{
    if (glyph == glyph_ && transferShare == progress && size == sizeText) {
        return;
    }
    glyph = glyph_;
    transferShare = progress;
    size = sizeText;
    update();
}

void AirCircleTile::setTransferAction(const QString& words)
{
    transferWords = words;
}

void AirCircleTile::setFirstPicture(const QImage& picture)
{
    first = picture;
    update();
}

int AirCircleTile::side() const
{
    return qCeil(drawnSide);
}

bool AirCircleTile::showsUnreadDot() const
{
    return theirs && !AirCirclePlayer::instance().isPlayed(id);
}

QString AirCircleTile::actionWords() const
{
    if (!glyph.isEmpty()) {
        return transferWords;
    }
    return AirCirclePlayer::instance().mode(filePath) == AirCirclePlayer::Mode::Sound
               ? AirStrings::text(Text::VoicePause)
               : AirStrings::text(Text::VideoMessagePlay);
}

double AirCircleTile::ringShare() const
{
    const AirCirclePlayer& player = AirCirclePlayer::instance();
    const AirCirclePlayer::Mode mode = player.mode(filePath);
    if (mode == AirCirclePlayer::Mode::Sound || mode == AirCirclePlayer::Mode::Paused) {
        const qint64 length = player.lengthMs(filePath);
        return length > 0 ? qBound(0.0, double(player.positionMs(filePath)) / length, 1.0) : 0.0;
    }
    return transferShare;
}

QString AirCircleTile::plateText() const
{
    if (filePath.isEmpty() || durationMs <= 0) {
        return QString();
    }
    const AirCirclePlayer& player = AirCirclePlayer::instance();
    const AirCirclePlayer::Mode mode = player.mode(filePath);
    if (mode == AirCirclePlayer::Mode::Sound || mode == AirCirclePlayer::Mode::Paused) {
        const qint64 length = player.lengthMs(filePath) > 0 ? player.lengthMs(filePath) : durationMs;
        // The time left, counted down by whole seconds.
        const qint64 left = qMax<qint64>(0, length - player.positionMs(filePath));
        return AirStrings::durationText((left + 999) / 1000);
    }
    return timeText(durationMs);
}

QSize AirCircleTile::sizeHint() const
{
    return QSize(side(), side());
}

void AirCircleTile::onPlayer(const QString& changedPath)
{
    if (filePath.isEmpty() || changedPath != filePath) {
        return;
    }
    followPlayer();
    update();
}

void AirCircleTile::followPlayer()
{
    const AirCirclePlayer::Mode mode = AirCirclePlayer::instance().mode(filePath);
    const bool wanted = mode == AirCirclePlayer::Mode::Sound || mode == AirCirclePlayer::Mode::Paused;
    if (wanted == grown) {
        return;
    }
    grown = wanted;
    const qreal target = grown ? Air::VideoMessage::grownSide : Air::VideoMessage::tileSide;
    if (growth) {
        growth->stop();
    }
    // With reduced motion, at once; else in the time of a change of state.
    if (air().reducedMotion() || !isVisible()) {
        setDrawnSide(target);
        return;
    }
    if (!growth) {
        growth = new QVariantAnimation(this);
        growth->setDuration(AirTokens::Motion::state);
        growth->setEasingCurve(QEasingCurve::OutCubic);
        connect(growth, &QVariantAnimation::valueChanged, this,
                [this](const QVariant& value) { setDrawnSide(value.toReal()); });
    }
    growth->setStartValue(drawnSide);
    growth->setEndValue(target);
    growth->start();
}

void AirCircleTile::setDrawnSide(qreal value)
{
    const int before = side();
    drawnSide = value;
    if (side() != before) {
        setFixedSize(side(), side());
        emit sideChanged();
    }
    update();
}

void AirCircleTile::tap()
{
    if (!glyph.isEmpty() || filePath.isEmpty()) {
        if (onClick) {
            onClick();
        }
        return;
    }
    AirCirclePlayer::instance().toggle(filePath, id, theirs);
}

void AirCircleTile::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    const qreal s = side();
    const QRectF square(0, 0, s, s);
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    const AirCirclePlayer& player = AirCirclePlayer::instance();
    const AirCirclePlayer::Mode mode = player.mode(filePath);
    const bool here = !filePath.isEmpty();

    // The circle: its picture once here (the player's while it plays), else sunken.
    QImage picture = here ? player.picture(filePath) : QImage();
    if (picture.isNull() && here) {
        picture = first;
    }
    QPainterPath disc;
    disc.addEllipse(square);
    painter.save();
    painter.setClipPath(disc);
    painter.fillRect(square, air().color(Color::Sunken));
    if (!picture.isNull()) {
        // Never mirrored: the picture is what the camera saw.
        painter.drawImage(square, picture, squareOf(picture.size()));
    }
    painter.restore();

    const QPointF middle = square.center();
    if (!here || picture.isNull()) {
        // Before it is here: its length from its tag in the middle, its size under it.
        const QFont length = air().font(TextRole::Heading);
        const QFont caption = air().font(TextRole::Caption);
        const qreal lengthHeight = air().lineHeight(TextRole::Heading);
        const qreal sizeHeight = air().lineHeight(TextRole::Caption);
        painter.setPen(air().color(Color::Ink));
        painter.setFont(length);
        painter.drawText(QRectF(0, middle.y() - lengthHeight / 2, s, lengthHeight),
                         Qt::AlignCenter | Qt::TextSingleLine, timeText(durationMs));
        if (!here && !size.isEmpty()) {
            painter.setPen(air().color(Color::Ink2));
            painter.setFont(caption);
            painter.drawText(QRectF(0, middle.y() + lengthHeight / 2 + Space::s2, s, sizeHeight),
                             Qt::AlignCenter | Qt::TextSingleLine, size);
        }
    }
    if (!glyph.isEmpty()) {
        // What a tap does to its transfer, white on a dark disc: above the length before it is
        // here, in the middle of its picture once it is.
        const QPointF centre =
            here && !picture.isNull()
                ? middle
                : middle - QPointF(0, air().lineHeight(TextRole::Heading) / 2 + Space::s8 + glyphRadius);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::MediaShade));
        painter.drawEllipse(centre, glyphRadius, glyphRadius);
        const QPixmap icon =
            air().icon(glyph, air().color(Color::FixedWhite), Size::icon, devicePixelRatioF());
        const QSizeF iconSide = QSizeF(icon.size()) / icon.devicePixelRatioF();
        painter.drawPixmap(QRectF(centre - QPointF(iconSide.width(), iconSide.height()) / 2, iconSide),
                           icon, QRectF(icon.rect()));
    } else if (here && !picture.isNull()
               && (mode == AirCirclePlayer::Mode::Rest || mode == AirCirclePlayer::Mode::Paused)) {
        AirPaint::playMark(painter, square);
    }

    // The ring: of what has played, or of the transfer; in accent, 3 wide, from the top clockwise.
    const double share = ringShare();
    if (share >= 0) {
        const qreal half = Air::VideoMessage::ringWidth / 2.0;
        const QRectF ring = square.adjusted(half, half, -half, -half);
        QPen pen(air().color(Color::Accent), Air::VideoMessage::ringWidth);
        pen.setCapStyle(Qt::RoundCap);
        painter.setBrush(Qt::NoBrush);
        if (transferShare >= 0 && mode != AirCirclePlayer::Mode::Sound
            && mode != AirCirclePlayer::Mode::Paused) {
            QPen track(air().color(Color::MediaShade), Air::VideoMessage::ringWidth);
            painter.setPen(track);
            painter.drawEllipse(ring);
        }
        painter.setPen(pen);
        painter.drawArc(ring, 90 * 16, -qRound(share * 360 * 16));
    }

    // Its plate at the lower start corner: its length, or the time left while it plays.
    const QString plate = plateText();
    if (!plate.isEmpty()) {
        const QFont caption = air().font(TextRole::Caption);
        const QSizeF words(qCeil(QFontMetricsF(caption).horizontalAdvance(plate)),
                           air().lineHeight(TextRole::Caption));
        QRectF box(QPointF(Space::s4, s - Space::s4 - words.height() - 2 * Space::s2),
                   words + QSizeF(2 * Space::s6, 2 * Space::s2));
        if (rightToLeft) {
            box.moveRight(s - Space::s4);
        }
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::MediaShade));
        painter.drawRoundedRect(box, box.height() / 2, box.height() / 2);
        painter.setFont(caption);
        painter.setPen(air().color(Color::FixedWhite));
        painter.drawText(box, Qt::AlignCenter | Qt::TextSingleLine, plate);
    }

    // The unread dot of one of theirs not yet heard to its end, at its end edge.
    if (showsUnreadDot()) {
        const qreal dot = Air::VideoMessage::dotSide;
        const qreal x = rightToLeft ? dotInset : s - dotInset - dot;
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::Accent));
        painter.drawEllipse(QRectF(x, dotInset, dot, dot));
    }

    if (hasFocus()) {
        AirPaint::focusRing(painter, square, s / 2);
    }
}

void AirCircleTile::mousePressEvent(QMouseEvent* event)
{
    if (event->button() != Qt::LeftButton) {
        QWidget::mousePressEvent(event);
        return;
    }
    pressed = true;
    pressedAt = event->globalPos();
}

void AirCircleTile::mouseReleaseEvent(QMouseEvent* event)
{
    if (event->button() != Qt::LeftButton || !pressed) {
        QWidget::mouseReleaseEvent(event);
        return;
    }
    pressed = false;
    // A drag from the tile, which selects in the transcript, is no tap; nor is one beside the circle.
    const QPointF from = QRectF(rect()).center();
    const qreal radius = side() / 2.0;
    const QPointF at = event->pos() - from;
    if (QPointF::dotProduct(at, at) > radius * radius
        || (event->globalPos() - pressedAt).manhattanLength() >= QApplication::startDragDistance()) {
        return;
    }
    // Once this event is done: what the tap does may ask in a loop of its own.
    QTimer::singleShot(0, this, [this] { tap(); });
}

void AirCircleTile::keyPressEvent(QKeyEvent* event)
{
    if (event->key() == Qt::Key_Space || event->key() == Qt::Key_Return
        || event->key() == Qt::Key_Enter) {
        tap();
        return;
    }
    QWidget::keyPressEvent(event);
}
