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

#include "airphotoeditor.h"

#include "src/model/air/airfilesteps.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QAction>
#include <QApplication>
#include <QFontMetrics>
#include <QGridLayout>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMenu>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QScreen>
#include <QTextEdit>
#include <QTransform>
#include <QVBoxLayout>
#include <QWindow>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <cmath>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;
namespace Edits = Air::PhotoEdit;
namespace Markup = Air::PhotoMarkup;

namespace {

const AirStyle& air()
{
    return AirStyle::instance();
}

/** The editor is a media screen, dark in both themes as the call screens are: it takes the dark palette. */
QColor dark(Color role)
{
    return AirStyle::darkColor(role);
}

/** Room round the photo in its view, for the handles of a frame at its edge. */
constexpr int viewMargin = Space::s24;
/** How far from a corner or an edge of the frame a press takes hold of it, in pixels of the screen. */
constexpr int reach = Space::s12;
/** The marks at the corners and the middles of the edges of the frame: their length and thickness. */
constexpr int handleLength = Space::s16;
constexpr int handleThickness = 3;
/** The lines of thirds while the frame is dragged: how much of white they are. */
constexpr qreal thirdsOpacity = 0.45;
/** A control that cannot act now: how much of it shows. */
constexpr qreal disabledOpacity = 0.4;

/**
 * Where the focus goes back to once an editor closes: the widget with the focus, or, while its window is not the
 * active one (a menu that opened the editor just went, another app is in front), the one that has it in that window.
 */
QWidget* focusBefore(QWidget* window)
{
    QWidget* const focused = QApplication::focusWidget();
    return focused ? focused : window->focusWidget();
}

/** picture turned turns quarters to the left (Air::PhotoEdit::applied turns the same way). */
QImage turnedPicture(const QImage& picture, int turns)
{
    return turns % 4 == 0 ? picture : picture.transformed(QTransform().rotate(-90.0 * (turns % 4)));
}

/** The longer side of the picture the view draws: the screen's longer side in its pixels, within reason. */
int previewLongest(const QWidget* window)
{
    // QWidget::screen() is newer than the Qt of the Windows build (5.12): the screen of the window's own handle.
    const QWindow* const handle = window->window()->windowHandle();
    const QScreen* const screen = handle && handle->screen() ? handle->screen() : QGuiApplication::primaryScreen();
    if (!screen) {
        return Edits::longestSide;
    }
    const QSize size = screen->size() * screen->devicePixelRatio();
    return std::max(Size::bubbleMeasure, std::min(Edits::readLongest, std::max(size.width(), size.height())));
}

/**
 * A control of the editor: words on the dark ground. Text is the bar's Cancel (a translucent white plate under the
 * pointer), Filled its Done (white, the words in the dark ground's colour), Chip a proportion or a tool (translucent
 * white, white once pressed), as the call screens draw their switches.
 */
class MediaButton final : public QAbstractButton
{
public:
    enum class Kind
    {
        Text,
        Filled,
        Chip,
    };

    MediaButton(Kind kind_, QWidget* parent)
        : QAbstractButton(parent)
        , kind{kind_}
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::TabFocus);
        setAttribute(Qt::WA_Hover, true);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    }

    QSize sizeHint() const override
    {
        const int words = QFontMetrics(font()).horizontalAdvance(text());
        return QSize(words + 2 * Space::s16, Size::control);
    }

    QSize minimumSizeHint() const override
    {
        return sizeHint();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        if (!isEnabled()) {
            painter.setOpacity(disabledOpacity);
        }
        const bool white = kind == Kind::Filled || (kind == Kind::Chip && isChecked());
        QColor fill;
        if (white) {
            fill = dark(Color::FixedWhite);
        } else if (kind == Kind::Chip || ((underMouse() || isDown()) && isEnabled())) {
            fill = dark(Color::MediaControl);
        }
        const QRectF box = QRectF(rect()).adjusted(Stroke::focus, Stroke::focus, -Stroke::focus, -Stroke::focus);
        AirPaint::box(painter, box, Radius::round, fill, QColor());
        painter.setPen(white ? dark(Color::LockTop) : dark(Color::FixedWhite));
        painter.setFont(font());
        painter.drawText(box, Qt::AlignCenter | Qt::TextSingleLine, text());
        if (AirPaint::keyboardFocus(this)) {
            painter.setOpacity(1);
            AirPaint::focusRing(painter, QRectF(rect()), Radius::round, dark(Color::Focus));
        }
    }

private:
    Kind kind;
};

/**
 * The photo and its frame. It draws the picture as turned, fitted into it, the part outside the frame dimmed, the
 * frame in white with marks at its corners and the middles of its edges, and the lines of thirds while it is dragged.
 * A drag moves the frame or its edges; the arrows move it, with Alt its right and bottom edges.
 */
class CropView final : public QWidget
{
public:
    explicit CropView(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("photoCanvas"));
        setFocusPolicy(Qt::StrongFocus);
        setMouseTracking(true);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Expanding);
    }

    /** The picture as turned, at the size of the screen, and the size of the photo it stands for. */
    void setPicture(const QImage& shown_, const QSize& full_)
    {
        shown = shown_;
        full = full_;
        cache = QPixmap();
        update();
    }

    void setFrame(const QRect& frame_)
    {
        frame = frame_;
        update();
    }

    QRect frameOf() const
    {
        return frame;
    }

    void setRatio(double ratio_)
    {
        ratio = ratio_;
    }

    /** The frame in the view's own coordinates. */
    QRect frameOnScreen() const
    {
        return toScreen(frame).toAlignedRect();
    }

    /** Told each time the person moves the frame. */
    std::function<void(const QRect&)> changed;

