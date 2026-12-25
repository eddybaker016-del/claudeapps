# Safe Notes

An offline app for notes and saved passwords where everything is encrypted. Unlock with your fingerprint; a password is the backup way in.

## How it's protected

- **Encryption:** each note is its own file, encrypted with AES-256-GCM (a fresh random nonce on every save, and each file is tied to its note id so files can't be swapped or edited without it being noticed).
- **Vault key:** one random 256-bit key encrypts the notes. That key is stored only in encrypted form:
  - wrapped by your **password**, stretched with **Argon2id** (64 MB of memory, 3 passes, random salt), which makes guessing passwords very slow even on a powerful computer;
  - and, if fingerprint unlock is on, wrapped a second time by a key inside the phone's **secure hardware** (Android Keystore) that only works right after a strong fingerprint/face check. Android destroys that key if fingerprints are added or removed, and then the app asks for the password once.
- **Locks itself** the moment you leave the app or the screen turns off; the key is wiped from memory.
- **No screenshots**, and the app shows blank in the recent apps list.
- **Nothing leaves the phone:** no cloud, no Google backup. Internet is only used to check for app updates.
- Wrong passwords get slower each time.

## Passwords

The **Passwords** tab holds a name, website, username, password and notes for each site, encrypted exactly like the notes. Passwords are always shown in full once the app is unlocked. Tap + to add one by hand (it can make a strong password for you), the pin to keep it at the top, and the copy buttons to copy. A copied password is kept out of the clipboard preview and wiped after about a minute. When you change a password, the one before it is kept as "Previous password".

### Import from Firefox

1. On the computer, in Firefox: menu > **Passwords**, then the three dots at the top right > **Export Passwords…**. This saves a `.csv` file.
2. Copy that file to the phone with a USB cable. It isn't encrypted, so don't email it or put it online.
3. In Safe Notes: ⋮ > **Import passwords from Firefox**, pick the file, and say yes to deleting it afterwards. Delete the computer's copy too.

Importing again later only adds what's new or changed. A password changed more recently in Safe Notes is left alone. Password files from Chrome work too.

## Backup: everything in one encrypted file

In the list, ⋮ > **Save everything to encrypted file** puts every note and password into one `.snb` file, encrypted with your app password (AES-256-GCM, password through Argon2id). No extra password to type. The save screen lets you put it in phone storage, Google Drive or any other cloud app on the phone. **Send everything encrypted** hands the same file to the share sheet (Drive, email...). The fingerprint is never in the file, so it only opens with the password.

To restore, tap the file in Files or Drive and choose Safe Notes, or use ⋮ > **Restore from encrypted file**, and enter your app password (the one you had when the file was saved). Notes are merged in (the newer copy of a note wins). On a new phone, the first screen offers to restore; that password stays the app password there.

If you forget the password and fingerprint stops working, the notes can't be recovered by anyone.

## Update

Updates itself from this repo's Releases (`SafeNotes.apk`, `safenotes-version.json`).
