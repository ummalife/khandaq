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

#include "src/model/air/airconversation.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airqr.h"
#include "src/widget/air/airpanels.h"

#include <QAbstractButton>
#include <QFont>
#include <QPointer>
#include <QVector>
#include <QWidget>

#include <functional>

class AirButton;
class AirIconButton;
class AirPathPicture;
class AirQrButton;
class QLabel;
class QTextEdit;
class QVariantAnimation;

/**
 * kq-input and kq-id-input: a framed field on the surface, with a strong hairline that turns ink
 * while it has the focus and red while what it holds cannot go. Its height follows its width: it
 * grows with its text, from one line (the height of three for an ID) up to five, then scrolls; a
 * placeholder of two lines makes it taller instead of running out of it. Enter without Shift
 * submits.
 *
 * The ID kind takes only the hex of an ID, in groups of four and left to right in every language,
 * whatever is typed, pasted or dropped into it (Air::IdFieldState); a paste that holds a whole ID
 * replaces what was there. The key kind does the same for the 64 characters of a group key, from
 * one line on, with full-width letters and digits as the ordinary ones, and takes a group's link as
 * its key. KHANDAQ (GRP-30): a text that holds no key of a group, a person's whole ID or a link of
 * ours that does not open (Air::GroupKeyText), it keeps as it came, so that what is said under it
 * is about what is there. The line kind holds one line of words: a name or a search, where a
 * pasted line break becomes a space.
 */
class AirTextField : public QWidget
{
    Q_OBJECT
public:
    enum class Kind
    {
        Id,
        Key,
        Message,
        Line,
    };

    explicit AirTextField(Kind kind, QWidget* parent = nullptr);

    QTextEdit* edit() const;
    QString text() const;
    /** Puts text in as if pasted, without changed(): whoever sets it decides what follows. */
    void setText(const QString& text);
    void setPlaceholder(const QString& text);
    void setInvalid(bool invalid);
    /**
     * KHANDAQ (My profile, task 20): a field that reads as text where it stands: no frame and no
     * ground at rest, a sunken ground under the pointer, and the frame of a field while it has the
     * focus or holds what cannot go.
     */
    void setQuietAtRest(bool quiet);
    /** KHANDAQ (task 20): the role of the type scale the text is set in; body unless said. */
    void setTextRole(AirTokens::TextRole role);
    /**
     * KHANDAQ (task 20): the text and the placeholder centred, and the field no wider than its
     * text wants: a name under a photo, with what follows it right after it.
     */
    void setHugsText(bool hugs);

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

signals:
    /** The person changed the text: typed, deleted, pasted or dropped something. */
    void changed();
    void submitted();

protected:
    void paintEvent(QPaintEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void restyle();
    /** The text, its font or the placeholder changed: the height is measured again. */
    void remeasure();

    /** The width the text or, while it is empty, the placeholder takes on one line. */
    int textWidth() const;
    /** The font the placeholder is drawn and measured in: the face of the interface's words. */
    QFont hintFont() const;

    Kind kind;
    QTextEdit* field = nullptr;
    QString placeholder;
    bool invalid = false;
    bool hovered = false;
    bool quietAtRest = false;
    bool hugsText = false;
    /** The role set by setTextRole; -1 while the kind decides. */
    int textRole = -1;
    /** The last height measured, and for which width. */
    mutable int measuredWidth = -1;
    mutable int measuredHeight = 0;
};

/**
 * kq-ruler: the three parts of an ID under its field, key 64, antispam 8 and check 4, in the
 * proportions 64 : 16 : 12, each with its name and its count. They stand left to right in every
 * language, like the ID itself. The parts fill as characters come; the check part turns green when
 * the check matches and red when it does not, and then shakes once. With less motion the parts
 * fill at once and the check part only turns red.
 */
class AirIdRuler : public QWidget
{
    Q_OBJECT
public:
    explicit AirIdRuler(QWidget* parent = nullptr);

    void setState(int count, Air::IdVerdict::Check check, bool animate);
    void shakeCheck();

    /** The names of the three parts as they are drawn under the bars at the ruler's width. */
    struct NameLayout
    {
        /** The size they share: the caption's, or smaller down to three quarters of it. */
        QFont font;
        /** Each name as drawn, whole or cut with an ellipsis. */
        QString shown[3];
        /** The width each name has: the key's under its part, antispam's and check's in their stretch. */
        qreal rooms[3] = {0, 0, 0};
    };
    NameLayout nameLayout() const;

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    void describe();

