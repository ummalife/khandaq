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

#include "airsettingspage.h"

#include "src/core/core.h"
#include "src/model/air/aircallontop.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airnotifylevel.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airquickreaction.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airtypescale.h"
#include "src/model/profile/iprofileinfo.h"
#if UPDATE_CHECK_ENABLED
#include "src/net/updatecheck.h"
#endif
#include "src/persistence/history.h"
#include "src/persistence/lockerase.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/locksession.h"
#include "src/persistence/locktries.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilebackuprestore.h"
#include "src/persistence/profilefile.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/persistence/spaces.h"
#include "src/platform/capture.h"
#include "src/platform/interfacescale.h"
#include "src/platform/sendto.h"
#if !DESKTOP_NOTIFICATIONS
#include "src/platform/traynotify.h"
#endif
#include "src/widget/air/airappearanceexchange.h"
#include "src/widget/air/airautodeletemenu.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircolourspage.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airsettings.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtextpreview.h"
#include "src/widget/air/airthemecards.h"
#include "src/widget/air/airwallpaperpage.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airyou.h"
#include "src/widget/contentlayout.h"
#include "src/widget/style.h"
#include "src/widget/translator.h"

#include <tox/tox.h>

#include <QAbstractButton>
#include <QActionGroup>
#include <QApplication>
#include <QBoxLayout>
#include <QClipboard>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QGraphicsOpacityEffect>
#include <QGuiApplication>
#include <QKeyEvent>
#include <QLabel>
#include <QMenu>
#include <QPainter>
#include <QPointer>
#include <QScreen>
#include <QSaveFile>
#include <QScrollArea>
#include <QScrollBar>
#include <QSpinBox>
#include <QStackedWidget>
#include <QStandardPaths>
#include <QStyle>
#include <QSysInfo>
#include <QTextEdit>
#include <QTextStream>
#include <QUrl>
#include <QVariantAnimation>
#include <QWindow>
#include <QtMath>

#include <algorithm>
#include <iterator>
#include <memory>
#include <tuple>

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

const char roleProperty[] = "airRole";
const char colorProperty[] = "airColor";

/** The smallest and largest smiley the size field takes, in pixels. */
constexpr int smileySizeMin = 8;
constexpr int smileySizeMax = 128;
/** The longest wait before Away, in minutes: two days. */
constexpr int awayMinutesMax = 2 * 24 * 60;

std::function<QString()> words(Text text)
{
    return [text] { return AirStrings::text(text); };
}

#if UPDATE_CHECK_ENABLED
/** What the last update check found, kept on the label under Check now to be said again in
 * another language. */
const char updateTextProperty[] = "airUpdateText";
const char updateVersionProperty[] = "airUpdateVersion";

void sayUpdateResult(QLabel* result, Text text, const QString& version)
{
    result->setProperty(updateTextProperty, static_cast<int>(text));
    result->setProperty(updateVersionProperty, version);
    result->setText(text == Text::SettingsUpdateAvailable ? AirStrings::text(text).arg(version)
                                                          : AirStrings::text(text));
    // Hidden until there is something to say, so that it leaves no gap under the buttons.
    result->show();
}
#endif

/** The names of the sections, in the order of AirSettingsPage::Section. */
const char* const sectionNames[] = {"appearance", "notifications", "sounds",  "privacy",
                                    "chats",      "data",          "calls",   "transfer",
                                    "network",    "window",        "help",    "about"};
constexpr int sectionCount = static_cast<int>(sizeof(sectionNames) / sizeof(sectionNames[0]));

/** Where Help's FAQ opens: the questions and answers of the website, as on the phones. */
const char faqUrl[] = "https://khandaq.org/#questions";

/** The version of toxcore this build runs, as About shows it and Report a problem names it. */
QString toxcoreVersion()
{
    return QStringLiteral("%1.%2.%3")
        .arg(tox_version_major())
        .arg(tox_version_minor())
        .arg(tox_version_patch());
}

/** The file the app writes its log to, as the old Advanced tab read it. */
QString logPath(Settings& settings)
{
    return settings.getPaths().getAppCacheDirPath() + QStringLiteral("khandaq.log");
}

/** The words of "%1 MB" round its number: what stands before it and what after it. */
QPair<QString, QString> aroundNumber(const QString& pattern)
{
    const int at = pattern.indexOf(QStringLiteral("%1"));
    if (at < 0) {
        return {QString(), QLatin1Char(' ') + pattern};
    }
    return {pattern.left(at), pattern.mid(at + 2)};
}

/**
 * The width text takes in font, rounded up: a width rounded down leaves the text a fraction of a
 * pixel short of its room, and the last letters go under an ellipsis.
 */
int textWidth(const QFont& font, const QString& text)
{
    return qCeil(QFontMetricsF(font).horizontalAdvance(text));
}

/**
 * Makes menu a list of choices of which one is taken: the taken one is marked in the way of the
 * style (a check or a radio dot), and a list longer than the screen scrolls in every style.
 */
QActionGroup* choiceGroup(QMenu& menu)
{
    AirPaint::scrollWhenLong(menu);
    auto* const group = new QActionGroup(&menu);
    group->setExclusive(true);
    return group;
}

/** Whether system notifications can show here: through snorenotify, or the tray icon carries them. */
bool trayCarriesNotifications(const Settings& settings)
{
#if DESKTOP_NOTIFICATIONS
    std::ignore = settings;
    return true;
#else
    return settings.getShowSystemTray() && TrayNotify::systemCarries();
#endif
}

/**
 * Puts its items side by side while they fit in the width, and one under another when they do not,
 * so no row of a section runs past the edge of a narrow pane. Side by side, the words of a row take
 * the room its control leaves; one under another, the words take the whole width and every other
 * item keeps to its own width at the start edge.
 */
class FitLayout : public QLayout
{
public:
    enum class Kind
    {
        /** The words of a row first, its control at the end. */
        Row,
        /** Buttons one after another from the start edge. */
        Buttons,
    };

    FitLayout(Kind kind_, int across_, int down_, QWidget* parent = nullptr)
        : QLayout(parent)
        , kind{kind_}
        , across{across_}
        , down{down_}
    {
        setContentsMargins(0, 0, 0, 0);
    }

    ~FitLayout() override
    {
        // Spelled out: in a destructor the call goes to this class's takeAt in any case.
        while (QLayoutItem* const item = FitLayout::takeAt(0)) {
            delete item;
        }
    }

    FitLayout(const FitLayout&) = delete;
    FitLayout& operator=(const FitLayout&) = delete;

    /** The words of a row: a layout of labels, which wrap when the room is short. */
    void addWords(QLayout* words)
    {
        addChildLayout(words);
        addItem(words);
    }

    void addItem(QLayoutItem* item) override
    {
        items.append(item);
        invalidate();
    }

    int count() const override
    {
        return items.size();
    }

    QLayoutItem* itemAt(int index) const override
    {
        return items.value(index);
    }

    QLayoutItem* takeAt(int index) override
    {
        if (index < 0 || index >= items.size()) {
            return nullptr;
        }
        QLayoutItem* const item = items.takeAt(index);
        invalidate();
        return item;
    }

    Qt::Orientations expandingDirections() const override
    {
        return kind == Kind::Row ? Qt::Horizontal : Qt::Orientations();
    }

    bool hasHeightForWidth() const override
    {
        return true;
    }

    int heightForWidth(int width) const override
    {
        return arrange(QRect(0, 0, width, 0), false);
    }

    /** Side by side. */
    QSize sizeHint() const override
    {
        const QList<QLayoutItem*> shown = shownItems();
        int width = across * std::max(0, shown.size() - 1);
        int height = 0;
        for (QLayoutItem* const item : shown) {
            const QSize hint = item->sizeHint();
            width += hint.width();
            height = std::max(height, hint.height());
        }
        return withMargins(QSize(width, height));
    }

    /** One under another: as wide as the widest item at its least. */
    QSize minimumSize() const override
    {
        int width = 0;
        int height = 0;
        for (QLayoutItem* const item : shownItems()) {
            const QSize least = item->minimumSize();
            width = std::max(width, least.width());
            height = std::max(height, least.height());
        }
        return withMargins(QSize(width, height));
    }

    void setGeometry(const QRect& rect) override
    {
        QLayout::setGeometry(rect);
        arrange(rect, true);
    }

private:
    QList<QLayoutItem*> shownItems() const
    {
        QList<QLayoutItem*> shown;
        for (QLayoutItem* const item : items) {
            if (!item->isEmpty()) {
                shown.append(item);
            }
        }
        return shown;
    }

    QSize withMargins(const QSize& size) const
    {
        const QMargins margins = contentsMargins();
        return size + QSize(margins.left() + margins.right(), margins.top() + margins.bottom());
    }

    static int heightAt(QLayoutItem* item, int width)
    {
        return item->hasHeightForWidth() ? item->heightForWidth(width) : item->sizeHint().height();
    }

    /** Places the items in rect when apply is set; returns the height they take there. */
    int arrange(const QRect& rect, bool apply) const
    {
        const QList<QLayoutItem*> shown = shownItems();
        if (shown.isEmpty()) {
            return 0;
        }
        const QMargins margins = contentsMargins();
        const QRect area = rect.marginsRemoved(margins);
        const QWidget* const owner = parentWidget();
        const Qt::LayoutDirection direction =
            owner ? owner->layoutDirection() : QApplication::layoutDirection();
        const auto place = [apply, direction, &area](QLayoutItem* item, const QRect& box) {
            if (apply) {
                item->setGeometry(QStyle::visualRect(direction, area, box));
            }
        };
        const bool row = kind == Kind::Row;
        const int count = shown.size();
        std::vector<int> widths;
        int needed = across * (count - 1);
        int others = 0;
        for (int index = 0; index < count; ++index) {
            const int width = shown[index]->sizeHint().width();
            widths.push_back(width);
            const bool words = row && index == 0;
            needed += words ? shown[index]->minimumSize().width() : width;
            others += words ? 0 : width + across;
        }
        int height = 0;
        if (needed <= area.width()) {
            if (row) {
                widths[0] = area.width() - others;
            }
            std::vector<int> heights;
            for (int index = 0; index < count; ++index) {
                heights.push_back(heightAt(shown[index], widths[index]));
                height = std::max(height, heights.back());
            }
            int x = area.left();
            for (int index = 0; index < count; ++index) {
                place(shown[index], QRect(x, area.top() + (height - heights[index]) / 2,
                                          widths[index], heights[index]));
                x += widths[index] + across;
            }
        } else {
            int y = area.top();
            for (int index = 0; index < count; ++index) {
                QLayoutItem* const item = shown[index];
                const int width = row && index == 0
                                      ? area.width()
                                      : std::max(item->minimumSize().width(),
                                                 std::min(item->sizeHint().width(), area.width()));
                const int itemHeight = heightAt(item, width);
                place(item, QRect(area.left(), y, width, itemHeight));
                y += itemHeight + down;
            }
            height = y - down - area.top();
        }
        return height + margins.top() + margins.bottom();
    }

    QList<QLayoutItem*> items;
    Kind kind;
    int across;
    int down;
};

/**
 * KHANDAQ (task 16, stage 2b, part 2): the bar of a theme previewed, on the raised ground, over the
 * bottom of Appearance.
 */
class PreviewBar : public QWidget
{
public:
    explicit PreviewBar(QWidget* parent)
        : QWidget(parent)
    {
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.fillRect(rect(), air().color(Color::Raised));
    }
};

/** A section in the column on the start side: the chosen one stands on the selected ground. */
class NavButton : public QAbstractButton
{
public:
    explicit NavButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCheckable(true);
        setAutoExclusive(true);
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setAttribute(Qt::WA_Hover);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        QFont font = air().font(TextRole::Label);
        font.setWeight(QFont::DemiBold);
        return QSize(textWidth(font, text()) + 2 * Space::s12, Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box(rect());
        if (isChecked() || underMouse()) {
            painter.setPen(Qt::NoPen);
            painter.setBrush(air().color(isChecked() ? Color::Selected : Color::Sunken));
            painter.drawRoundedRect(box, Radius::control, Radius::control);
        }
        QFont font = air().font(TextRole::Label);
        if (isChecked()) {
            font.setWeight(QFont::DemiBold);
        }
        painter.setFont(font);
        painter.setPen(air().color(isChecked() ? Color::Ink : Color::Ink2));
        const QRect room = rect().adjusted(Space::s12, 0, -Space::s12, 0);
        const int flags = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        painter.drawText(room, flags,
                         painter.fontMetrics().elidedText(text(), Qt::ElideRight, room.width()));
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, Radius::control);
        }
    }
};

/**
 * KHANDAQ (task 19C, SET-06): a row of the list of sections that opens a menu rather than a
 * section, with what it is set to at its end: the language, as the phones have it on the first
 * screen of Settings. Its words are the text of the button; the value is also its accessible
 * description.
 */
class NavMenuButton : public QAbstractButton
{
public:
    explicit NavMenuButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setAttribute(Qt::WA_Hover);
        AirPaint::followTheme(this);
    }

    void setValue(const QString& value)
    {
        shown = value;
        setAccessibleDescription(value);
        updateGeometry();
        update();
    }

    QSize sizeHint() const override
    {
        const QFont font = air().font(TextRole::Label);
        return QSize(textWidth(font, text()) + textWidth(font, shown) + 3 * Space::s12,
                     Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box(rect());
        if (isDown() || underMouse()) {
            painter.setPen(Qt::NoPen);
            painter.setBrush(air().color(Color::Sunken));
            painter.drawRoundedRect(box, Radius::control, Radius::control);
        }
        painter.setFont(air().font(TextRole::Label));
        const QFontMetrics metrics = painter.fontMetrics();
        const QRect room = rect().adjusted(Space::s12, 0, -Space::s12, 0);
        // KHANDAQ (task 25, batch 0): the value takes all the row the words do not need, and at
        // least half of it when both do not fit; the words take the rest.
        const int wordsWidth = textWidth(painter.font(), text());
        const int valueWidth =
            std::min(textWidth(painter.font(), shown),
                     std::max(room.width() / 2, room.width() - wordsWidth - Space::s12));
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const QRect valueRoom = rtl ? QRect(room.left(), room.top(), valueWidth, room.height())
                                    : QRect(room.right() - valueWidth + 1, room.top(), valueWidth,
                                            room.height());
        const QRect wordsRoom = rtl ? room.adjusted(valueWidth + Space::s12, 0, 0, 0)
                                    : room.adjusted(0, 0, -valueWidth - Space::s12, 0);
        const int start = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        const int end = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignRight | Qt::AlignVCenter));
        painter.setPen(air().color(Color::Ink2));
        painter.drawText(wordsRoom, start,
                         metrics.elidedText(text(), Qt::ElideRight, wordsRoom.width()));
        painter.setPen(air().color(Color::Ink3));
        // A language names itself in its own script: it keeps its own direction.
        AirPaint::ownText(painter, valueRoom, end,
                          metrics.elidedText(shown, Qt::ElideRight, valueRoom.width()));
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, Radius::control);
        }
    }

private:
    QString shown;
};

/**
 * KHANDAQ (task 16, stage 2b, part 3): a row that opens a page of its own, Your colours: its words
 * at the start, its value and a chevron towards the page at the end; the row is the button.
 */
class ForwardRow : public QAbstractButton
{
public:
    ForwardRow(std::function<QString()> value_, QWidget* parent)
        : QAbstractButton(parent)
        , value{std::move(value_)}
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setAttribute(Qt::WA_Hover);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        const QFont font = air().font(TextRole::Body);
        return QSize(textWidth(font, text()) + textWidth(font, value()) + 2 * Space::s12 + Size::iconSmall,
                     Size::field);
    }

    QSize minimumSizeHint() const override
    {
        return QSize(Size::iconSmall + 2 * Space::s12, Size::field);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const QFont font = air().font(TextRole::Body);
        painter.setFont(font);
        const QFontMetrics metrics(font);
        const int chevron = Size::iconSmall;
        const QString shown = value();
        const int valueWidth = std::min(textWidth(font, shown), width() / 3);
        const QRect room = rect().adjusted(0, 0, 0, 0);
        const int end = rtl ? room.left() : room.right() + 1;
        const QRect chevronBox(rtl ? end : end - chevron, (height() - chevron) / 2, chevron, chevron);
        const QRect valueBox(rtl ? chevronBox.right() + 1 + Space::s8
                                 : chevronBox.left() - Space::s8 - valueWidth,
                             0, valueWidth, height());
        const QRect wordsBox = rtl ? QRect(valueBox.right() + 1 + Space::s12, 0,
                                           room.right() - valueBox.right() - Space::s12, height())
                                   : QRect(0, 0, valueBox.left() - Space::s12, height());
        const int start = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        const int toEnd = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignRight | Qt::AlignVCenter));
        painter.setPen(air().color(Color::Ink));
        painter.drawText(wordsBox, start, metrics.elidedText(text(), Qt::ElideRight, wordsBox.width()));
        painter.setPen(air().color(underMouse() ? Color::Ink2 : Color::Ink3));
        painter.drawText(valueBox, toEnd, metrics.elidedText(shown, Qt::ElideRight, valueBox.width()));
        // The chevron of the set points down: turned, it points towards the page, with the reading direction.
        const QPixmap icon = air().icon(QStringLiteral("chevron-down"),
                                        air().color(underMouse() ? Color::Ink : Color::Ink2),
                                        chevron, devicePixelRatioF());
        painter.save();
        painter.translate(QRectF(chevronBox).center());
        painter.rotate(rtl ? 90.0 : -90.0);
        painter.drawPixmap(QPointF(-chevron / 2.0, -chevron / 2.0), icon);
        painter.restore();
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, QRectF(rect()), Radius::control);
        }
    }

private:
    std::function<QString()> value;
};

/** The row that holds a segment: it tells the segment how much room it has. */
class SegmentLine : public QWidget
{
public:
    explicit SegmentLine(QWidget* parent)
        : QWidget(parent)
    {
    }

    AirSegment* segment = nullptr;

protected:
    void resizeEvent(QResizeEvent* event) override
    {
        if (segment) {
            segment->fitInto(width());
        }
        QWidget::resizeEvent(event);
    }
};

/** kq-input round a number field: ink round it while it has the focus. */
class InputBox : public QWidget
{
public:
    InputBox(QSpinBox* inner_, QWidget* parent)
        : QWidget(parent)
        , inner{inner_}
    {
        auto* const box = new QHBoxLayout(this);
        box->setContentsMargins(Space::s12, 0, Space::s12, 0);
        inner->setParent(this);
        box->addWidget(inner);
        inner->installEventFilter(this);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        setAttribute(Qt::WA_Hover);
        setFocusProxy(inner);
        connect(&AirStyle::instance(), &AirStyle::changed, this, [this] { restyle(); });
        restyle();
    }

    QSize sizeHint() const override
    {
        return QSize(inner->sizeHint().width() + 2 * Space::s12, Size::field);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        QColor border = air().color(Color::LineStrong);
        if (inner->hasFocus()) {
            border = air().color(Color::Ink);
        } else if (underMouse() && isEnabled()) {
            border = air().color(Color::Ink3);
        }
        const QRectF box = QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5);
        AirPaint::box(painter, box, Radius::field,
                      air().color(isEnabled() ? Color::Surface : Color::Sunken), border);
    }

    bool eventFilter(QObject* watched, QEvent* event) override
    {
        if (watched == inner
            && (event->type() == QEvent::FocusIn || event->type() == QEvent::FocusOut)) {
            update();
        }
        return QWidget::eventFilter(watched, event);
    }

    void changeEvent(QEvent* event) override
    {
        if (event->type() == QEvent::EnabledChange) {
            restyle();
        }
        QWidget::changeEvent(event);
    }

private:
    void restyle()
    {
        inner->setFont(air().font(TextRole::Body));
        const QColor ink = air().color(isEnabled() ? Color::Ink : Color::Ink3);
        // The window's legacy style sheet frames every spin box; this sheet wins over it.
        inner->setStyleSheet(
            QStringLiteral("QSpinBox { background: transparent; border: none;"
                           " padding: 0; margin: 0; color: %1;"
                           " selection-background-color: %2; selection-color: %3; }")
                .arg(ink.name(QColor::HexArgb), air().color(Color::Selected).name(QColor::HexArgb),
                     air().color(Color::Ink).name(QColor::HexArgb)));
        updateGeometry();
        update();
    }

    QSpinBox* inner;
};

