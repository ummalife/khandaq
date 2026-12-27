/*
    KHANDAQ (Figma): fullscreen in-app image viewer. See header.
*/

#include "imageviewerwidget.h"

#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideoplayback.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airvideocontrols.h"
#include "src/widget/air/airvideoplayer.h"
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
#include <QMenu>
#include <QMouseEvent>
#include <QPainter>
#include <QPushButton>
#include <QScreen>
#include <QStandardPaths>
#include <QTimer>
#include <QUrl>
#include <QVBoxLayout>
#include <QWheelEvent>
#include <QWindow>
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

/**
 * KHANDAQ (MED-04, 10.12.2026): where the pictures of a video that plays here are drawn, over the
 * label of the viewer and as large as it: each picture as large as fits, in the middle. It takes no
 * click: a click on the label plays and pauses the video.
 */
class VideoSurface final : public QWidget
{
public:
    explicit VideoSurface(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("videoSurface"));
        setAttribute(Qt::WA_TransparentForMouseEvents, true);
        hide();
    }

    void setPicture(const QImage& image)
    {
        picture = image;
        update();
    }

    QImage shownPicture() const
    {
        return picture;
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        if (picture.isNull()) {
            return;
        }
        QPainter painter(this);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        QRect fit(QPoint(0, 0), picture.size().scaled(size(), Qt::KeepAspectRatio));
        fit.moveCenter(rect().center());
        painter.drawImage(fit, picture);
    }

private:
    QImage picture;
};

/** KHANDAQ (MED-04): the controls of a video are at most this wide, in the middle of the screen. */
constexpr int controlsMostWidth = 720;

/** KHANDAQ (MED-04): what hands a file to the system's player; a test gives its own. */
std::function<bool(const QUrl&)>& systemOpener()
{
    static std::function<bool(const QUrl&)> opener;
    return opener;
}

/** The pixels of the largest picture the viewer draws: its screen, whole. */
QSize mostPixels(const QWidget* viewer)
{
    const QWindow* const window = viewer->windowHandle();
    const QScreen* const screen = window && window->screen() ? window->screen()
                                                              : QGuiApplication::primaryScreen();
    if (!screen) {
        return viewer->size();
    }
    return (screen->size() * screen->devicePixelRatio()).expandedTo(viewer->size());
}
} // namespace

ImageViewerWidget::ImageViewerWidget(const QString& imagePath, QWidget* parent)
    : QDialog(parent)
    , imageLabel(nullptr)
    , scale(1.0)
    , shows{imagePath}
{
    setWindowFlags(Qt::Window | Qt::FramelessWindowHint);
    setAttribute(Qt::WA_DeleteOnClose);
    setStyleSheet("QDialog { background: black; }");
    setObjectName(QStringLiteral("mediaViewer"));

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
    , shows(paths)
    , current(qBound(0, current_, qMax(0, paths.size() - 1)))
{
    setWindowFlags(Qt::Window | Qt::FramelessWindowHint);
    setAttribute(Qt::WA_DeleteOnClose);
    setStyleSheet("QDialog { background: black; }");
    setObjectName(QStringLiteral("mediaViewer"));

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
    // KHANDAQ (MED-04): the keys are the viewer's (Space plays and pauses a video); Save takes the
    // focus from Tab only, so Space never opens its file dialog by chance.
    save->setFocusPolicy(Qt::TabFocus);
    setFocusPolicy(Qt::StrongFocus);

    // KHANDAQ (MED-04, 10.12.2026): a video plays here, its pictures on the surface over the label
    // and its controls at the bottom; the pointer brings them back once they rest.
    surface = new VideoSurface(imageLabel);
    controls = new AirVideoControls(this);
    controls->hide();
    controlsRest = new QTimer(this);
    controlsRest->setSingleShot(true);
    controlsRest->setInterval(Air::VideoPlayback::controlsRestMs);
    connect(controlsRest, &QTimer::timeout, this, &ImageViewerWidget::restControls);
    connect(controls, &AirVideoControls::touched, this, &ImageViewerWidget::showControls);
    connect(controls, &AirVideoControls::moreRequested, this, &ImageViewerWidget::showVideoMenu);
    setMouseTracking(true);
    imageLabel->setMouseTracking(true);
    AirVideoPlayer& player = AirVideoPlayer::instance();
    connect(&player, &AirVideoPlayer::pictureChanged, this, [this] {
        const AirVideoPlayer& now = AirVideoPlayer::instance();
        if (videoPlays() && !now.picture().isNull()) {
            static_cast<VideoSurface*>(surface)->setPicture(now.picture());
        }
    });
    connect(&player, &AirVideoPlayer::changed, this, [this] {
        if (!videoPlays()) {
            return;
        }
        const AirVideoPlayer& now = AirVideoPlayer::instance();
        if (!videoStarted && (now.isPlaying() || now.isHeld())) {
            beginVideo();
        }
        // Paused or at its end, the controls stay.
        if (videoStarted && !now.isPlaying() && controls->isHidden()) {
            showControls();
        }
    });
    connect(&player, &AirVideoPlayer::failed, this, [this](const QString& path) {
        if (path != shownPath()) {
            return;
        }
        // Not a video this build plays after all: its first picture and the click of before.
        videoStarted = false;
        surface->hide();
        controls->hide();
        controls->follow(QString());
        applyZoom();
    });

    showFullScreen();
    showItem(current);
    placeSave();
    setFocus(Qt::OtherFocusReason);
    opened.start();
}

ImageViewerWidget::~ImageViewerWidget()
{
    // KHANDAQ (MED-04): the video it played stops with it.
    if (controls && !controls->path().isEmpty()
        && AirVideoPlayer::instance().path() == controls->path()) {
        AirVideoPlayer::instance().close();
    }
}

void ImageViewerWidget::closeShowing(const QString& path)
{
    if (path.isEmpty()) {
        return;
    }
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        auto* const viewer = qobject_cast<ImageViewerWidget*>(window);
        if (viewer && viewer->shows.contains(path)) {
            viewer->close();
        }
    }
}