protected:
    void paintEvent(QPaintEvent*) override
    {
        const QRectF where = place();
        if (shown.isNull() || where.isEmpty()) {
            return;
        }
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const qreal pixelRatio = devicePixelRatioF();
        const QSize pixels = (where.size() * pixelRatio).toSize();
        if (cache.isNull() || cache.size() != pixels) {
            cache = QPixmap::fromImage(
                shown.scaled(pixels, Qt::IgnoreAspectRatio, Qt::SmoothTransformation));
            cache.setDevicePixelRatio(pixelRatio);
        }
        painter.drawPixmap(where.topLeft(), cache);

        const QRectF box = toScreen(frame);
        QPainterPath outside;
        outside.setFillRule(Qt::OddEvenFill);
        outside.addRect(where);
        outside.addRect(box);
        painter.fillPath(outside, dark(Color::Scrim));

        const QColor white = dark(Color::FixedWhite);
        if (dragging) {
            painter.save();
            painter.setOpacity(thirdsOpacity);
            painter.setPen(QPen(white, Stroke::hairline));
            for (int i = 1; i < 3; ++i) {
                const qreal x = box.left() + box.width() * i / 3.0;
                const qreal y = box.top() + box.height() * i / 3.0;
                painter.drawLine(QPointF(x, box.top()), QPointF(x, box.bottom()));
                painter.drawLine(QPointF(box.left(), y), QPointF(box.right(), y));
            }
            painter.restore();
        }
        painter.setPen(QPen(white, Stroke::strong));
        painter.setBrush(Qt::NoBrush);
        painter.drawRect(box);

        // The marks stand just outside the frame's line, so they never cover the picture kept.
        painter.setPen(Qt::NoPen);
        painter.setBrush(white);
        const qreal t = handleThickness;
        const qreal l = std::min<qreal>(handleLength, std::min(box.width(), box.height()) / 2.0);
        const QRectF out = box.adjusted(-t, -t, t, t);
        for (const QPointF& corner : {out.topLeft(), out.topRight(), out.bottomLeft(), out.bottomRight()}) {
            const qreal x = corner.x() == out.left() ? out.left() : out.right() - l;
            const qreal y = corner.y() == out.top() ? out.top() : out.bottom() - l;
            const qreal xBar = corner.x() == out.left() ? out.left() : out.right() - t;
            const qreal yBar = corner.y() == out.top() ? out.top() : out.bottom() - t;
            painter.drawRect(QRectF(x, yBar, l, t));
            painter.drawRect(QRectF(xBar, y, t, l));
        }
        const QPointF middle = box.center();
        painter.drawRect(QRectF(middle.x() - l / 2.0, out.top(), l, t));
        painter.drawRect(QRectF(middle.x() - l / 2.0, out.bottom() - t, l, t));
        painter.drawRect(QRectF(out.left(), middle.y() - l / 2.0, t, l));
        painter.drawRect(QRectF(out.right() - t, middle.y() - l / 2.0, t, l));

        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, out.adjusted(-Stroke::focus - 1, -Stroke::focus - 1, Stroke::focus + 1,
                                                      Stroke::focus + 1),
                                0, dark(Color::Focus));
        }
    }

    void resizeEvent(QResizeEvent* event) override
    {
        QWidget::resizeEvent(event);
        cache = QPixmap();
    }

    void mousePressEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton) {
            QWidget::mousePressEvent(event);
            return;
        }
        setFocus(Qt::MouseFocusReason);
        grip = gripAt(event->pos());
        if (grip == Edits::Grip::None) {
            return;
        }
        pressedAt = event->pos();
        pressedFrame = frame;
        dragging = true;
        update();
    }

    void mouseMoveEvent(QMouseEvent* event) override
    {
        if (!dragging) {
            setCursor(cursorFor(gripAt(event->pos())));
            return;
        }
        const qreal scale = scaleOf();
        if (scale <= 0) {
            return;
        }
        const QPointF moved = QPointF(event->pos() - pressedAt) / scale;
        const QRect next = Edits::dragged(pressedFrame, grip, QPoint(qRound(moved.x()), qRound(moved.y())), full,
                                          ratio);
        if (next != frame) {
            frame = next;
            if (changed) {
                changed(frame);
            }
        }
        update();
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        if (event->button() == Qt::LeftButton && dragging) {
            dragging = false;
            grip = Edits::Grip::None;
            update();
        }
    }

    void keyPressEvent(QKeyEvent* event) override
    {
        int dx = 0;
        int dy = 0;
        switch (event->key()) {
        case Qt::Key_Left:
            dx = -1;
            break;
        case Qt::Key_Right:
            dx = 1;
            break;
        case Qt::Key_Up:
            dy = -1;
            break;
        case Qt::Key_Down:
            dy = 1;
            break;
        default:
            QWidget::keyPressEvent(event);
            return;
        }
        const Qt::KeyboardModifiers modifiers = event->modifiers() & ~Qt::KeypadModifier;
        const int step = Edits::keyStep(full) * (modifiers.testFlag(Qt::ShiftModifier) ? 10 : 1);
        const QPoint delta(dx * step, dy * step);
        const QRect next = modifiers.testFlag(Qt::AltModifier) ? Edits::resized(frame, delta, full, ratio)
                                                               : Edits::moved(frame, delta, full);
        if (next != frame) {
            frame = next;
            if (changed) {
                changed(frame);
            }
            update();
        }
        event->accept();
    }

    void focusInEvent(QFocusEvent* event) override
    {
        QWidget::focusInEvent(event);
        update();
    }

    void focusOutEvent(QFocusEvent* event) override
    {
        QWidget::focusOutEvent(event);
        update();
    }

private:
    /** Where the picture stands: fitted into the view, less the room round it, in the middle. */
    QRectF place() const
    {
        const QRectF area = QRectF(rect()).adjusted(viewMargin, viewMargin, -viewMargin, -viewMargin);
        if (full.isEmpty() || area.isEmpty()) {
            return QRectF();
        }
        const qreal scale = std::min(area.width() / full.width(), area.height() / full.height());
        const QSizeF size(full.width() * scale, full.height() * scale);
        return QRectF(area.center() - QPointF(size.width() / 2.0, size.height() / 2.0), size);
    }

    qreal scaleOf() const
    {
        const QRectF where = place();
        return full.isEmpty() ? 0 : where.width() / full.width();
    }

    QRectF toScreen(const QRect& rect) const
    {
        const QRectF where = place();
        const qreal scale = scaleOf();
        return QRectF(where.x() + rect.x() * scale, where.y() + rect.y() * scale, rect.width() * scale,
                      rect.height() * scale);
    }

    Edits::Grip gripAt(const QPoint& pos) const
    {
        const QRectF box = toScreen(frame);
        if (box.isEmpty()) {
            return Edits::Grip::None;
        }
        const bool nearLeft = std::abs(pos.x() - box.left()) <= reach;
        const bool nearRight = std::abs(pos.x() - box.right()) <= reach;
        const bool nearTop = std::abs(pos.y() - box.top()) <= reach;
        const bool nearBottom = std::abs(pos.y() - box.bottom()) <= reach;
        const bool acrossX = pos.x() >= box.left() - reach && pos.x() <= box.right() + reach;
        const bool acrossY = pos.y() >= box.top() - reach && pos.y() <= box.bottom() + reach;
        if (nearTop && nearLeft) {
            return Edits::Grip::TopLeft;
        }
        if (nearTop && nearRight) {
            return Edits::Grip::TopRight;
        }
        if (nearBottom && nearLeft) {
            return Edits::Grip::BottomLeft;
        }
        if (nearBottom && nearRight) {
            return Edits::Grip::BottomRight;
        }
        if (nearLeft && acrossY) {
            return Edits::Grip::Left;
        }
        if (nearRight && acrossY) {
            return Edits::Grip::Right;
        }
        if (nearTop && acrossX) {
            return Edits::Grip::Top;
        }
        if (nearBottom && acrossX) {
            return Edits::Grip::Bottom;
        }
        return box.contains(pos) ? Edits::Grip::Inside : Edits::Grip::None;
    }

    static Qt::CursorShape cursorFor(Edits::Grip grip)
    {
        switch (grip) {
        case Edits::Grip::Inside:
            return Qt::SizeAllCursor;
        case Edits::Grip::Left:
        case Edits::Grip::Right:
            return Qt::SizeHorCursor;
        case Edits::Grip::Top:
        case Edits::Grip::Bottom:
            return Qt::SizeVerCursor;
        case Edits::Grip::TopLeft:
        case Edits::Grip::BottomRight:
            return Qt::SizeFDiagCursor;
        case Edits::Grip::TopRight:
        case Edits::Grip::BottomLeft:
            return Qt::SizeBDiagCursor;
        case Edits::Grip::None:
            break;
        }
        return Qt::ArrowCursor;
    }

    QImage shown;
    QSize full;
    QRect frame;
    double ratio = 0;
    QPixmap cache;
    Edits::Grip grip = Edits::Grip::None;
    QPoint pressedAt;
    QRect pressedFrame;
    bool dragging = false;
};

