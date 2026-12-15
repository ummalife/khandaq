/*
    Copyright © 2014-2019 by The qTox Project Contributors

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

#include "text.h"
#include "../customtextdocument.h"
#include "../documentcache.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airtypescale.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"

#include <QAbstractTextDocumentLayout>
#include <QApplication>
#include <QDebug>
#include <QDesktopServices>
#include <QFontMetrics>
#include <QGraphicsSceneMouseEvent>
#include <QPainter>
#include <QPalette>
#include <QStyle>
#include <QTextBlock>
#include <QTextCharFormat>
#include <QTextCursor>
#include <QTextFragment>
#include <QTextLayout>
#include <QUrl>

#include <algorithm>
#include <cmath>

namespace {
/** Whether two widths of a document are one, to the fraction a document lays out by. */
bool sameWidth(qreal one, qreal other)
{
    return qAbs(one - other) < 1.0 / 128;
}

/** Whether the words hold a letter written left to right or right to left. */
bool hasStrongLetter(const QString& words)
{
    for (int i = 0; i < words.size(); ++i) {
        uint code = words.at(i).unicode();
        if (words.at(i).isHighSurrogate() && i + 1 < words.size() && words.at(i + 1).isLowSurrogate()) {
            code = QChar::surrogateToUcs4(words.at(i), words.at(i + 1));
            ++i;
        }
        switch (QChar::direction(code)) {
        case QChar::DirL:
        case QChar::DirR:
        case QChar::DirAL:
            return true;
        default:
            break;
        }
    }
    return false;
}

/** Whether the words hold a figure, a decimal digit of any script. */
bool hasFigure(const QString& words)
{
    for (int i = 0; i < words.size(); ++i) {
        uint code = words.at(i).unicode();
        if (words.at(i).isHighSurrogate() && i + 1 < words.size() && words.at(i + 1).isLowSurrogate()) {
            code = QChar::surrogateToUcs4(words.at(i), words.at(i + 1));
            ++i;
        }
        if (QChar::category(code) == QChar::Number_DecimalDigit) {
            return true;
        }
    }
    return false;
}
} // namespace

Text::Text(DocumentCache& documentCache_, Settings& settings_, Style& style_,
    const QColor& custom, const QString& txt, const QFont& font, bool enableElide,
    const QString& rawText_, const TextType& type)
    : rawText(rawText_)
    , elide(enableElide)
    , defFont(font)
    , textType(type)
    , customColor(custom)
    , documentCache(documentCache_)
    , settings{settings_}
    , defStyleSheet(style_.getStylesheet(QStringLiteral("chatArea/innerStyle.css"), settings_, font))
    , style{style_}
{
    color = textColor();
    setText(txt);
    setAcceptedMouseButtons(Qt::LeftButton);
    setAcceptHoverEvents(true);
}

Text::Text(DocumentCache& documentCache_, Settings& settings_, Style& style_,
    const QString& txt, const QFont& font, bool enableElide, const QString& rawText_,
    const TextType& type)
    : Text(documentCache_, settings_, style_, style_.getColor(Style::ColorPalette::MainText),
        txt, font, enableElide, rawText_, type)
{
}

Text::~Text()
{
    if (doc)
        documentCache.push(doc);
}

void Text::setText(const QString& txt)
{
    text = txt;
    wordsChanged();
}

void Text::selectText(const QString& txt, const std::pair<int, int>& point)
{
    regenerate();

    if (!doc) {
        return;
    }

    auto cursor = doc->find(txt, point.first);

    selectText(cursor, point);
}

void Text::selectText(const QRegularExpression &exp, const std::pair<int, int>& point)
{
    regenerate();

    if (!doc) {
        return;
    }

    auto cursor = doc->find(exp, point.first);

    selectText(cursor, point);
}

void Text::deselectText()
{
    dirty = true;
    regenerate();
    update();
}

void Text::setSearchPlaces(const QVector<QPair<int, int>>& places)
{
    if (places == foundPlaces) {
        return;
    }
    foundPlaces = places;
    // A document out of view went back to the cache: the next one is filled with them.
    if (doc) {
        dirty = true;
        regenerate();
        update();
    }
}

QVector<QPair<int, int>> Text::searchPlaces() const
{
    return foundPlaces;
}

