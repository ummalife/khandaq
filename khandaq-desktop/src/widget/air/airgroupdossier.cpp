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

#include "airgroupdossier.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airyou.h"
#include "src/model/links/links.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airownname.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QBoxLayout>
#include <QClipboard>
#include <QDateTime>
#include <QDir>
#include <QFileDialog>
#include <QFocusEvent>
#include <QImage>
#include <QKeyEvent>
#include <QLabel>
#include <QLocale>
#include <QMenu>
#include <QPointer>
#include <QRegularExpression>
#include <QScrollArea>
#include <QScrollBar>
#include <QStyle>
#include <QTextEdit>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

QLabel* makeLabel(TextRole role, Color color, QWidget* parent, bool wrap = true)
{
    auto* const label = new QLabel(parent);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(wrap);
    label->setFont(air().font(role));
    AirPaint::textColor(label, air().color(color));
    return label;
}

/** KHANDAQ (GRP-30): pixels a module of the picture Copy QR code and Save QR code give. */
constexpr int qrPictureModule = 12;

/**
 * KHANDAQ (GRP-30): the file Save QR code of a group's link suggests: the name the link carries,
 * the characters no file name may hold made "_", else the app's, as Share profile of the second
 * space.
 */
QString qrFileName(const QString& name)
{
    static const QRegularExpression unsafe(QStringLiteral("[\\\\/:*?\"<>|]"));
    static const QRegularExpression nothing(QStringLiteral("^[.\\s]*$"));
    QString base = QString(name).replace(unsafe, QStringLiteral("_"));
    if (nothing.match(base).hasMatch()) {
        base = QStringLiteral("Khandaq");
    }
    return base + QStringLiteral(".png");
}

/** The two columns of sections stack once the dossier is narrower than this. */
constexpr int twoColumnWidth = 720;

/** Every text stands at the start edge of the interface, whatever script it is in. */
void alignToStart(QWidget* page, Qt::LayoutDirection direction)
{
    const Qt::Alignment start = QStyle::visualAlignment(direction, Qt::AlignLeft | Qt::AlignVCenter);
    for (QLabel* const label : page->findChildren<QLabel*>()) {
        label->setAlignment(start);
    }
}

/**
 * Hours and minutes with the day when it is not today, in the words and the digits of the app's
 * language.
 */
QString lineTime(qint64 date)
{
    const QDateTime time = QDateTime::fromMSecsSinceEpoch(date).toLocalTime();
    const QLocale locale = Translator::locale();
    const QString clock =
        AirStrings::localDigits(QLocale::c().toString(time.time(), QStringLiteral("H:mm")), locale);
    const QDate today = QDate::currentDate();
    if (time.date() == today) {
        return clock;
    }
    return AirStrings::dayMarkText(time.date(), today, locale) + QLatin1Char(' ') + clock;
}

/** Who a member is from one list of the members to the next: their key, or their peer number. */
QString memberIdentity(const Air::GroupMember& member)
{
    return member.publicKey.isEmpty() ? QStringLiteral("#%1").arg(member.peerId) : member.publicKey;
}
} // namespace

// ---- AirGroupDossier ----

