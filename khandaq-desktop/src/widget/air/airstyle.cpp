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

#include "airstyle.h"

#include "src/model/air/airpreferences.h"
#include "src/model/air/airtypescale.h"
#include "src/persistence/settings.h"
#include "src/platform/interfacescale.h"
#include "src/platform/systemappearance.h"
#include "src/widget/style.h"
#include "src/widget/translator.h"
#include "src/widget/windowticker.h"

#include <QApplication>
#include <QDebug>
#include <QFile>
#include <QFontDatabase>
#include <QFontInfo>
#include <QGraphicsOpacityEffect>
#include <QGuiApplication>
#include <QLabel>
#include <QPainter>
#include <QPalette>
#include <QPropertyAnimation>
#include <QScreen>
#include <QSvgRenderer>
#include <QWidget>
#include <QtMath>

#include <algorithm>

namespace {

// How often the system appearance is asked while the app follows it. A change in System Settings
// therefore shows within this time, without hooking into each platform's notifications.
constexpr int systemPollInterval = 2000;
/** KHANDAQ (power, 01.12.2026): while nobody sees the window; it asks at once as it comes back. */
constexpr int hiddenPollInterval = 30000;

qreal pointsFromPixels(qreal pixels)
{
    const QScreen* screen = QGuiApplication::primaryScreen();
    const qreal dpi = screen != nullptr ? screen->logicalDotsPerInchY() : 96.0;
    return pixels * 72.0 / dpi;
}

QEasingCurve bezier(const double (&points)[4])
{
    QEasingCurve curve(QEasingCurve::BezierSpline);
    curve.addCubicBezierSegment(QPointF(points[0], points[1]), QPointF(points[2], points[3]),
                                QPointF(1.0, 1.0));
    return curve;
}

SystemAppearance::Appearance appearanceFor(Settings::ThemeMode mode)
{
    switch (mode) {
    case Settings::ThemeMode::Light:
        return SystemAppearance::Appearance::Light;
    case Settings::ThemeMode::Dark:
        return SystemAppearance::Appearance::Dark;
    case Settings::ThemeMode::System:
        break;
    }
    return SystemAppearance::Appearance::System;
}

} // namespace

AirStyle& AirStyle::instance()
{
    static AirStyle* style = new AirStyle();
    return *style;
}

AirStyle::AirStyle()
    : QObject(nullptr)
    , reduced{SystemAppearance::prefersReducedMotion()}
    , ownWords{ownArabic(Translator::locale().name())}
{
    // The application font follows the language: Arabic text leads with Plex Sans Arabic, and our
    // own words in Sindhi with Noto Naskh Arabic.
    Translator::registerHandler(
        [this] {
            ownWords = ownArabic(Translator::locale().name());
            QApplication::setFont(font(AirTokens::TextRole::Body));
            emit changed();
        },
        this);
}

void AirStyle::installFonts()
{
    for (const char* resource : AirTokens::fontResources) {
        if (QFontDatabase::addApplicationFont(QString::fromLatin1(resource)) == -1) {
            qWarning() << "Couldn't load font" << resource;
        }
    }
#if QT_VERSION < QT_VERSION_CHECK(5, 13, 0)
    substituteTextFamilies();
#endif
    QApplication::setFont(instance().font(AirTokens::TextRole::Body));
}

void AirStyle::substituteTextFamilies()
{
    const QString text = QString::fromLatin1(AirTokens::textFamily);
    const QString arabic = QString::fromLatin1(AirTokens::arabicFamily);
    // The table keeps the names in lower case.
    if (!QFont::substitutes(text).contains(arabic, Qt::CaseInsensitive)) {
        QFont::insertSubstitution(text, arabic);
    }
    if (!QFont::substitutes(arabic).contains(text, Qt::CaseInsensitive)) {
        QFont::insertSubstitution(arabic, text);
    }
    // Naskh has no Latin: a font of our own words in Sindhi, its one family Naskh, takes the rest of
    // the chain of the choice naskh from the table, Plex Sans Arabic and then Plex Sans.
    const QString naskh = QString::fromLatin1(AirTokens::naskhFamily);
    if (QFont::substitutes(naskh).isEmpty()) {
        QFont::insertSubstitutions(naskh, {arabic, text});
    }
}

void AirStyle::refresh()
{
    emit changed();
}

