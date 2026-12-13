/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "chatformheader.h"

#include "src/model/names/namerules.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airownname.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QEvent>
#include <QHBoxLayout>
#include <QLabel>
#include <QPainter>
#include <QPushButton>
#include <QTextDocument>
#include <QVBoxLayout>
#include <QVariantAnimation>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Motion = AirTokens::Motion;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

const QString STYLE_PATH = QStringLiteral("chatForm/buttons.css");

const QString STATE_NAME[] = {
    QString{},
    QStringLiteral("green"),
    QStringLiteral("red"),
    QStringLiteral("yellow"),
    QStringLiteral("yellow"),
};

template <class T, class Fun>
QPushButton* createButton(const QString& name, T* self, Fun onClickSlot,
    Settings& settings, Style& style)
{
    QPushButton* btn = new QPushButton();
    btn->setAttribute(Qt::WA_LayoutUsesWidgetRect);
    btn->setObjectName(name);
    btn->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    QObject::connect(btn, &QPushButton::clicked, self, onClickSlot);
    return btn;
}

void setToolTipAndName(QAbstractButton* button, const QString& text)
{
    button->setToolTip(text);
    button->setAccessibleName(text);
}

template<class State>
void setStateName(QAbstractButton* btn, State state)
{
    const int index = static_cast<int>(state);
    btn->setProperty("state", STATE_NAME[index]);
    btn->setEnabled(index != 0);
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 3): the timer of auto-delete at the
 * picture: the clock on a round plate of the head's ground, ringed so that it stands apart from a
 * photo under it.
 */
class TimerMark : public QWidget
{
    /** Half the tile's side: the mark covers a corner of the picture, not the picture. */
    static constexpr int clockSize = 12;

public:
    explicit TimerMark(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("chatAutoDeleteTimer"));
        setAttribute(Qt::WA_TransparentForMouseEvents);
        setFixedSize(clockSize + 2 * Space::s2, clockSize + 2 * Space::s2);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(QPen(air().color(Color::Line), Stroke::hairline));
        painter.setBrush(air().color(Color::Bg));
        const qreal inset = Stroke::hairline / 2.0;
        painter.drawEllipse(QRectF(rect()).adjusted(inset, inset, -inset, -inset));
        const QPixmap clock = air().icon(QStringLiteral("clock"), air().color(Color::Ink2),
                                         clockSize, devicePixelRatioF());
        painter.drawPixmap(Space::s2, Space::s2, clock);
    }
};

void setInk(QLabel* label, TextRole role, Color ink)
{
    label->setFont(air().font(role));
    QPalette palette = label->palette();
    palette.setColor(QPalette::WindowText, air().color(ink));
    label->setPalette(palette);
}

} // namespace

namespace ChatFormHeaderParts {

/**
 * The name with its chevron and the presence line under it, as one button: a click anywhere on
 * it unfolds the dossier. The labels inside leave their clicks to it.
 */
class Title : public QAbstractButton
{
public:
    explicit Title(QWidget* parent)
        : QAbstractButton(parent)
    {
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Preferred);
    }

    void setChevronVisible(bool visible)
    {
        chevron = visible;
        update();
    }

    void setOpen(bool open)
    {
        const qreal target = open ? 180.0 : 0.0;
        if (motion) {
            motion->stop();
        }
        if (qFuzzyCompare(angle + 1.0, target + 1.0)) {
            return;
        }
        if (air().reducedMotion() || !isVisible()) {
            angle = target;
            update();
            return;
        }
        auto* const animation = new QVariantAnimation(this);
        animation->setStartValue(angle);
        animation->setEndValue(target);
        animation->setDuration(air().duration(Motion::reveal));
        animation->setEasingCurve(air().easeOut());
        connect(animation, &QVariantAnimation::valueChanged, this, [this](const QVariant& value) {
            angle = value.toReal();
            update();
        });
        motion = animation;
        animation->start(QAbstractAnimation::DeleteWhenStopped);
    }

    /** Where the chevron sits: right after the name, centred on its line. */
    void setNameWidget(QWidget* name)
    {
        nameWidget = name;
        name->installEventFilter(this);
    }

protected:
    void paintEvent(QPaintEvent* event) override;

