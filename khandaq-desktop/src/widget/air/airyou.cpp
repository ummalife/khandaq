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

#include "airyou.h"

#include "src/core/core.h"
#include "src/core/toxid.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airmodel.h"
#include "src/model/links/links.h"
#include "src/model/names/namerules.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/spaces.h"
#include "src/widget/air/airbackup.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airownname.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/contentlayout.h"
#include "src/widget/form/setpassworddialog.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QBoxLayout>
#include <QClipboard>
#include <QDesktopServices>
#include <QDir>
#include <QFileDialog>
#include <QFileInfo>
#include <QFocusEvent>
#include <QGridLayout>
#include <QImageReader>
#include <QInputDialog>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QPainter>
#include <QPainterPath>
#include <QPointer>
#include <QScrollArea>
#include <QStyle>
#include <QTextCursor>
#include <QTextEdit>
#include <QTimer>
#include <QUrl>
#include <QWindow>
#include <QtMath>

#include <algorithm>
#include <functional>
#include <initializer_list>
#include <iterator>
#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
/**
 * KHANDAQ (task 18, D8): the name the QR code is saved under at first: the profile's, or in the second space, whose
 * profile is named by the path of its folder, the app's.
 */
QString fileBaseOf(const IProfileInfo& info)
{
    return Spaces::isSpaceName(info.getProfileName()) ? QStringLiteral("Khandaq") : info.getProfileName();
}

const AirStyle& air()
{
    return AirStyle::instance();
}

/** Pixels a module takes in the picture Copy QR code and Save QR code give, 540 a side. */
constexpr int qrPictureModule = 12;
/** The words of a tile take two lines at most, under its glyph. */
constexpr int tileLines = 2;
/** The tiles want this much width each, so that in one row they share it evenly. */
constexpr int tileWidth = Space::s64 + Space::s32;
/** The opening quote of the status card, at the start edge in either direction. */
constexpr ushort quoteLeftToRight = 0x201C;
constexpr ushort quoteRightToLeft = 0x201D;

const char roleProperty[] = "airRole";
const char colorProperty[] = "airColor";
/** A label that keeps its own alignment: the words of the QR card, the error under the name. */
const char ownAlignmentProperty[] = "airOwnAlignment";

/** A label in a role of the type scale; restyle() colours it again from what it keeps. */
QLabel* makeLabel(TextRole role, Color color, QWidget* parent, bool wrap = true)
{
    auto* const label = new QLabel(parent);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(wrap);
    label->setProperty(roleProperty, static_cast<int>(role));
    label->setProperty(colorProperty, static_cast<int>(color));
    label->setFont(air().font(role));
    AirPaint::textColor(label, air().color(color));
    return label;
}

/** kq-plate: the sunken ground of a card, without a frame. */
class Plate : public QWidget
{
public:
    explicit Plate(QWidget* parent)
        : QWidget(parent)
    {
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::Sunken));
        painter.drawRoundedRect(rect(), Radius::card, Radius::card);
    }
};

/**
 * KHANDAQ (task 20): the card of the status, on the surface with a hairline; a press anywhere on it
 * puts the caret in the status.
 */
class SurfaceCard : public QWidget
{
public:
    SurfaceCard(QWidget* parent, std::function<void()> onPress_)
        : QWidget(parent)
        , onPress{std::move(onPress_)}
    {
        setCursor(Qt::IBeamCursor);
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        AirPaint::box(painter, QRectF(rect()), Radius::card, air().color(Color::Surface),
                      air().color(Color::Line));
    }
    void mousePressEvent(QMouseEvent* event) override
    {
        onPress();
        QWidget::mousePressEvent(event);
    }

private:
    std::function<void()> onPress;
};

/**
 * KHANDAQ (task 20): Details as a row that opens and closes what it holds: its words and a chevron
 * that turns while it is open.
 */
class Disclosure : public QAbstractButton
{
public:
    explicit Disclosure(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCheckable(true);
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setAttribute(Qt::WA_Hover);
        setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        const QFontMetrics metrics(air().font(TextRole::Label));
        return QSize(Space::s8 + metrics.horizontalAdvance(text()) + Space::s6 + Size::iconSmall
                         + Space::s8,
                     Size::chip);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        if (underMouse() || isDown()) {
            AirPaint::box(painter, QRectF(rect()), Radius::control, air().color(Color::Sunken),
                          QColor());
        }
        const QFont font = air().font(TextRole::Label);
        const QFontMetrics metrics(font);
        const int words = metrics.horizontalAdvance(text());
        painter.setFont(font);
        painter.setPen(air().color(Color::Ink2));
        const QRect wordsRect =
            QStyle::visualRect(layoutDirection(), rect(), QRect(Space::s8, 0, words, height()));
        painter.drawText(wordsRect, Qt::AlignVCenter | Qt::AlignLeading | Qt::TextSingleLine, text());
        const QRect glyphRect = QStyle::visualRect(
            layoutDirection(), rect(),
            QRect(Space::s8 + words + Space::s6, (height() - Size::iconSmall) / 2, Size::iconSmall,
                  Size::iconSmall));
        const QPixmap glyph = air().icon(QStringLiteral("chevron-down"), air().color(Color::Ink2),
                                         Size::iconSmall, devicePixelRatioF());
        painter.save();
        painter.translate(QRectF(glyphRect).center());
        painter.rotate(isChecked() ? 180 : 0);
        painter.drawPixmap(QPointF(-Size::iconSmall / 2.0, -Size::iconSmall / 2.0), glyph);
        painter.restore();
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, QRectF(rect()), Radius::control);
        }
    }
};

/** A row of buttons stands one under another when the buttons do not fit in width side by side. */
void fitRow(QBoxLayout* row, int width)
{
    int needed = 0;
    int shown = 0;
    for (int i = 0; i < row->count(); ++i) {
        QWidget* const widget = row->itemAt(i)->widget();
        if (widget && !widget->isHidden()) {
            needed += widget->sizeHint().width();
            ++shown;
        }
    }
    needed += std::max(0, shown - 1) * row->spacing();
    row->setDirection(needed <= width ? QBoxLayout::LeftToRight : QBoxLayout::TopToBottom);
}

/** KHANDAQ (links, task 11): text on the clipboard, and on the selection where there is one. */
void copyText(const QString& text)
{
    QClipboard* const clipboard = QApplication::clipboard();
    clipboard->setText(text, QClipboard::Clipboard);
    if (clipboard->supportsSelection()) {
        clipboard->setText(text, QClipboard::Selection);
    }
}

/** A row of buttons at the start edge, Copy ID and Copy QR code say. */
QBoxLayout* buttonRow(std::initializer_list<AirButton*> buttons)
{
    auto* const row = new QBoxLayout(QBoxLayout::LeftToRight);
    row->setSpacing(Space::s8);
    for (AirButton* const button : buttons) {
        row->addWidget(button, 0, Qt::AlignLeading);
    }
    row->addStretch(1);
    return row;
}

/**
 * Where to save a file: the dialog of the system, over window, with suffix added to a name typed
 * without it, so the file opens with what made it.
 */
QString askSavePath(QWidget* window, const QString& title, const QString& path,
                    const QString& filter, const QString& suffix)
{
    QFileDialog dialog(window, title, path, filter);
    dialog.setAcceptMode(QFileDialog::AcceptSave);
    dialog.setDefaultSuffix(suffix);
    if (dialog.exec() != QDialog::Accepted) {
        return QString();
    }
    return dialog.selectedFiles().value(0);
}

/**
 * Whether words fit width: no word wider than it and, wrapped, lines lines at most. A text without
 * spaces (Chinese) breaks between its letters, so only its lines count.
 */
bool wordsFit(const QString& words, const QFont& font, int width, int lines)
{
    if (width <= 0) {
        return false;
    }
    const QFontMetrics metrics(font);
    if (words.contains(QLatin1Char(' '))) {
        // split() and skipping the empty words rather than SkipEmptyParts, which moved in Qt 5.14.
        for (const QString& word : words.split(QLatin1Char(' '))) {
            if (!word.isEmpty() && metrics.horizontalAdvance(word) > width) {
                return false;
            }
        }
    }
    const int height =
        metrics.boundingRect(QRect(0, 0, width, QWIDGETSIZE_MAX), Qt::TextWordWrap, words).height();
    return height <= lines * metrics.lineSpacing();
}
} // namespace

// ---- AirQrCard ----

AirQrCard::AirQrCard(QWidget* parent)
    : QWidget(parent)
    , side{Size::qrCompact}
{
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    // A QR code is never mirrored: it reads the same in every language.
    setLayoutDirection(Qt::LeftToRight);
}

void AirQrCard::setCode(const Air::QrModules& modules_)
{
    modules = modules_;
    updateGeometry();
    update();
}

const Air::QrModules& AirQrCard::code() const
{
    return modules;
}

void AirQrCard::setSide(int side_)
{
    side = side_;
    updateGeometry();
    update();
}

int AirQrCard::modulePixels(int modules, int sidePixels)
{
    const int span = modules + 2 * Air::qrQuietModules;
    return std::max(1, sidePixels / std::max(1, span));
}

QSize AirQrCard::sizeHint() const
{
    // A code that needs more modules than the side holds at qr-module-min grows instead of shrinking.
    const int least = (modules.side + 2 * Air::qrQuietModules) * Size::qrModuleMin;
    const int wanted = std::max(side, least);
    return QSize(wanted, wanted);
}

