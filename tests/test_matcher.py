import numpy as np
import pytest
from PIL import Image

from core.matcher import find_template, find_template_detailed, to_gray


def test_exact_match(scene):
    img, tpl = scene
    found, x, y, score = find_template(img, tpl, threshold=0.9)
    assert found and (x, y) == (60, 40) and score > 0.99


def test_not_found(scene):
    img, _ = scene
    other = Image.new("RGB", (20, 20), (10, 200, 30))
    found, x, y, score = find_template(img, other, threshold=0.95)
    assert not found and x == -1 and y == -1


def test_roi(scene):
    img, tpl = scene
    found, x, y, _ = find_template(img, tpl, threshold=0.9, roi=(50, 30, 100, 80))
    assert found and (x, y) == (60, 40)
    found2, *_ = find_template(img, tpl, threshold=0.9, roi=(0, 0, 50, 30))
    assert not found2


def test_multiscale(scene):
    img, tpl = scene
    big = tpl.resize((48, 36))
    found, x, y, score = find_template(img, big, threshold=0.7, scales=(1.0, 0.5))
    assert found and (x, y) == (60, 40)


def test_array_inputs(scene):
    img, tpl = scene
    found, x, y, _ = find_template(np.asarray(img), np.asarray(tpl), threshold=0.9)
    assert found and (x, y) == (60, 40)


def test_template_larger_than_screen(scene):
    img, _ = scene
    big = Image.new("RGB", (500, 500), (1, 2, 3))
    found, x, y, score = find_template(img, big, threshold=0.5)
    assert not found and x == -1


def test_detailed_tracks_best_scale(scene):
    img, tpl = scene
    big = tpl.resize((48, 36))
    m = find_template_detailed(img, big, threshold=0.7, scales=(1.0, 0.5))
    assert m.found and (m.x, m.y) == (60, 40) and m.scale == 0.5


def test_to_gray_shapes():
    a = np.zeros((10, 12, 4), dtype=np.uint8)
    assert to_gray(a).shape == (10, 12)
    assert to_gray(np.zeros((5, 5), dtype=np.uint8)).shape == (5, 5)