    bool eventFilter(QObject* watched, QEvent* event) override
    {
        // KHANDAQ (parity GRP-05, 02.12.2026): the chevron stands out of the name's label, so a
        // name that moves or changes its width repaints the title, and the old chevron goes.
        if (watched == nameWidget && chevron
            && (event->type() == QEvent::Move || event->type() == QEvent::Resize)) {
            update();
        }
        return QAbstractButton::eventFilter(watched, event);
    }

    void enterEvent(QEvent* event) override
    {
        update();
        QAbstractButton::enterEvent(event);
    }

    void leaveEvent(QEvent* event) override
    {
        update();
        QAbstractButton::leaveEvent(event);
    }

private:
    QWidget* nameWidget = nullptr;
    bool chevron = false;
    qreal angle = 0;
    QPointer<QVariantAnimation> motion;
};

void Title::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    if (chevron && nameWidget) {
        const QRect name = nameWidget->geometry();
        const int side = Size::iconSmall;
        const bool rtl = layoutDirection() == Qt::RightToLeft;
        const qreal x = rtl ? name.left() - Space::s4 - side : name.right() + 1 + Space::s4;
        const QPointF centre(x + side / 2.0, name.center().y() + 1);
        const QColor ink = underMouse() ? air().color(Color::Ink) : air().color(Color::Ink2);
        const QPixmap glyph =
            air().icon(QStringLiteral("chevron-down"), ink, side, devicePixelRatioF());
        painter.save();
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        painter.translate(centre);
        painter.rotate(angle);
        painter.drawPixmap(QPointF(-side / 2.0, -side / 2.0), glyph);
        painter.restore();
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), AirTokens::Radius::control);
    }
}

} // namespace ChatFormHeaderParts

