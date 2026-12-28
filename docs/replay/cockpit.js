// The cockpit page of the J73 mission computer.
//
// The page reads frames: what the bus carried in one frame of 20 ms. A frame is an array: the
// number of the frame, the bus time in microseconds, the true state of the simulated aircraft
// (or 0), and one string for each message, its words in hexadecimal: block status, command word,
// status word, data words. The frames come from a record of a flight or, live, from the device.
//
// The instruments show only what the mission computer sent to the display, terminal 7. The page
// decodes the messages with the layouts of sources.js, which is made from the J73 compool ICD.
"use strict";

const TAU = 2 * Math.PI;
const MAJOR = 8;                 // minor frames in a major frame
const HISTORY = 150;             // seconds on the recorder chart

// Which message type of the compool ICD a command is: terminal, T or R, subaddress.
const MESSAGES = {
  "1T1": "INSMSG", "2T1": "ADCMSG", "3T1": "RALTMSG", "4T1": "FUELMSG", "4R2": "FUELCMD",
  "5R1": "FCSCMD", "5T2": "FCSMSG", "6T1": "CDUMSG",
  "7R1": "MFDATT", "7R2": "MFDNAV", "7R3": "MFDSTAT", "7R4": "MFDPLAN",
};
const MODE_CODES = { 1: "synchronize", 2: "transmit status word", 17: "synchronize with data word",
  18: "transmit last command", 19: "transmit built-in-test word" };
const LATERAL = ["NAV", "HDG"];
const VERTICAL = ["VNAV", "ALT", "RHT"];
const COLORS = { back: "#0b0f14", text: "#c9d4e0", dim: "#7d8a99", cyan: "#5ad1ff",
  magenta: "#ff6ad5", green: "#4ade80", amber: "#fbbf24", red: "#f87171", line: "#263241" };

const $ = id => document.getElementById(id);

// ---------------------------------------------------------------- decoding

// The value of an item of a message, as the J73 program declares it.
function field(words, item) {
  if (item.kind === "C") {
    let text = "";
    for (let i = 0; i < item.bits / 8; i++) {
      const word = words[item.word + (i >> 1)] || 0;
      text += String.fromCharCode(i % 2 ? word & 255 : word >> 8);
    }
    return text.trim();
  }
  let raw;
  if (item.bits > 16) {
    raw = ((words[item.word] || 0) * 65536 + (words[item.word + 1] || 0)) >>> 0;
  } else {
    raw = ((words[item.word] || 0) >>> (16 - item.bit - item.bits)) & ((1 << item.bits) - 1);
  }
  if (item.kind === "B") {
    return item.bits === 1 ? raw === 1 : raw;
  }
  if (item.kind === "A" || item.kind === "S") {
    if (item.bits === 32) {
      raw = raw | 0;
    } else if (raw >= 1 << (item.bits - 1)) {
      raw -= 1 << item.bits;
    }
  }
  return item.kind === "A" ? raw / Math.pow(2, item.fraction) : raw;
}

function decode(type, words) {
  const values = {};
  for (const item of ICD.messages[type].items) {
    values[item.name] = field(words, item);
  }
  return values;
}

// A message string as an object.
function parse(text) {
  const w = text.split(" ").map(h => parseInt(h, 16));
  const command = w[1];
  const m = {
    block: w[0], command, status: w[2], data: w.slice(3),
    rt: command >>> 11, tx: (command >>> 10 & 1) === 1, sa: command >>> 5 & 31, count: command & 31,
  };
  m.mode = m.sa === 0 || m.sa === 31;
  m.broadcast = m.rt === 31;
  m.answered = m.broadcast || ((m.block & 0x8000) !== 0 && (m.block & 0x6000) === 0);
  m.busy = (m.status & 0x0008) !== 0;
  m.key = m.rt + (m.tx ? "T" : "R") + m.sa;
  m.type = m.mode ? null : MESSAGES[m.key] || null;
  return m;
}

// ------------------------------------------------------------------- state

let head = null;                 // the head of the flight
let state = null;

function fresh() {
  return {
    k: 0, att: null, nav: null, stat: null, plan: [], truth: null, silent: false,
    track: [], truthTrack: [], history: [], events: [],
    cautions: 0, waypoint: 0,
    group: null, shown: null, last: {},
  };
}

function note(s, text, kind) {
  s.events.push({ time: s.k * head.dt, text, kind });
  if (s.events.length > 200) {
    s.events.shift();
  }
}