void Text::setWidth(float w)
{
    const qreal asked = static_cast<qreal>(w);
    followInterface();
    if (!dirty && sized && !elide && sameWidth(width, asked)) {
        // KHANDAQ (#102): a layout of the log passes over many lines in which nothing changed.
        if (!keepInMemory) {
            freeResources();
        }
        return;
    }
    width = asked;
    sized = false;
    // An elided text is cut to its width.
    dirty = dirty || elide;

    regenerate();
}

ChatLineContent::Measure Text::measureWithin(qreal most)
{
    followInterface();
    if (measuredWithin >= 0.0 && !dirty && measured.width <= most
        && (most <= measuredWithin || !measureWrapped)) {
        // In any width between, the lines break where they broke.
        return measured;
    }

    fillDocument(most);
    // The layout of the width asked for last is gone from the document.
    sized = false;

    measured = Measure();
    measured.width = qMin(most, std::ceil(doc->idealWidth()));
    measuredWithin = most;
    measureWrapped = false;
    const Qt::LayoutDirection interfaceDirection = QGuiApplication::layoutDirection();
    for (QTextBlock block = doc->begin(); block.isValid(); block = block.next()) {
        const QTextLayout* const blockLayout = block.layout();
        const int lines = blockLayout ? blockLayout->lineCount() : 0;
        if (lines == 0) {
            continue;
        }
        measureWrapped = measureWrapped || lines > 1;
        measured.lastLine =
            qMin(measured.width, std::ceil(blockLayout->lineAt(lines - 1).naturalTextWidth()));
        measured.runsWithInterface = block.textDirection() == interfaceDirection;
    }
    return measured;
}

void Text::wordsChanged()
{
    dirty = true;
    sized = false;
    measuredWithin = -1.0;
}

void Text::followInterface()
{
    if (filledEmoji != shownEmojiSide()
        || filledDirection != QGuiApplication::layoutDirection()) {
        wordsChanged();
    }
}

int Text::shownEmojiSide() const
{
    // An emoji alone is never smaller than one among words.
    return qMax(emojiSide, settings.getEmojiFontPointSize());
}

void Text::setDocumentMargin(qreal margin)
{
    documentMargin = margin;
    // As with setText(), the document takes it in when the line is laid out.
    wordsChanged();
}

void Text::setStartAligned(bool startAligned_)
{
    startAligned = startAligned_;
    wordsChanged();
}

void Text::setOwnDirection(bool ownDirection_)
{
    ownDirection = ownDirection_;
    wordsChanged();
}

void Text::setLineSpacing(qreal multiple)
{
    if (!qFuzzyCompare(lineSpacing, multiple)) {
        lineSpacing = multiple;
        wordsChanged();
    }
}

void Text::setArabicFamilies(const QStringList& families)
{
    if (arabicFamilies != families) {
        arabicFamilies = families;
        wordsChanged();
    }
}

void Text::followMessageText()
{
    followsMessageText = true;
    const AppearanceDocument::Text chosen = settings.getMessageText();
    setLineSpacing(Air::TypeScale::lineMultiple(chosen.spacing));
    setArabicFamilies(AirStyle::arabicRunFamilies(chosen.latin, chosen.arabic));
}

bool Text::runsAsInterface(const QString& paragraph)
{
    return !hasStrongLetter(paragraph) && !hasFigure(paragraph);
}

void Text::setEmojiSide(int side)
{
    if (emojiSide == side) {
        return;
    }
    emojiSide = side;
    wordsChanged();
}

void Text::selectionMouseMove(QPointF scenePos)
{
    if (!doc)
        return;

    int cur = cursorFromPos(scenePos);
    if (cur >= 0) {
        selectionEnd = cur;
        selectedText = extractSanitizedText(getSelectionStart(), getSelectionEnd());
    }

    update();
}

void Text::selectionStarted(QPointF scenePos)
{
    int cur = cursorFromPos(scenePos);
    if (cur >= 0) {
        selectionEnd = cur;
        selectionAnchor = cur;
    }
}

void Text::selectionCleared()
{
    selectedText.clear();
    selectedText.squeeze();

    // Do not reset selectionAnchor!
    selectionEnd = -1;

    update();
}

