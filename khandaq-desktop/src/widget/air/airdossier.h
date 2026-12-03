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

#include "src/model/air/airconversation.h"
#include "src/widget/air/airpanels.h"

#include <QLocale>
#include <QPixmap>
#include <QVector>
#include <QWidget>

class AirAttachmentsPanel;
class AirButton;
class AirDayStrip;
class AirPathPicture;
class AirSwitch;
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
    Air::DayStrip strip;
    bool liveNow = false;
    /**
     * KHANDAQ (UX-1, 03.12.2026): the state of our own node. While it is not online
     * (Air::nodeOnline) nothing of the person's presence is known: the dossier shows no link and
     * nobody online now on the day strip (head-and-field, "Our own node is off or connecting").
     */
    Air::NetworkState network = Air::NetworkState::Direct;
    bool hasBest = false;
    int bestFrom = 0;
    int bestTo = 0;
    bool muted = false;
    /** The date the key was verified on, as the interface writes dates; empty while it is not. */
    QString verifiedDate;
    /** The language of the interface, for sizes and what a screen reader says. */
    QLocale locale;
};

/**
 * The dossier of a person (screen 10): a fold panel over the conversation column with its sections
 * in two columns.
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

signals:
    void renameRequested();
    void muteChanged(bool muted);
    void verifiedChanged(bool verified);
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

    AirDossierInfo info;
    QBoxLayout* columns = nullptr;

    AirTile* tile = nullptr;
    QLabel* nameLabel = nullptr;
    QLabel* statusLabel = nullptr;
    AirButton* renameButton = nullptr;

    QLabel* linkTitle = nullptr;
    AirPathPicture* path = nullptr;
    QLabel* linkText = nullptr;

    QLabel* dayTitle = nullptr;
    AirDayStrip* strip = nullptr;
    QWidget* axis = nullptr;
    QLabel* bestText = nullptr;
    QLabel* dayNote = nullptr;

    QLabel* notifyTitle = nullptr;
    QLabel* noWake = nullptr;
    QLabel* muteLabel = nullptr;
    AirSwitch* muteSwitch = nullptr;
    QLabel* mutedNote = nullptr;

    QLabel* verifyTitle = nullptr;
    QLabel* verifyText = nullptr;
    AirButton* verifyButton = nullptr;
    QWidget* verifyBox = nullptr;
    QLabel* verifyMessage = nullptr;
    QLabel* verifyKey = nullptr;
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

    AirButton* blockButton = nullptr;
    AirButton* removeButton = nullptr;
};
