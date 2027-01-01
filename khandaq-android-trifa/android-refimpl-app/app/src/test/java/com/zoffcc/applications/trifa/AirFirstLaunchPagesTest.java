package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C01 start): the first launch as the kit's pages. The steps of making a profile (the name, the
 * password) are counted over the pages in words and bars; the bar names what is done; every page has its main action
 * under its fields, with the reason it waits; moving a profile in waits at the foot of the first page. Unit tests run
 * without the app's resources, so the wiring is checked in the source.
 */
public class AirFirstLaunchPagesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void two_steps_are_counted_over_the_pages_in_words()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains("private static final int STEPS = 2;"));
        assertTrue(first.contains("column.addView(progress, AirScreenKit.matchWidth());"));
        assertFalse("the steps left the bar", first.contains("air_screen_toolbar"));
        assertFalse("the ID page counts no step",
                    BubbleTokens.read(JAVA + "AirIdReadyActivity.java").contains("AirStepKit.Progress"));
        final String kit = BubbleTokens.read(JAVA + "AirStepKit.java");
        assertTrue(kit.contains("words.setText(said);\n            setContentDescription(said);"));
        assertTrue("the words are said once, for the whole",
                   kit.contains("words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);"));
    }

    @Test
    public void every_page_has_its_main_action_under_its_fields()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains(
                "bars[PAGE_NAME] = new AirStepKit.MainBar(page, getString(R.string.air_first_next),"));
        assertTrue(first.contains(
                "bars[PAGE_PASSWORD] = new AirStepKit.MainBar(page, getString(R.string.air_first_create),"));
        assertTrue(first.contains(
                "bars[PAGE_IMPORT] = new AirStepKit.MainBar(page, getString(R.string.air_import_confirm),"));
        assertFalse("the bar above the keyboard is not used here", first.contains("new AirStepKit.MainBar(this,"));
        assertTrue(first.contains("final AirStepKit.MainBar bar = bars[page];"));
        assertTrue(first.contains("bars[page].setBusy(words);"));
        final String kit = BubbleTokens.read(JAVA + "AirStepKit.java");
        assertTrue("the page's action is the accent button",
                   kit.contains("this(AirScreenKit.accentButton(page.getContext(), label, 0),"));
        assertTrue("the other pages keep the bar above the keyboard",
                   kit.contains("final LinearLayout bottom = activity.findViewById(R.id.air_screen_bottom);"));
    }

    @Test
    public void the_bar_names_what_is_done_in_every_language()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains("actionBar.setTitle(target == PAGE_NAME ? R.string.air_first_new_profile"));
        assertTrue(first.contains(": target == PAGE_PASSWORD ? R.string.air_first_password_set"));
        int locales = 0;
        final File[] folders = new File(root()).listFiles();
        assertTrue(folders != null);
        for (File folder : folders)
        {
            final File strings = new File(folder, "strings_air_start.xml");
            if (!strings.isFile())
            {
                continue;
            }
            final String xml = BubbleTokens.read(RES + folder.getName() + "/strings_air_start.xml");
            assertTrue(folder.getName(), xml.contains("<string name=\"air_first_new_profile\">"));
            locales++;
        }
        assertEquals(37, locales);
    }

    @Test
    public void moving_a_profile_in_waits_at_the_foot_of_the_first_page()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        final int start = first.indexOf("private View buildNamePage()");
        final String page = first.substring(start, first.indexOf("\n    }\n", start));
        final int next = page.indexOf("bars[PAGE_NAME] = new AirStepKit.MainBar(");
        final int rest = page.indexOf("page.addView(rest,");
        final int row = page.indexOf(
                "moveButton = new AirSettingRow(this, getString(R.string.air_first_move_profile), true);");
        assertTrue(next > 0 && rest > next && row > rest);
        assertTrue(page.contains("moveButton.icon(R.drawable.kq_ic_arrow_left_right);"));
        assertTrue(page.contains("moveButton.setOnClickListener(v -> pickFile());"));
        assertTrue("the name field is the kit's", page.contains("nameField.pageLook(R.drawable.kq_ic_pencil);"));
        // W3: under the form, as the kit's start: Move a profile, then "Have an invitation link?" (the kit's Sign in
        // is kit-only: the first page opens only when this device holds no profile to sign in to).
        final int invite = page.indexOf("inviteLink = AirScreenKit.linkButton(this, "
                                        + "getString(R.string.link_paste_question), R.drawable.kq_ic_link);");
        assertTrue(invite > row);
        assertFalse("the link says its own words, as on iOS; Paste says its own",
                    page.contains("inviteLink.setContentDescription("));
        assertTrue(page.indexOf("page.addView(inviteLink, inviteParams);") > invite);
        assertFalse(page.contains("air_signin_go"));
        // W1: the first page opens with no focus and no keyboard, its links in view; a tap on the field types.
        final int show = first.indexOf("private void showPage(final int target, final boolean animate)");
        final String showPage = first.substring(show, first.indexOf("\n    }\n", show));
        assertFalse(showPage.contains("showKeyboard("));
        assertTrue(showPage.contains("hideKeyboard();"));
        assertTrue(first.contains("column.setFocusableInTouchMode(true);"));
    }

    /**
     * KHANDAQ (links, docs/LINKS.md section 9.2; 26.12.2026): the words of "Have an invitation link?", of its Paste
     * and of the line under it are the ones the page had, in every language: nothing new to translate.
     */
    @Test
    public void the_words_of_the_invitation_are_in_every_language()
    {
        int locales = 0;
        final File[] folders = new File(root()).listFiles();
        assertTrue(folders != null);
        for (File folder : folders)
        {
            if (!new File(folder, "strings_links.xml").isFile())
            {
                continue;
            }
            final String links = BubbleTokens.read(RES + folder.getName() + "/strings_links.xml");
            assertTrue(folder.getName(), links.contains("<string name=\"link_paste_question\">"));
            assertTrue(folder.getName(), links.contains("<string name=\"link_paste_button\">"));
            assertTrue(folder.getName(), BubbleTokens.read(RES + folder.getName() + "/strings_air_start.xml")
                    .contains("<string name=\"air_first_invite_note\">"));
            locales++;
        }
        assertEquals(37, locales);
    }

    @Test
    public void the_password_page_offers_the_way_without_one_and_says_what_it_means()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        final int start = first.indexOf("private View buildPasswordPage()");
        final String page = first.substring(start, first.indexOf("\n    }\n", start));
        assertTrue(page.contains("AirScreenKit.heroTile(this, R.drawable.kq_ic_lock_keyhole, R.color.kq_sunken,"));
        final int fields = page.indexOf("page.addView(passwordFields,");
        final int note = page.indexOf("page.addView(modeNote,");
        final int create = page.indexOf("bars[PAGE_PASSWORD] = new AirStepKit.MainBar(");
        final int link = page.indexOf("page.addView(modeLink,");
        assertTrue("the meaning stands over Create profile, the other way under it",
                   fields > 0 && note > fields && create > note && link > create);
        assertTrue(page.contains("modeLink.setOnClickListener(v -> choose(!withPassword));"));
        final int update = first.indexOf("private void updateChoice(final boolean animate)");
        final String choice = first.substring(update, first.indexOf("\n    }\n", update));
        assertTrue(choice.contains("modeLink.setText(withPassword ? R.string.air_first_password_skip"
                                   + " : R.string.air_first_password_set);"));
        assertTrue(choice.contains("modeNote.setText(withPassword ? R.string.air_first_password_set_detail"));
        assertTrue(choice.contains(": R.string.air_first_password_skip_detail);"));
        assertTrue("busy, the way cannot change", first.contains("modeLink.setEnabled(!busy);"));
        assertTrue("the meaning is said when it changes", page.contains(
                "ViewCompat.setAccessibilityLiveRegion(modeNote, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);"));
    }

    @Test
    public void the_id_page_is_the_kits_with_the_code_the_name_the_id_and_its_actions()
    {
        final String page = BubbleTokens.read(JAVA + "AirIdReadyActivity.java");
        assertTrue("the bar says the page", page.contains("actionBar.setTitle(R.string.air_first_id_title);"));
        assertTrue("Done at the bar's end leaves as Back does",
                   page.contains("barLink(R.string.air_nc_done, () -> getOnBackPressedDispatcher().onBackPressed());"));
        assertTrue(BubbleTokens.read(JAVA + "AirScreenActivity.java")
                               .contains("Gravity.END | Gravity.CENTER_VERTICAL));"));
        final int code = page.indexOf("column.addView(card, cardParams);");
        final int name = page.indexOf("column.addView(name, spaced(");
        final int body = page.indexOf("getString(R.string.air_first_id_body)");
        final int id = page.indexOf("column.addView(idHolder, spaced(");
        final int actions = page.indexOf("column.addView(AirScreenKit.buttonRow(this, share, copy), spaced(");
        assertTrue("the code, whose it is, what to do, the ID, then Share and Copy ID",
                   code > 0 && name > code && body > name && id > body && actions > id);
        assertFalse("the invitation is the first page's (W3)", page.contains("R.string.link_paste_question"));
        assertTrue(page.contains("AirStepKit.idCard(this, getString(R.string.air_id_card_title), id, groups)"));
        // W1: the name under the code, asked again until Tox holds it; the code takes it then.
        final String poll = page.substring(page.indexOf("private final Runnable namePoll"),
                                           page.indexOf("static boolean openIfPending(")).replaceAll("\\s+", "");
        assertTrue(poll.contains("if(hasName()){showName();if(shownId!=null){drawQr(shownId);}}"
                                 + "elseif(--namePollsLeft>0){main.postDelayed(this,POLL_MS);}"));
        // At most 10 seconds each time the page is shown, and never while it is stopped.
        assertTrue(page.contains("private static final int NAME_POLLS = 40;"));
        assertTrue(page.contains("private static final long POLL_MS = 250;"));
        final String flat = page.replaceAll("\\s+", "");
        assertTrue(flat.contains("privatevoidaskForName(){main.removeCallbacks(namePoll);"
                                 + "if(shownId!=null&&!hasName()){namePollsLeft=NAME_POLLS;"
                                 + "main.postDelayed(namePoll,POLL_MS);}}"));
        assertTrue(flat.contains("protectedvoidonStart(){super.onStart();askForName();}"));
        assertTrue(flat.contains("protectedvoidonStop(){main.removeCallbacks(namePoll);super.onStop();}"));
        assertTrue(flat.contains("main.removeCallbacksAndMessages(null);"));
        assertTrue("both wait for the ID", page.contains("share.setEnabled(true);\n        copy.setEnabled(true);"));
        assertTrue(page.contains("new AirStepKit.MainBar(this, getString(R.string.air_first_add_person),"
                                 + " R.drawable.kq_ic_user_round_plus,"));
        final String copy = page.substring(page.indexOf("private void copyId()"));
        assertTrue("Copy ID copies what Copy ID of You copies",
                   copy.contains("final String id = shownId == null ? null : idNow();"));
        assertTrue(copy.contains("ClipData.newPlainText(getString(R.string.profile_label_myid), id)"));
        final String kit = BubbleTokens.read(JAVA + "AirStepKit.java");
        assertTrue("the ID card's groups stay left to right",
                   kit.contains("final IdGroups line = new IdGroups(context, CARD_GROUPS);"));
        assertTrue(kit.contains("private static final int CARD_GROUPS = 8;"));
        assertTrue("and are read as one, with the title", kit.contains(
                "card.setContentDescription(title + SpokenJoin.of(context).label"
                + " + AirConversationModel.keyLines(id, 0));"));
    }

    @Test
    public void the_sign_in_page_is_the_kits_with_log_in_under_the_field()
    {
        final String page = BubbleTokens.read(JAVA + "CheckPasswordActivity.java");
        assertFalse("the bar is closed, with its title", page.contains("actionBar.setTitle(null);"));
        // Once: the page of a profile that opens is the launch screen, without the bar (SignInOpeningTest).
        assertEquals(1, count(page, "actionBar.setTitle(R.string.air_signin_go);"));
        final int start = page.indexOf("private void keyRead(@Nullable final KeyRead read)");
        final String read = page.substring(start, page.indexOf("\n    }\n", start));
        final int portrait = read.indexOf("addPortrait(name);");
        final int name = read.indexOf("column.addView(nameView, spaced(");
        final int label = read.indexOf("column.addView(label, spaced(");
        final int field = read.indexOf("column.addView(field, spaced(");
        final int note = read.indexOf("column.addView(note, spaced(");
        final int logIn = read.indexOf("bar = new AirStepKit.MainBar(column, getString(R.string.air_signin_go),"
                                       + " mainGap(), this::signIn);");
        final int forgot = read.indexOf("column.addView(forgotButton, spaced(");
        assertTrue("tile, name, the labelled field, its note, Log in, Forgot the password?",
                   portrait > 0 && name > portrait && label > name && field > label && note > field && logIn > note
                   && forgot > logIn);
        assertTrue(read.contains("field.pageLook(0);"));
        assertTrue("the label names the field for TalkBack without being read twice",
                   read.contains("label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        final int noPassword = read.indexOf("bar = new AirStepKit.MainBar(column, getString(R.string.air_signin_go),"
                                            + " mainGap(),\n                                         () -> "
                                            + "logInWithoutPassword(profileKey, reason));");
        assertTrue("without a password, Log in stands over Update, and Set aside and create new",
                   noPassword > 0 && read.indexOf("addNotOpenedWays();") > noPassword);
        assertFalse("the bar above the keyboard is not used here", page.contains("new AirStepKit.MainBar(this,"));
        final String tile = page.substring(page.indexOf("private void addPortrait("));
        assertTrue("initials only: the photo is in the profile, not open yet",
                   tile.contains("portrait.bind(AirTileView.Kind.ME, name, 0);"));
        assertTrue(tile.contains("if (TextUtils.isEmpty(name))\n        {\n            return;"));
    }

    @Test
    public void the_file_s_page_asks_whether_it_is_yours_and_shows_the_name_and_the_whole_id()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue("the bar asks, as the kit's", first.contains(": R.string.air_import_preview_title);"));
        assertTrue("the window names what is done", first.contains(": R.string.air_import_title;"));
        assertTrue(first.contains("ViewCompat.setAccessibilityPaneTitle(pages[PAGE_IMPORT],"
                                  + " getString(R.string.air_import_preview_title));"));
        final int start = first.indexOf("private void fillImportPage(final ToxSaveSummary summary)");
        final String page = first.substring(start, first.indexOf("\n    }\n", start));
        final int tile = page.indexOf("portrait.bind(AirTileView.Kind.ME, summary.name, 0);");
        final int name = page.indexOf("importColumn.addView(name,");
        final int body = page.indexOf("getString(R.string.air_import_preview_body)");
        final int id = page.indexOf("AirStepKit.idCard(this, getString(R.string.profile_label_myid), id, null)");
        final int key = page.indexOf("getString(R.string.air_import_device_key)");
        assertTrue("tile, name, what to check, the ID, the key kept here",
                   tile > 0 && name > tile && body > name && id > body && key > id);
        assertTrue("TalkBack says it is the name", page.contains(
                "name.setContentDescription(getString(R.string.air_import_name) + SpokenJoin.of(this).label"
                + " + name.getText());"));
        assertTrue(page.contains("final String id = summary.toxId.substring(0, ToxSaveSummary.ID_HEX_LENGTH);"));
        assertFalse("the three-part plate is gone", BubbleTokens.read(JAVA + "AirStepKit.java").contains("idPlate"));
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }

    private static String root()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        return new File(RES).isDirectory() ? RES : "app/" + RES;
    }
}
