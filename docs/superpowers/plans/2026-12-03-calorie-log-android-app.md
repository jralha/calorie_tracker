# Calorie Log Android App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a personal Android app that turns a photo and/or description of a meal into an approved row in the owner's existing Google Sheet, after a discussion with a Gemini agent.

**Architecture:** One Android module. Pure-Kotlin logic (sheet values, logging, agent loop, storage) sits behind small interfaces and is tested on the JVM with fakes. Two thin HTTP clients (Google Sheets, Gemini) are tested against a local mock server. Android-only pieces (sign-in, key storage, pickers, Compose screens) stay thin and are checked by building and by a launch check.

**Tech Stack:** Kotlin 2.4.21, Android Gradle Plugin 9.5.3 with built-in Kotlin, Gradle 9.6.0, Jetpack Compose (BOM 2026.11.01, Material 3), navigation-compose, AppCompat (per-app language), OkHttp 5, kotlinx.serialization, kotlinx.coroutines, Google Identity `AuthorizationClient`, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-02-calorie-log-android-app-design.md`. Read it before any task.

## Global Constraints

- The real sheet is never a test target. Automated tests use fakes. The app has no sheet address built in.
- The app only adds rows at the bottom of `Log`, in the same four columns. It never edits or deletes, and never touches other tabs.
- Nothing reaches the sheet until the owner taps "Log it". A card can be logged only once.
- Dates are written as real date values shown as `yyyy-mm-dd`, kcal and protein as numbers, descriptions as text.
- `Log` row 1 must be exactly `Date`, `Description`, `Kcal`, `Protein (g)`. Targets are found by the labels `kcal target` and `protein target (g)` in `Aggregate` column K, values in column L.
- No billing account and no paid API may be required for the app to work. Web lookup is optional at run time.
- The Gemini key and Google tokens never go into the repo, logs or test fixtures.
- Every piece of interface text exists in English (`values/strings.xml`) and Brazilian Portuguese (`values-pt-rBR/strings.xml`).
- Do not send `temperature`, `top_p` or `top_k` to Gemini.
- Builds run with `JAVA_HOME` (JDK 21). `java` on the PATH is 1.8 and must not be used.
- Use stable library versions only. If a pinned version fails to resolve or is rejected as incompatible, step that one library down to its nearest lower stable version and say so in the commit message.
- Commits, pull requests and files carry no AI attribution.
- Package and application id: `app.calorielog`. Source root: `app/src/main/kotlin/app/calorielog/`. Test root: `app/src/test/kotlin/app/calorielog/`.

## Review Focus

Inputs the spec implies but does not spell out, most likely first. Each has a test in the task named.

1. **Rows in `Log` that are not date, text, number, number**: description-only rows, a date typed as text, text in the Kcal column, an empty row in the middle. Totals and history skip them without failing. Task 2.
2. **A number typed with a decimal comma** while the interface is in Portuguese, such as `223,5` on a proposal card. It is read as 223.5. Task 14.
3. **The app is closed or killed while a write is in flight.** On reopening, the card is checked against the sheet and ends as logged or failed, never as a second copy. Tasks 5 and 14.
4. **Oversized media**: a 12 MB camera photo, a 30-page PDF menu, references that push a request past the inline limit. Photos are downscaled, an oversize file is refused when added, and a request never silently drops content. Tasks 8, 9 and 14.
5. **A malformed proposal from the model**: no rows, a negative number, a date in the future, a missing field. No card appears, and the model is told what was wrong. Task 7.

---

### Task 1: Project scaffold

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradlew`, `gradlew.bat`, `gradle/wrapper/*`, `.gitignore`
- Create (not committed): `local.properties`
- Create: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/kotlin/app/calorielog/CalorieLogApp.kt`, `MainActivity.kt`
- Create: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-pt-rBR/strings.xml`, `app/src/main/res/values/themes.xml`, `app/src/main/res/resources.properties`
- Test: `app/src/test/kotlin/app/calorielog/StringsParityTest.kt`

**Interfaces:**
- Produces: a module `:app` where `./gradlew :app:testDebugUnitTest` and `./gradlew :app:assembleRelease` work; `R.string.app_name`.

Pinned versions for `gradle/libs.versions.toml`: `agp = "9.5.3"`, `kotlin = "2.4.21"`, `composeBom = "2026.11.01"`, `activityCompose = "1.13.0"`, `lifecycle = "2.11.1"`, `navigation = "2.10.2"`, `appcompat = "1.8.0"`, `coreKtx = "1.19.1"`, `playServicesAuth = "22.0.0"`, `okhttp = "5.5.1"`, `serializationJson = "1.12.0"`, `coroutines = "1.11.0"`, `junit = "4.13.2"`.

- [ ] **Step 1: Create the Gradle wrapper for 9.6.0**

There is no Gradle on the PATH. Use the cached 8.5 distribution under `~/.gradle/wrapper/dists/gradle-8.5-bin/*/gradle-8.5/bin/gradle` in the repo root, with an empty `settings.gradle.kts` present:

Run: `<that gradle> wrapper --gradle-version 9.6.0`
Expected: `gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.properties` naming `gradle-9.6.0-bin.zip`. This and later steps download from the network.

- [ ] **Step 2: Write the build files**

- `settings.gradle.kts`: `pluginManagement` and `dependencyResolutionManagement` with `google()`, `mavenCentral()` (and `gradlePluginPortal()` for plugins); `rootProject.name = "calorie-log"`; `include(":app")`.
- Root `build.gradle.kts`: plugins `com.android.application`, `org.jetbrains.kotlin.plugin.compose`, `org.jetbrains.kotlin.plugin.serialization`, all `apply false`. Do not apply `org.jetbrains.kotlin.android`; AGP 9 compiles Kotlin itself and aligns Kotlin to the version of the two Kotlin plugins.
- `app/build.gradle.kts`: `namespace` and `applicationId` `app.calorielog`; `compileSdk { version = release(37) }` (the installed platform is `android-37.0`; if that form is rejected use `compileSdk = 37`); `minSdk = 26`; `targetSdk = 37`; `versionCode = 1`; `versionName = "0.1.0"`; Java source and target 17; `buildFeatures { compose = true }`; `androidResources { generateLocaleConfig = true }`; `release` build type with `isMinifyEnabled = false` and `signingConfig = signingConfigs.getByName("debug")`.
- Dependencies: Compose BOM with `material3`, `ui`, `ui-tooling-preview` (`ui-tooling` as `debugImplementation`), `activity-compose`, `lifecycle-viewmodel-compose`, `navigation-compose`, `appcompat`, `core-ktx`, `play-services-auth`, `okhttp`, `kotlinx-serialization-json`, `kotlinx-coroutines-android`, `kotlinx-coroutines-play-services`. Test: `junit`, `kotlinx-coroutines-test`, `com.squareup.okhttp3:mockwebserver3`.
- `local.properties`: `sdk.dir` pointing at `%LOCALAPPDATA%\Android\Sdk`, written with the expanded path. `.gitignore` covers `local.properties`, `.gradle/`, `build/`, `*.apk`, `.idea/`, `*.keystore`.
- `res/resources.properties`: `unqualifiedResLocale=en-US`.

- [ ] **Step 3: Write the manifest and the two entry classes**

- Manifest: `INTERNET` permission; `<application android:name=".CalorieLogApp" android:theme="@style/Theme.CalorieLog" android:label="@string/app_name">`; `MainActivity` exported with the launcher intent filter; the `androidx.appcompat.app.AppLocalesMetadataHolderService` block with `autoStoreLocales` set to `true`.
- `themes.xml`: `Theme.CalorieLog` with parent `Theme.AppCompat.DayNight.NoActionBar`.
- `MainActivity : AppCompatActivity` (required for per-app language) calling `setContent { Text(stringResource(R.string.app_name)) }` inside a Material 3 theme.
- `strings.xml`: `app_name` = `Calorie Log`. Portuguese: `Registro de calorias`.

- [ ] **Step 4: Write the failing parity test**

```kotlin
class StringsParityTest {
    private fun names(path: String): Map<String, String> // name -> text, skipping translatable="false"
    @Test fun everyStringExistsInBothLanguages() {
        val en = names("src/main/res/values/strings.xml")
        val pt = names("src/main/res/values-pt-rBR/strings.xml")
        assertEquals(en.keys, pt.keys)
    }
    @Test fun placeholdersMatch() {
        // for every key: the set of %1$s / %2$d style placeholders is equal in both files
    }
}
```

Add a throwaway string to the English file only.

- [ ] **Step 5: Run it to see it fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.StringsParityTest"`
Expected: FAIL on `everyStringExistsInBothLanguages`. Remove the throwaway string.

