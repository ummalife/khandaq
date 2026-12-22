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

#include "airgroupviews.h"

#include "src/model/air/airconversation.h"
#include "src/model/air/airmodel.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QStyle>
#include <QTextEdit>
#include <QVBoxLayout>

#include <functional>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** From this many contacts on, an invitation list offers a search by name. */
constexpr int inviteSearchFrom = 8;

/** A rectangle laid out from the start edge, turned for a right-to-left interface. */
QRect visual(const QWidget* widget, const QRect& logical)
{
    return QStyle::visualRect(widget->layoutDirection(), widget->rect(), logical);
}

/** The text alignment of the interface's start edge, as an absolute one. */
int startAlignment(const QWidget* widget)
{
    return static_cast<int>(
        QStyle::visualAlignment(widget->layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
}

/**
 * The online dot over the end corner of a member's tile, cut out of the tile by a ring of the
 * ground the row stands on. The pointer passes through it.
 */
class LiveDot : public QWidget
{
public:
    LiveDot(std::function<QColor()> ground_, QWidget* parent)
        : QWidget(parent)
        , ground{std::move(ground_)}
    {
        setAttribute(Qt::WA_TransparentForMouseEvents);
        const int side = Size::dot + 2 * static_cast<int>(Stroke::strong);
        setFixedSize(side, side);
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(ground());
        painter.drawEllipse(QRectF(rect()));
        const qreal ring = Stroke::strong;
        painter.setBrush(air().color(Color::Live));
        painter.drawEllipse(QRectF(rect()).adjusted(ring, ring, -ring, -ring));
    }

private:
    std::function<QColor()> ground;
};

/**
 * The note under a contact's name in the invitation list: in the group already (KHANDAQ
 * 29.11.2026, inbox #70), or offline now, their invitation waiting for them (0.2.60); none else.
 */
QString inviteNote(const Air::InviteCandidate& candidate)
{
    if (candidate.alreadyMember) {
        return AirStrings::text(Text::InviteAlreadyMember);
    }
    return candidate.canInvite() && !candidate.online ? AirStrings::text(Text::InviteWhenOnline)
                                                      : QString();
}
} // namespace

// ---- AirMemberRow ----

AirMemberRow::AirMemberRow(const Air::GroupMember& member, bool presenceKnown_, QWidget* parent)
    : QAbstractButton(parent)
    , shown{member}
    , presenceKnown{presenceKnown_}
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    tile = new AirTile(Size::tileDesk, this);
    tile->setAttribute(Qt::WA_TransparentForMouseEvents);
    dot = new LiveDot([this] { return ground(); }, this);
    showMember();
    AirPaint::followTheme(this);
}

const Air::GroupMember& AirMemberRow::member() const
{
    return shown;
}

bool AirMemberRow::setMember(const Air::GroupMember& member, bool presenceKnown_)
{
    if (member == shown && presenceKnown_ == presenceKnown) {
        return false;
    }
    shown = member;
    presenceKnown = presenceKnown_;
    showMember();
    update();
    return true;
}

void AirMemberRow::setInert(bool inert_)
{
    if (inert == inert_) {
        return;
    }
    inert = inert_;
    showMember();
    update();
}

void AirMemberRow::retranslate()
{
    showMember();
    update();
}

void AirMemberRow::showMember()
{
    setObjectName(shown.isSelf ? QStringLiteral("groupMemberSelf") : QStringLiteral("groupMember"));
    tile->setPerson(shown.name, Air::toneIndex(shown.toneKey()));
    // KHANDAQ (APP-08): your own row wears your tile in ink, as on the phones.
    tile->setKind(shown.isSelf ? AirTile::Kind::Own : AirTile::Kind::Person);
    dot->setVisible(presenceKnown && shown.online);
    if (shown.isSelf || inert) {
        // Your own row only says who you are; so does every row of a group you left.
        setFocusPolicy(Qt::NoFocus);
        setAttribute(Qt::WA_TransparentForMouseEvents);
        unsetCursor();
        setToolTip(QString());
        setAccessibleDescription(QString());
    } else {
        setFocusPolicy(Qt::StrongFocus);
        setAttribute(Qt::WA_TransparentForMouseEvents, false);
        setCursor(Qt::PointingHandCursor);
        setToolTip(AirStrings::text(Text::GroupMemberHint));
        setAccessibleDescription(AirStrings::text(Text::GroupMemberHint));
    }
    // KHANDAQ (UX-1): the name of anyone isolated in the words said of them, as our own is.
    const QString spokenName = shown.isSelf ? nameText() : Names::isolate(shown.name);
    setAccessibleName(AirStrings::text(Text::GroupMemberStatus).arg(spokenName, statusText()));
}

