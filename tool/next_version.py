#!/usr/bin/env python3
# Date versions: name YYYY.MM.DDN (N = release of that day, 0-9), code YYYYMMDDN.
# Usage: tool/next_version.py [--write] [YYYY-MM-DD]   (prints the next pubspec version)
import datetime
import re
import sys

PUBSPEC = 'pubspec.yaml'
VERSION_RE = re.compile(r'^version: (\S+)$', re.M)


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


def main(argv):
	write = '--write' in argv
	args = [a for a in argv if a != '--write']
	today = datetime.date.fromisoformat(args[0]) if args else datetime.date.today()
	text = open(PUBSPEC).read()
	m = VERSION_RE.search(text)
	if not m:
		sys.exit('no version: line in ' + PUBSPEC)
	new = next_version(m.group(1), today)
	if write:
		open(PUBSPEC, 'w').write(VERSION_RE.sub('version: ' + new, text, count=1))
	print(new)


if __name__ == '__main__':
	main(sys.argv[1:])