    QVector<Air::RulerPart> parts;
    Air::IdVerdict::Check check = Air::IdVerdict::Check::Filling;
    /** The share of each part drawn filled now, and where the fill runs from and to. */
    qreal shown[3] = {0, 0, 0};
    qreal from[3] = {0, 0, 0};
    qreal to[3] = {0, 0, 0};
    /** How far the check part stands off its place while it shakes. */
    qreal shake = 0;
    QPointer<QVariantAnimation> fill;
    QPointer<QVariantAnimation> shaking;
};

/**
 * KHANDAQ (26.11.2026): a member of one of our groups whose key there is the whole key New contact
 * or the command line holds. That key adds nobody (DESIGN-group-contacts-private-mentions.md), so
 * the line offers to send them a contact request over the group instead.
 */
struct AirMemberMatch
{
    /** The group's chat id and its name. */
    QString groupKey;
    QString groupName;
    /** The member's key in the group, upper case, and their name there. */
    QString memberKey;
    QString memberName;
    /**
     * KHANDAQ (29.11.2026): the contact the member became through the exchange, upper case; empty
     * while they are none.
     */
    QString contactKey;
    /** KHANDAQ (29.11.2026): our offer to them waits for them to be online in the group. */
    bool waiting = false;

    bool isNull() const;
};

/**
 * KHANDAQ (29.11.2026): whose exactly 64 hexadecimal characters in New contact or the command line
 * are (DESIGN-contact-ids.md §3). A key is never an ID, so instead of the characters still missing
 * the line tells whose key it is, decided in the order of the kinds.
 */
struct AirKeyMatch
{
    enum class Kind
    {
        /** Not 64 hexadecimal characters: the verdict on an ID says it. */
        None,
        /** The key of your ID, or your key in one of your groups. */
        Own,
        /** A contact's key, or the key of a member who is a contact: contactKey. */
        Contact,
        /** A member of one of your groups: member, and whether our offer waits for them. */
        Member,
        /** A key of nobody you know. */
        Unknown,
    };

    Kind kind = Kind::None;
    QString contactKey;
    AirMemberMatch member;
};

/**
 * The row over the Air list while the command line holds the start of an ID (E3): a dashed tile
 * with the add-person icon, "New contact with this ID" and what is missing or wrong so far. A click
 * on it, or Enter in the command line, opens New contact with those characters. For a whole group
 * key (Air::CommandOffer) a second row offers the group, with the icon of a group: Join it, or
 * Open it, by name, once it is in the list.
 */
class AirCommandIdRow : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirCommandIdRow(QWidget* parent = nullptr);
    ~AirCommandIdRow() override;

    /** The note under the title for what the command line holds, in New contact's words. */
    static QString noteFor(const Air::IdVerdict& verdict, int hexCount);

    /** The hex the command line holds so far, and the verdict New contact would give it. */
    void setIdStart(const QString& hex, const Air::IdVerdict& verdict);
    QString idStart() const;
    /**
     * The row offers the group with this whole key instead: Join, or Open with the name of the
     * group when it is in the list (listed).
     */
    void setGroup(const QString& key, bool listed, const QString& name = QString());
    /** The key of the group the row offers, or a null string while it offers New contact. */
    QString groupKey() const;
    /**
     * KHANDAQ (29.11.2026): whose key the line holds, after setIdStart. A member's row offers them a
     * contact request: "«B» in the group «G»", "Send a contact request", or says that our offer
     * waits for them; the others tell whose key it is in the note.
     */
    void setKey(const AirKeyMatch& match);
    /** The member the row offers the request to; a null one otherwise. */
    AirMemberMatch member() const;

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    void retranslate();
    /** What the row says under its title. */
    QString note() const;

    QString hex;
    Air::IdVerdict verdict;
    QString group;
    bool groupListed = false;
    QString groupName;
    AirKeyMatch keyMatch;
    bool hovered = false;
};

/**
 * New contact (screen 11, desktop): a panel that drops from under the Air band over the list
 * column. The ID field with its ruler and the real check, the verdict in words before anything is
 * sent, the message that goes with the request and "Send request"; your own ID with Copy at the
 * foot, and the old form for importing a file of IDs behind a quiet link. After sending, the panel
 * turns into "Request on its way" with the path picture, and into "Request accepted" once the
 * person comes online while it is open.
 *
 * It neither dims nor holds the rest of the window: an ID can be copied from a conversation while
 * it stays open. Esc or the close button folds it away; Enter in its fields sends.
 */
class AirNewContact : public AirDropPanel
{
    Q_OBJECT
public:
    /** What the panel asks about the profile; Widget answers. Public keys come in upper case. */
    struct Lookup
    {
        std::function<QString()> ownAddress;
        Air::IdVerdict::KeyTest isContact;
        Air::IdVerdict::KeyTest hasRequest;
        Air::IdVerdict::KeyTest isBlocked;
        /** The contact's name as the list shows it, or empty. */
        std::function<QString(const QString& publicKey)> contactName;
        /** KHANDAQ (26.11.2026): the member of one of our groups with this key; a null one for none. */
        std::function<AirMemberMatch(const QString& key)> memberOf;
        /** KHANDAQ (29.11.2026): your key in one of your groups. */
        Air::IdVerdict::KeyTest isOwnGroupKey;
    };

