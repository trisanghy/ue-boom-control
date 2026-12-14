"""Build 101 complete Vietnamese battery phrases, no device speech data."""
import hashlib
import pathlib
import sys
import wave
import zipfile
try:
    from piper_tts import PiperVoice
except ImportError:
    from piper import PiperVoice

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
model, output = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
output.mkdir(parents=True, exist_ok=True)
voice = PiperVoice.load(str(model))
asset = output / "boom-voice-vi-female-v1.zip"
with zipfile.ZipFile(asset, "w", zipfile.ZIP_DEFLATED) as archive:
    for n in range(101):
        path = output / f"{n:03d}.wav"
        with wave.open(str(path), "wb") as wav:
            voice.synthesize_wav(f"Pin còn {number(n)} phần trăm.", wav)
        with wave.open(str(path), "rb") as wav:
            assert wav.getnchannels() == 1 and wav.getsampwidth() == 2
            assert 0.4 < wav.getnframes() / wav.getframerate() < 10
        assert path.stat().st_size <= 512 * 1024
        archive.write(path, path.name)
        path.unlink()
assert asset.stat().st_size <= 32 * 1024 * 1024
(output / (asset.name + ".sha256")).write_text(hashlib.sha256(asset.read_bytes()).hexdigest() + "\n")
