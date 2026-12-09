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

#include "airexchange.h"

#include "src/model/air/airphoto.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/links/links.h"
#include "src/widget/air/airtokens.h"

#include <QFile>
#include <QJsonValue>
#include <QStringList>
#include <QVector>

#include <algorithm>
#include <cmath>
#include <limits>
#include <memory>

namespace Air {
namespace Exchange {

namespace {

namespace Limits = AirTokens::Exchange;
namespace Backgrounds = AirTokens::Backgrounds;
namespace Scale = AirTokens::TypeScale;

const QLatin1String formatKey{"format"};
const QLatin1String versionKey{"version"};
const QLatin1String pictureKey{"picture"};
const QLatin1String modeKey{"mode"};
const QLatin1String themeKey{"theme"};
const QLatin1String blackKey{"black"};
const QLatin1String customKey{"custom"};
const QLatin1String backgroundKey{"background"};
const QLatin1String densityKey{"density"};
const QLatin1String typeKey{"type"};
const QLatin1String baseKey{"base"};
const QLatin1String lightKey{"light"};
const QLatin1String darkKey{"dark"};
const QLatin1String kindKey{"kind"};
const QLatin1String colourKey{"colour"};
const QLatin1String gradientKey{"gradient"};
const QLatin1String patternKey{"pattern"};
const QLatin1String intensityKey{"intensity"};
const QLatin1String scaleKey{"scale"};
const QLatin1String brightnessKey{"brightness"};
const QLatin1String photoKey{"photo"};
const QLatin1String dimKey{"dim"};
const QLatin1String blurKey{"blur"};
const QLatin1String samplesKey{"samples"};
const QLatin1String messageKey{"message"};
const QLatin1String interfaceKey{"interface"};
const QLatin1String weightKey{"weight"};
const QLatin1String spacingKey{"spacing"};
const QLatin1String familiesKey{"families"};
const QLatin1String latinKey{"latin"};
const QLatin1String arabicKey{"arabic"};

const char* const modes[] = {"system", "light", "dark"};
const char* const densities[] = {"regular", "compact"};
const char* const weights[] = {"regular", "heavier"};
const char* const spacings[] = {"compact", "normal", "relaxed"};
const char* const latinFaces[] = {"plex", "system"};
const char* const arabicFaces[] = {"plex", "naskh", "system"};
const char* const backgroundKinds[] = {"none", "solid", "gradient", "pattern", "photo"};
const char* const gradients[] = {"linear", "radial"};
/** The keys of the type settings a look carries; any other key of the stored `type` stays. */
const char* const typeKeys[] = {"message", "interface", "weight", "spacing", "families"};
/** The keys of a wallpaper entry this version knows (derive.KNOWN_ENTRY_KEYS). */
const char* const entryKeys[] = {"kind",       "colour", "gradient", "pattern", "intensity", "scale",
                                 "brightness", "photo",  "dim",      "blur",    "samples"};
/**
 * The order of the keys of a look in its compact JSON and its file, as the reference's dicts hold them: the file's
 * own keys, the portable keys, then those within them. Every object of a look has its keys in this order.
 */
const char* const keyOrder[] = {"format",     "version",   "mode",      "theme",        "black",
                                "custom",     "background", "density",  "type",         "base",
                                "accent",     "bubble-own", "bubble-other", "ground",   "light",
                                "dark",       "kind",      "colour",    "gradient",     "pattern",
                                "intensity",  "scale",     "brightness", "photo",       "dim",
                                "blur",       "samples",   "message",   "interface",    "weight",
                                "spacing",    "families",  "latin",     "arabic",       "picture"};
/** What a look reads as where it leaves a key out (exchange.DEFAULTS, TYPE_DEFAULTS). */
const char* const defaultMode = "system";
const char* const defaultTheme = "air";
const double defaultMessage = 1.0;
const char* const defaultWeight = "regular";
const char* const defaultSpacing = "normal";
const char* const defaultFace = "plex";
/** The slack of a range: a value exactly at an edge written as a double is in it. */
constexpr double rangeSlack = 1e-9;

template <size_t N>
bool oneOf(const QString& value, const char* const (&choices)[N])
{
    for (const char* const choice : choices) {
        if (value == QLatin1String(choice)) {
            return true;
        }
    }
    return false;
}

bool isTheme(const QString& value)
{
    return oneOf(value, AirTokens::themeIds);
}

/** "#" and six hexadecimal digits, either case (exchange.HEX). */
bool isHex(const QString& value)
{
    if (value.size() != 7 || value.at(0) != QLatin1Char('#')) {
        return false;
    }
    for (int index = 1; index < 7; ++index) {
        const ushort code = value.at(index).unicode();
        if (!((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || (code >= 'A' && code <= 'F'))) {
            return false;
        }
    }
    return true;
}

/** Python's round(value, 4) for the numbers of a look (Air::Wallpaper::rounded). */
double round4(double value)
{
    return Air::Wallpaper::rounded(value);
}

int rankOf(const QString& key)
{
    int rank = 0;
    for (const char* const known : keyOrder) {
        if (key == QLatin1String(known)) {
            return rank;
        }
        ++rank;
    }
    return rank;
}

/** The keys of an object in the order of a look; any other after them, in the order of their names. */
QStringList orderedKeys(const QJsonObject& object)
{
    QStringList keys = object.keys();
    std::stable_sort(keys.begin(), keys.end(),
                     [](const QString& a, const QString& b) { return rankOf(a) < rankOf(b); });
    return keys;
}

/** A string as Python's json.dumps writes it with ensure_ascii: ASCII, every other code unit escaped. */
QByteArray jsonString(const QString& text)
{
    QByteArray out;
    out.reserve(text.size() + 2);
    out.append('"');
    for (const QChar character : text) {
        const ushort code = character.unicode();
        switch (code) {
        case '"':
            out.append("\\\"");
            break;
        case '\\':
            out.append("\\\\");
            break;
        case '\n':
            out.append("\\n");
            break;
        case '\r':
            out.append("\\r");
            break;
        case '\t':
            out.append("\\t");
            break;
        case '\b':
            out.append("\\b");
            break;
        case '\f':
            out.append("\\f");
            break;
        default:
            if (code < 0x20 || code > 0x7e) {
                out.append(QStringLiteral("\\u%1").arg(code, 4, 16, QLatin1Char('0')).toLatin1());
            } else {
                out.append(static_cast<char>(code));
            }
        }
    }
    out.append('"');
    return out;
}

/** A value of a look written compactly, or with indent spaces a level when indent is above 0 (json.dumps). */
void writeJson(const QJsonValue& value, int indent, int level, QByteArray* out)
{
    const QByteArray newline = indent > 0 ? QByteArray("\n") : QByteArray();
    const QByteArray inner(indent * (level + 1), ' ');
    const QByteArray outer(indent * level, ' ');
    const QByteArray colon = indent > 0 ? QByteArray(": ") : QByteArray(":");
    switch (value.type()) {
    case QJsonValue::Object: {
        const QJsonObject object = value.toObject();
        if (object.isEmpty()) {
            out->append("{}");
            return;
        }
        out->append('{');
        bool first = true;
        for (const QString& key : orderedKeys(object)) {
            if (!first) {
                out->append(',');
            }
            first = false;
            out->append(newline + inner);
            out->append(jsonString(key));
            out->append(colon);
            writeJson(object.value(key), indent, level + 1, out);
        }
        out->append(newline + outer);
        out->append('}');
        return;
    }
    case QJsonValue::Array: {
        const QJsonArray array = value.toArray();
        if (array.isEmpty()) {
            out->append("[]");
            return;
        }
        out->append('[');
        bool first = true;
        for (const QJsonValue& item : array) {
            if (!first) {
                out->append(',');
            }
            first = false;
            out->append(newline + inner);
            writeJson(item, indent, level + 1, out);
        }
        out->append(newline + outer);
        out->append(']');
        return;
    }
    case QJsonValue::Bool:
        out->append(value.toBool() ? "true" : "false");
        return;
    case QJsonValue::Double:
        out->append(numberText(value.toDouble()).toLatin1());
        return;
    case QJsonValue::String:
        out->append(jsonString(value.toString()));
        return;
    case QJsonValue::Null:
    case QJsonValue::Undefined:
        out->append("null");
        return;
    }
}

// ---- the strict reader ----------------------------------------------------------------------------------------

/**
 * A value of untrusted JSON as Python's json.loads gives it: a whole number apart from a fraction (1 is not 1.0),
 * the members of an object in their order with the last of two equal keys winning.
 */
struct Node
{
    enum class Type
    {
        Null,
        Bool,
        Integer,
        Real,
        String,
        Array,
        Object
    };
    Type type = Type::Null;
    bool flag = false;
    double number = 0.0;
    QString text;
    /** The items of an array, the values of an object: indices of the reader's nodes. */
    QVector<int> children;
    /** The keys of an object, beside children. */
    QStringList keys;
};

/**
 * JSON read as CPython's json scanner reads it (strict): white space is space, TAB, LF and CR; numbers by
 * -?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][-+]?[0-9]+)?, a whole number without a fraction or an exponent; NaN, Infinity
 * and -Infinity refused (the reference's parse_constant); strings without a raw control character, escapes " \ /
 * b f n r t and \uXXXX (a high surrogate joined with a low one that follows, a lone one kept); nothing after the
 * value but white space. Nesting is bounded before this runs (the pre-scan); it is bounded here too.
 */
class Reader
{
public:
    explicit Reader(const QString& text_)
        : text{text_}
    {
    }

    /** The document's root, or -1 when the text is not JSON. */
    int parse()
    {
        skip();
        int root = -1;
        if (!value(&root, 0)) {
            return -1;
        }
        skip();
        return at == text.size() ? root : -1;
    }

    const Node& node(int index) const
    {
        return nodes.at(index);
    }

    /** The value of key in an object, the last of equal keys; -1 when it has none. */
    int member(int object, const QString& key) const
    {
        const Node& holder = nodes.at(object);
        for (int index = holder.keys.size() - 1; index >= 0; --index) {
            if (holder.keys.at(index) == key) {
                return holder.children.at(index);
            }
        }
        return -1;
    }

    /** A node as QJsonValue, for what a look keeps of it; a whole number as a double. */
    QJsonValue toJson(int index) const
    {
        const Node& one = nodes.at(index);
        switch (one.type) {
        case Node::Type::Null:
            return QJsonValue(QJsonValue::Null);
        case Node::Type::Bool:
            return QJsonValue(one.flag);
        case Node::Type::Integer:
        case Node::Type::Real:
            return QJsonValue(one.number);
        case Node::Type::String:
            return QJsonValue(one.text);
        case Node::Type::Array: {
            QJsonArray array;
            for (const int child : one.children) {
                array.append(toJson(child));
            }
            return array;
        }
        case Node::Type::Object: {
            QJsonObject object;
            for (int item = 0; item < one.keys.size(); ++item) {
                object.insert(one.keys.at(item), toJson(one.children.at(item)));
            }
            return object;
        }
        }
        return QJsonValue();
    }

private:
    static bool digit(QChar character)
    {
        return character.unicode() >= '0' && character.unicode() <= '9';
    }

    static int hexValue(QChar character)
    {
        const ushort code = character.unicode();
        if (code >= '0' && code <= '9') {
            return code - '0';
        }
        if (code >= 'a' && code <= 'f') {
            return code - 'a' + 10;
        }
        if (code >= 'A' && code <= 'F') {
            return code - 'A' + 10;
        }
        return -1;
    }

    void skip()
    {
        while (at < text.size()) {
            const ushort code = text.at(at).unicode();
            if (code != ' ' && code != '\t' && code != '\n' && code != '\r') {
                return;
            }
            ++at;
        }
    }

    bool literal(const char* word)
    {
        const QLatin1String expected(word);
        if (text.midRef(at, expected.size()) != expected) {
            return false;
        }
        at += expected.size();
        return true;
    }

    int add(Node::Type type)
    {
        Node made;
        made.type = type;
        nodes.append(made);
        return nodes.size() - 1;
    }

    bool value(int* out, int depth)
    {
        if (at >= text.size()) {
            return false;
        }
        const ushort code = text.at(at).unicode();
        if (code == '"') {
            ++at;
            QString words;
            if (!string(&words)) {
                return false;
            }
            *out = add(Node::Type::String);
            nodes[*out].text = words;
            return true;
        }
        if (code == '{' || code == '[') {
            // The pre-scan bounds this already; the reader holds the same bound for itself.
            if (depth >= Limits::depthMax) {
                return false;
            }
            ++at;
            return code == '{' ? object(out, depth + 1) : array(out, depth + 1);
        }
        if (code == 'n' && literal("null")) {
            *out = add(Node::Type::Null);
            return true;
        }
        if (code == 't' && literal("true")) {
            *out = add(Node::Type::Bool);
            nodes[*out].flag = true;
            return true;
        }
        if (code == 'f' && literal("false")) {
            *out = add(Node::Type::Bool);
            return true;
        }
        // NaN, Infinity and -Infinity are constants json.loads hands to parse_constant, which refuses them.
        if (code == 'N' || code == 'I' || (code == '-' && text.midRef(at, 2) == QLatin1String("-I"))) {
            return false;
        }
        return number(out);
    }

    bool number(int* out)
    {
        const int start = at;
        const int size = text.size();
        if (at < size && text.at(at) == QLatin1Char('-')) {
            ++at;
        }
        if (at >= size) {
            return false;
        }
        const int integerStart = at;
        if (text.at(at).unicode() >= '1' && text.at(at).unicode() <= '9') {
            ++at;
            while (at < size && digit(text.at(at))) {
                ++at;
            }
        } else if (text.at(at) == QLatin1Char('0')) {
            ++at;
        } else {
            return false;
        }
        const int integerEnd = at;
        bool real = false;
        int fractionStart = at;
        int fractionEnd = at;
        if (at + 1 < size && text.at(at) == QLatin1Char('.') && digit(text.at(at + 1))) {
            at += 2;
            fractionStart = at - 1;
            while (at < size && digit(text.at(at))) {
                ++at;
            }
            fractionEnd = at;
            real = true;
        }
        int exponent = 0;
        if (at < size && (text.at(at) == QLatin1Char('e') || text.at(at) == QLatin1Char('E'))) {
            const int exponentStart = at;
            ++at;
            bool negative = false;
            if (at < size && (text.at(at) == QLatin1Char('-') || text.at(at) == QLatin1Char('+'))) {
                negative = text.at(at) == QLatin1Char('-');
                ++at;
            }
            const int digitsStart = at;
            long long magnitude = 0;
            while (at < size && digit(text.at(at))) {
                // Saturated: only its sign and that it is large matter past this.
                magnitude = std::min(magnitude * 10 + (text.at(at).unicode() - '0'), 100000LL);
                ++at;
            }
            if (at == digitsStart) {
                // No digit: the exponent is not the number's; what follows it decides.
                at = exponentStart;
            } else {
                real = true;
                exponent = static_cast<int>(negative ? -magnitude : magnitude);
            }
        }
        const QString written = text.mid(start, at - start);
        bool ok = false;
        double parsed = written.toLatin1().toDouble(&ok);
        if (!ok || !std::isfinite(parsed)) {
            // Past the range of a double: Python's float() gives infinity above it and zero below it, and a whole
            // number of that many digits is above it too.
            const QString digits = text.mid(integerStart, integerEnd - integerStart)
                                   + text.mid(fractionStart, fractionEnd - fractionStart);
            int leading = 0;
            while (leading < digits.size() && digits.at(leading) == QLatin1Char('0')) {
                ++leading;
            }
            const bool negative = text.at(start) == QLatin1Char('-');
            if (leading == digits.size()) {
                parsed = negative ? -0.0 : 0.0;
            } else {
                const long long power =
                    static_cast<long long>(integerEnd - integerStart) - 1 - leading + exponent;
                const double magnitude = power > 0 ? std::numeric_limits<double>::infinity() : 0.0;
                parsed = negative ? -magnitude : magnitude;
            }
        }
        *out = add(real ? Node::Type::Real : Node::Type::Integer);
        nodes[*out].number = parsed;
        return true;
    }

    bool hex4(int from, int* code) const
    {
        if (from + 4 > text.size()) {
            return false;
        }
        int value = 0;
        for (int index = from; index < from + 4; ++index) {
            const int one = hexValue(text.at(index));
            if (one < 0) {
                return false;
            }
            value = value * 16 + one;
        }
        *code = value;
        return true;
    }

    /** A string from after its opening quote to after its closing one. */
    bool string(QString* out)
    {
        const int size = text.size();
        while (at < size) {
            const QChar character = text.at(at);
            const ushort code = character.unicode();
            if (code == '"') {
                ++at;
                return true;
            }
            if (code < 0x20) {
                return false;
            }
            if (code != '\\') {
                out->append(character);
                ++at;
                continue;
            }
            ++at;
            if (at >= size) {
                return false;
            }
            const ushort escape = text.at(at).unicode();
            ++at;
            switch (escape) {
            case '"':
                out->append(QLatin1Char('"'));
                continue;
            case '\\':
                out->append(QLatin1Char('\\'));
                continue;
            case '/':
                out->append(QLatin1Char('/'));
                continue;
            case 'b':
                out->append(QLatin1Char('\b'));
                continue;
            case 'f':
                out->append(QLatin1Char('\f'));
                continue;
            case 'n':
                out->append(QLatin1Char('\n'));
                continue;
            case 'r':
                out->append(QLatin1Char('\r'));
                continue;
            case 't':
                out->append(QLatin1Char('\t'));
                continue;
            case 'u':
                break;
            default:
                return false;
            }
            // Four hexadecimal digits, and something after them (CPython: "Invalid \uXXXX escape" otherwise).
            int unit = 0;
            if (at + 4 >= size || !hex4(at, &unit)) {
                return false;
            }
            at += 4;
            if (QChar::isHighSurrogate(static_cast<uint>(unit)) && at + 6 < size
                && text.at(at) == QLatin1Char('\\') && text.at(at + 1) == QLatin1Char('u')) {
                int low = 0;
                if (!hex4(at + 2, &low)) {
                    return false;
                }
                if (QChar::isLowSurrogate(static_cast<uint>(low))) {
                    out->append(QChar(static_cast<ushort>(unit)));
                    out->append(QChar(static_cast<ushort>(low)));
                    at += 6;
                    continue;
                }
            }
            // A lone surrogate is kept, as Python keeps it.
            out->append(QChar(static_cast<ushort>(unit)));
        }
        return false;
    }

    bool object(int* out, int depth)
    {
        const int made = add(Node::Type::Object);
        skip();
        if (at < text.size() && text.at(at) == QLatin1Char('}')) {
            ++at;
            *out = made;
            return true;
        }
        while (true) {
            if (at >= text.size() || text.at(at) != QLatin1Char('"')) {
                return false;
            }
            ++at;
            QString key;
            if (!string(&key)) {
                return false;
            }
            skip();
            if (at >= text.size() || text.at(at) != QLatin1Char(':')) {
                return false;
            }
            ++at;
            skip();
            int child = -1;
            if (!value(&child, depth)) {
                return false;
            }
            nodes[made].keys.append(key);
            nodes[made].children.append(child);
            skip();
            if (at < text.size() && text.at(at) == QLatin1Char('}')) {
                ++at;
                *out = made;
                return true;
            }
            if (at >= text.size() || text.at(at) != QLatin1Char(',')) {
                return false;
            }
            ++at;
            skip();
        }
    }

    bool array(int* out, int depth)
    {
        const int made = add(Node::Type::Array);
        skip();
        if (at < text.size() && text.at(at) == QLatin1Char(']')) {
            ++at;
            *out = made;
            return true;
        }
        while (true) {
            int child = -1;
            if (!value(&child, depth)) {
                return false;
            }
            nodes[made].children.append(child);
            skip();
            if (at < text.size() && text.at(at) == QLatin1Char(']')) {
                ++at;
                *out = made;
                return true;
            }
            if (at >= text.size() || text.at(at) != QLatin1Char(',')) {
                return false;
            }
            ++at;
            skip();
        }
    }

    const QString& text;
    int at = 0;
    QVector<Node> nodes;
};

/** Why a file or a link is not imported, the first check that fails deciding. */
struct Refusal
{
    QString code;
    QString detail;
};

bool refuse(Refusal* refusal, const char* code, const QString& detail = QString())
{
    refusal->code = QLatin1String(code);
    refusal->detail = detail;
    return false;
}

/** The deepest nesting of [ and { outside strings, over the bytes before any parser runs (exchange._depth). */
int depthOf(const QByteArray& data)
{
    int depth = 0;
    int deepest = 0;
    bool inString = false;
    bool escaped = false;
    for (const char byte : data) {
        if (inString) {
            if (escaped) {
                escaped = false;
            } else if (byte == '\\') {
                escaped = true;
            } else if (byte == '"') {
                inString = false;
            }
        } else if (byte == '"') {
            inString = true;
        } else if (byte == '[' || byte == '{') {
            ++depth;
            deepest = std::max(deepest, depth);
        } else if (byte == ']' || byte == '}') {
            --depth;
        }
    }
    return deepest;
}

/** The look's own reading of what a file or a link gives (exchange.look_in and the helpers before it). */
class LookReader
{
public:
    explicit LookReader(const Reader& reader_)
        : reader{reader_}
    {
    }

    /** The value of key in object as given, or -1: absent. */
    int get(int object, QLatin1String key) const
    {
        return object < 0 ? -1 : reader.member(object, QString(key));
    }

    bool isObject(int index) const
    {
        return index >= 0 && reader.node(index).type == Node::Type::Object;
    }

    bool isNull(int index) const
    {
        return index >= 0 && reader.node(index).type == Node::Type::Null;
    }

    /**
     * An enumerated value (exchange._name): not a string is damaged; a string this version does not know was written
     * by a newer one. index -1 reads fallback.
     */
    template <size_t N>
    bool name(int index, const char* fallback, const char* const (&choices)[N], const QString& what,
              QString* out, Refusal* refusal) const
    {
        QString value;
        if (index < 0) {
            value = QLatin1String(fallback);
        } else if (reader.node(index).type != Node::Type::String) {
            return refuse(refusal, damaged, what);
        } else {
            value = reader.node(index).text;
        }
        if (!oneOf(value, choices)) {
            return refuse(refusal, newer, what);
        }
        *out = value;
        return true;
    }

    bool theme(int index, const char* fallback, bool orCustom, const QString& what, QString* out,
               Refusal* refusal) const
    {
        QString value;
        if (index < 0) {
            value = QLatin1String(fallback);
        } else if (reader.node(index).type != Node::Type::String) {
            return refuse(refusal, damaged, what);
        } else {
            value = reader.node(index).text;
        }
        if (!isTheme(value) && !(orCustom && value == customKey)) {
            return refuse(refusal, newer, what);
        }
        *out = value;
        return true;
    }

    /** A number (exchange._number): not a boolean, finite, in its range, rounded to four decimals. */
    bool number(int index, double fallback, double low, double high, const QString& what, double* out,
                Refusal* refusal) const
    {
        double value = fallback;
        if (index >= 0) {
            const Node& node = reader.node(index);
            if (node.type != Node::Type::Integer && node.type != Node::Type::Real) {
                return refuse(refusal, damaged, what);
            }
            value = node.number;
        }
        if (!std::isfinite(value) || !(low - rangeSlack <= value && value <= high + rangeSlack)) {
            return refuse(refusal, damaged, what);
        }
        *out = round4(value);
        return true;
    }

    /** A colour (exchange._colour): #rrggbb in either case, kept in lower case. */
    bool colour(int index, const QString& what, QString* out, Refusal* refusal) const
    {
        if (index < 0 || reader.node(index).type != Node::Type::String || !isHex(reader.node(index).text)) {
            return refuse(refusal, damaged, what);
        }
        *out = reader.node(index).text.toLower();
        return true;
    }

    /** The seeds of a side, or of both (exchange._custom_in.seeds). */
    bool seeds(int index, const QString& what, QJsonObject* out, Refusal* refusal) const
    {
        // An absent side reads as {}.
        if (index < 0) {
            return true;
        }
        if (!isObject(index)) {
            return refuse(refusal, damaged, what);
        }
        for (const char* const seed : AirTokens::Derive::seedNames) {
            const int value = get(index, QLatin1String(seed));
            if (value < 0 || isNull(value)) {
                continue;
            }
            QString colourText;
            if (!colour(value, what + QLatin1Char('.') + QLatin1String(seed), &colourText, refusal)) {
                return false;
            }
            out->insert(QLatin1String(seed), colourText);
        }
        return true;
    }

    /** A person's colours (exchange._custom_in): null for none. */
    bool custom(int index, QJsonValue* out, Refusal* refusal) const
    {
        *out = QJsonValue(QJsonValue::Null);
        if (index < 0 || isNull(index)) {
            return true;
        }
        if (!isObject(index)) {
            return refuse(refusal, damaged, QStringLiteral("custom"));
        }
        QString base;
        if (!theme(get(index, baseKey), "air", false, QStringLiteral("custom.base"), &base, refusal)) {
            return false;
        }
        QJsonObject result;
        result.insert(baseKey, base);
        if (get(index, lightKey) >= 0 || get(index, darkKey) >= 0) {
            QJsonObject light;
            QJsonObject dark;
            if (!seeds(get(index, lightKey), QStringLiteral("custom.light"), &light, refusal)
                || !seeds(get(index, darkKey), QStringLiteral("custom.dark"), &dark, refusal)) {
                return false;
            }
            if (light.isEmpty() && dark.isEmpty()) {
                return true;
            }
            if (!light.isEmpty()) {
                result.insert(lightKey, light);
            }
            if (!dark.isEmpty()) {
                result.insert(darkKey, dark);
            }
            *out = result;
            return true;
        }
        QJsonObject both;
        if (!seeds(index, QStringLiteral("custom"), &both, refusal)) {
            return false;
        }
        if (both.isEmpty()) {
            return true;
        }
        for (auto seed = both.constBegin(); seed != both.constEnd(); ++seed) {
            result.insert(seed.key(), seed.value());
        }
        *out = result;
        return true;
    }

    /** The wallpaper of every chat (exchange._background_in). */
    bool background(int index, bool hasPicture, QJsonObject* out, Refusal* refusal) const
    {
        if (index < 0) {
            out->insert(kindKey, QStringLiteral("none"));
            return true;
        }
        if (!isObject(index)) {
            return refuse(refusal, damaged, QStringLiteral("background"));
        }
        QString kind;
        if (!name(get(index, kindKey), nullptr, backgroundKinds, QStringLiteral("background.kind"), &kind,
                  refusal)) {
            return false;
        }
        out->insert(kindKey, kind);
        if (kind == QLatin1String("none")) {
            return true;
        }
        double brightness = 0.0;
        if (!number(get(index, brightnessKey), 0.0, Backgrounds::brightnessMin, Backgrounds::brightnessMax,
                    QStringLiteral("background.brightness"), &brightness, refusal)) {
            return false;
        }
        if (kind == QLatin1String("gradient")) {
            QString gradient;
            if (!name(get(index, gradientKey), "linear", gradients, QStringLiteral("background.gradient"),
                      &gradient, refusal)) {
                return false;
            }
            out->insert(gradientKey, gradient);
            out->insert(brightnessKey, brightness);
            return true;
        }
        if (kind == QLatin1String("pattern")) {
            QString pattern;
            if (!name(get(index, patternKey), nullptr, Backgrounds::patternIds,
                      QStringLiteral("background.pattern"), &pattern, refusal)) {
                return false;
            }
            Air::Wallpaper::Pattern which = Air::Wallpaper::Pattern::Khatam;
            Air::Wallpaper::patternOf(pattern, &which);
            double intensity = 0.0;
            double scale = 0.0;
            if (!number(get(index, intensityKey), Air::Wallpaper::defaultIntensityOf(which),
                        Backgrounds::intensityMin, Backgrounds::intensityMax,
                        QStringLiteral("background.intensity"), &intensity, refusal)
                || !number(get(index, scaleKey), Backgrounds::defaultScale, Backgrounds::scaleMin,
                           Backgrounds::scaleMax, QStringLiteral("background.scale"), &scale, refusal)) {
                return false;
            }
            out->insert(patternKey, pattern);
            out->insert(intensityKey, intensity);
            out->insert(scaleKey, scale);
            out->insert(brightnessKey, brightness);
            return true;
        }
        if (kind == QLatin1String("solid")) {
            const int colour = get(index, colourKey);
            QJsonObject sides;
            if (isObject(colour)) {
                for (const QLatin1String side : {lightKey, darkKey}) {
                    QString one;
                    if (!this->colour(get(colour, side), QStringLiteral("background.colour.") + side, &one,
                                      refusal)) {
                        return false;
                    }
                    sides.insert(side, one);
                }
            } else {
                QString one;
                if (!this->colour(colour, QStringLiteral("background.colour"), &one, refusal)) {
                    return false;
                }
                sides.insert(lightKey, one);
                sides.insert(darkKey, one);
            }
            out->insert(colourKey, sides);
            out->insert(brightnessKey, brightness);
            return true;
        }
        // A photo: its settings travel only with its picture; without one the receiver keeps its own wallpaper.
        if (!hasPicture) {
            return true;
        }
        const int dim = get(index, dimKey);
        const int blurAt = get(index, blurKey);
        double blur = Backgrounds::defaultBlur;
        if (blurAt >= 0) {
            const Node& node = reader.node(blurAt);
            // A whole number, or a fraction that is one (6.0); a boolean is neither.
            const bool whole =
                node.type == Node::Type::Integer
                || (node.type == Node::Type::Real && std::isfinite(node.number) && std::floor(node.number) == node.number);
            if (!whole) {
                return refuse(refusal, damaged, QStringLiteral("background.blur"));
            }
            blur = node.number;
        }
        QJsonObject dims;
        for (const QLatin1String side : {lightKey, darkKey}) {
            const double fallback = side == lightKey ? Backgrounds::defaultDimLight : Backgrounds::defaultDimDark;
            // A number holds for both sides; an object gives each its own, a side it lacks its default.
            const int value = isObject(dim) ? get(dim, side) : dim;
            double one = 0.0;
            if (!number(value, fallback, Backgrounds::dimMin, Backgrounds::dimMax,
                        QStringLiteral("background.dim.") + side, &one, refusal)) {
                return false;
            }
            dims.insert(side, one);
        }
        if (!std::isfinite(blur) || !(Backgrounds::blurMin - rangeSlack <= blur && blur <= Backgrounds::blurMax + rangeSlack)) {
            return refuse(refusal, damaged, QStringLiteral("background.blur"));
        }
        out->insert(dimKey, dims);
        out->insert(blurKey, static_cast<int>(round4(blur)));
        return true;
    }

    /** The text settings (exchange._type_in). */
    bool type(int index, QJsonObject* out, Refusal* refusal) const
    {
        if (index >= 0 && !isObject(index)) {
            return refuse(refusal, damaged, QStringLiteral("type"));
        }
        double message = 0.0;
        if (!number(get(index, messageKey), defaultMessage, Scale::messageMin, Scale::messageMax,
                    QStringLiteral("type.message"), &message, refusal)) {
            return false;
        }
        out->insert(messageKey, message);
        const int interfaceAt = get(index, interfaceKey);
        if (interfaceAt >= 0) {
            double interfaceSize = 0.0;
            if (!number(interfaceAt, 1.0, Scale::interfaceMin, Scale::interfaceMax, QStringLiteral("type.interface"),
                        &interfaceSize, refusal)) {
                return false;
            }
            out->insert(interfaceKey, interfaceSize);
        }
        QString weight;
        QString spacing;
        if (!name(get(index, weightKey), defaultWeight, weights, QStringLiteral("type.weight"), &weight, refusal)
            || !name(get(index, spacingKey), defaultSpacing, spacings, QStringLiteral("type.spacing"), &spacing,
                     refusal)) {
            return false;
        }
        out->insert(weightKey, weight);
        out->insert(spacingKey, spacing);
        const int familiesAt = get(index, familiesKey);
        if (familiesAt >= 0 && !isObject(familiesAt)) {
            return refuse(refusal, damaged, QStringLiteral("type.families"));
        }
        QString latin;
        QString arabic;
        if (!name(get(familiesAt, latinKey), defaultFace, latinFaces, QStringLiteral("type.families.latin"), &latin,
                  refusal)
            || !name(get(familiesAt, arabicKey), defaultFace, arabicFaces, QStringLiteral("type.families.arabic"),
                     &arabic, refusal)) {
            return false;
        }
        QJsonObject families;
        families.insert(latinKey, latin);
        families.insert(arabicKey, arabic);
        out->insert(familiesKey, families);
        return true;
    }

    /** The look of what a file or a link gives (exchange.look_in). */
    bool look(int root, bool hasPicture, Look* out, Refusal* refusal) const
    {
        if (!isObject(root)) {
            return refuse(refusal, notAppearance);
        }
        QString mode;
        QString themeName;
        if (!name(get(root, modeKey), defaultMode, modes, QStringLiteral("mode"), &mode, refusal)
            || !theme(get(root, themeKey), defaultTheme, true, QStringLiteral("theme"), &themeName, refusal)) {
            return false;
        }
        out->insert(modeKey, mode);
        out->insert(themeKey, themeName);
        const int blackAt = get(root, blackKey);
        if (blackAt >= 0 && reader.node(blackAt).type != Node::Type::Bool) {
            return refuse(refusal, damaged, QStringLiteral("black"));
        }
        out->insert(blackKey, blackAt >= 0 && reader.node(blackAt).flag);
        QJsonValue colours;
        if (!custom(get(root, customKey), &colours, refusal)) {
            return false;
        }
        out->insert(customKey, colours);
        if (themeName == customKey && colours.isNull()) {
            return refuse(refusal, damaged, QStringLiteral("custom"));
        }
        QJsonObject wallpaper;
        if (!background(get(root, backgroundKey), hasPicture, &wallpaper, refusal)) {
            return false;
        }
        out->insert(backgroundKey, wallpaper);
        const int densityAt = get(root, densityKey);
        if (densityAt >= 0) {
            QString density;
            if (!name(densityAt, nullptr, densities, QStringLiteral("density"), &density, refusal)) {
                return false;
            }
            out->insert(densityKey, density);
        }
        QJsonObject text;
        if (!type(get(root, typeKey), &text, refusal)) {
            return false;
        }
        out->insert(typeKey, text);
        return true;
    }

private:
    const Reader& reader;
};

/** Strict UTF-8 without a byte order mark, then JSON (exchange._parse_json); the nesting first. */
bool parseJson(const QByteArray& data, Reader** reader, QString* decoded, int* root, Refusal* refusal)
{
    if (depthOf(data) > Limits::depthMax) {
        return refuse(refusal, damaged, QStringLiteral("depth"));
    }
    if (!Links::isStrictUtf8(data)) {
        return refuse(refusal, damaged, QStringLiteral("utf8"));
    }
    // On the bytes: QString::fromUtf8 drops a byte order mark at the start, which json.loads refuses.
    if (data.startsWith("\xEF\xBB\xBF")) {
        return refuse(refusal, damaged, QStringLiteral("bom"));
    }
    *decoded = QString::fromUtf8(data);
    *reader = new Reader(*decoded);
    *root = (*reader)->parse();
    if (*root < 0) {
        return refuse(refusal, damaged, QStringLiteral("json"));
    }
    return true;
}

/** The picture of a file (exchange._picture): canonical padded standard base64 of a JPEG within the photo's limit. */
bool pictureOf(const Reader& reader, int index, QByteArray* out, Refusal* refusal)
{
    if (reader.node(index).type != Node::Type::String) {
        return refuse(refusal, photo, QStringLiteral("base64"));
    }
    const QString text = reader.node(index).text;
    if (text.size() % 4 != 0) {
        return refuse(refusal, photo, QStringLiteral("base64"));
    }
    // [A-Za-z0-9+/]*={0,2}
    int padding = 0;
    for (const QChar character : text) {
        const ushort code = character.unicode();
        const bool alphabet = (code >= 'A' && code <= 'Z') || (code >= 'a' && code <= 'z')
                              || (code >= '0' && code <= '9') || code == '+' || code == '/';
        if (code == '=') {
            ++padding;
        } else if (!alphabet || padding > 0) {
            return refuse(refusal, photo, QStringLiteral("base64"));
        }
    }
    if (padding > 2) {
        return refuse(refusal, photo, QStringLiteral("base64"));
    }
    const QByteArray ascii = text.toLatin1();
    const QByteArray data = QByteArray::fromBase64(ascii);
    if (data.toBase64() != ascii) {
        return refuse(refusal, photo, QStringLiteral("base64"));
    }
    if (data.size() > Backgrounds::photoMostBytes) {
        return refuse(refusal, photo, QStringLiteral("bytes"));
    }
    const QSize size = jpegSize(data);
    if (!size.isValid()) {
        return refuse(refusal, photo, QStringLiteral("jpeg"));
    }
    // Every client decodes a JPEG at a smaller size: none is refused for its size alone.
    if (Air::Photo::tooLarge(size, true)) {
        return refuse(refusal, photo, QStringLiteral("pixels"));
    }
    *out = data;
    return true;
}

Read refused(const Refusal& refusal)
{
    Read out;
    out.code = refusal.code;
    out.detail = refusal.detail;
    return out;
}

QString trimmedAscii(const QString& text)
{
    // docs/LINKS.md §4, step 1: space, TAB, LF, VT, FF, CR at both ends.
    const auto space = [](QChar character) {
        const ushort code = character.unicode();
        return code == ' ' || (code >= 0x09 && code <= 0x0d);
    };
    int start = 0;
    int end = text.size();
    while (start < end && space(text.at(start))) {
        ++start;
    }
    while (end > start && space(text.at(end - 1))) {
        --end;
    }
    return text.mid(start, end - start);
}

int firstOf(const QString& text, const char* characters)
{
    for (int index = 0; index < text.size(); ++index) {
        for (const char* one = characters; *one; ++one) {
            if (text.at(index) == QLatin1Char(*one)) {
                return index;
            }
        }
    }
    return text.size();
}

/**
 * The kind letter and the body of a link docs/LINKS.md §4 took apart up to its check, web or scheme form
 * (exchange._kind_and_body).
 */
void kindAndBody(const QString& text, QString* kind, QString* body)
{
    const QString trimmed = trimmedAscii(text);
    const int colon = trimmed.indexOf(QLatin1Char(':'));
    const QString scheme = trimmed.left(colon);
    const QString rest = trimmed.mid(colon + 1).mid(2);
    const int end = firstOf(rest, "/?#");
    if (scheme.toLower() == QLatin1String("https")) {
        const QString pathAndMore = rest.mid(end);
        *kind = pathAndMore.mid(1, 1);
        *body = pathAndMore.mid(pathAndMore.indexOf(QLatin1Char('#')) + 1);
        return;
    }
    *kind = rest.left(end).toLower();
    *body = rest.mid(end + 1);
}

/** A look's photo wallpaper written over the stored entry: the fields of the kind, the unknown keys kept. */
QJsonObject writeEntry(const QJsonValue& stored, const QJsonObject& chosen)
{
    QJsonObject out = stored.toObject();
    for (const char* const key : entryKeys) {
        out.remove(QLatin1String(key));
    }
    for (auto field = chosen.constBegin(); field != chosen.constEnd(); ++field) {
        out.insert(field.key(), field.value());
    }
    return out;
}

// ---- the look a device exports ----------------------------------------------------------------------------------

/** The seeds of a side as they travel: #rrggbb only, in lower case (exchange._seeds). */
QJsonObject seedsOut(const QJsonValue& raw)
{
    QJsonObject out;
    if (!raw.isObject()) {
        return out;
    }
    const QJsonObject object = raw.toObject();
    for (const char* const seed : AirTokens::Derive::seedNames) {
        const QJsonValue value = object.value(QLatin1String(seed));
        if (value.isString() && isHex(value.toString())) {
            out.insert(QLatin1String(seed), value.toString().toLower());
        }
    }
    return out;
}

/** A person's colours as they travel (exchange._custom_out): one set at the top when both sides hold the same. */
QJsonValue customOut(const QJsonValue& raw)
{
    if (!raw.isObject()) {
        return QJsonValue(QJsonValue::Null);
    }
    const QJsonObject object = raw.toObject();
    const QJsonValue storedBase = object.value(baseKey);
    const QString base = storedBase.isString() && isTheme(storedBase.toString()) ? storedBase.toString()
                                                                               : QStringLiteral("air");
    QJsonObject light;
    QJsonObject dark;
    if (object.value(lightKey).isObject() || object.value(darkKey).isObject()) {
        light = seedsOut(object.value(lightKey));
        dark = seedsOut(object.value(darkKey));
    } else {
        light = seedsOut(object);
        dark = light;
    }
    if (light.isEmpty() && dark.isEmpty()) {
        return QJsonValue(QJsonValue::Null);
    }
    QJsonObject out;
    out.insert(baseKey, base);
    if (light == dark) {
        for (auto seed = light.constBegin(); seed != light.constEnd(); ++seed) {
            out.insert(seed.key(), seed.value());
        }
        return out;
    }
    if (!light.isEmpty()) {
        out.insert(lightKey, light);
    }
    if (!dark.isEmpty()) {
        out.insert(darkKey, dark);
    }
    return out;
}

/** A size of the document on its kind's steps (exchange._step): the default for anything but a finite number. */
double stepOf(const QJsonValue& value, double low, double high, double step, double fallback)
{
    if (!value.isDouble() || !std::isfinite(value.toDouble())) {
        return fallback;
    }
    const double clamped = std::max(low, std::min(value.toDouble(), high));
    return round4(std::nearbyint(clamped / step) * step);
}

QString storedName(const QJsonValue& value, const char* fallback, bool known)
{
    return known ? value.toString() : QString(QLatin1String(fallback));
}

/** The text settings as they travel (exchange._type_out). */
QJsonObject typeOut(const QJsonValue& raw)
{
    const QJsonObject stored = raw.toObject();
    QJsonObject out;
    out.insert(messageKey, stepOf(stored.value(messageKey), Scale::messageMin, Scale::messageMax, Scale::messageStep,
                                  defaultMessage));
    if (stored.value(interfaceKey).isDouble()) {
        out.insert(interfaceKey, stepOf(stored.value(interfaceKey), Scale::interfaceMin, Scale::interfaceMax,
                                        Scale::interfaceStep, 1.0));
    }
    const QJsonValue weight = stored.value(weightKey);
    out.insert(weightKey, storedName(weight, defaultWeight, weight.isString() && oneOf(weight.toString(), weights)));
    const QJsonValue spacing = stored.value(spacingKey);
    out.insert(spacingKey,
               storedName(spacing, defaultSpacing, spacing.isString() && oneOf(spacing.toString(), spacings)));
    const QJsonObject families = stored.value(familiesKey).toObject();
    QJsonObject faces;
    const QJsonValue latin = families.value(latinKey);
    const QJsonValue arabic = families.value(arabicKey);
    faces.insert(latinKey, storedName(latin, defaultFace, latin.isString() && oneOf(latin.toString(), latinFaces)));
    faces.insert(arabicKey,
                 storedName(arabic, defaultFace, arabic.isString() && oneOf(arabic.toString(), arabicFaces)));
    out.insert(familiesKey, faces);
    return out;
}

/** The look as a link carries it (exchange._compact_look). */
QJsonObject compactLook(const Look& look)
{
    QJsonObject out;
    if (look.value(modeKey) != QJsonValue(QLatin1String(defaultMode))) {
        out.insert(modeKey, look.value(modeKey));
    }
    if (look.value(themeKey) != QJsonValue(QLatin1String(defaultTheme))) {
        out.insert(themeKey, look.value(themeKey));
    }
    if (look.value(blackKey) != QJsonValue(false)) {
        out.insert(blackKey, look.value(blackKey));
    }
    if (!look.value(customKey).isNull()) {
        out.insert(customKey, look.value(customKey));
    }
    QJsonObject background = look.contains(backgroundKey) ? look.value(backgroundKey).toObject() : QJsonObject();
    if (background.isEmpty()) {
        background.insert(kindKey, QStringLiteral("none"));
    }
    if (background.value(kindKey) == QJsonValue(photoKey)) {
        background = QJsonObject{{kindKey, QString(photoKey)}};
    }
    if (background != QJsonObject{{kindKey, QStringLiteral("none")}}) {
        out.insert(backgroundKey, background);
    }
    if (look.contains(densityKey)) {
        out.insert(densityKey, look.value(densityKey));
    }
    const QJsonObject type = look.value(typeKey).toObject();
    QJsonObject defaults;
    defaults.insert(messageKey, defaultMessage);
    defaults.insert(weightKey, QLatin1String(defaultWeight));
    defaults.insert(spacingKey, QLatin1String(defaultSpacing));
    defaults.insert(familiesKey, QJsonObject{{latinKey, QLatin1String(defaultFace)}, {arabicKey, QLatin1String(defaultFace)}});
    QJsonObject kept;
    for (auto item = type.constBegin(); item != type.constEnd(); ++item) {
        if (item.key() == interfaceKey || item.value() != defaults.value(item.key())) {
            kept.insert(item.key(), item.value());
        }
    }
    if (!kept.isEmpty()) {
        out.insert(typeKey, kept);
    }
    return out;
}

} // namespace

QString numberText(double value)
{
    QString text = QString::number(value, 'f', 4);
    while (text.endsWith(QLatin1Char('0'))) {
        text.chop(1);
    }
    if (text.endsWith(QLatin1Char('.'))) {
        text.chop(1);
    }
    return text == QLatin1String("-0") || text.isEmpty() ? QStringLiteral("0") : text;
}

QByteArray compactJson(const QJsonValue& value)
{
    QByteArray out;
    writeJson(value, 0, 0, &out);
    return out;
}

Look lookOf(const QJsonObject& document, bool includePhoto)
{
    Look out;
    const QJsonValue mode = document.value(modeKey);
    out.insert(modeKey, mode.isString() && oneOf(mode.toString(), modes) ? mode.toString()
                                                                         : QString(QLatin1String(defaultMode)));
    const QJsonValue theme = document.value(themeKey);
    const bool knownTheme = theme.isString() && (isTheme(theme.toString()) || theme.toString() == customKey);
    out.insert(themeKey, knownTheme ? theme.toString() : QString(QLatin1String(defaultTheme)));
    out.insert(blackKey, document.value(blackKey) == QJsonValue(true));
    out.insert(customKey, customOut(document.value(customKey)));
    if (out.value(themeKey) == QJsonValue(customKey) && out.value(customKey).isNull()) {
        out.insert(themeKey, QLatin1String(defaultTheme));
    }
    const Air::Wallpaper::Entry entry = Air::Wallpaper::read(document.value(backgroundKey));
    QJsonObject background = Air::Wallpaper::toJson(entry);
    if (entry.kind == Air::Wallpaper::Kind::Photo) {
        QJsonObject photoOut{{kindKey, QString(photoKey)}};
        if (includePhoto) {
            photoOut.insert(dimKey, background.value(dimKey));
            photoOut.insert(blurKey, background.value(blurKey));
        }
        background = photoOut;
    }
    out.insert(backgroundKey, background);
    const QJsonValue density = document.value(densityKey);
    if (density.isString() && oneOf(density.toString(), densities)) {
        out.insert(densityKey, density);
    }
    out.insert(typeKey, typeOut(document.value(typeKey)));
    return out;
}

QByteArray fileBytes(const Look& look, const QByteArray& picture)
{
    QJsonObject file = look;
    file.insert(formatKey, QLatin1String(format));
    file.insert(versionKey, version);
    if (!picture.isNull()) {
        file.insert(pictureKey, QString::fromLatin1(picture.toBase64()));
    }
    QByteArray out;
    writeJson(file, 2, 0, &out);
    out.append('\n');
    return out;
}

QString linkOf(const Look& look)
{
    const QByteArray payload = compactJson(compactLook(look))
                                   .toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals);
    const QString before = QString::number(linkVersion) + QLatin1Char('.') + QString::fromLatin1(payload);
    return QStringLiteral("https://") + QLatin1String(Links::host) + QLatin1Char('/') + QLatin1String(linkKind)
           + QLatin1Char('#') + before + QLatin1Char('.') + Links::linkCheck(QLatin1String(linkKind), before);
}

bool qrOffered(const QString& link)
{
    return link.size() <= Limits::linkQrMaxChars;
}

QString fileName(const QDate& date)
{
    return QStringLiteral("appearance-") + date.toString(QStringLiteral("yyyy-MM-dd")) + QLatin1Char('.')
           + QLatin1String(fileSuffix);
}

Read readFile(const QByteArray& data)
{
    Refusal refusal;
    if (data.size() > Limits::fileMaxBytes) {
        refuse(&refusal, tooLarge);
        return refused(refusal);
    }
    Reader* parsed = nullptr;
    QString decoded;
    int root = -1;
    const bool readable = parseJson(data, &parsed, &decoded, &root, &refusal);
    const std::unique_ptr<Reader> reader(parsed);
    if (!readable) {
        return refused(refusal);
    }
    const LookReader looks(*reader);
    const int formatAt = looks.get(root, formatKey);
    if (!looks.isObject(root) || formatAt < 0 || reader->node(formatAt).type != Node::Type::String
        || reader->node(formatAt).text != QLatin1String(format)) {
        refuse(&refusal, notAppearance);
        return refused(refusal);
    }
    const int versionAt = looks.get(root, versionKey);
    if (versionAt < 0 || reader->node(versionAt).type != Node::Type::Integer || reader->node(versionAt).number < 1) {
        refuse(&refusal, damaged, QStringLiteral("version"));
        return refused(refusal);
    }
    if (reader->node(versionAt).number > version) {
        refuse(&refusal, newer, QStringLiteral("version"));
        return refused(refusal);
    }
    QByteArray picture;
    const int pictureAt = looks.get(root, pictureKey);
    if (pictureAt >= 0 && !pictureOf(*reader, pictureAt, &picture, &refusal)) {
        return refused(refusal);
    }
    Read out;
    if (!looks.look(root, pictureAt >= 0, &out.look, &refusal)) {
        return refused(refusal);
    }
    // A picture beside a wallpaper that is not a photo is passed over.
    if (pictureAt >= 0 && photoTravelled(out.look)) {
        out.picture = picture;
    }
    out.ok = true;
    return out;
}

Read readFile(const QString& path)
{
    Refusal refusal;
    QFile file(path);
    if (file.size() > Limits::fileMaxBytes) {
        refuse(&refusal, tooLarge);
        return refused(refusal);
    }
    if (!file.open(QIODevice::ReadOnly)) {
        refuse(&refusal, damaged, QStringLiteral("open"));
        return refused(refusal);
    }
    // In bounded chunks: a file that grows, or one whose size the system does not say, stops at the cap and a byte.
    constexpr qint64 chunk = 64 * 1024;
    QByteArray data;
    while (data.size() <= Limits::fileMaxBytes) {
        const qint64 room = static_cast<qint64>(Limits::fileMaxBytes) + 1 - data.size();
        const QByteArray part = file.read(std::min(chunk, room));
        if (part.isEmpty()) {
            break;
        }
        data.append(part);
    }
    if (file.error() != QFileDevice::NoError && data.size() <= Limits::fileMaxBytes) {
        refuse(&refusal, damaged, QStringLiteral("read"));
        return refused(refusal);
    }
    return readFile(data);
}

Read readLink(const QString& text)
{
    Refusal refusal;
    const Links::Link parsed = Links::parseLink(text);
    if (parsed.ok) {
        refuse(&refusal, notAppearance, parsed.kind);
        return refused(refusal);
    }
    if (parsed.code != QLatin1String("unsupported_kind")) {
        refusal.code = parsed.code;
        refusal.detail = parsed.detail;
        return refused(refusal);
    }
    QString kind;
    QString body;
    kindAndBody(text, &kind, &body);
    if (kind != QLatin1String(linkKind)) {
        refusal.code = QStringLiteral("unsupported_kind");
        return refused(refusal);
    }
    const QStringList segments = body.split(QLatin1Char('.'));
    if (segments.first().toInt() > linkVersion) {
        refusal.code = QStringLiteral("unsupported_version");
        return refused(refusal);
    }
    const QStringList fields = segments.mid(1, segments.size() - 2);
    // One field of canonical unpadded base64url ([A-Za-z0-9_-]+; the envelope let nothing else through).
    if (fields.size() != 1 || fields.first().isEmpty() || fields.first().size() % 4 == 1
        || firstOf(fields.first(), ".") != fields.first().size()) {
        refuse(&refusal, damaged, QStringLiteral("payload"));
        return refused(refusal);
    }
    const QByteArray payload = fields.first().toLatin1();
    const QByteArray data = QByteArray::fromBase64(payload, QByteArray::Base64UrlEncoding);
    if (data.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals) != payload) {
        refuse(&refusal, damaged, QStringLiteral("payload"));
        return refused(refusal);
    }
    if (data.size() > Limits::linkPayloadMaxBytes) {
        refuse(&refusal, damaged, QStringLiteral("payload"));
        return refused(refusal);
    }
    Reader* parsedJson = nullptr;
    QString decoded;
    int root = -1;
    const bool readable = parseJson(data, &parsedJson, &decoded, &root, &refusal);
    const std::unique_ptr<Reader> reader(parsedJson);
    if (!readable) {
        return refused(refusal);
    }
    const LookReader looks(*reader);
    if (!looks.isObject(root)) {
        refuse(&refusal, damaged, QStringLiteral("payload"));
        return refused(refusal);
    }
    Read out;
    if (!looks.look(root, false, &out.look, &refusal)) {
        return refused(refusal);
    }
    out.ok = true;
    return out;
}

bool isAppearanceLink(const QString& text)
{
    if (Links::parseLink(text).code != QLatin1String("unsupported_kind")) {
        return false;
    }
    QString kind;
    QString body;
    kindAndBody(text, &kind, &body);
    return kind == QLatin1String(linkKind);
}

QString linkMessageOf(const QString& code)
{
    if (code == QLatin1String(newer)) {
        return QStringLiteral("update");
    }
    if (code == QLatin1String(damaged)) {
        return QStringLiteral("damaged");
    }
    return Links::messageOf(code);
}

QSize jpegSize(const QByteArray& data)
{
    const auto byteAt = [&data](int index) { return static_cast<unsigned char>(data.at(index)); };
    const auto word = [&byteAt](int index) { return (byteAt(index) << 8) | byteAt(index + 1); };
    if (data.size() < 3 || byteAt(0) != 0xFF || byteAt(1) != 0xD8 || byteAt(2) != 0xFF) {
        return QSize();
    }
    qint64 index = 2;
    while (index + 4 <= data.size()) {
        const int at = static_cast<int>(index);
        if (byteAt(at) != 0xFF) {
            return QSize();
        }
        const int marker = byteAt(at + 1);
        if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
            index += 2;
            continue;
        }
        const int length = word(at + 2);
        if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            if (at + 9 > data.size()) {
                return QSize();
            }
            const int height = word(at + 5);
            const int width = word(at + 7);
            return width && height ? QSize(width, height) : QSize();
        }
        if (marker == 0xDA || marker == 0xD9 || length < 2) {
            return QSize();
        }
        index += 2 + length;
    }
    return QSize();
}

