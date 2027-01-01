"use strict";
const key = location.hash.slice(1) || sessionStorage.getItem("sitr") || "";
sessionStorage.setItem("sitr", key);
document.cookie = "sitr=" + key + "; path=/report/; SameSite=Strict";
history.replaceState(null, "", "/");

const $ = (id) => document.getElementById(id);
/** Builds an element. Text always goes in as text, never as HTML: names heard on the air come from strangers. */
function el(tag, props = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === "class") e.className = v;
    else if (k.startsWith("on")) e[k] = v;
    else if (k in e && k !== "list") e[k] = v;
    else e.setAttribute(k, v);
  }
  for (const kid of kids.flat()) if (kid !== null && kid !== undefined && kid !== false) e.append(kid);
  return e;
}

async function call(path, body) {
  const r = await fetch("/api/" + path, { method: body === undefined ? "GET" : "POST", headers: { "X-Sitr-Key": key }, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await r.text();
  if (!r.ok) throw new Error(text || "SITR did not answer.");
  return (r.headers.get("Content-Type") || "").includes("json") ? JSON.parse(text) : text;
}
let toastTimer;
function toast(msg) {
  $("toast").textContent = msg;
  $("toast").hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($("toast").hidden = true), 6000);
}
const act = (path, body) => call(path, body || {}).then((r) => { refresh(); return r; }).catch((e) => toast(e.message));

const VIEWS = [["leads", "To check"], ["clusters", "Clusters"], ["wifi", "Wi-Fi"], ["network", "Client network"], ["bluetooth", "Bluetooth"], ["spectrum", "Spectrum"], ["sound", "Ultrasound"], ["report", "Job and report"], ["settings", "Settings"]];
const RESOLUTIONS = { OPEN: "Not yet resolved", CLEARED: "Found: not malicious", EXPECTED: "Known, expected here", NOT_FOUND: "Could not locate", THREAT: "Found: suspected device" };
let view = "leads", state = null, home = null, tab = "clusters", wifiTab = "aps", picked = null, drawn = "";
const sorts = {};
let mics = { mics: [], missing: "" }, micPick = "";
let nets = { adapters: [], networks: [] }, permitted = false;
const setup = { card: "", lan: false, phase: "ROOM", wifi: true, bt: true, sdr: "", preset: "FULL" };

// ---------- jobs ----------

async function showHome() {
  home = await call("jobs");
  $("version").textContent = home.version;
  if (home.open) return refresh();
  state = null;
  $("nav").replaceChildren();
  $("capture").replaceChildren();
  $("detail").hidden = true;
  const title = el("input", { type: "text", placeholder: "Site or job name", maxLength: 120, id: "title" });
  const make = (demo) => act("new", { title: title.value || (demo ? "Demo site" : ""), demo }).then(() => (view = "leads"));
  const hw = home.hardware;
  const missing = [];
  if (!hw.wifi.length) missing.push("No Wi-Fi card was found.");
  if (!hw.bt.length) missing.push("No Bluetooth adapter was found.");
  if (!hw.browser) missing.push("Reports will be web pages only. For PDFs, install Chromium: sudo dnf install chromium");
  $("main").replaceChildren(
    el("h1", {}, "Jobs"),
    el("p", { class: "sub" }, "Each job keeps its captures, your notes and its report together on this laptop."),
    el("form", { class: "card", onsubmit: (e) => { e.preventDefault(); make(false); } },
      el("label", { class: "field" }, "New job", el("div", { class: "row" }, el("div", { style: "flex:1;min-width:220px" }, title), el("button", { class: "go" }, "Create job"), el("button", { type: "button", onclick: () => make(true) }, "Try the demo")))),
    missing.length ? el("p", { class: "warntext" }, missing.join(" ")) : null,
    home.jobs.length ? el("table", {}, el("tbody", {}, home.jobs.map((j) =>
      el("tr", { onclick: () => act("open", { id: j.id }) },
        el("td", {}, el("button", { class: "plain", style: "color:var(--ink)" }, j.title), j.demo ? el("span", { class: "tag" }, "Demo") : null),
        el("td", { class: "dimt" }, new Date(j.created).toLocaleString()),
        el("td", { class: "dimt num" }, `${j.aps} access points, ${j.clients} clients, ${j.ble} Bluetooth`),
        el("td", {}, el("button", { onclick: (e) => { e.stopPropagation(); sureDelete(e.target, j); } }, "Delete")))))) : el("p", { class: "empty" }, "No jobs yet."),
    el("h2", {}, "Settings"), wigleSettings(),
  );
}
function sureDelete(button, job) {
  if (button.dataset.sure) return act("delete", { id: job.id }).then(showHome);
  button.dataset.sure = "1";
  button.textContent = "Delete for good?";
  button.className = "stop";
}

// ---------- side panel ----------

function side() {
  const open = state.leads.filter((l) => l.resolution === "OPEN" && l.priority !== "LOW").length;
  const count = { leads: open, wifi: state.aps.length + state.clients.length, bluetooth: state.ble.length, spectrum: state.rf.length, sound: state.sound.running ? "listening" : state.sound.tones.length, network: state.scans.reduce((n, s) => n + s.hosts.length, 0) };
  $("nav").replaceChildren(...VIEWS.map(([id, name]) => el("button", { class: view === id ? "on" : "", "aria-current": view === id ? "page" : "false", onclick: () => { view = id; drawn = ""; $("detail").hidden = true; picked = null; $("main").scrollTop = 0; netAge = 0; render(true); refresh(); } },
    name, count[id] ? el("span", { class: "n" + (id === "leads" ? " warn" : "") }, count[id]) : null)));
}
let captureShape = "";
function capturePanel() {
  const shape = state.capturing ? "live" : "setup" + JSON.stringify([setup, nets, permitted, state.lan.running]);
  if (shape !== captureShape || !state.capturing && !$("capture").firstChild) {
    captureShape = shape;
    $("capture").replaceChildren(...(state.capturing ? livePanel() : setupPanel()));
  }
  if (state.capturing) updateLive();
}
function setupPanel() {
  const hw = home.hardware, demo = state.job.demo;
  const set = (k, v) => { setup[k] = v; capturePanel(); };
  const old = $("zone") ? $("zone").value : state.job.zone;
  const receivers = [["", "None"]];
  if (hw.rtl || demo) receivers.push(["SDR_24M_1_7G", "RTL-SDR, 24 MHz to 1.7 GHz"]);
  if (hw.hackrf && !demo) receivers.push(["SDR_1M_6G", "HackRF, 1 MHz to 6 GHz"]);
  const pick = (k, opts) => el("select", { onchange: (e) => set(k, e.target.value) }, opts.map(([v, t]) => el("option", { value: v, selected: setup[k] === v }, t)));
  const cards = nets.adapters;
  // An adapter that is not on a network is the one to spare for listening.
  const card = cards.find((c) => c.name === setup.card) || cards.find((c) => !c.network) || cards[0];
  const wifi = card && card.name;
  const site = nets.networks.find((n) => n.iface !== (setup.wifi ? wifi : ""));
  const bt = demo ? 0 : hw.bt[0];
  return [
    el("div", { class: "seg", role: "group", "aria-label": "Where are you?" },
      el("button", { class: setup.phase === "BASELINE" ? "on" : "", onclick: () => set("phase", "BASELINE") }, "Outside"),
      el("button", { class: setup.phase === "ROOM" ? "on" : "", onclick: () => set("phase", "ROOM") }, "In the room")),
    setup.phase === "ROOM" ? el("label", { class: "field" }, "Room", el("input", { type: "text", id: "zone", value: old, maxLength: 60, placeholder: "Living room" })) : el("p", { class: "meter", style: "margin:0" }, "Capture outside first. Signals heard there are compared with the room."),
    el("label", { class: "check" }, el("input", { type: "checkbox", checked: setup.wifi && !!wifi, disabled: !wifi, onchange: (e) => set("wifi", e.target.checked) }), "Wi-Fi monitor mode"),
    cards.length > 1 && setup.wifi ? el("label", { class: "field" }, "Listen with", el("select", { onchange: (e) => set("card", e.target.value) }, cards.map((c) => el("option", { value: c.name, selected: c === card }, c.name + (c.network ? `, on ${c.network}` : ", not connected"))))) : null,
    el("label", { class: "check" }, el("input", { type: "checkbox", checked: setup.bt && bt !== undefined, disabled: bt === undefined, onchange: (e) => (setup.bt = e.target.checked) }), "Bluetooth"),
    site ? el("label", { class: "check", title: "This sends packets on the network. Only with the client's permission." }, el("input", { type: "checkbox", checked: setup.lan && permitted, onchange: (e) => { permitted = permitted || e.target.checked; set("lan", e.target.checked); } }), el("span", {}, `Also scan ${site.label}`, el("small", { class: "dimt", style: "display:block" }, "Sends packets. Needs the client's permission."))) : null,
    el("label", { class: "field" }, "Spectrum receiver", pick("sdr", receivers)),
    setup.sdr && !demo ? el("label", { class: "field" }, "Range", pick("preset", [["FULL", "Everything it can hear"], ["HOTTEST", "Bands most used by bugs"], ["AUDIO", "36 MHz to 1.5 GHz"]])) : null,
    el("button", { class: "go", onclick: () => act("start", { phase: setup.phase, zone: $("zone") ? $("zone").value : "", wifi: setup.wifi && wifi ? wifi : "", bt: setup.bt && bt !== undefined ? bt : null, sdr: setup.sdr, preset: setup.preset, lan: setup.lan && permitted && site ? site.iface : "" }) }, "Start capture"),
    demo || !setup.wifi || (card && !card.network) ? null : el("p", { class: "meter", style: "margin:0" }, "Wi-Fi internet is off while monitor mode runs. It comes back when you stop."),
    state.radio.message || state.sdr.message ? el("p", { class: "warntext", id: "problem", style: "margin:0" }, state.radio.message, " ", state.sdr.message) : null,
  ].filter(Boolean);
}
function livePanel() {
  return [el("div", { class: "live" }, state.phase === "BASELINE" ? "Capturing outside" : "Capturing" + (state.job.zone ? ": " + state.job.zone : "")), el("div", { class: "meter", id: "meter" }), el("div", { class: "warntext", id: "problem" }), el("button", { class: "stop", onclick: (e) => { e.target.disabled = true; e.target.textContent = "Stopping…"; act("stop"); } }, "Stop capture")];
}
function updateLive() {
  const r = state.radio, s = state.sdr, last = state.job.captures.at(-1);
  const sec = last ? Math.round((state.now - last.start) / 1000) : 0;
  const line = (...x) => el("div", {}, ...x);
  $("meter").replaceChildren(...[
    line("Time ", el("b", {}, `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, "0")}`)),
    r.wifi ? line("Wi-Fi channel ", el("b", {}, r.channel), r.locked ? " (held)" : "") : null,
    r.wifi && r.wifiQuiet > 20 ? el("div", { class: "warntext" }, `No Wi-Fi heard for ${r.wifiQuiet} s`) : null,
    r.bt ? line("Bluetooth ", el("b", {}, r.btQuiet > 20 ? `quiet for ${r.btQuiet} s` : "listening")) : null,
    state.lan.running ? line("Network scan ", el("b", {}, `${Math.round(state.lan.progress * 100)}%`)) : null,
    s.running ? line("Spectrum ", el("b", {}, `${Math.round(s.progress * 100)}%`), s.paused ? ", paused while locating" : `, ${s.sweeps} full scans`) : null,
  ].filter(Boolean));
  $("problem").textContent = [r.message, s.message].filter(Boolean).join(" ");
}

// ---------- pages ----------

function table(id, cols, rows, open) {
  const s = sorts[id] || (sorts[id] = { by: Math.max(0, cols.findIndex((c) => c.first)), down: cols.some((c) => c.first) });
  const val = (r) => { const v = cols[s.by].sort ? cols[s.by].sort(r) : cols[s.by].get(r); return v === null || v === undefined ? (typeof v === "number" ? 0 : -999) : v; };
  const sorted = [...rows].sort((a, b) => { const x = val(a), y = val(b); const c = typeof x === "number" && typeof y === "number" ? x - y : String(x).localeCompare(String(y)); return s.down ? -c : c; });
  return el("table", {}, el("thead", {}, el("tr", {}, cols.map((c, i) => el("th", { "aria-sort": i === s.by ? (s.down ? "descending" : "ascending") : "none", onclick: () => { sorts[id] = { by: i, down: i === s.by ? !s.down : !!c.first }; render(true); } }, c.name + (i === s.by ? (s.down ? " ↓" : " ↑") : ""))))),
    el("tbody", {}, sorted.map((r) => el("tr", { class: state.capturing && state.now - r.last > 60000 ? "gone" : "", onclick: open ? () => open(r) : null }, cols.map((c) => el("td", { class: c.cls || "" }, c.show ? c.show(r) : c.get(r) ?? ""))))));
}
const strength = { name: "Signal", first: true, cls: "num", get: (r) => r.rssi, sort: (r) => r.rssi ?? -999, show: (r) => (r.rssi === null ? "" : [el("span", { class: "bar", style: `width:${Math.max(3, Math.min(60, (r.rssi + 100) * 0.9))}px` }), r.rssi]) };
const maxCol = { name: "Strongest", cls: "num", get: (r) => r.max, sort: (r) => r.max ?? -999 };
const outsideCol = { name: "Outside", cls: "num", get: (r) => r.outside, sort: (r) => r.outside ?? -999 };
const flag = (r) => (r.flag ? el("span", { class: "flagged", title: "To check" }, "⚑ ") : null);

const pages = {
  leads() {
    const bad = state.leads.some((l) => l.resolution === "THREAT"), open = state.leads.some((l) => ["OPEN", "NOT_FOUND"].includes(l.resolution) && l.priority !== "LOW");
    return [
      el("h1", {}, state.job.title),
      el("div", { class: "card bluf" + (bad ? " bad" : open ? " open" : "") }, state.bluf),
      state.leads.length ? el("p", { class: "sub" }, "Find each item, then record what it was. Your answers become the on-site results in the report.") : el("p", { class: "empty" }, state.job.captures.length ? "Nothing flagged so far." : "Start a capture to see what is around you."),
      ...state.leads.map((l) => {
        const note = el("input", { type: "text", placeholder: "What it was", value: l.note, maxLength: 500, "aria-label": "Note for " + l.id, onchange: (e) => act("mark", { key: l.key, resolution: sel.value, note: e.target.value }) });
        const sel = el("select", { "aria-label": "Result for " + l.id, onchange: (e) => act("mark", { key: l.key, resolution: e.target.value, note: note.value }) }, Object.entries(RESOLUTIONS).map(([v, t]) => el("option", { value: v, selected: v === l.resolution }, t)));
        const mac = /^(?:AP|STA|BLE|LAN):((?:[0-9A-F]{2}:){5}[0-9A-F]{2})$/.exec(l.key);
        return el("div", { class: "lead" + (["CLEARED", "EXPECTED"].includes(l.resolution) ? " done" : "") },
          el("div", {}, el("span", { class: "tag " + l.priority }, { HIGH: "High", MEDIUM: "Medium", LOW: "Low" }[l.priority]), el("div", { class: "dimt" }, l.source)),
          el("div", {}, el("h3", {}, l.id), el("p", {}, [l.maker, l.signal === "n/a" ? "" : l.source === "RF" ? l.signal : l.signal + " dBm"].filter(Boolean).join(", ")), el("p", {}, l.why)),
          el("div", { class: "act" }, sel, note, mac && [state.aps, state.clients, state.ble].some((x) => x.some((d) => d.mac === mac[1])) ? el("button", { onclick: () => pick(mac[1]) }, "Find it") : null,
            l.rfHz ? el("button", { onclick: () => { view = "spectrum"; drawn = ""; render(true); locate({ receiver: l.key.split(":")[1], hz: String(l.rfHz) }); } }, "Locate") : null));
      }),
    ];
  },
  clusters() {
    const show = tab === "clusters";
    return [
      el("h1", {}, "Clusters"),
      el("div", { class: "tabs" }, el("button", { class: show ? "on" : "", onclick: () => { tab = "clusters"; drawn = ""; render(true); } }, "Connected to"), el("button", { class: show ? "" : "on", onclick: () => { tab = "looking"; drawn = ""; render(true); } }, "Looking for")),
      el("p", { class: "sub" }, show ? "Each box is an access point. The lines lead to the devices exchanging data with it." : "Devices not connected to anything, and the networks they are asking for. A device that names a network has usually joined it before."),
      el("p", { class: "legend" }, el("i", { style: "background:var(--client);margin-left:0" }), "Client network", el("i", { style: "background:var(--other)" }), "Other", el("i", { style: "background:var(--lead)" }), "To check"),
      state.job.clientNetworks.length ? null : el("p", { class: "warntext" }, "Mark the client's networks on the Wi-Fi page to color them blue."),
      el("div", { id: "drawing" }),
    ];
  },
  wifi() {
    const aps = wifiTab === "aps";
    return [
      el("h1", {}, "Wi-Fi"),
      el("div", { class: "tabs" }, el("button", { class: aps ? "on" : "", onclick: () => { wifiTab = "aps"; render(true); } }, `Access points (${state.aps.length})`), el("button", { class: aps ? "" : "on", onclick: () => { wifiTab = "clients"; render(true); } }, `Client devices (${state.clients.length})`)),
      aps ? table("aps", [
        { name: "Network", get: (r) => r.ssid, show: (r) => [flag(r), r.ssid || el("span", { class: "dimt" }, "Hidden"), r.client ? [" ", el("span", { class: "tag client" }, "Client")] : ""].flat() },
        { name: "Address", cls: "mac", get: (r) => r.mac }, { name: "Maker", get: (r) => r.maker }, { name: "Ch", cls: "num", get: (r) => r.ch }, { name: "Band", cls: "num", get: (r) => r.band }, { name: "Security", cls: "sec", get: (r) => r.security },
        { name: "Devices", cls: "num", get: (r) => r.members }, strength, maxCol, outsideCol], state.aps, (r) => pick(r.mac))
        : table("clients", [
          { name: "Address", cls: "mac", get: (r) => r.mac, show: (r) => [flag(r), r.mac] }, { name: "Maker", get: (r) => r.maker },
          { name: "Connected to", get: (r) => r.ssid, show: (r) => (r.bssid ? [r.ssid || "Hidden network", r.client ? [" ", el("span", { class: "tag client" }, "Client")] : ""].flat() : el("span", { class: "dimt" }, "Nothing")) },
          { name: "Looking for", get: (r) => r.asks.join(", ") }, { name: "Frames", cls: "num", get: (r) => r.frames }, strength, maxCol, outsideCol], state.clients, (r) => pick(r.mac)),
    ];
  },
  network() {
    const l = state.lan, one = !state.job.demo && nets.adapters.length < 2;
    return [
      el("h1", {}, "Client network"),
      el("p", { class: "sub" }, "Lists the devices on a network this laptop has joined and flags camera-like ones. It also shows which of them were heard on the air."),
      el("div", { class: "card" },
        el("label", { class: "check" }, el("input", { type: "checkbox", checked: permitted, onchange: (e) => { permitted = e.target.checked; render(true); } }), "I have permission to scan this network. The scan sends packets, but never logs in or reads traffic."),
        l.running ? el("div", { class: "row", style: "margin-top:12px" }, el("b", {}, `${Math.round(l.progress * 100)}%`), l.phase, el("button", { onclick: () => act("scanstop") }, "Stop scan"))
          : nets.networks.length ? el("div", { class: "row", style: "margin-top:12px" }, nets.networks.map((n) => el("button", { class: "go", disabled: !permitted, onclick: () => act("scan", { iface: n.iface }) }, `Scan ${n.label}`)), el("span", { class: "dimt" }, nets.networks.map((n) => n.ip).join(", ")))
            : el("p", { class: "warntext", style: "margin:12px 0 0" }, state.capturing && one ? "The Wi-Fi adapter is busy capturing. Stop the capture, wait for the laptop to rejoin the client's Wi-Fi, then scan. With a second adapter you can do both at once." : "This laptop is not on a network. Join the client's Wi-Fi from the desktop, or plug in a cable."),
        l.message ? el("p", { class: "warntext", style: "margin:12px 0 0" }, l.message) : null),
      ...state.scans.flatMap((n, i) => [
        el("div", { class: "row", style: "justify-content:space-between" }, el("h2", {}, n.network), el("span", { class: "dimt" }, `${n.ip}, scanned ${new Date(n.at).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })} `, el("button", { class: "plain", onclick: () => act("scandelete", { at: n.at }) }, "Remove"))),
        table("lan" + i, [
          { name: "Address", first: false, cls: "num", get: (r) => r.ip, sort: (r) => r.sort, show: (r) => [flag(r), r.ip] }, { name: "Hardware address", cls: "mac", get: (r) => r.mac }, { name: "Maker", get: (r) => r.maker },
          { name: "Name", get: (r) => r.name || (r.gateway ? "Router" : "") }, { name: "Services", get: (r) => r.services }, { name: "On the air", get: (r) => (r.air ? "Yes" : "") }, { name: "Why flagged", get: (r) => r.why }], n.hosts.map((h) => ({ ...h, last: state.now }))),
      ]),
      state.scans.length ? [el("h2", {}, "Map"), el("div", { id: "drawing" })] : null,
    ].flat();
  },
  bluetooth: () => [
    el("h1", {}, "Bluetooth"),
    el("p", { class: "sub" }, "Many phones change address every few minutes, so one device can appear more than once."),
    table("ble", [
      { name: "Name", get: (r) => r.name || r.type, show: (r) => [flag(r), r.name || el("span", { class: "dimt" }, "No name")] }, { name: "Type", get: (r) => r.type }, { name: "Address", cls: "mac", get: (r) => r.mac }, { name: "Maker", get: (r) => r.maker },
      { name: "Heard", cls: "num", get: (r) => r.count }, strength, maxCol, outsideCol], state.ble, (r) => pick(r.mac)),
  ],
  spectrum: () => [
    el("h1", {}, "Spectrum"),
    state.locate.running ? el("div", { id: "locating" }) : null,
    state.locate.message && !state.locate.running ? el("p", { class: "warntext" }, state.locate.message) : null,
    state.rf.length ? el("p", { class: "sub" }, "Click a signal on the chart, or Locate in the list, to walk it down by its strength." + (state.sdr.running && !state.sdr.paused ? " The scan pauses meanwhile." : "")) : null,
    el("div", { id: "drawing", class: "aim", onclick: (e) => aim(e, false), onmousemove: hover, onmouseleave: unhover }),
    state.rf.length ? table("rf", [
      { name: "MHz", cls: "num", get: (r) => r.mhz, sort: (r) => +r.mhz, show: (r) => [r.check ? el("span", { class: "flagged" }, "⚑ ") : null, r.mhz] }, { name: "Over noise", first: true, cls: "num", get: (r) => r.snr, show: (r) => r.snr + " dB" }, { name: "Scans", cls: "num", get: (r) => r.hits },
      { name: "Vs outside", get: (r) => ({ NEW: "New here", STRONGER: "Stronger here", SAME: "Same", NONE: "" }[r.versus]) }, { name: "Band", get: (r) => r.band }, { name: "Notes", get: (r) => r.notes },
      { name: "", get: () => "", show: (r) => el("button", { onclick: () => locate({ receiver: r.receiver, hz: String(r.hz) }) }, "Locate") }], state.rf.map((r) => ({ ...r, last: state.now })))
      : el("p", { class: "empty" }, "Pick a spectrum receiver on the left and start a capture. An RTL-SDR or HackRF is needed."),
  ],
  sound() {
    const s = state.sound, on = s.running, place = (phase) => () => { setup.phase = phase; captureShape = ""; render(true); };
    const start = () => act("listen", { mic: micPick || (mics.mics[0] || {}).device || "", phase: setup.phase, zone: $("soundroom") ? $("soundroom").value : "" });
    return [
      el("h1", {}, "Ultrasound"),
      el("p", { class: "sub" }, "Uses the microphone to find sounds too high to hear, from 17 kHz up, such as tracking beacons and motion sensors. Only frequencies and levels are kept. No sound is recorded."),
      el("div", { class: "card" },
        on ? el("div", { class: "row" }, el("span", { class: "live" }, "Listening " + (s.phase === "BASELINE" ? "outside" : s.zone ? "in " + s.zone : "in the room")), el("span", { class: "dimt" }, s.mic), el("button", { class: "stop", onclick: (e) => { e.target.disabled = true; act("listenstop"); } }, "Stop listening"))
          : el("div", { class: "grid" },
            el("div", { class: "seg", style: "align-self:end", role: "group", "aria-label": "Where are you?" }, el("button", { class: setup.phase === "BASELINE" ? "on" : "", onclick: place("BASELINE") }, "Outside"), el("button", { class: setup.phase === "ROOM" ? "on" : "", onclick: place("ROOM") }, "In the room")),
            setup.phase === "ROOM" ? el("label", { class: "field" }, "Room", el("input", { type: "text", id: "soundroom", value: state.job.zone, maxLength: 60, placeholder: "Living room" })) : null,
            mics.mics.length ? el("label", { class: "field" }, "Microphone", el("select", { onchange: (e) => (micPick = e.target.value) }, mics.mics.map((m) => el("option", { value: m.device, selected: m.device === micPick }, m.name)))) : null,
            el("div", { style: "align-self:end" }, el("button", { class: "go", disabled: !mics.mics.length, onclick: start }, "Start listening"))),
        s.message ? el("p", { class: on ? "meter" : "warntext", style: "margin:12px 0 0" }, s.message) : null,
        !on && !mics.mics.length ? el("p", { class: "warntext", style: "margin:12px 0 0" }, mics.missing || "No microphone was found. Plug one in, or turn on the laptop's own.") : null),
      on ? el("div", { id: "soundlive" }) : null,
      s.reach && !on ? el("p", { class: "sub" }, s.reach) : null,
      s.tones.length ? table("sound", [
        { name: "kHz", cls: "num", get: (r) => r.hz, show: (r) => [r.check ? el("span", { class: "flagged" }, "⚑ ") : null, r.khz + (r.wide ? " (broad)" : "")] },
        { name: "Over noise", first: true, cls: "num", get: (r) => r.over, show: (r) => r.over + " dB" }, { name: "Heard for", cls: "num", get: (r) => r.heard, show: (r) => r.sec },
        { name: "Vs outside", get: (r) => ({ NEW: "New here", STRONGER: "Stronger here", SAME: "Same", NONE: "" }[r.versus]) }, { name: "Room", get: (r) => r.zones }, { name: "What usually makes it", get: (r) => r.usual },
        { name: "", get: () => "", show: (r) => (on ? el("button", { onclick: () => { act("track", { hz: r.hz, wide: r.wide }); $("main").scrollTop = 0; } }, "Find it") : null) }], s.tones.map((t) => ({ ...t, last: state.now })))
        : el("p", { class: "empty" }, on && s.phase === "BASELINE" ? "Listening for the outside reference. Sounds found here are compared with the room." : s.seconds ? "No ultrasonic sound has stood out from the noise." : "Listen outside first if you can, then in each room for a few minutes. Hold the laptop still, then move it around the room."),
      !on && (s.seconds || s.baseline) ? el("p", { class: "row dimt" }, s.baseline ? `Outside reference: ${s.baselineSeconds} s.` : "No outside reference yet.", s.baseline ? el("button", { class: "plain", onclick: () => act("soundclear", { outside: true }) }, "Clear reference") : null, s.seconds ? el("button", { class: "plain", onclick: () => act("soundclear", {}) }, "Clear room results") : null) : null,
    ];
  },
  settings: () => [el("h1", {}, "Settings"), wigleSettings()],
  report() {
    const j = state.job, put = (k) => (e) => act("job", { [k]: e.target.value });
    const names = [...new Set([...state.aps.map((a) => a.ssid).filter(Boolean), ...j.clientNetworks])].sort((a, b) => a.localeCompare(b));
    const scope = [["wholeSite", "Every room was swept"], ["physical", "Physical search done"], ["thermal", "Thermal inspection done"], ["nljd", "NLJD used"], ["wired", "Wired lines tested"], ["vehicle", "Vehicle inspected"], ["phonesOff", "Phones on site were off"]];
    return [
      el("h1", {}, "Job and report"),
      el("div", { class: "card" }, el("div", { class: "row" },
        el("button", { class: "go", onclick: (e) => { e.target.disabled = true; e.target.textContent = "Building…"; act("report").then((name) => { drawn = ""; render(true); if (name) window.open("/report/" + name, "_blank"); }); } }, "Build report"),
        el("button", { onclick: () => act("folder") }, "Open report folder"), el("button", { onclick: () => call("close", {}).then(showHome).catch((e) => toast(e.message)) }, "Close job")),
        el("p", { class: "meter", style: "margin:10px 0 0" }, state.reportStatus || "Makes a PDF and CSV files of everything heard.")),
      el("div", { class: "grid" },
        el("label", { class: "field" }, "Site or job name", el("input", { type: "text", value: j.title, maxLength: 120, onchange: put("title") })),
        el("label", { class: "field" }, "Operator", el("input", { type: "text", value: j.operator, maxLength: 120, onchange: put("operator") }))),
      el("h2", {}, "The client's networks"),
      names.length ? el("div", { class: "grid", style: "gap:6px 14px" }, names.map((n) => el("label", { class: "check" }, el("input", { type: "checkbox", checked: j.clientNetworks.includes(n), onchange: (e) => act("job", { clientNetworks: e.target.checked ? [...state.job.clientNetworks, n] : state.job.clientNetworks.filter((x) => x !== n) }) }), n))) : el("p", { class: "dimt" }, "Networks appear here once a Wi-Fi capture has heard them."),
      el("h2", {}, "What else was done"),
      el("p", { class: "sub" }, "Anything left off is listed in the report as not performed."),
      el("div", { class: "grid", style: "gap:6px 14px" }, scope.map(([k, t]) => el("label", { class: "check" }, el("input", { type: "checkbox", checked: j.scope[k], onchange: (e) => act("job", { scope: { [k]: e.target.checked } }) }), t))),
      el("h2", {}, "Notes for the report"),
      el("textarea", { value: j.notes, "aria-label": "Notes for the report", onchange: put("notes") }),
      el("h2", {}, "Captures"),
      j.captures.length ? el("table", {}, el("tbody", {}, j.captures.map((c) => el("tr", { style: "cursor:default" }, el("td", {}, c.phase === "BASELINE" ? "Outside" : c.zone || "Room"), el("td", { class: "num" }, new Date(c.start).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }) + "–" + new Date(c.end).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })), el("td", { class: "dimt" }, [c.wifi && "Wi-Fi", c.bt && "Bluetooth", c.sdr && "Spectrum"].filter(Boolean).join(", ")))))) : el("p", { class: "dimt" }, "None yet."),
    ];
  },
};

