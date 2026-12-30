"use strict";
if (location.protocol !== "http:" || location.hostname !== "127.0.0.1" ||
    !/^\/lab\/[a-f0-9]{24}\/$/.test(location.pathname) || location.search || location.hash)
  throw new Error("Open the local fixture URL in a disposable profile");
const byId = id => document.getElementById(id);
const run = location.pathname.split("/")[2];
const key = "probe_" + run;
const scope = new URL("worker/", location.href).href;
const labels = ["Cookie (HttpOnly)", "localStorage", "IndexedDB", "Cache Storage",
                "Service Worker 注册", "Service Worker 控制", "Service Worker 消息", "HTTP 缓存"];
const roles = ["A", "B", "G"];
const message = {MATCH:"本空间标记", EMPTY:"空白", FOREIGN:"外来标记", UNEXPECTED:"已有标记",
                 MISSING:"标记缺失", UNKNOWN:"无法验证"};
const timeout = async operation => {
  let timer;
  try {
    return await Promise.race([operation(), new Promise((_, reject) => {
      timer = setTimeout(() => reject(new Error("timeout")), 6000);
    })]);
  } finally { clearTimeout(timer); }
};

async function idb(write) {
  // A blank observation may initialize the synthetic schema, never its value.
  const db = await new Promise((resolve, reject) => {
    const req = indexedDB.open(key, 1);
    req.onupgradeneeded = () => req.result.createObjectStore("markers");
    req.onsuccess = () => resolve(req.result);
    req.onerror = req.onblocked = () => reject(new Error("idb"));
  });
  try {
    return await new Promise((resolve, reject) => {
      const tx = db.transaction("markers", write ? "readwrite" : "readonly");
      const store = tx.objectStore("markers");
      const item = write ? store.add(write, "owner") : store.get("owner");
      tx.oncomplete = () => resolve(item.result ?? "empty");
      tx.onerror = tx.onabort = () => reject(new Error("idb transaction"));
    });
  } finally { db.close(); }
}

async function cacheItem(write) {
  if (!write && !await caches.has(key)) return "empty";
  const cache = await caches.open(key);
  const url = new URL("cache-item", location.href).href;
  if (write) return cache.put(url, new Response(write));
  const item = await cache.match(url);
  return item ? item.text() : "empty";
}

async function registration() {
  const reg = await navigator.serviceWorker.getRegistration(scope);
  if (!reg) return null;
  if (reg.scope !== scope || !reg.active || reg.installing || reg.waiting) throw new Error("scope");
  return reg.active;
}

async function workerLabel() {
  const worker = await registration();
  if (!worker) return "empty";
  return roles.find(role => worker.scriptURL === new URL("worker.js?" + role, location.href).href);
}

async function controlledFrame() {
  if (!navigator.serviceWorker) throw new Error("worker support");
  const frame = document.createElement("iframe");
  frame.hidden = true;
  try {
    await timeout(() => new Promise((resolve, reject) => {
      frame.onload = resolve;
      frame.onerror = reject;
      frame.src = scope + "control";
      document.body.append(frame);
    }));
    if (frame.contentWindow.location.href !== frame.src) throw new Error("frame");
    const controller = frame.contentWindow.navigator.serviceWorker.controller;
    if (!controller) return "empty";
    return roles.find(role => controller.scriptURL === new URL("worker.js?" + role, location.href).href);
  } finally { frame.remove(); }
}

let counts;
async function http(role) {
  if (navigator.serviceWorker?.controller) throw new Error("HTTP page must be uncontrolled");
  const before = Number(await local("count"));
  const value = await local("http-item", role);
  const after = Number(await local("count"));
  counts.push({before, after, kind:role ? "write" : "read"});
  if (!Number.isInteger(before) || !Number.isInteger(after) ||
      after - before !== (role || value === "empty" ? 1 : 0)) throw new Error("cache signal");
  return value;
}

async function workerMessage() {
  const worker = await registration();
  if (!worker) return "empty";
  if (!roles.some(role => worker.scriptURL === new URL("worker.js?" + role, location.href).href))
    throw new Error("worker");
  const challenge = crypto.getRandomValues(new Uint32Array(1))[0];
  const channel = new MessageChannel();
  try {
    return await timeout(() => new Promise((resolve, reject) => {
      channel.port1.onmessage = event => {
        if (event.data?.challenge !== challenge) reject(new Error("unexpected reply"));
        else resolve(event.data.marker);
      };
      worker.postMessage({kind:"probe", challenge}, [channel.port2]);
    }));
  } finally { channel.port1.close(); }
}

