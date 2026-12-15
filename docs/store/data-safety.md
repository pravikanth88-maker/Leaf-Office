# Data safety form answers

Play Console → App content → Data safety.

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | Not applicable (no data collected; the app has no internet permission) |
| Do you provide a way for users to request that their data is deleted? | Not applicable (no data collected). On-device data is removed by clearing storage or uninstalling. |

Why "No" is accurate: Play defines *collection* as transmitting data off the device. Leaf Office
processes documents only on the device, and the manifest has no `android.permission.INTERNET`, so it
cannot transmit anything. Data kept locally (recent files, settings) is not "collected" under
Play's definition.

## Other App content forms

- **Privacy policy:** URL of the hosted `docs/store/privacy.md`.
- **Ads:** No, the app does not contain ads.
- **App access:** All functionality is available without special access (no login).
- **Content rating:** questionnaire → Productivity / utility, no user-generated content shared,
  no violence etc. Expected rating: Everyone / PEGI 3.
- **Target audience:** 18+ (avoids the Families policy; the app is still suitable for everyone).
- **News app:** No. **COVID-19 app:** No. **Government app:** No. **Financial features:** None.
- **Health:** No.
