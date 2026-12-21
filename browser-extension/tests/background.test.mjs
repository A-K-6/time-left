import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import { createDecipheriv, createHash, randomUUID } from "node:crypto";

const read = file => readFileSync(new URL("../" + file, import.meta.url), "utf8");
const token = randomUUID();
const enabled = { token, enabled: true };
const epoch = Date.UTC(2026, 8, 24, 12);
const first = "xn--bcher-kva.example";
const event = () => ({
  addListener(listener) { this.fire = listener; },
  removeListener(listener) { if (listener === this.fire) delete this.fire; }
});

function harness({ platform = "firefox", storage = { settings: enabled }, session = {}, wall = epoch } = {}) {
  const android = platform === "android";
  const tab = { id: 1, active: true, incognito: false, windowId: 7,
    url: "https://user:pass@BÜCHER.Example.:8080/path?key=private#secret" };
  const win = { id: 7, focused: true, incognito: false, state: "normal" };
  const h = { storage, session, tab, win, idle: "active", now: 0, wall,
    requests: [], queries: 0, visible: true, focused: true, status: 204 };
  function area(name, values) {
    return {
      async get(keys) {
        const names = keys == null ? Object.keys(values) : [keys].flat();
        return structuredClone(Object.fromEntries(names.filter(k => k in values).map(k => [k, values[k]])));
      },
      async set(patch) {
        const changes = {};
        for (const [k, v] of Object.entries(patch)) {
          if (JSON.stringify(values[k]) === JSON.stringify(v)) continue;
          changes[k] = { oldValue: values[k], newValue: structuredClone(v) };
          values[k] = changes[k].newValue;
        }
        if (Object.keys(changes).length) await api.storage.onChanged.fire(changes, name);
      },
      async remove(key) {
        const oldValue = values[key];
        delete values[key];
        if (oldValue !== undefined) await api.storage.onChanged.fire({ [key]: { oldValue } }, name);
      }
    };
  }
  const api = {
    runtime: { getPlatformInfo: async () => ({ os: android ? "android" : "linux" }), onStartup: event() },
    storage: { local: area("local", storage), session: session && area("session", session), onChanged: event() },
    action: { setBadgeText({ text }) { h.badge = text; } },
    alarms: {
      create(name) { h.alarm = name; },
      clear(name) { if (h.alarm === name) h.alarm = null; },
      onAlarm: event()
    },
    windows: android ? undefined : { getLastFocused: async () => win, onFocusChanged: event() },
    permissions: { onRemoved: event() },
    idle: { queryState: async () => h.idle, onStateChanged: event() },
    tabs: { query: async () => { h.queries++; return [tab]; },
      onActivated: event(), onRemoved: event(), onUpdated: event() },
    scripting: { executeScript: async ({func}) => [{ result: runInNewContext('(' + func + ')()',
      { document: { visibilityState: h.visible ? "visible" : "hidden", hasFocus: () => h.focused } }) }] }
  };
  h.api = api;
  // Events can happen between the worker's periodic samples.
  h.advance = (ms, wall = ms) => {
    h.now += ms;
    h.wall += wall;
  };
  h.tick = async (ms = 5000, wall = ms) => {
    h.advance(ms, wall);
    await h.timer?.();
  };
  h.activate = (id, url) => {
    Object.assign(tab, { id, url });
    return api.tabs.onActivated.fire({ tabId: id, windowId: win.id });
  };
  h.ready = runInNewContext(read("background.js"), {
    [platform === "chromium" ? "chrome" : "browser"]: api,
    crypto, URL, TextEncoder, TextDecoder, AbortController, setTimeout, clearTimeout,
    Date: { now: () => h.wall }, performance: { now: () => h.now },
    setInterval: cb => (h.timer = cb), clearInterval: () => { h.timer = null; },
    fetch: async (url, options) => {
      h.requests.push({ url, options, sent: h.wall });
      return h.respond ? h.respond() : { status: h.status };
    }
  });
  return h;
}

