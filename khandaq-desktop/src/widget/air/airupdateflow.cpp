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

#include "airupdateflow.h"

#include "src/net/updatecheck.h"
#include "src/net/updateinstaller.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDebug>
#include <QDesktopServices>
#include <QLabel>
#include <QUrl>
#include <QVBoxLayout>

#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
using Stage = UpdateInstaller::Stage;
using Failure = UpdateInstaller::Failure;
using UpdatePolicy::Action;
namespace Space = AirTokens::Space;

namespace {
/** How often the copy is asked whether it is still busy, while something waits for it. */
constexpr int pollMs = 2000;

const AirStyle& air()
{
    return AirStyle::instance();
}

Text failureText(Failure failure)
{
    switch (failure) {
    case Failure::None:
    case Failure::Download:
        break;
    case Failure::Integrity:
        return Text::UpdateFailedIntegrity;
    case Failure::Unpack:
        return Text::UpdateFailedUnpack;
    case Failure::Declined:
        return Text::UpdateFailedDeclined;
    case Failure::Start:
        return Text::UpdateFailedStart;
    case Failure::Install:
        return Text::UpdateFailedInstall;
    }
    return Text::UpdateFailedDownload;
}

/** The installer works on its own now: Update would start nothing more. */
bool underWay(Stage stage)
{
    return stage == Stage::Downloading || stage == Stage::Preparing || stage == Stage::Waiting
           || stage == Stage::Installing || stage == Stage::Restarting;
}

QLabel* wordsLabel(QWidget* parent, const char* name)
{
    auto* const label = new QLabel(parent);
    label->setObjectName(QLatin1String(name));
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    return label;
}
} // namespace

AirUpdateFlow::AirUpdateFlow(UpdateCheck& check_, UpdateInstaller& installer_,
                             std::function<bool()> busy_, QWidget* window_)
    : QObject(window_)
    , check{check_}
    , installer{installer_}
    , isBusy{std::move(busy_)}
    , window{window_}
{
    soon.setSingleShot(true);
    soon.setInterval(0);
    connect(&soon, &QTimer::timeout, this, &AirUpdateFlow::run);
    busyPoll.setInterval(pollMs);
    connect(&busyPoll, &QTimer::timeout, this, &AirUpdateFlow::poll);
    connect(&check, &UpdateCheck::changed, this, &AirUpdateFlow::evaluate);
    // A check the person asked for that finds nothing, or fails, opens no window later on.
    connect(&check, &UpdateCheck::upToDate, this, [this] { manualPending = false; });
    connect(&check, &UpdateCheck::updateCheckFailed, this, [this] { manualPending = false; });
    connect(&installer, &UpdateInstaller::changed, this, &AirUpdateFlow::evaluate);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirUpdateFlow::restyle);
    Translator::registerHandler(std::bind(&AirUpdateFlow::refresh, this), this);
}

AirUpdateFlow::~AirUpdateFlow()
{
    Translator::unregister(this);
}

void AirUpdateFlow::evaluate()
{
    // Many reasons may come at once (a check concludes, the installer moves on): one look.
    soon.start();
}

void AirUpdateFlow::checkRequested()
{
    manualPending = true;
}

void AirUpdateFlow::install()
{
    if (!check.hasOffer() || underWay(installer.stage())) {
        return;
    }
    qInfo() << "Update: Update pressed for" << check.entry()->version;
    installer.install(check.offer());
    evaluate();
}

void AirUpdateFlow::later()
{
    const UpdatePolicy::Entry* const entry = check.entry();
    if (!entry) {
        return;
    }
    // A download that is running, or an update that waits, stops with the band that shows it.
    const Stage stage = installer.stage();
    if (stage == Stage::Downloading || stage == Stage::Waiting) {
        installer.cancel();
    }
    const UpdatePolicy::Decision decided = decision();
    check.later(decided.kind.isEmpty() ? entry->kind : decided.kind);
}

void AirUpdateFlow::whenIdle(std::function<void()> action)
{
    if (!busy()) {
        action();
        return;
    }
    qInfo() << "Update: waits until the call, the voice recording or the file transfer ends";
    idleActions.append(std::move(action));
    busyPoll.start();
}

bool AirUpdateFlow::busy() const
{
    return isBusy && isBusy();
}

UpdatePolicy::Decision AirUpdateFlow::decision() const
{
    return check.decide(busy(), false);
}

bool AirUpdateFlow::bandWanted() const
{
    if (underWay(installer.stage())) {
        return true;
    }
    // After Later the band goes too, also once the window has shown in this run.
    return decision().action != Action::None && !check.laterHolds();
}

bool AirUpdateFlow::windowOpen() const
{
    return !dialog.isNull();
}