void AirMemberRow::setPhoto(const QPixmap& photo)
{
    // Every refresh of the dossier hands each row its photo: the same one paints nothing again.
    if (photo.cacheKey() == photoKey) {
        return;
    }
    photoKey = photo.cacheKey();
    tile->setPhoto(photo);
}

QColor AirMemberRow::ground() const
{
    return (hovered || isDown()) && !shown.isSelf ? air().color(Color::Selected)
                                                  : air().color(Color::Surface);
}

QString AirMemberRow::nameText() const
{
    return shown.isSelf
               ? AirStrings::text(Text::GroupMemberYou).arg(Names::isolate(shown.name))
               : shown.name;
}

QString AirMemberRow::statusText() const
{
    return AirStrings::groupMemberStatusText(shown, presenceKnown);
}

QSize AirMemberRow::sizeHint() const
{
    return QSize(Size::listColumn, Size::rowDesk);
}

void AirMemberRow::resizeEvent(QResizeEvent* event)
{
    QAbstractButton::resizeEvent(event);
    placeParts();
}

void AirMemberRow::changeEvent(QEvent* event)
{
    QAbstractButton::changeEvent(event);
    if (event->type() == QEvent::LayoutDirectionChange) {
        placeParts();
        update();
    }
}

void AirMemberRow::placeParts()
{
    const QRect tileRect(Space::s12, (height() - Size::tileDesk) / 2, Size::tileDesk, Size::tileDesk);
    tile->setGeometry(visual(this, tileRect));
    // The dot sits on the tile's lower end corner, a stroke outside it.
    const int side = dot->width();
    const int stroke = static_cast<int>(Stroke::strong);
    const QRect dotRect(tileRect.right() - side + stroke + 1, tileRect.bottom() - side + stroke + 1,
                        side, side);
    dot->setGeometry(visual(this, dotRect));
    dot->raise();
}

void AirMemberRow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.fillRect(rect(), ground());

    const int textStart = Space::s12 + Size::tileDesk + Space::s12;
    const int textWidth = std::max(0, width() - textStart - Space::s12);
    const int nameHeight = air().lineHeight(TextRole::Body);
    const int statusHeight = air().lineHeight(TextRole::Caption);
    const int top = (height() - nameHeight - Space::s2 - statusHeight) / 2;
    const int flags = startAlignment(this) | Qt::TextSingleLine;

    painter.setFont(air().font(TextRole::Body));
    painter.setPen(air().color(Color::Ink));
    const QString name = painter.fontMetrics().elidedText(nameText(), Qt::ElideRight, textWidth);
    AirPaint::ownText(painter, visual(this, QRect(textStart, top, textWidth, nameHeight)), flags, name);

    painter.setFont(air().font(TextRole::Caption));
    painter.setPen(air().color(Color::Ink3));
    const QString status = painter.fontMetrics().elidedText(statusText(), Qt::ElideRight, textWidth);
    painter.drawText(visual(this,
                            QRect(textStart, top + nameHeight + Space::s2, textWidth, statusHeight)),
                     flags, status);

    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), Radius::small);
    }
}

void AirMemberRow::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    dot->update();
    QAbstractButton::enterEvent(event);
}

void AirMemberRow::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    dot->update();
    QAbstractButton::leaveEvent(event);
}

// ---- AirRadioRow ----

AirRadioRow::AirRadioRow(QWidget* parent)
    : QAbstractButton(parent)
{
    setCheckable(true);
    setAutoExclusive(true);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    QSizePolicy policy(QSizePolicy::Expanding, QSizePolicy::Preferred);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
    AirPaint::followTheme(this);
}

void AirRadioRow::setNote(const QString& note_)
{
    if (note != note_) {
        note = note_;
        setAccessibleDescription(note);
        updateGeometry();
        update();
    }
}