bool AirStyle::isDark() const
{
    return dark;
}

bool AirStyle::reducedMotion() const
{
    return reduced;
}

QColor AirStyle::color(AirTokens::Color role) const
{
    if (drawing) {
        return QColor::fromRgba((*drawing)[static_cast<size_t>(role)]);
    }
    if (customInForce) {
        return QColor::fromRgba((*customInForce)[static_cast<size_t>(role)]);
    }
    return paletteColor(theme, dark, blackSide, role);
}

AirStyle::Drawing::Drawing(const Air::Derive::Palette* palette)
    : before{instance().drawing}
{
    instance().drawing = palette;
}

AirStyle::Drawing::~Drawing()
{
    instance().drawing = before;
}

bool AirStyle::paletteCustom() const
{
    return customInForce != nullptr;
}

const Air::Derive::Palette* AirStyle::deriveCustom()
{
    if (!custom) {
        return nullptr;
    }
    using AirTokens::Side;
    const Side side = !dark ? Side::Light : blackSide ? Side::Black : Side::Dark;
    const Air::Derive::Colours& colours = side == Side::Light ? customLight : customDark;
    Derived& made = derived[static_cast<int>(side)];
    if (!made.made || made.base != theme || made.colours != colours) {
        made.palette = Air::Derive::customColours(theme, colours, side);
        made.base = theme;
        made.colours = colours;
        made.made = true;
    }
    return &made.palette;
}

QColor AirStyle::paletteColor(AirTokens::Theme theme, bool dark, bool black, AirTokens::Color role)
{
    using AirTokens::Side;
    const Side side = !dark ? Side::Light : black ? Side::Black : Side::Dark;
    return QColor::fromRgba(AirTokens::palettes[static_cast<int>(theme)][static_cast<int>(side)]
                                               [static_cast<int>(role)]);
}

void AirStyle::setPalette(AirTokens::Theme theme_, bool black)
{
    if (theme_ == theme && black == blackSide && !custom) {
        return;
    }
    theme = theme_;
    blackSide = black;
    // An authored palette: a person's colours are not drawn until the profile's theme says so again.
    custom = false;
    customInForce = nullptr;
    iconCache.clear();
    if (applied) {
        applyApplicationPalette();
        applyOldScreens();
    }
    emit changed();
}

AirTokens::Theme AirStyle::themeOf(const QString& id)
{
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        if (id == QLatin1String(AirTokens::themeIds[index])) {
            return static_cast<AirTokens::Theme>(index);
        }
    }
    return AirTokens::Theme::Air;
}

void AirStyle::preview(AirTokens::Theme theme_)
{
    if (previewing && previewed == theme_) {
        return;
    }
    previewing = true;
    previewed = theme_;
    apply(true);
}

void AirStyle::endPreview(bool animate)
{
    if (!previewing) {
        return;
    }
    previewing = false;
    apply(animate);
}

bool AirStyle::isPreviewing() const
{
    return previewing;
}

AirTokens::Theme AirStyle::paletteTheme() const
{
    return theme;
}

bool AirStyle::paletteBlack() const
{
    return blackSide;
}

QColor AirStyle::darkColor(AirTokens::Color role)
{
    return QColor::fromRgba(AirTokens::darkColors[static_cast<int>(role)]);
}

QColor AirStyle::tone(int index) const
{
    constexpr int count = AirTokens::toneCount;
    const int wrapped = ((index % count) + count) % count;
    return color(AirTokens::tones[wrapped]);
}

QFont AirStyle::font(AirTokens::TextRole role) const
{
    return font(role, ownWords);
}

QString AirStyle::ownArabic(const QString& language)
{
    const QString wanted = Air::tokenLanguage(language);
    for (const char* const code : AirTokens::naskhFirstLanguages) {
        if (!wanted.isEmpty() && wanted == QLatin1String(code)) {
            return QStringLiteral("naskh");
        }
    }
    return QStringLiteral("plex");
}

