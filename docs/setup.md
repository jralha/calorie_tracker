# Setting up Calorie Log

This is done once. Nothing here needs a billing account or a payment method.

You will need this PC, your Android phone with a USB cable, and the Google account that owns your calorie sheet.

## 1. Create a Gemini key

1. Open [Google AI Studio](https://aistudio.google.com/) and sign in.
2. Open the API keys page and choose **Create API key**. Accept the terms if asked.
3. Copy the key. You paste it into the app in step 4.

Do not link a billing account. The key works on the free tier as it is.

Content sent on the free tier is used by Google to improve its products. That covers your food photos, your descriptions, your references and the food history the app sends with each message.

## 2. Let the app sign in to Google Sheets

The app adds rows to your sheet as you, so Google needs to know the app. This takes about ten minutes in the [Google Cloud console](https://console.cloud.google.com/).

1. **Create a project.** Any name will do, for example "Calorie Log".
2. **Turn on the Sheets API.** Go to "APIs and services", then "Library". Find "Google Sheets API" and choose **Enable**.
3. **Set up the consent screen.** Go to "Google Auth Platform". Enter an app name and your email address, and choose the audience **External**.
4. **Publish the app.** Under "Audience", choose **Publish app** so the status reads "In production".
   - This is what keeps you signed in. While the status is "Testing", Google ends the sign-in after 7 days.
   - Because the app is not verified by Google, the first sign-in shows a screen saying "Google hasn't verified this app". Choose "Advanced", then continue. That is expected for an app only you use.
5. **Create the client.** Under "Clients", choose **Create client** and the type **Android**.
   - Package name: `app.calorielog`
   - SHA-1 certificate fingerprint of the release key:

     ```
     AE:9E:23:DE:FE:A8:39:8B:3B:CB:AF:98:5B:C3:32:64:CD:05:66:37
     ```

## 3. Install the app on your phone

1. On the phone, open the [latest release](https://github.com/jralha/calorie_tracker/releases/latest) and download the `.apk` file.
2. Open the downloaded file. Android asks you to allow installs from your browser; allow it, then confirm the install.

If you installed an earlier copy from this PC over USB, uninstall it first. It was signed with a different key, so Android refuses to replace it. Uninstalling removes its conversations, references and settings.

### Updating

Open **Settings** in the app, go to "App version" and choose **Update to latest version**. The app downloads the newest release and opens Android's installer. The first time, Android asks you to allow installs from Calorie Log. Your conversations, references and settings are kept.

### Publishing a new version

Push a tag with a higher version number than the last one:

```
git tag v0.2.0
git push origin v0.2.0
```

GitHub runs the tests, builds the app, signs it and publishes the release. It takes a few minutes. Progress is under the repository's "Actions" tab.

### The release key

Releases are signed with a key kept in two places:

- on this PC, at `%USERPROFILE%\.android\calorielog-release.p12`, with its password in `%USERPROFILE%\.gradle\gradle.properties`
- in the repository's encrypted Actions secrets, which cannot be read back

Back up both files from this PC somewhere safe. If the key is lost, new versions can no longer update the installed app: you would need a new key, a new Android client in step 2, and a reinstall.

### Building on this PC

Only needed to try a change before publishing it. In a Command Prompt in this folder:

```
set ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk
gradlew.bat :app:assembleRelease
"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\release\app-release.apk
```

The first line tells the build where the Android SDK is. The build needs `JAVA_HOME` to point at JDK 17 or newer; on this PC it already points at JDK 21. On a PC without the release key, the build is signed with that PC's debug key and cannot replace a published release.

A local build calls itself version 0.1.0 unless you add `-PappVersion=1.2.3`.

## 4. Fill in Settings

Open the app. The start screen lists what is still missing. Open **Settings** and work down the page.

1. **Gemini key.** Paste the key and choose Save. The app checks it and lists the models your key can use.
2. **Model.** One is picked for you. Change it here if it ever stops working, since which models are free changes over time.
3. **Google account.** Choose "Sign in to Google" and pick the account that owns the sheet.
4. **Sheet.** Paste the link to the sheet and choose Save. For the first run, use a copy, as described next.
5. **Language.** English, Brazilian Portuguese, or follow the phone.

## 5. Try it on a copy first

1. In Google Sheets, open your calorie sheet and choose File, then "Make a copy".
2. Paste the copy's link into Settings.
3. Log two meals from the app.
4. Open the copy and check three things: the new rows are at the bottom of the Log tab, the day's totals on the Aggregate tab include them, and the charts on the Analytics tab still draw.
5. When it looks right, paste the real sheet's link into Settings. You can delete the copy.

The app only ever adds rows at the bottom of the Log tab. It checks the tab's first row before every write and refuses to write if it is not `Date`, `Description`, `Kcal`, `Protein (g)`.

While you are on the copy, try to break a write on purpose:

- Tap "Log it" and switch to airplane mode straight away, then switch back and tap "Try again".
- Tap "Log it" and close the app from the recent-apps screen straight away, then open it again.

Each time the meal should end up in the copy exactly once. A meal that has not been confirmed in the sheet stays listed on the start screen under "Not in the sheet yet" until it is logged or dismissed.

Also check that the Log tab has nothing to the right of column D. Data out there can make new rows land lower down the tab.

## 6. Web lookup

Settings shows one of four statuses under "Web lookup".

| Status | What it means |
|---|---|
| On, using the chosen model | Your key can search with the model you picked. This is the case on a paid key. |
| On, using Gemini 2.5 Flash-Lite | Your key cannot search with the chosen model, but can with this older one. This is the free-tier case. |
| Not available with this key | Neither works. The agent says so when it would have looked something up, and estimates anyway. |
| Not checked yet | The app could not reach Gemini to find out. Choose "Check again". |

The app works this out when you save a key or change the model, and again if a lookup fails. If you later switch to a paid key, it changes over without a rebuild.

## Checking Gemini from this PC

This optional check sends a few real requests with your key and tells you which web lookup route it gets.

```
set GEMINI_API_KEY=your-key-here
gradlew.bat :app:testDebugUnitTest --tests "app.calorielog.live.*" -i
```

Set `GEMINI_MODEL` as well to check a model other than `gemini-4-hydrogen`. Without the key the check is skipped.
