package com.gaple.autoreader

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Activity
import android.app.Dialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var etRoomCode: EditText
    private lateinit var etServerUrl: EditText
    private lateinit var rgRole: RadioGroup
    private lateinit var rbP1: RadioButton
    private lateinit var rbP2: RadioButton
    private lateinit var rbP3: RadioButton
    private lateinit var rgOppAfter: RadioGroup
    private lateinit var rbOppAuto: RadioButton
    private lateinit var rbOppP1: RadioButton
    private lateinit var rbOppP2: RadioButton
    private lateinit var rbOppP3: RadioButton
    private lateinit var cbAutoTap: CheckBox
    private lateinit var tvAuthBadge: TextView
    private lateinit var tvAccBadge: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private var clearOppAfterFlag = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra(GapleScreenService.EXTRA_STATUS_MSG) ?: return
            tvStatus.text = msg
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        ensureOverlayThenCapture()
    }

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        requestScreenCapture()
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val room = currentRoomCode()
            val serverUrl = currentServerUrl()
            val slot = selectedRole()
            val oppAfter = selectedOppAfter()
            val clearOppAfter = clearOppAfterFlag
            clearOppAfterFlag = false
            val autoTap = cbAutoTap.isChecked

            savePrefs(room, slot, oppAfter, serverUrl, autoTap)

            val svcIntent = Intent(this, GapleScreenService::class.java).apply {
                action = GapleScreenService.ACTION_START
                putExtra(GapleScreenService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(GapleScreenService.EXTRA_RESULT_DATA, result.data)
                putExtra(GapleScreenService.EXTRA_ROOM_CODE, room)
                putExtra(GapleScreenService.EXTRA_SLOT, slot)
                putExtra(GapleScreenService.EXTRA_OPP_AFTER, oppAfter)
                putExtra(GapleScreenService.EXTRA_CLEAR_OPP_AFTER, clearOppAfter)
                putExtra(GapleScreenService.EXTRA_SERVER_URL, serverUrl)
                putExtra(GapleScreenService.EXTRA_AUTO_TAP, autoTap)
            }
            ContextCompat.startForegroundService(this, svcIntent)
            val tapLabel = if (autoTap) "Auto-Tap ON" else "Pantau Saja"
            val oppLabel = if (oppAfter == "auto") "Musuh: Auto" else "Musuh: stlh ${oppAfter.uppercase()}"
            tvStatus.text = "Aktif Gaple (${slot.uppercase()} · Kamar $room · $oppLabel · $tapLabel). Buka aplikasi Gaple sekarang!"
        } else {
            Toast.makeText(this, "Izin tangkap layar dibatalkan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun currentRoomCode(): String =
        etRoomCode.text.toString().trim().uppercase()
            .replace(Regex("[^A-Z0-9]"), "").ifEmpty { "7788" }

    private fun currentServerUrl(): String =
        etServerUrl.text.toString().trim()
            .trimEnd('/').ifEmpty { GapleScreenService.DEFAULT_BASE_URL }

    private fun selectedRole(): String = when (rgRole.checkedRadioButtonId) {
        rbP2.id -> "p2"
        rbP3.id -> "p3"
        else -> "p1"
    }

    private fun selectedOppAfter(): String = when (rgOppAfter.checkedRadioButtonId) {
        rbOppP1.id -> "p1"
        rbOppP2.id -> "p2"
        rbOppP3.id -> "p3"
        else -> "auto"
    }

    private fun savePrefs(room: String, role: String, oppAfter: String, serverUrl: String, autoTap: Boolean) {
        getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE).edit()
            .putString("room", room)
            .putString("slot", role)
            .putString("oppAfter", oppAfter)
            .putString("serverUrl", serverUrl)
            .putBoolean("autoTap", autoTap)
            .apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D111A"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        scroll.addView(root)

        fun label(text: String, topMarginDp: Int = 14): TextView = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(topMarginDp)
            layoutParams = lp
        }

        root.addView(TextView(this).apply {
            text = "Gaple Auto 2–3 HP · v2.4"
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Mode Keroyok 3v1 (Kunci Kembar lawan pass!) + Mode Geser Kartu langsung ke meja!"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        })

        root.addView(label("Kode Kamar (sama di 2 atau 3 HP tim):", 16))
        etRoomCode = EditText(this).apply {
            setText("7788")
            hint = "Contoh: 7788"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setBackgroundColor(Color.parseColor("#171E2E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(8))
        }
        root.addView(etRoomCode)

        root.addView(label("Pilih Akun HP ini (bisa 2 HP: P1+P2, atau 3 HP: P1+P2+P3):"))
        rbP1 = RadioButton(this).apply { id = View.generateViewId(); text = "P1"; setTextColor(Color.WHITE) }
        rbP2 = RadioButton(this).apply { id = View.generateViewId(); text = "P2"; setTextColor(Color.WHITE) }
        rbP3 = RadioButton(this).apply { id = View.generateViewId(); text = "P3 (Opsional)"; setTextColor(Color.parseColor("#93C5FD")) }
        rgRole = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rbP1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rbP2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rbP3, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        }
        root.addView(rgRole)

        root.addView(label("Posisi Musuh duduk setelah siapa? (cukup atur di 1 HP):"))
        rbOppAuto = RadioButton(this).apply { id = View.generateViewId(); text = "Auto"; setTextColor(Color.parseColor("#CBD5E1")); textSize = 13f }
        rbOppP1 = RadioButton(this).apply { id = View.generateViewId(); text = "Stlh P1"; setTextColor(Color.parseColor("#FCA5A5")); textSize = 13f }
        rbOppP2 = RadioButton(this).apply { id = View.generateViewId(); text = "Stlh P2"; setTextColor(Color.parseColor("#FCA5A5")); textSize = 13f }
        rbOppP3 = RadioButton(this).apply { id = View.generateViewId(); text = "Stlh P3"; setTextColor(Color.parseColor("#FCA5A5")); textSize = 13f }
        rgOppAfter = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rbOppAuto, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rbOppP1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rbOppP2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rbOppP3, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(rgOppAfter)

        cbAutoTap = CheckBox(this).apply {
            text = "Aktifkan Auto-Tap Otomatis (Main sendiri saat giliran)"
            isChecked = true
            setTextColor(Color.parseColor("#34D399"))
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(cbAutoTap)

        root.addView(label("URL Server Sinkron:"))
        etServerUrl = EditText(this).apply {
            setText(GapleScreenService.DEFAULT_BASE_URL)
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setBackgroundColor(Color.parseColor("#171E2E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        root.addView(etServerUrl)

        tvAuthBadge = TextView(this).apply {
            text = "Sesi Server: Cek..."
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(tvAuthBadge)

        tvAccBadge = TextView(this).apply {
            text = "Izin Auto-Tap: Belum aktif"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(6)
            layoutParams = lp
        }
        root.addView(tvAccBadge)

        val btnLogin = Button(this).apply {
            text = "1. LOGIN SERVER (WAJIB SEKALI)"
            setBackgroundColor(Color.parseColor("#F59E0B"))
            setTextColor(Color.parseColor("#0F172A"))
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(btnLogin)

        val btnAccessibility = Button(this).apply {
            text = "2. AKTIFKAN AUTO-TAP (AKSESIBILITAS)"
            setBackgroundColor(Color.parseColor("#38BDF8"))
            setTextColor(Color.parseColor("#082F49"))
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(btnAccessibility)

        btnStart = Button(this).apply {
            text = "3. MULAI SIAGA GAPLE"
            setBackgroundColor(Color.parseColor("#10B981"))
            setTextColor(Color.parseColor("#052E16"))
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(btnStart)

        btnStop = Button(this).apply {
            text = "BERHENTI"
            setBackgroundColor(Color.parseColor("#EF4444"))
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        root.addView(btnStop)

        tvStatus = TextView(this).apply {
            text = "Tips Android 13+: Jika izin Aksesibilitas 'Gaple Auto 2-3HP' abu-abu, buka Info Aplikasi APK ini → titik tiga kanan atas → Izinkan setelan terbatas."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12.5f
            setBackgroundColor(Color.parseColor("#171E2E"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(14)
            layoutParams = lp
        }
        root.addView(tvStatus)

        setContentView(scroll)

        val prefs = getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
        prefs.getString("room", null)?.let { etRoomCode.setText(it) }
        prefs.getString("serverUrl", null)?.let { etServerUrl.setText(it) }
        when (prefs.getString("slot", "p1")) {
            "p2" -> rgRole.check(rbP2.id)
            "p3" -> rgRole.check(rbP3.id)
            else -> rgRole.check(rbP1.id)
        }
        when (prefs.getString("oppAfter", "auto")) {
            "p1" -> rgOppAfter.check(rbOppP1.id)
            "p2" -> rgOppAfter.check(rbOppP2.id)
            "p3" -> rgOppAfter.check(rbOppP3.id)
            else -> rgOppAfter.check(rbOppAuto.id)
        }
        cbAutoTap.isChecked = prefs.getBoolean("autoTap", true)

        btnLogin.setOnClickListener { openLoginDialog() }
        btnAccessibility.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this, "Cari 'Gaple Auto 2-3HP' lalu aktifkan", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Buka Setelan → Aksesibilitas → Gaple Auto 2-3HP", Toast.LENGTH_LONG).show()
            }
        }

        btnStart.setOnClickListener {
            val room = currentRoomCode()
            val role = selectedRole()
            val prevOppAfter = getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE).getString("oppAfter", "auto") ?: "auto"
            val oppAfter = selectedOppAfter()
            clearOppAfterFlag = prevOppAfter != "auto" && oppAfter == "auto"
            val serverUrl = currentServerUrl()
            val autoTap = cbAutoTap.isChecked
            savePrefs(room, role, oppAfter, serverUrl, autoTap)

            if (autoTap && !GapleAutoTapService.isReady()) {
                Toast.makeText(
                    this,
                    "Aktifkan dulu tombol 2 (Aksesibilitas) agar bisa Auto-Tap otomatis!",
                    Toast.LENGTH_LONG
                ).show()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                ensureOverlayThenCapture()
            }
        }

        btnStop.setOnClickListener {
            startService(Intent(this, GapleScreenService::class.java).apply {
                action = GapleScreenService.ACTION_STOP
            })
            tvStatus.text = "Status: Dihentikan."
        }

        updateBadges()
    }

    override fun onResume() {
        super.onResume()
        updateBadges()
        val filter = IntentFilter(GapleScreenService.ACTION_STATUS_BROADCAST)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
    }

    private fun updateBadges() {
        val serverUrl = currentServerUrl()
        val cookie = CookieManager.getInstance().getCookie(serverUrl).orEmpty()
        val loggedIn = getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
            .getBoolean("serverLoggedIn", false)
        if (cookie.isNotBlank() && loggedIn) {
            tvAuthBadge.text = "Sesi Server: Tersimpan (Siap sinkron 2/3 HP)"
            tvAuthBadge.setTextColor(Color.parseColor("#34D399"))
        } else {
            tvAuthBadge.text = "Sesi Server: Belum login — tekan tombol 1 dulu"
            tvAuthBadge.setTextColor(Color.parseColor("#FBBF24"))
        }

        if (GapleAutoTapService.isReady()) {
            tvAccBadge.text = "Izin Auto-Tap: AKTIF (Siap Tap Otomatis!)"
            tvAccBadge.setTextColor(Color.parseColor("#34D399"))
        } else {
            tvAccBadge.text = "Izin Auto-Tap: BELUM AKTIF — tekan tombol 2 untuk aktifkan"
            tvAccBadge.setTextColor(Color.parseColor("#FB7185"))
        }
    }

    private fun ensureOverlayThenCapture() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Izinkan tampil di atas aplikasi lain", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")
            )
            overlayPermLauncher.launch(intent)
        } else {
            requestScreenCapture()
        }
    }

    private fun requestScreenCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun openLoginDialog() {
        val serverUrl = currentServerUrl()
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D111A"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#171E2E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val tvTitle = TextView(this).apply {
            text = "Login Google lalu tunggu halaman utama muncul..."
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = Button(this).apply {
            text = "Tutup"
            setBackgroundColor(Color.parseColor("#10B981"))
            setTextColor(Color.parseColor("#052E16"))
            setTypeface(null, Typeface.BOLD)
            setOnClickListener {
                CookieManager.getInstance().flush()
                updateBadges()
                dialog.dismiss()
            }
        }
        topBar.addView(tvTitle)
        topBar.addView(btnClose)
        box.addView(topBar)

        val webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean = false

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null &&
                    url.startsWith(serverUrl) &&
                    !url.contains("__cookie_check") &&
                    !url.contains("applet-auth")
                ) {
                    cm.flush()
                    getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
                        .edit()
                        .putBoolean("serverLoggedIn", true)
                        .apply()
                    tvTitle.text = "Login berhasil! Tekan Tutup lalu tekan 3. MULAI."
                    updateBadges()
                }
            }
        }

        box.addView(webView)
        dialog.setContentView(box)
        dialog.setOnDismissListener {
            webView.destroy()
            updateBadges()
        }
        dialog.show()
        webView.loadUrl(serverUrl)
    }
}

class GapleAutoTapService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GapleAutoTapService? = null
            private set

        @Volatile
        var lastError: String = ""
            private set

        fun isReady(): Boolean = instance != null

        fun tap(x: Float, y: Float, durationMs: Long = 115L): Boolean {
            val svc = instance ?: run {
                lastError = "Layanan Aksesibilitas belum tersambung"
                return false
            }
            return svc.performTap(x, y, durationMs)
        }

        fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 260L): Boolean {
            val svc = instance ?: run {
                lastError = "Layanan Aksesibilitas belum tersambung"
                return false
            }
            return svc.performDrag(x1, y1, x2, y2, durationMs)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        lastError = ""
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No event monitoring required; service exists to dispatch tap gestures reliably.
    }

    override fun onInterrupt() {
        // Ignore interrupts
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun performTap(x: Float, y: Float, durationMs: Long = 115L): Boolean {
        val sx = x.coerceAtLeast(4f)
        val sy = y.coerceAtLeast(4f)
        val path = Path().apply { moveTo(sx, sy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(70L, 250L))
        return dispatchPathGesture(stroke, 1000L)
    }

    fun performDrag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
        val sx1 = x1.coerceAtLeast(4f)
        val sy1 = y1.coerceAtLeast(4f)
        val sx2 = x2.coerceAtLeast(4f)
        val sy2 = y2.coerceAtLeast(4f)
        val glideMs = durationMs.coerceIn(140L, 900L)
        val holdMs = 55L
        val holdPath = Path().apply {
            moveTo(sx1, sy1)
            lineTo(sx1, sy1 + 0.5f)
        }
        val dragPath = Path().apply {
            moveTo(sx1, sy1 + 0.5f)
            lineTo(sx2, sy2)
        }
        val latch = CountDownLatch(1)
        var ok = false
        val totalWaitMs = (holdMs + glideMs + 1100L).coerceAtLeast(1600L)
        val startBlock = Runnable {
            try {
                val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, holdMs, true)
                val holdGesture = GestureDescription.Builder().addStroke(holdStroke).build()
                val started = dispatchGesture(holdGesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        try {
                            val moveStroke = holdStroke.continueStroke(dragPath, 0L, glideMs, false)
                            val moveGesture = GestureDescription.Builder().addStroke(moveStroke).build()
                            val moveStarted = dispatchGesture(moveGesture, object : GestureResultCallback() {
                                override fun onCompleted(g2: GestureDescription?) {
                                    ok = true
                                    lastError = ""
                                    latch.countDown()
                                }

                                override fun onCancelled(g2: GestureDescription?) {
                                    ok = false
                                    lastError = "moveCancelled"
                                    latch.countDown()
                                }
                            }, mainHandler)
                            if (!moveStarted) {
                                lastError = "moveDispatch=false"
                                latch.countDown()
                            }
                        } catch (e: Exception) {
                            lastError = e.message ?: "moveException"
                            latch.countDown()
                        }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        ok = false
                        lastError = "holdCancelled"
                        latch.countDown()
                    }
                }, mainHandler)
                if (!started) {
                    lastError = "dispatchGesture=false"
                    latch.countDown()
                }
            } catch (e: Exception) {
                lastError = e.message ?: "dispatchException"
                latch.countDown()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            startBlock.run()
        } else {
            mainHandler.post(startBlock)
        }
        try {
            if (!latch.await(totalWaitMs, TimeUnit.MILLISECONDS)) {
                lastError = "timeout"
            }
        } catch (_: InterruptedException) {
        }
        if (!ok && (lastError == "holdCancelled" || lastError == "moveCancelled")) {
            val simplePath = Path().apply {
                moveTo(sx1, sy1)
                lineTo(sx2, sy2)
            }
            val simpleStroke = GestureDescription.StrokeDescription(simplePath, 0L, glideMs)
            return dispatchPathGesture(simpleStroke, (glideMs + 1000L).coerceAtLeast(1400L))
        }
        return ok
    }

    private fun dispatchPathGesture(stroke: GestureDescription.StrokeDescription, waitMs: Long): Boolean {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var ok = false
        val dispatchBlock = Runnable {
            try {
                val started = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        ok = true
                        lastError = ""
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        ok = false
                        lastError = "onCancelled"
                        latch.countDown()
                    }
                }, mainHandler)
                if (!started) {
                    lastError = "dispatchGesture=false"
                    latch.countDown()
                }
            } catch (e: Exception) {
                lastError = e.message ?: "dispatchException"
                latch.countDown()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatchBlock.run()
        } else {
            mainHandler.post(dispatchBlock)
        }
        try {
            if (!latch.await(waitMs, TimeUnit.MILLISECONDS)) {
                lastError = "timeout"
            }
        } catch (_: InterruptedException) {
        }
        return ok
    }
}