// Takes a frame into the state.
function take(s, frame) {
  const k = frame[0];
  s.k = k;
  const major = Math.floor((k - 1) / MAJOR);
  const messages = [];
  for (let i = 3; i < frame.length; i++) {
    const m = parse(frame[i]);
    messages.push(m);
    s.last[m.key] = m;
    if (m.rt === 7 && !m.tx && !m.mode) {
      s.silent = !m.answered || m.busy;
      if (!s.silent) {
        display(s, m);
      }
    }
  }
  // The bus monitor shows the last major frame of which all messages are known.
  const complete = messages.some(m => m.rt !== 7);
  if (!s.group || s.group.major !== major) {
    if (s.group && s.group.complete) {
      s.shown = s.group;
    }
    s.group = { major, complete: false, frames: [] };
  }
  if (complete || k <= MAJOR) {
    s.group.complete = true;
  }
  s.group.frames.push({ k, time: frame[1], messages });
  if (frame[2]) {
    s.truth = frame[2];
    const last = s.truthTrack[s.truthTrack.length - 1];
    if (!last || Math.hypot(last[0] - frame[2][0], last[1] - frame[2][1]) > 60) {
      s.truthTrack.push([frame[2][0], frame[2][1]]);
    }
  }
}

// A message that the display received.
function display(s, m) {
  if (m.sa === 1) {
    s.att = decode("MFDATT", m.data);
    const h = s.history;
    const time = s.k * head.dt;
    if (!h.length || time - h[h.length - 1].time >= 0.45) {
      h.push({ time, alt: s.att.DALT, tgtalt: s.att.DTGTALT, hdg: s.att.DHDG, tgthdg: s.att.DTGTHDG,
        spd: s.att.DSPD, tgtspd: s.att.DTGTSPD,
        truth: s.truth ? [s.truth[2], s.truth[4], s.truth[3]] : null });
      while (h.length && time - h[0].time > HISTORY) {
        h.shift();
      }
    }
  } else if (m.sa === 2) {
    s.nav = decode("MFDNAV", m.data);
    const last = s.track[s.track.length - 1];
    if (!last || Math.hypot(last[0] - s.nav.DNORTH, last[1] - s.nav.DEAST) > 60) {
      s.track.push([s.nav.DNORTH, s.nav.DEAST]);
    }
    if (s.waypoint && s.nav.DWPT !== s.waypoint) {
      const passed = s.plan[s.waypoint];
      note(s, "waypoint " + (passed ? passed.DPNAME : s.waypoint) + " passed", "");
    }
    s.waypoint = s.nav.DWPT;
  } else if (m.sa === 3) {
    s.stat = decode("MFDSTAT", m.data);
    const bits = s.stat.DCAUTION;
    for (let i = 1; i <= ICD.cautions.length; i++) {
      const mask = 0x8000 >>> i;
      if ((bits & mask) !== (s.cautions & mask)) {
        note(s, ((bits & mask) ? "CAUTION " : "cleared ") + ICD.cautions[i - 1], (bits & mask) ? "on" : "off");
      }
    }
    s.cautions = bits;
  } else if (m.sa === 4) {
    const p = decode("MFDPLAN", m.data);
    s.plan[p.DPINDEX] = p;
  }
}

// ------------------------------------------------------------- the sources

let frames = [];                 // replay: all frames of the record
let position = 0;                // replay: frames taken
let clock = 0;                   // replay: the frame number the clock is at
let playing = true;
let speed = 4;
let selected = "1T1";
let live = false;

function seek(k) {
  clock = Math.max(0, Math.min(head.frames, k));
  if (position > 0 && frames[position - 1][0] > clock) {
    state = fresh();
    position = 0;
  }
  advance();
}

function advance() {
  while (position < frames.length && frames[position][0] <= clock) {
    take(state, frames[position++]);
  }
  state.k = Math.max(state.k, Math.floor(clock));
}

function startReplay(flight) {
  head = flight;
  frames = flight.record;
  head.frames = frames.length ? frames[frames.length - 1][0] : 0;
  state = fresh();
  position = 0;
  clock = 0;
  $("flight").textContent = head.name;
  $("seek").max = head.frames;
  const q = new URLSearchParams(location.search);
  if (q.has("t")) {
    seek(parseFloat(q.get("t")) / head.dt);
  }
}

function loadFlight(name) {
  const script = document.createElement("script");
  script.src = "flights/" + name + ".js";
  script.onload = () => startReplay(FLIGHT);          // the record defines FLIGHT
  script.onerror = () => { $("mode").textContent = "no record of the flight " + name; };
  document.head.appendChild(script);
}

