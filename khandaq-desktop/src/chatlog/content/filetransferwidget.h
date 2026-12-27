/*
    Copyright © 2014-2019 by The qTox Project Contributors
    Copyright © 2026 by The Khandaq Project

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QFutureWatcher>
#include <QImage>
#include <QStringList>
#include <QVector>
#include <QWidget>

#include "src/chatlog/airbubblebody.h"
#include "src/core/toxfile.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"

class AirButton;
class AirCircleTile;
class AirPhotoEdits;
class AirProgressBar;
class AirSwitch;
class AirVoiceNote;
class CoreFile;
class IMessageBoxManager;
class QAbstractButton;
class QLabel;
class QLineEdit;
class QTimer;
class QVBoxLayout;
class Settings;
class Style;

namespace FileEntryParts {
class Actions;
class Glyph;
class Name;
class Preview;

/**
 * KHANDAQ (0.2.91): what an entry finds of its file, read off the main thread
 * (FileTransferWidget::readFile).
 */
struct Look
{
    /** The file is at its path, as a file. */
    bool onDisk = false;
    /** The picture of a photo or the first one of a video, in the pixels of its box, or none. */
    QImage picture;
    /** KHANDAQ (#102): the length of a video with a picture, in ms; -1 for none known. */
    qint64 videoLengthMs = -1;
    /**
     * KHANDAQ (task 14, part 2): the size the photo or the video shows at, upright, whatever the
     * size of its picture here; invalid with no picture. The grid of an album takes its shape
     * from it (DESIGN-media-albums.md 4.3).
     */
    QSize shape;
    /**
     * The length of a voice note from its header, in milliseconds; -1 when not known. KHANDAQ
     * (media seek, 30.11.2026): of an audio file that plays in its entry too.
     */
    qint64 voiceLengthMs = -1;
};

/**
 * KHANDAQ (MED-29): a photo, or the first picture of a video, at path as a square of side pixels
 * cut from its middle, as an album about to go shows it; null when it is not to be read. Off the
 * main thread: the tiles of the gallery of a chat are read so.
 */
QImage mediaSquare(const QString& path, int side);
} // namespace FileEntryParts

/**
 * A file, a photo or a voice note as an entry of the transcript (E8): a photo shows inline in a box
 * of its shape; a video shows its first picture in such a box (KHANDAQ, parity 28.11.2026); a voice
 * note is a player; any other file is its glyph, name and size. Under them, while the file is not
 * here, the bar with what is left, one line of state in words and the actions as quiet buttons. The
 * words and the actions follow Air::fileEntryState.
 *
 * KHANDAQ (01.12.2026, #102): it stands in a bubble (DESIGN.md, "Bubbles"), in its inks: a picture
 * fills the bubble from edge to edge and is cut by its outline, what stands under it keeps 12 px
 * off the sides; the glyph, Play and the track stand on its plate.
 *
 * KHANDAQ (0.2.91): the entry reads nothing of its file on the main thread. Whether the file is
 * there, the picture of a photo or a video and the length of a voice note are read on threads of
 * their own, and only once the entry is drawn: the transcripts of all chats, built as the app
 * starts, touch no file. Until the read comes, a photo or a video is the line of a file, and the
 * file is taken to be where the history has it.
 *
 * The entry tells its height for a width (heightForWidth) and says when it changed, so the line of
 * the transcript around it lays out again.
 */
