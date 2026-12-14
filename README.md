<p align="center">
  <img src="store/graphics/feature-graphic-1024x500.png" alt="Syndicate: Prove it. Together." width="720">
</p>

<h1 align="center">Syndicate</h1>

<p align="center">
  <b>The accountability app you can't lie to.</b><br>
  Commit to a mission, prove it with a live photo, let your friends and an AI check it,<br>
  and keep distracting apps locked until the work is done.
</p>

<p align="center">
  <a href="https://github.com/muxtorjon-not-here/Syndicate/releases/latest/download/Syndicate-2.1.0.apk"><b>⬇️ Download the APK (Android 8.0+)</b></a>
  &nbsp;·&nbsp;
  <a href="#-see-it-in-action">▶️ Watch the demo</a>
  &nbsp;·&nbsp;
  <a href="#-screenshots">📱 Screenshots</a>
  &nbsp;·&nbsp;
  <a href="#-how-it-works">🧠 How it works</a>
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="Firebase" src="https://img.shields.io/badge/Firebase-Auth%20%2B%20Firestore-FFCA28?logo=firebase&logoColor=black">
  <img alt="Gemini" src="https://img.shields.io/badge/AI-Gemini-8E75B2?logo=googlegemini&logoColor=white">
  <img alt="Version" src="https://img.shields.io/github/v/release/muxtorjon-not-here/Syndicate?label=version">
</p>

---

## ▶️ See it in action

<table>
<tr>
<td width="340" align="center">
  <img src="docs/demo.gif" alt="Demo: creating a mission, then the Syndicate, Lock and profile screens" width="320">
</td>
<td>

**In this 30-second demo, recorded on a Pixel 7 emulator:**

1. **Today**: Ember the flame, your level, streak and daily quests
2. **New mission**: a concrete action, a time window and how you'll prove it
3. **Commit**: the mission joins today's list (max 3 open), +5 XP
4. **Syndicate**: your private squad, invite code, weekly raid and proof feed
5. **Lock**: the friction engine, blocked apps and your earned unlock time
6. **You**: stats, activity heatmap and 18 badges to earn

