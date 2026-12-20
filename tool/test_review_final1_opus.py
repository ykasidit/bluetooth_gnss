# Final review round 1 (Opus): the release scripts against CLAUDE.md "Releases".
# Run: python3 -m unittest test_review_final1_opus (in tool/)
import os
import re
import unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')


class FR1O2PushRelease(unittest.TestCase):
	def test_fr1_o2_github_release_is_a_prerelease_with_notes(self):
		"""FR1-O2: CLAUDE.md section 1 'Releases': until the owner has tested a build on a phone it goes to GitHub as
		a pre-release only, with notes (what was fixed, untested, experimental). push_release.py (run by
		build_and_push_release.sh after build.sh) runs `gh release create v<version> app-release.apk` with no
		--prerelease and no notes: the phase 8 build, never run on a phone, would be published as the latest full
		release (gh writes empty notes, or opens an editor)."""
		with open(os.path.join(ROOT, 'push_release.py')) as f:
			src = f.read()
		cmd = re.search(r'gh release create[^\n]*', src)
		self.assertIsNotNone(cmd, 'premise: push_release.py creates the release with gh')
		self.assertIn('--prerelease', src, 'FR1-O2: the GitHub release is not marked as a pre-release')
		self.assertTrue('--notes-file' in src or '--notes ' in src or '-F ' in src,
			'FR1-O2: the GitHub release carries no notes (fixed / untested / experimental)')


if __name__ == '__main__':
	unittest.main()
