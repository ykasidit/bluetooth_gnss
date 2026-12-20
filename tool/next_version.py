#!/usr/bin/env python3
# Date versions: name YYYY.MM.DDN (N = release of that day, 0-9), code YYYYMMDDN.
# Usage: tool/next_version.py [--write] [YYYY-MM-DD]   (prints the next version; --write puts it in VERSION,
# which android/app/build.gradle reads: versionName = the name, versionCode = the code)
import datetime
import re
import sys

import os

VERSION_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'VERSION')


def parse_code(version):
	"""'2026.12.020+202612020' -> 202612020; old '3.0.8+308' -> 308."""
	m = re.fullmatch(r'[0-9.]+\+([0-9]+)', version)
	if not m:
		raise ValueError('not a name+code version: %r' % version)
	return int(m.group(1))


def next_version(current, today):
	"""Pure rule: today's first release is N=0, a same-day release takes N+1."""
	prev = parse_code(current)
	base = today.year * 100000 + today.month * 1000 + today.day * 10
	if base // 10 == prev // 10:
		if prev % 10 == 9:
			raise ValueError('already 10 releases on %s' % today.isoformat())
		code = prev + 1
	else:
		code = base
	if code <= prev:
		raise ValueError('version code would not grow: %d -> %d' % (prev, code))
	n = code % 10
	name = '%04d.%02d.%02d%d' % (today.year, today.month, today.day, n)
	return '%s+%d' % (name, code)


def read_version(text):
	"""The VERSION file's text -> its one name+code line; anything else is refused."""
	lines = [l for l in text.splitlines() if l.strip()]
	if len(lines) != 1:
		raise ValueError('VERSION must hold one line, name+code')
	v = lines[0].strip()
	parse_code(v)
	return v


def main(argv):
	write = '--write' in argv
	args = [a for a in argv if a != '--write']
	today = datetime.date.fromisoformat(args[0]) if args else datetime.date.today()
	with open(VERSION_FILE) as f:
		current = read_version(f.read())
	new = next_version(current, today)
	if write:
		with open(VERSION_FILE, 'w') as f:
			f.write(new + '\n')
	print(new)


if __name__ == '__main__':
	main(sys.argv[1:])
