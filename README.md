<p align="center">
  <img src=".github/readme/banner.png" alt="Stremio Native Android TV App" width="100%">
</p>

<p align="center">
  <a href="https://github.com/emanique/stremio-native-app-androidtv/releases/latest"><img alt="Latest version" src="https://img.shields.io/github/v/release/emanique/stremio-native-app-androidtv?style=for-the-badge&label=version&color=be185d"></a>
  <img alt="Android TV 7.0+" src="https://img.shields.io/badge/Android_TV-7.0%2B-334155?style=for-the-badge&logo=android&logoColor=white">
  <img alt="Kotlin Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Jetpack_Compose-334155?style=for-the-badge&logo=kotlin&logoColor=white">
  <img alt="Player ExoPlayer + MPV" src="https://img.shields.io/badge/Player-ExoPlayer_%2B_MPV-334155?style=for-the-badge">
</p>

<p align="center">
  <a href="https://github.com/emanique/stremio-native-central-server">🟣 Central Server</a> ·
  <a href="https://github.com/emanique/stremio-native-app-windows">🔵 Windows App</a> ·
  <a href="https://github.com/emanique/stremio-native-app-android">🟢 Android App</a> ·
  <b>🩷 Android TV App</b> ·
  <a href="https://github.com/emanique/stremio-native-local-server">🟠 Local Server</a>
</p>

**A native Stremio client for TVs and TV boxes**, in Kotlin and Jetpack Compose, with a streaming server written in Rust inside the app.

> **🇵🇹 Português:** app nativa para Android TV e boxes, com servidor próprio incluído. Também funciona com o servidor central na rede de casa: em Settings → Streaming Server, carregue em “Search for servers on the network”.

## ✨ Features

| | |
| --- | --- |
| 🛋️ **Made for the TV** | Menus, search, details and player follow the remote control |
| 📅 **Calendar** | New episodes of the series in your library, month by month |
| 🎬 **Two players** | ExoPlayer and MPV, with hardware decoding |
| ⭐ **Featured now** | A highlight at the top of Home, as in the other apps |
| 🎞️ **MyPlaylist** | The films kept by the chosen server, as a catalogue in every account and profile |
| ▶️ **Continue Watching** | Opens the source the server already has, also for a film started on another device (central server 1.0.8 or newer) |
| 💬 **Subtitles** | Size, colours and position, and live Portuguese ones made by the central server |
| 👥 **Profiles** | Those of the account; sub-profiles get the add-ons of the main one and keep their own |
| 📊 **Server Config** | Dashboard, cache and settings of the server, without leaving the app |

## 🧩 The Stremio Native ecosystem

Five repositories, one system. Each app works alone with the server it has inside, or together with the central server of the house. The highlighted box is this repository.

```mermaid
flowchart TB
    subgraph screens["📺 Where you watch"]
        direction LR
        win["🔵 Windows App"]
        phone["🟢 Android App"]
        tv["🩷 Android TV App"]
        web["🌐 Any browser"]
    end
    central["🟣 Central Server<br/>films, web player, subtitles, conversion"]
    local["🟠 Local Server<br/>shared streaming engine"]

    win & phone & tv -->|"home network"| central
    web -->|"web player"| central
    local -.->|"built into"| win & phone & tv
    local -.->|"base of"| central

    style central fill:#7c3aed,color:#ffffff,stroke:#7c3aed,stroke-width:1px
    style win fill:#1d4ed8,color:#ffffff,stroke:#1d4ed8,stroke-width:1px
    style phone fill:#15803d,color:#ffffff,stroke:#15803d,stroke-width:1px
    style tv fill:#be185d,color:#ffffff,stroke:#facc15,stroke-width:5px
    style local fill:#c2410c,color:#ffffff,stroke:#c2410c,stroke-width:1px
    style web fill:#475569,color:#ffffff,stroke:#475569
```

Solid lines are used while you watch; dotted lines are code shared when each project is built.

