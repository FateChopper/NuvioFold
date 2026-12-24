"""Makes the Windows, macOS and small Linux icons from pack/icons/icon.png. Needs Pillow."""
from pathlib import Path

from PIL import Image

folder = Path(__file__).parent.parent / "pack/icons"
icon = Image.open(folder / "icon.png").convert("RGBA")
icon.resize((256, 256), Image.LANCZOS).save(folder / "icon-256.png")
icon.save(folder / "icon.icns")
# Windows shows these small, so they lose the margin.
tight = icon.crop((72, 72, 952, 952)).resize((256, 256), Image.LANCZOS)
tight.save(folder / "icon.ico", sizes=[(n, n) for n in (16, 20, 24, 32, 40, 48, 64, 128, 256)])
