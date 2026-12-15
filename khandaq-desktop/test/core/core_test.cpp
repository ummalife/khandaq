/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "mock/mockbootstraplistgenerator.h"
#include "src/core/core.h"
#include "src/core/toxoptions.h"
#include "src/core/icoresettings.h"
#include "src/net/bootstrapnodeupdater.h"
#include "src/model/ibootstraplistgenerator.h"
#include "src/persistence/settings.h"
#include "mock/mockcoresettings.h"
#include "src/core/khandaqlimits.h"
#include "src/core/corefile.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/groupinvite.h"

#include <QDateTime>
#include <QTemporaryDir>
#include <QtTest/QtTest>
#include <QtGlobal>
#include <limits>
#include <QMutexLocker>
#include <QSignalSpy>

#include <chrono>
#include <iostream>
#include <memory>
#include <random>

Q_DECLARE_METATYPE(QList<DhtServer>)
Q_DECLARE_METATYPE(ToxPk)
Q_DECLARE_METATYPE(uint32_t)
Q_DECLARE_METATYPE(Status::Status)

class TestCore : public QObject
{
Q_OBJECT
public:
    TestCore()
    {
        qRegisterMetaType<ToxPk>("ToxPk");
        qRegisterMetaType<uint32_t>("uint32_t");
        qRegisterMetaType<Status::Status>("Status::Status");
    }

private slots:
    void startup_with_invalid_socks5_proxy();
    void startup_with_invalid_http_proxy();
    void bootstrap();
    void make_friends();
    void a_refused_request_says_why_in_its_words();
    void change_name();
    void change_status_message();
    void change_status();
    void change_nospam();
    void msgv3_receipt_is_not_a_message();
    void msgv3_text_comes_with_its_words_and_id();
    void read_receipt_reaches_the_friend_as_it_went();
    void group_file_waits_for_a_member_in_the_core_loop();
    void group_file_goes_to_a_member_in_the_core_loop();
    void a_file_of_one_packet_waits_for_a_member_and_goes_once_one_comes();
    void a_circle_that_waited_goes_under_its_tag_after_a_start();
    void a_group_being_left_takes_no_text();
    void a_group_goes_by_its_topic_else_by_its_name();
    void a_member_tells_who_invited_them_their_key_in_the_group();
    void a_contact_answers_about_their_own_key_in_a_group_only();
    void a_key_of_previews_comes_from_a_friend_only_never_through_a_group();
    void a_member_confirms_our_text_under_its_key_in_the_group();
    void a_private_message_of_1371_bytes_reaches_the_member_whole();
    void an_invite_from_a_friend_online_replaces_a_group_joined_by_its_id();
    void a_wrong_group_password_is_refused_once_and_the_right_one_lets_us_in();
    void a_full_group_is_not_asked_again_at_once();
    void an_invitation_refused_for_its_password_takes_one_entered_after();
    void a_password_typed_on_an_invitation_lets_us_in();
    void a_file_goes_on_from_where_it_stopped_once_the_friend_is_back();
    void an_offer_of_a_file_partly_here_goes_on_from_what_is_here();
    void an_offer_of_a_file_all_here_ends_quietly();
    void a_removed_friend_leaves_no_file_to_whoever_gets_their_number();
    void an_offer_that_cannot_go_on_where_asked_leaves_its_part_as_it_was();
    void a_file_the_person_refused_comes_again_only_by_their_tap();
    void a_file_goes_on_only_in_the_part_it_left();
    void a_file_that_cannot_be_read_is_offered_to_nobody();
    void a_file_that_changed_or_went_is_not_offered_again();
    void a_file_that_cannot_be_read_any_more_is_cancelled_for_its_receiver();
    void a_file_cancelled_here_leaves_nothing_in_its_folder();
    void a_file_of_ours_cancelled_while_it_waits_is_not_sent();
    void an_answer_for_another_offer_leaves_the_offer_under_its_number_as_it_is();

private:
    /**
     * Alice makes a group, and Bob joins it by her invite: both count the two of them then.
     * taken, when given, gets the invite Bob took.
     */
    void makeGroupWithBob(const QString& name, int& aliceGroup, uint32_t& bobGroup,
                          GroupInvite* taken = nullptr);
    /** Bob joins a group of Alice's by her invite: both count the two of them then. */
    void inviteBob(int aliceGroup, uint32_t& bobGroup, GroupInvite* taken = nullptr);

    /* Test Variables */
    Core::ToxCoreErrors* err = nullptr;
    MockSettings settings;
    ToxCorePtr alice;
    ToxCorePtr bob;
    MockBootstrapListGenerator alicesNodes{};
    MockBootstrapListGenerator bobsNodes{};
};

namespace {
const int bootstrap_timeout = 15000;
const int connected_message_wait = 5000;
/**
 * The ceiling of a wait for a group's invitation and peers as a member joins. They come within seconds on a quiet
 * computer and past 15 s on a loaded one (the Mac of the agents at a load of 150 to 350, 15.12.2026). Each such wait
 * is by its condition (QTRY_*), so the ceiling costs nothing once the peers are there.
 */
const int group_join_wait = 60000;
/** How long a join may stay unconfirmed before Bob is invited again (inviteBob). */
const int group_join_try = 20000;
/**
 * How long a node that hears nothing more from a friend takes to call them offline
 * (FRIEND_CONNECTION_TIMEOUT of toxcore, 32 s), with room for the link to come back after it.
 */
const int friend_timeout = 50000;
/** What a file sends in a packet at most (MAX_FILE_DATA_SIZE of toxcore). */
const qint64 fileChunkMax = 1371;

/**
 * Whether the node's link to its friend goes direct over UDP, the friend's address known to its toxcore: what a
 * group's join of that friend needs in this test's network, which has no TCP relay to fall back on.
 */
bool directLink(Core& core, uint32_t friendNumber)
{
    const QMutexLocker locker{&core.getCoreLoopLock()};
    Tox_Err_Friend_Query error;
    if (tox_friend_get_connection_status(core.getTox(), friendNumber, &error) != TOX_CONNECTION_UDP
        || error != TOX_ERR_FRIEND_QUERY_OK) {
        return false;
    }
    uint8_t address[512] = {};
    tox_friend_get_connection_ip(core.getTox(), friendNumber, address);
    return address[0] != 0;
}

/** The clock of the core loop (monotonicMs in core.cpp). */
qint64 steadyMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

/** KHANDAQ (0.2.57): what the core thread of a node says of its files and friends, for the test. */
class NodeLog : public QObject
{
public:
    NodeLog(Core& core)
    {
        CoreFile& files = *core.getCoreFile();
        connect(&files, &CoreFile::fileReceiveRequested, this, keep(&offered),
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileSendStarted, this,
                [this](ToxFile file) {
                    const QMutexLocker locker{&lock};
                    started.append(file);
                    lastStartMs = steadyMs();
                },
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileTransferAccepted, this, keep(&accepted),
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileTransferFinished, this, keep(&finished),
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileTransferCancelled, this, keep(&cancelled),
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileTransferBrokenUnbroken, this,
                [this](ToxFile file, bool) {
                    const QMutexLocker locker{&lock};
                    waiting.append(file);
                },
                Qt::DirectConnection);
        connect(&files, &CoreFile::fileTransferInfo, this,
                [this](ToxFile file) {
                    const QMutexLocker locker{&lock};
                    bytes = file.progress.getBytesSent();
                    if (file.continued && firstContinued == 0) {
                        firstContinued = bytes;
                    }
                },
                Qt::DirectConnection);
        connect(&core, &Core::friendLinkChanged, this,
                [this](uint32_t friendId, int link) {
                    const QMutexLocker locker{&lock};
                    if (link != TOX_CONNECTION_NONE
                        && links.value(friendId, TOX_CONNECTION_NONE) == TOX_CONNECTION_NONE) {
                        backMs[friendId] = steadyMs();
                    }
                    links[friendId] = link;
                },
                Qt::DirectConnection);
    }

    QList<ToxFile> of(const QList<ToxFile>& list)
    {
        const QMutexLocker locker{&lock};
        return list;
    }
    qint64 lastBytes()
    {
        const QMutexLocker locker{&lock};
        return static_cast<qint64>(bytes);
    }
    /** The bytes of the first transfer info of a file that went on: where it went on from. */
    qint64 firstContinuedBytes()
    {
        const QMutexLocker locker{&lock};
        return static_cast<qint64>(firstContinued);
    }
    bool online(uint32_t friendId)
    {
        const QMutexLocker locker{&lock};
        return links.value(friendId, TOX_CONNECTION_NONE) != TOX_CONNECTION_NONE;
    }
    /** From the moment the link to friendId last came back to the last file this node sent. */
    qint64 msFromBackToLastStart(uint32_t friendId)
    {
        const QMutexLocker locker{&lock};
        return lastStartMs - backMs.value(friendId, lastStartMs);
    }

    QList<ToxFile> offered;
    QList<ToxFile> started;
    QList<ToxFile> accepted;
    QList<ToxFile> finished;
    QList<ToxFile> cancelled;
    QList<ToxFile> waiting;

private:
    std::function<void(ToxFile)> keep(QList<ToxFile>* list)
    {
        return [this, list](ToxFile file) {
            const QMutexLocker locker{&lock};
            list->append(file);
        };
    }

    QMutex lock;
    uint64_t bytes = 0;
    uint64_t firstContinued = 0;
    QHash<uint32_t, int> links;
    QHash<uint32_t, qint64> backMs;
    qint64 lastStartMs = 0;
};

/** A file of size bytes that no shift of itself matches, so a part from a wrong place shows. */
QByteArray fileBytes(int size, unsigned seed)
{
    std::mt19937 random(seed);
    QByteArray bytes(size, Qt::Uninitialized);
    for (int i = 0; i < size; ++i) {
        bytes[i] = static_cast<char>(random() & 0xff);
    }
    return bytes;
}

bool writeFile(const QString& path, const QByteArray& bytes)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size();
}

QByteArray readFile(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

/** Whether toxcore of the node has a link to the friend now. */
bool linkedTo(Core& core, uint32_t friendId)
{
    const QMutexLocker locker{&core.getCoreLoopLock()};
    return tox_friend_get_connection_status(core.getTox(), friendId, nullptr)
           != TOX_CONNECTION_NONE;
}

/** KHANDAQ (inbox #13, 27.11): a title a node gave a group (groupTitleChanged), and by whom. */
struct TitleChange
{
    int group;
    QString author;
    QString title;
};

void bootstrapToxes(Core& alice, MockBootstrapListGenerator& alicesNodes,
    Core& bob, MockBootstrapListGenerator& bobsNodes)
{
    alicesNodes.setBootstrapNodes(MockBootstrapListGenerator::makeListFromSelf(bob));
    bobsNodes.setBootstrapNodes(MockBootstrapListGenerator::makeListFromSelf(alice));

    QSignalSpy spyAlice(&alice, &Core::connected);
    QSignalSpy spyBob(&bob, &Core::connected);

    alice.start();
    bob.start();

    QTRY_VERIFY_WITH_TIMEOUT(spyAlice.count() == 1 &&
        spyBob.count() == 1, bootstrap_timeout);
}
} // namespace

void TestCore::startup_with_invalid_socks5_proxy()
{
    settings.setProxyAddr("Test");
    settings.setProxyPort(9985);
    settings.setProxyType(MockSettings::ProxyType::ptSOCKS5);

    alice = Core::makeToxCore({}, settings, alicesNodes, err);

    QVERIFY(!alice);
}

void TestCore::startup_with_invalid_http_proxy()
{
    settings.setProxyAddr("Test");
    settings.setProxyPort(9985);
    settings.setProxyType(MockSettings::ProxyType::ptHTTP);

    alice = Core::makeToxCore({}, settings, alicesNodes, err);

    QVERIFY(!alice);
}

void TestCore::bootstrap()
{
    // No proxy
    settings.setProxyAddr("");
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);

    alice = Core::makeToxCore({}, settings, alicesNodes, err);
    bob = Core::makeToxCore({}, settings, bobsNodes, err);
    QVERIFY(!!alice);
    QVERIFY(!!bob);

    bootstrapToxes(*alice, alicesNodes, *bob, bobsNodes);
}

void TestCore::make_friends()
{
    // Make a friend request from alice to bob. The core accepts nothing by itself: the request and
    // its message reach the interface, which shows them until they are answered.
    const QLatin1String friendMsg{"Test Invite Message"};

    QSignalSpy spyBobFriendMsg(bob.get(), &Core::friendRequestReceived);
    QSignalSpy spyBobFriendAdded(bob.get(), &Core::friendAdded);
    QSignalSpy spyAliceFriendMsg(alice.get(), &Core::requestSent);
    QSignalSpy spyAliceFriendOnline(alice.get(), &Core::friendStatusChanged);
    QSignalSpy spyBobFriendOnline(bob.get(), &Core::friendStatusChanged);
    // KHANDAQ (29.11.2026): each one's whole ID reaches the other (DESIGN-contact-ids.md §1).
    QSignalSpy aliceAddresses(alice.get(), &Core::friendAddressKnown);
    QSignalSpy bobAddresses(bob.get(), &Core::friendAddressKnown);
    alice->requestFriendship(bob->getSelfId(), friendMsg);
    // The ID the request went to is Bob's.
    QCOMPARE(aliceAddresses.count(), 1);
    QCOMPARE(aliceAddresses[0][1].toString(), bob->getSelfId().toString());

    // Wait for the request to arrive. A request goes through the onion, which may still be
    // building its paths right after bootstrap, so it can take longer than a message.
    QTRY_VERIFY_WITH_TIMEOUT(spyBobFriendMsg.count() == 1 && spyAliceFriendMsg.count() == 1,
                             bootstrap_timeout);

    // Check for expected signal content
    QVERIFY(qvariant_cast<ToxPk>(spyBobFriendMsg[0][0]) == alice->getSelfPublicKey());
    QVERIFY(spyBobFriendMsg[0][1].toString() == friendMsg);
    QVERIFY(spyBobFriendAdded.isEmpty());

    QVERIFY(qvariant_cast<ToxPk>(spyAliceFriendMsg[0][0]) == bob->getSelfPublicKey());
    QVERIFY(spyAliceFriendMsg[0][1].toString() == friendMsg);

    // Let Bob accept the friend request from Alice
    bob->acceptFriendRequest(alice->getSelfPublicKey());
    QCOMPARE(spyBobFriendAdded.count(), 1);
    QVERIFY(qvariant_cast<ToxPk>(spyBobFriendAdded[0][1]) == alice->getSelfPublicKey());

    // Wait until both see each other. They find each other through the onion as the request did,
    // which takes as long on a busy machine.
    QTRY_VERIFY_WITH_TIMEOUT(spyAliceFriendOnline.count() >= 1 && spyBobFriendOnline.count() >= 1,
                             bootstrap_timeout);

    // Check for expected signal content
    QVERIFY(spyAliceFriendOnline[0][0].toInt() == static_cast<int>(Status::Status::Online));
    QVERIFY(spyBobFriendOnline[0][0].toInt() == static_cast<int>(Status::Status::Online));

    // Online, each sends the other their own ID: Bob, who accepted by her key alone, learns
    // Alice's, and Alice hears Bob's from Bob himself.
    QTRY_VERIFY_WITH_TIMEOUT(bobAddresses.count() >= 1 && aliceAddresses.count() >= 2,
                             bootstrap_timeout);
    QCOMPARE(bobAddresses[0][1].toString(), alice->getSelfId().toString());
    QCOMPARE(aliceAddresses[1][1].toString(), bob->getSelfId().toString());
}

