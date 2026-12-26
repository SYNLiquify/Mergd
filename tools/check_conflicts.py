#!/usr/bin/env python3
"""Static merge-conflict and codebase integrity checker for the merged Mergd repo.

Usage:
    python tools/check_conflicts.py [repo_root]

Checks:
  1. Leftover Git merge conflict markers (<<<<<<<, =======, >>>>>>>) across text files.
  2. Duplicate Java class simple names / FQNs across non-test Android source sets.
  3. Duplicate resource keys in launcher/app/src/main/res/values/*.xml.
  4. Duplicate resource base filenames (same folder, differing extension) in res/.
  5. Conflicting applicationId / applicationIdSuffix / manifest package= declarations.
  6. Orphaned res/ entries (drawable/layout/anim/menu/raw/xml/color/font/mipmap* + unreferenced strings.xml keys across all values* dirs + unexpected assets/ outside the 5 fonts, 2 OFL texts, and lang/*.json).
  7. Dead Java classes across all non-test Android source sets (zero references from other Java files or manifests/XML).
  8. Leftover build directories outside launcher/app/build.

Exit codes:
  0  Clean (no findings)
  1  One or more conflicts or integrity findings detected
"""
import os
import re
import sys
from collections import defaultdict
from pathlib import Path

SKIP_DIRS = {".git", "build", ".gradle", "venv", "__pycache__", ".idea"}
TEXT_EXTS = {
    ".java", ".kt", ".xml", ".gradle", ".properties", ".json",
    ".txt", ".md", ".pro", ".sh", ".ps1", ".py", ".yml", ".yaml",
}
CONFLICT_RE = re.compile(r"^(<{7}\s|>{7}\s|={7}$)")
RES_KEY_RE = re.compile(
    r'<(string|bool|integer|color|dimen|style|string-array|integer-array)\s+name="([^"]+)"'
)


def scan_conflict_markers(root: Path) -> list[str]:
    findings = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for fn in filenames:
            p = Path(dirpath) / fn
            if p.suffix.lower() not in TEXT_EXTS:
                continue
            try:
                if p.stat().st_size > 2 * 1024 * 1024:
                    continue
                with p.open("r", encoding="utf-8", errors="ignore") as f:
                    for lineno, line in enumerate(f, 1):
                        if CONFLICT_RE.match(line.rstrip("\r\n")):
                            rel = p.relative_to(root)
                            findings.append(f"[CONFLICT] {rel}:{lineno}: {line.strip()}")
            except OSError:
                continue
    return findings


def scan_duplicate_classes(root: Path) -> list[str]:
    findings = []
    src_root = root / "launcher" / "app" / "src"
    if not src_root.is_dir():
        return findings
    by_name: dict[str, list[Path]] = defaultdict(list)
    for p in src_root.rglob("*.java"):
        if "test" in p.parts:
            continue
        by_name[p.name].append(p)
    for name, paths in sorted(by_name.items()):
        if len(paths) > 1:
            rels = ", ".join(str(x.relative_to(root)) for x in paths)
            findings.append(f"[DUP-CLASS] {name}: {rels}")
    return findings


