# Yard Shooter

A first person shooter you play in the yard through your phone cameras.
"Yard Shooter" is a working title.

## What's in it

Up to six phones held sideways, three guns, and hit detection by camera.

**Starting a match**

- Everyone types a **name**. One phone taps **Host game**, the rest tap **Join game**.
  The phones link directly (Bluetooth and Wi-Fi Direct): no router or internet needed.
- The host picks the **mode** (free for all, or teams), the **guns** (all, pistols only, rifles only,
  snipers only) and the **length** (3, 5 or 10 minutes). In a team match each player picks red or blue.
- With **three or more players**, each one is **scanned** first: tap their name and point the phone at
  them. The game notes the colours of their clothes, and that is how it tells who you hit.
- **Practice on my own** runs without a second phone, against a pretend target.

**Playing**

- **Aim** with the crosshair. It turns red on a body and gold on a head.
- **Fire** with the red button or either volume key.
- **A hit** is a human body under the crosshair when you fire. No markers or bibs.
- **Three guns**, picked from the bar at the top. Each keeps its own ammo.

  | Gun | Shots | Body | Head | Fires |
  |---|---|---|---|---|
  | Pistol | 12 | 25 | 50 | one per press |
  | Rifle | 30 | 12 | 24 | keeps firing while held |
  | Sniper | 5 | 75 | 100 | one slow shot at a time |

- **Aim**: with the pistol or rifle, the AIM button brings the gun up to your eye to look down the
  sights, and zooms the camera a little (pistol 1.5x, rifle 2x through its red dot).
- **Sniper scope**: the SCOPE button zooms the real camera in. Plus and minus step the zoom
  through 2x, 3x, 4x, 6x, 8x and 10x, up to whatever the phone's camera allows.
- **Land a hit** and that player's name and health bar pop up above the crosshair for a moment.
- **Take a hit** and you can't shoot for 3 seconds. You can still be hit during that time.
- **Knocked out**: the screen says who got you and with what. You're back after 5 seconds with full ammo.
  Every knock-out shows in a list on everyone's screen.
- **Teams**: shots at a teammate don't count.
- **When the clock runs out** every phone shows the **leaderboard**: kills and deaths, best first,
  and the winning team in a team match. Then it's back to the room for another match.

## Known limits of this version

- Telling players apart by clothes can't split two players dressed alike, and a big change in light
  between the scan and the match (sun to deep shade) can throw it. Nothing here has been tried with
  three or more players yet.
- The body detector finds one person at a time, and needs light. Night play is not solved yet.
- Range depends on the camera and the light. It has to be measured in the yard.
- Every phone has to be on the same version of the game.
- Android only. iPhones need a separate build.

## Next

1. Shared map: every phone tracks its own position (ARCore), all starting from the same spot.
   That would tell players apart by where they are, not what they wear, and is what the pickups need.
   It replaces the whole camera system, so it is a step to take and test by itself.
2. Hovering pickups: weapons and ammo floating at spots in the yard that you walk up to.

## How it ships

Every push to `main` runs `.github/workflows/android.yml`: it builds the APK, signs it with
`signing/release.jks` (password in the `KEYSTORE_PASSWORD` secret) and publishes it as the
latest GitHub release. The app checks that release when it opens or comes back to the front and offers
"Update now"; the start screen also has a **Check for updates** button that says what it found.
The repo has to be public for that to work. Android asks the player to confirm each install.

## Layout

- `MainActivity.kt` — screens, camera, the room, the match rules
- `GameConfig.kt` — match modes, gun sets, teams, and what is kept about each player
- `Signature.kt` — tells players apart by the colours of their clothes
- `PoseAim.kt` — is there a body under the crosshair?
- `Net.kt` — phone-to-phone link: one host, up to five joiners
- `HudView.kt` — crosshair, sniper scope, health, ammo, score
- `GunSprites.kt` — draws the gun in your hands
- `tools/gun-art/` — the 3D models and renderer the gun pictures come from (not part of the app build)
- `Weapon.kt` — the three guns and their numbers
- `Updater.kt` — auto-update from GitHub releases
- `Sfx.kt` — sounds
