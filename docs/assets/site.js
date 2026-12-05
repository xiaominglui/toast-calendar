const languageMenu = document.querySelector('.languages');
const languageLinks = [...languageMenu.querySelectorAll('[data-locale]')];
const locales = new Map(languageLinks.map(link => [link.dataset.locale, link.href]));
const languageKey = 'toast-calendar-site-language';

function rememberLanguage(locale) {
  try { localStorage.setItem(languageKey, locale); } catch {}
}

function matchBrowserLanguage(tag) {
  const parts = tag.toLowerCase().split('-');
  if (parts[0] === 'zh') {
    if (parts.includes('hant')) return 'zh-Hant';
    if (parts.includes('hans')) return 'zh-Hans';
    return parts.some(part => ['tw', 'hk', 'mo'].includes(part)) ? 'zh-Hant' : 'zh-Hans';
  }
  return locales.has(parts[0]) ? parts[0] : null;
}

for (const link of languageLinks) {
  link.addEventListener('click', () => rememberLanguage(link.dataset.locale));
}

languageMenu.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && languageMenu.open) {
    languageMenu.open = false;
    languageMenu.querySelector('summary').focus();
  }
});

if (document.body.dataset.home === 'true') {
  const requested = new URLSearchParams(location.search).get('lang');
  let saved;
  try { saved = localStorage.getItem(languageKey); } catch {}
  const language = [requested, saved, ...navigator.languages.map(matchBrowserLanguage)]
    .find(locale => locales.has(locale));
  if (locales.has(requested)) rememberLanguage(requested);
  if (language && language !== document.documentElement.lang) {
    location.replace(locales.get(language) + location.hash);
  }
}

const workflow = document.querySelector('[data-workflow]');
const stage = document.querySelector('.workflow-stage');
const screen = document.querySelector('#workflow-screen');
const caption = document.querySelector('#workflow-caption');

if (workflow && stage && screen && caption) {
  const buttons = Array.from(workflow.querySelectorAll('button[data-screen]'));
  workflow.addEventListener('click', (event) => {
    const selected = event.target.closest('button[data-screen]');
    if (!selected || !workflow.contains(selected)) return;
    const view = selected.dataset.screen;
    const opening = selected.getAttribute('aria-expanded') === 'false';

    for (const button of buttons) {
      const active = opening && button === selected;
      button.setAttribute('aria-expanded', String(active));
      document.getElementById(button.getAttribute('aria-controls')).hidden = !active;
    }
    if (!opening) return;
    stage.dataset.stage = view;
    screen.src = `${document.body.dataset.siteRoot}assets/${view}.webp`;
    screen.alt = selected.dataset.alt;
    caption.textContent = selected.dataset.caption;
  });
}
