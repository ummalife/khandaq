package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 26): how circles are wired into the app (docs/VIDEO-MESSAGES.md sections 1 to 6), read from the
 * sources where a behaviour needs a phone, a camera or a toxcore: both conversations take the two-way button and its
 * access, a circle goes as a file under its name with its tag as the file id (MediaAlbumSend.writing, as an album's
 * item), the encoder uses the system's codecs only and writes no turn and no place, nothing new is linked (no
 * camera-video), the made-up source stays in debug builds, and a circle of theirs that is not one by the rules stays
 * what it is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CircleWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String read(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        }
        catch (final IOException e)
        {
            throw new AssertionError(path, e);
        }
    }

    @Test
    public void both_conversations_take_the_two_way_button_its_access_and_its_end()
    {
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String source = read(JAVA + chat);
            assertTrue(chat, source.contains("AirVoiceHold.attach(ml_button_recaudio, CircleChat.recorder("));
            assertTrue(chat, source.contains("if (CircleChat.clicked("));
            assertTrue(chat, source.contains("if (CircleChat.onPermissionsResult(this, requestCode))"));
            assertTrue(chat, source.contains("CirclePlayback.stopAll();"));
            // Sent as any file is, under its name, its tag the file id of every offer (DESIGN-media-albums.md 2.5).
            assertTrue(chat, source.contains("MediaAlbumSend.writing(new String[]{tagHex, name},"));
        }
        // The camera first, then the microphone; the words with Open Settings when refused.
        final String access = read(JAVA + "CircleChat.java");
        assertTrue(access.contains("{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}"));
        assertTrue(access.contains("R.string.circle_needs_access"));
        assertTrue(access.contains("R.string.air_call_open_settings"));
    }

    /**
     * KHANDAQ (APP-13 a15; docs/VIDEO-MESSAGES.md sections 1 and 6): both conversations hold their circle under a
     * screen over them at onPause, where a circle that records is dropped, take it back at onResume, where another
     * conversation's circle goes, let it go with them at onDestroy, and sweep the files left by an app the system
     * stopped at onCreate; a new circle's name is kept as this process's before its file is made, which the sweep
     * keeps. CirclePreviewHoldTest runs the work.
     */
    @Test
    public void both_conversations_hold_their_circle_under_a_screen_and_let_it_go_with_them()
    {
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String source = read(JAVA + chat);
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source, "protected void onCreate(")),
                                       "super.onCreate(savedInstanceState);", "CircleRecorder.sweep(this);");
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source, "protected void onPause()")),
                                       "super.onPause();", "CircleRecorder.away(this);",
                                       "CirclePlayback.stopAll();");
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source, "protected void onResume()")),
                                       "super.onResume();", "CircleRecorder.back(this);");
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source, "protected void onDestroy()")),
                                       "CircleRecorder.gone(this);", "super.onDestroy();");
            assertFalse(chat, source.contains("CircleRecorder.leave("));
        }
        final String recorder = ChatPinsTest.bare(read(JAVA + "CircleRecorder.java"));
        assertTrue("a new circle's name kept before its file is made",
                   ChatPinsTest.body(recorder, "privatebooleanbegin(").contains("finalFilefile=newFile(dir);"));
        assertEquals("the name is kept, then the file named",
                     "{finalStringname=VideoMessages.newFileName(RANDOM);MADE.add(name);returnnewFile(dir,name);}",
                     ChatPinsTest.body(recorder, "staticFilenewFile(finalFiledir)"));
    }

    @Test
    public void the_encoder_uses_the_systems_codecs_and_writes_no_turn_and_no_place()
    {
        final String encoder = read(JAVA + "CircleEncoder.java") + read(JAVA + "CircleReencode.java");
        assertTrue(encoder.contains("MediaFormat.MIMETYPE_VIDEO_AVC"));
        assertTrue(encoder.contains("MediaFormat.MIMETYPE_AUDIO_AAC"));
        assertTrue(encoder.contains("AACObjectLC"));
        assertTrue(encoder.contains("MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4"));
        assertTrue(encoder.contains("COLOR_FormatSurface"));
        assertFalse("the turn is in the pixels", encoder.contains("setOrientationHint"));
        assertFalse("no place", encoder.contains("setLocation"));
        assertTrue(read(JAVA + "CircleRecorder.java").contains("VideoMessages.RETRY_VIDEO_KBPS"));
    }

    @Test
    public void the_file_stands_as_the_phone_is_held_and_the_surfaces_own_turn_is_taken_out()
    {
        // KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2): CircleUprightTest checks the step; here, that the camera
        // and the encoder take it. The encoder draws the file and the live circle from the buffer as the sensor gave
        // it, each with its own square.
        final String encoder = read(JAVA + "CircleEncoder.java");
        assertTrue(encoder.contains("final float[] m = CircleGeometry.drawn(st, crop);"));
        assertTrue(encoder.contains("CircleGeometry.drawn(st, shownCrop)"));
        assertFalse("the surface's matrix is never used with its turn", encoder.contains("CircleGeometry.multiply(st,"));
        assertTrue(encoder.contains("CircleGeometry.fileTurn(screen, heldTurn)"));
        // The camera: the turn of the bound camera for how the phone is held, from an orientation listener, to the
        // file; the Preview's target rotation follows the screen; the listener goes with the camera.
        final String camera = read(JAVA + "CircleSource.java");
        assertTrue(camera.contains("new OrientationEventListener(context)"));
        assertTrue(camera.contains("CircleGeometry.heldRotation(degrees)"));
        assertTrue(camera.contains("to.held(camera.getCameraInfo().getSensorRotationDegrees(heldRotation));"));
        assertTrue(camera.contains("shown.setTargetRotation(screen);"));
        assertTrue(camera.contains("orientation.disable();"));
        assertTrue(read(JAVA + "CircleRecorder.java").contains("e.setHeldRotation(rotationDegrees);"));
    }

    @Test
    public void nothing_new_is_linked_and_the_test_source_stays_in_debug_builds() throws IOException
    {
        final String gradle = read("build.gradle");
        assertFalse("camera-video would be a new dependency", gradle.contains("camera-video"));
        for (final String file : new String[]{"CircleSource.java", "CircleEncoder.java", "CircleRecorder.java"})
        {
            assertFalse(file, read(JAVA + file).contains("androidx.camera.video"));
        }
        try (Stream<java.nio.file.Path> all = Files.walk(new File(JAVA).toPath()))
        {
            all.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                final String source = read(p.toString());
                assertFalse(p.toString(), source.contains("CircleTestSource"));
                assertFalse(p.toString(), source.contains("CircleSource.testSource = "));
            });
        }
        assertTrue(new File("src/debug/java/com/zoffcc/applications/trifa/CircleTestSource.java").isFile());
    }

    @Test
    public void a_circle_is_drawn_round_where_its_file_would_be_and_takes_no_caption()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        assertTrue(entry.contains("CircleEntry.draw("));
        assertTrue(entry.contains("VideoMessages.kindOf("));
        assertTrue(entry.contains("e.circle = CircleRows.group(m);"));
        final String caption = read(JAVA + "ChatCaptionHelper.java");
        assertTrue(caption.contains("if (CircleRows.direct(m) != null)"));
        assertTrue(caption.contains("if (CircleRows.group(m) != null)"));
        // The chat list and a reply say "Video message".
        assertTrue(read(JAVA + "MediaAlbumUi.java").contains("CircleRows.listPreview(context, newest)"));
        final String reply = read(JAVA + "ChatReplyPreviewController.java");
        assertEquals(2, count(reply, "return context.getString(R.string.circle_kind);"));
        assertTrue(read(JAVA + "ChatBubbleUiHelper.java").contains("CircleQuote.bind(quoteBlock,"));
        // A forward is a new circle, a new tag of its length and side.
        assertTrue(read(JAVA + "AirForwardSend.java").contains(
                "VideoMessages.newTagHex(CIRCLE_RANDOM, piece.circle.durationMs, piece.circle.side)"));
    }

    @Test
    public void a_circle_of_theirs_that_is_not_one_stays_what_it_is()
    {
        final String tag = VideoMessages.writeTagHex(5_000L, 480, new byte[VideoMessages.RANDOM_BYTES]);
        // An ordinary id, a .mov, one over the cap: what the name says, as before.
        assertFalse(VideoMessages.isCircle("circle_1a2b3c4d.mp4", 1_600_000L, "5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c"
                                                                              + "5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c"));
        assertEquals(VideoMessages.Kind.VIDEO, VideoMessages.kindOf("clip.mov", 1_600_000L, tag).kind);
        assertEquals(VideoMessages.Kind.VIDEO,
                     VideoMessages.kindOf("circle_00000000.mp4", VideoMessages.CAP_BYTES + 1L, tag).kind);
        assertTrue(VideoMessages.isCircle("circle_00000000.mp4", VideoMessages.CAP_BYTES, tag));
        // An album's tag is never a circle's, and a circle's is never an album's.
        assertEquals(null, MediaAlbum.readTag(tag, MediaAlbum.Where.FILE));
    }

    @Test
    public void a_circle_is_a_video_to_a_client_without_circles_and_to_the_push()
    {
        // What a client without circles reads: the name of an .mp4, which is a video's to every client and to the
        // push previews (section 4); the push kind of a circle stays "video" (PushPreviewPayload by the name).
        final String name = VideoMessages.fileName(new byte[]{0x1a, 0x2b, 0x3c, 0x4d});
        assertEquals(PushPreviewPayload.KIND_VIDEO, PushPreviewPayload.fileKind(name, null));
        assertEquals(VideoMessages.Kind.VIDEO, VideoMessages.kindOfName(name));
        // The id is never parsed by the old paths: an album's reader passes it over as an ordinary id.
        assertFalse(MediaAlbum.isTag(VideoMessages.writeTagHex(12_500L, 480, new byte[VideoMessages.RANDOM_BYTES]),
                                     MediaAlbum.Where.FILE));
    }

    @Test
    public void a_circle_of_ours_tells_its_tags_length_and_side_in_the_tail_of_its_begin()
    {
        // docs/VIDEO-MESSAGES.md section 4: the tail of LARGE-FILES.md 11.3 with the tag's length and its side as width
        // and height, which a receiver keeps (BeginTail.of drops a circle's tail that says another).
        final com.zoffcc.applications.sorm.GroupMessage g = new com.zoffcc.applications.sorm.GroupMessage();
        g.file_name = "circle_1a2b3c4d.mp4";
        g.filesize = 1_600_000L;
        g.msg_id_hash = VideoMessages.writeTagHex(12_500L, 480, new byte[VideoMessages.RANDOM_BYTES]);
        final VideoMessages.Tag tag = BeginTailPictures.circleOf(g);
        assertEquals(12_500, tag.durationMs);
        assertEquals(480, tag.side);
        assertTrue(read(JAVA + "BeginTailPictures.java").contains(
                "return videoTail(path, circleOf(g), posterMaxBytes);"));
        // A video that is no circle by the rules tells its own.
        g.file_name = "clip.mov";
        assertEquals(null, BeginTailPictures.circleOf(g));
        g.file_name = "circle_1a2b3c4d.mp4";
        g.msg_id_hash = "5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c";
        assertEquals(null, BeginTailPictures.circleOf(g));
    }

    @Test
    public void stop_is_a_rounded_square_drawn_as_the_design_systems_line_icons() throws IOException
    {
        // The stop of a locked recording stands with Cancel and Switch camera: the line icons of the design system,
        // stroked at its icon weight; the material stop_circle read as a big framed square beside them.
        final String overlay = read(JAVA + "CircleOverlay.java");
        assertTrue(overlay.contains("R.drawable.circle_ic_stop, R.string.circle_stop"));
        assertFalse(overlay.contains("baseline_stop_circle_24"));
        final String stop = read("src/main/res/drawable/circle_ic_stop.xml");
        final String trash = read("src/main/res/drawable/kq_ic_trash.xml");
        final java.util.regex.Pattern width = java.util.regex.Pattern.compile("android:strokeWidth=\"([0-9.]+)\"");
        final java.util.regex.Matcher a = width.matcher(stop);
        final java.util.regex.Matcher b = width.matcher(trash);
        assertTrue(a.find() && b.find());
        assertEquals("the weight of the other icons", b.group(1), a.group(1));
        final String icon = com.google.gson.JsonParser.parseString(read("../../../design/system/tokens.json"))
                .getAsJsonObject().getAsJsonObject("stroke").get("icon").getAsString();
        assertEquals("the icon stroke of tokens.json", icon, a.group(1));
        assertTrue(stop.contains("android:fillColor=\"@android:color/transparent\""));
        assertTrue(stop.contains("android:viewportWidth=\"24\""));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a6; docs/SPOKEN.md sections 4 and 5): the overlay of a circle takes the focus of
     * the camera button it comes over, TalkBack's or a keyboard's, on Stop as the circle locks; Send takes Stop's
     * place, and TalkBack's focus on Stop with it, as the preview comes; a focus in the overlay comes back to the
     * camera button before the overlay goes. The overlay sends no event of its own, where Stop and Send sent an event
     * of a focus with TalkBack on, wherever the focus stood. The overlay needs the app's resources, which the unit
     * tests lack, so its wiring is read here; the moves are AirFocusKeep's, which VoiceRecordingBarSpeechTest (pass)
     * and VoiceFocusTest (handOver) run. KHANDAQ (APP-13 a7): with them, the moves of a7, which the two tests below
     * read: the conversation leaves the reading as the circle locks, a focus in it going to Stop first, and a
     * keyboard's focus waits on the circle while the file is finished, for Send.
     */
    @Test
    public void the_overlay_moves_only_the_focus_of_the_control_it_comes_over_or_takes_the_place_of()
    {
        final String overlay = ChatPinsTest.bare(read(JAVA + "CircleOverlay.java"));
        assertFalse("no event of its own", overlay.contains("sendAccessibilityEvent"));
        assertFalse("none made by hand", overlay.contains("AccessibilityEvent"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(overlay, "staticCircleOverlayshow("),
                                   "overlay.placeRow(activity,content);",
                                   "overlay.covered=activity.findViewById(R.id.ml_button_recaudio);",
                                   "overlay.setLocked();", "overlay.setHeld();");
        assertEquals("locked: the camera button's focus to Stop, then the conversation out of the reading (a7)",
                     "{show(true,false,true,false);if(covered!=null){AirFocusKeep.pass(covered,stop);}hideUnder();}",
                     ChatPinsTest.body(overlay, "voidsetLocked()"));
        assertEquals("held: none moves, the finger holds the camera button", "{show(true,true,false,false);}",
                     ChatPinsTest.body(overlay, "voidsetHeld()"));
        assertTrue("the preview: Send in Stop's place, before Stop goes, and the circle's keyboard focus to it (a7)",
                   ChatPinsTest.body(overlay, "voidshowPreview(finalFilefile)").startsWith(
                           "{AirFocusKeep.handOver(stop,send);if(round.isFocused()){send.requestFocus();}"
                           + "show(false,false,false,true);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(overlay, "voiddismiss()"), "showUnder();",
                                   "if(covered!=null){AirFocusKeep.pass(this,covered);}", "parent.removeView(this);");
        assertEquals("these four moves of AirFocusKeep and no other", 4, count(overlay, "AirFocusKeep."));
        assertEquals("and the two of a keyboard's focus of a7 and the one of a8", 3, count(overlay, "requestFocus()"));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a7; docs/SPOKEN.md section 5): as the circle stops and its file is finished, its
     * buttons turn off, and a button turned off holds no focus: a keyboard's focus on one of the row went into the
     * conversation under the overlay. It goes to the circle first, "Video message", made a place a keyboard can
     * stand on, and only then do the buttons turn off; the preview gives it to Send. TalkBack's focus is not moved:
     * it stays on Stop, which Send takes the place of. KHANDAQ (APP-13 a8): the circle has its words before it can
     * take the focus, as where no view has the focus out of touch mode a view made focusable takes it at once
     * (a_view_made_focusable_out_of_touch_mode_where_no_view_has_the_focus_takes_it_with_its_words_then).
     */
    @Test
    public void a_keyboards_focus_waits_on_the_circle_while_the_file_is_finished_and_goes_to_send()
    {
        final String overlay = ChatPinsTest.bare(read(JAVA + "CircleOverlay.java"));
        assertEquals("the focus to the circle, then the buttons off",
                     "{if(row.hasFocus()){roundForKeys().requestFocus();}"
                     + "for(finalViewb:newView[]{cancel,switchCamera,stop}){b.setEnabled(false);}}",
                     ChatPinsTest.body(overlay, "voidsetEnding()"));
        assertEquals("the circle a place a keyboard's focus stands on, by its words, given before it can take it",
                     "{round.setContentDescription(getContext().getString(R.string.circle_kind));"
                     + "round.setFocusable(true);returnround;}",
                     ChatPinsTest.body(overlay, "privateViewroundForKeys()"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(overlay, "voidshowPreview(finalFilefile)"),
                                   "AirFocusKeep.handOver(stop,send);", "if(round.isFocused()){send.requestFocus();}",
                                   "show(false,false,false,true);");
        assertEquals("the recorder ends by setEnding alone", 1,
                     count(ChatPinsTest.bare(read(JAVA + "CircleRecorder.java")), "overlay.setEnding();"));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8; docs/SPOKEN.md section 5): keys move a keyboard's focus among the overlay's
     * own controls alone, as it covers the conversation: the search for the next control is the overlay's own, which
     * goes round them at Tab and Shift+Tab and finds none past an edge at an arrow, and Meta+Tab finds no group of
     * controls past it. A circle begun at a touch leaves the focus where it was; as the window leaves touch mode at a
     * key, the overlay gives it to Send, Stop or the circle by its state, none while it is held, and that key moves
     * it no further, as a window's own first key only places a focus. Tab took it into the conversation under it.
     * The overlay itself is no stop of a keyboard's: clicked only to keep touches from the conversation, it is set
     * not focusable right after, and no own call of its focus or its click comes later
     * (a_frame_clicked_only_to_keep_touches_is_a_stop_of_tab_until_it_is_set_not_focusable).
     */
    @Test
    public void keys_keep_a_keyboards_focus_in_the_overlay_and_after_a_touch_the_first_key_takes_it_there()
    {
        final String overlay = ChatPinsTest.bare(read(JAVA + "CircleOverlay.java"));
        assertTrue("the overlay itself no stop of a keyboard's, clicked only to keep touches from the conversation",
                   overlay.contains("setClickable(true);setOnTouchListener((v,ev)->true);setFocusable(false);"));
        final Matcher own = Pattern.compile("(?<=[;{}]|[;{}]this\\.|[;{}]super\\.)"
                                            + "(set(?:Clickable|OnClickListener|Focusable|FocusableInTouchMode)"
                                            + "\\([^;]*\\));").matcher(overlay);
        final List<String> calls = new ArrayList<>();
        while (own.find())
        {
            calls.add(own.group(1));
        }
        assertEquals("the overlay's own calls of its focus and its click: none after setFocusable(false)",
                     Arrays.asList("setClickable(true)", "setFocusable(false)"), calls);
        assertEquals("the next control among the overlay's own",
                     "{returnFocusFinder.getInstance().findNextFocus(this,focused,direction);}",
                     ChatPinsTest.body(overlay, "publicViewfocusSearch(finalViewfocused,finalintdirection)"));
        assertEquals("no group of controls past the overlay", "{returnnull;}",
                     ChatPinsTest.body(overlay, "publicViewkeyboardNavigationClusterSearch("));
        assertEquals("the window's leaving touch mode heard while the overlay stands",
                     "{super.onAttachedToWindow();getViewTreeObserver().addOnTouchModeChangeListener(touchModeLeft);}",
                     ChatPinsTest.body(overlay, "protectedvoidonAttachedToWindow()"));
        assertEquals("and no more as it goes",
                     "{getViewTreeObserver().removeOnTouchModeChangeListener(touchModeLeft);"
                     + "super.onDetachedFromWindow();}",
                     ChatPinsTest.body(overlay, "protectedvoidonDetachedFromWindow()"));
        assertTrue("touch mode left, the focus placed",
                   overlay.contains("touchModeLeft=inTouchMode->{if(!inTouchMode){placeKeyFocus();}};"));
        assertEquals("Send in the preview, none held, Stop locked, the circle as the file is finished",
                     "{finalViewfirst;if(send.getVisibility()==VISIBLE){first=send;}"
                     + "elseif(stop.getVisibility()!=VISIBLE){return;}elseif(stop.isEnabled()){first=stop;}"
                     + "else{first=roundForKeys();}"
                     + "if(first.requestFocus()){placedByKey=true;post(()->placedByKey=false);}}",
                     ChatPinsTest.body(overlay, "privatevoidplaceKeyFocus()"));
        assertEquals("the key that placed it moves it no further",
                     "{if(placedByKey&&(event.getAction()==KeyEvent.ACTION_DOWN)&&placesOnly(event.getKeyCode()))"
                     + "{placedByKey=false;returntrue;}returnsuper.dispatchKeyEvent(event);}",
                     ChatPinsTest.body(overlay, "publicbooleandispatchKeyEvent(finalKeyEventevent)"));
        assertEquals("the keys a window leaves touch mode at only to place a focus, as ViewRootImpl's",
                     "{switch(keyCode){caseKeyEvent.KEYCODE_DPAD_LEFT:caseKeyEvent.KEYCODE_DPAD_RIGHT:"
                     + "caseKeyEvent.KEYCODE_DPAD_UP:caseKeyEvent.KEYCODE_DPAD_DOWN:caseKeyEvent.KEYCODE_DPAD_CENTER:"
                     + "caseKeyEvent.KEYCODE_PAGE_UP:caseKeyEvent.KEYCODE_PAGE_DOWN:caseKeyEvent.KEYCODE_MOVE_HOME:"
                     + "caseKeyEvent.KEYCODE_MOVE_END:caseKeyEvent.KEYCODE_TAB:caseKeyEvent.KEYCODE_SPACE:"
                     + "caseKeyEvent.KEYCODE_ENTER:returntrue;default:returnfalse;}}",
                     ChatPinsTest.body(overlay, "staticbooleanplacesOnly(finalintkeyCode)"));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8): what the overlay's own focus rests on, in the framework itself since
     * Android 8 (FOCUSABLE_AUTO), on three of its versions: a frame clicked only to keep touches from what it covers,
     * as the overlay is, is focusable, as any clickable view is, and the first of its own focusables, before its
     * controls, so Tab stood on the whole overlay; set not focusable, it leaves its controls alone, and a click
     * listener set later brings no focus back. The overlay itself cannot be made here: it takes the app's resources.
     */
    @Test
    @Config(sdk = {27, 30, 34})
    public void a_frame_clicked_only_to_keep_touches_is_a_stop_of_tab_until_it_is_set_not_focusable()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final FrameLayout clicked = frameOfThreeControls(context);
        final ArrayList<View> stops = new ArrayList<>();
        clicked.addFocusables(stops, View.FOCUS_FORWARD, View.FOCUSABLES_ALL);
        assertTrue("clicked, the frame is focusable", clicked.isFocusable());
        assertEquals("a stop of Tab, and its three controls", 4, stops.size());
        assertSame("the first, before its controls", clicked, stops.get(0));

        final FrameLayout overlay = frameOfThreeControls(context);
        overlay.setFocusable(false);
        stops.clear();
        overlay.addFocusables(stops, View.FOCUS_FORWARD, View.FOCUSABLES_ALL);
        assertEquals("set not focusable, its three controls alone", 3, stops.size());
        assertFalse(stops.contains(overlay));
        overlay.setOnClickListener(v -> {
        });
        assertTrue(overlay.isClickable());
        assertFalse("a click listener set later brings no focus back", overlay.isFocusable());
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8): what the words of the circle wait on, in the framework itself, on three of
     * its versions: in a window out of touch mode where no view has the focus, as a window is when the first key after
     * a circle begun at a touch takes it out of touch mode and the overlay's state places the focus, a view made
     * focusable takes the focus at once (ViewRootImpl.focusableViewAvailable), and the event of that focus says the
     * words the view has then: the circle, given its words after, took it as a frame with no words. Given them first,
     * the event says them.
     */
    @Test
    @Config(sdk = {27, 30, 34})
    public void a_view_made_focusable_out_of_touch_mode_where_no_view_has_the_focus_takes_it_with_its_words_then()
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            final AccessibilityManager accessibility =
                    (AccessibilityManager) activity.getSystemService(Context.ACCESSIBILITY_SERVICE);
            shadowOf(accessibility).setEnabled(true);
            final FrameLayout frame = new FrameLayout(activity);
            final FrameLayout late = new FrameLayout(activity);
            final FrameLayout first = new FrameLayout(activity);
            frame.addView(late, new FrameLayout.LayoutParams(100, 100));
            frame.addView(first, new FrameLayout.LayoutParams(100, 100));
            activity.setContentView(frame);
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse("a keyboard's window", frame.isInTouchMode());
            assertFalse("where no view has the focus", frame.hasFocus());

            late.setFocusable(true);
            assertTrue("made focusable, it takes the focus at once", late.isFocused());
            late.setContentDescription("Video message");
            late.setFocusable(false);
            assertFalse("set not focusable, it gives the focus up, and no view takes it", frame.hasFocus());

            first.setContentDescription("Video message");
            first.setFocusable(true);
            assertTrue(first.isFocused());
            assertEquals("the words of the events of their focus: none, then the words given first",
                         Arrays.asList("null", "Video message"), focusWords(accessibility));
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    /** The words of each event of a focus that went out, in turn: a view's description as it took the focus. */
    private static List<String> focusWords(final AccessibilityManager accessibility)
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : shadowOf(accessibility).getSentAccessibilityEvents())
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_FOCUSED)
            {
                words.add(String.valueOf(event.getContentDescription()));
            }
        }
        return words;
    }

    /** A frame clicked as the overlay is, with a row of three controls. */
    private static FrameLayout frameOfThreeControls(final Context context)
    {
        final FrameLayout frame = new FrameLayout(context);
        frame.setClickable(true);
        final LinearLayout row = new LinearLayout(context);
        for (int i = 0; i < 3; i++)
        {
            row.addView(new ImageButton(context));
        }
        frame.addView(row);
        return frame;
    }

    /**
     * KHANDAQ (accessibility, APP-13 a7; docs/SPOKEN.md sections 4 and 5): from the lock until the overlay goes, the
     * conversation under it leaves what TalkBack reads, as the row of the field under the bar of a voice note does
     * (ChatVoiceRecordingUiHelper.cover): each view beside the overlay, a focus in it passed to Stop first, with the
     * value it had kept and given back before the camera button takes the focus back; a second lock keeps the values
     * of the first. Held, it stays read.
     */
    @Test
    public void the_conversation_under_the_overlay_leaves_the_reading_from_the_lock_until_it_goes()
    {
        final String overlay = ChatPinsTest.bare(read(JAVA + "CircleOverlay.java"));
        assertTrue(overlay.contains("privatefinalMap<View,Integer>hiddenUnder=newLinkedHashMap<>();"));
        assertEquals("each view beside the overlay, its focus to Stop, its value kept, out of the reading",
                     "{finalViewGroupparent=(ViewGroup)getParent();if(parent==null||!hiddenUnder.isEmpty()){return;}"
                     + "for(inti=0;i<parent.getChildCount();i++){finalViewunder=parent.getChildAt(i);"
                     + "if(under!=this){AirFocusKeep.pass(under,stop);"
                     + "hiddenUnder.put(under,under.getImportantForAccessibility());"
                     + "under.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);}}}",
                     ChatPinsTest.body(overlay, "privatevoidhideUnder()"));
        assertEquals("each view back with the value it had",
                     "{for(finalMap.Entry<View,Integer>under:hiddenUnder.entrySet()){"
                     + "under.getKey().setImportantForAccessibility(under.getValue());}hiddenUnder.clear();}",
                     ChatPinsTest.body(overlay, "privatevoidshowUnder()"));
        assertEquals("hidden by the lock alone", 1, count(overlay, "hideUnder();"));
        assertEquals("given back as the overlay goes alone", 1, count(overlay, "showUnder();"));
        assertFalse("held, the conversation is read", ChatPinsTest.body(overlay, "voidsetHeld()").contains("Under"));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a3b; docs/SPOKEN.md section 4): the time of a recording runs, read once
     * (RunningLine, which RunningLineTest runs, and VoiceRecordingBarSpeechTest reads as TalkBack does on the time of a
     * voice note): TalkBack's focus on it read each second. The overlay needs the app's resources, which the unit tests
     * lack, so its wiring is read here: the time runs from the moment it is in its row, which has no delegate of its
     * own, as it shows nothing but the time.
     */
    @Test
    public void the_time_of_a_recording_runs_read_once()
    {
        final String overlay = ChatPinsTest.bare(read(JAVA + "CircleOverlay.java"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(overlay, "CircleOverlay(finalContextcontext,finalActionsactions)"),
                                   "time=newTextView(context);",
                                   "row.addView(time,newLinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,"
                                   + "LayoutParams.WRAP_CONTENT));RunningLine.of(row,time).start();");
        assertEquals("the time alone runs", 1, count(overlay, "RunningLine.of("));
        assertFalse("its row has no delegate of its own", overlay.contains("setAccessibilityDelegate(row"));
        assertEquals("the time shows the time alone", 1, count(overlay, "time.setText("));
    }

    /**
     * KHANDAQ (APP-10, 15.12.2026): the ring and the time of a recording step once a frame from its start, which also
     * holds it to the minute (CircleFramesTest has the steps; begin() needs the camera and the codecs, which the unit
     * tests lack).
     */
    @Test
    public void a_recording_steps_once_a_frame_from_its_start()
    {
        final String recorder = read(JAVA + "CircleRecorder.java");
        final int begin = recorder.indexOf("private boolean begin(");
        final int next = recorder.indexOf("void preview(", begin);
        assertTrue(begin > 0 && next > begin);
        assertEquals(1, count(recorder.substring(begin, next), "frames.start();"));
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