| Repository | What it does |
| --- | --- |
| 🟣 [Central Server](https://github.com/emanique/stremio-native-central-server) | Keeps the films on one computer and serves them to the whole house, with a web player for any browser |
| 🔵 [Windows App](https://github.com/emanique/stremio-native-app-windows) | Desktop app for Windows 10 and 11 |
| 🟢 [Android App](https://github.com/emanique/stremio-native-app-android) | App for phones and tablets |
| 🩷 **Android TV App** (this one) | App for TVs and TV boxes, used with the remote control |
| 🟠 [Local Server](https://github.com/emanique/stremio-native-local-server) | The streaming engine: inside the three apps, and the base of the central server |

### What each screen can do

| | 🔵 Windows | 🟢 Android | 🩷 Android TV | 🌐 Web player |
| --- | :---: | :---: | :---: | :---: |
| Works without a central server | ✅ | ✅ | ✅ | |
| Finds the central server on the network | ✅ | ✅ | ✅ | comes from it |
| MyPlaylist: the films the server keeps, in every account | ✅ | ✅ | ✅ | ✅ |
| Continue Watching uses the source the server already has | ✅ | ✅ | ✅ | ✅ |
| Server Config: dashboard, cache and settings | ✅ | ✅ | ✅ | ✅ |
| Live Portuguese subtitles, made by the central server | ✅ | ✅ | ✅ | ✅ |
| Video converted by the central server when needed | ✅ | ✅ | ✅ | ✅ |
| Updates | by itself | by itself | by itself | with the server |

## 🚀 Install

1. On the TV, open the browser or an app such as Downloader and go to [the latest release](https://github.com/emanique/stremio-native-app-androidtv/releases/latest).
2. Get the APK for your device:

   | File | For |
   | --- | --- |
   | `…-armeabi-v7a-release.apk` | 32-bit boxes, such as the Xiaomi Mi Box |
   | `…-arm64-v8a-release.apk` | 64-bit boxes and TVs |

3. Open it. Android asks once for permission to install apps from that source.
4. Sign in with your Stremio account.

> [!NOTE]
> The app looks for new versions in the releases of this repository, and Android asks you to confirm each one.

## 🔗 Use it with the central server

A new installation uses the server inside the app, so there is nothing to set up. To share one library between all your screens:

1. Install the [Central Server](https://github.com/emanique/stremio-native-central-server) on a computer that stays on.
2. In the app, open **Settings → Streaming Server** and press **Search for servers on the network**, or type the address.
3. Choose the server that was found. The one inside the app then stays off.

## 🛠️ Build

Needs JDK 21 and the Android SDK (platform 37, NDK 29.0.13846066).

```bash
git clone --recurse-submodules https://github.com/emanique/stremio-native-app-androidtv
cd stremio-native-app-androidtv
.github/scripts/get-server.sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

`get-server.sh` downloads the server already compiled from the [Local Server](https://github.com/emanique/stremio-native-local-server), in the version written in `server.txt`. Without it, a new install stops at "stream_server JNI library is unavailable".

| Path | |
| --- | --- |
| `app/` | The app, with the same code as the [Android App](https://github.com/emanique/stremio-native-app-android) |
| `server.txt` | The version of the streaming server |
| `streamio-core-kotlin/` | Kotlin bridge to the Stremio core (submodule) |
| `third_party/mpv-android-lib/` | MPV for Android, see its LICENSE |

### Publish a version

Pushing a tag `vX.Y.Z` builds the app and publishes the signed APKs. It needs three repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` (of the keystore and of the key) and `ANDROID_KEY_ALIAS`.

## 📄 Credits

Based on [Stremio Mobile for Android](https://github.com/stremio-native/stremio-android) by Matthew Shaji (perpetus), whose history is kept in this repository.

---

<p align="center"><sub>Community project, not affiliated with or endorsed by Stremio.</sub></p>
