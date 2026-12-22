#!/usr/bin/env python3
"""Create reviewable WebVTT from a local, trusted video for Knowledge Hub. No uploads."""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile


def transcribe(video, model, cli, language, target, seconds):
    if not video.is_file() or not model.is_file():
        raise ValueError("Проверьте путь к видео и локальной модели whisper.cpp")
    if target.suffix.lower() != ".vtt" or target.exists():
        raise ValueError("Укажите новое имя файла с расширением .vtt")
    if not 1 <= seconds <= 1800:
        raise ValueError("Длительность должна быть в пределах 1–1800 секунд")
    with tempfile.TemporaryDirectory(prefix="kh-asr-") as directory:
        base = Path(directory)
        wav = base / "audio.wav"
        subprocess.run([
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-xerror",
            "-protocol_whitelist", "file", "-i", str(video.resolve()), "-map", "0:a:0",
            "-t", str(seconds), "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(wav),
        ], check=True, timeout=180)
        subprocess.run([
            cli, "-m", str(model.resolve()), "-l", language, "-t", "2", "-f", str(wav),
            "-ml", "76", "-sow", "-ovtt", "-of", str(base / "draft"),
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3600)
        vtt = (base / "draft.vtt").read_text(encoding="utf-8")
        cues = re.findall(r"(?m)^\d{2}:\d{2}:\d{2}\.\d{3} --> .+$", vtt)
        if not vtt.startswith("WEBVTT") or not 0 < len(cues) <= 4000 or len(vtt) > 256000:
            raise ValueError("Нет пригодных субтитров или превышены ограничения приложения")
        with target.open("x", encoding="utf-8") as output:
            output.write(vtt)
    return len(cues)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--cli", default="whisper-cli")
    parser.add_argument("--language", default="auto", choices=["ru", "en", "auto"])
    parser.add_argument("--seconds", default=1800, type=int, help="Process the first N seconds (1–1800)")
    args = parser.parse_args()
    try:
        count = transcribe(args.video, args.model, args.cli, args.language, args.output, args.seconds)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Не удалось подготовить субтитры. {error}\n")
    print(f"Фрагментов в черновике {count}. Проверьте время и текст перед сохранением.")