function startLive() {
  live = true;
  head = LIVE;
  state = fresh();
  document.body.className = "live";
  $("flight").textContent = head.name;
  $("mode").textContent = "live";
  const source = new EventSource("events");
  source.onmessage = e => {
    if (e.data === "end") {
      source.close();
      $("mode").textContent = "the flight has ended";
      return;
    }
    const frame = JSON.parse(e.data);
    // a page that joins late first gets the flight so far, in its short form
    if (frame[0] > state.k) {
      take(state, frame);
    }
  };
  source.onerror = () => { $("mode").textContent = "no connection to the flight"; };
}

function send(event) {
  fetch("event", { method: "POST", body: event }).then(r => {
    if (!r.ok) {
      r.text().then(t => { $("mode").textContent = t; });
    }
  });
}

// ----------------------------------------------------------------- drawing

function degrees(halfCircles) {
  return halfCircles * 180;
}

function compass(halfCircles) {
  return ((degrees(halfCircles) % 360) + 360) % 360;
}

function drawFlightDisplay() {
  const c = $("pfd");
  const g = c.getContext("2d");
  const W = c.width, H = c.height;
  g.fillStyle = COLORS.back;
  g.fillRect(0, 0, W, H);
  const a = state.att;
  if (!a) {
    g.fillStyle = COLORS.dim;
    g.font = "16px sans-serif";
    g.textAlign = "center";
    g.fillText("no data from the mission computer", W / 2, H / 2);
    return;
  }
  const cx = W / 2, cy = H / 2 - 10, R = 150, perDegree = 6;
  const pitch = degrees(a.DPITCH), roll = degrees(a.DROLL);

  // the horizon
  g.save();
  g.beginPath();
  g.rect(cx - R, cy - R, 2 * R, 2 * R);
  g.clip();
  g.translate(cx, cy);
  g.rotate(-roll * Math.PI / 180);
  g.translate(0, pitch * perDegree);
  g.fillStyle = "#2a6fb5";
  g.fillRect(-500, -900, 1000, 900);
  g.fillStyle = "#7a5230";
  g.fillRect(-500, 0, 1000, 900);
  g.strokeStyle = "#fff";
  g.lineWidth = 2;
  g.beginPath();
  g.moveTo(-500, 0);
  g.lineTo(500, 0);
  g.stroke();
  g.lineWidth = 1.5;
  g.fillStyle = "#fff";
  g.font = "12px sans-serif";
  g.textAlign = "center";
  g.textBaseline = "middle";
  for (let p = -90; p <= 90; p += 5) {
    if (Math.abs(p - pitch) > 17) {
      continue;
    }
    if (p === 0) {
      continue;
    }
    const half = p % 10 === 0 ? 40 : 20;
    g.beginPath();
    g.moveTo(-half, -p * perDegree);
    g.lineTo(half, -p * perDegree);
    g.stroke();
    if (p % 10 === 0) {
      g.fillText(Math.abs(p), -half - 14, -p * perDegree);
      g.fillText(Math.abs(p), half + 14, -p * perDegree);
    }
  }
  g.restore();

  // the bank scale and its pointer
  g.save();
  g.translate(cx, cy);
  g.strokeStyle = "#fff";
  g.lineWidth = 2;
  for (const b of [-60, -45, -30, -20, -10, 0, 10, 20, 30, 45, 60]) {
    const t = (b - 90) * Math.PI / 180, long = b % 30 === 0 ? 14 : 8;
    g.beginPath();
    g.moveTo((R - 2) * Math.cos(t), (R - 2) * Math.sin(t));
    g.lineTo((R - 2 - long) * Math.cos(t), (R - 2 - long) * Math.sin(t));
    g.stroke();
  }
  g.rotate(-roll * Math.PI / 180);
  g.fillStyle = COLORS.amber;
  g.beginPath();
  g.moveTo(0, -R + 18);
  g.lineTo(-8, -R + 32);
  g.lineTo(8, -R + 32);
  g.closePath();
  g.fill();
  g.restore();

  // the aircraft symbol
  g.strokeStyle = COLORS.amber;
  g.lineWidth = 4;
  g.beginPath();
  g.moveTo(cx - 70, cy); g.lineTo(cx - 25, cy); g.lineTo(cx - 25, cy + 10);
  g.moveTo(cx + 70, cy); g.lineTo(cx + 25, cy); g.lineTo(cx + 25, cy + 10);
  g.stroke();
  g.fillStyle = COLORS.amber;
  g.fillRect(cx - 3, cy - 3, 6, 6);

  tape(g, cx - R - 62, cy, 56, 2 * R, a.DSPD, a.DTGTSPD, 10, 2.6, 0, "m/s", true);
  tape(g, cx + R + 6, cy, 62, 2 * R, a.DALT, a.DTGTALT, 100, 0.42, 0, "m", false);
  heading(g, cx, cy + R + 14, 2 * R, compass(a.DHDG), compass(a.DTGTHDG));

  // the modes of the autopilot
  g.textBaseline = "middle";
  g.font = "bold 14px sans-serif";
  const y = 16;
  box(g, cx - R, y, 66, a.DAPON ? "AP" : "AP OFF", a.DAPON ? COLORS.green : COLORS.amber);
  box(g, cx - R + 76, y, 60, LATERAL[a.DLAT] || "?", COLORS.green);
  box(g, cx - R + 146, y, 60, VERTICAL[a.DVERT] || "?", COLORS.green);
  box(g, cx - R + 216, y, 84, a.DSPDSEL ? "SPD SEL" : "SPD PLAN", COLORS.green);
  if (a.DDEADRK) {
    box(g, cx - 45, cy - R + 46, 90, "DEAD RECK", COLORS.amber);
  }

  // rate of climb, radar height
  g.font = "13px ui-monospace, Consolas, monospace";
  g.textBaseline = "middle";
  g.textAlign = "left";
  g.fillStyle = COLORS.text;
  g.fillText("CLIMB " + (a.DVS >= 0 ? "+" : "") + a.DVS.toFixed(1) + " m/s", 8, H - 12);
  if (a.DRVALID && state.nav) {
    g.textAlign = "right";
    g.fillStyle = COLORS.green;
    g.fillText("RADAR HEIGHT " + state.nav.DRHGT.toFixed(0) + " m", W - 8, H - 12);
  }
  if (state.silent) {
    g.fillStyle = "rgba(11,15,20,0.75)";
    g.fillRect(cx - R, cy - 24, 2 * R, 48);
    g.fillStyle = COLORS.red;
    g.font = "bold 18px sans-serif";
    g.textAlign = "center";
    g.fillText("DISPLAY OFF THE BUS", cx, cy);
  }
}