QString AirUpdateFlow::statusWords(const UpdateInstaller& installer)
{
    switch (installer.stage()) {
    case Stage::Idle:
        break;
    case Stage::Downloading:
        return AirStrings::text(Text::UpdateDownloading).arg(AirStrings::appNumber(installer.percent()));
    case Stage::Preparing:
        return AirStrings::text(Text::UpdatePreparing);
    case Stage::Waiting:
        return AirStrings::text(Text::UpdateWaiting);
    case Stage::Installing:
        return AirStrings::text(Text::UpdateInstalling);
    case Stage::Restarting:
        return AirStrings::text(Text::UpdateRestarting);
    case Stage::Manual:
        return installer.command().isEmpty()
                   ? AirStrings::text(Text::UpdateManualFile)
                   : AirStrings::text(Text::UpdateManualDeb).arg(installer.command());
    case Stage::Failed: {
        QString words = AirStrings::text(failureText(installer.failure()));
        // The package manager failed: the command, to try by hand.
        if (!installer.command().isEmpty()) {
            words += QLatin1Char('\n') + AirStrings::text(Text::UpdateManualDeb).arg(installer.command());
        }
        return words;
    }
    }
    return {};
}

void AirUpdateFlow::poll()
{
    run();
}

void AirUpdateFlow::run()
{
    const bool nowBusy = busy();
    if (!nowBusy) {
        // The call, the recording or the transfer ended: what waited for it goes on.
        installer.resume();
        const QVector<std::function<void()>> actions = std::move(idleActions);
        idleActions.clear();
        for (const auto& action : actions) {
            action();
        }
    }

    const bool manual = manualPending && !check.checking();
    const UpdatePolicy::Decision decided = check.decide(nowBusy, manual);
    if (manual) {
        manualPending = false;
    }
    if (decided.why != lastWhy) {
        qInfo() << "Update window:" << decided.why;
        lastWhy = decided.why;
    }

    if (dialog) {
        if (nowBusy && required) {
            // A call came while the required window was up: it makes way, and comes back after.
            close();
        } else if (!required && decided.action == Action::Required && !continued) {
            // The offer became required while its window was up.
            close();
        } else if (!check.entry()) {
            close();
        } else {
            refresh();
        }
    }
    // A dialog, a menu or a modal window of the app is in the way of a window in front: look again
    // once it is answered. A window behind another one waits for its activation instead.
    bool heldBack = false;
    if (!dialog) {
        const bool wanted = decided.action == Action::Prompt
                            || (decided.action == Action::Required && !continued);
        if (wanted && canShow()) {
            show(decided);
        } else if (wanted) {
            heldBack = window && window->isVisible() && window->isActiveWindow();
        }
    }
    emit changed();

    const bool waits = installer.stage() == Stage::Waiting || !idleActions.isEmpty() || dialog
                       || heldBack || decided.why == QLatin1String("busy")
                       || decided.why == QLatin1String("required-busy");
    if (waits && !busyPoll.isActive()) {
        busyPoll.start();
    } else if (!waits) {
        busyPoll.stop();
    }
}

bool AirUpdateFlow::canShow() const
{
    // Never over another question of the app, a menu or a window of its own, and only to a person
    // who looks at the window.
    const QWidget* const shown = window.data();
    return shown && shown->isVisible() && !shown->isMinimized() && shown->isActiveWindow()
           && !AirDialog::anyOpen() && !QApplication::activeModalWidget()
           && !QApplication::activePopupWidget();
}

void AirUpdateFlow::show(const UpdatePolicy::Decision& decided)
{
    if (!check.entry()) {
        return;
    }
    required = decided.action == Action::Required;
    shownKind = required ? QStringLiteral("important") : decided.kind;
    continueOffered = false;

    auto* const content = new QWidget;
    content->setObjectName(QStringLiteral("airUpdateContent"));
    auto* const layout = new QVBoxLayout(content);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(Space::s8);
    versionsLabel = wordsLabel(content, "updateVersions");
    // The numbers are selected and copied as they are.
    versionsLabel->setTextInteractionFlags(Qt::TextSelectableByMouse);
    reasonLabel = wordsLabel(content, "updateReason");
    detailLabel = wordsLabel(content, "updateDetail");
    notesTitle = wordsLabel(content, "updateNotesTitle");
    notesLabel = wordsLabel(content, "updateNotesText");
    moreButton = new AirButton(AirButton::Kind::Quiet, content);
    moreButton->setObjectName(QStringLiteral("updateMore"));
    busyLabel = wordsLabel(content, "updateBusy");
    statusLabel = wordsLabel(content, "updateStatus");
    layout->addWidget(versionsLabel);
    layout->addWidget(reasonLabel);
    layout->addWidget(detailLabel);
    layout->addSpacing(Space::s4);
    layout->addWidget(notesTitle);
    layout->addWidget(notesLabel);
    layout->addWidget(moreButton, 0, Qt::AlignLeading);
    layout->addWidget(busyLabel);
    layout->addWidget(statusLabel);
    connect(moreButton, &AirButton::clicked, this, [this] {
        const UpdatePolicy::Entry* const entry = check.entry();
        // Only an address on khandaq.org is ever read from the manifest (UpdatePolicy::read).
        if (entry && !entry->notesUrl.isEmpty()) {
            QDesktopServices::openUrl(QUrl(entry->notesUrl));
        }
    });

    AirDialog* const made =
        AirDialog::confirm(window, QString(), QString(), AirStrings::text(Text::UpdateInstall),
                           AirDialog::Verb::Ink, [this] { install(); });
    if (!made) {
        delete content;
        versionsLabel = reasonLabel = detailLabel = notesTitle = notesLabel = busyLabel = statusLabel =
            nullptr;
        moreButton = nullptr;
        return;
    }
    dialog = made;
    made->setObjectName(QStringLiteral("airUpdateWindow"));
    made->setContent(content);
    if (required) {
        made->hold();
    } else {
        made->setCancelText(AirStrings::text(Text::UpdateLater));
    }
    connect(made, &AirDialog::finished, this, [this](bool confirmed) {
        // Later, Esc or a click beside the window put the version off; a window the app closed
        // itself (a call came) and the required one never do.
        if (!confirmed && !required && !closing) {
            check.later(shownKind);
        }
        versionsLabel = reasonLabel = detailLabel = notesTitle = notesLabel = busyLabel = statusLabel =
            nullptr;
        moreButton = nullptr;
        dialog.clear();
        evaluate();
    });
    check.markShown();
    qInfo() << "Update window: shown," << (required ? "required" : shownKind) << "for"
            << check.entry()->version;
    refresh();
}

