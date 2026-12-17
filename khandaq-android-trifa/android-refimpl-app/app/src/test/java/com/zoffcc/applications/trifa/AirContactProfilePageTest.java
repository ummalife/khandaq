package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08, W1): the contact's dossier is the kit's contact profile, a page over the whole
 * conversation, with every function it had: the person, Open chat, Call, Video call and Files, the link in words, the
 * rows of the chat, the key with its check, its copy and its QR code, then Clear history, Block and Remove. Pinned on
 * the source and the layout: unit tests have no app resources to build the page with.
 */
public class AirContactProfilePageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    @Test
    public void the_page_is_the_kit_s_in_its_order()
    {
        final String page = bare(BubbleTokens.read(RES + "layout/air_dossier.xml"));
        assertTrue(page.contains("android:background=\"?attr/kqBg\""));
        final String[] order = {
                "android:id=\"@+id/air_dossier_back\"", "android:text=\"@string/air_dossier_page_title\"",
                "android:id=\"@+id/air_dossier_rename\"", "android:id=\"@+id/air_dossier_tile\"",
                "android:id=\"@+id/air_dossier_name\"", "android:id=\"@+id/air_dossier_status\"",
                "android:id=\"@+id/air_dossier_presence\"", "android:text=\"@string/air_nc_open_chat\"",
                "android:text=\"@string/air_chat_call\"", "android:text=\"@string/chat_action_video\"",
                "android:text=\"@string/air_dossier_files_title\"", "android:text=\"@string/air_dossier_link_title\"",
                "android:id=\"@+id/air_dossier_mute_row\"", "android:id=\"@+id/air_dossier_autodelete_row\"",
                "android:id=\"@+id/air_dossier_wallpaper_row\"", "android:text=\"@string/air_dossier_key_title\"",
                "android:id=\"@+id/air_dossier_key\"", "android:id=\"@+id/air_dossier_copy\"",
                "android:id=\"@+id/air_dossier_verify\"", "android:id=\"@+id/air_dossier_qr\"",
                "android:id=\"@+id/air_dossier_clear\"", "android:id=\"@+id/air_dossier_block\"",
                "android:id=\"@+id/air_dossier_remove\""};
        int at = -1;
        for (final String part : order)
        {
            final int next = page.indexOf(part);
            assertTrue(part, next > at);
            at = next;
        }
        assertTrue(page.contains("android:contentDescription=\"@string/air_you_qr_close\""));
        assertTrue(page.contains("android:contentDescription=\"@string/air_dossier_rename\""));
        assertTrue(page.contains("android:src=\"@drawable/kq_ic_pencil\""));
        assertTrue(page.contains("android:background=\"@drawable/air_bg_button_accent\""));
        assertTrue(page.contains("android:src=\"@drawable/kq_ic_ban\""));
        // The panel's parts went: the path picture, the grip, the dimmed area.
        for (final String gone : new String[]{"AirPathView", "air_dossier_grip_area", "AirCappedScrollView"})
        {
            assertFalse(gone, page.contains(gone));
        }
        final String chat = BubbleTokens.read(RES + "layout/activity_message_list.xml");
        assertFalse(chat.contains("@layout/air_dossier"));
        assertFalse(chat.contains("air_dossier_scrim"));
    }

    @Test
    public void the_page_stands_over_the_conversation_and_keeps_every_action()
    {
        final String dossier = bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "AirDossier.java")));
        assertTrue(dossier.contains("final ViewGroup content = activity.findViewById(android.R.id.content);"));
        assertTrue(dossier.contains("root = LayoutInflater.from(activity).inflate(R.layout.air_dossier, content, "
                                    + "false); content.addView(root);"));
        assertTrue(dossier.contains("chatRoot.setImportantForAccessibility("
                                    + "View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);"));
        assertTrue(dossier.contains("back.setOnClickListener(v -> listener.onDossierCloseRequested());"));
        assertTrue(dossier.contains("openChat.setOnClickListener(v -> listener.onDossierCloseRequested());"));
        assertTrue(dossier.contains("call.setOnClickListener(v -> listener.onDossierCall());"));
        assertTrue(dossier.contains("video.setOnClickListener(v -> listener.onDossierVideoCall());"));
        for (final String action : new String[]{"listener.onDossierRename()", "listener.onDossierVerify()",
                                                "listener.onDossierUnverify()", "listener.onDossierCopy()",
                                                "listener.onDossierShowQr()", "listener.onDossierFiles()",
                                                "listener.onDossierBlock()", "listener.onDossierRemove()",
                                                "listener.onDossierClearHistory()",
                                                "listener.onDossierNotifications(muteRow)",
                                                "listener.onDossierWallpaper()", "listener.onDossierAutoDelete()"})
        {
            assertTrue(action, dossier.contains(action));
        }
        // Online with the live dot while linked, by either way; the kind of link is the card's words.
        assertTrue(dossier.contains("showPresence(content.link != AirConversationModel.LinkState.NONE);"));
        assertTrue(dossier.contains("online ? R.string.air_you_presence_online : R.string.air_you_presence_offline"));
        assertTrue(dossier.contains("linkText.setText(content.linkText);"));
        // W5: no insets of its own, as the window's content it stands in already clears the bars and the keyboard.
        assertFalse(dossier.contains("setOnApplyWindowInsetsListener"));
        assertFalse(dossier.contains("getRootWindowInsets"));
        assertFalse(dossier.contains("root.setPadding("));
        assertTrue(bare(BubbleTokens.read(JAVA + "MessageListActivity.java"))
                           .contains("ViewUtil.applyImeBottomInsets(this);"));
        assertTrue(bare(BubbleTokens.read(JAVA + "ViewUtil.java")).contains(
                "v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), Math.max(ime, nav));"));
        // It slides in from the end and simply appears with reduced motion.
        assertTrue(dossier.contains("if (AirUi.reducedMotion()) { root.setTranslationX(0f);"));
        assertTrue(dossier.contains("return root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -width : width;"));

        // The calls are the header's: the same activity methods, with their permission and offline paths.
        final String panel = bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "AirChatPanel.java")));
        assertTrue(panel.contains("public void onDossierCall() { activity.start_audio_call_to_friend(null); }"));
        assertTrue(panel.contains("public void onDossierVideoCall() { activity.start_call_to_friend(null); }"));
    }
}
