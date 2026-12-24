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

#pragma once

#include <QFutureWatcher>
#include <QImage>

#include "../chatlinecontent.h"

#include "src/model/air/airconversation.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airreplyheads.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QColor>
#include <QFont>
#include <QIcon>
#include <QString>
#include <QStringList>
#include <QTextOption>
#include <QVector>

class Settings;
class SmileyPack;

/**
 * KHANDAQ (01.12.2026, #102): words broken into at most so many lines, kept from one layout of the
 * log to the next: in a room between the widest of them and the one they were broken in they lie
 * as they lay.
 */
class AirLines
{
public:
    AirLines(AirTokens::TextRole role, int weight, int most, QTextOption::WrapMode wrapMode);

    /** Breaks words into lines no wider than room, cut short when they go on (linesOf). */
    void fit(const QString& words, qreal room);
    const QStringList& lines() const;
    /** The widest of the lines, in whole pixels. */
    qreal width() const;
    QFont font() const;
    /** The height of one of them: the line of the role, or of the use. */
    int lineHeight() const;
    /**
     * KHANDAQ (task 16): the lines are of a use of the message size (tokens.json "use-role"), drawn at size
     * (AirStyle::font of a use) in place of the role and weight they were made with.
     */
    void setUse(AirTokens::TypeUse use, const AirStyle::MessageSize& size);

private:
    AirTokens::TextRole role;
    int weight;
    bool used = false;
    AirTokens::TypeUse use = AirTokens::TypeUse::MessageText;
    AirStyle::MessageSize size;
    int most;
    QTextOption::WrapMode wrapMode;
    QStringList broken;
    qreal widest = 0;
    /** What they were broken from; a room below 0 for nothing yet. */
    QString from;
    QFont fromFont;
    qreal fromRoom = -1;
};

/**
 * One line of quiet text in the transcript: the time of an entry, its author above the text, a day
 * mark. Painted with the token colours of the current theme at paint time, so a theme change only
 * needs a repaint.
 */
class AirLabel : public ChatLineContent
{
    Q_OBJECT
public:
    enum class Ink
    {
        Ink,
        Ink2,
        Ink3,
        /** The author's tone. */
        Tone,
    };

    /**
     * @param copied Whether copying a selection of lines takes this text: the time and the author
     * are taken, a day mark is not.
     */
    AirLabel(const QString& text, AirTokens::TextRole role, Ink ink, int weight, bool copied,
             int tone = 0);

    void setText(const QString& text);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the ink and the tone the text is painted in; a name
     * takes its author's tone once a copy of theirs proves it. Returns whether they changed.
     */
    bool setInk(Ink ink, int tone);
    Ink getInk() const;
    int getTone() const;
    /**
     * KHANDAQ (owner, 28.11.2026): words before the text, a 4 px gap apart, in its type and ink:
     * "edited" before the time of an entry. They are neither copied nor spoken with the text (the
     * notes of the entry say it). Returns whether they changed.
     */
    bool setLead(const QString& lead);
    QString getLead() const;
    /**
     * KHANDAQ (MSG-45): where the lead stands in the label, with the gap after it, as paint() draws
     * it; empty without one.
     */
    QRectF leadRect() const;
    /** The width the text takes on one line, with its lead. */
    qreal naturalWidth() const;
    /** How far under the top of the label paint() sets the baseline of the text. */
    qreal baseline() const;
    /**
     * Where the text stands in the label: at the start edge of the interface, as wide as it shows
     * (cut short when the label is narrower).
     */
    virtual QRectF textRect() const;
    /**
     * KHANDAQ (0.2.58): the text opens a menu on a click (an author's name in a group, whose
     * member menu it opens): the pointer turns to a hand over it.
     */
    void setOpensMenu(bool opens);
    bool opensMenu() const;
    /**
     * KHANDAQ (task 16, design/DESIGN.md "Typography"): it shows a use of the message size (tokens.json "use-role"),
     * the time of an entry, the line of a forward or an author's name: it is drawn at the message size and Heavier of
     * settings, as message text is, in place of the role and weight it was made with, and again when they change
     * (fontChanged). settings outlives it, as it outlives the entry.
     */
    void setUse(AirTokens::TypeUse use, const Settings& settings);

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getText() const override;
    QString getSpokenText() const override;
    qreal getAscent() const override;
    /** KHANDAQ (task 16): a new message size or Heavier: a label of a use of it reads them again. */
    void fontChanged(const QFont& font) override;
    /** KHANDAQ (#102): in a bubble ink is its ink, ink-2 and ink-3 are its meta. */
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /** The colour it is painted in now. */
    QColor paintedColor() const;
    /**
     * The natural line of the tallest face that draws some of words in the font shown when it is taller than the face
     * the role was set for (Plex Sans, or Plex Mono for code), else 0.
     */
    static qreal tallerFacesHeight(const QString& words, const QFont& shown);

protected:
    void hoverMoveEvent(QGraphicsSceneHoverEvent* event) override;
    void hoverLeaveEvent(QGraphicsSceneHoverEvent* event) override;

