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

#include "airappearanceexchange.h"

#include "src/chatlog/airbubble.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airtypescale.h"
#include "src/model/air/airyou.h"
#include "src/model/links/links.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/settings.h"
#include "src/platform/systemappearance.h"
#include "src/widget/air/aircolourspage.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airqrbutton.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwallpaperlayer.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airyou.h"
#include "src/widget/translator.h"

#include <QBoxLayout>
#include <QClipboard>
#include <QDir>
#include <QEvent>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QFutureWatcher>
#include <QGuiApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QLabel>
#include <QPainter>
#include <QPainterPath>
#include <QSaveFile>
#include <QScreen>
#include <QScrollArea>
#include <QSignalBlocker>
#include <QStyle>
#include <QTextLayout>
#include <QVariantAnimation>
#include <QWindow>
#include <QtConcurrent/QtConcurrentRun>
#include <QtMath>

#include <algorithm>
#include <cmath>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Derive = Air::Derive;
namespace Exchange = Air::Exchange;
namespace Wallpaper = Air::Wallpaper;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {

AirStyle& air()
{
    return AirStyle::instance();
}

const char roleProperty[] = "airRole";
const char colorProperty[] = "airColor";

/** The width the preview asks for, as the text preview of Appearance. */
constexpr int preferredWidth = 520;
/** A bubble of the preview takes at most this share of the conversation's width. */
constexpr qreal bubbleShare = 0.72;
/** One turn of the busy ring. */
constexpr int ringTurnMs = 1000;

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

/** The labels of a page in the role and colour each was made with, after the palette or the language changed. */
void restyleLabels(QWidget* page)
{
    for (QLabel* const made : page->findChildren<QLabel*>()) {
        const QVariant role = made->property(roleProperty);
        if (role.isValid()) {
            made->setFont(air().font(static_cast<TextRole>(role.toInt())));
            AirPaint::textColor(made, air().color(static_cast<Color>(made->property(colorProperty).toInt())));
        }
    }
}

/** The bar of Apply and Cancel under a page, over the ground of Settings. */
class ExchangeBar : public QWidget
{
public:
    explicit ExchangeBar(QWidget* parent)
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

/** A scrolling page of Settings with its rows at the measure of text: its column and its holder of rows. */
QVBoxLayout* scrollingColumn(QWidget* page, QVBoxLayout* outer, QScrollArea** scrollerOut, QVBoxLayout** columnOut)
{
    auto* const scroller = new QScrollArea(page);
    scroller->setFrameShape(QFrame::NoFrame);
    scroller->setWidgetResizable(true);
    scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroller->setFocusPolicy(Qt::NoFocus);
    scroller->setStyleSheet(QStringLiteral("QScrollArea { background: transparent; }"));
    auto* const content = new QWidget(scroller);
    auto* const column = new QVBoxLayout(content);
    column->setSpacing(Space::s24);
    scroller->setWidget(content);
    scroller->viewport()->setAutoFillBackground(false);
    content->setAutoFillBackground(false);
    outer->addWidget(scroller, 1);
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
    if (scrollerOut) {
        *scrollerOut = scroller;
    }
    *columnOut = column;
    return rows;
}

QString hexOf(QRgb colour)
{
    return QStringLiteral("#%1").arg(colour & 0xffffffu, 6, 16, QLatin1Char('0'));
}

/** The colours of a person's set on a side, as the document reads them (a side of its own, else the top). */
Derive::Colours coloursOfSide(const QJsonObject& custom, bool darkSide)
{
    const QJsonValue side = custom.value(darkSide ? QStringLiteral("dark") : QStringLiteral("light"));
    const QJsonObject seeds = side.isObject() ? side.toObject() : custom;
    QMap<QString, QString> found;
    for (const char* const seed : AirTokens::Derive::seedNames) {
        const QJsonValue value = seeds.value(QLatin1String(seed));
        if (value.isString()) {
            found.insert(QLatin1String(seed), value.toString());
        }
    }
    return Derive::coloursOf(found);
}

/** A person's set written back after Fix: one set at the top when both sides hold the same, else one each. */
QJsonValue customOf(const QString& base, const Derive::Colours& lightColours, const Derive::Colours& darkColours)
{
    const QMap<QString, QString> lightSeeds = Derive::seedsOf(lightColours);
    const QMap<QString, QString> darkSeeds = Derive::seedsOf(darkColours);
    if (lightSeeds.isEmpty() && darkSeeds.isEmpty()) {
        return QJsonValue(QJsonValue::Null);
    }
    QJsonObject out;
    out.insert(QStringLiteral("base"), base);
    const auto objectOf = [](const QMap<QString, QString>& seeds) {
        QJsonObject side;
        for (auto seed = seeds.constBegin(); seed != seeds.constEnd(); ++seed) {
            side.insert(seed.key(), seed.value());
        }
        return side;
    };
    if (lightSeeds == darkSeeds) {
        const QJsonObject both = objectOf(lightSeeds);
        for (auto seed = both.constBegin(); seed != both.constEnd(); ++seed) {
            out.insert(seed.key(), seed.value());
        }
        return out;
    }
    if (!lightSeeds.isEmpty()) {
        out.insert(QStringLiteral("light"), objectOf(lightSeeds));
    }
    if (!darkSeeds.isEmpty()) {
        out.insert(QStringLiteral("dark"), objectOf(darkSeeds));
    }
    return out;
}

/** The palette of an authored theme on a side. */
Derive::Palette authoredPalette(AirTokens::Theme theme, AirTokens::Side side)
{
    Derive::Palette out = Derive::Palette();
    for (int role = 0; role < AirTokens::colorCount; ++role) {
        out[static_cast<size_t>(role)] =
            AirTokens::palettes[static_cast<int>(theme)][static_cast<int>(side)][role];
    }
    return out;
}

/** The wallpaper of a look as the preview draws it: a photo that travelled with its settings, its picture beside. */
Wallpaper::Entry wallpaperOf(const QJsonObject& background)
{
    if (background.value(QStringLiteral("kind")).toString() != QLatin1String("photo")) {
        return Wallpaper::read(background);
    }
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Photo;
    const QJsonObject dim = background.value(QStringLiteral("dim")).toObject();
    entry.dimLight = dim.value(QStringLiteral("light")).toDouble(AirTokens::Backgrounds::defaultDimLight);
    entry.dimDark = dim.value(QStringLiteral("dark")).toDouble(AirTokens::Backgrounds::defaultDimDark);
    entry.blur = background.value(QStringLiteral("blur")).toInt();
    return entry;
}

/** The words of a file's refusal (design/DESIGN.md, the table of refusals). */
Text refusalWords(const QString& code)
{
    if (code == QLatin1String(Exchange::tooLarge)) {
        return Text::ExchangeTooLarge;
    }
    if (code == QLatin1String(Exchange::notAppearance)) {
        return Text::ExchangeNotAppearance;
    }
    if (code == QLatin1String(Exchange::newer)) {
        return Text::ExchangeNewer;
    }
    if (code == QLatin1String(Exchange::photo)) {
        return Text::ExchangePhoto;
    }
    return Text::ExchangeDamaged;
}

/** A file read off the main thread: its look, and its picture decoded at the size of this screen with its samples. */
struct FileWork
{
    Exchange::Read read;
    QImage picture;
    QVector<QRgb> samples;
};

/** A picture read or encoded off the main thread. */
struct PictureWork
{
    QImage picture;
    QByteArray file;
};

/** The sample words of the preview, as the text preview of Appearance has them: not translated. */
const QString theirWords = QStringLiteral("السَّلَامُ عَلَيْكُمْ، peace be upon you");
const QString ourWords = QStringLiteral("Wa alaikum assalam! How are you?");
const QString firstName = QStringLiteral("Amina");
const QString secondName = QStringLiteral("Yusuf");
const QString lastLine = QStringLiteral("Alhamdulillah, all is well.");

/** One pass of words at width in lines of line height, aligned to their own start: the lines' widest and their count. */
QSizeF layOutWords(QTextLayout* layout, qreal width, qreal line, bool rightToLeft)
{
    QTextOption option;
    option.setWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
    option.setTextDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
    option.setAlignment((rightToLeft ? Qt::AlignRight : Qt::AlignLeft) | Qt::AlignAbsolute);
    layout->setTextOption(option);
    layout->beginLayout();
    qreal widest = 0.0;
    int count = 0;
    while (true) {
        QTextLine text = layout->createLine();
        if (!text.isValid()) {
            break;
        }
        text.setLineWidth(width);
        text.setPosition(QPointF(0.0, count * line + (line - text.height()) / 2.0));
        widest = std::max(widest, text.naturalTextWidth());
        ++count;
    }
    layout->endLayout();
    return QSizeF(std::ceil(widest), count * line);
}

/**
 * Words laid out at most width wide in lines of line height, as a bubble holds them: right to left text aligned to
 * the right of its own widest line, so the box of the lines is the bubble's.
 */
QSizeF wordsSize(const QString& words, const QFont& font, qreal width, qreal line, QTextLayout* layout)
{
    layout->setText(words);
    layout->setFont(font);
    const bool rightToLeft = words.isRightToLeft();
    const QSizeF size = layOutWords(layout, width, line, rightToLeft);
    if (rightToLeft && size.width() > 0.0) {
        layOutWords(layout, size.width(), line, true);
    }
    return size;
}

} // namespace

// ---- AirAppearancePreview ----

AirAppearancePreview::AirAppearancePreview(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("exchangePreview"));
    QSizePolicy policy(QSizePolicy::Expanding, QSizePolicy::Preferred);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);
}

