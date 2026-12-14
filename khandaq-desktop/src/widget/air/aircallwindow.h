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

#pragma once

#include "aircallparts.h"
#include "src/model/air/aircallontop.h"

#include <QElapsedTimer>
#include <QHash>
#include <QPoint>
#include <QPointer>
#include <QWidget>

#include <functional>
#include <memory>

class AirCallBand;
class QScreen;
class QTimer;
class VideoSource;
class VideoSurface;

/**
 * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 1): the small window of a call, a window
 * of its own without a frame that stays over other programs and takes no keyboard focus. It shows
 * the call of a band (AirCallBand): their tile, their name and the time of an audio call, or their
 * video with their name and the time over it; the microphone, the camera of a video call and End,
 * pressed as the band's own. A click outside its controls asks for Khandaq's window, and a drag
 * moves it.
 */
class AirCallWindow : public QWidget
{
    Q_OBJECT
public:
    /** Without a parent: a window that a minimised main window does not take along. */
    explicit AirCallWindow(QWidget* parent = nullptr);
    ~AirCallWindow() override;

    /** The call it shows, or none. */
    void setCall(AirCallBand* band);
    AirCallBand* call() const;
    /** The size it takes for its call now: an audio call's, or a video call's by their picture. */
    QSize wantedSize() const;
    /** Their video is in it now, not their tile. */
    bool showsPicture();
    /** The name over the time, or the time alone ("Calling" while ours rings). */
    QString nameShown() const;
    QString timeShown() const;

signals:
    /** A click outside its controls. */
    void openRequested();
    /** Let go after a drag. */
    void dropped();
    /** A press on it, on its controls too. */
    void pressed();
    /** The size it takes changed: the call took video, or their picture another shape. */
    void sizeWanted();

protected:
    void showEvent(QShowEvent* event) override;
    void hideEvent(QHideEvent* event) override;
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void changeEvent(QEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void mouseMoveEvent(QMouseEvent* event) override;
    void mouseReleaseEvent(QMouseEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    bool videoCall() const;
    void refresh();
    void refreshPicture();
    void retranslate();
    void watchSource();
    void layoutParts();
    void paintWords(QPainter& painter);

    QPointer<AirCallBand> band;
    QMetaObject::Connection bandChanged;
    VideoSurface* surface = nullptr;
    QPointer<VideoSource> source;
    QMetaObject::Connection sourceStopped;
    QWidget* words = nullptr;
    AirCallControl* microphoneButton = nullptr;
    AirCallControl* cameraButton = nullptr;
    AirCallControl* endButton = nullptr;
    AirShadowedText nameText;
    AirShadowedText timeText;
    bool picture = false;
    QPoint pressGlobal;
    QPoint pressPlace;
    bool pressing = false;
    bool dragging = false;
};

/**
 * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 2): shows the small window of the call
 * while the rule says so (Air::CallOnTop::shows), and hides it at once when it no longer does; puts
 * it where it was last let go on its screen, or in the first place of the screen (section 1.2), and
 * keeps where it is let go per screen.
 *
 * Khandaq counts as in front while it is the active program and its window is shown and not
 * minimised, but not while it became active by a press on the small window (a system that makes a
 * pressed panel's program active): only a press or a key in a window of Khandaq, or Khandaq let go
 * and taken again, ends that.
 */
class AirCallOnTop : public QObject
{
    Q_OBJECT
public:
    using Places = QHash<QString, QPoint>;
    /** Where the places of the window are kept: khandaq.ini in the app, the test's own in a test. */
    struct Store
    {
        /** The place on each screen (Air::CallOnTop::screenKey), from the top left of its geometry. */
        std::function<Places()> places;
        /** The screen it was last let go on. */
        std::function<QString()> lastScreen;
        std::function<void(const QString& screen, const QPoint& at)> keep;
    };

    /** window: Khandaq's main window. */
    explicit AirCallOnTop(QWidget& window, QObject* parent = nullptr);
    ~AirCallOnTop() override;

    /** The call to follow: the band of the call that is on, else of ours that rings; or none. */
    void setCall(AirCallBand* band);
    AirCallBand* call() const;
    /** Settings > Calls > Keep the call on top. */
    void setEnabled(bool on);
    void setLocked(bool locked);
    void setStore(const Store& store);
    /** Whether this system can keep a window over others; by Qt's platform at first. */
    void setCanStayOnTop(bool can);
    /** Whether Khandaq is the active program; QGuiApplication's state at first. For the tests. */
    void setActiveProbe(std::function<bool()> probe);

    /** What section 2 reads now. */
    Air::CallOnTop::Scene scene() const;
    /** The small window, made the first time it shows; null before. */
    AirCallWindow* smallWindow() const;
    /** The small window is on the screen. */
    bool shown() const;
    /** Follows the rule at once (it otherwise does at the next turn of the event loop). */
    void follow();

signals:
    /** The small window was clicked: Khandaq's window comes in front with this call's conversation. */
    void openRequested(AirCallBand* band);

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void followSoon();
    void showSmall();
    QScreen* windowScreen() const;
    QScreen* screenNamed(const QString& key) const;
    void place();
    void keepPlace();
    void fitSize();
    void applicationStateChanged(Qt::ApplicationState state);
    void endActivationByPress();

    QWidget& window;
    QPointer<AirCallBand> band;
    QMetaObject::Connection bandChanged;
    QMetaObject::Connection bandGone;
    std::unique_ptr<AirCallWindow> small;
    Store store;
    bool enabled = true;
    bool locked = false;
    bool canStay = true;
    std::function<bool()> activeProbe;
    QElapsedTimer sincePress;
    bool activatedByPress = false;
    QTimer* soon = nullptr;
};
