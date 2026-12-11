import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import numpy as np
import pytest
from PIL import Image, ImageDraw


def make_scene():
    """Synthetic 200x160 scene with a distinctive 24x18 patch at (60,40)."""
    rng = np.random.default_rng(42)
    base = rng.integers(0, 60, size=(160, 200), dtype=np.uint8)
    img = Image.fromarray(base, "L").convert("RGB")
    d = ImageDraw.Draw(img)
    d.rectangle([60, 40, 83, 57], fill=(255, 0, 0))
    d.rectangle([64, 44, 79, 53], fill=(0, 255, 0))
    d.ellipse([68, 47, 75, 52], fill=(0, 0, 255))
    tpl = img.crop((60, 40, 84, 58))
    return img, tpl


@pytest.fixture()
def scene():
    return make_scene()
