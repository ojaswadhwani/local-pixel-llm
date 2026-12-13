import unittest

from slug import slug


class SlugTest(unittest.TestCase):
    def test_lowercases_words(self):
        self.assertEqual(slug("Hello World"), "hello-world")

    def test_collapses_whitespace(self):
        self.assertEqual(slug("  Hello\t  WORLD  "), "hello-world")
