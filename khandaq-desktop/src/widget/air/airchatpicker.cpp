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

#include "src/model/air/airconversation.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QKeyEvent>
#include <QLabel>
#include <QPainter>
#include <QScrollArea>
#include <QTextDocument>
#include <QTextEdit>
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

/** As many rows show at once (section 4); the rest scroll. */
constexpr int rowsTall = 8;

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

bool isUpOrDown(const QKeyEvent* key)
{
    return key->key() == Qt::Key_Up || key->key() == Qt::Key_Down;
}

bool isEnter(const QKeyEvent* key)
{
    return (key->key() == Qt::Key_Return || key->key() == Qt::Key_Enter)
           && !(key->modifiers() & Qt::ShiftModifier);
}
} // namespace

AirChatPickerRow::AirChatPickerRow(const Air::ForwardChat& chat, QWidget* parent)
    : QAbstractButton(parent)
    , id{chat.entry.id}
{
    setObjectName(QStringLiteral("chatPickerRow"));
    // Checkable for what a screen reader says of it; the picker sets the mark (nextCheckState).
    setCheckable(true);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    tile = new AirTile(Size::tileCompact, this);
    tile->setAttribute(Qt::WA_TransparentForMouseEvents);
    setChat(chat);
    AirPaint::followTheme(this);
}

const QString& AirChatPickerRow::entryId() const
{
    return id;
}

void AirChatPickerRow::setChat(const Air::ForwardChat& chat)
{
    setText(chat.entry.title);
    // KHANDAQ (names, 30.11.2026): an "&" in the name made a shortcut of the letter after it.
    setShortcut(QKeySequence());
    refusal = chat.refusal;
    tile->setPerson(chat.entry.title, chat.entry.tone);
    tile->setKind(tileKindOf(chat.entry));
    describe();
    update();
}

void AirChatPickerRow::setMarked(bool marked)
{
    setChecked(marked);
    update();
}

bool AirChatPickerRow::isDimmed() const
{
    return !refusal.isEmpty();
}