/** A choice that opens a menu: its value in a field, with the chevron at the end. */
class MenuButton : public QAbstractButton
{
public:
    explicit MenuButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setAttribute(Qt::WA_Hover);
        // In a narrow pane the value is cut short, but the field keeps its chevron and a few letters.
        setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    QSize sizeHint() const override
    {
        return QSize(std::min(textWidth(air().font(TextRole::Body), text()) + chrome(),
                              Size::listColumn - Space::s64),
                     Size::field);
    }

    QSize minimumSizeHint() const override
    {
        return QSize(chrome() + Space::s32, Size::field);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF box = QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5);
        const Color border =
            isEnabled() && (isDown() || underMouse()) ? Color::Ink3 : Color::LineStrong;
        AirPaint::box(painter, box, Radius::field,
                      air().color(isEnabled() ? Color::Surface : Color::Sunken), air().color(border));
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const int chevron = Size::iconSmall;
        const int reserve = Space::s8 + chevron;
        const QRect room = rtl ? rect().adjusted(Space::s12 + reserve, 0, -Space::s12, 0)
                               : rect().adjusted(Space::s12, 0, -Space::s12 - reserve, 0);
        painter.setFont(air().font(TextRole::Body));
        painter.setPen(air().color(isEnabled() ? Color::Ink : Color::Ink3));
        const int flags = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        // A language names itself in its own script: it keeps its own direction in the field.
        AirPaint::ownText(painter, room, flags,
                          painter.fontMetrics().elidedText(text(), Qt::ElideRight, room.width()));
        const QPixmap icon = air().icon(QStringLiteral("chevron-down"), air().color(Color::Ink2),
                                        chevron, devicePixelRatioF());
        const int x = rtl ? Space::s12 : width() - Space::s12 - chevron;
        painter.drawPixmap(x, (height() - chevron) / 2, icon);
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, Radius::field);
        }
    }

private:
    /** The room round the value: the padding at both ends and the chevron. */
    static int chrome()
    {
        return 2 * Space::s12 + Space::s8 + Size::iconSmall;
    }
};

/**
 * KHANDAQ (inbox #37): a few emoticons as a message shows them with a smiley set, under the choice
 * of the set, so that the sets can be told apart: the pictures of the set at the size chosen, and
 * as text what the set leaves as text (the typed smileys in the ASCII sets, the emoji the classic
 * set has no picture of).
 */
class SmileySample : public QWidget
{
public:
    explicit SmileySample(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("settingsSmileySample"));
        setContentsMargins(0, Space::s4, 0, 0);
        setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    /** Two typed smileys, which the ASCII sets leave as text, and four emoji. */
    static const QStringList& emoticons()
    {
        static const QStringList sample{QStringLiteral(":)"), QStringLiteral(";)"),
                                        QStringLiteral("😃"), QStringLiteral("😂"),
                                        QStringLiteral("😎"), QStringLiteral("👍")};
        return sample;
    }

    /** The sample as the set of filename draws it: its pictures size by size, its text in font. */
    void setSet(const QString& filename, int size, const QFont& font)
    {
        if (filename != shownSet || icons.isEmpty()) {
            shownSet = filename;
            const QHash<QString, QString> pictures = SmileyPack::picturesOf(filename, emoticons());
            icons.clear();
            for (const QString& emoticon : emoticons()) {
                const auto picture = pictures.constFind(emoticon);
                icons.append(picture == pictures.constEnd() ? QIcon() : QIcon(picture.value()));
            }
        }
        pictureSize = size;
        textFont = font;
        updateGeometry();
        update();
    }

    QSize sizeHint() const override
    {
        int width = 0;
        for (int index = 0; index < emoticons().size(); ++index) {
            width += pieceWidth(index) + (index > 0 ? Space::s8 : 0);
        }
        return withMargins(QSize(width, lineHeight()));
    }

    QSize minimumSizeHint() const override
    {
        return withMargins(QSize(pieceWidth(0), lineHeight()));
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        // Dimmed with its row while smileys are off.
        painter.setOpacity(isEnabled() ? 1.0 : 0.4);
        painter.setFont(textFont);
        painter.setPen(air().color(Color::Ink));
        const QRect area = contentsRect();
        int x = area.left();
        for (int index = 0; index < emoticons().size(); ++index) {
            const int width = pieceWidth(index);
            // What does not fit, in a narrow pane or at a big size, is left out, not cut.
            if (x + width > area.left() + area.width()) {
                break;
            }
            const QRect piece = QStyle::visualRect(layoutDirection(), area,
                                                   QRect(x, area.top(), width, area.height()));
            const QIcon icon = icons.value(index);
            if (icon.isNull()) {
                painter.drawText(piece, Qt::AlignCenter, emoticons().at(index));
            } else {
                const int top = piece.top() + (piece.height() - pictureSize) / 2;
                icon.paint(&painter, QRect(piece.left(), top, pictureSize, pictureSize));
            }
            x += width + Space::s8;
        }
    }

    void changeEvent(QEvent* event) override
    {
        if (event->type() == QEvent::EnabledChange) {
            update();
        }
        QWidget::changeEvent(event);
    }

private:
    int pieceWidth(int index) const
    {
        return icons.value(index).isNull() ? textWidth(textFont, emoticons().at(index))
                                           : pictureSize;
    }

    int lineHeight() const
    {
        return std::max(pictureSize, QFontMetrics(textFont).height());
    }

    /** QSize::grownBy() came in Qt 5.14; the Windows build has Qt 5.12. */
    QSize withMargins(const QSize& size) const
    {
        const QMargins margins = contentsMargins();
        return size + QSize(margins.left() + margins.right(), margins.top() + margins.bottom());
    }

    QString shownSet;
    QVector<QIcon> icons;
    int pictureSize = 0;
    QFont textFont;
};

/**
 * The still dot before the state of the node: green while messages leave, the grey of waiting
 * while the node looks for the network, red only when there is no network. It is as high as the
 * first line of the title beside it, so it keeps to that line when the title wraps.
 */
class StateDot : public QWidget
{
public:
    explicit StateDot(QWidget* parent)
        : QWidget(parent)
    {
        setFixedSize(Size::dot, air().lineHeight(TextRole::Heading));
        AirPaint::followTheme(this);
    }

    void setColor(Color color_)
    {
        color = color_;
        update();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(color));
        painter.drawEllipse(QRectF(0, (height() - Size::dot) / 2.0, Size::dot, Size::dot));
    }

private:
    Color color = Color::Ink3;
};

/**
 * Keeps the old form of the call devices at least as wide as its grid of labels and lists needs.
 * Its own scroller scrolls only down and holds the grid to its width, so in a narrow pane the grid
 * was squeezed until the labels were cut; now the pane scrolls sideways instead. The grid asks
 * again after a change of language, and the least width follows.
 */
class GridWidth : public QObject
{
public:
    GridWidth(QWidget* form_, QScrollArea* scroller_)
        : QObject(form_)
        , form{form_}
        , scroller{scroller_}
    {
        scroller->widget()->installEventFilter(this);
        fit();
    }

protected:
    bool eventFilter(QObject* watched, QEvent* event) override
    {
        if (event->type() == QEvent::LayoutRequest && scroller->widget() == watched) {
            fit();
        }
        return QObject::eventFilter(watched, event);
    }

private:
    void fit()
    {
        const QMargins around = form->layout() ? form->layout()->contentsMargins() : QMargins();
        form->setMinimumWidth(scroller->widget()->minimumSizeHint().width()
                              + scroller->verticalScrollBar()->sizeHint().width()
                              + 2 * scroller->frameWidth() + around.left() + around.right());
    }

    QWidget* form;
    QScrollArea* scroller;
};

/** KHANDAQ (task 18, D6): a level of notifications as Settings names it. */
QString notifyLevelName(Air::Notify::Level level)
{
    switch (level) {
    case Air::Notify::Level::Off:
        return AirStrings::text(Text::NotifyLevelOff);
    case Air::Notify::Level::NoText:
        return AirStrings::text(Text::NotifyLevelNoText);
    case Air::Notify::Level::NoSender:
        return AirStrings::text(Text::NotifyLevelNoSender);
    case Air::Notify::Level::Normal:
        break;
    }
    return AirStrings::text(Text::NotifyLevelNormal);
}
} // namespace

// ---- AirSettingsPage ----

AirSettingsPage::AirSettingsPage(Settings& settings_, Profile* profile_, IProfileInfo& profileInfo_,
                                 AirLocal& airLocal_, QWidget* callsForm, UpdateCheck* updateCheck,
                                 QWidget* parent)
    : QWidget(parent)
    , settings{settings_}
    , profile{profile_}
    , profileInfo{profileInfo_}
    , airLocal{airLocal_}
{
    setObjectName(QStringLiteral("settingsPage"));
    openMail = [](const QUrl& url) { return QDesktopServices::openUrl(url); };
    copyText = [](const QString& text) {
        QApplication::clipboard()->setText(text, QClipboard::Clipboard);
    };
    auto* const columns = new QHBoxLayout(this);
    columns->setContentsMargins(0, 0, 0, 0);
    columns->setSpacing(0);

    // The sections, on the start side, under the name of the page.
    navigation = new QWidget(this);
    navigation->setObjectName(QStringLiteral("settingsSections"));
    navigationColumn = new QVBoxLayout(navigation);
    navigationColumn->setContentsMargins(Space::s16, Space::s32, Space::s16, Space::s32);
    navigationColumn->setSpacing(Space::s2);
    navigationTitle = label(TextRole::Display, Color::Ink, navigation, words(Text::Settings));
    navigationTitle->setWordWrap(false);
    navigationTitle->setContentsMargins(Space::s12, 0, Space::s12, Space::s16);
    navigationColumn->addWidget(navigationTitle);
    columns->addWidget(navigation);

    stack = new QStackedWidget(this);
    columns->addWidget(stack, 1);

    buildAppearance();
    addLanguageEntry();
    buildNotifications();
    buildSounds();
    buildPrivacy();
    buildChats();
    buildStorage();
    buildCalls(callsForm);
    buildTransfer();
    buildNetwork();
    buildWindow();
    buildHelp();
    buildAbout(updateCheck);
    navigationColumn->addStretch(1);
    wordings.push_back(
        [this] { navigation->setAccessibleName(AirStrings::text(Text::SettingsSections)); });

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirSettingsPage::restyle);
    Translator::registerHandler(std::bind(&AirSettingsPage::retranslate, this), this);
    restyle();
    retranslate();
    refresh();
    alignLabels();
    showSection(Section::Appearance);
}

AirSettingsPage::~AirSettingsPage()
{
    Translator::unregister(this);
    // A theme previewed never outlives the page: the next profile opens in its own. No cross-fade:
    // the page that showed it is going.
    AirStyle::instance().endPreview(false);
}

AirSettingsPage::Page& AirSettingsPage::addPage(Section section, Text title)
{
    const QLatin1String name(sectionNames[static_cast<int>(section)]);
    Page page;
    page.section = section;
    page.title = title;

    auto* const button = new NavButton(navigation);
    button->setObjectName(QStringLiteral("settingsSection_") + name);
    button->installEventFilter(this);
    page.button = button;
    navigationColumn->addWidget(button);
    connect(button, &QAbstractButton::clicked, this, [this, section] { showSection(section); });
    wordings.push_back([button, title] { button->setText(AirStrings::text(title)); });

    makePane(page, name);
    page.column->addWidget(label(TextRole::Heading, Color::Ink, page.content, words(title)));
    // KHANDAQ (task 18, D8): in the second space a change of a setting of the computer lasts until it is locked, as the
    // global settings, which the main space reads, are not written there; said under each title.
    if (inSpace()) {
        QLabel* const spaceNote = note(page.column, words(Text::LockSpaceSettingsNote));
        spaceNote->setObjectName(QStringLiteral("settingsSpaceNote_") + name);
        spaceNote->setMaximumWidth(Size::textMeasure);
    }
    pages.push_back(page);
    return pages.back();
}

void AirSettingsPage::makePane(Page& page, const QString& name)
{
    page.scroller = new QScrollArea(stack);
    page.scroller->setObjectName(QStringLiteral("settingsPane_") + name);
    page.scroller->setFrameShape(QFrame::NoFrame);
    page.scroller->setWidgetResizable(true);
    page.scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    // Tab stops on the controls of the section, which the pane brings into view, not on the pane.
    page.scroller->setFocusPolicy(Qt::NoFocus);
    page.content = new QWidget(page.scroller);
    page.column = new QVBoxLayout(page.content);
    page.column->setSpacing(Space::s32);
    page.scroller->setWidget(page.content);
    stack->addWidget(page.scroller);
}

AirSettingsPage::Page& AirSettingsPage::addSubPage(Section section, const QString& name, Text title)
{
    Page page;
    page.section = section;
    page.title = title;
    makePane(page, name);
    // Back, then the title, as Your colours has them.
    auto* const back = new AirButton(AirButton::Kind::Plain, page.content);
    back->setObjectName(QStringLiteral("settingsBack_") + name);
    wordings.push_back([back] { back->setText(AirStrings::text(Text::SettingsBack)); });
    connect(back, &AirButton::clicked, this, [this, section] { closeSubPage(section); });
    page.button = back;
    auto* const top = new QVBoxLayout();
    top->setSpacing(Space::s12);
    top->addWidget(back, 0, Qt::AlignLeading);
    top->addWidget(label(TextRole::Heading, Color::Ink, page.content, words(title)));
    page.column->addLayout(top);
    // In the second space, as under the title of each section (addPage).
    if (inSpace()) {
        QLabel* const spaceNote = note(page.column, words(Text::LockSpaceSettingsNote));
        spaceNote->setObjectName(QStringLiteral("settingsSpaceNote_") + name);
        spaceNote->setMaximumWidth(Size::textMeasure);
    }
    subPages.push_back(page);
    return subPages.back();
}

void AirSettingsPage::openSubPage(QScrollArea* pane)
{
    stack->setCurrentWidget(pane);
    pane->verticalScrollBar()->setValue(0);
    refresh();
    if (isVisible()) {
        slideIn(pane, true);
    }
}

void AirSettingsPage::closeSubPage(Section section)
{
    for (const Page& page : pages) {
        if (page.section == section) {
            stack->setCurrentWidget(page.scroller);
            if (isVisible()) {
                slideIn(page.scroller, false);
            }
        }
    }
    refresh();
}

QWidget* AirSettingsPage::forwardRow(QVBoxLayout* rows, const Words& title, const Words& value, QScrollArea* pane,
                                     const QString& name)
{
    auto* const made = new ForwardRow(value ? value : Words([] { return QString(); }), rows->parentWidget());
    made->setObjectName(name);
    rows->addWidget(made);
    wordings.push_back([made, title] {
        made->setText(title());
        made->setAccessibleName(made->text());
        made->updateGeometry();
    });
    readers.push_back([made, value] {
        made->setAccessibleDescription(value ? value() : QString());
        made->updateGeometry();
        made->update();
    });
    connect(made, &QAbstractButton::clicked, this, [this, pane] { openSubPage(pane); });
    return made;
}

QVBoxLayout* AirSettingsPage::group(Page& page, const Words& title, const QString& name)
{
    // The rows keep to the measure of text; on a wide window the rest stays empty at the end.
    auto* const holder = new QWidget(page.content);
    holder->setObjectName(QStringLiteral("settingsGroup_") + name);
    holder->setMaximumWidth(Size::textMeasure);
    auto* const box = new QVBoxLayout(holder);
    box->setContentsMargins(0, 0, 0, 0);
    box->setSpacing(Space::s12);
    if (title) {
        box->addWidget(label(TextRole::Label, Color::Ink3, holder, title));
    }
    auto* const rows = new QVBoxLayout();
    rows->setSpacing(Space::s16);
    box->addLayout(rows);
    auto* const measure = new QHBoxLayout();
    measure->setContentsMargins(0, 0, 0, 0);
    measure->addWidget(holder, 1);
    measure->addStretch(0);
    page.column->addLayout(measure);
    return rows;
}

QLabel* AirSettingsPage::label(TextRole role, Color color, QWidget* parent, const Words& text)
{
    auto* const made = new QLabel(parent);
    made->setTextFormat(Qt::PlainText);
    made->setWordWrap(true);
    made->setProperty(roleProperty, static_cast<int>(role));
    made->setProperty(colorProperty, static_cast<int>(color));
    made->setFont(air().font(role));
    AirPaint::textColor(made, air().color(color));
    if (text) {
        wordings.push_back([made, text] { made->setText(text()); });
    }
    return made;
}

QWidget* AirSettingsPage::row(QVBoxLayout* rows, const Words& title, const Words& detail,
                              QWidget* control, QWidget* below)
{
    QWidget* const parent = rows->parentWidget() ? rows->parentWidget() : this;
    auto* const line = new QWidget(parent);
    // The control stands at the end of the row, or under the words when the pane is too narrow.
    auto* const box = new FitLayout(FitLayout::Kind::Row, Space::s16, Space::s8, line);
    auto* const textColumn = new QVBoxLayout();
    textColumn->setSpacing(Space::s2);
    QLabel* const titleLabel = label(TextRole::Body, Color::Ink, line, title);
    textColumn->addWidget(titleLabel);
    if (detail) {
        // Said only where the row has a consequence; empty, the line goes.
        QLabel* const detailLabel = label(TextRole::Caption, Color::Ink3, line, nullptr);
        textColumn->addWidget(detailLabel);
        details.emplace_back(detailLabel, detail);
    }
    if (below) {
        below->setParent(line);
        textColumn->addWidget(below);
    }
    box->addWords(textColumn);
    if (control) {
        control->setParent(line);
        box->addWidget(control);
        titleLabel->setBuddy(control);
    }
    rows->addWidget(line);
    return line;
}

AirSwitch* AirSettingsPage::switchRow(QVBoxLayout* rows, const Words& title, const Words& detail,
                                      const std::function<bool()>& read,
                                      const std::function<void(bool)>& write,
                                      const std::function<bool()>& enabled)
{
    auto* const toggle = new AirSwitch(this);
    QWidget* const line = row(rows, title, detail, toggle);
    wordings.push_back([toggle, title] { toggle->setAccessibleName(title()); });
    readers.push_back([toggle, read] { toggle->setChecked(read()); });
    connect(toggle, &AirSwitch::clicked, this, [this, write](bool checked) {
        write(checked);
        refreshStates();
    });
    if (enabled) {
        enablers.push_back([line, enabled] { line->setEnabled(enabled()); });
    }
    return toggle;
}

QWidget* AirSettingsPage::menuRow(QVBoxLayout* rows, const Words& title, const Words& value,
                                  const std::function<void(QWidget* anchor)>& open,
                                  const Words& detail, QWidget* below)
{
    auto* const button = new MenuButton(this);
    QWidget* const line = row(rows, title, detail, button, below);
    readers.push_back([button, value] {
        button->setText(value());
        button->updateGeometry();
    });
    wordings.push_back([button, title, value] {
        button->setAccessibleName(title());
        button->setText(value());
        button->updateGeometry();
    });
    connect(button, &QAbstractButton::clicked, this, [button, open] { open(button); });
    return line;
}

QWidget* AirSettingsPage::segmentRow(QVBoxLayout* rows, const Words& title,
                                     const std::vector<Words>& choices,
                                     const std::function<int()>& read,
                                     const std::function<void(int)>& write)
{
    QWidget* const parent = rows->parentWidget() ? rows->parentWidget() : this;
    auto* const line = new SegmentLine(parent);
    auto* const box = new QVBoxLayout(line);
    box->setContentsMargins(0, 0, 0, 0);
    box->setSpacing(Space::s8);
    box->addWidget(label(TextRole::Body, Color::Ink, line, title));
    auto* const segment = new AirSegment(line);
    line->segment = segment;
    segment->setChoices(static_cast<int>(choices.size()), [this, write](int index) {
        write(index);
        refreshStates();
    });
    box->addWidget(segment, 0, Qt::AlignLeading);
    wordings.push_back([segment, choices, title] {
        QStringList texts;
        for (const Words& choice : choices) {
            texts.append(choice());
        }
        segment->setTexts(texts);
        segment->setAccessibleName(title());
    });
    readers.push_back([segment, read] { segment->setCurrent(read()); });
    rows->addWidget(line);
    return line;
}

