"""Prueba de voz: texto -> TTS del Mac -> Whistle (STT) -> Needle 2 (router).

Mide el embudo completo y separa los fallos del STT de los del router.
Requiere macOS (`say` y `afconvert`) y los paquetes legacy needle/cactus-needle<4.
"""

import importlib.util
import os
import subprocess
import time
from pathlib import Path

import cactus
import needle

ROOT = Path(__file__).parent.parent
# AUDIO_DIR permite apuntar a grabaciones reales (00.wav .. 17.wav) en vez del TTS
OUT = Path(os.environ.get("AUDIO_DIR", "/tmp/ivy-voice-eval"))

# un idioma por caso, en el mismo orden que eval.py
LANGS = ["es", "es", "en", "es", "es", "en", "es", "en", "es",
         "es", "en", "es", "es", "en", "es", "es", "es", "es"]
VOICES = {"es": "Monica", "en": "Samantha"}


def synth(text: str, lang: str, path: Path) -> None:
    aiff = path.with_suffix(".aiff")
    subprocess.run(["say", "-v", VOICES[lang], "-o", str(aiff), text], check=True)
    subprocess.run(["afconvert", "-f", "WAVE", "-d", "LEI16@16000", "-c", "1", str(aiff), str(path)], check=True)


@needle.tool
def open_app(name: str):
    "Open an installed Android app by name."


@needle.tool
def flashlight(on: bool):
    "Turn the phone flashlight on or off."


@needle.tool
def take_photo():
    "Take a photo with the camera."


def main() -> None:
    spec = importlib.util.spec_from_file_location("ev", str(ROOT / "training" / "eval.py"))
    ev = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(ev)

    OUT.mkdir(parents=True, exist_ok=True)
    router = needle.Needle(tools=[open_app, flashlight, take_photo], stateless=True, generation=2)

    exact_text = stt_ok = route_ok = 0
    times = []
    for i, ((text, tool, name), lang) in enumerate(zip(ev.CASES, LANGS)):
        wav = OUT / f"{i:02d}.wav"
        if not wav.exists():
            synth(text, lang, wav)

        # auto = deja que Whistle detecte; oracle = le dice el idioma real (techo del router)
        mode = os.environ.get("LANG_MODE", "auto")
        spoken = None if mode == "auto" else lang
        t0 = time.time()
        # el motor nuevo (cactus) trae Whistle; el router sigue en el paquete legacy
        heard = cactus.transcribe(str(wav), language=spoken)
        ms_stt = (time.time() - t0) * 1000
        t0 = time.time()
        result = router.complete(heard["text"])
        ms_route = (time.time() - t0) * 1000
        times.append((ms_stt, ms_route))

        calls = result.get("function_calls") or []
        got = calls[0] if calls else None
        routed = got["name"] if got else "cloud"
        good = routed == tool
        if good and name and str(got["arguments"].get("name", "")).lower() != name:
            good = False
        route_ok += good
        stt_ok += heard["text"].lower().strip() == text.lower().strip()
        exact_text += 1

        print(
            f"{'ok ' if good else 'FAIL'} [{lang}/{heard['language']}]"
            f" {text[:34]:<35} "
            f"oido='{heard['text'][:44]}' -> {routed:<11} "
            f"{str(got['arguments'] if got else {}):<26} stt {ms_stt:.0f}ms route {ms_route:.0f}ms"
        )

    n = len(ev.CASES)
    print(f"\ntranscripcion exacta {stt_ok}/{n} · ruta correcta {route_ok}/{n}")
    print(f"stt media {sum(t[0] for t in times) / n:.0f} ms · ruta media {sum(t[1] for t in times) / n:.0f} ms")


if __name__ == "__main__":
    main()