void AirRadioRow::measure(int width, QRect* title, QRect* noteRect) const
{
    const int textStart = Size::mark + Space::s10;
    const int textWidth = std::max(1, width - textStart);
    const QFontMetrics titleMetrics(air().font(TextRole::Body));
    const QFontMetrics noteMetrics(air().font(TextRole::Caption));
    const QRect titleBox =
        titleMetrics.boundingRect(QRect(0, 0, textWidth, QWIDGETSIZE_MAX), Qt::TextWordWrap, text());
    const int titleHeight = std::max(titleBox.height(), air().lineHeight(TextRole::Body));
    // The title stands in the middle of the chip height when it is one line.
    const int top = std::max(0, (Size::chip - titleHeight) / 2);
    *title = QRect(textStart, top, textWidth, titleHeight);
    if (note.isEmpty()) {
        *noteRect = QRect(textStart, title->bottom() + 1, textWidth, 0);
        return;
    }
    const QRect noteBox =
        noteMetrics.boundingRect(QRect(0, 0, textWidth, QWIDGETSIZE_MAX), Qt::TextWordWrap, note);
    *noteRect = QRect(textStart, title->bottom() + 1 + Space::s2, textWidth, noteBox.height());
}

bool AirRadioRow::hasHeightForWidth() const
{
    return true;
}

int AirRadioRow::heightForWidth(int width) const
{
    QRect title;
    QRect noteRect;
    measure(width, &title, &noteRect);
    return std::max(Size::chip, noteRect.bottom() + 1 + Space::s4);
}

QSize AirRadioRow::sizeHint() const
{
    return QSize(Size::listColumn, heightForWidth(Size::listColumn));
}

QSize AirRadioRow::minimumSizeHint() const
{
    return QSize(Size::mark + Space::s10 + Space::s64, Size::chip);
}

void AirRadioRow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    QRect title;
    QRect noteRect;
    measure(width(), &title, &noteRect);

    // The mark: centred on the first line of the title.
    const int lineHeight = air().lineHeight(TextRole::Body);
    const QRect markLogical(0, title.top() + (lineHeight - Size::mark) / 2, Size::mark, Size::mark);
    const QRectF mark = QRectF(visual(this, markLogical));
    const QColor ink = air().color(Color::Ink);
    if (isChecked()) {
        const qreal stroke = Stroke::strong;
        painter.setPen(QPen(ink, stroke));
        painter.setBrush(air().color(Color::Surface));
        painter.drawEllipse(mark.adjusted(stroke / 2, stroke / 2, -stroke / 2, -stroke / 2));
        painter.setPen(Qt::NoPen);
        painter.setBrush(ink);
        const qreal inset = (Size::mark - Size::dot) / 2.0;
        painter.drawEllipse(mark.adjusted(inset, inset, -inset, -inset));
    } else {
        const QColor border = hovered ? air().color(Color::Ink3) : air().color(Color::LineStrong);
        painter.setPen(QPen(border, Stroke::hairline));
        painter.setBrush(air().color(Color::Surface));
        painter.drawEllipse(mark.adjusted(0.5, 0.5, -0.5, -0.5));
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, mark.adjusted(-3, -3, 3, 3), Radius::round);
    }

    const int flags = startAlignment(this) | Qt::TextWordWrap;
    painter.setFont(air().font(TextRole::Body));
    painter.setPen(isEnabled() ? ink : air().color(Color::Ink3));
    painter.drawText(visual(this, title), (flags & ~Qt::AlignVCenter) | Qt::AlignTop, text());
    if (!note.isEmpty()) {
        painter.setFont(air().font(TextRole::Caption));
        painter.setPen(air().color(Color::Ink2));
        painter.drawText(visual(this, noteRect), (flags & ~Qt::AlignVCenter) | Qt::AlignTop, note);
    }
}

void AirRadioRow::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirRadioRow::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

// ---- AirInviteRow ----

AirInviteRow::AirInviteRow(const Air::InviteCandidate& candidate, QWidget* parent)
    : QAbstractButton(parent)
    , shown{candidate}
{
    setObjectName(QStringLiteral("inviteRow"));
    setCheckable(true);
    setEnabled(candidate.canInvite());
    setFocusPolicy(Qt::StrongFocus);
    setCursor(candidate.canInvite() ? Qt::PointingHandCursor : Qt::ArrowCursor);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    tile = new AirTile(Size::tileCompact, this);
    tile->setAttribute(Qt::WA_TransparentForMouseEvents);
    tile->setPerson(candidate.name, Air::toneIndex(candidate.publicKey));
    setAccessibleName(candidate.name);
    const QString note = inviteNote(candidate);
    if (!note.isEmpty()) {
        setAccessibleDescription(note);
    }
    AirPaint::followTheme(this);
}

const Air::InviteCandidate& AirInviteRow::candidate() const
{
    return shown;
}

