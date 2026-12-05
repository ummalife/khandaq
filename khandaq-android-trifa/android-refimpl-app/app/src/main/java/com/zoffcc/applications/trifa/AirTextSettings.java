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

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the text settings of Settings > Appearance on
 * Android, as AirTypeSettings on iOS: the message size (the five presets and an exact size on a slider of 5 % steps),
 * Heavier, the line spacing and Default. A choice goes into the open profile (ProfileAppearance) and message text takes
 * it at its next bind; the controls show what the profile holds. The static picks are what the controls do, so the
 * unit tests, which run without the app's resources, take the same path.
 */
final class AirTextSettings
{
    /** The presets as every language writes them, as on iOS and the desktop; TalkBack says them in full. */
    static final String[] PRESET_LABELS = {"XS", "S", "M", "L", "XL"};
    private static final KqTypeScale.Spacing[] SPACINGS = {KqTypeScale.Spacing.COMPACT, KqTypeScale.Spacing.NORMAL,
                                                           KqTypeScale.Spacing.RELAXED};

    private final Context context;
    /** Default changed the faces too: the section is drawn again. */
    private final Runnable restored;
    private View sizeSegment;
    private TextView exactValue;
    private SeekBar exactSlider;
    private AirSettingRow defaultRow;
    private boolean dragging = false;

    AirTextSettings(@NonNull final Context context, @NonNull final Runnable restored)
    {
        this.context = context;
        this.restored = restored;
    }

    /** The plate of the message size: the presets, the exact size and Heavier. */
    View messagePlate()
    {
        final String name = context.getString(R.string.air_settings_message_size);
        final CharSequence[] spoken = {context.getString(R.string.air_size_xs_spoken),
                                       context.getString(R.string.air_size_s_spoken),
                                       context.getString(R.string.air_size_m_spoken),
                                       context.getString(R.string.air_size_l_spoken),
                                       context.getString(R.string.air_size_xl_spoken)};
        sizeSegment = AirScreenKit.segment(context, name, PRESET_LABELS, spoken, presetIndex(), index -> {
            pickPreset(index);
            showSize();
        });
        final AirSettingRow heavierRow = new AirSettingRow(context, context.getString(R.string.air_settings_heavier),
                                                           false)
                .detail(context.getString(R.string.air_settings_heavier_detail));
        heavierRow.withSwitch(ProfileAppearance.heavier(), (button, checked) -> {
            pickHeavier(checked);
            showDefault();
        });
        return AirScreenKit.plateOf(context, SettingsTabFragment.titledRow(context, name, sizeSegment), exactRow(),
                                    heavierRow);
    }

    /** The plate of the line spacing, with Default under it. */
    View spacingPlate()
    {
        final String name = context.getString(R.string.air_settings_line_spacing);
        final CharSequence[] labels = {context.getString(R.string.air_line_compact),
                                       context.getString(R.string.air_line_normal),
                                       context.getString(R.string.air_line_relaxed)};
        final View spacing = SettingsTabFragment.titledRow(
                context, name, AirScreenKit.segment(context, name, labels, spacingIndex(), index -> {
                    pickSpacing(index);
                    showDefault();
                }));
        defaultRow = new AirSettingRow(context, context.getString(R.string.air_settings_text_default), false);
        defaultRow.setOnClickListener(v -> {
            pickDefault();
            restored.run();
        });
        showDefault();
        return AirScreenKit.plateOf(context, spacing, defaultRow);
    }

