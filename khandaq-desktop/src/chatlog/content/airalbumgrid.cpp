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

#include "airalbumgrid.h"

#include "src/chatlog/content/filetransferwidget.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airpreferences.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imageviewerwidget.h"

#include <QDir>
#include <QEvent>
#include <QFileDialog>
#include <QFileInfo>
#include <QLabel>
#include <QPainter>
#include <QPainterPath>
#include <QPointer>
#include <QStandardPaths>

using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The same file in a cell: its id and its direction, as the history knows a file. */
bool sameFile(const ToxFile& a, const ToxFile& b)
{
    return a.resumeFileId == b.resumeFileId && a.direction == b.direction;
}
} // namespace

constexpr int AirAlbumGrid::gridWidth;

AirAlbumGrid::AirAlbumGrid(CoreFile& coreFile_, Settings& settings_, Style& style_,
                           IMessageBoxManager& messageBoxManager_, QWidget* parent)
    : QWidget(parent)
    , coreFile{coreFile_}
    , settings{settings_}
    , style{style_}
    , messageBoxManager{messageBoxManager_}
{
    // The grid lies on the ground of the transcript, as a file entry does.
    setAttribute(Qt::WA_TranslucentBackground, true);
    setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    words = new QLabel(this);
    words->setTextFormat(Qt::PlainText);
    words->setWordWrap(true);
    words->hide();
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirAlbumGrid::restyle);
    restyle();
}

AirAlbumGrid::~AirAlbumGrid() = default;

void AirAlbumGrid::setAlbum(const QVector<Cell>& albumCells, const QString& caption)
{
    const int count = albumCells.size();
    const bool mirrored = layoutDirection() == Qt::RightToLeft;
    cells = Air::Album::drawnCells(count, gridWidth, mirrored, &cellsHeight);
    // Later, not now: the entry may be the one whose tap led here.
    for (int i = count; i < entries.size(); ++i) {
        if (FileTransferWidget* const gone = entries.at(i)) {
            gone->hide();
            gone->deleteLater();
        }
    }
    entries.resize(count);
    for (int i = 0; i < count; ++i) {
        const Cell& cell = albumCells.at(i);
        FileTransferWidget*& entry = entries[i];
        if (entry && (!cell.here || !sameFile(entry->file(), cell.file))) {
            entry->hide();
            entry->deleteLater();
            entry = nullptr;
        }
        if (!cell.here) {
            continue;
        }
        if (entry) {
            entry->onFileTransferUpdate(cell.file);
            continue;
        }
        entry = new FileTransferWidget(this, coreFile, cell.file, settings, style,
                                       messageBoxManager);
        entry->setConversation(group, personName, personOnline);
        connect(entry, &FileTransferWidget::heldFileAccepted, this,
                &AirAlbumGrid::heldFileAccepted);
        FileTransferWidget* const opened = entry;
        connect(entry, &FileTransferWidget::cellOpened, this, [this, opened] {
            open(static_cast<int>(entries.indexOf(opened)));
        });
        entry->show();
    }
    words->setText(caption);
    words->setVisible(!caption.isEmpty());
    place();
}

void AirAlbumGrid::setConversation(bool group_, const QString& personName_, bool personOnline_)
{
    group = group_;
    personName = personName_;
    personOnline = personOnline_;
    for (FileTransferWidget* const entry : entries) {
        if (entry) {
            entry->setConversation(group, personName, personOnline);
        }
    }
}

bool AirAlbumGrid::offersAccept() const
{
    for (const FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::Accept)) {
            return true;
        }
    }
    return false;
}

