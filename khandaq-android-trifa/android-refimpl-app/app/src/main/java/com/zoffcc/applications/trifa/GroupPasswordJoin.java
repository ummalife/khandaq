package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 8 and 9, and section 2, rule 6): one group taken by an
 * invitation, step by step, as the reference of tools/groups/build_group_settings_v2.py runs it, and iOS's
 * OCTGroupPasswordJoin.
 *
 * <ul>
 * <li>An invitation waits as a card, or, while a join of the group by its ID that Enter password began waits, it is
 * the answer that join waits for and is taken by itself with the password kept, once (9.5).</li>
 * <li>Join takes it with what was typed (Join with a password), else with the password kept for the group, else none
 * (rule 8); past 32 bytes it is refused as typed and nothing is taken (section 2, rule 1).</li>
 * <li>A refusal for the password drops the password kept and offers Enter password (9.2); any other leaves them.</li>
 * <li>Enter password leaves the instance and joins the group by its ID with the password typed, which is kept, and the
 * join waits for an invitation (9.3, 9.5) while the line of 9.4 asks the contact whose invitation was taken last.</li>
 * <li>The group synced, or left: nothing of this is kept.</li>
 * </ul>
 *
 * <p>Whether a refusal is told, and the wait after it, are the runs of {@link GroupJoinRefusals}. Inviters are named by
 * their key as a contact. The steps of each group are kept by its chat id in the profile's globals table (section 2,
 * rule 6; 9.6), never in a log. Thread-safe: every step holds the class's lock.
 */
final class GroupPasswordJoin
{
    /** What the client does at a step (the {@code actions} of the vectors). */
    static final String CARD = "card";
    static final String TAKE = "take";
    static final String TAKE_BY_ITSELF = "takeByItself";
    static final String LEAVE = "leave";
    static final String JOIN_BY_ID = "joinById";
    static final String REFUSE_TOO_LONG = "refuseTooLong";
    static final String REFUSE_EMPTY = "refuseEmpty";

    /** Section 2, rule 1: what NGC takes. */
    static final int PASSWORD_LIMIT_BYTES = 32;

    /** The globals key of a group's steps: this prefix and its chat id in lower case. */
    private static final String STORE_PREFIX = "kq_group_password_join:";
    private static final int CHAT_ID_HEX_LENGTH = ToxVars.TOX_GROUP_CHAT_ID_SIZE * 2;

    /** Where the steps of a group are kept: the profile's globals table, or a test's memory. */
    interface Store
    {
        @Nullable
        String read(String key);

        void write(String key, @Nullable String value);
    }

    /** One step: what is done, and the password toxcore is given then (null when nothing is taken or joined). */
    static final class Step
    {
        final List<String> actions;
        @Nullable
        final String password;

        Step(final List<String> actions, @Nullable final String password)
        {
            this.actions = Collections.unmodifiableList(actions);
            this.password = password;
        }

        boolean has(final String action)
        {
            return actions.contains(action);
        }
    }

    /** A password as typed: without its white space around (section 2, rule 2), and whether it fits in 32 bytes. */
    static final class Typed
    {
        final String clean;
        final boolean fits;

        Typed(final String clean, final boolean fits)
        {
            this.clean = clean;
            this.fits = fits;
        }
    }

    private static final Map<String, GroupPasswordJoin> GROUPS = new HashMap<>();
    @Nullable
    private static Store testStore = null;
    /** The database the steps were read from: another profile opens another one, and they go. */
    @Nullable
    private static Object source = null;

    /** The password kept beside the chat id: typed on an invitation, or kept for a join by its ID; null for none. */
    @Nullable
    String held;
    /** A join by its ID waits for an invitation, taken by itself (9.5). */
    boolean waits;
    /** Who sent the invitation on the card. */
    @Nullable
    String card;
    /** Who sent the invitation taken last. */
    @Nullable
    String inviter;
    /** The last refusal was for the password: Enter password is offered (9.2). */
    boolean asks;
    /** Rule 9.4: the inviter the line asks while the join by its ID waits; null for no line. */
    @Nullable
    String line;

