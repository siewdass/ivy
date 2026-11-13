"""Builds the bilingual (ES/EN) routing dataset for FunctionGemma 270M.

Each example: user command -> one compact JSON object. Adding a new device action
means adding it to ACTIONS and to the template lists below.
"""

import json
import random
from pathlib import Path

random.seed(7)

APPS = [
    "whatsapp", "instagram", "calculadora", "camara", "ajustes", "fotos", "spotify",
    "maps", "maps", "chrome", "gmail", "youtube", "tiktok", "telegram", "reloj",
    "calendario", "notas", "uber", "banco", "musica", "correo", "contactos",
    "play store", "galeria", "drive", "netflix", "zoom", "whatsapp business",
]

APPS_EN = [
    "whatsapp", "instagram", "calculator", "camera", "settings", "photos", "spotify",
    "maps", "chrome", "gmail", "youtube", "tiktok", "telegram", "clock", "calendar",
    "notes", "uber", "bank", "music", "mail", "contacts", "play store", "gallery",
    "drive", "netflix", "zoom",
]

OPEN_ES = [
    "abre {}", "abreme {}", "abrir {}", "abre la app de {}", "abre la aplicación {}",
    "lanza {}", "inicia {}", "abre el {}", "quiero abrir {}", "me abres {}",
    "oye nexus abre {}", "por favor abre {}", "abreme la aplicación de {}",
    "entra a {}", "abré {}", "abreme el {}.", "abrir la app {}", "carga {}",
]

OPEN_EN = [
    "open {}", "launch {}", "start {}", "open the {} app", "hey nexus open {}",
    "please open {}", "can you open {}", "bring up {}", "go to {}",
    "open {} please", "I need {}", "pull up the {} app",
]

FLASH_ON_ES = [
    "prende la linterna", "enciende la linterna", "activa la linterna", "linterna",
    "pon la linterna", "necesito la linterna", "prende el flash", "enciende el flash",
    "oye nexus prende la linterna", "ilumina", "alumbra", "prende la luz",
]

FLASH_OFF_ES = [
    "apaga la linterna", "desactiva la linterna", "quita la linterna", "apaga el flash",
    "ya no necesito la linterna", "apaga la luz", "quita el flash",
]

FLASH_ON_EN = ["turn on the flashlight", "flashlight on", "turn on the torch", "light it up"]
FLASH_OFF_EN = ["turn off the flashlight", "flashlight off", "turn off the torch"]

PHOTO_ES = [
    "toma una foto", "saca una foto", "haz una foto", "tomate una foto", "toma una selfie",
    "saca una selfie", "abre la camara y toma una foto", "quiero tomar una foto",
    "toma una foto por favor", "fotografía esto", "toma una foto con la camara",
]

PHOTO_EN = ["take a photo", "take a picture", "snap a photo", "take a selfie", "capture a photo"]

CLOUD_ES = [
    "envía un mensaje a {} diciendo que ya voy",
    "manda un whatsapp a {} que estoy llegando",
    "escribe a {} que llegó tarde",
    "llama a {}",
    "qué hora es",
    "qué tiempo hace en {}",
    "pon una alarma a las {}",
    "recuérdame comprar leche a las {}",
    "cuánto es {} por {}",
    "quién ganó el partido",
    "pon música de {}",
    "sube el volumen",
    "baja el brillo",
    "pon el teléfono en silencio",
    "activa el modo avión",
    "conéctate al wifi",
    "apaga el bluetooth",
    "responde el último mensaje",
    "qué notificaciones tengo",
    "lee mis mensajes",
    "mándale a {} la ubicación",
    "busca en internet {}",
    "busca vuelos a {}",
    "pide un uber a {}",
    "cuánto gasté este mes",
    "cómo se dice {} en inglés",
    "traduce esto al inglés",
    "resume los correos de hoy",
    "cuánta batería me queda",
    "abre la puerta del garaje",
    "compré pan",
]

