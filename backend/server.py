#!/usr/bin/env python3
"""VoxBangla Pro backend - FastAPI sized for a 512 MB Render free instance (one heavy job at a time)."""
import importlib.util, os, shutil, subprocess, sys

REQS = {"fastapi": "fastapi", "uvicorn": "uvicorn", "multipart": "python-multipart", "psutil": "psutil",
        "numpy": "numpy", "scipy": "scipy", "soundfile": "soundfile", "edge_tts": "edge-tts",
        "noisereduce": "noisereduce", "deep_translator": "deep-translator", "faster_whisper": "faster-whisper"}


def heal():
    """Self-healing startup: install any missing dependency (find_spec avoids importing heavy modules)."""
    for mod, pip_name in REQS.items():
        if importlib.util.find_spec(mod) is None:
            print(f"[heal] installing {pip_name}", flush=True)
            subprocess.call([sys.executable, "-m", "pip", "install", "--no-cache-dir", "--quiet", pip_name])
    if not shutil.which("ffmpeg"):
        print("[heal] WARNING: ffmpeg binary missing - audio/video endpoints will fail", flush=True)


heal()

import asyncio, gc, json, re, tempfile, threading, time, uuid
from pathlib import Path

import numpy as np
import psutil
import soundfile as sf
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from pydantic import BaseModel
from starlette.background import BackgroundTask

VERSION = "1.0.0"
DATA = Path(os.environ.get("VOX_DATA", "/tmp/vox"))
VOICES, JOBS, TMP = DATA / "voices", DATA / "jobs", DATA / "tmp"
for _d in (VOICES, JOBS, TMP):
    _d.mkdir(parents=True, exist_ok=True)
MODELS = os.environ.get("VOX_MODELS", str(DATA / "models"))
SR = 24000
MAX_DUB_SEC = int(os.environ.get("MAX_DUB_SEC", "600"))
HEAVY = threading.Semaphore(1)
START = time.time()

app = FastAPI(title="VoxBangla Pro", version=VERSION)
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])


# ───────── shell / ffmpeg helpers ─────────
def sh(cmd, timeout=1800):
    p = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, timeout=timeout)
    if p.returncode != 0:
        raise HTTPException(500, f"{cmd[0]} failed: {p.stderr[-400:]}")
    return p


def ff(*args, timeout=1800):
    return sh(["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", *args], timeout)