data class HandTile(
    val a: Int,
    val b: Int,
    val code: String,
    val rect: Rect,
    val playable: Boolean
)

data class TableTile(
    val a: Int,
    val b: Int,
    val code: String,
    val rect: Rect,
    val horizontal: Boolean,
    val tip1X: Int,
    val tip1Y: Int,
    val pip1: Int,
    val tip2X: Int,
    val tip2Y: Int,
    val pip2: Int
)

data class GapleFrameState(
    val hand: List<HandTile>,
    val isMyTurn: Boolean,
    val hasTimerBar: Boolean,
    val tableTiles: List<TableTile>,
    val topEndPip: Int?,
    val bottomEndPip: Int?,
    val topEndPos: Pair<Int, Int>?,
    val bottomEndPos: Pair<Int, Int>?,
    val topDropPos: Pair<Int, Int>?,
    val bottomDropPos: Pair<Int, Int>?
)

object LocalGapleReader {

    private fun canonicalCode(p1: Int, p2: Int): String {
        val a = min(p1, p2).coerceIn(0, 6)
        val b = max(p1, p2).coerceIn(0, 6)
        return "$a-$b"
    }

    private fun isCardPixel(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        if (max(r, max(g, b)) < 62) return false
        if (g > r + 10 && b >= r && max(r, max(g, b)) < 210) return false
        if (g > r + 15) return false
        return true
    }

    private fun isRedPipPixel(p: Int, bgLum: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return if (bgLum >= 160) {
            r > 135 && (r - g) > 42 && (r - b) > 36
        } else {
            r > 55 && (r - g) > 22 && (r - b) > 20
        }
    }

