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

#include "airlockflow.h"

#include "airlockscreen.h"
#include "airoverlay.h"
#include "airstartparts.h"
#include "airstrings.h"

#include "src/persistence/locklevel.h"
#include "src/persistence/locksession.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilefile.h"
#include "src/persistence/spaceprofile.h"
#include "src/persistence/spaces.h"
#include "src/model/names/namerules.h"

#include <QFileInfo>
#include <QFontDatabase>
#include <QFutureWatcher>
#include <QLabel>
#include <QLocale>
#include <QLineEdit>
#include <QPointer>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>

#include <initializer_list>
#include <memory>
#include <utility>

namespace {
using AirStrings::Text;
using LockVault::Format;

QString words(Text text)
{
    return AirStrings::text(text);
}

void wipe(QString& text)
{
    text.fill(QChar(0));
    text.clear();
}

/** Runs job off the GUI thread, then then on it while context lives. */
template <typename T>
void offThread(QObject* context, std::function<T()> job, std::function<void(T)> then)
{
    auto* const watcher = new QFutureWatcher<T>(context);
    QObject::connect(watcher, &QFutureWatcher<T>::finished, context, [watcher, then] {
        const T value = watcher->result();
        watcher->deleteLater();
        then(value);
    });
    watcher->setFuture(QtConcurrent::run(job));
}

AirSecretField* secretField(const QString& name, const QString& placeholder, Format format)
{
    auto* const field = new AirSecretField;
    field->setObjectName(name);
    field->setPlaceholder(placeholder);
    QLineEdit* const edit = field->edit();
    Qt::InputMethodHints hints = Qt::ImhSensitiveData | Qt::ImhNoPredictiveText | Qt::ImhNoAutoUppercase;
    if (format != Format::Password) {
        hints |= Qt::ImhPreferNumbers;
        edit->setMaxLength(static_cast<int>(format));
    }
    edit->setInputMethodHints(hints);
    return field;
}

QWidget* column(std::initializer_list<QWidget*> widgets)
{
    auto* const box = new QWidget;
    auto* const layout = new QVBoxLayout(box);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(8);
    for (QWidget* const widget : widgets) {
        layout->addWidget(widget);
    }
    return box;
}

/** Ends the flow when the dialog is closed without its verb. */
void cancelEnds(AirDialog* dialog, const AirLockFlow::Done& done)
{
    QObject::connect(dialog, &AirDialog::finished, dialog, [done](bool confirmed) {
        if (!confirmed) {
            done(false);
        }
    });
}

void failed(const QPointer<QWidget>& over, const QString& message)
{
    if (over) {
        AirDialog::notice(over, words(Text::LockFailedTitle), message);
    }
}

/** A new PIN or password refused, in the same words whatever the reason (7.2). */
void refuse(const QPointer<QWidget>& over, const QString& title, Format format)
{
    if (over) {
        AirDialog::notice(over, title,
                          words(format == Format::Password ? Text::LockCannotUsePassword : Text::LockCannotUse));
    }
}

/**
 * A new PIN or password in format, typed twice: typed takes it once both agree and it is not weak (7.2); else the
 * same words whatever the reason, and done(false).
 */
void askNew(QWidget* anchor, const QString& title, const QString& message, const QString& verb, Format format,
            std::function<void(std::shared_ptr<QString>)> typed, AirLockFlow::Done done)
{
    const bool password = format == Format::Password;
    AirSecretField* const first =
        secretField(QStringLiteral("lockNewField"), words(password ? Text::LockNewPassword : Text::LockNewPin), format);
    AirSecretField* const second = secretField(QStringLiteral("lockAgainField"),
                                               words(password ? Text::LockAgainPassword : Text::LockAgain), format);
    const QPointer<AirSecretField> one(first);
    const QPointer<AirSecretField> two(second);
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    AirDialog* const dialog =
        AirDialog::confirm(anchor, title, message, verb, AirDialog::Verb::Ink,
                           [one, two, over, title, format, password, typed, done] {
            if (!one || !two) {
                done(false);
                return;
            }
            const std::shared_ptr<QString> chosen = std::make_shared<QString>(one->text());
            QString again = two->text();
            one->clear();
            two->clear();
            const bool same = *chosen == again;
            wipe(again);
            if (!same || !LockSetup::acceptable(*chosen, format)) {
                wipe(*chosen);
                if (over) {
                    // KHANDAQ (K5, X-2; DESIGN-spaces.md 13.2): the words of the format set, a PIN or a password.
                    const Text refusal = password ? Text::LockCannotUsePassword : Text::LockCannotUse;
                    const Text mismatch = password ? Text::LockNoMatchPassword : Text::LockNoMatch;
                    AirDialog::notice(over, title, words(same ? refusal : mismatch));
                }
                done(false);
                return;
            }
            typed(chosen);
        });
    if (!dialog) {
        delete first;
        delete second;
        done(false);
        return;
    }
    dialog->setContent(column({first, second}));
    cancelEnds(dialog, done);
    QObject::connect(first, &AirSecretField::submitted, second, [two] {
        if (two) {
            two->edit()->setFocus(Qt::OtherFocusReason);
        }
    });
    QObject::connect(second, &AirSecretField::submitted, dialog, [dialog] { dialog->accept(); });
    first->edit()->setFocus(Qt::OtherFocusReason);
}

/**
 * The PIN or password in force, tried as at the lock screen, on the one counter: opened takes the slot it opened.
 * A wrong one, a wait and the erase end the flow with done(false).
 */
void askCurrent(QWidget* anchor, const AirLockFlow::Place& place, const QString& title, const QString& message,
                const QString& verb, std::function<void(std::shared_ptr<LockVault::Opened>)> opened,
                AirLockFlow::Done done, AirSecretField* extra = nullptr,
                std::shared_ptr<QString> extraText = std::shared_ptr<QString>(),
                AirDialog::Verb kind = AirDialog::Verb::Ink)
{
    Format format = Format::Six;
    if (!LockSession::exists(place.folder, &format)) {
        done(false);
        return;
    }
    const bool password = format == Format::Password;
    AirSecretField* const field = secretField(
        QStringLiteral("lockCurrentField"), words(password ? Text::LockCurrentPassword : Text::LockCurrentPin), format);
    const QPointer<AirSecretField> typed(field);
    const QPointer<AirSecretField> second(extra);
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    AirDialog* const dialog = AirDialog::confirm(anchor, title, message, verb, kind, [typed, second,
                                                                                                     extraText, over,
                                                                                                     place, password,
                                                                                                     opened, done] {
        if (!typed || !over) {
            done(false);
            return;
        }
        QString text = typed->text();
        typed->clear();
        // KHANDAQ (task 18, D6): what the second field holds, read with the first and cleared at once.
        if (second && extraText) {
            *extraText = second->text();
            second->clear();
        }
        LockSession* const session = place.makeSession ? place.makeSession(over.data())
                                                       : new LockSession(place.folder, place.eraseOn, over.data());
        const int expected = place.slot;
        QObject::connect(session, &LockSession::opened, session,
                         [session, over, password, expected, opened, done](int, bool) {
                             const std::shared_ptr<LockVault::Opened> slot = std::make_shared<LockVault::Opened>();
                             const bool kept = session->takeOpened(*slot);
                             session->deleteLater();
                             if (!kept) {
                                 failed(over, words(Text::LockFailedMessage));
                                 done(false);
                                 return;
                             }
                             // KHANDAQ (task 18, D8): the PIN of the other space is not the PIN in force here; it
                             // is said as a wrong one, as the lock screen says nothing of spaces.
                             if (slot->slot != expected) {
                                 failed(over, AirLockScreen::wrongWords(password, -1));
                                 done(false);
                                 return;
                             }
                             opened(slot);
                         });
        QObject::connect(session, &LockSession::wrong, session,
                         [session, over, password, done](int remaining, qint64 wait) {
                             session->deleteLater();
                             // KHANDAQ (K5, X-2; DESIGN-spaces.md 7.3): the refusal, the wait, then the tries left.
                             const QString said =
                                 wait > 0 ? AirLockScreen::wrongWords(password, -1) + QLatin1Char(' ')
                                                + AirLockScreen::waitWords(wait, remaining)
                                          : AirLockScreen::wrongWords(password, remaining);
                             failed(over, said);
                             done(false);
                         });
        QObject::connect(session, &LockSession::refused, session, [session, over, done](qint64 wait) {
            session->deleteLater();
            failed(over, AirLockScreen::waitWords(wait));
            done(false);
        });
        // KHANDAQ (DESIGN-spaces.md 5.5): the binding gave no answer: not a wrong PIN, nothing counted.
        QObject::connect(session, &LockSession::unbound, session, [session, over, done] {
            session->deleteLater();
            failed(over, words(Text::LockUnbound));
            done(false);
        });
        QObject::connect(session, &LockSession::eraseDue, session, [session, place, done] {
            session->deleteLater();
            done(false);
            if (place.eraseDue) {
                place.eraseDue();
            }
        });
        session->attemptPin(std::move(text));
    });
    if (!dialog) {
        delete field;
        delete extra;
        done(false);
        return;
    }
    if (extra) {
        dialog->setContent(column({field, extra}));
        QObject::connect(field, &AirSecretField::submitted, extra, [second] {
            if (second) {
                second->edit()->setFocus(Qt::OtherFocusReason);
            }
        });
        QObject::connect(extra, &AirSecretField::submitted, dialog, [dialog] { dialog->accept(); });
    } else {
        dialog->setContent(field);
        QObject::connect(field, &AirSecretField::submitted, dialog, [dialog] { dialog->accept(); });
    }
    cancelEnds(dialog, done);
    field->edit()->setFocus(Qt::OtherFocusReason);
}

/** What a step that wrote a vault says: its recovery key once, or the failure. */
void finishWith(const QPointer<QWidget>& over, const LockSetup::Result& result, Text said, AirLockFlow::Done done)
{
    if (!result.written) {
        failed(over, words(Text::LockFailedMessage));
        done(false);
        return;
    }
    if (!over || result.recoveryKey.isEmpty()) {
        if (over) {
            AirToast::post(over, words(said));
        }
        done(true);
        return;
    }
    AirLockFlow::showRecoveryKey(over, result.recoveryKey, [over, said, done] {
        if (over) {
            AirToast::post(over, words(said));
        }
        done(true);
    });
}
void wipeBytes(QByteArray& bytes)
{
    bytes.fill('\0');
    bytes.clear();
}

/**
 * KHANDAQ (task 18, D6): after a lock made anew under sk without the old SK, the open profile's .lockkey sealed again
 * with the password that opened the lock; every other one, which nothing opens now, goes (each profile still opens
 * with its password).
 */
void sealAgain(const QString& folder, const QString& open, const LockVault::SecretKey& sk,
               const std::shared_ptr<QString>& password)
{
    for (const QString& profile : LockLevel::profiles(folder)) {
        const bool resealed = profile == open && password && !password->isEmpty()
                              && LockLevel::write(folder, profile, sk, *password);
        if (!resealed) {
            LockLevel::remove(folder, profile);
        }
    }
}

/** Back to level 1 after the PIN in force opened slot (LockLevel::turnOff), off the GUI thread. */
void levelTwoBack(const QPointer<QWidget>& over, const AirLockFlow::Place& place,
                  const std::shared_ptr<LockVault::Opened>& slot, const AirLockFlow::Done& done)
{
    if (!over) {
        done(false);
        return;
    }
    offThread<bool>(
        over.data(),
        [place, slot]() -> bool {
            return LockLevel::turnOff(place.folder, place.profile.name, slot->contents.sk, place.profile.autoLogin,
                                      place.profile.store);
        },
        [over, done](bool back) {
            if (!back) {
                failed(over, words(Text::LockFailedMessage));
                done(false);
                return;
            }
            if (over) {
                AirToast::post(over, words(Text::LockChanged));
            }
            done(true);
        });
}
} // namespace