QLabel* AirSettingsPage::note(QVBoxLayout* rows, const Words& text)
{
    QWidget* const parent = rows->parentWidget() ? rows->parentWidget() : this;
    QLabel* const made = label(TextRole::Caption, Color::Ink3, parent, text);
    rows->addWidget(made);
    return made;
}

QWidget* AirSettingsPage::numberRow(QVBoxLayout* rows, const Words& title, const Words& pattern,
                                    const QString& name, int minimum, int maximum,
                                    const std::function<int()>& read,
                                    const std::function<void(int)>& write, const Words& special)
{
    auto* const field = new QSpinBox(this);
    field->setObjectName(name);
    field->setButtonSymbols(QAbstractSpinBox::NoButtons);
    field->setFrame(false);
    field->setRange(minimum, maximum);
    QWidget* const line = row(rows, title, nullptr, new InputBox(field, this));
    wordings.push_back([field, title, pattern, special] {
        if (pattern) {
            const QPair<QString, QString> parts = aroundNumber(pattern());
            field->setPrefix(parts.first);
            field->setSuffix(parts.second);
        }
        if (special) {
            field->setSpecialValueText(special());
        }
        field->setAccessibleName(title());
    });
    readers.push_back([field, read] {
        const QSignalBlocker blocker(field);
        field->setValue(read());
    });
    connect(field, &QSpinBox::editingFinished, this, [field, write] { write(field->value()); });
    return line;
}

// ---- Appearance ----

void AirSettingsPage::buildAppearance()
{
    Page& page = addPage(Section::Appearance, Text::SettingsAppearance);
    appearanceScroller = page.scroller;
    QVBoxLayout* const look = group(page, nullptr, QStringLiteral("look"));
    // KHANDAQ (task 16, stage 2b, part 2): Match system, Light and Dark are the Mode; Theme names
    // the cards under it (design/DESIGN.md, "Themes on the clients").
    segmentRow(
        look, words(Text::SettingsMode),
        {words(Text::ThemeSystem), words(Text::ThemeLight), words(Text::ThemeDark)},
        [this] { return static_cast<int>(settings.getThemeMode()); },
        [this](int index) {
            // AirStyle follows the setting: the window cross-fades into the new mode, and a theme
            // previewed stays previewed.
            settings.setThemeMode(static_cast<Settings::ThemeMode>(index));
        });
    buildThemes(page);
    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Appearance): the phones' order, Message
    // size, Interface size, Font per script and Line spacing, then Chat list; the interface size and the chat list
    // stood under the theme.
    buildTextSettings(page);
    QVBoxLayout* const list = group(page, nullptr, QStringLiteral("list"));
    segmentRow(
        list, words(Text::SettingsList),
        {words(Text::SettingsListRegular), words(Text::SettingsListCompact)},
        [this] { return settings.getCompactLayout() ? 1 : 0; },
        [this](int index) { settings.setCompactLayout(index == 1); });

    // KHANDAQ (task 16, stage 5): Export appearance and Import appearance above Restore default appearance
    // (design/DESIGN.md, "Export and import, in detail"), each a page of its own.
    QVBoxLayout* const exchange = group(page, nullptr, QStringLiteral("exchange"));
    auto* const exportRow = new ForwardRow([] { return QString(); }, exchange->parentWidget());
    exportRow->setObjectName(QStringLiteral("settingsExportAppearance"));
    auto* const importRow = new ForwardRow([] { return QString(); }, exchange->parentWidget());
    importRow->setObjectName(QStringLiteral("settingsImportAppearance"));
    exchange->addWidget(exportRow);
    exchange->addWidget(importRow);
    wordings.push_back([exportRow, importRow] {
        exportRow->setText(AirStrings::text(Text::SettingsExportAppearance));
        exportRow->setAccessibleName(exportRow->text());
        exportRow->updateGeometry();
        importRow->setText(AirStrings::text(Text::SettingsImportAppearance));
        importRow->setAccessibleName(importRow->text());
        importRow->updateGeometry();
    });
    connect(exportRow, &QAbstractButton::clicked, this, &AirSettingsPage::openExport);
    connect(importRow, &QAbstractButton::clicked, this, &AirSettingsPage::openImport);
    exportPage = new AirExportPage(settings, stack);
    stack->addWidget(exportPage);
    importPage = new AirImportPage(settings, stack);
    stack->addWidget(importPage);
    exportPage->copyText = [this](const QString& text) { copyText(text); };
    wordings.push_back([this] {
        exportPage->retranslate();
        importPage->retranslate();
    });
    connect(exportPage, &AirExportPage::backRequested, this, &AirSettingsPage::closeExport);
    connect(importPage, &AirImportPage::backRequested, this, &AirSettingsPage::closeImport);
    connect(importPage, &AirImportPage::applied, this, &AirSettingsPage::closeImport);
    connect(importPage, &AirImportPage::linkOpened, this, &AirSettingsPage::linkOpened);
    connect(importPage, &AirImportPage::linkRefused, this, &AirSettingsPage::linkRefused);

    // KHANDAQ (task 16, stage 2b, part 2): Restore default appearance, at the bottom, in the
    // danger style as Restore default network settings.
    QVBoxLayout* const restore = group(page, nullptr, QStringLiteral("restoreAppearance"));
    auto* const restoreButton = new AirButton(AirButton::Kind::Danger, page.content);
    restoreButton->setObjectName(QStringLiteral("settingsRestoreAppearance"));
    restore->addWidget(restoreButton, 0, Qt::AlignLeading);
    wordings.push_back([restoreButton] {
        restoreButton->setText(AirStrings::text(Text::SettingsRestoreAppearance));
    });
    connect(restoreButton, &AirButton::clicked, this, &AirSettingsPage::askRestoreAppearance);
    previewRoom = new QWidget(page.content);
    previewRoom->setObjectName(QStringLiteral("settingsThemePreviewRoom"));
    previewRoom->hide();
    page.column->addWidget(previewRoom);
    page.column->addStretch(1);
    showThemeState();
}

void AirSettingsPage::buildThemes(Page& page)
{
    QVBoxLayout* const themes = group(page, words(Text::SettingsTheme), QStringLiteral("theme"));
    themeCards = new AirThemeCards(themes->parentWidget());
    themes->addWidget(themeCards);
    wordings.push_back([this] { themeCards->retranslate(); });
    connect(themeCards, &AirThemeCards::picked, this, &AirSettingsPage::pickTheme);
    // Only the dark side changes: Match system stays light by day.
    switchRow(
        themes, words(Text::SettingsBlackBackground), nullptr,
        [this] { return settings.getBlackBackground(); },
        [this](bool on) { settings.setBlackBackground(on); });
    // KHANDAQ (task 16, stage 2b, part 3): Your colours, On while they are the theme; a page of its own.
    auto* const colours = new ForwardRow(
        [this] {
            return settings.getAppearanceTheme() == QLatin1String("custom")
                       ? AirStrings::text(Text::SettingsYourColoursOn)
                       : QString();
        },
        themes->parentWidget());
    colours->setObjectName(QStringLiteral("settingsYourColours"));
    themes->addWidget(colours);
    wordings.push_back([colours] {
        colours->setText(AirStrings::text(Text::SettingsYourColours));
        colours->setAccessibleName(colours->text());
        colours->updateGeometry();
    });
    readers.push_back([this, colours] {
        colours->setAccessibleDescription(settings.getAppearanceTheme() == QLatin1String("custom")
                                              ? AirStrings::text(Text::SettingsYourColoursOn)
                                              : QString());
        colours->update();
    });
    connect(colours, &QAbstractButton::clicked, this, &AirSettingsPage::openColours);
    coloursPage = new AirColoursPage(settings, stack);
    stack->addWidget(coloursPage);
    wordings.push_back([this] { coloursPage->retranslate(); });
    connect(coloursPage, &AirColoursPage::backRequested, this, &AirSettingsPage::closeColours);

    // KHANDAQ (task 16, stage 3): Chat wallpaper under Your colours, its value the wallpaper of
    // every chat (design/DESIGN.md, "Chat backgrounds"); a page of its own.
    auto* const wallpaper =
        new ForwardRow([this] { return AirWallpaperPage::nameOf(settings.getDrawnChatWallpaper()); },
                       themes->parentWidget());
    wallpaper->setObjectName(QStringLiteral("settingsChatWallpaper"));
    themes->addWidget(wallpaper);
    wordings.push_back([this, wallpaper] {
        wallpaper->setText(AirStrings::text(Text::SettingsChatWallpaper));
        wallpaper->setAccessibleName(wallpaper->text());
        wallpaper->setAccessibleDescription(AirWallpaperPage::nameOf(settings.getDrawnChatWallpaper()));
        wallpaper->updateGeometry();
    });
    readers.push_back([this, wallpaper] {
        wallpaper->setAccessibleDescription(AirWallpaperPage::nameOf(settings.getDrawnChatWallpaper()));
        wallpaper->updateGeometry();
        wallpaper->update();
    });
    connect(wallpaper, &QAbstractButton::clicked, this, &AirSettingsPage::openWallpaper);
    wallpaperPage = new AirWallpaperPage(settings, stack);
    stack->addWidget(wallpaperPage);
    wordings.push_back([this] { wallpaperPage->retranslate(); });
    connect(wallpaperPage, &AirWallpaperPage::backRequested, this, &AirSettingsPage::closeWallpaper);
    connect(&settings, &Settings::chatWallpaperChanged, this, &AirSettingsPage::refresh);

    // The bar of a theme previewed, over the bottom of Appearance: Cancel at the start, Apply,
    // the primary button, at the end.
    previewBar = new PreviewBar(page.scroller);
    previewBar->setObjectName(QStringLiteral("settingsThemePreviewBar"));
    auto* const bar = new QHBoxLayout(previewBar);
    bar->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s12);
    bar->setSpacing(Space::s8);
    auto* const cancel = new AirButton(AirButton::Kind::Plain, previewBar);
    cancel->setObjectName(QStringLiteral("settingsThemeCancel"));
    auto* const apply = new AirButton(AirButton::Kind::Ink, previewBar);
    apply->setObjectName(QStringLiteral("settingsThemeApply"));
    bar->addWidget(cancel);
    bar->addStretch(1);
    bar->addWidget(apply);
    wordings.push_back([cancel, apply] {
        cancel->setText(AirStrings::text(Text::Cancel));
        apply->setText(AirStrings::text(Text::SettingsApply));
    });
    connect(cancel, &AirButton::clicked, this, &AirSettingsPage::cancelTheme);
    connect(apply, &AirButton::clicked, this, &AirSettingsPage::applyTheme);
    previewBar->hide();
    page.scroller->installEventFilter(this);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirSettingsPage::showThemeState);
}

void AirSettingsPage::pickTheme(AirTokens::Theme theme)
{
    // The card of the profile's theme puts it back: Cancel during a preview, nothing otherwise. While a person's
    // colours are the theme no card is, and the card of their base previews the theme without them.
    if (settings.getAppearanceTheme() == QLatin1String(AirTokens::themeIds[static_cast<int>(theme)])) {
        cancelTheme();
        return;
    }
    AirStyle::instance().preview(theme);
    showThemeState();
}

void AirSettingsPage::applyTheme()
{
    AirStyle& style = AirStyle::instance();
    if (!style.isPreviewing()) {
        return;
    }
    // Written first, so the end of the preview finds the theme in force and draws nothing again.
    settings.setAppearanceTheme(
        QLatin1String(AirTokens::themeIds[static_cast<int>(style.paletteTheme())]));
    style.endPreview();
    showThemeState();
}

void AirSettingsPage::cancelTheme()
{
    AirStyle::instance().endPreview();
    showThemeState();
}

void AirSettingsPage::showThemeState()
{
    if (!themeCards || !previewBar || !previewRoom) {
        return;
    }
    const AirStyle& style = AirStyle::instance();
    // While a person's colours are the theme, no card has the ring (design/DESIGN.md, "Your colours").
    if (style.paletteCustom()) {
        themeCards->clearMark();
    } else {
        themeCards->mark(style.paletteTheme());
    }
    const bool previewing = style.isPreviewing();
    previewRoom->setFixedHeight(previewBar->sizeHint().height());
    previewRoom->setVisible(previewing);
    previewBar->setVisible(previewing);
    placePreviewBar();
}

void AirSettingsPage::placePreviewBar()
{
    if (!previewBar || !appearanceScroller) {
        return;
    }
    const int height = previewBar->sizeHint().height();
    const QRect area = appearanceScroller->rect();
    previewBar->setGeometry(area.left(), area.bottom() + 1 - height, area.width(), height);
    previewBar->raise();
}

void AirSettingsPage::openColours()
{
    // The base is the theme in force, not one previewed.
    cancelTheme();
    coloursPage->open();
    stack->setCurrentWidget(coloursPage);
    if (isVisible()) {
        slideIn(coloursPage, true);
    }
}

void AirSettingsPage::closeColours()
{
    coloursPage->cancel();
    stack->setCurrentWidget(appearanceScroller);
    if (isVisible()) {
        slideIn(appearanceScroller, false);
    }
    refresh();
}

void AirSettingsPage::setHiddenMemberFinder(
    std::function<AirHiddenMembers::Who(const QString& key)> finder)
{
    if (hiddenMembers) {
        hiddenMembers->setFinder(std::move(finder));
    }
}

AirColoursPage* AirSettingsPage::yourColours() const
{
    return coloursPage;
}

void AirSettingsPage::openWallpaper()
{
    // The palette in force, not a theme previewed.
    cancelTheme();
    wallpaperPage->open();
    stack->setCurrentWidget(wallpaperPage);
    if (isVisible()) {
        slideIn(wallpaperPage, true);
    }
}

void AirSettingsPage::closeWallpaper()
{
    wallpaperPage->cancel();
    stack->setCurrentWidget(appearanceScroller);
    if (isVisible()) {
        slideIn(appearanceScroller, false);
    }
    refresh();
}

AirWallpaperPage* AirSettingsPage::chatWallpaper() const
{
    return wallpaperPage;
}

void AirSettingsPage::openExport()
{
    // What is in force, not a theme previewed.
    cancelTheme();
    exportPage->open();
    stack->setCurrentWidget(exportPage);
    if (isVisible()) {
        slideIn(exportPage, true);
    }
}

void AirSettingsPage::closeExport()
{
    stack->setCurrentWidget(appearanceScroller);
    if (isVisible()) {
        slideIn(appearanceScroller, false);
    }
    refresh();
}

void AirSettingsPage::openImport()
{
    cancelTheme();
    importPage->open();
    stack->setCurrentWidget(importPage);
    if (isVisible()) {
        slideIn(importPage, true);
    }
}

void AirSettingsPage::closeImport()
{
    importPage->cancel();
    stack->setCurrentWidget(appearanceScroller);
    if (isVisible()) {
        slideIn(appearanceScroller, false);
    }
    refresh();
}

AirExportPage* AirSettingsPage::exportAppearance() const
{
    return exportPage;
}

AirImportPage* AirSettingsPage::importAppearance() const
{
    return importPage;
}

void AirSettingsPage::previewAppearance(const QJsonObject& look)
{
    if (stack->currentWidget() != importPage) {
        showSection(Section::Appearance);
        openImport();
    }
    importPage->previewLook(look);
}

void AirSettingsPage::askRestoreAppearance()
{
    const QPointer<AirSettingsPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::SettingsRestoreAppearanceTitle),
                       AirStrings::text(Text::SettingsRestoreAppearanceMessage),
                       AirStrings::text(Text::SettingsRestoreAppearanceAction),
                       AirDialog::Verb::Danger, [self] {
                           AirSettingsPage* const page = self.data();
                           if (!page) {
                               return;
                           }
                           // A preview first goes; then what a new profile starts with, under the
                           // cross-fade where the window changes.
                           page->cancelTheme();
                           page->settings.restoreDefaultAppearance();
                           page->refresh();
                       });
}

/**
 * KHANDAQ (task 16, stage 4): the text settings of the profile over a preview of the log's own
 * entries (design/DESIGN.md, "Font settings"): the message size, XS to XL and an exact size in
 * steps of 5 %, Heavier, the line spacing, and Default. A choice is drawn at once, in the log too.
 */
void AirSettingsPage::buildTextSettings(Page& page)
{
    QVBoxLayout* const text = group(page, words(Text::SettingsMessageSize), QStringLiteral("text"));
    text->addWidget(new AirTextPreview(settings, text->parentWidget()));
    const auto change = [this](const std::function<void(AppearanceDocument::Text&)>& edit) {
        AppearanceDocument::Text chosen = settings.getMessageText();
        edit(chosen);
        settings.setMessageText(chosen);
    };
    std::vector<Words> presets;
    for (const char* name : {"XS", "S", "M", "L", "XL"}) {
        presets.push_back([name] { return QString::fromLatin1(name); });
    }
    QWidget* const sizeRow = segmentRow(
        text, words(Text::SettingsMessageSize), presets,
        [this] { return Air::TypeScale::presetOf(settings.getMessageText().messageSize); },
        [change](int index) {
            change([index](AppearanceDocument::Text& chosen) {
                chosen.messageSize = Air::TypeScale::preset(index);
            });
        });
    // The group's title says Message size over the preview already: the segment is not titled
    // again on screen, as on the phones, and a screen reader still hears its name.
    QLabel* const sizeTitle =
        sizeRow->findChild<QLabel*>(QString(), Qt::FindDirectChildrenOnly);
    if (sizeTitle) {
        sizeTitle->hide();
    }
    // XS to XL are short on the screen and said in full.
    if (AirSegment* const sizes = sizeRow->findChild<AirSegment*>()) {
        wordings.push_back([sizes] {
            const Text spoken[] = {Text::SettingsSizeXs, Text::SettingsSizeS, Text::SettingsSizeM,
                                   Text::SettingsSizeL, Text::SettingsSizeXl};
            for (int index = 0; index < Air::TypeScale::presetCount; ++index) {
                if (QAbstractButton* const choice = sizes->choice(index)) {
                    choice->setAccessibleName(AirStrings::text(spoken[index]));
                }
            }
        });
    }
    const int least = qRound(AirTokens::TypeScale::messageMin * 100);
    const int most = qRound(AirTokens::TypeScale::messageMax * 100);
    QWidget* const exactRow = numberRow(
        text, words(Text::SettingsMessageSizeExact), [] { return QStringLiteral("%1%"); },
        QStringLiteral("settingsMessageSizeExact"), least, most,
        [this] { return qRound(settings.getMessageText().messageSize * 100); },
        [change](int percent) {
            change([percent](AppearanceDocument::Text& chosen) {
                chosen.messageSize =
                    Air::TypeScale::size(percent / 100.0, Air::TypeScale::Kind::Message);
            });
        });
    const QString exactName = QStringLiteral("settingsMessageSizeExact");
    if (auto* const field = exactRow->findChild<QSpinBox*>(exactName)) {
        field->setSingleStep(qRound(AirTokens::TypeScale::messageStep * 100));
    }
    switchRow(
        text, words(Text::SettingsHeavier), nullptr,
        [this] { return settings.getMessageText().heavier; },
        [change](bool on) {
            change([on](AppearanceDocument::Text& chosen) { chosen.heavier = on; });
        });
    buildInterfaceSize(page);
    // KHANDAQ (task 16, stage 4): the face per script of people's words; our own words stay Plex.
    QVBoxLayout* const faces =
        group(page, words(Text::SettingsFontPerScript), QStringLiteral("faces"));
    const QStringList latinFaces{QStringLiteral("plex"), QStringLiteral("system")};
    const QStringList arabicFaces{QStringLiteral("plex"), QStringLiteral("naskh"),
                                  QStringLiteral("system")};
    segmentRow(
        faces, words(Text::SettingsFontLatin),
        {words(Text::SettingsFontPlex), words(Text::SettingsFontSystem)},
        [this, latinFaces] { return latinFaces.indexOf(settings.getMessageText().latin); },
        [change, latinFaces](int index) {
            change([&](AppearanceDocument::Text& chosen) { chosen.latin = latinFaces.at(index); });
        });
    segmentRow(
        faces, words(Text::SettingsFontArabic),
        {words(Text::SettingsFontPlex), words(Text::SettingsFontNaskh),
         words(Text::SettingsFontSystem)},
        [this, arabicFaces] { return arabicFaces.indexOf(settings.getMessageText().arabic); },
        [change, arabicFaces](int index) {
            change([&](AppearanceDocument::Text& chosen) {
                chosen.arabic = arabicFaces.at(index);
            });
        });
    // KHANDAQ (K5, X-2): Line spacing under its own heading after the faces, and Default, which puts the message size,
    // Heavier text, the line spacing and the faces back, after it.
    QVBoxLayout* const spacing = group(page, words(Text::SettingsLineSpacing), QStringLiteral("spacing"));
    QWidget* const spacingRow = segmentRow(
        spacing, words(Text::SettingsLineSpacing),
        {words(Text::SettingsLineCompact), words(Text::SettingsLineNormal),
         words(Text::SettingsLineRelaxed)},
        [this] { return static_cast<int>(settings.getMessageText().spacing); },
        [change](int index) {
            change([index](AppearanceDocument::Text& chosen) {
                chosen.spacing = static_cast<Air::TypeScale::Spacing>(index);
            });
        });
    // The heading says Line spacing already, as Message size does over its presets.
    if (QLabel* const spacingTitle = spacingRow->findChild<QLabel*>(QString(), Qt::FindDirectChildrenOnly)) {
        spacingTitle->hide();
    }
    auto* const reset = new AirButton(AirButton::Kind::Plain, this);
    reset->setObjectName(QStringLiteral("settingsTextDefault"));
    QWidget* const defaultRow = row(spacing, words(Text::SettingsTextDefault), nullptr, reset);
    wordings.push_back([reset] { reset->setText(AirStrings::text(Text::SettingsTextReset)); });
    enablers.push_back([this, defaultRow] {
        defaultRow->setEnabled(settings.getMessageText() != AppearanceDocument::Text());
    });
    connect(reset, &AirButton::clicked, this, [this] {
        settings.setMessageText(AppearanceDocument::Text());
        refresh();
    });
    // A choice made elsewhere (the next profile, Default) shows in the rows.
    connect(&settings, &Settings::messageTextChanged, this, &AirSettingsPage::refresh);
}

