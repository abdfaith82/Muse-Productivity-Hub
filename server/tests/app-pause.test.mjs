// Engine v3.47: per-app pause with held messages.
// Run: node server/tests/app-pause.test.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
let checks = 0;
const ok = (cond, msg) => { assert(cond, msg); checks++; };

// --- source markers: contract surface ---
for (const marker of [
  'const VERSION = "3.47"',
  "app_pauses", "tg_held_updates", "appPauseCache",
  '"/api/app-pause + /app-pause/status|set"',
  "app_pause: true",
  '"/internal/app-pause"', '"/internal/app-pause/public"',
  "appPausePublic", "setAppPause", "checkAutoPause",
  "releaseHeldGuestMessages", "drainHeldTelegram",
  "paused_apps", "held_for", "hub_paused",
  "محرك عبد موقوف مؤقتاً عن ديوان — رسالتك محفوظة وستصل عند الاستئناف",
  "رسالة تيليجرام الواصلة طلب Worker واحد",
  "app_auto_paused", "app_paused", "app_resumed",
  // v3.47 pause keys + auth hardening
  "app_pause_keys", "appPauseKeyAdmin", '"/internal/app-pause/key"',
  '"/api/app-pause/key"', "app_pause_key: true", "abdpause_",
  "app_pause_key_created", "app_pause_key_revoked",
  "مفتاح إيقاف تطبيق تاني",
]) ok(src.includes(marker), "marker " + marker);

// hub forbidden on public auth, fake token 401 Arabic
ok(src.includes('if (app === "hub")'), "hub forbidden branch");
ok(src.includes("إيقاف المنظومة من لوحة المنظومة نفسها"), "hub 403 arabic");
ok(src.includes("توكن غير معروف عند محرك عبد"), "fake token 401 arabic");
// thresholds only 0/80/90
ok(src.includes("[0, 80, 90].includes(threshold)"), "threshold allowlist");
// webhook never deleted by pause code
const pauseBody = src.slice(src.indexOf("private appPauseState"),
  src.indexOf("private usageReport"));
