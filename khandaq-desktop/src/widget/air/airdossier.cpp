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

#include "airdossier.h"

#include "src/model/air/airmodel.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airwraplabel.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QBoxLayout>
#include <QClipboard>
#include <QDateTime>
#include <QGraphicsOpacityEffect>
#include <QKeyEvent>
#include <QLabel>
#include <QLinearGradient>
#include <QLocale>
#include <QMouseEvent>
#include <QPainter>
#include <QScrollArea>
#include <QStyle>
#include <QTimer>
#include <QVariantAnimation>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Elevation = AirTokens::Elevation;
namespace Motion = AirTokens::Motion;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

void paintText(QWidget* widget, Color color)
{
    AirPaint::textColor(widget, air().color(color));
}

QLabel* makeLabel(TextRole role, Color color, QWidget* parent, bool wrap = true)
{
    auto* const label = new QLabel(parent);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(wrap);
    label->setFont(air().font(role));
    paintText(label, color);
    return label;
}

/** The two columns of sections stack once the dossier is narrower than this. */
constexpr int twoColumnWidth = 720;
} // namespace

AirDossier::AirDossier(QWidget* parent)
    : AirFoldPanel(parent)
{
    QWidget* const pageWidget = page();
    QVBoxLayout* const sections = pageLayout();

    // The person: tile, name, status message and "Rename".
    auto* const top = new QHBoxLayout();
    top->setSpacing(Space::s12);
    tile = new AirTile(Size::field, pageWidget);
    top->addWidget(tile, 0, Qt::AlignTop);
    auto* const names = new QVBoxLayout();
    names->setSpacing(Space::s2);
    nameLabel = makeLabel(TextRole::Heading, Color::Ink, pageWidget);
    statusLabel = new AirWrapLabel(pageWidget);
    statusLabel->setFont(air().font(TextRole::Caption));
    paintText(statusLabel, Color::Ink2);
    names->addWidget(nameLabel);
    names->addWidget(statusLabel);
    top->addLayout(names, 1);
    renameButton = new AirButton(AirButton::Kind::Quiet, pageWidget);
    top->addWidget(renameButton, 0, Qt::AlignTop);
    sections->addLayout(top);

    columns = new QBoxLayout(QBoxLayout::LeftToRight);
    columns->setSpacing(Space::s32);
    auto* const left = new QVBoxLayout();
    left->setSpacing(Space::s16);
    auto* const right = new QVBoxLayout();
    right->setSpacing(Space::s16);
    columns->addLayout(left, 1);
    columns->addLayout(right, 1);
    sections->addLayout(columns);

    // Link: the picture first, then the same in words.
    QVBoxLayout* body = section(left, &linkTitle);
    path = new AirPathPicture(pageWidget);
    body->addWidget(path);
    linkText = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(linkText);

    left->addStretch();

    // Notifications: whether they reach the person, and mute. KHANDAQ (task 19C, CNT-14): Mute
    // notifications opens the menu of the list and of the bell, as the phones' dossiers do, in
    // place of a switch that could only mute for good.
    body = section(right, &notifyTitle);
    noWake = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(noWake);
    muteButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    muteButton->setObjectName(QStringLiteral("dossierNotifications"));
    body->addWidget(muteButton, 0, Qt::AlignLeading);
    mutedNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(mutedNote);

    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 1): Auto-delete messages, after the rows
    // of notifications: its button says the timer and opens the choices; under it, what the person
    // is told while our change is not confirmed (section 11, rule 3).
    body = section(right, &autoDeleteTitle);
    autoDeleteButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    autoDeleteButton->setObjectName(QStringLiteral("dossierAutoDelete"));
    body->addWidget(autoDeleteButton, 0, Qt::AlignLeading);
    autoDeleteNote = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    autoDeleteNote->setObjectName(QStringLiteral("dossierAutoDeleteNote"));
    body->addWidget(autoDeleteNote);

    // KHANDAQ (task 16, stage 3, part 2): Wallpaper, a section after Notifications: its button says
    // the chat's own wallpaper, or Same as all chats, and opens the chat's Wallpaper page.
    body = section(right, &wallpaperTitle);
    wallpaperButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    wallpaperButton->setObjectName(QStringLiteral("dossierWallpaper"));
    body->addWidget(wallpaperButton, 0, Qt::AlignLeading);

    // Key check.
    body = section(right, &verifyTitle);
    verifyText = makeLabel(TextRole::Caption, Color::Ink2, pageWidget);
    body->addWidget(verifyText);
    verifyBox = new QWidget(pageWidget);
    auto* const verifyLayout = new QVBoxLayout(verifyBox);
    verifyLayout->setContentsMargins(0, Space::s4, 0, 0);
    verifyLayout->setSpacing(Space::s8);
    // The key to read is the one under Key, below: the dossier shows it once.
    verifyMessage = makeLabel(TextRole::Caption, Color::Ink2, verifyBox);
    matchButton = new AirButton(AirButton::Kind::Ink, verifyBox);
    verifyLayout->addWidget(verifyMessage);
    verifyLayout->addWidget(matchButton, 0, Qt::AlignLeading);
    verifyBox->hide();
    body->addWidget(verifyBox);
    verifyButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    body->addWidget(verifyButton, 0, Qt::AlignLeading);

    // Key: in groups of four, to copy or show as a QR code.
    body = section(right, &keyTitle);
    keyText = makeLabel(TextRole::Mono, Color::Ink, pageWidget);
    keyText->setTextInteractionFlags(Qt::TextSelectableByMouse);
    body->addWidget(keyText);
    auto* const keyActions = new QHBoxLayout();
    keyActions->setContentsMargins(0, Space::s4, 0, 0);
    keyActions->setSpacing(Space::s8);
    copyButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    copyButton->setObjectName(QStringLiteral("dossierCopy"));
    qrButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    keyActions->addWidget(copyButton);
    keyActions->addWidget(qrButton);
    keyActions->addStretch();
    body->addLayout(keyActions);
    idLaterNote = makeLabel(TextRole::Caption, Color::Ink3, pageWidget);
    idLaterNote->setObjectName(QStringLiteral("dossierIdLater"));
    body->addWidget(idLaterNote);

    // Files of the conversation: KHANDAQ (parity MSG-14, 02.12.2026) one button, as on iOS, that
    // opens all of them, the audio and the voice messages over the dossier.
    body = section(right, &filesTitle);
    attachmentsButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    attachmentsButton->setObjectName(QStringLiteral("dossierAttachments"));
    body->addWidget(attachmentsButton, 0, Qt::AlignLeading);
    // KHANDAQ (task 19C, CNT-12): Clear history, as a group's dossier has it under its files.
    clearButton = new AirButton(AirButton::Kind::Danger, pageWidget);
    clearButton->setObjectName(QStringLiteral("dossierClearHistory"));
    body->addWidget(clearButton, 0, Qt::AlignLeading);
    right->addStretch();
    attachmentsPanel = new AirAttachmentsPanel(this);

    // Block and remove, at the foot.
    auto* const foot = new QHBoxLayout();
    foot->setSpacing(Space::s12);
    blockButton = new AirButton(AirButton::Kind::Plain, pageWidget);
    blockButton->setObjectName(QStringLiteral("dossierBlock"));
    foot->addWidget(blockButton, 0, Qt::AlignTop);
    foot->addStretch(1);
    removeButton = new AirButton(AirButton::Kind::Danger, pageWidget);
    removeButton->setObjectName(QStringLiteral("dossierRemove"));
    foot->addWidget(removeButton, 0, Qt::AlignTop);
    sections->addLayout(foot);
    sections->addStretch();

    connect(renameButton, &AirButton::clicked, this, [this] {
        close();
        emit renameRequested();
    });
    connect(attachmentsButton, &AirButton::clicked, attachmentsPanel,
            &AirAttachmentsPanel::openOnFiles);
    connect(attachmentsPanel, &AirAttachmentsPanel::fileOpenRequested, this,
            &AirDossier::fileOpenRequested);
    connect(muteButton, &AirButton::clicked, this, [this] {
        emit notificationsMenuRequested(muteButton->mapToGlobal(QPoint(0, muteButton->height())));
    });
    connect(autoDeleteButton, &AirButton::clicked, this, [this] {
        emit autoDeleteMenuRequested(
            autoDeleteButton->mapToGlobal(QPoint(0, autoDeleteButton->height())));
    });
    autoDeleteTurns.setSingleShot(true);
    connect(&autoDeleteTurns, &QTimer::timeout, this, &AirDossier::showAutoDelete);
    connect(verifyButton, &AirButton::clicked, this, [this] {
        if (!info.verifiedDate.isEmpty()) {
            emit verifiedChanged(false);
            return;
        }
        verifyBox->setVisible(!verifyBox->isVisible());
        place();
    });
    connect(matchButton, &AirButton::clicked, this, [this] {
        verifyBox->hide();
        emit verifiedChanged(true);
    });
    connect(copyButton, &AirButton::clicked, this, [this] {
        // KHANDAQ (29.11.2026): their whole ID once it is known, the key until then.
        const bool whole = !info.address.isEmpty();
        QApplication::clipboard()->setText(whole ? info.address : info.publicKey);
        copyButton->setText(AirStrings::text(whole ? Text::YouIdCopied : Text::DossierKeyCopied));
        copiedShown = true;
        QTimer::singleShot(2000, copyButton, [this] {
            copiedShown = false;
            showCopyText();
        });
        copyButton->updateGeometry();
    });
    connect(qrButton, &AirButton::clicked, this, &AirDossier::showQr);
    connect(wallpaperButton, &AirButton::clicked, this, [this] {
        close();
        emit wallpaperRequested();
    });
    connect(clearButton, &AirButton::clicked, this, [this] {
        // Asked once, with what waits for the person named; the verb in the danger colour.
        AirDialog::confirm(this, AirStrings::text(Text::DossierClearHistoryTitle),
                           clearHistoryMessage(info.waiting),
                           AirStrings::text(Text::DossierClearHistory), AirDialog::Verb::Danger,
                           [this] {
                               close();
                               emit clearHistoryRequested();
                           });
    });
    connect(removeButton, &AirButton::clicked, this, [this] {
        // Asked here, as Block is, in place of qTox's own window with its "Remove friend" title and
        // a box to keep the history: as on the phones, the conversation goes with the contact.
        AirDialog::confirm(this, AirStrings::text(Text::DossierRemoveTitle).arg(Names::isolate(info.name)),
                           AirStrings::text(Text::DossierRemoveMessage),
                           AirStrings::text(Text::DossierRemove), AirDialog::Verb::Danger, [this] {
                               close();
                               emit removeRequested();
                           });
    });
    connect(blockButton, &AirButton::clicked, this, [this] {
        // Asked once, with the consequence in one sentence; the button is the verb.
        AirDialog::confirm(this, AirStrings::text(Text::BlockTitle).arg(Names::isolate(info.name)),
                           AirStrings::text(Text::BlockMessage),
                           AirStrings::text(Text::DossierBlock), AirDialog::Verb::Danger, [this] {
                               close();
                               emit blockRequested();
                           });
    });

    muteEnds.setSingleShot(true);
    connect(&muteEnds, &QTimer::timeout, this, &AirDossier::showMuteState);

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirDossier::restyle);
    Translator::registerHandler(std::bind(&AirDossier::retranslate, this), this);
    restyle();
    retranslate();
}

