package dev.peekr.sample

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.TextView

/**
 * A screen that isn't exported (other apps can't open it), showing every extra it was started with.
 * Peekr's "Links & screens" can still launch it, with extras, because the sample is debuggable.
 */
class DetailsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val extras = intent.extras?.let { b -> b.keySet().sorted().map { "$it = ${b.get(it)}" } }.orEmpty()
        val text = "Details screen\n\n" + extras.ifEmpty { listOf("(no extras)") }.joinToString("\n")
        Log.i("PeekrSample", "Details opened with extras: ${extras.joinToString()}")
        setContentView(TextView(this).apply { this.text = text; setPadding(48, 160, 48, 48); textSize = 18f })
    }
}

/** Opens peekrsample://details?id=42&tab=reviews as the Details screen with those values as extras. */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        Log.i("PeekrSample", "Deep link: $uri")
        val details = Intent(this, DetailsActivity::class.java)
        uri?.queryParameterNames?.forEach { details.putExtra(it, uri.getQueryParameter(it)) }
        startActivity(details)
        finish()
    }
}
