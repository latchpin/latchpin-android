"""Print an fdroiddata draft for the committed version, never the working tree."""
import re
import subprocess

from verify_fdroid import PIN


def render(build, revision):
    def field(name, pattern):
        values = re.findall(rf'(?m)^\s*{name}\s*=\s*(.+?)\s*$', build)
        if len(values) != 1 or not re.fullmatch(pattern, values[0]):
            raise ValueError(f'Expected one literal {name}')
        return values[0].strip('"')

    if not re.fullmatch('[0-9a-f]{64}', revision):
        raise ValueError('Expected a full SHA-256 Git revision')
    field('applicationId', r'"dev\.latchpin\.android"')
    version = field('versionName', r'"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.-]+)?"')
    code = field('versionCode', '[1-9][0-9]*')
    return f"""Categories:
  - Security
License: GPL-3.0-only
SourceCode: https://github.com/latchpin/latchpin-android
IssueTracker: https://github.com/latchpin/latchpin-android/issues
Changelog: https://github.com/latchpin/latchpin-android/blob/HEAD/CHANGELOG.md

AutoName: Latchpin

RepoType: git
Repo: https://github.com/latchpin/latchpin-android.git
Binaries: https://github.com/latchpin/latchpin-android/releases/download/v%v/Latchpin-%v.apk

Builds:
  - versionName: {version}
    versionCode: {code}
    commit: {revision}
    subdir: app
    gradle:
      - yes

AllowedAPKSigningKeys: {PIN}

AutoUpdateMode: None
UpdateCheckMode: None
CurrentVersion: {version}
CurrentVersionCode: {code}
"""


if __name__ == '__main__':
    rev = subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip()
    source = subprocess.check_output(['git', 'show', rev + ':app/build.gradle.kts'], text=True)
    print(render(source, rev), end='')
