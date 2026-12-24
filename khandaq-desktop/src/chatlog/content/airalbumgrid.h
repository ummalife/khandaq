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

#include "src/chatlog/airbubblebody.h"
#include "src/core/toxfile.h"
#include "src/model/air/airmodel.h"

#include <QRect>
#include <QString>
#include <QVector>
#include <QWidget>

class CoreFile;
class FileTransferWidget;
class IMessageBoxManager;
class Settings;
class Style;

namespace AlbumParts {
class Caption;
class Progress;
} // namespace AlbumParts

/**
 * KHANDAQ (30.11.2026): an album of photos and videos as one entry of the transcript
 * (DESIGN-media-albums.md, 1.2 and 4): the grid of section 4.1 as wide as a bubble of the chat may
 * be, at most gridWidth, mirrored in a language written from the right, and the caption under it.
 * KHANDAQ (task 14, 03.12.2026): over its bottom the progress of the whole album while it goes or
 * comes, and how many of ours were not sent. Each cell is the entry
 * of its file as a cell (FileTransferWidget::setCell), so it keeps every state a file has; an item
 * that has not come yet is an empty cell of the same size. A tap on a cell that is here opens the
 * viewer on the album at that item. KHANDAQ (01.12.2026, #102): the grid fills its bubble from edge
 * to edge and is cut by the outline of that; the caption keeps 12 px off the sides.
 */
class AirAlbumGrid final : public QWidget, public AirBubbleBody
{
    Q_OBJECT
    Q_INTERFACES(AirBubbleBody)

public:
    /**
     * The widest the grid is drawn: it follows the width a bubble of the chat may have
     * (AirBubble::widestOf), laid out again as the window changes its width. KHANDAQ (task 14,
     * 03.12.2026): 480, it was 240, the box of a single photo (FileTransferWidget).
     */
    static constexpr int gridWidth = 480;

    /** A cell: the file of its item, or none for one that has not come. */
    struct Cell
    {
        bool here = false;
        ToxFile file;
        /**
         * KHANDAQ (inbox #137, 04.12.2026): the picture is a preview a new member got
         * (FileTransferWidget::setPreviewOnly): its cell and the viewer say so.
         */
        bool previewOnly = false;
    };

    AirAlbumGrid(CoreFile& coreFile, Settings& settings, Style& style,
                 IMessageBoxManager& messageBoxManager, QWidget* parent = nullptr);
    ~AirAlbumGrid() override;

    /** What the grid shows: its cells in index order, and the words of its caption, or none. */
    void setAlbum(const QVector<Cell>& cells, const QString& caption);
    /** As FileTransferWidget::setConversation, for every cell. */
    void setConversation(bool group, const QString& personName, bool personOnline,
                         Air::NetworkState network = Air::NetworkState::Direct);
    /**
     * Accepts every item still offered (Download all): where they go is asked once, for all of
     * them. False when none waits.
     */
    bool acceptAll();
    /** Whether an item still waits for Accept (Download all). */
    bool offersAccept() const;
    /**
     * KHANDAQ (inbox #106): shows every item of Khandaq Community that is here already and waits
     * for a tap (Show all), each written where the files of the group go. False when none waits.
     */
    bool showAll();
    /** Whether an item is here already and waits for a tap (Show all). */
    bool offersShow() const;
    /**
     * KHANDAQ (inbox #106, PARITY MED-12): stops every item of ours that still goes or waits to
     * go (Cancel sending): a cell has no buttons of its own. False when none does.
     */
    bool cancelAll();
    /** Whether an item of ours still goes or waits to go (Cancel sending). */
    bool offersCancel() const;
    /**
     * KHANDAQ (task 14, 03.12.2026): sends every item of ours that was not sent again, each
     * alone and in its cell (Send again). False when none waits for it.
     */
    bool sendAgainAll();
    /** Whether an item of ours was not sent and can go again (Send again). */
    bool offersSendAgain() const;
    /** KHANDAQ (task 14): what the progress over the bottom of the grid says; empty for nothing. */
    QString progressText() const;
    /** The paths of the items that are here, in index order (Save all, the viewer). */
    QStringList pathsHere() const;
    /**
     * KHANDAQ (task 14, part 2, DESIGN-media-albums.md 4.3): the shapes the grid is laid out by,
     * one per cell in index order, once every cell shows its picture; empty until then, and the
     * grid is that of the number of its items (section 4.1).
     */
    QVector<int> cellShapes() const;
    QString caption() const;
    /**
     * KHANDAQ (MSG-17, 13.12.2026): the link of the caption at `at`, in the grid's coordinates;
     * empty for none. A right click there opens the album's menu with this link, which Copy Link
     * copies.
     */
    QString linkAt(const QPoint& at) const;
    /** KHANDAQ (MSG-45): the cell at `at`, in the grid's coordinates; -1 for none. */
    int cellAt(const QPoint& at) const;

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;

