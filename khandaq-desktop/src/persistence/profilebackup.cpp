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

#include "profilebackup.h"

#include "src/model/air/airautodelete.h"
#include "src/model/air/airstrictjson.h"
#include "src/model/links/links.h"

#include <QCryptographicHash>
#include <QIODevice>
#include <QJsonArray>
#include <QLocale>
#include <QSet>
#include <QVector>
#include <QtEndian>

#include <sodium.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <functional>
#include <limits>
#include <memory>

namespace ProfileBackup {

namespace {

using StrictJson = Air::StrictJson::Reader;
using Node = Air::StrictJson::Node;

const QByteArray dataInfo = QByteArrayLiteral("khandaq backup v2 data");
const QByteArray checkInfo = QByteArrayLiteral("khandaq backup v2 check");

void wipe(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<std::size_t>(bytes.size()));
    }
    bytes.clear();
}

bool refuse(Refusal* refusal, const char* code, const QString& detail = QString())
{
    refusal->code = QLatin1String(code);
    refusal->detail = detail;
    return false;
}

bool isUpperHex(const QString& text, int length)
{
    if (text.size() != length) {
        return false;
    }
    for (const QChar character : text) {
        const ushort code = character.unicode();
        if (!((code >= '0' && code <= '9') || (code >= 'A' && code <= 'F'))) {
            return false;
        }
    }
    return true;
}

/** A public key, a group's chat id or a hash of a file: 64 hexadecimal digits in upper case. */
bool isKey(const QString& text)
{
    return isUpperHex(text, 64);
}

/** A key by its hash: 32 hexadecimal digits in upper case. */
bool isHashed(const QString& text)
{
    return isUpperHex(text, 32);
}

/** No UTF-16 surrogate without its pair: json.loads keeps a lone \ud800 as a code point of its own. */
bool hasLoneSurrogate(const QString& text)
{
    for (int index = 0; index < text.size(); ++index) {
        const QChar character = text.at(index);
        if (character.isHighSurrogate()) {
            if (index + 1 < text.size() && text.at(index + 1).isLowSurrogate()) {
                ++index;
                continue;
            }
            return true;
        }
        if (character.isLowSurrogate()) {
            return true;
        }
    }
    return false;
}

/**
 * A JSON object read as untrusted input (2.5, profile_backup.parse_object): the nesting counted over the bytes
 * first, strict UTF-8 without a byte order mark, the strict reader (no NaN or Infinity, the last of two equal keys,
 * a whole number apart from a fraction), an object at the top. Then typed questions, each one of the reference.
 */
class Json
{
public:
    bool parse(const QByteArray& data)
    {
        if (Air::StrictJson::depthOf(data) > jsonDepthMax || !Links::isStrictUtf8(data)
            || data.startsWith("\xEF\xBB\xBF")) {
            return false;
        }
        decoded = QString::fromUtf8(data);
        reader.reset(new StrictJson(decoded, jsonDepthMax));
        root = reader->parse();
        return root >= 0 && reader->node(root).type == Node::Type::Object;
    }

    int member(int object, const char* key) const
    {
        return reader->member(object, QLatin1String(key));
    }

    bool has(int object, const char* key) const
    {
        return member(object, key) >= 0;
    }

    const Node& node(int index) const
    {
        return reader->node(index);
    }

    /** profile_backup._integer: a whole number of JSON (not a bool, not a fraction), low to high. */
    bool integer(int index, qint64 low, qint64 high) const
    {
        if (index < 0 || node(index).type != Node::Type::Integer) {
            return false;
        }
        const double value = node(index).number;
        return value >= static_cast<double>(low) && value <= static_cast<double>(high);
    }

    qint64 integerOf(int index) const
    {
        return static_cast<qint64>(node(index).number);
    }

    /** profile_backup._text: a string of at most maxBytes of UTF-8, not empty unless empty is allowed. */
    bool text(int index, int maxBytes, bool empty = false) const
    {
        if (index < 0 || node(index).type != Node::Type::String) {
            return false;
        }
        const QString& value = node(index).text;
        if (value.isEmpty() && !empty) {
            return false;
        }
        return !hasLoneSurrogate(value) && value.toUtf8().size() <= maxBytes;
    }

    bool key(int index) const
    {
        return index >= 0 && node(index).type == Node::Type::String && isKey(node(index).text);
    }

    bool hashed(int index) const
    {
        return index >= 0 && node(index).type == Node::Type::String && isHashed(node(index).text);
    }

    bool boolean(int index) const
    {
        return index >= 0 && node(index).type == Node::Type::Bool;
    }

    /** `v is True` */
    bool isTrue(int index) const
    {
        return boolean(index) && node(index).flag;
    }

    bool string(int index, const char* value) const
    {
        return index >= 0 && node(index).type == Node::Type::String && node(index).text == QLatin1String(value);
    }

    bool isArray(int index) const
    {
        return index >= 0 && node(index).type == Node::Type::Array;
    }

    bool isObject(int index) const
    {
        return index >= 0 && node(index).type == Node::Type::Object;
    }

    /** An array of unique keys, at most most of them (blocked, hidden). */
    bool uniqueKeys(int index, int most) const
    {
        if (!isArray(index) || node(index).children.size() > most) {
            return false;
        }
        QSet<QString> seen;
        for (const int child : node(index).children) {
            if (!key(child) || seen.contains(node(child).text)) {
                return false;
            }
            seen.insert(node(child).text);
        }
        return true;
    }

    QJsonValue value(int index) const
    {
        return reader->toJson(index);
    }

    int root = -1;

private:
    QString decoded;
    std::unique_ptr<StrictJson> reader;
};

bool numberOrInteger(const Json& json, int index)
{
    return index >= 0
           && (json.node(index).type == Node::Type::Integer || json.node(index).type == Node::Type::Real);
}

/** profile_backup._muted: -1 (for ever; json.loads gives -1.0 == -1 too), or until a time. */
bool muted(const Json& json, int index)
{
    if (numberOrInteger(json, index) && json.node(index).number == -1.0) {
        return true;
    }
    return json.integer(index, 1, safeInteger);
}

// ---- the sections, each by its read_* of the reference ----

