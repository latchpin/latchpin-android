import unittest

from fdroid_recipe import render

BUILD = 'applicationId = "dev.latchpin.android"\nversionCode = 17\nversionName = "1.0.0-rc2"'
REV = 'a' * 64


class RecipeTest(unittest.TestCase):
    def test_pins_commit_and_signer(self):
        from verify_fdroid import PIN
        recipe = render(BUILD, REV)
        for field in ('commit: ' + REV, 'versionCode: 17', 'CurrentVersionCode: 17',
                      'CurrentVersion: 1.0.0-rc2', 'versionName: 1.0.0-rc2',
                      'AllowedAPKSigningKeys: ' + PIN, 'AutoUpdateMode: None',
                      'UpdateCheckMode: None', '/v%v/Latchpin-%v.apk'):
            self.assertIn(field + '\n', recipe)

    def test_rejects_unpinned_or_wrong_input(self):
        for revision in ('main', 'a'*40, '0'*63, 'z'*64):
            with self.assertRaises(ValueError):
                render(BUILD, revision)
        for old, new in [('dev.latchpin', 'wrong'), ('17', '0'), ('1.0.0-rc2', '../test'),
                         ('versionName', 'missing')]:
            with self.assertRaises(ValueError):
                render(BUILD.replace(old, new), REV)
        with self.assertRaises(ValueError):
            render(BUILD + '\n' + BUILD, REV)


if __name__ == '__main__':
    unittest.main()
