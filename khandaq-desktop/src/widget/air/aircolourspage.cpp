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

#include "aircolourspage.h"

#include "src/persistence/settings.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtextpreview.h"
#include "src/widget/air/airwidgets.h"

#include <QBoxLayout>
#include <QColorDialog>
#include <QEvent>
#include <QFontMetrics>
#include <QLabel>
#include <QPainter>
#include <QResizeEvent>
#include <QScrollArea>
#include <QStyle>

#include <algorithm>
#include <initializer_list>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Derive = Air::Derive;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {

AirStyle& air()
{
    return AirStyle::instance();
}

/** Round a chip: the ring of the chosen one (2) and the 2 between it and the chip, as round a theme card. */
constexpr int ringRoom = 4;

const char roleProperty[] = "airRole";
const char colorProperty[] = "airColor";

QLabel* styledLabel(TextRole role, Color color, QWidget* parent)
{
    auto* const made = new QLabel(parent);
    made->setTextFormat(Qt::PlainText);
    made->setWordWrap(true);
    made->setProperty(roleProperty, static_cast<int>(role));
    made->setProperty(colorProperty, static_cast<int>(color));
    made->setFont(air().font(role));
    AirPaint::textColor(made, air().color(color));
    return made;
}

QString hexOf(QRgb colour)
{
    return QStringLiteral("#%1").arg(colour & 0xffffffu, 6, 16, QLatin1Char('0'));
}

Text groupWords(Derive::Seed seed)
{
    switch (seed) {
    case Derive::Seed::Accent:
        return Text::ColoursAccent;
    case Derive::Seed::BubbleOwn:
        return Text::ColoursOwn;
    case Derive::Seed::BubbleOther:
        return Text::ColoursOther;
    case Derive::Seed::Ground:
        break;
    }
    return Text::ColoursGround;
}

/** The colour of the base theme for a seed: what "Theme's" is on a side. */
Color roleOf(Derive::Seed seed)
{
    switch (seed) {
    case Derive::Seed::Accent:
        return Color::Accent;
    case Derive::Seed::BubbleOwn:
        return Color::BubbleOwn;
    case Derive::Seed::BubbleOther:
        return Color::BubbleOther;
    case Derive::Seed::Ground:
        break;
    }
    return Color::ChatGround;
}

/** The words of a warning: a meaning by the colour it stands against (design/DESIGN.md, the words of part 3). */
Text warningWords(const Derive::Warning& warning)
{
    const auto against = [&warning](std::initializer_list<Color> colours) {
        return warning.hasAgainst
               && std::find(colours.begin(), colours.end(), warning.against) != colours.end();
    };
    switch (warning.code) {
    case Derive::Code::Unreadable:
        return Text::ColoursUnreadable;
    case Derive::Code::HardToRead:
        return Text::ColoursHardToRead;
    case Derive::Code::Blends:
        return Text::ColoursBlends;
    case Derive::Code::Sides:
        return Text::ColoursSides;
    case Derive::Code::Meaning:
    case Derive::Code::AccentMeaning: {
        const bool fill = warning.code == Derive::Code::Meaning;
        if (against({Color::PrivateSoft, Color::Private})) {
            return fill ? Text::ColoursLikePrivate : Text::ColoursLikePrivateColour;
        }
        if (against({Color::TransitTray, Color::Transit})) {
            return fill ? Text::ColoursLikeOnItsWay : Text::ColoursLikeTransit;
        }
        if (against({Color::DangerSoft, Color::Danger})) {
            return fill ? Text::ColoursLikeFailed : Text::ColoursLikeError;
        }
        return against({Color::Focus}) ? Text::ColoursLikeFocus : Text::ColoursLikeOnline;
    }
    case Derive::Code::Marks:
        break;
    }
    return Text::ColoursMarks;
}

/** The bar of Apply and Cancel, on the raised ground, as the bar of a theme previewed. */
class ColoursBar : public QWidget
{
public:
    explicit ColoursBar(QWidget* parent)
        : QWidget(parent)
    {
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.fillRect(rect(), air().color(Color::Raised));
        painter.fillRect(QRect(0, 0, width(), static_cast<int>(AirTokens::Stroke::hairline)),
                         air().color(Color::Line));
    }
};