bool readMeta(const QByteArray& body, QJsonObject* out, Refusal* refusal)
{
    Json json;
    if (!json.parse(body)) {
        return refuse(refusal, Code::damaged, QStringLiteral("meta json"));
    }
    const int root = json.root;
    if (!json.string(json.member(root, "format"), format)) {
        return refuse(refusal, Code::damaged, QStringLiteral("meta format"));
    }
    const int client = json.member(root, "client");
    const bool knownClient = json.string(client, "android") || json.string(client, "ios")
                             || json.string(client, "desktop");
    if (!json.integer(json.member(root, "made"), 0, safeInteger) || !knownClient
        || !json.text(json.member(root, "app"), 64) || !json.text(json.member(root, "name"), nameMaxBytes, true)) {
        return refuse(refusal, Code::damaged, QStringLiteral("meta"));
    }
    const int counts = json.member(root, "counts");
    if (!json.isObject(counts)) {
        return refuse(refusal, Code::damaged, QStringLiteral("meta counts"));
    }
    QJsonObject countsOut;
    for (const char* name : {"chats", "messages", "files", "fileBytes"}) {
        const int at = json.member(counts, name);
        if (!json.integer(at, 0, safeInteger)) {
            return refuse(refusal, Code::damaged, QStringLiteral("meta counts"));
        }
        countsOut.insert(QLatin1String(name), static_cast<double>(json.integerOf(at)));
    }
    *out = QJsonObject{{QStringLiteral("made"), json.value(json.member(root, "made"))},
                       {QStringLiteral("client"), json.value(client)},
                       {QStringLiteral("app"), json.value(json.member(root, "app"))},
                       {QStringLiteral("name"), json.value(json.member(root, "name"))},
                       {QStringLiteral("counts"), countsOut}};
    return true;
}

/** KHANDAQ (task 31): a period of auto-delete as a backup carries it: 0, or a valid period in seconds. */
bool autoDeleteDefaultOk(const Json& json, int index)
{
    if (!json.integer(index, 0, Air::AutoDelete::maxPeriod)) {
        return false;
    }
    const qint64 period = json.integerOf(index);
    return period == 0 || Air::AutoDelete::validPeriod(period);
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the "autoDelete" of a person's chat:
 * its kept changes, oldest first, 1 to 16, each {"period", "version", "at", "by", "default"},
 * "by" being "me" or the person's key.
 */
bool autoDeleteOk(const Json& json, int index, const QString& personKey)
{
    if (!json.isArray(index) || json.node(index).children.isEmpty()
        || json.node(index).children.size() > Air::AutoDelete::keptChanges) {
        return false;
    }
    for (const int change : json.node(index).children) {
        if (!json.isObject(change)) {
            return false;
        }
        const int by = json.member(change, "by");
        const bool byOk = json.string(by, "me")
                          || (json.key(by) && json.node(by).text.compare(personKey, Qt::CaseInsensitive) == 0);
        if (!autoDeleteDefaultOk(json, json.member(change, "period"))
            || !json.integer(json.member(change, "version"), 1, 0xFFFFFFFFLL)
            || !json.integer(json.member(change, "at"), 1, safeInteger) || !byOk
            || !json.boolean(json.member(change, "default"))) {
            return false;
        }
    }
    return true;
}

bool readProfile(const QByteArray& body, QJsonObject* out, Refusal* refusal)
{
    Json json;
    if (!json.parse(body)) {
        return refuse(refusal, Code::damaged, QStringLiteral("profile json"));
    }
    const int blocked = json.member(json.root, "blocked");
    QJsonArray keys;
    if (blocked >= 0) {
        if (!json.uniqueKeys(blocked, blockedMax)) {
            return refuse(refusal, Code::damaged, QStringLiteral("profile blocked"));
        }
        keys = json.value(blocked).toArray();
    }
    *out = QJsonObject{{QStringLiteral("blocked"), keys}};
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the default timer, kept when it
    // reads, left out when it does not, as an older reader leaves the key.
    const int autoDelete = json.member(json.root, "autoDeleteDefault");
    if (autoDeleteDefaultOk(json, autoDelete)) {
        out->insert(QStringLiteral("autoDeleteDefault"), json.value(autoDelete));
    }
    // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community, kept
    // only as the JSON value true; any other value is left out, never refused.
    const int hintSeen = json.member(json.root, "communityHintSeen");
    if (json.isTrue(hintSeen)) {
        out->insert(QStringLiteral("communityHintSeen"), true);
    }
    return true;
}

bool readChatLooks(const QByteArray& body, QJsonObject* out, Refusal* refusal)
{
    Json json;
    if (!json.parse(body)) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat-looks json"));
    }
    const int chats = json.member(json.root, "chats");
    if (!json.isObject(chats)) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat-looks"));
    }
    // The last of two equal keys is the one kept: as a dict, the map counts each key once.
    const Node& map = json.node(chats);
    QJsonObject entries;
    for (int item = 0; item < map.keys.size(); ++item) {
        if (!isKey(map.keys.at(item))) {
            return refuse(refusal, Code::damaged, QStringLiteral("chat-looks"));
        }
        entries.insert(map.keys.at(item), json.value(map.children.at(item)));
    }
    if (entries.size() > chatLooksMax) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat-looks"));
    }
    *out = entries;
    return true;
}

enum class ChatKind
{
    Person,
    Group,
    Saved,
};

bool readChatHeader(const QByteArray& line, QJsonObject* out, ChatKind* kind, Refusal* refusal)
{
    Json json;
    if (!json.parse(line)) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat header json"));
    }
    const int root = json.root;
    const int chat = json.member(root, "chat");
    if (json.string(chat, "person")) {
        *kind = ChatKind::Person;
    } else if (json.string(chat, "group")) {
        *kind = ChatKind::Group;
    } else if (json.string(chat, "saved")) {
        *kind = ChatKind::Saved;
    } else {
        return refuse(refusal, Code::damaged, QStringLiteral("chat kind"));
    }
    QJsonObject made{{QStringLiteral("chat"), json.value(chat)}};
    if (*kind == ChatKind::Saved) {
        if (json.has(root, "key")) {
            return refuse(refusal, Code::damaged, QStringLiteral("saved key"));
        }
    } else if (!json.key(json.member(root, "key"))) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat key"));
    } else {
        made.insert(QStringLiteral("key"), json.value(json.member(root, "key")));
    }
    const bool person = *kind == ChatKind::Person;
    const bool group = *kind == ChatKind::Group;
    const bool saved = *kind == ChatKind::Saved;
    struct Check
    {
        const char* name;
        std::function<bool(int)> ok;
    };
    const Check checks[] = {
        {"alias", [&](int at) { return person && json.text(at, nameMaxBytes); }},
        {"note", [&](int at) { return person && json.text(at, textMaxBytes); }},
        {"verified", [&](int at) { return person && json.integer(at, 0, safeInteger); }},
        {"name", [&](int at) { return group && json.text(at, nameMaxBytes, true); }},
        {"selfName", [&](int at) { return group && json.text(at, nameMaxBytes); }},
        {"left", [&](int at) { return group && json.boolean(at); }},
        {"hidden", [&](int at) { return group && json.uniqueKeys(at, hiddenMax); }},
        {"newMemberHistory",
         [&](int at) { return group && (json.string(at, "visible") || json.string(at, "hidden")); }},
        {"signKey", [&](int at) { return group && json.key(at); }},
        {"muted", [&](int at) { return !saved && muted(json, at); }},
        {"sound", [&](int at) { return !saved && json.text(at, soundMaxBytes); }},
        {"pinned", [&](int at) { return json.boolean(at); }},
        {"favourite", [&](int at) { return !saved && json.boolean(at); }},
        {"draft", [&](int at) { return json.text(at, textMaxBytes); }},
    };
    for (const Check& check : checks) {
        const int at = json.member(root, check.name);
        if (at < 0) {
            continue;
        }
        if (!check.ok(at)) {
            return refuse(refusal, Code::damaged, QStringLiteral("chat ") + QLatin1String(check.name));
        }
        made.insert(QLatin1String(check.name), json.value(at));
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the timer of a person's chat and our
    // own in a group, kept when they read, left out when they do not, as an older reader leaves them.
    const int autoDelete = json.member(root, "autoDelete");
    if (person && autoDeleteOk(json, autoDelete, made.value(QStringLiteral("key")).toString())) {
        made.insert(QStringLiteral("autoDelete"), json.value(autoDelete));
    }
    const int own = json.member(root, "autoDeleteOwn");
    if (group && autoDeleteDefaultOk(json, own)) {
        made.insert(QStringLiteral("autoDeleteOwn"), json.value(own));
    }
    *out = made;
    return true;
}

