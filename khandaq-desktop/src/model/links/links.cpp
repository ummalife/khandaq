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

#include "links.h"

#include <QByteArray>
#include <QCryptographicHash>

namespace Links {

namespace {

/** The highest body version this client understands of a kind; 0 for a kind it does not know. */
int maxVersionOf(const QString& kind)
{
    return kind == QLatin1String(personKind) || kind == QLatin1String(groupKind) ? 1 : 0;
}

int idHexOf(const QString& kind)
{
    return kind == QLatin1String(personKind) ? toxIdHexChars : keyHexChars;
}

int nameMaxBytesOf(const QString& kind)
{
    return kind == QLatin1String(personKind) ? personNameMaxBytes : groupNameMaxBytes;
}

/** Space, TAB, LF, VT, FF, CR: the only characters trimmed from the ends of a link. */
bool isAsciiWhiteSpace(QChar c)
{
    const ushort u = c.unicode();
    return u == ' ' || (u >= 0x09 && u <= 0x0D);
}

/** Unicode White_Space (PropList.txt): what separates words in pasted text (§6). */
bool isWhiteSpace(ushort u)
{
    return (u >= 0x09 && u <= 0x0D) || u == 0x20 || u == 0x85 || u == 0xA0 || u == 0x1680
           || (u >= 0x2000 && u <= 0x200A) || u == 0x2028 || u == 0x2029 || u == 0x202F
           || u == 0x205F || u == 0x3000;
}

const QString leadingWrappers = QStringLiteral("<([{\"'«“‘„");
const QString trailingWrappers = QStringLiteral(">)]}\"'».,;:!?“”’");

bool isAsciiLetter(QChar c)
{
    const ushort u = c.unicode();
    return (u >= 'A' && u <= 'Z') || (u >= 'a' && u <= 'z');
}

bool isAsciiDigit(QChar c)
{
    const ushort u = c.unicode();
    return u >= '0' && u <= '9';
}

bool isKindLetter(QChar c)
{
    const ushort u = c.unicode();
    return u >= 'a' && u <= 'z';
}

bool isUpperHex(const QString& text)
{
    if (text.isEmpty()) {
        return false;
    }
    for (const QChar c : text) {
        const ushort u = c.unicode();
        if (!((u >= '0' && u <= '9') || (u >= 'A' && u <= 'F'))) {
            return false;
        }
    }
    return true;
}

bool isAnyHex(const QString& text)
{
    if (text.isEmpty()) {
        return false;
    }
    for (const QChar c : text) {
        const ushort u = c.unicode();
        if (!((u >= '0' && u <= '9') || (u >= 'A' && u <= 'F') || (u >= 'a' && u <= 'f'))) {
            return false;
        }
    }
    return true;
}

/** [A-Za-z0-9_-]+: one field of a body, or base64url. */
bool isSegment(const QString& text)
{
    if (text.isEmpty()) {
        return false;
    }
    for (const QChar c : text) {
        if (!isAsciiLetter(c) && !isAsciiDigit(c) && c != QLatin1Char('_') && c != QLatin1Char('-')) {
            return false;
        }
    }
    return true;
}

/** [A-Za-z0-9_.-]+: the characters a body may hold. */
bool isBodyText(const QString& text)
{
    if (text.isEmpty()) {
        return false;
    }
    for (const QChar c : text) {
        if (!isAsciiLetter(c) && !isAsciiDigit(c) && c != QLatin1Char('_') && c != QLatin1Char('-')
            && c != QLatin1Char('.')) {
            return false;
        }
    }
    return true;
}

/** [1-9][0-9]{0,2}. */
bool isVersion(const QString& text)
{
    if (text.isEmpty() || text.size() > 3 || text.at(0) == QLatin1Char('0')) {
        return false;
    }
    for (const QChar c : text) {
        if (!isAsciiDigit(c)) {
            return false;
        }
    }
    return true;
}

/** [A-Za-z][A-Za-z0-9+.-]*. */
bool isScheme(const QString& text)
{
    if (text.isEmpty() || !isAsciiLetter(text.at(0))) {
        return false;
    }
    for (const QChar c : text) {
        if (!isAsciiLetter(c) && !isAsciiDigit(c) && c != QLatin1Char('+') && c != QLatin1Char('-')
            && c != QLatin1Char('.')) {
            return false;
        }
    }
    return true;
}

/** Where the first of chars stands in text, or its length when none does. */
int firstOf(const QString& text, const char* chars)
{
    int first = text.size();
    for (const char* c = chars; *c; ++c) {
        const int at = text.indexOf(QLatin1Char(*c));
        if (at != -1 && at < first) {
            first = at;
        }
    }
    return first;
}

Link fail(const QString& code, const QString& detail = QString())
{
    Link link;
    link.code = code;
    link.detail = detail;
    return link;
}

QString base64UrlEncode(const QByteArray& data)
{
    return QString::fromLatin1(
        data.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
}

/**
 * The bytes of text, or false unless text is the one canonical unpadded base64url spelling of
 * them: checked by encoding them again, so stray bits in the last character do not pass.
 */
bool base64UrlDecodeStrict(const QString& text, QByteArray* data)
{
    if (!isSegment(text) || text.size() % 4 == 1) {
        return false;
    }
    const QByteArray decoded = QByteArray::fromBase64(text.toLatin1(), QByteArray::Base64UrlEncoding);
    if (base64UrlEncode(decoded) != text) {
        return false;
    }
    *data = decoded;
    return true;
}

/** Strict UTF-8 to text, code point by code point, so no Qt version decides what passes. */
bool decodeUtf8Strict(const QByteArray& bytes, QString* text)
{
    QString out;
    const int size = bytes.size();
    int i = 0;
    while (i < size) {
        const uint b0 = static_cast<uchar>(bytes.at(i));
        uint codePoint = 0;
        int length = 0;
        uint lowest = 0x80;
        uint highest = 0xBF;
        if (b0 < 0x80) {
            out.append(QChar(static_cast<ushort>(b0)));
            ++i;
            continue;
        } else if (b0 >= 0xC2 && b0 <= 0xDF) {
            length = 2;
            codePoint = b0 & 0x1F;
        } else if (b0 >= 0xE0 && b0 <= 0xEF) {
            length = 3;
            codePoint = b0 & 0x0F;
            // No overlong form, no UTF-16 surrogate (CESU-8).
            if (b0 == 0xE0) {
                lowest = 0xA0;
            } else if (b0 == 0xED) {
                highest = 0x9F;
            }
        } else if (b0 >= 0xF0 && b0 <= 0xF4) {
            length = 4;
            codePoint = b0 & 0x07;
            // No overlong form, nothing over U+10FFFF.
            if (b0 == 0xF0) {
                lowest = 0x90;
            } else if (b0 == 0xF4) {
                highest = 0x8F;
            }
        } else {
            return false;
        }
        if (i + length > size) {
            return false;
        }
        for (int k = 1; k < length; ++k) {
            const uint b = static_cast<uchar>(bytes.at(i + k));
            const uint low = k == 1 ? lowest : 0x80;
            const uint high = k == 1 ? highest : 0xBF;
            if (b < low || b > high) {
                return false;
            }
            codePoint = (codePoint << 6) | (b & 0x3F);
        }
        if (QChar::requiresSurrogates(codePoint)) {
            out.append(QChar(QChar::highSurrogate(codePoint)));
            out.append(QChar(QChar::lowSurrogate(codePoint)));
        } else {
            out.append(QChar(static_cast<ushort>(codePoint)));
        }
        i += length;
    }
    *text = out;
    return true;
}

/** The name hint of a body: strict base64url, 1..maxBytes bytes, strict UTF-8, no NUL. */
bool decodeNameHint(const QString& segment, int maxBytes, QString* hint)
{
    QByteArray data;
    if (!base64UrlDecodeStrict(segment, &data) || data.isEmpty() || data.size() > maxBytes
        || data.contains('\0')) {
        return false;
    }
    return decodeUtf8Strict(data, hint);
}

QString webForm(const QString& kind, const QString& body)
{
    return QStringLiteral("https://") + QLatin1String(host) + QLatin1Char('/') + kind
           + QLatin1Char('#') + body;
}

QString schemeForm(const QString& kind, const QString& body)
{
    return QLatin1String(appScheme) + QStringLiteral("://") + kind + QLatin1Char('/') + body;
}

/** "1.<ident>[.<name>].<check>". */
QString makeBody(const QString& kind, const QString& ident, const QString& hint)
{
    QString head = QStringLiteral("1.") + ident;
    if (!hint.isEmpty()) {
        head += QLatin1Char('.') + base64UrlEncode(hint.toUtf8());
    }
    return head + QLatin1Char('.') + linkCheck(kind, head);
}

Link accept(const QString& kind, int version, const QString& form, const QString& ident,
            const QString& hint)
{
    Link link;
    link.ok = true;
    link.kind = kind;
    link.version = version;
    link.form = form;
    link.nameHint = hint;
    if (kind == QLatin1String(personKind)) {
        link.toxId = ident;
        link.publicKey = ident.left(keyHexChars);
        link.nospam = ident.mid(keyHexChars, 8);
        link.displayName = hint.isNull() ? QString(QLatin1String("")) : cleanPersonName(hint);
    } else {
        link.groupKey = ident;
        link.displayName = hint.isNull() ? QString(QLatin1String("")) : cleanGroupName(hint);
    }
    link.canonical = webForm(kind, makeBody(kind, ident, hint));
    link.label = keyLabel(ident.left(keyHexChars));
    return link;
}

Link legacyContact(const QString& hex, const QString& form)
{
    if (hex.size() != toxIdHexChars || !isAnyHex(hex)) {
        return fail(QStringLiteral("damaged"), QStringLiteral("id"));
    }
    const QString toxId = hex.toUpper();
    if (!toxChecksumOk(toxId)) {
        return fail(QStringLiteral("damaged"), QStringLiteral("tox_checksum"));
    }
    return accept(QLatin1String(personKind), 1, form, toxId, QString());
}

Link legacyGroup(const QString& hex, const QString& form)
{
    if (hex.size() != keyHexChars || !isAnyHex(hex)) {
        return fail(QStringLiteral("damaged"), QStringLiteral("id"));
    }
    return accept(QLatin1String(groupKind), 1, form, hex.toUpper(), QString());
}

Link parseBody(const QString& kind, const QString& body, const QString& form)
{
    const QString damaged = QStringLiteral("damaged");
    // 1. The envelope every kind and version keeps: <version>.<field>[.<field>...].<check>
    if (!isBodyText(body)) {
        return fail(damaged, QStringLiteral("body"));
    }
    const QStringList segments = body.split(QLatin1Char('.'));
    if (segments.size() < 3) {
        return fail(damaged, QStringLiteral("body"));
    }
    for (const QString& segment : segments) {
        if (segment.isEmpty()) {
            return fail(damaged, QStringLiteral("body"));
        }
    }
    if (!isVersion(segments.first())) {
        return fail(damaged, QStringLiteral("body"));
    }
    const QString check = segments.last();
    if (check.size() != checkHexChars || !isUpperHex(check)) {
        return fail(damaged, QStringLiteral("body"));
    }
    // 2. The check covers the whole body, so a cut or an edit anywhere is caught here.
    if (check != linkCheck(kind, body.left(body.size() - (checkHexChars + 1)))) {
        return fail(damaged, QStringLiteral("check"));
    }
    // 3. Only now: does this client know the kind and the version?
    const int maxVersion = maxVersionOf(kind);
    if (maxVersion == 0) {
        return fail(QStringLiteral("unsupported_kind"));
    }
    const int version = segments.first().toInt();
    if (version > maxVersion) {
        return fail(QStringLiteral("unsupported_version"));
    }
    // 4. The fields of version 1: <id>[.<name hint>]
    const QStringList fields = segments.mid(1, segments.size() - 2);
    if (fields.size() != 1 && fields.size() != 2) {
        return fail(damaged, QStringLiteral("segments"));
    }
    const QString& ident = fields.first();
    if (ident.size() != idHexOf(kind) || !isUpperHex(ident)) {
        return fail(damaged, QStringLiteral("id"));
    }
    if (kind == QLatin1String(personKind) && !toxChecksumOk(ident)) {
        return fail(damaged, QStringLiteral("tox_checksum"));
    }
    QString hint;
    if (fields.size() == 2 && !decodeNameHint(fields.at(1), nameMaxBytesOf(kind), &hint)) {
        return fail(damaged, QStringLiteral("name"));
    }
    return accept(kind, version, form, ident, hint);
}

Link parseWeb(QString rest)
{
    if (!rest.startsWith(QLatin1String("//"))) {
        return fail(QStringLiteral("not_a_link"));
    }
    rest = rest.mid(2);
    const int end = firstOf(rest, "/?#");
    const QString authority = rest.left(end);
    rest = rest.mid(end);
    // No userinfo, no port, no trailing dot, no other host: compared whole, without case.
    if (authority.toLower() != QLatin1String(host)) {
        return fail(QStringLiteral("foreign_host"));
    }
    const int hashAt = rest.indexOf(QLatin1Char('#'));
    const QString fragment = hashAt == -1 ? QString() : rest.mid(hashAt + 1);
    const QString beforeFragment = hashAt == -1 ? rest : rest.left(hashAt);
    // The query is ignored, whatever it holds.
    const QString path = beforeFragment.left(firstOf(beforeFragment, "?"));
    QString kind;
    if (path.size() == 2 && path.at(0) == QLatin1Char('/') && isKindLetter(path.at(1))) {
        kind = path.mid(1, 1);
    } else if (path.size() >= 3 && path.at(0) == QLatin1Char('/') && isKindLetter(path.at(1))
               && path.at(2) == QLatin1Char('/')) {
        // /<kind>/<alias>: kept for a registry of short names (LINKS.md §12).
        return fail(QStringLiteral("unsupported_form"));
    } else {
        return fail(QStringLiteral("not_a_link"));
    }
    if (fragment.isEmpty()) {
        return fail(QStringLiteral("damaged"), QStringLiteral("body"));
    }
    return parseBody(kind, fragment, QStringLiteral("web"));
}

Link parseApp(QString rest)
{
    if (rest.left(6).toLower() == QLatin1String("group:")) {
        return legacyGroup(rest.mid(6), QStringLiteral("khandaq_group"));
    }
    if (!rest.startsWith(QLatin1String("//"))) {
        return fail(QStringLiteral("not_a_link"));
    }
    rest = rest.mid(2);
    const int end = firstOf(rest, "/?#");
    const QString hostPart = rest.left(end).toLower();
    const QString tail = rest.mid(end);
    if (hostPart.size() == 1 && isKindLetter(hostPart.at(0))) {
        if (!tail.startsWith(QLatin1Char('/'))) {
            return fail(QStringLiteral("damaged"), QStringLiteral("body"));
        }
        const QString body = tail.mid(1);
        if (body.isEmpty() || firstOf(body, "/?#") != body.size()) {
            return fail(QStringLiteral("damaged"), QStringLiteral("body"));
        }
        return parseBody(hostPart, body, QStringLiteral("scheme"));
    }
    if (hostPart == QLatin1String("group")) {
        const QString path = tail.left(firstOf(tail, "?#"));
        if (!path.startsWith(QLatin1Char('/'))) {
            return fail(QStringLiteral("damaged"), QStringLiteral("id"));
        }
        const QString key = path.size() > 1 && path.endsWith(QLatin1Char('/'))
                                ? path.mid(1, path.size() - 2)
                                : path.mid(1);
        return legacyGroup(key, QStringLiteral("khandaq_group"));
    }
    if (hostPart == QLatin1String("add")) {
        const QString path = tail.left(firstOf(tail, "?#"));
        if (!path.isEmpty() && path != QLatin1String("/")) {
            return fail(QStringLiteral("damaged"), QStringLiteral("id"));
        }
        const int queryAt = tail.indexOf(QLatin1Char('?'));
        QString query;
        if (queryAt != -1) {
            query = tail.mid(queryAt + 1);
            query = query.left(firstOf(query, "#"));
        }
        bool found = false;
        QString value;
        for (const QString& pair : query.split(QLatin1Char('&'))) {
            const int equals = pair.indexOf(QLatin1Char('='));
            const QString name = equals == -1 ? pair : pair.left(equals);
            if (name.toLower() == QLatin1String("id")) {
                value = equals == -1 ? QString() : pair.mid(equals + 1);
                found = true;
                break;
            }
        }
        if (!found) {
            return fail(QStringLiteral("damaged"), QStringLiteral("id"));
        }
        return legacyContact(value, QStringLiteral("khandaq_add"));
    }
    return fail(QStringLiteral("not_a_link"));
}

Link parseTox(const QString& rest)
{
    QString payload = rest.startsWith(QLatin1String("//")) ? rest.mid(2) : rest;
    payload = payload.left(firstOf(payload, "?#"));
    while (payload.endsWith(QLatin1Char('/'))) {
        payload.chop(1);
    }
    if (payload.size() == toxIdHexChars) {
        return legacyContact(payload, QStringLiteral("tox"));
    }
    if (payload.size() == keyHexChars) {
        // Android has always read tox:<64 hex> as a public group (ToxLink.java); kept.
        return legacyGroup(payload, QStringLiteral("tox"));
    }
    return fail(QStringLiteral("damaged"), QStringLiteral("id"));
}

QString trimAscii(const QString& text)
{
    int start = 0;
    int end = text.size();
    while (start < end && isAsciiWhiteSpace(text.at(start))) {
        ++start;
    }
    while (end > start && isAsciiWhiteSpace(text.at(end - 1))) {
        --end;
    }
    return text.mid(start, end - start);
}

/** The scheme of text, lower case, when it names one; empty otherwise. */
QString schemeOf(const QString& text)
{
    const int colon = text.indexOf(QLatin1Char(':'));
    if (colon <= 0 || !isScheme(text.left(colon))) {
        return QString();
    }
    return text.left(colon).toLower();
}

/** Whether a code point turns the text around it, breaks its line or hides itself. */
bool isUnsafeInName(uint u)
{
    return u < 0x20 || (u >= 0x7F && u <= 0x9F) || u == 0x061C || u == 0x200B || u == 0x200E
           || u == 0x200F || (u >= 0x2028 && u <= 0x202E) || (u >= 0x2060 && u <= 0x2069)
           || u == 0xFEFF || (u >= 0xFFF9 && u <= 0xFFFB) || u == 0xFFFD;
}

/**
 * A name from a link while the rules of docs/NAMES.md are not on the desktop: what would break the
 * line, turn the text around it or hide itself goes, a run of white space becomes one space.
 */
QString cleanAsPlainText(const QString& raw)
{
    QString out;
    bool space = false;
    const QVector<uint> codePoints = raw.toUcs4();
    for (const uint u : codePoints) {
        const bool white = u < 0x10000 && isWhiteSpace(static_cast<ushort>(u));
        if (white || (u < 0x20)) {
            space = !out.isEmpty();
            continue;
        }
        if (isUnsafeInName(u)) {
            continue;
        }
        if (space) {
            out.append(QLatin1Char(' '));
            space = false;
        }
        out.append(QString::fromUcs4(&u, 1));
    }
    return out;
}

int utf8Length(const QString& text)
{
    return text.toUtf8().size();
}

} // namespace

QString Link::key() const
{
    return isPerson() ? publicKey : groupKey;
}

bool Link::isPerson() const
{
    return ok && kind == QLatin1String(personKind);
}

bool Link::isGroup() const
{
    return ok && kind == QLatin1String(groupKind);
}

QString cleanPersonName(const QString& raw)
{
    return cleanAsPlainText(raw);
}

QString cleanGroupName(const QString& raw)
{
    return cleanAsPlainText(raw);
}

bool namesContractPorted()
{
    return false;
}

bool toxChecksumOk(const QString& toxIdHex)
{
    if (toxIdHex.size() != toxIdHexChars || !isAnyHex(toxIdHex)) {
        return false;
    }
    const QByteArray data = QByteArray::fromHex(toxIdHex.toLatin1());
    uchar check[2] = {0, 0};
    for (int i = 0; i < 36; ++i) {
        check[i % 2] ^= static_cast<uchar>(data.at(i));
    }
    return check[0] == static_cast<uchar>(data.at(36)) && check[1] == static_cast<uchar>(data.at(37));
}

bool isStrictUtf8(const QByteArray& bytes)
{
    QString ignored;
    return decodeUtf8Strict(bytes, &ignored);
}

QString linkCheck(const QString& kind, const QString& bodyWithoutCheck)
{
    const QByteArray digest = QCryptographicHash::hash(
        (kind + QLatin1Char('#') + bodyWithoutCheck).toLatin1(), QCryptographicHash::Sha256);
    return QString::fromLatin1(digest.left(checkHexChars / 2).toHex().toUpper());
}

QString keyLabel(const QString& keyHex)
{
    return QLatin1Char('#') + keyHex.right(labelHexChars).toUpper();
}

Link parseLink(const QString& text)
{
    const QString s = trimAscii(text);
    if (s.isEmpty()) {
        return fail(QStringLiteral("empty"));
    }
    for (const QChar c : s) {
        if (c.unicode() < 0x21 || c.unicode() > 0x7E) {
            return fail(QStringLiteral("bad_chars"));
        }
    }
    if (s.size() > maxInputChars) {
        return fail(QStringLiteral("too_long"));
    }
    const QString scheme = schemeOf(s);
    if (scheme.isEmpty()) {
        return fail(QStringLiteral("not_a_link"));
    }
    const QString rest = s.mid(scheme.size() + 1);
    if (scheme == QLatin1String("https")) {
        return parseWeb(rest);
    }
    if (scheme == QLatin1String(appScheme)) {
        return parseApp(rest);
    }
    if (scheme == QLatin1String(legacyScheme)) {
        return parseTox(rest);
    }
    return fail(QStringLiteral("foreign_scheme"));
}

Link findLink(const QString& text)
{
    Link refused;
    bool anyRefused = false;
    QStringList words;
    QString word;
    for (const QChar c : text) {
        if (isWhiteSpace(c.unicode())) {
            if (!word.isEmpty()) {
                words.append(word);
                word.clear();
            }
        } else {
            word.append(c);
        }
    }
    if (!word.isEmpty()) {
        words.append(word);
    }
    for (const QString& found : words) {
        int start = 0;
        int end = found.size();
        while (start < end && leadingWrappers.contains(found.at(start))) {
            ++start;
        }
        while (end > start && trailingWrappers.contains(found.at(end - 1))) {
            --end;
        }
        const QString candidate = found.mid(start, end - start);
        if (!candidate.startsWith(QLatin1String("https://"), Qt::CaseInsensitive)
            && !candidate.startsWith(QLatin1String(appScheme) + QLatin1Char(':'), Qt::CaseInsensitive)
            && !candidate.startsWith(QLatin1String(legacyScheme) + QLatin1Char(':'),
                                     Qt::CaseInsensitive)) {
            continue;
        }
        const Link result = parseLink(candidate);
        if (result.ok) {
            return result;
        }
        const QString message = messageOf(result.code);
        if (!anyRefused && (message == QLatin1String("damaged") || message == QLatin1String("update"))
            && result.code != QLatin1String("bad_chars") && result.code != QLatin1String("too_long")) {
            refused = result;
            anyRefused = true;
        }
    }
    return anyRefused ? refused : fail(QStringLiteral("no_link"));
}

bool isOurs(const QString& text)
{
    const QString trimmed = trimAscii(text);
    const QString scheme = schemeOf(trimmed);
    if (scheme == QLatin1String(appScheme) || scheme == QLatin1String(legacyScheme)) {
        return true;
    }
    const Link link = parseLink(trimmed);
    return link.ok || isOursRefused(link.code);
}

QString messageOf(const QString& code)
{
    if (code == QLatin1String("damaged") || code == QLatin1String("bad_chars")
        || code == QLatin1String("too_long")) {
        return QStringLiteral("damaged");
    }
    if (code.startsWith(QLatin1String("unsupported_"))) {
        return QStringLiteral("update");
    }
    if (code == QLatin1String("empty") || code.isEmpty()) {
        return QString();
    }
    return QStringLiteral("not_khandaq");
}

bool isOursRefused(const QString& code)
{
    return code == QLatin1String("damaged") || code == QLatin1String("unsupported_kind")
           || code == QLatin1String("unsupported_version")
           || code == QLatin1String("unsupported_form");
}

QString nameHint(const QString& kind, const QString& name)
{
    if (name.isEmpty()) {
        return QString();
    }
    if (kind == QLatin1String(personKind)) {
        QStringList kept;
        for (const QString& word : cleanPersonName(name).split(QLatin1Char(' '))) {
            if (word.isEmpty()
                || utf8Length((kept + QStringList{word}).join(QLatin1Char(' ')))
                       > personNameMaxBytes) {
                break;
            }
            kept.append(word);
        }
        return kept.join(QLatin1Char(' '));
    }
    QVector<uint> codePoints = cleanGroupName(name).toUcs4();
    QString text = QString::fromUcs4(codePoints.constData(), codePoints.size());
    while (utf8Length(text) > groupNameMaxBytes && !codePoints.isEmpty()) {
        codePoints.removeLast();
        text = QString::fromUcs4(codePoints.constData(), codePoints.size());
    }
    int start = 0;
    int end = text.size();
    while (start < end && text.at(start) == QLatin1Char(' ')) {
        ++start;
    }
    while (end > start && text.at(end - 1) == QLatin1Char(' ')) {
        --end;
    }
    return text.mid(start, end - start);
}

QString buildLink(const QString& kind, const QString& ident, const QString& name, Form form,
                  QString* error)
{
    const auto refuse = [error](const char* why) {
        if (error) {
            *error = QString::fromLatin1(why);
        }
        return QString();
    };
    if (maxVersionOf(kind) == 0) {
        return refuse("unknown kind");
    }
    const QString upper = ident.toUpper();
    if (upper.size() != idHexOf(kind) || !isUpperHex(upper)) {
        return refuse("bad id");
    }
    if (kind == QLatin1String(personKind) && !toxChecksumOk(upper)) {
        return refuse("bad Tox ID checksum");
    }
    const QString body = makeBody(kind, upper, nameHint(kind, name));
    return form == Form::Web ? webForm(kind, body) : schemeForm(kind, body);
}

// ---- route ---------------------------------------------------------------------------------

Card contactCard(Relation relation)
{
    Card card;
    switch (relation) {
    case Relation::Self:
        card.state = CardState::Self;
        card.nameFrom = NameFrom::Own;
        break;
    case Relation::Blocked:
        card.state = CardState::Blocked;
        card.actions = {Action::Unblock};
        break;
    case Relation::Friend:
        card.state = CardState::Contact;
        card.actions = {Action::OpenChat};
        card.nameFrom = NameFrom::Local;
        break;
    case Relation::RequestSent:
        card.state = CardState::RequestSent;
        card.actions = {Action::OpenChat};
        card.nameFrom = NameFrom::Local;
        break;
    case Relation::RequestReceived:
        card.state = CardState::RequestReceived;
        card.actions = {Action::AcceptRequest};
        break;
    case Relation::None:
    case Relation::Member:
        card.state = CardState::NotContact;
        card.actions = {Action::AddContact};
        break;
    }
    return card;
}

Card groupCard(Relation relation)
{
    Card card;
    if (relation == Relation::Member) {
        card.state = CardState::Member;
        card.actions = {Action::OpenGroup};
        card.nameFrom = NameFrom::Local;
    } else {
        card.state = CardState::NotMember;
        card.actions = {Action::JoinGroup};
    }
    return card;
}

Decision decide(const QString& text, AppState app)
{
    Decision decision;
    const Link link = parseLink(text);
    const bool ready = app == AppState::Ready;
    if (!link.ok) {
        decision.message = messageOf(link.code);
        decision.code = link.code;
        decision.link = link;
        if (decision.message.isEmpty()) {
            decision.what = Decision::Do::Ignore;
        } else if (!ready) {
            // Ours but refused: kept, so the person sees why once the profile is open. Anything
            // else is not ours and has nothing to say later.
            if (isOursRefused(link.code)) {
                decision.what = Decision::Do::StorePending;
                decision.pending = trimAscii(text);
            } else {
                decision.what = Decision::Do::Ignore;
            }
        } else {
            decision.what = Decision::Do::ShowError;
        }
        return decision;
    }
    decision.link = link;
    if (!ready) {
        decision.what = Decision::Do::StorePending;
        decision.pending = link.canonical;
        return decision;
    }
    decision.what = Decision::Do::ShowCard;
    return decision;
}

Decision route(const QString& text, AppState app, const QString& selfPublicKey, Relation relation,
               Card* card)
{
    const Decision decision = decide(text, app);
    if (decision.what == Decision::Do::ShowCard && card) {
        if (decision.link.isPerson()) {
            const bool own = decision.link.publicKey == selfPublicKey.toUpper();
            *card = contactCard(own ? Relation::Self : relation);
        } else {
            *card = groupCard(relation);
        }
    }
    return decision;
}

bool pendingIsFresh(qint64 storedAt, qint64 now)
{
    const qint64 age = now - storedAt;
    return age >= 0 && age < pendingTtlSeconds;
}

// ---- words ---------------------------------------------------------------------------------

QString toString(Relation relation)
{
    switch (relation) {
    case Relation::None:
        return QStringLiteral("none");
    case Relation::Self:
        return QStringLiteral("self");
    case Relation::Blocked:
        return QStringLiteral("blocked");
    case Relation::Friend:
        return QStringLiteral("friend");
    case Relation::RequestSent:
        return QStringLiteral("request_sent");
    case Relation::RequestReceived:
        return QStringLiteral("request_received");
    case Relation::Member:
        return QStringLiteral("member");
    }
    return QString();
}

Relation relationFromString(const QString& text)
{
    for (const Relation relation :
         {Relation::Self, Relation::Blocked, Relation::Friend, Relation::RequestSent,
          Relation::RequestReceived, Relation::Member}) {
        if (toString(relation) == text) {
            return relation;
        }
    }
    return Relation::None;
}

QString toString(CardState state)
{
    switch (state) {
    case CardState::Self:
        return QStringLiteral("self");
    case CardState::Blocked:
        return QStringLiteral("blocked");
    case CardState::Contact:
        return QStringLiteral("contact");
    case CardState::RequestSent:
        return QStringLiteral("request_sent");
    case CardState::RequestReceived:
        return QStringLiteral("request_received");
    case CardState::NotContact:
        return QStringLiteral("not_contact");
    case CardState::Member:
        return QStringLiteral("member");
    case CardState::NotMember:
        return QStringLiteral("not_member");
    }
    return QString();
}

QString toString(Action action)
{
    switch (action) {
    case Action::Unblock:
        return QStringLiteral("unblock");
    case Action::OpenChat:
        return QStringLiteral("open_chat");
    case Action::AcceptRequest:
        return QStringLiteral("accept_request");
    case Action::AddContact:
        return QStringLiteral("add_contact");
    case Action::OpenGroup:
        return QStringLiteral("open_group");
    case Action::JoinGroup:
        return QStringLiteral("join_group");
    }
    return QString();
}

QString toString(NameFrom from)
{
    switch (from) {
    case NameFrom::Own:
        return QStringLiteral("own");
    case NameFrom::Link:
        return QStringLiteral("link");
    case NameFrom::Local:
        return QStringLiteral("local");
    }
    return QString();
}

QString toString(Decision::Do what)
{
    switch (what) {
    case Decision::Do::Ignore:
        return QStringLiteral("ignore");
    case Decision::Do::StorePending:
        return QStringLiteral("store_pending");
    case Decision::Do::ShowError:
        return QStringLiteral("show_error");
    case Decision::Do::ShowCard:
        return QStringLiteral("show_card");
    }
    return QString();
}

QString toString(AppState app)
{
    switch (app) {
    case AppState::NoProfile:
        return QStringLiteral("no_profile");
    case AppState::Locked:
        return QStringLiteral("locked");
    case AppState::Ready:
        return QStringLiteral("ready");
    }
    return QString();
}

AppState appStateFromString(const QString& text)
{
    if (text == QLatin1String("ready")) {
        return AppState::Ready;
    }
    return text == QLatin1String("locked") ? AppState::Locked : AppState::NoProfile;
}

} // namespace Links
