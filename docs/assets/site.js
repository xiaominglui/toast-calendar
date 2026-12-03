const workflow = document.querySelector('[data-workflow]');
const stage = document.querySelector('.workflow-stage');
const screen = document.querySelector('#workflow-screen');
const caption = document.querySelector('#workflow-caption');

const previews = {
  board: {
    caption: '周末野餐示例 · 看板',
    alt: '周末野餐的准备清单，三个子订单中已有两项完成',
  },
  calendar: {
    caption: '周末野餐示例 · 日历',
    alt: '日历中买水果、准备周末野餐和读书分别安排在不同时间段',
  },
  done: {
    caption: '周末野餐示例 · 出炉',
    alt: '周末野餐的三个子订单全部勾选，屏幕上显示吐司出炉',
  },
};

if (workflow && stage && screen && caption) {
  const buttons = Array.from(workflow.querySelectorAll('button[data-screen]'));
  workflow.addEventListener('click', (event) => {
    const selected = event.target.closest('button[data-screen]');
    if (!selected || !workflow.contains(selected)) return;
    const view = selected.dataset.screen;
    const preview = previews[view];
    if (!preview) return;
    const opening = selected.getAttribute('aria-expanded') === 'false';

    for (const button of buttons) {
      const active = opening && button === selected;
      button.setAttribute('aria-expanded', String(active));
      document.getElementById(button.getAttribute('aria-controls')).hidden = !active;
    }
    if (!opening) return;
    stage.dataset.stage = view;
    screen.src = `assets/${view}.webp`;
    screen.alt = preview.alt;
    caption.textContent = preview.caption;
  });
}
