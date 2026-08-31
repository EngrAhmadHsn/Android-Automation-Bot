# Dragon City Bot — Android scaffold

This is an Android Studio project that replicates your desktop `pyautogui`
bots on-device, without root. It's a scaffold with **one working bot ported
end-to-end (Terra Breed)** so you can see the whole pipeline before
replicating it for the other nine.

## Why this couldn't be a straight "conversion"

| Desktop (`pyautogui`/`tkinter`)          | Android equivalent used here                                   |
|---|---|
| `pyautogui.locateOnScreen()`             | `MediaProjection` screen capture → frame handed to Python/OpenCV |
| `pyautogui.click()`                      | `AccessibilityService.dispatchGesture()` (needs user opt-in in Settings) |
| `ctypes.windll.user32` message boxes     | Android `Notification` / Activity UI |
| `tkinter` dialogs for cycle count        | `MainActivity` (hardcoded to 5 cycles right now — see below) |
| Loose `.png` files in a folder           | `app/src/main/assets/bots/<bot_name>/*.png` |

Your `locate_and_click()` + `bot_cycle()` pattern maps almost 1:1 onto
`ScreenCaptureService.runBotCycles()` — same idea (search, click, sleep,
repeat), just capturing frames via MediaProjection instead of grabbing the
desktop directly, and dispatching taps via AccessibilityService instead of
`pyautogui.click`.

## Project layout

```
app/src/main/
├── java/com/dragoncitybot/
│   ├── MainActivity.kt              # permission flow, kicks off the bot
│   ├── BotAccessibilityService.kt   # tap(x, y) — the pyautogui.click() replacement
│   ├── ScreenCaptureService.kt      # capture loop + state machine (the bot_cycle() port)
│   └── BotSequence.kt               # loads a bot's step list from assets/bots/*.json
├── python/
│   └── image_match.py               # cv2.matchTemplate, the locateOnScreen() replacement
└── assets/bots/
    ├── terra_breed.json             # ported from terra_breed_bot.py
    └── terra_breed/                 # <- put your re-captured mobile PNGs here
```

## Setup

1. Open this folder in Android Studio (Koala+ recommended).
2. Add a device/emulator target running API 26+ (physical device strongly
   preferred — MediaProjection + AccessibilityService behave inconsistently
   on emulators, and Dragon City on an emulator is its own can of worms).
3. **Chaquopy licensing**: this project uses the Chaquopy Gradle plugin to
   embed Python. Check current terms at https://chaquo.com/chaquopy/ before
   distributing this outside personal/dev use — the terms may have changed
   since this was written.
4. Sync Gradle. First sync will download a Python distribution + pip-install
   `numpy` and `opencv-python-headless` for `arm64-v8a`; it's slow the first
   time.
5. Re-capture Terra Breed's template images **from the mobile app**, not
   from your existing desktop screenshots (different DPI/scale/art), and
   drop them into `app/src/main/assets/bots/terra_breed/` with the exact
   filenames listed in `terra_breed.json`.
6. Install & run. In the app:
   - Tap **"Enable Accessibility Service"** → find "Dragon City Bot" in the
     list → turn it on. (This is the permission Android requires for any
     non-root app to simulate taps — same category of permission screen
     readers use.)
   - Tap **"Grant Screen Capture + Start Bot"** → accept the system screen
     recording prompt. The bot starts immediately and a persistent
     notification appears.
   - Switch to Dragon City. The bot keeps running via the foreground
     service; tap **Stop** on the notification (or the in-app Stop button)
     to end it.

## Building from the command line (no Android Studio)

Everything below assumes Linux/WSL; adjust paths for macOS.

### 1. Install OpenJDK 17

```bash
sudo apt update && sudo apt install -y openjdk-17-jdk unzip
java -version   # confirm 17.x
```

### 2. Install the Android commandline tools

```bash
mkdir -p ~/android-sdk/cmdline-tools
cd ~/android-sdk/cmdline-tools
# Get the current download URL from https://developer.android.com/studio#command-tools
curl -o cmdline-tools.zip <COMMANDLINE_TOOLS_URL>
unzip cmdline-tools.zip
mv cmdline-tools latest   # sdkmanager expects this exact "latest" folder name

export ANDROID_HOME=~/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools
```

Add the three `export` lines to your `~/.bashrc` so they persist.

### 3. Install the SDK packages this project needs

```bash
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0" \
           "ndk;25.2.9519653"
```

The NDK version must match `ndkVersion` in `app/build.gradle` — check
Chaquopy's current docs (https://chaquo.com/chaquopy/doc/current/android.html)
for the range your plugin version supports before assuming `25.2.9519653`
is still right.

