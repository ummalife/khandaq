/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QPointer>
#include <QWidget>

#include "src/core/extension.h"
#include "src/model/air/airconversation.h"
#include "src/widget/air/airchatparts.h"

#include <memory>

class QVBoxLayout;
class QHBoxLayout;
class CroppingLabel;
class QPushButton;
class QLabel;
class QVariantAnimation;
class AirIconButton;
class AirNameCheck;
class Settings;
class Style;

namespace ChatFormHeaderParts {
class Title;
}

/**
 * The head of a conversation (screen 5): the tile and the name with the presence line under it
 * ("online", "offline for 25 minutes"), the one place of the person's presence (task 19A), then
 * the bell, search, video and call. Clicking the name unfolds the dossier; its chevron turns with
 * it.
 */
class ChatFormHeader : public QWidget
{
    Q_OBJECT
public:
    enum class CallButtonState {
        Disabled = 0,    // Grey
        Avaliable = 1,   // Green
        InCall = 2,      // Red
        Outgoing = 3,    // Yellow
        Incoming = 4,    // Yellow
    };
    enum class ToolButtonState {
        Disabled = 0,    // Grey
        Off = 1,         // Green
        On = 2,          // Red
    };
    enum Mode {
        None = 0,
        Audio = 1,
        Video = 2,
        AV = Audio | Video
    };

    ChatFormHeader(Settings& settings, Style& style, QWidget* parent = nullptr);
    ~ChatFormHeader();

    void setName(const QString& newName);
    void setMode(Mode mode_);

    void updateExtensionSupport(ExtensionSet extensions);
    /**
     * The call buttons stay on while the person is offline: a click offers to wait for them
     * (Wait and call), so online only matters to the caller.
     */
    void updateCallButtons(bool online, bool audio, bool video = false);
    /** A call band is up under the name: it holds the call's own buttons, so these step aside. */
    void setCallsBusy(bool busy);
    void updateMuteMicButton(bool active, bool inputMuted);
    void updateMuteVolButton(bool active, bool outputMuted);

    /** A photo for the tile; a null pixmap goes back to the initials. */
    void setAvatar(const QPixmap& img);
    QSize getAvatarSize() const;

    void setTile(const QString& title, int tone, AirTile::Kind kind);
    /** The quiet line under the name: a person's presence; an empty text hides it. */
    void setPresence(const QString& text);
    /** The same line in a group: its members and how many are online. */
    void setSubtitle(const QString& text);
    /** A band under the head that lines up with the name. */
    void addBand(QWidget* band);
    /** Whether the name unfolds a dossier. */
    void setDossierEnabled(bool enabled);
    /** Whether a click on the name renames the chat in place, as it does for a group. */
    void setNameEditable(bool editable);
    /** The title opens a group's dossier rather than a person's: its tooltip says so. */
    void setGroupDossier(bool group);
    /** Turns the chevron: open points it up. */
    void setDossierOpen(bool open);
    /** Starts renaming in place, as the dossier's "Rename" asks. */
    void beginRename();
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.3): the rename gives a name of ours to someone (an
     * alias): it takes only a name the name rules take, or none, and says what is wrong with one
     * under it as it is typed. A group's title keeps its own rules (NAMES.md §8): not checked.
     */
    void checkRenameAsName();
    void setSearchVisible(bool visible);
    /**
     * KHANDAQ (sounds v2, 30.11.2026): the bell before search, which opens Mute notifications
     * (docs/SOUNDS.md, rules 11 and 15): for a chat with a person or a group, not Saved messages.
     */
    void setNotificationsVisible(bool visible);
    /**
     * KHANDAQ (task 19A, 03.12.2026): the bell shows whether the chat is muted now: a bell, or a
     * bell struck through (AirMuteMenu::attach keeps it so).
     */
    void setNotificationsMuted(bool muted);
    bool notificationsMuted() const;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 3): a small timer at the picture while
     * the chat's timer of auto-delete is on, which a screen reader hears as spoken ("Auto-delete:
     * 1 week"); empty takes it away.
     */
    void setAutoDeleteTimer(const QString& spoken);

    // TODO: Remove
    void addWidget(QWidget* widget, int stretch = 0, Qt::Alignment alignment = Qt::Alignment());
    void addLayout(QLayout* layout);
    void addStretch();

public slots:
    void reloadTheme();

signals:
    void searchRequested();
    /** The bell was clicked: its menu opens at globalPos, under it. */
    void notificationsMenuRequested(const QPoint& globalPos);
    void dossierToggled();
    void callTriggered();
    void videoCallTriggered();
    void micMuteToggle();
    void volMuteToggle();

    void nameChanged(const QString& name);

protected:
    void paintEvent(QPaintEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private slots:
    void retranslateUi();
    void updateButtonsView();

private:
    void restyle();
    void refreshCallButtons();

    Mode mode;
    AirTile* tile;
    /** KHANDAQ (task 31): the timer over the end corner of the tile (setAutoDeleteTimer). */
    QWidget* timerMark = nullptr;
    ChatFormHeaderParts::Title* title;
    QVBoxLayout* headTextLayout;
    CroppingLabel* nameLabel;
    CroppingLabel* presenceLabel;
    /** KHANDAQ (names, 30.11.2026): checkRenameAsName. */
    QLabel* renameNote = nullptr;
    AirNameCheck* renameCheck = nullptr;
    QString renameTyped;
    bool dossierEnabled = false;
    bool dossierOpen = false;
    bool groupDossier = false;
    bool muted = false;
    QVBoxLayout* column = nullptr;

    AirIconButton* notificationsButton;
    AirIconButton* searchButton;
    AirIconButton* callButton;
    AirIconButton* videoButton;
    QPushButton* volButton;
    QPushButton* micButton;
    bool callsBusy = false;

    CallButtonState callState;
    CallButtonState videoState;
    ToolButtonState volState;
    ToolButtonState micState;

    Settings& settings;
    Style& style;
};
