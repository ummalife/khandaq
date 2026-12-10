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

#include "notesform.h"

#include "src/chatlog/chatwidget.h"
#include "src/core/khandaqlimits.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airconversation.h"
#include "src/model/names/namerules.h"
#include "src/model/notes.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/chatformheader.h"
#include "src/widget/form/chatform.h"
#include "src/widget/translator.h"

#include <QAction>
#include <QDir>
#include <QFileDialog>
#include <QFileInfo>
#include <QRandomGenerator>
#include <QTimer>

#include <tuple>

NotesForm::NotesForm(const Core& core_, NotesChat& chat_, IChatLog& chatLog_,
                     NotesDispatcher& dispatcher_, DocumentCache& documentCache_,
                     SmileyPack& smileyPack_, Settings& settings_, Style& style_,
                     IMessageBoxManager& messageBoxManager_, FriendList& friendList_,
                     GroupList& groupList_)
    : GenericChatForm(core_, &chat_, chatLog_, dispatcher_, documentCache_, smileyPack_, settings_,
                      style_, messageBoxManager_, friendList_, groupList_)
    , chat{chat_}
    , dispatcher{dispatcher_}
{
    menu.addSeparator();
    // The edit itself is the form's (GenericChatForm::startEdit): the cross of the bar, a quote
    // taking its place, or Esc end it.
    editAction = menu.addAction(QString(), this, [this] { startEdit(menuNote); });
    deleteAction = menu.addAction(QString(), this, [this] { askToDelete(menuNote); });

    // Nobody to call and no dossier: a bookmark tile, the title and search.
    headWidget->setMode(ChatFormHeader::Mode::None);
    headWidget->setTile(QString(), 0, AirTile::Kind::Saved);
    headWidget->setNameEditable(false);
    // KHANDAQ (task 14, desktop part 2, G6): files and voice notes are kept as copies, as on the
    // phones; a picture pasted waits over the field as in a chat.
    takePastedImages();
    savedCopies = new Air::FileSteps(this);
    savingSaid = new QTimer(this);
    savingSaid->setSingleShot(true);
    savingSaid->setInterval(savingSaidAfterMs);
    connect(savingSaid, &QTimer::timeout, this, [this] {
        if (copiesRunning > 0) {
            AirToast::post(this, AirStrings::text(AirStrings::Text::SavedSaving));
        }
    });

    retranslateUi();
    Translator::registerHandler(std::bind(&NotesForm::retranslateUi, this), this);
}

NotesForm::~NotesForm()
{
    Translator::unregister(this);
}

void NotesForm::onAttachClicked()
{
    const QStringList paths =
        QFileDialog::getOpenFileNames(window(), AirStrings::text(AirStrings::Text::SavedTitle),
                                      QDir::homePath(), QString(), nullptr);
    offerFiles(paths);
}

void NotesForm::onPasteFiles(const QStringList& paths)
{
    offerFiles(paths);
}

void NotesForm::sendPreparedFiles(const QStringList& paths)
{
    saveFiles(paths, QString(), false);
}

void NotesForm::sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum)
{
    saveFiles(paths, caption, asAlbum);
}

void NotesForm::saveFiles(const QStringList& paths, const QString& caption, bool asAlbum)
{
    const QLocale locale = Translator::locale();
    const QString savedFolder = dispatcher.savedFolder();
    QStringList refusals;
    struct Going
    {
        QString path;
        QString name;
    };
    QVector<Going> going;
    qint64 needed = 0;
    for (const QString& path : paths) {
        const QFileInfo info(path);
        const QString fileName = info.fileName();
        if (!info.isFile() || !info.isReadable()) {
            refusals.append(
                AirStrings::text(AirStrings::Text::FileUnreadable).arg(Names::isolate(fileName)));
            continue;
        }
        const qint64 size = info.size();
        if (size <= 0) {
            refusals.append(
                AirStrings::text(AirStrings::Text::FileEmpty).arg(Names::isolate(fileName)));
            continue;
        }
        if (static_cast<quint64>(size) > KHANDAQ_MAX_FILE_TRANSFER_BYTES) {
            refusals.append(
                AirStrings::fileTooLargeText(fileName, size, Air::fileLimitShownBytes, locale));
            continue;
        }
        const qint64 freeBytes = Air::LargeFiles::freeBytesAt(savedFolder);
        if (!Air::LargeFiles::hasRoom(needed + size, freeBytes)) {
            refusals.append(AirStrings::fileNoSpaceText(
                fileName, Air::LargeFiles::freeSpaceNeeded(needed + size), freeBytes, locale));
            continue;
        }
        needed += size;
        going.append({path, fileName});
    }
    if (savedFolder.isEmpty()) {
        going.clear();
    }

    QStringList names;
    for (const Going& file : going) {
        names.append(file.name);
    }
    // KHANDAQ (DESIGN-forward-multi.md, G5 and G6): an album is kept as an album, under new ids.
    const Air::Album::Plan album = asAlbum ? Air::Album::plan(names, caption) : Air::Album::Plan();
    const bool grouped = album.itemIds.size() == going.size() && !going.isEmpty();
    for (int i = 0; i < going.size(); ++i) {
        const QString path = going.at(i).path;
        const QString name = grouped ? album.names.at(i) : going.at(i).name;
        QByteArray fileId = grouped ? album.itemIds.at(i) : QByteArray();
        if (fileId.isEmpty()) {
            fileId.resize(32);
            auto* const words = reinterpret_cast<quint32*>(fileId.data());
            QRandomGenerator::system()->fillRange(words, fileId.size() / 4);
        }
        ++copiesAsked;
        ++copiesRunning;
        if (!savingSaid->isActive() && copiesRunning == 1) {
            savingSaid->start();
        }
        const QString folder = savedFolder;
        savedCopies->read([this, folder, path, name, fileId]() -> Air::FileSteps::Finish {
            const QString copy = Air::copyIntoFolder(folder, name, path);
            const qint64 size = copy.isEmpty() ? -1 : QFileInfo(copy).size();
            return [this, copy, name, size, fileId] {
                if (!copy.isEmpty()) {
                    dispatcher.addFile(name, copy, size, fileId);
                }
                copyEnded(!copy.isEmpty());
            };
        });
    }
    // The words come after the files, as the caption of the album, or as a note of their own.
    const QString words = caption.trimmed();
    if (!words.isEmpty()) {
        savedCopies->then([this, words] { dispatcher.sendMessage(false, words); });
    }
    if (!going.isEmpty()) {
        personSent();
    }
    sayFilesNotSent(refusals);
}

