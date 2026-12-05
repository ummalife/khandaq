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

#include "airalbum.h"

#include "src/model/air/airmedia.h"

#include <QHash>
#include <QRandomGenerator>
#include <QSet>

#include <algorithm>
#include <map>
#include <numeric>
#include <utility>

namespace Air {
namespace Album {

namespace {
constexpr char magic[] = {0x4B, 0x51, 0x41};
constexpr quint8 version = 0x01;
constexpr quint8 captionIndex = 0xFF;
constexpr quint8 captionFlag = 0x01;
constexpr int albumIdAt = 4;
constexpr int indexAt = 12;
constexpr int countAt = 13;
constexpr int videosAt = 14;
constexpr int flagsAt = 15;
constexpr int randomAt = 16;
constexpr int randomBytes = 16;
/** The most items whose grid has rows of two and three; more have rows of three and four. */
constexpr int rowsOfThreeFrom = 11;

quint8 byteAt(const QByteArray& bytes, int at)
{
    return static_cast<quint8>(bytes.at(at));
}

QByteArray randomBytesOf(int size)
{
    QByteArray bytes(size, '\0');
    for (int i = 0; i < size; ++i) {
        bytes[i] = static_cast<char>(QRandomGenerator::system()->bounded(256));
    }
    return bytes;
}

/** A row's place by time, then by its place in the log: what "earliest" means. */
bool earlier(const Row& a, const Row& b)
{
    return std::make_pair(a.timeMs, a.n) < std::make_pair(b.timeMs, b.n);
}

/** An album as assemble gathers it. */
struct Gathered
{
    QString author;
    Tag shape;
    /** Its items by index, as rows of the input. */
    std::map<int, int> items;
    /** Rows that carry the id of an item held already. */
    QVector<int> copies;
    /** The row of its caption; -1 for none. */
    int caption = -1;
};

/**
 * KHANDAQ (task 14, 03.12.2026): rows of square cells from the top of the canvas, the first
 * narrower of them across - 1 cells wide, the others across.
 */
void squareRows(int rows, int narrower, int across, QVector<QRect>* cells, int* height)
{
    for (int row = 0; row < rows; ++row) {
        const int inRow = row < narrower ? across - 1 : across;
        const int side = canvasWidth / inRow;
        for (int column = 0; column < inRow; ++column) {
            cells->append(QRect(column * side, *height, side, side));
        }
        *height += side;
    }
}

int earliestItem(const Gathered& album, const QVector<Row>& rows)
{
    int best = -1;
    for (const auto& held : album.items) {
        if (best < 0 || earlier(rows.at(held.second), rows.at(best))) {
            best = held.second;
        }
    }
    return best;
}
} // namespace

bool Tag::isCaption() const
{
    return index < 0;
}

bool Tag::sameShape(const Tag& other) const
{
    return count == other.count && videos == other.videos && hasCaption == other.hasCaption;
}

bool readTag(const QByteArray& id, Where where, Tag* tag)
{
    if (id.size() != tagBytes || id.left(3) != QByteArray(magic, 3) || byteAt(id, 3) != version) {
        return false;
    }
    const QByteArray albumId = id.mid(albumIdAt, albumIdBytes);
    const int index = byteAt(id, indexAt);
    const int count = byteAt(id, countAt);
    const int videos = byteAt(id, videosAt);
    if (albumId == QByteArray(albumIdBytes, '\0') || count < minCount || count > maxCount
        || videos > count) {
        return false;
    }
    const bool caption = index == captionIndex;
    if (caption ? where != Where::Text : (index >= count || where != Where::File)) {
        return false;
    }
    if (tag) {
        tag->albumId = albumId;
        tag->index = caption ? -1 : index;
        tag->count = count;
        tag->videos = videos;
        // Bits 1 to 7 are 0 when sent and ignored when read.
        tag->hasCaption = (byteAt(id, flagsAt) & captionFlag) != 0;
    }
    return true;
}

QByteArray makeTag(const Tag& tag, const QByteArray& random16)
{
    QByteArray id(magic, 3);
    id.append(static_cast<char>(version));
    id.append(tag.albumId.left(albumIdBytes).leftJustified(albumIdBytes, '\0'));
    id.append(static_cast<char>(tag.isCaption() ? captionIndex : tag.index));
    id.append(static_cast<char>(tag.count));
    id.append(static_cast<char>(tag.videos));
    id.append(static_cast<char>(tag.hasCaption ? captionFlag : 0));
    id.append(random16.size() == randomBytes ? random16 : randomBytesOf(randomBytes));
    Q_ASSERT(id.size() == tagBytes && randomAt == tagBytes - randomBytes);
    return id;
}

QByteArray newAlbumId()
{
    QByteArray id;
    do {
        id = randomBytesOf(albumIdBytes);
    } while (id == QByteArray(albumIdBytes, '\0'));
    return id;
}

QVector<QRect> gridCells(int n, int* canvasHeight)
{
    QVector<QRect> cells;
    int height = 0;
    if (n == 2) {
        cells = {QRect(0, 0, 300, 300), QRect(300, 0, 300, 300)};
        height = 300;
    } else if (n == 3) {
        // One big square on the left, two small ones stacked on the right.
        cells = {QRect(0, 0, 400, 400), QRect(400, 0, 200, 200), QRect(400, 200, 200, 200)};
        height = 400;
    } else if (n >= 4 && n < rowsOfThreeFrom) {
        // r rows; the first 3r - n hold two cells, the others three.
        const int rows = (n + 2) / 3;
        squareRows(rows, 3 * rows - n, 3, &cells, &height);
    } else if (n >= rowsOfThreeFrom && n <= maxCount) {
        // KHANDAQ (task 14): r rows; the first 4r - n hold three cells, the others four.
        const int rows = (n + 3) / 4;
        squareRows(rows, 4 * rows - n, 4, &cells, &height);
    }
    if (canvasHeight) {
        *canvasHeight = height;
    }
    return cells;
}

int edgeAt(int units, int width)
{
    // Edges, not sizes, so that neighbours meet without a seam; half a point goes up.
    return static_cast<int>((2LL * units * width + canvasWidth) / (2LL * canvasWidth));
}

namespace {
/** a / b + 1/2, rounded down, in integers (section 4.3). */
qint64 halfUp(qint64 a, qint64 b)
{
    return (2 * a + b) / (2 * b);
}

/** The cells on the canvas drawn at width, as drawnCells draws them. */
QVector<QRect> drawUnits(const QVector<QRect>& units, int canvasHeight, int width, bool mirrored,
                         int* height)
{
    QVector<QRect> drawn;
    drawn.reserve(units.size());
    for (const QRect& cell : units) {
        const int x = mirrored ? canvasWidth - cell.x() - cell.width() : cell.x();
        const int y = cell.y();
        int left = edgeAt(x, width);
        int top = edgeAt(y, width);
        int right = edgeAt(x + cell.width(), width);
        int bottom = edgeAt(y + cell.height(), width);
        // A side that touches another cell gives up 1, for a gap of 2.
        if (x > 0) {
            ++left;
        }
        if (y > 0) {
            ++top;
        }
        if (x + cell.width() < canvasWidth) {
            --right;
        }
        if (y + cell.height() < canvasHeight) {
            --bottom;
        }
        drawn.append(QRect(left, top, right - left, bottom - top));
    }
    if (height) {
        *height = units.isEmpty() ? 0 : edgeAt(canvasHeight, width);
    }
    return drawn;
}
} // namespace

QVector<QRect> drawnCells(int n, int width, bool mirrored, int* height)
{
    int canvasHeight = 0;
    const QVector<QRect> units = gridCells(n, &canvasHeight);
    return drawUnits(units, canvasHeight, width, mirrored, height);
}

int shapeOf(int width, int height)
{
    if (width <= 0 || height <= 0) {
        return 0;
    }
    return static_cast<int>(qBound<qint64>(shapeMin, halfUp(1000LL * width, height), shapeMax));
}

QVector<int> rowsOf(int n)
{
    if (n < minCount || n > maxCount) {
        return {};
    }
    if (n == 2) {
        return {2};
    }
    if (n == 3) {
        return {1, 2};
    }
    const int across = n < rowsOfThreeFrom ? 3 : 4;
    const int rows = (n + across - 1) / across;
    const int fewer = across * rows - n;
    QVector<int> out;
    for (int row = 0; row < rows; ++row) {
        out.append(row < fewer ? across - 1 : across);
    }
    return out;
}

QVector<QRect> shapedCells(const QVector<int>& shapes, int* canvasHeight)
{
    QVector<QRect> cells;
    int y = 0;
    const QVector<int> rows = rowsOf(static_cast<int>(shapes.size()));
    const bool held = std::all_of(shapes.cbegin(), shapes.cend(),
                                  [](int q) { return q >= shapeMin && q <= shapeMax; });
    if (rows.isEmpty() || !held) {
        if (canvasHeight) {
            *canvasHeight = 0;
        }
        return cells;
    }
    int at = 0;
    for (const int across : rows) {
        QVector<int> row = shapes.mid(at, across);
        at += across;
        if (across == 1) {
            // Alone in its row, never taller than it is wide.
            row[0] = qBound(shapeOneMin, row.at(0), shapeMax);
        }
        const qint64 total = std::accumulate(row.cbegin(), row.cend(), qint64{0});
        const int height = static_cast<int>(halfUp(600000, total));
        int left = 0;
        qint64 soFar = 0;
        for (const int q : row) {
            soFar += q;
            const int right = static_cast<int>(halfUp(canvasWidth * soFar, total));
            cells.append(QRect(left, y, right - left, height));
            left = right;
        }
        y += height;
    }
    if (canvasHeight) {
        *canvasHeight = y;
    }
    return cells;
}

QVector<QRect> drawnShapedCells(const QVector<int>& shapes, int width, bool mirrored, int* height)
{
    int canvasHeight = 0;
    const QVector<QRect> units = shapedCells(shapes, &canvasHeight);
    return drawUnits(units, canvasHeight, width, mirrored, height);
}

QStringList distinctNames(const QStringList& names)
{
    QSet<QString> taken;
    QStringList out;
    out.reserve(names.size());
    for (const QString& name : names) {
        const int dot = name.lastIndexOf(QLatin1Char('.'));
        const QString stem = dot > 0 ? name.left(dot) : name;
        const QString extension = dot > 0 ? name.mid(dot) : QString();
        QString shown = name;
        for (int suffix = 2; taken.contains(shown.toLower()); ++suffix) {
            shown = QStringLiteral("%1_%2%3").arg(stem).arg(suffix).arg(extension);
        }
        taken.insert(shown.toLower());
        out.append(shown);
    }
    return out;
}

bool captionFits(const QString& caption)
{
    return caption.toUtf8().size() <= captionMaxBytes;
}

bool isMedia(const QString& fileName)
{
    const FileKind kind = fileKindOf(fileName);
    return kind == FileKind::Photo || kind == FileKind::Video;
}

bool canGoAsAlbum(const QStringList& fileNames)
{
    return fileNames.size() >= minCount && fileNames.size() <= maxCount
           && std::all_of(fileNames.cbegin(), fileNames.cend(), isMedia);
}

Plan plan(const QStringList& fileNames, const QString& caption)
{
    Plan result;
    if (!canGoAsAlbum(fileNames)) {
        return result;
    }
    result.shape.albumId = newAlbumId();
    result.shape.count = fileNames.size();
    result.shape.videos = static_cast<int>(
        std::count_if(fileNames.cbegin(), fileNames.cend(), [](const QString& name) {
            return fileKindOf(name) == FileKind::Video;
        }));
    result.shape.hasCaption = !caption.trimmed().isEmpty();
    result.names = distinctNames(fileNames);
    for (int index = 0; index < result.shape.count; ++index) {
        Tag item = result.shape;
        item.index = index;
        result.itemIds.append(makeTag(item));
    }
    if (result.shape.hasCaption) {
        Tag words = result.shape;
        words.index = -1;
        result.captionId = makeTag(words);
    }
    return result;
}

Assembly assemble(bool personChat, qint64 nowMs, const QVector<Row>& rows)
{
    // The album key: the chat (all rows are of one), the author and the album id.
    QHash<QPair<QString, QByteArray>, int> albumOf;
    QVector<Gathered> albums;
    for (int at = 0; at < rows.size(); ++at) {
        const Row& row = rows.at(at);
        Tag tag;
        if (!row.file || !readTag(row.id, Where::File, &tag)) {
            continue;
        }
        const auto key = qMakePair(row.author, tag.albumId);
        auto found = albumOf.constFind(key);
        if (found == albumOf.constEnd()) {
            Gathered album;
            album.author = row.author;
            album.shape = tag;
            album.shape.index = 0;
            found = albumOf.insert(key, albums.size());
            albums.append(album);
        }
        Gathered& album = albums[found.value()];
        if (!album.shape.sameShape(tag)) {
            // It says otherwise than the first item: shown on its own.
            continue;
        }
        const auto held = album.items.find(tag.index);
        if (held == album.items.end()) {
            album.items.emplace(tag.index, at);
        } else if (rows.at(held->second).id == row.id) {
            // The same item again: one item, its copy drawn by nobody.
            album.copies.append(at);
        }
        // Another id on a held index is shown on its own.
    }

    QSet<int> taken;
    if (personChat) {
        for (int at = 0; at < rows.size(); ++at) {
            const Row& row = rows.at(at);
            Tag tag;
            if (row.file || !readTag(row.id, Where::Text, &tag)) {
                continue;
            }
            const auto found = albumOf.constFind(qMakePair(row.author, tag.albumId));
            // Until an item of its album is here, it is an ordinary text.
            if (found != albumOf.constEnd() && albums.at(found.value()).caption < 0) {
                albums[found.value()].caption = at;
                taken.insert(at);
            }
        }
    } else {
        QVector<int> byAnchor;
        for (int i = 0; i < albums.size(); ++i) {
            byAnchor.append(i);
        }
        std::sort(byAnchor.begin(), byAnchor.end(), [&](int a, int b) {
            return earlier(rows.at(earliestItem(albums.at(a), rows)),
                           rows.at(earliestItem(albums.at(b), rows)));
        });
        for (const int i : byAnchor) {
            Gathered& album = albums[i];
            const auto last = album.items.find(album.shape.count - 1);
            if (!album.shape.hasCaption || last == album.items.end()) {
                continue;
            }
            const Row& lastRow = rows.at(last->second);
            int best = -1;
            for (int at = 0; at < rows.size(); ++at) {
                const Row& row = rows.at(at);
                const qint64 apart = row.timeMs - lastRow.timeMs;
                if (row.file || !row.plain || row.author != album.author || taken.contains(at)
                    || apart < 0 || apart > captionWindowMs) {
                    continue;
                }
                if (best < 0 || earlier(row, rows.at(best))) {
                    best = at;
                }
            }
            if (best >= 0) {
                album.caption = best;
                taken.insert(best);
            }
        }
    }

    Assembly result;
    QSet<qint64> hidden;
    for (const Gathered& album : albums) {
        Grid grid;
        qint64 quietAt = -1;
        const auto noteMoved = [&](int at) {
            const qint64 moved = rows.at(at).movedMs;
            if (moved >= 0 && nowMs - moved < quietMs) {
                quietAt = std::max(quietAt, moved + quietMs);
            }
        };
        for (const auto& held : album.items) {
            noteMoved(held.second);
        }
        for (const int at : album.copies) {
            noteMoved(at);
            hidden.insert(rows.at(at).n);
            grid.copies.append(rows.at(at).n);
        }
        const bool moving = quietAt >= 0;
        const bool whole = static_cast<int>(album.items.size()) == album.shape.count;
        grid.shape = album.shape;
        grid.author = album.author;
        for (int index = 0; index < album.shape.count; ++index) {
            const auto held = album.items.find(index);
            const qint64 row = held == album.items.end() ? -1 : rows.at(held->second).n;
            grid.items.append(row);
            if (row >= 0 || (moving && !whole)) {
                grid.cells.append(row);
            }
        }
        if (moving && !whole && (result.quietAtMs < 0 || quietAt < result.quietAtMs)) {
            result.quietAtMs = quietAt;
        }
        if (grid.cells.size() < minCount) {
            // One item left: a photo with its caption, as today.
            continue;
        }
        const int anchor = earliestItem(album, rows);
        grid.anchor = rows.at(anchor).n;
        grid.caption = album.caption >= 0 ? rows.at(album.caption).n : -1;
        for (const auto& held : album.items) {
            if (held.second != anchor) {
                hidden.insert(rows.at(held.second).n);
            }
        }
        if (grid.caption >= 0) {
            hidden.insert(grid.caption);
        }
        result.grids.append(grid);
    }
    std::sort(result.grids.begin(), result.grids.end(),
              [](const Grid& a, const Grid& b) { return a.anchor < b.anchor; });
    // Element by element: Qt 5.12, which the Windows build uses, has no range constructor.
    result.hidden.reserve(hidden.size());
    for (const qint64 row : hidden) {
        result.hidden.append(row);
    }
    std::sort(result.hidden.begin(), result.hidden.end());
    return result;
}

Progress progressOf(bool ours, int count, const QVector<ItemMove>& items)
{
    Progress progress;
    progress.count = count;
    bool moving = false;
    qint64 bytes = 0;
    qint64 moved = 0;
    for (const ItemMove& item : items) {
        if (!item.here) {
            continue;
        }
        bytes += qMax<qint64>(0, item.size);
        switch (item.status) {
        case ToxFile::FINISHED:
            ++progress.whole;
            moved += qMax<qint64>(0, item.size);
            break;
        case ToxFile::BROKEN:
        case ToxFile::CANCELED:
            ++progress.failed;
            break;
        case ToxFile::INITIALIZING:
            // Ours waits to go; theirs waits for Accept, which is no move.
            moving = moving || ours;
            break;
        case ToxFile::PAUSED:
        case ToxFile::TRANSMITTING:
            moving = true;
            moved += qBound<qint64>(0, item.moved, qMax<qint64>(0, item.size));
            break;
        }
    }
    if (moving) {
        progress.says = ours ? Progress::Says::Sending : Progress::Says::Received;
        progress.percent = bytes > 0 ? static_cast<int>(moved * 100 / bytes) : 0;
    } else if (ours && progress.failed > 0) {
        progress.says = Progress::Says::NotSent;
    }
    return progress;
}

EntryMarks mergedMarks(const QVector<EntryMarks>& marks)
{
    EntryMarks merged;
    for (const EntryMarks& one : marks) {
        for (const Reaction& reaction : one.reactions) {
            auto same = std::find_if(merged.reactions.begin(), merged.reactions.end(),
                                     [&reaction](const Reaction& kept) {
                                         return kept.emoji == reaction.emoji;
                                     });
            if (same == merged.reactions.end()) {
                Reaction added;
                added.emoji = reaction.emoji;
                merged.reactions.append(added);
                same = merged.reactions.end() - 1;
            }
            for (const QString& actor : reaction.actors) {
                if (!same->actors.contains(actor)) {
                    same->actors.append(actor);
                }
            }
        }
    }
    return merged;
}

EntryStatus mergedStatus(const QVector<EntryStatus>& statuses)
{
    if (statuses.contains(EntryStatus::Failed)) {
        return EntryStatus::Failed;
    }
    // None < Transit < Sending < Sent < Delivered < Seen: the least of the marks of ours.
    EntryStatus least = EntryStatus::None;
    for (const EntryStatus status : statuses) {
        if (status == EntryStatus::None) {
            continue;
        }
        if (least == EntryStatus::None || static_cast<int>(status) < static_cast<int>(least)) {
            least = status;
        }
    }
    return least;
}

// ---- alerts (section 5.5) ----

constexpr qint64 AlertGate::forgetMs;

void AlertGate::forget(qint64 nowMs)
{
    for (auto it = albums.begin(); it != albums.end();) {
        if (nowMs - it->lastMs > forgetMs) {
            it = albums.erase(it);
        } else {
            ++it;
        }
    }
}

AlertGate::Verdict AlertGate::albumVerdict(const Seen& seen, bool alerts)
{
    Verdict verdict;
    verdict.alerts = alerts;
    verdict.album = true;
    verdict.count = seen.shape.count;
    verdict.videos = seen.shape.videos;
    return verdict;
}

AlertGate::Verdict AlertGate::file(const QString& chat, const QString& author,
                                   const QByteArray& id, qint64 nowMs)
{
    forget(nowMs);
    Tag tag;
    if (!readTag(id, Where::File, &tag)) {
        return Verdict();
    }
    const QString key = chat + QLatin1Char('|') + author + QLatin1Char('|')
                        + QString::fromLatin1(tag.albumId.toHex());
    auto found = albums.find(key);
    if (found == albums.end()) {
        Seen seen;
        seen.chat = chat;
        seen.author = author;
        seen.shape = tag;
        seen.alerted = id;
        found = albums.insert(key, seen);
    } else if (!found->shape.sameShape(tag)) {
        // An item that says otherwise is shown on its own (section 2.6), and alerts as a file.
        return Verdict();
    }
    found->lastMs = nowMs;
    if (tag.index == tag.count - 1 && found->lastItemMs < 0) {
        found->lastItemMs = nowMs;
    }
    return albumVerdict(*found, found->alerted == id);
}

AlertGate::Verdict AlertGate::personText(const QString& chat, const QString& author,
                                         const QByteArray& wireId, const QString& words,
                                         qint64 nowMs)
{
    forget(nowMs);
    Tag tag;
    if (!readTag(wireId, Where::Text, &tag)) {
        return Verdict();
    }
    const QString key = chat + QLatin1Char('|') + author + QLatin1Char('|')
                        + QString::fromLatin1(tag.albumId.toHex());
    auto found = albums.find(key);
    if (found == albums.end()) {
        // The caption came first (section 0.2): it alerts for the album, its words after it.
        Seen seen;
        seen.chat = chat;
        seen.author = author;
        seen.shape = tag;
        seen.alerted = wireId;
        seen.captionTaken = true;
        found = albums.insert(key, seen);
    }
    found->lastMs = nowMs;
    found->captionTaken = true;
    Verdict verdict = albumVerdict(*found, found->alerted == wireId);
    verdict.caption = words;
    return verdict;
}

AlertGate::Verdict AlertGate::groupText(const QString& chat, const QString& author, bool plain,
                                        qint64 nowMs)
{
    forget(nowMs);
    if (!plain) {
        return Verdict();
    }
    auto taken = albums.end();
    for (auto it = albums.begin(); it != albums.end(); ++it) {
        const qint64 apart = nowMs - it->lastItemMs;
        if (it->chat != chat || it->author != author || !it->shape.hasCaption || it->captionTaken
            || it->lastItemMs < 0 || apart < 0 || apart > captionWindowMs) {
            continue;
        }
        // The album whose last item came last, if two wait for their captions at once.
        if (taken == albums.end() || it->lastItemMs > taken->lastItemMs) {
            taken = it;
        }
    }
    if (taken == albums.end()) {
        return Verdict();
    }
    taken->captionTaken = true;
    taken->lastMs = nowMs;
    return albumVerdict(*taken, false);
}

QVector<QRectF> platesOver(const QRect& cell, const QRectF& line, const QRectF& time)
{
    QVector<QRectF> over;
    const QRectF bounds(QPointF(0, 0), QSizeF(cell.size()));
    for (const QRectF& plate : {line, time}) {
        if (plate.isEmpty()) {
            continue;
        }
        const QRectF mine = plate.translated(-QPointF(cell.topLeft()));
        if (mine.intersects(bounds)) {
            over.append(mine);
        }
    }
    return over;
}

namespace {
bool underAPlate(const QVector<QRectF>& plates, const QRectF& box)
{
    return std::any_of(plates.cbegin(), plates.cend(),
                       [&box](const QRectF& plate) { return plate.intersects(box); });
}
} // namespace

QRectF markFrame(const QSizeF& mark, const QSizeF& cell, const QVector<QRectF>& plates, qreal gap)
{
    QRectF frame(QPointF((cell.width() - mark.width()) / 2, (cell.height() - mark.height()) / 2),
                 mark);
    if (!underAPlate(plates, frame)) {
        return frame;
    }
    // The plates of the bottom corners stand side by side: above the higher of those under it.
    qreal top = cell.height();
    for (const QRectF& plate : plates) {
        if (plate.left() < frame.right() && plate.right() > frame.left()) {
            top = qMin(top, plate.top());
        }
    }
    const qreal free = top - 2 * gap;
    if (free < mark.height()) {
        return {};
    }
    frame.moveTop(gap + (free - mark.height()) / 2);
    return frame;
}

qreal markSide(const QSizeF& cell, const QRectF& length, const QVector<QRectF>& plates,
               const PlateSizes& sizes)
{
    QVector<qreal> inside;
    for (const qreal side : {sizes.control, sizes.controlSmall}) {
        if (side <= qMin(cell.width(), cell.height()) - 2 * sizes.margin) {
            inside.append(side);
        }
    }
    inside.append(sizes.badge);
    qreal clearOfThePlates = 0;
    for (const qreal side : inside) {
        const QRectF mark = markFrame(QSizeF(side, side), cell, plates, sizes.gap);
        if (mark.isEmpty()) {
            continue;
        }
        if (clearOfThePlates <= 0) {
            clearOfThePlates = side;
        }
        const QRectF around = mark.adjusted(-sizes.gap, -sizes.gap, sizes.gap, sizes.gap);
        if (length.isEmpty() || !around.intersects(length)) {
            return side;
        }
    }
    return clearOfThePlates > 0 ? clearOfThePlates : inside.first();
}

QVector<PlacedMarks> placeMarks(const QVector<QRect>& cells, const QRectF& line, const QRectF& time,
                                const QVector<CellMarks>& marks, const PlateSizes& sizes)
{
    const int count = static_cast<int>(qMin(cells.size(), marks.size()));
    QVector<QVector<QRectF>> plates;
    plates.reserve(count);
    // The play mark of a row, the cells of the same top and height: the largest all leave room for.
    std::map<std::pair<int, int>, qreal> rows;
    for (int i = 0; i < count; ++i) {
        plates.append(platesOver(cells.at(i), line, time));
        const CellMarks& has = marks.at(i);
        if (has.play && has.state.isEmpty()) {
            const QRectF length = !has.length.isEmpty() && !underAPlate(plates.last(), has.length)
                                      ? has.length
                                      : QRectF();
            const qreal side = markSide(QSizeF(cells.at(i).size()), length, plates.last(), sizes);
            const std::pair<int, int> row(cells.at(i).top(), cells.at(i).height());
            const auto found = rows.find(row);
            rows[row] = found == rows.end() ? side : qMin(found->second, side);
        }
    }
    QVector<PlacedMarks> placed(count);
    for (int i = 0; i < count; ++i) {
        const CellMarks& has = marks.at(i);
        const QSizeF cell(cells.at(i).size());
        PlacedMarks& at = placed[i];
        if (!has.state.isEmpty()) {
            at.mark = markFrame(has.state, cell, plates.at(i), sizes.gap);
            at.markHidden = at.mark.isEmpty();
        } else if (has.play) {
            at.playSide = rows.at(std::make_pair(cells.at(i).top(), cells.at(i).height()));
            at.mark = markFrame(QSizeF(at.playSide, at.playSide), cell, plates.at(i), sizes.gap);
            at.markHidden = at.mark.isEmpty();
        }
        at.lengthShown = !has.length.isEmpty() && !underAPlate(plates.at(i), has.length)
                         && (at.mark.isEmpty() || !at.mark.intersects(has.length));
        at.barShown = !has.bar.isEmpty() && !underAPlate(plates.at(i), has.bar);
    }
    return placed;
}

} // namespace Album
} // namespace Air
