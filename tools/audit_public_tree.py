"""Reject private paths, oversized Git blobs, credentials and personal data without printing values."""
from pathlib import Path, PurePosixPath
import argparse
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
PRIVATE_PARTS = {'.gradle', 'build', 'local-backups', 'migration', 'verification', 'handoff'}
PRIVATE_SUFFIXES = {'.dpapi', '.key', '.pem', '.jks', '.keystore', '.p12', '.pfx', '.apk', '.zip'}
BINARY_SUFFIXES = {'.png', '.jpg', '.jpeg', '.webp', '.ttf', '.woff2', '.wav', '.m4a', '.mp4', '.jar'}
SECRETS = [re.compile(rb'gh[pousr]_[A-Za-z0-9_]{20,}'), re.compile(rb'github_pat_[A-Za-z0-9_]{30,}'),
           re.compile(rb'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----')]
# Personal data: LAN addresses (the documented example 192.168.1.50 is allowed), Windows user
# profile paths and e-mail addresses other than no-reply/example ones.
PERSONAL = [re.compile(rb'\b(?:192\.168\.(?!1\.50\b)\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b'),
            re.compile(rb'(?i)(?:\b[a-z]:|/[a-z])[\\/]+users[\\/]+(?!public\b|default\b|<|%|\$)[a-z0-9._-]+'),
            re.compile(rb'(?i)(?<![\w./%+-])(?!noreply@)[a-z0-9._%+-]+@(?!(?:users\.)?noreply\.|example\.)[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}\b')]
ALLOWED_EMAIL_SUFFIX = ('noreply.github.com', 'noreply@anthropic.com', 'noreply@github.com')


def git(*args, data=None):
    return subprocess.check_output(['git', '-c', 'core.quotePath=false', '-C', str(ROOT), *args], input=data)


def forbidden(path):
    p = PurePosixPath(path)
    return bool(set(p.parts) & PRIVATE_PARTS or p.suffix.lower() in PRIVATE_SUFFIXES
                or path.startswith('revisions/') or p.name in {'.env', '.mcp.json', 'local.properties', 'prefs_team7.xml'}
                or path.endswith('/settings.local.json'))


def tree(revision):
    pairs = []
    for entry in git('ls-tree', '-rz', '--full-tree', revision).split(b'\0'):
        if not entry:
            continue
        head, path = entry.split(b'\t', 1)
        mode, kind, oid = head.split()
        if kind == b'blob':
            pairs.append((oid.decode('ascii'), path.decode('utf-8')))
    return pairs


def audit(pairs):
    failures = set()
    for _, path in pairs:
        if forbidden(path):
            failures.add((path, 'private path'))
    objects = sorted({oid for oid, _ in pairs})
    request = ''.join(oid + '\n' for oid in objects).encode('ascii')
    sizes = {}
    for line in git('cat-file', '--batch-check=%(objectname) %(objectsize)', data=request).splitlines():
        oid, size = line.split()
        sizes[oid.decode('ascii')] = int(size)
    scanned = set()
    for oid, path in pairs:
        size = sizes[oid]
        if size > 100 * 1024 * 1024:
            failures.add((path, 'GitHub blob size limit'))
        if oid in scanned or PurePosixPath(path).suffix.lower() in BINARY_SUFFIXES:
            continue
        scanned.add(oid)
        if size <= 2 * 1024 * 1024:
            data = git('cat-file', 'blob', oid)
            if any(pattern.search(data) for pattern in SECRETS):
                failures.add((path, 'credential pattern'))
            if any(pattern.search(data) for pattern in PERSONAL):
                failures.add((path, 'personal data pattern'))
    if failures:
        for path, rule in sorted(failures):
            print(f'BLOCK: {path} ({rule})')
        raise SystemExit(1)
    print(f'PASS: {len(pairs)} path/blob pairs; {len(objects)} unique blobs; no private paths, credentials or personal data')


def personal_email(address):
    address = address.strip().lower()
    return bool(address) and not address.endswith(ALLOWED_EMAIL_SUFFIX)


def audit_identities(revisions):
    leaks = {rev[:7] for rev in revisions
             for address in git('show', '-s', '--format=%ae%n%ce', rev).decode('utf-8').splitlines()
             if personal_email(address)}
    if leaks:
        print(f'BLOCK: {len(leaks)} commit(s) with a personal author/committer e-mail; use the GitHub no-reply address')
        raise SystemExit(1)
    print(f'PASS: {len(revisions)} commit(s) use no-reply identities')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--history', action='store_true')
    parser.add_argument('--cached', action='store_true')
    parser.add_argument('--self-test', action='store_true')
    args = parser.parse_args()
    if args.self_test:
        assert all(forbidden(p) for p in ['verification/app-data.dpapi', 'signing/release.jks', 'migration/files.csv'])
        assert not forbidden('native-parity/app/src/main/java/MainActivity.java')
        assert not forbidden('.release-certificate.sha256')
        assert any(p.search(('ghp_' + 'A' * 40).encode()) for p in SECRETS)
        lan, user_path, mail = '192.168.' + '7.21', 'C:' + r'\Users\someone\x', 'someone' + '@mail.example.org'
        assert all(any(p.search(v.encode()) for p in PERSONAL) for v in [lan, user_path, '/c/' + 'Users/someone', mail.replace('example.', 'host.')])
        assert not any(p.search(v.encode()) for p in PERSONAL for v in ['192.168.1.50:5555', r'USER_HOME\.codex', '%USERPROFILE%', '1+x@users.noreply.github.com', 'https://user@github.com/a/b', 'android.intent.action.MAIN'])
        assert personal_email('someone' + '@gmail.com') and not personal_email('17222585+oktirus@users.noreply.github.com')
        print('PASS: guard rejects reintroduced private paths, token and personal-data fixtures')
        return
    pairs = set()
    if args.cached:
        for entry in git('ls-files', '--stage', '-z').split(b'\0'):
            if entry:
                head, path = entry.split(b'\t', 1)
                pairs.add((head.split()[1].decode('ascii'), path.decode('utf-8')))
    revisions = git('rev-list', 'HEAD').decode('ascii').splitlines() if args.history else ['HEAD']
    if args.history:
        for revision in revisions:
            pairs.update(tree(revision))
    if not args.cached and not args.history:
        pairs.update(tree('HEAD'))
    audit(sorted(pairs))
    if not args.cached:
        audit_identities(revisions)


if __name__ == '__main__':
    main()
