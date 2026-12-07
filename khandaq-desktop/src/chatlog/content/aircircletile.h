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

#include <QByteArray>
#include <QImage>
#include <QString>
#include <QWidget>

#include <functional>

class QVariantAnimation;

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a video message in the conversation, the
 * round tile of a file entry (FileTransferWidget) that is a circle. No bubble stands around it.
 *
 * Before it is here: `sunken`, its length from its tag in the middle in tabular figures, its size,
 * and the glyph of what a tap does (Download) or the ring of its transfer, as a file shows them.
 * Once here: its first picture with a play mark; muted and looping while it autoplays
 * (AirCirclePlayer, chosen by the transcript); a tap plays it with sound, grows it from 240 to 320
 * (at once with reduced motion), runs a ring of accent, 3 wide, around it and counts the time left
 * on its plate; a second tap pauses it. A circle of theirs not yet heard to its end has the unread
 * dot (accent, 8 across) at its end edge. The picture never mirrors for the interface.
 *
 * It is one element for a screen reader, a button whose action is Play or Pause.
 */
class AirCircleTile final : public QWidget
{
    Q_OBJECT
public:
    explicit AirCircleTile(QWidget* parent = nullptr);
    ~AirCircleTile() override;

    /** Its circle: the file id, the length its tag says and whose it is. */
    void setCircle(const QByteArray& fileId, qint64 durationMs, bool theirs);
    /** Where its file is, once it is here (empty before): what plays. */
    void setPath(const QString& path);
    QString path() const;
    /**
     * What it shows of its transfer: the glyph of what a tap does (empty: none), the share moved
     * (negative: no ring of it) and the size in words.
     */
    void setTransfer(const QString& glyph, double progress, const QString& sizeText);
    /** The first picture, as the read of the file brings it; null: none yet. */
    void setFirstPicture(const QImage& picture);

    /** The side as drawn now: 240, or up to 320 while it plays with sound. */
    int side() const;
    /** The unread dot shows (a circle of theirs not yet heard to its end here). */
    bool showsUnreadDot() const;
    /** What a tap does now, as a screen reader names it: Play, Pause, or the transfer's word. */
    QString actionWords() const;
    /** The ring now: the share played, or of the transfer; negative for none. */
    double ringShare() const;
    /** The time on its plate now ("0:12", the time left while it plays); empty for none. */
    QString plateText() const;

    /**
     * A tap, a key or a screen reader's action: the transfer's action while a glyph shows (onClick,
     * FileTransferWidget decides by what the file waits for), else Play or Pause.
     */
    void tap();
    std::function<void()> onClick;
    /** The words of what a tap does before the file is here; empty once here (Play or Pause). */
    void setTransferAction(const QString& words);

    QSize sizeHint() const override;

signals:
    /** It grew or shrank: the entry takes its new size. */
    void sideChanged();

protected:
    void paintEvent(QPaintEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void mouseReleaseEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;

private:
    void onPlayer(const QString& changedPath);
    /** Grows to 320 while it plays with sound or stands paused; back to 240 otherwise. */
    void followPlayer();
    void setDrawnSide(qreal value);

    QByteArray id;
    qint64 durationMs = 0;
    bool theirs = false;
    QString filePath;
    QString glyph;
    double transferShare = -1;
    QString size;
    QString transferWords;
    QImage first;
    qreal drawnSide;
    bool grown = false;
    QVariantAnimation* growth = nullptr;
    bool pressed = false;
    QPoint pressedAt;
};
