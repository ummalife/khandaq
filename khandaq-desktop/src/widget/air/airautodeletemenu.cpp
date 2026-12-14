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


#include "airautodeletemenu.h"

#include "src/model/air/airautodelete.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"

#include <QActionGroup>
#include <QLabel>
#include <QMenu>
#include <QPointer>
#include <QVBoxLayout>
#include <QWidgetAction>

namespace AirAutoDeleteMenu {

namespace {
using Text = AirStrings::Text;

/** A note is at most this wide, so that a long one wraps and the menu stays a menu. */
constexpr int noteWidth = 320;

QAction* addChoice(QMenu& menu, QActionGroup& group, qint64 period, qint64 current)
{
    QAction* const action =
        menu.addAction(period == 0 ? AirStrings::text(Text::AutoDeleteOff)
                                   : AirStrings::autoDeletePeriod(period));
    action->setCheckable(true);
    action->setChecked(period == current);
    action->setData(period);
    group.addAction(action);
    return action;
}

void addNote(QMenu& menu, const QString& words)
{
    auto* const holder = new QWidget(&menu);
    auto* const box = new QVBoxLayout(holder);
    const int side = AirTokens::Space::s12;
    box->setContentsMargins(side, AirTokens::Space::s4, side, AirTokens::Space::s4);
    auto* const note = new QLabel(words, holder);
    note->setTextFormat(Qt::PlainText);
    note->setWordWrap(true);
    note->setFixedWidth(noteWidth);
    note->setFont(AirStyle::instance().font(AirTokens::TextRole::Caption));
    box->addWidget(note);
    auto* const action = new QWidgetAction(&menu);
    action->setDefaultWidget(holder);
    action->setEnabled(false);
    menu.addAction(action);
}
} // namespace

void fill(QMenu& menu, qint64 current, const QStringList& notes, bool own)
{
    AirPaint::scrollWhenLong(menu);
    QAction* const title =
        menu.addAction(AirStrings::text(own ? Text::AutoDeleteTitleOwn : Text::AutoDeleteTitle));
    title->setEnabled(false);
    menu.addSeparator();
    auto* const group = new QActionGroup(&menu);
    group->setExclusive(true);
    const QVector<qint64> offered = Air::AutoDelete::offered();
    const QVector<qint64> other = Air::AutoDelete::other();
    for (const qint64 period : offered) {
        addChoice(menu, *group, period, current);
    }
    // One a later version chose stands checked under its name.
    if (!offered.contains(current) && !other.contains(current)) {
        addChoice(menu, *group, current, current);
    }
    QMenu* const more = menu.addMenu(AirStrings::text(Text::AutoDeleteOther));
    AirPaint::scrollWhenLong(*more);
    for (const qint64 period : other) {
        addChoice(*more, *group, period, current);
    }
    if (!notes.isEmpty()) {
        menu.addSeparator();
        for (const QString& note : notes) {
            addNote(menu, note);
        }
    }
}

qint64 choose(QWidget* parent, const QPoint& globalPos, qint64 current, const QStringList& notes,
              bool own)
{
    QMenu menu(parent);
    fill(menu, current, notes, own);
    const QPointer<QWidget> asker(parent);
    QAction* const chosen = menu.exec(globalPos);
    if (!asker || !chosen || !chosen->isCheckable()) {
        return -1;
    }
    return chosen->data().toLongLong();
}

} // namespace AirAutoDeleteMenu