QImage AirQrCard::picture(qreal devicePixelRatio) const
{
    QImage image(QSize(qCeil(width() * devicePixelRatio), qCeil(height() * devicePixelRatio)),
                 QImage::Format_ARGB32_Premultiplied);
    image.setDevicePixelRatio(devicePixelRatio);
    image.fill(Qt::transparent);
    QPainter painter(&image);
    paintCard(painter, devicePixelRatio);
    return image;
}

void AirQrCard::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    paintCard(painter, devicePixelRatioF());
}

void AirQrCard::paintCard(QPainter& painter, qreal devicePixelRatio) const
{
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    painter.setBrush(air().color(Color::FixedWhite));
    painter.drawRoundedRect(rect(), Radius::card, Radius::card);
    if (modules.side <= 0) {
        return;
    }
    // Whole device pixels a module, so no module blurs into the next at any scale; the quiet zone
    // and the margin round it take the rest (DESIGN-my-profile.md 4.2).
    const int widthPixels = qFloor(width() * devicePixelRatio);
    const int heightPixels = qFloor(height() * devicePixelRatio);
    const int module = modulePixels(modules.side, std::min(widthPixels, heightPixels));
    const int left = (widthPixels - module * modules.side) / 2;
    const int top = (heightPixels - module * modules.side) / 2;
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing, false);
    painter.scale(1.0 / devicePixelRatio, 1.0 / devicePixelRatio);
    painter.setBrush(air().color(Color::FixedBlack));
    for (int y = 0; y < modules.side; ++y) {
        for (int x = 0; x < modules.side; ++x) {
            if (modules.isDark(x, y)) {
                painter.drawRect(left + x * module, top + y * module, module, module);
            }
        }
    }
    painter.restore();
}

// ---- AirYouPhoto ----

AirYouPhoto::AirYouPhoto(QWidget* parent)
    : QAbstractButton(parent)
    , side{Space::s64}
    , radius{Radius::card}
{
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::StrongFocus);
    AirPaint::followTheme(this);
}

void AirYouPhoto::setPerson(const QString& name_, const QPixmap& photo_)
{
    name = name_;
    photo = photo_;
    update();
}

bool AirYouPhoto::hasPhoto() const
{
    return !photo.isNull();
}

void AirYouPhoto::setOffersPhoto(bool offers)
{
    offersPhoto = offers;
    update();
}

void AirYouPhoto::setSide(int side_, int radius_)
{
    side = side_;
    radius = radius_;
    updateGeometry();
    update();
}

void AirYouPhoto::setStateDot(Color color)
{
    dotColor = static_cast<int>(color);
    update();
}

QSize AirYouPhoto::sizeHint() const
{
    return QSize(side, side);
}

void AirYouPhoto::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    const QRectF tile(rect());
    QPainterPath shape;
    shape.addRoundedRect(tile, radius, radius);

    if (!photo.isNull()) {
        // The photo fills the tile from its middle, as in the "you" block.
        const qreal dpr = devicePixelRatioF();
        QPixmap scaled = photo.scaled(QSize(qRound(width() * dpr), qRound(height() * dpr)),
                                      Qt::KeepAspectRatioByExpanding, Qt::SmoothTransformation);
        scaled.setDevicePixelRatio(dpr);
        const QSizeF shown = QSizeF(scaled.size()) / dpr;
        painter.save();
        painter.setClipPath(shape);
        painter.drawPixmap(QPointF((width() - shown.width()) / 2.0, (height() - shown.height()) / 2.0),
                           scaled);
        if (hovered || isDown()) {
            painter.fillPath(shape, air().color(Color::Scrim));
        }
        painter.restore();
        AirPaint::box(painter, tile, radius, QColor(), air().color(Color::Line));
    } else if (offersPhoto) {
        // A place for a photo that can stay empty: quiet, and darker under the pointer.
        const bool active = hovered || isDown();
        AirPaint::box(painter, tile, radius, air().color(Color::Sunken),
                      air().color(active ? Color::LineStrong : Color::Line));
        const int icon = Size::icon;
        const QPixmap glyph = air().icon(QStringLiteral("plus"),
                                         air().color(active ? Color::Ink : Color::Ink2), icon,
                                         devicePixelRatioF());
        painter.drawPixmap(QPointF((width() - icon) / 2.0, (height() - icon) / 2.0), glyph);
    } else {
        // Your own tile is ink, as in the "you" block, and answers the pointer as an ink button.
        const Color ground = isDown() ? Color::InkPressed : hovered ? Color::InkHover : Color::Ink;
        painter.fillPath(shape, air().color(ground));
        QFont font = air().font(TextRole::Caption);
        font.setWeight(QFont::DemiBold);
        // Air fonts are sized in points, so the scale of the tile goes on the point size.
        font.setPointSizeF(font.pointSizeF() * side / static_cast<qreal>(Size::tileDesk));
        painter.setFont(font);
        painter.setPen(air().color(Color::OnInk));
        painter.drawText(rect(), Qt::AlignCenter, Air::initials(name));
    }
    if (dotColor >= 0) {
        // The state of your node at the bottom end corner, in a ring of the ground of the page.
        const int ring = Size::iconSmall + 2 * qRound(Stroke::focus);
        const QRect ringRect = QStyle::visualRect(
            layoutDirection(), rect(), QRect(width() - ring, height() - ring, ring, ring));
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::Bg));
        painter.drawEllipse(ringRect);
        painter.setBrush(air().color(static_cast<Color>(dotColor)));
        const qreal inset = Stroke::focus;
        painter.drawEllipse(QRectF(ringRect).adjusted(inset, inset, -inset, -inset));
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, tile, radius);
    }
}

void AirYouPhoto::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirYouPhoto::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

// ---- AirYouTile ----

AirYouTile::AirYouTile(const QString& iconName_, QWidget* parent)
    : QAbstractButton(parent)
    , iconName{iconName_}
{
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::StrongFocus);
    setAttribute(Qt::WA_Hover);
    QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Fixed);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
    AirPaint::followTheme(this);
}

void AirYouTile::setDanger(bool danger_)
{
    danger = danger_;
    update();
}

void AirYouTile::setWide(bool wide_)
{
    if (wide != wide_) {
        wide = wide_;
        updateGeometry();
        update();
    }
}

bool AirYouTile::isWide() const
{
    return wide;
}

bool AirYouTile::fitsUpright(int width) const
{
    return wordsFit(text(), air().font(TextRole::Caption), width - 2 * Space::s8, tileLines);
}

QRect AirYouTile::wordsRect(int width) const
{
    const QFontMetrics metrics(air().font(TextRole::Caption));
    if (!wide) {
        return QRect(Space::s8, Space::s12 + Size::tilePhone + Space::s8, width - 2 * Space::s8,
                     tileLines * metrics.lineSpacing());
    }
    const int start = Space::s12 + Size::tilePhone + Space::s12;
    const int room = std::max(1, width - start - Space::s12);
    const int words =
        metrics.boundingRect(QRect(0, 0, room, QWIDGETSIZE_MAX), Qt::TextWordWrap, text()).height();
    return QRect(start, Space::s12, room, std::max(Size::tilePhone, words));
}

bool AirYouTile::hasHeightForWidth() const
{
    return true;
}

int AirYouTile::heightForWidth(int width) const
{
    const QRect words = wordsRect(width);
    return words.bottom() + 1 + Space::s12;
}

QSize AirYouTile::sizeHint() const
{
    // Every tile wants the same width, so a row of them shares the room evenly.
    const int width = wide ? Size::listColumn : tileWidth;
    return QSize(width, heightForWidth(width));
}

QSize AirYouTile::minimumSizeHint() const
{
    return QSize(Size::tilePhone + 2 * Space::s8, Size::tilePhone + 2 * Space::s12);
}

void AirYouTile::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const bool active = isEnabled() && (hovered || isDown());
    AirPaint::box(painter, QRectF(rect()), Radius::card,
                  air().color(isDown() ? Color::Sunken : Color::Surface),
                  air().color(active ? Color::LineStrong : Color::Line));

    // The round glyph: over the words, or at the start of them in one column.
    const QRect circle =
        wide ? QStyle::visualRect(layoutDirection(), rect(),
                                  QRect(Space::s12, (height() - Size::tilePhone) / 2, Size::tilePhone,
                                        Size::tilePhone))
             : QRect((width() - Size::tilePhone) / 2, Space::s12, Size::tilePhone, Size::tilePhone);
    painter.setPen(Qt::NoPen);
    painter.setBrush(air().color(danger ? Color::DangerSoft : Color::Sunken));
    painter.drawEllipse(circle);
    const Color glyphColor = !isEnabled() ? Color::Ink3 : danger ? Color::Danger : Color::Ink;
    const QPixmap glyph =
        air().icon(iconName, air().color(glyphColor), Size::icon, devicePixelRatioF());
    painter.drawPixmap(QPointF(circle.x() + (Size::tilePhone - Size::icon) / 2.0,
                               circle.y() + (Size::tilePhone - Size::icon) / 2.0),
                       glyph);

    painter.setFont(air().font(TextRole::Caption));
    painter.setPen(air().color(isEnabled() ? Color::Ink : Color::Ink3));
    const QRect words = wordsRect(width());
    if (wide) {
        const QRect shown = QStyle::visualRect(
            layoutDirection(), rect(),
            QRect(words.x(), (height() - words.height()) / 2, words.width(), words.height()));
        const int flags = static_cast<int>(QStyle::visualAlignment(
                              layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter))
                          | Qt::TextWordWrap;
        painter.drawText(shown, flags, text());
    } else {
        painter.drawText(words, Qt::AlignHCenter | Qt::AlignTop | Qt::TextWordWrap, text());
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), Radius::card);
    }
}