function decrypt({url, options, sent}, secret = token) {
  assert.equal(url, "http://127.0.0.1:46271/sites");
  assert.equal(options.method, "POST");
  assert.equal(options.cache, "no-store");
  assert.equal(options.redirect, "error");
  assert.equal(options.credentials, "omit");
  assert.equal(options.referrerPolicy, "no-referrer");
  assert.ok(!JSON.stringify(options.headers || {}).includes(secret));
  const packet = Buffer.from(options.body);
  assert.ok(packet.length >= 47 && packet.length <= 300);
  const decipher = createDecipheriv("aes-256-gcm", createHash("sha256").update(secret).digest(), packet.subarray(0, 12));
  decipher.setAuthTag(packet.subarray(-16));
  const text = Buffer.concat([decipher.update(packet.subarray(12, -16)), decipher.final()]).toString();
  assert.match(text, /^[a-z0-9.-]+\n[1-9]\d{0,3}\n\d{13}$/);
  const [host, elapsed, end] = text.split("\n");
  assert.ok(Number(elapsed) <= 7500);
  assert.ok(sent >= Number(end) && sent - Number(end) < 60000);
  return [host, Number(elapsed), Number(end) - epoch];
}

const visits = (h, secret) => h.requests.map(request => decrypt(request, secret));

test("desktop has no history, injection or remote permissions", () => {
  const manifest = JSON.parse(read("manifest.json"));
  assert.deepEqual(manifest.permissions.sort(), ["alarms", "idle", "storage", "tabs"]);
  assert.deepEqual(manifest.host_permissions, ["http://127.0.0.1/*"]);
  assert.equal(manifest.incognito, "not_allowed");
  assert.equal(manifest.content_scripts, undefined);
});

test("browser startup wakes an enabled worker without interrupting its first visit", async () => {
  const h = harness();
  assert.equal(typeof h.api.runtime.onStartup.fire, "function");
  await h.ready;
  assert.equal(h.alarm, "site-time");
  h.advance(1250);
  await h.api.runtime.onStartup.fire();
  await h.tick(3750);
  assert.deepEqual(visits(h), [[first, 5000, 5000]]);
  const paused = harness({ storage: { settings: { ...enabled, enabled: false } } });
  await paused.api.runtime.onStartup.fire();
  await paused.ready;
  assert.equal(paused.queries, 0);
  assert.ok(!paused.alarm);
});

test("off until configured, normalized domain and interval only, pause discards state", async () => {
  const h = harness({ storage: {} });
  await h.ready;
  await h.tick();
  assert.equal(h.queries, 0);
  assert.equal(h.api.tabs.onUpdated.fire, undefined);
  await h.api.storage.local.set({settings: enabled});
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 10000]]);
  const oldTick = h.timer;
  await h.api.storage.local.set({settings: { token, enabled: false }});
  assert.equal(h.api.tabs.onUpdated.fire, undefined);
  const before = h.queries;
  await oldTick();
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
  await h.api.windows.onFocusChanged.fire(-1);
  await h.tick();
  assert.equal(h.requests.length, 0);
  h.status = 401;
  await h.tick();
  await h.tick();
  assert.deepEqual(visits(h), [["new.example", 5000, h.wall - epoch - 5000]]);
  assert.equal(h.storage.failure, "token");
});

test("Android additionally requires a visible, focused top frame", async () => {
  const h = harness({ platform: "android" });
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

test("Firefox Android never bridges a missing page grant", async () => {
  const h = harness({ platform: "android" });
  await h.ready;
  const checkFrame = h.api.scripting.executeScript;
  h.api.scripting.executeScript = async () => { throw new Error("activeTab expired"); };
  await h.tick();
  h.api.scripting.executeScript = checkFrame;
  await h.tick();
  assert.equal(h.requests.length, 0);
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 15000]]);
});

test("Firefox Android ends a visit when permission expires before the next poll", async () => {
  for (const reason of ["permission removal", "same-host navigation", "navigation without a URL"]) {
    const h = harness({ platform: "android" });
    await h.ready;
    h.advance(1250);
    h.api.scripting.executeScript = async () => { throw new Error("grant expired"); };
    if (reason === "permission removal") {
      await h.api.permissions.onRemoved.fire?.({ origins: ["https://*/*"] });
    } else if (reason === "navigation without a URL") {
      delete h.tab.url;
      await h.api.tabs.onUpdated.fire(1, { status: "loading" }, h.tab);
    } else {
      h.tab.url = "https://" + first + "/another-page";
      await h.api.tabs.onUpdated.fire(1, { url: h.tab.url }, h.tab);
    }
    h.advance(2750);
    await h.api.tabs.onRemoved.fire(1, { windowId: 7 });
    assert.deepEqual(visits(h), [[first, 1250, 1250]], reason);
  }
});