def scan_duplicate_values_keys(root: Path) -> list[str]:
    findings = []
    values_dir = root / "launcher" / "app" / "src" / "main" / "res" / "values"
    if not values_dir.is_dir():
        return findings
    seen: dict[tuple[str, str], list[str]] = defaultdict(list)
    for xml in sorted(values_dir.glob("*.xml")):
        try:
            for lineno, line in enumerate(xml.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
                m = RES_KEY_RE.search(line)
                if m:
                    seen[(m.group(1), m.group(2))].append(f"{xml.relative_to(root)}:{lineno}")
        except OSError:
            continue
    for (rtype, name), locs in sorted(seen.items()):
        if len(locs) > 1:
            findings.append(f"[DUP-RES-KEY] {rtype}/{name}: {', '.join(locs)}")
    return findings


def scan_duplicate_res_files(root: Path) -> list[str]:
    findings = []
    res_dir = root / "launcher" / "app" / "src" / "main" / "res"
    if not res_dir.is_dir():
        return findings
    for sub in sorted(res_dir.iterdir()):
        if not sub.is_dir():
            continue
        by_stem: dict[str, list[str]] = defaultdict(list)
        for f in sub.iterdir():
            if f.is_file():
                by_stem[f.stem].append(f.name)
        for stem, names in sorted(by_stem.items()):
            if len(names) > 1:
                findings.append(f"[DUP-RES-FILE] {sub.name}/{stem}: {', '.join(sorted(names))}")
    return findings


def scan_package_identity(root: Path) -> list[str]:
    findings = []
    gradle = root / "launcher" / "app" / "build.gradle"
    if gradle.is_file():
        text = gradle.read_text(encoding="utf-8", errors="ignore")
        for lineno, line in enumerate(text.splitlines(), 1):
            if "applicationIdSuffix" in line and not line.strip().startswith("//"):
                findings.append(f"[APP-ID-SUFFIX] {gradle.relative_to(root)}:{lineno}: {line.strip()}")
    for manifest in (
        root / "launcher" / "app" / "src" / "main" / "AndroidManifest.xml",
        root / "launcher" / "app" / "src" / "m3" / "AndroidManifest.xml",
    ):
        if manifest.is_file():
            for lineno, line in enumerate(manifest.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
                if re.search(r'\bpackage\s*=\s*"', line):
                    findings.append(f"[MANIFEST-PKG] {manifest.relative_to(root)}:{lineno}: {line.strip()}")
    return findings


def scan_orphaned_resources(root: Path) -> list[str]:
    findings = []
    src_root = root / "launcher" / "app" / "src"
    res_dir = src_root / "main" / "res"
    if not res_dir.is_dir():
        return findings
    # Gather all non-test Java + XML text once for reference lookup.
    corpus_parts = []
    for p in src_root.rglob("*"):
        if not p.is_file() or "test" in p.parts:
            continue
        if p.suffix.lower() in {".java", ".kt", ".xml"}:
            try:
                corpus_parts.append(p.read_text(encoding="utf-8", errors="ignore"))
            except OSError:
                continue
    corpus = "\n".join(corpus_parts)
    # Also check mipmap* folders
    for d in sorted(res_dir.iterdir()):
        if not d.is_dir():
            continue
        is_mipmap = d.name.startswith("mipmap")
        if not is_mipmap and d.name not in ("drawable", "layout", "anim", "menu", "raw", "xml", "color", "font"):
            continue
        folder = d.name
        for f in sorted(d.iterdir()):
            if not f.is_file():
                continue
            if folder == "raw" and f.name == "keep.xml":
                continue
            stem = f.stem
            # res/raw/keep.xml explicitly keeps banner_* for runtime lookup
            if folder == "drawable" and stem.startswith("banner_"):
                continue
            if not re.search(rf"\b{re.escape(stem)}\b", corpus):
                findings.append(f"[ORPHAN-RES] {f.relative_to(root)}: no Java/XML reference")
    # Unreferenced <string> entries across ALL res/values*/strings.xml
    non_values_parts = []
    for p in src_root.rglob("*"):
        if not p.is_file() or "test" in p.parts:
            continue
        if p.suffix.lower() in {".java", ".kt", ".xml"} and not any(part.startswith("values") for part in p.parts):
            try:
                non_values_parts.append(p.read_text(encoding="utf-8", errors="ignore"))
            except OSError:
                continue
    non_values = "\n".join(non_values_parts)
    for vdir in sorted(res_dir.iterdir()):
        if not vdir.is_dir() or not vdir.name.startswith("values"):
            continue
        strings_xml = vdir / "strings.xml"
        if not strings_xml.is_file():
            continue
        for lineno, line in enumerate(strings_xml.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
            m = re.search(r'<string\s+name="([^"]+)"', line)
            if m and not re.search(rf"\b{re.escape(m.group(1))}\b", non_values):
                findings.append(f"[ORPHAN-STRING] {strings_xml.relative_to(root)}:{lineno}: {m.group(1)}")
    # Unexpected assets outside the 5 expected fonts, 2 OFL texts, and lang/*.json
    allowed_fonts = {
        "Anton-m3.ttf", "BagelFatOne-m3.ttf", "BebasNeue-m3.ttf",
        "GoogleSansFlex-m3.ttf", "RobotoFlex-m3.ttf",
        "OtherFonts-OFL.txt", "RobotoFlex-OFL.txt",
    }
    assets_dir = src_root / "main" / "assets"
    if assets_dir.is_dir():
        for f in sorted(assets_dir.rglob("*")):
            if not f.is_file():
                continue
            rel_parts = f.relative_to(assets_dir).parts
            if len(rel_parts) == 2 and rel_parts[0] == "fonts" and rel_parts[1] in allowed_fonts:
                continue
            if len(rel_parts) == 2 and rel_parts[0] == "lang" and rel_parts[1].endswith(".json"):
                continue
            findings.append(f"[ORPHAN-ASSET] {f.relative_to(root)}: unexpected asset")
    return findings


def scan_dead_java_classes(root: Path) -> list[str]:
    findings = []
    src_root = root / "launcher" / "app" / "src"
    if not src_root.is_dir():
        return findings
    # Collect all non-test Java and XML files with their contents across all source sets.
    files: list[tuple[Path, str]] = []
    java_files: list[Path] = []
    for p in src_root.rglob("*"):
        if not p.is_file() or "test" in p.parts:
            continue
        if p.suffix.lower() in {".java", ".kt", ".xml"}:
            try:
                files.append((p, p.read_text(encoding="utf-8", errors="ignore")))
                if p.suffix.lower() == ".java":
                    java_files.append(p)
            except OSError:
                continue
    for jp in sorted(java_files):
        cls = jp.stem
        pat = re.compile(rf"\b{re.escape(cls)}\b")
        used = any(pat.search(text) for other, text in files if other != jp)
        if not used:
            findings.append(f"[DEAD-CLASS] {jp.relative_to(root)}: unreferenced by any other Java/XML file")
    return findings


def scan_leftover_build_dirs(root: Path) -> list[str]:
    findings = []
    allowed = {root / "launcher" / "build", root / "launcher" / "app" / "build"}
    for dirpath, dirnames, _ in os.walk(root):
        if ".git" in dirnames:
            dirnames.remove(".git")
        if "build" in dirnames:
            b = Path(dirpath) / "build"
            if b not in allowed:
                findings.append(f"[LEFTOVER-BUILD] {b.relative_to(root)}")
            dirnames.remove("build")
    return findings


def main() -> int:
    root = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent
    findings = []
    findings.extend(scan_conflict_markers(root))
    findings.extend(scan_duplicate_classes(root))
    findings.extend(scan_duplicate_values_keys(root))
    findings.extend(scan_duplicate_res_files(root))
    findings.extend(scan_package_identity(root))
    findings.extend(scan_orphaned_resources(root))
    findings.extend(scan_dead_java_classes(root))
    findings.extend(scan_leftover_build_dirs(root))
    if findings:
        for item in findings:
            print(item)
        print(f"FAILED: {len(findings)} finding(s) in {root}")
        return 1
    print(f"OK: 0 conflicts or integrity issues found in {root}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