### 4. Install Gradle

AGP 8.5.0 (pinned in the root `build.gradle`) needs Gradle 8.7+.

```bash
sudo apt install -y gradle   # or use SDKMAN: sdk install gradle 8.7
gradle -version
```

### 5. Point Gradle at your SDK

```bash
cd DragonCityBot
mv local.properties.template local.properties
sed -i "s|/home/YOUR_USER/android-sdk|$HOME/android-sdk|" local.properties
```

### 6. Build

```bash
gradle assembleDebug
```

First run downloads Chaquopy's Python distribution and pip-installs
`numpy`/`opencv-python-headless` for `arm64-v8a` — expect several minutes.
Output APK:

```
app/build/outputs/apk/debug/app-debug.apk
```

### 7. Install on a connected device

```bash
adb devices          # confirm your phone shows up (USB debugging enabled)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Notes on this path vs. Android Studio

- No Gradle wrapper is included in this scaffold, since generating a valid
  `gradle-wrapper.jar` requires either running Gradle once yourself or
  Studio. Once you have system Gradle working per above, run `gradle wrapper
  --gradle-version 8.7` inside the project to generate `./gradlew` if you'd
  rather standardize on that afterward.
- Logcat replaces the desktop scripts' terminal `print()` statements for
  watching what the bot is doing: `adb logcat | grep ScreenCaptureService`.
- If `assembleDebug` fails on a Chaquopy/NDK mismatch, that's almost always
  the `ndkVersion` pin above being stale — check the Chaquopy docs link and
  update both the installed NDK package and `ndkVersion` to match.

## Porting the other nine bots

For each remaining script (`dragon_rescue_bot`, `skip_6h_bot`,
`food_farm_bot`, `league_auto_combat_bot`, `watch_dtv_ad_bot`,
`watch_greenhouse_ad_bot`, `arena_auto_lose_bot`, `terra_hatch_bot`,
`collect_gold_food_bot`):

1. Create `assets/bots/<bot_name>.json` — translate each
   `locate_and_click(...)` call into a step object (`template`,
   `confidence`, `click`, `delay_after_ms`). Nested `if` chains (like
   `terra_breed_bot.bot_cycle`) → `"required_to_advance": true`. Flat
   `tasks = [...]` lists (like `collect_gold_food_bot.bot_cycle`) →
   `"required_to_advance": false`.
2. Drop the re-captured mobile PNGs into `assets/bots/<bot_name>/`.
3. Change `EXTRA_BOT_NAME` in `MainActivity.kt` (or build a proper picker
   UI — the current one hardcodes `"terra_breed"` for clarity).

A few bots need extra logic beyond the generic JSON step-runner and will
need small Kotlin additions, not just a config file:

- **`collect_gold_food_bot`** — has drag gestures between islands
  (`pyautogui.dragTo`). Add a `GestureDescription` with a multi-point
  `Path` and longer `StrokeDescription` duration in
  `BotAccessibilityService` (a `drag(from, to, durationMs)` method
  alongside `tap`).
- **`arena_auto_lose_bot`** — clicks fixed coordinates, not images
  (`select_dragon_1`, `sort_select`, etc., all tuples). Those coordinates
  were captured for a 1920x1080 desktop window and **will not transfer** to
  a phone screen — you'll need to either re-derive them as a fraction of
  screen width/height, or replace them with image-based steps like the
  rest of the bots.
- **`league_auto_combat_bot` / `dragon_rescue_bot`** — branch on which of
  several mutually-exclusive images is present each loop (ad reward
  variants, red vs. normal "skip all" button, etc.). The current step
  runner assumes one template per step; these need a small "try each of
  these N templates, act on whichever matches" step type.

## Known limitations of this scaffold

- **Screen resolution assumption**: templates must be recaptured at your
  test device's actual resolution/DPI. Unlike the desktop version's fixed
  "1920x1080 only" note in your README, phones vary a lot — either build
  per-device template sets or scale templates against
  `DisplayMetrics.density` before matching.
- **Polling rate**: `runBotCycles` captures and matches at ~2fps
  (`Thread.sleep(500)` between attempts) to keep CPU/battery reasonable.
  Tighten this if a step needs faster reaction.
- **No cycle-count/bot picker UI yet** — `MainActivity` hardcodes
  `terra_breed` / 5 cycles. Swap in a `Spinner` (like your `tkinter`
  `OptionMenu`s) once you're happy with the pipeline.
- **Detection risk**: AccessibilityService-driven automation is generally
  easier for a game's client to flag than desktop pixel-botting. Same
  ToS-risk category as the original repo, just worth restating for mobile.
