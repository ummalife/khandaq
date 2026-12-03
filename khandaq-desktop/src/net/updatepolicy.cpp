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

#include "updatepolicy.h"

#include <QCryptographicHash>
#include <QDate>
#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonParseError>
#include <QJsonValue>
#include <QRegularExpression>
#include <QTextCodec>

#include <algorithm>
#include <cmath>

namespace {
using UpdatePolicy::Axis;

const QStringList& languages()
{
    static const QStringList known{QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"),
                                   QStringLiteral("zh-Hans")};
    return known;
}

/** A JSON number that is a whole number in [low, high]: 7 and 7.0 alike, never true. */
bool wholeNumber(const QJsonValue& value, qint64 low, qint64 high, qint64& out)
{
    if (!value.isDouble()) {
        return false;
    }
    const double number = value.toDouble();
    if (!std::isfinite(number) || std::floor(number) != number || number < static_cast<double>(low)
        || number > static_cast<double>(high)) {
        return false;
    }
    out = static_cast<qint64>(number);
    return true;
}

/** A phone build as the manifest gives it: a JSON number, never text. */
bool buildValue(const QJsonValue& value, Axis& out)
{
    qint64 number = 0;
    if (!wholeNumber(value, 1, UpdatePolicy::buildLimit, number)) {
        return false;
    }
    out = Axis{static_cast<quint32>(number), 0, 0};
    return true;
}

/** Text a window may show as it is: at most limit UTF-16 units, not blank, and no control
 * character but a line break. */
bool plainText(const QJsonValue& value, int limit)
{
    if (!value.isString()) {
        return false;
    }
    const QString text = value.toString();
    if (text.trimmed().isEmpty() || text.size() > limit) {
        return false;
    }
    return std::none_of(text.cbegin(), text.cend(), [](QChar c) {
        const ushort unit = c.unicode();
        return (unit < 0x20 && unit != '\n') || (unit >= 0x7F && unit <= 0x9F);
    });
}

QMap<QString, QString> texts(const QJsonValue& value, int limit)
{
    QMap<QString, QString> kept;
    if (!value.isObject()) {
        return kept;
    }
    const QJsonObject object = value.toObject();
    for (const QString& language : languages()) {
        const QJsonValue text = object.value(language);
        if (plainText(text, limit)) {
            kept.insert(language, text.toString());
        }
    }
    return kept;
}

bool validDate(const QJsonValue& value)
{
    static const QRegularExpression shape(QStringLiteral("\\A([0-9]{4})-([0-9]{2})-([0-9]{2})\\z"));
    if (!value.isString()) {
        return false;
    }
    const QRegularExpressionMatch match = shape.match(value.toString());
    return match.hasMatch()
           && QDate(match.captured(1).toInt(), match.captured(2).toInt(), match.captured(3).toInt())
                  .isValid();
}

bool notesUrlOk(const QJsonValue& value)
{
    // https://khandaq.org, then nothing or a path, query or fragment of printable ASCII: no user
    // info, no port, no other host, no space or control character.
    static const QRegularExpression shape(
        QStringLiteral("\\Ahttps://khandaq\\.org(?:[/?#][\\x21-\\x7E]*)?\\z"));
    return value.isString() && shape.match(value.toString()).hasMatch();
}

/** minOs as a manifest gives it: a JSON number on Android, "N[.N[.N]]" text on iOS, macOS and
 * Windows; Linux has none. */
bool readMinOs(const QString& platform, const QJsonValue& value, Axis& out)
{
    if (platform == QLatin1String("linux")) {
        return false;
    }
    if (platform == QLatin1String("android")) {
        return buildValue(value, out);
    }
    return value.isString() && UpdatePolicy::parseOs(platform, value.toString(), out);
}

bool readMinimum(const QString& platform, const QJsonValue& value, const Axis& latest,
                 UpdatePolicy::Minimum& out)
{
    if (!value.isObject()) {
        return false;
    }
    const QJsonObject object = value.toObject();
    const QJsonValue reason = object.value(QStringLiteral("reason"));
    if (!reason.isString()
        || (reason.toString() != QLatin1String("security")
            && reason.toString() != QLatin1String("compatibility"))) {
        return false;
    }
    Axis floor;
    if (UpdatePolicy::isPhone(platform)) {
        if (!buildValue(object.value(QStringLiteral("build")), floor)) {
            return false;
        }
    } else {
        const QJsonValue version = object.value(QStringLiteral("version"));
        if (!version.isString() || !UpdatePolicy::parseVersion(version.toString(), floor)) {
            return false;
        }
    }
    // A minimum above its entry is a version nobody can update to.
    if (UpdatePolicy::compare(floor, latest) > 0) {
        return false;
    }
    out = UpdatePolicy::Minimum{};
    out.axis = floor;
    out.reason = reason.toString();
    out.detail = texts(object.value(QStringLiteral("detail")), UpdatePolicy::detailLimit);
    return true;
}

bool readEntry(const QString& platform, const QString& channel, const QJsonValue& value,
               UpdatePolicy::Entry& out, QString& why)
{
    if (!value.isObject()) {
        why = QStringLiteral("not an object");
        return false;
    }
    const QJsonObject object = value.toObject();
    UpdatePolicy::Entry entry;
    const bool phone = UpdatePolicy::isPhone(platform);
    if (phone && !buildValue(object.value(QStringLiteral("build")), entry.axis)) {
        why = QStringLiteral("no build");
        return false;
    }
    const QJsonValue version = object.value(QStringLiteral("version"));
    Axis parsed;
    if (!version.isString() || !UpdatePolicy::parseVersion(version.toString(), parsed)) {
        why = QStringLiteral("no version");
        return false;
    }
    entry.version = version.toString();
    if (!phone) {
        entry.axis = parsed;
    }
    const QJsonValue released = object.value(QStringLiteral("released"));
    if (!validDate(released)) {
        why = QStringLiteral("no released date");
        return false;
    }
    entry.released = released.toString();
    const QJsonValue kind = object.value(QStringLiteral("kind"));
    if (!kind.isString()
        || (kind.toString() != QLatin1String("regular") && kind.toString() != QLatin1String("important"))) {
        why = QStringLiteral("no kind");
        return false;
    }
    entry.kind = kind.toString();
    qint64 number = 0;
    if (!wholeNumber(object.value(QStringLiteral("rollout")), 0, 100, number)) {
        why = QStringLiteral("no rollout");
        return false;
    }
    entry.rollout = static_cast<int>(number);
    if (!wholeNumber(object.value(QStringLiteral("remindHours")), 1, UpdatePolicy::remindLimit, number)) {
        why = QStringLiteral("no remindHours");
        return false;
    }
    entry.remindHours = static_cast<int>(number);
    if (object.contains(QStringLiteral("minOs"))) {
        // A system floor that cannot be read could be one the device is below: no offer.
        if (!readMinOs(platform, object.value(QStringLiteral("minOs")), entry.minOs)) {
            why = QStringLiteral("bad minOs");
            return false;
        }
        entry.hasMinOs = true;
    }
    entry.notes = texts(object.value(QStringLiteral("notes")), UpdatePolicy::notesLimit);
    const QJsonValue notesUrl = object.value(QStringLiteral("notesUrl"));
    if (notesUrlOk(notesUrl)) {
        entry.notesUrl = notesUrl.toString();
    }
    if (!phone) {
        const QJsonValue file = object.value(QStringLiteral("file"));
        if (!file.isString() || file.toString() != UpdatePolicy::fileFor(platform, channel)) {
            why = QStringLiteral("not the file of this channel");
            return false;
        }
        entry.file = file.toString();
        if (!wholeNumber(object.value(QStringLiteral("size")), 1, UpdatePolicy::artifactLimit,
                         entry.size)) {
            why = QStringLiteral("no size");
            return false;
        }
        static const QRegularExpression sha256Hex(QStringLiteral("\\A[0-9a-f]{64}\\z"));
        const QJsonValue sha256 = object.value(QStringLiteral("sha256"));
        if (!sha256.isString() || !sha256Hex.match(sha256.toString()).hasMatch()) {
            why = QStringLiteral("no sha256");
            return false;
        }
        entry.sha256 = sha256.toString();
    }
    entry.hasMinimum =
        readMinimum(platform, object.value(QStringLiteral("minimum")), entry.axis, entry.minimum);
    out = entry;
    return true;
}

/** Strict UTF-8, as the reference decodes it: Qt's parser would take some bytes that are not (an
 * encoded surrogate, an overlong form), each as U+FFFD, which then no longer encodes to them. */
bool strictUtf8(const QByteArray& bytes)
{
    QTextCodec* const codec = QTextCodec::codecForName("UTF-8");
    QTextCodec::ConverterState state(QTextCodec::IgnoreHeader);
    const QString decoded = codec->toUnicode(bytes.constData(), bytes.size(), &state);
    return state.invalidChars == 0 && state.remainingChars == 0 && decoded.toUtf8() == bytes;
}
} // namespace