    QFont font() const;
    /**
     * The height of one line of it: the role's line at least (task 16, design/DESIGN.md "Appearance"), and the natural
     * line of a taller face that draws some of the words, Arabic with its marks or a face of the system.
     */
    qreal lineHeight() const;
    /** The words a line of it draws: the lead and the text. */
    virtual QString drawnWords() const;
    /** The words drawn changed: lineHeight() measures them again. */
    void wordsChanged();
    /** The use it shows, at size, came or changed: the lines of a subclass take them (AirAuthorName). */
    virtual void useChanged(AirTokens::TypeUse use, const AirStyle::MessageSize& size);

    qreal width = 0;

private:
    QString text;
    QString lead;
    /** The use it shows, of the settings it follows; none (null) for a label of its role. */
    const Settings* sizeSource = nullptr;
    AirTokens::TypeUse use = AirTokens::TypeUse::MessageText;
    AirStyle::MessageSize size;
    /** What lineHeight() measured: the layout direction it was for, or none yet, and the height of the faces. */
    mutable bool measured = false;
    mutable Qt::LayoutDirection measuredDirection = Qt::LayoutDirectionAuto;
    mutable qreal measuredHeight = 0;
    AirTokens::TextRole role;
    Ink ink;
    int weight;
    bool copied;
    int tone;
    bool opens = false;
    /** The colours of ink and of the two quieter ones: the log's, or a bubble's. */
    AirTokens::Color inkColor = AirTokens::Color::Ink;
    AirTokens::Color ink2Color = AirTokens::Color::Ink2;
    AirTokens::Color ink3Color = AirTokens::Color::Ink3;
};

/**
 * KHANDAQ (01.12.2026, #102): who wrote a run of a group, on the first line of its first bubble:
 * the name in its author's tone and, for the founder and the moderators, their role after it
 * ("Amina, moderator"), on at most two lines. A copy of the entry takes the name alone.
 */
class AirAuthorName : public AirLabel
{
    Q_OBJECT
public:
    AirAuthorName(const QString& name, Ink ink, int tone);

    /** The role in words, empty for none. Returns whether it changed. */
    bool setRole(const QString& memberRole);
    QString getRole() const;

    QRectF textRect() const override;
    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;

protected:
    QString drawnWords() const override;
    void useChanged(AirTokens::TypeUse use_, const AirStyle::MessageSize& size_) override;

private:
    /** The name, with the role after it. */
    QString words() const;

    QString memberRole;
    AirLines lines;
};

/**
 * KHANDAQ (01.12.2026, #102): the words of a day and of the unread mark: centred in the caption at
 * weight 500 on the plate of their line (ChatLine), on as many lines as they take. They are spoken
 * and not copied.
 */
class AirPlateLabel : public AirLabel
{
    Q_OBJECT
public:
    AirPlateLabel(const QString& text, Ink ink);

    QRectF textRect() const override;
    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;

private:
    AirLines lines;
};

