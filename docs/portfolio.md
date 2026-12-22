# Portfolio deployment and interview demo

## Preview locally

```powershell
python .\scripts\build_portfolio.py --output "reports/portfolio-$([Guid]::NewGuid().ToString('N'))"
```

Open the printed index.html path in a browser. The generated static site contains exactly five allowlisted files from the portfolio and dashboard folders. No reports, API keys, database files, source maps, environment files or private traffic are copied. The two built-in report examples are illustrative. The performance figures on the landing page are actual observed local measurements documented in stage11-results.md, not the example report's timing data.

## Publish on GitHub Pages

1. Commit and push the Stage 12 files to main.
2. Open repository **Settings → Pages**.
3. Under **Build and deployment → Source**, choose **GitHub Actions**.
4. Go to **Actions → Deploy ReplayGuard portfolio → Run workflow** and select main. If the workflow already succeeded automatically, no rerun is necessary.
5. Wait for both build and deploy jobs to succeed. Use the actual deployment URL shown in the workflow or Pages settings. For the default project-site URL, expect https://akshayraoa.github.io/ReplayGuard/.

The workflow publishes the explicit static asset allowlist, not the repository root. Only main can deploy. The browser viewer stores imported reports in memory and does not upload them. No public Java or database service is deployed by this workflow.

## 60–90 second demonstration recording guide

- 0–10 seconds: Show the landing page and explain the problem: HTTP 200 can conceal a wrong business result.
- 10–25 seconds: Open the illustrative regression and show POST /cart/price, /total, 900 versus 990. Point out that this built-in report is illustrative.
- 25–45 seconds: Open the verified GitHub pull request #1; show both failing checks and the automated bot summary.
- 45–60 seconds: Import the actual failed report artifact and show the exact differences; switch to the clean run to establish the control.
- 60–75 seconds: Show the measured benchmark and the independent Python API integration results.
- 75–90 seconds: Explain isolated databases, read-only allowlists, redaction and optional control-plane key. Close with the repository and demo links.

Record the browser and relevant GitHub pages using your existing screen recorder. Do not display credentials, private reports, environment variables or sensitive local paths. A demo recording is optional and must be recorded by the user; the repository currently includes the script, not a finished video.

## Resume and interview

- Built a Java 21/Spring Boot HTTP recording and replay engine that isolates baseline/candidate deployments, masks sensitive fields and compares semantic JSON changes.
- Detected 23/23 controlled functional mutations with 100% precision and recall across 28 controlled scenarios; detected a separate latency mutation.
- Processed 8,000 clean replay pairs with no failed or skipped pairs in a separate repeated synthetic load benchmark; achieved a median 302.94 pairs/s at 16 workers, 2.34× the one-worker median.
- Integrated a standalone Python API using exact GET route configuration; automated base/head regression gates, PR summaries and report dashboards with GitHub Actions and Docker.

Be prepared to explain why the results are controlled scenario-level measurements and how the application differs from a production service.

Optional: configure branch protection to require the Java test and API gate checks before merging. Do not merge the intentional regression demonstration PR.
