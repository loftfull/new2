"""Restore the byte-for-byte signed APK from the files committed for the release."""

import argparse
import hashlib
from pathlib import Path
import shutil
from tempfile import NamedTemporaryFile


FILENAME = 'Knowledge-Hub-Recovery-0.79.4.apk'
SHA256 = 'fe73a1a1da1ff8d0a3540411164ccb127dc4021e2b2c28218f33d159bbca74db'


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path, nargs='?', default=Path(FILENAME))
    args = parser.parse_args()
    parts = Path(__file__).resolve().parent / 'apk'
    if args.output.exists():
        parser.exit(1, f'Output already exists: {args.output}\n')
    temporary = None
    try:
        with NamedTemporaryFile(dir=args.output.parent, delete=False) as combined:
            temporary = Path(combined.name)
            for index in range(1, 5):
                with (parts / f'{FILENAME}.part-{index:02}').open('rb') as part:
                    shutil.copyfileobj(part, combined)
        with temporary.open('rb') as apk:
            if hashlib.file_digest(apk, 'sha256').hexdigest() != SHA256:
                raise ValueError('The combined APK does not match the release SHA-256')
        temporary.replace(args.output)
    except (OSError, ValueError) as error:
        parser.exit(1, f'{error}\n')
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)
    print(f'{args.output} · SHA-256 {SHA256}')


if __name__ == '__main__':
    main()
