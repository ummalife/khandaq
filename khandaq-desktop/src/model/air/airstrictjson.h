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

#include <QByteArray>
#include <QJsonArray>
#include <QJsonObject>
#include <QJsonValue>
#include <QString>
#include <QStringList>
#include <QVector>

#include <algorithm>
#include <cmath>
#include <limits>

/**
 * KHANDAQ (PRF-02, 12.12.2026): untrusted JSON read as the references read it with Python's json.loads, shared by
 * Import appearance (airexchange.cpp, where it was written for task 16 stage 5) and the profile backup
 * (src/persistence/profilebackup.cpp). The nesting is counted over the bytes before the parser runs (depthOf), and the
 * reader holds a bound of its own.
 */
namespace Air {
namespace StrictJson {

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
    /** text stays alive while the reader is; depthMax bounds the nesting of arrays and objects. */
    Reader(const QString& text_, int depthMax_)
        : text{text_}
        , depthMax{depthMax_}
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
            if (depth >= depthMax) {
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
    const int depthMax;
    int at = 0;
    QVector<Node> nodes;
};

/** The deepest nesting of [ and { outside strings, over the bytes before any parser runs (exchange._depth). */
int depthOf(const QByteArray& data);

} // namespace StrictJson
} // namespace Air
