# Analytics tab: design

## Intent

The owner reads trends in their calorie sheet's analytics. The app should show them on the phone, so checking them does not mean opening the sheet.

## Goals

- 3, 7 and 14 day rolling averages.
- A chart of daily values with the three rolling averages over time.
- A chart of the average by weekday.
- Exact numbers by tapping a chart.

## Not in this version

The weight chart and a count of days over target. Both are listed in `docs/future-features.md`.

Anti-goals: the tab must not write to the sheet, must not call Gemini, and must not make a half-logged day look like a low one.

## Approaches

| Approach | Trade-off |
|---|---|
| **Draw the charts in the app with Compose's drawing canvas, from the log rows** (chosen) | No new library, full control of tapping and both themes. Axes and scaling are ours to write and test. |
| A chart library such as Vico | Less drawing code. Adds a dependency that has to keep up with this project's very new build tools, and its tap behaviour is its own. |
| Read the numbers the sheet already computes on `Aggregate` | Matches the sheet exactly, but the owner chose a different definition of the averages, and it ties the app to the sheet's layout. |

The owner answered the questions about behaviour. The choice of approach is the builder's recommendation.

## Behaviour

### Where it lives

A bottom bar with two tabs, **Log** (the present start screen) and **Analytics**. The bar shows only on those two screens. Back from Analytics returns to Log.

### Controls

- **Calories | Protein**, starting on Calories. It changes the averages and both charts.
- **30 days | 90 days | All**, starting on 30 days. It changes both charts.
- Both choices are remembered while the app is open.

### What counts

- A day's value is the sum of its complete rows in `Log`, read the same way as today's totals.
- Only days with at least one row count. A day with nothing logged is skipped, not counted as zero.
- Today is left out of the averages and of both charts until it is over.
- The N-day average is the mean of the N most recent counted days. With fewer than N, it shows as a dash.
- "30 days" and "90 days" mean that many calendar days ending yesterday.

### The screen, top to bottom

1. The two controls.
2. Three figures: the 3, 7 and 14 day averages as of the latest counted day. The time span control does not change them.
3. **Over time:** daily values, the three rolling averages and the target as a flat dashed line, with a legend. Dates are placed by calendar, so a skipped day leaves its space. The rolling lines are computed from the whole log, so they are already correct at the left edge of a shorter span.
4. **By weekday:** one bar per weekday, Sunday to Saturday, each the mean of that weekday's counted days in the span, with the target line.

The value axis starts at zero. Targets come from the sheet, as on the other screens. Without a target, no target line is drawn.

### Tapping

- On the long chart, a tap selects the nearest counted day and shows its date, value and three averages.
- On the weekday chart, a tap on a bar shows the weekday, its average and how many days went into it.

### States

- Opening the tab reads the sheet again. Earlier numbers stay on screen meanwhile.
- A failed read shows the same message as elsewhere, with **Try again**.
- With setup unfinished, the tab shows the setup notice.
- With no counted days, it says there is nothing to show yet.

## Constraints

- English and Brazilian Portuguese, with dates and numbers in the app's language. Light and dark themes.
- Rows without both calories and protein are left out, as they are from today's totals now.
- Chart lines must be told apart by more than colour alone.
- The repository is public: no real log entries in code, tests or docs.

## Testing

- Unit tests for the day totals, the averages, the time spans, the weekday means and which point a tap selects.
- A check of the drawn screen on the emulator in both languages and both themes.

## Left to the builder

Colours, chart sizes, label spacing and how the selected value is presented.
