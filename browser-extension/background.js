"use strict";

const api = globalThis.browser ?? chrome;
const endpoint = "http://127.0.0.1:46271/sites";
const wake = "site-time";
const maxPackets = 12;
const listeners = [];
let generation = 0;
let active, timer;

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

async function current(run) {
  if (await api.idle.queryState(60) !== "active" || run !== active) return null;
  const query = { active: true };
  if (!run.android) {
    const win = await api.windows.getLastFocused();
    if (run !== active || !win.focused || win.incognito !== false || win.state === "minimized" ||
        !Number.isInteger(win.id) || win.id < 0) return null;
    query.windowId = win.id;
  }
  const tabs = await api.tabs.query(query);
  if (run !== active || tabs.length !== 1) return null;
  const tab = tabs[0];
  if (!Number.isInteger(tab.id) || tab.id < 0 || !tab.active || tab.incognito !== false ||
      tab.hidden || tab.discarded || tab.frozen ||
      (!run.android && tab.windowId !== query.windowId)) return null;
  const host = domain(tab.url);
  if (!host) return null;

  if (run.android) {
    // Firefox Android lacks windows.getLastFocused. The visibility check needs
    // activeTab or the optional HTTPS grant. No content or input leaves the frame.
    const [frame] = await api.scripting.executeScript({
      target: { tabId: tab.id },
      func: () => document.visibilityState === "visible" && document.hasFocus()
    });
    if (frame?.result !== true) return null;
  }
  return { id: tab.id, windowId: tab.windowId, host };
}

function fresh(end) {
  const age = Date.now() - end;
  return end >= 1e12 && end < 1e13 && age >= 0 && age < 60000;
}

// Only sealed packets cross worker restarts. Serialize session writes so a
// delayed save cannot undo a pause, token change or successful delivery.
let saving, dirty;
function savePackets() {
  if (!api.storage.session) return;
  dirty = true;
  return saving ??= Promise.resolve().then(async () => {
    while (dirty) {
      dirty = false;
      const packets = active?.queue.map(item => Array.from(item.body)) ?? [];
      try {
        if (packets.length) await api.storage.session.set({ sitePackets: { id: active.queueId, packets } });
        else await api.storage.session.remove("sitePackets");
      } catch {
        // This worker can still retry in memory. Never fall back to disk.
      }
    }
    saving = null;
  });
}

async function restorePackets(key, queueId) {
  const queue = [];
  if (!api.storage.session) return queue;
  const { sitePackets } = await api.storage.session.get("sitePackets");
  if (sitePackets?.id !== queueId || !Array.isArray(sitePackets?.packets)) return queue;
  for (const bytes of sitePackets.packets.slice(0, maxPackets)) {
    if (!Array.isArray(bytes) || bytes.length < 47 || bytes.length > 300) continue;
    try {
      // Verify ownership and read just the original end time. Never re-encrypt a retry.
      const body = Uint8Array.from(bytes);
      const data = await crypto.subtle.decrypt({ name: "AES-GCM", iv: body.subarray(0, 12) }, key, body.subarray(12));
      const end = Number(new TextDecoder().decode(new Uint8Array(data).slice(-13)));
      if (fresh(end)) queue.push({ body, end });
    } catch {
      // Damaged packet or different token.
    }
  }
  return queue;
}

function report(run, failure) {
  if (run.failure === failure) return;
  run.failure = failure;
  api.action.setBadgeText?.({ text: failure ? "!" : "" });
  return api.storage.local.set({ failure });
}

async function deliver(run) {
  if (run !== active || run.request || !run.queue.length) return;
  const request = new AbortController();
  run.request = request;
  try {
    while (run === active && run.queue.length) {
      const { body, end } = run.queue[0];
      if (!fresh(end)) {
        run.queue.shift();
        await savePackets();
        continue;
      }
      if (performance.now() < run.retryAt) return;
      const timeout = setTimeout(() => request.abort(), 2500);
      let status;
      try {
        const response = await fetch(endpoint, {
          method: "POST", body, signal: request.signal, redirect: "error", cache: "no-store",
          credentials: "omit", referrerPolicy: "no-referrer"
        });
        status = response.status;
      } catch {
        status = 0;
      } finally {
        clearTimeout(timeout);
      }
      if (run !== active) return;
      if (status === 204) {
        run.queue.shift();
        await Promise.all([savePackets(), report(run, null)]);
      } else if (status === 400 || status === 401) {
        stop();
        await Promise.all([savePackets(), api.alarms.clear(wake), report(run, status === 401 ? "token" : "update")]);
        return;
      } else {
        run.retryAt = performance.now() + 5000;
        await report(run, "retrying");
        return;
      }
    }
  } finally {
    run.request = null;
  }
}

function stamp() {
  return { time: Math.floor(performance.now()), wall: Date.now() };
}

async function finish(run, previous, end) {
  if (!previous || run !== active || run.queue.length >= maxPackets) return;
  const elapsed = end.time - previous.time;
  const wall = end.wall - previous.wall;
  if (elapsed < 1 || elapsed > 7500 || wall < 1 || wall > 7500 || Math.abs(elapsed - wall) > 250) return;
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = new TextEncoder().encode(previous.host + "\n" + elapsed + "\n" + end.wall);
  const sealed = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, run.key, data);
  if (run !== active || run.queue.length >= maxPackets || !fresh(end.wall)) return;
  const body = new Uint8Array(iv.length + sealed.byteLength);
  body.set(iv);
  body.set(new Uint8Array(sealed), iv.length);
  run.queue.push({ body, end: end.wall });
  await savePackets();
  await deliver(run);
}

