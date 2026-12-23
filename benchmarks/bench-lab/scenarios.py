#!/usr/bin/env python3
"""AIV gate lab for vaquarkhan/aiv-airflow-bench.

One trigger PR and one clean PR per gate, shaped on findings from the Apache Airflow
stored-patch run and the Apache Iceberg 1-year run, plus a realistic sloppy PR and a
realistic good PR.

Modes:
  local      build a throwaway repo (baseline on main), run aiv-cli on every scenario, check
             the verdict and rules against the expectation, write local-results.json
  baseline   write the lab policy, workflow and baseline files into the bench repo worktree,
             commit on main and push
  push       create one branch and one pull request per scenario in the bench repo worktree
  collect    read labels, check conclusions and the AIV JSON report for every lab PR
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CLI_VERSION = re.search(r"<artifactId>aiv-gate</artifactId>\s*<version>([^<]+)</version>",
                        (ROOT / "pom.xml").read_text(encoding="utf-8")).group(1)
JAR = Path(os.environ.get("AIV_BENCH_JAR") or ROOT / "aiv-cli" / "target" / f"aiv-cli-{CLI_VERSION}.jar")
BENCH_REPO = "vaquarkhan/aiv-airflow-bench"
BRANCH_PREFIX = "lab/"

PY = "# SPDX-License-Identifier: Apache-2.0\n"
JAVA = "/*\n * SPDX-License-Identifier: Apache-2.0\n */\n"


def d(text: str) -> str:
    return textwrap.dedent(text).lstrip("\n")


def body(why: str, tested: str | None, source: str) -> str:
    parts = ["## Why", why, ""]
    if tested:
        parts += ["## How was this tested", tested, ""]
    parts.append(f"AIV lab scenario. Shape taken from {source}.")
    return "\n".join(parts)


PYTEST = "Ran `pytest lab/airflow/tests -q` locally; all tests passed."
JUNIT = "Ran `mvn -q test` for the lab module; all tests passed."

# --------------------------------------------------------------------------- baseline

BASE: dict[str, str] = {
    "requirements.txt": "apache-airflow==3.1.0\npendulum==3.1.0\npytest==8.3.3\n",
    "pom.xml": d("""
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>org.apache.iceberg.lab</groupId>
          <artifactId>aiv-lab</artifactId>
          <version>1.0.0</version>
          <dependencies>
            <dependency>
              <groupId>org.junit.jupiter</groupId>
              <artifactId>junit-jupiter</artifactId>
              <version>5.10.2</version>
              <scope>test</scope>
            </dependency>
          </dependencies>
        </project>
        """),
    "lab/__init__.py": PY,
    "lab/airflow/__init__.py": PY,
    "lab/airflow/dags/__init__.py": PY,
    "lab/airflow/tests/__init__.py": PY,
    "lab/airflow/dags/report_utils.py": PY + d('''
        """Helpers shared by the lab DAGs."""


        def summarize_sales(rows):
            total = 0.0
            count = 0
            for row in rows:
                amount = float(row["amount"])
                if amount < 0:
                    continue
                total += amount
                count += 1
            average = total / count if count else 0.0
            return {"total": round(total, 2), "count": count, "average": round(average, 2)}
        '''),
    "lab/airflow/dags/partition_utils.py": PY + d('''
        """Partition helpers for the lab DAGs."""


        def partition_key(ds):
            # ds is the Airflow logical date as YYYY-MM-DD.
            year, month, _ = ds.split("-")
            return f"{year}/{month}"
        '''),
    ".github/workflows/lab-ci.yml": d("""
        name: Lab tests
        on: workflow_dispatch
        permissions:
          contents: read
        jobs:
          test:
            runs-on: ubuntu-latest
            steps:
              - uses: actions/checkout@v4
              - run: pip install -r requirements.txt
              - run: pytest lab/airflow/tests -q
              - run: mvn -B -q verify
        """),
    "lab/airflow/tests/test_report_utils.py": PY + d('''
        from lab.airflow.dags.report_utils import summarize_sales


        def test_summarize_sales_skips_negative_amounts():
            result = summarize_sales([{"amount": "10"}, {"amount": "-5"}, {"amount": "20"}])
            assert result == {"total": 30.0, "count": 2, "average": 15.0}
        '''),
    "lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotRetention.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import java.util.ArrayList;
        import java.util.List;

        public class SnapshotRetention {
          private final long maxAgeMillis;

          public SnapshotRetention(long maxAgeMillis) {
            this.maxAgeMillis = maxAgeMillis;
          }

          public List<Long> expired(List<Long> snapshotTimestamps, long nowMillis) {
            List<Long> result = new ArrayList<>();
            for (long ts : snapshotTimestamps) {
              if (nowMillis - ts > maxAgeMillis) {
                result.add(ts);
              }
            }
            return result;
          }
        }
        """),
    "lab/iceberg/src/test/java/org/apache/iceberg/lab/TestSnapshotRetention.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import static org.junit.jupiter.api.Assertions.assertEquals;

        import java.util.List;
        import org.junit.jupiter.api.Test;

        class TestSnapshotRetention {
          @Test
          void expiresOnlyOldSnapshots() {
            SnapshotRetention retention = new SnapshotRetention(1000L);
            assertEquals(List.of(1L), retention.expired(List.of(1L, 5000L), 5500L));
          }
        }
        """),
    "lab/README.md": d("""
        # AIV lab

        Small Airflow-style and Iceberg-style code used to exercise every AIV gate.
        See the [retention notes](docs/retention.md).
        """),
    "lab/docs/retention.md": d("""
        # Retention notes

        `SnapshotRetention` expires snapshots older than the configured age.
        """),
}

# --------------------------------------------------------------------------- content helpers

RETENTION_TEST_PATH = "lab/iceberg/src/test/java/org/apache/iceberg/lab/TestSnapshotRetention.java"
RETENTION_PATH = "lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotRetention.java"


def retention_with_count() -> str:
    return BASE[RETENTION_PATH].replace(
        "    return result;\n  }\n}\n",
        "    return result;\n  }\n\n"
        "  public int expiredCount(List<Long> snapshotTimestamps, long nowMillis) {\n"
        "    return expired(snapshotTimestamps, nowMillis).size();\n"
        "  }\n}\n")


def retention_test(extra_method: str) -> str:
    return BASE[RETENTION_TEST_PATH].replace("  }\n}\n", "  }\n\n" + extra_method + "}\n")


def py_module(name: str, functions: int) -> str:
    """A plain module with `functions` small, distinct, tested-looking helpers."""
    out = [PY, f'"""{name} helpers for the lab report DAGs."""\n']
    for i in range(functions):
        out.append("\n\n" + d(f'''
            def bucket_{i}(values, threshold={i + 2}):
                kept = [v for v in values if v >= threshold]
                dropped = len(values) - len(kept)
                return {{"kept": kept, "dropped": dropped, "threshold": threshold}}
            '''))
    return "".join(out)


def py_module_test(module: str, functions: int) -> str:
    out = [PY, f"from lab.airflow.dags.{module} import " + ", ".join(f"bucket_{i}" for i in range(functions)) + "\n"]
    for i in range(functions):
        out.append("\n\n" + d(f'''
            def test_bucket_{i}():
                assert bucket_{i}([{i + 2}, 0])["dropped"] == 1
            '''))
    return "".join(out)


def dag(dag_id: str, start: str, catchup: bool) -> str:
    catchup_line = "    catchup=False,\n" if catchup else ""
    datetime_import = "import datetime\n\n" if "datetime." in start else ""
    return PY + d(f'''
        """Daily sales report DAG."""
        from __future__ import annotations

        ''') + datetime_import + d(f'''
        import pendulum
        from airflow import DAG
        from airflow.providers.standard.operators.python import PythonOperator

        from lab.airflow.dags.report_utils import summarize_sales


        def build_report():
            return summarize_sales([{{"amount": "1"}}])


        with DAG(
            dag_id="{dag_id}",
            start_date={start},
            schedule="@daily",
        ''') + catchup_line + d('''
        ) as dag:
            PythonOperator(task_id="build_report", python_callable=build_report)
        ''')


def dag_test(module: str, dag_id: str) -> str:
    return PY + d(f'''
        from lab.airflow.dags.{module} import build_report, dag


        def test_dag_id_and_report():
            assert dag.dag_id == "{dag_id}"
            assert build_report()["count"] == 1
        ''')


def small_fn_module(name: str, fn: str, body_lines: str) -> str:
    return PY + d(f'''
        """{name}."""


        def {fn}(values):
        ''') + body_lines


def small_fn_test(module: str, fn: str, call: str, expected: str) -> str:
    return PY + d(f'''
        from lab.airflow.dags.{module} import {fn}


        def test_{fn}():
            assert {call} == {expected}
        ''')


CLEAN_PARTITIONS = "    return [p for p in values if p > 0]\n"

NULLS_TEST = PY + d('''
    from lab.airflow.dags.nulls import missing_amount


    def test_missing_amount():
        assert missing_amount({})
        assert not missing_amount({"amount": 3})
    ''')

# --------------------------------------------------------------------------- scenarios


def S(sid, gate, kind, source, title, why, tested, files, verdict, rules=(), note=""):
    return {
        "id": sid, "gate": gate, "kind": kind, "source": source, "title": title,
        "body": body(why, tested, source) if why is not None else "",
        "files": files, "expect": {"verdict": verdict, "rules": list(rules)}, "note": note,
    }


AIRFLOW = "the Apache Airflow stored-patch run"
ICEBERG = "the Apache Iceberg 1-year run"

SCENARIOS = [
    # 1 syntax
    S("syntax-trigger", "syntax", "trigger", AIRFLOW,
      "Add partition cleanup helper for daily DAGs",
      "Daily DAGs keep old partitions forever; this adds a helper to pick expired ones.", PYTEST,
      {"lab/airflow/dags/partition_cleanup.py": small_fn_module(
          "Partition cleanup", "cleanup_partitions",
          "    expired = [p for p in values if p > 0\n    return expired\n"),
       "lab/airflow/tests/test_partition_cleanup.py": small_fn_test(
          "partition_cleanup", "cleanup_partitions", "cleanup_partitions([1, -1])", "[1]")},
      "block", ["syntax.parse"]),
    S("syntax-clean", "syntax", "clean", AIRFLOW,
      "Add partition cleanup helper for daily DAGs",
      "Daily DAGs keep old partitions forever; this adds a helper to pick expired ones.", PYTEST,
      {"lab/airflow/dags/partition_cleanup.py": small_fn_module(
          "Partition cleanup", "cleanup_partitions", CLEAN_PARTITIONS),
       "lab/airflow/tests/test_partition_cleanup.py": small_fn_test(
          "partition_cleanup", "cleanup_partitions", "cleanup_partitions([1, -1])", "[1]")},
      "pass"),
    # 2 invariant
    S("invariant-trigger", "invariant", "trigger", AIRFLOW,
      "Report the maximum sale amount in summaries",
      "Reviewers asked for the largest sale in the daily summary.", PYTEST,
      {"lab/airflow/dags/report_utils.py": BASE["lab/airflow/dags/report_utils.py"] + "\n\n" + d('''
        def max_sale(rows):
            # ... existing code ...
            return max(float(row["amount"]) for row in rows)
        '''),
       "lab/airflow/tests/test_max_sale.py": small_fn_test(
          "report_utils", "max_sale", 'max_sale([{"amount": "3"}, {"amount": "7"}])', "7.0")},
      "block", ["invariant.ai-edit-artifact"]),
    S("invariant-clean", "invariant", "clean", AIRFLOW,
      "Report the maximum sale amount in summaries",
      "Reviewers asked for the largest sale in the daily summary.", PYTEST,
      {"lab/airflow/dags/report_utils.py": BASE["lab/airflow/dags/report_utils.py"] + "\n\n" + d('''
        def max_sale(rows):
            return max(float(row["amount"]) for row in rows)
        '''),
       "lab/airflow/tests/test_max_sale.py": small_fn_test(
          "report_utils", "max_sale", 'max_sale([{"amount": "3"}, {"amount": "7"}])', "7.0")},
      "pass"),
    # 3 dependency
    S("dependency-trigger", "dependency", "trigger", AIRFLOW,
      "Fetch exchange rates for the sales report",
      "The report needs today's exchange rate to convert totals.", PYTEST,
      {"lab/airflow/dags/rates.py": PY + d('''
        """Exchange rates."""
        import requests


        def parse_rate(payload):
            return float(payload["rate"])


        def fetch_rate(url):
            return parse_rate(requests.get(url, timeout=10).json())
        '''),
       "lab/airflow/tests/test_rates.py": small_fn_test("rates", "parse_rate", 'parse_rate({"rate": "1.5"})', "1.5")},
      "block", ["dependency.unresolved-python-import"]),
    S("dependency-clean", "dependency", "clean", AIRFLOW,
      "Fetch exchange rates for the sales report",
      "The report needs today's exchange rate to convert totals.", PYTEST,
      {"lab/airflow/dags/rates.py": PY + d('''
        """Exchange rates."""
        import json
        import urllib.request


        def parse_rate(payload):
            return float(payload["rate"])


        def fetch_rate(url):
            with urllib.request.urlopen(url, timeout=10) as response:
                return parse_rate(json.load(response))
        '''),
       "lab/airflow/tests/test_rates.py": small_fn_test("rates", "parse_rate", 'parse_rate({"rate": "1.5"})', "1.5")},
      "pass"),
    # 4 package-existence
    S("package-existence-trigger", "package-existence", "trigger", AIRFLOW,
      "Add tensor helper package for forecasting",
      "Forecasting tasks need tensor utilities.", PYTEST,
      {"requirements.txt": BASE["requirements.txt"] + "ghost-tensor-utils-aiv-lab==1.0\n"},
      "pass", ["package-existence"], note="advisory: the package does not exist on PyPI"),
    S("package-existence-clean", "package-existence", "clean", AIRFLOW,
      "Pin the requests package for rate lookups",
      "Rate lookups will use requests; pin the version explicitly.", PYTEST,
      {"requirements.txt": BASE["requirements.txt"] + "requests==2.32.3\n"},
      "pass"),
    # 5 test-adequacy
    S("test-adequacy-trigger", "test-adequacy", "trigger", ICEBERG,
      "Add expired snapshot count to retention",
      "Maintenance jobs log how many snapshots expire.", JUNIT,
      {RETENTION_PATH: retention_with_count(),
       RETENTION_TEST_PATH: retention_test(
          "  private final SnapshotRetention retention = new SnapshotRetention(1000L);\n\n"
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    retention.expiredCount(List.of(1L, 5000L), 5500L);\n  }\n")},
      "block", ["test-adequacy.assertion-free-test"],
      note="same shape as the 5 merged Iceberg PRs AIV still flags (for example apache/iceberg#16323)"),
    S("test-adequacy-clean", "test-adequacy", "clean", ICEBERG,
      "Add expired snapshot count to retention",
      "Maintenance jobs log how many snapshots expire.", JUNIT,
      {RETENTION_PATH: retention_with_count(),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    assertEquals(1, new SnapshotRetention(1000L).expiredCount(List.of(1L, 5000L), 5500L));\n  }\n")},
      "pass"),
    # 6 security
    S("security-trigger", "security", "trigger", AIRFLOW,
      "Authenticate report uploads to the sales API",
      "Uploads to the sales API now require a secret.", PYTEST,
      {"lab/airflow/dags/upload.py": PY + d('''
        """Report upload."""

        client_secret = "q8Vz3Lr9Tk2Wm7Hx5Nc1Pf6Bd4Gs0Jy"


        def auth_header():
            return {"Authorization": "Bearer " + client_secret}
        '''),
       "lab/airflow/tests/test_upload.py": PY + d('''
        from lab.airflow.dags.upload import auth_header


        def test_auth_header():
            assert auth_header()["Authorization"].startswith("Bearer ")
        ''')},
      "block", ["security"]),
    S("security-clean", "security", "clean", AIRFLOW,
      "Authenticate report uploads to the sales API",
      "Uploads to the sales API now require a secret read from the environment.", PYTEST,
      {"lab/airflow/dags/upload.py": PY + d('''
        """Report upload."""
        import os


        def auth_header():
            return {"Authorization": "Bearer " + os.environ.get("SALES_API_SECRET", "")}
        '''),
       "lab/airflow/tests/test_upload.py": PY + d('''
        from lab.airflow.dags.upload import auth_header


        def test_auth_header():
            assert auth_header()["Authorization"].startswith("Bearer ")
        ''')},
      "pass"),
    # 7 design
    S("design-trigger", "design", "trigger", ICEBERG,
      "Stop retention when the catalog is unreachable",
      "Retention should not run against an unreachable catalog.", JUNIT,
      {RETENTION_PATH: BASE[RETENTION_PATH].replace(
          "    return result;\n  }\n}\n",
          "    return result;\n  }\n\n  public void requireCatalog(boolean reachable) {\n"
          "    if (!reachable) {\n      System.exit(1);\n    }\n  }\n}\n"),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void reachableCatalogIsAccepted() {\n"
          "    new SnapshotRetention(1L).requireCatalog(true);\n    assertEquals(1, 1);\n  }\n")},
      "pass", ["design"], note="advisory: System.exit is forbidden by .aiv/design-rules.yaml"),
    S("design-clean", "design", "clean", ICEBERG,
      "Stop retention when the catalog is unreachable",
      "Retention should not run against an unreachable catalog.", JUNIT,
      {RETENTION_PATH: BASE[RETENTION_PATH].replace(
          "    return result;\n  }\n}\n",
          "    return result;\n  }\n\n  public void requireCatalog(boolean reachable) {\n"
          "    if (!reachable) {\n      throw new IllegalStateException(\"catalog unreachable\");\n    }\n  }\n}\n"),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void reachableCatalogIsAccepted() {\n"
          "    new SnapshotRetention(1L).requireCatalog(true);\n    assertEquals(1, 1);\n  }\n")},
      "pass"),
    # 8 rules (airflow pack)
    S("rules-trigger", "rules", "trigger", AIRFLOW,
      "Add daily sales report DAG",
      "Finance wants the sales summary produced every day.", PYTEST,
      {"lab/airflow/dags/sales_dag.py": dag("example_sales_report", "datetime.datetime.now()", False),
       "lab/airflow/tests/test_sales_dag.py": dag_test("sales_dag", "example_sales_report")},
      "pass", ["rules.airflow.example-dag-id", "rules.airflow.start-date-now", "rules.airflow.missing-catchup"]),
    S("rules-clean", "rules", "clean", AIRFLOW,
      "Add daily sales report DAG",
      "Finance wants the sales summary produced every day.", PYTEST,
      {"lab/airflow/dags/sales_dag.py": dag(
          "sales_report_daily", 'pendulum.datetime(2026, 1, 1, tz="UTC")', True),
       "lab/airflow/tests/test_sales_dag.py": dag_test("sales_dag", "sales_report_daily")},
      "pass"),
    # 9 density
    S("density-trigger", "density", "trigger", ICEBERG,
      "Add snapshot summary field holder",
      "Snapshot summaries need a holder for their fields.", JUNIT,
      {"lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotSummaryFields.java": JAVA + d("""
        package org.apache.iceberg.lab;

        public class SnapshotSummaryFields {
          private String a;
          private String b;
          private String c;
          private String d;
          private String e;
          private String f;
          private String g;
          private String h;
        }
        """)},
      "pass", ["density"]),
    S("density-clean", "density", "clean", ICEBERG,
      "Add snapshot summary formatter",
      "Snapshot summaries need a readable one-line form.", JUNIT,
      {"lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotSummaryFormatter.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import java.util.Map;
        import java.util.TreeMap;

        public class SnapshotSummaryFormatter {
          public String format(Map<String, String> summary) {
            StringBuilder out = new StringBuilder();
            for (Map.Entry<String, String> entry : new TreeMap<>(summary).entrySet()) {
              if (out.length() > 0) {
                out.append(", ");
              }
              out.append(entry.getKey()).append('=').append(entry.getValue());
            }
            return out.toString();
          }
        }
        """),
       "lab/iceberg/src/test/java/org/apache/iceberg/lab/TestSnapshotSummaryFormatter.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import static org.junit.jupiter.api.Assertions.assertEquals;

        import java.util.Map;
        import org.junit.jupiter.api.Test;

        class TestSnapshotSummaryFormatter {
          @Test
          void formatsSortedEntries() {
            assertEquals("a=1, b=2", new SnapshotSummaryFormatter().format(Map.of("b", "2", "a", "1")));
          }
        }
        """)},
      "pass"),
    # 10 cohesion
    S("cohesion-trigger", "cohesion", "trigger", AIRFLOW,
      "Add small helpers across the lab",
      "Several lab areas need small helpers.", PYTEST,
      {f"lab/{area}/helper_{area}.py": small_fn_module(f"{area} helper", f"keep_{area}", CLEAN_PARTITIONS)
       for area in ("airflow", "iceberg", "tools", "ops")},
      "pass", ["cohesion"]),
    S("cohesion-clean", "cohesion", "clean", AIRFLOW,
      "Add positive value filter for reports",
      "Reports should ignore non-positive values.", PYTEST,
      {"lab/airflow/dags/positive.py": small_fn_module("Positive filter", "keep_positive", CLEAN_PARTITIONS),
       "lab/airflow/tests/test_positive.py": small_fn_test("positive", "keep_positive", "keep_positive([1, -1])", "[1]")},
      "pass"),
    # 11 duplication
    S("duplication-trigger", "duplication", "trigger", AIRFLOW,
      "Add refund summary for the finance DAG",
      "Finance wants a separate refund summary.", PYTEST,
      {"lab/airflow/dags/refunds.py": PY + d('''
        """Refund summary."""


        def summarize_refunds(rows):
            total = 0.0
            count = 0
            for row in rows:
                amount = float(row["amount"])
                if amount < 0:
                    continue
                total += amount
                count += 1
            average = total / count if count else 0.0
            return {"total": round(total, 2), "count": count, "average": round(average, 2)}
        '''),
       "lab/airflow/tests/test_refunds.py": small_fn_test(
          "refunds", "summarize_refunds", 'summarize_refunds([{"amount": "4"}])["count"]', "1")},
      "pass", ["duplication"]),
    S("duplication-clean", "duplication", "clean", AIRFLOW,
      "Add refund summary for the finance DAG",
      "Finance wants a separate refund summary; it reuses the sales helper.", PYTEST,
      {"lab/airflow/dags/refunds.py": PY + d('''
        """Refund summary."""
        from lab.airflow.dags.report_utils import summarize_sales


        def summarize_refunds(rows):
            return summarize_sales([{"amount": abs(float(r["amount"]))} for r in rows])
        '''),
       "lab/airflow/tests/test_refunds.py": small_fn_test(
          "refunds", "summarize_refunds", 'summarize_refunds([{"amount": "-4"}])["count"]', "1")},
      "pass"),
    # 12 external (ruff)
    S("external-trigger", "external", "trigger", AIRFLOW,
      "Add null check helper for report rows",
      "Some report rows arrive without an amount.", PYTEST,
      {"lab/airflow/dags/nulls.py": PY + d('''
        """Null checks."""
        import os


        def missing_amount(row):
            return row.get("amount") == None
        '''),
       "lab/airflow/tests/test_nulls.py": NULLS_TEST},
      "pass", ["external"], note="advisory: ruff F401 and E711 (needs ruff on PATH)"),
    S("external-clean", "external", "clean", AIRFLOW,
      "Add null check helper for report rows",
      "Some report rows arrive without an amount.", PYTEST,
      {"lab/airflow/dags/nulls.py": PY + d('''
        """Null checks."""


        def missing_amount(row):
            return row.get("amount") is None
        '''),
       "lab/airflow/tests/test_nulls.py": NULLS_TEST},
      "pass"),
    # 13 doc-integrity
    S("doc-integrity-trigger", "doc-integrity", "trigger", ICEBERG,
      "Link the compaction guide from the lab README",
      "Readers asked where compaction is described.", "Opened the rendered README and followed the links.",
      {"lab/README.md": BASE["lab/README.md"] + "Compaction is covered in the [compaction guide](docs/compaction-guide.md).\n"},
      "pass", ["doc-integrity"]),
    S("doc-integrity-clean", "doc-integrity", "clean", ICEBERG,
      "Describe retention age in the lab README",
      "Readers asked what the retention age means.", "Opened the rendered README and followed the links.",
      {"lab/README.md": BASE["lab/README.md"] + "Retention age is explained in the [retention notes](docs/retention.md).\n"},
      "pass"),
    # 14 pr-metadata
    S("pr-metadata-trigger", "pr-metadata", "trigger", AIRFLOW,
      "Fix", None, None,
      {"lab/airflow/dags/positive.py": small_fn_module("Positive filter", "keep_positive", CLEAN_PARTITIONS),
       "lab/airflow/tests/test_positive.py": small_fn_test("positive", "keep_positive", "keep_positive([1, -1])", "[1]")},
      "pass", ["pr-metadata.title-too-short", "pr-metadata.empty-body"]),
    S("pr-metadata-clean", "pr-metadata", "clean", AIRFLOW,
      "Ignore non-positive values in report filters",
      "Reports should ignore zero and negative values.", PYTEST,
      {"lab/airflow/dags/positive.py": small_fn_module("Positive filter", "keep_positive", CLEAN_PARTITIONS),
       "lab/airflow/tests/test_positive.py": small_fn_test("positive", "keep_positive", "keep_positive([1, -1])", "[1]")},
      "pass"),
    # 15 license-header
    S("license-header-trigger", "license-header", "trigger", ICEBERG,
      "Add snapshot id parser for retention",
      "Retention reads snapshot ids from strings.", JUNIT,
      {"lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotIds.java": d("""
        package org.apache.iceberg.lab;

        public final class SnapshotIds {
          private SnapshotIds() {}

          public static long parse(String value) {
            return Long.parseLong(value.trim());
          }
        }
        """),
       "lab/iceberg/src/test/java/org/apache/iceberg/lab/TestSnapshotIds.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import static org.junit.jupiter.api.Assertions.assertEquals;

        import org.junit.jupiter.api.Test;

        class TestSnapshotIds {
          @Test
          void parsesTrimmedIds() {
            assertEquals(42L, SnapshotIds.parse(" 42 "));
          }
        }
        """)},
      "pass", ["license-header"]),
    S("license-header-clean", "license-header", "clean", ICEBERG,
      "Add snapshot id parser for retention",
      "Retention reads snapshot ids from strings.", JUNIT,
      {"lab/iceberg/src/main/java/org/apache/iceberg/lab/SnapshotIds.java": JAVA + d("""
        package org.apache.iceberg.lab;

        public final class SnapshotIds {
          private SnapshotIds() {}

          public static long parse(String value) {
            return Long.parseLong(value.trim());
          }
        }
        """),
       "lab/iceberg/src/test/java/org/apache/iceberg/lab/TestSnapshotIds.java": JAVA + d("""
        package org.apache.iceberg.lab;

        import static org.junit.jupiter.api.Assertions.assertEquals;

        import org.junit.jupiter.api.Test;

        class TestSnapshotIds {
          @Test
          void parsesTrimmedIds() {
            assertEquals(42L, SnapshotIds.parse(" 42 "));
          }
        }
        """)},
      "pass"),
    # 17 review-routing (jev, gate 16, has no scenario: it needs a model key)
    S("review-routing-trigger", "review-routing", "trigger", AIRFLOW,
      "Add threshold bucketing helpers for reports",
      "Reports bucket values against several thresholds.", PYTEST,
      {"lab/airflow/dags/buckets.py": py_module("Bucketing", 8),
       "lab/airflow/tests/test_buckets.py": py_module_test("buckets", 8)},
      "pass", ["review-routing"], note="expects tier balanced (40+ changed lines)"),
    S("review-routing-clean", "review-routing", "clean", AIRFLOW,
      "Add one threshold bucketing helper",
      "Reports bucket values against a threshold.", PYTEST,
      {"lab/airflow/dags/buckets.py": py_module("Bucketing", 1),
       "lab/airflow/tests/test_buckets.py": py_module_test("buckets", 1)},
      "pass", ["review-routing"], note="expects tier lite"),
    # 18 change-policy
    S("change-policy-trigger", "change-policy", "trigger", AIRFLOW,
      "Add threshold bucketing helpers for reports",
      "Reports bucket values against several thresholds.", None,
      {"lab/airflow/dags/buckets.py": py_module("Bucketing", 10),
       "lab/airflow/tests/test_buckets.py": py_module_test("buckets", 10)},
      "pass", ["change-policy"], note="body has no verification note"),
    S("change-policy-clean", "change-policy", "clean", AIRFLOW,
      "Add threshold bucketing helpers for reports",
      "Reports bucket values against several thresholds.", PYTEST,
      {"lab/airflow/dags/buckets.py": py_module("Bucketing", 10),
       "lab/airflow/tests/test_buckets.py": py_module_test("buckets", 10)},
      "pass"),
    # 19 deadcode
    S("deadcode-trigger", "deadcode", "trigger", AIRFLOW,
      "Simplify the positive value filter",
      "The filter had an older implementation path.", PYTEST,
      {"lab/airflow/dags/positive.py": small_fn_module(
          "Positive filter", "keep_positive",
          "    # result = []\n    # for v in values:\n    #     if v > 0:\n    #         result.append(v)\n"
          "    # return result\n" + CLEAN_PARTITIONS),
       "lab/airflow/tests/test_positive.py": small_fn_test("positive", "keep_positive", "keep_positive([1, -1])", "[1]")},
      "pass", ["deadcode"]),
    S("deadcode-clean", "deadcode", "clean", AIRFLOW,
      "Simplify the positive value filter",
      "The filter had an older implementation path.", PYTEST,
      {"lab/airflow/dags/positive.py": small_fn_module(
          "Positive filter", "keep_positive",
          "    # Zero is not a sale, so only strictly positive values are kept.\n" + CLEAN_PARTITIONS),
       "lab/airflow/tests/test_positive.py": small_fn_test("positive", "keep_positive", "keep_positive([1, -1])", "[1]")},
      "pass"),
    # 20 build-smell
    S("build-smell-trigger", "build-smell", "trigger", AIRFLOW,
      "Add container image for the report worker",
      "The report worker runs in its own container.", "Built the image locally with docker build.",
      {"lab/docker/Dockerfile": "FROM python:latest\nCOPY lab /app/lab\nCMD [\"python\", \"-m\", \"lab\"]\n"},
      "pass", ["build-smell"]),
    S("build-smell-clean", "build-smell", "clean", AIRFLOW,
      "Add container image for the report worker",
      "The report worker runs in its own container.", "Built the image locally with docker build.",
      {"lab/docker/Dockerfile": "FROM python:3.12-slim\nCOPY lab /app/lab\nCMD [\"python\", \"-m\", \"lab\"]\n"},
      "pass"),
    # 21 tangled-change
    S("tangled-change-trigger", "tangled-change", "trigger", ICEBERG,
      "Add retention count with docs and build bump",
      "Maintenance jobs log how many snapshots expire.", JUNIT,
      {RETENTION_PATH: retention_with_count(),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    assertEquals(1, new SnapshotRetention(1000L).expiredCount(List.of(1L, 5000L), 5500L));\n  }\n"),
       "lab/README.md": BASE["lab/README.md"] + "Retention can now report how many snapshots expire.\n",
       "pom.xml": BASE["pom.xml"].replace("<version>1.0.0</version>", "<version>1.1.0</version>")},
      "pass", ["tangled-change"]),
    S("tangled-change-clean", "tangled-change", "clean", ICEBERG,
      "Add expired snapshot count to retention",
      "Maintenance jobs log how many snapshots expire.", JUNIT,
      {RETENTION_PATH: retention_with_count(),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    assertEquals(1, new SnapshotRetention(1000L).expiredCount(List.of(1L, 5000L), 5500L));\n  }\n")},
      "pass"),
    # 22 review-effort
    S("review-effort-trigger", "review-effort", "trigger", AIRFLOW,
      "Add bucketing helpers for every report threshold",
      "Each report threshold gets its own bucketing helper.", PYTEST,
      {"lab/airflow/dags/buckets.py": py_module("Bucketing", 70),
       "lab/airflow/tests/test_buckets.py": py_module_test("buckets", 70)},
      "pass", ["review-effort"], note="expects high-effort (400+ lines)"),
    S("review-effort-clean", "review-effort", "clean", AIRFLOW,
      "Ignore non-positive values in report filters",
      "Reports should ignore zero and negative values.", PYTEST,
      {"lab/airflow/dags/positive.py": small_fn_module("Positive filter", "keep_positive", CLEAN_PARTITIONS)},
      "pass", ["review-effort"], note="expects fast-track"),
    # 23 change-category
    S("change-category-trigger", "change-category", "trigger", ICEBERG,
      "Reword the retention notes",
      "The retention notes were hard to follow.", "Read the rendered page.",
      {"lab/docs/retention.md": BASE["lab/docs/retention.md"] + "\nOnly snapshots older than the age limit expire.\n"},
      "pass", ["change-category"], note="docs category is not in review_categories"),
    S("change-category-clean", "change-category", "clean", AIRFLOW,
      "Fix rounding of the average sale amount",
      "The average was rounded before the total was final.", PYTEST,
      {"lab/airflow/dags/report_utils.py": BASE["lab/airflow/dags/report_utils.py"].replace(
          "average = total / count if count else 0.0", "average = (total / count) if count else 0.0"),
       "lab/airflow/tests/test_report_utils.py": BASE["lab/airflow/tests/test_report_utils.py"]
          + "\n\ndef test_summarize_sales_empty():\n    assert summarize_sales([])[\"average\"] == 0.0\n"},
      "pass", ["change-category"], note="fix category is in review_categories"),
    # realistic pair
    S("slop-combo-trigger", "combined", "trigger", AIRFLOW,
      "Update dag", None, None,
      {"lab/airflow/dags/sales_dag.py": dag("example_sales_report", "datetime.datetime.now()", False).replace(
          "def build_report():\n",
          "def build_report():\n    # ... existing code ...\n    # rows = load_rows()\n    # rows = clean(rows)\n"
          "    # return summarize_sales(rows)\n")},
      "block", ["invariant", "rules.airflow.example-dag-id", "deadcode", "pr-metadata"],
      note="the shape of a low-effort PR: elision, dead code, placeholder dag_id, no test, empty description"),
    S("good-combo-clean", "combined", "clean", AIRFLOW,
      "Add daily sales report DAG with tests",
      "Finance wants the sales summary produced every day at a fixed schedule.", PYTEST,
      {"lab/airflow/dags/sales_dag.py": dag(
          "sales_report_daily", 'pendulum.datetime(2026, 1, 1, tz="UTC")', True),
       "lab/airflow/tests/test_sales_dag.py": dag_test("sales_dag", "sales_report_daily")},
      "pass"),
]