QFont AirStyle::messageFont(double messageSize, bool heavier, double interfaceScale,
                            const QString& latin, const QString& arabic) const
{
    const AirTokens::TypeStyle& body =
        AirTokens::desktopType[static_cast<int>(AirTokens::TextRole::Body)];
    QFont result = font(AirTokens::TextRole::Body);
    const QStringList families = wordFamilies(latin, arabic, QGuiApplication::layoutDirection());
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    result.setFamily(families.first());
    result.setFamilies(families);
#else
    // The family alone decides, with the substitution table; the runs of Arabic script take the
    // choice for Arabic (arabicRunFamilies).
    result.setFamily(soleFamily(families));
#endif
    // The clamp is of the pixels drawn: the scale of the interface multiplies the logical ones.
    const double scale = interfaceScale > 0.0 ? interfaceScale : 1.0;
    result.setPointSizeF(
        pointsFromPixels(Air::TypeScale::messagePx(body.pixelSize, messageSize, scale) / scale));
    if (heavier) {
        result.setWeight(Air::TypeScale::heavier(body.weight));
    }
    return result;
}

bool AirStyle::MessageSize::operator==(const MessageSize& other) const
{
    return factor == other.factor && heavier == other.heavier
           && interfaceScale == other.interfaceScale;
}

bool AirStyle::MessageSize::operator!=(const MessageSize& other) const
{
    return !(*this == other);
}

AirStyle::MessageSize AirStyle::messageSizeOf(const Settings& settings)
{
    const AppearanceDocument::Text text = settings.getMessageText();
    MessageSize size;
    size.factor = text.messageSize;
    size.heavier = text.heavier;
    size.interfaceScale = InterfaceScale::inForce() / 100.0;
    return size;
}

namespace {
const AirTokens::UseStyle& useStyle(AirTokens::TypeUse use)
{
    return AirTokens::typeUses[static_cast<int>(use)];
}

/**
 * The logical pixels of a use at size: those of its role, times the message size for a use of the message size,
 * the clamp counted in the pixels the scale of the interface draws, as messageFont counts it.
 */
double usePixels(AirTokens::TypeUse use, const AirStyle::MessageSize& size)
{
    const AirTokens::UseStyle& style = useStyle(use);
    const double base = AirTokens::desktopType[static_cast<int>(style.role)].pixelSize;
    if (!style.scalesWithMessage) {
        return base;
    }
    const double scale = size.interfaceScale > 0.0 ? size.interfaceScale : 1.0;
    return Air::TypeScale::messagePx(base, size.factor, scale) / scale;
}
} // namespace

QFont AirStyle::font(AirTokens::TypeUse use, const MessageSize& size) const
{
    const AirTokens::UseStyle& type = useStyle(use);
    QFont result = font(type.role);
    result.setPointSizeF(pointsFromPixels(usePixels(use, size)));
    // Heavier is of the message size: a use of the interface keeps its weight.
    result.setWeight(type.scalesWithMessage && size.heavier ? Air::TypeScale::heavier(type.weight)
                                                            : type.weight);
    return result;
}

int AirStyle::lineHeight(AirTokens::TypeUse use, const MessageSize& size) const
{
    const AirTokens::TypeStyle& role = AirTokens::desktopType[static_cast<int>(useStyle(use).role)];
    return qRound(Air::TypeScale::linePx(role.lineHeight, role.pixelSize, usePixels(use, size),
                                         Air::TypeScale::Spacing::Normal));
}

namespace {
/** The interface face the tests stand in with; empty for the system's. */
QString& interfaceFamilyOverride()
{
    static QString family;
    return family;
}
} // namespace

QString AirStyle::interfaceFamily()
{
    const QString& standIn = interfaceFamilyOverride();
    if (!standIn.isEmpty()) {
        return standIn;
    }
    // KHANDAQ (12.12.2026): the family the system's font is drawn in, not the name it asks for. Without a desktop of
    // its own a Linux names "DejaVu LGC Sans", which is not there, and fontconfig draws DejaVu Sans; in a list of
    // families Qt passes over a family that is not there, so Latin in the system's face came out in the next one,
    // Plex Sans Arabic.
    return QFontInfo(QFontDatabase::systemFont(QFontDatabase::GeneralFont)).family();
}

void AirStyle::setInterfaceFamily(const QString& family)
{
    interfaceFamilyOverride() = family;
}

