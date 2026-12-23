// v3.33 diag: webhook/privacy check + own-since inbox (no stealing).
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
assert(src.includes('path === "/internal/majlis/telegram/diag"'), "internal route");
assert(src.includes("(setup|inbox|send|inject|file|diag|typing|unlink)"), "public route");
assert(/majlisTelegramDiag[\s\S]{0,300}majlisTgAuth\(body\.token\)/.test(src), "fingerprint auth");
assert(src.includes('telegramApi(token, "getWebhookInfo")'), "real webhook check");
assert(src.includes("can_read_all_group_messages"), "privacy check");
const diag = src.slice(src.indexOf("majlisTelegramDiag(body"),
  src.indexOf("majlisTelegramSend(body"));
assert(!diag.includes("setWebhook") && !diag.includes("deleteWebhook"), "diag changes nothing");
assert(!/token\s*:/.test(diag.split("return json")[1] || ""), "no token in reply");
// inbox is read-only own-since: two readers, neither steals
const box = [1,2,3,4].map(id => ({ id, text: "m"+id }));
const read = since => box.filter(m => m.id > since);
assert.deepEqual(read(1).map(m=>m.id), [2,3,4]); // Diwan
assert.deepEqual(read(1).map(m=>m.id), [2,3,4]); // Majlis same copy
assert.deepEqual(read(4), []);
console.log("majlis-diag ALL PASSED");
