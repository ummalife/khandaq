package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (links, task 11): where the links code is wired into the app, read from the sources and the manifest, which
 * the unit tests cannot run (docs/LINKS.md §3, §5, §8, §9, §13).
 */
public class LinkWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test
    public void link_activity_takes_the_three_view_filters_and_share_none()
    {
        final Element link = activity("com.zoffcc.applications.trifa.LinkActivity");
        assertEquals("true", link.getAttributeNS(ANDROID, "exported"));
        assertEquals("true", link.getAttributeNS(ANDROID, "noHistory"));
        assertEquals("@android:style/Theme.NoDisplay", link.getAttributeNS(ANDROID, "theme"));
        final List<String> filters = new ArrayList<>();
        final NodeList list = link.getElementsByTagName("intent-filter");
        for (int i = 0; i < list.getLength(); i++)
        {
            final Element filter = (Element) list.item(i);
            assertEquals(Collections.singletonList("android.intent.action.VIEW"), names(filter, "action"));
            assertEquals(Arrays.asList("android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"),
                         names(filter, "category"));
            final Element data = (Element) filter.getElementsByTagName("data").item(0);
            filters.add(filter.getAttributeNS(ANDROID, "autoVerify") + "|" + data.getAttributeNS(ANDROID, "scheme")
                        + "|" + data.getAttributeNS(ANDROID, "host") + "|"
                        + data.getAttributeNS(ANDROID, "pathPattern"));
        }
        // The App Link is verified; /u, /g and any kind added later: one letter of a path, as in assetlinks.json.
        assertEquals(Arrays.asList("true|https|khandaq.org|/.", "|khandaq||", "|tox||"), filters);

        final Element share = activity("com.zoffcc.applications.trifa.ShareActivity");
        final NodeList actions = share.getElementsByTagName("action");
        for (int i = 0; i < actions.getLength(); i++)
        {
            assertFalse(((Element) actions.item(i)).getAttributeNS(ANDROID, "name").endsWith(".VIEW"));
        }
        final Element card = activity("com.zoffcc.applications.trifa.LinkCardActivity");
        assertEquals("false", card.getAttributeNS(ANDROID, "exported"));
        assertEquals("singleTop", card.getAttributeNS(ANDROID, "launchMode"));
    }

    @Test
    public void links_do_not_ask_the_share_setting_and_a_second_share_is_not_dropped()
    {
        for (final String name : new String[]{"LinkActivity.java", "LinkRouter.java", "KhandaqLink.java"})
        {
            assertFalse(name, code(name).contains("PREF__allow_file_sharing_to_trifa_via_intent"));
        }
        final String share = bare(code("ShareActivity.java"));
        assertFalse(share.contains("ACTION_VIEW"));
        assertTrue(share.contains(bare("protected void onNewIntent(Intent intent) { super.onNewIntent(intent);"
                                       + " setIntent(intent);")));
        assertTrue(share.contains(bare("handleShare(intent); }")));
        // KHANDAQ (GRP-16): the list opens from onCreate through ShareTold, only for a share not sent yet.
        assertTrue(share.contains(bare("HelperGeneric.logI(TAG, \"onCreate\"); told.takeUp(savedInstanceState); }")));
        assertTrue(share.contains(bare("public void list() { handleShare(getIntent()); }")));
        assertFalse(new File(JAVA + "ToxLink.java").exists());
    }

    @Test
    public void the_main_screen_delivers_a_waiting_link_on_a_cold_start_and_on_every_resume()
    {
        final String main = bare(code("MainActivity.java"));
        // Cold: onResume runs before the database; onCreateContinue, after it.
        final int done = main.indexOf(bare("HelperGeneric.logI(TAG, \"M:STARTUP:-- DONE --\");"));
        final int deliver = main.indexOf(bare("LinkRouter.deliverPending(this); InstallReferrerOnce.readIfDue(this);"));
        assertTrue(deliver > 0 && deliver < done);
        assertTrue(main.lastIndexOf("void onCreateContinue(", deliver) > main.lastIndexOf("void onResume(", deliver));
        // Warm: after the ID page of a first launch, never over it; and the battery question not over the card.
        // KHANDAQ (10.12.2026): nor in the visit of the dialog of notifications (OneQuestionAVisitTest).
        final int linkCard = main.indexOf(bare("final boolean linkCard = !idPageNext &&"
                                               + " LinkRouter.deliverPending(MainActivity.this);"));
        final int battery = main.indexOf(bare("AirBatteryQuestion.askOnceIfDue(MainActivity.this, idPageNext"
                                              + " || linkCard || notificationDialog, commandWanted);"));
        assertTrue(linkCard > 0 && battery > linkCard);
        assertEquals(2, count(main, "LinkRouter.deliverPending("));
        assertFalse(main.contains("ToxLink"));
    }

    @Test
    public void the_router_waits_for_the_profile_and_the_pin()
    {
        final String ready = bare(body(code("LinkRouter.java"), "public boolean ready(final Context context)"));
        assertEquals(bare("return TrifaToxService.orma != null && !TrifaToxService.manually_logged_out &&"
                          + " !AppLockHelper.isLockDue(context); }"), ready);
        final String due = bare(body(code("AppLockHelper.java"), "static boolean isLockDue(final Context c)"));
        assertTrue(due.startsWith(bare("if (isGateUp(c)) { return true; }")));
    }

    @Test
    public void the_qr_codes_and_shares_carry_our_link()
    {
        for (final String name : new String[]{"AirYouScreen.java", "AirIdReadyActivity.java",
                                              "ProfileContentFragment.java", "FriendListFragment.java"})
        {
            final String source = code(name);
            assertFalse(name, source.contains("encodeAsBitmap(\"tox:\""));
            assertTrue(name, source.contains("OwnLink."));
        }
        // Share profile sends "Add me on Khandaq: <link>" (LinkShare.own, task 46), Copy link the link, Copy ID the ID
        // as before.
        final String profile = bare(code("ProfileContentFragment.java"));
        assertTrue(profile.contains(bare("LinkShare.own(activity, link, TRIFAGlobals.global_my_name,"
                                         + " getString(R.string.link_share_profile));")));
        assertTrue(bare(code("LinkShare.java")).contains(bare("start(activity, OwnLink.shareText(activity, link), shown,"
                                                              + " AirTileView.Kind.ME, 0, false, null, chooserTitle);")));
        assertTrue(profile.contains(bare("copyToClipboard(myIdNow() == null ? null : OwnLink.now(), R.string.link_copy,"
                                         + " R.string.link_copied);")));
        assertTrue(profile.contains(bare("copyToClipboard(myIdNow(), R.string.profile_label_myid,"
                                         + " R.string.air_you_copied);")));
        // Reset link is Change antispam, said for what it does to links.
        assertTrue(profile.contains(bare("askNewAntispam(R.string.link_reset_title, R.string.link_reset_message,"
                                         + " R.string.link_reset_action, R.string.link_reset_done);")));
    }

    /** §7 and docs/NAMES.md §5, §6: the name of a link is the names contract's, isolated, and marked as the link's. */
    @Test
    public void the_card_shows_a_name_through_the_names_contract()
    {
        final String names = bare(code("LinkNames.java"));
        assertTrue(names.contains(bare("static final boolean FULL_NAMES_CONTRACT = true;")));
        assertTrue(names.contains(bare("return NameRules.sanitizeIncomingName(raw);")));
        assertTrue(names.contains(bare("return NameRules.sanitizeDisplayText(raw);")));
        final String card = bare(code("LinkCardActivity.java"));
        assertTrue(card.contains(bare("name.setText(NameRules.isolate(shownName(decision)));")));
        assertTrue(card.contains(bare("if (KhandaqLink.NAME_FROM_LINK.equals(decision.nameFrom) &&"
                                      + " !TextUtils.isEmpty(link.displayName)) { fromLink = AirScreenKit.note(this,"
                                      + " getString(R.string.link_card_name_from_link)); }")));
        assertFalse(card.contains("fromHtml"));
        assertFalse(card.contains("Linkify"));
    }

    /**
     * §9.2: the clipboard is read in the handler of Paste's tap, and nowhere else on the first page, which offers
     * "Have an invitation link?" since W3 (the kit's start); the ID page no longer does. The link's own tap reads
     * nothing: it brings Paste, as iOS's AirInvitePasteView collapsed (26.12.2026).
     */
    @Test
    public void the_first_launch_page_reads_the_clipboard_only_on_the_tap()
    {
        final String page = code("AirFirstLaunchActivity.java");
        assertEquals(1, count(page, "getPrimaryClip()"));
        final String paste = body(page, "private void pasteInvitation()");
        assertTrue(paste.contains("getPrimaryClip()"));
        assertTrue(bare(paste).contains(bare("AirIdReadyActivity.keepInvitation(this, text,")));
        assertTrue(bare(page).contains(bare("invitePaste.setOnClickListener(v -> pasteInvitation());")));
        assertFalse(bare(page).contains(bare("inviteLink.setOnClickListener(v -> pasteInvitation());")));
        final String idPage = code("AirIdReadyActivity.java");
        assertEquals(0, count(idPage, "getPrimaryClip()"));
        assertFalse(idPage.contains("pasteInvitation"));
    }

    /**
     * §9.2 (26.12.2026, as iOS's AirInvitePasteView collapsed): "Have an invitation link?" brings Paste and the line
     * under it, hidden until then, the line saying what to paste, and gives the focus of TalkBack or of a keyboard
     * to Paste; a second tap does nothing, and the link's tap reads and keeps nothing.
     */
    @Test
    public void the_invitation_link_brings_paste_and_its_line_and_reads_nothing()
    {
        final String page = code("AirFirstLaunchActivity.java");
        final String build = bare(body(page, "private View buildNamePage()"));
        final int link = build.indexOf(bare("page.addView(inviteLink, inviteParams);"));
        final int paste = build.indexOf(bare("invitePaste = AirScreenKit.softButton(this, "
                                             + "getString(R.string.link_paste_button), "
                                             + "R.drawable.kq_ic_clipboard, false);"));
        final int pasteAdded = build.indexOf(bare("page.addView(invitePaste, pasteParams);"));
        final int note = build.indexOf(bare("inviteNote = AirStepKit.fieldNote(this, "
                                            + "getString(R.string.air_first_invite_note));"));
        final int noteAdded = build.indexOf(bare("page.addView(inviteNote, spaced(R.dimen.kq_space_6));"));
        assertTrue("Paste, then its line, under the link",
                   link > 0 && paste > link && pasteAdded > paste && note > pasteAdded && noteAdded > note);
        assertTrue(build.contains(bare("inviteLink.setOnClickListener(v -> openInvitation());")));
        final String hidden = build.substring(paste, noteAdded);
        assertTrue("hidden until the link's tap", hidden.contains(bare("invitePaste.setVisibility(View.GONE);"))
                   && hidden.contains(bare("inviteNote.setVisibility(View.GONE);")));
        final String open = bare(body(page, "private void openInvitation()"));
        assertTrue("a second tap does nothing",
                   open.startsWith(bare("if (invitePaste.getVisibility() == View.VISIBLE) { return; }")));
        assertTrue(open.contains(bare("invitePaste.setVisibility(View.VISIBLE);")));
        assertTrue(open.contains(bare("AirStepKit.showHint(inviteNote, getString(R.string.air_first_invite_note));")));
        assertTrue("the focus goes on to Paste, as VoiceOver's on iOS",
                   open.contains(bare("AirFocusKeep.pass(inviteLink, invitePaste);")));
        for (final String read : new String[]{"getPrimaryClip", "ClipboardManager", "pasteInvitation",
                                              "keepInvitation"})
        {
            assertFalse("the link's tap reads nothing: " + read, open.contains(read));
        }
    }

    /**
     * §9.2 (26.12.2026): Paste with nothing to paste (no text, or spaces only) says again on its line what to paste:
     * no error and nothing kept, as iOS's Paste waits for something to paste. A text is read for its first link: kept,
     * with the hint said, or what is wrong with it said on the line as an error. Nothing is said under the link.
     */
    @Test
    public void paste_with_nothing_to_paste_says_what_to_paste_and_a_text_with_no_link_what_is_wrong()
    {
        final String page = code("AirFirstLaunchActivity.java");
        final String paste = bare(body(page, "private void pasteInvitation()"));
        final int nothing = paste.indexOf(bare("if (text == null || text.toString().trim().isEmpty()) { "
                                               + "AirUi.sayOnLine(inviteNote, "
                                               + "getString(R.string.air_first_invite_note), false); return; }"));
        final int kept = paste.indexOf(bare("AirIdReadyActivity.keepInvitation(this, text,"));
        assertTrue("nothing to paste is said before anything is kept", nothing > 0 && kept > nothing);
        assertTrue(paste.substring(kept).contains(bare(
                "AirUi.sayOnLine(inviteNote, found.ok ? getString(R.string.air_first_invite_note) "
                + ": getString(LinkCardActivity.errorText(found.message())), !found.ok);")));
        assertFalse("nothing is said under the link any more", bare(page).contains("sayUnder(inviteLink"));
    }

    /**
     * 26.12.2026: what a paste said does not outlive the page on the screen. Leaving the screen (onStop: another app,
     * the picker of a file) or the name page, the line goes back to what to paste and Paste stays, for a link copied
     * meanwhile; a page made anew (a turn, the night mode) shows the link alone, as its state keeps nothing of the
     * invitation.
     */
    @Test
    public void what_a_paste_said_does_not_outlive_the_page_on_the_screen()
    {
        final String page = code("AirFirstLaunchActivity.java");
        final String end = bare(body(page, "private void endInvitationWords()"));
        assertTrue(end.contains(bare("if (inviteNote != null && inviteNote.getVisibility() == View.VISIBLE) { "
                                     + "AirStepKit.showHint(inviteNote, "
                                     + "getString(R.string.air_first_invite_note)); }")));
        assertFalse("Paste stays", end.contains("invitePaste"));
        assertTrue(bare(body(page, "protected void onStop()")).contains("endInvitationWords();"));
        assertTrue(bare(body(page, "private void showPage(final int target, final boolean animate)")).contains(
                bare("if (from == PAGE_NAME && target != PAGE_NAME) { endInvitationWords(); }")));
        final String state = body(page, "protected void onSaveInstanceState(final Bundle outState)");
        assertFalse("a page made anew shows the link alone", state.contains("invite"));
    }

    @Test
    public void the_install_referrer_is_pinned_and_declared()
    {
        final String witness = read("witness.gradle");
        assertTrue(witness.contains("'com.android.installreferrer:installreferrer:2.2:installreferrer-2.2.aar:"
                                    + "7112e592c429949787c168c5ac62721144a73b649050684557fdbdba5dd3b66a',"));
        assertTrue(read("build.gradle").contains("implementation 'com.android.installreferrer:installreferrer:2.2'"));
        assertTrue(read("../../../sbom/android-release-runtime.txt")
                           .contains("\ncom.android.installreferrer:installreferrer:2.2\n"));
        assertTrue(read("../../../docs/android-merge-injected-permissions.txt")
                           .contains("\ncom.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE\n"));
    }

    // ---- reading ----

    private static Element activity(final String name)
    {
        final Document manifest;
        try
        {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            manifest = factory.newDocumentBuilder().parse(new File("src/main/AndroidManifest.xml"));
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
        final NodeList activities = manifest.getElementsByTagName("activity");
        Element found = null;
        for (int i = 0; i < activities.getLength(); i++)
        {
            final Element activity = (Element) activities.item(i);
            if (name.equals(activity.getAttributeNS(ANDROID, "name")))
            {
                assertTrue("one entry for " + name, found == null);
                found = activity;
            }
        }
        assertNotNull(name, found);
        return found;
    }

    private static List<String> names(final Element parent, final String tag)
    {
        final List<String> out = new ArrayList<>();
        final NodeList list = parent.getElementsByTagName(tag);
        for (int i = 0; i < list.getLength(); i++)
        {
            out.add(((Element) list.item(i)).getAttributeNS(ANDROID, "name"));
        }
        return out;
    }

    private static String code(final String name)
    {
        return read(JAVA + name);
    }

    private static String read(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            throw new AssertionError(path, e);
        }
    }

    /** The body of the first method whose head starts with {@code head}, braces balanced. */
    private static String body(final String text, final String head)
    {
        final int start = text.indexOf(head);
        assertTrue(head, start >= 0);
        final int open = text.indexOf('{', start + head.length());
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}' && --depth == 0)
            {
                return text.substring(open + 1, i + 1);
            }
        }
        throw new AssertionError("unbalanced: " + head);
    }

    /** Code with single spaces only, so a check does not depend on line breaks. */
    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", " ").trim();
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }
}