const Derive::Seed groupSeeds[] = {Derive::Seed::Accent, Derive::Seed::BubbleOwn,
                                   Derive::Seed::BubbleOther, Derive::Seed::Ground};

} // namespace

// ---- AirColourChip ----

AirColourChip::AirColourChip(Kind kind_, QWidget* parent)
    : QAbstractButton(parent)
    , kind{kind_}
{
    setCheckable(true);
    setFocusPolicy(Qt::StrongFocus);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    AirPaint::followTheme(this);
}

void AirColourChip::setColour(QRgb colour_)
{
    if (shown != colour_) {
        shown = colour_;
        update();
    }
}

QRgb AirColourChip::colour() const
{
    return shown;
}

void AirColourChip::setMarked(bool marked)
{
    if (marked != isChecked()) {
        setChecked(marked);
        update();
    }
}

bool AirColourChip::isMarked() const
{
    return isChecked();
}

void AirColourChip::nextCheckState() {}

QSize AirColourChip::sizeHint() const
{
    const int outer = Size::chip + 2 * ringRoom;
    if (kind == Kind::Swatch) {
        return QSize(outer, outer);
    }
    const QFont font = air().font(TextRole::Label);
    const int words = QFontMetrics(font).horizontalAdvance(text());
    return QSize(2 * ringRoom + Space::s12 + Size::iconSmall + Space::s8 + words + Space::s12, outer);
}

QSize AirColourChip::minimumSizeHint() const
{
    return sizeHint();
}

void AirColourChip::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRectF outer(rect());
    const QRectF chip = outer.adjusted(ringRoom, ringRoom, -ringRoom, -ringRoom);
    const qreal round = chip.height() / 2.0;
    if (kind == Kind::Swatch) {
        AirPaint::box(painter, chip, round, QColor::fromRgba(shown), air().color(Color::LineStrong));
    } else {
        AirPaint::box(painter, chip, round, air().color(Color::Surface),
                      air().color(Color::LineStrong));
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const qreal dot = Size::iconSmall;
        const qreal dotX = rtl ? chip.right() - Space::s12 - dot : chip.left() + Space::s12;
        const QRectF dotBox(dotX, chip.center().y() - dot / 2.0, dot, dot);
        if (shown != 0) {
            AirPaint::box(painter, dotBox, dot / 2.0, QColor::fromRgba(shown),
                          air().color(Color::LineStrong));
        } else {
            painter.drawPixmap(dotBox.topLeft(),
                               air().icon(QStringLiteral("plus"), air().color(Color::Ink2),
                                          Size::iconSmall, devicePixelRatioF()));
        }
        painter.setFont(air().font(TextRole::Label));
        painter.setPen(air().color(Color::Ink));
        const QRectF words =
            rtl ? QRectF(chip.left() + Space::s12, chip.top(),
                         dotBox.left() - Space::s8 - chip.left() - Space::s12, chip.height())
                : QRectF(dotBox.right() + Space::s8, chip.top(),
                         chip.right() - Space::s12 - dotBox.right() - Space::s8, chip.height());
        const int flags = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        painter.drawText(words, flags, text());
    }
    const qreal ring = outer.height() / 2.0;
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, outer, ring);
    } else if (isMarked()) {
        AirPaint::focusRing(painter, outer, ring, air().color(Color::Ink));
    }
}

// ---- AirColourGroup ----

