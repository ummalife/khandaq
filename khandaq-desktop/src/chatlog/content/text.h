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

#pragma once

#include "../chatlinecontent.h"
#include "src/widget/style.h"

#include <QFont>
#include <QPair>
#include <QStringList>
#include <QVector>

class QColor;
class QTextDocument;
class QWidget;
class DocumentCache;
class Settings;

class Text : public ChatLineContent
{
    Q_OBJECT

public:
    enum TextType
    {
        NORMAL,
        ACTION,
        CUSTOM
    };

    Text(DocumentCache& documentCache, Settings& settings, Style& style, const QColor& custom,
        const QString& txt = "", const QFont& font = QFont(),
        bool enableElide = false, const QString& rawText = QString(),
        const TextType& type = NORMAL);
    Text(DocumentCache& documentCache, Settings& settings, Style& style, const QString& txt = "", const QFont& font = QFont(),
        bool enableElide = false, const QString& rawText = QString(),
        const TextType& type = NORMAL);
    virtual ~Text();

    void setText(const QString& txt);
    void selectText(const QString& txt, const std::pair<int, int>& point);
    void selectText(const QRegularExpression& exp, const std::pair<int, int>& point);
    void deselectText();
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the places of a search in the words
     * drawn, each its start and its length in the document; they stand out each time the document
     * is filled, as it is again whenever the line comes back into view, until the next call (none:
     * nothing stands out).
     */
    void setSearchPlaces(const QVector<QPair<int, int>>& places);
    QVector<QPair<int, int>> searchPlaces() const;

    void setWidth(float width) final;
    Measure measureWithin(qreal most) final;
    /** Room around the text inside its box; the transcript sets 0 so the text starts where the
     * author's name does. */
    void setDocumentMargin(qreal margin);
    /** Sets the lines at the start edge of the interface, whatever the direction of their own
     * words; the service lines of the transcript have them so. */
    void setStartAligned(bool startAligned);
    /**
     * KHANDAQ (owner, 28.11.2026): sets each paragraph at the start of its own direction, as the
     * phones do, and one without a letter of either direction (figures, emoji) as the interface
     * runs; the words of a message have them so since the time column before them went.
     */
    void setOwnDirection(bool ownDirection);
    /**
     * KHANDAQ (task 16, stage 4): the line spacing of the words of a message, as a multiple of the
     * line the face draws by itself (Air::TypeScale::lineMultiple); 1.0, Normal, leaves it so.
     */
    void setLineSpacing(qreal multiple);
    /**
     * KHANDAQ (task 16, stage 4): the families the runs of Arabic script take
     * (AirStyle::arabicRunFamilies); empty leaves them to the families of the font.
     */
    void setArabicFamilies(const QStringList& families);
    /**
     * KHANDAQ (task 16, hand pass 08.12.2026): these are the words of a message: they take the line
     * spacing and the faces of the runs of Arabic script of the profile (Settings::getMessageText)
     * now, and again with each font the log gives them (fontChanged), so that a choice reaches the
     * entries already in the log as the message size and Heavier do.
     */
    void followMessageText();
    /**
     * KHANDAQ (01.12.2026, #102): whether a paragraph runs as the interface does: one of emoji or
     * signs, without a letter of either direction and without a figure.
     */
    static bool runsAsInterface(const QString& paragraph);
    /**
     * KHANDAQ (X-6): opens a link pressed in the words of a message: a mention is the transcript's
     * to open (ChatWidget); a file:// or smb:// link asks first over `over` (audit 2026-08-20).
     */
    static void openLink(const QString& anchor, QWidget* over);
    /** KHANDAQ (X-6): the rules a document of words in a bubble with `inks` takes (links, quote lines, code). */
    static QString bubbleRulesOf(const AirBubble::Inks& inks);
    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): the faces of the code of a document made from
     * TextFormatter::wordsHtml with bubbleRulesOf, its runs on `plate`: IBM Plex Mono, then IBM Plex
     * Sans Arabic for the script it lacks.
     */
    static void setCodeFaces(QTextDocument& document, const QColor& plate);
    /**
     * KHANDAQ (01.12.2026, #102): the words are emoji and nothing else, set side px big (a message
     * that stands without a bubble), or as big as the settings have emoji when that is more; 0 for
     * words.
     */
    void setEmojiSide(int side);

    void selectionMouseMove(QPointF scenePos) final;
    void selectionStarted(QPointF scenePos) final;
    void selectionCleared() final;
    void selectionDoubleClick(QPointF scenePos) final;
    void selectionTripleClick(QPointF scenePos) final;
    void selectionFocusChanged(bool focusIn) final;
    bool isOverSelection(QPointF scenePos) const final;
    QString getSelectedText() const final;
    bool menuTintHidesSelection() const final;
    void fontChanged(const QFont& font) final;

    QRectF boundingRect() const final;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) final;

    void visibilityChanged(bool visible) final;
    void reloadTheme() final;
    void setBubbleInks(const AirBubble::Inks& inks) final;

    qreal getAscent() const final;
    /**
     * KHANDAQ (owner, 28.11.2026): the last line as it is laid out, for the time and the mark of
     * an entry to stand on (ChatLine::layoutAir): box is the room its words take (where it starts
     * and ends by its alignment), baseline the height of its baseline, both in the coordinates of
     * this item. False while the text has not been laid out.
     */
    bool lastTextLine(QRectF* box, qreal* baseline) const;
    /**
     * KHANDAQ (parity 28.11.2026): the top of the line that holds the char at position, in the
     * coordinates of this item; 0 while the text is not laid out.
     */
    qreal lineTopAt(int position) const;
    void mousePressEvent(QGraphicsSceneMouseEvent* event) final;
    void mouseReleaseEvent(QGraphicsSceneMouseEvent* event) final;
    void hoverMoveEvent(QGraphicsSceneHoverEvent* event) final;

    QString getText() const final;
    QString getLinkAt(QPointF scenePos) const;
    /**
     * KHANDAQ (26.11.2026): the target of the link right under scenePos, as the pointer finds it;
     * empty where there is none.
     */
    QString anchorAt(QPointF scenePos) const;