function render(force) {
  if (!state) return;
  side();
  capturePanel();
  detail();
  // A page being typed in or chosen from is left alone.
  const busy = $("main").contains(document.activeElement) && /^(INPUT|SELECT|TEXTAREA)$/.test(document.activeElement.tagName);
  if (!force && (busy || ["report", "settings"].includes(view))) return;
  const top = $("main").scrollTop, old = $("drawing"), ear = $("soundlive"), near = $("locating");
  $("main").replaceChildren(...pages[view]().filter(Boolean));
  if (old && $("drawing") && !force) $("drawing").replaceWith(old);
  if (ear && $("soundlive")) $("soundlive").replaceWith(ear);
  if (near && $("locating")) $("locating").replaceWith(near);
  $("main").scrollTop = top;
  draw();
}
/** The live microphone reading. Quicker than the rest of the page, so walking toward a sound works. */
let hearing = false;
async function hear() {
  if (hearing || !state || view !== "sound" || !state.sound.running) return;
  hearing = true;
  try {
    const s = await call("sound"), box = $("soundlive");
    if (!box || !s.svg) return;
    const warn = s.silent ? "The microphone sends only silence. It is muted or switched off, so nothing can be found." : s.clipped ? "Too loud for the microphone. Move away from the noise or turn the input level down." : s.top && s.top < 18000 ? `This microphone stops near ${Math.round(s.top / 1000)} kHz, so it cannot check for ultrasound. Use another one.` : "";
    const t = s.track;
    if (!$("soundwarn")) box.replaceChildren(el("p", { id: "soundwarn", class: "warntext" }), el("div", { id: "soundsvg" }), el("div", { id: "soundtrack" }));
    $("soundwarn").textContent = warn;
    $("soundsvg").innerHTML = s.svg;
    if (!t) return $("soundtrack").replaceChildren();
    if (!$("trackbig")) $("soundtrack").replaceChildren(el("div", { class: "card" },
      el("div", { class: "row", style: "justify-content:space-between" }, el("b", { id: "trackname" }), el("button", { onclick: () => act("track", { hz: null }) }, "Stop following")),
      el("div", { class: "big" }, el("span", { id: "trackbig" }), el("small", {}, " dB over noise")), el("div", { class: "gauge" }, el("i", { id: "trackbar" })),
      el("p", { class: "sub", id: "trackbest" }), el("div", { id: "tracksvg" })));
    $("trackname").textContent = `Following ${(t.hz / 1000).toFixed(1)} kHz`;
    $("trackbig").textContent = t.over || "–";
    $("trackbar").style.width = Math.min(100, t.over * 1.6) + "%";
    $("trackbest").textContent = `Strongest so far ${t.best} dB. Turn slowly and point the microphone around, then walk the way the number rises.`;
    $("tracksvg").innerHTML = t.svg;
  } catch (e) { /* The page's own refresh reports a lost connection. */ } finally { hearing = false; }
}
setInterval(hear, 250);
// ---------- locating one signal ----------

