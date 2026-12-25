package dev.tessera.music

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView

/** Says what this app is for and what it can see, and leads to the setting that switches it on. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        findViewById<View>(R.id.open_setting).setOnClickListener { openSetting() }
        findViewById<View>(R.id.open_app_info).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    /** The answer is given in Android's settings. */
    override fun onResume() {
        super.onResume()
        val isOn = sessions() != null
        findViewById<TextView>(R.id.state).setText(if (isOn) R.string.is_on else R.string.is_off)
        findViewById<TextView>(R.id.open_setting).setText(if (isOn) R.string.open_setting else R.string.switch_on)
        // Android 13 began to refuse this to apps that do not come from a store.
        findViewById<View>(R.id.refused).visibility = if (isOn || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) View.GONE else View.VISIBLE
    }

    private fun openSetting() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return startActivity(list)
        val listener = ComponentName(this, SessionListener::class.java).flattenToString()
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener))
        } catch (_: ActivityNotFoundException) {
            startActivity(list)
        }
    }
}