ok(pauseBody.length > 3000, "pause body found");
ok(!pauseBody.includes("deleteWebhook"), "pause never deletes webhook");
ok(!pauseBody.includes("setWebhook"), "pause never sets webhook");
ok(!/console\.log\(.*token/i.test(pauseBody), "tokens never logged");
// v3.47: guest-owner token is self-minted at invite create -> never pause auth
ok(!pauseBody.includes("guestRowByOwnerHash"), "owner token not pause auth");
// registered bot registries + per-app key are the only public auth
for (const m of ["majlisTgRowByHash(hash)", "FROM tg_bots WHERE token_hash=?",
  "FROM bots WHERE token_hash=?", "FROM app_pause_keys WHERE key_hash=?"])
  ok(pauseBody.includes(m), "auth registry " + m);
// enforcement points
for (const marker of [
  "next_offset: since0",           // inbox paused keeps cursor
  "error_code: 423",               // send/api/mcp/botapi
  "held=1", "COALESCE(held,0)=0",  // guest held save + hide
  "ceiling",                       // owner cursor never passes held
  "method === \"getUpdates\"",     // hub botapi empty result
]) ok(src.includes(marker), "enforce " + marker);

// --- behaviour simulation mirroring the handlers' rules ---
function makeEngine() {
  const apps = {
    diwan: { paused: false, paused_at: 0, auto_threshold: 0 },
    majlis: { paused: false, paused_at: 0, auto_threshold: 0 },
    hub: { paused: false, paused_at: 0, auto_threshold: 0 },
  };
  const inbox = [];        // majlis_tg_messages
  const guest = [];        // guest_messages {id,dir,held}
  const tgHeld = [];       // tg_held_updates
  const audit = [];
  let seq = 0, guestCount = 0, botApiToday = 0;
  const percent = () => Math.round((botApiToday / 100000) * 10000) / 100;
  function apply(app, paused, threshold, source = "manual") {
    const cur = apps[app];
    if (threshold !== undefined) cur.auto_threshold = threshold;
    if (cur.paused !== paused) {
      cur.paused = paused;
      cur.paused_at = paused ? Date.now() : 0;
      audit.push(source === "auto" ? "app_auto_paused"
        : paused ? "app_paused" : "app_resumed");
      if (!paused && app === "diwan") {
        for (const m of guest) if (m.held) {
          m.held = 0; if (m.dir === "in") guestCount++;
        }
      }
      if (!paused && app === "hub") tgHeld.length = 0; // drained/replayed
    }
  }
  function checkAuto() {
    for (const app of Object.keys(apps)) {
      const st = apps[app];
      if (!st.paused && st.auto_threshold > 0 && percent() >= st.auto_threshold)
        apply(app, true, undefined, "auto");
    }
  }
  return {
    apps, inbox, guest, tgHeld, audit,
    get guestCount() { return guestCount; },
    setUsage(n) { botApiToday = n; },
    adminSet(app, paused, threshold) {
      if (!apps[app]) return { status: 400 };
      if (threshold !== undefined && ![0, 80, 90].includes(threshold))
        return { status: 400 };
      apply(app, paused === undefined ? apps[app].paused : paused, threshold);
      if (paused === undefined) checkAuto();
      return { status: 200, apps, usage_percent_today: percent() };
    },
    publicSet(tokenOk, app, paused) {
      if (!tokenOk) return { status: 401 };
      if (app === "hub") return { status: 403 };
      apply(app, paused);
      return { status: 200, app, paused: apps[app].paused };
    },
    flush() { checkAuto(); },
    majlisInbox(app, since) {
      if (app && apps[app].paused)
        return { ok: true, paused: true, messages: [], next_offset: since };
      const messages = inbox.filter(m => m.id > since);
      return { ok: true, messages,
        next_offset: messages.length ? messages[messages.length - 1].id : since };
    },
    majlisSend(app) {
      if (app && apps[app].paused) return { status: 423, paused: true };
      return { status: 200 };
    },
    inject(text) {
      const m = { id: ++seq, text }; inbox.push(m);
      const heldFor = ["diwan", "majlis"].filter(a => apps[a].paused);
      return { ok: true, id: m.id, paused_apps: heldFor, held_for: heldFor };
    },
    guestPost(text) {
      if (apps.diwan.paused) {
        guest.push({ id: ++seq, dir: "in", text, held: 1 });
        return { ok: true, held: true, paused: true };
      }
      guest.push({ id: ++seq, dir: "in", text, held: 0 }); guestCount++;
      return { ok: true };
    },
    guestRead(since) {
      if (apps.diwan.paused)
        return { ok: true, paused: true, messages: [], next_since: since };
      return { ok: true, messages: guest.filter(
        m => m.id > since && m.dir === "out" && !m.held) };
    },
    guestOwner(since) {
      let ceiling = Infinity;
      if (apps.diwan.paused) {
        const held = guest.filter(m => m.id > since && m.held);
        if (held.length) ceiling = Math.min(...held.map(m => m.id));
      }
      const messages = guest.filter(
        m => m.id > since && m.id < ceiling && !m.held);
      return { ok: true, messages,
        next_since: messages.length ? messages[messages.length - 1].id : since };
    },
    guestPush(text) {
      const hold = apps.diwan.paused;
      guest.push({ id: ++seq, dir: "out", text, held: hold ? 1 : 0 });
      return hold ? { ok: true, pushed: 0, held: 1, paused: true }
                  : { ok: true, pushed: 1 };
    },
    hubBotApi(method) {
      if (!apps.hub.paused) return { status: 200 };
      if (method === "getUpdates")
        return { status: 200, ok: true, paused: true, result: [] };
      return { status: 423, paused: true };
    },
    hubAdminWrite() { return apps.hub.paused ? { status: 423 } : { status: 200 }; },
    tgWebhook(update) {
      inbox.push({ id: ++seq, text: update }); // majlis dual-store always
      if (apps.hub.paused) { tgHeld.push(update);
        return { ok: true, paused: true, held: true }; }
      return { ok: true, relayed: "message" };
    },
  };
}

const e = makeEngine();
// defaults: everything running, threshold off
ok(!e.apps.diwan.paused && !e.apps.majlis.paused && !e.apps.hub.paused,
  "defaults running");
ok(e.adminSet("diwan", undefined, 50).status === 400, "threshold 50 refused");
ok(e.adminSet("nope", true).status === 400, "bad app refused");
// public auth: fake 401, hub 403, diwan ok
ok(e.publicSet(false, "diwan", true).status === 401, "fake token 401");
ok(e.publicSet(true, "hub", true).status === 403, "hub public 403");
ok(e.publicSet(true, "diwan", true).paused === true, "diwan paused via app");
// guest post held, count frozen; read empty; owner cursor stops at held
const gp = e.guestPost("مرحبا");
ok(gp.held && gp.paused, "guest post held while diwan paused");
ok(e.guestCount === 0, "msg_count frozen while held");
ok(e.guestRead(0).messages.length === 0, "guest read empty while paused");
const own1 = e.guestOwner(0);
ok(own1.messages.length === 0 && own1.next_since === 0,
  "owner does not receive held, cursor held back");
const push = e.guestPush("رد المجلس");
ok(push.held === 1 && push.pushed === 0, "push held while paused");
// inject saved + held_for names diwan
const inj = e.inject("رسالة Katy");
ok(inj.held_for.includes("diwan"), "inject held_for diwan");
ok(e.majlisInbox("diwan", 0).paused === true, "inbox diwan paused empty");
ok(e.majlisInbox("diwan", 7).next_offset === 7, "inbox cursor preserved");
ok(e.majlisInbox(undefined, 0).messages.length === 1,
  "inbox without app = old behaviour");
ok(e.majlisSend("diwan").status === 423, "send diwan paused 423");
ok(e.majlisSend("majlis").status === 200, "send majlis still works");
// resume diwan: held released + counted + owner receives in order
e.publicSet(true, "diwan", false);
ok(e.guestCount === 1, "held guest post counted on resume");
ok(e.guestOwner(0).messages.length === 2, "owner receives held after resume");
ok(e.guestRead(0).messages.length === 1, "guest receives held reply");
// hub pause: botapi/mcp/admin-write/webhook held, then drain on resume
e.adminSet("hub", true);
ok(e.hubBotApi("getUpdates").result.length === 0, "getUpdates empty paused");
ok(e.hubBotApi("sendMessage").status === 423, "sendMessage 423 paused");
ok(e.hubBotApi("getMe").status === 423, "other botapi 423 paused");
ok(e.hubAdminWrite().status === 423, "admin write 423 paused");
const wh = e.tgWebhook("رسالة مجموعة");
ok(wh.held && e.tgHeld.length === 1, "telegram update held, 200 paused");
e.adminSet("hub", false);
ok(e.tgHeld.length === 0, "held telegram drained on resume");
ok(e.hubBotApi("sendMessage").status === 200, "hub works after resume");
// auto-pause at threshold on flush; manual resume not instantly re-paused
e.setUsage(85000);
e.adminSet("majlis", undefined, 80);
ok(e.apps.majlis.paused === true, "threshold-only set checks immediately");
ok(e.audit.includes("app_auto_paused"), "auto audit recorded");
e.adminSet("majlis", false);
ok(e.apps.majlis.paused === false, "manual resume stays up immediately");
e.flush();
ok(e.apps.majlis.paused === true, "next flush re-pauses while over threshold");
e.setUsage(1000); e.adminSet("majlis", false); e.flush();
ok(e.apps.majlis.paused === false, "under threshold stays running");
ok(e.audit.filter(a => a === "app_resumed").length >= 3, "resume audits");

console.log(`app-pause.test.mjs: ${checks} checks passed`);