/** The frequency under the pointer on a chart that says what it covers. */
function under(e) {
  const svg = e.target.closest("svg");
  if (!svg || !svg.dataset.low) return null;
  const d = svg.dataset, box = svg.getBoundingClientRect(), scale = svg.viewBox.baseVal.width / box.width, x = (e.clientX - box.left) * scale;
  const low = +d.low, span = d.high - low, left = +d.left, wide = d.right - left;
  if (x < left - 6 || x > +d.right + 6) return null;
  const hz = Math.round(low + Math.min(1, Math.max(0, (x - left) / wide)) * span);
  return { svg, x, hz, receiver: d.receiver || "", reach: Math.round(12 * scale / wide * span) };
}
function aim(e, live) {
  const at = under(e);
  if (at) locate({ receiver: at.receiver || heardBy, hz: String(at.hz), reach: String(at.reach), live });
}
function locate(what) {
  if (!what.live) $("main").scrollTop = 0;
  act("locate", what);
}
function unhover() { document.querySelectorAll(".cursor").forEach((x) => x.remove()); }
function hover(e) {
  unhover();
  const at = under(e);
  if (!at) return;
  const near = at.receiver ? state.rf.filter((r) => r.receiver === at.receiver && Math.abs(r.hz - at.hz) <= at.reach).sort((a, b) => b.snr - a.snr)[0] : null;
  const make = (tag, props) => { const x = document.createElementNS("http://www.w3.org/2000/svg", tag); for (const [k, v] of Object.entries(props)) x.setAttribute(k, v); at.svg.append(x); return x; };
  const right = at.x > at.svg.viewBox.baseVal.width - 220;
  make("line", { x1: at.x, x2: at.x, y1: 8, y2: at.svg.viewBox.baseVal.height - 40, class: "cursor" });
  make("text", { x: at.x + (right ? -8 : 8), y: 22, "text-anchor": right ? "end" : "start", class: "cursor strong" }).textContent = near ? `${near.mhz} MHz, ${near.snr} dB` : `${(at.hz / 1e6).toFixed(at.receiver ? 1 : 3)} MHz`;
}