- [ ] **Step 6: Run tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`, and `app/build/outputs/apk/release/app-release.apk` exists.

- [ ] **Step 7: Commit**

```bash
git add settings.gradle.kts build.gradle.kts gradle.properties gradle gradlew gradlew.bat .gitignore app
git commit -m "Scaffold the Android project"
```

---

### Task 2: Reading the sheet's values

**Files:**
- Create: `core/Cell.kt`, `core/SheetDate.kt`, `core/LogRow.kt`, `core/LogTable.kt`, `core/Targets.kt`, `core/SpreadsheetLink.kt`
- Test: `core/SheetDateTest.kt`, `core/LogTableTest.kt`, `core/TargetsTest.kt`, `core/SpreadsheetLinkTest.kt`

**Interfaces:**
- Produces:

```kotlin
sealed interface Cell { data class Num(val value: Double) : Cell; data class Text(val value: String) : Cell; data object Empty : Cell }
object SheetDate { fun toSerial(date: LocalDate): Long; fun fromSerial(serial: Double): LocalDate? } // null when serial <= 0
data class LogRow(val date: LocalDate, val description: String, val kcal: Double, val proteinG: Double)
data class Totals(val kcal: Double, val proteinG: Double)
class LogTable(values: List<List<Cell>>) {          // values = Log!A1:D, row 1 first
    val headerOk: Boolean
    val rows: List<LogRow>                          // complete rows only, in sheet order
    val lastDataRowIndex: Int                       // 1-based row number of the last row with any content; 0 if none
    fun totalsFor(date: LocalDate): Totals
    fun hasRowsAt(startRowIndex: Int, expected: List<LogRow>): Boolean
    fun endsWith(expected: List<LogRow>): Boolean   // hasRowsAt(lastDataRowIndex - expected.size + 1, expected)
}
data class Targets(val kcal: Double?, val proteinG: Double?) { companion object { fun parse(values: List<List<Cell>>): Targets } } // values = Aggregate!K1:L200
object SpreadsheetLink { fun idFrom(input: String): String? }
```

A complete row is `Num` date with a positive serial, non-blank `Text` description, `Num` kcal, `Num` protein. Numbers compare with a tolerance of 1e-9. Sheet serial 0 is 1899-12-30.

- [ ] **Step 1: Write the failing tests**

```kotlin
// SheetDateTest
assertEquals(46286L, SheetDate.toSerial(LocalDate.of(2026, 9, 21)))
assertEquals(46358L, SheetDate.toSerial(LocalDate.of(2026, 12, 2)))
assertEquals(LocalDate.of(2026, 9, 21), SheetDate.fromSerial(46286.0))
assertEquals(LocalDate.of(2026, 9, 21), SheetDate.fromSerial(46286.75))   // a time part is ignored
assertNull(SheetDate.fromSerial(0.0))

// LogTableTest, with header = listOf(Text("Date"), Text("Description"), Text("Kcal"), Text("Protein (g)"))
fun headerMustMatchExactly()      // headerOk true; false for "Protein", for a missing column, for an empty table
fun parsesCompleteRows()          // [Num(46358), Text("whey 30g"), Num(120), Num(20)] -> LogRow(2026-12-02, "whey 30g", 120.0, 20.0)
fun skipsRowsThatAreNotDateTextNumberNumber() {
    // rows: [Empty, Text("300g cereja")], [Text("2026-12-02"), Text("x"), Num(1), Num(1)],
    //       [Num(46358), Text("x"), Text("abc"), Num(1)], [], [Num(46358), Text("ok"), Num(10), Num(1.5)]
    assertEquals(listOf(LogRow(LocalDate.of(2026, 12, 2), "ok", 10.0, 1.5)), table.rows)   // and no exception
}
fun lastDataRowCountsIncompleteRows()   // header + 2 complete + 1 description-only + 3 empty rows -> 4
fun totalsSumOnlyThatDate()             // 120 + 240.5 on 2026-12-02, one row on 2026-12-01 -> Totals(360.5, ...)
fun totalsAreZeroForADayWithNoRows()
fun hasRowsAtMatchesExactRows()         // true at the right index; false when one number differs, or the index is past the end
fun endsWithIgnoresTrailingEmptyRows()

// TargetsTest
// [Text("kcal target"), Num(2000.0)], [Text(" Protein Target (g) "), Num(150.0)] -> Targets(2000.0, 150.0)
// label present with a Text value -> null for that target; label absent -> Targets(null, null)

// SpreadsheetLinkTest
assertEquals("1AbC_def-12345678901234567", SpreadsheetLink.idFrom("https://docs.google.com/spreadsheets/d/1AbC_def-12345678901234567/edit?gid=0#gid=0"))
assertEquals("1AbC_def-12345678901234567", SpreadsheetLink.idFrom("  1AbC_def-12345678901234567 "))
assertNull(SpreadsheetLink.idFrom("hello")); assertNull(SpreadsheetLink.idFrom(""))
```

- [ ] **Step 2: Run them to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.core.*"`
Expected: FAIL to compile, the types do not exist.

- [ ] **Step 3: Implement the six files to the signatures above**

A bare id is accepted when it is at least 20 characters of `[A-Za-z0-9_-]`. Target labels match after trimming and lower-casing.

- [ ] **Step 4: Run the tests**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.core.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/core app/src/test/kotlin/app/calorielog/core
git commit -m "Read log rows, totals and targets from sheet values"
```

---

### Task 3: History digest

**Files:**
- Create: `core/HistoryDigest.kt`
- Test: `core/HistoryDigestTest.kt`

**Interfaces:**
- Consumes: `LogRow`.
- Produces: `object HistoryDigest { fun build(rows: List<LogRow>, maxEntries: Int = 400): String }`

One line per distinct food, newest first: `2026-12-01 | 60g whey | 240 | 40`. Foods are the same when their descriptions match after trimming, lower-casing and collapsing spaces; the later row in the sheet wins. Whole numbers print without a decimal point, others as written (`7.5`).

- [ ] **Step 1: Write the failing tests**

```kotlin
fun keepsTheLatestValuesForARepeatedFood()   // "Beirute  Picanha" 635/41 on 12-01, "beirute picanha" 952.5/41 on 12-02
                                             // -> exactly one line: "2026-12-02 | beirute picanha | 952.5 | 41"
