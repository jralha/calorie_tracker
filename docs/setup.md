# Setting up Calorie Log

This is done once. It assumes a **paid-tier Gemini key**. The Google sign-in and Sheets parts need no billing of their own.

You will need your Android phone and the Google account that owns your calorie sheet.

## 1. Your Gemini key

1. Open [Google AI Studio](https://aistudio.google.com/) and go to the API keys page.
2. Use a key whose project shows as paid tier, or choose **Create API key** in a project that has billing set up. Paid tier belongs to the billing account, so every key in the project gets it.
3. Copy the key. You paste it into the app in step 4.
4. Set a limit: on the AI Studio **Spend** page, edit the **Monthly spend cap**. Google calls this experimental and says spending can overshoot by about ten minutes of use.

On the paid tier Google does not use your prompts or the replies to improve its products. That covers your food photos, your descriptions, your references and the food history the app sends with each message. Google still logs them for a limited time to detect abuse, and keeps anything sent with a web search for 30 days.

If your billing account uses prepaid credits and the balance reaches zero, the key stops working until you add more. The app says so when you send a message.

### What it costs

Prices in US dollars as of December 2026. Check the [pricing page](https://ai.google.dev/gemini-api/docs/pricing) for current ones.

| Model | Per million tokens in | Per million tokens out |
|---|---|---|
| Gemini 4 Hydrogen (the app picks this one) | $1.50 | $7.50 |
| Gemini 3.8 Flash and 3.6 Flash | $0.75, then $1.50 from January 2027 | $3.75, then $7.50 from January 2027 |
| Gemini 3.5 Flash-Lite | $0.30 | $2.50 |

Web searches are counted separately. Gemini 3 and newer models share 5,000 free searches a month, then cost $14 per 1,000. One lookup can run more than one search.

## 2. Let the app sign in to Google Sheets

The app adds rows to your sheet as you, so Google needs to know the app. This takes about ten minutes in the [Google Cloud console](https://console.cloud.google.com/).

1. **Create a project.** Any name will do, for example "Calorie Log".
2. **Turn on the Sheets API.** Go to "APIs and services", then "Library". Find "Google Sheets API" and choose **Enable**.
3. **Set up the consent screen.** Go to "Google Auth Platform". Enter an app name and your email address, and choose the audience **External**.
   - Before it lets you publish, Google asks for more on the "Branding" page. Home page: `https://jralha.github.io/calorie_tracker/`. Privacy policy: `https://jralha.github.io/calorie_tracker/privacy.html`. Authorized domain: `jralha.github.io`. Leave the logo and terms of service empty. These two pages live on the repository's `gh-pages` branch.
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
2. **Model.** Gemini 4 Hydrogen is picked for you if your key offers it. Change it here to trade cost against quality, or if a model is retired.
3. **Google account.** Choose "Sign in to Google" and pick the account that owns the sheet.
4. **Sheet.** Paste the link to the sheet and choose Save. For the first run, use a copy, as described next.
5. **Language.** English, Brazilian Portuguese, or follow the phone.

### Speaking a message

Tap the microphone in the message box, speak, and tap the square to finish (recordings stop by themselves after two minutes). Gemini writes down what you said and puts it in the box, so you can correct it before sending. Android asks for microphone access the first time. The recording is sent to Gemini and is not kept on the phone.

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

With a paid key, Settings should read **On, using the chosen model** under "Web lookup".

| Status | What it means |
|---|---|
| On, using the chosen model | The expected result. |
| On, using Gemini 2.5 Flash-Lite | The key could not search with the chosen model. Check that its project is on the paid tier, then choose "Check again". |
| Not available with this key | Neither model can search. Check the project's billing and spend cap. The agent still estimates, and says when it would have looked something up. |
| Not checked yet | The app could not reach Gemini to find out. Choose "Check again". |

The app works this out when you save a key or change the model, and again if a lookup fails.

## Checking Gemini from this PC

This optional check sends a few real requests with your key and tells you which web lookup route it gets.

```
set GEMINI_API_KEY=your-key-here
gradlew.bat :app:testDebugUnitTest --tests "app.calorielog.live.*" -i
```

Set `GEMINI_MODEL` as well to check a model other than `gemini-4-hydrogen`. Without the key the check is skipped.
