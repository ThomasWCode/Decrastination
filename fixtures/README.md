# Fixtures

These source-parser examples follow shapes seen on 7 October 2026. Personal content was replaced or omitted (D-79). They cover overdue work, late deadlines and decks with only new cards. For a new shape, build a separate synthetic example. Keep any real capture under the ignored `private/` directory.

| File | What | How it was captured |
|---|---|---|
| `teams_widget_state.json` | The Teams widget's full store: 11 open assignments, handed-in memory, class colours; its titles, class names, descriptions and ids made up, its times as they were | `adb shell run-as com.teamsassignments.widget cat files/widget_state.json`. `scripts/pull_teams_state.ps1` pulls a fresh one into the git-ignored `private/` and checks the widget's signing key before accepting the pull. Use it privately to understand the shape |
| `anki_decks.json` | Deck names and new/learn/review counts visible in the AnkiDroid deck picker | `uiautomator dump` of the deck picker, parsed |
| `powerplanner_agenda.json` | The web API's agenda (both items), the selected semester, and the German class's timetable, from 8 Oct 2026, in the shape `GetClassesSchedulesAndMegaItems` gave them on 21 Nov 2026 | `scripts/powerplanner_probe.py --save`, then redacted for this public repo: the personal task renamed, 17 of the 18 classes and every room left out; reshaped on 21 Nov 2026 by that day's read (its field names and their order, the slots in a list of their own), once the two calls it was captured by had gone |

There is deliberately no Gmail fixture: the inbox holds other people's messages, and this repository is public. `scripts/gmail_probe.py --save` writes the real one to the git-ignored `private/`; tests use made-up messages in the shapes [`docs/spec/sources.md`](../docs/spec/sources.md) describes. New fixtures are made up, never taken from the phone (`uiautomator dump`, used for the decks' one, is no longer run on the phone: it unbinds its accessibility services).

Times in `teams_widget_state.json` are epoch milliseconds; `lastSuccessAt` 1791351744439 is 06:42 BST on 7 Oct 2026. Tests pin the clock with `Fixtures.at("2026-10-07T…")`, a London local time that evening (most at 12:00 or 22:00), so the "overdue", "due tonight" and "due tomorrow" buckets are stable.

## Synthetic store and Markdown examples

| Folder | What | Tested by |
|---|---|---|
| `stores/<date>/` | One folder per store shape. `Fixtures.shapeOrder` sorts by date and then by numeric version components. On one date, 7.10.1 follows 7.9.0. Keep all earlier folders and add the new release to [the migration record](../docs/plan_v4/data-and-migrations.md). Each shape is decoded and migrated. The latest also checks field coverage against the explicit default exceptions | `StoresDecodeTest` |
| `web/` | Shared cases for Felix's Markdown in `markdown.json` | `MdBlocksCasesTest` in `:engine` and `mdBlocks.test.ts` in `web/` |

From the repository root run `./gradlew :engine:test --tests '*StoresDecodeTest' --tests '*MdBlocksCasesTest'`. Install website dependencies once with `npm --prefix web ci` and run `npm --prefix web run test:unit -- src/mdBlocks.test.ts`.

All are made up: no task, event, person or address from the phone. The phone's own data is rehearsed in the git-ignored `private/` (`scripts/rehearse.sh`), never committed.
