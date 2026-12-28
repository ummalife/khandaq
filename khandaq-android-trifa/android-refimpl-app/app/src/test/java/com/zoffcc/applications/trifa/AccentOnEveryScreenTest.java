package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): the places of the app that
 * still drew an accent, a choice or a link in a fixed colour take the roles of the palette in force, so a theme and a
 * person's own colours reach them: the round confirm of the photo crop, the progress and the caret of the media
 * screens, the colour of the call notifications, the current reaction, the glow of a list scrolled past its end, the
 * words and links of the old conference screen and the chosen row of its members' drawer. The date under a message of
 * that screen, drawn in a fixed light grey on the page, takes the page's service ink. The app's resources are not
 * loaded in the unit tests: the code, the styles and the layouts are read as written.
 */
public class AccentOnEveryScreenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    private static String read(final String name)
    {
        return BubbleTokens.read(name);
    }

    private static String xml(final String name)
    {
        return XML_COMMENT.matcher(read(RES + name)).replaceAll(" ");
    }

    /** The source of a method of the app's code, from its signature to the line that closes it. */
    private static String method(final String file, final String signature)
    {
        final String source = read(JAVA + file);
        final int start = source.indexOf(signature);
        assertTrue(file + ": " + signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(file + ": the end of " + signature, end > start);
        return source.substring(start, end);
    }

    /** A style of a values file, from its opening tag to its end. */
    private static String style(final String values, final String name)
    {
        final String text = xml(values);
        final int start = text.indexOf("<style name=\"" + name + "\"");
        assertTrue(values + ": " + name, start >= 0);
        final int end = text.indexOf("</style>", start);
        assertTrue(values + ": the end of " + name, end > start);
        return text.substring(start, end);
    }

    /** The element of a layout that has the id given, from its tag to the end of its attributes. */
    private static String element(final String layout, final String id)
    {
        final String text = xml(layout);
        final int at = text.indexOf("android:id=\"@+id/" + id + "\"");
        assertTrue(layout + ": " + id, at >= 0);
        final int start = text.lastIndexOf('<', at);
        final int end = text.indexOf('>', at);
        assertTrue(layout + ": the end of " + id, start >= 0 && end > at);
        return text.substring(start, end);
    }

    /**
     * A: the round confirm of the photo crop is the accent, its check in the ink drawn on the accent. The crop is drawn
     * dark (uCrop's black around the photo), so it takes the night resources before AppCompat makes its base context,
     * as the media screens do, and its palette is that of the dark side: there the accent keeps 4.5:1 on black and
     * on-accent 4.5:1 on it in every palette (KqDeriveTest); on the light side it fell under 3:1 on black.
     */
    @Test
    public void the_crop_confirm_is_the_accent_with_its_ink()
    {
        final String create = method("AvatarCropActivity.java", "public void onCreate(").replaceAll("\\s+", " ");
        assertTrue(create.contains("bg.setColor(AirUi.color(this, R.color.kq_accent));"));
        assertTrue(create.contains("ImageViewCompat.setImageTintList(confirm, "
                                   + "ColorStateList.valueOf(AirUi.color(this, R.color.kq_on_accent)));"));
        assertFalse("the old teal", read(JAVA + "AvatarCropActivity.java").contains("khandaq_teal"));
        assertTrue(read(JAVA + "AvatarCropActivity.java")
                           .contains("public class AvatarCropActivity extends PhotoCropActivity"));
        final String attach = method("PhotoCropActivity.java", "protected void attachBaseContext(");
        final int night = attach.indexOf("getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);");
        assertTrue("the crop is drawn dark", night >= 0);
        assertTrue("before AppCompat makes the base context", attach.indexOf("super.attachBaseContext(") > night);
        final String made = method("PhotoCropActivity.java", "public void onCreate(");
        final int palette = made.indexOf("KqPalette.apply(this);");
        assertTrue("the palette of that side before the first view",
                   palette >= 0 && made.indexOf("super.onCreate(") > palette);
    }

    /**
     * B: the media screens (the viewer, a document, the markup of a photo, a media to send) draw their progress, a
     * caret and its handles and the chosen tab of the emoji in the accent of the palette in force on their side. Their
     * theme is AppCompat's, whose accent was its own teal.
     */
    @Test
    public void the_media_screens_take_the_accent()
    {
        assertTrue(style("values/styles.xml", "KhandaqMediaTheme")
                           .contains("<item name=\"colorAccent\">?attr/kqAccent</item>"));
    }

    /** C: the notification of a call, a group call and a conference call is in the accent, as a message's. */
    @Test
    public void the_call_notifications_take_the_accent()
    {
        assertTrue(read(JAVA + "HelperMsgNotification.java")
                           .contains("b.setColor(AirUi.color(context_s, R.color.kq_accent));"));
        for (final String service : new String[]{"CallAudioService.java", "GroupGroupAudioService.java",
                                                 "ConfGroupAudioService.java"})
        {
            final String source = read(JAVA + service);
            assertTrue(service, source.contains("b.setColor(AirUi.color(this, R.color.kq_accent));"));
            assertFalse(service, source.contains("b.setColor(getResources().getColor(R.color.colorPrimary));"));
        }
    }

    /** D: the reaction a person gave is marked among the quick ones in the selected role, and said to be chosen. */
    @Test
    public void the_current_reaction_is_marked_in_the_selected_role()
    {
        final String dialog = method("HelperMessageReaction.java", "static void showQuickReactionDialog(");
        assertTrue(dialog.contains("tv.setBackgroundColor(AirUi.color(context, R.color.kq_selected));"));
        assertTrue(dialog.contains("tv.setSelected(true);"));
        assertFalse("a fixed blue", dialog.contains("0x336C9DE0"));
    }

    /** E: a list scrolled past its end glows in the accent (Android 8 to 11), not in the old primary teal. */
    @Test
    public void the_glow_past_the_end_of_a_list_is_the_accent()
    {
        for (final String values : new String[]{"values/styles.xml", "values-night/styles.xml"})
        {
            assertTrue(values, style(values, "AppTheme")
                                       .contains("<item name=\"android:colorEdgeEffect\">?attr/kqAccent</item>"));
        }
    }

    /**
     * F: the words of the old conference screen, their links and mentions are in the inks of their bubble, as the
     * transcript draws them: theirs, ours and a service line's. They were black or white by the fill's brightness, with
     * blue or yellow links, and ours took the default red of the links.
     */
    @Test
    public void the_old_conference_words_take_the_inks_of_their_bubble()
    {
        final String theirs = method("ConferenceMessageListHolder_text_incoming_not_read.java",
                                     "public void bindMessageList(");
        assertTrue(theirs.contains(
                "AirTranscript.inkWords(textView, is_system_message ? AirBubbleFill.SERVICE : AirBubbleFill.OTHER);"));
        for (final String fixed : new String[]{"Color.BLUE", "Color.YELLOW", "Color.BLACK", "Color.WHITE",
                                               "isColorDarkBrightness"})
        {
            assertFalse(fixed, theirs.contains(fixed));
        }
        final String ours = method("ConferenceMessageListHolder_text_outgoing_read.java",
                                   "public void bindMessageList(");
        final int inks = ours.indexOf("AirTranscript.inkWords(textView, AirBubbleFill.OWN);");
        assertTrue("ours in their inks", inks >= 0);
        assertTrue("before the links are made", inks < ours.indexOf("textView.setAutoLinkText(m.text);"));
    }

    /** G: the chosen row of the drawer of an old conference's members is in the selected role, its words in ink. */
    @Test
    public void the_chosen_row_of_a_drawer_is_in_the_palette()
    {
        for (final String values : new String[]{"values/styles.xml", "values-night/styles.xml"})
        {
            final String theme = style(values, "AppTheme");
            assertTrue(values, theme.contains("<item name=\"material_drawer_selected\">?attr/kqSelected</item>"));
            assertTrue(values, theme.contains("<item name=\"material_drawer_selected_text\">?attr/kqInk</item>"));
        }
    }

    /**
     * H (contrast): the date under a message of the old conference screen stands on the page, so it is in the page's
     * service ink (ink-3: the time, captions), ours and theirs; a fixed light grey could hardly be read on a light
     * page.
     */
    @Test
    public void the_old_conference_date_is_in_the_service_ink_of_the_page()
    {
        for (final String layout : new String[]{"layout/message_list_self_entry_read.xml",
                                                "layout/message_list_entry_read.xml"})
        {
            final String date = element(layout, "date_time");
            assertTrue(layout, date.contains("android:textColor=\"?attr/kqInk3\""));
            assertFalse(layout, date.contains("#EFEFEF"));
        }
    }
}