/** The words of a proportion's button: Original in our words, the others in the digits of the app. */
QString ratioWords(Edits::Ratio ratio)
{
    switch (ratio) {
    case Edits::Ratio::Original:
        return AirStrings::text(Text::PhotoCropOriginal);
    case Edits::Ratio::Square:
        return AirStrings::isolatedValue(AirStrings::appDigits(QStringLiteral("1:1")));
    case Edits::Ratio::FourThree:
        return AirStrings::isolatedValue(AirStrings::appDigits(QStringLiteral("4:3")));
    case Edits::Ratio::ThreeFour:
        return AirStrings::isolatedValue(AirStrings::appDigits(QStringLiteral("3:4")));
    case Edits::Ratio::SixteenNine:
        return AirStrings::isolatedValue(AirStrings::appDigits(QStringLiteral("16:9")));
    case Edits::Ratio::NineSixteen:
        return AirStrings::isolatedValue(AirStrings::appDigits(QStringLiteral("9:16")));
    case Edits::Ratio::Free:
        break;
    }
    return QString();
}

CropView* viewOf(QWidget* view)
{
    return static_cast<CropView*>(view);
}

/** A swatch's ring: white and thick round the colour chosen, faint round the others, so black shows on the dark. */
constexpr qreal chosenRing = 3;
constexpr qreal faintRingOpacity = 0.5;

/** A colour of the lines and the words: a round of it, ringed, under the photo. */
class Swatch final : public QAbstractButton
{
public:
    Swatch(QRgb colour_, QWidget* parent)
        : QAbstractButton(parent)
        , colour{colour_}
    {
        setCheckable(true);
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::TabFocus);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    }

    QSize sizeHint() const override
    {
        return QSize(Size::control, Size::control);
    }

    QSize minimumSizeHint() const override
    {
        return sizeHint();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        if (!isEnabled()) {
            painter.setOpacity(disabledOpacity);
        }
        const qreal ring = isChecked() ? chosenRing : Stroke::strong;
        const qreal inset = Stroke::focus + ring / 2.0 + 1;
        QColor edge = dark(Color::FixedWhite);
        if (!isChecked()) {
            edge.setAlphaF(faintRingOpacity);
        }
        painter.setPen(QPen(edge, ring));
        painter.setBrush(QColor::fromRgba(colour));
        painter.drawEllipse(QRectF(rect()).adjusted(inset, inset, -inset, -inset));
        if (AirPaint::keyboardFocus(this)) {
            painter.setOpacity(1);
            AirPaint::focusRing(painter, QRectF(rect()), Radius::round, dark(Color::Focus));
        }
    }

private:
    QRgb colour;
};

/**
 * The photo drawn on. It draws the picture fitted into it and the marks over it, in the picture's pixels as the copy
 * written has them. A drag that starts on the picture draws a line in the colour chosen, a click a dot; one that starts
 * on words moves them. The arrows move the words put or moved last, Shift ten times as far.
 */
class MarkupView final : public QWidget
{
public:
    explicit MarkupView(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("photoMarkupCanvas"));
        setFocusPolicy(Qt::StrongFocus);
        setMouseTracking(true);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Expanding);
    }

    /** The picture at the size of the screen, the size of the photo it stands for, and the face of the words. */
    void setPicture(const QImage& shown_, const QSize& full_, const QFont& face_)
    {
        shown = shown_;
        full = full_;
        face = face_;
        cache = QPixmap();
        update();
    }

    void setColour(QRgb colour_)
    {
        colour = colour_;
    }

    const QVector<Markup::Mark>& marksOf() const
    {
        return marks;
    }

    void addWords(const Markup::Mark& words)
    {
        marks.append(words);
        lastWords = marks.size() - 1;
        tell();
    }

    /** Takes the last mark back; whether there was one. */
    bool undo()
    {
        if (marks.isEmpty()) {
            return false;
        }
        dragged = -1;
        marks.removeLast();
        if (lastWords >= marks.size()) {
            lastWords = -1;
            for (int i = marks.size() - 1; i >= 0; --i) {
                if (marks.at(i).kind == Markup::Mark::Kind::Words) {
                    lastWords = i;
                    break;
                }
            }
        }
        tell();
        return true;
    }

    QPointF toScreen(const QPointF& inPicture) const
    {
        const QRectF where = place();
        const qreal scale = scaleOf();
        return where.topLeft() + inPicture * scale;
    }

    /** Told each time a mark is added or taken back. */
    std::function<void()> changed;

protected:
    void paintEvent(QPaintEvent*) override
    {
        const QRectF where = place();
        if (shown.isNull() || where.isEmpty()) {
            return;
        }
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const qreal pixelRatio = devicePixelRatioF();
        const QSize pixels = (where.size() * pixelRatio).toSize();
        if (cache.isNull() || cache.size() != pixels) {
            cache = QPixmap::fromImage(shown.scaled(pixels, Qt::IgnoreAspectRatio, Qt::SmoothTransformation));
            cache.setDevicePixelRatio(pixelRatio);
        }
        painter.drawPixmap(where.topLeft(), cache);

        // The marks as the copy has them: in the picture's pixels, scaled to the screen, cut at its edges.
        painter.save();
        painter.setClipRect(where);
        painter.translate(where.topLeft());
        painter.scale(scaleOf(), scaleOf());
        for (const Markup::Mark& mark : marks) {
            Markup::paint(painter, mark, face);
        }
        if (drawing) {
            Markup::paint(painter, stroke, face);
        }
        painter.restore();

        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, where.adjusted(-Stroke::focus - 1, -Stroke::focus - 1, Stroke::focus + 1,
                                                        Stroke::focus + 1),
                                0, dark(Color::Focus));
        }
    }

    void resizeEvent(QResizeEvent* event) override
    {
        QWidget::resizeEvent(event);
        cache = QPixmap();
    }

    void mousePressEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton || full.isEmpty()) {
            QWidget::mousePressEvent(event);
            return;
        }
        setFocus(Qt::MouseFocusReason);
        const QPointF at = toPicture(event->pos());
        dragged = Markup::wordsAt(marks, at, face);
        if (dragged >= 0) {
            dragOffset = marks.at(dragged).at - at;
            lastWords = dragged;
            return;
        }
        if (!place().contains(event->pos())) {
            return;
        }
        stroke = Markup::line(colour, full, at);
        drawing = true;
        update();
    }

    void mouseMoveEvent(QMouseEvent* event) override
    {
        const QPointF at = toPicture(event->pos());
        if (dragged >= 0 && dragged < marks.size()) {
            marks[dragged].at = Markup::keptOn(at + dragOffset, full);
            update();
            return;
        }
        if (drawing) {
            // A point a pixel of the screen from the last one at least: a line as fine as the pointer went.
            const QPointF step = (at - stroke.points.last()) * scaleOf();
            if (std::abs(step.x()) + std::abs(step.y()) >= 1) {
                stroke.points.append(at);
                update();
            }
            return;
        }
        if (Markup::wordsAt(marks, at, face) >= 0) {
            setCursor(Qt::SizeAllCursor);
        } else {
            setCursor(place().contains(event->pos()) ? Qt::CrossCursor : Qt::ArrowCursor);
        }
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton) {
            return;
        }
        dragged = -1;
        if (drawing) {
            drawing = false;
            marks.append(stroke);
            stroke = Markup::Mark();
            tell();
        }
    }

    void keyPressEvent(QKeyEvent* event) override
    {
        int dx = 0;
        int dy = 0;
        switch (event->key()) {
        case Qt::Key_Left:
            dx = -1;
            break;
        case Qt::Key_Right:
            dx = 1;
            break;
        case Qt::Key_Up:
            dy = -1;
            break;
        case Qt::Key_Down:
            dy = 1;
            break;
        default:
            QWidget::keyPressEvent(event);
            return;
        }
        event->accept();
        if (lastWords < 0 || lastWords >= marks.size()) {
            return;
        }
        const Qt::KeyboardModifiers modifiers = event->modifiers() & ~Qt::KeypadModifier;
        const int step = Edits::keyStep(full) * (modifiers.testFlag(Qt::ShiftModifier) ? 10 : 1);
        Markup::Mark& words = marks[lastWords];
        words.at = Markup::keptOn(words.at + QPointF(dx * step, dy * step), full);
        update();
    }

    void focusInEvent(QFocusEvent* event) override
    {
        QWidget::focusInEvent(event);
        update();
    }

    void focusOutEvent(QFocusEvent* event) override
    {
        QWidget::focusOutEvent(event);
        update();
    }

