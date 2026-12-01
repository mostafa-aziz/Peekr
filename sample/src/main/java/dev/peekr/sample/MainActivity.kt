package dev.peekr.sample

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.peekr.PeekrFlags
import dev.peekr.PeekrInterceptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A tiny screen with one button per Peekr plugin so you can see each one light up. */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client = OkHttpClient.Builder()
        .addInterceptor(PeekrInterceptor())
        .build()

    private lateinit var status: TextView
    private var counter = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        status = TextView(this).apply { text = "Open the Peekr desktop app, then tap a button." }
        root.addView(status)

        root.button("Write logs") {
            counter++
            Log.v(TAG, "Verbose log #$counter")
            Log.d(TAG, "Debug log #$counter")
            Log.i(TAG, "Info log #$counter")
            Log.w(TAG, "Warning log #$counter")
            Log.e(TAG, "Error log #$counter", IllegalStateException("Sample exception"))
            status.text = "Wrote 5 log lines"
        }
        root.button("GET request") {
            http(Request.Builder().url("https://jsonplaceholder.typicode.com/todos/1").header("Authorization", "Bearer secret-token").build())
        }
        root.button("POST request") {
            val json = """{"title":"Peekr","body":"Hello from the sample","userId":1}"""
            http(Request.Builder().url("https://jsonplaceholder.typicode.com/posts").post(json.toRequestBody("application/json".toMediaType())).build())
        }
        root.button("Failing request (404)") {
            http(Request.Builder().url("https://jsonplaceholder.typicode.com/does-not-exist").build())
        }
        root.button("Insert Room row") {
            scope.launch {
                val count = withContext(Dispatchers.IO) {
                    val dao = NotesDatabase.get(this@MainActivity).notes()
                    dao.insert(Note(title = "Note #${System.currentTimeMillis() % 10_000}"))
                    dao.count()
                }
                status.text = "notes.db now has $count rows"
            }
        }
        root.button("Write preferences") {
            counter++
            getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                .putString("username", "peekr_user")
                .putInt("launchCount", counter)
                .putBoolean("darkMode", counter % 2 == 0)
                .putFloat("fontScale", 1.15f)
                .putStringSet("tags", setOf("debug", "sample"))
                .apply()
            status.text = "Updated settings.xml"
        }
        root.button("Crash the app") {
            throw RuntimeException("Peekr sample crash #${System.currentTimeMillis() % 1000}")
        }
        // Last on purpose: Peekr's tests tap the buttons above by position.
        root.button("Read feature flags") { status.text = readFlags() }

        // Keep content clear of the system bars (edge-to-edge is enforced on API 35+).
        readFlags() // so Peekr discovers the flags as soon as the app starts

        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            addView(root)
        })
    }

    /**
     * How an app wires flags to Peekr: wrap the normal lookup (here plain defaults; in a real app
     * e.g. Firebase Remote Config). Peekr's overrides win in debug builds; release builds use peekr-noop.
     */
    private fun readFlags(): String {
        val newCheckout = PeekrFlags.boolean("new_checkout", default = false, description = "Redesigned checkout flow")
        val welcomeTitle = PeekrFlags.string("welcome_title", default = "Welcome", description = "Home screen title")
        val maxItems = PeekrFlags.number("max_items", default = 20.0, description = "Items per page")
        return "Flags: new_checkout=$newCheckout, welcome_title=$welcomeTitle, max_items=${maxItems.toInt()}"
            .also { Log.i(TAG, it) }
    }

    private fun http(request: Request) {
        scope.launch {
            status.text = "${request.method} ${request.url} …"
            val result = withContext(Dispatchers.IO) {
                runCatching { client.newCall(request).execute().use { "HTTP ${it.code}" } }
                    .getOrElse { "Failed: ${it.message}" }
            }
            status.text = result
        }
    }

    private fun LinearLayout.button(label: String, onClick: () -> Unit) {
        addView(
            Button(context).apply {
                text = label
                setOnClickListener { onClick() }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PeekrSample"
    }
}
