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
#include "src/chatlog/content/text.h"
#include "src/chatlog/textformatter.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airmessagelinks.h"
#include "src/model/air/airtextformat.h"
#include "src/model/air/airpreferences.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imageviewerwidget.h"

#include <QAbstractTextDocumentLayout>
#include <QDir>
#include <QEvent>
#include <QFileDialog>
#include <QFileInfo>
#include <QFontMetricsF>
#include <QGuiApplication>
#include <QMouseEvent>
#include <QPainter>
#include <QPointer>
#include <QStandardPaths>
#include <QTextBlock>
#include <QTextCursor>
#include <QTextDocument>
#include <QTextLayout>
#include <QtMath>

#include <tuple>

using AirTokens::Color;
using AirTokens::TextRole;
namespace Space = AirTokens::Space;
namespace Size = AirTokens::Size;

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

namespace AlbumParts {

/**
 * KHANDAQ (01.12.2026, #102): the caption of an album in the ink of its bubble, each paragraph from
 * the side its own direction starts from, as in a text of the log. KHANDAQ (X-6,
 * docs/TEXT-FORMATTING.md section 2): formatted as a text is, with its links, which a click opens;
 * any other click goes to the grid under it.
 */
class Caption : public QWidget
{
public:
    explicit Caption(QWidget* parent)
        : QWidget(parent)
        , document(new QTextDocument(this))
    {
        setObjectName(QStringLiteral("albumCaption"));
        setMouseTracking(true);
        document->setUndoRedoEnabled(false);
        document->setDocumentMargin(0);
    }
    ~Caption() override;

    void setWords(const QString& shown)
    {
        if (text == shown) {
            return;
        }
        text = shown;
        fill();
    }

    const QString& words() const
    {
        return text;
    }

    /** The inks of its bubble and the choice of Settings > Chats > Text formatting. */
    void setLook(const AirBubble::Inks& inks_, Air::TextFormat::Mode mode_)
    {
        inks = inks_;
        const bool modeChanged = mode != mode_;
        mode = mode_;
        document->setDefaultFont(air().font(TextRole::Body));
        // The colours of the rules are those of the theme now: a new theme draws them anew.
        if (modeChanged || Text::bubbleRulesOf(inks) != drawnRules) {
            fill();
        }
        update();
    }

    /** The link under `at`, in its coordinates; empty for none. */
    QString linkAt(const QPoint& at) const
    {
        fit(width());
        return document->documentLayout()->anchorAt(at);
    }

    /** How tall the words are in a room that wide. */
    int heightIn(int room) const
    {
        fit(room);
        return qCeil(document->size().height());
    }

    /** Their last line in a room that wide. */
    ChatLineContent::Measure measureIn(int room) const
    {
        fit(room);
        ChatLineContent::Measure measure;
        measure.width = qMin<qreal>(room, qCeil(document->idealWidth()));
        const QTextBlock last = document->lastBlock();
        const QTextLayout* const lines = last.layout();
        if (lines && lines->lineCount() > 0) {
            measure.lastLine = qCeil(lines->lineAt(lines->lineCount() - 1).naturalTextWidth());
        }
        measure.runsWithInterface = last.textDirection() == QGuiApplication::layoutDirection();
        return measure;
    }

    /** The baseline of their last line, under the top of the words. */
    qreal lastBaseline() const
    {
        // Laid out to its end, which the document does in steps.
        std::ignore = heightIn(width());
        const QTextLayout* const lines = document->lastBlock().layout();
        if (!lines || lines->lineCount() == 0) {
            return -1.0;
        }
        const QTextLine line = lines->lineAt(lines->lineCount() - 1);
        return lines->position().y() + line.y() + line.ascent();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        fit(width());
        QPainter painter(this);
        QAbstractTextDocumentLayout::PaintContext context;
        context.palette.setColor(QPalette::Text, air().color(inks.ink));
        document->documentLayout()->draw(&painter, context);
    }

    void mouseMoveEvent(QMouseEvent* event) override
    {
        if (linkAt(event->pos()).isEmpty()) {
            unsetCursor();
            event->ignore();
            return;
        }
        setCursor(Qt::PointingHandCursor);
    }