void AirAppearancePreview::setLook(const Exchange::Look& look, const Derive::Palette& palette, bool dark_,
                                   const Wallpaper::Entry& wallpaper, const QImage& picture_, bool compact_)
{
    shown = look;
    colours = palette;
    dark = dark_;
    entry = wallpaper;
    picture = picture_;
    compact = compact_;
    updateGeometry();
    update();
}

const Derive::Palette& AirAppearancePreview::palette() const
{
    return colours;
}

bool AirAppearancePreview::drawsDark() const
{
    return dark;
}

bool AirAppearancePreview::drawsCompact() const
{
    return compact;
}

const Wallpaper::Entry& AirAppearancePreview::wallpaper() const
{
    return entry;
}

QFont AirAppearancePreview::messageFont() const
{
    const QJsonObject type = shown.value(QStringLiteral("type")).toObject();
    const QJsonObject families = type.value(QStringLiteral("families")).toObject();
    return air().messageFont(type.value(QStringLiteral("message")).toDouble(1.0),
                             type.value(QStringLiteral("weight")).toString() == QLatin1String("heavier"), 1.0,
                             families.value(QStringLiteral("latin")).toString(QStringLiteral("plex")),
                             families.value(QStringLiteral("arabic")).toString(QStringLiteral("plex")));
}

qreal AirAppearancePreview::messageLine() const
{
    const AirTokens::TypeStyle& body = AirTokens::desktopType[static_cast<int>(TextRole::Body)];
    const QString spacing =
        shown.value(QStringLiteral("type")).toObject().value(QStringLiteral("spacing")).toString();
    Air::TypeScale::Spacing chosen = Air::TypeScale::Spacing::Normal;
    if (spacing == QLatin1String("compact")) {
        chosen = Air::TypeScale::Spacing::Compact;
    } else if (spacing == QLatin1String("relaxed")) {
        chosen = Air::TypeScale::Spacing::Relaxed;
    }
    const double px =
        Air::TypeScale::messagePx(body.pixelSize,
                                  shown.value(QStringLiteral("type")).toObject().value(QStringLiteral("message")).toDouble(1.0),
                                  1.0);
    return Air::TypeScale::linePx(body.lineHeight, body.pixelSize, px, chosen);
}

