# JRL

**An obstacle-awareness aid for blind and low-vision users, built on Ray-Ban Meta glasses.**

JRL streams video from Ray-Ban Meta smart glasses to an Android phone. The phone detects and tracks objects, estimates how far away they are and how fast they're approaching, and warns the user with vibrations. All processing runs on the phone. No video is saved or uploaded.

JRL is meant to supplement a white cane, guide dog, or orientation and mobility training. It does not replace them.

> Capstone project for CEN4090C, Miami Dade College, by Team JRL.
> The project was originally named AiSight. The package name (`com.CEN4090c.aisight`) and callback scheme (`aisightcapstone`) still use that name because they're registered with Meta.

---

## Features

- **Live video** from the glasses at 15 fps (504 × 896)
- **Object detection** on the phone with Google MediaPipe (EfficientDet-Lite0, 80 COCO classes)
- **Object tracking** with a ByteTrack-based tracker and Kalman filter, so each object keeps a stable ID across frames
- **Direction**: left, ahead, or right, based on which third of the frame the object is in
- **Distance estimate** in meters for objects of known height *(experimental: not yet calibrated)*
- **Time to contact**, estimated from how fast an object's box grows ("looming")
- **Color-coded boxes**: red when contact is less than 3 s away, yellow when approaching, green otherwise
- **Haptic alerts** on the phone in three patterns by distance, only when an object first appears or gets closer

## How it works

```
Ray-Ban Meta glasses ──(Bluetooth, Meta DAT)──▶ Frame conversion (I420 → Bitmap)
                                                     │            │
                                                     ▼            ▼
                                              Live preview   Object detection (MediaPipe)
                                                                  │
                                                                  ▼
                                                  Tracking (ByteTrack + Kalman)
                                                  IDs · distance · time to contact
                                                     │                    │
                                                     ▼                    ▼
                                            Box overlay on screen   Phone vibration
```

If the detector is still busy when a new frame arrives, that frame skips detection but still updates the preview. Detection always works on the newest frame, so delay never builds up.

### Haptic patterns

| Pattern | When |
| --- | --- |
| 1 short pulse | A new object, more than 3 m away or at an unknown distance |
| 2 short pulses | An object estimated 1.5–3 m away |
| 3 strong pulses | An object estimated 1.5 m away or closer |

Each object alerts once when it's first confirmed, and again only if it moves into a closer tier. At least 1.5 s must pass between alerts, or 0.65 s at the closest tier.

### Distance and time to contact

```
distance (m) = typical real height (m) × focal length (px) / box height (px)
time to contact (s) = box height / rate the box height grows
```