AirColourGroup::AirColourGroup(Derive::Seed seed_, QWidget* parent, bool offersThemes)
    : QWidget(parent)
    , groupSeed{seed_}
    , swatches{Derive::swatchesOf(seed_)}
{
    const QString name = QLatin1String(AirTokens::Derive::seedNames[static_cast<int>(seed_)]);
    setObjectName(QStringLiteral("coloursGroup_") + name);
    QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
    themes = new AirColourChip(AirColourChip::Kind::Pill, this);
    themes->setObjectName(QStringLiteral("coloursThemes_") + name);
    connect(themes, &QAbstractButton::clicked, this, &AirColourGroup::themesPicked);
    if (offersThemes) {
        chips.append(themes);
    } else {
        themes->hide();
    }
    for (int index = 0; index < swatches.size(); ++index) {
        auto* const swatch = new AirColourChip(AirColourChip::Kind::Swatch, this);
        swatch->setObjectName(QStringLiteral("coloursSwatch_%1_%2").arg(name).arg(index));
        connect(swatch, &QAbstractButton::clicked, this, [this, index] { emit swatchPicked(index); });
        chips.append(swatch);
        swatchChips.push_back(swatch);
    }
    other = new AirColourChip(AirColourChip::Kind::Pill, this);
    other->setObjectName(QStringLiteral("coloursOther_") + name);
    connect(other, &QAbstractButton::clicked, this, &AirColourGroup::otherPicked);
    chips.append(other);
    for (int index = 1; index < chips.size(); ++index) {
        setTabOrder(chips.at(index - 1), chips.at(index));
    }
    retranslate();
}

Derive::Seed AirColourGroup::seed() const
{
    return groupSeed;
}

AirColourChip* AirColourGroup::themesChip() const
{
    return themes;
}

AirColourChip* AirColourGroup::swatchChip(int index) const
{
    return index >= 0 && index < swatches.size() ? swatchChips[static_cast<size_t>(index)] : nullptr;
}

AirColourChip* AirColourGroup::otherChip() const
{
    return other;
}

int AirColourGroup::swatchCount() const
{
    return swatches.size();
}

void AirColourGroup::showSide(bool dark, QRgb themesColour, QRgb chosen)
{
    themes->setColour(themesColour);
    themes->setMarked(chosen == 0);
    bool onSwatch = false;
    for (size_t index = 0; index < swatchChips.size(); ++index) {
        const AirTokens::Derive::Swatch& swatch = swatches.at(static_cast<int>(index));
        const QRgb colour = dark ? swatch.dark : swatch.light;
        AirColourChip* const chip = swatchChips[index];
        chip->setColour(colour);
        chip->setMarked(chosen != 0 && colour == chosen && !onSwatch);
        onSwatch = onSwatch || chip->isMarked();
        // A swatch is said by its colour on the side edited.
        chip->setAccessibleName(hexOf(colour));
    }
    other->setColour(chosen != 0 && !onSwatch ? chosen : 0);
    other->setMarked(chosen != 0 && !onSwatch);
}

void AirColourGroup::showBothSides(bool dark, QRgb light, QRgb darkColour)
{
    const QRgb shown = dark ? darkColour : light;
    themes->setMarked(false);
    bool onSwatch = false;
    for (size_t index = 0; index < swatchChips.size(); ++index) {
        const AirTokens::Derive::Swatch& swatch = swatches.at(static_cast<int>(index));
        AirColourChip* const chip = swatchChips[index];
        chip->setColour(dark ? swatch.dark : swatch.light);
        // The ring only where both sides are this swatch's: a colour of one side alone is Other colour's.
        const bool both = (swatch.light & 0xffffffu) == (light & 0xffffffu)
                          && (swatch.dark & 0xffffffu) == (darkColour & 0xffffffu);
        chip->setMarked(both && !onSwatch);
        onSwatch = onSwatch || chip->isMarked();
        chip->setAccessibleName(hexOf(chip->colour()));
    }
    other->setColour(onSwatch ? 0 : shown);
    other->setMarked(!onSwatch);
}

void AirColourGroup::retranslate()
{
    themesChip()->setText(AirStrings::text(Text::ColoursThemes));
    otherChip()->setText(AirStrings::text(Text::ColoursOtherColour));
    const QString group = AirStrings::text(groupWords(groupSeed));
    for (AirColourChip* const chip : chips) {
        chip->setAccessibleDescription(group);
        chip->updateGeometry();
    }
    themesChip()->setAccessibleName(themesChip()->text());
    otherChip()->setAccessibleName(otherChip()->text());
    updateGeometry();
    place(width(), true);
}

