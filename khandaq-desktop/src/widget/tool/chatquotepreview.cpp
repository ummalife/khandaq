/*
    Copyright © 2026 The Khandaq Project Contributors

    This file is part of Khandaq, a Qt-based graphical interface for Tox.
*/

#include "chatquotepreview.h"

#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QEvent>
#include <QFontMetrics>
#include <QPainter>
#include <QStyle>

#include <algorithm>

using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
/** Two lines never hold more: a long selection is cut before it is laid out. */
constexpr int maxLaidOut = 1024;
constexpr int maxLines = 2;
/** A reply shows one line of the words it quotes, as on the phones. */
constexpr int replyLines = 1;

const AirStyle& air()
{
    return AirStyle::instance();
}
} // namespace

ChatQuotePreview::ChatQuotePreview(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("quotePreview"));
    setVisible(false);
    QSizePolicy policy(QSizePolicy::Preferred, QSizePolicy::Fixed);
    policy.setHeightForWidth(true);
    setSizePolicy(policy);

    closeButton = new AirIconButton(QStringLiteral("x"), this);
    closeButton->setObjectName(QStringLiteral("quotePreviewClose"));
    connect(closeButton, &AirIconButton::clicked, this, [this]() {
        clearQuote();
        emit cleared();
    });

    AirPaint::followTheme(this);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &ChatQuotePreview::restyle);
    retranslateUi();
    Translator::registerHandler(std::bind(&ChatQuotePreview::retranslateUi, this), this);
}

ChatQuotePreview::~ChatQuotePreview()
{
    Translator::unregister(this);
}

void ChatQuotePreview::setQuoteText(const QString& text)
{
    const QString words = text.trimmed();
    if (words.isEmpty()) {
        clearQuote();
        return;
    }

    quote = words;
    replying = false;
    editing = false;
    replyMeta = Air::ReplyMeta{};
    replyName.clear();
    replyToSelf = false;
    retranslateUi();
    setAccessibleDescription(quote);
    setVisible(true);
    updateGeometry();
    update();
    emit changed();
}

void ChatQuotePreview::setEdit(const QString& words)
{
    // "Editing" stands even over words with nothing to show.
    quote = Air::replyQuote(words);
    replying = false;
    editing = true;
    replyMeta = Air::ReplyMeta{};
    replyName.clear();
    replyToSelf = false;
    retranslateUi();
    // KHANDAQ (28.11.2026): words that are a place are said by its name, as the bar shows them.
    setAccessibleDescription(AirStrings::shownWords(quote));
    setVisible(true);
    updateGeometry();
    update();
    emit changed();
}

void ChatQuotePreview::setReply(const Air::ReplyMeta& meta, const QString& name, bool self,
                                const QString& shown)
{
    const QString words = Air::replyQuote(meta.words);
    if (words.isEmpty()) {
        clearQuote();
        return;
    }

    // KHANDAQ (task 25, batch 0): the bar says the words of our language when the reply carries
    // others, a label in words every client reads (AirStrings::wireText).
    const QString seen = Air::replyQuote(shown);
    quote = seen.isEmpty() ? words : seen;
    replying = true;
    editing = false;
    replyMeta = meta;
    replyName = name;
    replyToSelf = self;
    retranslateUi();
    setAccessibleDescription(AirStrings::shownQuote(quote));
    setVisible(true);
    updateGeometry();
    update();
    emit changed();
}

void ChatQuotePreview::clearQuote()
{
    const bool had = !quote.isEmpty() || editing;
    quote.clear();
    const bool wasReply = replying || editing;
    replying = false;
    editing = false;
    replyMeta = Air::ReplyMeta{};
    replyName.clear();
    replyToSelf = false;
    if (wasReply) {
        retranslateUi();
    }
    setAccessibleDescription(QString());
    setVisible(false);
    if (had) {
        emit changed();
    }
}

bool ChatQuotePreview::hasQuote() const
{
    return !quote.isEmpty() && !editing;
}

bool ChatQuotePreview::isEdit() const
{
    return editing;
}

bool ChatQuotePreview::isReply() const
{
    return replying;
}

const Air::ReplyMeta& ChatQuotePreview::reply() const
{
    return replyMeta;
}

QString ChatQuotePreview::replyAuthorName() const
{
    return replyName;
}

bool ChatQuotePreview::repliesToSelf() const
{
    return replyToSelf;
}

QString ChatQuotePreview::quoteText() const
{
    return quote;
}

