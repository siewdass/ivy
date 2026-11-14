"""Router Needle 2 sobre las 18 frases de eval.py. Llamada vacía = escalar a la nube."""

import importlib.util
import time
from pathlib import Path

import needle

ROOT = Path(__file__).parent.parent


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

    router = needle.Needle(tools=[open_app, flashlight, take_photo], stateless=True, generation=2)
    ok = 0
    times = []
    for text, tool, name in ev.CASES:
        t0 = time.time()
        result = router.complete(text)
        times.append((time.time() - t0) * 1000)
        calls = result.get("function_calls") or []
        got = calls[0] if calls else None
        routed = got["name"] if got else "cloud"
        good = routed == tool
        if good and name and str(got["arguments"].get("name", "")).lower() != name:
            good = False
        ok += good
        print(f"{'ok ' if good else 'FAIL'} {text[:42]:<43} {routed:<11} "
              f"{str(got['arguments'] if got else {}):<30} {times[-1]:.0f} ms")
    print(f"\n{ok}/{len(ev.CASES)}  media {sum(times) / len(times):.0f} ms")


if __name__ == "__main__":
    main()