    // ---- the rules of one group ----

    /** Section 2, rule 2: Unicode Zs, Zl and Zp, and U+0009 to U+000D. */
    static boolean isPasswordSpace(final int codePoint)
    {
        final int type = Character.getType(codePoint);
        return type == Character.SPACE_SEPARATOR || type == Character.LINE_SEPARATOR
               || type == Character.PARAGRAPH_SEPARATOR || (codePoint >= 0x09 && codePoint <= 0x0D);
    }

    /** Section 2, rules 1 and 2: the password with its white space around taken off, and whether it fits. */
    static Typed typed(@Nullable final String text)
    {
        final String value = text == null ? "" : text;
        int start = 0;
        int end = value.length();
        while (start < end && isPasswordSpace(value.codePointAt(start)))
        {
            start += Character.charCount(value.codePointAt(start));
        }
        while (end > start && isPasswordSpace(value.codePointBefore(end)))
        {
            end -= Character.charCount(value.codePointBefore(end));
        }
        final String clean = value.substring(start, end);
        return new Typed(clean, clean.getBytes(StandardCharsets.UTF_8).length <= PASSWORD_LIMIT_BYTES);
    }

    private static Step step(@Nullable final String password, final String... actions)
    {
        return new Step(Arrays.asList(actions), password);
    }

    /** An invitation from {@code from} came. */
    Step invited(@Nullable final String from)
    {
        if (waits)
        {
            // 9.5 and rule 8: the answer the join waits for, taken by itself with the password kept, once.
            final Step taken = step(held != null ? held : "", TAKE_BY_ITSELF);
            waits = false;
            inviter = from;
            line = null;
            asks = false;
            return taken;
        }
        card = from;
        return step(null, CARD);
    }

    /** Join ({@code typed} null) or Join with a password on the card; white space only is Join. */
    Step join(@Nullable final String typed)
    {
        final Typed t = typed == null ? new Typed("", true) : typed(typed);
        if (!t.fits)
        {
            return step(null, REFUSE_TOO_LONG);
        }
        final String password = !t.clean.isEmpty() ? t.clean : (held != null ? held : "");
        held = password.isEmpty() ? null : password;
        inviter = card;
        waits = false;
        line = null;
        asks = false;
        return step(password, TAKE);
    }

    /** The members refused the group, for its password or for another reason. */
    void refused(final boolean forPassword)
    {
        if (forPassword)
        {
            // 9.2: never taken again by itself (rule 2); the password refused is dropped, the join waits no more.
            held = null;
            waits = false;
            line = null;
            asks = true;
        }
        else
        {
            asks = false;
        }
    }

    /** Enter password, offered after a refusal for the password only ({@link #asks}). */
    Step enter(@Nullable final String typed)
    {
        // 9.3: a password is needed, as the group refused ours.
        final Typed t = typed(typed);
        if (!t.fits)
        {
            return step(null, REFUSE_TOO_LONG);
        }
        if (t.clean.isEmpty())
        {
            return step(null, REFUSE_EMPTY);
        }
        held = t.clean;
        waits = true;
        line = inviter;
        asks = false;
        return step(t.clean, LEAVE, JOIN_BY_ID);
    }

    /** The group synced, or was left. */
    void reset()
    {
        held = null;
        waits = false;
        line = null;
        asks = false;
    }

    /** What is kept between starts of the app (section 2, rule 6; 9.6): the password, the join that waits, the line. */
    boolean keepsAnything()
    {
        return (held != null && !held.isEmpty()) || waits || (line != null && !line.isEmpty())
               || (inviter != null && !inviter.isEmpty());
    }