bool reactionsOk(const Json& json, int index)
{
    if (!json.isArray(index) || json.node(index).children.size() > reactionsMax) {
        return false;
    }
    QSet<QString> emoji;
    for (const int item : json.node(index).children) {
        if (!json.isObject(item)) {
            return false;
        }
        const int e = json.member(item, "e");
        if (!json.text(e, emojiMaxBytes) || emoji.contains(json.node(e).text)) {
            return false;
        }
        emoji.insert(json.node(e).text);
        const int by = json.member(item, "by");
        if (!json.isArray(by)) {
            return false;
        }
        const QVector<int>& actors = json.node(by).children;
        if (actors.isEmpty() || actors.size() > actorsMax) {
            return false;
        }
        QSet<QString> seen;
        for (const int actor : actors) {
            if (!(json.string(actor, "me") || json.key(actor) || json.hashed(actor))) {
                return false;
            }
            if (seen.contains(json.node(actor).text)) {
                return false;
            }
            seen.insert(json.node(actor).text);
        }
    }
    return true;
}

/** A message line; *skipped for a line of a kind a newer version writes (none of text, file, call). */
bool readMessage(const QByteArray& line, ChatKind chat, QJsonObject* out, bool* skipped, Refusal* refusal)
{
    *skipped = false;
    Json json;
    if (!json.parse(line)) {
        return refuse(refusal, Code::damaged, QStringLiteral("message json"));
    }
    const int root = json.root;
    const int textAt = json.member(root, "text");
    const int fileAt = json.member(root, "file");
    const int callAt = json.member(root, "call");
    const int kinds = (textAt >= 0 ? 1 : 0) + (fileAt >= 0 ? 1 : 0) + (callAt >= 0 ? 1 : 0);
    if (kinds == 0) {
        *skipped = true;
        return true;
    }
    if (kinds != 1) {
        return refuse(refusal, Code::damaged, QStringLiteral("message kinds"));
    }
    const int t = json.member(root, "t");
    if (!json.integer(t, 0, safeInteger)) {
        return refuse(refusal, Code::damaged, QStringLiteral("message t"));
    }
    const int sender = json.member(root, "from");
    const bool ours = json.string(sender, "me");
    if (!(ours || (json.key(sender) && chat != ChatKind::Saved))) {
        return refuse(refusal, Code::damaged, QStringLiteral("message from"));
    }
    QJsonObject made{{QStringLiteral("t"), json.value(t)}, {QStringLiteral("from"), json.value(sender)}};
    enum class Is
    {
        Text,
        File,
        Call
    } kind = textAt >= 0 ? Is::Text : fileAt >= 0 ? Is::File : Is::Call;
    if (kind == Is::Text) {
        if (!json.text(textAt, textMaxBytes)) {
            return refuse(refusal, Code::damaged, QStringLiteral("message text"));
        }
        made.insert(QStringLiteral("text"), json.value(textAt));
    } else if (kind == Is::File) {
        const int sha = json.member(fileAt, "sha256");
        if (!json.isObject(fileAt) || !json.text(json.member(fileAt, "name"), nameMaxBytes)
            || !json.integer(json.member(fileAt, "size"), 0, safeInteger) || !json.key(json.member(fileAt, "id"))
            || (sha >= 0 && !json.key(sha))) {
            return refuse(refusal, Code::damaged, QStringLiteral("message file"));
        }
        QJsonObject file;
        for (const char* name : {"name", "size", "id", "sha256"}) {
            const int at = json.member(fileAt, name);
            if (at >= 0) {
                file.insert(QLatin1String(name), json.value(at));
            }
        }
        made.insert(QStringLiteral("file"), file);
    } else {
        if (chat != ChatKind::Person || !json.isObject(callAt)
            || !json.integer(json.member(callAt, "seconds"), 0, safeInteger)
            || !json.boolean(json.member(callAt, "answered"))) {
            return refuse(refusal, Code::damaged, QStringLiteral("message call"));
        }
        made.insert(QStringLiteral("call"),
                    QJsonObject{{QStringLiteral("seconds"), json.value(json.member(callAt, "seconds"))},
                                {QStringLiteral("answered"), json.value(json.member(callAt, "answered"))}});
    }
    const bool group = chat == ChatKind::Group;
    const bool person = chat == ChatKind::Person;
    struct Check
    {
        const char* name;
        std::function<bool(int)> ok;
    };
    const Check checks[] = {
        {"name", [&](int at) { return group && json.text(at, nameMaxBytes, true); }},
        {"state",
         [&](int at) {
             return ours && chat != ChatKind::Saved && kind != Is::Call
                    && (json.string(at, "unsent") || json.string(at, "sent") || json.string(at, "delivered")
                        || json.string(at, "read"));
         }},
        {"v3", [&](int at) { return person && kind == Is::Text && json.key(at); }},
        {"gid",
         [&](int at) {
             return group && kind == Is::Text && at >= 0 && json.node(at).type == Node::Type::String
                    && isUpperHex(json.node(at).text, 8);
         }},
        {"private", [&](int at) { return group && kind != Is::Call && json.key(at); }},
        {"synced", [&](int at) { return group && !ours && json.isTrue(at); }},
        {"unconfirmed", [&](int at) { return group && !ours && json.isTrue(at); }},
        {"edited", [&](int at) { return kind == Is::Text && json.integer(at, 0, safeInteger); }},
        {"reply", [&](int at) { return kind == Is::File && json.text(at, textMaxBytes); }},
        {"caption", [&](int at) { return kind == Is::Text && json.isTrue(at); }},
        {"action", [&](int at) { return kind == Is::Text && json.isTrue(at); }},
        {"pinned", [&](int at) { return kind != Is::Call && json.isTrue(at); }},
        {"reactions", [&](int at) { return kind != Is::Call && reactionsOk(json, at); }},
    };
    for (const Check& check : checks) {
        const int at = json.member(root, check.name);
        if (at < 0) {
            continue;
        }
        if (!check.ok(at)) {
            return refuse(refusal, Code::damaged, QStringLiteral("message ") + QLatin1String(check.name));
        }
        made.insert(QLatin1String(check.name), json.value(at));
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the end of a message, Unix ms; left
    // out when it does not read.
    const int expires = json.member(root, "expires");
    if (chat != ChatKind::Saved && json.integer(expires, 1, safeInteger)) {
        made.insert(QStringLiteral("expires"), json.value(expires));
    }
    // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): when a file of a member of a group said it was
    // sent, kept when it reads (1 to t), else left out.
    const int sentAt = json.member(root, "sentAt");
    if (group && !ours && kind == Is::File && json.integer(sentAt, 1, json.integerOf(t))) {
        made.insert(QStringLiteral("sentAt"), json.value(sentAt));
    }
    // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): when a text of a member of a group said it was
    // written (its author's 02 69), kept when it reads (1 to t), else left out.
    const int written = json.member(root, "written");
    if (group && !ours && kind == Is::Text && json.integer(written, 1, json.integerOf(t))) {
        made.insert(QStringLiteral("written"), json.value(written));
    }
    *out = made;
    return true;
}

// ---- writing JSON ----

void writeString(const QString& text, QByteArray* out)
{
    out->append('"');
    const QByteArray bytes = text.toUtf8();
    for (const char byte : bytes) {
        const unsigned char code = static_cast<unsigned char>(byte);
        switch (code) {
        case '"':
            out->append("\\\"");
            break;
        case '\\':
            out->append("\\\\");
            break;
        case '\n':
            out->append("\\n");
            break;
        case '\r':
            out->append("\\r");
            break;
        case '\t':
            out->append("\\t");
            break;
        case '\b':
            out->append("\\b");
            break;
        case '\f':
            out->append("\\f");
            break;
        default:
            if (code < 0x20) {
                out->append(QStringLiteral("\\u%1").arg(static_cast<uint>(code), 4, 16, QLatin1Char('0')).toLatin1());
            } else {
                out->append(byte);
            }
        }
    }
    out->append('"');
}

void writeValue(const QJsonValue& value, QByteArray* out)
{
    switch (value.type()) {
    case QJsonValue::Null:
    case QJsonValue::Undefined:
        out->append("null");
        return;
    case QJsonValue::Bool:
        out->append(value.toBool() ? "true" : "false");
        return;
    case QJsonValue::Double: {
        const double number = value.toDouble();
        if (std::isfinite(number) && std::floor(number) == number && std::fabs(number) <= 9007199254740991.0) {
            out->append(QByteArray::number(static_cast<qint64>(number)));
        } else if (std::isfinite(number)) {
            out->append(QByteArray::number(number, 'g', QLocale::FloatingPointShortest));
        } else {
            out->append("null");
        }
        return;
    }
    case QJsonValue::String:
        writeString(value.toString(), out);
        return;
    case QJsonValue::Array: {
        out->append('[');
        bool first = true;
        for (const QJsonValue& item : value.toArray()) {
            if (!first) {
                out->append(',');
            }
            first = false;
            writeValue(item, out);
        }
        out->append(']');
        return;
    }
    case QJsonValue::Object: {
        out->append('{');
        const QJsonObject object = value.toObject();
        bool first = true;
        for (auto it = object.constBegin(); it != object.constEnd(); ++it) {
            if (!first) {
                out->append(',');
            }
            first = false;
            writeString(it.key(), out);
            out->append(':');
            writeValue(it.value(), out);
        }
        out->append('}');
        return;
    }
    }
}

quint64 bigEndian64(const char* bytes)
{
    return qFromBigEndian<quint64>(reinterpret_cast<const uchar*>(bytes));
}

} // namespace

