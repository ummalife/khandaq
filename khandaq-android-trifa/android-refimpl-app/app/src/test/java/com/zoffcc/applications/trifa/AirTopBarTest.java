package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, the kit's Chats: .word): the top bar of Chats is the Khandaq mark and word, Lock while a PIN
 * lock is on, your photo with the dot of your node and Compose; Settings is a tab, and your name and the state of your
 * node moved to the profile card at the top of it (E4), where nothing of them was lost.
 */
public class AirTopBarTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_bar_stands_as_the_kit_draws_it()
    {
        final String layout = read(RES + "layout/fragment_air.xml");
        final int row = layout.indexOf("android:id=\"@+id/air_top_row\"");
        final int end = layout.indexOf("android:id=\"@+id/air_command_row\"");
        assertTrue(row > 0 && end > row);
        final String bar = layout.substring(row, end);
        final String[] order = {"@+id/air_brand_mark", "@+id/air_brand_word", "@+id/air_lock", "@+id/air_you\"",
                                "@+id/air_you_tile", "@+id/air_create"};
        int at = 0;
        for (final String id : order)
        {
            final int next = bar.indexOf(id, at);
            assertTrue(id + " in its place", next >= at);
            at = next;
        }
        assertTrue(bar.contains("android:minHeight=\"@dimen/kq_size_bar_android\""));
        assertTrue(bar.contains("android:src=\"@drawable/kq_brand_mark\""));
        assertTrue(bar.contains("android:text=\"@string/app_name\""));
        assertTrue("the word is Latin in every language", bar.contains("android:textDirection=\"ltr\""));
        assertTrue("TalkBack reads it as the heading", bar.contains("android:accessibilityHeading=\"true\""));
        assertTrue(bar.contains("android:layout_width=\"@dimen/kq_size_target_android\""));
        assertTrue(bar.contains("android:layout_width=\"@dimen/kq_size_tile_header\""));
        assertTrue(bar.contains("android:src=\"@drawable/kq_ic_square_pen\""));
        assertTrue("Compose in the accent", bar.contains("android:tint=\"?attr/kqAccent\""));
        assertFalse("Settings is a tab", layout.contains("air_settings"));
        assertFalse("the name moved to Settings", layout.contains("air_you_name"));
        assertFalse("the line of the node moved to Settings", layout.contains("air_net_row"));
        final String type = read(RES + "values/air_type.xml");
        assertTrue(type.contains("<style name=\"TextAppearance.KQ.Air.Wordmark\" parent=\"TextAppearance.KQ.Display\">"));
        assertTrue(type.contains("<item name=\"android:letterSpacing\">-0.05</item>"));
    }

    @Test
    public void the_photo_opens_my_profile_with_the_dot_of_the_node_and_compose_the_create_sheet()
    {
        final String fragment = bare(read(JAVA + "AirFragment.java"));
        assertTrue(fragment.contains("activity.open_profile_activity();"));
        assertTrue(fragment.contains("youTile.setPresence(network.isOnline(),AirUi.color(context,R.color.kq_surface),"
                                     + "boundNetwork!=null);"));
        assertTrue(fragment.contains("you.setContentDescription(getString(R.string.air_you)+\",\"+name+\",\"+"
                                     + "AirUi.networkText(context,network));"));
        assertTrue(fragment.contains("root.findViewById(R.id.air_create).setOnClickListener(v->showCreateSheet());"));
        assertFalse(fragment.contains("R.id.air_settings"));
        assertFalse(read(JAVA + "MainActivity.java").contains("void open_settings_screen()"));
    }

    @Test
    public void the_profile_card_stands_first_in_settings()
    {
        final String settings = read(JAVA + "SettingsTabFragment.java");
        final int card = settings.indexOf("AirScreenKit.addSection(column, null, null, "
                                          + "AirScreenKit.plateOf(context, profileCard.view()));");
        final int sections = settings.indexOf("for (final List<SettingsSection> group : SettingsSection.groups(");
        assertTrue(card > 0 && sections > card);
        assertTrue(settings.contains("((MainActivity) activity).open_profile_activity();"));
        assertTrue(settings.contains("AirQrFullScreen.showOwn(activity, OwnLink.of(id, own), own, id);"));
        // From memory only: the name and photo the list holds, the node as the Network screen reads it.
        final String show = bare(ChatPinsTest.body(settings, "private void showProfileCard(final boolean animated)"));
        assertTrue(show.contains("finalAirRepository.Datadata=AirRepository.snapshot();"));
        assertTrue(show.contains("AirNetworkActivity.stateNow()"));
        assertTrue(show.contains("ProfileContentFragment.myIdNow()!=null"));
        // It follows the node at the pace of the Connection row, while Settings is on screen.
        final String poll = bare(settings.substring(settings.indexOf("private final Runnable connectionPoll")));
        assertTrue(poll.startsWith("privatefinalRunnableconnectionPoll=newRunnable(){@Overridepublicvoidrun(){"
                                   + "if(!isAdded()){return;}showProfileCard(true);"));
        final String card2 = bare(read(JAVA + "AirProfileCard.java"));
        assertTrue(card2.contains("card.owner.setOnClickListener(v->actions.openProfile());"));
        assertTrue(card2.contains("card.qr.setOnClickListener(v->actions.showQr());"));
        assertTrue("no ID yet, no code to show", card2.contains("qr.setEnabled(qrReady);"));
        assertTrue("the words cross-fade, at once with reduced motion",
                   card2.contains("if(animated&&!AirUi.reducedMotion()&&netText.isLaidOut())"));
    }

    /**
     * KHANDAQ (redesign v2, C02, W1): the kit's scan glyph at the end of the search field while it is empty, a target
     * of 48 named Scan QR; what it reads goes on the line when it is an ID or a group key, else to the router.
     */
    @Test
    public void the_search_field_ends_in_the_scan_glyph()
    {
        // KHANDAQ (redesign v2, C02): the shared field (AirQueryField) with its glyph of the screen's at the end.
        final String layout = read("src/main/res/layout/fragment_air.xml");
        final int box = layout.indexOf("android:id=\"@+id/air_command_box\"");
        assertTrue(box > 0);
        assertTrue(layout.substring(box, layout.indexOf("/>", box)).contains("layout=\"@layout/air_query_field\""));
        final String field = read("src/main/res/layout/air_query_field.xml");
        final int clear = field.indexOf("android:id=\"@+id/air_query_clear\"");
        final int action = field.indexOf("android:id=\"@+id/air_query_action\"");
        assertTrue(clear > 0 && action > clear);
        final String button = field.substring(action, field.indexOf("/>", action));
        assertTrue(button.contains("style=\"@style/Widget.KQ.Air.IconButton\""));
        assertTrue(button.contains("android:visibility=\"gone\""));
        final String air = bare(read(JAVA + "AirFragment.java"));
        assertTrue(air.contains("field.action(R.drawable.kq_ic_scan_qr_code,R.string.air_nc_scan,"
                                + "()->scanner.launch(newIntent(requireContext(),QrScanActivity.class)));"));
        assertTrue(air.contains("finalAirQueryFieldfield=AirQueryField.bind(box);command=field.input;"));
        // The line takes IDs and commands: no suggestions, no full-screen field of the keyboard, nothing learnt.
        assertTrue(air.contains("words.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);"));
        assertTrue(air.contains("words.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_EXTRACT_UI"
                                + "|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);"));
        assertTrue(air.contains("words.setHint(R.string.air_command_placeholder);"));
        assertFalse(air.contains("commandScan.setVisibility("));
        assertTrue(air.contains("finalStringline=AirNewContactModel.pastedCommand(text,"
                                + "ShareActivity::parseKhandaqGroupId);"));
        assertTrue(air.contains("LinkRouter.open(activity,text);"));
    }
}
