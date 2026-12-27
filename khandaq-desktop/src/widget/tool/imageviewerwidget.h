/*
    KHANDAQ (Figma): fullscreen in-app image viewer, replacing "open in OS" for
    received/sent picture files in the chat. Isolated widget — does not touch the
    file-transfer or send paths.
*/

#pragma once

#include <QDialog>
#include <QElapsedTimer>
#include <QFuture>
#include <QHash>
#include <QPixmap>
#include <QImage>
#include <QStringList>
#include <QVector>

#include <functional>

class AirVideoControls;
class QLabel;
class QMenu;
class QPushButton;
class QTimer;
class QUrl;

class ImageViewerWidget : public QDialog
{
    Q_OBJECT

public:
    explicit ImageViewerWidget(const QString& imagePath, QWidget* parent = nullptr);
    /**
     * KHANDAQ (30.11.2026): the viewer of an album (DESIGN-media-albums.md 1.3): it opens on the
     * item at current of paths, pages through them in their order (the arrow keys, a click on
     * either side), with "2 of 5" over it and the caption under it. A video shows its first
     * picture, and a click on its middle plays it as the system plays it.
     *
     * KHANDAQ (MED-04, 10.12.2026): a video this build reads plays here, in the app's own player
     * (AirVideoPlayer), with its controls at the bottom (AirVideoControls): the item the viewer
     * opens on plays at once; one paged to stands as its first picture with the mark of a video
     * until a click or Space starts it, and the arrows page past it as past a photo. Once started,
     * a click on it plays and pauses it; Esc, Space, the arrows (5 s), Up and Down (the volume)
     * and M (mute) work it from the keyboard, and Page Up and Page Down page; More and a right
     * click offer Open in another app, the system's player. Only a video this build does not read
     * still plays in the system's player on a click.
     * ~ImageViewerWidget stops it.
     */
    ImageViewerWidget(const QStringList& paths, int current, const QString& caption,
                      QWidget* parent = nullptr);
    ~ImageViewerWidget() override;

    static bool isImagePath(const QString& path);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): every viewer open now that shows the file at path,
     * alone or in its album, closes: the entry of the file went at its end.
     */
    static void closeShowing(const QString& path);
    /**
     * KHANDAQ (MED-04): whether the video at path plays in this viewer: this build reads its first
     * picture (MP4 or MOV in H.264, or H.265 where the build has its decoder). Reads the file.
     */
    static bool playsHere(const QString& path);
    /**
     * KHANDAQ (MED-04): what hands a file to the system's player (QDesktopServices); a test gives
     * its own, so nothing opens on the computer it runs on. Null takes the system's back.
     */
    static void setSystemOpener(const std::function<bool(const QUrl&)>& opener);
    /** KHANDAQ (MED-04): the controls of the video shown; null before a video plays here. */
    AirVideoControls* videoControls() const;
    /** KHANDAQ (MED-04): the picture of the video shown, as it is drawn now; null for none. */
    QImage videoPicture() const;

    /** KHANDAQ (task 14, 03.12.2026): the path of the item of an album shown; empty for none. */
    QString shownPath() const;
    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.4): Save in the viewer of an album
     * copies the item shown to target, which the person chose (a file of that name is replaced, as
     * the question of the system asked), off the window's thread. Its result: whether it did.
     */
    QFuture<bool> saveShownAs(const QString& target) const;
    /**
     * KHANDAQ (task 14, 03.12.2026): the length said over the video shown, in the words of its
     * cell (AirStrings::durationText); empty over a photo, or a video whose length is not read.
     */
    QString shownVideoLength() const;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): words said under the item at index (0 in the viewer of one
     * picture), after the caption of an album, and to a screen reader while it shows: "Preview
     * only" of a picture a new member got as a preview (docs/DESIGN-history-new-members.md, rule
     * 31). Empty words take them away.
     */
    void setNote(int index, const QString& note);
    /** KHANDAQ (inbox #137): what stands under the item shown, caption and note; empty for none. */
    QString shownWords() const;

    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 1): where an item of the viewer of the
     * gallery stands among its album's items that are here: its place, from 1, and how many they
     * are; 0 and 0 for an item that is no album's, which says neither.
     */
    struct Place
    {
        int number = 0;
        int count = 0;
    };
    /**
     * KHANDAQ (MED-29): the viewer of the gallery pages through the photos and videos of many
     * albums and of none: each item says its place, "2 of 5", and its album's caption, which
     * captionOf gives by the index of the item as it shows; the caption the viewer was made with is
     * then not said. places holds one place for each path.
     */
    void setPlaces(const QVector<Place>& places,
                   const std::function<QString(int index)>& captionOf);
    /** KHANDAQ (MED-29): what stands over the item shown, "2 of 5"; empty for nothing. */
    QString shownCount() const;

