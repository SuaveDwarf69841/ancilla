package com.seedling.leaf

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.ancilla.core.LeafWidget

/** Debug builds only: the home screen widget at its small, normal and wide sizes. */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0xFF5B7C99.toInt()) }
        for ((w, h) in listOf(180 to 110, 260 to 140, 350 to 210)) {
            val box = FrameLayout(this)
            box.addView(LeafWidget.views(this, small = h < 130, step = h >= 184).apply(applicationContext, box))
            col.addView(box, LinearLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply { topMargin = (20 * d).toInt() })
        }
        setContentView(col)
    }
}
