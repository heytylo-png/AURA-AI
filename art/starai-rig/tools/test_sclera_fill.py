"""Synthetic regression checks for the hidden-sclera repair.
Run: python art/starai-rig/tools/test_sclera_fill.py
"""
import unittest
import numpy as np
from puppet import repair_hidden_sclera, gaze_sclera


class TestSclera(unittest.TestCase):
    def test_repair(self):
        y, x = np.mgrid[:31, :51]
        a = (((x-25)/23)**2 + ((y-15)/13)**2 <= 1).astype(np.float32)
        iris = (((x-25)/9)**2 + ((y-15)/11)**2 <= 1).astype(np.float32)
        expected = np.stack([200+y, 194+y, 190+y], axis=-1).astype(np.float32)
        rgb = expected.copy()
        hidden = (a > 0) & (iris > 0)
        rgb[hidden] = [255, 255, 255]
        rgb[a == 0] = [0, 0, 0]
        repaired = repair_hidden_sclera(rgb, a, iris)
        np.testing.assert_array_equal(repaired[~hidden], rgb[~hidden])
        self.assertLess(np.abs(repaired[hidden] - expected[hidden]).mean(), 3)
        self.assertTrue(np.isfinite(repaired).all())
        self.assertIs(gaze_sclera(rgb, repaired, 0, 0), rgb)
        np.testing.assert_array_equal(gaze_sclera(rgb, repaired, 3.2, 0), repaired)
        np.testing.assert_allclose(gaze_sclera(rgb, repaired, 0.5, 0), (rgb + repaired)*0.5)

    def test_no_donors(self):
        rgb = np.zeros((5, 5, 3), np.float32)
        a = np.ones((5, 5), np.float32)
        np.testing.assert_array_equal(repair_hidden_sclera(rgb, a, a), rgb)


if __name__ == "__main__":
    unittest.main()