/**
 * KHANDAQ (01.12.2026, #102): the line over the words of a forward, "Forwarded from Amina", in the
 * label type and the meta of its bubble, cut short on one line. What it says stands in the text of
 * the message, which a copy of the entry and a screen reader take whole. An entry that is no
 * forward has an empty one, which takes no room.
 */
class AirForwardLine : public AirLabel
{
    Q_OBJECT
public:
    explicit AirForwardLine(const QString& words);

    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
};

/** The state mark of one of our messages: a clock, one check, two checks, or the red alert. */
class AirMark : public ChatLineContent
{
    Q_OBJECT
public:
    explicit AirMark(Air::EntryStatus status);

    void setStatus(Air::EntryStatus status);
    Air::EntryStatus getStatus() const;
    /**
     * KHANDAQ (owner, 28.11.2026): whether the state has a glyph (no state has none): the time of
     * the entry then stands at the end by itself.
     */
    bool isShown() const;

    void setWidth(float width) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    /** KHANDAQ (#102): in a bubble one that went is in its meta, the others in its marks. */
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /** The colour it is painted in now; the faint clock is drawn lighter than it. */
    QColor paintedColor() const;

private:
    Air::EntryStatus status;
    /** The colour of the checks, and of those that say more than "went". */
    AirTokens::Color metaColor = AirTokens::Color::Ink3;
    AirTokens::Color seenColor = AirTokens::Color::MarkSeen;
    AirTokens::Color transitColor = AirTokens::Color::Transit;
    AirTokens::Color dangerColor = AirTokens::Color::Danger;
};

/**
 * A call in the transcript: the phone glyph, then "Call, 4:12", "Missed call" or "No answer" in the
 * body text. KHANDAQ (01.12.2026, #102): the glyph in the meta of the bubble on a plate of it, the
 * words in its ink.
 */
class AirCallLine : public ChatLineContent
{
    Q_OBJECT
public:
    explicit AirCallLine(const QString& text);

    void setText(const QString& text);

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getText() const override;
    qreal getAscent() const override;
    void reloadTheme() override;
    void setBubbleInks(const AirBubble::Inks& inks) override;

private:
    QString text;
    qreal width = 0;
    /** The glyph, the gap and the words on one line; negative until it is measured. */
    qreal natural = -1.0;
    AirBubble::Inks colors = AirBubble::inksOf(AirBubble::Fill::Other);
};

/**
 * KHANDAQ (parity 28.11.2026, Android #247): Read more under the text of an entry that shows only
 * its start (Air::longTextHead), inside its bubble: underlined, in the label type and the bubble's
 * meta, at the start edge, as the phones have it (air_entry_more); the time shares its line. It
 * takes no room while the words show whole; a click on its words shows them all
 * (ChatWidget::readMoreAt).
 */
class AirReadMore : public ChatLineContent
{
    Q_OBJECT
public:
    explicit AirReadMore(bool shown);
    void setShown(bool shown);
    bool isShown() const;
    /** Where the words stand in the part, at the start edge of the interface; null while hidden. */
    QRectF textRect() const;
    /** KHANDAQ (#102): how far under the top of the part its baseline lies. */
    qreal baseline() const;

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getSpokenText() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /** The colour it is painted in now. */
    QColor paintedColor() const;

protected:
    void hoverMoveEvent(QGraphicsSceneHoverEvent* event) override;
    void hoverLeaveEvent(QGraphicsSceneHoverEvent* event) override;

private:
    bool shown;
    qreal width = 0;
    AirTokens::Color color = AirTokens::Color::Ink2;
};

/**
 * KHANDAQ (26.11.2026): the first line of a private message of a group in its feed
 * (DESIGN-group-contacts-private-mentions.md, part 2): a small lock and who gets it ("Privately to
 * Maryam: other members don't see this"), both in the private colour and the caption, the words
 * wrapped on at most two lines. The entry stands on the private-soft ground (ChatLine).
 */
class AirPrivateNote : public ChatLineContent
{
    Q_OBJECT
public:
    explicit AirPrivateNote(const QString& note);

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getText() const override;
    QString getSpokenText() const override;
    qreal getAscent() const override;

private:
    QString note;
    qreal width = 0;
    AirLines lines;
};