int AirColourGroup::place(int width_, bool lay) const
{
    // The chips touch: the room of their rings keeps them 8 apart both ways.
    const bool rtl = layoutDirection() == Qt::RightToLeft;
    int x = 0;
    int y = 0;
    int line = 0;
    for (AirColourChip* const chip : chips) {
        const QSize size = chip->sizeHint();
        if (x > 0 && x + size.width() > width_) {
            x = 0;
            y += line;
            line = 0;
        }
        if (lay) {
            chip->setGeometry(rtl ? width_ - x - size.width() : x, y, size.width(), size.height());
        }
        x += size.width();
        line = std::max(line, size.height());
    }
    return y + line;
}

bool AirColourGroup::hasHeightForWidth() const
{
    return true;
}

int AirColourGroup::heightForWidth(int width_) const
{
    return place(width_, false);
}

QSize AirColourGroup::sizeHint() const
{
    int width_ = 0;
    for (const AirColourChip* const chip : chips) {
        width_ += chip->sizeHint().width();
    }
    return QSize(width_, place(width_, false));
}

QSize AirColourGroup::minimumSizeHint() const
{
    // One line: the height the group takes at a width is heightForWidth's, as the theme cards do; a minimum
    // of every chip stacked would make the page taller than what it shows.
    const int widest = std::max(themesChip()->sizeHint().width(), otherChip()->sizeHint().width());
    return QSize(widest, themesChip()->sizeHint().height());
}

void AirColourGroup::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    place(width(), true);
}

void AirColourGroup::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange || event->type() == QEvent::FontChange) {
        place(width(), true);
    }
    QWidget::changeEvent(event);
}

// ---- AirColoursPage ----

AirColoursPage::AirColoursPage(Settings& settings_, QWidget* parent)
    : QWidget(parent)
    , settings{settings_}
{
    setObjectName(QStringLiteral("settingsPane_colours"));
    pickColour = [](const QColor& initial, QWidget* over) {
        return QColorDialog::getColor(initial, over, AirStrings::text(Text::ColoursOtherColour));
    };
    build();
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirColoursPage::restyle);
    restyle();
    retranslate();
    open();
}

AirColoursPage::~AirColoursPage() = default;

