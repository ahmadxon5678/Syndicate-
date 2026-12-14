# Play Console answers

Paste these when Play Console asks. Check them against the current form wording.

## Foreground service: specialUse

Syndicate is a user-enabled digital wellbeing tool. When the user turns on Friction Lock, a foreground service watches which app is in front and shows a pause screen over apps the user chose to block. It needs to run continuously and immediately because the pause must appear the moment a blocked app opens, which WorkManager and other deferred APIs can't do. None of the standard foreground service types cover this. The ongoing notification tells the user the lock is running, and they can turn it off in the app at any time.

## Usage access (PACKAGE_USAGE_STATS)

Used only to detect when an app on the user's own blocked list opens, and to show the user their time on those apps. The data stays on the device and is never uploaded. The app shows a disclosure explaining this before opening Android's settings screen.

## Display over other apps (SYSTEM_ALERT_WINDOW)

Used only to show the pause screen on top of apps the user chose to block. The app shows a disclosure before opening Android's settings screen.

## Camera

Used to take live proof photos of completed missions. Required for the app's core feature.

## Data safety

| Data | Collected | Shared | Purpose | Optional |
|---|---|---|---|---|
| Name (display name) | Yes | Visible to the user's Syndicate | App functionality | No |
| User IDs (anonymous account ID) | Yes | No | App functionality, account management | No |
| Photos (proof photos) | Yes | Visible to the user's Syndicate; may be sent to Google Gemini or Groq for an automated check | App functionality | No |
| App activity (missions, streaks, XP, lock on or off) | Yes | Visible to the user's Syndicate | App functionality | No |
| Device info (model, Android version) | Only in feedback the user sends | No | Analytics, bug fixing | Yes |
| Screenshots in feedback | Only if the user attaches one | No | Bug fixing | Yes |
| Installed apps | Read on the device only, not collected | No | Lets the user choose apps to block | n/a |

- Data is encrypted in transit: yes.
- Users can request deletion: yes, in the app under You > Account > Delete my account.
- Usage access data never leaves the device.

## Account deletion URL

Play needs a web page as well as the in-app option. Host `store/delete-account.html` and paste its URL.

## User-generated content

Proof photos are shared only inside private groups joined by invite code. Users can report a teammate and hide their posts from the feed's menu, and can leave a group at any time.

## Sign-in for reviewers

No login is needed. The app creates an anonymous account on first launch.