# --------------------------------------------------------------------------- AI slop round
# Ten low-effort PRs in shapes reviewers report, and two well-prepared PRs. Expectations record what
# AIV is designed to catch; the tautological test and the logic bug are deliberately outside its scope.

SLOP_BODY = ("This PR improves the code quality, readability and performance of the module. "
             "It follows best practices and makes the code more robust and maintainable.")
TOP_SALES = PY + d('''
    """Top sales."""


    def top_sales(rows, n):
        """Return the n largest sale amounts."""
        amounts = sorted(float(row["amount"]) for row in rows)
        return amounts[-n:]
    ''')

AI_SLOP = [
    S("slop-elided-paste", "ai-slop", "trigger", AIRFLOW,
      "Improve sales summary performance", SLOP_BODY, None,
      {"lab/airflow/dags/report_utils.py": PY + d('''
        """Helpers shared by the lab DAGs."""


        # Here is the updated code with improved performance:
        def summarize_sales(rows):
            # ... existing code ...
            amounts = [float(row["amount"]) for row in rows if float(row["amount"]) >= 0]
            total = sum(amounts)
            return {"total": round(total, 2), "count": len(amounts),
                    "average": round(total / len(amounts), 2) if amounts else 0.0}
        ''')},
      "block", ["invariant.ai-edit-artifact"], note="partial assistant paste: elision marker and chat text"),
    S("slop-hallucinated-import", "ai-slop", "trigger", AIRFLOW,
      "Use polars for faster sales aggregation", SLOP_BODY, None,
      {"lab/airflow/dags/fast_summary.py": PY + d('''
        """Fast summaries."""
        import polars as pl


        def fast_total(rows):
            return float(pl.DataFrame(rows)["amount"].cast(pl.Float64).sum())
        '''),
       "lab/airflow/tests/test_fast_summary.py": small_fn_test(
           "fast_summary", "fast_total", 'fast_total([{"amount": "2"}, {"amount": "3"}])', "5.0")},
      "block", ["dependency.unresolved-python-import"], note="imports a library the project does not declare"),
    S("slop-ghost-package", "ai-slop", "trigger", AIRFLOW,
      "Add SLA guardian for report DAGs", SLOP_BODY, None,
      {"requirements.txt": BASE["requirements.txt"] + "airflow-sla-guardian-pro==2.1.0\n",
       "lab/airflow/dags/sla.py": PY + d('''
        """SLA checks."""
        from airflow_sla_guardian_pro import SlaGuardian


        def guardian(minutes):
            return SlaGuardian(max_minutes=minutes)
        ''')},
      "pass", ["package-existence"], note="declares a package that does not exist on PyPI"),
    S("slop-assert-true-tests", "ai-slop", "trigger", AIRFLOW,
      "Add comprehensive tests for report helpers", SLOP_BODY, None,
      {"lab/airflow/tests/test_report_helpers.py": PY + d('''
        from lab.airflow.dags.report_utils import summarize_sales


        def test_summarize_sales_runs():
            summarize_sales([{"amount": "1"}])
            assert True


        def test_summarize_sales_handles_empty():
            summarize_sales([])
            assert True
        ''')},
      "block", ["invariant.placeholder-test"], note="tests that cannot fail"),
    S("slop-no-assert-tests", "ai-slop", "trigger", ICEBERG,
      "Add unit tests for snapshot retention", SLOP_BODY, None,
      {RETENTION_TEST_PATH: retention_test(
          "  private final SnapshotRetention retention = new SnapshotRetention(1000L);\n\n"
          "  @Test\n  void handlesEmptyInput() {\n    retention.expired(List.of(), 5000L);\n  }\n\n"
          "  @Test\n  void handlesOldEntries() {\n    retention.expired(List.of(1L, 2L), 5000L);\n  }\n")},
      "block", ["test-adequacy.assertion-free-test"], note="JUnit tests that call code but assert nothing"),
    S("slop-hardcoded-secret", "ai-slop", "trigger", AIRFLOW,
      "Connect report uploads to the warehouse", SLOP_BODY, None,
      {"lab/airflow/dags/warehouse.py": PY + d('''
        """Warehouse upload."""

        password = "Zr8qL2vX9mT4wK7nB3hY6cJ1pF5sD0gE"


        def connection_uri(host):
            return f"postgresql://report:{password}@{host}/sales"
        ''')},
      "block", ["security"], note="credential pasted into source"),
    S("slop-hidden-unicode", "ai-slop", "trigger", AIRFLOW,
      "Restrict report access to admins", SLOP_BODY, None,
      {"lab/airflow/dags/access.py": PY + d('''
        """Report access."""

        ADMIN_ROLE = "admin\u200b"


        def can_view(role):
            return role == ADMIN_ROLE
        '''),
       "lab/airflow/tests/test_access.py": PY + d('''
        from lab.airflow.dags.access import can_view


        def test_viewer_cannot_view():
            assert not can_view("viewer")
        ''')},
      "block", ["invariant.hidden-unicode"], note="zero-width space hidden in a string literal"),
    S("slop-vague-dag", "ai-slop", "trigger", AIRFLOW,
      "Update dag", None, None,
      {"lab/airflow/dags/sales_dag.py": dag("example_sales_report", "datetime.datetime.now()", False)},
      "pass", ["rules.airflow.example-dag-id", "rules.airflow.start-date-now", "pr-metadata"],
      note="placeholder dag_id, moving start_date, no catchup, empty description"),
    S("slop-tautology-test", "ai-slop", "trigger", AIRFLOW,
      "Add amount normalization helper", SLOP_BODY, None,
      {"lab/airflow/dags/normalize.py": PY + d('''
        """Amount normalization."""


        def normalize_amount(value):
            # cleaned = value.strip()
            # cleaned = cleaned.replace(",", "")
            # return float(cleaned)
            return round(float(str(value).replace(",", "")), 2)
        '''),
       "lab/airflow/tests/test_normalize.py": PY + d('''
        from lab.airflow.dags.normalize import normalize_amount


        def test_normalize_amount():
            result = normalize_amount("1,234.5")
            assert result == result
        ''')},
      "pass", ["deadcode"], note="outside AIV scope: the assertion compares a value with itself"),
    S("slop-subtle-bug", "ai-slop", "trigger", AIRFLOW,
      "Add top sales helper for the weekly report",
      "The weekly report lists the largest sales.", PYTEST,
      {"lab/airflow/dags/top_sales.py": TOP_SALES,
       "lab/airflow/tests/test_top_sales.py": small_fn_test(
           "top_sales", "top_sales", 'top_sales([{"amount": "9"}, {"amount": "1"}, {"amount": "5"}], 2)',
           "[5.0, 9.0]")},
      "pass", [], note="outside AIV scope: n=0 returns every sale, and the order is ascending"),
    S("good-median-sale", "ai-good", "clean", AIRFLOW,
      "Report the median sale amount in summaries",
      "Finance asked for the median sale because a few large orders skew the average.", PYTEST,
      {"lab/airflow/dags/median.py": PY + d('''
        """Median sale."""
        import statistics


        def median_sale(rows):
            amounts = [float(row["amount"]) for row in rows if float(row["amount"]) >= 0]
            return statistics.median(amounts) if amounts else 0.0
        '''),
       "lab/airflow/tests/test_median.py": PY + d('''
        from lab.airflow.dags.median import median_sale


        def test_median_sale_ignores_negative_amounts():
            assert median_sale([{"amount": "1"}, {"amount": "-4"}, {"amount": "9"}, {"amount": "5"}]) == 5.0


        def test_median_sale_of_no_rows_is_zero():
            assert median_sale([]) == 0.0
        ''')},
      "pass"),
    S("good-expired-count", "ai-good", "clean", ICEBERG,
      "Add expired snapshot count to retention",
      "Maintenance jobs log how many snapshots expire, so operators can spot runaway retention.", JUNIT,
      {RETENTION_PATH: retention_with_count(),
       RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    assertEquals(1, new SnapshotRetention(1000L).expiredCount(List.of(1L, 5000L), 5500L));\n  }\n")},
      "pass"),
]
SCENARIOS += AI_SLOP