int AirAppearancePreview::conversationHeight(int width) const
{
    const qreal inner = std::max<qreal>(Space::s48, (width - 2 * Space::s16) * bubbleShare - 2 * Space::s12);
    const QFont font = messageFont();
    const qreal line = messageLine();
    QTextLayout layout;
    const qreal theirs = wordsSize(theirWords, font, inner, line, &layout).height();
    const qreal ours = wordsSize(ourWords, font, inner, line, &layout).height();
    return qCeil(Space::s16 + theirs + 2 * Space::s6 + Space::s8 + ours + 2 * Space::s6 + Space::s16);
}

int AirAppearancePreview::listHeight() const
{
    return 2 * (compact ? Size::rowDeskCompact : Size::rowDesk);
}

QSize AirAppearancePreview::sizeHint() const
{
    return QSize(preferredWidth, heightForWidth(preferredWidth));
}

bool AirAppearancePreview::hasHeightForWidth() const
{
    return true;
}

int AirAppearancePreview::heightForWidth(int width) const
{
    return conversationHeight(width) + listHeight();
}

void AirAppearancePreview::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::TextAntialiasing);
    // Everything here in the look's palette, whatever the palette in force.
    const AirStyle::Drawing drawing(&colours);
    const QRectF whole = QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5);
    QPainterPath card;
    card.addRoundedRect(whole, Radius::card, Radius::card);
    painter.setClipPath(card);

    // The conversation over the wallpaper; a photo's picture is laid over the area, else the ground.
    const int talk = conversationHeight(width());
    const QRect area(0, 0, width(), talk);
    painter.fillRect(area, air().color(Color::ChatGround));
    AirWallpaper::Look under = AirWallpaper::lookOf(entry, colours, dark);
    under.picture = picture;
    AirWallpaper::paint(painter, area, area, under, devicePixelRatioF());

    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    const QFont font = messageFont();
    const qreal line = messageLine();
    const qreal inner = std::max<qreal>(Space::s48, (width() - 2 * Space::s16) * bubbleShare - 2 * Space::s12);
    qreal top = Space::s16;
    const auto bubble = [&](AirBubble::Fill fill, const QString& words) {
        const AirBubble::Inks inks = AirBubble::inksOf(fill);
        QTextLayout layout;
        const QSizeF size = wordsSize(words, font, inner, line, &layout);
        const qreal bubbleWidth = std::ceil(size.width()) + 2 * Space::s12;
        const qreal bubbleHeight = size.height() + 2 * Space::s6;
        // Theirs at the start of the reading direction, ours at its end.
        const bool atRight = (fill == AirBubble::Fill::Own) != rightToLeft;
        const qreal left = atRight ? width() - Space::s16 - bubbleWidth : Space::s16;
        const QRectF shape(left, top, bubbleWidth, bubbleHeight);
        painter.fillPath(AirBubble::pathOf(shape, AirBubble::fitted(AirBubble::sameCorners(Radius::bubble), shape.size())),
                         air().color(inks.fill));
        painter.setPen(air().color(inks.ink));
        layout.draw(&painter, QPointF(left + Space::s12, top + Space::s6));
        top += bubbleHeight + Space::s8;
    };
    bubble(AirBubble::Fill::Other, theirWords);
    bubble(AirBubble::Fill::Own, ourWords);

    // Two rows of the chat list at the look's density: the open one selected, as the list draws them.
    const int rowHeight = compact ? Size::rowDeskCompact : Size::rowDesk;
    const int tileSize = compact ? Size::tileCompact : Size::tileDesk;
    const QFont nameFont = [] {
        QFont made = air().font(TextRole::Body);
        made.setWeight(QFont::DemiBold);
        return made;
    }();
    const QFont lastFont = air().font(TextRole::Label);
    const int bodyHeight = air().lineHeight(TextRole::Body);
    const int labelHeight = air().lineHeight(TextRole::Label);
    const QString names[] = {firstName, secondName};
    for (int index = 0; index < 2; ++index) {
        const QRect row(0, talk + index * rowHeight, width(), rowHeight);
        painter.fillRect(row, air().color(index == 0 ? Color::Selected : Color::Surface));
        const QRect logicalTile(row.left() + Space::s16, row.top() + (rowHeight - tileSize) / 2, tileSize, tileSize);
        const QRect tile = QStyle::visualRect(layoutDirection(), rect(), logicalTile);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().tone(index + 1));
        painter.drawEllipse(tile);
        painter.setPen(air().color(Color::OnInk));
        painter.setFont(air().font(TextRole::Label));
        painter.drawText(tile, Qt::AlignCenter, names[index].left(1));
        const int textLeft = row.left() + Space::s16 + tileSize + Space::s12;
        const int textWidth = row.right() - Space::s16 - textLeft;
        const int topLine = compact ? row.top() + (rowHeight - bodyHeight) / 2
                                    : row.top() + (rowHeight - bodyHeight - Space::s2 - labelHeight) / 2;
        const Qt::Alignment start =
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
        // People's words keep their own direction, as the list draws them.
        painter.setFont(nameFont);
        painter.setPen(air().color(Color::Ink));
        AirPaint::ownText(painter,
                          QStyle::visualRect(layoutDirection(), rect(), QRect(textLeft, topLine, textWidth, bodyHeight)),
                          static_cast<int>(start) | Qt::TextSingleLine, names[index]);
        if (!compact) {
            painter.setFont(lastFont);
            painter.setPen(air().color(Color::Ink2));
            AirPaint::ownText(painter,
                              QStyle::visualRect(layoutDirection(), rect(),
                                                 QRect(textLeft, topLine + bodyHeight + Space::s2, textWidth, labelHeight)),
                              static_cast<int>(start) | Qt::TextSingleLine,
                              QFontMetrics(lastFont).elidedText(lastLine, Qt::ElideRight, textWidth));
        }
    }
    painter.setClipping(false);
    painter.setPen(QPen(air().color(Color::Line), AirTokens::Stroke::hairline));
    painter.setBrush(Qt::NoBrush);
    painter.drawRoundedRect(whole, Radius::card, Radius::card);
}

// ---- AirBusyRing ----