// ---- Chats ----

void AirSettingsPage::buildChats()
{
    // KHANDAQ (task 19C, SET-06 and SET-08): Group system messages, Text formatting and Colored
    // names in groups, as on the phones, then the smileys, which only the desktop draws as pictures
    // (DESIGN.md, "Settings on the phone"). They stood under Appearance, Conversations.
    Page& page = addPage(Section::Chats, Text::SettingsChats);
    QVBoxLayout* const chats = group(page, nullptr, QStringLiteral("chats"));
    switchRow(
        chats, words(Text::SettingsGroupEvents), words(Text::SettingsGroupEventsDetail),
        [this] { return settings.getShowGroupJoinLeaveMessages(); },
        [this](bool on) { settings.setShowGroupJoinLeaveMessages(on); });
    // KHANDAQ (task 19C, SET-03): Hide emoji of living beings, as on the phones.
    switchRow(
        chats, words(Text::SettingsHideLivingEmoji), words(Text::SettingsHideLivingEmojiDetail),
        [this] { return settings.getHideLivingEmoji(); },
        [this](bool on) { settings.setHideLivingEmoji(on); });
    segmentRow(
        chats, words(Text::SettingsFormatting),
        {words(Text::SettingsFormattingPlain), words(Text::SettingsFormattingMarks),
         words(Text::SettingsFormattingHidden)},
        [this] { return static_cast<int>(settings.getStylePreference()); },
        [this](int index) { settings.setStylePreference(static_cast<Settings::StyleType>(index)); });
    switchRow(
        chats, words(Text::SettingsNameColors), nullptr,
        [this] { return settings.getEnableGroupChatsColor(); },
        [this](bool on) { settings.setEnableGroupChatsColor(on); });
    // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4; PARITY-settings.md, Chats, row 6): what
    // a double click on a message puts, or Off, of this profile; Hide emoji of living beings
    // changes what it says at once.
    QWidget* const doubleClick = menuRow(
        chats, words(Text::SettingsDoubleClickReaction),
        [this] {
            const QString puts = Air::QuickReaction::value(settings.getDoubleTapReaction(),
                                                           settings.getHideLivingEmoji());
            return puts.isEmpty() ? AirStrings::text(Text::SettingsDoubleClickReactionOff) : puts;
        },
        [this](QWidget* anchor) { openDoubleClickReactionMenu(anchor); },
        words(Text::SettingsDoubleClickReactionDetail));
    doubleClick->setObjectName(QStringLiteral("settingsDoubleClickReaction"));
    connect(&settings, &Settings::hideLivingEmojiChanged, this, &AirSettingsPage::refresh);
#ifdef SPELL_CHECKING
    switchRow(
        chats, words(Text::SettingsSpelling), nullptr,
        [this] { return settings.getSpellCheckingEnabled(); },
        [this](bool on) { settings.setSpellCheckingEnabled(on); });
#endif

    QVBoxLayout* const smileys = group(page, nullptr, QStringLiteral("smileys"));
    switchRow(
        smileys, words(Text::SettingsSmileys), nullptr, [this] { return settings.getUseEmoticons(); },
        [this](bool on) { settings.setUseEmoticons(on); });
    // KHANDAQ (inbox #37): under the name of the set, a few emoticons as a message shows them.
    auto* const smileySample = new SmileySample(this);
    QWidget* const pack = menuRow(
        smileys, words(Text::SettingsSmileyPack),
        [this] {
            const QString chosen = settings.getSmileyPack();
            for (const auto& entry : SmileyPack::listSmileyPacks()) {
                if (entry.second == chosen) {
                    return entry.first;
                }
            }
            return QFileInfo(chosen).dir().dirName();
        },
        [this](QWidget* anchor) { openSmileyMenu(anchor); }, nullptr, smileySample);
    const auto showSmileySample = [this, smileySample] {
        // The font of the messages, as ChatMessage::bodyFont() makes it: the message size and
        // Heavier of the profile (task 16, stage 4).
        const AppearanceDocument::Text text = settings.getMessageText();
        smileySample->setSet(settings.getSmileyPack(), settings.getEmojiFontPointSize(),
                             air().messageFont(text.messageSize, text.heavier,
                                               InterfaceScale::inForce() / 100.0));
    };
    readers.push_back(showSmileySample);
    // The size is kept when its field is left, and the font is chosen in a dialog: neither reads
    // the page again.
    connect(&settings, &Settings::emojiFontPointSizeChanged, smileySample, showSmileySample);
    connect(&settings, &Settings::messageTextChanged, smileySample, showSmileySample);
    QWidget* const sizeRow = numberRow(
        smileys, words(Text::SettingsSmileySize), words(Text::SettingsPixels),
        QStringLiteral("settingsSmileySize"), smileySizeMin, smileySizeMax,
        [this] { return settings.getEmojiFontPointSize(); },
        [this](int pixels) { settings.setEmojiFontPointSize(pixels); });
    enablers.push_back([this, pack, sizeRow] {
        pack->setEnabled(settings.getUseEmoticons());
        sizeRow->setEnabled(settings.getUseEmoticons());
    });
    page.column->addStretch(1);
}

void AirSettingsPage::setReactionChoices(std::function<QStringList()> every,
                                         std::function<QIcon(const QString&)> pictures)
{
    reactionEvery = std::move(every);
    reactionPictures = std::move(pictures);
}

void AirSettingsPage::openDoubleClickReactionMenu(QWidget* anchor)
{
    const bool hideLiving = settings.getHideLivingEmoji();
    const QString puts = Air::QuickReaction::value(settings.getDoubleTapReaction(), hideLiving);
    const QPointer<AirSettingsPage> self(this);
    const auto keep = [self](const QString& kept) {
        if (self) {
            self->keepDoubleClickReaction(kept);
        }
    };
    auto* const popup = new AirMessagePopup(this);
    // A pick of the one marked keeps it: no reaction is taken back here.
    popup->setReactions(Air::quickReactions(hideLiving), puts, keep);
    if (reactionEvery) {
        popup->setEveryReaction(reactionEvery());
    }
    if (reactionPictures) {
        popup->setEmojiPictures(reactionPictures);
    }
    popup->setActions({AirMessagePopup::Action(
        puts.isEmpty() ? QStringLiteral("check") : QString(), 0,
        AirStrings::text(Text::SettingsDoubleClickReactionOff), false, false,
        [keep] { keep(Air::QuickReaction::off()); })});
    popup->popup(menuPoint(anchor));
}

void AirSettingsPage::keepDoubleClickReaction(const QString& kept)
{
    // Per profile, kept at once (docs/QUICK-REACTION.md 4.3, 4.4).
    settings.setDoubleTapReaction(kept);
    settings.savePersonal();
    refresh();
}

QPoint AirSettingsPage::menuPoint(QWidget* anchor) const
{
    // Under the field, from its start edge.
    const QRect field = anchor->rect();
    const QPoint start =
        layoutDirection() == Qt::RightToLeft ? field.bottomRight() : field.bottomLeft();
    return anchor->mapToGlobal(start + QPoint(0, Space::s4));
}

void AirSettingsPage::addLanguageEntry()
{
    // KHANDAQ (task 19C, SET-06): the language is a row of the list of sections, after
    // Appearance, as on the phones and in Telegram, and stands in no section; its menu opens under
    // it.
    auto* const entry = new NavMenuButton(navigation);
    entry->setObjectName(QStringLiteral("settingsLanguage"));
    languageEntry = entry;
    navigationColumn->addWidget(entry);
    const auto value = [this] {
        // KHANDAQ (task 19C, SET-07): Match system while the interface follows the system.
        return Air::followsSystemLanguage(settings.getTranslationChoice())
                   ? AirStrings::text(Text::SettingsLanguageSystem)
                   : Air::languageName(settings.getTranslation());
    };
    readers.push_back([entry, value] { entry->setValue(value()); });
    wordings.push_back([entry, value] {
        const QString title = AirStrings::text(Text::SettingsLanguage);
        entry->setText(title);
        entry->setAccessibleName(title);
        entry->setValue(value());
    });
    connect(entry, &QAbstractButton::clicked, this, [this, entry] { openLanguageMenu(entry); });
}

void AirSettingsPage::openLanguageMenu(QWidget* anchor)
{
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    // KHANDAQ (task 19C, SET-07): Match system first, then the four languages, as on the phones.
    // A language no longer offered reads as Match system.
    const QString stored = settings.getTranslationChoice();
    const QString current = Air::followsSystemLanguage(stored) ? QString() : stored;
    QAction* const system = choices->addAction(AirStrings::text(Text::SettingsLanguageSystem));
    system->setCheckable(true);
    system->setChecked(current.isEmpty());
    system->setData(QString());
    for (const QString& locale : Air::interfaceLanguages()) {
        QAction* const action = choices->addAction(Air::languageName(locale));
        action->setCheckable(true);
        action->setChecked(locale == current);
        action->setData(locale);
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    const QString choice = chosen->data().toString();
    if (choice == current) {
        return;
    }
    const QString before = settings.getTranslation();
    settings.setTranslation(choice);
    const QString locale = settings.getTranslation();
    if (locale == before) {
        // English chosen while the system speaks it, or the reverse: only the row changes.
        refresh();
        return;
    }
    // Every screen takes the new language at once, and the direction of Arabic with it, under a
    // cross-fade of the window as a new theme comes (DESIGN.md, "Settings on the phone").
    AirStyle::instance().changeUnderCrossFade([this, locale] {
        Translator::translate(locale);
        refresh();
    });
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Appearance): Interface size after Message
 * size and drawn as it is: the phones' presets from M (M, L, XL), and Exact size in steps of 5 %, here from 100 to
 * 200 % (the desktop's 175 and 200 % are kept until the owner decides; it offered 100, 110, 125, 150, 175 and 200 % in a
 * menu). XS and S are left out, as Qt 5 draws a window broken below 100 % (InterfaceScale::presets). A setting of the
 * computer, read before a profile opens and in force after a restart, as Qt takes its scale only before the
 * application object exists.
 */
void AirSettingsPage::buildInterfaceSize(Page& page)
{
    QVBoxLayout* const sizes = group(page, words(Text::SettingsInterfaceSize), QStringLiteral("sizes"));
    // The names of the presets offered: the last of XS to XL, as many as InterfaceScale offers.
    static const char* const names[] = {"XS", "S", "M", "L", "XL"};
    static const Text spoken[] = {Text::SettingsSizeXs, Text::SettingsSizeS, Text::SettingsSizeM, Text::SettingsSizeL,
                                  Text::SettingsSizeXl};
    const int offered = InterfaceScale::presets().size();
    const int first = Air::TypeScale::presetCount - offered;
    std::vector<Words> presets;
    for (int index = first; index < Air::TypeScale::presetCount; ++index) {
        const char* const name = names[index];
        presets.push_back([name] { return QString::fromLatin1(name); });
    }
    QWidget* const presetRow = segmentRow(
        sizes, words(Text::SettingsInterfaceSize), presets,
        [this] { return InterfaceScale::presetOf(settings.getInterfaceScale()); },
        [this](int index) { chooseInterfaceSize(InterfaceScale::presets().value(index, 100)); });
    presetRow->setObjectName(QStringLiteral("settingsInterfaceSize"));
    // The group's title says Interface size: the segment is not titled again on screen, and a screen reader still hears
    // its name; XS to XL are short on the screen and said in full.
    if (QLabel* const presetTitle = presetRow->findChild<QLabel*>(QString(), Qt::FindDirectChildrenOnly)) {
        presetTitle->hide();
    }
    AirSegment* const segment = presetRow->findChild<AirSegment*>();
    if (segment) {
        // Named, as the choices of Message size are not: a walk or a test picks the interface's own.
        for (int index = 0; index < offered; ++index) {
            if (QAbstractButton* const choice = segment->choice(index)) {
                choice->setObjectName(QStringLiteral("settingsInterfaceSize") + QLatin1String(names[first + index]));
            }
        }
        wordings.push_back([segment, offered, first] {
            for (int index = 0; index < offered; ++index) {
                if (QAbstractButton* const choice = segment->choice(index)) {
                    choice->setAccessibleName(AirStrings::text(spoken[first + index]));
                }
            }
        });
    }
    // Exact size, under both headings; a screen reader hears "Exact interface size" here. A number between the steps
    // goes to the nearest of them, as the phones' stepper does.
    const QString exactName = QStringLiteral("settingsInterfaceSizeExact");
    QWidget* const exactRow = numberRow(
        sizes, words(Text::SettingsMessageSizeExact), [] { return QStringLiteral("%1%"); }, exactName,
        qRound(InterfaceScale::least()), qRound(InterfaceScale::most()),
        [this] { return qRound(settings.getInterfaceScale()); },
        [this](int percent) { chooseInterfaceSize(InterfaceScale::normalized(percent)); });
    auto* const field = exactRow->findChild<QSpinBox*>(exactName);
    if (field) {
        field->setSingleStep(qRound(InterfaceScale::step()));
        wordings.push_back(
            [field] { field->setAccessibleName(AirStrings::text(Text::SettingsInterfaceSizeExact)); });
    }
    // Said while the size chosen is not the one this run started with.
    QLabel* const later = note(sizes, nullptr);
    later->setObjectName(QStringLiteral("settingsInterfaceSizeLater"));
    details.emplace_back(later, [this] {
        return InterfaceScale::same(settings.getInterfaceScale(), InterfaceScale::inForce())
                   ? QString()
                   : AirStrings::text(Text::SettingsInterfaceSizeLater);
    });
    // A size the screen of the window has no room for is not offered: the window could not be made small enough to
    // fit, and Settings might be left beyond the edge of the screen. The size chosen stays offered.
    enablers.push_back([this, segment, field] {
        const double current = settings.getInterfaceScale();
        const double largest = std::max(current, largestInterfaceSize());
        if (segment) {
            const QVector<double> percents = InterfaceScale::presets();
            for (int index = 0; index < percents.size(); ++index) {
                if (QAbstractButton* const choice = segment->choice(index)) {
                    choice->setEnabled(percents.at(index) <= largest + 0.005);
                }
            }
        }
        if (field) {
            const QSignalBlocker blocker(field);
            field->setMaximum(std::max(qRound(current), qFloor(largest + 0.005)));
        }
    });
}

double AirSettingsPage::largestInterfaceSize() const
{
    const QWidget* const top = window();
    const QWindow* const handle = top->windowHandle();
    const QScreen* const screen =
        handle && handle->screen() ? handle->screen() : QGuiApplication::primaryScreen();
    QSize room = screen ? screen->availableGeometry().size() : QSize();
    room -= QSize(std::max(0, top->frameGeometry().width() - top->width()),
                  std::max(0, top->frameGeometry().height() - top->height()));
    for (double percent = InterfaceScale::most(); percent > 100; percent -= InterfaceScale::step()) {
        if (InterfaceScale::fits(room, top->minimumSize(), InterfaceScale::inForce(), percent)) {
            return percent;
        }
    }
    return 100;
}

void AirSettingsPage::chooseInterfaceSize(double percent)
{
    const double current = settings.getInterfaceScale();
    if (InterfaceScale::same(percent, current)) {
        refresh();
        return;
    }
    // Stored at once: Khandaq reads it at its next start, however that start comes.
    settings.setInterfaceScale(percent);
    settings.saveGlobal();
    refresh();
    if (InterfaceScale::same(settings.getInterfaceScale(), InterfaceScale::inForce())) {
        return;
    }
    const QPointer<AirSettingsPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::SettingsInterfaceSizeRestartTitle),
                       AirStrings::text(Text::SettingsInterfaceSizeRestartMessage),
                       AirStrings::text(Text::SettingsInterfaceSizeRestart), AirDialog::Verb::Ink,
                       [self] {
                           if (self) {
                               emit self->restartRequested();
                           }
                       });
}