void AirColoursPage::build()
{
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);
    scroller = new QScrollArea(this);
    scroller->setObjectName(QStringLiteral("coloursScroller"));
    scroller->setFrameShape(QFrame::NoFrame);
    scroller->setWidgetResizable(true);
    scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroller->setFocusPolicy(Qt::NoFocus);
    auto* const content = new QWidget(scroller);
    column = new QVBoxLayout(content);
    column->setSpacing(Space::s24);
    scroller->setWidget(content);
    outer->addWidget(scroller, 1);

    // The rows keep to the measure of text, as the sections of Settings do.
    auto* const holder = new QWidget(content);
    holder->setMaximumWidth(Size::textMeasure);
    auto* const rows = new QVBoxLayout(holder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(Space::s24);
    auto* const measure = new QHBoxLayout();
    measure->setContentsMargins(0, 0, 0, 0);
    measure->addWidget(holder, 1);
    measure->addStretch(0);
    column->addLayout(measure);
    column->addStretch(1);

    back = new AirButton(AirButton::Kind::Plain, holder);
    back->setObjectName(QStringLiteral("coloursBack"));
    connect(back, &AirButton::clicked, this, &AirColoursPage::backRequested);
    title = styledLabel(TextRole::Heading, Color::Ink, holder);
    auto* const top = new QVBoxLayout();
    top->setSpacing(Space::s12);
    top->addWidget(back, 0, Qt::AlignLeading);
    top->addWidget(title);
    rows->addLayout(top);

    // The preview, in the colours chosen on the side edited, and the warnings under it.
    auto* const shown = new QVBoxLayout();
    shown->setSpacing(Space::s12);
    preview = new AirTextPreview(settings, holder);
    preview->setObjectName(QStringLiteral("coloursPreview"));
    shown->addWidget(preview);
    warnings = new AirColourWarnings(holder);
    warnings->setObjectName(QStringLiteral("coloursWarnings"));
    warnings->choose = [this](bool darkSide_, Derive::Seed seed, QRgb colour) { choose(seed, darkSide_, colour); };
    warnings->changed = [this] { derive(); };
    shown->addWidget(warnings);
    rows->addLayout(shown);

    sides = new AirSegment(holder);
    sides->setObjectName(QStringLiteral("coloursSides"));
    sides->setChoices(2, [this](int index) { editDark(index == 1); });
    rows->addWidget(sides, 0, Qt::AlignLeading);

    for (const Derive::Seed seed : groupSeeds) {
        auto* const box = new QVBoxLayout();
        box->setSpacing(Space::s8);
        QLabel* const name = styledLabel(TextRole::Label, Color::Ink3, holder);
        auto* const group = new AirColourGroup(seed, holder);
        box->addWidget(name);
        box->addWidget(group);
        rows->addLayout(box);
        groupTitles.append(name);
        groups.append(group);
        connect(group, &AirColourGroup::themesPicked, this, [this, seed] { pickThemes(seed); });
        connect(group, &AirColourGroup::swatchPicked, this,
                [this, seed](int index) { pickSwatch(seed, index); });
        connect(group, &AirColourGroup::otherPicked, this, [this, seed] { pickOther(seed); });
    }

    resetButton = new AirButton(AirButton::Kind::Plain, holder);
    resetButton->setObjectName(QStringLiteral("coloursReset"));
    connect(resetButton, &AirButton::clicked, this, &AirColoursPage::reset);
    rows->addWidget(resetButton, 0, Qt::AlignLeading);

    // The bar of part 2 under the scroll, so it covers nothing: Cancel at the start, Apply at the end.
    bar = new ColoursBar(this);
    bar->setObjectName(QStringLiteral("coloursBar"));
    auto* const line = new QHBoxLayout(bar);
    line->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s12);
    line->setSpacing(Space::s8);
    cancelButton = new AirButton(AirButton::Kind::Plain, bar);
    cancelButton->setObjectName(QStringLiteral("coloursCancel"));
    applyButton = new AirButton(AirButton::Kind::Ink, bar);
    applyButton->setObjectName(QStringLiteral("coloursApply"));
    waits = styledLabel(TextRole::Caption, Color::Ink2, bar);
    waits->setObjectName(QStringLiteral("coloursWaits"));
    waits->setWordWrap(false);
    line->addWidget(cancelButton);
    line->addStretch(1);
    line->addWidget(waits);
    line->addWidget(applyButton);
    connect(cancelButton, &AirButton::clicked, this, &AirColoursPage::cancel);
    connect(applyButton, &AirButton::clicked, this, &AirColoursPage::apply);
    outer->addWidget(bar);
    bar->hide();
}

void AirColoursPage::open()
{
    // The base is the theme in force: its authored theme, or the base of the colours while they are the theme.
    baseTheme = AirStyle::themeOf(settings.getAppearanceBase());
    const AppearanceDocument::Colours stored = settings.getAppearanceColours();
    const bool ours = AirStyle::themeOf(stored.base) == baseTheme;
    startLight = ours ? Derive::coloursOf(stored.light) : Derive::Colours();
    startDark = ours ? Derive::coloursOf(stored.dark) : Derive::Colours();
    nowLight = startLight;
    nowDark = startDark;
    warnings->clearKept();
    // The side in force, black editing the dark seeds.
    dark = AirStyle::instance().isDark();
    derive();
}

void AirColoursPage::cancel()
{
    nowLight = startLight;
    nowDark = startDark;
    warnings->clearKept();
    derive();
}

