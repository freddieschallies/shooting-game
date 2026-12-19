package com.yardshooter.app

/**
 * The three guns. Health is 100, so the damage numbers read as a percentage.
 *
 * The order here is the order of the models in GunRenderer.
 */
enum class Weapon(
    val label: String,
    val magSize: Int,
    val bodyDamage: Int,
    val headDamage: Int,
    /** Shortest time between shots. */
    val intervalMs: Long,
    val reloadMs: Long,
    /** Keeps firing while the trigger is held. */
    val auto: Boolean,
    /** How hard the gun kicks on screen, 0..1. */
    val kick: Float
) {
    PISTOL("PISTOL", 12, 25, 50, 280L, 1400L, false, 0.8f),
    RIFLE("RIFLE", 30, 12, 24, 110L, 2300L, true, 0.5f),
    SNIPER("SNIPER", 5, 75, 100, 1400L, 3000L, false, 1.0f)
}