    void mousePressEvent(QMouseEvent* event) override
    {
        pressed = event->button() == Qt::LeftButton ? linkAt(event->pos()) : QString();
        if (pressed.isEmpty()) {
            event->ignore();
        }
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        const QString link = linkAt(event->pos());
        const bool open = !pressed.isEmpty() && link == pressed;
        pressed.clear();
        if (!open) {
            event->ignore();
            return;
        }
        Text::openLink(link, window());
    }

    void leaveEvent(QEvent* event) override
    {
        unsetCursor();
        QWidget::leaveEvent(event);
    }

    void changeEvent(QEvent* event) override
    {
        QWidget::changeEvent(event);
        if (event->type() == QEvent::LayoutDirectionChange) {
            fill();
        }
    }

private:
    void fill()
    {
        // KHANDAQ (X-6): the words as a text of the log draws them (ChatMessage::createBody): the
        // links the bubble draws, never marks, whole under Hide the marks; no pictures of emoji,
        // which a caption never had.
        QVector<Air::TextFormat::Range> ranges;
        QVector<TextFormatter::Anchor> anchors;
        for (const Air::MessageLink& link : Air::bubbleLinks(text)) {
            ranges.append({link.start, static_cast<int>(link.address.size())});
            anchors.append({link.start, static_cast<int>(link.address.size()), link.target, false});
        }
        const Air::TextFormat::Shown shown = Air::TextFormat::shown(text, ranges, {}, mode);
        drawnRules = Text::bubbleRulesOf(inks);
        document->setDefaultStyleSheet(QStringLiteral("p { white-space: pre-wrap; } ") + drawnRules);
        document->setHtml(QStringLiteral("<p>") + TextFormatter::wordsHtml(shown, anchors, {})
                          + QStringLiteral("</p>"));
        Text::setCodeFaces(*document, air().color(inks.plate));
        if (QGuiApplication::layoutDirection() == Qt::RightToLeft) {
            for (QTextBlock block = document->begin(); block.isValid(); block = block.next()) {
                if (Text::runsAsInterface(block.text())) {
                    QTextBlockFormat format = block.blockFormat();
                    format.setLayoutDirection(Qt::RightToLeft);
                    QTextCursor(block).setBlockFormat(format);
                }
            }
        }
        update();
    }

    void fit(int room) const
    {
        if (qRound(document->textWidth()) != room) {
            document->setTextWidth(room);
        }
    }

    QTextDocument* const document;
    QString text;
    AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    Air::TextFormat::Mode mode = Air::TextFormat::Mode::Keep;
    /** The rules the words were drawn with: the colours of the theme then. */
    QString drawnRules;
    /** The link a press began on, opened when the release ends on it. */
    QString pressed;
};

Caption::~Caption() = default;

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2): the progress of the whole album over
 * the bottom of its grid, at the start edge, on the plate of what stands over a picture: its words
 * and, while ours goes, one bar of the share of its bytes that went. The cells under it take the
 * pointer.
 */
class Progress : public QWidget
{
public:
    explicit Progress(QWidget* parent)
        : QWidget(parent)
    {
        setAttribute(Qt::WA_TransparentForMouseEvents);
        setAttribute(Qt::WA_TranslucentBackground);
    }
    ~Progress() override;

    void setProgress(const QString& shown, int percent)
    {
        if (text == shown && share == percent) {
            return;
        }
        text = shown;
        share = percent;
        update();
    }

    const QString& words() const
    {
        return text;
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): where its plate stands, in its coordinates:
     * a plate over the cells (AirAlbumGrid::placeMarks); empty while it says nothing.
     */
    QRectF plate() const
    {
        if (text.isEmpty()) {
            return {};
        }
        QString shown;
        qreal across = 0;
        return plateOf(&shown, &across);
    }

protected:
    void paintEvent(QPaintEvent* event) override
    {
        std::ignore = event;
        if (text.isEmpty()) {
            return;
        }
        const QFont font = air().font(TextRole::Caption);
        const qreal line = air().lineHeight(TextRole::Caption);
        QString shown;
        qreal across = 0;
        const QRectF plate = plateOf(&shown, &across);
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::MediaShade));
        const qreal radius = qMin(plate.height() / 2, qreal(Space::s12));
        painter.drawRoundedRect(plate, radius, radius);
        painter.setFont(font);
        painter.setPen(air().color(Color::FixedWhite));
        const QRectF words(plate.left() + Space::s6, plate.top() + Space::s2, across, line);
        painter.drawText(words, Qt::AlignCenter | Qt::TextSingleLine, shown);
        if (share >= 0) {
            const QRectF track(words.left(), words.bottom() + Space::s2, across, 2);
            painter.setBrush(QColor(255, 255, 255, 0x55));
            painter.drawRoundedRect(track, 1, 1);
            QRectF done = track;
            done.setWidth(track.width() * qBound(0, share, 100) / 100.0);
            if (layoutDirection() == Qt::RightToLeft) {
                done.moveRight(track.right());
            }
            painter.setBrush(air().color(Color::FixedWhite));
            painter.drawRoundedRect(done, 1, 1);
        }
    }

