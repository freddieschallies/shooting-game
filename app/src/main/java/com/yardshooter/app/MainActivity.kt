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
import android.view.Surface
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
import androidx.camera.core.Camera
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
import kotlin.math.min

/**
 * Two phones, held sideways. Three guns: pistol, assault rifle, sniper.
 *
 * You aim with the crosshair and fire with the button or either volume key. If the
 * camera sees a human body under the crosshair, it is a hit and the other phone
 * loses health and can't shoot for a few seconds. The sniper has a scope that
 * zooms the camera in. Practice mode runs without a second phone.
 */
class MainActivity : ComponentActivity(), Net.Listener {

    private lateinit var previewView: PreviewView
    private lateinit var hud: HudView
    private lateinit var lobby: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var weaponBar: LinearLayout
    private lateinit var fireBtn: TextView
    private lateinit var reloadBtn: TextView
    private lateinit var scopeBtn: TextView
    private lateinit var zoomInBtn: TextView
    private lateinit var zoomOutBtn: TextView
    private val chips = ArrayList<TextView>()

    private lateinit var net: Net
    private lateinit var aim: PoseAim
    private lateinit var sfx: Sfx
    private lateinit var analysisExecutor: ExecutorService
    private var camera: Camera? = null
    private var cameraStarted = false

    private val handler = Handler(Looper.getMainLooper())
    private val vibrator: Vibrator? by lazy { getSystemService(Vibrator::class.java) }

    private var inGame = false
    private var alive = true
    private var reloading = false
    private var scoped = false
    private var triggerHeld = false
    private var weapon = Weapon.PISTOL
    private val ammo = IntArray(Weapon.values().size)
    private var health = MAX_HEALTH
    private var kills = 0
    private var deaths = 0
    private var lastShot = 0L

    /** Can't fire before this: set briefly when you swap guns. */
    private var readyAt = 0L

    /** Can't fire before this: set when you take a hit. */
    private var stunnedUntil = 0L
    private var zoomIndex = DEFAULT_ZOOM_INDEX

    /** The other player's health as far as this phone knows; their phone sends the true value after each hit. */
    private var enemyHealth = MAX_HEALTH

    /** The other player is knocked out until this time, so shots at them don't count. */
    private var enemyDownUntil = 0L

    private val reloadDone = Runnable {
        reloading = false
        ammo[weapon.ordinal] = weapon.magSize
        pushHud()
    }

    private val respawn = Runnable {
        alive = true
        health = MAX_HEALTH
        refillAll()
        net.send("HP:$health")
        pushHud()
    }

    /** Practice mode: the pretend opponent gets back up. */
    private val practiceRespawn = Runnable {
        enemyHealth = MAX_HEALTH
        hud.enemyHealth = MAX_HEALTH
    }