/**
 * The quote of a reply above its words (stage 3, item 10): on a plate with the small radius, who
 * wrote the quoted message at weight 600, then the quoted words on at most two lines of caption.
 * The plate is as wide as its words, at most the bubble. A reply that quotes no words shows no
 * quote: it takes no room. KHANDAQ (01.12.2026, #102): the plate is the bubble's, the name in the
 * label type and the tone of whom it quotes, or the bubble's meta when nobody here has them, and
 * the words in its ink.
 * KHANDAQ (28.11.2026, owner item 2): a click on it goes to the message it quotes (ChatWidget), and
 * the pointer turns to a hand over it. KHANDAQ (28.11.2026, inbox #10): the quote of a message
 * deleted here says "Deleted message" in place of its words, under the author's name, and leads
 * nowhere, as on the phones.
 */
class AirQuote : public ChatLineContent
{
    Q_OBJECT
public:
    AirQuote(const Air::QuotedAuthor& author, const QString& preview);

    /** Returns whether the room it takes changed. */
    bool setQuote(const Air::QuotedAuthor& author, const QString& preview);
    /** The message it quotes was deleted here. Returns whether the room it takes changed. */
    bool setDeleted(bool deleted);
    bool isDeleted() const;
    /**
     * KHANDAQ (29.11.2026, review): its head names the message by its time, as a reply of the
     * phones and of this app does; an older one ("----") or of time 0 names none.
     */
    void setNamed(bool named);
    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): the name in the bubble's ink, not in the tone
     * of whom it quotes (a group while Colored names in groups is off); nobody known stays in meta.
     */
    void setNameInInk(bool inInk);
    /**
     * It shows and leads to the message it quotes: it has words, of a message its head names and
     * not deleted.
     */
    bool leads() const;
    /** KHANDAQ (#102): the tone of whom it quotes; -1 when nobody here has them. */
    int getTone() const;
    /** KHANDAQ (02.12.2026, inbox #115): whom it names (Air::quotedAuthor). */
    const Air::QuotedAuthor& quotedAuthor() const;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): it quotes a video message: a small
     * circle at its start, 32 across, the first picture of the file at path once read (none while
     * it is not here), and "Video message" for its words. Returns whether the room it takes
     * changed.
     */
    bool setCircle(bool circle, const QString& path);
    bool quotesCircle() const;
    /**
     * KHANDAQ (task 16, design/DESIGN.md "Typography"): the name and the words are uses of the message size
     * (quote-name, quote-text): drawn at the message size and Heavier of settings, and again when they change
     * (fontChanged). settings outlives it, as it outlives the entry.
     */
    void followMessageSize(const Settings& settings);

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getSpokenText() const override;
    qreal getAscent() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /** KHANDAQ (task 16): a new message size or Heavier, read again from the settings it follows. */
    void fontChanged(const QFont& font) override;
    /** The colour the name is painted in now. */
    QColor nameColor() const;

protected:
    void hoverMoveEvent(QGraphicsSceneHoverEvent* event) override;
    void hoverLeaveEvent(QGraphicsSceneHoverEvent* event) override;

private:
    /** Breaks the words into the lines they take in a plate at most so wide. */
    void fit(qreal most);
    /** The words it shows: those it quotes, or that the message was deleted. */
    QString shownWords() const;
    /** A hand over the plate while it leads somewhere. */
    void updateHover();
    /** KHANDAQ (task 26): the room the small circle takes at its start, with its gap; 0 for none. */
    qreal circleRoom() const;
    /** KHANDAQ (task 26): starts the read of the small circle's picture, once, when drawn. */
    void readCirclePicture(qreal ratio);

    /** KHANDAQ (02.12.2026, inbox #115): whom it names, and the words of that on its first line. */
    Air::QuotedAuthor author;
    QString name;
    QString preview;
    bool deleted = false;
    bool named = false;
    bool nameInInk = false;
    qreal width = 0;
    /** The name and the quoted words as they are drawn, and the width of the plate around them. */
    AirLines nameLine;
    AirLines lines;
    qreal plateWidth = 0;
    AirBubble::Inks colors = AirBubble::inksOf(AirBubble::Fill::Other);
    /** KHANDAQ (task 26): setCircle; its picture, read off the main thread once it is drawn. */
    bool circle = false;
    QString circlePath;
    QImage circlePicture;
    bool circleReadPending = false;
    QFutureWatcher<QImage>* circleRead = nullptr;
    /** KHANDAQ (task 16): the settings whose message size it follows, and that size; null and M for none. */
    const Settings* sizeSource = nullptr;
    AirStyle::MessageSize size;
};

