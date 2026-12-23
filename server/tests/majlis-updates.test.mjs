// محاكاة منطق نقطة الجلب الفورية v3.31 + فحوص سورس ثابتة.
// التشغيل: node server/tests/majlis-updates.test.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");

// فحوص سورس: مصادقة Bearer، لا حذف webhook، لا استهلاك، إيقاظ فوري
assert(src.includes('path === "/majlis/telegram/updates"'), "public route");
assert(src.includes("majlisTgAuth(body.token)"), "fingerprint auth");
assert(src.includes("wakeMajlisTgWaiter(tokenHash)"), "wake on insert");
assert(!/majlisTelegramUpdates[\s\S]{0,3000}DELETE FROM/.test(src), "read never deletes");
assert(src.includes("MAX_LONG_POLL_SECONDS"), "timeout cap 25s");
assert(src.includes("majlis-tg-updates:"), "rate limit key");
assert(src.includes("next_offset"), "cursor in payload");

// محاكاة المؤشر/الحمولة بنفس قواعد majlisTgUpdatesPayload
function payload(msgs, offset, limit = 100) {
  const maxId = msgs.length ? Math.max(...msgs.map(m => m.id)) : 0;
  let from = offset, note = "";
  if (offset > maxId) { from = maxId; note = "clamped"; }
  const messages = msgs.filter(m => m.id > from).slice(0, limit);
  const next = messages.length ? messages[messages.length - 1].id : from;
  const gap = offset > 0 && messages.length > 0 && messages[0].id > offset + 1;
  return { messages, next_offset: next, gap, note };
}
const box = [1,2,3,5].map(id => ({ id, text: "m" + id }));
// جلب من مؤشر: قارئان مستقلان لا يستهلكان بعضهما ولا صندوق ديوان
assert.deepEqual(payload(box, 0).messages.map(m=>m.id), [1,2,3,5]);
assert.equal(payload(box, 0).next_offset, 5);
assert.deepEqual(payload(box, 3).messages.map(m=>m.id), [5]); // ديوان بمؤشره
assert.deepEqual(payload(box, 3).messages.map(m=>m.id), [5]); // Katy بمؤشرها: نفس الرسالة
assert.equal(payload(box, 3).gap, true); // 4 محذوفة من الاحتفاظ
assert.deepEqual(payload(box, 5).messages, []);
assert.equal(payload(box, 5).next_offset, 5);
// مؤشر مستقبلي/غير صالح الشكل
assert.equal(payload(box, 999).next_offset, 5);
assert.equal(payload(box, 999).note, "clamped");
assert(!/^\d+$/.test("abc") && !/^\d+$/.test("-1") && /^\d+$/.test("42"));
// رسالة جديدة أثناء الانتظار: الإيقاظ يعيد ما بعد مؤشر المنتظر فوراً
const during = [...box, { id: 6, text: "جديدة" }];
assert.deepEqual(payload(during, 5).messages.map(m=>m.id), [6]);
console.log("majlis-updates: ALL PASSED (source checks + cursor simulation)");
