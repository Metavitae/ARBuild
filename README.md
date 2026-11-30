# AR Build (working name)

A Kithe AR construction game for Android (project MECCANAR / BUILDAR in Drive: 03_Projects/MECCANAR).
Put a metal base on a real table through the camera, build with beams, plates and bolts,
and pass missions under real physics. Original work: no other kit's names, parts, colours or look.

- `engine/`: plain Kotlin rules (grid, pieces, bolts, picking, saving, missions) and the shake test
  on Bullet physics (Libbulletjme). `gradle :engine:test` checks it on any computer.
- `app/`: the Android game. Google AR (ARCore) where the phone has it, a workbench view where it does not.
  OpenGL ES 2 drawing, every shape and sound made in code.
- Build: `gradle :app:assembleDebug` (needs the Android SDK). Test-only signing key in `app/`.
- Automatic check: `adb shell am start -n com.metavitae.arbuild/.GameActivity --ez demo true --ez noar true`
  builds a sample tower and runs the shake test; results in logcat (tag ARBUILD).
