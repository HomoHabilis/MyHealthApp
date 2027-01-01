# MyHealthApp

A personal Android app that reads health data straight from a Garmin Forerunner over Bluetooth, without a Garmin account and without a cloud. It is not made or endorsed by Garmin.

**Status: first test version.** It pairs, downloads the watch's files, stores them encrypted and shows them as graphs, trends and insights, including breathing, blood oxygen, VO2 max and training load where the watch records them. Water, alcoholic drinks and blood pressure can be logged by hand. The sync works with a Forerunner 255; sleep and activity files from a real watch are still to be tested.

## Privacy

- The app has no internet permission, so Android does not let it send data anywhere.
- Files are encrypted with a key in the phone's secure hardware that works for 30 minutes after a fingerprint, strong face unlock or PIN. Unlocking the phone counts. Otherwise the app asks. Removing the phone's screen lock destroys the key and makes the stored data unreadable.
- Android backups are off. Uninstalling the app deletes its data.
- The technical log lists connection steps, file types and sizes, and no health values.

## Install

1. Open the latest successful run under **Actions > Build**, download **MyHealthApp**, and unzip it on the phone. GitHub asks you to sign in.
2. Open `app-debug.apk` and allow the install. Android 14 or newer is required, and the phone needs a screen lock. If Play Protect says it has not seen the developer before, choose **Install anyway**.

If Android refuses a later version because its signature differs, uninstall the app first. That deletes its stored data, which it can then download again as far as the watch still holds it.

## First sync

1. Sync the watch once with Garmin Connect, then open its **App info > Permissions > Nearby devices** in Android's settings and choose **Don't allow**. Turn Bluetooth off and on. The watch gives its sync link to one app at a time. Allow the permission again to go back to Garmin Connect.
2. Open MyHealthApp and tap **Connect watch**. If the watch is not paired with the phone yet, open **Phone > Pair Phone** in the watch's settings.
3. Keep the app open and the watch close. The first sync can take long. If it stops, sync again: files that arrived are kept.

The app never deletes or archives anything on the watch, so Garmin Connect can still collect the same data later.

## Watch app

`watch/` holds an app for the Forerunner 255 in Garmin's Monkey C. It logs water, drinks and blood pressure with the buttons, also without the phone nearby, and shows charts of them and the insights from the phone.

- **Exchange with the phone:** after a sync, MyHealthApp stays connected while it is on the screen. The watch app's web requests travel over that Bluetooth link, and MyHealthApp answers them itself. Their address ends in `.invalid`, which exists nowhere, so nothing reaches the internet if another app holds the link.
- **Privacy:** the watch keeps its entries, totals for four weeks, twelve blood pressure readings and the insights. This copy is not encrypted, because the watch offers no key that only its owner can use.
- **Install:** in the phone app, open the menu and choose **Install the watch app**. It copies the app over Bluetooth, and only to a Forerunner 255.
- **Status:** tested in Garmin's simulator, not yet on a real watch.

## Build

`gradle :garmin:test` runs the protocol tests and needs only a JDK (17). `gradle :app:assembleDebug` also needs the Android SDK.

The **Watch app** workflow builds `watch/` with Garmin's Connect IQ SDK, runs its tests in the simulator and takes pictures of every screen, filled with invented numbers.

## Licence

AGPL-3.0, because the Bluetooth protocol code is adapted from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge). See [NOTICE.md](NOTICE.md).
