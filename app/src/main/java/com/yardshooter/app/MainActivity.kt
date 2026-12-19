package com.yardshooter.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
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
import android.text.InputFilter
import android.text.InputType
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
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
 * Up to six phones, held sideways.
 *
 * One phone hosts a room and the others join. The host picks the kind of match
 * (free for all or teams), which guns are allowed, and how long it runs. You aim
 * with the crosshair and fire with the button or a volume key; a human body under
 * the crosshair is a hit. With three or more players the game tells them apart by
 * their clothes, from a quick scan of each player before the match. When the clock
 * runs out, everyone gets the leaderboard.
 *
 * How the phones talk: short text messages, "KIND:field:field". Joiners send to
 * the host and the host passes them on, so every phone sees every message.
 */
class MainActivity : ComponentActivity(), Net.Listener {

    // Screen
    private lateinit var previewView: PreviewView
    private lateinit var hud: HudView
    private lateinit var lobby: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var nameField: EditText
    private lateinit var startColumn: LinearLayout
    private lateinit var roomColumn: LinearLayout
    private lateinit var playersColumn: LinearLayout
    private lateinit var modeBtn: Button
    private lateinit var gunsBtn: Button
    private lateinit var lengthBtn: Button
    private lateinit var teamBtn: Button
    private lateinit var startBtn: Button
    private lateinit var playersHint: TextView
    private val playerRows = ArrayList<TextView>()
    private lateinit var results: LinearLayout
    private lateinit var resultsTitle: TextView
    private lateinit var resultsBody: TextView
    private lateinit var weaponBar: LinearLayout
    private val chips = ArrayList<TextView>()
    private lateinit var fireBtn: TextView
    private lateinit var reloadBtn: TextView
    private lateinit var scopeBtn: TextView
    private lateinit var zoomInBtn: TextView
    private lateinit var zoomOutBtn: TextView

    private lateinit var prefs: SharedPreferences
    private lateinit var net: Net
    private lateinit var aim: PoseAim
    private lateinit var sfx: Sfx
    private lateinit var analysisExecutor: ExecutorService
    private var camera: Camera? = null
    private var cameraStarted = false

    private val handler = Handler(Looper.getMainLooper())
    private val vibrator: Vibrator? by lazy { getSystemService(Vibrator::class.java) }

    // The room
    private val players = LinkedHashMap<Int, Player>()
    private var myId = 0
    private var inRoom = false
    private var mode = GameMode.FFA
    private var weaponSet = WeaponSet.ALL
    private var matchMinutes = 5

    // Scanning a player's clothes before the match
    private var scanTarget = -1
    private val scanSamples = ArrayList<FloatArray>()
    private var lastScanLook: FloatArray? = null

    // The match
    private var inGame = false
    private var alive = true
    private var reloading = false
    private var scoped = false
    private var triggerHeld = false
    private var weapon = Weapon.PISTOL
    private val ammo = IntArray(Weapon.values().size)
    private var health = MAX_HEALTH
    private var lastShot = 0L

    /** Can't fire before this: set briefly when you swap guns. */
    private var readyAt = 0L

    /** Can't fire before this: set when you take a hit. */
    private var stunnedUntil = 0L
    private var zoomIndex = DEFAULT_ZOOM_INDEX

    /** Who we last hit, to carry on with when their body is too close to tell by clothes. */
    private var lastTargetId = -1
    private var lastTargetAt = 0L

    /** Who last hit us and how, for "killed by". */
    private var lastHitBy = -1
    private var lastHitWeapon = 0
    private var lastHitHead = false

    private val reloadDone = Runnable {
        reloading = false
        ammo[weapon.ordinal] = weapon.magSize
        pushHud()
    }

    private val respawn = Runnable {
        alive = true
        health = MAX_HEALTH
        refillAll()
        me()?.health = health
        send("HP:$myId:$health")
        pushHud()
    }

    /** Practice mode: the pretend opponent gets back up. */
    private val practiceRespawn = Runnable {
        players[PRACTICE_ID]?.let {
            it.health = MAX_HEALTH
            it.downUntil = 0L
        }
    }

    /** Host: the clock has run out. */
    private val endMatch = Runnable {
        send("END")
        showResults()
    }

    /** Keeps the rifle firing while the trigger is held. */
    private val autoFire = object : Runnable {
        override fun run() {
            if (!triggerHeld || !inGame || !weapon.auto) return
            fire()
            handler.postDelayed(this, weapon.intervalMs)
        }
    }