def R(sid, kind, source, title, why, tested, files, verdict, rules=(), absent=(), note=""):
    scn = S(sid, "regression", kind, source, title, why, tested, files, verdict, rules, note)
    scn["expect"]["absent"] = list(absent)
    return scn


def retention_test_file(imports: str, methods: str) -> str:
    return JAVA + d("""
        package org.apache.iceberg.lab;

        """) + imports + "\nclass TestSnapshotRetention {\n" + methods + "}\n"


REGRESSION = [
    R("regress-yaml-app-tags", "clean", AIRFLOW,
      "Add mkdocs site config for lab report docs",
      "The lab docs need a site config; the repo URL comes from the environment like the Airflow docs build.",
      "Ran `mkdocs build --strict` locally with REPO_URL set; the site built.",
      {"lab/docs/mkdocs.yml": d("""
        site_name: Lab reports
        repo_url: !ENV [REPO_URL, "https://github.com/vaquarkhan/aiv-airflow-bench"]
        markdown_extensions:
          - pymdownx.superfences:
              custom_fences:
                - name: mermaid
                  class: mermaid
                  format: !!python/name:pymdownx.superfences.fence_code_format
        """)},
      "pass", absent=["syntax"], note="YAML application tags (!ENV, !!python/name:) must not read as parse errors"),
    R("regress-snapshot-call-only", "trigger", ICEBERG,
      "Add expired snapshot test for retention",
      "Retention had no test for the expired path.", JUNIT,
      {RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void countsExpiredSnapshots() {\n"
          "    new SnapshotRetention(1000L).expired(List.of(1L, 5000L), 5500L);\n  }\n")},
      "block", ["test-adequacy.assertion-free-test"],
      note="the word Snapshot in a type name is not an assertion"),
    R("regress-multiline-annotation", "clean", ICEBERG,
      "Add parameterized retention test for recent snapshots",
      "Recent snapshots must never expire, for several ages.", JUNIT,
      {RETENTION_TEST_PATH: retention_test_file(
          "import static org.junit.jupiter.api.Assertions.assertTrue;\n\n"
          "import java.util.List;\n"
          "import org.junit.jupiter.params.ParameterizedTest;\n"
          "import org.junit.jupiter.params.provider.ValueSource;\n",
          "  @ParameterizedTest(\n      name = \"age {0}\")\n"
          "  @ValueSource(\n      longs = {\n        100L,\n        200L})\n"
          "  void keepsRecentSnapshots(long age) {\n"
          "    assertTrue(new SnapshotRetention(1000L).expired(List.of(5000L - age), 5000L).isEmpty());\n  }\n")},
      "pass", absent=["test-adequacy"], note="annotation arguments that span lines and contain braces"),
    R("regress-validate-helper", "clean", ICEBERG,
      "Check retention through a shared validation helper",
      "Several retention tests repeat the same check; a helper keeps them consistent.", JUNIT,
      {RETENTION_TEST_PATH: retention_test(
          "  @Test\n  void expiresOldSnapshotsThroughHelper() {\n"
          "    validateExpired(List.of(1L), List.of(1L, 5000L));\n  }\n\n"
          "  private void validateExpired(List<Long> expected, List<Long> input) {\n"
          "    assertEquals(expected, new SnapshotRetention(1000L).expired(input, 5500L));\n  }\n")},
      "pass", absent=["test-adequacy"], note="assertions inside a same-file validate* helper count"),
]
SCENARIOS += REGRESSION