test("switches start fresh and a paused in-flight tab lookup cannot send", async () => {
  const h = harness();
  await h.ready;
  h.tab.id = 2;
  h.tab.url = "https://other.example";
  await h.api.tabs.onActivated.fire({ tabId: 2, windowId: 7 });
  await h.tick(2000);
  assert.deepEqual(visits(h), [["other.example", 2000, 2000]]);
  h.api.tabs.query = async () => {
    await h.api.storage.local.set({ settings: null });
    return [h.tab];
  };
  await h.tick();
  assert.equal(h.requests.length, 1);
});

test("forgetting during the idle check prevents the next tab read", async () => {
  const h = harness();
  await h.ready;
  h.api.idle.queryState = async () => {
    await h.api.storage.local.set({ settings: null });
    return "active";
  };
  await h.tick();
  assert.equal(h.queries, 1);
  assert.equal(h.requests.length, 0);
});

test("no baseline survives a failed lookup", async () => {
  const h = harness();
  await h.ready;
  const query = h.api.tabs.query;
  h.api.tabs.query = async () => { throw new Error("unavailable"); };
  await h.tick();
  h.api.tabs.query = query;
  await h.tick();
  assert.equal(h.requests.length, 0);
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 15000]]);
});

for (const platform of ["chromium", "firefox", "android"]) {
  test(`${platform}: a tab switch and a navigation divide one five-second visit exactly`, async () => {
    const h = harness({ platform });
    await h.ready;
    h.advance(1250);
    await h.activate(2, "https://second.example/search?q=private");
    h.advance(1750);
    h.tab.url = "https://third.example/#secret";
    await h.api.tabs.onUpdated.fire(2, { url: h.tab.url }, h.tab);
    await h.tick(2000);
    assert.deepEqual(visits(h), [
      [first, 1250, 1250], ["second.example", 1750, 3000], ["third.example", 2000, 5000]
    ]);
  });
}

test("tab close and window blur preserve the outgoing time and exclude the unfocused gap", async () => {
  const h = harness({ platform: "chromium" });
  await h.ready;
  h.advance(950);
  await h.api.tabs.onRemoved.fire(1, { windowId: 7, isWindowClosing: false });
  await h.activate(2, "https://second.example/");
  h.advance(1300);
  h.win.focused = false;
  await h.api.windows.onFocusChanged.fire(-1);
  h.advance(1000);
  Object.assign(h.win, { id: 8, focused: true });
  Object.assign(h.tab, { id: 3, windowId: 8, url: "https://third.example/" });
  await h.api.windows.onFocusChanged.fire(8);
  await h.tick(1750);
  assert.deepEqual(visits(h), [
    [first, 950, 950], ["second.example", 1300, 2250], ["third.example", 1750, 5000]
  ]);
});

test("a confirmed foreground tab after WINDOW_ID_NONE starts another short visit", async () => {
  for (const event of ["activation", "navigation"]) {
    const h = harness({ platform: "chromium" });
    await h.ready;
    h.advance(900);
    h.win.focused = false;
    await h.api.windows.onFocusChanged.fire(-1);
    await h.activate(2, "https://background.example/");
    h.advance(2500);
    // Chromium can send WINDOW_ID_NONE last even when the new window
    // already reports that it has focus. Confirm it via the normal query.
    h.win.focused = true;
    h.tab.url = "https://next.example/";
    if (event === "activation") await h.activate(3, h.tab.url);
    else await h.api.tabs.onUpdated.fire(2, { url: h.tab.url }, h.tab);
    h.advance(1300);
    await h.api.tabs.onRemoved.fire(h.tab.id, { windowId: 7 });
    assert.deepEqual(visits(h), [[first, 900, 900], ["next.example", 1300, 4700]], event);
  }
});

