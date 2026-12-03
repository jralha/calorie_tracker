# Calorie log Android app: design

Date: 2026-12-02
Status: approved by the owner on 2026-12-02

## What this is and why

Today, logging a meal takes two apps. A photo or description goes into Gemini, which returns an estimate of calories and protein. The numbers are then typed into a Google Sheet, "CalorieTrack - 2026", which holds the log, the daily totals, the targets and the charts.

The friction is the second app. This project replaces the pair with one Android app: send a photo and/or a description, talk the estimate over with an AI agent, approve a proposed row, and the app adds it to the same sheet. The sheet stays the home of the log and of every number derived from it.

The app is for one person, the repo owner, on their own phone.

## Goals

1. Log a meal from a photo and/or a text description without leaving the app.
2. Let the owner discuss the estimate with the agent before anything is logged.
3. Add the approved row to the existing sheet, in the form the sheet already uses.
4. Support references the agent can consult: general ones, and ones tied to a single conversation, such as a restaurant's menu.
5. Support two kinds of conversation: temporary (the usual case) and saved (a few restaurants).
6. Have the agent treat the log's history as a standing reference, so repeated foods reuse earlier numbers.
7. Show today's calories and protein against the sheet's targets.
8. Let the agent look things up on the web when the references and the log don't settle an estimate.
9. Offer the interface in English and Brazilian Portuguese.
10. Run without any API billing.

## Non-goals

- Charts, trends and analytics in the app. They stay in the sheet.
- Editing or deleting rows that already exist, including filling in the description-only rows at the bottom of the log.
- Logging weigh-ins or changing the targets and settings in the sheet.
- Other users, accounts, a Play Store release, or iOS.
- Working offline, and backing up or syncing conversations and references.
- Creating a new sheet or changing the structure of the existing one.

## Anti-goals

These would make the app a failure even if it otherwise works.

- A write to the sheet that the owner did not approve.
- Any change to existing cells, to other tabs, or to the sheet's structure. The sheet's totals, rolling averages and charts depend on the log's current layout.
- Values written in a form the sheet does not read as dates and numbers, such as a date stored as text. That would silently break the daily totals.
- Needing a billing account or a paid API to function.
- A flow with more steps than Gemini plus Sheets has today. Getting from opening the app to sending a photo or text must take one tap.
- A confirmed entry that fails to reach the sheet and disappears. The owner must see the failure and be able to retry.
- Duplicate rows from a double tap or a retry.

## Constraints

### The sheet (checked read-only on 2026-12-02)

- Tabs: `Log`, `Aggregate`, `Analytics`.
- `Log` has headers in row 1, columns A to D: `Date`, `Description`, `Kcal`, `Protein (g)`.
- Dates are real date values displayed as `yyyy-mm-dd`. Kcal and protein are numbers, and decimals occur in both.
- Each row is one logged item. A plate is usually a single row with its parts in parentheses and its weight when known, for example `prato nakaioshi 600g (shimeji, kimchi, salmao, omelete)`. Descriptions are mostly in Portuguese.
- There are about 390 rows, starting 2026-09-21. The last 11 rows hold a description only, with no date and no numbers.
- Spreadsheet locale is en_US and its time zone is America/Sao_Paulo.
- `Aggregate` is a pivot table over the whole of columns A to D of `Log`, plus rolling-average formulas per day. Rows added to `Log` are picked up automatically.
- The targets live in `Aggregate` as labelled cells, with the label in column K and the value in column L: `kcal target` and `protein target (g)`.
- The sheet's own "Remaining Calories Today" compares the target with the latest date in the log, not with today's date. The app works out today's totals itself.

### Billing and the model

- The agent runs on the Gemini API free tier, with a key the owner creates in Google AI Studio. No billing account is linked.
- Checked against Google's pricing and billing pages on 2026-12-02: the free tier needs no billing account, covers several Flash-class models with image input, and is available in Brazil.
- The free allowance changes. Two of the free models were marked free only through 2026-12-31, and pricing changes were announced for 2027-01-01. Per-model request limits are shown only inside AI Studio.
- Content sent on the free tier is used to improve Google's products. The owner chose this route knowing that.
- Expected use is 5 to 10 meals a day with a few turns each. Requests should stay economical.