void AirSettingsPage::openSmileyMenu(QWidget* anchor)
{
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    for (const auto& entry : SmileyPack::listSmileyPacks()) {
        QAction* const action = choices->addAction(entry.first);
        action->setCheckable(true);
        action->setChecked(entry.second == settings.getSmileyPack());
        action->setData(entry.second);
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    settings.setSmileyPack(chosen->data().toString());
    refresh();
}

// ---- Notifications ----

void AirSettingsPage::buildNotifications()
{
    Page& page = addPage(Section::Notifications, Text::SettingsNotifications);
    QVBoxLayout* const first = group(page, nullptr, QStringLiteral("notify"));
    switchRow(
        first, words(Text::SettingsNotify), nullptr, [this] { return settings.getNotify(); },
        [this](bool on) { settings.setNotify(on); });

    const auto notifyOn = [this] { return settings.getNotify(); };
    QVBoxLayout* const shown = group(page, nullptr, QStringLiteral("shown"));
    // KHANDAQ (task 18, D6; DESIGN-spaces.md 9.2): the four levels of this profile, in place of Show message text.
    // Moved over from it and not chosen yet, the row says that system notifications still leave the name out.
    QWidget* const level = menuRow(
        shown, words(Text::SettingsNotifyLevel), [this] { return notifyLevelName(settings.getNotifyLevel()); },
        [this](QWidget* anchor) { openNotifyLevelMenu(anchor); },
        [this] {
            return settings.getNotifyNameless() ? AirStrings::text(Text::SettingsNotifyLevelNameless) : QString();
        });
    level->setObjectName(QStringLiteral("settingsNotifyLevel"));
    enablers.push_back([level, notifyOn] { level->setEnabled(notifyOn()); });
    note(shown, words(Text::SettingsNotifyLevelNote));
#if DESKTOP_NOTIFICATIONS
    const Words systemDetail = nullptr;
#else
    // Without snorenotify the tray icon carries them: the row says why its switch is off.
    const Words systemDetail = [this] {
        if (trayCarriesNotifications(settings)) {
            return QString();
        }
        return AirStrings::text(TrayNotify::systemCarries() ? Text::SettingsSystemNoticesTray
                                                            : Text::SettingsSystemNoticesNoTray);
    };
#endif
    switchRow(
        shown, words(Text::SettingsSystemNotices), systemDetail,
        [this] { return settings.getDesktopNotify(); },
        [this](bool on) { settings.setDesktopNotify(on); },
        [this] { return settings.getNotify() && trayCarriesNotifications(settings); });
    switchRow(
        shown, words(Text::SettingsOpenWindow), nullptr, [this] { return settings.getShowWindow(); },
        [this](bool on) { settings.setShowWindow(on); }, notifyOn);

    QVBoxLayout* const sound = group(page, nullptr, QStringLiteral("sound"));
    switchRow(
        sound, words(Text::SettingsSound), nullptr, [this] { return settings.getNotifySound(); },
        [this](bool on) { settings.setNotifySound(on); }, notifyOn);
    // KHANDAQ (K5, X-2): the phones' line under Sound while Busy.
    switchRow(
        sound, words(Text::SettingsBusySound), words(Text::SettingsBusySoundDetail),
        [this] { return settings.getBusySound(); },
        [this](bool on) { settings.setBusySound(on); },
        [this] { return settings.getNotify() && settings.getNotifySound(); });

    QVBoxLayout* const groups =
        group(page, words(Text::SettingsGroupsTitle), QStringLiteral("groups"));
    // KHANDAQ (GRP-08, 10.12.2026): the profile's, as on the phones (Settings::getGroupAlwaysNotify,
    // the other way round).
    switchRow(
        groups, words(Text::SettingsMentionsOnly), words(Text::SettingsMentionsOnlyDetail),
        [this] { return !settings.getGroupAlwaysNotify(); },
        [this](bool on) { settings.setGroupAlwaysNotify(!on); }, notifyOn);
    page.column->addStretch(1);
}

// ---- Sounds ----

void AirSettingsPage::buildSounds()
{
    // KHANDAQ (sounds v2, 30.11.2026): the set of the chat sounds, then Sounds in chat, which moved
    // here from Notifications with its stored key (docs/SOUNDS.md, rule 9).
    Page& page = addPage(Section::Sounds, Text::SettingsSounds);
    QVBoxLayout* const sets = group(page, nullptr, QStringLiteral("soundSet"));
    menuRow(
        sets, words(Text::SettingsSoundSet),
        [this] { return AirStrings::soundSetName(settings.getSoundSet()); },
        [this](QWidget* anchor) { openSoundSetMenu(anchor); }, words(Text::SettingsSoundSetNote));
    // KHANDAQ (sounds, 29.11.2026): message_in and message_out (docs/SOUNDS.md), under Sound as
    // every chat sound is.
    switchRow(
        sets, words(Text::SettingsInChatSounds), words(Text::SettingsInChatSoundsDetail),
        [this] { return settings.getInChatSounds(); },
        [this](bool on) { settings.setInChatSounds(on); },
        [this] { return settings.getNotify() && settings.getNotifySound(); });
    page.column->addStretch(1);
}

void AirSettingsPage::openSoundSetMenu(QWidget* anchor)
{
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    const QString current = Air::Sounds::knownSet(settings.getSoundSet());
    for (const QString& set : Air::Sounds::sets()) {
        QAction* const action = choices->addAction(AirStrings::soundSetName(set));
        action->setCheckable(true);
        action->setChecked(set == current);
        action->setData(set);
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    // The chosen set again plays again; a new one is kept at once, for the next start too.
    const QString set = chosen->data().toString();
    if (set != settings.getSoundSet()) {
        settings.setSoundSet(set);
        settings.saveGlobal();
        refresh();
    }
    emit soundPreviewRequested(set);
}

// ---- Privacy ----

void AirSettingsPage::buildPrivacy()
{
    Page& page = addPage(Section::Privacy, Text::SettingsPrivacy);
    QVBoxLayout* const first = group(page, nullptr, QStringLiteral("privacy"));
    // KHANDAQ (beta ideas 2026-11-20): read receipts in conversations between two people. Saved at
    // once: a choice about privacy is not left to the next save. First, then Show that I'm typing,
    // as on the phones (task 19C, PRV-01).
    switchRow(
        first, words(Text::SettingsReadReceipts), words(Text::SettingsReadReceiptsDetail),
        [this] { return settings.getSendReadReceipts(); },
        [this](bool on) {
            settings.setSendReadReceipts(on);
            settings.savePersonal();
        });
    switchRow(
        first, words(Text::SettingsTyping), nullptr,
        [this] { return settings.getTypingNotification(); },
        [this](bool on) {
            // KHANDAQ (task 28): saved at once too, so that a crash does not turn it back on.
            settings.setTypingNotification(on);
            settings.savePersonal();
        });
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 10): the default timer of auto-delete, after
    // Show that I'm typing (no row of who sees that we are online here): the choices of a chat's
    // row, Off at first, the note of what it applies to under its title; kept with the profile at
    // once. Apply to chats under it.
    menuRow(
        first, words(Text::AutoDeleteTitle),
        [this] {
            const qint64 period = settings.getAutoDeleteDefault();
            return period > 0 ? AirStrings::autoDeletePeriod(period) : AirStrings::text(Text::AutoDeleteOff);
        },
        [this](QWidget* anchor) {
            const qint64 chosen =
                AirAutoDeleteMenu::choose(anchor, menuPoint(anchor), settings.getAutoDeleteDefault(),
                                          {AirStrings::text(Text::AutoDeleteNoteOld)});
            if (chosen >= 0 && chosen != settings.getAutoDeleteDefault()) {
                settings.setAutoDeleteDefault(chosen);
                settings.savePersonal();
                refresh();
            }
        },
        words(Text::AutoDeleteDefaultNote));
    auto* const applyLine = new QWidget(first->parentWidget() ? first->parentWidget() : this);
    auto* const applyBox = new QHBoxLayout(applyLine);
    applyBox->setContentsMargins(0, 0, 0, 0);
    auto* const apply = new AirButton(AirButton::Kind::Plain, applyLine);
    apply->setObjectName(QStringLiteral("settingsAutoDeleteApply"));
    applyBox->addWidget(apply, 0, Qt::AlignLeading);
    applyBox->addStretch(1);
    first->addWidget(applyLine);
    wordings.push_back([apply] { apply->setText(AirStrings::text(Text::AutoDeleteApply)); });
    // Off has nothing to give the chats.
    readers.push_back([this, apply] { apply->setEnabled(settings.getAutoDeleteDefault() > 0); });
    connect(apply, &AirButton::clicked, this, [this, apply] {
        if (applyAutoDeleteToChats) {
            applyAutoDeleteToChats(apply);
        }
    });
    switchRow(
        first, words(Text::SettingsHistory), words(Text::SettingsHistoryDetail),
        [this] { return settings.getEnableLogging(); },
        [this](bool on) {
            // The outgoing queue is kept apart from the history (Outbox): turning the
            // history off keeps every message that still waits for its person.
            settings.setEnableLogging(on);
            if (!on) {
                askHistoryErase();
            }
        });
    // KHANDAQ (task 18, D11): Block screenshots, where the system lets an app ask for it (not on
    // Linux). Saved at once, as read receipts are.
    if (Capture::canExclude()) {
        switchRow(
            first, words(Text::SettingsBlockScreenshots), words(Text::SettingsBlockScreenshotsDetail),
            [this] { return settings.getBlockScreenshots(); },
            [this](bool on) {
                settings.setBlockScreenshots(on);
                settings.savePersonal();
            });
    }

    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Privacy): the Lock, Blocked and
    // Hidden in groups are rows that open pages of their own, after the switches, as on the phones; the lock's rows
    // stood first in Privacy itself, and the two lists stood whole under them.
    Page& lockPage = addSubPage(Section::Privacy, QStringLiteral("lock"), Text::SettingsLock);
    buildLock(lockPage);
    lockPage.column->addStretch(1);
    QScrollArea* const lockPane = lockPage.scroller;

    Page& blockedPage = addSubPage(Section::Privacy, QStringLiteral("blocked"), Text::BlockedTitle);
    auto* const blockedKeys = new AirBlockedKeys(airLocal, blockedPage.content);
    blockedKeys->setHeadShown(false);
    group(blockedPage, nullptr, QStringLiteral("blockedList"))->addWidget(blockedKeys);
    blockedPage.column->addStretch(1);
    QScrollArea* const blockedPane = blockedPage.scroller;

    Page& hiddenPage = addSubPage(Section::Privacy, QStringLiteral("hidden"), Text::HiddenTitle);
    hiddenMembers = new AirHiddenMembers(settings, hiddenPage.content);
    hiddenMembers->setHeadShown(false);
    group(hiddenPage, nullptr, QStringLiteral("hiddenList"))->addWidget(hiddenMembers);
    hiddenPage.column->addStretch(1);
    QScrollArea* const hiddenPane = hiddenPage.scroller;

    // The rows, in Privacy: None or how many at the end of a list, as the phones say it.
    const auto howMany = [](int count) {
        return count == 0 ? AirStrings::text(Text::BlockedNone) : AirStrings::appNumber(count);
    };
    // One group, each list's line right under its row.
    QVBoxLayout* const lists = group(page, nullptr, QStringLiteral("lists"));
    forwardRow(lists, words(Text::SettingsLock), nullptr, lockPane, QStringLiteral("settingsLockRow"));
    const auto withLine = [this, lists](const Words& title, const Words& value, QScrollArea* pane, const QString& name,
                                        Text line) {
        auto* const box = new QVBoxLayout();
        box->setSpacing(Space::s2);
        lists->addLayout(box);
        forwardRow(box, title, value, pane, name);
        note(box, words(line));
    };
    withLine(
        words(Text::BlockedTitle),
        [this, howMany] { return howMany(static_cast<int>(airLocal.blockedKeys().size())); }, blockedPane,
        QStringLiteral("settingsBlockedRow"), Text::BlockedSectionNote);
    withLine(
        words(Text::HiddenTitle),
        [this, howMany] { return howMany(static_cast<int>(Air::hiddenKeys(settings.getHiddenMembers()).size())); },
        hiddenPane, QStringLiteral("settingsHiddenRow"), Text::HiddenSectionNote);
    // A key blocked or a member hidden elsewhere shows in the counts at once.
    connect(&airLocal, &AirLocal::blockListChanged, this, &AirSettingsPage::refresh);
    settings.connectTo_hiddenMembersChanged(this, [this](const QStringList&) { refresh(); });
    page.column->addStretch(1);
}

void AirSettingsPage::buildLock(Page& page)
{
    // KHANDAQ (K5, X-2; DESIGN-spaces.md 13.2): rows 1 to 6 one group, New recovery key and Erase after 10 wrong tries
    // the next, the second space one, Erase everything last, as every destructive row of Settings is.
    QVBoxLayout* const rows = group(page, nullptr, QStringLiteral("lock"));
    QVBoxLayout* const recovery = group(page, nullptr, QStringLiteral("lockRecovery"));
    QVBoxLayout* const spaces = group(page, nullptr, QStringLiteral("lockSpace"));
    QVBoxLayout* const erase = group(page, nullptr, QStringLiteral("lockErase"));
    const QString folder = settings.getPaths().getSettingsDirPath();
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 13.1): in the second space only its own rows: its PIN, its interval, its
    // recovery key and Delete this space. The lock itself, its format, erasing and the second space are the main space's.
    const bool space = inSpace();
    const std::function<bool()> lockSet = [folder] { return LockSession::exists(folder); };
    const std::function<bool()> takesPassword = [folder] {
        LockVault::Format format = LockVault::Format::Six;
        return LockSession::exists(folder, &format) && format == LockVault::Format::Password;
    };
    // On, the questions of a new lock; off, its PIN first. The switch says what is, once the question ends.
    AirSwitch* const toggle = switchRow(rows, words(Text::LockSetting), words(Text::LockSettingDetail), lockSet,
                                        [this](bool on) {
                                            const QPointer<AirSettingsPage> self(this);
                                            const AirLockFlow::Done done = [self](bool changed) {
                                                if (self) {
                                                    self->lockFlowDone(changed);
                                                }
                                            };
                                            if (on) {
                                                AirLockFlow::turnOn(this, lockPlace(), done);
                                            } else {
                                                AirLockFlow::turnOff(this, lockPlace(), done);
                                            }
                                        });
    toggle->setObjectName(QStringLiteral("settingsLock"));
    toggle->parentWidget()->setVisible(!space);

    QWidget* const after = menuRow(
        rows, words(Text::LockAfter), [this] { return AirLockFlow::intervalName(settings.getLockInterval()); },
        [this](QWidget* anchor) { openLockIntervalMenu(anchor); });
    after->setObjectName(QStringLiteral("settingsLockAfter"));
    QWidget* const format = menuRow(
        rows, words(Text::LockFormat),
        [folder] {
            LockVault::Format kept = LockVault::Format::Six;
            return LockSession::exists(folder, &kept) ? AirLockFlow::formatName(kept) : QString();
        },
        [this](QWidget* anchor) { openLockFormatMenu(anchor); });
    format->setObjectName(QStringLiteral("settingsLockFormat"));

    // Change the PIN, or the password when the lock takes one.
    const auto changeRow = [this, rows](Text title, const QString& name) {
        auto* const button = new AirButton(AirButton::Kind::Plain, this);
        button->setObjectName(name);
        wordings.push_back([button] { button->setText(AirStrings::text(Text::LockChange)); });
        connect(button, &AirButton::clicked, this, [this] {
            const QPointer<AirSettingsPage> self(this);
            AirLockFlow::changePin(this, lockPlace(), [self](bool changed) {
                if (self) {
                    self->lockFlowDone(changed);
                }
            });
        });
        return row(rows, words(title), nullptr, button);
    };
    QWidget* const changePin = changeRow(Text::LockChangePin, QStringLiteral("settingsLockChangePin"));
    QWidget* const changePassword = changeRow(Text::LockChangePassword, QStringLiteral("settingsLockChangePassword"));

    // KHANDAQ (task 18, D6; DESIGN-spaces.md 5.6): level 2, the profile's password kept only under the lock. Only a
    // profile with a password of its own takes it (its password stays a way in); one that has it can always leave it.
    const std::function<bool()> hasPassword = [this] { return profile && profile->isEncrypted(); };
    const std::function<bool()> levelTwoOn = [this] { return AirLockFlow::levelTwoIsOn(lockPlace()); };
    AirSwitch* const levelTwo = switchRow(
        rows, words(Text::LockLevelTwo),
        [hasPassword] {
            return AirStrings::text(hasPassword() ? Text::LockLevelTwoDetail : Text::LockLevelTwoNoPassword);
        },
        levelTwoOn,
        [this](bool on) {
            const QPointer<AirSettingsPage> self(this);
            const AirLockFlow::Done done = [self](bool changed) {
                if (self) {
                    self->lockFlowDone(changed);
                }
            };
            if (on) {
                AirLockFlow::levelTwoOn(this, lockPlace(), done);
            } else {
                AirLockFlow::levelTwoOff(this, lockPlace(), done);
            }
        },
        [hasPassword, levelTwoOn] { return hasPassword() || levelTwoOn(); });
    levelTwo->setObjectName(QStringLiteral("settingsLockLevelTwo"));
    QWidget* const levelTwoRow = levelTwo->parentWidget();

    // What a forgotten or guessed PIN leads to: a new recovery key, and erasing after ten wrong tries.
    auto* const renew = new AirButton(AirButton::Kind::Plain, this);
    renew->setObjectName(QStringLiteral("settingsLockNewRecovery"));
    wordings.push_back([renew] { renew->setText(AirStrings::text(Text::LockMake)); });
    connect(renew, &AirButton::clicked, this, [this] {
        const QPointer<AirSettingsPage> self(this);
        AirLockFlow::newRecoveryKey(this, lockPlace(), [self](bool changed) {
            if (self) {
                self->lockFlowDone(changed);
            }
        });
    });
    QWidget* const renewRow =
        row(recovery, words(Text::LockNewRecovery), words(Text::LockNewRecoveryDetail), renew);

    // KHANDAQ (task 18, D10; DESIGN-spaces.md 6, 13.1, 13.3): erasing after ten wrong tries, one for the computer.
    AirSwitch* const eraseAfterTen = switchRow(
        recovery, [] { return AirStrings::appDigits(AirStrings::text(Text::LockEraseAfterTen).arg(10)); },
        words(Text::LockEraseAfterTenDetail), [this] { return settings.getLockErase(); },
        [this](bool on) {
            settings.setLockErase(on);
            settings.saveGlobal();
        });
    eraseAfterTen->setObjectName(QStringLiteral("settingsLockErase"));
    QWidget* const eraseAfterTenRow = eraseAfterTen->parentWidget();

    // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.1, 13.3): Create a second space, from the main space, with a new ID or
    // a profile file; the row is the same whether one is there or not.
    auto* const spaceButtons = new QWidget(this);
    auto* const spaceButtonsBox = new FitLayout(FitLayout::Kind::Buttons, Space::s8, Space::s8, spaceButtons);
    auto* const createSpace = new AirButton(AirButton::Kind::Plain, spaceButtons);
    createSpace->setObjectName(QStringLiteral("settingsLockSpaceCreate"));
    auto* const importSpace = new AirButton(AirButton::Kind::Plain, spaceButtons);
    importSpace->setObjectName(QStringLiteral("settingsLockSpaceImport"));
    spaceButtonsBox->addWidget(createSpace);
    spaceButtonsBox->addWidget(importSpace);
    wordings.push_back([createSpace, importSpace] {
        createSpace->setText(AirStrings::text(Text::LockSpaceCreate));
        importSpace->setText(AirStrings::text(Text::SettingsImport));
    });
    for (AirButton* const button : {createSpace, importSpace}) {
        const bool fromFile = button == importSpace;
        connect(button, &AirButton::clicked, this, [this, fromFile] {
            const QPointer<AirSettingsPage> self(this);
            const AirLockFlow::Done done = [self](bool changed) {
                if (self) {
                    self->lockFlowDone(changed);
                }
            };
            const auto pick = [](QWidget* over) {
                return QFileDialog::getOpenFileName(over, AirStrings::text(Text::LockSpaceImportTitle),
                                                    QDir::homePath(), AirStrings::text(Text::YouExportFilter));
            };
            AirLockFlow::createSpace(this, lockPlace(), fromFile, profileInfo.getSelfId().toString(), pick, done);
        });
    }
    QWidget* const spaceRow = row(spaces, words(Text::LockSpace), words(Text::LockSpaceDetail), spaceButtons);
    spaceRow->setObjectName(QStringLiteral("settingsLockSpace"));

    // KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3): Delete this space, in the second space only; its question says
    // what goes, as before, and its line the contract's sentence.
    auto* const deleteSpace = new AirButton(AirButton::Kind::Danger, this);
    deleteSpace->setObjectName(QStringLiteral("settingsLockSpaceDelete"));
    wordings.push_back([deleteSpace] { deleteSpace->setText(AirStrings::text(Text::Delete)); });
    connect(deleteSpace, &AirButton::clicked, this, [this] {
        const QPointer<AirSettingsPage> self(this);
        AirLockFlow::deleteSpace(
            this, lockPlace(),
            [self] {
                if (self) {
                    emit self->spaceDeleteRequested();
                }
            },
            [self](bool) {
                if (self) {
                    self->refresh();
                }
            });
    });
    QWidget* const deleteSpaceRow =
        row(spaces, words(Text::LockSpaceDelete), words(Text::LockSpaceDeleteDetail), deleteSpace);

    // KHANDAQ (task 18, D10; DESIGN-spaces.md 13.1, 13.3): Erase everything, which needs no lock, last.
    auto* const eraseAll = new AirButton(AirButton::Kind::Danger, this);
    eraseAll->setObjectName(QStringLiteral("settingsLockEraseEverything"));
    wordings.push_back([eraseAll] { eraseAll->setText(AirStrings::text(Text::LockEraseEverything)); });
    connect(eraseAll, &AirButton::clicked, this, [this] {
        const QPointer<AirSettingsPage> self(this);
        AirLockFlow::askErase(this, LockErase::profiles(lockPlace().folder), [self] {
            if (self) {
                emit self->eraseRequested();
            }
        });
    });
    QWidget* const eraseAllRow =
        row(erase, words(Text::LockEraseEverything), words(Text::LockEraseEverythingDetail), eraseAll);
    eraseAllRow->setVisible(!space);
    erase->parentWidget()->setVisible(!space);

    // The rows of a lock that is set, and the change of the kind it takes; a group with no row shown leaves no gap.
    QWidget* const recoveryGroup = recovery->parentWidget();
    QWidget* const spaceGroup = spaces->parentWidget();
    enablers.push_back([after, format, levelTwoRow, changePin, changePassword, renewRow, eraseAfterTenRow, spaceRow,
                        deleteSpaceRow, recoveryGroup, spaceGroup, lockSet, takesPassword, space] {
        const bool set = lockSet();
        const bool password = set && takesPassword();
        after->setVisible(set);
        format->setVisible(set && !space);
        changePin->setVisible(set && !password);
        changePassword->setVisible(password);
        levelTwoRow->setVisible(set && !space);
        renewRow->setVisible(set);
        eraseAfterTenRow->setVisible(set && !space);
        recoveryGroup->setVisible(set);
        spaceRow->setVisible(set && !space && Spaces::enabled());
        deleteSpaceRow->setVisible(set && space);
        spaceGroup->setVisible(set && (space || Spaces::enabled()));
    });
}