bool ImageViewerWidget::playsHere(const QString& path)
{
    return AirVideoFrame::canRead() && !AirVideoFrame::firstPicture(path, QSize(64, 64)).image.isNull();
}

void ImageViewerWidget::setSystemOpener(const std::function<bool(const QUrl&)>& opener)
{
    systemOpener() = opener;
}

bool ImageViewerWidget::openInSystem(const QString& path)
{
    const QUrl url = QUrl::fromLocalFile(path);
    if (systemOpener()) {
        return systemOpener()(url);
    }
#ifdef KHANDAQ_SCREENSHOT_HOOK
    // The walks never hand a file to the system: its player would open on the screen of the
    // computer the walk runs on.
    qWarning() << "The viewer did not hand a video to the system's player";
    return false;
#else
    return QDesktopServices::openUrl(url);
#endif
}

AirVideoControls* ImageViewerWidget::videoControls() const
{
    return controls;
}

QImage ImageViewerWidget::videoPicture() const
{
    return surface && surface->isVisible() ? static_cast<VideoSurface*>(surface)->shownPicture()
                                           : QImage();
}

bool ImageViewerWidget::videoPlays() const
{
    return controls && isVideo() && !controls->path().isEmpty()
           && controls->path() == shownPath()
           && AirVideoPlayer::instance().path() == controls->path()
           && !AirVideoPlayer::instance().hasFailed();
}

bool ImageViewerWidget::videoShown() const
{
    return videoStarted && videoPlays();
}

void ImageViewerWidget::beginVideo()
{
    if (videoStarted || !videoPlays()) {
        return;
    }
    // From its first picture with the mark of a video to the player: its pictures on the surface,
    // its controls at the bottom.
    videoStarted = true;
    surface->setGeometry(imageLabel->rect());
    surface->show();
    surface->raise();
    imageLabel->clear();
    placeMarks();
    showControls();
}

void ImageViewerWidget::startVideo(bool playing)
{
    if (!controls) {
        return;
    }
    AirVideoPlayer& player = AirVideoPlayer::instance();
    const QString before = controls->path();
    if (!isVideo() || original.isNull()) {
        // A photo, or a video this build does not read: the player stops.
        if (!before.isEmpty() && player.path() == before) {
            player.close();
        }
        videoStarted = false;
        controls->follow(QString());
        controls->hide();
        controlsRest->stop();
        surface->hide();
        return;
    }
    const QString path = shownPath();
    controls->follow(path);
    videoStarted = false;
    surface->hide();
    controls->hide();
    controlsRest->stop();
    static_cast<VideoSurface*>(surface)->setPicture(original.toImage());
    // A video paged to stands as its first picture with the mark of a video, as a photo does,
    // until Play: the player opens it now, so it plays at once then.
    player.open(path, mostPixels(this), playing);
    if (playing) {
        beginVideo();
    }
}

