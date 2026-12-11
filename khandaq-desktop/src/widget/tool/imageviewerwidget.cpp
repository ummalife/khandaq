/*
    KHANDAQ (Figma): fullscreen in-app image viewer. See header.
*/

#include "imageviewerwidget.h"

#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"

#include <QApplication>
#include <QDebug>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QGuiApplication>
#include <QImageReader>
#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>
#include <QPushButton>
#include <QStandardPaths>
#include <QUrl>
#include <QVBoxLayout>
#include <QWheelEvent>
#include <QtConcurrent/QtConcurrentRun>

#include <tuple>

namespace {
/** KHANDAQ (30.11.2026): the words over and under an album's item: white on the black ground. */
QLabel* albumLine(QWidget* parent)
{
    auto* const line = new QLabel(parent);
    line->setTextFormat(Qt::PlainText);
    line->setWordWrap(true);
    line->setAlignment(Qt::AlignCenter);
    line->setStyleSheet(QStringLiteral("color: white; background: transparent; padding: 12px;"));
    line->hide();
    return line;
}

/**
 * KHANDAQ (task 14, 03.12.2026): what stands over the first picture of a video in the viewer of an
 * album, as over its cell: the mark of a video in the middle and its length at the top start
 * corner. It takes no click: a click on the middle plays the video, as before.
 */
class VideoMarks final : public QWidget
{
public:
    explicit VideoMarks(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("videoMarks"));
        setAttribute(Qt::WA_TransparentForMouseEvents, true);
        hide();
    }

    void setLength(const QString& words)
    {
        said = words;
        update();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        AirPaint::playMark(painter, QRectF(rect()));
        if (!said.isEmpty()) {
            AirPaint::mediaLength(painter, QRectF(rect()), said, layoutDirection());
        }
    }

private:
    QString said;
};
} // namespace

ImageViewerWidget::ImageViewerWidget(const QString& imagePath, QWidget* parent)
    : QDialog(parent)
    , imageLabel(nullptr)
    , scale(1.0)
{
    setWindowFlags(Qt::Window | Qt::FramelessWindowHint);
    setAttribute(Qt::WA_DeleteOnClose);
    setStyleSheet("QDialog { background: black; }");

    // KHANDAQ (audit 2026-08-20): probe the header before decoding, the same guard pixmapFromFile()
    // applies in src/widget/imagepreviewwidget.cpp. Without it this viewer was the way AROUND that
    // guard: a 100 KB PNG declaring 22000x22000 makes the chat-bubble thumbnail come out blank —
    // because the preview path rejected it — so the file merely looks broken, which is exactly what
    // invites the click that opens it here at full size. Qt5 has no per-reader allocation limit, so
    // the decode is an out-of-memory or a long freeze, chosen by whoever sent the file.
    {
        QImageReader probe(imagePath);
        const QSize dims = probe.size();
        static const qint64 kMaxPixels = 64LL * 1000 * 1000; // ~64 megapixels
        static const int kMaxSide = 16384;
        const bool implausible = dims.isValid()
            && (static_cast<qint64>(dims.width()) * static_cast<qint64>(dims.height()) > kMaxPixels
                || dims.width() > kMaxSide || dims.height() > kMaxSide);
        if (!implausible) {
            // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 3): upright by its orientation tag, as the bubble draws it.
            probe.setAutoTransform(true);
            original = QPixmap::fromImage(probe.read());
        }
        // Left null otherwise: applyZoom() below already handles an empty pixmap, so the viewer
        // opens empty rather than taking the process down.
    }

    imageLabel = new QLabel(this);
    imageLabel->setAlignment(Qt::AlignCenter);
    imageLabel->setStyleSheet("background: transparent;");

    QVBoxLayout* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(imageLabel);

    showFullScreen();
    applyZoom();
    opened.start();
}

