#!/usr/bin/env python3
"""P5-29 gate: fail if a built APK/AAB contains something that looks like a secret.
Usage: apk_secret_scan.py <file.apk|file.aab> [...]. Scans every entry (dex strings included).
Patterns are conservative (provider token prefixes, private keys, client_secret assignments); it cannot
prove absence, it catches the common mistakes. Matches are reported by file and pattern, never printed."""
import re, sys, zipfile

PATTERNS = {
    "private key": rb"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----",
    "github token": rb"gh[pousr]_[A-Za-z0-9]{30,}",
    "gitlab token": rb"glpat-[A-Za-z0-9_\-]{20,}",
    "slack token": rb"xox[abprs]-[A-Za-z0-9\-]{10,}",
    "linear key": rb"lin_api_[A-Za-z0-9]{20,}",
    "figma token": rb"figd_[A-Za-z0-9_\-]{20,}",
    "openai-style key": rb"sk-[A-Za-z0-9]{32,}",
    "client_secret literal": rb"client_secret[\"']?\s*[:=]\s*[\"'][A-Za-z0-9_\-]{16,}[\"']",
}
bad = 0
for path in sys.argv[1:]:
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if info.is_dir() or info.file_size > 64 * 1024 * 1024:
                continue
            blob = z.read(info)
            for name, pat in PATTERNS.items():
                if re.search(pat, blob):
                    print(f"FOUND {name} in {path}!{info.filename}")
                    bad += 1
print("secret scan:", "FAILED" if bad else "clean", f"({bad} match(es))")
sys.exit(1 if bad else 0)
