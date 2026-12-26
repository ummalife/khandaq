set(TEST_TIMEOUT_SECONDS "" CACHE STRING "Limit runtime of each test to the number of seconds specified")

add_library(auto_test_support
  auto_test_support.c
  auto_test_support.h)
target_link_modules(auto_test_support toxcore misc_tools)

function(auto_test target)
  if(AUTOTEST AND NOT (MSVC AND ARGV1 STREQUAL "MSVC_DONT_BUILD"))
    add_executable(auto_${target}_test ${target}_test.c)
    target_link_modules(auto_${target}_test toxcore misc_tools auto_test_support)
    if(NOT ARGV1 STREQUAL "DONT_RUN")
      add_test(NAME ${target} COMMAND ${CROSSCOMPILING_EMULATOR} auto_${target}_test)
      set_tests_properties(${target} PROPERTIES TIMEOUT "${TEST_TIMEOUT_SECONDS}")
      # add the source dir as environment variable, so the testdata can be found
      set_tests_properties(${target} PROPERTIES ENVIRONMENT "LLVM_PROFILE_FILE=${target}.profraw;srcdir=${CMAKE_CURRENT_SOURCE_DIR}")
    endif()
  endif()
endfunction()

auto_test(TCP)
auto_test(announce)
auto_test(conference)
auto_test(conference_double_invite)
auto_test(conference_invite_merge)
auto_test(conference_peer_nick)
auto_test(conference_simple)
auto_test(conference_two)
auto_test(crypto)
#auto_test(dht)  # Doesn't work with UNITY_BUILD.
#auto_test(dht_getnodes_api) # Does timeout.
auto_test(encryptsave)
auto_test(file_transfer)
auto_test(file_saving)
auto_test(forwarding)
auto_test(friend_connection)
auto_test(friend_request)
auto_test(friend_request_spam)
# KHANDAQ (FTV2 stale accept): toxcore leaves an FTV2 offer alone until the receiver accepts it.
auto_test(ftv2_stale_accept)
# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed
# there, once and in order, unless a ban named it meanwhile.
auto_test(group_away_texts)
# KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that does not fit leaves the next message id as
# it was, past message 65535 too.
auto_test(group_fragment_ids)
auto_test(group_general)
auto_test(group_invite)
# KHANDAQ (gc IPv6 MTU): every group packet we send fits the IPv6 minimum MTU; older chunks are still accepted.
auto_test(group_ipv6_mtu)
# KHANDAQ (gc join sync): a member that comes back from its save while a peer still holds it
# connects at once, with two members and with three.
auto_test(group_join_sync)
# KHANDAQ (gc held broadcasts, inbox #78): late copies of handshake datagrams no longer hold up a member that joins.
auto_test(group_late_handshake)
auto_test(group_message)
# KHANDAQ (gc held broadcasts, private message length): a message of TOX_GROUP_MAX_MESSAGE_LENGTH bytes reaches its
# peer, private or to the group.
auto_test(group_message_length)
auto_test(group_moderation)
# KHANDAQ (gc oob handshake): members that reach each other only through a TCP relay connect, after a restart too.
auto_test(group_oob_handshake)
# KHANDAQ (gc held broadcasts): a private message sent to a member around a new handshake reaches it, once.
auto_test(group_private_window)
# KHANDAQ (0.2.59, group files): a peer behind a gap catches up; what it already holds is not sent to it again.
auto_test(group_recv_gap)
# KHANDAQ (0.2.59, group files): a peer that comes back through a new handshake gets what is sent to it after.
auto_test(group_rehandshake)
# KHANDAQ (gc deferred invite): a founder restored from its save connects when the first member it meets has just
# joined.
auto_test(group_restored_founder)
# KHANDAQ (0.2.60, group roaming): a peer whose address changes gets what is sent to it at its new address.
auto_test(group_roaming)
auto_test(group_save)
# KHANDAQ (gc oob handshake, saved address): a member keeps the address it knew of a peer that came back without one.
auto_test(group_saved_peer_address)
# KHANDAQ (gc sig key): a peer whose encryption key is not that of its signature key is not taken into the group; a
# moderator stays one and kicks, a newcomer joins, and the founder logs such handshakes at most once a minute.
auto_test(group_sig_key)
auto_test(group_state)
#auto_test(group_sync) # Does timeout.
auto_test(group_tcp)
# KHANDAQ (0.2.63, F9, group TCP relays): a group made before the first relay is up, or loaded in tox_new(), still
# joins a relay under its own key.
auto_test(group_tcp_relays)
#auto_test(group_topic) # Does timeout.
auto_test(invalid_tcp_proxy)
auto_test(invalid_udp_proxy)
# KHANDAQ (PWR-01): a text at a slow pace is acknowledged in the pass that takes it; a friend at rest is sent a
# request every 3 s, every second again in a call and for 60 s after a sign of loss, and stays on UDP.
auto_test(khandaq_net_crypto_rest)
# KHANDAQ (DHT key switch): a node of the lists whose address comes again under a new key keeps that address, and
# a request of it from there queues no ping.
auto_test(khandaq_dht_key_switch)
# KHANDAQ (DHT save): the DHT saves at most MAX_SAVED_DHT_NODES nodes, each once, in the bytes dht_size counts;
# 200 starts on the LAN alone keep the save the size of the first.
auto_test(khandaq_dht_save)
# KHANDAQ (wave 2, C2): toxcore counts the stalls of each TCP relay; the drop call frees the onion slot of a relay that
# stalled twice within 600 s and carries no friend.
auto_test(khandaq_tcp_stall)
# KHANDAQ (docs/NETWORK.md rule 69): toxcore counts the alive packets of each friend, one every 8 to 9 s from a
# friend that sends nothing of its own, and none that were lost on the way.
auto_test(khandaq_alive_received)
# KHANDAQ (docs/NETWORK.md rule 70): after a time without a pass, the call drops the link of each friend that no
# alive packet went to for 32 s or more, and keeps the others and the links being made.
auto_test(khandaq_quiet_links)
auto_test(lan_discovery)
auto_test(lossless_packet)
auto_test(lossy_packet)
auto_test(network)
auto_test(onion)
# KHANDAQ (onion self): a node does not announce itself to its own DHT node and is no hop of its own paths; two
# nodes alone still find each other over the onion, and a relay alone still goes online.
auto_test(onion_self)
auto_test(overflow_recvq)
auto_test(overflow_sendq)
auto_test(reconnect)
auto_test(save_friend)
auto_test(save_load)
auto_test(send_message)
auto_test(set_name)
auto_test(set_status_message)
auto_test(tox_dispatch)
auto_test(tox_events)
auto_test(tox_many)
auto_test(tox_many_tcp)
auto_test(tox_strncasecmp)
auto_test(typing)
# KHANDAQ (docs/NETWORK.md rule 72): on Windows, the datagrams queued behind the report of a datagram that
# went nowhere are read in the same turn; elsewhere the test has nothing to check.
auto_test(udp_connreset)
auto_test(version)
auto_test(save_compatibility)

if(NON_HERMETIC_TESTS)
#  auto_test(bootstrap) # Does timeout.
#  auto_test(tcp_relay) # Does timeout.
endif()

if(BUILD_TOXAV)
  auto_test(conference_av MSVC_DONT_BUILD)
  auto_test(toxav_basic)
  auto_test(toxav_many)
endif()


if(PROXY_TEST)
  auto_test(proxy)
endif()
