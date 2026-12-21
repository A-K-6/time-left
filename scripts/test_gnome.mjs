// Run the packaged handler without the Shell or access to a real window.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { runInNewContext } from "node:vm";

const source = readFileSync(new URL("../desktop/gnome/extension.js", import.meta.url), "utf8")
  .replace(/^import .*$/gm, "").replace("export default class", "class");

function focused({ mode = {}, overview = false, shield = false, idle = 0, missing = false } = {}) {
  const app = {
    get_app_info: () => missing ? null : { get_id: () => "editor.desktop", get_display_name: () => "Editor" },
    get_name: () => { throw Error("No title fallback"); },
  };
  const globals = {
    Extension: class {},
    Main: { sessionMode: { currentMode: "user", ...mode }, overview: { visible: overview }, screenShield: { active: shield } },
    global: { backend: { get_core_idle_monitor: () => ({ get_idletime: () => idle }) } },
    Shell: { WindowTracker: { get_default: () => ({ focus_app: app }) } },
  };
  return JSON.parse(runInNewContext(source + "\nnew TimeLeft().FocusedApp()", globals));
}

test("only the focused desktop entry survives the idle boundary", () => {
  assert.deepEqual(focused({ idle: 59_999 }), { id: "editor.desktop", name: "Editor" });
  assert.deepEqual(focused({ idle: 60_000 }), {});
  assert.deepEqual(focused({ missing: true }), {});
});

test("lock, user switching and greeter suppress a retained focused app", () => {
  for (const mode of [{ isLocked: true }, { isGreeter: true }, { currentMode: "gdm" }])
    assert.deepEqual(focused({ mode }), {});
});

test("the activities overview suspends app credit", () => {
  assert.deepEqual(focused({ overview: true }), {});
});

test("an active screen shield suppresses credit before the lock event", () => {
  assert.deepEqual(focused({ shield: true }), {});
});
