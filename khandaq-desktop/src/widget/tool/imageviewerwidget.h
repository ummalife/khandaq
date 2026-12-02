/*
    KHANDAQ (Figma): fullscreen in-app image viewer, replacing "open in OS" for
    received/sent picture files in the chat. Isolated widget — does not touch the
    file-transfer or send paths.
*/

#pragma once

#include <QDialog>
#include <QElapsedTimer>
#include <QPixmap>
#include <QStringList>

class QLabel;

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
     */
    ImageViewerWidget(const QStringList& paths, int current, const QString& caption,
                      QWidget* parent = nullptr);

    static bool isImagePath(const QString& path);

protected:
    void wheelEvent(QWheelEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    void applyZoom();
    /** Reads the picture of the item at index, or the first one of a video. */
    void showItem(int index);
    /** Pages to the item step away (-1 or +1), as far as the album goes. */
    void page(int step);
    bool isVideo() const;

    /**
     * KHANDAQ (01.12.2026, inbox #107): since it opened. A click on a picture of a conversation
     * opens it, and the second click of a double one comes to it, which is nothing to close or to
     * page for.
     */
    QElapsedTimer opened;
    QLabel* imageLabel;
    QPixmap original;
    double scale;
    QStringList items;
    int current = 0;
    QLabel* counter = nullptr;
    QLabel* words = nullptr;
};