void AirColoursPage::apply()
{
    if (!hasChanges() || applyWaits()) {
        return;
    }
    AppearanceDocument::Colours colours;
    colours.base = QLatin1String(AirTokens::themeIds[static_cast<int>(baseTheme)]);
    colours.light = Derive::seedsOf(nowLight);
    colours.dark = Derive::seedsOf(nowDark);
    startLight = nowLight;
    startDark = nowDark;
    // AirStyle follows the profile's palette under the cross-fade, as a theme applied.
    settings.applyAppearanceColours(colours);
    showState();
}

bool AirColoursPage::hasChanges() const
{
    return nowLight != startLight || nowDark != startDark;
}

bool AirColoursPage::applyWaits() const
{
    for (const Derive::Custom* const side : {&light, &night}) {
        for (const Derive::Warning& warning : side->warnings) {
            if (warning.code == Derive::Code::Unreadable) {
                return true;
            }
        }
    }
    return false;
}

AirTokens::Theme AirColoursPage::base() const
{
    return baseTheme;
}

Derive::Colours AirColoursPage::chosen(bool darkSide_) const
{
    return darkSide_ ? nowDark : nowLight;
}

bool AirColoursPage::editsDark() const
{
    return dark;
}

void AirColoursPage::editDark(bool dark_)
{
    dark = dark_;
    showState();
}

const Derive::Palette& AirColoursPage::previewPalette() const
{
    return dark ? night.palette : light.palette;
}

Derive::Side AirColoursPage::darkSide() const
{
    // The dark side as it will be drawn: black while the profile has it.
    return settings.getBlackBackground() ? Derive::Side::Black : Derive::Side::Dark;
}

void AirColoursPage::derive()
{
    light = Derive::customPalette(baseTheme, nowLight, Derive::Side::Light);
    nightSide = darkSide();
    night = Derive::customPalette(baseTheme, nowDark, nightSide);
    showState();
}

void AirColoursPage::choose(Derive::Seed seed, bool darkSide_, QRgb colour)
{
    (darkSide_ ? nowDark : nowLight)[static_cast<size_t>(seed)] = colour;
}

void AirColoursPage::pickThemes(Derive::Seed seed)
{
    // The seed of that group out of both sides.
    choose(seed, false, 0);
    choose(seed, true, 0);
    derive();
}

void AirColoursPage::pickSwatch(Derive::Seed seed, int index)
{
    const QVector<AirTokens::Derive::Swatch> swatches = Derive::swatchesOf(seed);
    if (index < 0 || index >= swatches.size()) {
        return;
    }
    // A swatch writes both sides: its light colour and its dark one.
    choose(seed, false, swatches.at(index).light);
    choose(seed, true, swatches.at(index).dark);
    derive();
}

void AirColoursPage::pickOther(Derive::Seed seed)
{
    const size_t at = static_cast<size_t>(seed);
    const QRgb now = (dark ? nowDark : nowLight)[at];
    const QRgb initial = now != 0 ? now : previewPalette()[static_cast<size_t>(roleOf(seed))];
    const QColor picked = pickColour ? pickColour(QColor::fromRgb(initial), window()) : QColor();
    if (!picked.isValid()) {
        return;
    }
    // The side edited only, without alpha.
    choose(seed, dark, qRgb(picked.red(), picked.green(), picked.blue()));
    derive();
}

void AirColoursPage::reset()
{
    nowLight = Derive::Colours();
    nowDark = Derive::Colours();
    derive();
}

QStringList AirColoursPage::warningLines() const
{
    return warnings->lines();
}

AirColourWarnings::AirColourWarnings(QWidget* parent)
    : QWidget(parent)
{
    rows = new QVBoxLayout(this);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(Space::s8);
    hide();
}

void AirColourWarnings::setState(const Derive::Custom& light, const Derive::Custom& night,
                                 const Derive::Colours& nowLight_, const Derive::Colours& nowDark_)
{
    lightWarnings = light.warnings;
    nightWarnings = night.warnings;
    nowLight = nowLight_;
    nowDark = nowDark_;
    // A warning kept goes until that colour changes.
    QVector<Kept> still;
    for (const Kept& item : kept) {
        const Derive::Colours& now = item.dark ? nowDark : nowLight;
        if (now[static_cast<size_t>(item.seed)] == item.colour) {
            still.append(item);
        }
    }
    kept = still;
    showLines();
}

