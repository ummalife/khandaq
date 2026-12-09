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

#include "airwallpaperpage.h"

#include "src/model/air/airfilesteps.h"
#include "src/model/air/airphoto.h"
#include "src/model/names/namerules.h"
#include "src/persistence/settings.h"
#include "src/widget/air/aircolourspage.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtextpreview.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QBoxLayout>
#include <QColorDialog>
#include <QFileDialog>
#include <QFutureWatcher>
#include <QGuiApplication>
#include <QImageReader>
#include <QEvent>
#include <QFontMetrics>
#include <QKeyEvent>
#include <QLabel>
#include <QLocale>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QResizeEvent>
#include <QScreen>
#include <QScrollArea>
#include <QSignalBlocker>
#include <QSlider>
#include <QTextLayout>
#include <QStyle>
#include <QVariantAnimation>
#include <QWindow>
#include <QtConcurrent/QtConcurrentRun>
#include <QtMath>

#include <algorithm>
#include <cmath>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::Side;
using AirTokens::TextRole;
namespace Backgrounds = AirTokens::Backgrounds;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Wallpaper = Air::Wallpaper;

namespace {

AirStyle& air()
{
    return AirStyle::instance();
}

/** Round a tile: the ring of the chosen one (2) and the 2 between it and the tile, as round a theme card. */
constexpr int ringRoom = 4;

const char roleProperty[] = "airRole";
const char colorProperty[] = "airColor";

const QString noneId = QStringLiteral("none");
const QString gradientId = QStringLiteral("gradient");
const QString radialId = QStringLiteral("radial");
const QString solidId = QStringLiteral("solid");
const QString photoId = QStringLiteral("photo");

/** KHANDAQ (task 16, stage 3, part 3): what the work on a photo hands back to the page. */
struct PhotoWork
{
    QImage picture;
    QVector<QRgb> samples;
    QByteArray file;
    Air::Photo::Step step = Air::Photo::Step::None;
};

QLabel* styledLabel(TextRole role, Color color, QWidget* parent)
{
    auto* const made = new QLabel(parent);
    made->setTextFormat(Qt::PlainText);
    made->setWordWrap(true);
    made->setProperty(roleProperty, static_cast<int>(role));
    made->setProperty(colorProperty, static_cast<int>(color));
    made->setFont(air().font(role));
    AirPaint::textColor(made, air().color(color));
    return made;
}

/**
 * The tiles in the order of the kinds: None, Gradient, Radial, the nine patterns of tokens.json, then Solid colour,
 * shown on a chat's page only, and Your photo last.
 */
QStringList tileIds()
{
    QStringList ids{noneId, gradientId, radialId};
    for (int index = 0; index < Backgrounds::patternCount; ++index) {
        ids.append(QLatin1String(Backgrounds::patternIds[index]));
    }
    ids.append(solidId);
    ids.append(photoId);
    return ids;
}

/** The tile of an entry. */
QString tileIdOf(const Wallpaper::Entry& entry)
{
    switch (entry.kind) {
    case Wallpaper::Kind::None:
        return noneId;
    case Wallpaper::Kind::Gradient:
        return entry.gradient == Wallpaper::Gradient::Radial ? radialId : gradientId;
    case Wallpaper::Kind::Pattern:
        return Wallpaper::patternId(entry.pattern);
    case Wallpaper::Kind::Solid:
        return solidId;
    case Wallpaper::Kind::Photo:
        return photoId;
    }
    return QString();
}

QString tileName(const QString& id)
{
    if (id == noneId) {
        return AirStrings::text(Text::WallpaperNone);
    }
    if (id == gradientId) {
        return AirStrings::text(Text::WallpaperGradient);
    }
    if (id == radialId) {
        return AirStrings::text(Text::WallpaperRadial);
    }
    if (id == solidId) {
        return AirStrings::text(Text::WallpaperSolid);
    }
    if (id == photoId) {
        return AirStrings::text(Text::WallpaperPhoto);
    }
    Wallpaper::Pattern pattern = Wallpaper::Pattern::Khatam;
    return Wallpaper::patternOf(id, &pattern) ? AirStrings::patternName(pattern) : QString();
}

/** A tile with the ring's room round it, and under it its name of nameLines lines. */
QSize tileSize(int nameLines = 1)
{
    return QSize(Size::themeCard + 2 * ringRoom,
                 ringRoom + Size::themeCardHeight + Space::s4 + nameLines * air().lineHeight(TextRole::Label));
}

/** The face of a tile's name: the label's, in the weight of the chosen tile when it is. */
QFont nameFont(bool chosen)
{
    QFont font = air().font(TextRole::Label);
    if (chosen) {
        font.setWeight(QFont::DemiBold);
    }
    return font;
}

QRect tileRect()
{
    return QRect(ringRoom, ringRoom, Size::themeCard, Size::themeCardHeight);
}

/**
 * A whole percent in the percent format of the app's language, as the phones write it
 * (design/DESIGN.md, "Chat backgrounds", the settings of the one chosen): "35%", Russian "35 %",
 * Arabic its own digits and sign; with signedValue a sign before all but 0, "+4%", "-20%".
 */
QString percentText(double value, bool signedValue)
{
    const QLocale locale = Translator::locale();
    const long percent = std::lround(value * 100.0);
    // The digits of the table of the three clients (AirStrings::zeroDigit), not Qt's.
    QString number = AirStrings::localDigits(
        locale.toString(static_cast<qlonglong>(std::labs(percent))), locale);
    if (percent < 0) {
        number.prepend(locale.negativeSign());
    } else if (signedValue && percent > 0) {
        number.prepend(locale.positiveSign());
    }
    // Russian keeps a space before the sign, the other languages of the app none; Arabic writes its own sign.
    const bool spaced = locale.language() == QLocale::Russian;
    const QString sign =
        locale.language() == QLocale::Arabic ? QString(QChar(0x066a)) : QStringLiteral("%");
    return number + (spaced ? QString(QChar(0x00a0)) : QString()) + sign;
}

/** The bar of Apply and Cancel, on the raised ground, as the bar of a theme previewed. */
class WallpaperBar : public QWidget
{
public:
    explicit WallpaperBar(QWidget* parent)
        : QWidget(parent)
    {
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.fillRect(rect(), air().color(Color::Raised));
        painter.fillRect(QRect(0, 0, width(), static_cast<int>(AirTokens::Stroke::hairline)),
                         air().color(Color::Line));
    }
};

/**
 * The tiles wrapped to the width given, from the start of the reading direction: they touch, so the
 * rings keep them 8 apart across; rows are 8 apart.
 */
class TileFlow : public QWidget
{
public:
    explicit TileFlow(QWidget* parent)
        : QWidget(parent)
    {
        QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Preferred);
        policy.setHeightForWidth(true);
        setSizePolicy(policy);
    }

    void add(QWidget* tile)
    {
        tiles.append(tile);
    }

    /** A tile shown or hidden: the others take their places again. */
    void relayout()
    {
        updateGeometry();
        place(width(), true);
    }

    bool hasHeightForWidth() const override
    {
        return true;
    }

    int heightForWidth(int width) const override
    {
        return place(width, false);
    }

    QSize sizeHint() const override
    {
        return QSize(tileSize().width() * tiles.size(),
                     place(tileSize().width() * tiles.size(), false));
    }

    QSize minimumSizeHint() const override
    {
        return tileSize();
    }

protected:
    void resizeEvent(QResizeEvent* event) override
    {
        QWidget::resizeEvent(event);
        place(width(), true);
    }

    void changeEvent(QEvent* event) override
    {
        if (event->type() == QEvent::LayoutDirectionChange || event->type() == QEvent::FontChange) {
            place(width(), true);
        }
        QWidget::changeEvent(event);
    }

private:
    int place(int width_, bool lay) const
    {
        const int tileWidth = tileSize().width();
        const int across = std::max(1, width_ / tileWidth);
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        // A hidden tile (Solid colour on the page of every chat) takes no place.
        QVector<QWidget*> shown;
        for (QWidget* const tile : tiles) {
            if (!tile->isHidden()) {
                shown.append(tile);
            }
        }
        // Each row as tall as its tallest tile: a name of two lines makes its row a line taller (follow-ups 09.12).
        int top = 0;
        for (int start = 0; start < shown.size(); start += across) {
            const int end = std::min<int>(shown.size(), start + across);
            int height = 0;
            for (int index = start; index < end; ++index) {
                height = std::max(height, shown.at(index)->sizeHint().height());
            }
            if (lay) {
                for (int index = start; index < end; ++index) {
                    const int column = index - start;
                    const int x = rtl ? width_ - (column + 1) * tileWidth : column * tileWidth;
                    shown.at(index)->setGeometry(x, top, tileWidth, height);
                }
            }
            top += height + Space::s8;
        }
        return shown.isEmpty() ? 0 : top - Space::s8;
    }