AirGroupDossier::AirGroupDossier(QWidget* parent)
    : AirFoldPanel(parent)
{
    setObjectName(QStringLiteral("groupDossier"));
    askPath = [](QWidget* over, const QString& title, const QString& path, const QString& filter) {
        // The dialog of the system, over the window, as Share profile's: a name typed without .png
        // gets it, so the file opens with what made it.
        QFileDialog dialog(over, title, path, filter);
        dialog.setAcceptMode(QFileDialog::AcceptSave);
        dialog.setDefaultSuffix(QStringLiteral("png"));
        return dialog.exec() == QDialog::Accepted ? dialog.selectedFiles().value(0) : QString();
    };
    QWidget* const pageWidget = page();
    QVBoxLayout* const sections = pageLayout();

    // The group: tile, name, the counts and "Rename".
    auto* const top = new QHBoxLayout();
    top->setSpacing(Space::s12);
    tile = new AirTile(Size::field, pageWidget);
    tile->setKind(AirTile::Kind::Group);
    top->addWidget(tile, 0, Qt::AlignTop);
    auto* const names = new QVBoxLayout();
    names->setSpacing(Space::s2);
    nameLabel = makeLabel(TextRole::Heading, Color::Ink, pageWidget);
    countsLabel = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    names->addWidget(nameLabel);
    names->addWidget(countsLabel);
    top->addLayout(names, 1);
    renameButton = new AirButton(AirButton::Kind::Quiet, pageWidget);
    renameButton->setObjectName(QStringLiteral("groupRename"));
    top->addWidget(renameButton, 0, Qt::AlignTop);
    sections->addLayout(top);

    // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): Khandaq Community says what it is, why the
    // person is in it and what they can do, under its name and across both columns.
    QVBoxLayout* const about = section(sections, &communityTitle);
    communityWords = makeLabel(TextRole::Body, Color::Ink2, pageWidget);
    communityWords->setObjectName(QStringLiteral("groupCommunityHint"));
    about->addWidget(communityWords);
    communityTitle->hide();
    communityWords->hide();

    columns = new QBoxLayout(QBoxLayout::LeftToRight);
    columns->setSpacing(Space::s32);
    auto* const left = new QVBoxLayout();
    left->setSpacing(Space::s16);
    auto* const right = new QVBoxLayout();
    right->setSpacing(Space::s16);
    columns->addLayout(left, 1);
    columns->addLayout(right, 1);
    sections->addLayout(columns);

    // KHANDAQ (beta feedback 2026-11-22): your name in this group only, and what it changes.
    QVBoxLayout* body = section(left, &selfNameTitle);
    selfNameField = new AirTextField(AirTextField::Kind::Line, pageWidget);
    selfNameField->setObjectName(QStringLiteral("groupSelfName"));
    body->addWidget(selfNameField);
    selfNameNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(selfNameNote);

    // Your role, in one or two sentences.
    body = section(left, &roleTitle);
    roleText = makeLabel(TextRole::Body, Color::Ink2, pageWidget);
    roleText->setObjectName(QStringLiteral("groupRole"));
    body->addWidget(roleText);

    // Who gets a message now, or the members: by role, online first.
    body = section(left, &membersTitle);
    // KHANDAQ (inbox #105): of an open group it is a sentence with a number.
    membersTitle->setWordWrap(true);
    membersNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(membersNote);
    search = new AirTextField(AirTextField::Kind::Line, pageWidget);
    search->setObjectName(QStringLiteral("groupMemberSearch"));
    body->addWidget(search);
    membersHolder = new QWidget(pageWidget);
    membersList = new QVBoxLayout(membersHolder);
    membersList->setContentsMargins(0, 0, 0, 0);
    membersList->setSpacing(0);
    body->addWidget(membersHolder);
    membersHidden = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    membersHidden->setObjectName(QStringLiteral("groupMembersHidden"));
    membersHidden->hide();
    body->addWidget(membersHidden);
    left->addStretch();

    // The group key: in groups of four, who can join with it, Copy, Invite and the QR code. A
    // group by invitation only has one line in its place, and Invite.
    body = section(right, &keyTitle);
    keyText = makeLabel(TextRole::Mono, Color::Ink, pageWidget);
    keyText->setTextInteractionFlags(Qt::TextSelectableByMouse);
    keyText->setObjectName(QStringLiteral("groupKey"));
    body->addWidget(keyText);
    keyHidden = makeLabel(TextRole::Body, Color::Ink2, pageWidget);
    keyHidden->setObjectName(QStringLiteral("groupKeyHidden"));
    body->addWidget(keyHidden);
    auto* const keyActions = new QHBoxLayout();
    keyActions->setContentsMargins(0, Space::s4, 0, 0);
    keyActions->setSpacing(Space::s8);
    copyButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    copyButton->setObjectName(QStringLiteral("groupCopyKey"));
    inviteButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    inviteButton->setObjectName(QStringLiteral("groupInvite"));
    qrButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    keyActions->addWidget(copyButton);
    keyActions->addWidget(inviteButton);
    keyActions->addWidget(qrButton);
    keyActions->addStretch();
    body->addLayout(keyActions);
    qrButton->setObjectName(QStringLiteral("groupQr"));

    // Invite: the contacts, those online first, and the button that sends the invitations.
    inviteBox = new QWidget(pageWidget);
    auto* const inviteColumn = new QVBoxLayout(inviteBox);
    inviteColumn->setContentsMargins(0, Space::s8, 0, 0);
    inviteColumn->setSpacing(Space::s8);
    inviteNote = makeLabel(TextRole::Caption, Color::Ink2, inviteBox);
    inviteColumn->addWidget(inviteNote);
    inviteList = new AirInviteList(inviteBox);
    inviteColumn->addWidget(inviteList);
    auto* const inviteFoot = new QHBoxLayout();
    inviteFoot->setSpacing(Space::s8);
    sendInvites = new AirButton(AirButton::Kind::Ink, inviteBox);
    sendInvites->setObjectName(QStringLiteral("groupSendInvites"));
    cancelInvites = new AirButton(AirButton::Kind::Quiet, inviteBox);
    inviteFoot->addWidget(sendInvites);
    inviteFoot->addWidget(cancelInvites);
    inviteFoot->addStretch();
    inviteColumn->addLayout(inviteFoot);
    inviteWhy = makeLabel(TextRole::Caption, Color::Ink3, inviteBox);
    inviteColumn->addWidget(inviteWhy);
    inviteBox->hide();
    body->addWidget(inviteBox);

    // KHANDAQ (GRP-30, docs/LINKS.md section 5): the group's link under its key and Invite, as on
    // the phones: Copy link, and Share link with what Share profile offers. A widget of its own,
    // hidden whole: a bare layout with all its parts hidden squeezes the column (privacyRow). Under
    // it, while the group has a password, that the link does not carry it.
    linkRow = new QWidget(pageWidget);
    auto* const linkActions = new QHBoxLayout(linkRow);
    linkActions->setContentsMargins(0, Space::s4, 0, 0);
    linkActions->setSpacing(Space::s8);
    copyLinkButton = new AirButton(AirButton::Kind::Plain, linkRow);
    copyLinkButton->setObjectName(QStringLiteral("groupCopyLink"));
    shareLinkButton = new AirButton(AirButton::Kind::Plain, linkRow);
    shareLinkButton->setObjectName(QStringLiteral("groupShareLink"));
    linkActions->addWidget(copyLinkButton);
    linkActions->addWidget(shareLinkButton);
    linkActions->addStretch();
    body->addWidget(linkRow);
    linkPasswordNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    linkPasswordNote->setObjectName(QStringLiteral("groupLinkPasswordNote"));
    body->addWidget(linkPasswordNote);

    // Who can join with the key, and what follows from it.
    body = section(right, &privacyTitle);
    privacyText = makeLabel(TextRole::Body, Color::Ink, pageWidget);
    privacyText->setObjectName(QStringLiteral("groupPrivacy"));
    body->addWidget(privacyText);
    // The founder's switch stands in place of the words: on while the group is open. KHANDAQ
    // (parity GRP-05): a widget of its own, hidden whole for everyone else. Hidden one by one in a
    // bare layout, its parts left that layout empty but stretching sideways with no width to give;
    // Qt 5 then took the section as no wider than its longest word, the column asked its height at
    // that width, and squeezed the key and the settings under it to make room.
    privacyRow = new QWidget(pageWidget);
    auto* const privacyRowLayout = new QHBoxLayout(privacyRow);
    privacyRowLayout->setContentsMargins(0, 0, 0, 0);
    privacyRowLayout->setSpacing(Space::s6);
    privacySwitchLabel = makeLabel(TextRole::Body, Color::Ink, privacyRow);
    privacySwitch = new AirSwitch(privacyRow);
    privacySwitch->setObjectName(QStringLiteral("groupPrivacySwitch"));
    privacyRowLayout->addWidget(privacySwitchLabel, 1);
    privacyRowLayout->addWidget(privacySwitch);
    body->addWidget(privacyRow);
    privacyNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    privacyNote->setObjectName(QStringLiteral("groupPrivacyNote"));
    body->addWidget(privacyNote);

    // KHANDAQ (parity GRP-05): what else the founder changes, and the members see.
    setup = new AirGroupSetup(pageWidget);
    right->addWidget(setup);

    // Notifications. KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): Mute notifications opens the
    // menu of the list and of the bell, with its times and the group's sound, as the contact's
    // dossier and the phones' do, in place of a switch that could only mute for good; the line
    // under it says how things stand ("Muted until 18:30").
    body = section(right, &notifyTitle);
    muteButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    muteButton->setObjectName(QStringLiteral("groupNotifications"));
    body->addWidget(muteButton, 0, Qt::AlignLeading);
    mutedNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    mutedNote->setObjectName(QStringLiteral("groupNotificationsState"));
    body->addWidget(mutedNote);

    // KHANDAQ (task 16, stage 3, part 2): Wallpaper, a section after Notifications: its button says
    // the group's own wallpaper, or Same as all chats, and opens the group's Wallpaper page.
    body = section(right, &wallpaperTitle);
    wallpaperButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    wallpaperButton->setObjectName(QStringLiteral("groupWallpaper"));
    body->addWidget(wallpaperButton, 0, Qt::AlignLeading);

    // KHANDAQ (parity GRP-06): the history on this device, as on Android and iOS. KHANDAQ (parity
    // MSG-14, 02.12.2026): its files first, as the iOS row "Files" opens them.
    body = section(right, &historyTitle);
    filesButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    filesButton->setObjectName(QStringLiteral("groupFiles"));
    body->addWidget(filesButton, 0, Qt::AlignLeading);
    attachmentsPanel = new AirAttachmentsPanel(this);
    systemButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    systemButton->setObjectName(QStringLiteral("groupRemoveSystem"));
    body->addWidget(systemButton, 0, Qt::AlignLeading);
    clearButton = new AirButton(AirButton::Kind::Danger, pageWidget);
    clearButton->setObjectName(QStringLiteral("groupClearHistory"));
    body->addWidget(clearButton, 0, Qt::AlignLeading);
    historyNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(historyNote);
    right->addStretch();

    // Leave the group, with what follows from it.
    auto* const foot = new QVBoxLayout();
    foot->setSpacing(Space::s6);
    leaveButton = new AirButton(AirButton::Kind::Danger, pageWidget);
    leaveButton->setObjectName(QStringLiteral("groupLeave"));
    foot->addWidget(leaveButton, 0, Qt::AlignLeading);
    leaveNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    foot->addWidget(leaveNote);
    sections->addLayout(foot);
    sections->addStretch();

    connect(renameButton, &AirButton::clicked, this, [this] {
        close();
        emit renameRequested();
    });
    connect(selfNameField, &AirTextField::changed, this, &AirGroupDossier::keepSelfNameWithin);
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): the error of the name under the field as it is
    // typed; an emptied field takes the name back, so it is no error.
    selfNameCheck = new AirNameCheck([this] { return selfNameField->text(); },
                                     [this](const Names::Verdict& verdict) {
                                         const bool wrong = !verdict.valid
                                                            && !selfNameField->text().trimmed().isEmpty();
                                         showSelfNameError(wrong ? Names::errorText(verdict)
                                                                 : QString());
                                     },
                                     this);
    connect(selfNameField, &AirTextField::changed, this, [this] {
        selfNameFixOffered = false;
        selfNameCheck->typed();
    });
    connect(selfNameField, &AirTextField::submitted, this, &AirGroupDossier::commitSelfName);
    selfNameField->edit()->installEventFilter(this);
    connect(search, &AirTextField::changed, this, [this] {
        query = search->text();
        refreshMembers();
    });
    connect(copyButton, &AirButton::clicked, this, [this] {
        if (!info.privacyKnown || info.privacy != Air::GroupPrivacy::Open) {
            return;
        }
        QApplication::clipboard()->setText(info.groupKey);
        AirToast::post(this, AirStrings::text(Text::GroupKeyCopied));
    });
    connect(qrButton, &AirButton::clicked, this, [this] {
        if (!info.privacyKnown || info.privacy != Air::GroupPrivacy::Open) {
            return;
        }
        // KHANDAQ (GRP-30): the code is the group's link, as on the phones; the key alone, as
        // before, should no link come of it.
        const QString link = groupLink();
        showAirQr(this, AirStrings::text(Text::GroupQrHeading).arg(Names::isolate(info.name)),
                  link.isEmpty() ? QStringLiteral("khandaq:group:") + info.groupKey : link,
                  AirStrings::text(Text::GroupQrSubtitle));
    });
    connect(copyLinkButton, &AirButton::clicked, this, [this] {
        const QString link = groupLink();
        if (link.isEmpty()) {
            return;
        }
        QApplication::clipboard()->setText(link);
        AirToast::post(this, AirStrings::text(Text::YouLinkCopied));
    });
    connect(shareLinkButton, &AirButton::clicked, this, &AirGroupDossier::showShareMenu);
    connect(inviteButton, &AirButton::clicked, this, [this] {
        inviteBox->setVisible(!inviteBox->isVisible());
        if (inviteBox->isVisible()) {
            inviteList->clearChoice();
            refreshInvite();
        }
        place();
    });
    connect(inviteList, &AirInviteList::choiceChanged, this, [this] { refreshInvite(); });
    connect(sendInvites, &AirButton::clicked, this, [this] {
        const QVector<Air::InviteCandidate> chosen = inviteList->chosen();
        if (chosen.isEmpty()) {
            return;
        }
        inviteBox->hide();
        place();
        emit inviteRequested(chosen);
    });
    connect(cancelInvites, &AirButton::clicked, this, [this] {
        inviteBox->hide();
        place();
    });
    connect(privacySwitch, &AirSwitch::clicked, this, [this](bool open) {
        // The switch shows what toxcore holds: it goes back until the group has taken the change.
        privacySwitch->setChecked(info.privacy == Air::GroupPrivacy::Open);
        if (!open) {
            emit privacyChangeRequested(Air::GroupPrivacy::InviteOnly);
            return;
        }
        // Anyone the key reaches gets in then, a member removed before too: asked once.
        AirDialog::confirm(this, AirStrings::text(Text::GroupOpenTitle),
                           AirStrings::text(Text::GroupOpenMessage),
                           AirStrings::text(Text::GroupOpenVerb), AirDialog::Verb::Ink,
                           [this] { emit privacyChangeRequested(Air::GroupPrivacy::Open); });
    });
    connect(setup, &AirGroupSetup::voiceChangeRequested, this,
            &AirGroupDossier::voiceChangeRequested);
    connect(setup, &AirGroupSetup::topicLockChangeRequested, this,
            &AirGroupDossier::topicLockChangeRequested);
    connect(setup, &AirGroupSetup::passwordChangeRequested, this,
            &AirGroupDossier::passwordChangeRequested);
    connect(setup, &AirGroupSetup::peerLimitChangeRequested, this,
            &AirGroupDossier::peerLimitChangeRequested);
    connect(setup, &AirGroupSetup::newMemberHistoryChosen, this,
            &AirGroupDossier::newMemberHistoryChosen);
    connect(setup, &AirGroupSetup::hiddenListChosen, this, &AirGroupDossier::hiddenListChosen);
    connect(setup, &AirGroupSetup::autoDeleteMenuRequested, this, &AirGroupDossier::autoDeleteMenuRequested);
    connect(setup, &AirGroupSetup::passwordAsked, this, [this] {
        close();
        emit passwordAsked();
    });
    connect(muteButton, &AirButton::clicked, this, [this] {
        emit notificationsMenuRequested(muteButton->mapToGlobal(QPoint(0, muteButton->height())));
    });
    muteEnds.setSingleShot(true);
    connect(&muteEnds, &QTimer::timeout, this, &AirGroupDossier::showMuteState);
    connect(filesButton, &AirButton::clicked, attachmentsPanel, &AirAttachmentsPanel::openOnMedia);
    connect(attachmentsPanel, &AirAttachmentsPanel::fileOpenRequested, this,
            &AirGroupDossier::fileOpenRequested);
    connect(systemButton, &AirButton::clicked, this, [this] {
        AirDialog::confirm(this, AirStrings::text(Text::GroupRemoveSystemTitle),
                           AirStrings::text(Text::GroupRemoveSystemMessage),
                           AirStrings::text(Text::GroupRemoveSystemAction), AirDialog::Verb::Danger,
                           [this] { emit removeSystemMessagesRequested(); });
    });
    connect(wallpaperButton, &AirButton::clicked, this, [this] {
        close();
        emit wallpaperRequested();
    });
    connect(clearButton, &AirButton::clicked, this, [this] {
        AirDialog::confirm(this, AirStrings::text(Text::GroupClearHistoryTitle),
                           AirStrings::text(Text::GroupClearHistoryMessage),
                           AirStrings::text(Text::GroupClearHistory), AirDialog::Verb::Danger,
                           [this] {
                               close();
                               emit clearHistoryRequested();
                           });
    });
    connect(leaveButton, &AirButton::clicked, this, [this] {
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left offers Delete.
        if (info.left) {
            askDelete(this, info.name, [this] {
                close();
                emit deleteRequested();
            });
            return;
        }
        // The key lets nobody back into a group by invitation only.
        askLeave(this, info.name, info.privacy == Air::GroupPrivacy::Open, [this](bool keepHistory) {
            close();
            emit leaveRequested(keepHistory);
        });
    });

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirGroupDossier::restyle);
    Translator::registerHandler(std::bind(&AirGroupDossier::retranslate, this), this);
    restyle();
    retranslate();
}