private:
    /** The plate, with the words it shows and how wide they are. */
    QRectF plateOf(QString* shown, qreal* across) const
    {
        const QFont font = air().font(TextRole::Caption);
        const QFontMetricsF metrics(font);
        const qreal line = air().lineHeight(TextRole::Caption);
        const qreal bar = share >= 0 ? 2.0 + Space::s2 : 0.0;
        // At most three fifths of the grid: the time of the album may stand at its other corner.
        const qreal room = qMax(0.0, width() * 3.0 / 5.0 - 2 * Space::s6);
        *shown = metrics.elidedText(text, Qt::ElideRight, room);
        *across = qMin<qreal>(room, qCeil(metrics.horizontalAdvance(*shown)));
        QRectF plate(0, 0, *across + 2 * Space::s6, line + 2 * Space::s2 + bar);
        plate.moveBottom(height() - Space::s6);
        if (layoutDirection() == Qt::RightToLeft) {
            plate.moveRight(width() - Space::s6);
        } else {
            plate.moveLeft(Space::s6);
        }
        return plate;
    }

    QString text;
    /** The share of the bar, 0 to 100; -1 for no bar. */
    int share = -1;
};

Progress::~Progress() = default;

} // namespace AlbumParts

constexpr int AirAlbumGrid::gridWidth;

AirAlbumGrid::AirAlbumGrid(CoreFile& coreFile_, Settings& settings_, Style& style_,
                           IMessageBoxManager& messageBoxManager_, QWidget* parent)
    : QWidget(parent)
    , coreFile{coreFile_}
    , settings{settings_}
    , style{style_}
    , messageBoxManager{messageBoxManager_}
{
    // The grid lies on the ground of its bubble, as a file entry does.
    setAttribute(Qt::WA_TranslucentBackground, true);
    setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    words = new AlbumParts::Caption(this);
    words->hide();
    progress = new AlbumParts::Progress(this);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirAlbumGrid::restyle);
    restyle();
}

AirAlbumGrid::~AirAlbumGrid() = default;

void AirAlbumGrid::setAlbum(const QVector<Cell>& albumCells, const QString& caption)
{
    const int count = albumCells.size();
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
            entry->setPreviewOnly(cell.previewOnly);
            continue;
        }
        entry = new FileTransferWidget(this, coreFile, cell.file, settings, style,
                                       messageBoxManager);
        entry->setPreviewOnly(cell.previewOnly);
        entry->setBubbleInks(inks);
        entry->setConversation(group, personName, personOnline, network);
        connect(entry, &FileTransferWidget::heldFileAccepted, this,
                &AirAlbumGrid::heldFileAccepted);
        connect(entry, &FileTransferWidget::groupFileSendCancelled, this,
                &AirAlbumGrid::groupFileSendCancelled);
        connect(entry, &FileTransferWidget::groupFileSentAgain, this,
                &AirAlbumGrid::groupFileSentAgain);
        connect(entry, &FileTransferWidget::groupFileWanted, this,
                &AirAlbumGrid::groupFileWanted);
        FileTransferWidget* const opened = entry;
        connect(entry, &FileTransferWidget::cellOpened, this, [this, opened] {
            open(static_cast<int>(entries.indexOf(opened)));
        });
        // KHANDAQ (task 14, part 2): the last picture to come lays the grid out by the shapes.
        connect(entry, &FileTransferWidget::pictureShapeChanged, this, [this] {
            drawCells();
            place();
        });
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): a mark that came or went is placed again.
        connect(entry, &FileTransferWidget::cellMarksChanged, this, &AirAlbumGrid::placeMarks);
        entry->show();
    }
    // KHANDAQ (X-6): drawn again in a new choice of Text formatting (ChatWidget::refreshNamedParts).
    words->setLook(inks, static_cast<Air::TextFormat::Mode>(settings.getStylePreference()));
    words->setWords(caption);
    words->setVisible(!caption.isEmpty());
    tellProgress();
    drawCells();
    place();
}

