/*
 * The rules of community_moderation.h against tools/groups/group_moderation_vectors.json and
 * tools/group-contacts/member_proof_vectors.json, every family of them that is the founder's; build.sh
 * runs it with the files where the repository keeps them.
 *
 *     community-moderation-test <group_moderation_vectors.json> <member_proof_vectors.json>
 *
 * A family of a file that is neither run here nor named as the apps' or the clients' fails the run, so
 * that none is skipped by accident. The apps' families of the first file (what a purge takes from the
 * messages, history, our own device removed, the sheet, the member menu, the row Banned and the
 * founder's items) are about messages and screens, which the founder does not have. The clients'
 * families of the second (claims and their cards, the answers to a claim, the asking of a claim, the
 * quiet day, the offers again, what is shown, and the invitation of its section 13) are about claims,
 * which the founder does not make: it asks its admins (rule 47) and answers about its own key. The
 * family "own" is the founder's cases that the first file leaves out.
 *
 * The files are read by the small strict JSON reader below: no library for it.
 */

#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "community_moderation.h"

/* ---------------------------------------------------------------------------------------------- */
/* a small strict JSON reader                                                                      */
/* ---------------------------------------------------------------------------------------------- */

typedef enum { J_NULL, J_BOOL, J_NUMBER, J_STRING, J_ARRAY, J_OBJECT } J_Type;

typedef struct J J;
struct J {
    J_Type type;
    bool boolean;
    char *text;   /* a string, or a number as it is written */
    size_t count; /* the items of an array or an object */
    J *items;
    char **keys; /* an object's, one for each item */
};

typedef struct {
    const char *p;
    const char *end;
    int depth;
} J_Parser;

#define J_MAX_DEPTH 64

static void *j_alloc(size_t size)
{
    void *p = calloc(1, size ? size : 1);
    if (!p) {
        fprintf(stderr, "out of memory\n");
        exit(2);
    }
    return p;
}

static void *j_grow(void *p, size_t size)
{
    void *grown = realloc(p, size);
    if (!grown) {
        fprintf(stderr, "out of memory\n");
        exit(2);
    }
    return grown;
}

static void j_free(J *v)
{
    for (size_t i = 0; i < v->count; i++) {
        j_free(&v->items[i]);
        if (v->keys) {
            free(v->keys[i]);
        }
    }
    free(v->items);
    free(v->keys);
    free(v->text);
}

static void j_space(J_Parser *ps)
{
    while (ps->p < ps->end && (*ps->p == ' ' || *ps->p == '\t' || *ps->p == '\n' || *ps->p == '\r')) {
        ps->p++;
    }
}

static bool j_literal(J_Parser *ps, const char *word)
{
    const size_t n = strlen(word);
    if ((size_t)(ps->end - ps->p) < n || memcmp(ps->p, word, n) != 0) {
        return false;
    }
    ps->p += n;
    return true;
}

static long j_hex4(const char *p)
{
    long v = 0;
    for (int i = 0; i < 4; i++) {
        const int d = hex_value(p[i]);
        if (d < 0) {
            return -1;
        }
        v = v << 4 | d;
    }
    return v;
}

static size_t j_utf8(long cp, char *out)
{
    if (cp < 0x80) {
        out[0] = (char)cp;
        return 1;
    }
    if (cp < 0x800) {
        out[0] = (char)(0xC0 | (cp >> 6));
        out[1] = (char)(0x80 | (cp & 0x3F));
        return 2;
    }
    if (cp < 0x10000) {
        out[0] = (char)(0xE0 | (cp >> 12));
        out[1] = (char)(0x80 | ((cp >> 6) & 0x3F));
        out[2] = (char)(0x80 | (cp & 0x3F));
        return 3;
    }
    out[0] = (char)(0xF0 | (cp >> 18));
    out[1] = (char)(0x80 | ((cp >> 12) & 0x3F));
    out[2] = (char)(0x80 | ((cp >> 6) & 0x3F));
    out[3] = (char)(0x80 | (cp & 0x3F));
    return 4;
}

/* A string: its characters as UTF-8, with every escape of JSON. A control character, a lone surrogate
 * and U+0000 are refused. */
static bool j_string(J_Parser *ps, char **out)
{
    if (ps->p >= ps->end || *ps->p != '"') {
        return false;
    }
    ps->p++;
    /* Where it ends first: no escape makes a string longer than it is written. */
    const char *close = ps->p;
    while (close < ps->end && *close != '"') {
        close += *close == '\\' && close + 1 < ps->end ? 2 : 1;
    }
    if (close >= ps->end) {
        return false;
    }
    char *buf = j_alloc((size_t)(close - ps->p) + 1);
    size_t n = 0;
    while (ps->p < close) {
        const unsigned char c = (unsigned char)*ps->p++;
        if (c < 0x20) {
            goto refused;
        }
        if (c != '\\') {
            buf[n++] = (char)c;
            continue;
        }
        const char e = *ps->p++;
        switch (e) {
            case '"': buf[n++] = '"'; break;
            case '\\': buf[n++] = '\\'; break;
            case '/': buf[n++] = '/'; break;
            case 'b': buf[n++] = '\b'; break;
            case 'f': buf[n++] = '\f'; break;
            case 'n': buf[n++] = '\n'; break;
            case 'r': buf[n++] = '\r'; break;
            case 't': buf[n++] = '\t'; break;
            case 'u': {
                if (close - ps->p < 4) {
                    goto refused;
                }
                long cp = j_hex4(ps->p);
                ps->p += 4;
                if (cp <= 0 || (cp >= 0xDC00 && cp <= 0xDFFF)) {
                    goto refused;
                }
                if (cp >= 0xD800 && cp <= 0xDBFF) {
                    if (close - ps->p < 6 || ps->p[0] != '\\' || ps->p[1] != 'u') {
                        goto refused;
                    }
                    const long low = j_hex4(ps->p + 2);
                    if (low < 0xDC00 || low > 0xDFFF) {
                        goto refused;
                    }
                    ps->p += 6;
                    cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                }
                n += j_utf8(cp, buf + n);
                break;
            }
            default:
                goto refused;
        }
    }
    ps->p = close + 1;
    buf[n] = '\0';
    *out = buf;
    return true;
refused:
    free(buf);
    return false;
}

static bool j_digits(J_Parser *ps)
{
    const char *start = ps->p;
    while (ps->p < ps->end && *ps->p >= '0' && *ps->p <= '9') {
        ps->p++;
    }
    return ps->p > start;
}

/* A number as JSON writes it, kept as its text. */
static bool j_number(J_Parser *ps, J *out)
{
    const char *start = ps->p;
    if (ps->p < ps->end && *ps->p == '-') {
        ps->p++;
    }
    if (ps->p < ps->end && *ps->p == '0') {
        ps->p++;
    } else if (!j_digits(ps)) {
        return false;
    }
    if (ps->p < ps->end && *ps->p == '.') {
        ps->p++;
        if (!j_digits(ps)) {
            return false;
        }
    }
    if (ps->p < ps->end && (*ps->p == 'e' || *ps->p == 'E')) {
        ps->p++;
        if (ps->p < ps->end && (*ps->p == '+' || *ps->p == '-')) {
            ps->p++;
        }
        if (!j_digits(ps)) {
            return false;
        }
    }
    const size_t n = (size_t)(ps->p - start);
    out->type = J_NUMBER;
    out->text = j_alloc(n + 1);
    memcpy(out->text, start, n);
    return true;
}

static bool j_value(J_Parser *ps, J *out);

/* The items of an array, or of an object with its keys, up to the closing bracket. */
static bool j_items(J_Parser *ps, J *out, char closing)
{
    size_t cap = 0;
    ps->p++;
    j_space(ps);
    if (ps->p < ps->end && *ps->p == closing) {
        ps->p++;
        return true;
    }
    for (;;) {
        if (out->count == cap) {
            cap = cap ? 2 * cap : 8;
            out->items = j_grow(out->items, cap * sizeof *out->items);
            if (out->type == J_OBJECT) {
                out->keys = j_grow(out->keys, cap * sizeof *out->keys);
            }
        }
        J *item = &out->items[out->count];
        memset(item, 0, sizeof *item);
        if (out->type == J_OBJECT) {
            char *key = NULL;
            j_space(ps);
            if (!j_string(ps, &key)) {
                return false;
            }
            for (size_t i = 0; i < out->count; i++) {
                if (strcmp(out->keys[i], key) == 0) {
                    free(key);
                    return false; /* a key twice */
                }
            }
            j_space(ps);
            if (ps->p >= ps->end || *ps->p != ':') {
                free(key);
                return false;
            }
            ps->p++;
            out->keys[out->count] = key;
        }
        /* Counted before it is read, so that j_free frees what a failed read left. */
        out->count++;
        if (!j_value(ps, item)) {
            return false;
        }
        j_space(ps);
        if (ps->p < ps->end && *ps->p == ',') {
            ps->p++;
            continue;
        }
        if (ps->p < ps->end && *ps->p == closing) {
            ps->p++;
            return true;
        }
        return false;
    }
}

static bool j_value(J_Parser *ps, J *out)
{
    j_space(ps);
    if (ps->p >= ps->end || ps->depth >= J_MAX_DEPTH) {
        return false;
    }
    ps->depth++;
    bool ok;
    switch (*ps->p) {
        case '{': out->type = J_OBJECT; ok = j_items(ps, out, '}'); break;
        case '[': out->type = J_ARRAY; ok = j_items(ps, out, ']'); break;
        case '"': out->type = J_STRING; ok = j_string(ps, &out->text); break;
        case 't': out->type = J_BOOL; out->boolean = true; ok = j_literal(ps, "true"); break;
        case 'f': out->type = J_BOOL; ok = j_literal(ps, "false"); break;
        case 'n': out->type = J_NULL; ok = j_literal(ps, "null"); break;
        default: ok = j_number(ps, out); break;
    }
    ps->depth--;
    return ok;
}

