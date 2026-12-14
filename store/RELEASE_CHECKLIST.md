# Going live

The app is built and signed. These steps need your accounts, so they can't be done from the code.

## Before anyone else installs it

1. **Publish the security rules.** Firebase Console > Firestore Database > Rules. Paste `firestore.rules`, then Publish. Test mode rules expire about 30 days after you turned them on (roughly November 22), and the app stops syncing when they do. Test with two phones afterwards.
2. **Back up the upload key.** Copy `syndicate-upload.jks` and `keystore.properties` somewhere safe. Without them you can't update the app. They're git-ignored.
3. **Rotate your Gemini keys.** They were pasted into chat. Put the new one in Firestore `config/beta` as `sharedApiKey`, and set a spending limit on it. Every signed-in user can read that document, so anyone determined could copy the key. For a large launch, move the AI calls behind a Cloud Function.
4. **Replace `REPLACE_WITH_YOUR_SUPPORT_EMAIL`** in `store/privacy-policy.html` and `store/delete-account.html`, then host both pages (GitHub Pages is free).

## Play Console

1. Create a developer account ($25, one time), and verify your identity.
2. Create the app, then upload `app/build/outputs/bundle/release/app-release.aab`.
3. Fill in the store listing from `store/LISTING.md`. Images are in `store/graphics/`.
4. Complete App content with `store/PLAY_CONSOLE_ANSWERS.md`.
5. Personal accounts created after November 13, 2023 must run a closed test with at least 12 testers, opted in for 14 days in a row, before applying for production. Your 10 friends plus 2 more would cover this.
6. Apply for production access, then roll out.

## Known limits

- **Accounts are anonymous.** Reinstalling or changing phones starts a new account. Adding Google sign-in is the top item for the next update.
- **Teammate alerts are checked about every 30 minutes** by the phone itself, because real push needs a paid Cloud Functions backend.
- **Rewards are written by the app**, so a modified app could cheat minutes. Fine at this size. A backend would close it.