### Web lookup and the free tier (checked 2026-12-02)

- Gemini's built-in Google Search tool is marked "Not available" on the free tier for every current free model.
- The older Gemini 2.5 Flash-Lite still includes it on the free tier, up to 500 requests a day. It is not deprecated and has no shutdown date.
- Google's models page says access to the 2.5 models is limited to accounts that have used them before. The owner's new key may therefore be refused.
- On the paid tier, search comes with 5,000 free requests a month. The paid tier needs a billing account with $5 prepaid, which the owner has ruled out.

### Safety of the real sheet during the build

- The real sheet is never a test target. Automated tests use fakes. Manual end-to-end checks use a separate copy.
- The app does not have the sheet's address built in. The owner points the app at a sheet in Settings.

### Other

- The Gemini key and Google sign-in tokens never go into the repo.
- Build machine: Windows 11 with Android Studio. The Android SDK is at `%LOCALAPPDATA%\Android\Sdk` (platforms 34 and 37.0, build-tools 34.0.0 and 36.0.0). `JAVA_HOME` points at JDK 21, but `java` on the PATH is 1.8, so builds must use `JAVA_HOME` or Android Studio's bundled runtime. `ANDROID_HOME` is not set.
- Commits, pull requests and files carry no AI attribution. This is the owner's standing rule.

## Approaches considered

**A. No build: Claude's Android app with a Project and the Google Sheets connector.** A Claude Project would hold the instructions and menus, and the connector would add the row. It runs on the owner's Claude subscription and needs nothing built. The trade-off is a generic chat screen, and "confirm first" and "add-only" would be instructions the model follows, not limits the app enforces.

**B. An own app on the Gemini API free tier.** A native app with its own screens, where the app itself enforces confirm-first and add-only. It needs no billing. The trade-off is that it uses neither of the owner's subscriptions, the free allowance can change, and free-tier content is used to improve Google's products.

**C. An own app with the owner's PC as a bridge to a subscription.** The app would send each message to the PC, which would run Claude Code or Gemini CLI signed in with the subscription. The trade-off is that the PC must be on and reachable whenever a meal is logged away from home, and Anthropic's published terms do not say whether this use is allowed.

Neither subscription can be used directly from an own app: a Google AI plan's quota applies only inside AI Studio's website, and Claude subscription sign-in is for Anthropic's own apps.

**Chosen: B.** The owner picked it on 2026-12-02. It gives a real app without billing. A was offered as a ten-minute trial first; C was set aside as fragile.

## Decided by the owner

- One app in place of two.
- A photo and/or a description goes in, and the entry is logged to the existing sheet, not a new one.
- There is a discussion with the agent before it logs.
- The agent can be given general references and session-specific ones. Restaurant menus are the main example.
- Nothing reaches the sheet until the owner approves the proposed row.
- The app only adds rows at the bottom of `Log`, in the same four columns. It never edits or deletes.
- The agent reads the log's history, reuses earlier numbers for repeated foods, and scales them by weight.
- After logging, the app shows today's calories and protein against the targets. Charts and trends stay in the sheet.
- The app is for the owner alone and is installed directly on their phone.
- No API billing: the Gemini API free tier with the owner's own key.
- Some restaurants have their own lasting conversation. Most of the time the owner just opens a temporary chat.
- Opening the app asks whether this is a one-off meal or a recurring one. Choosing recurring shows the saved conversations.
- The agent can look things up on the web, as Gemini does. The app is built to do this both ways and decides by the key it is given.
- The interface comes in both English and Brazilian Portuguese. The owner switches between them from time to time.

## How it behaves

Everything in this section and the next is the designer's call unless it repeats a line above.

### Conversations

