package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Typeface;

import androidx.core.content.res.ResourcesCompat;

import com.benchwarmer.R;

/** The app's two typefaces (Barlow, res/font), for views that draw their own text on a Canvas. XML views get them from the theme. */
public final class Fonts {

    private Fonts() { }

    /** Barlow Condensed bold: scores and titles. */
    public static Typeface score(Context context) {
        return ResourcesCompat.getFont(context, R.font.barlow_condensed_bold);
    }

    /** Barlow medium: small labels. */
    public static Typeface body(Context context) {
        return ResourcesCompat.getFont(context, R.font.barlow_medium);
    }
}