AirBusyRing::AirBusyRing(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("exchangeRing"));
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    if (!air().reducedMotion()) {
        turning = new QVariantAnimation(this);
        turning->setStartValue(0.0);
        turning->setEndValue(360.0);
        // One turn a second, as the ring of Your photo's tile.
        turning->setDuration(ringTurnMs);
        turning->setLoopCount(-1);
        connect(turning, &QVariantAnimation::valueChanged, this, [this] { update(); });
    }
}

QSize AirBusyRing::sizeHint() const
{
    return QSize(Size::iconSmall * 2, Size::iconSmall * 2);
}

void AirBusyRing::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const qreal width = AirTokens::Stroke::focus;
    const QRectF ring = QRectF(rect()).adjusted(width, width, -width, -width);
    painter.setPen(QPen(air().color(Color::LineStrong), width));
    painter.setBrush(Qt::NoBrush);
    painter.drawEllipse(ring);
    painter.setPen(QPen(air().color(Color::Ink), width, Qt::SolidLine, Qt::RoundCap));
    const qreal turn = turning ? turning->currentValue().toReal() : 0.0;
    painter.drawArc(ring, qRound((90.0 - turn) * 16.0), -90 * 16);
}

void AirBusyRing::showEvent(QShowEvent* event)
{
    if (turning) {
        turning->start();
    }
    QWidget::showEvent(event);
}

void AirBusyRing::hideEvent(QHideEvent* event)
{
    if (turning) {
        turning->stop();
    }
    QWidget::hideEvent(event);
}

// ---- AirExportPage ----

AirExportPage::AirExportPage(Settings& settings_, QWidget* parent)
    : QWidget(parent)
    , settings{settings_}
{
    setObjectName(QStringLiteral("settingsPane_export"));
    askPath = [](QWidget* over, const QString& caption, const QString& path, const QString& filter) {
        QFileDialog dialog(over, caption, path, filter);
        dialog.setAcceptMode(QFileDialog::AcceptSave);
        dialog.setDefaultSuffix(QLatin1String(Exchange::fileSuffix));
        return dialog.exec() == QDialog::Accepted ? dialog.selectedFiles().value(0) : QString();
    };
    copyText = [](const QString& text) { QGuiApplication::clipboard()->setText(text, QClipboard::Clipboard); };
    build();
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirExportPage::restyle);
    connect(&settings, &Settings::chatWallpaperChanged, this, &AirExportPage::showState);
    restyle();
    retranslate();
}

void AirExportPage::build()
{
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);
    QVBoxLayout* const rows = scrollingColumn(this, outer, nullptr, &column);
    QWidget* const holder = rows->parentWidget();

    back = new AirButton(AirButton::Kind::Plain, holder);
    back->setObjectName(QStringLiteral("exportBack"));
    connect(back, &AirButton::clicked, this, &AirExportPage::backRequested);
    title = styledLabel(TextRole::Heading, Color::Ink, holder);
    auto* const top = new QVBoxLayout();
    top->setSpacing(Space::s12);
    top->addWidget(back, 0, Qt::AlignLeading);
    top->addWidget(title);
    rows->addLayout(top);

    // Include my photo: its words at the start, the switch at the end, as a row of Settings.
    photoRow = new QWidget(holder);
    photoRow->setObjectName(QStringLiteral("exportPhotoRow"));
    auto* const line = new QHBoxLayout(photoRow);
    line->setContentsMargins(0, 0, 0, 0);
    line->setSpacing(Space::s12);
    photoLabel = styledLabel(TextRole::Body, Color::Ink, photoRow);
    photoSwitch = new AirSwitch(photoRow);
    photoSwitch->setObjectName(QStringLiteral("exportIncludePhoto"));
    line->addWidget(photoLabel, 1);
    line->addWidget(photoSwitch, 0, Qt::AlignVCenter);
    connect(photoSwitch, &AirSwitch::toggled, this, [this](bool on) { includePhoto = on; });
    rows->addWidget(photoRow);

    auto* const actions = new QVBoxLayout();
    actions->setSpacing(Space::s12);
    saveButton = new AirButton(AirButton::Kind::Ink, holder);
    saveButton->setObjectName(QStringLiteral("exportSaveFile"));
    codeButton = new AirButton(AirButton::Kind::Plain, holder);
    codeButton->setObjectName(QStringLiteral("exportShowCode"));
    tooLarge = styledLabel(TextRole::Label, Color::Ink2, holder);
    tooLarge->setObjectName(QStringLiteral("exportTooLargeForCode"));
    copyButton = new AirButton(AirButton::Kind::Plain, holder);
    copyButton->setObjectName(QStringLiteral("exportCopyLink"));
    actions->addWidget(saveButton, 0, Qt::AlignLeading);
    actions->addWidget(codeButton, 0, Qt::AlignLeading);
    actions->addWidget(tooLarge);
    actions->addWidget(copyButton, 0, Qt::AlignLeading);
    rows->addLayout(actions);
    connect(saveButton, &AirButton::clicked, this, &AirExportPage::saveFile);
    connect(codeButton, &AirButton::clicked, this, &AirExportPage::showCode);
    connect(copyButton, &AirButton::clicked, this, &AirExportPage::copyLink);
}

void AirExportPage::open()
{
    // Off each time the page opens.
    includePhoto = false;
    showState();
}

Exchange::Look AirExportPage::look() const
{
    return Exchange::lookOf(settings.getAppearanceForExport(), includePhoto && offersPhoto());
}

QString AirExportPage::link() const
{
    return Exchange::linkOf(Exchange::lookOf(settings.getAppearanceForExport(), false));
}

bool AirExportPage::offersPhoto() const
{
    const Wallpaper::Entry wallpaper = settings.getChatWallpaper();
    return wallpaper.kind == Wallpaper::Kind::Photo && settings.hasWallpaperPhoto(wallpaper.photo);
}

bool AirExportPage::includesPhoto() const
{
    return includePhoto && offersPhoto();
}

void AirExportPage::setIncludePhoto(bool include)
{
    includePhoto = include;
    showState();
}

