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

#include "aircallwindow.h"

#include "airchatparts.h"
#include "airmediaparts.h"
#include "airstrings.h"
#include "airstyle.h"
#include "airwidgets.h"
#include "src/model/names/namerules.h"
#include "src/platform/callwindow.h"
#include "src/video/videosource.h"
#include "src/video/videosurface.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QEvent>
#include <QFontMetricsF>
#include <QGuiApplication>
#include <QMouseEvent>
#include <QPainter>
#include <QScreen>
#include <QTimer>
#include <QWindow>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace OnTop = Air::CallOnTop;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The call screens are dark in both themes, and so is the small window of a call. */
QColor dark(Color role)
{
    return AirStyle::darkColor(role);
}

/** Between the edges of the window and what stands in it. */
constexpr int inset = Space::s12;
/** Between the controls. */
constexpr int controlGap = Space::s8;
/** The person's tile of an audio call, and of a video call while their picture does not come. */
constexpr int audioTile = Size::tilePhone;
constexpr int videoTile = Space::s64;
/** Between the tile and the words of an audio call, and between the name and the time. */
constexpr int tileGap = Space::s10;
constexpr int lineGap = Space::s2;
/** The time under the name, a little quieter. */
constexpr qreal timeOpacity = 0.72;
/** The hairline round the window, over a dark ground or a dark program behind it. */
constexpr qreal borderOpacity = 0.14;
/** After a showing, when the window manager has mapped the window and may have put it elsewhere. */
constexpr int placeAgainMs = 250;

/** What the window paints over the video: the words, the tile while no picture comes, the edge. */
class PaintLayer : public QWidget
{
public:
    explicit PaintLayer(QWidget* parent)
        : QWidget(parent)
    {
        setAttribute(Qt::WA_TransparentForMouseEvents);
        setAttribute(Qt::WA_NoSystemBackground);
    }

    std::function<void(QPainter&)> paint;

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        if (paint) {
            paint(painter);
        }
    }
};

/** x of a box of width at from the start edge of a row width wide, in the reading direction. */
int fromStart(int at, int width, int rowWidth, bool rightToLeft)
{
    return rightToLeft ? rowWidth - at - width : at;
}
} // namespace

// ---- AirCallWindow ----

AirCallWindow::AirCallWindow(QWidget* parent)
    : QWidget(parent, Qt::Tool | Qt::FramelessWindowHint | Qt::WindowStaysOnTopHint
                          | Qt::WindowDoesNotAcceptFocus)
{
    setObjectName(QStringLiteral("callWindow"));
    // Shown, it leaves the keyboard to the program in front; on macOS it stays while Khandaq is not
    // the active program, which hides a tool window by default.
    setAttribute(Qt::WA_ShowWithoutActivating);
    setAttribute(Qt::WA_MacAlwaysShowToolWindow);
    setFocusPolicy(Qt::NoFocus);
    setCursor(Qt::PointingHandCursor);

    surface = new VideoSurface(QPixmap(), this);
    surface->setObjectName(QStringLiteral("callWindowVideo"));
    surface->setLook(VideoSurface::Look::Stage);
    surface->setScaling(VideoSurface::Scaling::Fill);
    surface->setAttribute(Qt::WA_TransparentForMouseEvents);
    surface->hide();
    connect(surface, &VideoSurface::ratioChanged, this, &AirCallWindow::refreshPicture);

    auto* const layer = new PaintLayer(this);
    layer->paint = [this](QPainter& painter) { paintWords(painter); };
    words = layer;

    const auto makeControl = [this](AirCallControl::Kind kind, const char* name) {
        auto* const control = new AirCallControl(kind, this);
        control->setObjectName(QLatin1String(name));
        control->setSmall(true);
        control->setFocusPolicy(Qt::NoFocus);
        control->installEventFilter(this);
        return control;
    };
    microphoneButton = makeControl(AirCallControl::Kind::Microphone, "callWindowMicrophone");
    cameraButton = makeControl(AirCallControl::Kind::Camera, "callWindowCamera");
    endButton = makeControl(AirCallControl::Kind::End, "callWindowEnd");
    connect(microphoneButton, &AirCallControl::clicked, this, [this] {
        if (band) {
            band->toggleMicrophone();
        }
    });
    connect(cameraButton, &AirCallControl::clicked, this, [this] {
        if (band) {
            band->toggleCamera();
        }
    });
    connect(endButton, &AirCallControl::clicked, this, [this] {
        if (band) {
            band->end();
        }
    });

    Translator::registerHandler(std::bind(&AirCallWindow::retranslate, this), this);
    resize(OnTop::audioSize());
    refresh();
}

