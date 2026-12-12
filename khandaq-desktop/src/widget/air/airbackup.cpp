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

#include "airbackup.h"

#include "src/model/air/airstart.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/profilebackupexport.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QBoxLayout>
#include <QDate>
#include <QDebug>
#include <QDir>
#include <QFileDialog>
#include <QFileInfo>
#include <QFutureWatcher>
#include <QLabel>
#include <QLineEdit>
#include <QMouseEvent>
#include <QPointer>
#include <QSaveFile>
#include <QStorageInfo>
#include <QTimer>
#include <QtConcurrent/QtConcurrentRun>

#include <atomic>
#include <memory>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Space = AirTokens::Space;

namespace AirBackup {

namespace {

const AirStyle& air()
{
    return AirStyle::instance();
}

QString words(Text which)
{
    return AirStrings::text(which);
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

/** A switch at the start edge, its words beside it and what it means under them; a click on the words turns it. */
class SwitchRow : public QWidget
{
public:
    SwitchRow(const QString& title, const QString& meaning, bool on, QWidget* parent)
        : QWidget(parent)
    {
        auto* const row = new QHBoxLayout(this);
        row->setContentsMargins(0, 0, 0, 0);
        row->setSpacing(Space::s12);
        toggle = new AirSwitch(this);
        toggle->setChecked(on);
        toggle->setAccessibleName(title);
        row->addWidget(toggle, 0, Qt::AlignTop);
        auto* const text = new QVBoxLayout;
        text->setSpacing(Space::s2);
        QLabel* const label = makeLabel(TextRole::Body, Color::Ink, this);
        label->setText(title);
        text->addWidget(label);
        if (!meaning.isEmpty()) {
            QLabel* const note = makeLabel(TextRole::Caption, Color::Ink2, this);
            note->setText(meaning);
            text->addWidget(note);
        }
        row->addLayout(text, 1);
    }

    AirSwitch* toggle = nullptr;

protected:
    void mousePressEvent(QMouseEvent* event) override
    {
        event->setAccepted(event->button() == Qt::LeftButton);
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        if (event->button() == Qt::LeftButton && rect().contains(event->pos())) {
            toggle->click();
        }
    }
};

/** Why a new password waits, in the words of the start window (W8, W9); empty when it may be taken. */
QString passwordRefusal(const QString& password, const QString& repeated)
{
    using Problem = Air::NewPasswordProblem;
    switch (Air::newPasswordProblem(password, repeated)) {
    case Problem::None:
        return QString();
    case Problem::Empty:
        return words(Text::StartPasswordEmpty);
    case Problem::Short:
        return words(Text::StartPasswordShort);
    case Problem::Weak:
        return words(Text::StartPasswordWeak);
    case Problem::RepeatFirst:
        return words(Text::StartPasswordRepeatFirst);
    case Problem::Mismatch:
        return words(Text::StartPasswordMismatch);
    }
    return QString();
}

QString sizeText(qint64 bytes)
{
    return AirStrings::byteSizeText(bytes, Translator::locale());
}

/** Where the backup goes: the dialog of the system, with .kbk added to a name typed without it. */
QString askPath(QWidget* window)
{
#ifdef KHANDAQ_SCREENSHOT_HOOK
    // Test builds: the walk of the screenshot hook names the place, as the dialog of the system would.
    const QString hooked = qEnvironmentVariable("KHANDAQ_BACKUP_PATH");
    if (!hooked.isEmpty()) {
        return hooked;
    }
#endif
    const QString name = ProfileBackup::fileName(QDate::currentDate());
    QFileDialog dialog(window, words(Text::BackupTitle), QDir::home().filePath(name), words(Text::BackupFilter));
    dialog.setAcceptMode(QFileDialog::AcceptSave);
    dialog.setDefaultSuffix(QLatin1String(ProfileBackup::suffix));
    if (dialog.exec() != QDialog::Accepted) {
        return QString();
    }
    return dialog.selectedFiles().value(0);
}

struct Work
{
    ProfileBackup::Made made;
    bool committed = false;
};

/** Seals the backup off the main thread, with a bar and Cancel over anchor's window (W14, W15, W16). */
void run(QWidget* anchor, const ProfileBackup::Snapshot& snapshot, const ProfileBackup::Choice& choice,
         const QString& path, const QString& password)
{
    const auto cancelled = std::make_shared<std::atomic<bool>>(false);
    const auto share = std::make_shared<std::atomic<int>>(0);
    // The bar: its dialog cannot be put aside; its one button is Cancel.
    AirDialog* const dialog = AirDialog::confirm(anchor, words(Text::BackupCreating), QString(), words(Text::Cancel),
                                                 AirDialog::Verb::Ink, [cancelled] { cancelled->store(true); });
    dialog->setObjectName(QStringLiteral("backupProgress"));
    dialog->hold();
    auto* const bar = new AirProgressBar;
    bar->setObjectName(QStringLiteral("backupBar"));
    bar->setAccessibleName(words(Text::BackupCreating));
    dialog->setContent(bar);
    const QPointer<AirDialog> holder(dialog);
    const QPointer<AirProgressBar> barHolder(bar);
    const QPointer<QWidget> origin(anchor);
    auto* const watcher = new QFutureWatcher<Work>(dialog);
    auto* const tick = new QTimer(dialog);
    tick->setInterval(100);
    QObject::connect(tick, &QTimer::timeout, bar, [barHolder, share] {
        if (barHolder) {
            barHolder->setProgress(share->load() / 1000.0);
        }
    });
    tick->start();
    QObject::connect(watcher, &QFutureWatcher<Work>::finished, watcher, [watcher, holder, origin, path] {
        const Work work = watcher->result();
        if (holder) {
            holder->cancel();
        }
        if (!origin) {
            return;
        }
        if (work.committed) {
            AirToast::post(origin, words(Text::BackupCreated));
            return;
        }
        if (work.made.refusal.code == QLatin1String(ProfileBackup::Code::cancelled)) {
            return;
        }
        qWarning() << "The backup was not made:" << work.made.refusal.code << work.made.refusal.detail;
        // Not enough room where it was to go, else the file could not be written there (W16).
        const QStorageInfo volume(QFileInfo(path).absolutePath());
        const bool full = volume.isValid() && volume.bytesAvailable() < 64LL * 1024 * 1024;
        AirDialog::notice(origin, words(Text::BackupTitle),
                          words(full ? Text::BackupNoSpace : Text::BackupNotWritten), work.made.refusal.detail);
    });
    watcher->setFuture(QtConcurrent::run([snapshot, choice, path, password, cancelled, share] {
        Work work;
        QSaveFile file(path);
        if (!file.open(QIODevice::WriteOnly)) {
            work.made.refusal.code = QLatin1String(ProfileBackup::Code::notWritten);
            work.made.refusal.detail = QStringLiteral("open");
            return work;
        }
        work.made = ProfileBackup::write(snapshot, choice, &file, password, [cancelled, share](double done) {
            share->store(static_cast<int>(done * 1000));
            return !cancelled->load();
        });
        if (work.made.refusal.refused()) {
            // Nothing of a backup that did not finish is left (7.6).
            file.cancelWriting();
            return work;
        }
        work.committed = file.commit();
        if (!work.committed) {
            work.made.refusal.code = QLatin1String(ProfileBackup::Code::notWritten);
            work.made.refusal.detail = QStringLiteral("commit");
        }
        return work;
    }));
}

} // namespace

void askExport(QWidget* anchor, IProfileInfo& info, const std::function<void()>& exportTox)
{
    IProfileInfo* const target = &info;
    const QPointer<QWidget> origin(anchor);
    // W1 to W4: the backup is the verb; the .tox file is the way under it.
    AirDialog* const dialog = AirDialog::confirm(anchor, words(Text::YouExport), words(Text::BackupExportLine),
                                                 words(Text::BackupMake), AirDialog::Verb::Ink, [origin, target] {
                                                     if (origin) {
                                                         askBackup(origin, *target);
                                                     }
                                                 });
    dialog->setObjectName(QStringLiteral("exportProfileSheet"));
    QWidget* const tox = dialog->addChoice(words(Text::BackupExportTox), exportTox);
    tox->setObjectName(QStringLiteral("exportTox"));
}

void askBackup(QWidget* anchor, IProfileInfo& info, const QString& path)
{
    ProfileBackup::Snapshot sizes;
    if (!info.backupSnapshot(&sizes)) {
        return;
    }
    IProfileInfo* const target = &info;
    auto* const content = new QWidget;
    auto* const column = new QVBoxLayout(content);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s12);
    auto* const pass = new AirSecretField(content);
    pass->setObjectName(QStringLiteral("backupPassword"));
    pass->setPlaceholder(words(Text::BackupPassword));
    auto* const repeat = new AirSecretField(content);
    repeat->setObjectName(QStringLiteral("backupRepeat"));
    repeat->setPlaceholder(words(Text::BackupRepeat));
    auto* const note = new AirFieldNote(content);
    note->setObjectName(QStringLiteral("backupPasswordNote"));
    note->setHint(words(Text::StartPasswordRule));
    column->addWidget(pass);
    column->addWidget(repeat);
    column->addWidget(note);
    auto* const files = new SwitchRow(words(Text::BackupIncludeFiles).arg(sizeText(sizes.filesBytes())),
                                      words(Text::BackupIncludeFilesNote), true, content);
    files->setObjectName(QStringLiteral("backupIncludeFiles"));
    files->toggle->setObjectName(QStringLiteral("backupIncludeFilesSwitch"));
    column->addWidget(files);
    SwitchRow* photos = nullptr;
    // Include my photos: only while a photo of a wallpaper is here (B7, W12).
    if (sizes.hasPhotos()) {
        photos = new SwitchRow(words(Text::BackupIncludePhotos).arg(sizeText(sizes.photosBytes())), QString(), false,
                               content);
        photos->setObjectName(QStringLiteral("backupIncludePhotos"));
        photos->toggle->setObjectName(QStringLiteral("backupIncludePhotosSwitch"));
        column->addWidget(photos);
    }
    const QPointer<QWidget> origin(anchor);
    const QPointer<AirSecretField> passHolder(pass);
    const QPointer<AirSecretField> repeatHolder(repeat);
    const QPointer<AirSwitch> filesHolder(files->toggle);
    const QPointer<AirSwitch> photosHolder(photos ? photos->toggle : nullptr);
    AirDialog* const dialog = AirDialog::confirm(
        anchor, words(Text::BackupTitle), words(Text::BackupWarning), words(Text::BackupChoosePlace),
        AirDialog::Verb::Ink, [origin, target, path, passHolder, repeatHolder, filesHolder, photosHolder] {
            if (!origin || !passHolder) {
                return;
            }
            const QString password = passHolder->text();
            if (!passwordRefusal(password, repeatHolder ? repeatHolder->text() : QString()).isEmpty()) {
                return;
            }
            ProfileBackup::Choice choice;
            choice.includeFiles = filesHolder && filesHolder->isChecked();
            choice.includePhotos = photosHolder && photosHolder->isChecked();
            passHolder->clear();
            if (repeatHolder) {
                repeatHolder->clear();
            }
            const QString chosen = path.isEmpty() ? askPath(origin->window()) : path;
            // The dialog of the system runs its own loop: the page may be gone when it closes.
            if (!origin || chosen.isEmpty()) {
                return;
            }
            // What goes in is taken now, at one moment (7.3), and sealed off the main thread.
            ProfileBackup::Snapshot snapshot;
            if (!target->backupSnapshot(&snapshot)) {
                return;
            }
            run(origin, snapshot, choice, chosen, password);
        });
    dialog->setObjectName(QStringLiteral("backupSheet"));
    dialog->setContent(content);
    dialog->addFocusable(pass->edit());
    dialog->addFocusable(repeat->edit());
    dialog->addFocusable(files->toggle);
    if (photos) {
        dialog->addFocusable(photos->toggle);
    }
    const QPointer<AirDialog> dialogHolder(dialog);
    const auto refresh = [dialogHolder, passHolder, repeatHolder, note] {
        if (!dialogHolder || !passHolder || !repeatHolder) {
            return;
        }
        const QString refusal = passwordRefusal(passHolder->text(), repeatHolder->text());
        // The rule under the fields while nothing is typed; why the verb waits once something is.
        if (refusal.isEmpty() || passHolder->text().isEmpty()) {
            note->clear();
        } else {
            note->showRefusal(refusal);
        }
        dialogHolder->setVerbEnabled(refusal.isEmpty());
    };
    QObject::connect(pass, &AirSecretField::changed, dialog, refresh);
    QObject::connect(repeat, &AirSecretField::changed, dialog, refresh);
    QObject::connect(pass, &AirSecretField::submitted, dialog,
                     [repeatHolder] { if (repeatHolder) { repeatHolder->edit()->setFocus(Qt::TabFocusReason); } });
    QObject::connect(repeat, &AirSecretField::submitted, dialog, [dialogHolder] {
        if (dialogHolder) {
            dialogHolder->accept();
        }
    });
    refresh();
    pass->edit()->setFocus(Qt::OtherFocusReason);
}

} // namespace AirBackup