QSize AirInviteRow::sizeHint() const
{
    return QSize(Size::listColumn, Size::rowDeskCompact);
}

void AirInviteRow::resizeEvent(QResizeEvent* event)
{
    QAbstractButton::resizeEvent(event);
    const int tileStart = Space::s8 + Size::mark + Space::s10;
    tile->setGeometry(visual(this, QRect(tileStart, (height() - Size::tileCompact) / 2,
                                         Size::tileCompact, Size::tileCompact)));
}

void AirInviteRow::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    if (hovered && isEnabled()) {
        AirPaint::box(painter, QRectF(rect()), Radius::field, air().color(Color::Selected), QColor());
    }

    // kq-check: the square mark in ink once chosen.
    const QRectF mark =
        QRectF(visual(this, QRect(Space::s8, (height() - Size::mark) / 2, Size::mark, Size::mark)));
    if (isChecked()) {
        AirPaint::box(painter, mark, Radius::small, air().color(Color::Ink), QColor());
        const int icon = Size::iconSmall;
        const QPixmap check =
            air().icon(QStringLiteral("check"), air().color(Color::OnInk), icon, devicePixelRatioF());
        painter.drawPixmap(QPointF(mark.center().x() - icon / 2.0, mark.center().y() - icon / 2.0),
                           check);
    } else {
        const QColor border = !isEnabled() ? air().color(Color::Line)
                              : hovered    ? air().color(Color::Ink3)
                                           : air().color(Color::LineStrong);
        AirPaint::box(painter, mark, Radius::small, air().color(Color::Surface), border);
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, mark.adjusted(-3, -3, 3, 3), Radius::small + 3);
    }

    const int textStart = Space::s8 + Size::mark + Space::s10 + Size::tileCompact + Space::s10;
    const int textWidth = std::max(0, width() - textStart - Space::s8);
    const int flags = startAlignment(this) | Qt::TextSingleLine;
    const int nameHeight = air().lineHeight(TextRole::Body);
    // KHANDAQ (0.2.60): a contact offline now is a choice as any other, in ink; the note under the
    // name says their invitation waits for them. One in the group already (29.11.2026, inbox #70)
    // is greyed with the row, and its note says why.
    const QString noteText = inviteNote(shown);
    const bool noted = !noteText.isEmpty();
    const int noteHeight = noted ? air().lineHeight(TextRole::Caption) : 0;
    const int top = (height() - nameHeight - (noted ? Space::s2 + noteHeight : 0)) / 2;
    painter.setFont(air().font(TextRole::Body));
    painter.setPen(isEnabled() ? air().color(Color::Ink) : air().color(Color::Ink2));
    const QString name = painter.fontMetrics().elidedText(shown.name, Qt::ElideRight, textWidth);
    AirPaint::ownText(painter, visual(this, QRect(textStart, top, textWidth, nameHeight)), flags, name);
    if (noted) {
        painter.setFont(air().font(TextRole::Caption));
        painter.setPen(air().color(Color::Ink3));
        const QString note = painter.fontMetrics().elidedText(noteText, Qt::ElideRight, textWidth);
        painter.drawText(visual(this, QRect(textStart, top + nameHeight + Space::s2, textWidth,
                                            noteHeight)),
                         flags, note);
    }
}

void AirInviteRow::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirInviteRow::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

// ---- AirInviteList ----

AirInviteList::AirInviteList(QWidget* parent)
    : QWidget(parent)
{
    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s8);
    search = new AirTextField(AirTextField::Kind::Line, this);
    search->setObjectName(QStringLiteral("inviteSearch"));
    column->addWidget(search);
    empty = new QLabel(this);
    empty->setTextFormat(Qt::PlainText);
    empty->setWordWrap(true);
    column->addWidget(empty);
    rowsHolder = new QWidget(this);
    rows = new QVBoxLayout(rowsHolder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(0);
    column->addWidget(rowsHolder);

    connect(search, &AirTextField::changed, this, [this] {
        query = search->text();
        rebuild();
    });
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirInviteList::restyle);
    Translator::registerHandler(std::bind(&AirInviteList::retranslate, this), this);
    restyle();
    retranslate();
}

AirInviteList::~AirInviteList()
{
    Translator::unregister(this);
}