protected:
    void wheelEvent(QWheelEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void mouseMoveEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void contextMenuEvent(QContextMenuEvent* event) override;
    void closeEvent(QCloseEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void applyZoom();
    /** Reads the picture of the item at index, or the first one of a video. */
    void showItem(int index);
    /** Pages to the item step away (-1 or +1), as far as the album goes. */
    void page(int step);
    /** KHANDAQ (task 14): asks where the item shown goes, then saves it there (saveShownAs). */
    void saveShown();
    /** KHANDAQ (task 14): Save at the top end corner, as the language reads. */
    void placeSave();
    /**
     * KHANDAQ (task 14): the mark of a video and its length over its picture where the label shows
     * it; hidden over a photo.
     */
    void placeMarks();
    bool isVideo() const;
    /** KHANDAQ (inbox #137): the words under the item shown, and its note to a screen reader. */
    void showWords();
    /** KHANDAQ (MED-29): "2 of 5" over the item shown, of its album or of the gallery's place. */
    void showCount();
    /**
     * KHANDAQ (MED-04): the item shown plays here if it is a video this build reads, at once when
     * playing says so; anything else stops the player.
     */
    void startVideo(bool playing);
    /** The video shown is the app's player's now (it may wait for Play). */
    bool videoPlays() const;
    /** And it was started: its pictures, controls and keys are the player's. */
    bool videoShown() const;
    /** The video shown goes from its first picture with its mark to the player. */
    void beginVideo();
    /** The controls at the bottom of the picture, shown a while; hidden once it plays untouched. */
    void placeControls();
    void showControls();
    void restControls();
    /** More and a right click: Open in another app. */
    void showVideoMenu(const QPoint& at);
    /** The video shown goes to the system's player, and the viewer closes. */
    void openElsewhere();
    /** The video shown, handed to the system's player (setSystemOpener). */
    static bool openInSystem(const QString& path);

    /**
     * KHANDAQ (01.12.2026, inbox #107): since it opened. A click on a picture of a conversation
     * opens it, and the second click of a double one comes to it, which is nothing to close or to
     * page for.
     */
    QElapsedTimer opened;
    QLabel* imageLabel;
    QPixmap original;
    /** KHANDAQ (task 14): the size the label shows the picture at (applyZoom). */
    QSize shownSize;
    /** KHANDAQ (task 14): what stands over the picture of a video; only in the viewer of an album. */
    QWidget* marks = nullptr;
    /** KHANDAQ (task 14): shownVideoLength. */
    QString videoLength;
    double scale;
    QStringList items;
    /** KHANDAQ (task 31): the files this viewer shows, the one or those of its album (closeShowing). */
    QStringList shows;
    int current = 0;
    QLabel* counter = nullptr;
    QLabel* words = nullptr;
    QPushButton* save = nullptr;
    /** KHANDAQ (inbox #137): the caption of an album, and the notes by the index of their item. */
    QString albumCaption;
    QHash<int, QString> notes;
    /** KHANDAQ (MED-29): setPlaces; none in the viewer of an album of the log. */
    QVector<Place> galleryPlaces;
    std::function<QString(int index)> galleryCaption;
    /** KHANDAQ (MED-04): where the pictures of a video are drawn, over the label. */
    QWidget* surface = nullptr;
    AirVideoControls* controls = nullptr;
    QTimer* controlsRest = nullptr;
    /** The item the viewer opened on plays at once; one paged to waits for Play. */
    bool firstShown = true;
    bool videoStarted = false;
};