/**
 * toxcore refuses a request to a key whose last byte is 0x80 or more as a failed checksum, also
 * when the check of the ID holds (Messenger.c, m_addfriend: public_key_valid). Core says words true
 * of both, and each refusal of toxcore in its own words; one the person can do nothing about says
 * nothing of its own (docs/PARITY.md CNT-13).
 */
void TestCore::a_refused_request_says_why_in_its_words()
{
    const QString notValid = Core::tr("The ID is not valid: it has a typo or was not copied whole.",
                                      "Error while sending a request");
    QCOMPARE(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_BAD_CHECKSUM), notValid);
    QCOMPARE(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_TOO_LONG),
             Core::tr("The message is too long for a request.", "Error while sending a request"));
    QCOMPARE(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_OWN_KEY),
             Core::tr("This is your own ID: you send it to others, you do not add it.",
                      "Error while sending a request"));
    const QString already =
        Core::tr("They are already in your contacts.", "Error while sending a request");
    QCOMPARE(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_ALREADY_SENT), already);
    QCOMPARE(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_SET_NEW_NOSPAM), already);
    QVERIFY(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_NULL).isEmpty());
    QVERIFY(Core::friendAddRefusal(TOX_ERR_FRIEND_ADD_MALLOC).isEmpty());

    // Through toxcore itself: the key of Bob with its last byte set, and the check that holds for
    // it.
    const ToxId bobsId = bob->getSelfId();
    QByteArray bytes(reinterpret_cast<const char*>(bobsId.getBytes()), ToxId::size);
    const int last = ToxPk::size - 1;
    bytes[last] = static_cast<char>(static_cast<uint8_t>(bytes.at(last)) | 0x80);
    bytes[ToxId::size - 2] = 0;
    bytes[ToxId::size - 1] = 0;
    for (int i = 0; i < ToxPk::size + ToxId::nospamSize; ++i) {
        const int at = ToxId::size - 2 + i % 2;
        bytes[at] = static_cast<char>(bytes.at(at) ^ bytes.at(i));
    }
    const ToxId refused(bytes);
    QVERIFY(refused.isValid());
    QVERIFY(!refused.hasUsableKey());
    QSignalSpy failed(alice.get(), &Core::failedToAddFriend);
    alice->requestFriendship(refused, QStringLiteral("Salam"));
    QCOMPARE(failed.count(), 1);
    QCOMPARE(failed[0][1].toString(), notValid);
}

void TestCore::change_name()
{
    // Change the name of Alice to "Alice"
    const QLatin1String aliceName{"Alice"};

    QSignalSpy aliceSaveRequest(alice.get(), &Core::saveRequest);
    QSignalSpy aliceUsernameChanged(alice.get(), &Core::usernameSet);
    QSignalSpy bobUsernameChangeReceived(bob.get(), &Core::friendUsernameChanged);

    alice->setUsername(aliceName);

    QTRY_VERIFY_WITH_TIMEOUT(aliceSaveRequest.count() == 1, bootstrap_timeout);
    QTRY_VERIFY_WITH_TIMEOUT(aliceUsernameChanged.count() == 1 &&
                             aliceUsernameChanged[0][0].toString() == aliceName,
                             bootstrap_timeout);

    QTRY_VERIFY_WITH_TIMEOUT(bobUsernameChangeReceived.count() == 1 &&
                             bobUsernameChangeReceived[0][1].toString() == aliceName,
                             bootstrap_timeout);

    // Setting the username again to the same value shoud NOT trigger any signals
    alice->setUsername(aliceName);

    // Need to sleep here, because we're testing that these don't increase based on
    // Alice re-setting her username, so QTRY_VERIFY_WITH_TIMEOUT would return immediately.
    QTest::qSleep(connected_message_wait);
    QVERIFY(aliceSaveRequest.count() == 1);
    QVERIFY(aliceUsernameChanged.count() == 1);
    QVERIFY(bobUsernameChangeReceived.count() == 1);
}

void TestCore::change_status_message()
{
    // Change the status message of Alice
    const QLatin1String aliceStatusMsg{"Testing a lot"};

    QSignalSpy aliceSaveRequest(alice.get(), &Core::saveRequest);
    QSignalSpy aliceStatusMsgChanged(alice.get(), &Core::statusMessageSet);
    QSignalSpy bobStatusMsgChangeReceived(bob.get(), &Core::friendStatusMessageChanged);

    alice->setStatusMessage(aliceStatusMsg);

    QTRY_VERIFY_WITH_TIMEOUT(aliceSaveRequest.count() == 1, connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(aliceStatusMsgChanged.count() == 1 &&
                             aliceStatusMsgChanged[0][0].toString() == aliceStatusMsg,
                             connected_message_wait);

    QTRY_VERIFY_WITH_TIMEOUT(bobStatusMsgChangeReceived.count() == 1 &&
                             bobStatusMsgChangeReceived[0][1].toString() == aliceStatusMsg,
                             connected_message_wait);

    // Setting the status message again to the same value shoud NOT trigger any signals
    alice->setStatusMessage(aliceStatusMsg);

    // Need to sleep here, because we're testing that these don't increase based on
    // Alice re-setting her status message, so QTRY_VERIFY_WITH_TIMEOUT would return immediately.
    QTest::qSleep(connected_message_wait);
    QVERIFY(aliceSaveRequest.count() == 1);
    QVERIFY(aliceStatusMsgChanged.count() == 1);
    QVERIFY(bobStatusMsgChangeReceived.count() == 1);
}

void TestCore::change_status()
{
    QSignalSpy aliceSaveRequest(alice.get(), &Core::saveRequest);
    QSignalSpy aliceStatusChanged(alice.get(), &Core::statusSet);
    QSignalSpy bobStatusChangeReceived(bob.get(), &Core::friendStatusChanged);

    alice->setStatus(Status::Status::Away);

    QTRY_VERIFY_WITH_TIMEOUT(aliceSaveRequest.count() == 1, connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(aliceStatusChanged.count() == 1 &&
                             qvariant_cast<Status::Status>(aliceStatusChanged[0][0]) == Status::Status::Away,
                             connected_message_wait);

    QTRY_VERIFY_WITH_TIMEOUT(bobStatusChangeReceived.count() == 1 &&
                             qvariant_cast<Status::Status>(bobStatusChangeReceived[0][1]) == Status::Status::Away,
                             connected_message_wait);

    // Setting the status message again to the same value again triggers all signals
    alice->setStatus(Status::Status::Away);

    // TODO(sudden6): Emitting these again odd and should probably be changed, lets codify it for now though
    QTRY_VERIFY_WITH_TIMEOUT(aliceSaveRequest.count() == 2, connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(aliceStatusChanged.count() == 2 &&
                             qvariant_cast<Status::Status>(aliceStatusChanged[1][0]) == Status::Status::Away,
                             connected_message_wait);

    // Need to sleep here, because we're testing that we don't get a new signal for the re-set but
    // unchanged status, so QTRY_VERIFY_WITH_TIMEOUT would return immediately.
    QTest::qSleep(connected_message_wait);
    QVERIFY(bobStatusChangeReceived.count() == 1);
}

void TestCore::change_nospam()
{
    // A new antispam (Change antispam in You): a new ID, the same key, and saved at once.
    const ToxId before = alice->getSelfId();
    // The spy can keep the ID the signal carries once the type is known, as Nexus makes it.
    qRegisterMetaType<ToxId>("ToxId");
    QSignalSpy aliceSaveRequest(alice.get(), &Core::saveRequest);
    QSignalSpy aliceIdSet(alice.get(), &Core::idSet);
    QSignalSpy bobAddresses(bob.get(), &Core::friendAddressKnown);

    alice->setNospam(0x12345678);

    QCOMPARE(aliceSaveRequest.count(), 1);
    QCOMPARE(aliceIdSet.count(), 1);
    QCOMPARE(alice->getSelfId().getNoSpamString(), QStringLiteral("12345678"));
    QVERIFY(alice->getSelfId().getPublicKey() == before.getPublicKey());
    // ToxId compares the keys alone: the whole ID tells the two apart.
    QVERIFY(alice->getSelfId().toString() != before.toString());
    // KHANDAQ (29.11.2026): Bob, online, gets the new ID (DESIGN-contact-ids.md §1).
    QTRY_VERIFY_WITH_TIMEOUT(!bobAddresses.isEmpty(), bootstrap_timeout);
    QCOMPARE(bobAddresses.last()[1].toString(), alice->getSelfId().toString());
}

void TestCore::msgv3_receipt_is_not_a_message()
{
    // KHANDAQ (msgV3 receipt shown as "_"): the iPhone answers a message with a msgV3 receipt, a
    // message of type TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK whose text is "_". Alice sends Bob exactly
    // that, then a normal message. Both travel in order on one connection, so once the normal one
    // has arrived the receipt has been handled too, and it must not have become a message.
#ifdef TOX_MSGV3_MSGID_LENGTH
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const uint32_t bobOnAlice = aliceFriends.first();
    QVERIFY(alice->getFriendPublicKey(bobOnAlice) == bob->getSelfPublicKey());

    QSignalSpy bobMessages(bob.get(), &Core::friendMessageReceived);

    // Straight through toxcore, as a phone sends it: the desktop itself never sends one. Under the
    // core's own lock, since its thread iterates the same Tox.
    Tox_Err_Friend_Send_Message receiptError = TOX_ERR_FRIEND_SEND_MESSAGE_OK;
    {
        QMutexLocker locker{&alice->getCoreLoopLock()};
        const uint8_t receiptText[] = {'_'};
        tox_friend_send_message(alice->getTox(), bobOnAlice, TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK,
                                receiptText, sizeof(receiptText), &receiptError);
    }
    QCOMPARE(receiptError, TOX_ERR_FRIEND_SEND_MESSAGE_OK);

    const QString after{QStringLiteral("after the receipt")};
    ReceiptNum receipt;
    QVERIFY(alice->sendMessage(bobOnAlice, after, QByteArray(), 0, receipt));

    QTRY_VERIFY_WITH_TIMEOUT(!bobMessages.isEmpty(), connected_message_wait);
    QCOMPARE(bobMessages.count(), 1);
    QCOMPARE(bobMessages[0][1].toString(), after);
    QCOMPARE(bobMessages[0][2].toBool(), false);
#else
    // An upstream toxcore has neither the type nor its packet, so there is nothing to receive; it
    // also aborts on an attempt to send one.
    QSKIP("this toxcore has no msgV3 receipts");
#endif
}

void TestCore::msgv3_text_comes_with_its_words_and_id()
{
    // KHANDAQ (0.2.57): a text goes as msgV3, its id and time after the words; the friend reads the
    // words without the trailer, and the id. Bob confirms it with a msgV3 receipt of his own
    // ("_" and the id, Core::sendHighLevelAck), which Alice must not show as a message: Bob's next
    // text travels after it on the same connection. Toxcore's own receipt of that msgV3 receipt
    // stops in Bob's core: no message of his has its number.
#ifdef TOX_MSGV3_MSGID_LENGTH
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QSignalSpy bobMessages(bob.get(), &Core::friendMessageReceived);
    QSignalSpy aliceMessages(alice.get(), &Core::friendMessageReceived);
    QSignalSpy bobReceipts(bob.get(), &Core::receiptRecieved);

    QByteArray id(32, '\0');
    for (int i = 0; i < id.size(); ++i) {
        id[i] = static_cast<char>(0xA0 + i);
    }
    const QString words{QStringLiteral("Ассаламу алейкум 🙂")};
    ReceiptNum receipt;
    QVERIFY(alice->sendMessage(bobOnAlice, words, id, 1700000000, receipt));
    QTRY_VERIFY_WITH_TIMEOUT(!bobMessages.isEmpty(), connected_message_wait);
    QCOMPARE(bobMessages.count(), 1);
    QCOMPARE(bobMessages[0][1].toString(), words);
    QCOMPARE(bobMessages[0][2].toBool(), false);
    QCOMPARE(bobMessages[0][3].toByteArray(), id);
    // KHANDAQ (sounds, 29.11.2026): and the time it was written.
    QCOMPARE(bobMessages[0][4].toUInt(), 1700000000u);

    // A text without an id arrives without one.
    const QString reply{QStringLiteral("plain reply")};
    QVERIFY(bob->sendMessage(aliceOnBob, reply, QByteArray(), 0, receipt));
    QTRY_VERIFY_WITH_TIMEOUT(!aliceMessages.isEmpty(), connected_message_wait);
    QCOMPARE(aliceMessages.count(), 1);
    QCOMPARE(aliceMessages[0][1].toString(), reply);
    QVERIFY(aliceMessages[0][3].toByteArray().isEmpty());
    QCOMPARE(aliceMessages[0][4].toUInt(), 0u);

    // The receipt of the msgV3 receipt comes before that of the reply, which went after it.
    QTRY_VERIFY_WITH_TIMEOUT(!bobReceipts.isEmpty(), connected_message_wait);
    QCOMPARE(bobReceipts.count(), 1);
    QCOMPARE(bobReceipts[0][1].value<ReceiptNum>(), receipt);
#else
    QSKIP("this toxcore has no msgV3");
#endif
}

void TestCore::read_receipt_reaches_the_friend_as_it_went()
{
    // KHANDAQ (0.2.57): the lossless packet 189 reaches the friend byte for byte, before toxext
    // could take it; one of another shape too, for the receiver to drop.
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QSignalSpy bobSeen(bob.get(), &Core::friendSeenReceived);

    QByteArray packet = QByteArray::fromHex("BD4B510101");
    packet.append(QByteArray(32, '\x42'));
    packet.append(QByteArray::fromHex("6553F100"));
    QCOMPARE(packet.size(), 41);
    QVERIFY(alice->sendSeenReceipt(bobOnAlice, packet));
    QVERIFY(alice->sendSeenReceipt(bobOnAlice, packet.left(40)));

    QTRY_COMPARE_WITH_TIMEOUT(bobSeen.count(), 2, connected_message_wait);
    QCOMPARE(bobSeen[0][0].value<uint32_t>(), aliceOnBob);
    QCOMPARE(bobSeen[0][1].toByteArray(), packet);
    QCOMPARE(bobSeen[1][1].toByteArray(), packet.left(40));

    // Nobody to send to: refused, not thrown.
    QVERIFY(!alice->sendSeenReceipt(bobOnAlice + 100, packet));
}

void TestCore::group_file_waits_for_a_member_in_the_core_loop()
{
    // 0.2.56: a file of more than one packet goes into a group from the loop of the node; the call
    // that sends it only queues it. Alice is alone in the group: toxcore would take the packets
    // for nobody and say they went, so the loop sends none of them and the file waits.
    const int group = alice->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const qint64 size = 7 * static_cast<qint64>(NGC_CHUNK_PAYLOAD_MAX) + 1234;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("video.mp4"));
    {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        QCOMPARE(file.write(QByteArray(static_cast<int>(size), 'x')), size);
    }

    QSignalSpy started(alice.get(), &Core::groupFileSendStarted);
    QSignalSpy waiting(alice.get(), &Core::groupFileSendWaiting);
    QSignalSpy progress(alice.get(), &Core::groupFileSendProgress);
    QSignalSpy sent(alice.get(), &Core::groupFileSent);
    QSignalSpy failed(alice.get(), &Core::groupFileSendFailed);
    QVERIFY(alice->sendGroupFileFromPath(group, QStringLiteral("video.mp4"), path));
    QCOMPARE(started.count(), 1);
    const QByteArray fileId = started.at(0).at(4).toByteArray();

    QTRY_VERIFY_WITH_TIMEOUT(waiting.count() >= 1, connected_message_wait);
    QCOMPARE(waiting.at(0).at(0).toByteArray(), fileId);
    QCOMPARE(waiting.at(0).at(1).toBool(), true);
    // Turns of the loop go by, and nothing of the file with them.
    QTest::qWait(1000);
    QCOMPARE(waiting.count(), 1);
    QCOMPARE(progress.count(), 0);
    QCOMPARE(sent.count(), 0);
    QCOMPARE(failed.count(), 0);
}

void TestCore::makeGroupWithBob(const QString& name, int& aliceGroup, uint32_t& bobGroup,
                                GroupInvite* taken)
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    aliceGroup = alice->createGroup(name, TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(aliceGroup >= 0);
    inviteBob(aliceGroup, bobGroup, taken);
}

void TestCore::inviteBob(int aliceGroup, uint32_t& bobGroup, GroupInvite* taken)
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const QVector<uint32_t> bobFriends = bob->getFriendList();
    QCOMPARE(bobFriends.size(), 1);
    // The invitation goes once each one's link to the other is direct: with no TCP relay in this network, toxcore
    // confirms a join only to a member whose address it knows, and asks for none again (see below).
    QTRY_VERIFY_WITH_TIMEOUT(directLink(*alice, aliceFriends.first()) && directLink(*bob, bobFriends.first()),
                             group_join_wait);

    // The loop of Bob's node tells of the invitation. The context goes before what the
    // connection writes to, and the connection with it.
    QMutex inviteLock;
    QList<GroupInvite> invites;
    QObject context;
    connect(bob.get(), &Core::groupInviteReceived, &context,
            [&](const GroupInvite& invite) {
                const QMutexLocker locker{&inviteLock};
                invites.append(invite);
            },
            Qt::DirectConnection);
    const auto received = [&] {
        const QMutexLocker locker{&inviteLock};
        return invites;
    };
    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), aliceGroup));
    QTRY_COMPARE_WITH_TIMEOUT(received().size(), 1, group_join_wait);
    bobGroup = bob->joinGroupchat(received().first());
    QVERIFY(bobGroup != std::numeric_limits<uint32_t>::max());
    if (taken) {
        *taken = received().first();
    }
    // If the join is still unconfirmed, Bob is invited and joins again. toxcore confirms a join only when it knows
    // the other's address from its DHT, which can come some seconds after the link is direct ("friend address
    // unknown" in its log); with no TCP relay it then spends the invitation, sends no confirm, and never sends one
    // later: the join would wait for ever. A new invitation, joined as the kept one (toxcore hands over no
    // invitation into a group it holds), replaces the instance that never synced (Core::joinGroupchat).
    const auto bothIn = [&] {
        return alice->getGroupNumberPeers(aliceGroup) == 2
               && bob->getGroupNumberPeers(static_cast<int>(bobGroup)) == 2;
    };
    for (int again = 1; again <= 2 && !QTest::qWaitFor(bothIn, group_join_try); ++again) {
        qInfo() << "The join of Bob was not confirmed in" << group_join_try << "ms: invited again," << again;
        QVERIFY(alice->groupInviteFriend(aliceFriends.first(), aliceGroup));
        bobGroup = bob->joinGroupchat(received().first());
        QVERIFY(bobGroup != std::numeric_limits<uint32_t>::max());
    }
    QTRY_VERIFY_WITH_TIMEOUT(bothIn(), group_join_wait);
}