void AirChatPickerRow::describe()
{
    setAccessibleName(text());
    // A dimmed row says why it takes no mark.
    setAccessibleDescription(refusal);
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
    const bool dimmed = isDimmed();
    if (hovered && !dimmed) {
        AirPaint::box(painter, QRectF(rect()), Radius::field, air().color(Color::Sunken), QColor());
    }
    const int mark = Size::badge;
    const int textStart = Space::s8 + Size::tileCompact + Space::s10;
    const int textWidth = std::max(0, width() - textStart - Space::s10 - mark - Space::s12);
    const QFont titleFont = air().font(TextRole::Body);
    const QFontMetrics titleMetrics(titleFont);
    painter.setFont(titleFont);
    painter.setPen(air().color(dimmed ? Color::Ink3 : Color::Ink));
    if (!dimmed) {
        AirPaint::ownText(painter, fromStart(this, QRect(textStart, 0, textWidth, height())),
                          Qt::AlignVCenter | Qt::TextSingleLine,
                          titleMetrics.elidedText(text(), Qt::ElideRight, textWidth));
    } else {
        // The title over the words of the chat's own hint, both dimmed.
        const QFont whyFont = air().font(TextRole::Caption);
        const QFontMetrics whyMetrics(whyFont);
        const int lines = titleMetrics.height() + whyMetrics.height();
        const int top = (height() - lines) / 2;
        AirPaint::ownText(painter,
                          fromStart(this, QRect(textStart, top, textWidth, titleMetrics.height())),
                          Qt::AlignVCenter | Qt::TextSingleLine,
                          titleMetrics.elidedText(text(), Qt::ElideRight, textWidth));
        painter.setFont(whyFont);
        AirPaint::ownText(painter,
                          fromStart(this, QRect(textStart, top + titleMetrics.height(), textWidth,
                                                whyMetrics.height())),
                          Qt::AlignVCenter | Qt::TextSingleLine,
                          whyMetrics.elidedText(refusal, Qt::ElideRight, textWidth));
    }
    if (!dimmed) {
        // The round mark at the end edge: a ring, filled in ink with a check while chosen.
        const QRectF circle(
            fromStart(this, QRect(width() - Space::s12 - mark, (height() - mark) / 2, mark, mark)));
        if (isChecked()) {
            AirPaint::box(painter, circle, mark / 2.0, air().color(Color::Ink), QColor());
            const int icon = Size::iconSmall;
            painter.drawPixmap(QPointF(circle.center().x() - icon / 2.0,
                                       circle.center().y() - icon / 2.0),
                               air().icon(QStringLiteral("check"), air().color(Color::OnInk), icon,
                                          devicePixelRatioF()));
        } else {
            AirPaint::box(painter, circle, mark / 2.0, air().color(Color::Surface),
                          air().color(Color::LineStrong));
        }
    }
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

void AirChatPickerRow::mouseDoubleClickEvent(QMouseEvent* event)
{
    // The first click of the two marked the row already: the second is no click of its own.
    event->accept();
    emit doubleClicked();
}

void AirChatPickerRow::nextCheckState() {}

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
    scroll->setFixedHeight(rowsTall * Size::rowDeskCompact);
    rowsHolder = new QWidget(scroll);
    rowsHolder->setAutoFillBackground(false);
    rows = new QVBoxLayout(rowsHolder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(0);
    none = new QLabel(rowsHolder);
    none->setObjectName(QStringLiteral("chatPickerNone"));
    none->setAlignment(Qt::AlignCenter);
    none->setWordWrap(true);
    none->setFont(air().font(TextRole::Body));
    none->hide();
    rows->addWidget(none);
    rows->addStretch(1);
    scroll->setWidget(rowsHolder);
    scroll->viewport()->setAutoFillBackground(false);
    column->addWidget(scroll);

    bar = new QWidget(this);
    bar->setObjectName(QStringLiteral("chatPickerBar"));
    auto* const barColumn = new QVBoxLayout(bar);
    barColumn->setContentsMargins(0, 0, 0, 0);
    barColumn->setSpacing(Space::s8);
    names = new QLabel(bar);
    names->setObjectName(QStringLiteral("chatPickerNames"));
    names->setTextFormat(Qt::PlainText);
    names->setFont(air().font(TextRole::Label));
    // Elided by hand to its width (refreshBar): a long list must not widen the dialog.
    names->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    barColumn->addWidget(names);
    commentField = new AirTextField(AirTextField::Kind::Message, bar);
    commentField->setObjectName(QStringLiteral("chatPickerComment"));
    barColumn->addWidget(commentField);
    counter = new QLabel(bar);
    counter->setObjectName(QStringLiteral("chatPickerCounter"));
    counter->setFont(air().font(TextRole::Caption));
    counter->hide();
    barColumn->addWidget(counter);
    bar->hide();
    column->addWidget(bar);

    connect(search, &AirTextField::changed, this, [this] {
        query = search->text();
        rebuild();
    });
    connect(search, &AirTextField::submitted, this, [this] {
        if (!chosen.isEmpty()) {
            emit sendAsked();
        }
    });
    connect(commentField, &AirTextField::changed, this, [this] {
        refreshCounter();
        emit heightChanged();
    });
    connect(commentField, &AirTextField::submitted, this, [this] {
        if (!chosen.isEmpty()) {
            emit sendAsked();
        }
    });
    search->edit()->installEventFilter(this);
    const auto restyle = [this] {
        AirPaint::textColor(none, air().color(Color::Ink3));
        AirPaint::textColor(names, air().color(Color::Ink2));
        AirPaint::textColor(counter, air().color(Color::Ink3));
    };
    connect(&AirStyle::instance(), &AirStyle::changed, this, restyle);
    restyle();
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
    commentField->setPlaceholder(AirStrings::text(Text::ForwardComment));
    none->setText(AirStrings::text(Text::ForwardNone));
    refreshBar();
    refreshCounter();
}

void AirChatPicker::setChats(const QVector<Air::ForwardChat>& chats, const QString& privateOfGroup)
{
    privateOf = privateOfGroup;
    ordered = Air::forwardRows(chats, privateOf, QString());
    chosen = Air::forwardMarked(chosen, ordered, privateOf);
    rebuild();
    refreshBar();
}

void AirChatPicker::updateChats(const QVector<Air::ForwardChat>& chats)
{
    QHash<QString, Air::ForwardChat> now;
    for (const Air::ForwardChat& chat : chats) {
        now.insert(chat.entry.id, chat);
    }
    QVector<Air::ForwardChat> kept;
    bool gone = false;
    for (const Air::ForwardChat& chat : ordered) {
        const auto found = now.constFind(chat.entry.id);
        if (found == now.constEnd() || found->gone != Air::ForwardChat::Gone::None) {
            gone = true;
            continue;
        }
        kept.append(*found);
        if (AirChatPickerRow* const row = rowsById.value(chat.entry.id)) {
            row->setChat(*found);
        }
    }
    ordered = kept;
    const QStringList before = chosen;
    chosen = Air::forwardMarked(chosen, ordered, privateOf);
    if (gone) {
        rebuild();
    }
    refreshBar();
    if (chosen != before) {
        emit choiceChanged();
    }
}

QStringList AirChatPicker::chosenIds() const
{
    return chosen;
}

QString AirChatPicker::comment() const
{
    return commentField->text();
}

QString AirChatPicker::titleOf(const QString& entryId) const
{
    for (const Air::ForwardChat& chat : ordered) {
        if (chat.entry.id == entryId) {
            return chat.entry.title;
        }
    }
    return QString();
}

Air::ForwardTap AirChatPicker::tap(const QString& entryId)
{
    const auto found =
        std::find_if(ordered.cbegin(), ordered.cend(),
                     [&entryId](const Air::ForwardChat& chat) { return chat.entry.id == entryId; });
    if (found == ordered.cend()) {
        return Air::ForwardTap::Dimmed;
    }
    const QStringList before = chosen;
    const Air::ForwardTap did =
        oneChat ? Air::oneChatTap(&chosen, *found) : Air::forwardTap(&chosen, *found);
    // A mark that moved leaves the row it was on.
    for (const QString& id : before) {
        if (!chosen.contains(id)) {
            if (AirChatPickerRow* const row = rowsById.value(id)) {
                row->setMarked(false);
            }
        }
    }
    switch (did) {
    case Air::ForwardTap::Marked:
    case Air::ForwardTap::Unmarked:
        if (AirChatPickerRow* const row = rowsById.value(entryId)) {
            row->setMarked(did == Air::ForwardTap::Marked);
        }
        refreshBar();
        emit choiceChanged();
        break;
    case Air::ForwardTap::Full:
        AirToast::post(this, AirStrings::text(Text::ForwardFull));
        break;
    case Air::ForwardTap::Dimmed:
        break;
    }
    return did;
}

QStringList AirChatPicker::shownIds() const
{
    QStringList ids;
    for (const AirChatPickerRow* row : shownRows()) {
        ids.append(row->entryId());
    }
    return ids;
}

void AirChatPicker::focusSearch()
{
    search->edit()->setFocus(Qt::OtherFocusReason);
}

QVector<AirChatPickerRow*> AirChatPicker::shownRows() const
{
    QVector<AirChatPickerRow*> shown;
    for (int i = 0; i < rows->count(); ++i) {
        if (auto* const row = qobject_cast<AirChatPickerRow*>(rows->itemAt(i)->widget())) {
            shown.append(row);
        }
    }
    return shown;
}

void AirChatPicker::rebuild()
{
    const bool hadFocus = rowsHolder->isAncestorOf(QApplication::focusWidget());
    for (AirChatPickerRow* const row : shownRows()) {
        rows->removeWidget(row);
        delete row;
    }
    rowsById.clear();
    int at = 0;
    for (const Air::ForwardChat& chat : ordered) {
        if (!Air::forwardTitleMatches(chat.entry.title, query)) {
            continue;
        }
        auto* const row = new AirChatPickerRow(chat, rowsHolder);
        row->setMarked(chosen.contains(chat.entry.id));
        const QString id = chat.entry.id;
        connect(row, &QAbstractButton::clicked, this, [this, id] { tap(id); });
        connect(row, &AirChatPickerRow::doubleClicked, this, [this, id] {
            if (!chosen.contains(id)) {
                tap(id);
            }
            if (!chosen.isEmpty()) {
                emit sendAsked();
            }
        });
        row->installEventFilter(this);
        rowsById.insert(id, row);
        // Under the line of no match, which stays first and hidden while a row shows.
        rows->insertWidget(1 + at++, row);
        // Shown now, not from the loop as a layout shows a widget put into it: Down from the search moves the focus to
        // the first row even when it comes right after the rows were made (a key typed into the search, then Down).
        row->show();
    }
    none->setVisible(at == 0 && !query.trimmed().isEmpty());
    if (hadFocus) {
        focusSearch();
    }
}

void AirChatPicker::setOneChat(bool one)
{
    oneChat = one;
    refreshBar();
}

void AirChatPicker::setCommentShown(bool shown)
{
    commentShown = shown;
    commentField->setVisible(shown);
    refreshCounter();
    emit heightChanged();
}

void AirChatPicker::refreshBar()
{
    // Send in a personal chat sends the files and their own caption: no comment.
    const bool barShown = !oneChat && !chosen.isEmpty();
    if (bar->isVisibleTo(this) != barShown) {
        bar->setVisible(barShown);
        emit heightChanged();
    }
    QStringList titles;
    for (const QString& id : chosen) {
        titles.append(Names::isolate(titleOf(id)));
    }
    const QString all = Translator::locale().createSeparatedList(titles);
    const int room = std::max(0, names->width());
    names->setText(room > 0 ? names->fontMetrics().elidedText(all, Qt::ElideRight, room) : all);
    // The names are the people's words: the tooltip says them as text, never as markup
    // (NAMES.md 6.1).
    names->setToolTip(Qt::convertFromPlainText(all, Qt::WhiteSpaceNormal));
}

void AirChatPicker::refreshCounter()
{
    // The room a comment has as the composer counts it; past it the words go in parts.
    const Air::ComposeRoom room = Air::composeRoom(Air::utf8Length(commentField->text()));
    counter->setText(room.shown ? AirStrings::composeCounterText(room.left) : QString());
    counter->setVisible(room.shown && commentShown);
}

void AirChatPicker::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    refreshBar();
}

