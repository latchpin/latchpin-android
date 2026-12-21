import unittest
from xml.etree.ElementTree import Element, SubElement

import coverage_badge


class CoverageBadgeTest(unittest.TestCase):
    def report(self):
        report = Element("report")
        for metric in ("LINE", "BRANCH", "CLASS", "METHOD", "INSTRUCTION"):
            SubElement(report, "counter", type=metric, missed="0", covered="100000")
        return report

    def test_perfect_only_when_all_five_pass(self):
        report = self.report()
        self.assertIn("100%", coverage_badge.render(report))
        for metric in report:
            metric.set("missed", "1")
            self.assertNotIn("100%", coverage_badge.render(report))
            metric.set("missed", "0")

    def test_missing_or_empty_counter(self):
        report = self.report()
        report[0].set("covered", "0")
        with self.assertRaises(ValueError):
            coverage_badge.render(report)
        report.remove(report[0])
        with self.assertRaises(ValueError):
            coverage_badge.render(report)


if __name__ == "__main__":
    unittest.main()
