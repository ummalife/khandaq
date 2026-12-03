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

#include "src/net/updatepolicy.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <algorithm>

namespace {
using namespace UpdatePolicy;

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_UPDATE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonValue orNull(const QString& text)
{
    return text.isEmpty() ? QJsonValue() : QJsonValue(text);
}

QJsonValue osValue(const QString& platform, bool has, const Axis& axis)
{
    if (!has) {
        return QJsonValue();
    }
    if (platform == QLatin1String("android")) {
        return QJsonValue(static_cast<qint64>(axis.major));
    }
    return QStringLiteral("%1.%2.%3").arg(axis.major).arg(axis.minor).arg(axis.patch);
}

QJsonArray sortedKeys(const QMap<QString, QString>& map)
{
    QStringList keys = map.keys();
    std::sort(keys.begin(), keys.end());
    return QJsonArray::fromStringList(keys);
}

/** An entry as update_reference.summary spells it. */
QJsonObject summary(const QString& platform, const Entry& entry)
{
    QJsonObject out;
    out.insert(QStringLiteral("axis"), axisText(platform, entry.axis));
    out.insert(QStringLiteral("version"), entry.version);
    out.insert(QStringLiteral("released"), entry.released);
    out.insert(QStringLiteral("kind"), entry.kind);
    out.insert(QStringLiteral("rollout"), entry.rollout);
    out.insert(QStringLiteral("remindHours"), entry.remindHours);
    out.insert(QStringLiteral("minOs"), osValue(platform, entry.hasMinOs, entry.minOs));
    out.insert(QStringLiteral("notes"), sortedKeys(entry.notes));
    out.insert(QStringLiteral("notesUrl"), orNull(entry.notesUrl));
    out.insert(QStringLiteral("file"), orNull(entry.file));
    out.insert(QStringLiteral("size"), entry.file.isEmpty() ? QJsonValue() : QJsonValue(entry.size));
    out.insert(QStringLiteral("sha256"), orNull(entry.sha256));
    if (entry.hasMinimum) {
        QJsonObject minimum;
        minimum.insert(QStringLiteral("axis"), axisText(platform, entry.minimum.axis));
        minimum.insert(QStringLiteral("reason"), entry.minimum.reason);
        minimum.insert(QStringLiteral("detail"), sortedKeys(entry.minimum.detail));
        out.insert(QStringLiteral("minimum"), minimum);
    } else {
        out.insert(QStringLiteral("minimum"), QJsonValue());
    }
    return out;
}

QByteArray seedNamed(const QJsonObject& all, const QString& name)
{
    return QByteArray::fromHex(all.value(QStringLiteral("seeds")).toObject().value(name).toString().toLatin1());
}

Store storeNamed(const QString& name)
{
    if (name == QLatin1String("available")) {
        return Store::Available;
    }
    return name == QLatin1String("not-available") ? Store::NotAvailable : Store::Unknown;
}

QString textOf(const QJsonValue& value)
{
    if (value.isDouble()) {
        return QString::number(value.toVariant().toLongLong());
    }
    return value.toString();
}
} // namespace

/**
 * KHANDAQ (task 15): the update rules of docs/UPDATES.md against tools/updates/update_vectors.json,
 * the cases the Android and iOS clients run too: the versions and builds compared, what is kept of
 * a verified manifest, the rollout buckets, the notes chosen, and what the app does now.
 */
class TestUpdatePolicy : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theVectorsAreThoseOfThisContract();
    void comparesVersionsPartByPart();
    void refusesWhatIsNotAVersion();
    void readsBuilds();
    void readsSystems();
    void takesOnlyANewerOrTheSameSerial();
    void keepsWhatTheReferenceKeeps();
    void putsAnInstallInTheBucketOfTheReference();
    void picksTheNotesOfTheInterface();
    void decidesAsTheReference();
    void remindsAfterTheClampedInterval();

private:
    QJsonObject all;
};

void TestUpdatePolicy::initTestCase()
{
    all = vectors();
    QVERIFY2(!all.isEmpty(), KHANDAQ_UPDATE_VECTORS);
}