private:
    /** Where the picture stands: fitted into the view, less the room round it, in the middle. */
    QRectF place() const
    {
        const QRectF area = QRectF(rect()).adjusted(viewMargin, viewMargin, -viewMargin, -viewMargin);
        if (full.isEmpty() || area.isEmpty()) {
            return QRectF();
        }
        const qreal scale = std::min(area.width() / full.width(), area.height() / full.height());
        const QSizeF size(full.width() * scale, full.height() * scale);
        return QRectF(area.center() - QPointF(size.width() / 2.0, size.height() / 2.0), size);
    }

    qreal scaleOf() const
    {
        return full.isEmpty() ? 0 : place().width() / full.width();
    }

    QPointF toPicture(const QPointF& onScreen) const
    {
        const qreal scale = scaleOf();
        return scale <= 0 ? QPointF() : (onScreen - place().topLeft()) / scale;
    }

    void tell()
    {
        update();
        if (changed) {
            changed();
        }
    }

    QImage shown;
    QSize full;
    QFont face;
    QPixmap cache;
    QRgb colour = Markup::rgbOf(Markup::Colour::White);
    QVector<Markup::Mark> marks;
    /** The line being drawn, until the button is let go. */
    Markup::Mark stroke;
    bool drawing = false;
    /** The words being dragged, and where the press took them. */
    int dragged = -1;
    QPointF dragOffset;
    /** The words the arrows move: the ones put or moved last. */
    int lastWords = -1;
};

MarkupView* markupOf(QWidget* view)
{
    return static_cast<MarkupView*>(view);
}

/** The name of a colour, as its swatch says it. */
QString colourWords(Markup::Colour colour)
{
    switch (colour) {
    case Markup::Colour::White:
        return AirStrings::text(Text::PhotoMarkupWhite);
    case Markup::Colour::Black:
        return AirStrings::text(Text::PhotoMarkupBlack);
    case Markup::Colour::Red:
        return AirStrings::text(Text::PhotoMarkupRed);
    case Markup::Colour::Yellow:
        return AirStrings::text(Text::PhotoMarkupYellow);
    case Markup::Colour::Green:
        return AirStrings::text(Text::PhotoMarkupGreen);
    case Markup::Colour::Blue:
        return AirStrings::text(Text::PhotoMarkupBlue);
    }
    return QString();
}

} // namespace

// ---- AirPhotoEditor ----

AirPhotoEditor* AirPhotoEditor::open(QWidget* anchor, const QImage& photo, const Edit& start,
                                     std::function<void(const Edit&)> whenDone)
{
    QWidget* const window = AirWindow::of(anchor);
    if (!window || photo.isNull()) {
        return nullptr;
    }
    auto* const editor = new AirPhotoEditor(window, photo, start);
    editor->onDone = std::move(whenDone);
    editor->setGeometry(window->rect());
    editor->show();
    editor->raise();
    editor->view->setFocus(Qt::OtherFocusReason);
    return editor;
}

AirPhotoEditor::AirPhotoEditor(QWidget* window, const QImage& photo, const Edit& start)
    : QWidget(window)
    , picture{photo}
    , current{start}
    , previousFocus{focusBefore(window)}
{
    setObjectName(QStringLiteral("photoEditor"));
    setFocusPolicy(Qt::NoFocus);
    setAttribute(Qt::WA_OpaquePaintEvent, true);

    const int longest = previewLongest(window);
    preview = std::max(picture.width(), picture.height()) > longest
                  ? picture.scaled(longest, longest, Qt::KeepAspectRatio, Qt::SmoothTransformation)
                  : picture;

    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s16);
    column->setSpacing(Space::s12);

    // Cancel at the start, the title in the middle whatever their widths, Done at the end.
    auto* const bar = new QGridLayout();
    bar->setContentsMargins(0, 0, 0, 0);
    bar->setColumnStretch(0, 1);
    bar->setColumnStretch(2, 1);
    auto* const cancel_ = new MediaButton(MediaButton::Kind::Text, this);
    cancel_->setObjectName(QStringLiteral("photoEditorCancel"));
    cancelButton = cancel_;
    title = new QLabel(this);
    title->setObjectName(QStringLiteral("photoEditorTitle"));
    title->setTextFormat(Qt::PlainText);
    title->setAlignment(Qt::AlignCenter);
    auto* const done_ = new MediaButton(MediaButton::Kind::Filled, this);
    done_->setObjectName(QStringLiteral("photoEditorDone"));
    doneButton = done_;
    bar->addWidget(cancelButton, 0, 0, Qt::AlignLeading | Qt::AlignVCenter);
    bar->addWidget(title, 0, 1, Qt::AlignCenter);
    bar->addWidget(doneButton, 0, 2, Qt::AlignTrailing | Qt::AlignVCenter);
    column->addLayout(bar);

    auto* const crop = new CropView(this);
    view = crop;
    column->addWidget(view, 1);

    auto* const ratios = new QHBoxLayout();
    ratios->setSpacing(Space::s8);
    ratios->addStretch(1);
    for (const Ratio ratio : {Ratio::Original, Ratio::Square, Ratio::FourThree, Ratio::ThreeFour,
                              Ratio::SixteenNine, Ratio::NineSixteen}) {
        auto* const button = new MediaButton(MediaButton::Kind::Chip, this);
        button->setObjectName(QStringLiteral("photoRatio%1").arg(static_cast<int>(ratio)));
        button->setCheckable(true);
        ratios->addWidget(button);
        ratioButtons.append(qMakePair(ratio, static_cast<QAbstractButton*>(button)));
        // The check follows the edit (showEdit), not the click.
        connect(button, &QAbstractButton::clicked, this, [this, ratio] { choose(ratio); });
    }
    ratios->addStretch(1);
    column->addLayout(ratios);

    auto* const tools = new QHBoxLayout();
    tools->setSpacing(Space::s8);
    tools->addStretch(1);
    auto* const rotate_ = new MediaButton(MediaButton::Kind::Chip, this);
    rotate_->setObjectName(QStringLiteral("photoRotate"));
    rotateButton = rotate_;
    auto* const setBack_ = new MediaButton(MediaButton::Kind::Chip, this);
    setBack_->setObjectName(QStringLiteral("photoSetBack"));
    setBackButton = setBack_;
    tools->addWidget(rotateButton);
    tools->addWidget(setBackButton);
    tools->addStretch(1);
    column->addLayout(tools);

    connect(cancelButton, &QAbstractButton::clicked, this, &AirPhotoEditor::cancel);
    connect(doneButton, &QAbstractButton::clicked, this, &AirPhotoEditor::done);
    connect(rotateButton, &QAbstractButton::clicked, this, &AirPhotoEditor::rotate);
    connect(setBackButton, &QAbstractButton::clicked, this, &AirPhotoEditor::setBack);
    crop->changed = [this](const QRect& frame) {
        current.crop = frame;
        showEdit();
    };

    window->installEventFilter(this);
    Translator::registerHandler(std::bind(&AirPhotoEditor::retranslate, this), this);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirPhotoEditor::restyle);
    retranslate();
    restyle();
    previewTurned = turnedPicture(preview, current.turns);
    viewOf(view)->setPicture(previewTurned, Edits::turnedSize(picture.size(), current.turns));
    showEdit();
}

