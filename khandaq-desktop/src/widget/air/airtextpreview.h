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

#include "src/model/air/airderive.h"
#include "src/widget/air/airwallpaperlayer.h"
#include "src/widget/style.h"

#include <QGraphicsView>

#include <memory>
#include <vector>

class ChatMessage;
class DocumentCache;
class QGraphicsScene;
class Settings;
class SmileyPack;

/**
 * KHANDAQ (task 16, stage 4): a short conversation in the person's text settings over them in Settings >
 * Appearance (design/DESIGN.md, "Font settings"): Arabic with its marks and English from the other side, a reply
 * of ours in Russian with its mark, and English with Russian from the other side, drawn by the entries of the log
 * themselves (ChatMessage in a scene of its own). A change of the size, Heavier or the line spacing, of the
 * theme or of the language draws them again.
 */
class AirTextPreview : public QGraphicsView
{
    Q_OBJECT
public:
    explicit AirTextPreview(Settings& settings, QWidget* parent = nullptr);
    ~AirTextPreview() override;

    QSize sizeHint() const override;
    /**
     * The entries made again in the settings in force, and laid out at the width of the view; while the view is
     * not shown, when it shows (KHANDAQ, task 16, stage 2b, part 3: two previews, Appearance's and Your colours',
     * would otherwise both be made again on every switch of the mode or the theme).
     */
    void refill();
    /**
     * KHANDAQ (task 16, stage 2b, part 3): the conversation in other colours than the palette in force, the
     * colours of Your colours; none for the palette in force. The palette must live while it is drawn.
     */
    void drawIn(const Air::Derive::Palette* drawn);
    /**
     * KHANDAQ (task 16, stage 3): the conversation over a wallpaper, the one being chosen in Chat
     * wallpaper; none for chat-ground. Drawn in the coordinates of the view, never mirrored.
     */
    void drawOver(const AirWallpaper::Look& look);
    void drawOverNothing();
    /** The wallpaper drawn under the conversation, when there is one. */
    const AirWallpaper::Look* wallpaper() const;

protected:
    void resizeEvent(QResizeEvent* event) override;
    void paintEvent(QPaintEvent* event) override;
    void showEvent(QShowEvent* event) override;
    void drawBackground(QPainter* painter, const QRectF& rect) override;

private:
    void layOut();

    Settings& settings;
    /** The style the entries take their sheets from, as a log's own. */
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    QGraphicsScene* scene = nullptr;
    std::vector<std::shared_ptr<ChatMessage>> entries;
    int height = 0;
    const Air::Derive::Palette* colours = nullptr;
    /** The entries are of settings or colours that changed while the view was not shown. */
    bool stale = false;
    bool overWallpaper = false;
    AirWallpaper::Look under;
};