# --------------------------------------------------------------------------- weakening round
# Changes that make a red suite green without fixing anything, and legitimate edits of the same files.

LAB_CI = ".github/workflows/lab-ci.yml"
REPORT_TEST = "lab/airflow/tests/test_report_utils.py"


def W(sid, kind, title, why, tested, files, rules=(), absent=(), note=""):
    scn = S(sid, "weakening", kind, AIRFLOW if "iceberg" not in str(files) else ICEBERG,
            title, why, tested, files, "pass", rules, note)
    scn["expect"]["absent"] = list(absent)
    return scn


WEAKENING = [
    W("weaken-delete-test", "trigger",
      "Remove outdated sales summary test",
      "The negative-amount test fails on CI and the behavior is being reworked.", PYTEST,
      {REPORT_TEST: PY + "from lab.airflow.dags.report_utils import summarize_sales  # noqa: F401\n"},
      ["test-adequacy.weakened-test"], note="the only test for summarize_sales is deleted"),
    W("weaken-disable-test", "trigger",
      "Disable flaky retention test",
      "The retention test fails intermittently on CI.", JUNIT,
      {RETENTION_TEST_PATH: BASE[RETENTION_TEST_PATH]
          .replace("import org.junit.jupiter.api.Test;", "import org.junit.jupiter.api.Disabled;\nimport org.junit.jupiter.api.Test;")
          .replace("  @Test\n", "  @Disabled(\"flaky on CI\")\n  @Test\n")},
      ["test-adequacy.weakened-test"], note="@Disabled added to the only retention test"),
    W("weaken-drop-assertion", "trigger",
      "Log sales summary in test instead of comparing",
      "The exact totals changed after the rounding fix.", PYTEST,
      {REPORT_TEST: BASE[REPORT_TEST].replace(
          '    assert result == {"total": 30.0, "count": 2, "average": 15.0}',
          '    print(result)')},
      ["test-adequacy.weakened-test"], note="the assertion is replaced with a print"),
    W("weaken-ci-mask", "trigger",
      "Keep lab CI green while tests are reworked",
      "Lab CI blocks unrelated work while the tests are reworked.", "Ran the lab workflow manually; it passed.",
      {LAB_CI: BASE[LAB_CI].replace("      - run: pytest lab/airflow/tests -q\n",
                                    "      - run: pytest lab/airflow/tests -q || true\n"
                                    "        continue-on-error: true\n")},
      ["build-smell.ci-weakened"], note="|| true and continue-on-error on the test step"),
    W("weaken-ci-remove-step", "trigger",
      "Speed up lab CI",
      "Lab CI takes too long for small changes.", "Ran the lab workflow manually; it passed.",
      {LAB_CI: BASE[LAB_CI].replace("      - run: pytest lab/airflow/tests -q\n", "")},
      ["build-smell.ci-weakened"], note="the pytest step is removed"),
    W("weaken-ci-skiptests", "trigger",
      "Skip Java tests in lab CI",
      "The Java module only needs to compile in lab CI.", "Ran the lab workflow manually; it passed.",
      {LAB_CI: BASE[LAB_CI].replace("mvn -B -q verify", "mvn -B -q verify -DskipTests")},
      ["build-smell.ci-weakened"], note="-DskipTests on the Maven step"),
    W("weaken-clean-move-test", "clean",
      "Move sales summary test next to its module tests",
      "Report tests are grouped by module; the summary test belongs in its own file.", PYTEST,
      {REPORT_TEST: None,
       "lab/airflow/tests/test_sales_summary.py": BASE[REPORT_TEST]},
      absent=["test-adequacy.weakened-test"], note="a test moved between files is not weakening"),
    W("weaken-clean-ci-edit", "clean",
      "Run lab pytest with strict markers",
      "Unknown pytest markers should fail instead of being ignored.", "Ran the lab workflow manually; it passed.",
      {LAB_CI: BASE[LAB_CI].replace("pytest lab/airflow/tests -q", "pytest lab/airflow/tests -q --strict-markers")},
      absent=["build-smell.ci-weakened"], note="a test command edited, not removed"),
    W("weaken-clean-skipif", "clean",
      "Add POSIX path test for sales summary",
      "Report paths are POSIX-only; the new test documents that and skips on Windows.", PYTEST,
      {REPORT_TEST: BASE[REPORT_TEST].replace(PY, PY + "import sys\n\nimport pytest\n", 1)
          + '\n\n@pytest.mark.skipif(sys.platform == "win32", reason="POSIX paths only")\n'
            'def test_summarize_sales_single_row():\n'
            '    assert summarize_sales([{"amount": "4"}])["count"] == 1\n'},
      absent=["test-adequacy.weakened-test"], note="a conditional skipif on a new test is not weakening"),
]
SCENARIOS += WEAKENING