/* The whole text as one value, nothing but white space after it. */
static bool j_parse(const char *text, size_t len, J *out)
{
    J_Parser ps = {text, text + len, 0};
    memset(out, 0, sizeof *out);
    if (!j_value(&ps, out)) {
        return false;
    }
    j_space(&ps);
    return ps.p == ps.end;
}

static const J *j_get(const J *obj, const char *key)
{
    if (!obj || obj->type != J_OBJECT) {
        return NULL;
    }
    for (size_t i = 0; i < obj->count; i++) {
        if (strcmp(obj->keys[i], key) == 0) {
            return &obj->items[i];
        }
    }
    return NULL;
}

static const J *j_at(const J *arr, size_t i)
{
    return arr && arr->type == J_ARRAY && i < arr->count ? &arr->items[i] : NULL;
}

static size_t j_len(const J *v)
{
    return v && (v->type == J_ARRAY || v->type == J_OBJECT) ? v->count : 0;
}

static const char *j_str(const J *v)
{
    return v && v->type == J_STRING ? v->text : NULL;
}

static bool j_is(const J *v, const char *s)
{
    return j_str(v) && strcmp(j_str(v), s) == 0;
}

static bool j_is_null(const J *v)
{
    return !v || v->type == J_NULL;
}

static bool j_true(const J *v)
{
    return v && v->type == J_BOOL && v->boolean;
}

/* An integer of JSON that fits in 64 bits, unsigned or signed. */
static bool j_u64(const J *v, uint64_t *out)
{
    if (!v || v->type != J_NUMBER || v->text[0] == '-' || strpbrk(v->text, ".eE")) {
        return false;
    }
    uint64_t n = 0;
    for (const char *c = v->text; *c; c++) {
        const unsigned d = (unsigned)(*c - '0');
        if (n > (UINT64_MAX - d) / 10) {
            return false;
        }
        n = n * 10 + d;
    }
    *out = n;
    return true;
}

static bool j_i64(const J *v, int64_t *out)
{
    if (!v || v->type != J_NUMBER || strpbrk(v->text, ".eE")) {
        return false;
    }
    const bool negative = v->text[0] == '-';
    const uint64_t limit = negative ? (uint64_t)INT64_MAX + 1 : (uint64_t)INT64_MAX;
    uint64_t n = 0;
    for (const char *c = v->text + (negative ? 1 : 0); *c; c++) {
        const unsigned d = (unsigned)(*c - '0');
        if (n > (limit - d) / 10) {
            return false;
        }
        n = n * 10 + d;
    }
    *out = negative ? (n == (uint64_t)INT64_MAX + 1 ? INT64_MIN : -(int64_t)n) : (int64_t)n;
    return true;
}

static uint64_t j_u64_or(const J *v, uint64_t otherwise)
{
    uint64_t n;
    return j_u64(v, &n) ? n : otherwise;
}

/* ---------------------------------------------------------------------------------------------- */
/* the cases                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

static uint64_t g_now; /* constants.now: the second the cases are written at */
static const char *g_family;
static const char *g_case;
static bool g_case_failed;
static int g_family_cases;
static int g_family_failed;
static char g_family_first[320];
static int g_failed_families;
static int g_total_cases;
static int g_total_failed;

