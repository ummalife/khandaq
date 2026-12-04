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

#include "airpinnedbar.h"

#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QHBoxLayout>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>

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

/** The words of a preview in one line: breaks become spaces. */
QString oneLine(const QString& words)
{
    QString line = words;
    line.replace(QLatin1Char('\n'), QLatin1Char(' '));
    return line.simplified();
}

/** A rect given from the start of widget: mirrored in a right-to-left interface. */
QRect fromStart(const QWidget* widget, const QRect& rect)
{
    if (!widget->isRightToLeft()) {
        return rect;
    }
    return QRect(widget->width() - rect.x() - rect.width(), rect.y(), rect.width(), rect.height());
}
} // namespace

AirPinnedBar::AirPinnedBar(QWidget* parent)
    : QAbstractButton(parent)
{
    setObjectName(QStringLiteral("pinnedBar"));
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::StrongFocus);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    unpin = new AirIconButton(QStringLiteral("x"), this);
    unpin->setFixedSize(Size::controlSmall, Size::controlSmall);
    connect(unpin, &QAbstractButton::clicked, this, &AirPinnedBar::unpinRequested);
    AirPaint::followTheme(this);
    retranslate();
    Translator::registerHandler(std::bind(&AirPinnedBar::retranslate, this), this);
}

AirPinnedBar::~AirPinnedBar()
{
    Translator::unregister(this);
}

void AirPinnedBar::setPreview(const QString& words)
{
    shown = oneLine(words);
    setAccessibleDescription(shown);
    update();
}

QString AirPinnedBar::preview() const
{
    return shown;
}

void AirPinnedBar::setNumbers(int number, int count)
{
    if (number == shownNumber && count == pinCount) {
        return;
    }
    shownNumber = number;
    pinCount = count;
    retranslate();
}

QSize AirPinnedBar::sizeHint() const
{
    return QSize(Size::listColumn, Space::s8 + air().lineHeight(TextRole::Label)
                                       + air().lineHeight(TextRole::Caption) + Space::s8);
}

void AirPinnedBar::retranslate()
{
    setText(AirStrings::pinnedTitle(shownNumber, pinCount));
    setAccessibleName(text());
    unpin->setToolTip(AirStrings::text(Text::MessageUnpin));
    unpin->setAccessibleName(unpin->toolTip());
    update();
}

void AirPinnedBar::resizeEvent(QResizeEvent* event)
{
    QAbstractButton::resizeEvent(event);
    unpin->setGeometry(fromStart(this, QRect(width() - Space::s12 - Size::controlSmall,
                                             (height() - Size::controlSmall) / 2,
                                             Size::controlSmall, Size::controlSmall)));
}

void AirPinnedBar::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.fillRect(rect(), air().color(hovered ? Color::Sunken : Color::Surface));
    painter.fillRect(QRect(0, height() - 1, width(), 1), air().color(Color::Line));

    // KHANDAQ (UX-1, 02.12.2026): the pin at the padding of the start edge, with no stripe before
    // it, as iOS draws the pinned message (design/DESIGN.md: no coloured stripes on the start edge).
    const int iconStart = Space::s16;
    const QRect icon = fromStart(this, QRect(iconStart, (height() - Size::iconSmall) / 2,
                                             Size::iconSmall, Size::iconSmall));
    painter.drawPixmap(icon.topLeft(), air().icon(QStringLiteral("pin"), air().color(Color::Ink2),
                                                  Size::iconSmall, devicePixelRatioF()));
    const int textStart = iconStart + Size::iconSmall + Space::s10;
    const int textEnd = width() - Space::s12 - Size::controlSmall - Space::s8;
    const int labelHeight = air().lineHeight(TextRole::Label);
    const int lineTop = (height() - labelHeight - air().lineHeight(TextRole::Caption)) / 2;
    const QRect title =
        fromStart(this, QRect(textStart, lineTop, textEnd - textStart, labelHeight));
    painter.setFont(air().font(TextRole::Label));
    painter.setPen(air().color(Color::Ink));
    painter.drawText(title, Qt::AlignVCenter | Qt::AlignLeading,
                     painter.fontMetrics().elidedText(text(), Qt::ElideRight, title.width()));
    const QRect words = fromStart(this, QRect(textStart, lineTop + labelHeight, textEnd - textStart,
                                              air().lineHeight(TextRole::Caption)));
    painter.setFont(air().font(TextRole::Caption));
    painter.setPen(air().color(Color::Ink2));
    AirPaint::ownText(painter, words, Qt::AlignVCenter,
                      painter.fontMetrics().elidedText(shown, Qt::ElideRight, words.width()));
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()).adjusted(2, 2, -2, -2), Radius::small);
    }
}

void AirPinnedBar::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirPinnedBar::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