bool AirAlbumGrid::acceptAll()
{
    bool any = false;
    bool asked = false;
    bool failed = false;
    QString folder;
    // The entries may go while the question is open: what is accepted is read after it.
    QVector<QPointer<FileTransferWidget>> waiting;
    for (FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::Accept)) {
            waiting.append(entry);
        }
    }
    for (const QPointer<FileTransferWidget>& held : waiting) {
        FileTransferWidget* const entry = held.data();
        if (!entry) {
            continue;
        }
        if (!entry->asksWhereToSave()) {
            entry->perform(Air::FileAction::Accept);
            any = true;
            continue;
        }
        if (!asked) {
            asked = true;
            const QString start = Air::saveQuestionFolder(
                settings.getGlobalAutoAcceptDir(),
                QStandardPaths::writableLocation(QStandardPaths::DownloadLocation),
                QDir::homePath(),
                [](const QString& candidate) { return QFileInfo(candidate).isDir(); });
            folder = QFileDialog::getExistingDirectory(
                AirWindow::of(this), AirStrings::text(AirStrings::Text::AlbumDownloadAll), start);
        }
        if (folder.isEmpty()) {
            continue;
        }
        if (!entry->acceptInto(folder)) {
            failed = true;
            break;
        }
        any = true;
    }
    if (failed) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileAcceptFailedTitle),
                          AirStrings::text(AirStrings::Text::FileNotWritable));
    }
    return any;
}

QStringList AirAlbumGrid::pathsHere() const
{
    QStringList paths;
    for (const FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::Open)) {
            paths.append(entry->file().filePath);
        }
    }
    return paths;
}

QString AirAlbumGrid::caption() const
{
    return words->text();
}

bool AirAlbumGrid::hasHeightForWidth() const
{
    return true;
}

int AirAlbumGrid::heightForWidth(int width) const
{
    std::ignore = width;
    if (words->isHidden()) {
        return cellsHeight;
    }
    return cellsHeight + Space::s6 + words->heightForWidth(gridWidth);
}

QSize AirAlbumGrid::sizeHint() const
{
    return QSize(gridWidth, heightForWidth(gridWidth));
}

void AirAlbumGrid::paintEvent(QPaintEvent* event)
{
    std::ignore = event;
    // An item that has not come yet is an empty cell of the same size, on the sunken ground.
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    for (int i = 0; i < entries.size(); ++i) {
        if (entries.at(i)) {
            continue;
        }
        QPainterPath box;
        box.addRoundedRect(QRectF(cellRect(i)), Radius::card, Radius::card);
        painter.fillPath(box, air().color(Color::Sunken));
    }
}

void AirAlbumGrid::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    place();
}

void AirAlbumGrid::changeEvent(QEvent* event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::LayoutDirectionChange && !cells.isEmpty()) {
        // In Arabic the grid is mirrored: x becomes 600 - x - w.
        cells = Air::Album::drawnCells(cells.size(), gridWidth,
                                       layoutDirection() == Qt::RightToLeft, &cellsHeight);
        place();
    }
}

QRect AirAlbumGrid::cellRect(int cell) const
{
    // At the start edge of the entry, as a single photo stands.
    const int start = layoutDirection() == Qt::RightToLeft ? qMax(0, width() - gridWidth) : 0;
    return cells.at(cell).translated(start, 0);
}

void AirAlbumGrid::place()
{
    for (int i = 0; i < entries.size(); ++i) {
        if (FileTransferWidget* const entry = entries.at(i)) {
            const QRect rect = cellRect(i);
            entry->setCell(rect.size());
            entry->move(rect.topLeft());
        }
    }
    const int start = layoutDirection() == Qt::RightToLeft ? qMax(0, width() - gridWidth) : 0;
    words->setGeometry(start, cellsHeight + Space::s6, gridWidth,
                       words->heightForWidth(gridWidth));
    update();
    const int height = heightForWidth(gridWidth);
    if (height != lastHeight) {
        lastHeight = height;
        updateGeometry();
        emit heightChanged();
    }
}

void AirAlbumGrid::restyle()
{
    words->setFont(air().font(TextRole::Body));
    AirPaint::textColor(words, air().color(Color::Ink));
    update();
}

void AirAlbumGrid::open(int cell)
{
    if (cell < 0 || cell >= entries.size() || !entries.at(cell)) {
        return;
    }
    const QStringList paths = pathsHere();
    const int at = static_cast<int>(paths.indexOf(entries.at(cell)->file().filePath));
    if (at < 0) {
        return;
    }
    (new ImageViewerWidget(paths, at, caption()))->show();
}