let nearing = false, heardBy = "", tick = null, beep = sessionStorage.getItem("beep") !== "off", audio = null, nextClick = 0;
async function nearby() {
  if (nearing || !state || !state.locate.running || view !== "spectrum") { if (!state || !state.locate.running || view !== "spectrum") tick = null; return; }
  nearing = true;
  try {
    const s = await call("locate"), box = $("locating");
    if (!box) return;
    heardBy = s.receiver;
    tick = s.tick ?? null;
    if (!$("nearbig")) box.replaceChildren(el("div", { class: "card" },
      el("div", { class: "row", style: "justify-content:space-between" }, el("b", { id: "nearname" }), el("div", { class: "row" },
        el("label", { class: "check" }, el("input", { type: "checkbox", checked: beep, onchange: (e) => { beep = e.target.checked; sessionStorage.setItem("beep", beep ? "on" : "off"); } }), "Clicks"),
        el("button", { class: "stop", onclick: (e) => { e.target.disabled = true; act("locatestop"); } }, "Stop locating"))),
      el("p", { class: "dimt", id: "nearnotes", style: "margin:2px 0 8px" }),
      el("div", { class: "row", style: "align-items:baseline;gap:18px" }, el("div", { class: "big" }, el("span", { id: "nearbig" }), el("small", {}, " dB over noise")), el("b", { id: "neartrend" }), el("span", { class: "dimt num", id: "nearbest" })),
      el("div", { class: "gauge" }, el("i", { id: "nearbar" })),
      el("div", { id: "nearsvg", class: "aim", onclick: (e) => aim(e, true), onmousemove: hover, onmouseleave: unhover }), el("div", { id: "nearhistory" }), el("p", { class: "sub", id: "nearhint", style: "margin:8px 0 0" })));
    $("nearname").textContent = s.mhz ? `Locating ${s.mhz} MHz` : s.message || "Starting…";
    $("nearnotes").textContent = s.notes || "";
    if (!s.mhz) return;
    $("nearbig").textContent = s.over || "–";
    $("nearbar").style.width = Math.min(100, 100 * s.over / s.full) + "%";
    $("neartrend").textContent = s.overloaded ? "Too strong to measure" : s.found ? s.say : "Nothing found here yet";
    $("neartrend").className = "trend " + (s.found ? s.trend : "LOST");
    $("nearbest").textContent = s.best ? `Strongest so far ${s.best}` : "";
    $("nearhint").textContent = s.overloaded ? "The receiver is at its limit, so the source is probably within arm's reach. Take the antenna off, or search by hand." : s.found ? s.hint : "No signal stands out at this place. It may only transmit now and then. Click a peak on the live view, or wait.";
    // A cursor being held over the chart is put back by the next move of the mouse.
    $("nearsvg").innerHTML = s.svg;
    $("nearhistory").innerHTML = s.history;
  } catch (e) { /* The page's own refresh reports a lost connection. */ } finally { nearing = false; }
}
setInterval(nearby, 200);
/** Clicks that come faster as the signal gets stronger, so eyes can stay on the room. */
setInterval(() => {
  const now = performance.now();
  if (!tick || !beep) { nextClick = now; return; }
  if (now < nextClick) return;
  nextClick = Math.max(nextClick + tick, now);
  audio = audio || new AudioContext();
  if (audio.state === "suspended") audio.resume();
  const tone = audio.createOscillator(), level = audio.createGain(), t = audio.currentTime;
  tone.frequency.value = 1500;
  level.gain.setValueAtTime(0.25, t);
  level.gain.exponentialRampToValueAtTime(0.001, t + 0.035);
  tone.connect(level).connect(audio.destination);
  tone.start(t);
  tone.stop(t + 0.04);
}, 20);