void Text::selectionDoubleClick(QPointF scenePos)
{
    if (!doc)
        return;

    int cur = cursorFromPos(scenePos);

    if (cur >= 0) {
        QTextCursor cursor(doc);
        cursor.setPosition(cur);
        cursor.select(QTextCursor::WordUnderCursor);

        selectionAnchor = cursor.selectionStart();
        selectionEnd = cursor.selectionEnd();

        selectedText = extractSanitizedText(getSelectionStart(), getSelectionEnd());
    }

    update();
}

void Text::selectionTripleClick(QPointF scenePos)
{
    if (!doc)
        return;

    int cur = cursorFromPos(scenePos);

    if (cur >= 0) {
        QTextCursor cursor(doc);
        cursor.setPosition(cur);
        cursor.select(QTextCursor::BlockUnderCursor);

        selectionAnchor = cursor.selectionStart();
        selectionEnd = cursor.selectionEnd();

        if (cursor.block().isValid() && cursor.block().blockNumber() != 0)
            selectionAnchor++;

        selectedText = extractSanitizedText(getSelectionStart(), getSelectionEnd());
    }

    update();
}

void Text::selectionFocusChanged(bool focusIn)
{
    selectionHasFocus = focusIn;
    update();
}

bool Text::isOverSelection(QPointF scenePos) const
{
    int cur = cursorFromPos(scenePos);
    if (getSelectionStart() < cur && getSelectionEnd() >= cur)
        return true;

    return false;
}

QString Text::getSelectedText() const
{
    return selectedText;
}

bool Text::menuTintHidesSelection() const
{
    // Without the focus, which an open menu takes, it is drawn lighter than the tint (paint).
    return selectionHasFocus && !selectedText.isEmpty();
}

void Text::fontChanged(const QFont& font)
{
    defFont = font;
    // KHANDAQ (task 16, hand pass 08.12.2026): the words of a message take the line spacing and the
    // Arabic faces of the new choice with its font.
    if (followsMessageText) {
        const AppearanceDocument::Text chosen = settings.getMessageText();
        lineSpacing = Air::TypeScale::lineMultiple(chosen.spacing);
        arabicFamilies = AirStyle::arabicRunFamilies(chosen.latin, chosen.arabic);
    }
    wordsChanged();
}

QRectF Text::boundingRect() const
{
    return QRectF(QPointF(0, 0), size);
}

void Text::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;

    if (!doc)
        return;

    painter->setClipRect(boundingRect());

    // draw selection
    QAbstractTextDocumentLayout::PaintContext ctx;
    QAbstractTextDocumentLayout::Selection sel;

    if (hasSelection()) {
        sel.cursor = QTextCursor(doc);
        sel.cursor.setPosition(getSelectionStart());
        sel.cursor.setPosition(getSelectionEnd(), QTextCursor::KeepAnchor);
    }

    const QColor selectionColor = style.getColor(Style::ColorPalette::SelectText);
    sel.format.setBackground(selectionColor.lighter(selectionHasFocus ? 100 : 160));
    sel.format.setForeground(selectionHasFocus ? Qt::white : Qt::black);

    ctx.selections.append(sel);
    ctx.palette.setColor(QPalette::Text, color);

    // draw text
    doc->documentLayout()->draw(painter, ctx);
}

void Text::visibilityChanged(bool visible)
{
    keepInMemory = visible;

    regenerate();
    update();
}

void Text::reloadTheme()
{
    defStyleSheet = style.getStylesheet(QStringLiteral("chatArea/innerStyle.css"), settings, defFont);
    color = textColor();
    wordsChanged();
    regenerate();
    update();
}

void Text::setBubbleInks(const AirBubble::Inks& inks_)
{
    inks = inks_;
    inBubble = true;
    color = textColor();
    wordsChanged();
}

qreal Text::getAscent() const
{
    return ascent;
}

bool Text::lastTextLine(QRectF* box, qreal* baseline) const
{
    // Every laid-out line has a height, an empty one too: a null box is a text not laid out yet.
    if (lastLineBox.isNull()) {
        return false;
    }
    *box = lastLineBox;
    *baseline = lastLineBaseline;
    return true;
}