void AirUpdateFlow::close()
{
    if (AirDialog* const open = dialog.data()) {
        closing = true;
        open->cancel();
        closing = false;
    }
}

void AirUpdateFlow::refresh()
{
    AirDialog* const open = dialog.data();
    const UpdatePolicy::Entry* const entry = check.entry();
    if (!open || !versionsLabel || !entry) {
        return;
    }
    const QString language = Translator::locale().name();
    open->setTitle(AirStrings::text(required ? Text::UpdateTitleRequired
                                    : shownKind == QLatin1String("important") ? Text::UpdateTitleImportant
                                                                               : Text::UpdateTitle));
    versionsLabel->setText(
        AirStrings::text(Text::UpdateCurrent).arg(UpdateManifest::toString(check.runningVersion()))
        + QLatin1Char('\n') + AirStrings::text(Text::UpdateNew).arg(entry->version));

    const bool blocking = required && entry->hasMinimum;
    reasonLabel->setText(entry->minimum.reason == QLatin1String("security")
                             ? AirStrings::text(Text::UpdateReasonSecurity)
                             : AirStrings::text(Text::UpdateReasonCompatibility));
    reasonLabel->setVisible(blocking);
    const QString detail = entry->minimum.detail.value(UpdatePolicy::pickNotes(entry->minimum.detail, language));
    detailLabel->setText(detail);
    detailLabel->setVisible(blocking && !detail.isEmpty());

    const QString notes = entry->notes.value(UpdatePolicy::pickNotes(entry->notes, language));
    notesTitle->setText(AirStrings::text(Text::UpdateNotes));
    notesTitle->setVisible(!notes.isEmpty());
    notesLabel->setText(notes);
    notesLabel->setVisible(!notes.isEmpty());
    moreButton->setText(AirStrings::text(Text::UpdateMore));
    moreButton->setVisible(!entry->notesUrl.isEmpty());

    const bool nowBusy = busy();
    busyLabel->setText(AirStrings::text(Text::UpdateBusy));
    busyLabel->setVisible(nowBusy);
    const QString status = statusWords(installer);
    statusLabel->setText(status);
    statusLabel->setVisible(!status.isEmpty());
    const Stage stage = installer.stage();
    // The command to copy, after the package manager could not install the package.
    statusLabel->setTextInteractionFlags(installer.command().isEmpty() ? Qt::NoTextInteraction
                                                                       : Qt::TextSelectableByMouse);
    open->setVerbEnabled(!nowBusy && !underWay(stage));
    if (required && !continueOffered && (stage == Stage::Failed || stage == Stage::Manual)) {
        // The update could not be made here: the app goes on until the next start.
        continueOffered = true;
        open->addChoice(AirStrings::text(Text::UpdateContinue), [this] {
            qInfo() << "Update window: Continue for now";
            continued = true;
            evaluate();
        });
    }
    open->setAccessibleDescription(versionsLabel->text());
    restyle();
    open->contentChanged();
}

void AirUpdateFlow::restyle()
{
    if (!versionsLabel) {
        return;
    }
    const bool failed = installer.stage() == Stage::Failed;
    const struct
    {
        QLabel* label;
        TextRole role;
        Color color;
    } looks[] = {{versionsLabel, TextRole::Caption, Color::Ink2},
                 {reasonLabel, TextRole::Body, Color::Ink},
                 {detailLabel, TextRole::Body, Color::Ink2},
                 {notesTitle, TextRole::Label, Color::Ink},
                 {notesLabel, TextRole::Body, Color::Ink2},
                 {busyLabel, TextRole::Caption, Color::Ink2},
                 {statusLabel, TextRole::Caption, failed ? Color::Danger : Color::Ink2}};
    for (const auto& look : looks) {
        look.label->setFont(air().font(look.role));
        AirPaint::textColor(look.label, air().color(look.color));
    }
}
