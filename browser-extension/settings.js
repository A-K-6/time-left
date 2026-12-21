"use strict";

const api = globalThis.browser ?? chrome;
const element = id => document.getElementById(id);
const form = document.querySelector("form");
const field = element("token");
let saved;

function message(text, error = false) {
  element("status").classList.toggle("error", error);
  element("status").textContent = text;
}

async function render() {
  const { settings, failure } = await api.storage.local.get(["settings", "failure"]);
  saved = settings?.token;
  const running = Boolean(saved && settings.enabled && (!failure || failure === "retrying"));
  const retrying = running && failure === "retrying";
  element("state").textContent = retrying ? "Retrying" : running ? "On" : saved ? "Paused" : "Off";
  element("pause").hidden = !running;
  element("forget").hidden = !saved;
  form.hidden = running;
  field.required = !saved || failure === "token";
  field.placeholder = field.required ? "Paste token from the app" : "Saved on this browser";
  element("submit").disabled = false;
  element("submit").textContent = saved ? "Resume site time" : "Enable site time";
  if (failure === "token") message("Token rejected. Paste the current token from Time Left.", true);
  else if (failure === "update") message("Update Time Left on this device to 0.9.7 or later, then resume site time.", true);
  else if (retrying) message("Open Time Left and check that Sites is on. Delivery retries automatically for up to a minute per interval.", true);
  else if (running) message("Counting eligible tabs while this browser is active. Check totals in Time Left.");
  else if (saved) message("Timing is paused. Resume with your saved token or paste a new one.");
  else message("Connect this browser to Time Left to count active time by site.");
}

async function save(settings) {
  try {
    await api.storage.local.set({ settings, failure: null });
    field.value = "";
    await render();
  } catch {
    message("Couldn’t save. Check the extension’s storage access and try again.", true);
  }
}

form.addEventListener("submit", event => {
  event.preventDefault();
  const token = field.value.trim().toLowerCase() || (!field.required && saved);
  if (!token || !/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(token)) {
    message("Paste the full token shown in Time Left.", true);
    field.focus();
    return;
  }
  // A failed session-storage cleanup must not resurrect deliveries after a pause.
  save({ enabled: true, token, queueId: crypto.randomUUID() });
});
element("pause").onclick = () => save({ enabled: false, token: saved });
const httpsAccess = { origins: ["https://*/*"] };
let android = false;
let granted = false;
async function showAccess() {
  granted = await api.permissions.contains(httpsAccess);
  element("automatic").textContent = granted ? "Remove automatic HTTPS access" : "Allow automatic HTTPS timing";
  element("automatic").hidden = false;
}
element("forget").onclick = async () => {
  await save(null);
  if (android) {
    try {
      await api.permissions.remove(httpsAccess);
      await showAccess();
      if (granted) message("Remove HTTPS access in Firefox extension settings.", true);
    } catch {
      message("Check the extension’s HTTPS access in Firefox settings.", true);
    }
  }
};
api.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && ("settings" in changes || "failure" in changes)) render();
});
api.runtime.getPlatformInfo().then(async ({ os }) => {
  if (os !== "android") return;
  android = true;
  element("android").hidden = false;
  if (!api.permissions?.request) return;
  element("automatic").onclick = async () => {
    try {
      if (granted) await api.permissions.remove(httpsAccess);
      else await api.permissions.request(httpsAccess);
      await showAccess();
    } catch {
      message("Couldn’t change website access. Check Firefox extension settings.", true);
    }
  };
  await showAccess();
}).catch(() => message("Check website permissions in Firefox extension settings.", true));
render().catch(() => message("Couldn’t read extension settings.", true));
