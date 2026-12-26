// v3.37 context/request binding: private ask reply never defaults council.
import { readFileSync } from "node:fs"; import assert from "node:assert";
const src=readFileSync(new URL("../src/worker.ts",import.meta.url),"utf8");
assert(src.includes('const VERSION = "3.47"'));
assert(src.includes('"context", "TEXT DEFAULT \'\'"')||src.includes('"context"'));
assert(src.includes('"request_id"'));
assert(src.includes("context,request_id FROM majlis_tg_messages"),"inbox+updates expose");
const inj=src.slice(src.indexOf("private async majlisTelegramInject"),src.indexOf("private async majlisTelegramTyping"));
assert(inj.includes("body.context")&&inj.includes("body.request_id"),"inject accepts context+request");
assert(inj.includes("direction='out'"),"inherits latest outgoing ask");
assert(!inj.includes("يدخلها المجلس وبيشغّل الوكلاء"),"no council default claim");
assert(src.includes('url.searchParams.get("context")'),"upload forwards context");
assert(src.includes('url.searchParams.get("request_id")'),"upload forwards request");
console.log("majlis-context ALL PASSED");
