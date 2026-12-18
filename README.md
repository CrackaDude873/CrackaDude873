# RoadWatch

An offline Android app for a Pixel 9 mounted facing a road. It watches a road zone you draw on
the camera preview. When a vehicle enters the zone it sends an SMS. No servers, no laptop, no
subscription. Everything runs on the phone.

```
Camera (1 frame/s) → crop to road zone → AI detector (day) or headlight detector (night)
   → ignore parked or too-small vehicles → confirm over N frames → cooldown → SMS (+ photo saved)
```

## Build and install

1. Open the folder in **Android Studio** (Ladybug or newer). Let Gradle sync.
2. On the Pixel: Settings → About phone → tap *Build number* 7 times. Then Developer options →
   turn on *USB debugging*.
3. Plug the phone in and press **Run**. Or run `./gradlew installDebug`.

The model (`app/src/main/assets/efficientdet_lite0.tflite`, EfficientDet-Lite0 int8, COCO, 4.4 MB)
is already in the repo. It runs through **MediaPipe Tasks**, which uses Google's LiteRT (TFLite)
runtime.

## First-time setup on the phone

1. Launch the app. Allow **Camera** and **SMS**.
2. **Settings**: enter the phone number(s) that get alerts. Separate several with commas.
   Then tap **Set battery usage to Unrestricted** and allow it.
3. **Test SMS**: check that the text arrives.
4. **Edit zone**: drag the box over the road strip only. Drag inside the box to move it.
   Drag a corner or edge to resize it. Tap **Done**. Everything outside the box is shaded and
   never reaches the AI.
5. **Start**. The status panel shows `Clear`, then `Vehicle? 1/2`, then `ALERT SENT`, then
   `cooldown 59s`.
6. Optional: **Screen off** draws a pure-black screen. OLED black uses almost no power and makes
   no heat. The camera keeps running. Tap the screen to bring the view back.

To test at a desk, point the phone at a YouTube video of traffic on a monitor.

## What each phase of the plan became

| Plan item | Implementation |
|---|---|
| CameraX + model + permissions | `MainActivity`, `VehicleDetector`. Runtime permission request; an error screen links to app settings if a permission is denied |
| 1 FPS loop, ≥50% confidence, 60 s cooldown | `FrameAnalyzer` (throttled `ImageAnalysis`, keep-only-latest), `AlertEngine` |
| Silent SMS | `SmsAlerter`. `SmsManager`, splits long messages into parts, logs sent/failed per recipient |
| Draggable road zone (ROI) | `RoiOverlayView`. A shared CameraX `ViewPort` makes the analyzed frame match the preview exactly, so the box you draw is the exact pixels analyzed |
| 2-frame confirmation | `AlertEngine.confirmFrames`. Configurable |
| 2x/3x zoom | `zoomRatio` setting, applied with `CameraControl.setZoomRatio` |
| Screen on + dim | `FLAG_KEEP_SCREEN_ON` and brightness 1% while monitoring, plus the black *Screen off* curtain |
| Night fallback | `NightDetector`. Below a brightness threshold it switches to detecting new bright spots against an adaptive background. Fixed street lamps fade into the background; moving headlights don't |

### Improvements beyond the plan

- **Wide-strip tiling.** The model input is a 320×320 square. A long thin road strip squashed
  into a square distorts cars badly. Wide zones are cut into up to 4 overlapping square tiles,
  and the results are merged with non-max suppression.
- **Parked-car filter.** A box that stays in the same place for longer than *Treat as parked
  after* (default 20 s) is shown grey as "(parked)" and ignored. A car that pulls up still
  triggers once, when it arrives.
- **Minimum size filter.** Vehicles shorter than 15% of the zone height are ignored. This cuts
  out distant background traffic.
- **Thermal protection.** The app listens to Android's thermal status. It slows scanning to 2× or
  4× the interval when the phone gets hot, and can text you on *critical* overheating.
- **Low-battery SMS.** Sent once when the battery drops below 15% and isn't charging.
- **Alert photos.** An annotated JPEG of the zone is saved for every alert, so you can review
  false positives. The newest 300 are kept in
  `Android/data/com.roadwatch.app/files/Pictures/snapshots/`.
- **Event log.** Shown on screen and written to the app's private `events.log`, including
  crashes.
- **Auto-resume.** If monitoring was on when the app closed or crashed, it starts again on the
  next launch.
- **Configurable everything.** Labels (car/truck/bus/motorcycle, plus bicycle/person), message
  template (`{label} {score} {time}`), thresholds, interval, zoom, orientation.

## Field deployment checklist

- Mount on a sturdy tripod **in shade**. Direct sun on a Pixel will reach thermal throttling
  within an hour.
- Use a wall charger or a large power bank. A 1 FPS loop with a dimmed screen draws roughly
  1.5–2.5 W; measure your own setup before you rely on a power bank.
- Battery: Settings → Apps → RoadWatch → App battery usage → **Unrestricted**. The settings
  screen has a shortcut.
- Turn on Settings → Battery → *Adaptive Charging* / *Charging optimization*. This stops the
  battery sitting at 100% for days.
- Pick the zone so moving traffic crosses it, and parked spots fall outside it where possible.
- **About zoom on a base Pixel 9:** it has no telephoto lens, so 2x is a crop of the 50 MP main
  sensor. That works well for this. 5x needs the Pro.

## Limitations and next steps

- The app must stay in the foreground with the screen on. The *Screen off* curtain keeps that
  cheap. Camera access from a background service needs a foreground service with type `camera`.
  That would be the next step if you want a truly screen-off mode.
- SMS goes out through the phone's default SIM, and normal carrier SMS charges apply.
- The night detector is a heuristic. Tune *Darkness threshold* to your scene. Strong lights
  that flicker or sweep across the zone, like a passing flashlight, can trigger it.
- Accuracy can be improved by swapping in `efficientdet_lite2.tflite` (bigger and slower), or a
  model fine-tuned on your own road. Keep the file name or change `VehicleDetector.MODEL_FILE`.

## Project layout

```
app/src/main/java/com/roadwatch/app/
  MainActivity.kt      camera setup, UI, battery/thermal handling, alert dispatch
  FrameAnalyzer.kt     1-FPS loop: frame → upright ROI crop → detector → AlertEngine
  VehicleDetector.kt   MediaPipe/LiteRT EfficientDet-Lite0 + tiling + NMS
  NightDetector.kt     headlight detector for low light
  AlertEngine.kt       parked-car filter, multi-frame confirmation, cooldown (unit-tested)
  RoiOverlayView.kt    draggable/resizable road zone + detection boxes
  SmsAlerter.kt        SmsManager wrapper with sent-status logging
  SnapshotStore.kt     annotated alert photos
  EventLog.kt          on-screen + file log
  AppSettings.kt / SettingsActivity.kt
```

Run the logic tests with `./gradlew testDebugUnitTest`.