void TestUpdatePolicy::theVectorsAreThoseOfThisContract()
{
    QCOMPARE(all.value(QStringLiteral("schema")).toString(), QString::fromLatin1(schema));
    QCOMPARE(all.value(QStringLiteral("version")).toInt(), 2);
    const QJsonObject limits = all.value(QStringLiteral("limits")).toObject();
    QCOMPARE(limits.value(QStringLiteral("manifestBytes")).toInt(), manifestLimit);
    QCOMPARE(limits.value(QStringLiteral("signatureBytes")).toInt(), signatureLimit);
    QCOMPARE(limits.value(QStringLiteral("notesUtf16")).toInt(), notesLimit);
    QCOMPARE(limits.value(QStringLiteral("detailUtf16")).toInt(), detailLimit);
    QCOMPARE(limits.value(QStringLiteral("freshSeconds")).toVariant().toLongLong(), freshSeconds);
    QCOMPARE(limits.value(QStringLiteral("skewSeconds")).toVariant().toLongLong(), skewSeconds);
    const QJsonObject remind = limits.value(QStringLiteral("remindHours")).toObject();
    QCOMPARE(remindSeconds(QStringLiteral("regular"), 1),
             remind.value(QStringLiteral("regular")).toArray().at(0).toInt() * qint64{3600});
    QCOMPARE(remindSeconds(QStringLiteral("regular"), remindLimit),
             remind.value(QStringLiteral("regular")).toArray().at(1).toInt() * qint64{3600});
    QCOMPARE(remindSeconds(QStringLiteral("important"), 1),
             remind.value(QStringLiteral("important")).toArray().at(0).toInt() * qint64{3600});
    QCOMPARE(remindSeconds(QStringLiteral("important"), remindLimit),
             remind.value(QStringLiteral("important")).toArray().at(1).toInt() * qint64{3600});
}

void TestUpdatePolicy::comparesVersionsPartByPart()
{
    const QJsonArray cases = all.value(QStringLiteral("versions")).toArray();
    QVERIFY(cases.size() >= 5);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        Axis a;
        Axis b;
        QVERIFY(parseVersion(one.value(QStringLiteral("a")).toString(), a));
        QVERIFY(parseVersion(one.value(QStringLiteral("b")).toString(), b));
        QCOMPARE(compare(a, b), one.value(QStringLiteral("compare")).toInt());
    }
    for (const QJsonValue& value : all.value(QStringLiteral("buildPairs")).toArray()) {
        const QJsonObject one = value.toObject();
        Axis a;
        Axis b;
        QVERIFY(parseBuild(textOf(one.value(QStringLiteral("a"))), a));
        QVERIFY(parseBuild(textOf(one.value(QStringLiteral("b"))), b));
        QCOMPARE(compare(a, b), one.value(QStringLiteral("compare")).toInt());
    }
}

void TestUpdatePolicy::refusesWhatIsNotAVersion()
{
    const QJsonArray cases = all.value(QStringLiteral("badVersions")).toArray();
    QVERIFY(cases.size() >= 10);
    for (const QJsonValue& value : cases) {
        Axis axis;
        QVERIFY2(!parseVersion(value.toString(), axis), qPrintable(value.toString()));
    }
}