void AirAlbumGrid::tellProgress()
{
    bool ours = false;
    QVector<Air::Album::ItemMove> items;
    for (const FileTransferWidget* const entry : entries) {
        Air::Album::ItemMove item;
        if (entry) {
            const ToxFile& file = entry->file();
            ours = ours || file.direction == ToxFile::SENDING;
            item.here = true;
            item.status = file.status;
            item.size = static_cast<qint64>(file.progress.getFileSize());
            item.moved = static_cast<qint64>(file.progress.getBytesSent());
        }
        items.append(item);
    }
    const Air::Album::Progress now =
        Air::Album::progressOf(ours, static_cast<int>(entries.size()), items);
    const QString whole = AirStrings::appNumber(now.whole);
    const QString count = AirStrings::appNumber(now.count);
    switch (now.says) {
    case Air::Album::Progress::Says::Nothing:
        progress->setProgress(QString(), -1);
        break;
    case Air::Album::Progress::Says::Sending:
        progress->setProgress(AirStrings::text(AirStrings::Text::AlbumSending)
                                  .arg(whole, count, AirStrings::appNumber(now.percent)),
                              now.percent);
        break;
    case Air::Album::Progress::Says::Received:
        progress->setProgress(AirStrings::text(AirStrings::Text::AlbumReceived).arg(whole, count),
                              -1);
        break;
    case Air::Album::Progress::Says::NotSent:
        progress->setProgress(AirStrings::text(AirStrings::Text::AlbumNotSent)
                                  .arg(AirStrings::appNumber(now.failed)),
                              -1);
        break;
    }
}

QString AirAlbumGrid::progressText() const
{
    return progress->words();
}

void AirAlbumGrid::setConversation(bool group_, const QString& personName_, bool personOnline_,
                                   Air::NetworkState network_)
{
    group = group_;
    personName = personName_;
    personOnline = personOnline_;
    network = network_;
    for (FileTransferWidget* const entry : entries) {
        if (entry) {
            entry->setConversation(group, personName, personOnline, network);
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

bool AirAlbumGrid::offersShow() const
{
    for (const FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::Show)) {
            return true;
        }
    }
    return false;
}

bool AirAlbumGrid::showAll()
{
    // Each one shown may redraw the grid: what is shown is read first.
    QVector<QPointer<FileTransferWidget>> waiting;
    for (FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::Show)) {
            waiting.append(entry);
        }
    }
    bool any = false;
    for (const QPointer<FileTransferWidget>& held : waiting) {
        if (FileTransferWidget* const entry = held.data()) {
            entry->perform(Air::FileAction::Show);
            any = true;
        }
    }
    return any;
}

bool AirAlbumGrid::offersCancel() const
{
    for (const FileTransferWidget* const entry : entries) {
        if (entry && entry->file().direction == ToxFile::SENDING
            && entry->offeredActions().contains(Air::FileAction::Cancel)) {
            return true;
        }
    }
    return false;
}

bool AirAlbumGrid::cancelAll()
{
    // Each one stopped may redraw the grid: what is stopped is read first.
    QVector<QPointer<FileTransferWidget>> going;
    for (FileTransferWidget* const entry : entries) {
        if (entry && entry->file().direction == ToxFile::SENDING
            && entry->offeredActions().contains(Air::FileAction::Cancel)) {
            going.append(entry);
        }
    }
    bool any = false;
    for (const QPointer<FileTransferWidget>& sent : going) {
        if (FileTransferWidget* const entry = sent.data()) {
            entry->perform(Air::FileAction::Cancel);
            any = true;
        }
    }
    return any;
}

bool AirAlbumGrid::offersSendAgain() const
{
    for (const FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::SendAgain)) {
            return true;
        }
    }
    return false;
}