namespace UpdatePolicy {

int compare(const Axis& a, const Axis& b)
{
    if (a.major != b.major) {
        return a.major < b.major ? -1 : 1;
    }
    if (a.minor != b.minor) {
        return a.minor < b.minor ? -1 : 1;
    }
    if (a.patch != b.patch) {
        return a.patch < b.patch ? -1 : 1;
    }
    return 0;
}

bool isPhone(const QString& platform)
{
    return platform == QLatin1String("android") || platform == QLatin1String("ios");
}

bool parseVersion(const QString& text, Axis& out)
{
    // \A and \z rather than ^ and $, which would let a final newline through.
    static const QRegularExpression shape(QStringLiteral(
        "\\A(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\z"));
    const QRegularExpressionMatch match = shape.match(text);
    if (!match.hasMatch()) {
        return false;
    }
    out = Axis{match.captured(1).toUInt(), match.captured(2).toUInt(), match.captured(3).toUInt()};
    return true;
}

bool parseBuild(const QString& text, Axis& out)
{
    static const QRegularExpression shape(QStringLiteral("\\A[1-9][0-9]{0,9}\\z"));
    if (!shape.match(text).hasMatch()) {
        return false;
    }
    const qint64 number = text.toLongLong();
    if (number < 1 || number > buildLimit) {
        return false;
    }
    out = Axis{static_cast<quint32>(number), 0, 0};
    return true;
}

bool parseAxis(const QString& platform, const QString& text, Axis& out)
{
    return isPhone(platform) ? parseBuild(text, out) : parseVersion(text, out);
}

QString axisText(const QString& platform, const Axis& axis)
{
    if (isPhone(platform)) {
        return QString::number(axis.major);
    }
    return QStringLiteral("%1.%2.%3").arg(axis.major).arg(axis.minor).arg(axis.patch);
}

bool parseOs(const QString& platform, const QString& text, Axis& out)
{
    if (platform == QLatin1String("android")) {
        return parseBuild(text, out);
    }
    static const QRegularExpression shape(
        QStringLiteral("\\A(0|[1-9][0-9]{0,5})(?:\\.(0|[1-9][0-9]{0,5}))?(?:\\.(0|[1-9][0-9]{0,5}))?\\z"));
    const QRegularExpressionMatch match = shape.match(text);
    if (!match.hasMatch()) {
        return false;
    }
    out = Axis{match.captured(1).toUInt(), match.captured(2).toUInt(), match.captured(3).toUInt()};
    return true;
}

QStringList platforms()
{
    return {QStringLiteral("android"), QStringLiteral("ios"), QStringLiteral("windows"),
            QStringLiteral("macos"), QStringLiteral("linux")};
}

QStringList channelsOf(const QString& platform)
{
    if (platform == QLatin1String("android")) {
        return {QStringLiteral("play"), QStringLiteral("direct")};
    }
    if (platform == QLatin1String("ios")) {
        return {QStringLiteral("appstore"), QStringLiteral("testflight")};
    }
    if (platform == QLatin1String("windows")) {
        return {QStringLiteral("installer"), QStringLiteral("zip")};
    }
    if (platform == QLatin1String("macos")) {
        return {QStringLiteral("zip")};
    }
    if (platform == QLatin1String("linux")) {
        return {QStringLiteral("deb"), QStringLiteral("portable")};
    }
    return {};
}

QString fileFor(const QString& platform, const QString& channel)
{
    // The files of /1, beside the manifest (tools/updates/update_reference.py, DESKTOP_FILES;
    // scripts/check-desktop-update-key.py holds them equal).
    static const QMap<QString, QString> files{
        {QStringLiteral("windows/installer"), QStringLiteral("khandaq-windows-installer.exe")},
        {QStringLiteral("windows/zip"), QStringLiteral("khandaq-windows-x86_64.zip")},
        {QStringLiteral("macos/zip"), QStringLiteral("khandaq-macos.zip")},
        {QStringLiteral("linux/deb"), QStringLiteral("khandaq-messenger_amd64.deb")},
        {QStringLiteral("linux/portable"), QStringLiteral("khandaq-linux-x86_64-portable.tar.gz")},
    };
    return files.value(platform + QLatin1Char('/') + channel);
}

bool read(const QByteArray& json, Manifest& out)
{
    // A byte order mark, which Qt's parser would pass over, is not JSON to the reference.
    if (json.size() > manifestLimit || json.startsWith("\xEF\xBB\xBF") || !strictUtf8(json)) {
        return false;
    }
    QJsonParseError error;
    const QJsonDocument document = QJsonDocument::fromJson(json, &error);
    if (error.error != QJsonParseError::NoError || !document.isObject()) {
        return false;
    }
    const QJsonObject root = document.object();
    const QJsonValue named = root.value(QStringLiteral("schema"));
    if (!named.isString() || named.toString() != QLatin1String(schema)) {
        return false;
    }
    Manifest manifest;
    if (!wholeNumber(root.value(QStringLiteral("serial")), 1, serialLimit, manifest.serial)) {
        return false;
    }
    const QJsonValue enabled = root.value(QStringLiteral("enabled"));
    const QJsonValue byPlatform = root.value(QStringLiteral("platforms"));
    if (!enabled.isBool() || !byPlatform.isObject()) {
        return false;
    }
    manifest.enabled = enabled.toBool();
    for (const QString& platform : platforms()) {
        const QJsonValue value = byPlatform.toObject().value(platform);
        if (value.isUndefined() || value.isNull()) {
            continue;
        }
        const QJsonObject object = value.toObject();
        const QJsonValue on = object.value(QStringLiteral("enabled"));
        const QJsonValue channels = object.value(QStringLiteral("channels"));
        if (!value.isObject() || !on.isBool() || !channels.isObject()) {
            manifest.dropped.append(platform + QStringLiteral(": not a platform"));
            continue;
        }
        Platform kept;
        kept.enabled = on.toBool();
        for (const QString& channel : channelsOf(platform)) {
            if (!channels.toObject().contains(channel)) {
                continue;
            }
            Entry entry;
            QString why;
            if (readEntry(platform, channel, channels.toObject().value(channel), entry, why)) {
                kept.channels.insert(channel, entry);
            } else {
                manifest.dropped.append(platform + QLatin1Char('/') + channel + QStringLiteral(": ")
                                        + why);
            }
        }
        manifest.platforms.insert(platform, kept);
    }
    out = manifest;
    return true;
}

bool serialOk(qint64 serial, qint64 highest)
{
    return serial >= highest;
}

int bucket(const QByteArray& seed, const QString& platform, const QString& channel,
           const QString& axisText)
{
    if (seed.size() != 32) {
        return -1;
    }
    const QByteArray salt = QStringLiteral("khandaq-update-rollout/%1/%2/%3")
                                .arg(platform, channel, axisText)
                                .toLatin1();
    const QByteArray digest = QCryptographicHash::hash(seed + salt, QCryptographicHash::Sha256);
    const quint32 first = (static_cast<quint32>(static_cast<quint8>(digest.at(0))) << 24)
                          | (static_cast<quint32>(static_cast<quint8>(digest.at(1))) << 16)
                          | (static_cast<quint32>(static_cast<quint8>(digest.at(2))) << 8)
                          | static_cast<quint32>(static_cast<quint8>(digest.at(3)));
    return static_cast<int>(first % 100);
}

QString notesLanguage(const QString& tag)
{
    const QString trimmed = tag.trimmed();
    if (trimmed.isEmpty()) {
        return {};
    }
    static const QRegularExpression separators(QStringLiteral("[-_]"));
    const QStringList parts = trimmed.split(separators);
    const QString base = parts.first().toLower();
    if (base != QLatin1String("zh")) {
        return base;
    }
    for (int i = 1; i < parts.size(); ++i) {
        QString part = parts.at(i).toLower();
        // Android writes a region as "rCN".
        if (part.size() == 3 && part.startsWith(QLatin1Char('r'))) {
            part = part.mid(1);
        }
        if (part == QLatin1String("hant") || part == QLatin1String("tw") || part == QLatin1String("hk")
            || part == QLatin1String("mo")) {
            return {};
        }
    }
    return QStringLiteral("zh-Hans");
}

QString pickNotes(const QMap<QString, QString>& notes, const QString& tag)
{
    const QString wanted = notesLanguage(tag);
    if (!wanted.isEmpty() && notes.contains(wanted)) {
        return wanted;
    }
    return notes.contains(QStringLiteral("en")) ? QStringLiteral("en") : QString();
}

qint64 remindSeconds(const QString& kind, int remindHours)
{
    const bool important = kind == QLatin1String("important");
    const int low = important ? 8 : 24;
    const int high = important ? 168 : 720;
    return qint64{std::min(std::max(remindHours, low), high)} * 3600;
}

qint64 laterUntil(const QString& kind, int remindHours, qint64 now)
{
    return now + remindSeconds(kind, remindHours);
}

bool fresh(qint64 fetchedAt, qint64 now)
{
    return fetchedAt >= 0 && fetchedAt <= now + skewSeconds && now - fetchedAt <= freshSeconds;
}

namespace {
Decision outcome(Action action, const char* why, const QString& kind = QString(),
                 const QString& reason = QString())
{
    Decision decision;
    decision.action = action;
    decision.why = QLatin1String(why);
    decision.kind = kind;
    decision.reason = reason;
    return decision;
}
} // namespace

Decision decide(const Situation& situation)
{
    const QString& platform = situation.platform;
    const Manifest* const manifest = situation.manifest;
    if (!manifest) {
        return outcome(Action::None, "no-manifest");
    }
    if (!manifest->enabled) {
        return outcome(Action::None, "disabled");
    }
    if (situation.channel.isEmpty()) {
        return outcome(Action::None, "no-channel");
    }
    const auto group = manifest->platforms.constFind(platform);
    if (group == manifest->platforms.constEnd()) {
        return outcome(Action::None, "no-entry");
    }
    if (!group->enabled) {
        return outcome(Action::None, "platform-disabled");
    }
    const auto found = group->channels.constFind(situation.channel);
    if (found == group->channels.constEnd()) {
        return outcome(Action::None, "no-entry");
    }
    const Entry& entry = found.value();
    Axis running;
    if (!parseAxis(platform, situation.running, running)) {
        return outcome(Action::None, "no-channel");
    }
    if (compare(entry.axis, running) <= 0) {
        return outcome(Action::None, "up-to-date");
    }
    Axis seen;
    if (!situation.highestSeen.isEmpty() && parseAxis(platform, situation.highestSeen, seen)
        && compare(entry.axis, seen) < 0) {
        return outcome(Action::None, "older-than-seen");
    }
    if (entry.hasMinOs) {
        Axis device;
        if (situation.os.isNull() || !parseOs(platform, situation.os, device)
            || compare(device, entry.minOs) < 0) {
            return outcome(Action::None, "os-too-old");
        }
    }

    // Play knows its staged rollout and its device targeting: when it says this device gets no
    // update now, nothing is offered and nothing is required. Only Play on its channel can say.
    const bool play = platform == QLatin1String("android") && situation.channel == QLatin1String("play");
    const Store store = play ? situation.store : Store::Unknown;
    if (store == Store::NotAvailable) {
        return outcome(Action::None, "store-not-ready");
    }

    const qint64 now = situation.now;
    const bool below = entry.hasMinimum && compare(running, entry.minimum.axis) < 0;
    if (below && fresh(situation.fetchedAt, now)) {
        if (situation.busy) {
            return outcome(Action::Badge, "required-busy", QString(), entry.minimum.reason);
        }
        return outcome(Action::Required, "required", QString(), entry.minimum.reason);
    }
    // A minimum known only from a stale fetch asks as an important update, of everyone.
    const QString kind = below ? QStringLiteral("important") : entry.kind;
    if (!below && !situation.manual) {
        if (store == Store::Available) {
            // Play's rollout already chose this device; the manifest's rollout 0 still pauses.
            if (entry.rollout == 0) {
                return outcome(Action::None, "rollout");
            }
        } else {
            const int at = bucket(situation.seed, platform, situation.channel,
                                  axisText(platform, entry.axis));
            if (at < 0 || at >= entry.rollout) {
                return outcome(Action::None, "rollout");
            }
        }
    }
    if (situation.busy) {
        return outcome(Action::Badge, "busy", kind);
    }
    if (situation.manual) {
        return outcome(Action::Prompt, "manual", kind);
    }
    if (situation.shownThisSession) {
        return outcome(Action::Badge, "session", kind);
    }
    const auto until = situation.laterUntil.constFind(axisText(platform, entry.axis));
    if (until != situation.laterUntil.constEnd() && now < until.value()
        && until.value() <= now + remindSeconds(kind, remindLimit)) {
        return outcome(Action::Badge, "later", kind);
    }
    return outcome(Action::Prompt, "prompt", kind);
}

QString actionName(Action action)
{
    switch (action) {
    case Action::None:
        break;
    case Action::Badge:
        return QStringLiteral("badge");
    case Action::Prompt:
        return QStringLiteral("prompt");
    case Action::Required:
        return QStringLiteral("required");
    }
    return QStringLiteral("none");
}

} // namespace UpdatePolicy