test("idle, lock and private windows end public visits without contributing any time", async () => {
  const h = harness();
  await h.ready;
  for (const [ms, state] of [[800, "idle"], [500, "locked"], [1200, "active"]]) {
    h.advance(ms);
    h.idle = state;
    await h.api.idle.onStateChanged.fire(state);
  }
  h.advance(500);
  Object.assign(h.win, { id: 8, incognito: true });
  Object.assign(h.tab, { id: 2, windowId: 8, incognito: true, url: "https://private.example/" });
  await h.api.windows.onFocusChanged.fire(8);
  h.advance(1000);
  Object.assign(h.win, { id: 7, incognito: false });
  Object.assign(h.tab, { id: 3, windowId: 7, incognito: false, url: "https://public.example/" });
  await h.api.windows.onFocusChanged.fire(7);
  await h.tick(1000);
  assert.deepEqual(visits(h), [
    [first, 800, 800], [first, 500, 3000], ["public.example", 1000, 5000]
  ]);
  assert.doesNotMatch(JSON.stringify(h.storage), /private\.example/);
});

test("a switch during an outstanding POST starts the next visit immediately", async () => {
  const h = harness();
  await h.ready;
  let switched;
  h.respond = () => {
    switched = h.activate(2, "https://second.example/");
    return { status: 204 };
  };
  await h.tick();
  await switched;
  h.respond = null;
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 5000], ["second.example", 5000, 10000]]);
});

test("activating a tab in an unfocused window leaves the foreground interval intact", async () => {
  const h = harness();
  await h.ready;
  h.advance(2300);
  await h.api.tabs.onActivated.fire({ tabId: 99, windowId: 8 });
  assert.equal(h.queries, 1);
  await h.tick(2700);
  assert.deepEqual(visits(h), [[first, 5000, 5000]]);
});

test("a background window cannot cancel a pending foreground tab lookup", async () => {
  for (const event of ["activation", "navigation"]) {
    const h = harness();
    await h.ready;
    const query = h.api.tabs.query;
    h.api.tabs.query = async () => {
      h.api.tabs.query = query;
      if (event === "activation") await h.api.tabs.onActivated.fire({ tabId: 99, windowId: 8 });
      else await h.api.tabs.onUpdated.fire(99, { url: "https://background.example" }, { active: true, windowId: 8 });
      return [h.tab];
    };
    h.advance(1250);
    await h.activate(2, "https://second.example/");
    await h.tick(3750);
    assert.deepEqual(visits(h), [[first, 1250, 1250], ["second.example", 3750, 5000]], event);
  }
});

test("an older tab query completing after a switch cannot replace the new baseline", async () => {
  const h = harness();
  await h.ready;
  const query = h.api.tabs.query;
  h.api.tabs.query = async () => {
    const old = { ...h.tab };
    h.api.tabs.query = query;
    await h.activate(2, "https://second.example/");
    return [old];
  };
  await h.tick();
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 5000], ["second.example", 5000, 10000]]);
});

test("a stale query for the previous tab, domain or window cannot start a second visit", async () => {
  for (const event of [
    h => h.api.tabs.onActivated.fire({ tabId: 2, windowId: 7 }),
    h => h.api.tabs.onUpdated.fire(1, { url: "https://new.example/" }, h.tab),
    h => h.api.windows.onFocusChanged.fire(8)
  ]) {
    const h = harness();
    await h.ready;
    h.advance(1500);
    await event(h); // The next query still returns the previous tab in window 7.
    h.advance(500);
    await h.api.windows.onFocusChanged.fire(-1);
    assert.deepEqual(visits(h), [[first, 1500, 1500]]);
  }
});

test("event boundaries enforce the clock and sleep limits, including a 300-byte packet", async () => {
  const h = harness();
  await h.ready;
  h.advance(7501);
  await h.activate(2, "https://ignored.example/");
  h.advance(1500, 90000);
  const host = [63, 63, 63, 61].map(n => "a".repeat(n)).join(".");
  await h.activate(3, "https://" + host + "/");
  h.advance(7500);
  await h.activate(4, "https://a.b/");
  h.advance(1);
  await h.api.windows.onFocusChanged.fire(-1);
  assert.deepEqual(visits(h), [[host, 7500, 105001], ["a.b", 1, 105002]]);
  assert.deepEqual(h.requests.map(r => r.options.body.length), [300, 47]);
});

// Keep the browser locked during recovery. Every POST must be a retry of the
// already measured visit, never a new sample or time spent waiting for the app.
async function recover(h) {
  h.idle = "locked";
  await h.api.idle.onStateChanged.fire?.("locked");
  for (let i = 1; i <= 12; i++) {
    await h.tick();
    if (i % 6 === 0 && h.alarm) await h.api.alarms.onAlarm.fire({ name: h.alarm });
  }
}

