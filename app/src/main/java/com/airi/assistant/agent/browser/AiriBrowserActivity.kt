package com.airi.assistant.agent.browser

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.airi.assistant.R

/** Shows the agent's browser so the user can watch and complete sensitive steps. */
class AiriBrowserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = AiriBrowser.view(this)
        (web.context as MutableContextWrapper).baseContext = this
        (web.parent as? ViewGroup)?.removeView(web)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        root.addView(TextView(this).apply {
            setText(R.string.airi_browser_notice)
            setPadding(24, 16, 24, 16)
        })
        // Some sites (Google sign-in among them) refuse embedded browsers.
        root.addView(Button(this).apply {
            setText(R.string.airi_browser_external)
            setOnClickListener {
                val url = web.url ?: return@setOnClickListener
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: ActivityNotFoundException) {
                }
            }
        })
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    override fun onDestroy() {
        val web = AiriBrowser.view(this)
        if (web.context.let { it is MutableContextWrapper && it.baseContext === this }) {
            (web.parent as? ViewGroup)?.removeView(web)
            (web.context as MutableContextWrapper).baseContext = applicationContext
        }
        super.onDestroy()
    }
}
