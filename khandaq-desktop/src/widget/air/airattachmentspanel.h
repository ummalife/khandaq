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

#include "src/model/air/airattachments.h"
#include "src/model/air/airchatgallery.h"
#include "src/widget/air/airpanels.h"

#include <QByteArray>
#include <QDate>
#include <QFutureWatcher>
#include <QHash>
#include <QImage>
#include <QSet>
#include <QTimer>
#include <QVector>

#include <functional>

class AirButton;
class AirIconButton;
class AirSegment;
class IChatLog;
class QLabel;
class QVBoxLayout;

/**
 * KHANDAQ (parity MSG-14, 02.12.2026): Attachments of one conversation. It unfolds over the dossier
 * it opens from, its parent, reads on as it is scrolled to its end, and a file that comes while it
 * is open stands in its place without opening it again. Esc, the close button or a click on the
 * dimmed part fold it back to the dossier.
 *
 * KHANDAQ (MED-29, level 2, docs/CHAT-GALLERY.md): the gallery of the chat. Its tabs are Photos and
 * videos, Files and Voice messages, and it opens on the first every time. The items stand under
 * their days, the newest first: the photos and videos as tiles three to a row, the newest day as
 * the mosaic, the files and the voice messages as rows. An item that is not here shows the mark of
 * its state. A photo or a video opens the viewer over every photo and video of the tab that is
 * here; a file opens as from the log and shows in its folder; an audio file and a voice note play
 * in their row from the one player; a circle, and an item that is not here, go to their message,
 * as Show in chat of the context menu does for any item. The rows of the store are read on the main
 * thread page by page, the files on this computer off it; an item goes at the end its auto-delete
 * set. A read that fails says so, with Retry.
 */
class AirAttachmentsPanel : public AirFoldPanel
{
    Q_OBJECT
public:
    /** KHANDAQ (MED-29): what is read off the main thread of the file of a photo or a video. */
    struct Picture
    {
        /** A square cut from its middle; null when it is not to be read. */
        QImage image;
        /** Of a video and a circle; -1 when it is not known. */
        qint64 lengthMs = -1;
    };
    /**
     * KHANDAQ (MED-29): reads the picture of the photo, the video or the circle of kind at path
     * as a square of side pixels; called off the main thread.
     */
    using PictureReader =
        std::function<Picture(const QString& path, Air::ChatGallery::Kind kind, int side)>;

    /** KHANDAQ (MED-29): what is known of the file of an item on this computer. */
    struct Look
    {
        /** Where it was read; empty: not read yet, and it counts as here. */
        QString path;
        bool onDisk = false;
        qint64 lengthMs = -1;
        QImage picture;
    };
    /** KHANDAQ (MED-29): an item as the gallery shows it. */
    struct Entry
    {
        Air::Attachment file;
        Air::ChatGallery::Kind kind = Air::ChatGallery::Kind::File;
        Air::ChatGallery::Standing standing;
        /** The day it stands under, in the time zone of this computer. */
        QDate day;
        /** The album it is in, by its author; empty for none; and its place in it. */
        QByteArray album;
        int albumIndex = 0;
        /** A picture a new member got as a preview (docs/DESIGN-history-new-members.md rule 31). */
        bool preview = false;
        /** Of a group: a voice message names the member who sent it. */
        bool group = false;
    };

    explicit AirAttachmentsPanel(QWidget* parent);
    ~AirAttachmentsPanel() override;

    /**
     * Where the files come from, the newest first (IChatLog::attachments). KHANDAQ (MED-29): group,
     * of a group: a voice message names its member.
     */
    void setSource(Air::AttachmentList::Read read, bool group = false);
    /**
     * The files of log, in the order its transcript stands them (byTime in a group), read again
     * as its entries change while the panel is open.
     */
    void follow(const IChatLog& log, bool byTime);
    /**
     * KHANDAQ (MED-29, section 2): when the auto-delete of the file with an id ends it, ms since
     * 1970; 0 for never. The item goes then, as its entry does.
     */
    void setEndOf(std::function<qint64(const QByteArray& fileId)> endOfFile);
    /** KHANDAQ (MED-29, section 6 item 1): the caption of the album of a file, as in the log. */
    void setCaptionOf(std::function<QString(const Air::Attachment& file)> captionOfFile);
    /** KHANDAQ (MED-29, section 5): whether the picture with an id came to a new member small. */
    void setPreviewFiles(std::function<bool(const QByteArray& fileId)> previewFile);
    /** KHANDAQ (MED-29): what reads the pictures; null takes the log's own back. For a test. */
    static void setPictureReader(PictureReader reader);

