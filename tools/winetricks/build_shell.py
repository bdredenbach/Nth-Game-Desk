"""Build the ARM64 Winetricks shell. Run on ARM64 Alpine with build-base and linux-headers."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

VERSION = '1.38.0'
SHA256 = '34f9ea6ff8636f2c9241153b9114eefa9e65674a45318ae1ef95bb5f31c53bb2'
SOURCE = f'https://busybox.net/downloads/busybox-{VERSION}.tar.bz2'
APPLETS = set('''
ASH AWK BASENAME CAT CHMOD CMP CP CUT DATE DD DIRNAME ECHO ENV EXPR FALSE FIND
GREP HEAD ID LN LS MKDIR MKTEMP MV OD PRINTF PWD READLINK REALPATH RM RMDIR SED
SEQ SHA256SUM SLEEP SORT STAT TAIL TEE TEST TOUCH TR TRUE UNAME UNIQ WC WHICH XARGS
'''.split())
OPTIONS = set('''
BUSYBOX STATIC LONG_OPTS SHOW_USAGE SH_IS_ASH ASH_OPTIMIZE_FOR_SIZE ASH_INTERNAL_GLOB
ASH_BASH_COMPAT ASH_JOB_CONTROL ASH_ALIAS ASH_ECHO ASH_PRINTF ASH_TEST
ASH_GETOPTS ASH_CMDCMD ASH_EXPAND_PRMT FEATURE_SH_MATH FEATURE_SH_MATH_64
FEATURE_AWK_LIBM FEATURE_AWK_GNU_EXTENSIONS FEATURE_MD5_SHA1_SUM_CHECK
FEATURE_READLINK_FOLLOW FEATURE_SORT_BIG FEATURE_STAT_FORMAT FEATURE_LS_TIMESTAMPS
FEATURE_FANCY_HEAD FEATURE_FANCY_TAIL FEATURE_FANCY_SLEEP FEATURE_FANCY_ECHO
FEATURE_TR_CLASSES FEATURE_TR_EQUIV FEATURE_TOUCH_SUSV3 FEATURE_DATE_ISOFMT
FEATURE_FIND_TYPE FEATURE_FIND_MAXDEPTH FEATURE_FIND_NEWER FEATURE_FIND_NOT
FEATURE_FIND_EXEC FEATURE_FIND_PAREN FEATURE_FIND_DEPTH FEATURE_FIND_PATH
FEATURE_FIND_PRINT0 FEATURE_FIND_MTIME FEATURE_FIND_SIZE FEATURE_FIND_REGEX
FEATURE_TEST_64 TEST1 TEST2 EGREP FGREP DESKTOP
'''.split())

def main():
    if os.uname().machine != 'aarch64':
        raise SystemExit('Build on a native ARM64 Linux host with static musl.')
    out = Path(sys.argv[1]).resolve()
    archive = Path(sys.argv[2]).resolve() if len(sys.argv) > 2 else out.parent/f'busybox-{VERSION}.tar.bz2'
    if not archive.exists():
        with urllib.request.urlopen(SOURCE, timeout=90) as response:
            archive.write_bytes(response.read())
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SHA256:
        raise ValueError('Unexpected BusyBox source checksum')
    with tempfile.TemporaryDirectory() as tmp:
        with tarfile.open(archive) as tar:
            tar.extractall(tmp, filter='data')
        src = Path(tmp)/f'busybox-{VERSION}'
        def make(*args):
            subprocess.run(['make',*args],cwd=src,check=True,stdin=subprocess.DEVNULL)
        make('allnoconfig')
        config = src/'.config'
        flags = APPLETS | OPTIONS
        lines = []
        for line in config.read_text().splitlines():
            entry = re.match(r'(?:# )?CONFIG_([A-Z0-9_]+)(?:=| is not set)',line)
            if entry and entry[1] in flags:
                line = 'CONFIG_'+entry[1]+'=y'
            elif line in ('CONFIG_SH_IS_NONE=y', 'CONFIG_SH_IS_HUSH=y'):
                line = '# '+line.split('=')[0]+' is not set'
            lines.append(line)
        config.write_text('\n'.join(lines)+'\n')
        make('oldconfig')
        if '# CONFIG_FEATURE_SUID is not set' not in config.read_text():
            raise ValueError('Winetricks requires an ordinary unprivileged shell')
        make('-j4','busybox')
        out.write_bytes((src/'busybox').read_bytes())
        out.chmod(0o755)

if __name__ == '__main__':
    main()
