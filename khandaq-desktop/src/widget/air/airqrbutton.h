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

#include "src/model/air/airqr.h"
#include "src/widget/air/airwidgets.h"

#include <atomic>
#include <memory>

class QMimeData;

/**
 * KHANDAQ (parity CNT-03): "QR code" of New contact and of joining a group: the camera of calls
 * (wave 3, AirQrCamera), a picture file, the picture in the clipboard or a part of the screen, each
 * only when asked. The picture is read off
 * the main thread; one asked for later, or the panel folded (cancel), lets go of the one before,
 * and one that takes longer than waitMs does not read. Hidden without a decoder, and the screen on
 * Wayland, which shows it to no program.
 */
class AirQrButton : public AirButton
{
    Q_OBJECT
public:
    static constexpr int waitMs = 10000;

    explicit AirQrButton(QWidget* parent = nullptr, Air::QrDecode decode = Air::qrDecode(),
                         int longestMs = waitMs);
    ~AirQrButton() override;

    /** Whether the codes of a picture can be read at all. */
    bool isAvailable() const;
    /** Whether the system lets a program see the screen. */
    static bool seesScreen();
    /** The words for what a picture without a code of ours gave; empty for one that was found. */
    static QString wordsFor(Air::QrOutcome::Kind kind);

    void readFile(const QString& path);
    void readPicture(const QImage& picture);
    /**
     * The picture of mime data: the picture file it names, as a file manager copies one, else the
     * bytes of a picture it holds, read as a file is, else the picture the system decodes for it.
     */
    void readData(const QMimeData* mime);
    /** Nobody waits for the picture being read any more: what it gives is told to nobody. */
    void cancel();
    bool isReading() const;

signals:
    /** A picture is being read. */
    void started();
    /** What it gave; never Cancelled. */
    void done(const Air::QrOutcome& outcome);

private:
    void openMenu();
    /** Camera: the camera of calls reads until a code gives something (AirQrCamera::open). */
    void readCamera();
    void chooseFile();
    /** Bytes such as a picture file holds (Air::loadQrBytes). */
    void readBytes(const QByteArray& bytes);
    /** A part of the screen, once the system lets the app record it (MediaAccess). */
    void grabScreen();
    void retranslate();
    /** Runs work off the main thread and tells what it gives, unless it is let go of first. */
    void run(std::function<Air::QrOutcome(const std::atomic<bool>& cancelled)> work);

    Air::QrDecode decode;
    int limitMs;
    /** The flag of the picture being read; none while nothing is. */
    std::shared_ptr<std::atomic<bool>> reading;
};