bool AirExportPage::offersCode() const
{
    return Exchange::qrOffered(link());
}

QByteArray AirExportPage::photoBytes() const
{
    const Wallpaper::Entry wallpaper = settings.getChatWallpaper();
    QFile file(settings.getWallpaperPhotoPath(wallpaper.photo));
    // The stored picture is at most the photo's limit; nothing larger is read.
    if (!file.open(QIODevice::ReadOnly) || file.size() > AirTokens::Backgrounds::photoMostBytes) {
        return QByteArray();
    }
    return file.read(AirTokens::Backgrounds::photoMostBytes);
}

void AirExportPage::saveFile()
{
    const QString path = askPath ? askPath(window(), AirStrings::text(Text::SettingsExportAppearance),
                                           QDir::home().filePath(Exchange::fileName(QDate::currentDate())),
                                           AirStrings::text(Text::ExchangeFilter))
                                 : QString();
    if (path.isEmpty()) {
        return;
    }
    QByteArray picture;
    if (includesPhoto()) {
        picture = photoBytes();
        if (picture.isEmpty()) {
            qWarning() << "Export appearance: the photo could not be read";
        }
    }
    QSaveFile file(path);
    const QByteArray bytes = Exchange::fileBytes(look(), picture.isEmpty() ? QByteArray() : picture);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size() || !file.commit()) {
        // The step and a size: never the path.
        qWarning() << "Export appearance: the file could not be written," << bytes.size() << "bytes";
        AirDialog::notice(this, AirStrings::text(Text::SettingsExportAppearance),
                          AirStrings::text(Text::YouNotWritable));
        return;
    }
    if (isVisible()) {
        AirToast::post(this, AirStrings::text(Text::ExchangeExported));
    }
}

void AirExportPage::showCode()
{
    const QString shown = link();
    if (!Exchange::qrOffered(shown)) {
        return;
    }
    QWidget* const host = AirWindow::of(this);
    const int windowWidth = host ? host->width() : Size::dialog;
    const int windowHeight = host ? host->height() : Size::dialog;
    // The largest code a whole number of pixels a module allows, up to qr-max, as the code of My profile.
    const int card = std::min(Size::dialog, windowWidth - 2 * Space::s16) - 2 * Space::s20;
    const int tall = windowHeight - 4 * Space::s64;
    const int side = std::max(Size::qrCompact, std::min({Size::qrMax, card, tall}));
    auto* const holder = new QWidget();
    holder->setObjectName(QStringLiteral("exportCode"));
    auto* const box = new QVBoxLayout(holder);
    box->setContentsMargins(0, 0, 0, 0);
    auto* const code = new AirQrCard(holder);
    code->setObjectName(QStringLiteral("exportCodeCard"));
    code->setSide(side);
    // Byte mode at error correction M: a link of 660 characters fits in version 20.
    code->setCode(Air::qrModules(shown));
    code->setAccessibleName(AirStrings::text(Text::ExchangeShowCode));
    box->addWidget(code, 0, Qt::AlignHCenter);
    const QPointer<AirExportPage> self(this);
    AirDialog* const dialog = AirDialog::confirm(
        this, AirStrings::text(Text::SettingsExportAppearance), QString(), AirStrings::text(Text::YouCopyLink),
        AirDialog::Verb::Ink, [self] {
            if (AirExportPage* const page = self.data()) {
                page->copyLink();
            }
        });
    if (!dialog) {
        delete holder;
        return;
    }
    dialog->setObjectName(QStringLiteral("exportCodeDialog"));
    dialog->setContent(holder);
    dialog->setCancelText(AirStrings::text(Text::Close));
}

void AirExportPage::copyLink()
{
    if (copyText) {
        copyText(link());
    }
    if (isVisible()) {
        AirToast::post(this, AirStrings::text(Text::YouLinkCopied));
    }
}

void AirExportPage::showState()
{
    const bool offered = offersPhoto();
    photoRow->setVisible(offered);
    if (offered) {
        const Wallpaper::Entry wallpaper = settings.getChatWallpaper();
        const qint64 bytes = QFileInfo(settings.getWallpaperPhotoPath(wallpaper.photo)).size();
        photoLabel->setText(AirStrings::text(Text::ExchangeIncludePhoto)
                                .arg(AirStrings::byteSizeText(bytes, Translator::locale())));
        photoSwitch->setAccessibleName(photoLabel->text());
    }
    {
        const QSignalBlocker blocker(photoSwitch);
        photoSwitch->setChecked(includePhoto && offered);
    }
    const bool code = offersCode();
    codeButton->setVisible(code);
    tooLarge->setVisible(!code);
}

void AirExportPage::retranslate()
{
    back->setText(AirStrings::text(Text::SettingsBack));
    title->setText(AirStrings::text(Text::SettingsExportAppearance));
    saveButton->setText(AirStrings::text(Text::ExchangeSaveFile));
    codeButton->setText(AirStrings::text(Text::ExchangeShowCode));
    tooLarge->setText(AirStrings::text(Text::ExchangeTooLargeForCode));
    copyButton->setText(AirStrings::text(Text::YouCopyLink));
    showState();
}

void AirExportPage::setMargins(const QMargins& margins)
{
    column->setContentsMargins(margins);
}

void AirExportPage::restyle()
{
    restyleLabels(this);
    update();
}

void AirExportPage::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange) {
        update();
    }
    QWidget::changeEvent(event);
}

// ---- AirImportPage ----

AirImportPage::AirImportPage(Settings& settings_, QWidget* parent)
    : QWidget(parent)
    , settings{settings_}
{
    setObjectName(QStringLiteral("settingsPane_import"));
    pickFile = [](QWidget* over, const QString& caption) {
        // Any name: the content decides.
        return QFileDialog::getOpenFileName(over, caption, QDir::homePath());
    };
    systemDark = [] { return SystemAppearance::prefersDark(); };
    build();
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirImportPage::restyle);
    restyle();
    retranslate();
    open();
}