bool AirAlbumGrid::sendAgainAll()
{
    // Each one sent may redraw the grid: what is sent is read first.
    QVector<QPointer<FileTransferWidget>> failed;
    for (FileTransferWidget* const entry : entries) {
        if (entry && entry->offeredActions().contains(Air::FileAction::SendAgain)) {
            failed.append(entry);
        }
    }
    bool any = false;
    for (const QPointer<FileTransferWidget>& held : failed) {
        if (FileTransferWidget* const entry = held.data()) {
            entry->perform(Air::FileAction::SendAgain);
            any = true;
        }
    }
    return any;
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
    return words->words();
}

QString AirAlbumGrid::linkAt(const QPoint& at) const
{
    if (words == nullptr || words->isHidden() || !words->geometry().contains(at)) {
        return QString();
    }
    return words->linkAt(words->mapFrom(this, at));
}

int AirAlbumGrid::cellAt(const QPoint& at) const
{
    for (int cell = 0; cell < cells.size(); ++cell) {
        if (cellRect(cell).contains(at)) {
            return cell;
        }
    }
    return -1;
}

bool AirAlbumGrid::hasHeightForWidth() const
{
    return true;
}

int AirAlbumGrid::heightForWidth(int width) const
{
    const int drawn = drawnWidth(width);
    int height = 0;
    layOut(drawn, false, &height);
    if (words->isHidden()) {
        return height;
    }
    return height + Space::s6 + words->heightIn(qMax(0, drawn - 2 * Space::s12));
}

QSize AirAlbumGrid::sizeHint() const
{
    return QSize(gridWidth, heightForWidth(gridWidth));
}

int AirAlbumGrid::drawnWidth(int entryWidth)
{
    return qBound(1, entryWidth, gridWidth);
}

ChatLineContent::Measure AirAlbumGrid::measureWithin(int most) const
{
    const int drawn = drawnWidth(most);
    ChatLineContent::Measure measure;
    if (!words->isHidden()) {
        measure = words->measureIn(qMax(0, drawn - 2 * Space::s12));
    }
    measure.width = drawn;
    return measure;
}

ChatLineContent::Picture AirAlbumGrid::picture() const
{
    ChatLineContent::Picture grid;
    grid.height = cellsHeight;
    grid.alone = words->isHidden();
    return grid;
}

void AirAlbumGrid::setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners)
{
    if (!outline.isEmpty() && outlineBox == box && outlineCorners == corners) {
        return;
    }
    outlineBox = box;
    outlineCorners = corners;
    outline = AirBubble::pathOf(box, corners);
    cutCells();
}

qreal AirAlbumGrid::lastBaseline() const
{
    const qreal baseline = words->isHidden() ? -1.0 : words->lastBaseline();
    return baseline < 0 ? -1.0 : words->y() + baseline;
}

void AirAlbumGrid::setBubbleInks(const AirBubble::Inks& inks_)
{
    if (inks.fill == inks_.fill) {
        return;
    }
    inks = inks_;
    for (FileTransferWidget* const entry : entries) {
        if (entry) {
            entry->setBubbleInks(inks);
        }
    }
    cutCells();
    restyle();
}

void AirAlbumGrid::paintEvent(QPaintEvent* event)
{
    std::ignore = event;
    if (!entries.contains(nullptr)) {
        return;
    }
    // An item that has not come yet is an empty cell of the same size, on the plate of the bubble.
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    if (!outline.isEmpty()) {
        painter.setClipPath(outline);
    }
    for (int i = 0; i < entries.size(); ++i) {
        if (!entries.at(i)) {
            painter.fillRect(cellRect(i), air().color(inks.plate));
        }
    }
}

void AirAlbumGrid::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    drawCells();
    place();
}

void AirAlbumGrid::changeEvent(QEvent* event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::LayoutDirectionChange && !cells.isEmpty()) {
        drawCells();
        place();
    }
}

void AirAlbumGrid::drawCells()
{
    // In Arabic the grid is mirrored: x becomes 600 - x - w.
    cells = layOut(drawnWidth(width()), layoutDirection() == Qt::RightToLeft, &cellsHeight);
}

QVector<int> AirAlbumGrid::cellShapes() const
{
    QVector<int> shapes;
    shapes.reserve(entries.size());
    for (const FileTransferWidget* const entry : entries) {
        const QSize shape = entry ? entry->pictureShape() : QSize();
        const int q = Air::Album::shapeOf(shape.width(), shape.height());
        if (q <= 0) {
            // A cell without its picture yet: the grid of the number of items (section 4.3).
            return {};
        }
        shapes.append(q);
    }
    return shapes;
}