AirGroupDossier::~AirGroupDossier()
{
    Translator::unregister(this);
}

AirDialog* AirGroupDossier::askLeave(QWidget* anchor, const QString& name, bool open,
                                     std::function<void(bool keepHistory)> onLeave)
{
    // Danger: the focus starts on Cancel, which Enter and Esc choose. Stacked, the verb stands on top
    // and Cancel last, in the order of the phones.
    AirDialog* const dialog = AirDialog::confirm(
        anchor, AirStrings::text(Text::GroupLeaveTitle).arg(Names::isolate(name)),
        AirStrings::text(open ? Text::GroupLeaveMessage : Text::GroupLeavePrivateMessage),
        AirStrings::text(Text::GroupLeaveKeep), AirDialog::Verb::Danger,
        [onLeave] { onLeave(true); });
    if (dialog) {
        dialog->addChoice(AirStrings::text(Text::GroupLeaveDelete), [onLeave] { onLeave(false); },
                          true);
    }
    return dialog;
}

AirDialog* AirGroupDossier::askDelete(QWidget* anchor, const QString& name,
                                      std::function<void()> onDelete)
{
    return AirDialog::confirm(anchor, AirStrings::text(Text::GroupDeleteTitle).arg(Names::isolate(name)),
                              AirStrings::text(Text::GroupDeleteMessage), AirStrings::text(Text::Delete),
                              AirDialog::Verb::Danger, std::move(onDelete));
}

QVBoxLayout* AirGroupDossier::section(QBoxLayout* column, QLabel** title)
{
    auto* const box = new QVBoxLayout();
    box->setSpacing(Space::s4);
    *title = makeLabel(TextRole::Label, Color::Ink3, page(), false);
    box->addWidget(*title);
    auto* const body = new QVBoxLayout();
    body->setSpacing(Space::s6);
    box->addLayout(body);
    column->addLayout(box);
    return body;
}

const AirGroupInfo& AirGroupDossier::groupInfo() const
{
    return info;
}

AirAttachmentsPanel* AirGroupDossier::attachments() const
{
    return attachmentsPanel;
}