void ImageViewerWidget::placeControls()
{
    if (!controls) {
        return;
    }
    const QRect area = imageLabel->geometry();
    const int width = qMin(area.width() - 2 * AirTokens::Space::s24, controlsMostWidth);
    const int height = controls->sizeHint().height();
    controls->setGeometry(area.center().x() - width / 2,
                          area.bottom() - AirTokens::Space::s24 - height, qMax(0, width), height);
    controls->raise();
}

void ImageViewerWidget::showControls()
{
    if (!videoShown()) {
        return;
    }
    placeControls();
    controls->show();
    controls->raise();
    controlsRest->start();
}

void ImageViewerWidget::restControls()
{
    if (!videoShown()) {
        return;
    }
    if (!AirVideoPlayer::instance().isPlaying() || controls->inUse()) {
        controlsRest->start();
        return;
    }
    controls->hide();
}

void ImageViewerWidget::showVideoMenu(const QPoint& at)
{
    if (!isVideo()) {
        return;
    }
    auto* const menu = new QMenu(this);
    menu->setObjectName(QStringLiteral("videoMenu"));
    menu->setAttribute(Qt::WA_DeleteOnClose);
    QAction* const elsewhere =
        menu->addAction(AirStrings::text(AirStrings::Text::VideoOpenElsewhere));
    elsewhere->setObjectName(QStringLiteral("videoOpenElsewhere"));
    connect(elsewhere, &QAction::triggered, this, &ImageViewerWidget::openElsewhere);
    menu->popup(at);
}

void ImageViewerWidget::openElsewhere()
{
    const QString path = shownPath();
    if (path.isEmpty()) {
        return;
    }
    // The person chose another player: this one stops, and the viewer gives the screen to it.
    if (AirVideoPlayer::instance().path() == path) {
        AirVideoPlayer::instance().pause();
    }
    if (openInSystem(path)) {
        close();
    }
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
    // KHANDAQ (MED-29): in the viewer of the gallery, the caption of the album of the item shown.
    QString caption = albumCaption;
    if (!galleryPlaces.isEmpty()) {
        caption = galleryPlaces.value(current).count > 0 && galleryCaption
                      ? galleryCaption(current)
                      : QString();
    }
    QStringList lines;
    if (!caption.trimmed().isEmpty()) {
        lines.append(caption);
    }
    if (!note.isEmpty()) {
        lines.append(note);
    }
    words->setText(lines.join(QLatin1Char('\n')));
    words->setVisible(!lines.isEmpty());
    setAccessibleDescription(note);
}

void ImageViewerWidget::showCount()
{
    if (!counter) {
        return;
    }
    if (galleryPlaces.isEmpty()) {
        counter->setText(AirStrings::text(AirStrings::Text::AlbumViewerCount)
                             .arg(AirStrings::appNumber(current + 1),
                                  AirStrings::appNumber(items.size())));
        counter->setVisible(items.size() > 1);
        return;
    }
    // KHANDAQ (MED-29): among the items of its album that are here; an item alone says nothing.
    const Place place = galleryPlaces.value(current);
    counter->setText(place.count > 0 ? AirStrings::text(AirStrings::Text::AlbumViewerCount)
                                           .arg(AirStrings::appNumber(place.number),
                                                AirStrings::appNumber(place.count))
                                     : QString());
    counter->setVisible(place.count > 0);
}

void ImageViewerWidget::setPlaces(const QVector<Place>& places,
                                  const std::function<QString(int index)>& captionOf)
{
    galleryPlaces = places;
    galleryCaption = captionOf;
    showCount();
    showWords();
}