AirCallWindow::~AirCallWindow()
{
    Translator::unregister(this);
}

void AirCallWindow::setCall(AirCallBand* band_)
{
    if (band == band_) {
        return;
    }
    disconnect(bandChanged);
    band = band_;
    if (band) {
        bandChanged = connect(band, &AirCallBand::changed, this, &AirCallWindow::refresh);
    }
    refresh();
}

AirCallBand* AirCallWindow::call() const
{
    return band.data();
}

bool AirCallWindow::videoCall() const
{
    return band && band->phase() == AirCallBand::Phase::Active && band->videoCall();
}

QSize AirCallWindow::wantedSize() const
{
    // The shape of their picture is kept while their camera is off: the window keeps its size.
    return videoCall() ? OnTop::videoSize(surface->getFrameSize()) : OnTop::audioSize();
}

bool AirCallWindow::showsPicture()
{
    return picture;
}

QString AirCallWindow::nameShown() const
{
    if (!band) {
        return QString();
    }
    const QString full = band->face().title;
    return full.isEmpty() ? band->personName() : full;
}

QString AirCallWindow::timeShown() const
{
    if (!band) {
        return QString();
    }
    if (band->phase() == AirCallBand::Phase::Outgoing) {
        return AirStrings::text(Text::CallCalling);
    }
    return AirStrings::durationText(band->elapsedSeconds());
}

void AirCallWindow::refresh()
{
    const bool on = band && band->phase() == AirCallBand::Phase::Active;
    const bool ringing = band && band->phase() == AirCallBand::Phase::Outgoing;
    microphoneButton->setVisible(on);
    cameraButton->setVisible(videoCall());
    endButton->setVisible(on || ringing);
    microphoneButton->setEngaged(band && band->microphoneOff());
    cameraButton->setEngaged(band && band->cameraOff());
    watchSource();
    retranslate();
    refreshPicture();
    layoutParts();
}

void AirCallWindow::watchSource()
{
    // Their video only while the window shows and the call is a video call that is on.
    VideoSource* const wanted = isVisible() && videoCall() ? band->remoteVideo() : nullptr;
    if (source == wanted) {
        return;
    }
    disconnect(sourceStopped);
    source = wanted;
    surface->setSource(wanted);
    if (wanted) {
        // Their camera off: their tile again, at once.
        sourceStopped = connect(wanted, &VideoSource::sourceStopped, this,
                                &AirCallWindow::refreshPicture, Qt::QueuedConnection);
    }
}

void AirCallWindow::refreshPicture()
{
    const bool now = source && surface->hasFrame();
    if (now != picture) {
        picture = now;
        surface->setVisible(picture);
        words->update();
    }
    if (isVisible() && wantedSize() != size()) {
        emit sizeWanted();
    }
}

void AirCallWindow::retranslate()
{
    const QString name = nameShown();
    const QString title = AirStrings::text(Text::CallWindowTitle).arg(Names::isolate(name));
    setWindowTitle(title);
    setAccessibleName(title);
    setAccessibleDescription(timeShown());
    const bool muted = microphoneButton->isEngaged();
    microphoneButton->setToolTip(AirStrings::text(muted ? Text::CallMicUnmute : Text::CallMicMute));
    const bool cameraOff = cameraButton->isEngaged();
    cameraButton->setToolTip(AirStrings::text(cameraOff ? Text::CallCameraOn : Text::CallCameraOff));
    endButton->setToolTip(AirStrings::text(Text::CallEnd));
    words->update();
}