void AirGroupDossier::setInfo(const AirGroupInfo& info_)
{
    info = info_;
    tile->setPerson(info.name, info.tone);
    tile->setKind(AirTile::groupKind(QByteArray::fromHex(info.groupKey.toLatin1())));
    nameLabel->setText(info.name);
    // KHANDAQ (0.2.57): Khandaq Community keeps its name (Air::Community::groupTitle), so it offers
    // no Rename, which here sets the topic of the group.
    // KHANDAQ (inbox #13, 27.11): nor does a group whose topic your role may not set: toxcore
    // refuses the rename.
    const QByteArray chatId = QByteArray::fromHex(info.groupKey.toLatin1());
    // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): of a group we left, its name, its key
    // and the members this device saw last, with Delete; nothing a member does.
    const bool left = info.left;
    renameButton->setVisible(!left && !Air::Community::isCommunity(chatId)
                             && Air::canRenameGroup(info.selfRole, info.topicLocked));
    if (left) {
        countsLabel->setText(AirStrings::text(Text::GroupLeftBar));
    } else {
        countsLabel->setText(Air::nodeOnline(info.network) ? AirStrings::groupHeaderText(info.reach)
                                                           : AirStrings::networkTitle(info.network));
    }
    // KHANDAQ (task 32): while we are in it, whether the card of its chat was dismissed or not.
    const bool community =
        Air::Community::hintOf(Air::Community::explainsItself(chatId), !left, true).section;
    communityTitle->setVisible(community);
    communityWords->setVisible(community);
    for (QWidget* const part :
         {static_cast<QWidget*>(selfNameTitle), static_cast<QWidget*>(selfNameField),
          static_cast<QWidget*>(selfNameNote), static_cast<QWidget*>(roleTitle),
          static_cast<QWidget*>(roleText), static_cast<QWidget*>(privacyTitle),
          static_cast<QWidget*>(notifyTitle), static_cast<QWidget*>(muteButton),
          static_cast<QWidget*>(mutedNote), static_cast<QWidget*>(wallpaperTitle),
          static_cast<QWidget*>(wallpaperButton), static_cast<QWidget*>(inviteButton),
          static_cast<QWidget*>(setup), static_cast<QWidget*>(leaveNote)}) {
        part->setVisible(!left);
    }
    if (left) {
        inviteBox->hide();
    }
    // What is typed stays while the field is being edited, as on the You page.
    if (!selfNameField->edit()->hasFocus()) {
        revertSelfName();
    }
    roleText->setText(AirStrings::groupRoleExplanation(info.selfRole, info.voice));
    // A group by invitation only is joined by invitation, not with its key: the key is neither
    // shown nor copied nor shared as a QR code; Invite stays. KHANDAQ (GRP-10): nor while the
    // privacy is not known yet (the group never synced here), as rule 38 takes a privacy it
    // cannot read for not public.
    const bool known = info.privacyKnown;
    const bool open = known && info.privacy == Air::GroupPrivacy::Open;
    keyText->setText(open ? Air::keyLines(info.groupKey) : QString());
    keyText->setAccessibleName(AirStrings::text(Text::GroupKey));
    keyText->setAccessibleDescription(
        open ? Air::keyGroups(info.groupKey).join(QLatin1Char(' ')) : QString());
    keyText->setVisible(open);
    copyButton->setVisible(open);
    // KHANDAQ (GRP-30, docs/LINKS.md section 5): the link and its QR code wherever the key is
    // shown, of a group we left too, as on the phones; that its password is not in it, only while
    // we are in the group and it has one as its settings say (AirGroupSetup).
    qrButton->setVisible(open);
    linkRow->setVisible(open);
    const bool password = info.setup.hasPassword || !info.setup.password.isEmpty();
    linkPasswordNote->setVisible(open && !left && password);
    keyHidden->setVisible(known && !open);
    // The founder alone may change who can join (toxcore refuses anyone else): a switch for the
    // founder, the words for everyone else.
    const bool founder = info.selfRole == Air::GroupRole::Founder;
    privacyText->setText(known ? AirStrings::groupPrivacyText(info.privacy)
                               : AirStrings::text(Text::NetworkTitleConnecting));
    privacyText->setVisible(!left && (!founder || !known));
    privacyRow->setVisible(!left && founder && known);
    privacySwitch->setChecked(open);
    privacyNote->setText(AirStrings::groupPrivacyNote(info.privacy));
    privacyNote->setVisible(!left && known);
    leaveButton->setText(AirStrings::text(left ? Text::Delete : Text::GroupLeave));
    info.setup.founder = founder;
    // KHANDAQ (task 46, GRP-31, rule 25): Hide the member list, to the founder and the moderators.
    info.setup.manager = Air::GroupHiddenList::isManager(info.selfRole);
    info.setup.voice = info.voice;
    info.setup.topicLocked = info.topicLocked;
    info.setup.community = Air::Community::isCommunity(chatId);
    // KHANDAQ (inbox #137, 04.12.2026): what the control of the history for new members needs.
    info.setup.groupChatId = chatId;
    info.setup.privacy = info.privacy;
    setup->setInfo(info.setup);
    systemButton->setText(
        AirStrings::text(Text::GroupRemoveSystem).arg(AirStrings::appNumber(info.systemMessages)));
    systemButton->setVisible(info.systemMessages > 0);
    showMuteState();
    // None given: the group has no wallpaper of its own. A screen reader hears Wallpaper, then its value.
    const QString wallpaper =
        info.wallpaper.isEmpty() ? AirStrings::text(Text::WallpaperSameAsAll) : info.wallpaper;
    wallpaperButton->setText(wallpaper);
    wallpaperButton->setAccessibleName(AirStrings::text(Text::WallpaperMenu));
    wallpaperButton->setAccessibleDescription(wallpaper);
    refreshMembers();
    if (inviteBox->isVisible()) {
        refreshInvite();
    }
    place();
}

void AirGroupDossier::retranslate()
{
    renameButton->setText(AirStrings::text(Text::DossierRename));
    selfNameTitle->setText(AirStrings::text(Text::GroupSelfName));
    selfNameField->setPlaceholder(AirStrings::text(Text::YouNamePlaceholder));
    selfNameField->edit()->setAccessibleName(AirStrings::text(Text::GroupSelfName));
    selfNameField->edit()->setAccessibleDescription(AirStrings::text(Text::GroupSelfNameNote));
    selfNameNote->setText(selfNameError.isEmpty() ? AirStrings::text(Text::GroupSelfNameNote)
                                                  : selfNameError);
    roleTitle->setText(AirStrings::text(Text::GroupYourRole));
    communityTitle->setText(AirStrings::text(Text::CommunityHintTitle));
    communityWords->setText(
        AirStrings::text(Text::CommunityHintInfo).arg(Names::isolate(QString::fromLatin1(Air::Community::name))));
    search->setPlaceholder(AirStrings::text(Text::GroupSearchMembers));
    search->edit()->setAccessibleName(AirStrings::text(Text::GroupSearchMembers));
    membersHidden->setText(AirStrings::text(Text::GroupHiddenListOthers));
    keyTitle->setText(AirStrings::text(Text::GroupKey));
    copyButton->setText(AirStrings::text(Text::GroupCopyKey));
    inviteButton->setText(AirStrings::text(Text::GroupInvite));
    qrButton->setText(AirStrings::text(Text::DossierQr));
    copyLinkButton->setText(AirStrings::text(Text::YouCopyLink));
    shareLinkButton->setText(AirStrings::text(Text::GroupShareLink));
    linkPasswordNote->setText(AirStrings::text(Text::GroupLinkNoPassword));
    keyHidden->setText(AirStrings::text(Text::GroupKeyHidden));
    privacyTitle->setText(AirStrings::text(Text::NewGroupPrivacy));
    privacySwitchLabel->setText(AirStrings::text(Text::PrivacyOpen));
    privacySwitch->setAccessibleName(privacySwitchLabel->text());
    inviteNote->setText(AirStrings::text(Text::InviteOnlineNote));
    cancelInvites->setText(AirStrings::text(Text::Cancel));
    notifyTitle->setText(AirStrings::text(Text::DossierNotificationsTitle));
    wallpaperTitle->setText(AirStrings::text(Text::WallpaperMenu));
    historyTitle->setText(AirStrings::text(Text::GroupHistory));
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 1): the row says what it opens.
    filesButton->setText(AirStrings::text(Text::AttachmentsTitle));
    clearButton->setText(AirStrings::text(Text::GroupClearHistory));
    historyNote->setText(AirStrings::text(Text::GroupHistoryNote));
    muteButton->setText(AirStrings::text(Text::MuteNotifications));
    showMuteState();
    leaveButton->setText(AirStrings::text(info.left ? Text::Delete : Text::GroupLeave));
    leaveNote->setText(AirStrings::text(Text::GroupLeaveNote));
    alignToStart(page(), layoutDirection());
    // The member rows say their role and presence in the interface's words.
    for (AirMemberRow* const row : membersHolder->findChildren<AirMemberRow*>()) {
        row->retranslate();
    }
    if (oldTitle) {
        oldTitle->setText(AirStrings::text(Text::GroupMembersOld));
        oldTitle->setAlignment(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
    }
    shownMembers.clear();
    setInfo(info);
}

void AirGroupDossier::restyle()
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
        {nameLabel, TextRole::Heading, Color::Ink},
        {countsLabel, TextRole::Caption, Color::Ink2},
        {selfNameTitle, TextRole::Label, Color::Ink3},
        {selfNameNote, TextRole::Caption, Color::Ink2},
        {roleTitle, TextRole::Label, Color::Ink3},
        {roleText, TextRole::Body, Color::Ink2},
        {communityTitle, TextRole::Label, Color::Ink3},
        {communityWords, TextRole::Body, Color::Ink2},
        {membersTitle, TextRole::Label, Color::Ink3},
        {membersNote, TextRole::Caption, Color::Ink2},
        {oldTitle, TextRole::Label, Color::Ink3},
        {membersHidden, TextRole::Caption, Color::Ink2},
        {keyTitle, TextRole::Label, Color::Ink3},
        {keyText, TextRole::Mono, Color::Ink},
        {keyHidden, TextRole::Body, Color::Ink2},
        {linkPasswordNote, TextRole::Caption, Color::Ink2},
        {privacyTitle, TextRole::Label, Color::Ink3},
        {privacyText, TextRole::Body, Color::Ink},
        {privacySwitchLabel, TextRole::Body, Color::Ink},
        {privacyNote, TextRole::Caption, Color::Ink2},
        {inviteNote, TextRole::Caption, Color::Ink2},
        {inviteWhy, TextRole::Caption, Color::Ink3},
        {notifyTitle, TextRole::Label, Color::Ink3},
        {wallpaperTitle, TextRole::Label, Color::Ink3},
        {mutedNote, TextRole::Caption, Color::Ink2},
        {historyTitle, TextRole::Label, Color::Ink3},
        {historyNote, TextRole::Caption, Color::Ink2},
        {leaveNote, TextRole::Caption, Color::Ink2},
    };
    for (const auto& text : texts) {
        if (!text.label) {
            // The heading of the old members, with none of them shown.
            continue;
        }
        text.label->setFont(air().font(text.role));
        AirPaint::textColor(text.label, air().color(text.color));
    }
    if (!selfNameError.isEmpty()) {
        AirPaint::textColor(selfNameNote, air().color(Color::Danger));
    }
    update();
}


