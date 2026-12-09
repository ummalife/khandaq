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

#include "textformatter.h"

#include <QRegularExpression>
#include <QVector>

// clang-format off

namespace {
// Note: escaping of '\' is only needed because QStringLiteral is broken by linebreak
const QString SINGLE_SIGN_PATTERN = QStringLiteral("(?<=^|\\s)"
                                                          "[%1]"
                                                          "(?!\\s)"
                                                          "([^%1\\n]+?)"
                                                          "(?<!\\s)"
                                                          "[%1]"
                                                          "(?=$|\\s)");

const QString SINGLE_SLASH_PATTERN = QStringLiteral("(?<=^|\\s)"
                                                           "/"
                                                           "(?!\\s)"
                                                           "([^/\\n]+?)"
                                                           "(?<!\\s)"
                                                           "/"
                                                           "(?=$|\\s)");

const QString DOUBLE_SIGN_PATTERN = QStringLiteral("(?<=^|\\s)"
                                                          "[%1]{2}"
                                                          "(?!\\s)"
                                                          "([^\\n]+?)"
                                                          "(?<!\\s)"
                                                          "[%1]{2}"
                                                          "(?=$|\\s)");

// The block is bounded to 8000 characters. A character class keeps the pattern small; a repeated
// group such as (?:.|\n){1,8000} is too large for PCRE2 to compile, and then never matches.
const QString MULTILINE_CODE = QStringLiteral("(?<=^|\\s)"
                                                     "```"
                                                     "(?!`)"
                                                     "([\\s\\S]{1,8000}?)"
                                                     "(?<!`)"
                                                     "```"
                                                     "(?=$|\\s)");

#define REGEXP_WRAPPER_PAIR(pattern, wrapper)\
{QRegularExpression(pattern,QRegularExpression::UseUnicodePropertiesOption),QStringLiteral(wrapper)}

const QPair<QRegularExpression, QString> REGEX_TO_WRAPPER[] {
    REGEXP_WRAPPER_PAIR(SINGLE_SLASH_PATTERN, "<i>%1</i>"),
    REGEXP_WRAPPER_PAIR(SINGLE_SIGN_PATTERN.arg('*'), "<b>%1</b>"),
    REGEXP_WRAPPER_PAIR(SINGLE_SIGN_PATTERN.arg('_'), "<u>%1</u>"),
    REGEXP_WRAPPER_PAIR(SINGLE_SIGN_PATTERN.arg('~'), "<s>%1</s>"),
    REGEXP_WRAPPER_PAIR(SINGLE_SIGN_PATTERN.arg('`'), "<font color=#595959><code>%1</code></font>"),
    REGEXP_WRAPPER_PAIR(DOUBLE_SIGN_PATTERN.arg('*'), "<b>%1</b>"),
    REGEXP_WRAPPER_PAIR(DOUBLE_SIGN_PATTERN.arg('/'), "<i>%1</i>"),
    REGEXP_WRAPPER_PAIR(DOUBLE_SIGN_PATTERN.arg('_'), "<u>%1</u>"),
    REGEXP_WRAPPER_PAIR(DOUBLE_SIGN_PATTERN.arg('~'), "<s>%1</s>"),
    REGEXP_WRAPPER_PAIR(MULTILINE_CODE, "<font color=#595959><code>%1</code></font>"),
};

#undef REGEXP_WRAPPER_PAIR

const QString HREF_WRAPPER = QStringLiteral(R"(<a href="%1">%1</a>)");

// KHANDAQ (MSG-17): a web address (http://, https://, www., pic.) is found by highlightWebAddresses, where
// docs/LINKS.md section 16 starts and ends it; these find the other schemes.
const QVector<QRegularExpression> URI_WORD_PATTERNS = {
    // Note: This does not match only strictly valid URLs, but we broaden search to any string following scheme to
    // allow UTF-8 "IRI"s instead of ASCII-only URLs
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*((ftp://)\S+))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*((file|smb)://([\S| ]*)))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*(tox:[a-zA-Z\d]{76}))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*(mailto:\S+@\S+\.\S+))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*(magnet:[?]((xt(.\d)?=urn:)|(mt=)|(kt=)|(tr=)|(dn=)|(xl=)|(xs=)|(as=)|(x.))[\S| ]+))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*(gemini://\S+))")),
    QRegularExpression(QStringLiteral(R"((?<=^|\s)\S*(ed2k://\|file\|\S+))")),
};


// clang-format on

struct MatchingUri {
    bool valid{false};
    int length{0};
};

// pairs of characters that are ignored when surrounding a URI
const QPair<QString, QString> URI_WRAPPING_CHARS[] = {
        {QString("("), QString(")")},
        {QString("["), QString("]")},
        {QString("&quot;"), QString("&quot;")},
        {QString("'"), QString("'")}
};

// characters which are ignored from the end of URI
const QChar URI_ENDING_CHARS[] = {
        QChar::fromLatin1('?'),
        QChar::fromLatin1('.'),
        QChar::fromLatin1('!'),
        QChar::fromLatin1(':'),
        QChar::fromLatin1(',')
};

/**
 * @brief Strips wrapping characters and ending punctuation from URI
 * @param QRegularExpressionMatch of a word containing a URI
 * @return MatchingUri containing info on the stripped URI
 */
MatchingUri stripSurroundingChars(const QStringRef wrappedUri, const int startOfBareUri)
{
    bool matchFound;
    int curValidationStartPos = 0;
    int curValidationEndPos = wrappedUri.length();
    do {
        matchFound = false;
        for (auto const& surroundChars : URI_WRAPPING_CHARS)
        {
            const int openingCharLength = surroundChars.first.length();
            const int closingCharLength = surroundChars.second.length();
            if (surroundChars.first == wrappedUri.mid(curValidationStartPos, openingCharLength) &&
                surroundChars.second == wrappedUri.mid(curValidationEndPos - closingCharLength, closingCharLength)) {
                curValidationStartPos += openingCharLength;
                curValidationEndPos -= closingCharLength;
                matchFound = true;
                break;
            }
        }
        for (QChar const endChar : URI_ENDING_CHARS) {
            const int charLength = 1;
            if (endChar == wrappedUri.at(curValidationEndPos - charLength)) {
                curValidationEndPos -= charLength;
                matchFound = true;
                break;
            }
        }
    } while (matchFound);
    MatchingUri strippedMatch;
    if (startOfBareUri != curValidationStartPos) {
        strippedMatch.valid = false;
    } else {
        strippedMatch.valid = true;
        strippedMatch.length = curValidationEndPos - startOfBareUri;
    }
    return strippedMatch;
}

/**
 * @brief Wrap substrings matching "patterns" with "wrapper" in "message"
 * @param message Where search for patterns
 * @param patterns Array of regex patterns to find strings to wrap
 * @param wrapper Surrounds the matched strings
 * @note done separately from URI since the link must have a scheme added to be valid
 * @return Copy of message with highlighted URLs
 */
QString highlight(const QString& message, const QVector<QRegularExpression>& patterns, const QString& wrapper)
{
    QString result = message;
    for (const QRegularExpression& exp : patterns) {
        const int startLength = result.length();
        int offset = 0;
        QRegularExpressionMatchIterator iter = exp.globalMatch(result);
        while (iter.hasNext()) {
            const QRegularExpressionMatch match = iter.next();
            const int uriWithWrapMatch{0};
            const int uriWithoutWrapMatch{1};
            MatchingUri matchUri = stripSurroundingChars(match.capturedRef(uriWithWrapMatch),
                   match.capturedStart(uriWithoutWrapMatch) - match.capturedStart(uriWithWrapMatch));
            if (!matchUri.valid) {
                continue;
            }
            const QString wrappedURL = wrapper.arg(match.captured(uriWithoutWrapMatch).left(matchUri.length));
            result.replace(match.capturedStart(uriWithoutWrapMatch) + offset, matchUri.length, wrappedURL);
            offset = result.length() - startLength;
        }
    }
    return result;
}

/**
 * @brief Checks HTML tags intersection while applying styles to the message text
 * @param str Checking string
 * @return True, if tag intersection detected
 */
bool isTagIntersection(const QString& str)
{
    const QRegularExpression TAG_PATTERN("(?<=<)/?[a-zA-Z0-9]+(?=>)");

    int openingTagCount = 0;
    int closingTagCount = 0;

    QRegularExpressionMatchIterator iter = TAG_PATTERN.globalMatch(str);
    while (iter.hasNext()) {
        iter.next().captured()[0] == '/' ? ++closingTagCount : ++openingTagCount;
    }
    return openingTagCount != closingTagCount;
}

/**
 * KHANDAQ (MSG-17): a character of the words in the HTML the bubble is made of, and where it stands there. An entity
 * of QString::toHtmlEscaped is the character it stands for; a tag (a picture of an emoji, a quote's span) is one
 * U+FFFC, which ends an address and starts none.
 */
struct WordsCharacter
{
    uint code;
    int begin;
    int end;
};

QVector<WordsCharacter> wordsCharacters(const QString& html)
{
    static const struct
    {
        QLatin1String name;
        uint code;
    } entities[] = {{QLatin1String("&amp;"), '&'},
                    {QLatin1String("&lt;"), '<'},
                    {QLatin1String("&gt;"), '>'},
                    {QLatin1String("&quot;"), '"'}};
    QVector<WordsCharacter> characters;
    characters.reserve(html.size());
    int at = 0;
    while (at < html.size()) {
        const QChar character = html.at(at);
        int end = at + 1;
        uint code = character.unicode();
        if (character == QLatin1Char('<')) {
            const int close = html.indexOf(QLatin1Char('>'), at);
            end = close < 0 ? html.size() : close + 1;
            code = 0xFFFC;
        } else if (character == QLatin1Char('&')) {
            for (const auto& entity : entities) {
                if (html.midRef(at, entity.name.size()) == entity.name) {
                    end = at + entity.name.size();
                    code = entity.code;
                    break;
                }
            }
        } else if (character.isHighSurrogate() && at + 1 < html.size() && html.at(at + 1).isLowSurrogate()) {
            end = at + 2;
            code = QChar::surrogateToUcs4(character, html.at(at + 1));
        }
        characters.append({code, at, end});
        at = end;
    }
    return characters;
}

/** The signs an address does not end in: at its end they are the sentence's (rule 3). */
bool isSentenceSign(uint code)
{
    return code < 0x80 ? QByteArrayLiteral(".,:;!?'*|").contains(static_cast<char>(code)) : code == 0x263A;
}

/** A letter, a mark, a digit or a connector (_): what glues a word to a scheme after it (rule 1). */
bool isGlued(uint code)
{
    switch (QChar::category(code)) {
    case QChar::Letter_Uppercase:
    case QChar::Letter_Lowercase:
    case QChar::Letter_Titlecase:
    case QChar::Letter_Modifier:
    case QChar::Letter_Other:
    case QChar::Mark_NonSpacing:
    case QChar::Mark_SpacingCombining:
    case QChar::Mark_Enclosing:
    case QChar::Number_DecimalDigit:
    case QChar::Number_Letter:
    case QChar::Number_Other:
    case QChar::Punctuation_Connector:
        return true;
    default:
        return false;
    }
}

/** What an address is made of besides letters, marks, digits and connectors (rule 2). */
bool isOfAddress(uint code)
{
    if (code < 0x80 && QByteArrayLiteral("-;/?:@&=+$|.!~*'()[]%#,").contains(static_cast<char>(code))) {
        return true;
    }
    return code == 0x263A || code == 0x200C || code == 0x200D || isGlued(code);
}

/**
 * What an address may follow (rule 1): anything but what glues a word to it, white space, a sign, a
 * quotation mark, a bracket, an emoji or its picture (a tag).
 */
bool mayPrecedeAddress(uint code)
{
    return !isGlued(code);
}

/** The length of the scheme at `at` ("https://", "http://", "www.", "pic."), 0 for none. */
int schemeAt(const QVector<WordsCharacter>& characters, int at)
{
    static const char* const schemes[] = {"https://", "http://", "www.", "pic."};
    for (const char* const scheme : schemes) {
        const int length = static_cast<int>(qstrlen(scheme));
        if (at + length > characters.size()) {
            continue;
        }
        int matched = 0;
        while (matched < length && characters.at(at + matched).code == static_cast<uint>(scheme[matched])) {
            ++matched;
        }
        if (matched == length) {
            return length;
        }
    }
    return 0;
}

/** The end of the address in [start, end) once the signs of the sentence and the brackets it did not open are off. */
int trimmedAddressEnd(const QVector<WordsCharacter>& characters, int start, int end)
{
    auto depth = [](uint code, uint open, uint close) { return code == open ? 1 : code == close ? -1 : 0; };
    int round = 0;
    int square = 0;
    for (int at = start; at < end; ++at) {
        round += depth(characters.at(at).code, '(', ')');
        square += depth(characters.at(at).code, '[', ']');
    }
    while (end > start) {
        const uint last = characters.at(end - 1).code;
        const bool unpaired = last == '(' || last == '[' || (last == ')' && round < 0) || (last == ']' && square < 0);
        if (!unpaired && !isSentenceSign(last)) {
            break;
        }
        round -= depth(last, '(', ')');
        square -= depth(last, '[', ']');
        --end;
    }
    return end;
}

/**
 * KHANDAQ (MSG-17): wraps each web address of the bubble's HTML in a link where docs/LINKS.md section 16 starts and
 * ends it (tools/links/url_end_vectors.json), as Android (WebAddress) and iOS find it: "https://example.com/page:"
 * links "https://example.com/page", "lookhttps://example.com" links nothing, "«https://example.com»" links
 * "https://example.com". The link opens the address, "http://" before "www." and "pic.".
 */
QString highlightWebAddresses(const QString& html)
{
    const int minimumRest = 2;
    const QVector<WordsCharacter> characters = wordsCharacters(html);
    QString result;
    int copied = 0;
    int at = 0;
    while (at < characters.size()) {
        int start = -1;
        int scheme = 0;
        for (int sign = at; sign < characters.size(); ++sign) {
            if (sign == 0 && (scheme = schemeAt(characters, 0)) > 0) {
                start = 0;
                break;
            }
            if (mayPrecedeAddress(characters.at(sign).code) && (scheme = schemeAt(characters, sign + 1)) > 0) {
                start = sign + 1;
                break;
            }
        }
        if (start < 0) {
            break;
        }
        int end = start;
        while (end < characters.size() && isOfAddress(characters.at(end).code)) {
            ++end;
        }
        end = trimmedAddressEnd(characters, start, end);
        if (end - (start + scheme) < minimumRest) {
            at = start + scheme;
            continue;
        }
        const int begin = characters.at(start).begin;
        const int stop = characters.at(end - 1).end;
        const QString address = html.mid(begin, stop - begin);
        // "www." and "pic." have no scheme of their own.
        const bool withoutScheme = characters.at(start).code != 'h';
        result += html.midRef(copied, begin - copied);
        result += QStringLiteral("<a href=\"") + (withoutScheme ? QStringLiteral("http://") : QString()) + address
                  + QStringLiteral("\">") + address + QStringLiteral("</a>");
        copied = stop;
        at = end;
    }
    result += html.midRef(copied);
    return result;
}
} // namespace

/**
 * @brief Highlights URLs within passed message string
 * @param message Where search for URLs
 * @return Copy of message with highlighted URLs
 */
QString TextFormatter::highlightURI(const QString& message)
{
    return highlight(highlightWebAddresses(message), URI_WORD_PATTERNS, HREF_WRAPPER);
}

/**
 * @brief Applies markdown to passed message string
 * @param message Formatting string
 * @param showFormattingSymbols True, if it is supposed to include formatting symbols into resulting
 * string
 * @return Copy of message with markdown applied
 */
QString TextFormatter::applyMarkdown(const QString& message, bool showFormattingSymbols)
{
    QString result = message;
    for (const QPair<QRegularExpression, QString>& pair : REGEX_TO_WRAPPER) {
        QRegularExpressionMatchIterator iter = pair.first.globalMatch(result);
        int offset = 0;
        while (iter.hasNext()) {
            const QRegularExpressionMatch match = iter.next();
            QString captured = match.captured(!showFormattingSymbols);
            if (isTagIntersection(captured)) {
                continue;
            }

            const int length = match.capturedLength();
            const QString wrappedText = pair.second.arg(captured);
            const int startPos = match.capturedStart() + offset;
            result.replace(startPos, length, wrappedText);
            offset += wrappedText.length() - length;
        }
    }
    return result;
}