qreal Text::lineTopAt(int position) const
{
    if (!doc) {
        return 0.0;
    }
    const QTextBlock block = doc->findBlock(position);
    const QTextLayout* const blockLayout = block.isValid() ? block.layout() : nullptr;
    if (!blockLayout) {
        return 0.0;
    }
    const QTextLine line = blockLayout->lineForTextPosition(position - block.position());
    return blockLayout->position().y() + (line.isValid() ? line.y() : 0.0);
}

void Text::mousePressEvent(QGraphicsSceneMouseEvent* event)
{
    if (event->button() == Qt::LeftButton)
        event->accept(); // grabber
}

void Text::mouseReleaseEvent(QGraphicsSceneMouseEvent* event)
{
    if (!doc)
        return;

    QString anchor = doc->documentLayout()->anchorAt(event->pos());

    if (anchor.isEmpty())
        return;

    // KHANDAQ (audit 2026-08-20): a chat message is attacker-controlled text, and the formatter
    // linkifies file:// and smb:// (textformatter.cpp), so a contact or any member of a group could
    // put a one-click launcher in the chat log. `file://evil.example/share/setup.exe` becomes the
    // UNC path //evil.example/share/setup.exe, which ShellExecute happily fetches over SMB/WebDAV
    // and runs — no prior file transfer needed, and nothing here asked the user anything. Files
    // written by Khandaq get no Mark-of-the-Web either, so the OS raises no warning of its own.
    //
    // The product already treats exactly this action as needing consent everywhere else: opening a
    // received file through the transfer widget goes through MessageBoxManager::confirmExecutableOpen,
    // and Android shows a URL confirmation dialog for every link tapped in a message. This is the
    // one path that did not ask. It asks now, and it shows the full target, because the whole risk
    // is that the target is not what the sentence around it implies.
    openLink(anchor, event->widget());
}

void Text::openLink(const QString& anchor, QWidget* over)
{
    const QUrl url(anchor);
    const QString scheme = url.scheme().toLower();
    // KHANDAQ (26.11.2026): a mention opens the member, which the transcript does (ChatWidget).
    if (!Air::mentionLinkKey(anchor).isEmpty()) {
        return;
    }
    if (scheme == QStringLiteral("file") || scheme == QStringLiteral("smb")) {
        // Asked over the window the transcript is in (E21), Cancel first, as a dangerous verb is.
        QWidget* const view = over;
        if (!view) {
            return;
        }
        // This class is Text too: the strings go by their full name.
        AirDialog::confirm(view, AirStrings::text(AirStrings::Text::LinkLocalTitle),
                           AirStrings::text(AirStrings::Text::LinkLocalMessage).arg(url.toString()),
                           AirStrings::text(AirStrings::Text::LinkOpen), AirDialog::Verb::Danger,
                           [url] { QDesktopServices::openUrl(url); });
        return;
    }

    // open anchor in browser
    QDesktopServices::openUrl(url);
}

void Text::hoverMoveEvent(QGraphicsSceneHoverEvent* event)
{
    if (!doc)
        return;

    QString anchor = doc->documentLayout()->anchorAt(event->pos());

    if (anchor.isEmpty())
        setCursor(Qt::IBeamCursor);
    else
        setCursor(Qt::PointingHandCursor);

    // tooltip
    setToolTip(extractImgTooltip(cursorFromPos(event->scenePos(), false)));
}

QString Text::getText() const
{
    return rawText;
}

/**
 * @brief Extracts the target of a link from the text at a given coordinate
 * @param scenePos Position in scene coordinates
 * @return The link target URL, or an empty string if there is no link there
 */
QString Text::anchorAt(QPointF scenePos) const
{
    return doc ? doc->documentLayout()->anchorAt(mapFromScene(scenePos)) : QString();
}

QString Text::getLinkAt(QPointF scenePos) const
{
    QTextCursor cursor(doc);
    cursor.setPosition(cursorFromPos(scenePos));
    return cursor.charFormat().anchorHref();
}