    /** While scanning: collects a look every time the camera has a fresh one. */
    private val scanTick = object : Runnable {
        override fun run() {
            if (scanTarget < 0) return
            val look = aim.currentLook(250L)
            if (look != null && look !== lastScanLook) {
                lastScanLook = look
                scanSamples.add(look)
                hud.scanProgress = scanSamples.size / SCAN_SAMPLES.toFloat()
            }
            if (scanSamples.size >= SCAN_SAMPLES) finishScan() else handler.postDelayed(this, 120L)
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

        prefs = getSharedPreferences("yard_shooter", Context.MODE_PRIVATE)
        net = Net(this, this)
        aim = PoseAim()
        sfx = Sfx()
        analysisExecutor = Executors.newSingleThreadExecutor()

        buildUi()
        hideSystemBars()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    scanTarget >= 0 -> stopScan()
                    results.visibility == View.VISIBLE -> closeResults()
                    // The host ending the match ends it for everyone and shows the leaderboard.
                    inGame && net.isHost && net.connected -> {
                        handler.removeCallbacks(endMatch)
                        endMatch.run()
                    }
                    inGame -> leaveSession("Left the game.")
                    inRoom -> leaveSession("Left the room.")
                    else -> finish()
                }
            }
        })

        val missing = neededPermissions().filter { !hasPermission(it) }
        if (missing.isEmpty()) startCamera() else permissionRequest.launch(missing.toTypedArray())
    }

    override fun onResume() {
        super.onResume()
        // Look for a newer version whenever the app comes to the front, but never mid-game.
        if (!inGame && !inRoom) Updater.check(this, report = { statusText.text = it })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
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

        // Aim, above reload: looks down the sights (pistol, rifle) or through the scope (sniper).
        scopeBtn = roundButton("AIM", 11f, BUTTON_GREY, 2)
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

        buildLobby(root)
        buildResults(root)

        // Start with nothing selected, so the keyboard stays away until the name box is tapped.
        root.isFocusableInTouchMode = true
        root.requestFocus()

        setContentView(root)
        refreshControls()
        refreshLobby()
    }

    /** Start screen: your name on the left; then either Host/Join, or the room you're in. */
    @SuppressLint("SetTextI18n")
    private fun buildLobby(root: FrameLayout) {
        lobby = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = panelBackground()
        }

        val leftColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        leftColumn.addView(label("YARD SHOOTER", 23f, Color.WHITE, bold = true), row(0))
        leftColumn.addView(label("Your name", 12f, Color.rgb(170, 170, 170)), row(10))
        nameField = EditText(this).apply {
            setText(prefs.getString(PREF_NAME, "") ?: "")
            hint = "Type your name"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(130, 130, 130))
            textSize = 18f
            gravity = Gravity.CENTER
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(MAX_NAME_LENGTH))
            // Keep the keyboard from taking over the whole sideways screen.
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        leftColumn.addView(nameField, row(0))
        statusText = label("One phone hosts, the others join.", 14f, Color.rgb(210, 210, 210))
        leftColumn.addView(statusText, row(8))
        leftColumn.addView(label("Version " + BuildConfig.VERSION_NAME, 11f, Color.rgb(140, 140, 140)), row(8))
        // Says what it finds in the status line above, so there's never any doubt whether it looked.
        val updateLink = label("Check for updates", 13f, Color.rgb(100, 180, 255), bold = true).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                if (!inRoom) Updater.check(this@MainActivity, manual = true, report = { statusText.text = it })
            }
        }
        leftColumn.addView(updateLink, row(0))

        // Not in a room yet
        startColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        startColumn.addView(button("Host game") {
            val name = playerName()
            players.clear()
            myId = 0
            players[0] = Player(0, name, 0)
            inRoom = true
            net.host(name)
            refreshLobby()
        }, row(0))
        startColumn.addView(button("Join game") {
            statusText.text = "Starting…"
            net.join(playerName())
        }, row(4))
        startColumn.addView(button("Practice on my own") {
            val name = playerName()
            net.stop()
            players.clear()
            myId = 0
            players[0] = Player(0, name, 0)
            players[PRACTICE_ID] = Player(PRACTICE_ID, "Practice target", 1)
            mode = GameMode.FFA
            weaponSet = WeaponSet.ALL
            beginMatch()
        }, row(4))

        // In a room: the match settings (the host's to change) and the way out
        roomColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        modeBtn = button("") {
            mode = GameMode.values()[(mode.ordinal + 1) % GameMode.values().size]
            sendConfig()
        }
        gunsBtn = button("") {
            weaponSet = WeaponSet.values()[(weaponSet.ordinal + 1) % WeaponSet.values().size]
            sendConfig()
        }
        lengthBtn = button("") {
            matchMinutes = MATCH_LENGTHS[(MATCH_LENGTHS.indexOf(matchMinutes) + 1) % MATCH_LENGTHS.size]
            sendConfig()
        }
        teamBtn = button("") { switchTeam() }
        startBtn = button("Start match") { hostStart() }
        roomColumn.addView(modeBtn, slimRow(0))
        roomColumn.addView(gunsBtn, slimRow(2))
        roomColumn.addView(lengthBtn, slimRow(2))
        roomColumn.addView(teamBtn, slimRow(2))
        roomColumn.addView(startBtn, slimRow(2))
        roomColumn.addView(button("Leave") { leaveSession("Left the room.") }, slimRow(2))

        // In a room: who's here. Tap a name to scan that player.
        playersColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        playersColumn.addView(label("PLAYERS", 12f, Color.rgb(170, 170, 170), bold = true), row(0))
        for (i in 0 until Net.MAX_PLAYERS) {
            val rowView = TextView(this).apply {
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener {
                    val p = players.values.elementAtOrNull(i)
                    if (p != null && p.id != myId) startScan(p)
                }
            }
            playerRows += rowView
            playersColumn.addView(rowView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)).apply {
                topMargin = dp(2)
            })
        }
        playersHint = label("", 11f, Color.rgb(170, 170, 170))
        playersColumn.addView(playersHint, row(4))

        lobby.addView(leftColumn, LinearLayout.LayoutParams(dp(228), ViewGroup.LayoutParams.WRAP_CONTENT))
        lobby.addView(startColumn, LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(20)
        })
        lobby.addView(roomColumn, LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(20)
        })
        lobby.addView(playersColumn, LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(18)
        })

        root.addView(lobby, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
    }

    /** The leaderboard shown when a match ends. */
    private fun buildResults(root: FrameLayout) {
        results = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26), dp(16), dp(26), dp(14))
            background = panelBackground()
            visibility = View.GONE
        }
        resultsTitle = label("MATCH OVER", 24f, Color.WHITE, bold = true)
        results.addView(resultsTitle, row(0))
        resultsBody = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        results.addView(resultsBody, row(10))
        results.addView(button("Back to the room") { closeResults() }, LinearLayout.LayoutParams(dp(220), dp(44)).apply {
            topMargin = dp(12)
        })
        root.addView(results, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.argb(220, 0, 0, 0))
        cornerRadius = dp(18).toFloat()
    }

    private fun label(value: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextColor(color)
        textSize = sizeSp
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(value: String, onTap: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { onTap() }
    }

    /** A round, see-through button with a white rim. */
    private fun roundButton(value: String, sizeSp: Float, fillColor: Int, rimDp: Int): TextView {
        return TextView(this).apply {
            text = value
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

    private fun row(topMarginDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(topMarginDp) }

    /** A shorter button row, so six of them fit on a sideways phone. */
    private fun slimRow(topMarginDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(42)
    ).apply { topMargin = dp(topMarginDp) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** The name in the box, tidied and remembered for next time. Also puts the keyboard away. */
    private fun playerName(): String {
        val typed = cleanName(nameField.text.toString())
        prefs.edit().putString(PREF_NAME, typed).apply()
        nameField.clearFocus()
        val keyboard = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        keyboard?.hideSoftInputFromWindow(nameField.windowToken, 0)
        hideSystemBars()
        return if (typed.isNotEmpty()) typed else "Player " + (Build.MODEL ?: "").takeLast(4).trim()
    }

    /** Names travel inside the messages, so the separator characters are taken out. */
    private fun cleanName(raw: String): String =
        raw.replace(":", "").replace(";", "").replace(",", "").trim().take(MAX_NAME_LENGTH)

    /** Shows the game buttons that make sense right now and highlights the gun in hand. */
    private fun refreshControls() {
        val game = if (inGame) View.VISIBLE else View.GONE
        weaponBar.visibility = game
        fireBtn.visibility = game
        reloadBtn.visibility = game
        scopeBtn.visibility = game
        scopeBtn.text = if (weapon == Weapon.SNIPER) "SCOPE" else "AIM"
        val zoomButtons = if (inGame && scoped && weapon == Weapon.SNIPER) View.VISIBLE else View.GONE
        zoomInBtn.visibility = zoomButtons
        zoomOutBtn.visibility = zoomButtons
        scopeBtn.background = circle(if (scoped) Color.argb(220, 255, 159, 10) else BUTTON_GREY, 2)

        for ((i, chip) in chips.withIndex()) {
            val w = Weapon.values()[i]
            chip.visibility = if (weaponSet.allowed.contains(w)) View.VISIBLE else View.GONE
            val selected = w == weapon
            chip.setTextColor(if (selected) Color.BLACK else Color.WHITE)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (selected) Color.argb(235, 255, 255, 255) else Color.argb(120, 0, 0, 0))
                setStroke(dp(1), Color.argb(if (selected) 255 else 90, 255, 255, 255))
            }
        }
    }

    /** Redraws the start screen from the room as it stands. */
    @SuppressLint("SetTextI18n")
    private fun refreshLobby() {
        val room = if (inRoom) View.VISIBLE else View.GONE
        startColumn.visibility = if (inRoom) View.GONE else View.VISIBLE
        roomColumn.visibility = room
        playersColumn.visibility = room
        nameField.isEnabled = !inRoom

        val host = net.isHost
        modeBtn.text = "Mode: " + mode.label
        gunsBtn.text = "Guns: " + weaponSet.label
        lengthBtn.text = "Length: $matchMinutes min"
        modeBtn.isEnabled = host
        gunsBtn.isEnabled = host
        lengthBtn.isEnabled = host
        val myTeam = me()?.team ?: 0
        teamBtn.visibility = if (mode == GameMode.TEAMS) View.VISIBLE else View.GONE
        teamBtn.text = "My team: " + Teams.NAMES[myTeam]
        teamBtn.setTextColor(Teams.COLORS[myTeam])
        startBtn.visibility = if (host) View.VISIBLE else View.GONE

        val list = players.values.toList()
        val needScans = list.size >= 3
        for ((i, rowView) in playerRows.withIndex()) {
            val p = list.getOrNull(i)
            if (p == null) {
                rowView.text = ""
                rowView.background = null
                continue
            }
            val who = if (p.id == myId) p.name + " (you)" else p.name
            val scanned = when {
                !needScans -> ""
                p.look != null -> "  ✓"
                p.id == myId -> "  not scanned"
                else -> "  tap to scan"
            }
            rowView.text = who + scanned
            rowView.setTextColor(if (mode == GameMode.TEAMS) Teams.COLORS[p.team] else Color.WHITE)
            rowView.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.argb(70, 255, 255, 255))
            }
        }
        playersHint.text = when {
            !needScans -> "With 3 or more players, each one gets scanned so the game can tell them apart."
            host -> "Tap a name and point your phone at that player. Someone else has to scan you."
            else -> "Tap a name and point your phone at that player."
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

    /** Aiming zooms the real camera, so the body detector sees further too. */
    private fun applyZoom() {
        val cam = camera
        val maxZoom = cam?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
        val wanted = when (weapon) {
            Weapon.SNIPER -> ZOOM_LEVELS[zoomIndex]
            Weapon.RIFLE -> RIFLE_AIM_ZOOM
            Weapon.PISTOL -> PISTOL_AIM_ZOOM
        }
        val target = if (scoped) max(1f, min(wanted, maxZoom)) else 1f
        try {
            cam?.cameraControl?.setZoomRatio(target)
        } catch (e: Exception) {
        }
        hud.zoom = target
    }

    private fun setScoped(on: Boolean) {
        val want = on && inGame && alive && !reloading
        if (want == scoped) return
        scoped = want
        // The pistol and rifle swing up to the eye, or back down to the hip.
        if (weapon != Weapon.SNIPER) hud.weaponSwitched()
        applyZoom()
        pushHud()
        refreshControls()
    }

    private fun changeZoom(step: Int) {
        if (!scoped || weapon != Weapon.SNIPER) return
        val maxZoom = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
        val next = zoomIndex + step
        if (next < 0 || next >= ZOOM_LEVELS.size) return
        // Don't step up to a level the camera can't reach.
        if (step > 0 && ZOOM_LEVELS[zoomIndex] >= maxZoom) return
        zoomIndex = next
        applyZoom()
    }

    // ------------------------------------------------------------------ room

    private fun me(): Player? = players[myId]

    /** To every other phone. A joiner's messages go to the host, who passes them on. */
    private fun send(msg: String) = net.sendToAll(msg)

    private fun configMessage() = "CFG:" + mode.ordinal + ":" + weaponSet.ordinal + ":" + matchMinutes

    /** Host: a setting changed. */
    private fun sendConfig() {
        if (!net.isHost) return
        send(configMessage())
        refreshLobby()
    }

    /** Host: the list of players changed. */
    private fun sendRoster() {
        if (!net.isHost) return
        send("ROSTER:" + players.values.joinToString(";") { it.id.toString() + "," + it.name + "," + it.team })
        refreshLobby()
    }

    private fun switchTeam() {
        val mine = me() ?: return
        val next = 1 - mine.team
        if (net.isHost) {
            mine.team = next
            sendRoster()
        } else {
            send("REQTEAM:$myId:$next")
        }
    }

    private fun readConfig(parts: List<String>) {
        mode = GameMode.values().getOrNull(parts.getOrNull(1)?.toIntOrNull() ?: 0) ?: GameMode.FFA
        weaponSet = WeaponSet.values().getOrNull(parts.getOrNull(2)?.toIntOrNull() ?: 0) ?: WeaponSet.ALL
        matchMinutes = parts.getOrNull(3)?.toIntOrNull() ?: 5
    }

    private fun readRoster(text: String) {
        val seen = HashSet<Int>()
        for (entry in text.split(";")) {
            val f = entry.split(",")
            val id = f.getOrNull(0)?.toIntOrNull() ?: continue
            val name = f.getOrNull(1) ?: continue
            val team = (f.getOrNull(2)?.toIntOrNull() ?: 0).coerceIn(0, 1)
            val known = players[id]
            if (known != null) {
                known.name = name
                known.team = team
            } else {
                players[id] = Player(id, name, team)
            }
            seen += id
        }
        players.keys.retainAll(seen)
    }

    /** Host: checks everyone is ready, then starts the match on every phone. */
    private fun hostStart() {
        if (!net.isHost) return
        if (players.size < 2) {
            statusText.text = "Nobody has joined yet."
            return
        }
        if (players.size >= 3) {
            val missing = players.values.filter { it.look == null }.map { it.name }
            if (missing.isNotEmpty()) {
                statusText.text = "Still to scan: " + missing.joinToString(", ")
                return
            }
        }
        if (mode == GameMode.TEAMS && players.values.map { it.team }.distinct().size < 2) {
            statusText.text = "Both teams need at least one player."
            return
        }
        net.closeRoom()
        send("START:" + mode.ordinal + ":" + weaponSet.ordinal + ":" + matchMinutes)
        beginMatch()
    }

    private fun startScan(target: Player) {
        if (inGame || !inRoom) return
        scanTarget = target.id
        scanSamples.clear()
        lastScanLook = null
        lobby.visibility = View.GONE
        hud.scanName = target.name
        hud.scanProgress = 0f
        handler.removeCallbacks(scanTick)
        handler.post(scanTick)
    }

    private fun finishScan() {
        val target = players[scanTarget]
        if (target != null && scanSamples.isNotEmpty()) {
            val look = Signature.average(scanSamples)
            target.look = look
            send("LOOK:" + target.id + ":" + Signature.encode(look))
            statusText.text = "Scanned ${target.name}."
        }
        stopScan()
    }

    private fun stopScan() {
        scanTarget = -1
        handler.removeCallbacks(scanTick)
        hud.scanName = ""
        if (!inGame && results.visibility != View.VISIBLE) lobby.visibility = View.VISIBLE
        refreshLobby()
    }

    /** Drops the link to the other phones and goes back to the first screen. */
    private fun leaveSession(message: String) {
        handler.removeCallbacksAndMessages(null)
        net.stop()
        inGame = false
        inRoom = false
        triggerHeld = false
        scoped = false
        scanTarget = -1
        hud.scanName = ""
        hud.matchEndsAt = 0L
        players.clear()
        weaponSet = WeaponSet.ALL
        applyZoom()
        results.visibility = View.GONE
        lobby.visibility = View.VISIBLE
        statusText.text = message
        pushHud()
        refreshControls()
        refreshLobby()
    }

    // ----------------------------------------------------------------- match

    private fun refillAll() {
        for (w in Weapon.values()) ammo[w.ordinal] = w.magSize
        reloading = false
    }

    private fun beginMatch() {
        handler.removeCallbacksAndMessages(null)
        scanTarget = -1
        hud.scanName = ""
        inGame = true
        alive = true
        triggerHeld = false
        scoped = false
        weapon = weaponSet.allowed.first()
        health = MAX_HEALTH
        stunnedUntil = 0L
        readyAt = 0L
        lastTargetId = -1
        lastHitBy = -1
        zoomIndex = DEFAULT_ZOOM_INDEX
        for (p in players.values) {
            p.health = MAX_HEALTH
            p.downUntil = 0L
            p.kills = 0
            p.deaths = 0
        }
        refillAll()
        applyZoom()

        if (net.connected) {
            val length = matchMinutes * 60_000L
            hud.matchEndsAt = SystemClock.elapsedRealtime() + length
            // The host's clock is the one that counts: it tells everyone when the match is over.
            if (net.isHost) handler.postDelayed(endMatch, length)
        } else {
            hud.matchEndsAt = 0L
        }
        hud.clearFeed()
        hud.weaponSwitched()
        updateFooter()
        lobby.visibility = View.GONE
        results.visibility = View.GONE
        pushHud()
        refreshControls()
    }

    /** The line under the weapon picker: the kind of match, or the team score. */
    private fun updateFooter() {
        hud.footer = when {
            !net.connected -> "Practice: no opponent"
            mode == GameMode.TEAMS -> {
                val mine = me()?.team ?: 0
                Teams.NAMES[0] + " " + teamKills(0) + " – " + teamKills(1) + " " + Teams.NAMES[1] + "   ·   you're " + Teams.NAMES[mine]
            }
            else -> "Free for all  ·  " + players.size + " players"
        }
    }

    private fun teamKills(team: Int): Int = players.values.filter { it.team == team }.sumOf { it.kills }

    private fun selectWeapon(next: Weapon) {
        if (!inGame || !alive || next == weapon || !weaponSet.allowed.contains(next)) return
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

        val zone = aim.current(AIM_FRESH_MS)
        if (zone != PoseAim.Zone.NONE) landShot(zone == PoseAim.Zone.HEAD, now)

        if (ammo[weapon.ordinal] == 0) reload()
        pushHud()
    }

    /** There's a body under the crosshair: work out whose it is and hit them. */
    private fun landShot(head: Boolean, now: Long) {
        val target = pickTarget(now)
        if (target == null) {
            hud.showNote("CAN'T TELL WHO THAT IS")
            return
        }
        if (mode == GameMode.TEAMS && net.connected && target.team == me()?.team) {
            hud.showNote("FRIENDLY")
            return
        }
        // Knocked-out players can't be hit until they're back.
        if (now < target.downUntil) return

        lastTargetId = target.id
        lastTargetAt = now
        val damage = if (head) weapon.headDamage else weapon.bodyDamage
        val before = target.health
        target.health = max(0, before - damage)
        hud.showHit(head)
        hud.showEnemyHealth(target.name, before, target.health)
        sfx.ding()

        if (net.connected) {
            send("HIT:" + myId + ":" + target.id + ":" + damage + ":" + weapon.ordinal + ":" + (if (head) 1 else 0))
        } else if (target.health == 0) {
            // Practice: nobody to report back, so the knock-out is counted here.
            knockedOut(target.id, myId, weapon.ordinal, head)
            target.downUntil = now + PRACTICE_RESPAWN_MS
            handler.removeCallbacks(practiceRespawn)
            handler.postDelayed(practiceRespawn, PRACTICE_RESPAWN_MS)
        }
    }

    /**
     * Whose body is under the crosshair? With one other player it can only be them.
     * With more, it's the player whose scanned clothes look most like what the camera sees.
     */
    private fun pickTarget(now: Long): Player? {
        val others = players.values.filter { it.id != myId }
        if (others.isEmpty()) return null
        if (others.size == 1) return others[0]

        val seen = aim.currentLook(AIM_FRESH_MS)
        if (seen == null) {
            // Too close or cut off to read their clothes: carry on with whoever we were just hitting.
            val last = players[lastTargetId]
            return if (last != null && now - lastTargetAt < STICKY_TARGET_MS) last else null
        }
        val myTeam = me()?.team ?: 0
        var best: Player? = null
        var bestScore = -1f
        for (p in others) {
            val look = p.look ?: continue
            var score = Signature.similarity(seen, look)
            // In a team match, lean toward it being an enemy: you're aiming at them, after all.
            if (mode == GameMode.TEAMS && p.team == myTeam) score -= FRIEND_MARGIN
            if (score > bestScore) {
                bestScore = score
                best = p
            }
        }
        return best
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

    private fun takeHit(damage: Int, shooter: Int, weaponIndex: Int, head: Boolean) {
        if (!inGame || !alive) return
        lastHitBy = shooter
        lastHitWeapon = weaponIndex
        lastHitHead = head
        health = max(0, health - damage)
        me()?.health = health
        hud.flashDamage()
        vibrate(180)
        // Tell everyone how much health is left, for the bar that pops up on the shooter's screen.
        send("HP:$myId:$health")
        if (health == 0) {
            die()
        } else {
            // Hit: no shooting for a few seconds.
            stunnedUntil = SystemClock.elapsedRealtime() + STUN_MS
            triggerUp()
        }
        pushHud()
    }

    private fun die() {
        alive = false
        reloading = false
        stunnedUntil = 0L
        triggerUp()
        handler.removeCallbacks(reloadDone)
        handler.removeCallbacks(respawn)
        if (scoped) {
            scoped = false
            applyZoom()
        }
        val head = if (lastHitHead) 1 else 0
        send("DEAD:$myId:$lastHitBy:$lastHitWeapon:$head")
        knockedOut(myId, lastHitBy, lastHitWeapon, lastHitHead)

        // Who got us, and with what
        hud.killedBy = players[lastHitBy]?.name ?: ""
        val gun = Weapon.values().getOrNull(lastHitWeapon)
        hud.killedWith = when {
            gun == null -> ""
            lastHitHead -> gun.label + "  ·  HEADSHOT"
            else -> gun.label
        }
        hud.respawnAt = SystemClock.elapsedRealtime() + RESPAWN_MS
        handler.postDelayed(respawn, RESPAWN_MS)
        refreshControls()
    }

    /** Someone was knocked out. Every phone hears about every knock-out, so the scores agree. */
    private fun knockedOut(victimId: Int, killerId: Int, weaponIndex: Int, head: Boolean) {
        val victim = players[victimId]
        val killer = players[killerId]
        if (victim != null) {
            victim.deaths++
            victim.health = 0
            if (victimId != myId) victim.downUntil = SystemClock.elapsedRealtime() + RESPAWN_MS + 500L
        }
        if (killer != null) killer.kills++

        val gun = Weapon.values().getOrNull(weaponIndex)?.label ?: ""
        val how = if (head) "  · headshot" else if (gun.isNotEmpty()) "  · " + gun.lowercase() else ""
        hud.addFeed((killer?.name ?: "?") + "  ▸  " + (victim?.name ?: "?") + how)
        if (killerId == myId && victim != null) {
            hud.showEnemyHealth(victim.name, 0, 0)
            hud.showKill(victim.name)
        }
        updateFooter()
        pushHud()
    }

    /** The match is over: show who did best. */
    @SuppressLint("SetTextI18n")
    private fun showResults() {
        handler.removeCallbacksAndMessages(null)
        inGame = false
        triggerHeld = false
        scoped = false
        applyZoom()
        hud.matchEndsAt = 0L

        val ranked = players.values.sortedWith(compareByDescending<Player> { it.kills }.thenBy { it.deaths })
        if (mode == GameMode.TEAMS) {
            val red = teamKills(0)
            val blue = teamKills(1)
            val verdict = when {
                red > blue -> Teams.NAMES[0] + " WINS"
                blue > red -> Teams.NAMES[1] + " WINS"
                else -> "DRAW"
            }
            resultsTitle.text = verdict + "     " + Teams.NAMES[0] + " " + red + " – " + blue + " " + Teams.NAMES[1]
        } else {
            val top = ranked.firstOrNull()
            val tied = ranked.size > 1 && ranked[0].kills == ranked[1].kills && ranked[0].deaths == ranked[1].deaths
            resultsTitle.text = if (top == null || tied) "MATCH OVER" else top.name.uppercase() + " WINS"
        }

        val text = StringBuilder()
        text.append("    ").append("PLAYER".padEnd(MAX_NAME_LENGTH + 2)).append("KILLS  DEATHS\n")
        for ((i, p) in ranked.withIndex()) {
            val team = if (mode == GameMode.TEAMS) "  " + Teams.NAMES[p.team] else ""
            val you = if (p.id == myId) "  ◂ you" else ""
            text.append((i + 1).toString().padStart(2)).append(". ")
                .append(p.name.padEnd(MAX_NAME_LENGTH + 2))
                .append(p.kills.toString().padStart(4)).append(p.deaths.toString().padStart(8))
                .append(team).append(you).append('\n')
        }
        resultsBody.text = text.toString().trimEnd()

        lobby.visibility = View.GONE
        results.visibility = View.VISIBLE
        pushHud()
        refreshControls()
    }

    /** From the leaderboard back to the room, ready for another match. */
    private fun closeResults() {
        results.visibility = View.GONE
        lobby.visibility = View.VISIBLE
        if (net.isHost) net.openRoom()
        statusText.text = if (inRoom) "Ready for another match." else "One phone hosts, the others join."
        refreshLobby()
    }

    private fun pushHud() {
        val mine = me()
        hud.inGame = inGame
        hud.alive = alive
        hud.reloading = reloading
        hud.scoped = scoped
        hud.weapon = weapon
        hud.health = health
        hud.maxHealth = MAX_HEALTH
        hud.ammo = ammo[weapon.ordinal]
        hud.kills = mine?.kills ?: 0
        hud.deaths = mine?.deaths ?: 0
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

    // ------------------------------------------------------ the other phones

    override fun onNetStatus(text: String) {
        if (!inGame) statusText.text = text
    }

    /** Joiner: linked to the host. The host's WELCOME message comes next and puts us in the room. */
    override fun onConnectedToHost() {
        statusText.text = "Connected. Waiting for the host…"
    }

    override fun onHostLost() {
        leaveSession("The host dropped out.")
    }

    /** Host: a phone joined. Give it a number and bring it up to date. */
    override fun onPeerJoined(endpoint: String, name: String) {
        var id = 1
        while (players.containsKey(id)) id++
        val player = Player(id, cleanName(name).ifEmpty { "Player $id" }, id % 2)
        player.endpoint = endpoint
        players[id] = player

        net.sendTo(endpoint, "WELCOME:$id")
        net.sendTo(endpoint, configMessage())
        sendRoster()
        for (p in players.values) {
            val look = p.look ?: continue
            net.sendTo(endpoint, "LOOK:" + p.id + ":" + Signature.encode(look))
        }
        statusText.text = "${player.name} joined."
    }

    /** Host: a phone dropped out. */
    override fun onPeerLeft(endpoint: String) {
        val gone = players.values.firstOrNull { it.endpoint == endpoint } ?: return
        players.remove(gone.id)
        sendRoster()
        if (inGame) {
            hud.addFeed(gone.name + " left")
            updateFooter()
        } else {
            statusText.text = "${gone.name} left."
        }
    }

    override fun onMessage(from: String, msg: String) {
        // The host passes everything on to the other phones, except requests meant only for it.
        if (net.isHost && !msg.startsWith("REQ")) net.sendToAll(msg, except = from)

        val parts = msg.split(":")
        when (parts[0]) {
            "WELCOME" -> {
                myId = parts.getOrNull(1)?.toIntOrNull() ?: return
                inRoom = true
                statusText.text = "You're in. Waiting for the host to start."
                refreshLobby()
            }
            "ROSTER" -> {
                readRoster(msg.substringAfter(":"))
                if (inGame) updateFooter() else refreshLobby()
            }
            "CFG" -> {
                readConfig(parts)
                refreshLobby()
            }
            "REQTEAM" -> {
                if (!net.isHost) return
                val id = parts.getOrNull(1)?.toIntOrNull() ?: return
                players[id]?.team = (parts.getOrNull(2)?.toIntOrNull() ?: 0).coerceIn(0, 1)
                sendRoster()
            }
            "LOOK" -> {
                val id = parts.getOrNull(1)?.toIntOrNull() ?: return
                players[id]?.look = Signature.decode(parts.getOrNull(2) ?: return)
                if (!inGame) refreshLobby()
            }
            "START" -> {
                readConfig(parts)
                if (scanTarget >= 0) stopScan()
                beginMatch()
            }
            "HIT" -> {
                val shooter = parts.getOrNull(1)?.toIntOrNull() ?: return
                val target = parts.getOrNull(2)?.toIntOrNull() ?: return
                val damage = parts.getOrNull(3)?.toIntOrNull() ?: return
                if (target == myId) {
                    takeHit(damage, shooter, parts.getOrNull(4)?.toIntOrNull() ?: 0, parts.getOrNull(5) == "1")
                }
            }
            "HP" -> {
                val id = parts.getOrNull(1)?.toIntOrNull() ?: return
                val value = (parts.getOrNull(2)?.toIntOrNull() ?: return).coerceIn(0, MAX_HEALTH)
                val p = players[id] ?: return
                p.health = value
                if (value == MAX_HEALTH) p.downUntil = 0L
                // If their bar is up on our screen, correct it to the real number.
                if (id == lastTargetId) hud.enemyHealth = value
            }
            "DEAD" -> {
                val victim = parts.getOrNull(1)?.toIntOrNull() ?: return
                val killer = parts.getOrNull(2)?.toIntOrNull() ?: return
                knockedOut(victim, killer, parts.getOrNull(3)?.toIntOrNull() ?: -1, parts.getOrNull(4) == "1")
            }
            "END" -> if (inGame) showResults()
        }
    }

    companion object {
        const val MAX_HEALTH = 100
        const val RESPAWN_MS = 5000L

        /** In practice mode the pretend opponent is back this soon after being knocked out. */
        const val PRACTICE_RESPAWN_MS = 1500L
        const val PRACTICE_ID = 99

        /** After taking a hit you can't shoot for this long. */
        const val STUN_MS = 3000L

        /** Pause before a freshly drawn gun can fire. */
        const val SWAP_MS = 300L

        /** A body-detector result older than this doesn't count as being on target. */
        const val AIM_FRESH_MS = 400L

        /** Sniper scope zoom steps. The camera's own limit caps the top end. */
        val ZOOM_LEVELS = floatArrayOf(2f, 3f, 4f, 6f, 8f, 10f)
        const val DEFAULT_ZOOM_INDEX = 2

        /** How much the camera zooms when you look down the sights. */
        const val PISTOL_AIM_ZOOM = 1.5f
        const val RIFLE_AIM_ZOOM = 2f

        /** Match lengths the host can pick, in minutes. */
        val MATCH_LENGTHS = intArrayOf(3, 5, 10)

        /** How many looks are averaged when a player is scanned. */
        const val SCAN_SAMPLES = 10

        /** With no clear view of their clothes, keep hitting the last player we hit for this long. */
        const val STICKY_TARGET_MS = 3000L

        /** In a team match a teammate has to look this much more like the body than any enemy to count as friendly. */
        const val FRIEND_MARGIN = 0.08f

        const val MAX_NAME_LENGTH = 12
        private const val PREF_NAME = "player_name"

        private val BUTTON_GREY = Color.argb(170, 40, 40, 40)
    }
}
