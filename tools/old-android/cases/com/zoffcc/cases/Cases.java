package com.zoffcc.cases;

import android.graphics.ImageDecoder;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;

import library.Library;

/**
 * What scan_apk.py --self-test looks at, for a phone of Android 8 (API 26): it must find each method called bad_ and no
 * other. One called ok_ asks for the version: a scan that does not know Build.VERSION.SDK_INT finds it too. In one
 * called quiet_ there is nothing to find. View.setTransitionAlpha is there from API 29, ACTION_DRAG_START from API 32
 * and OnWindowVisibilityChangeListener from API 34. After a change here build_cases.py makes cases.apk and
 * api-versions.xml again.
 */
public class Cases
{
    static final boolean TEN = Build.VERSION.SDK_INT >= 29;
    static boolean mayChange = Build.VERSION.SDK_INT >= 29;

    static boolean ten()
    {
        return Build.VERSION.SDK_INT >= 29;
    }

    static boolean olderThanTen()
    {
        return Build.VERSION.SDK_INT < 29;
    }

    static boolean notOlder()
    {
        return !olderThanTen();
    }

    static class Phone
    {
        boolean ten()
        {
            return Build.VERSION.SDK_INT >= 29;
        }

        final boolean tenForAll()
        {
            return Build.VERSION.SDK_INT >= 29;
        }
    }

    static class Emulator extends Phone
    {
        @Override
        boolean ten()
        {
            return true;
        }
    }

    // ---- the version asked for ----

    static void ok_asked(final View view)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_sent_away_first(final View view)
    {
        if (Build.VERSION.SDK_INT < 29)
        {
            return;
        }
        for (int i = 0; i < 3; i++)
        {
            view.setTransitionAlpha(i);
        }
    }

