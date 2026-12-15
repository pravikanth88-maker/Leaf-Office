# All files access (MANAGE_EXTERNAL_STORAGE) declaration

Play Console → App content → Sensitive permissions → All files access.

Play allows this permission for a small set of core uses; **document management / office apps that
need to find documents across storage** is the one that fits. Review can take a while, and Play may
ask for a video.

## Core functionality (paste this)

> Leaf Office is an offline office suite (PDF, Word, Excel, text). Its core feature is listing and
> opening the user's documents wherever they are stored: PDFs, .docx, .xlsx, .csv and .txt files in
> Download, Documents and their subfolders, including files saved there by other apps (browsers,
> email, messaging). The Storage Access Framework cannot give an app an overview of every document on
> shared storage, and the Download folder root cannot be granted through it on Android 11 and later.
> All files access is optional and asked for in context with an explanation; without it the app
> works through the system file picker and folders the user links. The app has no internet
> permission, so file contents never leave the device.

## Usage

- Permission is requested only when the user taps **Allow** on the "See all your documents" card or
  in Settings → Files and folders. It is never requested at startup.
- Used only to scan for document file types and open the ones the user taps.
- The user can revoke it at any time; the app keeps working with the picker and linked folders.

## Video (if asked)

Record about 30 seconds on a device: open Home → card "See all your documents" → Allow → system
settings toggle → back in the app the Downloads list fills with documents from subfolders → open
one.

## If Play refuses

Remove `MANAGE_EXTERNAL_STORAGE` from `app/src/main/AndroidManifest.xml`, ship, and rely on linked
folders (Settings → Files and folders → Link a folder), which use the Storage Access Framework and
need no declaration. Also hide the "See all your documents" card and the Settings "Allow" button (`feature/home/.../AllFilesAccess.kt` decides when they show), since they would open a settings page that no longer applies.