void TestCore::group_file_goes_to_a_member_in_the_core_loop()
{
    // 0.2.56: with Bob in the group, the loop of the node sends the BEGIN and then every chunk of a
    // file of more than one packet (Core::sendGroupFileChunks), at their pace: the call that sends
    // it only queues it. What Bob gets is not checked here: the ids of the files a node saw are
    // kept for the whole process (ngcSeenFileMsgIds in core.cpp), so Bob, in the process of Alice,
    // takes her file for one he has.
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Files for Bob"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }

    const qint64 size = 7 * static_cast<qint64>(NGC_CHUNK_PAYLOAD_MAX) + 1234;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("photos.zip"));
    {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        QCOMPARE(file.write(QByteArray(static_cast<int>(size), 'x')), size);
    }

    QSignalSpy started(alice.get(), &Core::groupFileSendStarted);
    QSignalSpy waiting(alice.get(), &Core::groupFileSendWaiting);
    QSignalSpy progress(alice.get(), &Core::groupFileSendProgress);
    QSignalSpy sent(alice.get(), &Core::groupFileSent);
    QSignalSpy failed(alice.get(), &Core::groupFileSendFailed);
    QSignalSpy offered(alice.get(), &Core::groupFileOffered);
    QVERIFY(alice->sendGroupFileFromPath(group, QStringLiteral("photos.zip"), path));
    QCOMPARE(started.count(), 1);
    const QByteArray fileId = started.at(0).at(4).toByteArray();
    QCOMPARE(sent.count(), 0);

    // Its last chunk went to toxcore from the loop, the bar moved on the way, and nothing waited.
    QTRY_COMPARE_WITH_TIMEOUT(sent.count(), 1, connected_message_wait);
    QCOMPARE(sent.at(0).at(0).toInt(), group);
    QCOMPARE(sent.at(0).at(3).toLongLong(), size);
    QCOMPARE(sent.at(0).at(4).toByteArray(), fileId);
    QVERIFY(progress.count() >= 1);
    QCOMPARE(progress.at(0).at(0).toByteArray(), fileId);
    QVERIFY(progress.last().at(1).toLongLong() < size);
    QCOMPARE(waiting.count(), 0);
    QCOMPARE(failed.count(), 0);
    // KHANDAQ (inbox #44): its BEGIN went once, which its caption waits for.
    QCOMPARE(offered.count(), 1);
    QCOMPARE(offered.at(0).at(0).toInt(), group);
    QCOMPARE(offered.at(0).at(1).toByteArray(), fileId);
}

