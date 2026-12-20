const dial = document.querySelector('.demo');
const display = document.querySelector('#time');
const toggle = document.querySelector('#toggle');
const presets = [...document.querySelectorAll('[data-minutes]')];
const progress = document.querySelector('.progress');
const hand = document.querySelector('#hand');
const mode = document.querySelector('.mode');
const ticks = document.querySelector('#ticks');
for (let i = 0; i < 60; i++) {
  const tick = document.createElementNS(ticks.namespaceURI, 'path');
  tick.setAttribute('d', i % 5 ? 'M200 34v6' : 'M200 33v14');
  tick.setAttribute('stroke-width', i % 5 ? 1 : 2);
  tick.setAttribute('transform', 'rotate(' + i * 6 + ' 200 200)');
  ticks.append(tick);
}

const initialTitle = document.title;
let selected = presets[0];
let duration, remaining, deadline, interval;
function render() {
  const seconds = Math.ceil(remaining / 1000);
  display.textContent = [Math.floor(seconds / 60), seconds % 60]
    .map(n => String(n).padStart(2, '0')).join(':');
  const elapsed = 1 - remaining / duration;
  progress.setAttribute('stroke-dashoffset', elapsed * 100);
  hand.setAttribute('transform', 'rotate(' + (-elapsed * 360) + ' 200 200)');
  const label = selected === presets[0] ? 'Focus' : 'Break';
  const status = !remaining ? label + ' complete' : deadline || remaining === duration ? label : 'Paused';
  if (mode.textContent !== status) mode.textContent = status;
  document.title = remaining === duration && !deadline ? initialTitle
    : display.textContent + ' · ' + status + ' · Time Left';
  toggle.textContent = deadline ? 'Pause' : remaining && remaining < duration ? 'Resume' : 'Start';
  for (const preset of presets) {
    preset.disabled = Boolean(deadline);
    preset.setAttribute('aria-pressed', String(preset === selected));
  }
}
function stop() {
  clearInterval(interval);
  deadline = null;
}
function tick() {
  if (!deadline) return;
  remaining = Math.max(0, deadline - Date.now());
  if (!remaining) stop();
  render();
}
function reset() {
  stop();
  duration = remaining = Number(selected.dataset.minutes) * 60000;
  render();
}
toggle.onclick = () => {
  if (deadline) {
    tick();
    stop();
  } else {
    if (!remaining) remaining = duration;
    deadline = Date.now() + remaining;
    interval = setInterval(tick, 1000);
  }
  render();
};
for (const preset of presets) {
  preset.onclick = () => {
    if (selected === preset) return;
    selected = preset;
    reset();
  };
}
document.addEventListener('visibilitychange', tick);
document.querySelector('#reset').onclick = reset;
function openMacHelp() {
  if (location.hash === '#mac') document.querySelector('#mac').open = true;
}
window.addEventListener('hashchange', openMacHelp);
document.querySelector('a[href="#mac"]').onclick = () => document.querySelector('#mac').open = true;
openMacHelp();
reset();
dial.hidden = false;

// Without JavaScript each screenshot and its full-size link remain available.
const views = document.querySelector('#views');
const screens = [...document.querySelectorAll('#screens figure')];
for (const screen of screens) {
  const choice = document.createElement('button');
  choice.type = 'button';
  choice.textContent = screen.dataset.view;
  choice.setAttribute('aria-controls', 'screens');
  choice.setAttribute('aria-pressed', String(screen === screens[0]));
  screen.hidden = screen !== screens[0];
  choice.onclick = () => {
    for (const other of views.children) other.setAttribute('aria-pressed', String(other === choice));
    for (const other of screens) other.hidden = other !== screen;
  };
  views.append(choice);
}
views.hidden = false;