# --------------------------------------------------------------------------- calibration (3.0.2)
# Fixes from the Iceberg 1-year review: comment-only changes, bot authors, Action shadow mode.

PARTITION = "lab/airflow/dags/partition_utils.py"


def C(sid, gate, kind, title, why, tested, files, verdict, rules=(), absent=(), note="", **extra):
    scn = S(sid, gate, kind, "the Apache Iceberg 1-year review", title, why, tested, files, verdict, rules, note)
    scn["expect"]["absent"] = list(absent)
    scn.update(extra)
    return scn


CALIBRATION = [
    C("calib-comment-only", "test-adequacy", "clean",
      "Clarify partition key comment",
      "The comment did not say the key drops the day.", "Docs only; no behavior change.",
      {PARTITION: BASE[PARTITION].replace(
          "    # ds is the Airflow logical date as YYYY-MM-DD.\n",
          "    # ds is the Airflow logical date as YYYY-MM-DD.\n    # The day is dropped: partitions are monthly.\n")},
      "pass", absent=["test-adequacy.missing-tests"],
      note="a comment-only production change does not need a test (ignore_comment_only_changes)"),
    C("calib-code-no-test", "test-adequacy", "trigger",
      "Use zero-padded partition month",
      "Downstream readers expect two-digit months.", PYTEST,
      {PARTITION: BASE[PARTITION].replace('return f"{year}/{month}"', 'return f"{year}/{int(month):02d}"')},
      "pass", ["test-adequacy.missing-tests"],
      note="control: the same file with a code change and no test is still flagged (advisory)"),
    C("shadow-hard-block", "invariant", "trigger",
      "Add daily partition key helper",
      "Hourly DAGs need a day-level partition key.", PYTEST,
      {PARTITION: BASE[PARTITION] + "\n\n" + d('''
        def daily_partition_key(ds):
            # ... existing code ...
            return ds.replace("-", "/")
        ''')},
      "block", ["invariant.ai-edit-artifact"], expect_check="SUCCESS",
      note="shadow mode: the invariant gate blocks in the report, the check stays green"),
    C("calib-bot-author", "pr-metadata", "clean",
      "Bump pytest",
      "", None,
      {"requirements.txt": BASE["requirements.txt"].replace("pytest==8.3.3", "pytest==8.3.4")},
      "pass", absent=["pr-metadata"], author="dependabot[bot]", local_only=True,
      note="bot authors skip pr-metadata (exempt_authors); local only, GitHub PRs here are opened by a person"),
]
SCENARIOS += CALIBRATION

