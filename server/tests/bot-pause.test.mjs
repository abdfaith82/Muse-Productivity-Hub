// Engine v3.48: per-bot temporary pause with resume (hosted + bridge).
// Run: node server/tests/bot-pause.test.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
let checks = 0;
const ok = (cond, msg) => { assert(cond, msg); checks++; };

for (const marker of [
  'const VERSION = "3.48"',
  '"paused", "INTEGER DEFAULT 0"',
  "bot_paused: true", "bot_pause: true",
  '"/internal/bots/pause-all"', '"/api/bots/pause-all"',
  '"/internal/telegram/bots/pause-all"', '"/api/telegram/bots/pause-all"',
  "bot_paused", "bot_resumed", "tg_bot_paused", "tg_bot_resumed",
  "البوت موقوف مؤقتاً من عبد",
  "بوت الجسر موقوف مؤقتاً من عبد",
  "paused: Boolean(row.paused)",
  "paused: Boolean(b.paused)",
]) ok(src.includes(marker), "marker " + marker);

// enforcement: webhook delivery skipped while paused, update row held
ok(src.includes("!bot.disabled && !bot.paused && !expired"),
  "webhook delivery skipped while bot paused");
// bridge relay-out skips paused bridge bot
ok(src.includes("if (bot.paused) continue;"), "relay-out skips paused bridge");
// bridge webhook held while bot paused, drained only when resumed
ok(src.includes('this.isAppPaused("hub") || bot.paused'),
  "bridge webhook held while bot paused");
ok(src.includes("if (tgRow && tgRow.paused) continue;"),
  "held drain skips still-paused bridge bot");
// getUpdates empty + send 423 in Bot API handler
const handler = src.slice(src.indexOf("auth.data.bot_paused"),
  src.indexOf("auth.data.hub_paused"));
ok(handler.includes('method === "getUpdates"'), "paused getUpdates empty");
ok(handler.includes("error_code: 423"), "paused send 423");
// pause is not disable/delete: no token/room mutation in pause routes
const pauseRoutes = src.slice(src.indexOf('"/internal/bots/pause-all"'),
  src.indexOf('"/internal/bot-auth"'));
ok(!pauseRoutes.includes("DELETE FROM bots"), "pause never deletes bot");
ok(!pauseRoutes.includes("token_hash="), "pause never touches token");

// behaviour simulation: held update delivered once on resume
function makeBot() {
  return { paused: false, updates: [], cursor: 0 };
}
function post(bot, text) { bot.updates.push({ id: bot.updates.length + 1, text }); }
function getUpdates(bot, offset) {
  if (bot.paused) return { paused: true, result: [] };
  return { result: bot.updates.filter((u) => u.id >= offset) };
}
const b = makeBot();
post(b, "قبل الإيقاف");
assert.strictEqual(getUpdates(b, 1).result.length, 1); checks++;
b.paused = true;
post(b, "أثناء الإيقاف");
const held = getUpdates(b, 2);
assert.strictEqual(held.paused, true); checks++;
assert.strictEqual(held.result.length, 0); checks++;
b.paused = false;
const after = getUpdates(b, 2);
assert.strictEqual(after.result.length, 1); checks++;
assert.strictEqual(after.result[0].text, "أثناء الإيقاف"); checks++;
assert.strictEqual(getUpdates(b, 3).result.length, 0); checks++;

console.log(`bot-pause.test.mjs: ${checks} checks passed`);
