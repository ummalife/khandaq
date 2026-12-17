package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08): New contact as the kit's {@code newContact}: the field's name in the heading face with
 * Paste or Clear at its end, the fields of a page on the surface, the verdict with its glyph, both ways to read a code
 * side by side. What the screen does is unchanged (its verdicts, its words, its send): pinned on the source, as unit
 * tests have no app resources to build the screen with.
 */
public class AirNewContactKitTest
{
    private static final String ACTIVITY = "src/main/java/com/zoffcc/applications/trifa/AirNewContactActivity.java";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    @Test
    public void the_verdict_carries_the_check_or_the_alert()
    {
        assertEquals(R.drawable.kq_ic_circle_check,
                     AirNewContactActivity.verdictGlyph(AirNewContactModel.Verdict.Kind.OK));
        for (final AirNewContactModel.Verdict.Kind bad : new AirNewContactModel.Verdict.Kind[]{
                AirNewContactModel.Verdict.Kind.BAD_CHECK, AirNewContactModel.Verdict.Kind.BAD_KEY,
                AirNewContactModel.Verdict.Kind.OWN, AirNewContactModel.Verdict.Kind.OWN_KEY})
        {
            assertEquals(bad.name(), R.drawable.kq_ic_circle_alert, AirNewContactActivity.verdictGlyph(bad));
        }
        // The others say what the ID is or what to do instead: no glyph.
        for (final AirNewContactModel.Verdict.Kind quiet : new AirNewContactModel.Verdict.Kind[]{
                AirNewContactModel.Verdict.Kind.EMPTY, AirNewContactModel.Verdict.Kind.PARTIAL,
                AirNewContactModel.Verdict.Kind.CONTACT, AirNewContactModel.Verdict.Kind.THEY_ASKED,
                AirNewContactModel.Verdict.Kind.BLOCKED, AirNewContactModel.Verdict.Kind.GROUP_MEMBER,
                AirNewContactModel.Verdict.Kind.KEY_CONTACT, AirNewContactModel.Verdict.Kind.KEY_ONLY})
        {
            assertEquals(quiet.name(), 0, AirNewContactActivity.verdictGlyph(quiet));
        }
    }

    @Test
    public void the_form_takes_the_kit_s_parts_and_keeps_what_it_does() throws IOException
    {
        final String source = read(ACTIVITY);
        final String form = method(source, "private void buildForm()");
        // The field's name in the heading face, a heading for TalkBack and the label of the field; Paste or Clear at
        // its end, in the action colour.
        assertTrue(form.contains("AirScreenKit.text(this, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);"));
        assertTrue(form.contains("ViewCompat.setAccessibilityHeading(idLabel, true);"));
        assertTrue(form.contains("idLabel.setLabelFor(idField.getId());"));
        assertTrue(form.contains("paste = quietButton(getString(R.string.air_nc_paste), R.color.kq_accent);"));
        assertTrue(form.contains("clear = quietButton(getString(R.string.air_nc_clear), R.color.kq_accent);"));
        assertTrue(form.indexOf("idHead.addView(idLabel,") < form.indexOf("idHead.addView(paste);"));
        assertTrue(form.contains("AirScreenKit.addSection(column, null, null, idHead, idField, ruler, verdictText,"));
        // Paste while the field is empty, Clear once it is not: as before.
        final String verdict = method(source, "private void refreshVerdict(final boolean fromUser)");
        assertTrue(verdict.contains("paste.setVisibility(hex.isEmpty() ? View.VISIBLE : View.GONE);"));
        assertTrue(verdict.contains("clear.setVisibility(hex.isEmpty() ? View.GONE : View.VISIBLE);"));
        assertTrue(verdict.contains("showVerdictGlyph(verdictGlyph(verdict.kind), color);"));
        // The fields of a page.
        final String field = method(source, "private EditText field(");
        assertTrue(field.contains("field.setBackgroundResource(R.drawable.air_bg_page_field);"));
        assertFalse(source.contains("air_bg_input"));
        // Scan QR and QR from a photo side by side, each with its glyph; the same actions.
        assertTrue(form.contains("AirScreenKit.softButton(this, getString(R.string.air_nc_scan), "
                                 + "R.drawable.kq_ic_scan,"));
        assertTrue(form.contains("AirScreenKit.softButton(this, getString(R.string.air_nc_scan_photo), "
                                 + "R.drawable.kq_ic_image,"));
        assertTrue(form.contains("scan.setOnClickListener(v -> scanQr());"));
        assertTrue(form.contains("photo.setOnClickListener(v -> photoPicker.launch(\"image/*\"));"));
        assertTrue(form.contains("final View scanRow = AirScreenKit.buttonRow(this, scan, photo);"));
        // The message under its name, a heading and the field's label.
        assertTrue(form.contains("AirScreenKit.fieldLabel(this, getString(R.string.air_nc_message_label),"));
        assertTrue(form.contains("ViewCompat.setAccessibilityHeading(messageLabel, true);"));
    }

    @Test
    public void send_is_the_filled_action_and_our_code_is_one_row_away() throws IOException
    {
        final String source = read(ACTIVITY);
        // Send request: the kit's filled action with its glyph (sunken, its words in the quiet ink, while it is off);
        // the same send, the same reason under it.
        final String bar = method(source, "private void buildSendBar()");
        assertTrue(bar.contains("send = AirScreenKit.accentButton(this, getString(R.string.air_nc_send), "
                                + "R.drawable.kq_ic_user_round_plus);"));
        assertTrue(bar.contains("send.setOnClickListener(v -> sendRequest());"));
        assertTrue(bar.contains("info.setHintText(why.getText());"));
        // Show QR code: our code full screen as My profile shows it, only once our ID is there; Your ID and Copy ID
        // stay above it.
        final String form = method(source, "private void buildForm()");
        final int own = form.indexOf("getString(R.string.air_nc_own_title), getString(R.string.air_nc_own_note),");
        final int row = form.indexOf("new AirSettingRow(this, getString(R.string.profile_show_qr), true)");
        assertTrue(own > 0 && row > own);
        assertTrue(form.indexOf("if (ProfileContentFragment.myIdNow() != null)") < row);
        assertTrue(form.contains(".icon(R.drawable.kq_ic_qr_code);"));
        assertTrue(form.contains("qr.setOnClickListener(v -> showOwnQr());"));
        final String show = method(source, "private void showOwnQr()");
        assertTrue(show.contains("AirQrFullScreen.showOwn(this, OwnLink.of(id, own), own, id);"));
    }
}