fun ordersNewestFirst()
fun capsAtMaxEntries()                       // 5 distinct rows, maxEntries = 3 -> 3 lines, the three newest
fun emptyLogGivesEmptyString()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.core.HistoryDigestTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `HistoryDigest.build`**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/core/HistoryDigest.kt app/src/test/kotlin/app/calorielog/core/HistoryDigestTest.kt
git commit -m "Build the food history digest for the agent"
```

---

### Task 4: Google Sheets client

**Files:**
- Create: `sheets/SheetsApi.kt` (interface, `SheetSnapshot`, `TokenProvider`, `SheetError`), `sheets/SheetsHttpApi.kt`
- Test: `sheets/SheetsHttpApiTest.kt`

**Interfaces:**
- Consumes: `Cell`, `LogTable`, `Targets`, `LogRow`, `SheetDate`.
- Produces:

```kotlin
data class SheetSnapshot(val logSheetId: Int?, val log: LogTable, val targets: Targets)
interface TokenProvider { suspend fun token(): String; suspend fun invalidate(token: String) }
sealed class SheetError(message: String? = null) : Exception(message) {
    object NoNetwork : SheetError(); object AuthRequired : SheetError(); object NotFound : SheetError(); object Forbidden : SheetError()
    class Http(val code: Int, message: String) : SheetError(message)
}
interface SheetsApi {
    suspend fun read(spreadsheetId: String): SheetSnapshot
    suspend fun appendLogRows(spreadsheetId: String, logSheetId: Int, rows: List<LogRow>)
}
class SheetsHttpApi(client: OkHttpClient, tokens: TokenProvider, baseUrl: HttpUrl = "https://sheets.googleapis.com/".toHttpUrl()) : SheetsApi
```

Calls, all with `Authorization: Bearer <token>`:
- `read` first calls `GET v4/spreadsheets/{id}?fields=sheets.properties(sheetId,title)`, then `GET v4/spreadsheets/{id}/values:batchGet` with `valueRenderOption=UNFORMATTED_VALUE`, `dateTimeRenderOption=SERIAL_NUMBER` and one `ranges` parameter per tab that exists: `Log!A1:D` and `Aggregate!K1:L200`. A missing `Log` tab gives `logSheetId = null` and an empty table. JSON numbers become `Num`, `""` becomes `Empty`, other strings `Text`, booleans `Text`.
- `appendLogRows` posts the body below to `POST v4/spreadsheets/{id}:batchUpdate`. `appendCells` adds after the last row with data, and typed values stop Sheets from reinterpreting text.

- [ ] **Step 1: Write the failing tests** (MockWebServer; a fake `TokenProvider` returning `"T1"`, then `"T2"` after `invalidate`)

```kotlin
fun readSendsBearerTokenAndBothRanges()      // 2 requests; 2nd path has ranges=Log!A1:D and ranges=Aggregate!K1:L200 (URL-decoded)
fun readParsesNumbersTextAndBlanks()         // values [[46358,"whey",120,20],["","note"]] -> one LogRow, lastDataRowIndex counts both
fun readWithoutLogTabGivesNullSheetId()      // metadata lists only "Sheet1" -> logSheetId == null, no Log range requested
fun appendPostsTypedCells() {
    api.appendLogRows("ID", 0, listOf(LogRow(LocalDate.of(2026, 12, 2), "=1/2 pizza", 300.0, 12.5)))
    // body must equal, as JSON:
    // {"requests":[{"appendCells":{"sheetId":0,"fields":"userEnteredValue,userEnteredFormat.numberFormat","rows":[{"values":[
    //   {"userEnteredValue":{"numberValue":46358},"userEnteredFormat":{"numberFormat":{"type":"DATE","pattern":"yyyy-mm-dd"}}},
    //   {"userEnteredValue":{"stringValue":"=1/2 pizza"}},
    //   {"userEnteredValue":{"numberValue":300}},
    //   {"userEnteredValue":{"numberValue":12.5}}]}]}}]}
}
fun retriesOnceWithAFreshTokenAfter401()     // 401 then 200 -> invalidate("T1") called, 2nd request carries "Bearer T2"
fun second401IsAuthRequired()
fun maps404ToNotFoundAnd403ToForbidden()
fun connectionFailureIsNoNetwork()           // server shut down -> SheetError.NoNetwork
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.sheets.SheetsHttpApiTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `SheetsHttpApi`** on `Dispatchers.IO`, with a 20 second call timeout.

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/sheets app/src/test/kotlin/app/calorielog/sheets
git commit -m "Add the Google Sheets client"
```

---

### Task 5: Logging rows safely

**Files:**
- Create: `sheets/SheetLogger.kt`
- Test: `sheets/SheetLoggerTest.kt`, `sheets/FakeSheetsApi.kt` (test source set)

**Interfaces:**
- Consumes: `SheetsApi`, `SheetSnapshot`, `SheetError`, `LogRow`, `LogTable`.
- Produces:

```kotlin
enum class LogFailure { NO_NETWORK, SIGN_IN_NEEDED, SHEET_NOT_FOUND, NO_ACCESS, NO_LOG_TAB, UNEXPECTED_HEADERS, WRITE_FAILED, NOT_VERIFIED }
sealed interface LogResult { data class Logged(val snapshot: SheetSnapshot) : LogResult; data class Failed(val reason: LogFailure) : LogResult }
class SheetLogger(private val api: SheetsApi) {
    suspend fun log(spreadsheetId: String, rows: List<LogRow>, baseline: Int?, onBaseline: suspend (Int) -> Unit): LogResult
}
// test source set
class FakeSheetsApi(initial: List<List<Cell>>, var logSheetId: Int? = 0, var aggregate: List<List<Cell>> = emptyList()) : SheetsApi {
    var appendCalls: Int; var failRead: SheetError?; var failAppendBeforeWriting: SheetError?; var failAppendAfterWriting: SheetError?; var dropAppends: Boolean
    fun logValues(): List<List<Cell>>
}
```

`baseline` is the last data row seen before this card's first write attempt. `log` does this, in order:

1. Read. Map `SheetError` to a `LogFailure` and stop. Stop with `NO_LOG_TAB` or `UNEXPECTED_HEADERS` before any write.
2. If `baseline` is null, call `onBaseline(lastDataRowIndex)` and use that. Otherwise, if the sheet already has `rows` starting at `baseline + 1`, return `Logged` without writing.
3. Append. A thrown `SheetError` does not stop the flow, because the write may have landed.
4. Read again. Return `Logged` when the sheet has `rows` starting at `baseline + 1` or ends with them. Otherwise `WRITE_FAILED` if the append threw, `NOT_VERIFIED` if it did not.

The fake appends after its last row with data, as `appendCells` does.

- [ ] **Step 1: Write the failing tests**

```kotlin
fun refusesWhenLogTabIsMissing()             // logSheetId = null -> Failed(NO_LOG_TAB), appendCalls == 0
fun refusesWhenHeadersDiffer()               // Failed(UNEXPECTED_HEADERS), appendCalls == 0
fun appendsBelowDescriptionOnlyRowsAndVerifies()   // 3 data rows + 2 description-only rows -> Logged; new rows are rows 7.. of the fake
fun reportsBaselineBeforeFirstWrite()        // onBaseline called once with lastDataRowIndex, before appendCalls becomes 1
fun unknownOutcomeIsVerifiedNotRepeated()    // failAppendAfterWriting = NoNetwork -> Logged, appendCalls == 1, rows present once
fun definiteFailureIsReported()              // failAppendBeforeWriting = NoNetwork -> Failed(WRITE_FAILED), rows absent
fun retryFindsRowsAlreadyWritten()           // rows present after baseline -> Logged, appendCalls == 0
fun identicalRowFromAnEarlierCardIsNotMistaken() {
    // sheet ends with LogRow(d, "60g whey", 240.0, 40.0) at row 10; call log(rows = same row, baseline = 10)
    // -> appendCalls == 1 and the sheet now has that row twice
}
fun silentlyDroppedWriteIsNotVerified()      // dropAppends = true -> Failed(NOT_VERIFIED)
fun mapsReadErrors()                         // NoNetwork -> NO_NETWORK, AuthRequired -> SIGN_IN_NEEDED, NotFound -> SHEET_NOT_FOUND, Forbidden -> NO_ACCESS
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.sheets.SheetLoggerTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `FakeSheetsApi` and `SheetLogger.log`**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/sheets/SheetLogger.kt app/src/test/kotlin/app/calorielog/sheets
git commit -m "Log rows with header checks, verification and safe retries"
```

---

### Task 6: Gemini client

**Files:**
- Create: `gemini/GeminiApi.kt` (interface and types), `gemini/GeminiHttpApi.kt`
- Test: `gemini/GeminiHttpApiTest.kt`

**Interfaces:**
- Produces:

```kotlin
data class FunctionDecl(val name: String, val description: String, val parametersJson: String)
sealed interface Part {
    data class Text(val text: String) : Part
    class Inline(val mimeType: String, val bytes: ByteArray) : Part
    data class ToolResult(val callId: String?, val name: String, val resultJson: String) : Part
}
sealed interface Turn { data class User(val parts: List<Part>) : Turn; data class Model(val rawContentJson: String) : Turn }
data class GenerateRequest(val model: String, val system: String, val turns: List<Turn>,
                           val functions: List<FunctionDecl> = emptyList(), val googleSearch: Boolean = false)
@Serializable data class ToolCall(val id: String?, val name: String, val argsJson: String)
@Serializable data class WebSource(val title: String, val url: String)
data class ModelReply(val text: String, val calls: List<ToolCall>, val rawContentJson: String, val sources: List<WebSource>)
data class ModelInfo(val id: String, val displayName: String)
sealed class GeminiError : Exception() {
    object NoNetwork : GeminiError(); object BadKey : GeminiError(); object NoAccess : GeminiError()
    object ModelUnavailable : GeminiError(); object QuotaExceeded : GeminiError(); object Blocked : GeminiError()
    object Server : GeminiError(); class Other(val code: Int, val detail: String) : GeminiError()
}
interface GeminiApi {
    suspend fun generate(apiKey: String, request: GenerateRequest): ModelReply
    suspend fun listModels(apiKey: String): List<ModelInfo>
}
class GeminiHttpApi(client: OkHttpClient, baseUrl: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl()) : GeminiApi
```

This uses the `generateContent` REST API. Google's docs call it legacy but fully supported; it is used here because its wire format is settled, and it is confined to this one file. The key goes in the `x-goog-api-key` header. A model turn is resent exactly as received, which preserves the call ids and thought signatures the API requires.

- [ ] **Step 1: Check the wire format against the docs before writing fixtures**

Read `https://ai.google.dev/gemini-api/docs/text-generation?generate-content=true`, `.../function-calling?generate-content=true`, `.../image-understanding` and `.../google-search?generate-content=true`. Confirm these names, and let the docs win where they differ: `system_instruction.parts[].text`, `contents[].role` and `.parts[]`, `inline_data.mime_type` and `.data`, `tools[].functionDeclarations[]`, `tools[].google_search`, response `candidates[0].content.parts[].text` and `.functionCall` (`name`, `args`, `id`), `functionResponse` (`name`, `id`, `response`), `candidates[0].groundingMetadata.groundingChunks[].web.uri` and `.title`, `promptFeedback.blockReason`, and the error body `error.message`.

- [ ] **Step 2: Write the failing tests** (MockWebServer)

```kotlin
fun postsToTheModelEndpointWithTheKeyHeader()  // path /v1beta/models/gemini-4-hydrogen:generateContent, header x-goog-api-key = "K"
fun buildsSystemTextImageAndFunctions()        // body has system_instruction text, a user content with text + inline_data
                                               // (mime_type image/jpeg, base64 of the bytes), tools[0].functionDeclarations[0].name
fun neverSendsSamplingParameters()             // body has no temperature, topP, topK at any depth
fun googleSearchAddsTheSearchTool()            // googleSearch = true -> tools contains {"google_search":{}}
fun modelTurnIsResentVerbatim()                // Turn.Model(raw) appears in contents as the same JSON object
fun toolResultBecomesFunctionResponse()        // {"functionResponse":{"name":"web_lookup","id":"c1","response":{...}}}; no id key when callId is null
fun parsesTextCallsRawContentAndSources() {
    // response content.parts: {"text":"hidden","thought":true}, {"text":"Looks like "}, {"text":"rice."},
    //                         {"functionCall":{"name":"propose_rows","args":{"rows":[]},"id":"c1"},"thoughtSignature":"sig"}
    assertEquals("Looks like rice.", reply.text)
    assertEquals(ToolCall("c1", "propose_rows", """{"rows":[]}"""), reply.calls.single())   // args compared as JSON
    // reply.rawContentJson equals candidates[0].content as JSON, thoughtSignature included
    // reply.sources == listOf(WebSource("Maker site", "https://example.com/label")) from groundingChunks
}
fun blockedPromptIsBlocked()                   // no candidates, promptFeedback.blockReason set -> GeminiError.Blocked
fun mapsErrors()                               // 400 with "API key not valid" -> BadKey; 401 -> BadKey; 403 -> NoAccess; 404 -> ModelUnavailable;
                                               // 429 -> QuotaExceeded; 500 and 503 -> Server; 418 -> Other(418, message); dead server -> NoNetwork
fun listsOnlyGeminiModelsThatGenerateContent() // GET /v1beta/models?pageSize=1000; "models/gemini-4-hydrogen" with generateContent -> id "gemini-4-hydrogen";
                                               // an embedding model and a model without generateContent are left out
```

- [ ] **Step 3: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.gemini.GeminiHttpApiTest"`
Expected: FAIL to compile.

- [ ] **Step 4: Implement `GeminiHttpApi`** on `Dispatchers.IO`, with a 90 second call timeout.