void Text::regenerate()
{
    if (!keepInMemory && sized && !dirty) {
        freeResources();
        return;
    }

    if (!doc || dirty || !sized) {
        // KHANDAQ (#102): words that start at the left lie in any width that holds their lines as
        // they lay in the wider one they were measured within.
        const bool lies = doc && !dirty && leftAligned && sameWidth(documentWidth, measuredWithin)
                          && measured.width <= width && width <= documentWidth;
        fillDocument(lies ? documentWidth : width);

        // update ascent
        if (doc->firstBlock().layout()->lineCount() > 0)
            ascent = doc->firstBlock().layout()->lineAt(0).ascent();

        // let the scene know about our change in size
        if (size != idealSize())
            prepareGeometryChange();

        // get the new width and height
        size = idealSize();

        // KHANDAQ (owner, 28.11.2026): where the last line ends and where its baseline lies, read
        // once the whole document is laid out (size above), for the time of the entry.
        lastLineBox = QRectF();
        lastLineBaseline = 0.0;
        for (QTextBlock block = doc->lastBlock(); block.isValid(); block = block.previous()) {
            const QTextLayout* const blockLayout = block.layout();
            if (!blockLayout || blockLayout->lineCount() == 0) {
                continue;
            }
            const QTextLine line = blockLayout->lineAt(blockLayout->lineCount() - 1);
            const QPointF origin = blockLayout->position();
            lastLineBox = line.naturalTextRect().translated(origin);
            lastLineBaseline = origin.y() + line.y() + line.ascent();
            break;
        }

        sized = true;
    }

    // if we are not visible -> free mem
    if (!keepInMemory)
        freeResources();
}

