# Yard Shooter

A first person shooter you play in the yard through your phone cameras.
"Yard Shooter" is a working title.

## First version (this one)

Two phones, one gun, a health bar, and hit detection. Nothing else yet.

- **Aim** with the crosshair. It turns red on a body and gold on a head.
- **Fire** with the red button or either volume key.
- **A hit** is a human body under the crosshair when you fire. No markers or bibs.
  Body shot 25, headshot 50, health 100.
- **12 shots**, then a 2 second reload. Knocked out players are back after 5 seconds.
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
3. More weapons.

## How it ships

Every push to `main` runs `.github/workflows/android.yml`: it builds the APK, signs it with
`signing/release.jks` (password in the `KEYSTORE_PASSWORD` secret) and publishes it as the
latest GitHub release. The app checks that release when it opens and offers "Update now".

## Layout

- `MainActivity.kt` — screen, camera, game rules
- `PoseAim.kt` — is there a body under the crosshair?
- `Net.kt` — phone-to-phone link
- `HudView.kt` — crosshair, health, ammo, score
- `Updater.kt` — auto-update from GitHub releases
- `Sfx.kt` — sounds