function observe(event, handler) {
  if (!event) return;
  event.addListener(handler);
  listeners.push(() => event.removeListener(handler));
}

function stop() {
  generation++;
  clearInterval(timer);
  for (const remove of listeners.splice(0)) remove();
  active?.request?.abort();
  active = null;
}

function track(run) {
  let last, foregroundWindow, revision = 0;
  // WINDOW_ID_NONE ends the last visit but says nothing about a later tab
  // event. Let current() verify focus again before starting the next visit.
  const elsewhere = id => !run.android && foregroundWindow >= 0 && id !== foregroundWindow;

  async function sample(matches) {
    if (run !== active) return;
    const start = ++revision;
    const next = await current(run).catch(() => null);
    if (run !== active || start !== revision) return;
    const previous = last;
    // A query may still show the tab from before the event.
    last = next && (!matches || matches(next)) ? { ...next, ...stamp() } : null;
    if (last) foregroundWindow = last.windowId;
    // A poll alone cannot establish when an unobserved switch occurred.
    if (last && previous?.id === last.id && previous.windowId === last.windowId && previous.host === last.host) {
      await finish(run, previous, last);
    }
  }

  // A browser event gives an end time for the last verified foreground tab.
  // Start checking the new one immediately, independently of any pending POST.
  function change(matches) {
    const previous = last;
    last = null;
    revision++;
    return Promise.all([finish(run, previous, stamp()), matches && sample(matches)]);
  }

  observe(api.tabs.onActivated, ({ tabId, windowId }) => {
    if (tabId === last?.id || elsewhere(windowId)) return;
    return change(next => next.id === tabId);
  });
  observe(api.tabs.onRemoved, tabId => { if (last?.id === tabId) return change(); });
  observe(api.tabs.onUpdated, (tabId, changeInfo, tab) => {
    const loading = run.android && changeInfo.status === "loading";
    const loaded = run.android && changeInfo.status === "complete";
    if (!loading && !loaded && !("url" in changeInfo || "hidden" in changeInfo ||
        "discarded" in changeInfo || "frozen" in changeInfo)) return;
    if (last ? tabId !== last.id : !tab?.active || elsewhere(tab.windowId)) return;
    if (loading || changeInfo.hidden || changeInfo.discarded || changeInfo.frozen) return change();
    const host = "url" in changeInfo ? domain(changeInfo.url) : undefined;
    // A grant can expire on same-domain navigation in Firefox for Android.
    if (last && (host === undefined || (!run.android && host === last.host))) return;
    return change(next => next.id === tabId && (host === undefined || host === next.host));
  });
  if (run.android) observe(api.permissions?.onRemoved, () => change());
  observe(api.windows?.onFocusChanged, windowId => {
    foregroundWindow = windowId;
    return change(windowId >= 0 && (next => next.windowId === windowId));
  });
  observe(api.idle?.onStateChanged, state => {
    if (state !== "active") return change();
    last = null;
    return sample();
  });
  const tick = () => Promise.all([sample(), deliver(run)]);
  timer = setInterval(tick, 5000);
  return tick();
}

function blocked(failure) {
  // A 0.9.6 "offline" profile was paused until an explicit Resume.
  return failure && failure !== "retrying";
}

async function configure(changed = false) {
  stop();
  const id = generation;
  const { settings, failure } = await api.storage.local.get(["settings", "failure"]);
  if (id !== generation) return;
  api.action.setBadgeText?.({ text: failure ? "!" : "" });
  if (blocked(failure) || settings?.enabled !== true || !settings.token) {
    await Promise.all([savePackets(), api.alarms.clear(wake)]);
    return;
  }

  if (changed) await savePackets();
  const { os } = await api.runtime.getPlatformInfo();
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(settings.token));
  const key = await crypto.subtle.importKey("raw", digest, "AES-GCM", false, ["encrypt", "decrypt"]);
  const queueId = settings.queueId ?? null;
  const queue = changed ? [] : await restorePackets(key, queueId).catch(() => []);
  if (id !== generation) return;
  active = { key, queue, queueId, android: os === "android", retryAt: 0, failure: failure ?? null };
  api.alarms.create(wake, { periodInMinutes: 0.5 });
  await Promise.all([savePackets(), track(active)]);
}

api.storage.onChanged.addListener((changes, area) => {
  if (area !== "local") return;
  if ("settings" in changes || blocked(changes.failure?.oldValue) || (active && blocked(changes.failure?.newValue))) {
    return configure(true);
  }
});
// Waking a suspended background page runs configure() from a clean baseline.
api.alarms.onAlarm.addListener(({ name }) => {
  if (name === wake && active) return deliver(active);
});
// Alarms need not survive a browser restart. Register synchronously so startup
// wakes the background page, and share the first read with normal worker loads.
let ready;
api.runtime.onStartup.addListener(() => ready);
ready = configure();