void AirCallWindow::layoutParts()
{
    const QRect whole = rect();
    surface->setGeometry(whole);
    words->setGeometry(whole);
    words->raise();
    QVector<AirCallControl*> row;
    for (AirCallControl* const control : {microphoneButton, cameraButton, endButton}) {
        if (!control->isHidden()) {
            row.append(control);
        }
    }
    const int side = Size::control;
    const int count = row.size();
    const int rowWidth = count * side + qMax(0, count - 1) * controlGap;
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    // An audio call's controls stand at the end edge, in the middle of its height; a video call's
    // in the middle of the bottom edge. Either way they read from the start, End last.
    const bool video = videoCall();
    const int rowStart = video ? (width() - rowWidth) / 2 : width() - inset - rowWidth;
    const int y = video ? height() - inset - side : (height() - side) / 2;
    for (int i = 0; i < count; ++i) {
        const int x = rowStart + i * (side + controlGap);
        row[i]->setGeometry(fromStart(x, side, width(), rightToLeft), y, side, side);
        row[i]->raise();
    }
}

void AirCallWindow::paintWords(QPainter& painter)
{
    painter.setRenderHint(QPainter::Antialiasing);
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    const QColor white = dark(Color::FixedWhite);
    QColor quiet = white;
    quiet.setAlphaF(timeOpacity);
    const QString name = nameShown();
    const QString time = timeShown();
    const int nameHeight = air().lineHeight(TextRole::Body);
    const int timeHeight = air().lineHeight(TextRole::Caption);
    // The start edge, as it is: a painter of a right-to-left widget would swap a plain left or right,
    // and the shadow's own painter would not.
    const int align = (rightToLeft ? Qt::AlignRight : Qt::AlignLeft) | Qt::AlignAbsolute
                      | Qt::AlignVCenter | Qt::TextSingleLine;
    const AirTile::Face face = band ? band->face() : AirTile::Face();

    if (!videoCall()) {
        // The tile at the start, the name over the time beside it, the controls at the end.
        const int tileY = (height() - audioTile) / 2;
        AirTile::paintFace(painter, QPoint(fromStart(inset, audioTile, width(), rightToLeft), tileY),
                           audioTile, face, rightToLeft, devicePixelRatioF());
        int controlsWidth = 0;
        for (AirCallControl* const control : {microphoneButton, cameraButton, endButton}) {
            if (!control->isHidden()) {
                controlsWidth += Size::control + (controlsWidth > 0 ? controlGap : 0);
            }
        }
        const int textStart = inset + audioTile + tileGap;
        const int textWidth = qMax(0, width() - textStart - inset - controlsWidth - controlGap);
        const int top = (height() - nameHeight - lineGap - timeHeight) / 2;
        const int x = fromStart(textStart, textWidth, width(), rightToLeft);
        painter.setFont(air().font(TextRole::Body));
        painter.setPen(white);
        painter.drawText(QRect(x, top, textWidth, nameHeight), align,
                         QFontMetricsF(painter.font()).elidedText(name, Qt::ElideRight, textWidth));
        painter.setFont(air().font(TextRole::Caption));
        painter.setPen(quiet);
        painter.drawText(QRect(x, top + nameHeight + lineGap, textWidth, timeHeight), align, time);
    } else {
        if (!picture) {
            // Their tile in the middle while their picture does not come.
            AirTile::paintFace(painter,
                               QPoint((width() - videoTile) / 2, (height() - videoTile) / 2),
                               videoTile, face, rightToLeft, devicePixelRatioF());
        }
        // The name over the time at the top start corner, with the shadow of the call screens.
        const int textWidth = qMax(0, width() - 2 * inset);
        painter.setFont(air().font(TextRole::Body));
        nameText.paint(painter, QRect(inset, inset, textWidth, nameHeight), align,
                       QFontMetricsF(painter.font()).elidedText(name, Qt::ElideRight, textWidth),
                       white);
        painter.setFont(air().font(TextRole::Caption));
        timeText.paint(painter, QRect(inset, inset + nameHeight + lineGap, textWidth, timeHeight),
                       align, time, white);
    }
    // A hairline round the window parts it from a dark program behind it.
    QColor border = white;
    border.setAlphaF(borderOpacity);
    painter.setPen(QPen(border, 1));
    painter.setBrush(Qt::NoBrush);
    painter.drawRect(QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5));
}