void AirGroupDossier::showMuteState()
{
    const qint64 now = QDateTime::currentSecsSinceEpoch();
    mutedNote->setText(
        AirMuteMenu::stateText(info.mutedUntil, info.chatSound, now, Translator::locale()));
    muteEnds.stop();
    const qint64 ends = AirMuteMenu::stateChangesAt(info.mutedUntil, now);
    if (ends > 0) {
        // QTimer counts in int milliseconds: an end further off is looked at again after a day.
        muteEnds.start(static_cast<int>(std::min<qint64>((ends - now) * 1000 + 50, 24LL * 3600 * 1000)));
    }
}

void AirGroupDossier::refreshMembers()
{
    const Air::ComposeRight right = Air::composeRight(info.selfRole, info.voice);
    // KHANDAQ (GRP-19): nothing goes to a group we left, and nothing of its members' presence is known.
    const bool writes = !info.left && right == Air::ComposeRight::Write;
    // KHANDAQ (UX-1, 03.12.2026): nobody gets a message now while our own node is not online: it
    // waits on this computer, as the line under the field says.
    const bool presence = !info.left && Air::nodeOnline(info.network);
    membersTitle->setText(
        AirStrings::groupMembersTitle(info.reach, info.members.size(), writes && presence));
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rules 18 and 20): a list hidden from us
    // shows, of its rows and in their order, the founder, the moderators and you, and the line that
    // the others are hidden while it leaves one out; its search finds, and counts, those alone.
    const QVector<Air::GroupMember> listed =
        Air::GroupHiddenList::shownMembers(info.members, info.listHidden);
    membersHidden->setVisible(info.listHidden && listed.size() < info.members.size());
    // KHANDAQ (inbox #55, parity with iOS 29.11): the search comes from 20 members on and stays
    // while the dossier is open: a member who goes takes it away neither before a search nor from
    // under one, whose query went on filtering the list with no field to clear it. A search not
    // offered filters nothing.
    searchKept = listed.size() >= Air::groupSearchFrom || (isOpen() && searchKept);
    search->setVisible(searchKept);
    if (!searchKept && !query.isEmpty()) {
        query.clear();
        search->setText(QString());
    }
    const QVector<Air::GroupMember> shown = Air::filteredRoster(listed, query);

    QString note;
    // KHANDAQ (GRP-19): a group we left may know nobody: a search found nobody only when there is one.
    if (shown.isEmpty() && !(info.left && listed.isEmpty())) {
        note = AirStrings::text(Text::GroupNobodyFound);
    } else if (writes) {
        note = presence ? AirStrings::groupMembersNote(info.reach)
                        : AirStrings::groupHintText(Air::GroupHint::make(info.reach, info.network));
    }
    membersNote->setText(note);
    membersNote->setVisible(!note.isEmpty());

    if (shown == shownMembers && presence == shownPresence && info.left == shownLeft) {
        // The same members: only a photo may have come or gone.
        showMemberPhotos();
        return;
    }
    // KHANDAQ (inbox #52, parity with iOS 29.11): every few seconds in a big group, and a member
    // who came or went above the screen moved the rows on it by a row.
    const ListPlace place = listPlace(shown);
    shownMembers = shown;
    shownPresence = presence;
    shownLeft = info.left;
    // KHANDAQ (task 19A, 03.12.2026): each member keeps their row, by their key (the members
    // toxcore does not list now share one peer number): one who comes online changes their own
    // row and moves it, not every row of the list. Rows were all made again, 629 of 1000 for one
    // member. The focus stays on its row, with the member.
    QHash<QString, AirMemberRow*> kept;
    QList<QWidget*> before;
    for (int index = 0; index < membersList->count(); ++index) {
        QWidget* const widget = membersList->itemAt(index)->widget();
        before.append(widget);
        if (auto* const row = qobject_cast<AirMemberRow*>(widget)) {
            kept.insert(memberIdentity(row->member()), row);
        }
    }
    QList<QWidget*> after;
    QList<QWidget*> made;
    bool oldShown = false;
    for (const Air::GroupMember& member : shown) {
        if (member.old && !oldShown) {
            // KHANDAQ (inbox #105): the old ones stand at the end of the list (sortedRoster).
            oldShown = true;
            if (!oldTitle) {
                oldTitle = makeLabel(TextRole::Label, Color::Ink3, membersHolder, false);
                oldTitle->setObjectName(QStringLiteral("groupMembersOld"));
                oldTitle->setText(AirStrings::text(Text::GroupMembersOld));
                oldTitle->setAlignment(
                    QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
                oldTitle->setContentsMargins(0, Space::s12, 0, Space::s4);
                made.append(oldTitle);
            }
            after.append(oldTitle);
        }
        AirMemberRow* row = kept.take(memberIdentity(member));
        if (row) {
            row->setMember(member, presence);
        } else {
            row = new AirMemberRow(member, presence, membersHolder);
            // KHANDAQ (GRP-19, section 7, rule 1): every row of a group we left opens nothing.
            connect(row, &AirMemberRow::clicked, this, [this, row] {
                if (row->member().isSelf) {
                    return;
                }
                // Under the row, from its start edge.
                const QPoint start = layoutDirection() == Qt::RightToLeft ? row->rect().bottomRight()
                                                                          : row->rect().bottomLeft();
                showMemberMenu(row->member(), row->mapToGlobal(start), info);
            });
            made.append(row);
        }
        row->setInert(info.left);
        after.append(row);
    }
    const bool moved = after != before;
    if (moved) {
        while (QLayoutItem* item = membersList->takeAt(0)) {
            // The widget stays: a row kept, or one gone below.
            delete item;
        }
        for (QWidget* const widget : after) {
            membersList->addWidget(widget);
        }
    }
    // The members no longer shown, and the heading of the old ones without any.
    qDeleteAll(kept);
    if (!oldShown && oldTitle) {
        delete oldTitle;
        oldTitle = nullptr;
    }
    for (QWidget* const widget : made) {
        // Now, not once the event loop comes to it: keepListPlace lays the rows out at once.
        widget->show();
    }
    showMemberPhotos();
    if (moved) {
        // Tab reaches the members where they stand, before the key and Leave.
        QList<QWidget*> stops;
        for (QWidget* const widget : after) {
            if (widget->focusPolicy() & Qt::TabFocus) {
                stops.append(widget);
            }
        }
        AirFocus::inPlace(membersHolder, stops);
    }
    membersHolder->setVisible(!shown.isEmpty());
    keepListPlace(place);
}

void AirGroupDossier::showMemberPhotos()
{
    for (int index = 0; index < membersList->count(); ++index) {
        QLayoutItem* const item = membersList->itemAt(index);
        if (auto* const row = qobject_cast<AirMemberRow*>(item ? item->widget() : nullptr)) {
            row->setPhoto(info.memberPhotos.value(row->member().publicKey));
        }
    }
}

AirGroupDossier::ListPlace AirGroupDossier::listPlace(const QVector<Air::GroupMember>& next) const
{
    ListPlace place;
    const QWidget* const screen = pageScroller()->viewport();
    if (!isVisible() || !membersHolder->isVisible() || membersList->count() == 0) {
        return place;
    }
    const auto topOf = [screen](const QWidget* row) { return row->mapTo(screen, QPoint(0, 0)).y(); };
    if (topOf(membersList->itemAt(0)->widget()) >= 0) {
        return place;
    }
    QHash<QString, const Air::GroupMember*> after;
    for (const Air::GroupMember& member : next) {
        const QString identity = memberIdentity(member);
        if (!after.contains(identity)) {
            after.insert(identity, &member);
        }
    }
    for (int i = 0; i < membersList->count(); ++i) {
        const auto* const row = qobject_cast<const AirMemberRow*>(membersList->itemAt(i)->widget());
        if (!row) {
            // The heading of the old members (inbox #105).
            continue;
        }
        const int top = topOf(row);
        if (top + row->height() <= 0 || top >= screen->height()) {
            continue;
        }
        const Air::GroupMember& member = row->member();
        const Air::GroupMember* const updated = after.value(memberIdentity(member));
        if (updated && updated->role == member.role && updated->online == member.online
            && updated->old == member.old) {
            place.held = true;
            place.member = member;
            place.top = top;
            break;
        }
    }
    return place;
}