static void fail(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void fail(const char *fmt, ...)
{
    if (!g_case_failed && g_family_failed == 0) {
        char what[240];
        va_list ap;
        va_start(ap, fmt);
        vsnprintf(what, sizeof what, fmt, ap);
        va_end(ap);
        snprintf(g_family_first, sizeof g_family_first, "%s: %s", g_case ? g_case : "?", what);
    }
    g_case_failed = true;
}

#define EXPECT(cond, ...)      \
    do {                       \
        if (!(cond)) {         \
            fail(__VA_ARGS__); \
        }                      \
    } while (0)

static void family_begin(const char *name)
{
    g_family = name;
    g_family_cases = 0;
    g_family_failed = 0;
    g_family_first[0] = '\0';
}

static void case_begin(const J *c)
{
    g_case = j_str(j_get(c, "id"));
    g_case_failed = false;
}

static void case_end(void)
{
    g_family_cases++;
    if (g_case_failed) {
        g_family_failed++;
    }
}

static void family_end(void)
{
    printf("%-10s %3d cases, %3d failed%s%s\n", g_family, g_family_cases, g_family_failed,
           g_family_failed ? "; first: " : "", g_family_failed ? g_family_first : "");
    g_total_cases += g_family_cases;
    g_total_failed += g_family_failed;
    if (g_family_failed) {
        g_failed_families++;
    }
}

/* Bytes from hex of exactly 2 * len digits. */
static bool hex_exact(const char *hex, uint8_t *out, size_t len)
{
    return hex && strlen(hex) == 2 * len && hex_to_bin(hex, out, len);
}

/* Bytes from hex of any even length into a buffer of cap: how many, or -1. */
static long hex_any(const char *hex, uint8_t *out, size_t cap)
{
    if (!hex) {
        return -1;
    }
    const size_t n = strlen(hex);
    if (n % 2 || n / 2 > cap || !hex_to_bin(hex, out, n / 2)) {
        return -1;
    }
    return (long)(n / 2);
}

/* The bytes as the file writes them: upper-case hex. */
static bool hex_equals(const uint8_t *bytes, size_t len, const char *hex)
{
    char *mine = j_alloc(2 * len + 1);
    bin_to_hex(bytes, len, mine);
    const bool same = hex && strcmp(mine, hex) == 0;
    free(mine);
    return same;
}

static bool entry_from_hex(const char *hex, Mod_Entry *e)
{
    return hex_exact(hex, e->raw, MOD_ENTRY_SIZE);
}

/* A role as the file names it; "unknown", "left" and null are no role. */
static int role_of(const char *name)
{
    if (!name) return MOD_ROLE_NONE;
    if (strcmp(name, "founder") == 0) return MOD_ROLE_FOUNDER;
    if (strcmp(name, "moderator") == 0) return MOD_ROLE_MODERATOR;
    if (strcmp(name, "user") == 0) return MOD_ROLE_USER;
    if (strcmp(name, "observer") == 0) return MOD_ROLE_OBSERVER;
    return MOD_ROLE_NONE;
}

static const char *kind_name(uint8_t kind)
{
    switch (kind) {
        case MOD_BAN: return "ban";
        case MOD_UNBAN: return "unban";
        case MOD_PURGE: return "purge";
        case MOD_DELETION: return "deletion";
    }
    return "?";
}

static int kind_of(const char *name)
{
    for (uint8_t k = MOD_BAN; k <= MOD_DELETION; k++) {
        if (name && strcmp(name, kind_name(k)) == 0) {
            return k;
        }
    }
    return -1;
}

static const char *offer_name(Mod_Offer offer)
{
    switch (offer) {
        case MOD_OFFER_TAKEN: return "taken";
        case MOD_OFFER_SAME: return "same";
        case MOD_OFFER_OLDER: return "older";
        case MOD_OFFER_LIMIT: return "limit";
    }
    return "?";
}

static const char *take_name(Mod_Take_Outcome outcome)
{
    switch (outcome) {
        case MOD_TAKE_TAKEN: return "taken";
        case MOD_TAKE_SAME: return "same";
        case MOD_TAKE_OLDER: return "older";
        case MOD_TAKE_LIMIT: return "limit";
        case MOD_TAKE_DROPPED: return "dropped";
        case MOD_TAKE_PASSED_OVER: return "passedOver";
    }
    return "?";
}

static const struct {
    uint8_t value;
    const char *name;
} RESULT_NAMES[] = {
    {MOD_RESULT_DONE, "done"},       {MOD_RESULT_NOT_IN_GROUP, "notInGroup"}, {MOD_RESULT_NOT_ALLOWED, "notAllowed"},
    {MOD_RESULT_ALREADY, "already"}, {MOD_RESULT_REFUSED, "refused"},         {MOD_RESULT_NOT_ADMIN, "notAdmin"},
    {MOD_RESULT_TOO_MANY, "tooMany"},
};

static const char *result_name(uint8_t value)
{
    for (size_t i = 0; i < sizeof RESULT_NAMES / sizeof RESULT_NAMES[0]; i++) {
        if (RESULT_NAMES[i].value == value) {
            return RESULT_NAMES[i].name;
        }
    }
    return "?";
}

/* A store given these entries, each offered as it comes. */
static Mod_Store *store_of(const J *held)
{
    Mod_Store *store = j_alloc(sizeof *store);
    mod_store_init(store);
    for (size_t i = 0; i < j_len(held); i++) {
        Mod_Entry e;
        Mod_Entry gone;
        bool has_gone;
        if (!entry_from_hex(j_str(j_at(held, i)), &e)) {
            fail("held entry %zu does not read", i);
            continue;
        }
        mod_store_offer(store, &e, &gone, &has_gone);
    }
    return store;
}

/* The key of entry idx of a fill: the two bytes of idx, big-endian, sixteen times. */
static void fill_key(unsigned idx, uint8_t key[KEY_SIZE])
{
    for (int i = 0; i < KEY_SIZE; i += 2) {
        key[i] = (uint8_t)(idx >> 8);
        key[i + 1] = (uint8_t)idx;
    }
}

/* Entry idx (from 1) of a fill of the file: its kind, its key, at atFrom + atStep * idx, and for a
 * deletion the text anchor of message idx. */
static void fill_entry(uint8_t kind, unsigned idx, uint64_t at_from, uint64_t at_step, Mod_Entry *e)
{
    uint8_t key[KEY_SIZE];
    fill_key(idx, key);
    if (kind == MOD_DELETION) {
        uint8_t anchor[MOD_ANCHOR_SIZE] = {0};
        put_u32_be(anchor, idx);
        mod_entry_make(e, kind, key, at_from + at_step * idx, MOD_ANCHOR_TEXT, anchor);
    } else {
        mod_entry_make(e, kind, key, at_from + at_step * idx, MOD_ANCHOR_NONE, NULL);
    }
}

/* A peer or a state of a case, named by a short word: the word's bytes, then zeros. */
static void name_bytes(const char *word, uint8_t *out, size_t len)
{
    memset(out, 0, len);
    if (word) {
        const size_t n = strlen(word);
        memcpy(out, word, n < len ? n : len);
    }
}

static void check_entries_read(const J *expect, Mod_Read reason, const Mod_Entries_Read *seen)
{
    EXPECT(reason == MOD_READ_OK, "dropped: %s", mod_read_name(reason));
    if (reason != MOD_READ_OK) {
        return;
    }
    EXPECT(seen->change == j_true(j_get(expect, "change")), "the bit of a change");
    EXPECT(seen->last == j_true(j_get(expect, "last")), "the bit of the last");
    const J *entries = j_get(expect, "entries");
    EXPECT(seen->count == j_len(entries), "%zu entries, not %zu", seen->count, j_len(entries));
    for (size_t i = 0; i < seen->count && i < j_len(entries); i++) {
        const J *x = j_at(entries, i);
        const char *passed = j_str(j_get(x, "passedOver"));
        if (passed) {
            EXPECT(seen->passed[i] != MOD_READ_OK && strcmp(mod_read_name(seen->passed[i]), passed) == 0,
                   "entry %zu passed over for %s, not %s", i, mod_read_name(seen->passed[i]), passed);
            continue;
        }
        const Mod_Entry *e = &seen->entries[i];
        EXPECT(seen->passed[i] == MOD_READ_OK, "entry %zu passed over for %s", i, mod_read_name(seen->passed[i]));
        EXPECT(j_is(j_get(x, "kind"), kind_name(mod_entry_kind(e))), "entry %zu kind", i);
        EXPECT(hex_equals(mod_entry_key(e), KEY_SIZE, j_str(j_get(x, "key"))), "entry %zu key", i);
        EXPECT(mod_entry_at(e) == j_u64_or(j_get(x, "at"), 0), "entry %zu at", i);
        EXPECT((uint64_t)mod_entry_anchor_kind(e) == j_u64_or(j_get(x, "anchorKind"), 99), "entry %zu anchor kind", i);
        EXPECT(hex_equals(mod_entry_anchor(e), MOD_ANCHOR_SIZE, j_str(j_get(x, "anchor"))), "entry %zu anchor", i);
    }
}

static void check_state_read(const J *expect, Mod_Read reason, const Mod_State *seen)
{
    EXPECT(reason == MOD_READ_OK, "dropped: %s", mod_read_name(reason));
    if (reason != MOD_READ_OK) {
        return;
    }
    const char *kind = seen->kind == MOD_STATE_STATE ? "state" : seen->kind == MOD_STATE_ASK ? "ask" : "?";
    EXPECT(j_is(j_get(expect, "kind"), kind), "kind %s", kind);
    EXPECT((uint64_t)seen->count == j_u64_or(j_get(expect, "count"), 0x10000), "count %u", (unsigned)seen->count);
    EXPECT(hex_equals(seen->digest, MOD_DIGEST_SIZE, j_str(j_get(expect, "digest"))), "digest");
}

static void check_proof_read(const J *expect, Mod_Read reason, const Mod_Proof *seen)
{
    EXPECT(reason == MOD_READ_OK, "dropped: %s", mod_read_name(reason));
    if (reason != MOD_READ_OK) {
        return;
    }
    const J *why = j_get(expect, "why");
    if (j_is(why, "word")) {
        EXPECT(seen->why == MOD_WHY_WORD, "why %u", (unsigned)seen->why);
        EXPECT(hex_equals(seen->chat_id, KEY_SIZE, j_str(j_get(expect, "chatId"))), "chat id");
        EXPECT((uint64_t)seen->admin == j_u64_or(j_get(expect, "admin"), 99), "admin");
    } else if (j_is(why, "roleAsk")) {
        EXPECT(seen->why == MOD_WHY_ROLE, "why %u", (unsigned)seen->why);
        EXPECT(hex_equals(seen->chat_id, KEY_SIZE, j_str(j_get(expect, "chatId"))), "chat id");
        EXPECT(hex_equals(seen->member, KEY_SIZE, j_str(j_get(expect, "member"))), "member");
        EXPECT((uint64_t)seen->role == j_u64_or(j_get(expect, "role"), 999), "role");
        EXPECT((uint64_t)seen->nonce == j_u64_or(j_get(expect, "nonce"), UINT64_MAX), "nonce");
    } else if (j_is(why, "result")) {
        EXPECT(seen->why == MOD_WHY_RESULT, "why %u", (unsigned)seen->why);
        EXPECT((uint64_t)seen->nonce == j_u64_or(j_get(expect, "nonce"), UINT64_MAX), "nonce");
        EXPECT((uint64_t)seen->value == j_u64_or(j_get(expect, "value"), 999), "value");
        EXPECT(j_is(j_get(expect, "result"), result_name(seen->result)), "result %s", result_name(seen->result));
    } else {
        fail("why %s", j_str(why) ? j_str(why) : "?");
    }
}

/* ---- the families ---- */

static void run_constants(const J *c)
{
    family_begin("constants");
    g_case = "constants";
    g_case_failed = false;
    static const struct {
        const char *name;
        uint64_t value;
    } numbers[] = {
        {"version", MOD_VERSION},
        {"headSize", MOD_HEAD_SIZE},
        {"entrySize", MOD_ENTRY_SIZE},
        {"entriesPerPacket", MOD_ENTRIES_PER_PACKET},
        {"stateSize", MOD_STATE_SIZE},
        {"flagChange", MOD_FLAG_CHANGE},
        {"flagLast", MOD_FLAG_LAST},
        {"clockSlackSeconds", MOD_CLOCK_SLACK_SECONDS},
        {"limitRegisters", MOD_LIMIT_REGISTERS},
        {"limitDeletions", MOD_LIMIT_DELETIONS},
        {"joinDelaySeconds", MOD_JOIN_DELAY_SECONDS},
        {"joinJitterSeconds", MOD_JOIN_JITTER_SECONDS},
        {"askWaitSeconds", MOD_ASK_WAIT_SECONDS},
        {"asksPerJoin", MOD_ASKS_PER_JOIN},
        {"answerPeerSeconds", MOD_ANSWER_PEER_SECONDS},
        {"answersPerMinute", MOD_ANSWERS_PER_MINUTE},
        {"founderAnswersPerMinute", MOD_FOUNDER_ANSWERS_PER_MINUTE},
        {"founderRemoveSeconds", MOD_FOUNDER_REMOVE_SECONDS},
        {"removeDelaySeconds", MOD_REMOVE_DELAY_SECONDS},
        {"removeJitterSeconds", MOD_REMOVE_JITTER_SECONDS},
        {"questionSeconds", MOD_QUESTION_SECONDS},
        {"wordCheckSeconds", MOD_WORD_CHECK_SECONDS},
        {"roleAnswerSeconds", MOD_ROLE_ANSWER_SECONDS},
        {"roleAsksPerMinute", MOD_ROLE_ASKS_PER_MINUTE},
    };
    /* The other constants checked below; resultWords are the apps' words. */
    static const char *const others[] = {"magic",    "packets", "kinds",       "anchorKinds", "stateKinds",
                                         "digestLabel", "emptyDigest", "proofPrefix", "whys", "whySizes",
                                         "toxRoles", "results", "resultWords", "now"};
    for (size_t i = 0; i < j_len(c); i++) {
        const char *key = c->keys[i];
        bool known = false;
        for (size_t k = 0; k < sizeof numbers / sizeof numbers[0] && !known; k++) {
            known = strcmp(numbers[k].name, key) == 0;
        }
        for (size_t k = 0; k < sizeof others / sizeof others[0] && !known; k++) {
            known = strcmp(others[k], key) == 0;
        }
        EXPECT(known, "a constant not checked here: %s", key);
    }
    for (size_t k = 0; k < sizeof numbers / sizeof numbers[0]; k++) {
        uint64_t v;
        EXPECT(j_u64(j_get(c, numbers[k].name), &v) && v == numbers[k].value, "%s", numbers[k].name);
    }
    const uint8_t magic[] = {MOD_MAGIC_BYTES};
    EXPECT(sizeof magic == MOD_MAGIC_SIZE && hex_equals(magic, sizeof magic, j_str(j_get(c, "magic"))), "magic");
    const J *packets = j_get(c, "packets");
    EXPECT(j_len(packets) == 2 && j_u64_or(j_get(packets, "entries"), 0) == MOD_PKT_ENTRIES &&
               j_u64_or(j_get(packets, "state"), 0) == MOD_PKT_STATE,
           "packets");
    const J *kinds = j_get(c, "kinds");
    EXPECT(j_len(kinds) == 4, "four kinds");
    for (uint8_t k = MOD_BAN; k <= MOD_DELETION; k++) {
        EXPECT(j_u64_or(j_get(kinds, kind_name(k)), 0) == k, "kinds.%s", kind_name(k));
    }
    const J *anchors = j_get(c, "anchorKinds");
    EXPECT(j_len(anchors) == 3 && j_u64_or(j_get(anchors, "none"), 9) == MOD_ANCHOR_NONE &&
               j_u64_or(j_get(anchors, "text"), 9) == MOD_ANCHOR_TEXT &&
               j_u64_or(j_get(anchors, "file"), 9) == MOD_ANCHOR_FILE,
           "anchorKinds");
    const J *states = j_get(c, "stateKinds");
    EXPECT(j_len(states) == 2 && j_u64_or(j_get(states, "state"), 9) == MOD_STATE_STATE &&
               j_u64_or(j_get(states, "ask"), 9) == MOD_STATE_ASK,
           "stateKinds");
    EXPECT(j_is(j_get(c, "digestLabel"), MOD_DIGEST_LABEL), "digestLabel");
    uint8_t empty[MOD_DIGEST_SIZE];
    mod_digest(NULL, 0, empty);
    EXPECT(hex_equals(empty, sizeof empty, j_str(j_get(c, "emptyDigest"))), "emptyDigest");
    const uint8_t prefix[] = {MOD_PROOF_PREFIX_BYTES};
    EXPECT(sizeof prefix == MOD_PROOF_PREFIX_SIZE && hex_equals(prefix, sizeof prefix, j_str(j_get(c, "proofPrefix"))),
           "proofPrefix");
    const J *whys = j_get(c, "whys");
    EXPECT(j_len(whys) == 3 && j_u64_or(j_get(whys, "word"), 0) == MOD_WHY_WORD &&
               j_u64_or(j_get(whys, "roleAsk"), 0) == MOD_WHY_ROLE &&
               j_u64_or(j_get(whys, "result"), 0) == MOD_WHY_RESULT,
           "whys");
    const J *sizes = j_get(c, "whySizes");
    EXPECT(j_len(sizes) == 3 && j_u64_or(j_get(sizes, "word"), 0) == MOD_WORD_SIZE &&
               j_u64_or(j_get(sizes, "roleAsk"), 0) == MOD_ROLE_ASK_SIZE &&
               j_u64_or(j_get(sizes, "result"), 0) == MOD_RESULT_SIZE,
           "whySizes");
    const J *roles = j_get(c, "toxRoles");
    EXPECT(j_len(roles) == 4 && j_u64_or(j_get(roles, "founder"), 9) == MOD_ROLE_FOUNDER &&
               j_u64_or(j_get(roles, "moderator"), 9) == MOD_ROLE_MODERATOR &&
               j_u64_or(j_get(roles, "user"), 9) == MOD_ROLE_USER &&
               j_u64_or(j_get(roles, "observer"), 9) == MOD_ROLE_OBSERVER,
           "toxRoles");
    const J *results = j_get(c, "results");
    EXPECT(j_len(results) == sizeof RESULT_NAMES / sizeof RESULT_NAMES[0], "results");
    for (size_t i = 0; i < j_len(results); i++) {
        uint8_t value;
        EXPECT(hex_exact(results->keys[i], &value, 1) && j_is(&results->items[i], result_name(value)), "results.%s",
               results->keys[i]);
    }
    case_end();
    family_end();
}

static void run_packets(const J *cases)
{
    family_begin("packets");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const J *fields = j_get(c, "fields");
        const J *expect = j_get(c, "read");
        const char *hex = j_str(j_get(c, "hex"));
        const uint64_t size = j_u64_or(j_get(c, "size"), 0);
        uint8_t out[MOD_ENTRIES_PACKET_MAX];
        size_t n = 0;
        if (j_get(fields, "entries")) {
            const J *entries = j_get(fields, "entries");
            Mod_Entry list[MOD_ENTRIES_PER_PACKET];
            const size_t count = j_len(entries);
            EXPECT(count <= MOD_ENTRIES_PER_PACKET, "%zu entries", count);
            for (size_t k = 0; k < count && k < MOD_ENTRIES_PER_PACKET; k++) {
                EXPECT(entry_from_hex(j_str(j_at(entries, k)), &list[k]), "entry %zu", k);
            }
            n = mod_entries_packet(out, (uint8_t)j_u64_or(j_get(fields, "flags"), 0), list,
                                   count < MOD_ENTRIES_PER_PACKET ? count : MOD_ENTRIES_PER_PACKET);
            EXPECT(n == size && hex_equals(out, n, hex), "the bytes of 02 6F");
            Mod_Entries_Read seen;
            const Mod_Read reason = mod_read_entries(out, n, &seen);
            check_entries_read(expect, reason, &seen);
        } else if (j_get(fields, "digest")) {
            uint8_t digest[MOD_DIGEST_SIZE];
            EXPECT(hex_exact(j_str(j_get(fields, "digest")), digest, sizeof digest), "digest");
            mod_state_packet(out, (uint8_t)j_u64_or(j_get(fields, "kind"), 0),
                             (uint16_t)j_u64_or(j_get(fields, "count"), 0), digest);
            n = MOD_STATE_SIZE;
            EXPECT(n == size && hex_equals(out, n, hex), "the bytes of 02 70");
            Mod_State seen;
            const Mod_Read reason = mod_read_state(out, n, &seen);
            check_state_read(expect, reason, &seen);
        } else if (j_get(fields, "admin")) {
            uint8_t chat[KEY_SIZE];
            EXPECT(hex_exact(j_str(j_get(fields, "chatId")), chat, sizeof chat), "chat id");
            mod_word_packet(out, chat, (uint8_t)j_u64_or(j_get(fields, "admin"), 0));
            n = MOD_WORD_SIZE;
            EXPECT(n == size && hex_equals(out, n, hex), "the bytes of why 06");
            Mod_Proof seen;
            const Mod_Read reason = mod_read_proof(out, n, &seen);
            check_proof_read(expect, reason, &seen);
        } else if (j_get(fields, "member")) {
            uint8_t chat[KEY_SIZE];
            uint8_t member[KEY_SIZE];
            EXPECT(hex_exact(j_str(j_get(fields, "chatId")), chat, sizeof chat), "chat id");
            EXPECT(hex_exact(j_str(j_get(fields, "member")), member, sizeof member), "member");
            mod_role_ask_packet(out, chat, member, (uint8_t)j_u64_or(j_get(fields, "role"), 0),
                                (uint32_t)j_u64_or(j_get(fields, "nonce"), 0));
            n = MOD_ROLE_ASK_SIZE;
            EXPECT(n == size && hex_equals(out, n, hex), "the bytes of why 07");
            Mod_Proof seen;
            const Mod_Read reason = mod_read_proof(out, n, &seen);
            check_proof_read(expect, reason, &seen);
        } else if (j_get(fields, "result")) {
            mod_result_packet(out, (uint32_t)j_u64_or(j_get(fields, "nonce"), 0),
                              (uint8_t)j_u64_or(j_get(fields, "result"), 0));
            n = MOD_RESULT_SIZE;
            EXPECT(n == size && hex_equals(out, n, hex), "the bytes of why 08");
            Mod_Proof seen;
            const Mod_Read reason = mod_read_proof(out, n, &seen);
            check_proof_read(expect, reason, &seen);
        } else {
            fail("a packet of no kind known here");
        }
        case_end();
    }
    family_end();
}

