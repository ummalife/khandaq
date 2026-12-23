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

#include "airgroupsetup.h"

#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airgroupsettings.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
#include <QPointer>
#include <QStyle>
#include <QTextEdit>
#include <QVBoxLayout>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

QLabel* makeLabel(TextRole role, Color color, QWidget* parent)
{
    auto* const label = new QLabel(parent);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    label->setFont(air().font(role));
    AirPaint::textColor(label, air().color(color));
    return label;
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): whether History for new members is offered: to the founder of
 * a group whose chat id is known, never for Khandaq Community.
 */
bool offersHistory(const AirGroupSetupInfo& setup)
{
    return !setup.community && !setup.groupChatId.isEmpty()
           && Air::NewMemberHistorySetting::offered(setup.groupChatId, setup.founder);
}

QString voiceText(Air::GroupVoice voice)
{
    switch (voice) {
    case Air::GroupVoice::Moderators:
        return AirStrings::text(Text::GroupVoiceModerators);
    case Air::GroupVoice::Founder:
        return AirStrings::text(Text::GroupVoiceFounder);
    case Air::GroupVoice::All:
        break;
    }
    return AirStrings::text(Text::GroupVoiceAll);
}
} // namespace

bool AirGroupPasswordPrompt::canJoin(const QString& typed, Kind kind)
{
    if (!Air::groupPasswordFits(typed)) {
        return false;
    }
    return kind == Kind::Invitation || !Air::cleanGroupPassword(typed).isEmpty();
}

AirDialog* AirGroupPasswordPrompt::ask(QWidget* anchor, Kind kind,
                                       std::function<void(const QString& typed)> onJoin)
{
    auto* const content = new QWidget;
    auto* const column = new QVBoxLayout(content);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s6);
    auto* const field = new AirSecretField(content);
    field->setObjectName(QStringLiteral("groupPasswordPromptField"));
    field->setPlaceholder(AirStrings::text(Text::JoinPasswordHint));
    field->edit()->setAccessibleName(AirStrings::text(Text::GroupPassword));
    auto* const note = makeLabel(TextRole::Caption, Color::Danger, content);
    note->setObjectName(QStringLiteral("groupPasswordPromptNote"));
    note->setText(AirStrings::text(Text::GroupPasswordTooLong));
    note->hide();
    column->addWidget(field);
    column->addWidget(note);
    const QPointer<AirSecretField> typed(field);
    AirDialog* const dialog = AirDialog::confirm(
        anchor,
        AirStrings::text(kind == Kind::Invitation ? Text::InviteJoinPassword
                                                  : Text::GroupEnterPassword),
        kind == Kind::EnterAsNewMember ? AirStrings::text(Text::GroupRejoinNewMember) : QString(),
        AirStrings::text(Text::InviteJoin), AirDialog::Verb::Ink,
        [typed, kind, onJoin] {
            AirSecretField* const shown = typed.data();
            if (shown && canJoin(shown->text(), kind) && onJoin) {
                onJoin(shown->text());
            }
        });
    if (!dialog) {
        delete content;
        return nullptr;
    }
    dialog->setContent(content);
    dialog->setVerbEnabled(canJoin(QString(), kind));
    QObject::connect(field, &AirSecretField::changed, dialog, [dialog, field, note, kind] {
        const bool fits = Air::groupPasswordFits(field->text());
        field->setInvalid(!fits);
        if (note->isHidden() != fits) {
            note->setVisible(!fits);
            dialog->contentChanged();
        }
        dialog->setVerbEnabled(canJoin(field->text(), kind));
    });
    QObject::connect(field, &AirSecretField::submitted, dialog, [dialog, field, kind] {
        if (canJoin(field->text(), kind)) {
            dialog->accept();
        } else {
            field->shake();
        }
    });
    field->edit()->setFocus(Qt::OtherFocusReason);
    return dialog;
}