ChatFormHeader::ChatFormHeader(Settings& settings_, Style& style_, QWidget* parent)
    : QWidget(parent)
    , mode{Mode::AV}
    , callState{CallButtonState::Disabled}
    , videoState{CallButtonState::Disabled}
    , volState{ToolButtonState::Disabled}
    , micState{ToolButtonState::Disabled}
    , settings{settings_}
    , style{style_}
{
    // sg-dossier-head: 12 px above and 16 px at the sides, closed by a line (paintEvent).
    column = new QVBoxLayout(this);
    column->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s10);
    column->setSpacing(Space::s8);

    auto* const headLayout = new QHBoxLayout();
    headLayout->setContentsMargins(0, 0, 0, 0);
    headLayout->setSpacing(Space::s12);

    tile = new AirTile(Size::tileDesk, this);
    timerMark = new TimerMark(tile);
    timerMark->hide();

    title = new ChatFormHeaderParts::Title(this);
    title->setObjectName(QStringLiteral("chatTitle"));
    auto* const titleLayout = new QVBoxLayout(title);
    titleLayout->setContentsMargins(0, 0, 0, 0);
    titleLayout->setSpacing(Space::s2);

    auto* const nameLine = new QHBoxLayout();
    nameLine->setContentsMargins(0, 0, 0, 0);
    nameLine->setSpacing(0);
    nameLabel = new CroppingLabel(title);
    nameLabel->setObjectName("nameLabel");
    nameLabel->setTextFormat(Qt::PlainText);
    nameLabel->setEditable(true);
    connect(nameLabel, &CroppingLabel::editFinished, this, &ChatFormHeader::nameChanged);
    // The edit over, the label fits its name again and the chevron comes back after it.
    connect(nameLabel, &CroppingLabel::editRemoved, this, [this] {
        nameLabel->minimizeMaximumWidth();
        nameLabel->setMinimumHeight(0);
        nameLabel->setMaximumHeight(QWIDGETSIZE_MAX);
        title->layout()->setSpacing(Space::s2);
        title->setChevronVisible(dossierEnabled);
    });
    title->setNameWidget(nameLabel);
    // The label grows up to its name and no further, so the chevron follows the name; the
    // stretch after it takes the rest of the line.
    nameLine->addWidget(nameLabel, 1);
    nameLine->addSpacing(Space::s4 + Size::iconSmall);
    nameLine->addStretch(0);
    titleLayout->addLayout(nameLine);

    // kq-presence: the words alone (task 19A: no link mark; the link is the dossier's).
    auto* const presenceLine = new QHBoxLayout();
    presenceLine->setContentsMargins(0, 0, 0, 0);
    presenceLine->setSpacing(0);
    // KHANDAQ (inbox #81): the line may name a group, up to 48 bytes long: it ends in an ellipsis,
    // with the whole line in its tooltip, rather than widening the column.
    presenceLabel = new CroppingLabel(title);
    presenceLabel->setTextFormat(Qt::PlainText);
    presenceLine->addWidget(presenceLabel, 1);
    titleLayout->addLayout(presenceLine);
    presenceLabel->hide();
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): what is wrong with a name typed in the rename,
    // under it (checkRenameAsName).
    renameNote = new QLabel(title);
    renameNote->setObjectName(QStringLiteral("renameNote"));
    renameNote->setTextFormat(Qt::PlainText);
    renameNote->setWordWrap(true);
    renameNote->hide();
    titleLayout->addWidget(renameNote);

    // What the forms add under the name: the members of a group, the time of a call.
    headTextLayout = new QVBoxLayout();
    headTextLayout->setContentsMargins(0, 0, 0, 0);
    headTextLayout->setSpacing(Space::s2);

    auto* const textColumn = new QVBoxLayout();
    textColumn->setContentsMargins(0, 0, 0, 0);
    textColumn->setSpacing(Space::s2);
    textColumn->addWidget(title);
    textColumn->addLayout(headTextLayout);

    notificationsButton = new AirIconButton(QStringLiteral("bell"), this);
    notificationsButton->setObjectName(QStringLiteral("chatNotifications"));
    notificationsButton->hide();
    connect(notificationsButton, &AirIconButton::clicked, this, [this] {
        const QRect button = notificationsButton->rect();
        const QPoint start =
            layoutDirection() == Qt::RightToLeft ? button.bottomRight() : button.bottomLeft();
        emit notificationsMenuRequested(notificationsButton->mapToGlobal(start));
    });
    searchButton = new AirIconButton(QStringLiteral("search"), this);
    videoButton = new AirIconButton(QStringLiteral("video"), this);
    callButton = new AirIconButton(QStringLiteral("phone"), this);
    videoButton->setObjectName(QStringLiteral("chatVideoCall"));
    callButton->setObjectName(QStringLiteral("chatCall"));
    connect(searchButton, &AirIconButton::clicked, this, &ChatFormHeader::searchRequested);
    connect(videoButton, &AirIconButton::clicked, this, &ChatFormHeader::videoCallTriggered);
    connect(callButton, &AirIconButton::clicked, this, &ChatFormHeader::callTriggered);
    connect(title, &QAbstractButton::clicked, this, [this] {
        if (dossierEnabled) {
            emit dossierToggled();
        }
    });

    // The microphone and sound switches of a call are on its band now; these stay hidden.
    micButton = createButton("micButton", this, &ChatFormHeader::micMuteToggle, settings, style);
    volButton = createButton("volButton", this, &ChatFormHeader::volMuteToggle, settings, style);
    micButton->hide();
    volButton->hide();

    auto* const actions = new QHBoxLayout();
    actions->setContentsMargins(0, 0, 0, 0);
    actions->setSpacing(Space::s4);
    actions->addWidget(micButton);
    actions->addWidget(volButton);
    actions->addWidget(notificationsButton);
    actions->addWidget(searchButton);
    actions->addWidget(videoButton);
    actions->addWidget(callButton);

    headLayout->addWidget(tile, 0, Qt::AlignTop);
    headLayout->addLayout(textColumn, 1);
    headLayout->addLayout(actions);
    headLayout->setAlignment(actions, Qt::AlignTop);
    column->addLayout(headLayout);

    setDossierEnabled(false);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &ChatFormHeader::restyle);
    restyle();

    updateButtonsView();
    Translator::registerHandler(std::bind(&ChatFormHeader::retranslateUi, this), this);

    connect(&style, &Style::themeReload, this, &ChatFormHeader::reloadTheme);
}