void TestCore::a_file_of_one_packet_waits_for_a_member_and_goes_once_one_comes()
{
    // KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a
    // group): a file of one packet sent while Alice was alone in a group went to nobody, and was
    // said sent at once. It waits for a member now, as a file of more packets does, and goes from
    // the loop of her node once Bob joined; with Bob there, the next one goes at once, as before.
    // What Bob gets is not checked here (group_file_goes_to_a_member_in_the_core_loop says why).
    const int group =
        alice->createGroup(QStringLiteral("A note for Bob"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("note.txt"));
    const QByteArray note = fileBytes(static_cast<int>(NGC_SINGLE_PKT_MAX_FILESIZE), 29);
    QVERIFY(writeFile(path, note));

    QSignalSpy started(alice.get(), &Core::groupFileSendStarted);
    QSignalSpy waiting(alice.get(), &Core::groupFileSendWaiting);
    QSignalSpy sent(alice.get(), &Core::groupFileSent);
    QSignalSpy failed(alice.get(), &Core::groupFileSendFailed);
    QSignalSpy offered(alice.get(), &Core::groupFileOffered);
    // KHANDAQ (inbox #44): the words of its Send wait for it by the id it waits as.
    QByteArray queued;
    QVERIFY(alice->sendGroupFile(group, QStringLiteral("note.txt"), path, note, QString(),
                                 &queued));
    QCOMPARE(sent.count(), 0);
    QCOMPARE(started.count(), 1);
    const QByteArray fileId = started.at(0).at(4).toByteArray();
    QCOMPARE(queued, fileId);

    // Turns of the loop go by while she is alone, and the file waits.
    QTRY_VERIFY_WITH_TIMEOUT(waiting.count() >= 1, connected_message_wait);
    QCOMPARE(waiting.at(0).at(0).toByteArray(), fileId);
    QCOMPARE(waiting.at(0).at(1).toBool(), true);
    QTest::qWait(1000);
    QCOMPARE(sent.count(), 0);

    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    inviteBob(group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_COMPARE_WITH_TIMEOUT(sent.count(), 1, connected_message_wait);
    QCOMPARE(sent.at(0).at(0).toInt(), group);
    QCOMPARE(sent.at(0).at(1).toString(), QStringLiteral("note.txt"));
    QCOMPARE(sent.at(0).at(3).toLongLong(), static_cast<qint64>(note.size()));
    QCOMPARE(sent.at(0).at(4).toByteArray(), fileId);
    QCOMPARE(waiting.last().at(0).toByteArray(), fileId);
    QCOMPARE(waiting.last().at(1).toBool(), false);
    QCOMPARE(failed.count(), 0);

    QVERIFY(alice->sendGroupFile(group, QStringLiteral("note.txt"), path, note, QString(),
                                 &queued));
    QCOMPARE(sent.count(), 2);
    QVERIFY(sent.at(1).at(4).toByteArray() != fileId);
    QCOMPARE(started.count(), 1);
    QCOMPARE(failed.count(), 0);
    // Each went whole: no BEGIN, and the words after the one that went at once wait for none.
    QVERIFY(queued.isEmpty());
    QCOMPARE(offered.count(), 0);
}

/**
 * KHANDAQ (MED-19, 13.12.2026): a circle of ours queued into a group where nobody could get it yet
 * kept its row across a start (History::waitingSentFiles), and goes into the group's queue again
 * under its tag (Core::queueWaitingGroupFile, as Widget::resumeWaitingGroupFiles calls it): it
 * waits while Alice is alone and goes, under that tag, once Bob is there. A file changed since it
 * went is not queued again.
 */
void TestCore::a_circle_that_waited_goes_under_its_tag_after_a_start()
{
    const int group =
        alice->createGroup(QStringLiteral("A circle for Bob"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString name = QStringLiteral("circle_0a0b0c0d.mp4");
    const QString path = dir.filePath(name);
    // Of one packet: a longer one of a video waits for the tail of its BEGIN, made from its
    // picture, which these bytes are not (Air::LargeFiles::kindBeforeBytes).
    const QByteArray bytes = fileBytes(static_cast<int>(NGC_SINGLE_PKT_MAX_FILESIZE), 30);
    QVERIFY(writeFile(path, bytes));
    const QByteArray tag = Air::VideoMessage::writeTag(
        2000, Air::VideoMessage::sidePx, QByteArray(Air::VideoMessage::randomBytes, '\x5e'));
    QCOMPARE(tag.size(), 32);
    // As the history keeps it: sent once it was written.
    const qint64 sentMs = QDateTime::currentMSecsSinceEpoch();

    QSignalSpy started(alice.get(), &Core::groupFileSendStarted);
    QSignalSpy waiting(alice.get(), &Core::groupFileSendWaiting);
    QSignalSpy sent(alice.get(), &Core::groupFileSent);
    QSignalSpy failed(alice.get(), &Core::groupFileSendFailed);
    // Not the circle that waited (another length, or changed since it went): it stays.
    QVERIFY(!alice->queueWaitingGroupFile(group, name, path, bytes.size() + 1, sentMs, QString(),
                                          tag));
    QVERIFY(!alice->queueWaitingGroupFile(group, name, path, bytes.size(),
                                          sentMs - 60 * 1000, QString(), tag));
    QCOMPARE(started.count(), 0);

    QVERIFY(alice->queueWaitingGroupFile(group, name, path, bytes.size(), sentMs, QString(), tag));
    QCOMPARE(started.count(), 1);
    QCOMPARE(started.at(0).at(0).toInt(), group);
    QCOMPARE(started.at(0).at(1).toString(), name);
    QCOMPARE(started.at(0).at(4).toByteArray(), tag);
    // Alone: it waits.
    QTRY_VERIFY_WITH_TIMEOUT(waiting.count() >= 1, connected_message_wait);
    QCOMPARE(waiting.at(0).at(0).toByteArray(), tag);
    QCOMPARE(waiting.at(0).at(1).toBool(), true);
    QCOMPARE(sent.count(), 0);

    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    inviteBob(group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_COMPARE_WITH_TIMEOUT(sent.count(), 1, connected_message_wait);
    QCOMPARE(sent.at(0).at(0).toInt(), group);
    QCOMPARE(sent.at(0).at(1).toString(), name);
    QCOMPARE(sent.at(0).at(3).toLongLong(), static_cast<qint64>(bytes.size()));
    QCOMPARE(sent.at(0).at(4).toByteArray(), tag);
    QCOMPARE(failed.count(), 0);
}

void TestCore::a_group_being_left_takes_no_text()
{
    // 0.2.56: Bob leaves a group of the two of them. toxcore keeps the group a while on both
    // sides: Bob's until his notice had its time (Air::PendingGroupLeaves::delayMs), and Bob in
    // Alice's until his exit arrives. Neither side takes a text meanwhile, though toxcore still
    // counts the two: it would reach nobody.
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Leaving"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto toxPeers = [](Core& core, uint32_t number) {
        QMutexLocker locker{&core.getCoreLoopLock()};
        return tox_group_peer_count(core.getTox(), number, nullptr);
    };

    bob->removeGroup(static_cast<int>(bobsGroup));
    QCOMPARE(toxPeers(*bob, bobsGroup), uint32_t{2});
    uint32_t wireId = 1;
    QCOMPARE(bob->sendGroupMessage(static_cast<int>(bobsGroup), QStringLiteral("Bye"), wireId),
             Core::SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});

    // Bob is gone for Alice once his notice arrives, while her toxcore still has him.
    QTRY_COMPARE_WITH_TIMEOUT(alice->getGroupNumberPeers(group), uint32_t{1},
                              connected_message_wait);
    QCOMPARE(toxPeers(*alice, static_cast<uint32_t>(group)), uint32_t{2});
    QCOMPARE(alice->sendGroupMessage(group, QStringLiteral("Anyone?"), wireId),
             Core::SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});
}

void TestCore::a_group_goes_by_its_topic_else_by_its_name()
{
    // KHANDAQ (inbox #13, 27.11): as on iOS and Android, a group goes by its topic, which a rename
    // sets, while it has one, else by its name in the group state; the name covered the topic here.
    // Alice founds the group and renames it before Bob joins: the topic stays the title through his
    // join, on both nodes. Bob, a member while the topic lock is on, as in a new group, may not
    // rename it: toxcore refuses, and the title stays. An empty topic gives the group its name.
    const QString name = QStringLiteral("Book club");
    const QString topic = QStringLiteral("Reading circle");
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const int aliceGroup = alice->createGroup(name, TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(aliceGroup >= 0);

    // What the nodes say of the titles and of a refused rename, from the test or from their loops,
    // is kept under a lock, which the test never holds while it takes a core's. The context goes
    // with the test, before what the connections write to, and the connections with it.
    QMutex seenLock;
    QList<TitleChange> aliceTitles;
    QList<TitleChange> bobTitles;
    QList<int> bobRefusals;
    QObject context;
    const auto keep = [&seenLock](QList<TitleChange>* titles) {
        return [&seenLock, titles](int number, const QString& author, const QString& title) {
            const QMutexLocker locker{&seenLock};
            titles->append({number, author, title});
        };
    };
    connect(alice.get(), &Core::groupTitleChanged, &context, keep(&aliceTitles), Qt::DirectConnection);
    connect(bob.get(), &Core::groupTitleChanged, &context, keep(&bobTitles), Qt::DirectConnection);
    connect(
        bob.get(), &Core::groupTitleChangeFailed, &context,
        [&](int number) {
            const QMutexLocker locker{&seenLock};
            bobRefusals.append(number);
        },
        Qt::DirectConnection);
    // The titles a node gave the group, in their order, and the last of them.
    const auto titlesIn = [&seenLock](const QList<TitleChange>& titles, int number) {
        const QMutexLocker locker{&seenLock};
        QList<TitleChange> given;
        for (const TitleChange& change : titles) {
            if (change.group == number) {
                given.append(change);
            }
        }
        return given;
    };
    const auto lastIn = [&titlesIn](const QList<TitleChange>& titles, int number) {
        const QList<TitleChange> given = titlesIn(titles, number);
        return given.isEmpty() ? TitleChange{number, QString(), QString()} : given.last();
    };
    const auto refusals = [&] {
        const QMutexLocker locker{&seenLock};
        return bobRefusals;
    };

    // Alice founded it: toxcore takes her rename, and the title comes under her name there.
    alice->changeGroupTitle(aliceGroup, topic);
    QCOMPARE(alice->getGroupTopic(aliceGroup), topic);
    QCOMPARE(alice->getGroupName(aliceGroup), name);
    QCOMPARE(alice->getGroupTitle(aliceGroup), topic);
    QCOMPARE(titlesIn(aliceTitles, aliceGroup).size(), 1);
    QCOMPARE(lastIn(aliceTitles, aliceGroup).title, topic);
    QVERIFY(!lastIn(aliceTitles, aliceGroup).author.isEmpty());
    QCOMPARE(lastIn(aliceTitles, aliceGroup).author, alice->getGroupSelfName(aliceGroup));

    uint32_t bobGroup = std::numeric_limits<uint32_t>::max();
    inviteBob(aliceGroup, bobGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    const int bobNumber = static_cast<int>(bobGroup);
    // Bob's node: the invitation names the group, then the topic comes with its state.
    QTRY_COMPARE_WITH_TIMEOUT(lastIn(bobTitles, bobNumber).title, topic, connected_message_wait);
    QCOMPARE(bob->getGroupTitle(bobNumber), topic);
    // Alice's: the join of Bob gave the title again, the topic and not the name.
    QTRY_VERIFY_WITH_TIMEOUT(titlesIn(aliceTitles, aliceGroup).size() >= 2, connected_message_wait);
    for (const TitleChange& change : titlesIn(aliceTitles, aliceGroup)) {
        QCOMPARE(change.title, topic);
    }

    // Bob may not set the topic: toxcore refuses, and his title and the topic stay.
    QVERIFY(alice->getGroupSelfRole(aliceGroup) == TOX_GROUP_ROLE_FOUNDER);
    QVERIFY(bob->getGroupSelfRole(bobNumber) == TOX_GROUP_ROLE_USER);
    QVERIFY(bob->getGroupTopicLock(bobNumber) == TOX_GROUP_TOPIC_LOCK_ENABLED);
    const int bobTitleCount = titlesIn(bobTitles, bobNumber).size();
    bob->changeGroupTitle(bobNumber, QStringLiteral("Our circle"));
    QCOMPARE(refusals(), QList<int>{bobNumber});
    QCOMPARE(bob->getGroupTopic(bobNumber), topic);
    QCOMPARE(bob->getGroupTitle(bobNumber), topic);
    const QList<TitleChange> bobGiven = titlesIn(bobTitles, bobNumber);
    for (int i = bobTitleCount; i < bobGiven.size(); ++i) {
        QCOMPARE(bobGiven.at(i).title, topic);
    }

    // An empty topic: the group goes by its name again, on Bob's node under Alice, who set it.
    alice->changeGroupTitle(aliceGroup, QString());
    QCOMPARE(alice->getGroupTitle(aliceGroup), name);
    QCOMPARE(lastIn(aliceTitles, aliceGroup).title, name);
    QTRY_COMPARE_WITH_TIMEOUT(lastIn(bobTitles, bobNumber).title, name, connected_message_wait);
    QCOMPARE(lastIn(bobTitles, bobNumber).author, alice->getGroupSelfName(aliceGroup));
    QCOMPARE(refusals().size(), 1);
}

void TestCore::a_member_tells_who_invited_them_their_key_in_the_group()
{
    // KHANDAQ (29.11.2026, inbox #70): Bob, who joined by Alice's invitation, tells her his key in
    // the group (lossless packet 162, why 01, DESIGN-group-invite-members.md §2): not the key of
    // his profile but the one the group knows him by, which her group lists.
    QSignalSpy aliceKeys(alice.get(), &Core::contactGroupKeyKnown);
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    GroupInvite taken;
    makeGroupWithBob(QStringLiteral("Who is who"), group, bobsGroup, &taken);
    if (QTest::currentTestFailed()) {
        return;
    }
    QTRY_COMPARE_WITH_TIMEOUT(aliceKeys.count(), 1, connected_message_wait);
    const QList<QVariant> told = aliceKeys.first();
    const QString bobsKey = bob->getGroupSelfPublicKey(static_cast<int>(bobsGroup)).toString();
    QCOMPARE(told.at(0).toString(),
             alice->getGroupPersistentId(static_cast<uint32_t>(group)).toString());
    QCOMPARE(told.at(1).toString(), bob->getSelfPublicKey().toString());
    QCOMPARE(told.at(2).toString(), bobsKey);
    QVERIFY(bobsKey != bob->getSelfPublicKey().toString());
    QCOMPARE(told.at(3).toBool(), false);
    QStringList listed;
    for (const uint32_t peer : alice->getGroupPeerList(group)) {
        listed.append(alice->getGroupPeerPk(group, static_cast<int>(peer)).toString());
    }
    QVERIFY2(listed.contains(bobsKey), qPrintable(listed.join(QLatin1Char(' '))));

    // Join on the same card again, in the group already: the group opens as it is, the
    // invitation is not taken, and nothing more goes to Alice within the minute.
    QCOMPARE(bob->joinGroupchat(taken), bobsGroup);
    QCOMPARE(bob->getGroupSelfPublicKey(static_cast<int>(bobsGroup)).toString(), bobsKey);
    QTest::qWait(1500);
    QCOMPARE(aliceKeys.count(), 1);
}

void TestCore::a_contact_answers_about_their_own_key_in_a_group_only()
{
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md sections 4 and 5): Alice asks Bob over
    // their friend connection whether a key is his in the group (lossless packet 162, why 03). Bob's
    // node answers yes for his key there and no for any other, Alice's own included; Alice's node
    // tells each answer with the subject of its question.
    QSignalSpy answers(alice.get(), &Core::memberKeyAnswered);
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Proof"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QByteArray chatId =
        alice->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    const QByteArray bobsKey =
        bob->getGroupSelfPublicKey(static_cast<int>(bobsGroup)).getByteArray();
    const QByteArray alicesKey = alice->getGroupSelfPublicKey(group).getByteArray();
    QVERIFY(alice->askMemberKey(bob->getSelfPublicKey(), chatId, bobsKey));
    QTRY_COMPARE_WITH_TIMEOUT(answers.count(), 1, connected_message_wait);
    QCOMPARE(answers.at(0).at(0).value<ToxPk>(), bob->getSelfPublicKey());
    QCOMPARE(answers.at(0).at(1).toByteArray(), Air::MemberProof::subject(chatId, bobsKey));
    QCOMPARE(answers.at(0).at(2).toBool(), true);

    QVERIFY(alice->askMemberKey(bob->getSelfPublicKey(), chatId, alicesKey));
    QTRY_COMPARE_WITH_TIMEOUT(answers.count(), 2, connected_message_wait);
    QCOMPARE(answers.at(1).at(1).toByteArray(), Air::MemberProof::subject(chatId, alicesKey));
    QCOMPARE(answers.at(1).at(2).toBool(), false);

    // A key of his in another group's chat id is no key of his in this one.
    QVERIFY(alice->askMemberKey(bob->getSelfPublicKey(), QByteArray(32, '\x01'), bobsKey));
    QTRY_COMPARE_WITH_TIMEOUT(answers.count(), 3, connected_message_wait);
    QCOMPARE(answers.at(2).at(2).toBool(), false);

    // Nobody is asked who is no friend.
    QVERIFY(!alice->askMemberKey(ToxPk(QByteArray(32, '\x5A')), chatId, bobsKey));
}

void TestCore::a_key_of_previews_comes_from_a_friend_only_never_through_a_group()
{
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): packet 190 comes as a friend's lossless packet, and only that
    // reaches the window. The same bytes sent in a group, to all of it or to Alice alone, as a member who is no
    // friend of hers could send them, reach nothing: no key and no groups of a member are ever taken.
    QSignalSpy kept(alice.get(), &Core::friendPushPreviewPacketReceived);
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Previews"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QByteArray packet = QByteArray::fromHex("BE0101") + QByteArray(32, '\x42');
    QVERIFY(bob->sendGroupCustomPacket(static_cast<int>(bobsGroup), packet));
    QVERIFY(bob->sendGroupCustomPrivatePacket(static_cast<int>(bobsGroup), alice->getGroupSelfPublicKey(group),
                                              packet));
    // A text after them in the group: once it is here, so are they, had they gone anywhere.
    QSignalSpy texts(alice.get(), &Core::groupMessageReceived);
    uint32_t wireId = 0;
    QCOMPARE(bob->sendGroupMessage(static_cast<int>(bobsGroup), QStringLiteral("after"), wireId),
             ICoreGroupMessageSender::SendResult::Sent);
    QTRY_VERIFY_WITH_TIMEOUT(texts.count() >= 1, connected_message_wait);
    QCOMPARE(kept.count(), 0);

    // From Bob as a friend: the window gets the packet whole, with his key.
    QVERIFY(bob->sendFriendLosslessPacket(bob->getFriendList().first(), packet));
    QTRY_COMPARE_WITH_TIMEOUT(kept.count(), 1, connected_message_wait);
    QCOMPARE(kept.at(0).at(0).value<ToxPk>(), bob->getSelfPublicKey());
    QCOMPARE(kept.at(0).at(1).toByteArray(), packet);
}

void TestCore::a_member_confirms_our_text_under_its_key_in_the_group()
{
    // KHANDAQ (30.11.2026): Bob tells Alice that her text came, the delivery receipt the phones
    // send (packet 0x04, Core::sendGroupDeliveryReceipt): her node tells it with the key the group
    // knows Bob by, which toxcore gave for the peer it came from, and the id of her text.
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Receipts"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    QSignalSpy confirmed(alice.get(), &Core::groupDeliveryReceiptReceived);
    uint32_t wireId = 0;
    QCOMPARE(alice->sendGroupMessage(group, QStringLiteral("Salam"), wireId),
             ICoreGroupMessageSender::SendResult::Sent);
    QVERIFY(wireId != 0);
    bob->sendGroupDeliveryReceipt(static_cast<int>(bobsGroup), alice->getGroupSelfPublicKey(group),
                                  wireId);
    QTRY_COMPARE_WITH_TIMEOUT(confirmed.count(), 1, connected_message_wait);
    const QList<QVariant> told = confirmed.first();
    QCOMPARE(told.at(0).toInt(), group);
    QCOMPARE(told.at(1).value<ToxPk>(), bob->getGroupSelfPublicKey(static_cast<int>(bobsGroup)));
    QCOMPARE(told.at(2).value<uint32_t>(), wireId);
}

void TestCore::a_private_message_of_1371_bytes_reaches_the_member_whole()
{
    // KHANDAQ (30.11.2026): every released toxcore counts the byte of the type of a private
    // message when one arrives, and refuses 1 + 1372 (handle_gc_private_message): such a message
    // never comes, nor what follows it, and about a minute later the sender drops the member.
    // 1371 bytes reach Bob whole; 1372 Alice's node does not send, and Bob gets what comes next.
    int group = -1;
    uint32_t bobsGroup = std::numeric_limits<uint32_t>::max();
    makeGroupWithBob(QStringLiteral("Private"), group, bobsGroup);
    if (QTest::currentTestFailed()) {
        return;
    }
    // The loop of Bob's node tells of what came. The context goes before what the connection
    // writes to, and the connection with it.
    QMutex textsLock;
    QStringList texts;
    QObject context;
    connect(bob.get(), &Core::groupPrivateMessageReceived, &context,
            [&](int, const ToxPk&, const QString& message, bool) {
                const QMutexLocker locker{&textsLock};
                texts.append(message);
            },
            Qt::DirectConnection);
    const auto received = [&] {
        const QMutexLocker locker{&textsLock};
        return texts;
    };
    const ToxPk bobInGroup = bob->getGroupSelfPublicKey(static_cast<int>(bobsGroup));
    // Bytes of UTF-8, not letters: 685 Cyrillic letters and a full stop are 1371 bytes.
    const QString fits = QString(685, QChar(0x0436)) + QLatin1Char('.');
    QVERIFY(alice->sendGroupPrivateMessage(group, bobInGroup, fits));
    QTRY_COMPARE_WITH_TIMEOUT(received().size(), 1, connected_message_wait);
    QCOMPARE(received().first(), fits);

    QVERIFY(!alice->sendGroupPrivateMessage(group, bobInGroup, QString(686, QChar(0x0436))));
    QVERIFY(alice->sendGroupPrivateMessage(group, bobInGroup, QStringLiteral("Salam")));
    QTRY_COMPARE_WITH_TIMEOUT(received().size(), 2, connected_message_wait);
    QCOMPARE(received().last(), QStringLiteral("Salam"));
}

void TestCore::an_invite_from_a_friend_online_replaces_a_group_joined_by_its_id()
{
    // 0.2.56: a group joined by its ID that never synced goes for an invitation into it from a
    // friend who is online, and toxcore takes the invitation once it let go of the group. When
    // toxcore refuses it then all the same (here one cut short), the group is joined by its ID
    // again: its row takes the new instance. Nobody hosts the group: it never syncs.
    QByteArray chatId;
    {
        MockBootstrapListGenerator nobodysNodes;
        const ToxCorePtr founder = Core::makeToxCore({}, settings, nobodysNodes, err);
        QVERIFY(founder);
        const int founded =
            founder->createGroup(QStringLiteral("Elsewhere"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
        QVERIFY(founded >= 0);
        chatId = founder->getGroupPersistentId(static_cast<uint32_t>(founded)).getByteArray();
    }
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const uint32_t bobOnAlice = aliceFriends.first();
    const auto numberOnAlice = [this, &chatId] {
        QMutexLocker locker{&alice->getCoreLoopLock()};
        Tox_Err_Group_State_Queries error;
        const uint32_t number = tox_group_by_chat_id(
            alice->getTox(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
        return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? number
                                                       : std::numeric_limits<uint32_t>::max();
    };
    const auto bobOnline = [this, bobOnAlice] {
        QMutexLocker locker{&alice->getCoreLoopLock()};
        return tox_friend_get_connection_status(alice->getTox(), bobOnAlice, nullptr)
               != TOX_CONNECTION_NONE;
    };
    QTRY_VERIFY_WITH_TIMEOUT(bobOnline(), bootstrap_timeout);

    // The loop of the node tells of the deferred accept: what it says is kept under a lock, which
    // the test never holds while it takes the core's. The context goes with the test, before what
    // the connections write to, and the connections with it.
    QMutex seenLock;
    QVector<uint32_t> joined;
    QList<QByteArray> failed;
    QObject context;
    connect(alice.get(), &Core::groupJoined, &context,
            [&](int number, const GroupId& groupId) {
                const QMutexLocker locker{&seenLock};
                if (groupId.getByteArray() == chatId) {
                    joined.append(static_cast<uint32_t>(number));
                }
            },
            Qt::DirectConnection);
    connect(alice.get(), &Core::groupInviteAcceptFailed, &context,
            [&](const QByteArray& failedId) {
                const QMutexLocker locker{&seenLock};
                failed.append(failedId);
            },
            Qt::DirectConnection);
    const auto joins = [&] {
        const QMutexLocker locker{&seenLock};
        return joined;
    };
    const auto failures = [&] {
        const QMutexLocker locker{&seenLock};
        return failed;
    };

    const uint32_t stuck = alice->joinGroupByChatId(chatId);
    QVERIFY(stuck != std::numeric_limits<uint32_t>::max());
    const QString kept = alice->getUnsyncedGroupJoins();
    QCOMPARE(joins(), QVector<uint32_t>{stuck});

    const GroupInvite cutShort(bobOnAlice, chatId + QByteArray(8, '\0'), QStringLiteral("Else"));
    QCOMPARE(alice->joinGroupchat(cutShort), stuck);
    QTRY_COMPARE_WITH_TIMEOUT(joins().size(), 2, connected_message_wait);
    QCOMPARE(failures(), QList<QByteArray>{chatId});
    const uint32_t rejoined = joins().at(1);
    QCOMPARE(numberOnAlice(), rejoined);
    QCOMPARE(alice->getUnsyncedGroupJoins(), kept);

    // A whole invitation: the group joined again goes for it, and toxcore takes it.
    const GroupInvite invite(bobOnAlice, chatId + QByteArray(32, '\0'), QStringLiteral("Else"));
    QCOMPARE(alice->joinGroupchat(invite), rejoined);
    QTRY_COMPARE_WITH_TIMEOUT(joins().size(), 3, connected_message_wait);
    QCOMPARE(failures().size(), 1);
    QCOMPARE(numberOnAlice(), joins().at(2));

    alice->removeGroup(static_cast<int>(numberOnAlice()));
}

namespace {
/** KHANDAQ (parity GRP-05): the refusals a node tells of, and the groups it joins. */
class GroupJoinLog : public QObject
{
public:
    GroupJoinLog(Core& core, const QByteArray& chatId)
    {
        connect(&core, &Core::groupJoinRefused, this,
                [this, chatId](const QByteArray& refusedId, int reason) {
                    const QMutexLocker locker{&lock};
                    if (refusedId == chatId) {
                        reasons.append(static_cast<Air::GroupRefusal>(reason));
                    }
                },
                Qt::DirectConnection);
        connect(&core, &Core::groupJoined, this,
                [this, chatId](int, const GroupId& groupId) {
                    const QMutexLocker locker{&lock};
                    if (groupId.getByteArray() == chatId) {
                        ++joinedTimes;
                    }
                },
                Qt::DirectConnection);
    }

    QVector<Air::GroupRefusal> refusals()
    {
        const QMutexLocker locker{&lock};
        return reasons;
    }
    int joins()
    {
        const QMutexLocker locker{&lock};
        return joinedTimes;
    }

private:
    QMutex lock;
    QVector<Air::GroupRefusal> reasons;
    int joinedTimes = 0;
};

/** The number of the instance a running node holds of the group, or UINT32_MAX. */
uint32_t groupNumberOn(Core& core, const QByteArray& chatId)
{
    const QMutexLocker locker{&core.getCoreLoopLock()};
    Tox_Err_Group_State_Queries error;
    const uint32_t number = tox_group_by_chat_id(
        core.getTox(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? number : std::numeric_limits<uint32_t>::max();
}

/** tox_group_is_connected of the group on a node: -1 while nothing connects it. */
int groupConnectionOn(Core& core, const QByteArray& chatId)
{
    return core.getGroupConnection(static_cast<int>(groupNumberOn(core, chatId)));
}
} // namespace

/**
 * KHANDAQ (parity GRP-05): Bob joins a group of Alice's by its ID, with a wrong password. Before,
 * his node asked again at every refusal, for as long as it ran. Now it says it once and waits for
 * the person; the right password lets him in, and is kept no more then.
 */
void TestCore::a_wrong_group_password_is_refused_once_and_the_right_one_lets_us_in()
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const int group = alice->createGroup(QStringLiteral("Locked"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVERIFY(alice->setGroupPassword(group, QStringLiteral("right")));
    const QByteArray chatId =
        alice->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    GroupJoinLog log(*bob, chatId);

    // Two nodes find no group by the DHT: Bob's asks Alice's for an invitation (packet 184), which
    // it takes by itself, with the password the join went with.
    QVERIFY(bob->joinGroupByChatId(chatId, QStringLiteral("wrong"))
            != std::numeric_limits<uint32_t>::max());
    QTRY_COMPARE_WITH_TIMEOUT(log.refusals().size(), 1, bootstrap_timeout);
    QVERIFY(log.refusals().first() == Air::GroupRefusal::InvalidPassword);
    QVERIFY(bob->groupTakesPassword(chatId));

    // Not asked again: the group stays as the refusal left it.
    for (int i = 0; i < 10; ++i) {
        QTest::qWait(connected_message_wait / 10);
        QCOMPARE(groupConnectionOn(*bob, chatId), -1);
    }
    QCOMPARE(log.refusals().size(), 1);

    // Asked again all the same, it is refused as before, and that is not said again.
    {
        const uint32_t number = groupNumberOn(*bob, chatId);
        const QMutexLocker locker{&bob->getCoreLoopLock()};
        Tox_Err_Group_Reconnect error;
        QVERIFY(tox_group_reconnect(bob->getTox(), number, &error));
        QVERIFY(groupConnectionOn(*bob, chatId) != -1);
    }
    QTRY_COMPARE_WITH_TIMEOUT(groupConnectionOn(*bob, chatId), -1, bootstrap_timeout);
    QCOMPARE(log.refusals().size(), 1);

    // The right one: Bob joins again once toxcore let go of the refused instance, and an invitation
    // of Alice's, asked for again by the join, is taken with it.
    const int joinsBefore = log.joins();
    QVERIFY(bob->joinGroupByChatId(chatId, QStringLiteral("right"))
            != std::numeric_limits<uint32_t>::max());
    QTRY_VERIFY_WITH_TIMEOUT(log.joins() > joinsBefore, connected_message_wait);
    QVERIFY(!bob->getUnsyncedGroupPasswords().isEmpty());
    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), group));
    QTRY_COMPARE_WITH_TIMEOUT(groupConnectionOn(*bob, chatId), 1, group_join_wait);
    QTRY_VERIFY_WITH_TIMEOUT(alice->getGroupNumberPeers(group) == 2, group_join_wait);
    QCOMPARE(log.refusals().size(), 1);
    QVERIFY(!bob->groupTakesPassword(chatId));
    QTRY_COMPARE_WITH_TIMEOUT(bob->getUnsyncedGroupPasswords(), QString(), connected_message_wait);
    QCOMPARE(bob->getUnsyncedGroupJoins(), QString());
    const int bobGroup = static_cast<int>(groupNumberOn(*bob, chatId));
    QCOMPARE(bob->getGroupPassword(bobGroup), QStringLiteral("right"));

    // What the founder changes reaches the member, who is told that something did.
    QSignalSpy changes(bob.get(), &Core::groupModerationChanged);
    QVERIFY(alice->setGroupPassword(group, QString()));
    QTRY_COMPARE_WITH_TIMEOUT(bob->getGroupPassword(bobGroup), QString(), connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(changes.count() >= 1, connected_message_wait);
    changes.clear();
    QVERIFY(alice->setGroupPeerLimit(group, 7));
    QTRY_COMPARE_WITH_TIMEOUT(bob->getGroupPeerLimit(bobGroup), 7, connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(changes.count() >= 1, connected_message_wait);

    bob->removeGroup(bobGroup);
    alice->removeGroup(group);
}

void TestCore::a_full_group_is_not_asked_again_at_once()
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const int group = alice->createGroup(QStringLiteral("Full"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    // Alice alone fills it.
    QVERIFY(alice->setGroupPeerLimit(group, 1));
    const QByteArray chatId =
        alice->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    GroupJoinLog log(*bob, chatId);

    QMutex inviteLock;
    QList<GroupInvite> invites;
    QObject context;
    connect(bob.get(), &Core::groupInviteReceived, &context,
            [&](const GroupInvite& invite) {
                const QMutexLocker locker{&inviteLock};
                invites.append(invite);
            },
            Qt::DirectConnection);
    const auto received = [&] {
        const QMutexLocker locker{&inviteLock};
        return invites;
    };
    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), group));
    QTRY_COMPARE_WITH_TIMEOUT(received().size(), 1, bootstrap_timeout);
    QVERIFY(bob->joinGroupchat(received().first()) != std::numeric_limits<uint32_t>::max());
    QTRY_COMPARE_WITH_TIMEOUT(log.refusals().size(), 1, bootstrap_timeout);
    QVERIFY(log.refusals().first() == Air::GroupRefusal::PeerLimit);
    // A full group asks no password.
    QVERIFY(!bob->groupTakesPassword(chatId));
    for (int i = 0; i < 10; ++i) {
        QTest::qWait(connected_message_wait / 10);
        QCOMPARE(groupConnectionOn(*bob, chatId), -1);
    }
    QCOMPARE(log.refusals().size(), 1);

    bob->removeGroup(static_cast<int>(groupNumberOn(*bob, chatId)));
    alice->removeGroup(group);
}

namespace {
/** KHANDAQ (GRP-10): the invitations a node shows as cards, told by its loop. */
class InviteLog : public QObject
{
public:
    explicit InviteLog(Core& core)
    {
        connect(&core, &Core::groupInviteReceived, this,
                [this](const GroupInvite& invite) {
                    const QMutexLocker locker{&lock};
                    invites.append(invite);
                },
                Qt::DirectConnection);
    }

    QList<GroupInvite> cards()
    {
        const QMutexLocker locker{&lock};
        return invites;
    }

private:
    QMutex lock;
    QList<GroupInvite> invites;
};
} // namespace

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9; the cases i2 and i3): Alice's group by
 * invitation only has a password. Bob takes her invitation without one; her node refuses him for
 * it, and that is said once. The group began by an invitation never synced, so Enter password takes
 * another password (before, only a group joined by its ID did, and Bob was told the refusal with
 * nothing to do about it). The join by its ID with it waits for an invitation, naming Alice; no
 * member answers the request of a join by its ID for a private group (packet 184). Alice's next
 * invitation is taken by itself with the password, with no card, and Bob is in; nothing of the join
 * is kept then.
 */
void TestCore::an_invitation_refused_for_its_password_takes_one_entered_after()
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const int group =
        alice->createGroup(QStringLiteral("Locked invitation"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QVERIFY(alice->setGroupPassword(group, QStringLiteral("right")));
    const QByteArray chatId =
        alice->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    GroupJoinLog log(*bob, chatId);
    InviteLog invites(*bob);

    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), group));
    QTRY_COMPARE_WITH_TIMEOUT(invites.cards().size(), 1, bootstrap_timeout);
    QVERIFY(bob->joinGroupchat(invites.cards().first()) != std::numeric_limits<uint32_t>::max());
    QTRY_COMPARE_WITH_TIMEOUT(log.refusals().size(), 1, bootstrap_timeout);
    QVERIFY(log.refusals().first() == Air::GroupRefusal::InvalidPassword);
    QVERIFY(bob->groupTakesPassword(chatId));
    QVERIFY(!bob->groupSyncedHere(chatId));
    QVERIFY(!bob->groupJoinWaits(chatId));

    // Enter password: the instance the invitation began goes, and the group is joined by its ID.
    const int joinsBefore = log.joins();
    QVERIFY(bob->joinGroupByChatId(chatId, QStringLiteral(" right "))
            != std::numeric_limits<uint32_t>::max());
    QTRY_VERIFY_WITH_TIMEOUT(log.joins() > joinsBefore, connected_message_wait);
    QString inviterKey;
    QVERIFY(bob->groupJoinWaits(chatId, &inviterKey));
    QCOMPARE(inviterKey, alice->getSelfPublicKey().toString());
    QCOMPARE(bob->getUnsyncedGroupPasswords(),
             Air::GroupPasswords::store({{chatId, QByteArray("right")}}));
    QCOMPARE(bob->getWaitingGroupJoins(), Air::WaitingGroupJoins::store({{chatId, inviterKey}}));
    QVERIFY(!bob->groupTakesPassword(chatId));
    for (int i = 0; i < 5; ++i) {
        QTest::qWait(connected_message_wait / 5);
        QVERIFY(groupConnectionOn(*bob, chatId) != 1);
    }

    // Alice invites him again: the answer the join waits for, taken by itself.
    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), group));
    QTRY_COMPARE_WITH_TIMEOUT(groupConnectionOn(*bob, chatId), 1, group_join_wait);
    QTRY_VERIFY_WITH_TIMEOUT(alice->getGroupNumberPeers(group) == 2, group_join_wait);
    QCOMPARE(invites.cards().size(), 1);
    QCOMPARE(log.refusals().size(), 1);
    const int bobGroup = static_cast<int>(groupNumberOn(*bob, chatId));
    QCOMPARE(bob->getGroupPassword(bobGroup), QStringLiteral("right"));
    QTRY_VERIFY_WITH_TIMEOUT(bob->groupSyncedHere(chatId), connected_message_wait);
    QTRY_COMPARE_WITH_TIMEOUT(bob->getUnsyncedGroupPasswords(), QString(), connected_message_wait);
    QCOMPARE(bob->getWaitingGroupJoins(), QString());
    QVERIFY(!bob->groupJoinWaits(chatId));

    bob->removeGroup(bobGroup);
    alice->removeGroup(group);
}

