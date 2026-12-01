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

#include "airownname.h"

#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QAccessible>
#include <QDebug>
#include <QHBoxLayout>
#include <QLabel>
#include <QPainter>

#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
/** How long the typing stops before the error of a name shows. */
const int checkWaitMs = 400;

const AirStyle& air()
{
    return AirStyle::instance();
}
} // namespace

// ---- AirNameCheck ----

AirNameCheck::AirNameCheck(TextOf textOf_, Show show_, QObject* parent)
    : QObject(parent)
    , textOf(std::move(textOf_))
    , show(std::move(show_))
{
    wait.setSingleShot(true);
    wait.setInterval(checkWaitMs);
    connect(&wait, &QTimer::timeout, this, [this] { now(); });
}

void AirNameCheck::typed()
{
    const Names::Verdict verdict = Names::validateOwnName(textOf());
    if (verdict.valid) {
        wait.stop();
        show(verdict);
        return;
    }
    wait.start();
}

Names::Verdict AirNameCheck::now()
{
    wait.stop();
    const Names::Verdict verdict = Names::validateOwnName(textOf());
    show(verdict);
    return verdict;
}

void AirNameCheck::stop()
{
    wait.stop();
}

// ---- AirNameBand ----

AirNameBand::AirNameBand(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("airNameBand"));
    glyph = new QLabel(this);
    glyph->setFixedSize(Size::icon, Size::icon);
    title = new QLabel(this);
    title->setTextFormat(Qt::PlainText);
    title->setWordWrap(true);
    fixButton = new AirButton(AirButton::Kind::Ink, this);
    fixButton->setObjectName(QStringLiteral("nameBandFix"));
    hideButton = new AirIconButton(QStringLiteral("x"), this);
    hideButton->setObjectName(QStringLiteral("nameBandHide"));

    auto* const layout = new QHBoxLayout(this);
    layout->setContentsMargins(Space::s16, Space::s8, Space::s8, Space::s8);
    layout->setSpacing(Space::s8);
    layout->addWidget(glyph, 0, Qt::AlignVCenter);
    layout->addWidget(title, 1, Qt::AlignVCenter);
    layout->addWidget(fixButton, 0, Qt::AlignVCenter);
    layout->addWidget(hideButton, 0, Qt::AlignVCenter);

    connect(fixButton, &AirButton::clicked, this, &AirNameBand::fixRequested);
    connect(hideButton, &AirIconButton::clicked, this, [this] {
        dismissed = true;
        qDebug() << "Name band: hidden until the next start";
        follow();
    });
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirNameBand::restyle);
    Translator::registerHandler(std::bind(&AirNameBand::retranslate, this), this);
    restyle();
    retranslate();
    hide();
}

AirNameBand::~AirNameBand()
{
    Translator::unregister(this);
}

void AirNameBand::setBroken(bool broken_)
{
    broken = broken_;
    follow();
}

bool AirNameBand::isBroken() const
{
    return broken;
}

void AirNameBand::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), air().color(Color::Sunken));
    painter.fillRect(QRect(0, height() - 1, width(), 1), air().color(Color::Line));
}

void AirNameBand::follow()
{
    const bool wanted = broken && !dismissed;
    if (wanted == !isHidden()) {
        return;
    }
    setVisible(wanted);
    if (wanted) {
        qDebug() << "Name band: shown";
        // Said once, as it comes, as the band of a new version.
        QAccessibleEvent alert(this, QAccessible::Alert);
        QAccessible::updateAccessibility(&alert);
    }
}

void AirNameBand::restyle()
{
    glyph->setPixmap(air().icon(QStringLiteral("alert"), air().color(Color::Danger), Size::icon,
                                devicePixelRatioF()));
    title->setFont(air().font(TextRole::Label));
    AirPaint::textColor(title, air().color(Color::Ink));
    update();
}

void AirNameBand::retranslate()
{
    title->setText(AirStrings::text(Text::NameBandTitle));
    fixButton->setText(AirStrings::text(Text::NameBandFix));
    hideButton->setToolTip(AirStrings::text(Text::UpdateHide));
    hideButton->setAccessibleName(AirStrings::text(Text::UpdateHide));
    setAccessibleName(title->text());
}