    /** KHANDAQ (MED-29, section 3): opens on Photos and videos, read afresh, focus on the tab. */
    void openOnMedia();
    /** The tab shown. */
    Air::ChatGallery::Tab tab() const;
    /** Shows tab from its newest. */
    void showTab(Air::ChatGallery::Tab tab);
    /**
     * The entries of the conversation changed: while the panel is open the files are read again
     * as far as they were, once the changes settle: a file that came, changed or went shows so.
     */
    void filesChanged();

    /** How long the changes of the log settle before the files are read again. */
    static constexpr int settleMs = 250;
    /** KHANDAQ (MED-29, section 5): the gap between two tiles. */
    static constexpr int tileGap = 3;

signals:
    /** A file was opened: it opens as from the transcript, an executable after a question. */
    void fileOpenRequested(const QString& path);
    /**
     * KHANDAQ (MED-29, section 6 items 4, 5 and 6): Show in chat, a circle, or an item that is not
     * here: its message is asked for, and the gallery closes with its dossier.
     */
    void messageRequested(const Air::Attachment& file);

protected:
    void arrange(int width) override;
    void aboutToFold() override;
    void keyPressEvent(QKeyEvent* event) override;

private:
    /** What a read off the main thread asks of the file of an item. */
    struct Probe
    {
        QString path;
        Air::ChatGallery::Kind kind = Air::ChatGallery::Kind::File;
        /** Its picture is read: a photo, a video, a circle. */
        bool pictured = false;
        /** Its length is read: a voice note, an audio file that plays in its row. */
        bool plays = false;
        int side = 0;
    };

    void retranslate();
    void restyle();
    /** Takes every item, every day and the words of the tab away. */
    void clearViews();
    /**
     * Makes what the tab shows of the files read so far: their days, their tiles and rows (those
     * of the same files kept), the empty words or those of a failure; plans the next end.
     */
    void showEntries();
    /** The view of entry, kept from before when it is of the same sort; made when not. */
    QWidget* viewFor(const Entry& entry, QHash<qint64, QWidget*>& old);
    /** Reads the files of the tab again as far as they were read, once the changes settle. */
    void readAgain();
    /** Reads on, once the items reach the end of the view, or while they do not fill it. */
    void readOnIfShort();
    /** A click or Enter on the item of order. */
    void tapped(qint64 order);
    /** The menu of the item of order at a point of the screen: Show in chat. */
    void showMenu(qint64 order, const QPoint& globalPos);
    /** The viewer over every photo and video of the tab that is here, on the one of order. */
    void openViewer(qint64 order);
    /** The caption of the album of file, read once while the tab shows. */
    QString captionFor(const Air::Attachment& file);
    /** Reads, off the main thread, the files of the items not read yet. */
    void lookOn();
    void onLooked();

    Air::AttachmentList::Read source;
    Air::AttachmentList list;
    /** The order of a group, by time (Air::standsBefore). */
    bool byTime = false;
    Air::ChatGallery::Tab shownTab = Air::ChatGallery::Tab::Media;
    std::function<qint64(const QByteArray& fileId)> endOf;
    std::function<QString(const Air::Attachment& file)> captionOf;
    std::function<bool(const QByteArray& fileId)> isPreview;

    QLabel* title = nullptr;
    AirIconButton* closeButton = nullptr;
    AirSegment* tabs = nullptr;
    QLabel* empty = nullptr;
    QWidget* failed = nullptr;
    QLabel* failedText = nullptr;
    AirButton* retryButton = nullptr;
    QWidget* rowsHolder = nullptr;
    QVBoxLayout* rows = nullptr;

    /** The items the tab shows, in their order, and where each stands among them by its order. */
    QVector<Entry> entries;
    QHash<qint64, int> entryAt;
    /** Their views by their order; the days by their date: their marks, and blocks of tiles. */
    QHash<qint64, QWidget*> views;
    QHash<QDate, QLabel*> dayLabels;
    QHash<QDate, QWidget*> dayBlocks;
    /** What was read of the files of the items, by their order, and the reads under way. */
    QHash<qint64, Look> looks;
    QSet<qint64> asked;
    /** The captions of the albums by their key, while the tab shows. */
    QHash<QByteArray, QString> captions;
    bool readingOn = false;

    QTimer settle;
    /** KHANDAQ (MED-29, section 2): at the next end of an item. */
    QTimer nextEnd;
    QFutureWatcher<QVector<Look>> looking;
    /** The orders of the items the read under way is of, in its order. */
    QVector<qint64> lookOrders;
};