/**
 * KHANDAQ (GRP-10, section 4, rule 9.1; the case i4): Join with a password on the card takes the
 * invitation with the password typed, its white space around it off, and Bob is in at once, refused
 * by nobody. A password past 32 bytes takes nothing.
 */
void TestCore::a_password_typed_on_an_invitation_lets_us_in()
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const int group =
        alice->createGroup(QStringLiteral("Typed password"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QVERIFY(alice->setGroupPassword(group, QStringLiteral("right")));
    const QByteArray chatId =
        alice->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    GroupJoinLog log(*bob, chatId);
    InviteLog invites(*bob);

    QVERIFY(alice->groupInviteFriend(aliceFriends.first(), group));
    QTRY_COMPARE_WITH_TIMEOUT(invites.cards().size(), 1, bootstrap_timeout);
    QCOMPARE(bob->joinGroupchat(invites.cards().first(), QString(33, QLatin1Char('x'))),
             std::numeric_limits<uint32_t>::max());
    QVERIFY(groupNumberOn(*bob, chatId) == std::numeric_limits<uint32_t>::max());
    QVERIFY(bob->joinGroupchat(invites.cards().first(), QStringLiteral(" right\t"))
            != std::numeric_limits<uint32_t>::max());
    QTRY_COMPARE_WITH_TIMEOUT(groupConnectionOn(*bob, chatId), 1, group_join_wait);
    QTRY_VERIFY_WITH_TIMEOUT(alice->getGroupNumberPeers(group) == 2, group_join_wait);
    QVERIFY(log.refusals().isEmpty());
    const int bobGroup = static_cast<int>(groupNumberOn(*bob, chatId));
    QCOMPARE(bob->getGroupPassword(bobGroup), QStringLiteral("right"));
    // Held until the group synced (section 2, rule 6), then gone.
    QTRY_COMPARE_WITH_TIMEOUT(bob->getUnsyncedGroupPasswords(), QString(), connected_message_wait);

    bob->removeGroup(bobGroup);
    alice->removeGroup(group);
}

/**
 * KHANDAQ (0.2.57): the link between Alice and Bob goes in the middle of a file of Alice, as when
 * the network goes, and comes back. Alice's node stops for longer than toxcore waits for a friend,
 * so both call the other offline and forget the transfer. Both keep it waiting; once they are
 * linked again Alice offers it with the same Tox file id by herself, a moment later (an older
 * receiver would forget an offer that came with the link), and Bob's node goes on with it from what
 * came, asking his window nothing. The file ends whole, byte for byte, and takes its name only
 * then: until then what came is its part (Air::partFilePath).
 */
void TestCore::a_file_goes_on_from_where_it_stopped_once_the_friend_is_back()
{
    const QVector<uint32_t> aliceFriends = alice->getFriendList();
    QCOMPARE(aliceFriends.size(), 1);
    const uint32_t bobOnAlice = aliceFriends.first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(6 * 1024 * 1024, 57);
    const QString source = dir.filePath(QStringLiteral("film.mkv"));
    const QString target = dir.filePath(QStringLiteral("film here.mkv"));
    const QString part = Air::partFilePath(target);
    QVERIFY(writeFile(source, content));

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("film.mkv"), source, content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    QCOMPARE(offer.resumeFileId.size(), TOX_FILE_ID_LENGTH);
    bob->getCoreFile()->acceptFileRecvRequest(offer.friendId, offer.fileNum, target);
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.lastBytes() >= 256 * 1024, connected_message_wait);

    qint64 here = 0;
    {
        // Alice's node stops: nothing of hers reaches Bob, as without a network. His node calls
        // her offline and keeps the file waiting at what came.
        const QMutexLocker stopped{&alice->getCoreLoopLock()};
        QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 1, friend_timeout);
        const ToxFile waiting = bobLog.of(bobLog.waiting).first();
        QVERIFY(waiting.connectionLost);
        QCOMPARE(waiting.status, ToxFile::TRANSMITTING);
        QCOMPARE(waiting.resumeFileId, offer.resumeFileId);
        QCOMPARE(waiting.filePath, part);
        QVERIFY(waiting.fileNum >= 0x80000000u);
        here = static_cast<qint64>(waiting.progress.getBytesSent());
        QVERIFY(here > 0 && here < content.size());
        QCOMPARE(QFileInfo(part).size(), here);
        QVERIFY(!QFileInfo::exists(target));
    }

    // Her node goes on: it learns Bob went, keeps the file waiting too, and once they are linked
    // again offers it with its id; it goes on by itself where Bob's part ends.
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.finished).size() == 1
                                 && aliceLog.of(aliceLog.finished).size() == 1,
                             friend_timeout);
    QCOMPARE(aliceLog.of(aliceLog.waiting).size(), 1);
    QVERIFY(aliceLog.of(aliceLog.waiting).first().connectionLost);
    QCOMPARE(aliceLog.of(aliceLog.cancelled).size(), 0);
    QCOMPARE(aliceLog.of(aliceLog.started).size(), 2);
    QVERIFY(aliceLog.of(aliceLog.started).last().continued);
    QCOMPARE(aliceLog.of(aliceLog.started).last().resumeFileId, offer.resumeFileId);
    // Not with the link: the status that comes with it is through on the other side first.
    QVERIFY(aliceLog.msFromBackToLastStart(bobOnAlice) >= CoreFile::offerAgainAfterMs - 5);
    QCOMPARE(bobLog.of(bobLog.offered).size(), 1);
    QVERIFY(bobLog.of(bobLog.accepted).last().continued);
    QVERIFY(bobLog.of(bobLog.finished).first().continued);
    QVERIFY(aliceLog.firstContinuedBytes() > here);
    QVERIFY(aliceLog.firstContinuedBytes() <= here + fileChunkMax);
    QCOMPARE(bobLog.of(bobLog.finished).first().filePath, target);
    QVERIFY(!QFileInfo::exists(part));
    QCOMPARE(QFileInfo(target).size(), static_cast<qint64>(content.size()));
    QVERIFY(readFile(target) == content);
}