void AirImportPage::build()
{
    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);
    QVBoxLayout* const rows = scrollingColumn(this, outer, &scroller, &column);
    QWidget* const holder = rows->parentWidget();

    back = new AirButton(AirButton::Kind::Plain, holder);
    back->setObjectName(QStringLiteral("importBack"));
    connect(back, &AirButton::clicked, this, &AirImportPage::backRequested);
    title = styledLabel(TextRole::Heading, Color::Ink, holder);
    auto* const top = new QVBoxLayout();
    top->setSpacing(Space::s12);
    top->addWidget(back, 0, Qt::AlignLeading);
    top->addWidget(title);
    rows->addLayout(top);

    // The ways: Choose a file; Paste a link, its field, Import and Scan QR; the ring and the line of a refusal.
    ways = new QWidget(holder);
    ways->setObjectName(QStringLiteral("importWays"));
    auto* const wayRows = new QVBoxLayout(ways);
    wayRows->setContentsMargins(0, 0, 0, 0);
    wayRows->setSpacing(Space::s16);
    fileButton = new AirButton(AirButton::Kind::Plain, ways);
    fileButton->setObjectName(QStringLiteral("importChooseFile"));
    wayRows->addWidget(fileButton, 0, Qt::AlignLeading);
    pasteLabel = styledLabel(TextRole::Label, Color::Ink2, ways);
    auto* const pasteRow = new QHBoxLayout();
    pasteRow->setSpacing(Space::s8);
    field = new AirTextField(AirTextField::Kind::Line, ways);
    field->setObjectName(QStringLiteral("importLinkField"));
    importButton = new AirButton(AirButton::Kind::Plain, ways);
    importButton->setObjectName(QStringLiteral("importPasted"));
    pasteRow->addWidget(field, 1);
    pasteRow->addWidget(importButton, 0, Qt::AlignTop);
    auto* const paste = new QVBoxLayout();
    paste->setSpacing(Space::s8);
    paste->addWidget(pasteLabel);
    paste->addLayout(pasteRow);
    // KHANDAQ (APP-07): under the field, as in joining a group by its key.
    qrButton = new AirQrButton(ways);
    qrButton->setObjectName(QStringLiteral("importQr"));
    paste->addWidget(qrButton, 0, Qt::AlignTrailing);
    wayRows->addLayout(paste);
    ring = new AirBusyRing(ways);
    wayRows->addWidget(ring, 0, Qt::AlignLeading);
    refusalLabel = styledLabel(TextRole::Label, Color::Danger, ways);
    refusalLabel->setObjectName(QStringLiteral("importRefusal"));
    wayRows->addWidget(refusalLabel);
    rows->addWidget(ways);
    connect(fileButton, &AirButton::clicked, this, &AirImportPage::chooseFile);
    connect(importButton, &AirButton::clicked, this, &AirImportPage::importPasted);
    connect(field, &AirTextField::submitted, this, &AirImportPage::importPasted);
    connect(qrButton, &AirQrButton::started, this, [this] {
        refusal.clear();
        showState();
    });
    connect(qrButton, &AirQrButton::done, this, &AirImportPage::takeCode);

    // The preview of what came in, its warnings, and what Apply replaces.
    shownPart = new QWidget(holder);
    shownPart->setObjectName(QStringLiteral("importShown"));
    auto* const shownRows = new QVBoxLayout(shownPart);
    shownRows->setContentsMargins(0, 0, 0, 0);
    shownRows->setSpacing(Space::s12);
    previewView = new AirAppearancePreview(shownPart);
    shownRows->addWidget(previewView);
    warnings = new AirColourWarnings(shownPart);
    warnings->setObjectName(QStringLiteral("importWarnings"));
    warnings->choose = [this](bool darkSide, Derive::Seed seed, QRgb colour) { choose(darkSide, seed, colour); };
    warnings->changed = [this] { derive(); };
    shownRows->addWidget(warnings);
    replaces = styledLabel(TextRole::Label, Color::Ink2, shownPart);
    replaces->setObjectName(QStringLiteral("importReplaces"));
    shownRows->addWidget(replaces);
    photoLine = styledLabel(TextRole::Label, Color::Ink2, shownPart);
    photoLine->setObjectName(QStringLiteral("importPhotoNotIncluded"));
    shownRows->addWidget(photoLine);
    rows->addWidget(shownPart);

    // Cancel at the start, Apply at the end, under the scroll, as Your colours has them.
    bar = new ExchangeBar(this);
    bar->setObjectName(QStringLiteral("importBar"));
    auto* const line = new QHBoxLayout(bar);
    line->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s12);
    line->setSpacing(Space::s8);
    cancelButton = new AirButton(AirButton::Kind::Plain, bar);
    cancelButton->setObjectName(QStringLiteral("importCancel"));
    applyButton = new AirButton(AirButton::Kind::Ink, bar);
    applyButton->setObjectName(QStringLiteral("importApply"));
    waits = styledLabel(TextRole::Caption, Color::Ink2, bar);
    waits->setObjectName(QStringLiteral("importWaits"));
    waits->setWordWrap(false);
    line->addWidget(cancelButton);
    line->addStretch(1);
    line->addWidget(waits);
    line->addWidget(applyButton);
    outer->addWidget(bar);
    connect(cancelButton, &AirButton::clicked, this, &AirImportPage::backRequested);
    connect(applyButton, &AirButton::clicked, this, &AirImportPage::apply);
}

void AirImportPage::open()
{
    cancel();
}

void AirImportPage::cancel()
{
    // A read or a write that ends after this is dropped; nothing is written.
    ++round;
    previewing = false;
    reading = false;
    writing = false;
    refusal.clear();
    current = Exchange::Look();
    travelled = QImage();
    travelledSamples.clear();
    kept = Wallpaper::Entry();
    keptPicture = QImage();
    custom = false;
    warnings->clearKept();
    field->setText(QString());
    qrButton->cancel();
    showState();
}

void AirImportPage::chooseFile()
{
    if (reading || writing) {
        return;
    }
    const QString path = pickFile ? pickFile(window(), AirStrings::text(Text::SettingsImportAppearance)) : QString();
    if (path.isEmpty()) {
        // Cancelling the dialog changes nothing.
        return;
    }
    readFile(path);
}