ChatFormHeader::~ChatFormHeader()
{
    Translator::unregister(this);
}

void ChatFormHeader::setName(const QString& newName)
{
    nameLabel->setText(newName);
    // The label hugs the name, so the chevron follows it; a long name is cut with an ellipsis.
    nameLabel->minimizeMaximumWidth();
    nameLabel->setToolTip(Qt::convertFromPlainText(newName, Qt::WhiteSpaceNormal));
    title->setAccessibleName(newName);
}

void ChatFormHeader::setMode(ChatFormHeader::Mode mode_)
{
    mode = mode_;
    refreshCallButtons();
}

void ChatFormHeader::setCallsBusy(bool busy)
{
    callsBusy = busy;
    refreshCallButtons();
}

void ChatFormHeader::refreshCallButtons()
{
    callButton->setVisible((mode & Mode::Audio) && !callsBusy);
    videoButton->setVisible((mode & Mode::Video) && !callsBusy);
}

void ChatFormHeader::setTile(const QString& name, int tone, AirTile::Kind kind)
{
    tile->setPerson(name, tone);
    tile->setKind(kind);
}

void ChatFormHeader::setAutoDeleteTimer(const QString& spoken)
{
    // At the end corner of the picture, in the direction of the interface.
    const QSize tileSize = tile->sizeHint();
    const int x = layoutDirection() == Qt::RightToLeft ? 0 : tileSize.width() - timerMark->width();
    timerMark->move(x, tileSize.height() - timerMark->height());
    timerMark->setVisible(!spoken.isEmpty());
    timerMark->setAccessibleName(spoken);
    // Heard after the presence, as the phones say it.
    title->setAccessibleDescription(spoken);
    timerMark->update();
}

void ChatFormHeader::setPresence(const QString& text)
{
    presenceLabel->setText(text);
    presenceLabel->setVisible(!text.isEmpty());
}

void ChatFormHeader::setSubtitle(const QString& text)
{
    setPresence(text);
}

void ChatFormHeader::addBand(QWidget* band)
{
    auto* const holder = new QWidget(this);
    auto* const layout = new QHBoxLayout(holder);
    layout->setContentsMargins(Size::tileDesk + Space::s12, 0, 0, 0);
    layout->setSpacing(0);
    band->setParent(holder);
    layout->addWidget(band, 1);
    column->addWidget(holder);
    // The holder shows only with its band, so a hidden band leaves no gap in the column.
    holder->setVisible(!band->isHidden());
    band->installEventFilter(this);
}

bool ChatFormHeader::eventFilter(QObject* watched, QEvent* event)
{
    if (event->type() == QEvent::ShowToParent || event->type() == QEvent::HideToParent) {
        auto* const band = qobject_cast<QWidget*>(watched);
        QWidget* const holder = band ? band->parentWidget() : nullptr;
        if (holder && holder->parentWidget() == this) {
            holder->setVisible(event->type() == QEvent::ShowToParent);
        }
    }
    return QWidget::eventFilter(watched, event);
}

void ChatFormHeader::setDossierEnabled(bool enabled)
{
    dossierEnabled = enabled;
    title->setChevronVisible(enabled);
    title->setFocusPolicy(enabled ? Qt::StrongFocus : Qt::NoFocus);
    title->setCursor(enabled ? Qt::PointingHandCursor : Qt::ArrowCursor);
    retranslateUi();
}

void ChatFormHeader::setNameEditable(bool editable)
{
    nameLabel->setEditable(editable);
}

void ChatFormHeader::setGroupDossier(bool group)
{
    groupDossier = group;
    retranslateUi();
}

void ChatFormHeader::setDossierOpen(bool open)
{
    dossierOpen = open;
    title->setOpen(open);
    retranslateUi();
}

