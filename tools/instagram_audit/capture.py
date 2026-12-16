"""Capture unauthenticated public Instagram responses in a private local directory."""

import argparse
import concurrent.futures
import json
from pathlib import Path
import re
import shutil
import urllib.error
import urllib.request
from urllib.parse import urlsplit


USER_AGENT = 'Mozilla/5.0 (Android; KnowledgeHub personal reader)'
HOSTS = {'www.instagram.com', 'instagram.com', 'm.instagram.com'}
MAX_PAGE_BYTES = 4 * 1024 * 1024
TOOL_DIR = Path(__file__).resolve().parent
POST_PATH = re.compile(r'/(p|reel|tv)/([A-Za-z0-9_-]+)/?')


def approved(url):
    parsed = urlsplit(url)
    return (parsed.scheme == 'https' and parsed.hostname in HOSTS
            and parsed.username is None and parsed.port in (None, 443))


class InstagramRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, message, headers, new_url):
        if not approved(new_url):
            raise ValueError('Non-Instagram redirect')
        return super().redirect_request(req, fp, code, message, headers, new_url)


def fetch(url, destination):
    destination.unlink(missing_ok=True)
    request = urllib.request.Request(url, headers={'User-Agent': USER_AGENT})
    try:
        opener = urllib.request.build_opener(InstagramRedirect())
        with opener.open(request, timeout=18) as response:
            data = response.read(MAX_PAGE_BYTES + 1)
            if len(data) > MAX_PAGE_BYTES:
                return {'error': 'size limit'}
            destination.write_bytes(data)
            return {'status': response.status, 'resolved': response.url.split('?')[0],
                    'type': response.headers.get('Content-Type', 'text/html'), 'bytes': len(data)}
    except urllib.error.HTTPError as error:
        return {'status': error.code}
    except (OSError, ValueError) as error:
        return {'error': type(error).__name__}


def capture(root, index, url):
    folder = root / f'{index:02d}'
    folder.mkdir(mode=0o700, exist_ok=True)
    path = urlsplit(url).path
    post = POST_PATH.fullmatch(path)
    canonical = f'https://www.instagram.com/{post[1]}/{post[2]}/' if post else url.split('?')[0]
    pages = {'page': canonical}
    if post:
        pages.update(embed=canonical + 'embed/', captioned=canonical + 'embed/captioned/')
        if post[1] == 'p':
            pages['reel-embed'] = f'https://www.instagram.com/reel/{post[2]}/embed/'
    result = {'index': index, 'url': url, 'canonical': canonical}
    for tag, address in pages.items():
        result[tag] = fetch(address, folder / f'{tag}.html')
    statuses = {tag: result[tag].get('status', result[tag].get('error')) for tag in pages}
    print(index, path, statuses, flush=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('capture_dir', type=Path)
    parser.add_argument('--urls', type=Path, default=TOOL_DIR / 'urls.txt')
    args = parser.parse_args()
    urls = [line.strip() for line in args.urls.read_text().splitlines() if line.strip()]
    if len(urls) != 30 or len(set(urls)) != 30 or not all(approved(url) for url in urls):
        parser.error('Supply exactly 30 different HTTPS links on Instagram.')
    root = args.capture_dir.resolve()
    if root.exists() and root.stat().st_mode & 0o077:
        parser.error('Use a private directory created with mktemp -d.')
    root.mkdir(mode=0o700, exist_ok=True)
    shutil.copyfile(TOOL_DIR / 'fetch_media.py', root / 'fetch_media.py')
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
        pending = [executor.submit(capture, root, index, url) for index, url in enumerate(urls, 1)]
        rows = [task.result() for task in pending]
    (root / 'requests.json').write_text(json.dumps(rows, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
