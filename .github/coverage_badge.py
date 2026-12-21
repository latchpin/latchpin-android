"""Render the lowest of the five required JaCoCo percentages without rounding up."""
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]


def render(report):
    percentages = []
    for metric in ("LINE", "BRANCH", "CLASS", "METHOD", "INSTRUCTION"):
        counter = report.find(f"counter[@type='{metric}']")
        if counter is None:
            raise ValueError(f"Missing {metric}")
        covered, missed = int(counter.get("covered")), int(counter.get("missed"))
        if min(covered, missed) < 0 or covered + missed == 0:
            raise ValueError(f"Invalid {metric}")
        percentages.append(100 * covered // (covered + missed))
    value = min(percentages)
    color = "#218739" if value == 100 else "#b62324"
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="128" height="20" role="img">
  <title>Coverage - {value}%</title>
  <rect width="128" height="20" rx="4" fill="#444d56"/>
  <path fill="{color}" d="M78 0h46q4 0 4 4v12q0 4-4 4H78z"/>
  <g fill="white" text-anchor="middle" font-family="Verdana,sans-serif" font-size="11">
    <text x="39" y="14">Coverage</text>
    <text x="103" y="14">{value}%</text>
  </g>
</svg>"""


if __name__ == "__main__":
    print(render(ElementTree.parse(ROOT / "app/build/reports/jacoco/debugCoverage/debugCoverage.xml").getroot()))