function box(g, x, y, w, text, color) {
  g.strokeStyle = color;
  g.lineWidth = 1.5;
  g.strokeRect(x, y - 11, w, 22);
  g.fillStyle = color;
  g.textAlign = "center";
  g.fillText(text, x + w / 2, y + 1);
}

// A vertical tape with the value in a window and a bug at the value to hold.
function tape(g, x, cy, w, h, value, target, step, perUnit, digits, unit, left) {
  g.save();
  g.beginPath();
  g.rect(x, cy - h / 2, w, h);
  g.clip();
  g.fillStyle = "#18212c";
  g.fillRect(x, cy - h / 2, w, h);
  g.strokeStyle = COLORS.text;
  g.fillStyle = COLORS.text;
  g.lineWidth = 1;
  g.font = "12px ui-monospace, Consolas, monospace";
  g.textBaseline = "middle";
  g.textAlign = left ? "right" : "left";
  const first = Math.floor((value - h / 2 / perUnit) / step) * step;
  for (let v = first; v < value + h / 2 / perUnit + step; v += step) {
    const y = cy - (v - value) * perUnit;
    const major = Math.round(v / step) % 2 === 0;
    g.beginPath();
    if (left) {
      g.moveTo(x + w, y); g.lineTo(x + w - (major ? 10 : 5), y);
    } else {
      g.moveTo(x, y); g.lineTo(x + (major ? 10 : 5), y);
    }
    g.stroke();
    if (major && v >= 0) {
      g.fillText(v.toFixed(0), left ? x + w - 13 : x + 13, y);
    }
  }
  const bug = Math.max(cy - h / 2 + 4, Math.min(cy + h / 2 - 4, cy - (target - value) * perUnit));
  g.fillStyle = COLORS.magenta;
  const edge = left ? x + w : x;
  g.beginPath();
  g.moveTo(edge, bug);
  g.lineTo(edge + (left ? -9 : 9), bug - 7);
  g.lineTo(edge + (left ? -9 : 9), bug + 7);
  g.closePath();
  g.fill();
  g.restore();
  g.fillStyle = "#000";
  g.fillRect(x, cy - 13, w, 26);
  g.strokeStyle = COLORS.text;
  g.lineWidth = 1.5;
  g.strokeRect(x, cy - 13, w, 26);
  g.fillStyle = "#fff";
  g.font = "bold 15px ui-monospace, Consolas, monospace";
  g.textAlign = "center";
  g.textBaseline = "middle";
  g.fillText(value.toFixed(digits), x + w / 2, cy + 1);
  g.font = "11px sans-serif";
  g.fillStyle = COLORS.magenta;
  g.fillText(target.toFixed(0), x + w / 2, cy - h / 2 - 9);
  g.fillStyle = COLORS.dim;
  g.fillText(unit, x + w / 2, cy + h / 2 + 10);
}

