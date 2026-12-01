package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;
import android.widget.EditText;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.Nullable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NAMES.md §3.3-§3.5): your own name, each finding of the audit a regression test.
 *
 * <ul>
 * <li>§3.3: every path that sets an own name checks it with validate_own_name, in the UI (the error under the field
 * while it is typed, the action off while the name is invalid) and before toxcore (the core refuses an invalid one):
 * the first launch, the old onboarding, the profile (inline and full screen), a group's own name, a contact's
 * nickname, the profile name the service sets, the names the groups get.</li>
 * <li>§3.4: the JNI of a join, a new group and an accepted invitation passes the names as standard UTF-8, not the
 * modified UTF-8 of GetStringUTFChars.</li>
 * <li>§3.5: a legacy own name is found and offered for fixing cleaned; what goes out by itself stays as it is until
 * the person saves another.</li>
 * </ul>
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class NamesOwnTest
{
    private static final String EMOJI_NAME = "Isa \ud83d\ude00";
    private static final String HYPHEN_DIGIT_NAME = "\u0418\u0441\u0430-2";
    private static final String CODE_DIR =
            "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/";

    private String savedName;
    private String savedToxId;

    @Before
    public void setUp()
    {
        savedName = TRIFAGlobals.global_my_name;
        savedToxId = TRIFAGlobals.global_my_toxid;
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_my_name = savedName;
        TRIFAGlobals.global_my_toxid = savedToxId;
    }

    @Test
    public void a_name_is_kept_only_when_valid_and_as_it_normalizes()
    {
        assertEquals("Isa", OwnNameField.nameToKeep(" Isa ", false));
        assertEquals("Is\u00e1", OwnNameField.nameToKeep("Isa\u0301", false));
        assertEquals("Isa Ali", OwnNameField.nameToKeep("Isa Ali\n", false));
        assertNull(OwnNameField.nameToKeep(EMOJI_NAME, false));
        assertNull(OwnNameField.nameToKeep("Isa<b>", false));
        assertNull(OwnNameField.nameToKeep("Isa  Ali", false));
        assertNull(OwnNameField.nameToKeep("  ", false));
        // A contact's nickname may be emptied: the contact's own name comes back.
        assertEquals("", OwnNameField.nameToKeep("  ", true));
        assertNull(OwnNameField.nameToKeep(HYPHEN_DIGIT_NAME, true));
        // KHANDAQ (names, 01.12.2026): digits, and a hyphen or an apostrophe between two letters, which go out in the
        // ASCII form; a name of digits alone has no letter.
        assertEquals("\u0418\u0441\u0430 2", OwnNameField.nameToKeep("\u0418\u0441\u0430 2", false));
        assertEquals("Umm-Ali O'Brien 92", OwnNameField.nameToKeep("Umm\u2010Ali O\u2019Brien 92", false));
        assertEquals("Umm-Ali O'Brien 92", HelperGroup.own_name_to_set("Umm\u2010Ali O\u2019Brien 92"));
        assertNull(OwnNameField.nameToKeep("1234", false));
        assertNull(OwnNameField.nameToKeep("-Isa", false));
        // The core refuses what the UI never offers.
        assertNull(HelperGroup.own_name_to_set(HYPHEN_DIGIT_NAME));
        assertNull(HelperGroup.own_name_to_set("1234"));
        assertNull(HelperGroup.own_name_to_set(null));
        assertEquals("Is\u00e1", HelperGroup.own_name_to_set("Isa\u0301"));
    }

    @Test
    public void what_goes_out_by_itself_stays_as_it_is_until_the_person_saves()
    {
        // A legacy name goes to the groups and their joins as today: trimmed, on one line.
        assertEquals(EMOJI_NAME, HelperGroup.own_name_to_announce(" " + EMOJI_NAME + "\n"));
        assertEquals("Is\u00e1", HelperGroup.own_name_to_announce(" Isa\u0301 "));
        TRIFAGlobals.global_my_toxid = "";
        TRIFAGlobals.global_my_name = EMOJI_NAME;
        assertEquals(EMOJI_NAME, HelperGroup.get_group_peer_join_name());
        TRIFAGlobals.global_my_name = "Isa\u0301";
        assertEquals("Is\u00e1", HelperGroup.get_group_peer_join_name());
        TRIFAGlobals.global_my_name = "";
        assertEquals("User", HelperGroup.get_group_peer_join_name());
    }

    @Test
    public void a_legacy_name_is_found_and_offered_cleaned()
    {
        final OwnNameLegacy.Target profile = OwnNameLegacy.find(EMOJI_NAME, null);
        assertNotNull(profile);
        assertNull(profile.groupId);
        assertEquals(EMOJI_NAME, profile.oldName);
        assertEquals("Isa", profile.suggestion());

        final Map<String, String> groups = new LinkedHashMap<>();
        groups.put("aa", "Omar");
        groups.put("bb", HYPHEN_DIGIT_NAME);
        final OwnNameLegacy.Target group = OwnNameLegacy.find("Isa", groups);
        assertNotNull(group);
        assertEquals("bb", group.groupId);
        assertEquals("\u0418\u0441\u0430 2", group.suggestion());

        // KHANDAQ (names, 01.12.2026): a name only contract v1 refused, for its digits or its hyphen, is an ordinary
        // name now: the band goes by itself.
        for (final String plain : new String[]{"\u0418\u0441\u04302", "Isa 92", "Jean-Luc", "O'Brien", "O\u2019Brien"})
        {
            assertNull(plain, OwnNameLegacy.find(plain, Collections.singletonMap("aa", plain)));
        }
        assertNull(OwnNameLegacy.find("Isa", Collections.singletonMap("aa", "Omar")));
        // No name yet is no legacy name.
        assertNull(OwnNameLegacy.find("", null));
        assertNull(OwnNameLegacy.find(null, null));
        // A name that cleans to nothing: the editor starts empty, with the error of an empty name.
        assertEquals("", OwnNameLegacy.find("\ud83d\ude00", null).suggestion());
    }

    @Test
    public void the_band_asks_again_when_an_own_name_is_saved()
    {
        final int[] asked = {0};
        final Runnable band = () -> asked[0]++;
        OwnNameLegacy.listen(band);
        try
        {
            OwnNameLegacy.ownNameSaved();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, asked[0]);
            // Another band's stop leaves this one listening.
            OwnNameLegacy.stopListening(() -> { });
            OwnNameLegacy.ownNameSaved();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(2, asked[0]);
        }
        finally
        {
            OwnNameLegacy.stopListening(band);
        }
        OwnNameLegacy.ownNameSaved();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, asked[0]);
    }

    @Test
    public void the_field_turns_the_action_off_at_once_and_says_the_error_after_a_pause()
    {
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final EditText edit = new EditText(context);
        final List<Boolean> valid = new ArrayList<>();
        final List<CharSequence> errors = new ArrayList<>();
        final OwnNameField check = OwnNameField.watch(edit, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean ok)
            {
                valid.add(ok);
            }

            @Override
            public void onError(@Nullable final CharSequence error)
            {
                errors.add(error);
            }
        });
        // An empty field: no action, and no error before anything is typed.
        assertEquals(Collections.singletonList(false), valid);
        assertTrue(errors.isEmpty());

        edit.setText("Isa-");
        assertFalse(valid.get(valid.size() - 1));
        assertTrue("no error before the pause", errors.isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OwnNameField.ERROR_DELAY_MS));
        final CharSequence said = errors.get(errors.size() - 1);
        assertNotNull(said);
        assertEquals(NameRulesText.message(context, NameRules.validateOwnName("Isa-", NameRules.Kind.DISPLAY)),
                     said.toString());
        assertTrue(said.toString(), said.toString().contains("\u2068-\u2069"));

        edit.setText("Isa");
        assertTrue(valid.get(valid.size() - 1));
        assertNull("a valid name takes the error away at once", errors.get(errors.size() - 1));
        assertEquals("Isa", check.validName());

        check.stop();
        final int calls = valid.size();
        edit.setText("Isa-");
        assertEquals(calls, valid.size());
    }

    @Test
    public void every_path_that_sets_an_own_name_checks_it() throws Exception
    {
        contains("AirFirstLaunchActivity.java", "OwnNameField.watch(nameField.edit,",
                 "OwnNameField.nameToKeep(nameField.text(), false)");
        contains("CreateProfileActivity.java", "OwnNameField.watch(nameField,", "nameCheck.validName()");
        contains("ProfileContentFragment.java", "HelperGroup.own_name_to_set(nick)",
                 "NameRules.validateOwnName(text, NameRules.Kind.DISPLAY)",
                 "set_own_profile_name(requireContext(), mynick_edittext.getText().toString())");
        contains("ProfileFieldEditActivity.java", "isName ? watchName(field, save) : null", "nameCheck.validName()");
        contains("AirYouScreen.java", "OwnNameField.watch(nameField,");
        contains("GroupInfoActivity.java", "nameCheck = OwnNameField.watch(edit,",
                 "if (HelperGroup.own_name_to_set(name) == null)",
                 "NameRules.validateOwnName(text, NameRules.Kind.DISPLAY)");
        contains("AirChatPanel.java", "OwnNameField.nameToKeep(String.valueOf(input.getText()), true)",
                 "OwnNameField.watchAlias(input,");
        contains("FriendInfoActivity.java", "OwnNameField.nameToKeep(alias_text.getText().toString(), true)",
                 "OwnNameField.watchAlias(alias_text,");
        contains("TrifaToxService.java", "HelperGroup.own_name_to_set(onboarding_name)");
        contains("HelperGroup.java", "final String sanitized = own_name_to_announce(name);",
                 "tox_group_self_set_name(group_num, own_name_to_announce(nick));",
                 "return own_name_to_announce(peer_name);");
        contains("AirFragment.java", "OwnNameLegacy.findNow()", "ProfileFieldEditActivity.EXTRA_LEGACY_NAME",
                 "GroupInfoActivity.EXTRA_FIX_SELF_NAME", "OwnNameLegacy.listen(ownNameSaved);",
                 "OwnNameLegacy.stopListening(ownNameSaved);", "if (!Objects.equals(ownName, checkedOwnName))");
        contains("ProfileContentFragment.java", "OwnNameLegacy.ownNameSaved();");
    }

    @Test
    public void the_jni_passes_the_names_of_a_join_a_new_group_and_an_invitation_as_utf8() throws Exception
    {
        final String jni = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(
                "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c").toPath()), StandardCharsets.UTF_8);
        for (final String function : new String[]{"tox_1group_1join(", "tox_1group_1new(",
                                                  "tox_1group_1invite_1accept("})
        {
            final int start = jni.indexOf("Java_com_zoffcc_applications_trifa_MainActivity_" + function);
            assertTrue(function, start >= 0);
            final String body = jni.substring(start, jni.indexOf("\n}\n", start));
            assertFalse(function, body.contains("GetStringUTFChars(env, my_peer_name"));
            assertTrue(function, body.contains("jni_get_java_utf8_bytes(env, (jstring)my_peer_name,"));
            assertTrue(function, body.contains("jni_release_java_utf8_bytes(env, &my_peer_name_utf8);"));
        }
        assertFalse(jni.contains("GetStringUTFChars(env, group_name"));
    }

    private static void contains(final String file, final String... parts) throws Exception
    {
        final String code = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(CODE_DIR + file).toPath()),
                                       StandardCharsets.UTF_8);
        for (final String part : parts)
        {
            assertTrue(file + " lacks: " + part, code.contains(part));
        }
    }
}
