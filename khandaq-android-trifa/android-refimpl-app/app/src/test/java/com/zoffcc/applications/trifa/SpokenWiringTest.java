package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 5): each place that announced a change says it by the element that
 * shows it. Unit tests run without the app's resources, so the screens are read in their sources; what each way sends
 * a screen reader is SpokenOnceTest's and SpokenChangesTest's, the steps of the PIN PinStepSpeechTest's.
 */
public class SpokenWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String source(final String file)
    {
        return bare(read(JAVA + file));
    }

    @Test
    public void the_plate_of_the_counter_says_a_failed_edit_as_it_shows_it()
    {
        final String preview = source("MediaSendPreviewActivity.java");
        assertInOrder(preview, "counterView=findViewById(R.id.media_preview_counter);",
                      "counterSpoken=newSpokenOnce(counterView);");
        // APP-13 a1, seen on a device: its text held back until the words, which it says once.
        assertInOrder(body(preview, "privatevoidsayEditFailed()"), "counterSpoken.hold();",
                      "counterView.setText(words);", "counterView.setVisibility(View.VISIBLE);",
                      "counterSpoken.say(words);",
                      "counterView.postDelayed(restoreCounter,AirComposerNotice.stayMs(this,false));");
    }

    @Test
    public void the_lines_at_send_say_their_words_as_they_show_them()
    {
        final String contact = source("AirNewContactActivity.java");
        final String bar = body(contact, "privatevoidbuildSendBar()");
        assertTrue(bar.contains("why=AirScreenKit.note(this,\"\");whySpoken=newSpokenOnce(why);"));
        assertTrue(bar.contains("sendError.setVisibility(View.GONE);sendErrorSpoken=newSpokenOnce(sendError);"));
        assertTrue(body(contact, "privatevoidfollowVerdict()").contains(
                "showAndSay(why,whySpoken,AirUi.localDigits(this,said[0].toString()));"));
        assertTrue(body(contact, "privatevoidsendRequest()").contains(
                "showAndSay(sendError,sendErrorSpoken,error);return;"));
        // APP-13 a3a: each held from before its text changes (LinesHeldBeforeWordsTest).
        assertInOrder(body(contact, "staticvoidshowAndSay(finalTextViewline,finalSpokenOncespoken,"
                                    + "finalCharSequencewords)"),
                      "spoken.hold();", "line.setText(words);", "line.setVisibility(View.VISIBLE);",
                      "spoken.say(words);");
    }

    /**
     * APP-13 a3: the line of the verdict of New contact says a change of its kind as the ID is typed or pasted, and the
     * offer to a member of a group that waits for them, in place of an announcement (SpokenPlacesDeviceTest).
     */
    @Test
    public void the_verdict_of_new_contact_says_a_change_of_its_kind_and_an_offer_that_waits_by_its_line()
    {
        final String contact = source("AirNewContactActivity.java");
        assertInOrder(contact, "verdictText=AirScreenKit.text(this,R.style.TextAppearance_KQ_Air_LabelRegular,"
                               + "R.color.kq_ink_2);",
                      "verdictSpoken=newSpokenOnce(verdictText);");
        final String verdict = body(contact, "privatevoidrefreshVerdict(finalbooleanfromUser)");
        assertInOrder(verdict, "verdictText.setText(AirUi.localDigits(this,words));",
                      "if(fromUser&&previous!=null&&group(previous)!=group(verdict)&&group(verdict)!=0){"
                      + "verdictSpoken.say(verdictText.getText());}}");
        assertTrue("the offer that waits, as the line shows it", body(contact, "privatevoidfollowVerdict()").contains(
                "keyVerdictHex=null;refreshVerdict(false);if(said[0]!=null&&!AirFocusKeep.spokenOn(verdictText)){"
                + "verdictSpoken.say(verdictText.getText());}"));
        assertEquals("no announcement on the page", 0, count(contact, "announceForAccessibility"));
    }

    /**
     * APP-13 a7: the offer to a member of a group sent from its link, which waits for them, takes the link away: the
     * focus on the link, TalkBack's or a keyboard's, goes to the line of the verdict first, a line a keyboard can stand
     * on, with the words of the offer that waits already in it; with TalkBack's focus on it, TalkBack reads it as the
     * focus comes, so the line does not say it again (SpokenPlacesDeviceTest). The focus went with the link.
     */
    @Test
    public void the_offer_that_waits_gives_the_focus_of_its_link_to_the_line_of_the_verdict()
    {
        final String contact = source("AirNewContactActivity.java");
        assertInOrder(contact, "verdictText.setFocusable(true);verdictSpoken=newSpokenOnce(verdictText);",
                      "verdictLinkLine=AirScreenKit.leading(verdictLink);");
        assertInOrder(body(contact, "privatevoidrefreshVerdict(finalbooleanfromUser)"),
                      "verdictText.setText(AirUi.localDigits(this,words));",
                      "if(link==0){AirFocusKeep.pass(verdictLinkLine,verdictText);}"
                      + "verdictLinkLine.setVisibility(link==0?View.GONE:View.VISIBLE);");
        assertEquals("the line's one move", 1, count(contact, "AirFocusKeep.pass(verdictLinkLine,"));
    }

    @Test
    public void the_page_of_a_request_is_said_by_its_pane()
    {
        final String contact = source("AirNewContactActivity.java");
        final String sent = body(contact, "privatevoidshowSent(finalStringkey,@NullablefinalStringid,"
                                          + "finalbooleananimated)");
        assertTrue("as it comes in, as the announcement was", sent.contains(
                "column.animate().alpha(1f).setDuration(AirUi.duration(this,R.integer.kq_dur_reveal)).start();"
                + "ViewCompat.setAccessibilityPaneTitle(column,getString(R.string.air_nc_sent_title));}"));
        assertTrue(body(contact, "privatevoidwatchFriend()").contains(
                "if(first){ViewCompat.setAccessibilityPaneTitle(column,getString(R.string.air_nc_accepted_title));}"));
    }

    /**
     * APP-13 a2: the card of a link, drawn anew whole at each change, gives the focus that stood on one of its controls
     * to the control of the same key in the new drawing, and its line of the relation says "Request sent" after Add,
     * in place of an announcement of the old button (SpokenPlacesDeviceTest).
     */
    @Test
    public void the_card_of_a_link_keeps_the_focus_on_its_control_and_says_a_request_sent_by_its_line()
    {
        final String card = source("LinkCardActivity.java");
        assertEquals("{render(AirFocusKeep.keyNow(column));}", body(card, "privatevoidrender()"));
        final String render = body(card, "privatevoidrender(@NullablefinalStringheld)");
        assertTrue(render.startsWith("{column.removeAllViews();actionButton=null;stateLine=null;"));
        assertTrue("given back once the new drawing is laid out", render.endsWith(
                "AirFocusKeep.restore(column,held);}"));
        final String drawn = body(card, "privatevoidrenderCard(finalKhandaqLink.Decisiondecision)");
        assertInOrder(drawn, "AirFocusKeep.mark(toggle,ID_KEY);",
                      "stateLine=status==0?null:AirScreenKit.body(this,getString(status));",
                      "AirFocusKeep.mark(button,ACTION_KEY);");
        final String acted = body(card, "privatevoidonAction(finalStringaction)");
        assertInOrder(acted, "finalStringheld=AirFocusKeep.keyNow(column);", "actionButton.setEnabled(false);",
                      "if(!model.tap(action)){render(held);return;}", "render(held);finalTextViewline=stateLine;",
                      "if(KhandaqLink.ACTION_ADD_CONTACT.equals(action)&&model.failure()==null&&line!=null){"
                      + "finalSpokenOncespoken=newSpokenOnce(line);line.post(()->spoken.say(line.getText()));}");
        assertEquals("no announcement of the old button", 0, count(card, "announceForAccessibility"));
        assertEquals("the line made once, at Add", 1, count(card, "newSpokenOnce("));
    }

    @Test
    public void the_band_of_no_network_is_said_by_its_title_once_it_is_open()
    {
        final String band = source("AirNoNetworkBand.java");
        assertTrue(body(band, "protectedvoidonFinishInflate()").contains("titleSpoken=newSpokenOnce(title);"));
        final String present = body(band, "privatevoidpresent(finalNoNetworkNotice.Phasebefore,"
                                          + "finalNoNetworkNotice.Phasenext,finalbooleanevent)");
        assertInOrder(present, "if(next==HIDDEN){sayTitle=false;if(titleSpoken!=null){titleSpoken.end();}",
                      "bind(next);", "sayTitle=sayTitle||(event&&(before==HIDDEN)&&coming);",
                      "move(false,coming,moving);");
        assertTrue("as it stands open, and not as it goes", body(band, "voidsettle()").contains(
                "if(leaving){leaving=false;setVisibility(GONE);}elseif(sayTitle&&(titleSpoken!=null)){sayTitle=false;"
                + "titleSpoken.say(getContext().getString(titleOf(words)));}"));
        assertTrue("not later, with another change", body(band, "protectedvoidonDetachedFromWindow()").contains(
                "sayTitle=false;"));
    }

    @Test
    public void the_band_of_a_message_is_said_by_its_words_once_it_came_down()
    {
        assertTrue(source("AirBand.java").contains(
                ".setInterpolator(newDecelerateInterpolator()).withEndAction(view::sayCome).start();"));
        final String view = source("AirBandView.java");
        assertInOrder(view, "words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);",
                      "words.getChildAt(i).setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);",
                      "wordsSpoken=newSpokenOnce(words);", "spoken=content.spoken(SpokenJoin.of(context));",
                      "setContentDescription(spoken);");
        assertTrue(view.contains("voidsayCome(){wordsSpoken.say(spoken);}"));
        assertFalse("the words are an element", view.contains("NO_HIDE_DESCENDANTS"));
    }

    @Test
    public void the_picture_a_person_moved_takes_the_focus_and_nothing_else_moves_it()
    {
        final String stage = source("AirCallStageController.java");
        assertTrue(body(stage, "privatevoidswap()").endsWith(
                "finalViewsmall=tiles.swapped()?remote:selfBox;"
                + "small.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS,null);}"));
        assertEquals("the swap only", 1, count(stage, "ACTION_ACCESSIBILITY_FOCUS"));
        // The swap is the person's tap on the small picture, never a change from the other side (unswap).
        final Matcher swap = Pattern.compile("(?<![\\w.])swap\\(\\)").matcher(stage);
        int calls = 0;
        while (swap.find())
        {
            calls++;
        }
        assertEquals(1, calls);
        assertTrue(stage.contains("small.setOnClickListener(v->swap());"));
    }

    @Test
    public void the_state_line_of_a_call_says_connected_the_same_way()
    {
        final String speech = source("CallStateSpeech.java");
        assertTrue("over the lock, as the call screen comes (docs/DESIGN-spaces.md 9.4)",
                   speech.contains("this.spoken=newSpokenOnce(line,true);"));
        assertTrue(speech.contains("if(notUpShown){spoken.say(connected);}"));
        assertFalse("no delegate of its own", speech.contains("AccessibilityDelegate"));
    }

    /**
     * The line of AirUi.sayOnLine (52 places) says its words once its fade ends, at once with reduced motion, and
     * nothing of its way there; a field note the same, its live region its own; the announcement stays for a line no
     * screen reader reaches and for a plain line with a failure's Details (docs/SPOKEN.md section 6), through the
     * lock's gate (ToastGate.say, SEC-01).
     */
    @Test
    public void the_line_of_a_refusal_says_its_words_once_it_shows_them()
    {
        final String ui = source("AirUi.java");
        final String say = body(ui, "staticvoidsayOnLine(finalTextViewline,finalCharSequencetext,finalbooleanfailed,"
                                    + "@NullablefinalStringcode)");
        assertInOrder(say, "finalSpokenOncespoken=heldForWords(line,details);line.setText(words);",
                      "if(reducedMotion()){line.setAlpha(1f);line.setTranslationY(0f);if(spoken!=null){"
                      + "spoken.say(words);}}",
                      "if(spoken!=null){fade.withEndAction(()->spoken.say(words));}fade.start();}",
                      "if(spoken==null){ToastGate.say(line,text);}");
        assertEquals("the words said one way", 1, count(say, "ToastGate.say(line,text)"));
        assertEquals("never past the lock's gate", 0, count(say, "announceForAccessibility"));
        assertEquals("at the fade's end, or at once", 2, count(say, "spoken.say(words)"));
        assertTrue(body(ui, "privatestaticbooleansaysItself(finalTextViewline,@NullablefinalStringdetails)").contains(
                "returnline.isImportantForAccessibility()&&((details==null)||details.isEmpty()"
                + "||(line.getAccessibilityLiveRegion()!=View.ACCESSIBILITY_LIVE_REGION_NONE));"));
        // Held before its Details goes and comes, which a field note tells at once (SpokenOnceTest).
        assertInOrder(body(ui, "staticSpokenOnceheldForWords(finalTextViewline,@NullablefinalStringdetails)"),
                      "{endSaying(line);if(!saysItself(line,details)){AirErrorDetails.attach(line,null);"
                      + "AirErrorDetails.attach(line,details);returnnull;}",
                      "finalSpokenOncespoken=held(line);AirErrorDetails.attach(line,details);returnspoken;}");
        assertInOrder(body(ui, "privatestaticSpokenOnceheld(finalTextViewline)"),
                      "if(taginstanceofSpokenOnce){spoken=(SpokenOnce)tag;spoken.hold();"
                      + "AirErrorDetails.attach(line,null);}",
                      "else{AirErrorDetails.attach(line,null);spoken=newSpokenOnce(line);"
                      + "line.setTag(R.id.air_line_spoken,spoken);spoken.hold();}",
                      "returnspoken;}");
        // The composer's line held before it comes into reach, the change of its reach held back with its way into
        // sight (APP-13 a14, ComposerNoticeSpeechTest); its words after.
        assertEquals("{held(line);line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);}",
                     body(ui, "staticvoidcomesInReach(finalTextViewline)"));
        assertInOrder(body(source("AirComposerNotice.java"),
                           "voidshow(finalCharSequencetext,finalbooleanfailed,@NullablefinalStringcode)"),
                      "if(details==null){AirUi.comesInReach(line);}"
                      + "else{line.setImportantForAccessibility(reachBefore);}",
                      "AirUi.sayOnLine(line,text,failed,details);");
        assertTrue("the words end with the line", body(ui, "staticvoidendLine(finalTextViewline)").startsWith(
                "{endSaying(line);"));
        assertTrue("and with the hint of a field note", body(source("AirStepKit.java"),
                "staticvoidshowHint(finalTextViewnote,@NullablefinalCharSequencehint)").startsWith(
                "{AirUi.endSaying(note);"));
        assertTrue("Details leave the line's events to SpokenOnce", body(source("AirErrorDetails.java"),
                "staticvoidattach(finalViewview,@NullablefinalStringcode)").contains(
                "AirUi.markAsButton(view,null,before.delegate);"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
