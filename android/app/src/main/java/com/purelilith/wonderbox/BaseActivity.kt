package com.purelilith.wonderbox

import android.content.Context
import androidx.appcompat.app.AppCompatActivity

/** Общий предок экранов: ограничивает масштаб шрифта системы (0.85x–1.15x), чтобы всё помещалось. */
open class BaseActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Ui.clampFontScale(newBase))
    }
}
