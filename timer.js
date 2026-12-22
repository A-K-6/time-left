const demo = document.querySelector('.demo');
const display = document.querySelector('#time');
const progress = document.querySelector('#progress');
const toggle = document.querySelector('#toggle');
const presets = [...document.querySelectorAll('[data-minutes]')];
const mode = document.querySelector('.mode');
const summary = document.querySelector('#summary');
const focusBar = document.querySelector('.focus-segment');
const restBar = document.querySelector('.rest-segment');
const spareBar = document.querySelector('.spare-segment');
const initialTitle = document.title;
let selected = presets[0];
let resting = false;
let duration, remaining, deadline, interval, exampleEnd;

function segment(bar, minutes, fraction) {
  bar.hidden = !minutes;
  bar.style.flex = String(minutes);
  bar.style.setProperty('--fraction', fraction);
}
function render() {
  const seconds = Math.ceil(remaining / 1000);
  display.textContent = [Math.floor(seconds / 60), seconds % 60]
    .map(n => String(n).padStart(2, '0')).join(':');
  const label = resting ? 'Break' : 'Focus';
  const canRest = !resting && selected.dataset.rest && !remaining;
  const status = !remaining ? label + ' complete' : deadline || remaining === duration ? label : 'Paused';
  if (mode.textContent !== status) mode.textContent = status;
  progress.setAttribute('stroke-dashoffset', 100 * (1 - remaining / duration));
  progress.classList.toggle('resting', resting);
  const focus = resting ? 0 : Number(selected.dataset.minutes);
  const rest = resting ? duration / 60000 : Number(selected.dataset.rest || 0);
  // The example meeting stays fixed through pauses and the wait before a break.
  const projectedEnd = (deadline || Date.now() + remaining) + (resting ? 0 : rest * 60000);
  const spare = !selected.dataset.rest ? null : !exampleEnd ? 5
    : Math.round((exampleEnd - projectedEnd) / 60000);
  segment(focusBar, focus, remaining / duration);
  segment(restBar, rest, resting ? remaining / duration : 1);
  segment(spareBar, Math.max(0, spare), 1);
  const fit = spare === null ? '' : spare < 0 ? -spare + ' min over' : spare + ' min spare';
  summary.textContent = [focus && focus + ' min focus', rest && rest + ' min rest', fit]
    .filter(Boolean).join(' · ');
  document.title = remaining === duration && !deadline ? initialTitle
    : display.textContent + ' · ' + status + ' · Time Left';
  toggle.textContent = deadline ? 'Pause' : canRest ? 'Start ' + rest + ' min rest'
    : !remaining ? 'Start again' : remaining < duration ? 'Resume' : resting ? 'Start break' : 'Start focus';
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
  if (!remaining) {
    stop();
    if (exampleEnd && !resting) interval = setInterval(render, 15000);
  }
  render();
}
function reset() {
  stop();
  exampleEnd = null;
  resting = selected.hasAttribute('data-break');
  duration = remaining = Number(selected.dataset.minutes) * 60000;
  render();
}
toggle.onclick = () => {
  if (deadline) {
    tick();
    stop();
    if (exampleEnd && (remaining || !resting)) interval = setInterval(render, 15000);
  } else {
    if (!remaining) {
      if (!resting && selected.dataset.rest) {
        resting = true;
        duration = remaining = Number(selected.dataset.rest) * 60000;
      } else {
        reset();
      }
    }
    if (selected.dataset.rest && !exampleEnd) exampleEnd = Date.now() + 45 * 60000;
    clearInterval(interval);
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
function openHelp() {
  const target = document.getElementById(location.hash.slice(1));
  if (target instanceof HTMLDetailsElement) target.open = true;
}
window.addEventListener('hashchange', openHelp);
for (const help of document.querySelectorAll('details[id]')) {
  for (const link of document.querySelectorAll(`a[href="#${help.id}"]`)) {
    link.addEventListener('click', () => { help.open = true; });
  }
}
openHelp();
reset();
demo.hidden = false;

// Without JavaScript each screenshot and its full-size link remain available.
const views = document.querySelector('#views');
const view = document.querySelector('#view');
const screens = [...document.querySelectorAll('#screens figure')];
function showScreen(index) {
  view.selectedIndex = index;
  screens.forEach((screen, i) => {
    screen.hidden = i !== index;
    views.children[i].setAttribute('aria-pressed', String(i === index));
  });
}
for (const [index, screen] of screens.entries()) {
  const choice = document.createElement('button');
  choice.type = 'button';
  choice.textContent = screen.dataset.view;
  choice.setAttribute('aria-controls', 'screens');
  choice.onclick = () => showScreen(index);
  views.append(choice);
  view.add(new Option(screen.dataset.view));
}
view.onchange = () => showScreen(view.selectedIndex);
showScreen(0);
views.hidden = false;
view.closest('label').hidden = false;
