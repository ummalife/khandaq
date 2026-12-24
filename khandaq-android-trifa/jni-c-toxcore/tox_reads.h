/*
 * KHANDAQ (task 48, docs/NETWORK.md rules 62 and 63): what jni-c-toxcore.c reads of toxcore that toxcore sizes in one
 * call and writes in another. Each call takes the instance's lock on its own, and between the two the tox thread's
 * tox_iterate or another thread's call may make the text, the list or the save longer: the second call then writes all
 * it has into a buffer the first one sized, past its end, on the stack for a text (a VLA) and on the heap for a list or
 * the save.
 *
 * A text goes into room for the most that toxcore keeps of it (TOX_MAX_NAME_LENGTH and the others, which toxcore
 * holds every text to, as it sets it, takes it from a peer and loads it), and is taken only when its size was the
 * same before and after the copy, at that size; else it is read again, TOX_READS reads at most.
 *
 * A list and the save are read by the calls of patches/apply_khandaq_bounded_reads.py, which count and write under
 * one lock and write only into room enough for all of it: a first call with no room says how much there is, and with
 * too little room a call says how much is needed and is asked again with that, TOX_READS reads with room at most.
 *
 * A read that does not settle within TOX_READS fails, with a line in the log, as toxcore's own failure fails it.
 * The includer includes <tox/tox.h> first: jni-c-toxcore.c, and the tests (test/tox_reads_test.c).
 */
#ifndef KHANDAQ_TOX_READS_H
#define KHANDAQ_TOX_READS_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define TOX_READS 3

/* jni-c-toxcore.c's log. */
void dbg(int level, const char *fmt, ...);

/*
 * What tox_text_read returns with no text: toxcore failed the size or the copy, or the text was not read, said in the
 * log: toxcore said more than it keeps, or the size never held.
 */
#define TOX_TEXT_NO_SIZE (-1)
#define TOX_TEXT_NO_COPY (-2)
#define TOX_TEXT_NOT_READ (-3)

/* A text of toxcore's: its size and its copy, for the instance and the numbers that name it. */
typedef struct Tox_Text
{
    const char *what;
    /* The text's size, or SIZE_MAX when toxcore fails it. */
    size_t (*size)(const Tox *tox, uint32_t a, uint32_t b);
    /* The copy of the text into text; false when toxcore fails it. */
    bool (*copy)(const Tox *tox, uint32_t a, uint32_t b, uint8_t *text);
} Tox_Text;

/*
 * The text into text, which has room bytes: its length, or one of the TOX_TEXT_ values. A text longer than room,
 * which toxcore never keeps, is not copied.
 */
static long tox_text_read(const Tox_Text *kind, const Tox *tox, uint32_t a, uint32_t b, uint8_t *text, size_t room)
{
    for (int i = 0; i < TOX_READS; i++)
    {
        const size_t before = kind->size(tox, a, b);
        if (before == SIZE_MAX)
        {
            return TOX_TEXT_NO_SIZE;
        }
        if (before > room)
        {
            dbg(0, "%s:ERROR:%d bytes, more than the %d toxcore keeps, not read", kind->what, (int)before, (int)room);
            return TOX_TEXT_NOT_READ;
        }
        memset(text, 0, room);
        if (!kind->copy(tox, a, b, text))
        {
            return TOX_TEXT_NO_COPY;
        }
        const size_t after = kind->size(tox, a, b);
        if (after == SIZE_MAX)
        {
            return TOX_TEXT_NO_SIZE;
        }
        if (after == before)
        {
            return (long)after;
        }
    }
    dbg(0, "%s:ERROR:its size changed in each of %d reads, not read", kind->what, TOX_READS);
    return TOX_TEXT_NOT_READ;
}

static size_t tox_text_self_name_size(const Tox *tox, uint32_t a, uint32_t b)
{
    (void)a;
    (void)b;
    return tox_self_get_name_size(tox);
}

static bool tox_text_self_name_copy(const Tox *tox, uint32_t a, uint32_t b, uint8_t *text)
{
    (void)a;
    (void)b;
    tox_self_get_name(tox, text);
    return true;
}