/**
 * KHANDAQ (0.2.57): an offer of a file that is partly here already, after a restart of either side
 * or Send again: the same Tox file id as the entry of it. Bob, as his window does for that entry
 * (Air::fileResume), seeks to what he has in its part before he accepts; Alice reads on from there,
 * and the file ends whole, byte for byte, under its name.
 */
void TestCore::an_offer_of_a_file_partly_here_goes_on_from_what_is_here()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(2 * 1024 * 1024 + 333, 1116);
    const QString source = dir.filePath(QStringLiteral("album.zip"));
    const QString target = dir.filePath(QStringLiteral("album here.zip"));
    const QString part = Air::partFilePath(target);
    QVERIFY(writeFile(source, content));
    // What came before: not a whole number of packets.
    const qint64 here = 700001;
    QVERIFY(writeFile(part, content.left(static_cast<int>(here))));
    const QByteArray fileId(TOX_FILE_ID_LENGTH, '\x5a');

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("album.zip"), source, content.size(),
                                   fileId);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    QCOMPARE(offer.resumeFileId, fileId);
    QVERIFY(aliceLog.of(aliceLog.started).first().continued);

    Air::FileHere entry;
    entry.id = fileId;
    entry.size = content.size();
    entry.status = ToxFile::BROKEN;
    entry.accepted = true;
    entry.bytes = QFileInfo(part).size();
    // The part Bob's node made for it, as his window tells (Air::isOwnPart).
    entry.ownPart = true;
    const Air::FileResume resume = Air::fileResume(
        offer.resumeFileId, static_cast<qint64>(offer.progress.getFileSize()), entry);
    QCOMPARE(resume.step, Air::FileResume::Step::GoOn);
    QCOMPARE(resume.offset, here);
    bob->getCoreFile()->resumeFileRecv(offer.friendId, offer.fileNum, part,
                                       static_cast<uint64_t>(resume.offset));
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.finished).size() == 1
                                 && aliceLog.of(aliceLog.finished).size() == 1,
                             bootstrap_timeout);

    QVERIFY(aliceLog.firstContinuedBytes() > here);
    QVERIFY(aliceLog.firstContinuedBytes() <= here + fileChunkMax);
    QVERIFY(bobLog.firstContinuedBytes() > here);
    QVERIFY(bobLog.of(bobLog.finished).first().continued);
    QCOMPARE(bobLog.of(bobLog.finished).first().filePath, target);
    QVERIFY(!QFileInfo::exists(part));
    QVERIFY(readFile(target) == content);
}

/**
 * KHANDAQ (0.2.57): an offer of a file that is all here already: the connection went before its
 * sender learnt it was done. Bob seeks to its last byte, so both sides end as usual, and nothing on
 * his side changes or says anything: no entry, no notification, no second copy.
 */
