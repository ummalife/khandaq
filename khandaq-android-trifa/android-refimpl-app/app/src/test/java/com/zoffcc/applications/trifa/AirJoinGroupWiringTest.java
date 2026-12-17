package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02; main, 17.12.2026): Join a group, as iOS's AirJoinGroupController. It joins the way the
 * command line's group row does (E3): HelperGroup.join_public_group_by_id with the password, off the main thread, the
 * group opening once joined and a refusal said under Join; a group already here opens instead; Join waits for a whole
 * key and says why; the key comes typed, pasted (a link read as its key) or from a QR code by the camera or a photo.
 */
public class AirJoinGroupWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String screen()
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirJoinGroupActivity.java"));
    }

    @Test
    public void join_goes_the_way_of_the_command_line_off_the_main_thread()
    {
        final String join = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirJoinGroupActivity.java"),
                                                                "private void startJoin()"));
        ChatPinsTest.assertInOrder(join, "finalStringkey=verdict==null?null:verdict.joinKey();",
                                   "if(key==null||joining!=null){return;}",
                                   "finalStringpass=typed.isEmpty()?null:typed;", "joining=key;", "newThread(()->{",
                                   "HelperGroup.join_public_group_by_id(key,pass,false,words->refusal[0]=words);",
                                   "handler.post(()->onJoined(key,joined,refusal[0]));");
        // The same join as the line's row (AirFragment.onGroupKeyRow).
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFragment.java"))
                               .contains("HelperGroup.join_public_group_by_id(key,null,false);"));
        final String done = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirJoinGroupActivity.java"),
                                                                "private void onJoined("));
        ChatPinsTest.assertInOrder(done, "if(joined){GroupListHolder.open_group_chat(this,key.toLowerCase(Locale.ROOT));"
                                         + "finish();return;}",
                                   "AirUi.sayOnLine(why,refusal!=null?refusal:getString(R.string.air_cmd_group_failed),"
                                   + "true);");
    }

    @Test
    public void the_key_s_verdict_drives_the_note_open_and_join()
    {
        final String s = screen();
        assertTrue(s.contains("verdict=AirGroupKeyVerdict.of(String.valueOf(keyField.getText()),HelperGroup::is_member);"));
        assertTrue(s.contains("returngetString(R.string.air_join_key_partial_format,verdict.typed);"));
        assertTrue(s.contains("returngetString(R.string.air_join_key_person);"));
        assertTrue(s.contains("returngetString(R.string.air_join_key_not_key);"));
        assertTrue(s.contains("returngetString(R.string.air_join_key_member);"));
        assertTrue(s.contains("openLine.setVisibility(verdict.kind==AirGroupKeyVerdict.Kind.MEMBER?View.VISIBLE:"
                              + "View.GONE);"));
        assertTrue(s.contains("finalbooleanready=verdict!=null&&verdict.joinKey()!=null&&joining==null;"));
        assertTrue(s.contains("AirUi.sayOnLine(why,getString(R.string.air_join_why_key),false);"));
        // A link pasted or scanned reads as its key.
        assertTrue(s.contains("finalStringlinked=ShareActivity.parseKhandaqGroupId(raw.trim());"));
        assertTrue(s.contains("scanner.launch(newIntent(this,QrScanActivity.class));"));
        assertTrue(s.contains("QrImageDecoder.decodeFromUri(this,uri,"));
    }

    @Test
    public void the_password_is_a_group_s_and_the_screen_is_registered()
    {
        final String s = screen();
        assertTrue(s.contains("password=newAirStepKit.LineField(this,getString(R.string.air_join_password_placeholder),"
                              + "true).pageLook(0);"));
        assertTrue(s.contains("password.limitBytes(PASSWORD_MAX_BYTES);"));
        assertTrue(s.contains("privatestaticfinalintPASSWORD_MAX_BYTES=32;"));
        assertTrue(ChatPinsTest.read("src/main/AndroidManifest.xml")
                               .contains("android:name=\"com.zoffcc.applications.trifa.AirJoinGroupActivity\""));
        // Written by hand where iOS's words are the truth (en, ru, ar, zh); the other languages come from the TM.
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String strings = ChatPinsTest.read("src/main/res/" + folder + "/strings_air.xml");
            assertTrue(folder, strings.contains("<string name=\"air_join_title\">"));
            assertTrue(folder, strings.contains("<string name=\"air_join_key_partial_format\">"));
            assertFalse(folder, strings.contains("air_join_key_partial_format\">%d"));
        }
    }
}