    /**
     * The exact size: its title and value over the fine slider of tokens.json type-scale.message, 80 to 200 % in
     * steps of 5 %. TalkBack hears the slider as "Exact size" and its value as the percentage. A drag is chosen when
     * it ends; a step by the keyboard or TalkBack at once.
     */
    private View exactRow()
    {
        final Resources res = context.getResources();
        final String name = context.getString(R.string.air_settings_message_size_exact);
        final LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        final TextView title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        title.setText(name);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        exactValue = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        exactValue.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        line.addView(exactValue, valueParams);

        exactSlider = new SeekBar(context);
        exactSlider.setMax(sliderSteps());
        exactSlider.setProgressTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_switch_on)));
        exactSlider.setProgressBackgroundTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_line_strong)));
        exactSlider.setThumbTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink)));
        exactSlider.setContentDescription(name);
        exactSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener()
        {
            @Override
            public void onProgressChanged(final SeekBar seekBar, final int progress, final boolean fromUser)
            {
                if (!fromUser)
                {
                    return;
                }
                if (dragging)
                {
                    showExact(sliderFactor(progress));
                }
                else
                {
                    pickExact(progress);
                    showSize();
                }
            }

            @Override
            public void onStartTrackingTouch(final SeekBar seekBar)
            {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(final SeekBar seekBar)
            {
                dragging = false;
                pickExact(seekBar.getProgress());
                showSize();
            }
        });

        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        row.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                               res.getDimensionPixelSize(R.dimen.kq_space_4));
        row.addView(line, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, res.getDimensionPixelSize(R.dimen.kq_size_target_android));
        row.addView(exactSlider, sliderParams);
        showSize();
        return row;
    }

    /** The controls of the size as the profile holds it: the preset (or none), the slider, the value, Default. */
    private void showSize()
    {
        final float size = ProfileAppearance.messageSize();
        AirScreenKit.showSegment(sizeSegment, presetIndex());
        if (exactSlider != null)
        {
            exactSlider.setProgress(sliderProgress(size));
        }
        showExact(size);
        showDefault();
    }

    private void showExact(final float factor)
    {
        if (exactValue == null || exactSlider == null)
        {
            return;
        }
        final String text = percent(context, factor);
        exactValue.setText(text);
        ViewCompat.setStateDescription(exactSlider, text);
    }

    private void showDefault()
    {
        if (defaultRow != null)
        {
            SettingsActivity.GeneralPreferenceFragment.showEnabled(defaultRow, !ProfileAppearance.textIsDefault());
        }
    }

    /** The segment of the open profile's message size: 0 (XS) to 4 (XL), -1 for a size of the slider only. */
    static int presetIndex()
    {
        return KqTypeScale.presetIndex(ProfileAppearance.messageSize());
    }

    static void pickPreset(final int index)
    {
        ProfileAppearance.chooseMessageSize(KqTypeScale.preset(index));
    }

    /** How many steps the slider has: 80 to 200 % in 5 % steps is 24. */
    static int sliderSteps()
    {
        return Math.round((KqTypeScale.MESSAGE_MAX - KqTypeScale.MESSAGE_MIN) / KqTypeScale.MESSAGE_STEP);
    }

    /** The size of a position of the slider. */
    static float sliderFactor(final int progress)
    {
        return KqTypeScale.size(KqTypeScale.MESSAGE_MIN + progress * KqTypeScale.MESSAGE_STEP,
                                KqTypeScale.Kind.MESSAGE);
    }

    /**
     * The position of the slider nearest to a size; XS (87.5 %) stands between two of its steps and takes the larger,
     * S (93.75 %) the nearer.
     */
    static int sliderProgress(final float factor)
    {
        final double steps = (KqTypeScale.decimal(factor) - KqTypeScale.decimal(KqTypeScale.MESSAGE_MIN))
                             / KqTypeScale.decimal(KqTypeScale.MESSAGE_STEP);
        final int progress = (int) Math.floor(steps + 0.5 + 1e-9);
        return Math.max(0, Math.min(sliderSteps(), progress));
    }

    static void pickExact(final int progress)
    {
        ProfileAppearance.chooseMessageSize(sliderFactor(progress));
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

    static void pickDefault()
    {
        ProfileAppearance.chooseDefaultText();
    }

    /**
     * A size as a percentage as the app's language writes it, whatever the phone's region: "125%" in English,
     * "125 %" in Russian, Arabic-Indic digits in Arabic; 87.5 % keeps its half.
     */
    static String percent(final Context context, final float factor)
    {
        final NumberFormat format = NumberFormat.getPercentInstance(AirUi.locale(context));
        format.setMaximumFractionDigits(2);
        return format.format(KqTypeScale.decimal(factor));
    }
}