namespace AirLockFlow {
void turnOn(QWidget* anchor, const Place& place, Done done)
{
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    const QString message = AirStrings::appDigits(words(Text::LockTurnOnMessage).arg(6).arg(4));
    askNew(anchor, words(Text::LockTurnOnTitle), message, words(Text::LockTurnOn), Format::Six,
           [over, place, done](std::shared_ptr<QString> typed) {
               if (!over) {
                   wipe(*typed);
                   done(false);
                   return;
               }
               const QString folder = place.folder;
               offThread<LockSetup::Result>(
                   over.data(),
                   [folder, typed]() -> LockSetup::Result {
                       const LockSetup::Result result = LockSetup::make(folder, *typed, Format::Six);
                       wipe(*typed);
                       return result;
                   },
                   [over, done](LockSetup::Result result) { finishWith(over, result, Text::LockIsOn, done); });
           },
           done);
}

void turnOff(QWidget* anchor, const Place& place, Done done)
{
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    if (levelTwoIsOn(place)) {
        // KHANDAQ (task 18, D6): the profile opens only through the lock, so the lock stays until that is off.
        askCurrent(anchor, place, words(Text::LockLevelTwoFirstQuestion), words(Text::LockLevelTwoFirstNote),
                   words(Text::LockTurnOff),
                   [over, place, done](std::shared_ptr<LockVault::Opened> slot) { levelTwoBack(over, place, slot, done); },
                   done);
        return;
    }
    askCurrent(anchor, place, words(Text::LockTurnOffTitle), words(Text::LockTurnOffMessage) + spaceEraseWords(),
               words(Text::LockTurnOff),
               [over, place, done](std::shared_ptr<LockVault::Opened>) {
                   if (!LockSetup::remove(place.folder)) {
                       failed(over, words(Text::LockFailedMessage));
                       done(false);
                       return;
                   }
                   if (over) {
                       AirToast::post(over, words(Text::LockIsOff));
                   }
                   done(true);
               },
               done);
}

void changePin(QWidget* anchor, const Place& place, Done done)
{
    Format format = Format::Six;
    if (!LockSession::exists(place.folder, &format)) {
        done(false);
        return;
    }
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    const QString title = words(format == Format::Password ? Text::LockChangePassword : Text::LockChangePin);
    askCurrent(anchor, place, title, QString(), words(Text::LockChange),
               [over, place, title, format, done](std::shared_ptr<LockVault::Opened> slot) {
                   if (!over) {
                       done(false);
                       return;
                   }
                   askNew(over, title, QString(), words(Text::LockSave), format,
                          [over, place, slot, title, format, done](std::shared_ptr<QString> typed) {
                              const QString folder = place.folder;
                              offThread<int>(
                                  over.data(),
                                  [folder, slot, typed]() -> int {
                                      const LockSetup::Change change = LockSetup::changePinOf(folder, *slot, *typed);
                                      wipe(*typed);
                                      return static_cast<int>(change);
                                  },
                                  [over, title, format, done](int change) {
                                      // KHANDAQ (task 18, D8): a PIN that opens the other space's slot, refused in
                                      // the words of a weak one (7.2).
                                      if (change == static_cast<int>(LockSetup::Change::Refused)) {
                                          refuse(over, title, format);
                                          done(false);
                                          return;
                                      }
                                      LockSetup::Result result;
                                      result.written = change == static_cast<int>(LockSetup::Change::Written);
                                      finishWith(over, result, Text::LockChanged, done);
                                  });
                          },
                          done);
               },
               done);
}

void changeFormat(QWidget* anchor, const Place& place, LockVault::Format format, Done done)
{
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    const QString title = words(Text::LockFormatTitle).arg(formatName(format));
    askCurrent(anchor, place, title, words(Text::LockFormatMessage) + spaceEraseWords(), words(Text::LockChange),
               [over, place, title, format, done](std::shared_ptr<LockVault::Opened> slot) {
                   if (!over) {
                       done(false);
                       return;
                   }
                   askNew(over, title, QString(), words(Text::LockSave), format,
                          [over, place, slot, format, done](std::shared_ptr<QString> typed) {
                              const QString folder = place.folder;
                              offThread<LockSetup::Result>(
                                  over.data(),
                                  [folder, slot, typed, format]() -> LockSetup::Result {
                                      const LockSetup::Result result =
                                          LockSetup::changeFormat(folder, *slot, *typed, format);
                                      wipe(*typed);
                                      return result;
                                  },
                                  [over, done](LockSetup::Result result) {
                                      finishWith(over, result, Text::LockChanged, done);
                                  });
                          },
                          done);
               },
               done);
}

void newRecoveryKey(QWidget* anchor, const Place& place, Done done)
{
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    askCurrent(anchor, place, words(Text::LockNewRecovery), words(Text::LockNewRecoveryDetail), words(Text::LockMake),
               [over, place, done](std::shared_ptr<LockVault::Opened> slot) {
                   const QString folder = place.folder;
                   if (!over) {
                       done(false);
                       return;
                   }
                   offThread<LockSetup::Result>(
                       over.data(), [folder, slot]() -> LockSetup::Result { return LockSetup::newRecoveryKey(folder, *slot); },
                       [over, done](LockSetup::Result result) { finishWith(over, result, Text::LockChanged, done); });
               },
               done);
}

void setAfterForgot(QWidget* anchor, const Place& place, const Kept& kept, Done done)
{
    Format format = Format::Six;
    if (!LockSession::exists(place.folder, &format)) {
        done(false);
        return;
    }
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    askNew(anchor, words(Text::LockSetNewTitle), words(Text::LockSetNewMessage), words(Text::LockSave), format,
           [over, place, kept, done](std::shared_ptr<QString> typed) {
               if (!over) {
                   wipe(*typed);
                   done(false);
                   return;
               }
               const QString folder = place.folder;
               const QString profile = place.profile.name;
               offThread<LockSetup::Result>(
                   over.data(),
                   [folder, profile, typed, kept]() -> LockSetup::Result {
                       LockSetup::Result result;
                       if (kept.slot && kept.slot->slot == 1) {
                           // KHANDAQ (task 18, D8): the second space's recovery key opened it: its slot again, with
                           // its SK, so its key.bin still opens; the main space's slot stays.
                           result = LockSetup::renew(folder, *typed, 1, kept.slot->contents);
                           wipe(*typed);
                           return result;
                       }
                       // KHANDAQ (task 18, D6): the SK a recovery key opened, kept; else a new one.
                       QByteArray fresh = kept.slot ? kept.slot->contents.sk.toByteArray()
                                                    : LockVault::randomBytes(LockVault::keySize);
                       LockVault::SlotContents contents;
                       contents.spaceId = QByteArray(LockVault::spaceIdSize, '\0');
                       contents.sk = LockVault::SecretKey::fromBytes(fresh);
                       wipeBytes(fresh);
                       // KHANDAQ (task 18, D8): the main space's slot again in the vault in force, so a second space
                       // stays; without one, the lock made anew, as before (LockSetup::renew).
                       result = LockSetup::renew(folder, *typed, 0, contents);
                       wipe(*typed);
                       if (result.written && !kept.slot) {
                           sealAgain(folder, profile, contents.sk, kept.password);
                       }
                       if (kept.password) {
                           wipe(*kept.password);
                       }
                       return result;
                   },
                   [over, done](LockSetup::Result result) { finishWith(over, result, Text::LockChanged, done); });
           },
           done);
}

Place::OpenProfile openProfile(const QString& name, bool encrypted, Paths& paths, bool autoLogin)
{
    Place::OpenProfile open;
    open.name = name;
    if (encrypted) {
        Paths* const kept = &paths;
        open.passwordOpens = [name, kept](const QString& password) {
            return Profile::passwordOpens(name, password, *kept);
        };
    }
    open.autoLogin = autoLogin;
    open.store = LockLevel::systemStore();
    return open;
}

bool levelTwoIsOn(const Place& place)
{
    return !place.profile.name.isEmpty() && LockLevel::isOn(place.folder, place.profile.name);
}

void levelTwoOn(QWidget* anchor, const Place& place, Done done)
{
    if (place.profile.name.isEmpty() || !place.profile.passwordOpens || !LockSession::exists(place.folder)) {
        done(false);
        return;
    }
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    // The profile's password, asked with the PIN in force: it goes under the SK, and it is the way back when the PIN is
    // forgotten, so it is checked against the profile's file first.
    AirSecretField* const field = secretField(QStringLiteral("lockLevelTwoPasswordField"),
                                              words(Text::StartPasswordPlaceholder), Format::Password);
    const std::shared_ptr<QString> password = std::make_shared<QString>();
    askCurrent(
        anchor, place, words(Text::LockLevelTwoQuestion), words(Text::LockLevelTwoWarning), words(Text::LockTurnOn),
        [over, place, password, done](std::shared_ptr<LockVault::Opened> slot) {
            if (!over) {
                wipe(*password);
                done(false);
                return;
            }
            enum Answer
            {
                Written,
                WrongPassword,
                NotWritten,
            };
            offThread<int>(
                over.data(),
                [place, slot, password]() -> int {
                    int answer = NotWritten;
                    if (password->isEmpty() || !place.profile.passwordOpens(*password)) {
                        answer = WrongPassword;
                    } else if (LockLevel::turnOn(place.folder, place.profile.name, slot->contents.sk, *password,
                                                 place.profile.store)) {
                        answer = Written;
                    }
                    wipe(*password);
                    return answer;
                },
                [over, done](int answer) {
                    if (answer != Written) {
                        failed(over, words(answer == WrongPassword ? Text::LockWrongPassword : Text::LockFailedMessage));
                        done(false);
                        return;
                    }
                    if (over) {
                        AirToast::post(over, words(Text::LockChanged));
                    }
                    done(true);
                });
        },
        done, field, password);
}

void levelTwoOff(QWidget* anchor, const Place& place, Done done)
{
    if (!levelTwoIsOn(place)) {
        done(false);
        return;
    }
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    askCurrent(anchor, place, words(Text::LockLevelTwo), QString(), words(Text::LockTurnOff),
               [over, place, done](std::shared_ptr<LockVault::Opened> slot) { levelTwoBack(over, place, slot, done); },
               done);
}

void showRecoveryKey(QWidget* anchor, const QByteArray& key, std::function<void()> done)
{
    auto* const text = new QLabel(LockVault::recoveryText(key));
    text->setObjectName(QStringLiteral("lockRecoveryKeyText"));
    text->setTextInteractionFlags(Qt::TextSelectableByMouse | Qt::TextSelectableByKeyboard);
    text->setLayoutDirection(Qt::LeftToRight);
    QFont font = QFontDatabase::systemFont(QFontDatabase::FixedFont);
    font.setPointSizeF(font.pointSizeF() * 1.25);
    text->setFont(font);
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    AirDialog* const dialog = AirDialog::confirm(anchor, words(Text::LockRecoveryTitle), words(Text::LockRecoveryMessage),
                                                 words(Text::LockRecoveryKept), AirDialog::Verb::Ink, [done] { done(); });
    if (!dialog) {
        delete text;
        done();
        return;
    }
    dialog->setContent(text);
    QObject::connect(dialog, &AirDialog::finished, dialog, [over, done](bool kept) {
        if (kept) {
            return;
        }
        // Declined: one sentence says what that means (11).
        if (over) {
            AirDialog::notice(over, words(Text::LockRecoveryDeclinedTitle), words(Text::LockRecoveryDeclined));
        }
        done();
    });
}

QString spaceEraseWords()
{
    return Spaces::enabled() ? QLatin1Char(' ') + words(Text::LockSpaceErases) : QString();
}

void createSpace(QWidget* anchor, const Place& place, bool fromFile, const QString& ownId,
                 std::function<QString(QWidget*)> pickFile, Done done)
{
    Format format = Format::Six;
    if (!Spaces::enabled() || place.slot != 0 || !LockSession::exists(place.folder, &format)) {
        done(false);
        return;
    }
    const QPointer<QWidget> over(anchor ? anchor->window() : nullptr);
    const QString title = words(fromFile ? Text::LockSpaceImportTitle : Text::LockSpaceCreateTitle);
    // The new PIN, twice, then the space made off the GUI thread; file and password are those of an imported profile.
    const auto makeIt = [over, place, title, format, done](const QString& file, std::shared_ptr<QString> filePassword) {
        if (!over) {
            done(false);
            return;
        }
        askNew(over, title, QString(), words(Text::LockSpaceCreate), format,
               [over, place, title, format, file, filePassword, done](std::shared_ptr<QString> typed) {
                   if (!over) {
                       wipe(*typed);
                       done(false);
                       return;
                   }
                   const QString folder = place.folder;
                   offThread<std::shared_ptr<LockSetup::Second>>(
                       over.data(),
                       [folder, typed, file, filePassword]() -> std::shared_ptr<LockSetup::Second> {
                           std::function<bool(const QByteArray&, const QString&)> prepare;
                           if (!file.isEmpty()) {
                               prepare = [folder, file, filePassword](const QByteArray& id, const QString& secret) {
                                   return SpaceProfile::importSave(file, filePassword ? *filePassword : QString(),
                                                                   folder, id, secret);
                               };
                           }
                           const std::shared_ptr<LockSetup::Second> made =
                               std::make_shared<LockSetup::Second>(LockSetup::makeSecond(folder, *typed, prepare));
                           wipe(*typed);
                           if (filePassword) {
                               wipe(*filePassword);
                           }
                           return made;
                       },
                       [over, title, format, done](std::shared_ptr<LockSetup::Second> made) {
                           if (made->change == LockSetup::Change::Refused) {
                               refuse(over, title, format);
                               done(false);
                               return;
                           }
                           LockSetup::Result result;
                           result.written = made->change == LockSetup::Change::Written;
                           result.recoveryKey = made->recoveryKey;
                           made->recoveryKey.fill('\0');
                           finishWith(over, result, Text::LockSpaceCreated, done);
                       });
               },
               done);
    };
    // Said every time, whether a second space is there or not (13.3).
    askCurrent(anchor, place, title, words(Text::LockSpaceErases), words(Text::LockSpaceCreate),
               [over, fromFile, ownId, pickFile, makeIt, done](std::shared_ptr<LockVault::Opened>) {
                   if (!fromFile) {
                       makeIt(QString(), std::shared_ptr<QString>());
                       return;
                   }
                   const QString file = over && pickFile ? pickFile(over.data()) : QString();
                   if (file.isEmpty() || !over) {
                       done(false);
                       return;
                   }
                   const auto check = [over, ownId, file, makeIt, done](std::shared_ptr<QString> password) {
                       const ProfileFile::Contents contents =
                           ProfileFile::readFile(file, password ? *password : QString());
                       using Problem = ProfileFile::Contents::Problem;
                       if (contents.problem != Problem::None) {
                           if (over) {
                               AirDialog::notice(over, words(Text::SettingsImportFailedTitle),
                                                 AirStrings::importProblemText(contents.problem));
                           }
                           done(false);
                           return;
                       }
                       // An account of its own (3.1): the open profile's file is refused.
                       if (contents.id.left(64).compare(ownId.left(64), Qt::CaseInsensitive) == 0) {
                           if (over) {
                               AirDialog::notice(over, words(Text::SettingsImportFailedTitle),
                                                 words(Text::LockSpaceImportOwn));
                           }
                           done(false);
                           return;
                       }
                       makeIt(file, password);
                   };
                   if (ProfileFile::readFile(file, QString()).problem
                       != ProfileFile::Contents::Problem::NeedsPassword) {
                       check(std::shared_ptr<QString>());
                       return;
                   }
                   // Its password, as the sign-in window asks for it.
                   AirSecretField* const field = secretField(QStringLiteral("lockSpaceFilePassword"),
                                                             words(Text::StartPasswordPlaceholder), Format::Password);
                   const QPointer<AirSecretField> typed(field);
                   AirDialog* const dialog = AirDialog::confirm(
                       over, words(Text::LockSpaceImportTitle),
                       words(Text::ImportPasswordBody).arg(Names::isolate(QFileInfo(file).fileName())),
                       words(Text::LockOpen), AirDialog::Verb::Ink, [typed, check] {
                           const std::shared_ptr<QString> password =
                               std::make_shared<QString>(typed ? typed->text() : QString());
                           if (typed) {
                               typed->clear();
                           }
                           check(password);
                       });
                   if (!dialog) {
                       delete field;
                       done(false);
                       return;
                   }
                   dialog->setContent(field);
                   QObject::connect(field, &AirSecretField::submitted, dialog, [dialog] { dialog->accept(); });
                   cancelEnds(dialog, done);
                   field->edit()->setFocus(Qt::OtherFocusReason);
               },
               done);
}

void deleteSpace(QWidget* anchor, const Place& place, std::function<void()> confirmed, Done done)
{
    if (place.slot != 1 || !LockSession::exists(place.folder)) {
        done(false);
        return;
    }
    // Its PIN once more (13.3), under the question that says what goes.
    askCurrent(anchor, place, words(Text::LockSpaceDelete), words(Text::LockSpaceDeleteMessage), words(Text::Delete),
               [confirmed, done](std::shared_ptr<LockVault::Opened>) {
                   done(true);
                   confirmed();
               },
               done, nullptr, std::shared_ptr<QString>(), AirDialog::Verb::Danger);
}

AirDialog* askErase(QWidget* anchor, const QStringList& profiles, std::function<void()> confirmed)
{
    // As long as the profile is held down in the sign-in (X4).
    constexpr int holdSeconds = 3;
    const QString body = eraseWords(profiles);
    const QString hold = AirStrings::appDigits(words(Text::LockEraseHold).arg(holdSeconds));
    AirDialog* const dialog =
        AirDialog::confirm(anchor, words(Text::LockEraseTitle), body + QLatin1Char(' ') + hold,
                           words(Text::LockEraseEverything), AirDialog::Verb::Danger, std::move(confirmed));
    if (dialog) {
        dialog->setObjectName(QStringLiteral("lockEraseQuestion"));
        dialog->requireHold(holdSeconds * 1000, words(Text::LockEraseTitle), body);
    }
    return dialog;
}

QString eraseWords(const QStringList& profiles)
{
    if (profiles.isEmpty()) {
        return words(Text::LockEraseNone);
    }
    if (profiles.size() == 1) {
        return words(Text::LockEraseOne).arg(profiles.first());
    }
    // The names as the language lists them ("A, B and C").
    return words(Text::LockEraseMany)
        .arg(AirStrings::appDigits(QString::number(profiles.size())), QLocale().createSeparatedList(profiles));
}

QString formatName(LockVault::Format format)
{
    switch (format) {
    case Format::Four:
        return AirStrings::appDigits(words(Text::LockFormatFour).arg(4));
    case Format::Six:
        return AirStrings::appDigits(words(Text::LockFormatSix).arg(6));
    case Format::Password:
        break;
    }
    return words(Text::LockFormatPassword);
}

QString intervalName(int seconds)
{
    switch (seconds) {
    // KHANDAQ (K5, X-2; DESIGN-spaces.md 13.2): the phones' words, each choice a text of its own, its number in the
    // app's numerals.
    case 60:
        return AirStrings::appDigits(words(Text::LockAfterMinute));
    case 300:
        return AirStrings::appDigits(words(Text::LockAfterMinutesFew));
    case 900:
        return AirStrings::appDigits(words(Text::LockAfterMinutesMany));
    case 1800:
        return AirStrings::appDigits(words(Text::LockAfterHalfHour));
    case 3600:
        return AirStrings::appDigits(words(Text::LockAfterHour));
    default:
        break;
    }
    return words(Text::LockAfterNow);
}
} // namespace AirLockFlow