// ---- the file ----

QByteArray magic()
{
    return QByteArrayLiteral("KHQBK1\n");
}

bool Refusal::refused() const
{
    return !code.isEmpty();
}

QByteArray saveHeader()
{
    return QByteArray::fromHex("000000001f1bed15");
}

FileKind kindOfFile(const QByteArray& head)
{
    if (head.startsWith(magic())) {
        return FileKind::Backup;
    }
    if (head.startsWith("toxEsave")) {
        return FileKind::EncryptedSave;
    }
    if (head.startsWith(saveHeader())) {
        return FileKind::Save;
    }
    return FileKind::Unknown;
}

int schemeOf(const QByteArray& head)
{
    if (head.size() < magicSize + 1 || !head.startsWith(magic())) {
        return -1;
    }
    return static_cast<unsigned char>(head.at(magicSize));
}

QByteArray headerBytes(std::uint32_t passes, std::uint32_t memoryKib, const QByteArray& salt,
                       const QByteArray& prefix, const QByteArray& check)
{
    if (salt.size() != saltSize || prefix.size() != prefixSize || check.size() != checkSize) {
        return {};
    }
    QByteArray made = magic();
    made.append(static_cast<char>(schemeV2));
    uchar number[4];
    qToBigEndian<quint32>(passes, number);
    made.append(reinterpret_cast<const char*>(number), 4);
    qToBigEndian<quint32>(memoryKib, number);
    made.append(reinterpret_cast<const char*>(number), 4);
    made.append(salt);
    made.append(prefix);
    made.append(check);
    return made;
}