void AirYouTile::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirYouTile::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

void AirYouTile::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange || event->type() == QEvent::FontChange) {
        updateGeometry();
    }
    QAbstractButton::changeEvent(event);
}

// ---- AirPresencePill ----

AirPresencePill::AirPresencePill(QWidget* parent)
    : QAbstractButton(parent)
{
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::StrongFocus);
    setAttribute(Qt::WA_Hover);
    setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
    AirPaint::followTheme(this);
    setState(network);
}

void AirPresencePill::setState(Air::NetworkState state)
{
    network = state;
    // Short words: online, connecting or offline; how the node is linked stands in Details.
    setText(AirStrings::presenceText(state));
    setAccessibleName(text());
    updateGeometry();
    update();
}

Air::NetworkState AirPresencePill::state() const
{
    return network;
}

Color AirPresencePill::dotColor(Air::NetworkState state)
{
    switch (state) {
    case Air::NetworkState::Direct:
    case Air::NetworkState::Relay:
        return Color::Live;
    case Air::NetworkState::Connecting:
    case Air::NetworkState::Restricted:
        return Color::Ink3;
    case Air::NetworkState::Offline:
        break;
    }
    return Color::Danger;
}

QSize AirPresencePill::sizeHint() const
{
    // The width of the words rounded up: the rounded advance of QFontMetrics can be a fraction short
    // of what elidedText measures, and the last letters went to "...".
    const QFontMetricsF metrics(air().font(TextRole::Label));
    return QSize(Space::s12 + Size::dot + Space::s6 + qCeil(metrics.horizontalAdvance(text()))
                     + Space::s12,
                 Size::chip);
}

QString AirPresencePill::shownText() const
{
    const int room = std::max(0, width() - Space::s12 - Size::dot - Space::s6 - Space::s12);
    return QFontMetrics(air().font(TextRole::Label)).elidedText(text(), Qt::ElideRight, room);
}

QSize AirPresencePill::minimumSizeHint() const
{
    return QSize(Space::s12 + Size::dot + Space::s12, Size::chip);
}

void AirPresencePill::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const bool active = hovered || isDown();
    AirPaint::box(painter, QRectF(rect()), height() / 2.0, air().color(Color::Sunken),
                  active ? air().color(Color::LineStrong) : QColor());
    const QRect dot = QStyle::visualRect(
        layoutDirection(), rect(),
        QRect(Space::s12, (height() - Size::dot) / 2, Size::dot, Size::dot));
    painter.setPen(Qt::NoPen);
    painter.setBrush(air().color(dotColor(network)));
    painter.drawEllipse(dot);

    const int start = Space::s12 + Size::dot + Space::s6;
    const int room = std::max(0, width() - start - Space::s12);
    painter.setFont(air().font(TextRole::Label));
    painter.setPen(air().color(Color::Ink2));
    const QRect words =
        QStyle::visualRect(layoutDirection(), rect(), QRect(start, 0, room, height()));
    painter.drawText(words, Qt::AlignVCenter | Qt::AlignLeading | Qt::TextSingleLine, shownText());
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), height() / 2.0);
    }
}

void AirPresencePill::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirPresencePill::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

void AirPresencePill::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LanguageChange) {
        setState(network);
    }
    QAbstractButton::changeEvent(event);
}

// ---- AirYouQrButton ----

AirYouQrButton::AirYouQrButton(QWidget* parent)
    : QAbstractButton(parent)
{
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::StrongFocus);
    setAttribute(Qt::WA_Hover);
    QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
    AirPaint::followTheme(this);
    box = new QBoxLayout(QBoxLayout::LeftToRight, this);
    box->setContentsMargins(Space::s16, Space::s16, Space::s16, Space::s16);
    box->setSpacing(Space::s16);
    auto* const words = new QVBoxLayout();
    words->setSpacing(Space::s4);
    title = makeLabel(TextRole::Heading, Color::Ink, this);
    title->setProperty(ownAlignmentProperty, true);
    hint = makeLabel(TextRole::Caption, Color::Ink2, this);
    hint->setProperty(ownAlignmentProperty, true);
    // The title and the hint together, in the middle of the height of the code.
    words->addStretch(1);
    words->addWidget(title);
    words->addWidget(hint);
    words->addStretch(1);
    box->addLayout(words, 1);
    card = new AirQrCard(this);
    box->addWidget(card, 0, Qt::AlignCenter);
    setShape(Shape::Beside);
}

AirQrCard* AirYouQrButton::code() const
{
    return card;
}

QLabel* AirYouQrButton::titleLabel() const
{
    return title;
}

QLabel* AirYouQrButton::hintLabel() const
{
    return hint;
}

void AirYouQrButton::setShape(Shape shape)
{
    current = shape;
    // The words are the first item, the code the second.
    box->setDirection(shape == Shape::Beside    ? QBoxLayout::LeftToRight
                      : shape == Shape::Upright ? QBoxLayout::BottomToTop
                                                : QBoxLayout::TopToBottom);
    const Qt::Alignment words =
        shape == Shape::Beside
            ? QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter)
            : Qt::AlignHCenter | Qt::AlignVCenter;
    title->setAlignment(words);
    hint->setAlignment(words);
    updateGeometry();
}

AirYouQrButton::Shape AirYouQrButton::shape() const
{
    return current;
}

bool AirYouQrButton::wordsFitBeside(int width) const
{
    const QSize code = card->sizeHint();
    const int room = width - 2 * Space::s16 - code.width() - box->spacing();
    if (room < Space::s64) {
        return false;
    }
    const QFontMetrics titleMetrics(title->font());
    const QFontMetrics hintMetrics(hint->font());
    const int titleLines = code.height() / titleMetrics.lineSpacing();
    if (!wordsFit(title->text(), title->font(), room, std::max(1, titleLines))) {
        return false;
    }
    const int titleHeight = titleMetrics
                                .boundingRect(QRect(0, 0, room, QWIDGETSIZE_MAX), Qt::TextWordWrap,
                                              title->text())
                                .height();
    const int hintRoom = code.height() - titleHeight - Space::s4;
    return wordsFit(hint->text(), hint->font(), room,
                    std::max(0, hintRoom / hintMetrics.lineSpacing()));
}

int AirYouQrButton::uprightWidth() const
{
    return card->sizeHint().width() + 2 * Space::s16;
}

void AirYouQrButton::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const bool active = isEnabled() && (hovered || isDown());
    AirPaint::box(painter, QRectF(rect()), Radius::card,
                  air().color(isDown() ? Color::Sunken : Color::Surface),
                  air().color(active ? Color::LineStrong : Color::Line));
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), Radius::card);
    }
}

void AirYouQrButton::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirYouQrButton::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

// ---- AirYouPage ----

constexpr int AirYouPage::besideRoom;

