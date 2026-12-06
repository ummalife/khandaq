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

#include "airwallpaperlayer.h"

#include "src/widget/air/airstyle.h"

#include <QBrush>
#include <QColor>
#include <QLinearGradient>
#include <QPainter>
#include <QPainterPath>
#include <QPen>
#include <QRadialGradient>
#include <QTransform>

#include <algorithm>
#include <cmath>

namespace AirWallpaper {

namespace {

namespace Spec = AirTokens::Backgrounds;
using Air::Wallpaper::Kind;
using AirTokens::Color;

/** The current and the previous: what the budget of "Performance" keeps of a tile or a layer. */
constexpr int keptAtMost = 2;
/** A layer stretched over its area holds at most 1 MB of 32 bit pixels. */
constexpr double layerPixels = 1024.0 * 1024.0 / 4.0;
constexpr double pi = 3.14159265358979323846;

QRgb roleOf(const Air::Derive::Palette& palette, Color color)
{
    const QRgb value = palette[static_cast<size_t>(color)];
    return qRgb(qRed(value), qGreen(value), qBlue(value));
}

const Spec::PatternSpec& specOf(Air::Wallpaper::Pattern pattern)
{
    return Spec::patterns[static_cast<int>(pattern)];
}

/** colour at an alpha; transparent keeps the colour, so a fade to it never darkens on the way. */
QColor alphaOf(QRgb colour, double alpha)
{
    QColor out = QColor::fromRgb(colour);
    out.setAlphaF(std::max(0.0, std::min(1.0, alpha)));
    return out;
}

QImage drawLayer(const Look& look, const QSize& area, qreal ratio)
{
    // At most 1 MB, stretched over the area: soft shapes and gradients lose nothing to it.
    const double devicePixels = area.width() * ratio * area.height() * ratio;
    const double shrink = devicePixels > layerPixels ? std::sqrt(layerPixels / devicePixels) : 1.0;
    const int width = std::max(1, static_cast<int>(std::floor(area.width() * ratio * shrink)));
    const int height = std::max(1, static_cast<int>(std::floor(area.height() * ratio * shrink)));
    QImage image(width, height, QImage::Format_RGB32);
    QPainter painter(&image);
    painter.setRenderHint(QPainter::Antialiasing);
    const double w = area.width();
    const double h = area.height();
    painter.scale(width / w, height / h);
    const QRectF all(0.0, 0.0, w, h);
    painter.fillRect(all, QColor::fromRgb(look.ground));
    const Air::Wallpaper::Entry& entry = look.entry;
    if (entry.kind == Kind::Gradient) {
        if (entry.gradient == Air::Wallpaper::Gradient::Radial) {
            // From the top middle to the stop at 0.9 of the height, the stop beyond.
            QRadialGradient gradient(QPointF(Spec::radialCentreX * w, Spec::radialCentreY * h),
                                     Spec::radialRadius * h);
            gradient.setColorAt(0.0, QColor::fromRgb(look.ground));
            gradient.setColorAt(1.0, QColor::fromRgb(look.stop));
            painter.fillRect(all, gradient);
        } else {
            QLinearGradient gradient(0.0, 0.0, 0.0, h);
            gradient.setColorAt(0.0, QColor::fromRgb(look.ground));
            gradient.setColorAt(1.0, QColor::fromRgb(look.stop));
            painter.fillRect(all, gradient);
        }
        return image;
    }
    const Spec::PatternSpec& spec = specOf(entry.pattern);
    if (spec.kind == Spec::PatternKind::Blobs) {
        // Elliptical fades, linear from the colour at the soft share of the ink's alpha in the middle (as the waves
        // take it) to nothing at the edge.
        for (int index = spec.firstBlob; index < spec.firstBlob + spec.blobCount; ++index) {
            const Spec::Blob& blob = Spec::blobs[index];
            const QRgb colour = blob.role == Spec::BlobRole::Own ? look.own : look.seen;
            QRadialGradient fade(QPointF(0.0, 0.0), 1.0);
            fade.setColorAt(0.0, alphaOf(colour, look.alpha * Spec::inkAlphaSoft));
            fade.setColorAt(1.0, alphaOf(colour, 0.0));
            painter.save();
            painter.translate(blob.x * w, blob.y * h);
            painter.scale(blob.rx * w, blob.ry * h);
            painter.fillRect(QRectF(-1.0, -1.0, 2.0, 2.0), fade);
            painter.restore();
        }
    } else if (spec.kind == Spec::PatternKind::Bands) {
        // Under each wave, through its value every wave-step and straight down to the bottom corners; they stack.
        const QColor ink = alphaOf(look.ink, look.alpha * Spec::inkAlphaSoft);
        for (int index = spec.firstBand; index < spec.firstBand + spec.bandCount; ++index) {
            const Spec::Band& band = Spec::bands[index];
            const auto valueAt = [&band, w, h](double x) {
                return (band.y
                        + band.amplitude * std::sin(2.0 * pi * (x / w / band.period + band.phase)))
                       * h;
            };
            QPainterPath wave(QPointF(0.0, h));
            for (double x = 0.0; x < w; x += Spec::waveStep) {
                wave.lineTo(x, valueAt(x));
            }
            wave.lineTo(w, valueAt(w));
            wave.lineTo(w, h);
            wave.closeSubpath();
            painter.fillPath(wave, ink);
        }
    }
    return image;
}
} // namespace

bool Look::plain() const
{
    switch (entry.kind) {
    case Kind::Gradient:
        return stop == ground;
    case Kind::Pattern:
        return false;
    case Kind::Photo:
        return picture.isNull();
    case Kind::None:
    case Kind::Solid:
        break;
    }
    return true;
}

bool Look::operator==(const Look& other) const
{
    return entry == other.entry && ground == other.ground && stop == other.stop && ink == other.ink
           && own == other.own && seen == other.seen && alpha == other.alpha
           && picture.cacheKey() == other.picture.cacheKey() && veil == other.veil;
}

bool Look::operator!=(const Look& other) const
{
    return !(*this == other);
}

Look lookOf(const Air::Wallpaper::Entry& entry, const Air::Derive::Palette& palette, bool dark)
{
    Look look;
    look.entry = entry;
    const QRgb chatGround = roleOf(palette, Color::ChatGround);
    look.ink = roleOf(palette, Color::Ink3);
    look.own = roleOf(palette, Color::BubbleOwn);
    look.seen = roleOf(palette, Color::MarkSeen);
    switch (look.entry.kind) {
    case Kind::Solid:
        look.ground = Air::Wallpaper::groundOf(dark ? look.entry.colour.dark : look.entry.colour.light,
                                               look.entry.brightness);
        break;
    case Kind::Gradient: {
        const std::array<QRgb, 2> stops =
            Air::Wallpaper::gradientStops(palette, look.entry.brightness);
        look.ground = stops[0];
        look.stop = stops[1];
        break;
    }
    case Kind::Pattern:
        look.ground = Air::Wallpaper::groundOf(chatGround, look.entry.brightness);
        look.alpha = Air::Wallpaper::patternAlpha(look.entry.intensity);
        break;
    case Kind::Photo:
        // KHANDAQ (task 16, stage 3, part 3): under the picture the ground, over it the ground at the dim of the side.
        look.ground = chatGround;
        look.veil =
            Air::Wallpaper::withAlpha(chatGround, dark ? look.entry.dimDark : look.entry.dimLight);
        break;
    case Kind::None:
        look.ground = chatGround;
        break;
    }
    return look;
}

Air::Derive::Palette paletteInForce()
{
    Air::Derive::Palette palette = Air::Derive::Palette();
    const AirStyle& air = AirStyle::instance();
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        palette[static_cast<size_t>(index)] = air.color(static_cast<Color>(index)).rgba();
    }
    return palette;
}

