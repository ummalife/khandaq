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
#include <QMap>
#include <QString>
#include <QStringList>

/**
 * KHANDAQ (task 15): the update manifest of every platform, https://khandaq.org/downloads/
 * khandaq-update.json (docs/UPDATES.md), and whether the window of a new version shows.
 *
 * A port of tools/updates/update_reference.py, run against its vectors (update_vectors.json) by
 * test/net/updatepolicy_test.cpp: what the app keeps of a manifest whose signature verified, the
 * versions and builds it compares, the rollout bucket, the notes it shows, and decide. The
 * reader knows every platform, as the reference does, so that the one set of vectors holds for it;
 * the app looks only at its own platform and channel. Nothing here touches the network or the
 * settings.
 */
namespace UpdatePolicy {

/** The schema the manifest names; a file of another one is not read. */
constexpr char schema[] = "khandaq-update/2";
/** What its signature is made for: neither /1 (khandaq-desktop-update) nor a download
 * (khandaq-release). */
constexpr char signatureNameSpace[] = "khandaq-update";
constexpr int manifestLimit = 128 * 1024;
constexpr int signatureLimit = 4 * 1024;
constexpr qint64 serialLimit = (qint64{1} << 53) - 1;
constexpr qint64 buildLimit = 2100000000;
constexpr qint64 artifactLimit = qint64{1} << 30;
/** UTF-16 units, as QString counts them. */
constexpr int notesLimit = 500;
constexpr int detailLimit = 300;
/** The most hours a manifest may name; the app clamps further (remindSeconds). */
constexpr int remindLimit = 8760;
/** A minimum blocks only while the last verified fetch is at most this old... */
constexpr qint64 freshSeconds = 7 * 24 * 3600;
/** ...and not further ahead of the clock than this. */
constexpr qint64 skewSeconds = 300;

/**
 * A value on one platform's axis: a phone's build as major, a desktop version as its three parts,
 * a system version as up to three parts (an Android API level as major).
 */
struct Axis
{
    Axis() = default;
    Axis(quint32 major_, quint32 minor_, quint32 patch_)
        : major{major_}
        , minor{minor_}
        , patch{patch_}
    {}