AirGroupSetup::AirGroupSetup(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("groupSetup"));
    auto* const sections = new QVBoxLayout(this);
    sections->setContentsMargins(0, 0, 0, 0);
    sections->setSpacing(Space::s16);

    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6): the password and the member limit come
    // first, right after Who can join, which the dossier puts over these.
    QVBoxLayout* body = section(&passwordBox, &passwordTitle);
    passwordText = makeLabel(TextRole::Body, Color::Ink, passwordBox);
    passwordText->setObjectName(QStringLiteral("groupPassword"));
    passwordWaits = makeLabel(TextRole::Caption, Color::Ink2, passwordBox);
    passwordWaits->setObjectName(QStringLiteral("groupPasswordWaits"));
    passwordField = new AirSecretField(passwordBox);
    passwordField->setObjectName(QStringLiteral("groupPasswordField"));
    passwordNote = makeLabel(TextRole::Caption, Color::Ink2, passwordBox);
    passwordNote->setObjectName(QStringLiteral("groupPasswordNote"));
    auto* const passwordActions = new QHBoxLayout();
    passwordActions->setSpacing(Space::s8);
    passwordSave = new AirButton(AirButton::Kind::Plain, passwordBox);
    passwordSave->setObjectName(QStringLiteral("groupPasswordSave"));
    passwordRemove = new AirButton(AirButton::Kind::Quiet, passwordBox);
    passwordRemove->setObjectName(QStringLiteral("groupPasswordRemove"));
    passwordEnter = new AirButton(AirButton::Kind::Plain, passwordBox);
    passwordEnter->setObjectName(QStringLiteral("groupPasswordEnter"));
    passwordActions->addWidget(passwordSave);
    passwordActions->addWidget(passwordRemove);
    passwordActions->addWidget(passwordEnter);
    passwordActions->addStretch();
    body->addWidget(passwordText);
    body->addWidget(passwordWaits);
    body->addWidget(passwordField);
    body->addWidget(passwordNote);
    body->addLayout(passwordActions);

    body = section(&limitBox, &limitTitle);
    limitText = makeLabel(TextRole::Body, Color::Ink, limitBox);
    limitText->setObjectName(QStringLiteral("groupLimit"));
    limitField = new AirTextField(AirTextField::Kind::Line, limitBox);
    limitField->setObjectName(QStringLiteral("groupLimitField"));
    limitNote = makeLabel(TextRole::Caption, Color::Ink2, limitBox);
    limitNote->setObjectName(QStringLiteral("groupLimitNote"));
    limitSave = new AirButton(AirButton::Kind::Plain, limitBox);
    limitSave->setObjectName(QStringLiteral("groupLimitSave"));
    body->addWidget(limitText);
    body->addWidget(limitField);
    body->addWidget(limitNote);
    body->addWidget(limitSave, 0, Qt::AlignLeading);

    body = section(&writeBox, &writeTitle);
    writeText = makeLabel(TextRole::Body, Color::Ink, writeBox);
    writeText->setObjectName(QStringLiteral("groupVoice"));
    allRow = new AirRadioRow(writeBox);
    allRow->setObjectName(QStringLiteral("groupVoiceAll"));
    moderatorsRow = new AirRadioRow(writeBox);
    moderatorsRow->setObjectName(QStringLiteral("groupVoiceModerators"));
    founderRow = new AirRadioRow(writeBox);
    founderRow->setObjectName(QStringLiteral("groupVoiceFounder"));
    body->addWidget(writeText);
    body->addWidget(allRow);
    body->addWidget(moderatorsRow);
    body->addWidget(founderRow);

    lockBox = new QWidget(this);
    auto* const lockLayout = new QHBoxLayout(lockBox);
    lockLayout->setContentsMargins(0, 0, 0, 0);
    lockLabel = makeLabel(TextRole::Body, Color::Ink, lockBox);
    lockSwitch = new AirSwitch(lockBox);
    lockSwitch->setObjectName(QStringLiteral("groupTopicLock"));
    lockLayout->addWidget(lockLabel, 1);
    lockLayout->addWidget(lockSwitch);
    sections->addWidget(lockBox);

    // KHANDAQ (inbox #137, 04.12.2026): History for new members, the two choices and the note of
    // the one shown under them.
    body = section(&historyBox, &historyTitle);
    historyVisibleRow = new AirRadioRow(historyBox);
    historyVisibleRow->setObjectName(QStringLiteral("groupHistoryVisible"));
    historyHiddenRow = new AirRadioRow(historyBox);
    historyHiddenRow->setObjectName(QStringLiteral("groupHistoryHidden"));
    historyNote = makeLabel(TextRole::Caption, Color::Ink2, historyBox);
    historyNote->setObjectName(QStringLiteral("groupHistoryNote"));
    body->addWidget(historyVisibleRow);
    body->addWidget(historyHiddenRow);
    body->addWidget(historyNote);

    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list, to the
    // founder and the moderators, with its note under it.
    hiddenListBox = new QWidget(this);
    auto* const hiddenListColumn = new QVBoxLayout(hiddenListBox);
    hiddenListColumn->setContentsMargins(0, 0, 0, 0);
    hiddenListColumn->setSpacing(Space::s6);
    auto* const hiddenListRow = new QHBoxLayout();
    hiddenListRow->setContentsMargins(0, 0, 0, 0);
    hiddenListLabel = makeLabel(TextRole::Body, Color::Ink, hiddenListBox);
    hiddenListSwitch = new AirSwitch(hiddenListBox);
    hiddenListSwitch->setObjectName(QStringLiteral("groupHiddenList"));
    hiddenListRow->addWidget(hiddenListLabel, 1);
    hiddenListRow->addWidget(hiddenListSwitch);
    hiddenListColumn->addLayout(hiddenListRow);
    hiddenListNote = makeLabel(TextRole::Caption, Color::Ink2, hiddenListBox);
    hiddenListNote->setObjectName(QStringLiteral("groupHiddenListNote"));
    hiddenListColumn->addWidget(hiddenListNote);
    hiddenListOffline = makeLabel(TextRole::Caption, Color::Ink2, hiddenListBox);
    hiddenListOffline->setObjectName(QStringLiteral("groupHiddenListOffline"));
    hiddenListColumn->addWidget(hiddenListOffline);
    sections->addWidget(hiddenListBox);

    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 1): Auto-delete my messages, after
    // History for new members: its button says our own timer here and opens the choices.
    body = section(&autoDeleteBox, &autoDeleteTitle);
    autoDeleteButton = new AirButton(AirButton::Kind::Plain, autoDeleteBox);
    autoDeleteButton->setObjectName(QStringLiteral("groupAutoDelete"));
    body->addWidget(autoDeleteButton, 0, Qt::AlignLeading);
    connect(autoDeleteButton, &AirButton::clicked, this, [this] {
        emit autoDeleteMenuRequested(autoDeleteButton->mapToGlobal(QPoint(0, autoDeleteButton->height())));
    });

    footNote = makeLabel(TextRole::Caption, Color::Ink2, this);
    footNote->setObjectName(QStringLiteral("groupSetupNote"));
    sections->addWidget(footNote);

    connect(allRow, &AirRadioRow::clicked, this, [this] { choose(Air::GroupVoice::All); });
    connect(moderatorsRow, &AirRadioRow::clicked, this,
            [this] { choose(Air::GroupVoice::Moderators); });
    connect(founderRow, &AirRadioRow::clicked, this, [this] { choose(Air::GroupVoice::Founder); });
    connect(historyVisibleRow, &AirRadioRow::clicked, this,
            [this] { chooseNewMemberHistory(true); });
    connect(historyHiddenRow, &AirRadioRow::clicked, this,
            [this] { chooseNewMemberHistory(false); });
    connect(lockSwitch, &AirSwitch::clicked, this, [this](bool locked) {
        // The switch shows what toxcore holds: it goes back until the group has taken the change.
        lockSwitch->setChecked(info.topicLocked);
        emit topicLockChangeRequested(locked);
    });
    connect(hiddenListSwitch, &AirSwitch::clicked, this, [this](bool hidden) {
        // As the lock: it shows the state held until setInfo brings the change.
        hiddenListSwitch->setChecked(info.listHidden);
        if (info.manager && !info.community && info.connected && hidden != info.listHidden) {
            emit hiddenListChosen(info.groupChatId, hidden);
        }
    });
    connect(passwordField, &AirSecretField::changed, this, [this] {
        passwordTyped = true;
        refreshPassword();
    });
    connect(passwordField, &AirSecretField::submitted, this, &AirGroupSetup::savePassword);
    connect(passwordSave, &AirButton::clicked, this, &AirGroupSetup::savePassword);
    connect(passwordRemove, &AirButton::clicked, this,
            [this] { emit passwordChangeRequested(QString()); });
    connect(passwordEnter, &AirButton::clicked, this, &AirGroupSetup::passwordAsked);
    connect(limitField, &AirTextField::changed, this, [this] {
        limitTyped = true;
        limitRefused = false;
        refreshLimit();
    });
    connect(limitField, &AirTextField::submitted, this, &AirGroupSetup::saveLimit);
    connect(limitSave, &AirButton::clicked, this, &AirGroupSetup::saveLimit);

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirGroupSetup::restyle);
    Translator::registerHandler(std::bind(&AirGroupSetup::retranslate, this), this);
    retranslate();
    restyle();
}

