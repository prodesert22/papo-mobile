# Development

[Leia em português](development.pt-BR.md)

## Requirements

- A JDK, version 17 or newer, to start Gradle. The build itself uses JDK 21 and
  downloads it when it is not installed.
- The Android SDK. Point `ANDROID_HOME` at it, or create `local.properties` with
  `sdk.dir=/path/to/Android/Sdk`. Gradle downloads the SDK packages it needs
  once the SDK licenses are accepted.

## Build and install

```sh
git clone https://github.com/prodesert22/papo-mobile.git
cd papo-mobile
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Push notifications with the app closed need `androidApp/google-services.json`, the
client configuration of the app's Firebase project. The file is not in the
repository (it is git-ignored). Without it the build works and the app runs with push
off; with it Gradle applies the `google-services` plugin by itself. CI writes it from
the `GOOGLE_SERVICES_JSON` secret when that is set. The app registers with the
Firebase project ID from that file as `app_id`, so the server must have push turned
on with the credential of that same project. The fake backend only keeps the
registration (`/users/me/push-device`) without sending any push; it accepts any
`app_id` unless `FAKE_PUSH_APPS` lists the ones to accept.

GIF and sticker search in the emoji drawer needs a KLIPY API key, created in the
[KLIPY Partner Panel](https://partner.klipy.com/api-keys). Put it in `local.properties`
as `papo.klipyApiKey=<key>` or in the `KLIPY_API_KEY` environment variable; it goes
into `BuildConfig` and never into the repository. Without it the build works and the
drawer has only the emoji tab until someone saves a key of their own in the app's
settings (**GIFs and stickers**). The release workflow reads it from the `KLIPY_API_KEY`
secret and warns when that is missing. A test key allows about 100 requests a minute,
shared by everyone using the build.

## Checks

```sh
./gradlew :shared:testAndroidHostTest          # unit tests
./gradlew :androidApp:lintDebug                # Android lint
python3 -m unittest discover -s tools/tests    # tests for tools/release.py and the fake backend
tools/dev/run-device-tests.sh <serial>         # instrumented tests on one device
```

`adb devices` lists the serials. Use the script for the instrumented tests
instead of `connectedAndroidTest`: that task runs on every connected device and
uninstalls the app when it finishes.

## Servers for testing

On an emulator, a server running on your computer is reachable at
`http://10.0.2.2:<port>`. Without a server, `python3 tools/dev/fake_papo.py 8081`
starts a fake one that covers sign-in, text chat and message search, with the
users `ana` (`Senha@123`) and `bia` (`Senha@456`). It does not replace a real
server and has no voice calls. With `FAKE_PERMISSIONS=demo` it also has roles, channel
permissions and an owner (`dona`, `Senha@000`); the docstring of `fake_papo.py`
describes the scenario and how to load your own from a JSON file. `FAKE_VIDEO_DIR`
points it at a folder of videos to seed (served with `Range`), `FAKE_VIDEO_KBPS`
throttles them and `FAKE_VIDEO_401_ONCE=N` answers 401 to the N-th video request.
A message with a `https://videos.example.com/...` link gets a video embed about a second
later (`GET /embeds/{id}` and the `/embeds/{id}/video` relay, which serves a seeded video
with `Range`), and `FAKE_RELAY_502=1` makes the relay answer 502. `FAKE_AUDIO_DIR` seeds the audio files
of a folder in the `audio` channel, `FAKE_UPLOAD_KBPS` throttles uploads, and
`FAKE_YOUTUBE_ID` sets the id of the seeded YouTube embed (an invented one by default, which
YouTube answers as unavailable). The `embeds` and `galeria` channels hold link previews, GIFs,
moderation states and messages with several images and videos.

## Call diagnostics

`adb shell setprop log.tag.PapoStats DEBUG` before joining a call makes the app
write, every two seconds, one logcat line per audio and video stream with the
resolution, frame rate, bitrate, what limits the quality, the encoder or
decoder, freezes, NACK and PLI counts, loss and round-trip time, and one line
for the connection in use (candidate types and protocol, estimated bandwidth).
Read it with `adb logcat -s PapoStats`. The lines never carry addresses, ports,
user ids or credentials. `adb shell setprop log.tag.PapoStats INFO` turns it off
for the next call.

## Real-time diagnostics

`adb shell setprop log.tag.PapoWs DEBUG` makes the app write to logcat what the
real-time connection of each account does: when it is turned on and off (the
app going to the background and back), each attempt to connect with how long
it took, why it failed (the error class and, when the server refuses the
handshake, the HTTP status), how long the app waits before the next attempt,
why an open connection closed, and the HTTP status of each session renewal
(`POST /auth/refresh`). Each line starts with the first characters of the
account's local id, which the phone drew and the server never sees. Read it
with `adb logcat -s PapoWs`. The lines never carry cookies, server addresses,
user ids or message content. The property is read on every line, so it can be
turned on with the app open; `adb shell setprop log.tag.PapoWs INFO` turns it
off.

## iOS (experimental)

