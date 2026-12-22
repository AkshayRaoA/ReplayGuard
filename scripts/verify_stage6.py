"""Exercise both gate outcomes with real, independently compiled shop code."""
from decimal import Decimal
from pathlib import Path
import shutil
import sys
import tempfile
import uuid

from run_regression import ROOT, archive_revision, build, identical_seed, jar_for, read_json, run_suite


def main() -> None:
    output = ROOT / "reports" / ("stage6-" + uuid.uuid4().hex[:12])
    fixture = read_json(ROOT / "fixtures" / "traffic.json")
    rules = read_json(ROOT / "fixtures" / "comparison-rules.json")
    with tempfile.TemporaryDirectory(prefix="replayguard-stage6-") as temporary:
        scratch = Path(temporary)
        source = scratch / "baseline"
        baseline_id = archive_revision("HEAD", source)
        identical_seed(source, ROOT)

        build(source, "shop-api")
        baseline_jar = scratch / "baseline.jar"
        shutil.copy2(jar_for(source, "shop-api"), baseline_jar)
        build(ROOT, "shop-api,replayguard")
        engine_jar = jar_for(ROOT, "replayguard")
        clean = run_suite(baseline_jar, jar_for(ROOT, "shop-api"), engine_jar, baseline_id,
                          "stage6-clean-worktree", fixture, rules, 4, output / "clean")
        if not clean["gatePassed"] or clean["blockingRequests"] != 0:
            raise RuntimeError("Equivalent shop builds did not pass the regression gate.")

        # The mutation exists only inside the disposable archived source tree.
        pricing = source / "shop-api/src/main/java/io/replayguard/shop/Pricing.java"
        original = pricing.read_text(encoding="utf-8")
        needle = "BigDecimal.valueOf(discountPercent)"
        if original.count(needle) != 1:
            raise RuntimeError("Pricing fixture changed; cannot construct the controlled mutation.")
        pricing.write_text(original.replace(needle, "BigDecimal.valueOf(discountPercent / 10)"), encoding="utf-8")
        build(source, "shop-api")
        mutant = run_suite(baseline_jar, jar_for(source, "shop-api"), engine_jar, baseline_id,
                           "discount-10-to-1-percent", fixture, rules, 4, output / "regression")
        if mutant["gatePassed"] or mutant["state"] != "FAIL" or mutant["blockingRequests"] < 1:
            raise RuntimeError("The deliberate pricing regression did not fail the gate.")
        report = read_json(output / "regression" / "regression.json")
        found = False
        for finding in report["findings"]:
            if finding["path"] != "/cart/price":
                continue
            for difference in finding["assessment"]["differences"]:
                if difference["path"] == "/total":
                    found |= (difference["category"] == "VALUE_CHANGED" and difference["severity"] == "HIGH"
                              and Decimal(difference["baseline"]["json"]) == Decimal("900")
                              and Decimal(difference["candidate"]["json"]) == Decimal("990"))
        if not found:
            raise RuntimeError("Expected exact HIGH-severity /total change from 900 to 990.")
    print("Reports:", output)
    print("STAGE6_LOCAL_GATE=PASS")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"STAGE6_LOCAL_GATE=FAIL {error}", file=sys.stderr)
        sys.exit(1)
