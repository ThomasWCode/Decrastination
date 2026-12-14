# Decrastination · Documentation and unused code review

**14 December 2026 · Version 7.10.3 · main · `8de4b86d019f2c9861301be50aa53dc79b29c1a5`**

- **Start with recovery and consent.** A rebuilt server can start from an old commands snapshot before the documented recovery step. A WhatsApp-only reset skips the promised copy. An approval can omit the end of a long PC command, and cutting off an explicit PC task ends it permanently despite the retry wording.
- **The clearest low-risk cleanup** is [192 unused imports in 60 files](unused-imports.csv). In a separate copy, all four Kotlin modules compiled without those imports. A second build also removed 20 declarations and four direct Android dependencies. All 183 focused tests selected on that copy passed.
- **The most persistent source of drift** is the move from a timed planner to deadlines, manual focus sessions and a server-backed assistant. It still affects visible messages, the recovery flow, test assumptions and developer instructions. Some of the old names are essential for reading older data.
- **Deliverable** · This is a review of the original checkout. I added only the report files in this folder. No production code, existing documentation, dependencies, tests, fixtures or deployment settings were changed.

## Findings

| Chapter | Entries | What to use it for |
|---|---:|---|
| [Behaviour and inconsistent contracts](behaviour.md) | 28 | Follow a concrete case across layers, see its impact and check a correction. |
| [Unused code and duplication](unused-code.md) | 14 | Separate compiled removals from static candidates, compatibility concerns and useful test seams. |
| [Stale documentation and tests](documentation.md) | 24 | Correct the instructions, examples, descriptions and test coverage that no longer match the implementation. |
| [Unused Kotlin imports](unused-imports.csv) | 192 rows | Locate each import by repository path and original line. All rows belong to U01. |

- The **66 entries** group related observations under one identifier. Multiple manifestations of the same problem are kept together. The CSV is evidence for one entry. These counts are not a count of independent bugs.
- **P1** means a decision could be made on materially incomplete information, private data could travel further than described, or work or state could be lost. **P2** means other incorrect or inconsistent behaviour or a release check that can mislead. **P3** covers maintenance, test-only code, outdated descriptions and compatibility questions. These are review priorities, independent of the historic reports.
- The chapter links open the relevant checked-out files at their original lines. Line numbers refer to the revision above. The review uses 12 P1 entries (B01–B12), 21 P2 entries (B13–B28 and D01–D05), and 33 P3 entries (U01–U14 and D06–D24).

## Where to start

