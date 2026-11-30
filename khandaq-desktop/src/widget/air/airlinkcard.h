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

#include "src/model/links/links.h"
#include "src/widget/air/airpanels.h"

#include <functional>

class AirButton;
class AirLocal;
class Friend;
class FriendList;
class QLabel;
class ToxPk;

/**
 * KHANDAQ (links, task 11): the card a link opens (docs/LINKS.md §7), a panel that drops over the
 * list column as New contact does. A person's card is in one of six states: your own link, blocked,
 * a contact, our request on its way, their request waiting, or none of these; a group's card says
 * whether you are in it; a link that cannot be opened says why.
 *
 * The card never does anything by itself: each action goes only from a tap on its one button, and
 * the button that sends something is off from the tap until the app answers, so a second tap
 * sends nothing more. A card for the target on screen already is kept, not stacked.
 */
class AirLinkCard : public AirDropPanel
{
    Q_OBJECT
public:
    /** What the card asks about the profile; Widget answers. Keys come in upper case. */
    struct Lookup
    {
        std::function<QString()> ownPublicKey;
        /** The name we saved; the card shows it as the others see it. */
        std::function<QString()> ownName;
        /** Blocked, Friend, RequestSent, RequestReceived or None, the first that holds. */
        std::function<Links::Relation(const QString& publicKey)> personRelation;
        /** Member or None. */
        std::function<Links::Relation(const QString& groupKey)> groupRelation;
        /** The name the list shows for a contact or a group (cleaned), or empty for none. */
        std::function<QString(const QString& key)> localName;
    };

    AirLinkCard(Lookup lookup, QWidget* column, QWidget* parent);
    ~AirLinkCard() override;

    /**
     * What a person's key is to the profile, the first that holds (docs/LINKS.md §7): blocked; a
     * contact while the key is in the friend list (requestPending says our request is on its way);
     * their request waiting; none. A member a removed contact was met as, which AirLocal keeps
     * (memberOfContact), makes no contact: only the friend list does.
     */
    static Links::Relation personRelationOf(const ToxPk& publicKey, const AirLocal& local,
                                            FriendList& friends,
                                            const std::function<bool(const Friend&)>& requestPending);

    /** The card of a link that parsed. */
    void showLink(const Links::Link& link);
    /** The card of a link that did not: message is "damaged", "update" or "not_khandaq". */
    void showError(const QString& message);
    /** What the app knows changed: a request went or came, a block was lifted, a group joined. */
    void refresh();

    /** The public key whose request the card waits on, from the tap until Core answers. */
    QString awaitedKey() const;
    void requestSent(const QString& publicKey);
    void requestFailed(const QString& publicKey);
    void joinFailed();

    /** The link on the card; a refused one while the card says why. */
    const Links::Link& link() const;
    Links::Card card() const;
    /** "damaged", "update" or "not_khandaq" while the card says why a link did not open. */
    QString errorMessage() const;

signals:
    void addRequested(const QString& toxId);
    void unblockRequested(const QString& publicKey);
    void openChatRequested(const QString& publicKey);
    void acceptRequested(const QString& publicKey);
    void openGroupRequested(const QString& groupKey);
    void joinRequested(const QString& groupKey);
    /** "Enter an ID yourself", under a damaged link. */
    void enterIdRequested();
    /** "Download the new version", under a link for a newer app. */
    void updateRequested();

private:
    void retranslate();
    void restyle();
    void act();
    /** The card of the link for what the app knows now. */
    Links::Card currentCard() const;
    /** The name to show; fromLink when it is only the link's word for it. */
    QString shownName(const Links::Card& card, bool& fromLink) const;

    Lookup lookup;
    Links::Link shown;
    QString error;
    /** The tap was taken: the button stays off until the card's state changes or it failed. */
    bool busy = false;
    Links::CardState busyFrom = Links::CardState::NotContact;
    /** The key a request went to from this card: it is on its way even before the list knows. */
    QString sentKey;
    QString requestedKey;
    bool wholeIdShown = false;

    QLabel* nameLabel = nullptr;
    QLabel* hintLabel = nullptr;
    QLabel* keyLabel = nullptr;
    AirButton* showIdButton = nullptr;
    QLabel* wholeIdLabel = nullptr;
    QLabel* statusLabel = nullptr;
    QLabel* failureLabel = nullptr;
    AirButton* actionButton = nullptr;
};