- [ ] **Step 5: Run the tests** — same command, expected PASS.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/gemini app/src/test/kotlin/app/calorielog/gemini
git commit -m "Add the Gemini client"
```

---

### Task 7: Agent instructions, tools and proposal parsing

**Files:**
- Create: `gemini/AgentPrompt.kt`, `gemini/AgentTools.kt`, `gemini/ProposalParser.kt`
- Test: `gemini/AgentPromptTest.kt`, `gemini/ProposalParserTest.kt`

**Interfaces:**
- Consumes: `FunctionDecl`, `LogRow`.
- Produces:

```kotlin
data class PromptInput(val today: LocalDate, val historyDigest: String, val textReferences: List<Pair<String, String>>, val lookupAvailable: Boolean)
object AgentPrompt { fun system(input: PromptInput): String }
object AgentTools {
    const val PROPOSE_ROWS = "propose_rows"; const val WEB_LOOKUP = "web_lookup"
    val proposeRows: FunctionDecl     // rows: array of { date: "YYYY-MM-DD", description: string, kcal: number, protein_g: number }, all required
    val webLookup: FunctionDecl       // { query: string }
    fun forRequest(lookupAvailable: Boolean): List<FunctionDecl>
}
sealed interface ParsedProposal { data class Ok(val rows: List<LogRow>) : ParsedProposal; data class Invalid(val reason: String) : ParsedProposal }
object ProposalParser { fun parse(argsJson: String, today: LocalDate): ParsedProposal }
```

The system text is written in English and must carry, from the spec's "The agent" and "Web lookup" sections: the job (estimate calories and protein); the source order (conversation references, general references, log history, then a lookup or own knowledge); reuse and scale earlier numbers and say so; ask only when the estimate hinges on something it cannot tell; description style (short, the owner's language, weight when given, a plate as one row with its parts in parentheses, distinct items as separate rows); whole kcal and protein to one decimal; always propose through `propose_rows` and never claim something was logged; answer in the language of the owner's latest message; and, only when lookup is available, when to call `web_lookup`, to name the source, and, when a lookup comes back with an error, to say it could not look it up and carry on. It ends with today's date, the text references under their names, and the history digest.

Parser rules: 1 to 10 rows; description non-blank after trimming, at most 200 characters; kcal 0 to 20000; protein 0 to 2000; date is ISO and not after `today`. Accepted rows are normalized: kcal rounded to a whole number, protein to one decimal, description trimmed.

- [ ] **Step 1: Write the failing tests**

```kotlin
// ProposalParserTest, today = 2026-12-02
fun parsesAndRounds()            // {"rows":[{"date":"2026-12-02","description":" kinder bueno white ","kcal":223.4,"protein_g":3.44}]}
                                 // -> Ok(listOf(LogRow(2026-12-02, "kinder bueno white", 223.0, 3.4)))
fun acceptsAPastDate()           // 2026-11-30 -> Ok
fun rejectsNoRows(); fun rejectsElevenRows(); fun rejectsBlankDescription(); fun rejectsNegativeKcal()
fun rejectsFutureDate()          // 2026-12-03 -> Invalid, reason mentions the date
fun rejectsBadDateFormat()       // "02/12/2026"
fun rejectsMissingField()        // no protein_g
fun rejectsTextWhereANumberBelongs(); fun rejectsJsonThatIsNotAnObject()
// every Invalid reason is a full English sentence naming the offending row number and field

// AgentPromptTest
fun includesDateDigestAndReferences()   // contains "2026-12-02", the digest text, "My usual items" and its body
fun mentionsLookupOnlyWhenAvailable()   // "web_lookup" present with lookupAvailable = true, absent with false
fun toolListFollowsLookupAvailability() // forRequest(false) == [proposeRows]; forRequest(true) == [proposeRows, webLookup]
fun toolSchemasAreValidJson()           // parametersJson parses; proposeRows requires date, description, kcal, protein_g
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.gemini.ProposalParserTest" --tests "app.calorielog.gemini.AgentPromptTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the three files**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/gemini app/src/test/kotlin/app/calorielog/gemini
git commit -m "Add agent instructions, tools and proposal validation"
```

---

### Task 8: Conversations and references on the phone

**Files:**
- Create: `chat/Models.kt`, `chat/JavaTimeSerializers.kt`, `chat/ConversationStore.kt`, `chat/ReferenceStore.kt`, `chat/TemporaryChatPolicy.kt`
- Test: `chat/ConversationStoreTest.kt`, `chat/ReferenceStoreTest.kt`, `chat/TemporaryChatPolicyTest.kt`

**Interfaces:**
- Consumes: `LogRow`, `ToolCall`, `WebSource`, `LogFailure`.
- Produces (all `@Serializable`; `LocalDate` and `Instant` use ISO string serializers; `LogRow` gets `@Serializable` too):

```kotlin
enum class ProposalState { DRAFT, SUPERSEDED, LOGGING, LOGGED, FAILED }
data class ToolResultItem(val callId: String?, val name: String, val resultJson: String)
sealed interface Entry { val id: String; val at: Instant }
data class UserEntry(override val id: String, override val at: Instant, val text: String, val images: List<String> = emptyList(),
                     val notes: List<String> = emptyList(), val unsent: Boolean = false) : Entry
data class ModelEntry(override val id: String, override val at: Instant, val text: String, val rawContentJson: String,
                      val sources: List<WebSource> = emptyList(), val calls: List<ToolCall> = emptyList()) : Entry
data class ToolResultEntry(override val id: String, override val at: Instant, val results: List<ToolResultItem>) : Entry
data class ProposalEntry(override val id: String, override val at: Instant, val rows: List<LogRow>, val state: ProposalState,
                         val failure: LogFailure? = null, val baseline: Int? = null) : Entry
enum class ConversationKind { TEMPORARY, SAVED }
data class Conversation(val id: String, val kind: ConversationKind, val name: String?, val entries: List<Entry> = emptyList(),
                        val pendingNotes: List<String> = emptyList(), val updatedAt: Instant)
data class ConversationSummary(val id: String, val name: String, val updatedAt: Instant, val lastLogged: String?, val hasReferences: Boolean)

class ConversationStore(private val root: File, private val newId: () -> String) {
    companion object { const val TEMPORARY_ID = "temporary" }
    fun temporary(): Conversation?                 // null when absent or unreadable
    fun newTemporary(now: Instant): Conversation   // discards any existing one, with its files
    fun load(id: String): Conversation?
    fun save(conversation: Conversation)
    fun listSaved(): List<ConversationSummary>     // newest first
    fun createSaved(name: String, now: Instant): Conversation
    fun keepTemporary(name: String, now: Instant): Conversation   // same entries and files, new id, kind SAVED
    fun rename(id: String, name: String)
    fun delete(id: String)
    fun addImage(conversationId: String, bytes: ByteArray, extension: String): String   // returns the file name
    fun imageBytes(conversationId: String, fileName: String): ByteArray
}

sealed interface RefScope { data object General : RefScope; data class Of(val conversationId: String) : RefScope }
enum class ReferenceKind { TEXT, IMAGES, PDF }
data class RefFile(val fileName: String, val mimeType: String)
data class Reference(val id: String, val name: String, val kind: ReferenceKind, val text: String? = null,
                     val files: List<RefFile> = emptyList(), val addedAt: Instant)
sealed class ReferenceError : Exception() { object TooLarge : ReferenceError(); object UnsupportedType : ReferenceError(); object BlankName : ReferenceError() }
class ReferenceStore(private val root: File, private val newId: () -> String) {
    fun list(scope: RefScope): List<Reference>
    fun addText(scope: RefScope, name: String, text: String, now: Instant): Reference
    fun addFiles(scope: RefScope, name: String, files: List<Pair<String, ByteArray>>, now: Instant): Reference   // mimeType to bytes
    fun rename(scope: RefScope, id: String, name: String)
    fun replaceText(scope: RefScope, id: String, text: String)
    fun replaceFiles(scope: RefScope, id: String, files: List<Pair<String, ByteArray>>)
    fun remove(scope: RefScope, id: String)
    fun fileBytes(scope: RefScope, fileName: String): ByteArray
}
object TemporaryChatPolicy { fun canContinue(conversation: Conversation?, now: Instant): Boolean }
```

Layout under `root`: `conversations/<id>/conversation.json`, `conversations/<id>/images/`, `conversations/<id>/refs.json`, `conversations/<id>/refs/`, `general/refs.json`, `general/refs/`. The temporary chat is the conversation with id `temporary`, so `keepTemporary` is a directory rename and its references move with it. Writes go to a temp file and are renamed into place.

Reference limits: images `image/jpeg`, `image/png`, `image/webp`, each at most 5 MB, at most 6 per reference; one `application/pdf` of at most 10 MB.

`canContinue` is true when the conversation has a `UserEntry`, was updated at most 60 minutes before `now`, and is not finished. It is finished when its latest `ProposalEntry` is `LOGGED` and no `UserEntry` follows it.

- [ ] **Step 1: Write the failing tests** (JUnit `TemporaryFolder`)

```kotlin
// ConversationStoreTest
fun savesAndLoadsEveryEntryType()            // a conversation with all four entry kinds round-trips equal
fun newTemporaryDiscardsTheOldOneAndItsFiles()
fun keepTemporaryMovesEntriesImagesAndReferences()   // temporary() == null afterwards; the saved one lists, with the image bytes readable
fun listSavedIsNewestFirstWithLastLoggedText() // lastLogged == "prato 600g, 900 kcal" from the latest LOGGED proposal's first row
fun deleteRemovesTheDirectory()
fun unreadableFileIsTreatedAsAbsent()        // garbage in conversation.json -> load returns null, no exception
fun createSavedRejectsABlankName()           // IllegalArgumentException

