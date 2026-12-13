"""The generated files match tokens.json, and text stays readable on glass wherever the backdrop glows."""
import sys
import unittest
from itertools import combinations
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import generate  # noqa: E402

TOKENS = generate.load()
THEMES = ("dark", "light")
AA = 4.5


def over(top, under):
    """An opaque (r, g, b): `top` (r, g, b, a) laid over opaque `under`."""
    *rgb, a = top
    return tuple(t * a + u * (1 - a) for t, u in zip(rgb, under))


def luminance(rgb):
    r, g, b = (c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in (v / 255 for v in rgb))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    hi, lo = sorted((luminance(a), luminance(b)), reverse=True)
    return (hi + 0.05) / (lo + 0.05)


class TokensTest(unittest.TestCase):
    def colour(self, theme, name):
        return generate.parse(TOKENS[theme][name])

    def backdrops(self, theme):
        """The plain background, and it under every set of overlapping glows at full strength."""
        glows = [self.colour(theme, f"glow-{i}") for i in (1, 2, 3)]
        for n in range(4):
            for some in combinations(glows, n):
                under = self.colour(theme, "bg")[:3]
                for glow in some:
                    under = over(glow, under)
                yield under

    def assert_readable(self, theme, names, layers):
        for backdrop in self.backdrops(theme):
            under = backdrop
            for layer in layers:
                under = over(self.colour(theme, layer), under)
            for name in names:
                ratio = contrast(self.colour(theme, name)[:3], under)
                self.assertGreaterEqual(ratio, AA, f"{theme}: {name} on {layers or 'backdrop'} {ratio:.2f}")

    def test_generated_files_are_current(self):
        self.assertEqual(generate.stale(), [])

    def test_themes_have_the_same_names(self):
        self.assertEqual(list(TOKENS["dark"]), list(TOKENS["light"]))

    def test_text_is_readable_on_the_backdrop_and_on_glass(self):
        names = ("text", "muted", "primary", "error")
        for theme in THEMES:
            with self.subTest(theme):
                self.assert_readable(theme, names[:3], [])
                self.assert_readable(theme, ["text", "on-primary-container"], ["glass-raised"])
                self.assert_readable(theme, names, ["glass"])
                self.assert_readable(theme, names, ["glass", "glass-sheen"])
                self.assert_readable(theme, names, ["glass", "glass-raised"])
                self.assert_readable(theme, names, ["glass", "glass-sheen", "glass-raised"])

    def test_solid_pairs_are_readable(self):
        pairs = [("text", "surface"), ("muted", "surface"), ("on-primary", "primary"),
                 ("on-primary-container", "primary-container"), ("on-error-container", "error-container")]
        for theme in THEMES:
            for fg, bg in pairs:
                with self.subTest(theme, fg=fg):
                    self.assertGreaterEqual(contrast(self.colour(theme, fg)[:3], self.colour(theme, bg)[:3]), AA)


if __name__ == "__main__":
    unittest.main()