The iOS app lives in `iosApp/`. Its screens are written in SwiftUI; everything below
them (accounts, REST and WebSocket, the encrypted databases, the conversation store
and the view models) is the same Kotlin code as Android, compiled into the static
`Shared` framework. It is only built on macOS, with Xcode and
[XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`):

```sh
iosApp/generate.sh                     # writes iosApp/Papo.xcodeproj from project.yml
open iosApp/Papo.xcodeproj
```

Run `iosApp/generate.sh` again after adding or removing files in the app. Each Xcode
build compiles the Kotlin framework with Gradle and turns the strings of
`shared/src/commonMain/composeResources` into the iOS string catalogs with
`tools/ios_strings.py`. The databases use SQLCipher from Swift Package Manager in place
of the system sqlite; the app refuses to open a database when SQLCipher is not linked.

The checks, also on macOS:

```sh
./gradlew :shared:iosSimulatorArm64Test   # common and iOS Kotlin tests on the simulator
xcodebuild test -project iosApp/Papo.xcodeproj -scheme Papo -destination 'platform=iOS Simulator,name=<iPhone>'
```

The `PapoUITests` scheme drives the main flow (adding an `http://` server, opening a
channel, playing a voice message and a video, sending a message) against the fake
backend, seeded by `iosApp/scripts/seed_fake.py`; `.github/workflows/ios.yml`
starts it, runs the flow in the light and dark themes and keeps the screenshots. The
same workflow builds an unsigned `Papo-unsigned.ipa` for sideloading, which tools
such as AltStore, SideStore or Sideloader sign with the installer's own Apple ID.

This first version covers servers and accounts, the lock with Face ID, the channel and
direct conversation lists, text chat with images, files and server emoji, an emoji
picker for messages and reactions, user profiles with the direct conversation button,
editing your own profile and the
third-party licenses. Media in the chat follows Android: videos play inside the
message, audio plays inside it with the speed button and the bar at the top, voice
messages are recorded in the composer, animated GIF, APNG and WebP move, the viewer
pages through the images of a message with zoom up to 5× and saves to Photos, and
images respect the automatic download choice for the current network.

The conversation follows Android too: the composer suggests mentions and emoji at the
cursor, formats the selected text, writes embeds, marks attachments as spoilers, takes
pasted images and, on a hardware keyboard, sends with Enter; messages show the reply
they answer (a tap goes to it), link cards, the pin mark and who reacted, and a swipe
to the left replies while a double tap does what Settings chose. The typing line, the
day separators, the pinned list, the members of a channel, its name and topic, blocking
from a profile and your own status come from the same view models. With a KLIPY key (from
the build or entered in Settings) the emoji button also offers GIFs and stickers, and a
picked avatar or banner goes through the crop screen of `media/CropGeometry.kt`.
The home screen searches the server's messages with the Android filters, opens the
notifications inbox, switches conversations across accounts (also with Cmd+K) and
reopens the last conversation of the account.
Settings has the theme mode and presets of Android, the blocked users, the password
change, the double tap, the automatic
download per network, the KLIPY key and the cover of the app switcher preview (iOS does
not let an app block screenshots); the app language is chosen in the iPhone's own
Settings, which lists Portuguese, English and Spanish for each app.
Notifications are local (`UNUserNotificationCenter`): the shared dispatcher, with the
Android rules for muting, levels and content, posts what the open session receives while
the app is open or in the few seconds iOS gives it in the background, and a tap opens the
conversation at the message.

AVFoundation reads neither WebM nor Ogg, the containers of the voice messages the web
and Android record, so `media/OpusContainers.kt` takes the Opus packets out of them
and the iOS decoder of AudioToolbox turns them into WAV in memory
(`iosApp/Papo/Platform/OpusWavDecoder.swift`). No Kotlin Multiplatform library reads
these containers, and the iOS media libraries that do (VLCKit, FFmpeg builds) are
large and LGPL, for the single job of reading one audio track. iOS cannot encode Opus,
so voice messages recorded on iOS are AAC (`audio_*.aac`), which the other Papo clients
play. `:shared:exportLibraryDefinitions` lists the licenses from the iOS dependencies,
with SQLCipher, which comes from Swift Package Manager, described in
`iosApp/aboutlibraries`.

The rest follows Android as well: photos from the camera (kept in memory), two columns on
iPad, the notification level of a channel, the account's nickname, color and connected
devices, the update notice (iOS cannot install itself, so it opens the version's page),
calls over WebRTC (stasel/WebRTC, a Swift package of Google's libwebrtc; see
`shared/src/iosMain/.../platform/IosVoiceEngine.kt` and `iosApp/Papo/Platform/WebRtcBridge.swift`)
and the seven administration areas. Videos from the camera and the gallery can be
compressed before sending, YouTube embeds play inside the message (WebKit data only in
memory), "Share to Papo" comes from a Share Extension and calls share the screen through a
Broadcast Upload Extension; both extensions reach the app only through the App Group, under
the iOS exception of rule 8 in `AGENTS.md`. The release workflow also publishes the unsigned
`.ipa`, with the entitlements written by `ldid` so that AltStore or SideStore can register
the App Group (each extension takes one more App ID of the installer's account). Not on iOS:
push (a sideloaded app has no APNs), fetching messages in the background (the maintainer
decided against it) and the device audio when sharing the screen. The server bar on top of
the home screen shows each account's unread dot and mentions, switches accounts, reorders
by dragging and offers the Android server actions on a long press; Settings edits the
theme colors and gives a server its own theme. It has not been checked on an iPhone.

## Release builds

A release build is minified and needs a signing key; see
[releases/README.md](../releases/README.md) (in Portuguese).

## Project layout

`shared/` is the Kotlin Multiplatform module with almost all the code, including
the Compose interface; `androidApp/` is the Android application and `iosApp/` the
iOS one, with its own SwiftUI screens over the shared code. The service contract is
in [openapi.yml](../openapi.yml).

[AGENTS.md](../AGENTS.md) describes the layout in detail and the rules for
changing the code.
