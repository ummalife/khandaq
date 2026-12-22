package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.text.NumberFormat;
import java.util.function.Consumer;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the text settings of Settings > Appearance on
 * Android, as AirTypeSettings on iOS: the message size and the interface size (each the five presets and an exact
 * size on a slider of 5 % steps), Heavier, the line spacing and Default. A choice goes into the open profile
 * (ProfileAppearance); message text takes it at its next bind, the interface when the activity is made again in it
 * (KqInterfaceSize). The controls show what the profile holds. The static picks are what the controls do, so the unit
 * tests, which run without the app's resources, take the same path.
 * <p>
 * KHANDAQ (accessibility A-21, A-22, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"): each
 * control carries its key (AirFocusKeep), and a choice that draws the section again or makes the activity again names
 * the control it came from, which gets the focus back. A step of the interface size's slider that no finger made waits
 * for a pause before it is chosen (AirFocusKeep.Steps).
 */
final class AirTextSettings
{
    /** The presets as every language writes them, as on iOS and the desktop; TalkBack says them in full. */
    static final String[] PRESET_LABELS = {"XS", "S", "M", "L", "XL"};
    private static final KqTypeScale.Spacing[] SPACINGS = {KqTypeScale.Spacing.COMPACT, KqTypeScale.Spacing.NORMAL,
                                                           KqTypeScale.Spacing.RELAXED};
    private static final KqTypeScale.Kind[] KINDS = {KqTypeScale.Kind.MESSAGE, KqTypeScale.Kind.INTERFACE};

    /** The keys of the controls (AirFocusKeep): Heavier, the line spacing's answers and Default. */
    static final String KEY_HEAVIER = "text:heavier";
    static final String KEY_SPACING = "text:spacing";
    static final String KEY_DEFAULT = "text:default";

    private final Context context;
    /** Default changed the faces too: the section is drawn again, the focus on the control with the key given. */
    private final Consumer<String> restored;
    /** The interface size changed: the activity is made again in it, the focus on the control with the key given. */
    private final Consumer<String> resized;
    /** The controls of each size, by KINDS: the presets, the value, the slider and its steps. */
    private final View[] segments = new View[KINDS.length];
    private final TextView[] values = new TextView[KINDS.length];
    private final SeekBar[] sliders = new SeekBar[KINDS.length];
    private final AirFocusKeep.Steps[] steps = new AirFocusKeep.Steps[KINDS.length];
    private AirSettingRow defaultRow;

    AirTextSettings(@NonNull final Context context, @NonNull final Consumer<String> restored,
                    @NonNull final Consumer<String> resized)
    {
        this.context = context;
        this.restored = restored;
        this.resized = resized;
    }

    /**
     * The preview over the message size: a short conversation drawn by the entries of a conversation, in the text
     * settings in force (AirTextPreview).
     */
    View preview()
    {
        return new AirTextPreview(context);
    }

    /**
     * KHANDAQ (redesign v2, C11): the presets of the message size, under its heading with no card, as the kit draws
     * them above the preview.
     */
    View messagePresets()
    {
        return presetSegment(KqTypeScale.Kind.MESSAGE);
    }

    /** The presets of the interface size, under its heading with no card. */
    View interfacePresets()
    {
        return presetSegment(KqTypeScale.Kind.INTERFACE);
    }

    /** The plate of the message size under the preview: the exact size and Heavier. */
    View messagePlate()
    {
        final AirSettingRow heavierRow = new AirSettingRow(context, context.getString(R.string.air_settings_heavier),
                                                           false)
                .detail(context.getString(R.string.air_settings_heavier_detail));
        heavierRow.withSwitch(ProfileAppearance.heavier(), (button, checked) -> {
            pickHeavier(checked);
            showDefault();
        });
        AirFocusKeep.mark(heavierRow, KEY_HEAVIER);
        return AirScreenKit.plateOf(context, exactRow(KqTypeScale.Kind.MESSAGE), heavierRow);
    }

    /** The plate of the interface size: the exact size, 85 to 150 %. */
    View interfacePlate()
    {
        return AirScreenKit.plateOf(context, exactRow(KqTypeScale.Kind.INTERFACE));
    }

    /** The line spacing, under its heading with no card. */
    View spacingSegment()
    {
        final String name = context.getString(R.string.air_settings_line_spacing);
        final CharSequence[] labels = {context.getString(R.string.air_line_compact),
                                       context.getString(R.string.air_line_normal),
                                       context.getString(R.string.air_line_relaxed)};
        // The section's heading names it; the segment says its name to TalkBack.
        return AirScreenKit.segment(context, name, labels, spacingIndex(), index -> {
            pickSpacing(index);
            showDefault();
        }, KEY_SPACING);
    }

    /** The plate of Default, under the line spacing. */
    View spacingPlate()
    {
        defaultRow = new AirSettingRow(context, context.getString(R.string.air_settings_text_default), false);
        AirFocusKeep.mark(defaultRow, KEY_DEFAULT);
        defaultRow.setOnClickListener(v -> {
            if (Callstate.state != 0 && ProfileAppearance.interfaceSize() != 1f)
            {
                return; // the interface is not made again during a call, as a theme is not
            }
            dropWaiting();
            (pickDefault() ? resized : restored).accept(KEY_DEFAULT);
        });
        showDefault();
        return AirScreenKit.plateOf(context, defaultRow);
    }

    /** The five presets of a size, said in full by TalkBack. */
    private View presetSegment(final KqTypeScale.Kind kind)
    {
        final String name = context.getString(kind == KqTypeScale.Kind.MESSAGE ? R.string.air_settings_message_size
                                                                               : R.string.air_settings_interface_size);
        final CharSequence[] spoken = {context.getString(R.string.air_size_xs_spoken),
                                       context.getString(R.string.air_size_s_spoken),
                                       context.getString(R.string.air_size_m_spoken),
                                       context.getString(R.string.air_size_l_spoken),
                                       context.getString(R.string.air_size_xl_spoken)};
        final int at = kind.ordinal();
        segments[at] = AirScreenKit.segment(context, name, PRESET_LABELS, spoken, presetIndex(kind), index -> {
            // A step of the same size's slider that waits goes: the preset is the choice now.
            if (steps[at] != null)
            {
                steps[at].drop();
            }
            chosen(kind, KqTypeScale.preset(index), AirFocusKeep.key(sizeKey(kind), index));
        }, sizeKey(kind));
        // The section's heading names the size; each option says "<size>: <preset>" to TalkBack.
        return segments[at];
    }

    /**
     * The exact size: its title and value over the fine slider of its range in steps of 5 %. TalkBack hears the
     * slider by the title and its value as the percentage. A drag is chosen when it ends; a step by the keyboard or
     * TalkBack at once, and of the interface size, which makes the activity again, after a pause (AirFocusKeep.Steps).
     */
    private View exactRow(final KqTypeScale.Kind kind)
    {
        final Resources res = context.getResources();
        final int at = kind.ordinal();
        final String name = context.getString(kind == KqTypeScale.Kind.MESSAGE
                                              ? R.string.air_settings_message_size_exact
                                              : R.string.air_settings_interface_size_exact);
        final LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        final TextView title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        // KHANDAQ (parity X-2; docs/PARITY-settings.md, Appearance): the row says Exact size under both headings, the
        // heading says which size it is; TalkBack hears the slider by its whole name (name).
        title.setText(R.string.air_settings_message_size_exact);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        values[at] = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        values[at].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        line.addView(values[at], valueParams);

        final SeekBar slider = new SeekBar(context);
        sliders[at] = slider;
        slider.setMax(sliderSteps(kind));
        slider.setProgressTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_switch_on)));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_line_strong)));
        slider.setThumbTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink)));
        slider.setContentDescription(name);
        AirFocusKeep.mark(slider, exactKey(kind));
        steps[at] = new AirFocusKeep.Steps(slider, kind == KqTypeScale.Kind.INTERFACE,
                                           progress -> showExact(kind, sliderFactor(kind, progress)),
                                           progress -> chosen(kind, sliderFactor(kind, progress), exactKey(kind)));
        slider.setOnSeekBarChangeListener(steps[at]);

        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        row.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                               res.getDimensionPixelSize(R.dimen.kq_space_4));
        row.addView(line, AirScreenKit.matchWidth());
        row.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, res.getDimensionPixelSize(R.dimen.kq_size_target_android)));
        showSize(kind);
        return row;
    }

    /**
     * A size chosen by a preset or the slider. The interface size makes the activity again in it, never during a call
     * (as a theme), the focus back on the control with {@code focusKey}; then the controls go back to what the profile
     * holds. True when the activity is made again.
     */
    private boolean chosen(final KqTypeScale.Kind kind, final float factor, final String focusKey)
    {
        if (kind == KqTypeScale.Kind.INTERFACE)
        {
            if (Callstate.state == 0 && pickSize(kind, factor))
            {
                resized.accept(focusKey);
                return true;
            }
        }
        else
        {
            pickSize(kind, factor);
        }
        showSize(kind);
        return false;
    }

    /**
     * KHANDAQ (accessibility A-21): a step of the interface size that waits for its pause is chosen now, as the section
     * is left or the screen pauses, so the size shown is the size kept; true when that makes the activity again.
     */
    boolean chooseWaiting()
    {
        final AirFocusKeep.Steps interfaceSteps = steps[KqTypeScale.Kind.INTERFACE.ordinal()];
        return interfaceSteps != null && interfaceSteps.chooseWaiting();
    }

    /** A step of the interface size that waits goes: Default, or Restore default appearance, chose the sizes. */
    void dropWaiting()
    {
        final AirFocusKeep.Steps interfaceSteps = steps[KqTypeScale.Kind.INTERFACE.ordinal()];
        if (interfaceSteps != null)
        {
            interfaceSteps.drop();
        }
    }

    /** The key of the presets of a size (AirFocusKeep), each preset's {@code key}:index. */
    static String sizeKey(final KqTypeScale.Kind kind)
    {
        return kind == KqTypeScale.Kind.MESSAGE ? "size:message" : "size:interface";
    }

    /** The key of the slider of a size. */
    static String exactKey(final KqTypeScale.Kind kind)
    {
        return sizeKey(kind) + ":exact";
    }

    /** The controls of a size as the profile holds it: the preset (or none), the slider, the value, Default. */
    private void showSize(final KqTypeScale.Kind kind)
    {
        final int at = kind.ordinal();
        final float size = sizeOf(kind);
        AirScreenKit.showSegment(segments[at], presetIndex(kind));
        if (sliders[at] != null)
        {
            sliders[at].setProgress(sliderProgress(kind, size));
        }
        showExact(kind, size);
        showDefault();
    }

    private void showExact(final KqTypeScale.Kind kind, final float factor)
    {
        final int at = kind.ordinal();
        if (values[at] == null || sliders[at] == null)
        {
            return;
        }
        final String text = percent(context, factor);
        values[at].setText(text);
        ViewCompat.setStateDescription(sliders[at], text);
    }

    private void showDefault()
    {
        if (defaultRow != null)
        {
            SettingsActivity.GeneralPreferenceFragment.showEnabled(defaultRow, !ProfileAppearance.textIsDefault());
        }
    }

    /** The open profile's size of a kind. */
    static float sizeOf(final KqTypeScale.Kind kind)
    {
        return kind == KqTypeScale.Kind.MESSAGE ? ProfileAppearance.messageSize() : ProfileAppearance.interfaceSize();
    }

    /** A size chosen into the open profile; true when it changed. */
    static boolean pickSize(final KqTypeScale.Kind kind, final float factor)
    {
        if (kind == KqTypeScale.Kind.INTERFACE)
        {
            return ProfileAppearance.chooseInterfaceSize(factor);
        }
        final float before = ProfileAppearance.messageSize();
        ProfileAppearance.chooseMessageSize(factor);
        return ProfileAppearance.messageSize() != before;
    }

    /** The segment of a size of the open profile: 0 (XS) to 4 (XL), -1 for a size of the slider only. */
    static int presetIndex(final KqTypeScale.Kind kind)
    {
        return KqTypeScale.presetIndex(sizeOf(kind));
    }

    static int presetIndex()
    {
        return presetIndex(KqTypeScale.Kind.MESSAGE);
    }

    static void pickPreset(final int index)
    {
        pickSize(KqTypeScale.Kind.MESSAGE, KqTypeScale.preset(index));
    }

    private static float low(final KqTypeScale.Kind kind)
    {
        return kind == KqTypeScale.Kind.MESSAGE ? KqTypeScale.MESSAGE_MIN : KqTypeScale.INTERFACE_MIN;
    }

    private static float step(final KqTypeScale.Kind kind)
    {
        return kind == KqTypeScale.Kind.MESSAGE ? KqTypeScale.MESSAGE_STEP : KqTypeScale.INTERFACE_STEP;
    }

    /** How many steps a slider has: 80 to 200 % in 5 % steps is 24, 85 to 150 % is 13. */
    static int sliderSteps(final KqTypeScale.Kind kind)
    {
        final float high = kind == KqTypeScale.Kind.MESSAGE ? KqTypeScale.MESSAGE_MAX : KqTypeScale.INTERFACE_MAX;
        return (int) Math.round((KqTypeScale.decimal(high) - KqTypeScale.decimal(low(kind)))
                                / KqTypeScale.decimal(step(kind)));
    }

    static int sliderSteps()
    {
        return sliderSteps(KqTypeScale.Kind.MESSAGE);
    }

    /** The size of a position of a slider. */
    static float sliderFactor(final KqTypeScale.Kind kind, final int progress)
    {
        return KqTypeScale.size((float) (KqTypeScale.decimal(low(kind)) + progress * KqTypeScale.decimal(step(kind))),
                                kind);
    }

    /**
     * The position of a slider nearest to a size; XS (87.5 %) stands between two of its steps and takes the larger,
     * S (93.75 %) the nearer.
     */
    static int sliderProgress(final KqTypeScale.Kind kind, final float factor)
    {
        final double steps = (KqTypeScale.decimal(factor) - KqTypeScale.decimal(low(kind)))
                             / KqTypeScale.decimal(step(kind));
        final int progress = (int) Math.floor(steps + 0.5 + 1e-9);
        return Math.max(0, Math.min(sliderSteps(kind), progress));
    }

    static int sliderProgress(final float factor)
    {
        return sliderProgress(KqTypeScale.Kind.MESSAGE, factor);
    }

    static void pickExact(final int progress)
    {
        pickSize(KqTypeScale.Kind.MESSAGE, sliderFactor(KqTypeScale.Kind.MESSAGE, progress));
    }

    static void pickHeavier(final boolean heavier)
    {
        ProfileAppearance.chooseHeavier(heavier);
    }

    /** The segment of the open profile's line spacing: 0 Compact, 1 Normal, 2 Relaxed. */
    static int spacingIndex()
    {
        final KqTypeScale.Spacing spacing = ProfileAppearance.spacing();
        for (int i = 0; i < SPACINGS.length; i++)
        {
            if (SPACINGS[i] == spacing)
            {
                return i;
            }
        }
        return 1;
    }

    static void pickSpacing(final int index)
    {
        ProfileAppearance.chooseSpacing(SPACINGS[Math.max(0, Math.min(index, SPACINGS.length - 1))]);
    }

    /** Default of the text settings; true when the interface size changed with it. */
    static boolean pickDefault()
    {
        return ProfileAppearance.chooseDefaultText();
    }

    /**
     * A size as a percentage as the app's language writes it, whatever the phone's region: "125%" in English,
     * "125 %" in Russian, Arabic-Indic digits in Arabic; 87.5 % keeps its half.
     */
    static String percent(final Context context, final float factor)
    {
        final NumberFormat format = AppDigits.percentFormat(AirUi.locale(context));
        format.setMaximumFractionDigits(2);
        return format.format(KqTypeScale.decimal(factor));
    }
}
