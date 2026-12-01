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

#include "src/model/names/namerules.h"

#include <QTimer>
#include <QWidget>

#include <functional>

class AirButton;
class AirIconButton;
class QLabel;

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.3): checks a name a person types for themselves with
 * Names::validateOwnName and hands the verdict to whatever shows it under the field: a moment after
 * the typing stops, so that a name is not called wrong at every letter, and at once when the name
 * passes again or is about to be saved.
 */
class AirNameCheck : public QObject
{
    Q_OBJECT
public:
    using TextOf = std::function<QString()>;
    using Show = std::function<void(const Names::Verdict& verdict)>;

    AirNameCheck(TextOf textOf, Show show, QObject* parent = nullptr);

    /** The person changed the text: a name that passes is said at once, an error after a wait. */
    void typed();
    /** Checks the text now, shows the verdict and returns it. */
    Names::Verdict now();
    /** No error waits to be shown: the field holds a name nobody typed (the saved one). */
    void stop();

private:
    TextOf textOf;
    Show show;
    QTimer wait;
};

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): the band of an own name that breaks the name rules,
 * the profile name or our name in a group, kept from before the rules: "Your name contains
 * characters that are not allowed", Fix, and a cross that hides it until the next start. It never
 * changes a name: Fix opens the field of the name with a suggestion, and only Save changes it.
 */
class AirNameBand : public QWidget
{
    Q_OBJECT
public:
    explicit AirNameBand(QWidget* parent = nullptr);
    ~AirNameBand() override;

    /** Shows the band while a name breaks the rules, unless the cross hid it in this run. */
    void setBroken(bool broken);
    bool isBroken() const;

signals:
    void fixRequested();

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    void follow();
    void restyle();
    void retranslate();

    bool broken = false;
    bool dismissed = false;
    QLabel* glyph = nullptr;
    QLabel* title = nullptr;
    AirButton* fixButton = nullptr;
    AirIconButton* hideButton = nullptr;
};
