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

## 0.5.0
- Angle bracket: an L of two 3-hole arms (⌞ ⌟ ⌜ ⌝, facing left-right or front-back). Two bolts in each arm lock a right angle.
- Diagonal brace: slide from one frame corner to the opposite one on the same face; it bolts on at both ends.
  Its ends are real pivots, so the triangle it makes is what holds the frame (no shortcut rule).
- Mission 4, Drawbridge: a winch turns the deck's one front-back hinge bolt, lets go at 72°, and the deck must
  land level on the far bank. Demo extras for it: `--ei bolts 0` no hinge, `1` (or the default `2`) hinge, `3` locked.
- Hinged pieces now collide with what they hang from (they sit in their own layer, so only real contact counts).
