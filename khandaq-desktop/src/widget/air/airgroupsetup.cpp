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

#include "src/model/air/airgroupsettings.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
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

AirGroupSetup::AirGroupSetup(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("groupSetup"));
    auto* const sections = new QVBoxLayout(this);
    sections->setContentsMargins(0, 0, 0, 0);
    sections->setSpacing(Space::s16);

    QVBoxLayout* body = section(&writeBox, &writeTitle);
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

    body = section(&passwordBox, &passwordTitle);
    passwordText = makeLabel(TextRole::Body, Color::Ink, passwordBox);
    passwordText->setObjectName(QStringLiteral("groupPassword"));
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

    const bool waits = info.founder && !info.connected;
    footNote->setText(
        AirStrings::text(info.founder ? Text::GroupSettingsOffline : Text::GroupSettingsFounder));
    footNote->setVisible(waits || !info.founder);
}

void AirGroupSetup::refreshPassword()
{
    const bool has = !info.password.isEmpty();
    if (!info.founder) {
        passwordText->setText(AirStrings::text(
            info.asksPassword ? Text::GroupBadPassword
                              : has ? Text::GroupPasswordSet : Text::GroupPasswordNone));
    }
    passwordText->setVisible(!info.founder);
    passwordEnter->setVisible(!info.founder && info.asksPassword);
    for (QWidget* const part :
         {static_cast<QWidget*>(passwordField), static_cast<QWidget*>(passwordNote),
          static_cast<QWidget*>(passwordSave)}) {
        part->setVisible(info.founder);
    }
    passwordRemove->setVisible(info.founder && has);
    if (!info.founder) {
        // Nothing of the password stands here for a member, hidden or not.
        passwordField->clear();
        return;
    }
    if (!passwordTyped && passwordField->text() != info.password) {
        passwordField->edit()->setText(info.password);
    }
    passwordField->setEnabled(info.connected);
    passwordRemove->setEnabled(info.connected);
    const bool fits = Air::groupPasswordFits(passwordField->text());
    passwordField->setInvalid(!fits);
    passwordNote->setText(
        AirStrings::text(fits ? Text::GroupPasswordNote : Text::GroupPasswordTooLong));
    AirPaint::textColor(passwordNote, air().color(fits ? Color::Ink2 : Color::Danger));
    passwordSave->setEnabled(info.connected && fits
                             && Air::cleanGroupPassword(passwordField->text()) != info.password);
}

void AirGroupSetup::refreshLimit()
{
    limitBox->setVisible(info.founder || info.peerLimit > 0);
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

void AirGroupSetup::chooseNewMemberHistory(bool visible)
{
    const int value =
        visible ? Air::NewMemberHistory::settingVisible : Air::NewMemberHistory::settingHidden;
    // Hidden chosen over a value never heard is a choice too: a founder who reinstalled tells the
    // members who hold Visible from before.
    if (!offersHistory(info) || !info.connected || value == info.newMemberHistory) {
        refreshNewMemberHistory();
        return;
    }
    info.newMemberHistory = value;
    refreshNewMemberHistory();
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
    passwordRemove->setText(AirStrings::text(Text::YouPasswordRemove));
    passwordEnter->setText(AirStrings::text(Text::GroupEnterPassword));
    limitTitle->setText(AirStrings::text(Text::GroupLimit));
    limitField->edit()->setAccessibleName(limitTitle->text());
    limitSave->setText(AirStrings::text(Text::ComposeSave));
    limitSave->setAccessibleDescription(limitTitle->text());
    historyTitle->setText(AirStrings::text(Text::GroupNewMemberHistory));
    historyVisibleRow->setText(AirStrings::text(Text::GroupNewMemberHistoryVisible));
    historyHiddenRow->setText(AirStrings::text(Text::GroupNewMemberHistoryHidden));
    // A screen reader hears whose choice a row is, as its title says it.
    historyVisibleRow->setAccessibleDescription(historyTitle->text());
    historyHiddenRow->setAccessibleDescription(historyTitle->text());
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
        {passwordNote, TextRole::Caption, Color::Ink2},
        {limitTitle, TextRole::Label, Color::Ink3},
        {limitText, TextRole::Body, Color::Ink},
        {limitNote, TextRole::Caption, Color::Ink2},
        {historyTitle, TextRole::Label, Color::Ink3},
        {historyNote, TextRole::Caption, Color::Ink2},
        {footNote, TextRole::Caption, Color::Ink2},
    };
    for (const auto& text : texts) {
        text.label->setFont(air().font(text.role));
        AirPaint::textColor(text.label, air().color(text.color));
    }
    // The notes that say an error take its colour again.
    refresh();
}