void AirCallWindow::showEvent(QShowEvent* event)
{
    QWidget::showEvent(event);
    watchSource();
    refreshPicture();
}

void AirCallWindow::hideEvent(QHideEvent* event)
{
    QWidget::hideEvent(event);
    pressing = false;
    dragging = false;
    watchSource();
    refreshPicture();
}

void AirCallWindow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), dark(Color::LockTop));
}

void AirCallWindow::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    layoutParts();
}

void AirCallWindow::changeEvent(QEvent* event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::LayoutDirectionChange) {
        layoutParts();
        words->update();
    }
}

void AirCallWindow::mousePressEvent(QMouseEvent* event)
{
    emit pressed();
    if (event->button() != Qt::LeftButton) {
        return;
    }
    pressing = true;
    dragging = false;
    pressGlobal = event->globalPos();
    pressPlace = pos();
}

void AirCallWindow::mouseMoveEvent(QMouseEvent* event)
{
    if (!pressing) {
        return;
    }
    const QPoint moved = event->globalPos() - pressGlobal;
    if (!dragging && moved.manhattanLength() >= QApplication::startDragDistance()) {
        dragging = true;
    }
    if (dragging) {
        move(pressPlace + moved);
    }
}

void AirCallWindow::mouseReleaseEvent(QMouseEvent* event)
{
    if (!pressing || event->button() != Qt::LeftButton) {
        return;
    }
    pressing = false;
    if (dragging) {
        dragging = false;
        emit dropped();
        return;
    }
    emit openRequested();
}

bool AirCallWindow::eventFilter(QObject* watched, QEvent* event)
{
    // A press on a control is a press on the window too (AirCallOnTop), not the start of a drag.
    if (event->type() == QEvent::MouseButtonPress
        && (watched == microphoneButton || watched == cameraButton || watched == endButton)) {
        emit pressed();
    }
    return QWidget::eventFilter(watched, event);
}

// ---- AirCallOnTop ----

AirCallOnTop::AirCallOnTop(QWidget& window_, QObject* parent)
    : QObject(parent)
    , window(window_)
    , canStay(OnTop::canStayOnTop(QGuiApplication::platformName()))
    , activeProbe([] { return QGuiApplication::applicationState() == Qt::ApplicationActive; })
{
    soon = new QTimer(this);
    soon->setSingleShot(true);
    soon->setInterval(0);
    connect(soon, &QTimer::timeout, this, &AirCallOnTop::follow);
    window.installEventFilter(this);
    auto* const app = qobject_cast<QGuiApplication*>(QCoreApplication::instance());
    if (app) {
        connect(app, &QGuiApplication::applicationStateChanged, this,
                &AirCallOnTop::applicationStateChanged);
        connect(app, &QGuiApplication::focusWindowChanged, this, &AirCallOnTop::followSoon);
        connect(app, &QGuiApplication::screenRemoved, this, &AirCallOnTop::followSoon);
    }
}

AirCallOnTop::~AirCallOnTop()
{
    endActivationByPress();
}

