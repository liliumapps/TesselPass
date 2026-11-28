package com.liliumapps.tesselpass.pro

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.TextView

/**
 * Lightweight, zero-permission unlocker for Tessel Pass Pro.
 *
 * Keeping Pro as a separate paid app lets both Tessel Pass and Tessel Pass Pro stay
 * completely offline with no internet permission (in-app purchases require network access).
 */
class MainActivity : Activity() {

    private lateinit var statusPill: TextView
    private lateinit var primaryAction: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root_scroll)
        val basePadH = root.paddingLeft
        val basePadV = root.paddingTop
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(
                basePadH + bars.left,
                basePadV + bars.top,
                basePadH + bars.right,
                basePadV + bars.bottom,
            )
            insets
        }

        statusPill = findViewById(R.id.status_pill)
        primaryAction = findViewById(R.id.primary_action)
        findViewById<TextView>(R.id.version_text).text = getString(R.string.pro_version, BuildConfig.VERSION_NAME)

        updateState()
    }

    override fun onResume() {
        super.onResume()
        updateState()
    }

    private fun updateState() {
        val launchIntent = findMainAppLaunchIntent()
        if (launchIntent != null) {
            statusPill.text = getString(R.string.pro_status_active)
            primaryAction.text = getString(R.string.pro_action_open_app)
            primaryAction.setOnClickListener {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(launchIntent) }
            }
        } else {
            statusPill.text = getString(R.string.pro_status_app_missing)
            primaryAction.text = getString(R.string.pro_action_get_app)
            primaryAction.setOnClickListener { openPlayStore() }
        }
    }

    private fun findMainAppLaunchIntent(): Intent? {
        packageManager.getLaunchIntentForPackage(BuildConfig.MAIN_APP_PACKAGE)?.let { return it }
        if (BuildConfig.MAIN_APP_PACKAGE != RELEASE_MAIN_PACKAGE) {
            return packageManager.getLaunchIntentForPackage(RELEASE_MAIN_PACKAGE)
        }
        return null
    }

    private fun openPlayStore() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$RELEASE_MAIN_PACKAGE"))
        try {
            startActivity(market)
        } catch (_: ActivityNotFoundException) {
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$RELEASE_MAIN_PACKAGE"))
            runCatching { startActivity(web) }
        }
    }

    private companion object {
        const val RELEASE_MAIN_PACKAGE = "com.liliumapps.tesselpass"
    }
}