    quint32 major = 0;
    quint32 minor = 0;
    quint32 patch = 0;
};

/** Negative, zero or positive as a is below, equal to or above b. */
int compare(const Axis& a, const Axis& b);

/** Android and iOS compare a build; the desktops a version. */
bool isPhone(const QString& platform);
/** "0.2.98": three decimal parts of at most nine digits, no leading zeros, nothing around. */
bool parseVersion(const QString& text, Axis& out);
/** A build as text (CFBundleVersion): digits without a leading zero, from 1 to buildLimit. */
bool parseBuild(const QString& text, Axis& out);
/** The running copy or a kept value on its platform's axis. */
bool parseAxis(const QString& platform, const QString& text, Axis& out);
/** "10840", "0.2.98": as the rollout bucket and the reminder spell it. */
QString axisText(const QString& platform, const Axis& axis);
/** A device's system: an API level on Android, "N[.N[.N]]" elsewhere. */
bool parseOs(const QString& platform, const QString& text, Axis& out);

struct Minimum
{
    Axis axis;
    /** "security" or "compatibility". */
    QString reason;
    /** Language to text, only those a window may show. */
    QMap<QString, QString> detail;
};

struct Entry
{
    Axis axis;
    QString version;
    QString released;
    /** "regular" or "important". */
    QString kind;
    int rollout = 0;
    int remindHours = 0;
    bool hasMinOs = false;
    Axis minOs;
    QMap<QString, QString> notes;
    QString notesUrl;
    /** The desktop channels: the download beside the manifest. */
    QString file;
    qint64 size = 0;
    /** 64 lower-case hex digits. */
    QString sha256;
    bool hasMinimum = false;
    Minimum minimum;
};

struct Platform
{
    bool enabled = false;
    /** By channel; only the channels this platform has. */
    QMap<QString, Entry> channels;
};

struct Manifest
{
    qint64 serial = 0;
    bool enabled = false;
    QMap<QString, Platform> platforms;
    /** "platform/channel: why" or "platform: why" for what was dropped, for the log. */
    QStringList dropped;
};

/** The channels of each platform, as the manifest names them. */
QStringList channelsOf(const QString& platform);
QStringList platforms();
/** The one file a desktop channel downloads; empty for the phones. */
QString fileFor(const QString& platform, const QString& channel);

/**
 * What the app keeps of manifest bytes whose signature verified; false for a file it refuses
 * whole (not UTF-8 JSON, another schema, no serial, enabled or platforms). A platform or an entry
 * that is not right is dropped alone; notes, a notes address or a minimum's detail that is not
 * right are passed over, and a minimum that is not right goes alone: none of these ever drops an
 * offer or blocks anyone.
 */
bool read(const QByteArray& json, Manifest& out);

/** A verified manifest is taken at or above the highest serial verified before (0 for none). */
bool serialOk(qint64 serial, qint64 highest);

/** 0 to 99 from the install's own 32 random bytes and the release; -1 for a seed of another
 * length. */
int bucket(const QByteArray& seed, const QString& platform, const QString& channel,
           const QString& axisText);

/** The notes language for an interface language: zh-Hans for simplified Chinese (zh, zh_CN,
 * zh-rCN, zh-Hans), nothing for traditional; else the base language ("ru" for "ru_RU"). */
QString notesLanguage(const QString& tag);
/** The language whose notes a window shows: the interface's, else English, else none (empty). */
QString pickNotes(const QMap<QString, QString>& notes, const QString& tag);

/** How long Later hides a version of kind, remindHours clamped: regular 24 to 720 hours,
 * important 8 to 168. */
qint64 remindSeconds(const QString& kind, int remindHours);
qint64 laterUntil(const QString& kind, int remindHours, qint64 now);
/** The last verified fetch is recent enough for a minimum to block. fetchedAt < 0: never. */
bool fresh(qint64 fetchedAt, qint64 now);

enum class Store
{
    /** Every channel but Google Play's, and Play when it cannot say. */
    Unknown,
    Available,
    NotAvailable,
};

enum class Action
{
    None,
    /** The settings and the band say a version is out; no window. */
    Badge,
    Prompt,
    /** A screen over the app with Update only. */
    Required,
};

struct Situation
{
    /** The verified manifest; null for none. */
    const Manifest* manifest = nullptr;
    /** When it was last fetched and verified, in seconds since the epoch; -1 for never. */
    qint64 fetchedAt = -1;
    qint64 now = 0;
    QString platform;
    /** Empty when this copy has no channel. */
    QString channel;
    /** The running version or build, as text. */
    QString running;
    /** The device's system; null for unknown. */
    QString os;
    QByteArray seed;
    /** The highest axis value a verified manifest has shown on this channel; empty for none. */
    QString highestSeen;
    /** Later, by the axis text of the version it was pressed for: until when, in seconds. */
    QMap<QString, qint64> laterUntil;
    bool shownThisSession = false;
    /** A call, a voice recording or a file transfer. */
    bool busy = false;
    /** The person pressed Check now. */
    bool manual = false;
    Store store = Store::Unknown;
};

struct Decision
{
    Action action = Action::None;
    /** "regular" or "important" for a badge or a prompt; empty otherwise. */
    QString kind;
    /** The minimum's reason for required and required-busy; empty otherwise. */
    QString reason;
    /** The reason code of docs/UPDATES.md section 7, for the tests and the log. */
    QString why;
};

/** What the app does now (docs/UPDATES.md section 7). */
Decision decide(const Situation& situation);

QString actionName(Action action);

} // namespace UpdatePolicy