AirPhotoEditor::~AirPhotoEditor()
{
    Translator::unregister(this);
}

AirPhotoEditor::Edit AirPhotoEditor::edit() const
{
    return current;
}

QRect AirPhotoEditor::frameOnScreen() const
{
    return viewOf(view)->frameOnScreen();
}

QWidget* AirPhotoEditor::canvas() const
{
    return view;
}

void AirPhotoEditor::rotate()
{
    current = Edits::turned(current, picture.size());
    previewTurned = turnedPicture(preview, current.turns);
    viewOf(view)->setPicture(previewTurned, Edits::turnedSize(picture.size(), current.turns));
    showEdit();
}

void AirPhotoEditor::choose(Ratio ratio)
{
    if (ratio == current.ratio && ratio != Ratio::Free) {
        // The proportions held pressed again: the frame stays where it is, free.
        current.ratio = Ratio::Free;
    } else {
        current = Edits::withRatio(current, ratio, picture.size());
    }
    showEdit();
}

void AirPhotoEditor::setBack()
{
    current = Edit();
    previewTurned = preview;
    viewOf(view)->setPicture(previewTurned, picture.size());
    showEdit();
}

void AirPhotoEditor::done()
{
    close(true);
}

void AirPhotoEditor::cancel()
{
    close(false);
}

void AirPhotoEditor::showEdit()
{
    const QSize turnedFull = Edits::turnedSize(picture.size(), current.turns);
    auto* const crop = viewOf(view);
    crop->setRatio(Edits::valueOf(current.ratio, turnedFull));
    crop->setFrame(Edits::frameOf(current, picture.size()));
    for (const auto& pair : ratioButtons) {
        pair.second->setChecked(pair.first == current.ratio);
    }
    const bool changed = !Edits::changesNothing(current, picture.size()) || current.ratio != Ratio::Free;
    if (!changed && setBackButton->hasFocus()) {
        // The focus does not fall out of the editor with the button that goes off.
        view->setFocus(Qt::OtherFocusReason);
    }
    setBackButton->setEnabled(changed);
}

void AirPhotoEditor::retranslate()
{
    cancelButton->setText(AirStrings::text(Text::PhotoCropCancel));
    doneButton->setText(AirStrings::text(Text::PhotoCropDone));
    title->setText(AirStrings::text(Text::PhotoCropTitle));
    setAccessibleName(title->text());
    view->setAccessibleName(AirStrings::text(Text::PhotoCropArea));
    for (const auto& pair : ratioButtons) {
        pair.second->setText(ratioWords(pair.first));
    }
    rotateButton->setText(AirStrings::text(Text::PhotoCropRotate));
    setBackButton->setText(AirStrings::text(Text::PhotoCropSetBack));
    for (QAbstractButton* const button : findChildren<QAbstractButton*>()) {
        button->updateGeometry();
    }
}

void AirPhotoEditor::restyle()
{
    for (QAbstractButton* const button : findChildren<QAbstractButton*>()) {
        button->setFont(air().font(TextRole::Label));
        button->updateGeometry();
    }
    title->setFont(air().font(TextRole::Heading));
    AirPaint::textColor(title, dark(Color::FixedWhite));
    update();
}

void AirPhotoEditor::close(bool withDone)
{
    if (closing) {
        return;
    }
    closing = true;
    hide();
    // Read once into a plain pointer (GCC's -Wnull-dereference, an error in the Windows build).
    if (QWidget* const back = previousFocus.data()) {
        back->setFocus(Qt::OtherFocusReason);
    }
    emit finished(withDone);
    if (withDone && onDone) {
        onDone(current);
    }
    deleteLater();
}

void AirPhotoEditor::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), dark(Color::LockTop));
}

void AirPhotoEditor::keyPressEvent(QKeyEvent* event)
{
    if (event->key() == Qt::Key_Escape) {
        cancel();
        return;
    }
    if (event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) {
        if (auto* const button = qobject_cast<QAbstractButton*>(QApplication::focusWidget())) {
            if (isAncestorOf(button)) {
                button->click();
                return;
            }
        }
        done();
        return;
    }
    QWidget::keyPressEvent(event);
}

bool AirPhotoEditor::event(QEvent* event)
{
    // The keys of the editor before any shortcut of the window behind it.
    if (event->type() == QEvent::ShortcutOverride) {
        auto* const key = static_cast<QKeyEvent*>(event);
        switch (key->key()) {
        case Qt::Key_Escape:
        case Qt::Key_Return:
        case Qt::Key_Enter:
        case Qt::Key_Left:
        case Qt::Key_Right:
        case Qt::Key_Up:
        case Qt::Key_Down:
            event->accept();
            return true;
        default:
            break;
        }
    }
    return QWidget::event(event);
}

bool AirPhotoEditor::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == parentWidget() && event->type() == QEvent::Resize) {
        setGeometry(parentWidget()->rect());
    }
    return QWidget::eventFilter(watched, event);
}

QVector<QWidget*> AirPhotoEditor::focusOrder() const
{
    QVector<QWidget*> order{cancelButton, doneButton, view};
    for (const auto& pair : ratioButtons) {
        order.append(pair.second);
    }
    order.append(rotateButton);
    if (setBackButton->isEnabled()) {
        order.append(setBackButton);
    }
    return order;
}

