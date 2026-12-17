// Creatix Mail للويب: نفس حساب Chatapp، نفس المفاتيح والأجهزة الموثوقة وكلمات الاسترجاع
import { initializeApp } from "https://www.gstatic.com/firebasejs/10.12.2/firebase-app.js";
import { getAuth, signInWithEmailAndPassword, signOut, onAuthStateChanged, setPersistence, browserLocalPersistence } from "https://www.gstatic.com/firebasejs/10.12.2/firebase-auth.js";
import { getFirestore, doc, getDoc, updateDoc, deleteDoc, deleteField, collection, query, orderBy, limit, onSnapshot } from "https://www.gstatic.com/firebasejs/10.12.2/firebase-firestore.js";

const firebaseConfig = {
  apiKey: "AIzaSyDFpltAsPE9gHAgOON6bJ9sbehcT0g0IGU",
  authDomain: "chatapp-dc50b.firebaseapp.com",
  projectId: "chatapp-dc50b",
  storageBucket: "chatapp-dc50b.firebasestorage.app",
  messagingSenderId: "656947307239",
  appId: "1:656947307239:android:3fa009a7a19c4f372a7842"
};
const app = initializeApp(firebaseConfig);
const auth = getAuth(app);
const db = getFirestore(app);
const $ = (id) => document.getElementById(id);
const views = { loading: $("loading"), login: $("loginView"), gate: $("gateView"), app: $("mailApp") };
const show = (n) => { for (const k in views) views[k].classList.toggle("hidden", k !== n); };
function toast(t) { const e = $("toast"); e.textContent = t; e.classList.remove("hidden"); setTimeout(() => e.classList.add("hidden"), 2500); }

function friendlyError(e) {
  const code = String((e && e.code) || ""), msg = String((e && e.message) || "");
  if (code === "auth/invalid-credential" || code === "auth/wrong-password" || code === "auth/user-not-found" || code === "auth/invalid-email") return "الإيميل أو الباسورد غلط";
  if (code === "auth/too-many-requests") return "محاولات كتير، استنى شوية وجرب تاني";
  if (code === "auth/network-request-failed" || /network|offline|unavailable|failed to fetch/i.test(msg) || navigator.onLine === false) return "مفيش اتصال بالإنترنت، اتأكد من النت وحاول تاني";
  if (code === "permission-denied") return "مش مسموح لك بالعملية دي";
  if (/[\u0600-\u06FF]/.test(msg) && msg.length < 160) return msg;
  return "حصل خطأ، حاول تاني";
}