void AirInviteList::setCandidates(const QVector<Air::InviteCandidate>& candidates_)
{
    if (candidates_ == candidates) {
        // Nothing changed: the rows, the focus and the scroll stay as they are.
        return;
    }
    candidates = candidates_;
    // A choice stays only while its contact can still be invited.
    QSet<QString> kept;
    for (const Air::InviteCandidate& candidate : candidates) {
        if (candidate.canInvite() && chosenKeys.contains(candidate.publicKey)) {
            kept.insert(candidate.publicKey);
        }
    }
    const bool changed = kept != chosenKeys;
    chosenKeys = kept;
    rebuild();
    if (changed) {
        emit choiceChanged(chosenKeys.size());
    }
}

QVector<Air::InviteCandidate> AirInviteList::chosen() const
{
    QVector<Air::InviteCandidate> result;
    for (const Air::InviteCandidate& candidate : Air::arrangedInvites(candidates, QString())) {
        if (candidate.canInvite() && chosenKeys.contains(candidate.publicKey)) {
            result.append(candidate);
        }
    }
    return result;
}

void AirInviteList::choose(const QString& publicKey)
{
    for (const Air::InviteCandidate& candidate : candidates) {
        if (candidate.publicKey == publicKey && candidate.canInvite()
            && !chosenKeys.contains(publicKey)) {
            chosenKeys.insert(publicKey);
            rebuild();
            emit choiceChanged(chosenKeys.size());
            return;
        }
    }
}

void AirInviteList::clearChoice()
{
    const bool changed = !chosenKeys.isEmpty() || !query.isEmpty();
    chosenKeys.clear();
    query.clear();
    search->setText(QString());
    rebuild();
    if (changed) {
        emit choiceChanged(0);
    }
}

void AirInviteList::retranslate()
{
    search->setPlaceholder(AirStrings::text(Text::InviteSearch));
    search->edit()->setAccessibleName(AirStrings::text(Text::InviteSearch));
    rebuild();
}

void AirInviteList::restyle()
{
    empty->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(empty, air().color(Color::Ink2));
}

void AirInviteList::rebuild()
{
    QWidget* const focused = focusWidget();
    const QString focusedKey = focused && focused->parentWidget() == rowsHolder
                                   ? static_cast<AirInviteRow*>(focused)->candidate().publicKey
                                   : QString();
    while (QLayoutItem* item = rows->takeAt(0)) {
        delete item->widget();
        delete item;
    }
    search->setVisible(candidates.size() >= inviteSearchFrom);
    const QVector<Air::InviteCandidate> shown = Air::arrangedInvites(candidates, query);
    for (const Air::InviteCandidate& candidate : shown) {
        auto* const row = new AirInviteRow(candidate, rowsHolder);
        row->setChecked(chosenKeys.contains(candidate.publicKey));
        const QString key = candidate.publicKey;
        connect(row, &AirInviteRow::toggled, this, [this, key](bool checked) {
            if (checked) {
                chosenKeys.insert(key);
            } else {
                chosenKeys.remove(key);
            }
            emit choiceChanged(chosenKeys.size());
        });
        rows->addWidget(row);
        if (key == focusedKey) {
            row->setFocus(Qt::OtherFocusReason);
        }
    }
    // Tab reaches the rows after the search, not after everything else in the window.
    AirFocus::inPlace(rowsHolder);
    if (candidates.isEmpty()) {
        empty->setText(AirStrings::text(Text::InviteNoContacts));
    } else if (shown.isEmpty()) {
        empty->setText(AirStrings::text(Text::InviteNobodyFound));
    } else {
        empty->clear();
    }
    empty->setVisible(!empty->text().isEmpty());
    rowsHolder->setVisible(!shown.isEmpty());
    updateGeometry();
}

// ---- AirMentionList ----

constexpr int AirMentionList::maxRows;

AirMentionList::AirMentionList(QTextEdit* field_, QWidget* parent)
    : QWidget(parent)
    , field{field_}
{
    setObjectName(QStringLiteral("mentionList"));
    // The field keeps the focus: a click on a row takes the member without taking the keyboard.
    setFocusPolicy(Qt::NoFocus);
    setMouseTracking(true);
    setCursor(Qt::PointingHandCursor);
    setAccessibleName(AirStrings::text(Text::MentionListName));
    hide();
    if (field) {
        field->installEventFilter(this);
    }
    AirPaint::followTheme(this);
}