let drawing = false;
async function draw() {
  const want = view === "clusters" ? tab : ["spectrum", "network"].includes(view) ? view : "";
  if (!want || drawing) return;
  drawing = true;
  try {
    const svg = await call("drawing/" + want);
    if ($("drawing") && (svg !== drawn || !$("drawing").firstChild)) {
      drawn = svg;
      // Made by the server, which escapes every name in it.
      $("drawing").innerHTML = svg;
      if (!svg && view === "clusters") $("drawing").append(el("p", { class: "empty" }, "Nothing yet. Devices appear here once a Wi-Fi capture has heard them."));
    }
  } catch (e) { toast(e.message); } finally { drawing = false; }
}

// ---------- one device ----------

function pick(mac) { picked = mac; $("detail").replaceChildren(); $("detail").hidden = false; detail(); }
function detail() {
  if (!picked) return;
  const ap = state.aps.find((x) => x.mac === picked), sta = state.clients.find((x) => x.mac === picked), ble = state.ble.find((x) => x.mac === picked);
  const d = ap || sta || ble;
  if (!d) return;
  const ago = Math.max(0, Math.round((state.now - d.last) / 1000));
  const facts = [["Address", d.mac], ["Maker", d.maker], ["Match", d.match], ap && ["Network", ap.ssid || "Hidden"], ap && ["Security", ap.security], ap && ["Channel", `${ap.ch} (${ap.band})`], ap && ["Devices", ap.members],
    sta && ["Connected to", sta.bssid ? `${sta.ssid || "Hidden network"} (${sta.bssid})` : "Nothing"], sta && sta.asks.length && ["Looking for", sta.asks.join(", ")], ble && ["Name", ble.name], ble && ["Type", ble.type],
    ["Strongest", d.max === null ? "Not measured" : d.max + " dBm"], d.outside !== null && ["Outside", d.outside + " dBm"], ["Last heard", ago < 3 ? "Now" : ago < 120 ? ago + " seconds ago" : Math.round(ago / 60) + " minutes ago"]].filter((f) => f && f[1] !== "" && f[1] !== null);
  if (!$("graph")) $("detail").replaceChildren(el("div", { id: "facts" }), el("div", { id: "graph" }), el("div", { id: "wigle" }));
  const held = state.radio.locked && state.radio.freq === d.freq;
  $("facts").replaceChildren(
    el("div", { class: "row", style: "justify-content:space-between" }, el("b", {}, ap ? "Access point" : sta ? "Client device" : "Bluetooth device"), el("button", { onclick: () => { if (state.radio.locked) act("lock", { freq: null }); picked = null; $("detail").hidden = true; } }, "Close")),
    el("div", { class: "big" }, d.rssi ?? "–", el("small", {}, " dBm")),
    el("div", { class: "gauge" }, el("i", { style: `width:${d.rssi === null ? 0 : Math.max(2, Math.min(100, (d.rssi + 100) * 1.4))}%` })),
    el("p", { class: "sub" }, "Walk slowly. A higher number (closer to zero) means closer."),
    !ble && d.freq && state.radio.wifi ? el("button", { onclick: () => act("lock", { freq: held ? null : d.freq }) }, held ? "Scan all channels again" : "Stay on its channel") : null,
    el("dl", {}, facts.flatMap(([k, v]) => [el("dt", {}, k), el("dd", {}, v)])));
  elsewhere(ap, sta);
  call("history/" + picked).then((h) => { if ($("graph")) $("graph").innerHTML = h.svg; }).catch(() => {});
}