    QVector<QWidget*> tiles;
};

/**
 * A slider of the settings of a wallpaper, drawn as Air draws its controls: a track in line-strong, the part up to
 * the knob in ink, the knob on the surface; it runs with the reading direction. The arrows move it by a step.
 */
class WallpaperSlider : public QSlider
{
public:
    explicit WallpaperSlider(QWidget* parent)
        : QSlider(Qt::Horizontal, parent)
    {
        setFocusPolicy(Qt::StrongFocus);
        setCursor(Qt::PointingHandCursor);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setPageStep(2);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        return QSize(Size::textMeasure / 2, Size::control);
    }

    QSize minimumSizeHint() const override
    {
        return QSize(Space::s64, Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const qreal knob = knobRadius();
        const qreal middle = height() / 2.0;
        const qreal start = knob;
        const qreal end = width() - knob;
        const qreal at = knobCentre();
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const qreal track = Size::bar;
        AirPaint::box(painter,
                      QRectF(start - track / 2, middle - track / 2, end - start + track, track),
                      track / 2, air().color(Color::LineStrong), QColor());
        const QRectF done =
            rtl ? QRectF(at, middle - track / 2, end + track / 2 - at, track)
                : QRectF(start - track / 2, middle - track / 2, at - start + track / 2, track);
        AirPaint::box(painter, done, track / 2, air().color(isEnabled() ? Color::Ink : Color::Ink3),
                      QColor());
        const QRectF circle(at - knob, middle - knob, 2 * knob, 2 * knob);
        AirPaint::box(painter, circle, knob, air().color(Color::Surface),
                      air().color(Color::LineStrong));
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, circle.adjusted(-3, -3, 3, 3), knob + 3);
        }
    }

    void mousePressEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton) {
            QSlider::mousePressEvent(event);
            return;
        }
        setSliderDown(true);
        moveTo(event->pos().x());
        event->accept();
    }

    void mouseMoveEvent(QMouseEvent* event) override
    {
        if (isSliderDown()) {
            moveTo(event->pos().x());
            event->accept();
        }
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        if (isSliderDown()) {
            moveTo(event->pos().x());
            setSliderDown(false);
            event->accept();
        }
    }

private:
    qreal knobRadius() const
    {
        return Size::switchKnob / 2.0;
    }

    bool upsideDown() const
    {
        return (layoutDirection() == Qt::RightToLeft) != invertedAppearance();
    }

    qreal knobCentre() const
    {
        const int span = std::max(1, width() - 2 * static_cast<int>(knobRadius()));
        return knobRadius()
               + QStyle::sliderPositionFromValue(minimum(), maximum(), sliderPosition(), span,
                                                 upsideDown());
    }

    void moveTo(int x)
    {
        const int span = std::max(1, width() - 2 * static_cast<int>(knobRadius()));
        const int along = std::max(0, std::min(span, x - static_cast<int>(knobRadius())));
        setSliderPosition(
            QStyle::sliderValueFromPosition(minimum(), maximum(), along, span, upsideDown()));
    }
};

double stepOf(int which)
{
    switch (which) {
    case 0:
        return Backgrounds::intensitySliderStep;
    case 1:
        return Backgrounds::scaleSliderStep;
    case 3:
        return Backgrounds::dimSliderStep;
    case 4:
        return Backgrounds::blurSliderStep;
    default:
        break;
    }
    return Backgrounds::brightnessSliderStep;
}

/** The formats QImageReader reads, as the open dialog's filter: no HEIC unless a plugin of the system reads it. */
QString photoFilter()
{
    QStringList patterns;
    for (const QByteArray& format : QImageReader::supportedImageFormats()) {
        patterns.append(QStringLiteral("*.") + QString::fromLatin1(format).toLower());
    }
    patterns.removeDuplicates();
    return QStringLiteral("%1 (%2)").arg(AirStrings::text(Text::WallpaperPhoto),
                                         patterns.join(QLatin1Char(' ')));
}
} // namespace

// ---- AirWallpaperTile ----

AirWallpaperTile::AirWallpaperTile(const QString& id_, QWidget* parent)
    : QAbstractButton(parent)
    , tileId{id_}
{
    setObjectName(QStringLiteral("wallpaperTile_") + id_);
    setCheckable(true);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    AirPaint::followTheme(this);
}

QString AirWallpaperTile::id() const
{
    return tileId;
}

void AirWallpaperTile::setLook(const AirWallpaper::Look& look)
{
    if (look != shown) {
        shown = look;
        drawnStale = true;
        update();
    }
}

const AirWallpaper::Look& AirWallpaperTile::look() const
{
    return shown;
}

void AirWallpaperTile::setMarked(bool marked)
{
    if (marked != isChecked()) {
        setChecked(marked);
        update();
    }
}

bool AirWallpaperTile::isMarked() const
{
    return isChecked();
}

void AirWallpaperTile::setBusy(bool busy_)
{
    if (busy_ == busy) {
        return;
    }
    busy = busy_;
    if (busy && !turning) {
        turning = new QVariantAnimation(this);
        turning->setStartValue(0.0);
        turning->setEndValue(360.0);
        turning->setDuration(1000);
        turning->setLoopCount(-1);
        connect(turning, &QVariantAnimation::valueChanged, this, [this] { update(); });
    }
    if (turning) {
        // It turns only while the work runs and the tile shows.
        if (busy && isVisible()) {
            turning->start();
        } else {
            turning->stop();
        }
    }
    update();
}

bool AirWallpaperTile::isBusy() const
{
    return busy;
}

void AirWallpaperTile::hideEvent(QHideEvent* event)
{
    if (turning) {
        turning->stop();
    }
    QAbstractButton::hideEvent(event);
}

void AirWallpaperTile::paintEmpty(QPainter& painter, const QRect& box) const
{
    painter.fillRect(box, air().color(Color::Sunken));
    const int glyph = Size::iconSmall;
    painter.drawPixmap(QPoint(box.center().x() + 1 - glyph / 2, box.center().y() + 1 - glyph / 2),
                       air().icon(QStringLiteral("plus"), air().color(Color::Ink3), glyph,
                                  devicePixelRatioF()));
}

void AirWallpaperTile::paintRing(QPainter& painter, const QRect& box) const
{
    // A ring in the middle of the tile: its track, and a quarter of it in ink that turns.
    const qreal size = Size::iconSmall * 1.5;
    const QRectF ring(box.center().x() + 1 - size / 2.0, box.center().y() + 1 - size / 2.0, size, size);
    const qreal width = AirTokens::Stroke::focus;
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(QPen(air().color(Color::LineStrong), width));
    painter.setBrush(Qt::NoBrush);
    painter.drawEllipse(ring);
    painter.setPen(QPen(air().color(Color::Ink), width, Qt::SolidLine, Qt::RoundCap));
    const qreal turn = turning ? turning->currentValue().toReal() : 0.0;
    painter.drawArc(ring, qRound((90.0 - turn) * 16.0), -90 * 16);
    painter.restore();
}

QSize AirWallpaperTile::sizeHint() const
{
    return tileSize(nameLineCount());
}

QSize AirWallpaperTile::minimumSizeHint() const
{
    return sizeHint();
}