void ChatFormHeader::beginRename()
{
    // KHANDAQ (0.2.60): the field takes the whole line of the name. As wide as the name it was, it
    // cut the name and hid what was typed (users found renaming awkward); the chevron waits.
    title->setChevronVisible(false);
    nameLabel->setMaximumWidth(QWIDGETSIZE_MAX);
    // The frame of the field takes the 2 px between the name and the presence line, so the name
    // stays whole inside it and nothing under it moves. The line is as high as the label's hint.
    const int line = static_cast<const QLabel*>(nameLabel)->sizeHint().height();
    nameLabel->setFixedHeight(line + Space::s2);
    title->layout()->setSpacing(0);
    nameLabel->editBegin();
}

void ChatFormHeader::checkRenameAsName()
{
    if (renameCheck) {
        return;
    }
    // An emptied field takes the alias away: nothing is wrong with it.
    nameLabel->setEditCheck([](const QString& text) {
        return text.trimmed().isEmpty() || Names::validateOwnName(text).valid;
    });
    renameCheck = new AirNameCheck([this] { return renameTyped; },
                                   [this](const Names::Verdict& verdict) {
                                       const bool wrong =
                                           !verdict.valid && !renameTyped.trimmed().isEmpty();
                                       renameNote->setText(wrong ? Names::errorText(verdict)
                                                                 : QString());
                                       renameNote->setVisible(wrong);
                                   },
                                   this);
    connect(nameLabel, &CroppingLabel::editTextChanged, this, [this](const QString& text) {
        renameTyped = text;
        renameCheck->typed();
    });
    connect(nameLabel, &CroppingLabel::editRefused, this, [this] { renameCheck->now(); });
    connect(nameLabel, &CroppingLabel::editRemoved, this, [this] {
        renameCheck->stop();
        renameTyped.clear();
        renameNote->clear();
        renameNote->hide();
    });
}

void ChatFormHeader::setSearchVisible(bool visible)
{
    searchButton->setVisible(visible);
}

void ChatFormHeader::setNotificationsVisible(bool visible)
{
    notificationsButton->setVisible(visible);
}

void ChatFormHeader::setNotificationsMuted(bool muted_)
{
    if (muted == muted_) {
        return;
    }
    muted = muted_;
    notificationsButton->setIconName(muted ? QStringLiteral("bell-off") : QStringLiteral("bell"));
    retranslateUi();
}

bool ChatFormHeader::notificationsMuted() const
{
    return muted;
}

void ChatFormHeader::retranslateUi()
{
    setToolTipAndName(callButton, AirStrings::text(Text::ChatCall));
    setToolTipAndName(videoButton, AirStrings::text(Text::ChatVideo));
    setToolTipAndName(micButton,
                      AirStrings::text(micState == ToolButtonState::On ? Text::CallMicUnmute
                                                                       : Text::CallMicMute));
    setToolTipAndName(volButton,
                      AirStrings::text(volState == ToolButtonState::On ? Text::CallSoundUnmute
                                                                       : Text::CallSoundMute));
    notificationsButton->setToolTip(AirStrings::text(Text::MuteNotifications));
    notificationsButton->setAccessibleName(notificationsButton->toolTip());
    // A screen reader hears whether the chat is muted, as the bell shows it.
    notificationsButton->setAccessibleDescription(muted ? AirStrings::text(Text::DossierMutedNote)
                                                        : QString());
    searchButton->setToolTip(AirStrings::text(Text::ChatSearch));
    searchButton->setAccessibleName(searchButton->toolTip());
    const Text openHint = groupDossier ? Text::GroupDossierHint : Text::ChatDossierHint;
    title->setToolTip(dossierEnabled
                          ? AirStrings::text(dossierOpen ? Text::DossierCloseHint : openHint)
                          : QString());
}

void ChatFormHeader::updateButtonsView()
{
    setStateName(micButton, micState);
    setStateName(volButton, volState);
    callButton->setEnabled(callState != CallButtonState::Disabled);
    videoButton->setEnabled(videoState != CallButtonState::Disabled);
    // A call in progress, or one we are making, ends with the same button: it turns red.
    callButton->setDanger(callState == CallButtonState::InCall
                          || callState == CallButtonState::Outgoing);
    videoButton->setDanger(videoState == CallButtonState::InCall
                           || videoState == CallButtonState::Outgoing);
    retranslateUi();
    Style::repolish(micButton);
    Style::repolish(volButton);
}

