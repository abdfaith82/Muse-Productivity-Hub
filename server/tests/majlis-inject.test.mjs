// محاكاة منطق نقطة حقن Katy v3.32 + فحوص سورس ثابتة.
// التشغيل: node server/tests/majlis-inject.test.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");

// فحوص سورس: مسار عام وداخلي، مصادقة بصمة، وسم مصدر، إيقاظ، لا تيليجرام
assert(src.includes('path === "/internal/majlis/telegram/inject"'), "internal route");
assert(src.includes("(setup|inbox|send|inject|file|diag|typing|unlink)"), "public route");
assert(src.includes("majlisTelegramInject"), "handler");
assert(/majlisTelegramInject[\s\S]{0,400}majlisTgAuth\(body\.token\)/.test(src), "fingerprint auth");
assert(src.includes('source: "injected"'), "source tag");
assert(src.includes("is_bot: 1"), "bot flag keeps streak cap");
assert(src.includes("عبر المحرك"), "honest from_name label");
const injectBody = src.slice(src.indexOf("majlisTelegramInject(body"),
  src.indexOf("majlisTelegramTyping(body"));
assert(injectBody.length > 500, "inject body found");
assert(!injectBody.includes("telegramApi("), "never sent to Telegram");
assert(!injectBody.includes("deleteWebhook"), "webhook untouched");
assert(src.includes("majlis-tg-inject:"), "rate limit key");
assert(src.includes("source,is_bot,seen_at,seen_by,attachments,context,request_id FROM majlis_tg_messages"), "inbox+updates expose source");

// محاكاة قواعد الحقن بنفس منطق majlisTelegramInject
function inject(box, body, authed = true) {
  if (!authed) return { status: 401, error: "هالبوت مش مربوط بالمجلس بعد" };
  if (body.direction !== undefined && String(body.direction) !== "in")
    return { status: 400, error: "الحقن وارد فقط" };
  const text = String(body.text || "").trim();
  if (!text) return { status: 400, error: "text مطلوب" };
  if (text.length > 4096) return { status: 413, error: "أطول من 4096" };
  let chatId = "0";
  if (body.chat_id !== undefined && body.chat_id !== null && String(body.chat_id).trim() !== "") {
    chatId = String(body.chat_id).trim();
    if (!/^-?\d{1,20}$/.test(chatId) || Number(chatId) === 0)
      return { status: 400, error: "chat_id غير صالح" };
  }
  const fromBase = String(body.from_name || "Katy").trim().slice(0, 60) || "Katy";
  if (/^(عبد|abd|أنت|انت|you)$/i.test(fromBase))
    return { status: 400, error: "انتحال عبد ممنوع" };
  const fromName = fromBase.includes("عبر المحرك") ? fromBase : `${fromBase} (عبر المحرك)`;
  const msg = {
    id: box.length ? Math.max(...box.map(m => m.id)) + 1 : 1,
    chat_id: chatId, chat_title: body.chat_title || "Katy — عبر المحرك",
    from_name: fromName, text, direction: "in", source: "injected", is_bot: 1,
  };
  box.push(msg); // majlisTgInsert يوقظ المنتظرين هنا
  return { status: 200, message: msg };
}
const box = [{ id: 1, text: "قديمة", direction: "in", source: "telegram" }];
// حقن ناجح يظهر بالصندوق (إنبوكس ديوان وupdates يقرآن نفس الجدول)
const ok = inject(box, { text: "رد Katy للمجلس" });
assert.equal(ok.status, 200);
assert.equal(ok.message.direction, "in");
assert.equal(ok.message.source, "injected");
assert.equal(ok.message.is_bot, 1);
assert.equal(ok.message.from_name, "Katy (عبر المحرك)");
assert.equal(ok.message.chat_id, "0"); // أي محادثة واردة، لا يُلتقط للإرسال
assert.deepEqual(box.filter(m => m.id > 1).map(m => m.id), [2]); // updates/inbox
// chat_id مجموعة حقيقي يمر كما هو ليدخل المجلس المثبّت عليها
assert.equal(inject(box, { text: "للجروب", chat_id: "-100123" }).message.chat_id, "-100123");
// رفض: توكن وهمي/غير مربوط، فاضي، طويل، صادر، chat_id فاسد، انتحال عبد
assert.equal(inject(box, { text: "x" }, false).status, 401);
assert.equal(inject(box, { text: "   " }).status, 400);
assert.equal(inject(box, { text: "x".repeat(4097) }).status, 413);
assert.equal(inject(box, { text: "x", direction: "out" }).status, 400);
assert.equal(inject(box, { text: "x", chat_id: "abc" }).status, 400);
assert.equal(inject(box, { text: "x", chat_id: "0" }).status, 400);
assert.equal(inject(box, { text: "x", from_name: "عبد" }).status, 400);
assert.equal(box.length, 3); // المرفوض ما دخل الصندوق
console.log("majlis-inject: ALL PASSED (source checks + inject simulation)");
