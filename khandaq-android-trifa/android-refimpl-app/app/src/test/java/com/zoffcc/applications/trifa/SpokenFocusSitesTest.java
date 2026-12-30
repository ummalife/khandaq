package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.inComment;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.lineOf;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.memberName;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.memberStart;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (APP-13 a5, docs/SPOKEN.md sections 4 and 5): what the person moved takes the focus, and the step of a page
 * is the title of its pane (section 4). Every place of the app's code that moves a focus, TalkBack's or a keyboard's,
 * gives a pane its title or sends a screen reader an event of its own is in {@link #MOVES}, by its file and its
 * method, with how many the method has and why: the row of section 5 it says, or a reason of section 4's list. A new
 * one fails here, and one taken away is taken off the list. A move of AirFocusKeep (restore, restoreInPlace, focus,
 * handOver, pass, giveRow, giveRowShown) is its caller's place, not AirFocusKeep's; the pass of a delegate
 * (sendAccessibilityEventUnchecked) sends the view's own events, none of its own.
 */
public class SpokenFocusSitesTest
{
    private static final Pattern MOVE = Pattern.compile(
            "(?<![\\w$])(?:requestFocus\\s*\\(\\s*\\)"
            + "|performAccessibilityAction\\s*\\(\\s*[\\w.]*ACTION_ACCESSIBILITY_FOCUS(?![\\w$])"
            + "|sendAccessibilityEvent\\s*\\(|AccessibilityEvent\\s*\\.\\s*obtain\\s*\\("
            + "|setAccessibilityPaneTitle\\s*\\("
            + "|AirFocusKeep\\s*\\.\\s*(?:restore|restoreInPlace|focus|handOver|pass|giveRow|giveRowShown)"
            + "\\s*\\()");
    /** A declaration of the class's own (an override of a view), not a call. */
    private static final Pattern DECLARES = Pattern.compile(
            "\\s*(?:@\\w+\\s+)?(?:(?:public|protected|private|static|final|synchronized)\\s+)*(?:void|boolean)\\s+");
    /** A field of the class whose value goes on past its line (a lambda in it): its name. */
    private static final Pattern FIELD = Pattern.compile(
            "(?m)^ {4}(?:@\\w+\\s+)?(?:(?:public|private|protected|static|final)\\s+)+[\\w<>\\[\\].,? ]+?\\s+(\\w+)"
            + "\\s*=(?!=)[^;\\n]*$");
    private static final String ROW = "section 5: ";
    /** The row of the overlay of a video message (APP-13 a6). */
    private static final String CIRCLE = "A video message records: its overlay comes over the conversation";
    // The reasons of section 4 for a place with no row of section 5, as its list names them.
    private static final String STEP = "The step of a page";
    private static final String PANEL = "A panel the person opened";
    private static final String BACK = "Back where the person was";
    private static final String REDRAWN = "A screen drawn anew";
    private static final String REACTIONS = "Reactions drawn anew";
    private static final String OPENS = "The field a page opens on";
    private static final String ASKED = "The field the person asked for";
    private static final String REFUSED = "A field refused";
    private static final String KEYS = "Next and Done of the keyboard";
    private static final String WENT = "The message the person went to";
    /**
     * Every place kept: its file (its path under the package of the app, else under src/main/java) and method, how
     * many the method has, and the row of section 5 it says or its reason.
     */
    private static final String[][] MOVES = {
            {"AirAppearanceImportActivity.askFixes", "1", REDRAWN},
            {"AirAppearanceImportActivity.focusAt", "1", REDRAWN},
            {"AirCallStageController.swap", "1", ROW + "The two pictures of a call swapped by a tap"},
            {"AirColoursActivity.askFixes", "1", REDRAWN},
            {"AirColoursActivity.buildAt", "1", REDRAWN},
            {"AirColoursActivity.focusAt", "1", REDRAWN},
            {"AirDossier.focusHeading", "1", PANEL},
            {"AirFirstLaunchActivity.onCreate", "3", STEP},
            {"AirFirstLaunchActivity.openInvitation", "1", ASKED},
            {"AirFragment.sayAccepted", "1", ROW + "Accept on a request's card in the list of chats"},
            {"AirFragment.sayDeclined", "1", ROW + "Decline on a request's or an invitation's card"},
            {"AirFragment.sayUndone", "1", ROW + "Decline on a request's or an invitation's card"},
            {"AirJoinGroupActivity.buildKey", "1", ASKED},
            {"AirJoinGroupActivity.onCreate", "1", OPENS},
            {"AirMessagePopup.layers", "1", PANEL},
            {"AirMessagePopup.placeAndEnter", "1", PANEL},
            {"AirMessagePopup.placeFullList", "1", PANEL},
            {"AirNewContactActivity.buildForm", "1", ASKED},
            {"AirNewContactActivity.onCreate", "1", OPENS},
            {"AirNewContactActivity.refreshVerdict", "1",
                    ROW + "New contact: the offer to a member of a group waits for them"},
            {"AirNewContactActivity.showSent", "1", ROW + "New contact: \"Request on its way\""},
            {"AirNewContactActivity.watchFriend", "1", ROW + "New contact: \"Request on its way\""},
            {"AirNewGroupActivity.onCreate", "1", OPENS},
            {"AirOwnNodeActivity.save", "1", REFUSED},
            {"AirQueryField.bind", "1", ASKED},
            {"AirReactionBar.pill", "1", PANEL},
            {"AirReactionList.make", "1", PANEL},
            {"AirRetryFocus.cameTo", "2", ROW + "Retry on a text of ours not sent"},
            {"AirRowActions.showRenameGroup", "1", OPENS},
            {"AirSoundSetActivity.build", "1", REDRAWN},
            {"AirStepKit.chain", "1", KEYS},
            {"AirStepKit.hideKeyboard", "1", KEYS},
            {"AirStepKit.showKeyboard", "1", OPENS},
            {"AirTranscript.showRetry", "1", ROW + "Retry on a text of ours not sent"},
            {"AirUi.startOnCancel", "1", OPENS},
            {"AirWallpaperActivity.buildAt", "1", REDRAWN},
            {"AirWallpaperActivity.picker", "1", REDRAWN},
            {"AirWallpaperActivity.showChoice", "1", REDRAWN},
            {"AirYouScreen.edit", "1", ASKED},
            {"AirYouScreen.finishEditing", "1", KEYS},
            {"ChatReactionsUiHelper.giveFocus", "1", REACTIONS},
            {"ChatReplyPreviewController.show", "1", ASKED},
            {"ChatReplyPreviewController.showEditBar", "1", ASKED},
            {"ChatSearchField.requestFocus", "1", ASKED},
            {"ChatSearchField.setIconified", "2", ASKED},
            {"ChatVoiceRecordingUiHelper.cover", "1", ROW + "A voice note records: its bar comes over the row"},
            {"ChatVoiceRecordingUiHelper.setLockedUi", "1", ROW + "The recording locks: the slide up, Lock"},
            {"ChatVoiceRecordingUiHelper.show", "1", ROW + "A voice note records: its bar comes over the row"},
            {"ChatVoiceRecordingUiHelper.uncover", "3", ROW + "A voice note records: its bar comes over the row"},
            {"ChatVoiceRecordingUiHelper.updatePauseButton", "2", ROW + "The recording locks: the slide up, Lock"},
            {"CheckPasswordActivity.titleWindow", "1", STEP},
            {"CircleOverlay.dismiss", "1", ROW + CIRCLE},
            {"CircleOverlay.hideUnder", "1", ROW + CIRCLE},
            {"CircleOverlay.placeKeyFocus", "1", ROW + CIRCLE},
            {"CircleOverlay.setEnding", "1", ROW + CIRCLE},
            {"CircleOverlay.setLocked", "1", ROW + CIRCLE},
            {"CircleOverlay.showPreview", "2", ROW + CIRCLE},
            {"GlobalSearchActivity.onCreate", "1", OPENS},
            {"GroupInfoActivity.closeField", "1", BACK},
            {"GroupMessageListActivity.enterGroupSearchMode", "1", ASKED},
            {"LinkCardActivity.render", "1", ROW + "The card of a link: Add to contacts sends the request"},
            {"MediaAlbumViewer.cameByTurn", "1", ROW + "A page of the viewer of an album or of a chat's gallery"},
            {"MediaSendPreviewActivity.onCreate", "1", ASKED},
            {"MediaSendPreviewActivity.sayAgain", "1", ROW + "A thumbnail of the preview's strip moved by its action"},
            {"MediaSendPreviewActivity.showMoves", "2",
                    ROW + "The item on screen of the preview moved by Move earlier"},
            {"MessageListActivity.enterChatSearchMode", "1", ASKED},
            {"PhotoMarkupActivity.askForText", "1", OPENS},
            {"PinActivity.moveTo", "1", ROW + "Each step of the PIN and the recovery key"},
            {"PinActivity.refuse", "1", REFUSED},
            {"PinActivity.showKey", "1", ROW + "Each step of the PIN and the recovery key"},
            {"PinKeys.on", "1", BACK},
            {"ReplyTargetJump.flash", "1", WENT},
            {"SetPasswordActivity.check_password_validity", "1", REFUSED},
            {"SetPasswordActivity.onPostExecute", "1", REFUSED},
            {"SettingsActivity.edit", "1", OPENS},
            {"SettingsTabFragment.onViewCreated", "1", REDRAWN},
            {"SettingsTabFragment.showAppearanceAgain", "1", REDRAWN},
            {"me/jagar/chatvoiceplayerlibrary/VoicePlayerView.applyPlaybackUi", "2", ROW + "Listen and Pause"},
            {"me/jagar/chatvoiceplayerlibrary/VoicePlayerView.applySpeedUi", "1", ROW + "Listen and Pause"},
            {"me/jagar/chatvoiceplayerlibrary/vVoicePlayerView.applyPlaybackUi", "2", ROW + "Listen and Pause"},
            {"me/jagar/chatvoiceplayerlibrary/vVoicePlayerView.applySpeedUi", "1", ROW + "Listen and Pause"},
    };

    @Test
    public void every_move_of_the_focus_and_every_pane_is_on_the_list()
    {
        final Map<String, Integer> kept = new TreeMap<>();
        for (final String[] move : MOVES)
        {
            assertEquals("once on the list: " + move[0], null, kept.put(move[0], Integer.parseInt(move[1])));
        }
        final Map<String, Integer> found = new TreeMap<>();
        final List<String> at = new ArrayList<>();
        for (final File file : SpokenAnnounceTest.sources())
        {
            final String name = SpokenAnnounceTest.nameOf(file);
            if ("AirFocusKeep".equals(name))
            {
                continue;
            }
            final String source = SpokenAnnounceTest.text(file);
            final Matcher move = MOVE.matcher(source);
            while (move.find())
            {
                if (inComment(source, move.start()) || declares(source, move.start()))
                {
                    continue;
                }
                final String where = name + "." + placeOf(source, move.start());
                found.merge(where, 1, Integer::sum);
                at.add(where + " (" + file.getName() + ":" + lineOf(source, move.start()) + ")");
            }
        }
        assertEquals("what the person moved takes the focus, the step of a page is its pane's title (docs/SPOKEN.md "
                     + "section 4): each place says its row of section 5 or stands on a reason of section 4, on the "
                     + "list of MOVES: " + at, kept, found);
    }

    @Test
    public void every_place_says_its_row_or_stands_on_a_reason_of_the_contract()
    {
        final String contract = ChatPinsTest.read("../../../docs/SPOKEN.md");
        final int four = contract.indexOf("## 4. When something changes");
        final int five = contract.indexOf("## 5. What is said");
        final int six = contract.indexOf("## 6.");
        assertTrue(four > 0 && five > four && six > five);
        final String reasons = contract.substring(four, five);
        final String rows = contract.substring(five, six);
        for (final String[] move : MOVES)
        {
            final String why = move[2];
            if (why.startsWith(ROW))
            {
                assertTrue(move[0] + ": its row in section 5", rows.contains("\n| " + why.substring(ROW.length())));
            }
            else
            {
                assertTrue(move[0] + ": its reason in section 4", reasons.contains("**" + why + "**"));
            }
        }
    }

    /** Whether the name at the offset is declared there (an override of a view), not called. */
    private static boolean declares(final String source, final int at)
    {
        final int lineStart = source.lastIndexOf('\n', at) + 1;
        return DECLARES.matcher(source.substring(lineStart, at)).matches();
    }

    /** The method the offset is in, or the field whose value it is part of when that comes after the method. */
    private static String placeOf(final String source, final int at)
    {
        int from = 0;
        String place = null;
        try
        {
            from = memberStart(source, at);
            place = memberName(source, from);
        }
        catch (final AssertionError none)
        {
            // Above every method: a field's value.
        }
        String field = null;
        final Matcher fields = FIELD.matcher(source.substring(from, source.lastIndexOf('\n', at) + 1));
        while (fields.find())
        {
            field = fields.group(1);
        }
        assertTrue("a method or a field above " + lineOf(source, at), field != null || place != null);
        return field != null ? field : place;
    }
}
