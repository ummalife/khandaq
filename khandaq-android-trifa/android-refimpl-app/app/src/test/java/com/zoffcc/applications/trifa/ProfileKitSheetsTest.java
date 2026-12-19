package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, registry C10, 19.12.2026): what My profile asks with no mockup of its own takes the kit's
 * nearest parts. The status is chosen on the kit's sheet of choice rows (as the timer of auto-delete), the photo's
 * menu is the kit's sheet of rows (as Create), and the fix of a name is the kit's page (AirScreenActivity) with the
 * page's field and Save as the accent button; what each does is unchanged.
 */
public class ProfileKitSheetsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String profile()
    {
        return ChatPinsTest.read(JAVA + "ProfileContentFragment.java");
    }

    @Test
    public void the_status_is_chosen_on_the_kit_s_sheet_of_choice_rows()
    {
        final String status = ChatPinsTest.bare(ChatPinsTest.body(profile(), "public void chooseStatus()"));
        ChatPinsTest.assertInOrder(status, "AirSheet.create(context,getString(R.string.air_you_own_status),null);",
                                   "finalintheld=OwnStatus.chosen();",
                                   "newAirSettingRow(sheet.context,getString(OwnStatus.words(status)),false)"
                                   + ".asChoice();",
                                   "row.setChosen(status==held);",
                                   "OwnStatus.choose(PreferenceManager.getDefaultSharedPreferences(context),status);",
                                   "you.bindOwnStatus(OwnStatus.chosen());",
                                   "sheet.add(ruledPlate(sheet.context,rows),R.dimen.kq_space_12);",
                                   "sheet.cancel(null);", "sheet.show();");
        assertFalse(status.contains("AlertDialog"));
        final String plate = ChatPinsTest.bare(ChatPinsTest.body(profile(), "private static View ruledPlate("));
        assertTrue(plate.contains("line.setColor(AirUi.color(context,R.color.kq_line));"));
        assertTrue(plate.contains("plate.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);"));
    }

    @Test
    public void the_photo_s_menu_is_the_kit_s_sheet_of_rows()
    {
        final String photo = ChatPinsTest.bare(ChatPinsTest.body(profile(), "public void changePhoto("));
        ChatPinsTest.assertInOrder(photo, "if(!hasPhoto){launchAvatarPicker();return;}",
                                   "AirSheet.create(requireContext(),getString(R.string.air_you_photo),null);",
                                   "getString(R.string.air_you_photo_choose),true).icon(R.drawable.kq_ic_image);",
                                   "launchAvatarPicker();",
                                   "getString(R.string.air_you_photo_remove),false).icon(R.drawable.kq_ic_trash)"
                                   + ".danger();",
                                   "removeOwnAvatar();",
                                   "sheet.add(ruledPlate(sheet.context,choose,remove),R.dimen.kq_space_12);",
                                   "sheet.cancel(null);", "sheet.show();");
        assertFalse(photo.contains("AlertDialog"));
    }

    @Test
    public void the_fix_of_a_name_is_the_kit_s_page()
    {
        final String page = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ProfileFieldEditActivity.java"));
        assertTrue(page.contains("publicclassProfileFieldEditActivityextendsAirScreenActivity"));
        ChatPinsTest.assertInOrder(page, "returnisName()?R.string.profile_label_name:R.string.profile_label_status;",
                                   "newAirStepKit.LineField(this,hint,false).pageLook(R.drawable.kq_ic_pencil);",
                                   "AirScreenKit.fieldLabel(this,hint,field);", "column.addView(line,fieldParams);",
                                   "newAirStepKit.MainBar(this,getString(R.string.profile_edit_save),0,()->{",
                                   "result=nameCheck.validName();", "setResult(Activity.RESULT_OK,data);",
                                   "nameCheck=isName?watchName(field,save):null;",
                                   "showError(OwnNameField.errorText(this,old,false));");
        assertFalse("its own drawing is gone", page.contains("setContentView("));
        assertFalse(new File("src/main/res/layout/activity_profile_field_edit.xml").exists()
                    || new File("app/src/main/res/layout/activity_profile_field_edit.xml").exists());
    }
}