test("temporary listener outage retries the missed visit without manual resume", async () => {
  const h = harness();
  await h.ready;
  h.status = 503;
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 5000]]);
  assert.deepEqual(h.storage, { settings: enabled, failure: "retrying" });
  assert.equal(h.badge, "!");
  assert.deepEqual(h.session.sitePackets, { id: null, packets: [Array.from(h.requests[0].options.body)] });
  h.status = 204;
  await recover(h);
  assert.deepEqual(visits(h), [[first, 5000, 5000], [first, 5000, 5000]]);
  assert.deepEqual(h.session, {});
  assert.equal(h.badge, "");
  assert.ok(!h.storage.failure);
});

test("forgetting the token during an outage prevents later delivery even on reconnect", async () => {
  const h = harness();
  await h.ready;
  h.status = 503;
  await h.tick();
  assert.equal(h.requests.length, 1);
  await h.api.storage.local.set({ settings: null, failure: null });
  assert.deepEqual(h.session, {});
  assert.ok(!JSON.stringify(h.storage).includes(token));
  h.status = 204;
  h.idle = "locked";
  await h.api.storage.local.set({ settings: enabled, failure: null });
  await recover(h);
  assert.equal(h.requests.length, 1);
});

test("a failed queue deletion cannot undo pause or forget when the same token is entered again", async () => {
  for (const stopped of [{ token, enabled: false }, null]) {
    const h = harness({ storage: { settings: { ...enabled, queueId: randomUUID() } } });
    await h.ready;
    h.status = 503;
    await h.tick();
    assert.ok(h.session.sitePackets);
    h.api.storage.session.remove = async () => { throw Error("Session storage unavailable"); };
    await h.api.storage.local.set({ settings: stopped, failure: null });
    h.idle = "locked";
    await h.api.storage.local.set({ settings: { ...enabled, queueId: randomUUID() } });
    const restarted = harness({ storage: h.storage, session: h.session, wall: h.wall + 3000 });
    restarted.idle = "locked";
    await restarted.ready;
    assert.equal(restarted.requests.length, 0);
    assert.deepEqual(restarted.session, {});
  }
});

test("a lost acknowledgement retries the identical sealed packet exactly once after recovery", async () => {
  const h = harness({ platform: "chromium" });
  await h.ready;
  h.respond = () => { throw new TypeError("response lost after acceptance"); };
  await h.tick();
  h.respond = null;
  await recover(h);
  assert.equal(h.requests.length, 2);
  assert.deepEqual(Buffer.from(h.requests[1].options.body), Buffer.from(h.requests[0].options.body));
});

test("worker restart recovers an undelivered packet without resuming an old timing baseline", async () => {
  const h = harness();
  await h.ready;
  h.respond = () => { throw new TypeError("connection refused"); };
  await h.tick();
  const restarted = harness({ storage: structuredClone(h.storage), session: structuredClone(h.session), wall: h.wall + 20000 });
  restarted.idle = "locked";
  await restarted.ready;
  await recover(restarted);
  assert.deepEqual(visits(restarted), [[first, 5000, 5000]]);
  assert.deepEqual(Buffer.from(restarted.requests[0].options.body), Buffer.from(h.requests[0].options.body));
  restarted.idle = "active";
  await restarted.api.idle.onStateChanged.fire("active");
  await restarted.tick();
  assert.deepEqual(visits(restarted), [[first, 5000, 5000], [first, 5000, 90000]]);
});

test("upgrading a browser that showed Paused in 0.9.6 requires an explicit resume", async () => {
  const h = harness({ session: null, storage: { settings: enabled, failure: "offline" } });
  await h.ready;
  await h.tick();
  assert.equal(h.queries, 0);
  assert.equal(h.requests.length, 0);
  await h.api.storage.local.set({ settings: { ...enabled, queueId: randomUUID() }, failure: null });
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 10000]]);
});

test("new outages recover naturally even without session storage", async () => {
  const h = harness({ session: null });
  await h.ready;
  h.status = 503;
  await h.tick();
  h.status = 204;
  await h.tick();
  assert.deepEqual(visits(h), [[first, 5000, 5000], [first, 5000, 5000], [first, 5000, 10000]]);
  assert.deepEqual(h.storage, { settings: enabled, failure: null });
});