function heading(g, cx, y, w, value, target) {
  const h = 30, perDegree = 4;
  g.save();
  g.beginPath();
  g.rect(cx - w / 2, y, w, h);
  g.clip();
  g.fillStyle = "#18212c";
  g.fillRect(cx - w / 2, y, w, h);
  g.strokeStyle = COLORS.text;
  g.fillStyle = COLORS.text;
  g.lineWidth = 1;
  g.font = "12px ui-monospace, Consolas, monospace";
  g.textAlign = "center";
  g.textBaseline = "top";
  const first = Math.floor((value - w / 2 / perDegree) / 5) * 5;
  for (let v = first; v < value + w / 2 / perDegree + 5; v += 5) {
    const x = cx + (v - value) * perDegree;
    const major = ((v % 10) + 10) % 10 === 0;
    g.beginPath();
    g.moveTo(x, y);
    g.lineTo(x, y + (major ? 9 : 5));
    g.stroke();
    if (major) {
      g.fillText(String((((v % 360) + 360) % 360) / 10).padStart(2, "0"), x, y + 12);
    }
  }
  let d = ((target - value + 540) % 360) - 180;
  d = Math.max(-w / 2 / perDegree + 2, Math.min(w / 2 / perDegree - 2, d));
  g.fillStyle = COLORS.magenta;
  g.beginPath();
  g.moveTo(cx + d * perDegree, y);
  g.lineTo(cx + d * perDegree - 7, y + 9);
  g.lineTo(cx + d * perDegree + 7, y + 9);
  g.closePath();
  g.fill();
  g.restore();
  g.fillStyle = "#000";
  g.fillRect(cx - 24, y - 2, 48, 22);
  g.strokeStyle = COLORS.text;
  g.lineWidth = 1.5;
  g.strokeRect(cx - 24, y - 2, 48, 22);
  g.fillStyle = "#fff";
  g.font = "bold 15px ui-monospace, Consolas, monospace";
  g.textAlign = "center";
  g.textBaseline = "middle";
  g.fillText(String(Math.round(value) % 360).padStart(3, "0"), cx, y + 10);
}

