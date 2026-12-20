// Build an isolated Firefox Android directory without shipping page access on desktop.
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";

const source = name => new URL(name, import.meta.url);
const out = name => new URL("../dist/firefox-android/" + name, import.meta.url);
mkdirSync(out(""), { recursive: true });
const manifest = JSON.parse(readFileSync(source("manifest.json"), "utf8"));
manifest.permissions = ["activeTab", "scripting", "storage", "idle", "alarms"];
manifest.optional_host_permissions = ["https://*/*"];
manifest.browser_specific_settings.gecko_android = { strict_min_version: "142.0" };
delete manifest.background.service_worker;
writeFileSync(out("manifest.json"), JSON.stringify(manifest, null, 2) + "\n");
for (const name of ["background.js", "settings.html", "settings.css", "settings.js"]) {
  copyFileSync(source(name), out(name));
}