    String serialized()
    {
        final JSONObject values = new JSONObject();
        try
        {
            if (held != null && !held.isEmpty())
            {
                values.put("held", held);
            }
            if (waits)
            {
                values.put("waits", true);
            }
            if (inviter != null && !inviter.isEmpty())
            {
                values.put("inviter", inviter);
            }
            if (line != null && !line.isEmpty())
            {
                values.put("line", line);
            }
        }
        catch (Exception ignored)
        {
        }
        return values.toString();
    }

    static GroupPasswordJoin fromSerialized(@Nullable final String serialized)
    {
        final GroupPasswordJoin join = new GroupPasswordJoin();
        if (serialized == null || serialized.isEmpty())
        {
            return join;
        }
        try
        {
            final JSONObject values = new JSONObject(serialized);
            join.held = text(values.optString("held", ""));
            join.waits = values.optBoolean("waits", false);
            join.inviter = text(values.optString("inviter", ""));
            join.line = text(values.optString("line", ""));
        }
        catch (Exception ignored)
        {
            // A row that does not read keeps nothing.
        }
        return join;
    }

    @Nullable
    private static String text(@Nullable final String value)
    {
        return value == null || value.isEmpty() ? null : value;
    }

    // ---- the groups of the profile ----

    @Nullable
    private static String chatKey(@Nullable final String chatId)
    {
        if (chatId == null || chatId.length() != CHAT_ID_HEX_LENGTH)
        {
            return null;
        }
        return chatId.toLowerCase(Locale.ROOT);
    }

    /** A test keeps the steps in its own memory; null goes back to the profile. */
    static void useStoreForTest(@Nullable final Store store)
    {
        synchronized (GroupPasswordJoin.class)
        {
            testStore = store;
            GROUPS.clear();
            source = null;
        }
    }

    @Nullable
    private static String read(final String key)
    {
        final Store store = testStore;
        return store != null ? store.read(key) : HelperGeneric.get_g_opts(key);
    }

    private static void write(final String key, @Nullable final String value)
    {
        final Store store = testStore;
        if (store != null)
        {
            store.write(key, value);
        }
        else if (value == null)
        {
            HelperGeneric.del_g_opts(key);
        }
        else
        {
            HelperGeneric.set_g_opts(key, value);
        }
    }

    /** The steps of the group of {@code chatId}, read from the profile at first use; caller holds the lock. */
    private static GroupPasswordJoin of(@NonNull final String key)
    {
        final Object now = testStore != null ? testStore : TrifaToxService.orma;
        if (now != source)
        {
            GROUPS.clear();
            source = now;
        }
        GroupPasswordJoin join = GROUPS.get(key);
        if (join == null)
        {
            join = fromSerialized(read(STORE_PREFIX + key));
            GROUPS.put(key, join);
        }
        return join;
    }

    /** Keeps what the steps of the group keep between starts; a group with nothing to keep has no row. */
    private static void save(@NonNull final String key, @NonNull final GroupPasswordJoin join)
    {
        write(STORE_PREFIX + key, join.keepsAnything() ? join.serialized() : null);
    }

