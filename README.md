# Malv30Nama

An unofficial 30nama client for Android TV, built with Kotlin and Jetpack Compose and made for the remote.

![Series page with seasons, episodes and the available sources](docs/detail.jpg)

> [!NOTE]
> This is a personal project. It is not affiliated with or endorsed by 30nama. It hosts no media, and you need your own 30nama account to watch.

## Features

- **Sign in** with a QR code, a username and password, or a session token.
- **Browse** by category, search with filters, and keep a watchlist and favorites.
- **Continue watching** from where you stopped, and go straight to the next episode.
- **Choose a source** yourself, or let the app pick one up to your preferred resolution. Direct files and HLS are both supported.
- **Subtitles** in one or two languages at once, with adjustable size, colour, background and position. More can be found through [SubDL](https://subdl.com).
- **Adapts to your TV** with settings for interface size and playback buffer.

## Requirements

- Android 7.0 (API 24) or newer
- A 30nama account
- A free SubDL key, only if you want to search for more subtitles

## Build

You need JDK 17 and the Android SDK.

1. Create `local.properties` in the project root. Git ignores this file.

   ```properties
   sdk.dir=/path/to/Android/sdk
   THIRTYNAMA_API_KEY=your_client_key
   ```

2. Build and install on a connected TV:

   ```sh
   ./gradlew assembleRelease
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```

### Keys

| Property | Required | Purpose |
| --- | --- | --- |
| `THIRTYNAMA_API_KEY` | Yes | Client key sent with every API request. Not included in this repository. |
| `SUBDL_API_KEY` | No | Default key for subtitle search. You can also add one in Settings. |
| `THIRTYNAMA_TOKEN` | No | Signs in automatically with a session token. |
| `THIRTYNAMA_USER`, `THIRTYNAMA_PASS` | No | Signs in automatically with an account. |

> [!WARNING]
> These values are compiled into the APK, and anyone who has the APK can extract them. Leave out your personal keys and login before you share a build.

## Tests

```sh
./gradlew testDebugUnitTest
```

## Credits

- Episode guide data from [TVmaze](https://www.tvmaze.com)
- Subtitle search by [SubDL](https://subdl.com)
- [Vazirmatn](https://github.com/rastikerdar/vazirmatn) font, under the SIL Open Font License

Made by [Mah-d](https://github.com/mahdi-malv).
