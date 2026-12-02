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

#include "src/model/air/airgroup.h"
#include "src/model/air/airqr.h"
#include "src/widget/air/airpanels.h"

#include <functional>

class AirButton;
class AirInviteList;
class AirQrButton;
class AirRadioRow;
class AirSecretField;
class AirTextField;
class QLabel;

/**
 * New group (E15, desktop): one panel that drops from under the Air band over the list column, as
 * New contact does. The name (one line, up to 48 bytes, which cannot change later), who can join
 * (By invitation only, or Open to anyone with the group key, chosen at first), each with what it
 * means, the contacts online to invite, and Create group with the reason it waits. Joining a group
 * by its key is the other page of the same panel, behind a quiet link: creating and joining are
 * found in one place.
 */
class AirNewGroup : public AirDropPanel
{
    Q_OBJECT
public:
    /** What the panel asks about the profile; Widget answers. Keys come in upper case. */
    struct Lookup
    {
        std::function<QVector<Air::InviteCandidate>()> candidates;
        /** Whether the group with this key is in the list already. */
        std::function<bool(const QString& groupKey)> hasGroup;
        /**
         * KHANDAQ (parity GRP-05): whether the group with this key refused our password and takes
         * another (Core::groupTakesPassword): it can be joined again though it is in the list.
         */
        std::function<bool(const QString& groupKey)> asksPassword;
    };

    AirNewGroup(Lookup lookup, QWidget* column, QWidget* parent,
                Air::QrDecode qrDecode = Air::qrDecode());
    ~AirNewGroup() override;

    /** Opens on a fresh New group; a contact's key chooses them for the invitations. */
    void openCreate(const QString& inviteKey = QString());
    /**
     * Opens on joining by key; a non-empty text goes into the key field as if pasted. The keyboard
     * goes to the password when that group refused ours, and to the key otherwise.
     */
    void openJoin(const QString& text = QString());
    /** The contacts or their presence changed: the invitation list follows while it is open. */
    void refreshCandidates();
    /** toxcore did not create the group: the form stays as it was, with the reason. */
    void createFailed();
    /** toxcore did not take the key: the page stays, with the reason. */
    void joinFailed();

signals:
    void createRequested(const QString& name, Air::GroupPrivacy privacy,
                         const QVector<Air::InviteCandidate>& invited);
    /** The password is cleaned, and empty for none. */
    void joinRequested(const QString& groupKey, const QString& password);
    void openGroupRequested(const QString& groupKey);
    /** KHANDAQ (parity CNT-03): a QR code of a person, a link or an ID: not for the form. */
    void personCodeFound(const Air::QrOutcome& outcome);

protected:
    void aboutToFold() override;

private:
    enum class Page
    {
        Create,
        Join,
    };

    void showPage(Page page);
    void resetCreate();
    void resetJoin();
    void retranslate();
    void restyle();
    void refreshCreate();
    void refreshJoin();
    void create();
    void join();
    /** KHANDAQ (parity CNT-03): a group goes into the key field, as if pasted. */
    void takeCode(const Air::QrOutcome& outcome);
    void letGoOfCode();
    QString groupKey() const;
    /** KHANDAQ (parity GRP-05): whether the key in the field is of a group that asks a password. */
    bool asksPassword() const;
    void focusFirst();

    Lookup lookup;
    Page page = Page::Create;

    QWidget* createPage = nullptr;
    QLabel* nameLabel = nullptr;
    AirTextField* nameField = nullptr;
    QLabel* nameNote = nullptr;
    QLabel* privacyLabel = nullptr;
    AirRadioRow* inviteOnlyRow = nullptr;
    AirRadioRow* openRow = nullptr;
    QLabel* inviteLabel = nullptr;
    QLabel* inviteNote = nullptr;
    AirInviteList* inviteList = nullptr;
    QLabel* createError = nullptr;
    AirButton* createButton = nullptr;
    QLabel* createWhy = nullptr;
    AirButton* joinLink = nullptr;

    QWidget* joinPage = nullptr;
    QLabel* keyLabel = nullptr;
    AirTextField* keyField = nullptr;
    AirQrButton* qrButton = nullptr;
    /** KHANDAQ (parity CNT-03): that a picture is being read, or what it did not give. */
    QLabel* qrNote = nullptr;
    QLabel* keyNote = nullptr;
    QLabel* alreadyLabel = nullptr;
    AirButton* openButton = nullptr;
    /** KHANDAQ (parity GRP-05): the password of the group, when the founder set one. */
    QWidget* passwordBox = nullptr;
    QLabel* passwordLabel = nullptr;
    AirSecretField* passwordField = nullptr;
    QLabel* passwordNote = nullptr;
    QLabel* joinError = nullptr;
    AirButton* joinButton = nullptr;
    QLabel* joinWhy = nullptr;
    AirButton* createLink = nullptr;
};