AirDossier::~AirDossier()
{
    Translator::unregister(this);
}

QVBoxLayout* AirDossier::section(QBoxLayout* column, QLabel** title)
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

void AirDossier::retranslate()
{
    renameButton->setText(AirStrings::text(Text::DossierRename));
    linkTitle->setText(AirStrings::text(Text::DossierLinkTitle));
    notifyTitle->setText(AirStrings::text(Text::DossierNotificationsTitle));
    noWake->setText(AirStrings::text(Text::DossierNoWake));
    muteButton->setText(AirStrings::text(Text::MuteNotifications));
    showMuteState();
    autoDeleteTitle->setText(AirStrings::text(Text::AutoDeleteTitle));
    wallpaperTitle->setText(AirStrings::text(Text::WallpaperMenu));
    verifyTitle->setText(AirStrings::text(Text::DossierVerifyTitle));
    verifyMessage->setText(AirStrings::text(Text::VerifyMessage));
    matchButton->setText(AirStrings::text(Text::VerifyMatch));
    keyTitle->setText(AirStrings::text(Text::DossierKeyTitle));
    idLaterNote->setText(AirStrings::text(Text::DossierIdLater));
    qrButton->setText(AirStrings::text(Text::DossierQr));
    filesTitle->setText(AirStrings::text(Text::DossierFilesTitle));
    attachmentsButton->setText(AirStrings::text(Text::AttachmentsTitle));
    clearButton->setText(AirStrings::text(Text::DossierClearHistory));
    blockButton->setText(AirStrings::text(Text::DossierBlock));
    blockButton->setToolTip(AirStrings::text(Text::DossierBlockHint));
    blockButton->setAccessibleDescription(AirStrings::text(Text::DossierBlockHint));
    removeButton->setText(AirStrings::text(Text::DossierRemove));
    // Every text of the dossier stands at the start edge of the interface, whatever script it is
    // in: a QLabel would align a Russian name or the digits of the key by their own direction.
    const Qt::Alignment start =
        QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    for (QLabel* const label : page()->findChildren<QLabel*>()) {
        label->setAlignment(start);
    }
    setInfo(info);
}