Distance is estimated for: person, car, bicycle, chair, bench, couch, dining table, fire hydrant, and potted plant. The focal length is currently a **placeholder (640 px)**, so distances are approximate. See [Calibrating distance](#calibrating-distance).

---

## Requirements

**Hardware**
- Ray-Ban Meta Wayfarer (Gen 2) glasses. Tested on model RW4012.
- An Android phone with Android 10 (API 29) or later, Bluetooth, and a vibration motor. Tested on a Google Pixel 7 Pro.

**Software**
- [Android Studio](https://developer.android.com/studio) (a recent stable version)
- JDK 11 or later
- The Meta AI app on the phone, signed in with a Meta account and paired with the glasses
- A [Meta Wearables Developer Center](https://wearables.developer.meta.com/) account, for release builds

---

## Getting started

### 1. Clone and open

```bash
git clone <repo-url>
```

Open the `android-app` folder in Android Studio and let Gradle sync.

### 2. Add the detection model

Download `efficientdet_lite0.tflite` from the [MediaPipe Object Detector page](https://developers.google.com/edge/mediapipe/solutions/vision/object_detector#models), then place it at:

```
android-app/app/src/main/assets/efficientdet_lite0.tflite
```

### 3. Set up the glasses for development

1. Pair the glasses in the Meta AI app.
2. In Meta AI, turn on **Developer Mode** for the glasses.
3. On the same screen, check **DAT SDK version**. If it says *Not installed*, tap **Install**, with Wi-Fi on.

In Developer Mode, `APPLICATION_ID` and `CLIENT_TOKEN` in `AndroidManifest.xml` can stay `0`.

### 4. Run

1. Connect the phone over USB or Wi-Fi debugging, then click **Run** in Android Studio.
2. In the app, tap **Connect glasses** and approve JRL in Meta AI.
3. Tap **Start stream** and approve camera access in Meta AI.
4. You should see live video, boxes around detected objects, and the "Seeing" list. The phone vibrates as objects appear.

---

## Project structure

```
android-app/app/src/main/
├── AndroidManifest.xml          Permissions, Meta DAT ID/token, callback scheme
├── assets/
│   └── efficientdet_lite0.tflite
└── java/com/CEN4090c/aisight/
    ├── AiSightApp.kt            Initializes Meta DAT at startup
    ├── MainActivity.kt          UI: buttons, status, preview, box overlay, permissions
    ├── StreamViewModel.kt       Session → camera → frames → detection → tracking → haptics
    ├── FrameProcessor.kt        MediaPipe object detection
    ├── ObjectTracker.kt         ByteTrack-based tracker, Kalman filter, distance, TTC
    └── DetectionHaptics.kt      Vibration tiers, cooldowns, alert-once logic
```

To swap the detection model, change only the inside of `FrameProcessor.processFrame()`. The rest of the app depends only on the `FrameDetections` it returns.

## Tuning

| Setting | File | Default |
| --- | --- | --- |
| Frame rate | `StreamViewModel.kt` (`FRAME_RATE`) | 15 fps |
| Detection confidence threshold | `FrameProcessor.kt` | 0.25 |
| Max objects per frame | `FrameProcessor.kt` | 10 |
| Score needed to start a track | `ObjectTracker.kt` (`highScore`) | 0.5 |
| Detections needed to confirm a track | `ObjectTracker.kt` (`minHits`) | 2 |
| How long a lost track survives | `ObjectTracker.kt` (`lostTimeoutMs`) | 1000 ms |
| Camera focal length | `ObjectTracker.kt` (`focalPx`) | 640 px (placeholder) |
| Typical object heights | `ObjectTracker.kt` (`KNOWN_HEIGHTS_M`) | see file |
| Haptic distance tiers | `DetectionHaptics.kt` | 1.5 m / 3.0 m |
| Haptic cooldowns | `DetectionHaptics.kt` | 1500 ms / 650 ms |

### Calibrating distance

1. Stand a person (or another object of known height) at a measured distance from the glasses.
2. Stream, and read the box height `h=` from Logcat (tag `AiSight`).
3. Compute `focalPx = boxHeightPx × distanceMeters / realHeightMeters`. `ObjectTracker.calibrateFocalPx()` does this math.
4. Repeat at a few distances, average the results, and set `focalPx`.

---

## Release builds and testers

Testers who don't have Developer Mode need a signed release build registered with Meta.

1. **Sign** the APK with the team release keystore (*Build → Generate Signed App Bundle or APK*). Never commit the keystore or its passwords.
2. **Register** the package name and the release key's SHA-256 signature (in base64url format) in the Meta Wearables Developer Center:
   ```bash
   keytool -exportcert -alias <alias> -keystore <keystore.jks> \
     | openssl sha256 -binary | openssl base64 | tr '+/' '-_' | tr -d '='
   ```
3. Put the real `APPLICATION_ID` and `CLIENT_TOKEN` in the release build. Don't commit them to the repo; inject them at build time with `manifestPlaceholders`.
4. Invite testers' Meta account emails to the **release channel**, then share the APK through **Firebase App Distribution**.

**To ship an update:** bump `versionCode` in `app/build.gradle.kts`, sign with the same keystore, and upload to Firebase. You only need a new Developer Center version if the package name, signature, Meta permissions, or SDK version change.

---

## Troubleshooting

| Problem | Fix |
| --- | --- |
| "Glasses need an update" / session ended by device | In Meta AI, open the app info → Developer Mode → check **DAT SDK version**. If it says *Not installed*, tap **Install**, with Wi-Fi on. |
| "All discovered devices powered off" | Take the glasses out of the case and put them on. |
| "Error opening link" after switching debug and release builds | Turn on Developer Mode, remove JRL in Meta AI → Settings → Apps, then reconnect. |
| Pairing stuck on "Searching" | Make sure the glasses aren't linked to another phone, and choose "Ray-Ban Meta" as the model. |
| Wireless debugging won't connect (macOS) | Turn on System Settings → Privacy & Security → Local Network for Android Studio and Terminal. |
| Meta rejects the app signature | Use SHA-256 in base64url with no padding (command above), not hex. |
| Objects mislabeled | A known limit of the stock COCO model. See [Known limitations](#known-limitations). |

---

## Known limitations

- Distance isn't calibrated yet, so distances and haptic tiers are approximate.
- The stock model knows only 80 COCO classes. Objects outside that list get mislabeled. All three MediaPipe models (EfficientDet-Lite0, EfficientDet-Lite2, SSD MobileNet-V2) behaved the same way in testing.
- Box colors use time to contact, while vibrations use distance.
- Errors appear only as text on screen. There's no vibration when the stream drops.
- Direction is shown on screen only. Vibrations don't say left or right.
- An obstacle that stays at the same distance alerts only once.
- Not tested with the screen locked or the app in the background.
- Tested on one phone (Pixel 7 Pro) and one glasses model only.
- Not yet tested with blind or low-vision users.

## Roadmap

- Calibrate the camera focal length and measure distance error
- Train a custom MediaPipe model on our own classes (doors, stairs, poles)
- A distinct vibration when the stream or detection fails
- Direction through haptics
- Keep running with the screen off (a foreground service)
- Testing with blind and low-vision participants

---

## Tech stack

Kotlin · Jetpack Compose (Material 3) · Kotlin coroutines and StateFlow · Meta Wearables Device Access Toolkit · Google MediaPipe Tasks Vision · Firebase App Distribution

## Credits and references

- [Meta Wearables DAT: Build Integration for Android](https://wearables.developer.meta.com/docs/develop/dat/build-integration-android/) and the [CameraAccess sample](https://github.com/facebook/meta-wearables-dat-android)
- [Google MediaPipe Object Detector](https://developers.google.com/edge/mediapipe/solutions/vision/object_detector)
- The tracker is adapted from [Roboflow Trackers: ByteTrack](https://trackers.roboflow.com/latest/trackers/bytetrack/) (Apache License 2.0)
- Zhang, Y., et al. (2022). *ByteTrack: Multi-Object Tracking by Associating Every Detection Box.* ECCV. [arXiv:2110.06864](https://arxiv.org/abs/2110.06864)

## Team

Team JRL, Miami Dade College, CEN4090C:

- [Raquel Canales, Lia Moua and Jose Villalobos]: Android app, glasses integration, tracking, distance
- [Raquel Canales, Lia Moua and Jose Villalobos]: AI / detection
- [Raquel Canales, Lia Moua and Jose Villalobos]: AI / detection

## License

[Add a license, or state that this is a class project with all rights reserved.]
