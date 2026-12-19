# Yard Shooter

A first person shooter you play in the yard through your phone cameras.
"Yard Shooter" is a working title.

## What's in it

Two phones held sideways, three guns, a health bar, and hit detection.

- **Aim** with the crosshair. It turns red on a body and gold on a head.
- **Fire** with the red button or either volume key.
- **A hit** is a human body under the crosshair when you fire. No markers or bibs.
- **Three guns**, picked from the bar at the top. Each keeps its own ammo.

  | Gun | Shots | Body | Head | Fires |
  |---|---|---|---|---|
  | Pistol | 12 | 25 | 50 | one per press |
  | Rifle | 30 | 12 | 24 | keeps firing while held |
  | Sniper | 5 | 75 | 100 | one slow shot at a time |

- **Sniper scope**: the SCOPE button zooms the real camera in. Plus and minus step the zoom
  through 2x, 3x, 4x, 6x, 8x and 10x, up to whatever the phone's camera allows.
- **Take a hit** and you can't shoot for 3 seconds. You can still be hit during that time.
- **Land a hit** and the other player's health bar pops up above the crosshair for a moment.
- **A gun in your hands**: rendered 3D pictures of each gun, with recoil and a muzzle flash.
- **Health 100.** Knocked out players are back after 5 seconds with full ammo.
- **Host / Join** links two phones directly (Bluetooth and Wi-Fi Direct). No router or internet needed.
- **Practice on my own** runs without a second phone, to try the aiming.

## Known limits of this version

- Two phones only. With one opponent, a body in the crosshair can only be them.
  Three or more needs the shared map (below) to tell who was hit.
- The body detector finds one person at a time, and needs light. Night play is not solved yet.
- Range depends on the camera and the light. It has to be measured in the yard.
- Android only. iPhones need a separate build.

## Next

1. Shared map: every phone tracks its own position (ARCore), all starting from the same spot.
   That gives "who did I hit" for up to six players.
2. Hovering pickups: weapons and ammo floating at spots in the yard that you walk up to.

## How it ships

Every push to `main` runs `.github/workflows/android.yml`: it builds the APK, signs it with
`signing/release.jks` (password in the `KEYSTORE_PASSWORD` secret) and publishes it as the
latest GitHub release. The app checks that release when it opens or comes back to the front and offers
"Update now". The repo has to be public for that to work.

## Layout

- `MainActivity.kt` — screen, camera, game rules
- `PoseAim.kt` — is there a body under the crosshair?
- `Net.kt` — phone-to-phone link
- `HudView.kt` — crosshair, sniper scope, health, ammo, score
- `GunSprites.kt` — draws the gun in your hands
- `tools/gun-art/` — the 3D models and renderer the gun pictures come from (not part of the app build)
- `Weapon.kt` — the three guns and their numbers
- `Updater.kt` — auto-update from GitHub releases
- `Sfx.kt` — sounds