function drawMap() {
  const c = $("map");
  const g = c.getContext("2d");
  const W = c.width, H = c.height;
  g.fillStyle = COLORS.back;
  g.fillRect(0, 0, W, H);
  const points = state.plan.filter(p => p);
  const all = points.map(p => [p.DPNORTH, p.DPEAST]).concat(state.track);
  if (!all.length) {
    return;
  }
  // north is up; the scale fits the flight plan and the track
  let n0 = Infinity, n1 = -Infinity, e0 = Infinity, e1 = -Infinity;
  for (const [n, e] of all) {
    n0 = Math.min(n0, n); n1 = Math.max(n1, n); e0 = Math.min(e0, e); e1 = Math.max(e1, e);
  }
  const span = Math.max(n1 - n0, e1 - e0, 4000) * 1.42;
  const scale = (W - 20) / span;
  const X = e => W / 2 - 24 + (e - (e0 + e1) / 2) * scale;
  const Y = n => H / 2 + 22 - (n - (n0 + n1) / 2) * scale;

  // a grid of 5 km
  g.strokeStyle = "#172231";
  g.lineWidth = 1;
  for (let v = Math.floor((e0 - span) / 5000) * 5000; v < e1 + span; v += 5000) {
    g.beginPath(); g.moveTo(X(v), 0); g.lineTo(X(v), H); g.stroke();
  }
  for (let v = Math.floor((n0 - span) / 5000) * 5000; v < n1 + span; v += 5000) {
    g.beginPath(); g.moveTo(0, Y(v)); g.lineTo(W, Y(v)); g.stroke();
  }

  // the flight plan
  const active = state.nav ? state.nav.DWPT : 0;
  g.lineWidth = 1.5;
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1], b = points[i];
    g.strokeStyle = b.DPINDEX === active ? COLORS.magenta : "#6b7c90";
    g.setLineDash(b.DPLOW ? [6, 4] : []);
    g.beginPath();
    g.moveTo(X(a.DPEAST), Y(a.DPNORTH));
    g.lineTo(X(b.DPEAST), Y(b.DPNORTH));
    g.stroke();
  }
  g.setLineDash([]);

  // the simulated aircraft, thin, and the position the program reports
  path(g, state.truthTrack, X, Y, "#56616f", 1);
  path(g, state.track, X, Y, COLORS.cyan, 2);

  g.font = "12px sans-serif";
  g.textBaseline = "middle";
  for (const p of points) {
    const x = X(p.DPEAST), y = Y(p.DPNORTH);
    const on = p.DPINDEX === active;
    g.strokeStyle = on ? COLORS.magenta : COLORS.text;
    g.fillStyle = COLORS.back;
    g.lineWidth = 1.5;
    g.beginPath();
    g.moveTo(x, y - 6); g.lineTo(x + 6, y); g.lineTo(x, y + 6); g.lineTo(x - 6, y);
    g.closePath();
    g.fill();
    g.stroke();
    g.fillStyle = on ? COLORS.magenta : COLORS.text;
    g.textAlign = "left";
    g.fillText(p.DPNAME + "  " + p.DPALT.toFixed(0), x + 10, y);
  }

  if (state.nav) {
    const n = state.nav;
    g.save();
    g.translate(X(n.DEAST), Y(n.DNORTH));
    g.rotate(state.att ? state.att.DHDG * Math.PI : n.DTRACK * Math.PI);
    g.fillStyle = COLORS.amber;
    g.beginPath();
    g.moveTo(0, -11); g.lineTo(7, 8); g.lineTo(0, 4); g.lineTo(-7, 8);
    g.closePath();
    g.fill();
    g.restore();

    g.font = "13px ui-monospace, Consolas, monospace";
    g.textAlign = "left";
    g.fillStyle = COLORS.text;
    const to = state.plan[n.DWPT];
    const lines = [
      "TO   " + (to ? to.DPNAME : "-----") + "  " + (n.DDIST / 100).toFixed(1) + " km",
      "XTE  " + n.DXTE.toFixed(0) + " m",
      "TRK  " + String(Math.round(compass(n.DTRACK)) % 360).padStart(3, "0") + "  GS " + n.DGSPD.toFixed(0),
      "FUEL " + n.DFUEL.toFixed(0) + " kg" + (state.stat ? "  RANGE " + state.stat.DRANGE + " km" : ""),
    ];
    lines.forEach((t, i) => g.fillText(t, 8, 14 + i * 17));
  }
  g.fillStyle = COLORS.dim;
  g.font = "11px sans-serif";
  g.textAlign = "right";
  g.fillText("grid 5 km, north up; dashed: flown at radar height", W - 6, H - 8);
}

function path(g, points, X, Y, color, width) {
  if (points.length < 2) {
    return;
  }
  g.strokeStyle = color;
  g.lineWidth = width;
  g.beginPath();
  points.forEach(([n, e], i) => (i ? g.lineTo(X(e), Y(n)) : g.moveTo(X(e), Y(n))));
  g.stroke();
}

function drawChart() {
  const c = $("chart");
  const g = c.getContext("2d");
  const W = c.width, H = c.height;
  g.fillStyle = COLORS.back;
  g.fillRect(0, 0, W, H);
  const h = state.history;
  if (h.length < 2) {
    return;
  }
  const now = h[h.length - 1].time;
  const rows = [
    { name: "ALTITUDE m", get: p => p.alt, target: p => p.tgtalt, truth: 0, pad: 60 },
    { name: "HEADING deg", get: p => compass(p.hdg), target: p => compass(p.tgthdg), truth: 1, pad: 10, wrap: true },
    { name: "SPEED m/s", get: p => p.spd, target: p => p.tgtspd, truth: 2, pad: 4 },
  ];
  const left = 78, rowH = H / rows.length;
  rows.forEach((row, r) => {
    const top = r * rowH + 6, bottom = (r + 1) * rowH - 6;
    let lo = Infinity, hi = -Infinity;
    for (const p of h) {
      for (const v of [row.get(p), row.target(p)]) {
        lo = Math.min(lo, v); hi = Math.max(hi, v);
      }
    }
    lo -= row.pad; hi += row.pad;
    const X = t => left + (W - left - 8) * (1 - (now - t) / HISTORY);
    const Y = v => bottom - (bottom - top) * (v - lo) / (hi - lo);
    g.strokeStyle = COLORS.line;
    g.lineWidth = 1;
    g.strokeRect(left, top, W - left - 8, bottom - top);
    g.fillStyle = COLORS.dim;
    g.font = "11px sans-serif";
    g.textAlign = "right";
    g.textBaseline = "middle";
    g.fillText(hi.toFixed(0), left - 5, top + 6);
    g.fillText(lo.toFixed(0), left - 5, bottom - 6);
    g.fillStyle = COLORS.text;
    g.fillText(row.name, left - 5, (top + bottom) / 2);
    const line = (get, color, width) => {
      g.strokeStyle = color;
      g.lineWidth = width;
      g.beginPath();
      let pen = false, before = null;
      for (const p of h) {
        const v = get(p);
        if (v === null) {
          pen = false;
          continue;
        }
        // a heading that passes north starts a new stroke
        if (pen && row.wrap && Math.abs(v - before) > 180) {
          pen = false;
        }
        if (pen) {
          g.lineTo(X(p.time), Y(v));
        } else {
          g.moveTo(X(p.time), Y(v));
        }
        pen = true;
        before = v;
      }
      g.stroke();
    };
    g.save();
    g.beginPath();
    g.rect(left, top, W - left - 8, bottom - top);
    g.clip();
    line(p => (p.truth ? (row.wrap ? ((p.truth[row.truth] % 360) + 360) % 360 : p.truth[row.truth]) : null),
      "#56616f", 4);
    line(row.target, COLORS.magenta, 1.5);
    line(row.get, "#ffffff", 1.5);
    g.restore();
  });
}