// ---------- WiGLE: where else a network has been seen ----------

let wigle = null;
const wigleSaw = {};
/** The operator's own key. It goes to SITR and is never sent back to this page. */
function wigleSettings() {
  const box = el("div", { class: "card" });
  const fill = (note, bad) => {
    const name = el("input", { type: "text", autocomplete: "off", spellcheck: false, maxLength: 128 }), token = el("input", { type: "password", autocomplete: "new-password", maxLength: 128 });
    const say = el("p", { class: bad ? "warntext" : "meter", style: "margin:12px 0 0", role: "status" }, note || "");
    const go = (path, body, done) => call(path, body).then(async (r) => { wigle = await call("wigle"); if ($("wigle")) $("wigle").dataset.shape = ""; fill(done || r); }).catch((e) => { say.textContent = e.message; say.className = "warntext"; });
    box.replaceChildren(
      el("b", {}, "WiGLE lookup"),
      el("p", { class: "sub" }, "Shows where else a network has been seen: an access point, or a network that a device is looking for. Each operator uses their own key from a free wigle.net account. On your WiGLE account page, press “Show my token” and copy the two values."),
      wigle.set ? el("p", { class: "live" }, "A key is saved on this laptop.") : null,
      el("form", { onsubmit: (e) => { e.preventDefault(); go("wiglekey", { name: name.value, token: token.value }, "Key saved."); } },
        el("div", { class: "grid" }, el("label", { class: "field" }, "API Name", name), el("label", { class: "field" }, "API Token", token)),
        el("div", { class: "row", style: "margin-top:12px" }, el("button", { class: "go" }, wigle.set ? "Replace key" : "Save key"),
          wigle.set ? el("button", { type: "button", onclick: () => { say.className = "meter"; say.textContent = "Asking WiGLE…"; go("wigletest", {}); } }, "Test key") : null,
          wigle.set ? el("button", { type: "button", onclick: () => go("wigleclear", {}, "Key removed.") }, "Remove key") : null)),
      say, el("p", { class: "sub" }, wigle.privacy), el("p", { class: "sub" }, wigle.license),
      el("p", { class: "sub", style: "margin-bottom:0" }, "The key is kept in a private file on this laptop, outside your jobs and reports. Lookup results are not added to reports."));
  };
  (wigle ? Promise.resolve(wigle) : call("wigle")).then((w) => { wigle = w; fill(); }).catch((e) => toast(e.message));
  return box;
}
/** Lookups for the device that is open. Redrawn only when something in it changes, so the buttons hold still. */
function elsewhere(ap, sta) {
  const box = $("wigle");
  const asks = ap ? [["ADDRESS", ap.mac, "This address"], ap.ssid && ["NAME", ap.ssid, `The name “${ap.ssid}”`]].filter(Boolean) : sta ? sta.asks.map((n) => ["NAME", n, `“${n}”`]) : [];
  if (!asks.length) { box.replaceChildren(); box.dataset.shape = ""; return; }
  if (!wigle) { call("wigle").then((w) => { wigle = w; }).catch(() => {}); return; }
  const id = ([kind, text]) => state.job.id + "|" + kind + "|" + text;
  const shape = JSON.stringify([picked, wigle.set, asks.map((a) => [a, wigleSaw[id(a)]])]);
  if (box.dataset.shape === shape) return;
  box.dataset.shape = shape;
  const look = (a) => {
    wigleSaw[id(a)] = { wait: true };
    detail();
    call("wiglelook", { kind: a[0], text: a[1] }).then((r) => (wigleSaw[id(a)] = r)).catch((e) => (wigleSaw[id(a)] = { error: e.message })).then(() => detail());
  };
  box.replaceChildren(
    el("h2", {}, sta ? "Networks it looks for, on WiGLE" : "Seen elsewhere, on WiGLE"),
    !wigle.set && !state.job.demo ? el("p", { class: "sub" }, "Add your WiGLE key to see where else this has been reported. ", el("button", { onclick: () => { view = "settings"; picked = null; $("detail").hidden = true; render(true); } }, "Open Settings"))
      : el("div", {}, el("p", { class: "meter" }, state.job.demo ? "This is a demo. The results are made up and nothing is sent." : wigle.privacy),
        asks.map((a) => {
          const r = wigleSaw[id(a)];
          return el("div", { class: "seen" }, el("b", {}, a[2]),
            !r || r.wait || r.error ? [el("button", { disabled: !!(r && r.wait), onclick: () => look(a) }, r && r.wait ? "Asking WiGLE…" : "Look up"), r && r.error ? el("p", { class: "warntext" }, r.error) : null]
              : [el("div", {}, r.headline), el("p", { class: "meter" }, r.meaning),
                r.places.length ? el("ul", {}, r.places.map((p) => el("li", {},
                  el("a", { href: `https://www.openstreetmap.org/?mlat=${p.lat}&mlon=${p.lon}#map=16/${p.lat}/${p.lon}`, target: "_blank", rel: "noreferrer", title: "Open on OpenStreetMap" }, p.area || p.at),
                  el("div", { class: "meter" }, [p.area ? p.at : "", p.seen, p.networks > 1 ? p.networks + " access points" : ""].filter(Boolean).join(" · "))))) : null]);
        })));
}

