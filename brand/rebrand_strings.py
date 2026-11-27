#!/usr/bin/env python3
"""M6 Keyline rebrand of the SimpleX fork's user-visible strings (all locales).
"SimpleX Chat"/"SimpleX" -> "Keyline" in app-branding labels. KEPT as SimpleX (factual attribution / third-party
statements that would become false if rebranded): the Trail of Bits audits, the Flux agreement, SimpleX Chat's own
servers/operators and network news, SimpleX's developers/team contact, the SimpleX names registry, the terminal app,
and SimpleX's own fundraising/supporter-badge texts. Legal/licence notices are not in these files and are untouched."""
import glob, os, re, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "src/simplex-chat/apps/multiplatform/common/src/commonMain/moko-resources")
STR = re.compile(r'(<string name="([^"]+)"[^>]*>)(.*?)(</string>)', re.S)
base = open(os.path.join(RES, "base/strings.xml"), encoding="utf-8").read()
KEEP_VALUE = re.compile(r"Trail of Bits|Flux|Ltd|SimpleX [Nn]etwork|servers?\b|[Ii]nvest|crowdfund|developers|[Tt]eam\b|terminal|badge|[Ss]upport|governance|[Ww]hy SimpleX")
KEEP_NAME = re.compile(r"simplex_name|simplex_names|simplex_domain|_simplex_name|invest|badge|v4_2_security|v6_1_better_security|v6_5_non_profit")
keep = {n for _, n, v, _ in STR.findall(base) if "SimpleX" in v and (KEEP_VALUE.search(v) or KEEP_NAME.search(n))}
def rebrand(v): return v.replace("SimpleX Chat", "Keyline").replace("SimpleX", "Keyline")
changed = 0; files = 0
for f in sorted(glob.glob(os.path.join(RES, "*/strings.xml"))):
    s = open(f, encoding="utf-8").read(); n0 = [0]
    def sub(m):
        if m.group(2) in keep or "SimpleX" not in m.group(3): return m.group(0)
        n0[0] += 1; return m.group(1) + rebrand(m.group(3)) + m.group(4)
    t = STR.sub(sub, s)
    if t != s: open(f, "w", encoding="utf-8").write(t); files += 1; changed += n0[0]
print(f"rebranded {changed} strings in {files} files; kept {len(keep)} attribution strings as SimpleX:")
print(" ".join(sorted(keep)))