AirGroupSetup::~AirGroupSetup()
{
    Translator::unregister(this);
}

QVBoxLayout* AirGroupSetup::section(QWidget** box, QLabel** title)
{
    *box = new QWidget(this);
    auto* const body = new QVBoxLayout(*box);
    body->setContentsMargins(0, 0, 0, 0);
    body->setSpacing(Space::s6);
    *title = makeLabel(TextRole::Label, Color::Ink3, *box);
    body->addWidget(*title);
    layout()->addWidget(*box);
    return body;
}

void AirGroupSetup::setInfo(const AirGroupSetupInfo& info_)
{
    info = info_;
    // What was typed is what the group has now: saved.
    if (passwordTyped && Air::cleanGroupPassword(passwordField->text()) == info.password) {
        passwordTyped = false;
    }
    if (limitTyped && Air::groupPeerLimit(limitField->text()) == info.peerLimit) {
        limitTyped = false;
    }
    refresh();
}

void AirGroupSetup::revert()
{
    passwordTyped = false;
    limitTyped = false;
    limitRefused = false;
    // The eye is closed again; refresh puts the password back.
    passwordField->clear();
    refresh();
}

void AirGroupSetup::refresh()
{
    writeText->setText(voiceText(info.voice));
    writeText->setVisible(!info.founder);
    for (AirRadioRow* const row : {allRow, moderatorsRow, founderRow}) {
        row->setVisible(info.founder);
        row->setEnabled(info.connected);
    }
    AirRadioRow* const chosen = info.voice == Air::GroupVoice::Founder      ? founderRow
                                : info.voice == Air::GroupVoice::Moderators ? moderatorsRow
                                                                            : allRow;
    chosen->setChecked(true);

    lockBox->setVisible(info.founder);
    lockSwitch->setEnabled(info.connected);
    lockSwitch->setChecked(info.topicLocked);
    lockLabel->setText(
        AirStrings::text(info.community ? Text::GroupTopicLock : Text::GroupNameLock));
    lockSwitch->setAccessibleName(lockLabel->text());

    refreshPassword();
    refreshLimit();
    refreshNewMemberHistory();
    refreshHiddenList();
    refreshAutoDelete();

    const bool waits = info.founder && !info.connected;
    footNote->setText(
        AirStrings::text(info.founder ? Text::GroupSettingsOffline : Text::GroupSettingsFounder));
    footNote->setVisible(waits || !info.founder);
}

