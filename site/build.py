"""Build the four static GitHub Pages locales with Python 3."""
import csv
import re
from html import escape
from pathlib import Path

SITE = Path(__file__).resolve().parent
DOCS = SITE.parent / "docs"
ORIGIN = "https://xiaominglui.github.io/toast-calendar/"
LOCALES = {
    "zh-Hans": ("", "简体中文", "zh_CN"),
    "zh-Hant": ("zh-hant/", "繁體中文", "zh_TW"),
    "en": ("en/", "English", "en_US"),
    "ja": ("ja/", "日本語", "ja_JP"),
}
TOKEN = re.compile(r"\{\{(\w+)\}\}")

with (SITE / "copy.tsv").open(encoding="utf-8", newline="") as source:
    rows = list(csv.reader(source, delimiter="\t"))
    if len({row[0] for row in rows}) != len(rows) or any(
        len(row) != len(LOCALES) + 1 or not all(row) for row in rows
    ):
        raise ValueError("Each copy key must have one value per locale")
    copy = {row[0]: dict(zip(LOCALES, row[1:])) for row in rows}

template = (SITE / "index.template.html").read_text(encoding="utf-8")
alternates = [
    f'  <link rel="alternate" hreflang="{locale}" href="{ORIGIN}{path}">'
    for locale, (path, _, _) in LOCALES.items()
]
alternates.append(f'  <link rel="alternate" hreflang="x-default" href="{ORIGIN}">')

for locale, (path, label, og_locale) in LOCALES.items():
    root = "../" if path else "./"
    language_links = []
    for code, (target, name, _) in LOCALES.items():
        url = root + (target or "?lang=zh-Hans")
        current = ' aria-current="page"' if code == locale else ""
        language_links.append(
            f'<a href="{url}" hreflang="{code}" lang="{code}" '
            f'data-locale="{code}"{current}>{escape(name)}</a>'
        )
    values = {key: escape(translations[locale], quote=True) for key, translations in copy.items()}
    values.update(
        locale=locale, canonical=ORIGIN + path, ogLocale=og_locale,
        root=root, homePage=str(not path).lower(),
        activeLanguage=escape(label), alternates="\n".join(alternates),
        languageLinks="\n".join(language_links),
        brandSubtitle="<small>Toast Calendar</small>" if locale != "en" else "",
    )
    output = DOCS / path / "index.html"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(TOKEN.sub(lambda token: values[token[1]], template), encoding="utf-8")
    print(output.relative_to(DOCS))
