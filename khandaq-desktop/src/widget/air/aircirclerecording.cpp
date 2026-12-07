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

#include "aircirclerecording.h"

#include "src/model/air/airvideomessage.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"

#include <QEvent>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QTimer>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The centre square of a picture, as a circle shows it. */
QRectF squareOf(const QSize& size)
{
    const qreal side = std::min(size.width(), size.height());
    return QRectF((size.width() - side) / 2, (size.height() - side) / 2, side, side);
}
} // namespace

// Bound to references (qMin, QCOMPARE): C++11 wants them defined once.
constexpr int AirCircleRecording::largestSide;

AirCircleRecording::AirCircleRecording(QWidget* covered_)
    : QWidget(covered_ ? covered_->parentWidget() : nullptr)
    , covered{covered_}
{
    setObjectName(QStringLiteral("circleRecording"));
    setAttribute(Qt::WA_NoSystemBackground);
    AirPaint::followTheme(this);
    switchCamera = new AirIconButton(QStringLiteral("refresh"), this);
    switchCamera->setObjectName(QStringLiteral("circleSwitchCamera"));
    switchCamera->hide();
    connect(switchCamera, &AirIconButton::clicked, this, &AirCircleRecording::switchCameraRequested);
    AirCirclePlayer& player = AirCirclePlayer::instance();
    connect(&player, &AirCirclePlayer::changed, this, [this](const QString& path) {
        if (shownStage == Stage::Preview && path == preview) {
            update();
        }
    });
    connect(&player, &AirCirclePlayer::pictureChanged, this, [this](const QString& path) {
        if (shownStage == Stage::Preview && path == preview) {
            update();
        }
    });
    connect(&player, &AirCirclePlayer::playedToEnd, this, &AirCircleRecording::loopPreview);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirCircleRecording::restyle);
    if (covered) {
        covered->installEventFilter(this);
    }
    restyle();
    follow();
}

AirCircleRecording::~AirCircleRecording()
{
    if (!preview.isEmpty()) {
        AirCirclePlayer::instance().stop(preview);
    }
}

void AirCircleRecording::setStage(Stage stage_)
{
    if (shownStage == stage_) {
        return;
    }
    const Stage before = shownStage;
    shownStage = stage_;
    if (before == Stage::Preview && !preview.isEmpty()) {
        AirCirclePlayer::instance().stop(preview);
    }
    if (shownStage == Stage::Preview && !preview.isEmpty()) {
        AirCirclePlayer::instance().toggle(preview, QByteArray(), false);
    }
    place();
    update();
}

AirCircleRecording::Stage AirCircleRecording::stage() const
{
    return shownStage;
}

void AirCircleRecording::setLocked(bool locked_)
{
    locked = locked_;
    place();
}

void AirCircleRecording::setCanSwitchCamera(bool can)
{
    canSwitch = can;
    place();
}

void AirCircleRecording::setPicture(const QImage& picture_)
{
    picture = picture_;
    if (shownStage == Stage::Waiting && !picture.isNull()) {
        shownStage = Stage::Recording;
        place();
    }
    update();
}

void AirCircleRecording::setProgress(double share)
{
    progress = std::min(1.0, std::max(0.0, share));
    update();
}

void AirCircleRecording::setPreview(const QString& path)
{
    if (preview == path) {
        return;
    }
    if (!preview.isEmpty()) {
        AirCirclePlayer::instance().stop(preview);
    }
    preview = path;
    if (shownStage == Stage::Preview && !preview.isEmpty()) {
        AirCirclePlayer::instance().toggle(preview, QByteArray(), false);
    }
    update();
}

QString AirCircleRecording::previewPath() const
{
    return preview;
}

QRectF AirCircleRecording::circleRect() const
{
    // As large as fits with room for the button under it, at most 320 across.
    const qreal margin = Space::s16;
    const qreal buttonRoom = switchCamera->sizeHint().height() + Space::s12;
    const qreal fits = std::min<qreal>(width() - 2 * margin, height() - 2 * margin - buttonRoom);
    const qreal side = std::max<qreal>(0, std::min<qreal>(largestSide, fits));
    const QPointF middle(width() / 2.0, (height() - buttonRoom) / 2.0);
    return QRectF(middle.x() - side / 2, middle.y() - side / 2, side, side);
}

