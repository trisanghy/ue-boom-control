"""Build 101 complete Vietnamese battery phrases, no device speech data."""
import hashlib
import pathlib
import sys
import subprocess
import wave
import zipfile
from vieneu import Vieneu

digits = ["không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"]
def number(n):
    if not 0 <= n <= 100:
        raise ValueError(n)
    if n < 10:
        return digits[n]
    if n == 100:
        return "một trăm"
    ten, one = divmod(n, 10)
    prefix = "mười" if ten == 1 else digits[ten] + " mươi"
    if not one:
        return prefix
    return prefix + " " + ("lăm" if one == 5 else "mốt" if one == 1 and ten > 1 else digits[one])

assert number(0) == "không" and number(15) == "mười lăm"
assert number(21) == "hai mươi mốt" and number(85) == "tám mươi lăm"
assert number(100) == "một trăm" and len({number(n) for n in range(101)}) == 101
output = pathlib.Path(sys.argv[1])
output.mkdir(parents=True, exist_ok=True)
voice = Vieneu(backend="onnx", precision="fp32")
preset = "Ngọc Huyền"
available = voice.list_preset_voices()
print("Available voices:", available, flush=True)
assert any(preset in str(entry) for entry in available), "Required female preset not available"
asset = output / "boom-voice-vi-female-v2.zip"
durations = []
with zipfile.ZipFile(asset, "w", zipfile.ZIP_DEFLATED) as archive:
    for n in range(101):
        raw = output / "raw.wav"
        path = output / f"{n:03d}.wav"
        text = f"Pin còn {number(n)} phần trăm."
        voice.save(voice.infer(text, voice=preset), str(raw))
        with wave.open(str(raw), "rb") as wav:
            original = wav.getnframes() / wav.getframerate()
        assert 0.4 < original < 12, (n, original)
        # Natural pitch-preserving tempo reduction, with extra time for short phrases.
        tempo = max(0.65, min(0.85, original / 2.05))
        subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-i", str(raw),
                        "-af", f"atempo={tempo:.4f}", "-ar", "24000", "-ac", "1",
                        "-c:a", "pcm_s16le", str(path)], check=True)
        with wave.open(str(path), "rb") as wav:
            assert wav.getnchannels() == 1 and wav.getsampwidth() == 2 and wav.getframerate() == 24000
            duration = wav.getnframes() / wav.getframerate()
            assert 0.6 < duration < 9.5, (n, duration)
            durations.append(duration)
        assert path.stat().st_size <= 512 * 1024
        archive.write(path, path.name)
        if n in (0, 15, 21, 85, 100):
            (output / f"sample-{n:03d}.wav").write_bytes(path.read_bytes())
        path.unlink()
        raw.unlink()
        print(f"{n:03d}: {duration:.2f}s {text}", flush=True)
assert asset.stat().st_size <= 32 * 1024 * 1024
(output / (asset.name + ".sha256")).write_text(hashlib.sha256(asset.read_bytes()).hexdigest() + "\n")
(output / "VOICE-SOURCE.txt").write_text(
    "VieNeu-TTS v3 Turbo; SDK vieneu 3.8.7; preset Ngọc Huyền (female, North, natural); "
    "Apache-2.0; https://huggingface.co/ngoctham/VieNeu-TTS-v3-Turbo\n"
    "Pitch-preserving tempo 0.65–0.85; mono PCM 24 kHz.\n"
    f"101 clips; mean {sum(durations)/len(durations):.2f}s; "
    f"range {min(durations):.2f}–{max(durations):.2f}s.\n", encoding="utf-8")
