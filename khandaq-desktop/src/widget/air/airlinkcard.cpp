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

#include "airlinkcard.h"

#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/air/airconversation.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QBoxLayout>
#include <QLabel>
#include <QStyle>

#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

QLabel* makeLabel(TextRole role, Color color, QWidget* parent, const char* name)
{
    auto* const label = new QLabel(parent);
    label->setObjectName(QLatin1String(name));
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    label->setFont(air().font(role));
    AirPaint::textColor(label, air().color(color));
    return label;
}

/** The status line of a card, when it has one. */
bool statusOf(Links::CardState state, Text& text)
{
    switch (state) {
    case Links::CardState::Self:
        text = Text::LinkSelf;
        return true;
    case Links::CardState::Blocked:
        text = Text::LinkBlocked;
        return true;
    case Links::CardState::RequestSent:
        text = Text::LinkRequestSent;
        return true;
    case Links::CardState::RequestReceived:
        text = Text::LinkRequestReceived;
        return true;
    case Links::CardState::Contact:
    case Links::CardState::NotContact:
    case Links::CardState::Member:
    case Links::CardState::NotMember:
        break;
    }
    return false;
}

/**
 * The words of the action of a card in its state (docs/LINKS.md, the contact card): the chat of a
 * contact opens on Send a message, that of a person our request waits for on Open chat.
 */
Text actionText(Links::Action action, Links::CardState state)
{
    switch (action) {
    case Links::Action::Unblock:
        return Text::Unblock;
    case Links::Action::OpenChat:
        return state == Links::CardState::Contact ? Text::LinkSendMessage : Text::NcOpenChat;
    case Links::Action::AcceptRequest:
        return Text::LinkAcceptRequest;
    case Links::Action::AddContact:
        return Text::LinkAddContact;
    case Links::Action::OpenGroup:
        return Text::JoinOpen;
    case Links::Action::JoinGroup:
        return Text::LinkJoinGroup;
    }
    return Text::LinkAddContact;
}
} // namespace

AirLinkCard::AirLinkCard(Lookup lookup_, QWidget* column_, QWidget* parent)
    : AirDropPanel(column_, parent)
    , lookup{std::move(lookup_)}
{
    setObjectName(QStringLiteral("linkCard"));
    closer()->setObjectName(QStringLiteral("linkCardClose"));
    QWidget* const sheetWidget = page();
    QVBoxLayout* const sheet = pageLayout();

    auto* const body = new QVBoxLayout();
    body->setSpacing(Space::s8);
    nameLabel = makeLabel(TextRole::Heading, Color::Ink, sheetWidget, "linkCardName");
    hintLabel = makeLabel(TextRole::Caption, Color::Ink3, sheetWidget, "linkCardHint");
    keyLabel = makeLabel(TextRole::Mono, Color::Ink2, sheetWidget, "linkCardKey");
    // A key reads from the left in every language.
    keyLabel->setLayoutDirection(Qt::LeftToRight);
    showIdButton = new AirButton(AirButton::Kind::Quiet, sheetWidget);
    showIdButton->setObjectName(QStringLiteral("linkCardShowId"));
    wholeIdLabel = makeLabel(TextRole::Mono, Color::Ink2, sheetWidget, "linkCardWholeId");
    wholeIdLabel->setWordWrap(false);
    wholeIdLabel->setTextInteractionFlags(Qt::TextSelectableByMouse);
    wholeIdLabel->setLayoutDirection(Qt::LeftToRight);
    wholeIdLabel->hide();
    statusLabel = makeLabel(TextRole::Body, Color::Ink2, sheetWidget, "linkCardStatus");
    failureLabel = makeLabel(TextRole::Caption, Color::Danger, sheetWidget, "linkCardFailure");
    failureLabel->hide();
    actionButton = new AirButton(AirButton::Kind::Ink, sheetWidget);
    actionButton->setObjectName(QStringLiteral("linkCardAction"));

    body->addWidget(nameLabel);
    body->addWidget(hintLabel);
    body->addWidget(keyLabel);
    body->addWidget(showIdButton, 0, Qt::AlignLeading);
    body->addWidget(wholeIdLabel, 0, Qt::AlignLeading);
    body->addSpacing(Space::s4);
    body->addWidget(statusLabel);
    body->addWidget(failureLabel);
    body->addWidget(actionButton, 0, Qt::AlignLeading);
    sheet->addLayout(body);
    sheet->addStretch(1);

    connect(showIdButton, &AirButton::clicked, this, [this] {
        wholeIdShown = true;
        refresh();
    });
    connect(actionButton, &AirButton::clicked, this, &AirLinkCard::act);

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirLinkCard::restyle);
    Translator::registerHandler(std::bind(&AirLinkCard::retranslate, this), this);
    restyle();
    retranslate();
}

AirLinkCard::~AirLinkCard()
{
    Translator::unregister(this);
}

