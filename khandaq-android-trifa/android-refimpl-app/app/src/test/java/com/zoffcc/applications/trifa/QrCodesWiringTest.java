package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity CNT-03): the camera and a picture file hand over every code of the picture, in order, and the four
 * ways in read them as docs/LINKS.md section 7 says (QrCodes, QrCodesTest): New contact and Join a group as if pasted,
 * the command line and Import appearance through the router; a refused link of ours says why (section 4.1), anything
 * else the line each says. A picture file is measured before it is decoded. Pinned on the source, where unit tests have
 * no camera, no ML Kit and no screens.
 */
public class QrCodesWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String method(final String file, final String signature)
    {
        return ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + file), signature));
    }

    @Test
    public void the_camera_and_a_picture_file_hand_over_every_code_in_order()
    {
        ChatPinsTest.assertInOrder(method("QrScanActivity.java", "private void analyzeFrame("),
                                   "finalArrayList<String>texts=QrImageDecoder.textsOf(barcodes);", "scanned=true;",
                                   "result.putStringArrayListExtra(EXTRA_RESULTS,texts);",
                                   "setResult(RESULT_OK,result);");
        assertFalse(method("QrScanActivity.java", "private void analyzeFrame(").contains("barcodes.get(0)"));
        assertTrue(method("QrScanActivity.java", "static List<String> codesOf(")
                           .contains("data.getStringArrayListExtra(EXTRA_RESULTS)"));
        ChatPinsTest.assertInOrder(method("QrImageDecoder.java", "static ArrayList<String> textsOf("),
                                   "for(finalBarcodebarcode:barcodes){", "finalStringtext=barcode.getRawValue();",
                                   "texts.add(text==null?\"\":text);");
        ChatPinsTest.assertInOrder(method("QrImageDecoder.java", "public static void decodeFromUri("),
                                   "READER.execute(()->{", "finalBitmappicture=pictureOf(app,uri);",
                                   "if(picture==null){callback.onFailure();return;}",
                                   "scanner.process(InputImage.fromBitmap(picture,0))",
                                   ".addOnSuccessListener(barcodes->callback.onSuccess(textsOf(barcodes)))");
        assertFalse(ChatPinsTest.read(JAVA + "QrImageDecoder.java").contains("InputImage.fromFilePath"));
    }

    @Test
    public void a_picture_file_is_measured_before_it_is_decoded_and_read_within_its_side()
    {
        ChatPinsTest.assertInOrder(method("QrImageDecoder.java", "private static Bitmap pictureOf("),
                                   "bounds.inJustDecodeBounds=true;", "BitmapFactory.decodeStream(in,null,bounds);",
                                   "if(bounds.outWidth<=0||bounds.outHeight<=0"
                                   + "||QrCodes.tooManyPixels(bounds.outWidth,bounds.outHeight)){returnnull;}",
                                   "options.inSampleSize=QrCodes.sampleSize(bounds.outWidth,bounds.outHeight);",
                                   "decoded=BitmapFactory.decodeStream(in,null,options);",
                                   "finalint[]within=QrCodes.withinMaxSide(decoded.getWidth(),decoded.getHeight());",
                                   "Bitmap.createScaledBitmap(decoded,within[0],within[1],true);");
    }

    @Test
    public void new_contact_takes_a_person_s_id_or_the_bare_hex_and_says_why_otherwise()
    {
        final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirNewContactActivity.java"));
        assertTrue("the camera's codes", screen.contains("applyQr(QrScanActivity.codesOf(result.getData()));"));
        assertTrue("a picture's codes",
                   screen.contains("publicvoidonSuccess(finalList<String>texts){runOnUiThread(()->applyQr(texts));}"));
        assertTrue("a picture that does not read",
                   screen.contains("publicvoidonFailure(){runOnUiThread(()->applyQr(Collections.emptyList()));}"));
        final String apply = method("AirNewContactActivity.java", "private void applyQr(");
        ChatPinsTest.assertInOrder(apply, "finalQrCodes.Outcomeoutcome=QrCodes.read(texts);",
                                   "finalStringhex=outcome.kind==QrCodes.Kind.LINK&&outcome.link.isGroup()?null"
                                   + ":outcome.hex();",
                                   "if(hex!=null){setId(hex,true);return;}",
                                   "sayAtScan(outcome.kind==QrCodes.Kind.REFUSED?LinkCardActivity.errorText("
                                   + "outcome.message):R.string.air_nc_wrong_qr,false);");
        assertFalse(apply.contains("AirNewContactModel.clean("));
    }

    @Test
    public void join_a_group_takes_a_key_or_an_id_and_says_why_otherwise()
    {
        final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirJoinGroupActivity.java"));
        assertTrue("the camera's codes", screen.contains("applyQr(QrScanActivity.codesOf(result.getData()));"));
        assertTrue("a picture's codes",
                   screen.contains("publicvoidonSuccess(finalList<String>texts){runOnUiThread(()->applyQr(texts));}"));
        assertTrue("a picture that does not read",
                   screen.contains("publicvoidonFailure(){runOnUiThread(()->applyQr(Collections.emptyList()));}"));
        ChatPinsTest.assertInOrder(method("AirJoinGroupActivity.java", "private void applyQr("),
                                   "finalQrCodes.Outcomeoutcome=QrCodes.read(texts);", "finalStringhex=outcome.hex();",
                                   "if(hex!=null){setKey(hex);return;}",
                                   "sayAtScan(outcome.kind==QrCodes.Kind.REFUSED?LinkCardActivity.errorText("
                                   + "outcome.message):R.string.air_join_key_not_key,false);");
    }

    @Test
    public void the_command_line_routes_a_link_of_ours_puts_the_bare_hex_on_the_line_and_says_the_rest()
    {
        final String scanned = method("AirFragment.java", "private void scanned(");
        ChatPinsTest.assertInOrder(scanned,
                                   "finalQrCodes.Outcomeoutcome=QrCodes.read(QrScanActivity.codesOf("
                                   + "result.getData()));",
                                   "if(outcome.text!=null){LinkRouter.open(activity,outcome.text);}",
                                   "elseif(outcome.value!=null){command.setText(outcome.value);"
                                   + "command.setSelection(command.length());}",
                                   "else{showCommandRefusal(R.string.link_error_not_khandaq);}");
        assertFalse(scanned.contains("pastedCommand("));
    }

    @Test
    public void import_appearance_routes_a_link_of_ours_and_keeps_nothing_else()
    {
        // The launcher's own body: ChatPinsTest.bare would take the "*/*" of the file picker for a comment.
        ChatPinsTest.assertInOrder(method("SettingsTabFragment.java",
                                          "appearanceScanLauncher = registerForActivityResult("),
                                   "finalQrCodes.Outcomeoutcome=QrCodes.read(QrScanActivity.codesOf("
                                   + "result.getData()));",
                                   "if(outcome.text!=null){LinkRouter.open(a,outcome.text);}",
                                   "else{AirSheet.sayUnderOrTell(importAppearanceRow,a,"
                                   + "getString(R.string.air_appearance_import),"
                                   + "getString(R.string.link_error_not_khandaq),false);}");
        for (final String file : new String[]{"AirNewContactActivity.java", "AirJoinGroupActivity.java",
                                              "AirFragment.java", "SettingsTabFragment.java"})
        {
            assertFalse(file, ChatPinsTest.read(JAVA + file).contains("QrScanActivity.EXTRA_RESULT)"));
        }
    }
}