int AirImportPage::screenLongest() const
{
    const QWindow* const handle = window() ? window()->windowHandle() : nullptr;
    QScreen* const screen = handle ? handle->screen() : QGuiApplication::primaryScreen();
    if (!screen) {
        return AirTokens::Backgrounds::photoLongestSide;
    }
    const QSize pixels = screen->size() * screen->devicePixelRatio();
    return std::max(pixels.width(), pixels.height());
}

void AirImportPage::readFile(const QString& path)
{
    previewing = false;
    refusal.clear();
    reading = true;
    const quint64 at = ++round;
    const int longest = screenLongest();
    auto* const watcher = new QFutureWatcher<FileWork>(this);
    connect(watcher, &QFutureWatcher<FileWork>::finished, this, [this, watcher, at] {
        watcher->deleteLater();
        if (at != round) {
            return;
        }
        reading = false;
        const FileWork work = watcher->result();
        if (!work.read.ok) {
            // The code and the step: never the path.
            qDebug() << "Import appearance: a file was refused:" << work.read.code << work.read.detail;
            refuse(work.read.code);
            emit settled();
            return;
        }
        travelled = work.picture;
        travelledSamples = work.samples;
        previewLook(work.read.look);
        emit settled();
    });
    // Off the main thread: the size first, then the rest in the reference's order; a picture that travelled is
    // decoded here, at the size this screen keeps it at, and one that does not decode refuses the file.
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [path, longest] {
        FileWork work;
        work.read = Exchange::readFile(path);
        if (work.read.ok && !work.read.picture.isEmpty()) {
            Air::Photo::Step step = Air::Photo::Step::None;
            work.picture = Air::Photo::decode(work.read.picture, longest, &step);
            if (work.picture.isNull()) {
                work.read = Exchange::Read();
                work.read.code = QLatin1String(Exchange::photo);
                work.read.detail = QStringLiteral("decode");
                return work;
            }
            work.samples = Air::Photo::pictureSamples(work.picture);
        }
        return work;
    }));
    showState();
}

void AirImportPage::refuse(const QString& code)
{
    previewing = false;
    refusal = AirStrings::text(refusalWords(code));
    showState();
}

void AirImportPage::importPasted()
{
    if (reading || writing) {
        return;
    }
    QString word;
    Links::findLink(field->text(), &word);
    refusal.clear();
    if (word.isEmpty()) {
        // No link of ours in the text: said here, by the words of a link that is not ours.
        refusal = AirStrings::text(Text::LinkNotKhandaq);
        showState();
        return;
    }
    if (!Exchange::isAppearanceLink(word)) {
        // A person's or a group's link, or one of ours refused before its kind: the router shows what it is.
        emit linkOpened(word);
        showState();
        return;
    }
    const Exchange::Read read = Exchange::readLink(word);
    if (!read.ok) {
        qDebug() << "Import appearance: a link was refused:" << read.code << read.detail;
        emit linkRefused(Exchange::linkMessageOf(read.code));
        showState();
        return;
    }
    travelled = QImage();
    travelledSamples.clear();
    previewLook(read.look);
}

void AirImportPage::takeCode(const Air::QrOutcome& outcome)
{
    using Kind = Air::QrOutcome::Kind;
    if (reading || writing || outcome.kind == Kind::Cancelled) {
        showState();
        return;
    }
    if (!outcome.text.isEmpty()) {
        // A link of ours, as if pasted: an appearance's opens the preview, a person's or a group's goes to the
        // router, a refused one to the link's error screen.
        field->setText(outcome.text);
        importPasted();
        showState();
        return;
    }
    const bool notALink = outcome.kind == Kind::Id || outcome.kind == Kind::Key || outcome.kind == Kind::NotKhandaq;
    refusal = notALink ? AirStrings::text(Text::LinkNotKhandaq) : AirQrButton::wordsFor(outcome.kind);
    showState();
}

void AirImportPage::previewLook(const Exchange::Look& look)
{
    current = look;
    previewing = true;
    refusal.clear();
    warnings->clearKept();
    const QJsonObject colours = current.value(QStringLiteral("custom")).toObject();
    custom = current.value(QStringLiteral("theme")).toString() == QLatin1String("custom") && !colours.isEmpty();
    base = AirStyle::themeOf(custom ? colours.value(QStringLiteral("base")).toString()
                                    : current.value(QStringLiteral("theme")).toString());
    lightColours = custom ? coloursOfSide(colours, false) : Derive::Colours();
    darkColours = custom ? coloursOfSide(colours, true) : Derive::Colours();
    keptPicture = QImage();
    kept = Exchange::photoKept(current) ? settings.getDrawnChatWallpaper() : Wallpaper::Entry();
    derive();
    if (kept.kind == Wallpaper::Kind::Photo) {
        readKeptPicture();
    }
}

void AirImportPage::readKeptPicture()
{
    const QString path = settings.getWallpaperPhotoPath(kept.photo);
    const int longest = screenLongest();
    const quint64 at = round;
    auto* const watcher = new QFutureWatcher<PictureWork>(this);
    connect(watcher, &QFutureWatcher<PictureWork>::finished, this, [this, watcher, at] {
        watcher->deleteLater();
        if (at != round || !previewing) {
            return;
        }
        keptPicture = watcher->result().picture;
        derive();
    });
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [path, longest] {
        PictureWork work;
        work.picture = Air::Photo::fitted(path, longest);
        return work;
    }));
}

void AirImportPage::choose(bool darkSide, Derive::Seed seed, QRgb colour)
{
    (darkSide ? darkColours : lightColours)[static_cast<size_t>(seed)] = colour;
    current.insert(QStringLiteral("custom"),
                   customOf(QLatin1String(AirTokens::themeIds[static_cast<int>(base)]), lightColours, darkColours));
}