// ---------- loop ----------

let busy = false, lost = 0, netAge = 0;
async function refresh() {
  if (busy) return;
  busy = true;
  try {
    if (!home) home = await call("jobs");
    const next = await call("state");
    if (next.open && netAge++ % 3 === 0) [nets, mics] = await Promise.all([call("networks"), view === "sound" && !next.sound.running ? call("mics") : mics]);
    lost = 0;
    if (!next.open) { if (state) { state = null; await showHome(); } return; }
    const first = !state || state.job.id !== next.job.id;
    state = next;
    if (first) { netAge = 0; permitted = false; setup.lan = false; captureShape = ""; drawn = ""; view = "leads"; }
    render(first);
  } catch (e) {
    if (++lost === 3) toast("SITR has stopped. Start it again from the applications menu.");
  } finally { busy = false; }
}
$("quit").onclick = () => call("quit", {}).then(() => { document.body.replaceChildren(el("p", { style: "padding:40px" }, "SITR has closed. You can close this window.")); window.close(); }).catch((e) => toast(e.message));
document.addEventListener("keydown", (e) => { if (e.key === "Escape" && picked) { picked = null; $("detail").hidden = true; } });
showHome().catch((e) => toast(e.message));
setInterval(() => { if (state) refresh(); }, 1000);
// The list of jobs has nothing to refresh, but SITR closes itself when its window goes quiet.
setInterval(() => { if (!state) call("state").catch(() => {}); }, 30000);
