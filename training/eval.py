"""Scores the GGUF router against 18 hand-written commands (ES + EN mixed)."""

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).parent.parent
SYS = (
    "Eres el router de un launcher de Android. Responde con un solo objeto JSON "
    "compacto y nada más. Herramientas: open_app (abre una app instalada), "
    "flashlight (enciende o apaga la linterna), take_photo (toma una foto), "
    "cloud (todo lo demás: mensajes, llamadas, preguntas, internet, ajustes)."
    " / You are an Android launcher router. Reply with one compact JSON object only."
)

CASES = [
    ("abre whatsapp", "open_app", "whatsapp"),
    ("Necesito la calculadora", "open_app", "calculadora"),
    ("open the camera app", "open_app", "camera"),
    ("oye nexus lanza spotify", "open_app", "spotify"),
    ("quiero ver mis fotos", "open_app", "fotos"),
    ("can you open settings please", "open_app", "settings"),
    ("prende la linterna", "flashlight", None),
    ("turn off the flashlight", "flashlight", None),
    ("quita el flash", "flashlight", None),
    ("saca una foto", "take_photo", None),
    ("take a selfie", "take_photo", None),
    ("envía un mensaje a Amelia diciendo que ya voy", "cloud", None),
    ("mándale un whatsapp a Juan que llegó tarde", "cloud", None),
    ("what's the weather in Madrid", "cloud", None),
    ("pon una alarma a las 7", "cloud", None),
    ("resume mis notificaciones", "cloud", None),
    ("dile a mi hermano que voy tarde por el tráfico", "cloud", None),
    ("cómo se dice gracias en inglés", "cloud", None),
]


def run(model, text):
    prompt = (
        f"<bos><start_of_turn>developer\n{SYS}<end_of_turn>\n"
        f"<start_of_turn>user\n{text}<end_of_turn>\n<start_of_turn>model\n"
    )
    tmp = Path("/tmp/eval_prompt.txt")
    tmp.write_text(prompt, encoding="utf-8")
    out = subprocess.run(
        [
            "llama-cli", "-m", model, "-f", str(tmp), "-st",
            "--grammar-file", str(ROOT / "app" / "src" / "main" / "assets" / "router.gbnf"),
            "-n", "48", "--temp", "0",
        ],
        capture_output=True, text=True,
    ).stdout
    match = re.search(r'\{"tool".*\}', out)
    if not match:
        return None
    try:
        return json.loads(match.group(0))
    except json.JSONDecodeError:
        return None


def main():
    model = sys.argv[1] if len(sys.argv) > 1 else str(ROOT / "models" / "router-q8.gguf")
    ok = 0
    for text, tool, name in CASES:
        got = run(model, text)
        good = got is not None and got.get("tool") == tool
        if good and name and got["args"].get("name", "").lower() != name:
            good = False
        ok += good
        print(f"{'ok ' if good else 'FAIL'} {text[:44]:<45} {got}")
    print(f"\n{ok}/{len(CASES)}")


if __name__ == "__main__":
    main()