void AirImportPage::derive()
{
    if (!previewing) {
        showState();
        return;
    }
    const QString mode = current.value(QStringLiteral("mode")).toString();
    const bool drawnDark =
        mode == QLatin1String("dark") || (mode == QLatin1String("system") && systemDark && systemDark());
    const AirTokens::Side nightSide =
        current.value(QStringLiteral("black")).toBool() ? AirTokens::Side::Black : AirTokens::Side::Dark;
    if (custom) {
        light = Derive::customPalette(base, lightColours, AirTokens::Side::Light);
        night = Derive::customPalette(base, darkColours, nightSide);
    } else {
        light = Derive::Custom();
        light.palette = authoredPalette(base, AirTokens::Side::Light);
        night = Derive::Custom();
        night.palette = authoredPalette(base, nightSide);
    }
    Wallpaper::Entry wallpaper = wallpaperOf(current.value(QStringLiteral("background")).toObject());
    QImage picture = travelled;
    if (Exchange::photoKept(current)) {
        wallpaper = kept;
        picture = keptPicture;
    }
    const QJsonValue density = current.value(QStringLiteral("density"));
    const bool compact = density.isString() ? density.toString() == QLatin1String("compact")
                                            : settings.getCompactLayout();
    previewView->setLook(current, drawnDark ? night.palette : light.palette, drawnDark, wallpaper, picture, compact);
    warnings->setState(light, night, lightColours, darkColours);
    showState();
}

bool AirImportPage::applyWaits() const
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

void AirImportPage::apply()
{
    if (!previewing || applyWaits() || writing || reading) {
        return;
    }
    const Exchange::Look chosen = current;
    if (!Exchange::photoTravelled(chosen)) {
        if (!settings.applyAppearanceLook(chosen, QString(), QJsonArray(), QByteArray())) {
            qWarning() << "Import appearance: the appearance could not be written";
            return;
        }
        emit settled();
        emit applied();
        return;
    }
    // A photo that travelled: encoded again the stage 3 way off the main thread, then written under a new id.
    writing = true;
    const quint64 at = ++round;
    const QImage picture = travelled;
    auto* const watcher = new QFutureWatcher<PictureWork>(this);
    connect(watcher, &QFutureWatcher<PictureWork>::finished, this, [this, watcher, at, chosen] {
        watcher->deleteLater();
        if (at != round) {
            return;
        }
        writing = false;
        const QByteArray file = watcher->result().file;
        QJsonArray samples;
        for (const QRgb sample : travelledSamples) {
            samples.append(hexOf(sample));
        }
        if (file.isEmpty()
            || !settings.applyAppearanceLook(chosen, Air::Photo::newId(), samples, file)) {
            qWarning() << "Import appearance: the photo could not be written," << file.size() << "bytes";
            showState();
            emit settled();
            return;
        }
        emit settled();
        emit applied();
    });
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [picture] {
        PictureWork work;
        work.file = Air::Photo::encode(picture);
        return work;
    }));
    showState();
}

bool AirImportPage::isPreviewing() const
{
    return previewing;
}

bool AirImportPage::isBusy() const
{
    return reading || writing;
}

Exchange::Look AirImportPage::look() const
{
    return current;
}

QString AirImportPage::refusalText() const
{
    return refusal;
}

QStringList AirImportPage::warningLines() const
{
    return previewing ? warnings->lines() : QStringList();
}

QStringList AirImportPage::noticeLines() const
{
    QStringList lines;
    if (!previewing) {
        return lines;
    }
    lines.append(AirStrings::text(Text::ExchangeReplaces));
    if (Exchange::photoKept(current)) {
        lines.append(AirStrings::text(Text::ExchangePhotoNotIncluded));
    }
    return lines;
}

AirAppearancePreview* AirImportPage::preview() const
{
    return previewView;
}

AirTextField* AirImportPage::linkField() const
{
    return field;
}

void AirImportPage::showState()
{
    ways->setVisible(!previewing);
    ring->setVisible(reading || qrButton->isReading());
    fileButton->setEnabled(!reading && !writing);
    importButton->setEnabled(!reading && !writing);
    qrButton->setEnabled(!reading && !writing);
    refusalLabel->setText(refusal);
    refusalLabel->setVisible(!refusal.isEmpty() && !previewing);
    shownPart->setVisible(previewing);
    photoLine->setVisible(previewing && Exchange::photoKept(current));
    bar->setVisible(previewing);
    const bool wait = previewing && applyWaits();
    applyButton->setEnabled(previewing && !wait && !writing);
    waits->setVisible(wait);
    applyButton->setAccessibleDescription(wait ? AirStrings::text(Text::ColoursFixFirst) : QString());
}

void AirImportPage::retranslate()
{
    back->setText(AirStrings::text(Text::SettingsBack));
    title->setText(AirStrings::text(Text::SettingsImportAppearance));
    fileButton->setText(AirStrings::text(Text::SettingsImportAction));
    pasteLabel->setText(AirStrings::text(Text::ExchangePasteLink));
    field->setAccessibleName(AirStrings::text(Text::ExchangePasteLink));
    importButton->setText(AirStrings::text(Text::SettingsImport));
    replaces->setText(AirStrings::text(Text::ExchangeReplaces));
    photoLine->setText(AirStrings::text(Text::ExchangePhotoNotIncluded));
    cancelButton->setText(AirStrings::text(Text::Cancel));
    applyButton->setText(AirStrings::text(Text::SettingsApply));
    waits->setText(AirStrings::text(Text::ColoursFixFirst));
    if (previewing) {
        derive();
    } else {
        showState();
    }
}

void AirImportPage::setMargins(const QMargins& margins)
{
    column->setContentsMargins(margins);
}

void AirImportPage::restyle()
{
    restyleLabels(this);
    if (previewing) {
        derive();
    }
    update();
}

void AirImportPage::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange) {
        update();
    }
    QWidget::changeEvent(event);
}

void AirImportPage::hideEvent(QHideEvent* event)
{
    // Leaving puts nothing in place: what was read, or is being read, goes.
    if (previewing || reading || qrButton->isReading()) {
        cancel();
    }
    QWidget::hideEvent(event);
}