AirWallpaperTile::NameLines AirWallpaperTile::nameLines(const QString& name, const QFont& font, int width)
{
    QTextLayout layout(name, font);
    QTextOption option;
    option.setWrapMode(QTextOption::WordWrap);
    layout.setTextOption(option);
    QVector<int> starts;
    layout.beginLayout();
    for (QTextLine line = layout.createLine(); line.isValid(); line = layout.createLine()) {
        line.setLineWidth(width);
        starts.append(line.textStart());
    }
    layout.endLayout();
    NameLines shown;
    const QFontMetrics metrics(font);
    for (int index = 0; index < starts.size() && index < maxNameLines; ++index) {
        // The last line takes the rest of the name, cut at its end when it is too long.
        const bool last = index == maxNameLines - 1 || index == starts.size() - 1;
        const int length = last ? -1 : starts.at(index + 1) - starts.at(index);
        QString line = name.mid(starts.at(index), length).trimmed();
        if (metrics.horizontalAdvance(line) > width) {
            line = metrics.elidedText(line, Qt::ElideRight, width);
            shown.whole = false;
        }
        shown.lines.append(line);
    }
    if (shown.lines.isEmpty()) {
        shown.lines.append(QString());
    }
    return shown;
}

int AirWallpaperTile::nameLineCount() const
{
    return nameLines(text(), nameFont(true), Size::themeCard).lines.size();
}

void AirWallpaperTile::nextCheckState() {}

void AirWallpaperTile::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRect box = tileRect();
    const qreal ratio = devicePixelRatioF();
    // Drawn once per look and screen scale, as a conversation draws it: the tile's top left corner
    // is the first tile's, whatever the direction.
    if (drawnStale || drawnRatio != ratio) {
        drawn = QImage(qCeil(box.width() * ratio), qCeil(box.height() * ratio),
                       QImage::Format_ARGB32_Premultiplied);
        drawn.setDevicePixelRatio(ratio);
        drawn.fill(Qt::transparent);
        QPainter into(&drawn);
        const QRect area(0, 0, box.width(), box.height());
        AirWallpaper::paint(into, area, area, shown, ratio);
        drawnRatio = ratio;
        drawnStale = false;
    }
    QPainterPath round;
    round.addRoundedRect(QRectF(box), Radius::card, Radius::card);
    painter.save();
    painter.setClipPath(round);
    // KHANDAQ (task 16, stage 3, part 3): Your photo before a photo, or without its file: sunken, with the plus.
    if (tileId == photoId && shown.entry.kind != Air::Wallpaper::Kind::Photo) {
        paintEmpty(painter, box);
    } else {
        painter.drawImage(box.topLeft(), drawn);
    }
    if (busy) {
        paintRing(painter, box);
    }
    painter.restore();
    painter.strokePath(round, QPen(air().color(Color::Line), AirTokens::Stroke::hairline));
    const QRectF ring = QRectF(box).adjusted(-ringRoom, -ringRoom, ringRoom, ringRoom);
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, ring, Radius::card + ringRoom);
    } else if (isMarked()) {
        AirPaint::focusRing(painter, ring, Radius::card + ringRoom, air().color(Color::Ink));
    }
    const QFont font = nameFont(isMarked());
    painter.setFont(font);
    painter.setPen(air().color(isMarked() ? Color::Ink : Color::Ink2));
    const int lineHeight = air().lineHeight(TextRole::Label);
    const NameLines shownName = nameLines(text(), font, box.width());
    for (int index = 0; index < shownName.lines.size(); ++index) {
        const QRect name(box.left(), box.bottom() + 1 + Space::s4 + index * lineHeight, box.width(), lineHeight);
        painter.drawText(name, Qt::AlignHCenter | Qt::AlignVCenter, shownName.lines.at(index));
    }
}

void AirWallpaperTile::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange || event->type() == QEvent::FontChange) {
        update();
    }
    QAbstractButton::changeEvent(event);
}

// ---- AirWallpaperPage ----

QString AirWallpaperPage::nameOf(const Wallpaper::Entry& entry)
{
    if (entry.kind == Wallpaper::Kind::Solid) {
        return AirStrings::text(Text::WallpaperSolid);
    }
    if (entry.kind == Wallpaper::Kind::Photo) {
        return AirStrings::text(Text::WallpaperPhoto);
    }
    const QString id = tileIdOf(entry);
    return tileName(id.isEmpty() ? noneId : id);
}

QString AirWallpaperPage::chatValueOf(const Wallpaper::Resolved& resolved)
{
    return resolved.chat ? nameOf(resolved.entry) : AirStrings::text(Text::WallpaperSameAsAll);
}

AirWallpaperPage::AirWallpaperPage(Settings& settings_, QWidget* parent)
    : QWidget(parent)
    , settings{settings_}
{
    setObjectName(QStringLiteral("settingsPane_wallpaper"));
    pickColour = [](const QColor& initial, QWidget* over) {
        return QColorDialog::getColor(initial, over, AirStrings::text(Text::ColoursOtherColour));
    };
    // KHANDAQ (task 16, stage 3, part 3): the system's open dialog, one picture, the formats the reader reads.
    pickPhoto = [](QWidget* over) {
        return QFileDialog::getOpenFileName(over, AirStrings::text(Text::WallpaperPhoto), QString(),
                                            photoFilter());
    };
    build();
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirWallpaperPage::restyle);
    restyle();
    retranslate();
    open();
}

AirWallpaperPage::~AirWallpaperPage()
{
    Translator::unregister(this);
}

