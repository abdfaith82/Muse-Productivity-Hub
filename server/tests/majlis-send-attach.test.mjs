// v3.38 (Diwan v3.5): Abd's attachment goes OUT through his bot;
// upload mode=store never injects; own-bot media accepts data URL.
import { readFileSync } from "node:fs"; import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
assert(src.includes('const VERSION = "3.42"'));
const send = src.slice(src.indexOf("private async majlisTelegramSend"),
  src.indexOf("private async majlisTelegramInject"));
assert(send.includes("sanitizeAttachments(body.attachments)"), "send accepts attachments");
assert(send.includes('"sendPhoto"') && send.includes('"sendVideo"') &&
  send.includes('"sendAudio"') && send.includes('"sendDocument"'),
  "telegram media methods");
assert(send.includes("payload.caption"), "text rides as caption");
assert(send.includes("attachments,"), "outgoing row records attachments");
const up = src.slice(src.indexOf("private async majlisTelegramUpload"),
  src.indexOf("private async majlisTelegramFile"));
assert(up.includes('url.searchParams.get("mode") === "store"'), "store mode");
assert(up.includes('url.searchParams.get("b64") === "1"'), "base64 body");
assert(up.indexOf('mode") === "store"') < up.indexOf("majlisTelegramInject({"),
  "store returns before inject");
assert(src.includes("data:[^;]+;base64,"), "own-bot data URL media");
console.log("majlis-send-attach ALL PASSED");