void AirColourWarnings::clearKept()
{
    kept.clear();
}

void AirColourWarnings::fix(const Shown& line)
{
    const auto put = [this](bool darkSide_, const Derive::Warning& warning) {
        if (warning.hasFix && choose) {
            choose(darkSide_, warning.seed, warning.fix);
        }
    };
    if (line.both) {
        put(false, line.warning);
        put(true, line.darkWarning);
    } else {
        put(line.dark, line.warning);
    }
    if (changed) {
        changed();
    }
}

void AirColourWarnings::keep(const Shown& line)
{
    const auto hold = [this](bool darkSide_, const Derive::Warning& warning) {
        const QRgb colour = (darkSide_ ? nowDark : nowLight)[static_cast<size_t>(warning.seed)];
        kept.append(Kept{darkSide_, warning.seed, warning.code, colour});
    };
    if (line.both) {
        hold(false, line.warning);
        hold(true, line.darkWarning);
    } else {
        hold(line.dark, line.warning);
    }
    showLines();
    if (changed) {
        changed();
    }
}

QVector<AirColourWarnings::Shown> AirColourWarnings::visibleWarnings() const
{
    const auto isKept = [this](bool darkSide_, const Derive::Warning& warning) {
        return std::any_of(kept.cbegin(), kept.cend(), [&](const Kept& item) {
            return item.dark == darkSide_ && item.seed == warning.seed && item.code == warning.code;
        });
    };
    QVector<Derive::Warning> lights;
    QVector<Derive::Warning> darks;
    for (const Derive::Warning& warning : lightWarnings) {
        if (!isKept(false, warning)) {
            lights.append(warning);
        }
    }
    for (const Derive::Warning& warning : nightWarnings) {
        if (!isKept(true, warning)) {
            darks.append(warning);
        }
    }
    // The same code and seed on both sides is one line; the rest name their side.
    QVector<Shown> out;
    for (const Derive::Warning& warning : lights) {
        Shown line;
        line.warning = warning;
        for (int index = 0; index < darks.size(); ++index) {
            if (darks.at(index).seed == warning.seed && darks.at(index).code == warning.code) {
                line.both = true;
                line.darkWarning = darks.at(index);
                darks.remove(index);
                break;
            }
        }
        out.append(line);
    }
    for (const Derive::Warning& warning : darks) {
        Shown line;
        line.dark = true;
        line.warning = warning;
        out.append(line);
    }
    return out;
}

QString AirColourWarnings::lineText(const Shown& line) const
{
    const QString group = AirStrings::text(groupWords(line.warning.seed));
    const QString words = AirStrings::text(warningWords(line.warning));
    if (line.both) {
        return AirStrings::text(Text::ColoursWarning).arg(group, words);
    }
    // The side by the word of the segment, in lower case where the script has case.
    const QString side = AirStrings::text(line.dark ? Text::ColoursSideDark : Text::ColoursSideLight);
    return AirStrings::text(Text::ColoursWarningSide).arg(group, side, words);
}

QStringList AirColourWarnings::lines() const
{
    QStringList out;
    for (const Shown& line : visibleWarnings()) {
        out.append(lineText(line));
    }
    return out;
}