void AirWallpaperPage::build()
{
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);
    scroller = new QScrollArea(this);
    scroller->setObjectName(QStringLiteral("wallpaperScroller"));
    scroller->setFrameShape(QFrame::NoFrame);
    scroller->setWidgetResizable(true);
    scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroller->setFocusPolicy(Qt::NoFocus);
    auto* const content = new QWidget(scroller);
    column = new QVBoxLayout(content);
    column->setSpacing(Space::s24);
    scroller->setWidget(content);
    outer->addWidget(scroller, 1);

    // The rows keep to the measure of text, as the sections of Settings do.
    auto* const holder = new QWidget(content);
    holder->setMaximumWidth(Size::textMeasure);
    auto* const rows = new QVBoxLayout(holder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(Space::s24);
    auto* const measure = new QHBoxLayout();
    measure->setContentsMargins(0, 0, 0, 0);
    measure->addWidget(holder, 1);
    measure->addStretch(0);
    column->addLayout(measure);
    column->addStretch(1);

    back = new AirButton(AirButton::Kind::Plain, holder);
    back->setObjectName(QStringLiteral("wallpaperBack"));
    connect(back, &AirButton::clicked, this, &AirWallpaperPage::backRequested);
    title = styledLabel(TextRole::Heading, Color::Ink, holder);
    auto* const top = new QVBoxLayout();
    top->setSpacing(Space::s12);
    top->addWidget(back, 0, Qt::AlignLeading);
    top->addWidget(title);
    rows->addLayout(top);

    // The preview over the wallpaper chosen, and under it what the fit moved and the warnings.
    auto* const shownBox = new QVBoxLayout();
    shownBox->setSpacing(Space::s12);
    preview = new AirTextPreview(settings, holder);
    preview->setObjectName(QStringLiteral("wallpaperPreview"));
    shownBox->addWidget(preview);
    notices = new QWidget(holder);
    notices->setObjectName(QStringLiteral("wallpaperNotices"));
    noticeRows = new QVBoxLayout(notices);
    noticeRows->setContentsMargins(0, 0, 0, 0);
    noticeRows->setSpacing(Space::s8);
    shownBox->addWidget(notices);
    rows->addLayout(shownBox);

    auto* const flow = new TileFlow(holder);
    flow->setObjectName(QStringLiteral("wallpaperTiles"));
    tileFlow = flow;
    for (const QString& id : tileIds()) {
        auto* const made = new AirWallpaperTile(id, flow);
        flow->add(made);
        tiles.push_back(made);
        connect(made, &QAbstractButton::clicked, this, [this, id] {
            // Your photo: empty, it opens the picker; with a photo, a tap marks it.
            if (id == photoId && photoChoice.kind != Wallpaper::Kind::Photo) {
                choosePhoto();
                return;
            }
            choose(entryOf(id));
        });
    }
    // Tab goes through the tiles in their order, whatever the direction.
    for (size_t index = 1; index < tiles.size(); ++index) {
        setTabOrder(tiles[index - 1], tiles[index]);
    }
    // Solid colour is a chat's own (setChat).
    tile(solidId)->hide();
    rows->addWidget(flow);

    // The settings of the one chosen: a pattern's Intensity, Scale and Brightness, a gradient's Brightness; a solid
    // colour's ground swatches of Your colours and Other colour, over its Brightness.
    settingRows = new QWidget(holder);
    settingRows->setObjectName(QStringLiteral("wallpaperSettings"));
    auto* const settingBox = new QVBoxLayout(settingRows);
    settingBox->setContentsMargins(0, 0, 0, 0);
    settingBox->setSpacing(Space::s16);
    solidGroup = new AirColourGroup(Air::Derive::Seed::Ground, settingRows, false);
    solidGroup->setObjectName(QStringLiteral("wallpaperSolidColours"));
    settingBox->addWidget(solidGroup);
    connect(solidGroup, &AirColourGroup::swatchPicked, this, &AirWallpaperPage::pickSwatch);
    connect(solidGroup, &AirColourGroup::otherPicked, this, &AirWallpaperPage::pickOther);
    const struct
    {
        const char* name;
        int least;
        int most;
    } ranges[] = {
        {"wallpaperIntensity",
         static_cast<int>(std::lround(Backgrounds::intensityMin / Backgrounds::intensitySliderStep)),
         static_cast<int>(std::lround(Backgrounds::intensityMax / Backgrounds::intensitySliderStep))},
        {"wallpaperScale",
         static_cast<int>(std::lround(Backgrounds::scaleMin / Backgrounds::scaleSliderStep)),
         static_cast<int>(std::lround(Backgrounds::scaleMax / Backgrounds::scaleSliderStep))},
        {"wallpaperBrightness",
         static_cast<int>(std::lround(Backgrounds::brightnessMin / Backgrounds::brightnessSliderStep)),
         static_cast<int>(std::lround(Backgrounds::brightnessMax / Backgrounds::brightnessSliderStep))},
        // KHANDAQ (task 16, stage 3, part 3): a photo's Dim of the side in force, and Blur before Apply.
        {"wallpaperDim",
         static_cast<int>(std::lround(Backgrounds::dimMin / Backgrounds::dimSliderStep)),
         static_cast<int>(std::lround(Backgrounds::dimMax / Backgrounds::dimSliderStep))},
        {"wallpaperBlur",
         static_cast<int>(std::lround(Backgrounds::blurMin / Backgrounds::blurSliderStep)),
         static_cast<int>(std::lround(Backgrounds::blurMax / Backgrounds::blurSliderStep))},
    };
    for (int which = 0; which < 5; ++which) {
        auto* const row = new QWidget(settingRows);
        auto* const box = new QVBoxLayout(row);
        box->setContentsMargins(0, 0, 0, 0);
        box->setSpacing(Space::s4);
        auto* const line = new QHBoxLayout();
        line->setSpacing(Space::s12);
        QLabel* const name = styledLabel(TextRole::Body, Color::Ink, row);
        QLabel* const value = styledLabel(TextRole::Body, Color::Ink2, row);
        value->setWordWrap(false);
        value->setObjectName(QLatin1String(ranges[which].name) + QStringLiteral("Value"));
        line->addWidget(name, 1);
        line->addWidget(value, 0);
        box->addLayout(line);
        auto* const slider = new WallpaperSlider(row);
        slider->setObjectName(QLatin1String(ranges[which].name));
        slider->setRange(ranges[which].least, ranges[which].most);
        box->addWidget(slider);
        name->setBuddy(slider);
        settingBox->addWidget(row);
        sliderRows.push_back(row);
        sliderTitles.push_back(name);
        sliderValues.push_back(value);
        sliders.push_back(slider);
        const Slider kind = static_cast<Slider>(which);
        connect(slider, &QSlider::valueChanged, this,
                [this, kind, slider] { slid(kind, slider->isSliderDown()); });
        connect(slider, &QSlider::sliderReleased, this, [this, kind] { slid(kind, false); });
    }
    // In Blur's place once the photo is written; then Choose another photo, under the controls.
    blurAgain = styledLabel(TextRole::Label, Color::Ink2, settingRows);
    blurAgain->setObjectName(QStringLiteral("wallpaperBlurAgain"));
    settingBox->addWidget(blurAgain);
    chooseAnother = new AirButton(AirButton::Kind::Plain, settingRows);
    chooseAnother->setObjectName(QStringLiteral("wallpaperChooseAnother"));
    settingBox->addWidget(chooseAnother, 0, Qt::AlignLeading);
    connect(chooseAnother, &AirButton::clicked, this, &AirWallpaperPage::choosePhoto);
    rows->addWidget(settingRows);

    // Reset for this chat, at the bottom while the chat has an entry of its own: plain, nothing is lost that the page
    // cannot give back.
    resetButton = new AirButton(AirButton::Kind::Plain, holder);
    resetButton->setObjectName(QStringLiteral("wallpaperReset"));
    rows->addWidget(resetButton, 0, Qt::AlignLeading);
    connect(resetButton, &AirButton::clicked, this, &AirWallpaperPage::resetChat);
    resetButton->hide();

    // The bar of part 2 under the scroll, so it covers nothing: Cancel at the start, Apply at the end.
    bar = new WallpaperBar(this);
    bar->setObjectName(QStringLiteral("wallpaperBar"));
    auto* const barLine = new QHBoxLayout(bar);
    barLine->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s12);
    barLine->setSpacing(Space::s8);
    cancelButton = new AirButton(AirButton::Kind::Plain, bar);
    cancelButton->setObjectName(QStringLiteral("wallpaperCancel"));
    applyButton = new AirButton(AirButton::Kind::Ink, bar);
    applyButton->setObjectName(QStringLiteral("wallpaperApply"));
    barLine->addWidget(cancelButton);
    barLine->addStretch(1);
    barLine->addWidget(applyButton);
    connect(cancelButton, &AirButton::clicked, this, &AirWallpaperPage::cancel);
    connect(applyButton, &AirButton::clicked, this, &AirWallpaperPage::apply);
    outer->addWidget(bar);
    bar->hide();
}

void AirWallpaperPage::setChat(const QString& chatKey_, const QString& chatName_)
{
    // Over a chat's form no Settings page tells it of a new language: it hears it itself.
    if (chatKey.isEmpty() && !chatKey_.isEmpty()) {
        Translator::registerHandler([this] { retranslate(); }, this);
    }
    chatKey = chatKey_;
    chatName = chatName_;
    tile(solidId)->setVisible(!chatKey.isEmpty());
    static_cast<TileFlow*>(tileFlow)->relayout();
    open();
    retranslate();
}

QString AirWallpaperPage::chat() const
{
    return chatKey;
}

void AirWallpaperPage::open()
{
    refreshPalettes();
    // KHANDAQ (task 16, stage 3, part 3): what is drawn: a photo whose file is gone opens as None, its tile empty,
    // and its entry stays as written.
    if (chatKey.isEmpty()) {
        opened = settings.getDrawnChatWallpaper();
        ownEntry = false;
    } else {
        // What the chat draws: its own entry, else the wallpaper of every chat.
        const Wallpaper::Resolved resolved = settings.getDrawnChatWallpaperOf(chatKey);
        opened = resolved.entry;
        ownEntry = resolved.chat;
    }
    cancel();
}

void AirWallpaperPage::cancel()
{
    // KHANDAQ (task 16, stage 3, part 3): a photo chosen here and its work go; nothing of it is written. The tile
    // stands for the stored photo opened with, if any.
    dropPhoto();
    if (opened.kind == Wallpaper::Kind::Photo) {
        photoChoice = opened;
        photoSamples = opened.samples;
        readStoredPhoto();
    } else {
        photoChoice = Wallpaper::Entry();
        photoSamples.clear();
    }
    // What the page opened with, as it is written: nothing is fitted until a choice, and the tiles
    // carry what it holds.
    carried = Wallpaper::Carried();
    carry(opened);
    person = opened;
    fitted = Wallpaper::Fit();
    fitted.drawn = opened;
    heldBack = true;
    // The Solid colour tile shows the chat's own solid colour, else the sand of solid-hue.
    hasSolidColour = opened.kind == Wallpaper::Kind::Solid;
    solidColour = hasSolidColour ? opened.colour : Wallpaper::SolidColour();
    showState();
}

