#!/usr/bin/env python3
"""Prints the package names of one OSGi header (Export-Package, Import-Package) of a jar, sorted.

Attributes and directives (version, uses:="a,b") are dropped; commas inside quotes are not
separators.
"""
import sys
import zipfile

jar, header = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(jar) as z:
    text = z.read("META-INF/MANIFEST.MF").decode("utf-8")
logical = []
for line in text.replace("\r\n", "\n").split("\n"):
    if line.startswith(" ") and logical:
        logical[-1] += line[1:]
    elif line:
        logical.append(line)
value = next((l.split(":", 1)[1].strip() for l in logical if l.split(":", 1)[0] == header), "")
clauses, current, quoted = [], "", False
for ch in value:
    if ch == '"':
        quoted = not quoted
    if ch == "," and not quoted:
        clauses.append(current)
        current = ""
    else:
        current += ch
if current:
    clauses.append(current)
for name in sorted({c.split(";")[0].strip() for c in clauses if c.strip()}):
    print(name)