    static void ok_asked_the_other_way(final View view, final int times)
    {
        if (times > 0 && 28 < Build.VERSION.SDK_INT)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_up_to_nine_sent_away(final View view)
    {
        if (Build.VERSION.SDK_INT <= 28)
        {
            return;
        }
        view.setTransitionAlpha(1f);
    }

    static void ok_on_one_version(final View view)
    {
        if (Build.VERSION.SDK_INT == 29)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_of_a_method(final View view)
    {
        if (ten())
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_of_a_method_that_says_no(final View view)
    {
        final boolean younger = !olderThanTen();
        if (younger)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_of_one_who_turns_it_round(final View view)
    {
        if (notOlder())
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_of_a_field(final View view)
    {
        if (TEN)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_of_an_object(final View view, final Phone phone)
    {
        if (phone.tenForAll())
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void ok_asked_before_a_switch(final View view, final int kind)
    {
        if (Build.VERSION.SDK_INT < 29)
        {
            return;
        }
        switch (kind)
        {
            case 1:
                view.setTransitionAlpha(1f);
                break;
            case 1000:
                view.setTransitionAlpha(0f);
                break;
            default:
                view.setTransitionAlpha(0.5f);
        }
    }

    // ---- what stands behind one who asked ----

    private static void ok_called_by_those_who_ask(final View view)
    {
        view.setTransitionAlpha(1f);
    }

    static void quiet_asks_for_another(final View view)
    {
        if (Build.VERSION.SDK_INT >= 30)
        {
            ok_called_by_those_who_ask(view);
        }
    }

    static class Shape
    {
        void ok_drawn_for_those_who_ask(final View view)
        {
            view.setTransitionAlpha(0f);
        }
    }

    static class Circle extends Shape
    {
        @Override
        void ok_drawn_for_those_who_ask(final View view)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void quiet_asks_for_a_shape(final View view, final Shape shape)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            shape.ok_drawn_for_those_who_ask(view);
        }
    }

    static Shape quiet_makes_a_shape()
    {
        return new Circle();
    }

    static class StartedWhereAsked
    {
        static final Object DRAG = ok_at_the_start_of_its_class();

        private static Object ok_at_the_start_of_its_class()
        {
            return AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_START;
        }
    }

    static Object quiet_starts_a_class_where_asked()
    {
        return Build.VERSION.SDK_INT >= 32 ? StartedWhereAsked.DRAG : null;
    }

    static Runnable ok_makes_where_asked(final View view)
    {
        return Build.VERSION.SDK_INT >= 29 ? () -> view.setTransitionAlpha(1f) : null;
    }

    static class Watch implements ViewTreeObserver.OnWindowVisibilityChangeListener
    {
        @Override
        public void onWindowVisibilityChanged(final int visibility)
        {
        }
    }

    static void ok_watches_where_asked(final View view)
    {
        if (Build.VERSION.SDK_INT >= 34)
        {
            view.getViewTreeObserver().addOnWindowVisibilityChangeListener(new Watch());
        }
    }

    static void quiet_caught(final View view)
    {
        try
        {
            view.setTransitionAlpha(1f);
        }
        catch (NoSuchMethodError e)
        {
            view.setAlpha(1f);
        }
    }

    static String quiet_from_a_hidden_parent(final StringBuilder text)
    {
        text.setLength(0);
        return text.toString();
    }

    /** The system calls it from API 29 on. */
    static class Screen extends android.app.Activity
    {
        @Override
        public void onTopResumedActivityChanged(final boolean top)
        {
            super.onTopResumedActivityChanged(top);
        }
    }

    // ---- not asked, or not enough ----

    static void bad_not_asked(final View view)
    {
        view.setTransitionAlpha(1f);
    }

    static void bad_asked_for_less(final View view)
    {
        if (Build.VERSION.SDK_INT >= 28)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_on_the_other_side(final View view)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            view.setAlpha(1f);
        }
        else
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_or_something_else(final View view, final boolean wanted)
    {
        if (wanted || Build.VERSION.SDK_INT >= 29)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_after_it(final View view)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            view.setAlpha(1f);
        }
        view.setTransitionAlpha(1f);
    }

    static void bad_but_on_one_version(final View view)
    {
        if (Build.VERSION.SDK_INT != 29)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_in_a_switch(final View view, final int kind)
    {
        if (Build.VERSION.SDK_INT >= 28)
        {
            switch (kind)
            {
                case 1:
                    view.setAlpha(1f);
                    break;
                case 2:
                    view.setTransitionAlpha(0f);
                    break;
                default:
            }
        }
    }

    static void bad_in_a_switch_with_holes(final View view, final int kind)
    {
        if (Build.VERSION.SDK_INT >= 28)
        {
            switch (kind)
            {
                case 1:
                    view.setAlpha(1f);
                    break;
                case 1000:
                    view.setTransitionAlpha(0f);
                    break;
                default:
            }
        }
    }

    static void bad_after_a_catch(final View view)
    {
        try
        {
            if (Build.VERSION.SDK_INT >= 28)
            {
                view.setAlpha(1f);
            }
        }
        catch (RuntimeException e)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_asked_of_a_field_that_may_change(final View view)
    {
        if (mayChange)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_asked_of_one_who_may_say_otherwise(final View view, final Phone phone)
    {
        if (phone.ten())
        {
            view.setTransitionAlpha(1f);
        }
    }

    static void bad_caught_as_anything(final View view)
    {
        try
        {
            view.setTransitionAlpha(1f);
        }
        catch (RuntimeException | Error e)
        {
            view.setAlpha(1f);
        }
    }

    private static void bad_called_by_one_who_does_not_ask(final View view)
    {
        view.setTransitionAlpha(1f);
    }

    static void quiet_calls_one(final View view)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            bad_called_by_one_who_does_not_ask(view);
        }
    }

    static void quiet_calls_it_too(final View view)
    {
        bad_called_by_one_who_does_not_ask(view);
    }

    /** #1903: the row of a file under way, made on every phone. */
    static class Row implements ViewTreeObserver.OnWindowVisibilityChangeListener
    {
        @Override
        public void onWindowVisibilityChanged(final int visibility)
        {
        }
    }

    static Object bad_makes_what_cannot_be_loaded()
    {
        return new Row();
    }

    /** R8 puts an empty class of this name into some APKs (cases/android), which throws as soon as it is needed. */
    static boolean bad_only_a_stub_of_it_is_here(final Object callback)
    {
        return callback instanceof OnBackInvokedCallback;
    }

    static Object bad_names_a_class()
    {
        return ImageDecoder.class;
    }

    static Object bad_reads_a_field()
    {
        return AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_START;
    }

    static class Card extends View
    {
        Card(final android.content.Context context)
        {
            super(context);
        }

        /** The dex names Card, the method comes from View. */
        void bad_inherited()
        {
            setTransitionAlpha(1f);
        }
    }

    static void bad_inherited_in_android(final TextView text)
    {
        text.setTransitionAlpha(1f);
    }

    abstract static class Parent
    {
        void bad_in_the_parent_of_what_is_made(final View view)
        {
            view.setTransitionAlpha(1f);
        }
    }

    static class Child extends Parent
    {
    }

    static Parent quiet_makes_a_child()
    {
        return new Child();
    }

    static class Started
    {
        static final Object DRAG = bad_at_the_start_of_its_class();

        private static Object bad_at_the_start_of_its_class()
        {
            return AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_START;
        }
    }

    static Object quiet_starts_a_class()
    {
        return Started.DRAG;
    }

    static Runnable quiet_makes_one_that_does_not_ask(final View view)
    {
        return new Runnable()
        {
            @Override
            public void run()
            {
                bad_through_an_object(view);
            }
        };
    }

    private static void bad_through_an_object(final View view)
    {
        view.setTransitionAlpha(1f);
    }

    /** build_cases.py leaves View.invalidateOutline out of the list. */
    static void bad_not_in_the_list(final View view)
    {
        view.invalidateOutline();
    }

    static void quiet_uses_a_library(final View view)
    {
        Library.ok_asks_itself(view);
        Library.bad_in_a_library(view);
    }
}
