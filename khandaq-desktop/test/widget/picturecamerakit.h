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

#include "src/video/videoframe.h"
#include "src/video/videosource.h"

#include <QAbstractButton>
#include <QAction>
#include <QApplication>
#include <QImage>
#include <QMenu>
#include <QStringList>
#include <QTimer>
#include <QtTest/QtTest>

#include <cstring>
#include <memory>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
#pragma GCC diagnostic pop
}

/**
 * KHANDAQ (parity CNT-03 and APP-07, the camera): a camera of the tests for the QR readers, so that no test opens the
 * camera of the computer it runs on.
 */
namespace PictureCameraKit {

/** Sends the pictures it is given, as a camera's frames, and counts who listens. */
class PictureCamera : public VideoSource
{
public:
    void subscribe() override
    {
        ++subscribers;
    }
    void unsubscribe() override
    {
        --subscribers;
    }
    void push(const QImage& picture)
    {
        const QImage rgb = picture.convertToFormat(QImage::Format_RGB888);
        AVFrame* frame = av_frame_alloc();
        frame->width = rgb.width();
        frame->height = rgb.height();
        frame->format = AV_PIX_FMT_RGB24;
        if (av_image_alloc(frame->data, frame->linesize, rgb.width(), rgb.height(),
                           AV_PIX_FMT_RGB24, VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&frame);
            return;
        }
        for (int y = 0; y < rgb.height(); ++y) {
            std::memcpy(frame->data[0] + y * frame->linesize[0], rgb.constScanLine(y),
                        static_cast<size_t>(rgb.width()) * 3);
        }
        emit frameAvailable(std::make_shared<VideoFrame>(id, frame, true));
    }
    int subscribers = 0;
};

/**
 * A click on a QR button (AirQrButton), whose menu runs its own loop: the entry at index chosen with
 * the keys. The texts of the menu's entries, in their order.
 */
inline QStringList chooseEntry(QAbstractButton* qrButton, int index)
{
    QStringList texts;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, &poll, [&texts, &poll, index] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        poll.stop();
        for (const QAction* const action : menu->actions()) {
            texts.append(action->text());
        }
        for (int step = 0; step <= index; ++step) {
            QTest::keyClick(menu, Qt::Key_Down);
        }
        QTest::keyClick(menu, Qt::Key_Return);
    });
    poll.start();
    qrButton->click();
    return texts;
}

/** The same for the first entry, Camera. */
inline QStringList chooseCamera(QAbstractButton* qrButton)
{
    return chooseEntry(qrButton, 0);
}

} // namespace PictureCameraKit