double AirCircleRecording::ringShare() const
{
    if (shownStage == Stage::Preview) {
        const AirCirclePlayer& player = AirCirclePlayer::instance();
        const qint64 length = player.lengthMs(preview);
        return length > 0 ? std::min(1.0, static_cast<double>(player.positionMs(preview)) / length)
                          : 0;
    }
    return progress;
}

bool AirCircleRecording::drawsMirrored() const
{
    return shownStage != Stage::Preview;
}

bool AirCircleRecording::showsSwitchCamera() const
{
    return !switchCamera->isHidden();
}

bool AirCircleRecording::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == covered
        && (event->type() == QEvent::Resize || event->type() == QEvent::Move
            || event->type() == QEvent::Show)) {
        follow();
    }
    return QWidget::eventFilter(watched, event);
}

void AirCircleRecording::follow()
{
    if (!covered) {
        return;
    }
    setGeometry(covered->geometry());
    raise();
}

void AirCircleRecording::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    place();
}

void AirCircleRecording::place()
{
    const bool shown = locked && canSwitch && shownStage != Stage::Preview;
    switchCamera->setVisible(shown);
    const QSize hint = switchCamera->sizeHint();
    const QRectF circle = circleRect();
    switchCamera->setGeometry(qRound(circle.center().x() - hint.width() / 2.0),
                              qRound(circle.bottom() + Space::s12), hint.width(), hint.height());
}

void AirCircleRecording::loopPreview(const QString& changed)
{
    if (shownStage != Stage::Preview || changed != preview || preview.isEmpty()) {
        return;
    }
    // Again from its start, after the player has settled at rest.
    const QString path = preview;
    QTimer::singleShot(0, this, [this, path] {
        if (shownStage == Stage::Preview && preview == path) {
            AirCirclePlayer::instance().toggle(path, QByteArray(), false);
        }
    });
}

void AirCircleRecording::restyle()
{
    const QString name = AirStrings::text(Text::CircleSwitchCamera);
    switchCamera->setToolTip(name);
    switchCamera->setAccessibleName(name);
    update();
}

void AirCircleRecording::mousePressEvent(QMouseEvent* event)
{
    // The dimmed conversation takes no clicks while a circle is recorded.
    event->accept();
}

void AirCircleRecording::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    painter.fillRect(rect(), air().color(Color::Scrim));

    const QRectF circle = circleRect();
    if (circle.width() <= 0) {
        return;
    }
    QImage shown = picture;
    if (shownStage == Stage::Preview) {
        shown = AirCirclePlayer::instance().picture(preview);
        if (shown.isNull()) {
            shown = picture;
        }
    }
    QPainterPath disc;
    disc.addEllipse(circle);
    painter.save();
    painter.setClipPath(disc);
    painter.fillRect(circle, air().color(Color::Sunken));
    if (!shown.isNull()) {
        if (drawsMirrored()) {
            // The live camera as a mirror shows it; the file and its preview are not mirrored.
            painter.translate(circle.center().x() * 2, 0);
            painter.scale(-1, 1);
        }
        painter.drawImage(circle, shown, squareOf(shown.size()));
    }
    painter.restore();

    // The ring of the minute, or of the preview playing: accent, 3 wide, from the top clockwise.
    const qreal half = Air::VideoMessage::ringWidth / 2.0;
    const QRectF ring = circle.adjusted(-half - Space::s2, -half - Space::s2, half + Space::s2,
                                        half + Space::s2);
    // Its track in the colour of the surface, so the share stands out on the dimmed conversation.
    painter.setBrush(Qt::NoBrush);
    painter.setPen(QPen(air().color(Color::Surface), Air::VideoMessage::ringWidth));
    painter.drawEllipse(ring);
    QPen pen(air().color(Color::Accent), Air::VideoMessage::ringWidth);
    pen.setCapStyle(Qt::RoundCap);
    painter.setPen(pen);
    painter.drawArc(ring, 90 * 16, -qRound(ringShare() * 360 * 16));

    // Switch camera stands on a disc of the surface, as the controls over a picture do.
    if (!switchCamera->isHidden()) {
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::Surface));
        painter.drawEllipse(QRectF(switchCamera->geometry()));
    }
}