// ReferenceStoreTest
fun textReferenceRoundTrips(); fun generalAndConversationScopesAreSeparate()
fun rejectsAnImageOver5Mb()                  // ReferenceError.TooLarge, nothing written
fun rejectsAPdfOver10Mb(); fun rejectsAnUnsupportedType()   // "image/gif" -> UnsupportedType
fun replaceFilesDeletesTheOldFiles(); fun removeDeletesItsFiles(); fun rejectsABlankName()

// TemporaryChatPolicyTest, now = T
fun nullOrEmptyCannotContinue()
fun unfinishedWithinAnHourCanContinue()      // updatedAt = T - 59 min -> true
fun olderThanAnHourCannot()                  // T - 61 min -> false
fun loggedAndNothingSinceCannot()
fun loggedThenANewMessageCan()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.chat.*"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the five files**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/chat app/src/main/kotlin/app/calorielog/core/LogRow.kt app/src/test/kotlin/app/calorielog/chat
git commit -m "Store conversations and references on the phone"
```

---

### Task 9: Building a request from a conversation

**Files:**
- Create: `chat/RequestBuilder.kt`
- Test: `chat/RequestBuilderTest.kt`

**Interfaces:**
- Consumes: `Conversation` and entries, `Reference`, `RefScope`, `ConversationStore.imageBytes`, `ReferenceStore.fileBytes`, `GenerateRequest`, `Turn`, `Part`, `AgentPrompt`, `AgentTools`.
- Produces:

```kotlin
data class AgentContext(val today: LocalDate, val historyDigest: String, val generalRefs: List<Reference>,
                        val conversationRefs: List<Reference>, val lookupAvailable: Boolean)
interface FileSource { fun chatImage(conversationId: String, fileName: String): ByteArray; fun referenceFile(scope: RefScope, fileName: String): ByteArray }
class RequestTooLarge : Exception()
class RequestBuilder(private val files: FileSource) {
    companion object { const val MAX_INLINE_BYTES = 15 * 1024 * 1024; const val EARLIER_EXCHANGES = 8 }
    fun build(conversation: Conversation, context: AgentContext, model: String): GenerateRequest
}
```

Rules:
- Text references go into the system text through `AgentPrompt`. File references go first in `turns`, as one user turn: a `Text("Reference files follow.")`, then for each file a `Text` with the reference name and an `Inline`.
- `UserEntry` becomes a user turn: each note as `Text("[note] …")`, then its text, then its images. `ModelEntry` becomes `Turn.Model(rawContentJson)`. `ToolResultEntry` becomes a user turn of `ToolResult` parts. `ProposalEntry` is not sent.
- Consecutive user turns are merged into one, with `ToolResult` parts first.
- An exchange is a `UserEntry` and everything up to the next one. Everything after the latest `LOGGED` proposal is sent in full. Before that point, at most the 8 most recent exchanges are sent, and their images are replaced by `Text("[photo sent earlier]")`.
- If the inline bytes total more than 15 MB, throw `RequestTooLarge`. Nothing is dropped silently.
- `functions = AgentTools.forRequest(context.lookupAvailable)`, `googleSearch = false`.

- [ ] **Step 1: Write the failing tests**

```kotlin
fun mapsEntriesToTurnsInOrder()
fun mergesToolResultWithTheFollowingUserMessage()   // one user turn: [ToolResult, Text("plus 4 gyoza")]
fun notesComeBeforeTheUserText()                    // Text("[note] The owner logged 1 row.") then Text("and dessert")
fun imagesAfterTheLastLoggedProposalAreSent()
fun imagesBeforeItBecomeAPlaceholder()              // Text("[photo sent earlier]"), no Inline
fun keepsOnlyEightEarlierExchanges()                // 12 exchanges before the logged proposal -> the oldest 4 are absent
fun neverSeparatesAModelCallFromItsResult()         // the cut falls on an exchange boundary
fun referenceFilesLeadTheRequest()                  // first turn: Text, Text("Menu"), Inline(application/pdf)
fun textReferencesGoIntoTheSystemText()             // request.system contains the reference body
fun throwsWhenInlineBytesExceedTheLimit()           // two 8 MB references -> RequestTooLarge
fun proposalsAreNeverSent()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.chat.RequestBuilderTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `RequestBuilder.build`**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/chat/RequestBuilder.kt app/src/test/kotlin/app/calorielog/chat/RequestBuilderTest.kt
git commit -m "Build Gemini requests from a conversation"
```

---

### Task 10: Web lookup, both ways

**Files:**
- Create: `gemini/WebLookup.kt`
- Test: `gemini/WebLookupTest.kt`, `gemini/FakeGeminiApi.kt` (test source set)

**Interfaces:**
- Consumes: `GeminiApi`, `GenerateRequest`, `GeminiError`, `WebSource`.
- Produces:

```kotlin
enum class LookupRoute { MAIN_MODEL, FLASH_LITE_25, NONE, UNKNOWN }
interface LookupRouteStore { var route: LookupRoute }
sealed interface LookupResult { data class Answer(val text: String, val sources: List<WebSource>) : LookupResult; data object Unavailable : LookupResult }
class WebLookup(private val gemini: GeminiApi, private val store: LookupRouteStore) {
    companion object { const val FLASH_LITE_25_MODEL = "gemini-2.5-flash-lite" }
    suspend fun detect(apiKey: String, mainModel: String): LookupRoute      // also saves the result in the store
    suspend fun lookup(apiKey: String, mainModel: String, query: String): LookupResult
}
// test source set
class FakeGeminiApi : GeminiApi { val requests: MutableList<GenerateRequest>; fun enqueue(reply: ModelReply); fun enqueue(error: GeminiError); var models: List<ModelInfo> }
```

Both routes are the same call, a separate request with `googleSearch = true` and no functions; they differ only in the model. `detect` sends a one-line probe to the main model, then to `gemini-2.5-flash-lite` if the first is refused. `NoNetwork` and `Server` on a probe give `UNKNOWN` and leave a stored `MAIN_MODEL` or `FLASH_LITE_25` in place. Any other error means that route is refused. `lookup` uses the stored route, detecting first when it is `UNKNOWN`. If the lookup call is refused, it detects once more and retries once on the new route if that differs; otherwise it stores `NONE` and returns `Unavailable`.

- [ ] **Step 1: Write the failing tests**

```kotlin
fun paidKeyUsesTheMainModel()               // first probe OK -> MAIN_MODEL, exactly 1 request, googleSearch = true, functions empty
fun freeKeyFallsBackToFlashLite()           // QuotaExceeded then OK -> FLASH_LITE_25; 2nd request model == "gemini-2.5-flash-lite"
fun refusedOnBothIsNone()                   // NoAccess, ModelUnavailable -> NONE
fun networkTroubleIsUnknownAndKeepsAGoodRoute()   // store.route = FLASH_LITE_25, probe NoNetwork -> returns UNKNOWN, store still FLASH_LITE_25
fun lookupReturnsAnswerAndSources()
fun lookupOnNoneIsUnavailableWithoutACall()
fun lookupDetectsFirstWhenUnknown()
fun refusedLookupRedetectsAndRetriesOnce()  // route MAIN_MODEL, lookup QuotaExceeded, probes: main refused, flash-lite OK, lookup OK -> Answer
fun refusedEverywhereStoresNone()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.gemini.WebLookupTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `FakeGeminiApi` and `WebLookup`**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/gemini/WebLookup.kt app/src/test/kotlin/app/calorielog/gemini
git commit -m "Add web lookup with route detection by key"
```

---

### Task 11: The agent turn

**Files:**
- Create: `chat/AgentSession.kt`
- Test: `chat/AgentSessionTest.kt`

**Interfaces:**
- Consumes: `GeminiApi`, `RequestBuilder`, `AgentContext`, `WebLookup`, `ProposalParser`, `AgentTools`, entries, `FakeGeminiApi`.
- Produces:

```kotlin
enum class SendError { NO_NETWORK, BAD_KEY, NO_ACCESS, MODEL_UNAVAILABLE, QUOTA, BLOCKED, SERVER, TOO_LARGE, OTHER }
data class SendResult(val conversation: Conversation, val error: SendError? = null)
class AgentSession(private val gemini: GeminiApi, private val builder: RequestBuilder, private val lookup: WebLookup,
                   private val newId: () -> String, private val clock: Clock) {
    companion object { const val MAX_TOOL_ROUNDS = 4 }
    suspend fun send(conversation: Conversation, apiKey: String, model: String, context: AgentContext,
                     text: String, images: List<String>): SendResult
    suspend fun retry(conversation: Conversation, apiKey: String, model: String, context: AgentContext): SendResult
}
```

`send` appends a `UserEntry` that takes the conversation's `pendingNotes` (which are then cleared), then loops:

1. Build and call. On `GeminiError` or `RequestTooLarge`, mark that `UserEntry` `unsent = true`, drop any entries added after it in this call, and return with the mapped `SendError`. `retry` clears the flag and runs the same loop without adding a second `UserEntry`.
2. Append a `ModelEntry` with the reply's text, raw content, calls and sources.
3. With no calls, stop.
4. For each call, build one result. `propose_rows` goes through `ProposalParser`: on `Ok`, mark every `DRAFT` proposal `SUPERSEDED`, append a `ProposalEntry(DRAFT)`, and the result is `{"status":"shown_to_owner"}`; on `Invalid`, the result is `{"error":"<reason>"}`. `web_lookup` calls `WebLookup.lookup`: the result is `{"answer":…,"sources":[{"title":…,"url":…}]}` or `{"error":"lookup_unavailable"}`, and the sources are remembered. An unknown name gives `{"error":"unknown_function"}`.
5. Append one `ToolResultEntry` with all results. If every call was an accepted `propose_rows`, stop. Otherwise go to 1, at most 4 rounds in total.

Sources gathered from lookups in a turn are attached to the last `ModelEntry` of that turn.

- [ ] **Step 1: Write the failing tests** (`FakeGeminiApi`, a `WebLookup` over a second fake, fixed clock)

```kotlin
fun textReplyAppendsUserAndModelEntries()
fun pendingNotesMoveOntoTheUserEntry()        // conversation.pendingNotes empty afterwards, the UserEntry carries them
fun proposalCreatesADraftCardAndStops()       // 1 Gemini request; entries end ModelEntry, ProposalEntry(DRAFT), ToolResultEntry
fun aNewProposalSupersedesTheOldDraft()
fun invalidProposalIsSentBackAndCorrected()   // 1st reply: rows with a future date; 2nd: valid -> 2 requests, exactly one ProposalEntry,
                                              // the 2nd request contains the ToolResult {"error":...}