void AirSettingsPage::openNotifyLevelMenu(QWidget* anchor)
{
    using Air::Notify::Level;
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    for (const Level level : {Level::Off, Level::NoText, Level::NoSender, Level::Normal}) {
        QAction* const action = choices->addAction(notifyLevelName(level));
        action->setCheckable(true);
        action->setChecked(level == settings.getNotifyLevel());
        action->setData(static_cast<int>(level));
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    // Per profile, kept at once; a level picked, the one it already had too, ends the nameless system notification.
    settings.setNotifyLevel(Air::Notify::levelOf(chosen->data().toInt()));
    settings.savePersonal();
    refresh();
}

void AirSettingsPage::openLockIntervalMenu(QWidget* anchor)
{
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    for (const int seconds : LockTries::autolockIntervals()) {
        QAction* const action = choices->addAction(AirLockFlow::intervalName(seconds));
        action->setCheckable(true);
        action->setChecked(seconds == settings.getLockInterval());
        action->setData(seconds);
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    // Per profile, kept at once (13.1).
    settings.setLockInterval(chosen->data().toInt());
    settings.savePersonal();
    refresh();
}

void AirSettingsPage::openLockFormatMenu(QWidget* anchor)
{
    LockVault::Format current = LockVault::Format::Six;
    if (!LockSession::exists(lockPlace().folder, &current)) {
        return;
    }
    QMenu menu(anchor);
    QActionGroup* const choices = choiceGroup(menu);
    for (const LockVault::Format format :
         {LockVault::Format::Six, LockVault::Format::Four, LockVault::Format::Password}) {
        QAction* const action = choices->addAction(AirLockFlow::formatName(format));
        action->setCheckable(true);
        action->setChecked(format == current);
        action->setData(static_cast<int>(format));
    }
    menu.addActions(choices->actions());
    const QPointer<AirSettingsPage> self(this);
    QAction* const chosen = menu.exec(menuPoint(anchor));
    if (!self || !chosen) {
        return;
    }
    const auto format = static_cast<LockVault::Format>(chosen->data().toInt());
    if (format == current) {
        return;
    }
    AirLockFlow::changeFormat(this, lockPlace(), format, [self](bool changed) {
        if (self) {
            self->lockFlowDone(changed);
        }
    });
}

bool AirSettingsPage::inSpace() const
{
    return profile && Spaces::isSpaceName(profile->getName());
}

AirLockFlow::Place AirSettingsPage::lockPlace()
{
    AirLockFlow::Place place;
    place.folder = settings.getPaths().getSettingsDirPath();
    place.eraseOn = settings.getLockErase();
    // KHANDAQ (task 18, D8): the PIN in force is the open space's.
    place.slot = inSpace() ? 1 : 0;
    // KHANDAQ (task 18, D6): the profile that is open, for its level.
    if (profile) {
        place.profile = AirLockFlow::openProfile(profile->getName(), profile->isEncrypted(), settings.getPaths(),
                                                 settings.getAutoLogin());
    }
    // The tenth wrong PIN in force in a row, with erasing on: as at the lock screen, without a question.
    const QPointer<AirSettingsPage> self(this);
    place.eraseDue = [self] {
        if (self) {
            emit self->eraseRequested();
        }
    };
    return place;
}

void AirSettingsPage::lockFlowDone(bool changed)
{
    refresh();
    if (changed) {
        emit lockChanged();
    }
}

void AirSettingsPage::askHistoryErase()
{
    const QPointer<AirSettingsPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::SettingsHistoryEraseTitle),
                       AirStrings::text(Text::SettingsHistoryEraseMessage),
                       AirStrings::text(Text::SettingsHistoryEraseAction), AirDialog::Verb::Danger,
                       [self] {
                           AirSettingsPage* const page = self.data();
                           if (!page) {
                               return;
                           }
                           History* const history =
                               page->profile ? page->profile->getHistory() : nullptr;
                           if (history) {
                               history->eraseHistory();
                           }
                           // The edits and reactions on the erased entries go with them.
                           page->airLocal.forgetEntries();
                           page->say(AirStrings::text(Text::SettingsHistoryErased));
                       });
}

// ---- Data and storage ----

void AirSettingsPage::buildStorage()
{
    // KHANDAQ (task 19C, SET-06): a section of its own, as on the phones; it stood under Network.
    // Download attachments, as on the phones, with the limit and the folder of this computer.
    Page& page = addPage(Section::Storage, Text::SettingsStorage);
    QVBoxLayout* const files = group(page, nullptr, QStringLiteral("files"));
    const auto mode = [this] {
        return Air::attachmentMode(settings.getAutoSaveEnabled(),
                                   static_cast<qint64>(settings.getMaxAutoAcceptSize()));
    };
    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Data and storage): from least to most,
    // Never, Small files, Always, as the phones order theirs (LARGE-FILES.md section 2); the desktop had Always first.
    // What is kept is the rule, not the place of the choice: nothing to move.
    segmentRow(
        files, words(Text::SettingsAttachments),
        {words(Text::SettingsAttachmentsNever), words(Text::SettingsAttachmentsSmall),
         words(Text::SettingsAttachmentsAlways)},
        [mode] {
            const auto& modes = Air::attachmentModesInOrder;
            return static_cast<int>(std::find(std::begin(modes), std::end(modes), mode()) - std::begin(modes));
        },
        [this](int index) {
            const Air::AttachmentRule rule =
                Air::attachmentRule(Air::attachmentModesInOrder[qBound(0, index, 2)],
                                    static_cast<qint64>(settings.getMaxAutoAcceptSize()));
            settings.setAutoSaveEnabled(rule.autoSave);
            settings.setMaxAutoAcceptSize(static_cast<size_t>(rule.maxSize));
            refresh();
        });
    QWidget* const limitRow = numberRow(
        files, words(Text::SettingsAttachmentsLimit), words(Text::SizeMegabytes),
        QStringLiteral("settingsAttachmentLimit"), Air::smallAttachmentMinMegabytes, Air::smallAttachmentMaxMegabytes,
        [this] {
            const qint64 bytes = static_cast<qint64>(settings.getMaxAutoAcceptSize());
            return static_cast<int>(
                std::max<qint64>(1, (bytes + Air::bytesPerMegabyte / 2) / Air::bytesPerMegabyte));
        },
        [this](int megabytes) {
            settings.setMaxAutoAcceptSize(static_cast<size_t>(megabytes * Air::bytesPerMegabyte));
        });
    enablers.push_back(
        [limitRow, mode] { limitRow->setVisible(mode() == Air::AttachmentMode::Small); });
    auto* const changeFolder = new AirButton(AirButton::Kind::Plain, this);
    changeFolder->setObjectName(QStringLiteral("settingsDownloadFolder"));
    QWidget* const folderRow = row(
        files, words(Text::SettingsSaveTo),
        [this] {
#ifdef Q_OS_WIN
            const bool tildeForHome = false;
#else
            const bool tildeForHome = true;
#endif
            return Air::folderLabel(settings.getGlobalAutoAcceptDir(),
                                    QStandardPaths::writableLocation(QStandardPaths::DownloadLocation),
                                    AirStrings::text(Text::SettingsDownloadsFolder),
                                    QDir::homePath(), tildeForHome);
        },
        changeFolder);
    enablers.push_back(
        [folderRow, mode] { folderRow->setEnabled(mode() != Air::AttachmentMode::Never); });
    wordings.push_back(
        [changeFolder] { changeFolder->setText(AirStrings::text(Text::SettingsChange)); });
    connect(changeFolder, &AirButton::clicked, this, &AirSettingsPage::chooseDownloadFolder);
    note(files, words(Text::SettingsAttachmentsNote));
    // KHANDAQ (SET-10): where a group's files go, a folder of each group in Khandaq Groups
    // (Widget::groupDownloadDir). They follow the choice above as a person's do
    // (Core::setGroupFileRule, since inbox #106): the line says where they go, never that they
    // come whatever the choice.
    note(files, words(Text::SettingsAttachmentsGroups));
    // KHANDAQ (parity SYS-01): Khandaq in the Send to menu of Windows, which the installer sets and
    // a portable copy sets here; the shortcut starts this very program.
    if (SendTo::isSupported()) {
        QVBoxLayout* const sharing = group(page, nullptr, QStringLiteral("sharing"));
        const QString program = QApplication::applicationFilePath();
        AirSwitch* const sendTo = switchRow(
            sharing, words(Text::SettingsShareIn), words(Text::SettingsShareInSendTo),
            [program] { return SendTo::isOn(SendTo::folder(), program); },
            [this, program](bool on) {
                // A shortcut that could not be written or removed: the switch says what is there.
                if (!SendTo::setOn(SendTo::folder(), program, on)) {
                    refresh();
                }
            });
        sendTo->setObjectName(QStringLiteral("settingsSendTo"));
    }
    page.column->addStretch(1);
}

// ---- Calls ----

void AirSettingsPage::buildCalls(QWidget* form)
{
    Page& page = addPage(Section::Calls, Text::SettingsCalls);
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 3): the small window of a call, at the
    // head of the page, as the part of the devices scrolls by itself. Wayland keeps no window on top:
    // the switch is off there, and its line says why.
    const bool canStay = Air::CallOnTop::canStayOnTop(QGuiApplication::platformName());
    QVBoxLayout* const onTop = group(page, nullptr, QStringLiteral("callOnTop"));
    AirSwitch* const onTopSwitch = switchRow(
        onTop, words(Text::SettingsCallOnTop),
        words(canStay ? Text::SettingsCallOnTopLine : Text::SettingsCallOnTopWayland),
        [this, canStay] { return canStay && settings.getCallOnTop(); },
        [this](bool on) {
            settings.setCallOnTop(on);
            settings.saveGlobal();
        },
        [canStay] { return canStay; });
    onTopSwitch->setObjectName(QStringLiteral("settingsCallOnTop"));
    deviceForm = form;
    if (form) {
        // The devices and their levels, as the Audio and video tab had them; it scrolls itself.
        form->setParent(page.content);
        page.column->addWidget(form, 1);
        // Its grid of labels and lists is wider than a narrow window leaves the pane: the pane
        // scrolls sideways then, rather than cutting it off.
        page.scroller->setHorizontalScrollBarPolicy(Qt::ScrollBarAsNeeded);
        for (QScrollArea* const inner : form->findChildren<QScrollArea*>()) {
            inner->setFocusPolicy(Qt::NoFocus);
            if (inner->widget() && inner->parentWidget() == form) {
                new GridWidth(form, inner);
            }
        }
    } else {
        page.column->addStretch(1);
    }
}

// ---- Profile transfer ----

void AirSettingsPage::buildTransfer()
{
    Page& page = addPage(Section::Transfer, Text::SettingsTransfer);
    // KHANDAQ (task 18, D8): moving profiles in and out, and the portable copy, act on the computer's profiles, which
    // the second space is not one of: not offered there.
    if (inSpace()) {
        page.button->hide();
    }
    QVBoxLayout* const file = group(page, nullptr, QStringLiteral("file"));
    auto* const actions = new FitLayout(FitLayout::Kind::Buttons, Space::s8, Space::s8);
    auto* const exportButton = new AirButton(AirButton::Kind::Plain, page.content);
    exportButton->setObjectName(QStringLiteral("settingsExport"));
    auto* const importButton = new AirButton(AirButton::Kind::Plain, page.content);
    importButton->setObjectName(QStringLiteral("settingsImport"));
    actions->addWidget(exportButton);
    actions->addWidget(importButton);
    file->addLayout(actions);
    // KHANDAQ (PRF-02): what the two ways of Export profile carry, in the words of its sheet (W2).
    note(file, words(Text::BackupExportLine));
    // KHANDAQ (K5, X-2): Export profile and Import profile, as on the phones; they said Export and Import.
    wordings.push_back([exportButton, importButton] {
        exportButton->setText(AirStrings::text(Text::YouExport));
        importButton->setText(AirStrings::text(Text::SettingsImportProfile));
    });
    connect(exportButton, &AirButton::clicked, this,
            [this] { AirYouPage::askExport(this, profileInfo); });
    connect(importButton, &AirButton::clicked, this, &AirSettingsPage::askImport);

    QVBoxLayout* const portable = group(page, nullptr, QStringLiteral("portable"));
    switchRow(
        portable, words(Text::SettingsPortable), words(Text::SettingsPortableDetail),
        [this] { return settings.getMakeToxPortable(); },
        [this](bool on) { settings.setMakeToxPortable(on); });
    page.column->addStretch(1);
}

void AirSettingsPage::askImport()
{
    const QString message =
        AirStrings::text(Text::SettingsImportMessage) + QLatin1Char(' ')
        + AirStrings::text(profileInfo.isEncrypted() ? Text::YouLogoutMessage
                                                     : Text::YouLogoutMessageNoPassword);
    const QPointer<AirSettingsPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::SettingsImportTitle), message,
                       AirStrings::text(Text::SettingsImportAction), AirDialog::Verb::Ink, [self] {
                           AirSettingsPage* const page = self.data();
                           if (!page) {
                               return;
                           }
                           // KHANDAQ (PRF-02): a profile file or a backup, told apart by their first bytes.
                           const QString path = QFileDialog::getOpenFileName(
                               page->window(), AirStrings::text(Text::SettingsImportProfile), QDir::homePath(),
                               AirStrings::text(Text::ImportFilterBoth) + QStringLiteral(";;")
                                   + AirStrings::text(Text::YouExportFilter) + QStringLiteral(";;")
                                   + AirStrings::text(Text::BackupFilter));
                           // The dialog runs its own loop: the page may be gone when it closes.
                           AirSettingsPage* const still = self.data();
                           if (still && !path.isEmpty()) {
                               still->importProfile(path);
                           }
                       });
}

void AirSettingsPage::importProfile(const QString& path)
{
    moveProfileIn(this, profileInfo, path, true);
}

bool AirSettingsPage::moveProfileIn(QWidget* anchor, IProfileInfo& info, const QString& path, bool asked)
{
    // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.1, 6.1): a backup by its first bytes; one this version does
    // not restore is said here, before anything is logged out of. The start window asks its password.
    QFile head(path);
    const bool backup = head.open(QIODevice::ReadOnly)
                        && ProfileBackup::kindOfFile(head.read(8)) == ProfileBackup::FileKind::Backup;
    head.close();
    if (backup) {
        const ProfileBackup::Refusal refusal = ProfileBackup::checkHead(path);
        if (refusal.refused()) {
            AirDialog::notice(anchor, AirStrings::text(Text::SettingsImportFailedTitle),
                              AirStrings::restoreRefusalText(refusal.code), refusal.code);
            return false;
        }
    }
    // Read first, so a file that is no profile is said here, before anything is logged out of.
    // The profile takes a name of its own on this device: no profile here is replaced by it.
    const ProfileFile::Contents contents =
        backup ? ProfileFile::Contents() : ProfileFile::readFile(path, QString());
    using Problem = ProfileFile::Contents::Problem;
    if (contents.problem != Problem::None && contents.problem != Problem::NeedsPassword) {
        AirDialog::notice(anchor, AirStrings::text(Text::SettingsImportFailedTitle),
                          AirStrings::importProblemText(contents.problem), contents.code);
        return false;
    }
    if (asked) {
        info.logoutToImport(path);
        return true;
    }
    const QString message = AirStrings::text(Text::SettingsImportMessage) + QLatin1Char(' ')
                            + AirStrings::text(info.isEncrypted() ? Text::YouLogoutMessage
                                                                  : Text::YouLogoutMessageNoPassword);
    IProfileInfo* const target = &info;
    // The verb is the one of the phones for a profile file shared with the app: Move. What it does
    // is theirs too, logging out first and showing the file's name and ID before it is moved in.
    AirDialog::confirm(anchor, AirStrings::text(Text::SettingsImportTitle), message,
                       AirStrings::text(Text::SettingsImportMove), AirDialog::Verb::Ink,
                       [target, path] { target->logoutToImport(path); });
    return true;
}

// ---- Network ----

void AirSettingsPage::buildNetwork()
{
    Page& page = addPage(Section::Network, Text::SettingsNetwork);
    buildNodeState(page);
    const auto noProxy = [this] { return settings.getProxyType() == Settings::ProxyType::ptNone; };
    const auto udpOn = [this, noProxy] { return !settings.getForceTCP() && noProxy(); };
    QVBoxLayout* const links = group(page, nullptr, QStringLiteral("links"));
    // UDP and a proxy do not go together: the proxy could not hide where UDP comes from.
    switchRow(
        links, words(Text::SettingsUdp),
        [noProxy] { return noProxy() ? QString() : AirStrings::text(Text::SettingsUdpProxy); },
        udpOn, [this](bool on) { settings.setForceTCP(!on); }, noProxy);
    switchRow(
        links, words(Text::SettingsIpv6), nullptr, [this] { return settings.getEnableIPv6(); },
        [this](bool on) { settings.setEnableIPv6(on); });
    switchRow(
        links, words(Text::SettingsLan), nullptr,
        [this, udpOn] { return settings.getEnableLanDiscovery() && udpOn(); },
        [this](bool on) { settings.setEnableLanDiscovery(on); }, udpOn);

    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Network): the phones' switch, Connect
    // through your own proxy, then Proxy type, SOCKS5 or HTTP, SOCKS5 by default, with the address and the port, all
    // shown while it is on; it was one row of None, SOCKS5 and HTTP. The type picked last comes back with the switch.
    QVBoxLayout* const proxy = group(page, nullptr, QStringLiteral("proxy"));
    const auto lastType = std::make_shared<Settings::ProxyType>(
        settings.getProxyType() == Settings::ProxyType::ptHTTP ? Settings::ProxyType::ptHTTP
                                                               : Settings::ProxyType::ptSOCKS5);
    AirSwitch* const proxyOn = switchRow(
        proxy, words(Text::SettingsProxy), nullptr, [noProxy] { return !noProxy(); },
        [this, lastType](bool on) {
            settings.setProxyType(on ? *lastType : Settings::ProxyType::ptNone);
            refresh();
        });
    proxyOn->setObjectName(QStringLiteral("settingsProxy"));
    QWidget* const typeRow = segmentRow(
        proxy, words(Text::SettingsProxyType),
        {[] { return QStringLiteral("SOCKS5"); }, [] { return QStringLiteral("HTTP"); }},
        [this] { return settings.getProxyType() == Settings::ProxyType::ptHTTP ? 1 : 0; },
        [this, lastType](int index) {
            *lastType = index == 1 ? Settings::ProxyType::ptHTTP : Settings::ProxyType::ptSOCKS5;
            settings.setProxyType(*lastType);
            refresh();
        });
    typeRow->setObjectName(QStringLiteral("settingsProxyType"));
    auto* const address = new AirTextField(AirTextField::Kind::Line, this);
    address->setObjectName(QStringLiteral("settingsProxyAddress"));
    // At most as wide as a menu field; in a narrow pane it narrows with the pane.
    address->setMaximumWidth(Size::listColumn - Space::s64);
    QWidget* const addressRow = row(proxy, words(Text::SettingsProxyAddress), nullptr, address);
    QWidget* const portRow = numberRow(
        proxy, words(Text::SettingsProxyPort), nullptr, QStringLiteral("settingsProxyPort"), 0,
        65535, [this] { return static_cast<int>(settings.getProxyPort()); },
        [this](int port) {
            settings.setProxyPort(static_cast<quint16>(port));
            refreshStates();
            refreshNode(false);
        });
    wordings.push_back([address] {
        address->edit()->setAccessibleName(AirStrings::text(Text::SettingsProxyAddress));
    });
    readers.push_back([this, address] {
        if (!address->edit()->hasFocus()) {
            address->setText(settings.getProxyAddr());
        }
    });
    connect(address, &AirTextField::changed, this, [this, address] {
        settings.setProxyAddr(address->text().trimmed());
        refreshStates();
        refreshNode(false);
    });
    // The type, the address and the port are asked for only while the switch is on.
    enablers.push_back([typeRow, addressRow, portRow, noProxy] {
        typeRow->setVisible(!noProxy());
        addressRow->setVisible(!noProxy());
        portRow->setVisible(!noProxy());
    });
    // KHANDAQ (NET-02, docs/NETWORK.md rule 50): a proxy switched on that cannot be used is said under its fields,
    // as the page opens and as they are typed: the switch stores its type at once, before an address is typed, and
    // the next login holds the network until one is.
    QLabel* const refusal = note(proxy, nullptr);
    refusal->setObjectName(QStringLiteral("settingsProxyRefusal"));
    details.emplace_back(refusal, [this] { return proxyRefusal(); });
    note(proxy, words(Text::SettingsNetworkRestart));

    // The technical log, for support.
    QVBoxLayout* const logGroup = group(page, words(Text::SettingsLog), QStringLiteral("log"));
    auto* const logActions = new FitLayout(FitLayout::Kind::Buttons, Space::s8, Space::s8);
    auto* const saveLogButton = new AirButton(AirButton::Kind::Plain, page.content);
    saveLogButton->setObjectName(QStringLiteral("settingsSaveLog"));
    auto* const copyLogButton = new AirButton(AirButton::Kind::Plain, page.content);
    copyLogButton->setObjectName(QStringLiteral("settingsCopyLog"));
    // KHANDAQ (28.11.2026, C10): beside the log, as on the phones: the network as the node sees
    // it, for support to tell which relays and ports get through. Nothing is sent anywhere.
    auto* const copyDiagnosticsButton = new AirButton(AirButton::Kind::Plain, page.content);
    copyDiagnosticsButton->setObjectName(QStringLiteral("settingsCopyDiagnostics"));
    logActions->addWidget(saveLogButton);
    logActions->addWidget(copyLogButton);
    logActions->addWidget(copyDiagnosticsButton);
    logGroup->addLayout(logActions);
    note(logGroup, words(Text::SettingsLogNote));
    wordings.push_back([saveLogButton, copyLogButton, copyDiagnosticsButton] {
        saveLogButton->setText(AirStrings::text(Text::SettingsLogSave));
        copyLogButton->setText(AirStrings::text(Text::SettingsLogCopy));
        copyDiagnosticsButton->setText(AirStrings::text(Text::SettingsDiagnosticsCopy));
    });
    connect(saveLogButton, &AirButton::clicked, this, &AirSettingsPage::saveLog);
    connect(copyLogButton, &AirButton::clicked, this, &AirSettingsPage::copyLog);
    connect(copyDiagnosticsButton, &AirButton::clicked, this, &AirSettingsPage::copyDiagnostics);

    QVBoxLayout* const restore = group(page, nullptr, QStringLiteral("restore"));
    auto* const restoreButton = new AirButton(AirButton::Kind::Danger, page.content);
    restoreButton->setObjectName(QStringLiteral("settingsRestore"));
    restore->addWidget(restoreButton, 0, Qt::AlignLeading);
    wordings.push_back(
        [restoreButton] { restoreButton->setText(AirStrings::text(Text::SettingsRestore)); });
    connect(restoreButton, &AirButton::clicked, this, &AirSettingsPage::askRestoreNetwork);
    page.column->addStretch(1);
}