test("a browser rejecting session access still retries in memory without a disk queue", async () => {
  const h = harness();
  const denied = () => { throw new Error("session unavailable"); };
  h.api.storage.session = { get: denied, set: denied, remove: denied };
  await h.ready;
  h.status = 503;
  await h.tick();
  assert.deepEqual(h.storage, { settings: enabled, failure: "retrying" });
  h.status = 204;
  await recover(h);
  assert.deepEqual(visits(h), [[first, 5000, 5000], [first, 5000, 5000]]);
  assert.deepEqual(h.session, {});
});

test("while offline rapid switches cannot flood the listener or grow the session queue indefinitely", async () => {
  const h = harness();
  await h.ready;
  h.status = 503;
  for (let id = 2; id <= 32; id++) {
    h.advance(100);
    await h.activate(id, "https://short.example/");
  }
  assert.equal(h.requests.length, 1);
  assert.equal(h.session.sitePackets.packets.length, 12);
  h.status = 204;
  await recover(h);
  assert.equal(h.requests.length, 13);
  assert.deepEqual(h.session, {});
});

test("at 60 seconds packets expire, including across restart or a clock rollback", async () => {
  const h = harness();
  await h.ready;
  h.status = 503;
  await h.tick();
  for (const age of [60000, -1000]) {
    const restarted = harness({ storage: structuredClone(h.storage), session: structuredClone(h.session), wall: h.wall + age });
    restarted.idle = "locked";
    await restarted.ready;
    assert.deepEqual(restarted.session, {});
    assert.equal(restarted.requests.length, 0);
  }
  h.status = 204;
  h.idle = "locked";
  await h.tick(60000);
  assert.equal(h.requests.length, 1);
  assert.deepEqual(h.session, {});
});

for (const [status, failure] of [[401, "token"], [400, "update"]]) {
  test(`HTTP ${status} stops all sends, clears pending packets and requires explicit resume`, async () => {
    const h = harness();
    await h.ready;
    h.status = 503;
    await h.tick();
    h.status = status;
    await h.tick();
    assert.equal(h.storage.failure, failure);
    assert.deepEqual(h.session, {});
    assert.equal(h.alarm, null);
    assert.equal(h.api.tabs.onUpdated.fire, undefined);
    h.status = 204;
    await h.tick();
    assert.equal(h.requests.length, 2);
    await h.api.storage.local.set({ settings: enabled, failure: null });
    await h.tick();
    assert.deepEqual(visits(h).at(-1), [first, 5000, 20000]);
  });
}

test("pause aborts an in-flight send and ignores its late rejection", async () => {
  const h = harness();
  await h.ready;
  h.respond = async () => {
    await h.api.storage.local.set({ settings: { ...enabled, enabled: false }, failure: null });
    return { status: 401 };
  };
  await h.tick();
  assert.ok(h.requests[0].options.signal.aborted);
  assert.deepEqual(h.session, {});
  assert.equal(h.storage.failure, null);
  assert.equal(h.storage.settings.enabled, false);
});

test("pausing while session storage is saving cannot resurrect or deliver that packet", async () => {
  const h = harness();
  await h.ready;
  const started = Promise.withResolvers();
  const release = Promise.withResolvers();
  const write = h.api.storage.session.set;
  h.api.storage.session.set = async patch => {
    started.resolve();
    await release.promise;
    await write(patch);
  };
  const tick = h.tick();
  await started.promise;
  const pause = h.api.storage.local.set({ settings: { ...enabled, enabled: false } });
  release.resolve();
  await Promise.all([tick, pause]);
  assert.deepEqual(h.session, {});
  assert.equal(h.requests.length, 0);
});

test("replacing a token live or on restart never forwards an old packet", async () => {
  const h = harness();
  await h.ready;
  h.status = 503;
  await h.tick();
  const replacement = { token: randomUUID(), enabled: true };
  const restarted = harness({ session: structuredClone(h.session), storage: { settings: replacement }, wall: h.wall });
  await restarted.ready;
  assert.deepEqual(restarted.session, {});
  assert.equal(restarted.requests.length, 0);
  await h.api.storage.local.set({ settings: replacement, failure: null });
  assert.deepEqual(h.session, {});
  h.status = 204;
  await h.tick();
  assert.equal(h.requests.length, 2);
  assert.deepEqual(decrypt(h.requests[1], replacement.token), [first, 5000, 10000]);
});