void AirWallpaperPage::apply()
{
    // KHANDAQ (task 16, stage 3, part 3): while a picture is decoded, what is shown is about to change.
    if (!hasChanges() || applyWaiting || photoDecoding) {
        return;
    }
    const Wallpaper::Entry written = shown();
    // KHANDAQ (task 16, stage 3, part 3): a photo chosen here is encoded first; Apply pressed while its blur runs is
    // taken, and its file, the document and the sweep follow in that order once the work is done.
    if (pendingIn(written)) {
        applyWaiting = true;
        if (!photoBlurring) {
            writePhoto();
        }
        showState();
        return;
    }
    if (chatKey.isEmpty()) {
        settings.setChatWallpaper(written);
        opened = settings.getDrawnChatWallpaper();
    } else {
        settings.setChatWallpaperOf(chatKey, written);
        const Wallpaper::Resolved resolved = settings.getDrawnChatWallpaperOf(chatKey);
        opened = resolved.entry;
        ownEntry = resolved.chat;
    }
    person = opened;
    fitted = Wallpaper::Fit();
    fitted.drawn = opened;
    heldBack = true;
    if (opened.kind != Wallpaper::Kind::Photo) {
        // The photo shown before is no wallpaper of this page any more: its tile is empty and its picture goes.
        dropPhoto();
        photoChoice = Wallpaper::Entry();
        photoSamples.clear();
    } else {
        photoChoice = opened;
    }
    showState();
}

void AirWallpaperPage::setBack()
{
    heldBack = true;
    carry(person);
    showState();
}

void AirWallpaperPage::resetChat()
{
    if (chatKey.isEmpty()) {
        return;
    }
    // At once, without a question: choosing again is as easy.
    settings.resetChatWallpaperOf(chatKey);
    open();
}

bool AirWallpaperPage::hasChanges() const
{
    return shown() != opened;
}

Wallpaper::Entry AirWallpaperPage::shown() const
{
    return heldBack ? person : fitted.drawn;
}

Wallpaper::Entry AirWallpaperPage::chosen() const
{
    return person;
}

AirWallpaperTile* AirWallpaperPage::tile(const QString& id) const
{
    for (AirWallpaperTile* const made : tiles) {
        if (made->id() == id) {
            return made;
        }
    }
    return nullptr;
}

// ---- Your photo (task 16, stage 3, part 3) ----

void AirWallpaperPage::choosePhoto()
{
    if (photoDecoding || applyWaiting) {
        return;
    }
    const QString path = pickPhoto ? pickPhoto(window()) : QString();
    if (path.isEmpty()) {
        // Cancelling the picker changes nothing.
        return;
    }
    photoUnreadable = false;
    // A new round: whatever ran for the photo before is dropped as it ends.
    photoBlurring = false;
    photoReading = false;
    photoWriting = false;
    photoDecoding = true;
    const quint64 round = ++photoRound;
    const int longest = screenLongest();
    auto* const watcher = new QFutureWatcher<PhotoWork>(this);
    connect(watcher, &QFutureWatcher<PhotoWork>::finished, this, [this, watcher, round] {
        watcher->deleteLater();
        if (round != photoRound) {
            return;
        }
        photoDecoding = false;
        const PhotoWork work = watcher->result();
        if (work.picture.isNull()) {
            // The step alone: no path, no name.
            qWarning() << "Wallpaper photo: the picture chosen could not be"
                       << (work.step == Air::Photo::Step::Open       ? "opened"
                           : work.step == Air::Photo::Step::TooLarge ? "decoded: too large to decode whole"
                                                                     : "decoded");
            photoUnreadable = true;
            showState();
            emit photoSettled();
            return;
        }
        // A new photo with a new id: its picture, which at blur 0 is its preview too; the stored one shown before
        // goes, so the page holds two pictures at most.
        const Wallpaper::Entry replaced = photoChoice;
        scaledPicture = work.picture;
        previewPicture = scaledPicture;
        photoSamples = work.samples;
        const Wallpaper::Entry entry = Air::Photo::startEntry(
            Air::Photo::newId(), work.samples,
            replaced.kind == Wallpaper::Kind::Photo ? &replaced : nullptr);
        previewOf = entry.photo;
        photoPending = true;
        choose(entry);
        emit photoSettled();
    });
    // Off the main thread: decoded at the size it is kept at, upright, and its samples.
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [path, longest] {
        PhotoWork work;
        work.picture = Air::Photo::decode(path, longest, &work.step);
        work.samples = Air::Photo::pictureSamples(work.picture);
        return work;
    }));
    showState();
}

bool AirWallpaperPage::photoBusy() const
{
    return photoDecoding || photoBlurring || photoReading || photoWriting;
}

int AirWallpaperPage::heldPictures() const
{
    int held = scaledPicture.isNull() ? 0 : 1;
    if (!previewPicture.isNull() && previewPicture.cacheKey() != scaledPicture.cacheKey()) {
        ++held;
    }
    return held;
}

int AirWallpaperPage::screenLongest() const
{
    // The screen the window is on, in pixels.
    const QWindow* const handle = window() ? window()->windowHandle() : nullptr;
    QScreen* const screen = handle ? handle->screen() : QGuiApplication::primaryScreen();
    if (!screen) {
        return Backgrounds::photoLongestSide;
    }
    const QSize pixels = screen->size() * screen->devicePixelRatio();
    return std::max(pixels.width(), pixels.height());
}

QVector<QRgb> AirWallpaperPage::samplesFor(const Wallpaper::Entry& entry) const
{
    if (entry.kind != Wallpaper::Kind::Photo) {
        return {};
    }
    return entry.samples.size() == 2 ? entry.samples : photoSamples;
}

AirWallpaper::Look AirWallpaperPage::withPicture(AirWallpaper::Look look) const
{
    if (look.entry.kind == Wallpaper::Kind::Photo && look.entry.photo == previewOf) {
        look.picture = previewPicture;
    }
    return look;
}

bool AirWallpaperPage::pendingIn(const Wallpaper::Entry& entry) const
{
    return photoPending && entry.kind == Wallpaper::Kind::Photo && entry.photo == previewOf;
}

void AirWallpaperPage::dropPhoto()
{
    // Whatever runs is dropped as it ends: nothing of it is shown or written.
    ++photoRound;
    photoDecoding = false;
    photoBlurring = false;
    photoReading = false;
    photoWriting = false;
    applyWaiting = false;
    photoPending = false;
    photoUnreadable = false;
    scaledPicture = QImage();
    previewPicture = QImage();
    previewOf.clear();
}

void AirWallpaperPage::readStoredPhoto()
{
    if (photoChoice.kind != Wallpaper::Kind::Photo || !isVisible()) {
        return;
    }
    const QString file = settings.getWallpaperPhotoPath(photoChoice.photo);
    if (file.isEmpty()) {
        return;
    }
    photoDecoding = false;
    photoBlurring = false;
    photoWriting = false;
    photoReading = true;
    const quint64 round = ++photoRound;
    const QString id = photoChoice.photo;
    const bool takeSamples = photoChoice.samples.size() != 2;
    // As large as the preview may stand on this screen, no larger.
    const int longest = qCeil(Size::textMeasure * devicePixelRatioF());
    auto* const watcher = new QFutureWatcher<PhotoWork>(this);
    connect(watcher, &QFutureWatcher<PhotoWork>::finished, this, [this, watcher, round, id] {
        watcher->deleteLater();
        if (round != photoRound) {
            return;
        }
        photoReading = false;
        const PhotoWork work = watcher->result();
        if (work.picture.isNull()) {
            qWarning() << "Wallpaper photo: the stored picture could not be decoded";
            showState();
            emit photoSettled();
            return;
        }
        previewPicture = work.picture;
        previewOf = id;
        if (!work.samples.isEmpty()) {
            // Samples the entry did not hold, taken again in memory: written only at Apply.
            photoSamples = work.samples;
            for (Wallpaper::Entry* const held : {&opened, &person, &fitted.drawn, &photoChoice}) {
                if (held->kind == Wallpaper::Kind::Photo && held->photo == id) {
                    held->samples = work.samples;
                }
            }
        }
        showState();
        emit photoSettled();
    });
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [file, longest, takeSamples] {
        PhotoWork work;
        work.picture = Air::Photo::fitted(file, longest);
        if (takeSamples) {
            work.samples = Air::Photo::pictureSamples(work.picture);
        }
        return work;
    }));
}

