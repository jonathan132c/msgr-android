#!/usr/bin/env python3
"""Fail closed on missing, malformed or regressed combined unit coverage."""
import json
import math
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def measure(root):
    rows = root.findall('counter')
    values = {}
    for metric in ('LINE', 'BRANCH', 'METHOD'):
        selected = [row for row in rows if row.get('type') == metric]
        if len(selected) != 1:
            raise ValueError('Missing or duplicated ' + metric)
        covered, missed = (int(selected[0].get(key, '')) for key in ('covered', 'missed'))
        if covered < 0 or missed < 0 or covered + missed <= 0:
            raise ValueError('Invalid or empty ' + metric)
        values[metric] = 100 * covered / (covered + missed)
    return values


def enforce(values, floors):
    if not isinstance(floors, dict) or set(floors) != {'LINE', 'BRANCH', 'METHOD'}:
        raise ValueError('Unknown or missing coverage floor')
    for metric, floor in floors.items():
        if type(floor) not in (int, float) or not math.isfinite(floor) or not 0 < floor <= 100:
            raise ValueError('Invalid positive floor')
        if values[metric] < floor:
            raise ValueError(f'{metric}: {values[metric]:.2f}% < {floor}%')


def self_test():
    def rejects(call):
        try:
            call()
        except (ValueError, ET.ParseError):
            return
        raise AssertionError('Invalid coverage passed')
    good = ET.fromstring('<report>' + ''.join(f'<counter type="{m}" covered="80" missed="20"/>' for m in ('LINE', 'BRANCH', 'METHOD')) + '</report>')
    values = measure(good)
    enforce(values, dict.fromkeys(values, 80))
    rejects(lambda: enforce(values, dict.fromkeys(values, 81)))
    for floor in [0, -1, 101, '80', True, float('nan'), float('inf')]:
        rejects(lambda: enforce(values, dict.fromkeys(values, floor)))
    for xml in ['<report/>', '<bad', '<report><counter type="LINE" covered="0" missed="0"/></report>']:
        rejects(lambda: measure(ET.fromstring(xml)))
    print('Coverage rejection proofs passed')


try:
    if '--self-test' in sys.argv:
        self_test()
    else:
        values = measure(ET.parse('build/reports/jacoco/unitCoverageReport/unitCoverageReport.xml').getroot())
        enforce(values, json.loads(Path('coverage-baseline.json').read_text())['floors'])
        print('Unit coverage:', json.dumps(values, sort_keys=True))
except (OSError, ValueError, ET.ParseError) as error:
    print('Coverage error:', error, file=sys.stderr)
    raise SystemExit(1)