void AirDossier::restyle()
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
        {statusLabel, TextRole::Caption, Color::Ink2},
        {linkTitle, TextRole::Label, Color::Ink3},
        {linkText, TextRole::Caption, Color::Ink2},
        {notifyTitle, TextRole::Label, Color::Ink3},
        {autoDeleteTitle, TextRole::Label, Color::Ink3},
        {autoDeleteNote, TextRole::Caption, Color::Ink2},
        {wallpaperTitle, TextRole::Label, Color::Ink3},
        {noWake, TextRole::Caption, Color::Ink2},
        {mutedNote, TextRole::Caption, Color::Ink2},
        {verifyTitle, TextRole::Label, Color::Ink3},
        {verifyText, TextRole::Caption, Color::Ink2},
        {verifyMessage, TextRole::Caption, Color::Ink2},
        {keyTitle, TextRole::Label, Color::Ink3},
        {keyText, TextRole::Mono, Color::Ink},
        {idLaterNote, TextRole::Caption, Color::Ink3},
        {filesTitle, TextRole::Label, Color::Ink3},
    };
    for (const auto& text : texts) {
        text.label->setFont(air().font(text.role));
        paintText(text.label, text.color);
    }
    update();
}

void AirDossier::setInfo(const AirDossierInfo& info_)
{
    info = info_;
    tile->setPerson(info.name, info.tone);
    tile->setPhoto(info.photo);
    nameLabel->setText(info.name);
    statusLabel->setText(info.statusMessage);
    statusLabel->setVisible(!info.statusMessage.isEmpty());

    const bool presenceKnown = Air::nodeOnline(info.network);
    const Air::LinkState link = presenceKnown ? info.link : Air::LinkState::None;
    path->setPerson(info.name, Air::initials(info.name), link);
    switch (link) {
    case Air::LinkState::Direct:
        linkText->setText(AirStrings::text(Text::DossierLinkDirect));
        break;
    case Air::LinkState::Relay:
        linkText->setText(AirStrings::text(Text::DossierLinkRelay));
        break;
    case Air::LinkState::None:
        linkText->setText(AirStrings::text(Text::DossierLinkNone));
        break;
    }

    showMuteState();
    showAutoDelete();
    // None given: the chat has no wallpaper of its own.
    const QString wallpaper =
        info.wallpaper.isEmpty() ? AirStrings::text(Text::WallpaperSameAsAll) : info.wallpaper;
    wallpaperButton->setText(wallpaper);
    // A screen reader hears the row whole: Wallpaper, then its value.
    wallpaperButton->setAccessibleName(AirStrings::text(Text::WallpaperMenu));
    wallpaperButton->setAccessibleDescription(wallpaper);

    const bool verified = !info.verifiedDate.isEmpty();
    verifyText->setText(verified ? AirStrings::text(Text::DossierVerified).arg(info.verifiedDate)
                                 : AirStrings::text(Text::DossierNotVerified));
    verifyButton->setText(AirStrings::text(verified ? Text::DossierUnverify : Text::DossierVerify));
    if (verified) {
        verifyBox->hide();
    }
    keyText->setText(Air::keyLines(info.publicKey));
    idLaterNote->setVisible(info.address.isEmpty());
    if (!copiedShown) {
        showCopyText();
    }

    place();
}