QStringList AirStyle::wordFamilies(const QString& latin, const QString& arabic,
                                   Qt::LayoutDirection direction)
{
    if (latin != QLatin1String("system")) {
        return wordFamilies(arabic, direction);
    }
    // tokens.json cascade.latin-system: ui first in every direction, then the choice for Arabic.
    QStringList families{interfaceFamily()};
    if (arabic == QLatin1String("naskh")) {
        families << QString::fromLatin1(AirTokens::naskhFamily);
    }
    if (arabic != QLatin1String("system")) {
        families << QString::fromLatin1(AirTokens::arabicFamily);
    }
    return families;
}

QStringList AirStyle::arabicRunFamilies(const QString& latin, const QString& arabic, bool listed)
{
    if (latin != QLatin1String("system")) {
        // Plex for Latin: its chain gives the choice for Arabic where a font lists its families;
        // where it is one family, the table gives Plex Sans Arabic only.
        if (listed || arabic == QLatin1String("plex")) {
            return {};
        }
        if (arabic == QLatin1String("system")) {
            return {interfaceFamily()};
        }
    } else if (arabic == QLatin1String("system")) {
        return {};
    }
    QStringList families;
    if (arabic == QLatin1String("naskh")) {
        families << QString::fromLatin1(AirTokens::naskhFamily);
    }
    families << QString::fromLatin1(AirTokens::arabicFamily);
    return families;
}

QString AirStyle::soleFamily(const QStringList& families)
{
    const QString naskh = QString::fromLatin1(AirTokens::naskhFamily);
    for (const QString& family : families) {
        if (family != naskh) {
            return family;
        }
    }
    return families.isEmpty() ? QString::fromLatin1(AirTokens::textFamily) : families.first();
}

QVector<QPair<int, int>> AirStyle::arabicRuns(const QString& text)
{
    QVector<QPair<int, int>> runs;
    const auto arabic = [](QChar c) { return c.script() == QChar::Script_Arabic; };
    // Marks, ZWNJ and ZWJ belong to the letter before them; spaces join two Arabic words.
    const auto follows = [](QChar c) {
        return c.script() == QChar::Script_Inherited || c.unicode() == 0x200C
               || c.unicode() == 0x200D || c.isSpace();
    };
    int index = 0;
    while (index < text.size()) {
        if (!arabic(text.at(index))) {
            ++index;
            continue;
        }
        int end = index + 1;
        int lastArabic = index;
        while (end < text.size() && (arabic(text.at(end)) || follows(text.at(end)))) {
            if (!text.at(end).isSpace()) {
                lastArabic = end;
            }
            ++end;
        }
        // Spaces after the last Arabic letter stay outside the run.
        runs.append({index, lastArabic + 1 - index});
        index = lastArabic + 1;
    }
    return runs;
}

QStringList AirStyle::wordFamilies(const QString& arabic, Qt::LayoutDirection direction)
{
    const QString text = QString::fromLatin1(AirTokens::textFamily);
    const QString plexArabic = QString::fromLatin1(AirTokens::arabicFamily);
    const QString naskh = QString::fromLatin1(AirTokens::naskhFamily);
    const bool arabicFirst = direction == Qt::RightToLeft;
    if (arabic == QLatin1String("naskh")) {
        return arabicFirst ? QStringList{naskh, plexArabic, text} : QStringList{text, naskh, plexArabic};
    }
    if (arabic == QLatin1String("system")) {
        return QStringList{text};
    }
    return arabicFirst ? QStringList{plexArabic, text} : QStringList{text, plexArabic};
}

QFont AirStyle::font(AirTokens::TextRole role, const QString& arabic) const
{
    const AirTokens::TypeStyle& type = AirTokens::desktopType[static_cast<int>(role)];
    QFont result;
    if (type.family == AirTokens::FontFamily::Mono) {
        const QString mono = QString::fromLatin1(AirTokens::monoFamily);
        result.setFamily(mono);
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
        // The copy of the application font keeps its fallback list, and a run in a text layout
        // takes that list before the family: the list names only the mono family. Before Qt 5.13
        // a font has no such list, and the family alone decides.
        result.setFamilies({mono});
#endif
        result.setStyleHint(QFont::Monospace);
    } else {
        const QStringList families = wordFamilies(arabic, QGuiApplication::layoutDirection());
        result.setFamily(families.first());
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
        result.setFamilies(families);
#endif
        result.setStyleHint(QFont::SansSerif);
    }
    result.setPointSizeF(pointsFromPixels(type.pixelSize));
    result.setWeight(type.weight);
    return result;
}

