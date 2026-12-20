import subprocess
from datetime import date
import os
import sys
import re

print("### push release to github")
target_fp = "app-release.apk"
assert os.path.isfile(target_fp)
version = None
with open("VERSION", "r") as f:  # name+code, written by tool/next_version.py --write
    version = re.findall(r"^([\d.]+)\+\d+$", f.read().strip())[0]
    print("version:", version)
    assert version
# until the owner has tested a build on a phone it is a pre-release with notes (CLAUDE.md section 1 "Releases")
notes_fp = os.environ.get("RELEASE_NOTES", "release_notes.md")
if not os.path.isfile(notes_fp):
    sys.exit("no release notes: write {} (what was fixed, what is untested, what is experimental) or set RELEASE_NOTES".format(notes_fp))
cmd = "gh release create v{} {} --prerelease --notes-file {}".format(version, target_fp, notes_fp)
print("push to github cmd:")
print(cmd)
ret = os.system(cmd)
assert ret == 0
print("pushed to {} url:".format(target_fp))
print("https://github.com/ykasidit/bluetooth_gnss/releases")
