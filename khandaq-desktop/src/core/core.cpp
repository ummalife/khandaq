/*
    Copyright © 2013 by Maxim Biro <nurupo.contributions@gmail.com>
    Copyright © 2014-2019 by The qTox Project Contributors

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

#include "core.h"
#include "coreav.h"
#include "corefile.h"

#include "src/core/coreext.h"
#include "src/core/dhtserver.h"
#include "src/core/icoresettings.h"
#include "src/core/msgv3.h"
#include "src/core/toxlogger.h"
#include "src/core/networkdiagnostics.h"
#include "src/core/reconnectbackoff.h"
#include "src/core/toxoptions.h"
#include "src/core/toxstring.h"
#include "src/core/khandaqlimits.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/air/airwake.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgroupfilerepair.h"
#include "src/model/air/airgroupleave.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airbegintail.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airautodelete.h"
#include "src/model/air/airwrittentime.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/groupinvite.h"
#include "src/model/names/namerules.h"
#include "src/model/status.h"
#include "src/model/ibootstraplistgenerator.h"
#include "src/persistence/profile.h"
#include "util/strongtype.h"
#include "util/compatiblerecursivemutex.h"
#include "util/toxcoreerrorparser.h"

#include <QCoreApplication>
#include <QDateTime>
#include <array>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QFutureWatcher>
#include <QHash>
#include <QHostAddress>
#include <QHostInfo>
#include <QVector>
#include <QList>
#include <QNetworkConfigurationManager>
#include <QRandomGenerator>
#include <QRegularExpression>
#include <QSet>
#include <QString>
#include <QStringBuilder>
#include <QStandardPaths>
#include <QThreadPool>
#include <QPointer>
#include <QtConcurrent/QtConcurrentRun>

#include <tox/tox.h>

#include <algorithm>
#include <cassert>
#include <chrono>
#include <limits>
#include <memory>
#include <unordered_map>
#include <unordered_set>
#include <vector>

const QString Core::TOX_EXT = ".tox";

#define ASSERT_CORE_THREAD assert(QThread::currentThread() == coreThread.get())

namespace {

QByteArray parseGroupChatIdHex(const QString& hexInput)
{
    QString hex = hexInput;
    hex.remove(QRegularExpression(QStringLiteral(R"(\s)")));
    hex.remove(QRegularExpression(QStringLiteral(R"([^a-fA-F0-9])")));
    if (hex.size() != TOX_GROUP_CHAT_ID_SIZE * 2) {
        return {};
    }
    const QByteArray bytes = QByteArray::fromHex(hex.toLatin1());
    if (bytes.size() != TOX_GROUP_CHAT_ID_SIZE) {
        return {};
    }
    return bytes;
}

// QA live F11: the clock of the leaves that wait for their notice, which a change of the wall
// clock does not move.
qint64 monotonicMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

// KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 23): a wake starts this long after its first sign,
// the time changeNetwork holds a second start over back.
constexpr int wakeDelayMs = 2000;

// KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 16): a pass learns the keys of at most this many of
// the relays toxcore drops at once, several times the relays of a node list. toxcore counts those
// beyond, which then do not rest: the passes take them for relays that dropped (rule 12).
constexpr uint32_t droppedRelaysKnown = 64;

// 0.2.56: while files go into groups, the loop turns this often, as for the files of a friend
// (CoreFile::corefileIterationInterval), and their progress is told this often.
constexpr unsigned groupFileTurnMs = 10;
constexpr qint64 groupFileProgressMs = 250;
// 0.2.57: a file whose chunks all went is kept so long, and so many of them, for the members that
// ask for chunks they missed. So many resends wait at most; one whose member toxcore takes nothing
// from tries again this often, and ends after this long: by then toxcore dropped the member. The
// files that come are looked at this often (Core::checkGroupFileArrivals).
constexpr qint64 sentGroupFileKeepMs = 10 * 60 * 1000;
constexpr int sentGroupFilesKept = 32;
constexpr int groupFileResendsKept = 16;
constexpr qint64 groupFileResendRetryMs = 250;
constexpr qint64 groupFileResendRefusedMs = 75 * 1000;
constexpr qint64 groupFileArrivalsCheckMs = 500;

// The chat id of the group with this number; empty when toxcore has no group with it.
QByteArray groupChatId(const Tox* tox, uint32_t groupNumber)
{
    QByteArray chatId(TOX_GROUP_CHAT_ID_SIZE, '\0');
    uint8_t* const data = reinterpret_cast<uint8_t*>(chatId.data());
    Tox_Err_Group_State_Queries error;
    if (!tox_group_get_chat_id(tox, groupNumber, data, &error)) {
        return {};
    }
    return chatId;
}

/**
 * 0.2.56: whether the group has its shared state, whose name is never empty: a group joined by its
 * ID, or by an invitation, has none until a member gave it.
 */
bool groupSynced(const Tox* tox, uint32_t groupNumber)
{
    Tox_Err_Group_State_Queries error;
    const size_t size = tox_group_get_name_size(tox, groupNumber, &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK && size > 0;
}

/**
 * KHANDAQ (parity GRP-05): the password toxcore has for the group: of its shared state, or what it
 * was joined with. Never logged.
 */
QByteArray groupPassword(const Tox* tox, uint32_t groupNumber)
{
    Tox_Err_Group_State_Queries error;
    const size_t size = tox_group_get_password_size(tox, groupNumber, &error);
    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK || size == 0
        || size > TOX_GROUP_MAX_PASSWORD_SIZE) {
        return {};
    }
    QByteArray password(static_cast<int>(size), '\0');
    if (!tox_group_get_password(tox, groupNumber, reinterpret_cast<uint8_t*>(password.data()),
                                &error)) {
        return {};
    }
    return password;
}

/** The bytes as toxcore takes a password: no pointer for none. */
const uint8_t* passwordData(const QByteArray& password)
{
    return password.isEmpty() ? nullptr : reinterpret_cast<const uint8_t*>(password.constData());
}

Air::GroupRefusal groupRefusal(Tox_Group_Join_Fail failType)
{
    switch (failType) {
    case TOX_GROUP_JOIN_FAIL_PEER_LIMIT:
        return Air::GroupRefusal::PeerLimit;
    case TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD:
        return Air::GroupRefusal::InvalidPassword;
    case TOX_GROUP_JOIN_FAIL_UNKNOWN:
        break;
    }
    return Air::GroupRefusal::Unknown;
}

/**
 * KHANDAQ (beta feedback 2026-11-22): whether toxcore holds the name of ours it was given in a
 * group. It does at FAIL_SEND too, and tells the name to the members as they connect.
 */
bool groupSelfNameHeld(Tox_Err_Group_Self_Name_Set err)
{
    return err == TOX_ERR_GROUP_SELF_NAME_SET_OK || err == TOX_ERR_GROUP_SELF_NAME_SET_FAIL_SEND;
}

/**
 * KHANDAQ (29.11.2026, rule 8): the threads the names of a node list are looked up on, as many at
 * once as QHostInfo::lookupHost runs. A lookup the network does not answer holds its thread until
 * the system gives up, so they keep off the global pool, which the camera and the media of the
 * chats run on. As Qt does for its own lookups, the application waits for those under way as it
 * goes: they write to the cache of QHostInfo, which goes after it. KHANDAQ (29.11.2026, review):
 * those still queued are dropped first, or with no answer from the network the application would
 * wait for each twenty of them in turn. The pool lives as long as the process.
 */
QThreadPool* hostLookups()
{
    static QThreadPool* const pool = [] {
        auto* const lookups = new QThreadPool;
        lookups->setMaxThreadCount(20);
        if (QCoreApplication* const app = QCoreApplication::instance()) {
            QObject::connect(app, &QObject::destroyed, [lookups]() {
                lookups->clear();
                lookups->waitForDone();
            });
        }
        return lookups;
    }();
    return pool;
}

// Defined with the friend-assisted join below.
void forgetFriendAssistedJoin(const QByteArray& chatId);
// Defined with the files of groups below.
void ngcForgetFiles();

} // namespace

Core::Core(QThread* coreThread_, IBootstrapListGenerator& bootstrapListGenerator_, const ICoreSettings& settings_)
    : tox(nullptr)
    , toxTimer{new QTimer{this}}
    , wakeTimer{new QTimer{this}}
    , coreThread(coreThread_)
    , bootstrapListGenerator(bootstrapListGenerator_)
    , settings(settings_)
{
    assert(toxTimer);
    // need to migrate Settings and History if this changes
    assert(ToxPk::size == tox_public_key_size());
    assert(GroupId::size == TOX_GROUP_CHAT_ID_SIZE);
    assert(ToxId::size == tox_address_size());
    toxTimer->setSingleShot(true);
    connect(toxTimer, &QTimer::timeout, this, &Core::process);
    connect(coreThread_, &QThread::finished, toxTimer, &QTimer::stop);
    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 23): the wake waits on the thread of the node,
    // which it moves to with it, and a node that stopped has none.
    wakeTimer->setSingleShot(true);
    connect(wakeTimer, &QTimer::timeout, this, &Core::resumeAfterSleep);
    connect(coreThread_, &QThread::finished, wakeTimer, &QTimer::stop);
}

Core::~Core()
{
    /*
     * First stop the thread to stop the timer and avoid Core emitting callbacks
     * into an already destructed CoreAV.
     */
    stop();

    // KHANDAQ (task 14, desktop part 2): the reads of our v2 files for their hash stop, and are
    // waited for: one that ends reads the core under its lock.
    groupFileHashStop->store(true);
    QVector<QFuture<void>> hashing;
    {
        QMutexLocker ml{&coreLoopLock};
        hashing = groupFileHashJobs;
        groupFileHashJobs.clear();
    }
    for (QFuture<void>& job : hashing) {
        job.waitForFinished();
    }

    // KHANDAQ (0.2.57, review): what this file keeps of group files was one for every profile of
    // the process; it is this profile's, and goes with its core.
    ngcForgetFiles();
    tox.reset();
}

/**
 * @brief Registers all toxcore callbacks
 * @param tox Tox instance to register the callbacks on
 */
void Core::registerCallbacks(Tox* tox)
{
    tox_callback_friend_request(tox, onFriendRequest);
    tox_callback_friend_message(tox, onFriendMessage);
    tox_callback_friend_name(tox, onFriendNameChange);
    tox_callback_friend_typing(tox, onFriendTypingChange);
    tox_callback_friend_status_message(tox, onStatusMessageChanged);
    tox_callback_friend_status(tox, onUserStatusChanged);
    tox_callback_friend_connection_status(tox, onConnectionStatusChanged);
    tox_callback_friend_read_receipt(tox, onReadReceiptCallback);
    tox_callback_group_invite(tox, onGroupInvite);
    tox_callback_group_message(tox, onGroupMessage);
    tox_callback_group_peer_join(tox, onGroupPeerJoin);
    tox_callback_group_peer_exit(tox, onGroupPeerExit);
    tox_callback_group_peer_name(tox, onGroupPeerNameChange);
    tox_callback_group_topic(tox, onGroupTopicChange);
    tox_callback_group_self_join(tox, onGroupSelfJoin);
    tox_callback_group_moderation(tox, onGroupModeration);
    tox_callback_group_voice_state(tox, onGroupVoiceState);
    tox_callback_group_privacy_state(tox, onGroupPrivacyState);
    tox_callback_group_topic_lock(tox, onGroupTopicLock);
    tox_callback_group_peer_limit(tox, onGroupPeerLimit);
    tox_callback_group_password(tox, onGroupPassword);
    tox_callback_group_private_message(tox, onGroupPrivateMessage);
    tox_callback_group_join_fail(tox, onGroupJoinFail);
    tox_callback_group_custom_packet(tox, onGroupCustomPacket);
    tox_callback_group_custom_private_packet(tox, onGroupCustomPrivatePacket);
    tox_callback_friend_lossless_packet(tox, onLosslessPacket);
}

/**
 * @brief Factory method for the Core object
 * @param savedata empty if new profile or saved data else
 * @param settings Settings specific to Core
 * @return nullptr or a Core object ready to start
 */
ToxCorePtr Core::makeToxCore(const QByteArray& savedata, const ICoreSettings& settings,
                             IBootstrapListGenerator& bootstrapNodes, ToxCoreErrors* err)
{
    QThread* thread = new QThread();
    if (thread == nullptr) {
        qCritical() << "Could not allocate Core thread";
        return {};
    }
    thread->setObjectName("qTox Core");

    auto toxOptions = ToxOptions::makeToxOptions(savedata, settings);
    if (toxOptions == nullptr) {
        qCritical() << "Could not allocate ToxOptions data structure";
        if (err) {
            *err = ToxCoreErrors::ERROR_ALLOC;
        }
        return {};
    }

    ToxCorePtr core(new Core(thread, bootstrapNodes, settings));
    if (core == nullptr) {
        if (err) {
            *err = ToxCoreErrors::ERROR_ALLOC;
        }
        return {};
    }

    Tox_Err_New tox_err;
    core->tox = ToxPtr(tox_new(*toxOptions, &tox_err));

    switch (tox_err) {
    case TOX_ERR_NEW_OK:
        break;

    case TOX_ERR_NEW_LOAD_BAD_FORMAT:
        // KHANDAQ (redesign E20): a save toxcore cannot parse is a damaged file; qTox reported it
        // as a bad proxy, which sent the person to the network settings.
        qCritical() << "Failed to parse Tox save data";
        if (err) {
            *err = ToxCoreErrors::INVALID_SAVE;
        }
        return {};

    case TOX_ERR_NEW_PORT_ALLOC:
        if (toxOptions->getIPv6Enabled()) {
            toxOptions->setIPv6Enabled(false);
            core->tox = ToxPtr(tox_new(*toxOptions, &tox_err));
            if (tox_err == TOX_ERR_NEW_OK) {
                qWarning() << "Core failed to start with IPv6, falling back to IPv4. LAN discovery "
                              "may not work properly.";
                break;
            }
        }

        qCritical() << "Can't to bind the port";
        if (err) {
            *err = ToxCoreErrors::FAILED_TO_START;
        }
        return {};

    case TOX_ERR_NEW_PROXY_BAD_HOST:
    case TOX_ERR_NEW_PROXY_BAD_PORT:
    case TOX_ERR_NEW_PROXY_BAD_TYPE:
        qCritical() << "Bad proxy, error code:" << tox_err;
        if (err) {
            *err = ToxCoreErrors::BAD_PROXY;
        }
        return {};

    case TOX_ERR_NEW_PROXY_NOT_FOUND:
        qCritical() << "Proxy not found";
        if (err) {
            *err = ToxCoreErrors::BAD_PROXY;
        }
        return {};

    case TOX_ERR_NEW_LOAD_ENCRYPTED:
        qCritical() << "Attempted to load encrypted Tox save data";
        if (err) {
            *err = ToxCoreErrors::INVALID_SAVE;
        }
        return {};

    case TOX_ERR_NEW_MALLOC:
        qCritical() << "Memory allocation failed";
        if (err) {
            *err = ToxCoreErrors::ERROR_ALLOC;
        }
        return {};

    case TOX_ERR_NEW_NULL:
        qCritical() << "A parameter was null";
        if (err) {
            *err = ToxCoreErrors::FAILED_TO_START;
        }
        return {};

    default:
        qCritical() << "Toxcore failed to start, unknown error code:" << tox_err;
        if (err) {
            *err = ToxCoreErrors::FAILED_TO_START;
        }
        return {};
    }

    // tox should be valid by now
    assert(core->tox != nullptr);
    // Without the IPv6 the port could not be bound with, IPv6 addresses are of no use.
    core->toxIpv6 = toxOptions->getIPv6Enabled();
    // KHANDAQ (28.11.2026, C10): as toxcore runs, for "Copy diagnostics": a proxy forces TCP only.
    core->toxUdp = tox_options_get_udp_enabled(*toxOptions);
    switch (tox_options_get_proxy_type(*toxOptions)) {
    case TOX_PROXY_TYPE_HTTP:
        core->toxProxy = QStringLiteral("http");
        break;
    case TOX_PROXY_TYPE_SOCKS5:
        core->toxProxy = QStringLiteral("socks5");
        break;
    case TOX_PROXY_TYPE_NONE:
        core->toxProxy = QStringLiteral("none");
        break;
    }
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, "Copy diagnostics" names the type set and the field at fault.
    core->networkHeld = toxOptions->heldFor();
    if (core->networkHeld != ToxOptions::ProxyFault::None) {
        core->toxProxy = (settings.getProxyType() == ICoreSettings::ProxyType::ptHTTP ? QStringLiteral("http")
                                                                                      : QStringLiteral("socks5"))
                         + QStringLiteral(" held=") + ToxOptions::faultName(core->networkHeld);
    }

    // create CoreFile
    core->file = CoreFile::makeCoreFile(core.get(), core->tox.get(), core->coreLoopLock);
    if (!core->file) {
        qCritical() << "CoreFile failed to start";
        if (err) {
            *err = ToxCoreErrors::FAILED_TO_START;
        }
        return {};
    }

    core->ext = CoreExt::makeCoreExt(core->tox.get());
    connect(core.get(), &Core::friendStatusChanged, core->ext.get(), &CoreExt::onFriendStatusChanged);

    registerCallbacks(core->tox.get());

    // connect the thread with the Core
    connect(thread, &QThread::started, core.get(), &Core::onStarted);
    core->moveToThread(thread);

    // when leaving this function 'core' should be ready for it's start() action or
    // a nullptr
    return core;
}

void Core::onStarted()
{
    ASSERT_CORE_THREAD;

    // One time initialization stuff
    QString name = getUsername();
    if (!name.isEmpty()) {
        emit usernameSet(name);
    }

    QString msg = getStatusMessage();
    if (!msg.isEmpty()) {
        emit statusMessageSet(msg);
    }

    ToxId id = getSelfId();
    // Id comes from toxcore, must be valid
    assert(id.isValid());
    emit idSet(id);

    loadFriends();
    loadGroups();

    networkManager = new QNetworkConfigurationManager();
    connect(networkManager, &QNetworkConfigurationManager::onlineStateChanged, this,
            &Core::onOnlineStateChanged);
#if QT_VERSION >= QT_VERSION_CHECK(5, 2, 0)
    connect(networkManager, &QNetworkConfigurationManager::configurationChanged, this,
            &Core::onNetworkConfigurationChanged);
#endif

    // The first turn of the loop asks the bootstrap nodes, the burst among them.
    process(); // starts its own timer
}

/**
 * @brief Starts toxcore and it's event loop, can be called from any thread
 */
void Core::start()
{
    coreThread->start();
}

void Core::stop()
{
    coreThread->exit(0);
    coreThread->wait();
}

void Core::setRoutes(NetworkLook::SourceToward sourceToward)
{
    assert(!coreThread->isRunning());
    networkLook = NetworkLook(std::move(sourceToward));
}

void Core::setRelayStalls(RelayStalls stalls)
{
    assert(!coreThread->isRunning());
    assert(stalls.drop && stalls.forget);
    relayStalls = std::move(stalls);
}

const CoreAV* Core::getAv() const
{
    return av;
}

CoreAV* Core::getAv()
{
    return av;
}

void Core::setAv(CoreAV *coreAv)
{
    av = coreAv;
}

CoreFile* Core::getCoreFile() const
{
    return file.get();
}

Tox* Core::getTox() const
{
    return tox.get();
}

CompatibleRecursiveMutex &Core::getCoreLoopLock() const
{
    return coreLoopLock;
}

const CoreExt* Core::getExt() const
{
    return ext.get();
}

CoreExt* Core::getExt()
{
    return ext.get();
}

/**
 * @brief Processes toxcore events and ensure we stay connected, called by its own timer
 */
void Core::process()
{
    QMutexLocker ml{&coreLoopLock};

    ASSERT_CORE_THREAD;

    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, the loop does not run: the state of the node is said once,
    // offline, and the timer is not started again.
    if (networkHeld != ToxOptions::ProxyFault::None) {
        checkConnection();
        return;
    }

    // QA live F11: our leaves whose notice had its time; toxcore lets go of the groups in the
    // tox_iterate right below.
    for (const Air::PendingGroupLeaves::Leave& leave : pendingGroupLeaves.takeDue(monotonicMs())) {
        leaveRecordedGroup(leave, "due");
    }
    iterateTox();
    // 0.2.57: the files of the friends that came back are offered to them again, a moment later.
    getCoreFile()->process(monotonicMs());
    // 0.2.56: once toxcore has read the acknowledgements of those before.
    sendGroupFileChunks();
    // 0.2.57: the files that come, whose chunks stopped, ask for them again.
    if (monotonicMs() - groupFileArrivalsCheckedMs >= groupFileArrivalsCheckMs) {
        groupFileArrivalsCheckedMs = monotonicMs();
        checkGroupFileArrivals(groupFileArrivalsCheckedMs);
    }
    ext->process();
    maintainGroups();

#ifdef DEBUG
    // we want to see the debug messages immediately
    fflush(stdout);
#endif

    // KHANDAQ (redesign E4): offline, the nodes are asked again every 15 seconds, give or take
    // 30 % since 28.11.2026. qTox counted loop turns instead and asked every 1.2 seconds or so,
    // resolving the names of the bootstrap nodes on this thread each time.
    const bool reached = checkConnection();
    watchRestrictedNetwork(reached);
    if (reached) {
        ReconnectBackoff::instance().reset();
    } else if (restrictedMode.slow(monotonicMs())) {
        // KHANDAQ (28.11.2026, C5): a network that let nothing through for 3 minutes is asked
        // every 2 to 5 minutes, with the fast set only (bootstrapDht).
        if (restrictedMode.slowPassDue(monotonicMs())) {
            ReconnectBackoff::instance().noteAttempt(QStringLiteral("restricted_slow"), false);
            bootstrapDht(QStringLiteral("restricted"));
        }
    } else if (!bootstrapClock.isValid() || bootstrapClock.elapsed() >= nextBootstrapMs) {
        const bool first = !bootstrapClock.isValid();
        ReconnectBackoff::instance().noteAttempt(QStringLiteral("offline_periodic"), false);
        NetworkDiagnostics::logEvent(QStringLiteral("bootstrap_dht"),
                                     QStringLiteral("attempt=%1").arg(ReconnectBackoff::instance().currentAttempt()));
        bootstrapDht(first ? QStringLiteral("start") : QStringLiteral("offline"));
    }
    countRelays();

    unsigned sleeptime =
        qMin(tox_iteration_interval(tox.get()), getCoreFile()->corefileIterationInterval());
    // Not while every group with a file waits for a member: nothing of them can go. While the
    // pace holds the next packet back, the loop sleeps until it may go, or as toxcore asks. The
    // pace of the relays counts even for a packet to no member over a relay: that costs it a turn
    // of toxcore's at most.
    Air::GroupFileQueue::Packet nextGroupFilePacket;
    const qint64 nowMs = monotonicMs();
    const bool sendingGroupFiles =
        groupFileQueue.next(&nextGroupFilePacket, nowMs) || nextGroupFileResend(nowMs) >= 0;
    groupFilesMoving.store(sendingGroupFiles || receivingGroupFiles(), std::memory_order_relaxed);
    if (sendingGroupFiles) {
        const qint64 paceMs = qMax(groupFilePace.msUntilReady(nowMs),
                                   groupFileRelayPace.msUntilReady(nowMs));
        const qint64 turnMs = qMax<qint64>(groupFileTurnMs, paceMs);
        sleeptime = static_cast<unsigned>(qMin<qint64>(sleeptime, turnMs));
    }
    toxTimer->start(sleeptime);
}

/**
 * @brief tox_iterate, after which toxcore has let go of the groups we left before it (QA live F11).
 *
 * toxcore deletes a group we left in the next tox_iterate, and calls back for it until then: those
 * callbacks are ignored (ignoresGroup). Only then is the save asked for, as the save holds every
 * group toxcore still has, and only after it the profile stops keeping the chat id.
 * A group left during the tox_iterate, by a callback, is deleted by the next one, and so the joins
 * that wait are run after it. Called with coreLoopLock held.
 */
void Core::iterateTox()
{
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): toxcore's first turn connects to the relays of the save.
    if (networkHeld != ToxOptions::ProxyFault::None) {
        return;
    }
    const QHash<int, QByteArray> exited = exitingGroups;
    std::vector<std::function<void()>> joins;
    joins.swap(joinsAfterGroupLeaves);

    tox_iterate(tox.get(), this);

    if (!exited.isEmpty()) {
        bool kept = false;
        for (auto it = exited.constBegin(); it != exited.constEnd(); ++it) {
            exitingGroups.remove(it.key());
            kept = kept || !it.value().isEmpty();
        }
        emit saveRequest();
        if (kept) {
            emit pendingGroupLeavesChanged(getPendingGroupLeaves());
        }
    }
    for (const std::function<void()>& join : joins) {
        join();
    }
}

bool Core::checkConnection()
{
    ASSERT_CORE_THREAD;
    auto selfConnection = tox_self_get_connection_status(tox.get());
    QString connectionName;
    bool toxConnected = false;
    switch (selfConnection)
    {
        case TOX_CONNECTION_NONE:
            toxConnected = false;
            break;
        case TOX_CONNECTION_TCP:
            toxConnected = true;
            connectionName = "a TCP relay";
            break;
        case TOX_CONNECTION_UDP:
            toxConnected = true;
            connectionName = "the UDP DHT";
            break;
        qWarning() << "tox_self_get_connection_status returned unknown enum!";
    }

    if (toxConnected && !isConnected) {
        qDebug().noquote() << "Connected to" << connectionName;
        emit connected();
    } else if (!toxConnected && isConnected) {
        qDebug() << "Disconnected from the DHT";
        // The next ask comes after the usual pause: toxcore tries the nodes it knows meanwhile.
        bootstrapClock.start();
        nextBootstrapMs =
            BootstrapPlanner::nextPassMs(QRandomGenerator::global()->generateDouble());
        emit disconnected();
    }

    if (selfLinkSinceMs < 0 || toxConnected != isConnected) {
        selfLinkSinceMs = QDateTime::currentMSecsSinceEpoch();
    }
    if (toxConnected != isConnected) {
        // KHANDAQ (UX-1, 03.12.2026): our files that go into groups wait for our node, then for the
        // members it confirms (groupFileMembers).
        const qint64 nowMs = monotonicMs();
        if (toxConnected) {
            selfBackMs = nowMs;
        }
        for (Air::NodeReturn& back : groupFileReturns) {
            back.setOnline(toxConnected, nowMs);
        }
    }
    isConnected = toxConnected;
    const int connection = static_cast<int>(selfConnection);
    if (connection != lastSelfConnection) {
        lastSelfConnection = connection;
        emit selfLinkChanged(connection);
    }
    return toxConnected;
}

void Core::onNetworkConfigurationChanged()
{
    ASSERT_CORE_THREAD;
    // KHANDAQ (28.11.2026, C10): as every other pass, with the loop held: the window reads what
    // the passes leave (networkDiagnostics).
    QMutexLocker ml{&coreLoopLock};
    // KHANDAQ (28.11.2026, liveness rule 13): Qt tells of every configuration that changes, of a
    // virtual machine or a VPN too: only another network starts the passes over (NetworkLook).
    if (lookAtSystemNetwork()) {
        changeNetwork(QStringLiteral("another network"));
        return;
    }
    const qint64 now = monotonicMs();
    if (lastPlainPassMs >= 0 && now - lastPlainPassMs < 500) {
        return;
    }
    lastPlainPassMs = now;
    bootstrapDht(QStringLiteral("network_config"));
}

void Core::onOnlineStateChanged(bool online)
{
    ASSERT_CORE_THREAD;
    QMutexLocker ml{&coreLoopLock};
    // KHANDAQ (28.11.2026, liveness rule 13): coming online is coming to a network, another one
    // whatever its addresses: two hotspots can hand out the same.
    const bool another = lookAtSystemNetwork();
    if (online || another) {
        changeNetwork(online ? QStringLiteral("online") : QStringLiteral("another network"));
    }
}

void Core::changeNetwork(const QString& detail)
{
    const qint64 now = monotonicMs();
    // What the network before let through says nothing of this one: it gets its own 3 minutes,
    // at full speed, and the names of the node list are looked up on it again (rule 8).
    restrictedMode.resume(RestrictedNetworkMode::Resume::NetworkChange, now);
    bootstrapHosts.forget();
    NetworkDiagnostics::logEvent(QStringLiteral("network_changed"), detail);
    // Qt often tells of one change by more than one signal, and a wake often comes with one: one
    // start over at a time.
    if (lastChangePassMs >= 0 && now - lastChangePassMs < 2000) {
        return;
    }
    lastChangePassMs = now;
    ReconnectBackoff::instance().noteAttempt(QStringLiteral("network_change"), true);
    // The relays that failed did so on the network before, and the handshakes on their way went
    // with it (liveness rule 13).
    startPassesOver(now, true);
    // While the node stays offline, the next attempt comes after the usual pause (bootstrapDht
    // starts it again).
    bootstrapDht(QStringLiteral("network_change"));
}

void Core::reconnect()
{
    ASSERT_CORE_THREAD;
    QMutexLocker ml{&coreLoopLock};

    const qint64 now = monotonicMs();
    // KHANDAQ (28.11.2026, C5 and liveness rule 13): asked for by the person, every time: at full
    // speed, on a restricted network too, and the passes and the backoff start over.
    restrictedMode.resume(RestrictedNetworkMode::Resume::Manual, now);
    startPassesOver(now, false);
    ReconnectBackoff::instance().noteAttempt(QStringLiteral("manual"), true);
    NetworkDiagnostics::logEvent(QStringLiteral("reconnect_manual"),
                                 QStringLiteral("asked for in Settings"));
    // Pressed again and again, the button would stack passes: one every two seconds is enough. A
    // change of network or a wake holds nothing back here.
    if (lastManualPassMs >= 0 && now - lastManualPassMs < 2000) {
        return;
    }
    lastManualPassMs = now;
    bootstrapDht(QStringLiteral("manual"));
}

void Core::startPassesOver(qint64 nowMs, bool newNetwork)
{
    ASSERT_CORE_THREAD;
    bootstrapPlanner.startOver(nowMs, newNetwork);
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 19): another network or a sleep breaks every
    // socket at once, which says nothing of any relay, and Connect again starts over in full:
    // toxcore forgets every stall, counts none for 60 s and pings the connected relays at its next
    // turn.
    relayStalls.forget(tox.get());
}

void Core::systemWoke()
{
    ASSERT_CORE_THREAD;
    QMutexLocker ml{&coreLoopLock};
    noteWake(QStringLiteral("system"), QDateTime::currentMSecsSinceEpoch());
}

void Core::noteWake(const QString& source, qint64 wallMs)
{
    if (!wakeWatch.woke(wallMs)) {
        NetworkDiagnostics::logEvent(QStringLiteral("wake"),
                                     QStringLiteral("from=%1 same_wake").arg(source));
        return;
    }
    wakeSignMs = monotonicMs();
    NetworkDiagnostics::logEvent(
        QStringLiteral("wake"),
        QStringLiteral("from=%1 starts_in_ms=%2").arg(source).arg(wakeDelayMs));
    wakeTimer->start(wakeDelayMs);
}

void Core::watchRestrictedNetwork(bool reached)
{
    // KHANDAQ (29.11.2026, C11): a gap of the loop is a wake, the window in front or not.
    const qint64 wallMs = QDateTime::currentMSecsSinceEpoch();
    if (wakeWatch.turn(wallMs)) {
        noteWake(QStringLiteral("gap"), wallMs);
    }
    // Online, the network lets the node through whatever it is: it is looked at offline only.
    constexpr qint64 lookEveryMs = 5000;
    if (!reached
        && (!systemNetworkChecked.isValid() || systemNetworkChecked.elapsed() >= lookEveryMs)
        && lookAtSystemNetwork()) {
        // KHANDAQ (28.11.2026, liveness rule 13): Qt does not tell of every change of network.
        changeNetwork(QStringLiteral("another network"));
    }
    // KHANDAQ (28.11.2026, liveness rule 14): through a proxy the mode stays off.
    if (!restrictedMode.update(systemNetwork, reached, monotonicMs(),
                               toxProxy != QLatin1String("none"))) {
        return;
    }
    const bool restricted = restrictedMode.restricted();
    const QString episode = QStringLiteral("on episode=%1").arg(restrictedMode.episodes());
    NetworkDiagnostics::logEvent(QStringLiteral("restricted_network"),
                                 restricted ? episode : QStringLiteral("off"));
    emit restrictedChanged(restricted);
}

bool Core::lookAtSystemNetwork()
{
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): the look opens a UDP socket toward the nodes, and every change of
    // network it finds starts the passes over: neither while held.
    if (networkHeld != ToxOptions::ProxyFault::None) {
        return false;
    }
    systemNetworkChecked.start();
    // KHANDAQ (29.11.2026): the list as it comes, toward its IP literals alone, never toward what a
    // name stands for (passNodes): a change of network forgets that (rule 8), and the look would
    // ask other nodes until a lookup found it again, another network each time.
    const bool another = networkLook.look(bootstrapListGenerator.getBootstrapNodes());
    systemNetwork = networkLook.network();
    const bool ipv6Only = networkLook.ipv6Only();
    if (ipv6Only != systemIpv6Only) {
        systemIpv6Only = ipv6Only;
        NetworkDiagnostics::logEvent(QStringLiteral("ipv6_only"),
                                     ipv6Only ? QStringLiteral("yes") : QStringLiteral("no"));
    }
    if (another && !systemNetwork) {
        // The network went: the one that comes starts the passes over.
        restrictedMode.resume(RestrictedNetworkMode::Resume::NetworkChange, monotonicMs());
        NetworkDiagnostics::logEvent(QStringLiteral("network_changed"),
                                     QStringLiteral("no network"));
    }
    return another && systemNetwork;
}

bool Core::ipv6OnlyPasses() const
{
    return systemIpv6Only && toxIpv6 && toxProxy == QLatin1String("none");
}

void Core::resumeAfterSleep()
{
    ASSERT_CORE_THREAD;
    QMutexLocker ml{&coreLoopLock};
    // A wake often comes with another network, which then started over after the sleep. One that
    // comes after the wake is not held back: it starts over in full (changeNetwork).
    if (lastChangePassMs >= 0 && lastChangePassMs >= wakeSignMs) {
        NetworkDiagnostics::logEvent(QStringLiteral("wake"),
                                     QStringLiteral("gave_way to=network_change"));
        return;
    }
    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 21): the computer often woke on another
    // network, and on Linux and macOS toxcore's clock did not count the sleep. Every time, not once
    // per 5 minutes as a wake of the phones (BootstrapPlanner::wake): online, a pass adds no relay
    // beside three connected ones (rule 10). The episodes and the update check stay as they are.
    const qint64 now = monotonicMs();
    const bool another = lookAtSystemNetwork();
    restrictedMode.resume(RestrictedNetworkMode::Resume::NetworkChange, now);
    bootstrapHosts.forget();
    const QLatin1String network(!systemNetwork ? "none" : (another ? "another" : "same"));
    NetworkDiagnostics::logEvent(QStringLiteral("wake"),
                                 QStringLiteral("start_over network=%1").arg(network));
    ReconnectBackoff::instance().noteAttempt(QStringLiteral("wake"), true);
    startPassesOver(now, true);
    bootstrapDht(QStringLiteral("wake"));
}

void Core::countRelays()
{
    ASSERT_CORE_THREAD;
    constexpr qint64 countEveryMs = 5000;
    if (relaysCounted.isValid() && relaysCounted.elapsed() < countEveryMs) {
        return;
    }
    relaysCounted.start();
    // The report of this fork (tox.h): a buffer of that size, cleared to zero bytes.
    QByteArray report(NetworkDiagnostics::relayReportSize, '\0');
    tox_get_all_tcp_relays(tox.get(), report.data());
    const int relays = NetworkDiagnostics::relayCount(report);
    lastGroupRelays = NetworkDiagnostics::groupRelayCount(report);
    if (relays != lastRelays) {
        lastRelays = relays;
        emit relaysChanged(relays);
    }
}

ToxOptions::ProxyFault Core::networkHeldFor() const
{
    return networkHeld;
}

NetworkDiagnostics::Diagnostics Core::networkDiagnostics() const
{
    QMutexLocker ml{&coreLoopLock};
    NetworkDiagnostics::Diagnostics now = NetworkDiagnostics::describeApp();
    now.selfConnection = static_cast<int>(tox_self_get_connection_status(tox.get()));
    now.sinceWallMs = selfLinkSinceMs;
    now.udp = toxUdp;
    now.ipv6 = toxIpv6;
    now.ipv6Only = ipv6OnlyPasses();
    now.proxy = toxProxy;
    now.restricted = restrictedMode.summary(monotonicMs());
    now.reconnectAttempt = ReconnectBackoff::instance().currentAttempt();
    // The report of this fork (tox.h): a buffer of that size, cleared to zero bytes.
    QByteArray report(NetworkDiagnostics::relayReportSize, '\0');
    tox_get_all_tcp_relays(tox.get(), report.data());
    const std::vector<const DhtServer*> fast = BootstrapPlanner::fastSet(passNodes);
    for (const NetworkDiagnostics::RelayUse& use : NetworkDiagnostics::relayUses(report)) {
        const DhtServer* const node = BootstrapPlanner::nodeOf(passNodes, use.relay);
        NetworkDiagnostics::DiagnosedRelay relay;
        relay.tier = node ? DhtServer::tierName(node->tier) : QStringLiteral("unlisted");
        relay.port = use.relay.port;
        relay.fast = node && std::find(fast.cbegin(), fast.cend(), node) != fast.cend();
        relay.node = use.node;
        relay.groups = use.groups;
        now.relays.push_back(relay);
    }
    now.passes = NetworkDiagnostics::recentPasses();
    return now;
}

std::vector<BootstrapPlanner::Link> Core::connectedRelays() const
{
    // The report of this fork (tox.h): a buffer of that size, cleared to zero bytes.
    QByteArray report(NetworkDiagnostics::relayReportSize, '\0');
    tox_get_all_tcp_relays(tox.get(), report.data());
    return NetworkDiagnostics::friendRelays(report);
}

void Core::lookUpHost(const QString& name, int round)
{
    // KHANDAQ (29.11.2026): QHostInfo::lookupHost answers from a cache of Qt's for a minute, what
    // the network before a change found among it; QHostInfo::fromName asks the system every time.
    // A lookup that ends after this core goes ends with its watcher.
    auto* const lookup = new QFutureWatcher<QHostInfo>(this);
    connect(lookup, &QFutureWatcher<QHostInfo>::finished, this, [this, lookup, name, round]() {
        lookup->deleteLater();
        onHostResolved(name, round, lookup->result());
    });
    lookup->setFuture(
        QtConcurrent::run(hostLookups(), [name]() { return QHostInfo::fromName(name); }));
}

void Core::onHostResolved(const QString& name, int round, const QHostInfo& info)
{
    ASSERT_CORE_THREAD;
    QMutexLocker ml{&coreLoopLock};
    if (info.addresses().isEmpty()) {
        qWarning() << "A bootstrap node of the list has a name that did not resolve:"
                   << info.errorString();
    }
    // The pass that asked had to go without these nodes: an offline node asks them at once rather
    // than at the next pass.
    if (bootstrapHosts.resolved(name, round, info.addresses(), monotonicMs()) && !isConnected) {
        bootstrapDht(QStringLiteral("resolved"));
    }
}

QList<DhtServer> Core::literalBootstrapNodes()
{
    QList<DhtServer> nodes = bootstrapListGenerator.getBootstrapNodes();
    for (DhtServer& node : nodes) {
        const QString named = node.ipv4;
        node.ipv4 = bootstrapHosts.literalOf(named, false, monotonicMs());
        // A name in the place of the IPv4 address stands for the node's IPv6 address too.
        const bool nameOnly =
            node.ipv6.isEmpty() && !named.isEmpty() && QHostAddress(named).isNull();
        node.ipv6 = bootstrapHosts.literalOf(nameOnly ? named : node.ipv6, true, monotonicMs());
    }
    return nodes;
}

/**
 * @brief Connects us to the Tox network
 *
 * KHANDAQ (28.11.2026): a pass of BootstrapPlanner over the node list, by the rules of
 * docs/NETWORK.md ("Bootstrap list, tiers and the fast set"). It replaces the burst to four named
 * nodes, resolved on this thread, and six random nodes with a random port each.
 */
void Core::bootstrapDht(const QString& reason)
{
    ASSERT_CORE_THREAD;

    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, no pass, whoever asks for it: Reconnect, a wake, a change of
    // network or a name resolved.
    if (networkHeld != ToxOptions::ProxyFault::None) {
        return;
    }

    // KHANDAQ (28.11.2026, C5): on a restricted network a pass comes every 2 to 5 minutes at
    // most, with the fast set only; one asked for sooner waits for it.
    const RestrictedNetworkMode::Pace pace =
        restrictedMode.pace(monotonicMs(), QRandomGenerator::global()->generateDouble());
    if (pace == RestrictedNetworkMode::Pace::Wait) {
        NetworkDiagnostics::logEvent(
            QStringLiteral("bootstrap_wait"),
            QStringLiteral("reason=%1 next_in_ms=%2")
                .arg(reason)
                .arg(restrictedMode.nextSlowPassInMs(monotonicMs())));
        return;
    }
    const bool fastOnly = pace == RestrictedNetworkMode::Pace::Slow;

    QElapsedTimer took;
    took.start();
    // KHANDAQ (28.11.2026, C10): what "Copy diagnostics" says of the pass.
    NetworkDiagnostics::PassRecord record;
    record.wallMs = QDateTime::currentMSecsSinceEpoch();
    record.fastOnly = fastOnly;
    record.reason = reason;

    bootstrapClock.start();
    nextBootstrapMs = BootstrapPlanner::nextPassMs(QRandomGenerator::global()->generateDouble());

    const QList<DhtServer> nodes = literalBootstrapNodes();
    if (nodes.empty()) {
        qWarning() << "No bootstrap node list";
        return;
    }
    passNodes = nodes;
    BootstrapPlanner::Options options;
    options.ipv6 = toxIpv6;
    options.fastOnly = fastOnly;
    options.ipv6Only = ipv6OnlyPasses();
    options.online = tox_self_get_connection_status(tox.get()) != TOX_CONNECTION_NONE;
    options.proxied = toxProxy != QLatin1String("none");
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 16): offline, before the report is read: what
    // toxcore drops is gone from it, and the pass is planned without it.
    if (BootstrapPlanner::dropsStalledRelays(options)) {
        dropStalledRelays(nodes, &record);
    }
    const std::vector<BootstrapPlanner::Link> links = connectedRelays();
    const BootstrapPlanner::Pass pass = bootstrapPlanner.plan(nodes, links, options, monotonicMs());
    record.connected = static_cast<int>(links.size());
    record.settling = pass.settling;
    record.resting = pass.resting;
    record.udpTotal = static_cast<int>(pass.udp.size());

    for (const BootstrapPlanner::Target& target : pass.udp) {
        const QByteArray host = target.host.toLatin1();
        Tox_Err_Bootstrap error;
        tox_bootstrap(tox.get(), host.constData(), target.port, target.publicKey.getData(), &error);
        if (PARSE_ERR(error)) {
            ++record.udpAccepted;
        }
    }
    for (const BootstrapPlanner::Target& target : pass.relays) {
        const QByteArray host = target.host.toLatin1();
        Tox_Err_Bootstrap error;
        tox_add_tcp_relay(tox.get(), host.constData(), target.port, target.publicKey.getData(),
                          &error);
        if (PARSE_ERR(error)) {
            ++record.relaysAdded;
        }
    }
    record.tookMs = took.elapsed();
    NetworkDiagnostics::recordPass(record);
    // Counts only: the log for support names no address, and a dropped relay by the first digits
    // of its key. A slow pass is followed by the next slow one, unless something brings the passes
    // back to full speed.
    NetworkDiagnostics::logEvent(
        QStringLiteral("bootstrap_pass"),
        QStringLiteral("n=%1 reason=%2 kind=%3 udp=%4 relays=%5 resting=%6 next_in_ms=%7%8")
            .arg(pass.number)
            .arg(reason)
            .arg(fastOnly ? QStringLiteral("fast") : QStringLiteral("full"))
            .arg(pass.udp.size())
            .arg(pass.relays.size())
            .arg(pass.resting)
            .arg(fastOnly ? restrictedMode.nextSlowPassInMs(monotonicMs()) : nextBootstrapMs)
            .arg(NetworkDiagnostics::droppedOf(record)));
}

void Core::dropStalledRelays(const QList<DhtServer>& nodes,
                             NetworkDiagnostics::PassRecord* record)
{
    std::vector<uint8_t> keys(static_cast<size_t>(droppedRelaysKnown) * TOX_PUBLIC_KEY_SIZE);
    const uint32_t dropped = relayStalls.drop(tox.get(), keys.data(), droppedRelaysKnown);
    std::vector<ToxPk> listed;
    for (uint32_t i = 0; i < std::min(dropped, droppedRelaysKnown); ++i) {
        const ToxPk key(keys.data() + static_cast<size_t>(i) * TOX_PUBLIC_KEY_SIZE);
        record->droppedKeys << key.toString().left(8);
        // The relays toxcore took from friends are none of the passes', which never add them.
        const auto isKey = [&key](const DhtServer& node) { return node.publicKey == key; };
        if (std::any_of(nodes.cbegin(), nodes.cend(), isKey)) {
            listed.push_back(key);
        }
    }
    bootstrapPlanner.dropped(listed, monotonicMs());
    record->dropped = static_cast<int>(dropped);
}

void Core::onFriendRequest(Tox* tox, const uint8_t* cFriendPk, const uint8_t* cMessage,
                           size_t cMessageSize, void* core)
{
    std::ignore = tox;
    Core* corePtr = static_cast<Core*>(core);
    const ToxPk friendPk(cFriendPk);
    if (corePtr->hasFriendWithPublicKey(friendPk)) {
        return;
    }
    // Nothing is accepted without the person: the interface drops a blocked key as it lands and
    // shows any other request, with its message, until it is answered.
    const QString message = ToxString(cMessage, cMessageSize).getMessageText();
    emit corePtr->friendRequestReceived(friendPk, message);
}

void Core::onFriendMessage(Tox* tox, uint32_t friendId, Tox_Message_Type type, const uint8_t* cMessage,
                           size_t cMessageSize, void* core)
{
    std::ignore = tox;
    // KHANDAQ (msgV3 receipt shown as "_"): every desktop build links the toxcore committed under
    // buildscripts/toxcore (the zoff99/c-toxcore msgV3 fork the phones use; macOS through
    // scripts/build-macos-deps.sh, Windows and Linux through their Docker builders and
    // scripts/build-linux.sh), and it hands this callback a third type as well:
    // TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK, the receipt for a msgV3 message, whose text is a bare "_".
    // Everything but an action was taken for a normal message, so a receipt from the iPhone showed
    // up as a message "_" from it after every message the desktop sent. Only a normal message and
    // an action are messages, any other type is dropped. The third type is not named here, so this
    // still builds against an upstream tox.h, which has neither the type nor its packet. The
    // desktop does not read these receipts: its texts count as delivered by toxcore's own receipt
    // (onReadReceiptCallback), as before.
    if (type != TOX_MESSAGE_TYPE_NORMAL && type != TOX_MESSAGE_TYPE_ACTION) {
        return;
    }
    // KHANDAQ (0.2.57): a text from a phone, or from a desktop of 0.2.57, carries the msgV3 trailer:
    // its words, two zero bytes, its 32-byte id and the time it was sent (src/core/msgv3.h). The
    // words alone are the message; the id is what a read receipt, an edit, a deletion or a reaction
    // of it points at. Whoever sends msgV3 waits for the receipt of the third type naming that id:
    // Android sends such a text again every 30 seconds until one comes (resend_v3_messages), and
    // shows it delivered only then. So every text with an id gets one, a text that came again too.
    Core* const corePtr = static_cast<Core*>(core);
    QByteArray msgV3Id;
    // KHANDAQ (sounds, 29.11.2026): and the time it was written, by which a text that waited in
    // the person's queue comes without a sound (Air::Sounds::waitedInQueue).
    quint32 msgV3Time = 0;
    const QByteArray text = MsgV3::textOf(cMessage, cMessageSize, &msgV3Id, &msgV3Time);
    if (!msgV3Id.isEmpty()) {
        corePtr->sendHighLevelAck(friendId, msgV3Id);
    }
    const bool isAction = (type == TOX_MESSAGE_TYPE_ACTION);
    emit corePtr->friendMessageReceived(friendId, ToxString(text).getMessageText(), isAction,
                                        msgV3Id, msgV3Time);
}

void Core::onFriendNameChange(Tox* tox, uint32_t friendId, const uint8_t* cName, size_t cNameSize, void* core)
{
    std::ignore = tox;
    QString newName = ToxString(cName, cNameSize).getQString();
    // no saveRequest, this callback is called on every connection, not just on name change
    emit static_cast<Core*>(core)->friendUsernameChanged(friendId, newName);
}

void Core::onFriendTypingChange(Tox* tox, uint32_t friendId, bool isTyping, void* core)
{
    std::ignore = tox;
    emit static_cast<Core*>(core)->friendTypingChanged(friendId, isTyping);
}

void Core::onStatusMessageChanged(Tox* tox, uint32_t friendId, const uint8_t* cMessage,
                                  size_t cMessageSize, void* core)
{
    std::ignore = tox;
    QString message = ToxString(cMessage, cMessageSize).getMessageText();
    // no saveRequest, this callback is called on every connection, not just on name change
    emit static_cast<Core*>(core)->friendStatusMessageChanged(friendId, message);
}

void Core::onUserStatusChanged(Tox* tox, uint32_t friendId, Tox_User_Status userstatus, void* core)
{
    std::ignore = tox;
    Status::Status status;
    switch (userstatus) {
    case TOX_USER_STATUS_AWAY:
        status = Status::Status::Away;
        break;

    case TOX_USER_STATUS_BUSY:
        status = Status::Status::Busy;
        break;

    default:
        status = Status::Status::Online;
        break;
    }

    // no saveRequest, this callback is called on every connection, not just on name change
    emit static_cast<Core*>(core)->friendStatusChanged(friendId, status);
}

void Core::onConnectionStatusChanged(Tox* tox, uint32_t friendId, Tox_Connection status, void* vCore)
{
    std::ignore = tox;
    Core* core = static_cast<Core*>(vCore);
    Status::Status friendStatus = Status::Status::Offline;
    switch (status)
    {
        case TOX_CONNECTION_NONE:
            friendStatus = Status::Status::Offline;
            qDebug() << "Disconnected from friend" << friendId;
            break;
        case TOX_CONNECTION_TCP:
            friendStatus = Status::Status::Online;
            qDebug() << "Connected to friend" << friendId << "through a TCP relay";
            emit core->friendUsernameChanged(friendId, core->getFriendUsername(friendId));
            core->resendPendingGroupInviteRequests(friendId);
            break;
        case TOX_CONNECTION_UDP:
            friendStatus = Status::Status::Online;
            qDebug() << "Connected to friend" << friendId << "directly with UDP";
            emit core->friendUsernameChanged(friendId, core->getFriendUsername(friendId));
            core->resendPendingGroupInviteRequests(friendId);
            break;
        qWarning() << "tox_callback_friend_connection_status returned unknown enum!";
    }

    // KHANDAQ (29.11.2026): our whole ID, once per connection (DESIGN-contact-ids.md §1). toxcore
    // marks the friend online before it calls this, so the packet goes from here.
    // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P2): packet 190/04 first of the packets of a connection, so a friend's
    // phone gives the desktop its route address in place of its token address.
    const ToxPk friendPk = core->getFriendPublicKey(friendId);
    if (core->ownIdConnections.changed(friendPk.getByteArray(), status != TOX_CONNECTION_NONE)) {
        core->sendRouteAbility(friendId);
        core->sendOwnId(friendId);
    }

    emit core->friendLinkChanged(friendId, static_cast<int>(status));

    // Ignore Online because it will be emited from onUserStatusChanged
    bool isOffline = friendStatus == Status::Status::Offline;
    if (isOffline) {
        core->highLevelAcks.remove(friendId);
        emit core->friendStatusChanged(friendId, friendStatus);
        core->checkLastOnline(friendId);
    }
}

void Core::onGroupInvite(Tox* tox, uint32_t friendId, const uint8_t* inviteData, size_t length,
                         const uint8_t* groupName, size_t groupNameLength, void* vCore)
{
    std::ignore = tox;
    Core* core = static_cast<Core*>(vCore);
    const QByteArray data(reinterpret_cast<const char*>(inviteData), static_cast<int>(length));
    const QString name = ToxString(groupName, groupNameLength).getQString();
    const GroupInvite inviteInfo(friendId, data, name);
    qDebug() << QString("NGC group invite by friend %1 (%2)").arg(friendId).arg(name);
    // KHANDAQ (29.11.2026, inbox #70): an invitation into a group we are in is dropped, with no
    // card, no notification and nothing joined: toxcore would hold the group twice, with a new
    // key of ours (gc_accept_invite does not look, see joinGroupchat). The inviter learns our key
    // there instead (DESIGN-group-invite-members.md §2). toxcore hands over such an invitation
    // only for a group it knows by its ID alone (group_not_added and gc_group_known_only_by_id in
    // Messenger.c), which is no membership yet: that one goes on.
    const uint32_t memberOf = core->groupWeAreIn(data.left(TOX_GROUP_CHAT_ID_SIZE));
    if (memberOf != std::numeric_limits<uint32_t>::max()) {
        qDebug() << "Dropped an NGC group invite into group" << memberOf << "we are in";
        core->sendGroupKey(friendId, memberOf, Air::GroupKeyReason::AlreadyMember);
        return;
    }
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.5): the answer the join by its ID
    // after Enter password waits for, taken by itself with the password held, once, however long
    // after it comes.
    if (core->groupJoinWaits(data.left(TOX_GROUP_CHAT_ID_SIZE))) {
        qDebug() << "An NGC group invite is taken by itself for the join that waits for it";
        // Once: a second answer to the request of that join is not taken as well.
        forgetFriendAssistedJoin(data.left(TOX_GROUP_CHAT_ID_SIZE));
        if (core->joinGroupchat(inviteInfo) == std::numeric_limits<uint32_t>::max()) {
            qWarning() << "The invite the join waited for could not be taken";
        }
        return;
    }
    if (core->autoAcceptRequestedGroupInvite(inviteInfo)) {
        return; // we asked for this invite ourselves (friend-assisted join)
    }
    emit core->groupInviteReceived(inviteInfo);
}

void Core::onGroupMessage(Tox* tox, uint32_t groupId, uint32_t peerId, Tox_Message_Type type,
                          const uint8_t* cMessage, size_t length, uint32_t messageId, void* vCore)
{
    std::ignore = tox;
    Core* core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    bool isAction = type == TOX_MESSAGE_TYPE_ACTION;
    QString message = ToxString(cMessage, length).getMessageText();
    // KHANDAQ (0.2.57): the author's key is read here, while the peer number is still theirs.
    // toxcore gives a member's number to the next one who joins once they left, and the main
    // window reads the signal later: a lookup there could name the newcomer, in the transcript and
    // in a Report (as files keep the key their BEGIN came with, audit F-5).
    const ToxPk author =
        core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
    core->handleGroupText(groupId, author, message, isAction, messageId);
}

void Core::handleGroupText(uint32_t groupId, const ToxPk& author, const QString& message,
                           bool isAction, uint32_t messageId)
{
    QMutexLocker ml{&coreLoopLock};

    noteLiveGroupText(groupId, author);
    // KHANDAQ (0.2.63): a text a member relayed to us from the history before it came live is
    // shown once; and a relayed copy of this one, later, is not shown (handleSyncedGroupText).
    // KHANDAQ (K-01, 29.11.2026, inbox #72): toxcore vouches for the member a live text comes
    // from, so it proves the author of a relayed copy shown under "Author not confirmed": that
    // entry takes their name, and no second one is shown.
    const QByteArray chatId = groupChatId(tox.get(), groupId);
    if (messageId != 0 && !author.isEmpty() && !chatId.isEmpty()) {
        switch (syncedGroupTexts.take(chatId, author.getByteArray(), messageId, message, true)) {
        case Air::SyncedTextLedger::Copy::New:
            break;
        case Air::SyncedTextLedger::Copy::Again:
            qDebug() << "Group" << groupId << "text" << messageId
                     << "came live after its copy from the history; dropped";
            return;
        case Air::SyncedTextLedger::Copy::Proves:
            qDebug() << "Group" << groupId << "text" << messageId
                     << "came live after a copy from the history that named its author unproved";
            emit groupSyncedTextProved(static_cast<int>(groupId), author, message, messageId, true);
            return;
        }
    }
    emit groupMessageReceived(static_cast<int>(groupId), author, message, isAction, messageId);
}

void Core::noteLiveGroupText(uint32_t groupId, const ToxPk& author)
{
    const int group = static_cast<int>(groupId);
    if (!author.isEmpty()
        && groupLeaveNotices.liveText(group, author.getByteArray(),
                                      QDateTime::currentMSecsSinceEpoch())) {
        emit groupPeerlistChanged(group);
    }
}

void Core::onGroupPeerJoin(Tox* tox, uint32_t groupId, uint32_t peerId, void* vCore)
{
    std::ignore = tox;
    const auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    qDebug() << QString("Group %1 peer %2 joined").arg(groupId).arg(peerId);
    // QA live F11: a key that said it was leaving and joins again is a member again.
    const ToxPk joined = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
    if (!joined.isEmpty()) {
        core->groupLeaveNotices.joined(static_cast<int>(groupId), joined.getByteArray());
        // KHANDAQ (0.2.63): and the history of a public group is asked of them, as the phones
        // ask it of a member who joins.
        core->requestGroupHistoryLater(groupId, joined);
        // KHANDAQ (inbox #137, 04.12.2026): a new member's attempt asks once a member is online
        // (rule 16), and a founder tells a member who joins its setting (rule 6).
        emit core->groupPeerCameOnline(static_cast<int>(groupId), joined);
        // KHANDAQ (task 19A, PWR-02, 05.12.2026): the members change by the one who came. A join
        // read the group's whole list of peers (Group::regeneratePeerList, a key and a name per
        // peer), and every group's conversation read it once more.
        emit core->groupPeerJoined(static_cast<int>(groupId), peerId, joined);
    } else {
        emit core->groupPeerlistChanged(groupId);
    }
    // first peers bring the synced shared state — refresh the real group name
    // (Group::setTitle ignores identical titles, so re-emitting is cheap)
    // KHANDAQ (inbox #13, 27.11): the title the group goes by: its topic, else that name. The name
    // covered a topic here, which the start of the app shows (loadGroups).
    const QString groupTitle = core->getGroupTitle(static_cast<int>(groupId));
    if (!groupTitle.isEmpty()) {
        emit core->groupTitleChanged(static_cast<int>(groupId), QString(), groupTitle, ToxPk());
    }
}

void Core::onGroupPeerExit(Tox* tox, uint32_t groupId, uint32_t peerId, Tox_Group_Exit_Type exitType,
                           const uint8_t* name, size_t nameLength, const uint8_t* partMessage,
                           size_t partMessageLength, void* vCore)
{
    std::ignore = tox;
    std::ignore = exitType;
    std::ignore = name;
    std::ignore = nameLength;
    std::ignore = partMessage;
    std::ignore = partMessageLength;
    const auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    // QA live F11: the exit a leave notice waited for. The member was gone since the notice, and
    // stays gone while toxcore still lists it, unconfirmed, after the exit.
    const bool announced = core->groupLeaveNotices.exited(static_cast<int>(groupId), peerId,
                                                          QDateTime::currentMSecsSinceEpoch());
    qDebug() << QString("Group %1 peer %2 left").arg(groupId).arg(peerId)
             << (announced ? "as it said" : "");
    // KHANDAQ (task 19A, PWR-02, 05.12.2026): the members change by the one who went, as for a join.
    emit core->groupPeerExited(static_cast<int>(groupId), peerId);
}

void Core::onGroupSelfJoin(Tox* tox, uint32_t groupId, void* vCore)
{
    const auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    qDebug() << QString("Group %1 self joined").arg(groupId);
    // KHANDAQ (beta feedback 2026-11-22): a group joined again, or one that kept a name the
    // profile had before, takes the name we should have there; the save below keeps it.
    core->applyGroupSelfName(groupId);
    // KHANDAQ (inbox #74): the key toxcore gave us at this join.
    core->noteGroupSelfKey(groupId);
    emit core->saveRequest();
    // 0.2.56: a group joined by its ID is in that save once it has its shared state, whose name is
    // never empty; the next start loads it. A member that had none to give leaves it for then.
    Tox_Err_Group_State_Queries nameError;
    if (tox_group_get_name_size(tox, groupId, &nameError) > 0) {
        core->forgetUnsyncedGroupJoin(groupChatId(tox, groupId));
    }
    // KHANDAQ (parity GRP-05): they let us in.
    core->groupJoinRefusals.forget(groupChatId(tox, groupId));
    // Do NOT kickstart here: we just successfully joined; a reconnect would
    // tear the fresh connection down again and loop join/rejoin forever.
    emit core->groupPeerlistChanged(groupId);
    // KHANDAQ (0.2.63): what was written while we were away is asked of the members.
    core->requestGroupHistoryLater(groupId, ToxPk());
    // shared state (incl. the real group name) has just been synced
    // KHANDAQ (inbox #13, 27.11): and its topic, which toxcore does not call back before we are
    // connected: the group goes by it, else by that name.
    const QString groupTitle = core->getGroupTitle(static_cast<int>(groupId));
    if (!groupTitle.isEmpty()) {
        emit core->groupTitleChanged(static_cast<int>(groupId), QString(), groupTitle, ToxPk());
    }
}

void Core::onGroupModeration(Tox* tox, uint32_t groupId, uint32_t sourcePeerId,
                             uint32_t targetPeerId, Tox_Group_Mod_Event modType, void* vCore)
{
    std::ignore = tox;
    std::ignore = sourcePeerId;
    const auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    qDebug() << QString("Group %1 moderation event %2").arg(groupId).arg(static_cast<int>(modType));
    // KHANDAQ (inbox #50): toxcore still lists the member it removes, until the end of this
    // iteration: their key is known here, and is not after their exit.
    if (modType == TOX_GROUP_MOD_EVENT_KICK) {
        const int group = static_cast<int>(groupId);
        const ToxPk removed = core->getGroupPeerPk(group, static_cast<int>(targetPeerId));
        if (!removed.isEmpty()) {
            emit core->groupMemberLeft(group, removed);
        }
    }
    emit core->groupModerationChanged(static_cast<int>(groupId));
    // A removed peer leaves the peer list as well.
    emit core->groupPeerlistChanged(static_cast<int>(groupId));
}

void Core::onGroupVoiceState(Tox* tox, uint32_t groupId, Tox_Group_Voice_State voiceState, void* vCore)
{
    std::ignore = tox;
    std::ignore = voiceState;
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    emit core->groupModerationChanged(static_cast<int>(groupId));
}

void Core::onGroupPrivacyState(Tox* tox, uint32_t groupId, Tox_Group_Privacy_State privacyState,
                               void* vCore)
{
    std::ignore = tox;
    std::ignore = privacyState;
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    emit core->groupModerationChanged(static_cast<int>(groupId));
}

void Core::onGroupTopicLock(Tox* tox, uint32_t groupId, Tox_Group_Topic_Lock topicLock, void* vCore)
{
    std::ignore = tox;
    std::ignore = topicLock;
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    // KHANDAQ (inbox #13, 27.11): who may rename the group changed (Air::canRenameGroup).
    emit core->groupModerationChanged(static_cast<int>(groupId));
}

void Core::onGroupPeerLimit(Tox* tox, uint32_t groupId, uint32_t peerLimit, void* vCore)
{
    std::ignore = tox;
    std::ignore = peerLimit;
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    emit core->groupModerationChanged(static_cast<int>(groupId));
}

void Core::onGroupPassword(Tox* tox, uint32_t groupId, const uint8_t* password, size_t length,
                           void* vCore)
{
    std::ignore = tox;
    std::ignore = password;
    std::ignore = length;
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    emit core->groupModerationChanged(static_cast<int>(groupId));
}

void Core::onGroupPrivateMessage(Tox* tox, uint32_t groupId, uint32_t peerId, Tox_Message_Type type,
                                 const uint8_t* message, size_t length, void* vCore)
{
    auto* const core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    const ToxPk peerPk = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
    if (peerPk.isEmpty()) {
        return;
    }
    core->noteLiveGroupText(groupId, peerPk);
    const QString text = ToxString(message, length).getMessageText();
    // KHANDAQ (29.11.2026, P0): a copy of it a member relays as the group's history is dropped.
    core->notePrivateGroupText(groupChatId(tox, groupId), peerPk, text);
    emit core->groupPrivateMessageReceived(static_cast<int>(groupId), peerPk, text,
                                           type == TOX_MESSAGE_TYPE_ACTION);
}

void Core::onGroupJoinFail(Tox* tox, uint32_t groupId, Tox_Group_Join_Fail failType, void* vCore)
{
    const auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    qWarning() << QString("Group %1 join failed: %2").arg(groupId).arg(static_cast<int>(failType));
    const QByteArray chatId = groupChatId(tox, groupId);
    if (chatId.isEmpty()) {
        return;
    }
    // KHANDAQ (parity GRP-05): before, the group was reconnected at once, refused again, and so on
    // for as long as the app ran. Now it is asked again when its time comes (retryRefusedGroups),
    // and an invitation asked of our friends, which would be taken by itself only to be refused
    // too, is not waited for.
    const Air::GroupRefusal reason = groupRefusal(failType);
    if (reason != Air::GroupRefusal::Unknown) {
        forgetFriendAssistedJoin(chatId);
    }
    const bool told =
        core->groupJoinRefusals.note(chatId, reason, groupSynced(tox, groupId), monotonicMs());
    // KHANDAQ (GRP-10, section 4, rule 9.2): refused for its password, the password held is
    // dropped and a join that waited waits no more; Enter password is offered.
    const bool forPassword = reason == Air::GroupRefusal::InvalidPassword;
    if (forPassword || core->groupInvitations.contains(chatId)) {
        const Air::GroupInvitation before = core->groupInvitations.value(chatId);
        core->groupInvitations[chatId].refused(forPassword);
        core->groupInvitationStepped(chatId, before);
    }
    if (told) {
        emit core->groupJoinRefused(chatId, static_cast<int>(reason));
    }
}

void Core::onGroupCustomPacket(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* data,
                               size_t length, void* vCore)
{
    std::ignore = tox;
    auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): an end of a member's message (02 68), to
    // the whole group: the window takes it (first hand only there).
    if (Air::AutoDelete::isGroupEnd(reinterpret_cast<const char*>(data), length)) {
        const ToxPk sender = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        if (!sender.isEmpty() && length <= static_cast<size_t>(Air::AutoDelete::groupEndLength)) {
            emit core->groupAutoDeleteReceived(static_cast<int>(groupId), sender,
                                               QByteArray(reinterpret_cast<const char*>(data),
                                                          static_cast<int>(length)),
                                               false);
        }
        return;
    }
    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): when a member's text that waited
    // on their device was written (02 69), first hand: the window binds it to that member's text.
    if (Air::WrittenTime::isWritten(reinterpret_cast<const char*>(data), length)) {
        const ToxPk sender = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        if (!sender.isEmpty() && length == static_cast<size_t>(Air::WrittenTime::length)) {
            emit core->groupWrittenTimeReceived(static_cast<int>(groupId), sender,
                                                QByteArray(reinterpret_cast<const char*>(data),
                                                           static_cast<int>(length)));
        }
        return;
    }
    // QA live F11: a member says it is leaving, and it is gone from the member list at once. Over
    // a TCP relay the QUIT that follows is often lost: toxcore drops the member only when it times
    // out, about a minute later, and lists it until then (Air::GroupLeaveNotices).
    if (Air::isGroupLeaveNotice(data, length)) {
        const int group = static_cast<int>(groupId);
        const ToxPk leaving = core->getGroupPeerPk(group, static_cast<int>(peerId));
        qDebug() << "Group" << groupId << "peer" << peerId << "says it is leaving";
        if (!leaving.isEmpty()) {
            core->groupLeaveNotices.note(group, leaving.getByteArray(), peerId,
                                         QDateTime::currentMSecsSinceEpoch());
            // KHANDAQ (inbox #50): and from the members known on this device. A notice that lapses
            // lists the member again, and the next list of the members keeps them again.
            emit core->groupMemberLeft(group, leaving);
            emit core->groupPeerlistChanged(group);
            // A notice that no exit follows lapses: the member shows again if toxcore still has it.
            // Only while the group is still ours: we may have left it in the meantime, and toxcore
            // may have given its number to another group since.
            const QByteArray chatId = groupChatId(tox, groupId);
            QTimer::singleShot(Air::GroupLeaveNotices::windowMs + 1000, core, [core, group, chatId] {
                QMutexLocker ml{&core->coreLoopLock};
                const uint32_t groupNumber = static_cast<uint32_t>(group);
                if (chatId.isEmpty() || core->ignoresGroup(groupNumber)
                    || groupChatId(core->tox.get(), groupNumber) != chatId) {
                    return;
                }
                emit core->groupPeerlistChanged(group);
            });
        }
        return;
    }
    // Edits, deletions and reactions go to the whole group (stage 3, item 10). As on Android, one
    // that comes privately is not read, nor one of an observer. The sender is resolved now:
    // toxcore reuses peer ids.
    if (Air::isGroupMarkPacket(data, length)) {
        const int group = static_cast<int>(groupId);
        const int peer = static_cast<int>(peerId);
        const ToxPk sender = core->getGroupPeerPk(group, peer);
        if (!sender.isEmpty() && core->getGroupPeerRole(group, peer) != TOX_GROUP_ROLE_OBSERVER) {
            emit core->groupMessageEffect(static_cast<int>(groupId), sender,
                                          QByteArray(reinterpret_cast<const char*>(data),
                                                     static_cast<int>(length)));
        }
        return;
    }
    // KHANDAQ (28.11.2026): the reply a file of the member was sent as (0x45).
    if (Air::isGroupFileReplyPacket(data, length)) {
        core->handleGroupFileReply(groupId, peerId, data, length);
        return;
    }
    // KHANDAQ (inbox #137, 04.12.2026): the founder's setting of the history for new members
    // (02 66) comes to the whole group; any other packet of that contract that comes so is dropped
    // there (handleNewMemberHistoryPacket).
    if (length >= 8 && length <= static_cast<size_t>(std::numeric_limits<int>::max())) {
        const QByteArray packet = QByteArray::fromRawData(reinterpret_cast<const char*>(data),
                                                          static_cast<int>(length));
        if (Air::NewMemberHistory::isOurs(packet)) {
            core->handleNewMemberHistoryPacket(groupId, peerId, packet, false);
            return;
        }
        // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 12): a change of the state of the
        // member list, from its setter to the whole group.
        if (Air::GroupHiddenList::isOurs(packet)) {
            core->handleGroupHiddenListPacket(groupId, peerId, packet);
            return;
        }
    }
    core->handleNgcFileTransferPacket(groupId, peerId, data, length, false);
}

void Core::onGroupCustomPrivatePacket(Tox* tox, uint32_t groupId, uint32_t peerId,
                                      const uint8_t* data, size_t length, void* vCore)
{
    std::ignore = tox;
    auto core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    // KHANDAQ (task 31): an end to us alone: the author's own again for a member who joined, or one
    // a member serving the history relays right before its row.
    if (Air::AutoDelete::isGroupEnd(reinterpret_cast<const char*>(data), length)) {
        const ToxPk sender = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        if (!sender.isEmpty() && length <= static_cast<size_t>(Air::AutoDelete::groupEndLength)) {
            emit core->groupAutoDeleteReceived(static_cast<int>(groupId), sender,
                                               QByteArray(reinterpret_cast<const char*>(data),
                                                          static_cast<int>(length)),
                                               true);
        }
        return;
    }
    // KHANDAQ (inbox #137, 04.12.2026): the packets of the history for new members (02 60 to
    // 02 66, docs/DESIGN-history-new-members.md) before anything else reads the packet: a preview
    // (02 62) is up to 37,077 bytes. And the request of the history of the last 130 minutes (01 01),
    // which this client answers now (rule 37).
    if (length >= 8 && length <= static_cast<size_t>(std::numeric_limits<int>::max())) {
        const QByteArray packet = QByteArray::fromRawData(reinterpret_cast<const char*>(data),
                                                          static_cast<int>(length));
        if (Air::NewMemberHistory::isOurs(packet)) {
            core->handleNewMemberHistoryPacket(groupId, peerId, packet, true);
            return;
        }
        // KHANDAQ (task 46, GRP-31, rule 14): the state of the member list, to a member who joined.
        if (Air::GroupHiddenList::isOurs(packet)) {
            core->handleGroupHiddenListPacket(groupId, peerId, packet);
            return;
        }
    }
    if (Air::isHistoryRequestPacket(data, length)) {
        core->handleGroupHistoryRequest(groupId, peerId);
        return;
    }
    // KHANDAQ (0.2.63): a text of the history, version 1 only: the signed text of version 2 has
    // the same packet id (02 02) and is dropped with the files' version check below.
    if (Air::isSyncTextPacket(data, length)) {
        // KHANDAQ (K-01, 29.11.2026): the key of the member who relays it, read while the peer
        // number is still theirs, as onGroupMessage reads an author's.
        core->handleSyncedGroupText(
            groupId, core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId)),
            data, length);
        return;
    }
    // KHANDAQ (30.11.2026): a member got a text of ours (01 04), told with the member's key, read
    // now as for a text of the history: toxcore reuses peer numbers.
    if (Air::isDeliveryReceiptPacket(data, length)) {
        core->handleGroupDeliveryReceipt(
            groupId, core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId)),
            data, length);
        return;
    }
    // KHANDAQ (26.11.2026): a member offers to become contacts, or accepts our offer (01 61, 01 62).
    if (Air::isGroupContactPacket(data, length)) {
        core->handleGroupContactPacket(groupId, peerId, data, length);
        return;
    }
    // KHANDAQ (28.11.2026): the reply of a file whose BEGIN its sender sent to us alone (0x45).
    if (Air::isGroupFileReplyPacket(data, length)) {
        core->handleGroupFileReply(groupId, peerId, data, length);
        return;
    }
    core->handleNgcFileTransferPacket(groupId, peerId, data, length, true);
}

/**
 * @brief KHANDAQ (28.11.2026): the reply a file of a member was sent as (0x45), to the group or to
 * us alone. The sender is resolved now, as for an edit: toxcore reuses peer ids.
 */
void Core::handleGroupFileReply(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                size_t length)
{
    const int group = static_cast<int>(groupId);
    const ToxPk sender = getGroupPeerPk(group, static_cast<int>(peerId));
    if (sender.isEmpty() || sender == getGroupSelfPublicKey(group)) {
        return;
    }
    emit groupFileReplyReceived(group, sender,
                                QByteArray(reinterpret_cast<const char*>(data),
                                           static_cast<int>(length)));
}

void Core::onGroupPeerNameChange(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* name,
                                 size_t length, void* vCore)
{
    std::ignore = tox;
    auto* core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    const auto newName = ToxString(name, length).getQString();
    qDebug() << QString("Group %1, peer %2, name changed to %3").arg(groupId).arg(peerId).arg(newName);
    auto peerPk = core->getGroupPeerPk(groupId, peerId);
    // QA live F11: a member that said it is leaving is not listed; its name would list it again.
    if (!peerPk.isEmpty()
        && core->groupLeaveNotices.hides(static_cast<int>(groupId), peerPk.getByteArray(),
                                         QDateTime::currentMSecsSinceEpoch())) {
        return;
    }
    emit core->groupPeerNameChanged(groupId, peerPk, newName);
}

void Core::onGroupTopicChange(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* topic,
                              size_t length, void* vCore)
{
    std::ignore = tox;
    // toxcore holds the new topic already: getGroupTitle reads it.
    std::ignore = topic;
    std::ignore = length;
    Core* core = static_cast<Core*>(vCore);
    if (core->ignoresGroup(groupId)) {
        return;
    }
    emit core->saveRequest();
    // KHANDAQ (inbox #13, 27.11): the topic is the title of the group, as on iOS and Android,
    // whose rename sets it; an empty one gives the group its name in the group state again. The
    // name hid every topic here, renames included. Group::setTitle writes the line of the rename
    // once, under the member who set it when toxcore knows them.
    const QString groupTitle = core->getGroupTitle(static_cast<int>(groupId));
    if (groupTitle.isEmpty()) {
        return;
    }
    QString author;
    // KHANDAQ (30.11.2026, owner task 9): and their key, which their name in the line opens.
    ToxPk authorKey;
    if (peerId != 0) {
        author = core->getGroupPeerName(groupId, static_cast<int>(peerId));
        authorKey = core->getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
    }
    emit core->groupTitleChanged(groupId, author, groupTitle, authorKey);
}

/**
 * @brief Handling of custom lossless packets received by toxcore. Currently only used to forward toxext packets to CoreExt
 */
void Core::onLosslessPacket(Tox* tox, uint32_t friendId,
                            const uint8_t* data, size_t length, void* vCore)
{
    std::ignore = tox;
    Core* core = static_cast<Core*>(vCore);
    if (length > 0 && data[0] == 184 /* GROUP_INVITE_REQUEST_PACKET_ID */) {
        core->handleGroupInviteRequestPacket(friendId, data, length);
        return;
    }
    // Edits, deletions and reactions (stage 3, item 10); toxext packets start with 172.
    if (Air::isFriendMarkPacket(data, length)) {
        emit core->friendMessageEffect(friendId, QByteArray(reinterpret_cast<const char*>(data),
                                                            static_cast<int>(length)));
        return;
    }
    // KHANDAQ (0.2.57): read receipts. A packet 189 of any shape stops here, so that none reaches
    // toxext, which a desktop of 0.2.56 handed it to and which drops it there.
    if (Air::isSeenPacket(data, length)) {
        emit core->friendSeenReceived(friendId, QByteArray(reinterpret_cast<const char*>(data),
                                                           static_cast<int>(length)));
        return;
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): auto-delete, the timer (165) and the end
    // of a message (166), of any shape: the window reads them, and drops one it cannot.
    if (length > 0 && (data[0] == Air::AutoDelete::timerPacketId || data[0] == Air::AutoDelete::endPacketId)) {
        emit core->friendAutoDeleteReceived(friendId,
                                            QByteArray(reinterpret_cast<const char*>(data),
                                                       static_cast<int>(length)));
        return;
    }
    // KHANDAQ (NOT-03, docs/WAKE.md section 2): the address of the friend's phone (181), of any
    // shape: the window reads it, and drops one it cannot.
    if (length > 0 && data[0] == Air::Wake::packetId) {
        core->handleWakeAddressPacket(friendId, data, length);
        return;
    }
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): what a friend's phone gives the previews of its wakes (190/01 its key,
    // 190/02 and 190/03 its groups), of any shape: the window keeps it, from a friend only.
    if (length > 0 && data[0] == Air::PushPreview::packetId) {
        core->handlePushPreviewPacket(friendId, data, length);
        return;
    }
    // KHANDAQ (29.11.2026): a friend's whole ID (161), of any shape, stops here too.
    if (Air::isContactIdPacket(data, length)) {
        core->handleContactIdPacket(friendId, data, length);
        return;
    }
    // KHANDAQ (29.11.2026, inbox #70): a contact's key in one of our groups (162), of any shape.
    if (Air::isGroupKeyPacket(data, length)) {
        core->handleGroupKeyPacket(friendId, data, length);
        return;
    }
    // KHANDAQ (28.11.2026): the reply a file of the friend was sent as (191), of any shape: the
    // window reads it, and drops one it cannot.
    if (Air::isFriendFileReplyPacket(data, length)) {
        emit core->friendFileReplyReceived(friendId,
                                           QByteArray(reinterpret_cast<const char*>(data),
                                                      static_cast<int>(length)));
        return;
    }
    // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): the person asks for a file of
    // ours again; the window answers it, or not (Widget::onFileAskedAgain).
    const QByteArray askedId = Air::LargeFiles::parseReoffer(data, length);
    if (!askedId.isEmpty()) {
        emit core->getCoreFile()->fileAskedAgain(friendId, askedId);
        return;
    }
    core->ext->onLosslessPacket(friendId, data, length);
}

void Core::onReadReceiptCallback(Tox* tox, uint32_t friendId, uint32_t receipt, void* vCore)
{
    std::ignore = tox;
    Core* const core = static_cast<Core*>(vCore);
    // KHANDAQ (0.2.57): toxcore confirms our msgV3 receipts like any message, but none of them is a
    // message the dispatcher sent: it would keep such a number until the friend comes online again.
    const auto acks = core->highLevelAcks.find(friendId);
    if (acks != core->highLevelAcks.end() && acks->remove(receipt)) {
        if (acks->isEmpty()) {
            core->highLevelAcks.erase(acks);
        }
        return;
    }
    qDebug() << "Core: friend_read_receipt friendId" << friendId << "messageId" << receipt;
    emit core->receiptRecieved(friendId, ReceiptNum{receipt});
}

void Core::acceptFriendRequest(const ToxPk& friendPk)
{
    QMutexLocker ml{&coreLoopLock};
    Tox_Err_Friend_Add error;
    uint32_t friendId = tox_friend_add_norequest(tox.get(), friendPk.getData(), &error);
    if (PARSE_ERR(error)) {
        emit saveRequest();
        emit friendAdded(friendId, friendPk);
        emit friendBegun(friendId, friendPk);
        const QString username = getFriendUsername(friendId);
        if (!username.isEmpty()) {
            emit friendUsernameChanged(friendId, username);
        }
    } else {
        emit failedToAddFriend(friendPk);
    }
}

/**
 * @brief Checks that sending friendship request is correct and returns error message accordingly
 * @param friendId Id of a friend which request is destined to
 * @param message Friendship request message
 * @return Returns empty string if sending request is correct, according error message otherwise
 */
QString Core::getFriendRequestErrorMessage(const ToxId& friendId, const QString& message) const
{
    QMutexLocker ml{&coreLoopLock};

    if (!friendId.isValid()) {
        return tr("The ID is not valid: it has a typo or was not copied whole.",
                  "Error while sending a request");
    }

    if (ToxString(message).size() > tox_max_friend_request_length()) {
        return tr("The message is too long for a request.", "Error while sending a request");
    }

    if (hasFriendWithPublicKey(friendId.getPublicKey())) {
        return tr("They are already in your contacts.", "Error while sending a request");
    }

    return QString{};
}

QString Core::friendAddRefusal(Tox_Err_Friend_Add error)
{
    switch (error) {
    // toxcore says this for a failed check and for a key it refuses alike (Messenger.c,
    // m_addfriend: public_key_valid): words true of both.
    case TOX_ERR_FRIEND_ADD_BAD_CHECKSUM:
        return tr("The ID is not valid: it has a typo or was not copied whole.",
                  "Error while sending a request");
    case TOX_ERR_FRIEND_ADD_TOO_LONG:
        return tr("The message is too long for a request.", "Error while sending a request");
    case TOX_ERR_FRIEND_ADD_OWN_KEY:
        return tr("This is your own ID: you send it to others, you do not add it.",
                  "Error while sending a request");
    // A key already in toxcore's list, with the same antispam or another one it has just taken.
    case TOX_ERR_FRIEND_ADD_ALREADY_SENT:
    case TOX_ERR_FRIEND_ADD_SET_NEW_NOSPAM:
        return tr("They are already in your contacts.", "Error while sending a request");
    case TOX_ERR_FRIEND_ADD_OK:
    case TOX_ERR_FRIEND_ADD_NULL:
    case TOX_ERR_FRIEND_ADD_NO_MESSAGE:
    case TOX_ERR_FRIEND_ADD_MALLOC:
        break;
    }
    return QString{};
}

void Core::requestFriendship(const ToxId& friendId, const QString& message)
{
    QMutexLocker ml{&coreLoopLock};

    ToxPk friendPk = friendId.getPublicKey();
    QString requestMessage = message.trimmed();
    if (requestMessage.isEmpty()) {
        requestMessage = QStringLiteral("Khandaq");
    }
    QString errorMessage = getFriendRequestErrorMessage(friendId, requestMessage);
    if (!errorMessage.isNull()) {
        emit failedToAddFriend(friendPk, errorMessage);
        emit saveRequest();
        return;
    }

    ToxString cMessage(requestMessage);
    Tox_Err_Friend_Add error;
    uint32_t friendNumber =
        tox_friend_add(tox.get(), friendId.getBytes(), cMessage.data(), cMessage.size(), &error);
    if (PARSE_ERR(error)) {
        qDebug() << "Requested friendship from " << friendNumber;
        emit saveRequest();
        emit friendAdded(friendNumber, friendPk);
        emit friendBegun(friendNumber, friendPk);
        emit requestSent(friendPk, requestMessage);
        // KHANDAQ (29.11.2026): the ID the request went to is theirs (DESIGN-contact-ids.md §1).
        emit friendAddressKnown(friendNumber, friendId.toString());
        const QString username = getFriendUsername(friendNumber);
        if (!username.isEmpty()) {
            emit friendUsernameChanged(friendNumber, username);
        }
    } else {
        qDebug() << "Failed to send friend request";
        emit failedToAddFriend(friendPk, friendAddRefusal(error));
    }
}

bool Core::sendMessageWithType(uint32_t friendId, const QString& message, Tox_Message_Type type,
                               const QByteArray& msgV3Id, quint32 msgV3Time, ReceiptNum& receipt)
{
    QByteArray bytes = message.toUtf8();
    const int size = bytes.size();
    auto maxSize = static_cast<int>(getMaxMessageSize());
    if (size > maxSize) {
        assert(false);
        qCritical() << "Core::sendMessageWithType called with message of size:" << size
                    << "when max is:" << maxSize << ". Ignoring.";
        return false;
    }

#ifdef TOX_MSGV3_MSGID_LENGTH
    // KHANDAQ (0.2.57): a text goes with the msgV3 trailer, as the phones send theirs, so that
    // their read receipts, edits, deletions and reactions can point at it. A desktop of 0.2.56
    // reads a text up to its first zero byte (ToxString), so it shows the words alone. The longest
    // text (getMaxMessageSize) still fits with its trailer.
    static_assert(MsgV3::guardLength == TOX_MSGV3_GUARD, "the msgV3 guard of the fork");
    static_assert(MsgV3::idLength == TOX_MSGV3_MSGID_LENGTH, "the msgV3 id of the fork");
    static_assert(MsgV3::timeLength == TOX_MSGV3_TIMESTAMP_LENGTH, "the msgV3 time of the fork");
    bytes = MsgV3::withTrailer(bytes, msgV3Id, msgV3Time);
#else
    // An upstream toxcore cannot send the receipt of the third type a msgV3 text asks for
    // (sendHighLevelAck): a phone that got msgV3 from us would wait for receipts that never come.
    // So the texts go plain, as before.
    std::ignore = msgV3Id;
    std::ignore = msgV3Time;
#endif

    Tox_Err_Friend_Send_Message error;
    receipt = ReceiptNum{tox_friend_send_message(tox.get(), friendId, type,
                                                 reinterpret_cast<const uint8_t*>(bytes.constData()),
                                                 static_cast<size_t>(bytes.size()), &error)};
    if (PARSE_ERR(error)) {
        return true;
    }
    return false;
}

bool Core::sendMessage(uint32_t friendId, const QString& message, const QByteArray& msgV3Id,
                       quint32 msgV3Time, ReceiptNum& receipt)
{
    QMutexLocker ml(&coreLoopLock);
    return sendMessageWithType(friendId, message, TOX_MESSAGE_TYPE_NORMAL, msgV3Id, msgV3Time, receipt);
}

bool Core::sendAction(uint32_t friendId, const QString& action, const QByteArray& msgV3Id,
                      quint32 msgV3Time, ReceiptNum& receipt)
{
    QMutexLocker ml(&coreLoopLock);
    return sendMessageWithType(friendId, action, TOX_MESSAGE_TYPE_ACTION, msgV3Id, msgV3Time, receipt);
}

/**
 * @brief KHANDAQ (0.2.57): confirms a msgV3 text the way the phones do (HelperMessage
 * send_msgv3_high_level_ack): a message of the third type, "_" with the trailer that names the id
 * of the text, at the time of the confirmation. Only the fork of toxcore sends this type; an
 * upstream one would refuse it.
 */
void Core::sendHighLevelAck(uint32_t friendId, const QByteArray& msgV3Id)
{
#ifdef TOX_MSGV3_MSGID_LENGTH
    QMutexLocker ml{&coreLoopLock};
    const QByteArray ack =
        MsgV3::withTrailer(QByteArrayLiteral("_"), msgV3Id,
                           static_cast<quint32>(QDateTime::currentSecsSinceEpoch()));
    Tox_Err_Friend_Send_Message error;
    const uint32_t ackNumber =
        tox_friend_send_message(tox.get(), friendId, TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK,
                                reinterpret_cast<const uint8_t*>(ack.constData()),
                                static_cast<size_t>(ack.size()), &error);
    if (error != TOX_ERR_FRIEND_SEND_MESSAGE_OK) {
        qDebug() << "Core: the msgV3 receipt did not go to friend" << friendId << "error" << error;
        return;
    }
    highLevelAcks[friendId].insert(ackNumber);
#else
    std::ignore = friendId;
    std::ignore = msgV3Id;
#endif
}

bool Core::sendSeenReceipt(uint32_t friendId, const QByteArray& packet)
{
    return sendFriendLosslessPacket(friendId, packet);
}

bool Core::sendFriendLosslessPacket(uint32_t friendId, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};
    Tox_Err_Friend_Custom_Packet error;
    const bool sent =
        tox_friend_send_lossless_packet(tox.get(), friendId,
                                        reinterpret_cast<const uint8_t*>(packet.constData()),
                                        static_cast<size_t>(packet.size()), &error);
    if (!sent) {
        qDebug() << "Core: a lossless packet of" << packet.size() << "bytes did not go to friend"
                 << friendId << "error" << error;
    }
    return sent;
}

void Core::sendTyping(uint32_t friendId, bool typing)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Set_Typing error;
    tox_self_set_typing(tox.get(), friendId, typing, &error);
    if (!PARSE_ERR(error)) {
        emit failedToSetTyping(typing);
    }
}

Core::SendResult Core::sendGroupMessageWithType(int groupId, const QString& message,
                                                Tox_Message_Type type, uint32_t& wireId)
{
    QMutexLocker ml{&coreLoopLock};
    wireId = 0;
    const uint32_t groupNumber = static_cast<uint32_t>(groupId);

    // 0.2.56: a group we leave (QA live F11) takes nothing more from us, nor is it connected
    // again. Its row is gone by then, but for the instance of a group joined by its ID that an
    // invite replaces: the row goes to the new one, and the text waits for it.
    if (ignoresGroup(groupNumber)) {
        qDebug() << "Group" << groupId << "is being left: it takes no text";
        return SendResult::NotReady;
    }

    // Only revive a genuinely disconnected group; a full reconnect on every
    // outgoing message would drop all peer connections each time we type.
    reconnectGroupIfDisconnected(groupNumber);

    // A group message has its own limit, TOX_GROUP_MAX_MESSAGE_LENGTH, larger than the one of a
    // friend message; toxcore refuses a longer one.
    int size = message.toUtf8().size();
    auto maxSize = static_cast<int>(getMaxGroupMessageSize());
    if (size > maxSize) {
        qCritical() << "Core::sendGroupMessageWithType called with message of size:" << size
                    << "when max is:" << maxSize << ". Ignoring.";
        return SendResult::Failed;
    }

    // 0.2.56: toxcore takes a text while it has confirmed nobody else, and says it went. Such a
    // text waits on this device instead, until the group takes it (GroupMessageDispatcher). The
    // members who said they are leaving count for nobody, as in the list (getGroupPeerList):
    // toxcore keeps each until its exit arrives, a minute later when that exit is lost.
    Tox_Err_Group_Is_Connected connectionError;
    const int32_t connection = tox_group_is_connected(tox.get(), groupNumber, &connectionError);
    Tox_Err_Group_Peer_Query peerError;
    uint32_t peerCount = tox_group_peer_count(tox.get(), groupNumber, &peerError);
    if (peerError == TOX_ERR_GROUP_PEER_QUERY_OK && groupLeaveNotices.hidesAny(groupId)) {
        peerCount = static_cast<uint32_t>(getGroupPeerList(groupId).size());
    }
    if (connectionError != TOX_ERR_GROUP_IS_CONNECTED_OK || peerError != TOX_ERR_GROUP_PEER_QUERY_OK
        || !Air::groupTakesText(connection, peerCount)) {
        qDebug() << "Group" << groupId << "takes no text now: connection" << connection << "peers"
                 << peerCount;
        return SendResult::NotReady;
    }

    ToxString cMsg(message);
    Tox_Err_Group_Send_Message error;
    // The id is what the members' edits, deletions and reactions point at (stage 3, item 10).
    uint32_t messageId = 0;
    tox_group_send_message(tox.get(), groupId, type, cMsg.data(), cMsg.size(), &messageId, &error);
    if (!PARSE_ERR(error)) {
        // Neither says anything about the text itself: it may go later.
        if (error == TOX_ERR_GROUP_SEND_MESSAGE_DISCONNECTED
            || error == TOX_ERR_GROUP_SEND_MESSAGE_FAIL_SEND) {
            return SendResult::NotReady;
        }
        emit groupSentFailed(groupId);
        return SendResult::Failed;
    }
    wireId = messageId;
    // KHANDAQ (inbox #74): the key the text went under is ours in the group.
    noteGroupSelfKey(groupNumber);
    return SendResult::Sent;
}

Core::SendResult Core::sendGroupMessage(int groupId, const QString& message, uint32_t& wireId)
{
    QMutexLocker ml{&coreLoopLock};

    return sendGroupMessageWithType(groupId, message, TOX_MESSAGE_TYPE_NORMAL, wireId);
}

Core::SendResult Core::sendGroupAction(int groupId, const QString& message, uint32_t& wireId)
{
    QMutexLocker ml{&coreLoopLock};

    return sendGroupMessageWithType(groupId, message, TOX_MESSAGE_TYPE_ACTION, wireId);
}

void Core::changeGroupTitle(int groupId, const QString& title)
{
    QMutexLocker ml{&coreLoopLock};

    ToxString cTitle(title);
    Tox_Err_Group_Topic_Set error;
    tox_group_set_topic(tox.get(), groupId, cTitle.data(), cTitle.size(), &error);
    if (!PARSE_ERR(error)) {
        // KHANDAQ (inbox #13, 27.11): the title stayed locally while toxcore kept the topic it
        // had. The group keeps its title now, and the window says it was not changed.
        emit groupTitleChangeFailed(groupId);
        return;
    }
    emit saveRequest();
    // KHANDAQ (inbox #13, 27.11): the title changes now (Group::setName waits for it), with the
    // line of the rename under our name in the group, as its members see it.
    const QString selfName = getGroupSelfName(groupId);
    emit groupTitleChanged(groupId, selfName.isEmpty() ? getUsername() : selfName,
                           getGroupTitle(groupId), getGroupSelfPublicKey(groupId));
}

void Core::removeFriend(uint32_t friendId)
{
    QMutexLocker ml{&coreLoopLock};

    // Asked before toxcore forgets the friend.
    const ToxPk friendPk = getFriendPublicKey(friendId);
    Tox_Err_Friend_Delete error;
    tox_friend_delete(tox.get(), friendId, &error);
    if (!PARSE_ERR(error)) {
        emit failedToRemoveFriend(friendId);
        return;
    }
    // KHANDAQ (0.2.57): a friend added later can get the same number.
    highLevelAcks.remove(friendId);
    getCoreFile()->forgetFriend(friendId);
    // KHANDAQ (29.11.2026): toxcore says nothing of a connection it drops with the friend, so the
    // same person added again starts a new one.
    ownIdConnections.forget(friendPk.getByteArray());

    emit saveRequest();
    emit friendRemoved(friendId);
}

void Core::removeGroup(int groupId)
{
    QMutexLocker ml{&coreLoopLock};

    leaveGroupAfterNotice(groupId);
}

void Core::quitGroupChat(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    // A leave changes what the core holds; the signature stays as it was, and no Core is const.
    const_cast<Core*>(this)->leaveGroupAfterNotice(groupId);
}

/**
 * @brief QA live F11: tells the members that we leave the group, before tox_group_leave.
 *
 * toxcore's QUIT that follows is the same one tox_kill sends when the app closes, and Android and iOS
 * read a QUIT without this notice as an app that closed. Not for the rejoin of a stuck instance
 * (joinGroupchat), where we stay. Called with coreLoopLock held.
 * @return Whether toxcore queued the notice.
 */
bool Core::sendGroupLeaveNotice(int groupId) const
{
    const QByteArray notice = Air::groupLeaveNoticePacket();
    Tox_Err_Group_Send_Custom_Packet error;
    const bool sent = tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(groupId), true,
                                                   reinterpret_cast<const uint8_t*>(notice.constData()),
                                                   static_cast<size_t>(notice.size()), &error);
    qDebug() << "Group" << groupId << "leave notice sent:" << sent << "error:" << static_cast<int>(error);
    return sent;
}

bool Core::sendGroupCustomPrivatePacket(int groupId, const ToxPk& member, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};
    if (member.isEmpty() || packet.isEmpty()) {
        return false;
    }
    const auto group = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId = tox_group_peer_by_public_key(tox.get(), group, member.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK || !isGroupPeerOnline(groupId, static_cast<int>(peerId))) {
        return false;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    const bool sent = tox_group_send_custom_private_packet(
        tox.get(), group, peerId, true, reinterpret_cast<const uint8_t*>(packet.constData()),
        static_cast<size_t>(packet.size()), &error);
    if (!sent) {
        qDebug() << "Core: a private custom packet of" << packet.size() << "bytes did not go in group"
                 << groupId << "error" << static_cast<int>(error);
    }
    return sent;
}

void Core::setGroupFileEnd(GroupFileEnd made)
{
    QMutexLocker ml{&coreLoopLock};
    groupFileEnd = std::move(made);
}

bool Core::sendGroupCustomPacket(int groupId, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};
    Tox_Err_Group_Send_Custom_Packet error;
    const bool sent =
        tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(groupId), true,
                                     reinterpret_cast<const uint8_t*>(packet.constData()),
                                     static_cast<size_t>(packet.size()), &error);
    if (!sent) {
        qDebug() << "Core: a custom packet of" << packet.size() << "bytes did not go to group"
                 << groupId << "error" << static_cast<int>(error);
    }
    return sent;
}

/**
 * @brief QA live F11: our leave of a group, the notice first.
 *
 * toxcore deletes a group at the tox_iterate after tox_group_leave, and with it the connections
 * that still carry the notice. So the group stays while toxcore may resend the notice, and is left
 * when its time comes (process()); nothing of it is shown meanwhile (ignoresGroup), and the profile
 * keeps its chat id. A notice that was not queued has nothing to wait for, and neither has one for
 * a group without another member: toxcore takes that as sent, and nobody gets it nor resends it,
 * while the group could connect to members only to leave them. Such a group is left at once, and
 * the save follows the tox_iterate that deletes it (iterateTox). Called with coreLoopLock held.
 */
void Core::leaveGroupAfterNotice(int groupId)
{
    const uint32_t groupNumber = static_cast<uint32_t>(groupId);
    groupLeaveNotices.forgetGroup(groupId);
    // A join by ID asked our friends for an invite: a late one must not join the group again, as
    // on iOS (OCTSubmanagerGroupsImpl).
    forgetFriendAssistedJoin(groupChatId(tox.get(), groupNumber));
    // 0.2.56: nor does the next start join it again.
    forgetUnsyncedGroupJoin(groupChatId(tox.get(), groupNumber));
    groupJoinRefusals.forget(groupChatId(tox.get(), groupNumber));
    // KHANDAQ (beta feedback 2026-11-22): nor does a later join take the name it had of its own.
    if (groupSelfNames.forget(groupChatId(tox.get(), groupNumber))) {
        emit groupSelfNamesChanged(groupSelfNames.store());
    }
    if (sendGroupLeaveNotice(groupId)) {
        // Our own peer counts as one.
        Tox_Err_Group_Peer_Query peerError;
        const uint32_t peerCount = tox_group_peer_count(tox.get(), groupNumber, &peerError);
        const QByteArray chatId = groupChatId(tox.get(), groupNumber);
        if (peerError == TOX_ERR_GROUP_PEER_QUERY_OK && peerCount > 1 && !chatId.isEmpty()) {
            pendingGroupLeaves.record(groupId, chatId, QByteArray(), monotonicMs());
            qDebug() << "Group" << groupId << "leave pending for"
                     << Air::PendingGroupLeaves::delayMs << "ms";
            emit pendingGroupLeavesChanged(getPendingGroupLeaves());
            return;
        }
    }
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, toxcore's loop never runs to let go of the group, and the save
    // would bring it back: the profile keeps its chat id, and a start whose network runs finishes the leave
    // (leaveStoredGroups).
    const bool held = networkHeld != ToxOptions::ProxyFault::None;
    const QByteArray keptChatId = held ? groupChatId(tox.get(), groupNumber) : QByteArray();
    Tox_Err_Group_Leave error;
    tox_group_leave(tox.get(), groupNumber, nullptr, 0, &error);
    if (PARSE_ERR(error)) {
        exitingGroups.insert(groupId, keptChatId);
        if (!keptChatId.isEmpty()) {
            emit pendingGroupLeavesChanged(getPendingGroupLeaves());
        }
    }
}

/**
 * @brief QA live F11: a leave that waited for its notice, done now.
 *
 * Unless the number no longer holds that group: it is never looked up again by the chat id, which
 * may be a group joined since. toxcore lets go of the group at the next tox_iterate (iterateTox).
 * Called with coreLoopLock held.
 * @param event What brought the leave on, for the log.
 */
void Core::leaveRecordedGroup(const Air::PendingGroupLeaves::Leave& leave, const char* event)
{
    const uint32_t groupNumber = static_cast<uint32_t>(leave.group);
    if (groupChatId(tox.get(), groupNumber) != leave.chatId) {
        qDebug() << "Group" << leave.group << "leave" << event << "- the group is gone";
        emit pendingGroupLeavesChanged(getPendingGroupLeaves());
        return;
    }
    const QByteArray& part = leave.partMessage;
    const uint8_t* const partData =
        part.isEmpty() ? nullptr : reinterpret_cast<const uint8_t*>(part.constData());
    Tox_Err_Group_Leave error;
    const bool left = tox_group_leave(tox.get(), groupNumber, partData,
                                      static_cast<size_t>(part.size()), &error);
    qDebug() << "Group" << leave.group << "leave" << event << "- left:" << left
             << "error:" << static_cast<int>(error);
    if (left) {
        exitingGroups.insert(leave.group, leave.chatId);
    } else {
        emit pendingGroupLeavesChanged(getPendingGroupLeaves());
    }
}

/**
 * @brief QA live F11: the join of a group that we are leaving.
 *
 * The members were told that we leave, and we stay gone for them until we join again: so the old
 * instance is left now, without another notice, and @a join runs once toxcore deleted it, after the
 * next tox_iterate (iterateTox), since toxcore refuses to join a chat id it still has. The group
 * shows when it is joined (groupJoined). Called with coreLoopLock held.
 * @return The number of the old instance then; UINT32_MAX when we are not leaving the group, and
 * the caller joins it at once.
 */
uint32_t Core::replaceLeavingGroup(const QByteArray& chatId, std::function<void()> join)
{
    Air::PendingGroupLeaves::Leave cancelled;
    if (pendingGroupLeaves.cancel(chatId, &cancelled)) {
        const uint32_t groupNumber = static_cast<uint32_t>(cancelled.group);
        bool left = false;
        Tox_Err_Group_Leave error = TOX_ERR_GROUP_LEAVE_OK;
        if (groupChatId(tox.get(), groupNumber) == chatId) {
            left = tox_group_leave(tox.get(), groupNumber, nullptr, 0, &error);
        }
        qDebug() << "Group" << cancelled.group << "leave cancelled by rejoin - left:" << left
                 << "error:" << static_cast<int>(error);
        emit pendingGroupLeavesChanged(getPendingGroupLeaves());
        if (!left) {
            return std::numeric_limits<uint32_t>::max();
        }
        exitingGroups.insert(cancelled.group, QByteArray());
        joinsAfterGroupLeaves.push_back(std::move(join));
        return groupNumber;
    }
    for (auto it = exitingGroups.begin(); it != exitingGroups.end(); ++it) {
        if (groupChatId(tox.get(), static_cast<uint32_t>(it.key())) != chatId) {
            continue;
        }
        if (!it.value().isEmpty()) {
            // Joined again: it is not left at the next start.
            it.value().clear();
            emit pendingGroupLeavesChanged(getPendingGroupLeaves());
        }
        joinsAfterGroupLeaves.push_back(std::move(join));
        return static_cast<uint32_t>(it.key());
    }
    return std::numeric_limits<uint32_t>::max();
}

/**
 * @brief QA live F11: whether toxcore's callbacks for this group are ignored: we leave it, and for
 * the person it is gone. No UI, history, notification, receipt or answer to a packet comes of it.
 * Called with coreLoopLock held.
 */
bool Core::ignoresGroup(uint32_t groupNumber) const
{
    const int group = static_cast<int>(groupNumber);
    return pendingGroupLeaves.containsGroup(group) || exitingGroups.contains(group);
}

void Core::leaveStoredGroups(const QString& stored)
{
    QMutexLocker ml{&coreLoopLock};

    for (const QByteArray& chatId : Air::PendingGroupLeaves::parseStore(stored)) {
        const uint8_t* const id = reinterpret_cast<const uint8_t*>(chatId.constData());
        Tox_Err_Group_State_Queries stateError;
        const uint32_t groupNumber = tox_group_by_chat_id(tox.get(), id, &stateError);
        if (stateError != TOX_ERR_GROUP_STATE_QUERIES_OK
            || groupNumber == std::numeric_limits<uint32_t>::max()) {
            qDebug() << "Group leave finished at start - the group is gone";
            continue;
        }
        Tox_Err_Group_Leave error;
        const bool left = tox_group_leave(tox.get(), groupNumber, nullptr, 0, &error);
        qDebug() << "Group" << groupNumber << "leave finished at start - left:" << left
                 << "error:" << static_cast<int>(error);
        if (left) {
            exitingGroups.insert(static_cast<int>(groupNumber), chatId);
        }
    }
    const QString kept = getPendingGroupLeaves();
    if (kept != stored) {
        emit pendingGroupLeavesChanged(kept);
    }
}

void Core::rejoinStoredGroups(const QString& stored, const QString& passwords,
                              const QString& waiting)
{
    QMutexLocker ml{&coreLoopLock};

    const QHash<QByteArray, QByteArray> storedPasswords =
        Air::GroupPasswords::parseStore(passwords);
    // KHANDAQ (GRP-10, section 4, rule 9.6): and a join after Enter password waits again.
    const QHash<QByteArray, QString> storedWaiting = Air::WaitingGroupJoins::parseStore(waiting);
    for (const QByteArray& chatId : Air::PendingGroupLeaves::parseStore(stored)) {
        const uint8_t* const id = reinterpret_cast<const uint8_t*>(chatId.constData());
        Tox_Err_Group_State_Queries stateError;
        const uint32_t loaded = tox_group_by_chat_id(tox.get(), id, &stateError);
        if (stateError == TOX_ERR_GROUP_STATE_QUERIES_OK
            && loaded != std::numeric_limits<uint32_t>::max()) {
            qDebug() << "Group" << loaded << "joined by its ID had synced before the app closed";
            continue;
        }
        // KHANDAQ (beta feedback 2026-11-22): with the name we have there.
        const ToxString cSelfName(groupSelfNameFor(chatId));
        // KHANDAQ (parity GRP-05): and with the password it was joined with.
        const QByteArray password = storedPasswords.value(chatId);
        Tox_Err_Group_Join error;
        const uint32_t groupNumber =
            tox_group_join(tox.get(), id, cSelfName.data(), cSelfName.size(),
                           passwordData(password), static_cast<size_t>(password.size()), &error);
        qDebug() << "Group joined by its ID again at start:" << groupNumber
                 << "error:" << static_cast<int>(error);
        if (error != TOX_ERR_GROUP_JOIN_OK || groupNumber == std::numeric_limits<uint32_t>::max()) {
            continue;
        }
        // KHANDAQ (inbox #74): the key this join gave us.
        noteGroupSelfKey(groupNumber);
        unsyncedGroupJoins.append(chatId);
        Air::GroupInvitation invitation;
        invitation.held = QString::fromUtf8(password);
        const auto waits = storedWaiting.constFind(chatId);
        if (waits != storedWaiting.constEnd()) {
            invitation.waits = true;
            invitation.inviter = waits.value();
            invitation.line = waits.value();
        }
        if (!invitation.isEmpty()) {
            groupInvitations.insert(chatId, invitation);
        }
        // Friends come online later: their invite is asked for then as well.
        requestGroupInviteFromFriends(chatId);
    }
    const QString kept = getUnsyncedGroupJoins();
    if (kept != stored) {
        emit unsyncedGroupJoinsChanged(kept);
    }
    const QString keptPasswords = getUnsyncedGroupPasswords();
    if (keptPasswords != passwords) {
        emit unsyncedGroupPasswordsChanged(keptPasswords);
    }
    const QString keptWaiting = getWaitingGroupJoins();
    if (keptWaiting != waiting) {
        emit waitingGroupJoinsChanged(keptWaiting);
    }
}

QString Core::getUnsyncedGroupJoins() const
{
    QMutexLocker ml{&coreLoopLock};

    // The same lines as the leaves: the chat ids in hex.
    return Air::PendingGroupLeaves::store(unsyncedGroupJoins);
}

QString Core::getUnsyncedGroupPasswords() const
{
    QMutexLocker ml{&coreLoopLock};

    QHash<QByteArray, QByteArray> passwords;
    for (auto it = groupInvitations.constBegin(); it != groupInvitations.constEnd(); ++it) {
        if (!it->held.isEmpty()) {
            passwords.insert(it.key(), it->held.toUtf8());
        }
    }
    return Air::GroupPasswords::store(passwords);
}

QString Core::getWaitingGroupJoins() const
{
    QMutexLocker ml{&coreLoopLock};

    QHash<QByteArray, QString> lines;
    for (auto it = groupInvitations.constBegin(); it != groupInvitations.constEnd(); ++it) {
        if (it->waits) {
            lines.insert(it.key(), it->line);
        }
    }
    return Air::WaitingGroupJoins::store(lines);
}

bool Core::groupSyncedHere(const QByteArray& chatId) const
{
    return groupWeAreIn(chatId) != std::numeric_limits<uint32_t>::max();
}

bool Core::groupJoinWaits(const QByteArray& chatId, QString* inviterKey) const
{
    QMutexLocker ml{&coreLoopLock};

    const auto it = groupInvitations.constFind(chatId);
    if (it == groupInvitations.constEnd() || !it->waits) {
        return false;
    }
    if (inviterKey) {
        *inviterKey = it->line;
    }
    return true;
}

/**
 * @brief 0.2.56: a group joined by its ID that synced, or that we leave: the profile keeps its
 * chat id no more, nor the password it was joined with. Called with coreLoopLock held.
 */
void Core::forgetUnsyncedGroupJoin(const QByteArray& chatId)
{
    if (!chatId.isEmpty() && unsyncedGroupJoins.removeAll(chatId) > 0) {
        emit unsyncedGroupJoinsChanged(getUnsyncedGroupJoins());
    }
    // KHANDAQ (GRP-10, section 2, rule 6): nor anything of its invitations.
    if (groupInvitations.contains(chatId)) {
        const Air::GroupInvitation before = groupInvitations.take(chatId);
        groupInvitationStepped(chatId, before);
    }
}

void Core::keepGroupPassword(const QByteArray& chatId, const QByteArray& password)
{
    const Air::GroupInvitation before = groupInvitations.value(chatId);
    const QString held = QString::fromUtf8(password);
    if (before.held == held) {
        return;
    }
    groupInvitations[chatId].held = held;
    groupInvitationStepped(chatId, before);
}

QByteArray Core::heldGroupPassword(const QByteArray& chatId) const
{
    return groupInvitations.value(chatId).held.toUtf8();
}

void Core::groupInvitationStepped(const QByteArray& chatId, const Air::GroupInvitation& before)
{
    const auto it = groupInvitations.constFind(chatId);
    const Air::GroupInvitation now =
        it == groupInvitations.constEnd() ? Air::GroupInvitation() : it.value();
    if (it != groupInvitations.constEnd() && now.isEmpty()) {
        groupInvitations.remove(chatId);
    }
    if (now.held != before.held) {
        emit unsyncedGroupPasswordsChanged(getUnsyncedGroupPasswords());
    }
    if (now.waits != before.waits || (now.waits && now.line != before.line)) {
        emit waitingGroupJoinsChanged(getWaitingGroupJoins());
    }
}

void Core::restoreGroupSelfNames(const QString& stored)
{
    QMutexLocker ml{&coreLoopLock};

    groupSelfNames = Air::GroupSelfNames::parseStore(stored);
}

QString Core::getGroupSelfNames() const
{
    QMutexLocker ml{&coreLoopLock};

    return groupSelfNames.store();
}

QHash<QByteArray, QVector<QByteArray>>
Core::restoreOwnGroupKeys(const QHash<QByteArray, QVector<QByteArray>>& kept)
{
    QMutexLocker ml{&coreLoopLock};

    return ownGroupKeys.restore(kept);
}

void Core::noteGroupSelfKey(uint32_t groupNumber)
{
    const QByteArray chatId = groupChatId(tox.get(), groupNumber);
    const ToxPk key = getGroupSelfPublicKey(static_cast<int>(groupNumber));
    const Air::OwnGroupKeys::Noted noted = ownGroupKeys.note(chatId, key.getByteArray());
    if (noted == Air::OwnGroupKeys::Noted::Nothing) {
        return;
    }
    qDebug() << "Group" << groupNumber << "gave us a key of ours we did not know yet"
             << key.toString().left(8);
    emit ownGroupKeyNoted(chatId, key, noted == Air::OwnGroupKeys::Noted::FirstOfGroup);
}

/**
 * @brief The numbers of the groups toxcore holds: those it lists (tox_group_get_grouplist), which
 * are the ones it saves, then the ones joined by their ID that have not synced yet
 * (rejoinStoredGroups). Called with coreLoopLock held.
 */
std::vector<uint32_t> Core::heldGroupNumbers() const
{
    const uint32_t groupCount = tox_group_get_number_groups(tox.get());
    std::vector<uint32_t> groupNumbers(groupCount);
    if (groupCount > 0) {
        tox_group_get_grouplist(tox.get(), groupNumbers.data());
    }
    // 0.2.56: toxcore lists only the groups it saves; one joined by its ID shows before it synced
    // as well.
    for (const QByteArray& chatId : unsyncedGroupJoins) {
        const uint8_t* const id = reinterpret_cast<const uint8_t*>(chatId.constData());
        Tox_Err_Group_State_Queries stateError;
        const uint32_t groupNumber = tox_group_by_chat_id(tox.get(), id, &stateError);
        const bool listed =
            std::find(groupNumbers.begin(), groupNumbers.end(), groupNumber) != groupNumbers.end();
        if (stateError == TOX_ERR_GROUP_STATE_QUERIES_OK
            && groupNumber != std::numeric_limits<uint32_t>::max() && !listed) {
            groupNumbers.push_back(groupNumber);
        }
    }
    return groupNumbers;
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): the name we join the group with, or give it again:
 * its own, else the profile name, else the one toxcore needs for a profile without a name. An
 * empty chat id is a group not founded yet. Called with coreLoopLock held.
 */
QString Core::groupSelfNameFor(const QByteArray& chatId) const
{
    const QString name = groupSelfNames.nameFor(chatId, getUsername());
    return name.isEmpty() ? tr("User") : name;
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): gives the group the name we should have there
 * (groupSelfNameFor) when toxcore holds another: a name the profile had before, or the one a
 * join took. Not to a group we are leaving. Called with coreLoopLock held.
 * @return Whether toxcore took a new name, which the next save keeps.
 */
bool Core::applyGroupSelfName(uint32_t groupNumber)
{
    if (ignoresGroup(groupNumber)) {
        return false;
    }
    const QByteArray chatId = groupChatId(tox.get(), groupNumber);
    if (chatId.isEmpty()) {
        return false;
    }
    const QString wanted = groupSelfNameFor(chatId);
    if (!Air::needsGroupSelfName(getGroupSelfName(static_cast<int>(groupNumber)), wanted)) {
        return false;
    }
    const ToxString cName(wanted);
    Tox_Err_Group_Self_Name_Set error;
    tox_group_self_set_name(tox.get(), groupNumber, cName.data(), cName.size(), &error);
    qDebug() << "Group" << groupNumber << "given our name, error" << static_cast<int>(error);
    return groupSelfNameHeld(error);
}

QString Core::getPendingGroupLeaves() const
{
    QMutexLocker ml{&coreLoopLock};

    QList<QByteArray> chatIds = pendingGroupLeaves.chatIds();
    for (const QByteArray& chatId : exitingGroups) {
        if (!chatId.isEmpty() && !chatIds.contains(chatId)) {
            chatIds.append(chatId);
        }
    }
    return Air::PendingGroupLeaves::store(chatIds);
}

void Core::leavePendingGroupsNow()
{
    if (QThread::currentThread() != coreThread.get() && coreThread->isRunning()) {
        // The tox_iterate below calls back as the loop does: on the thread of the node.
        QMetaObject::invokeMethod(this, &Core::leavePendingGroupsNow, Qt::BlockingQueuedConnection);
        return;
    }

    QMutexLocker ml{&coreLoopLock};

    for (const Air::PendingGroupLeaves::Leave& leave : pendingGroupLeaves.takeAll()) {
        leaveRecordedGroup(leave, "flushed");
    }
    if (!exitingGroups.isEmpty()) {
        iterateTox();
    }
}

/**
 * @brief Returns our username, or an empty string on failure
 */
QString Core::getUsername() const
{
    QMutexLocker ml{&coreLoopLock};

    QString sname;
    if (!tox) {
        return sname;
    }

    int size = tox_self_get_name_size(tox.get());
    if (!size) {
        return {};
    }
    std::vector<uint8_t> nameBuf(size);
    tox_self_get_name(tox.get(), nameBuf.data());
    return ToxString(nameBuf.data(), size).getQString();
}

void Core::setUsername(const QString& username)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): toxcore gets only a name the rules take, as they
    // give it (NFC, without spaces at its ends); the screens never send another. A name kept from
    // before the rules stays as it is until the person saves a new one (§3.5).
    const Names::Verdict verdict = Names::validateOwnName(username);
    if (!verdict.valid) {
        qWarning() << "Own name refused:" << verdict.code;
        emit failedToSetUsername(username);
        return;
    }
    const QString name = verdict.normalized;
    if (name == getUsername()) {
        return;
    }

    ToxString cUsername(name);
    Tox_Err_Set_Info error;
    tox_self_set_name(tox.get(), cUsername.data(), cUsername.size(), &error);
    if (!PARSE_ERR(error)) {
        emit failedToSetUsername(username);
        return;
    }

    // KHANDAQ (beta feedback 2026-11-22): toxcore gives the profile name to friends only. Every
    // group without a name of our own takes it as well; one with its own keeps that.
    for (const uint32_t groupNumber : heldGroupNumbers()) {
        applyGroupSelfName(groupNumber);
    }
    emit usernameSet(name);
    emit saveRequest();
}

/**
 * @brief Returns our Tox ID
 */
ToxId Core::getSelfId() const
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t friendId[TOX_ADDRESS_SIZE] = {0x00};
    tox_self_get_address(tox.get(), friendId);
    return ToxId(friendId, TOX_ADDRESS_SIZE);
}

/**
 * @brief Gets self public key
 * @return Self PK
 */
ToxPk Core::getSelfPublicKey() const
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t selfPk[TOX_PUBLIC_KEY_SIZE] = {0x00};
    tox_self_get_public_key(tox.get(), selfPk);
    return ToxPk(selfPk);
}

QByteArray Core::getSelfDhtId() const
{
    QMutexLocker ml{&coreLoopLock};
    QByteArray dhtKey(TOX_PUBLIC_KEY_SIZE, 0x00);
    tox_self_get_dht_id(tox.get(), reinterpret_cast<uint8_t*>(dhtKey.data()));
    return dhtKey;
}

int Core::getSelfUdpPort() const
{
    QMutexLocker ml{&coreLoopLock};
    Tox_Err_Get_Port error;
    auto port = tox_self_get_udp_port(tox.get(), &error);
    if (!PARSE_ERR(error)) {
        return -1;
    }
    return port;
}

/**
 * @brief Returns our status message, or an empty string on failure
 */
QString Core::getStatusMessage() const
{
    QMutexLocker ml{&coreLoopLock};

    assert(tox != nullptr);

    size_t size = tox_self_get_status_message_size(tox.get());
    if (!size) {
        return {};
    }
    std::vector<uint8_t> nameBuf(size);
    tox_self_get_status_message(tox.get(), nameBuf.data());
    return ToxString(nameBuf.data(), size).getMessageText();
}

/**
 * @brief Returns our user status
 */
Status::Status Core::getStatus() const
{
    QMutexLocker ml{&coreLoopLock};

    return static_cast<Status::Status>(tox_self_get_status(tox.get()));
}

bool Core::cutOff() const
{
    QMutexLocker ml{&coreLoopLock};
    // On Linux and macOS toxcore goes on for a while after a wake as if it were still connected.
    return tox_self_get_connection_status(tox.get()) == TOX_CONNECTION_NONE
           || (wakeSignMs >= 0 && monotonicMs() - wakeSignMs < WakeWatch::sameWakeMs);
}

void Core::setStatusMessage(const QString& message)
{
    QMutexLocker ml{&coreLoopLock};

    if (message == getStatusMessage()) {
        return;
    }

    ToxString cMessage(message);
    Tox_Err_Set_Info error;
    tox_self_set_status_message(tox.get(), cMessage.data(), cMessage.size(), &error);
    if (!PARSE_ERR(error)) {
        emit failedToSetStatusMessage(message);
        return;
    }

    emit saveRequest();
    emit statusMessageSet(message);
}

void Core::setStatus(Status::Status status)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_User_Status userstatus;
    switch (status) {
    case Status::Status::Online:
        userstatus = TOX_USER_STATUS_NONE;
        break;

    case Status::Status::Away:
        userstatus = TOX_USER_STATUS_AWAY;
        break;

    case Status::Status::Busy:
        userstatus = TOX_USER_STATUS_BUSY;
        break;

    default:
        return;
        break;
    }

    tox_self_set_status(tox.get(), userstatus);
    emit saveRequest();
    emit statusSet(status);
}

/**
 * @brief Returns the unencrypted tox save data
 */
QByteArray Core::getToxSaveData()
{
    QMutexLocker ml{&coreLoopLock};

    uint32_t fileSize = tox_get_savedata_size(tox.get());
    QByteArray data;
    data.resize(fileSize);
    tox_get_savedata(tox.get(), reinterpret_cast<uint8_t*>(data.data()));
    return data;
}

void Core::loadFriends()
{
    QMutexLocker ml{&coreLoopLock};

    const size_t friendCount = tox_self_get_friend_list_size(tox.get());
    if (friendCount == 0) {
        return;
    }

    std::vector<uint32_t> ids(friendCount);
    tox_self_get_friend_list(tox.get(), ids.data());
    uint8_t friendPk[TOX_PUBLIC_KEY_SIZE] = {0x00};
    for (size_t i = 0; i < friendCount; ++i) {
        Tox_Err_Friend_Get_Public_Key keyError;
        tox_friend_get_public_key(tox.get(), ids[i], friendPk, &keyError);
        if (!PARSE_ERR(keyError)) {
            continue;
        }
        emit friendAdded(ids[i], ToxPk(friendPk));
        emit friendUsernameChanged(ids[i], getFriendUsername(ids[i]));
        Tox_Err_Friend_Query queryError;
        size_t statusMessageSize = tox_friend_get_status_message_size(tox.get(), ids[i], &queryError);
        if (PARSE_ERR(queryError) && statusMessageSize) {
            std::vector<uint8_t> messageData(statusMessageSize);
            tox_friend_get_status_message(tox.get(), ids[i], messageData.data(), &queryError);
            QString friendStatusMessage = ToxString(messageData.data(), statusMessageSize).getMessageText();
            emit friendStatusMessageChanged(ids[i], friendStatusMessage);
        }
        checkLastOnline(ids[i]);
    }
}

void Core::loadGroups()
{
    QMutexLocker ml{&coreLoopLock};

    bool named = false;
    for (uint32_t groupNumber : heldGroupNumbers()) {
        // QA live F11: a group whose leave the profile kept was left by leaveStoredGroups, and
        // toxcore lists it until the first tox_iterate.
        if (ignoresGroup(groupNumber)) {
            continue;
        }
        // KHANDAQ (beta feedback 2026-11-22): a group saved with a name the profile had before
        // takes the one we should have there. A group we founded hears of no join of ours
        // (onGroupSelfJoin), so it is given here, before any member connects.
        named = applyGroupSelfName(groupNumber) || named;
        // KHANDAQ (inbox #74): our key in each group we are in at a start.
        noteGroupSelfKey(groupNumber);
        Tox_Err_Group_State_Queries error;
        QString name;
        const GroupId persistentId = getGroupPersistentId(groupNumber);
        //: Name of a group that has none; %1 is the start of the group key
        const QString defaultName = tr("Group %1").arg(persistentId.toString().left(8));

        size_t topicSize = tox_group_get_topic_size(tox.get(), groupNumber, &error);
        if (PARSE_ERR(error) && topicSize > 0) {
            std::vector<uint8_t> topicBuf(topicSize);
            if (tox_group_get_topic(tox.get(), groupNumber, topicBuf.data(), &error)) {
                name = ToxString(topicBuf.data(), topicSize).getQString();
            }
        }
        if (name.isEmpty()) {
            size_t nameSize = tox_group_get_name_size(tox.get(), groupNumber, &error);
            if (PARSE_ERR(error) && nameSize > 0) {
                std::vector<uint8_t> nameBuf(nameSize);
                if (tox_group_get_name(tox.get(), groupNumber, nameBuf.data(), &error)) {
                    name = ToxString(nameBuf.data(), nameSize).getQString();
                }
            }
        }
        if (name.isEmpty()) {
            name = defaultName;
        }
        reconnectGroupIfDisconnected(groupNumber);
        emit emptyGroupCreated(groupNumber, persistentId, name);
    }
    if (named) {
        emit saveRequest();
    }
}

void Core::checkLastOnline(uint32_t friendId)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Friend_Get_Last_Online error;
    const uint64_t lastOnline = tox_friend_get_last_online(tox.get(), friendId, &error);
    if (PARSE_ERR(error)) {
        emit friendLastSeenChanged(friendId, QDateTime::fromTime_t(lastOnline));
    }
}

/**
 * @brief Returns the list of friendIds in our friendlist, an empty list on error
 */
QVector<uint32_t> Core::getFriendList() const
{
    QMutexLocker ml{&coreLoopLock};

    QVector<uint32_t> friends;
    friends.resize(tox_self_get_friend_list_size(tox.get()));
    tox_self_get_friend_list(tox.get(), friends.data());
    return friends;
}

GroupId Core::getGroupPersistentId(uint32_t groupNumber) const
{
    QMutexLocker ml{&coreLoopLock};

    std::vector<uint8_t> idBuff(TOX_GROUP_CHAT_ID_SIZE);
    Tox_Err_Group_State_Queries error;
    if (tox_group_get_chat_id(tox.get(), groupNumber, idBuff.data(), &error)) {
        return GroupId{idBuff.data()};
    }
    qCritical() << "Failed to get NGC chat ID of group" << groupNumber;
    return {};
}

QVector<uint32_t> Core::getGroupPeerList(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    const uint32_t count = tox_group_peer_count(tox.get(), groupId, &error);
    if (!PARSE_ERR(error) || count == 0) {
        return {};
    }

    QVector<uint32_t> peers(static_cast<int>(count));
    tox_group_get_peerlist(tox.get(), groupId, peers.data(), &error);
    if (!PARSE_ERR(error)) {
        return {};
    }
    if (!groupLeaveNotices.hidesAny(groupId)) {
        return peers;
    }
    // QA live F11: a member that said it is leaving is not listed (Air::GroupLeaveNotices).
    // KHANDAQ (inbox #105): toxcore lists the confirmed alone: one it lists after its exit is back.
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    QVector<uint32_t> listed;
    listed.reserve(peers.size());
    for (const uint32_t peerId : peers) {
        const ToxPk peerPk = getGroupPeerPk(groupId, static_cast<int>(peerId));
        if (!peerPk.isEmpty()
            && groupLeaveNotices.hidesListed(groupId, peerPk.getByteArray(), now)) {
            continue;
        }
        listed.append(peerId);
    }
    return listed;
}

/**
 * @brief Get number of peers in the conference.
 * @return The number of peers in the conference. UINT32_MAX on failure.
 */
uint32_t Core::getGroupNumberPeers(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    uint32_t count = tox_group_peer_count(tox.get(), groupId, &error);
    if (!PARSE_ERR(error)) {
        return std::numeric_limits<uint32_t>::max();
    }
    if (groupLeaveNotices.hidesAny(groupId)) {
        // QA live F11: without the members that said they are leaving, as getGroupPeerList.
        return static_cast<uint32_t>(getGroupPeerList(groupId).size());
    }

    return count;
}

QVector<QPair<GroupId, QString>> Core::heldGroups() const
{
    QMutexLocker ml{&coreLoopLock};
    QVector<QPair<GroupId, QString>> groups;
    for (const uint32_t groupNumber : heldGroupNumbers()) {
        const GroupId id = getGroupPersistentId(groupNumber);
        if (!id.isEmpty()) {
            groups.append(qMakePair(id, getGroupName(static_cast<int>(groupNumber))));
        }
    }
    return groups;
}

/**
 * @brief Get the NGC group name (shared state set by the founder).
 */
QString Core::getGroupName(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_State_Queries error;
    const size_t nameSize = tox_group_get_name_size(tox.get(), groupId, &error);
    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK || nameSize == 0) {
        return QString{};
    }
    std::vector<uint8_t> nameBuf(nameSize);
    if (!tox_group_get_name(tox.get(), groupId, nameBuf.data(), &error)
        || error != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        return QString{};
    }
    return ToxString(nameBuf.data(), nameSize).getQString().trimmed();
}

QString Core::getGroupTopic(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    const uint32_t groupNumber = static_cast<uint32_t>(groupId);
    Tox_Err_Group_State_Queries error;
    const size_t topicSize = tox_group_get_topic_size(tox.get(), groupNumber, &error);
    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK || topicSize == 0) {
        return QString{};
    }
    std::vector<uint8_t> topicBuf(topicSize);
    if (!tox_group_get_topic(tox.get(), groupNumber, topicBuf.data(), &error)
        || error != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        return QString{};
    }
    // As the start of the app reads it (loadGroups).
    return ToxString(topicBuf.data(), topicSize).getQString();
}

QString Core::getGroupTitle(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    const QString topic = getGroupTopic(groupId);
    return topic.isEmpty() ? getGroupName(groupId) : topic;
}

/**
 * @brief Get the name of a peer of a group
 */
QString Core::getGroupPeerName(int groupId, int peerId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    size_t length = tox_group_peer_get_name_size(tox.get(), groupId, peerId, &error);
    if (!PARSE_ERR(error) || !length) {
        return QString{};
    }

    std::vector<uint8_t> nameBuf(length);
    if (!tox_group_peer_get_name(tox.get(), groupId, peerId, nameBuf.data(), &error)) {
        return QString{};
    }

    return ToxString(nameBuf.data(), length).getQString();
}

/**
 * @brief Get the public key of a peer of a group
 */
ToxPk Core::getGroupSelfPublicKey(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t selfPk[TOX_GROUP_PEER_PUBLIC_KEY_SIZE] = {0x00};
    Tox_Err_Group_Self_Query error;
    if (!tox_group_self_get_public_key(tox.get(), static_cast<uint32_t>(groupId), selfPk, &error)) {
        return ToxPk{};
    }
    return ToxPk(selfPk);
}

QVector<ToxPk> Core::getGroupPreviousSelfKeys(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    QVector<ToxPk> keys;
    const QByteArray chatId = groupChatId(tox.get(), static_cast<uint32_t>(groupId));
    const QByteArray current = getGroupSelfPublicKey(groupId).getByteArray();
    for (const QByteArray& key : ownGroupKeys.previous(chatId, current)) {
        keys.append(ToxPk(key));
    }
    return keys;
}

QVector<ToxPk> Core::getOwnGroupKeys(const QByteArray& chatId) const
{
    QMutexLocker ml{&coreLoopLock};

    QVector<ToxPk> keys;
    for (const QByteArray& key : ownGroupKeys.previous(chatId, QByteArray())) {
        keys.append(ToxPk(key));
    }
    return keys;
}

bool Core::isGroupPreviousSelfKey(int groupId, const ToxPk& key) const
{
    QMutexLocker ml{&coreLoopLock};

    const QByteArray chatId = groupChatId(tox.get(), static_cast<uint32_t>(groupId));
    return ownGroupKeys.isPrevious(chatId, key.getByteArray(),
                                   getGroupSelfPublicKey(groupId).getByteArray());
}

QString Core::getGroupSelfName(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    const uint32_t groupNumber = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Self_Query error;
    const size_t size = tox_group_self_get_name_size(tox.get(), groupNumber, &error);
    if (error != TOX_ERR_GROUP_SELF_QUERY_OK || size == 0) {
        return QString();
    }
    std::vector<uint8_t> name(size);
    if (!tox_group_self_get_name(tox.get(), groupNumber, name.data(), &error)) {
        return QString();
    }
    return ToxString(name.data(), size).getQString();
}

ToxPk Core::getGroupPeerPk(int groupId, int peerId) const
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t friendPk[TOX_GROUP_PEER_PUBLIC_KEY_SIZE] = {0x00};
    Tox_Err_Group_Peer_Query error;
    if (!tox_group_peer_get_public_key(tox.get(), groupId, peerId, friendPk, &error)) {
        return ToxPk{};
    }

    return ToxPk(friendPk);
}

/**
 * @brief Is this public key currently a member of the group?
 *
 * Conservative on purpose: only an explicit PEER_NOT_FOUND counts as "gone" — any other failure is an
 * unknown, and reporting "gone" for it would overstate what we know.
 *
 * KHANDAQ (audit F-5): deliberately NOT used to decide who owns an NGC file assembly. Absence from the
 * peer list is not evidence that a sender is finished with a transfer: toxcore drops a peer after
 * GC_CONFIRMED_PEER_TIMEOUT (~58s) of silence, which an ordinary link blip or a suspended device produces,
 * and letting that reassign a live transfer locked honest senders out of their own files. Ownership is
 * decided by the bound public key alone (see ngcSenderMatchesAssembly).
 */
bool Core::isGroupPeerPresent(int groupId, const ToxPk& peerPk) const
{
    QMutexLocker ml{&coreLoopLock};

    if (peerPk.isEmpty()) {
        return false;
    }

    Tox_Err_Group_Peer_Query error;
    (void)tox_group_peer_by_public_key(tox.get(), static_cast<uint32_t>(groupId), peerPk.getData(), &error);
    return error != TOX_ERR_GROUP_PEER_QUERY_PEER_NOT_FOUND;
}

/**
 * @brief Get the names of the peers of a group
 */
QStringList Core::getGroupPeerNames(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    assert(tox != nullptr);

    const QVector<uint32_t> peers = getGroupPeerList(groupId);
    QStringList names;
    names.reserve(peers.size());
    for (uint32_t peerId : peers) {
        names.append(getGroupPeerName(groupId, static_cast<int>(peerId)));
    }
    return names;
}

bool Core::getGroupAvEnabled(int groupId) const
{
    std::ignore = groupId;
    return false;
}

uint32_t Core::getGroupSelfPeerId(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Self_Query error;
    const uint32_t peerId =
        tox_group_self_get_peer_id(tox.get(), static_cast<uint32_t>(groupId), &error);
    if (error != TOX_ERR_GROUP_SELF_QUERY_OK) {
        return std::numeric_limits<uint32_t>::max();
    }
    return peerId;
}

Tox_Group_Role Core::getGroupSelfRole(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Self_Query error;
    const Tox_Group_Role role =
        tox_group_self_get_role(tox.get(), static_cast<uint32_t>(groupId), &error);
    // Unknown is treated as an ordinary member: it shows nothing that member could not do.
    return error == TOX_ERR_GROUP_SELF_QUERY_OK ? role : TOX_GROUP_ROLE_USER;
}

Tox_Group_Role Core::getGroupPeerRole(int groupId, int peerId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    const Tox_Group_Role role = tox_group_peer_get_role(tox.get(), static_cast<uint32_t>(groupId),
                                                        static_cast<uint32_t>(peerId), &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK ? role : TOX_GROUP_ROLE_USER;
}

bool Core::isGroupPeerOnline(int groupId, int peerId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    const Tox_Connection connection =
        tox_group_peer_get_connection_status(tox.get(), static_cast<uint32_t>(groupId),
                                             static_cast<uint32_t>(peerId), &error);
    // toxcore says TCP for any member it has no direct path to (Air::groupPeerReachable).
    return error == TOX_ERR_GROUP_PEER_QUERY_OK
           && Air::groupPeerReachable(static_cast<int>(connection), lastGroupRelays);
}

Air::MemberLink Core::getGroupPeerLink(int groupId, int peerId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Peer_Query error;
    const Tox_Connection connection =
        tox_group_peer_get_connection_status(tox.get(), static_cast<uint32_t>(groupId),
                                             static_cast<uint32_t>(peerId), &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK
               ? Air::memberLinkOf(static_cast<int>(connection), lastGroupRelays)
               : Air::MemberLink::None;
}

bool Core::isGroupMemberOnline(int groupId, const ToxPk& memberPk) const
{
    QMutexLocker ml{&coreLoopLock};

    if (memberPk.isEmpty()) {
        return false;
    }
    Tox_Err_Group_Peer_Query error;
    const uint32_t peerId = tox_group_peer_by_public_key(tox.get(), static_cast<uint32_t>(groupId),
                                                         memberPk.getData(), &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK
           && isGroupPeerOnline(groupId, static_cast<int>(peerId));
}

quint64 Core::getGroupPresenceStamp(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    // FNV-1a over the state, in the order read: enough to tell one state from the next.
    quint64 stamp = 14695981039346656037ULL;
    const auto mix = [&stamp](qint64 value) {
        stamp ^= static_cast<quint64>(value);
        stamp *= 1099511628211ULL;
    };
    mix(getGroupConnection(groupId));
    mix(getGroupSelfPeerId(groupId));
    mix(static_cast<qint64>(getGroupSelfRole(groupId)));
    mix(static_cast<qint64>(getGroupVoiceState(groupId)));
    mix(static_cast<qint64>(getGroupPrivacyState(groupId)));
    mix(getGroupNumberPeers(groupId));
    for (const uint32_t peerId : getGroupPeerList(groupId)) {
        mix(peerId);
        mix(isGroupPeerOnline(groupId, static_cast<int>(peerId)) ? 1 : 0);
        mix(static_cast<qint64>(getGroupPeerRole(groupId, static_cast<int>(peerId))));
    }
    return stamp;
}

int Core::getGroupConnection(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Is_Connected error;
    const int32_t connection =
        tox_group_is_connected(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_IS_CONNECTED_OK ? connection : -1;
}

Tox_Group_Voice_State Core::getGroupVoiceState(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_State_Queries error;
    const Tox_Group_Voice_State voice =
        tox_group_get_voice_state(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? voice : TOX_GROUP_VOICE_STATE_ALL;
}

Tox_Group_Privacy_State Core::getGroupPrivacyState(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_State_Queries error;
    const Tox_Group_Privacy_State privacy =
        tox_group_get_privacy_state(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? privacy : TOX_GROUP_PRIVACY_STATE_PUBLIC;
}

bool Core::isGroupPublic(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (12.12.2026, rule 38): a group without its shared state here reports toxcore's
    // default privacy, public, which is none of the group's: not public until it synced.
    if (groupId < 0 || !groupSynced(tox.get(), static_cast<uint32_t>(groupId))) {
        return false;
    }
    Tox_Err_Group_State_Queries error;
    const Tox_Group_Privacy_State privacy =
        tox_group_get_privacy_state(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK && privacy == TOX_GROUP_PRIVACY_STATE_PUBLIC;
}

Tox_Group_Topic_Lock Core::getGroupTopicLock(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_State_Queries error;
    const Tox_Group_Topic_Lock lock =
        tox_group_get_topic_lock(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? lock : TOX_GROUP_TOPIC_LOCK_DISABLED;
}

QString Core::getGroupPassword(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    return QString::fromUtf8(groupPassword(tox.get(), static_cast<uint32_t>(groupId)));
}

int Core::getGroupPeerLimit(int groupId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_State_Queries error;
    const uint16_t limit =
        tox_group_get_peer_limit(tox.get(), static_cast<uint32_t>(groupId), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? limit : 0;
}

uint32_t Core::getMaxGroupMessageSize()
{
    return TOX_GROUP_MAX_MESSAGE_LENGTH;
}

bool Core::setGroupPeerRole(int groupId, int peerId, Tox_Group_Role role)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Mod_Set_Role error;
    tox_group_mod_set_role(tox.get(), static_cast<uint32_t>(groupId), static_cast<uint32_t>(peerId),
                           role, &error);
    if (error != TOX_ERR_GROUP_MOD_SET_ROLE_OK) {
        qWarning() << "Group" << groupId << "could not set the role of peer" << peerId << ":" << error;
        return false;
    }
    emit saveRequest();
    return true;
}

bool Core::kickGroupPeer(int groupId, int peerId)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk removed = getGroupPeerPk(groupId, peerId);
    Tox_Err_Group_Mod_Kick_Peer error;
    tox_group_mod_kick_peer(tox.get(), static_cast<uint32_t>(groupId),
                            static_cast<uint32_t>(peerId), &error);
    if (error != TOX_ERR_GROUP_MOD_KICK_PEER_OK) {
        qWarning() << "Group" << groupId << "could not remove peer" << peerId << ":" << error;
        return false;
    }
    // KHANDAQ (inbox #50): toxcore calls back no removal of ours (gc_kick_peer drops the peer with
    // no exit and no moderation event) and lists the member until its next iteration. They are
    // gone at once (Air::GroupLeaveNotices), and from the members known on this device.
    if (!removed.isEmpty()) {
        groupLeaveNotices.removed(groupId, removed.getByteArray(),
                                  QDateTime::currentMSecsSinceEpoch());
        emit groupMemberLeft(groupId, removed);
    }
    emit saveRequest();
    return true;
}

bool Core::setGroupPrivacyState(int groupId, Tox_Group_Privacy_State privacyState)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Founder_Set_Privacy_State error;
    tox_group_founder_set_privacy_state(tox.get(), static_cast<uint32_t>(groupId), privacyState,
                                        &error);
    if (error != TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_OK) {
        qWarning() << "Group" << groupId << "could not set the privacy state" << privacyState << ":"
                   << error;
        return false;
    }
    emit saveRequest();
    return true;
}

/**
 * toxcore holds a setting at FAIL_SEND too, and the members ask for it as they hear of its version:
 * so what toxcore holds after the call says how it went, not its answer alone.
 */
bool Core::groupSettingSet(int groupId, const char* setting, int error, bool held)
{
    if (!held) {
        qWarning() << "Group" << groupId << "could not set the" << setting << "- error:" << error;
        return false;
    }
    if (error != 0) {
        qDebug() << "Group" << groupId << "has the" << setting << "set, after error:" << error;
    }
    emit saveRequest();
    return true;
}

bool Core::setGroupPassword(int groupId, const QString& typed)
{
    QMutexLocker ml{&coreLoopLock};

    const uint32_t groupNumber = static_cast<uint32_t>(groupId);
    const QByteArray password = Air::groupPasswordBytes(typed);
    Tox_Err_Group_Founder_Set_Password error;
    tox_group_founder_set_password(tox.get(), groupNumber, passwordData(password),
                                   static_cast<size_t>(password.size()), &error);
    return groupSettingSet(groupId, "password", static_cast<int>(error),
                           groupPassword(tox.get(), groupNumber) == password);
}

bool Core::setGroupPeerLimit(int groupId, int limit)
{
    QMutexLocker ml{&coreLoopLock};

    // toxcore takes 0, and then lets nobody in.
    if (limit < 1 || limit > Air::groupPeerLimitMax) {
        qWarning() << "Group" << groupId << "takes no member limit of" << limit;
        return false;
    }
    Tox_Err_Group_Founder_Set_Peer_Limit error;
    tox_group_founder_set_peer_limit(tox.get(), static_cast<uint32_t>(groupId),
                                     static_cast<uint16_t>(limit), &error);
    return groupSettingSet(groupId, "member limit", static_cast<int>(error),
                           getGroupPeerLimit(groupId) == limit);
}

bool Core::setGroupVoiceState(int groupId, Tox_Group_Voice_State voiceState)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Founder_Set_Voice_State error;
    tox_group_founder_set_voice_state(tox.get(), static_cast<uint32_t>(groupId), voiceState,
                                      &error);
    return groupSettingSet(groupId, "voice state", static_cast<int>(error),
                           getGroupVoiceState(groupId) == voiceState);
}

bool Core::setGroupTopicLock(int groupId, Tox_Group_Topic_Lock topicLock)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Founder_Set_Topic_Lock error;
    tox_group_founder_set_topic_lock(tox.get(), static_cast<uint32_t>(groupId), topicLock, &error);
    return groupSettingSet(groupId, "topic lock", static_cast<int>(error),
                           getGroupTopicLock(groupId) == topicLock);
}

bool Core::setGroupSelfName(int groupId, const QString& typed)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): as setUsername, only a name the rules take.
    const Names::Verdict verdict = Names::validateOwnName(typed);
    if (!verdict.valid) {
        qWarning() << "Group" << groupId << "own name refused:" << verdict.code;
        return false;
    }
    const QString name = verdict.normalized;
    const uint32_t groupNumber = static_cast<uint32_t>(groupId);
    const QByteArray chatId = groupChatId(tox.get(), groupNumber);
    if (chatId.isEmpty() || ignoresGroup(groupNumber)) {
        return false;
    }
    if (name != getGroupSelfName(groupId)) {
        const ToxString cName(name);
        Tox_Err_Group_Self_Name_Set error;
        tox_group_self_set_name(tox.get(), groupNumber, cName.data(), cName.size(), &error);
        if (!groupSelfNameHeld(error)) {
            qWarning() << "Group" << groupId << "refused our name there, error"
                       << static_cast<int>(error);
            return false;
        }
        emit saveRequest();
    }
    if (groupSelfNames.choose(chatId, name, getUsername())) {
        emit groupSelfNamesChanged(groupSelfNames.store());
    }
    return true;
}

bool Core::sendGroupPrivateMessage(int groupId, const ToxPk& peerPk, const QString& message)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxString cMessage(message);
    if (peerPk.isEmpty() || cMessage.size() == 0) {
        return false;
    }
    // KHANDAQ (30.11.2026): at most 1371 bytes, one less than a group message: every released
    // toxcore refuses a private message of 1372 on arrival (Air::groupPrivateMessageLimitBytes).
    if (cMessage.size() > static_cast<size_t>(Air::groupPrivateMessageLimitBytes)) {
        qWarning() << "Group" << groupId << "private message not sent:" << cMessage.size()
                   << "bytes, over the limit of" << Air::groupPrivateMessageLimitBytes;
        return false;
    }
    // KHANDAQ (29.11.2026, P0): the number is found by the key and read back here, under the lock
    // tox_iterate runs under, so that nobody leaves or joins between the two and the send. Before,
    // the form found it under one lock and sent under another: a member who joined in between
    // with the number of one who left got the message. A member who said they are leaving is
    // not listed (getGroupPeerList), and gets none either.
    const auto group = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId =
        tox_group_peer_by_public_key(tox.get(), group, peerPk.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK
        || getGroupPeerPk(groupId, static_cast<int>(peerId)) != peerPk
        || groupLeaveNotices.hides(groupId, peerPk.getByteArray(),
                                   QDateTime::currentMSecsSinceEpoch())) {
        qWarning() << "Group" << groupId
                   << "private message not sent: the member is not in the group now";
        return false;
    }
    Tox_Err_Group_Send_Private_Message error;
    tox_group_send_private_message(tox.get(), group, peerId, TOX_MESSAGE_TYPE_NORMAL,
                                   cMessage.data(), cMessage.size(), &error);
    if (error != TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_OK) {
        qWarning() << "Group" << groupId << "private message to peer" << peerId << "failed:" << error;
        return false;
    }
    return true;
}

void Core::notePrivateGroupText(const QByteArray& groupChatId, const ToxPk& author,
                                const QString& text)
{
    QMutexLocker ml{&coreLoopLock};

    if (groupChatId.size() != TOX_GROUP_CHAT_ID_SIZE || author.isEmpty()) {
        return;
    }
    privateGroupTexts.note(groupChatId, author.getByteArray(), text);
}

/**
 * @brief Accept a groupchat invite.
 * @param inviteInfo Object which contains info about group invitation
 *
 * @return Conference number on success, UINT32_MAX on failure. An invite into a group we are
 * leaving, or one joined by its ID that never synced, is accepted once toxcore let go of that
 * instance: the number is that instance's then, the group shows when it is joined (groupJoined),
 * and groupInviteAcceptFailed says when it is not. One joined by its ID stays while the inviter
 * is away: the invite is refused at once then.
 */
uint32_t Core::joinGroupchat(const GroupInvite& inviteInfo, const QString& typedPassword)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (GRP-10, section 2, rule 1): a password past 32 bytes is refused as it is typed, and
    // nothing is taken or left for it.
    if (!typedPassword.isNull() && !Air::groupPasswordFits(typedPassword)) {
        qWarning() << "joinGroupchat: a password too long";
        return std::numeric_limits<uint32_t>::max();
    }
    const uint32_t friendId = inviteInfo.getFriendId();
    const QByteArray invite = inviteInfo.getInvite();
    const uint8_t* const inviteData = reinterpret_cast<const uint8_t*>(invite.constData());
    const size_t inviteLength = static_cast<size_t>(invite.length());
    // The chat id of the group when toxcore holds no instance of it: the accept begins one.
    QByteArray newChatId;

    // QA live F11: an invite into a group we are leaving is accepted once toxcore let go of it.
    // The invite starts with the chat id.
    if (invite.size() >= TOX_GROUP_CHAT_ID_SIZE) {
        const QByteArray chatId = invite.left(TOX_GROUP_CHAT_ID_SIZE);
        const uint32_t leavingNum = replaceLeavingGroup(chatId, [this, inviteInfo, typedPassword] {
            acceptDeferredGroupInvite(inviteInfo, std::numeric_limits<uint32_t>::max(),
                                      typedPassword);
        });
        if (leavingNum != std::numeric_limits<uint32_t>::max()) {
            return leavingNum;
        }
        // 0.2.56: toxcore takes an invite into a group it has already (gc_accept_invite does not
        // look, unlike a join by its ID), and would then hold the group twice. It hands over no
        // invite into such a group, but an invitation kept with the profile can be joined after
        // the group was joined by its ID.
        Tox_Err_Group_State_Queries stateError;
        const uint32_t existingNum = tox_group_by_chat_id(
            tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &stateError);
        if (stateError == TOX_ERR_GROUP_STATE_QUERIES_OK
            && existingNum != std::numeric_limits<uint32_t>::max()) {
            Tox_Err_Group_State_Queries nameError;
            if (tox_group_get_name_size(tox.get(), existingNum, &nameError) > 0) {
                // It synced, and holds our place in the group: it opens, as a join by its ID does.
                // KHANDAQ (29.11.2026, inbox #70): the invitation is not taken, and its sender
                // learns our key there, as for one that comes into a group we are in.
                if (groupWeAreIn(chatId) == existingNum) {
                    sendGroupKey(friendId, existingNum, Air::GroupKeyReason::AlreadyMember);
                }
                return joinGroupByChatId(chatId);
            }
            // It never synced, so nothing of it is lost: it is left without a notice, and the
            // invite accepted once toxcore let go of it, as for a group we are leaving. Not while
            // the inviter is away or no longer a friend: toxcore refuses the invite then
            // (FAIL_SEND, the friend not found), and the group would go for nothing.
            Tox_Err_Friend_Query friendError;
            if (tox_friend_get_connection_status(tox.get(), friendId, &friendError)
                == TOX_CONNECTION_NONE) {
                qDebug() << "Group" << existingNum << "is kept: the inviter of its invite is away";
                return std::numeric_limits<uint32_t>::max();
            }
            Tox_Err_Group_Leave leaveError;
            if (tox_group_leave(tox.get(), existingNum, nullptr, 0, &leaveError)) {
                qDebug() << "Group" << existingNum << "that never synced is replaced by an invite";
                exitingGroups.insert(static_cast<int>(existingNum), QByteArray());
                joinsAfterGroupLeaves.push_back([this, inviteInfo, existingNum, typedPassword] {
                    acceptDeferredGroupInvite(inviteInfo, existingNum, typedPassword);
                });
                return existingNum;
            }
        } else {
            newChatId = chatId;
        }
    }

    // KHANDAQ (beta feedback 2026-11-22): a group joined again by an invitation takes the name we
    // had there of our own.
    const ToxString cSelfName(groupSelfNameFor(invite.left(TOX_GROUP_CHAT_ID_SIZE)));
    // KHANDAQ (parity GRP-05): and the password of its join by its ID that waits for the first
    // sync, which this invitation answers. KHANDAQ (GRP-10, section 4, rules 8 and 9): the one
    // typed on the card first; while the join after Enter password waits, the invitation is the
    // answer it waits for, taken by itself.
    const QByteArray inviteChatId = invite.left(TOX_GROUP_CHAT_ID_SIZE);
    const Air::GroupInvitation stepBefore = groupInvitations.value(inviteChatId);
    Air::GroupInvitation& invitation = groupInvitations[inviteChatId];
    const QString inviterKey = getFriendPublicKey(friendId).toString();
    Air::GroupInvitation::Step step;
    if (typedPassword.isNull() && invitation.waits) {
        step = invitation.invited(inviterKey);
    } else {
        invitation.card = inviterKey;
        step = invitation.join(typedPassword);
        invitation.card.clear();
    }
    const QByteArray password = step.password.toUtf8();
    groupInvitationStepped(inviteChatId, stepBefore);
    groupJoinRefusals.forget(inviteChatId);

    qDebug() << QString("Accepting NGC group invite from friend %1").arg(friendId);
    Tox_Err_Group_Invite_Accept error;
    const uint32_t groupNum =
        tox_group_invite_accept(tox.get(), friendId, inviteData, inviteLength, cSelfName.data(),
                                cSelfName.size(), passwordData(password),
                                static_cast<size_t>(password.size()), &error);
    if (!PARSE_ERR(error) || groupNum == std::numeric_limits<uint32_t>::max()) {
        // KHANDAQ (GRP-10): nothing was taken: the steps of the invitation are as they were.
        const Air::GroupInvitation taken = groupInvitations.value(inviteChatId);
        if (stepBefore.isEmpty()) {
            groupInvitations.remove(inviteChatId);
        } else {
            groupInvitations.insert(inviteChatId, stepBefore);
        }
        groupInvitationStepped(inviteChatId, taken);
        // 0.2.56: toxcore keeps the group it began when it could not tell the inviter, who is away
        // (gc_accept_invite): none of the group ever learns of it, and a join by its ID would take
        // it for the group. It is left; toxcore lets go of it at its next turn.
        if (!newChatId.isEmpty()) {
            Tox_Err_Group_State_Queries keptError;
            const uint32_t keptNum = tox_group_by_chat_id(
                tox.get(), reinterpret_cast<const uint8_t*>(newChatId.constData()), &keptError);
            Tox_Err_Group_Leave leaveError;
            if (keptError == TOX_ERR_GROUP_STATE_QUERIES_OK
                && keptNum != std::numeric_limits<uint32_t>::max()
                && tox_group_leave(tox.get(), keptNum, nullptr, 0, &leaveError)) {
                qDebug() << "Group" << keptNum << "begun for a refused invite is left";
                exitingGroups.insert(static_cast<int>(keptNum), QByteArray());
            }
        }
        return std::numeric_limits<uint32_t>::max();
    }

    // KHANDAQ (inbox #74): the key this join gave us, made before the accept returned.
    noteGroupSelfKey(groupNum);
    // Fresh invite accept: toxcore is already handshaking with the inviter,
    // forcing a reconnect here would abort that handshake.
    emit saveRequest();
    emit groupJoined(groupNum, getGroupPersistentId(groupNum));
    // KHANDAQ (inbox #137, 04.12.2026): a group this device did not hold: a new member (rule 8).
    emit groupJoinedAsNewMember(static_cast<int>(groupNum), groupChatId(tox.get(), groupNum));
    // NGC invites carry the group name: show it right away instead of the
    // "Group" fallback name (shared state sync will confirm it later)
    const QString inviteGroupName = inviteInfo.getGroupName().trimmed();
    if (!inviteGroupName.isEmpty()) {
        emit groupTitleChanged(static_cast<int>(groupNum), QString(), inviteGroupName, ToxPk());
    }
    // KHANDAQ (29.11.2026, inbox #70): the contact who invited us learns our key in the group,
    // which toxcore made before tox_group_invite_accept returned: Join on a card, a contact whose
    // invitations are taken at once, and the answer to our join by its ID (184) all come here.
    sendGroupKey(friendId, groupNum, Air::GroupKeyReason::Joined);
    return groupNum;
}

/**
 * @brief 0.2.56: the accept of an invite that waited for toxcore to let go of another instance of
 * its group (joinGroupchat), which returned that instance's number: when toxcore refuses the invite
 * now, groupInviteAcceptFailed says so, as the return of an accept refused at once does. A group
 * joined by its ID that was left for it, numbered joinedByIdNum (UINT32_MAX for a group we leave),
 * is joined by its ID again, and so its row takes the new instance (groupJoined), or lets go of
 * that number (groupRejoinFailed). Called with coreLoopLock held, after the tox_iterate that
 * deleted the other instance (iterateTox).
 */
void Core::acceptDeferredGroupInvite(const GroupInvite& inviteInfo, uint32_t joinedByIdNum,
                                     const QString& typedPassword)
{
    if (joinGroupchat(inviteInfo, typedPassword) != std::numeric_limits<uint32_t>::max()) {
        return;
    }
    qWarning() << "A group invite accepted after another instance of its group went failed";
    const QByteArray chatId = inviteInfo.getInvite().left(TOX_GROUP_CHAT_ID_SIZE);
    if (joinedByIdNum != std::numeric_limits<uint32_t>::max()) {
        // After the next tox_iterate: the group the refused accept began, which joinGroupchat
        // left, holds the chat id until then, and toxcore joins no chat id it holds.
        // KHANDAQ (GRP-10): with the password it was joined with; joined with none, its join would
        // drop it (keepGroupPassword) and be refused again.
        const QString held = QString::fromUtf8(heldGroupPassword(chatId));
        joinsAfterGroupLeaves.push_back([this, chatId, joinedByIdNum, held] {
            if (joinGroupByChatId(chatId, held) == std::numeric_limits<uint32_t>::max()) {
                qWarning() << "A group left for a refused invite could not be joined again";
                emit groupRejoinFailed(chatId, joinedByIdNum);
            }
        });
    }
    emit groupInviteAcceptFailed(chatId);
}

uint32_t Core::joinGroupByChatId(const QByteArray& chatId, const QString& typedPassword)
{
    QMutexLocker ml{&coreLoopLock};

    if (chatId.size() != TOX_GROUP_CHAT_ID_SIZE) {
        qWarning() << "joinGroupByChatId: invalid chat id size" << chatId.size();
        return std::numeric_limits<uint32_t>::max();
    }
    // KHANDAQ (parity GRP-05): the password the group is joined with.
    const QByteArray password = Air::groupPasswordBytes(typedPassword);
    if (password.size() > Air::groupPasswordLimitBytes) {
        qWarning() << "joinGroupByChatId: a password too long";
        return std::numeric_limits<uint32_t>::max();
    }

    // QA live F11: a group we are leaving is joined again once toxcore let go of it.
    const uint32_t leavingNum = replaceLeavingGroup(chatId, [this, chatId, typedPassword] {
        joinGroupByChatId(chatId, typedPassword);
    });
    if (leavingNum != std::numeric_limits<uint32_t>::max()) {
        return leavingNum;
    }

    Tox_Err_Group_State_Queries stateError;
    const uint32_t existingNum =
        tox_group_by_chat_id(tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &stateError);
    if (PARSE_ERR(stateError) && existingNum != std::numeric_limits<uint32_t>::max()) {
        // Re-joining a group we already know: force a fresh lookup only when
        // it is not already happily connected to other peers.
        Tox_Err_Group_Is_Connected connError;
        const int32_t conn = tox_group_is_connected(tox.get(), existingNum, &connError);
        Tox_Err_Group_Peer_Query peerError;
        const uint32_t peerCount = tox_group_peer_count(tox.get(), existingNum, &peerError);
        if (!PARSE_ERR(connError) || conn != 1 || !PARSE_ERR(peerError) || peerCount <= 1) {
            const uint32_t replacedNum = rejoinWithPassword(existingNum, chatId, password);
            if (replacedNum != std::numeric_limits<uint32_t>::max()) {
                return replacedNum;
            }
            // Asked for again by the person: a refusal from before is said again.
            groupJoinRefusals.forget(chatId);
            kickstartGroupConnection(existingNum);
            requestGroupInviteFromFriends(chatId);
        }
        noteGroupSelfKey(existingNum);
        emit saveRequest();
        emit groupJoined(existingNum, getGroupPersistentId(existingNum));
        return existingNum;
    }

    // KHANDAQ (beta feedback 2026-11-22): a group joined again takes the name we had there of our
    // own.
    const ToxString cSelfName(groupSelfNameFor(chatId));

    Tox_Err_Group_Join error;
    const uint32_t groupNum =
        tox_group_join(tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()),
                       cSelfName.data(), cSelfName.size(), passwordData(password),
                       static_cast<size_t>(password.size()), &error);
    if (!PARSE_ERR(error) || groupNum == std::numeric_limits<uint32_t>::max()) {
        return std::numeric_limits<uint32_t>::max();
    }

    groupJoinRefusals.forget(chatId);
    // KHANDAQ (inbox #74): the key this join gave us.
    noteGroupSelfKey(groupNum);
    // Fresh tox_group_join already starts the DHT announce lookup; in parallel
    // ask friends that may be group members to invite us in instantly.
    requestGroupInviteFromFriends(chatId);
    // 0.2.56: toxcore does not save the group before it synced; until then the profile keeps its
    // chat id, and the next start joins it again (rejoinStoredGroups).
    if (!unsyncedGroupJoins.contains(chatId)) {
        unsyncedGroupJoins.append(chatId);
        emit unsyncedGroupJoinsChanged(getUnsyncedGroupJoins());
    }
    keepGroupPassword(chatId, password);
    emit saveRequest();
    emit groupJoined(groupNum, getGroupPersistentId(groupNum));
    // KHANDAQ (inbox #137, 04.12.2026): a group this device did not hold: a new member (rule 8).
    // A join the next start makes again, of a group not synced yet, is one the service knows.
    emit groupJoinedAsNewMember(static_cast<int>(groupNum), chatId);
    return groupNum;
}

/**
 * @brief KHANDAQ (parity GRP-05): the join of a group toxcore has already, with another password.
 *
 * toxcore takes a password only as a join begins: the instance it has is left without a notice, as
 * for an invitation into a group that never synced (joinGroupchat), and the group joined by its ID
 * again once toxcore let go of it. A group we are a member of is joined as a new member then: its
 * members refused the one it was, and the founder alone could take that back. Called with
 * coreLoopLock held.
 * @return The number of the instance then; UINT32_MAX when there is nothing to join it again with,
 * and the caller reconnects it as it is.
 */
uint32_t Core::rejoinWithPassword(uint32_t groupNumber, const QByteArray& chatId,
                                  const QByteArray& password)
{
    // KHANDAQ (GRP-10, section 4, rule 9.3): after a refusal for its password, Enter password joins
    // by the ID with the one typed, the same one too: the person asks for it again.
    const bool asks = groupJoinRefusals.asksPassword(chatId);
    if (password.isEmpty() || (!asks && password == groupPassword(tox.get(), groupNumber))) {
        return std::numeric_limits<uint32_t>::max();
    }
    // One we are in is joined again only after a refusal for its password: it may only be offline.
    if ((groupSynced(tox.get(), groupNumber) && !asks) || !canRejoinByChatId(groupNumber)) {
        return std::numeric_limits<uint32_t>::max();
    }
    Tox_Err_Group_Leave error;
    if (!tox_group_leave(tox.get(), groupNumber, nullptr, 0, &error)) {
        qWarning() << "Group" << groupNumber << "could not be left for another password:" << error;
        return std::numeric_limits<uint32_t>::max();
    }
    qDebug() << "Group" << groupNumber << "is joined again with another password";
    exitingGroups.insert(static_cast<int>(groupNumber), QByteArray());
    const QString typed = QString::fromUtf8(password);
    if (asks) {
        // KHANDAQ (GRP-10, rules 9.3 to 9.5): the join waits for an invitation, taken by itself
        // with this password, while its line names the contact whose invitation was taken last.
        const Air::GroupInvitation before = groupInvitations.value(chatId);
        groupInvitations[chatId].enter(typed);
        groupInvitationStepped(chatId, before);
    }
    joinsAfterGroupLeaves.push_back([this, chatId, typed, groupNumber] {
        if (joinGroupByChatId(chatId, typed) == std::numeric_limits<uint32_t>::max()) {
            qWarning() << "A group left for another password could not be joined again";
            // Nothing waits for an invitation into a group whose row goes.
            if (groupInvitations.contains(chatId)) {
                const Air::GroupInvitation before = groupInvitations.take(chatId);
                groupInvitationStepped(chatId, before);
            }
            emit groupRejoinFailed(chatId, groupNumber);
        }
    });
    return groupNumber;
}

bool Core::canRejoinByChatId(uint32_t groupNumber) const
{
    // KHANDAQ (GRP-10, section 4, rule 6): a group that never synced loses nothing, whether a join
    // by its ID began it or an invitation did (rule 9.3): before, only the first took another
    // password.
    if (!groupSynced(tox.get(), groupNumber)) {
        return true;
    }
    Tox_Err_Group_State_Queries error;
    const auto privacy = tox_group_get_privacy_state(tox.get(), groupNumber, &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK && privacy == TOX_GROUP_PRIVACY_STATE_PUBLIC;
}

bool Core::groupTakesPassword(const QByteArray& chatId) const
{
    QMutexLocker ml{&coreLoopLock};

    if (chatId.size() != TOX_GROUP_CHAT_ID_SIZE || !groupJoinRefusals.asksPassword(chatId)) {
        return false;
    }
    Tox_Err_Group_State_Queries error;
    const uint32_t groupNumber = tox_group_by_chat_id(
        tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK
           && groupNumber != std::numeric_limits<uint32_t>::max() && !ignoresGroup(groupNumber)
           && canRejoinByChatId(groupNumber);
}

uint32_t Core::joinGroupByChatIdHex(const QString& hexId, const QString& password)
{
    const QByteArray chatId = parseGroupChatIdHex(hexId);
    if (chatId.isEmpty()) {
        qWarning() << "joinGroupByChatIdHex: invalid hex group id";
        return std::numeric_limits<uint32_t>::max();
    }
    return joinGroupByChatId(chatId, password);
}

void Core::reconnectGroupIfDisconnected(uint32_t groupNum) const
{
    // tox_group_is_connected (this fork): -1 = disconnected, 0 = connecting, 1 = connected.
    // Only revive a genuinely disconnected group; reconnecting a CONNECTING one
    // would abort the announce lookup that is already in progress.
    Tox_Err_Group_Is_Connected connError;
    const int32_t conn = tox_group_is_connected(tox.get(), groupNum, &connError);
    if (!PARSE_ERR(connError) || conn != -1) {
        return;
    }
    // KHANDAQ (parity GRP-05): one whose members do not let us in is asked again in its time.
    if (groupJoinRefusals.holds(groupChatId(tox.get(), groupNum))) {
        return;
    }

    Tox_Err_Group_Reconnect recError;
    tox_group_reconnect(tox.get(), groupNum, &recError);
    PARSE_ERR(recError);
}

void Core::kickstartGroupConnection(uint32_t groupNum) const
{
    Tox_Err_Group_Reconnect recError;
    tox_group_reconnect(tox.get(), groupNum, &recError);
    PARSE_ERR(recError);
}

namespace {
constexpr int64_t GROUP_KICKSTART_MIN_INTERVAL_MS = 20000;
// A full tox_group_reconnect() tears down all peer connections and restarts the
// onion announce lookup from scratch. The lookup itself needs 30-90+ seconds to
// find peers, so kicking a *connected but lonely* group must be much rarer than
// reconnecting a genuinely disconnected one.
constexpr int64_t GROUP_LONELY_KICKSTART_MIN_INTERVAL_MS = 180000;
std::unordered_map<uint32_t, int64_t> groupLastKickstartMs;
// When a public group has been connected-but-peerless (or stuck CONNECTING)
// continuously since this timestamp, we occasionally reset the announce
// lookup backoff with a full reconnect.
std::unordered_map<uint32_t, int64_t> groupStagnantSinceMs;

// Friend-assisted group join: DHT announce lookups are slow (30-90+ s, can
// back off to much longer), but a friend who is already inside the target
// group can invite us over the existing friend connection instantly. On join
// by chat id we broadcast a small "invite me to this group" packet to online
// friends; a member that receives it replies with a normal NGC invite which
// we auto-accept.
constexpr uint8_t GROUP_INVITE_REQUEST_PACKET_ID = 184; // custom lossless range 160..191
constexpr uint8_t GROUP_INVITE_REQUEST_VERSION = 1;
constexpr int64_t GROUP_INVITE_REQUEST_TTL_MS = 10 * 60 * 1000;
constexpr int64_t GROUP_INVITE_REQUEST_RESEND_MS = 30 * 1000;
constexpr int64_t GROUP_INVITE_REPLY_MIN_INTERVAL_MS = 60 * 1000;
// chat ids (raw 32 bytes) we asked friends to invite us to → request time
std::unordered_map<std::string, int64_t> pendingFriendAssistedJoins;

void forgetFriendAssistedJoin(const QByteArray& chatId)
{
    pendingFriendAssistedJoins.erase(std::string(chatId.constData(), static_cast<size_t>(chatId.size())));
}

// receiver side: (friendId, groupNum) → last time we sent them an invite
std::unordered_map<uint64_t, int64_t> lastGroupInviteReplyMs;
// sender side: (friendId, chat id hash) → last time we sent the request
std::unordered_map<uint64_t, int64_t> lastGroupInviteRequestMs;

uint64_t friendGroupKey(uint32_t friendId, uint32_t groupPart)
{
    return (static_cast<uint64_t>(friendId) << 32) | groupPart;
}

uint32_t chatIdHash32(const uint8_t* chatId)
{
    uint32_t h = 0;
    for (int i = 0; i < 4; ++i) {
        h = (h << 8) | chatId[i];
    }
    return h;
}

// NGC file transfer (TRIfA-compatible wire protocol):
// files inside NGC groups travel as lossless custom packets with this layout:
//   magic(6) = 66 77 88 11 34 35, version(1) = 01, pkt_id(1),
//   pkt 0x11 (live file, broadcast):  msg_id(32) create_ts(4) filename(255) data[1..36701]
//   pkt 0x12 (chunked begin):         same header + total_size(8) chunk_size(4) total_chunks(4)
//   pkt 0x13 (chunked data):            msg_id(32) chunk_index(4) chunk_size(4) data[...]
//     0x12 and 0x13 come either way: this client and iOS broadcast them, Android sends each
//     member a private copy (NgcGroupFileTransfer.sendChunkWithRetry).
//   pkt 0x14 (a receiver asks for chunks again): msg_id(32) count(4) then the chunks, as a list
//     (iOS, this client) or a bitmap (Android); Air::FileRequest. 0.2.57: answered for our own
//     files, to the member that asks alone, and sent for the files that come here.
//   pkt 0x03 (history-sync file, private): msg_id(32) orig_sender_pk(32) ts(4)
//                                          peer_name(25) filename(255) data[1..36701]
// KHANDAQ (audit F-6): this client is a history-sync CONSUMER only — it never serves 0x02 (sync
// text) or 0x03, so a row it received via sync is never re-served to anyone, under our key or any
// other. Keep it that way: a sender here would have to carry the original author's identity,
// which the local history DB does not record (it has no "was synced" column, unlike Android/iOS).
// Re-verified round 5: every tox_group_send_custom_packet call site below emits 0x11/0x12/0x13 as a
// BROADCAST of a file this device is sending itself.
// 0.2.57: so do the private 0x12/0x13 of a resend (sendGroupFileResend), and 0x14 asks only for
// the chunks of a file that comes to us.
// KHANDAQ (0.2.63): 0x02 of version 1 is parsed now (handleSyncedGroupText, Air::readSyncText;
// the signed 02 02 still dies at the version gate), and this client ASKS for the history: the
// 8-byte 0x01 to the members of a public group (requestGroupHistory). It still answers no 0x01,
// and the reactions it sends (0x43, sendGroupCustomPacket) carry no record of anyone's.
const uint8_t NGC_MAGIC[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr uint8_t NGC_VERSION = 0x01;
// pkt 0x04 (delivery receipt, private): msg_id(4, big-endian) of the group message that arrived.
// KHANDAQ (30.11.2026): read too (handleGroupDeliveryReceipt): a member's gives our text two checks.
constexpr uint8_t NGC_PKT_DELIVERY_RECEIPT = 0x04;
constexpr size_t NGC_DELIVERY_RECEIPT_SIZE = 6 + 1 + 1 + 4;
constexpr size_t NGC_SYNC_FILE_HEADER_SIZE = 6 + 1 + 1 + 32 + 32 + 4 + 25 + 255; // 356

// KHANDAQ (audit #29): an assembly with no BEGIN/CHUNK activity for this long is stale — it is swept at
// the next BEGIN, and (see ngcAssemblyReceivingActively) it no longer counts as "someone's live download".
constexpr qint64 NGC_ASSEMBLY_STALL_MS = 60000;

struct NgcIncomingAssembly {
    QString fileName;
    QString outPath;
    ToxPk senderPk;              // KHANDAQ (audit F-5): peer that opened this assembly with BEGIN.
                                 // MAY BE EMPTY: the pk lookup can fail for a peer we did just receive
                                 // from, and refusing the transfer for that is worse than not knowing.
    qint64 senderPeerId = -1;    // KHANDAQ (audit F-5): peer NUMBER seen at BEGIN; the only identity we
                                 // have while senderPk is empty. -1 = never recorded.
    uint64_t totalSize = 0;
    uint32_t totalChunks = 0;
    uint32_t chunkPayload = 0;
    uint32_t receivedCount = 0;
    QVector<bool> received;
    qint64 lastActivityMs = 0;   // KHANDAQ (audit #29): last BEGIN/CHUNK activity, for stale eviction
    // 0.2.57: what the repair needs (Core::checkGroupFileArrivals): the group and the msg id it
    // asks for, when its progress was last told (monotonicMs), and when to ask or give it up.
    uint32_t groupId = 0;
    QByteArray msgId;
    qint64 toldMs = 0;
    Air::FileArrival arrival;
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): 1, or 2 for a file over
    // 200 MiB, whose chunks and requests carry it too, and its whole is checked by the SHA-256 its
    // BEGIN gave (empty until a BEGIN gave one).
    uint8_t version = NGC_VERSION;
    QByteArray fileSha256;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when its BEGIN says the file was sent, in
    // ms, never later than it came; 0 for none.
    qint64 sentMs = 0;
};

QHash<QString, NgcIncomingAssembly> ngcIncomingAssemblies;

/**
 * 0.2.57: the number the sender of an assembly has in its group now; -1 when it is not there. By
 * the key bound to it; while none was ever resolved, by the number its BEGIN came from, which is
 * all the identity there is (ngcSenderMatchesAssembly). A request sent to a peer that took that
 * number over is ignored by it: it never sent the file.
 */
int64_t ngcSenderPeerNow(const Tox* tox, const NgcIncomingAssembly& asm_)
{
    Tox_Err_Group_Peer_Query error;
    if (!asm_.senderPk.isEmpty()) {
        const uint32_t peer =
            tox_group_peer_by_public_key(tox, asm_.groupId, asm_.senderPk.getData(), &error);
        return error == TOX_ERR_GROUP_PEER_QUERY_OK ? static_cast<int64_t>(peer) : -1;
    }
    if (asm_.senderPeerId < 0) {
        return -1;
    }
    uint8_t key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    const uint32_t peer = static_cast<uint32_t>(asm_.senderPeerId);
    return tox_group_peer_get_public_key(tox, asm_.groupId, peer, key, &error)
               ? static_cast<int64_t>(peer)
               : -1;
}

QString ngcAssemblyKey(uint32_t groupId, const QByteArray& msgId)
{
    return QString::number(groupId) + QLatin1Char(':') + QString::fromLatin1(msgId.toHex());
}

void ngcPutMagic(uint8_t* p)
{
    memcpy(p, NGC_MAGIC, sizeof(NGC_MAGIC));
    p[6] = NGC_VERSION;
}

void ngcPutFilename(uint8_t* p, const QString& fileName)
{
    // KHANDAQ (names, 30.11.2026, NAMES.md §9): cut before a code point, never inside one.
    const QByteArray nameUtf8 = Names::utf8Prefix(fileName, 254);
    memset(p, 0, 255);
    memcpy(p, nameUtf8.constData(), static_cast<size_t>(nameUtf8.size()));
}

void ngcPutU32Be(uint8_t* p, uint32_t v)
{
    p[0] = static_cast<uint8_t>((v >> 24) & 0xff);
    p[1] = static_cast<uint8_t>((v >> 16) & 0xff);
    p[2] = static_cast<uint8_t>((v >> 8) & 0xff);
    p[3] = static_cast<uint8_t>(v & 0xff);
}

void ngcPutU64Be(uint8_t* p, uint64_t v)
{
    for (int i = 7; i >= 0; --i) {
        p[i] = static_cast<uint8_t>(v & 0xff);
        v >>= 8;
    }
}

uint32_t ngcReadU32Be(const uint8_t* p)
{
    return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16)
           | (static_cast<uint32_t>(p[2]) << 8) | static_cast<uint32_t>(p[3]);
}

uint64_t ngcReadU64Be(const uint8_t* p)
{
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) {
        v = (v << 8) | p[i];
    }
    return v;
}

/**
 * KHANDAQ (29.11.2026): a file of ours of one packet (pkt 0x11), whole. KHANDAQ (GRP-24,
 * docs/LARGE-FILES.md section 12): created, when its row says it was sent
 * (Air::LargeFiles::createdOf).
 */
QByteArray ngcFilePacket(const QByteArray& fileId, const QString& fileName, const QByteArray& data,
                         quint32 created)
{
    QByteArray packet(static_cast<int>(NGC_FILE_HEADER_SIZE) + data.size(), 0);
    uint8_t* const p = reinterpret_cast<uint8_t*>(packet.data());
    ngcPutMagic(p);
    p[7] = NGC_PKT_FILE;
    memcpy(p + 8, fileId.constData(), 32);
    ngcPutU32Be(p + Air::LargeFiles::createdOffset, created);
    ngcPutFilename(p + 44, fileName);
    memcpy(p + NGC_FILE_HEADER_SIZE, data.constData(), static_cast<size_t>(data.size()));
    return packet;
}

/**
 * The BEGIN of a file of ours that goes in chunks (pkt 0x12), with the tail of a photo or a video
 * made for it (KHANDAQ task 24, D1, docs/LARGE-FILES.md section 11.3; groupFileTailed). KHANDAQ
 * (GRP-24, section 12): created, when its row says it was sent, the same in every BEGIN of it.
 */
QByteArray ngcBeginPacket(const QByteArray& fileId, const QString& fileName, qint64 size,
                          quint32 created)
{
    QByteArray packet(static_cast<int>(NGC_FILE_BEGIN_SIZE), 0);
    uint8_t* const p = reinterpret_cast<uint8_t*>(packet.data());
    ngcPutMagic(p);
    p[7] = NGC_PKT_FILE_BEGIN;
    memcpy(p + 8, fileId.constData(), 32);
    ngcPutU32Be(p + Air::LargeFiles::createdOffset, created);
    ngcPutFilename(p + 44, fileName);
    ngcPutU64Be(p + 299, static_cast<uint64_t>(size));
    ngcPutU32Be(p + 307, static_cast<uint32_t>(NGC_CHUNK_PAYLOAD_MAX));
    ngcPutU32Be(p + 311, static_cast<uint32_t>(Air::GroupFileQueue::chunkCount(size)));
    return packet + Air::BeginTail::Kept::ours(fileId);
}

/**
 * The BEGIN of a file of ours of version (pkt 0x12): of v1, or of v2 with the hash of the file and
 * that of its notice (KHANDAQ task 14, docs/LARGE-FILES.md section 3). Empty for a v2 one without
 * its hashes. created: of a v1 one (GRP-24); a v2 one has its flags there.
 */
QByteArray ngcBeginPacketOf(const QByteArray& fileId, const QString& fileName, qint64 size,
                            quint8 version, const QByteArray& fileSha256,
                            const QByteArray& noticeHash, quint32 created)
{
    if (version != Air::LargeFiles::versionV2) {
        return ngcBeginPacket(fileId, fileName, size, created);
    }
    if (fileSha256.size() != 32 || noticeHash.size() != Air::LargeFiles::noticeHashBytes) {
        return {};
    }
    return Air::LargeFiles::beginV2(fileId, fileName, size, fileSha256, noticeHash, 0);
}

/**
 * A chunk of a file of ours (pkt 0x13), read from source; empty when it cannot be read.
 * KHANDAQ (task 14, desktop part 2): of the version of its file.
 */
QByteArray ngcChunkPacket(QFile& source, const QByteArray& fileId, qint64 size, int chunk,
                          quint8 version = NGC_VERSION)
{
    const qint64 bytes = Air::GroupFileQueue::chunkBytes(size, chunk);
    if (bytes <= 0) {
        return {};
    }
    QByteArray packet(static_cast<int>(NGC_FILE_CHUNK_HEADER_SIZE + bytes), 0);
    uint8_t* const p = reinterpret_cast<uint8_t*>(packet.data());
    ngcPutMagic(p);
    p[6] = version;
    p[7] = NGC_PKT_FILE_CHUNK;
    memcpy(p + 8, fileId.constData(), 32);
    ngcPutU32Be(p + 40, static_cast<uint32_t>(chunk));
    ngcPutU32Be(p + 44, static_cast<uint32_t>(bytes));
    char* const payload = packet.data() + NGC_FILE_CHUNK_HEADER_SIZE;
    if (!source.seek(Air::GroupFileQueue::chunkOffset(chunk))
        || source.read(payload, bytes) != bytes) {
        return {};
    }
    return packet;
}

// dedupe incoming files by msg_id (live + sync copies of the same message)
// KHANDAQ (15.12.2026): of each group, by ngcSeenKey: a file of one group stands for no file of
// another under the same msg id.
QSet<QByteArray> ngcSeenFileMsgIds;
QList<QByteArray> ngcSeenFileMsgIdOrder;

QByteArray ngcSeenKey(uint32_t groupId, const QByteArray& msgId)
{
    return QByteArray::number(groupId) + ':' + msgId;
}

// KHANDAQ (inbox #106, task 14): the files of members declined or cancelled here in this run, by
// assembly key (Core::stopGroupFile): their BEGINs and chunks are dropped until a tap fetches them
// again. The oldest go past ngcStoppedLimit; the history keeps them stopped in a later run.
constexpr int ngcStoppedLimit = 512;
QSet<QString> ngcStoppedFiles;
QList<QString> ngcStoppedFileOrder;

void ngcStopFile(const QString& key)
{
    if (ngcStoppedFiles.contains(key)) {
        return;
    }
    ngcStoppedFiles.insert(key);
    ngcStoppedFileOrder.append(key);
    while (ngcStoppedFileOrder.size() > ngcStoppedLimit) {
        ngcStoppedFiles.remove(ngcStoppedFileOrder.takeFirst());
    }
}

void ngcUnstopFile(const QString& key)
{
    if (ngcStoppedFiles.remove(key)) {
        ngcStoppedFileOrder.removeAll(key);
    }
}

/** KHANDAQ (inbox #106): a file asked for again is no longer one that came (ngcFileMsgIdSeen). */
void ngcUnseeFile(uint32_t groupId, const QByteArray& msgId)
{
    const QByteArray key = ngcSeenKey(groupId, msgId);
    if (ngcSeenFileMsgIds.remove(key)) {
        ngcSeenFileMsgIdOrder.removeAll(key);
    }
}

/**
 * Where the chunks of a file that comes are put together (ngcOpenScratch). KHANDAQ (13.12.2026): a path
 * of Qt, "/" between its parts on every system, as QStandardPaths gives its start: QDir::separator() made
 * "…/AppData/Roaming/Khandaq\ngc_files\<id>.whole" on Windows, the path a file of a group came in and
 * was kept by, two kinds of separators in one (the Windows tests under wine).
 */
QString ngcScratchFolder()
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)
           + QStringLiteral("/ngc_files");
}

/**
 * KHANDAQ (task 14, desktop part 2): where the part of a file goes once it is whole, beside it:
 * "<group>-<msgId>.whole" for "<group>-<msgId>.part".
 */
QString ngcWholePath(const QString& partPath)
{
    QString whole = partPath;
    if (whole.endsWith(QStringLiteral(".part"))) {
        whole.chop(5);
    }
    return whole + QStringLiteral(".whole");
}

/**
 * KHANDAQ (audit A39): the OPAQUE scratch file of an assembly, named from the transfer's random
 * msgId (hex, always filesystem-safe, never the sender-supplied fileName), so a group peer controls
 * no on-disk name and cannot pre-create or pre-size a file under a name of its choosing. Made empty
 * and sized to the file; false when it cannot be. KHANDAQ (15.12.2026): named by its group too,
 * "<group>-<msgId>.part", as its assembly is keyed (ngcAssemblyKey): the file of each group has a
 * part, and a whole file (ngcWholePath), of its own.
 */
bool ngcOpenScratch(NgcIncomingAssembly& asm_, uint32_t groupId, const QByteArray& msgId)
{
    const QString saveDir = ngcScratchFolder();
    QDir().mkpath(saveDir);
    asm_.outPath = saveDir + QLatin1Char('/') + QString::number(groupId) + QLatin1Char('-')
                   + QString::fromLatin1(msgId.toHex()) + QStringLiteral(".part");
    QFile outFile(asm_.outPath);
    if (!outFile.open(QIODevice::WriteOnly | QIODevice::Truncate)) {
        return false;
    }
    if (asm_.totalSize > 0) {
        outFile.resize(static_cast<qint64>(asm_.totalSize));
    }
    outFile.close();
    return true;
}

/**
 * KHANDAQ (0.2.57, review): the msg ids seen and the files being assembled belong to the core of
 * one profile (Core::~Core). Kept for the next profile signed in, the ids made it drop the files
 * of groups the first profile had seen, and a scratch file outlived its assembly.
 */
void ngcForgetFiles()
{
    ngcSeenFileMsgIds.clear();
    ngcSeenFileMsgIdOrder.clear();
    ngcStoppedFiles.clear();
    ngcStoppedFileOrder.clear();
    for (const NgcIncomingAssembly& assembly : qAsConst(ngcIncomingAssemblies)) {
        QFile::remove(assembly.outPath);
    }
    ngcIncomingAssemblies.clear();
}

bool ngcFileMsgIdSeen(uint32_t groupId, const QByteArray& msgId)
{
    const QByteArray key = ngcSeenKey(groupId, msgId);
    if (ngcSeenFileMsgIds.contains(key)) {
        return true;
    }
    ngcSeenFileMsgIds.insert(key);
    ngcSeenFileMsgIdOrder.append(key);
    while (ngcSeenFileMsgIdOrder.size() > 512) {
        ngcSeenFileMsgIds.remove(ngcSeenFileMsgIdOrder.takeFirst());
    }
    return false;
}

QString ngcParseFilename(const uint8_t* field, size_t fieldLen)
{
    size_t len = 0;
    while (len < fieldLen && field[len] != 0) {
        ++len;
    }
    QString name = QString::fromUtf8(reinterpret_cast<const char*>(field), static_cast<int>(len)).trimmed();
    // strip any path components a malicious sender could embed
    name = QFileInfo(name).fileName();
    // KHANDAQ (security P-4): drop trailing dots/spaces and avoid Windows reserved device names
    // (CON, PRN, AUX, NUL, COM1-9, LPT1-9). A peer-chosen name like "CON" or "evil." otherwise causes
    // silent write failures / surprising behavior on Windows.
    while (!name.isEmpty() && (name.endsWith(QLatin1Char('.')) || name.endsWith(QLatin1Char(' ')))) {
        name.chop(1);
    }
    static const QSet<QString> reservedWindowsNames = {
        QStringLiteral("CON"), QStringLiteral("PRN"), QStringLiteral("AUX"), QStringLiteral("NUL"),
        QStringLiteral("COM1"), QStringLiteral("COM2"), QStringLiteral("COM3"), QStringLiteral("COM4"),
        QStringLiteral("COM5"), QStringLiteral("COM6"), QStringLiteral("COM7"), QStringLiteral("COM8"),
        QStringLiteral("COM9"), QStringLiteral("LPT1"), QStringLiteral("LPT2"), QStringLiteral("LPT3"),
        QStringLiteral("LPT4"), QStringLiteral("LPT5"), QStringLiteral("LPT6"), QStringLiteral("LPT7"),
        QStringLiteral("LPT8"), QStringLiteral("LPT9")
    };
    if (reservedWindowsNames.contains(name.section(QLatin1Char('.'), 0, 0).toUpper())) {
        name = QStringLiteral("_") + name;
    }
    if (name.isEmpty()) {
        name = QStringLiteral("file.bin");
    }
    return name;
}

/**
 * KHANDAQ (audit F-5): does this packet come from the peer the assembly belongs to?
 *
 * PURE predicate, no side effects — both the BEGIN and the CHUNK path call it before checks that can still
 * reject the packet, and a rejected packet must never re-bind the assembly.
 *
 * Once a REAL pk is bound it is the only authority: an unresolvable sender pk is NOT a licence to fall back
 * to the peer NUMBER here. Peer numbers are recycled by toxcore, so that fallback accepted a chunk from a
 * stranger that inherited the bound number and then attributed the completed file to the BOUND (victim) pk
 * — a forged sender on a file the victim never sent. The number is all the identity we have only while no
 * pk was ever resolved (senderPk empty); there it stays, since refusing those would fail the transfer of
 * every peer whose pk lookup happened to fail at BEGIN.
 *
 * A sender that really did lose its binding (rejoin under a new NGC key, resend after a long stall) is not
 * locked out: re-binding lives in the BEGIN path, and a full resend always leads with a BEGIN.
 */
bool ngcSenderMatchesAssembly(const NgcIncomingAssembly& asm_, const ToxPk& fromPk, uint32_t fromPeerId)
{
    if (!asm_.senderPk.isEmpty()) {
        return asm_.senderPk == fromPk;
    }
    return asm_.senderPeerId < 0 || asm_.senderPeerId == static_cast<qint64>(fromPeerId);
}

/** Chunks are still landing for this assembly, i.e. it is somebody's live download. */
bool ngcAssemblyReceivingActively(const NgcIncomingAssembly& asm_, qint64 nowMs)
{
    return asm_.receivedCount > 0 && (nowMs - asm_.lastActivityMs) < NGC_ASSEMBLY_STALL_MS;
}

bool shouldRunGroupMaintenance(uint32_t groupNum, std::unordered_map<uint32_t, int64_t>& map, int64_t minIntervalMs)
{
    const int64_t now = QDateTime::currentMSecsSinceEpoch();
    const int64_t last = map[groupNum];
    if (now - last < minIntervalMs) {
        return false;
    }
    map[groupNum] = now;
    return true;
}
} // namespace

/** KHANDAQ (task 15): a file of a group comes and its chunks still land. Under coreLoopLock. */
bool Core::receivingGroupFiles() const
{
    // constBegin: no detach, as checkGroupFileArrivals says of this process-wide table.
    const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
    for (auto it = ngcIncomingAssemblies.constBegin(); it != ngcIncomingAssemblies.constEnd(); ++it) {
        if (ngcAssemblyReceivingActively(it.value(), nowMs)) {
            return true;
        }
    }
    return false;
}

bool Core::movingGroupFiles() const
{
    return groupFilesMoving.load(std::memory_order_relaxed);
}

void Core::retryRefusedGroups()
{
    for (const QByteArray& chatId : groupJoinRefusals.takeDue(monotonicMs())) {
        Tox_Err_Group_State_Queries error;
        const uint32_t groupNumber = tox_group_by_chat_id(
            tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
        if (error != TOX_ERR_GROUP_STATE_QUERIES_OK
            || groupNumber == std::numeric_limits<uint32_t>::max()) {
            groupJoinRefusals.forget(chatId);
        } else if (!ignoresGroup(groupNumber)) {
            qDebug() << "Group" << groupNumber << "that refused us is asked again";
            kickstartGroupConnection(groupNumber);
        }
    }
}

void Core::maintainGroups()
{
    retryRefusedGroups();
    const uint32_t groupCount = tox_group_get_number_groups(tox.get());
    if (groupCount == 0) {
        return;
    }

    std::vector<uint32_t> groupList(groupCount);
    tox_group_get_grouplist(tox.get(), groupList.data());
    // QA live F11: a group we leave is neither kept connected nor asked for again (ignoresGroup).
    groupList.erase(std::remove_if(groupList.begin(), groupList.end(),
                                   [this](uint32_t groupNum) { return ignoresGroup(groupNum); }),
                    groupList.end());

    for (uint32_t groupNum : groupList) {
        Tox_Err_Group_State_Queries privacyError;
        const auto privacy = tox_group_get_privacy_state(tox.get(), groupNum, &privacyError);
        if (!PARSE_ERR(privacyError)) {
            reconnectGroupIfDisconnected(groupNum);
            continue;
        }

        Tox_Err_Group_Peer_Query peerError;
        const uint32_t peerCount = tox_group_peer_count(tox.get(), groupNum, &peerError);
        PARSE_ERR(peerError);

        Tox_Err_Group_Is_Connected connError;
        const int32_t conn = tox_group_is_connected(tox.get(), groupNum, &connError);
        PARSE_ERR(connError);

        if (privacy != TOX_GROUP_PRIVACY_STATE_PUBLIC) {
            reconnectGroupIfDisconnected(groupNum);
            continue;
        }

        // tox_group_is_connected: -1 = disconnected, 0 = connecting, 1 = connected
        if (conn == -1) {
            // Genuinely disconnected: retry quickly.
            groupStagnantSinceMs.erase(groupNum);
            if (shouldRunGroupMaintenance(groupNum, groupLastKickstartMs,
                                          GROUP_KICKSTART_MIN_INTERVAL_MS)
                && !groupJoinRefusals.holds(groupChatId(tox.get(), groupNum))) {
                kickstartGroupConnection(groupNum);
            }
        } else if (peerCount <= 1) {
            // Connecting, or connected but alone: the onion lookup is running
            // and needs 30-90+ seconds; only reset its exponential backoff
            // after the group stayed peerless for a long continuous stretch.
            const int64_t now = QDateTime::currentMSecsSinceEpoch();
            const auto it = groupStagnantSinceMs.find(groupNum);
            if (it == groupStagnantSinceMs.end()) {
                groupStagnantSinceMs[groupNum] = now;
            } else if (now - it->second >= GROUP_LONELY_KICKSTART_MIN_INTERVAL_MS) {
                it->second = now;
                kickstartGroupConnection(groupNum);
            }
            // Independent of the slow DHT path: keep asking friends that are
            // group members to invite us in over the friend connection. The
            // per-friend rate limit (30 s) keeps the traffic negligible.
            static std::unordered_map<uint32_t, int64_t> lastFriendAssistMs;
            int64_t& lastAssist = lastFriendAssistMs[groupNum];
            if (now - lastAssist >= 15000) {
                lastAssist = now;
                uint8_t chatIdBuf[TOX_GROUP_CHAT_ID_SIZE];
                Tox_Err_Group_State_Queries chatIdError;
                if (tox_group_get_chat_id(tox.get(), groupNum, chatIdBuf, &chatIdError)
                    && chatIdError == TOX_ERR_GROUP_STATE_QUERIES_OK) {
                    requestGroupInviteFromFriends(
                        QByteArray(reinterpret_cast<const char*>(chatIdBuf), TOX_GROUP_CHAT_ID_SIZE));
                }
            }
        } else {
            groupStagnantSinceMs.erase(groupNum);
        }
    }

    if (++groupMaintenanceTick >= 40) {
        groupMaintenanceTick = 0;
        for (uint32_t groupNum : groupList) {
            Tox_Err_Group_State_Queries privacyError;
            const auto privacy = tox_group_get_privacy_state(tox.get(), groupNum, &privacyError);
            if (!PARSE_ERR(privacyError) || privacy != TOX_GROUP_PRIVACY_STATE_PUBLIC) {
                continue;
            }
            emit groupPeerlistChanged(groupNum);
        }
    }

    static std::unordered_map<uint32_t, int64_t> groupLastPeerSyncMs;
    constexpr int64_t GROUP_PEER_SYNC_INTERVAL_MS = 30000;
    for (uint32_t groupNum : groupList) {
        if (shouldRunGroupMaintenance(groupNum, groupLastPeerSyncMs, GROUP_PEER_SYNC_INTERVAL_MS)) {
            emit groupPeerlistChanged(groupNum);
        }
    }
}

bool Core::groupInviteFriend(uint32_t friendId, int groupId)
{
    return inviteToGroup(friendId, groupId) == GroupInviteResult::Sent;
}

Core::GroupInviteResult Core::inviteToGroup(uint32_t friendId, int groupId)
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Group_Invite_Friend error;
    tox_group_invite_friend(tox.get(), groupId, friendId, &error);
    switch (error) {
    case TOX_ERR_GROUP_INVITE_FRIEND_OK: {
        // KHANDAQ (29.11.2026, inbox #70): a contact in the group already may answer with why 02,
        // which the window says while this invitation is fresh (handleGroupKeyPacket).
        const ToxPk friendPk = getFriendPublicKey(friendId);
        const QByteArray chatId = groupChatId(tox.get(), static_cast<uint32_t>(groupId));
        if (!friendPk.isEmpty() && !chatId.isEmpty()) {
            invitesSent.note(friendPk.getByteArray(), chatId, monotonicMs());
        }
        return GroupInviteResult::Sent;
    }
    case TOX_ERR_GROUP_INVITE_FRIEND_INVITE_FAIL:
    case TOX_ERR_GROUP_INVITE_FRIEND_FAIL_SEND:
    case TOX_ERR_GROUP_INVITE_FRIEND_DISCONNECTED:
        // The packet goes over the link with the contact: offline, it did not go.
        qDebug() << "Group invitation not sent now, error" << static_cast<int>(error);
        return GroupInviteResult::Later;
    default:
        PARSE_ERR(error);
        return GroupInviteResult::Refused;
    }
}

/**
 * @brief Tell the author of a group message that it arrived here.
 *
 * The receipt is a lossless private custom packet: magic(6) 01 04 msg_id(4, big-endian), the
 * layout the Android and iOS clients send and read. Without it an Android author keeps its message
 * at "sent" and re-runs history sync to the whole group every few seconds, waiting for a
 * confirmation that never comes from a desktop member. The author is looked up by public key at
 * send time: toxcore reuses peer ids, and the signal that brought the message here may be handled
 * after the author left.
 */
void Core::sendGroupDeliveryReceipt(int groupId, const ToxPk& author, uint32_t messageId)
{
    QMutexLocker ml{&coreLoopLock};

    if (author.isEmpty() || messageId == 0) {
        return;
    }

    const auto group = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId =
        tox_group_peer_by_public_key(tox.get(), group, author.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return;
    }

    uint8_t receipt[NGC_DELIVERY_RECEIPT_SIZE];
    ngcPutMagic(receipt);
    receipt[7] = NGC_PKT_DELIVERY_RECEIPT;
    ngcPutU32Be(receipt + 8, messageId);

    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), group, peerId, true, receipt, sizeof(receipt),
                                         &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "sendGroupDeliveryReceipt: not sent to peer" << peerId << "of group" << groupId
                 << "error" << static_cast<int>(error);
    }
}

Core::ContactPacketResult Core::sendGroupContactPacket(int groupId, const ToxPk& member,
                                                       bool accept, const QByteArray& nonce)
{
    QMutexLocker ml{&coreLoopLock};

    if (member.isEmpty() || nonce.size() != static_cast<int>(Air::groupContactNonceSize)) {
        return ContactPacketResult::Failed;
    }
    const auto group = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId =
        tox_group_peer_by_public_key(tox.get(), group, member.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK
        || !isGroupPeerOnline(groupId, static_cast<int>(peerId))) {
        return ContactPacketResult::Offline;
    }
    uint8_t address[TOX_ADDRESS_SIZE] = {0x00};
    tox_self_get_address(tox.get(), address);
    const QByteArray packet = Air::groupContactPacket(
        accept ? Air::GroupContactPacket::Kind::Accept : Air::GroupContactPacket::Kind::Offer,
        QByteArray(reinterpret_cast<const char*>(address), TOX_ADDRESS_SIZE), nonce);
    if (packet.isEmpty()) {
        return ContactPacketResult::Failed;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), group, peerId, true,
                                         reinterpret_cast<const uint8_t*>(packet.constData()),
                                         static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "sendGroupContactPacket: not sent to peer" << peerId << "of group" << groupId
                 << "error" << static_cast<int>(error);
        return error == TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_PEER_NOT_FOUND
                   ? ContactPacketResult::Offline
                   : ContactPacketResult::Failed;
    }
    return ContactPacketResult::Sent;
}

void Core::handleGroupContactPacket(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                    size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    Air::GroupContactPacket packet;
    if (!Air::readGroupContactPacket(data, length, &packet)) {
        qDebug() << "Dropped a contact packet of group" << groupId << "of" << length << "bytes";
        return;
    }
    const int group = static_cast<int>(groupId);
    const int peer = static_cast<int>(peerId);
    const ToxPk member = getGroupPeerPk(group, peer);
    // Toxcore names the member; the ID in the packet is only what they say it is, and a member
    // who only observes, or our own key, is not heard.
    if (member.isEmpty() || member == getGroupSelfPublicKey(group)
        || getGroupPeerRole(group, peer) == TOX_GROUP_ROLE_OBSERVER) {
        return;
    }
    uint8_t ownAddress[TOX_ADDRESS_SIZE] = {0x00};
    tox_self_get_address(tox.get(), ownAddress);
    if (packet.address.left(TOX_PUBLIC_KEY_SIZE)
        == QByteArray(reinterpret_cast<const char*>(ownAddress), TOX_PUBLIC_KEY_SIZE)) {
        return;
    }
    const bool accept = packet.kind == Air::GroupContactPacket::Kind::Accept;
    if (!accept) {
        const QByteArray chatId = groupChatId(tox.get(), groupId);
        const QString memberId = QString::fromLatin1(chatId.toHex()) + QLatin1Char(':')
                                 + member.toString();
        if (!groupContactOffers.admit(memberId, monotonicMs())) {
            qDebug() << "Dropped a second offer to contacts of a member of group" << groupId;
            return;
        }
    }
    emit groupContactPacketReceived(group, member, accept, packet.address, packet.nonce);
}

void Core::handleSyncedGroupText(uint32_t groupId, const ToxPk& relayer, const uint8_t* data,
                                 size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    Air::SyncedText synced;
    if (length > static_cast<size_t>(std::numeric_limits<int>::max())
        || !Air::readSyncText(
            QByteArray(reinterpret_cast<const char*>(data), static_cast<int>(length)), &synced)) {
        qDebug() << "Dropped a text of the history of group" << groupId << "of" << length
                 << "bytes";
        return;
    }
    // As for a file of the history (0x03): the window first, so that a record dropped for its
    // time does not take the place of the real one in the ledger below.
    // KHANDAQ (inbox #137, 04.12.2026): from the server of an open serve, the window of its
    // session instead, and its own bounds instead of the budget of the run (rules 27 and 30).
    const int sessionAccepts =
        historySessionAccepts(groupId, relayer, static_cast<qint64>(synced.time),
                              synced.words.size());
    if (sessionAccepts == Air::NewMemberHistory::acceptDrop) {
        return;
    }
    const bool ofSession = sessionAccepts == Air::NewMemberHistory::acceptSession;
    // KHANDAQ (11.12.2026, rule 38): outside the session of a serve, the history comes in a public
    // group only; a private one is served only by the server of our session (Visible, rule 14).
    if (!ofSession && !isGroupPublic(static_cast<int>(groupId))) {
        qDebug() << "A text of the history of group" << groupId << "that is not public; dropped";
        return;
    }
    if (!ofSession && !Air::syncTimeAccepted(synced.time, QDateTime::currentSecsSinceEpoch())) {
        return;
    }
    // A record that names us is our own text come back, or a forgery: every member sees our key.
    const ToxPk author(synced.author);
    if (author == getSelfPublicKey()
        || author == getGroupSelfPublicKey(static_cast<int>(groupId))) {
        return;
    }
    const QByteArray chatId = groupChatId(tox.get(), groupId);
    if (chatId.isEmpty()) {
        return;
    }
    // KHANDAQ (29.11.2026, P0): a private message its author sent us is never a message of the
    // group: a client that serves private rows relays it so (iOS before 0.2.40 did), and shown
    // so, its Reply and Quote sent the private words to every member. Known by its author and its
    // words; before the ledger below, which would take it for seen.
    if (privateGroupTexts.knows(chatId, synced.author, synced.text)) {
        qDebug() << "Group" << groupId << "relayed a private message to us as its history; dropped";
        return;
    }
    // KHANDAQ (inbox #74): under a key we had in this group before the one we have now: one of our
    // old texts the members hand back after a leave and a rejoin, or words anybody put our old key
    // on, since every member saw it. Before the gate of K-01: what relays it proves nothing either
    // way, the ledger of what we sent tells which (Air::classifyRelayedText). Neither is a
    // member's.
    if (ownGroupKeys.isPrevious(chatId, synced.author,
                                getGroupSelfPublicKey(static_cast<int>(groupId)).getByteArray())) {
        if (syncedGroupTexts.take(chatId, synced.author, synced.messageId, synced.text, false)
            != Air::SyncedTextLedger::Copy::New) {
            return;
        }
        if (ofSession) {
            historySessionKept(groupId, static_cast<qint64>(synced.time), synced.words.size());
        } else if (!syncedGroupBudget.take(chatId, synced.words.size())) {
            if (syncedGroupBudget.refused(chatId) == 1) {
                qWarning() << "Group" << groupId
                           << "relayed more of its history than one run takes; the rest is dropped";
            }
            return;
        }
        qDebug() << "NGC sync text received: group" << groupId << "under a key we had there"
                 << author.toString().left(8) << "via peer" << relayer.toString().left(8);
        emit groupSyncedOwnTextReceived(static_cast<int>(groupId), author, synced.text,
                                        synced.words, synced.messageId,
                                        QDateTime::fromMSecsSinceEpoch(
                                            Air::syncedTextTimeMs(synced)));
        return;
    }
    // KHANDAQ (K-01, 29.11.2026, inbox #72): a record proves its author only when the author
    // relays it; another member's copy is shown under "Author not confirmed". The author's own
    // copy of one shown so proves it, and shows nothing new.
    const bool fromAuthor = Air::relayProvesAuthor(relayer.getByteArray(), synced.author);
    switch (syncedGroupTexts.take(chatId, synced.author, synced.messageId, synced.text, fromAuthor)) {
    case Air::SyncedTextLedger::Copy::New:
        break;
    case Air::SyncedTextLedger::Copy::Again:
        return;
    case Air::SyncedTextLedger::Copy::Proves:
        qDebug() << "Group" << groupId << "text" << synced.messageId
                 << "relayed by its author names the entry of a copy that did not";
        emit groupSyncedTextProved(static_cast<int>(groupId), author, synced.text, synced.messageId,
                                   false);
        return;
    }
    if (ofSession) {
        historySessionKept(groupId, static_cast<qint64>(synced.time), synced.words.size());
    } else if (!syncedGroupBudget.take(chatId, synced.text.toUtf8().size())) {
        // Said once: a flood past the budget would fill the log as well.
        if (syncedGroupBudget.refused(chatId) == 1) {
            qWarning() << "Group" << groupId
                       << "relayed more of its history than one run takes; the rest is dropped";
        }
        return;
    }
    // KHANDAQ (K-01): the author is what the member who relayed it says; the member is logged
    // next to it, the only trace when the two disagree. The name in the packet is never read.
    qDebug() << "NGC sync text received: group" << groupId << "author" << author.toString().left(8)
             << "via peer" << relayer.toString().left(8) << synced.text.size() << "characters";
    // KHANDAQ (task 31, version 2.1): the member whose serve brings this row, before the row.
    emit groupServedRow(static_cast<int>(groupId), author, synced.messageId, QByteArray(), relayer);
    emit groupSyncedMessageReceived(static_cast<int>(groupId), author, synced.text,
                                    synced.messageId,
                                    QDateTime::fromMSecsSinceEpoch(Air::syncedTextTimeMs(synced)),
                                    fromAuthor);
}

void Core::handleGroupDeliveryReceipt(uint32_t groupId, const ToxPk& member, const uint8_t* data,
                                      size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    quint32 messageId = 0;
    if (length > static_cast<size_t>(std::numeric_limits<int>::max())
        || !Air::readDeliveryReceipt(
            QByteArray(reinterpret_cast<const char*>(data), static_cast<int>(length)), &messageId)) {
        qDebug() << "Dropped a delivery receipt of group" << groupId << "of" << length << "bytes";
        return;
    }
    // Nobody toxcore knows, or one of our keys: a receipt counts only from another member.
    // KHANDAQ (inbox #74): a key we had in the group before is one of ours too.
    if (member.isEmpty() || member == getSelfPublicKey()
        || member == getGroupSelfPublicKey(static_cast<int>(groupId))
        || isGroupPreviousSelfKey(static_cast<int>(groupId), member)) {
        return;
    }
    if (groupChatId(tox.get(), groupId).isEmpty()) {
        return;
    }
    emit groupDeliveryReceiptReceived(static_cast<int>(groupId), member, messageId);
}

void Core::requestGroupHistory(uint32_t groupId, const ToxPk& peerPk)
{
    const int group = static_cast<int>(groupId);
    // As the phones: the history of a private group is neither asked nor served. KHANDAQ (rule
    // 38): nor of one whose privacy toxcore cannot read.
    if (peerPk.isEmpty() || !isGroupPublic(group)
        || getGroupSelfRole(group) == TOX_GROUP_ROLE_OBSERVER) {
        return;
    }
    // KHANDAQ (05.12.2026, QA): a Debug run whose history is left to the serve asks nobody.
    if (Air::NewMemberHistory::qaSkipsRecentSyncHere()) {
        qDebug() << "Group" << groupId << "history not asked:"
                 << Air::NewMemberHistory::qaNoRecentSyncVariable << "is set in this Debug build";
        return;
    }
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId =
        tox_group_peer_by_public_key(tox.get(), groupId, peerPk.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK || peerId == getGroupSelfPeerId(group)
        || getGroupPeerRole(group, static_cast<int>(peerId)) == TOX_GROUP_ROLE_OBSERVER) {
        return;
    }
    const QByteArray chatId = groupChatId(tox.get(), groupId);
    const qint64 now = monotonicMs();
    if (chatId.isEmpty() || !groupHistoryRequests.mayAsk(chatId, peerPk.getByteArray(), now)) {
        return;
    }

    const QByteArray request = Air::historyRequestPacket();
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), groupId, peerId, true,
                                         reinterpret_cast<const uint8_t*>(request.constData()),
                                         static_cast<size_t>(request.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "requestGroupHistory: not sent to peer" << peerId << "of group" << groupId
                 << "error" << static_cast<int>(error);
        return;
    }
    groupHistoryRequests.asked(chatId, peerPk.getByteArray(), now);
    qDebug() << "Group" << groupId << "history asked of peer" << peerPk.toString().left(8);
}

void Core::requestGroupHistoryLater(uint32_t groupId, const ToxPk& peerPk)
{
    const QByteArray chatId = groupChatId(tox.get(), groupId);
    if (chatId.isEmpty()) {
        return;
    }
    const int delayMs = static_cast<int>(QRandomGenerator::global()->bounded(
        Air::HistoryRequestPace::minDelayMs, Air::HistoryRequestPace::maxDelayMs + 1));
    QTimer::singleShot(delayMs, this, [this, groupId, chatId, peerPk] {
        QMutexLocker ml{&coreLoopLock};
        if (ignoresGroup(groupId) || groupChatId(tox.get(), groupId) != chatId) {
            return;
        }
        if (!peerPk.isEmpty()) {
            requestGroupHistory(groupId, peerPk);
            return;
        }
        for (const uint32_t peerId : getGroupPeerList(static_cast<int>(groupId))) {
            requestGroupHistory(groupId, getGroupPeerPk(static_cast<int>(groupId),
                                                        static_cast<int>(peerId)));
        }
    });
}

void Core::handleNewMemberHistoryPacket(uint32_t groupId, uint32_t peerId, const QByteArray& packet,
                                        bool isPrivate)
{
    QMutexLocker ml{&coreLoopLock};

    // Only the setting goes to the whole group (rule 6); every other packet of the contract is
    // private (section 4).
    if (!isPrivate
        && !Air::NewMemberHistory::is(packet, Air::NewMemberHistory::pktSetting)) {
        return;
    }
    const int group = static_cast<int>(groupId);
    const ToxPk member = getGroupPeerPk(group, static_cast<int>(peerId));
    if (member.isEmpty() || member == getSelfPublicKey() || member == getGroupSelfPublicKey(group)
        || isGroupPreviousSelfKey(group, member) || groupChatId(tox.get(), groupId).isEmpty()) {
        return;
    }
    // Read now, while the peer number is still the member's: the setting counts only from the
    // founder as it comes (rule 6).
    const bool fromFounder =
        getGroupPeerRole(group, static_cast<int>(peerId)) == TOX_GROUP_ROLE_FOUNDER;
    takeNewMemberHistoryPacket(group, member, QByteArray(packet.constData(), packet.size()),
                               fromFounder);
}

void Core::handleGroupHiddenListPacket(uint32_t groupId, uint32_t peerId, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    const int group = static_cast<int>(groupId);
    const ToxPk member = getGroupPeerPk(group, static_cast<int>(peerId));
    if (member.isEmpty() || member == getSelfPublicKey() || member == getGroupSelfPublicKey(group)
        || isGroupPreviousSelfKey(group, member) || groupChatId(tox.get(), groupId).isEmpty()) {
        return;
    }
    // Read now, while the peer number is still the member's (rule 8): a role toxcore does not know
    // reads as a user, which takes nothing.
    const Tox_Group_Role role = getGroupPeerRole(group, static_cast<int>(peerId));
    const bool fromManager = role == TOX_GROUP_ROLE_FOUNDER || role == TOX_GROUP_ROLE_MODERATOR;
    emit groupHiddenListPacket(group, member, QByteArray(packet.constData(), packet.size()),
                               fromManager);
}

void Core::takeNewMemberHistoryPacket(int group, const ToxPk& member, const QByteArray& packet,
                                      bool fromFounder)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (05.12.2026): the answer that serves the request we sent opens the session here, on
    // the thread of the node, before the rows that follow it in the same iteration are read; the
    // service, on the thread of the window, mirrors it.
    if (Air::NewMemberHistory::is(packet, Air::NewMemberHistory::pktAnswer)
        && historySessions.answered(historyGroupChatId(group), member.getByteArray(),
                                    Air::NewMemberHistory::readAnswer(packet), monotonicMs())) {
        qDebug() << "History for new members: the answer of" << member.toString().left(8)
                 << "opens a serve of group" << group;
    }
    emit newMemberHistoryPacket(group, member, packet, fromFounder);
}

void Core::noteHistoryPacketSent(int group, const ToxPk& member, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    const Air::NewMemberHistory::Request request = Air::NewMemberHistory::readRequest(packet);
    if (request.ok) {
        historySessions.asked(historyGroupChatId(group), member.getByteArray(), request,
                              monotonicMs());
    }
}

void Core::handleGroupHistoryRequest(uint32_t groupId, uint32_t peerId)
{
    QMutexLocker ml{&coreLoopLock};

    const int group = static_cast<int>(groupId);
    // As the phones: the last 130 minutes of a public group only, and nothing an observer could
    // send (toxcore carries no custom packet of one). KHANDAQ (rule 38): a privacy toxcore cannot
    // read is not public.
    if (!isGroupPublic(group) || getGroupSelfRole(group) == TOX_GROUP_ROLE_OBSERVER
        || getGroupPeerRole(group, static_cast<int>(peerId)) == TOX_GROUP_ROLE_OBSERVER) {
        return;
    }
    const ToxPk asker = getGroupPeerPk(group, static_cast<int>(peerId));
    if (asker.isEmpty() || asker == getSelfPublicKey() || asker == getGroupSelfPublicKey(group)
        || isGroupPreviousSelfKey(group, asker) || groupChatId(tox.get(), groupId).isEmpty()) {
        return;
    }
    emit groupHistoryAsked(group, asker);
}

QByteArray Core::historyGroupChatId(int group) const
{
    QMutexLocker ml{&coreLoopLock};

    if (group < 0 || ignoresGroup(static_cast<uint32_t>(group))) {
        return QByteArray();
    }
    return groupChatId(tox.get(), static_cast<uint32_t>(group));
}

int Core::historyGroupNumber(const QByteArray& chatId) const
{
    QMutexLocker ml{&coreLoopLock};

    if (chatId.size() != TOX_GROUP_CHAT_ID_SIZE) {
        return -1;
    }
    Tox_Err_Group_State_Queries error;
    const uint32_t groupNumber = tox_group_by_chat_id(
        tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK
        || groupNumber == std::numeric_limits<uint32_t>::max() || ignoresGroup(groupNumber)) {
        return -1;
    }
    return static_cast<int>(groupNumber);
}

bool Core::historyGroupPublic(int group) const
{
    return isGroupPublic(group);
}

bool Core::historySelfFounder(int group) const
{
    return getGroupSelfRole(group) == TOX_GROUP_ROLE_FOUNDER;
}

bool Core::historySelfObserver(int group) const
{
    return getGroupSelfRole(group) == TOX_GROUP_ROLE_OBSERVER;
}

QVector<Air::NewMemberHistory::Peer> Core::historyPeers(int group) const
{
    QMutexLocker ml{&coreLoopLock};

    QVector<Air::NewMemberHistory::Peer> peers;
    if (historyGroupChatId(group).isEmpty()) {
        return peers;
    }
    const ToxPk self = getGroupSelfPublicKey(group);
    for (const uint32_t peerId : getGroupPeerList(group)) {
        const ToxPk key = getGroupPeerPk(group, static_cast<int>(peerId));
        if (key.isEmpty()) {
            continue;
        }
        Air::NewMemberHistory::Peer peer;
        peer.key = key.toString();
        peer.observer = getGroupPeerRole(group, static_cast<int>(peerId)) == TOX_GROUP_ROLE_OBSERVER;
        Tox_Err_Group_Peer_Query error;
        const Tox_Connection connection = tox_group_peer_get_connection_status(
            tox.get(), static_cast<uint32_t>(group), peerId, &error);
        peer.online = error == TOX_ERR_GROUP_PEER_QUERY_OK && connection != TOX_CONNECTION_NONE;
        // Our keys, the ones we had in the group before too (rule 15).
        peer.own = key == self || key == getSelfPublicKey() || isGroupPreviousSelfKey(group, key);
        peers.append(peer);
    }
    return peers;
}

bool Core::historyPeerOverRelay(int group, const ToxPk& member) const
{
    QMutexLocker ml{&coreLoopLock};

    if (member.isEmpty() || historyGroupChatId(group).isEmpty()) {
        return false;
    }
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId = tox_group_peer_by_public_key(tox.get(), static_cast<uint32_t>(group),
                                                         member.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    Tox_Err_Group_Peer_Query error;
    return tox_group_peer_get_connection_status(tox.get(), static_cast<uint32_t>(group), peerId,
                                                &error)
           == TOX_CONNECTION_TCP;
}

ICoreNewMemberHistory::Sent Core::sendHistoryPacket(int group, const ToxPk& member,
                                                    const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    if (member.isEmpty() || packet.isEmpty() || historyGroupChatId(group).isEmpty()) {
        return Sent::Gone;
    }
    // The member by its key, now: toxcore gives a peer number to another member once one leaves.
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId = tox_group_peer_by_public_key(tox.get(), static_cast<uint32_t>(group),
                                                         member.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return Sent::Gone;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), static_cast<uint32_t>(group), peerId, true,
                                         reinterpret_cast<const uint8_t*>(packet.constData()),
                                         static_cast<size_t>(packet.size()), &error);
    switch (error) {
    case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK:
        noteHistoryPacketSent(group, member, packet);
        return Sent::Ok;
    case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_FAIL_SEND:
    case TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_DISCONNECTED:
        return Sent::Refused;
    default:
        qDebug() << "sendHistoryPacket: not sent to a member of group" << group << "error"
                 << static_cast<int>(error);
        return Sent::Gone;
    }
}

ICoreNewMemberHistory::Sent Core::sendHistoryPacketToGroup(int group, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    if (packet.isEmpty() || historyGroupChatId(group).isEmpty()) {
        return Sent::Gone;
    }
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(group), true,
                                 reinterpret_cast<const uint8_t*>(packet.constData()),
                                 static_cast<size_t>(packet.size()), &error);
    switch (error) {
    case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK:
        return Sent::Ok;
    case TOX_ERR_GROUP_SEND_CUSTOM_PACKET_DISCONNECTED:
        return Sent::Refused;
    default:
        qDebug() << "sendHistoryPacketToGroup: not sent to group" << group << "error"
                 << static_cast<int>(error);
        return Sent::Gone;
    }
}

QByteArray Core::hiddenListGroupChatId(int group) const
{
    return historyGroupChatId(group);
}

int Core::hiddenListGroupNumber(const QByteArray& chatId) const
{
    return historyGroupNumber(chatId);
}

bool Core::hiddenListSelfManages(int group) const
{
    QMutexLocker ml{&coreLoopLock};

    if (historyGroupChatId(group).isEmpty()) {
        return false;
    }
    const Tox_Group_Role role = getGroupSelfRole(group);
    return role == TOX_GROUP_ROLE_FOUNDER || role == TOX_GROUP_ROLE_MODERATOR;
}

bool Core::hiddenListConnected(int group) const
{
    return !historyGroupChatId(group).isEmpty() && getGroupConnection(group) >= 0;
}

bool Core::sendHiddenListPacket(int group, const ToxPk& member, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    if (member.isEmpty() || packet.isEmpty() || historyGroupChatId(group).isEmpty()) {
        return false;
    }
    // The member by its key, now: toxcore gives a peer number to another member once one leaves.
    Tox_Err_Group_Peer_Query queryError;
    const uint32_t peerId = tox_group_peer_by_public_key(tox.get(), static_cast<uint32_t>(group),
                                                         member.getData(), &queryError);
    if (queryError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), static_cast<uint32_t>(group), peerId, true,
                                         reinterpret_cast<const uint8_t*>(packet.constData()),
                                         static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "sendHiddenListPacket: not sent to a member of group" << group << "error"
                 << static_cast<int>(error);
        return false;
    }
    return true;
}

bool Core::sendHiddenListPacketToGroup(int group, const QByteArray& packet)
{
    QMutexLocker ml{&coreLoopLock};

    if (packet.isEmpty() || historyGroupChatId(group).isEmpty()) {
        return false;
    }
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(group), true,
                                 reinterpret_cast<const uint8_t*>(packet.constData()),
                                 static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK) {
        qDebug() << "sendHiddenListPacketToGroup: not sent to group" << group << "error"
                 << static_cast<int>(error);
        return false;
    }
    return true;
}

void Core::openHistorySession(int group, const ToxPk& server, quint32 session, qint64 since)
{
    QMutexLocker ml{&coreLoopLock};

    const QByteArray chatId = historyGroupChatId(group);
    if (chatId.isEmpty() || server.isEmpty() || session == 0) {
        return;
    }
    historySessions.open(chatId, server.getByteArray(), session, since);
}

void Core::closeHistorySession(int group, quint32 session)
{
    QMutexLocker ml{&coreLoopLock};

    historySessions.close(historyGroupChatId(group), session);
}

bool Core::deliverHistoryFile(int group, const ToxPk& author, const QString& fileName,
                              const QByteArray& data, const QDateTime& time,
                              const QByteArray& fileId, bool preview)
{
    QMutexLocker ml{&coreLoopLock};

    if (historyGroupChatId(group).isEmpty() || author.isEmpty() || data.isEmpty()
        || fileId.size() != 32 || author == getSelfPublicKey()
        || author == getGroupSelfPublicKey(group) || isGroupPreviousSelfKey(group, author)) {
        return false;
    }
    // A preview leaves the id free for the full picture (rule 31); a voice note takes it, as any
    // file that came.
    const uint32_t groupId = static_cast<uint32_t>(group);
    if (preview ? ngcSeenFileMsgIds.contains(ngcSeenKey(groupId, fileId))
                : ngcFileMsgIdSeen(groupId, fileId)) {
        return false;
    }
    // KHANDAQ (05.12.2026, K-01): the server of the open serve relayed it; it names its author only
    // when it is that author.
    const QByteArray server = historySessions.server(historyGroupChatId(group), monotonicMs());
    const bool fromAuthor =
        !server.isEmpty() && Air::relayProvesAuthor(server, author.getByteArray());
    qDebug() << "History for new members: a file of group" << group << "by"
             << author.toString().left(8) << (preview ? "as a preview," : "whole,") << data.size()
             << "bytes" << (fromAuthor ? "from its author" : "relayed by another member");
    // KHANDAQ (MED-17, X-5): one the downloads rule leaves to a tap keeps nothing.
    if (wholeGroupFileWaitsTap(static_cast<uint32_t>(group), fileName, data.size(), fileId)) {
        emit groupFileWaitsTapRelayed(group, author, fileName, data.size(), fileId, time,
                                      fromAuthor);
        return true;
    }
    emit groupFileReceived(group, author, fileName, data, time, true, fileId, fromAuthor, 0);
    return true;
}

int Core::historySessionAccepts(uint32_t groupId, const ToxPk& relayer, qint64 time, qint64 bytes)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (05.12.2026, QA): a row no open serve takes, dropped in a Debug run whose history is
    // left to the serve.
    const auto ofNoServe = [groupId] {
        const int accepts = Air::NewMemberHistory::acceptOfNoServeHere();
        if (accepts == Air::NewMemberHistory::acceptDrop) {
            qDebug() << "Group" << groupId << "dropped a history row of no serve:"
                     << Air::NewMemberHistory::qaNoRecentSyncVariable
                     << "is set in this Debug build";
        }
        return accepts;
    };
    if (historySessions.isEmpty()) {
        return ofNoServe();
    }
    // The session's own bounds (rule 30): a row past them is dropped.
    const int accepts = historySessions.accepts(groupChatId(tox.get(), groupId),
                                                relayer.getByteArray(), monotonicMs(),
                                                QDateTime::currentSecsSinceEpoch(), time, bytes);
    if (accepts == Air::NewMemberHistory::acceptToday) {
        return ofNoServe();
    }
    return accepts;
}

void Core::historySessionKept(uint32_t groupId, qint64 time, qint64 bytes)
{
    QMutexLocker ml{&coreLoopLock};

    const quint32 session = historySessions.kept(groupChatId(tox.get(), groupId), bytes);
    if (session == 0) {
        return;
    }
    emit historySessionRowTaken(static_cast<int>(groupId), session, time, bytes);
}

namespace {
/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when a packet that starts a file of a group
 * says the file was sent, in ms, never later than now, as it comes; 0 for none.
 */
qint64 ngcFileSentMs(const uint8_t* data, size_t length)
{
    const qint64 said = Air::LargeFiles::createdSentMs(
        QByteArray::fromRawData(reinterpret_cast<const char*>(data), static_cast<int>(length)));
    return said > 0 ? std::min(said, QDateTime::currentMSecsSinceEpoch()) : 0;
}
} // namespace

/**
 * @brief Parse an incoming NGC custom packet; handle TRIfA-style file transfers.
 * Live files (pkt 0x11) arrive as broadcast custom packets, history-sync files
 * (pkt 0x03) as private custom packets from a peer that resyncs history to us.
 * A chunked file (pkts 0x12 and 0x13) is taken either way: Android sends it to each member as
 * private packets only, so dropping those lost every large file from Android. Copies of one file
 * meet in one assembly, keyed by its msg id: a repeated BEGIN keeps what came, a chunk already
 * held is ignored, and a file that already arrived opens no assembly again.
 * pkt 0x14 (a member asks the sender for the chunks it misses) is answered for a file of ours, in
 * either of the forms Android and iOS lay it out (answerGroupFileRequest), however it came.
 */
void Core::handleNgcFileTransferPacket(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                       size_t length, bool isPrivate)
{
    if (length < 8 || memcmp(data, NGC_MAGIC, sizeof(NGC_MAGIC)) != 0) {
        return;
    }
    const uint8_t version = data[6];
    const uint8_t pktId = data[7];
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a file over 200 MiB comes
    // as v2, its BEGIN and its chunks; a v2 REQUEST asks for one of ours of v2.
    const bool v2 = version == Air::LargeFiles::versionV2
                    && (pktId == NGC_PKT_FILE_BEGIN || pktId == NGC_PKT_FILE_CHUNK
                        || pktId == NGC_PKT_FILE_REQUEST);
    if (version != NGC_VERSION && !v2) {
        return;
    }

    if (pktId == NGC_PKT_FILE_REQUEST) {
        // Android asks the sender alone, iOS the whole group: only the sender answers.
        answerGroupFileRequest(groupId, peerId, data, length);
        return;
    }

    if (pktId == NGC_PKT_FILE && !isPrivate) {
        if (length <= NGC_FILE_HEADER_SIZE
            || length > NGC_FILE_HEADER_SIZE + NGC_SINGLE_PKT_MAX_FILESIZE) {
            return;
        }
        const QByteArray msgId(reinterpret_cast<const char*>(data + 8), 32);
        if (ngcFileMsgIdSeen(groupId, msgId)) {
            return;
        }
        const QString fileName = ngcParseFilename(data + 44, 255);
        const QByteArray fileData(reinterpret_cast<const char*>(data + NGC_FILE_HEADER_SIZE),
                                  static_cast<int>(length - NGC_FILE_HEADER_SIZE));
        const ToxPk sender = getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        if (sender == getSelfPublicKey()) {
            return;
        }
        qDebug() << "NGC file received: group" << groupId << "peer" << peerId << fileName
                 << fileData.size() << "bytes";
        // KHANDAQ (MED-17, X-5, docs/LARGE-FILES.md section 2): a file of one packet follows the
        // downloads rule as one of chunks does: one it leaves to a tap keeps nothing, and its
        // entry waits for the tap, which asks its sender.
        // KHANDAQ (GRP-24): dated by when it says it was sent.
        const qint64 sentMs = ngcFileSentMs(data, length);
        if (wholeGroupFileWaitsTap(groupId, fileName, fileData.size(), msgId)) {
            emit groupFileWaitsTap(static_cast<int>(groupId), sender, fileName, fileData.size(),
                                   msgId, sentMs);
            return;
        }
        // Live: toxcore authenticated this peer, and `sender` is that peer.
        emit groupFileReceived(static_cast<int>(groupId), sender, fileName, fileData,
                               QDateTime::currentDateTime(), false, msgId, true, sentMs);
        return;
    }

    if (pktId == NGC_PKT_FILE_BEGIN) {
        if (length < NGC_FILE_BEGIN_SIZE) {
            return;
        }
        const QByteArray msgId(reinterpret_cast<const char*>(data + 8), 32);
        // The file already arrived: a copy of its BEGIN that comes late, by the other way or with a
        // resend, would only hold a scratch file of its size until the sweep below. 0.2.57: and
        // make an entry of it again (groupFileArrivalStarted), which its chunks, if they came
        // again too, would end as not come: the file is here already (ngcFileMsgIdSeen). Android
        // leads every resend with the BEGIN, and iOS got such a file twice ("name 2.bin").
        if (ngcSeenFileMsgIds.contains(ngcSeenKey(groupId, msgId))) {
            qDebug() << "NGC chunked file: a BEGIN again for a file that came already, dropped:"
                     << ngcParseFilename(data + 44, 255);
            return;
        }
        const QString key = ngcAssemblyKey(groupId, msgId);
        // KHANDAQ (audit F-5): bind the assembly to the peer that opened it. Assemblies are keyed only
        // by (group, msgId) and the BEGIN is broadcast to the whole group, so without this any other
        // member could inject chunks into — or complete — someone else's transfer.
        // An unresolvable pk must NOT refuse the transfer (it did, and that killed honest files): the
        // lookup can fail for the very peer we just received from, and with no resend path (before
        // 0.2.57) one failed lookup lost the whole file. We then bind by peer number and adopt the
        // pk in the CHUNK path as soon as it resolves: the same "cannot verify != foreign" rule as
        // ngcSenderMatchesAssembly.
        const ToxPk beginSender = getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        if (!beginSender.isEmpty() && beginSender == getSelfPublicKey()) {
            return;
        }
        QString fileName;
        uint64_t totalSize = 0;
        uint32_t chunkPayload = 0;
        uint32_t totalChunks = 0;
        QByteArray fileSha256;
        // KHANDAQ (task 14): a BEGIN of v1 is a file of up to 200 MiB, on every client; one of v2
        // up to the cap (docs/LARGE-FILES.md section 3), read by its own rules (parseBeginV2).
        uint64_t sizeCap = KHANDAQ_V1_FILE_TRANSFER_BYTES;
        if (v2) {
            const Air::LargeFiles::BeginV2 begin = Air::LargeFiles::parseBeginV2(
                QByteArray(reinterpret_cast<const char*>(data), static_cast<int>(length)));
            if (!begin.valid) {
                return;
            }
            fileName = ngcParseFilename(data + 44, 255);
            totalSize = static_cast<uint64_t>(begin.sizeBytes);
            chunkPayload = static_cast<uint32_t>(Air::LargeFiles::chunkPayload);
            totalChunks = static_cast<uint32_t>(begin.chunks);
            fileSha256 = begin.fileSha256;
            sizeCap = static_cast<uint64_t>(Air::LargeFiles::capBytes);
            // The notice for old members it names is hidden here, whether the file comes or not.
            if (!beginSender.isEmpty()) {
                emit groupFileNoticeNamed(static_cast<int>(groupId), beginSender, begin.noticeHash);
            }
        } else {
            fileName = ngcParseFilename(data + 44, 255);
            totalSize = ngcReadU64Be(data + 299);
            chunkPayload = ngcReadU32Be(data + 307);
            totalChunks = ngcReadU32Be(data + 311);
        }
        if (totalSize == 0 || totalSize > sizeCap || totalChunks == 0 || chunkPayload == 0
            || chunkPayload > NGC_CHUNK_PAYLOAD_MAX) {
            return;
        }
        // KHANDAQ (security V-1): totalChunks is attacker-controlled bytes from a group peer and was
        // only checked !=0. Without a consistency bound, a peer can send totalChunks=0xFFFFFFFE with
        // totalSize=1 → static_cast<int> yields a negative size → QVector<bool>(-2) aborts (remote DoS),
        // and later FILE_CHUNK seeks (chunkIndex*chunkPayload) run far past totalSize (sparse-file disk
        // exhaustion). Require totalChunks to match ceil(totalSize/chunkPayload) and fit in int.
        const uint64_t expectedChunks = (totalSize + chunkPayload - 1) / chunkPayload;
        // KHANDAQ (audit A38): also bound the chunk COUNT to what the MAX chunk size allows for the MAX
        // file, so a peer using a tiny chunkPayload can't force a huge received-bitmap allocation
        // (QVector<bool> is 1 byte/entry, not bit-packed). Legit senders use chunkPayload == the max.
        const uint64_t maxChunks = (sizeCap + NGC_CHUNK_PAYLOAD_MAX - 1) / NGC_CHUNK_PAYLOAD_MAX;
        if (totalChunks != expectedChunks || totalChunks > maxChunks || totalChunks > 0x7FFFFFFFu) {
            return;
        }
        // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a BEGIN of v1 says of its
        // photo or video before the bytes, for its entry; a tail that does not hold says nothing.
        if (!v2) {
            Air::BeginTail::Tail tail = Air::BeginTail::of(
                QByteArray(reinterpret_cast<const char*>(data), static_cast<int>(length)));
            // KHANDAQ (X-5, section 11.3): in Khandaq Community its shape and length, and no
            // poster: the box of a file of another member shows nothing of it before its tap.
            if (Air::Community::isCommunity(getGroupPersistentId(groupId).getByteArray())) {
                tail.poster.clear();
            }
            // KHANDAQ (15.12.2026): for its group and the member who began it, whose BEGIN
            // alone says it again; a member that cannot be named yet, by the number of its peer.
            const QByteArray member = beginSender.isEmpty()
                                          ? QByteArray("peer ") + QByteArray::number(peerId)
                                          : beginSender.getByteArray();
            Air::BeginTail::Kept::keep(
                msgId, tail, getGroupPersistentId(groupId).getByteArray() + member);
        }

        // KHANDAQ (audit F-5): RE-BINDING LIVES HERE, not in the CHUNK path. The msgId is broadcast, so any
        // member can forge a BEGIN for a transfer that is not theirs — but a repeat BEGIN used to be dropped
        // outright, which left the chunk path to guess when an assembly could change hands, and it guessed
        // from peer presence: a sender that merely went quiet for GC_CONFIRMED_PEER_TIMEOUT (~58s — a link
        // blip, a sleeping laptop, a backgrounded phone) falls out of toxcore's peer list, and any member
        // could then take the transfer over. Splitting it the other way is both safer and closer to how an
        // honest sender actually recovers, since a full resend always leads with a BEGIN:
        //   - chunks are still landing  -> live download, nobody may restart it (not even its own sender:
        //                                  wiping progress is what a resend is trying to avoid);
        //   - nothing is arriving       -> the peer that is actually delivering may re-declare it.
        // The only thing mutated here is the keep-alive on a duplicate BEGIN from the assembly's own
        // sender; a rejected BEGIN must never cost the previous assembly its state, so the actual swap
        // happens only once every check has passed (further below).
        bool replaceExisting = false;
        {
            const auto existing = ngcIncomingAssemblies.find(key);
            if (existing != ngcIncomingAssemblies.end()) {
                const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
                if (!ngcSenderMatchesAssembly(existing.value(), beginSender, peerId)) {
                    // A BEGIN from anyone else may only claim a slot the stale sweep below was going to
                    // free anyway — same threshold, so it takes nothing that was still someone's. That
                    // covers the live download (chunks landing => idle is short), and also the moment
                    // between an honest BEGIN and its first chunk, where "not receiving actively" alone
                    // would have let a member racing the broadcast msgId hijack the transfer outright.
                    if (nowMs - existing.value().lastActivityMs < NGC_ASSEMBLY_STALL_MS) {
                        return;
                    }
                    replaceExisting = true;   // stalled: re-bind to the peer that is really delivering
                } else if (existing.value().totalSize == totalSize
                           && existing.value().totalChunks == totalChunks
                           && existing.value().chunkPayload == chunkPayload
                           && existing.value().version == version) {
                    // KHANDAQ (task 14, desktop part 2): one fetched on a tap knows its hash from
                    // the BEGIN its sender leads the file with.
                    if (existing.value().fileSha256.isEmpty()) {
                        existing.value().fileSha256 = fileSha256;
                    }
                    // Same file, same parameters, from the peer this assembly belongs to: NEVER wipe the
                    // progress on a duplicate BEGIN (senders re-emit it to let a receiver rebuild), and do
                    // count it as activity — this is the honest sender proving it is alive, which is what
                    // keeps a half-received file out of the stale sweep while its resend spins up.
                    // Only PROGRESS may be kept alive this way: refreshing an assembly that has never
                    // taken a chunk would let a peer re-BEGIN every 59s to pin a cap slot and a pre-sized
                    // scratch file indefinitely — the very thing the sweep exists to prevent (audit #29).
                    // Nothing is lost by letting those expire: the next BEGIN rebuilds them from scratch.
                    if (existing.value().receivedCount > 0) {
                        existing.value().lastActivityMs = nowMs;
                        existing.value().arrival.heard(monotonicMs(), false);
                    }
                    qDebug() << "NGC chunked file: a BEGIN again for" << existing.value().fileName
                             << "while it comes, which goes on with"
                             << existing.value().receivedCount << "of" << totalChunks << "chunks";
                    return;
                } else {
                    // Our own sender restated DIFFERENT parameters for this msgId. Keeping the old ones
                    // silently mis-parsed every following chunk against a stale chunkPayload/totalChunks
                    // (wrong offsets, wrong completion point) — reparameterise instead.
                    replaceExisting = true;
                }
            }
        }

        // KHANDAQ (inbox #106, task 14): a file declined or cancelled here, and one the downloads
        // rule leaves to a tap, keep nothing: the first comes only on a tap again, the second's
        // entry waits for one (groupFileWaitsTap). A BEGIN whose sender toxcore cannot name yet
        // comes as before: its entry is made once it is here.
        if (!replaceExisting && !ngcIncomingAssemblies.contains(key)) {
            if (ngcStoppedFiles.contains(key)) {
                qDebug() << "NGC chunked file: a BEGIN of a file stopped here, dropped";
                return;
            }
            if (!beginSender.isEmpty()
                && (hidesGroupMember(beginSender)
                    || !groupFileComesByItself(groupId, fileName,
                                               static_cast<qint64>(totalSize)))) {
                qDebug() << "NGC chunked file waits for a tap:" << fileName << totalSize << "bytes";
                emit groupFileWaitsTap(static_cast<int>(groupId), beginSender, fileName,
                                       static_cast<qint64>(totalSize), msgId,
                                       ngcFileSentMs(data, length));
                return;
            }
        }

        // KHANDAQ (audit #29): evict stalled assemblies (no BEGIN/CHUNK activity for >60s) + delete their
        // scratch files BEFORE the cap check. Without this a peer sending 16 BEGINs and no chunks pins the
        // cap permanently (every later legitimate chunked file rejected) and leaves up to 16 pre-sized
        // 200MB scratch files (~3.2GB real disk on non-sparse filesystems) until app restart.
        {
            const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
            auto sweepIt = ngcIncomingAssemblies.begin();
            while (sweepIt != ngcIncomingAssemblies.end()) {
                if (nowMs - sweepIt.value().lastActivityMs > NGC_ASSEMBLY_STALL_MS) {
                    QFile::remove(sweepIt.value().outPath);
                    // 0.2.57: its entry, shown since its BEGIN, says it did not come.
                    const QByteArray sweptId = sweepIt.value().msgId;
                    sweepIt = ngcIncomingAssemblies.erase(sweepIt);
                    emit groupFileArrivalFailed(sweptId);
                } else {
                    ++sweepIt;
                }
            }
        }
        // KHANDAQ (audit A38): cap concurrent incoming assemblies — a peer flooding BEGINs for distinct
        // msgIds would otherwise pin unbounded memory (a received-bitmap + buffer per assembly).
        // A BEGIN that re-declares a key we already hold overwrites it and grows the table by nothing, so
        // it is not capped — otherwise a full table would block the one packet an honest sender uses to
        // recover. contains(key) here means "we decided to replace it": a repeat BEGIN we did not accept
        // returned above, and the sweep only ever removes entries.
        if (ngcIncomingAssemblies.size() >= 16 && !ngcIncomingAssemblies.contains(key)) {
            return;
        }

        NgcIncomingAssembly asm_;
        asm_.fileName = fileName;
        asm_.senderPk = beginSender;   // KHANDAQ (audit F-5) — may be empty, see senderPeerId
        asm_.senderPeerId = static_cast<qint64>(peerId);
        asm_.totalSize = totalSize;
        asm_.totalChunks = totalChunks;
        asm_.chunkPayload = chunkPayload;
        asm_.received = QVector<bool>(static_cast<int>(totalChunks), false);
        asm_.version = version;
        asm_.fileSha256 = fileSha256;
        // KHANDAQ (GRP-24): when the BEGIN that opens it says the file was sent.
        asm_.sentMs = ngcFileSentMs(data, length);

        // KHANDAQ (audit F-5): this BEGIN has now passed every check, so it may finally displace the
        // stalled assembly it re-declares. The scratch path is derived from the group and the
        // msgId, so the fresh Truncate of ngcOpenScratch reuses the same file and drops the old
        // bytes; only a differing path (a name scheme change across versions) would leak, hence the
        // explicit remove.
        const QString stalePath = replaceExisting && ngcIncomingAssemblies.contains(key)
                                      ? ngcIncomingAssemblies.value(key).outPath
                                      : QString();
        // The received file is delivered in-memory via groupFileReceived(); the scratch file is
        // deleted once assembly completes (see FILE_CHUNK below). asm_.fileName is kept only as the
        // display name handed to the UI.
        if (!ngcOpenScratch(asm_, groupId, msgId)) {
            return;
        }
        if (!stalePath.isEmpty() && stalePath != asm_.outPath) {
            QFile::remove(stalePath);
        }

        asm_.lastActivityMs = QDateTime::currentMSecsSinceEpoch();   // KHANDAQ (audit #29)
        asm_.groupId = groupId;
        asm_.msgId = msgId;
        asm_.toldMs = monotonicMs();
        asm_.arrival = Air::FileArrival(asm_.toldMs);
        ngcIncomingAssemblies.insert(key, asm_);
        qDebug() << "NGC chunked file begin:" << fileName << totalSize << "bytes" << totalChunks << "chunks";
        // 0.2.57: its entry shows from now on, as under way, so that a file whose chunks do not
        // come is not missing from the conversation: it ends as received, or as not come.
        emit groupFileArrivalStarted(static_cast<int>(groupId), beginSender, fileName,
                                     static_cast<qint64>(totalSize), msgId, asm_.sentMs);
        return;
    }

    if (pktId == NGC_PKT_FILE_CHUNK) {
        if (length < NGC_FILE_CHUNK_HEADER_SIZE + 1) {
            return;
        }
        const QByteArray msgId(reinterpret_cast<const char*>(data + 8), 32);
        const QString key = ngcAssemblyKey(groupId, msgId);
        auto it = ngcIncomingAssemblies.find(key);
        if (it == ngcIncomingAssemblies.end()) {
            return;
        }
        NgcIncomingAssembly& asm_ = it.value();
        // KHANDAQ (task 14, desktop part 2): a chunk of the version of its BEGIN, nothing else.
        if (asm_.version != version) {
            return;
        }
        // KHANDAQ (audit F-5): only the peer this assembly belongs to may feed it. Every rejection below
        // returns BEFORE the keep-alive, so a foreign chunk can neither hold a dead assembly open nor —
        // since it is the honest sender's own chunks that refresh the timer — get the honest one reaped.
        const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
        const ToxPk chunkSender = getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        bool adoptSender = false;
        if (!ngcSenderMatchesAssembly(asm_, chunkSender, peerId)) {
            // A bound assembly is NEVER re-opened here. Neither idle time nor the sender's absence from
            // the peer list is evidence of anything: a peer drops out of toxcore's list after
            // GC_CONFIRMED_PEER_TIMEOUT (~58s) for reasons that have nothing to do with the transfer — a
            // flaky link, a laptop suspending, a phone going to background — and treating that as "the
            // binding is dead, let whoever delivers adopt it" handed honest transfers to any member that
            // pushed a chunk during the gap, after which the real sender's own chunks were rejected under
            // its own key: the file could never complete, and its content was a mix of both peers'
            // attributed to the adopter. So: once a REAL pk is bound, a chunk from anyone else is dropped,
            // full stop. This costs the honest sender nothing it cannot recover — re-binding happens in
            // the BEGIN path above, and a full resend always leads with a BEGIN.
            if (ngcAssemblyReceivingActively(asm_, nowMs) || !asm_.senderPk.isEmpty()) {
                return;
            }
            // No identity was ever established (the pk lookup failed at BEGIN, so only a peer NUMBER was
            // recorded) and nothing is arriving: bind to the peer that actually delivers, once the packet
            // has proven itself well-formed below.
            adoptSender = true;
        } else if (asm_.senderPk.isEmpty() && !chunkSender.isEmpty()) {
            // Same peer number we bound at BEGIN, and its pk resolves now: record it, so a later peer-id
            // reuse cannot re-attribute the finished file to whoever inherited the number.
            adoptSender = true;
        }
        const uint32_t chunkIndex = ngcReadU32Be(data + 40);
        const uint32_t chunkSize = ngcReadU32Be(data + 44);
        // KHANDAQ (audit #30): also bound chunkSize by the declared chunkPayload. Without it a peer that
        // announced a small chunkPayload could send an oversized chunk (up to NGC_CHUNK_PAYLOAD_MAX),
        // growing the pre-sized scratch file past totalSize and overwriting neighbouring chunk slots ->
        // the delivered group file is inflated / corrupted.
        const qint64 offset = static_cast<qint64>(chunkIndex) * asm_.chunkPayload;
        // KHANDAQ (audit #30): bound each chunk by chunkPayload AND by totalSize. The chunkPayload bound
        // alone still let the LAST chunk (chunkSize==chunkPayload instead of the true remainder) write past
        // totalSize when totalSize isn't a multiple of chunkPayload -> in.readAll() delivered an inflated,
        // corrupted file. Clamping the write-end to totalSize closes it for every chunk.
        if (chunkIndex >= asm_.totalChunks || chunkSize == 0
            || chunkSize > asm_.chunkPayload
            || static_cast<uint64_t>(offset) + chunkSize > asm_.totalSize
            || NGC_FILE_CHUNK_HEADER_SIZE + chunkSize > length) {
            return;
        }
        // KHANDAQ (audit F-5): bind only on a packet that has proven itself well-formed — a malformed
        // chunk must never re-own an assembly. Duplicates still count as activity: an honest sender that
        // re-broadcasts what we already have is alive, and reaping its assembly would fail the transfer.
        if (adoptSender) {
            if (!chunkSender.isEmpty()) {
                asm_.senderPk = chunkSender;
            }
            asm_.senderPeerId = static_cast<qint64>(peerId);
        }
        asm_.lastActivityMs = nowMs;   // KHANDAQ (audit #29): keep alive on activity from our sender
        const qint64 steadyMs = monotonicMs();
        if (asm_.received.at(static_cast<int>(chunkIndex))) {
            asm_.arrival.heard(steadyMs, false);
            return;
        }

        QFile outFile(asm_.outPath);
        if (!outFile.open(QIODevice::ReadWrite)) {
            return;
        }
        outFile.seek(offset);
        outFile.write(reinterpret_cast<const char*>(data + NGC_FILE_CHUNK_HEADER_SIZE),
                      static_cast<qint64>(chunkSize));
        outFile.close();

        asm_.received[static_cast<int>(chunkIndex)] = true;
        ++asm_.receivedCount;
        asm_.arrival.heard(steadyMs, true);

        if (asm_.receivedCount < asm_.totalChunks) {
            if (steadyMs - asm_.toldMs >= groupFileProgressMs) {
                asm_.toldMs = steadyMs;
                const qint64 came =
                    qMin(static_cast<qint64>(asm_.totalSize),
                         static_cast<qint64>(asm_.receivedCount) * asm_.chunkPayload);
                emit groupFileArrivalProgress(msgId, came);
            }
            return;
        }

        // KHANDAQ (audit A39): capture what we need from asm_ into locals BEFORE remove(key) — asm_ is a
        // reference into ngcIncomingAssemblies and dangles afterwards — and delete the opaque scratch
        // file on every exit path (it was previously left on disk on all of them).
        const QString scratchPath = asm_.outPath;
        const QString displayName = asm_.fileName;
        const uint8_t wholeVersion = asm_.version;
        const QByteArray wholeSha256 = asm_.fileSha256;
        const qint64 wholeSentMs = asm_.sentMs;
        // KHANDAQ (audit F-5): attribute the file to the pk recorded at BEGIN, not to whoever holds
        // peerId now — toxcore reuses peer ids after a rejoin, so re-resolving can name another member.
        const ToxPk sender = asm_.senderPk;
        ngcIncomingAssemblies.remove(key);
        // 0.2.57: a file that ends here without coming leaves no entry under way either.
        if (sender == getSelfPublicKey()) {
            QFile::remove(scratchPath);
            emit groupFileArrivalFailed(msgId);
            return;
        }

        if (ngcFileMsgIdSeen(groupId, msgId)) {
            // It came another way first, and its entry ended with it.
            QFile::remove(scratchPath);
            emit groupFileArrivalFailed(msgId);
            return;
        }
        // KHANDAQ (task 14, desktop part 2): the file whole takes a name of its own beside its part
        // and is handed over by it, never read into memory: the window moves it where the file
        // goes. A part that cannot become one is given up.
        const QString wholePath = ngcWholePath(scratchPath);
        QFile::remove(wholePath);
        if (!QFile::rename(scratchPath, wholePath)) {
            QFile::remove(scratchPath);
            emit groupFileArrivalFailed(msgId);
            return;
        }
        const qint64 wholeSize = QFileInfo(wholePath).size();
        const QDateTime cameAt = QDateTime::currentDateTime();
        if (wholeVersion == Air::LargeFiles::versionV2) {
            // KHANDAQ (task 14, desktop part 2, section 3): a file of v2 is checked whole by the
            // hash of its BEGIN, off the thread of the node; one that is not that file, or whose
            // hash never came, is given up, and Download again asks for it whole.
            const QPointer<Core> self(this);
            std::ignore = QtConcurrent::run(&Air::fileReads(), [self, wholePath, wholeSha256,
                                                                 groupId, sender, displayName,
                                                                 wholeSize, cameAt, msgId,
                                                                 wholeSentMs] {
                const bool same = !wholeSha256.isEmpty()
                                  && Air::LargeFiles::fileSha256(wholePath) == wholeSha256;
                if (!same) {
                    QFile::remove(wholePath);
                }
                Core* const core = self.data();
                if (!core) {
                    return;
                }
                // Signals go to the receivers' own threads: the window takes it on its thread.
                if (!same) {
                    qWarning() << "NGC chunked file of v2 is not the file its BEGIN named; given up";
                    emit core->groupFileArrivalFailed(msgId);
                    return;
                }
                qDebug() << "NGC chunked file of v2 complete and checked:" << wholeSize << "bytes";
                emit core->groupFileArrived(static_cast<int>(groupId), sender, displayName,
                                            wholePath, wholeSize, cameAt, msgId, wholeSentMs);
            });
            return;
        }
        qDebug() << "NGC chunked file complete:" << displayName << wholeSize << "bytes";
        // Live, reassembled from chunks — same authentication as the single-packet case above.
        emit groupFileArrived(static_cast<int>(groupId), sender, displayName, wholePath, wholeSize,
                              cameAt, msgId, wholeSentMs);
        return;
    }

    if (pktId == NGC_PKT_SYNC_FILE && isPrivate) {
        if (length <= NGC_SYNC_FILE_HEADER_SIZE
            || length > NGC_SYNC_FILE_HEADER_SIZE + NGC_SINGLE_PKT_MAX_FILESIZE) {
            return;
        }
        uint32_t ts = 0;
        for (int i = 0; i < 4; ++i) {
            ts = (ts << 8) | data[72 + i];
        }
        // KHANDAQ (audit F-6): enforce the same acceptance window as the mobile clients (at most 5 min
        // into the future, at most 200 min into the past). The senders only ever sync rows younger than
        // 130 min, so no honest packet can fall outside it — but without the check this client accepted
        // any epoch value, letting an injected file be stamped 1970 or 2106 and pinned to the top/bottom
        // of the chat log forever, and leaving the three platforms disagreeing about what history exists.
        // Checked BEFORE ngcFileMsgIdSeen() below: a rejected packet must not burn its msg id, or a
        // forged copy would suppress the honest file that carries the same id.
        const int64_t nowSecs = QDateTime::currentMSecsSinceEpoch() / 1000;
        const int64_t tsSecs = static_cast<int64_t>(ts);
        // KHANDAQ (inbox #137, 04.12.2026): from the server of an open serve, the window of its
        // session instead (rule 27), within the session's own bounds (rule 30).
        const ToxPk relayer = getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
        const qint64 fileBytes = static_cast<qint64>(length - NGC_SYNC_FILE_HEADER_SIZE);
        const int sessionAccepts = historySessionAccepts(groupId, relayer, tsSecs, fileBytes);
        if (sessionAccepts == Air::NewMemberHistory::acceptDrop) {
            return;
        }
        const bool ofSession = sessionAccepts == Air::NewMemberHistory::acceptSession;
        // KHANDAQ (11.12.2026, rule 38): as a text of the history (handleSyncedGroupText).
        if (!ofSession && !isGroupPublic(static_cast<int>(groupId))) {
            qDebug() << "A file of the history of group" << groupId << "that is not public; dropped";
            return;
        }
        if (!ofSession && (tsSecs > nowSecs + 5 * 60 || tsSecs < nowSecs - 200 * 60)) {
            return;
        }
        const QByteArray msgId(reinterpret_cast<const char*>(data + 8), 32);
        // KHANDAQ (audit F-6): orig_sender_pk is unauthenticated — the syncing peer picks it freely, so a
        // malicious member can attribute a synced file to anyone. The wire format has no signature and
        // adding one would break the shipped clients, so this pk is treated as a per-message display
        // value only: it must never feed a peer-name/peer-identity table. In particular the peer_name(25)
        // field of this packet is deliberately NOT parsed — the sender name shown in the chat log is
        // resolved locally from the group's own peer list. Keep it that way.
        const QByteArray origSenderRaw(reinterpret_cast<const char*>(data + 40), 32);
        if (origSenderRaw == QByteArray(32, '\0')) {
            return; // all-zero pk is no member; it would show up as a phantom sender in history
        }
        const ToxPk origSender(origSenderRaw);
        // KHANDAQ (0.2.57, review): a record that names us is our own file echoed back, or a
        // forgery: every member sees our key in the group, and a file "of ours" would skip the hold
        // of Khandaq Community (Widget::onGroupFileReceived) and stand in the chat under our name.
        // So our key in the group is dropped as our Tox key always was.
        if (origSender == getSelfPublicKey()
            || origSender == getGroupSelfPublicKey(static_cast<int>(groupId))) {
            return;
        }
        // After the checks of the record itself, as the time window above: a record dropped there
        // must not burn its msg id, or a forged copy would suppress the honest file with that id.
        if (ngcFileMsgIdSeen(groupId, msgId)) {
            return;
        }
        const QString fileName = ngcParseFilename(data + 101, 255);
        const QByteArray fileData(reinterpret_cast<const char*>(data + NGC_SYNC_FILE_HEADER_SIZE),
                                  static_cast<int>(length - NGC_SYNC_FILE_HEADER_SIZE));
        const QDateTime when = QDateTime::fromSecsSinceEpoch(static_cast<qint64>(tsSecs));
        // KHANDAQ (audit F-6): log the peer that actually delivered the packet next to the claimed
        // orig sender — the only trace we have when the two disagree.
        qDebug() << "NGC sync file received: group" << groupId << "orig sender"
                 << origSender.toString().left(8) << "via peer"
                 << getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId)).toString().left(8)
                 << fileName << fileData.size() << "bytes";
        // KHANDAQ (K-01): SYNCED. `origSender` came out of the packet body, not from toxcore —
        // the peer that sent it to us is a different key entirely (logged above). Nothing has
        // authenticated the attribution.
        // KHANDAQ (05.12.2026, K-01): a file proves its author only when the author relays it, as
        // a text does; another member's copy shows under "Author not confirmed".
        const bool authorProved =
            Air::relayProvesAuthor(relayer.getByteArray(), origSender.getByteArray());
        // KHANDAQ (task 31, version 2.1): the member whose serve brings this file, before it.
        emit groupServedRow(static_cast<int>(groupId), origSender, 0, msgId, relayer);
        // KHANDAQ (MED-17, X-5): one the downloads rule leaves to a tap keeps nothing; its entry
        // waits for the tap at the time on its row.
        if (wholeGroupFileWaitsTap(groupId, fileName, fileData.size(), msgId)) {
            emit groupFileWaitsTapRelayed(static_cast<int>(groupId), origSender, fileName,
                                          fileData.size(), msgId, when, authorProved);
        } else {
            emit groupFileReceived(static_cast<int>(groupId), origSender, fileName, fileData, when,
                                   true, msgId, authorProved, 0);
        }
        if (ofSession) {
            historySessionKept(groupId, tsSecs, fileBytes);
        }
        return;
    }
}

/**
 * @brief 0.2.57: looks at the files that come in chunks (Air::FileArrival). One whose chunks
 * stopped while its sender is in the group asks it for those it misses (askForMissingChunks); one
 * that does not come is given up, its scratch file with it, and its entry says so. process() calls
 * it with coreLoopLock held; the tests call it with a clock of their own.
 */
void Core::checkGroupFileArrivals(qint64 nowMs)
{
    QMutexLocker ml{&coreLoopLock};

    // KHANDAQ (2026-11-22): while no file comes there is nothing to look at. begin() would detach
    // the empty hash, which writes it, and the hash is the process's (ngcForgetFiles): two cores
    // started at once (test_core starts two) did that together, and one of them walked the table
    // the other had just put in its place.
    if (ngcIncomingAssemblies.isEmpty()) {
        return;
    }
    QVector<QByteArray> givenUp;
    for (auto it = ngcIncomingAssemblies.begin(); it != ngcIncomingAssemblies.end();) {
        NgcIncomingAssembly& assembly = it.value();
        const int64_t senderPeer =
            ignoresGroup(assembly.groupId) ? -1 : ngcSenderPeerNow(tox.get(), assembly);
        const Air::FileArrival::Step step = assembly.arrival.look(nowMs, senderPeer >= 0);
        if (step == Air::FileArrival::Step::Ask) {
            askForMissingChunks(assembly.groupId, static_cast<uint32_t>(senderPeer),
                                assembly.msgId, assembly.received, assembly.version);
        } else if (step == Air::FileArrival::Step::GiveUp) {
            qDebug() << "NGC chunked file given up:" << assembly.fileName << "with"
                     << assembly.receivedCount << "of" << assembly.totalChunks << "chunks, after"
                     << assembly.arrival.requests() << "requests";
            QFile::remove(assembly.outPath);
            givenUp.append(assembly.msgId);
            it = ngcIncomingAssemblies.erase(it);
            continue;
        }
        ++it;
    }
    for (const QByteArray& fileId : givenUp) {
        emit groupFileArrivalFailed(fileId);
    }
}

/**
 * @brief 0.2.57: asks the sender of a file that comes for the chunks it misses (pkt 0x14): as a
 * list of the first Air::FileRequest::maxListed of them, the form iOS writes and every client
 * reads; to the sender alone, as Android does, or to the group when toxcore cannot send it so,
 * where the others drop a request for a file that is not theirs. Called with coreLoopLock held.
 */
void Core::askForMissingChunks(uint32_t groupId, uint32_t senderPeer, const QByteArray& msgId,
                               const QVector<bool>& received, uint8_t version)
{
    // KHANDAQ (inbox #106, task 14): with nothing of the file here, the whole of it, as Android
    // asks (a count of 0 and nothing after it, Air::FileRequest::tail): its sender sends its BEGIN
    // and every chunk to us alone. A list names 256 chunks at most, which 24 requests could not
    // cover for a file of 200 MiB.
    const QByteArray tail = Air::FileRequest::tail(received);
    if (tail.isEmpty() || msgId.size() != 32) {
        return;
    }
    const bool whole = !received.contains(true);
    QByteArray request(static_cast<int>(NGC_FILE_REQUEST_HEADER_SIZE) - 4, 0);
    uint8_t* const head = reinterpret_cast<uint8_t*>(request.data());
    ngcPutMagic(head);
    // KHANDAQ (task 14, desktop part 2): a file of v2 is asked for in v2 (02 14).
    head[6] = version;
    head[7] = NGC_PKT_FILE_REQUEST;
    memcpy(head + 8, msgId.constData(), 32);
    request.append(tail);
    const uint8_t* const p = reinterpret_cast<const uint8_t*>(request.constData());
    const qint64 asked = whole ? received.size() : Air::FileRequest::missing(received).size();
    const size_t length = static_cast<size_t>(request.size());
    Tox_Err_Group_Send_Custom_Private_Packet privateError;
    tox_group_send_custom_private_packet(tox.get(), groupId, senderPeer, true, p, length,
                                         &privateError);
    if (privateError == TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "NGC chunked file: asked its sender for" << asked << "chunks"
                 << (whole ? "(whole)" : "");
        return;
    }
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), groupId, true, p, length, &error);
    qDebug() << "NGC chunked file: asked the group for" << asked
             << "chunks; to the sender alone it failed with" << static_cast<int>(privateError)
             << ", to the group" << static_cast<int>(error);
}

/**
 * @brief Send a file into an NGC group (single pkt 0x11 or chunked 0x12/0x13 for larger files).
 */
bool Core::sendGroupFile(int groupId, const QString& fileName, const QString& localPath,
                         const QByteArray& fileData, const QString& replyHeader,
                         QByteArray* queuedId, qint64 sentMs)
{
    QMutexLocker ml{&coreLoopLock};

    if (queuedId != nullptr) {
        queuedId->clear();
    }
    if (fileData.isEmpty()) {
        return sendGroupFileFromPath(groupId, fileName, localPath, replyHeader, queuedId, sentMs);
    }

    if (fileData.size() > Air::LargeFiles::groupSendCap(groupV2SendOn)) {
        qWarning() << "sendGroupFile: file too large" << fileData.size();
        return false;
    }

    if (static_cast<size_t>(fileData.size()) > NGC_SINGLE_PKT_MAX_FILESIZE) {
        return sendGroupFileFromPath(groupId, fileName, localPath, replyHeader, queuedId, sentMs);
    }

    // KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a
    // group): toxcore takes a packet for nobody and says it went, so a file of one packet sent
    // while it had confirmed nobody else showed as sent and reached no one. A phone away, as
    // phones mostly are, never got it, while the phones keep their own files for a member (the
    // small ones too, Android since 0.2.56) and this device keeps its texts for one
    // (GroupMessageDispatcher). Such a file waits now as a file of more packets does
    // (Air::GroupFileQueue), and so does one chosen while the files of its group wait: it goes
    // after them. A group that is not connected, or where we only observe, refuses it at once.
    // KHANDAQ (task 24, D1): and one chosen while a photo or a video before it waits for its tail.
    if (groupFileMembers(groupId) <= 0 || groupFileQueue.waits(groupId)
        || groupFileTails.contains(groupId)) {
        return queueGroupFile(groupId, fileName, localPath, fileData.size(), replyHeader,
                              fileData, queuedId, QByteArray(), sentMs);
    }

    QByteArray msgId(32, 0);
    QRandomGenerator::system()->fillRange(reinterpret_cast<quint32*>(msgId.data()), 8);
    // KHANDAQ (X-5): kept for a member who asks for it again (keepSentGroupFile).
    OutgoingGroupFile kept;
    kept.group = groupId;
    kept.chatId = groupChatId(tox.get(), static_cast<uint32_t>(groupId));
    kept.fileName = fileName;
    kept.localPath = localPath;
    kept.size = fileData.size();
    kept.replyHeader = replyHeader;
    kept.data = fileData;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): sent now, which its entry and its packet
    // say: the time the window gives, the next stamp of its chat (27.12.2026), or now.
    kept.sentMs = sentMs > 0 ? sentMs : QDateTime::currentMSecsSinceEpoch();
    if (!sendGroupFilePacket(static_cast<uint32_t>(groupId), msgId, kept)) {
        return false;
    }
    ngcFileMsgIdSeen(static_cast<uint32_t>(groupId), msgId);
    keepSentGroupFile(msgId, kept, monotonicMs());
    emit groupFileSent(groupId, fileName, localPath, fileData.size(), msgId, replyHeader,
                       kept.sentMs);
    return true;
}

/**
 * @brief KHANDAQ (29.11.2026): a file of one packet (pkt 0x11), whole, and the reply it goes as
 * right after it. False when the group refuses the packet. Called with coreLoopLock held.
 */
QByteArray Core::groupFileSingleOf(const OutgoingGroupFile& send, const QByteArray& fileId)
{
    return ngcFilePacket(fileId, send.fileName, send.data, Air::LargeFiles::createdOf(send.sentMs));
}

QByteArray Core::groupFileBeginOf(const OutgoingGroupFile& send, const QByteArray& fileId)
{
    return ngcBeginPacketOf(fileId, send.fileName, send.size, send.version, send.fileSha256,
                            send.noticeHash, Air::LargeFiles::createdOf(send.sentMs));
}

QByteArray Core::groupFileBeginOf(const GroupFileResend& resend)
{
    return ngcBeginPacketOf(resend.fileId, resend.fileName, resend.size, resend.version,
                            resend.fileSha256, resend.noticeHash,
                            Air::LargeFiles::createdOf(resend.sentMs));
}

bool Core::sendGroupFilePacket(uint32_t groupNumber, const QByteArray& fileId,
                               const OutgoingGroupFile& send)
{
    const QByteArray packet = groupFileSingleOf(send, fileId);
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), groupNumber, true,
                                 reinterpret_cast<const uint8_t*>(packet.constData()),
                                 static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK) {
        qWarning() << "sendGroupFile: tox_group_send_custom_packet failed, error"
                   << static_cast<int>(error);
        return false;
    }
    // KHANDAQ (28.11.2026): the reply it goes as, right after it (SPEC 28.11, item 2).
    sendGroupFileReply(groupNumber, fileId, send.replyHeader);
    return true;
}

QList<QByteArray> Core::groupFilePackets(const QByteArray& fileId, const QString& fileName,
                                         const QString& localPath, qint64 sentMs)
{
    const quint32 created = Air::LargeFiles::createdOf(sentMs);
    QFile source(localPath);
    if (fileId.size() != 32 || !source.open(QIODevice::ReadOnly) || source.size() <= 0) {
        return {};
    }
    const qint64 size = source.size();
    if (static_cast<uint64_t>(size) <= NGC_SINGLE_PKT_MAX_FILESIZE) {
        return {ngcFilePacket(fileId, fileName, source.readAll(), created)};
    }
    QList<QByteArray> packets{ngcBeginPacket(fileId, fileName, size, created)};
    for (int chunk = 0; chunk < Air::GroupFileQueue::chunkCount(size); ++chunk) {
        const QByteArray packet = ngcChunkPacket(source, fileId, size, chunk);
        if (packet.isEmpty()) {
            return {};
        }
        packets.append(packet);
    }
    return packets;
}

QByteArray Core::groupFilePacket(const QByteArray& fileId, const QString& fileName,
                                 const QString& localPath, int chunk, quint8 version,
                                 const QByteArray& fileSha256, const QByteArray& noticeHash,
                                 qint64 sentMs)
{
    QFile source(localPath);
    if (fileId.size() != 32 || !source.open(QIODevice::ReadOnly) || source.size() <= 0) {
        return {};
    }
    const qint64 size = source.size();
    if (chunk < 0) {
        return ngcBeginPacketOf(fileId, fileName, size, version, fileSha256, noticeHash,
                                Air::LargeFiles::createdOf(sentMs));
    }
    return ngcChunkPacket(source, fileId, size, chunk, version);
}

void Core::setGroupFileNotices(std::function<QString(const QString&, qint64)> words,
                               std::function<bool(const QByteArray&)> sentBefore)
{
    QMutexLocker ml{&coreLoopLock};
    groupFileNoticeWords = std::move(words);
    groupFileNoticeSentBefore = std::move(sentBefore);
}

bool Core::sendGroupFileFromPath(int groupId, const QString& fileName, const QString& localPath,
                                 const QString& replyHeader, QByteArray* queuedId, qint64 sentMs)
{
    // KHANDAQ (internal audit 2026-08-22): every other entry point into toxcore takes this lock; this
    // one did not, so a group file sent from the GUI thread raced tox_iterate on the core thread.
    // coreLoopLock is a CompatibleRecursiveMutex (core.h), so the nested sendGroupFile call below
    // re-enters it rather than deadlocking.
    QMutexLocker ml{&coreLoopLock};
    if (queuedId != nullptr) {
        queuedId->clear();
    }
    QFile in(localPath);
    if (!in.open(QIODevice::ReadOnly)) {
        qWarning() << "sendGroupFileFromPath: cannot open" << localPath;
        return false;
    }

    QString wireName = fileName.trimmed();
    if (wireName.isEmpty()) {
        wireName = QFileInfo(localPath).fileName();
    }

    const qint64 fileSize = in.size();
    if (fileSize <= 0 || fileSize > Air::LargeFiles::groupSendCap(groupV2SendOn)) {
        qWarning() << "sendGroupFileFromPath: invalid size" << fileSize;
        return false;
    }

    if (static_cast<uint64_t>(fileSize) <= NGC_SINGLE_PKT_MAX_FILESIZE) {
        const QByteArray payload = in.readAll();
        in.close();
        return sendGroupFile(groupId, wireName, localPath, payload, replyHeader, queuedId, sentMs);
    }
    in.close();

    // 0.2.56: the chunks go from the loop of the node, at their pace (sendGroupFileChunks); the
    // window's thread only queues the file. Air::GroupFileQueue says why.
    return queueGroupFile(groupId, wireName, localPath, fileSize, replyHeader, QByteArray(),
                          queuedId, QByteArray(), sentMs);
}

bool Core::queueGroupAlbumItem(int groupId, const QString& fileName, const QString& localPath,
                               const QString& replyHeader, const QByteArray& fileId,
                               qint64 sentMs)
{
    QMutexLocker ml{&coreLoopLock};
    if (fileId.size() != 32) {
        return false;
    }
    QFile in(localPath);
    if (!in.open(QIODevice::ReadOnly)) {
        qWarning() << "queueGroupAlbumItem: cannot open" << localPath;
        return false;
    }
    QString wireName = fileName.trimmed();
    if (wireName.isEmpty()) {
        wireName = QFileInfo(localPath).fileName();
    }
    const qint64 fileSize = in.size();
    if (fileSize <= 0 || fileSize > Air::LargeFiles::groupSendCap(groupV2SendOn)) {
        qWarning() << "queueGroupAlbumItem: invalid size" << fileSize;
        return false;
    }
    // A file of one packet waits in the queue with its bytes, as one that waits for a member.
    const QByteArray data = static_cast<uint64_t>(fileSize) <= NGC_SINGLE_PKT_MAX_FILESIZE
                                ? in.readAll()
                                : QByteArray();
    in.close();
    if (static_cast<uint64_t>(fileSize) <= NGC_SINGLE_PKT_MAX_FILESIZE && data.size() != fileSize) {
        qWarning() << "queueGroupAlbumItem: cannot read" << localPath;
        return false;
    }
    return queueGroupFile(groupId, wireName, localPath, fileSize, replyHeader, data, nullptr,
                          fileId, sentMs);
}

bool Core::queueWaitingGroupFile(int groupId, const QString& fileName, const QString& localPath,
                                 qint64 size, qint64 sentMs, const QString& replyHeader,
                                 const QByteArray& fileId)
{
    const QFileInfo kept(localPath);
    if (localPath.isEmpty()
        || !Air::sentFileServable(kept.isFile(), kept.size(),
                                  kept.lastModified().toMSecsSinceEpoch(), size, sentMs)) {
        return false;
    }
    return queueGroupAlbumItem(groupId, fileName, localPath, replyHeader, fileId, sentMs);
}

/**
 * @brief A file to send into the group from the loop of the node (sendGroupFileChunks), in the
 * order and at the pace of Air::GroupFileQueue: groupFileSendStarted, then what comes of it.
 * data: KHANDAQ (29.11.2026), the whole of a file of one packet, which waits there for a member
 * of its group (sendGroupFile); empty for a file of more packets, read from localPath as its
 * chunks go. False when the group would refuse the packets of the file now: nothing is sent
 * then. queuedId: KHANDAQ (inbox #44), set to the id the file waits as, or null. Called with
 * coreLoopLock held.
 */
bool Core::queueGroupFile(int groupId, const QString& fileName, const QString& localPath,
                          qint64 size, const QString& replyHeader, const QByteArray& data,
                          QByteArray* queuedId, const QByteArray& fileId, qint64 sentMs)
{
    OutgoingGroupFile send;
    send.group = groupId;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when its row says it was sent: now, or for
    // one sent again under its id, its row's time; every packet that starts it says so.
    send.sentMs = sentMs > 0 ? sentMs : QDateTime::currentMSecsSinceEpoch();
    send.chatId = groupChatId(tox.get(), static_cast<uint32_t>(groupId));
    send.fileName = fileName;
    send.localPath = localPath;
    send.size = size;
    send.replyHeader = replyHeader;
    send.data = data;
    if (send.chatId.isEmpty()) {
        return false;
    }
    // A group that would refuse the packets of the file now is said at once, as before: one that
    // is not connected, or where we only observe. The BEGIN goes from the loop, in its turn and
    // once the files going leave room for its chunks (Air::GroupFileQueue).
    if (getGroupConnection(groupId) < 0 || getGroupSelfRole(groupId) == TOX_GROUP_ROLE_OBSERVER) {
        qWarning() << "sendGroupFileFromPath: the group takes no packets now";
        return false;
    }
    // KHANDAQ (30.11.2026): an item of an album goes under its tag (queueGroupAlbumItem).
    QByteArray msgId = fileId;
    if (msgId.size() != 32) {
        msgId = QByteArray(32, 0);
        QRandomGenerator::system()->fillRange(reinterpret_cast<quint32*>(msgId.data()), 8);
    }
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a file over 200 MiB goes
    // as v2, only with v2 sending on; its notice goes once, after its first BEGIN, unless it went
    // before (Send again, also after a restart).
    send.version = data.isEmpty() ? Air::LargeFiles::sendVersionOf(size, groupV2SendOn)
                                  : static_cast<quint8>(NGC_VERSION);
    if (send.version == 0) {
        qWarning() << "sendGroupFileFromPath: no group takes" << size << "bytes from this build";
        return false;
    }
    const bool v2 = send.version == Air::LargeFiles::versionV2;
    if (v2
        && !prepareGroupFileV2(send, !groupFileNoticeSentBefore
                                         || !groupFileNoticeSentBefore(msgId))) {
        return false;
    }
    // A file of v2 waits for the hash of the whole of it before its BEGIN (groupFileHashed).
    // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): a photo or a video of v1 in chunks
    // waits for the tail of its BEGIN, made from its picture (groupFileTailed).
    // One chosen after such a photo or video waits for it.
    const bool tailed = !v2 && data.isEmpty()
                        && Air::LargeFiles::kindBeforeBytes(fileName)
                               != Air::LargeFiles::TheirKind::File;
    const bool behindTails = !v2 && !groupFileTails.value(groupId).isEmpty();
    if (tailed || behindTails) {
        TailWait wait;
        wait.fileId = msgId;
        wait.size = size;
        wait.ready = !tailed;
        groupFileTails[groupId].append(wait);
    } else if (!v2) {
        groupFileQueue.add(groupId, msgId, size, !data.isEmpty());
        groupFileQueue.setMembers(groupId, groupFileMembers(groupId), monotonicMs());
    }
    outgoingGroupFiles.insert(msgId, send);
    ngcFileMsgIdSeen(static_cast<uint32_t>(groupId), msgId);
    if (queuedId != nullptr) {
        *queuedId = msgId;
    }
    emit groupFileSendStarted(groupId, fileName, localPath, size, msgId, replyHeader, send.sentMs);
    if (v2) {
        hashGroupFile(msgId, localPath, size);
    } else if (tailed) {
        tailGroupFile(msgId, localPath, fileName, size);
    }
    return true;
}

/**
 * @brief KHANDAQ (task 14, desktop part 2): the notice of a file of ours of v2 in the words of
 * the window, and its hash, which every BEGIN of it names. False without words: no file over 200
 * MiB goes then. Called with coreLoopLock held.
 */
bool Core::prepareGroupFileV2(OutgoingGroupFile& send, bool noticeDue)
{
    send.noticeText = groupFileNoticeWords ? groupFileNoticeWords(send.fileName, send.size)
                                           : QString();
    if (send.noticeText.isEmpty()) {
        qWarning() << "A file over 200 MiB has no words for its notice; it does not go";
        return false;
    }
    send.noticeHash = Air::LargeFiles::noticeHash(send.noticeText);
    send.noticeDue = noticeDue;
    return true;
}

/**
 * @brief KHANDAQ (task 14, desktop part 2): reads a file of ours of v2 for its hash on the threads
 * of the files of the user, never on the node's (groupFileHashed). Called with coreLoopLock held.
 */
void Core::hashGroupFile(const QByteArray& fileId, const QString& localPath, qint64 size)
{
    for (int index = groupFileHashJobs.size() - 1; index >= 0; --index) {
        if (groupFileHashJobs.at(index).isFinished()) {
            groupFileHashJobs.removeAt(index);
        }
    }
    const std::shared_ptr<std::atomic_bool> stop = groupFileHashStop;
    groupFileHashJobs.append(
        QtConcurrent::run(&Air::fileReads(), [this, stop, fileId, localPath, size] {
            const QByteArray sha256 = Air::LargeFiles::fileSha256(localPath, *stop);
            // The core goes: it waits for this read (~Core), and is read no more.
            if (!stop->load()) {
                groupFileHashed(fileId, localPath, size, sha256);
            }
        }));
}

/**
 * @brief KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): makes the tail of the BEGIN of a
 * photo or a video of ours from its picture, on the threads of the files of the user, never on the
 * node's (groupFileTailed). Called with coreLoopLock held.
 */
void Core::tailGroupFile(const QByteArray& fileId, const QString& localPath,
                         const QString& fileName, qint64 size)
{
    const std::shared_ptr<std::atomic_bool> stop = groupFileHashStop;
    groupFileHashJobs.append(QtConcurrent::run(
        &Air::fileReads(), [this, stop, fileId, localPath, fileName, size] {
            const QByteArray tail = Air::BeginTail::ofFile(localPath, fileName);
            // The core goes: it waits for this read (~Core), and is read no more.
            if (!stop->load()) {
                groupFileTailed(fileId, localPath, size, tail);
            }
        }));
}

/**
 * @brief KHANDAQ (task 24, D1): the tail of a photo or a video of ours came, or none could be made:
 * its BEGIN carries it from now on (ngcBeginPacket), and it joins the queue. One cancelled or
 * changed meanwhile is left as it is.
 */
void Core::groupFileTailed(const QByteArray& fileId, const QString& localPath, qint64 size,
                           const QByteArray& tail)
{
    QMutexLocker ml{&coreLoopLock};
    Air::BeginTail::Kept::keepOurs(fileId, tail);
    for (auto group = groupFileTails.begin(); group != groupFileTails.end(); ++group) {
        for (TailWait& wait : group.value()) {
            if (wait.fileId == fileId && wait.size == size) {
                wait.ready = true;
                const auto going = outgoingGroupFiles.constFind(fileId);
                // One changed meanwhile is left as it is: it goes nowhere from here.
                if (going != outgoingGroupFiles.constEnd()
                    && going.value().localPath != localPath) {
                    wait.size = -1;
                }
                flushGroupFileTails(group.key());
                return;
            }
        }
    }
}

/**
 * @brief KHANDAQ (task 24, D1): the files of a group whose tails are ready, and every one before
 * them, join the queue in the order they were chosen; one cancelled meanwhile is passed over.
 * Called with coreLoopLock held.
 */
void Core::flushGroupFileTails(int groupId)
{
    QList<TailWait>& waits = groupFileTails[groupId];
    while (!waits.isEmpty() && waits.first().ready) {
        const TailWait wait = waits.takeFirst();
        const auto going = outgoingGroupFiles.constFind(wait.fileId);
        if (going == outgoingGroupFiles.constEnd() || wait.size != going.value().size) {
            continue;
        }
        groupFileQueue.add(groupId, wait.fileId, wait.size, !going.value().data.isEmpty());
        groupFileQueue.setMembers(groupId, groupFileMembers(groupId), monotonicMs());
    }
    if (waits.isEmpty()) {
        groupFileTails.remove(groupId);
    }
}

/**
 * @brief KHANDAQ (task 14, desktop part 2): the hash of a file of ours of v2 came: one that goes
 * joins the queue, its BEGIN first; one of the history (restoreSentGroupFile) answers the
 * requests that waited for it. One that cannot be read is not sent, and one cancelled or changed
 * meanwhile is left as it is.
 */
void Core::groupFileHashed(const QByteArray& fileId, const QString& localPath, qint64 size,
                           const QByteArray& fileSha256)
{
    QMutexLocker ml{&coreLoopLock};
    const auto going = outgoingGroupFiles.find(fileId);
    if (going != outgoingGroupFiles.end()) {
        OutgoingGroupFile& send = going.value();
        if (send.version != Air::LargeFiles::versionV2 || !send.fileSha256.isEmpty()
            || send.localPath != localPath || send.size != size) {
            return;
        }
        if (fileSha256.isEmpty()) {
            failGroupFileSend(fileId, "read for its hash");
            return;
        }
        send.fileSha256 = fileSha256;
        groupFileQueue.add(send.group, fileId, size, false);
        groupFileQueue.setMembers(send.group, groupFileMembers(send.group), monotonicMs());
        return;
    }
    const QList<Air::SentFileLookups::Request> requests = groupFileHashRequests.take(fileId);
    const auto kept = sentGroupFiles.find(fileId);
    if (kept == sentGroupFiles.end() || !kept.value().fileSha256.isEmpty()
        || kept.value().localPath != localPath || kept.value().size != size) {
        return;
    }
    if (fileSha256.isEmpty()) {
        groupFileResendBudget.forget(fileId);
        sentGroupFiles.erase(kept);
        return;
    }
    kept.value().fileSha256 = fileSha256;
    const uint32_t group = static_cast<uint32_t>(kept.value().group);
    for (const Air::SentFileLookups::Request& request : requests) {
        answerGroupFileRequest(group, request.peer,
                               reinterpret_cast<const uint8_t*>(request.packet.constData()),
                               static_cast<size_t>(request.packet.size()));
    }
}

/**
 * @brief Whether the group of the file is still the one it was chosen for: not left, and its
 * number not given to another group meanwhile. Called with coreLoopLock held.
 */
bool Core::sendsGroupFileTo(const OutgoingGroupFile& send) const
{
    const uint32_t groupNumber = static_cast<uint32_t>(send.group);
    return !ignoresGroup(groupNumber) && groupChatId(tox.get(), groupNumber) == send.chatId;
}

/**
 * @brief The BEGIN of a file that goes in chunks, which opens the file for them. False when the
 * file cannot be read as it was chosen, or the group refuses the packet. Called with coreLoopLock
 * held.
 */
bool Core::sendGroupFileBegin(OutgoingGroupFile& send, const QByteArray& fileId)
{
    if (!sendsGroupFileTo(send)) {
        return false;
    }
    // Not "file": that is a member of Core, and the Windows build (-Wshadow -Werror) stops on it.
    std::shared_ptr<QFile> source = std::make_shared<QFile>(send.localPath);
    if (!source->open(QIODevice::ReadOnly) || source->size() != send.size) {
        qWarning() << "sendGroupFileBegin: cannot read" << send.localPath << "as it was chosen";
        return false;
    }

    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): of v2 for a file over
    // 200 MiB, naming its hash and that of its notice.
    const QByteArray beginPkt = groupFileBeginOf(send, fileId);
    if (beginPkt.isEmpty()) {
        qWarning() << "sendGroupFileBegin: a file of v2 without its hashes";
        return false;
    }
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(send.group), true,
                                 reinterpret_cast<const uint8_t*>(beginPkt.constData()),
                                 static_cast<size_t>(beginPkt.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK) {
        qWarning() << "sendGroupFileBegin: the group refused the BEGIN, error"
                   << static_cast<int>(error);
        return false;
    }
    // The notice for old members, an ordinary text of the group right after the first BEGIN, on
    // the same connections, so a member gets the BEGIN first; as Android sends it, with nothing
    // around it (LargeFileOffer.sendNotice), and not kept in our conversation.
    if (send.noticeDue) {
        send.noticeDue = false;
        const QByteArray words = send.noticeText.toUtf8();
        Tox_Err_Group_Send_Message noticeError;
        uint32_t noticeId = 0;
        tox_group_send_message(tox.get(), static_cast<uint32_t>(send.group),
                               TOX_MESSAGE_TYPE_NORMAL,
                               reinterpret_cast<const uint8_t*>(words.constData()),
                               static_cast<size_t>(words.size()), &noticeId, &noticeError);
        if (noticeError == TOX_ERR_GROUP_SEND_MESSAGE_OK) {
            emit groupFileNoticeSent(send.group, getGroupSelfPublicKey(send.group), fileId,
                                     send.noticeHash, send.noticeText);
        } else {
            qWarning() << "sendGroupFileBegin: the notice did not go, error"
                       << static_cast<int>(noticeError);
        }
    }
    // KHANDAQ (28.11.2026): the reply it goes as, after each BEGIN: a file that starts again
    // starts for members that may not have had the first one.
    sendGroupFileReply(static_cast<uint32_t>(send.group), fileId, send.replyHeader);
    send.file = source;
    // KHANDAQ (inbox #44): the members draw its entry now; its caption goes right after it.
    emit groupFileOffered(send.group, fileId);
    return true;
}

/**
 * @brief One chunk of a file whose BEGIN went. False when the file cannot be read any more, or
 * the group is gone or refuses the packet. Called with coreLoopLock held.
 */
bool Core::sendGroupFileChunk(OutgoingGroupFile& send, const QByteArray& fileId, int chunk)
{
    if (!send.file || !sendsGroupFileTo(send)) {
        return false;
    }
    const QByteArray chunkPkt = ngcChunkPacket(*send.file, fileId, send.size, chunk, send.version);
    if (chunkPkt.isEmpty()) {
        qWarning() << "sendGroupFileChunk: cannot read chunk" << chunk << "of" << send.localPath;
        return false;
    }

    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), static_cast<uint32_t>(send.group), true,
                                 reinterpret_cast<const uint8_t*>(chunkPkt.constData()),
                                 static_cast<size_t>(chunkPkt.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK) {
        qWarning() << "sendGroupFileChunk: the group refused chunk" << chunk << ", error"
                   << static_cast<int>(error);
        return false;
    }
    return true;
}

/**
 * @brief 0.2.56: the packets of the files we send into groups that their pace lets go now, in
 * the order of Air::GroupFileQueue. Called by process(), with coreLoopLock held, right after the
 * tox_iterate that read the acknowledgements of the packets before.
 */
void Core::sendGroupFileChunks()
{
    const qint64 nowMs = monotonicMs();
    // 0.2.57: the groups whose packets go to a member over a relay, at the pace of the relays too.
    QSet<int> relayed;
    for (const int group : groupFileQueue.groups()) {
        groupFileQueue.setMembers(group, groupFileMembers(group), nowMs);
        if (groupFileRelayed(group)) {
            relayed.insert(group);
        }
    }
    // Members came that the files going no longer fit the pace with: those that began last start
    // again from their BEGIN, and their entries with them.
    for (const QByteArray& fileId : groupFileQueue.fitGoingFiles()) {
        emit groupFileSendWaiting(fileId, false);
    }
    for (const QByteArray& fileId : groupFileQueue.waitedTooLong(nowMs)) {
        failGroupFileSend(fileId, "wait for a member");
    }
    tellGroupFilesWaiting();
    // 0.2.57: the files kept for requests go after a while.
    for (auto it = sentGroupFiles.begin(); it != sentGroupFiles.end();) {
        if (nowMs - it.value().doneMs >= sentGroupFileKeepMs) {
            groupFileResendBudget.forget(it.key());
            it = sentGroupFiles.erase(it);
        } else {
            ++it;
        }
    }
    // The chunks members asked for again and the packets of the queue take turns at the pace:
    // neither holds the other back for long. One to a member over a relay waits for the pace of
    // the relays too, and the other waits with it.
    Air::GroupFileQueue::Packet packet;
    while (groupFilePace.ready(nowMs)) {
        const bool queued = groupFileQueue.next(&packet, nowMs);
        const int resend = nextGroupFileResend(nowMs);
        const bool resendTurn = resend >= 0 && (!queued || !groupFileResendWent);
        if (!resendTurn && !queued) {
            break;
        }
        const bool overRelay =
            resendTurn ? groupFileResendRelayed(resend) : relayed.contains(packet.group);
        if (overRelay && !groupFileRelayPace.ready(nowMs)) {
            break;
        }
        if (resendTurn) {
            groupFileResendWent = true;
            sendGroupFileResend(resend, nowMs, overRelay);
            continue;
        }
        groupFileResendWent = false;
        sendQueuedGroupFilePacket(packet, nowMs, overRelay);
    }
}

/**
 * @brief Sends the packet of the queue whose turn it is, and tells what came of its file. False
 * when it did not go. relayed: it goes to a member over a relay (groupFileRelayed). Called with
 * coreLoopLock held.
 */
bool Core::sendQueuedGroupFilePacket(const Air::GroupFileQueue::Packet& packet, qint64 nowMs,
                                     bool relayed)
{
    const auto it = outgoingGroupFiles.find(packet.fileId);
    if (it == outgoingGroupFiles.end()) {
        groupFileQueue.remove(packet.fileId);
        return false;
    }
    OutgoingGroupFile& send = it.value();
    const bool begin = packet.chunk < 0;
    // KHANDAQ (29.11.2026): a file of one packet goes whole in the turn of its BEGIN.
    const bool onePacket = !send.data.isEmpty();
    bool went = false;
    if (onePacket) {
        went = sendsGroupFileTo(send)
               && sendGroupFilePacket(static_cast<uint32_t>(send.group), packet.fileId, send);
    } else {
        went = begin ? sendGroupFileBegin(send, packet.fileId)
                     : sendGroupFileChunk(send, packet.fileId, packet.chunk);
    }
    if (!went) {
        failGroupFileSend(packet.fileId, onePacket ? "packet" : begin ? "BEGIN" : "chunk");
        return false;
    }
    groupFilePace.spend(groupFileQueue.cost(packet));
    if (relayed) {
        groupFileRelayPace.spend(groupFileQueue.bytes(packet));
    }

    if (groupFileQueue.sent(packet, nowMs)) {
        const OutgoingGroupFile done = send;
        outgoingGroupFiles.erase(it);
        // KHANDAQ (X-5): kept for the members that ask for it again, a file of one packet too
        // (restoreSentGroupFile).
        keepSentGroupFile(packet.fileId, done, nowMs);
        emit groupFileSent(done.group, done.fileName, done.localPath, done.size, packet.fileId,
                           done.replyHeader, done.sentMs);
    } else if (nowMs - send.toldMs >= groupFileProgressMs) {
        send.toldMs = nowMs;
        emit groupFileSendProgress(packet.fileId, groupFileQueue.bytesSent(packet.fileId));
    }
    return true;
}

/**
 * @brief 0.2.57: a file whose chunks all went is kept a while, closed, for the members that ask
 * for chunks they missed; the oldest goes when too many are. KHANDAQ (X-5): a file of one packet
 * too, read from its path again (its bytes are not kept): a member who left its packet to a tap,
 * as in Khandaq Community, asks for it, and it goes to them as a BEGIN and one chunk, as the phones
 * fetch a file. One without a path has nothing to give. Called with coreLoopLock held.
 */
void Core::keepSentGroupFile(const QByteArray& fileId, const OutgoingGroupFile& send,
                             qint64 nowMs)
{
    if (!send.data.isEmpty() && send.localPath.isEmpty()) {
        return;
    }
    OutgoingGroupFile kept = send;
    kept.file.reset();
    kept.data.clear();
    kept.doneMs = nowMs;
    while (sentGroupFiles.size() >= sentGroupFilesKept) {
        auto oldest = sentGroupFiles.begin();
        for (auto it = sentGroupFiles.begin(); it != sentGroupFiles.end(); ++it) {
            if (it.value().doneMs < oldest.value().doneMs) {
                oldest = it;
            }
        }
        groupFileResendBudget.forget(oldest.key());
        sentGroupFiles.erase(oldest);
    }
    sentGroupFiles.insert(fileId, kept);
}

/**
 * @brief 0.2.57: a member asks for chunks of a file of ours again (pkt 0x14, Air::FileRequest).
 * Only for a file of ours in the group it went to; only the chunks that went already, as the
 * others come in their turn; and as often as its budget lets, the whole file to one member at a
 * time (Air::ResendBudget::answer). The chunks go to that member alone, its BEGIN first, at the
 * pace of the others (sendGroupFileResend). Called with coreLoopLock held.
 */
void Core::answerGroupFileRequest(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                  size_t length)
{
    if (length < NGC_FILE_REQUEST_HEADER_SIZE) {
        return;
    }
    const QByteArray fileId(reinterpret_cast<const char*>(data + 8), 32);
    // KHANDAQ (inbox #106): a file the person cancelled is given to nobody.
    if (cancelledGroupFileSends.contains(fileId)) {
        return;
    }
    auto found = outgoingGroupFiles.constFind(fileId);
    const bool going = found != outgoingGroupFiles.constEnd();
    if (!going) {
        found = sentGroupFiles.constFind(fileId);
        if (found == sentGroupFiles.constEnd()) {
            // 0.2.60: not a file of ours, whose sender answers, or one of ours we no longer hold
            // (a restart, or kept too long): the history says, and the request waits for it.
            const QByteArray packet(reinterpret_cast<const char*>(data), static_cast<int>(length));
            if (sentGroupFileLookups.request(fileId, peerId, packet, monotonicMs())
                == Air::SentFileLookups::Step::Ask) {
                emit sentGroupFileWanted(static_cast<int>(groupId), groupChatId(tox.get(), groupId),
                                         fileId);
            }
            return;
        }
    }
    const OutgoingGroupFile& known = found.value();
    // KHANDAQ (29.11.2026): a file of one packet that waits for a member has no chunks to give.
    if (known.group != static_cast<int>(groupId) || !sendsGroupFileTo(known)
        || !known.data.isEmpty()) {
        return;
    }
    // KHANDAQ (task 14, desktop part 2): a REQUEST of the version of the file only; one of the
    // history whose hash is still read waits for it (groupFileHashed).
    if (!Air::LargeFiles::requestServes(data[6], known.size)) {
        return;
    }
    if (known.version == Air::LargeFiles::versionV2 && known.fileSha256.isEmpty()) {
        if (!going) {
            Air::SentFileLookups::Request waiting;
            waiting.peer = peerId;
            waiting.packet = QByteArray(reinterpret_cast<const char*>(data),
                                        static_cast<int>(length));
            groupFileHashRequests[fileId].append(waiting);
        }
        return;
    }
    const ToxPk member = getGroupPeerPk(static_cast<int>(groupId), static_cast<int>(peerId));
    if (member.isEmpty() || member == getGroupSelfPublicKey(static_cast<int>(groupId))) {
        return;
    }
    const int totalChunks = Air::GroupFileQueue::chunkCount(known.size);
    const Air::FileRequest::Wanted wanted = Air::FileRequest::parse(data, length, totalChunks);
    if (wanted.kind == Air::FileRequest::Wanted::Kind::Invalid) {
        return;
    }
    const int went = going ? groupFileQueue.chunksSent(fileId) : totalChunks;
    // What goes to that member of the file now, and whether the file goes whole to another one.
    GroupFileResend* pending = nullptr;
    bool wholeElsewhere = false;
    for (GroupFileResend& resend : groupFileResends) {
        if (resend.fileId != fileId) {
            continue;
        }
        if (resend.member == member) {
            pending = &resend;
        } else if (resend.plan.whole) {
            wholeElsewhere = true;
        }
    }
    if (pending == nullptr && groupFileResends.size() >= groupFileResendsKept) {
        qDebug() << "answerGroupFileRequest: too many resends wait; this request is dropped";
        return;
    }
    Air::Resend plan = pending != nullptr ? pending->plan : Air::Resend{};
    const char* const dropped =
        groupFileResendBudget.answer(fileId, member.getByteArray(), wanted, went, totalChunks,
                                     wholeElsewhere, plan, monotonicMs());
    if (dropped != nullptr) {
        qDebug() << "answerGroupFileRequest: a request for" << known.fileName
                 << "is not answered:" << dropped;
        return;
    }
    const bool whole = wanted.kind == Air::FileRequest::Wanted::Kind::Whole;
    qDebug() << "NGC chunked file: a member asked for" << (whole ? "the whole of" : "chunks of")
             << known.fileName << "again;" << plan.chunks.size() << "chunks go to it";
    if (pending != nullptr) {
        pending->plan = plan;
        return;
    }
    GroupFileResend resend;
    resend.fileId = fileId;
    resend.member = member;
    resend.group = known.group;
    resend.chatId = known.chatId;
    resend.fileName = known.fileName;
    resend.localPath = known.localPath;
    resend.size = known.size;
    resend.plan = plan;
    resend.replyHeader = known.replyHeader;
    resend.version = known.version;
    resend.fileSha256 = known.fileSha256;
    resend.noticeHash = known.noticeHash;
    resend.sentMs = known.sentMs;
    groupFileResends.append(resend);
}

void Core::restoreSentGroupFile(int groupnumber, const QByteArray& chatId, const QByteArray& fileId,
                                const QString& fileName, const QString& localPath, qint64 size,
                                const QString& replyHeader, qint64 sentMs)
{
    QMutexLocker ml{&coreLoopLock};
    const QList<Air::SentFileLookups::Request> requests = sentGroupFileLookups.found(fileId);
    OutgoingGroupFile kept;
    kept.group = groupnumber;
    kept.chatId = chatId;
    kept.fileName = fileName;
    kept.localPath = localPath;
    kept.size = size;
    kept.replyHeader = replyHeader;
    kept.sentMs = sentMs;
    // KHANDAQ (X-5): a file of one packet too, which goes again as a BEGIN and one chunk.
    if (size <= 0 || size > Air::LargeFiles::groupSendCap(groupV2SendOn) || chatId.isEmpty()
        || !sendsGroupFileTo(kept) || outgoingGroupFiles.contains(fileId)) {
        return;
    }
    // KHANDAQ (task 14, desktop part 2): one of v2 goes again with its hash, read again off the
    // node's thread, and the hash of its notice as the app words it now (Android
    // LargeFileOffer.fallbackNotice); no notice goes with it.
    kept.version = Air::LargeFiles::versionOf(size);
    if (kept.version == Air::LargeFiles::versionV2 && !sentGroupFiles.contains(fileId)) {
        if (!prepareGroupFileV2(kept, false)) {
            return;
        }
        keepSentGroupFile(fileId, kept, monotonicMs());
        groupFileHashRequests[fileId].append(requests);
        hashGroupFile(fileId, localPath, size);
        return;
    }
    if (!sentGroupFiles.contains(fileId)) {
        keepSentGroupFile(fileId, kept, monotonicMs());
        qDebug() << "NGC chunked file:" << fileName
                 << "is ours, from the history; the members that ask for it get it again";
    }
    for (const Air::SentFileLookups::Request& request : requests) {
        answerGroupFileRequest(static_cast<uint32_t>(groupnumber), request.peer,
                               reinterpret_cast<const uint8_t*>(request.packet.constData()),
                               static_cast<size_t>(request.packet.size()));
    }
}

void Core::sentGroupFileUnknown(const QByteArray& fileId)
{
    QMutexLocker ml{&coreLoopLock};
    sentGroupFileLookups.notFound(fileId, monotonicMs());
}

void Core::dropGroupFileArrival(int groupnumber, const QByteArray& fileId)
{
    QMutexLocker ml{&coreLoopLock};
    if (groupnumber < 0 || fileId.isEmpty()) {
        return;
    }
    const QString key = ngcAssemblyKey(static_cast<uint32_t>(groupnumber), fileId);
    const auto assembly = ngcIncomingAssemblies.constFind(key);
    if (assembly != ngcIncomingAssemblies.constEnd()) {
        QFile::remove(assembly.value().outPath);
        ngcIncomingAssemblies.remove(key);
    }
    ngcFileMsgIdSeen(static_cast<uint32_t>(groupnumber), fileId);
}

void Core::dropGroupFileArrivals(int groupnumber)
{
    QMutexLocker ml{&coreLoopLock};
    // begin() would detach an empty hash, which is the process's (ngcForgetFiles).
    if (groupnumber < 0 || ngcIncomingAssemblies.isEmpty()) {
        return;
    }
    for (auto it = ngcIncomingAssemblies.begin(); it != ngcIncomingAssemblies.end();) {
        if (it.value().groupId == static_cast<uint32_t>(groupnumber)) {
            QFile::remove(it.value().outPath);
            it = ngcIncomingAssemblies.erase(it);
        } else {
            ++it;
        }
    }
}

void Core::setGroupFileRule(Air::AttachmentMode mode, qint64 limitBytes)
{
    QMutexLocker ml{&coreLoopLock};
    groupFileMode = mode;
    groupFileLimitBytes = limitBytes;
}

void Core::setHiddenGroupMembers(const QStringList& keys)
{
    QMutexLocker ml{&coreLoopLock};
    hiddenGroupMembers.clear();
    for (const QString& key : keys) {
        hiddenGroupMembers.insert(key.toUpper());
    }
}

bool Core::hidesGroupMember(const ToxPk& member) const
{
    QMutexLocker ml{&coreLoopLock};
    return hiddenGroupMembers.contains(member.toString());
}

bool Core::groupFileComesByItself(uint32_t groupId, const QString& fileName, qint64 fileSize) const
{
    QMutexLocker ml{&coreLoopLock};
    // KHANDAQ (X-5, docs/LARGE-FILES.md section 2): Khandaq Community's wait for a tap, a voice
    // note too, whatever their size; the tap fetches them, as on Android. They came by themselves
    // and were held until Show.
    const Air::LargeFiles::AutoDownload rule = Air::LargeFiles::computerAutoDownload(
        groupFileMode, groupFileLimitBytes, fileSize, Air::isVoiceNote(fileName),
        Air::Community::isCommunity(getGroupPersistentId(groupId).getByteArray()));
    // KHANDAQ (task 14, section 2): one that would come by itself and finds no room waits too;
    // the tap says what it needs (fetchGroupFile).
    return rule == Air::LargeFiles::AutoDownload::Auto
           && Air::LargeFiles::hasRoom(fileSize, Air::LargeFiles::freeBytesAt(ngcScratchFolder()));
}

bool Core::wholeGroupFileWaitsTap(uint32_t groupId, const QString& fileName, qint64 fileSize,
                                  const QByteArray& fileId) const
{
    QMutexLocker ml{&coreLoopLock};
    if (ngcIncomingAssemblies.contains(ngcAssemblyKey(groupId, fileId))) {
        return false;
    }
    return !groupFileComesByItself(groupId, fileName, fileSize);
}

Core::GroupSendPace Core::groupSendPace(int groupnumber) const
{
    QMutexLocker ml{&coreLoopLock};
    GroupSendPace pace;
    if (groupnumber < 0) {
        return pace;
    }
#ifdef KHANDAQ_SCREENSHOT_HOOK
    if (shotPaceMembers > 0) {
        pace.members = shotPaceMembers;
        pace.relayed = shotPaceRelayed;
        return pace;
    }
#endif
    pace.members = std::max(1, groupFileMembers(groupnumber));
    pace.relayed = groupFileRelayed(groupnumber);
    return pace;
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void Core::setGroupSendPaceForShots(int members, bool relayed)
{
    QMutexLocker ml{&coreLoopLock};
    shotPaceMembers = std::max(0, members);
    shotPaceRelayed = relayed;
}
#endif

Core::GroupFileFetch Core::fetchGroupFile(int groupnumber, const ToxPk& sender,
                                          const QByteArray& fileId, const QString& fileName,
                                          qint64 fileSize)
{
    QMutexLocker ml{&coreLoopLock};
    GroupFileFetch fetch;
    // Its chunks are those of its size, the payload of every client; KHANDAQ (task 14, desktop
    // part 2): a file over 200 MiB is one of v2, up to the cap (version below).
    if (groupnumber < 0 || sender.isEmpty() || fileId.size() != 32 || fileSize <= 0
        || fileSize > Air::LargeFiles::capBytes) {
        return fetch;
    }
    const uint32_t groupId = static_cast<uint32_t>(groupnumber);
    const QString key = ngcAssemblyKey(groupId, fileId);
    if (ngcIncomingAssemblies.contains(key)) {
        ngcUnstopFile(key);
        fetch.started = true;
        return fetch;
    }
    fetch.freeBytes = Air::LargeFiles::freeBytesAt(ngcScratchFolder());
    if (!Air::LargeFiles::hasRoom(fileSize, fetch.freeBytes)) {
        fetch.neededBytes = Air::LargeFiles::freeSpaceNeeded(fileSize);
        qWarning() << "fetchGroupFile: no room for" << fileSize << "bytes;" << fetch.freeBytes
                   << "free";
        return fetch;
    }
    // KHANDAQ (audit A38): as many assemblies at once as a BEGIN may open.
    if (ngcIncomingAssemblies.size() >= 16) {
        qWarning() << "fetchGroupFile: 16 files come already";
        return fetch;
    }
    NgcIncomingAssembly asm_;
    asm_.fileName = fileName;
    asm_.senderPk = sender;
    asm_.totalSize = static_cast<uint64_t>(fileSize);
    asm_.chunkPayload = static_cast<uint32_t>(NGC_CHUNK_PAYLOAD_MAX);
    asm_.totalChunks = static_cast<uint32_t>(Air::LargeFiles::chunks(fileSize));
    asm_.received = QVector<bool>(static_cast<int>(asm_.totalChunks), false);
    asm_.groupId = groupId;
    asm_.msgId = fileId;
    // KHANDAQ (task 14, desktop part 2): a file over 200 MiB is one of v2: asked for, and its
    // chunks taken, in v2; its hash comes with the BEGIN its sender leads it with.
    asm_.version = fileSize > static_cast<qint64>(KHANDAQ_V1_FILE_TRANSFER_BYTES)
                       ? Air::LargeFiles::versionV2
                       : NGC_VERSION;
    if (!ngcOpenScratch(asm_, groupId, fileId)) {
        return fetch;
    }
    asm_.lastActivityMs = QDateTime::currentMSecsSinceEpoch();
    asm_.toldMs = monotonicMs();
    asm_.arrival = Air::FileArrival(asm_.toldMs);
    ngcUnstopFile(key);
    ngcUnseeFile(groupId, fileId);
    ngcIncomingAssemblies.insert(key, asm_);
    fetch.started = true;
    // Its sender now, if it is in the group; otherwise the repair asks once it is
    // (checkGroupFileArrivals), or gives the file up.
    const int64_t senderPeer = ignoresGroup(groupId) ? -1 : ngcSenderPeerNow(tox.get(), asm_);
    qDebug() << "NGC chunked file asked for:" << fileName << fileSize << "bytes, its sender"
             << (senderPeer >= 0 ? "here" : "away");
    if (senderPeer >= 0) {
        askForMissingChunks(groupId, static_cast<uint32_t>(senderPeer), fileId, asm_.received,
                            asm_.version);
    }
    return fetch;
}

void Core::stopGroupFile(int groupnumber, const QByteArray& fileId)
{
    QMutexLocker ml{&coreLoopLock};
    if (groupnumber < 0 || fileId.isEmpty()) {
        return;
    }
    const QString key = ngcAssemblyKey(static_cast<uint32_t>(groupnumber), fileId);
    const auto assembly = ngcIncomingAssemblies.find(key);
    if (assembly != ngcIncomingAssemblies.end()) {
        QFile::remove(assembly.value().outPath);
        ngcIncomingAssemblies.erase(assembly);
    }
    ngcStopFile(key);
    qDebug() << "NGC chunked file stopped here";
}

bool Core::groupFileStopped(int groupnumber, const QByteArray& fileId) const
{
    QMutexLocker ml{&coreLoopLock};
    if (groupnumber < 0 || fileId.isEmpty()) {
        return false;
    }
    return ngcStoppedFiles.contains(ngcAssemblyKey(static_cast<uint32_t>(groupnumber), fileId));
}

/** @brief 0.2.57: the index of the resend whose packet may go at nowMs; -1 when none may. */
int Core::nextGroupFileResend(qint64 nowMs) const
{
    for (int i = 0; i < groupFileResends.size(); ++i) {
        if (groupFileResends.at(i).dueMs <= nowMs) {
            return i;
        }
    }
    return -1;
}

/**
 * @brief 0.2.57: the next packet of a resend, to its member alone: the BEGIN, then the chunks it
 * asked for. A member whose send array toxcore says is full gets it a moment later, as Android
 * waits refusals out; one that left, or a group or a file that changed, ends the resend: a member
 * that comes back asks again. relayed: the member is over a relay (groupFileResendRelayed).
 * Called with coreLoopLock held.
 */
void Core::sendGroupFileResend(int index, qint64 nowMs, bool relayed)
{
    GroupFileResend& resend = groupFileResends[index];
    const auto end = [this, index](const char* why) {
        qDebug() << "NGC chunked file: a resend of" << groupFileResends.at(index).fileName
                 << "ends:" << why;
        groupFileResends.removeAt(index);
    };
    const uint32_t group = static_cast<uint32_t>(resend.group);
    if (ignoresGroup(group) || groupChatId(tox.get(), group) != resend.chatId) {
        end("the group is gone");
        return;
    }
    Tox_Err_Group_Peer_Query peerError;
    const uint32_t peer =
        tox_group_peer_by_public_key(tox.get(), group, resend.member.getData(), &peerError);
    if (peerError != TOX_ERR_GROUP_PEER_QUERY_OK) {
        end("the member left");
        return;
    }
    if (!resend.file) {
        resend.file = std::make_shared<QFile>(resend.localPath);
        if (!resend.file->open(QIODevice::ReadOnly) || resend.file->size() != resend.size) {
            end("the file changed");
            return;
        }
    }
    const QByteArray packet =
        resend.plan.begin
            ? groupFileBeginOf(resend)
            : ngcChunkPacket(*resend.file, resend.fileId, resend.size,
                             resend.plan.chunks.at(resend.plan.next), resend.version);
    if (packet.isEmpty()) {
        end("the file cannot be read");
        return;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), group, peer, true,
                                         reinterpret_cast<const uint8_t*>(packet.constData()),
                                         static_cast<size_t>(packet.size()), &error);
    if (error == TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_FAIL_SEND) {
        if (resend.refusedSinceMs < 0) {
            resend.refusedSinceMs = nowMs;
        } else if (nowMs - resend.refusedSinceMs >= groupFileResendRefusedMs) {
            end("the member takes nothing");
            return;
        }
        resend.dueMs = nowMs + groupFileResendRetryMs;
        return;
    }
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "sendGroupFileResend: toxcore refused the packet, error"
                 << static_cast<int>(error);
        end("refused");
        return;
    }
    groupFilePace.spend(Air::UploadPace::cost(packet.size(), 1));
    if (relayed) {
        groupFileRelayPace.spend(packet.size());
    }
    resend.refusedSinceMs = -1;
    if (resend.plan.begin) {
        // KHANDAQ (28.11.2026): a member that gets the file again from its BEGIN gets its reply
        // too, to them alone as the BEGIN went.
        sendGroupFileReplyTo(group, peer, resend.fileId, resend.replyHeader);
        resend.plan.begin = false;
    } else {
        ++resend.plan.next;
    }
    if (!resend.plan.goes()) {
        end("all of it went");
        return;
    }
    // The other resends take their turn before its next packet.
    groupFileResends.move(index, groupFileResends.size() - 1);
}

namespace {
/** KHANDAQ (28.11.2026): the 0x45 of a file of ours sent as a reply; empty for one sent as none. */
QByteArray groupFileReplyOf(const QByteArray& fileId, const QString& replyHeader)
{
    if (replyHeader.isEmpty()) {
        return QByteArray();
    }
    Air::FileReply reply;
    reply.fileId = fileId;
    reply.time = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    reply.head = replyHeader;
    const QByteArray packet = Air::groupFileReplyPacket(reply);
    if (packet.isEmpty()) {
        qWarning() << "The reply of a group file is no head of a reply alone; it does not go";
    }
    return packet;
}
} // namespace

/**
 * @brief KHANDAQ (28.11.2026): the reply a file of ours goes as (0x45), to the whole group right
 * after its 0x11 or its BEGIN went; nothing for a file sent as no reply. The members read it once
 * they have the entry of the file (SPEC 28.11, item 2). Called with coreLoopLock held.
 */
void Core::sendGroupFileReply(uint32_t groupId, const QByteArray& fileId, const QString& replyHeader)
{
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): its end goes after each BEGIN too,
    // whether it goes as a reply or not.
    const QByteArray end = groupFileEnd ? groupFileEnd(static_cast<int>(groupId), fileId) : QByteArray();
    if (!end.isEmpty()) {
        Tox_Err_Group_Send_Custom_Packet endError;
        tox_group_send_custom_packet(tox.get(), groupId, true, reinterpret_cast<const uint8_t*>(end.constData()),
                                     static_cast<size_t>(end.size()), &endError);
    }
    const QByteArray packet = groupFileReplyOf(fileId, replyHeader);
    if (packet.isEmpty()) {
        return;
    }
    Tox_Err_Group_Send_Custom_Packet error;
    tox_group_send_custom_packet(tox.get(), groupId, true,
                                 reinterpret_cast<const uint8_t*>(packet.constData()),
                                 static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK) {
        qDebug() << "sendGroupFileReply: the group refused the reply of a file, error"
                 << static_cast<int>(error);
    }
}

/**
 * @brief KHANDAQ (28.11.2026): as sendGroupFileReply, to the one member a BEGIN went to alone (a
 * resend that member asked for with 0x14). Called with coreLoopLock held.
 */
void Core::sendGroupFileReplyTo(uint32_t groupId, uint32_t peerId, const QByteArray& fileId,
                                const QString& replyHeader)
{
    // KHANDAQ (task 31): and its end, to that member alone.
    const QByteArray end = groupFileEnd ? groupFileEnd(static_cast<int>(groupId), fileId) : QByteArray();
    if (!end.isEmpty()) {
        Tox_Err_Group_Send_Custom_Private_Packet endError;
        tox_group_send_custom_private_packet(tox.get(), groupId, peerId, true,
                                             reinterpret_cast<const uint8_t*>(end.constData()),
                                             static_cast<size_t>(end.size()), &endError);
    }
    const QByteArray packet = groupFileReplyOf(fileId, replyHeader);
    if (packet.isEmpty()) {
        return;
    }
    Tox_Err_Group_Send_Custom_Private_Packet error;
    tox_group_send_custom_private_packet(tox.get(), groupId, peerId, true,
                                         reinterpret_cast<const uint8_t*>(packet.constData()),
                                         static_cast<size_t>(packet.size()), &error);
    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK) {
        qDebug() << "sendGroupFileReplyTo: the member did not take the reply of a file, error"
                 << static_cast<int>(error);
    }
}

/**
 * @brief Says which files wait for a member of their group to send to (Air::GroupFileQueue::waits)
 * where that changed. Called with coreLoopLock held.
 */
void Core::tellGroupFilesWaiting()
{
    for (auto it = outgoingGroupFiles.begin(); it != outgoingGroupFiles.end(); ++it) {
        const bool waits = groupFileQueue.waits(it.value().group);
        if (it.value().waiting != waits) {
            it.value().waiting = waits;
            emit groupFileSendWaiting(it.key(), waits);
        }
    }
}

/**
 * @brief How many members a packet into the group goes to: toxcore sends it to every peer it
 * confirmed but us, and our own peer counts as one. One when toxcore cannot say, or the group is
 * not connected: the packet itself finds out, and the file stops at once as before. Called with
 * coreLoopLock held.
 * KHANDAQ (UX-1, 03.12.2026): none while our own node is not online, as toxcore says
 * (tox_self_get_connection_status): toxcore counts the members confirmed for up to 58 s after the
 * network goes (GC_CONFIRMED_PEER_TIMEOUT), and took a file for nobody. None either once it is
 * back, until the members it confirms stopped coming (Air::NodeReturn): the files wait, and start
 * again from their BEGIN then.
 */
int Core::groupFileMembers(int groupId) const
{
    auto back = groupFileReturns.find(groupId);
    if (back == groupFileReturns.end()) {
        back = groupFileReturns.insert(groupId, Air::NodeReturn());
        // As it went for every group: a node that came back a while ago has settled.
        back->setOnline(false, selfBackMs);
        back->setOnline(isConnected, selfBackMs);
    }
    if (!back->isOnline()) {
        return 0;
    }
    Tox_Err_Group_Is_Connected connectionError;
    if (tox_group_is_connected(tox.get(), static_cast<uint32_t>(groupId), &connectionError) < 0) {
        return 1;
    }
    Tox_Err_Group_Peer_Query error;
    const uint32_t peers = tox_group_peer_count(tox.get(), static_cast<uint32_t>(groupId), &error);
    if (error != TOX_ERR_GROUP_PEER_QUERY_OK || peers == 0) {
        return 1;
    }
    const qint64 nowMs = monotonicMs();
    back->setMembers(static_cast<int>(peers), nowMs);
    if (!back->settled(nowMs)) {
        return 0;
    }
    return static_cast<int>(peers) - 1;
}

/**
 * @brief 0.2.57: whether toxcore reaches the member of the group only through a TCP relay: it
 * says TCP for any member it has no direct path to. Called with coreLoopLock held.
 */
bool Core::groupPeerRelayed(uint32_t groupId, uint32_t peerId) const
{
    Tox_Err_Group_Peer_Query error;
    const Tox_Connection connection =
        tox_group_peer_get_connection_status(tox.get(), groupId, peerId, &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK && connection == TOX_CONNECTION_TCP;
}

/**
 * @brief 0.2.57: whether a packet into the group goes to a member over a relay
 * (groupPeerRelayed), and so at the pace of the relays too (Air::UploadPace). Called with
 * coreLoopLock held.
 */
bool Core::groupFileRelayed(int groupId) const
{
    const uint32_t group = static_cast<uint32_t>(groupId);
    Tox_Err_Group_Peer_Query error;
    const uint32_t count = tox_group_peer_count(tox.get(), group, &error);
    if (error != TOX_ERR_GROUP_PEER_QUERY_OK || count == 0) {
        return false;
    }
    QVector<uint32_t> peers(static_cast<int>(count));
    tox_group_get_peerlist(tox.get(), group, peers.data(), &error);
    if (error != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    // toxcore lists this node too, as TCP while it has no UDP of its own.
    Tox_Err_Group_Self_Query selfError;
    const uint32_t self = tox_group_self_get_peer_id(tox.get(), group, &selfError);
    for (const uint32_t peer : peers) {
        if (selfError == TOX_ERR_GROUP_SELF_QUERY_OK && peer == self) {
            continue;
        }
        if (groupPeerRelayed(group, peer)) {
            return true;
        }
    }
    return false;
}

/**
 * @brief 0.2.57: whether the member of a resend is over a relay (groupPeerRelayed); not when it
 * is gone, which ends the resend at its turn. Called with coreLoopLock held.
 */
bool Core::groupFileResendRelayed(int index) const
{
    const GroupFileResend& resend = groupFileResends.at(index);
    const uint32_t group = static_cast<uint32_t>(resend.group);
    Tox_Err_Group_Peer_Query error;
    const uint32_t peer =
        tox_group_peer_by_public_key(tox.get(), group, resend.member.getData(), &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK && groupPeerRelayed(group, peer);
}

/**
 * @brief KHANDAQ (inbox #106): the person cancelled the file (core.h). Called from the window's
 * thread, as sendGroupFileFromPath is.
 */
bool Core::cancelGroupFileSend(const QByteArray& fileId)
{
    QMutexLocker ml{&coreLoopLock};
    if (fileId.isEmpty() || !outgoingGroupFiles.contains(fileId)) {
        return false;
    }
    qDebug() << "A file sent into a group was cancelled; nothing more of it goes";
    groupFileQueue.remove(fileId);
    outgoingGroupFiles.remove(fileId);
    // The chunks members asked for again stop too, and so does what they may still ask for.
    for (int index = groupFileResends.size() - 1; index >= 0; --index) {
        if (groupFileResends.at(index).fileId == fileId) {
            groupFileResends.removeAt(index);
        }
    }
    groupFileResendBudget.forget(fileId);
    cancelledGroupFileSends.insert(fileId);
    return true;
}

/**
 * @brief The file stops before its last chunk, and the conversation says it was not sent.
 * Called with coreLoopLock held.
 */
void Core::failGroupFileSend(const QByteArray& fileId, const char* reason)
{
    qWarning() << "A file sent into a group stopped at its" << reason;
    groupFileQueue.remove(fileId);
    outgoingGroupFiles.remove(fileId);
    emit groupFileSendFailed(fileId);
}

/**
 * @brief Ask all online friends to send us an NGC invite for the given chat id.
 * A friend that is a member of the group replies with a regular group invite,
 * which joins us through the friend connection instantly instead of waiting
 * for the slow DHT announce lookup.
 */
void Core::requestGroupInviteFromFriends(const QByteArray& chatId)
{
    if (chatId.size() != TOX_GROUP_CHAT_ID_SIZE) {
        return;
    }

    const int64_t now = QDateTime::currentMSecsSinceEpoch();
    pendingFriendAssistedJoins[std::string(chatId.constData(), static_cast<size_t>(chatId.size()))] = now;

    uint8_t packet[2 + TOX_GROUP_CHAT_ID_SIZE];
    packet[0] = GROUP_INVITE_REQUEST_PACKET_ID;
    packet[1] = GROUP_INVITE_REQUEST_VERSION;
    memcpy(packet + 2, chatId.constData(), TOX_GROUP_CHAT_ID_SIZE);

    const size_t friendCount = tox_self_get_friend_list_size(tox.get());
    if (friendCount == 0) {
        return;
    }
    std::vector<uint32_t> friendIds(friendCount);
    tox_self_get_friend_list(tox.get(), friendIds.data());

    const uint32_t idHash = chatIdHash32(reinterpret_cast<const uint8_t*>(chatId.constData()));
    int sent = 0;
    for (uint32_t friendId : friendIds) {
        Tox_Err_Friend_Query connErr;
        const Tox_Connection conn = tox_friend_get_connection_status(tox.get(), friendId, &connErr);
        if (connErr != TOX_ERR_FRIEND_QUERY_OK || conn == TOX_CONNECTION_NONE) {
            continue;
        }
        const uint64_t key = friendGroupKey(friendId, idHash);
        const auto it = lastGroupInviteRequestMs.find(key);
        if (it != lastGroupInviteRequestMs.end() && now - it->second < GROUP_INVITE_REQUEST_RESEND_MS) {
            continue;
        }
        lastGroupInviteRequestMs[key] = now;
        Tox_Err_Friend_Custom_Packet sendErr;
        tox_friend_send_lossless_packet(tox.get(), friendId, packet, sizeof(packet), &sendErr);
        if (sendErr == TOX_ERR_FRIEND_CUSTOM_PACKET_OK) {
            ++sent;
        }
    }
    if (sent > 0) {
        qDebug() << "requestGroupInviteFromFriends: asked" << sent << "online friends for an invite";
    }
}

/**
 * @brief When a friend comes online, re-send them any still-pending
 * friend-assisted join requests.
 */
void Core::resendPendingGroupInviteRequests(uint32_t friendId)
{
    std::ignore = friendId;
    const int64_t now = QDateTime::currentMSecsSinceEpoch();
    std::vector<QByteArray> stillPending;
    for (auto it = pendingFriendAssistedJoins.begin(); it != pendingFriendAssistedJoins.end();) {
        if (now - it->second > GROUP_INVITE_REQUEST_TTL_MS) {
            it = pendingFriendAssistedJoins.erase(it);
            continue;
        }
        stillPending.emplace_back(it->first.data(), static_cast<int>(it->first.size()));
        ++it;
    }
    for (const QByteArray& chatId : stillPending) {
        // Skip requests for groups that already have peers.
        Tox_Err_Group_State_Queries stateError;
        const uint32_t groupNum =
            tox_group_by_chat_id(tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &stateError);
        if (stateError == TOX_ERR_GROUP_STATE_QUERIES_OK && groupNum != std::numeric_limits<uint32_t>::max()) {
            Tox_Err_Group_Peer_Query peerError;
            const uint32_t peerCount = tox_group_peer_count(tox.get(), groupNum, &peerError);
            Tox_Err_Group_Is_Connected connError;
            const int32_t conn = tox_group_is_connected(tox.get(), groupNum, &connError);
            if (peerError == TOX_ERR_GROUP_PEER_QUERY_OK && connError == TOX_ERR_GROUP_IS_CONNECTED_OK
                && conn == 1 && peerCount > 1) {
                pendingFriendAssistedJoins.erase(
                    std::string(chatId.constData(), static_cast<size_t>(chatId.size())));
                continue;
            }
        }
        requestGroupInviteFromFriends(chatId);
    }
}

/**
 * @brief A friend asks us to invite them into a group (custom packet 184).
 */
void Core::handleGroupInviteRequestPacket(uint32_t friendId, const uint8_t* data, size_t length)
{
    if (length != 2 + TOX_GROUP_CHAT_ID_SIZE || data[1] != GROUP_INVITE_REQUEST_VERSION) {
        return;
    }

    const uint8_t* chatId = data + 2;
    Tox_Err_Group_State_Queries stateError;
    const uint32_t groupNum = tox_group_by_chat_id(tox.get(), chatId, &stateError);
    if (stateError != TOX_ERR_GROUP_STATE_QUERIES_OK
        || groupNum == std::numeric_limits<uint32_t>::max() || ignoresGroup(groupNum)) {
        return; // we are not in that group, or leave it (QA live F11) — silently ignore
    }

    // KHANDAQ (audit 2026-08-20): only auto-invite into groups whose chat id is enough to join
    // anyway.
    //
    // The request carries nothing but a chat id, and a chat id is not a secret: every member has
    // it, and a member who was removed keeps it. For a PUBLIC group that costs nothing — the id is
    // exactly the joining credential, so anyone holding it can walk in through the DHT without
    // asking us. For a PRIVATE group it is the whole access control: the id alone does not admit
    // you, an invite from a member does. Auto-answering that request turned any contact who had
    // ever learned the id — an ex-member, or someone they passed it to — into a self-service
    // readmission, without a moderator, a prompt, or a line in the log the user would see.
    //
    // So: public groups keep the friend-assisted join that this packet exists for, and private
    // groups are silently ignored. Rate limiting stays below, but note that a rate limit was never
    // the missing control here; it bounded how OFTEN, not whether.
    Tox_Err_Group_State_Queries privacyError;
    const auto privacy = tox_group_get_privacy_state(tox.get(), groupNum, &privacyError);
    if (!PARSE_ERR(privacyError)) {
        return;
    }
    if (privacy != TOX_GROUP_PRIVACY_STATE_PUBLIC) {
        qDebug() << "handleGroupInviteRequestPacket: refusing to auto-invite friend" << friendId
                 << "into private group" << groupNum;
        return;
    }

    const int64_t now = QDateTime::currentMSecsSinceEpoch();
    const uint64_t key = friendGroupKey(friendId, groupNum);
    const auto it = lastGroupInviteReplyMs.find(key);
    if (it != lastGroupInviteReplyMs.end() && now - it->second < GROUP_INVITE_REPLY_MIN_INTERVAL_MS) {
        return;
    }
    lastGroupInviteReplyMs[key] = now;

    qDebug() << "handleGroupInviteRequestPacket: friend" << friendId
             << "asked for an invite to group" << groupNum << "- sending invite";
    Tox_Err_Group_Invite_Friend inviteError;
    tox_group_invite_friend(tox.get(), groupNum, friendId, &inviteError);
    PARSE_ERR(inviteError);
}

/**
 * @brief Auto-accept an incoming NGC invite that we requested ourselves
 * (friend-assisted join). Returns true if the invite was consumed.
 */
bool Core::autoAcceptRequestedGroupInvite(const GroupInvite& inviteInfo)
{
    const QByteArray& invite = inviteInfo.getInvite();
    if (invite.size() < TOX_GROUP_CHAT_ID_SIZE) {
        return false;
    }
    const std::string chatIdKey(invite.constData(), TOX_GROUP_CHAT_ID_SIZE);
    const auto pending = pendingFriendAssistedJoins.find(chatIdKey);
    if (pending == pendingFriendAssistedJoins.end()) {
        return false;
    }
    const int64_t now = QDateTime::currentMSecsSinceEpoch();
    if (now - pending->second > GROUP_INVITE_REQUEST_TTL_MS) {
        pendingFriendAssistedJoins.erase(pending);
        return false;
    }

    const uint8_t* chatId = reinterpret_cast<const uint8_t*>(invite.constData());
    Tox_Err_Group_State_Queries stateError;
    const uint32_t existingNum = tox_group_by_chat_id(tox.get(), chatId, &stateError);
    if (stateError == TOX_ERR_GROUP_STATE_QUERIES_OK && existingNum != std::numeric_limits<uint32_t>::max()) {
        Tox_Err_Group_Peer_Query peerError;
        const uint32_t peerCount = tox_group_peer_count(tox.get(), existingNum, &peerError);
        Tox_Err_Group_Is_Connected connError;
        const int32_t conn = tox_group_is_connected(tox.get(), existingNum, &connError);
        if (peerError == TOX_ERR_GROUP_PEER_QUERY_OK && connError == TOX_ERR_GROUP_IS_CONNECTED_OK
            && conn == 1 && peerCount > 1) {
            // DHT path already succeeded in the meantime — nothing to do.
            pendingFriendAssistedJoins.erase(chatIdKey);
            return true;
        }
        // A peerless instance from tox_group_join would clash with the invite
        // accept (which creates a fresh instance): joinGroupchat leaves it, unless
        // the inviter is away, and accepts the invite once toxcore let go of it.
        // toxcore reuses the freed slot, so the accept normally gets the same number.
        qDebug() << "autoAcceptRequestedGroupInvite: replacing stuck group instance" << existingNum;
        const uint32_t newGroupNum = joinGroupchat(inviteInfo);
        if (newGroupNum == std::numeric_limits<uint32_t>::max()) {
            qWarning() << "autoAcceptRequestedGroupInvite: invite accept failed";
            return true; // consumed anyway; don't show UI for a requested invite
        }
        if (newGroupNum != existingNum) {
            qWarning() << "autoAcceptRequestedGroupInvite: group number changed" << existingNum
                       << "->" << newGroupNum;
        }
        pendingFriendAssistedJoins.erase(chatIdKey);
        return true;
    }

    const uint32_t newGroupNum = joinGroupchat(inviteInfo);
    if (newGroupNum == std::numeric_limits<uint32_t>::max()) {
        qWarning() << "autoAcceptRequestedGroupInvite: invite accept failed";
        return true; // consumed anyway; don't show UI for a requested invite
    }
    pendingFriendAssistedJoins.erase(chatIdKey);
    qDebug() << "autoAcceptRequestedGroupInvite: joined group" << newGroupNum << "via friend invite";
    return true;
}

int Core::createGroup(const QString& groupName, Tox_Group_Privacy_State privacyState)
{
    QMutexLocker ml{&coreLoopLock};

    ToxString cGroupName(groupName);
    // A new group has no name of our own yet: the profile name.
    const ToxString cSelfName(groupSelfNameFor(QByteArray()));

    Tox_Err_Group_New error;
    const uint32_t groupId = tox_group_new(tox.get(), privacyState, cGroupName.data(), cGroupName.size(),
                                           cSelfName.data(), cSelfName.size(), &error);
    if (!PARSE_ERR(error) || groupId == std::numeric_limits<uint32_t>::max()) {
        return -1;
    }

    // KHANDAQ (inbox #74): the key of ours in the group we founded.
    noteGroupSelfKey(groupId);
    emit saveRequest();
    reconnectGroupIfDisconnected(static_cast<uint32_t>(groupId));
    emit emptyGroupCreated(groupId, getGroupPersistentId(groupId), groupName);
    emit groupCreatedHere(static_cast<int>(groupId));
    return static_cast<int>(groupId);
}

/**
 * @brief Checks if a friend is online. Unknown friends are considered offline.
 */
bool Core::isFriendOnline(uint32_t friendId) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Friend_Query error;
    Tox_Connection connection = tox_friend_get_connection_status(tox.get(), friendId, &error);
    PARSE_ERR(error);
    return connection != TOX_CONNECTION_NONE;
}

/**
 * @brief Checks if we have a friend by public key
 */
bool Core::hasFriendWithPublicKey(const ToxPk& publicKey) const
{
    QMutexLocker ml{&coreLoopLock};

    if (publicKey.isEmpty()) {
        return false;
    }

    Tox_Err_Friend_By_Public_Key error;
    (void)tox_friend_by_public_key(tox.get(), publicKey.getData(), &error);
    return PARSE_ERR(error);
}

/**
 * @brief Get the public key part of the ToxID only
 */
ToxPk Core::getFriendPublicKey(uint32_t friendNumber) const
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t rawid[TOX_PUBLIC_KEY_SIZE];
    Tox_Err_Friend_Get_Public_Key error;
    tox_friend_get_public_key(tox.get(), friendNumber, rawid, &error);
    if (!PARSE_ERR(error)) {
        qWarning() << "getFriendPublicKey: Getting public key failed";
        return ToxPk();
    }

    return ToxPk(rawid);
}

/**
 * @brief Get the username of a friend
 */
QString Core::getFriendUsername(uint32_t friendnumber) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Friend_Query error;
    size_t nameSize = tox_friend_get_name_size(tox.get(), friendnumber, &error);
    if (!PARSE_ERR(error) || !nameSize) {
        return QString();
    }

    std::vector<uint8_t> nameBuf(nameSize);
    tox_friend_get_name(tox.get(), friendnumber, nameBuf.data(), &error);
    if (!PARSE_ERR(error)) {
        return QString();
    }
    return ToxString(nameBuf.data(), nameSize).getQString();
}

uint64_t Core::getMaxMessageSize() const
{
    /*
     * TODO: Remove this hack; the reported max message length we receive from c-toxcore
     * as of 08-02-2019 is inaccurate, causing us to generate too large messages when splitting
     * them up.
     *
     * The inconsistency lies in c-toxcore group.c:2480 using MAX_GROUP_MESSAGE_DATA_LEN to verify
     * message size is within limit, but tox_max_message_length giving a different size limit to us.
     *
     * (uint32_t tox_max_message_length(void); declared in tox.h, unable to see explicit definition)
     */
    return tox_max_message_length() - 50;
}

QString Core::getPeerName(const ToxPk& id) const
{
    QMutexLocker ml{&coreLoopLock};

    Tox_Err_Friend_By_Public_Key keyError;
    uint32_t friendId = tox_friend_by_public_key(tox.get(), id.getData(), &keyError);
    if (!PARSE_ERR(keyError)) {
        qWarning() << "getPeerName: No such peer";
        return {};
    }

    Tox_Err_Friend_Query queryError;
    const size_t nameSize = tox_friend_get_name_size(tox.get(), friendId, &queryError);
    if (!PARSE_ERR(queryError) || !nameSize) {
        return {};
    }

    std::vector<uint8_t> nameBuf(nameSize);
    tox_friend_get_name(tox.get(), friendId, nameBuf.data(), &queryError);
    if (!PARSE_ERR(queryError)) {
        qWarning() << "getPeerName: Can't get name of friend " + QString().setNum(friendId);
        return {};
    }

    return ToxString(nameBuf.data(), nameSize).getQString();
}

/**
 * @brief Sets the NoSpam value to prevent friend request spam
 * @param nospam an arbitrary which becomes part of the Tox ID
 */
void Core::setNospam(uint32_t nospam)
{
    QMutexLocker ml{&coreLoopLock};

    tox_self_set_nospam(tox.get(), nospam);
    emit idSet(getSelfId());
    // The ID others are given from now on has to survive a crash: saved at once, like a new name.
    emit saveRequest();
    // KHANDAQ (29.11.2026): the contacts online now get the new ID; the others get it when they
    // come online (DESIGN-contact-ids.md §1).
    for (const uint32_t friendId : getFriendList()) {
        if (isFriendOnline(friendId)) {
            sendOwnId(friendId);
        }
    }
}

void Core::sendRouteAbility(uint32_t friendId)
{
    QMutexLocker ml{&coreLoopLock};

    if (!sendFriendLosslessPacket(friendId, Air::PushPreview::routeAbilityPacket())) {
        qDebug() << "Packet 190/04 did not go to friend" << friendId << "on this connection";
    }
}

void Core::sendOwnId(uint32_t friendId)
{
    QMutexLocker ml{&coreLoopLock};

    uint8_t address[TOX_ADDRESS_SIZE] = {0x00};
    tox_self_get_address(tox.get(), address);
    const QByteArray packet = Air::contactIdPacket(
        QByteArray(reinterpret_cast<const char*>(address), TOX_ADDRESS_SIZE));
    if (packet.isEmpty() || !sendFriendLosslessPacket(friendId, packet)) {
        qDebug() << "Our ID did not go to friend" << friendId << "on this connection";
    }
}

void Core::handleContactIdPacket(uint32_t friendId, const uint8_t* data, size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk friendPk = getFriendPublicKey(friendId);
    QByteArray address;
    if (friendPk.isEmpty()
        || !Air::readContactIdPacket(QByteArray(reinterpret_cast<const char*>(data),
                                                static_cast<int>(length)),
                                     friendPk.getByteArray(), &address)) {
        qDebug() << "Dropped an ID packet of" << length << "bytes from friend" << friendId;
        return;
    }
    emit friendAddressKnown(friendId, QString::fromLatin1(address.toHex().toUpper()));
}

void Core::handlePushPreviewPacket(uint32_t friendId, const uint8_t* data, size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk friendPk = getFriendPublicKey(friendId);
    if (friendPk.isEmpty() || length < 1) {
        return;
    }
    // Nothing of it is logged, not even in part: it holds the key of the friend's previews.
    emit friendPushPreviewPacketReceived(friendPk, QByteArray(reinterpret_cast<const char*>(data),
                                                              static_cast<int>(length)));
}

void Core::handleWakeAddressPacket(uint32_t friendId, const uint8_t* data, size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk friendPk = getFriendPublicKey(friendId);
    if (friendPk.isEmpty() || length < 1) {
        return;
    }
    // Nothing of it is logged: it names the friend's phone at the relay.
    emit friendWakeAddressReceived(friendPk, QByteArray(reinterpret_cast<const char*>(data) + 1,
                                                        static_cast<int>(length - 1)));
}

uint32_t Core::groupWeAreIn(const QByteArray& chatId) const
{
    QMutexLocker ml{&coreLoopLock};

    if (chatId.size() != TOX_GROUP_CHAT_ID_SIZE) {
        return std::numeric_limits<uint32_t>::max();
    }
    Tox_Err_Group_State_Queries error;
    const uint32_t groupNumber = tox_group_by_chat_id(
        tox.get(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK
        || groupNumber == std::numeric_limits<uint32_t>::max() || ignoresGroup(groupNumber)) {
        return std::numeric_limits<uint32_t>::max();
    }
    // A group has a name once it synced: toxcore makes none without one.
    Tox_Err_Group_State_Queries nameError;
    if (tox_group_get_name_size(tox.get(), groupNumber, &nameError) == 0
        || nameError != TOX_ERR_GROUP_STATE_QUERIES_OK) {
        return std::numeric_limits<uint32_t>::max();
    }
    return groupNumber;
}

void Core::sendGroupKey(uint32_t friendId, uint32_t groupNumber, Air::GroupKeyReason why)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk friendPk = getFriendPublicKey(friendId);
    const QByteArray chatId = groupChatId(tox.get(), groupNumber);
    const ToxPk selfKey = getGroupSelfPublicKey(static_cast<int>(groupNumber));
    if (friendPk.isEmpty() || chatId.isEmpty() || selfKey.isEmpty()) {
        return;
    }
    // Once per contact and group in a minute; one toxcore refused is not tried again: the next
    // invitation asks again.
    const qint64 now = monotonicMs();
    if (groupKeysSent.within(friendPk.getByteArray(), chatId, now)) {
        return;
    }
    const QByteArray packet = Air::groupKeyPacket(why, chatId, selfKey.getByteArray());
    if (packet.isEmpty() || !sendFriendLosslessPacket(friendId, packet)) {
        qDebug() << "Our key in group" << groupNumber << "did not go to friend" << friendId;
        return;
    }
    groupKeysSent.note(friendPk.getByteArray(), chatId, now);
}

void Core::answerMemberQuestion(uint32_t friendId, const ToxPk& friendPk, const QByteArray& subject)
{
    // At most 30 answers to one friend in a minute: past that a question is dropped.
    if (!memberProofAnswers.admit(friendPk.toString(), monotonicMs())) {
        qDebug() << "Dropped a question about a member from friend" << friendId << ": too many";
        return;
    }
    // Only about ourselves: the groups toxcore holds, our key in each now and those we had there.
    QVector<Air::MemberProof::HeldGroup> held;
    for (const uint32_t groupNumber : heldGroupNumbers()) {
        Air::MemberProof::HeldGroup group;
        group.chatId = groupChatId(tox.get(), groupNumber);
        const QByteArray current = getGroupSelfPublicKey(static_cast<int>(groupNumber)).getByteArray();
        if (group.chatId.isEmpty() || current.isEmpty()) {
            continue;
        }
        group.ownKeys.append(current);
        group.ownKeys.append(ownGroupKeys.previous(group.chatId, current));
        held.append(group);
    }
    const bool yes = Air::MemberProof::answersYes(subject, held);
    const QByteArray answer = Air::MemberProof::packet(
        yes ? Air::MemberProof::Why::Yes : Air::MemberProof::Why::No, subject);
    // One toxcore refuses is not tried again: the friend asks at their next connection.
    if (answer.isEmpty() || !sendFriendLosslessPacket(friendId, answer)) {
        qDebug() << "The answer about a member did not go to friend" << friendId;
    }
}

bool Core::askMemberKey(const ToxPk& friendPk, const QByteArray& chatId, const QByteArray& memberKey)
{
    QMutexLocker ml{&coreLoopLock};

    if (friendPk.isEmpty()) {
        return false;
    }
    Tox_Err_Friend_By_Public_Key keyError;
    const uint32_t friendId = tox_friend_by_public_key(tox.get(), friendPk.getData(), &keyError);
    if (keyError != TOX_ERR_FRIEND_BY_PUBLIC_KEY_OK) {
        return false;
    }
    const QByteArray question = Air::MemberProof::packet(
        Air::MemberProof::Why::Question, Air::MemberProof::subject(chatId, memberKey));
    return !question.isEmpty() && sendFriendLosslessPacket(friendId, question);
}

void Core::handleGroupKeyPacket(uint32_t friendId, const uint8_t* data, size_t length)
{
    QMutexLocker ml{&coreLoopLock};

    const ToxPk friendPk = getFriendPublicKey(friendId);
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 2): why 03, 04 and 05 are the
    // question about a member and its answers, of 37 bytes; 01 and 02 read on below.
    Air::MemberProof::Why why = Air::MemberProof::Why::Question;
    QByteArray subject;
    if (!friendPk.isEmpty()
        && Air::MemberProof::read(QByteArray(reinterpret_cast<const char*>(data),
                                             static_cast<int>(length)),
                                  &why, &subject)) {
        if (why == Air::MemberProof::Why::Question) {
            answerMemberQuestion(friendId, friendPk, subject);
        } else {
            emit memberKeyAnswered(friendPk, subject, why == Air::MemberProof::Why::Yes);
        }
        return;
    }
    const auto selfKeyIn = [this](const QByteArray& chatId) {
        const uint32_t groupNumber = groupWeAreIn(chatId);
        return groupNumber == std::numeric_limits<uint32_t>::max()
                   ? QByteArray()
                   : getGroupSelfPublicKey(static_cast<int>(groupNumber)).getByteArray();
    };
    Air::GroupKeyTold told;
    if (friendPk.isEmpty()
        || !Air::readGroupKeyPacket(QByteArray(reinterpret_cast<const char*>(data),
                                               static_cast<int>(length)),
                                    selfKeyIn, &told)) {
        qDebug() << "Dropped a group key packet of" << length << "bytes from friend" << friendId;
        return;
    }
    const bool alreadyInNotice =
        told.why == Air::GroupKeyReason::AlreadyMember
        && invitesSent.within(friendPk.getByteArray(), told.chatId, monotonicMs());
    emit contactGroupKeyKnown(QString::fromLatin1(told.chatId.toHex().toUpper()),
                              friendPk.toString(),
                              QString::fromLatin1(told.memberKey.toHex().toUpper()),
                              alreadyInNotice);
}