AirYouPage::AirYouPage(IProfileInfo& profileInfo_, QWidget* parent)
    : QWidget(parent)
    , profileInfo{profileInfo_}
{
    setObjectName(QStringLiteral("youPage"));
    askPath = [](QWidget* over, const QString& title, const QString& path, const QString& filter) {
        return askSavePath(over, title, path, filter, QStringLiteral("png"));
    };
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);
    scroller = new QScrollArea(this);
    scroller->setFrameShape(QFrame::NoFrame);
    scroller->setWidgetResizable(true);
    scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    // Tab stops on the controls of the page, which the scroller brings into view, not on itself.
    scroller->setFocusPolicy(Qt::NoFocus);
    outer->addWidget(scroller);
    content = new QWidget(scroller);
    page = new QVBoxLayout(content);
    page->setSpacing(Space::s32);
    scroller->setWidget(content);

    // KHANDAQ (task 20): the title, and More at its end edge.
    auto* const head = new QHBoxLayout();
    head->setSpacing(Space::s8);
    heading = makeLabel(TextRole::Display, Color::Ink, content);
    head->addWidget(heading, 1);
    moreButton = new AirIconButton(QStringLiteral("more"), content);
    moreButton->setObjectName(QStringLiteral("youMore"));
    head->addWidget(moreButton, 0, Qt::AlignTop);
    page->addLayout(head);

    // Who you are, your status, the four actions and the card of the code (arrange puts them).
    top = new QGridLayout();
    top->setHorizontalSpacing(Space::s32);
    top->setVerticalSpacing(Space::s24);
    page->addLayout(top);

    identity = new QWidget(content);
    auto* const identityBox = new QVBoxLayout(identity);
    identityBox->setContentsMargins(0, 0, 0, 0);
    identityBox->setSpacing(Space::s16);
    auto* const who = new QVBoxLayout();
    who->setSpacing(Space::s8);
    photoButton = new AirYouPhoto(identity);
    photoButton->setObjectName(QStringLiteral("youPhoto"));
    photoButton->setSide(Size::avatarLarge, Radius::sheet);
    who->addWidget(photoButton, 0, Qt::AlignHCenter);
    // The name in large type under the photo, the edit glyph right after it.
    auto* const nameRow = new QHBoxLayout();
    nameRow->setSpacing(Space::s4);
    nameRow->addStretch(1);
    nameField = new AirTextField(AirTextField::Kind::Line, identity);
    nameField->setObjectName(QStringLiteral("youName"));
    nameField->setTextRole(TextRole::Display);
    nameField->setQuietAtRest(true);
    nameField->setHugsText(true);
    nameRow->addWidget(nameField);
    nameEdit = new AirIconButton(QStringLiteral("edit"), identity);
    nameEdit->setObjectName(QStringLiteral("youEditName"));
    // The field itself takes the focus from the keyboard; the glyph is for the pointer.
    nameEdit->setFocusPolicy(Qt::NoFocus);
    nameRow->addWidget(nameEdit, 0, Qt::AlignVCenter);
    nameRow->addStretch(1);
    who->addLayout(nameRow);
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): what is wrong with the name, under it.
    nameError = makeLabel(TextRole::Caption, Color::Danger, identity);
    nameError->setObjectName(QStringLiteral("youNameError"));
    nameError->setProperty(ownAlignmentProperty, true);
    nameError->setAlignment(Qt::AlignHCenter | Qt::AlignTop);
    nameError->hide();
    who->addWidget(nameError);
    nameCheck = new AirNameCheck([this] { return nameField->text(); },
                                 [this](const Names::Verdict& verdict) {
                                     // An emptied field takes the name back: no error.
                                     const bool wrong = !verdict.valid
                                                        && !nameField->text().trimmed().isEmpty();
                                     nameError->setText(wrong ? Names::errorText(verdict)
                                                              : QString());
                                     nameError->setVisible(wrong);
                                     nameField->setInvalid(wrong);
                                 },
                                 this);
    presence = new AirPresencePill(identity);
    presence->setObjectName(QStringLiteral("youPresence"));
    who->addWidget(presence, 0, Qt::AlignHCenter);
    identityBox->addLayout(who);

    // The status on a card of its own, after an opening quote.
    statusCard = new SurfaceCard(identity, [this] { edit(Field::Status); });
    statusCard->setObjectName(QStringLiteral("youStatusCard"));
    auto* const statusRow = new QHBoxLayout(statusCard);
    statusRow->setContentsMargins(Space::s16, Space::s8, Space::s8, Space::s8);
    statusRow->setSpacing(Space::s4);
    statusQuote = makeLabel(TextRole::Display, Color::Ink3, statusCard, false);
    statusRow->addWidget(statusQuote, 0, Qt::AlignTop);
    statusField = new AirTextField(AirTextField::Kind::Line, statusCard);
    statusField->setObjectName(QStringLiteral("youStatus"));
    statusField->setQuietAtRest(true);
    statusRow->addWidget(statusField, 1);
    statusEdit = new AirIconButton(QStringLiteral("edit"), statusCard);
    statusEdit->setObjectName(QStringLiteral("youEditStatus"));
    statusEdit->setFocusPolicy(Qt::NoFocus);
    statusRow->addWidget(statusEdit, 0, Qt::AlignTop);
    identityBox->addWidget(statusCard);
    identityBox->addStretch(1);

    // The four actions. KHANDAQ (links, task 11): the code holds your link: Share profile with the
    // invitation and the code itself (the desktop has no share sheet of its own), Copy link, Copy
    // ID; KHANDAQ (task 20, F2): Reset link, the one change of the antispam, in the danger colours.
    tiles = new QWidget(content);
    tileGrid = new QGridLayout(tiles);
    tileGrid->setContentsMargins(0, 0, 0, 0);
    tileGrid->setSpacing(Space::s8);
    shareButton = new AirYouTile(QStringLiteral("share"), tiles);
    shareButton->setObjectName(QStringLiteral("youShare"));
    copyLinkButton = new AirYouTile(QStringLiteral("link"), tiles);
    copyLinkButton->setObjectName(QStringLiteral("youCopyLink"));
    copyIdButton = new AirYouTile(QStringLiteral("copy"), tiles);
    copyIdButton->setObjectName(QStringLiteral("youCopyId"));
    resetLinkButton = new AirYouTile(QStringLiteral("refresh"), tiles);
    resetLinkButton->setObjectName(QStringLiteral("youResetLink"));
    resetLinkButton->setDanger(true);

    // The card of the code: qr-compact, the whole code a press away.
    qrButton = new AirYouQrButton(content);
    qrButton->setObjectName(QStringLiteral("youQrCard"));
    qrButton->code()->setObjectName(QStringLiteral("youQr"));

    // Details, closed at first: how our node is linked, in the words of the Link row of Settings,
    // Network, in the direction of the interface; then the ID in its three named parts, left to
    // right in every language.
    auto* const details = new QVBoxLayout();
    details->setSpacing(Space::s8);
    detailsButton = new Disclosure(content);
    detailsButton->setObjectName(QStringLiteral("youDetails"));
    details->addWidget(detailsButton, 0, Qt::AlignLeading);
    idPlate = new Plate(content);
    idPlate->setObjectName(QStringLiteral("youId"));
    auto* const plateColumn = new QVBoxLayout(idPlate);
    plateColumn->setContentsMargins(Space::s16, Space::s16, Space::s16, Space::s16);
    plateColumn->setSpacing(Space::s12);
    auto* const connection = new QVBoxLayout();
    connection->setSpacing(Space::s4);
    connectionTitle = makeLabel(TextRole::Caption, Color::Ink3, idPlate, false);
    connectionValue = makeLabel(TextRole::Body, Color::Ink, idPlate);
    connectionValue->setObjectName(QStringLiteral("youConnection"));
    connection->addWidget(connectionTitle);
    connection->addWidget(connectionValue);
    plateColumn->addLayout(connection);
    auto* const idRow = new QWidget(idPlate);
    idRow->setLayoutDirection(Qt::LeftToRight);
    auto* const parts = new QHBoxLayout(idRow);
    parts->setContentsMargins(0, 0, 0, 0);
    parts->setSpacing(Space::s24);
    const char* const partNames[3] = {"youKey", "youAntispamPart", "youCheck"};
    for (int i = 0; i < 3; ++i) {
        auto* const part = new QVBoxLayout();
        part->setSpacing(Space::s4);
        partTitles[i] = makeLabel(TextRole::Caption, Color::Ink3, idRow, false);
        partValues[i] = makeLabel(TextRole::Mono, Color::Ink, idRow, false);
        partValues[i]->setObjectName(QLatin1String(partNames[i]));
        partValues[i]->setTextInteractionFlags(Qt::TextSelectableByMouse);
        part->addWidget(partTitles[i]);
        part->addWidget(partValues[i]);
        part->addStretch(1);
        parts->addLayout(part);
    }
    parts->addStretch(1);
    plateColumn->addWidget(idRow);
    idPlate->hide();
    details->addWidget(idPlate);
    page->addLayout(details);

    // The password the profile and its history are encrypted with.
    QVBoxLayout* const password = section(page, &passwordTitle);
    passwordText = makeLabel(TextRole::Body, Color::Ink2, content);
    passwordText->setObjectName(QStringLiteral("youPasswordText"));
    password->addWidget(passwordText);
    passwordButton = new AirButton(AirButton::Kind::Plain, content);
    passwordButton->setObjectName(QStringLiteral("youPassword"));
    passwordRemoveButton = new AirButton(AirButton::Kind::Plain, content);
    passwordRemoveButton->setObjectName(QStringLiteral("youPasswordRemove"));
    passwordActions = buttonRow({passwordButton, passwordRemoveButton});
    password->addLayout(passwordActions);

    // The file the profile is kept in on this computer.
    QVBoxLayout* const file = section(page, &fileTitle);
    fileName = makeLabel(TextRole::Body, Color::Ink, content);
    fileName->setObjectName(QStringLiteral("youFileName"));
    file->addWidget(fileName);
    fileNote = makeLabel(TextRole::Caption, Color::Ink3, content);
    file->addWidget(fileNote);
    renameButton = new AirButton(AirButton::Kind::Plain, content);
    renameButton->setObjectName(QStringLiteral("youRename"));
    exportButton = new AirButton(AirButton::Kind::Plain, content);
    exportButton->setObjectName(QStringLiteral("youExport"));
    folderButton = new AirButton(AirButton::Kind::Plain, content);
    folderButton->setObjectName(QStringLiteral("youShowFolder"));
    fileActions = buttonRow({renameButton, exportButton, folderButton});
    file->addLayout(fileActions);

    // Log out, with what it means said before it is pressed.
    auto* const logout = new QVBoxLayout();
    logout->setSpacing(Space::s8);
    logoutButton = new AirButton(AirButton::Kind::Plain, content);
    logoutButton->setObjectName(QStringLiteral("youLogout"));
    logout->addWidget(logoutButton, 0, Qt::AlignLeading);
    logoutNote = makeLabel(TextRole::Caption, Color::Ink2, content);
    logout->addWidget(logoutNote);
    page->addLayout(logout);

    // Deleting the profile, apart at the very bottom.
    page->addSpacing(Space::s48 - Space::s32);
    deleteButton = new AirButton(AirButton::Kind::Danger, content);
    deleteButton->setObjectName(QStringLiteral("youDelete"));
    page->addWidget(deleteButton, 0, Qt::AlignLeading);
    page->addStretch(1);

    connect(moreButton, &AirIconButton::clicked, this, &AirYouPage::showMoreMenu);
    connect(copyIdButton, &AirYouTile::clicked, this, [this] {
        profileInfo.copyId();
        say(AirStrings::text(Text::YouIdCopied));
    });
    connect(copyLinkButton, &AirYouTile::clicked, this, [this] {
        copyText(ownLink());
        say(AirStrings::text(Text::YouLinkCopied));
    });
    connect(shareButton, &AirYouTile::clicked, this, &AirYouPage::showShareMenu);
    connect(resetLinkButton, &AirYouTile::clicked, this, &AirYouPage::askResetLink);
    connect(qrButton, &AirYouQrButton::clicked, this, &AirYouPage::showQrFullScreen);
    connect(presence, &AirPresencePill::clicked, this, &AirYouPage::networkRequested);
    connect(photoButton, &AirYouPhoto::clicked, this, &AirYouPage::showPhotoMenu);
    connect(nameEdit, &AirIconButton::clicked, this, [this] { edit(Field::Name); });
    connect(statusEdit, &AirIconButton::clicked, this, [this] { edit(Field::Status); });
    connect(detailsButton, &QAbstractButton::toggled, this, &AirYouPage::toggleDetails);
    connect(nameField, &AirTextField::changed, this, [this] {
        keepWithin(Field::Name);
        nameFixOffered = false;
        nameCheck->typed();
    });
    connect(nameField, &AirTextField::submitted, this, [this] { commit(Field::Name); });
    connect(statusField, &AirTextField::changed, this, [this] { keepWithin(Field::Status); });
    connect(statusField, &AirTextField::submitted, this, [this] { commit(Field::Status); });
    nameField->edit()->installEventFilter(this);
    statusField->edit()->installEventFilter(this);
    connect(passwordButton, &AirButton::clicked, this, &AirYouPage::askPassword);
    connect(passwordRemoveButton, &AirButton::clicked, this, &AirYouPage::askRemovePassword);
    connect(renameButton, &AirButton::clicked, this, &AirYouPage::rename);
    connect(exportButton, &AirButton::clicked, this, &AirYouPage::exportProfile);
    connect(folderButton, &AirButton::clicked, this, [this] {
        QDesktopServices::openUrl(QUrl::fromLocalFile(profileInfo.getProfileFolder()));
    });
    connect(logoutButton, &AirButton::clicked, this, &AirYouPage::askLogout);
    connect(deleteButton, &AirButton::clicked, this, &AirYouPage::askDelete);

    profileInfo.connectTo_idChanged(this, [this](const ToxId&) { refreshId(); });
    // KHANDAQ (links, task 11): the link holds the name too.
    profileInfo.connectTo_usernameChanged(this, [this](const QString&) {
        refreshFields();
        refreshId();
    });
    profileInfo.connectTo_statusMessageChanged(this, [this](const QString&) { refreshFields(); });
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirYouPage::restyle);
    Translator::registerHandler(std::bind(&AirYouPage::retranslate, this), this);
    setNetwork(network);
    restyle();
    refresh();
    retranslate();
    alignLabels();
    // The column keeps to the measure of text, in the middle of a wide window.
    scroller->viewport()->installEventFilter(this);
}

