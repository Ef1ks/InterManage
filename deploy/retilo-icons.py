"""Ikony programów sklepu z logo retilo (frontend/public/app-icon-512.png): python deploy/retilo-icons.py (Pillow).

- retilo.ico: RetiloDo.exe (odtwarzacz makr), ciemny kafelek jak ikona aplikacji,
- aretilo.ico: ARetilo.exe (agent), ten sam znak w jasnej wersji, żeby przy zegarze i w Eksploratorze odróżniał się
  od RetiloDo,
- agent/src/tray-base.png: jasne logo bez kropki; agent rysuje kropkę w kolorze stanu,
- deploy/ikony/*.png: ikony 256 px do wgrania w „Do pobrania” (Ikona pozycji), w tym RetiloDesk (AnyDesk pod naszą
  nazwą): czerwony kafelek z białym znakiem, także do ustawienia logo klienta w portalu AnyDesk.
"""
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "frontend" / "public" / "app-icon-512.png"
SIZES = [(16, 16), (20, 20), (24, 24), (32, 32), (40, 40), (48, 48), (64, 64), (256, 256)]
DARK = (17, 19, 21)
LIGHT = (246, 247, 248)
RED = (214, 40, 57)
BRAND = (199, 30, 46)
# Kropka logo na obrazie 512 px (środek i promień, z zapasem na wygładzenie krawędzi).
DOT = (337.5, 335.5, 40)


def light(logo):
    """Jasna wersja: tło jasne, litera i kreska ciemne, kropka czerwona; przezroczyste rogi zostają."""
    out = Image.new("RGBA", logo.size)
    source = logo.load()
    target = out.load()
    for y in range(logo.height):
        for x in range(logo.width):
            r, g, b, a = source[x, y]
            # Udział czerwieni (kropka) i jasności (litera, kreska) w pikselu, z wygładzonymi krawędziami.
            red = max(0.0, min(1.0, (r - g) / (RED[0] - RED[1])))
            bright = max(0.0, min(1.0, (min(r, g, b) - DARK[0]) / (255 - DARK[0])))
            glyph = (1 - red) * bright
            base = tuple(LIGHT[i] + (DARK[i] - LIGHT[i]) * glyph for i in range(3))
            color = tuple(round(base[i] + (RED[i] - base[i]) * red) for i in range(3))
            target[x, y] = (*color, a)
    return out


def brand(logo):
    """RetiloDesk: kafelek w czerwieni marki, litera, kreska i kropka białe."""
    out = Image.new("RGBA", logo.size)
    source = logo.load()
    target = out.load()
    for y in range(logo.height):
        for x in range(logo.width):
            r, g, b, a = source[x, y]
            red = max(0.0, min(1.0, (r - g) / (RED[0] - RED[1])))
            bright = max(0.0, min(1.0, (min(r, g, b) - DARK[0]) / (255 - DARK[0])))
            mark = max(red, bright)
            target[x, y] = (*(round(BRAND[i] + (255 - BRAND[i]) * mark) for i in range(3)), a)
    return out


def without_dot(logo, background):
    image = logo.copy()
    x, y, r = DOT
    ImageDraw.Draw(image).ellipse((x - r, y - r, x + r, y + r), fill=(*background, 255))
    return image


def main():
    dark = Image.open(SOURCE).convert("RGBA")
    bright = light(dark)
    dark.save(ROOT / "retilo.ico", sizes=SIZES)
    bright.save(ROOT / "aretilo.ico", sizes=SIZES)
    without_dot(bright, LIGHT).resize((64, 64), Image.LANCZOS).save(ROOT / "agent" / "src" / "tray-base.png")
    icons = ROOT / "deploy" / "ikony"
    icons.mkdir(exist_ok=True)
    dark.resize((256, 256), Image.LANCZOS).save(icons / "retilodo.png")
    bright.resize((256, 256), Image.LANCZOS).save(icons / "aretilo.png")
    desk = brand(dark)
    desk.resize((256, 256), Image.LANCZOS).save(icons / "retilodesk.png")
    desk.save(icons / "retilodesk.ico", sizes=SIZES)


if __name__ == "__main__":
    main()
