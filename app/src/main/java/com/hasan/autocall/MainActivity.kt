package com.hasan.autocall

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.firebase.database.*
import com.hasan.autocall.databinding.ActivityMainBinding
import com.hasan.autocall.databinding.ItemMessengerBoxBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var boxes: List<ItemMessengerBoxBinding>
    private val profiles = mutableListOf<Profile?>()
    private val speakerStates = mutableListOf(true, true, true, true)
    private var expandedBoxIndex = -1

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var activeZipBoxIndex = -1
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = if (result.resultCode == RESULT_OK && result.data != null) {
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            } else null
            fileUploadCallback?.onReceiveValue(uris)
            fileUploadCallback = null
        }

    private val zipPickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null && activeZipBoxIndex in 0..3) {
                val fileName = uri.lastPathSegment ?: "added.zip"
                boxes[activeZipBoxIndex].tvBoxLabel.text = "ID ${activeZipBoxIndex + 1} [ZIP]"
                Toast.makeText(this, "Box ${activeZipBoxIndex + 1}-এ ZIP যুক্ত হয়েছে: $fileName", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestAppPermissions()
        setupHighSpeakerAudio()
        startAnimatedTitle()

        boxes = listOf(binding.box1, binding.box2, binding.box3, binding.box4)
        boxes.forEachIndexed { index, boxBinding ->
            setupBox(index, boxBinding)
        }

        binding.btnAllCall.setOnClickListener {
            boxes.forEach { triggerMessengerCall(it.webView) }
            Toast.makeText(this, "৪টি আইডি থেকেই কলে যুক্ত হওয়া হচ্ছে...", Toast.LENGTH_SHORT).show()
        }

        binding.btnAllEnd.setOnClickListener {
            boxes.forEach { triggerMessengerEndCall(it.webView) }
            Toast.makeText(this, "৪টি আইডি কল থেকে নামানো হচ্ছে...", Toast.LENGTH_SHORT).show()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (expandedBoxIndex != -1) {
                    toggleExpandBox(expandedBoxIndex)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        registerAndWatchAdminControl()
    }

    private fun startAnimatedTitle() {
        val colors = arrayOf(
            Color.parseColor("#FF1744"),
            Color.parseColor("#00E5FF"),
            Color.parseColor("#00E676"),
            Color.parseColor("#FFEA00"),
            Color.parseColor("#D500F9")
        )
        ValueAnimator.ofObject(ArgbEvaluator(), *colors).apply {
            duration = 4000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { binding.tvAppTitle.setTextColor(it.animatedValue as Int) }
            start()
        }
    }

    private fun setupHighSpeakerAudio() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = true
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxVol, 0)

        try {
            loudnessEnhancer = LoudnessEnhancer(0).apply {
                setTargetGain(1500)
                enabled = true
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebViewSettings(webView: WebView, profile: Profile?) {
        if (profile != null) {
            profile.cookieManager.setAcceptCookie(true)
            profile.cookieManager.setAcceptThirdPartyCookies(webView, true)
        } else {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = desktopUserAgent
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
    }

    private fun setupBox(index: Int, box: ItemMessengerBoxBinding) {
        box.tvBoxLabel.text = "ID ${index + 1}"
        val webView = box.webView
        val profileName = "hasan_box_${index + 1}"

        var boxProfile: Profile? = null
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            boxProfile = ProfileStore.getInstance().getOrCreateProfile(profileName)
            WebViewCompat.setProfile(webView, boxProfile.name)
        }
        profiles.add(boxProfile)

        // মাইক বুস্টার (Web Audio GainNode) ইনজেকশন — শুধু কল করার সময় কাজ করবে
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_JAVASCRIPT)) {
            val micBoosterScript = """
                (function() {
                    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) return;
                    const origGetUserMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
                    navigator.mediaDevices.getUserMedia = async function(constraints) {
                        const stream = await origGetUserMedia(constraints);
                        if (constraints && constraints.audio && stream.getAudioTracks().length > 0) {
                            try {
                                const ctx = new (window.AudioContext || window.webkitAudioContext)();
                                const src = ctx.createMediaStreamSource(stream);
                                const gainNode = ctx.createGain();
                                gainNode.gain.value = 3.5;
                                const dest = ctx.createMediaStreamDestination();
                                src.connect(gainNode);
                                gainNode.connect(dest);
                                const boostedTrack = dest.stream.getAudioTracks()[0];
                                return new MediaStream([boostedTrack, ...stream.getVideoTracks()]);
                            } catch (e) { return stream; }
                        }
                        return stream;
                    };
                })();
            """.trimIndent()
            WebViewCompat.addDocumentStartJavaScript(webView, micBoosterScript, setOf("*"))
        }

        configureWebViewSettings(webView, boxProfile)
        webView.setInitialScale(55)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // intent:// বা fb:// অ্যাপে রিডাইরেক্ট বন্ধ রাখা যাতে ERR_UNKNOWN_URL_SCHEME না আসে
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // লগইন সেশন সাথে সাথে ডিস্কে সেভ করা
                if (boxProfile != null) {
                    boxProfile.cookieManager.flush()
                } else {
                    CookieManager.getInstance().flush()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }

            // Facebook OAuth / 2FA পপ-আপ উইন্ডো সাপোর্ট (একই প্রোফাইলের সাথে)
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val msg = resultMsg ?: return false
                val transport = msg.obj as? WebView.WebViewTransport ?: return false

                val popupWebView = WebView(this@MainActivity)
                if (boxProfile != null && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    WebViewCompat.setProfile(popupWebView, boxProfile.name)
                }
                configureWebViewSettings(popupWebView, boxProfile)

                val dialog = Dialog(this@MainActivity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                dialog.setContentView(
                    popupWebView,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )

                popupWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val u = req?.url?.toString() ?: return false
                        return !u.startsWith("http://") && !u.startsWith("https://")
                    }
                    override fun onPageFinished(v: WebView?, url: String?) {
                        boxProfile?.cookieManager?.flush()
                    }
                }
                popupWebView.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView?) {
                        boxProfile?.cookieManager?.flush()
                        dialog.dismiss()
                    }
                }

                dialog.setOnDismissListener {
                    popupWebView.destroy()
                    boxProfile?.cookieManager?.flush()
                }
                dialog.show()

                transport.webView = popupWebView
                msg.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                fileChooserLauncher.launch(Intent.createChooser(intent, "ফাইল বা ZIP সিলেক্ট করুন"))
                return true
            }
        }

        webView.loadUrl("https://www.messenger.com/login/")

        box.btnBoxCall.setOnClickListener { triggerMessengerCall(webView) }
        box.btnBoxEnd.setOnClickListener { triggerMessengerEndCall(webView) }
        box.btnBoxSpeaker.setOnClickListener {
            speakerStates[index] = !speakerStates[index]
            val isOn = speakerStates[index]
            box.btnBoxSpeaker.text = if (isOn) "Spk:ON" else "Spk:OFF"
            toggleWebViewAudio(webView, !isOn)
        }
        box.btnBoxZip.setOnClickListener {
            activeZipBoxIndex = index
            zipPickerLauncher.launch("application/zip")
        }
        box.btnBoxReload.setOnClickListener { webView.reload() }
        box.btnBoxExpand.setOnClickListener { toggleExpandBox(index) }
    }

    private fun toggleExpandBox(index: Int) {
        if (expandedBoxIndex == index) {
            // ৪ বক্সের ভিউতে ফিরে আসা
            expandedBoxIndex = -1
            binding.row1.visibility = View.VISIBLE
            binding.row2.visibility = View.VISIBLE
            boxes.forEach {
                it.root.visibility = View.VISIBLE
                it.btnBoxExpand.text = "⛶"
                it.webView.setInitialScale(55)
            }
        } else {
            // নির্দিষ্ট বক্সকে ফুলস্ক্রিন করা (সহজে লগইন করার জন্য)
            expandedBoxIndex = index
            binding.row1.visibility = if (index in 0..1) View.VISIBLE else View.GONE
            binding.row2.visibility = if (index in 2..3) View.VISIBLE else View.GONE
            boxes.forEachIndexed { i, b ->
                b.root.visibility = if (i == index) View.VISIBLE else View.GONE
                b.btnBoxExpand.text = if (i == index) "✖" else "⛶"
            }
            boxes[index].webView.setInitialScale(100)
        }
    }

    private fun triggerMessengerCall(webView: WebView) {
        val js = """
            (function() {
                const labels = ['start a voice call', 'join call', 'audio call', 'call', 'ভয়েস কল', 'কলে যোগ দিন'];
                const btns = document.querySelectorAll('[role="button"], button');
                for (let b of btns) {
                    const aria = (b.getAttribute('aria-label') || b.innerText || '').toLowerCase();
                    if (labels.some(k => aria.includes(k)) && !aria.includes('end') && !aria.includes('leave')) {
                        b.click();
                        break;
                    }
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun triggerMessengerEndCall(webView: WebView) {
        val js = """
            (function() {
                const labels = ['leave call', 'end call', 'hang up', 'কল শেষ', 'বের হন'];
                const btns = document.querySelectorAll('[role="button"], button');
                for (let b of btns) {
                    const aria = (b.getAttribute('aria-label') || b.innerText || '').toLowerCase();
                    if (labels.some(k => aria.includes(k))) {
                        b.click();
                        break;
                    }
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun toggleWebViewAudio(webView: WebView, mute: Boolean) {
        val js = """
            document.querySelectorAll('audio, video').forEach(el => {
                el.muted = $mute;
                el.volume = ${if (mute) 0.0 else 1.0};
            });
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    @SuppressLint("HardwareIds")
    private fun registerAndWatchAdminControl() {
        val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        val deviceName = "${Build.MANUFACTURER.uppercase()} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"
        val dbRef = FirebaseDatabase.getInstance().getReference("devices").child(deviceId)

        dbRef.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    val info = mapOf(
                        "deviceId" to deviceId,
                        "deviceName" to deviceName,
                        "isActive" to true,
                        "expiryTime" to (System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)
                    )
                    dbRef.setValue(info)
                } else {
                    dbRef.child("deviceName").setValue(deviceName)
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })

        dbRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val isActive = snapshot.child("isActive").getValue(Boolean::class.java) ?: true
                val expiryTime = snapshot.child("expiryTime").getValue(Long::class.java) ?: Long.MAX_VALUE

                if (!isActive || System.currentTimeMillis() > expiryTime) {
                    binding.layoutBoxes.visibility = View.GONE
                    binding.layoutBlocked.visibility = View.VISIBLE
                    binding.tvBlockReason.text = if (!isActive) {
                        "অ্যাডমিন আপনার ডিভাইসটি বন্ধ (OFF) করে দিয়েছেন!"
                    } else {
                        "আপনার অ্যাপ ব্যবহারের মেয়াদ শেষ হয়ে গেছে!"
                    }
                } else {
                    binding.layoutBoxes.visibility = View.VISIBLE
                    binding.layoutBlocked.visibility = View.GONE
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    private fun requestAppPermissions() {
        val perms = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        val needed = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
        }
    }

    override fun onPause() {
        super.onPause()
        profiles.forEach { it?.cookieManager?.flush() }
    }

    override fun onDestroy() {
        loudnessEnhancer?.release()
        super.onDestroy()
    }
}