void AirCallOnTop::setCall(AirCallBand* band_)
{
    if (band == band_) {
        return;
    }
    disconnect(bandChanged);
    disconnect(bandGone);
    band = band_;
    if (band) {
        bandChanged = connect(band, &AirCallBand::changed, this, &AirCallOnTop::followSoon);
        bandGone = connect(band, &QObject::destroyed, this, &AirCallOnTop::followSoon);
    }
    followSoon();
}

AirCallBand* AirCallOnTop::call() const
{
    return band.data();
}

void AirCallOnTop::setEnabled(bool on)
{
    enabled = on;
    followSoon();
}

void AirCallOnTop::setLocked(bool locked_)
{
    locked = locked_;
    // Before the lock covers the app's windows: the small window goes at once.
    follow();
}

void AirCallOnTop::setStore(const Store& store_)
{
    store = store_;
}

void AirCallOnTop::setCanStayOnTop(bool can)
{
    canStay = can;
    followSoon();
}

void AirCallOnTop::setActiveProbe(std::function<bool()> probe)
{
    activeProbe = std::move(probe);
    followSoon();
}

Air::CallOnTop::Scene AirCallOnTop::scene() const
{
    OnTop::Scene now;
    if (band) {
        switch (band->phase()) {
        case AirCallBand::Phase::None:
            now.call = OnTop::Call::None;
            break;
        case AirCallBand::Phase::Incoming:
            now.call = OnTop::Call::Theirs;
            break;
        case AirCallBand::Phase::Outgoing:
            now.call = OnTop::Call::Ours;
            break;
        case AirCallBand::Phase::Active:
            now.call = OnTop::Call::On;
            break;
        case AirCallBand::Phase::Waiting:
            now.call = OnTop::Call::Waiting;
            break;
        }
    }
    now.windowShown = window.isVisible() && !window.isMinimized();
    now.active = activeProbe && activeProbe() && !activatedByPress;
    now.locked = locked;
    now.enabled = enabled;
    now.canStayOnTop = canStay;
    return now;
}

AirCallWindow* AirCallOnTop::smallWindow() const
{
    return small.get();
}

bool AirCallOnTop::shown() const
{
    return small && small->isVisible();
}

void AirCallOnTop::followSoon()
{
    soon->start();
}

void AirCallOnTop::follow()
{
    soon->stop();
    if (OnTop::shows(scene())) {
        showSmall();
        return;
    }
    if (small && small->isVisible()) {
        small->hide();
    }
    if (small) {
        small->setCall(nullptr);
    }
}

void AirCallOnTop::showSmall()
{
    if (!small) {
        small.reset(new AirCallWindow());
        connect(small.get(), &AirCallWindow::openRequested, this, [this] {
            endActivationByPress();
            sincePress.invalidate();
            if (band) {
                emit openRequested(band.data());
            }
        });
        connect(small.get(), &AirCallWindow::dropped, this, &AirCallOnTop::keepPlace);
        connect(small.get(), &AirCallWindow::pressed, this, [this] { sincePress.start(); });
        connect(small.get(), &AirCallWindow::sizeWanted, this, &AirCallOnTop::fitSize);
    }
    small->setCall(band.data());
    if (small->isVisible()) {
        return;
    }
    small->resize(small->wantedSize());
    place();
    const QPoint at = small->pos();
    // The native window exists before it is first shown, so that macOS makes its panel one that
    // does not take Khandaq to the front when it is pressed.
    small->winId();
    CallWindow::keepOverOthers(small->windowHandle());
    small->show();
    CallWindow::keepOverOthers(small->windowHandle());
    // A window manager may put a window it maps again by a rule of its own (openbox put it in the top
    // left corner once Khandaq's window had gone to the tray): its place is set again once mapped.
    QPointer<AirCallWindow> shown(small.get());
    QTimer::singleShot(placeAgainMs, small.get(), [shown, at] {
        if (shown && shown->isVisible() && shown->pos() != at) {
            shown->move(at);
        }
    });
}

