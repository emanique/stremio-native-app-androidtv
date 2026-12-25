# Stremio Native for Android TV

A native Stremio client in Kotlin and Jetpack Compose, with ExoPlayer and MPV, and a streaming
server written in Rust inside the app.

It is based on [Stremio Mobile for Android](https://github.com/stremio-native/stremio-android) by
Matthew Shaji (perpetus), whose history is kept in this repository. It is a community project, not
an official Stremio app.

There is a sibling repository for phones and tablets: https://github.com/emanique/stremio-native-app-android

## Install

On the TV, open the browser or an app such as Downloader, and get the APK from
[the latest release](https://github.com/emanique/stremio-native-app-androidtv/releases/latest):

- `...-armeabi-v7a-release.apk`: 32-bit boxes, such as the Xiaomi Mi Box
- `...-arm64-v8a-release.apk`: 64-bit boxes and TVs

Android asks once for permission to install apps from that source.

The app looks for new versions in the releases of this repository.

## Streaming server

A new install uses the server inside the app. To use a
[central server](https://github.com/emanique/stremio-native-central-server) instead, go to
Settings > Streaming Server and press "Search for servers on the network", or type its address.

## Build

Needs JDK 21 and the Android SDK (platform 37, NDK 29.0.13846066).

```bash
git clone --recurse-submodules https://github.com/emanique/stremio-native-app-androidtv
cd stremio-native-app-androidtv
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The server inside the app is built apart, before the app (needs Rust, `cargo-ndk` and vcpkg; see
`.github/workflows/release.yml` for the exact steps). Without it a new install stops at "stream_server
JNI library is unavailable":

```bash
.github/scripts/build-stream-server.sh arm64-v8a
```

## Releases

Pushing a tag such as `v1.3.0` builds everything and publishes the signed APKs. It needs three
repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` (of the keystore and
of the key) and `ANDROID_KEY_ALIAS`.

## Folders

- `app/`: the app
- `stream-server/`: the streaming server (MIT), based on [stream-server](https://github.com/stremio-native/stream-server)
- `streamio-core-kotlin/`: Kotlin bridge to the Stremio core (submodule)
- `third_party/mpv-android-lib/`: MPV for Android, see its LICENSE