void AirMentionList::setChoices(const QVector<Air::MentionChoice>& choices,
                                const QHash<QString, QPixmap>& photos)
{
    const QString chosenKey = choice().member.publicKey;
    offered = choices.mid(0, maxRows);
    current = 0;
    // The choice stays on the member it was on while they are still offered.
    for (int i = 0; i < offered.size(); ++i) {
        if (offered.at(i).member.publicKey == chosenKey) {
            current = i;
            break;
        }
    }
    while (tiles.size() < offered.size()) {
        auto* const tile = new AirTile(Size::tileCompact, this);
        tile->setAttribute(Qt::WA_TransparentForMouseEvents);
        tiles.append(tile);
    }
    for (int i = 0; i < tiles.size(); ++i) {
        const bool shown = i < offered.size();
        if (shown) {
            const Air::GroupMember& member = offered.at(i).member;
            tiles.at(i)->setPerson(member.name, Air::toneIndex(member.toneKey()));
            tiles.at(i)->setPhoto(photos.value(member.publicKey));
        }
        tiles.at(i)->setVisible(shown);
    }
    placeTiles();
    updateGeometry();
    setVisible(!offered.isEmpty());
    update();
}

void AirMentionList::moveChoice(int delta)
{
    if (offered.isEmpty()) {
        return;
    }
    const int count = offered.size();
    current = ((current + delta) % count + count) % count;
    update();
}

Air::MentionChoice AirMentionList::choice() const
{
    return current >= 0 && current < offered.size() ? offered.at(current) : Air::MentionChoice();
}

QSize AirMentionList::sizeHint() const
{
    return QSize(Size::listColumn, offered.size() * Size::rowDeskCompact + 2 * Space::s4);
}

bool AirMentionList::eventFilter(QObject* watched, QEvent* event)
{
    if (watched != field || !isVisible()) {
        return QWidget::eventFilter(watched, event);
    }
    if (event->type() == QEvent::FocusOut) {
        hide();
        return false;
    }
    if (event->type() != QEvent::KeyPress) {
        return false;
    }
    const auto* const key = static_cast<QKeyEvent*>(event);
    switch (key->key()) {
    case Qt::Key_Up:
        moveChoice(-1);
        return true;
    case Qt::Key_Down:
        moveChoice(1);
        return true;
    case Qt::Key_Enter:
    case Qt::Key_Return:
    case Qt::Key_Tab: {
        const Air::MentionChoice taken = choice();
        if (taken.handle.isEmpty()) {
            return false;
        }
        emit chosen(taken);
        return true;
    }
    case Qt::Key_Escape:
        hide();
        emit dismissed();
        return true;
    default:
        break;
    }
    return false;
}

QRect AirMentionList::rowRect(int row) const
{
    return QRect(0, Space::s4 + row * Size::rowDeskCompact, width(), Size::rowDeskCompact);
}

int AirMentionList::rowAt(const QPoint& pos) const
{
    for (int row = 0; row < offered.size(); ++row) {
        if (rowRect(row).contains(pos)) {
            return row;
        }
    }
    return -1;
}

void AirMentionList::placeTiles()
{
    for (int i = 0; i < tiles.size(); ++i) {
        const QRect row = rowRect(i);
        const QRect tile(Space::s12, row.top() + (row.height() - Size::tileCompact) / 2,
                         Size::tileCompact, Size::tileCompact);
        tiles.at(i)->setGeometry(visual(this, tile));
    }
}

void AirMentionList::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    placeTiles();
}

void AirMentionList::mouseMoveEvent(QMouseEvent* event)
{
    const int row = rowAt(event->pos());
    if (row >= 0 && row != current) {
        current = row;
        update();
    }
    QWidget::mouseMoveEvent(event);
}

void AirMentionList::mousePressEvent(QMouseEvent* event)
{
    const int row = rowAt(event->pos());
    if (event->button() != Qt::LeftButton || row < 0) {
        QWidget::mousePressEvent(event);
        return;
    }
    current = row;
    emit chosen(offered.at(row));
}