int AirStyle::lineHeight(AirTokens::TextRole role) const
{
    return qRound(AirTokens::desktopType[static_cast<int>(role)].lineHeight);
}

QPixmap AirStyle::icon(const QString& name, const QColor& color, int size, qreal devicePixelRatio) const
{
    const QString key =
        QStringLiteral("%1|%2|%3|%4").arg(name, color.name(QColor::HexArgb)).arg(size).arg(devicePixelRatio);
    const auto cached = iconCache.constFind(key);
    if (cached != iconCache.constEnd()) {
        return cached.value();
    }

    QFile file(QStringLiteral(":/img/air/%1.svg").arg(name));
    if (!file.open(QIODevice::ReadOnly)) {
        qWarning() << "Missing Air icon" << name;
        return QPixmap();
    }
    // The set is stroked in black so one file serves every colour.
    QByteArray svg = file.readAll();
    svg.replace("#000000", color.name(QColor::HexRgb).toLatin1());

    QSvgRenderer renderer(svg);
    const int pixels = qMax(1, qCeil(size * devicePixelRatio));
    QPixmap pixmap(pixels, pixels);
    pixmap.fill(Qt::transparent);
    {
        QPainter painter(&pixmap);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setOpacity(color.alphaF());
        renderer.render(&painter, QRectF(0, 0, pixels, pixels));
    }
    pixmap.setDevicePixelRatio(devicePixelRatio);
    iconCache.insert(key, pixmap);
    return pixmap;
}

int AirStyle::duration(int milliseconds) const
{
    return reduced ? std::min(milliseconds, AirTokens::Motion::reducedMaxDuration) : milliseconds;
}

QEasingCurve AirStyle::easeOut() const
{
    return bezier(AirTokens::Motion::easeOut);
}

QEasingCurve AirStyle::easeStandard() const
{
    return bezier(AirTokens::Motion::easeStandard);
}

void AirStyle::follow(Settings& settings_, Style& style_, QWidget* window_)
{
    settings = &settings_;
    style = &style_;
    window = window_;

    if (poll == nullptr) {
        poll = new WindowTicker(systemPollInterval, hiddenPollInterval, this);
        connect(poll, &WindowTicker::tick, this, &AirStyle::pollSystem);
    }
    // One set of settings at a time: the app has one; a test may follow its own after another's.
    for (const QMetaObject::Connection& connection : following) {
        disconnect(connection);
    }
    following = {
        connect(settings, &Settings::themeModeChanged, this, [this] { apply(true); }),
        // KHANDAQ (task 16, stage 2b, part 2): the theme and black of the profile, as the mode.
        connect(settings, &Settings::appearancePaletteChanged, this, [this] { apply(true); }),
    };
    poll->follow(window);
    apply(false);
}

void AirStyle::setLocked(bool locked)
{
    if (lockUp == locked) {
        return;
    }
    lockUp = locked;
    SystemAppearance::setApplicationAppearance(applicationAppearance());
}

SystemAppearance::Appearance AirStyle::applicationAppearance() const
{
    if (lockUp || settings == nullptr) {
        return SystemAppearance::Appearance::System;
    }
    return appearanceFor(settings->getThemeMode());
}

void AirStyle::pollSystem()
{
    if (settings == nullptr) {
        return;
    }
    const bool reducedNow = SystemAppearance::prefersReducedMotion();
    const bool motionChanged = reducedNow != reduced;
    reduced = reducedNow;
    if (settings->getThemeMode() == Settings::ThemeMode::System
        && Style::isDarkTheme(*settings) != dark) {
        apply(true);
    } else if (motionChanged) {
        emit changed();
    }
}