    /** Keeps the rifle firing while the trigger is held. */
    private val autoFire = object : Runnable {
        override fun run() {
            if (!triggerHeld || !inGame || !weapon.auto) return
            fire()
            handler.postDelayed(this, weapon.intervalMs)
        }
    }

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
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        // Look for a newer version whenever the app comes to the front, but never mid-game.
        if (!inGame) Updater.check(this)
    }

    override fun onPause() {
        super.onPause()
        triggerUp()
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

        val side = HudView.SIDE.toInt()

        // Weapon picker, top centre
        weaponBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        for (w in Weapon.values()) {
            val chip = TextView(this).apply {
                text = w.label
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setOnClickListener { selectWeapon(w) }
            }
            chips += chip
            weaponBar.addView(chip, LinearLayout.LayoutParams(dp(96), dp(38)).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
        }
        root.addView(weaponBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(14) })

        // Fire, bottom right. Fires on touch-down and keeps firing the rifle while held.
        fireBtn = roundButton("FIRE", 18f, Color.argb(210, 255, 59, 48), 3)
        fireBtn.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> triggerDown()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> triggerUp()
            }
            true
        }
        root.addView(fireBtn, FrameLayout.LayoutParams(dp(100), dp(100), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(44), dp(28))
        })

        // Reload, bottom left
        reloadBtn = roundButton("RELOAD", 11f, BUTTON_GREY, 2)
        reloadBtn.setOnClickListener { reload() }
        root.addView(reloadBtn, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(side), 0, 0, dp(20))
        })

        // Scope, above reload. Sniper only.
        scopeBtn = roundButton("SCOPE", 11f, BUTTON_GREY, 2)
        scopeBtn.setOnClickListener { setScoped(!scoped) }
        root.addView(scopeBtn, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(side), 0, 0, dp(100))
        })

        // Zoom out and in, beside the scope button. Only while scoped.
        zoomOutBtn = roundButton("−", 24f, BUTTON_GREY, 2)
        zoomOutBtn.setOnClickListener { changeZoom(-1) }
        root.addView(zoomOutBtn, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(side + 84), 0, 0, dp(108))
        })
        zoomInBtn = roundButton("+", 24f, BUTTON_GREY, 2)
        zoomInBtn.setOnClickListener { changeZoom(1) }
        root.addView(zoomInBtn, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(side + 146), 0, 0, dp(108))
        })

        // Start screen
        lobby = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(14), dp(22), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 0, 0, 0))
                cornerRadius = dp(18).toFloat()
            }
        }

        lobby.addView(TextView(this).apply {
            text = "YARD SHOOTER"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, lobbyRow(0))

        statusText = TextView(this).apply {
            text = "One phone hosts, the other joins."
            setTextColor(Color.rgb(210, 210, 210))
            textSize = 14f
            gravity = Gravity.CENTER
        }
        lobby.addView(statusText, lobbyRow(4))

        lobby.addView(Button(this).apply {
            text = "Host game"
            setOnClickListener {
                statusText.text = "Starting…"
                net.host()
            }
        }, lobbyRow(8))

        lobby.addView(Button(this).apply {
            text = "Join game"
            setOnClickListener {
                statusText.text = "Starting…"
                net.join()
            }
        }, lobbyRow(2))

        lobby.addView(Button(this).apply {
            text = "Practice on my own"
            setOnClickListener {
                net.stop()
                startGame("Practice: no opponent")
            }
        }, lobbyRow(2))

        lobby.addView(TextView(this).apply {
            text = "Version " + BuildConfig.VERSION_NAME
            setTextColor(Color.rgb(140, 140, 140))
            textSize = 11f
            gravity = Gravity.CENTER
        }, lobbyRow(6))

        root.addView(lobby, FrameLayout.LayoutParams(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
        refreshControls()
    }

    /** A round, see-through button with a white rim. */
    private fun roundButton(label: String, sizeSp: Float, fillColor: Int, rimDp: Int): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = sizeSp
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isClickable = true
            background = circle(fillColor, rimDp)
            visibility = View.GONE
        }
    }

    private fun circle(fillColor: Int, rimDp: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        setStroke(dp(rimDp), Color.WHITE)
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

    /** Shows the buttons that make sense right now and highlights the gun in hand. */
    private fun refreshControls() {
        val game = if (inGame) View.VISIBLE else View.GONE
        weaponBar.visibility = game
        fireBtn.visibility = game
        reloadBtn.visibility = game
        scopeBtn.visibility = if (inGame && weapon == Weapon.SNIPER) View.VISIBLE else View.GONE
        val zoomButtons = if (inGame && scoped) View.VISIBLE else View.GONE
        zoomInBtn.visibility = zoomButtons
        zoomOutBtn.visibility = zoomButtons
        scopeBtn.background = circle(if (scoped) Color.argb(220, 255, 159, 10) else BUTTON_GREY, 2)

        for ((i, chip) in chips.withIndex()) {
            val selected = i == weapon.ordinal
            chip.setTextColor(if (selected) Color.BLACK else Color.WHITE)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (selected) Color.argb(235, 255, 255, 255) else Color.argb(120, 0, 0, 0))
                setStroke(dp(1), Color.argb(if (selected) 255 else 90, 255, 255, 255))
            }
        }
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
                    // The screen is locked sideways, so tell the detector which way is up.
                    .setTargetRotation(Surface.ROTATION_90)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(analysisExecutor, aim)

                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                cameraStarted = false
                statusText.text = "Camera didn't start: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** The scope zooms the real camera, so the body detector sees further too. */
    private fun applyZoom() {
        val cam = camera
        val maxZoom = cam?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
        val target = if (scoped) max(1f, min(ZOOM_LEVELS[zoomIndex], maxZoom)) else 1f
        try {
            cam?.cameraControl?.setZoomRatio(target)
        } catch (e: Exception) {
        }
        hud.zoom = target
    }

    private fun setScoped(on: Boolean) {
        val want = on && inGame && alive && !reloading && weapon == Weapon.SNIPER
        if (want == scoped) return
        scoped = want
        applyZoom()
        pushHud()
        refreshControls()
    }

    private fun changeZoom(step: Int) {
        if (!scoped) return
        val maxZoom = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
        val next = zoomIndex + step
        if (next < 0 || next >= ZOOM_LEVELS.size) return
        // Don't step up to a level the camera can't reach.
        if (step > 0 && ZOOM_LEVELS[zoomIndex] >= maxZoom) return
        zoomIndex = next
        applyZoom()
    }

    // ------------------------------------------------------------------ game

    private fun refillAll() {
        for (w in Weapon.values()) ammo[w.ordinal] = w.magSize
        reloading = false
    }

    private fun startGame(footer: String) {
        handler.removeCallbacksAndMessages(null)
        inGame = true
        alive = true
        triggerHeld = false
        scoped = false
        weapon = Weapon.PISTOL
        health = MAX_HEALTH
        kills = 0
        deaths = 0
        stunnedUntil = 0L
        readyAt = 0L
        enemyHealth = MAX_HEALTH
        hud.enemyHealth = MAX_HEALTH
        enemyDownUntil = 0L
        zoomIndex = DEFAULT_ZOOM_INDEX
        refillAll()
        applyZoom()
        hud.footer = footer
        hud.weaponSwitched()
        lobby.visibility = View.GONE
        pushHud()
        refreshControls()
    }

    private fun leaveGame(message: String) {
        handler.removeCallbacksAndMessages(null)
        net.stop()
        inGame = false
        triggerHeld = false
        scoped = false
        applyZoom()
        lobby.visibility = View.VISIBLE
        statusText.text = message
        pushHud()
        refreshControls()
    }

    private fun selectWeapon(next: Weapon) {
        if (!inGame || !alive || next == weapon) return
        handler.removeCallbacks(reloadDone)
        reloading = false
        triggerUp()
        if (scoped) {
            scoped = false
            applyZoom()
        }
        weapon = next
        readyAt = SystemClock.elapsedRealtime() + SWAP_MS
        hud.weaponSwitched()
        pushHud()
        refreshControls()
    }

    private fun triggerDown() {
        if (triggerHeld) return
        triggerHeld = true
        fire()
        if (weapon.auto) {
            handler.removeCallbacks(autoFire)
            handler.postDelayed(autoFire, weapon.intervalMs)
        }
    }

    private fun triggerUp() {
        triggerHeld = false
        handler.removeCallbacks(autoFire)
    }

    private fun fire() {
        if (!inGame || !alive || reloading) return
        val now = SystemClock.elapsedRealtime()
        if (now < stunnedUntil || now < readyAt) return
        // A little slack so a held trigger doesn't skip a shot when the timer runs a hair early.
        if (now - lastShot < weapon.intervalMs - 15L) return
        if (ammo[weapon.ordinal] <= 0) {
            reload()
            return
        }
        lastShot = now
        ammo[weapon.ordinal]--
        sfx.shot(weapon)
        vibrate(if (weapon == Weapon.SNIPER) 60L else 25L)
        hud.kick(weapon.kick)

        // A body under the crosshair is a hit, unless the other player is knocked out right now.
        val zone = aim.current(AIM_FRESH_MS)
        if (zone != PoseAim.Zone.NONE && now >= enemyDownUntil) {
            // If their phone never told us they got back up, assume they have.
            if (enemyHealth <= 0) {
                enemyHealth = MAX_HEALTH
                hud.enemyHealth = MAX_HEALTH
            }
            val head = zone == PoseAim.Zone.HEAD
            val damage = if (head) weapon.headDamage else weapon.bodyDamage
            enemyHealth = max(0, enemyHealth - damage)
            hud.showHit(head)
            hud.showEnemyHealth(enemyHealth)
            sfx.ding()
            if (net.connected) {
                net.send("HIT:$damage")
            } else if (enemyHealth == 0) {
                // Practice: nobody to report back, so count the knock-out here.
                kills++
                hud.showKill()
                enemyDownUntil = now + PRACTICE_RESPAWN_MS
                handler.removeCallbacks(practiceRespawn)
                handler.postDelayed(practiceRespawn, PRACTICE_RESPAWN_MS)
            }
        }

        if (ammo[weapon.ordinal] == 0) reload()
        pushHud()
    }

    private fun reload() {
        if (!inGame || !alive || reloading || ammo[weapon.ordinal] == weapon.magSize) return
        if (scoped) {
            scoped = false
            applyZoom()
        }
        reloading = true
        pushHud()
        refreshControls()
        handler.removeCallbacks(reloadDone)
        handler.postDelayed(reloadDone, weapon.reloadMs)
    }

    private fun takeHit(damage: Int) {
        if (!inGame || !alive) return
        health = max(0, health - damage)
        hud.flashDamage()
        vibrate(180)
        if (health == 0) {
            die()
        } else {
            // Hit: no shooting for a few seconds.
            stunnedUntil = SystemClock.elapsedRealtime() + STUN_MS
            triggerUp()
        }
        // Tell the shooter how much health is left, for the bar that pops up on their screen.
        net.send("HP:$health")
        pushHud()
    }

    private fun die() {
        alive = false
        reloading = false
        stunnedUntil = 0L
        deaths++
        net.send("KILL")
        triggerUp()
        handler.removeCallbacks(reloadDone)
        handler.removeCallbacks(respawn)
        if (scoped) {
            scoped = false
            applyZoom()
        }
        hud.respawnAt = SystemClock.elapsedRealtime() + RESPAWN_MS
        handler.postDelayed(respawn, RESPAWN_MS)
        refreshControls()
    }

    private fun pushHud() {
        hud.inGame = inGame
        hud.alive = alive
        hud.reloading = reloading
        hud.scoped = scoped
        hud.weapon = weapon
        hud.health = health
        hud.maxHealth = MAX_HEALTH
        hud.ammo = ammo[weapon.ordinal]
        hud.kills = kills
        hud.deaths = deaths
        hud.stunnedUntil = stunnedUntil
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
            if (event == null || event.repeatCount == 0) triggerDown()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (inGame && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            triggerUp()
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
            msg.startsWith("HP:") -> {
                val value = msg.substring(3).toIntOrNull() ?: return
                enemyHealth = value.coerceIn(0, MAX_HEALTH)
                hud.enemyHealth = enemyHealth
                if (enemyHealth == MAX_HEALTH) enemyDownUntil = 0L
            }
            msg == "KILL" -> {
                kills++
                enemyHealth = 0
                enemyDownUntil = SystemClock.elapsedRealtime() + RESPAWN_MS + 500L
                hud.showEnemyHealth(0)
                hud.showKill()
                pushHud()
            }
        }
    }

    companion object {
        const val MAX_HEALTH = 100
        const val RESPAWN_MS = 5000L

        /** In practice mode the pretend opponent is back this soon after being knocked out. */
        const val PRACTICE_RESPAWN_MS = 1500L

        /** After taking a hit you can't shoot for this long. */
        const val STUN_MS = 3000L

        /** Pause before a freshly drawn gun can fire. */
        const val SWAP_MS = 300L

        /** A body-detector result older than this doesn't count as being on target. */
        const val AIM_FRESH_MS = 400L

        /** Sniper scope zoom steps. The camera's own limit caps the top end. */
        val ZOOM_LEVELS = floatArrayOf(2f, 3f, 4f, 6f, 8f, 10f)
        const val DEFAULT_ZOOM_INDEX = 2

        private val BUTTON_GREY = Color.argb(170, 40, 40, 40)
    }
}