bool AirPhotoEditor::focusNextPrevChild(bool next)
{
    // The keyboard stays in the editor while it is open, going round its controls.
    const QVector<QWidget*> order = focusOrder();
    int at = -1;
    for (int i = 0; i < order.size(); ++i) {
        if (order[i]->hasFocus()) {
            at = i;
            break;
        }
    }
    const int count = order.size();
    const int target = at < 0 ? 0 : (at + (next ? 1 : count - 1)) % count;
    order[target]->setFocus(next ? Qt::TabFocusReason : Qt::BacktabFocusReason);
    return true;
}

// ---- AirPhotoMarkupEditor ----

AirPhotoMarkupEditor* AirPhotoMarkupEditor::open(QWidget* anchor, const QImage& photo,
                                                 std::function<void(const QImage& drawn)> whenDone)
{
    QWidget* const window = AirWindow::of(anchor);
    if (!window || photo.isNull()) {
        return nullptr;
    }
    auto* const editor = new AirPhotoMarkupEditor(window, photo);
    editor->onDone = std::move(whenDone);
    editor->setGeometry(window->rect());
    editor->show();
    editor->raise();
    editor->view->setFocus(Qt::OtherFocusReason);
    return editor;
}

AirPhotoMarkupEditor::AirPhotoMarkupEditor(QWidget* window, const QImage& photo)
    : QWidget(window)
    , picture{photo}
    , wordsFace{air().font(TextRole::Body)}
    , previousFocus{focusBefore(window)}
{
    setObjectName(QStringLiteral("photoMarkup"));
    setFocusPolicy(Qt::NoFocus);
    setAttribute(Qt::WA_OpaquePaintEvent, true);

    const int longest = previewLongest(window);
    const QImage preview = std::max(picture.width(), picture.height()) > longest
                               ? picture.scaled(longest, longest, Qt::KeepAspectRatio, Qt::SmoothTransformation)
                               : picture;

    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s16);
    column->setSpacing(Space::s12);

    // Cancel at the start, the title in the middle whatever their widths, Done at the end, as in Crop and rotate.
    auto* const bar = new QGridLayout();
    bar->setContentsMargins(0, 0, 0, 0);
    bar->setColumnStretch(0, 1);
    bar->setColumnStretch(2, 1);
    auto* const cancel_ = new MediaButton(MediaButton::Kind::Text, this);
    cancel_->setObjectName(QStringLiteral("photoMarkupCancel"));
    cancelButton = cancel_;
    title = new QLabel(this);
    title->setObjectName(QStringLiteral("photoMarkupTitle"));
    title->setTextFormat(Qt::PlainText);
    title->setAlignment(Qt::AlignCenter);
    auto* const done_ = new MediaButton(MediaButton::Kind::Filled, this);
    done_->setObjectName(QStringLiteral("photoMarkupDone"));
    doneButton = done_;
    bar->addWidget(cancelButton, 0, 0, Qt::AlignLeading | Qt::AlignVCenter);
    bar->addWidget(title, 0, 1, Qt::AlignCenter);
    bar->addWidget(doneButton, 0, 2, Qt::AlignTrailing | Qt::AlignVCenter);
    column->addLayout(bar);

    auto* const marking = new MarkupView(this);
    view = marking;
    column->addWidget(view, 1);

    auto* const tools = new QHBoxLayout();
    tools->setSpacing(Space::s8);
    tools->addStretch(1);
    int number = 0;
    for (const Colour colour : Markup::colours()) {
        auto* const swatch = new Swatch(Markup::rgbOf(colour), this);
        swatch->setObjectName(QStringLiteral("photoColour%1").arg(++number));
        tools->addWidget(swatch);
        swatches.append(qMakePair(colour, static_cast<QAbstractButton*>(swatch)));
        // The check follows the colour chosen (showMarks), not the click.
        connect(swatch, &QAbstractButton::clicked, this, [this, colour] { choose(colour); });
    }
    tools->addSpacing(Space::s16);
    auto* const text_ = new MediaButton(MediaButton::Kind::Chip, this);
    text_->setObjectName(QStringLiteral("photoMarkupText"));
    textButton = text_;
    auto* const undo_ = new MediaButton(MediaButton::Kind::Chip, this);
    undo_->setObjectName(QStringLiteral("photoMarkupUndo"));
    undoButton = undo_;
    tools->addWidget(textButton);
    tools->addWidget(undoButton);
    tools->addStretch(1);
    column->addLayout(tools);

    connect(cancelButton, &QAbstractButton::clicked, this, &AirPhotoMarkupEditor::cancel);
    connect(doneButton, &QAbstractButton::clicked, this, &AirPhotoMarkupEditor::done);
    connect(textButton, &QAbstractButton::clicked, this, &AirPhotoMarkupEditor::askForText);
    connect(undoButton, &QAbstractButton::clicked, this, &AirPhotoMarkupEditor::undo);
    marking->changed = [this] { showMarks(); };

    window->installEventFilter(this);
    Translator::registerHandler(std::bind(&AirPhotoMarkupEditor::retranslate, this), this);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirPhotoMarkupEditor::restyle);
    retranslate();
    restyle();
    marking->setPicture(preview, picture.size(), wordsFace);
    choose(Colour::White);
}

AirPhotoMarkupEditor::~AirPhotoMarkupEditor()
{
    Translator::unregister(this);
}

QVector<AirPhotoMarkupEditor::Mark> AirPhotoMarkupEditor::marks() const
{
    return markupOf(view)->marksOf();
}

AirPhotoMarkupEditor::Colour AirPhotoMarkupEditor::colour() const
{
    return current;
}

QWidget* AirPhotoMarkupEditor::canvas() const
{
    return view;
}

QPointF AirPhotoMarkupEditor::onScreen(const QPointF& inPicture) const
{
    return markupOf(view)->toScreen(inPicture);
}

QFont AirPhotoMarkupEditor::face() const
{
    return wordsFace;
}

void AirPhotoMarkupEditor::choose(Colour colour)
{
    current = colour;
    markupOf(view)->setColour(Markup::rgbOf(colour));
    showMarks();
}

void AirPhotoMarkupEditor::askForText()
{
    if (closing || textDialog) {
        return;
    }
    auto* const field = new AirTextField(AirTextField::Kind::Line);
    field->setObjectName(QStringLiteral("photoMarkupTextField"));
    field->setPlaceholder(AirStrings::text(Text::PhotoMarkupTextHint));
    const QPointer<AirTextField> typed(field);
    const QPointer<AirPhotoMarkupEditor> self(this);
    AirDialog* const dialog = AirDialog::confirm(this, AirStrings::text(Text::PhotoMarkupAddText), QString(),
                                                 AirStrings::text(Text::PhotoMarkupTextOk), AirDialog::Verb::Ink,
                                                 [self, typed] {
                                                     AirPhotoMarkupEditor* const editor = self.data();
                                                     AirTextField* const words = typed.data();
                                                     if (editor && words) {
                                                         editor->addWords(words->text());
                                                     }
                                                 });
    if (!dialog) {
        delete field;
        return;
    }
    textDialog = dialog;
    // Asked again as soon as it is answered, not once it is gone.
    connect(dialog, &AirDialog::finished, this, [this] { textDialog.clear(); });
    dialog->setObjectName(QStringLiteral("photoMarkupAddText"));
    dialog->setContent(field);
    dialog->setVerbEnabled(false);
    connect(field, &AirTextField::changed, dialog, [dialog, field] {
        // No more than Android's field takes.
        const QString text = field->text();
        if (text.size() > Markup::mostTextChars) {
            field->setText(Markup::withinLimit(text));
        }
        dialog->setVerbEnabled(!Markup::wordsOf(field->text()).isEmpty());
    });
    connect(field, &AirTextField::submitted, dialog, [dialog] { dialog->accept(); });
    field->edit()->setFocus(Qt::OtherFocusReason);
}