void AirGroupDossier::keepListPlace(const ListPlace& place)
{
    if (!place.held) {
        return;
    }
    QScrollArea* const area = pageScroller();
    QWidget* const screen = area->viewport();
    // The layouts take the rows in from the holder up, and the scroll area measures the page and
    // sets its range: the list is back in its place before the screen is painted.
    for (QWidget* widget = membersHolder; widget; widget = widget->parentWidget()) {
        QCoreApplication::sendPostedEvents(widget, QEvent::LayoutRequest);
        if (widget == screen) {
            break;
        }
    }
    const QString identity = memberIdentity(place.member);
    for (int i = 0; i < membersList->count(); ++i) {
        const auto* const row = qobject_cast<const AirMemberRow*>(membersList->itemAt(i)->widget());
        if (row && memberIdentity(row->member()) == identity) {
            QScrollBar* const bar = area->verticalScrollBar();
            bar->setValue(bar->value() + row->mapTo(screen, QPoint(0, 0)).y() - place.top);
            return;
        }
    }
}

void AirGroupDossier::refreshInvite()
{
    inviteList->setCandidates(info.candidates);
    const int count = inviteList->chosen().size();
    sendInvites->setText(count > 0 ? AirStrings::text(Text::InviteSendCount, count)
                                   : AirStrings::text(Text::GroupInvite));
    sendInvites->setEnabled(count > 0);
    inviteWhy->setText(count > 0 ? QString() : AirStrings::text(Text::InviteChooseFirst));
    inviteWhy->setVisible(count == 0 && !info.candidates.isEmpty());
}

QString AirGroupDossier::groupLink() const
{
    if (!info.privacyKnown || info.privacy != Air::GroupPrivacy::Open) {
        return QString();
    }
    return Links::buildLink(QLatin1String(Links::groupKind), info.groupKey, info.linkName);
}

QImage AirGroupDossier::qrPicture() const
{
    const QString link = groupLink();
    return link.isEmpty() ? QImage() : Air::qrImage(Air::qrModules(link), qrPictureModule);
}

void AirGroupDossier::showShareMenu()
{
    if (groupLink().isEmpty()) {
        return;
    }
    auto* const menu = new QMenu(this);
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->setObjectName(QStringLiteral("groupShareMenu"));
    const auto add = [menu](const char* name, Text words) {
        QAction* const action = menu->addAction(AirStrings::text(words));
        action->setObjectName(QLatin1String(name));
        return action;
    };
    connect(add("groupCopyInvitation", Text::YouCopyInvitation), &QAction::triggered, this, [this] {
        const QString link = groupLink();
        if (link.isEmpty()) {
            return;
        }
        // As Android's GroupLink.shareText: the name kept apart from the words around it.
        const QString named = Names::isolate(info.linkName);
        QApplication::clipboard()->setText(
            info.linkName.isEmpty() ? AirStrings::text(Text::GroupInvitationUnnamed).arg(link)
                                    : AirStrings::text(Text::GroupInvitationText).arg(named, link));
        AirToast::post(this, AirStrings::text(Text::YouInvitationCopied));
    });
    connect(add("groupCopyQr", Text::YouCopyQr), &QAction::triggered, this, [this] {
        const QImage picture = qrPicture();
        if (picture.isNull()) {
            return;
        }
        QApplication::clipboard()->setImage(picture);
        AirToast::post(this, AirStrings::text(Text::YouQrCopied));
    });
    connect(add("groupSaveQr", Text::YouSaveQr), &QAction::triggered, this,
            &AirGroupDossier::saveQr);
    const QRect button = shareLinkButton->rect();
    const QPoint start =
        layoutDirection() == Qt::RightToLeft ? button.bottomRight() : button.bottomLeft();
    menu->popup(shareLinkButton->mapToGlobal(start + QPoint(0, Space::s4)));
}

void AirGroupDossier::saveQr()
{
    const QPointer<AirGroupDossier> self(this);
    const QString path = askPath(window(), AirStrings::text(Text::YouSaveQr),
                                 QDir::home().filePath(qrFileName(info.linkName)),
                                 AirStrings::text(Text::YouQrFilter));
    if (self && !path.isEmpty()) {
        applySaveQr(path);
    }
}

void AirGroupDossier::applySaveQr(const QString& path)
{
    const QImage picture = qrPicture();
    if (path.isEmpty() || picture.isNull()) {
        return;
    }
    if (picture.save(path, "PNG")) {
        AirToast::post(this, AirStrings::text(Text::YouQrSaved));
    } else {
        AirDialog::notice(this, AirStrings::text(Text::YouQrSaveFailedTitle),
                          AirStrings::text(Text::YouNotWritable));
    }
}

void AirGroupDossier::showMemberMenu(const Air::GroupMember& shown, const QPoint& globalPos,
                                     const AirGroupInfo& groupInfo, bool present)
{
    // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 7, rule 1): no row of a group we left opens a menu.
    if (groupInfo.left) {
        return;
    }
    // The menu runs its own loop: the rows and the info may be made afresh meanwhile, so only
    // copies are used after it.
    const Air::GroupMember member = shown;
    const AirGroupInfo kept = groupInfo;
    const QVector<Air::MemberItem> items = Air::memberItems(memberFacts(member, kept, present));
    if (items.isEmpty()) {
        return;
    }
    QMenu menu(this);
    QHash<QAction*, Air::MemberItem> offered;
    bool apart = false;
    for (const Air::MemberItem item : items) {
        Air::MemberAction action = Air::MemberAction::Remove;
        // What a role may do to another stands apart, Remove last (QMenu draws no item in a colour
        // of its own: the danger colour is the question's verb).
        if (Air::memberItemAction(item, &action) && !apart) {
            menu.addSeparator();
            apart = true;
        }
        offered.insert(menu.addAction(AirStrings::memberItemText(item)), item);
    }
    QAction* const chosen = menu.exec(globalPos);
    if (chosen && offered.contains(chosen)) {
        runMemberItem(member, offered.value(chosen), kept);
    }
}

Air::MemberFacts AirGroupDossier::memberFacts(const Air::GroupMember& member,
                                              const AirGroupInfo& groupInfo, bool present)
{
    const Air::LocalStore::MemberContact contact = groupInfo.memberContacts.value(member.publicKey);
    Air::MemberFacts facts;
    facts.self = member.isSelf;
    // KHANDAQ (inbox #50): a member toxcore does not list now is offline, as one gone: nothing
    // reaches them by a peer number until they reconnect.
    facts.listed = present && member.listed;
    facts.key = !member.publicKey.isEmpty();
    facts.contact = !contact.isNull();
    facts.id = !contact.address.isEmpty();
    facts.muted = groupInfo.mutedMembers.contains(member.publicKey);
    facts.hidden = groupInfo.hiddenMembers.contains(member.publicKey);
    // The name they gave themselves, not the one this device gives a contact.
    facts.name = member.handleName.isEmpty() ? member.name : member.handleName;
    facts.role = member.role;
    facts.selfRole = groupInfo.selfRole;
    // KHANDAQ (task 46, GRP-31, rule 22): no Add to contacts for an ordinary member then.
    facts.listHidden = groupInfo.listHidden;
    return facts;
}

void AirGroupDossier::runMemberItem(const Air::GroupMember& member, Air::MemberItem item,
                                    const AirGroupInfo& groupInfo)
{
    Air::MemberAction action = Air::MemberAction::Remove;
    if (Air::memberItemAction(item, &action)) {
        confirm(member, action);
        return;
    }
    const Air::LocalStore::MemberContact contact = groupInfo.memberContacts.value(member.publicKey);
    switch (item) {
    case Air::MemberItem::Write:
        emit writePrivatelyRequested(member);
        break;
    case Air::MemberItem::Open:
        emit openContactRequested(contact.contactKey);
        break;
    case Air::MemberItem::Add:
        emit addContactRequested(member);
        break;
    case Air::MemberItem::CopyId:
        QApplication::clipboard()->setText(contact.address);
        AirToast::post(this, AirStrings::text(Text::YouIdCopied));
        break;
    case Air::MemberItem::Mute:
    case Air::MemberItem::Unmute:
        emit memberMuteRequested(member, item == Air::MemberItem::Mute);
        break;
    case Air::MemberItem::Hide:
    case Air::MemberItem::Show:
        emit memberHideRequested(member, item == Air::MemberItem::Hide);
        break;
    case Air::MemberItem::Details:
        emit memberPageRequested(member);
        break;
    case Air::MemberItem::BotInfo:
        showBotInfo(member);
        break;
    case Air::MemberItem::MakeModerator:
    case Air::MemberItem::MakeMember:
    case Air::MemberItem::MakeObserver:
    case Air::MemberItem::Remove:
        break;
    }
}

void AirGroupDossier::showBotInfo(const Air::GroupMember& member)
{
    const QString key = member.publicKey;
    AirDialog::confirm(this, AirStrings::text(Text::GroupMemberBotTitle),
                       AirStrings::text(Text::GroupMemberBotBody).arg(key),
                       AirStrings::text(Text::DossierCopyKey), AirDialog::Verb::Ink, [this, key] {
                           QApplication::clipboard()->setText(key);
                           AirToast::post(this, AirStrings::text(Text::DossierKeyCopied));
                       });
}