bool AirGroupSetup::hasPassword() const
{
    return info.hasPassword || !info.password.isEmpty();
}

void AirGroupSetup::refreshPassword()
{
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6): Set or None, as toxcore holds it, to
    // everyone, the founder too; "Invalid group password." with Enter password to a member the
    // members refused (rule 4); the founder's place of the password under the value (rule 1).
    const bool has = hasPassword();
    const Air::GroupSettingsView view = Air::groupSettingsView(
        info.founder, info.connected, has, info.peerLimit, info.peers, info.asksPassword);
    passwordText->setText(AirStrings::text(
        view.password == Air::GroupSettingsView::Password::Refused ? Text::GroupBadPassword
        : view.password == Air::GroupSettingsView::Password::Set   ? Text::GroupPasswordSet
                                                                   : Text::GroupPasswordNone));
    passwordEnter->setVisible(view.enterPassword);
    // Rule 9.4: while the join after Enter password waits, who to ask for an invitation.
    passwordWaits->setText(info.joinWaits);
    passwordWaits->setVisible(!info.founder && !info.joinWaits.isEmpty());
    for (QWidget* const part :
         {static_cast<QWidget*>(passwordField), static_cast<QWidget*>(passwordNote),
          static_cast<QWidget*>(passwordSave)}) {
        part->setVisible(view.opens);
    }
    passwordRemove->setVisible(view.opens && has);
    if (!view.opens) {
        // Nothing of the password stands here for a member, hidden or not.
        passwordField->clear();
        return;
    }
    if (!passwordTyped && passwordField->text() != info.password) {
        passwordField->edit()->setText(info.password);
    }
    passwordField->setEnabled(view.enabled);
    passwordRemove->setEnabled(view.enabled);
    const bool fits = Air::groupPasswordFits(passwordField->text());
    passwordField->setInvalid(!fits);
    passwordNote->setText(
        AirStrings::text(fits ? Text::GroupPasswordNote : Text::GroupPasswordTooLong));
    AirPaint::textColor(passwordNote, air().color(fits ? Color::Ink2 : Color::Danger));
    passwordSave->setEnabled(view.enabled && fits
                             && Air::cleanGroupPassword(passwordField->text()) != info.password);
}