void TestCore::an_offer_of_a_file_all_here_ends_quietly()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(300 * 1024 + 7, 2026);
    const QString source = dir.filePath(QStringLiteral("plan.pdf"));
    const QString target = dir.filePath(QStringLiteral("plan here.pdf"));
    QVERIFY(writeFile(source, content));
    QVERIFY(writeFile(target, content));
    const QByteArray fileId(TOX_FILE_ID_LENGTH, '\x6b');

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("plan.pdf"), source, content.size(),
                                   fileId);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();

    Air::FileHere entry;
    entry.id = fileId;
    entry.size = content.size();
    entry.status = ToxFile::FINISHED;
    entry.accepted = true;
    entry.bytes = content.size();
    const Air::FileResume resume = Air::fileResume(
        offer.resumeFileId, static_cast<qint64>(offer.progress.getFileSize()), entry);
    QCOMPARE(resume.step, Air::FileResume::Step::EndQuietly);
    QCOMPARE(resume.offset, static_cast<qint64>(content.size() - 1));
    bob->getCoreFile()->finishFileRecvQuietly(offer.friendId, offer.fileNum,
                                              static_cast<uint64_t>(resume.offset));
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.finished).size(), 1, bootstrap_timeout);

    // Its end reaches Bob's node too; his side says nothing of it.
    QTest::qWait(500);
    QCOMPARE(bobLog.of(bobLog.finished).size(), 0);
    QCOMPARE(bobLog.of(bobLog.cancelled).size(), 0);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);
    QCOMPARE(bobLog.lastBytes(), qint64{0});
    QVERIFY(readFile(target) == content);
}

/**
 * KHANDAQ (0.2.57): a removed friend takes their files with them. Alice offers Bob a talk and Bob
 * offers her a photo; she removes him, so his node learns at once that she went and keeps both
 * waiting for her, and then he removes her too. Added again, each gets the number the other had.
 * Nothing of before is offered then, and a talk of Alice's with the id of the first is a new offer
 * to Bob, not one his node goes on with.
 */
void TestCore::a_removed_friend_leaves_no_file_to_whoever_gets_their_number()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray talk = fileBytes(512 * 1024, 1414);
    const QByteArray photo = fileBytes(64 * 1024, 1415);
    const QString talkPath = dir.filePath(QStringLiteral("talk.mkv"));
    const QString photoPath = dir.filePath(QStringLiteral("garden.jpg"));
    QVERIFY(writeFile(talkPath, talk));
    QVERIFY(writeFile(photoPath, photo));

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("talk.mkv"), talkPath, talk.size());
    bob->getCoreFile()->sendFile(aliceOnBob, QStringLiteral("garden.jpg"), photoPath, photo.size());
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.offered).size() == 1
                                 && aliceLog.of(aliceLog.offered).size() == 1,
                             connected_message_wait);
    const QByteArray talkId = bobLog.of(bobLog.offered).first().resumeFileId;

    alice->removeFriend(bobOnAlice);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 2, friend_timeout);
    for (const ToxFile& waiting : bobLog.of(bobLog.waiting)) {
        QVERIFY(waiting.connectionLost);
    }
    bob->removeFriend(aliceOnBob);

    bob->acceptFriendRequest(alice->getSelfPublicKey());
    alice->acceptFriendRequest(bob->getSelfPublicKey());
    QCOMPARE(alice->getFriendList(), QVector<uint32_t>{bobOnAlice});
    QCOMPARE(bob->getFriendList(), QVector<uint32_t>{aliceOnBob});
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);

    // Past the moment files that waited are offered again: Bob's photo goes to nobody.
    QTest::qWait(CoreFile::offerAgainAfterMs + 3000);
    QCOMPARE(bobLog.of(bobLog.started).size(), 1);
    QCOMPARE(aliceLog.of(aliceLog.offered).size(), 1);

    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("talk.mkv"), talkPath, talk.size(),
                                   talkId);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 2, connected_message_wait);
    const ToxFile again = bobLog.of(bobLog.offered).last();
    QCOMPARE(again.resumeFileId, talkId);
    QVERIFY(!again.continued);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);
    bob->getCoreFile()->rejectFileRecvRequest(again.friendId, again.fileNum);
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.cancelled).size(), 1, connected_message_wait);
}

/**
 * KHANDAQ (0.2.57): an offer that cannot go on from where Bob asks. Where toxcore cannot seek,
 * nothing is touched: the part here stays as it was, and the offer is still one. Where toxcore
 * sought but the file cannot be opened there, nothing is written either: the offer is declined, so
 * Alice learns it, and Bob's ends as stopped.
 */
void TestCore::an_offer_that_cannot_go_on_where_asked_leaves_its_part_as_it_was()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(256 * 1024 + 5, 2027);
    const QString source = dir.filePath(QStringLiteral("notes.zip"));
    const QString target = dir.filePath(QStringLiteral("notes here.zip"));
    QVERIFY(writeFile(source, content));
    const QByteArray part = content.left(100000);
    QVERIFY(writeFile(target, part));

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("notes.zip"), source, content.size(),
                                   QByteArray(TOX_FILE_ID_LENGTH, '\x3c'));
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();

    // toxcore seeks nowhere past the end.
    bob->getCoreFile()->resumeFileRecv(offer.friendId, offer.fileNum, target,
                                       static_cast<uint64_t>(content.size()));
    QTest::qWait(500);
    QVERIFY(readFile(target) == part);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);
    QCOMPARE(bobLog.of(bobLog.waiting).size(), 0);
    QCOMPARE(aliceLog.of(aliceLog.cancelled).size(), 0);

    const QString gone = dir.filePath(QStringLiteral("gone/notes here.zip"));
    bob->getCoreFile()->resumeFileRecv(offer.friendId, offer.fileNum, gone,
                                       static_cast<uint64_t>(part.size()));
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.cancelled).size(), 1, connected_message_wait);
    QCOMPARE(bobLog.of(bobLog.waiting).size(), 1);
    QCOMPARE(bobLog.of(bobLog.waiting).first().status, ToxFile::BROKEN);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);
    QVERIFY(!QFileInfo::exists(gone));
    QVERIFY(readFile(target) == part);
}

/**
 * KHANDAQ (0.2.57): Bob cancels a file of Alice's while she is offline, so the cancel reaches
 * nobody. She offers it again, as her node does with a file that waited for him: his node keeps
 * nothing of it, so it is a new offer to it, which his window, knowing he refused it, leaves to him
 * (Air::FileResume::Step::AskAgain). It stays his to answer once she went and offers it once more,
 * and when he declines it she learns it. Accepted by his tap, it is refused no more.
 */
void TestCore::a_file_the_person_refused_comes_again_only_by_their_tap()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(64 * 1024 + 9, 2028);
    const QString source = dir.filePath(QStringLiteral("letter.pdf"));
    const QString target = dir.filePath(QStringLiteral("letter here.pdf"));
    QVERIFY(writeFile(source, content));
    const QByteArray fileId(TOX_FILE_ID_LENGTH, '\x4d');
    const auto offer = [&]() {
        alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("letter.pdf"), source,
                                       content.size(), fileId);
    };
    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    offer();
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    // She removes him, and adds him again later: his node learns at once that she went, and hers
    // keeps nothing for him.
    alice->removeFriend(bobOnAlice);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 1, friend_timeout);
    const ToxFile waiting = bobLog.of(bobLog.waiting).first();
    QVERIFY(waiting.connectionLost);
    QVERIFY(!waiting.refusedHere);
    bob->getCoreFile()->cancelFileRecv(waiting.friendId, waiting.fileNum);
    QCOMPARE(bobLog.of(bobLog.cancelled).size(), 1);
    const ToxFile refused = bobLog.of(bobLog.cancelled).first();
    QCOMPARE(refused.status, ToxFile::CANCELED);
    QVERIFY(refused.refusedHere);
    // It waits no more: its entry says the download stopped.
    QVERIFY(!refused.connectionLost);
    QCOMPARE(Air::fileStatus(refused, false), Air::EntryStatus::Failed);

    alice->acceptFriendRequest(bob->getSelfPublicKey());
    QCOMPARE(alice->getFriendList(), QVector<uint32_t>{bobOnAlice});
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
    offer();
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 2, connected_message_wait);
    const ToxFile again = bobLog.of(bobLog.offered).last();
    QVERIFY(!again.continued);
    QVERIFY(!again.refusedHere);
    Air::FileHere entry;
    entry.id = refused.resumeFileId;
    entry.size = static_cast<qint64>(refused.progress.getFileSize());
    entry.status = refused.status;
    entry.refused = refused.refusedHere;
    const Air::FileResume resume = Air::fileResume(
        again.resumeFileId, static_cast<qint64>(again.progress.getFileSize()), entry);
    QCOMPARE(resume.step, Air::FileResume::Step::AskAgain);
    QVERIFY(!Air::downloadsRuleApplies(resume.step));
    bob->getCoreFile()->markFileRecvRefused(again.friendId, again.resumeFileId);

    // She goes before he answers, and offers it once more: his node takes it for the one that
    // waited, still his to answer.
    alice->removeFriend(bobOnAlice);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 2, friend_timeout);
    QVERIFY(bobLog.of(bobLog.waiting).last().refusedHere);
    alice->acceptFriendRequest(bob->getSelfPublicKey());
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
    offer();
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 3, connected_message_wait);
    const ToxFile third = bobLog.of(bobLog.offered).last();
    QVERIFY(third.continued);
    QVERIFY(third.refusedHere);
    QCOMPARE(third.status, ToxFile::INITIALIZING);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);

    // Declined, it is cancelled on her side too: she learns what the cancel told nobody.
    bob->getCoreFile()->rejectFileRecvRequest(third.friendId, third.fileNum);
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.cancelled).size(), 1, connected_message_wait);
    QVERIFY(bobLog.of(bobLog.cancelled).last().refusedHere);

    offer();
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 4, connected_message_wait);
    const ToxFile fourth = bobLog.of(bobLog.offered).last();
    bob->getCoreFile()->markFileRecvRefused(fourth.friendId, fourth.resumeFileId);
    // KHANDAQ (task 31, the audit of MSG-34, D3): the place the person chose stays with the file,
    // which auto-delete then never takes from there.
    bob->getCoreFile()->acceptFileRecvRequest(fourth.friendId, fourth.fileNum, target, QByteArray(),
                                              true);
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.finished).size() == 1
                                 && aliceLog.of(aliceLog.finished).size() == 1,
                             bootstrap_timeout);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 1);
    QVERIFY(!bobLog.of(bobLog.accepted).first().refusedHere);
    QVERIFY(!bobLog.of(bobLog.finished).first().refusedHere);
    QCOMPARE(bobLog.of(bobLog.finished).first().filePath, target);
    QVERIFY(bobLog.of(bobLog.finished).first().placeChosen);
    QVERIFY(!bobLog.of(bobLog.offered).last().placeChosen);
    QVERIFY(!QFileInfo::exists(Air::partFilePath(target)));
    QVERIFY(readFile(target) == content);
}

/**
 * KHANDAQ (0.2.57): a file cut by a lost link goes on only in the part it left. While it waits,
 * another file comes to the path of that part in its place; offered again, it goes on from the
 * start in the part of a free name beside it, and the file at its path stays as it is.
 */
void TestCore::a_file_goes_on_only_in_the_part_it_left()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(3 * 1024 * 1024 + 11, 2029);
    const QString source = dir.filePath(QStringLiteral("lecture.mkv"));
    const QString target = dir.filePath(QStringLiteral("lecture here.mkv"));
    const QString part = Air::partFilePath(target);
    const QString beside = dir.filePath(QStringLiteral("lecture here (1).mkv"));
    QVERIFY(writeFile(source, content));

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("lecture.mkv"), source,
                                   content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    bob->getCoreFile()->acceptFileRecvRequest(offer.friendId, offer.fileNum, target);
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.lastBytes() >= 128 * 1024, connected_message_wait);

    // She goes: his file waits, and what it left is known.
    alice->removeFriend(bobOnAlice);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 1, friend_timeout);
    const ToxFile waiting = bobLog.of(bobLog.waiting).first();
    QVERIFY(waiting.connectionLost);
    QCOMPARE(waiting.filePath, part);
    QCOMPARE(waiting.stamp.bytes, QFileInfo(part).size());
    QVERIFY(waiting.stamp.bytes > 0 && waiting.stamp.bytes < content.size());
    QCOMPARE(waiting.stamp.modifiedMs, QFileInfo(part).lastModified().toMSecsSinceEpoch());

    // Another file in place of the part.
    const QByteArray other = fileBytes(200 * 1024 + 3, 2030);
    QVERIFY(QFile::remove(part));
    QVERIFY(writeFile(part, other));

    alice->acceptFriendRequest(bob->getSelfPublicKey());
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("lecture.mkv"), source,
                                   content.size(), offer.resumeFileId);
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.finished).size() == 1
                                 && aliceLog.of(aliceLog.finished).size() == 1,
                             bootstrap_timeout);

    QCOMPARE(bobLog.of(bobLog.offered).size(), 1);
    QCOMPARE(bobLog.of(bobLog.accepted).last().filePath, Air::partFilePath(beside));
    QVERIFY(bobLog.of(bobLog.accepted).last().continued);
    QCOMPARE(bobLog.of(bobLog.finished).first().filePath, beside);
    QVERIFY(readFile(beside) == content);
    QVERIFY(!QFileInfo::exists(Air::partFilePath(beside)));
    QVERIFY(readFile(part) == other);
    QVERIFY(!QFileInfo::exists(target));
}

/** KHANDAQ (0.2.57): a file that cannot be read is offered to nobody, and the window learns it. */
void TestCore::a_file_that_cannot_be_read_is_offered_to_nobody()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    QSignalSpy failed(alice->getCoreFile(), &CoreFile::fileSendFailed);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("gone.pdf"),
                                   dir.filePath(QStringLiteral("gone.pdf")), 4096);
    QCOMPARE(failed.count(), 1);
    QTest::qWait(1000);
    QCOMPARE(aliceLog.of(aliceLog.started).size(), 0);
    QCOMPARE(bobLog.of(bobLog.offered).size(), 0);
}

