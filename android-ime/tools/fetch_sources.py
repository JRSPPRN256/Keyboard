"""Downloads the dictionary sources to dict-src/. Both are pinned to a commit and checked by hash.

    python tools/fetch_sources.py
"""

import base64
import hashlib
import json
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "dict-src"
HASHES = ROOT / "tools" / "sources.sha256.json"

MOZC = "https://raw.githubusercontent.com/google/mozc/3ad5dc3e78f4104d9ce24ab573eb0767ce87052d/src/data/"
LATIN = (
    "https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/"
    "127336e9f29d69607eab55982324b210279ae8c5/dictionaries/en_wordlist.combined.gz?format=TEXT"
)

FILES = {f"dictionary0{n}.txt": f"{MOZC}dictionary_oss/dictionary0{n}.txt" for n in range(10)}
FILES |= {
    "connection_single_column.txt": f"{MOZC}dictionary_oss/connection_single_column.txt",
    "id.def": f"{MOZC}dictionary_oss/id.def",
    "single_kanji.tsv": f"{MOZC}single_kanji/single_kanji.tsv",
    "en_wordlist.combined.gz": LATIN,
}


def fetch(name: str) -> tuple[str, str]:
    path = OUT / name
    if not path.exists():
        with urllib.request.urlopen(FILES[name], timeout=120) as r:
            data = r.read()
        if FILES[name].endswith("format=TEXT"):
            data = base64.b64decode(data)
        path.write_bytes(data)
    return name, hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> None:
    OUT.mkdir(exist_ok=True)
    with ThreadPoolExecutor(6) as pool:
        found = dict(pool.map(fetch, FILES))
    if "--write-hashes" in sys.argv:
        HASHES.write_text(json.dumps(found, indent=2, sort_keys=True) + "\n", encoding="utf-8", newline="\n")
        return
    expected = json.loads(HASHES.read_text(encoding="utf-8"))
    bad = [n for n in FILES if found[n] != expected.get(n)]
    if bad:
        sys.exit(f"hash mismatch, delete and retry: {', '.join(bad)}")
    print(f"{len(found)} files ready in {OUT}")


if __name__ == "__main__":
    main()