static void run_reads(const J *cases)
{
    family_begin("reads");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const char *id = g_case ? g_case : "";
        static uint8_t data[4096];
        const long got = hex_any(j_str(j_get(c, "hex")), data, sizeof data);
        EXPECT(got >= 0, "the hex of the case");
        const size_t n = got < 0 ? 0 : (size_t)got;
        const J *expect = j_get(c, "read");
        const bool dropped = j_is_null(expect);
        const char *reason = j_str(j_get(c, "reason"));
        Mod_Read seen_reason;
        /* By the start of the case's id: a 02 6F or one entry in it, a 02 70, or packet 162. */
        if (strncmp(id, "entries-", 8) == 0 || strncmp(id, "entry-", 6) == 0) {
            Mod_Entries_Read seen;
            seen_reason = mod_read_entries(data, n, &seen);
            if (!dropped) {
                check_entries_read(expect, seen_reason, &seen);
            }
        } else if (strncmp(id, "state-", 6) == 0) {
            Mod_State seen;
            seen_reason = mod_read_state(data, n, &seen);
            if (!dropped) {
                check_state_read(expect, seen_reason, &seen);
            }
        } else {
            Mod_Proof seen;
            seen_reason = mod_read_proof(data, n, &seen);
            if (!dropped) {
                check_proof_read(expect, seen_reason, &seen);
            }
        }
        if (dropped) {
            EXPECT(reason && seen_reason != MOD_READ_OK && strcmp(mod_read_name(seen_reason), reason) == 0,
                   "dropped for %s, not %s", reason ? reason : "?",
                   seen_reason == MOD_READ_OK ? "read" : mod_read_name(seen_reason));
        } else {
            EXPECT(reason == NULL, "a reason given for a packet that reads");
        }
        case_end();
    }
    family_end();
}