bool readHeader(const QByteArray& data, Header* header, Refusal* refusal)
{
    const int scheme = schemeOf(data);
    if (scheme < 0) {
        return refuse(refusal, Code::notBackup);
    }
    if (scheme == schemeV1) {
        return refuse(refusal, Code::androidV1);
    }
    if (scheme != schemeV2) {
        return refuse(refusal, Code::newer, QStringLiteral("scheme"));
    }
    if (data.size() < headerSize) {
        return refuse(refusal, Code::damaged, QStringLiteral("header"));
    }
    const auto* bytes = reinterpret_cast<const uchar*>(data.constData());
    const quint32 passes = qFromBigEndian<quint32>(bytes + 8);
    const quint32 memoryKib = qFromBigEndian<quint32>(bytes + 12);
    if (passes < leastPasses || passes > mostPasses || memoryKib < leastMemoryKib || memoryKib > mostMemoryKib) {
        return refuse(refusal, Code::damaged, QStringLiteral("kdf"));
    }
    header->passes = passes;
    header->memoryKib = memoryKib;
    header->salt = data.mid(16, saltSize);
    header->prefix = data.mid(32, prefixSize);
    header->check = data.mid(48, checkSize);
    header->bytes = data.left(headerSize);
    return true;
}

bool keysOf(const QByteArray& x, Keys* keys)
{
    if (x.size() != LockVault::keySize) {
        return false;
    }
    QByteArray data = LockVault::hkdfSha256(x, QByteArray(), dataInfo, LockVault::keySize);
    keys->data = LockVault::SecretKey::fromBytes(data);
    wipe(data);
    keys->check = LockVault::hkdfSha256(x, QByteArray(), checkInfo, checkSize);
    return keys->check.size() == checkSize;
}

bool deriveKeys(const QString& password, const QByteArray& salt, std::uint32_t passes, std::uint32_t memoryKib,
                Keys* keys)
{
    QByteArray typed = LockVault::normalizePassword(password);
    LockVault::SecretKey x;
    const bool made = LockVault::argon2id(typed, salt, passes, memoryKib, x);
    wipe(typed);
    if (!made) {
        return false;
    }
    QByteArray xBytes = x.toByteArray();
    const bool ok = keysOf(xBytes, keys);
    wipe(xBytes);
    return ok;
}

QByteArray chunkNonce(const QByteArray& prefix, quint64 index)
{
    QByteArray nonce = prefix;
    uchar number[8];
    qToBigEndian<quint64>(index, number);
    nonce.append(reinterpret_cast<const char*>(number), 8);
    return nonce;
}

// ---- FileWriter ----

FileWriter::FileWriter(QIODevice* out_)
    : out{out_}
{
}

FileWriter::~FileWriter()
{
    wipe(buffer);
}

bool FileWriter::start(const QString& password, const QByteArray& salt, const QByteArray& prefix_,
                       std::uint32_t passes, std::uint32_t memoryKib)
{
    if (started || !deriveKeys(password, salt, passes, memoryKib, &keys)) {
        failed = true;
        return false;
    }
    return begin(salt, prefix_, passes, memoryKib);
}

bool FileWriter::startWithX(const QByteArray& x, const QByteArray& salt, const QByteArray& prefix_,
                            std::uint32_t passes, std::uint32_t memoryKib)
{
    if (started || !keysOf(x, &keys)) {
        failed = true;
        return false;
    }
    return begin(salt, prefix_, passes, memoryKib);
}

bool FileWriter::begin(const QByteArray& salt, const QByteArray& prefix_, std::uint32_t passes,
                       std::uint32_t memoryKib)
{
    started = true;
    head = headerBytes(passes, memoryKib, salt, prefix_, keys.check);
    prefix = prefix_;
    if (head.size() != headerSize || out->write(head) != headerSize) {
        failed = true;
        return false;
    }
    written = headerSize;
    buffer.reserve(chunkSize);
    return true;
}

bool FileWriter::write(const QByteArray& content)
{
    return write(content.constData(), content.size());
}

bool FileWriter::write(const char* data, qint64 size)
{
    if (!started || finished || failed) {
        return false;
    }
    taken += size;
    while (size > 0) {
        const qint64 room = chunkSize - buffer.size();
        const qint64 part = std::min(room, size);
        buffer.append(data, static_cast<int>(part));
        data += part;
        size -= part;
        // A full chunk goes as one that is not the last: the last is sealed at finish, empty when the content
        // ends here.
        if (buffer.size() == chunkSize && !seal(false)) {
            return false;
        }
    }
    return true;
}

bool FileWriter::seal(bool last)
{
    const char flag = last ? 1 : 0;
    const QByteArray associated = head + QByteArray(1, flag);
    QByteArray sealed = LockVault::seal(keys.data.data(), chunkNonce(prefix, index), buffer, associated);
    QByteArray chunk(1, flag);
    uchar length[4];
    qToBigEndian<quint32>(static_cast<quint32>(buffer.size()), length);
    chunk.append(reinterpret_cast<const char*>(length), 4);
    wipe(buffer);
    buffer.reserve(chunkSize);
    if (sealed.size() < tagSize) {
        failed = true;
        return false;
    }
    chunk.append(sealed);
    if (out->write(chunk) != chunk.size()) {
        failed = true;
        return false;
    }
    written += chunk.size();
    ++index;
    return true;
}

bool FileWriter::finish()
{
    if (!started || finished || failed) {
        return false;
    }
    if (!seal(true)) {
        return false;
    }
    finished = true;
    return true;
}

qint64 FileWriter::fileBytes() const
{
    return written;
}

qint64 FileWriter::contentBytes() const
{
    return taken;
}

// ---- FileReader ----

FileReader::FileReader(QIODevice* in_)
    : in{in_}
{
}

FileReader::~FileReader()
{
    wipe(plain);
}

bool FileReader::take(char* data, qint64 size)
{
    qint64 got = 0;
    while (got < size) {
        const qint64 one = in->read(data + got, size - got);
        if (one <= 0) {
            return false;
        }
        got += one;
    }
    consumed += size;
    return true;
}

bool FileReader::readHeader(Refusal* refusal)
{
    QByteArray bytes(headerSize, '\0');
    qint64 got = 0;
    while (got < headerSize) {
        const qint64 one = in->read(bytes.data() + got, headerSize - got);
        if (one <= 0) {
            break;
        }
        got += one;
    }
    bytes.truncate(static_cast<int>(got));
    consumed = got;
    if (!ProfileBackup::readHeader(bytes, &head, refusal)) {
        return false;
    }
    headerRead = true;
    return true;
}

const Header& FileReader::header() const
{
    return head;
}

bool FileReader::unlock(const QString& password, Refusal* refusal)
{
    if (!headerRead) {
        return refuse(refusal, Code::damaged, QStringLiteral("header"));
    }
    if (!deriveKeys(password, head.salt, head.passes, head.memoryKib, &keys)) {
        return refuse(refusal, Code::damaged, QStringLiteral("kdf"));
    }
    return unlockWithKeys(refusal);
}

