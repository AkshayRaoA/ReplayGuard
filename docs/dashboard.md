# ReplayGuard report explorer

The dashboard is a dependency-free local-first viewer for actual ReplayGuard JSON reports. No server, npm install, database, or API key is needed to open it.

## Open it

From the repository root in PowerShell:

```powershell
Start-Process .\dashboard\index.html
```

Select **Import JSON report** and open a `regression.json` file. Multiple reports can be imported and switched using the report selector. Files are read locally in browser memory; closing or reloading the page clears them. The viewer does not send or persist reports. Its repository link opens GitHub only if clicked.

## Use the verified GitHub demonstration

1. In the GitHub repository, open Actions and choose the successful clean main workflow.
2. Download and extract the `replayguard-report` artifact.
3. Import its `regression.json` into the dashboard.
4. Repeat with the deliberately failing pull request workflow to compare the two run results.
5. In the failed report, search for `/total` and expand the pricing finding to inspect the baseline and candidate JSON values.

The **Explore illustrative example** button gives an offline UI demonstration using invented report data. It is explicitly labeled and does not claim measured execution time or latency. Import actual reports for demonstrations of verified results.

## Features

- Gate result and revision identifiers from the imported report.
- Replay outcome counts, with a distinct unaccounted segment when applicable.
- Median and p95 latency charts for valid exchange pairs.
- Endpoint table with affected-only filtering.
- Search by endpoint, JSON pointer, or difference category; severity filtering uses the highest severity of each finding.
- Expandable baseline/candidate JSON previews, preserving exact numeric representations and missing versus null values.
- Truncation and comparison failure indicators; findings pagination.
- Rules and run metadata, JSON re-download without reserialization.
- Responsive layout, keyboard-accessible report import, no external assets.

## Validation and limitations

The engine owns gate decisions; the viewer displays the report rather than recomputing the decision. It does not start live recording/replay, authenticate users, or manage a server. The import accepts up to 64 MiB per report and validates the expected report shape. Imported strings are displayed as text, not HTML. A manually edited report is not cryptographically authenticated.

Optional browser test (synthetic schema fixtures, not benchmark evidence):

```powershell
python -m pip install playwright
python -m playwright install chromium
python .\dashboard\tests\test_dashboard.py
```

The viewer runs offline without Playwright. The browser test exercises report import, gate state, searches, unsafe text display, download fidelity and narrow viewport layout.