void AirMentionList::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    AirPaint::box(painter, QRectF(rect()), Radius::card, air().color(Color::Surface),
                  air().color(Color::Line));
    const int flags = startAlignment(this) | Qt::TextSingleLine;
    const QFont nameFont = air().font(TextRole::Body);
    const QFont handleFont = air().font(TextRole::Caption);
    for (int row = 0; row < offered.size(); ++row) {
        const QRect line = rowRect(row);
        if (row == current) {
            AirPaint::box(painter, QRectF(line.adjusted(Space::s4, 0, -Space::s4, 0)),
                          Radius::control, air().color(Color::Sunken), QColor());
        }
        const int textStart = Space::s12 + Size::tileCompact + Space::s12;
        const int room = std::max(0, width() - textStart - Space::s12);
        const QString handle = QStringLiteral("@") + offered.at(row).handle;
        // The handle keeps its room, up to half the row; the name takes the rest.
        const int handleWidth =
            std::min(room / 2, QFontMetrics(handleFont).horizontalAdvance(handle));
        const int nameRoom = std::max(0, room - handleWidth - Space::s8);
        const QString name = QFontMetrics(nameFont).elidedText(offered.at(row).member.name,
                                                               Qt::ElideRight, nameRoom);
        const int nameWidth = QFontMetrics(nameFont).horizontalAdvance(name);
        painter.setFont(nameFont);
        painter.setPen(air().color(Color::Ink));
        AirPaint::ownText(painter, visual(this, QRect(textStart, line.top(), nameWidth, line.height())),
                          flags, name);
        painter.setFont(handleFont);
        painter.setPen(air().color(Color::Ink3));
        AirPaint::ownText(painter,
                          visual(this, QRect(textStart + nameWidth + Space::s8, line.top(),
                                             handleWidth, line.height())),
                          flags,
                          QFontMetrics(handleFont).elidedText(handle, Qt::ElideRight, handleWidth));
    }
}

// ---- AirMemberPage ----
namespace {
QLabel* pageLabel(TextRole role, QWidget* parent)
{
    auto* const label = new QLabel(parent);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    label->setProperty("textRole", static_cast<int>(role));
    return label;
}
} // namespace

AirMemberPage::AirMemberPage(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("groupMemberPage"));
    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s12);

    auto* const top = new QHBoxLayout();
    top->setSpacing(Space::s12);
    tile = new AirTile(Size::field, this);
    top->addWidget(tile, 0, Qt::AlignTop);
    auto* const names = new QVBoxLayout();
    names->setSpacing(Space::s2);
    nameLabel = pageLabel(TextRole::Heading, this);
    nameLabel->setObjectName(QStringLiteral("groupMemberPageName"));
    statusLabel = pageLabel(TextRole::Caption, this);
    statusLabel->setObjectName(QStringLiteral("groupMemberPageStatus"));
    names->addWidget(nameLabel);
    names->addWidget(statusLabel);
    top->addLayout(names, 1);
    column->addLayout(top);

    linkTitle = pageLabel(TextRole::Label, this);
    linkText = pageLabel(TextRole::Body, this);
    linkText->setObjectName(QStringLiteral("groupMemberPageLink"));
    column->addWidget(linkTitle);
    column->addWidget(linkText);

    keptLabel = pageLabel(TextRole::Caption, this);
    keptLabel->setObjectName(QStringLiteral("groupMemberPageKeptLink"));
    column->addWidget(keptLabel);

    keyTitle = pageLabel(TextRole::Label, this);
    keyText = pageLabel(TextRole::Mono, this);
    keyText->setObjectName(QStringLiteral("groupMemberPageKey"));
    keyText->setTextInteractionFlags(Qt::TextSelectableByMouse);
    keyNote = pageLabel(TextRole::Caption, this);
    keyNote->setObjectName(QStringLiteral("groupMemberPageKeyNote"));
    copyKey = new AirButton(AirButton::Kind::Plain, this);
    copyKey->setObjectName(QStringLiteral("groupMemberPageCopyKey"));
    column->addWidget(keyTitle);
    column->addWidget(keyText);
    column->addWidget(keyNote);
    column->addWidget(copyKey, 0, Qt::AlignLeading);
    connect(copyKey, &AirButton::clicked, this, [this] { emit keyCopied(shown.publicKey); });

    itemsColumn = new QVBoxLayout();
    itemsColumn->setSpacing(Space::s6);
    column->addLayout(itemsColumn);

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirMemberPage::restyle);
    Translator::registerHandler(std::bind(&AirMemberPage::retranslate, this), this);
    restyle();
    retranslate();
}

AirMemberPage::~AirMemberPage()
{
    Translator::unregister(this);
}

void AirMemberPage::setMember(const Air::GroupMember& member, bool presenceKnown_, bool muted_,
                              Air::MemberLink link_, const QVector<Air::MemberItem>& items,
                              bool showsKey, bool keptLink)
{
    shown = member;
    presenceKnown = presenceKnown_;
    muted = muted_;
    link = link_;
    keyShown = showsKey;
    keptShown = keptLink;
    QVector<Air::MemberItem> next;
    for (const Air::MemberItem item : items) {
        // The page is what Key and link opens.
        if (item != Air::MemberItem::Details) {
            next.append(item);
        }
    }
    showItems(next);
    retranslate();
}