/**
 * KHANDAQ (0.2.57): files of Alice wait for Bob, who went. While they wait, one is deleted and
 * another changes with the same length; once he is back only the third, the same as it went, is
 * offered again with its id. The other two are not: their cards say they were not sent.
 */
void TestCore::a_file_that_changed_or_went_is_not_offered_again()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString gone = dir.filePath(QStringLiteral("gone.txt"));
    const QString changed = dir.filePath(QStringLiteral("changed.txt"));
    const QString same = dir.filePath(QStringLiteral("same.txt"));
    const QByteArray content = fileBytes(96 * 1024, 2031);
    for (const QString& path : {gone, changed, same}) {
        QVERIFY(writeFile(path, content));
    }

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    for (const QString& path : {gone, changed, same}) {
        alice->getCoreFile()->sendFile(bobOnAlice, QFileInfo(path).fileName(), path,
                                       content.size());
    }
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 3, connected_message_wait);

    // He removes her, so her node learns at once that he went, and adds her again later.
    bob->removeFriend(aliceOnBob);
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.waiting).size(), 3, friend_timeout);
    QVERIFY(QFile::remove(gone));
    const QDateTime before = QFileInfo(changed).lastModified();
    QVERIFY(writeFile(changed, fileBytes(96 * 1024, 2032)));
    {
        QFile file(changed);
        QVERIFY(file.open(QIODevice::ReadWrite));
        QVERIFY(file.setFileTime(before.addSecs(5), QFileDevice::FileModificationTime));
    }
    QCOMPARE(QFileInfo(changed).size(), static_cast<qint64>(content.size()));

    bob->acceptFriendRequest(alice->getSelfPublicKey());
    QCOMPARE(bob->getFriendList(), QVector<uint32_t>{aliceOnBob});
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 4, bootstrap_timeout);
    QTest::qWait(CoreFile::offerAgainAfterMs + 1000);

    QCOMPARE(bobLog.of(bobLog.offered).size(), 4);
    QCOMPARE(bobLog.of(bobLog.offered).last().fileName, QStringLiteral("same.txt"));
    QCOMPARE(aliceLog.of(aliceLog.started).size(), 4);
    QVERIFY(aliceLog.of(aliceLog.started).last().continued);
    QStringList notSent;
    for (const ToxFile& file : aliceLog.of(aliceLog.waiting)) {
        if (file.status == ToxFile::BROKEN && !file.connectionLost) {
            notSent.append(file.fileName);
        }
    }
    notSent.sort();
    QCOMPARE(notSent, (QStringList{QStringLiteral("changed.txt"), QStringLiteral("gone.txt")}));

    const ToxFile again = bobLog.of(bobLog.offered).last();
    bob->getCoreFile()->rejectFileRecvRequest(again.friendId, again.fileNum);
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.cancelled).size(), 1, connected_message_wait);
}

/**
 * KHANDAQ (0.2.57): a file of Alice that cannot be read any more in the middle of its transfer is
 * cancelled where toxcore takes it, so Bob learns it instead of waiting for bytes that never come.
 */
void TestCore::a_file_that_cannot_be_read_any_more_is_cancelled_for_its_receiver()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(4 * 1024 * 1024, 2033);
    const QString source = dir.filePath(QStringLiteral("talk.mp4"));
    const QString target = dir.filePath(QStringLiteral("talk here.mp4"));
    QVERIFY(writeFile(source, content));

    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("talk.mp4"), source, content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    bob->getCoreFile()->acceptFileRecvRequest(offer.friendId, offer.fileNum, target);
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.lastBytes() >= 64 * 1024, connected_message_wait);

    // Bob pauses it, the file is emptied, and he goes on.
    bob->getCoreFile()->pauseResumeFile(offer.friendId, offer.fileNum);
    QTest::qWait(1000);
    QVERIFY(bobLog.lastBytes() < content.size());
    QVERIFY(QFile::resize(source, 0));
    bob->getCoreFile()->pauseResumeFile(offer.friendId, offer.fileNum);

    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.cancelled).size(), 1, connected_message_wait);
    QCOMPARE(aliceLog.of(aliceLog.cancelled).size(), 1);
    QCOMPARE(bobLog.of(bobLog.finished).size(), 0);
    // KHANDAQ (inbox #36): his entry says its sender cancelled it; hers is a file of ours.
    QVERIFY(bobLog.of(bobLog.cancelled).first().cancelledThere);
    QVERIFY(!aliceLog.of(aliceLog.cancelled).first().cancelledThere);
    // Cancelled by its sender, it never goes on from what came: nothing of it stays.
    QVERIFY(!QFileInfo::exists(Air::partFilePath(target)));
    QVERIFY(!QFileInfo::exists(target));
}

/**
 * KHANDAQ (0.2.57): what comes is written to its part (Air::partFilePath), and the file takes its
 * name once whole. A file that ends where a file of its name is now goes beside it, replacing
 * nothing. One Bob cancels leaves nothing in his folder: neither its part nor a file under its
 * name, as it never goes on from what came. One that waits for its sender when he cancels it the
 * same: the part it left goes.
 */
void TestCore::a_file_cancelled_here_leaves_nothing_in_its_folder()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);

    // A file of its name came meanwhile: the file goes beside it.
    const QByteArray note = fileBytes(48 * 1024 + 1, 2034);
    const QByteArray there = fileBytes(1000, 2035);
    const QString noteSource = dir.filePath(QStringLiteral("note.txt"));
    const QString noteTarget = dir.filePath(QStringLiteral("note here.txt"));
    const QString noteBeside = dir.filePath(QStringLiteral("note here (1).txt"));
    QVERIFY(writeFile(noteSource, note));
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("note.txt"), noteSource,
                                   note.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile noteOffer = bobLog.of(bobLog.offered).first();
    {
        // Her node waits, so the file ends only once the other is there.
        const QMutexLocker stopped{&alice->getCoreLoopLock()};
        bob->getCoreFile()->acceptFileRecvRequest(noteOffer.friendId, noteOffer.fileNum,
                                                  noteTarget);
        QCOMPARE(bobLog.of(bobLog.accepted).size(), 1);
        QCOMPARE(bobLog.of(bobLog.accepted).first().filePath, Air::partFilePath(noteTarget));
        QVERIFY(QFileInfo::exists(Air::partFilePath(noteTarget)));
        QVERIFY(!QFileInfo::exists(noteTarget));
        QVERIFY(writeFile(noteTarget, there));
    }
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.of(bobLog.finished).size() == 1
                                 && aliceLog.of(aliceLog.finished).size() == 1,
                             bootstrap_timeout);
    QCOMPARE(bobLog.of(bobLog.finished).first().filePath, noteBeside);
    QVERIFY(readFile(noteBeside) == note);
    QVERIFY(readFile(noteTarget) == there);
    QVERIFY(!QFileInfo::exists(Air::partFilePath(noteTarget)));

    // Cancelled while it comes.
    const QByteArray content = fileBytes(6 * 1024 * 1024, 2036);
    const QString source = dir.filePath(QStringLiteral("course.mkv"));
    const QString target = dir.filePath(QStringLiteral("course here.mkv"));
    QVERIFY(writeFile(source, content));
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("course.mkv"), source,
                                   content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 2, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).last();
    bob->getCoreFile()->acceptFileRecvRequest(offer.friendId, offer.fileNum, target);
    QTRY_VERIFY_WITH_TIMEOUT(QFileInfo(Air::partFilePath(target)).size() >= 128 * 1024,
                             connected_message_wait);
    {
        // Her node stops, so the file cannot end before he cancels it.
        const QMutexLocker stopped{&alice->getCoreLoopLock()};
        bob->getCoreFile()->cancelFileRecv(offer.friendId, offer.fileNum);
        QCOMPARE(bobLog.of(bobLog.cancelled).size(), 1);
        QVERIFY(!QFileInfo::exists(Air::partFilePath(target)));
        QVERIFY(!QFileInfo::exists(target));
    }
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.cancelled).size(), 1, connected_message_wait);
    QCOMPARE(bobLog.of(bobLog.finished).size(), 1);
    // KHANDAQ (inbox #36): his own cancel is no cancel of its sender, and hers is of a file of ours.
    QVERIFY(!bobLog.of(bobLog.cancelled).first().cancelledThere);
    QVERIFY(!aliceLog.of(aliceLog.cancelled).first().cancelledThere);

    // Cancelled while it waits for its sender: the part it left goes too.
    const QString later = dir.filePath(QStringLiteral("course later.mkv"));
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("course.mkv"), source,
                                   content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 3, connected_message_wait);
    const ToxFile third = bobLog.of(bobLog.offered).last();
    bob->getCoreFile()->acceptFileRecvRequest(third.friendId, third.fileNum, later);
    QTRY_VERIFY_WITH_TIMEOUT(QFileInfo(Air::partFilePath(later)).size() >= 128 * 1024,
                             connected_message_wait);
    alice->removeFriend(bobOnAlice);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.waiting).size(), 1, friend_timeout);
    const ToxFile waiting = bobLog.of(bobLog.waiting).first();
    QVERIFY(waiting.connectionLost);
    QCOMPARE(waiting.filePath, Air::partFilePath(later));
    QVERIFY(QFileInfo::exists(waiting.filePath));
    bob->getCoreFile()->cancelFileRecv(waiting.friendId, waiting.fileNum);
    QCOMPARE(bobLog.of(bobLog.cancelled).size(), 2);
    QVERIFY(!bobLog.of(bobLog.cancelled).last().connectionLost);
    QVERIFY(!QFileInfo::exists(Air::partFilePath(later)));
    QVERIFY(!QFileInfo::exists(later));

    alice->acceptFriendRequest(bob->getSelfPublicKey());
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
}

/**
 * KHANDAQ (0.2.57): Bob removes Alice in the middle of her file, so her node learns at once that
 * he went and keeps it waiting for him. She cancels it: it waits no more, and its entry says it
 * was not sent instead of waiting for the connection.
 */
void TestCore::a_file_of_ours_cancelled_while_it_waits_is_not_sent()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    const uint32_t aliceOnBob = bob->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(6 * 1024 * 1024, 2037);
    const QString source = dir.filePath(QStringLiteral("talk.mkv"));
    QVERIFY(writeFile(source, content));
    NodeLog aliceLog(*alice);
    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("talk.mkv"), source, content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    bob->getCoreFile()->acceptFileRecvRequest(offer.friendId, offer.fileNum,
                                              dir.filePath(QStringLiteral("talk here.mkv")));
    QTRY_VERIFY_WITH_TIMEOUT(bobLog.lastBytes() >= 128 * 1024, connected_message_wait);

    bob->removeFriend(aliceOnBob);
    QTRY_COMPARE_WITH_TIMEOUT(aliceLog.of(aliceLog.waiting).size(), 1, friend_timeout);
    const ToxFile waiting = aliceLog.of(aliceLog.waiting).first();
    QVERIFY(waiting.connectionLost);
    QCOMPARE(Air::fileStatus(waiting, false), Air::EntryStatus::Transit);
    alice->getCoreFile()->cancelFileSend(waiting.friendId, waiting.fileNum);
    QCOMPARE(aliceLog.of(aliceLog.cancelled).size(), 1);
    const ToxFile cancelled = aliceLog.of(aliceLog.cancelled).first();
    QCOMPARE(cancelled.status, ToxFile::CANCELED);
    QVERIFY(!cancelled.connectionLost);
    QCOMPARE(Air::fileStatus(cancelled, false), Air::EntryStatus::Failed);

    bob->acceptFriendRequest(alice->getSelfPublicKey());
    QTRY_VERIFY_WITH_TIMEOUT(linkedTo(*alice, bobOnAlice) && linkedTo(*bob, aliceOnBob),
                             bootstrap_timeout);
}

/**
 * KHANDAQ (0.2.91): the window answers an offer a while after it came, once what is on the disk of
 * it is read off its thread (Widget::dispatchFile), and by then that offer may have ended and
 * another taken its number. An answer that names another offer than the one under the number now
 * (its Tox file id) does nothing: no part is made, nothing is accepted, and the offer still waits.
 * The answer that names it takes it, and the file comes whole.
 */
void TestCore::an_answer_for_another_offer_leaves_the_offer_under_its_number_as_it_is()
{
    const uint32_t bobOnAlice = alice->getFriendList().first();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray content = fileBytes(64 * 1024 + 9, 291);
    const QString source = dir.filePath(QStringLiteral("letter.pdf"));
    const QString target = dir.filePath(QStringLiteral("letter here.pdf"));
    QVERIFY(writeFile(source, content));

    NodeLog bobLog(*bob);
    alice->getCoreFile()->sendFile(bobOnAlice, QStringLiteral("letter.pdf"), source, content.size());
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.offered).size(), 1, connected_message_wait);
    const ToxFile offer = bobLog.of(bobLog.offered).first();
    const QByteArray another(TOX_FILE_ID_LENGTH, '\x91');
    QVERIFY(offer.resumeFileId != another);

    CoreFile* const files = bob->getCoreFile();
    files->acceptFileRecvRequest(offer.friendId, offer.fileNum, target, another);
    files->resumeFileRecv(offer.friendId, offer.fileNum, target, 1000, another);
    files->finishFileRecvQuietly(offer.friendId, offer.fileNum, 1000, another);
    QTest::qWait(500);
    QCOMPARE(bobLog.of(bobLog.accepted).size(), 0);
    QVERIFY(!QFileInfo::exists(Air::partFilePath(target)));
    QVERIFY(!QFileInfo::exists(target));

    files->acceptFileRecvRequest(offer.friendId, offer.fileNum, target, offer.resumeFileId);
    QTRY_COMPARE_WITH_TIMEOUT(bobLog.of(bobLog.accepted).size(), 1, connected_message_wait);
    QTRY_VERIFY_WITH_TIMEOUT(readFile(target) == content, connected_message_wait);
}

QTEST_GUILESS_MAIN(TestCore)
#include "core_test.moc"