/**
 * What happened to an entry after it came (stage 3, item 10), under its text: the reactions.
 * KHANDAQ (owner, 28.11.2026): "edited" left its own line here for the time at the end of the
 * entry ("edited 14:17", AirLabel::setLead); the notes still say it to a screen reader. A reaction
 * is a chip, as the phones draw it: its emoji and, once more than one person chose it, the count
 * in the caption, with round ends. KHANDAQ (01.12.2026, #102): on the fill of a bubble of theirs,
 * or of ours once we chose it too, in the ink of that. The chips stand under the bubble in rows no
 * wider than the widest bubble, from its start edge, or up to its end edge under a bubble of ours.
 * An emoji takes the picture messages give it, from the smiley pack, so a heart is the
 * same heart in both; one the pack has no picture of is set in the colour emoji font of the system,
 * as messages set the sequences the pack has none of (0.2.61: it was the text font's glyph in ink-2,
 * a small grey ✍ for the ✍️ of an iPhone). An entry without reactions takes no room.
 */
class AirEntryNotes : public ChatLineContent
{
    Q_OBJECT
public:
    /** smileys: the pack whose pictures messages show, or null when they show emoji as text. */
    AirEntryNotes(const Air::EntryMarks& marks, const SmileyPack* smileys);

    /** Returns whether the room it takes may have changed. */
    bool setNotes(const Air::EntryMarks& marks);
    /** KHANDAQ (#102): they stand under a bubble of ours, whose end edge their rows end at. */
    void setOwn(bool ours);

    /** The plates of the reactions, in this item, in their order. */
    QVector<QRectF> plates() const;

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    QString getSpokenText() const override;
    qreal getAscent() const override;
    void reloadTheme() override;

private:
    /** One reaction as it is drawn. */
    struct Shown
    {
        QString emoji;
        /** Its picture, when the pack has one. */
        QIcon picture;
        /** How many chose it; empty for one person. */
        QString count;
        // Every member is set by the braces that make it: an aggregate, which an initializer here
        // would stop it being in C++11.
        /** We are one of them. */
        // cppcheck-suppress uninitMemberVarNoCtor
        bool ours;
        /** The room of its emoji, of its count with the gap before it, and of all the chip. */
        // cppcheck-suppress uninitMemberVarNoCtor
        qreal emojiWidth;
        // cppcheck-suppress uninitMemberVarNoCtor
        qreal countWidth;
        // cppcheck-suppress uninitMemberVarNoCtor
        qreal width;
    };
    /** Where a chip stands: its row, and how far from the start edge of it. */
    struct Spot
    {
        // cppcheck-suppress uninitMemberVarNoCtor
        int row;
        // cppcheck-suppress uninitMemberVarNoCtor
        qreal start;
    };

    /** Measures the chips in the type of now. */
    void measureChips();
    /** Puts the chips into rows no wider than room. */
    void flow(qreal room);
    /** The plate of one of them, in this item. */
    QRectF plateAt(int index) const;
    qreal height() const;
    QIcon pictureOf(const QString& emoji) const;

    const SmileyPack* smileys;
    bool edited = false;
    QVector<Air::Reaction> reactions;
    QVector<Shown> shown;
    bool own = false;
    qreal width = 0;
    /** The places of the chips, how wide each row is, and the room they were put in. */
    QVector<Spot> spots;
    QVector<qreal> rows;
    qreal flowedRoom = -1;
};