QString AirSettingsPage::nodeLine(Air::NetworkState state, bool held, const QString& refusal)
{
    if (!held) {
        return AirStrings::networkMeaning(state);
    }
    return refusal.isEmpty() ? AirStrings::text(Text::SettingsNetworkRestart) : refusal;
}

QString AirSettingsPage::proxyRefusal() const
{
    if (settings.getProxyType() == Settings::ProxyType::ptNone) {
        return QString();
    }
    switch (ToxOptions::proxyFault(settings.getProxyAddr(), settings.getProxyPort())) {
    case ToxOptions::ProxyFault::Address:
        return AirStrings::text(Text::SettingsProxyNeedsAddress);
    case ToxOptions::ProxyFault::Port:
        return AirStrings::text(Text::SettingsProxyBadPort);
    case ToxOptions::ProxyFault::None:
        break;
    }
    return QString();
}

void AirSettingsPage::buildNodeState(Page& page)
{
    // What the state means for messages, whether this computer has internet and how the link
    // goes; no addresses and no probe codes. The technical log is further down, for support.
    QVBoxLayout* const rows = group(page, nullptr, QStringLiteral("state"));
    nodeGroup = rows->parentWidget();

    auto* const heading = new QVBoxLayout();
    heading->setSpacing(Space::s4);
    auto* const titleRow = new QHBoxLayout();
    titleRow->setSpacing(Space::s8);
    nodeDot = new StateDot(nodeGroup);
    nodeTitle = label(TextRole::Heading, Color::Ink, nodeGroup, nullptr);
    nodeTitle->setObjectName(QStringLiteral("settingsNodeTitle"));
    titleRow->addWidget(nodeDot, 0, Qt::AlignTop);
    titleRow->addWidget(nodeTitle, 1);
    heading->addLayout(titleRow);
    nodeMeaning = label(TextRole::Body, Color::Ink2, nodeGroup, nullptr);
    nodeMeaning->setObjectName(QStringLiteral("settingsNodeMeaning"));
    heading->addWidget(nodeMeaning);
    rows->addLayout(heading);

    const auto value = [this](const char* name) {
        QLabel* const made = label(TextRole::Body, Color::Ink2, nodeGroup, nullptr);
        made->setObjectName(QLatin1String(name));
        made->setWordWrap(false);
        return made;
    };
    nodeInternet = value("settingsNodeInternet");
    nodeLink = value("settingsNodeLink");
    nodeCount = value("settingsNodeCount");
    row(rows, words(Text::NetworkInternet), nullptr, nodeInternet);
    row(rows, words(Text::NetworkLink), nullptr, nodeLink);
    row(rows, words(Text::NetworkNodes), nullptr, nodeCount);
    note(rows, words(Text::NetworkNodesNote));

    // Only while the node looks for the network with internet at hand: then it helps.
    auto* const reconnect = new AirButton(AirButton::Kind::Plain, nodeGroup);
    reconnect->setObjectName(QStringLiteral("settingsReconnect"));
    reconnect->hide();
    rows->addWidget(reconnect, 0, Qt::AlignLeading);
    reconnectButton = reconnect;
    wordings.push_back([reconnect] { reconnect->setText(AirStrings::text(Text::NetworkReconnect)); });
    connect(reconnect, &AirButton::clicked, this, [this] {
        if (reconnectNode) {
            reconnectNode();
        }
        say(AirStrings::text(Text::NetworkReconnectToast));
    });

    // The words follow the language and the settings as the rest of the page does.
    wordings.push_back([this] { refreshNode(false); });
    readers.push_back([this] { refreshNode(false); });
}

void AirSettingsPage::setNode(AirSource* source, std::function<void()> reconnect)
{
    if (nodeSource) {
        disconnect(nodeSource, nullptr, this, nullptr);
    }
    nodeSource = source;
    reconnectNode = std::move(reconnect);
    if (nodeSource) {
        connect(nodeSource, &AirSource::networkChanged, this, [this] { refreshNode(true); });
    }
    nodeShown = false;
    refreshNode(false);
}

void AirSettingsPage::refreshNode(bool crossFade)
{
    if (!nodeGroup) {
        return;
    }
    const Air::NetworkState state =
        nodeSource ? nodeSource->networkState() : Air::NetworkState::Connecting;
    const Air::NetworkReport report = Air::NetworkReport::make(state);
    const Air::Nodes nodes = nodeSource ? nodeSource->nodes() : Air::Nodes();
    if (crossFade && nodeShown && !(report == shownNode) && nodeGroup->isVisible()) {
        crossFadeNode();
    }
    shownNode = report;
    nodeShown = true;

    static_cast<StateDot*>(nodeDot)->setColor(report.alarm  ? Color::Danger
                                              : report.live ? Color::Live
                                                            : Color::Ink3);
    // Red words only when there is no network, as the line under your name.
    const Color titleColor = report.alarm ? Color::Danger : Color::Ink;
    nodeTitle->setProperty(colorProperty, static_cast<int>(titleColor));
    AirPaint::textColor(nodeTitle, air().color(titleColor));
    nodeTitle->setText(AirStrings::networkTitle(state));
    // KHANDAQ (NET-02, docs/NETWORK.md rule 50): held, the node looks for nothing and Reconnect would do nothing: the
    // line says what the proxy's fields lack, or, once they are put right, that the next login takes them.
    const bool held = nodeSource && nodeSource->networkHeld();
    nodeMeaning->setText(nodeLine(state, held, held ? proxyRefusal() : QString()));
    nodeInternet->setText(
        AirStrings::text(report.internet ? Text::NetworkInternetYes : Text::NetworkInternetNo));
    nodeLink->setText(AirStrings::networkLinkText(report.link));
    nodeCount->setText(AirStrings::appNumber(nodes.total()));
    reconnectButton->setVisible(report.offersReconnect && !held);
}