class FileTransferWidget final : public QWidget, public AirBubbleBody
{
    Q_OBJECT
    Q_INTERFACES(AirBubbleBody)

public:
    FileTransferWidget(QWidget* parent, CoreFile& _coreFile, ToxFile file, Settings& settings,
                       Style& style, IMessageBoxManager& messageBoxManager);
    ~FileTransferWidget() override;
    bool isActive() const;
    /**
     * KHANDAQ (voice knob, 29.11.2026): the pointer drags the knob of the voice note of the entry,
     * from the press on its wave to the release; the transcript selects nothing meanwhile.
     */
    bool holdsPointer() const;
    void onFileTransferUpdate(ToxFile file);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 6): its line came on screen in
     * the transcript, or went off it (ChatLineContentProxy). A file under way on screen is drawn
     * again once a second while no bytes come, so its speed falls and its time left goes; one back
     * on screen is drawn at once; nothing runs for one off screen.
     */
    void setOnScreen(bool shown);
    /** Whether its clock of a second runs now (setOnScreen). */
    bool redrawsByItself() const;

    /**
     * Where the entry stands: a group file travels whole and has nothing to answer; personName is
     * the short name of the other person of a conversation, for "Waits for Yusuf to accept it".
     * KHANDAQ (UX-1, 03.12.2026): network is our own node (Air::FileFacts::network).
     */
    void setConversation(bool group, const QString& personName, bool personOnline,
                         Air::NetworkState network = Air::NetworkState::Direct);
    /**
     * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): in a group, the member who sent the file
     * as the transcript names them, and whether they are online now: a file of theirs that stopped
     * says why by them. A person's chat takes its person (setConversation).
     */
    void setSender(const QString& name, bool online);
    /** KHANDAQ (task 24, section 11.1): one of theirs stands in its box before its bytes. */
    bool showsBoxBeforeBytes() const;
    /** KHANDAQ (task 24, D1, section 11.3): that box draws the poster its BEGIN sent. */
    bool showsPosterBeforeBytes() const;
    /** The length a video's box or picture says; empty for none. */
    QString shownLength() const;

    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): the file is a video message, a circle, by its id,
     * its name and its size (Air::VideoMessage::kindOf), and this build plays videos: the entry is
     * its round tile (AirCircleTile) and stands without a bubble. Any other file stays as it was.
     */
    bool isCircle() const;
    /** The tile of a circle; null for any other file. */
    AirCircleTile* circleTile() const;
    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md section 7): the keyboard focus is on what plays the file
     * (a voice note's Listen, wave or speed; a circle); focusPlayer puts it on Listen or the circle.
     */
    bool playerHasFocus() const;
    void focusPlayer();
    /** Where a circle's file is once it is here, which plays; empty before, or for no circle. */
    QString circlePath() const;
    /**
     * KHANDAQ (task 26, section 6): who sent a circle of theirs, as a screen reader names them
     * ("Video message, 0:12, from Amina"); ours names nobody.
     */
    void setCircleAuthor(const QString& author);

    /** The mark of a file of ours, for the line around the entry. */
    Air::EntryStatus status() const;

    /**
     * KHANDAQ (30.11.2026): the entry as a cell of an album (AirAlbumGrid, DESIGN-media-albums.md
     * 1.2): a square of size, its photo or the first picture of its video cropped to fill it, the
     * state of the transfer over it (the bar while it moves, a glyph for what it waits for or for
     * a stop) instead of the name, the words and the buttons. A tap does what it waits for
     * (Accept, Send again, Resume), or opens the album on it once it is here (cellOpened).
     */
    void setCell(const QSize& size);
    /**
     * KHANDAQ (01.12.2026, #102): what cuts the picture of a cell: the outline of the bubble of its
     * album, in the coordinates of the cell.
     */
    void setCellOutline(const QRectF& box, const AirBubble::Corners& corners);
    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): what the cell has over its picture now, in its
     * own coordinates: the glyph of its state, a video's play mark, the length, the bar.
     */
    Air::Album::CellMarks cellMarks() const;
    /** KHANDAQ (task 14): where its grid placed them, clear of the line and the time over it. */
    void setCellMarks(const Air::Album::PlacedMarks& placed);
    /** KHANDAQ (task 14): where they stand now (setCellMarks). */
    Air::Album::PlacedMarks placedCellMarks() const;
    /** KHANDAQ (30.11.2026): the actions the entry offers now, in its order. */
    QVector<Air::FileAction> offeredActions() const;
    /** KHANDAQ (30.11.2026): does what the button of action does (an album's Download all). */
    void perform(Air::FileAction action);
    /** KHANDAQ (30.11.2026): the file of the entry as it stands now. */
    const ToxFile& file() const;
    /**
     * KHANDAQ (task 14, part 2): the size the picture it shows stands for, upright (Look::shape);
     * invalid while it shows none.
     */
    QSize pictureShape() const;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the picture is the preview a new member got of a picture
     * sent before they joined (Air::LocalStore::isNewMemberHistoryPreview,
     * docs/DESIGN-history-new-members.md rule 31): the entry says so to a screen reader, after its
     * name and state, and its viewer under the picture.
     */
    void setPreviewOnly(bool previewOnly_);
    bool isPreviewOnly() const;
    /**
     * KHANDAQ (30.11.2026): whether Accept would ask where the file goes; an album's Download all
     * asks once for all of its items (acceptInto).
     */
    bool asksWhereToSave() const;
    /**
     * KHANDAQ (30.11.2026): Accept, the file going into folder under the first free name. False
     * when the folder cannot be written to: nothing is accepted then.
     */
    bool acceptInto(const QString& folder);

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;

    /**
     * KHANDAQ (01.12.2026, #102): as wide as its picture, at least the smallest bubble of one
     * (bubble-min), or as its lines need. The words of a transfer change as it moves, so they count
     * for nothing then.
     */
    ChatLineContent::Measure measureWithin(int most) const override;
    ChatLineContent::Picture picture() const override;
    void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners) override;
    qreal lastBaseline() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;

