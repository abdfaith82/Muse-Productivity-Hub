// v3.36 read receipts: Telegram bots get NO official read receipts.
// seen_at/seen_by only on documented proof: updates fetch, inject,
// reply/reaction/👀 button callback, typing. Delivery alone never.
import fs from "fs";
import assert from "assert";
const src = fs.readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
assert(src.includes('const VERSION = "3.48"'), "engine version 3.48");
assert(src.includes('"seen_at", "INTEGER DEFAULT 0"'), "seen_at column");
assert(src.includes('"seen_by", "TEXT DEFAULT \'\'"'), "seen_by column");
assert(src.includes("majlisTgMarkSeen"), "mark-seen helper");
assert(src.includes('direction=\'out\' AND COALESCE(seen_at,0)=0'),
  "only unseen outgoing rows get stamped");
assert(src.includes("جلب عبر المحرك (updates)"), "fetch stamps seen");
assert(src.includes("(حقن ردّ)"), "inject stamps seen");
assert(src.includes('callback_data: "diwan_seen"'), "optional seen button");
assert(src.includes('String(cq.data || "") === "diwan_seen"'), "button callback handled");
assert(src.includes('"message_reaction"'), "reaction updates allowed");
assert(src.includes("majlisTelegramTyping"), "typing endpoint");
assert(src.includes("عم يكتب (typing)"), "typing stamps seen");
assert(src.includes("seen_at,seen_by,attachments,context,request_id FROM majlis_tg_messages"),
  "inbox/updates expose seen fields");
console.log("majlis-seen ALL PASSED");