protected:
    // dynamic resource management
    void regenerate();
    void freeResources();

    virtual QSizeF idealSize();
    /** KHANDAQ (#102): the document, filled with the words and laid out as wide as at. */
    void fillDocument(qreal at);
    /** The words, their type or their colours changed: nothing laid out or measured holds. */
    void wordsChanged();
    /** The same when the interface turned or its emoji grew since the document was filled. */
    void followInterface();
    /** How big the emoji of the document are. */
    int shownEmojiSide() const;
    int cursorFromPos(QPointF scenePos, bool fuzzy = true) const;
    int getSelectionEnd() const;
    int getSelectionStart() const;
    bool hasSelection() const;
    QString extractSanitizedText(int from, int to) const;
    QString extractImgTooltip(int pos) const;

    QTextDocument* doc = nullptr;
    QSizeF size;
    qreal width = 0.0;

private:
    void selectText(QTextCursor& cursor, const std::pair<int, int>& point);
    QColor textColor() const;
    /**
     * KHANDAQ (#102): the colours of what stands out among the words of a bubble, as rules after
     * those of the style of the log: the later of two alike holds.
     */
    QString bubbleRules() const;

    QString text;
    QString rawText;
    QString selectedText;
    /** KHANDAQ (inbox #114): setSearchPlaces. */
    QVector<QPair<int, int>> foundPlaces;
    bool keepInMemory = false;
    bool elide = false;
    bool dirty = false;
    /** Whether size and the last line are those of the words as they lie in width. */
    bool sized = false;
    /** How wide the document is laid out; it may keep the layout of a measure (leftAligned). */
    qreal documentWidth = -1.0;
    /**
     * Every paragraph starts at the left: in a width that holds its lines the document lies as it
     * was measured, wherever its edge is.
     */
    bool leftAligned = false;
    /** The last measure, what it was taken within (below 0: none), and whether a line wrapped. */
    Measure measured;
    qreal measuredWithin = -1.0;
    bool measureWrapped = false;
    /** What the document was filled with: the side of the emoji, the way the interface runs. */
    int filledEmoji = 0;
    Qt::LayoutDirection filledDirection = Qt::LeftToRight;
    bool selectionHasFocus = true;
    int selectionEnd = -1;
    int selectionAnchor = -1;
    qreal ascent = 0.0;
    /**
     * The last line as the document laid it out, kept as the size is: the document goes back to
     * the cache while the line is out of view, and the transcript lays out lines it does not show.
     */
    QRectF lastLineBox;
    qreal lastLineBaseline = 0.0;
    /** QTextDocument's own default. */
    qreal documentMargin = 4.0;
    /** Off: each paragraph stands by its own direction, as QTextOption has it. */
    bool startAligned = false;
    bool ownDirection = false;
    qreal lineSpacing = 1.0;
    QStringList arabicFamilies;
    /** The words of a message, which follow the text settings of the profile (followMessageText). */
    bool followsMessageText = false;
    int emojiSide = 0;
    QFont defFont;
    TextType textType;
    QColor color;
    QColor customColor;
    /** KHANDAQ (#102): the bubble the words stand in, and whether they stand in one. */
    AirBubble::Inks inks = AirBubble::inksOf(AirBubble::Fill::Other);
    bool inBubble = false;
    DocumentCache& documentCache;
    Settings& settings;
    QString defStyleSheet;
    Style& style;
};