void AirWallpaperPage::blurPhoto(int blur)
{
    // While another picture is decoded, the one shown is about to go.
    if (scaledPicture.isNull() || photoDecoding) {
        return;
    }
    // An encoding under way is dropped; an Apply that waits for it writes the new blur once it is made.
    photoWriting = false;
    photoReading = false;
    photoBlurring = true;
    const quint64 round = ++photoRound;
    const QImage picture = scaledPicture;
    // The blurred preview before goes: the page holds the scaled picture and the one being made, no more.
    previewPicture = scaledPicture;
    auto* const watcher = new QFutureWatcher<PhotoWork>(this);
    connect(watcher, &QFutureWatcher<PhotoWork>::finished, this, [this, watcher, round, blur] {
        watcher->deleteLater();
        if (round != photoRound) {
            return;
        }
        photoBlurring = false;
        const PhotoWork work = watcher->result();
        previewPicture = work.picture;
        // The samples come from the picture as it will be stored, taken again with each blur.
        photoSamples = work.samples;
        if (pendingIn(shown())) {
            Wallpaper::Entry next = shown();
            next.blur = blur;
            next.samples = work.samples;
            choose(next);
        } else {
            // Another tile is shown meanwhile: the photo's tile keeps the blur for when it is tapped again.
            photoChoice.blur = blur;
            photoChoice.samples = work.samples;
            showState();
        }
        if (applyWaiting) {
            writePhoto();
            showState();
        }
        emit photoSettled();
    });
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [picture, blur] {
        PhotoWork work;
        work.picture = Air::Photo::blurred(picture, blur);
        work.samples = Air::Photo::pictureSamples(work.picture);
        return work;
    }));
    showState();
}

void AirWallpaperPage::writePhoto()
{
    if (previewPicture.isNull() || photoWriting) {
        return;
    }
    photoWriting = true;
    const quint64 round = ++photoRound;
    const QImage picture = previewPicture;
    auto* const watcher = new QFutureWatcher<PhotoWork>(this);
    connect(watcher, &QFutureWatcher<PhotoWork>::finished, this, [this, watcher, round] {
        watcher->deleteLater();
        if (round != photoRound) {
            return;
        }
        photoWriting = false;
        applyWaiting = false;
        const PhotoWork work = watcher->result();
        const Wallpaper::Entry written = shown();
        if (!pendingIn(written)) {
            // Another tile was chosen meanwhile: that Apply is no more.
            showState();
            emit photoSettled();
            return;
        }
        // The file (<id>.jpg.part, renamed), then the document, then the save and the sweep.
        if (work.file.isEmpty() || !settings.setChatWallpaperPhoto(chatKey, written, work.file)) {
            qWarning() << "Wallpaper photo: the photo could not be written," << work.file.size() << "bytes";
            showState();
            emit photoSettled();
            return;
        }
        // Written: the page shows it as stored; the scaled picture goes, its preview stays as the stored one's.
        photoPending = false;
        scaledPicture = QImage();
        if (chatKey.isEmpty()) {
            opened = settings.getDrawnChatWallpaper();
        } else {
            const Wallpaper::Resolved resolved = settings.getDrawnChatWallpaperOf(chatKey);
            opened = resolved.entry;
            ownEntry = resolved.chat;
        }
        person = opened;
        fitted = Wallpaper::Fit();
        fitted.drawn = opened;
        heldBack = true;
        photoChoice = opened;
        showState();
        emit photoSettled();
    });
    // Off the main thread: the JPEG ladder over the picture as it will be stored, nothing but its pixels.
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [picture] {
        PhotoWork work;
        work.file = Air::Photo::encode(picture);
        if (work.file.isEmpty()) {
            work.step = Air::Photo::Step::Encode;
        }
        return work;
    }));
}

bool AirWallpaperPage::showsDark() const
{
    return air().isDark();
}

Side AirWallpaperPage::nightSide() const
{
    return settings.getBlackBackground() ? Side::Black : Side::Dark;
}

Side AirWallpaperPage::sideInForce() const
{
    return showsDark() ? night : Side::Light;
}

Air::Derive::Palette AirWallpaperPage::paletteOf(Side side) const
{
    // The palette the profile draws on that side: its theme, or the person's colours over their base.
    const AirTokens::Theme base = AirStyle::themeOf(settings.getAppearanceBase());
    if (settings.getAppearanceTheme() == QLatin1String("custom")) {
        const AppearanceDocument::Colours colours = settings.getAppearanceColours();
        return Air::Derive::customColours(base,
                                          Air::Derive::coloursOf(side == Side::Light ? colours.light
                                                                                     : colours.dark),
                                          side);
    }
    Air::Derive::Palette palette = Air::Derive::Palette();
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        palette[static_cast<size_t>(index)] =
            AirTokens::palettes[static_cast<int>(base)][static_cast<int>(side)][index];
    }
    return palette;
}

Air::Derive::Seeds AirWallpaperPage::seedsOf(Side side) const
{
    // The seeds of the theme, the person's colours over them while their theme is drawn (derive.custom_palette).
    const AirTokens::Theme base = AirStyle::themeOf(settings.getAppearanceBase());
    Air::Derive::Seeds seeds = Air::Derive::themeSeeds(base, side);
    if (settings.getAppearanceTheme() == QLatin1String("custom")) {
        const AppearanceDocument::Colours colours = settings.getAppearanceColours();
        const Air::Derive::Colours own =
            Air::Derive::coloursOf(side == Side::Light ? colours.light : colours.dark);
        for (size_t seed = 0; seed < own.size(); ++seed) {
            if (own[seed] != 0) {
                seeds.colours[seed] = own[seed];
            }
        }
    }
    return seeds;
}

void AirWallpaperPage::refreshPalettes()
{
    night = nightSide();
    dayPalette = paletteOf(Side::Light);
    nightPalette = paletteOf(night);
    daySeeds = seedsOf(Side::Light);
    nightSeeds = seedsOf(night);
}

const Air::Derive::Palette& AirWallpaperPage::paletteFor(Side side) const
{
    return side == Side::Light ? dayPalette : nightPalette;
}

Wallpaper::Entry AirWallpaperPage::entryOf(const QString& id) const
{
    // The settings carry over between tiles as the sliders show them (derive.tile_entry): the brightness across the
    // gradients and the patterns, the intensity and the scale across the patterns; the defaults where nothing was set.
    if (id == gradientId || id == radialId) {
        return Wallpaper::tileEntry(carried, Wallpaper::Kind::Gradient,
                                    id == radialId ? Wallpaper::Gradient::Radial
                                                   : Wallpaper::Gradient::Linear);
    }
    Wallpaper::Pattern pattern = Wallpaper::Pattern::Khatam;
    if (Wallpaper::patternOf(id, &pattern)) {
        return Wallpaper::tileEntry(carried, Wallpaper::Kind::Pattern, Wallpaper::Gradient::Linear,
                                    pattern);
    }
    if (id == solidId) {
        // The chat's own solid colour or the one chosen on the page, else the sand of solid-hue.
        return Wallpaper::tileEntry(carried, Wallpaper::Kind::Solid, Wallpaper::Gradient::Linear,
                                    Wallpaper::Pattern::Khatam,
                                    hasSolidColour ? &solidColour : nullptr);
    }
    // KHANDAQ (task 16, stage 3, part 3): Your photo stands for the photo stored or chosen here, else for nothing.
    if (id == photoId) {
        return photoChoice;
    }
    return Wallpaper::tileEntry(carried, Wallpaper::Kind::None);
}

void AirWallpaperPage::carry(const Wallpaper::Entry& entry)
{
    carried = Wallpaper::carrySettings(carried, entry);
}

void AirWallpaperPage::choose(const Wallpaper::Entry& entry)
{
    // Both sides at once, the light one and the night one in force: the entry holds one value for both.
    // KHANDAQ (task 16, stage 3, part 3): a photo's dim moves on each side by itself, with its samples.
    person = entry;
    fitted = Wallpaper::fitBoth(dayPalette, nightPalette, night, entry, samplesFor(entry), &daySeeds,
                                &nightSeeds);
    heldBack = false;
    photoUnreadable = false;
    if (entry.kind == Wallpaper::Kind::Photo) {
        photoChoice = entry;
    }
    if (entry.kind == Wallpaper::Kind::Solid) {
        hasSolidColour = true;
        solidColour = entry.colour;
    }
    carry(shown());
    showState();
}

