# Lan Lyrics

[![Build Android APK](https://github.com/allenhuang87/Bluerics/actions/workflows/android.yml/badge.svg)](https://github.com/allenhuang87/Bluerics/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84.svg)](#)

**Lan Lyrics** is an Android music player that streams your own music from a folder on your
home network and shows the lyrics on your car's Bluetooth display.

It is based on [Bluerics](https://github.com/h9wrd/Bluerics) by h9wrd (MIT). The lyrics search
and the Bluetooth lyrics code come from Bluerics; the SMB browsing and playback were added here.

## What it does

- **Play from your own server.** Enter the address, share name and folder of a NAS or a Windows
  share (SMB). No software needs to be installed on the server.
- **Find lyrics.** It first looks for a `.lrc` file with the same name as the song in the same
  folder. If there is none, it searches online (lrc.red, LRCLIB, KuGou). You can also search by
  hand and pick the right lyrics.
- **Show lyrics on the car display.** When the phone is connected to the car over Bluetooth, the
  current lyric line is shown on the head unit. Bluetooth AVRCP has no field for lyrics, so the
  line is written into the song title, which is how all car lyrics apps work.

## Setup

1. Go to **Settings** and tap **Add SMB source**.
2. Fill in the server address (for example `192.168.3.122`), the share name (for example `Music`)
   and the folder (for example `/` or `/华语`). Add the user name and password, or tick
   **Anonymous** for a share without a password.
3. Tap **Test connection**, then **Save**.
4. Open **Folders**, browse to an album and tap a song. The whole folder becomes the play queue.
5. Connect the phone to the car. The **Now playing** tab shows what the car display receives.

### Anonymous access

If your NAS or Windows share allows guest access, tick **Anonymous** and leave the user name and
password empty. The app first tries a true anonymous SMB session and then falls back to the Guest
account, so it works with most passwordless shares. For example, with a share at
`192.168.3.122`, set the server address to `192.168.3.122`, tick **Anonymous**, enter the share
name and folder, then tap **Test connection**.

## Settings worth knowing

- **Only when Bluetooth is connected**: lyrics are sent to the car only while a Bluetooth audio
  device is connected.
- **Change track ID on every line**: helps on head units that only refresh the title when the
  song changes. Turn it off if the car shows a new song for every line.
- **Car text layout**: chooses which field holds the lyric line and which holds the song title.
- **Global Bluetooth delay**: moves the lyrics earlier or later to match the audio delay.

## Build

The APK is built by GitHub Actions. Open the **Actions** tab, pick the latest successful
**Build Android APK** run and download the `LanLyrics-debug` artifact. It is a debug build, so
Android will ask you to allow installing from this source the first time.

To build locally you need JDK 17 and an Android SDK with platform 35:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

## Known limits

- Whether the head unit refreshes the title on every line depends on the car. This needs to be
  checked in the real car.
- The song title and artist are read from the file name (`Artist - Title.mp3`). Tags inside the
  audio file are not read yet.
- Only SMB shares are supported. WebDAV and NFS are not.

## License

Released under the [MIT License](LICENSE). Copyright (c) 2026 h9wrd for the original Bluerics code.