signals:
    /** The entry needs another size: a bar, a note or a preview came or went. */
    void heightChanged();
    /**
     * KHANDAQ (0.2.57): Accept or Listen on a group file that came and is held for a tap
     * (Air::FileFacts::held): the main window writes it and the entry gets its path.
     */
    void heldFileAccepted(const ToxFile& file);
    /**
     * KHANDAQ (inbox #106, PARITY MED-12): Cancel on a file of ours that goes into a group or
     * waits there for a member: the main window stops it (Core::cancelGroupFileSend).
     */
    void groupFileSendCancelled(const ToxFile& file);
    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 2.5): Send again on a file of ours that
     * failed in a group: the main window queues it again, under its id while it is the same file,
     * so that it goes on in this entry and, an item of an album, in its cell.
     */
    void groupFileSentAgain(const ToxFile& file);
    /**
     * KHANDAQ (inbox #106, task 14): Accept or Download again (wanted) on a file of a member of a
     * group, or Decline or Cancel: the main window fetches or stops it (Widget::onGroupFileWanted).
     */
    void groupFileWanted(const ToxFile& file, bool wanted);
    /** KHANDAQ (30.11.2026): a cell of an album whose file is here was tapped (setCell). */
    void cellOpened();
    /** KHANDAQ (task 14, part 2): a picture came or went, and with it pictureShape. */
    void pictureShapeChanged();
    /** KHANDAQ (task 14, DESIGN-media-albums.md 1.2): what the cell has over its picture changed. */
    void cellMarksChanged();
    /** KHANDAQ (task 26): a circle came here, or went: it may autoplay now, or no longer. */
    void circleChanged();

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    void restyle();
    void retranslate();
    /** Shows the state of the transfer in fileInfo; the parts that change size say so. */
    void refresh();
    /** KHANDAQ (#102): places the picture and the lines in the size the entry has. */
    void place();
    /** The box of the picture in an entry that wide: its own, at most that wide; empty for none. */
    QSize previewBox(int entryWidth) const;
    /** Whether something stands under the picture, or in its place. */
    bool hasLines() const;
    /** How wide the lines of an entry without a picture need to be. */
    int linesWidth() const;
    /** How wide the last line is in a room that wide. */
    int lastLineWidth(int room) const;
    /** How wide the note is on one line. */
    int noteWidth() const;
    void setActions(const QVector<Air::FileAction>& actions);
    void act(Air::FileAction action);
    void accept();
    /** Asks where to save the file, then accepts it there. */
    void acceptAsked();
    /**
     * Asks where to save the file, starting at suggested, and accepts it there. A place that cannot
     * be written to is said in a notice, whose OK asks again from there.
     */
    void askWhereToSave(const QString& suggested);
    /** Accepts a voice note into the app's folder of voice notes; play: it plays once it is here. */
    void acceptVoiceNote(bool play);
    /**
     * KHANDAQ (task 26): accepts the file into folder of the app's data without asking where (a
     * voice note's, a circle's); play: it plays once it is here. Where the folder cannot be written
     * to, where it goes is asked.
     */
    void acceptIntoApp(const QString& folder, bool play);
    /** KHANDAQ (task 26): the round tile of a circle in the state of its transfer. */
    void refreshCircle(const Air::FileFacts& now, const Air::FileEntryState& state);
    void sendAgain();
    void open();
    void showInFolder();
    /**
     * KHANDAQ (0.2.91): asks for the read of the file the entry shows now, when it needs one; the
     * read starts once the entry is drawn (readFile).
     */
    void askFileRead();
    /** KHANDAQ (0.2.91): starts the read asked for, off the main thread; nothing waits for it. */
    void readFile();
    void onFileRead();
    /**
     * KHANDAQ (0.2.91): the box of a photo or a video empty, the picture of it a read found before
     * shown at once.
     */
    void showKeptPicture(bool video);
    /**
     * Shows the picture in the box, of a video with its length; false for none, and the entry stays
     * the line of a file.
     */
    bool showPicture(const QImage& image, qint64 videoLengthMs, const QSize& shape);
    /** KHANDAQ (task 14, part 2): pictureShape is now shape; says so when it changed. */
    void setPictureShape(const QSize& shape);
    Air::FileFacts facts() const;
    /** KHANDAQ (inbox #137): what a screen reader says, with the words of a preview after it. */
    QString withPreviewWords(const QString& spoken) const;
    QString sizeText() const;
    void tellHeight();

    CoreFile& coreFile;
    ToxFile fileInfo;
    Settings& settings;
    Style& style;
    IMessageBoxManager& messageBoxManager;

    bool active = true;
    bool group = false;
    QString personName;
    bool personOnline = true;
    /** KHANDAQ (task 24): the member who sent it, in a group (setSender). */
    QString senderName;
    bool senderOnline = true;
    /** KHANDAQ (task 24, section 11.1): the box of one of theirs before its bytes is shown. */
    bool boxBeforeBytes = false;
    /**
     * KHANDAQ (task 24, D1): the poster of the BEGIN the box draws, and it blurred
     * (docs/LARGE-FILES.md section 11.3), made once for a poster.
     */
    QByteArray posterOf;
    QImage posterBlurred;
    /** The blur of a poster, as a photo's wallpaper blur (Air::Photo::blurred), its most. */
    static constexpr int posterBlur = 24;
    Air::NetworkState network = Air::NetworkState::Direct;
    /** Send again was pressed once: the new transfer is an entry of its own. */
    bool resent = false;
    /**
     * KHANDAQ (task 14, desktop part 2, section 6): the pass of its transfer, its speed and time
     * left as last drawn, when it is drawn again, and the clock of a second of a file under way on
     * screen.
     */
    Air::LargeFiles::TransferPass pass;
    Air::LargeFiles::TransferPass::Figures figures;
    Air::LargeFiles::EntryRedraw redraw;
    QTimer* stillClock = nullptr;
    void syncStillClock();
    /** Whether the transcript that holds its line is shown, in a window that is not minimized. */
    bool viewShown() const;
    /** The width the entry asked for last (tellHeight). */
    int toldWidth = -1;

    FileEntryParts::Preview* preview = nullptr;
    /** KHANDAQ (#102): the box of the picture the preview shows, in its own shape. */
    QSize pictureBox;
    /** What stands under the picture, or is the entry alone: the parts below, one under another. */
    QWidget* lines = nullptr;
    QVBoxLayout* column = nullptr;
    AirVoiceNote* voice = nullptr;
    QWidget* head = nullptr;
    FileEntryParts::Glyph* icon = nullptr;
    FileEntryParts::Name* name = nullptr;
    QLabel* size = nullptr;
    AirProgressBar* bar = nullptr;
    QLabel* note = nullptr;
    FileEntryParts::Actions* actionsRow = nullptr;
    /** KHANDAQ (#102): the inks of the bubble the entry stands in, and its outline. */
    AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    QRectF outlineBox;
    AirBubble::Corners outlineCorners;
    QPainterPath outline;
    QVector<Air::FileAction> shownActions;
    QVector<AirButton*> actionButtons;

    /** The photo or the video whose box the entry has, its picture read off the main thread. */
    QString previewPath;
    /**
     * KHANDAQ (0.2.91): the read of the file the entry needs now, by its path and whether the file
     * has come whole (askFileRead); empty for none. A read waits for the entry to be drawn.
     */
    QString readKey;
    bool readPending = false;
    /** The read started last, and its result. */
    QString readingKey;
    QFutureWatcher<FileEntryParts::Look> fileRead;
    /** What the last read found, of the file at diskPath. */
    QString diskPath;
    bool fileOnDisk = false;
    qint64 voiceLengthMs = -1;
    /** Listen was pressed for the voice note before it was here: it plays when it comes. */
    bool playWhenHere = false;
    /** KHANDAQ (inbox #137): setPreviewOnly. */
    bool previewOnly = false;
    /** KHANDAQ (30.11.2026): the square of a cell of an album (setCell); invalid for an entry. */
    QSize cellSize;
    /** KHANDAQ (task 14, part 2): what pictureShape gives. */
    QSize shownShape;
    /** KHANDAQ (task 26): the tile of a circle (isCircle), its length from its tag, its author. */
    AirCircleTile* circle = nullptr;
    qint64 circleMs = -1;
    QString circleAuthor;
};

