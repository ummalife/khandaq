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

#include "airchatpicker.h"

#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QButtonGroup>
#include <QPainter>
#include <QScrollArea>
#include <QVBoxLayout>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** As many rows show at once; the rest scroll. */
constexpr int shownRows = 6;

/** A rect given from the start of widget: mirrored in a right-to-left interface. */
QRect fromStart(const QWidget* widget, const QRect& rect)
{
    if (!widget->isRightToLeft()) {
        return rect;
    }
    return QRect(widget->width() - rect.x() - rect.width(), rect.y(), rect.width(), rect.height());
}

AirTile::Kind tileKindOf(const Air::Entry& entry)
{
    switch (entry.kind) {
    case Air::EntryKind::Saved:
        return AirTile::Kind::Saved;
    case Air::EntryKind::Group:
        return AirTile::Kind::Group;
    case Air::EntryKind::Direct:
    case Air::EntryKind::Contact:
        break;
    }
    return AirTile::Kind::Person;
}
} // namespace

AirChatPickerRow::AirChatPickerRow(const Air::Entry& entry, QWidget* parent)
    : QAbstractButton(parent)
    , id{entry.id}
{
    setObjectName(QStringLiteral("chatPickerRow"));
    setCheckable(true);
    setText(entry.title);
    // KHANDAQ (names, 30.11.2026): an "&" in the name made a shortcut of the letter after it.
    setShortcut(QKeySequence());
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    tile = new AirTile(Size::tileCompact, this);
    tile->setAttribute(Qt::WA_TransparentForMouseEvents);
    tile->setPerson(entry.title, entry.tone);
    tile->setKind(tileKindOf(entry));
    setAccessibleName(entry.title);
    AirPaint::followTheme(this);
}

const QString& AirChatPickerRow::entryId() const
{
    return id;
}

QSize AirChatPickerRow::sizeHint() const
{
    return QSize(Size::listColumn, Size::rowDeskCompact);
}

void AirChatPickerRow::resizeEvent(QResizeEvent* event)
{
    QAbstractButton::resizeEvent(event);
    tile->setGeometry(fromStart(this, QRect(Space::s8, (height() - Size::tileCompact) / 2,
                                            Size::tileCompact, Size::tileCompact)));
}

void AirChatPickerRow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    if (isChecked() || hovered) {
        AirPaint::box(painter, QRectF(rect()), Radius::field,
                      air().color(isChecked() ? Color::Selected : Color::Sunken), QColor());
    }
    const int textStart = Space::s8 + Size::tileCompact + Space::s10;
    const int textWidth = std::max(0, width() - textStart - Space::s8);
    painter.setFont(air().font(TextRole::Body));
    painter.setPen(air().color(Color::Ink));
    AirPaint::ownText(painter, fromStart(this, QRect(textStart, 0, textWidth, height())),
                      Qt::AlignVCenter | Qt::TextSingleLine,
                      painter.fontMetrics().elidedText(text(), Qt::ElideRight, textWidth));
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), Radius::field);
    }
}

void AirChatPickerRow::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirChatPickerRow::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

AirChatPicker::AirChatPicker(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("chatPicker"));
    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s8);
    search = new AirTextField(AirTextField::Kind::Line, this);
    search->setObjectName(QStringLiteral("chatPickerSearch"));
    column->addWidget(search);
    scroll = new QScrollArea(this);
    scroll->setFrameShape(QFrame::NoFrame);
    scroll->setWidgetResizable(true);
    scroll->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroll->setFixedHeight(shownRows * Size::rowDeskCompact);
    rowsHolder = new QWidget(scroll);
    rowsHolder->setAutoFillBackground(false);
    rows = new QVBoxLayout(rowsHolder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(0);
    rows->addStretch(1);
    scroll->setWidget(rowsHolder);
    scroll->viewport()->setAutoFillBackground(false);
    column->addWidget(scroll);
    group = new QButtonGroup(this);
    group->setExclusive(true);

    connect(search, &AirTextField::changed, this, [this] {
        query = search->text().trimmed();
        rebuild();
    });
    retranslate();
    Translator::registerHandler(std::bind(&AirChatPicker::retranslate, this), this);
}

AirChatPicker::~AirChatPicker()
{
    Translator::unregister(this);
}

void AirChatPicker::retranslate()
{
    search->setPlaceholder(AirStrings::text(Text::ForwardSearch));
}

void AirChatPicker::setTargets(const QVector<Air::Entry>& chats)
{
    targets = chats;
    if (chosen.isEmpty() && !targets.isEmpty()) {
        chosen = targets.first().id;
    }
    rebuild();
}

QString AirChatPicker::chosenId() const
{
    for (QAbstractButton* button : group->buttons()) {
        if (button->isChecked()) {
            return static_cast<AirChatPickerRow*>(button)->entryId();
        }
    }
    return QString();
}

void AirChatPicker::choose(const QString& entryId)
{
    chosen = entryId;
    for (QAbstractButton* button : group->buttons()) {
        if (static_cast<AirChatPickerRow*>(button)->entryId() == entryId) {
            button->setChecked(true);
        }
    }
}

void AirChatPicker::rebuild()
{
    for (QAbstractButton* button : group->buttons()) {
        group->removeButton(button);
    }
    while (rows->count() > 1) {
        QLayoutItem* const item = rows->takeAt(0);
        delete item->widget();
        delete item;
    }
    int at = 0;
    for (const Air::Entry& entry : targets) {
        if (!query.isEmpty() && !entry.title.contains(query, Qt::CaseInsensitive)) {
            continue;
        }
        auto* const row = new AirChatPickerRow(entry, rowsHolder);
        group->addButton(row);
        row->setChecked(entry.id == chosen);
        const QString id = entry.id;
        connect(row, &QAbstractButton::toggled, this, [this, id](bool checked) {
            if (checked) {
                chosen = id;
            }
        });
        rows->insertWidget(at++, row);
    }
    // A search that hides the chosen row chooses the first one it shows.
    if (chosenId().isEmpty() && !group->buttons().isEmpty()) {
        group->buttons().first()->setChecked(true);
    }
}