def probe_duration(path):
    return float(sh(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", path]).stdout.strip() or 0)


def has_audio(path):
    return bool(sh(["ffprobe", "-v", "error", "-select_streams", "a", "-show_entries", "stream=index", "-of", "csv=p=0", path]).stdout.strip())


def probe_vcodec(path):
    return sh(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name", "-of", "default=nw=1:nk=1", path]).stdout.strip()


def rm(*paths):
    for p in paths:
        try:
            Path(p).unlink()
        except Exception:
            pass


def sweep(folder, max_age):
    now = time.time()
    for p in folder.iterdir():
        try:
            if now - p.stat().st_mtime > max_age:
                shutil.rmtree(p, ignore_errors=True) if p.is_dir() else p.unlink()
        except Exception:
            pass


def atempo(r):
    parts = []
    while r < 0.5:
        parts.append("atempo=0.5"); r /= 0.5
    while r > 2.0:
        parts.append("atempo=2.0"); r /= 2.0
    parts.append(f"atempo={r:.5f}")
    return ",".join(parts)


# ───────── audio I/O + DSP (numpy / scipy only, no numba) ─────────
def read_wav(path, sr=SR):
    tmp = TMP / f"{uuid.uuid4().hex}.wav"
    ff("-i", path, "-vn", "-ac", 1, "-ar", sr, "-c:a", "pcm_s16le", tmp)
    x, _ = sf.read(tmp, dtype="float32")
    rm(tmp)
    return x


def write_wav(path, x, sr=SR):
    sf.write(str(path), np.clip(x, -1, 1), sr, subtype="PCM_16")


def run_af(x, af, wd):
    a, b = wd / "af_in.wav", wd / "af_out.wav"
    write_wav(a, x)
    ff("-i", a, "-af", af, "-ar", SR, "-ac", 1, "-c:a", "pcm_s16le", b)
    y, _ = sf.read(b, dtype="float32")
    return y


def frame_rms(x, ms=20):
    n = int(SR * ms / 1000); k = len(x) // n
    if k < 5:
        return np.array([1e-6])
    return np.sqrt(np.mean(x[: k * n].reshape(k, n) ** 2, axis=1) + 1e-12)


def snr_db(x):
    r = frame_rms(x)
    return float(np.clip(20 * np.log10((np.percentile(r, 90) + 1e-9) / (np.percentile(r, 10) + 1e-9)), 0, 60))


def accuracy_score(seconds, snr):
    base = float(np.interp(seconds, [30, 60, 90, 180], [75, 86, 95, 97]))
    return int(round(float(np.clip(base + float(np.clip((snr - 20) * 0.25, -10, 2)), 40, 99))))


def spectral_gate(x, noise, strength=0.8):
    from scipy import signal
    _, _, N = signal.stft(noise, SR, nperseg=1024)
    thr = np.mean(np.abs(N), axis=1, keepdims=True) * 1.5
    _, _, X = signal.stft(x, SR, nperseg=1024)
    mag = np.abs(X)
    gain = np.clip((mag - thr * strength) / (mag + 1e-9), 0.05, 1.0)
    _, y = signal.istft(X * gain, SR, nperseg=1024)
    y = y[: len(x)]
    return np.pad(y, (0, len(x) - len(y))).astype(np.float32)


def quiet_clip(x, dur=0.6):
    n = int(SR * 0.05); k = len(x) // n
    w = int(dur / 0.05)
    if k < w + 2:
        return x[: max(n, 1)]
    r = np.sqrt((x[: k * n].reshape(k, n) ** 2).mean(1))
    sm = np.convolve(r, np.ones(w) / w, mode="valid")
    i = int(np.argmin(sm))
    return x[i * n:(i + w) * n]


def clean_audio(x, strength=0.8):
    """noisereduce (stationary, 30 s chunks to bound RAM); scipy spectral-gate fallback."""
    noise = quiet_clip(x)
    out = np.empty_like(x)
    step = SR * 30
    try:
        import noisereduce as nr
    except Exception:
        nr = None
    for i in range(0, len(x), step):
        seg = x[i:i + step]
        try:
            if nr is None:
                raise RuntimeError("noisereduce unavailable")
            out[i:i + step] = nr.reduce_noise(y=seg, sr=SR, y_noise=noise, stationary=True, prop_decrease=strength, n_fft=1024)
        except Exception:
            out[i:i + step] = spectral_gate(seg, noise, strength)
    return out.astype(np.float32)


def median_f0(x):
    """Median fundamental frequency (autocorrelation on 8 kHz audio, 70-400 Hz)."""
    from scipy import signal
    y = signal.resample_poly(x, 1, SR // 8000).astype(np.float32)
    fl, hop = 320, 160
    if len(y) < fl * 4:
        return 0.0
    n = (len(y) - fl) // hop
    idx = np.arange(0, n, max(1, n // 3000))
    en = np.array([np.sqrt(np.mean(y[i * hop:i * hop + fl] ** 2)) for i in idx])
    thr = np.percentile(en, 50)
    win = np.hanning(fl).astype(np.float32)
    f0s = []
    for k in range(0, len(idx), 500):
        sel = [i for i, e in zip(idx[k:k + 500], en[k:k + 500]) if e > thr]
        if not sel:
            continue
        fr = np.stack([y[i * hop:i * hop + fl] * win for i in sel])
        ac = np.fft.irfft(np.abs(np.fft.rfft(fr, 1024, axis=1)) ** 2, 1024, axis=1)[:, :120]
        seg = ac[:, 20:115]
        pk = seg.argmax(axis=1) + 20
        val = seg.max(axis=1) / (ac[:, 0] + 1e-9)
        f0s.extend((8000.0 / pk[val > 0.4]).tolist())
    return float(np.median(f0s)) if len(f0s) > 20 else 0.0


def ltas_db(x):
    from scipy import signal
    f, p = signal.welch(x, SR, nperseg=2048)
    return f, 10 * np.log10(p + 1e-12)


class RefVoice:
    """Cached acoustic profile of a saved ref.wav: median pitch + long-term average spectrum."""
    def __init__(self, path):
        x = read_wav(path)
        self.f0 = median_f0(x)
        _, self.ltas = ltas_db(x)


def shift_pitch(x, semitones, wd):
    f = 2 ** (semitones / 12.0)
    return run_af(x, f"asetrate={SR * f:.2f},aresample={SR},{atempo(1 / f)}", wd)


def match_timbre(x, rv, strength=0.7):
    """Spectral-envelope transfer: smoothed, clamped ref/synth LTAS ratio applied as a linear-phase FIR."""
    from scipy import signal
    if len(x) < 4096:
        return x
    f, a = ltas_db(x)
    diff = np.convolve(np.pad(rv.ltas - a, (7, 7), mode="edge"), np.ones(15) / 15, mode="valid")
    diff = np.clip(diff * strength, -9.0, 9.0)
    diff[f < 70] = 0; diff[f > 10500] = 0
    h = signal.firwin2(1025, f / (SR / 2), 10 ** (diff / 20))
    y = signal.oaconvolve(x, h, mode="same").astype(np.float32)
    m = float(np.abs(y).max())
    return y * (0.95 / m) if m > 0.95 else y


def clone(x, rv, wd):
    f0 = median_f0(x)
    if f0 > 0 and rv.f0 > 0:
        st = float(np.clip(12 * np.log2(rv.f0 / f0), -8, 8))
        if abs(st) > 0.3:
            x = shift_pitch(x, st, wd)
    return match_timbre(x, rv)


# ───────── TTS (edge-tts) ─────────
EDGE = {"bn_m": "bn-BD-PradeepNeural", "bn_f": "bn-BD-NabanitaNeural", "en_m": "en-IN-PrabhatNeural", "en_f": "en-IN-NeerjaNeural"}
PRESETS = {
    "docu": dict(g="m", rate=-8, pitch=-18, vol=0), "yt": dict(g="m", rate=15, pitch=4, vol=5),
    "horror": dict(g="m", rate=-15, pitch=-10, vol=-5), "soft": dict(g="f", rate=-10, pitch=-2, vol=-10),
    "news": dict(g="f", rate=0, pitch=0, vol=0), "anime": dict(g="f", rate=10, pitch=12, vol=5),
    "villain": dict(g="m", rate=-12, pitch=-28, vol=5), "host": dict(g="f", rate=8, pitch=6, vol=5),
}
EMO = {"neutral": (0, 0, 0), "excited": (18, 8, 6), "shocked": (8, 14, 8), "serious": (-8, -6, 4),
       "sad": (-18, -8, -12), "angry": (10, -4, 18), "whisper": (-12, -6, -45), "laugh": (6, 8, 4)}
TAG = re.compile(r"\[(neutral|excited|shocked|serious|sad|angry|whisper|laugh)\]", re.I)
MASTER = ("highpass=f=70,equalizer=f=120:t=q:w=1:g=2,equalizer=f=3200:t=q:w=1.2:g=2.5,equalizer=f=9000:t=q:w=1:g=-1.5,"
          "acompressor=threshold=-18dB:ratio=3:attack=15:release=200:makeup=2,alimiter=limit=0.95")


def split_sentences(t):
    return [s.strip() for s in re.split(r"(?<=[।!?.\n])\s+", t.strip()) if s.strip()]


def parse(text):
    """Emotion tags persist until the next tag; [laugh] also inserts a spoken laugh."""
    out, emo, pos = [], "neutral", 0
    for m in TAG.finditer(text):
        out.extend((emo, s) for s in split_sentences(text[pos:m.start()]))
        emo = m.group(1).lower()
        if emo == "laugh":
            out.append(("laugh", "হা হা হা।"))
        pos = m.end()
    out.extend((emo, s) for s in split_sentences(text[pos:]))
    return [(e, s) for e, s in out if re.search(r"\w", s)][:200]


def is_bn(s):
    return len(re.findall(r"[\u0980-\u09FF]", s)) >= len(re.findall(r"[A-Za-z]", s))


def edge_save(text, voice, rate, pitch, vol, out):
    import edge_tts

    async def go():
        await edge_tts.Communicate(text, voice, rate=f"{rate:+d}%", pitch=f"{pitch:+d}Hz", volume=f"{vol:+d}%").save(str(out))

    last = None
    for _ in range(3):
        try:
            asyncio.run(go())
            if out.exists() and out.stat().st_size > 0:
                return
        except Exception as e:
            last = e
            time.sleep(1.5)
    raise HTTPException(502, f"edge-tts failed: {last}")


def synth_text(text, prof, intensity, wd):
    items = parse(text)
    if not items:
        raise HTTPException(400, "Nothing speakable in the text")
    parts, gap = [], np.zeros(int(SR * 0.14), np.float32)
    for i, (emo, sent) in enumerate(items):
        dr, dp, dv = EMO.get(emo, EMO["neutral"])
        rate = int(np.clip(prof["rate"] + dr * intensity, -60, 100))
        pit = int(np.clip(prof["pitch"] + dp * intensity, -60, 60))
        vol = int(np.clip(prof["vol"] + dv * intensity, -90, 30))
        voice = EDGE[("bn_" if is_bn(sent) else "en_") + prof["g"]]
        mp3 = wd / f"c{i}.mp3"
        edge_save(sent, voice, rate, pit, vol, mp3)
        parts += [read_wav(mp3), gap]
        rm(mp3)
    return np.concatenate(parts)


def resolve_voice(v):
    kind, _, key = v.partition(":")
    if kind == "preset":
        if key not in PRESETS:
            raise HTTPException(404, "Unknown preset")
        return dict(PRESETS[key]), None
    if kind == "slot" and key.isdigit():
        d = VOICES / key
        if not (d / "ref.wav").exists():
            raise HTTPException(404, f"Voice slot {key} not found on server")
        meta = json.loads((d / "meta.json").read_text())
        return {"g": meta.get("gender", "m"), "rate": 0, "pitch": 0, "vol": 0}, d / "ref.wav"
    raise HTTPException(400, "voice must be preset:<id> or slot:<n>")


# ───────── routes: health ─────────
def ram_info():
    for cur, lim in (("/sys/fs/cgroup/memory.current", "/sys/fs/cgroup/memory.max"),
                     ("/sys/fs/cgroup/memory/memory.usage_in_bytes", "/sys/fs/cgroup/memory/memory.limit_in_bytes")):
        try:
            used = int(Path(cur).read_text())
            raw = Path(lim).read_text().strip()
            limit = int(raw) if raw.isdigit() and int(raw) < 2 ** 50 else psutil.virtual_memory().total
            return used / 2 ** 20, limit / 2 ** 20
        except Exception:
            continue
    vm = psutil.virtual_memory()
    return (vm.total - vm.available) / 2 ** 20, vm.total / 2 ** 20


def heavy_idle():
    if HEAVY.acquire(blocking=False):
        HEAVY.release()
        return True
    return False


@app.get("/")
def root():
    return {"name": "VoxBangla Pro", "ok": True, "version": VERSION}


@app.get("/health")
def health():
    used, limit = ram_info()
    du = shutil.disk_usage(DATA)
    spec = importlib.util.find_spec
    return {
        "status": "ok", "version": VERSION, "uptime_s": int(time.time() - START),
        "cpu_pct": psutil.cpu_percent(interval=0.2), "ram_used_mb": round(used, 1), "ram_limit_mb": round(limit, 1),
        "ram_pct": round(100 * used / max(limit, 1), 1), "proc_rss_mb": round(psutil.Process().memory_info().rss / 2 ** 20, 1),
        "disk_free_gb": round(du.free / 2 ** 30, 2), "disk_total_gb": round(du.total / 2 ** 30, 2),
        "voices_stored": len(list(VOICES.glob("*/meta.json"))),
        "engines": {"ffmpeg": bool(shutil.which("ffmpeg")), "edge_tts": spec("edge_tts") is not None,
                    "noisereduce": spec("noisereduce") is not None, "whisper": "idle" if spec("faster_whisper") else False,
                    "translator": spec("deep_translator") is not None, "idle": heavy_idle()},
    }


# ───────── routes: voices ─────────
def slot_dir(slot):
    if not 1 <= slot <= 20:
        raise HTTPException(400, "slot must be 1..20")
    return VOICES / str(slot)


@app.get("/voices")
def list_voices():
    out = []
    for m in sorted(VOICES.glob("*/meta.json"), key=lambda p: int(p.parent.name)):
        try:
            out.append(json.loads(m.read_text()))
        except Exception:
            pass
    return {"voices": out}


@app.post("/voices/upload")
def upload_voice(slot: int = Form(...), name: str = Form("Voice"), denoise: bool = Form(False), file: UploadFile = File(...)):
    d = slot_dir(slot)
    raw = TMP / f"up_{uuid.uuid4().hex}.bin"
    with open(raw, "wb") as o:
        shutil.copyfileobj(file.file, o)
    try:
        with HEAVY:
            x = read_wav(raw)
            secs = len(x) / SR
            if secs < 30:
                raise HTTPException(400, f"Sample is {secs:.0f}s - at least 30s required")
            x = x[: SR * 180]
            if denoise:
                x = clean_audio(x)
            x = (x / max(1e-4, float(np.abs(x).max())) * 0.9).astype(np.float32)
            snr = snr_db(x)
            f0 = median_f0(x)
            d.mkdir(parents=True, exist_ok=True)
            write_wav(d / "ref.wav", x)
            meta = {"slot": slot, "name": name.strip()[:40] or f"Voice {slot}", "seconds": round(len(x) / SR, 1), "snr": round(snr, 1),
                    "accuracy": accuracy_score(len(x) / SR, snr), "denoise": bool(denoise), "gender": "f" if f0 > 165 else "m", "f0": round(f0, 1)}
            (d / "meta.json").write_text(json.dumps(meta))
            gc.collect()
            return meta
    finally:
        rm(raw)


@app.put("/voices/{slot}")
def rename_voice(slot: int, name: str = Form(...)):
    d = slot_dir(slot)
    if not (d / "meta.json").exists():
        raise HTTPException(404, "No such voice")
    meta = json.loads((d / "meta.json").read_text())
    meta["name"] = name.strip()[:40] or meta["name"]
    (d / "meta.json").write_text(json.dumps(meta))
    return meta


@app.delete("/voices/{slot}")
def delete_voice(slot: int):
    d = slot_dir(slot)
    if not d.exists():
        raise HTTPException(404, "No such voice")
    shutil.rmtree(d, ignore_errors=True)
    return {"deleted": slot}


@app.get("/voices/{slot}/audio")
def voice_audio(slot: int):
    ref = slot_dir(slot) / "ref.wav"
    if not ref.exists():
        raise HTTPException(404, "No such voice")
    return FileResponse(ref, media_type="audio/wav")


# ───────── routes: TTS ─────────
@app.post("/tts")
def tts(text: str = Form(...), voice: str = Form("preset:news"), intensity: float = Form(1.0), speed: float = Form(1.0),
        pitch: int = Form(0), master: bool = Form(True)):
    if len(text) > 5000:
        raise HTTPException(413, "Text too long (max 5000 characters)")
    prof, ref = resolve_voice(voice)
    k = float(np.clip(intensity, 0.1, 1.5)); speed = float(np.clip(speed, 0.5, 2.0)); pitch = int(np.clip(pitch, -6, 6))
    sweep(TMP, 3600)
    wd = Path(tempfile.mkdtemp(dir=TMP))
    try:
        with HEAVY:
            x = synth_text(text, prof, k, wd)
            if ref is not None:
                x = clone(x, RefVoice(ref), wd)
            if ref is not None or master:
                x = clean_audio(x, 0.5)
            raw = wd / "mix.wav"
            write_wav(raw, x)
            af, tempo = [], speed
            if pitch:
                f = 2 ** (pitch / 12.0)
                af.append(f"asetrate={SR * f:.2f},aresample={SR}")
                tempo = speed / f
            if abs(tempo - 1) > 1e-3:
                af.append(atempo(tempo))
            af.append(MASTER if master else "alimiter=limit=0.97")
            out = wd / "out.mp3"
            ff("-i", raw, "-af", ",".join(af), "-ar", 44100, "-ac", 1, "-c:a", "libmp3lame", "-q:a", 2, out)
            gc.collect()
        return FileResponse(out, media_type="audio/mpeg", filename="speech.mp3", background=BackgroundTask(shutil.rmtree, wd, ignore_errors=True))
    except BaseException:
        shutil.rmtree(wd, ignore_errors=True)
        raise


# ───────── routes: dubbing ─────────
KW = [("laugh", r"\b(ha ?ha|lol|laugh)"), ("shocked", r"(what\?!|no way|oh my god|can't believe|impossible|unbelievable|\bwow\b)"),
      ("angry", r"\b(hate|damn|stop it|shut up|angry|furious|how dare|kill)\b"), ("sad", r"\b(sorry|miss you|cry|lost|gone|alone|sad|died|dead|goodbye)\b"),
      ("whisper", r"\b(shh+|quiet|whisper|secret)\b"), ("excited", r"\b(amazing|awesome|incredible|great news|let's go|can't wait|fantastic)\b")]


def detect_emotion(text, loud):
    t = text.lower()
    for emo, pat in KW:
        if re.search(pat, t):
            return emo
    if "?!" in t or "!?" in t:
        return "shocked"
    if "!" in t:
        return "angry" if loud > 1.6 else "excited"
    if loud > 1.8:
        return "excited"
    if loud < 0.45:
        return "whisper"
    return "neutral"


def whisper_segments(wav16):
    from faster_whisper import WhisperModel
    m = WhisperModel("tiny", device="cpu", compute_type="int8", cpu_threads=2, download_root=MODELS)
    try:
        segs, _ = m.transcribe(str(wav16), language="en", beam_size=1, vad_filter=True, condition_on_previous_text=False)
        return [(float(s.start), float(s.end), s.text.strip()) for s in segs if s.text.strip()]
    finally:
        del m
        gc.collect()


def translate_bn(texts):
    from deep_translator import GoogleTranslator
    tr, out = GoogleTranslator(source="en", target="bn"), []
    for t in texts:
        for _ in range(3):
            try:
                out.append(tr.translate(t) or t)
                break
            except Exception:
                time.sleep(1)
        else:
            out.append(t)
    return out


def make_bgm(src, dst):
    """Center-channel cancellation keeps stereo-wide BGM/SFX; original lows + highs are blended back for body and air."""
    ff("-i", src, "-vn", "-filter_complex",
       "[0:a]aformat=sample_rates=44100:channel_layouts=stereo,asplit=3[a][b][c];"
       "[a]pan=stereo|c0=c0-c1|c1=c1-c0,highpass=f=40[side];[b]lowpass=f=160[low];[c]highpass=f=7000[hi];"
       "[side][low][hi]amix=inputs=3:normalize=0,alimiter=limit=0.95[o]",
       "-map", "[o]", "-c:a", "pcm_s16le", dst)


@app.post("/dub/analyze")
def dub_analyze(video: UploadFile = File(...)):
    sweep(JOBS, 3 * 3600); sweep(TMP, 3600)
    job = uuid.uuid4().hex[:12]
    jd = JOBS / job
    jd.mkdir(parents=True)
    src = jd / "in.mp4"
    with open(src, "wb") as o:
        shutil.copyfileobj(video.file, o)
    try:
        dur = probe_duration(src)
        if dur <= 0:
            raise HTTPException(400, "Cannot read that video file")
        if dur > MAX_DUB_SEC:
            raise HTTPException(413, f"Video is {dur:.0f}s; this server accepts up to {MAX_DUB_SEC}s")
        if not has_audio(src):
            raise HTTPException(400, "Video has no audio track")
        with HEAVY:
            a16 = jd / "a16.wav"
            ff("-i", src, "-vn", "-ac", 1, "-ar", 16000, "-c:a", "pcm_s16le", a16)
            raw = whisper_segments(a16)
            if not raw:
                raise HTTPException(422, "No English speech detected")
            bn = translate_bn([t for _, _, t in raw])
            audio, _ = sf.read(a16, dtype="float32")
            rms = [float(np.sqrt(np.mean(audio[int(s * 16000):max(int(e * 16000), int(s * 16000) + 1)] ** 2) + 1e-12)) for s, e, _ in raw]
            med = float(np.median(rms)) or 1e-6
            segs = [{"start": round(s, 2), "end": round(e, 2), "en": t, "bn": b, "emotion": detect_emotion(t, r / med)}
                    for (s, e, t), b, r in zip(raw, bn, rms)]
            del audio
            make_bgm(src, jd / "bgm.wav")
            gc.collect()
        (jd / "segments.json").write_text(json.dumps(segs))
        return {"job": job, "duration": round(dur, 2), "segments": segs}
    except BaseException:
        shutil.rmtree(jd, ignore_errors=True)
        raise


class SegIn(BaseModel):
    start: float
    end: float
    bn: str
    emotion: str = "neutral"


class RenderReq(BaseModel):
    job: str
    segments: list[SegIn]
    voice: str = "preset:news"
    voice_vol: float = 1.0
    bgm_vol: float = 1.0
    duck: bool = True


@app.post("/dub/render")
def dub_render(req: RenderReq):
    if not re.fullmatch(r"[0-9a-f]{12}", req.job):
        raise HTTPException(400, "bad job id")
    jd = JOBS / req.job
    src, bgm = jd / "in.mp4", jd / "bgm.wav"
    if not src.exists() or not bgm.exists():
        raise HTTPException(404, "Job expired - run Analyze again")
    prof, ref = resolve_voice(req.voice)
    vv, bv = float(np.clip(req.voice_vol, 0, 2)), float(np.clip(req.bgm_vol, 0, 2))
    wd = jd / "work"
    wd.mkdir(exist_ok=True)
    try:
        with HEAVY:
            rv = RefVoice(ref) if ref is not None else None
            dur = probe_duration(src)
            total = int((dur + 1) * SR)
            track = np.zeros(total, np.float32)
            for s in req.segments:
                text = s.bn.strip()
                if not text or s.end <= s.start:
                    continue
                slot = max(0.3, s.end - s.start)
                emo = s.emotion if s.emotion in EMO else "neutral"
                x = synth_text(f"[{emo}] {text}", prof, 1.0, wd)
                if rv is not None:
                    x = clone(x, rv, wd)
                r = (len(x) / SR) / slot
                if r > 1.05 or r < 0.85:
                    x = run_af(x, atempo(float(np.clip(r, 0.85, 1.6))), wd)
                x = x[: int((slot + 0.8) * SR)].copy()
                fade = min(len(x), int(0.05 * SR))
                if fade > 0:
                    x[-fade:] *= np.linspace(1, 0, fade, dtype=np.float32)
                off = int(s.start * SR)
                if off >= total:
                    continue
                end = min(total, off + len(x))
                track[off:end] += x[: end - off]
            m = float(np.abs(track).max())
            if m > 0.95:
                track *= 0.95 / m
            write_wav(jd / "voice.wav", track)
            del track
            gc.collect()
            fc = f"[1:a]aformat=sample_rates=44100:channel_layouts=stereo,volume={vv:.3f},asplit=2[vsc][vmix];[0:a]volume={bv:.3f}[b0];"
            if req.duck:
                fc += "[b0][vsc]sidechaincompress=threshold=0.02:ratio=9:attack=25:release=450:makeup=1[bd];"
            else:
                fc += "[vsc]anullsink;[b0]anull[bd];"
            fc += "[bd][vmix]amix=inputs=2:duration=longest:normalize=0,alimiter=limit=0.95[m]"
            ff("-i", bgm, "-i", jd / "voice.wav", "-filter_complex", fc, "-map", "[m]", "-c:a", "pcm_s16le", jd / "mix.wav")
            vopts = ["-c:v", "copy"] if probe_vcodec(src) == "h264" else ["-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p"]
            out = jd / "dub.mp4"
            ff("-i", src, "-i", jd / "mix.wav", "-map", "0:v:0", "-map", "1:a:0", *vopts, "-c:a", "aac", "-b:a", "192k",
               "-movflags", "+faststart", "-shortest", out)
        return FileResponse(out, media_type="video/mp4", filename="dub.mp4",
                            background=BackgroundTask(shutil.rmtree, wd, ignore_errors=True))
    except BaseException:
        shutil.rmtree(wd, ignore_errors=True)
        raise
