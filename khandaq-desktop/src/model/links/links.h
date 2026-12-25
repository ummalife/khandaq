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

#include <QString>
#include <QStringList>
#include <QVector>

/**
 * KHANDAQ (links, task 11): the link contract of docs/LINKS.md (v1), ported from the reference
 * tools/links/link_vectors_check.py. Every function here gives what the reference gives for every
 * vector of tools/links/link_vectors.json (test/model/links_test.cpp).
 *
 * A link is attacker-controlled text: parsing is total and strict, nothing is percent-decoded,
 * nothing from a query is used, and a link never does anything by itself. The router shows a card;
 * only a tap on it sends a request, joins, accepts or unblocks (LINKS.md §7).
 */
namespace Links {

constexpr char host[] = "khandaq.org";
constexpr char appScheme[] = "khandaq";
constexpr char legacyScheme[] = "tox";
/** Longer input is refused before it is parsed. */
constexpr int maxInputChars = 2048;
/** The link check: the first 3 bytes of SHA-256, upper-case hex. */
constexpr int checkHexChars = 6;
/** A link kept before sign-in is delivered while younger than this (LINKS.md §8). */
constexpr qint64 pendingTtlSeconds = 7 * 24 * 3600;
/** Public key 32 bytes, nospam 4 and checksum 2. */
constexpr int toxIdHexChars = 76;
/** A public key, or the chat id of an NGC group. */
constexpr int keyHexChars = 64;
/** "#A1B2C3": the last hex digits of a key (docs/NAMES.md §5.2). */
constexpr int labelHexChars = 6;
constexpr int personNameMaxBytes = 64;
constexpr int groupNameMaxBytes = 48;

/** The kinds this client understands: a person and a group, version 1 of both. */
constexpr char personKind[] = "u";
constexpr char groupKind[] = "g";

/** What parse_link and find_link give: a target, or a refusal with its stable code. */
struct Link
{
    bool ok = false;
    /**
     * Why it was refused: "empty", "bad_chars", "too_long", "not_a_link", "foreign_scheme",
     * "foreign_host", "damaged", "unsupported_kind", "unsupported_version", "unsupported_form", or
     * "no_link" (find_link only).
     */
    QString code;
    /** For "damaged": "body", "check", "segments", "id", "tox_checksum" or "name"; logs only. */
    QString detail;

    /** "u" or "g". */
    QString kind;
    int version = 0;
    /** "web", "scheme", "tox", "khandaq_group" or "khandaq_add". */
    QString form;
    /** A person: the whole Tox ID (76, upper case), its public key (64) and nospam (8). */
    QString toxId;
    QString publicKey;
    QString nospam;
    /** A group: its chat id (64, upper case). */
    QString groupKey;
    /** The name the link gives, as it came: a hint, never trusted. Null when there is none. */
    QString nameHint;
    /** The web form of the same target and hint: what is kept as pending and copied. */
    QString canonical;
    /** The hint as it may be shown (docs/NAMES.md); "" without a hint. */
    QString displayName;
    /** "#A1B2C3" of the key. */
    QString label;

