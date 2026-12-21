import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

async function openSettings(os, failure = null) {
  const elements = {};
  const button = id => elements[id] ??= { hidden: true, classList: { toggle() {} }, focus() {} };
  const settings = { token: "12345678-1234-4234-8234-123456789abc", enabled: true };
  const page = { grants: 0, allowed: false, button, storage: { settings, failure } };
  const browser = {
    runtime: { getPlatformInfo: async () => ({ os }) },
    permissions: {
      contains: async () => page.allowed,
      request: async access => {
        assert.equal(JSON.stringify(access), JSON.stringify({ origins: ["https://*/*"] }));
        page.grants++;
        return page.allowed = true;
      },
      remove: async () => { page.allowed = false; return true; }
    },
    storage: {
      local: { get: async () => page.storage, set: async patch => Object.assign(page.storage, patch) },
      onChanged: { addListener() {} }
    }
  };
  const form = { addEventListener(type, handler) { if (type === "submit") page.submit = handler; } };
  const document = { getElementById: button, querySelector: () => form };
  runInNewContext(readFileSync(new URL("../settings.js", import.meta.url), "utf8"), { browser, document, crypto });
  await new Promise(resolve => setImmediate(resolve));
  return page;
}

test("Android continuous HTTPS access requires a separate click and can be removed", async () => {
  const page = await openSettings("android");
  assert.equal(page.grants, 0);
  const grant = page.button("automatic");
  assert.equal(grant.hidden, false);
  await grant.onclick();
  assert.equal(page.grants, 1);
  assert.equal(page.allowed, true);
  await grant.onclick();
  assert.equal(page.allowed, false);
  await grant.onclick();
  await page.button("forget").onclick();
  assert.equal(page.allowed, false);
});

test("desktop has no request for page access", async () => {
  const page = await openSettings("linux");
  assert.equal(page.button("automatic").hidden, true);
  assert.equal(page.button("automatic").onclick, undefined);
});

test("every explicit resume starts an independent delivery queue", async () => {
  const page = await openSettings("linux");
  async function resume() {
    await page.button("pause").onclick();
    page.button("token").value = "";
    page.submit({ preventDefault() {} });
    await new Promise(resolve => setImmediate(resolve));
    return page.storage.settings.queueId;
  }
  const first = await resume();
  assert.ok(first);
  assert.notEqual(await resume(), first);
});

test("0.9.6 listener failures remain visibly paused until resumed", async () => {
  const page = await openSettings("linux", "offline");
  assert.equal(page.button("state").textContent, "Paused");
  assert.equal(page.button("submit").textContent, "Resume site time");
  assert.equal(page.button("pause").hidden, true);
});

test("an enabled companion waiting for the listener still offers Pause and Forget", async () => {
  const page = await openSettings("linux", "retrying");
  assert.equal(page.button("state").textContent, "Retrying");
  assert.match(page.button("status").textContent, /automatic/i);
  assert.equal(page.button("pause").hidden, false);
  assert.equal(page.button("forget").hidden, false);
  await page.button("pause").onclick();
  assert.equal(page.storage.settings.enabled, false);
  assert.equal(page.button("state").textContent, "Paused");
  await page.button("forget").onclick();
  assert.equal(page.storage.settings, null);
  assert.equal(page.button("state").textContent, "Off");
});

test("a protocol rejection explains the app update and allows explicit resume with the saved token", async () => {
  const page = await openSettings("linux", "update");
  assert.equal(page.button("state").textContent, "Paused");
  assert.match(page.button("status").textContent, /update Time Left/i);
  assert.equal(page.button("token").required, false);
  const saved = page.storage.settings.token;
  page.button("token").value = "";
  page.submit({ preventDefault() {} });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(page.storage.settings.token, saved);
  assert.equal(page.storage.failure, null);
  assert.equal(page.button("state").textContent, "On");
});

test("whitespace cannot clear a token rejection and silently reuse the rejected token", async () => {
  const page = await openSettings("android", "token");
  assert.equal(page.button("token").required, true);
  page.button("token").value = "   ";
  page.submit({ preventDefault() {} });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(page.storage.failure, "token");
  assert.equal(page.grants, 0);
});