void NotesForm::copyEnded(bool kept)
{
    --copiesRunning;
    if (!kept) {
        ++copiesFailed;
    }
    if (copiesRunning > 0) {
        return;
    }
    savingSaid->stop();
    if (copiesFailed > 0) {
        AirToast::post(this, AirStrings::text(AirStrings::Text::SavedFilesFailed)
                                 .arg(copiesFailed)
                                 .arg(copiesAsked));
    }
    copiesAsked = 0;
    copiesFailed = 0;
}

void NotesForm::onScreenshotClicked() {}

void NotesForm::prepareChatMenu(QPoint globalPos)
{
    ChatLogIdx idx{0};
    const bool onNote = chatWidget->entryAtGlobalPos(globalPos, idx) && dispatcher.hasNote(idx);
    // KHANDAQ (G6): a note that keeps a file has no words to edit.
    editAction->setVisible(onNote && !dispatcher.isFileNote(idx));
    deleteAction->setVisible(onNote);
    if (onNote) {
        menuNote = idx;
    }
}

void NotesForm::askToDelete(ChatLogIdx idx)
{
    if (!dispatcher.hasNote(idx)) {
        return;
    }
    AirDialog::confirm(this, AirStrings::text(AirStrings::Text::NoteDeleteTitle),
                       AirStrings::text(AirStrings::Text::NoteDeleteMessage),
                       AirStrings::text(AirStrings::Text::Delete), AirDialog::Verb::Danger,
                       [this, idx] {
                           // The note being edited goes, and the edit with it.
                           if (isEditing() && editedEntry() == idx) {
                               endEdit();
                           }
                           chatWidget->clearSelection();
                           dispatcher.removeNote(idx);
                       });
}

void NotesForm::deleteAllNotes()
{
    deleteEntries(dispatcher.noteIndexes(), false);
}

bool NotesForm::editsFromMenu(ChatLogIdx idx) const
{
    return dispatcher.hasNote(idx) && !dispatcher.isFileNote(idx);
}

void NotesForm::deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone)
{
    std::ignore = everyone;
    chatWidget->clearSelection();
    for (const ChatLogIdx idx : entries) {
        // The note being edited goes, and the edit with it.
        if (isEditing() && editedEntry() == idx) {
            endEdit();
        }
        dispatcher.removeNote(idx);
    }
}

Air::ForwardWhere NotesForm::forwardsFrom() const
{
    return Air::ForwardWhere::Saved;
}

QString NotesForm::forwardRefusal(bool withFiles) const
{
    std::ignore = withFiles;
    return QString();
}

QString NotesForm::deleteNotice() const
{
    return AirStrings::text(AirStrings::Text::NoteDeleteMessage);
}

QString NotesForm::editableWords(ChatLogIdx idx) const
{
    return dispatcher.editableText(idx);
}

bool NotesForm::saveEdit(ChatLogIdx idx, const QString& field)
{
    QString words = field;
    const bool isAction = words.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive);
    if (isAction) {
        words.remove(0, ChatForm::ACTION_PREFIX.length());
    }
    if (words.trimmed().isEmpty()) {
        return false;
    }
    dispatcher.editNote(idx, isAction, words);
    return true;
}

void NotesForm::retranslateUi()
{
    chat.setName(AirStrings::text(AirStrings::Text::SavedTitle));
    setName(chat.getDisplayedName());
    const Air::ComposeHint hint = Air::ComposeHint::make(true, true);
    composer->setHint(AirStrings::composeHintText(hint), hint.dot);
    editAction->setText(AirStrings::text(AirStrings::Text::NoteEdit));
    deleteAction->setText(AirStrings::text(AirStrings::Text::NoteDelete));
}
