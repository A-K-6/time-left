import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import { createDecipheriv, createHash, randomUUID } from "node:crypto";

const read = file => readFileSync(new URL("../" + file, import.meta.url), "utf8");
const token = randomUUID();
const enabled = { token, enabled: true };
const event = () => ({
  addListener(listener) { this.fire = listener; },
  removeListener(listener) { if (listener === this.fire) delete this.fire; }
});

function harness(settings = enabled, android = false) {
  const tab = { id: 1, active: true, incognito: false, windowId: 7,
    url: "https://user:pass@BÜCHER.Example.:8080/path?key=private#secret" };
  const win = { id: 7, focused: true, incognito: false, state: "normal" };
  const h = { settings, tab, win, idle: "active", now: 0, wall: 0,
    requests: [], queries: 0, visible: true, focused: true, status: 204 };
  const api = {
    runtime: { getPlatformInfo: async () => ({ os: android ? "android" : "linux" }) },
    storage: {
      local: { get: async () => ({ settings: h.settings, failure: h.failure }),
        set: async patch => { Object.assign(h, patch); await api.storage.onChanged.fire(patch, "local"); } },
      onChanged: event()
    },
    action: { setBadgeText() {}, setBadgeBackgroundColor() {} },
    alarms: { create() {}, clear() {}, onAlarm: event() },
    windows: android ? undefined : { getLastFocused: async () => win, onFocusChanged: event() },
    idle: { queryState: async () => h.idle, onStateChanged: event() },
    tabs: { query: async () => { h.queries++; return [tab]; },
      onActivated: event(), onRemoved: event(), onUpdated: event() },
    scripting: { executeScript: async ({func}) => [{ result: runInNewContext('(' + func + ')()',
      { document: { visibilityState: h.visible ? "visible" : "hidden", hasFocus: () => h.focused } }) }] }
  };
  h.api = api;
  h.tick = async (ms = 5000, wall = ms) => {
    h.now += ms;
    h.wall += wall;
    await h.timer?.();
  };
  h.ready = runInNewContext(read("background.js"), {
    browser: api, crypto, URL, TextEncoder, AbortController, setTimeout, clearTimeout,
    Date: { now: () => h.wall }, performance: { now: () => h.now },
    setInterval: cb => (h.timer = cb), clearInterval: () => { h.timer = null; },
    fetch: async (url, options) => { h.requests.push({ url, options }); return { status: h.status }; }
  });
  return h;
}

function decrypt({url, options}) {
  assert.equal(url, "http://127.0.0.1:46271/sites");
  assert.equal(options.redirect, "error");
  assert.equal(options.credentials, "omit");
  assert.equal(options.referrerPolicy, "no-referrer");
  assert.ok(!JSON.stringify(options.headers || {}).includes(token));
  const packet = Buffer.from(options.body);
  const decipher = createDecipheriv("aes-256-gcm", createHash("sha256").update(token).digest(), packet.subarray(0, 12));
  decipher.setAuthTag(packet.subarray(-16));
  return Buffer.concat([decipher.update(packet.subarray(12, -16)), decipher.final()]).toString();
}

test("desktop has no history, injection or remote permissions", () => {
  const manifest = JSON.parse(read("manifest.json"));
  assert.deepEqual(manifest.permissions.sort(), ["alarms", "idle", "storage", "tabs"]);
  assert.deepEqual(manifest.host_permissions, ["http://127.0.0.1/*"]);
  assert.equal(manifest.incognito, "not_allowed");
  assert.equal(manifest.content_scripts, undefined);
});

test("off until configured, normalized domain and elapsed only, pause discards state", async () => {
  const h = harness({});
  await h.ready;
  await h.tick();
  assert.equal(h.queries, 0);
  assert.equal(h.api.tabs.onUpdated.fire, undefined);
  await h.api.storage.local.set({settings: enabled});
  await h.tick();
  assert.deepEqual(h.requests.map(decrypt), ["xn--bcher-kva.example\n5000"]);
  await h.api.storage.local.set({settings: { token, enabled: false }});
  assert.equal(h.api.tabs.onUpdated.fire, undefined);
  const before = h.queries;
  await h.tick();
  assert.equal(h.queries, before);
  assert.equal(h.requests.length, 1);
});

test("ineligible samples break continuity, including private and hidden tabs", async () => {
  const h = harness();
  await h.ready;
  for (const [object, field, value] of [
    [h, "idle", "idle"], [h, "idle", "locked"], [h.win, "focused", false],
    [h.win, "state", "minimized"], [h.win, "incognito", true],
    [h.tab, "hidden", true], [h.tab, "discarded", true], [h.tab, "active", false],
    [h.tab, "incognito", true], [h.tab, "url", "file:///local"], [h.tab, "url", "about:blank"],
    [h.tab, "url", "http://127.0.0.1/"], [h.tab, "url", "http://a_b.example/"],
    [h.tab, "url", "https://intranet/"], [h.tab, "url", "https://[::1]/"]
  ]) {
    const saved = object[field];
    object[field] = value;
    await h.tick();
    object[field] = saved;
    await h.tick();
    assert.equal(h.requests.length, 0, field + " " + value);
  }
  await h.tick();
  assert.equal(h.requests.length, 1);
});

test("never backfills after sleep, clock changes, activation or service failure", async () => {
  const h = harness();
  await h.ready;
  await h.tick(60000);
  await h.tick(5000, 3600000);
  await h.tick(5000, -1000);
  h.tab.id++;
  await h.tick();
  h.tab.url = "https://new.example/path";
  await h.tick();
  h.api.windows.onFocusChanged.fire(-1);
  await h.tick();
  assert.equal(h.requests.length, 0);
  h.status = 401;
  await h.tick();
  await h.tick();
  assert.deepEqual(h.requests.map(decrypt), ["new.example\n5000"]);
  assert.ok(h.failure);
});

test("Android additionally requires a visible, focused top frame", async () => {
  const h = harness(enabled, true);
  await h.ready;
  h.visible = false;
  await h.tick();
  h.visible = true;
  h.focused = false;
  await h.tick();
  h.focused = true;
  await h.tick();
  assert.equal(h.requests.length, 0);
  await h.tick();
  assert.equal(h.requests.length, 1);
});

test("switches start fresh and a paused in-flight tab lookup cannot send", async () => {
  const h = harness();
  await h.ready;
  h.tab.id = 2;
  h.tab.url = "https://other.example";
  await h.api.tabs.onActivated.fire({ tabId: 2 });
  await h.tick(2000);
  assert.deepEqual(h.requests.map(decrypt), ["other.example\n2000"]);
  h.api.tabs.query = async () => {
    await h.api.storage.local.set({ settings: null });
    return [h.tab];
  };
  await h.tick();
  assert.equal(h.requests.length, 1);
});

test("no baseline survives a failed lookup or offline delivery", async () => {
  const h = harness();
  await h.ready;
  const query = h.api.tabs.query;
  h.api.tabs.query = async () => { throw new Error("unavailable"); };
  await h.tick();
  h.api.tabs.query = query;
  await h.tick();
  assert.equal(h.requests.length, 0);
  h.status = 503;
  await h.tick();
  await h.tick();
  assert.equal(h.requests.length, 1);
  assert.equal(h.failure, "offline");
  await h.api.storage.local.set({ settings: enabled, failure: null });
  h.status = 204;
  await h.tick();
  assert.equal(h.requests.length, 2);
});