- The app opens on a start screen that asks whether this is a one-off meal or a recurring one. That much is the owner's decision. The rest of this list is the designer's call.
- The start screen also shows today's totals and leads to the general references and Settings.
- "One-off meal" opens a fresh temporary chat, ready for a photo or text.
- "Recurring" shows the saved conversations. Picking one reopens it with its messages and references. "New" on that screen creates a saved conversation and asks for a name.
- There is one temporary chat at a time. It stays on screen while the owner is using it, so a second item from the same meal can be logged in the same chat.
- If a temporary chat was left unfinished within about the last hour, the start screen also offers "Continue last chat". A temporary chat whose proposal was logged, or that is older than that, is discarded.
- "Keep" turns the temporary chat into a saved conversation and asks for a name.
- Going back from any conversation returns to the start screen.
- Saved conversations can be renamed and deleted. Deleting one removes it from the phone only and never touches the sheet.

### Logging a meal

1. The owner sends one or more photos, text, or both. Photos come from the camera or the gallery.
2. The agent replies. It asks a question when the estimate hinges on something it cannot tell, such as portion size. Otherwise it goes straight to a proposal.
3. A proposal appears as a card with one or more rows. Each row has a date, a description, kcal and protein.
4. The owner can keep talking, which replaces the card with a revised one, or edit any field on the card by hand, or remove a row from it.
5. "Log it" adds every row on the card to the sheet. The card then shows that it was added, and the totals update.
6. If the write fails, the card stays, shows what went wrong, and offers "Try again".

The date defaults to today on the phone's clock. The owner can say "yesterday" or name a date, and can change it on the card.

### References

- A reference is text, one or more photos, or a PDF.
- General references are used in every conversation, temporary ones included.
- Conversation references belong to one conversation. In a temporary chat they go when the chat goes. "Keep" carries them over.
- Any reference can be renamed, replaced or removed.

### Web lookup

The owner wants the agent to be able to look things up on the web, and wants the app built to work both ways, choosing by what the key it is given allows. The details below are the designer's call.

- The agent asks for a lookup when the references and the log don't settle an estimate and published numbers are likely to exist, such as a packaged product or a chain restaurant.
- The app supports two routes and uses the first one the key allows:
  1. Google Search on the model chosen in Settings. This works when the key is on a paid tier.
  2. Google Search through Gemini 2.5 Flash-Lite, as a separate step whose answer and sources are handed back to the agent. This works on the free tier when the key has access to that model. The conversation itself stays on the model chosen in Settings.
- The app works out which route a key allows when the key is entered or changed, and checks again if a lookup later fails. Settings shows the result: which route is in use, or that web lookup is not available with this key.
- When a number came from the web, the agent says so and the reply shows the source links.
- When neither route works, the agent says it could not look it up and carries on from the references, the log and its own knowledge.
- Nothing about a key needs testing before the build. The owner can start with a free key and change it later.

### Today's totals

- Totals are the sum of kcal and protein over `Log` rows dated today.
- Targets are read from `Aggregate` by their labels. If a label is missing, the totals are shown without a target.
- Totals are shown on the start screen and in every conversation, and are refreshed after each logged card.

### Settings

- Gemini key and the model to use. The model is a setting because the set of free models changes.
- Google account sign-in.
- The sheet to log to, given as its link.
- Interface language: English, Brazilian Portuguese, or follow the phone.
- Web lookup status, shown but not editable: the route in use, or that it is not available with this key.

### Screens

The start screen, where the app opens:

```
+---------------------------+
| Calorie log     Wed 2 Dec |
| Kcal today    840 / 2,432 |
| Protein today  60 / 245 g |
|                           |
| What are you logging?     |
| [ One-off meal ]          |
| [ Recurring ]             |
| Continue last chat        |
|                           |
| General references        |
| Settings                  |
+---------------------------+
```

The temporary chat, after "One-off meal":

```
+---------------------------+
| Temporary chat       Keep |
| Kcal today    840 / 2,432 |
| Protein today  60 / 245 g |
|                [photo] me |
| agent: question or reply  |
| +-- Proposed row -------+ |
| | date · description    | |
| | 780 kcal · 62 g       | |
| | [Log it]  [Edit]      | |
| +-----------------------+ |
| [cam] Describe the food…  |
+---------------------------+
```

Saved conversations, after "Recurring":

```
+-----------------------+
| Recurring         New |
| Nakayoshi      [menu] |
| Casa da Esfiha [menu] |
| Madero         [menu] |
+-----------------------+
```