static void run_take(const J *cases)
{
    family_begin("take");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        uint8_t sender[KEY_SIZE];
        uint8_t raw[MOD_ENTRY_SIZE];
        EXPECT(hex_exact(j_str(j_get(c, "senderKey")), sender, sizeof sender), "sender key");
        EXPECT(hex_exact(j_str(j_get(c, "hex")), raw, sizeof raw), "entry");
        /* targetRole is the role toxcore lists for the entry's key, or the one it keeps for a key it
         * does not list (targetListed false). */
        Mod_Store *store = store_of(j_get(c, "held"));
        const Mod_Taken t = mod_take(role_of(j_str(j_get(c, "senderRole"))), sender,
                                     role_of(j_str(j_get(c, "targetRole"))), raw, j_u64_or(j_get(c, "now"), 0), store);
        const J *expect = j_get(c, "expect");
        const char *reason = j_str(j_get(expect, "reason"));
        const char *gone = j_str(j_get(expect, "gone"));
        EXPECT(j_is(j_get(expect, "outcome"), take_name(t.outcome)), "%s (%s)", take_name(t.outcome),
               t.reason ? t.reason : "");
        if (reason) {
            EXPECT(t.reason && strcmp(t.reason, reason) == 0, "for %s, not %s", t.reason ? t.reason : "", reason);
        }
        if (gone) {
            EXPECT(t.has_gone && hex_equals(t.gone.raw, MOD_ENTRY_SIZE, gone), "what went");
        } else {
            EXPECT(!t.has_gone, "nothing goes");
        }
        free(store);
        case_end();
    }
    family_end();
}

/* What the store holds against expect: its count, the entries in order when given, the digest. */
static void check_held(const Mod_Store *store, const J *expect)
{
    static Mod_Entry sorted[MOD_HELD_MAX];
    const size_t n = mod_store_entries(store, sorted);
    EXPECT(j_u64_or(j_get(expect, "count"), UINT64_MAX) == n, "%zu held", n);
    const J *held = j_get(expect, "held");
    if (held) {
        EXPECT(j_len(held) == n, "the entries held");
        for (size_t k = 0; k < n && k < j_len(held); k++) {
            EXPECT(hex_equals(sorted[k].raw, MOD_ENTRY_SIZE, j_str(j_at(held, k))), "held entry %zu", k);
        }
    }
    uint8_t digest[MOD_DIGEST_SIZE];
    mod_digest(sorted, n, digest);
    EXPECT(hex_equals(digest, sizeof digest, j_str(j_get(expect, "digest"))), "digest");
}

static void run_merge(const J *cases)
{
    family_begin("merge");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const J *orders = j_get(c, "orders");
        const J *expect = j_get(c, "expect");
        EXPECT(j_len(orders) == 2 && j_len(j_get(expect, "outcomes")) == 2, "two orders");
        for (size_t o = 0; o < j_len(orders); o++) {
            Mod_Store *store = j_alloc(sizeof *store);
            mod_store_init(store);
            const J *order = j_at(orders, o);
            const J *outcomes = j_at(j_get(expect, "outcomes"), o);
            EXPECT(j_len(outcomes) == j_len(order), "the outcomes of order %zu", o);
            for (size_t k = 0; k < j_len(order); k++) {
                Mod_Entry e;
                Mod_Entry gone;
                bool has_gone;
                EXPECT(entry_from_hex(j_str(j_at(order, k)), &e), "entry");
                const Mod_Offer got = mod_store_offer(store, &e, &gone, &has_gone);
                EXPECT(j_is(j_at(outcomes, k), offer_name(got)), "order %zu, entry %zu: %s", o, k, offer_name(got));
                EXPECT(!has_gone, "order %zu, entry %zu: nothing goes", o, k);
            }
            check_held(store, expect);
            free(store);
        }
        case_end();
    }
    family_end();
}

static void run_write_at(const J *cases)
{
    family_begin("writeAt");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const int kind = kind_of(j_str(j_get(c, "kind")));
        EXPECT(kind > 0, "kind");
        /* Nothing held is 0: no entry held has the at 0, rule 20 passes it over. */
        const uint64_t held_at = j_is_null(j_get(c, "heldAt")) ? 0 : j_u64_or(j_get(c, "heldAt"), 0);
        const uint64_t got = mod_write_at((uint8_t)(kind > 0 ? kind : 0), held_at, j_u64_or(j_get(c, "now"), 0));
        EXPECT(got == j_u64_or(j_get(c, "expect"), 0), "at %" PRIu64, got);
        case_end();
    }
    family_end();
}

static void run_digest(const J *cases)
{
    family_begin("digest");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const J *expect = j_get(c, "expect");
        Mod_Store *store = store_of(j_get(c, "entries"));
        check_held(store, expect);
        static Mod_Entry sorted[MOD_HELD_MAX];
        const size_t n = mod_store_entries(store, sorted);
        const size_t label = strlen(MOD_DIGEST_LABEL);
        uint8_t *preimage = j_alloc(label + n * MOD_ENTRY_SIZE);
        memcpy(preimage, MOD_DIGEST_LABEL, label);
        for (size_t k = 0; k < n; k++) {
            memcpy(preimage + label + k * MOD_ENTRY_SIZE, sorted[k].raw, MOD_ENTRY_SIZE);
        }
        EXPECT(hex_equals(preimage, label + n * MOD_ENTRY_SIZE, j_str(j_get(expect, "preimage"))), "preimage");
        free(preimage);
        free(store);
        case_end();
    }
    family_end();
}

static void run_limits(const J *cases)
{
    family_begin("limits");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        Mod_Store *store = j_alloc(sizeof *store);
        mod_store_init(store);
        const J *fills = j_get(c, "fill");
        for (size_t f = 0; f < j_len(fills); f++) {
            const J *spec = j_at(fills, f);
            const uint64_t kind = j_u64_or(j_get(spec, "kind"), 0);
            const uint64_t count = j_u64_or(j_get(spec, "count"), 0);
            EXPECT(kind >= MOD_BAN && kind <= MOD_DELETION && count <= MOD_HELD_MAX, "fill %zu", f);
            for (unsigned idx = 1; idx <= count && idx <= MOD_HELD_MAX; idx++) {
                Mod_Entry e;
                Mod_Entry gone;
                bool has_gone;
                fill_entry((uint8_t)kind, idx, j_u64_or(j_get(spec, "atFrom"), 0), j_u64_or(j_get(spec, "atStep"), 0),
                           &e);
                EXPECT(mod_store_offer(store, &e, &gone, &has_gone) == MOD_OFFER_TAKEN && !has_gone,
                       "fill %zu, entry %u taken", f, idx);
            }
        }
        const J *expect = j_get(c, "expect");
        const J *comes = j_get(c, "comes");
        const J *steps = j_get(expect, "steps");
        EXPECT(j_len(steps) == j_len(comes), "steps");
        for (size_t k = 0; k < j_len(comes); k++) {
            Mod_Entry e;
            Mod_Entry gone;
            bool has_gone = false;
            EXPECT(entry_from_hex(j_str(j_at(comes, k)), &e), "entry");
            const Mod_Offer got = mod_store_offer(store, &e, &gone, &has_gone);
            const J *step = j_at(steps, k);
            EXPECT(j_is(j_get(step, "outcome"), offer_name(got)), "entry %zu: %s", k, offer_name(got));
            const J *went = j_get(step, "gone");
            if (j_is_null(went)) {
                EXPECT(!has_gone, "entry %zu: nothing goes", k);
            } else {
                EXPECT(has_gone && hex_equals(gone.raw, MOD_ENTRY_SIZE, j_str(went)), "entry %zu: what went", k);
            }
        }
        check_held(store, expect);
        free(store);
        case_end();
    }
    family_end();
}

static void run_join(const J *cases)
{
    family_begin("join");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        /* Rule 24 has two events: a join, and an observer made a member. */
        EXPECT(j_is(j_get(c, "event"), "join") || j_is(j_get(c, "event"), "madeMember"), "event");
        const bool sends = mod_sends_state(role_of(j_str(j_get(c, "ourRole"))), (size_t)j_u64_or(j_get(c, "held"), 0),
                                           role_of(j_str(j_get(c, "peerRole"))));
        EXPECT(j_is(j_get(c, "expect"), sends ? "state" : "nothing"), "%s", sends ? "state" : "nothing");
        case_end();
    }
    family_end();
}

static void run_ask(const J *cases)
{
    family_begin("ask");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        Mod_Asks *asks = j_alloc(sizeof *asks);
        mod_asks_joined(asks);
        /* Every state of the case comes before the first ask. */
        const J *states = j_get(c, "states");
        for (size_t k = 0; k < j_len(states); k++) {
            const J *s = j_at(states, k);
            uint8_t from[KEY_SIZE];
            uint8_t theirs[MOD_STATE_NAME_SIZE];
            EXPECT(j_len(s) == 3, "state %zu", k);
            name_bytes(j_str(j_at(s, 0)), from, sizeof from);
            name_bytes(j_str(j_at(s, 2)), theirs, sizeof theirs);
            mod_asks_state_came(asks, from, role_of(j_str(j_at(s, 1))), theirs);
        }
        /* What we hold once the manager asked has answered; one not named in after does not answer, and
         * its 10 s run out. */
        const J *after = j_get(c, "after");
        const J *expect = j_get(c, "expect");
        uint8_t current[MOD_STATE_NAME_SIZE];
        name_bytes(j_str(j_get(c, "ours")), current, sizeof current);
        size_t asked = 0;
        uint8_t peer[KEY_SIZE];
        while (!g_case_failed && asked <= j_len(expect) && mod_asks_next(asks, current, peer)) {
            uint8_t want[KEY_SIZE];
            name_bytes(j_str(j_at(expect, asked)), want, sizeof want);
            EXPECT(asked < j_len(expect) && memcmp(peer, want, KEY_SIZE) == 0, "ask %zu: %.32s", asked,
                   (const char *)peer);
            EXPECT(mod_asks_waiting(asks, peer), "ask %zu waits for its answer", asked);
            uint8_t other[KEY_SIZE];
            uint8_t anything[MOD_STATE_NAME_SIZE];
            name_bytes("anything else", anything, sizeof anything);
            EXPECT(!mod_asks_next(asks, anything, other), "ask %zu: one at a time", asked);
            for (size_t k = 0; k < j_len(after); k++) {
                uint8_t answered[KEY_SIZE];
                name_bytes(after->keys[k], answered, sizeof answered);
                if (memcmp(answered, peer, KEY_SIZE) == 0) {
                    name_bytes(j_str(&after->items[k]), current, sizeof current);
                }
            }
            mod_asks_ended(asks, peer);
            EXPECT(!mod_asks_waiting(asks, peer), "ask %zu ended", asked);
            asked++;
        }
        EXPECT(asked == j_len(expect), "%zu asked, not %zu", asked, j_len(expect));
        free(asks);
        case_end();
    }
    family_end();
}