AirYouPage::~AirYouPage()
{
    Translator::unregister(this);
}

QVBoxLayout* AirYouPage::section(QVBoxLayout* column, QLabel** title)
{
    auto* const box = new QVBoxLayout();
    box->setSpacing(Space::s8);
    *title = makeLabel(TextRole::Label, Color::Ink3, content, false);
    box->addWidget(*title);
    auto* const body = new QVBoxLayout();
    body->setSpacing(Space::s8);
    box->addLayout(body);
    column->addLayout(box);
    return body;
}

void AirYouPage::showIn(ContentLayout* contentLayout)
{
    contentLayout->setFlush(true);
    contentLayout->mainContent->layout()->addWidget(this);
    // Details are closed on every opening of the page.
    detailsButton->setChecked(false);
    show();
    refresh();
}

bool AirYouPage::isShown() const
{
    if (!isVisible()) {
        return false;
    }
    if (QWindow* const handle = window()->windowHandle()) {
        handle->alert(0);
    }
    return true;
}

void AirYouPage::refresh()
{
    refreshId();
    refreshFields();
    refreshProfile();
}

void AirYouPage::setPhoto(const QPixmap& photo)
{
    photoPixmap = photo;
    photoButton->setPerson(Names::sanitizeIncomingName(profileInfo.getUsername()), photoPixmap);
}

void AirYouPage::setNetwork(Air::NetworkState state)
{
    network = state;
    presence->setState(state);
    photoButton->setStateDot(AirPresencePill::dotColor(state));
    connectionValue->setText(AirStrings::networkLinkText(Air::NetworkReport::make(state).link));
}

void AirYouPage::paintEvent(QPaintEvent*)
{
    // KHANDAQ (task 20, F10): the ground of the theme, which the cards stand on.
    QPainter painter(this);
    painter.fillRect(rect(), air().color(Color::Bg));
}

void AirYouPage::changeEvent(QEvent* event)
{
    // The labels have taken the new direction already: Qt turns the children first.
    if (event->type() == QEvent::LayoutDirectionChange) {
        alignLabels();
        qrButton->setShape(qrButton->shape());
        statusQuote->setText(QString(QChar(layoutDirection() == Qt::RightToLeft
                                               ? quoteRightToLeft
                                               : quoteLeftToRight)));
    }
    QWidget::changeEvent(event);
}

bool AirYouPage::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == scroller->viewport() && event->type() == QEvent::Resize) {
        arrange(scroller->viewport()->width());
    }
    for (const Field which : {Field::Name, Field::Status}) {
        if (watched != fieldOf(which)->edit()) {
            continue;
        }
        if (event->type() == QEvent::FocusOut) {
            // Editing ends when the focus goes elsewhere, not while the field's own menu is open.
            // KHANDAQ (names, 30.11.2026): a name Fix offered is saved by Enter only (NAMES.md §3.5).
            if (static_cast<QFocusEvent*>(event)->reason() != Qt::PopupFocusReason
                && !(which == Field::Name && nameFixOffered)) {
                commit(which);
            }
        } else if (event->type() == QEvent::KeyPress
                   && static_cast<QKeyEvent*>(event)->key() == Qt::Key_Escape
                   && fieldOf(which)->text() != savedValue(which)) {
            // Esc takes the edit back; with nothing to take back it goes on to the window.
            revert(which);
            return true;
        }
    }
    return QWidget::eventFilter(watched, event);
}

void AirYouPage::arrange(int width)
{
    const int side = std::max(Space::s32, (width - Size::textMeasure) / 2);
    page->setContentsMargins(side, Space::s32, side, Space::s48);
    const int room = std::max(0, width - 2 * side);
    // KHANDAQ (task 20, DESIGN-my-profile.md 2.2): with room for the list column beside it, the
    // card of the code stands upright at the end of who you are, the tiles under both; else the
    // order of the phones: who you are, the tiles, the card.
    const bool beside = room >= besideRoom;
    if (static_cast<int>(beside) != besideNow) {
        besideNow = beside;
        for (QWidget* const widget : {identity, tiles, static_cast<QWidget*>(qrButton)}) {
            top->removeWidget(widget);
        }
        top->addWidget(identity, 0, 0);
        if (beside) {
            top->addWidget(qrButton, 0, 1, Qt::AlignTop);
            top->addWidget(tiles, 1, 0, 1, 2);
        } else {
            top->addWidget(tiles, 1, 0);
            top->addWidget(qrButton, 2, 0);
        }
        top->setColumnStretch(0, 1);
        top->setColumnStretch(1, 0);
    }
    if (beside) {
        qrButton->setShape(AirYouQrButton::Shape::Upright);
        qrButton->setFixedWidth(qrButton->uprightWidth());
    } else {
        qrButton->setMinimumWidth(0);
        qrButton->setMaximumWidth(QWIDGETSIZE_MAX);
        qrButton->setShape(qrButton->wordsFitBeside(room) ? AirYouQrButton::Shape::Beside
                                                          : AirYouQrButton::Shape::Stacked);
    }
    arrangeTiles(room);
    fitRow(passwordActions, room);
    fitRow(fileActions, room);
}

void AirYouPage::arrangeTiles(int room)
{
    const AirYouTile* const all[4] = {shareButton, copyLinkButton, copyIdButton, resetLinkButton};
    // One row of four when every label fits its tile, else two rows of two, else one a row.
    int columns = 1;
    for (const int tried : {4, 2}) {
        const int width = (room - (tried - 1) * tileGrid->horizontalSpacing()) / tried;
        if (std::all_of(std::begin(all), std::end(all),
                        [width](const AirYouTile* tile) { return tile->fitsUpright(width); })) {
            columns = tried;
            break;
        }
    }
    if (columns != tileColumns) {
        tileColumns = columns;
        AirYouTile* const placed[4] = {shareButton, copyLinkButton, copyIdButton, resetLinkButton};
        for (AirYouTile* const tile : placed) {
            tileGrid->removeWidget(tile);
        }
        for (int i = 0; i < 4; ++i) {
            tileGrid->addWidget(placed[i], i / columns, i % columns);
        }
        for (int column = 0; column < 4; ++column) {
            tileGrid->setColumnStretch(column, column < columns ? 1 : 0);
        }
    }
    for (AirYouTile* const tile : {shareButton, copyLinkButton, copyIdButton, resetLinkButton}) {
        tile->setWide(columns == 1);
    }
}