void AirGroupDossier::confirm(const Air::GroupMember& member, Air::MemberAction action)
{
    // Asked once, in one sentence that starts with the name; the button is the verb.
    const bool removes = action == Air::MemberAction::Remove;
    AirDialog::confirm(this, AirStrings::memberActionTitle(action, member.name),
                       AirStrings::memberActionMessage(action), AirStrings::memberActionText(action),
                       removes ? AirDialog::Verb::Danger : AirDialog::Verb::Ink,
                       [this, member, action] { emit memberActionRequested(member, action); });
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void AirGroupDossier::askForShots(const Air::GroupMember& member, Air::MemberAction action)
{
    confirm(member, action);
}
#endif

void AirGroupDossier::arrange(int width)
{
    columns->setDirection(width < twoColumnWidth ? QBoxLayout::TopToBottom : QBoxLayout::LeftToRight);
}

void AirGroupDossier::aboutToFold()
{
    inviteBox->hide();
    setup->revert();
    // KHANDAQ (inbox #55, parity with iOS 29.11): the next opening offers the search, or not, by
    // the members the group has then.
    searchKept = false;
}

bool AirGroupDossier::eventFilter(QObject* watched, QEvent* event)
{
    if (selfNameField && watched == selfNameField->edit()) {
        if (event->type() == QEvent::FocusOut) {
            // Editing ends when the focus goes elsewhere, not while the field's own menu is open.
            // KHANDAQ (names, 30.11.2026): a name Fix offered is saved by Enter only (NAMES.md §3.5).
            if (static_cast<QFocusEvent*>(event)->reason() != Qt::PopupFocusReason
                && !selfNameFixOffered) {
                commitSelfName();
            }
        } else if (event->type() == QEvent::KeyPress
                   && static_cast<QKeyEvent*>(event)->key() == Qt::Key_Escape
                   && selfNameField->text() != info.selfName) {
            // Esc takes the edit back; with nothing to take back it folds the dossier.
            revertSelfName();
            return true;
        }
    }
    return AirFoldPanel::eventFilter(watched, event);
}

void AirGroupDossier::keepSelfNameWithin()
{
    const QString now = selfNameField->text();
    const Air::FittedEdit fitted = Air::fitEdit(typedSelfName, now, Air::nameLimitBytes);
    if (fitted.text != now) {
        selfNameField->setText(fitted.text);
        QTextCursor cursor = selfNameField->edit()->textCursor();
        cursor.setPosition(qBound(0, fitted.caret, fitted.text.size()));
        selfNameField->edit()->setTextCursor(cursor);
    }
    typedSelfName = fitted.text;
}

void AirGroupDossier::commitSelfName()
{
    const QString typed = selfNameField->text().trimmed();
    // Nothing new; an emptied name takes the name back, as on the You page.
    if (typed.isEmpty() || typed == info.selfName) {
        revertSelfName();
        return;
    }
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): a name the rules refuse is not asked for; the
    // field keeps what was typed, with the error under it.
    const Names::Verdict verdict = selfNameCheck->now();
    if (!verdict.valid) {
        return;
    }
    if (verdict.normalized == info.selfName) {
        revertSelfName();
        return;
    }
    // The field holds the name the group has while the request goes, so that a notice taking the
    // focus asks nothing twice; then it shows the one setInfo brought.
    revertSelfName();
    emit selfNameRequested(verdict.normalized);
    revertSelfName();
}

void AirGroupDossier::revertSelfName()
{
    if (selfNameField->text() != info.selfName) {
        selfNameField->setText(info.selfName);
    }
    typedSelfName = info.selfName;
    selfNameFixOffered = false;
    // The name the group has may be one from before the name rules: its error says so.
    if (selfNameCheck) {
        selfNameCheck->now();
    }
}

void AirGroupDossier::offerSelfNameFix()
{
    const QString suggestion = Names::sanitizeIncomingName(info.selfName);
    selfNameField->setText(suggestion);
    typedSelfName = suggestion;
    selfNameFixOffered = true;
    selfNameCheck->stop();
    showSelfNameError(
        Names::errorText(Names::validateOwnName(suggestion.isEmpty() ? suggestion : info.selfName)));
    selfNameField->edit()->setFocus();
    selfNameField->edit()->moveCursor(QTextCursor::End);
}

void AirGroupDossier::showSelfNameError(const QString& error)
{
    selfNameError = error;
    selfNameNote->setText(error.isEmpty() ? AirStrings::text(Text::GroupSelfNameNote) : error);
    AirPaint::textColor(selfNameNote, air().color(error.isEmpty() ? Color::Ink2 : Color::Danger));
    selfNameField->setInvalid(!error.isEmpty());
}

// ---- AirPrivateThread ----

AirPrivateThread::AirPrivateThread(QWidget* parent)
    : AirFoldPanel(parent)
{
    setObjectName(QStringLiteral("groupPrivate"));
    QWidget* const pageWidget = page();
    QVBoxLayout* const sections = pageLayout();

    auto* const head = new QVBoxLayout();
    head->setSpacing(Space::s4);
    titleLabel = makeLabel(TextRole::Heading, Color::Ink, pageWidget);
    noteLabel = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    head->addWidget(titleLabel);
    head->addWidget(noteLabel);
    sections->addLayout(head);

    emptyLabel = makeLabel(TextRole::Caption, Color::Ink3, pageWidget);
    sections->addWidget(emptyLabel);
    linesHolder = new QWidget(pageWidget);
    linesList = new QVBoxLayout(linesHolder);
    linesList->setContentsMargins(0, 0, 0, 0);
    linesList->setSpacing(Space::s12);
    sections->addWidget(linesHolder);

    auto* const writeRow = new QHBoxLayout();
    writeRow->setSpacing(Space::s8);
    field = new AirTextField(AirTextField::Kind::Message, pageWidget);
    field->setObjectName(QStringLiteral("groupPrivateField"));
    sendButton = new AirButton(AirButton::Kind::Ink, pageWidget);
    sendButton->setObjectName(QStringLiteral("groupPrivateSend"));
    writeRow->addWidget(field, 1);
    writeRow->addWidget(sendButton, 0, Qt::AlignBottom);
    sections->addLayout(writeRow);
    counter = makeLabel(TextRole::Caption, Color::Ink2, pageWidget, false);
    counter->hide();
    sections->addWidget(counter);
    errorLabel = makeLabel(TextRole::Caption, Color::Danger, pageWidget);
    errorLabel->hide();
    sections->addWidget(errorLabel);
    blockedLabel = makeLabel(TextRole::Body, Color::Ink2, pageWidget);
    blockedLabel->setObjectName(QStringLiteral("groupPrivateBlocked"));
    blockedLabel->hide();
    sections->addWidget(blockedLabel);

    // KHANDAQ (26.11.2026): the member's key in this group, with Copy and why it adds nobody, and
    // the way that does: Add to contacts, or the conversation with the contact they are.
    auto* const keyBox = new QVBoxLayout();
    keyBox->setContentsMargins(0, Space::s12, 0, 0);
    keyBox->setSpacing(Space::s4);
    keyTitle = makeLabel(TextRole::Label, Color::Ink3, pageWidget);
    keyTitle->setObjectName(QStringLiteral("groupPrivateKeyTitle"));
    keyText = makeLabel(TextRole::Mono, Color::Ink, pageWidget);
    keyText->setTextInteractionFlags(Qt::TextSelectableByMouse);
    keyText->setObjectName(QStringLiteral("groupPrivateKey"));
    keyNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    keyNote->setObjectName(QStringLiteral("groupPrivateKeyNote"));
    keyBox->addWidget(keyTitle);
    keyBox->addWidget(keyText);
    keyBox->addWidget(keyNote);
    auto* const keyActions = new QHBoxLayout();
    keyActions->setContentsMargins(0, Space::s4, 0, 0);
    keyActions->setSpacing(Space::s8);
    copyKeyButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    copyKeyButton->setObjectName(QStringLiteral("groupPrivateCopyKey"));
    contactButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    contactButton->setObjectName(QStringLiteral("groupPrivateContact"));
    keyActions->addWidget(contactButton);
    keyActions->addWidget(copyKeyButton);
    keyActions->addStretch();
    keyBox->addLayout(keyActions);
    sections->addLayout(keyBox);
    sections->addStretch();

    connect(copyKeyButton, &AirButton::clicked, this, [this] {
        if (key.isEmpty()) {
            return;
        }
        QApplication::clipboard()->setText(key);
        AirToast::post(this, AirStrings::text(Text::DossierKeyCopied));
    });
    connect(contactButton, &AirButton::clicked, this, [this] {
        if (key.isEmpty()) {
            return;
        }
        if (contact) {
            emit openContactRequested(key);
        } else if (contactOffered) {
            emit addContactRequested(key);
        }
    });

    connect(field, &AirTextField::changed, this, [this] {
        errorLabel->hide();
        refreshSend();
    });
    connect(field, &AirTextField::submitted, this, &AirPrivateThread::send);
    connect(sendButton, &AirButton::clicked, this, &AirPrivateThread::send);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirPrivateThread::restyle);
    Translator::registerHandler(std::bind(&AirPrivateThread::retranslate, this), this);
    restyle();
    retranslate();
}