static void run_answer(const J *cases)
{
    family_begin("answer");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        static Mod_Entry held[MOD_HELD_MAX];
        size_t n = 0;
        const J *entries = j_get(c, "entries");
        const uint64_t count = j_u64_or(j_get(c, "held"), UINT64_MAX);
        if (entries) {
            for (size_t k = 0; k < j_len(entries) && n < MOD_HELD_MAX; k++) {
                EXPECT(entry_from_hex(j_str(j_at(entries, k)), &held[n]), "entry %zu", k);
                n++;
            }
        } else {
            /* As the file makes them: 256 deletions and 512 bans of filled keys, at the second
             * now - 1000 + idx, and the first `held` of them in ascending order of their bytes. */
            static Mod_Entry all[MOD_HELD_MAX];
            size_t made = 0;
            for (unsigned idx = 1; idx <= MOD_LIMIT_DELETIONS; idx++) {
                fill_entry(MOD_DELETION, idx, g_now - 1000, 1, &all[made++]);
            }
            for (unsigned idx = 1; idx <= MOD_LIMIT_REGISTERS; idx++) {
                fill_entry(MOD_BAN, idx, g_now - 1000, 1, &all[made++]);
            }
            qsort(all, made, sizeof all[0], mod_entry_compare);
            n = count < made ? (size_t)count : made;
            memcpy(held, all, n * sizeof held[0]);
        }
        EXPECT(n == count, "held %zu", n);
        qsort(held, n, sizeof held[0], mod_entry_compare);
        const J *expect = j_get(c, "expect");
        const J *hex = j_get(c, "hex");
        const size_t packets = mod_answer_packet_count(n);
        EXPECT(packets == j_len(expect), "%zu packets, not %zu", packets, j_len(expect));
        size_t sent = 0;
        for (size_t p = 0; p < packets && p < j_len(expect); p++) {
            uint8_t out[MOD_ENTRIES_PACKET_MAX];
            const size_t size = mod_answer_packet(held, n, p, out);
            Mod_Entries_Read seen;
            const Mod_Read reason = mod_read_entries(out, size, &seen);
            EXPECT(reason == MOD_READ_OK, "packet %zu dropped: %s", p, mod_read_name(reason));
            const J *shape = j_at(expect, p);
            EXPECT((uint64_t)seen.count == j_u64_or(j_get(shape, "n"), 99), "packet %zu: %zu entries", p, seen.count);
            EXPECT(size > 8 && (uint64_t)out[8] == j_u64_or(j_get(shape, "flags"), 99), "packet %zu: flags", p);
            if (hex) {
                EXPECT(hex_equals(out, size, j_str(j_at(hex, p))), "packet %zu: bytes", p);
            }
            for (size_t k = 0; k < seen.count; k++) {
                EXPECT(sent < n && memcmp(seen.entries[k].raw, held[sent].raw, MOD_ENTRY_SIZE) == 0,
                       "entry %zu of the answer", sent);
                sent++;
            }
        }
        EXPECT(sent == n, "%zu entries sent, not %zu", sent, n);
        case_end();
    }
    family_end();
}

static void run_rate(const J *cases)
{
    family_begin("rate");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        Mod_Answer_Pace pace;
        mod_pace_init(&pace, j_true(j_get(c, "communityFounder")));
        const int role = role_of(j_str(j_get(c, "ourRole")));
        const J *asks = j_get(c, "asks");
        const J *expect = j_get(c, "expect");
        EXPECT(j_len(asks) == j_len(expect), "answers");
        /* Each ask: the peer, its second, and whether it holds what we hold. */
        for (size_t k = 0; k < j_len(asks); k++) {
            const J *a = j_at(asks, k);
            uint8_t peer[KEY_SIZE];
            name_bytes(j_str(j_at(a, 0)), peer, sizeof peer);
            const bool got = mod_pace_answer(&pace, role, peer, j_u64_or(j_at(a, 1), 0) * 1000u, j_true(j_at(a, 2)));
            EXPECT(got == j_true(j_at(expect, k)), "ask %zu %s", k, got ? "answered" : "not answered");
        }
        case_end();
    }
    family_end();
}

static void run_ban_join(const J *cases)
{
    family_begin("banJoin");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        Mod_Ban_Join out;
        const bool removes = mod_ban_join(role_of(j_str(j_get(c, "ourRole"))), j_true(j_get(c, "banned")),
                                          role_of(j_str(j_get(c, "peerRole"))), &out);
        const J *expect = j_get(c, "expect");
        if (j_is_null(expect)) {
            EXPECT(!removes, "nothing is done");
        } else {
            EXPECT(removes, "the ban sent and the removal");
            const J *sends = j_get(expect, "send");
            EXPECT(j_len(sends) == 2 && j_is(j_at(sends, 0), "atJoin") && j_is(j_at(sends, 1), "beforeRemoval"),
                   "the ban at the join and again before the removal");
            const J *removal = j_get(expect, "remove");
            EXPECT((uint64_t)out.after_seconds == j_u64_or(j_get(removal, "after"), 99), "after %u s",
                   out.after_seconds);
            EXPECT((uint64_t)out.jitter_seconds == j_u64_or(j_get(removal, "jitter"), 99), "jitter %u s",
                   out.jitter_seconds);
        }
        case_end();
    }
    family_end();
}

static void run_bans(const J *cases)
{
    family_begin("bans");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        Mod_Store *store = store_of(j_get(c, "held"));
        static Mod_Entry bans[MOD_LIMIT_REGISTERS];
        const size_t n = mod_store_bans(store, bans);
        const J *expect = j_get(c, "expect");
        EXPECT(n == j_len(expect), "%zu bans, not %zu", n, j_len(expect));
        for (size_t k = 0; k < n && k < j_len(expect); k++) {
            EXPECT(mod_entry_kind(&bans[k]) == MOD_BAN, "ban %zu is a ban", k);
            EXPECT(hex_equals(mod_entry_key(&bans[k]), KEY_SIZE, j_str(j_at(expect, k))), "ban %zu", k);
        }
        free(store);
        case_end();
    }
    family_end();
}

typedef struct {
    uint8_t (*keys)[KEY_SIZE];
    size_t count;
    size_t cap;
} Key_Set;

