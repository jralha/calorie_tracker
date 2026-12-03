# Analytics Tab Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** An Analytics tab with 3, 7 and 14 day rolling averages, a chart over time and a chart by weekday, read from the sheet's `Log` rows.

**Architecture:** Pure calculations in `core/`, pure chart geometry beside the screen, a view model over `LogRepository`, and charts drawn with Compose `Canvas`.

**Tech Stack:** Kotlin, Jetpack Compose Material3, navigation-compose, JUnit4. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-03-analytics-tab-design.md`

## Global Constraints

- Only days with at least one complete row count; today and later dates are left out everywhere.
- The N-day average is the mean of the N most recent counted days; with fewer than N, a dash.
- "30 days" / "90 days" are calendar days ending yesterday. Defaults: Calories, 30 days. Choices last while the app is open.
- The value axis starts at zero. No target line without a target.
- The tab never writes to the sheet and never calls Gemini.
- English and Brazilian Portuguese; light and dark. Lines differ by dash pattern or weight as well as colour.
- Colours (validated): light `#1f5fbf #169a6c #b86e00`, dark `#3987e5 #199e70 #c98500` for the 3, 7 and 14 day lines; daily values and targets in theme neutrals.
- No real log entries in code, tests or docs.

## Review Focus

- A log whose only rows are today's: the tab says there is nothing to show, rather than drawing zeros.
- Fewer than 3, 7 or 14 counted days: a dash, and no line for that average.
- A time span with no counted days while older ones exist: the figures still show, the charts say the span is empty.
- Every value zero and no target: the axis still has a positive top.
- A row dated in the future: ignored.

---

### Task 1: Calculations

**Files:** Create `app/src/main/kotlin/app/calorielog/core/Analytics.kt`; test `app/src/test/kotlin/app/calorielog/core/AnalyticsTest.kt`.

**Produces:**
- `enum class Metric { CALORIES, PROTEIN }`, `enum class TimeSpan(val days: Long?) { MONTH(30), QUARTER(90), ALL(null) }`
- `data class Averages(val three: Double?, val seven: Double?, val fourteen: Double?)`
- `data class DayPoint(val date: LocalDate, val value: Double, val averages: Averages)`
- `data class WeekdayMean(val day: DayOfWeek, val mean: Double?, val days: Int)`
- `data class Analytics(val latest: Averages?, val points: List<DayPoint>, val weekdays: List<WeekdayMean>, val from: LocalDate, val to: LocalDate)`; `latest` is null when no day counts at all.
- `Analytics.of(rows: List<LogRow>, metric: Metric, span: TimeSpan, today: LocalDate): Analytics`; `weekdays` always seven, Sunday first.

- [ ] Tests: day sums per metric; skipped days; today and future excluded; dashes below N; averages at a span's left edge use earlier days; span edges (day `today-30` in, `today-31` out); `latest` independent of span; weekday means and counts; only-today log; empty span with older data.
- [ ] Watch them fail, implement, watch them pass, commit.

### Task 2: Chart geometry

**Files:** Create `ui/analytics/ChartMath.kt`; test `ui/analytics/ChartMathTest.kt`.

**Produces:**
- `ChartMath.ticks(max: Double): List<Double>`: from 0, round steps (1, 2, 2.5, 5 × power of ten), 3 to 6 values, last ≥ max, last > 0.
- `ChartMath.position(date, from, to): Float` in 0..1; 0.5 when `from == to`.
- `ChartMath.nearest(fraction: Float, dates: List<LocalDate>, from, to): Int?`
- `ChartMath.bar(fraction: Float): Int` in 0..6.

- [ ] Tests first, then implementation, commit.

### Task 3: View model

**Files:** Create `ui/analytics/AnalyticsViewModel.kt`; test `ui/analytics/AnalyticsViewModelTest.kt`; modify `AppContainer.kt`.

**Consumes:** Task 1.
**Produces:** `class AnalyticsChoices { val metric, span: MutableStateFlow }` (one in `AppContainer`); `AnalyticsViewModel(logRepository, settings, keyVault, choices)` with `state: StateFlow<AnalyticsState>`, `onShown()`, `retry()`, `choose(Metric)`, `choose(TimeSpan)`; `AnalyticsState(metric, span, analytics: Analytics?, target: Double?, loading, failure: LogFailure?, missing: List<SetupItem>)`. `missing` excludes the Gemini key.

- [ ] Tests: reads and computes on shown; target follows metric; choices survive a new view model; missing setup reads nothing; failed read keeps earlier numbers and shows the failure; wrong headers give no analytics; no appends.
- [ ] Implement, pass, commit.

### Task 4: Screen and navigation

**Files:** Create `ui/analytics/AnalyticsScreen.kt`, `ui/analytics/Charts.kt`, `ui/common/TabBar.kt`, two tab icons in `res/drawable`; modify `ui/Navigation.kt` (`Routes.ANALYTICS`), `ui/start/StartScreen.kt` (takes `bottomBar`), both `strings.xml`.

- [ ] Build the screen as the spec orders it; tap selects a point or bar and shows its numbers under that chart.
- [ ] `./gradlew :app:testDebugUnitTest :app:assembleDebug` passes (includes string parity).
- [ ] Emulator: made-up log, both languages, both themes, taps. Commit.

### Task 5: Release

- [ ] Review the branch diff; merge to `master`; push; tag `v0.3.0`; confirm the release is published.
