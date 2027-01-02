"""Generate release notes containing only entries not present at the latest RZMC tag."""
from pathlib import Path
import os
import re
import subprocess

TAG_PATTERN = re.compile(r"v26\.3-rzmc-v\d+\.\d{2}-[0-9a-f]{12}|v0\.86")
HEADING = re.compile(r"^(#{1,6})\s+(.+)$")
BULLET = re.compile(r"^[-*]\s+")
VERSION = re.compile(r"\*\*RZMC v(\d+)\.(\d+)\*\*")


def git(*args):
    return subprocess.check_output(["git", *args], encoding="utf-8").strip()


def previous_tag(head):
    tags = [t for t in git("tag", "--merged", head).splitlines()
            if TAG_PATTERN.fullmatch(t)]
    if not tags:
        return None
    first_parent = {sha: i for i, sha in
                    enumerate(git("rev-list", "--first-parent", head).splitlines())}
    candidates = [(tag, git("rev-parse", f"{tag}^{{commit}}")) for tag in tags]
    # A release on the first-parent history takes precedence over side-branch tags.
    def rank(pair):
        tag, sha = pair
        if sha in first_parent:
            return (0, first_parent[sha], tag)
        return (1, int(git("rev-list", "--count", f"{sha}..{head}")), tag)
    return min(candidates, key=rank)[0]


def entries(text):
    headings = []
    result = []
    active = None
    for line in text.splitlines():
        match = HEADING.match(line)
        if match:
            active = None
            level, title = len(match[1]), match[2]
            headings = [(n, s) for n, s in headings if n < level]
            if level > 1:
                headings.append((level, title))
        elif BULLET.match(line):
            active = [tuple(headings), line.rstrip()]
            result.append(active)
        elif line.strip():
            if active is None:
                raise ValueError(f"Unexpected non-entry changelog line: {line[:80]}")
            active[1] += "\n" + line.rstrip()
    return result


def key(entry):
    return " ".join(entry[1].split())


def delta(current, previous):
    seen = {key(entry) for entry in entries(previous)}
    new = []
    for entry in entries(current):
        if key(entry) not in seen:
            seen.add(key(entry))
            new.append(entry)
    return new


def render(new, base):
    if not new:
        return ""
    lines = ["# Изменения RZMC", ""]
    if base:
        lines += [f"Изменения после `{base}`.", ""]
    last = None
    for headings, item in new:
        if headings != last:
            if headings:
                lines += ["## " + " / ".join(title for _, title in headings), ""]
            last = headings
        lines += [item, ""]
    return "\n".join(lines).rstrip() + "\n"


def main():
    head = os.environ.get("GITHUB_SHA", "HEAD")
    current = git("show", f"{head}:changelog.md")
    versions = [(int(a), int(b)) for a, b in VERSION.findall(current)]
    if not versions:
        raise SystemExit("No RZMC version in changelog.md")
    major, minor = max(versions)
    base = previous_tag(head)
    previous = git("show", f"{base}:changelog.md") if base else ""
    new = delta(current, previous)
    Path("dist").mkdir(exist_ok=True)
    Path("dist/release-notes.md").write_text(render(new, base), encoding="utf-8")
    output = os.environ.get("GITHUB_OUTPUT")
    results = f"version={major}.{minor:02d}\nprevious_tag={base or ''}\npublish={'true' if new else 'false'}\n"
    if output:
        with open(output, "a", encoding="utf-8") as file:
            file.write(results)
    else:
        print(results, end="")
    print(f"New unique changelog entries: {len(new)}")


if __name__ == "__main__":
    main()