/**
 * KHANDAQ (beta ideas 2026-11-20): the files a dialog lists before they are sent
 * (GenericChatForm::offerFiles), each on the line of a file entry: the glyph, or the picture of a
 * photo, then the name and the size. Of many files the first ones show, then how many more.
 */
class OutgoingFileList final : public QWidget
{
    Q_OBJECT

public:
    /** The lines the list takes at most, the one that counts the rest included. */
    static constexpr int linesMax = 5;
    /** How many of count files show on a line of their own: never one alone counted. */
    static int shownOf(int count);

    /**
     * KHANDAQ (parity MED-02, 10.12.2026): with edits, a photo on a line of its own has Edit photo at the end of it,
     * which opens the menu of its editors, Crop and rotate and Draw and write (AirPhotoEdits::chooseEdit, 11.12.2026);
     * its edit then takes the photo's place in the list.
     */
    explicit OutgoingFileList(const QStringList& paths, QWidget* parent = nullptr,
                              AirPhotoEdits* edits = nullptr);
    ~OutgoingFileList() override;

    /** What a screen reader says for the list: the name and the size of every file. */
    QString spokenText() const;
    /** KHANDAQ (parity MED-02): the files that go, in their order, an edited photo as its edit. */
    QStringList paths() const;
    /** KHANDAQ (parity MED-02): the Edit photo buttons, for the keyboard of the dialog (AirDialog::addFocusable). */
    QVector<QWidget*> editControls() const;
    /** KHANDAQ (parity MED-02): opens the menu of the editors of the photo of the line at index, as its button does. */
    void editLine(int index);

signals:
    /** KHANDAQ (parity MED-02): a photo was edited: its line says the new size. */
    void changed();

private:
    void restyle();
    /** Reads the picture of the line at index off the main thread, the glyph standing in for one that is none. */
    void showPicture(int index);
    /** Says the name and the size of every file, for a screen reader. */
    void sayFiles();

