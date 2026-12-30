# Privacy

TundraScope reads your vehicle through a Bluetooth OBD2 adapter and shows the readings on your phone
and car screen. It has no account, no analytics, no advertising and no internet access: the app does
not request the Internet permission, so it cannot send anything off the phone by itself.

## What stays on your phone

- Settings, the chosen adapter, trip history and the odometer total, in the app's private storage.
- CSV logs and scan reports, only when you start one, in the app's Documents folder
  (`Android/data/com.autoscope.obd/files/Documents`).

Uninstalling the app deletes all of it.

## Sharing

A log or scan report leaves the phone only when you tap Share and pick where it goes. The app that
receives it handles it under its own privacy policy.

## Permissions

| Permission | Used for |
|---|---|
| Bluetooth, Bluetooth connect | Talking to the OBD2 adapter you pair |
| Foreground service, notifications | Keeping the connection and logging alive while you drive |
| Display over other apps ("Appear on top") | Opening the app when the phone connects to the truck, if you grant it |
| Vibrate | Alerts |

Spoken alerts use the phone's text-to-speech engine, which is governed by that engine's own policy.

Nothing is shared with the developer or any third party.