    /** An invitation into the group came from the contact of {@code inviterKey}: a card, or taken by itself (9.5). */
    static Step invitedTo(@Nullable final String chatId, @Nullable final String inviterKey)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return step(null, CARD);
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            final Step step = join.invited(inviterKey);
            save(key, join);
            return step;
        }
    }

    /** Join on the card of {@code inviterKey}, with what was typed (null for Join). */
    static Step joinCard(@Nullable final String chatId, @Nullable final String inviterKey, @Nullable final String typed)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            final Typed t = typed == null ? new Typed("", true) : typed(typed);
            return t.fits ? step(t.clean, TAKE) : step(null, REFUSE_TOO_LONG);
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            if (inviterKey != null && !inviterKey.isEmpty())
            {
                join.card = inviterKey;
            }
            final Step step = join.join(typed);
            save(key, join);
            return step;
        }
    }

    /** Rule 8: a join by its ID with a password keeps it for an invitation into the group. */
    static void keepForJoinById(@Nullable final String chatId, @Nullable final String password)
    {
        final String key = chatKey(chatId);
        final String clean = typed(password).clean;
        if (key == null || clean.isEmpty())
        {
            return;
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            join.held = clean;
            save(key, join);
        }
    }

    /** The members refused the group (section 4, rule 9.2 for its password). */
    static void refusedIn(@Nullable final String chatId, final boolean forPassword)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return;
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            join.refused(forPassword);
            save(key, join);
        }
    }

    /** Enter password for the group; the caller checked {@link #asksFor}. */
    static Step enterFor(@Nullable final String chatId, @Nullable final String typed)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return step(null, REFUSE_EMPTY);
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            final Step step = join.enter(typed);
            save(key, join);
            return step;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forgetRead()
    {
        synchronized (GroupPasswordJoin.class)
        {
            GROUPS.clear();
            source = null;
        }
    }

    /** The group synced, or was left: nothing of its invitation is kept (section 2, rule 6; 9.6). */
    static void forget(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return;
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            join.reset();
            join.inviter = null;
            join.card = null;
            GROUPS.remove(key);
            write(STORE_PREFIX + key, null);
        }
    }

    /** The globals key of what this device set as the password of a group it founded: "1" one, "0" none. */
    private static final String SET_HERE_PREFIX = "kq_group_password_set:";

    /**
     * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6; the coordinator's decision of 12.12.2026): whether the founder
     * set a password on this device, kept with the profile, never the password itself. toxcore says Set or None
     * (tox_group_get_password_size), which the native library of Android cannot call yet: until it can, the founder's
     * row says what this device set, and nothing for a group whose password was set elsewhere or before.
     */
    static void noteSetHere(@Nullable final String chatId, final boolean set)
    {
        final String key = chatKey(chatId);
        if (key != null)
        {
            synchronized (GroupPasswordJoin.class)
            {
                write(SET_HERE_PREFIX + key, set ? "1" : "0");
            }
        }
    }

    /** What {@link #noteSetHere} kept: true for a password, false for none, null when this device did not set it. */
    @Nullable
    static Boolean setHere(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return null;
        }
        final String value;
        synchronized (GroupPasswordJoin.class)
        {
            value = read(SET_HERE_PREFIX + key);
        }
        return "1".equals(value) ? Boolean.TRUE : ("0".equals(value) ? Boolean.FALSE : null);
    }

    /** The group was left or deleted: what this device set of its password goes. */
    static void forgetSetHere(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key != null)
        {
            synchronized (GroupPasswordJoin.class)
            {
                write(SET_HERE_PREFIX + key, null);
            }
        }
    }

    /** Whether anything is kept for the group, or Enter password offered. */
    static boolean keeps(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return false;
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            return join.keepsAnything() || join.asks;
        }
    }

    /** Whether Enter password is offered for the group: its last refusal was for the password (9.2). */
    static boolean asksFor(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return false;
        }
        synchronized (GroupPasswordJoin.class)
        {
            return of(key).asks;
        }
    }

    /** Whether a join by its ID after Enter password waits for an invitation into the group (9.5). */
    static boolean waitsFor(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return false;
        }
        synchronized (GroupPasswordJoin.class)
        {
            return of(key).waits;
        }
    }

    /** The password kept for the group, null for none (rule 8). */
    @Nullable
    static String heldFor(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return null;
        }
        synchronized (GroupPasswordJoin.class)
        {
            return of(key).held;
        }
    }

    /**
     * Rule 9.4: while a join by its ID after Enter password waits, the key of the contact the line asks ("" when no
     * invitation was taken, the line asks a member then); null while no such join waits.
     */
    @Nullable
    static String lineFor(@Nullable final String chatId)
    {
        final String key = chatKey(chatId);
        if (key == null)
        {
            return null;
        }
        synchronized (GroupPasswordJoin.class)
        {
            final GroupPasswordJoin join = of(key);
            if (!join.waits)
            {
                return null;
            }
            return join.line == null ? "" : join.line;
        }
    }
}
