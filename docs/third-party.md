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