const Air::GroupMember& AirMemberPage::member() const
{
    return shown;
}

QVector<Air::MemberItem> AirMemberPage::items() const
{
    return offered;
}

void AirMemberPage::showItems(const QVector<Air::MemberItem>& next)
{
    if (next == offered && itemsColumn->count() == next.size()) {
        return;
    }
    offered = next;
    while (QLayoutItem* const item = itemsColumn->takeAt(0)) {
        delete item->widget();
        delete item;
    }
    for (const Air::MemberItem item : offered) {
        Air::MemberAction action = Air::MemberAction::Remove;
        const bool removes = Air::memberItemAction(item, &action) && action == Air::MemberAction::Remove;
        auto* const button =
            new AirButton(removes ? AirButton::Kind::Danger : AirButton::Kind::Plain, this);
        button->setObjectName(QStringLiteral("groupMemberPageItem"));
        button->setProperty("memberItem", static_cast<int>(item));
        button->setText(AirStrings::memberItemText(item));
        connect(button, &AirButton::clicked, this, [this, item] { emit itemChosen(item); });
        itemsColumn->addWidget(button, 0, Qt::AlignLeading);
    }
}

void AirMemberPage::retranslate()
{
    tile->setPerson(shown.name, Air::toneIndex(shown.toneKey()));
    nameLabel->setText(shown.name);
    statusLabel->setText(AirStrings::groupMemberPageStatusText(shown, presenceKnown, muted));
    // Link only while this computer reaches them now.
    const bool reached = presenceKnown && shown.online && link != Air::MemberLink::None;
    linkTitle->setText(AirStrings::text(Text::DossierLinkTitle));
    linkText->setText(AirStrings::text(link == Air::MemberLink::Direct ? Text::DossierLinkDirect
                                                                        : Text::DossierLinkRelay));
    linkTitle->setVisible(reached);
    linkText->setVisible(reached);
    // KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): a link kept before the
    // proof waits for its contact: the page says so, naming nobody.
    keptLabel->setText(AirStrings::text(Text::GroupMemberKeptLink));
    keptLabel->setVisible(keptShown);
    // KHANDAQ (GRP-02, rule 5): a contact's page has Open the conversation and Copy ID in its
    // place.
    const bool keyed = keyShown && !shown.publicKey.isEmpty();
    keyTitle->setText(AirStrings::text(Text::GroupMemberKeyTitle));
    keyText->setText(keyed ? Air::keyLines(shown.publicKey) : QString());
    keyText->setAccessibleName(AirStrings::text(Text::GroupMemberKeyTitle));
    keyText->setAccessibleDescription(
        keyed ? Air::keyGroups(shown.publicKey).join(QLatin1Char(' ')) : QString());
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): without "Use Add to contacts."
    // while the page offers no Add to contacts.
    keyNote->setText(AirStrings::text(offered.contains(Air::MemberItem::Add)
                                          ? Text::GroupMemberKeyNote
                                          : Text::GroupMemberKeyNoteAlone));
    copyKey->setText(AirStrings::text(Text::DossierCopyKey));
    for (QWidget* const part : {static_cast<QWidget*>(keyTitle), static_cast<QWidget*>(keyText),
                                static_cast<QWidget*>(keyNote), static_cast<QWidget*>(copyKey)}) {
        part->setVisible(keyed);
    }
    for (int index = 0; index < itemsColumn->count(); ++index) {
        if (auto* const button = qobject_cast<AirButton*>(itemsColumn->itemAt(index)->widget())) {
            button->setText(AirStrings::memberItemText(
                static_cast<Air::MemberItem>(button->property("memberItem").toInt())));
        }
    }
    const Qt::Alignment start =
        QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    for (QLabel* const label : findChildren<QLabel*>()) {
        label->setAlignment(start);
    }
}

void AirMemberPage::restyle()
{
    for (QLabel* const label : findChildren<QLabel*>()) {
        const QVariant role = label->property("textRole");
        if (!role.isValid()) {
            continue;
        }
        const auto textRole = static_cast<TextRole>(role.toInt());
        label->setFont(air().font(textRole));
        const Color color = textRole == TextRole::Heading || textRole == TextRole::Mono
                                ? Color::Ink
                                : textRole == TextRole::Label ? Color::Ink3 : Color::Ink2;
        AirPaint::textColor(label, air().color(color));
    }
    update();
}