// ---------- أدوات ----------
const enc = new TextEncoder(), dec = new TextDecoder();
const b64d = (s) => { const b = atob(s); const u = new Uint8Array(b.length); for (let i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return u; };
const b64e = (u) => { let s = ""; for (const c of new Uint8Array(u)) s += String.fromCharCode(c); return btoa(s); };
const cat = (...a) => { const n = a.reduce((x, y) => x + y.length, 0); const o = new Uint8Array(n); let p = 0; for (const y of a) { o.set(y, p); p += y.length; } return o; };
const rnd = (n) => crypto.getRandomValues(new Uint8Array(n));
const sha = async (name, u) => new Uint8Array(await crypto.subtle.digest(name, u));
const normalize = (s) => s.trim().toLowerCase().split(/\s+/).join(" ");

// RSA-OAEP يدوي (الموبايل بيستخدم SHA-256 للـ hash و SHA-1 أو SHA-256 للـ MGF1، فبنجرب الاتنين)
const b2i = (u) => { let x = 0n; for (const b of u) x = (x << 8n) | BigInt(b); return x; };
const i2b = (x, len) => { const u = new Uint8Array(len); for (let i = len - 1; i >= 0; i--) { u[i] = Number(x & 0xFFn); x >>= 8n; } return u; };
const modpow = (b, e, m) => { let r = 1n; b %= m; while (e > 0n) { if (e & 1n) r = (r * b) % m; e >>= 1n; b = (b * b) % m; } return r; };
const jb = (s) => b2i(b64d(s.replace(/-/g, "+").replace(/_/g, "/")));
async function mgf1(seed, len, hash) {
  let out = new Uint8Array(0);
  for (let c = 0; out.length < len; c++) out = cat(out, await sha(hash, cat(seed, new Uint8Array([c >>> 24, (c >>> 16) & 255, (c >>> 8) & 255, c & 255]))));
  return out.slice(0, len);
}
const xor = (a, b) => a.map((v, i) => v ^ b[i]);
async function oaepDecrypt(jwk, ct) {
  const n = jb(jwk.n), d = jb(jwk.d), k = Math.ceil(n.toString(16).length / 2);
  const em = i2b(modpow(b2i(ct), d, n), k);
  const lh = await sha("SHA-256", new Uint8Array(0));
  for (const mh of ["SHA-1", "SHA-256"]) {
    try {
      if (em[0] !== 0) continue;
      const seed = xor(em.slice(1, 33), await mgf1(em.slice(33), 32, mh));
      const db = xor(em.slice(33), await mgf1(seed, k - 33, mh));
      let ok = true; for (let i = 0; i < 32; i++) if (db[i] !== lh[i]) ok = false;
      if (!ok) continue;
      let i = 32; while (i < db.length && db[i] === 0) i++;
      if (db[i] !== 1) continue;
      return db.slice(i + 1);
    } catch (e) { /* جرب التاني */ }
  }
  throw new Error("decrypt");
}
async function oaepEncrypt(spkiB64, msg) {
  const key = await crypto.subtle.importKey("spki", b64d(spkiB64), { name: "RSA-OAEP", hash: "SHA-256" }, true, ["encrypt"]);
  const jwk = await crypto.subtle.exportKey("jwk", key);
  const n = jb(jwk.n), e = jb(jwk.e), k = Math.ceil(n.toString(16).length / 2);
  const lh = await sha("SHA-256", new Uint8Array(0));
  const db = cat(lh, new Uint8Array(k - msg.length - 66), new Uint8Array([1]), msg);
  const seed = rnd(32);
  const mdb = xor(db, await mgf1(seed, k - 33, "SHA-1"));
  const mseed = xor(seed, await mgf1(mdb, 32, "SHA-1"));
  return i2b(modpow(b2i(cat(new Uint8Array([0]), mseed, mdb)), e, n), k);
}
async function wrapFor(pubB64, data) {
  const aes = rnd(32), iv = rnd(12);
  const key = await crypto.subtle.importKey("raw", aes, "AES-GCM", false, ["encrypt"]);
  const body = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, data));
  const w = await oaepEncrypt(pubB64, aes);
  return b64e(cat(new Uint8Array([w.length & 255, w.length >> 8]), w, iv, body));
}
async function unwrapWith(jwk, wrap) {
  const raw = b64d(wrap), n = raw[0] | (raw[1] << 8);
  const aes = await oaepDecrypt(jwk, raw.slice(2, 2 + n));
  const key = await crypto.subtle.importKey("raw", aes, "AES-GCM", false, ["decrypt"]);
  return new Uint8Array(await crypto.subtle.decrypt({ name: "AES-GCM", iv: raw.slice(2 + n, 14 + n) }, key, raw.slice(14 + n)));
}
async function pinKey(secret, salt) {
  const base = await crypto.subtle.importKey("raw", enc.encode(secret), "PBKDF2", false, ["deriveKey"]);
  return crypto.subtle.deriveKey({ name: "PBKDF2", salt, iterations: 100000, hash: "SHA-256" }, base, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}
async function openBlob(blob, secret) {
  const raw = b64d(blob);
  return new Uint8Array(await crypto.subtle.decrypt({ name: "AES-GCM", iv: raw.slice(16, 28) }, await pinKey(secret, raw.slice(0, 16)), raw.slice(28)));
}
async function sealBlob(pkcs8, secret) {
  const salt = rnd(16), iv = rnd(12);
  return b64e(cat(salt, iv, new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, await pinKey(secret, salt), pkcs8))));
}
async function checkCode(pubB64) {
  const h = await sha("SHA-256", b64d(pubB64));
  const n = ((h[0] & 0x7f) * 16777216) + (h[1] << 16) + (h[2] << 8) + h[3];
  return String(n % 10000).padStart(4, "0");
}