QVector<QRect> AirAlbumGrid::layOut(int width, bool mirrored, int* height) const
{
    const QVector<int> shapes = cellShapes();
    if (!shapes.isEmpty()) {
        const QVector<QRect> shaped =
            Air::Album::drawnShapedCells(shapes, width, mirrored, height);
        // A cell for every entry, or the grid of the number of items.
        if (shaped.size() == entries.size()) {
            return shaped;
        }
    }
    return Air::Album::drawnCells(static_cast<int>(entries.size()), width, mirrored, height);
}

QRect AirAlbumGrid::cellRect(int cell) const
{
    // At the start edge of the entry, as a single photo stands.
    const int start =
        layoutDirection() == Qt::RightToLeft ? qMax(0, width() - drawnWidth(width())) : 0;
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
    cutCells();
    const int drawn = drawnWidth(width());
    const int start = layoutDirection() == Qt::RightToLeft ? qMax(0, width() - drawn) : 0;
    const int room = qMax(0, drawn - 2 * Space::s12);
    words->setGeometry(start + Space::s12, cellsHeight + Space::s6, room, words->heightIn(room));
    progress->setGeometry(start, 0, drawn, cellsHeight);
    progress->raise();
    placeMarks();
    update();
    // KHANDAQ (task 14, 03.12.2026): the width follows the chat, which gives the grid the height
    // of that width (ChatLineContentProxy::setWidth); a change of what it holds asks for another.
    if (heightForWidth(width()) != height()) {
        updateGeometry();
        emit heightChanged();
    }
}

void AirAlbumGrid::cutCells()
{
    const QRectF box = outline.isEmpty() ? QRectF(rect()) : outlineBox;
    for (int i = 0; i < entries.size(); ++i) {
        if (FileTransferWidget* const entry = entries.at(i)) {
            entry->setCellOutline(box.translated(-entry->pos()), outlineCorners);
        }
    }
    update();
}

QRectF AirAlbumGrid::linePlate() const
{
    const QRectF plate = progress->plate();
    return plate.isEmpty() ? QRectF() : plate.translated(progress->pos());
}

QRectF AirAlbumGrid::timePlate() const
{
    return metaPlate;
}

void AirAlbumGrid::setMetaPlate(const QRectF& plate)
{
    const QRectF over = plate.intersects(QRectF(rect())) ? plate : QRectF();
    if (over == metaPlate) {
        return;
    }
    metaPlate = over;
    placeMarks();
}

void AirAlbumGrid::placeMarks()
{
    QVector<QRect> placed;
    QVector<Air::Album::CellMarks> marks;
    QVector<FileTransferWidget*> shown;
    for (int i = 0; i < entries.size() && i < cells.size(); ++i) {
        if (FileTransferWidget* const entry = entries.at(i)) {
            placed.append(cellRect(i));
            marks.append(entry->cellMarks());
            shown.append(entry);
        }
    }
    Air::Album::PlateSizes sizes;
    sizes.control = Size::control;
    sizes.controlSmall = Size::controlSmall;
    sizes.badge = Size::badge;
    sizes.margin = Space::s8;
    sizes.gap = Space::s2;
    const QVector<Air::Album::PlacedMarks> at =
        Air::Album::placeMarks(placed, linePlate(), metaPlate, marks, sizes);
    for (int i = 0; i < at.size(); ++i) {
        shown.at(i)->setCellMarks(at.at(i));
    }
}

void AirAlbumGrid::restyle()
{
    words->setLook(inks, static_cast<Air::TextFormat::Mode>(settings.getStylePreference()));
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
    auto* const viewer = new ImageViewerWidget(paths, at, caption());
    // KHANDAQ (inbox #137, 04.12.2026): an item that is a preview says so under its picture.
    for (const FileTransferWidget* const entry : entries) {
        const int index = entry && entry->isPreviewOnly()
                              ? static_cast<int>(paths.indexOf(entry->file().filePath))
                              : -1;
        if (index >= 0) {
            viewer->setNote(index, AirStrings::text(AirStrings::Text::HistoryPreviewOnly));
        }
    }
    viewer->show();
}