| Work to tackle together | Evidence and first check |
|---|---|
| Recovering state | [B01](behaviour.md#b01--a-rebuilt-server-can-start-in-commands-mode-on-an-old-snapshot) · [B02](behaviour.md#b02--reset-and-import-describe-the-wrong-recovery-options) · [D17](documentation.md#d17--recovery-messages-still-advise-using-protection-and-calendar-answers) · [D18](documentation.md#d18--storage-versions-and-android-storage-locations) · [D21](documentation.md#d21--hosting-promises-uninterrupted-copies-and-a-fixed-delay) — run a disposable restore and compare the confirmation for each reset against the files actually produced. |
| PC approval and stopping | [B03](behaviour.md#b03--the-approval-can-describe-only-the-beginning-of-a-pc-action) · [B04](behaviour.md#b04--cutting-off-an-explicit-pc-task-is-final) · [B05](behaviour.md#b05--a-one-off-worker-can-miss-a-stop-and-bypass-the-worker-lock) · [B15](behaviour.md#b15--a-tap-on-the-pc-approval-notification-opens-work-on-a-cold-start) · [B20](behaviour.md#b20--worker-pairing-instructions-leave-school-jobs-unavailable) · [B26](behaviour.md#b26--a-successful-pc-worker-test-leaves-both-output-streams-unclosed) — try an oversized ask, a busy one-off worker and a cut after the first local effect. |
| Data handling and disclosures | [B06](behaviour.md#b06--browser-address-inspection-can-run-with-no-timer) · [B07](behaviour.md#b07--an-unknown-contact-can-reach-a-model-prompt-as-a-phone-number) · [B08](behaviour.md#b08--a-separate-whatsapp-database-does-not-isolate-every-copy-of-its-content) · [B09](behaviour.md#b09--upload-names-are-available-to-the-access-logger) · [D08](documentation.md#d08--archive-actions-and-retained-file-metadata-are-described-too-broadly) · [D09](documentation.md#d09--whatsapp-and-gmail-coverage-differs-between-pages) · [D19](documentation.md#d19--push-notifications-carry-more-than-revisions) — trace a synthetic unknown contact, an idle browser event, a queued excerpt and a dummy filename. |
| Lost input and runner differences | [B10](behaviour.md#b10--editing-an-instruction-and-writing-a-task-note-can-lose-the-tail-of-the-input) · [B11](behaviour.md#b11--the-website-clears-a-standing-rule-even-when-it-was-refused) · [B12](behaviour.md#b12--a-full-whatsapp-batch-reaches-the-two-readers-differently) · [B16](behaviour.md#b16--a-command-retry-can-lose-the-undo-action-or-result-text) · [B19](behaviour.md#b19--the-website-cannot-express-both-limits-on-a-multi-line-setting) — exercise the exact limits, one over, and a retry after losing the first response. |
| Phone and website parity | [B13](behaviour.md#b13--the-phone-and-web-disagree-about-whose-credentials-are-in-use) · [B14](behaviour.md#b14--step-durations-change-between-the-task-sheet-and-the-timer) · [B17](behaviour.md#b17--the-mirror-offers-an-edit-it-cannot-accept) · [B18](behaviour.md#b18--the-stats-graph-describes-a-different-measure) · [B24](behaviour.md#b24--two-foreground-workers-share-one-notification-id) · [D15](documentation.md#d15--the-calendar-section-combines-three-different-rules) · [D16](documentation.md#d16--blocking-onboarding-and-navigation-still-describe-removed-behaviour) — use the same paired state, task and settings on both clients. |
| Reading, learning and accounting | [B21](behaviour.md#b21--a-repair-that-never-reaches-the-api-can-count-as-a-successful-call) · [B22](behaviour.md#b22--the-cost-bound-assumes-a-media-budget-the-send-paths-do-not-all-enforce) · [B23](behaviour.md#b23--the-learning-timeline-uses-completion-time-for-a-later-assessment) · [D10](documentation.md#d10--the-prose-around-the-generated-felix-inputs-has-fallen-behind) · [D11](documentation.md#d11--model-effort-profiles-and-the-optional-cap) · [D12](documentation.md#d12--reading-eligibility-input-identity-and-retries) · [D13](documentation.md#d13--anki-activity-and-timer-minutes-are-different-measurements) · [D14](documentation.md#d14--a-single-source-sync-can-affect-other-sources) — test eligibility, request limits and event ordering with local fakes. |
| Release and operating evidence | [B25](behaviour.md#b25--sleeping-and-mirroring-still-permit-housekeeping) · [B27](behaviour.md#b27--a-failed-teams-verification-can-still-replace-the-previous-pull) · [B28](behaviour.md#b28--the-phone-check-can-skip-the-calendar-after-a-failed-settings-read) · [D01](documentation.md#d01--browser-tests-seed-an-older-store-shape) · [D02](documentation.md#d02--the-project-type-check-excludes-broken-playwright-types) · [D03](documentation.md#d03--test-descriptions-overstate-which-pages-and-modes-are-covered) · [D04](documentation.md#d04--golden-comparison-version-checks-and-live-schema-checks-have-different-coverage) · [D05](documentation.md#d05--the-phone-debug-reference-promises-more-than-the-commands-do) · [D24](documentation.md#d24--the-power-planner-probe-is-more-permissive-than-the-app) — first align fixture selection, type checking and the stated scope of each helper. |
| Mechanical cleanup | [U01](unused-code.md#u01--192-unused-explicit-imports-in-60-kotlin-files) · [U02](unused-code.md#u02--20-declarations-without-a-required-in-tree-caller) · [U03](unused-code.md#u03--four-direct-android-dependency-declarations-compiled-away) · [U04](unused-code.md#u04--android-declarations-left-after-the-removal-of-protection) · [U05](unused-code.md#u05--ui-branches-whose-callers-always-supply-the-same-thing) · [U06](unused-code.md#u06--unused-inputs-and-response-fields-between-kotlin-and-react) · [U07](unused-code.md#u07--retired-day-move-and-photo-check-presentation) · [U08](unused-code.md#u08--redundant-pc-worker-code) · [U09](unused-code.md#u09--queue-objects-that-carry-unused-or-misleading-values) · [U10](unused-code.md#u10--two-independent-definitions-of-an-archive-month) · [U11](unused-code.md#u11--workflow-scaffolding-and-ignored-build-flags) — separate imports, code, UI and dependency changes to keep the diffs reviewable. |
| Compatibility and reference material | [U12](unused-code.md#u12--parent-code-and-clock-remnants-need-different-treatment) · [U13](unused-code.md#u13--retired-notification-and-model-identifiers-are-still-represented) · [U14](unused-code.md#u14--helpers-reachable-through-tests-only) · [D06](documentation.md#d06--the-repository-introductions-describe-different-products) · [D07](documentation.md#d07--fixture-instructions-still-name-a-deleted-planner-and-tests) · [D20](documentation.md#d20--the-pc-worker-description-stops-at-an-earlier-protocol) · [D22](documentation.md#d22--development-and-review-instructions-do-not-match-automation) · [D23](documentation.md#d23--older-comments-and-test-names-still-teach-the-discarded-model) — retain migration names, older shapes and dated decisions, then update the live references. |

## Scope and evidence

- The starting Git status was clean. The inventory was all **1,450 tracked files**. I indexed the 1,435 text files, checked the 31 existing Markdown files and their 393 local Markdown link occurrences, and parsed all 749 JSON files. No missing local Markdown target or ordinary heading anchor was identified in that pass. A valid link can still point to stale prose.
- This included 517 Kotlin files, with 341 production and 176 test or test-fixture files. The declaration checks combined text references with compiled method calls, field accesses and method handles across the four modules. Candidate review accounted for overrides, Android registration, callable references, Kotlin serialization, protocol consumers in TypeScript and names used by migration code. The [ruled-out examples](unused-code.md#candidates-ruled-out) show why a single name match was insufficient.
- I compared current specs, decisions, user-facing strings, release instructions, test cases and generated material against source. I treated dated plans, older reviews and snapshots as history unless they present a current instruction or claim. A later decision takes precedence when it explicitly replaces an earlier one.
- Coverage here means repository-wide inventory and automated checks plus manual review of candidate paths and cross-module contracts. It does not mean every line was individually read or every behaviour executed. The 13 PNGs, debug keystore and Gradle wrapper JAR were inventoried as binaries. Their contents were outside the dead-code analysis.

| Tracked area | Files | Main checks |
|---|---:|---|
| Android app | 147 | 87 production Kotlin files, 16 tests, manifest, resources, build declarations, UI and platform callbacks |
| Core | 56 | 36 production Kotlin files, 19 test or fixture sources, rules, domain types and build |
| Engine | 353 | 195 production Kotlin files, 120 test or fixture sources, 37 prompt and schema files, build, migrations, shared views and commands |
| Server | 45 | 23 production Kotlin files, 21 tests and build, queue, replay, storage, lifecycle and client contracts |
| Web | 52 | TypeScript, React, CSS, public assets, package declarations and lockfile, service worker, browser setup and tests |
| Worker | 7 | Runner, PC hook and relay, tools, tests and instructions |
| Fixtures | 728 | 723 store files in 40 dated shapes, three input fixtures, shared Markdown cases and README |
| Documentation | 28 | 16 specs, decisions, development, plans, prior reviews and the feedback record |
| Deploy, scripts and workflows | 21 | 10 deployment files, 8 repository helpers and 3 workflows |
| Root, Gradle and workspace configuration | 13 | Root documents, Gradle settings, wrapper, dependency catalog and tracked configuration |

## Verification

| Check | Result |
|---|---|
| Original checkout, offline | **16 passed** in four classes for store decoding and migrations, generated Felix inputs, golden prompts and Markdown cases. No skips or failures. The four modules' Kotlin production and test compilation succeeded. |
| First isolated copy | Removed only the 192 imports listed in the CSV. Debug and JVM production and test compilation passed. |
| Second isolated copy | Removed U02 and the four U03 declarations as well. Compilation passed. **183 tests passed** with no skips across 15 selected classes, split into 47 Android, 15 core, 117 engine and 4 server tests. |
| Website | **49 tests passed** in eight files. ESLint and the configured TypeScript check passed. The extra strict check outside the configured project reproduced **21 argument-type errors and 24 Node declaration errors**. Node also reproduced the wrong fixture selection in D01. |
| Worker | **23 tests passed** with local stand-ins. A focused allocation trace reproduced two unclosed stream warnings (B26). Separate in-memory mocks checked browser selection on re-pair, one-off locking and polling, a cut with no submitted answer, and the history length bound. |
| Scope of runtime evidence | No phone or browser end-to-end session, live API or mailbox, server deployment, backup restore, paid model call, release build, full CI run or repository-wide security scan. No private backups or live account data were used. The Android resource warning in U04 came from the existing lint report. |

## Running the checks again

- **Install** the repository's JDK 17 toolchain and Android SDK platform 36, Node 24 and Python 3.10 or newer. The Gradle wrapper resolves Kotlin and Android libraries on the first run. Omit `--offline` for an uncached checkout. The local wrapper used Gradle 9.3.1 with Android Studio's bundled JVM 25.0.2, targeting Java 17. The local JavaScript and Python checks used Node 24.18.0 and Python 3.14.
- **Web packages** install with `npm ci` in `web/`. Only the optional browser suite needs `npx playwright install chromium` and the server fat JAR. The worker's tests use the Python standard library. Its optional Windows tray uses `python -m pip install pystray pillow`. No dependency installation is required to read this report.
- The following PowerShell commands run from the repository root. The second Gradle invocation can also run against a disposable copy with U01–U03 removed. The cleanup experiments and instrumentation were kept outside the checkout. No new test source files are required.

```powershell
.\gradlew.bat --offline :engine:test --tests '*FelixInputsDocTest' --tests '*GoldenPromptsTest' --tests '*StoresDecodeTest' --tests '*MdBlocksCasesTest' :core:compileTestKotlin :server:compileTestKotlin :app:compileDebugUnitTestKotlin

.\gradlew.bat --offline :core:test --tests '*WeeklyRulesTest' :engine:test --tests '*SchemaLimitsTest' --tests '*WeekNoteTest' --tests '*TaskSheetModelTest' --tests '*TaskViewTest' --tests '*OwnTaskRulesTest' --tests '*FocusTest' --tests '*ChatViewTest' --tests '*SettingsViewTest' --tests '*StatsViewTest' :server:test --tests '*WorkQueueTest' :app:testDebugUnitTest --tests '*FormatTest' --tests '*NoticeIdTest' --tests '*AnkiRulesTest' --tests '*TaskSheetStateTest'

python -m unittest discover -s worker/tests
python -X tracemalloc=6 -W always::ResourceWarning -m unittest discover -s worker/tests -p test_pc.py -k RunTest

Push-Location web
npm ci
npm run lint
node node_modules/typescript/bin/tsc --noEmit
npm run test:unit
Pop-Location
```

- For the **additional diagnostic** in D02, the current checkout is expected to report errors. A future fix can install the missing declarations with `npm install --save-dev @types/node@24` in `web/` and correct the locator parameter. Running the check itself requires no edits.

```powershell
Push-Location web
node node_modules/typescript/bin/tsc --ignoreConfig --noEmit --strict --noUnusedLocals --noUnusedParameters --skipLibCheck --target ES2023 --lib ES2023,DOM,DOM.Iterable --module ESNext --moduleResolution bundler (Get-ChildItem e2e/*.ts).FullName vite.config.ts playwright.config.ts
Pop-Location
```

- For D01, this reads only the names and the two fixture version numbers.

```powershell
node -e "const fs=require('fs'),r='fixtures/stores/'; for(const s of [fs.readdirSync(r).sort().at(-1),'2026-12-13-7.10.1']) console.log(s,JSON.parse(fs.readFileSync(r+s+'/needs.json')).version)"
```