References, opened from a conversation:

```
+----------------------+
| GENERAL              |
|  My usual items text |
|  Iogurte label photo |
| THIS CONVERSATION    |
|  Menu            PDF |
| + Add reference:     |
|   text, photo or PDF |
+----------------------+
```

The interface comes in English and Brazilian Portuguese. It follows the phone's language unless the owner picks one in Settings. The agent answers in whatever language the owner writes in, whichever interface language is active.

## The agent

- Its job is to estimate calories and protein for what the owner ate.
- It consults sources in this order: the conversation's references, the general references, then the log's history. When those don't settle an estimate, it may do a web lookup, and otherwise it relies on its own knowledge.
- When the same food appears in the history, it reuses those numbers and scales by weight, and it says that it did.
- It writes descriptions the way the log already does: short, in the owner's language, with the weight when given, and a plate as one row with its parts in parentheses. Distinct items become separate rows.
- It proposes whole kcal, and protein to at most one decimal.
- It never writes to the sheet. It can only hand the app a proposal. Only the "Log it" tap writes.

## Writing to the sheet

- The app signs in with the owner's Google account and uses the Google Sheets API. Both are free and need no billing account.
- Before writing, the app checks that the `Log` tab exists and that row 1 holds the four expected headers. If not, it refuses to write and says why.
- New rows go below everything already in columns A to D of `Log`, including the description-only rows.
- The date is written so the sheet stores a real date, and kcal and protein so it stores numbers.
- The app confirms the write by reading the rows back before it reports success.
- A card can be logged only once.

## What stays on the phone

- Conversations, references, the Gemini key and the settings are stored on the phone only. There is no server.
- The log is not stored in the app. It is read from the sheet when needed.

## Errors the owner must be able to see

- No network.
- Gemini quota used up, or the chosen model no longer available on the free tier. The message should point to the model setting.
- Google sign-in expired or permission withdrawn.
- The sheet could not be found, has unexpected headers, or the write failed.
- A web lookup could not be done. This one appears in the agent's reply, and the conversation continues without it.

## One-time setup by the owner

1. Create a Gemini API key in Google AI Studio, on the free tier.
2. Create a Google Cloud project with the Sheets API turned on and a sign-in client for the app. No billing account is needed.
3. Install the app on the phone over USB.
4. In Settings: paste the key, pick the model, sign in to Google, and paste the sheet's link.

The first real run should use a copy of the sheet. The owner switches to the real sheet once the copy looks right.

Sign-in must not need redoing every week. The builder should check which Google Cloud consent-screen status that requires and include it in the setup steps.

## Testing

- Unit tests cover: formatting a row for the sheet, finding the next free row, today's totals, the history handed to the agent, reading a proposal from the model's reply, and the rule for when the start screen offers to continue the temporary chat.
- A check confirms that every piece of interface text exists in both languages.
- Flow tests run against a fake sheet and a fake model, including failed writes, retries, double taps, each web lookup route, and neither route being available.
- A manual end-to-end pass runs against a copy of the sheet before the owner points the app at the real one.

## Left to the builder

- Kotlin with a native Android interface is the designer's call. The minimum Android version, interface toolkit, app structure and on-device storage are open.
- Which Google sign-in library and permission scope to use.
- How to call Gemini: its API directly, an official SDK, or Firebase AI Logic. Whichever is chosen must need no billing and must keep the key out of the repo.
- How the proposal is carried from the model to the app, for example as a function call or structured output.
- How the log's history reaches the model, for example as a compact digest in each request or as a lookup the model can call, within free-tier limits.
- How photos and PDFs are sent and what size limits apply. Old photos should not be resent on every turn.
- How much of a long saved conversation is sent to the model.
- How double logging is prevented.
- App name, package name, signing key, and visual styling.

To verify when planning, since these change often:

- How the API responds when a key lacks access to Google Search on a model, or to Gemini 2.5 Flash-Lite itself, so the app can tell that apart from an ordinary error.
- The current free-tier model names and their request limits.
- That the chosen free model accepts images and can return a structured proposal.
- How the Sheets API's append behaves when the last rows have an empty first column.