static bool key_set_has(const uint8_t *key, void *ctx)
{
    const Key_Set *set = ctx;
    for (size_t i = 0; i < set->count; i++) {
        if (memcmp(set->keys[i], key, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

static bool key_set_add_hex(Key_Set *set, const char *hex)
{
    return set->count < set->cap && hex_exact(hex, set->keys[set->count++], KEY_SIZE);
}

static void run_questions(const J *cases)
{
    family_begin("questions");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const J *members = j_get(c, "members");
        const J *joins = j_get(c, "joins");
        const J *linked = j_get(c, "linked");
        const J *no = j_get(c, "no");
        const J *expect = j_get(c, "expect");
        const size_t room = j_len(members) + j_len(joins);
        Mod_Member_Join *listed = j_alloc((room + 1) * sizeof *listed);
        size_t listed_count = 0;
        for (size_t k = 0; k < j_len(members); k++) {
            const J *m = j_at(members, k);
            EXPECT(hex_exact(j_str(j_get(m, "key")), listed[listed_count].key, KEY_SIZE), "member %zu key", k);
            EXPECT(j_i64(j_get(m, "joinedAt"), &listed[listed_count].joined_at), "member %zu joinedAt", k);
            listed_count++;
        }
        /* The joins in the order of their seconds, as they come. */
        Mod_Member_Join *later = j_alloc((j_len(joins) + 1) * sizeof *later);
        size_t later_count = 0;
        for (size_t k = 0; k < j_len(joins); k++) {
            const J *one = j_at(joins, k);
            Mod_Member_Join join;
            EXPECT(hex_exact(j_str(j_get(one, "key")), join.key, KEY_SIZE) && j_i64(j_get(one, "at"), &join.joined_at),
                   "join %zu", k);
            size_t at = later_count++;
            while (at > 0 && later[at - 1].joined_at > join.joined_at) {
                later[at] = later[at - 1];
                at--;
            }
            later[at] = join;
        }
        /* Not asked: the founder's own key, the keys linked, the noes, and each key asked once. */
        Key_Set skip = {NULL, 0, 1 + j_len(linked) + j_len(no) + room};
        skip.keys = j_alloc(skip.cap * KEY_SIZE);
        EXPECT(key_set_add_hex(&skip, j_str(j_get(c, "founderKey"))), "founder key");
        for (size_t k = 0; k < j_len(linked); k++) {
            EXPECT(key_set_add_hex(&skip, j_str(j_at(linked, k))), "linked %zu", k);
        }
        for (size_t k = 0; k < j_len(no); k++) {
            EXPECT(key_set_add_hex(&skip, j_str(j_at(no, k))), "no %zu", k);
        }
        /* The founder's clock from second 0: a join comes at its second, a question goes every 3 s, and
         * with nothing to ask the clock goes on to the next join. */
        int64_t second = 0;
        size_t asked = 0;
        size_t came = 0;
        while (!g_case_failed) {
            for (; came < later_count && later[came].joined_at <= second; came++) {
                size_t m = 0;
                while (m < listed_count && memcmp(listed[m].key, later[came].key, KEY_SIZE) != 0) {
                    m++;
                }
                if (m == listed_count) {
                    listed_count++;
                }
                listed[m] = later[came];
            }
            const long next = mod_question_next(listed, listed_count, key_set_has, &skip);
            if (next < 0) {
                if (came == later_count) {
                    break;
                }
                second = later[came].joined_at;
                continue;
            }
            const J *want = j_at(expect, asked);
            int64_t want_at = -1;
            EXPECT((size_t)next < listed_count && want &&
                       hex_equals(listed[next].key, KEY_SIZE, j_str(j_get(want, "key"))) &&
                       j_i64(j_get(want, "at"), &want_at) && want_at == second,
                   "question %zu at %" PRId64, asked, second);
            if (g_case_failed || skip.count == skip.cap) {
                EXPECT(skip.count < skip.cap, "more questions than members");
                break;
            }
            memcpy(skip.keys[skip.count++], listed[next].key, KEY_SIZE);
            asked++;
            second += MOD_QUESTION_SECONDS;
        }
        EXPECT(asked == j_len(expect), "%zu questions, not %zu", asked, j_len(expect));
        free(skip.keys);
        free(later);
        free(listed);
        case_end();
    }
    family_end();
}

static void run_role_ask(const J *cases)
{
    family_begin("roleAsk");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin(c);
        const uint8_t got =
            mod_role_ask((unsigned)j_u64_or(j_get(c, "earlierInMinute"), 0), j_true(j_get(c, "fromAdmin")),
                         j_true(j_get(c, "ourGroup")), (uint8_t)j_u64_or(j_get(c, "role"), 0xFF),
                         role_of(j_str(j_get(c, "targetRole"))), j_true(j_get(c, "toxcoreRefuses")));
        EXPECT((uint64_t)got == j_u64_or(j_get(c, "expect"), 99), "result %u (%s)", (unsigned)got, result_name(got));
        case_end();
    }
    family_end();
}

/* The founder's own cases, which the file leaves out: an entry that fails two checks of rule 20 is passed
 * over for the first of them, alone, in a 02 6F, and by rule 14, whose reason is the one the founder logs. */
static void run_own(void)
{
    family_begin("own");
    static const struct {
        const char *id;
        uint8_t kind;
        uint8_t key_byte;
        uint64_t at;
        uint8_t anchor_kind;
        const char *reason;
    } cases[] = {
        {"kind-0-and-no-key", 0, 0x00, 1, MOD_ANCHOR_NONE, "kind"},
        {"no-key-and-at-0", MOD_BAN, 0x00, 0, MOD_ANCHOR_NONE, "key"},
        {"at-0-and-an-anchor", MOD_BAN, 0x55, 0, MOD_ANCHOR_TEXT, "time"},
    };
    uint8_t sender[KEY_SIZE];
    memset(sender, 0x77, sizeof sender);
    for (size_t i = 0; i < sizeof cases / sizeof cases[0]; i++) {
        g_case = cases[i].id;
        g_case_failed = false;
        uint8_t key[KEY_SIZE];
        memset(key, cases[i].key_byte, sizeof key);
        Mod_Entry e;
        mod_entry_make(&e, cases[i].kind, key, cases[i].at, cases[i].anchor_kind, NULL);
        const Mod_Read alone = mod_read_entry(e.raw);
        EXPECT(strcmp(mod_read_name(alone), cases[i].reason) == 0, "passed over for %s", mod_read_name(alone));
        uint8_t packet[MOD_ENTRIES_PACKET_MAX];
        const size_t n = mod_entries_packet(packet, MOD_FLAG_CHANGE | MOD_FLAG_LAST, &e, 1);
        Mod_Entries_Read seen;
        const bool in_packet = mod_read_entries(packet, n, &seen) == MOD_READ_OK && seen.count == 1;
        EXPECT(in_packet && strcmp(mod_read_name(seen.passed[0]), cases[i].reason) == 0,
               "in a 02 6F passed over for %s", in_packet ? mod_read_name(seen.passed[0]) : "?");
        Mod_Store *store = j_alloc(sizeof *store);
        mod_store_init(store);
        const Mod_Taken t = mod_take(MOD_ROLE_FOUNDER, sender, MOD_ROLE_USER, e.raw, g_now, store);
        EXPECT(t.outcome == MOD_TAKE_PASSED_OVER && t.reason && strcmp(t.reason, cases[i].reason) == 0,
               "rule 14: %s (%s)", take_name(t.outcome), t.reason ? t.reason : "");
        EXPECT(mod_store_count(store) == 0, "nothing held");
        free(store);
        case_end();
    }
    family_end();
}

/* ---- the families of member_proof_vectors.json (DESIGN-group-member-proof.md) ---- */

static void case_begin_named(const J *c)
{
    g_case = j_str(j_get(c, "name"));
    g_case_failed = false;
}

/* Section 2: the subject of a question. */
static void run_hashes(const J *cases)
{
    family_begin("hashes");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin_named(c);
        uint8_t chat[KEY_SIZE];
        uint8_t key[KEY_SIZE];
        EXPECT(hex_exact(j_str(j_get(c, "chatId")), chat, sizeof chat) &&
                   hex_exact(j_str(j_get(c, "memberKey")), key, sizeof key),
               "chat id and key");
        uint8_t subject[MOD_SUBJECT_SIZE];
        mod_subject(chat, key, subject);
        EXPECT(hex_equals(subject, sizeof subject, j_str(j_get(c, "subject"))), "section 2: the subject");
        case_end();
    }
    family_end();
}

/* Section 2: why 03, 04 and 05 built and read back; the bytes a reader of member proof drops, and the why 01 of
 * the older contract, which its own reader keeps and this one drops. */
static void run_proof_packets(const J *packets)
{
    family_begin("proofPackets");
    const J *valid = j_get(packets, "valid");
    for (size_t i = 0; i < j_len(valid); i++) {
        const J *c = j_at(valid, i);
        case_begin_named(c);
        uint8_t subject[MOD_SUBJECT_SIZE];
        EXPECT(hex_exact(j_str(j_get(c, "subject")), subject, sizeof subject), "subject");
        const uint8_t why = (uint8_t)j_u64_or(j_get(c, "why"), 0);
        uint8_t out[MOD_MEMBER_PROOF_SIZE];
        mod_member_proof_packet(out, why, subject);
        EXPECT(hex_equals(out, sizeof out, j_str(j_get(c, "hex"))), "section 2: the bytes of why %02X", why);
        uint8_t bytes[MOD_MEMBER_PROOF_SIZE + 64];
        const long n = hex_any(j_str(j_get(c, "hex")), bytes, sizeof bytes);
        uint8_t seen_why = 0;
        uint8_t seen[MOD_SUBJECT_SIZE];
        EXPECT(n >= 0 && mod_read_member_proof(bytes, (size_t)n, &seen_why, seen), "section 2: dropped");
        EXPECT(!g_case_failed && seen_why == why && memcmp(seen, subject, sizeof seen) == 0,
               "section 2: read back as why %02X", seen_why);
        case_end();
    }
    static const char *const dropped[] = {"invalid", "kept"};
    for (size_t d = 0; d < sizeof dropped / sizeof dropped[0]; d++) {
        const J *list = j_get(packets, dropped[d]);
        for (size_t i = 0; i < j_len(list); i++) {
            const J *c = j_at(list, i);
            case_begin_named(c);
            uint8_t bytes[2 * MOD_MEMBER_PROOF_SIZE + 64];
            const long n = hex_any(j_str(j_get(c, "hex")), bytes, sizeof bytes);
            uint8_t seen_why = 0;
            uint8_t seen[MOD_SUBJECT_SIZE];
            EXPECT(n >= 0, "hex");
            EXPECT(n >= 0 && !mod_read_member_proof(bytes, (size_t)n, &seen_why, seen),
                   "section 2: read as why %02X, not dropped", seen_why);
            case_end();
        }
    }
    family_end();
}

/* Section 5: what we answer, from the groups toxcore holds for us and our keys in them, now or before. */
static void run_answers(const J *cases)
{
    family_begin("answers");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin_named(c);
        const J *groups = j_get(c, "groups");
        size_t room = 0;
        for (size_t g = 0; g < j_len(groups); g++) {
            room += 1 + j_len(j_get(j_at(groups, g), "formerKeys"));
        }
        uint8_t (*chats)[KEY_SIZE] = j_alloc((room + 1) * KEY_SIZE);
        uint8_t (*keys)[KEY_SIZE] = j_alloc((room + 1) * KEY_SIZE);
        size_t pairs = 0;
        for (size_t g = 0; g < j_len(groups); g++) {
            const J *group = j_at(groups, g);
            const J *former = j_get(group, "formerKeys");
            for (size_t k = 0; k <= j_len(former); k++) {
                const char *hex = k == 0 ? j_str(j_get(group, "selfKey")) : j_str(j_at(former, k - 1));
                EXPECT(hex_exact(j_str(j_get(group, "chatId")), chats[pairs], KEY_SIZE) &&
                           hex_exact(hex, keys[pairs], KEY_SIZE),
                       "group %zu, key %zu", g, k);
                pairs++;
            }
        }
        uint8_t chat[KEY_SIZE];
        uint8_t key[KEY_SIZE];
        uint8_t subject[MOD_SUBJECT_SIZE];
        uint8_t ours[MOD_SUBJECT_SIZE];
        EXPECT(hex_exact(j_str(j_get(c, "chatId")), chat, sizeof chat) &&
                   hex_exact(j_str(j_get(c, "memberKey")), key, sizeof key) &&
                   hex_exact(j_str(j_get(c, "subject")), subject, sizeof subject),
               "chat id, key and subject");
        mod_subject(chat, key, ours);
        EXPECT(memcmp(ours, subject, sizeof ours) == 0, "section 2: the subject of the question");
        const bool yes = mod_member_proof_yes(subject, (const uint8_t (*)[KEY_SIZE])chats,
                                              (const uint8_t (*)[KEY_SIZE])keys, pairs);
        EXPECT(j_is(j_get(c, "expect"), yes ? "yes" : "no"), "section 5: answered %s", yes ? "yes" : "no");
        free(keys);
        free(chats);
        case_end();
    }
    family_end();
}