    /** KHANDAQ (01.12.2026, #102): as wide as the grid, whatever the caption says. */
    ChatLineContent::Measure measureWithin(int most) const override;
    ChatLineContent::Picture picture() const override;
    void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners) override;
    qreal lastBaseline() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plate of the time over the grid, where no
     * caption holds it: the cells keep their marks clear of it as of the line.
     */
    void setMetaPlate(const QRectF& plate) override;
    /** KHANDAQ (task 14): the plates over the grid, in its coordinates: the line, the time. */
    QRectF linePlate() const;
    QRectF timePlate() const;

signals:
    /** The grid grew or shrank: cells came or went, or the caption changed. */
    void heightChanged();
    /** As FileTransferWidget::heldFileAccepted, from a cell. */
    void heldFileAccepted(const ToxFile& file);
    /** As FileTransferWidget::groupFileSendCancelled, from a cell. */
    void groupFileSendCancelled(const ToxFile& file);
    /** As FileTransferWidget::groupFileSentAgain, from a cell. */
    void groupFileSentAgain(const ToxFile& file);
    /** As FileTransferWidget::groupFileWanted, from a cell. */
    void groupFileWanted(const ToxFile& file, bool wanted);

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    void place();
    void restyle();
    /** Opens the viewer on the album at the item of cell. */
    void open(int cell);
    QRect cellRect(int cell) const;
    /** KHANDAQ (#102): the width the grid is drawn at in an entry that wide. */
    static int drawnWidth(int entryWidth);
    /** The cells at the width the entry has, at most gridWidth. */
    void drawCells();
    /**
     * KHANDAQ (task 14, part 2): the cells drawn at width, by the shapes of the pictures once all
     * of them are here (cellShapes), else by the number of items; height takes the grid's.
     */
    QVector<QRect> layOut(int width, bool mirrored, int* height) const;
    /** KHANDAQ (task 14): what the progress of the whole album says, from its cells. */
    void tellProgress();
    /** Gives every cell what it stands on and what cuts it. */
    void cutCells();
    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): places the marks of the cells clear of the
     * line and the time over the grid, the play mark one size in a row (Air::Album::placeMarks).
     */
    void placeMarks();

    CoreFile& coreFile;
    Settings& settings;
    Style& style;
    IMessageBoxManager& messageBoxManager;

    /** The entry of each cell; null for an empty one. */
    QVector<FileTransferWidget*> entries;
    QVector<QRect> cells;
    int cellsHeight = 0;
    AlbumParts::Caption* words = nullptr;
    AlbumParts::Progress* progress = nullptr;
    bool group = false;
    QString personName;
    bool personOnline = true;
    Air::NetworkState network = Air::NetworkState::Direct;
    /** KHANDAQ (#102): the inks of the bubble the album stands in, and its outline. */
    AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    QRectF outlineBox;
    AirBubble::Corners outlineCorners;
    QPainterPath outline;
    /** KHANDAQ (task 14): the plate of the time over the grid; empty for none. */
    QRectF metaPlate;
};