QScreen* AirCallOnTop::windowScreen() const
{
    QWindow* const handle = window.windowHandle();
    QScreen* const screen = handle ? handle->screen() : nullptr;
    return screen ? screen : QGuiApplication::primaryScreen();
}

QScreen* AirCallOnTop::screenNamed(const QString& key) const
{
    if (key.isEmpty()) {
        return nullptr;
    }
    for (QScreen* const screen : QGuiApplication::screens()) {
        if (OnTop::screenKey(screen->name(), screen->geometry().size()) == key) {
            return screen;
        }
    }
    return nullptr;
}

void AirCallOnTop::place()
{
    // Where it was last let go, while that screen is here; else on the screen of Khandaq's window.
    QScreen* screen = screenNamed(store.lastScreen ? store.lastScreen() : QString());
    if (!screen) {
        screen = windowScreen();
    }
    if (!screen) {
        return;
    }
    const QString key = OnTop::screenKey(screen->name(), screen->geometry().size());
    const Places places = store.places ? store.places() : Places();
    const QRect area = screen->availableGeometry();
    const QSize size = small->size();
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const QPoint at = places.contains(key)
                          ? OnTop::keptInside(area, size, screen->geometry().topLeft() + places.value(key))
                          : OnTop::firstPlace(area, size, rightToLeft);
    small->move(at);
}

void AirCallOnTop::keepPlace()
{
    if (!small) {
        return;
    }
    QScreen* screen = QGuiApplication::screenAt(small->geometry().center());
    if (!screen) {
        screen = windowScreen();
    }
    if (!screen) {
        return;
    }
    const QPoint at = OnTop::keptInside(screen->availableGeometry(), small->size(), small->pos());
    small->move(at);
    if (store.keep) {
        store.keep(OnTop::screenKey(screen->name(), screen->geometry().size()),
                   at - screen->geometry().topLeft());
    }
}

void AirCallOnTop::fitSize()
{
    if (!small) {
        return;
    }
    const QSize wanted = small->wantedSize();
    if (wanted == small->size()) {
        return;
    }
    small->resize(wanted);
    QScreen* screen = QGuiApplication::screenAt(small->geometry().center());
    if (!screen) {
        screen = windowScreen();
    }
    if (screen) {
        small->move(OnTop::keptInside(screen->availableGeometry(), wanted, small->pos()));
    }
}

void AirCallOnTop::applicationStateChanged(Qt::ApplicationState state)
{
    if (state == Qt::ApplicationActive) {
        // Taken to the front by a press on the small window: Khandaq's window is not in front for
        // it, until the person works in a window of Khandaq.
        if (sincePress.isValid() && sincePress.elapsed() < 1000 && !activatedByPress) {
            activatedByPress = true;
            qApp->installEventFilter(this);
        }
        // One press takes Khandaq to the front once: the next activation is the person's.
        sincePress.invalidate();
    } else {
        endActivationByPress();
    }
    followSoon();
}

void AirCallOnTop::endActivationByPress()
{
    if (activatedByPress) {
        activatedByPress = false;
        if (qApp) {
            qApp->removeEventFilter(this);
        }
    }
}

bool AirCallOnTop::eventFilter(QObject* watched, QEvent* event)
{
    const QEvent::Type type = event->type();
    if (watched == &window
        && (type == QEvent::Show || type == QEvent::Hide || type == QEvent::WindowStateChange
            || type == QEvent::ActivationChange)) {
        followSoon();
    }
    if (activatedByPress && (type == QEvent::MouseButtonPress || type == QEvent::KeyPress)
        && watched->isWidgetType()) {
        QWidget* const top = static_cast<QWidget*>(watched)->window();
        if (!small || top != small.get()) {
            endActivationByPress();
            followSoon();
        }
    }
    return QObject::eventFilter(watched, event);
}