void AirYouPage::alignLabels()
{
    // A label lines its text up by the script of the text: a profile file named in Latin letters
    // stood at the far edge of an Arabic page. Words stand at the start edge of the interface, as
    // in New contact; inside the plate of the ID, which reads left to right, that is the left.
    for (QLabel* const label : content->findChildren<QLabel*>()) {
        if (label->property(roleProperty).isValid() && !label->property(ownAlignmentProperty).isValid()) {
            label->setAlignment(QStyle::visualAlignment(label->layoutDirection(),
                                                        Qt::AlignLeft | Qt::AlignVCenter));
        }
    }
}

void AirYouPage::retranslate()
{
    heading->setText(AirStrings::text(Text::YouPageTitle));
    moreButton->setToolTip(AirStrings::text(Text::YouMore));
    moreButton->setAccessibleName(AirStrings::text(Text::YouMore));
    qrButton->titleLabel()->setText(AirStrings::text(Text::YouQrTitle));
    qrButton->setAccessibleName(AirStrings::text(Text::YouQrTitle));
    qrButton->setAccessibleDescription(AirStrings::text(Text::YouQrOpens));
    qrButton->code()->setAccessibleName(AirStrings::text(Text::YouQr));
    copyIdButton->setText(AirStrings::text(Text::YouCopyId));
    copyLinkButton->setText(AirStrings::text(Text::YouCopyLink));
    shareButton->setText(AirStrings::text(Text::YouShare));
    resetLinkButton->setText(AirStrings::text(Text::YouResetLink));
    photoButton->setAccessibleName(AirStrings::text(Text::YouPhoto));
    photoButton->setAccessibleDescription(AirStrings::text(Text::YouPhotoHint));
    photoButton->setToolTip(AirStrings::text(Text::YouPhotoHint));
    nameField->setPlaceholder(AirStrings::text(Text::YouNamePlaceholder));
    nameField->edit()->setAccessibleName(AirStrings::text(Text::YouName));
    nameEdit->setToolTip(AirStrings::text(Text::YouEditName));
    nameEdit->setAccessibleName(AirStrings::text(Text::YouEditName));
    statusField->setPlaceholder(AirStrings::text(Text::YouStatusPlaceholder));
    statusField->edit()->setAccessibleName(AirStrings::text(Text::YouStatus));
    statusEdit->setToolTip(AirStrings::text(Text::YouEditStatus));
    statusEdit->setAccessibleName(AirStrings::text(Text::YouEditStatus));
    setNetwork(network);
    connectionTitle->setText(AirStrings::text(Text::YouConnection));
    connectionValue->setAccessibleName(AirStrings::text(Text::YouConnection));
    detailsButton->setText(AirStrings::text(Text::YouDetails));
    detailsButton->updateGeometry();
    const Text partTexts[3] = {Text::YouPartKey, Text::YouPartAntispam, Text::YouPartCheck};
    for (int i = 0; i < 3; ++i) {
        partTitles[i]->setText(AirStrings::text(partTexts[i]));
        partValues[i]->setAccessibleName(AirStrings::text(partTexts[i]));
    }
    passwordTitle->setText(AirStrings::text(Text::YouPassword));
    passwordRemoveButton->setText(AirStrings::text(Text::YouPasswordRemove));
    fileTitle->setText(AirStrings::text(Text::YouFile));
    fileNote->setText(AirStrings::text(Text::YouExportNote));
    renameButton->setText(AirStrings::text(Text::YouRename));
    exportButton->setText(AirStrings::text(Text::YouExport));
    folderButton->setText(AirStrings::text(Text::FileShowInFolder));
    logoutButton->setText(AirStrings::text(Text::YouLogout));
    deleteButton->setText(AirStrings::text(Text::YouDelete));
    refreshId();
    refreshProfile();
}

void AirYouPage::restyle()
{
    // The legacy sheet of the window paints scroll areas white; the page paints its own ground.
    scroller->setStyleSheet(QStringLiteral("QScrollArea { background: transparent; }"));
    scroller->viewport()->setAutoFillBackground(false);
    content->setAutoFillBackground(false);
    for (QLabel* const label : content->findChildren<QLabel*>()) {
        const QVariant role = label->property(roleProperty);
        if (role.isValid()) {
            label->setFont(air().font(static_cast<TextRole>(role.toInt())));
            AirPaint::textColor(label, air().color(static_cast<Color>(
                                           label->property(colorProperty).toInt())));
        }
    }
    statusQuote->setText(QString(
        QChar(layoutDirection() == Qt::RightToLeft ? quoteRightToLeft : quoteLeftToRight)));
    tileColumns = 0;
    arrange(scroller->viewport()->width());
    update();
}

void AirYouPage::refreshId()
{
    const ToxId selfId = profileInfo.getSelfId();
    // KHANDAQ (task 20, F9): before your ID exists the actions wait, and the card says so.
    const bool ready = selfId.isValid();
    for (AirYouTile* const tile : {shareButton, copyLinkButton, copyIdButton, resetLinkButton}) {
        tile->setEnabled(ready);
    }
    qrButton->setEnabled(ready);
    qrButton->hintLabel()->setText(AirStrings::text(ready ? Text::YouQrScan : Text::YouIdLoading));
    // KHANDAQ (links, task 11): your link, which a camera opens; the phones read the ID in it too.
    qrButton->code()->setCode(ready ? Air::qrModules(ownLink()) : Air::QrModules{});
    const Air::IdParts parts = Air::idParts(ready ? selfId.toString() : QString());
    const QString values[3] = {parts.key, parts.antispam, parts.check};
    for (int i = 0; i < 3; ++i) {
        partValues[i]->setText(Air::keyLines(values[i]));
        partValues[i]->setAccessibleDescription(Air::keyGroups(values[i]).join(QLatin1Char(' ')));
    }
}

void AirYouPage::refreshFields()
{
    // A field that is being edited keeps what is typed in it until the editing ends.
    for (const Field which : {Field::Name, Field::Status}) {
        if (!fieldOf(which)->edit()->hasFocus()) {
            revert(which);
        }
    }
    photoButton->setPerson(Names::sanitizeIncomingName(profileInfo.getUsername()), photoPixmap);
}

void AirYouPage::refreshProfile()
{
    const bool encrypted = profileInfo.isEncrypted();
    // KHANDAQ (task 18, D6): at level 2 the password lives under the lock, sealed as it is: it does not change there.
    const bool levelTwo = LockLevel::isOn(profileInfo.getProfileFolder(), profileInfo.getProfileName());
    passwordText->setText(AirStrings::text(levelTwo    ? Text::LockLevelTwoNoChange
                                           : encrypted ? Text::YouPasswordOn
                                                       : Text::YouPasswordOff));
    passwordButton->setText(
        AirStrings::text(encrypted ? Text::YouPasswordChange : Text::YouPasswordSet));
    passwordButton->setEnabled(!levelTwo);
    passwordRemoveButton->setEnabled(!levelTwo);
    passwordRemoveButton->setVisible(encrypted);
    logoutNote->setText(logoutMessage());
    fileName->setText(profileInfo.getProfileName() + Core::TOX_EXT);
    folderButton->setToolTip(QDir::toNativeSeparators(profileInfo.getProfileFolder()));
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.1, 13.3): the second space's password is random and kept only under its
    // PIN, its file has no name to show or change, it is deleted from Settings, Privacy, Lock, and it locks instead of
    // logging out: none of those rows is in it.
    const bool space = Spaces::isSpaceName(profileInfo.getProfileName());
    for (QWidget* const part : std::initializer_list<QWidget*>{passwordTitle, passwordText, passwordButton, fileTitle,
                                                               fileName, fileNote, renameButton, exportButton,
                                                               folderButton, logoutButton, logoutNote, deleteButton}) {
        part->setVisible(!space);
    }
    passwordRemoveButton->setVisible(encrypted && !space);
    arrange(scroller->viewport()->width());
}

void AirYouPage::keepWithin(Field which)
{
    AirTextField* const field = fieldOf(which);
    QString& typed = which == Field::Name ? typedName : typedStatus;
    const int limit = which == Field::Name ? Air::nameLimitBytes : Air::statusLimitBytes;
    const QString now = field->text();
    const Air::FittedEdit fitted = Air::fitEdit(typed, now, limit);
    if (fitted.text != now) {
        field->setText(fitted.text);
        QTextCursor cursor = field->edit()->textCursor();
        cursor.setPosition(qBound(0, fitted.caret, fitted.text.size()));
        field->edit()->setTextCursor(cursor);
    }
    typed = fitted.text;
}