    /**
     * The panel lives in parent and covers column, the list column, from its top edge: the Air
     * band stands right above it. It follows the column as the window changes.
     */
    AirNewContact(Lookup lookup, QWidget* column, QWidget* parent,
                  Air::QrDecode qrDecode = Air::qrDecode());
    ~AirNewContact() override;

    /**
     * Opens the panel on an empty form; a non-empty text goes into the ID field as if pasted.
     * When the form is open already, only the ID changes.
     */
    void open(const QString& text = QString());

    /**
     * The verdict on the start of an ID in the command line, for its row: there only your own ID
     * and a contact stand out, the rest is told in the panel.
     */
    Air::IdVerdict commandVerdict(const QString& hex) const;

    /** KHANDAQ (29.11.2026): whose key exactly 64 hexadecimal characters are; None for others. */
    AirKeyMatch keyMatch(const QString& hex) const;

    /** The key whose request the panel waits on: Core's answer first, then the person. */
    QString awaitedKey() const;
    /** Core sent the request to key. */
    void requestSent(const QString& key);
    /** Core could not send the request to key; reason is Tox's in Core's words, or empty. */
    void requestFailed(const QString& key, const QString& reason = QString());
    /**
     * The person the request went to came online, so they accepted it: the path turns solid. name
     * is what the list calls them, empty while their name is not known yet.
     */
    void personAccepted(const QString& name, Air::LinkState link);

signals:
    /** "Send request": the whole address, and the message, the greeting when none was written. */
    void sendRequested(const QString& address, const QString& message);
    void openChatRequested(const QString& publicKey);
    void openRequestsRequested();
    void importRequested();
    /**
     * KHANDAQ (26.11.2026): "Send a contact request" to the member of a group whose key the field
     * holds.
     */
    void memberOfferRequested(const QString& groupKey, const QString& memberKey);
    /** KHANDAQ (parity CNT-03): a QR code of a group, which is not for the form. */
    void groupCodeFound(const Links::Link& link);

protected:
    void aboutToFold() override;

private:
    enum class Page
    {
        Form,
        /** "Send request" was pressed; Core has not answered yet. */
        Sending,
        Sent,
    };

    void retranslate();
    void restyle();
    void resetForm();
    void setId(const QString& raw, bool fromUser);
    void refresh(bool fromUser);
    /** KHANDAQ (parity CNT-03): a person goes into the field, as if pasted. */
    void takeCode(const Air::QrOutcome& outcome);
    void send();
    void showSent();
    /** The words and the picture of the page after sending, waiting or accepted. */
    void sayWhereItIs();
    void focusFirst();

    Lookup lookup;
    Page page = Page::Form;
    Air::IdVerdict verdict;
    /**
     * KHANDAQ (29.11.2026): whose key the field holds, and the hex it was found for: the members
     * are looked up in the history, once for each key.
     */
    AirKeyMatch keyCase;
    QString keyHex;
    QString sentKey;
    /** Core's words for why the last request did not go, kept while they are shown. */
    QString failureReason;
    /** The accepted person's name as the list shows it; empty while it is not known. */
    QString acceptedName;
    Air::LinkState acceptedLink = Air::LinkState::None;
    bool accepted = false;

    QWidget* formPage = nullptr;
    QLabel* idLabel = nullptr;
    AirTextField* idField = nullptr;
    AirQrButton* qrButton = nullptr;
    AirButton* pasteButton = nullptr;
    AirButton* clearButton = nullptr;
    /** KHANDAQ (parity CNT-03): that a picture is being read, or what it did not give. */
    QLabel* qrNote = nullptr;
    AirIdRuler* ruler = nullptr;
    QLabel* verdictLabel = nullptr;
    AirButton* verdictLink = nullptr;
    QLabel* messageLabel = nullptr;
    AirTextField* messageField = nullptr;
    QLabel* messageError = nullptr;
    QLabel* messageNote = nullptr;
    QLabel* sendError = nullptr;
    AirButton* sendButton = nullptr;
    QLabel* whyLabel = nullptr;
    QLabel* ownTitle = nullptr;
    QLabel* ownKey = nullptr;
    AirButton* copyButton = nullptr;
    QLabel* ownNote = nullptr;
    AirButton* importButton = nullptr;

    QWidget* sentPage = nullptr;
    AirPathPicture* path = nullptr;
    QLabel* sentTitle = nullptr;
    QLabel* sentText = nullptr;
    AirButton* doneButton = nullptr;
};