void AirGroupSetup::refreshLimit()
{
    limitBox->setVisible(Air::groupSettingsView(info.founder, info.connected, hasPassword(),
                                                info.peerLimit, info.peers, info.asksPassword)
                             .limitRow);
    limitText->setText(AirStrings::appNumber(info.peerLimit));
    limitText->setVisible(!info.founder);
    limitField->setVisible(info.founder);
    limitSave->setVisible(info.founder);
    const QString kept = info.peerLimit > 0 ? QString::number(info.peerLimit) : QString();
    if (!limitTyped && limitField->text() != kept) {
        limitField->setText(kept);
    }
    limitField->setEnabled(info.connected);
    // A number is refused as it is typed past the limit; a field being emptied is not, yet.
    const bool wrong = info.founder && limitTyped && Air::groupPeerLimit(limitField->text()) == 0
                       && (limitRefused || !limitField->text().trimmed().isEmpty());
    limitField->setInvalid(wrong);
    const bool full = Air::isGroupFull(info.peers, info.peerLimit);
    limitNote->setText(AirStrings::text(wrong ? Text::GroupLimitRange : Text::GroupLimitFull));
    AirPaint::textColor(limitNote, air().color(wrong ? Color::Danger : Color::Ink2));
    limitNote->setVisible(wrong || full);
    limitSave->setEnabled(info.connected && limitTyped && !wrong
                          && Air::groupPeerLimit(limitField->text()) != info.peerLimit);
}

void AirGroupSetup::refreshAutoDelete()
{
    autoDeleteBox->setVisible(info.offersAutoDelete);
    const QString value = info.autoDeleteOwn > 0 ? AirStrings::autoDeletePeriod(info.autoDeleteOwn)
                                                 : AirStrings::text(Text::AutoDeleteOff);
    autoDeleteButton->setText(value);
    // A screen reader hears the row whole: its title, then its value.
    autoDeleteButton->setAccessibleName(AirStrings::text(Text::AutoDeleteTitleOwn));
    autoDeleteButton->setAccessibleDescription(value);
    autoDeleteButton->updateGeometry();
}

void AirGroupSetup::refreshNewMemberHistory()
{
    const bool offered = offersHistory(info);
    historyBox->setVisible(offered);
    if (!offered) {
        return;
    }
    // The choice shown is the value held; one never heard is Hidden (rule 3).
    const bool visible = Air::NewMemberHistorySetting::isVisible(info.newMemberHistory);
    (visible ? historyVisibleRow : historyHiddenRow)->setChecked(true);
    historyVisibleRow->setEnabled(info.connected);
    historyHiddenRow->setEnabled(info.connected);
    namespace Setting = Air::NewMemberHistorySetting;
    historyNote->setText(
        Setting::noteText(Setting::noteOf(visible, info.privacy == Air::GroupPrivacy::Open)));
}

void AirGroupSetup::refreshHiddenList()
{
    const bool offered = Air::GroupHiddenList::switchOffered(info.community, info.manager)
                         && !info.groupChatId.isEmpty();
    hiddenListBox->setVisible(offered);
    hiddenListSwitch->setChecked(offered && info.listHidden);
    hiddenListSwitch->setEnabled(info.connected);
    // The founder's note under the settings says why they wait; a moderator's says whose they are.
    hiddenListOffline->setVisible(offered && !info.connected && !info.founder);
}

void AirGroupSetup::chooseNewMemberHistory(bool visible)
{
    const int value =
        visible ? Air::NewMemberHistory::settingVisible : Air::NewMemberHistory::settingHidden;
    // Hidden chosen over a value never heard is a choice too: a founder who reinstalled tells the
    // members who hold Visible from before.
    if (!offersHistory(info) || !info.connected || value == info.newMemberHistory) {
        refreshNewMemberHistory();
    refreshAutoDelete();
        return;
    }
    info.newMemberHistory = value;
    refreshNewMemberHistory();
    refreshAutoDelete();
    emit newMemberHistoryChosen(info.groupChatId, visible);
}

void AirGroupSetup::choose(Air::GroupVoice voice)
{
    const Air::GroupVoice kept = info.voice;
    // The rows show what toxcore holds: the choice comes once the group has taken it.
    refresh();
    if (info.founder && info.connected && voice != kept) {
        emit voiceChangeRequested(voice);
    }
}