**Try it yourself:** grab the [APK](https://github.com/muxtorjon-not-here/Syndicate/releases/latest/download/Syndicate-2.1.0.apk), open it on any Android phone and tap *Install*. No sign-up needed.

</td>
</tr>
</table>

## 💡 The problem

Most habit and to-do apps let you tick a box and lie to yourself. Willpower alone loses to an infinite feed. Syndicate adds what actually changes behaviour:

| Principle | What Syndicate does |
|---|---|
| **Implementation intentions** | Every mission needs a concrete action, an exact time window and a proof. Max 3 open at once (the *Rule of 3*). |
| **Proof, not promises** | Proof is a **live camera photo** stamped with the time and mission. No gallery uploads. |
| **Social accountability** | Friends in your *Syndicate* review your proof: **Verify** it or **Call B.S.** |
| **AI as a backstop** | No friends online? A Gemini vision check scores the photo so your streak still counts. |
| **Friction, not willpower** | A pause screen stands in front of Instagram, TikTok, YouTube and others until you've earned unlock minutes. |
| **Game loop** | XP, levels, streaks with Streak Freezes, daily quests, supply drops, badges and a weekly squad raid. |

## 📱 Screenshots

<p align="center">
  <img src="store/graphics/screenshots/1-welcome.png" width="200" alt="Welcome">
  <img src="store/graphics/screenshots/2-today.png" width="200" alt="Today">
  <img src="store/graphics/screenshots/3-syndicate.png" width="200" alt="Syndicate">
  <img src="store/graphics/screenshots/4-focus.png" width="200" alt="Focus session">
</p>
<p align="center">
  <img src="store/graphics/screenshots/5-pause-screen.png" width="200" alt="Pause screen over a blocked app">
  <img src="store/graphics/screenshots/6-lock.png" width="200" alt="Lock engine">
  <img src="store/graphics/screenshots/7-you.png" width="200" alt="Profile and badges">
</p>
<p align="center"><sub>Welcome · Today · Syndicate · Focus · Pause screen · Lock · You</sub></p>

## ✨ Features

**Commit**
- Up to 3 open missions, each with an exact time and a proof type
- Natural time input ("5pm - 6pm") plus one-tap Morning / Afternoon / Evening chips
- **Plan it for me**: AI turns a big goal into concrete daily missions

**Prove**
- Live CameraX capture, stamped with the time and mission title
- Friends verify (+15 unlock minutes for the owner) or call B.S. (penalty)
- AI proof auditor gives each photo a confidence score (green / amber / red)

**Focus**
- Full-screen deep-work timer with random check-ins that prove you're still there
- Focus time earns unlock minutes

**Lock**
- A foreground service watches which app is open and draws a pause screen over blocked apps
- A short breathing challenge before you can get past it
- Spend earned minutes to unlock, or use one free pass a day
- Schedules: always, school hours, work hours or evenings

**Stay with it**
- Ember, a flame mascot who reacts and grows as you level up
- Streaks, Streak Freezes, daily quests, surprise supply drops, ranks and badges
- Weekly leaderboard and shared raid with your Syndicate
- Home-screen widget and share cards

## 🧠 How it works

```mermaid
flowchart LR
    A[Commit a mission] --> B[Live photo proof]
    B --> C{Who checks it?}
    C -->|Friends| D[Verify or Call B.S.]
    C -->|Nobody online| E[Gemini AI audit]
    D --> F[XP, streak and unlock minutes]
    E --> F
    F --> G[Spend minutes to get past the pause screen]
    G --> A
```

### Architecture

- **Single-activity MVVM**: `MainActivity` + Compose Navigation, `StateFlow` ViewModels, one `SyndicateRepository`
- **Offline first**: all state lives in DataStore; Firebase (anonymous Auth + Firestore) syncs squads and proofs when available. With no Firebase config the app still runs fully in solo mode.
- **Friction engine** (`service/BlockerService.kt`): a `specialUse` foreground service polls `UsageStatsManager` every 800 ms for `ACTIVITY_RESUMED` events and attaches a `TYPE_APPLICATION_OVERLAY` view through `WindowManager`. It does **not** use an AccessibilityService.
- **AI** (`data/ai/`): `GoalDecomposer` (goal to missions) and `ProofAuditor` (multimodal photo check) call Gemini, and fall back to a local heuristic when offline so they never block the user.
- **Background**: WorkManager for engagement nudges, an `AppWidgetProvider` for the Ember home-screen widget.

```
app/src/main/java/com/syndicate/app/
├── data/        models, repository, game engine, AI (Gemini)
├── service/     BlockerService (friction lock), focus notifications
├── notify/      WorkManager nudges
├── widget/      home-screen Ember widget
└── ui/          daily, camera, syndicate, lock, profile, onboarding, celebrate, ember, theme
```

### Tech stack

Kotlin 2.2 · Jetpack Compose (Material 3) · Navigation Compose · CameraX 1.4 · Coil · DataStore · WorkManager · Firebase Auth & Firestore · Gemini API · UsageStatsManager · WindowManager overlays

## 🛠️ Build from source

Requirements: Android Studio (recent), JDK 17+, Android SDK 37.

```bash
git clone https://github.com/muxtorjon-not-here/Syndicate.git
cd Syndicate
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
```

Optional:
- **Multiplayer**: add your own Firebase project's `app/google-services.json` and publish [`firestore.rules`](firestore.rules). Without it, the app runs in solo mode.
- **AI in debug builds**: put `GEMINI_API_KEY=...` in `local.properties`, or enter a key in the app.

## 🔒 Privacy

No ads. Your Syndicate is private to its members. Proof photos are only shared with your squad. See the [privacy policy](store/privacy-policy.html).

---

<p align="center">Built with Kotlin and Jetpack Compose · <a href="https://github.com/muxtorjon-not-here/Syndicate/releases">All releases</a></p>
