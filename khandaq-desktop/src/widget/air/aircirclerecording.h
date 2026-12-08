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

#include <QImage>
#include <QString>
#include <QWidget>

class AirIconButton;

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the circle being recorded, over the
 * conversation it goes to. The conversation is dimmed (`scrim`); in its middle the live picture
 * fills a circle as large as fits, at most 320 across, shown mirrored as a mirror is (the file is
 * not); around it a ring of `accent`, 3 wide, fills in a minute. On a locked recording Switch
 * camera stands under it, where there is another camera. A locked recording that was stopped plays
 * there with sound, looping, until Send or Delete (the preview).
 *
 * It covers the widget it is given and follows its size; the field's row under it keeps the
 * recording's buttons.
 */
class AirCircleRecording : public QWidget
{
    Q_OBJECT
public:
    /** The circle is at most this wide (the phones: 320 pt). */
    static constexpr int largestSide = 320;

    enum class Stage
    {
        /** The camera is opening: the circle is sunken. */
        Waiting,
        /** The live picture, mirrored, and the ring of the minute. */
        Recording,
        /** The recorded circle plays with sound, looping; the ring is where it plays. */
        Preview,
    };

    explicit AirCircleRecording(QWidget* covered);
    ~AirCircleRecording() override;

    void setStage(Stage stage);
    Stage stage() const;
    /** The recording is locked: Switch camera may show. */
    void setLocked(bool locked);
    void setCanSwitchCamera(bool can);
    /** The latest picture of the camera, not mirrored (it is mirrored as it is drawn). */
    void setPicture(const QImage& picture);
    /** How much of the minute is recorded, 0 to 1. */
    void setProgress(double share);
    /** The file of the preview: it plays with sound, looping, while the stage is Preview. */
    void setPreview(const QString& path);
    QString previewPath() const;

    /** The rectangle of the circle, in this widget. */
    QRectF circleRect() const;
    /** The ring now, 0 to 1. */
    double ringShare() const;
    /** Whether the picture is drawn mirrored now: the live camera only. */
    bool drawsMirrored() const;
    /** Switch camera stands under the circle now. */
    bool showsSwitchCamera() const;

signals:
    void switchCameraRequested();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;

private:
    void follow();
    void place();
    /** The preview ended or stopped: it plays again from its start while the stage is Preview. */
    void loopPreview(const QString& changed);
    void restyle();

    QWidget* covered;
    Stage shownStage = Stage::Waiting;
    bool locked = false;
    bool canSwitch = false;
    QImage picture;
    double progress = 0;
    QString preview;
    AirIconButton* switchCamera = nullptr;
};