void AirDossier::showCopyText()
{
    const QString text =
        AirStrings::text(info.address.isEmpty() ? Text::DossierCopyKey : Text::YouCopyId);
    if (copyButton->text() != text) {
        copyButton->setText(text);
        copyButton->updateGeometry();
    }
}

AirAttachmentsPanel* AirDossier::attachments() const
{
    return attachmentsPanel;
}

QString AirDossier::clearHistoryMessage(int waiting)
{
    const QString message = AirStrings::text(Text::DossierClearHistoryMessage);
    if (waiting <= 0) {
        return message;
    }
    return message + QLatin1Char(' ') + AirStrings::text(Text::DossierClearHistoryWaiting, waiting);
}

void AirDossier::arrange(int width)
{
    columns->setDirection(width < twoColumnWidth ? QBoxLayout::TopToBottom : QBoxLayout::LeftToRight);
}

void AirDossier::aboutToFold()
{
    verifyBox->hide();
}

void AirDossier::showAutoDelete()
{
    const QString value = info.autoDelete > 0 ? AirStrings::autoDeletePeriod(info.autoDelete)
                                              : AirStrings::text(Text::AutoDeleteOff);
    autoDeleteButton->setText(value);
    // A screen reader hears the row whole: its title, then its value.
    autoDeleteButton->setAccessibleName(AirStrings::text(Text::AutoDeleteTitle));
    autoDeleteButton->setAccessibleDescription(value);
    autoDeleteButton->updateGeometry();
    autoDeleteTurns.stop();
    Air::AutoDelete::Notice notice = info.autoDeleteNotice;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    if (notice == Air::AutoDelete::Notice::Waiting && info.autoDeleteNoticeTurnsAtMs > 0) {
        if (now >= info.autoDeleteNoticeTurnsAtMs) {
            notice = Air::AutoDelete::Notice::Unsupported;
        } else {
            autoDeleteTurns.start(static_cast<int>(
                std::min<qint64>(info.autoDeleteNoticeTurnsAtMs - now + 50, 24LL * 3600 * 1000)));
        }
    }
    switch (notice) {
    case Air::AutoDelete::Notice::None:
        autoDeleteNote->clear();
        break;
    case Air::AutoDelete::Notice::Waiting:
        autoDeleteNote->setText(AirStrings::text(Text::AutoDeleteWaiting).arg(Names::isolate(info.name)));
        break;
    case Air::AutoDelete::Notice::Unsupported:
        autoDeleteNote->setText(
            AirStrings::text(Text::AutoDeleteUnsupported).arg(Names::isolate(info.name)));
        break;
    }
    autoDeleteNote->setVisible(notice != Air::AutoDelete::Notice::None);
}

void AirDossier::showMuteState()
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

void AirDossier::showQr()
{
    showAirQr(this, AirStrings::text(Text::QrKeyHeading).arg(Names::isolate(info.name)), info.publicKey,
              AirStrings::text(Text::QrKeySubtitle));
}