ImageViewerWidget::ImageViewerWidget(const QStringList& paths, int current_, const QString& caption,
                                     QWidget* parent)
    : QDialog(parent)
    , imageLabel(nullptr)
    , scale(1.0)
    , items(paths)
    , current(qBound(0, current_, qMax(0, paths.size() - 1)))
{
    setWindowFlags(Qt::Window | Qt::FramelessWindowHint);
    setAttribute(Qt::WA_DeleteOnClose);
    setStyleSheet("QDialog { background: black; }");

    counter = albumLine(this);
    imageLabel = new QLabel(this);
    imageLabel->setAlignment(Qt::AlignCenter);
    imageLabel->setStyleSheet("background: transparent;");
    words = albumLine(this);
    albumCaption = caption;
    words->setText(caption);
    words->setVisible(!caption.trimmed().isEmpty());

    QVBoxLayout* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(counter);
    layout->addWidget(imageLabel, 1);
    layout->addWidget(words);
    marks = new VideoMarks(imageLabel);
    imageLabel->installEventFilter(this);

    // KHANDAQ (task 14, 03.12.2026): Save of the item shown, at the top end corner.
    save = new QPushButton(AirStrings::text(AirStrings::Text::AlbumSaveItem), this);
    save->setAccessibleName(save->text());
    save->setCursor(Qt::PointingHandCursor);
    save->setStyleSheet(QStringLiteral(
        "QPushButton { color: white; background: transparent; border: none; padding: 12px; }"));
    save->adjustSize();
    connect(save, &QPushButton::clicked, this, &ImageViewerWidget::saveShown);

    showFullScreen();
    showItem(current);
    placeSave();
    opened.start();
}

QString ImageViewerWidget::shownPath() const
{
    return current >= 0 && current < items.size() ? items.at(current) : QString();
}

QString ImageViewerWidget::shownVideoLength() const
{
    return videoLength;
}

void ImageViewerWidget::setNote(int index, const QString& note)
{
    if (note.isEmpty()) {
        notes.remove(index);
    } else {
        notes.insert(index, note);
    }
    if (!words) {
        // The viewer of one picture has no line under it until a note asks for one; the picture
        // keeps the room the line does not take.
        words = albumLine(this);
        if (auto* const column = qobject_cast<QBoxLayout*>(layout())) {
            column->setStretchFactor(imageLabel, 1);
            column->addWidget(words);
        }
    }
    showWords();
}

QString ImageViewerWidget::shownWords() const
{
    return words && !words->isHidden() ? words->text() : QString();
}

void ImageViewerWidget::showWords()
{
    if (!words) {
        return;
    }
    const QString note = notes.value(current);
    QStringList lines;
    if (!albumCaption.trimmed().isEmpty()) {
        lines.append(albumCaption);
    }
    if (!note.isEmpty()) {
        lines.append(note);
    }
    words->setText(lines.join(QLatin1Char('\n')));
    words->setVisible(!lines.isEmpty());
    setAccessibleDescription(note);
}

QFuture<bool> ImageViewerWidget::saveShownAs(const QString& target) const
{
    const QString path = shownPath();
    // On the threads of the files of the user, as Save all goes: a video may be large.
    return QtConcurrent::run(&Air::fileReads(), [path, target] {
        if (path.isEmpty() || target.isEmpty()
            || (QFileInfo::exists(target) && !QFile::remove(target))) {
            return false;
        }
        const bool copied = QFile::copy(path, target);
        if (!copied) {
            qWarning() << "The viewer of an album could not save the item shown";
        }
        return copied;
    });
}

void ImageViewerWidget::saveShown()
{
    const QString path = shownPath();
    if (path.isEmpty()) {
        return;
    }
    const QString downloads = QStandardPaths::writableLocation(QStandardPaths::DownloadLocation);
    const QDir start(downloads.isEmpty() ? QDir::homePath() : downloads);
    const QString target =
        QFileDialog::getSaveFileName(this, AirStrings::text(AirStrings::Text::AlbumSaveItem),
                                     start.filePath(QFileInfo(path).fileName()));
    if (!target.isEmpty()) {
        std::ignore = saveShownAs(target);
    }
}

void ImageViewerWidget::placeSave()
{
    if (!save) {
        return;
    }
    const int x = layoutDirection() == Qt::RightToLeft ? 0 : width() - save->width();
    save->move(qMax(0, x), 0);
    save->raise();
}

void ImageViewerWidget::showItem(int index)
{
    if (index < 0 || index >= items.size()) {
        return;
    }
    current = index;
    scale = 1.0;
    original = QPixmap();
    videoLength.clear();
    const QString path = items.at(index);
    if (isVideo()) {
        // Its first picture, at most as large as the screen; a click on it plays it.
        const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, size());
        original = QPixmap::fromImage(first.image);
        // KHANDAQ (task 14, 03.12.2026): its length, in the words its cell says it in.
        const qint64 lengthMs = Air::videoLengthMs(path);
        videoLength = lengthMs > 0 ? AirStrings::durationText(lengthMs / 1000) : QString();
    } else {
        // The guard of the viewer of one picture: a header that claims too large a size is not
        // decoded.
        QImageReader probe(path);
        const QSize dims = probe.size();
        const bool implausible =
            dims.isValid()
            && (static_cast<qint64>(dims.width()) * dims.height() > 64LL * 1000 * 1000
                || dims.width() > 16384 || dims.height() > 16384);
        if (!implausible) {
            // KHANDAQ (MED-25): upright by its orientation tag, as the bubble draws it.
            probe.setAutoTransform(true);
            original = QPixmap::fromImage(probe.read());
        }
    }
    if (counter) {
        counter->setText(AirStrings::text(AirStrings::Text::AlbumViewerCount)
                             .arg(AirStrings::appNumber(index + 1),
                                  AirStrings::appNumber(items.size())));
        counter->setVisible(items.size() > 1);
    }
    if (marks) {
        static_cast<VideoMarks*>(marks)->setLength(videoLength);
    }
    showWords();
    imageLabel->clear();
    shownSize = QSize();
    applyZoom();
    placeMarks();
}