bool applyLook(const QJsonObject& document, const Look& look, const QString& photoId, const QJsonArray& samples,
               QJsonObject* written)
{
    QJsonObject out = document;
    out.insert(formatKey, QLatin1String(format));
    out.insert(versionKey, version);
    for (const QLatin1String key : {modeKey, themeKey, blackKey}) {
        out.insert(key, look.value(key));
    }
    if (look.value(customKey).isNull() || !look.contains(customKey)) {
        out.remove(customKey);
    } else {
        out.insert(customKey, look.value(customKey));
    }
    const QJsonObject background = look.value(backgroundKey).toObject();
    if (photoTravelled(look)) {
        if (photoId.isEmpty()) {
            return false;
        }
        QJsonObject entry;
        entry.insert(kindKey, QString(photoKey));
        entry.insert(photoKey, photoId);
        entry.insert(dimKey, background.value(dimKey));
        entry.insert(blurKey, background.value(blurKey));
        entry.insert(samplesKey, samples);
        out.insert(backgroundKey, writeEntry(out.value(backgroundKey), entry));
    } else if (!photoKept(look)) {
        out.insert(backgroundKey, writeEntry(out.value(backgroundKey), background));
    }
    if (look.contains(densityKey)) {
        out.insert(densityKey, look.value(densityKey));
    }
    const QJsonObject storedType = out.value(typeKey).toObject();
    QJsonObject type;
    for (auto item = storedType.constBegin(); item != storedType.constEnd(); ++item) {
        if (!oneOf(item.key(), typeKeys)) {
            type.insert(item.key(), item.value());
        }
    }
    if (storedType.contains(interfaceKey)) {
        type.insert(interfaceKey, storedType.value(interfaceKey));
    }
    const QJsonObject lookType = look.value(typeKey).toObject();
    for (auto item = lookType.constBegin(); item != lookType.constEnd(); ++item) {
        type.insert(item.key(), item.value());
    }
    out.insert(typeKey, type);
    *written = out;
    return true;
}

Look withoutInterface(const Look& look)
{
    Look out = look;
    QJsonObject type = out.value(typeKey).toObject();
    type.remove(interfaceKey);
    out.insert(typeKey, type);
    return out;
}

bool photoKept(const Look& look)
{
    const QJsonObject background = look.value(backgroundKey).toObject();
    return background.value(kindKey) == QJsonValue(photoKey) && !background.contains(dimKey);
}

bool photoTravelled(const Look& look)
{
    const QJsonObject background = look.value(backgroundKey).toObject();
    return background.value(kindKey) == QJsonValue(photoKey) && background.contains(dimKey);
}

} // namespace Exchange
} // namespace Air
