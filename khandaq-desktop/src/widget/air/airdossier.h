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

#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airconversation.h"
#include "src/widget/air/airpanels.h"

#include <QLocale>
#include <QPixmap>
#include <QTimer>
#include <QVector>
#include <QWidget>

class AirAttachmentsPanel;
class AirButton;
class AirPathPicture;
class AirTile;
class QBoxLayout;
class QLabel;
class QVBoxLayout;

/** Everything the dossier says about one person. */
struct AirDossierInfo
{
    QString name;
    QString statusMessage;
    int tone = 0;
    QPixmap photo;
    /** The 64 hexadecimal characters of the public key. */
    QString publicKey;
    /**
     * KHANDAQ (29.11.2026): their whole ID, 76 hexadecimal characters, once it is known, which Copy
     * puts then; empty while only the key is (DESIGN-contact-ids.md §2).
     */
    QString address;
    Air::LinkState link = Air::LinkState::None;
    /**
     * KHANDAQ (UX-1, 03.12.2026): the state of our own node. While it is not online
     * (Air::nodeOnline) nothing of the person's presence is known: the dossier shows no link
     * (head-and-field, "Our own node is off or connecting").
     */
    Air::NetworkState network = Air::NetworkState::Direct;
    /**
     * KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): the chat's muted_until and its own sound, which
     * the line under Mute notifications says (AirMuteMenu::stateText): "Muted until 18:30" as the
     * phones' dossiers do.
     */
    qint64 mutedUntil = 0;
    QString chatSound;
    /**
     * KHANDAQ (task 19C, CNT-12): our messages that have not reached the person yet, waiting or
     * failed (the tray), which Clear history takes too; its question says how many.
     */
    int waiting = 0;
    /** The date the key was verified on, as the interface writes dates; empty while it is not. */
    QString verifiedDate;
    /**
     * KHANDAQ (task 16, stage 3, part 2): the value of the row Wallpaper, the chat's own wallpaper by
     * the names of the row of Appearance, or Same as all chats (AirWallpaperPage::chatValueOf).
     */
    QString wallpaper;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 1): the chat's timer of auto-delete in
     * seconds (0, off), what the person is told under its row while our change is not confirmed
     * (section 11, rule 3), and when, in ms since 1970, `waiting` turns to `unsupported` (0, never).
     */
    qint64 autoDelete = 0;
    Air::AutoDelete::Notice autoDeleteNotice = Air::AutoDelete::Notice::None;
    qint64 autoDeleteNoticeTurnsAtMs = 0;
    /** The language of the interface, for sizes and what a screen reader says. */
    QLocale locale;
};

/**
 * The dossier of a person (screen 10): a fold panel over the conversation column with its sections
 * in two columns. KHANDAQ (task 19A, 03.12.2026): Link is the one place of how the person is
 * reached; no Last 24 hours, and the key shows once, under Key, which the key check points to.
 */
class AirDossier : public AirFoldPanel
{
    Q_OBJECT
public:
    explicit AirDossier(QWidget* parent);
    ~AirDossier() override;

    void setInfo(const AirDossierInfo& info);
    /**
     * KHANDAQ (parity MSG-14, 02.12.2026): the panel the "Attachments" button of the "Files"
     * section opens over the dossier, as on iOS; the chat tells it where its files come from.
     */
    AirAttachmentsPanel* attachments() const;
    /**
     * KHANDAQ (task 19C, CNT-12): what the question of Clear history says: the messages go from this
     * device only, and, when waiting is more than none, that many messages not sent yet will not
     * be sent.
     */
    static QString clearHistoryMessage(int waiting);

signals:
    void renameRequested();
    /**
     * KHANDAQ (task 19C, CNT-14): Mute notifications was clicked; the chat opens its menu, the one of
     * the list and of the bell (AirMuteMenu), at globalPos.
     */
    void notificationsMenuRequested(const QPoint& globalPos);
    /** KHANDAQ (task 31): Auto-delete messages was clicked; the chat opens its choices at globalPos. */
    void autoDeleteMenuRequested(const QPoint& globalPos);
    void verifiedChanged(bool verified);
    /** KHANDAQ (task 19C, CNT-12): Clear history was confirmed; the dossier is closing. */
    void clearHistoryRequested();
    /** KHANDAQ (task 16, stage 3, part 2): Wallpaper was clicked; the dossier is closing. */
    void wallpaperRequested();
    /** Remove was confirmed: the contact and the conversation go from this device. */
    void removeRequested();
    /** Block was confirmed: the key goes on the block list, then the contact is removed. */
    void blockRequested();
    /** A file of Attachments was opened; it is opened as from the transcript. */
    void fileOpenRequested(const QString& path);

protected:
    void arrange(int width) override;
    void aboutToFold() override;

private:
    QVBoxLayout* section(QBoxLayout* column, QLabel** title);
    void retranslate();
    void restyle();
    void showQr();
    /** KHANDAQ (10.12.2026): the line under Mute notifications, as things stand now. */
    void showMuteState();
    /** KHANDAQ (task 31): the value of Auto-delete messages and the notice under it. */
    void showAutoDelete();

    AirDossierInfo info;
    QBoxLayout* columns = nullptr;

    AirTile* tile = nullptr;
    QLabel* nameLabel = nullptr;
    QLabel* statusLabel = nullptr;
    AirButton* renameButton = nullptr;

    QLabel* linkTitle = nullptr;
    AirPathPicture* path = nullptr;
    QLabel* linkText = nullptr;

    QLabel* notifyTitle = nullptr;
    QLabel* noWake = nullptr;
    AirButton* muteButton = nullptr;
    QLabel* mutedNote = nullptr;
    /** The line says it again when a mute for a time ends, for which nothing else runs. */
    QTimer muteEnds;

    QLabel* autoDeleteTitle = nullptr;
    AirButton* autoDeleteButton = nullptr;
    QLabel* autoDeleteNote = nullptr;
    /** The notice says unsupported once waiting ran out, for which nothing else runs. */
    QTimer autoDeleteTurns;

    QLabel* wallpaperTitle = nullptr;
    AirButton* wallpaperButton = nullptr;

    QLabel* verifyTitle = nullptr;
    QLabel* verifyText = nullptr;
    AirButton* verifyButton = nullptr;
    QWidget* verifyBox = nullptr;
    QLabel* verifyMessage = nullptr;
    AirButton* matchButton = nullptr;

    QLabel* keyTitle = nullptr;
    QLabel* keyText = nullptr;
    AirButton* copyButton = nullptr;
    AirButton* qrButton = nullptr;
    /** KHANDAQ (29.11.2026): under Copy key, while their whole ID is not known. */
    QLabel* idLaterNote = nullptr;
    /** Copy says what it copied for a moment: a new info leaves that be. */
    bool copiedShown = false;
    void showCopyText();

    QLabel* filesTitle = nullptr;
    AirButton* attachmentsButton = nullptr;
    AirAttachmentsPanel* attachmentsPanel = nullptr;
    AirButton* clearButton = nullptr;

    AirButton* blockButton = nullptr;
    AirButton* removeButton = nullptr;
};