bool FileReader::unlockWithX(const QByteArray& x, Refusal* refusal)
{
    if (!headerRead || !keysOf(x, &keys)) {
        return refuse(refusal, Code::damaged, QStringLiteral("kdf"));
    }
    return unlockWithKeys(refusal);
}

bool FileReader::unlockWithKeys(Refusal* refusal)
{
    if (keys.check.size() != checkSize
        || sodium_memcmp(keys.check.constData(), head.check.constData(), checkSize) != 0) {
        return refuse(refusal, Code::wrongPassword);
    }
    unlocked = true;
    return true;
}

bool FileReader::nextChunk(Refusal* refusal)
{
    char flagAndLength[chunkHeadSize];
    if (!take(flagAndLength, chunkHeadSize)) {
        return refuse(refusal, Code::damaged, QStringLiteral("truncated"));
    }
    const unsigned char flag = static_cast<unsigned char>(flagAndLength[0]);
    const quint32 length = qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(flagAndLength + 1));
    if (flag > 1 || length > static_cast<quint32>(chunkSize) || (flag == 0 && length != chunkSize)) {
        return refuse(refusal, Code::damaged, QStringLiteral("chunk"));
    }
    QByteArray sealed(static_cast<int>(length) + tagSize, '\0');
    if (!take(sealed.data(), sealed.size())) {
        return refuse(refusal, Code::damaged, QStringLiteral("truncated"));
    }
    wipe(plain);
    const QByteArray associated = head.bytes + QByteArray(1, static_cast<char>(flag));
    if (!LockVault::open(keys.data.data(), chunkNonce(head.prefix, index), sealed, associated, plain)) {
        return refuse(refusal, Code::damaged, QStringLiteral("chunk %1").arg(index));
    }
    at = 0;
    ++index;
    lastSeen = flag == 1;
    return true;
}

bool FileReader::read(char* data, qint64 size, Refusal* refusal)
{
    if (!unlocked) {
        return refuse(refusal, Code::damaged, QStringLiteral("locked"));
    }
    while (size > 0) {
        if (at >= plain.size()) {
            if (lastSeen) {
                return refuse(refusal, Code::damaged, QStringLiteral("section length"));
            }
            if (!nextChunk(refusal)) {
                return false;
            }
            continue;
        }
        const qint64 part = std::min<qint64>(size, plain.size() - at);
        if (data) {
            std::memcpy(data, plain.constData() + at, static_cast<std::size_t>(part));
            data += part;
        }
        at += static_cast<int>(part);
        size -= part;
    }
    return true;
}

bool FileReader::read(QByteArray* data, qint64 size, Refusal* refusal)
{
    if (size < 0 || size > std::numeric_limits<int>::max()) {
        return refuse(refusal, Code::damaged, QStringLiteral("section length"));
    }
    data->resize(static_cast<int>(size));
    return read(data->data(), size, refusal);
}

bool FileReader::skip(qint64 size, Refusal* refusal)
{
    return read(static_cast<char*>(nullptr), size, refusal);
}

bool FileReader::atEnd(bool* end, Refusal* refusal)
{
    while (at >= plain.size()) {
        if (lastSeen) {
            // The content ended: the file must end with it.
            char extra = 0;
            if (in->read(&extra, 1) > 0) {
                return refuse(refusal, Code::damaged, QStringLiteral("trailing"));
            }
            *end = true;
            return true;
        }
        if (!nextChunk(refusal)) {
            return false;
        }
    }
    *end = false;
    return true;
}

qint64 FileReader::fileBytesRead() const
{
    return consumed;
}

// ---- the content ----

qint64 sectionMax(int kind)
{
    switch (kind) {
    case static_cast<int>(Kind::Meta):
        return 64 * 1024;
    case static_cast<int>(Kind::Identity):
        return 64 * 1024 * 1024;
    case static_cast<int>(Kind::Profile):
        return 4 * 1024 * 1024;
    case static_cast<int>(Kind::Avatar):
        return 1024 * 1024;
    case static_cast<int>(Kind::Appearance):
        return 2162688;
    case static_cast<int>(Kind::ChatLooks):
        return 4 * 1024 * 1024;
    case static_cast<int>(Kind::ChatPicture):
        return 64 + 2 * 1024 * 1024;
    default:
        return -1;
    }
}

QString pictureKind(const QByteArray& data)
{
    if (data.startsWith(QByteArray::fromHex("89504e470d0a1a0a"))) {
        return QStringLiteral("png");
    }
    if (data.startsWith(QByteArray::fromHex("ffd8ff"))) {
        return QStringLiteral("jpeg");
    }
    return {};
}

QString hashedKey(const QString& key)
{
    const QByteArray digest = QCryptographicHash::hash(key.toUpper().toLatin1(), QCryptographicHash::Sha256);
    return QString::fromLatin1(digest.left(16).toHex()).toUpper();
}

QByteArray sectionHead(int kind, quint64 length, bool needed)
{
    QByteArray head;
    head.append(static_cast<char>(kind));
    head.append(static_cast<char>(needed ? neededFlag : 0));
    uchar number[8];
    qToBigEndian<quint64>(length, number);
    head.append(reinterpret_cast<const char*>(number), 8);
    return head;
}

QByteArray jsonBytes(const QJsonValue& value)
{
    QByteArray out;
    writeValue(value, &out);
    return out;
}

QByteArray metaBody(qint64 madeMs, const QString& client, const QString& app, const QString& name,
                    const Counts& counts)
{
    const QJsonObject countsObject{{QStringLiteral("chats"), static_cast<double>(counts.chats)},
                                   {QStringLiteral("messages"), static_cast<double>(counts.messages)},
                                   {QStringLiteral("files"), static_cast<double>(counts.files)},
                                   {QStringLiteral("fileBytes"), static_cast<double>(counts.fileBytes)}};
    return jsonBytes(QJsonObject{{QStringLiteral("format"), QLatin1String(format)},
                                 {QStringLiteral("made"), static_cast<double>(madeMs)},
                                 {QStringLiteral("client"), client},
                                 {QStringLiteral("app"), app},
                                 {QStringLiteral("name"), name},
                                 {QStringLiteral("counts"), countsObject}});
}

ContentVisitor::~ContentVisitor() = default;

bool ContentVisitor::meta(const QJsonObject&)
{
    return true;
}

bool ContentVisitor::identity(const QByteArray&)
{
    return true;
}

bool ContentVisitor::profile(const QJsonObject&)
{
    return true;
}

bool ContentVisitor::avatar(const QByteArray&, const QString&)
{
    return true;
}