    private fun readHalfPip(pixels: IntArray, w: Int, h: Int, x0: Int, x1: Int, y0: Int, y1: Int): Pair<Int, Int> {
        val lx0 = x0.coerceIn(0, w - 1)
        val lx1 = x1.coerceIn(lx0, w - 1)
        val ly0 = y0.coerceIn(0, h - 1)
        val ly1 = y1.coerceIn(ly0, h - 1)
        if (lx1 - lx0 < 8 || ly1 - ly0 < 8) return 0 to 240

        val ix0 = min(lx1, lx0 + 2)
        val ix1 = max(ix0, lx1 - 2)
        val iy0 = min(ly1, ly0 + 2)
        val iy1 = max(iy0, ly1 - 2)

        val lums = ArrayList<Int>(48)
        for (x in listOf(min(ix1, ix0 + 1), (ix0 + ix1) / 2, max(ix0, ix1 - 1))) {
            var y = iy0 + 1
            while (y <= iy1) {
                val p = pixels[y * w + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (abs(r - g) < 30 && abs(g - b) < 30) {
                    lums.add((r + g + b) / 3)
                }
                y += 3
            }
        }
        if (lums.isEmpty()) {
            var y = iy0 + 2
            while (y <= iy1) {
                val p = pixels[y * w + min(ix1, ix0 + 2)]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                lums.add((r + g + b) / 3)
                y += 4
            }
        }
        val bgLum = if (lums.isNotEmpty()) lums.sorted()[lums.size / 2] else 230

        val gw = ix1 - ix0 + 1
        val gh = iy1 - iy0 + 1
        val vis = BooleanArray(gw * gh)
        val qx = IntArray(gw * gh)
        val qy = IntArray(gw * gh)
        var totR = 0
        var blobCount = 0
        var maxBlobW = 0
        var maxBlobH = 0
        var firstBlobCx = 0f
        var firstBlobCy = 0f

        for (y in iy0..iy1) {
            val rowOff = y * w
            for (x in ix0..ix1) {
                if (!isRedPipPixel(pixels[rowOff + x], bgLum)) continue
                totR += 1
                val gi = (y - iy0) * gw + (x - ix0)
                if (vis[gi]) continue

                vis[gi] = true
                var head = 0
                var tail = 0
                qx[tail] = x
                qy[tail] = y
                tail++

                var minX = x
                var maxX = x
                var minY = y
                var maxY = y

                while (head < tail) {
                    val cx = qx[head]
                    val cy = qy[head]
                    head++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    for (d in 0 until 4) {
                        val nx = when (d) { 0 -> cx + 1; 1 -> cx - 1; else -> cx }
                        val ny = when (d) { 2 -> cy + 1; 3 -> cy - 1; else -> cy }
                        if (nx in ix0..ix1 && ny in iy0..iy1) {
                            val ngi = (ny - iy0) * gw + (nx - ix0)
                            if (!vis[ngi] && isRedPipPixel(pixels[ny * w + nx], bgLum)) {
                                vis[ngi] = true
                                qx[tail] = nx
                                qy[tail] = ny
                                tail++
                            }
                        }
                    }
                }

                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                val isDivFrag = (bw >= gw * 0.72f && bh <= 4) || (bh >= gh * 0.72f && bw <= 4)
                if (tail >= 4 && !isDivFrag) {
                    blobCount += 1
                    if (bw > maxBlobW) maxBlobW = bw
                    if (bh > maxBlobH) maxBlobH = bh
                    if (blobCount == 1) {
                        firstBlobCx = (minX + maxX) * 0.5f
                        firstBlobCy = (minY + maxY) * 0.5f
                    }
                }
            }
        }

        if (totR <= max(4, (gw * gh * 0.012f).toInt()) || blobCount == 0) {
            return 0 to bgLum
        }
        if (blobCount == 1 && maxBlobW <= gw * 0.68f && maxBlobH <= gh * 0.68f) {
            val midX = ix0 + gw * 0.5f
            val midY = iy0 + gh * 0.5f
            if (abs(firstBlobCx - midX) <= gw * 0.24f && abs(firstBlobCy - midY) <= gh * 0.24f) {
                return 1 to bgLum
            }
        }
        if (blobCount in 2..6 && maxBlobW <= gw * 0.44f && maxBlobH <= gh * 0.44f) {
            return blobCount to bgLum
        }

        fun zoneRed(fx: Float, fy: Float, rf: Float = 0.09f): Boolean {
            val px = ix0 + (gw * fx).toInt()
            val py = iy0 + (gh * fy).toInt()
            val rx = max(2, (gw * rf).toInt())
            val ry = max(2, (gh * rf).toInt())
            var rc = 0
            var tc = 0
            for (yy in max(iy0, py - ry)..min(iy1, py + ry)) {
                val rowOff = yy * w
                for (xx in max(ix0, px - rx)..min(ix1, px + rx)) {
                    tc += 1
                    if (isRedPipPixel(pixels[rowOff + xx], bgLum)) rc += 1
                }
            }
            return tc > 0 && (rc.toFloat() / tc) >= 0.32f
        }

        val mc = zoneRed(0.50f, 0.50f, 0.065f)
        val ml = zoneRed(0.24f, 0.50f, 0.085f)
        val mr = zoneRed(0.76f, 0.50f, 0.085f)
        val tcZ = zoneRed(0.50f, 0.25f, 0.085f)
        val bcZ = zoneRed(0.50f, 0.75f, 0.085f)
        val tl = zoneRed(0.25f, 0.25f, 0.105f)
        val tr = zoneRed(0.75f, 0.25f, 0.105f)
        val bl = zoneRed(0.25f, 0.75f, 0.105f)
        val br = zoneRed(0.75f, 0.75f, 0.105f)

        val pips = when {
            !mc && ((ml && mr) || (tcZ && bcZ)) && tl && tr && bl && br -> 6
            mc && tl && tr && bl && br && !ml && !mr -> 5
            !mc && tl && tr && bl && br && !ml && !mr -> 4
            mc && ((tr && bl && !tl && !br) || (tl && br && !tr && !bl)) -> 3
            !mc && ((tr && bl && !tl && !br) || (tl && br && !tr && !bl)) -> 2
            mc && !tl && !tr && !bl && !br -> 1
            else -> blobCount.coerceIn(1, 6)
        }
        return pips to bgLum
    }

    private fun detectBottomTurnTimer(pixels: IntArray, w: Int, h: Int, handBotY: Int?): Boolean {
        val isLandscape = w > h
        val ref = min(w, h)
        val baseY0 = (h * (if (isLandscape) 0.75f else 0.79f)).toInt()
        val y0 = (if (!isLandscape && handBotY != null) max(baseY0, handBotY + 2) else baseY0).coerceIn(0, h - 1)
        val y1 = (h * (if (isLandscape) 0.985f else 0.965f)).toInt().coerceIn(y0, h - 1)
        val x0 = (w * (if (isLandscape) 0.50f else 0.25f)).toInt().coerceIn(0, w - 1)
        val x1 = (w * (if (isLandscape) 0.92f else 0.75f)).toInt().coerceIn(x0, w - 1)
        val minRun = max(10, (ref * 0.018f).toInt())
        var barRows = 0

        for (y in y0..y1) {
            val rowOff = y * w
            var run = 0
            var maxRun = 0
            for (x in x0..x1) {
                val p = pixels[rowOff + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val isBar = (g > 130 && g > b + 52 && r < g + 35) || (r > 180 && g > 70 && b < 90)
                if (isBar) {
                    run += 1
                    if (run > maxRun) maxRun = run
                } else {
                    run = 0
                }
            }
            if (maxRun >= minRun) {
                barRows += 1
                if (barRows >= 2) return true
            }
        }
        return false
    }

    private fun detectHand(pixels: IntArray, w: Int, h: Int): List<HandTile> {
        val isLandscape = w > h
        val ref = min(w, h)
        val yStart = (h * (if (isLandscape) 0.72f else 0.66f)).toInt().coerceIn(0, h - 1)
        val yEnd = (h * (if (isLandscape) 0.985f else 0.885f)).toInt().coerceIn(yStart, h - 1)
        val xScan0 = (w * (if (isLandscape) 0.22f else 0.08f)).toInt().coerceIn(0, w - 1)
        val xScan1 = (w * (if (isLandscape) 0.72f else 0.92f)).toInt().coerceIn(xScan0, w - 1)
        val rowThresh = max(10, (ref * 0.032f).toInt())
        val minBandH = max(22, (h * (if (isLandscape) 0.06f else 0.04f)).toInt())

        var bestBandStart = -1
        var bestBandEnd = -1
        var curStart = -1
        for (y in yStart..yEnd) {
            val rowOff = y * w
            var hits = 0
            var x = xScan0
            while (x <= xScan1) {
                if (isCardPixel(pixels[rowOff + x])) hits += 1
                x += 3
            }
            if (hits >= rowThresh) {
                if (curStart == -1) curStart = y
            } else if (curStart != -1) {
                if (y - 1 - curStart >= minBandH && (y - 1 - curStart) > (bestBandEnd - bestBandStart)) {
                    bestBandStart = curStart
                    bestBandEnd = y - 1
                }
                curStart = -1
            }
        }
        if (curStart != -1 && (yEnd - curStart >= minBandH) && (yEnd - curStart) > (bestBandEnd - bestBandStart)) {
            bestBandStart = curStart
            bestBandEnd = yEnd
        }
        if (bestBandStart == -1) return emptyList()

        val bandH = bestBandEnd - bestBandStart
        val scanY0 = bestBandStart + bandH / 5
        val scanY1 = bestBandEnd - bandH / 5
        val segs = ArrayList<Pair<Int, Int>>()
        var inSeg = false
        var sx = 0
        val segX0 = (w * (if (isLandscape) 0.22f else 0.04f)).toInt().coerceIn(0, w - 1)
        val segX1 = (w * (if (isLandscape) 0.72f else 0.96f)).toInt().coerceIn(segX0, w - 1)
        val minCardW = max(16, (ref * 0.040f).toInt())
        val maxCardW = (ref * 0.155f).toInt()

        fun addSegment(segStart: Int, segEnd: Int) {
            val cw = segEnd - segStart + 1
            if (cw in minCardW..maxCardW) {
                segs.add(segStart to segEnd)
            } else if (cw > maxCardW && cw <= (maxCardW * 2.15f).toInt()) {
                val midLo = segStart + (cw * 0.38f).toInt()
                val midHi = segStart + (cw * 0.62f).toInt()
                var bestSplit = segStart + cw / 2
                var bestLum = Int.MAX_VALUE
                for (mx in midLo..midHi) {
                    var colLum = 0
                    var yy = scanY0
                    while (yy <= scanY1) {
                        val p = pixels[yy * w + mx]
                        colLum += ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)
                        yy += 3
                    }
                    if (colLum < bestLum) {
                        bestLum = colLum
                        bestSplit = mx
                    }
                }
                val w1 = bestSplit - segStart
                val w2 = segEnd - bestSplit
                if (w1 >= minCardW && w2 >= minCardW) {
                    segs.add(segStart to (bestSplit - 1))
                    segs.add((bestSplit + 1) to segEnd)
                }
            }
        }

        for (x in segX0..segX1) {
            var hits = 0
            var tot = 0
            var y = scanY0
            while (y <= scanY1) {
                tot += 1
                if (isCardPixel(pixels[y * w + x])) hits += 1
                y += 2
            }
            if (tot > 0 && hits >= tot * 0.65f) {
                if (!inSeg) {
                    inSeg = true
                    sx = x
                }
            } else if (inSeg) {
                inSeg = false
                addSegment(sx, x - 1)
            }
        }
        if (inSeg) {
            addSegment(sx, segX1)
        }
        if (segs.isEmpty() || segs.size > 7) return emptyList()

        val y0List = ArrayList<Int>(segs.size)
        val y1List = ArrayList<Int>(segs.size)
        val widths = ArrayList<Int>(segs.size)
        val topSearch = max(0, bestBandStart - 15)
        val botSearch = min(h - 1, bestBandEnd + 15)

        for ((x0, x1) in segs) {
            val sampleX = min(x1, x0 + 4)
            var fy0 = -1
            var fy1 = -1
            for (y in topSearch..botSearch) {
                if (isCardPixel(pixels[y * w + sampleX])) {
                    if (fy0 == -1) fy0 = y
                    fy1 = y
                }
            }
            if (fy0 != -1 && fy1 - fy0 >= minBandH) {
                y0List.add(fy0)
                y1List.add(fy1)
                widths.add(x1 - x0 + 1)
            }
        }
        if (y0List.isEmpty()) return emptyList()

        val medY0 = y0List.sorted()[y0List.size / 2]
        val medW = widths.sorted()[widths.size / 2]
        val rawMedY1 = y1List.sorted()[y1List.size / 2]
        val medY1 = min(rawMedY1, medY0 + (medW * 1.98f).toInt()).coerceAtLeast(medY0 + minBandH)

        val out = ArrayList<HandTile>(segs.size)
        for ((x0, x1) in segs) {
            val divSearch0 = medY0 + ((medY1 - medY0) * 0.42f).toInt()
            val divSearch1 = medY0 + ((medY1 - medY0) * 0.58f).toInt()
            var bestDivY = (medY0 + medY1) / 2
            var bestDivR = -1
            for (y in divSearch0..divSearch1) {
                val rowOff = y * w
                var rc = 0
                var x = x0 + 4
                while (x <= x1 - 4) {
                    val p = pixels[rowOff + x]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    if (r > g + 22 && r > b + 20) rc += 1
                    x += 2
                }
                if (rc > bestDivR) {
                    bestDivR = rc
                    bestDivY = y
                }
            }

            val (p1, bg1) = readHalfPip(pixels, w, h, x0, x1, medY0, bestDivY - 2)
            val (p2, bg2) = readHalfPip(pixels, w, h, x0, x1, bestDivY + 3, medY1)
            val playable = ((bg1 + bg2) / 2) >= 160
            out.add(
                HandTile(
                    a = p1,
                    b = p2,
                    code = canonicalCode(p1, p2),
                    rect = Rect(x0, medY0, x1, medY1),
                    playable = playable
                )
            )
        }
        return out
    }

    private fun isTableCardFacePx(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        if (r >= 182 && g >= 182 && b >= 182 && (max(r, max(g, b)) - min(r, min(g, b))) <= 52) {
            return true
        }
        if (r >= 125 && (r - g) >= 24 && (r - b) >= 16) {
            return true
        }
        return false
    }

    private fun isTableDividerPx(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        if (r >= 135 && (r - g) >= 24 && (r - b) >= 16 && g <= 212) return true
        if (r >= 170 && g <= 205 && (r - g) >= 12 && (r - b) >= 7) return true
        return false
    }

    private fun detectTableTiles(pixels: IntArray, w: Int, h: Int, handTopY: Int?): List<TableTile> {
        val isLandscape = w > h
        val ref = min(w, h)
        val fx0 = (w * (if (isLandscape) 0.18f else 0.17f)).toInt().coerceIn(0, w - 1)
        val fx1 = (w * (if (isLandscape) 0.82f else 0.83f)).toInt().coerceIn(fx0, w - 1)
        val fy0 = (h * (if (isLandscape) 0.13f else 0.155f)).toInt().coerceIn(0, h - 1)
        val defaultFy1 = (h * (if (isLandscape) 0.74f else 0.76f)).toInt()
        val handCap = if (handTopY != null) (handTopY - 8).coerceAtLeast(fy0 + 20) else defaultFy1
        val fy1 = min(defaultFy1, handCap).coerceIn(fy0, h - 1)

        val expectedHalf = max(14, (ref * (if (isLandscape) 0.046f else 0.042f)).toInt())
        val minLineLen = max(12, (expectedHalf * 0.50f).toInt())
        val maxLineLen = (expectedHalf * 1.55f).toInt()
        val maxWalk = (expectedHalf * 1.40f).toInt()
        val s1 = max(5, expectedHalf / 4)
        val s2 = max(10, expectedHalf / 2)
        val candidates = ArrayList<Pair<Int, TableTile>>()

        // 1. Horizontal divider lines -> Vertical tiles
        for (y in fy0..fy1) {
            val rowOff = y * w
            var x = fx0
            while (x <= fx1) {
                if (isTableDividerPx(pixels[rowOff + x])) {
                    val sx = x
                    while (x <= fx1 && isTableDividerPx(pixels[rowOff + x])) x++
                    val len = x - sx
                    if (len in minLineLen..maxLineLen) {
                        val cx = (sx + x - 1) / 2
                        val thickBlock =
                            y - 4 >= 0 && isTableDividerPx(pixels[(y - 4) * w + cx]) &&
                                y + 4 < h && isTableDividerPx(pixels[(y + 4) * w + cx])
                        if (!thickBlock) {
                            val aboveOk = y - s2 >= 0 &&
                                isTableCardFacePx(pixels[(y - s1) * w + cx]) &&
                                isTableCardFacePx(pixels[(y - s2) * w + cx])
                            val belowOk = y + s2 < h &&
                                isTableCardFacePx(pixels[(y + s1) * w + cx]) &&
                                isTableCardFacePx(pixels[(y + s2) * w + cx])
                            if (aboveOk && belowOk) {
                                val wSpan = (expectedHalf * 0.85f).toInt()
                                var w0 = cx - 1
                                while (w0 > max(0, cx - wSpan) && isTableCardFacePx(pixels[(y - s1) * w + w0])) w0--
                                var w1 = cx + 1
                                while (w1 < min(w - 1, cx + wSpan) && isTableCardFacePx(pixels[(y - s1) * w + w1])) w1++
                                var w0b = cx - 1
                                while (w0b > max(0, cx - wSpan) && isTableCardFacePx(pixels[(y + s1) * w + w0b])) w0b--
                                var w1b = cx + 1
                                while (w1b < min(w - 1, cx + wSpan) && isTableCardFacePx(pixels[(y + s1) * w + w1b])) w1b++

                                val rx0 = min(w0, w0b).coerceIn(0, w - 1)
                                val rx1 = max(w1, w1b).coerceIn(rx0, w - 1)
                                val rcx = (rx0 + rx1) / 2

                                var ry0 = y - 1
                                while (ry0 > max(0, y - maxWalk) && isTableCardFacePx(pixels[ry0 * w + rcx])) ry0--
                                var ry1 = y + 1
                                while (ry1 < min(h - 1, y + maxWalk) && isTableCardFacePx(pixels[ry1 * w + rcx])) ry1++

                                val topH = y - ry0
                                val botH = ry1 - y
                                val cardW = rx1 - rx0
                                if (topH >= (expectedHalf * 0.50f).toInt() &&
                                    botH >= (expectedHalf * 0.50f).toInt() &&
                                    cardW >= (expectedHalf * 0.62f).toInt() &&
                                    (topH + botH) >= (cardW * 1.32f).toInt()
                                ) {
                                    val (p1, bg1) = readHalfPip(pixels, w, h, rx0, rx1, ry0, y - 2)
                                    val (p2, bg2) = readHalfPip(pixels, w, h, rx0, rx1, y + 2, ry1)
                                    if (bg1 >= 165 && bg2 >= 165) {
                                        val dp = pixels[rowOff + cx]
                                        val dr = (dp shr 16) and 0xFF
                                        val dg = (dp shr 8) and 0xFF
                                        val strength = (dr - dg) * 3 + len - abs(topH - botH) * 4
                                        candidates.add(
                                            strength to TableTile(
                                                a = p1,
                                                b = p2,
                                                code = canonicalCode(p1, p2),
                                                rect = Rect(rx0, ry0, rx1, ry1),
                                                horizontal = false,
                                                tip1X = rcx,
                                                tip1Y = ry0 + topH / 2,
                                                pip1 = p1,
                                                tip2X = rcx,
                                                tip2Y = ry1 - botH / 2,
                                                pip2 = p2
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    x++
                }
            }
        }

        // 2. Vertical divider lines -> Horizontal tiles
        for (x in fx0..fx1) {
            var y = fy0
            while (y <= fy1) {
                if (isTableDividerPx(pixels[y * w + x])) {
                    val sy = y
                    while (y <= fy1 && isTableDividerPx(pixels[y * w + x])) y++
                    val len = y - sy
                    if (len in minLineLen..maxLineLen) {
                        val cy = (sy + y - 1) / 2
                        val thickBlock =
                            x - 4 >= 0 && isTableDividerPx(pixels[cy * w + (x - 4)]) &&
                                x + 4 < w && isTableDividerPx(pixels[cy * w + (x + 4)])
                        if (!thickBlock) {
                            val leftOk = x - s2 >= 0 &&
                                isTableCardFacePx(pixels[cy * w + (x - s1)]) &&
                                isTableCardFacePx(pixels[cy * w + (x - s2)])
                            val rightOk = x + s2 < w &&
                                isTableCardFacePx(pixels[cy * w + (x + s1)]) &&
                                isTableCardFacePx(pixels[cy * w + (x + s2)])
                            if (leftOk && rightOk) {
                                val endOffset = (expectedHalf * 0.55f).toInt()
                                val sxL = (x - endOffset).coerceAtLeast(0)
                                val sxR = (x + endOffset).coerceAtMost(w - 1)
                                val hSpan = (expectedHalf * 0.80f).toInt()

                                var h0 = cy - 1
                                while (h0 > max(0, cy - hSpan) && isTableCardFacePx(pixels[h0 * w + sxL])) h0--
                                var h1 = cy + 1
                                while (h1 < min(h - 1, cy + hSpan) && isTableCardFacePx(pixels[h1 * w + sxL])) h1++
                                var h0b = cy - 1
                                while (h0b > max(0, cy - hSpan) && isTableCardFacePx(pixels[h0b * w + sxR])) h0b--
                                var h1b = cy + 1
                                while (h1b < min(h - 1, cy + hSpan) && isTableCardFacePx(pixels[h1b * w + sxR])) h1b++

                                val ry0 = min(h0, h0b).coerceIn(0, h - 1)
                                val ry1 = max(h1, h1b).coerceIn(ry0, h - 1)
                                val rcy = (ry0 + ry1) / 2

                                var rx0 = x - 1
                                while (rx0 > max(0, x - maxWalk) && isTableCardFacePx(pixels[rcy * w + rx0])) rx0--
                                var rx1 = x + 1
                                while (rx1 < min(w - 1, x + maxWalk) && isTableCardFacePx(pixels[rcy * w + rx1])) rx1++

                                val leftW = x - rx0
                                val rightW = rx1 - x
                                val cardH = ry1 - ry0
                                if (leftW >= (expectedHalf * 0.50f).toInt() &&
                                    rightW >= (expectedHalf * 0.50f).toInt() &&
                                    cardH >= (expectedHalf * 0.62f).toInt() &&
                                    (leftW + rightW) >= (cardH * 1.32f).toInt()
                                ) {
                                    val (p1, bg1) = readHalfPip(pixels, w, h, rx0, x - 2, ry0, ry1)
                                    val (p2, bg2) = readHalfPip(pixels, w, h, x + 2, rx1, ry0, ry1)
                                    if (bg1 >= 165 && bg2 >= 165) {
                                        val dp = pixels[cy * w + x]
                                        val dr = (dp shr 16) and 0xFF
                                        val dg = (dp shr 8) and 0xFF
                                        val strength = (dr - dg) * 3 + len - abs(leftW - rightW) * 4
                                        candidates.add(
                                            strength to TableTile(
                                                a = p1,
                                                b = p2,
                                                code = canonicalCode(p1, p2),
                                                rect = Rect(rx0, ry0, rx1, ry1),
                                                horizontal = true,
                                                tip1X = rx0 + leftW / 2,
                                                tip1Y = rcy,
                                                pip1 = p1,
                                                tip2X = rx1 - rightW / 2,
                                                tip2Y = rcy,
                                                pip2 = p2
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    y++
                }
            }
        }

        // Non-maximum suppression: strongest divider wins within expectedHalf * 0.85
        candidates.sortByDescending { it.first }
        val minSep = (expectedHalf * 0.85f).toInt()
        val picked = ArrayList<TableTile>(candidates.size)
        for ((_, tile) in candidates) {
            val overlaps = picked.any { ex ->
                abs(ex.rect.centerX() - tile.rect.centerX()) < minSep &&
                    abs(ex.rect.centerY() - tile.rect.centerY()) < minSep
            }
            if (!overlaps) picked.add(tile)
        }

        // Deduplicate by tile code
        val unique = LinkedHashMap<String, TableTile>()
        for (t in picked) {
            if (!unique.containsKey(t.code)) unique[t.code] = t
        }
        return unique.values.toList()
    }

    private fun inferOpenEnds(
        tableTiles: List<TableTile>,
        hand: List<HandTile>,
        isMyTurn: Boolean,
        w: Int,
        h: Int
    ): QuadEnds {
        if (tableTiles.isEmpty()) return QuadEnds(null, null, null, null, null, null)
        if (tableTiles.size == 1) {
            val t = tableTiles[0]
            return buildQuadEnds(
                Triple(t.tip1X, t.tip1Y, t.pip1),
                Triple(t.tip2X, t.tip2Y, t.pip2),
                tableTiles,
                Array(1) { HashSet() },
                w,
                h
            )
        }

        val linkDist = max(24f, min(w, 1080) * 0.095f)
        val dblDist = max(28f, min(w, 1080) * 0.105f)
        val n = tableTiles.size
        val adj = Array(n) { HashSet<Int>() }
        val openTips = ArrayList<Triple<Int, Int, Int>>() // x, y, pip

        for (i in 0 until n) {
            val t = tableTiles[i]
            val isDouble = t.a == t.b
            if (isDouble) {
                var neighborCount = 0
                val cx = t.rect.centerX()
                val cy = t.rect.centerY()
                for (j in 0 until n) {
                    if (i == j) continue
                    val o = tableTiles[j]
                    val sharesPip = (o.a == t.a || o.b == t.a)
                    val d1 = hypot((cx - o.tip1X).toDouble(), (cy - o.tip1Y).toDouble())
                    val d2 = hypot((cx - o.tip2X).toDouble(), (cy - o.tip2Y).toDouble())
                    val dc = hypot((cx - o.rect.centerX()).toDouble(), (cy - o.rect.centerY()).toDouble())
                    if (min(d1, min(d2, dc)) <= dblDist && (sharesPip || min(d1, d2) <= linkDist * 0.78f)) {
                        neighborCount++
                        adj[i].add(j)
                        adj[j].add(i)
                    }
                }
                if (neighborCount <= 1) {
                    openTips.add(Triple(cx, cy, t.a))
                    if (neighborCount == 0) openTips.add(Triple(cx, cy, t.a))
                }
            } else {
                var adj1 = false
                var adj2 = false
                for (j in 0 until n) {
                    if (i == j) continue
                    val o = tableTiles[j]
                    val oIsDbl = o.a == o.b

                    val d1a = hypot((t.tip1X - o.tip1X).toDouble(), (t.tip1Y - o.tip1Y).toDouble())
                    val d1b = hypot((t.tip1X - o.tip2X).toDouble(), (t.tip1Y - o.tip2Y).toDouble())
                    val d1c = if (oIsDbl) hypot((t.tip1X - o.rect.centerX()).toDouble(), (t.tip1Y - o.rect.centerY()).toDouble()) else Double.MAX_VALUE
                    val minD1 = min(d1a, min(d1b, d1c))
                    val match1 = (o.a == t.pip1 || o.b == t.pip1)
                    if (minD1 <= linkDist && (match1 || minD1 <= linkDist * 0.65f)) {
                        adj1 = true
                        adj[i].add(j)
                        adj[j].add(i)
                    }

                    val d2a = hypot((t.tip2X - o.tip1X).toDouble(), (t.tip2Y - o.tip1Y).toDouble())
                    val d2b = hypot((t.tip2X - o.tip2X).toDouble(), (t.tip2Y - o.tip2Y).toDouble())
                    val d2c = if (oIsDbl) hypot((t.tip2X - o.rect.centerX()).toDouble(), (t.tip2Y - o.rect.centerY()).toDouble()) else Double.MAX_VALUE
                    val minD2 = min(d2a, min(d2b, d2c))
                    val match2 = (o.a == t.pip2 || o.b == t.pip2)
                    if (minD2 <= linkDist && (match2 || minD2 <= linkDist * 0.65f)) {
                        adj2 = true
                        adj[i].add(j)
                        adj[j].add(i)
                    }
                }
                if (!adj1) openTips.add(Triple(t.tip1X, t.tip1Y, t.pip1))
                if (!adj2) openTips.add(Triple(t.tip2X, t.tip2Y, t.pip2))
            }
        }

        // If our turn & playable/dimmed cards are known, find exact matching endpoint pair first when >2 openTips
        if (isMyTurn && hand.isNotEmpty() && openTips.size >= 2) {
            val playable = hand.filter { it.playable }
            val dimmed = hand.filter { !it.playable }
            var bestPair: Pair<Triple<Int, Int, Int>, Triple<Int, Int, Int>>? = null
            var bestSpan = -1.0
            for (i in openTips.indices) {
                for (j in (i + 1) until openTips.size) {
                    val a = openTips[i].third
                    val b = openTips[j].third
                    val ok = playable.all { it.a == a || it.b == a || it.a == b || it.b == b } &&
                        dimmed.none { it.a == a || it.b == a || it.a == b || it.b == b }
                    if (ok) {
                        val span = hypot((openTips[i].first - openTips[j].first).toDouble(), (openTips[i].second - openTips[j].second).toDouble())
                        if (span > bestSpan) {
                            bestSpan = span
                            bestPair = openTips[i] to openTips[j]
                        }
                    }
                }
            }
            if (bestPair != null) {
                val (pA, pB) = if (bestPair.first.second <= bestPair.second.second) bestPair.first to bestPair.second else bestPair.second to bestPair.first
                return buildQuadEnds(pA, pB, tableTiles, adj, w, h)
            }
        }

        if (openTips.size == 2) {
            openTips.sortBy { it.second }
            val topTip = openTips[0]
            val botTip = openTips[1]
            return buildQuadEnds(topTip, botTip, tableTiles, adj, w, h)
        }

        if (openTips.size > 2) {
            // Find the two tips in openTips belonging to the largest connected snake chain (or farthest apart)
            val compId = IntArray(n) { -1 }
            val compSizes = HashMap<Int, Int>()
            var cid = 0
            for (i in 0 until n) {
                if (compId[i] != -1) continue
                val q = ArrayDeque<Int>()
                q.add(i)
                compId[i] = cid
                var cnt = 0
                while (q.isNotEmpty()) {
                    val cur = q.removeFirst()
                    cnt++
                    for (nxt in adj[cur]) {
                        if (compId[nxt] == -1) {
                            compId[nxt] = cid
                            q.add(nxt)
                        }
                    }
                }
                compSizes[cid] = cnt
                cid++
            }
            val mainComp = compSizes.maxByOrNull { it.value }?.key ?: 0
            val mainTips = openTips.filter { tip ->
                val ownerIdx = tableTiles.indexOfFirst { t ->
                    (t.tip1X == tip.first && t.tip1Y == tip.second) ||
                        (t.tip2X == tip.first && t.tip2Y == tip.second) ||
                        (t.rect.centerX() == tip.first && t.rect.centerY() == tip.second)
                }
                ownerIdx >= 0 && compId[ownerIdx] == mainComp
            }
            val pool = if (mainTips.size >= 2) mainTips else openTips
            val sortedPool = pool.sortedWith(compareBy({ it.second }, { it.first }))
            val topTip = sortedPool.first()
            val botTip = sortedPool.last()
            return buildQuadEnds(topTip, botTip, tableTiles, adj, w, h)
        }

        // Fallback when graph has a cycle or <2 open tips
        val sorted = tableTiles.sortedBy { it.rect.centerY() }
        val topT = sorted.first()
        val botT = sorted.last()
        return buildQuadEnds(
            Triple(topT.tip1X, topT.tip1Y, topT.pip1),
            Triple(botT.tip2X, botT.tip2Y, botT.pip2),
            tableTiles,
            adj,
            w,
            h
        )
    }

    private fun outwardDropForTip(
        tip: Triple<Int, Int, Int>,
        tableTiles: List<TableTile>,
        adj: Array<HashSet<Int>>,
        isTopFallback: Boolean,
        w: Int,
        h: Int
    ): Pair<Int, Int> {
        val tx = tip.first
        val ty = tip.second
        val ownerIdx = tableTiles.indexOfFirst { t ->
            (t.tip1X == tx && t.tip1Y == ty) ||
                (t.tip2X == tx && t.tip2Y == ty) ||
                (t.rect.centerX() == tx && t.rect.centerY() == ty)
        }
        val maxY = (h * 0.67f).toInt()
        val minY = (h * 0.13f).toInt()
        val minX = (w * 0.14f).toInt()
        val maxX = (w * 0.86f).toInt()

        if (ownerIdx >= 0) {
            val t = tableTiles[ownerIdx]
            var dx = 0f
            var dy = 0f
            if (t.a != t.b) {
                val d1 = abs(t.tip1X - tx) + abs(t.tip1Y - ty)
                val d2 = abs(t.tip2X - tx) + abs(t.tip2Y - ty)
                if (d1 <= d2) {
                    dx = (t.tip1X - t.tip2X).toFloat()
                    dy = (t.tip1Y - t.tip2Y).toFloat()
                } else {
                    dx = (t.tip2X - t.tip1X).toFloat()
                    dy = (t.tip2Y - t.tip1Y).toFloat()
                }
            } else {
                val nbIdx = adj.getOrNull(ownerIdx)?.firstOrNull()
                if (nbIdx != null) {
                    val nb = tableTiles[nbIdx]
                    dx = (tx - nb.rect.centerX()).toFloat()
                    dy = (ty - nb.rect.centerY()).toFloat()
                }
            }
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (len >= 6f) {
                val ux = dx / len
                val uy = dy / len
                val step = max(t.rect.width(), t.rect.height()).toFloat() * 0.80f
                val dirs = arrayOf(
                    ux to uy,
                    -uy to ux,
                    uy to -ux
                )
                var bestPt: Pair<Int, Int>? = null
                var bestClearance = -1.0
                for ((idxDir, dir) in dirs.withIndex()) {
                    val cx = (tx + dir.first * step).toInt().coerceIn(minX, maxX)
                    val cy = (ty + dir.second * step).toInt().coerceIn(minY, maxY)
                    // Ensure the candidate moved away from tip instead of slamming onto screen edge
                    val travel = hypot((cx - tx).toDouble(), (cy - ty).toDouble())
                    if (travel < step * 0.35 && idxDir > 0) continue
                    var minClear = Double.MAX_VALUE
                    for (j in tableTiles.indices) {
                        if (j == ownerIdx) continue
                        val r = tableTiles[j].rect
                        val d = hypot((cx - r.centerX()).toDouble(), (cy - r.centerY()).toDouble())
                        if (d < minClear) minClear = d
                    }
                    // Prefer straight-out direction when clearly open; turn perpendicular only if blocked
                    val weighted = if (idxDir == 0) {
                        if (minClear >= step * 0.88) return cx to cy
                        minClear + 6.0
                    } else {
                        minClear
                    }
                    if (weighted > bestClearance) {
                        bestClearance = weighted
                        bestPt = cx to cy
                    }
                }
                if (bestPt != null) return bestPt
            }
        }
        val defaultDy = (h * (if (isTopFallback) -0.045f else 0.045f)).toInt()
        return tx.coerceIn(minX, maxX) to (ty + defaultDy).coerceIn(minY, maxY)
    }

    private fun buildQuadEnds(
        topTip: Triple<Int, Int, Int>,
        botTip: Triple<Int, Int, Int>,
        tableTiles: List<TableTile>,
        adj: Array<HashSet<Int>>,
        w: Int,
        h: Int
    ): QuadEnds {
        val topDrop = outwardDropForTip(topTip, tableTiles, adj, true, w, h)
        val botDrop = outwardDropForTip(botTip, tableTiles, adj, false, w, h)
        return QuadEnds(
            topPip = topTip.third,
            bottomPip = botTip.third,
            topPos = topTip.first to topTip.second,
            bottomPos = botTip.first to botTip.second,
            topDropPos = topDrop,
            bottomDropPos = botDrop
        )
    }

    private data class QuadEnds(
        val topPip: Int?,
        val bottomPip: Int?,
        val topPos: Pair<Int, Int>?,
        val bottomPos: Pair<Int, Int>?,
        val topDropPos: Pair<Int, Int>?,
        val bottomDropPos: Pair<Int, Int>?
    )

    fun detectBlueSlots(bmp: Bitmap, handTopY: Int? = null): List<Rect> {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        val isLandscape = w > h
        val x0 = (w * (if (isLandscape) 0.16f else 0.10f)).toInt().coerceIn(0, w - 1)
        val x1 = (w * (if (isLandscape) 0.84f else 0.90f)).toInt().coerceIn(x0, w - 1)
        val y0 = (h * (if (isLandscape) 0.11f else 0.12f)).toInt().coerceIn(0, h - 1)
        val baseY1 = (h * (if (isLandscape) 0.77f else 0.78f)).toInt()
        val y1 = (if (handTopY != null) min(baseY1, handTopY - 4) else baseY1).coerceIn(y0, h - 1)

        fun isBlueSlot(p: Int): Boolean {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            return b >= 102 && (b - r) >= 38 && (b - g) >= 6
        }

        val step = 2
        val gridW = (x1 - x0) / step + 1
        val gridH = (y1 - y0) / step + 1
        val visited = BooleanArray(gridW * gridH)
        val rects = ArrayList<Rect>()
        val maxSlotW = (w * 0.28f).toInt().coerceAtLeast(80)
        val maxSlotH = (h * 0.24f).toInt().coerceAtLeast(80)

        for (gy in 0 until gridH) {
            val py = y0 + gy * step
            val rowOff = py * w
            for (gx in 0 until gridW) {
                val gi = gy * gridW + gx
                if (visited[gi]) continue
                val px = x0 + gx * step
                if (!isBlueSlot(pixels[rowOff + px])) continue

                visited[gi] = true
                val qx = IntArray(gridW * gridH)
                val qy = IntArray(gridW * gridH)
                var head = 0
                var tail = 0
                qx[tail] = gx
                qy[tail] = gy
                tail++

                var minX = px
                var maxX = px
                var minY = py
                var maxY = py
                var cnt = 0

                while (head < tail) {
                    val cx = qx[head]
                    val cy = qy[head]
                    head++
                    cnt++
                    val rpx = x0 + cx * step
                    val rpy = y0 + cy * step
                    if (rpx < minX) minX = rpx
                    if (rpx > maxX) maxX = rpx
                    if (rpy < minY) minY = rpy
                    if (rpy > maxY) maxY = rpy

                    for (d in 0 until 4) {
                        val nx = when (d) { 0 -> cx + 1; 1 -> cx - 1; else -> cx }
                        val ny = when (d) { 2 -> cy + 1; 3 -> cy - 1; else -> cy }
                        if (nx in 0 until gridW && ny in 0 until gridH) {
                            val ni = ny * gridW + nx
                            if (!visited[ni] && isBlueSlot(pixels[(y0 + ny * step) * w + (x0 + nx * step)])) {
                                visited[ni] = true
                                qx[tail] = nx
                                qy[tail] = ny
                                tail++
                            }
                        }
                    }
                }

                val rw = maxX - minX
                val rh = maxY - minY
                if (cnt >= 14 && rw in 14..maxSlotW && rh in 14..maxSlotH) {
                    rects.add(Rect(minX, minY, maxX, maxY))
                }
            }
        }
        rects.sortBy { it.centerY() }
        return rects
    }

    fun analyze(bmp: Bitmap): GapleFrameState {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        val hand = detectHand(pixels, w, h)
        val handBotY = hand.maxOfOrNull { it.rect.bottom }
        val hasTimer = detectBottomTurnTimer(pixels, w, h, handBotY)
        val isMyTurn = hand.isNotEmpty() && hasTimer

        val handTopY = hand.minOfOrNull { it.rect.top }
        val tableTiles = detectTableTiles(pixels, w, h, handTopY)
        val ends = inferOpenEnds(tableTiles, hand, isMyTurn, w, h)

        return GapleFrameState(
            hand = hand,
            isMyTurn = isMyTurn,
            hasTimerBar = hasTimer,
            tableTiles = tableTiles,
            topEndPip = ends.topPip,
            bottomEndPip = ends.bottomPip,
            topEndPos = ends.topPos,
            bottomEndPos = ends.bottomPos,
            topDropPos = ends.topDropPos,
            bottomDropPos = ends.bottomDropPos
        )
    }
}

class GapleScreenService : Service() {

    companion object {
        const val DEFAULT_BASE_URL = "https://ais-pre-cpobxuy43ggs4nnfuq3hdb-221067954590.asia-northeast1.run.app"
        const val ACTION_START = "START_GAPLE"
        const val ACTION_STOP = "STOP_GAPLE"
        const val ACTION_TOGGLE_PANEL = "TOGGLE_PANEL"
        const val ACTION_TOGGLE_AUTOTAP = "TOGGLE_AUTOTAP"
        const val ACTION_STATUS_BROADCAST = "com.gaple.autoreader.STATUS"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_ROOM_CODE = "room_code"
        const val EXTRA_SLOT = "slot"
        const val EXTRA_OPP_AFTER = "opp_after"
        const val EXTRA_CLEAR_OPP_AFTER = "clear_opp_after"
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_AUTO_TAP = "auto_tap"
        const val EXTRA_STATUS_MSG = "status_msg"

        private const val CHANNEL_ID = "gaple_auto_screen_scan"
        private const val NOTIF_ID = 301
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var cachedScreenBmp: Bitmap? = null
    private val captureLock = Any()

    private var baseUrl = DEFAULT_BASE_URL
    private var roomCode = "7788"
    private var slot = "p1"
    @Volatile private var oppAfterConfig = "auto"
    @Volatile private var clearOppAfterPending = false
    @Volatile private var autoTapEnabled = true
    @Volatile private var dragModeEnabled = true
    @Volatile private var dragDurationMs = 320L

    private var capWidth = 720
    private var capHeight = 1600
    private var realDisplayW = 720
    private var realDisplayH = 1600

    private val isRunning = AtomicBoolean(false)
    private val isBusy = AtomicBoolean(false)

    @Volatile private var lastSyncedSig = ""
    @Volatile private var lastSyncAt = 0L
    @Volatile private var lastActedTurnKey = ""
    @Volatile private var lastActedAt = 0L
    @Volatile private var turnRetryCount = 0
    @Volatile private var latestDecisionJson: JSONObject? = null
    @Volatile private var latestActiveTurnSlot: String = ""
    @Volatile private var latestManualOppAfterSlot: String = ""
    @Volatile private var latestFrameState: GapleFrameState? = null
    @Volatile private var lastSyncDebug = "Menunggu..."
    @Volatile private var lastTapDebug = "Belum tap"

    private var windowManager: WindowManager? = null
    private var coinView: TextView? = null
    private var coinBg: GradientDrawable? = null
    private var coinParams: WindowManager.LayoutParams? = null
    private var infoPanelView: LinearLayout? = null
    private var infoPanelParams: WindowManager.LayoutParams? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loopExecutor = Executors.newSingleThreadExecutor()
    private val syncExecutor = Executors.newSingleThreadExecutor()

    private val scanLoopRunnable = object : Runnable {
        override fun run() {
            if (!isRunning.get()) return
            if (!isBusy.get()) {
                loopExecutor.execute { processTick() }
            }
            mainHandler.postDelayed(this, 220L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                cleanup()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_AUTOTAP -> {
                autoTapEnabled = !autoTapEnabled
                updateCoinUi()
                if (infoPanelView != null) showInfoPanel()
                return START_STICKY
            }
            ACTION_TOGGLE_PANEL -> {
                mainHandler.post {
                    if (infoPanelView != null) removeInfoPanelImmediate() else showInfoPanel()
                }
                return START_STICKY
            }
            ACTION_START -> {
                roomCode = intent.getStringExtra(EXTRA_ROOM_CODE) ?: "7788"
                slot = intent.getStringExtra(EXTRA_SLOT) ?: "p1"
                oppAfterConfig = intent.getStringExtra(EXTRA_OPP_AFTER) ?: "auto"
                clearOppAfterPending = intent.getBooleanExtra(EXTRA_CLEAR_OPP_AFTER, false)
                baseUrl = (intent.getStringExtra(EXTRA_SERVER_URL) ?: DEFAULT_BASE_URL).trimEnd('/')
                autoTapEnabled = intent.getBooleanExtra(EXTRA_AUTO_TAP, true)
                val prefs = getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
                dragDurationMs = prefs.getLong("dragSpeedMs", 320L).coerceIn(120L, 800L)
                dragModeEnabled = prefs.getBoolean("dragModeEnabled", true)

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                try {
                    startForegroundWithNotif("Siaga Gaple · Kamar $roomCode (${slot.uppercase()})")
                    initMediaProjection(resultCode, resultData)
                    isRunning.set(true)
                    showFloatingCoin()
                    mainHandler.postDelayed(scanLoopRunnable, 350L)
                } catch (e: Exception) {
                    updateStatus("Error: ${e.message ?: "Gagal mulai"}")
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncDisplaySize()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun getRealScreenSize(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            Triple(b.width().coerceAtLeast(360), b.height().coerceAtLeast(360), dm.densityDpi)
        } else {
            Triple(dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(360), dm.densityDpi)
        }
    }

    private fun computeSize(): Pair<Int, Int> {
        val (sw, sh, _) = getRealScreenSize()
        realDisplayW = sw
        realDisplayH = sh
        val scale = minOf(1f, 1920f / maxOf(sw, sh).toFloat())
        val w = ((sw * scale).toInt().coerceAtLeast(360)) and 1.inv()
        val h = ((sh * scale).toInt().coerceAtLeast(360)) and 1.inv()
        return w to h
    }

    private fun syncDisplaySize() {
        val (sw, sh, dpi) = getRealScreenSize()
        if (sw == realDisplayW && sh == realDisplayH) return
        val vd = virtualDisplay ?: return
        synchronized(captureLock) {
            val (w, h) = computeSize()
            capWidth = w
            capHeight = h
            val old = imageReader
            val reader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            vd.setSurface(reader.surface)
            vd.resize(capWidth, capHeight, dpi)
            old?.close()
        }
    }

    private fun initMediaProjection(resultCode: Int, data: Intent) {
        cleanupProjectionOnly()
        val (w, h) = computeSize()
        capWidth = w
        capHeight = h

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(resultCode, data) ?: run {
            stopSelf()
            return
        }
        mediaProjection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                cleanup()
                stopSelf()
            }
        }, mainHandler)

        val reader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = mp.createVirtualDisplay(
            "GapleScreenCapture",
            capWidth,
            capHeight,
            getRealScreenSize().third,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )
    }

    private fun captureFrameBitmap(): Bitmap? {
        synchronized(captureLock) {
            val reader = imageReader ?: return null
            val img = try {
                reader.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return cachedScreenBmp?.copy(Bitmap.Config.ARGB_8888, false)

            try {
                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * img.width
                val fullW = img.width + rowPadding / pixelStride
                val rawBmp = Bitmap.createBitmap(fullW, img.height, Bitmap.Config.ARGB_8888)
                rawBmp.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(rawBmp, 0, 0, img.width, img.height)
                rawBmp.recycle()
                cachedScreenBmp?.recycle()
                cachedScreenBmp = cropped
                return cropped.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                img.close()
            }
        }
    }

    private fun toTapPoint(bx: Int, by: Int, bmpW: Int, bmpH: Int): Pair<Float, Float> {
        val tx = (bx.toFloat() * realDisplayW.toFloat() / max(1, bmpW).toFloat())
            .coerceIn(6f, (realDisplayW - 6).toFloat())
        val ty = (by.toFloat() * realDisplayH.toFloat() / max(1, bmpH).toFloat())
            .coerceIn(6f, (realDisplayH - 6).toFloat())
        return tx to ty
    }

    private fun showTapMarker(tx: Float, ty: Float, colorHex: String) {
        if (!Settings.canDrawOverlays(this)) return
        mainHandler.post {
            try {
                val wm = windowManager ?: getSystemService(WINDOW_SERVICE) as WindowManager
                val sz = dp(26)
                val dot = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(colorHex))
                        setStroke(dp(2), Color.WHITE)
                    }
                }
                val lp = WindowManager.LayoutParams(
                    sz,
                    sz,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = (tx - sz / 2f).toInt()
                    y = (ty - sz / 2f).toInt()
                }
                wm.addView(dot, lp)
                mainHandler.postDelayed({
                    try { wm.removeView(dot) } catch (_: Exception) {}
                }, 520L)
            } catch (_: Exception) {
            }
        }
    }

    private fun processTick() {
        if (!isBusy.compareAndSet(false, true)) return
        try {
            syncDisplaySize()
            val bmp = captureFrameBitmap() ?: return
            val state = try {
                LocalGapleReader.analyze(bmp)
            } finally {
                bmp.recycle()
            }
            latestFrameState = state

            val now = System.currentTimeMillis()
            val handCodes = state.hand.map { it.code }
            val playableCodes = state.hand.filter { it.playable }.map { it.code }
            val tableCodes = state.tableTiles.map { it.code }
            val sig = "${handCodes.joinToString(",")}|t=${tableCodes.size}|${state.topEndPip},${state.bottomEndPip}|${state.isMyTurn}"
            val turnKey = "${handCodes.joinToString(",")}|t=${tableCodes.size}|${state.topEndPip},${state.bottomEndPip}"
            val retryDelayMs = if (turnRetryCount >= 2) 1050L else 1350L
            val willAutoTapNow = state.isMyTurn && autoTapEnabled && state.hand.isNotEmpty() &&
                (turnKey != lastActedTurnKey || now - lastActedAt >= retryDelayMs)

            if (!willAutoTapNow && (sig != lastSyncedSig || now - lastSyncAt >= 1200L)) {
                lastSyncedSig = sig
                lastSyncAt = now
                syncExecutor.execute {
                    postStateAndRefreshDecision(state, handCodes, playableCodes, tableCodes)
                }
            }
            updateCoinUi()

            if (willAutoTapNow) {
                lastSyncedSig = sig
                lastSyncAt = now
                handleAutoTapTurn(turnKey)
            }
        } catch (_: Exception) {
        } finally {
            isBusy.set(false)
        }
    }

    private fun handleAutoTapTurn(initialTurnKey: String) {
        try {
            Thread.sleep(140L)
        } catch (_: InterruptedException) {
            return
        }
        if (!isRunning.get() || !autoTapEnabled) return

        val bmp = captureFrameBitmap() ?: return
        val bmpW = bmp.width
        val bmpH = bmp.height
        val (freshState, existingSlots) = try {
            val st = LocalGapleReader.analyze(bmp)
            val hTop = st.hand.minOfOrNull { it.rect.top }
            val slots = if (st.isMyTurn && st.hand.isNotEmpty() && dragModeEnabled) {
                LocalGapleReader.detectBlueSlots(bmp, hTop)
            } else {
                emptyList()
            }
            st to slots
        } finally {
            bmp.recycle()
        }
        latestFrameState = freshState
        if (!freshState.isMyTurn || freshState.hand.isEmpty()) return

        // Synchronous turn-start server decision fetch so auto-tap NEVER plays on stale cache!
        val freshHand = freshState.hand.map { it.code }
        val freshPlayable = freshState.hand.filter { it.playable }.map { it.code }
        val freshTable = freshState.tableTiles.map { it.code }
        postStateAndRefreshDecision(freshState, freshHand, freshPlayable, freshTable)
        updateCoinUi()

        val chosen = chooseBestMove(freshState) ?: return
        val card = chosen.first
        val targetEnd = chosen.second
        val isFromServer = chosen.third
        val sourceTag = if (isFromServer) {
            "SRV-${latestDecisionJson?.optString("activeMode", "1HP") ?: "1HP"}"
        } else {
            "LOKAL"
        }

        if (initialTurnKey != lastActedTurnKey) {
            turnRetryCount = 0
        } else {
            turnRetryCount += 1
        }
        val attemptNum = turnRetryCount
        lastActedTurnKey = initialTurnKey
        lastActedAt = System.currentTimeMillis()

        if (!GapleAutoTapService.isReady()) {
            lastTapDebug = "Aksesibilitas belum aktif"
            updateStatus("GILIRANMU: Main [${card.a}|${card.b}] → ujung $targetEnd ($sourceTag)")
            return
        }

        val (cTx, cTy) = toTapPoint(card.rect.centerX(), card.rect.centerY(), bmpW, bmpH)
        showTapMarker(cTx, cTy, "#CCFFEB3B")
        val freshHandTopY = freshState.hand.minOfOrNull { it.rect.top }
        val isLandscape = bmpW > bmpH

        // Verify exact end ("top" or "bottom") against FRESH frame pips so a stale server targetEnd
        // can NEVER send a card to a non-matching end!
        val fitsTopFresh = freshState.topEndPip != null && (card.a == freshState.topEndPip || card.b == freshState.topEndPip)
        val fitsBotFresh = freshState.bottomEndPip != null && (card.a == freshState.bottomEndPip || card.b == freshState.bottomEndPip)
        val resolvedTargetEnd = when {
            fitsTopFresh && !fitsBotFresh -> "top"
            fitsBotFresh && !fitsTopFresh -> "bottom"
            targetEnd == "top" || targetEnd == "bottom" -> targetEnd
            fitsTopFresh -> "top"
            fitsBotFresh -> "bottom"
            else -> targetEnd
        }

        val predictedDropPt = when {
            freshState.tableTiles.isEmpty() ->
                toTapPoint((bmpW * 0.50f).toInt(), (bmpH * (if (isLandscape) 0.45f else 0.47f)).toInt(), bmpW, bmpH)
            resolvedTargetEnd == "top" && freshState.topDropPos != null ->
                toTapPoint(freshState.topDropPos.first, freshState.topDropPos.second, bmpW, bmpH)
            resolvedTargetEnd == "bottom" && freshState.bottomDropPos != null ->
                toTapPoint(freshState.bottomDropPos.first, freshState.bottomDropPos.second, bmpW, bmpH)
            resolvedTargetEnd == "top" && freshState.topEndPos != null ->
                toTapPoint(freshState.topEndPos.first, freshState.topEndPos.second, bmpW, bmpH)
            resolvedTargetEnd == "bottom" && freshState.bottomEndPos != null ->
                toTapPoint(freshState.bottomEndPos.first, freshState.bottomEndPos.second, bmpW, bmpH)
            freshState.bottomDropPos != null ->
                toTapPoint(freshState.bottomDropPos.first, freshState.bottomDropPos.second, bmpW, bmpH)
            else ->
                toTapPoint((bmpW * 0.50f).toInt(), (bmpH * 0.46f).toInt(), bmpW, bmpH)
        }

        // EXACT VIDEO FLOW (default when dragModeEnabled=true):
        // 1. Only pick bright playable cards (already filtered in chooseBestMove)
        // 2. Tap card ONCE to reveal the single blue box on the chain end (never throw yet!)
        // 3. If blue box is on the wrong end (e.g. bottom instead of top), tap the blue box to TOGGLE it to the other end & re-check
        // 4. Only AFTER blue box sits at the target end, swipe the selected card straight UPWARD to throw it!
        //    (The game itself glides & auto-rotates the card into that blue box.)
        if (dragModeEnabled) {
            var activeBlueSlots = existingSlots
            var sBmpW = bmpW
            var sBmpH = bmpH

            // Step 2: If no blue box is visible yet, tap the chosen card ONCE to pop it up & show the blue box
            if (activeBlueSlots.isEmpty()) {
                updateStatus("[$sourceTag] Pilih [${card.a}|${card.b}] → tunggu kotak biru...")
                val tapCardOk = GapleAutoTapService.tap(cTx, cTy, 110L)
                if (!tapCardOk) {
                    lastTapDebug = "TapKartu GAGAL (${GapleAutoTapService.lastError})"
                    updateStatus("Pilih kartu gagal: ${GapleAutoTapService.lastError}")
                    lastActedAt = System.currentTimeMillis() - 900L
                    return
                }
                for (wMs in listOf(190L, 180L, 180L)) {
                    try { Thread.sleep(wMs) } catch (_: InterruptedException) { return }
                    if (!isRunning.get()) return
                    val sb = captureFrameBitmap() ?: continue
                    sBmpW = sb.width
                    sBmpH = sb.height
                    val (stCheck, foundSlots) = try {
                        val st = LocalGapleReader.analyze(sb)
                        val slots = LocalGapleReader.detectBlueSlots(sb, freshHandTopY)
                        st to slots
                    } finally {
                        sb.recycle()
                    }
                    if (!stCheck.isMyTurn || stCheck.hand.size < freshState.hand.size) {
                        turnRetryCount = 0
                        lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] Masuk otomatis!"
                        lastActedAt = System.currentTimeMillis()
                        pushStateAsync(stCheck)
                        return
                    }
                    if (foundSlots.isNotEmpty()) {
                        activeBlueSlots = foundSlots
                        break
                    }
                }
            }

            // Step 3: Verify which end the single blue box sits on; tap it to TOGGLE to the other end if needed!
            if (activeBlueSlots.isNotEmpty() && (resolvedTargetEnd == "top" || resolvedTargetEnd == "bottom")) {
                var targetSlot = activeBlueSlots.first()
                var curSide = blueSlotSide(targetSlot, freshState, sBmpH)
                if (activeBlueSlots.size >= 2) {
                    // Rare skin showing 2 blue boxes simultaneously: pick the one matching target end
                    targetSlot = pickBlueSlot(activeBlueSlots, freshState, resolvedTargetEnd)
                    curSide = resolvedTargetEnd
                } else if (curSide != resolvedTargetEnd && freshState.tableTiles.isNotEmpty() && fitsTopFresh && fitsBotFresh) {
                    // Exactly as in video: for a dual-end card (e.g. 2-6 on 6/6), touching the single blue box
                    // MOVES it to the other end (does NOT throw!).
                    val (bTx, bTy) = toTapPoint(targetSlot.centerX(), targetSlot.centerY(), sBmpW, sBmpH)
                    showTapMarker(bTx, bTy, "#CC00E5FF")
                    updateStatus("[$sourceTag] Pindah kotak biru ke ujung $resolvedTargetEnd...")
                    val toggleOk = GapleAutoTapService.tap(bTx, bTy, 110L)
                    if (toggleOk) {
                        for (wMs in listOf(180L, 170L, 170L)) {
                            try { Thread.sleep(wMs) } catch (_: InterruptedException) { return }
                            if (!isRunning.get()) return
                            val tb = captureFrameBitmap() ?: continue
                            val tW = tb.width
                            val tH = tb.height
                            val (tSt, tSlots) = try {
                                val st = LocalGapleReader.analyze(tb)
                                val sl = LocalGapleReader.detectBlueSlots(tb, freshHandTopY)
                                st to sl
                            } finally {
                                tb.recycle()
                            }
                            if (!tSt.isMyTurn || tSt.hand.size < freshState.hand.size) {
                                turnRetryCount = 0
                                lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] PindahSlot->Masuk"
                                lastActedAt = System.currentTimeMillis()
                                pushStateAsync(tSt)
                                return
                            }
                            if (tSlots.isNotEmpty()) {
                                sBmpW = tW
                                sBmpH = tH
                                activeBlueSlots = tSlots
                                targetSlot = tSlots.first()
                                curSide = blueSlotSide(targetSlot, freshState, sBmpH)
                                break
                            }
                        }
                    }
                    // If the blue box is STILL on the wrong end on attempt 0, abort before swiping upward
                    // so we never throw a dual-end card onto the wrong end.
                    if (curSide != resolvedTargetEnd && attemptNum == 0) {
                        lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] Slot belum pindah ($curSide!=$resolvedTargetEnd)"
                        updateStatus("[$sourceTag] Kotak biru belum pindah ke $resolvedTargetEnd, coba ulang...")
                        lastActedAt = System.currentTimeMillis() - 950L
                        return
                    }
                }
                val markerPt = toTapPoint(targetSlot.centerX(), targetSlot.centerY(), sBmpW, sBmpH)
                showTapMarker(markerPt.first, markerPt.second, "#CC00E5FF")
            }

            // Re-locate card vertical center if it popped upward when selected (as seen in video 00:01-00:04)
            var swipeStartX = cTx
            var swipeStartY = cTy
            val preSwipeBmp = captureFrameBitmap()
            if (preSwipeBmp != null) {
                val pW = preSwipeBmp.width
                val pH = preSwipeBmp.height
                val preSt = try { LocalGapleReader.analyze(preSwipeBmp) } finally { preSwipeBmp.recycle() }
                val raisedCard = preSt.hand.firstOrNull { it.code == card.code }
                if (raisedCard != null) {
                    val rp = toTapPoint(raisedCard.rect.centerX(), raisedCard.rect.centerY(), pW, pH)
                    swipeStartX = rp.first
                    swipeStartY = rp.second
                }
            }

            // Step 4 & 5: Swipe selected card straight UPWARD to throw (game glides & rotates card onto blue box!)
            val swipeDist = realDisplayH.toFloat() * (if (attemptNum >= 1) 0.25f else 0.19f)
            val swipeEndY = (swipeStartY - swipeDist).coerceAtLeast(realDisplayH.toFloat() * 0.42f)
            val swipeDur = (if (attemptNum >= 1) dragDurationMs + 100L else dragDurationMs.coerceAtMost(280L)).coerceIn(160L, 480L)

            updateStatus("[$sourceTag] Geser [${card.a}|${card.b}] ke atas → $resolvedTargetEnd...")
            showTapMarker(swipeStartX, swipeEndY, "#CC22C55E")
            val swipeOk = GapleAutoTapService.drag(swipeStartX, swipeStartY, swipeStartX, swipeEndY, swipeDur)

            try { Thread.sleep(260L) } catch (_: InterruptedException) { return }
            if (!isRunning.get()) return

            val afterBmp = captureFrameBitmap()
            val afterState = if (afterBmp != null) {
                try { LocalGapleReader.analyze(afterBmp) } finally { afterBmp.recycle() }
            } else null

            if (afterState == null || !afterState.isMyTurn || afterState.hand.size < freshState.hand.size) {
                turnRetryCount = 0
                lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] VIDEO->$resolvedTargetEnd (ok=$swipeOk)"
                updateStatus("[$sourceTag] [${card.a}|${card.b}] meluncur ke ujung $resolvedTargetEnd!")
                lastActedAt = System.currentTimeMillis()
                if (afterState != null) {
                    pushStateAsync(afterState)
                } else {
                    captureAndSyncAfterMove(120L)
                }
                return
            }

            // Single taller upward swipe retry if card stayed in hand (still respects blue box already positioned!)
            val retryEndY = (swipeStartY - realDisplayH.toFloat() * 0.28f).coerceAtLeast(realDisplayH.toFloat() * 0.36f)
            val retryOk = GapleAutoTapService.drag(swipeStartX, swipeStartY, swipeStartX, retryEndY, 260L)
            lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] VIDEO-Ulang=$retryOk ($resolvedTargetEnd)"
            if (retryOk) {
                try { Thread.sleep(220L) } catch (_: InterruptedException) { return }
                val vBmp = captureFrameBitmap()
                val vState = if (vBmp != null) {
                    try { LocalGapleReader.analyze(vBmp) } finally { vBmp.recycle() }
                } else null
                if (vState == null || !vState.isMyTurn || vState.hand.size < freshState.hand.size) {
                    turnRetryCount = 0
                    lastActedAt = System.currentTimeMillis()
                    if (vState != null) pushStateAsync(vState)
                    return
                }
            }
            lastActedAt = System.currentTimeMillis() - 900L
            return
        }

        // MODE TAP 2X (CADANGAN): Tap card to show blue slot(s) -> Tap chosen blue slot
        updateStatus("Auto-Tap [${card.a}|${card.b}] ($resolvedTargetEnd)...")
        val tap1Ok = GapleAutoTapService.tap(cTx, cTy, 115L)
        if (!tap1Ok) {
            lastTapDebug = "Tap1 GAGAL (${GapleAutoTapService.lastError}) @(${cTx.toInt()},${cTy.toInt()})"
            updateStatus("Tap 1 gagal: ${GapleAutoTapService.lastError}")
            lastActedAt = System.currentTimeMillis() - 900L
            return
        }

        var blueSlots: List<Rect> = emptyList()
        var slotBmpW = bmpW
        var slotBmpH = bmpH
        for (waitMs in listOf(200L, 180L, 180L)) {
            try {
                Thread.sleep(waitMs)
            } catch (_: InterruptedException) {
                return
            }
            if (!isRunning.get()) return
            val sBmp = captureFrameBitmap() ?: continue
            slotBmpW = sBmp.width
            slotBmpH = sBmp.height
            blueSlots = try {
                LocalGapleReader.detectBlueSlots(sBmp, freshHandTopY)
            } finally {
                sBmp.recycle()
            }
            if (blueSlots.isNotEmpty()) break
        }

        if (blueSlots.isNotEmpty()) {
            val pickedSlot = pickBlueSlot(blueSlots, freshState, resolvedTargetEnd)
            val (sTx, sTy) = toTapPoint(pickedSlot.centerX(), pickedSlot.centerY(), slotBmpW, slotBmpH)
            showTapMarker(sTx, sTy, "#CC00E5FF")
            val tap2Ok = GapleAutoTapService.tap(sTx, sTy, 115L)
            lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] Tap2=$tap2Ok ($resolvedTargetEnd)"
            updateStatus("[$sourceTag] Tap [${card.a}|${card.b}] → slot biru ($resolvedTargetEnd)!")
            if (tap2Ok) {
                turnRetryCount = 0
                lastActedAt = System.currentTimeMillis()
                captureAndSyncAfterMove(170L)
            } else {
                lastActedAt = System.currentTimeMillis() - 900L
            }
            return
        }

        val postBmp = captureFrameBitmap()
        val postState = if (postBmp != null) {
            try { LocalGapleReader.analyze(postBmp) } finally { postBmp.recycle() }
        } else null
        if (postState != null && (!postState.isMyTurn || postState.hand.size < freshState.hand.size)) {
            turnRetryCount = 0
            lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] T1=OK"
            updateStatus("[$sourceTag] Kartu [${card.a}|${card.b}] terkirim!")
            pushStateAsync(postState)
            return
        }

        showTapMarker(predictedDropPt.first, predictedDropPt.second, "#CC00E5FF")
        val fallbackTapOk = if (freshState.tableTiles.isEmpty()) {
            GapleAutoTapService.tap(predictedDropPt.first, predictedDropPt.second, 115L)
        } else {
            GapleAutoTapService.drag(cTx, cTy, cTx, (cTy - realDisplayH.toFloat() * 0.20f).coerceAtLeast(realDisplayH.toFloat() * 0.40f), dragDurationMs.coerceIn(160L, 480L))
        }
        lastTapDebug = "[$sourceTag] [${card.a}|${card.b}] slots=0 fallback=$fallbackTapOk"
        updateStatus("[$sourceTag] Kirim [${card.a}|${card.b}] ke meja...")
        lastActedAt = if (fallbackTapOk) System.currentTimeMillis() else System.currentTimeMillis() - 900L
        if (fallbackTapOk) captureAndSyncAfterMove(180L)
    }

    private fun pushStateAsync(st: GapleFrameState) {
        latestFrameState = st
        val h = st.hand.map { it.code }
        val p = st.hand.filter { it.playable }.map { it.code }
        val t = st.tableTiles.map { it.code }
        lastSyncedSig = "${h.joinToString(",")}|t=${t.size}|${st.topEndPip},${st.bottomEndPip}|${st.isMyTurn}"
        lastSyncAt = System.currentTimeMillis()
        syncExecutor.execute {
            postStateAndRefreshDecision(st, h, p, t)
        }
    }

    private fun captureAndSyncAfterMove(waitMs: Long = 160L) {
        try {
            Thread.sleep(waitMs)
        } catch (_: InterruptedException) {
            return
        }
        if (!isRunning.get()) return
        val bmp = captureFrameBitmap() ?: return
        val st = try {
            LocalGapleReader.analyze(bmp)
        } finally {
            bmp.recycle()
        }
        pushStateAsync(st)
    }

    private fun blueSlotSide(slotRect: Rect, state: GapleFrameState, bmpH: Int): String {
        val topAnchor = state.topDropPos ?: state.topEndPos
        val topTip = state.topEndPos
        val botAnchor = state.bottomDropPos ?: state.bottomEndPos
        val botTip = state.bottomEndPos
        if (topAnchor != null && botAnchor != null) {
            val dTopDrop = hypot((slotRect.centerX() - topAnchor.first).toDouble(), (slotRect.centerY() - topAnchor.second).toDouble())
            val dTopTip = if (topTip != null) hypot((slotRect.centerX() - topTip.first).toDouble(), (slotRect.centerY() - topTip.second).toDouble()) else dTopDrop
            val dBotDrop = hypot((slotRect.centerX() - botAnchor.first).toDouble(), (slotRect.centerY() - botAnchor.second).toDouble())
            val dBotTip = if (botTip != null) hypot((slotRect.centerX() - botTip.first).toDouble(), (slotRect.centerY() - botTip.second).toDouble()) else dBotDrop
            return if (dTopDrop * 0.72 + dTopTip * 0.28 <= dBotDrop * 0.72 + dBotTip * 0.28) "top" else "bottom"
        }
        val midY = when {
            topTip != null && botTip != null -> (topTip.second + botTip.second) / 2
            else -> (bmpH * 0.43f).toInt()
        }
        return if (slotRect.centerY() <= midY) "top" else "bottom"
    }

    private fun pickBlueSlot(slots: List<Rect>, state: GapleFrameState, targetEnd: String): Rect {
        if (slots.size == 1) return slots[0]
        return when (targetEnd) {
            "top" -> {
                val anchor = state.topDropPos ?: state.topEndPos
                val tip = state.topEndPos
                if (anchor != null) {
                    slots.minByOrNull { r ->
                        val dDrop = hypot((r.centerX() - anchor.first).toDouble(), (r.centerY() - anchor.second).toDouble())
                        val dTip = if (tip != null) hypot((r.centerX() - tip.first).toDouble(), (r.centerY() - tip.second).toDouble()) else dDrop
                        dDrop * 0.72 + dTip * 0.28
                    } ?: slots.first()
                } else {
                    slots.minByOrNull { it.centerY() } ?: slots.first()
                }
            }
            "bottom" -> {
                val anchor = state.bottomDropPos ?: state.bottomEndPos
                val tip = state.bottomEndPos
                if (anchor != null) {
                    slots.minByOrNull { r ->
                        val dDrop = hypot((r.centerX() - anchor.first).toDouble(), (r.centerY() - anchor.second).toDouble())
                        val dTip = if (tip != null) hypot((r.centerX() - tip.first).toDouble(), (r.centerY() - tip.second).toDouble()) else dDrop
                        dDrop * 0.72 + dTip * 0.28
                    } ?: slots.last()
                } else {
                    slots.maxByOrNull { it.centerY() } ?: slots.last()
                }
            }
            else -> slots.first()
        }
    }

    private fun chooseBestMove(state: GapleFrameState): Triple<HandTile, String, Boolean>? {
        val candidates = state.hand.filter { it.playable }.ifEmpty { state.hand }
        if (candidates.isEmpty()) return null

        val decSnap = latestDecisionJson
        val dec = decSnap?.optJSONObject("bestMove")
        if (dec != null) {
            val recTile = dec.optString("tile", "")
            val recEnd = dec.optString("targetEnd", "auto")
            val targetPip = if (dec.has("targetPip") && !dec.isNull("targetPip")) dec.optInt("targetPip", -1) else -1
            val match = candidates.firstOrNull { it.code == recTile }
            if (match != null) {
                val resolvedEnd = when {
                    targetPip in 0..6 && state.topEndPip == targetPip && state.bottomEndPip != targetPip -> "top"
                    targetPip in 0..6 && state.bottomEndPip == targetPip && state.topEndPip != targetPip -> "bottom"
                    else -> recEnd
                }
                return Triple(match, resolvedEnd, true)
            }
        }

        // Smart local fallback heuristic (only used when server bestMove is unavailable/stale):
        // Follows all 6 team rules using cached opponentEmptyPips, teamHands, and oppEstimatedCount when available.
        val oppEmpty = mutableSetOf<Int>()
        val emptyArr = decSnap?.optJSONArray("opponentEmptyPips")
        if (emptyArr != null) {
            for (i in 0 until emptyArr.length()) {
                val p = emptyArr.optInt(i, -1)
                if (p in 0..6) oppEmpty.add(p)
            }
        }
        val mateHands = mutableListOf<List<Pair<Int, Int>>>()
        val teamObj = decSnap?.optJSONObject("teamHands")
        if (teamObj != null) {
            for (s in listOf("p1", "p2", "p3")) {
                if (s == slot) continue
                val arr = teamObj.optJSONArray(s) ?: continue
                if (arr.length() == 0) continue
                val list = mutableListOf<Pair<Int, Int>>()
                for (i in 0 until arr.length()) {
                    val code = arr.optString(i, "")
                    if (code.length == 3 && code[1] == '-') {
                        val a = code[0] - '0'
                        val b = code[2] - '0'
                        if (a in 0..6 && b in 0..6) list.add(a to b)
                    }
                }
                if (list.isNotEmpty()) mateHands.add(list)
            }
        }
        val oppEst = if (decSnap != null && decSnap.has("oppEstimatedCount") && !decSnap.isNull("oppEstimatedCount")) {
            decSnap.optInt("oppEstimatedCount", -1)
        } else -1

        val topE = state.topEndPip
        val botE = state.bottomEndPip
        val knownEnds = topE != null && botE != null

        var bestTile = candidates[0]
        var bestEnd = "auto"
        var bestScore = Int.MIN_VALUE

        for (card in candidates) {
            val remHand = state.hand.filter { it !== card }
            val endOpts = mutableListOf<Triple<String, Int?, Pair<Int, Int>?>>()
            if (!knownEnds) {
                endOpts.add(Triple("auto", null, card.a to card.b))
            } else {
                val fitsTop = card.a == topE || card.b == topE
                val fitsBot = card.a == botE || card.b == botE
                if (fitsTop) {
                    val nextTop = if (card.a == topE) card.b else card.a
                    endOpts.add(Triple("top", topE, nextTop to botE!!))
                }
                if (fitsBot && (topE != botE || !fitsTop)) {
                    val nextBot = if (card.a == botE) card.b else card.a
                    endOpts.add(Triple("bottom", botE, topE!! to nextBot))
                }
                if (endOpts.isEmpty()) endOpts.add(Triple("auto", null, null))
            }

            for ((endTag, closedPip, nextEnds) in endOpts) {
                var sc = 0
                if (state.hand.size == 1) sc += 100_000
                if (card.a == card.b) sc += 420 + card.a * 30
                sc += (card.a + card.b) * 24

                if (nextEnds != null) {
                    val e1 = nextEnds.first
                    val e2 = nextEnds.second
                    val exposed = if (endTag == "top") e1 else if (endTag == "bottom") e2 else e1
                    val e1Dead = e1 in oppEmpty
                    val e2Dead = e2 in oppEmpty
                    val bothDead = e1Dead && e2Dead

                    // Rule #2 counts: pip abundant in own hand + teammates
                    val myExposedCnt = remHand.count { it.a == exposed || it.b == exposed }
                    val mateExposedCnt = mateHands.sumOf { mh -> mh.count { it.first == exposed || it.second == exposed } }
                    val teamExposedCnt = myExposedCnt + mateExposedCnt
                    val closedCnt = if (closedPip != null) {
                        remHand.count { it.a == closedPip || it.b == closedPip } +
                            mateHands.sumOf { mh -> mh.count { it.first == closedPip || it.second == closedPip } }
                    } else 0
                    val isThinTwinVsDominant = e1 == e2 && teamExposedCnt <= 1 && closedPip != null && closedPip != e1 && closedCnt >= 3
                    val isDomTwin = e1 == e2 && teamExposedCnt >= 3 && (closedPip == null || teamExposedCnt >= closedCnt + 2)
                    val isZeroTeamTwin = e1 == e2 && teamExposedCnt == 0 && state.hand.size > 1
                    val e1TeamRem = remHand.count { it.a == e1 || it.b == e1 } + mateHands.sumOf { mh -> mh.count { it.first == e1 || it.second == e1 } }
                    val e2TeamRem = remHand.count { it.a == e2 || it.b == e2 } + mateHands.sumOf { mh -> mh.count { it.first == e2 || it.second == e2 } }
                    val bothEndsEmptyInTeam = e1TeamRem == 0 && e2TeamRem == 0 && state.hand.size > 1

                    // HARD GUARD: Never lock ends (esp. 0-0) to a number our team has 0 cards left of when another end still has team cards!
                    if (isZeroTeamTwin && closedCnt > 0) {
                        sc -= 120_000
                    } else if (bothEndsEmptyInTeam && closedCnt > 0) {
                        sc -= 95_000
                    } else if (bothDead) {
                        if (isThinTwinVsDominant && state.hand.size >= 2) {
                            sc += 8_000
                        } else {
                            sc += 30_000
                            if (oppEst in 1..2) sc += 26_000
                        }
                    } else if (closedPip != null && closedPip in oppEmpty && exposed !in oppEmpty) {
                        if (isDomTwin || (e1 == e2 && teamExposedCnt >= 1 && closedCnt == 0)) {
                            sc += 28_000
                        } else {
                            sc -= if (topE != null && topE in oppEmpty && botE != null && botE in oppEmpty) 32_000 else 22_000
                        }
                    } else if (e1Dead || e2Dead) {
                        sc += 9_000
                        if (oppEst in 1..2) sc += 8_000
                    } else if (oppEst == 1) {
                        sc -= 20_000
                    } else if (oppEst == 2) {
                        sc -= 10_000
                    }

                    sc += teamExposedCnt * 1_100
                    if (isDomTwin) sc += 16_000

                    // Rule #3 & #4: Protect teammates (especially 1-2 cards left) & avoid locking team while freeing opp
                    if (mateHands.isNotEmpty()) {
                        var mateCanPlayAny = false
                        for (mh in mateHands) {
                            val canBefore = knownEnds && mh.any { it.first == topE || it.second == topE || it.first == botE || it.second == botE }
                            val canAfter = mh.any { it.first == e1 || it.second == e1 || it.first == e2 || it.second == e2 }
                            if (canAfter) {
                                mateCanPlayAny = true
                                if (mh.size == 1) sc += 52_000
                                else if (mh.size == 2) sc += 14_000
                            } else if (canBefore && state.hand.size > 1) {
                                if (mh.size == 1) sc -= 65_000
                                else if (mh.size == 2) sc -= 24_000
                            }
                        }
                        if (!mateCanPlayAny && !bothDead && state.hand.size > 1) {
                            sc -= 16_000
                        }
                    }

                    // Rule #5: Sequence own 2-card endgame so last card stays playable
                    val selfFollow = remHand.count { it.a == e1 || it.b == e1 || it.a == e2 || it.b == e2 }
                    if (state.hand.size == 2 && remHand.size == 1) {
                        sc += if (selfFollow >= 1) 24_000 else -26_000
                    } else {
                        sc += selfFollow * 340
                    }
                }

                if (sc > bestScore) {
                    bestScore = sc
                    bestTile = card
                    bestEnd = endTag
                }
            }
        }
        return Triple(bestTile, bestEnd, false)
    }

    private fun postStateAndRefreshDecision(
        state: GapleFrameState,
        handCodes: List<String>,
        playableCodes: List<String>,
        tableCodes: List<String>
    ): Boolean {
        try {
            val payload = JSONObject().apply {
                put("type", "slot:update")
                put("slot", slot)
                put("hand", JSONArray(handCodes))
                put("playableTiles", JSONArray(playableCodes))
                put("tableTiles", JSONArray(tableCodes))
                put("openEnds", JSONObject().apply {
                    if (state.topEndPip != null) put("topEnd", state.topEndPip) else put("topEnd", JSONObject.NULL)
                    if (state.bottomEndPip != null) put("bottomEnd", state.bottomEndPip) else put("bottomEnd", JSONObject.NULL)
                })
                put("isMyTurn", state.isMyTurn)
                if (oppAfterConfig == "p1" || oppAfterConfig == "p2" || oppAfterConfig == "p3") {
                    put("oppAfter", oppAfterConfig)
                } else if (clearOppAfterPending) {
                    put("oppAfter", "auto")
                }
            }

            val conn = (URL("$baseUrl/api/gaple/room/$roomCode/action").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val cookie = CookieManager.getInstance().getCookie(baseUrl)
                if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                instanceFollowRedirects = false
                connectTimeout = 2500
                readTimeout = 2500
                doOutput = true
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }
            val code = conn.responseCode
            var gotDecision = false
            if (code in 200..299) {
                if (clearOppAfterPending && oppAfterConfig == "auto") clearOppAfterPending = false
                val txt = conn.inputStream.bufferedReader().use { it.readText() }
                val obj = JSONObject(txt)
                latestActiveTurnSlot = if (obj.has("activeTurnSlot") && !obj.isNull("activeTurnSlot")) {
                    obj.optString("activeTurnSlot", "")
                } else {
                    ""
                }
                latestManualOppAfterSlot = if (obj.has("manualOppAfterSlot") && !obj.isNull("manualOppAfterSlot")) {
                    obj.optString("manualOppAfterSlot", "")
                } else {
                    ""
                }
                val decObj = obj.optJSONObject("decisions")?.optJSONObject(slot)
                if (decObj != null) {
                    latestDecisionJson = decObj
                    lastSyncDebug = "OK (${decObj.optString("activeMode", "1HP")} · meja=${decObj.optInt("tableTileCount", 0)})"
                    gotDecision = true
                } else {
                    lastSyncDebug = "OK 200 (tanpa data)"
                }
            } else if (code in 300..399 || code == 401 || code == 403) {
                lastSyncDebug = "Perlu Login Ulang (HTTP $code)"
            } else {
                lastSyncDebug = "HTTP $code"
            }
            conn.disconnect()
            updateCoinUi()
            return gotDecision
        } catch (e: Exception) {
            lastSyncDebug = "Gagal: ${e.javaClass.simpleName}"
            return false
        }
    }

    private fun showFloatingCoin() {
        if (!Settings.canDrawOverlays(this)) return
        mainHandler.post {
            try {
                removeCoinImmediate()
                val wm = getSystemService(WINDOW_SERVICE) as WindowManager
                windowManager = wm
                val sizePx = dp(58)
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#059669"))
                    setStroke(dp(2), Color.parseColor("#A7F3D0"))
                }
                coinBg = bg

                val coin = TextView(this).apply {
                    text = "${slot.uppercase()}\nGAPLE"
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = bg
                    elevation = 14f
                }

                val params = WindowManager.LayoutParams(
                    sizePx,
                    sizePx,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = dp(12)
                    y = dp(120)
                }

                var sx = 0
                var sy = 0
                var tx = 0f
                var ty = 0f
                var moved = false
                var downAt = 0L

                coin.setOnTouchListener { _, ev ->
                    when (ev.action) {
                        MotionEvent.ACTION_DOWN -> {
                            sx = params.x
                            sy = params.y
                            tx = ev.rawX
                            ty = ev.rawY
                            moved = false
                            downAt = SystemClock.uptimeMillis()
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (ev.rawX - tx).toInt()
                            val dy = (ev.rawY - ty).toInt()
                            if (abs(dx) > 10 || abs(dy) > 10) {
                                moved = true
                                params.x = sx + dx
                                params.y = sy + dy
                                try { wm.updateViewLayout(coin, params) } catch (_: Exception) {}
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved && SystemClock.uptimeMillis() - downAt < 500L) {
                                if (infoPanelView != null) removeInfoPanelImmediate() else showInfoPanel()
                            }
                            true
                        }
                        else -> false
                    }
                }

                wm.addView(coin, params)
                coinView = coin
                coinParams = params
                updateCoinUi()
            } catch (_: Exception) {
            }
        }
    }

    private fun updateCoinUi() {
        val coin = coinView ?: return
        val bg = coinBg ?: return
        val st = latestFrameState
        val dec = latestDecisionJson
        val modeLabel = dec?.optString("activeMode", "2HP") ?: "2HP"
        val isTurn = st?.isMyTurn == true
        val count = st?.hand?.size ?: 0
        val activeTurn = latestActiveTurnSlot.lowercase()

        val apply = {
            when {
                !autoTapEnabled -> {
                    coin.text = "${slot.uppercase()}\nMANUAL"
                    bg.setColor(Color.parseColor("#475569"))
                    bg.setStroke(dp(2), Color.parseColor("#CBD5E1"))
                }
                !GapleAutoTapService.isReady() -> {
                    coin.text = "${slot.uppercase()}·${count}\nNO ACC"
                    bg.setColor(Color.parseColor("#B91C1C"))
                    bg.setStroke(dp(2), Color.parseColor("#FCA5A5"))
                }
                isTurn -> {
                    val modeShort = modeLabel.replace("P", "")
                    coin.text = "${slot.uppercase()}·${count}\nTAP $modeShort"
                    bg.setColor(Color.parseColor("#D97706"))
                    bg.setStroke(dp(2), Color.parseColor("#FDE047"))
                }
                activeTurn == "p1" || activeTurn == "p2" || activeTurn == "p3" -> {
                    val turnBadge = if (activeTurn == slot) "TIM" else "TIM ${activeTurn.uppercase()}"
                    coin.text = "${slot.uppercase()}·${count}\n$turnBadge"
                    bg.setColor(Color.parseColor("#0284C7"))
                    bg.setStroke(dp(2), Color.parseColor("#7DD3FC"))
                }
                activeTurn == "opp" && count > 0 -> {
                    coin.text = "${slot.uppercase()}·${count}\nLAWAN"
                    bg.setColor(Color.parseColor("#6D28D9"))
                    bg.setStroke(dp(2), Color.parseColor("#DDD6FE"))
                }
                count > 0 -> {
                    coin.text = "${slot.uppercase()}·${count}\n$modeLabel"
                    bg.setColor(Color.parseColor("#059669"))
                    bg.setStroke(dp(2), Color.parseColor("#6EE7B7"))
                }
                else -> {
                    coin.text = "${slot.uppercase()}\n$modeLabel"
                    bg.setColor(Color.parseColor("#0284C7"))
                    bg.setStroke(dp(2), Color.parseColor("#BAE6FD"))
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else mainHandler.post(apply)
    }

    private fun showInfoPanel() {
        if (!Settings.canDrawOverlays(this)) return
        mainHandler.post {
            try {
                removeInfoPanelImmediate()
                val wm = (windowManager ?: getSystemService(WINDOW_SERVICE) as WindowManager).also {
                    windowManager = it
                }

                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(Color.parseColor("#EC0D111A"))
                        setStroke(dp(2), Color.parseColor("#10B981"))
                    }
                }

                val dec = latestDecisionJson
                val modeStr = dec?.optString("activeMode", "1HP") ?: "1HP"
                val handsObj = dec?.optJSONObject("teamHands")
                val emptyArr = dec?.optJSONArray("opponentEmptyPips")
                val emptyList = ArrayList<String>()
                if (emptyArr != null) {
                    for (i in 0 until emptyArr.length()) emptyList.add(emptyArr.optInt(i).toString())
                }
                val bestObj = dec?.optJSONObject("bestMove")

                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                header.addView(TextView(this).apply {
                    text = "GAPLE $modeStr · Kamar $roomCode (${slot.uppercase()})"
                    setTextColor(Color.parseColor("#34D399"))
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                header.addView(TextView(this).apply {
                    text = "✕"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    setOnClickListener { removeInfoPanelImmediate() }
                })
                box.addView(header)

                fun fmtHand(key: String): String {
                    val arr = handsObj?.optJSONArray(key) ?: return "-"
                    if (arr.length() == 0) return "-"
                    val out = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) out.add("[${arr.optString(i)}]")
                    return out.joinToString(" ")
                }

                val oppEst = if (dec != null && !dec.isNull("oppEstimatedCount")) dec.optInt("oppEstimatedCount", -1) else -1
                val exactOpp = dec?.optBoolean("exactOppHand", false) == true
                val nextMate = if (dec != null && !dec.isNull("nextTeammateSlot")) dec.optString("nextTeammateSlot", "") else ""
                val nextIsOppKnown = dec != null && dec.has("nextIsOpponent") && !dec.isNull("nextIsOpponent")
                val nextIsOpp = nextIsOppKnown && dec?.optBoolean("nextIsOpponent", false) == true
                val turnTxt = when (latestActiveTurnSlot.lowercase()) {
                    "p1", "p2", "p3" -> "TIM ${latestActiveTurnSlot.uppercase()}"
                    "opp" -> "LAWAN"
                    else -> "Menunggu meja"
                }
                val nextSeatTxt = when {
                    !nextIsOppKnown -> "Membaca urutan kursi..."
                    nextIsOpp -> "LAWAN (Tekan & Kunci!)"
                    nextMate.isNotBlank() -> "TIM ${nextMate.uppercase()} (Oper langsung)"
                    else -> "TIM SEBELAH"
                }
                val domArr = dec?.optJSONArray("teamDominantPips")
                val domList = ArrayList<String>()
                if (domArr != null) {
                    for (i in 0 until domArr.length()) domList.add(domArr.optInt(i).toString())
                }

                val lockPip = if (dec != null && dec.has("keroyokLockPip") && !dec.isNull("keroyokLockPip")) dec.optInt("keroyokLockPip", -1) else -1
                val keroyokPlan = if (dec != null && dec.has("keroyokPlan") && !dec.isNull("keroyokPlan")) dec.optString("keroyokPlan", "") else ""

                val posMusuhTxt = when {
                    latestManualOppAfterSlot == "p1" || latestManualOppAfterSlot == "p2" || latestManualOppAfterSlot == "p3" ->
                        "TERKUNCI setelah ${latestManualOppAfterSlot.uppercase()}"
                    oppAfterConfig == "p1" || oppAfterConfig == "p2" || oppAfterConfig == "p3" ->
                        "TERKUNCI setelah ${oppAfterConfig.uppercase()}"
                    else -> "Otomatis (deteksi meja)"
                }

                val infoTxt = buildString {
                    appendLine("Auto-Tap (Aksesibilitas): ${if (GapleAutoTapService.isReady()) "AKTIF" else "BELUM AKTIF (buka Setelan Terbatas)"}")
                    appendLine("Mode Sentuh: ${if (dragModeEnabled) "MODE VIDEO (Pilih → Pindah Kotak Biru → Geser Atas)" else "MODE TAP 2X (Cadangan)"}")
                    appendLine("Posisi Musuh: $posMusuhTxt")
                    appendLine("Giliran Meja: $turnTxt")
                    appendLine("Kursi Berikutnya: $nextSeatTxt")
                    appendLine("Sinkron Server: $lastSyncDebug")
                    appendLine("Aksi Terakhir: $lastTapDebug")
                    appendLine("P1: ${fmtHand("p1")}")
                    appendLine("P2: ${fmtHand("p2")}")
                    val p3h = fmtHand("p3")
                    if (p3h != "-") appendLine("P3: $p3h")
                    if (oppEst >= 0) {
                        appendLine("Sisa Kartu Lawan: $oppEst kartu${if (exactOpp) " (PASTI!)" else ""}")
                    }
                    if (lockPip in 0..6) {
                        appendLine("Target Kunci Kembar: $lockPip-$lockPip")
                    }
                    if (keroyokPlan.isNotBlank()) {
                        appendLine("Keroyok 3v1: $keroyokPlan")
                    }
                    appendLine("Angka Terbanyak Tim: ${if (domList.isEmpty()) "-" else domList.joinToString(", ")}")
                    appendLine("Angka Kosong di Lawan: ${if (emptyList.isEmpty()) "Belum ada" else emptyList.joinToString(", ")}")
                    if (bestObj != null) {
                        appendLine("Saran: [${bestObj.optString("tile")}] → ${bestObj.optString("reason")}")
                    }
                }.trim()

                box.addView(TextView(this).apply {
                    text = infoTxt
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 11.5f
                    setPadding(0, dp(6), 0, dp(8))
                })

                fun setDragSpeed(ms: Long) {
                    val clamped = ms.coerceIn(120L, 800L)
                    dragDurationMs = clamped
                    getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
                        .edit()
                        .putLong("dragSpeedMs", clamped)
                        .apply()
                    showInfoPanel()
                }

                val speedTag = when {
                    dragDurationMs <= 200L -> "Cepat"
                    dragDurationMs <= 420L -> "Normal"
                    else -> "Lambat"
                }

                box.addView(TextView(this).apply {
                    text = "Kecepatan Geser Kartu: ${dragDurationMs} ms ($speedTag)"
                    setTextColor(Color.parseColor("#93C5FD"))
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(2), 0, dp(4))
                })

                val presetRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(6))
                }
                fun addPresetBtn(label: String, targetMs: Long, isActive: Boolean, marginStartDp: Int = 0) {
                    presetRow.addView(Button(this).apply {
                        text = label
                        setBackgroundColor(Color.parseColor(if (isActive) "#0284C7" else "#1E293B"))
                        setTextColor(Color.WHITE)
                        textSize = 10.5f
                        setTypeface(null, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (marginStartDp > 0) marginStart = dp(marginStartDp)
                        }
                        setOnClickListener { setDragSpeed(targetMs) }
                    })
                }
                addPresetBtn("Cepat", 160L, dragDurationMs <= 200L, 0)
                addPresetBtn("Normal", 320L, dragDurationMs in 201L..420L, 4)
                addPresetBtn("Lambat", 580L, dragDurationMs > 420L, 4)
                presetRow.addView(Button(this).apply {
                    text = "-40"
                    setBackgroundColor(Color.parseColor("#334155"))
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 0.7f).apply { marginStart = dp(4) }
                    setOnClickListener { setDragSpeed(dragDurationMs - 40L) }
                })
                presetRow.addView(Button(this).apply {
                    text = "+40"
                    setBackgroundColor(Color.parseColor("#334155"))
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 0.7f).apply { marginStart = dp(4) }
                    setOnClickListener { setDragSpeed(dragDurationMs + 40L) }
                })
                box.addView(presetRow)

                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(6))
                }
                btnRow.addView(Button(this).apply {
                    text = if (autoTapEnabled) "AUTO: ON" else "AUTO: OFF"
                    setBackgroundColor(Color.parseColor(if (autoTapEnabled) "#10B981" else "#64748B"))
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                    setOnClickListener {
                        autoTapEnabled = !autoTapEnabled
                        updateCoinUi()
                        showInfoPanel()
                    }
                })
                btnRow.addView(Button(this).apply {
                    text = if (dragModeEnabled) "MODE: VIDEO" else "MODE: TAP 2X"
                    setBackgroundColor(Color.parseColor(if (dragModeEnabled) "#0284C7" else "#6D28D9"))
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) }
                    setOnClickListener {
                        dragModeEnabled = !dragModeEnabled
                        getSharedPreferences("gaple_auto_prefs", MODE_PRIVATE)
                            .edit()
                            .putBoolean("dragModeEnabled", dragModeEnabled)
                            .apply()
                        showInfoPanel()
                    }
                })
                btnRow.addView(Button(this).apply {
                    text = "Reset Meja"
                    setBackgroundColor(Color.parseColor("#F59E0B"))
                    setTextColor(Color.parseColor("#0F172A"))
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) }
                    setOnClickListener {
                        lastActedTurnKey = ""
                        syncExecutor.execute { resetRoomOnServer() }
                        removeInfoPanelImmediate()
                    }
                })
                box.addView(btnRow)

                if (!GapleAutoTapService.isReady()) {
                    val accRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    accRow.addView(Button(this).apply {
                        text = "Info Apk (Setelan Terbatas)"
                        setBackgroundColor(Color.parseColor("#DC2626"))
                        setTextColor(Color.WHITE)
                        textSize = 10.5f
                        setTypeface(null, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                        setOnClickListener {
                            try {
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = android.net.Uri.parse("package:$packageName")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            } catch (_: Exception) {}
                        }
                    })
                    accRow.addView(Button(this).apply {
                        text = "Buka Aksesibilitas"
                        setBackgroundColor(Color.parseColor("#0284C7"))
                        setTextColor(Color.WHITE)
                        textSize = 10.5f
                        setTypeface(null, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(6) }
                        setOnClickListener {
                            try {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            } catch (_: Exception) {}
                        }
                    })
                    box.addView(accRow)
                }

                val params = WindowManager.LayoutParams(
                    min(dp(336), realDisplayW - dp(20)),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = infoPanelParams?.x ?: dp(10)
                    y = infoPanelParams?.y ?: dp(72)
                }

                wm.addView(box, params)
                infoPanelView = box
                infoPanelParams = params
            } catch (_: Exception) {
            }
        }
    }

    private fun resetRoomOnServer() {
        try {
            val conn = (URL("$baseUrl/api/gaple/room/$roomCode/action").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val cookie = CookieManager.getInstance().getCookie(baseUrl)
                if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                connectTimeout = 1500
                readTimeout = 1500
                doOutput = true
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write("""{"type":"room:reset"}""")
            }
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    private fun removeCoinImmediate() {
        val v = coinView
        val wm = windowManager
        coinView = null
        coinBg = null
        coinParams = null
        if (v != null && wm != null) {
            try { wm.removeView(v) } catch (_: Exception) {}
        }
    }

    private fun removeInfoPanelImmediate() {
        val v = infoPanelView
        val wm = windowManager
        infoPanelView = null
        if (v != null && wm != null) {
            try { wm.removeView(v) } catch (_: Exception) {}
        }
    }

    private fun startForegroundWithNotif(text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Gaple Auto 2-3HP", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotif(text), fgType)
    }

    private fun buildNotif(text: String): Notification {
        val toggleTapIntent = PendingIntent.getService(
            this, 31,
            Intent(this, GapleScreenService::class.java).apply { action = ACTION_TOGGLE_AUTOTAP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val panelIntent = PendingIntent.getService(
            this, 32,
            Intent(this, GapleScreenService::class.java).apply { action = ACTION_TOGGLE_PANEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 33,
            Intent(this, GapleScreenService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Gaple Auto · ${slot.uppercase()} ($roomCode)")
            .setContentText(text)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_play, "AutoTap", toggleTapIntent)
            .addAction(android.R.drawable.ic_menu_view, "Tim", panelIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun updateStatus(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotif(text))
        sendBroadcast(Intent(ACTION_STATUS_BROADCAST).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATUS_MSG, text)
        })
    }

    private fun cleanupProjectionOnly() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        cachedScreenBmp?.recycle()
        cachedScreenBmp = null
    }

    private fun cleanup() {
        isRunning.set(false)
        mainHandler.removeCallbacks(scanLoopRunnable)
        removeInfoPanelImmediate()
        removeCoinImmediate()
        cleanupProjectionOnly()
    }

    override fun onDestroy() {
        cleanup()
        loopExecutor.shutdownNow()
        syncExecutor.shutdownNow()
        super.onDestroy()
    }
}
