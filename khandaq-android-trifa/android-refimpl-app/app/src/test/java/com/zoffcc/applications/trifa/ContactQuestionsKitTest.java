package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, registry C08, 19.12.2026): what has no mockup of its own on a contact's profile takes the kit's
 * nearest parts. Rename, Remove contact and Clear history are the block's card from below (a hero over the question,
 * the verb filled, Cancel as a link); the key's QR code is drawn as the My QR code card (AirQrView); on an invitation's
 * card Join with a password is the kit's quiet link, and its sheet the same card as Rename.
 */
public class ContactQuestionsKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String panel()
    {
        return ChatPinsTest.read(JAVA + "AirChatPanel.java");
    }

    @Test
    public void rename_is_the_kit_s_card_with_the_field_and_the_same_rules()
    {
        final String rename = ChatPinsTest.bare(ChatPinsTest.body(panel(),
                                                                  "private static void showRenameDialog("));
        ChatPinsTest.assertInOrder(rename, "AirSheet.card(activity,personHero(activity,key,s),"
                                           + "activity.getString(R.string.air_dossier_rename_title),null);",
                                   "newAirStepKit.LineField(sheet.context,null,false);", "input.setText(s.alias);",
                                   "input.setHint(s.alias.isEmpty()?s.name:s.ownName);",
                                   "sheet.add(line,R.dimen.kq_space_16);",
                                   "sheet.fillVerb(activity.getString(R.string.air_tray_save),R.drawable.kq_ic_check,"
                                   + "false,",
                                   "OwnNameField.nameToKeep(String.valueOf(input.getText()),true);",
                                   ".alias_name(alias).execute();", "sheet.cancelLink();",
                                   "OwnNameField.watchAlias(input,", "save.setEnabled(valid);",
                                   "sheet.dialog.setOnDismissListener(d->watching[0].stop());",
                                   "if(!sheet.withKeyboard().show())", "AirStepKit.showKeyboard(input);");
        assertFalse("no system dialog", rename.contains("AlertDialog"));
    }

    @Test
    public void remove_and_clear_history_are_the_block_s_card()
    {
        final String remove = ChatPinsTest.bare(ChatPinsTest.body(panel(), "public void onDossierRemove()"));
        assertTrue(remove.contains("AirQuestion.confirm(activity,personHero(activity,key,s),"
                                   + "activity.getString(R.string.air_dossier_remove_title_format,"
                                   + "NameRules.isolate(s.name)),"
                                   + "activity.getString(R.string.air_dossier_remove_message),"
                                   + "activity.getString(R.string.air_dossier_remove),R.drawable.kq_ic_trash_2,true,"
                                   + "()->removeContact(key));"));
        final String clear = ChatPinsTest.bare(ChatPinsTest.body(panel(), "public void onDossierClearHistory()"));
        assertTrue(clear.contains("AirQuestion.confirm(activity,AirScreenKit.heroDisc(activity,R.drawable.kq_ic_trash,"
                                  + "R.color.kq_sunken,R.color.kq_danger,R.dimen.air_hero_disc_glyph),"
                                  + "activity.getString(R.string.air_dossier_clear_history_title),"
                                  + "activity.getString(R.string.air_dossier_clear_history_message),"
                                  + "activity.getString(R.string.air_dossier_clear_history),R.drawable.kq_ic_trash,"
                                  + "true,"));
        for (final String ask : new String[]{remove, clear})
        {
            assertFalse(ask.contains("AirQuestion.ask("));
        }
    }

    @Test
    public void the_key_s_code_is_drawn_as_my_qr_code()
    {
        final String qr = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirKeyQr.java"));
        ChatPinsTest.assertInOrder(qr, "finalAirQrViewcode=newAirQrView(activity);", "code.setText(payload);",
                                   "code.setSide(Math.min(res.getDimensionPixelSize(R.dimen.kq_size_qr_page),room));",
                                   "content.addView(code,codeParams);");
        assertFalse("no scaled picture any more", qr.contains("encodeAsBitmap"));
        assertFalse(qr.contains("BitmapDrawable"));
        final String panel = ChatPinsTest.bare(ChatPinsTest.body(panel(), "public void onDossierShowQr()"));
        assertTrue(panel.contains("AirKeyQr.show(activity,key,key,heading,"));
        assertFalse(panel.contains("encodeAsBitmap"));
    }

    @Test
    public void join_with_a_password_is_the_kit_s_quiet_link()
    {
        final String card = ChatPinsTest.read("src/main/res/layout/air_request_card.xml");
        final int at = card.indexOf("android:id=\"@+id/air_request_join_password\"");
        assertTrue(at > 0);
        final String link = card.substring(at, card.indexOf("/>", at));
        assertTrue(link.contains("style=\"@style/Widget.KQ.Air.Button.Link\""));
        assertTrue(link.contains("android:textColor=\"?attr/kqAccent\""));
        assertTrue(link.contains("android:minHeight=\"@dimen/kq_size_target_android\""));
        assertTrue(link.contains("android:layout_gravity=\"center_horizontal\""));
    }
}
