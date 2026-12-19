package com.yardshooter.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * First version: two phones, one gun, a health bar, and hit detection.
 *
 * You aim with the crosshair and fire with the button or either volume key. If the
 * camera sees a human body under the crosshair, it is a hit and the other phone
 * loses health. Practice mode runs without a second phone to try the aiming.
 */
class MainActivity : ComponentActivity(), Net.Listener {

    private lateinit var previewView: PreviewView
    private lateinit var hud: HudView
    private lateinit var lobby: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var fireBtn: Button
    private lateinit var reloadBtn: Button

    private lateinit var net: Net
    private lateinit var aim: PoseAim
    private lateinit var sfx: Sfx
    private lateinit var analysisExecutor: ExecutorService

    private val handler = Handler(Looper.getMainLooper())
    private val vibrator: Vibrator? by lazy { getSystemService(Vibrator::class.java) }

    private var inGame = false
    private var alive = true
    private var reloading = false
    private var health = MAX_HEALTH
    private var ammo = MAG_SIZE
    private var kills = 0
    private var deaths = 0
    private var lastShot = 0L
    private var cameraStarted = false

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasPermission(Manifest.permission.CAMERA)) {
                startCamera()
            } else {
                statusText.text = "The game needs the camera. Allow it in Settings, then reopen."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        net = Net(this, this)
        aim = PoseAim()
        sfx = Sfx()
        analysisExecutor = Executors.newSingleThreadExecutor()

        buildUi()
        hideSystemBars()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (inGame) leaveGame("Left the game.") else finish()
            }
        })

        val missing = neededPermissions().filter { !hasPermission(it) }
        if (missing.isEmpty()) startCamera() else permissionRequest.launch(missing.toTypedArray())

        Updater.check(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        net.stop()
        analysisExecutor.shutdown()
        aim.close()
        sfx.release()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- screen

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        previewView = PreviewView(this)
        root.addView(previewView, matchParent())

        hud = HudView(this)
        hud.aimZone = { aim.current(AIM_FRESH_MS) }
        root.addView(hud, matchParent())

        fireBtn = Button(this).apply {
            text = "FIRE"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(210, 255, 59, 48))
                setStroke(dp(3), Color.WHITE)
            }
            visibility = View.GONE
            setOnTouchListener { _, event ->
                // Fire on touch-down, not on release, so the shot goes when you press.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) fire()
                true
            }
        }
        root.addView(fireBtn, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(22), dp(100))
        })

        reloadBtn = Button(this).apply {
            text = "RELOAD"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(170, 40, 40, 40))
                setStroke(dp(2), Color.WHITE)
            }
            visibility = View.GONE
            setOnClickListener { reload() }
        }
        root.addView(reloadBtn, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(22), 0, 0, dp(114))
        })

        lobby = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 0, 0, 0))
                cornerRadius = dp(18).toFloat()
            }
        }

        lobby.addView(TextView(this).apply {
            text = "YARD SHOOTER"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, lobbyRow(0))

        statusText = TextView(this).apply {
            text = "One phone hosts, the other joins."
            setTextColor(Color.rgb(210, 210, 210))
            textSize = 15f
            gravity = Gravity.CENTER
        }
        lobby.addView(statusText, lobbyRow(10))

        lobby.addView(Button(this).apply {
            text = "Host game"
            setOnClickListener {
                statusText.text = "Starting…"
                net.host()
            }
        }, lobbyRow(18))

        lobby.addView(Button(this).apply {
            text = "Join game"
            setOnClickListener {
                statusText.text = "Starting…"
                net.join()
            }
        }, lobbyRow(6))

        lobby.addView(Button(this).apply {
            text = "Practice on my own"
            setOnClickListener {
                net.stop()
                startGame("Practice: no opponent")
            }
        }, lobbyRow(6))

        lobby.addView(TextView(this).apply {
            text = "Version " + BuildConfig.VERSION_NAME
            setTextColor(Color.rgb(140, 140, 140))
            textSize = 12f
            gravity = Gravity.CENTER
        }, lobbyRow(12))

        root.addView(lobby, FrameLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun lobbyRow(topMarginDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(topMarginDp) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    // ---------------------------------------------------------------- camera

    private fun neededPermissions(): List<String> {
        val list = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 31) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) {
            list += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        return list
    }

    private fun hasPermission(name: String): Boolean =
        ContextCompat.checkSelfPermission(this, name) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        if (cameraStarted) return
        cameraStarted = true

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()

                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)

                // A sharp picture for the body detector, so it can find people further away.
                val selector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1920, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(analysisExecutor, aim)

                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                cameraStarted = false
                statusText.text = "Camera didn't start: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ------------------------------------------------------------------ game

    private fun startGame(footer: String) {
        handler.removeCallbacksAndMessages(null)
        inGame = true
        alive = true
        reloading = false
        health = MAX_HEALTH
        ammo = MAG_SIZE
        kills = 0
        deaths = 0
        hud.footer = footer
        lobby.visibility = View.GONE
        fireBtn.visibility = View.VISIBLE
        reloadBtn.visibility = View.VISIBLE
        pushHud()
    }

    private fun leaveGame(message: String) {
        handler.removeCallbacksAndMessages(null)
        net.stop()
        inGame = false
        fireBtn.visibility = View.GONE
        reloadBtn.visibility = View.GONE
        lobby.visibility = View.VISIBLE
        statusText.text = message
        pushHud()
    }

    private fun fire() {
        if (!inGame || !alive || reloading) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastShot < FIRE_INTERVAL_MS) return
        if (ammo <= 0) {
            reload()
            return
        }
        lastShot = now
        ammo--
        sfx.shot()
        vibrate(25)

        val zone = aim.current(AIM_FRESH_MS)
        if (zone != PoseAim.Zone.NONE) {
            val head = zone == PoseAim.Zone.HEAD
            hud.showHit(head)
            sfx.ding()
            if (net.connected) net.send("HIT:" + (if (head) HEAD_DAMAGE else BODY_DAMAGE))
        }

        if (ammo == 0) reload()
        pushHud()
    }

    private fun reload() {
        if (!inGame || !alive || reloading || ammo == MAG_SIZE) return
        reloading = true
        pushHud()
        handler.postDelayed({
            reloading = false
            ammo = MAG_SIZE
            pushHud()
        }, RELOAD_MS)
    }

    private fun takeHit(damage: Int) {
        if (!inGame || !alive) return
        health = max(0, health - damage)
        hud.flashDamage()
        vibrate(180)
        if (health == 0) die()
        pushHud()
    }

    private fun die() {
        alive = false
        reloading = false
        deaths++
        net.send("KILL")
        handler.removeCallbacksAndMessages(null)
        hud.respawnAt = SystemClock.elapsedRealtime() + RESPAWN_MS
        handler.postDelayed({
            alive = true
            health = MAX_HEALTH
            ammo = MAG_SIZE
            pushHud()
        }, RESPAWN_MS)
    }

    private fun pushHud() {
        hud.inGame = inGame
        hud.alive = alive
        hud.reloading = reloading
        hud.health = health
        hud.maxHealth = MAX_HEALTH
        hud.ammo = ammo
        hud.magSize = MAG_SIZE
        hud.kills = kills
        hud.deaths = deaths
        hud.invalidate()
    }

    private fun vibrate(ms: Long) {
        try {
            vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {
        }
    }

    // The volume keys are a second trigger: easier to squeeze than tapping the screen.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (inGame && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event == null || event.repeatCount == 0) fire()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (inGame && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    // ------------------------------------------------------- the other phone

    override fun onNetStatus(text: String) {
        if (!inGame) statusText.text = text
    }

    override fun onPeerConnected(name: String) {
        startGame("Playing against $name")
    }

    override fun onPeerDisconnected() {
        if (inGame) leaveGame("The other phone dropped out.")
    }

    override fun onMessage(msg: String) {
        when {
            msg.startsWith("HIT:") -> {
                val damage = msg.substring(4).toIntOrNull() ?: return
                takeHit(damage)
            }
            msg == "KILL" -> {
                kills++
                pushHud()
            }
        }
    }

    companion object {
        const val MAX_HEALTH = 100
        const val MAG_SIZE = 12
        const val BODY_DAMAGE = 25
        const val HEAD_DAMAGE = 50
        const val FIRE_INTERVAL_MS = 300L
        const val RELOAD_MS = 2000L
        const val RESPAWN_MS = 5000L

        /** A body-detector result older than this doesn't count as being on target. */
        const val AIM_FRESH_MS = 400L
    }
}
