# Bible Flourish privacy

Bible Flourish keeps records in private app storage. It includes no advertising or analytics trackers. Android automatic backup is disabled. Clearing app storage or uninstalling removes local records and device keys.

## What you choose to back up

Backup and sync include verse notes, bookmarks, highlights, reading progress, sermons, contacts, addresses, prayer requests and follow-up discussions. Downloaded translations and reminder schedules are excluded. Sync also stores identifiers and revision information for deleted records. Only upload information you have permission to store.

## Encryption and access

New backups use AES-256-GCM. Manual exports and file sync derive an encryption key from your password with PBKDF2. Keep the password safe. The app cannot reset it. Your chosen file provider handles sharing and retention. File sync retains access to the chosen document and protects the saved key with Android Keystore.

Optional Google sync uses the selected account and requests only [Drive app data access](https://developers.google.com/workspace/drive/api/guides/appdata). Bible Flourish uses this access to find, read and update its own hidden sync data and recovery key. It keeps the account identifier locally. Google stores both the encrypted records and the separate key so another authorized device can restore automatically. This does not protect against access by the provider or someone controlling the account. Choose password-protected file sync if you need to keep the key outside Drive.

## Retention and recovery

Turning off sync stops scheduled runs on this device. It leaves local records, the pre-sync recovery snapshot, remote files and copies on other devices intact. Disconnect other devices separately. Manage Google access in your Google account and hidden app data in Drive settings. Keep a verified backup before removing data. Deleting the recovery key can make synchronized data inaccessible.

New local pre-sync snapshots use a device key. Older plaintext snapshots may remain until replaced. Previous JSON exports and sync documents remain unencrypted wherever you saved them. Restore any newer records, verify an encrypted backup and manage old copies separately.

## Other permissions

Bible resources use network access. Reminders use optional notifications. The app restores enabled schedules after restart. Scripture links open the installed translation locally.