void AirWallpaperPage::pickSwatch(int index)
{
    const QVector<AirTokens::Derive::Swatch> swatches =
        Air::Derive::swatchesOf(Air::Derive::Seed::Ground);
    if (index < 0 || index >= swatches.size()) {
        return;
    }
    // A swatch is its light and its dark colour: both sides.
    Wallpaper::Entry entry = shown().kind == Wallpaper::Kind::Solid ? shown() : entryOf(solidId);
    entry.colour.light = swatches.at(index).light;
    entry.colour.dark = swatches.at(index).dark;
    choose(entry);
}

void AirWallpaperPage::pickOther()
{
    Wallpaper::Entry entry = shown().kind == Wallpaper::Kind::Solid ? shown() : entryOf(solidId);
    const Side side = sideInForce();
    // It opens on the colour of the side in force and writes that side only; the other keeps what it had.
    const QColor picked =
        pickColour ? pickColour(QColor::fromRgb(entry.colour.on(side)), window()) : QColor();
    if (!picked.isValid()) {
        return;
    }
    const QRgb colour = qRgb(picked.red(), picked.green(), picked.blue());
    (side == Side::Light ? entry.colour.light : entry.colour.dark) = colour;
    choose(entry);
}

void AirWallpaperPage::fixSide(Side side)
{
    for (const Wallpaper::Blend& blend : solidBlends) {
        if (blend.side != side || !blend.hasFix) {
            continue;
        }
        // That side takes the fix of fit_both; the other stays.
        Wallpaper::Entry entry = shown();
        (side == Side::Light ? entry.colour.light : entry.colour.dark) = blend.fix;
        choose(entry);
        return;
    }
}

void AirWallpaperPage::slid(Slider which, bool held)
{
    const int index = static_cast<int>(which);
    Wallpaper::Entry next = shown();
    const double value =
        Wallpaper::rounded(sliders[static_cast<size_t>(index)]->value() * stepOf(index));
    switch (which) {
    case Slider::Intensity:
        next.intensity = value;
        break;
    case Slider::Scale:
        next.scale = value;
        break;
    case Slider::Brightness:
        next.brightness = value;
        break;
    case Slider::Dim:
        // KHANDAQ (task 16, stage 3, part 3): the side in force; the other keeps its value.
        (sideInForce() == Side::Light ? next.dimLight : next.dimDark) = value;
        break;
    case Slider::Blur: {
        // The picture is blurred again when the slider is let go, off the main thread; meanwhile its value shows.
        const int blur = static_cast<int>(std::lround(value));
        sliderValues[static_cast<size_t>(index)]->setText(valueText(which, blur));
        if (!held && pendingIn(next) && blur != next.blur) {
            blurPhoto(blur);
        }
        return;
    }
    }
    if (held) {
        // The preview follows the hand; the fit runs when the slider is let go.
        person = next;
        heldBack = true;
        showState();
        return;
    }
    choose(next);
}

QString AirWallpaperPage::valueText(Slider which, double value) const
{
    // KHANDAQ (task 16, stage 3, part 3): blur a whole number in the app's digits with no unit, thousandths of the
    // picture's longer side; dim a whole percent.
    if (which == Slider::Blur) {
        return AirStrings::appDigits(
            Translator::locale().toString(static_cast<int>(std::lround(value))));
    }
    return percentText(value, which == Slider::Brightness);
}

QString AirWallpaperPage::movedText(const Wallpaper::Moved& moved) const
{
    Text name = Text::WallpaperBrightness;
    Slider slider = Slider::Brightness;
    if (moved.setting == Wallpaper::Setting::Intensity) {
        name = Text::WallpaperIntensity;
        slider = Slider::Intensity;
    } else if (moved.setting == Wallpaper::Setting::Dim) {
        // KHANDAQ (task 16, stage 3, part 3): a photo's dim, moved on the side that forced it.
        name = Text::WallpaperDim;
        slider = Slider::Dim;
    }
    const QString setting = AirStrings::text(name);
    const QString value = valueText(slider, moved.to);
    const bool byDay = moved.sides.contains(Side::Light);
    const bool byNight = moved.sides.contains(Side::Dark) || moved.sides.contains(Side::Black);
    // The side that forced it, when only one did; the black side is said as the dark theme.
    const Text words = byDay == byNight ? Text::WallpaperMoved
                       : byDay          ? Text::WallpaperMovedLight
                                        : Text::WallpaperMovedDark;
    return AirStrings::text(words).arg(setting, value);
}

QStringList AirWallpaperPage::noticeLines() const
{
    QStringList lines;
    // KHANDAQ (task 16, stage 3, part 3): a picture that did not open says so first; the page stays as it was.
    if (photoUnreadable) {
        lines.append(AirStrings::text(Text::WallpaperPhotoUnreadable));
    }
    if (!heldBack) {
        for (const Wallpaper::Moved& moved : fitted.moved) {
            lines.append(movedText(moved));
        }
    }
    const bool byDay = blendingSides.contains(Side::Light);
    const bool byNight = blendingSides.contains(Side::Dark) || blendingSides.contains(Side::Black);
    // A solid colour has a row for each side it blends on, as each has its Fix.
    if (shown().kind == Wallpaper::Kind::Solid) {
        if (byDay) {
            lines.append(AirStrings::text(Text::WallpaperBlendsLight));
        }
        if (byNight) {
            lines.append(AirStrings::text(Text::WallpaperBlendsDark));
        }
        return lines;
    }
    if (byDay && byNight) {
        lines.append(AirStrings::text(Text::ColoursBlends));
    } else if (byDay) {
        lines.append(AirStrings::text(Text::WallpaperBlendsLight));
    } else if (byNight) {
        lines.append(AirStrings::text(Text::WallpaperBlendsDark));
    }
    return lines;
}