void ImageViewerWidget::page(int step)
{
    showItem(qBound(0, current + step, items.size() - 1));
}

bool ImageViewerWidget::isVideo() const
{
    return current >= 0 && current < items.size()
           && Air::fileKindOf(QFileInfo(items.at(current)).fileName()) == Air::FileKind::Video;
}

bool ImageViewerWidget::isImagePath(const QString& path)
{
    static const QStringList exts = {"png", "jpg", "jpeg", "gif", "bmp", "webp", "heic", "heif"};
    return exts.contains(QFileInfo(path).suffix().toLower());
}

void ImageViewerWidget::applyZoom()
{
    if (original.isNull()) {
        return;
    }
    const QSize target(static_cast<int>(width() * scale), static_cast<int>(height() * scale));
    const QPixmap scaled = original.scaled(target, Qt::KeepAspectRatio, Qt::SmoothTransformation);
    shownSize = scaled.size() / scaled.devicePixelRatio();
    imageLabel->setPixmap(scaled);
    placeMarks();
}

void ImageViewerWidget::placeMarks()
{
    if (!marks) {
        return;
    }
    if (!isVideo() || original.isNull() || shownSize.isEmpty()) {
        marks->hide();
        return;
    }
    // The label shows its picture in its middle, cut to the label when zoomed past it.
    QRect picture(QPoint(0, 0), shownSize);
    picture.moveCenter(imageLabel->contentsRect().center());
    marks->setGeometry(picture.intersected(imageLabel->contentsRect()));
    marks->show();
    marks->raise();
}

bool ImageViewerWidget::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == imageLabel && event->type() == QEvent::Resize) {
        placeMarks();
    }
    return QDialog::eventFilter(watched, event);
}

void ImageViewerWidget::wheelEvent(QWheelEvent* event)
{
    const double step = event->angleDelta().y() > 0 ? 1.15 : (1.0 / 1.15);
    scale = qBound(0.2, scale * step, 6.0);
    applyZoom();
}

void ImageViewerWidget::mousePressEvent(QMouseEvent* event)
{
    if (opened.elapsed() < QApplication::doubleClickInterval()) {
        return;
    }
    // KHANDAQ (30.11.2026): in an album a click on either quarter pages, as the arrows do, and a
    // click on the middle of a video plays it; anywhere else the viewer closes, as before.
    if (items.size() > 1 || isVideo()) {
        const int quarter = width() / 4;
        const int x = event->pos().x();
        const bool mirrored = layoutDirection() == Qt::RightToLeft;
        const bool forward = mirrored ? x < quarter : x > width() - quarter;
        const bool back = mirrored ? x > width() - quarter : x < quarter;
        if (forward && current + 1 < items.size()) {
            page(1);
            return;
        }
        if (back && current > 0) {
            page(-1);
            return;
        }
        if (isVideo() && imageLabel->geometry().contains(event->pos())) {
            QDesktopServices::openUrl(QUrl::fromLocalFile(items.at(current)));
            return;
        }
    }
    close();
}

void ImageViewerWidget::keyPressEvent(QKeyEvent* event)
{
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    if (event->key() == Qt::Key_Escape) {
        close();
    } else if (save && event->matches(QKeySequence::Save)) {
        saveShown();
    } else if (!items.isEmpty() && event->key() == Qt::Key_Right) {
        page(rightToLeft ? -1 : 1);
    } else if (!items.isEmpty() && event->key() == Qt::Key_Left) {
        page(rightToLeft ? 1 : -1);
    } else {
        QDialog::keyPressEvent(event);
    }
}

void ImageViewerWidget::resizeEvent(QResizeEvent* event)
{
    QDialog::resizeEvent(event);
    applyZoom();
    placeSave();
}
