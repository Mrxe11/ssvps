package app.telesched

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.hasKeys) Tg.start(application)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = LinearLayout.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Panel.BG)
        }
        val bubbleBtn = Button(this).apply {
            text = "تفعيل الفقاعة العائمة فوق التطبيقات"
            isAllCaps = false
            setOnClickListener { enableBubble() }
        }
        root.addView(bubbleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Panel(this), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun enableBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "فعّل «السماح بالعرض فوق التطبيقات» ثم ارجع واضغط الزر مرة أخرى", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            ContextCompat.startForegroundService(this, Intent(this, OverlayService::class.java))
            Toast.makeText(this, "تم تشغيل الفقاعة. يمكنك الخروج من التطبيق.", Toast.LENGTH_SHORT).show()
        }
    }
}
