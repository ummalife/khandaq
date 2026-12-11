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

#include <QAbstractButton>
#include <QString>
#include <QWidget>

#include <functional>

class QLabel;

/**
 * KHANDAQ (MED-04, 10.12.2026): a bar over a video, white on the dark of the media screen: the
 * place in the video, or the volume. A round knob stands at the value on a track that runs from
 * the start edge of the interface, as the knob of a voice note does (Air::VoiceSeek); the pointer
 * takes it, drags it and lets it go, and with the focus the arrows move it by a step. A screen
 * reader hears a slider whose value says the words of setWords.
 */
class AirVideoSlider : public QWidget
{
    Q_OBJECT
public:
    explicit AirVideoSlider(QWidget* parent = nullptr);

    /** The value at the end of the track; -1 or 0 while it is not known (nothing to move). */
    void setMaximum(qint64 maximum);
    qint64 maximum() const;
    /** Where the knob stands; ignored while the pointer holds it. */
    void setValue(qint64 value);
    qint64 value() const;
    /** How far an arrow moves it, and the unit a screen reader counts it in (1000: seconds). */
    void setStep(qint64 step);
    void setUnit(qint64 unit);
    /** What a screen reader says of the value: "0:12 of 3:15", "70%". */
    void setWords(const std::function<QString(qint64 value, qint64 maximum)>& words);
    QString valueText() const;
    /** The pointer holds the knob, from a press on the bar to its release. */
    bool isHeld() const;
    /**
     * Moved by steps of the step as an arrow moves it, within the track; false when it cannot be
     * (nothing to move, or the pointer holds it).
     */
    bool stepBy(int steps);
    /** As an arrow moves it, to value within the track (a screen reader sets it so). */
    bool moveTo(qint64 value);

    QSize sizeHint() const override;

signals:
    /** The pointer took the knob, at value. */
    void taken(qint64 value);
    /** The pointer drags it to value. */
    void dragged(qint64 value);
    /** The pointer let it go at value. */
    void letGo(qint64 value);
    /** An arrow or a screen reader moved it to value. */
    void stepped(qint64 value);

protected:
    void paintEvent(QPaintEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void mouseMoveEvent(QMouseEvent* event) override;
    void mouseReleaseEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    qint64 valueAt(const QPoint& point) const;
    void show(qint64 value);
    void tellValue();

    qint64 most = -1;
    qint64 current = 0;
    qint64 stepSize = 1;
    qint64 unitSize = 1;
    bool held = false;
    std::function<QString(qint64, qint64)> wordsOf;
};

/**
 * KHANDAQ (MED-04): a round button over a video, its glyph drawn in white, never mirrored, as media
 * controls are not; its words (setText) are its accessible name and tooltip.
 */
class AirMediaButton : public QAbstractButton
{
    Q_OBJECT
public:
    enum class Glyph
    {
        Play,
        Pause,
        Sound,
        Muted,
        More,
    };

    explicit AirMediaButton(Glyph glyph, QWidget* parent = nullptr);
    void setGlyph(Glyph glyph);
    Glyph glyph() const;

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    Glyph shown;
    bool hovered = false;
};

/**
 * KHANDAQ (MED-04): the controls of the video the viewer shows, on a dark plate at its bottom, as
 * the phones' players show theirs: Play or Pause, the time where it stands of its length ("0:42 /
 * 3:15"), the bar of its place, Mute or Unmute, the volume, and More with Open in another app.
 * They show the state of the player (AirVideoPlayer) and drive it; the viewer places and hides
 * them.
 */
class AirVideoControls : public QWidget
{
    Q_OBJECT
public:
    explicit AirVideoControls(QWidget* parent = nullptr);

    /** The video at path: the controls show its state; empty for none. */
    void follow(const QString& path);
    QString path() const;

    AirVideoSlider* placeBar() const;
    AirVideoSlider* volumeBar() const;
    AirMediaButton* playButton() const;
    AirMediaButton* soundButton() const;
    AirMediaButton* moreButton() const;
    /** "0:42 / 3:15", as the controls say it now. */
    QString timeText() const;
    /** The pointer or the keyboard works them now: they stay shown. */
    bool inUse() const;

signals:
    /** More was pressed: its menu goes under the point, in global coordinates. */
    void moreRequested(const QPoint& at);
    /** The person worked them: the viewer keeps them shown a while longer. */
    void touched();

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    void refresh();
    void retranslate();
    void restyle();

    QString followed;
    AirMediaButton* play = nullptr;
    QLabel* time = nullptr;
    AirVideoSlider* place = nullptr;
    AirMediaButton* sound = nullptr;
    AirVideoSlider* volume = nullptr;
    AirMediaButton* more = nullptr;
};