void AirGroupSetup::savePassword()
{
    refreshPassword();
    if (passwordSave->isEnabled()) {
        emit passwordChangeRequested(Air::cleanGroupPassword(passwordField->text()));
    } else if (!Air::groupPasswordFits(passwordField->text())) {
        passwordField->shake();
    }
}

void AirGroupSetup::saveLimit()
{
    const int limit = Air::groupPeerLimit(limitField->text());
    limitRefused = limit == 0;
    refreshLimit();
    if (limit > 0 && limitSave->isEnabled()) {
        emit peerLimitChangeRequested(limit);
    }
}

void AirGroupSetup::retranslate()
{
    writeTitle->setText(AirStrings::text(Text::GroupWrite));
    allRow->setText(voiceText(Air::GroupVoice::All));
    allRow->setNote(AirStrings::text(Text::GroupVoiceAllNote));
    moderatorsRow->setText(voiceText(Air::GroupVoice::Moderators));
    founderRow->setText(voiceText(Air::GroupVoice::Founder));
    passwordTitle->setText(AirStrings::text(Text::GroupPassword));
    passwordField->edit()->setAccessibleName(passwordTitle->text());
    passwordSave->setText(AirStrings::text(Text::ComposeSave));
    passwordSave->setAccessibleDescription(passwordTitle->text());
    passwordRemove->setText(AirStrings::text(Text::GroupPasswordRemove));
    passwordEnter->setText(AirStrings::text(Text::GroupEnterPassword));
    limitTitle->setText(AirStrings::text(Text::GroupLimit));
    limitField->edit()->setAccessibleName(limitTitle->text());
    limitSave->setText(AirStrings::text(Text::ComposeSave));
    limitSave->setAccessibleDescription(limitTitle->text());
    historyTitle->setText(AirStrings::text(Text::GroupNewMemberHistory));
    autoDeleteTitle->setText(AirStrings::text(Text::AutoDeleteTitleOwn));
    historyVisibleRow->setText(AirStrings::text(Text::GroupNewMemberHistoryVisible));
    historyHiddenRow->setText(AirStrings::text(Text::GroupNewMemberHistoryHidden));
    // A screen reader hears whose choice a row is, as its title says it.
    historyVisibleRow->setAccessibleDescription(historyTitle->text());
    historyHiddenRow->setAccessibleDescription(historyTitle->text());
    hiddenListLabel->setText(AirStrings::text(Text::GroupHiddenListSwitch));
    hiddenListSwitch->setAccessibleName(hiddenListLabel->text());
    hiddenListNote->setText(AirStrings::text(Text::GroupHiddenListNote));
    hiddenListSwitch->setAccessibleDescription(hiddenListNote->text());
    hiddenListOffline->setText(AirStrings::text(Text::GroupSettingsOffline));
    const Qt::Alignment start =
        QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    for (QLabel* const label : findChildren<QLabel*>()) {
        label->setAlignment(start);
    }
    refresh();
}

void AirGroupSetup::restyle()
{
    const struct
    {
        // Every member is set by the braces that make it: an aggregate, which an initializer here
        // would stop it being in C++11.
        // cppcheck-suppress uninitMemberVarNoCtor
        QLabel* label;
        TextRole role;
        Color color;
    } texts[] = {
        {writeTitle, TextRole::Label, Color::Ink3},
        {writeText, TextRole::Body, Color::Ink},
        {lockLabel, TextRole::Body, Color::Ink},
        {passwordTitle, TextRole::Label, Color::Ink3},
        {passwordText, TextRole::Body, Color::Ink},
        {passwordWaits, TextRole::Caption, Color::Ink2},
        {passwordNote, TextRole::Caption, Color::Ink2},
        {limitTitle, TextRole::Label, Color::Ink3},
        {limitText, TextRole::Body, Color::Ink},
        {limitNote, TextRole::Caption, Color::Ink2},
        {historyTitle, TextRole::Label, Color::Ink3},
        {historyNote, TextRole::Caption, Color::Ink2},
        {hiddenListLabel, TextRole::Body, Color::Ink},
        {hiddenListNote, TextRole::Caption, Color::Ink2},
        {hiddenListOffline, TextRole::Caption, Color::Ink2},
        {autoDeleteTitle, TextRole::Label, Color::Ink3},
        {footNote, TextRole::Caption, Color::Ink2},
    };
    for (const auto& text : texts) {
        text.label->setFont(air().font(text.role));
        AirPaint::textColor(text.label, air().color(text.color));
    }
    // The notes that say an error take its colour again.
    refresh();
}