fun lookupResultFeedsTheNextRound()           // web_lookup -> 2nd request has the answer; the final ModelEntry carries the sources
fun unavailableLookupIsReportedToTheModel()   // result {"error":"lookup_unavailable"}
fun stopsAfterFourRounds()                    // model keeps calling web_lookup -> 4 requests, no crash
fun failureMarksTheMessageUnsentAndKeepsIt()  // QuotaExceeded -> error QUOTA, last entry is the UserEntry with unsent = true
fun retryResendsWithoutDuplicatingTheMessage()
fun tooLargeRequestIsReported()               // builder throws RequestTooLarge -> error TOO_LARGE
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.chat.AgentSessionTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement `AgentSession`**

- [ ] **Step 4: Run the tests** — same command, expected PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog/chat/AgentSession.kt app/src/test/kotlin/app/calorielog/chat/AgentSessionTest.kt
git commit -m "Run an agent turn with proposals and lookups"
```

---

### Task 12: Settings, sign-in and wiring

**Files:**
- Create: `settings/Settings.kt` (`Settings`, `AppLanguage`, `SettingsStore`, `KeyVault`), `settings/PrefsSettingsStore.kt`, `settings/AndroidKeyVault.kt`, `settings/AppLanguageSwitcher.kt`
- Create: `sheets/GoogleAuth.kt`, `sheets/LogRepository.kt`
- Create: `AppContainer.kt`; modify `CalorieLogApp.kt`
- Test: `sheets/LogRepositoryTest.kt`, `settings/InMemorySettings.kt` (test source set)

**Interfaces:**
- Consumes: `SheetsApi`, `SheetSnapshot`, `SheetError`, `LogFailure`, `Totals`, `LookupRoute`, `LookupRouteStore`, `TokenProvider`, both stores, `FileSource`.
- Produces:

```kotlin
enum class AppLanguage(val tag: String?) { SYSTEM(null), ENGLISH("en"), PORTUGUESE_BR("pt-BR") }
data class Settings(val model: String? = null, val spreadsheetId: String? = null, val language: AppLanguage = AppLanguage.SYSTEM,
                    val lookupRoute: LookupRoute = LookupRoute.UNKNOWN, val googleAuthorized: Boolean = false)
interface SettingsStore : LookupRouteStore { val settings: StateFlow<Settings>; fun update(change: (Settings) -> Settings) }
interface KeyVault { fun apiKey(): String?; fun setApiKey(value: String?) }
object AppLanguageSwitcher { fun apply(language: AppLanguage) }   // AppCompatDelegate.setApplicationLocales; empty list for SYSTEM

sealed interface AuthStep { data object Authorized : AuthStep; class NeedsConsent(val intent: PendingIntent) : AuthStep; data object Failed : AuthStep }
class GoogleAuth(private val context: Context) : TokenProvider {
    suspend fun begin(): AuthStep                 // Identity.getAuthorizationClient(context).authorize(...)
    fun finish(data: Intent?): Boolean            // getAuthorizationResultFromIntent
    override suspend fun token(): String          // silent authorize; throws SheetError.AuthRequired when consent is needed
    override suspend fun invalidate(token: String)   // clearToken
    suspend fun signOut()                         // revokeAccess
}

data class LogState(val snapshot: SheetSnapshot? = null, val totals: Totals? = null, val failure: LogFailure? = null, val loading: Boolean = false)
class LogRepository(private val api: SheetsApi, private val settings: SettingsStore, private val clock: Clock) {
    val state: StateFlow<LogState>
    fun today(): LocalDate                        // LocalDate.now(clock)
    suspend fun refresh()
    fun accept(snapshot: SheetSnapshot)           // after a successful log
    fun historyDigest(): String                   // HistoryDigest.build over the latest snapshot's rows, "" when none
}

class AppContainer(context: Context) {
    val settings: SettingsStore; val keyVault: KeyVault; val googleAuth: GoogleAuth
    val conversations: ConversationStore; val references: ReferenceStore
    val sheets: SheetsApi; val sheetLogger: SheetLogger; val logRepository: LogRepository
    val gemini: GeminiApi; val webLookup: WebLookup; val agentSession: AgentSession
    val clock: Clock   // Clock.systemDefaultZone()
}
// test source set
class InMemorySettings(initial: Settings = Settings()) : SettingsStore
class InMemoryKeyVault(var key: String? = null) : KeyVault
```

- The requested scope is `https://www.googleapis.com/auth/spreadsheets`. `drive.file` cannot open a sheet the app did not create.
- `AndroidKeyVault` encrypts the key with an AES-GCM key held in the Android Keystore and stores the ciphertext in `SharedPreferences`.
- `LogRepository.refresh` with no `spreadsheetId` sets `failure = null` and `snapshot = null`. A failed refresh keeps the previous snapshot and sets `failure`.
- Both stores use `context.filesDir`. `AppContainer` adapts them to `FileSource`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// LogRepositoryTest, FakeSheetsApi, zone America/Sao_Paulo
fun totalsAreForTheLocalDay() {
    // rows: 120 kcal on 2026-12-02, 500 kcal on 2026-12-03
    // clock at 2026-12-02T23:30 local -> totals.kcal == 120.0;  clock at 2026-12-03T00:30 local -> 500.0
}
fun failedRefreshKeepsTheLastSnapshot()      // failRead = NoNetwork -> failure == NO_NETWORK, snapshot unchanged
fun noSheetConfiguredIsNotAnError()
fun acceptReplacesTheSnapshotAndTotals()
fun digestComesFromTheLatestSnapshot()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.sheets.LogRepositoryTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the files**

- [ ] **Step 4: Run all tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/app/calorielog app/src/test/kotlin/app/calorielog
git commit -m "Add settings, Google sign-in, key storage and wiring"
```

---

### Task 13: Start screen and navigation

**Files:**
- Create: `ui/Navigation.kt`, `ui/common/Theme.kt`, `ui/common/TotalsPanel.kt`, `ui/common/Messages.kt`, `ui/start/StartViewModel.kt`, `ui/start/StartScreen.kt`
- Modify: `MainActivity.kt`, both `strings.xml`
- Test: `ui/start/StartViewModelTest.kt`

**Interfaces:**
- Consumes: `LogRepository`, `ConversationStore`, `TemporaryChatPolicy`, `SettingsStore`, `KeyVault`.
- Produces:

```kotlin
enum class SetupItem { GEMINI_KEY, GOOGLE_SIGN_IN, SHEET }
data class StartState(val totals: Totals? = null, val targets: Targets? = null, val failure: LogFailure? = null, val loading: Boolean = false,
                      val missing: List<SetupItem> = emptyList(), val canContinue: Boolean = false, val minutesSinceLastChat: Long? = null)
class StartViewModel(logRepository: LogRepository, conversations: ConversationStore, settings: SettingsStore, keyVault: KeyVault, clock: Clock) : ViewModel() {
    val state: StateFlow<StartState>
    fun onShown()                 // refreshes totals and the continue offer
    fun startOneOff(): String     // newTemporary(...); returns its id
    fun continueLast(): String    // ConversationStore.TEMPORARY_ID
}
object Routes { const val START = "start"; const val RECURRING = "recurring"; const val SETTINGS = "settings"
                fun chat(id: String) = "chat/$id"; fun references(conversationId: String?) = "references/${conversationId ?: "general"}" }
@Composable fun TotalsPanel(totals: Totals?, targets: Targets?, modifier: Modifier = Modifier)
@StringRes fun LogFailure.messageRes(): Int      // in Messages.kt; SendError.messageRes() is added in Task 14
```

Screen, per the spec's start sketch: date, `TotalsPanel`, the question, two large buttons "One-off meal" and "Recurring", a "Continue last chat" link with its age only when `canContinue`, links to general references and Settings, and a setup notice listing what is missing with a button to Settings. Back from any conversation returns here.

`TotalsPanel` shows `840 of 2,432` style numbers with the active locale's grouping, and the number alone when a target is null.

- [ ] **Step 1: Write the failing tests** (`Dispatchers.setMain` with a test dispatcher)

```kotlin
fun showsTotalsAndTargetsFromTheRepository()
fun listsWhatIsMissing()                       // no key, not authorized, no sheet -> [GEMINI_KEY, GOOGLE_SIGN_IN, SHEET]; all present -> empty
fun offersContinueOnlyForAnUnfinishedRecentChat()   // minutesSinceLastChat == 20 for a chat updated 20 minutes ago
fun oneOffDiscardsTheOldTemporaryChat()        // old chat with entries -> after startOneOff the temporary chat has none
fun continueKeepsTheTemporaryChat()
fun refreshFailureIsShownWithTheLastTotals()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.ui.start.StartViewModelTest"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the view model, screen, navigation host and strings in both languages**

