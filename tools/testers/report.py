#!/usr/bin/env python3
"""Puts the testers' results into one table, in Markdown.

    python3 report.py FOLDER_WITH_ALL_RESULTS
"""
import json
import pathlib
import sys


def main():
    results = [json.loads(path.read_text(encoding="utf-8")) for path in sorted(pathlib.Path(sys.argv[1]).rglob("result.json"))]
    print("| Tester | Version | Result | What went wrong |\n| --- | --- | --- | --- |")
    for result in results:
        wrong = [step for step in result["steps"] if not step["ok"]]
        words = "<br>".join(f"**{step['name']}:** {step['note']}".replace("|", "\\|").replace("\n", " ") for step in wrong)
        passed = f"{len(result['steps']) - len(wrong)} of {len(result['steps'])}"
        print(f"| {result['tester']} | {result['facts'].get('version', '?')} | {'✅' if not wrong else '❌'} {passed} | {words} |")
    print("\nEach tester's pictures and logs are in the files at the bottom of this page.\n")
    for result in results:
        print(f"<details><summary>{result['tester']}, {result['facts'].get('system', '')}</summary>\n")
        for step in result["steps"]:
            print(f"- {'✅' if step['ok'] else '❌'} {step['name']} ({step['seconds']} s) {step['note']}")
        print("\n</details>")


if __name__ == "__main__":
    main()