void AirColourWarnings::showLines()
{
    // The row whose button was pressed goes once its click is over.
    while (QLayoutItem* const item = rows->takeAt(0)) {
        if (QWidget* const widget = item->widget()) {
            widget->hide();
            widget->setParent(nullptr);
            widget->deleteLater();
        }
        delete item;
    }
    const QVector<Shown> lines = visibleWarnings();
    int index = 0;
    for (const Shown& shownLine : lines) {
        auto* const row = new QWidget(this);
        row->setObjectName(QStringLiteral("coloursWarning%1").arg(index++));
        auto* const box = new QHBoxLayout(row);
        box->setContentsMargins(0, 0, 0, 0);
        box->setSpacing(Space::s12);
        QLabel* const words = styledLabel(TextRole::Label, Color::Ink, row);
        words->setText(lineText(shownLine));
        words->setAlignment(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        box->addWidget(words, 1);
        const bool fixable =
            shownLine.warning.hasFix || (shownLine.both && shownLine.darkWarning.hasFix);
        if (fixable) {
            auto* const fixButton = new AirButton(AirButton::Kind::Quiet, row);
            fixButton->setObjectName(QStringLiteral("coloursFix"));
            fixButton->setText(AirStrings::text(Text::ColoursFix));
            connect(fixButton, &AirButton::clicked, this, [this, shownLine] { fix(shownLine); });
            box->addWidget(fixButton);
        }
        // Unreadable has Fix only: Apply waits for it whatever is kept.
        if (shownLine.warning.code != Derive::Code::Unreadable) {
            auto* const keepButton = new AirButton(AirButton::Kind::Quiet, row);
            keepButton->setObjectName(QStringLiteral("coloursKeep"));
            keepButton->setText(AirStrings::text(Text::ColoursKeep));
            connect(keepButton, &AirButton::clicked, this, [this, shownLine] { keep(shownLine); });
            box->addWidget(keepButton);
        }
        rows->addWidget(row);
    }
    setVisible(!lines.isEmpty());
}

void AirColoursPage::showState()
{
    sides->setCurrent(dark ? 1 : 0);
    preview->drawIn(&previewPalette());
    const AirTokens::Side side = dark ? darkSide() : Derive::Side::Light;
    const Derive::Colours& now = dark ? nowDark : nowLight;
    for (AirColourGroup* const group : groups) {
        const QRgb themes = AirTokens::palettes[static_cast<int>(baseTheme)][static_cast<int>(side)]
                                               [static_cast<int>(roleOf(group->seed()))];
        group->showSide(dark, themes, now[static_cast<size_t>(group->seed())]);
    }
    warnings->setState(light, night, nowLight, nowDark);
    const bool changed = hasChanges();
    const bool waiting = applyWaits();
    bar->setVisible(changed);
    applyButton->setEnabled(!waiting);
    waits->setVisible(waiting);
    applyButton->setAccessibleDescription(waiting ? AirStrings::text(Text::ColoursFixFirst)
                                                  : QString());
    resetButton->setEnabled(nowLight != Derive::Colours() || nowDark != Derive::Colours());
}

void AirColoursPage::retranslate()
{
    back->setText(AirStrings::text(Text::SettingsBack));
    title->setText(AirStrings::text(Text::SettingsYourColours));
    sides->setTexts({AirStrings::text(Text::ThemeLight), AirStrings::text(Text::ThemeDark)});
    sides->setAccessibleName(AirStrings::text(Text::SettingsYourColours));
    for (int index = 0; index < groups.size(); ++index) {
        groupTitles.at(index)->setText(AirStrings::text(groupWords(groups.at(index)->seed())));
        groups.at(index)->retranslate();
    }
    resetButton->setText(AirStrings::text(Text::ColoursReset));
    cancelButton->setText(AirStrings::text(Text::Cancel));
    applyButton->setText(AirStrings::text(Text::SettingsApply));
    waits->setText(AirStrings::text(Text::ColoursFixFirst));
    showState();
}

void AirColoursPage::setMargins(const QMargins& margins)
{
    column->setContentsMargins(margins);
}

void AirColoursPage::restyle()
{
    scroller->setStyleSheet(QStringLiteral("QScrollArea { background: transparent; }"));
    scroller->viewport()->setAutoFillBackground(false);
    scroller->widget()->setAutoFillBackground(false);
    for (QLabel* const made : findChildren<QLabel*>()) {
        const QVariant role = made->property(roleProperty);
        if (role.isValid()) {
            made->setFont(air().font(static_cast<TextRole>(role.toInt())));
            AirPaint::textColor(made,
                                air().color(static_cast<Color>(made->property(colorProperty).toInt())));
        }
    }
    // The dark side is derived as it is drawn: black was switched since.
    if (darkSide() != nightSide) {
        derive();
    }
    update();
}