void AirWallpaperPage::showNotices()
{
    // The row whose button was pressed goes once its click is over.
    while (QLayoutItem* const item = noticeRows->takeAt(0)) {
        if (QWidget* const widget = item->widget()) {
            widget->hide();
            widget->setParent(nullptr);
            widget->deleteLater();
        }
        delete item;
    }
    const QStringList lines = noticeLines();
    const int movedCount = heldBack ? 0 : fitted.moved.size();
    // The line of a picture that did not open stands before them.
    const int first = photoUnreadable ? 1 : 0;
    const bool solid = shown().kind == Wallpaper::Kind::Solid;
    for (int index = 0; index < lines.size(); ++index) {
        auto* const row = new QWidget(notices);
        row->setObjectName(QStringLiteral("wallpaperNotice%1").arg(index));
        auto* const box = new QHBoxLayout(row);
        box->setContentsMargins(0, 0, 0, 0);
        box->setSpacing(Space::s12);
        QLabel* const words = styledLabel(TextRole::Label, Color::Ink, row);
        words->setText(lines.at(index));
        words->setAlignment(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        box->addWidget(words, 1);
        // One Set back, on the first line of what moved: it puts back every value the person chose.
        if (index == first && movedCount > 0) {
            auto* const setBackButton = new AirButton(AirButton::Kind::Quiet, row);
            setBackButton->setObjectName(QStringLiteral("wallpaperSetBack"));
            setBackButton->setText(AirStrings::text(Text::WallpaperSetBack));
            connect(setBackButton, &AirButton::clicked, this, &AirWallpaperPage::setBack);
            box->addWidget(setBackButton);
        }
        // The warning of a side a solid colour blends on offers Fix, where there is one, at the end of its row.
        const int warning = index - first - movedCount;
        if (solid && warning >= 0 && warning < blendingSides.size()) {
            const Side side = blendingSides.at(warning);
            for (const Wallpaper::Blend& blend : solidBlends) {
                if (blend.side == side && blend.hasFix) {
                    auto* const fixButton = new AirButton(AirButton::Kind::Quiet, row);
                    fixButton->setObjectName(side == Side::Light ? QStringLiteral("wallpaperFixLight")
                                                                 : QStringLiteral("wallpaperFixDark"));
                    fixButton->setText(AirStrings::text(Text::ColoursFix));
                    connect(fixButton, &AirButton::clicked, this, [this, side] { fixSide(side); });
                    box->addWidget(fixButton);
                }
            }
        }
        noticeRows->addWidget(row);
    }
    notices->setVisible(!lines.isEmpty());
}

void AirWallpaperPage::showState()
{
    const Wallpaper::Entry now = shown();
    // Once per choice: the sides the wallpaper shown blends on, the preview's look and the tiles'.
    blendingSides.clear();
    solidBlends.clear();
    for (const Side side : {Side::Light, night}) {
        if (Wallpaper::blends(paletteFor(side), now, side, samplesFor(now))) {
            blendingSides.append(side);
            if (now.kind == Wallpaper::Kind::Solid && !chatKey.isEmpty()) {
                // Opening fits nothing, yet a solid colour's warning offers its Fix all the same.
                Wallpaper::Blend blend;
                blend.side = side;
                blend.hasFix = Wallpaper::solidFix(
                    now, side, side == Side::Light ? &daySeeds : &nightSeeds, &blend.fix);
                solidBlends.append(blend);
            }
        }
    }
    const Air::Derive::Palette inForce = AirWallpaper::paletteInForce();
    const bool dark = showsDark();
    preview->drawOver(withPicture(AirWallpaper::lookOf(now, inForce, dark)));
    const QString chosenId = tileIdOf(now);
    for (AirWallpaperTile* const made : tiles) {
        const bool marked = made->id() == chosenId;
        made->setLook(
            withPicture(AirWallpaper::lookOf(marked ? now : entryOf(made->id()), inForce, dark)));
        made->setMarked(marked);
    }
    const bool pattern = now.kind == Wallpaper::Kind::Pattern;
    const bool gradient = now.kind == Wallpaper::Kind::Gradient;
    // A solid colour is a chat's own: the page of every chat offers no setting for one a newer version wrote.
    const bool solid = now.kind == Wallpaper::Kind::Solid && !chatKey.isEmpty();
    sliderRows[static_cast<size_t>(Slider::Intensity)]->setVisible(pattern);
    sliderRows[static_cast<size_t>(Slider::Scale)]->setVisible(pattern);
    sliderRows[static_cast<size_t>(Slider::Brightness)]->setVisible(pattern || gradient || solid);
    solidGroup->setVisible(solid);
    if (solid) {
        solidGroup->showBothSides(dark, now.colour.light, now.colour.dark);
    }
    // KHANDAQ (task 16, stage 3, part 3): a photo's Dim; Blur only for one chosen here and not applied yet, else
    // the line in its place; Choose another photo under them.
    const bool photo = now.kind == Wallpaper::Kind::Photo;
    const bool pending = pendingIn(now);
    sliderRows[static_cast<size_t>(Slider::Dim)]->setVisible(photo);
    sliderRows[static_cast<size_t>(Slider::Blur)]->setVisible(photo && pending);
    blurAgain->setVisible(photo && !pending);
    chooseAnother->setVisible(photo);
    settingRows->setVisible(pattern || gradient || solid || photo);
    resetButton->setVisible(!chatKey.isEmpty() && ownEntry);
    const double values[] = {now.intensity, now.scale, now.brightness,
                             sideInForce() == Side::Light ? now.dimLight : now.dimDark,
                             static_cast<double>(now.blur)};
    for (int which = 0; which < 5; ++which) {
        // A blur being worked keeps the value the slider was let go at.
        if (static_cast<Slider>(which) == Slider::Blur && photoBlurring) {
            continue;
        }
        QSlider* const slider = sliders[static_cast<size_t>(which)];
        if (!slider->isSliderDown()) {
            const QSignalBlocker blocker(slider);
            slider->setValue(static_cast<int>(std::lround(values[which] / stepOf(which))));
        }
        sliderValues[static_cast<size_t>(which)]->setText(
            valueText(static_cast<Slider>(which), values[which]));
    }
    showNotices();
    showPhotoBusy();
    // The bar stays while an Apply waits for the photo's file.
    applyButton->setEnabled(!applyWaiting);
    bar->setVisible(hasChanges() || applyWaiting);
}

void AirWallpaperPage::showPhotoBusy()
{
    if (AirWallpaperTile* const photoTile = tile(photoId)) {
        photoTile->setBusy(photoBusy());
    }
}

void AirWallpaperPage::retranslate()
{
    back->setText(AirStrings::text(Text::SettingsBack));
    // A chat's page is titled with the chat's name.
    title->setText(chatKey.isEmpty() ? AirStrings::text(Text::SettingsChatWallpaper)
                                     : Names::isolate(chatName));
    // At the start edge of the interface, whatever script the chat's name is in.
    title->setAlignment(
        QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
    resetButton->setText(AirStrings::text(Text::WallpaperResetChat));
    solidGroup->retranslate();
    for (AirWallpaperTile* const made : tiles) {
        made->setText(tileName(made->id()));
        made->setAccessibleName(made->text());
        made->updateGeometry();
    }
    // A name of another length may take another number of lines.
    static_cast<TileFlow*>(tileFlow)->relayout();
    const Text names[] = {Text::WallpaperIntensity, Text::WallpaperScale, Text::WallpaperBrightness,
                          Text::WallpaperDim, Text::WallpaperBlur};
    for (int which = 0; which < 5; ++which) {
        sliderTitles[static_cast<size_t>(which)]->setText(AirStrings::text(names[which]));
        sliders[static_cast<size_t>(which)]->setAccessibleName(AirStrings::text(names[which]));
    }
    blurAgain->setText(AirStrings::text(Text::WallpaperBlurAgain));
    chooseAnother->setText(AirStrings::text(Text::WallpaperChooseAnother));
    cancelButton->setText(AirStrings::text(Text::Cancel));
    applyButton->setText(AirStrings::text(Text::SettingsApply));
    showState();
}

void AirWallpaperPage::setMargins(const QMargins& margins)
{
    column->setContentsMargins(margins);
}

void AirWallpaperPage::paintEvent(QPaintEvent* event)
{
    if (chatKey.isEmpty()) {
        QWidget::paintEvent(event);
        return;
    }
    QPainter painter(this);
    painter.fillRect(rect(), air().color(Color::Surface));
}

void AirWallpaperPage::showEvent(QShowEvent* event)
{
    QWidget::showEvent(event);
    if (!chatKey.isEmpty()) {
        back->setFocus(Qt::OtherFocusReason);
    }
    // KHANDAQ (task 16, stage 3, part 3): the stored photo's picture, dropped when the page went, is read again.
    if (photoChoice.kind == Wallpaper::Kind::Photo && previewPicture.isNull() && !photoPending) {
        readStoredPhoto();
        showState();
    }
}

void AirWallpaperPage::hideEvent(QHideEvent* event)
{
    // As Settings does for the page of every chat: hidden, the page writes nothing and stays.
    if (!chatKey.isEmpty()) {
        cancel();
    }
    // KHANDAQ (task 16, stage 3, part 3): the pictures of a photo and its work go with the page; a photo chosen and
    // not applied goes too, so the page puts back what it opened with.
    if (photoPending || applyWaiting) {
        cancel();
    }
    dropPhoto();
    QWidget::hideEvent(event);
}

void AirWallpaperPage::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange) {
        title->setAlignment(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
    }
    QWidget::changeEvent(event);
}

void AirWallpaperPage::keyPressEvent(QKeyEvent* event)
{
    if (!chatKey.isEmpty() && event->key() == Qt::Key_Escape) {
        emit backRequested();
        event->accept();
        return;
    }
    QWidget::keyPressEvent(event);
}

void AirWallpaperPage::restyle()
{
    scroller->setStyleSheet(QStringLiteral("QScrollArea { background: transparent; }"));
    scroller->viewport()->setAutoFillBackground(false);
    scroller->widget()->setAutoFillBackground(false);
    for (QLabel* const made : findChildren<QLabel*>()) {
        const QVariant role = made->property(roleProperty);
        if (role.isValid()) {
            made->setFont(air().font(static_cast<TextRole>(role.toInt())));
            AirPaint::textColor(made,
                                air().color(static_cast<Color>(made->property(colorProperty).toInt())));
        }
    }
    // A new side or theme: the looks and the warnings again, nothing fitted again.
    refreshPalettes();
    if (preview) {
        showState();
    }
    update();
}