Placeholder composables are enough for the routes later tasks fill.

- [ ] **Step 4: Run all tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`, `StringsParityTest` included.

- [ ] **Step 5: Commit**

```bash
git add app/src
git commit -m "Add the start screen and navigation"
```

---

### Task 14: Conversation screen

**Files:**
- Create: `ui/chat/ChatViewModel.kt`, `ui/chat/ChatScreen.kt`, `ui/chat/ProposalCard.kt`, `ui/chat/DecimalInput.kt`, `ui/media/ImagePreparer.kt`, `ui/media/Pickers.kt`, `app/src/main/res/xml/file_paths.xml`
- Modify: `AndroidManifest.xml` (a `FileProvider` with authority `app.calorielog.files`), `ui/common/Messages.kt`, `ui/Navigation.kt`, both `strings.xml`
- Test: `ui/chat/ChatViewModelTest.kt`, `ui/chat/DecimalInputTest.kt`, `ui/media/ImageSizingTest.kt`

**Interfaces:**
- Consumes: `AgentSession`, `SendResult`, `SendError`, `SheetLogger`, `LogResult`, `LogRepository`, `ConversationStore`, `ReferenceStore`, `AgentContext`, `SettingsStore`, `KeyVault`, `SetupItem`.
- Produces:

```kotlin
object DecimalInput { fun parse(text: String): Double? }   // accepts "223,5" and "223.5"; null for blank, negative or non-numeric
object ImageSizing { const val MAX_EDGE = 1536; fun target(width: Int, height: Int): Pair<Int, Int> }   // never upscales
object ImagePreparer { fun toJpeg(context: Context, uri: Uri): ByteArray }   // decodes, applies ImageSizing, JPEG quality 85

data class ChatState(val name: String? = null, val isTemporary: Boolean = true, val entries: List<Entry> = emptyList(), val sending: Boolean = false,
                     val sendError: SendError? = null, val missing: List<SetupItem> = emptyList(), val totals: Totals? = null, val targets: Targets? = null)
class ChatViewModel(conversationId: String, session: AgentSession, logger: SheetLogger, logRepository: LogRepository, conversations: ConversationStore,
                    references: ReferenceStore, settings: SettingsStore, keyVault: KeyVault, clock: Clock) : ViewModel() {
    val state: StateFlow<ChatState>
    fun send(text: String, images: List<ByteArray>)
    fun retrySend()
    fun editRow(proposalId: String, index: Int, row: LogRow)
    fun removeRow(proposalId: String, index: Int)
    fun logIt(proposalId: String)
    fun keep(name: String): String?     // the new conversation id, or null for a blank name
}
```

Behaviour:
- The conversation is saved after every change.
- `send` does nothing while `sending` or when text and images are both empty. It refreshes the log first if there is no snapshot, so the digest and totals are current.
- The `AgentContext` for a turn is `LogRepository.today()`, `LogRepository.historyDigest()`, the references of `RefScope.General` and of `RefScope.Of(conversationId)`, and `lookupAvailable = settings.lookupRoute != LookupRoute.NONE`.
- The messages for `SendError.QUOTA` and `SendError.MODEL_UNAVAILABLE` name the model setting and offer a button to Settings.
- `editRow` and `removeRow` apply to `DRAFT` and `FAILED` cards only. Editing a `FAILED` card clears its `baseline` and returns it to `DRAFT`. Removing the last row marks the card `SUPERSEDED`.
- `logIt` acts only on a `DRAFT` or `FAILED` card. It saves the card as `LOGGING` before calling `SheetLogger.log(spreadsheetId, rows, card.baseline, onBaseline = { save it on the card })`. On `Logged` the card becomes `LOGGED`, the snapshot goes to `LogRepository.accept`, and a note `The owner logged N row(s): <description, kcal, protein per row>.` joins `pendingNotes`. On `Failed` the card becomes `FAILED` with the reason.
- When a conversation is opened with a card still `LOGGING`, the view model calls `SheetLogger.log` for it again with the saved `baseline`.
- With no key, model, sign-in or sheet, `missing` is set and `send` or `logIt` does not run.

Screen: title and "Keep" for a temporary chat; `TotalsPanel`; messages; photos as thumbnails; source links under an agent message; `ProposalCard` showing each row with editable date, description, kcal and protein, a remove control per row, "Log it" and "Edit", a spinner while `LOGGING`, "Added to the sheet" when `LOGGED`, and the failure text with "Try again" when `FAILED`; an unsent message with "Try again"; an input row with camera (`TakePicture` through the `FileProvider`), gallery (`PickMultipleVisualMedia`, at most 4) and send; a "References" action opening `Routes.references(conversationId)`. Superseded cards are shown greyed without buttons.

- [ ] **Step 1: Write the failing tests**

```kotlin
// DecimalInputTest
assertEquals(223.5, DecimalInput.parse("223,5")); assertEquals(223.5, DecimalInput.parse("223.5")); assertEquals(900.0, DecimalInput.parse(" 900 "))
assertNull(DecimalInput.parse("")); assertNull(DecimalInput.parse("abc")); assertNull(DecimalInput.parse("-5")); assertNull(DecimalInput.parse("1,2,3"))

// ImageSizingTest
assertEquals(1536 to 1152, ImageSizing.target(4000, 3000)); assertEquals(1152 to 1536, ImageSizing.target(3000, 4000))
assertEquals(800 to 600, ImageSizing.target(800, 600))

// ChatViewModelTest
fun sendStoresImagesAndSavesTheConversation()
fun blankSendDoesNothing(); fun sendIsBlockedWhileSetupIsMissing()
fun doubleTapLogsOnce()                        // logIt twice in a row -> exactly 1 append on the fake sheet
fun cardIsSavedAsLoggingBeforeTheWrite()       // inspect the stored conversation from inside the fake's append
fun successMarksLoggedUpdatesTotalsAndQueuesANote()
fun failureMarksFailedWithTheReason()          // failRead = NoNetwork -> FAILED, failure == NO_NETWORK
fun retryAfterAnUnknownOutcomeDoesNotDuplicate()   // 1st attempt: append lands then throws and the verifying read fails -> FAILED;
                                                   // logIt again -> LOGGED, the row is in the sheet exactly once
fun interruptedLogIsResolvedOnOpen()           // stored card is LOGGING with baseline 5 and the rows already at row 6 -> LOGGED, appendCalls == 0
fun interruptedLogThatNeverLandedIsWrittenOnce()   // LOGGING with baseline 5, rows absent -> LOGGED, appendCalls == 1
fun editingAFailedCardReturnsItToDraftAndClearsBaseline()
fun removingTheLastRowSupersedesTheCard()
fun loggedCardCannotBeEditedOrLoggedAgain()
fun keepConvertsTheTemporaryChat()             // returns a new id; the conversation is SAVED with the same entries
fun keepRejectsABlankName()
fun sendFailureShowsTheErrorAndRetryWorks()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.ui.chat.*" --tests "app.calorielog.ui.media.*"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the view model, helpers, screen, card, pickers and strings in both languages**

Number fields on the card use `DecimalInput` and show a field error for a value it rejects. Numbers are displayed with the active locale's decimal separator.

- [ ] **Step 4: Run all tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src
git commit -m "Add the conversation screen with proposal cards and logging"
```

---

### Task 15: Recurring list and references screens

**Files:**
- Create: `ui/recurring/RecurringViewModel.kt`, `ui/recurring/RecurringScreen.kt`, `ui/references/ReferencesViewModel.kt`, `ui/references/ReferencesScreen.kt`
- Modify: `ui/Navigation.kt`, `ui/media/Pickers.kt` (PDF via `OpenDocument`), both `strings.xml`
- Test: `ui/recurring/RecurringViewModelTest.kt`, `ui/references/ReferencesViewModelTest.kt`

**Interfaces:**
- Consumes: `ConversationStore`, `ConversationSummary`, `ReferenceStore`, `Reference`, `RefScope`, `ReferenceError`, `ImagePreparer`.
- Produces:

```kotlin
class RecurringViewModel(conversations: ConversationStore, clock: Clock) : ViewModel() {
    val items: StateFlow<List<ConversationSummary>>
    fun refresh()
    fun create(name: String): String?          // the new id, or null for a blank name
    fun rename(id: String, name: String): Boolean
    fun delete(id: String)
}
enum class ReferenceProblem { TOO_LARGE, UNSUPPORTED_TYPE, BLANK_NAME }
data class ReferencesState(val general: List<Reference> = emptyList(), val conversation: List<Reference> = emptyList(),
                           val conversationName: String? = null, val showsConversationSection: Boolean = false, val problem: ReferenceProblem? = null)
class ReferencesViewModel(conversationId: String?, references: ReferenceStore, conversations: ConversationStore, clock: Clock) : ViewModel() {
    val state: StateFlow<ReferencesState>
    fun addText(scope: RefScope, name: String, text: String)
    fun addImages(scope: RefScope, name: String, jpegs: List<ByteArray>)
    fun addPdf(scope: RefScope, name: String, bytes: ByteArray)
    fun rename(scope: RefScope, id: String, name: String)
    fun replaceText(scope: RefScope, id: String, text: String)
    fun replaceImages(scope: RefScope, id: String, jpegs: List<ByteArray>)
    fun replacePdf(scope: RefScope, id: String, bytes: ByteArray)
    fun remove(scope: RefScope, id: String)
    fun dismissProblem()
}
```

Screens follow the spec's sketches. Recurring: a list with name, last logged text, a "menu attached" chip when the conversation has references, "New" asking for a name, and rename and delete from a long-press menu, with delete asking for confirmation. References: a "General" section and, when opened from a conversation, a "This conversation" section, each with add (text, photo or PDF), rename, replace and remove. Under a temporary chat the conversation section carries the hint that these go when the chat goes.

- [ ] **Step 1: Write the failing tests**

```kotlin
// RecurringViewModelTest
fun listsSavedConversationsNewestFirst(); fun createReturnsAnIdAndAppearsInTheList(); fun createRejectsABlankName()
fun renameChangesTheListedName(); fun deleteRemovesItAndItsReferences()

