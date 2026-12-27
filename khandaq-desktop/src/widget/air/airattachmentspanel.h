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
#include <QFutureWatcher>
#include <QImage>
#include <QPointer>
#include <QSet>
#include <QTimer>
#include <QVector>

#include <functional>

class AirIconButton;
class AirSegment;
class IChatLog;
class QLabel;
class QVBoxLayout;

/**
 * KHANDAQ (parity MSG-14, 02.12.2026): Attachments, the files, the audio and the voice messages of
 * one conversation, as iOS ChatAttachmentsController lists them. It unfolds over the dossier it
 * opens from, its parent, on Files, the newest first, and reads on as it is scrolled to its end. A
 * file opens with a click or Enter and shows in its folder; an audio file and a voice message play
 * in place, from the one player of the transcript. A file that comes while it is open stands on
 * top, without opening it again. Esc, the close button or a click on the dimmed part fold it back
 * to the dossier.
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

    /** Opens on Files, read afresh, with the focus on the tab. */
    void openOnFiles();
    /** KHANDAQ (MED-29, section 3): opens on Photos and videos, read afresh, focus on the tab. */
    void openOnMedia();
    /** The tab shown. */
    Air::AttachmentKind kind() const;
    /** KHANDAQ (MED-29): the tab of the gallery shown. */
    Air::ChatGallery::Tab tab() const;
    /** Shows the tab of kind from its newest. */
    void showKind(Air::AttachmentKind kind);
    /** KHANDAQ (MED-29): shows tab from its newest. */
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
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 items 4, 5 and 7): the message of file is
     * asked for, to bring it up in the conversation (Show in chat).
     */
    void messageRequested(const Air::Attachment& file);

protected:
    void arrange(int width) override;
    void aboutToFold() override;
    void keyPressEvent(QKeyEvent* event) override;

private:
    /** What a read off the main thread found of the file of a row. */
    struct Look
    {
        bool onDisk = false;
        qint64 lengthMs = -1;
    };

    void retranslate();
    void restyle();
    /** Takes every row away, and with them the read of the list so far. */
    void clearRows();
    /** Makes the row of file and stands it at index at. */
    void insertRow(int at, const Air::Attachment& file);
    /** Takes the row at index at away; whether it held the focus. */
    bool removeRow(int at);
    void openFile(QWidget* row);
    /** Makes the rows of the files the list read and no row shows yet. */
    void takeFromList();
    /** After rows came or went: the empty words, the order of Tab and the read of the files. */
    void rowsChanged();
    /** Reads on, once the rows reach the end of the view, or while they do not fill it. */
    void readOnIfShort();
    /**
     * Reads the newest files: one that came stands in its place, one that changed is made again,
     * one deleted goes.
     */
    void takeNewest();
    /** Reads, off the main thread, whether the files of the rows not read yet are here. */
    void lookOn();
    void onLooked();

    Air::AttachmentList::Read source;
    Air::AttachmentList list;
    /** The order of a group, by time (Air::standsBefore). */
    bool byTime = false;
    Air::AttachmentKind shownKind = Air::AttachmentKind::File;

    QLabel* title = nullptr;
    AirIconButton* closeButton = nullptr;
    AirSegment* tabs = nullptr;
    QLabel* empty = nullptr;
    QWidget* rowsHolder = nullptr;
    QVBoxLayout* rows = nullptr;
    /** The rows of the tab and their files, in their order, the newest first. */
    QVector<QWidget*> rowWidgets;
    QVector<Air::Attachment> shown;
    QSet<qint64> shownOrders;
    /** How many of the files the list read have rows. */
    int taken = 0;
    bool readingOn = false;

    QTimer settle;
    QFutureWatcher<QVector<Look>> looking;
    /** The rows the read under way is of, in its order. */
    QVector<QPointer<QWidget>> lookTargets;
};
