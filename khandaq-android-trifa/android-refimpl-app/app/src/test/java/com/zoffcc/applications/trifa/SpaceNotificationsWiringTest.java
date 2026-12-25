package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 9.2, 10): every notification the app posts goes through the space's
 * rules (NotificationGroup, the call's), no chat's channel is made in the second space, and the second space takes up
 * no push token, publishes no push address and wakes nothing of its own for a wake of the main space.
 */
public class SpaceNotificationsWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KQ = "src/main/java/org/khandaq/messenger/";

    private static String code(final String path)
    {
        return bare(read(path));
    }

    @Test
    public void every_notification_goes_through_the_space_s_rules()
    {
        final String group = code(JAVA + "NotificationGroup.java");
        assertTrue(group.contains("nm.notify(SpaceNotifications.tag(tag),id,SpaceNotifications.forSpace(context,n,false));"));
        assertTrue(group.contains("nm.cancel(SpaceNotifications.tag(tag),id);"));
        final String call = code(KQ + "HelperCallNotification.java");
        assertTrue(call.contains("SpaceNotifications.tag(null),INCOMING_CALL_NOTIFICATION_ID,"));
        assertTrue(call.contains("SpaceNotifications.forSpace(context,notification(context,callerName,videoCall,asCall),true)"));
        assertTrue(body(code(JAVA + "HelperMsgNotification.java"),
                                "staticStringmessage_channel_id(finalContextcontext,finalNotificationManagernm,"
                                + "finalbooleansound,finalbooleanvibrate,@NullablefinalStringchat_key")
                           .startsWith("{if(Spaces.secondLive()){returnSpaceNotifications.channel("));
    }

    /**
     * KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.2): the notifications of a call under way and of a group's audio,
     * the services' own, go by the space's rules too, set on the builder that each of their notifications comes from
     * (the updates, the microphone, the photo put in later).
     */
    @Test
    public void the_notifications_of_calls_under_way_go_through_the_space_s_rules()
    {
        assertTrue(body(code(JAVA + "CallAudioService.java"),
                        "privatenotification_and_builderbuildNotification(intplaybackStatus)").contains(
                "b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC);"
                + "SpaceNotifications.underWay(this,b,R.string.notification_call_text);"));
        assertTrue(body(code(JAVA + "GroupGroupAudioService.java"),
                        "privatengc_notification_and_builderbuildNotification(intplaybackStatus)").contains(
                "b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC);"
                + "SpaceNotifications.underWay(this,b,R.string.notification_group_video_text);"));
    }

    /**
     * KHANDAQ (SEC-05, R2 A6): the second space registers push by route ids only. It keeps no token (none in its
     * database, none for a relay of its own, no token address); it holds the device's in memory while neither its
     * level nor the main space's is Off, for its route id and its contacts' capabilities, and Firebase starts for it
     * then; a registration challenge goes to its own request.
     */
    @Test
    public void the_second_space_registers_push_by_route_ids_only()
    {
        final String relay = code(JAVA + "HelperRelay.java");
        assertTrue(body(relay, "staticvoidown_push_token_load()").startsWith(
                "{if(Spaces.secondLive()||PushOff.off){"
                + "TRIFAGlobals.global_notification_token=null;return;}"));
        assertTrue(body(relay, "publicstaticvoidapply_notification_token_auto(").startsWith(
                "{if(Spaces.secondLive()){finalStringnormalized=PushUrlValidator.normalizeOwnToken(token);"
                + "if((normalized!=null)&&PushRoutes.secondRegisters()&&!normalized.equals(second_space_token))"
                + "{second_space_token=normalized;PushRoutes.tokenChanged();}return;}if(PushOff.off){return;}"));
        assertTrue(body(relay, "staticStringroute_space_token()").equals(
                "{if(Spaces.secondLive()){returnPushRoutes.secondRegisters()?second_space_token:null;}"
                + "own_push_token_load();returnTRIFAGlobals.global_notification_token;}"));
        assertTrue(body(relay, "staticvoidsend_pushtoken_to_relay()").startsWith("{own_push_token_load();"));
        assertTrue(body(code(JAVA + "MainApplication.java"), "publicvoidonCreate()").contains(
                "if(!Spaces.secondLive()||PushRoutes.secondRegisters()){"
                + "org.khandaq.messenger.KhandaqPushHelper.initIfAvailable(this);}"));
        assertTrue(code(KQ + "KhandaqFirebaseMessagingService.java").contains(
                "if(com.zoffcc.applications.trifa.SpaceNotifications.secondSpaceRuns()){"
                + "if(data!=null&&data.containsKey(\"khandaq_reg_nonce\")){"
                + "com.zoffcc.applications.trifa.KhandaqPushCapability.onRegistrationNonce("
                + "data.get(\"khandaq_reg_cid\"),data.get(\"khandaq_reg_nonce\"));return;}"
                + "if(data!=null&&com.zoffcc.applications.trifa.PushPreviewReceiver.onWake(this,data)){return;}"
                + "com.zoffcc.applications.trifa.SpaceNotifications.wakeWithoutPreview(this,"
                + "message.getNotification()==null);return;}"));
    }

    @Test
    public void the_second_space_s_notifications_go_when_it_closes()
    {
        final String keeper = code(JAVA + "SpaceKeeper.java");
        assertTrue(body(keeper, "staticvoidclose(").contains("SpaceNotifications.removeAll(context);"));
        assertTrue(body(keeper, "staticvoideraseAll(").contains("SpaceNotifications.removeAll(device);"));
        assertTrue(body(keeper, "staticvoidatStart(").contains("SpaceNotifications.removeAll(app);"));
    }
}
