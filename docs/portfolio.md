# Portfolio deployment and report examples

## Preview locally

```powershell
python .\scripts\build_portfolio.py --output "reports/portfolio-$([Guid]::NewGuid().ToString('N'))"
```

Open the printed index.html path in a browser. The generated static site contains five allowlisted files from the portfolio and dashboard folders, plus an optional public CI demonstration recording at the exact path below. No reports, API keys, database files, source maps, environment files or private traffic are copied. The two built-in report examples are illustrative. The performance figures on the landing page are actual observed local measurements documented in stage11-results.md, not the example report's timing data.

## Publish on GitHub Pages

1. Commit and push portfolio source changes to main.
2. Open repository **Settings → Pages**.
3. Under **Build and deployment → Source**, choose **GitHub Actions**.
4. Go to **Actions → Deploy ReplayGuard portfolio → Run workflow** and select main. If the workflow already succeeded automatically, no rerun is necessary.
5. Wait for both build and deploy jobs to succeed. Use the actual deployment URL shown in the workflow or Pages settings. For the default project-site URL, expect https://akshayraoa.github.io/ReplayGuard/.

The workflow publishes the explicit static asset allowlist, not the repository root. Only main can deploy. The browser viewer stores imported reports in memory and does not upload them. No public Java or database service is deployed by this workflow.

## Report examples

- The built-in clean and regression examples are illustrative and require no backend.
- For actual CI evidence, visit [pull request #1](https://github.com/AkshayRaoA/ReplayGuard/pull/1) and download the JSON report from its workflow artifacts.
- Import that report into the explorer to inspect the pricing change at `/total`.
- See [controlled functional evaluation](evaluation-results.md) and [measured load results](stage11-results.md) for the documented benchmark conditions and results.

Do not merge the intentional regression demonstration PR. Configure required branch checks if available in your repository settings.

## Add a real CI demonstration video

Record 30–60 seconds of the existing [intentional regression PR #1](https://github.com/AkshayRaoA/ReplayGuard/pull/1):

1. Show the PR title and failing API regression check.
2. Show the GitHub Actions bot summary with 14 successful replay pairs and one blocking request.
3. Open the failed workflow's actual report artifact. Show the pricing change (900 → 990) in its report.
4. Review the recording for secrets, personal information and private paths. Use a real screen recording, not the illustrative sample report.

Save the reviewed public recording in H.264 MP4 format at `portfolio/media/pr-failure.mp4` (maximum 50 MiB; include captions if narrating). The build copies only this exact optional video path and embeds a native video player with playback controls. If no video is present, the page links directly to the real PR instead; it never shows a broken player or represents an example as actual footage.

Preview the generated site before committing the recording. The Pages workflow automatically redeploys when files under `portfolio/` change. Do not include unrelated media or private reports.
