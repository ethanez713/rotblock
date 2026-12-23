package com.ezhou.rotblock.readout

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import com.ezhou.rotblock.R

fun dsNight(context: Context): Boolean =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES

/** Android ints for the overlay, which cannot host Compose. */
class DsAndroid(night: Boolean) {
    val bg = if (night) 0xFF1A1712.toInt() else 0xFFF8F6F1.toInt()
    val heading = if (night) 0xFFF7F4ED.toInt() else 0xFF211D18.toInt()
    val body = if (night) 0xFFD6D0C5.toInt() else 0xFF3E3830.toInt()
    val muted = if (night) 0xFFB4AEA2.toInt() else 0xFF574F45.toInt()
    val faint = if (night) 0xFF9A9385.toInt() else 0xFF70685B.toInt()
    val divider = if (night) 0xFF57503F.toInt() else 0xFFC7BEAD.toInt()
    val accent = 0xFFDD7A32.toInt()
    val onAccent = 0xFFFFF8F1.toInt()
    val more = if (night) 0xFFFF4A4A.toInt() else 0xFFE80808.toInt()
    val less = if (night) 0xFF4DDB6F.toInt() else 0xFF1B8A32.toInt()
}

fun dsHeadingTypeface(context: Context): Typeface {
    val base = ResourcesCompat.getFont(context, R.font.piazzolla) ?: Typeface.SERIF
    return if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, 600, false) else Typeface.create(base, Typeface.BOLD)
}

fun dsBodyTypeface(context: Context): Typeface =
    ResourcesCompat.getFont(context, R.font.instrument_sans) ?: Typeface.SANS_SERIF

fun dsMonoTypeface(context: Context): Typeface =
    ResourcesCompat.getFont(context, R.font.ibm_plex_mono_regular) ?: Typeface.MONOSPACE

fun dsMonoMediumTypeface(context: Context): Typeface {
    val base = ResourcesCompat.getFont(context, R.font.ibm_plex_mono_medium)
        ?: ResourcesCompat.getFont(context, R.font.ibm_plex_mono_regular)
        ?: Typeface.MONOSPACE
    return base
}
