# Third-party assets

Assets committed to this repository that were not written for msgr, with their origin and license.

## Sounds (MSGR-20.1-ANDROID)

Copied byte for byte (never re-encoded) from Mixkit; SoundAssetsTest pins each file's sha256.

| Committed file | Mixkit file | sha256 | License |
| --- | --- | --- | --- |
| app/src/main/res/raw/notification.wav | mixkit-software-interface-start-2574.wav | 7323c6ced9605a9b8a406cd088550d06d1a39dc8d37c9abfe52b536482468ad5 | [Mixkit Sound Effects Free License](https://mixkit.co/license/#sfxFree) |
| app/src/main/res/raw/message_incoming.mp3 | mixkit-message-pop-alert-2354.mp3 | a5bff45cc4ce9af02afc9a0eb3c9b70fa1b5c31b8f686d5483fb43ffb9440f91 | [Mixkit Sound Effects Free License](https://mixkit.co/license/#sfxFree) |
| app/src/main/res/raw/message_outgoing.wav | mixkit-long-pop-2358.wav | 551c9e9a322d29efb24582b7465d8c5605338bd263d5c84eb93c148cf0648d48 | [Mixkit Sound Effects Free License](https://mixkit.co/license/#sfxFree) |

notification.wav is the "Messages" notification channel's sound; message_incoming.mp3 plays when a message arrives
while the app is open; message_outgoing.wav plays when a message is sent.

## Face fixture (MSGR-31.9-ANDROID)

A real photograph of two people, used only by the instrumented Blur faces tests (the on-device detector must find the two
faces in it; a drawn or synthetic face is not reliably detected). Committed in app/src/androidTest/assets, not shipped.

| Committed file | Origin | License | sha256 of the committed file |
| --- | --- | --- | --- |
| app/src/androidTest/assets/two-faces.jpg | Wikimedia Commons, [File:Phoenix young couple looking at artwork at Phoenix Art museum.JPG](https://commons.wikimedia.org/wiki/File:Phoenix_young_couple_looking_at_artwork_at_Phoenix_Art_museum.JPG), by Tomwsulcer | CC0 1.0 (public domain dedication) | 9e1311b3bafd4d4f29a3502c2f3ea4ad275ade98ca270ea76293dd10cf6e9a83 |

The file is Commons' 1280 px wide rendition of that photo (1280 x 960; sha256 of the download
796b1e7e71c471e60481aa027dd7988e91d808771f63fdb59a51ffc0f1b3cf0e) with every APPn and comment segment removed (no EXIF,
XMP, ICC or comment), and nothing else re-encoded. The two ground-truth face boxes are hand-annotated in
`CameraSendFixtures.twoFacesTruth`, normalized in the upright photo (woman 0.29, 0.29, 0.41, 0.47; man 0.57, 0.22, 0.69,
0.41; left, top, right, bottom). Other people are far behind them in the hall, much smaller than ML Kit's default minimum
face size; the tests assert that exactly two areas are found and that each overlaps one annotated face.