AirPrivateThread::~AirPrivateThread()
{
    Translator::unregister(this);
}

void AirPrivateThread::showMember(const QString& name_, const QString& peerKey_)
{
    const bool other = key != peerKey_;
    name = name_;
    key = peerKey_;
    if (other) {
        field->setText(QString());
        errorLabel->hide();
        contact = false;
        // KHANDAQ (task 46, GRP-31): until the chat says otherwise (setContactOffered).
        contactOffered = true;
        showKeyBox();
    }
    keyText->setText(Air::keyLines(key));
    retranslate();
}

void AirPrivateThread::setContact(bool contact_)
{
    if (contact == contact_) {
        return;
    }
    contact = contact_;
    contactButton->setText(AirStrings::text(contact ? Text::GroupContactOpen : Text::GroupContactAdd));
    contactButton->updateGeometry();
    showKeyBox();
}

void AirPrivateThread::setContactOffered(bool offered)
{
    if (contactOffered == offered) {
        return;
    }
    contactOffered = offered;
    keyNote->setText(AirStrings::text(contactOffered ? Text::GroupMemberKeyNote
                                                     : Text::GroupMemberKeyNoteAlone));
    showKeyBox();
}

void AirPrivateThread::showKeyBox()
{
    keyTitle->setVisible(!contact);
    keyText->setVisible(!contact);
    keyNote->setVisible(!contact);
    copyKeyButton->setVisible(!contact);
    // KHANDAQ (task 46, GRP-31): Open the conversation stays for a contact.
    contactButton->setVisible(contact || contactOffered);
}

QString AirPrivateThread::peerKey() const
{
    return key;
}

QString AirPrivateThread::peerName() const
{
    return name;
}

void AirPrivateThread::setLines(const QVector<Air::LocalStore::PrivateLine>& lines_)
{
    lines = lines_;
    rebuildLines();
    place();
    scrollToEnd();
}

void AirPrivateThread::sent()
{
    field->setText(QString());
    errorLabel->hide();
    refreshSend();
}

void AirPrivateThread::failed()
{
    errorLabel->setText(AirStrings::text(Text::PrivateFailed));
    errorLabel->show();
    place();
    scrollToEnd();
}

void AirPrivateThread::setWritable(bool writable_, const QString& reason)
{
    if (writable == writable_ && blockedLabel->text() == (writable_ ? QString() : reason)) {
        return;
    }
    writable = writable_;
    field->setVisible(writable);
    sendButton->setVisible(writable);
    blockedLabel->setText(writable ? QString() : reason);
    blockedLabel->setVisible(!writable);
    if (!writable) {
        errorLabel->hide();
    }
    refreshSend();
    place();
}

bool AirPrivateThread::isWritable() const
{
    return writable;
}

void AirPrivateThread::focusField()
{
    if (writable) {
        field->edit()->setFocus(Qt::OtherFocusReason);
    }
}

void AirPrivateThread::aboutToFold()
{
    errorLabel->hide();
}

void AirPrivateThread::retranslate()
{
    titleLabel->setText(AirStrings::text(Text::PrivateTitle).arg(Names::isolate(name)));
    noteLabel->setText(AirStrings::text(Text::PrivateNote).arg(Names::isolate(name)));
    emptyLabel->setText(AirStrings::text(Text::PrivateEmpty));
    field->setPlaceholder(AirStrings::text(Text::GroupWritePrivately));
    field->edit()->setAccessibleName(AirStrings::text(Text::GroupWritePrivately));
    sendButton->setText(AirStrings::text(Text::ComposeSend));
    keyTitle->setText(AirStrings::text(Text::GroupMemberKeyTitle));
    keyText->setAccessibleName(AirStrings::text(Text::GroupMemberKeyTitle));
    keyNote->setText(AirStrings::text(contactOffered ? Text::GroupMemberKeyNote
                                                     : Text::GroupMemberKeyNoteAlone));
    copyKeyButton->setText(AirStrings::text(Text::GroupCopyKey));
    contactButton->setText(AirStrings::text(contact ? Text::GroupContactOpen : Text::GroupContactAdd));
    if (errorLabel->isVisibleTo(this)) {
        errorLabel->setText(AirStrings::text(Text::PrivateFailed));
    }
    rebuildLines();
    refreshSend();
    alignToStart(page(), layoutDirection());
}

void AirPrivateThread::restyle()
{
    titleLabel->setFont(air().font(TextRole::Heading));
    AirPaint::textColor(titleLabel, air().color(Color::Ink));
    for (QLabel* label : {noteLabel, counter}) {
        label->setFont(air().font(TextRole::Caption));
        AirPaint::textColor(label, air().color(Color::Ink2));
    }
    emptyLabel->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(emptyLabel, air().color(Color::Ink3));
    errorLabel->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(errorLabel, air().color(Color::Danger));
    keyTitle->setFont(air().font(TextRole::Label));
    AirPaint::textColor(keyTitle, air().color(Color::Ink3));
    keyText->setFont(air().font(TextRole::Mono));
    AirPaint::textColor(keyText, air().color(Color::Ink));
    keyNote->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(keyNote, air().color(Color::Ink2));
    rebuildLines();
}

void AirPrivateThread::rebuildLines()
{
    while (QLayoutItem* item = linesList->takeAt(0)) {
        delete item->widget();
        delete item;
    }
    for (const Air::LocalStore::PrivateLine& line : lines) {
        auto* const entry = new QWidget(linesHolder);
        auto* const column = new QVBoxLayout(entry);
        column->setContentsMargins(0, 0, 0, 0);
        column->setSpacing(Space::s2);
        auto* const head = new QHBoxLayout();
        head->setSpacing(Space::s8);
        QLabel* const author =
            makeLabel(TextRole::Label, line.ours ? Color::Ink2 : Color::Ink, entry, false);
        author->setText(line.ours ? AirStrings::text(Text::You) : name);
        QLabel* const time = makeLabel(TextRole::Caption, Color::Ink3, entry, false);
        time->setText(lineTime(line.date));
        head->addWidget(author);
        head->addWidget(time);
        QString state;
        if (line.waiting) {
            // KHANDAQ (UX-1, 03.12.2026, #110): it waits on this computer for our own node and the
            // member, in the words and the colour of a message in transit.
            QLabel* const transit = makeLabel(TextRole::Caption, Color::Transit, entry, false);
            transit->setObjectName(QStringLiteral("privateLineTransit"));
            state = AirStrings::deliveryText(Air::Delivery::Transit);
            transit->setText(state);
            head->addWidget(transit);
        }
        head->addStretch();
        column->addLayout(head);
        QLabel* const words = makeLabel(TextRole::Body, Color::Ink, entry);
        // Without the markup of a reply, as the transcript shows a message (stage 3, item 10).
        const QString shown = AirStrings::transcriptWords(line.text);
        words->setText(shown);
        words->setTextInteractionFlags(Qt::TextSelectableByMouse);
        // A person's own words keep their own direction, whatever the interface is.
        words->setLayoutDirection(AirPaint::ownDirection(shown));
        words->setAlignment(QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignTop));
        column->addWidget(words);
        // KHANDAQ (UX-1): who wrote it, isolated in the words a screen reader says.
        entry->setAccessibleName(
            AirStrings::text(Text::GroupMemberStatus)
                .arg(Names::isolate(author->text()),
                     state.isEmpty() ? time->text()
                                     : AirStrings::text(Text::GroupMemberStatus)
                                           .arg(time->text(), state)));
        entry->setAccessibleDescription(shown);
        linesList->addWidget(entry);
    }
    emptyLabel->setVisible(lines.isEmpty());
    linesHolder->setVisible(!lines.isEmpty());
}

void AirPrivateThread::refreshSend()
{
    const QString text = field->text();
    const int bytes = text.toUtf8().size();
    // KHANDAQ (30.11.2026): a byte less than a group message (Air::groupPrivateMessageLimitBytes).
    const Air::ComposeRoom room = Air::composeRoom(bytes, Air::groupPrivateMessageLimitBytes);
    counter->setText(room.shown ? AirStrings::groupCounterText(room.left) : QString());
    counter->setVisible(room.shown && writable);
    sendButton->setEnabled(writable && !text.trimmed().isEmpty() && room.left >= 0 && !key.isEmpty());
}

void AirPrivateThread::send()
{
    refreshSend();
    if (!sendButton->isEnabled()) {
        return;
    }
    emit sendRequested(key, field->text());
}