AirSelectionGutter::AirSelectionGutter(const ChatSelection& selection_, QWidget* parent)
    : QWidget(parent)
    , selection{selection_}
{
    setObjectName(QStringLiteral("selectionGutter"));
    setFixedWidth(Space::s12 + Size::mark + Space::s10);
    setCursor(Qt::PointingHandCursor);
    connect(&selection, &ChatSelection::changed, this, QOverload<>::of(&QWidget::update));
    AirPaint::followTheme(this);
}

void AirSelectionGutter::setEntries(const QVector<Shown>& shownEntries)
{
    entries = shownEntries;
    update();
}

QSize AirSelectionGutter::sizeHint() const
{
    return QSize(width(), Size::control);
}

QRect AirSelectionGutter::markOf(const Shown& entry) const
{
    // At the top of a tall message, in the middle of a short one, as Telegram puts its marks.
    const int middle = (entry.top + entry.bottom) / 2;
    const int top = entry.bottom - entry.top > 3 * Size::mark ? entry.top + Space::s8
                                                              : middle - Size::mark / 2;
    return fromStart(this, QRect(Space::s12, top, Size::mark, Size::mark));
}

void AirSelectionGutter::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    for (const Shown& entry : entries) {
        const QRectF mark(markOf(entry));
        if (selection.contains(entry.idx)) {
            AirPaint::box(painter, mark, Radius::small, air().color(Color::Ink), QColor());
            const int icon = Size::iconSmall;
            painter.drawPixmap(QPointF(mark.center().x() - icon / 2.0, mark.center().y() - icon / 2.0),
                               air().icon(QStringLiteral("check"), air().color(Color::OnInk), icon,
                                          devicePixelRatioF()));
        } else {
            AirPaint::box(painter, mark, Radius::small, air().color(Color::Surface),
                          air().color(Color::LineStrong));
        }
    }
}

void AirSelectionGutter::mousePressEvent(QMouseEvent* event)
{
    for (const Shown& entry : entries) {
        if (event->pos().y() >= entry.top && event->pos().y() <= entry.bottom) {
            emit toggled(entry.idx);
            return;
        }
    }
    QWidget::mousePressEvent(event);
}

AirSelectionBar::AirSelectionBar(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("selectionBar"));
    auto* const line = new QHBoxLayout(this);
    line->setContentsMargins(Space::s16, Space::s10, Space::s16, Space::s10);
    line->setSpacing(Space::s8);
    countLabel = new QLabel(this);
    countLabel->setFont(air().font(TextRole::Label));
    line->addWidget(countLabel, 1);
    forwardButton = new AirButton(AirButton::Kind::Plain, this);
    deleteButton = new AirButton(AirButton::Kind::Danger, this);
    copyButton = new AirButton(AirButton::Kind::Plain, this);
    cancelButton = new AirButton(AirButton::Kind::Quiet, this);
    for (AirButton* button : {forwardButton, deleteButton, copyButton, cancelButton}) {
        line->addWidget(button);
    }
    connect(forwardButton, &QAbstractButton::clicked, this, &AirSelectionBar::forwardRequested);
    connect(deleteButton, &QAbstractButton::clicked, this, &AirSelectionBar::deleteRequested);
    connect(copyButton, &QAbstractButton::clicked, this, &AirSelectionBar::copyRequested);
    connect(cancelButton, &QAbstractButton::clicked, this, &AirSelectionBar::cancelRequested);
    connect(&AirStyle::instance(), &AirStyle::changed, this, [this] {
        AirPaint::textColor(countLabel, air().color(Color::Ink));
        update();
    });
    AirPaint::textColor(countLabel, air().color(Color::Ink));
    retranslate();
    Translator::registerHandler(std::bind(&AirSelectionBar::retranslate, this), this);
}

AirSelectionBar::~AirSelectionBar()
{
    Translator::unregister(this);
}

void AirSelectionBar::setChoice(int chosen, const ChatSelection::Offer& offer)
{
    count = chosen;
    forwardButton->setEnabled(offer.forward);
    deleteButton->setEnabled(offer.remove);
    copyButton->setEnabled(offer.copy);
    retranslate();
}

void AirSelectionBar::retranslate()
{
    countLabel->setText(AirStrings::text(Text::SelectionCount, count));
    forwardButton->setText(AirStrings::text(Text::MessageForward));
    deleteButton->setText(AirStrings::text(Text::MessageDelete));
    copyButton->setText(AirStrings::text(Text::SelectionCopy));
    cancelButton->setText(AirStrings::text(Text::Cancel));
}

void AirSelectionBar::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), air().color(Color::Surface));
    painter.fillRect(QRect(0, 0, width(), 1), air().color(Color::Line));
}
