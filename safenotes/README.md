# Safe Notes

An offline notes app where every note is encrypted. Unlock with your fingerprint; a password is the backup way in.

## How it's protected

- **Encryption:** each note is its own file, encrypted with AES-256-GCM (a fresh random nonce on every save, and each file is tied to its note id so files can't be swapped or edited without it being noticed).
- **Vault key:** one random 256-bit key encrypts the notes. That key is stored only in encrypted form:
  - wrapped by your **password**, stretched with **Argon2id** (64 MB of memory, 3 passes, random salt), which makes guessing passwords very slow even on a powerful computer;
  - and, if fingerprint unlock is on, wrapped a second time by a key inside the phone's **secure hardware** (Android Keystore) that only works right after a strong fingerprint/face check. Android destroys that key if fingerprints are added or removed, and then the app asks for the password once.
- **Locks itself** the moment you leave the app or the screen turns off; the key is wiped from memory.
- **No screenshots**, and the app shows blank in the recent apps list.
- **Nothing leaves the phone:** no cloud, no Google backup. Internet is only used to check for app updates.
- Wrong passwords get slower each time.

## Backups

⋮ > **Save encrypted backup** writes one `.snb` file (still encrypted; it opens with the password you had when you made it). **Restore from backup** merges notes back in, and on a new phone the first screen offers to restore.

If you forget the password and fingerprint stops working, the notes can't be recovered by anyone.

## Update

Updates itself from this repo's Releases (`SafeNotes.apk`, `safenotes-version.json`).