/* Section 5: at most 30 answers to one contact in any 60 s. */
static void run_answering(const J *cases)
{
    family_begin("answering");
    for (size_t i = 0; i < j_len(cases); i++) {
        const J *c = j_at(cases, i);
        case_begin_named(c);
        const J *times = j_get(c, "times");
        const J *expect = j_get(c, "expect");
        EXPECT(j_len(times) > 0 && j_len(times) == j_len(expect), "%zu times, %zu answers", j_len(times),
               j_len(expect));
        Mod_Proof_Answers answers;
        memset(&answers, 0, sizeof answers);
        for (size_t k = 0; k < j_len(times) && k < j_len(expect) && !g_case_failed; k++) {
            uint64_t at = 0;
            EXPECT(j_u64(j_at(times, k), &at), "time %zu", k);
            const bool answered = mod_proof_answer_take(&answers, at);
            EXPECT(answered == j_true(j_at(expect, k)), "section 5: question %zu at %" PRIu64 " ms %s", k, at,
                   answered ? "answered" : "not answered");
        }
        case_end();
    }
    family_end();
}

typedef struct {
    const char *name;
    void (*run)(const J *);
} Family;

static const Family PROOF_FAMILIES[] = {
    {"hashes", run_hashes},
    {"packets", run_proof_packets},
    {"answers", run_answers},
    {"answering", run_answering},
};

/* The clients' families: about claims, which the founder does not make. */
static const char *const PROOF_CLIENTS[] = {"claims", "answered", "asking", "arrival", "reoffers", "shown", "grp23"};

/* Every family of the second file is run here or is the clients', every family run here is in it, and its numbers
 * are those of community_moderation.h; quietMs, the quiet day after a claim denied, is the clients'. */
static void run_proof_file(const J *root)
{
    family_begin("proofFile");
    g_case = "the file";
    g_case_failed = false;
    EXPECT(j_is(j_get(root, "rule"), "docs/DESIGN-group-member-proof.md"), "rule");
    static const char *const numbers[] = {"rule", "prefixHex", "packetSize", "quietMs", "answerWindowMs",
                                          "answerLimit"};
    for (size_t i = 0; i < j_len(root); i++) {
        const char *name = root->keys[i];
        bool known = false;
        for (size_t k = 0; k < sizeof numbers / sizeof numbers[0] && !known; k++) {
            known = strcmp(numbers[k], name) == 0;
        }
        for (size_t k = 0; k < sizeof PROOF_FAMILIES / sizeof PROOF_FAMILIES[0] && !known; k++) {
            known = strcmp(PROOF_FAMILIES[k].name, name) == 0;
        }
        for (size_t k = 0; k < sizeof PROOF_CLIENTS / sizeof PROOF_CLIENTS[0] && !known; k++) {
            known = strcmp(PROOF_CLIENTS[k], name) == 0;
        }
        EXPECT(known, "%s is neither run here nor the clients'", name);
    }
    for (size_t k = 0; k < sizeof PROOF_FAMILIES / sizeof PROOF_FAMILIES[0]; k++) {
        const J *family = j_get(root, PROOF_FAMILIES[k].name);
        const bool packets = strcmp(PROOF_FAMILIES[k].name, "packets") == 0;
        EXPECT(family && family->type == (packets ? J_OBJECT : J_ARRAY) && j_len(family) > 0,
               "%s is not in the file as it should be", PROOF_FAMILIES[k].name);
    }
    EXPECT(hex_equals((const uint8_t *)MOD_SUBJECT_LABEL, sizeof MOD_SUBJECT_LABEL - 1,
                      j_str(j_get(root, "prefixHex"))),
           "prefixHex");
    EXPECT(j_u64_or(j_get(root, "packetSize"), 0) == MOD_MEMBER_PROOF_SIZE, "packetSize");
    EXPECT(j_u64_or(j_get(root, "answerWindowMs"), 0) == MOD_PROOF_ANSWER_WINDOW_MS, "answerWindowMs");
    EXPECT(j_u64_or(j_get(root, "answerLimit"), 0) == MOD_PROOF_ANSWER_LIMIT, "answerLimit");
    case_end();
    family_end();
}

/* ---------------------------------------------------------------------------------------------- */

static const Family FAMILIES[] = {
    {"constants", run_constants}, {"packets", run_packets}, {"reads", run_reads},
    {"take", run_take},           {"merge", run_merge},     {"writeAt", run_write_at},
    {"digest", run_digest},       {"limits", run_limits},   {"join", run_join},
    {"ask", run_ask},             {"answer", run_answer},   {"rate", run_rate},
    {"banJoin", run_ban_join},    {"bans", run_bans},       {"questions", run_questions},
    {"roleAsk", run_role_ask},
};

/* The apps' families: about messages and screens, which the founder does not have. */
static const char *const APPS[] = {"purge", "history", "self", "sheet", "menu", "banList", "word"};

/* Every family of the file is run here or is the apps', and every family run here is in the file. */
static void run_every_family(const J *root)
{
    family_begin("families");
    g_case = "the file";
    g_case_failed = false;
    EXPECT(j_is(j_get(root, "rule"), "docs/GROUP-MODERATION.md"), "rule");
    for (size_t i = 0; i < j_len(root); i++) {
        const char *name = root->keys[i];
        bool known = strcmp(name, "rule") == 0;
        for (size_t k = 0; k < sizeof FAMILIES / sizeof FAMILIES[0] && !known; k++) {
            known = strcmp(FAMILIES[k].name, name) == 0;
        }
        for (size_t k = 0; k < sizeof APPS / sizeof APPS[0] && !known; k++) {
            known = strcmp(APPS[k], name) == 0;
        }
        EXPECT(known, "%s is neither run here nor the apps'", name);
    }
    for (size_t k = 0; k < sizeof FAMILIES / sizeof FAMILIES[0]; k++) {
        const J *family = j_get(root, FAMILIES[k].name);
        EXPECT(family && (family->type == J_ARRAY || strcmp(FAMILIES[k].name, "constants") == 0),
               "%s is not in the file as it should be", FAMILIES[k].name);
    }
    case_end();
    family_end();
}

static char *read_file(const char *path, size_t *len)
{
    FILE *f = fopen(path, "rb");
    if (!f) {
        return NULL;
    }
    size_t cap = 1 << 16;
    char *text = j_alloc(cap);
    size_t n = 0;
    size_t got;
    while ((got = fread(text + n, 1, cap - n, f)) > 0) {
        n += got;
        if (n == cap) {
            cap *= 2;
            text = j_grow(text, cap);
        }
    }
    const bool failed = ferror(f) != 0;
    fclose(f);
    if (failed) {
        free(text);
        return NULL;
    }
    *len = n;
    return text;
}

/* A file of JSON whose root is an object, or false with a line saying why. */
static bool read_json(const char *path, J *root)
{
    size_t len = 0;
    char *text = read_file(path, &len);
    if (!text) {
        fprintf(stderr, "cannot read %s\n", path);
        return false;
    }
    const bool parsed = j_parse(text, len, root);
    free(text);
    if (!parsed || root->type != J_OBJECT) {
        fprintf(stderr, "%s is not a JSON object\n", path);
        j_free(root);
        return false;
    }
    return true;
}

int main(int argc, char **argv)
{
    if (argc != 3) {
        fprintf(stderr, "usage: %s <group_moderation_vectors.json> <member_proof_vectors.json>\n", argv[0]);
        return 2;
    }
    if (sodium_init() < 0) {
        fprintf(stderr, "sodium_init failed\n");
        return 2;
    }
    J root;
    if (!read_json(argv[1], &root)) {
        return 2;
    }
    if (!j_u64(j_get(j_get(&root, "constants"), "now"), &g_now) || g_now < 1000) {
        fprintf(stderr, "%s has no constants.now\n", argv[1]);
        j_free(&root);
        return 2;
    }
    J proof;
    if (!read_json(argv[2], &proof)) {
        j_free(&root);
        return 2;
    }
    run_every_family(&root);
    for (size_t k = 0; k < sizeof FAMILIES / sizeof FAMILIES[0]; k++) {
        const J *family = j_get(&root, FAMILIES[k].name);
        if (family) {
            FAMILIES[k].run(family);
        }
    }
    run_own();
    run_proof_file(&proof);
    for (size_t k = 0; k < sizeof PROOF_FAMILIES / sizeof PROOF_FAMILIES[0]; k++) {
        const J *family = j_get(&proof, PROOF_FAMILIES[k].name);
        if (family) {
            PROOF_FAMILIES[k].run(family);
        }
    }
    /* With "families", "own" and "proofFile". */
    const size_t families =
        sizeof FAMILIES / sizeof FAMILIES[0] + sizeof PROOF_FAMILIES / sizeof PROOF_FAMILIES[0] + 3;
    printf("community-moderation-test: %d cases, %d failed, in %d families of %zu\n", g_total_cases, g_total_failed,
           g_failed_families, families);
    j_free(&proof);
    j_free(&root);
    return g_total_failed ? 1 : 0;
}