QString ImageViewerWidget::shownCount() const
{
    return counter && !counter->isHidden() ? counter->text() : QString();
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
    const bool opening = firstShown;
    firstShown = false;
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
    showCount();
    if (marks) {
        static_cast<VideoMarks*>(marks)->setLength(videoLength);
    }
    showWords();
    imageLabel->clear();
    shownSize = QSize();
    applyZoom();
    placeMarks();
    // KHANDAQ (MED-04): a video plays here; the one the viewer opened on at once.
    startVideo(opening);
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
    // KHANDAQ (12.12.2026): only an image Qt reads here: a HEIC on Windows opened an empty viewer.
    const QString suffix = QFileInfo(path).suffix().toLower();
    return exts.contains(suffix)
           && QImageReader::supportedImageFormats().contains(suffix.toLatin1());
}

void ImageViewerWidget::applyZoom()
{
    if (original.isNull() || videoShown()) {
        // KHANDAQ (MED-04): a video that plays here is drawn by its surface.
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
    // KHANDAQ (MED-04): a video that plays here shows its controls instead.
    if (!isVideo() || original.isNull() || shownSize.isEmpty() || videoShown()) {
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
        if (surface) {
            surface->setGeometry(imageLabel->rect());
        }
        placeControls();
    } else if (watched == imageLabel && event->type() == QEvent::MouseMove) {
        // KHANDAQ (MED-04): the pointer over the picture brings the controls of a video back.
        showControls();
    }
    return QDialog::eventFilter(watched, event);
}

void ImageViewerWidget::mouseMoveEvent(QMouseEvent* event)
{
    // KHANDAQ (MED-04): the pointer brings the controls of a video back.
    showControls();
    QDialog::mouseMoveEvent(event);
}

void ImageViewerWidget::contextMenuEvent(QContextMenuEvent* event)
{
    if (isVideo()) {
        showVideoMenu(event->globalPos());
        event->accept();
        return;
    }
    QDialog::contextMenuEvent(event);
}

void ImageViewerWidget::closeEvent(QCloseEvent* event)
{
    // KHANDAQ (MED-04): a video stops as its viewer closes, not when it is deleted later.
    if (controls && !controls->path().isEmpty()
        && AirVideoPlayer::instance().path() == controls->path()) {
        AirVideoPlayer::instance().close();
    }
    QDialog::closeEvent(event);
}

void ImageViewerWidget::wheelEvent(QWheelEvent* event)
{
    if (videoShown()) {
        // A video is shown whole: the wheel zooms photos only.
        return;
    }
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
            // KHANDAQ (MED-04): a click on a video that plays here plays and pauses it; one this
            // build does not read still plays in the system's player.
            if (videoPlays()) {
                if (videoStarted) {
                    AirVideoPlayer::instance().toggle();
                } else {
                    beginVideo();
                    AirVideoPlayer::instance().play();
                }
                showControls();
            } else {
                openInSystem(items.at(current));
            }
            return;
        }
    }
    close();
}

void ImageViewerWidget::keyPressEvent(QKeyEvent* event)
{
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    namespace Play = Air::VideoPlayback;
    const Play::Key action = Play::keyOf(event->key(), event->modifiers(), rightToLeft);
    // KHANDAQ (MED-04): Page Up and Page Down page through an album, over a photo too.
    if (items.size() > 1 && (action == Play::Key::PreviousItem || action == Play::Key::NextItem)) {
        page(action == Play::Key::NextItem ? 1 : -1);
        return;
    }
    // KHANDAQ (MED-04): a video paged to starts with Space, as with a click; until then the arrows
    // page past it, as past a photo.
    if (videoPlays() && !videoStarted && action == Play::Key::PlayPause) {
        beginVideo();
        AirVideoPlayer::instance().play();
        return;
    }
    // KHANDAQ (MED-04): the keys of a video that plays here.
    if (videoShown() && action != Play::Key::None && action != Play::Key::Close) {
        AirVideoPlayer& player = AirVideoPlayer::instance();
        switch (action) {
        case Play::Key::PlayPause:
            player.toggle();
            break;
        case Play::Key::Earlier:
        case Play::Key::Later:
            controls->placeBar()->stepBy(action == Play::Key::Later ? 1 : -1);
            break;
        case Play::Key::Louder:
        case Play::Key::Quieter:
            controls->volumeBar()->stepBy(action == Play::Key::Louder ? 1 : -1);
            break;
        case Play::Key::Mute:
            controls->soundButton()->click();
            break;
        default:
            break;
        }
        showControls();
        return;
    }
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