void AirChatPicker::moveFocus(QWidget* from, int step)
{
    const QVector<AirChatPickerRow*> shown = shownRows();
    if (shown.isEmpty()) {
        return;
    }
    const int at = shown.indexOf(qobject_cast<AirChatPickerRow*>(from));
    int next = at < 0 ? (step > 0 ? 0 : -1) : at + step;
    if (next < 0) {
        // Up from the first row goes back to the search.
        focusSearch();
        return;
    }
    if (next >= shown.size()) {
        if (bar->isVisible() && commentShown) {
            commentField->edit()->setFocus(Qt::TabFocusReason);
        }
        return;
    }
    shown.at(next)->setFocus(Qt::TabFocusReason);
    scroll->ensureWidgetVisible(shown.at(next), 0, 0);
}

bool AirChatPicker::eventFilter(QObject* watched, QEvent* event)
{
    if (event->type() != QEvent::KeyPress) {
        return QWidget::eventFilter(watched, event);
    }
    const auto* const key = static_cast<QKeyEvent*>(event);
    if (watched == search->edit()) {
        if (key->key() == Qt::Key_Down) {
            moveFocus(nullptr, 1);
            return true;
        }
        return QWidget::eventFilter(watched, event);
    }
    auto* const row = qobject_cast<AirChatPickerRow*>(watched);
    if (!row) {
        return QWidget::eventFilter(watched, event);
    }
    if (isUpOrDown(key)) {
        moveFocus(row, key->key() == Qt::Key_Down ? 1 : -1);
        return true;
    }
    if (isEnter(key)) {
        if (!chosen.isEmpty()) {
            emit sendAsked();
        }
        return true;
    }
    return QWidget::eventFilter(watched, event);
}