CLOUD_EN = [
    "send a message to {} saying I'm on my way",
    "text {} that I'm late",
    "call {}",
    "what time is it",
    "what's the weather in {}",
    "set an alarm for {}",
    "remind me to buy milk at {}",
    "what's {} times {}",
    "who won the game",
    "play music by {}",
    "turn up the volume",
    "lower the brightness",
    "put the phone on silent",
    "turn on airplane mode",
    "turn off bluetooth",
    "reply to the last message",
    "what notifications do I have",
    "read my messages",
    "share my location with {}",
    "search the web for {}",
    "find flights to {}",
    "order an uber to {}",
    "how much did I spend this month",
    "how do you say {} in spanish",
    "translate this to spanish",
    "summarize today's emails",
    "how much battery do I have",
    "open the garage door",
    "I bought bread",
]

NAMES_ES = ["Amelia", "Mamá", "Juan", "el grupo de trabajo", "Sofía", "mi hermano"]
NAMES_EN = ["Amelia", "mom", "John", "the work group", "Sophia", "my brother"]

SYSTEM = (
    "Eres el router de un launcher de Android. Responde con un solo objeto JSON "
    "compacto y nada más. Herramientas: open_app (abre una app instalada), "
    "flashlight (enciende o apaga la linterna), take_photo (toma una foto), "
    "cloud (todo lo demás: mensajes, llamadas, preguntas, internet, ajustes)."
    " / You are an Android launcher router. Reply with one compact JSON object only."
)

PREFIXES = ["", "", "", "oye nexus ", "nexus ", "hey nexus ", "por favor ", "please "]


def j(tool, args):
    return json.dumps({"tool": tool, "args": args}, separators=(",", ":"), ensure_ascii=False)


def pick(templates):
    return random.choice(templates)


def fill(templates, pool, value_pool=("7", "7pm", "las 8", "noon")):
    template = pick(templates)
    if "{}" not in template:
        return template
    timed = "a las" in template or " at " in template
    return template.format(random.choice(value_pool) if timed else random.choice(pool))


def examples():
    rows = []
    for _ in range(700):
        app = random.choice(APPS)
        rows.append((pick(OPEN_ES).format(app), j("open_app", {"name": app})))
    for _ in range(700):
        app = random.choice(APPS_EN)
        rows.append((pick(OPEN_EN).format(app), j("open_app", {"name": app})))
    for _ in range(300):
        rows.append((pick(FLASH_ON_ES), j("flashlight", {"on": True})))
        rows.append((pick(FLASH_OFF_ES), j("flashlight", {"on": False})))
    for _ in range(300):
        rows.append((pick(FLASH_ON_EN), j("flashlight", {"on": True})))
        rows.append((pick(FLASH_OFF_EN), j("flashlight", {"on": False})))
    for _ in range(400):
        rows.append((pick(PHOTO_ES), j("take_photo", {})))
    for _ in range(400):
        rows.append((pick(PHOTO_EN), j("take_photo", {})))

    cloud_es = [t for t in CLOUD_ES if "{}" not in t]
    cloud_es_f = [t for t in CLOUD_ES if t.count("{}") == 1]
    cloud_en = [t for t in CLOUD_EN if "{}" not in t]
    cloud_en_f = [t for t in CLOUD_EN if t.count("{}") == 1]
    for _ in range(700):
        text = pick(cloud_es) if random.random() < 0.5 else fill(cloud_es_f, NAMES_ES)
        rows.append((text, j("cloud", {"request": text})))
    for _ in range(700):
        text = pick(cloud_en) if random.random() < 0.5 else fill(cloud_en_f, NAMES_EN)
        rows.append((text, j("cloud", {"request": text})))

    out = []
    for text, completion in rows:
        if not text.lower().startswith(("oye nexus", "hey nexus", "nexus ")):
            text = random.choice(PREFIXES) + text
        out.append({
            "messages": [
                {"role": "developer", "content": SYSTEM},
                {"role": "user", "content": text[0].upper() + text[1:]},
            ],
            "completion": completion,
        })
    random.shuffle(out)
    return out


def main():
    rows = examples()
    target = Path(__file__).parent / "dataset.jsonl"
    with target.open("w", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
    tools = {}
    for row in rows:
        tools[json.loads(row["completion"])["tool"]] = tools.get(json.loads(row["completion"])["tool"], 0) + 1
    print(f"{len(rows)} rows -> {target}")
    print(tools)


if __name__ == "__main__":
    main()