void AirStyle::apply(bool animate)
{
    if (settings == nullptr || style == nullptr) {
        return;
    }
    SystemAppearance::setApplicationAppearance(applicationAppearance());
    reduced = SystemAppearance::prefersReducedMotion();

    const bool nextDark = Style::isDarkTheme(*settings);
    // The palette of the profile, or the one previewed in Settings > Appearance.
    const AirTokens::Theme nextTheme =
        previewing ? previewed : themeOf(settings->getAppearanceBase());
    const bool nextBlack = settings->getBlackBackground();
    // KHANDAQ (task 16, stage 2b, part 3): the person's colours over their base, unless a theme is previewed.
    const bool nextCustom = !previewing && settings->getAppearanceTheme() == QLatin1String("custom");
    const AppearanceDocument::Colours stored =
        nextCustom ? settings->getAppearanceColours() : AppearanceDocument::Colours();
    const Air::Derive::Colours nextLight = Air::Derive::coloursOf(stored.light);
    const Air::Derive::Colours nextDarkColours = Air::Derive::coloursOf(stored.dark);
    if (applied && nextDark == dark && nextTheme == theme && nextBlack == blackSide
        && nextCustom == custom && nextLight == customLight && nextDarkColours == customDark) {
        return;
    }

    QPixmap before;
    if (animate && applied && window && window->isVisible()) {
        before = window->grab();
    }

    dark = nextDark;
    theme = nextTheme;
    blackSide = nextBlack;
    custom = nextCustom;
    customLight = nextLight;
    customDark = nextDarkColours;
    customInForce = deriveCustom();
    applied = true;
    iconCache.clear();
    applyApplicationPalette();
    applyOldScreens();
    emit changed();

    if (!before.isNull()) {
        crossFade(before);
    }
}

void AirStyle::applyOldScreens()
{
    if (settings == nullptr || style == nullptr) {
        return;
    }
    // The older screens take their colours from the palette in force (Style::initPalette).
    style->setThemeColor(*settings, settings->getThemeColor());
    style->applyTheme();
}

void AirStyle::applyApplicationPalette()
{
    using AirTokens::Color;
    QPalette palette;
    const auto set = [&palette](QPalette::ColorRole role, const QColor& value) {
        palette.setColor(QPalette::All, role, value);
    };
    set(QPalette::Window, color(Color::Surface));
    set(QPalette::WindowText, color(Color::Ink));
    set(QPalette::Base, color(Color::Raised));
    set(QPalette::AlternateBase, color(Color::Sunken));
    set(QPalette::ToolTipBase, color(Color::Ink));
    set(QPalette::ToolTipText, color(Color::OnInk));
    set(QPalette::PlaceholderText, color(Color::Ink3));
    set(QPalette::Text, color(Color::Ink));
    set(QPalette::Button, color(Color::Raised));
    set(QPalette::ButtonText, color(Color::Ink));
    set(QPalette::BrightText, color(Color::OnInk));
    set(QPalette::Light, color(Color::Raised));
    set(QPalette::Midlight, color(Color::Line));
    set(QPalette::Mid, color(Color::LineStrong));
    set(QPalette::Dark, color(Color::LineStrong));
    set(QPalette::Shadow, color(Color::Shadow));
    set(QPalette::Highlight, color(Color::Selected));
    set(QPalette::HighlightedText, color(Color::Ink));
    set(QPalette::Link, color(Color::Ink));
    set(QPalette::LinkVisited, color(Color::Ink2));
    for (QPalette::ColorRole role : {QPalette::WindowText, QPalette::Text, QPalette::ButtonText}) {
        palette.setColor(QPalette::Disabled, role, color(Color::Ink3));
    }
    QApplication::setPalette(palette);
}

void AirStyle::changeUnderCrossFade(const std::function<void()>& change)
{
    QPixmap before;
    if (window && window->isVisible()) {
        before = window->grab();
    }
    change();
    if (!before.isNull()) {
        crossFade(before);
    }
}

void AirStyle::crossFade(const QPixmap& before)
{
    if (!window) {
        return;
    }
    // The old theme lies over the new one and fades away: a theme change never jumps.
    auto* cover = new QLabel(window);
    cover->setAttribute(Qt::WA_TransparentForMouseEvents);
    cover->setPixmap(before);
    cover->setGeometry(window->rect());
    auto* opacity = new QGraphicsOpacityEffect(cover);
    opacity->setOpacity(1.0);
    cover->setGraphicsEffect(opacity);
    cover->show();
    cover->raise();

    auto* fade = new QPropertyAnimation(opacity, "opacity", cover);
    fade->setDuration(duration(AirTokens::Motion::state));
    fade->setStartValue(1.0);
    fade->setEndValue(0.0);
    fade->setEasingCurve(easeStandard());
    connect(fade, &QPropertyAnimation::finished, cover, &QObject::deleteLater);
    fade->start();
}
