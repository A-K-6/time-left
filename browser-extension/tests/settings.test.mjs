import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

async function openSettings(os) {
  const elements = {};
  const button = id => elements[id] ??= { hidden: true, classList: { toggle() {} } };
  const page = { grants: 0, allowed: false, button };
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
      local: { get: async () => ({ settings: { token: "fixture", enabled: true } }), set: async () => {} },
      onChanged: { addListener() {} }
    }
  };
  const document = { getElementById: button, querySelector: () => ({ addEventListener() {} }) };
  runInNewContext(readFileSync(new URL("../settings.js", import.meta.url), "utf8"), { browser, document });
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