void Text::fillDocument(qreal at)
{
    if (!doc) {
        doc = documentCache.pop();
        documentWidth = -1.0;
    }

    if (documentWidth < 0.0 || dirty) {
        // The documents are shared through the cache: each text sets its own margin. A document
        // with a page of nothing is not laid out while it is filled, so it is laid out once, below.
        doc->setPageSize(QSizeF(0.0, 0.0));
        doc->setDocumentMargin(documentMargin);
        doc->setDefaultFont(defFont);
        if (auto* const pictures = qobject_cast<CustomTextDocument*>(doc)) {
            pictures->setEmojiSide(emojiSide > 0 ? shownEmojiSide() : 0);
        }

        if (elide) {
            QFontMetrics metrics = QFontMetrics(defFont);
            QString elidedText = metrics.elidedText(text, Qt::ElideRight, qRound(width));

            doc->setPlainText(elidedText);
        } else {
            doc->setDefaultStyleSheet(inBubble ? defStyleSheet + bubbleRules() : defStyleSheet);
            doc->setHtml(text);
            if (inBubble) {
                setCodeFaces(*doc, AirStyle::instance().color(inks.plate));
            }
        }

        if (emojiSide > 0) {
            // The emoji a font draws are as big as the pictures.
            QTextCharFormat big;
            big.setProperty(QTextFormat::FontPixelSize, shownEmojiSide());
            QTextCursor all(doc);
            all.select(QTextCursor::Document);
            all.mergeCharFormat(big);
        }

        // KHANDAQ (owner, 28.11.2026): Qt sets a paragraph without a letter of either direction
        // from left to right. One of emoji or signs takes the interface's direction, so a smiley
        // stands at the right in Arabic; one with figures keeps left to right, as figures are read
        // in every language, so a phone number or the coordinates of a place keep their order (as
        // on iOS).
        if (ownDirection && !startAligned && QGuiApplication::layoutDirection() == Qt::RightToLeft) {
            for (QTextBlock block = doc->begin(); block.isValid(); block = block.next()) {
                if (runsAsInterface(block.text())) {
                    QTextBlockFormat format = block.blockFormat();
                    format.setLayoutDirection(Qt::RightToLeft);
                    QTextCursor(block).setBlockFormat(format);
                }
            }
        }

        // KHANDAQ (task 16, stage 4): Compact and Relaxed lines in proportion to Normal, the
        // face's own.
        if (!qFuzzyCompare(lineSpacing, 1.0)) {
            for (QTextBlock block = doc->begin(); block.isValid(); block = block.next()) {
                QTextBlockFormat format = block.blockFormat();
                format.setLineHeight(lineSpacing * 100.0, QTextBlockFormat::ProportionalHeight);
                QTextCursor(block).setBlockFormat(format);
            }
        }

        // KHANDAQ (task 16, stage 4): the runs of Arabic script in the faces of their own choice.
        if (!arabicFamilies.isEmpty()) {
            const QString mono = QString::fromLatin1(AirTokens::monoFamily);
            const QStringList inCode{QString::fromLatin1(AirTokens::arabicFamily)};
            for (QTextBlock block = doc->begin(); block.isValid(); block = block.next()) {
                // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): code is Plex Mono, then Plex
                // Sans Arabic for the script Plex Mono lacks, whatever face the words take.
                QVector<QPair<int, int>> code;
                for (QTextBlock::iterator part = block.begin(); !part.atEnd(); ++part) {
                    const QTextFragment fragment = part.fragment();
                    if (fragment.charFormat().fontFamily() == mono) {
                        const int from = fragment.position() - block.position();
                        code.append({from, from + fragment.length()});
                    }
                }
                for (const QPair<int, int>& run : AirStyle::arabicRuns(block.text())) {
                    auto setFaces = [&block](int from, int to, const QStringList& families) {
                        QTextCursor cursor(block);
                        cursor.setPosition(block.position() + from);
                        cursor.setPosition(block.position() + to, QTextCursor::KeepAnchor);
                        QTextCharFormat faces;
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
                        faces.setFontFamilies(families);
#endif
                        faces.setFontFamily(families.first());
                        cursor.mergeCharFormat(faces);
                    };
                    setFaces(run.first, run.first + run.second, arabicFamilies);
                    for (const QPair<int, int>& part : code) {
                        const int from = std::max(run.first, part.first);
                        const int to = std::min(run.first + run.second, part.second);
                        if (from < to) {
                            setFaces(from, to, inCode);
                        }
                    }
                }
            }
        }

        // wrap mode
        QTextOption opt;
        opt.setWrapMode(elide ? QTextOption::NoWrap : QTextOption::WrapAtWordBoundaryOrAnywhere);
        if (startAligned) {
            // Absolute, so a paragraph in the other script does not turn it around; the direction
            // is read here, so a change of language comes in with the next regeneration.
            opt.setAlignment(QStyle::visualAlignment(QGuiApplication::layoutDirection(), Qt::AlignLeft));
        }
        doc->setDefaultTextOption(opt);

        leftAligned = !startAligned;
        for (QTextBlock block = doc->begin(); block.isValid() && leftAligned;
             block = block.next()) {
            leftAligned = block.textDirection() == Qt::LeftToRight;
        }

        // KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the places of a search stand out,
        // as a selection of the search did.
        if (!foundPlaces.isEmpty()) {
            QTextCharFormat place;
            place.setBackground(QBrush(style.getColor(Style::ColorPalette::SearchHighlighted)));
            const int last = std::max(0, doc->characterCount() - 1);
            for (const QPair<int, int>& found : foundPlaces) {
                const int from = qBound(0, found.first, last);
                const int to = qBound(from, found.first + found.second, last);
                if (from < to) {
                    QTextCursor cursor(doc);
                    cursor.setPosition(from);
                    cursor.setPosition(to, QTextCursor::KeepAnchor);
                    cursor.mergeCharFormat(place);
                }
            }
        }

        filledEmoji = shownEmojiSide();
        filledDirection = QGuiApplication::layoutDirection();
        dirty = false;
        documentWidth = -1.0;
    }

    // width
    if (!sameWidth(documentWidth, at)) {
        doc->setTextWidth(at);
        doc->documentLayout()->update();
        documentWidth = at;
    }
}

void Text::freeResources()
{
    documentCache.push(doc);
    doc = nullptr;
    documentWidth = -1.0;
}

QSizeF Text::idealSize()
{
    if (!doc)
        return size;

    // The document may still lie in the width it was measured within (regenerate).
    return sameWidth(documentWidth, width) ? doc->size() : QSizeF(width, doc->size().height());
}

int Text::cursorFromPos(QPointF scenePos, bool fuzzy) const
{
    if (doc)
        return doc->documentLayout()->hitTest(mapFromScene(scenePos),
                                              fuzzy ? Qt::FuzzyHit : Qt::ExactHit);

    return -1;
}

int Text::getSelectionEnd() const
{
    return qMax(selectionAnchor, selectionEnd);
}

int Text::getSelectionStart() const
{
    return qMin(selectionAnchor, selectionEnd);
}

bool Text::hasSelection() const
{
    return selectionEnd >= 0;
}