QImage drawTile(Air::Wallpaper::Pattern pattern, double scale, qreal ratio, QRgb ink)
{
    const Spec::PatternSpec& spec = specOf(pattern);
    // Whole device pixels, so the tile repeats without a seam; the geometry fills them exactly.
    const double unit = Spec::unit * scale * ratio;
    const int width = std::max(1, static_cast<int>(std::lround(spec.tileWidth * unit)));
    const int height = std::max(1, static_cast<int>(std::lround(spec.tileHeight * unit)));
    QImage image(width, height, QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    if (spec.kind != Spec::PatternKind::Tile) {
        return image;
    }
    const double sx = width / spec.tileWidth;
    const double sy = height / spec.tileHeight;
    // The tile and the eight around it: the strokes of a neighbour that reach into it are drawn too.
    QPainterPath strokes;
    QPainterPath dots;
    for (int across = -1; across <= 1; ++across) {
        for (int down = -1; down <= 1; ++down) {
            const double ox = across * spec.tileWidth;
            const double oy = down * spec.tileHeight;
            for (int line = spec.firstLine; line < spec.firstLine + spec.lineCount; ++line) {
                const Spec::Polyline& polyline = Spec::polylines[line];
                for (int point = 0; point < polyline.count; ++point) {
                    const double* const at = Spec::points + polyline.first + 2 * point;
                    const QPointF place((at[0] + ox) * sx, (at[1] + oy) * sy);
                    if (point == 0) {
                        strokes.moveTo(place);
                    } else {
                        strokes.lineTo(place);
                    }
                }
                if (spec.closed) {
                    strokes.closeSubpath();
                }
            }
            for (int index = spec.firstDot; index < spec.firstDot + spec.dotCount; ++index) {
                const Spec::Dot& dot = Spec::dots[index];
                dots.addEllipse(QPointF((dot.x + ox) * sx, (dot.y + oy) * sy), dot.r * sx, dot.r * sy);
            }
        }
    }
    // Once at full opacity: where two strokes cross, the tile is no darker than one.
    QPainter painter(&image);
    painter.setRenderHint(QPainter::Antialiasing);
    const QColor colour = QColor::fromRgb(ink);
    // The stroke keeps its width at every scale; the dots grow with the tile.
    painter.strokePath(strokes, QPen(colour, Spec::stroke * ratio, Qt::SolidLine, Qt::RoundCap,
                                     Qt::RoundJoin));
    painter.fillPath(dots, colour);
    return image;
}

Tiles& Tiles::shared()
{
    static Tiles tiles;
    return tiles;
}

QImage Tiles::tile(Air::Wallpaper::Pattern pattern, double scale, qreal ratio, QRgb ink)
{
    for (const Kept& kept : tiles) {
        if (kept.pattern == pattern && kept.scale == scale && kept.ratio == ratio && kept.ink == ink) {
            return kept.image;
        }
    }
    ++drawn;
    tiles.append(Kept{pattern, scale, ratio, ink, drawTile(pattern, scale, ratio, ink)});
    while (tiles.size() > keptAtMost) {
        tiles.removeFirst();
    }
    return tiles.constLast().image;
}

int Tiles::made() const
{
    return drawn;
}

int Tiles::kept() const
{
    return tiles.size();
}

void Tiles::clear()
{
    tiles.clear();
    drawn = 0;
}

Layers& Layers::shared()
{
    static Layers layers;
    return layers;
}

QImage Layers::layer(const Look& look, const QSize& area, qreal ratio)
{
    for (const Kept& kept : layers) {
        if (kept.look == look && kept.area == area && kept.ratio == ratio) {
            return kept.image;
        }
    }
    ++drawn;
    layers.append(Kept{look, area, ratio, drawLayer(look, area, ratio)});
    while (layers.size() > keptAtMost) {
        layers.removeFirst();
    }
    return layers.constLast().image;
}

int Layers::made() const
{
    return drawn;
}

int Layers::kept() const
{
    return layers.size();
}

void Layers::clear()
{
    layers.clear();
    drawn = 0;
}

void paint(QPainter& painter, const QRect& target, const QRect& area, const Look& look, qreal ratio)
{
    if (target.isEmpty()) {
        return;
    }
    const QColor ground = QColor::fromRgb(look.ground);
    if (look.plain() || area.isEmpty()) {
        painter.fillRect(target, ground);
        return;
    }
    painter.save();
    painter.fillRect(target, ground);
    if (look.entry.kind == Kind::Photo) {
        // KHANDAQ (task 16, stage 3, part 3): aspect-filled and centred, never stretched nor mirrored; a cut of the
        // area's size in device pixels is laid one to one.
        const QSizeF picture(look.picture.size());
        const double scale =
            std::max(area.width() / picture.width(), area.height() / picture.height());
        const QSizeF shown(area.width() / scale, area.height() / scale);
        const QRectF source(QPointF((picture.width() - shown.width()) / 2.0,
                                    (picture.height() - shown.height()) / 2.0),
                            shown);
        painter.setClipRect(target, Qt::IntersectClip);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        painter.drawImage(QRectF(area), look.picture, source);
        painter.fillRect(target, QColor::fromRgba(look.veil));
        painter.restore();
        return;
    }
    const Spec::PatternSpec& spec = specOf(look.entry.pattern);
    if (look.entry.kind == Kind::Pattern && spec.kind == Spec::PatternKind::Tile) {
        // The tile repeats from the area's top left corner, one of its pixels to one of the device's.
        const QImage tile =
            Tiles::shared().tile(look.entry.pattern, look.entry.scale, ratio, look.ink);
        QBrush brush(tile);
        brush.setTransform(
            QTransform::fromTranslate(area.left(), area.top()).scale(1.0 / ratio, 1.0 / ratio));
        painter.setOpacity(look.alpha);
        painter.fillRect(target, brush);
    } else {
        painter.setClipRect(target, Qt::IntersectClip);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        painter.drawImage(QRectF(area), Layers::shared().layer(look, area.size(), ratio));
    }
    painter.restore();
}

} // namespace AirWallpaper
