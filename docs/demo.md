# Demonstration and repository publication

## Local demonstration

Start Docker Desktop, open the ReplayGuard repository in VS Code, and open PowerShell.

1. Run `python .\scripts\verify_stage6.py` from the repository root.
2. The first gate builds two equivalent shop versions and passes. The second builds a temporary 1% discount mutation and fails for the expected pricing difference.
3. Open the printed report path under `reports/stage6-.../regression/regression.md`. The JSON version is beside it.
4. Inspect the pricing finding: the endpoint still returns 200, but /total changes from 900 to 990.
5. Open `docs/evaluation-results.md` for the measured functional evaluation and throughput.

The controlled regression exists only in the temporary source used by the smoke test. The correct local source and Git main branch remain suitable for an ordinary clean gate.

For a clean run from two Git revisions:

```powershell
python .\scripts\run_regression.py --baseline-ref HEAD --output "reports/local-$([Guid]::NewGuid().ToString('N'))"
```

## Publish to GitHub

Create an empty GitHub repository named ReplayGuard using your chosen visibility. Do not initialize it with an extra README or license when the existing local Git history is being pushed.

From the project root in PowerShell:

```powershell
git status
git remote -v
```

If origin is absent, add the repository URL you created:

```powershell
$remote = Read-Host 'Paste your new ReplayGuard GitHub repository HTTPS URL'
git remote add origin $remote
git push -u origin main
```

If origin is already configured for this project, use `git push -u origin main`. Do not overwrite an unrelated origin.

On GitHub, inspect the **Actions** tab for the ReplayGuard CI run. Both the Java unit and integration tests check and the API regression gate check should pass for the main clean control. Download the replayguard-report artifact and inspect regression.json and regression.md. The hosted clean workflow passed on main. See the [repository Actions history](https://github.com/AkshayRaoA/ReplayGuard/actions).

## Reproduce the pull request gate

The existing [demonstration pull request #1](https://github.com/AkshayRaoA/ReplayGuard/pull/1) failed the API gate with one blocking request and received an automated summary. The steps below describe how to reproduce that demonstration in a fresh repository; do not recreate the existing branch or PR.

After the clean main workflow succeeds, create a dedicated demonstration branch from main. The following example intentionally modifies only the pricing formula on that branch:

```powershell
git switch -c demo/discount-regression
python -c "from pathlib import Path; p=Path('shop-api/src/main/java/io/replayguard/shop/Pricing.java'); s=p.read_text(); a='BigDecimal.valueOf(discountPercent)'; assert s.count(a)==1; p.write_text(s.replace(a,'BigDecimal.valueOf(discountPercent / 10)'),encoding='utf-8')"
git add -- shop-api/src/main/java/io/replayguard/shop/Pricing.java
git commit -m "Demonstrate intentional coupon regression"
git push -u origin demo/discount-regression
```

Open a pull request from that branch into main. The workflow builds the actual base and head. The pricing unit test may fail as well, and independently the API gate should fail with the exact /total difference of 900 and 990. The same-repository summary comment should appear if repository token permissions allow it.

Do not merge the deliberately broken demonstration branch. Return to the clean main checkout with `git switch main` when finished. The PR and artifacts provide a reproducible demonstration of the regression gate. Once verified, configure the two checks as required for your main branch if available under the repository settings.
