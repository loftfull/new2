"""The corpus of the trial: thirty links, taken from Instagram and YouTube.

The links are real and public. They were checked while the trial was
prepared, and every one of them answered with its publication - a post, a
reel, a video - and not with a wall.

The corpus is not thirty random links. It is thirty *shapes*: the same
publication is offered in the forms a person really pastes - with a
tracking query, without the www, on the mobile host, as a short link, as
an embed, as a short. The application has to recognise every one of them
as the same publication, and it has to reach the same media.
"""

from __future__ import annotations

import json
from pathlib import Path


TRIALS = Path(__file__).resolve().parent
CORPUS_PATH = TRIALS / "corpus.json"

# The Instagram publications. Every one of them was read live; the media
# kind and the number of slides are what the public page showed.
INSTAGRAM = (
    ("ig-01", "https://www.instagram.com/p/CUbHfhpswxt/", "post", "5 slides",
     "https://www.instagram.com/p/CUbHfhpswxt/"),
    ("ig-02", "https://www.instagram.com/p/DgqSvVqn29N", "post", "7 slides",
     "https://www.instagram.com/p/DgqSvVqn29N/"),
    ("ig-03", "https://www.instagram.com/p/DhGd-I6Dw11/", "post", "2 slides",
     "https://www.instagram.com/p/DhGd-I6Dw11/"),
    ("ig-04", "https://www.instagram.com/p/DhDfBOmjwUS/", "post", "2 slides",
     "https://www.instagram.com/p/DhDfBOmjwUS/"),
    ("ig-05", "https://www.instagram.com/p/Df8Tj7uNwUe/", "post", "reel",
     "https://www.instagram.com/p/Df8Tj7uNwUe/"),
    ("ig-06", "https://www.instagram.com/p/Df4ywsum3SV/", "post", "20 slides",
     "https://www.instagram.com/p/Df4ywsum3SV/"),
    ("ig-07", "https://www.instagram.com/reel/DeTUk4sDSp-/", "reel", "reel",
     "https://www.instagram.com/reel/DeTUk4sDSp-/"),
    ("ig-08", "https://www.instagram.com/reel/DcBx_I1iHZW/", "reel", "reel",
     "https://www.instagram.com/reel/DcBx_I1iHZW/"),
    ("ig-09", "https://www.instagram.com/reel/DdcI4o0Prsz/", "reel", "reel",
     "https://www.instagram.com/reel/DdcI4o0Prsz/"),
    ("ig-10", "https://instagram.com/p/Dg745GERLp5", "post", "reel",
     "https://www.instagram.com/p/Dg745GERLp5/"),
    ("ig-11", "https://m.instagram.com/p/DhBKaFJpZRz/", "post", "photo",
     "https://www.instagram.com/p/DhBKaFJpZRz/"),
    ("ig-12", "https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link", "post", "7 slides",
     "https://www.instagram.com/p/DgqSvVqn29N/"),
    ("ig-13", "https://www.instagram.com/reels/Dg745GERLp5", "reel", "reel",
     "https://www.instagram.com/reel/Dg745GERLp5/"),
    ("ig-14", "https://www.instagram.com/p/Dg0iHhQK_Q9/", "post", "reel",
     "https://www.instagram.com/p/Dg0iHhQK_Q9/"),
    ("ig-15", "https://www.instagram.com/p/Dgxk4mokeIg/", "post", "3 slides",
     "https://www.instagram.com/p/Dgxk4mokeIg/"),
)

# The YouTube videos. Four publications, offered in the shapes a person
# really pastes.
YOUTUBE = (
    ("yt-01", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("yt-02", "https://youtu.be/dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("yt-03", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", "dQw4w9WgXcQ"),
    ("yt-04", "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("yt-05", "https://www.youtube.com/embed/dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("yt-06", "https://www.youtube.com/watch?v=jNQXAC9IVRw", "jNQXAC9IVRw"),
    ("yt-07", "https://youtu.be/jNQXAC9IVRw", "jNQXAC9IVRw"),
    ("yt-08", "https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PLbpi6ZahtOH6Blw3RGYpWkSByi_T7Rygb", "jNQXAC9IVRw"),
    ("yt-09", "https://www.youtube.com/shorts/aqz-KE-bpKQ", "aqz-KE-bpKQ"),
    ("yt-10", "https://www.youtube.com/watch?v=aqz-KE-bpKQ", "aqz-KE-bpKQ"),
    ("yt-11", "https://youtu.be/aqz-KE-bpKQ", "aqz-KE-bpKQ"),
    ("yt-12", "https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk", "kJQP7kiw5Fk"),
    ("yt-13", "https://www.youtube.com/live/kJQP7kiw5Fk", "kJQP7kiw5Fk"),
    ("yt-14", "https://www.youtube.com/watch?v=kJQP7kiw5Fk", "kJQP7kiw5Fk"),
    ("yt-15", "https://www.youtube.com/shorts/kJQP7kiw5Fk", "kJQP7kiw5Fk"),
)

SHAPES = {
    "ig-01": "публикация, обычная ссылка",
    "ig-02": "публикация без завершающего слэша",
    "ig-03": "публикация, обычная ссылка",
    "ig-04": "публикация, обычная ссылка",
    "ig-05": "публикация, под которой лежит ролик",
    "ig-06": "публикация, обычная ссылка",
    "ig-07": "ролик",
    "ig-08": "ролик",
    "ig-09": "ролик",
    "ig-10": "публикация без www",
    "ig-11": "мобильный хост",
    "ig-12": "публикация со служебной меткой",
    "ig-13": "адрес раздела reels",
    "ig-14": "публикация, под которой лежит ролик",
    "ig-15": "публикация, обычная ссылка",
    "yt-01": "обычная ссылка",
    "yt-02": "короткая ссылка",
    "yt-03": "ссылка с местом во времени",
    "yt-04": "мобильный хост",
    "yt-05": "адрес встраивания",
    "yt-06": "обычная ссылка",
    "yt-07": "короткая ссылка",
    "yt-08": "ссылка с плейлистом",
    "yt-09": "короткое видео",
    "yt-10": "обычная ссылка",
    "yt-11": "короткая ссылка",
    "yt-12": "адрес встраивания без cookie",
    "yt-13": "адрес прямого эфира",
    "yt-14": "обычная ссылка",
    "yt-15": "короткое видео",
}


def build() -> dict:
    links = []
    for key, url, kind, media, canonical in INSTAGRAM:
        links.append({
            "key": key,
            "url": url,
            "platform": "Instagram",
            "shape": SHAPES[key],
            "expect": {
                "source": "Instagram",
                "instagramRoute": "reel" if kind == "reel" else "p",
                "isYouTube": False,
                "canonical": canonical,
                "media": media,
            },
            "capture": url.split("?")[0].rstrip("/").rsplit("/", 1)[-1],
        })
    for key, url, video in YOUTUBE:
        links.append({
            "key": key,
            "url": url,
            "platform": "YouTube",
            "shape": SHAPES[key],
            "expect": {
                "source": "YouTube",
                "youtubeId": video,
                "isInstagram": False,
                "media": "video",
            },
            "capture": video,
        })
    return {
        "description": "Тридцать живых ссылок Instagram и YouTube для испытания маршрутизации.",
        "links": links,
    }


def main() -> None:
    corpus = build()
    assert len(corpus["links"]) == 30, len(corpus["links"])
    CORPUS_PATH.write_text(json.dumps(corpus, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"corpus written: {CORPUS_PATH}")


if __name__ == "__main__":
    main()
