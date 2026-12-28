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

// KHANDAQ (29.12.2026): the frame a call hands to toxav (ToxYUVFrame) is three planes that toxav
// reads as rows of their width, one after another. A plane whose rows are padded shifts the
// colours of the picture the other side sees.

#include "src/video/videoframe.h"

extern "C" {
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
}

#include <QtTest/QtTest>

#include <algorithm>
#include <cstdint>

namespace {
/** What each row of a plane of the pictures below holds: their luma, U and V by row. */
int valueOf(int plane, int row)
{
    return plane == 0 ? row / 2 : plane == 1 ? row : 255 - row;
}

/**
 * A picture in 4:2:0 with its rows at VideoFrame::dataAlignment, as the app makes one for a
 * recording (getAVFrame with no frame alignment): a row of 240 bytes is padded to 256. Each row
 * holds valueOf, the bytes past its width 0xEE.
 */
AVFrame* picture(QSize size)
{
    AVFrame* made = av_frame_alloc();
    if (!made) {
        return nullptr;
    }
    made->width = size.width();
    made->height = size.height();
    made->format = AV_PIX_FMT_YUV420P;
    if (av_image_alloc(made->data, made->linesize, size.width(), size.height(),
                       AV_PIX_FMT_YUV420P, VideoFrame::dataAlignment)
        < 0) {
        av_frame_free(&made);
        return nullptr;
    }
    for (int plane = 0; plane < 3; ++plane) {
        const int width = plane == 0 ? size.width() : size.width() / 2;
        const int rows = plane == 0 ? size.height() : size.height() / 2;
        for (int row = 0; row < rows; ++row) {
            uint8_t* const line = made->data[plane] + row * made->linesize[plane];
            std::fill_n(line, made->linesize[plane], uint8_t{0xEE});
            std::fill_n(line, width, static_cast<uint8_t>(valueOf(plane, row)));
        }
    }
    return made;
}

/**
 * The first row of a plane, read as toxav reads it, rows of width bytes one after another, that
 * does not hold its value; -1 when every row does.
 */
int firstWrongRow(const uint8_t* plane, int index, int width, int rows)
{
    for (int row = 0; row < rows; ++row) {
        const uint8_t* const line = plane + row * width;
        if (std::any_of(line, line + width,
                        [index, row](uint8_t value) { return value != valueOf(index, row); })) {
            return row;
        }
    }
    return -1;
}
} // namespace

class TestVideoFrame : public QObject
{
    Q_OBJECT
private slots:
    void aFrameOfACallHasNothingBetweenItsRows_data();
    void aFrameOfACallHasNothingBetweenItsRows();
    void aPictureWithPaddedRowsGoesToACallWithout();
    void aPictureWithNothingBetweenItsRowsGoesAsItIs();
};

void TestVideoFrame::aFrameOfACallHasNothingBetweenItsRows_data()
{
    // Sizes whose width is a multiple of 32 and half of it not: 32-byte rows would pad the
    // chroma planes. Then sizes whose planes have no padding either way.
    QTest::addColumn<QSize>("size");
    QTest::newRow("480x480") << QSize(480, 480);
    QTest::newRow("608x480") << QSize(608, 480);
    QTest::newRow("352x288") << QSize(352, 288);
    QTest::newRow("640x480") << QSize(640, 480);
    QTest::newRow("1280x720") << QSize(1280, 720);
    QTest::newRow("1920x1080") << QSize(1920, 1080);
}

void TestVideoFrame::aFrameOfACallHasNothingBetweenItsRows()
{
    QFETCH(QSize, size);
    // The camera's picture is of another size, so the frame of the call is made from it.
    AVFrame* const source = picture(QSize(320, 240));
    QVERIFY(source);
    VideoFrame frame(1, source, true);
    const AVFrame* const made = frame.getAVFrame(size, AV_PIX_FMT_YUV420P, true);
    QVERIFY(made);
    QCOMPARE(made->width, size.width());
    QCOMPARE(made->height, size.height());
    QCOMPARE(made->linesize[0], size.width());
    QCOMPARE(made->linesize[1], size.width() / 2);
    QCOMPARE(made->linesize[2], size.width() / 2);
    // It is the frame the call sends.
    const ToxYUVFrame sent = frame.toToxYUVFrame(size);
    QVERIFY(sent.y == made->data[0] && sent.u == made->data[1] && sent.v == made->data[2]);
}

void TestVideoFrame::aPictureWithPaddedRowsGoesToACallWithout()
{
    // Rows of 480 bytes in its luma plane, as wide as the picture; of 256 in its chroma planes,
    // 240 of them its own.
    AVFrame* const source = picture(QSize(480, 480));
    QVERIFY(source);
    QCOMPARE(source->linesize[0], 480);
    QCOMPARE(source->linesize[1], 256);
    VideoFrame frame(1, source, true);
    const ToxYUVFrame sent = frame.toToxYUVFrame();
    QVERIFY(sent.isValid());
    QCOMPARE(static_cast<int>(sent.width), 480);
    QCOMPARE(static_cast<int>(sent.height), 480);
    QCOMPARE(firstWrongRow(sent.y, 0, 480, 480), -1);
    QCOMPARE(firstWrongRow(sent.u, 1, 240, 240), -1);
    QCOMPARE(firstWrongRow(sent.v, 2, 240, 240), -1);
}

void TestVideoFrame::aPictureWithNothingBetweenItsRowsGoesAsItIs()
{
    // 320 and 160 bytes are multiples of 32: the call sends the picture's own planes, not a copy.
    AVFrame* const source = picture(QSize(320, 240));
    QVERIFY(source);
    QCOMPARE(source->linesize[1], 160);
    VideoFrame frame(1, source, true);
    const ToxYUVFrame sent = frame.toToxYUVFrame();
    QVERIFY(sent.y == source->data[0] && sent.u == source->data[1] && sent.v == source->data[2]);
    QCOMPARE(firstWrongRow(sent.u, 1, 160, 120), -1);
    QCOMPARE(firstWrongRow(sent.v, 2, 160, 120), -1);
}

QTEST_GUILESS_MAIN(TestVideoFrame)
#include "videoframe_test.moc"
