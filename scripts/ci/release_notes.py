#!/usr/bin/env python3
"""Write the Firebase App Distribution release notes for one nightly build (MSGR-26.2-ANDROID).

The notes keep the three header lines the release workflow always wrote, then list one
"- <subject>" bullet per first-parent commit since the previously distributed build. Under the
repo's squash/merge-commit flow a first-parent subject is the merged PR's title.

Every way the list can fail to appear is stated in the notes AND as a GitHub Actions
``::warning::`` line, and each is its own sentence so a reader can tell them apart:

* no previous build marker (none given, unknown commit, or not an ancestor of this build),
* an empty range (nothing landed since the previous build),
* the store limit (bullets truncated to fit ``--max-bytes``),
* a git failure while listing the range.

The notes file is never empty, and the final notes are printed to stdout so the pipeline log
shows exactly what was handed to Firebase. Python 3 stdlib only.
"""
import argparse
from pathlib import Path
import subprocess
import sys

# Firebase App Distribution caps release notes well above this (reported as 16,000 characters);
# 4,000 bytes stays under every reported ceiling and keeps the tester-facing text readable.
DEFAULT_MAX_BYTES = 4000
MIN_MAX_BYTES = 400

NO_MARKER = ("Change list unavailable: no previously distributed build was found to compare against"
             " ({reason}).")
EMPTY_RANGE = "No changes since the previously distributed build ({sha})."
GIT_FAILED = "Change list unavailable: git could not list the changes since {sha} ({reason})."
INTRO = "Changes since the previously distributed build ({sha}):"
TRUNCATED = ("…and {count} more change{plural} (truncated to fit the {limit}-byte"
             " release-notes limit).")


def git(repo, *args):
    """Run git in ``repo``; return (ok, stdout, stderr)."""
    try:
        result = subprocess.run(['git', '-C', str(repo), *args], capture_output=True, text=True,
                                check=False)
    except OSError as error:
        return False, '', str(error)
    return result.returncode == 0, result.stdout, result.stderr.strip()


def short(sha):
    return sha[:12]


def fit(head, intro, bullets, max_bytes):
    """Keep as many bullets as fit with the truncation sentence; return (lines, dropped)."""
    def size(lines):
        return len('\n'.join(lines).encode('utf-8')) + 1

    full = head + [intro] + bullets
    if size(full) <= max_bytes:
        return full, 0
    kept = list(bullets)
    while True:
        dropped = len(bullets) - len(kept)
        trailer = TRUNCATED.format(count=dropped, plural='' if dropped == 1 else 's', limit=max_bytes)
        lines = head + [intro] + kept + [trailer]
        if size(lines) <= max_bytes or not kept:
            return lines, dropped
        kept.pop()


def clip(text, max_bytes):
    data = text.encode('utf-8')
    if len(data) <= max_bytes:
        return text
    return data[:max_bytes].decode('utf-8', errors='ignore')


def build_notes(repo, previous, head_sha, build_number, max_bytes):
    """Return (notes text, warnings)."""
    head = ['msgr Android nightly', f'Build: {build_number}', f'Commit: {head_sha}']
    warnings = []
    previous = (previous or '').strip()

    def stated(sentence):
        warnings.append(sentence)
        return head + [sentence]

    if not previous or previous == 'null':
        lines = stated(NO_MARKER.format(reason='no previous build marker was given'))
    elif not git(repo, 'cat-file', '-e', f'{previous}^{{commit}}')[0]:
        lines = stated(NO_MARKER.format(
            reason=f'previous build commit {short(previous)} is not in this checkout'))
    elif not git(repo, 'merge-base', '--is-ancestor', previous, head_sha)[0]:
        lines = stated(NO_MARKER.format(
            reason=f'previous build commit {short(previous)} is not an ancestor of this build'))
    else:
        ok, out, err = git(repo, 'log', '--first-parent', '--format=%s', f'{previous}..{head_sha}')
        if not ok:
            lines = stated(GIT_FAILED.format(sha=short(previous), reason=err or 'unknown error'))
        else:
            subjects = [s.strip() or '(no subject)' for s in out.splitlines()]
            if not subjects:
                lines = stated(EMPTY_RANGE.format(sha=short(previous)))
            else:
                bullets = [f'- {subject}' for subject in subjects]
                lines, dropped = fit(head, INTRO.format(sha=short(previous)), bullets, max_bytes)
                if dropped:
                    warnings.append(lines[-1])
    return clip('\n'.join(lines) + '\n', max_bytes), warnings


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--repo', default='.', help='git checkout (needs full history)')
    parser.add_argument('--previous-sha', default='',
                        help='commit of the previously distributed build; empty when unknown')
    parser.add_argument('--head-sha', required=True, help='commit being distributed')
    parser.add_argument('--build-number', required=True)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--max-bytes', type=int, default=DEFAULT_MAX_BYTES)
    args = parser.parse_args(argv)
    if args.max_bytes < MIN_MAX_BYTES:
        parser.error(f'--max-bytes must be at least {MIN_MAX_BYTES}')
    notes, warnings = build_notes(args.repo, args.previous_sha, args.head_sha, args.build_number,
                                  args.max_bytes)
    args.output.write_text(notes, encoding='utf-8')
    for warning in warnings:
        print(f'::warning::release notes: {warning}')
    print('Release notes set for this build:')
    sys.stdout.write(notes)
    return 0


if __name__ == '__main__':
    sys.exit(main())