void ChatFormHeader::updateExtensionSupport(ExtensionSet extensions)
{
    // The redesign shows no extension mark: what a message needs is negotiated quietly.
    std::ignore = extensions;
}

void ChatFormHeader::updateCallButtons(bool online, bool audio, bool video)
{
    std::ignore = online;
    const bool audioAvaliable = mode & Mode::Audio;
    const bool videoAvaliable = mode & Mode::Video;
    if (!audioAvaliable) {
        callState = CallButtonState::Disabled;
    } else if (video) {
        callState = CallButtonState::Disabled;
    } else if (audio) {
        callState = CallButtonState::InCall;
    } else {
        callState = CallButtonState::Avaliable;
    }

    if (!videoAvaliable) {
        videoState = CallButtonState::Disabled;
    } else if (video) {
        videoState = CallButtonState::InCall;
    } else if (audio) {
        videoState = CallButtonState::Disabled;
    } else {
        videoState = CallButtonState::Avaliable;
    }

    updateButtonsView();
}

void ChatFormHeader::updateMuteMicButton(bool active, bool inputMuted)
{
    micButton->setEnabled(active);
    if (active) {
        micState = inputMuted ? ToolButtonState::On : ToolButtonState::Off;
    } else {
        micState = ToolButtonState::Disabled;
    }

    updateButtonsView();
}

void ChatFormHeader::updateMuteVolButton(bool active, bool outputMuted)
{
    volButton->setEnabled(active);
    if (active) {
        volState = outputMuted ? ToolButtonState::On : ToolButtonState::Off;
    } else {
        volState = ToolButtonState::Disabled;
    }

    updateButtonsView();
}

void ChatFormHeader::setAvatar(const QPixmap &img)
{
    tile->setPhoto(img);
}

QSize ChatFormHeader::getAvatarSize() const
{
    return tile->sizeHint();
}

void ChatFormHeader::reloadTheme()
{
    volButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
    micButton->setStyleSheet(style.getStylesheet(STYLE_PATH, settings));
}

void ChatFormHeader::restyle()
{
    // The window's legacy sheet gives every QLineEdit 6 px of padding and white on the accent for a
    // selection: the field of a rename cut the name and, the name selected as it opens, hid it. The
    // label's own sheet is nearer to the field and wins over that one.
    const QString ink = air().color(Color::Ink).name(QColor::HexArgb);
    nameLabel->setStyleSheet(
        QStringLiteral("QLineEdit { background: %1; color: %2; border: %3px solid %4;"
                       " border-radius: %5px; padding: 0 %6px; margin: 0;"
                       " selection-background-color: %7; selection-color: %2; }")
            .arg(air().color(Color::Raised).name(QColor::HexArgb), ink)
            .arg(Stroke::hairline)
            .arg(air().color(Color::Focus).name(QColor::HexArgb))
            .arg(Radius::small)
            .arg(Space::s4)
            .arg(air().color(Color::Selected).name(QColor::HexArgb)));
    setInk(nameLabel, TextRole::Heading, Color::Ink);
    nameLabel->minimizeMaximumWidth();
    setInk(presenceLabel, TextRole::Caption, Color::Ink2);
    setInk(renameNote, TextRole::Caption, Color::Danger);
    update();
}

void ChatFormHeader::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    // The line that closes the head, across the whole column.
    painter.fillRect(QRect(0, height() - static_cast<int>(Stroke::hairline), width(),
                           static_cast<int>(Stroke::hairline)),
                     air().color(Color::Line));
}

void ChatFormHeader::addWidget(QWidget* widget, int stretch, Qt::Alignment alignment)
{
    headTextLayout->addWidget(widget, stretch, alignment);
}

void ChatFormHeader::addLayout(QLayout* layout)
{
    headTextLayout->addLayout(layout);
}

void ChatFormHeader::addStretch()
{
    headTextLayout->addStretch();
}
