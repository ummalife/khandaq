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

/**
 * KHANDAQ (09.12.2026; design/DESIGN.md, "Our words, not the system's"): Qt's own words on our
 * screens, said in ours. The app ships no translation of Qt (no qt_*.qm in its packages for macOS,
 * Windows or Linux), and Qt has none for most of the app's languages: the menu of a text field
 * (Undo, Redo, Cut, Copy, Paste, Delete, Select All, Copy Link Location) and the OK and Cancel of a
 * dialog's standard buttons were English in every language. A filter on the application gives them
 * our words as a menu or a button box is polished, before it is laid out and shown; a text a caller
 * set itself stays, and so does Qt's own where it already says our word (its mnemonic with it).
 */
namespace AirSystemWords {
/** Installs the filter on the application, once; Translator::translate calls it. */
void install();
} // namespace AirSystemWords
