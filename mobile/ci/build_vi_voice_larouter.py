"""Generate the exact requested LaRouter voice. Never log API credentials."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import urllib.request
import urllib.error
import wave
import zipfile

VOICE = "A5w1fw5x0uXded1LDvZp"
MODEL = "larouter-tts-hd"
URL = "https://i-larouter.lapage.vn/v1/audio/speech"
DIGITS = ["không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"]

def number(n):
    if not 0 <= n <= 100:
        raise ValueError(n)
    if n < 10:
        return DIGITS[n]
    if n == 100:
        return "một trăm"
    ten, one = divmod(n, 10)
    prefix = "mười" if ten == 1 else DIGITS[ten] + " mươi"
    if not one:
        return prefix
    return prefix + " " + ("lăm" if one == 5 else "mốt" if one == 1 and ten > 1 else DIGITS[one])

def phrase(n):
    return f"Pin còn {number(n)} phần trăm."

def synthesize(key, n, raw):
    payload = json.dumps({"model": MODEL, "voice": VOICE, "input": phrase(n), "response_format": "mp3"}, ensure_ascii=False).encode()
    request = urllib.request.Request(URL, data=payload, headers={"Authorization": "Bearer " + key, "Content-Type": "application/json", "Accept": "audio/mpeg"}, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=90) as response:
            kind = response.headers.get("Content-Type", "").lower()
            if "json" in kind or "text/" in kind:
                raise RuntimeError("Expected audio, received " + kind)
            data = response.read(4 * 1024 * 1024 + 1)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"LaRouter HTTP {exc.code} for {n}% (check key, voice ID and quota); no automatic billed retry") from None
    if not 100 < len(data) <= 4 * 1024 * 1024:
        raise RuntimeError("Invalid audio response size")
    raw.write_bytes(data)

def main():
    assert len({phrase(n) for n in range(101)}) == 101
    assert number(15) == "mười lăm" and number(21) == "hai mươi mốt"
    odd = list(range(1, 100, 2))
    assert len(odd) == 50
    credits = sum(len(phrase(n)) for n in odd) * 3.168
    assert credits <= 5000, "Odd batch exceeds estimated weekly budget"
    if "--check" in sys.argv:
        print(f"50 odd phrases (1–99); estimated HD credits: {credits:.3f}")
        return
    key = os.environ.get("LAROUTER_API_KEY", "").strip()
    if not key:
        sys.exit("Missing GitHub Actions secret LAROUTER_API_KEY. No requests sent.")
    out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
    asset = out / "boom-voice-vi-female-v3-odd.zip"
    # Start with a representative sample; never fall back to another voice.
    order = [85] + [n for n in odd if n != 85]
    durations = []
    with zipfile.ZipFile(asset, "w", zipfile.ZIP_DEFLATED) as archive:
        for n in order:
            raw = out / "raw.mp3"
            wav = out / f"{n:03d}.wav"
            synthesize(key, n, raw)
            # HD has no documented speed parameter. Slightly slow post-processing
            # preserves the original pitch and avoids strongly stretching speech.
            subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-i", str(raw),
                            "-af", "atempo=0.90", "-ar", "24000", "-ac", "1",
                            "-c:a", "pcm_s16le", str(wav)], check=True)
            with wave.open(str(wav), "rb") as stream:
                assert stream.getnchannels() == 1 and stream.getsampwidth() == 2
                duration = stream.getnframes() / stream.getframerate()
                assert 0.5 < duration < 9.5, (n, duration)
                assert any(stream.readframes(stream.getnframes())), "Empty audio"
            assert wav.stat().st_size <= 512 * 1024
            durations.append(duration)
            archive.write(wav, wav.name)
            if n in (1, 15, 21, 85, 99):
                (out / f"sample-{n:03d}.wav").write_bytes(wav.read_bytes())
            wav.unlink(); raw.unlink()
            print(f"{n:03d}: {duration:.2f}s {phrase(n)}", flush=True)
    assert asset.stat().st_size <= 32 * 1024 * 1024
    (out / (asset.name + ".sha256")).write_text(hashlib.sha256(asset.read_bytes()).hexdigest() + "\n")
    (out / "VOICE-SOURCE.txt").write_text(
        f"LaRouter {MODEL}; exact voice ID {VOICE}; atempo=0.90; 50 odd-numbered phrases (1–99).\n"
        f"Mean duration {sum(durations)/len(durations):.2f}s.\n"
        "https://larouter.lapage.vn/vi/text-to-speech\n", encoding="utf-8")

if __name__ == "__main__":
    main()