void AirYouPage::commit(Field which)
{
    const QString saved = savedValue(which);
    const QString typed = fieldOf(which)->text().trimmed();
    // Nothing new to save; an emptied name takes the name back (DESIGN.md, "You on the phone").
    if (typed == saved || (which == Field::Name && typed.isEmpty())) {
        revert(which);
        return;
    }
    QString value = typed;
    if (which == Field::Name) {
        const Names::Verdict verdict = nameCheck->now();
        if (!verdict.valid) {
            return;
        }
        value = verdict.normalized;
        if (value == saved) {
            revert(which);
            return;
        }
        profileInfo.setUsername(value);
    } else {
        profileInfo.setStatusMessage(typed);
    }
    // The field shows what Tox took, which is the old value when it took nothing.
    const bool taken = savedValue(which) == value;
    revert(which);
    if (taken) {
        say(AirStrings::text(Text::YouSaved));
    }
}

void AirYouPage::revert(Field which)
{
    AirTextField* const field = fieldOf(which);
    const QString value = savedValue(which);
    if (field->text() != value) {
        field->setText(value);
    }
    (which == Field::Name ? typedName : typedStatus) = value;
    if (which == Field::Name) {
        nameFixOffered = false;
        // A name kept from before the name rules says what is wrong with it.
        if (nameCheck) {
            nameCheck->now();
        }
    }
}

void AirYouPage::offerNameFix()
{
    const QString old = savedValue(Field::Name);
    const QString suggestion = Names::sanitizeIncomingName(old);
    nameField->setText(suggestion);
    typedName = suggestion;
    nameFixOffered = true;
    nameCheck->stop();
    const QString error =
        Names::errorText(Names::validateOwnName(suggestion.isEmpty() ? suggestion : old));
    nameError->setText(error);
    nameError->setVisible(!error.isEmpty());
    nameField->setInvalid(!error.isEmpty());
    nameField->edit()->setFocus();
    nameField->edit()->moveCursor(QTextCursor::End);
}

AirTextField* AirYouPage::fieldOf(Field which) const
{
    return which == Field::Name ? nameField : statusField;
}

QString AirYouPage::savedValue(Field which) const
{
    return which == Field::Name ? profileInfo.getUsername() : profileInfo.getStatusMessage();
}

QImage AirYouPage::qrPicture() const
{
    return Air::qrImage(qrButton->code()->code(), qrPictureModule);
}

void AirYouPage::say(const QString& text)
{
    if (isVisible()) {
        AirToast::post(this, text);
    }
}

void AirYouPage::showPhotoMenu()
{
    QMenu menu(this);
    QAction* const choose = menu.addAction(AirStrings::text(Text::YouPhotoChoose));
    QAction* const remove =
        photoButton->hasPhoto() ? menu.addAction(AirStrings::text(Text::YouPhotoRemove)) : nullptr;
    // Under the photo, from its start edge. The menu runs its own loop.
    const QRect tile = photoButton->rect();
    const QPoint start = layoutDirection() == Qt::RightToLeft ? tile.bottomRight() : tile.bottomLeft();
    const QPointer<AirYouPage> self(this);
    QAction* const chosen = menu.exec(photoButton->mapToGlobal(start + QPoint(0, Space::s4)));
    if (!self || !chosen) {
        return;
    }
    if (chosen == choose) {
        choosePhoto();
    } else if (remove && chosen == remove) {
        profileInfo.removeAvatar();
    }
}

void AirYouPage::choosePhoto()
{
    QStringList patterns;
    for (const QByteArray& format : QImageReader::supportedImageFormats()) {
        patterns.append(QStringLiteral("*.") + QString::fromLatin1(format));
    }
    const QPointer<AirYouPage> self(this);
    const QString path = QFileDialog::getOpenFileName(
        window(), AirStrings::text(Text::YouPhotoChoose), QDir::homePath(),
        AirStrings::text(Text::YouPhotoFilter).arg(patterns.join(QLatin1Char(' '))));
    if (self && !path.isEmpty()) {
        applyPhoto(path);
    }
}

void AirYouPage::applyPhoto(const QString& path)
{
    switch (profileInfo.setAvatar(path)) {
    case IProfileInfo::SetAvatarResult::OK:
    case IProfileInfo::SetAvatarResult::EmptyPath:
        // The photo comes back through the "you" block once it is saved.
        return;
    case IProfileInfo::SetAvatarResult::CanNotOpen:
    case IProfileInfo::SetAvatarResult::CanNotRead:
        AirDialog::notice(this, AirStrings::text(Text::YouPhotoFailedTitle),
                          AirStrings::text(Text::YouPhotoUnreadable));
        return;
    case IProfileInfo::SetAvatarResult::TooLarge:
        AirDialog::notice(this, AirStrings::text(Text::YouPhotoFailedTitle),
                          AirStrings::text(Text::YouPhotoTooLarge));
        return;
    }
}

void AirYouPage::saveQr()
{
    const QPointer<AirYouPage> self(this);
    const QString path =
        askPath(window(), AirStrings::text(Text::YouSaveQr),
                QDir::home().filePath(fileBaseOf(profileInfo) + QStringLiteral(".png")),
                AirStrings::text(Text::YouQrFilter));
    if (self && !path.isEmpty()) {
        applySaveQr(path);
    }
}

void AirYouPage::applySaveQr(const QString& path)
{
    switch (profileInfo.saveQr(qrPicture(), path)) {
    case IProfileInfo::SaveResult::OK:
        say(AirStrings::text(Text::YouQrSaved));
        return;
    case IProfileInfo::SaveResult::EmptyPath:
        return;
    case IProfileInfo::SaveResult::NoWritePermission:
    case IProfileInfo::SaveResult::Error:
        AirDialog::notice(this, AirStrings::text(Text::YouQrSaveFailedTitle),
                          AirStrings::text(Text::YouNotWritable));
        return;
    }
}

void AirYouPage::exportProfile()
{
    askExport(this, profileInfo);
}

void AirYouPage::applyExport(const QString& path)
{
    finishExport(this, profileInfo, path);
}

void AirYouPage::askExport(QWidget* anchor, IProfileInfo& info)
{
    // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 8): the encrypted backup first, the .tox file under it.
    const QPointer<QWidget> origin(anchor);
    IProfileInfo* const target = &info;
    AirBackup::askExport(anchor, info, [origin, target] {
        if (origin) {
            askExportTox(origin, *target);
        }
    });
}

void AirYouPage::askExportTox(QWidget* anchor, IProfileInfo& info)
{
    const QPointer<QWidget> origin(anchor);
    const QString path = askSavePath(anchor->window(), AirStrings::text(Text::YouExport),
                                     QDir::home().filePath(info.getProfileName() + Core::TOX_EXT),
                                     AirStrings::text(Text::YouExportFilter), Core::TOX_EXT.mid(1));
    if (origin && !path.isEmpty()) {
        finishExport(origin, info, path);
    }
}

void AirYouPage::finishExport(QWidget* anchor, IProfileInfo& info, const QString& path)
{
    switch (info.exportProfile(path)) {
    case IProfileInfo::SaveResult::OK:
        if (anchor->isVisible()) {
            AirToast::post(anchor, AirStrings::text(Text::YouExported));
        }
        return;
    case IProfileInfo::SaveResult::EmptyPath:
        return;
    case IProfileInfo::SaveResult::NoWritePermission:
    case IProfileInfo::SaveResult::Error:
        AirDialog::notice(anchor, AirStrings::text(Text::YouExportFailedTitle),
                          AirStrings::text(Text::YouNotWritable));
        return;
    }
}

void AirYouPage::rename()
{
    const QPointer<AirYouPage> self(this);
    bool ok = false;
    const QString name = QInputDialog::getText(window(), AirStrings::text(Text::YouRenameTitle),
                                               AirStrings::text(Text::YouRenameLabel),
                                               QLineEdit::Normal, profileInfo.getProfileName(), &ok);
    if (self && ok) {
        applyRename(name);
    }
}

void AirYouPage::applyRename(const QString& name)
{
    const QString wanted = name.trimmed();
    if (wanted.isEmpty() || wanted == profileInfo.getProfileName()) {
        return;
    }
    switch (profileInfo.renameProfile(wanted)) {
    case IProfileInfo::RenameResult::OK:
        refreshProfile();
        say(AirStrings::text(Text::YouRenamed));
        return;
    case IProfileInfo::RenameResult::EmptyName:
        return;
    case IProfileInfo::RenameResult::ProfileAlreadyExists:
        AirDialog::notice(this, AirStrings::text(Text::YouRenameFailedTitle),
                          AirStrings::text(Text::YouRenameExists).arg(wanted));
        return;
    case IProfileInfo::RenameResult::Error:
        AirDialog::notice(this, AirStrings::text(Text::YouRenameFailedTitle),
                          AirStrings::text(Text::YouRenameError));
        return;
    }
}

void AirYouPage::askPassword()
{
    const QPointer<AirYouPage> self(this);
    // On the heap: the window that owns the dialog may go while it is open, and the dialog with it.
    auto* const dialog =
        new SetPasswordDialog(AirStrings::text(Text::YouPasswordNew), QString(), window());
    const QPointer<SetPasswordDialog> open(dialog);
    const int result = dialog->exec();
    if (!open) {
        return;
    }
    const QString password = dialog->getPassword();
    delete dialog;
    if (self && result == QDialog::Accepted) {
        applyNewPassword(password);
    }
}

