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

#include <QString>
#include <QWidget>

#include <functional>

class AirLocal;
class IGroupSettings;
class QLabel;
class QVBoxLayout;

/**
 * Settings > Privacy > Blocked: how many keys this device blocked ("None" when none), and every
 * blocked key in groups of four, oldest first, each with Unblock. Unblocking only lets requests
 * from the key show again; the contact itself comes back with a new request.
 */
class AirBlockedKeys : public QWidget
{
    Q_OBJECT
public:
    explicit AirBlockedKeys(AirLocal& airLocal, QWidget* parent = nullptr);
    ~AirBlockedKeys() override;

    /**
     * KHANDAQ (K5, X-2): the title and the count over the list; a page of its own (Settings > Privacy > Blocked) says
     * them in its heading and its row, so they go there.
     */
    void setHeadShown(bool shown);

private:
    void rebuild();
    void retranslate();
    void restyle();

    AirLocal& airLocal;
    QLabel* title = nullptr;
    QLabel* value = nullptr;
    QLabel* sectionNote = nullptr;
    QWidget* listBox = nullptr;
    QVBoxLayout* list = nullptr;
};

/**
 * Settings > Privacy > Hidden in groups: the members whose messages this device keeps and does not
 * show, and whose voice it does not play, in every group (Hide their messages in a group dossier,
 * docs/DESIGN-group-mentions-hidden.md section 3), each with Show their messages. The list is the
 * profile's (Settings::getHiddenMembers). KHANDAQ (GRP-09, 10.12.2026): each member by their name
 * as this device knows it, the group's name where it knows them, and the start of their key
 * (3.2.2).
 */
class AirHiddenMembers : public QWidget
{
    Q_OBJECT
public:
    /** Who a hidden key is, as this device knows them; empty words for what it does not know. */
    struct Who
    {
        QString name;
        QString group;
    };
    using Finder = std::function<Who(const QString& key)>;

    explicit AirHiddenMembers(IGroupSettings& settings, QWidget* parent = nullptr);
    ~AirHiddenMembers() override;

    /** KHANDAQ (K5, X-2): as AirBlockedKeys::setHeadShown, on the page of Hidden in groups. */
    void setHeadShown(bool shown);

    /** How the list learns who each key is; it is drawn again with it. */
    void setFinder(Finder finder);

private:
    void rebuild();
    void retranslate();
    void restyle();

    IGroupSettings& settings;
    Finder finder;
    QLabel* title = nullptr;
    QLabel* value = nullptr;
    QLabel* sectionNote = nullptr;
    QWidget* listBox = nullptr;
    QVBoxLayout* list = nullptr;
};