void TestUpdatePolicy::readsBuilds()
{
    for (const QJsonValue& value : all.value(QStringLiteral("builds")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString text = one.value(QStringLiteral("text")).toString();
        Axis axis;
        const bool parsed = parseBuild(text, axis);
        QCOMPARE(parsed, !one.value(QStringLiteral("value")).isNull());
        if (parsed) {
            QCOMPARE(qint64{axis.major}, one.value(QStringLiteral("value")).toVariant().toLongLong());
            QCOMPARE(axisText(QStringLiteral("android"), axis), text);
        }
    }
}

void TestUpdatePolicy::readsSystems()
{
    for (const QJsonValue& value : all.value(QStringLiteral("systems")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString platform = one.value(QStringLiteral("platform")).toString();
        const QString text = one.value(QStringLiteral("text")).toString();
        Axis axis;
        const bool parsed = parseOs(platform, text, axis);
        const QJsonValue expected = one.value(QStringLiteral("parsed"));
        QVERIFY2(parsed == !expected.isNull(), qPrintable(platform + QLatin1Char(' ') + text));
        if (parsed) {
            QCOMPARE(osValue(platform, true, axis), expected);
        }
    }
}

void TestUpdatePolicy::takesOnlyANewerOrTheSameSerial()
{
    for (const QJsonValue& value : all.value(QStringLiteral("serials")).toArray()) {
        const QJsonObject one = value.toObject();
        const qint64 highest = one.value(QStringLiteral("highest")).toVariant().toLongLong();
        QCOMPARE(serialOk(one.value(QStringLiteral("serial")).toVariant().toLongLong(), highest),
                 one.value(QStringLiteral("ok")).toBool());
    }
}

void TestUpdatePolicy::keepsWhatTheReferenceKeeps()
{
    const QJsonArray cases = all.value(QStringLiteral("manifests")).toArray();
    QVERIFY(cases.size() >= 100);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonValue expect = one.value(QStringLiteral("expect"));
        Manifest manifest;
        const bool kept = read(one.value(QStringLiteral("text")).toString().toUtf8(), manifest);
        QVERIFY2(kept == !expect.isNull(), qPrintable(name));
        if (!kept) {
            continue;
        }
        const QJsonObject want = expect.toObject();
        QVERIFY2(manifest.serial == want.value(QStringLiteral("serial")).toVariant().toLongLong(),
                 qPrintable(name));
        QVERIFY2(manifest.enabled == want.value(QStringLiteral("enabled")).toBool(), qPrintable(name));
        QJsonObject platforms;
        QStringList keptChannels;
        for (auto group = manifest.platforms.cbegin(); group != manifest.platforms.cend(); ++group) {
            platforms.insert(group.key(), group->enabled);
            for (auto entry = group->channels.cbegin(); entry != group->channels.cend(); ++entry) {
                keptChannels.append(group.key() + QLatin1Char('/') + entry.key());
            }
        }
        QVERIFY2(platforms == want.value(QStringLiteral("platforms")).toObject(), qPrintable(name));
        std::sort(keptChannels.begin(), keptChannels.end());
        // kept names every entry kept; a case of a whole manifest has none, and its channels are all
        // of them (docs/UPDATES.md section 14). QJsonObject keeps its keys sorted.
        QStringList wantKept;
        if (want.contains(QStringLiteral("kept"))) {
            for (const QJsonValue& channel : want.value(QStringLiteral("kept")).toArray()) {
                wantKept.append(channel.toString());
            }
        } else {
            wantKept = want.value(QStringLiteral("channels")).toObject().keys();
        }
        QVERIFY2(keptChannels == wantKept,
                 qPrintable(name + QStringLiteral(": kept ") + keptChannels.join(QLatin1Char(' '))));
        QStringList dropped;
        for (const QString& why : manifest.dropped) {
            dropped.append(why.section(QLatin1Char(':'), 0, 0));
        }
        std::sort(dropped.begin(), dropped.end());
        QVERIFY2(QJsonArray::fromStringList(dropped) == want.value(QStringLiteral("dropped")).toArray(),
                 qPrintable(name + QStringLiteral(": dropped ") + dropped.join(QLatin1Char(' '))));
        const QJsonObject channels = want.value(QStringLiteral("channels")).toObject();
        for (auto channel = channels.constBegin(); channel != channels.constEnd(); ++channel) {
            const QString platform = channel.key().section(QLatin1Char('/'), 0, 0);
            const QString key = channel.key().section(QLatin1Char('/'), 1);
            QVERIFY2(manifest.platforms.value(platform).channels.contains(key),
                     qPrintable(name + QStringLiteral(": ") + channel.key()));
            const QJsonObject got = summary(platform, manifest.platforms.value(platform).channels.value(key));
            QVERIFY2(got == channel.value().toObject(),
                     qPrintable(name + QStringLiteral(": ") + channel.key() + QStringLiteral(" ")
                                + QString::fromUtf8(QJsonDocument(got).toJson(QJsonDocument::Compact))));
        }
    }
}

void TestUpdatePolicy::putsAnInstallInTheBucketOfTheReference()
{
    const QJsonArray cases = all.value(QStringLiteral("buckets")).toArray();
    QVERIFY(cases.size() >= 10);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QCOMPARE(bucket(seedNamed(all, one.value(QStringLiteral("seed")).toString()),
                        one.value(QStringLiteral("platform")).toString(),
                        one.value(QStringLiteral("channel")).toString(),
                        one.value(QStringLiteral("axis")).toString()),
                 one.value(QStringLiteral("bucket")).toInt());
    }
    // A seed that is not 32 bytes puts nobody in a bucket.
    QCOMPARE(bucket(QByteArray(31, 'a'), QStringLiteral("linux"), QStringLiteral("deb"),
                    QStringLiteral("0.2.98")),
             -1);
}

