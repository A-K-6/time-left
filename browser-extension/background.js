"use strict";

const api = globalThis.browser ?? chrome;
const endpoint = "http://127.0.0.1:46271/sites";
const wake = "site-time";
let generation = 0;
let timer, pending, last;
const listeners = [];
let revision = 0;

// Never carry a URL, title or tab object into the timing state.
function domain(url) {
  try {
    const { protocol, hostname } = new URL(url);
    if (protocol !== "http:" && protocol !== "https:") return null;
    const host = hostname.toLowerCase().replace(/\.$/, "");
    const labels = host.split(".");
    const label = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
    if (host.length > 253 || labels.length < 2 || !labels.every(part => label.test(part)) ||
        /^(?:[0-9]+|0x[0-9a-f]*)$/.test(labels.at(-1))) return null;
    return host;
  } catch {
    return null;
  }
}

async function current(android) {
  if (await api.idle.queryState(60) !== "active") return null;
  const query = { active: true };
  if (!android) {
    const win = await api.windows.getLastFocused();
    if (!win.focused || win.incognito !== false || win.state === "minimized") return null;
    query.windowId = win.id;
  }
  const tabs = await api.tabs.query(query);
  if (tabs.length !== 1) return null;
  const tab = tabs[0];
  if (!tab.active || tab.incognito !== false || tab.hidden || tab.discarded || tab.frozen ||
      (!android && tab.windowId !== query.windowId)) return null;
  const host = domain(tab.url);
  if (!host) return null;

  if (android) {
    // Firefox Android lacks windows.getLastFocused. The visibility check needs
    // activeTab or the optional HTTPS grant. No content or input leaves the frame.
    const [frame] = await api.scripting.executeScript({
      target: { tabId: tab.id },
      func: () => document.visibilityState === "visible" && document.hasFocus()
    });
    if (frame?.result !== true) return null;
  }
  return { id: tab.id, host };
}

function reset() {
  revision++;
  last = null;
}

async function send(key, host, elapsed, signal) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = new TextEncoder().encode(host + "\n" + elapsed);
  const sealed = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, data);
  const packet = new Uint8Array(iv.length + sealed.byteLength);
  packet.set(iv);
  packet.set(new Uint8Array(sealed), iv.length);
  const response = await fetch(endpoint, {
    method: "POST", body: packet, signal, redirect: "error", cache: "no-store",
    credentials: "omit", referrerPolicy: "no-referrer"
  });
  return response.status;
}

async function sample(id, key, android) {
  if (id !== generation || pending) return;
  const start = revision;
  const check = new AbortController();
  pending = check;
  try {
    const next = await current(android);
    if (id !== generation || start !== revision) return;
    const previous = last;
    last = next && { ...next, time: performance.now(), wall: Date.now() };
    if (!last || !previous || previous.id !== last.id || previous.host !== last.host) return;
    const elapsed = Math.floor(last.time - previous.time);
    const wall = last.wall - previous.wall;
    if (elapsed < 1 || elapsed > 7500 || wall < 1 || wall > 7500 || Math.abs(elapsed - wall) > 250) return;

    const timeout = setTimeout(() => check.abort(), 2500);
    let status;
    try {
      status = await send(key, next.host, elapsed, check.signal);
    } catch {
      status = 0;
    } finally {
      clearTimeout(timeout);
    }
    if (id === generation && status !== 204) {
      stop();
      await api.storage.local.set({ failure: status === 401 ? "token" : "offline" });
    }
  } catch {
    // Missing idle, window or page access never implies activity.
    if (id === generation) reset();
  } finally {
    if (pending === check) pending = null;
  }
}

function observe(event, handler) {
  if (!event) return;
  event.addListener(handler);
  listeners.push(() => event.removeListener(handler));
}

function stop() {
  generation++;
  reset();
  clearInterval(timer);
  for (const remove of listeners.splice(0)) remove();
  pending?.abort();
  pending = null;
}

async function configure() {
  stop();
  const id = generation;
  const { settings, failure } = await api.storage.local.get(["settings", "failure"]);
  if (id !== generation) return;
  api.action.setBadgeText?.({ text: failure ? "!" : "" });
  if (failure || settings?.enabled !== true || !settings.token) {
    await api.alarms.clear(wake);
    return;
  }

  const { os } = await api.runtime.getPlatformInfo();
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(settings.token));
  const key = await crypto.subtle.importKey("raw", digest, "AES-GCM", false, ["encrypt"]);
  if (id !== generation) return;
  api.alarms.create(wake, { periodInMinutes: 0.5 });
  const tick = () => sample(id, key, os === "android");
  function changed() {
    reset();
    return tick();
  }
  observe(api.tabs.onActivated, changed);
  observe(api.tabs.onRemoved, tabId => { if (last?.id === tabId) reset(); });
  observe(api.tabs.onUpdated, (tabId, change) => {
    if (tabId !== last?.id) return;
    if ("hidden" in change || "discarded" in change || "frozen" in change ||
        ("url" in change && domain(change.url) !== last.host)) return changed();
  });
  observe(api.windows?.onFocusChanged, windowId => windowId < 0 ? reset() : changed());
  observe(api.idle?.onStateChanged, state => state === "active" ? changed() : reset());
  timer = setInterval(tick, 5000);
  await tick();
}

api.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && ("settings" in changes || "failure" in changes)) return configure();
});
// Waking a suspended background page runs configure() from a clean baseline.
api.alarms.onAlarm.addListener(() => {});
configure();