    /** The key the link names: the public key of a person, the chat id of a group. */
    QString key() const;
    bool isPerson() const;
    bool isGroup() const;
};

/** One link (LINKS.md §4). The order of the tests is part of the contract. */
Link parseLink(const QString& text);
/**
 * The first link in pasted text, else the first of ours that was refused, else "no_link" (§6). foundWord, when given, is
 * the word that gave it, its wrappers taken off; empty for "no_link". KHANDAQ (task 16, stage 5): a link of an
 * appearance, which this parser stops at as unsupported_kind, is read on from that word.
 */
Link findLink(const QString& text, QString* foundWord = nullptr);
/**
 * KHANDAQ (GRP-30, §6): the key of the group whose link of today, the web or the app form, is the
 * first link in text, alone or in its invitation (Android KhandaqLink.groupKeyIn); "" for any other
 * text: a person's link, the legacy forms (read where they always were), one that does not open.
 */
QString groupKeyIn(const QString& text);
/**
 * Whether an entry point of the app (an argument, IPC, macOS, the paste button) takes text as a
 * link: it names one of our schemes, or parse_link takes it or refuses it as ours (damaged, or
 * for a newer Khandaq).
 */
bool isOurs(const QString& text);

/** The message a refusal code maps to: "damaged", "update", "not_khandaq"; "" for "empty". */
QString messageOf(const QString& code);
/** The refusals that are ours: said after sign-in rather than dropped (route, LINKS.md §7). */
bool isOursRefused(const QString& code);

enum class Form
{
    /** https://khandaq.org/<kind>#<body>: shared, copied, the QR code. */
    Web,
    /** khandaq://<kind>/<body>: "Open in Khandaq" of the invitation page. */
    Scheme,
};

/**
 * The canonical link of a person (kind "u", their whole Tox ID) or a group ("g", its chat id), with
 * the name hint made from name (§5). An empty string, and error set to the reference's words
 * ("unknown kind", "bad id", "bad Tox ID checksum"), when the ID is not one.
 */
QString buildLink(const QString& kind, const QString& ident, const QString& name,
                  Form form = Form::Web, QString* error = nullptr);
/** What goes into a link for name: whole words within 64 bytes (u), cut at 48 bytes (g). */
QString nameHint(const QString& kind, const QString& name);

/** SHA-256 of "<kind>#<body before the check>", first 3 bytes, upper-case hex. */
QString linkCheck(const QString& kind, const QString& bodyWithoutCheck);
/** "#" and the last six hex digits of the key, upper case. */
QString keyLabel(const QString& keyHex);
/** The 2-byte checksum of a Tox ID: XOR of the even and of the odd bytes of key and nospam. */
bool toxChecksumOk(const QString& toxIdHex);
/** True when the bytes are UTF-8 as RFC 3629 has it: no overlong form, surrogate or > U+10FFFF. */
bool isStrictUtf8(const QByteArray& bytes);

/**
 * docs/NAMES.md §5.1 for a person's name in a link (Names::sanitizeIncomingName), §8 for a group's
 * (Names::sanitizeDisplayText).
 */
QString cleanPersonName(const QString& raw);
QString cleanGroupName(const QString& raw);
/**
 * Whether cleanPersonName and cleanGroupName are the functions of docs/NAMES.md: they are, so the
 * vector test compares display_name too (LINKS.md §14.1).
 */
bool namesContractPorted();

// ---- route ---------------------------------------------------------------------------------

/** What the app knows of itself when a link comes (LINKS.md §7). */
enum class AppState
{
    /** First launch: the profile is not made yet. */
    NoProfile,
    /** The start window or another lock is in front: sign-in, password. */
    Locked,
    Ready,
};

/** What the app knows of the target, the first that holds (§7). */
enum class Relation
{
    None,
    /** The link names our own key, whatever its nospam. */
    Self,
    Blocked,
    Friend,
    RequestSent,
    RequestReceived,
    /** A group we are in. */
    Member,
};

enum class CardState
{
    Self,
    Blocked,
    Contact,
    RequestSent,
    RequestReceived,
    NotContact,
    Member,
    NotMember,
};

/** What a card offers, each only by a tap. */
enum class Action
{
    Unblock,
    OpenChat,
    AcceptRequest,
    AddContact,
    OpenGroup,
    JoinGroup,
};

/** Where the name a card shows comes from. */
enum class NameFrom
{
    Own,
    Link,
    Local,
};

struct Card
{
    CardState state = CardState::NotContact;
    QVector<Action> actions;
    NameFrom nameFrom = NameFrom::Link;
};

/** The card of a person for what the app knows of them. */
Card contactCard(Relation relation);
/** The card of a group: Member, or anything else for one we are not in. */
Card groupCard(Relation relation);

/** What the app does with a link. */
struct Decision
{
    enum class Do
    {
        Ignore,
        /** Kept until the profile is open: pending is the text kept. */
        StorePending,
        /** message is "damaged", "update" or "not_khandaq". */
        ShowError,
        ShowCard,
    };

    Do what = Do::Ignore;
    QString pending;
    QString message;
    QString code;
    /** The parsed link, for a card. */
    Link link;
};

/** Without the relation: what any entry point does with text in this state of the app. */
Decision decide(const QString& text, AppState app);
/**
 * The whole route of the reference: decide, then the card for the relation. selfPublicKey is our
 * own key; a person's link naming it is our own whatever relation says.
 */
Decision route(const QString& text, AppState app, const QString& selfPublicKey, Relation relation,
               Card* card);

/** A pending link is delivered once while younger than the TTL; a time ahead of now drops it. */
bool pendingIsFresh(qint64 storedAt, qint64 now);

// For tests and logs: the words of the reference.
QString toString(Relation relation);
Relation relationFromString(const QString& text);
QString toString(CardState state);
QString toString(Action action);
QString toString(NameFrom from);
QString toString(Decision::Do what);
QString toString(AppState app);
AppState appStateFromString(const QString& text);

} // namespace Links