QString Text::extractSanitizedText(int from, int to) const
{
    if (!doc)
        return "";

    QString txt;

    QTextBlock begin = doc->findBlock(from);
    QTextBlock end = doc->findBlock(to);
    for (QTextBlock block = begin; block != end.next() && block.isValid(); block = block.next()) {
        for (QTextBlock::Iterator itr = block.begin(); itr != block.end(); ++itr) {
            int pos = itr.fragment().position(); // fragment position -> position of the first
                                                 // character in the fragment

            if (itr.fragment().charFormat().isImageFormat()) {
                QTextImageFormat imgFmt = itr.fragment().charFormat().toImageFormat();
                QString key = imgFmt.name(); // img key (eg. key::D for :D)
                QString rune = key.mid(4);

                if (pos >= from && pos < to) {
                    txt += rune;
                    ++pos;
                }
            } else {
                for (QChar c : itr.fragment().text()) {
                    if (pos >= from && pos < to)
                        txt += c;

                    ++pos;
                }
            }
        }

        txt += '\n';
    }

    txt.chop(1);

    return txt;
}

QString Text::extractImgTooltip(int pos) const
{
    for (QTextBlock::Iterator itr = doc->firstBlock().begin(); itr != doc->firstBlock().end(); ++itr) {
        if (itr.fragment().contains(pos) && itr.fragment().charFormat().isImageFormat()) {
            QTextImageFormat imgFmt = itr.fragment().charFormat().toImageFormat();
            return imgFmt.toolTip();
        }
    }

    return QString();
}

void Text::selectText(QTextCursor& cursor, const std::pair<int, int>& point)
{
    if (!cursor.isNull()) {
        cursor.beginEditBlock();
        cursor.setPosition(point.first);
        cursor.setPosition(point.first + point.second, QTextCursor::KeepAnchor);
        cursor.endEditBlock();

        QTextCharFormat format;
        format.setBackground(QBrush(style.getColor(Style::ColorPalette::SearchHighlighted)));
        cursor.mergeCharFormat(format);

        regenerate();
        update();
    }
}

QString Text::bubbleRules() const
{
    return bubbleRulesOf(inks);
}

QString Text::bubbleRulesOf(const AirBubble::Inks& inks)
{
    const AirStyle& air = AirStyle::instance();
    const QString ink = air.color(inks.ink).name();
    // A link is underlined by itself; a mention, which is not, has its weight in the style.
    // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): code on the bubble's plate, in its ink, also
    // inside a quote line; a link inside code keeps the link's ink. Its faces: setCodeFaces.
    return QStringLiteral("a { color: %1; } a.mention { color: %2; } .action { color: %2; } "
                          ".quote { color: %3; } .code { background-color: %4; color: %2; }")
        .arg(air.color(inks.link).name(), ink, air.color(inks.meta).name(),
             air.color(inks.plate).name());
}

void Text::setCodeFaces(QTextDocument& document, const QColor& plate)
{
    // The runs of code are those on the plate (.code of bubbleRulesOf): the words of a message are
    // escaped, so only the formatting puts a ground under them; Qt keeps no class of an element.
    const QString mono = QString::fromLatin1(AirTokens::monoFamily);
    const QString arabic = QString::fromLatin1(AirTokens::arabicFamily);
    for (QTextBlock block = document.begin(); block.isValid(); block = block.next()) {
        for (QTextBlock::iterator part = block.begin(); !part.atEnd(); ++part) {
            const QTextFragment fragment = part.fragment();
            const QTextCharFormat format = fragment.charFormat();
            if (!format.hasProperty(QTextFormat::BackgroundBrush) || format.background().color() != plate) {
                continue;
            }
            QTextCursor cursor(&document);
            cursor.setPosition(fragment.position());
            cursor.setPosition(fragment.position() + fragment.length(), QTextCursor::KeepAnchor);
            QTextCharFormat faces;
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
            faces.setFontFamilies({mono, arabic});
#endif
            faces.setFontFamily(mono);
            cursor.mergeCharFormat(faces);
        }
    }
}

QColor Text::textColor() const
{
    // KHANDAQ (#102): in a bubble, its ink, an action too.
    if (inBubble) {
        return AirStyle::instance().color(inks.ink);
    }
    QColor c = style.getColor(Style::ColorPalette::MainText);
    if (textType == ACTION) {
        c = style.getColor(Style::ColorPalette::Action);
    } else if (textType == CUSTOM) {
        c = customColor;
    }

    return c;
}