// ---------- تخزين محلي للمفاتيح (IndexedDB، مفتاح التغليف مش قابل للتصدير) ----------
const idb = new Promise((res) => {
  const r = indexedDB.open("creatixmail", 1);
  r.onupgradeneeded = () => r.result.createObjectStore("kv");
  r.onsuccess = () => res(r.result); r.onerror = () => res(null);
});
const kvGet = async (k) => { const d = await idb; if (!d) return undefined; return new Promise((r) => { const q = d.transaction("kv").objectStore("kv").get(k); q.onsuccess = () => r(q.result); q.onerror = () => r(undefined); }); };
const kvSet = async (k, v) => { const d = await idb; if (!d) return; await new Promise((r) => { const t = d.transaction("kv", "readwrite"); t.objectStore("kv").put(v, k); t.oncomplete = r; t.onerror = r; }); };
const kvClear = async () => { const d = await idb; if (!d) return; await new Promise((r) => { const t = d.transaction("kv", "readwrite"); t.objectStore("kv").clear(); t.oncomplete = r; t.onerror = r; }); };
async function localAes() {
  let k = await kvGet("localaes");
  if (!k) { k = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]); await kvSet("localaes", k); }
  return k;
}
async function lockedPut(name, bytes) {
  const iv = rnd(12);
  await kvSet(name, cat(iv, new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, await localAes(), bytes))));
}
async function lockedGet(name) {
  const v = await kvGet(name); if (!v) return null;
  try { return new Uint8Array(await crypto.subtle.decrypt({ name: "AES-GCM", iv: v.slice(0, 12) }, await localAes(), v.slice(12))); } catch (e) { return null; }
}
function devId() {
  let id = localStorage.getItem("devid");
  if (!id) { id = "d" + [...rnd(6)].map((b) => b.toString(16).padStart(2, "0")).join(""); localStorage.setItem("devid", id); }
  return id;
}
const devName = () => "متصفح ويب (" + (/Edg\//.test(navigator.userAgent) ? "Edge" : /Chrome\//.test(navigator.userAgent) ? "Chrome" : /Firefox\//.test(navigator.userAgent) ? "Firefox" : /Safari\//.test(navigator.userAgent) ? "Safari" : "متصفح") + ")";
async function ensureDeviceKey() {
  const have = await lockedGet("devkey_" + me.uid);
  if (have) return JSON.parse(dec.decode(have));
  const kp = await crypto.subtle.generateKey({ name: "RSA-OAEP", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["encrypt", "decrypt"]);
  const o = { jwk: await crypto.subtle.exportKey("jwk", kp.privateKey), pub: b64e(await crypto.subtle.exportKey("spki", kp.publicKey)) };
  await lockedPut("devkey_" + me.uid, enc.encode(JSON.stringify(o)));
  return o;
}

// ---------- حالة ----------
let me = null, mailPk = null /* pkcs8 */, mailJwk = null, wordsCache = null;
const userRef = () => doc(db, "users", me.uid);
async function loadWords() { if (!wordsCache) wordsCache = (await (await fetch("wordlist.txt")).text()).split("\n").map((s) => s.trim()).filter(Boolean); return wordsCache; }
async function newPhrase() { const w = await loadWords(); const r = crypto.getRandomValues(new Uint32Array(12)); return [...r].map((x) => w[x % w.length]).join(" "); }

async function setMailKey(pkcs8) {
  const key = await crypto.subtle.importKey("pkcs8", pkcs8, { name: "RSA-OAEP", hash: "SHA-256" }, true, ["decrypt"]);
  mailJwk = await crypto.subtle.exportKey("jwk", key); mailPk = pkcs8;
}
async function registerSelf() {
  const dk = await ensureDeviceKey(); const id = devId();
  await lockedPut("mailkey_" + me.uid, mailPk);
  await updateDoc(userRef(), { ["mailDevs." + id]: { pub: dk.pub, name: devName(), at: Date.now() }, ["mailReq." + id]: deleteField() });
}
async function setRecovery(phrase) {
  const blob = await sealBlob(mailPk, normalize(phrase));
  await updateDoc(userRef(), { mailPrivEnc: blob, pinFails: 0, pinLockUntil: 0 });
}
async function loadLocal() {
  const k = await lockedGet("mailkey_" + me.uid); if (!k) return false;
  try { await setMailKey(k); return true; } catch (e) { return false; }
}
async function bootstrapNew() {
  const kp = await crypto.subtle.generateKey({ name: "RSA-OAEP", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["encrypt", "decrypt"]);
  await updateDoc(userRef(), { mailPub: b64e(await crypto.subtle.exportKey("spki", kp.publicKey)) });
  await setMailKey(new Uint8Array(await crypto.subtle.exportKey("pkcs8", kp.privateKey)));
  await registerSelf();
  const ph = await newPhrase(); await setRecovery(ph); return ph;
}

// ---------- بوابة الفتح ----------
let gateTimer = null;
const gshow = (ids) => { for (const i of ["gateWait", "gatePhrase", "gateNew"]) $(i).classList.toggle("hidden", !ids.includes(i)); };
async function runGate() {
  clearInterval(gateTimer); $("gateError").textContent = ""; show("gate");
  try {
    if (await loadLocal()) return enterMail();
    const snap = await getDoc(userRef()); const d = snap.data() || {};
    if (!d.mailPub) { $("gateText").textContent = "بنجهز صندوقك لأول مرة..."; const ph = await bootstrapNew(); $("gateText").textContent = ""; $("newPhrase").textContent = ph; gshow(["gateNew"]); $("showPhraseBtn").classList.add("hidden"); return; }
    const devs = d.mailDevs || {};
    if (!Object.keys(devs).length) {
      if (d.mailPrivEnc) { $("gateText").textContent = "اكتب كلمات الاسترجاع أو الـ PIN القديم."; gshow(["gatePhrase"]); return; }
      $("gateText").textContent = "الحساب ده ليه مفتاح بس مفيش جهاز موثوق ولا كلمات استرجاع. اتواصل مع المسؤول."; gshow([]); return;
    }
    const dk = await ensureDeviceKey(); const id = devId();
    await updateDoc(userRef(), { ["mailReq." + id]: { pub: dk.pub, name: devName(), at: Date.now() } });
    $("gateText").textContent = "محتاج موافقة من جهاز موثوق.";
    $("gateCheck").textContent = await checkCode(dk.pub); gshow(["gateWait"]);
    if (d.mailPrivEnc) $("showPhraseBtn").classList.remove("hidden");
    gateTimer = setInterval(async () => {
      try {
        const s = (await getDoc(userRef())).data() || {}; const g = (s.mailGrant || {})[id]; if (!g) return;
        const pk = await unwrapWith(dk.jwk, g); await setMailKey(pk); await lockedPut("mailkey_" + me.uid, pk);
        clearInterval(gateTimer); updateDoc(userRef(), { ["mailGrant." + id]: deleteField() }).catch(() => {}); enterMail();
      } catch (e) { /* لسه */ }
    }, 3000);
  } catch (e) { $("gateError").textContent = friendlyError(e); }
}
$("showPhraseBtn").onclick = () => { clearInterval(gateTimer); $("gateText").textContent = "اكتب كلمات الاسترجاع أو الـ PIN القديم."; gshow(["gatePhrase"]); $("showPhraseBtn").classList.add("hidden"); };
$("secretBtn").onclick = async () => {
  const err = $("gateError"); err.textContent = "";
  const raw = $("secretInput").value; const isPin = /^\d{4,6}$/.test(raw.trim());
  try {
    const d = (await getDoc(userRef())).data() || {};
    const now = Date.now(); if ((d.pinLockUntil || 0) > now) { err.textContent = "قفل مؤقت بسبب محاولات غلط. جرب بعد " + Math.ceil((d.pinLockUntil - now) / 60000) + " دقيقة"; return; }
    let pk;
    try { pk = await openBlob(d.mailPrivEnc, isPin ? raw.trim() : normalize(raw)); }
    catch (e) {
      const f = (d.pinFails || 0) + 1; const m = f < 5 ? 0 : f < 10 ? 5 : f < 15 ? 30 : 120;
      await updateDoc(userRef(), { pinFails: f, pinLockUntil: m ? now + m * 60000 : 0 }).catch(() => {});
      err.textContent = m ? "محاولات كتير غلط، اتقفل " + m + " دقيقة" : "غلط (باقي " + (5 - f) + " قبل قفل 5 دقايق)"; return;
    }
    await setMailKey(pk); await registerSelf(); await updateDoc(userRef(), { pinFails: 0, pinLockUntil: 0 }).catch(() => {});
    if (isPin) { const ph = await newPhrase(); await setRecovery(ph); $("newPhrase").textContent = ph; gshow(["gateNew"]); return; }
    enterMail();
  } catch (e) { err.textContent = friendlyError(e); }
};
$("newDone").onclick = () => enterMail();
$("gateLogout").onclick = doLogout;

// ---------- الصندوق ----------
let unsubInbox = null, unsubDoc = null;
function fmtTime(at) { const ms = typeof at === "number" ? at : at && at.toMillis ? at.toMillis() : 0; return ms ? new Date(ms).toLocaleString("ar-EG", { dateStyle: "medium", timeStyle: "short" }) : ""; }
async function decCode(x) {
  if (!x.ct) return x.code || "";
  try { return dec.decode(await oaepDecrypt(mailJwk, b64d(x.ct))); } catch (e) { return "••••••"; }
}
function enterMail() {
  clearInterval(gateTimer); show("app"); $("whoami").textContent = me.email || "";
  if (unsubInbox) unsubInbox();
  const q = query(collection(db, "mail", me.uid, "inbox"), orderBy("at", "desc"), limit(50));
  unsubInbox = onSnapshot(q, async (snap) => {
    const box = $("mailList"); const items = [];
    for (const d of snap.docs) { const x = d.data(); items.push({ id: d.id, x, code: await decCode(x) }); }
    box.innerHTML = "";
    if (!items.length) { const p = document.createElement("p"); p.className = "muted"; p.textContent = "مفيش أكواد لسه 📭"; box.appendChild(p); }
    for (const it of items) {
      const row = document.createElement("div"); row.className = "mailitem" + (it.x.used ? " used" : "");
      const info = document.createElement("div"); info.className = "info";
      const code = document.createElement("div"); code.className = "code"; code.textContent = it.code;
      const meta = document.createElement("div"); meta.className = "meta"; meta.textContent = (it.x.purpose || "كود تحقق") + (it.x.from ? " · " + it.x.from : "") + " · " + fmtTime(it.x.at);
      info.append(code, meta);
      const cp = document.createElement("button"); cp.className = "link"; cp.textContent = "نسخ";
      cp.onclick = () => navigator.clipboard && navigator.clipboard.writeText(it.code).then(() => toast("اتنسخ"));
      const del = document.createElement("button"); del.className = "link"; del.textContent = "🗑";
      del.onclick = async () => { try { await deleteDoc(doc(db, "mail", me.uid, "inbox", it.id)); } catch (e) { toast(friendlyError(e)); } };
      row.append(info, cp, del); box.appendChild(row);
    }
  }, (e) => toast(friendlyError(e)));
  if (unsubDoc) unsubDoc();
  unsubDoc = onSnapshot(userRef(), (s) => renderDevices(s.data() || {}), () => {});
}

// ---------- الأجهزة ----------
function renderDevices(d) {
  const my = devId(); const devs = d.mailDevs || {}; const reqs = d.mailReq || {};
  const rl = $("reqList"); rl.innerHTML = "";
  const pending = Object.entries(reqs).filter(([id]) => id !== my);
  $("reqBadge").textContent = pending.length; $("reqBadge").classList.toggle("hidden", !pending.length);
  pending.forEach(async ([id, r]) => {
    const row = document.createElement("div"); row.className = "devrow";
    const t = document.createElement("span"); t.className = "grow"; t.textContent = "طلب من " + (r.name || "جهاز") + "، رقم التأكيد " + await checkCode(r.pub);
    const ok = document.createElement("button"); ok.className = "link"; ok.textContent = "موافقة";
    ok.onclick = async () => { try { const g = await wrapFor(r.pub, mailPk); await updateDoc(userRef(), { ["mailDevs." + id]: { pub: r.pub, name: r.name || "", at: r.at || Date.now() }, ["mailGrant." + id]: g, ["mailReq." + id]: deleteField() }); } catch (e) { $("devError").textContent = friendlyError(e); } };
    const no = document.createElement("button"); no.className = "link"; no.textContent = "رفض";
    no.onclick = () => updateDoc(userRef(), { ["mailReq." + id]: deleteField() }).catch((e) => { $("devError").textContent = friendlyError(e); });
    row.append(t, ok, no); rl.appendChild(row);
  });
  const dl = $("devList"); dl.innerHTML = "";
  Object.entries(devs).forEach(([id, v]) => {
    const row = document.createElement("div"); row.className = "devrow";
    const t = document.createElement("span"); t.className = "grow"; t.textContent = (v.name || "جهاز") + (id === my ? " (ده)" : "") + (v.at ? " · " + fmtTime(v.at) : "");
    row.appendChild(t);
    if (id !== my) { const rm = document.createElement("button"); rm.className = "link"; rm.textContent = "إزالة"; rm.onclick = () => updateDoc(userRef(), { ["mailDevs." + id]: deleteField(), ["mailGrant." + id]: deleteField() }).catch((e) => { $("devError").textContent = friendlyError(e); }); row.appendChild(rm); }
    dl.appendChild(row);
  });
}
$("devBtn").onclick = () => $("devPanel").classList.toggle("hidden");
$("newRecBtn").onclick = async () => {
  if (!confirm("الكلمات القديمة هتبطل تشتغل. تكمل؟")) return;
  try { const ph = await newPhrase(); await setRecovery(ph); const o = $("recOut"); o.textContent = ph; o.classList.remove("hidden"); toast("اكتبها دلوقتي، مش هتظهر تاني"); } catch (e) { $("devError").textContent = friendlyError(e); }
};

// ---------- دخول وخروج ----------
async function doLogout() {
  clearInterval(gateTimer); if (unsubInbox) unsubInbox(); if (unsubDoc) unsubDoc();
  mailPk = null; mailJwk = null; await kvClear(); localStorage.removeItem("devid"); await signOut(auth); show("login");
}
$("logoutBtn").onclick = doLogout;
$("loginBtn").onclick = async () => {
  const err = $("loginError"); err.textContent = "";
  const typed = $("email").value.trim(); const pw = $("password").value;
  // الحسابات الجديدة بقت على rasl.com، والقديمة على chat.com — لو الكاتب كتب الاسم بس بنجرب الاتنين
  const tries = typed.includes("@") ? [typed] : [`${typed}@rasl.com`, `${typed}@chat.com`];
  let last = null;
  try {
    await setPersistence(auth, browserLocalPersistence);
    for (const em of tries) {
      try { await signInWithEmailAndPassword(auth, em, pw); $("password").value = ""; return; }
      catch (e) { last = e; }
    }
    err.textContent = friendlyError(last);
  } catch (e) { err.textContent = friendlyError(e); }
};
$("password").addEventListener("keydown", (e) => { if (e.key === "Enter") $("loginBtn").click(); });
onAuthStateChanged(auth, (u) => { me = u; if (!u) { show("login"); return; } runGate(); });
