package library;

import android.os.Build;
import android.view.View;

/** Code that is not ours. */
public class Library
{
    public static void ok_asks_itself(final View view)
    {
        if (Build.VERSION.SDK_INT >= 29)
        {
            view.setTransitionAlpha(1f);
        }
    }

    public static void bad_in_a_library(final View view)
    {
        view.setTransitionAlpha(1f);
    }

    /** A static method of a library that nothing calls is dead. One of ours is not: the native code may call it. */
    public static void quiet_nobody_calls(final View view)
    {
        view.setTransitionAlpha(1f);
    }
}
