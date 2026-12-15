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
#include "src/model/air/airmention.h"

#include <QAbstractButton>
#include <QHash>
#include <QPixmap>
#include <QSet>
#include <QVector>
#include <QWidget>

class AirTextField;
class AirTile;
class QLabel;
class QTextEdit;
class QVBoxLayout;

/**
 * A member in the group dossier: the tile with a dot while they are online, the name ("(you)" on
 * your own row), the role and whether they are online. Any row but yours opens the member's
 * actions.
 */
class AirMemberRow : public QAbstractButton
{
    Q_OBJECT
public:
    /**
     * KHANDAQ (UX-1, 03.12.2026): presenceKnown false while our own node is not online: the row
     * says the role alone, with no dot (AirStrings::groupMemberStatusText).
     */
    AirMemberRow(const Air::GroupMember& member, bool presenceKnown, QWidget* parent = nullptr);
    /** The parent alone would be taken for presenceKnown, with no parent. */
    AirMemberRow(const Air::GroupMember& member, QWidget* parent) = delete;

    const Air::GroupMember& member() const;
    /**
     * KHANDAQ (task 19A, 03.12.2026): the row shows member now, as one made for them would; false
     * when it showed them so already and nothing changed. The dossier keeps a row for each member
     * across its refreshes.
     */
    bool setMember(const Air::GroupMember& member, bool presenceKnown);
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 7, rule 1): a row of a group we left opens nothing,
     * as our own row does: no focus, no pointer, no hint.
     */
    void setInert(bool inert);
    /** Says the row again in the words of the language now. */
    void retranslate();
    /** KHANDAQ (inbox #81): the photo of the contact behind the member; null for the initials. */
    void setPhoto(const QPixmap& photo);
    /** The ground the row stands on now: the dot's ring takes it. */
    QColor ground() const;

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    /** A row kept across a change of the language turns with its direction. */
    void changeEvent(QEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    /** The tile, the dot, whether the row opens anything, and what a screen reader says of it. */
    void showMember();
    /** The tile at the start edge, the dot on its corner. */
    void placeParts();
    QString nameText() const;
    QString statusText() const;

    Air::GroupMember shown;
    bool presenceKnown = true;
    bool inert = false;
    AirTile* tile = nullptr;
    QWidget* dot = nullptr;
    /** The photo on the tile now (QPixmap::cacheKey), 0 for none. */
    qint64 photoKey = 0;
    bool hovered = false;
};

/** kq-radio: the round mark, the choice in words and, under them, what it means. */
class AirRadioRow : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirRadioRow(QWidget* parent = nullptr);

    void setNote(const QString& note);

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    /** Where the title and the note stand for a row of this width. */
    void measure(int width, QRect* title, QRect* note) const;

    QString note;
    bool hovered = false;
};

/**
 * A contact on an invitation list: the square mark that fills when chosen, the tile, the name and,
 * while the contact is offline, that they can be invited once online. Such a row cannot be chosen.
 */
class AirInviteRow : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirInviteRow(const Air::InviteCandidate& candidate, QWidget* parent = nullptr);

    const Air::InviteCandidate& candidate() const;

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    Air::InviteCandidate shown;
    AirTile* tile = nullptr;
    bool hovered = false;
};

/**
 * The contacts to invite, those who can be invited now first, with a search from eight contacts
 * on. The choice goes by public key: a friend number is only a slot of this session. Used by New
 * group and by Invite in the group dossier.
 */
class AirInviteList : public QWidget
{
    Q_OBJECT
public:
    explicit AirInviteList(QWidget* parent = nullptr);
    ~AirInviteList() override;

    /** The list follows the contacts; a choice stays while its contact can still be invited. */
    void setCandidates(const QVector<Air::InviteCandidate>& candidates);
    /** The chosen contacts who can be invited now, in the order of the list. */
    QVector<Air::InviteCandidate> chosen() const;
    /** Chooses a contact by key, as "To new group" in a contact's menu does. */
    void choose(const QString& publicKey);
    void clearChoice();

signals:
    void choiceChanged(int count);

private:
    void retranslate();
    void restyle();
    void rebuild();

    QVector<Air::InviteCandidate> candidates;
    QSet<QString> chosenKeys;
    QString query;
    AirTextField* search = nullptr;
    QLabel* empty = nullptr;
    QWidget* rowsHolder = nullptr;
    QVBoxLayout* rows = nullptr;
};