void AirPhotoMarkupEditor::addWords(const QString& typed)
{
    const Mark words = Markup::words(Markup::rgbOf(current), typed, picture.size());
    if (words.text.isEmpty()) {
        return;
    }
    markupOf(view)->addWords(words);
}

void AirPhotoMarkupEditor::undo()
{
    markupOf(view)->undo();
}

void AirPhotoMarkupEditor::done()
{
    // Nothing drawn: the photo stays as it was, with no copy of it (Android).
    close(!markupOf(view)->marksOf().isEmpty());
}

void AirPhotoMarkupEditor::cancel()
{
    close(false);
}

void AirPhotoMarkupEditor::showMarks()
{
    for (const auto& pair : swatches) {
        pair.second->setChecked(pair.first == current);
    }
    const bool some = !markupOf(view)->marksOf().isEmpty();
    if (!some && undoButton->hasFocus()) {
        // The focus does not fall out of the editor with the button that goes off.
        view->setFocus(Qt::OtherFocusReason);
    }
    undoButton->setEnabled(some);
}

void AirPhotoMarkupEditor::retranslate()
{
    cancelButton->setText(AirStrings::text(Text::PhotoMarkupCancel));
    doneButton->setText(AirStrings::text(Text::PhotoMarkupDone));
    title->setText(AirStrings::text(Text::PhotoMarkupTitle));
    setAccessibleName(title->text());
    view->setAccessibleName(AirStrings::text(Text::PhotoMarkupArea));
    for (const auto& pair : swatches) {
        const QString name = colourWords(pair.first);
        pair.second->setAccessibleName(name);
        pair.second->setToolTip(name);
    }
    textButton->setText(AirStrings::text(Text::PhotoMarkupText));
    undoButton->setText(AirStrings::text(Text::PhotoMarkupUndo));
    for (QAbstractButton* const button : findChildren<QAbstractButton*>()) {
        button->updateGeometry();
    }
}

void AirPhotoMarkupEditor::restyle()
{
    for (QAbstractButton* const button : findChildren<QAbstractButton*>()) {
        button->setFont(air().font(TextRole::Label));
        button->updateGeometry();
    }
    title->setFont(air().font(TextRole::Heading));
    AirPaint::textColor(title, dark(Color::FixedWhite));
    update();
}

void AirPhotoMarkupEditor::close(bool withDone)
{
    if (closing) {
        return;
    }
    closing = true;
    if (AirDialog* const asking = textDialog.data()) {
        asking->cancel();
    }
    hide();
    // Read once into a plain pointer (GCC's -Wnull-dereference, an error in the Windows build).
    if (QWidget* const back = previousFocus.data()) {
        back->setFocus(Qt::OtherFocusReason);
    }
    emit finished(withDone);
    if (withDone && onDone) {
        onDone(Markup::drawn(picture, markupOf(view)->marksOf(), wordsFace));
    }
    deleteLater();
}

void AirPhotoMarkupEditor::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), dark(Color::LockTop));
}

void AirPhotoMarkupEditor::keyPressEvent(QKeyEvent* event)
{
    if (event->key() == Qt::Key_Escape) {
        cancel();
        return;
    }
    if (event->matches(QKeySequence::Undo)) {
        undo();
        return;
    }
    if (event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) {
        if (auto* const button = qobject_cast<QAbstractButton*>(QApplication::focusWidget())) {
            if (isAncestorOf(button)) {
                button->click();
                return;
            }
        }
        done();
        return;
    }
    QWidget::keyPressEvent(event);
}

bool AirPhotoMarkupEditor::event(QEvent* event)
{
    // The keys of the editor before any shortcut of the window behind it (Undo of the Edit menu of macOS too).
    if (event->type() == QEvent::ShortcutOverride) {
        auto* const key = static_cast<QKeyEvent*>(event);
        if (key->matches(QKeySequence::Undo)) {
            event->accept();
            return true;
        }
        switch (key->key()) {
        case Qt::Key_Escape:
        case Qt::Key_Return:
        case Qt::Key_Enter:
        case Qt::Key_Left:
        case Qt::Key_Right:
        case Qt::Key_Up:
        case Qt::Key_Down:
            event->accept();
            return true;
        default:
            break;
        }
    }
    return QWidget::event(event);
}

bool AirPhotoMarkupEditor::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == parentWidget() && event->type() == QEvent::Resize) {
        setGeometry(parentWidget()->rect());
    }
    return QWidget::eventFilter(watched, event);
}

QVector<QWidget*> AirPhotoMarkupEditor::focusOrder() const
{
    QVector<QWidget*> order{cancelButton, doneButton, view};
    for (const auto& pair : swatches) {
        order.append(pair.second);
    }
    order.append(textButton);
    if (undoButton->isEnabled()) {
        order.append(undoButton);
    }
    return order;
}

bool AirPhotoMarkupEditor::focusNextPrevChild(bool next)
{
    // The keyboard stays in the editor while it is open, going round its controls.
    const QVector<QWidget*> order = focusOrder();
    int at = -1;
    for (int i = 0; i < order.size(); ++i) {
        if (order[i]->hasFocus()) {
            at = i;
            break;
        }
    }
    const int count = order.size();
    const int target = at < 0 ? 0 : (at + (next ? 1 : count - 1)) % count;
    order[target]->setFocus(next ? Qt::TabFocusReason : Qt::BacktabFocusReason);
    return true;
}

// ---- AirPhotoEdits ----

AirPhotoEdits::AirPhotoEdits(const QString& folder_, QObject* parent)
    : QObject(parent)
    , folder{folder_}
{
}

AirPhotoEdits::~AirPhotoEdits()
{
    if (AirPhotoEditor* const editing = openEditor.data()) {
        editing->cancel();
    }
    if (AirPhotoMarkupEditor* const marking = openMarkup.data()) {
        marking->cancel();
    }
    // What was written and did not go is removed.
    for (auto it = written.constBegin(); it != written.constEnd(); ++it) {
        Edits::discard(it.key());
    }
}

bool AirPhotoEdits::takes(const QString& path)
{
    return Edits::editable(path);
}

bool AirPhotoEdits::busy() const
{
    return !reading.isNull() || !openEditor.isNull() || !openMarkup.isNull();
}