    struct Line
    {
        /** The glyph of a file; also of a photo whose picture does not come. */
        QLabel* glyph = nullptr;
        /** The picture of a photo, read off the main thread; none for other files. */
        FileEntryParts::Preview* picture = nullptr;
        QLabel* size = nullptr;
        /** KHANDAQ (parity MED-02): the name, which an edit makes a JPEG's. */
        FileEntryParts::Name* name = nullptr;
        /** KHANDAQ (parity MED-02): Edit photo, for a photo the editor takes. */
        QAbstractButton* edit = nullptr;
    };
    QStringList files;
    QVector<Line> lines;
    QLabel* more = nullptr;
    QString spoken;
    AirPhotoEdits* edits = nullptr;
};

/**
 * KHANDAQ (30.11.2026, owner: "send a group of photos at once, as Telegram does"): what the dialog
 * before two or more photos and videos go shows (DESIGN-media-albums.md 1.1): their squares in the
 * order they go, each dragged to a new place and with a control that removes it; the switch
 * "Group", on by default, which sends them as one album; one caption for all of them, past whose
 * limit Send stays off; and what goes, "Album: 5 photos, 12.4 MB". More than 20 go one by one, as
 * before: the switch is off then and says why, until enough are removed. KHANDAQ (task 14,
 * 03.12.2026): 20, it was 10, and over the squares how many are chosen, "Chosen: 7 of 20".
 */