Links::Relation AirLinkCard::personRelationOf(const ToxPk& publicKey, const AirLocal& local,
                                              FriendList& friends,
                                              const std::function<bool(const Friend&)>& requestPending)
{
    if (local.isBlocked(publicKey)) {
        return Links::Relation::Blocked;
    }
    if (const Friend* const frnd = friends.findFriend(publicKey)) {
        return requestPending && requestPending(*frnd) ? Links::Relation::RequestSent
                                                       : Links::Relation::Friend;
    }
    return local.hasRequest(publicKey) ? Links::Relation::RequestReceived : Links::Relation::None;
}

void AirLinkCard::showLink(const Links::Link& link)
{
    // The card on screen for the same person or group stays as it is, a tap on its way included.
    const bool same = isOpen() && error.isEmpty() && shown.ok && shown.kind == link.kind
                      && shown.key() == link.key();
    if (!same) {
        busy = false;
        wholeIdShown = false;
        failureLabel->hide();
    }
    // A newer hint, or a nospam that changed, still counts: the last link opened is the one shown.
    shown = link;
    error.clear();
    refresh();
    unfold();
}

void AirLinkCard::showError(const QString& message)
{
    shown = Links::Link();
    error = message;
    busy = false;
    wholeIdShown = false;
    failureLabel->hide();
    refresh();
    unfold();
}

QString AirLinkCard::awaitedKey() const
{
    const bool asked = busyFrom == Links::CardState::NotContact
                       || busyFrom == Links::CardState::RequestReceived;
    return busy && asked ? requestedKey : QString();
}

void AirLinkCard::requestSent(const QString& publicKey)
{
    if (!busy || publicKey.compare(requestedKey, Qt::CaseInsensitive) != 0) {
        return;
    }
    sentKey = requestedKey;
    busy = false;
    refresh();
}

void AirLinkCard::requestFailed(const QString& publicKey)
{
    if (!busy || publicKey.compare(requestedKey, Qt::CaseInsensitive) != 0) {
        return;
    }
    busy = false;
    requestedKey.clear();
    const QString why = AirStrings::text(busyFrom == Links::CardState::RequestReceived
                                             ? Text::RequestAcceptFailed
                                             : Text::NcSendFailed);
    // Said where the tap was; with the card folded away, over the window, as New contact does.
    if (!isOpen()) {
        AirDialog::notice(parentWidget(), AirStrings::text(Text::ErrorAddContactTitle), why);
        return;
    }
    failureLabel->setText(why);
    failureLabel->show();
    refresh();
}

void AirLinkCard::joinFailed()
{
    if (!busy || busyFrom != Links::CardState::NotMember) {
        return;
    }
    busy = false;
    failureLabel->setText(AirStrings::text(Text::InviteJoinFailed));
    failureLabel->show();
    refresh();
}

const Links::Link& AirLinkCard::link() const
{
    return shown;
}

Links::Card AirLinkCard::card() const
{
    return currentCard();
}

QString AirLinkCard::errorMessage() const
{
    return error;
}

Links::Card AirLinkCard::currentCard() const
{
    if (shown.isGroup()) {
        return Links::groupCard(lookup.groupRelation ? lookup.groupRelation(shown.groupKey)
                                                     : Links::Relation::None);
    }
    const QString own = lookup.ownPublicKey ? lookup.ownPublicKey().toUpper() : QString();
    if (!own.isEmpty() && shown.publicKey == own) {
        return Links::contactCard(Links::Relation::Self);
    }
    Links::Relation relation =
        lookup.personRelation ? lookup.personRelation(shown.publicKey) : Links::Relation::None;
    // The request went from this card: it is on its way, even before the list shows the person.
    if (relation == Links::Relation::None && !sentKey.isEmpty()
        && sentKey.compare(shown.publicKey, Qt::CaseInsensitive) == 0) {
        relation = Links::Relation::RequestSent;
    }
    return Links::contactCard(relation);
}

QString AirLinkCard::shownName(const Links::Card& card, bool& fromLink) const
{
    QString name;
    if (card.nameFrom == Links::NameFrom::Own) {
        // KHANDAQ (names, 01.12.2026): our name as the others see it (docs/NAMES.md §3.5).
        name = lookup.ownName ? Names::sanitizeIncomingName(lookup.ownName()) : QString();
    } else if (card.nameFrom == Links::NameFrom::Local) {
        name = lookup.localName ? lookup.localName(shown.key()) : QString();
        // The label the list calls a contact with no name by ("Contact #A1B2C3", or the end of
        // their key before the name rules) is no name: the link's may show (NAMES.md §5.2).
        if (shown.isPerson() && Names::keptNameIsNone(name, shown.key())) {
            name.clear();
        }
    }
    // Only a name the profile does not know is taken from the link, and said to be from it: the
    // name rules cleaned it (Links::cleanPersonName, Links::cleanGroupName).
    fromLink = name.isEmpty() && !shown.displayName.isEmpty();
    name = fromLink ? shown.displayName : name;
    // A group's name is display-safe whoever gives it (NAMES.md §8).
    return shown.isGroup() ? Names::sanitizeDisplayText(name) : name;
}