bool ContentVisitor::appearance(const QByteArray&)
{
    return true;
}

bool ContentVisitor::chatLooks(const QJsonObject&)
{
    return true;
}

bool ContentVisitor::chatPicture(const QString&, const QByteArray&)
{
    return true;
}

bool ContentVisitor::chatHeader(const QJsonObject&)
{
    return true;
}

bool ContentVisitor::message(const QJsonObject&)
{
    return true;
}

bool ContentVisitor::chatEnd(int)
{
    return true;
}

bool ContentVisitor::fileStart(const QString&, qint64)
{
    return true;
}

bool ContentVisitor::fileData(const char*, int)
{
    return true;
}

bool ContentVisitor::fileEnd()
{
    return true;
}

void ContentVisitor::unknownSection(int)
{
}

bool ContentVisitor::progress(qint64)
{
    return true;
}

namespace {

/** The visitor stopped: its own refusal, or the reading's when it gave none. */
bool stopped(ContentVisitor& visitor, Refusal* refusal)
{
    if (visitor.stop.refused()) {
        *refusal = visitor.stop;
    } else {
        refuse(refusal, Code::cancelled);
    }
    return false;
}

/**
 * The rest of the file after a section that refuses it as newer: as the reference opens every chunk and splits
 * every section before it reads one, a file damaged further on is damaged, not newer.
 */
bool drain(FileReader& reader, Refusal* refusal)
{
    while (true) {
        bool end = false;
        if (!reader.atEnd(&end, refusal)) {
            return false;
        }
        if (end) {
            return true;
        }
        char head[sectionHeadSize];
        if (!reader.read(head, sectionHeadSize, refusal)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section head"));
        }
        const int kind = static_cast<unsigned char>(head[0]);
        const quint64 length = bigEndian64(head + 2);
        const qint64 most = sectionMax(kind);
        if (most >= 0 && length > static_cast<quint64>(most)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section too large"));
        }
        if (length > static_cast<quint64>(std::numeric_limits<qint64>::max())
            || !reader.skip(static_cast<qint64>(length), refusal)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section length"));
        }
    }
}

/** A chat section, line by line as it streams (profile_backup.read_chat). */
bool readChat(FileReader& reader, quint64 length, ContentVisitor& visitor, QString* ident, qint64* lines,
              Refusal* refusal)
{
    QByteArray line;
    quint64 left = length;
    bool headerDone = false;
    ChatKind kind = ChatKind::Person;
    qint64 last = 0;
    int skipped = 0;
    *lines = 0;
    QByteArray piece;
    bool endedWithNewline = false;
    while (left > 0) {
        const qint64 size = static_cast<qint64>(std::min<quint64>(left, chunkSize));
        if (!reader.read(&piece, size, refusal)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section length"));
        }
        left -= static_cast<quint64>(size);
        int from = 0;
        while (from < piece.size()) {
            const int newline = piece.indexOf('\n', from);
            const int end = newline < 0 ? piece.size() : newline;
            line.append(piece.constData() + from, end - from);
            if (line.size() > lineMax) {
                return refuse(refusal, Code::damaged, QStringLiteral("chat line"));
            }
            if (newline < 0) {
                endedWithNewline = false;
                break;
            }
            from = newline + 1;
            endedWithNewline = true;
            if (line.isEmpty() || line.endsWith('\r')) {
                return refuse(refusal, Code::damaged, QStringLiteral("chat line"));
            }
            if (!headerDone) {
                QJsonObject header;
                if (!readChatHeader(line, &header, &kind, refusal)) {
                    return false;
                }
                headerDone = true;
                *ident = header.value(QStringLiteral("key")).toString(QStringLiteral("saved"));
                if (!visitor.chatHeader(header)) {
                    return stopped(visitor, refusal);
                }
            } else {
                ++*lines;
                QJsonObject message;
                bool skip = false;
                if (!readMessage(line, kind, &message, &skip, refusal)) {
                    return false;
                }
                if (skip) {
                    ++skipped;
                } else {
                    const qint64 t = static_cast<qint64>(message.value(QStringLiteral("t")).toDouble());
                    if (t < last) {
                        return refuse(refusal, Code::damaged, QStringLiteral("message order"));
                    }
                    last = t;
                    if (!visitor.message(message)) {
                        return stopped(visitor, refusal);
                    }
                }
            }
            line.clear();
        }
        if (!visitor.progress(reader.fileBytesRead())) {
            return stopped(visitor, refusal);
        }
    }
    // The body ends with a line feed: no line is left open, and an empty body has no header.
    if (!endedWithNewline || !line.isEmpty() || !headerDone) {
        return refuse(refusal, Code::damaged, QStringLiteral("chat end"));
    }
    if (!visitor.chatEnd(skipped)) {
        return stopped(visitor, refusal);
    }
    return true;
}

/** A file section: its SHA-256, then its bytes, hashed as they stream (profile_backup.read_file_section). */
bool readFile(FileReader& reader, quint64 length, ContentVisitor& visitor, QString* digestText, qint64* size,
              Refusal* refusal)
{
    if (length < 32) {
        return refuse(refusal, Code::damaged, QStringLiteral("file"));
    }
    QByteArray digest;
    if (!reader.read(&digest, 32, refusal)) {
        return refuse(refusal, Code::damaged, QStringLiteral("section length"));
    }
    *digestText = QString::fromLatin1(digest.toHex()).toUpper();
    *size = static_cast<qint64>(length - 32);
    if (!visitor.fileStart(*digestText, *size)) {
        return stopped(visitor, refusal);
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    quint64 left = length - 32;
    QByteArray piece;
    while (left > 0) {
        const qint64 part = static_cast<qint64>(std::min<quint64>(left, chunkSize));
        if (!reader.read(&piece, part, refusal)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section length"));
        }
        left -= static_cast<quint64>(part);
        hash.addData(piece);
        if (!visitor.fileData(piece.constData(), piece.size()) || !visitor.progress(reader.fileBytesRead())) {
            return stopped(visitor, refusal);
        }
    }
    if (hash.result() != digest) {
        return refuse(refusal, Code::damaged, QStringLiteral("file hash"));
    }
    if (!visitor.fileEnd()) {
        return stopped(visitor, refusal);
    }
    return true;
}

} // namespace

bool readContent(FileReader& reader, ContentVisitor& visitor, Refusal* refusal)
{
    Counts counts;
    Counts promised;
    int last = static_cast<int>(Kind::Identity);
    int index = 0;
    QSet<int> single;
    QSet<QString> pictures;
    QSet<QString> chats;
    QSet<QString> files;
    while (true) {
        bool end = false;
        if (!reader.atEnd(&end, refusal)) {
            return false;
        }
        if (end) {
            break;
        }
        char head[sectionHeadSize];
        if (!reader.read(head, sectionHeadSize, refusal)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section head"));
        }
        const int kind = static_cast<unsigned char>(head[0]);
        const unsigned char flags = static_cast<unsigned char>(head[1]);
        const quint64 length = bigEndian64(head + 2);
        const qint64 most = sectionMax(kind);
        if (most >= 0 && length > static_cast<quint64>(most)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section too large"));
        }
        if (length > static_cast<quint64>(std::numeric_limits<qint64>::max())) {
            return refuse(refusal, Code::damaged, QStringLiteral("section length"));
        }
        ++index;
        // Meta first, the identity second (2.5).
        if ((index == 1 && kind != static_cast<int>(Kind::Meta))
            || (index == 2 && kind != static_cast<int>(Kind::Identity))) {
            return refuse(refusal, Code::damaged, QStringLiteral("meta and identity first"));
        }
        if (index == 1) {
            QByteArray body;
            QJsonObject meta;
            if (!reader.read(&body, static_cast<qint64>(length), refusal)) {
                return refuse(refusal, Code::damaged, QStringLiteral("section length"));
            }
            if (!readMeta(body, &meta, refusal)) {
                return false;
            }
            const QJsonObject numbers = meta.value(QStringLiteral("counts")).toObject();
            promised.chats = static_cast<qint64>(numbers.value(QStringLiteral("chats")).toDouble());
            promised.messages = static_cast<qint64>(numbers.value(QStringLiteral("messages")).toDouble());
            promised.files = static_cast<qint64>(numbers.value(QStringLiteral("files")).toDouble());
            promised.fileBytes = static_cast<qint64>(numbers.value(QStringLiteral("fileBytes")).toDouble());
            if (!visitor.meta(meta)) {
                return stopped(visitor, refusal);
            }
            continue;
        }
        if (index == 2) {
            QByteArray save;
            if (!reader.read(&save, static_cast<qint64>(length), refusal)) {
                return refuse(refusal, Code::damaged, QStringLiteral("section length"));
            }
            const bool begins = save.startsWith(saveHeader());
            if (!begins) {
                wipe(save);
                return refuse(refusal, Code::damaged, QStringLiteral("identity"));
            }
            const bool going = visitor.identity(save);
            wipe(save);
            if (!going) {
                return stopped(visitor, refusal);
            }
            continue;
        }
        if (kind < static_cast<int>(Kind::Meta) || kind > static_cast<int>(Kind::File)) {
            if (flags & neededFlag) {
                if (!reader.skip(static_cast<qint64>(length), refusal) || !drain(reader, refusal)) {
                    return false;
                }
                return refuse(refusal, Code::newer, QStringLiteral("section %1").arg(kind));
            }
            if (!reader.skip(static_cast<qint64>(length), refusal)) {
                return refuse(refusal, Code::damaged, QStringLiteral("section length"));
            }
            visitor.unknownSection(kind);
            continue;
        }
        if (kind < last || kind == static_cast<int>(Kind::Meta) || kind == static_cast<int>(Kind::Identity)) {
            return refuse(refusal, Code::damaged, QStringLiteral("section order"));
        }
        last = kind;
        if (kind >= static_cast<int>(Kind::Profile) && kind <= static_cast<int>(Kind::ChatLooks)) {
            if (single.contains(kind)) {
                return refuse(refusal, Code::damaged, QStringLiteral("two sections of one kind"));
            }
            single.insert(kind);
        }
        if (kind == static_cast<int>(Kind::Chat)) {
            QString ident;
            qint64 lines = 0;
            if (!readChat(reader, length, visitor, &ident, &lines, refusal)) {
                return false;
            }
            if (chats.contains(ident)) {
                return refuse(refusal, Code::damaged, QStringLiteral("two sections of a chat"));
            }
            chats.insert(ident);
            ++counts.chats;
            counts.messages += lines;
        } else if (kind == static_cast<int>(Kind::File)) {
            QString digest;
            qint64 size = 0;
            if (!readFile(reader, length, visitor, &digest, &size, refusal)) {
                return false;
            }
            if (files.contains(digest)) {
                return refuse(refusal, Code::damaged, QStringLiteral("two sections of a file"));
            }
            files.insert(digest);
            ++counts.files;
            counts.fileBytes += size;
        } else {
            QByteArray body;
            if (!reader.read(&body, static_cast<qint64>(length), refusal)) {
                return refuse(refusal, Code::damaged, QStringLiteral("section length"));
            }
            bool going = true;
            switch (static_cast<Kind>(kind)) {
            case Kind::Profile: {
                QJsonObject profile;
                if (!readProfile(body, &profile, refusal)) {
                    return false;
                }
                going = visitor.profile(profile);
                break;
            }
            case Kind::Avatar: {
                const QString picture = pictureKind(body);
                if (body.size() > avatarMaxBytes || picture.isEmpty()) {
                    return refuse(refusal, Code::damaged, QStringLiteral("avatar"));
                }
                going = visitor.avatar(body, picture);
                break;
            }
            case Kind::Appearance:
                going = visitor.appearance(body);
                break;
            case Kind::ChatLooks: {
                QJsonObject looks;
                if (!readChatLooks(body, &looks, refusal)) {
                    return false;
                }
                going = visitor.chatLooks(looks);
                break;
            }
            case Kind::ChatPicture: {
                const QString key = QString::fromLatin1(body.left(64));
                const QByteArray jpeg = body.mid(64);
                if (body.size() < 64 || !isKey(key) || pictureKind(jpeg) != QLatin1String("jpeg")) {
                    return refuse(refusal, Code::damaged, QStringLiteral("chat-picture"));
                }
                if (pictures.contains(key)) {
                    return refuse(refusal, Code::damaged, QStringLiteral("two pictures of a chat"));
                }
                pictures.insert(key);
                going = visitor.chatPicture(key, jpeg);
                break;
            }
            default:
                break;
            }
            if (!going) {
                return stopped(visitor, refusal);
            }
        }
        if (!visitor.progress(reader.fileBytesRead())) {
            return stopped(visitor, refusal);
        }
    }
    if (index < 2) {
        return refuse(refusal, Code::damaged, QStringLiteral("meta and identity first"));
    }
    if (counts.chats != promised.chats || counts.messages != promised.messages || counts.files != promised.files
        || counts.fileBytes != promised.fileBytes) {
        return refuse(refusal, Code::damaged, QStringLiteral("counts"));
    }
    return true;
}

} // namespace ProfileBackup
