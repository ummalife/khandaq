/* KHANDAQ (gc held broadcasts, fragment ids): a packet sent in fragments that does not fit in the send array leaves
 * the id of the next packet as it was.
 *
 * gcc_send_lossless_packet_fragments() adds the fragments of a packet to the send array one by one; when one does not
 * fit, it takes out the ones it added and sets the id of the next packet back to that of the first. It kept that id in
 * 16 bits: past message 65535 of a connection, the next id went back by a multiple of 65536, and the peer took every
 * later packet for one it had had (gcc_handle_received_message()), acknowledged it and dropped it.
 *
 * No network: the send array of a connection holds GCC_BUFFER_SIZE - 2 packets the peer has not acknowledged, from
 * message FIRST_UNACKED (past 65535) on, which leaves room for one more. A custom private packet of
 * MAX_GC_PACKET_CHUNK_SIZE + 100 bytes takes three slots: its first fragment fits, the second does not. The send
 * fails, the id of the next packet is what it was, the slot of the first fragment is empty again, and the packets
 * before it are as they were.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/group_chats.h"
#include "../toxcore/group_common.h"
#include "../toxcore/group_connection.h"
#include "../toxcore/logger.h"
#include "../toxcore/mono_time.h"
#include "check_compat.h"

#define FIRST_UNACKED ((uint64_t)9 * GCC_BUFFER_SIZE + 100)
#define HELD (GCC_BUFFER_SIZE - 2)
#define NEXT_ID (FIRST_UNACKED + HELD)
#define PACKET_LENGTH (MAX_GC_PACKET_CHUNK_SIZE + 100)

static void test_fragments_that_do_not_fit(void)
{
    Logger *log = logger_new();
    ck_assert(log != nullptr);
    Mono_Time *mono_time = mono_time_new(nullptr, nullptr);
    ck_assert(mono_time != nullptr);

    GC_Chat *chat = (GC_Chat *)calloc(1, sizeof(GC_Chat));
    ck_assert(chat != nullptr);
    chat->log = log;
    chat->mono_time = mono_time;

    GC_Connection *gconn = (GC_Connection *)calloc(1, sizeof(GC_Connection));
    ck_assert(gconn != nullptr);
    gconn->send_array = (GC_Message_Array_Entry *)calloc(GCC_BUFFER_SIZE, sizeof(GC_Message_Array_Entry));
    ck_assert(gconn->send_array != nullptr);

    gconn->send_array_start = gcc_get_array_index(FIRST_UNACKED);

    for (uint64_t id = FIRST_UNACKED; id < NEXT_ID; ++id) {
        GC_Message_Array_Entry *entry = &gconn->send_array[gcc_get_array_index(id)];
        entry->data = (uint8_t *)malloc(1);
        ck_assert(entry->data != nullptr);
        entry->data[0] = (uint8_t)id;
        entry->data_length = 1;
        entry->packet_type = GP_CUSTOM_PRIVATE_PACKET;
        entry->message_id = id;
        entry->time_added = 1;
        entry->last_send_try = 1;
    }

    gconn->send_message_id = NEXT_ID;

    uint8_t packet[PACKET_LENGTH];
    memset(packet, 'f', sizeof(packet));

    const bool sent = gcc_send_lossless_packet_fragments(chat, gconn, packet, PACKET_LENGTH, GP_CUSTOM_PRIVATE_PACKET);

    printf("send: %s, next id %llu (was %llu)\n", sent ? "taken" : "refused",
           (unsigned long long)gconn->send_message_id, (unsigned long long)NEXT_ID);

    ck_assert_msg(!sent, "a packet of three fragments went into a send array with room for one");
    ck_assert_msg(gconn->send_message_id == NEXT_ID,
                  "the id of the next packet is %llu after the send failed, not %llu",
                  (unsigned long long)gconn->send_message_id, (unsigned long long)NEXT_ID);

    const GC_Message_Array_Entry *first = &gconn->send_array[gcc_get_array_index(NEXT_ID)];
    ck_assert_msg(first->time_added == 0 && first->data == nullptr, "the first fragment stayed in the send array");

    for (uint64_t id = FIRST_UNACKED; id < NEXT_ID; ++id) {
        const GC_Message_Array_Entry *entry = &gconn->send_array[gcc_get_array_index(id)];
        ck_assert_msg(entry->message_id == id && entry->time_added == 1 && entry->data != nullptr
                      && entry->data[0] == (uint8_t)id,
                      "packet %llu in the send array changed", (unsigned long long)id);
    }

    for (uint16_t i = 0; i < GCC_BUFFER_SIZE; ++i) {
        free(gconn->send_array[i].data);
    }

    free(gconn->send_array);
    free(gconn);
    free(chat);
    mono_time_free(mono_time);
    logger_kill(log);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    test_fragments_that_do_not_fit();

    return 0;
}
