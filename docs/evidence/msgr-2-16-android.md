# MSGR-2.16-ANDROID — implementation evidence

Ticket: a profile picture picked from a portrait camera photo is uploaded upright.

## Cause

A camera stores unrotated landscape pixels plus an EXIF Orientation tag. `AvatarImage.prepare` decoded the picked photo
with `AttachmentBitmaps.decode` and re-encoded it with `Bitmap.compress`, which writes pixels only. The tag was dropped
and nothing turned the pixels, so the avatar lay on its side for every viewer. Sent photos are not affected:
`ImageSanitizer` reads `ExifInterface.rotationDegrees` and turns the bitmap before it re-encodes.

## Decision

Reuse `ImageSanitizer`'s rotation step instead of a second copy. `turnUpright` (which recycles its source as soon as the
rotated copy exists, and returns the same instance for 0 degrees) is now `internal`, and the inline
`open().use { ExifInterface(it).rotationDegrees }` read became `ImageSanitizer.rotationDegrees(open)`, used by
`sanitize`, `sanitizeOriginal` and `AvatarImage.prepare`. Behaviour of the sent-photo path is unchanged.
`CaptureDecoding.kt` keeps its own private `turned()` (MSGR-31.19); merging it is out of scope. Mirrored orientations
(2, 4, 5, 7) are not handled, as in `ImageSanitizer`. Avatars already uploaded sideways stay sideways: no migration.
`AvatarImage.decode` (the display decode at `DISPLAY_EDGE`) is untouched, since uploaded avatars are now upright.

`prepare` now opens the picked URI three times (orientation, bounds, pixels). `ProfileRoute`'s lambda re-opens the
content resolver each time, so this is safe.

## Tests

`ProfileAvatarOrientationTest` (instrumented, JUnit 4) feeds `AvatarImage.prepare` a 1024x512 stored-landscape JPEG from
`CameraSendFixtures.quadrantJpeg` (quadrants red/green/blue/yellow as TL/TR/BL/BR, GPS and device tags planted) and
decodes the output at full size. Colours are sampled at the quadrant centres, per-channel tolerance 40.

| Test | Expectation | Pre-fix | Post-fix |
| --- | --- | --- | --- |
| `orientation6_isPortraitWithUprightCorners` | 256x512, TL blue, TR red, BL yellow, BR green | red | green |
| `orientation3_isUpsideDownCorrected` | 512x256, TL yellow, TR blue, BL green, BR red | red | green |
| `orientation8_isPortraitWithUprightCorners` | 256x512, TL green, TR yellow, BL red, BR blue | red | green |
| `orientation1_keepsDimensionsAndOrientation` | 512x256, TL red, TR green, BL blue, BR yellow | green | green |
| `noExif_keepsDimensionsAndOrientation` | same as 1, fixture with no Orientation tag | green | green |
| `everyOrientation_carriesNoLocationAndFitsTheCap` | no GPS, no orientation tag left, under 1 MiB, longest edge <= 512 | green | green |
| `notAnImage_isStillRefused` | `IOException("not a usable avatar")` | green | green |

Pre-fix messages (production code unchanged, test added only):

```
orientation 6: 512x256, expected 256x512 expected:<(256, 512)> but was:<(512, 256)>
orientation 8: 512x256, expected 256x512 expected:<(256, 512)> but was:<(512, 256)>
orientation 3: top-left is argb(255, 220, 30, 30), expected argb(255, 230, 210, 30) (yellow)
```

The 180 degree case keeps its dimensions, so only its corner colour went red. The first pre-fix run also showed
`noExif_keepsDimensionsAndOrientation` red, which was a wrong test precondition, not the fix's concern: for a JPEG with
no Orientation tag `ExifInterface.getAttribute` answers "0", not null. The precondition now reads
`getAttributeInt(TAG_ORIENTATION, ORIENTATION_UNDEFINED) == ORIENTATION_UNDEFINED`.

Commands (cwd = the worktree, through `test_lifecycle.py run ... --resource device --`):

```
./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ProfileAvatarOrientationTest --console=plain
```

Emulator: Gradle managed device `mediumPhoneApi35` (API 35). A JVM test cannot prove this: Robolectric here has no native
graphics, so Bitmap pixels and rotation are not real.

## Policy gap

`scripts/ci/ui-policy.json` maps neither `profile/AvatarImage.kt` nor `attachments/ImageSanitizer.kt` to a test, and the
focused receipt records `test-inventory-needs-policy-update` for the new class (still selected as a changed test,
`fullSuitePending`). That is a gate-tooling change this ticket does not name, so it is left for a follow-up.

## Manual step (AC4)

`docs/manual-tests.md` section "MSGR-2.16-ANDROID — profile picture from a portrait camera photo": take a portrait photo
with the system camera, set it as the profile picture, check the Profile screen and the picture on a second device.
It needs two real phones and a real msgr-server, so it is **pending** until a human runs it. Whether the camera writes
Orientation 6 decides whether the photo exercises the fix at all, so the record asks for the stored value.

## Results

- Post-fix, `ProfileAvatarOrientationTest` (7) and `AttachmentExifStripTest` (1, covers `ImageSanitizer.sanitize` after
  the visibility change): 8 tests on `mediumPhoneApi35_0`, 0 failures
  (`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-mediumPhoneApi35_0-_app-.xml`).
- `./gradlew :app:detekt :app:ktlintCheck :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` is clean.
- The pre-fix and post-fix runs used the class filter directly (iteration runs). The full gate, through `/quality-gate`
  with `ui-tests.py --mode focused`, is the lane's separate step.
