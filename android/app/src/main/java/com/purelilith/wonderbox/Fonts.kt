package com.purelilith.wonderbox

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat

object Fonts {
    fun semibold(ctx: Context): Typeface =
        ResourcesCompat.getFont(ctx, R.font.hero_semibold) ?: Typeface.DEFAULT_BOLD
}