/**
 * KHANDAQ (26.11.2026): the members to mention, over the field of a group, as Telegram has them
 * (DESIGN-group-contacts-private-mentions.md, part 3): the tile, the name and the @handle of each,
 * the chosen one on the sunken ground. The field keeps the keyboard: while the list shows, Up and
 * Down move the choice, Enter or Tab takes it and Escape closes the list; a click takes a row. The
 * form says what to offer (setChoices) and where the list stands.
 */
class AirMentionList : public QWidget
{
    Q_OBJECT
public:
    /** The most members shown at once: what follows the "@" narrows the rest down. */
    static constexpr int maxRows = 6;

    /** field is the one the list listens to; parent is where it stands. */
    AirMentionList(QTextEdit* field, QWidget* parent);

    /**
     * The members to offer, in order, the first one chosen; none hides the list. KHANDAQ (inbox
     * #81): photos, by the member's key, the photos of the contacts behind them; a member without
     * one shows the initials.
     */
    void setChoices(const QVector<Air::MentionChoice>& choices,
                    const QHash<QString, QPixmap>& photos = {});
    /** Moves the choice by delta rows, round the ends. */
    void moveChoice(int delta);
    /** The member chosen now; one without a handle when none is offered. */
    Air::MentionChoice choice() const;

    QSize sizeHint() const override;

signals:
    /** Enter, Tab or a click took choice. */
    void chosen(const Air::MentionChoice& choice);
    /** Escape closed the list over the mention being typed. */
    void dismissed();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;
    void paintEvent(QPaintEvent* event) override;
    void mouseMoveEvent(QMouseEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    QRect rowRect(int row) const;
    int rowAt(const QPoint& pos) const;
    void placeTiles();

    QTextEdit* field = nullptr;
    QVector<Air::MentionChoice> offered;
    QVector<AirTile*> tiles;
    int current = 0;
};

class AirButton;
class QHBoxLayout;

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 5): the member's own page, which Key and
 * link opens, titled Group member: their name; their role, presence and "muted" in one line, as
 * their row says them; Link while this computer reaches them, in the words of a contact's dossier;
 * Key in this group in groups of four with its sentence and Copy key while they are not a
 * contact (Air::memberPageShowsKey); then the items of rule 2 but Key and link, in their order,
 * Remove in the danger colour. It follows the member while it is open: the chat calls setMember
 * again at each change.
 */
class AirMemberPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirMemberPage(QWidget* parent = nullptr);
    ~AirMemberPage() override;

    /**
     * Shows member now: presenceKnown false while our own node is not online (the role alone),
     * muted whether their messages come without a notification, link how this computer reaches
     * them, items what their menu offers (Key and link is left out here), showsKey whether their
     * key in the group stands there with its sentence and Copy key (Air::memberPageShowsKey: not
     * for a contact), keptLink whether a link of theirs kept before the proof waits for its contact
     * (Air::MemberProof::keptLine: the line of docs/DESIGN-group-member-proof.md section 8).
     */
    void setMember(const Air::GroupMember& member, bool presenceKnown, bool muted,
                   Air::MemberLink link, const QVector<Air::MemberItem>& items, bool showsKey,
                   bool keptLink);
    const Air::GroupMember& member() const;
    /** The items its buttons offer now, in their order. */
    QVector<Air::MemberItem> items() const;

signals:
    /** A button of an item was pressed. */
    void itemChosen(Air::MemberItem item);
    /** Copy key was pressed: the member's key in the group goes to the clipboard. */
    void keyCopied(const QString& key);

private:
    void restyle();
    void retranslate();
    void showItems(const QVector<Air::MemberItem>& next);

    Air::GroupMember shown;
    bool presenceKnown = true;
    bool muted = false;
    Air::MemberLink link = Air::MemberLink::None;
    bool keyShown = false;
    bool keptShown = false;
    QVector<Air::MemberItem> offered;
    AirTile* tile = nullptr;
    QLabel* nameLabel = nullptr;
    QLabel* statusLabel = nullptr;
    QLabel* linkTitle = nullptr;
    QLabel* linkText = nullptr;
    /** KHANDAQ (inbox #161): a link kept before the proof waits for its contact; names nobody. */
    QLabel* keptLabel = nullptr;
    QLabel* keyTitle = nullptr;
    QLabel* keyText = nullptr;
    QLabel* keyNote = nullptr;
    AirButton* copyKey = nullptr;
    QVBoxLayout* itemsColumn = nullptr;
};
