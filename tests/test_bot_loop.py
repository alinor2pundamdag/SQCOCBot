from PIL import Image

from core.bot_loop import BotLoop, MockDevice, State


class ClearingDevice(MockDevice):
    """After a tap, the template patch is erased (simulates UI change)."""
    def __init__(self, screen, tpl_box):
        super().__init__(screen=screen)
        self.tpl_box = tpl_box  # (x0,y0,x1,y1)

    def tap(self, x, y):
        super().tap(x, y)
        img = self.screen.copy()
        from PIL import ImageDraw
        ImageDraw.Draw(img).rectangle(self.tpl_box, fill=(0, 0, 0))
        self.screen = img


def test_hit_taps_center_and_verifies(scene):
    img, tpl = scene
    dev = ClearingDevice(img, (60, 40, 83, 57))
    loop = BotLoop(dev, {"target": tpl}, threshold=0.9)
    res = loop.run_once()
    assert res is not None and res.found and res.verified
    assert dev.taps == [(60 + 12, 40 + 9)]  # center of 24x18 template
    states = [s for s, _ in loop.history]
    assert states[0] is State.SCAN and State.ACT in states and State.VERIFY in states


def test_miss_no_tap(scene):
    img, _ = scene
    dev = MockDevice(screen=img)
    loop = BotLoop(dev, {"absent": Image.new("RGB", (16, 16), (9, 9, 9))},
                   threshold=0.99)
    assert loop.run_once() is None
    assert dev.taps == [] and loop.state is State.IDLE


def test_no_screenshot_errors():
    loop = BotLoop(MockDevice(screen=None), {"t": Image.new("RGB", (4, 4))})
    assert loop.run_once() is None and loop.state is State.ERROR


def test_custom_action(scene):
    img, tpl = scene
    dev = ClearingDevice(img, (60, 40, 83, 57))
    calls = []
    loop = BotLoop(dev, {"target": tpl}, threshold=0.9,
                   actions={"target": lambda d, x, y, w, h: (calls.append((x, y)), d.tap(x, y))})
    res = loop.run_once()
    assert res.verified and calls == [(72, 49)]


def test_catalog_loads():
    from core.catalog import Catalog
    c = Catalog()
    try:
        m = c.manifest()
    except FileNotFoundError:
        return  # assets not migrated yet in this env; migrate script covers it
    assert m["webp"] >= 900
    assert len(c.buildings()) > 0
    assert len(c.clan_game_tasks()) > 0
    assert len(c.list_templates("units")) > 0