// ------------------------------------------------------- the text panels

let drawn = {};                  // what the text panels show, to change them only when needed

function setHtml(id, html) {
  if (drawn[id] !== html) {
    drawn[id] = html;
    $(id).innerHTML = html;
  }
}

function escapeHtml(text) {
  return String(text).replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
}

function clockText(k) {
  const t = k * head.dt;
  return Math.floor(t / 60) + ":" + (t % 60).toFixed(1).padStart(4, "0");
}

function drawStatus() {
  const on = [];
  for (let i = 1; i <= ICD.cautions.length; i++) {
    if (state.cautions & (0x8000 >>> i)) {
      on.push("<li>" + escapeHtml(ICD.cautions[i - 1]) + "</li>");
    }
  }
  setHtml("cautions", on.join("") || '<li class="none">none</li>');
  const failed = state.stat ? state.stat.DFAILED : 0;
  const faults = state.truth ? state.truth[10] : 0;
  setHtml("terminals", ICD.terminals.map((name, i) => {
    const rt = i + 1;
    const cls = "rt" + ((failed & (0x8000 >>> rt)) ? " failed" : "") + ((faults & (1 << rt)) ? " fault" : "");
    return '<span class="' + cls + '" title="terminal ' + rt + '">' + rt + " " + escapeHtml(name) + "</span>";
  }).join("") + '<span class="hint" style="width:100%">red: the program has found the terminal failed;'
    + " amber ring: the simulation makes it fail</span>");
  setHtml("events", state.events.slice(-12).reverse().map(e =>
    '<li class="' + e.kind + '">' + clockText(e.time / head.dt).padStart(7) + "  " + escapeHtml(e.text) + "</li>"
  ).join(""));
}

function label(m) {
  const name = m.broadcast ? "ALL" : ICD.terminals[m.rt - 1] || "RT" + m.rt;
  if (m.mode) {
    const what = { 2: "status?", 17: "sync", 19: "test?" }[m.count] || "mode " + m.count;
    return name + " " + what;
  }
  return name + (m.tx ? " \u2192 " : " \u2190 ") + m.sa + "/" + (m.count || 32);
}

function drawBus() {
  const shown = state.shown || state.group;
  if (!shown) {
    return;
  }
  const first = shown.frames[0];
  $("bus-title").textContent = "major frame " + shown.major + " at " + clockText(first.k)
    + " \u2014 cyan edge: a terminal transmits; magenta edge: a terminal receives";
  let html = "";
  for (const f of shown.frames) {
    html += '<tr><td class="minor">' + ((f.k - 1) % MAJOR) + " \u00b7 " + f.time + " \u00b5s</td><td>";
    for (const m of f.messages) {
      const cls = "msg " + (m.mode ? "mode" : m.tx ? "tx" : "rx") + (m.answered ? "" : " bad")
        + (m.answered && m.busy ? " busy" : "") + (m.key === selected && !m.mode ? " selected" : "");
      html += '<span class="' + cls + '" data-key="' + (m.mode ? "" : m.key) + '">' + escapeHtml(label(m))
        + (m.answered ? "" : " \u2717") + "</span>";
    }
    html += "</td></tr>";
  }
  setHtml("bus", "<tbody>" + html + "</tbody>");
}