// ReferencesViewModelTest
fun openedFromStartShowsOnlyGeneral()          // conversationId = null -> showsConversationSection == false
fun openedFromAConversationShowsBothSections()
fun addTextAppearsInItsScopeOnly()
fun oversizeFileSetsAProblemAndAddsNothing()   // 11 MB PDF -> problem == TOO_LARGE
fun blankNameSetsAProblem(); fun removeDeletesIt(); fun renameAndReplaceTextPersist()
fun replacingAPdfKeepsTheReferenceAndSwapsTheFile()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.ui.recurring.*" --tests "app.calorielog.ui.references.*"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement both view models, both screens and the strings in both languages**

- [ ] **Step 4: Run all tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src
git commit -m "Add the recurring list and references screens"
```

---

### Task 16: Settings screen

**Files:**
- Create: `ui/settings/SettingsViewModel.kt`, `ui/settings/SettingsScreen.kt`
- Modify: `ui/Navigation.kt`, both `strings.xml`
- Test: `ui/settings/SettingsViewModelTest.kt`

**Interfaces:**
- Consumes: `SettingsStore`, `KeyVault`, `GeminiApi`, `WebLookup`, `LookupRoute`, `SheetsApi`, `SpreadsheetLink`, `GoogleAuth`, `AppLanguageSwitcher`, `LogRepository`.
- Produces:

```kotlin
enum class KeyStatus { NONE, CHECKING, OK, BAD_KEY, NO_NETWORK, OTHER }
enum class SheetStatus { NONE, CHECKING, OK, BAD_LINK, NOT_FOUND, NO_ACCESS, NO_LOG_TAB, UNEXPECTED_HEADERS, SIGN_IN_NEEDED, NO_NETWORK }
data class SettingsState(val hasKey: Boolean = false, val keyStatus: KeyStatus = KeyStatus.NONE, val models: List<ModelInfo> = emptyList(),
                         val model: String? = null, val lookupRoute: LookupRoute = LookupRoute.UNKNOWN, val checkingLookup: Boolean = false,
                         val googleAuthorized: Boolean = false, val sheetStatus: SheetStatus = SheetStatus.NONE, val language: AppLanguage = AppLanguage.SYSTEM)
class SettingsViewModel(settings: SettingsStore, keyVault: KeyVault, gemini: GeminiApi, webLookup: WebLookup, sheets: SheetsApi,
                        logRepository: LogRepository, applyLanguage: (AppLanguage) -> Unit) : ViewModel() {
    companion object { val MODEL_PREFERENCE = listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite") }
    val state: StateFlow<SettingsState>
    fun saveKey(key: String)
    fun chooseModel(id: String)
    fun checkLookupAgain()
    fun onGoogleAuthorized(authorized: Boolean)
    fun saveSheetLink(link: String)
    fun chooseLanguage(language: AppLanguage)
}
```

Behaviour:
- `saveKey` lists the models with the new key. On success it stores the key, keeps the current model if it is still listed, otherwise picks the first of `MODEL_PREFERENCE` that is listed, otherwise the first model, and then detects the lookup route. On `BadKey` the key is not stored.
- `chooseModel` saves the model and detects the lookup route again.
- `saveSheetLink` parses the link, reads the sheet (a read only), and saves the id only when the `Log` tab exists with the expected headers. It then refreshes `LogRepository`.
- `chooseLanguage` saves it and calls `applyLanguage`.

Screen: the key field, shown masked once saved, with "Save"; the model list; web lookup status as text for each route (`MAIN_MODEL`: on, using the chosen model; `FLASH_LITE_25`: on, using Gemini 2.5 Flash-Lite; `NONE`: not available with this key; `UNKNOWN`: not checked yet) with "Check again"; Google sign-in and sign-out, launching `GoogleAuth.begin()` and its consent intent; the sheet link field with its status; the language choice.

- [ ] **Step 1: Write the failing tests**

```kotlin
fun goodKeyIsStoredAndTheDefaultModelFollowsThePreference()   // models [3.5-flash-lite, 3.8-flash] -> "gemini-3.8-flash"
fun unknownModelsFallBackToTheFirstListed()
fun currentModelIsKeptWhenStillListed()
fun badKeyIsNotStored()                         // listModels throws BadKey -> keyStatus BAD_KEY, vault unchanged
fun savingAKeyDetectsTheLookupRoute()           // probes queued: refused, then OK -> lookupRoute FLASH_LITE_25, saved in settings
fun choosingAModelDetectsAgain(); fun checkAgainDetectsAgain()
fun badLinkIsRejected()                         // "hello" -> BAD_LINK, nothing saved
fun sheetWithoutLogTabIsRejected()              // NO_LOG_TAB, id not saved
fun sheetWithWrongHeadersIsRejected()           // UNEXPECTED_HEADERS, id not saved
fun goodSheetIsSavedAndNeverWrittenTo()         // id saved, sheetStatus OK, appendCalls == 0
fun sheetNeedsSignInFirst()                     // read throws AuthRequired -> SIGN_IN_NEEDED
fun choosingALanguageSavesAndAppliesIt()
```

- [ ] **Step 2: Run to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.calorielog.ui.settings.*"`
Expected: FAIL to compile.

- [ ] **Step 3: Implement the view model, the screen and the strings in both languages**

- [ ] **Step 4: Run all tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src
git commit -m "Add the settings screen"
```

---

### Task 17: Setup guide, live check and launch check

**Files:**
- Create: `docs/setup.md`
- Create: `app/src/test/kotlin/app/calorielog/live/LiveGeminiCheck.kt`

**Interfaces:**
- Consumes: `GeminiHttpApi`, `WebLookup`, `AgentTools`, `ProposalParser`, everything built so far.

- [ ] **Step 1: Write `docs/setup.md` for the owner**

Plain steps, each with what to click and what to expect:

1. **Gemini key.** Create a key in Google AI Studio on the free tier, with no billing account.
2. **Google Cloud project.** Create a project. Turn on the Google Sheets API. In the Google Auth Platform, configure the consent screen as External, then publish it to "In production". State why: in "Testing", Google's documentation says the grant expires after 7 days; in production the app shows a one-time "Google hasn't verified this app" screen, which is expected for a personal app. Create an OAuth client of type Android with package name `app.calorielog` and the SHA-1 printed by `keytool -list -v -keystore "%USERPROFILE%\.android\debug.keystore" -alias androiddebugkey -storepass android -keypass android`. No billing account is involved.
3. **Install.** Turn on USB debugging on the phone, connect it, run `./gradlew :app:assembleRelease`, then `adb install -r app/build/outputs/apk/release/app-release.apk`. Note that the app is signed with this PC's debug key, so builds from another PC need their own SHA-1 added.
4. **Settings in the app.** Paste the key, pick a model, sign in to Google, paste the sheet link, choose a language.
5. **First run on a copy.** Make a copy of the sheet in Google Sheets, paste the copy's link, log two meals, and check that the rows, the daily totals and the charts look right. Then paste the real sheet's link.
6. **Web lookup.** Explain the four statuses shown in Settings and that a paid key switches the route on its own.

- [ ] **Step 2: Write the live check**

`LiveGeminiCheck` is a JUnit class whose tests call `Assume.assumeTrue(System.getenv("GEMINI_API_KEY") != null)` first, so ordinary runs skip them. With the key and model from `GEMINI_MODEL` (default `gemini-4-hydrogen`) it checks, against the real API: the model list contains the model; a text request returns text; a request with a small generated JPEG returns text; a request with `AgentTools.proposeRows` and the prompt "I ate one 30 g whey shake, 120 kcal, 20 g protein. Propose it." returns a `propose_rows` call that `ProposalParser` accepts, and a second request carrying the tool result is accepted; and `WebLookup.detect` returns a route, which it prints. It never prints the key.

- [ ] **Step 3: Run the whole suite and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease`
Expected: `BUILD SUCCESSFUL`, live tests reported as skipped.

- [ ] **Step 4: Launch check on the emulator**

Start the existing AVD (`emulator -avd OpenSealAVD -no-snapshot-load`), wait for `adb wait-for-device` and `sys.boot_completed`, install the APK, start `app.calorielog/.MainActivity`, and capture `adb exec-out screencap -p`. Expected: the start screen with the question, both buttons and the setup notice. Switch the app language to Portuguese in Settings and capture again. Expected: the same screen in Portuguese. If the emulator does not boot within 5 minutes, record that this check was not run; do not mark it passed.

- [ ] **Step 5: Commit**

```bash
git add docs/setup.md app/src/test/kotlin/app/calorielog/live
git commit -m "Add the owner setup guide and the live Gemini check"
```

- [ ] **Step 6: Hand over to the owner**

Report what was verified automatically and what only the owner can verify: sign-in on a real phone, the live Gemini check with their key (`GEMINI_API_KEY=… ./gradlew :app:testDebugUnitTest --tests "app.calorielog.live.*"`), and the first run on a copy of the sheet.