QStringList ChatQuotePreview::shownLines(int width) const
{
    // KHANDAQ (28.11.2026): a reply to a place shows its name and coordinates; the reply goes out
    // with the words the place came as (replyMeta). So does an edit of words that are a place.
    // KHANDAQ (inbox #84): a reply that quotes a voice note by its file's name says "Voice message".
    const QString shown = replying  ? AirStrings::shownQuote(quote)
                          : editing ? AirStrings::shownWords(quote)
                                    : quote;
    return AirPaint::linesOf(shown.left(maxLaidOut), air().font(TextRole::Body),
                             textRect(width).width(), replying || editing ? replyLines : maxLines);
}

bool ChatQuotePreview::hasHeightForWidth() const
{
    return true;
}

int ChatQuotePreview::heightForWidth(int width) const
{
    const int lines = std::max(1, static_cast<int>(shownLines(width).size()));
    return Space::s8 + air().lineHeight(TextRole::Caption) + Space::s2
           + lines * air().lineHeight(TextRole::Body) + Space::s8;
}

QSize ChatQuotePreview::sizeHint() const
{
    const int width = this->width() > 0 ? this->width() : Size::textMeasure;
    return QSize(width, heightForWidth(width));
}

QSize ChatQuotePreview::minimumSizeHint() const
{
    return QSize(Space::s12 + Space::s48 + Space::s8 + Size::control + Space::s4,
                 heightForWidth(width()));
}

QRect ChatQuotePreview::textRect(int width) const
{
    const int room = width - Space::s12 - Space::s8 - Size::control - Space::s4;
    const QRect logical(Space::s12, Space::s8, std::max(0, room), std::max(0, height() - Space::s16));
    return QStyle::visualRect(layoutDirection(), QRect(0, 0, width, height()), logical);
}

void ChatQuotePreview::placeButton()
{
    const QRect logical(width() - Space::s4 - Size::control, (height() - Size::control) / 2,
                        Size::control, Size::control);
    closeButton->setGeometry(QStyle::visualRect(layoutDirection(), rect(), logical));
}

void ChatQuotePreview::retranslateUi()
{
    using AirStrings::Text;
    if (replying) {
        // As the phones name it: "In reply to Yusuf", or "In reply to yourself" over an entry of ours
        // (0.2.59: "In reply to" + "You" put "You" in the wrong grammatical case in Russian), or
        // "Reply to a message" that the head names nobody of (inbox #115).
        title = AirStrings::replyTitle(replyName, replyToSelf);
    } else if (editing) {
        title = AirStrings::text(Text::NoteEditing);
    } else {
        title = tr("Quote");
    }
    setAccessibleName(title);
    const QString cancel = replying  ? AirStrings::text(Text::ReplyCancel)
                           : editing ? AirStrings::text(Text::NoteEditCancel)
                                     : tr("Cancel quote");
    closeButton->setToolTip(cancel);
    closeButton->setAccessibleName(cancel);
    update();
}

void ChatQuotePreview::restyle()
{
    updateGeometry();
    update();
}

void ChatQuotePreview::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    // Set off by its ground, as every card is: no frame and no stripe at its side.
    AirPaint::box(painter, QRectF(rect()), Radius::field, air().color(Color::Sunken), QColor());

    const QRect area = textRect(width());
    const int start = QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft) | Qt::AlignVCenter
                      | Qt::TextSingleLine;
    const QFont caption = air().font(TextRole::Caption);
    const int captionLine = air().lineHeight(TextRole::Caption);
    painter.setFont(caption);
    painter.setPen(air().color(Color::Ink3));
    painter.drawText(QRect(area.x(), area.y(), area.width(), captionLine), start,
                     QFontMetrics(caption).elidedText(title, Qt::ElideRight, area.width()));

    painter.setFont(air().font(TextRole::Body));
    painter.setPen(air().color(Color::Ink2));
    const int bodyLine = air().lineHeight(TextRole::Body);
    int top = area.y() + captionLine + Space::s2;
    for (const QString& line : shownLines(width())) {
        AirPaint::ownText(painter, QRect(area.x(), top, area.width(), bodyLine), start, line);
        top += bodyLine;
    }
}

void ChatQuotePreview::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    placeButton();
    // The words may take one line more or less at the new width.
    if (heightForWidth(width()) != height()) {
        updateGeometry();
    }
}

void ChatQuotePreview::changeEvent(QEvent* event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::LayoutDirectionChange) {
        placeButton();
        update();
    }
}