static const Tox_Text TOX_TEXT_SELF_NAME = {"tox_self_get_name", tox_text_self_name_size, tox_text_self_name_copy};

static size_t tox_text_self_status_size(const Tox *tox, uint32_t a, uint32_t b)
{
    (void)a;
    (void)b;
    return tox_self_get_status_message_size(tox);
}

static bool tox_text_self_status_copy(const Tox *tox, uint32_t a, uint32_t b, uint8_t *text)
{
    (void)a;
    (void)b;
    tox_self_get_status_message(tox, text);
    return true;
}

static const Tox_Text TOX_TEXT_SELF_STATUS = {"tox_self_get_status_message", tox_text_self_status_size,
                                              tox_text_self_status_copy};

static size_t tox_text_friend_name_size(const Tox *tox, uint32_t friend_number, uint32_t b)
{
    (void)b;
    Tox_Err_Friend_Query error;
    const size_t size = tox_friend_get_name_size(tox, friend_number, &error);
    return (error == TOX_ERR_FRIEND_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_friend_name_copy(const Tox *tox, uint32_t friend_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Friend_Query error;
    return tox_friend_get_name(tox, friend_number, text, &error) && (error == TOX_ERR_FRIEND_QUERY_OK);
}

static const Tox_Text TOX_TEXT_FRIEND_NAME = {"tox_friend_get_name", tox_text_friend_name_size,
                                              tox_text_friend_name_copy};

static size_t tox_text_friend_status_size(const Tox *tox, uint32_t friend_number, uint32_t b)
{
    (void)b;
    Tox_Err_Friend_Query error;
    const size_t size = tox_friend_get_status_message_size(tox, friend_number, &error);
    return (error == TOX_ERR_FRIEND_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_friend_status_copy(const Tox *tox, uint32_t friend_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Friend_Query error;
    return tox_friend_get_status_message(tox, friend_number, text, &error) && (error == TOX_ERR_FRIEND_QUERY_OK);
}

static const Tox_Text TOX_TEXT_FRIEND_STATUS = {"tox_friend_get_status_message", tox_text_friend_status_size,
                                                tox_text_friend_status_copy};

static size_t tox_text_conference_peer_name_size(const Tox *tox, uint32_t conference_number, uint32_t peer_number)
{
    Tox_Err_Conference_Peer_Query error;
    const size_t size = tox_conference_peer_get_name_size(tox, conference_number, peer_number, &error);
    return (error == TOX_ERR_CONFERENCE_PEER_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_conference_peer_name_copy(const Tox *tox, uint32_t conference_number, uint32_t peer_number,
                                               uint8_t *text)
{
    Tox_Err_Conference_Peer_Query error;
    return tox_conference_peer_get_name(tox, conference_number, peer_number, text, &error);
}

static const Tox_Text TOX_TEXT_CONFERENCE_PEER_NAME = {"tox_conference_peer_get_name",
                                                       tox_text_conference_peer_name_size,
                                                       tox_text_conference_peer_name_copy};

static size_t tox_text_conference_offline_peer_name_size(const Tox *tox, uint32_t conference_number,
                                                         uint32_t offline_peer_number)
{
    Tox_Err_Conference_Peer_Query error;
    const size_t size = tox_conference_offline_peer_get_name_size(tox, conference_number, offline_peer_number,
                                                                  &error);
    return (error == TOX_ERR_CONFERENCE_PEER_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_conference_offline_peer_name_copy(const Tox *tox, uint32_t conference_number,
                                                       uint32_t offline_peer_number, uint8_t *text)
{
    Tox_Err_Conference_Peer_Query error;
    return tox_conference_offline_peer_get_name(tox, conference_number, offline_peer_number, text, &error);
}

static const Tox_Text TOX_TEXT_CONFERENCE_OFFLINE_PEER_NAME = {"tox_conference_offline_peer_get_name",
                                                               tox_text_conference_offline_peer_name_size,
                                                               tox_text_conference_offline_peer_name_copy};

static size_t tox_text_conference_title_size(const Tox *tox, uint32_t conference_number, uint32_t b)
{
    (void)b;
    Tox_Err_Conference_Title error;
    const size_t size = tox_conference_get_title_size(tox, conference_number, &error);
    return (error == TOX_ERR_CONFERENCE_TITLE_OK) ? size : SIZE_MAX;
}

static bool tox_text_conference_title_copy(const Tox *tox, uint32_t conference_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Conference_Title error;
    return tox_conference_get_title(tox, conference_number, text, &error);
}

static const Tox_Text TOX_TEXT_CONFERENCE_TITLE = {"tox_conference_get_title", tox_text_conference_title_size,
                                                   tox_text_conference_title_copy};

static size_t tox_text_group_self_name_size(const Tox *tox, uint32_t group_number, uint32_t b)
{
    (void)b;
    Tox_Err_Group_Self_Query error;
    const size_t size = tox_group_self_get_name_size(tox, group_number, &error);
    return (error == TOX_ERR_GROUP_SELF_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_group_self_name_copy(const Tox *tox, uint32_t group_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Group_Self_Query error;
    return tox_group_self_get_name(tox, group_number, text, &error);
}

static const Tox_Text TOX_TEXT_GROUP_SELF_NAME = {"tox_group_self_get_name", tox_text_group_self_name_size,
                                                  tox_text_group_self_name_copy};

static size_t tox_text_group_peer_name_size(const Tox *tox, uint32_t group_number, uint32_t peer_id)
{
    Tox_Err_Group_Peer_Query error;
    const size_t size = tox_group_peer_get_name_size(tox, group_number, peer_id, &error);
    return (error == TOX_ERR_GROUP_PEER_QUERY_OK) ? size : SIZE_MAX;
}

static bool tox_text_group_peer_name_copy(const Tox *tox, uint32_t group_number, uint32_t peer_id, uint8_t *text)
{
    Tox_Err_Group_Peer_Query error;
    return tox_group_peer_get_name(tox, group_number, peer_id, text, &error);
}

static const Tox_Text TOX_TEXT_GROUP_PEER_NAME = {"tox_group_peer_get_name", tox_text_group_peer_name_size,
                                                  tox_text_group_peer_name_copy};

static size_t tox_text_group_name_size(const Tox *tox, uint32_t group_number, uint32_t b)
{
    (void)b;
    Tox_Err_Group_State_Queries error;
    const size_t size = tox_group_get_name_size(tox, group_number, &error);
    return (error == TOX_ERR_GROUP_STATE_QUERIES_OK) ? size : SIZE_MAX;
}

static bool tox_text_group_name_copy(const Tox *tox, uint32_t group_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Group_State_Queries error;
    return tox_group_get_name(tox, group_number, text, &error);
}

static const Tox_Text TOX_TEXT_GROUP_NAME = {"tox_group_get_name", tox_text_group_name_size, tox_text_group_name_copy};

static size_t tox_text_group_topic_size(const Tox *tox, uint32_t group_number, uint32_t b)
{
    (void)b;
    Tox_Err_Group_State_Queries error;
    const size_t size = tox_group_get_topic_size(tox, group_number, &error);
    return (error == TOX_ERR_GROUP_STATE_QUERIES_OK) ? size : SIZE_MAX;
}

static bool tox_text_group_topic_copy(const Tox *tox, uint32_t group_number, uint32_t b, uint8_t *text)
{
    (void)b;
    Tox_Err_Group_State_Queries error;
    return tox_group_get_topic(tox, group_number, text, &error);
}

static const Tox_Text TOX_TEXT_GROUP_TOPIC = {"tox_group_get_topic", tox_text_group_topic_size,
                                              tox_text_group_topic_copy};

/* A list of toxcore's by its bounded call: how many there are, written into list only when they fit capacity. */
typedef struct Tox_List
{
    const char *what;
    /* false when toxcore fails it */
    bool (*read)(const Tox *tox, uint32_t a, uint32_t *list, uint32_t capacity, uint32_t *count);
} Tox_List;

/*
 * The list in a buffer of its own (calloc, to free), *count long: NULL, said in the log unless toxcore failed it, when
 * it does not settle within TOX_READS reads with room, or there is no memory.
 */
static uint32_t *tox_list_read(const Tox_List *kind, const Tox *tox, uint32_t a, uint32_t *count)
{
    uint32_t needed = 0;
    if (!kind->read(tox, a, NULL, 0, &needed))
    {
        return NULL;
    }
    for (int i = 0; i < TOX_READS; i++)
    {
        const uint32_t capacity = needed;
        uint32_t *list = calloc((capacity > 0) ? capacity : 1, sizeof(uint32_t));
        if (list == NULL)
        {
            dbg(0, "%s:ERROR:no memory for %d entries", kind->what, (int)capacity);
            return NULL;
        }
        if (!kind->read(tox, a, list, capacity, &needed))
        {
            free(list);
            return NULL;
        }
        if (needed <= capacity)
        {
            *count = needed;
            return list;
        }
        free(list);
    }
    dbg(0, "%s:ERROR:it grew in each of %d reads, not read", kind->what, TOX_READS);
    return NULL;
}

static bool tox_list_group_peers(const Tox *tox, uint32_t group_number, uint32_t *list, uint32_t capacity,
                                 uint32_t *count)
{
    Tox_Err_Group_Peer_Query error;
    *count = tox_khandaq_group_get_peerlist_bounded(tox, group_number, list, capacity, &error);
    return error == TOX_ERR_GROUP_PEER_QUERY_OK;
}

static const Tox_List TOX_LIST_GROUP_PEERS = {"tox_group_get_peerlist", tox_list_group_peers};

static bool tox_list_groups(const Tox *tox, uint32_t a, uint32_t *list, uint32_t capacity, uint32_t *count)
{
    (void)a;
    *count = tox_khandaq_group_get_grouplist_bounded(tox, list, capacity);
    return true;
}

static const Tox_List TOX_LIST_GROUPS = {"tox_group_get_grouplist", tox_list_groups};

static bool tox_list_friends(const Tox *tox, uint32_t a, uint32_t *list, uint32_t capacity, uint32_t *count)
{
    (void)a;
    const size_t friends = tox_khandaq_self_get_friend_list_bounded(tox, list, capacity);
    if (friends > UINT32_MAX)
    {
        return false;
    }
    *count = (uint32_t)friends;
    return true;
}

static const Tox_List TOX_LIST_FRIENDS = {"tox_self_get_friend_list", tox_list_friends};

static bool tox_list_conferences(const Tox *tox, uint32_t a, uint32_t *list, uint32_t capacity, uint32_t *count)
{
    (void)a;
    const size_t conferences = tox_khandaq_conference_get_chatlist_bounded(tox, list, capacity);
    if (conferences > UINT32_MAX)
    {
        return false;
    }
    *count = (uint32_t)conferences;
    return true;
}

static const Tox_List TOX_LIST_CONFERENCES = {"tox_conference_get_chatlist", tox_list_conferences};

/*
 * The save in a buffer of its own (calloc), *size long in *allocated bytes, both for savedata_plaintext_free: NULL,
 * said in the log, when toxcore says the save is empty, at its size or at its write, when it does not settle within
 * TOX_READS reads with room, or with no memory. An empty save is never handed on: written, it would be no profile.
 */
static uint8_t *tox_savedata_read(const Tox *tox, size_t *size, size_t *allocated)
{
    size_t needed = tox_khandaq_get_savedata_bounded(tox, NULL, 0);
    for (int i = 0; i < TOX_READS && needed > 0; i++)
    {
        const size_t capacity = needed;
        uint8_t *savedata = calloc(1, capacity);
        if (savedata == NULL)
        {
            dbg(0, "tox_get_savedata:ERROR:no memory for %d bytes", (int)capacity);
            return NULL;
        }
        needed = tox_khandaq_get_savedata_bounded(tox, savedata, capacity);
        if (needed > 0 && needed <= capacity)
        {
            *size = needed;
            *allocated = capacity;
            return savedata;
        }
        /* Too little room, or no save: nothing was written into it. */
        free(savedata);
    }
    if (needed < 1)
    {
        dbg(0, "tox_get_savedata:ERROR:the save is empty, not read");
    }
    else
    {
        dbg(0, "tox_get_savedata:ERROR:the save grew in each of %d reads, not read", TOX_READS);
    }
    return NULL;
}

#endif
