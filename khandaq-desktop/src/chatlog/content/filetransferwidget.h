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

#include <QElapsedTimer>
#include <QFutureWatcher>
#include <QImage>
#include <QStringList>
#include <QVector>
#include <QWidget>

#include "src/core/toxfile.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airmedia.h"

class AirButton;
class AirProgressBar;
class AirVoiceNote;
class CoreFile;
class IMessageBoxManager;
class QHBoxLayout;
class QLabel;
class Settings;
class Style;

namespace FileEntryParts {
class Name;
class Preview;
} // namespace FileEntryParts

/**
 * A file, a photo or a voice note as an entry of the transcript (E8): a photo shows inline in a box
 * that has its size before the picture loads; a video shows its first picture in such a box, once
 * it is read (KHANDAQ, parity 28.11.2026); a voice note is a player; any other file is its glyph,
 * name and size. Under them, while the file is not here, the bar with what is left, one line of state
 * in words and the actions as quiet buttons. The words and the actions follow Air::fileEntryState.
 *
 * The entry tells its height for a width (heightForWidth) and says when it changed, so the line of
 * the transcript around it lays out again.
 */
class FileTransferWidget final : public QWidget
{
    Q_OBJECT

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
     * Where the entry stands: a group file travels whole and has nothing to answer; personName is
     * the short name of the other person of a conversation, for "Waits for Yusuf to accept it".
     */
    void setConversation(bool group, const QString& personName, bool personOnline);

    /** The mark of a file of ours, for the line around the entry. */
    Air::EntryStatus status() const;

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;

signals:
    /** The entry grew or shrank: a bar, a note or a preview came or went. */
    void heightChanged();
    /**
     * KHANDAQ (0.2.57): Accept or Listen on a group file that came and is held for a tap
     * (Air::FileFacts::held): the main window writes it and the entry gets its path.
     */
    void heldFileAccepted(const ToxFile& file);

private:
    void restyle();
    void retranslate();
    /** Shows the state of the transfer in fileInfo; the parts that change size say so. */
    void refresh();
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
    void sendAgain();
    void open();
    void showInFolder();
    void loadPreview();
    void onPreviewLoaded();
    /** KHANDAQ (parity 28.11.2026): the first picture of a video, read off the main thread. */
    void loadFirstFrame();
    void onFirstFrameLoaded();
    /** Shows the picture in the box; false for none, and the entry stays the line of a file. */
    bool showFirstFrame(const QImage& picture);
    Air::FileFacts facts() const;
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
    /** Send again was pressed once: the new transfer is an entry of its own. */
    bool resent = false;
    QElapsedTimer lastProgress;
    int lastHeight = -1;

    FileEntryParts::Preview* preview = nullptr;
    AirVoiceNote* voice = nullptr;
    QWidget* head = nullptr;
    QLabel* icon = nullptr;
    FileEntryParts::Name* name = nullptr;
    QLabel* size = nullptr;
    AirProgressBar* bar = nullptr;
    QLabel* note = nullptr;
    QWidget* actionsRow = nullptr;
    QHBoxLayout* actionsLayout = nullptr;
    QVector<Air::FileAction> shownActions;
    QVector<AirButton*> actionButtons;

    /** The photo shown, once its picture is read off the main thread. */
    QString previewPath;
    QFutureWatcher<QImage> previewLoad;
    /** KHANDAQ (parity 28.11.2026): the video whose first picture is being read, and its read. */
    QString framePath;
    QFutureWatcher<QImage> frameLoad;
    qint64 voiceLengthMs = -1;
    QString voicePath;
    /** Listen was pressed for the voice note before it was here: it plays when it comes. */
    bool playWhenHere = false;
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

    explicit OutgoingFileList(const QStringList& paths, QWidget* parent = nullptr);
    ~OutgoingFileList() override;

    /** What a screen reader says for the list: the name and the size of every file. */
    QString spokenText() const;

private:
    void restyle();

    struct Line
    {
        /** The glyph of a file; also of a photo whose picture does not come. */
        QLabel* glyph = nullptr;
        /** The picture of a photo, read off the main thread; none for other files. */
        FileEntryParts::Preview* picture = nullptr;
        QLabel* size = nullptr;
    };
    QVector<Line> lines;
    QLabel* more = nullptr;
    QString spoken;
};
