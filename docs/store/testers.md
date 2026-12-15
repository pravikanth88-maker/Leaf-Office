# Closed testing (required for new personal accounts)

Google requires personal developer accounts created after November 2023 to run a **closed test with
at least 12 testers who stay opted in for 14 continuous days** before applying for production.

## Setting it up

1. Play Console → Test and release → Testing → Closed testing → Create track (e.g. "Friends").
2. Testers: create an email list with at least 12, better 15–20 (some drop out), Google accounts.
3. Upload `app-release.aab` to the track, add release notes, roll out.
4. Copy the opt-in link and send it to testers. Each tester must open the link, tap
   **Become a tester**, then install from Play.
5. Wait 14 days with ≥12 testers still opted in, then apply for production access
   (Dashboard → Apply for production). You'll answer questions about the test.

## Message to testers (edit before sending)

> Hi! I've built Leaf Office, a free PDF / Word / Excel app with no ads and no internet access.
> Google needs a few people to test it for two weeks before it can go public.
> 1. Open this link on your Android phone and tap "Become a tester": <opt-in link>
> 2. Install Leaf Office from the Play Store page it shows.
> 3. Keep it installed for 14 days and open a few documents now and then.
> If anything breaks or feels odd, reply to me with what you did and a screenshot.

## What to ask testers to try

- Open a PDF from email or the Files app; search it; highlight; save a marked-up copy
- Open an Excel file, edit a few cells and formulas, save, reopen in another app
- On a tablet: two documents side by side, minimize to the dock and back
- Settings → Animations: try the effects, and Off

## Feedback to collect for the production application

Note crashes (Play Console → Android vitals), issues fixed during the test, and versions uploaded.
Google asks about these when you apply.
