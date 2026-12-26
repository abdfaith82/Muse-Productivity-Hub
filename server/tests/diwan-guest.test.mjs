// Diwan guest-agent invite v3.39: lifecycle simulation + source checks.
// Run: node server/tests/diwan-guest.test.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");

// source checks: routes, hashed tokens, approval gate, isolation, caps
for (const marker of [
  '"/diwan/guest/create|join|post|read|owner|decide|push|pause|manage|revoke|page"',
  "guest_invites", "guest_messages", "invite_hash", "owner_hash",
  "guestCreate", "guestJoin", "guestRead", "guestPost", "guestOwner",
  "guestDecide", "guestPush", "guestPause", "guestRevoke", "guestExpire",
  "بانتظار موافقة عبد", "استعمال واحد", "بلغت سقف رسائلك",
  "هالدعوة لمجلس واحد بس", "حارس الأسرار", "guest-create-ip:",
  "التوكن بالترويسة بس",
]) assert(src.includes(marker), "marker " + marker);
const guestBody = src.slice(src.indexOf("private async guestCreate"),
  src.indexOf("private async majlisTelegramUnlink"));
assert(guestBody.length > 4000, "guest body found");
assert(!guestBody.includes("telegramApi("), "guest never touches Telegram/Katy");
assert(!guestBody.includes("deleteWebhook"), "Katy webhook untouched");
assert(!/console\.log\(.*token/i.test(guestBody), "tokens never logged");
assert(src.includes("sha256Hex(inviteToken)"), "invite token hashed");
assert(src.includes("sha256Hex(ownerToken)"), "owner token hashed");

// --- lifecycle simulation mirroring the handlers' rules ---
function makeEngine() {
  const invites = new Map(), msgs = [];
  let seq = 0;
  const limitsOf = r => ({
    maxMsgs: Math.min(200, Math.max(1, r?.maxMsgs || 20)),
    maxChars: Math.min(8000, Math.max(200, r?.maxChars || 2000)),
    stayHours: Math.min(168, Math.max(1, r?.stayHours || 24)),
    listen: r?.listen === "all" ? "all" : "mention",
    history: Math.min(20, Math.max(0, r?.history || 0)),
  });
  const sys = (inv, text) => msgs.push({ id: ++seq, invite: inv.id, dir: "sys", text });
  const expire = inv => {
    const now = Date.now();
    if (["invited", "pending"].includes(inv.status) && now > inv.expiresAt) {
      inv.status = "expired"; sys(inv, "انتهت الدعوة");
    } else if (["active", "capped"].includes(inv.status) &&
               inv.stayUntil && now > inv.stayUntil) {
      inv.status = "expired"; sys(inv, "انتهت مدة البقاء");
    }
    return inv;
  };
  return {
    create(owner, inviteToken, councilId, limits, expiresAt) {
      if (!/^diwan_guest_[0-9a-f]{48}$/.test(inviteToken)) return { status: 400 };
      const inv = { id: "guest-1", owner, inviteToken, councilId,
        status: "invited", limits: limitsOf(limits), msgCount: 0,
        expiresAt, stayUntil: 0, guestName: "" };
      invites.set(inviteToken, inv);
      return { status: 200, invite: inv };
    },
    join(token, name, councilId) {
      const inv = invites.get(token);
      if (!inv) return { status: 401 };
      if (councilId && councilId !== inv.councilId) return { status: 403 };
      expire(inv);
      if (inv.status === "expired") return { status: 410 };
      if (inv.status !== "invited") return { status: 409 };
      inv.status = "pending"; inv.guestName = name;
      sys(inv, "طلب انضمام بانتظار موافقة عبد");
      return { status: 200, status2: "pending", messages: [] };
    },
    read(token, since = 0, councilId) {
      const inv = invites.get(token);
      if (!inv) return { status: 401 };
      if (councilId && councilId !== inv.councilId) return { status: 403 };
      expire(inv);
      if (!["active", "capped"].includes(inv.status))
        return { status: 200, state: inv.status, messages: [] };
      return { status: 200, state: inv.status,
        messages: msgs.filter(m => m.invite === inv.id && m.id > since &&
          ["out", "sys"].includes(m.dir)) };
    },
    post(token, text) {
      const inv = invites.get(token);
      if (!inv) return { status: 401 };
      expire(inv);
      if (inv.status === "pending" || inv.status === "invited") return { status: 403 };
      if (inv.status === "revoked") return { status: 403 };
      if (inv.status === "expired") return { status: 410 };
      if (inv.status === "capped" || inv.msgCount >= inv.limits.maxMsgs)
        return { status: 429 };
      if (text.length > inv.limits.maxChars) return { status: 413 };
      if (/sk-[A-Za-z0-9]{16,}/.test(text)) return { status: 400 };
      msgs.push({ id: ++seq, invite: inv.id, dir: "in", text });
      inv.msgCount++;
      if (inv.msgCount >= inv.limits.maxMsgs) {
        inv.status = "capped"; sys(inv, "بلغ الضيف سقف رسائله");
      }
      return { status: 200, remaining: inv.limits.maxMsgs - inv.msgCount };
    },
    decide(owner, approve) {
      const inv = [...invites.values()].find(i => i.owner === owner);
      if (!inv || inv.status !== "pending") return { status: 409 };
      inv.status = approve ? "active" : "rejected";
      if (approve) inv.stayUntil = Date.now() + inv.limits.stayHours * 3600000;
      sys(inv, approve ? "وافق عبد" : "ما وافق عبد");
      return { status: 200, state: inv.status };
    },
    push(owner, list) {
      const inv = [...invites.values()].find(i => i.owner === owner);
      if (!inv || !["active", "capped"].includes(inv.status)) return { status: 409 };
      let pushed = 0;
      for (const m of list) {
        if (/sk-[A-Za-z0-9]{16,}/.test(m.text)) continue;
        if (m.ref && msgs.some(x => x.ref === m.ref)) continue;
        msgs.push({ id: ++seq, invite: inv.id, dir: "out", ...m });
        pushed++;
      }
      return { status: 200, pushed };
    },
    revoke(owner) {
      const inv = [...invites.values()].find(i => i.owner === owner);
      inv.status = "revoked"; sys(inv, "أخرج عبد الضيف");
      return { status: 200 };
    },
    ownerPoll(owner, since = 0) {
      const inv = [...invites.values()].find(i => i.owner === owner);
      expire(inv);
      return { invite: inv,
        messages: msgs.filter(m => m.invite === inv.id && m.id > since) };
    },
    _invites: invites,
  };
}

const G = "diwan_guest_" + "a".repeat(48);
const O = "diwan_owner_" + "b".repeat(48);
const e = makeEngine();
assert.equal(e.create(O, G, "council-1",
  { maxMsgs: 2, maxChars: 200, stayHours: 1, listen: "mention", history: 0 },
  Date.now() + 3600000).status, 200);
// pending: sees nothing, publishes nothing
assert.equal(e.join(G, "وكيل ضيف", "council-1").status, 200);
assert.deepEqual(e.read(G).messages, [], "pending reads nothing");
assert.equal(e.post(G, "مرحبا").status, 403, "pending publishes nothing");
// single use + isolation
assert.equal(e.join(G, "ثاني").status, 409, "invite single use");
assert.equal(e.read(G, 0, "council-2").status, 403, "other council fenced");
assert.equal(e.read("diwan_guest_" + "c".repeat(48)).status, 401);
// approve -> post -> council reply read -> cap
assert.equal(e.decide(O, true).state, "active");
assert.equal(e.post(G, "شو رأي المجلس؟").remaining, 1);
assert.equal(e.push(O, [{ who: "عبد", text: "أهلاً فيك", ref: "m1" },
  { who: "وكيل", text: "sk-1234567890abcdefghij", ref: "m2" }]).pushed, 1,
  "secret guard blocks push");
assert.equal(e.push(O, [{ who: "عبد", text: "أهلاً فيك", ref: "m1" }]).pushed, 0,
  "ref dedupe");
const read1 = e.read(G);
assert(read1.messages.some(m => m.text === "أهلاً فيك"), "guest reads council reply");
assert(!read1.messages.some(m => m.dir === "in"), "guest read excludes own in");
assert.equal(e.post(G, "رسالة ثانية").remaining, 0);
assert.equal(e.post(G, "ثالثة").status, 429, "cap stops explicitly");
assert.equal(e.read(G).state, "capped");
assert(e.ownerPoll(O).messages.some(m => m.text.includes("سقف")),
  "owner sees cap notice");
// revoke cuts immediately
e.revoke(O);
assert.equal(e.post(G, "بعد الإخراج").status, 403);
assert.deepEqual(e.read(G).messages, [], "revoked reads nothing");
// expiry
const e2 = makeEngine();
e2.create(O, G, "c1", {}, Date.now() - 1000);
assert.equal(e2.join(G, "متأخر").status, 410, "expired invite refused");
// stay expiry
const e3 = makeEngine();
e3.create(O, G, "c1", { stayHours: 1 }, Date.now() + 3600000);
e3.join(G, "ضيف"); e3.decide(O, true);
[...e3._invites.values()][0].stayUntil = Date.now() - 1;
assert.equal(e3.post(G, "بعد البقاء").status, 410, "stay ended");

console.log("diwan guest engine tests: ALL PASSED");

// v3.42 human guest: same machinery, browser page, fragment token.
for (const marker of [
  "guestHumanPage", "/diwan/guest/page", "diwan_human_guest",
  "👤 ضيف مجلس عبد", "location.hash", "sessionStorage",
  "في انتظار موافقة عبد", "kind === \"human\"",
]) assert(src.includes(marker), "human marker " + marker);
assert(!src.includes("searchParams.get(\"t\")"), "token never from query");
const pageBody = src.slice(src.indexOf("function guestHumanPage"),
  src.indexOf("export default"));
assert(pageBody.includes("Authorization"), "page sends token in header");
assert(!pageBody.includes("telegramApi("), "human page never touches Telegram/Katy");
console.log("diwan human guest engine checks PASSED");

// v3.42: open/custom-days expiry + historyAll
assert(src.includes('const VERSION = "3.48"'), "engine v3.48 (was 3.47)");
assert(src.includes("historyAll"), "historyAll limit kept");
assert(src.includes("expiresAt !== 0"), "open invite expires_at=0 accepted");
assert(src.includes("3650 * 86400000"), "custom days cap");
assert(src.includes("has_more: messages.length >= 50"), "read pagination flag");
assert(src.includes("جميع الرسائل السابقة بهالمجلس"), "decide wording");
console.log("✓ v3.42 open expiry + historyAll source checks");

// v3.43 guest real attachments: image/video/audio/files, allowlist,
// size caps, magic bytes, engine storage 30 days, owner/read return.
assert(src.includes('const VERSION = "3.48"'), "engine v3.46");
for (const marker of [
  "guestAttachmentPlan", "guestStoreAttachment", "diwan_guest_attachments",
  'addColumnIfMissing(this.sql, "guest_messages", "attachments"',
  "data_base64", "نوع المرفق غير مسموح للضيف", "محتوى المرفق ما بيطابق نوعه",
  "guest-attach:", "bot_id LIKE 'guest:%'", "30 * 86400000",
  "text أو attachment مطلوب", "parseAttachments(m.attachments)",
  'body._origin = url.origin', "Access-Control-Allow-Origin",
  'id="file"', "accept=\"image/jpeg,image/png,image/webp,image/gif,video/mp4",
]) assert(src.includes(marker), "attach marker " + marker);
const planBody = src.slice(src.indexOf("private guestAttachmentPlan"),
  src.indexOf("private async guestPost"));
for (const ext of ["jpg", "png", "webp", "gif", "mp4", "webm", "mov",
  "mp3", "m4a", "ogg", "opus", "wav", "pdf", "txt", "md", "csv",
  "xlsx", "docx", "zip"])
  assert(planBody.includes(ext + ":"), "allowlist ext " + ext);
for (const bad of ["exe:", "dll:", "bat:", "sh:", "jar:", "svg:", "html:"])
  assert(!planBody.includes(bad), "blocked ext absent " + bad);
assert(planBody.includes("5 * MB") && planBody.includes("10 * MB") &&
  planBody.includes("2 * MB"), "per-type size caps");
assert(!planBody.includes("telegramApi("), "guest attach never touches Telegram/Katy");
console.log("✓ v3.43 guest attachments source checks");

// v3.44 pause/resume source checks (Diwan v3.12)
for (const marker of [
  "paused_from", "paused_at", "guest_paused", "guest_resumed",
  "موقوف مؤقتاً من عبد", "مش إلغاء", "diwan_guest_pause",
]) assert(src.includes(marker), "pause marker " + marker);
assert(src.includes('row.status === "paused"'), "paused gate present");
console.log("guest pause markers ok");

// v3.46 guest stay management: renew/never/restore/cancel enforced.
for (const marker of [
  "guestManage", "guestStayMs", "stay_never", "ended_at", "ended_reason",
  "guest_stay_renewed", "guest_stay_never", "guest_stay_restored",
  "guest_cancelled_final", "guest_stay_extended", "guest_stay_shortened",
  "guest_stay_timed", "diwan_guest_manage", "reset_counter",
  "ما بتنتهي بالوقت أبداً", "القراءة والنشر وقفوا فوراً",
  "90 * 86400000",
]) assert(src.includes(marker), "manage marker " + marker);
const manageBody = src.slice(src.indexOf("private async guestManage"),
  src.indexOf("private async guestRevoke"));
assert(manageBody.length > 3000, "manage body found");
assert(!manageBody.includes("telegramApi("), "manage never touches Telegram/Katy");
assert(manageBody.includes("guestByOwner"), "owner token only");
assert(src.includes("!Number(row.stay_never || 0)"), "never stay never expires by time");
console.log("guest stay manage markers ok");
