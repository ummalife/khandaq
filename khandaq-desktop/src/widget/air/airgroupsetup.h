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

#include "src/model/air/airgroup.h"

#include <QString>
#include <QWidget>

class AirButton;
class AirRadioRow;
class AirSecretField;
class AirSwitch;
class AirTextField;
class QLabel;
class QVBoxLayout;

/** What the settings of a group are now, and whether they change here. */
struct AirGroupSetupInfo
{
    /** The founder alone changes them: toxcore refuses anyone else. */
    bool founder = false;
    /** toxcore takes no change while the group is disconnected. */
    bool connected = false;
    /** Khandaq Community keeps its name: the lock of its topic is called so. */
    bool community = false;
    Air::GroupVoice voice = Air::GroupVoice::All;
    bool topicLocked = true;
    /** Every member knows it; the founder alone sees it here. */
    QString password;
    /** 0 while toxcore does not know it. */
    int peerLimit = 0;
    /** Who is in the group as toxcore counts them, you included. */
    int peers = 0;
    /** The group refused our password, and takes another (Core::groupTakesPassword). */
    bool asksPassword = false;
};

/**
 * KHANDAQ (parity GRP-05): the settings of a group the founder changes, in the dossier (E14) as on
 * Android and iOS: who can write, who renames the group, its password and its member limit. The
 * members see them in words, without the password itself. Each control shows what toxcore holds: a
 * choice goes back until setInfo brings it, and what is typed in a field stays while it is not
 * saved (revert takes it back). docs/GROUP-SETTINGS.md has the rules.
 */
class AirGroupSetup : public QWidget
{
    Q_OBJECT
public:
    explicit AirGroupSetup(QWidget* parent = nullptr);
    ~AirGroupSetup() override;

    void setInfo(const AirGroupSetupInfo& info);
    /** What was typed and not saved goes, and the password is hidden again. */
    void revert();

signals:
    void voiceChangeRequested(Air::GroupVoice voice);
    void topicLockChangeRequested(bool locked);
    /** Cleaned; empty takes the password off. */
    void passwordChangeRequested(const QString& password);
    void peerLimitChangeRequested(int limit);
    /** "Enter password" on a group that refused ours. */
    void passwordAsked();

private:
    QVBoxLayout* section(QWidget** box, QLabel** title);
    void retranslate();
    void restyle();
    void refresh();
    void refreshPassword();
    void refreshLimit();
    void choose(Air::GroupVoice voice);
    void savePassword();
    void saveLimit();

    AirGroupSetupInfo info;

    QWidget* writeBox = nullptr;
    QLabel* writeTitle = nullptr;
    QLabel* writeText = nullptr;
    AirRadioRow* allRow = nullptr;
    AirRadioRow* moderatorsRow = nullptr;
    AirRadioRow* founderRow = nullptr;

    QWidget* lockBox = nullptr;
    QLabel* lockLabel = nullptr;
    AirSwitch* lockSwitch = nullptr;

    QWidget* passwordBox = nullptr;
    QLabel* passwordTitle = nullptr;
    QLabel* passwordText = nullptr;
    AirSecretField* passwordField = nullptr;
    QLabel* passwordNote = nullptr;
    AirButton* passwordSave = nullptr;
    AirButton* passwordRemove = nullptr;
    AirButton* passwordEnter = nullptr;
    /** The field holds what was typed, not what the group has. */
    bool passwordTyped = false;

    QWidget* limitBox = nullptr;
    QLabel* limitTitle = nullptr;
    QLabel* limitText = nullptr;
    AirTextField* limitField = nullptr;
    QLabel* limitNote = nullptr;
    AirButton* limitSave = nullptr;
    bool limitTyped = false;
    /** The note says what a limit is: what was typed is none, and was asked to be saved. */
    bool limitRefused = false;

    QLabel* footNote = nullptr;
};