class OutgoingAlbum final : public QWidget
{
    Q_OBJECT

public:
    /** The side of a square, and the room between two. */
    static constexpr int tileSide = 56;
    static constexpr int tileGap = 6;

    /** Whether files chosen are for it: two or more, each a photo or a video (isMedia). */
    static bool takes(const QStringList& paths);

    /**
     * KHANDAQ (parity MED-02, 10.12.2026): with edits, the square of a photo has Edit photo in its top start corner,
     * which opens the menu of its editors (AirPhotoEdits::chooseEdit, 11.12.2026); its edit then takes the photo's
     * place.
     */
    explicit OutgoingAlbum(const QStringList& paths, QWidget* parent = nullptr, AirPhotoEdits* edits = nullptr);
    ~OutgoingAlbum() override;

    /** The files in the order they go. */
    QStringList paths() const;
    /** The words of the caption, trimmed. */
    QString caption() const;
    /** Whether they go as one album: the switch on, and 2 to 20 of them. */
    bool asAlbum() const;
    /** Whether Send may go: a caption that fits (Air::Album::captionFits). */
    bool sendable() const;
    /** What a screen reader says for it: what goes, then the name of every file. */
    QString spokenText() const;
    /** What the line over Send says: "Album: 5 photos, 12.4 MB"; empty while they go one by one. */
    QString summaryText() const;
    /** KHANDAQ (task 14): what the line over the squares says, "Chosen: 7 of 20". */
    QString counterText() const;

    /** Moves the item at from to the place to, as a drag does. */
    void moveItem(int from, int to);
    /** Removes the item at index, as its control does. */
    void removeItem(int index);
    /** Turns the switch, as a click does. */
    void setGrouped(bool grouped);
    void setCaption(const QString& words);
    /** KHANDAQ (parity MED-02): the Edit photo marks, for the keyboard of the dialog (AirDialog::addFocusable). */
    QVector<QWidget*> editControls() const;
    /** KHANDAQ (parity MED-02): opens the menu of the editors of the photo at index, as the mark of its square does. */
    void editItem(int index);

signals:
    /** The items, the switch or the caption changed: the dialog takes its new height and Send. */
    void changed();
    /** The last item was removed: the dialog closes with nothing sent. */
    void emptied();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    struct Tile
    {
        QString path;
        QWidget* box = nullptr;
        FileEntryParts::Preview* picture = nullptr;
        QAbstractButton* remove = nullptr;
        /** KHANDAQ (parity MED-02): Edit photo, on the square of a photo the editor takes. */
        QAbstractButton* edit = nullptr;
    };

    Tile makeTile(const QString& path);
    /** Reads the square of the tile in box off the main thread. */
    void showSquare(const Tile& tile);
    /** The tooltip and the names a screen reader says of a tile, from its file. */
    void nameTile(const Tile& tile);
    /** Puts the squares in rows as wide as the strip. */
    void placeTiles();
    QPoint cellAt(int index) const;
    int columns() const;
    /** The switch, the notes and the line over Send, after a change. */
    void refresh();
    void restyle();

    QVector<Tile> tiles;
    QLabel* counter = nullptr;
    QWidget* strip = nullptr;
    QWidget* groupRow = nullptr;
    QLabel* groupLabel = nullptr;
    AirSwitch* group = nullptr;
    QLabel* tooMany = nullptr;
    QLineEdit* field = nullptr;
    QLabel* tooLong = nullptr;
    QLabel* summary = nullptr;
    /** The switch was turned off for more than 20: it turns on again once they are 20. */
    bool groupHeldOff = false;
    AirPhotoEdits* edits = nullptr;
    /** The square a press is on, and where; dragging once it moved far enough. */
    int pressed = -1;
    QPoint pressedAt;
    QPoint pressedOrigin;
    bool dragging = false;
};