async function register(role) {
  const reg = await navigator.serviceWorker.register("worker.js?" + role, {scope});
  const worker = reg.installing || reg.waiting || reg.active;
  if (!worker || reg.scope !== scope) throw new Error("registration");
  if (worker.state !== "activated") await new Promise((resolve, reject) => {
    worker.addEventListener("statechange", () => {
      if (worker.state === "activated") resolve();
      if (worker.state === "redundant") reject(new Error("redundant"));
    });
  });
}

async function local(path, role) {
  const cookie = path === "cookie";
  const response = await fetch(path, {
    credentials: cookie ? "same-origin" : "omit",
    redirect: "error", mode: "same-origin",
    cache: cookie ? "no-store" : "default",
    method: cookie && role ? "POST" : "GET",
    body: cookie && role ? "" : undefined,
    headers: role ? {"X-Probe-Seed": role} : {}
  });
  if (!response.ok) throw new Error("fixture");
  return response.text();
}

const readers = [
  () => local("cookie"), () => localStorage.getItem(key) ?? "empty",
  () => idb(), () => cacheItem(), workerLabel, controlledFrame, workerMessage, () => http()
];
const writers = [
  role => local("cookie", role), role => localStorage.setItem(key, role),
  idb, cacheItem, register, null, null, http
];

async function observe(role, blank) {
  return Promise.all(readers.map(async read => {
    try {
      const value = await timeout(read);
      if (value === "empty") return blank ? "EMPTY" : "MISSING";
      if (!roles.includes(value)) return "UNKNOWN";
      if (value !== role) return "FOREIGN";
      return blank ? "UNEXPECTED" : "MATCH";
    } catch { return "UNKNOWN"; }
  }));
}

async function runProbe(action, role) {
  const initial = await observe(role, action !== "check");
  let rows = initial;
  // Never repair a failed check by rewriting a previous marker.
  if (action === "seed" && initial.every(x => x === "EMPTY")) {
    let failed = false;
    for (const write of writers) {
      if (!write) continue;
      try { await timeout(() => write(role)); }
      catch { failed = true; break; }
    }
    rows = await observe(role, false);
    if (failed) return {action, role, rows, status:"INCOMPLETE"};
  } else if (action === "seed") {
    return {action, role, rows, status:"REFUSED"};
  }
  const expected = action === "blank" ? "EMPTY" : "MATCH";
  const ok = rows.every(result => result === expected);
  return {action, role, rows, status:ok ? "OK" : "CHECK"};
}

let busy = false;
for (const button of document.querySelectorAll("button")) {
  button.addEventListener("click", async () => {
    const role = byId("role").value;
    if (busy) return;
    if (!roles.includes(role)) { byId("summary").textContent = "请先选择测试空间。"; return; }
    busy = true;
    document.querySelectorAll("button, select").forEach(el => el.disabled = true);
    byId("results").replaceChildren();
    byId("report").textContent = "";
    byId("summary").textContent = "正在本机核对…";
    try {
      counts = [];
      const result = await runProbe(button.id, role);
      result.counts = counts;
      result.rows.forEach((value, index) => {
        const row = byId("results").insertRow();
        row.insertCell().textContent = labels[index];
        const outcome = row.insertCell();
        outcome.dataset.result = value;
        outcome.textContent = message[value];
      });
      byId("summary").textContent = role + " · " + button.textContent + " · " + ({
        OK:"八项符合本步预期", CHECK:"发现差异，请逐项核对",
        REFUSED:"未确认空白，已拒绝写入", INCOMPLETE:"写入未完成，请保留现场"
      })[result.status];
      const latest = counts[counts.length - 1];
      if (latest) byId("summary").textContent += "。HTTP 资源计数 " + latest.before + " → " + latest.after;
      byId("report").textContent = JSON.stringify(result, null, 2);
    } finally {
      busy = false;
      document.querySelectorAll("button, select").forEach(el => el.disabled = false);
    }
  });
}
byId("role").addEventListener("change", () => {
  byId("results").replaceChildren();
  byId("report").textContent = "";
  byId("summary").textContent = "请选择核对步骤。";
});
