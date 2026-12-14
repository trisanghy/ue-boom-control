"""Complete V3 from verified odd clips; never regenerate them or log credentials."""
import hashlib
import io
import os
from pathlib import Path
import subprocess
import sys
import wave
import zipfile
import build_vi_voice_larouter as provider

ODD = set(range(1, 100, 2))
EVEN = set(range(0, 101, 2))
ORIGINAL_PHRASE = provider.phrase

def phrase(n):
    return "Pin đầy một trăm phần trăm, rút sạc đi nhé." if n == 100 else ORIGINAL_PHRASE(n)

provider.phrase = phrase

def name(n):
    return f"{n:03d}.wav"

def validate(data):
    assert 44 <= len(data) <= 512 * 1024
    with wave.open(io.BytesIO(data), "rb") as stream:
        assert stream.getnchannels() == 1 and stream.getsampwidth() == 2
        assert stream.getframerate() == 24000
        duration = stream.getnframes() / stream.getframerate()
        assert 0.5 < duration < 9.5
        assert any(stream.readframes(stream.getnframes())), "Silent audio"
    return duration

def read_odd(root):
    asset = root / "boom-voice-vi-female-v3-odd.zip"
    expected = (root / (asset.name + ".sha256")).read_text().strip()
    assert hashlib.sha256(asset.read_bytes()).hexdigest() == expected, "Odd SHA mismatch"
    with zipfile.ZipFile(asset) as archive:
        entries = archive.infolist()
        assert len(entries) == 50 and {i.filename for i in entries} == {name(n) for n in ODD}
        result = {}
        for n in ODD:
            entry = archive.getinfo(name(n))
            assert 44 <= entry.file_size <= 512 * 1024
            data = archive.read(entry)
            validate(data)
            result[n] = data
    return result

def main():
    assert len(EVEN) == 51 and len(ODD) == 50 and ODD | EVEN == set(range(101)) and not ODD & EVEN
    credits = sum(len(phrase(n)) for n in EVEN) * 3.168
    assert credits <= 5000, "Estimated budget exceeded"
    print(f"51 new phrases (0–98 even + full 100); estimated HD credits: {credits:.3f}", flush=True)
    if "--check" in sys.argv:
        if len(sys.argv) > 2:
            read_odd(Path(sys.argv[2]))
            print("50 original odd clips verified")
        return
    odd = read_odd(Path(sys.argv[1]))
    out = Path(sys.argv[2]); out.mkdir(parents=True, exist_ok=True)
    generated = Path(sys.argv[3]); generated.mkdir(parents=True, exist_ok=True)
    key = os.environ.get("LAROUTER_API_KEY", "").strip()
    if not key:
        sys.exit("Missing LAROUTER_API_KEY_EVEN secret; no requests sent.")
    clips = dict(odd)
    for n in sorted(EVEN, key=lambda n: (n != 100, n)):
        wav = generated / name(n)
        if not wav.exists():
            raw = generated / "raw.mp3"
            temp = generated / "pending.wav"
            provider.synthesize(key, n, raw)
            subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-i", str(raw),
                            "-af", "atempo=0.90", "-ar", "24000", "-ac", "1",
                            "-c:a", "pcm_s16le", str(temp)], check=True)
            validate(temp.read_bytes())
            temp.replace(wav)
            raw.unlink()
        data = wav.read_bytes()
        duration = validate(data)
        clips[n] = data
        print(f"{n:03d}: {duration:.2f}s {phrase(n)}", flush=True)
    assert set(clips) == set(range(101))
    asset = out / "boom-voice-vi-female-v3.zip"
    with zipfile.ZipFile(asset, "w", zipfile.ZIP_DEFLATED) as archive:
        for n in range(101):
            archive.writestr(name(n), clips[n])
    with zipfile.ZipFile(asset) as archive:
        assert len(archive.infolist()) == 101
        for n in range(101):
            assert archive.read(name(n)) == clips[n]
    assert asset.stat().st_size <= 32 * 1024 * 1024
    (out / (asset.name + ".sha256")).write_text(hashlib.sha256(asset.read_bytes()).hexdigest() + "\n")
    for n in (0, 1, 15, 21, 50, 84, 85, 99, 100):
        (out / f"sample-{n:03d}.wav").write_bytes(clips[n])
    (out / "VOICE-SOURCE.txt").write_text(
        f"LaRouter {provider.MODEL}; exact voice {provider.VOICE}; tempo 0.90.\n"
        "50 original odd files preserved byte-for-byte; 51 new even files including special full-battery phrase.\n"
        "100: " + phrase(100) + "\n", encoding="utf-8")

if __name__ == "__main__":
    main()
