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
        // The field's name as the kit's section heading (a heading for TalkBack) and the label of the field; Paste or
        // Clear at its end, in the action colour.
        assertTrue(form.contains("idLabel = AirScreenKit.heading(this, getString(R.string.air_nc_id_label));"));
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
        assertTrue(form.contains("messageLabel = AirScreenKit.heading(this, "
                                 + "getString(R.string.air_nc_message_label));"));
        assertTrue(form.contains("messageLabel.setLabelFor(messageField.getId());"));
    }

    @Test
    public void send_is_the_filled_action_and_our_code_is_in_the_bar() throws IOException
    {
        final String source = read(ACTIVITY);
        // Send request: the kit's filled action with its glyph (sunken, its words in the quiet ink, while it is off);
        // the same send, the same reason under it.
        final String bar = method(source, "private void buildSendBar()");
        assertTrue(bar.contains("send = AirScreenKit.accentButton(this, getString(R.string.air_nc_send), "
                                + "R.drawable.kq_ic_user_round_plus);"));
        assertTrue(bar.contains("send.setOnClickListener(v -> sendRequest());"));
        assertTrue(bar.contains("info.setHintText(why.getText());"));
        // My QR code at the end of the bar (the kit's newContact): our code full screen as My profile shows it, only
        // once our ID is there; Your ID and Copy ID stay in the column; the row it replaces is gone.
        final String form = method(source, "private void buildForm()");
        assertTrue(form.contains("getString(R.string.air_nc_own_title), getString(R.string.air_nc_own_note),"));
        final int icon = form.indexOf("myQr = barIcon(R.drawable.kq_ic_qr_code, R.string.air_you_qr_title, "
                                      + "this::showOwnQr);");
        assertTrue(icon > 0);
        assertTrue(form.indexOf("if (ProfileContentFragment.myIdNow() != null)") < icon);
        assertFalse(form.contains("R.string.profile_show_qr"));
        // The sent state's bar has no QR action, as the kit's requestSent.
        assertTrue(method(source, "private void showSent(final String key, @Nullable final String id,")
                           .contains("myQr.setVisibility(View.GONE);"));
        final String show = method(source, "private void showOwnQr()");
        assertTrue(show.contains("AirQrFullScreen.showOwn(this, OwnLink.of(id, own), own, id);"));
    }

    @Test
    public void the_sent_state_is_the_kit_s_request_sent_and_keeps_its_words_and_turn() throws IOException
    {
        final String source = read(ACTIVITY);
        final String sent = method(source, "private void showSent(final String key, @Nullable final String id,");
        // The amber clock while the request waits, described as the path was; the page's title and words.
        assertTrue(sent.contains("AirScreenKit.heroDisc(this, R.drawable.kq_ic_clock_3, R.color.kq_transit_soft,"));
        assertTrue(sent.contains("R.color.kq_transit, R.dimen.air_nc_sent_glyph)"));
        assertTrue(sent.contains("getString(R.string.air_nc_path_label_format, NameRules.isolate(them))"));
        assertTrue(sent.contains("sentTitle = AirScreenKit.pageTitle(this, getString(R.string.air_nc_sent_title));"));
        assertTrue(sent.contains("sentText = AirScreenKit.pageBody(this, getString(R.string.air_nc_sent_text));"));
        // The card of the ID it went to, when the state has it (a state saved before it came has the key only).
        assertTrue(sent.contains("if (id != null)"));
        assertTrue(sent.contains("AirScreenKit.idCard(this, getString(R.string.air_nc_id_label), id)"));
        assertTrue(source.contains("showSent(address.substring(0, AirNewContactModel.KEY_LENGTH), address, true);"));
        assertTrue(source.contains("showSent(sent, savedInstanceState.getString(STATE_SENT_ID), false);"));
        assertTrue(source.contains("outState.putString(STATE_SENT_ID, sentId);"));
        // Done at the foot, closing the screen as before; the title said to TalkBack as before, as the title of the
        // page's pane since accessibility A (docs/SPOKEN.md, SpokenWiringTest).
        assertTrue(sent.contains("done.setOnClickListener(v -> finish());"));
        assertTrue(sent.contains("bottom.addView(done, AirScreenKit.matchWidth());"));
        assertTrue(sent.contains("ViewCompat.setAccessibilityPaneTitle(column, "
                                 + "getString(R.string.air_nc_sent_title));"));
        // Once they accept: their tile with the dot of someone online, the same words and announcement; no path.
        final String watch = method(source, "private void watchFriend()");
        assertTrue(watch.contains("showAcceptedTile(name);"));
        assertTrue(watch.contains("getString(R.string.air_nc_path_live_format, NameRules.isolate(name))"));
        assertTrue(watch.contains("sentTitle.setText(R.string.air_nc_accepted_title);"));
        assertTrue(watch.contains("ViewCompat.setAccessibilityPaneTitle(column, "
                                  + "getString(R.string.air_nc_accepted_title));"));
        final String tile = method(source, "private void showAcceptedTile(final String name)");
        assertTrue(tile.contains("tile.bind(AirTileView.Kind.PERSON, name, AirModel.Tone.index(sentKey));"));
        assertTrue(tile.contains("tile.setPresence(true, AirUi.color(this, R.color.kq_bg), false);"));
        assertFalse(source.contains("AirPathView"));
    }
}