void AirYouPage::applyNewPassword(const QString& password)
{
    // Removing the password is a question of its own, with what it means.
    if (password.isEmpty()) {
        return;
    }
    const bool done = profileInfo.setPassword(password);
    refreshProfile();
    if (done) {
        say(AirStrings::text(Text::YouPasswordChanged));
    } else {
        AirDialog::notice(this, AirStrings::text(Text::YouPasswordFailedTitle),
                          AirStrings::text(Text::YouPasswordFailedMessage));
    }
}

void AirYouPage::askRemovePassword()
{
    const QPointer<AirYouPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::YouPasswordRemoveTitle),
                       AirStrings::text(Text::YouPasswordRemoveMessage),
                       AirStrings::text(Text::YouPasswordRemoveAction), AirDialog::Verb::Danger,
                       [self] {
                           AirYouPage* const you = self.data();
                           if (!you) {
                               return;
                           }
                           const bool done = you->profileInfo.deletePassword();
                           you->refreshProfile();
                           if (done) {
                               you->say(AirStrings::text(Text::YouPasswordRemoved));
                           } else {
                               AirDialog::notice(you, AirStrings::text(Text::YouPasswordFailedTitle),
                                                 AirStrings::text(Text::YouPasswordFailedMessage));
                           }
                       });
}

void AirYouPage::askResetLink()
{
    // KHANDAQ (task 20, F2, F8): the one change of the antispam, asked in the danger colours: the
    // question names the links, the QR codes and the old ID that stop taking new requests.
    const QPointer<AirYouPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::YouResetLinkTitle),
                       AirStrings::text(Text::YouResetLinkMessage),
                       AirStrings::text(Text::YouResetLinkAction), AirDialog::Verb::Danger, [self] {
                           AirYouPage* const you = self.data();
                           if (!you) {
                               return;
                           }
                           you->profileInfo.changeNospam();
                           you->refreshId();
                           you->say(AirStrings::text(Text::YouLinkReset));
                       });
}

void AirYouPage::edit(Field which)
{
    AirTextField* const field = fieldOf(which);
    field->edit()->setFocus(Qt::OtherFocusReason);
    field->edit()->selectAll();
    AirFocus::bringIntoView(scroller, field, Space::s16);
}

void AirYouPage::toggleDetails()
{
    idPlate->setVisible(detailsButton->isChecked());
    detailsButton->setAccessibleDescription(detailsButton->isChecked() ? partValues[0]->text()
                                                                        : QString());
}

void AirYouPage::showQrFullScreen()
{
    if (!qrButton->isEnabled()) {
        return;
    }
    QWidget* const window = AirWindow::of(this);
    if (!window) {
        return;
    }
    // The largest code a whole number of pixels a module allows, up to qr-max, in the dialog's card
    // and with room under it for the name and the buttons (DESIGN-my-profile.md 4.3).
    const int card = std::min(Size::dialog, window->width() - 2 * Space::s16) - 2 * Space::s20;
    const int tall = window->height() - 4 * Space::s64;
    const int side = std::max(Size::qrCompact, std::min({Size::qrMax, card, tall}));
    auto* const holder = new QWidget();
    holder->setObjectName(QStringLiteral("youQrFull"));
    auto* const column = new QVBoxLayout(holder);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s8);
    auto* const code = new AirQrCard(holder);
    code->setObjectName(QStringLiteral("youQrFullCode"));
    code->setSide(side);
    code->setCode(qrButton->code()->code());
    code->setAccessibleName(AirStrings::text(Text::YouQr));
    column->addWidget(code, 0, Qt::AlignHCenter);
    QLabel* const name = makeLabel(TextRole::Heading, Color::Ink, holder);
    name->setText(Names::sanitizeIncomingName(profileInfo.getUsername()));
    name->setAlignment(Qt::AlignHCenter);
    column->addWidget(name);
    QLabel* const scan = makeLabel(TextRole::Caption, Color::Ink2, holder);
    scan->setText(AirStrings::text(Text::YouQrScan));
    scan->setAlignment(Qt::AlignHCenter);
    column->addWidget(scan);

    const QPointer<AirYouPage> self(this);
    // Copy QR code is the verb, Save QR code a way on, and Close puts it away (the desktop cannot
    // raise the brightness of the screen: section 4.3).
    AirDialog* const dialog = AirDialog::confirm(
        this, AirStrings::text(Text::YouQrTitle), QString(), AirStrings::text(Text::YouCopyQr),
        AirDialog::Verb::Ink, [self] {
            if (AirYouPage* const you = self.data()) {
                you->profileInfo.copyQr(you->qrPicture());
                you->say(AirStrings::text(Text::YouQrCopied));
            }
        });
    if (!dialog) {
        delete holder;
        return;
    }
    dialog->setObjectName(QStringLiteral("youQrDialog"));
    dialog->setContent(holder);
    dialog->addChoice(AirStrings::text(Text::YouSaveQr), [self] {
        if (AirYouPage* const you = self.data()) {
            you->saveQr();
        }
    });
    dialog->setCancelText(AirStrings::text(Text::Close));
}

QString AirYouPage::ownLink() const
{
    const QString id = profileInfo.getSelfId().toString();
    const QString link =
        Links::buildLink(QLatin1String(Links::personKind), id, profileInfo.getUsername());
    return link.isEmpty() ? QStringLiteral("tox:") + id : link;
}

void AirYouPage::showShareMenu()
{
    auto* const menu = new QMenu(this);
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->setObjectName(QStringLiteral("youShareMenu"));
    const auto add = [menu](const char* name, Text words) {
        QAction* const action = menu->addAction(AirStrings::text(words));
        action->setObjectName(QLatin1String(name));
        return action;
    };
    connect(add("youCopyInvitation", Text::YouCopyInvitation), &QAction::triggered, this, [this] {
        copyText(AirStrings::text(Text::YouInvitationText).arg(ownLink()));
        say(AirStrings::text(Text::YouInvitationCopied));
    });
    connect(add("youCopyQr", Text::YouCopyQr), &QAction::triggered, this, [this] {
        profileInfo.copyQr(qrPicture());
        say(AirStrings::text(Text::YouQrCopied));
    });
    connect(add("youSaveQr", Text::YouSaveQr), &QAction::triggered, this, &AirYouPage::saveQr);
    // KHANDAQ (task 20): Reset link is a tile of its own now. Under the button, from its start edge.
    const QRect button = shareButton->rect();
    const QPoint start =
        layoutDirection() == Qt::RightToLeft ? button.bottomRight() : button.bottomLeft();
    menu->popup(shareButton->mapToGlobal(start + QPoint(0, Space::s4)));
}

void AirYouPage::showMoreMenu()
{
    // KHANDAQ (task 20, F3): what the page does to you, each one also on the page itself.
    auto* const menu = new QMenu(this);
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->setObjectName(QStringLiteral("youMoreMenu"));
    const auto add = [menu](const char* name, Text words) {
        QAction* const action = menu->addAction(AirStrings::text(words));
        action->setObjectName(QLatin1String(name));
        return action;
    };
    connect(add("youMoreEditName", Text::YouEditName), &QAction::triggered, this,
            [this] { edit(Field::Name); });
    connect(add("youMoreEditStatus", Text::YouEditStatus), &QAction::triggered, this,
            [this] { edit(Field::Status); });
    // The photo menu runs a loop of its own: it opens once this one is gone.
    connect(add("youMoreChangePhoto", Text::YouChangePhoto), &QAction::triggered, this,
            [this] { QTimer::singleShot(0, this, &AirYouPage::showPhotoMenu); });
    QAction* const showQr = add("youMoreShowQr", Text::YouShowQr);
    showQr->setEnabled(qrButton->isEnabled());
    connect(showQr, &QAction::triggered, this, &AirYouPage::showQrFullScreen);
    if (!Spaces::isSpaceName(profileInfo.getProfileName())) {
        menu->addSeparator();
        connect(add("youMoreLogout", Text::YouLogout), &QAction::triggered, this, &AirYouPage::askLogout);
    }
    // Under the button, its end edge on the end edge of the button. A menu right to left stands
    // to the left of the point it is given, so the point is the far edge of the menu either way.
    const QRect button = moreButton->rect();
    const int width = menu->sizeHint().width();
    const QPoint corner = layoutDirection() == Qt::RightToLeft
                              ? button.bottomLeft() + QPoint(width, 0)
                              : button.bottomRight() - QPoint(width, 0);
    menu->popup(moreButton->mapToGlobal(corner + QPoint(0, Space::s4)));
}

void AirYouPage::askLogout()
{
    const QPointer<AirYouPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::YouLogoutTitle), logoutMessage(),
                       AirStrings::text(Text::YouLogout), AirDialog::Verb::Ink, [self] {
                           if (AirYouPage* const you = self.data()) {
                               you->profileInfo.logout();
                           }
                       });
}

void AirYouPage::askDelete()
{
    const QPointer<AirYouPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::YouDeleteTitle),
                       AirStrings::text(Text::YouDeleteMessage).arg(profileInfo.getProfileName()),
                       AirStrings::text(Text::Delete), AirDialog::Verb::Danger, [self] {
                           if (AirYouPage* const you = self.data()) {
                               you->profileInfo.removeProfile();
                           }
                       });
}

QString AirYouPage::logoutMessage() const
{
    return AirStrings::text(profileInfo.isEncrypted() ? Text::YouLogoutMessage
                                                      : Text::YouLogoutMessageNoPassword);
}