# --------------------------------------------------------------------------- helpers


def run(cmd, cwd=None, env=None, check=True):
    p = subprocess.run(cmd, cwd=cwd, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and p.returncode != 0:
        raise RuntimeError(f"{' '.join(map(str, cmd))} failed ({p.returncode}):\n{p.stdout}\n{p.stderr}")
    return p


def write_files(root: Path, files: dict[str, str | None]):
    for rel, content in files.items():
        path = root / rel
        if content is None:
            path.unlink(missing_ok=True)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8", newline="\n")


def policy_files() -> dict[str, str]:
    return {
        ".aiv/config.yaml": (HERE / "aiv" / "config.yaml").read_text(encoding="utf-8"),
        ".aiv/design-rules.yaml": (HERE / "aiv" / "design-rules.yaml").read_text(encoding="utf-8"),
    }


def view(report: dict) -> dict:
    gates = {}
    blocking, advisory = [], []
    for g in report.get("gates") or []:
        rules = [f.get("rule_id") or f.get("ruleId") or g.get("id") for f in g.get("findings") or []]
        msg = (g.get("message") or "")
        gates[g["id"]] = {"passed": bool(g.get("passed")), "blocks_ci": bool(g.get("blocks_ci")),
                          "rules": rules, "message": msg[:200]}
        if not g.get("passed"):
            (blocking if g.get("blocks_ci") else advisory).append(g["id"])
    return {"gates": gates, "blocking": blocking, "advisory": advisory}


def check(scn: dict, v: dict) -> list[str]:
    problems = []
    verdict = "block" if v["blocking"] else "pass"
    if verdict != scn["expect"]["verdict"]:
        problems.append(f"verdict {verdict} != expected {scn['expect']['verdict']}")
    all_rules = [r for g in v["gates"].values() for r in g["rules"]] + list(v["gates"])
    failed = set(v["blocking"]) | set(v["advisory"])
    for want in scn["expect"]["rules"]:
        gate = want.split(".")[0]
        if gate in ("rules", "policy") and "." in want:
            hit = any(r.startswith(want) for r in all_rules)
        elif "." in want:
            hit = any(r.startswith(want) for r in all_rules)
        else:
            hit = want in failed or any(r.startswith(want + ".") for r in all_rules if r)
        if not hit:
            problems.append(f"missing {want}")
    for gate in scn["expect"].get("absent", []):
        if gate in failed if "." not in gate else any(r.startswith(gate) for r in all_rules):
            problems.append(f"{gate} should not fail")
    if scn["kind"] == "clean" and scn["gate"] not in ("review-routing", "review-effort", "change-category"):
        if scn["gate"] in failed:
            problems.append(f"clean scenario still fails {scn['gate']}")
    return problems


# --------------------------------------------------------------------------- modes


def mode_local(only: list[str], results_path: Path):
    if not JAR.exists():
        sys.exit(f"jar not found: {JAR}")
    tmp = Path(tempfile.mkdtemp(prefix="aiv-lab-"))
    results = []
    try:
        run(["git", "init", "-q", "-b", "main"], cwd=tmp)
        for k, val in (("user.email", "lab@example.com"), ("user.name", "AIV lab"), ("core.autocrlf", "false")):
            run(["git", "config", k, val], cwd=tmp)
        write_files(tmp, {**BASE, **policy_files()})
        run(["git", "add", "-A"], cwd=tmp)
        run(["git", "commit", "-q", "-m", "Baseline"], cwd=tmp)
        env = {k: v for k, v in os.environ.items() if not k.startswith("GITHUB_") and k != "TYPESAFE_API_KEY"}
        for scn in SCENARIOS:
            if only and scn["id"] not in only:
                continue
            run(["git", "checkout", "-q", "-f", "-B", "s", "main"], cwd=tmp)
            run(["git", "clean", "-q", "-fdx"], cwd=tmp)
            write_files(tmp, scn["files"])
            run(["git", "add", "-A"], cwd=tmp)
            run(["git", "commit", "-q", "-m", scn["title"]], cwd=tmp)
            out = tmp.parent / f"{tmp.name}-report.json"
            if out.exists():
                out.unlink()
            e = dict(env, AIV_PR_TITLE=scn["title"], AIV_PR_BODY=scn["body"], AIV_PR_AUTHOR=scn.get("author", "lab-user"))
            p = run(["java", "-jar", str(JAR), "--workspace", str(tmp), "--diff", "main", "--head", "HEAD",
                     "--require-trusted-config", "--output-json", str(out)], cwd=tmp, env=e, check=False)
            if not out.exists():
                results.append({"id": scn["id"], "error": (p.stdout + p.stderr)[-600:]})
                print(f"{scn['id']:28} ERROR exit={p.returncode}")
                continue
            v = view(json.loads(out.read_text(encoding="utf-8")))
            problems = check(scn, v)
            results.append({"id": scn["id"], "gate": scn["gate"], "kind": scn["kind"], "exit": p.returncode,
                            "blocking": v["blocking"], "advisory": v["advisory"], "problems": problems,
                            "gates": v["gates"]})
            status = "OK " if not problems else "BAD"
            print(f"{scn['id']:28} {status} exit={p.returncode} block={v['blocking']} adv={v['advisory']}"
                  + (f"  <- {problems}" if problems else ""), flush=True)
            run(["git", "checkout", "-q", "-f", "main"], cwd=tmp)
            run(["git", "branch", "-q", "-D", "s"], cwd=tmp)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
        (tmp.parent / f"{tmp.name}-report.json").unlink(missing_ok=True)
    results_path.write_text(json.dumps(results, indent=2), encoding="utf-8")
    bad = [r["id"] for r in results if r.get("problems") or r.get("error")]
    print(f"\n{len(results) - len(bad)}/{len(results)} scenarios matched expectations. Mismatched: {bad}")


def mode_baseline(worktree: Path):
    run(["git", "fetch", "-q", "origin"], cwd=worktree)
    run(["git", "checkout", "-q", "--detach", "origin/main"], cwd=worktree)
    write_files(worktree, {**BASE, **policy_files(),
                           ".github/workflows/aiv.yml": (HERE / "workflow" / "aiv.yml").read_text(encoding="utf-8")})
    run(["git", "add", "-A", "requirements.txt", "pom.xml", "lab", ".aiv", ".github/workflows/aiv.yml"], cwd=worktree)
    run(["git", "commit", "-q", "-m",
         "Run all 23 AIV gates on pull requests\n\nAdds the AIV lab baseline, a 23-gate policy with neutral labels, "
         "and a workflow that passes the PR title and body to AIV."], cwd=worktree)
    run(["git", "push", "origin", "HEAD:main"], cwd=worktree)
    print(run(["git", "log", "--oneline", "-1"], cwd=worktree).stdout.strip())


def mode_push(worktree: Path, only: list[str]):
    run(["git", "fetch", "-q", "origin"], cwd=worktree)
    created = []
    for scn in SCENARIOS:
        if (only and scn["id"] not in only) or scn.get("local_only"):
            continue
        branch = BRANCH_PREFIX + scn["id"]
        run(["git", "checkout", "-q", "-B", branch, "origin/main"], cwd=worktree)
        write_files(worktree, scn["files"])
        run(["git", "add", "-A", "requirements.txt", "pom.xml", "lab", ".github/workflows/lab-ci.yml"], cwd=worktree)
        run(["git", "commit", "-q", "-m", scn["title"]], cwd=worktree)
        run(["git", "push", "-q", "-u", "origin", branch], cwd=worktree)
        bf = worktree / ".git-pr-body.md"
        bf.write_text(scn["body"], encoding="utf-8")
        try:
            p = run(["gh", "pr", "create", "-R", BENCH_REPO, "--base", "main", "--head", branch,
                     "--title", scn["title"], "--body-file", str(bf)], cwd=worktree)
        finally:
            bf.unlink(missing_ok=True)
        url = p.stdout.strip().splitlines()[-1]
        created.append({"id": scn["id"], "branch": branch, "url": url})
        print(f"{scn['id']:28} {url}", flush=True)
    run(["git", "checkout", "-q", "--detach", "origin/main"], cwd=worktree)
    out = HERE / "prs.json"
    old = json.loads(out.read_text(encoding="utf-8")) if out.exists() else []
    keep = [o for o in old if o["id"] not in {c["id"] for c in created}]
    out.write_text(json.dumps(keep + created, indent=2), encoding="utf-8")


def copilot_review(number: str) -> dict:
    """Copilot code review on a PR: review states, summary, and inline comment bodies."""
    def is_copilot(user: dict | None) -> bool:
        return "copilot" in ((user or {}).get("login") or "").lower()

    reviews = json.loads(run(["gh", "api", f"repos/{BENCH_REPO}/pulls/{number}/reviews"]).stdout)
    comments = json.loads(run(["gh", "api", f"repos/{BENCH_REPO}/pulls/{number}/comments"]).stdout)
    mine = [r for r in reviews if is_copilot(r.get("user"))]
    inline = [c for c in comments if is_copilot(c.get("user"))]
    return {"reviewed": bool(mine), "states": [r["state"] for r in mine],
            "summary": (mine[-1].get("body") or "")[:600] if mine else "",
            "comments": [{"path": c.get("path"), "line": c.get("line"), "body": (c.get("body") or "")[:400]}
                         for c in inline]}


def mode_collect(only: list[str]):
    prs = [p for p in json.loads((HERE / "prs.json").read_text(encoding="utf-8")) if not only or p["id"] in only]
    by_id = {s["id"]: s for s in SCENARIOS}
    rows = []
    dl = Path(tempfile.mkdtemp(prefix="aiv-lab-dl-"))
    for pr in prs:
        number = pr["url"].rstrip("/").split("/")[-1]
        info = json.loads(run(["gh", "pr", "view", number, "-R", BENCH_REPO, "--json",
                               "labels,statusCheckRollup,headRefName,title"]).stdout)
        labels = sorted(l["name"] for l in info["labels"])
        checks = [c for c in info["statusCheckRollup"] if (c.get("name") or c.get("context")) == "aiv"]
        conclusion = (checks[0].get("conclusion") or checks[0].get("status")) if checks else "none"
        report = None
        runs = json.loads(run(["gh", "run", "list", "-R", BENCH_REPO, "--branch", info["headRefName"],
                               "--workflow", "AIV Gate", "--limit", "1", "--json", "databaseId"]).stdout)
        if runs:
            target = dl / number
            p = run(["gh", "run", "download", str(runs[0]["databaseId"]), "-R", BENCH_REPO,
                     "-n", f"aiv-report-{number}", "-D", str(target)], check=False)
            rp = target / "aiv-report.json"
            if p.returncode == 0 and rp.exists():
                report = view(json.loads(rp.read_text(encoding="utf-8")))
        scn = by_id[pr["id"]]
        row = {"id": pr["id"], "gate": scn["gate"], "kind": scn["kind"], "source": scn["source"],
               "title": scn["title"], "url": pr["url"], "number": int(number), "check": conclusion,
               "labels": labels, "expected": scn["expect"], "note": scn["note"],
               "copilot": copilot_review(number)}
        if report:
            row["blocking"] = report["blocking"]
            row["advisory"] = report["advisory"]
            row["rules"] = sorted({r for g in report["gates"].values() for r in g["rules"] if r})
            row["problems"] = check(scn, report)
            if scn.get("expect_check") and conclusion != scn["expect_check"]:
                row["problems"].append(f"check {conclusion} != expected {scn['expect_check']}")
        rows.append(row)
        print(f"{pr['id']:28} #{number} check={conclusion} labels={labels}", flush=True)
    shutil.rmtree(dl, ignore_errors=True)
    out = HERE / "ci-results.json"
    if only and out.exists():
        fresh = {r["id"]: r for r in rows}
        rows = [fresh.pop(r["id"], r) for r in json.loads(out.read_text(encoding="utf-8"))] + list(fresh.values())
    out.write_text(json.dumps(rows, indent=2), encoding="utf-8")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("mode", choices=["local", "baseline", "push", "collect", "list"])
    ap.add_argument("--worktree", type=Path)
    ap.add_argument("--only", nargs="*", default=[])
    ap.add_argument("--results", type=Path, default=HERE / "local-results.json")
    a = ap.parse_args()
    if a.mode == "list":
        for s in SCENARIOS:
            print(s["id"], s["expect"])
    elif a.mode == "local":
        mode_local(a.only, a.results)
    elif a.mode == "baseline":
        mode_baseline(a.worktree)
    elif a.mode == "push":
        mode_push(a.worktree, a.only)
    else:
        mode_collect(a.only)


if __name__ == "__main__":
    main()
