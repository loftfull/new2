"""Download one public Instagram CDN object and report its media properties."""

import json
from pathlib import Path
import subprocess
import sys
import urllib.request
from urllib.parse import urlsplit


MIME_TYPES = {
    'VIDEO': {'video/mp4', 'video/webm'},
    'IMAGE': {'image/jpeg', 'image/webp', 'image/png', 'image/gif'},
}


def approved(url):
    address = urlsplit(url)
    host = address.hostname or ''
    return (address.scheme == 'https' and address.username is None and address.port in (None, 443)
            and any(host == domain or host.endswith('.' + domain) for domain in ('cdninstagram.com', 'fbcdn.net')))


class MediaRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, message, headers, new_url):
        if not approved(new_url):
            raise ValueError('Non-Instagram media redirect')
        return super().redirect_request(req, fp, code, message, headers, new_url)


def download(url, destination, limit, kind):
    if not approved(url):
        raise ValueError('Non-Instagram media')
    client = urllib.request.build_opener(MediaRedirect())
    request = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0 (Android; KnowledgeHub personal reader)'})
    with client.open(request, timeout=12) as response, destination.open('wb') as output:
        mime = response.headers.get_content_type()
        if mime not in MIME_TYPES[kind]:
            raise ValueError('Unexpected MIME')
        size = 0
        while chunk := response.read(256 * 1024):
            size += len(chunk)
            if size > limit:
                raise ValueError('Media size limit')
            output.write(chunk)
        content_length = response.headers.get('Content-Length')
        if size == 0 or (content_length and size != int(content_length)):
            raise ValueError('Incomplete media')
    return mime


def video_properties(path):
    raw = subprocess.check_output(
        ['ffprobe', '-v', 'error', '-select_streams', 'v:0', '-show_entries',
         'stream=width,height:format=duration', '-of', 'json', str(path)], timeout=15,
    )
    video = json.loads(raw)
    stream = video['streams'][0]
    properties = dict(w=stream['width'], h=stream['height'], ms=round(float(video['format']['duration']) * 1000))
    if not all(value > 0 for value in properties.values()):
        raise ValueError('Unreadable video')
    return properties


def main():
    url, file_name, limit, kind = sys.argv[1:]
    destination = Path(file_name)
    try:
        result = {'mime': download(url, destination, int(limit), kind)}
        if kind == 'VIDEO':
            result.update(video_properties(destination))
        print(json.dumps(result))
    except Exception as error:
        destination.unlink(missing_ok=True)
        print(str(getattr(error, 'code', type(error).__name__)))
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
