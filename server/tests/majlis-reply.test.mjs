// v3.36 reply_to: Diwan v2.6 long-press reply threads onto the
// original Telegram message; gone original -> plain resend +
// reply_dropped, never a fake thread. Source checks (live send
// needs Abd's real bot token, never in tests).
import fs from "fs";
import assert from "assert";
const src = fs.readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
assert(src.includes('const VERSION = "3.45"'), "engine version 3.45");
assert(src.includes("body.reply_to_message_id"), "reads reply_to_message_id");
assert(src.includes("sendBody.reply_parameters = { message_id: replyTo }"),
  "passes reply_parameters to Telegram sendMessage");
assert(src.includes("reply_dropped: replyDropped"), "honest reply_dropped flag");
assert(/message to be replied/.test(src), "gone-original fallback");
console.log("majlis-reply ALL PASSED");
