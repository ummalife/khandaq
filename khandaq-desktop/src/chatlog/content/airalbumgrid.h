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

#include "src/core/toxfile.h"

#include <QRect>
#include <QString>
#include <QVector>
#include <QWidget>

class CoreFile;
class FileTransferWidget;
class IMessageBoxManager;
class QLabel;
class Settings;
class Style;

/**
 * KHANDAQ (30.11.2026): an album of photos and videos as one entry of the transcript
 * (DESIGN-media-albums.md, 1.2 and 4): the grid of section 4.1 at the width of a single photo,
 * mirrored in a language written from the right, and the caption under it. Each cell is the entry
 * of its file as a cell (FileTransferWidget::setCell), so it keeps every state a file has; an item
 * that has not come yet is an empty cell of the same size. A tap on a cell that is here opens the
 * viewer on the album at that item.
 */
class AirAlbumGrid final : public QWidget
{
    Q_OBJECT

public:
    /** The width the grid is drawn at: the box of a single photo (FileTransferWidget). */
    static constexpr int gridWidth = 240;

    /** A cell: the file of its item, or none for one that has not come. */
    struct Cell
    {
        bool here = false;
        ToxFile file;
    };

    AirAlbumGrid(CoreFile& coreFile, Settings& settings, Style& style,
                 IMessageBoxManager& messageBoxManager, QWidget* parent = nullptr);
    ~AirAlbumGrid() override;

    /** What the grid shows: its cells in index order, and the words of its caption, or none. */
    void setAlbum(const QVector<Cell>& cells, const QString& caption);
    /** As FileTransferWidget::setConversation, for every cell. */
    void setConversation(bool group, const QString& personName, bool personOnline);
    /**
     * Accepts every item still offered (Download all): where they go is asked once, for all of
     * them. False when none waits.
     */
    bool acceptAll();
    /** Whether an item still waits for Accept (Download all). */
    bool offersAccept() const;
    /** The paths of the items that are here, in index order (Save all, the viewer). */
    QStringList pathsHere() const;
    QString caption() const;

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;

signals:
    /** The grid grew or shrank: cells came or went, or the caption changed. */
    void heightChanged();
    /** As FileTransferWidget::heldFileAccepted, from a cell. */
    void heldFileAccepted(const ToxFile& file);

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

    CoreFile& coreFile;
    Settings& settings;
    Style& style;
    IMessageBoxManager& messageBoxManager;

    /** The entry of each cell; null for an empty one. */
    QVector<FileTransferWidget*> entries;
    QVector<QRect> cells;
    int cellsHeight = 0;
    QLabel* words = nullptr;
    bool group = false;
    QString personName;
    bool personOnline = true;
    int lastHeight = -1;
};