void TestUpdatePolicy::picksTheNotesOfTheInterface()
{
    const QJsonArray cases = all.value(QStringLiteral("notes")).toArray();
    QVERIFY(cases.size() >= 10);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QMap<QString, QString> notes;
        const QJsonObject given = one.value(QStringLiteral("notes")).toObject();
        for (auto note = given.constBegin(); note != given.constEnd(); ++note) {
            notes.insert(note.key(), note.value().toString());
        }
        const QString language = one.value(QStringLiteral("language")).toString();
        const QString picked = pickNotes(notes, language);
        QCOMPARE(orNull(picked), one.value(QStringLiteral("expect")));
        QCOMPARE(orNull(notes.value(picked)), one.value(QStringLiteral("text")));
    }
}

void TestUpdatePolicy::decidesAsTheReference()
{
    const QJsonArray cases = all.value(QStringLiteral("decide")).toArray();
    QVERIFY(cases.size() >= 60);
    QSet<QString> whys;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        Manifest manifest;
        const QJsonValue text = one.value(QStringLiteral("manifest"));
        const bool hasManifest = !text.isNull() && read(text.toString().toUtf8(), manifest);
        Situation situation;
        situation.manifest = hasManifest ? &manifest : nullptr;
        const QJsonValue fetchedAt = one.value(QStringLiteral("fetchedAt"));
        situation.fetchedAt = fetchedAt.isNull() ? -1 : fetchedAt.toVariant().toLongLong();
        situation.now = one.value(QStringLiteral("now")).toVariant().toLongLong();
        situation.platform = one.value(QStringLiteral("platform")).toString();
        situation.channel = one.value(QStringLiteral("channel")).toString();
        situation.running = textOf(one.value(QStringLiteral("running")));
        const QJsonValue os = one.value(QStringLiteral("os"));
        situation.os = os.isNull() ? QString() : os.toString();
        situation.seed = seedNamed(all, one.value(QStringLiteral("seed")).toString());
        QCOMPARE(situation.seed.size(), 32);
        situation.highestSeen = textOf(one.value(QStringLiteral("highestSeen")));
        const QJsonObject later = one.value(QStringLiteral("laterUntil")).toObject();
        for (auto until = later.constBegin(); until != later.constEnd(); ++until) {
            situation.laterUntil.insert(until.key(), until.value().toVariant().toLongLong());
        }
        situation.shownThisSession = one.value(QStringLiteral("shownThisSession")).toBool();
        situation.busy = one.value(QStringLiteral("busy")).toBool();
        situation.manual = one.value(QStringLiteral("manual")).toBool();
        situation.store = storeNamed(one.value(QStringLiteral("store")).toString());

        const Decision decision = decide(situation);
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        QJsonObject got;
        got.insert(QStringLiteral("action"), actionName(decision.action));
        got.insert(QStringLiteral("kind"), orNull(decision.kind));
        got.insert(QStringLiteral("reason"), orNull(decision.reason));
        got.insert(QStringLiteral("why"), decision.why);
        QVERIFY2(got == expect,
                 qPrintable(name + QStringLiteral(": ")
                            + QString::fromUtf8(QJsonDocument(got).toJson(QJsonDocument::Compact))));
        whys.insert(decision.why);
    }
    // Every reason code of the contract is reached by some case.
    for (const char* why : {"no-manifest", "disabled", "platform-disabled", "no-channel", "no-entry",
                            "up-to-date", "older-than-seen", "os-too-old", "store-not-ready",
                            "required", "required-busy", "rollout", "busy", "manual", "session",
                            "later", "prompt"}) {
        QVERIFY2(whys.contains(QLatin1String(why)), why);
    }
}

void TestUpdatePolicy::remindsAfterTheClampedInterval()
{
    for (const QJsonValue& value : all.value(QStringLiteral("later")).toArray()) {
        const QJsonObject one = value.toObject();
        QCOMPARE(laterUntil(one.value(QStringLiteral("kind")).toString(),
                            one.value(QStringLiteral("remindHours")).toInt(),
                            one.value(QStringLiteral("now")).toVariant().toLongLong()),
                 one.value(QStringLiteral("until")).toVariant().toLongLong());
    }
}

QTEST_GUILESS_MAIN(TestUpdatePolicy)
#include "updatepolicy_test.moc"
