package com.yardshooter.app

import android.graphics.Color

/** How the match is played. The host picks these on the start screen. */
enum class GameMode(val label: String) {
    FFA("Free for all"),
    TEAMS("Teams")
}

/** Which guns are allowed in the match. */
enum class WeaponSet(val label: String, val allowed: List<Weapon>) {
    ALL("All weapons", listOf(Weapon.PISTOL, Weapon.RIFLE, Weapon.SNIPER)),
    PISTOLS("Pistols only", listOf(Weapon.PISTOL)),
    RIFLES("Rifles only", listOf(Weapon.RIFLE)),
    SNIPERS("Snipers only", listOf(Weapon.SNIPER))
}

object Teams {
    val NAMES = arrayOf("RED", "BLUE")
    val COLORS = intArrayOf(Color.rgb(255, 69, 58), Color.rgb(64, 156, 255))
}

/** One player in the room, as this phone knows them. */
class Player(val id: Int, var name: String, var team: Int) {
    /** Host only: the network handle of this player's phone. */
    var endpoint: String? = null

    /** What this player looks like to the camera (clothing colours), from the scan before the match. */
    var look: FloatArray? = null

    var health = 100

    /** Knocked out until this time. */
    var downUntil = 0L
    var kills = 0
    var deaths = 0
}
