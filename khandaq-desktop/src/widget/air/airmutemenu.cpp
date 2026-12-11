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

#include "airmutemenu.h"

#include "src/model/air/airsounds.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/chatformheader.h"

#include <QAction>
#include <QActionGroup>
#include <QDateTime>
#include <QDateTimeEdit>
#include <QLocale>
#include <QMenu>
#include <QTimer>

#include <algorithm>

namespace AirMuteMenu {

namespace {
using Air::Sounds::MuteFor;
using AirStrings::Text;

/** A mute for a time is over a moment after its second: the bell is looked at again then. */
constexpr qint64 muteEndMarginMs = 50;
/** QTimer counts in int milliseconds: an end further off is looked at again after a day. */
constexpr qint64 muteLookAgainMs = 24 * 3600 * 1000;

Sounds app;

/** Plays a chat's own sound as it would sound: Default the set of the settings, No sound none. */
void preview(const QString& chatSound)
{
    if (Air::Sounds::silentChat(chatSound)) {
        if (app.stop) {
            app.stop();
        }
        return;
    }
    if (!app.play) {
        return;
    }
    app.play(chatSound.isEmpty() && app.globalSet ? app.globalSet() : chatSound);
}

/** A row of Choose sound, checked when chosen: picking it keeps sound and plays it. */
void addSound(QMenu& menu, QActionGroup& choices, const Chat& chat, const QString& words,
              const QString& sound, bool chosen)
{
    QAction* const action = menu.addAction(words);
    action->setCheckable(true);
    action->setChecked(chosen);
    choices.addAction(action);
    QObject::connect(action, &QAction::triggered, action, [chat, sound] {
        if (chat.local) {
            chat.local->setChatSound(chat.key, sound);
        }
        preview(sound);
    });
}

/** The item words, which mutes chat for choice from the moment it is picked. */
void addChoice(QMenu& menu, const Chat& chat, Text words, MuteFor choice)
{
    QAction* const action = menu.addAction(AirStrings::text(words));
    QObject::connect(action, &QAction::triggered, action, [chat, choice] {
        if (chat.local) {
            const qint64 now = QDateTime::currentSecsSinceEpoch();
            chat.local->setMutedUntil(chat.key, Air::Sounds::mutedUntilFor(choice, now));
        }
    });
}

/** Until a date and time, confirmed: mutes chat until picked, or says over asker why not. */
void muteUntilPicked(const Chat& chat, const QDateTime& picked, QWidget* asker)
{
    const qint64 now = QDateTime::currentSecsSinceEpoch();
    const qint64 until = Air::Sounds::mutedUntilPicked(picked.toSecsSinceEpoch(), now);
    if (until == 0) {
        if (asker) {
            AirToast::post(asker, AirStrings::text(Text::MutePickerTooEarly));
        }
        return;
    }
    if (chat.local) {
        chat.local->setMutedUntil(chat.key, until);
    }
}
} // namespace

void setSounds(const Sounds& sounds)
{
    app = sounds;
}

void fillSounds(QMenu& menu, const Chat& chat)
{
    if (!chat.local) {
        return;
    }
    const QString current = chat.local->chatSound(chat.key);
    const bool silent = Air::Sounds::silentChat(current);
    auto* const choices = new QActionGroup(&menu);
    choices->setExclusive(true);
    const QString globalSet = app.globalSet ? app.globalSet() : QString();
    addSound(menu, *choices, chat,
             AirStrings::text(Text::ChatSoundDefault).arg(AirStrings::soundSetName(globalSet)),
             QString(), current.isEmpty());
    // A set this version does not know plays as Drops, so Drops is the one checked.
    for (const QString& set : Air::Sounds::sets()) {
        addSound(menu, *choices, chat, AirStrings::soundSetName(set), set,
                 !current.isEmpty() && !silent && Air::Sounds::knownSet(current) == set);
    }
    addSound(menu, *choices, chat, AirStrings::text(Text::ChatSoundNone),
             QString::fromLatin1(Air::Sounds::noSound), silent);
}

void fill(QMenu& menu, const Chat& chat, QWidget* anchor)
{
    if (!chat.local) {
        return;
    }
    // Read with the clock of the moment: a time that ran out is no mute (rule 11).
    if (chat.local->isMuted(chat.key)) {
        QAction* const unmute = menu.addAction(AirStrings::text(Text::MuteUnmute));
        QObject::connect(unmute, &QAction::triggered, unmute, [chat] {
            if (chat.local) {
                chat.local->setMutedUntil(chat.key, 0);
            }
        });
        menu.addSeparator();
    }
    // Rule 10: the chat's own sound, and the switch of No sound.
    fillSounds(*menu.addMenu(AirStrings::text(Text::MuteChooseSound)), chat);
    const bool silent = Air::Sounds::silentChat(chat.local->chatSound(chat.key));
    QAction* const sound =
        menu.addAction(AirStrings::text(silent ? Text::MuteSoundOn : Text::MuteSoundOff));
    QObject::connect(sound, &QAction::triggered, sound, [chat, silent] {
        if (chat.local) {
            chat.local->setChatSound(chat.key, silent ? QString()
                                                      : QString::fromLatin1(Air::Sounds::noSound));
        }
    });
    menu.addSeparator();
    addChoice(menu, chat, Text::MuteForHour, MuteFor::Hour);
    addChoice(menu, chat, Text::MuteForEightHours, MuteFor::EightHours);
    addChoice(menu, chat, Text::MuteForTwelveHours, MuteFor::TwelveHours);
    addChoice(menu, chat, Text::MuteForDay, MuteFor::Day);
    addChoice(menu, chat, Text::MuteForThreeDays, MuteFor::ThreeDays);
    QAction* const until = menu.addAction(AirStrings::text(Text::MuteUntilPicked));
    const QPointer<QWidget> asker(anchor);
    QObject::connect(until, &QAction::triggered, until, [chat, asker] {
        if (asker) {
            askUntil(chat, asker);
        }
    });
    menu.addSeparator();
    addChoice(menu, chat, Text::MuteForever, MuteFor::Forever);
}

void askUntil(const Chat& chat, QWidget* anchor)
{
    // An hour from now, on the minute, in the person's own way of writing a date and a time.
    QDateTime start = QDateTime::currentDateTime().addSecs(3600);
    start.setTime(QTime(start.time().hour(), start.time().minute()));
    auto* const field = new QDateTimeEdit(start);
    field->setObjectName(QStringLiteral("muteUntilField"));
    field->setCalendarPopup(true);
    field->setDisplayFormat(QLocale().dateTimeFormat(QLocale::ShortFormat));
    field->setMinimumDateTime(QDateTime::currentDateTime());
    const QPointer<QDateTimeEdit> picked(field);
    const QPointer<QWidget> asker(anchor);
    const auto confirmed = [chat, picked, asker] {
        if (picked) {
            muteUntilPicked(chat, picked->dateTime(), asker);
        }
    };
    AirDialog* const dialog =
        AirDialog::confirm(anchor, AirStrings::text(Text::MutePickerTitle), QString(),
                           AirStrings::text(Text::MutePickerVerb), AirDialog::Verb::Ink, confirmed);
    dialog->setContent(field);
    field->setFocus(Qt::OtherFocusReason);
}

void attach(ChatFormHeader& header, const Chat& chat)
{
    header.setNotificationsVisible(true);
    ChatFormHeader* const owner = &header;
    QObject::connect(owner, &ChatFormHeader::notificationsMenuRequested, owner,
                     [owner, chat](const QPoint& globalPos) {
                         QMenu menu(owner);
                         fill(menu, chat, owner);
                         menu.exec(globalPos);
                     });
    // KHANDAQ (task 19A, 03.12.2026): the bell shows whether the chat is muted, and turns back by
    // itself when a mute for a time runs out, for which nothing else runs (Air::Sounds::mutedAt).
    auto* const muteEnds = new QTimer(owner);
    muteEnds->setSingleShot(true);
    const auto follow = [owner, chat, muteEnds] {
        const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
        const qint64 until = chat.local ? chat.local->mutedUntil(chat.key) : 0;
        owner->setNotificationsMuted(chat.local && chat.local->isMuted(chat.key));
        muteEnds->stop();
        if (until > 0 && until < Air::Sounds::mutedForever && until * 1000 > nowMs) {
            const qint64 leftMs = until * 1000 - nowMs + muteEndMarginMs;
            muteEnds->start(static_cast<int>(std::min(leftMs, muteLookAgainMs)));
        }
    };
    QObject::connect(muteEnds, &QTimer::timeout, owner, follow);
    if (chat.local) {
        const ToxPk key = chat.key;
        QObject::connect(chat.local.data(), &AirLocal::changed, owner,
                         [follow, key](const ToxPk& changed) {
                             if (changed == key) {
                                 follow();
                             }
                         });
    }
    follow();
}

QString stateText(qint64 mutedUntil, const QString& chatSound, qint64 now, const QLocale& locale)
{
    if (Air::Sounds::mutedAt(mutedUntil, now)) {
        if (mutedUntil >= Air::Sounds::mutedForever) {
            return AirStrings::text(Text::NotificationsMuted);
        }
        const QDateTime until = QDateTime::fromSecsSinceEpoch(mutedUntil);
        const QString when = until.date() == QDateTime::fromSecsSinceEpoch(now).date()
                                 ? locale.toString(until.time(), QLocale::ShortFormat)
                                 : locale.toString(until, QLocale::ShortFormat);
        return AirStrings::text(Text::NotificationsMutedUntil).arg(when);
    }
    return AirStrings::text(Air::Sounds::silentChat(chatSound) ? Text::NotificationsSoundOff
                                                                : Text::NotificationsOn);
}

qint64 stateChangesAt(qint64 mutedUntil, qint64 now)
{
    return mutedUntil > now && mutedUntil < Air::Sounds::mutedForever ? mutedUntil : 0;
}

} // namespace AirMuteMenu