void AirLinkCard::refresh()
{
    if (!error.isEmpty()) {
        setTitle(AirStrings::text(Text::LinkErrorTitle));
        nameLabel->hide();
        hintLabel->hide();
        keyLabel->hide();
        showIdButton->hide();
        wholeIdLabel->hide();
        const bool damaged = error == QLatin1String("damaged");
        const bool update = error == QLatin1String("update");
        statusLabel->setText(AirStrings::text(damaged  ? Text::LinkDamaged
                                              : update ? Text::LinkUpdate
                                                       : Text::LinkNotKhandaq));
        statusLabel->show();
        actionButton->setVisible(damaged || update);
        actionButton->setEnabled(true);
        actionButton->setText(AirStrings::text(damaged ? Text::LinkEnterId : Text::LinkGetUpdate));
        actionButton->updateGeometry();
        place();
        return;
    }
    if (!shown.ok) {
        return;
    }
    const Links::Card now = currentCard();
    // The state the tap was for is gone (the request went, the group joined): the button is free.
    if (busy && now.state != busyFrom) {
        busy = false;
    }
    setTitle(AirStrings::text(shown.isGroup() ? Text::LinkGroupCardTitle : Text::LinkCardTitle));

    bool fromLink = false;
    const QString name = shownName(now, fromLink);
    // KHANDAQ (names, 01.12.2026): a name in its own direction (NAMES.md §6.2).
    nameLabel->setText(name.isEmpty()
                           ? AirStrings::text(shown.isGroup() ? Text::LinkGroupFallback
                                                              : Text::LinkContactFallback)
                                 .arg(shown.label)
                           : Names::isolate(name));
    nameLabel->setAlignment(QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft));
    nameLabel->show();
    hintLabel->setVisible(fromLink);
    keyLabel->setText(shown.label);
    keyLabel->show();
    showIdButton->setVisible(!wholeIdShown);
    const QString whole = shown.isGroup() ? shown.groupKey : shown.toxId;
    wholeIdLabel->setText(Air::keyLines(whole));
    wholeIdLabel->setAccessibleDescription(Air::keyGroups(whole).join(QLatin1Char(' ')));
    wholeIdLabel->setVisible(wholeIdShown);

    Text status = Text::LinkSelf;
    const bool hasStatus = statusOf(now.state, status);
    statusLabel->setVisible(hasStatus);
    if (hasStatus) {
        statusLabel->setText(AirStrings::text(status));
    }
    if (now.actions.isEmpty()) {
        actionButton->hide();
    } else {
        actionButton->setText(AirStrings::text(actionText(now.actions.first(), now.state)));
        actionButton->setEnabled(!busy);
        actionButton->show();
        actionButton->updateGeometry();
    }
    if (now.state != busyFrom) {
        failureLabel->hide();
    }
    place();
}

void AirLinkCard::act()
{
    // Only a tap gets here; a tap while the last one is on its way does nothing.
    if (busy) {
        return;
    }
    if (!error.isEmpty()) {
        close();
        if (error == QLatin1String("damaged")) {
            emit enterIdRequested();
        } else if (error == QLatin1String("update")) {
            emit updateRequested();
        }
        return;
    }
    if (!shown.ok) {
        return;
    }
    const Links::Card now = currentCard();
    if (now.actions.isEmpty()) {
        return;
    }
    failureLabel->hide();
    const QString key = shown.key();
    switch (now.actions.first()) {
    case Links::Action::AddContact:
        busy = true;
        busyFrom = now.state;
        requestedKey = shown.publicKey;
        actionButton->setEnabled(false);
        emit addRequested(shown.toxId);
        return;
    case Links::Action::JoinGroup:
        busy = true;
        busyFrom = now.state;
        actionButton->setEnabled(false);
        emit joinRequested(key);
        return;
    case Links::Action::Unblock:
        // Unblock does not add: the card turns to Add to contacts, for one more tap.
        emit unblockRequested(key);
        refresh();
        return;
    case Links::Action::AcceptRequest:
        busy = true;
        busyFrom = now.state;
        requestedKey = shown.publicKey;
        actionButton->setEnabled(false);
        emit acceptRequested(key);
        return;
    case Links::Action::OpenChat:
        close();
        emit openChatRequested(key);
        return;
    case Links::Action::OpenGroup:
        close();
        emit openGroupRequested(key);
        return;
    }
}

void AirLinkCard::retranslate()
{
    hintLabel->setText(AirStrings::text(Text::LinkNameFromLink));
    showIdButton->setText(AirStrings::text(Text::LinkShowWholeId));
    showIdButton->updateGeometry();
    refresh();
}

void AirLinkCard::restyle()
{
    const struct
    {
        // cppcheck-suppress uninitMemberVarNoCtor
        QLabel* label;
        TextRole role;
        Color color;
    } texts[] = {
        {nameLabel, TextRole::Heading, Color::Ink},
        {hintLabel, TextRole::Caption, Color::Ink3},
        {keyLabel, TextRole::Mono, Color::Ink2},
        {wholeIdLabel, TextRole::Mono, Color::Ink2},
        {statusLabel, TextRole::Body, Color::Ink2},
        {failureLabel, TextRole::Caption, Color::Danger},
    };
    for (const auto& text : texts) {
        text.label->setFont(air().font(text.role));
        AirPaint::textColor(text.label, air().color(text.color));
    }
    update();
}