function drawSource() {
  const type = MESSAGES[selected];
  const m = state.last[selected];
  if (!type) {
    return;
  }
  const rt = parseInt(selected, 10);
  $("source-title").textContent = ICD.terminals[rt - 1] + (selected.includes("T") ? " transmits" : " receives")
    + " subaddress " + selected.replace(/^\d+[TR]/, "") + ": the J73 declaration and the last message";
  setHtml("source", escapeHtml(ICD.messages[type].text));
  let rows = "";
  if (m && (m.answered || !m.tx)) {
    for (const item of ICD.messages[type].items) {
      const v = field(m.data, item);
      let text = typeof v === "number" ? (item.kind === "A" ? v.toFixed(Math.min(4, item.fraction)) : String(v)) : String(v);
      if (item.type === "ANGLE") {
        text += " = " + degrees(v).toFixed(1) + "\u00b0";
      }
      const words = [];
      for (let w = item.word; w < item.word + Math.ceil((item.bit + item.bits) / 16); w++) {
        words.push((m.data[w] || 0).toString(16).toUpperCase().padStart(4, "0"));
      }
      rows += "<tr><td>" + item.name + '</td><td class="value">' + escapeHtml(text) + '</td><td class="raw">'
        + words.join(" ") + "</td></tr>";
    }
  } else {
    rows = '<tr><td class="raw">' + (m ? "the terminal did not answer" : "not sent yet") + "</td></tr>";
  }
  setHtml("values", "<tbody>" + rows + "</tbody>");
}

// -------------------------------------------------------------- the loop

let before = null;

function tick(now) {
  if (head && state) {
    if (!live) {
      if (playing && before !== null) {
        clock = Math.min(head.frames, clock + (now - before) / 1000 / head.dt * speed);
        advance();
      }
      $("seek").value = Math.floor(clock);
      $("mode").textContent = clock >= head.frames ? "end of the record" : "replay";
    }
    $("clock").textContent = clockText(state.k);
    drawFlightDisplay();
    drawMap();
    drawChart();
    drawStatus();
    drawBus();
    drawSource();
  }
  before = now;
  requestAnimationFrame(tick);
}

function setup() {
  $("play").onclick = () => {
    playing = !playing;
    $("play").textContent = playing ? "Pause" : "Play";
  };
  $("speed").onchange = () => { speed = parseFloat($("speed").value); };
  $("seek").oninput = () => seek(parseFloat($("seek").value));
  // Not onclick: the rows are drawn anew while a flight runs, and a click is lost when that happens
  // between the press and the release of the button.
  $("bus").onpointerdown = e => {
    const key = e.target.dataset && e.target.dataset.key;
    if (key && MESSAGES[key]) {
      selected = key;
      drawn = {};
    }
  };
  for (const b of document.querySelectorAll("[data-event]")) {
    b.onclick = () => send(b.dataset.event + (b.dataset.input ? " " + $(b.dataset.input).value : ""));
  }
  $("fault-rt").innerHTML = ICD.terminals.map(n => "<option>" + n + "</option>").join("");
  $("fault-on").onclick = () => send("fault " + $("fault-rt").value + " " + $("fault-kind").value);
  $("fault-off").onclick = () => send("clear " + $("fault-rt").value);

  const q = new URLSearchParams(location.search);
  if (q.has("select") && MESSAGES[q.get("select")]) {
    selected = q.get("select");
  }
  if (LIVE) {
    startLive();
  } else {
    document.body.className = "replay";
    if (q.has("speed")) {
      speed = parseFloat(q.get("speed"));
      $("speed").value = String(speed);
    }
    if (q.has("paused")) {
      playing = false;
      $("play").textContent = "Play";
    }
    const list = document.createElement("script");
    list.src = "flights/index.js";            // defines FLIGHTS, the names of the records
    list.onload = () => {
      $("flights").innerHTML = FLIGHTS.map(n => "<option>" + n + "</option>").join("");
      const name = FLIGHTS.includes(q.get("flight")) ? q.get("flight") : FLIGHTS[0];
      $("flights").value = name;
      $("flights").onchange = () => { location.search = "?flight=" + $("flights").value; };
      loadFlight(name);
    };
    list.onerror = () => { $("mode").textContent = "no records: make them with scripts/publish.sh"; };
    document.head.appendChild(list);
  }
  requestAnimationFrame(tick);
}

setup();
