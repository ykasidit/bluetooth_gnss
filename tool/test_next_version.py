import datetime
import unittest

from next_version import VERSION_FILE, next_version, parse_code, read_version

D = datetime.date


class NextVersion(unittest.TestCase):
	def test_from_old_scheme(self):
		self.assertEqual(next_version('3.0.8+308', D(2026, 12, 2)), '2026.12.020+202612020')

	def test_same_day_counts_up(self):
		self.assertEqual(next_version('2026.12.020+202612020', D(2026, 12, 2)), '2026.12.021+202612021')

	def test_new_day_resets(self):
		self.assertEqual(next_version('2026.12.023+202612023', D(2027, 1, 5)), '2027.01.050+202701050')

	def test_two_digit_day_and_month(self):
		self.assertEqual(next_version('2027.01.050+202701050', D(2027, 11, 30)), '2027.11.300+202711300')

	def test_tenth_release_refused(self):
		with self.assertRaises(ValueError):
			next_version('2026.12.029+202612029', D(2026, 12, 2))

	def test_clock_going_back_refused(self):
		with self.assertRaises(ValueError):
			next_version('2026.12.050+202612050', D(2026, 12, 2))

	def test_garbage_refused(self):
		for bad in ('', '3.0.8', 'v3+x', '2026.12.020+'):
			with self.assertRaises(ValueError):
				parse_code(bad)

	def test_version_file(self):
		self.assertEqual(read_version('2026.12.200+202612200\n'), '2026.12.200+202612200')
		for bad in ('', '\n', 'version: 2026.12.200+202612200', '2026.12.200+202612200\n2026.12.201+202612201', '2026.12.200'):
			with self.assertRaises(ValueError):
				read_version(bad)

	def test_the_repo_version_file_is_valid(self):
		with open(VERSION_FILE) as f:
			v = read_version(f.read())
		self.assertRegex(v, r'^[0-9]{4}\.[0-9]{2}\.[0-9]{3}\+[0-9]{9}$')

	def test_code_fits_play_limit(self):
		self.assertLess(parse_code(next_version('3.0.8+308', D(2099, 12, 31))), 2100000000)


if __name__ == '__main__':
	unittest.main()
