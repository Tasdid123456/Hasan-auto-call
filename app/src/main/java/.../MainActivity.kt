package com.hasan.fouridcall // আপনার প্রজেক্টের প্যাকেজ নাম অনুযায়ী পরিবর্তন করুন

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension

class MainActivity : AppCompatActivity() {

    private lateinit var runtime: GeckoRuntime
    private val sessions = mutableListOf<GeckoSession>()
    private val ports = arrayOfNulls<WebExtension.Port>(4)
    private val speakerMuted = BooleanArray(4) { false }
    private val zoomedBox = BooleanArray(4) { false }

    companion object {
        private const val REQ_AUDIO = 1001
        private const val MESSENGER_URL = "https://www.messenger.com/"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestMicPermissionIfNeeded()

        runtime = GeckoRuntime.create(this)

        val boxIds = listOf(R.id.box1, R.id.box2, R.id.box3, R.id.box4)

        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/messenger_helper/", "hasancall@hasanapp.com")
            .accept({ extension ->
                if (extension != null) {
                    setupBoxes(boxIds, extension)
                }
            }, { error ->
                Log.e("HasanCall", "Extension error", error)
                Toast.makeText(this, "Extension load failed!", Toast.LENGTH_SHORT).show()
            })

        // ALL CALL: ৪টি বক্সেই একসাথে JOIN_CALL কমান্ড পাঠাবে
        findViewById<Button>(R.id.btnAllCall).setOnClickListener {
            for (i in 0..3) {
                sendAction(i, "JOIN_CALL")
            }
            Toast.makeText(this, "All IDs Joining Call...", Toast.LENGTH_SHORT).show()
        }

        // CALL END: ৪টি বক্স থেকেই কল কেটে দেবে
        findViewById<Button>(R.id.btnAllEnd).setOnClickListener {
            for (i in 0..3) {
                sendAction(i, "END_CALL")
            }
        }
    }

    private fun setupBoxes(boxIds: List<Int>, extension: WebExtension) {
        boxIds.forEachIndexed { index, viewId ->
            val boxView = findViewById<View>(viewId)
            val tvLabel = boxView.findViewById<TextView>(R.id.tvIdLabel)
            val btnCall = boxView.findViewById<Button>(R.id.btnCall)
            val btnEnd = boxView.findViewById<Button>(R.id.btnEnd)
            val btnSpk = boxView.findViewById<Button>(R.id.btnSpk)
            val btnZoom = boxView.findViewById<Button>(R.id.btnZoom)
            val geckoView = boxView.findViewById<GeckoView>(R.id.geckoView)

            tvLabel.text = "ID ${index + 1}"

            // আলাদা contextId দেওয়ায় ৪টি বক্সে ৪টি ভিন্ন আইডি লগইন থাকবে
            val settings = GeckoSessionSettings.Builder()
                .contextId("hasan_id_${index + 1}")
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
                .build()

            val session = GeckoSession(settings)

            // মাইক্রোফোন ও মিডিয়া পারমিশন অটো-অ্যালাউ করা
            session.permissionDelegate = object : GeckoSession.PermissionDelegate {
                override fun onAndroidPermissionsRequest(
                    session: GeckoSession,
                    permissions: Array<out String>?,
                    callback: GeckoSession.PermissionDelegate.Callback
                ) {
                    val granted = permissions?.all {
                        ContextCompat.checkSelfPermission(this@MainActivity, it) == PackageManager.PERMISSION_GRANTED
                    } ?: true
                    callback.grant()
                }

                override fun onContentPermissionRequest(
                    session: GeckoSession,
                    perm: GeckoSession.PermissionDelegate.ContentPermission
                ): GeckoResult<Int> {
                    return GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                }

                override fun onMediaPermissionRequest(
                    session: GeckoSession,
                    uri: String,
                    video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                    audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                    callback: GeckoSession.PermissionDelegate.MediaCallback
                ) {
                    val mic = audio?.firstOrNull()
                    if (mic != null) {
                        callback.grant(null, mic)
                    } else {
                        callback.reject()
                    }
                }
            }

            // JavaScript ব্রিজের পোর্ট কানেক্ট করা
            session.webExtensionController.setMessageDelegate(
                extension,
                object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) {
                        ports[index] = port
                    }
                },
                "hasanCallApp"
            )

            session.open(runtime)
            geckoView.setSession(session)
            session.loadUri(MESSENGER_URL)
            sessions.add(session)

            btnCall.setOnClickListener { sendAction(index, "JOIN_CALL") }
            btnEnd.setOnClickListener { sendAction(index, "END_CALL") }

            btnSpk.setOnClickListener {
                speakerMuted[index] = !speakerMuted[index]
                btnSpk.text = if (speakerMuted[index]) "Spk:OFF" else "Spk:ON"
                val json = JSONObject().apply {
                    put("action", "TOGGLE_SPEAKER")
                    put("muted", speakerMuted[index])
                }
                ports[index]?.postMessage(json)
            }

            // +Z বাটন: বক্সের ভিউপোর্ট জুম / লগইন সহজ করার জন্য মোবাইল ও ডেস্কটপ ভিউ টগল
            btnZoom.setOnClickListener {
                zoomedBox[index] = !zoomedBox[index]
                session.settings.viewportMode = if (zoomedBox[index]) {
                    GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                } else {
                    GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                }
                session.reload()
            }
        }
    }

    private fun sendAction(index: Int, actionName: String) {
        val msg = JSONObject().apply { put("action", actionName) }
        ports[index]?.postMessage(msg)
    }

    private fun requestMicPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        }
    }
}