QString AirPhotoEdits::originalOf(const QString& path) const
{
    const auto found = written.constFind(path);
    return found == written.constEnd() ? path : found->original;
}

AirPhotoEditor* AirPhotoEdits::editor() const
{
    return openEditor.data();
}

AirPhotoMarkupEditor* AirPhotoEdits::markup() const
{
    return openMarkup.data();
}

void AirPhotoEdits::keep(const QStringList& paths)
{
    for (const QString& path : paths) {
        written.remove(path);
    }
}

bool AirPhotoEdits::edit(QWidget* anchor, const QString& path,
                         std::function<void(const QString& now)> onEdited)
{
    if (busy() || !anchor) {
        return false;
    }
    const QString original = originalOf(path);
    auto* const watcher = new QFutureWatcher<Read>(this);
    reading = watcher;
    const QPointer<QWidget> where(anchor);
    connect(watcher, &QFutureWatcher<Read>::finished, this, [this, watcher, where, path, onEdited] {
        const Read photo = watcher->result();
        watcher->deleteLater();
        reading.clear();
        if (!where) {
            emit busyChanged();
            return;
        }
        if (photo.picture.isNull()) {
            failed(where.data());
            emit busyChanged();
            return;
        }
        opened(where.data(), path, photo, onEdited);
        emit busyChanged();
    });
    // KHANDAQ (0.2.91): on the threads of the files of the user, off the global pool.
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [original] {
        Read photo;
        photo.picture = Edits::read(original, nullptr, &photo.icc);
        return photo;
    }));
    emit busyChanged();
    return true;
}

void AirPhotoEdits::opened(QWidget* anchor, const QString& path, const Read& photo,
                           std::function<void(const QString& now)> onEdited)
{
    const auto found = written.constFind(path);
    const Edits::Edit start = found == written.constEnd() ? Edits::Edit() : found->edit;
    const QString original = originalOf(path);
    const QPointer<QWidget> where(anchor);
    AirPhotoEditor* const opening = AirPhotoEditor::open(
        anchor, photo.picture, start, [this, where, path, original, photo, onEdited](const Edits::Edit& made) {
            QString now = original;
            if (!Edits::changesNothing(made, photo.picture.size())) {
                // The photo's colour profile goes with its pixels, which kept its colours.
                now = Edits::write(photo.picture, made, folder, original, nullptr, photo.icc);
                if (now.isEmpty()) {
                    if (where) {
                        failed(where.data());
                    }
                    return;
                }
                written.insert(now, Written{original, made});
            }
            // The edit it replaces goes; the photo chosen is never touched.
            let(path, now);
            if (onEdited) {
                onEdited(now);
            }
        });
    if (!opening) {
        failed(anchor);
        return;
    }
    openEditor = opening;
    connect(opening, &AirPhotoEditor::finished, this, [this] {
        openEditor.clear();
        emit busyChanged();
    });
}

void AirPhotoEdits::failed(QWidget* anchor)
{
    AirToast::post(anchor, AirStrings::text(Text::PhotoEditFailed));
}

bool AirPhotoEdits::mark(QWidget* anchor, const QString& path, std::function<void(const QString& now)> onEdited)
{
    if (busy() || !anchor) {
        return false;
    }
    auto* const watcher = new QFutureWatcher<Read>(this);
    reading = watcher;
    const QPointer<QWidget> where(anchor);
    connect(watcher, &QFutureWatcher<Read>::finished, this, [this, watcher, where, path, onEdited] {
        const Read photo = watcher->result();
        watcher->deleteLater();
        reading.clear();
        if (!where) {
            emit busyChanged();
            return;
        }
        if (photo.picture.isNull()) {
            failed(where.data());
            emit busyChanged();
            return;
        }
        QWidget* const anchorNow = where.data();
        const QPointer<QWidget> back(anchorNow);
        AirPhotoMarkupEditor* const opening = AirPhotoMarkupEditor::open(
            anchorNow, photo.picture, [this, back, path, photo, onEdited](const QImage& drawn) {
                // The drawing goes under the name of what it was drawn on, with the photo's colour profile.
                const QString now = Edits::write(drawn, Edits::Edit(), folder, path, nullptr, photo.icc);
                if (now.isEmpty()) {
                    if (back) {
                        failed(back.data());
                    }
                    return;
                }
                // A photo of its own now: a crop of it starts from it.
                written.insert(now, Written{now, Edits::Edit()});
                let(path, now);
                if (onEdited) {
                    onEdited(now);
                }
            });
        if (!opening) {
            failed(anchorNow);
            emit busyChanged();
            return;
        }
        openMarkup = opening;
        connect(opening, &AirPhotoMarkupEditor::finished, this, [this] {
            openMarkup.clear();
            emit busyChanged();
        });
        emit busyChanged();
    });
    // What the line holds now, a crop included, as Android draws on the page's own file; at the size it goes at.
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [path] {
        Read photo;
        photo.picture = Edits::read(path, nullptr, &photo.icc, Edits::longestSide);
        return photo;
    }));
    emit busyChanged();
    return true;
}

bool AirPhotoEdits::chooseEdit(QWidget* anchor, const QString& path, std::function<void(const QString& now)> onEdited)
{
    if (busy() || !anchor) {
        return false;
    }
    auto* const menu = new QMenu(anchor);
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->setObjectName(QStringLiteral("photoEditMenu"));
    QAction* const crop = menu->addAction(AirStrings::text(Text::PhotoCropTitle));
    crop->setObjectName(QStringLiteral("photoEditCrop"));
    QAction* const drawing = menu->addAction(AirStrings::text(Text::PhotoMarkupTitle));
    drawing->setObjectName(QStringLiteral("photoEditMarkup"));
    const QPointer<QWidget> where(anchor);
    connect(crop, &QAction::triggered, this, [this, where, path, onEdited] {
        if (QWidget* const from = where.data()) {
            edit(from, path, onEdited);
        }
    });
    connect(drawing, &QAction::triggered, this, [this, where, path, onEdited] {
        if (QWidget* const from = where.data()) {
            mark(from, path, onEdited);
        }
    });
    // Under the button, from its start edge, as the menus of the other buttons.
    const QRect button = anchor->rect();
    const QPoint start = anchor->layoutDirection() == Qt::RightToLeft ? button.bottomRight() : button.bottomLeft();
    menu->popup(anchor->mapToGlobal(start + QPoint(0, Space::s4)));
    // Opened from the keyboard or not, Enter takes the first edit.
    menu->setActiveAction(crop);
    return true;
}

bool AirPhotoEdits::isBase(const QString& path) const
{
    for (auto it = written.constBegin(); it != written.constEnd(); ++it) {
        if (it.key() != path && it->original == path) {
            return true;
        }
    }
    return false;
}

void AirPhotoEdits::let(const QString& path, const QString& now)
{
    const auto found = written.constFind(path);
    if (path == now || found == written.constEnd() || isBase(path)) {
        return;
    }
    const QString base = found->original;
    written.remove(path);
    Edits::discard(path);
    // The drawing a crop let go was made from, when the line does not hold it now and no other crop stands for it.
    if (base != path && base != now && written.contains(base) && !isBase(base)) {
        written.remove(base);
        Edits::discard(base);
    }
}
