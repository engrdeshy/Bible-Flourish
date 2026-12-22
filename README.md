[![Build Status](https://img.shields.io/github/actions/workflow/status/engrdeshy/Bible-Flourish/android.yml?branch=master&color=blue)](https://github.com/engrdeshy/Bible-Flourish/actions)
![Languages](https://img.shields.io/badge/languages-Kotlin-blue.svg?longCache=true&style=flat)
[![API](https://img.shields.io/badge/API-21%2B-blue.svg?style=flat)](https://www.android.com/versions/lollipop-5-0/)
[![Apache License](https://img.shields.io/badge/license-Apache%20License%202.0-blue.svg?style=flat)](https://www.apache.org/licenses/LICENSE-2.0)

Bible Flourish
==============

Bible Flourish is a privacy-first continuation of Joshua for Android 5.0 and newer. It keeps the original package ID for upgrade compatibility while adding Android 16 support, verse cross-references, and opt-in daily reminders for the chapter you are reading.

See the [privacy overview](docs/PRIVACY.md) for how local reading data and optional notifications are handled.

A simple and easy-to-use Bible reader for your Android device, with minimalist design. It supports offline reading, multi-versions, full-text search, and many other features, while maintaining a small download and install size.

Download Bible Flourish from the [GitHub releases page](https://github.com/engrdeshy/Bible-Flourish/releases). Recent changes are listed [here](docs/CHANGELOG.md). Feel free to request new features or report bugs [here](https://github.com/engrdeshy/Bible-Flourish/issues).

### Sermon Notes

Open **Sermon Notes** from the reader menu and choose **+ New**. Select a passage of your draft to toggle bold, italic, underline or heading styles. Swipe the formatting bar for more tools. Choose **Done** to read the sermon and tap references such as John 3:16 or 1 Cor. 13:4. Back returns to the sermon. Use the overflow menu to pin a sermon or delete it.

### Back up before changing phones

Open **Settings → Backup & restore → Save backup to device or Drive**. Choose a password of at least 12 characters and keep it somewhere safe. The password cannot be reset. Save the encrypted .bfb file in a private folder. Use **Restore** on the new phone and check your records before erasing the old device. Download translations separately and set reminders again.

Older JSON files remain readable and legacy automatic sync is paused. If the old file contains newer records, choose **Restore → Old JSON file** before connecting sync. Make and verify a new encrypted backup before removing any older copies.

### Optional sync on Android 6 and later

Open **Settings → Google Drive & encrypted sync → Connect Google** on each device with Google Play services. Choose the same Google account and approve access. The app finds its own data automatically. The key is stored separately in the same Drive account. Anyone controlling that account could recover the data.

For a password only you know, choose **File sync → Create file** once. On other devices select **Use existing**, pick that same file and enter the password. Use a provider that supports persistent read and write access.

Android schedules network sync roughly hourly. Use **Sync now** before switching devices and let uploads finish. Avoid simultaneous edits. Deletions can reach all linked devices. Keep separate dated backups. To merge the last local pre-sync snapshot, turn off sync and choose **Recover**. See [Privacy](docs/PRIVACY.md).

In **Notes** or **Sermon Notes**, open the overflow menu, choose the multiple deletion action, select items and confirm after reviewing the count.

Main Features
-------------
* Download it for free, and read the Bible ads-free
* Read without network connection
* Small download and installation size
* Read multiple versions at the same time
* Full-text search
* Add bookmarks and highlights to your favorite verses
* Add your own notes
* Study with cross references, and Strong's Numbers
* Share verses with friends through your favorite social media, email, SMS, etc.
* Customize font size
* Day / night mode

We currently support tens of different translations, with more added regularly. A full list of available translations can be found [here](docs/TRANSLATIONS.md).

License
-------
    Copyright (C) 2023 Xizhi Zhu

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

        http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