void AirSettingsPage::crossFadeNode()
{
    // One change at a time: a fade still on its way ends where it was going.
    if (nodeFade) {
        nodeFade->setCurrentTime(nodeFade->totalDuration());
    }
    QWidget* const holder = nodeGroup->parentWidget();
    if (!holder) {
        return;
    }
    // The words as they stand, without a ground, so the new ones show through as they fade.
    const qreal ratio = nodeGroup->devicePixelRatioF();
    QPixmap before(nodeGroup->size() * ratio);
    before.setDevicePixelRatio(ratio);
    before.fill(Qt::transparent);
    nodeGroup->render(&before, QPoint(), QRegion(), QWidget::DrawChildren);

    auto* const old = new QLabel(holder);
    old->setAttribute(Qt::WA_TransparentForMouseEvents);
    // The picture stays where the words stood, whatever the direction of the page.
    old->setAlignment(Qt::AlignTop | Qt::AlignLeft | Qt::AlignAbsolute);
    old->setPixmap(before);
    old->setGeometry(nodeGroup->geometry());
    auto* const oldOpacity = new QGraphicsOpacityEffect(old);
    old->setGraphicsEffect(oldOpacity);
    old->show();
    old->raise();
    auto* const newOpacity = new QGraphicsOpacityEffect(nodeGroup);
    newOpacity->setOpacity(0.0);
    nodeGroup->setGraphicsEffect(newOpacity);

    const QPointer<QLabel> oldWords(old);
    const QPointer<QGraphicsOpacityEffect> newEffect(newOpacity);
    const QPointer<QWidget> group(nodeGroup);
    auto* const animation = new QVariantAnimation(this);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    animation->setDuration(air().duration(AirTokens::Motion::state));
    connect(animation, &QVariantAnimation::valueChanged, this,
            [oldWords, oldOpacity, newEffect, group](const QVariant& progress) {
                if (oldWords) {
                    oldOpacity->setOpacity(1.0 - progress.toReal());
                    // The old words are cut to the group as it stands now: a button that went
                    // away does not lie over the rows that moved up under it.
                    if (group) {
                        oldWords->setGeometry(group->geometry());
                    }
                }
                if (newEffect) {
                    newEffect->setOpacity(progress.toReal());
                }
            });
    // The old words and the effect go once the new words stand alone, also when a change that
    // follows cuts the fade short (it runs it to its end).
    connect(animation, &QVariantAnimation::finished, this, [oldWords, group, newEffect] {
        if (oldWords) {
            oldWords->deleteLater();
        }
        if (group && newEffect && group->graphicsEffect() == newEffect) {
            group->setGraphicsEffect(nullptr);
        }
    });
    nodeFade = animation;
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

void AirSettingsPage::chooseDownloadFolder()
{
    const QPointer<AirSettingsPage> self(this);
    const QString current = settings.getGlobalAutoAcceptDir();
    const QString folder =
        QFileDialog::getExistingDirectory(window(), AirStrings::text(Text::SettingsSaveTo),
                                          current.isEmpty() ? QStandardPaths::writableLocation(
                                                                  QStandardPaths::DownloadLocation)
                                                            : current);
    if (self && !folder.isEmpty()) {
        settings.setGlobalAutoAcceptDir(folder);
        refresh();
    }
}

QString AirSettingsPage::supportLog() const
{
    // States and counts only: the addresses toxcore knows stay out of the network part.
    QString log = nodeSource ? nodeSource->networkReport() : QString();
    QFile file(logPath(settings));
    if (file.open(QIODevice::ReadOnly | QIODevice::Text)) {
        log += QStringLiteral("--- app log ---\n");
        log += QString::fromUtf8(file.readAll());
    }
    return log;
}

void AirSettingsPage::saveLog()
{
    const QString failed = AirStrings::text(Text::SettingsLogFailedTitle);
    const QPointer<AirSettingsPage> self(this);
    QFileDialog dialog(window(), AirStrings::text(Text::SettingsLogSave),
                       QDir::home().filePath(QStringLiteral("khandaq.log")),
                       AirStrings::text(Text::SettingsLogFilter));
    dialog.setAcceptMode(QFileDialog::AcceptSave);
    dialog.setDefaultSuffix(QStringLiteral("log"));
    if (dialog.exec() != QDialog::Accepted || !self) {
        return;
    }
    const QString target = dialog.selectedFiles().value(0);
    if (target.isEmpty()) {
        return;
    }
    // The dialog asked before an existing file is replaced; the file is replaced whole or not at all.
    QSaveFile out(target);
    if (!out.open(QIODevice::WriteOnly | QIODevice::Text) || out.write(supportLog().toUtf8()) < 0
        || !out.commit()) {
        AirDialog::notice(this, failed, AirStrings::text(Text::YouNotWritable));
        return;
    }
    say(AirStrings::text(Text::SettingsLogSaved));
}

void AirSettingsPage::copyLog()
{
    QApplication::clipboard()->setText(supportLog(), QClipboard::Clipboard);
    say(AirStrings::text(Text::SettingsLogCopied));
}

void AirSettingsPage::copyDiagnostics()
{
    if (!nodeSource) {
        return;
    }
    copyText(nodeSource->networkDiagnostics());
    say(AirStrings::text(Text::SettingsDiagnosticsCopied));
}

void AirSettingsPage::askRestoreNetwork()
{
    const QPointer<AirSettingsPage> self(this);
    AirDialog::confirm(this, AirStrings::text(Text::SettingsRestoreTitle),
                       AirStrings::text(Text::SettingsRestoreMessage),
                       AirStrings::text(Text::SettingsRestoreAction), AirDialog::Verb::Danger, [self] {
                           AirSettingsPage* const page = self.data();
                           if (!page) {
                               return;
                           }
                           // What this section sets, back to the values a new profile has.
                           Settings& s = page->settings;
                           s.setForceTCP(false);
                           s.setEnableIPv6(true);
                           s.setEnableLanDiscovery(true);
                           s.setProxyType(Settings::ProxyType::ptNone);
                           s.setProxyAddr(QString());
                           s.setProxyPort(0);
                           page->refresh();
                           page->say(AirStrings::text(Text::SettingsRestored));
                       });
}

// ---- Startup ----

void AirSettingsPage::buildWindow()
{
    Page& page = addPage(Section::Window, Text::SettingsWindow);
    const auto trayOn = [this] { return settings.getShowSystemTray(); };
#ifdef QTOX_PLATFORM_EXT
    // The section is called Startup (task 19C, SET-06): its first group needs no title of its own.
    QVBoxLayout* const startup = group(page, nullptr, QStringLiteral("startup"));
    switchRow(
        startup, words(Text::SettingsAutorun), nullptr, [this] { return settings.getAutorun(); },
        [this](bool on) { settings.setAutorun(on); });
#endif

    QVBoxLayout* const tray = group(page, words(Text::SettingsTray), QStringLiteral("tray"));
    switchRow(tray, words(Text::SettingsTrayIcon), nullptr, trayOn, [this](bool on) {
        settings.setShowSystemTray(on);
        settings.saveGlobal();
        // System notifications without snorenotify need the icon: their switch follows it.
        refresh();
    });
    switchRow(
        tray, words(Text::SettingsStartInTray), nullptr,
        [this] { return settings.getAutostartInTray(); },
        [this](bool on) { settings.setAutostartInTray(on); }, trayOn);
    switchRow(
        tray, words(Text::SettingsMinimizeToTray), nullptr,
        [this] { return settings.getMinimizeToTray(); },
        [this](bool on) { settings.setMinimizeToTray(on); }, trayOn);
    switchRow(
        tray, words(Text::SettingsCloseToTray), nullptr, [this] { return settings.getCloseToTray(); },
        [this](bool on) { settings.setCloseToTray(on); }, trayOn);
#ifndef Q_OS_WIN
    // KHANDAQ (inbox #138): Windows tells whether its taskbar is dark, and the icon follows it
    // (TrayIcons::light); the panels of the other systems do not, so the person chooses.
    switchRow(
        tray, words(Text::SettingsLightIcon), nullptr, [this] { return settings.getLightTrayIcon(); },
        [this](bool on) {
            settings.setLightTrayIcon(on);
            emit trayIconChanged();
        },
        trayOn);
#endif

    QVBoxLayout* const windows = group(page, words(Text::SettingsWindows), QStringLiteral("windows"));
    switchRow(
        windows, words(Text::SettingsSeparate), nullptr,
        [this] { return settings.getSeparateWindow(); },
        [this](bool on) { settings.setSeparateWindow(on); });
    switchRow(
        windows, words(Text::SettingsWindowEach), nullptr,
        [this] { return settings.getDontGroupWindows(); },
        [this](bool on) { settings.setDontGroupWindows(on); },
        [this] { return settings.getSeparateWindow(); });

#ifdef QTOX_PLATFORM_EXT
    QVBoxLayout* const status =
        group(page, words(Text::SettingsStatusTitle), QStringLiteral("status"));
    numberRow(
        status, words(Text::SettingsAway), words(Text::SettingsMinutes),
        QStringLiteral("settingsAway"), 0, awayMinutesMax,
        [this] { return settings.getAutoAwayTime(); },
        [this](int minutes) { settings.setAutoAwayTime(minutes); }, words(Text::SettingsAwayNever));
#endif
    page.column->addStretch(1);
}

// ---- Help ----

void AirSettingsPage::buildHelp()
{
    // KHANDAQ (task 19C, SET-13): the questions and answers, which the phones open from Help too,
    // and Report a problem, which stood in About.
    Page& page = addPage(Section::Help, Text::SettingsHelp);
    QVBoxLayout* const help = group(page, nullptr, QStringLiteral("help"));
    auto* const faq = new AirButton(AirButton::Kind::Plain, page.content);
    faq->setObjectName(QStringLiteral("settingsFaq"));
    help->addWidget(faq, 0, Qt::AlignLeading);
    wordings.push_back([faq] { faq->setText(AirStrings::text(Text::SettingsFaq)); });
    connect(faq, &AirButton::clicked, faq,
            [] { QDesktopServices::openUrl(QUrl(QString::fromLatin1(faqUrl))); });

    // KHANDAQ (task 19C, G-20): Report a problem is a mail to support with the system and the
    // versions, the same mail the phones write (Air::SupportMail). Without a mail app the address
    // and those lines go to the clipboard, and a toast says so.
    auto* const report = new AirButton(AirButton::Kind::Plain, page.content);
    report->setObjectName(QStringLiteral("settingsReport"));
    help->addWidget(report, 0, Qt::AlignLeading);
    wordings.push_back([report] { report->setText(AirStrings::text(Text::SettingsReport)); });
    const QString toxcore = toxcoreVersion();
    connect(report, &AirButton::clicked, this, [this, toxcore] {
        const Air::SupportMail mail{QSysInfo::prettyProductName(), QStringLiteral(GIT_DESCRIBE),
                                    QStringLiteral(GIT_VERSION), toxcore};
        if (!openMail(mail.url())) {
            qWarning() << "Report a problem: no mail app took the mail";
            copyText(mail.copied());
            say(AirStrings::text(Text::SettingsReportCopied));
        }
    });

    // KHANDAQ (task 19C, SET-13): Copy diagnostics in Help too, as on the phones; Network keeps its
    // own. The same text, to the clipboard only.
    auto* const diagnostics = new AirButton(AirButton::Kind::Plain, page.content);
    diagnostics->setObjectName(QStringLiteral("settingsHelpCopyDiagnostics"));
    help->addWidget(diagnostics, 0, Qt::AlignLeading);
    wordings.push_back([diagnostics] {
        diagnostics->setText(AirStrings::text(Text::SettingsDiagnosticsCopy));
    });
    connect(diagnostics, &AirButton::clicked, this, &AirSettingsPage::copyDiagnostics);
    page.column->addStretch(1);
}

// ---- About ----

void AirSettingsPage::buildAbout(UpdateCheck* updateCheck)
{
    Page& page = addPage(Section::About, Text::SettingsAbout);
    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", About): the phones' order. Version and
    // Build, the website and the owner, Check for updates and Check for updates automatically, then Toxcore version and
    // Qt version, and the licences last; the desktop had every version first and the links after the update rows.
    const QString toxcore = toxcoreVersion();
    struct Fact
    {
        Text title;
        QString value;
        // Every member is set by the braces that make it: an aggregate, which an initializer here
        // would stop it being in C++11.
        // cppcheck-suppress uninitMemberVarNoCtor
        const char* name;
        // cppcheck-suppress uninitMemberVarNoCtor
        bool mono;
    };
    const auto addFacts = [this, &page](QVBoxLayout* rows, std::initializer_list<Fact> facts) {
        for (const Fact& fact : facts) {
            QLabel* const value =
                label(fact.mono ? TextRole::Mono : TextRole::Body, Color::Ink2, page.content, nullptr);
            value->setObjectName(QLatin1String(fact.name));
            value->setText(fact.value);
            value->setWordWrap(false);
            value->setTextInteractionFlags(Qt::TextSelectableByMouse);
            // A version reads left to right in every language.
            value->setLayoutDirection(Qt::LeftToRight);
            if (fact.mono) {
                // The full commit is longer than a narrow pane is wide. It never widens the pane: there
                // its end is cut, while the whole of it is still selected and copied, and is the tooltip.
                value->setMinimumWidth(1);
                value->setToolTip(fact.value);
            }
            row(rows, words(fact.title), nullptr, value);
        }
    };
    // A link at the end of its row, which opens in the browser.
    const auto addLink = [this, &page](QVBoxLayout* rows, const Words& title, const Words& text, const char* url,
                                       const char* name) {
        auto* const link = new AirButton(AirButton::Kind::Quiet, page.content);
        link->setObjectName(QLatin1String(name));
        wordings.push_back([link, text] { link->setText(text()); });
        const QUrl target(QString::fromLatin1(url));
        connect(link, &AirButton::clicked, link, [target] { QDesktopServices::openUrl(target); });
        if (title) {
            row(rows, title, nullptr, link);
        } else {
            rows->addWidget(link, 0, Qt::AlignLeading);
        }
    };

    QVBoxLayout* const versions = group(page, nullptr, QStringLiteral("versions"));
    addFacts(versions, {{Text::SettingsVersion, QStringLiteral(GIT_DESCRIBE), "settingsVersion", false},
                        {Text::SettingsCommit, QStringLiteral(GIT_VERSION), "settingsCommit", true}});

    QVBoxLayout* const people = group(page, nullptr, QStringLiteral("people"));
    addLink(people, words(Text::SettingsWebsite), [] { return QStringLiteral("khandaq.org"); }, "https://khandaq.org",
            "settingsWebsite");
    addLink(people, words(Text::SettingsOwner), [] { return QStringLiteral("1sa.me"); }, "https://1sa.me/",
            "settingsOwnerSite");

#if UPDATE_CHECK_ENABLED
    QVBoxLayout* const updates = group(page, nullptr, QStringLiteral("updates"));
    // KHANDAQ (0.2.66): Check for updates, Update once a newer version is out (as the band of a new version
    // does), and what the check found.
    auto* const checkNow = new AirButton(AirButton::Kind::Plain, page.content);
    checkNow->setObjectName(QStringLiteral("settingsCheckNow"));
    auto* const install = new AirButton(AirButton::Kind::Ink, page.content);
    install->setObjectName(QStringLiteral("settingsUpdate"));
    install->hide();
    QLabel* const result = label(TextRole::Caption, Color::Ink2, page.content, nullptr);
    result->setObjectName(QStringLiteral("settingsUpdateResult"));
    result->hide();
    // The buttons side by side while the pane has room for them, one under the other when it has
    // not; what the check found under them, as the notes under the buttons of the other sections.
    auto* const line = new FitLayout(FitLayout::Kind::Buttons, Space::s8, Space::s8);
    line->addWidget(checkNow);
    line->addWidget(install);
    updates->addLayout(line);
    updates->addWidget(result);
    switchRow(
        updates, words(Text::SettingsCheckUpdates), nullptr,
        [this] { return settings.getCheckUpdates(); },
        [this](bool on) { settings.setCheckUpdates(on); });
    wordings.push_back([checkNow, install, result] {
        checkNow->setText(AirStrings::text(Text::SettingsCheckNow));
        install->setText(AirStrings::text(Text::UpdateInstall));
        const QVariant said = result->property(updateTextProperty);
        if (said.isValid()) {
            sayUpdateResult(result, static_cast<Text>(said.toInt()),
                            result->property(updateVersionProperty).toString());
        }
    });
    if (!updateCheck || !updateCheck->supported()) {
        checkNow->setEnabled(false);
        sayUpdateResult(result, Text::SettingsUpdateNotInBuild, QString());
    } else {
        connect(checkNow, &AirButton::clicked, this, [this, updateCheck] {
            emit updateCheckRequested();
            updateCheck->checkForUpdate();
        });
        connect(install, &AirButton::clicked, this, &AirSettingsPage::updateInstallRequested);
        connect(updateCheck, &UpdateCheck::checkStarted, result, [checkNow, result] {
            checkNow->setEnabled(false);
            sayUpdateResult(result, Text::SettingsUpdateChecking, QString());
        });
        connect(updateCheck, &UpdateCheck::upToDate, result, [checkNow, install, result] {
            checkNow->setEnabled(true);
            install->hide();
            sayUpdateResult(result, Text::SettingsUpdateLatest, QString());
        });
        connect(updateCheck, &UpdateCheck::updateAvailable, result,
                [checkNow, install, result](const QString& version) {
                    checkNow->setEnabled(true);
                    install->show();
                    sayUpdateResult(result, Text::SettingsUpdateAvailable, version);
                });
        // A version found before stays on offer when a later check fails.
        connect(updateCheck, &UpdateCheck::updateCheckFailed, result, [checkNow, result] {
            checkNow->setEnabled(true);
            sayUpdateResult(result, Text::SettingsUpdateFailed, QString());
        });
    }
#else
    // Without the update check there is nothing to switch: the old box did nothing here.
    std::ignore = updateCheck;
#endif

    QVBoxLayout* const parts = group(page, nullptr, QStringLiteral("parts"));
    addFacts(parts, {{Text::SettingsToxcore, toxcore, "settingsToxcore", false},
                     {Text::SettingsQt, QStringLiteral(QT_VERSION_STR), "settingsQt", false}});

    // The licence notice, in the words it is published in, after the words on qTox and its contributors.
    QVBoxLayout* const licence = group(page, words(Text::SettingsLicense), QStringLiteral("licence"));
    note(licence, words(Text::SettingsBasedOn));
    addLink(licence, nullptr, words(Text::SettingsContributors), "https://github.com/qTox/qTox/graphs/contributors",
            "settingsContributors");
    QLabel* const licenceText = label(TextRole::Caption, Color::Ink2, page.content, nullptr);
    licenceText->setObjectName(QStringLiteral("settingsLicense"));
    licenceText->setText(QStringLiteral(
        "Khandaq Messenger, a modified work based on qTox. Copyright © 2026 Khandaq Project.\n"
        "Copyright © 2014-2020 by The qTox Project Contributors\n\n"
        "qTox is a Qt-based graphical interface for Tox.\n\n"
        "qTox is libre software: you can redistribute it and/or modify it under the terms of the "
        "GNU General Public License as published by the Free Software Foundation, either version 3 "
        "of the License, or (at your option) any later version.\n\n"
        "qTox is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without "
        "even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the "
        "GNU General Public License for more details.\n\n"
        "You should have received a copy of the GNU General Public License along with this "
        "program. If not, see https://www.gnu.org/copyleft/gpl.html."));
    licenceText->setTextInteractionFlags(Qt::TextSelectableByMouse);
    // Published in English only, it reads left to right in every language.
    licenceText->setLayoutDirection(Qt::LeftToRight);
    licence->addWidget(licenceText);
    // The full text the notice points to, a link as it was in the old About tab; the name of the
    // licence is not translated.
    auto* const gpl = new AirButton(AirButton::Kind::Quiet, page.content);
    gpl->setObjectName(QStringLiteral("settingsGpl"));
    gpl->setText(QStringLiteral("GNU GPL v3"));
    connect(gpl, &AirButton::clicked, gpl, [] {
        QDesktopServices::openUrl(QUrl(QStringLiteral("https://www.gnu.org/copyleft/gpl.html")));
    });
    licence->addWidget(gpl, 0, Qt::AlignLeading);
    page.column->addStretch(1);
}

// ---- The page ----

void AirSettingsPage::showIn(ContentLayout* contentLayout)
{
    contentLayout->setFlush(true);
    contentLayout->mainContent->layout()->addWidget(this);
    show();
    refresh();
}

bool AirSettingsPage::isShown() const
{
    if (!isVisible()) {
        return false;
    }
    if (QWindow* const handle = window()->windowHandle()) {
        handle->alert(0);
    }
    return true;
}

void AirSettingsPage::showSection(Section section)
{
    const QWidget* const before = stack->currentWidget();
    // KHANDAQ (task 16, stage 2b, part 3): leaving Your colours for a section writes nothing.
    if (coloursPage && before == coloursPage) {
        coloursPage->cancel();
    }
    // KHANDAQ (task 16, stage 3): and Chat wallpaper too.
    if (wallpaperPage && before == wallpaperPage) {
        wallpaperPage->cancel();
    }
    // KHANDAQ (task 16, stage 5): and Import appearance: what was read goes.
    if (importPage && before == importPage) {
        importPage->cancel();
    }
    if (section != currentSection()) {
        emit soundPreviewStopped();
        // KHANDAQ (task 16, stage 2b, part 2): leaving Appearance cancels a theme previewed.
        cancelTheme();
    }
    int from = -1;
    int to = -1;
    // KHANDAQ (K5, X-2): from the page of a row, as from its section.
    const Section shownBefore = currentSection();
    bool beforeShown = false;
    for (const Page& page : pages) {
        beforeShown = beforeShown || page.scroller == before;
    }
    for (const Page& sub : subPages) {
        beforeShown = beforeShown || sub.scroller == before;
    }
    for (size_t at = 0; at < pages.size(); ++at) {
        const Page& page = pages[at];
        const bool chosen = page.section == section;
        page.button->setChecked(chosen);
        if (beforeShown && page.section == shownBefore) {
            from = static_cast<int>(at);
        }
        if (chosen) {
            to = static_cast<int>(at);
            stack->setCurrentWidget(page.scroller);
            page.scroller->verticalScrollBar()->setValue(0);
        }
    }
    if (from >= 0 && to >= 0 && from != to && isVisible()) {
        slideIn(pages[static_cast<size_t>(to)].scroller, to > from);
    }
}

void AirSettingsPage::slideIn(QWidget* pane, bool down)
{
    // One section at a time: a slide still on its way ends where it was going.
    if (slide) {
        slide->setCurrentTime(slide->totalDuration());
    }
    // The section rises into place from the side it lies on in the list, and fades in; with less
    // motion it only fades (DESIGN.md, "Motion").
    const bool travel = !air().reducedMotion();
    const int shift = travel ? (down ? Space::s24 : -Space::s24) : 0;
    const QPoint home = stack->contentsRect().topLeft();
    auto* const fade = new QGraphicsOpacityEffect(pane);
    fade->setOpacity(0.0);
    pane->setGraphicsEffect(fade);
    pane->move(home + QPoint(0, shift));
    const QPointer<QGraphicsOpacityEffect> effect(fade);
    auto* const animation = new QVariantAnimation(this);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    animation->setDuration(
        air().duration(travel ? AirTokens::Motion::layout : AirTokens::Motion::state));
    animation->setEasingCurve(air().easeOut());
    const QPointer<QWidget> target(pane);
    connect(animation, &QVariantAnimation::valueChanged, this,
            [target, effect, home, shift](const QVariant& value) {
                if (!target || !effect) {
                    return;
                }
                const qreal progress = value.toReal();
                effect->setOpacity(progress);
                target->move(home + QPoint(0, qRound(shift * (1.0 - progress))));
            });
    connect(animation, &QVariantAnimation::finished, this, [target, home] {
        if (target) {
            target->setGraphicsEffect(nullptr);
            target->move(home);
        }
    });
    slide = animation;
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

AirSettingsPage::Section AirSettingsPage::currentSection() const
{
    for (const Page& page : pages) {
        if (stack->currentWidget() == page.scroller) {
            return page.section;
        }
    }
    // KHANDAQ (K5, X-2): the page a row opened stands under its section.
    for (const Page& sub : subPages) {
        if (stack->currentWidget() == sub.scroller) {
            return sub.section;
        }
    }
    return Section::Appearance;
}

bool AirSettingsPage::sectionNamed(const QString& name, Section* section)
{
    for (int index = 0; index < sectionCount; ++index) {
        if (name == QLatin1String(sectionNames[index])) {
            *section = static_cast<Section>(index);
            return true;
        }
    }
    return false;
}

void AirSettingsPage::stepSection(int step)
{
    const int count = static_cast<int>(pages.size());
    const Section current = currentSection();
    int index = 0;
    while (index < count && pages[static_cast<size_t>(index)].section != current) {
        ++index;
    }
    const int next = std::min(count - 1, std::max(0, index + step));
    const Page& page = pages[static_cast<size_t>(next)];
    showSection(page.section);
    page.button->setFocus(Qt::TabFocusReason);
}

void AirSettingsPage::refresh()
{
    for (const auto& read : readers) {
        read();
    }
    refreshStates();
}

void AirSettingsPage::refreshStates()
{
    for (const auto& enable : enablers) {
        enable();
    }
    for (const auto& detail : details) {
        const QString text = detail.second();
        detail.first->setText(text);
        detail.first->setVisible(!text.isEmpty());
    }
}

void AirSettingsPage::retranslate()
{
    for (const auto& put : wordings) {
        put();
    }
    refreshStates();
    arrangeNavigation();
}

void AirSettingsPage::restyle()
{
    // The legacy sheet of the window paints scroll areas white; the page paints its own ground.
    for (const std::vector<Page>* const list : {&pages, &subPages}) {
        for (const Page& page : *list) {
            page.scroller->setStyleSheet(QStringLiteral("QScrollArea { background: transparent; }"));
            page.scroller->viewport()->setAutoFillBackground(false);
            page.content->setAutoFillBackground(false);
        }
    }
    if (deviceForm) {
        // The window's legacy sheet draws its lists with no border and no sign of the focus. Here a
        // list keeps a clear border as wide as the focus ring, which takes the focus colour while
        // the list has the focus; with the padding it gives the list the size it had.
        deviceForm->setStyleSheet(
            QStringLiteral("QComboBox { border: %1px solid transparent; padding: %2px %3px; }"
                           " QComboBox:focus { border-color: %4; }")
                .arg(static_cast<int>(Stroke::focus))
                .arg(Space::s4)
                .arg(Space::s8)
                .arg(air().color(Color::Focus).name()));
        // KHANDAQ (K5, X-2): the line under each row of the call settings, which were tooltips, in the words of a line
        // of the page.
        for (QLabel* const line : deviceForm->findChildren<QLabel*>()) {
            if (line->property("airNote").toBool()) {
                line->setFont(air().font(TextRole::Caption));
                AirPaint::textColor(line, air().color(Color::Ink3));
            }
        }
    }
    for (QLabel* const made : findChildren<QLabel*>()) {
        const QVariant role = made->property(roleProperty);
        if (role.isValid()) {
            made->setFont(air().font(static_cast<TextRole>(role.toInt())));
            AirPaint::textColor(made,
                                air().color(static_cast<Color>(made->property(colorProperty).toInt())));
        }
    }
    // The heading of a section stands on the line of the page's name, by their baselines.
    const int lift = QFontMetrics(air().font(TextRole::Display)).ascent()
                     - QFontMetrics(air().font(TextRole::Heading)).ascent();
    const int top = navigationColumn->contentsMargins().top() + std::max(0, lift);
    for (const std::vector<Page>* const list : {&pages, &subPages}) {
        for (const Page& page : *list) {
            page.column->setContentsMargins(Space::s32, top, Space::s32, Space::s48);
        }
    }
    if (coloursPage) {
        coloursPage->setMargins(QMargins(Space::s32, top, Space::s32, Space::s48));
    }
    if (wallpaperPage) {
        wallpaperPage->setMargins(QMargins(Space::s32, top, Space::s32, Space::s48));
    }
    if (exportPage) {
        exportPage->setMargins(QMargins(Space::s32, top, Space::s32, Space::s48));
    }
    if (importPage) {
        importPage->setMargins(QMargins(Space::s32, top, Space::s32, Space::s48));
    }
    arrangeNavigation();
    update();
}

void AirSettingsPage::alignLabels()
{
    // Words stand at the start edge of the interface whatever their script, as on You.
    for (QLabel* const made : findChildren<QLabel*>()) {
        if (made->property(roleProperty).isValid()) {
            made->setAlignment(
                QStyle::visualAlignment(made->layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        }
    }
}

void AirSettingsPage::arrangeNavigation()
{
    // The column takes the width of its longest section, within the bounds of the list column.
    int widest = navigationTitle->sizeHint().width();
    for (const Page& page : pages) {
        widest = std::max(widest, page.button->sizeHint().width());
    }
    if (languageEntry) {
        widest = std::max(widest, languageEntry->sizeHint().width());
    }
    const QMargins margins = navigationColumn->contentsMargins();
    const int width = std::min(std::max(widest + margins.left() + margins.right(), Space::s64 * 3),
                               Size::listColumn - Space::s64);
    navigation->setFixedWidth(width);
}

void AirSettingsPage::say(const QString& text)
{
    if (isVisible()) {
        AirToast::post(this, text);
    }
}

void AirSettingsPage::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), air().color(Color::Surface));
    // The sections and what they hold are parted by a hairline, as the list and the chat are.
    const int x = layoutDirection() == Qt::RightToLeft ? navigation->x() - 1
                                                       : navigation->x() + navigation->width();
    painter.fillRect(QRect(x, 0, static_cast<int>(Stroke::hairline), height()),
                     air().color(Color::Line));
}

void AirSettingsPage::changeEvent(QEvent* event)
{
    // The labels have taken the new direction already: Qt turns the children first.
    if (event->type() == QEvent::LayoutDirectionChange) {
        alignLabels();
    }
    QWidget::changeEvent(event);
}

void AirSettingsPage::showEvent(QShowEvent* event)
{
    // What changed elsewhere (the tray menu, a group dossier) shows when the page does.
    refresh();
    QWidget::showEvent(event);
}

void AirSettingsPage::hideEvent(QHideEvent* event)
{
    // KHANDAQ (sounds v2, 30.11.2026): leaving the screen stops a preview of a set (rule 9).
    emit soundPreviewStopped();
    // KHANDAQ (task 16, stage 2b, part 2): and a theme previewed goes back: the settings close, the
    // window is hidden or minimised. Your colours lose what was chosen and stay (part 3).
    cancelTheme();
    if (coloursPage) {
        coloursPage->cancel();
    }
    // KHANDAQ (task 16, stage 3): Chat wallpaper loses what was chosen and stays, as Your colours.
    if (wallpaperPage) {
        wallpaperPage->cancel();
    }
    QWidget::hideEvent(event);
}

bool AirSettingsPage::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == appearanceScroller && event->type() == QEvent::Resize) {
        placePreviewBar();
    }
    // Up and Down go through the sections, as through the rows of a list.
    auto* const widget = qobject_cast<QWidget*>(watched);
    if (event->type() == QEvent::KeyPress && widget && navigation->isAncestorOf(widget)) {
        const int key = static_cast<QKeyEvent*>(event)->key();
        if (key == Qt::Key_Up || key == Qt::Key_Down) {
            stepSection(key == Qt::Key_Down ? 1 : -1);
            return true;
        }
    }
    return QWidget::eventFilter(watched, event);
}
