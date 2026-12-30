package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds, 29.11): where the app tells KhandaqSounds of a send, a message and a call (docs/SOUNDS.md). These
 * paths need a screen, toxcore or a call, so they are pinned in the source, as the other wiring tests do: message_out
 * once per send action and never on a retry, a resend or a caption; the tones of a call on each of its paths, the
 * phone's ringtone for theirs; notifications that show without a sound in a call and within the burst limit.
 */
public class SoundWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String SENT = "KhandaqSounds.messageSent();";

    // ---- rule 2: message_out ----

    @Test
    public void only_the_send_actions_play_message_out()
    {
        final Set<String> found = new TreeSet<>();
        final File[] sources = file(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(sources != null && sources.length > 100);
        for (final File source : sources)
        {
            if (!source.getName().equals("KhandaqSounds.java") && code(source.getName()).contains(SENT))
            {
                found.add(source.getName());
            }
        }
        // No retry, resend, delivery watchdog or service loop is among them.
        // KHANDAQ (MED-25): and the Send of a photo or a video offered as a file when it cannot go as media.
        assertEquals(new TreeSet<>(Arrays.asList("AirForwardPicker.java", "ConferenceMessageListActivity.java",
                                                 "FavoritesChatHelper.java", "GroupMessageListActivity.java",
                                                 "MediaSendPreviewHelper.java", "MessageListActivity.java",
                                                 "OutgoingMedia.java", "ShareActivity.java")), found);
        assertEquals(2, count(code("OutgoingMedia.java"), SENT));
        // KHANDAQ (task 26): and a circle that goes, in each chat (circle_host), as a voice note.
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): and, in each chat, the Send of an SVG pasted into the field,
        // asked about as a document picked with File is; on Send only, not when its question is closed.
        assertEquals(6, count(code("MessageListActivity.java"), SENT));
        assertEquals(7, count(code("GroupMessageListActivity.java"), SENT));
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            assertTrue(chat, flat(body(code(chat), "private void askPastedFile(final Uri file, final Runnable next)"))
                    .contains(SENT + " }, next);"));
        }
        assertEquals(2, count(code("MediaSendPreviewHelper.java"), SENT));
        assertEquals(1, count(code("ConferenceMessageListActivity.java"), SENT));
        assertEquals(3, count(code("ShareActivity.java"), SENT));
        assertEquals(1, count(code("FavoritesChatHelper.java"), SENT));
        // KHANDAQ (wave 1, 30.11.2026): a forward to the chat chosen plays once, whatever it carries.
        // KHANDAQ (inbox #122, G4 of DESIGN-forward-multi.md): to all the chats chosen, once, when something went; an
        // album too (MediaAlbumActions no longer sends it to Saved Messages on its own).
        assertEquals(1, count(code("AirForwardPicker.java"), SENT));
        assertTrue(flat(body(code("AirForwardPicker.java"), "static String told(")).contains(
                "if (result.sound) { " + SENT + " }"));
        assertFalse(code("AirForwardSend.java").contains("KhandaqSounds"));
    }

    @Test
    public void a_text_or_a_location_of_a_contact_plays_once_and_an_edit_or_a_caption_not()
    {
        final String chat = code("MessageListActivity.java");
        final String send = body(chat, "public void send_text_message(final String friend_pubkey, final String message, "
                                       + "final boolean rawStandalone)");
        final int sound = send.indexOf(SENT);
        assertTrue(send.indexOf("ChatReplyPreviewController.isEditActive()") < sound);
        assertTrue(send.lastIndexOf("return;", sound) > send.indexOf("isEditActive()"));
        assertTrue(sound < send.indexOf("send_composed_text_message("));
        assertTrue(flat(send).contains("if ((fullText != null) && !fullText.isEmpty()) { " + SENT + " }"));
        // The location pin goes through it (rawStandalone).
        assertTrue(chat.contains("send_text_message(pk, HelperLocationMessage.encode(latitude, longitude), true);"));
        assertFalse(body(chat, "private static void send_composed_text_message(").contains("KhandaqSounds"));
        assertFalse(body(chat, "static void send_caption_text(").contains("KhandaqSounds"));
    }

    @Test
    public void a_voice_message_plays_once_it_is_queued()
    {
        assertTrue(flat(code("MessageListActivity.java")).contains(
                "f2.getParent(), f2.getName(), null, f2.length(), false, true, true) != -1L) { " + SENT + " }"));
        final String group = body(code("GroupMessageListActivity.java"),
                                  "static void send_group_voice_recording_file(");
        assertTrue(flat(group).contains("if (handle == null) { HelperGeneric.logI(TAG, "
                                        + "\"send_group_voice_recording_file:add_outgoing_file failed\"); } else { "
                                        + SENT + " }"));
    }

    @Test
    public void a_group_text_plays_once_for_all_its_parts_and_a_group_edit_not()
    {
        final String send = body(code("GroupMessageListActivity.java"), "synchronized public void send_message_onclick(");
        final int sound = send.indexOf(SENT);
        assertEquals(1, count(send, SENT));
        assertTrue(send.indexOf("isEditActive()") < sound);
        assertTrue(send.indexOf("if (!ranges.isEmpty())") < sound);
        assertTrue(sound < send.indexOf("GROUP_TEXT_SENDER.execute("));
        // Its parts go after it, on the sender, a message at a time, each in the group's lane (task 50,
        // GroupWholeSend.sendText).
        final int sender = send.indexOf("GROUP_TEXT_SENDER.execute(");
        assertTrue(sound < send.indexOf("GroupWholeSend.sendText(", sender));
        assertTrue(flat(code("GroupMessageListActivity.java")).contains(
                "final String pin = HelperLocationMessage.encode(latitude, longitude); final android.content.Context "
                + "app = getApplicationContext(); " + SENT));
    }

    @Test
    public void files_picked_together_a_share_and_a_forward_play_once()
    {
        final String media = code("MediaSendPreviewHelper.java");
        final String dispatch = body(media, "public static void dispatchAttachments(");
        assertEquals(1, count(dispatch, SENT));
        // KHANDAQ (task 14): after the files over the limit are refused (OutgoingFileLimit), before any is queued.
        assertTrue(dispatch.indexOf("OutgoingFileLimit.keepFitting(") < dispatch.indexOf(SENT));
        assertTrue(dispatch.indexOf(SENT) < dispatch.indexOf("OutgoingAttachmentQueue.enqueueGroupUris("));
        assertTrue(dispatch.indexOf(SENT) < dispatch.indexOf("MessageListActivity.add_attachment("));
        final String confirmed = body(media, "static void sendConfirmedMedia(");
        assertEquals(1, count(confirmed, SENT));
        assertTrue(confirmed.indexOf(SENT) < confirmed.indexOf("OutgoingAttachmentQueue.enqueueGroupUris("));
        // The contact's branch plays through dispatchAttachments, and its caption is a caption (with an album's plan).
        // KHANDAQ (GRP-16): with no topic, a person's.
        assertTrue(confirmed.indexOf("dispatchAttachments(context, sendable, target, friendnum, groupId, activityPeer, "
                                     + "album, null);")
                   > confirmed.indexOf("return;"));

        // KHANDAQ (task 14): the files of a forward to Saved Messages are copied off the main thread, and the forward
        // plays once it is over (forwarded), the files copied or not: once, as before.
        final String forward = body(code("FavoritesChatHelper.java"), "private static void forwardFromIds(");
        assertEquals(0, count(forward, SENT));
        assertEquals(2, count(forward, "forwarded("));
        final String over = body(code("FavoritesChatHelper.java"), "private static void forwarded(");
        assertEquals(1, count(over, SENT));
        assertTrue(flat(over).contains("if ((text.length() > 0) || (savedFiles > 0)) { " + SENT + " }"));
        assertFalse(body(code("FavoritesChatHelper.java"), "static long sendTextMessage(").contains("KhandaqSounds"));

        final String share = code("ShareActivity.java");
        assertTrue(flat(share).contains("if (saved_final > 0) { " + SENT + " }"));
    }

    // ---- rule 5: calls ----

    @Test
    public void the_tones_of_a_call_follow_it_on_every_path()
    {
        final String call = code("HelperCall.java");
        assertTrue(flat(body(call, "static void callBegins(")).contains(
                "if (incoming) { KhandaqSounds.CALL.ringingIn(); } else if (Callstate.state != 0) { "
                + "KhandaqSounds.CALL.ringingOut(); }"));
        assertTrue(flat(body(call, "static void callEnds()")).trim().startsWith("KhandaqSounds.CALL.ended();"));
        // Every end of a call comes through reset_values, which tells callEnds first.
        assertTrue(flat(body(code("Callstate.java"), "static void reset_values()")).trim()
                                                                                   .startsWith("HelperCall.callEnds();"));

        final String screen = code("CallingActivity.java");
        final String started = body(screen, "static void on_call_started_actions()");
        assertTrue(started.indexOf("stop_ringtone();") < started.indexOf("KhandaqSounds.CALL.connected();"));
        assertTrue(flat(body(screen, "protected void onDestroy()")).contains(
                "if (isFinishing() && (ca == this)) { KhandaqSounds.CALL.screenClosed(); }"));
        // Going to the background does not stop a call's tones.
        assertFalse(body(screen, "protected void onPause()").contains("KhandaqSounds"));
        assertFalse(body(screen, "protected void onStop()").contains("KhandaqSounds"));
        // Their call rings with the phone's own ringtone.
        assertTrue(body(screen, "void start_ringtone()").contains("RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)"));
        assertFalse(screen.contains("khandaq_call_incoming"));

        final String chat = code("MessageListActivity.java");
        assertTrue(flat(chat).contains("HelperCall.logCallEvent(friend_pk, R.string.call_log_failed); "
                                       + "KhandaqSounds.CALL.failed();"));
        assertEquals(3, count(call, "KhandaqSounds.CALL."));
        assertEquals(2, count(screen, "KhandaqSounds.CALL."));
        assertEquals(1, count(chat, "KhandaqSounds.CALL."));
    }

    // ---- rules 1, 3, 4 and 6: what arrives ----

    @Test
    public void every_tell_of_a_message_asks_the_policy_and_never_sounds_twice()
    {
        final String notifications = code("HelperMsgNotification.java");
        assertFalse(notifications.contains("last_message_sound_timestamp"));
        assertEquals(6, count(notifications, "KhandaqSounds.messageArrived("));
        final String flat = flat(notifications);
        // The band, and the main screen or the chat on screen: the app plays it, once.
        // KHANDAQ (sounds v2, 30.11): with the chat's own sound (docs/SOUNDS.md, rule 10).
        assertTrue(flat.contains("if (AirBand.show(band)) { if (KhandaqSounds.messageArrived(sent_at_ms, reaction, "
                                 + "false, false, chat_sound) == SoundPolicy.Sound.NOTIFICATION) { "
                                 + "play_message_sound_only(chat_sound); } return; }"));
        // KHANDAQ (SEC-05, A2): at Off the chat on screen keeps message_in and no notification sound plays.
        assertTrue(flat.contains("&& (KhandaqSounds.messageArrived(sent_at_ms, reaction, chat_on_screen, false, "
                                 + "chat_sound) == SoundPolicy.Sound.NOTIFICATION) && !off) { "
                                 + "play_message_sound_only(chat_sound); } return; }"));
        // A system notification sounds with its channel, or shows without a sound.
        assertTrue(flat.contains("else if (PREF__notification_sound && (KhandaqSounds.messageArrived(sent_at_ms, "
                                 + "reaction, false, true, chat_sound) != SoundPolicy.Sound.NOTIFICATION)) { "
                                 + "b.setSilent(true); }"));
        assertTrue(flat.contains("if (!PREF__notification_sound || (KhandaqSounds.messageArrived(0L, false, false, true)"
                                 + " != SoundPolicy.Sound.NOTIFICATION)) { b.setSilent(true); }"));
        assertTrue(flat(code("PushPreviewReceiver.java")).contains(
                "if (sound && (KhandaqSounds.messageArrived(0L, event.reaction, false, true, chatSound) != "
                + "SoundPolicy.Sound.NOTIFICATION)) { b.setSilent(true); }"));
        assertTrue(flat(code("WakePush.java")).contains(
                "if (KhandaqSounds.messageArrived(0L, false, false, true) != SoundPolicy.Sound.NOTIFICATION) { "
                + "b.setSilent(true); }"));

        // A conference on screen posts nothing: message_in, unless it is muted.
        final String main = flat(code("MainActivity.java"));
        assertTrue(main.contains("sound_on_screen = do_notification; do_notification = false;"));
        assertTrue(main.contains("else if (sound_on_screen) { KhandaqSounds.messageArrived(0L, false, true, false, "
                                 + "ChatMuteStore.readSound(m.conference_identifier)); }"));
    }

    // ---- rule 7: settings and channels ----

    @Test
    public void the_app_loads_the_switch_and_the_sounds_at_start()
    {
        final String app = code("MainApplication.java");
        assertTrue(app.indexOf("ChatSoundPreference.load(sp);") > 0);
        assertTrue(app.indexOf("ChatSoundPreference.load(sp);") < app.indexOf("sp.registerOnSharedPreferenceChangeListener"));
        assertTrue(app.contains("if (ChatSoundPreference.concerns(key))"));
        assertTrue(app.contains("KhandaqSounds.init(this);"));
        assertTrue(app.contains("ensureFcmNotificationChannel(this);"));

        final String settings = code("SettingsTabFragment.java");
        assertTrue(settings.contains("getString(R.string.air_settings_chat_sounds), false)"));
        // KHANDAQ (redesign v2, C11): its note under its card, as the kit's footnote.
        assertTrue(flat(settings).contains("AirScreenKit.addSection(sectionTop, null, "
                                           + "getString(R.string.air_settings_chat_sounds_note), "
                                           + "AirScreenKit.plateOf(context, chatSounds));"));
        assertTrue(settings.contains("chatSounds.withSwitch(ChatSoundPreference.on, (button, checked) -> "
                                     + "ChatSoundPreference.set(prefs, checked));"));
    }

    // ---- version 2, rule 9: the sound set ----

    @Test
    public void the_app_loads_the_sound_set_at_start_and_follows_it()
    {
        final String app = code("MainApplication.java");
        assertTrue(app.indexOf("SoundSet.load(sp);") > 0);
        assertTrue(app.indexOf("SoundSet.load(sp);") < app.indexOf("sp.registerOnSharedPreferenceChangeListener"));
        assertTrue(flat(app).contains("if (SoundSet.concerns(key)) { SoundSet.load(sharedPreferences); }"));
        // Every message the app is told of, and every send, sound with the chosen set.
        final String sounds = code("KhandaqSounds.java");
        // KHANDAQ (sounds v2, 30.11): the overload with the chat's own sound, the one the others call.
        assertTrue(body(sounds, "final boolean systemNotification, final String chatSound)").contains(
                ".soundSet(SoundSet.chosen)"));
        assertTrue(body(sounds, "static void messageSent()").contains(".soundSet(SoundSet.chosen)"));
    }

    @Test
    public void settings_hold_sounds_with_the_sound_set_then_sounds_in_chat()
    {
        final String settings = flat(code("SettingsTabFragment.java"));
        assertTrue(settings.contains("soundSetRow = navigationRow(context, R.string.air_sound_set, () -> "
                                     + "startActivity(new Intent(context, AirSoundSetActivity.class)));"));
        // Sounds opens a screen of its own since task 19C (G-28), whose header names it.
        assertTrue(settings.contains("AirScreenKit.addSection(sectionTop, null, null, "
                                     + "AirScreenKit.plateOf(context, soundSetRow, vibrationRow(context, prefs))); "
                                     + "AirScreenKit.addSection(sectionTop, null, "
                                     + "getString(R.string.air_settings_chat_sounds_note), "
                                     + "AirScreenKit.plateOf(context, chatSounds));"));
        // Sounds in chat moved there: the notifications keep the rest (Notify and Sound since task 19C, NOT-05).
        assertTrue(settings.contains("AirScreenKit.plateOf(context, sound, busySound)"));
        assertEquals(1, count(settings, "chatSounds)"));
        // The value follows a choice made on its screen.
        assertTrue(body(settings, "public void onResume()").contains(
                "soundSetRow.setValue(AirSoundSetActivity.summary(context));"));

        assertTrue(flat(read("src/main/AndroidManifest.xml")).contains(
                "android:name=\"com.zoffcc.applications.trifa.AirSoundSetActivity\""));
        final String screen = code("AirSoundSetActivity.java");
        // A preview plays as the notification would and stops when the screen goes.
        assertTrue(body(screen, "private void play(").contains(
                "ringtone.setAudioAttributes(HelperMsgNotification.notification_sound_attributes());"));
        assertTrue(flat(body(screen, "protected void onPause()")).trim().startsWith("stopPreview();"));
        // A pick moves the channels to the set (rule 13) before it plays.
        final String pick = body(screen, "private void pick(");
        assertTrue(pick.indexOf("SoundSet.choose(") < pick.indexOf("SoundChannels.setChanged(this, nm, set, "
                                                                    + "variantsNow());"));
        assertTrue(pick.indexOf("SoundChannels.setChanged(") < pick.indexOf("play(SoundChannels.setSoundUri(this, set));"));
    }

    @Test
    public void notifications_post_on_the_set_s_channel_and_the_app_plays_the_set_s_file()
    {
        final String notifications = code("HelperMsgNotification.java");
        final String channelBody = body(notifications,
                                        "@Nullable final String chat_name, @Nullable final String chat_sound)");
        assertTrue(flat(channelBody).contains(
                "return SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, SoundSet.chosen, "
                + "SoundPolicy.Variant.of(vibrate));"));
        final String request = flat(notifications);
        // KHANDAQ (sounds v2, 30.11): the variant by the vibration setting and the ringer of the moment (rule 12).
        assertTrue(request.contains("final String channel_id = SoundChannels.channel(c, nm, "
                                    + "SoundChannels.Kind.REQUESTS, SoundSet.chosen, "
                                    + "SoundPolicy.Variant.of(KhandaqVibration.vibratesNow(c)));"));
        assertTrue(request.contains("NotificationGroup.builder(c, nm, channel_id);"));
        assertFalse(request.contains("new NotificationCompat.Builder(c, CHANNEL_ID_REQUESTS)"));
        assertTrue(body(notifications, "static void play_message_sound_only(@Nullable final String chat_sound)")
                           .contains("final Uri sound_uri = app_sound_uri(context_s, chat_sound);"));
        // The channels of version 1 are made only until the first change.
        assertTrue(flat(body(notifications, "static void ensure_notification_channels(")).contains(
                "if (!SoundChannels.moved(nm, SoundChannels.Kind.MESSAGES)) { "
                + "ensure_first_ringing_channels(context, nm); }"));
        assertTrue(body(notifications, "static void ensure_request_channel(").contains(
                "SoundChannels.moved(nm, SoundChannels.Kind.REQUESTS)"));
    }

    @Test
    public void fcm_takes_the_new_wake_channel_for_the_old_id_the_relay_names()
    {
        final String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(flat(manifest).contains("android:name=\"com.google.firebase.messaging.default_notification_channel_id\""
                                           + " android:value=\"" + org.khandaq.messenger.KhandaqPush.FCM_WAKE_CHANNEL_ID
                                           + "\""));
    }

    @Test
    public void the_words_are_there_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "Sounds in chat", "A sound when you send or receive a message in an open chat"},
                {"values-ru", "Звуки в чате", "Звук при отправке и получении сообщения в открытом чате"},
                {"values-ar", "أصوات المحادثة", "صوت عند إرسال رسالة أو استلامها في محادثة مفتوحة"},
                {"values-zh-rCN", "聊天提示音", "在打开的聊天中发送或接收消息时播放提示音"},
        };
        for (final String[] language : expected)
        {
            final String strings = read("src/main/res/" + language[0] + "/strings_air.xml");
            assertEquals(language[0], language[1], string(strings, "air_settings_chat_sounds", language[0]));
            assertEquals(language[0], language[2], string(strings, "air_settings_chat_sounds_note", language[0]));
        }
    }

    @Test
    public void the_words_of_the_sound_sets_are_there_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "Sounds", "Sound set", "Tap a set to hear its notification", "Set in phone settings: %1$s",
                        "Drops", "Clicks", "Wood", "Paper", "Bubbles"},
                {"values-ru", "Звуки", "Набор звуков", "Нажмите на набор, чтобы услышать его уведомление",
                        "Из настроек телефона: %1$s", "Капли", "Щелчки", "Дерево", "Бумага", "Пузырьки"},
                {"values-ar", "الأصوات", "مجموعة الأصوات", "اضغط على مجموعة لسماع صوت إشعارها",
                        "من إعدادات الهاتف: %1$s", "قطرات", "نقرات", "خشب", "ورق", "فقاعات"},
                {"values-zh-rCN", "声音", "提示音方案", "点按方案即可试听通知音", "手机设置中的提示音：%1$s", "水滴", "咔嗒",
                        "木头", "纸张", "气泡"},
        };
        final String[] names = {"air_settings_sounds", "air_sound_set", "air_sound_set_note", "air_sound_set_phone",
                "air_sound_set_drops", "air_sound_set_clicks", "air_sound_set_wood", "air_sound_set_paper",
                "air_sound_set_bubbles"};
        for (final String[] language : expected)
        {
            final String strings = read("src/main/res/" + language[0] + "/strings_air.xml");
            for (int i = 0; i < names.length; i++)
            {
                assertEquals(language[0] + " " + names[i], language[i + 1], string(strings, names[i], language[0]));
            }
        }
    }

    /**
     * KHANDAQ (sounds v2, 30.11): every set's three chat sounds (Drops under the names of version 1) and the call
     * tones but call_incoming and call_waiting, as build-sounds.py exports them for Android.
     */
    @Test
    public void android_has_the_sounds_it_plays_and_no_others()
    {
        final String[] raw = file("src/main/res/raw").list((dir, name) -> name.startsWith("khandaq_"));
        assertTrue(raw != null);
        assertEquals(new HashSet<>(Arrays.asList("khandaq_message_in.wav", "khandaq_message_out.wav",
                                                 "khandaq_notification.wav", "khandaq_call_outgoing.wav",
                                                 "khandaq_call_connected.wav", "khandaq_call_ended.wav",
                                                 "khandaq_clicks_message_in.wav", "khandaq_clicks_message_out.wav",
                                                 "khandaq_clicks_notification.wav",
                                                 "khandaq_wood_message_in.wav", "khandaq_wood_message_out.wav",
                                                 "khandaq_wood_notification.wav",
                                                 "khandaq_paper_message_in.wav", "khandaq_paper_message_out.wav",
                                                 "khandaq_paper_notification.wav",
                                                 "khandaq_bubbles_message_in.wav", "khandaq_bubbles_message_out.wav",
                                                 "khandaq_bubbles_notification.wav")),
                     new HashSet<>(Arrays.asList(raw)));
        for (final String set : SoundSet.ALL)
        {
            for (final SoundPolicy.Sound sound : new SoundPolicy.Sound[]{SoundPolicy.Sound.MESSAGE_IN,
                    SoundPolicy.Sound.MESSAGE_OUT, SoundPolicy.Sound.NOTIFICATION})
            {
                assertTrue(set + " " + sound, Arrays.asList(raw).contains(SoundSet.rawName(set, sound) + ".wav"));
            }
        }
    }

    // ---- helpers ----

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    /** The text with every run of white space made one space, so that a check does not hang on line breaks. */
    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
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

    /** The body of the method that starts with {@code head}, without its braces. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }
}
