// v3.36 attachment inject/upload/file-resolve: source checks + logic sim.
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/worker.ts", import.meta.url), "utf8");
assert(src.includes('const VERSION = "3.39"'), "engine version 3.39");
assert(src.includes('path === "/majlis/telegram/upload"'), "public upload route");
assert(src.includes('path === "/internal/majlis/telegram/upload"'), "internal upload route");
assert(src.includes("(setup|inbox|send|inject|file|diag|typing|unlink)"), "file action route");
assert(src.includes("sanitizeAttachments"), "attachment validation");
assert(src.includes("ATTACH_UPLOAD_MAX_BYTES = 10 * 1024 * 1024"), "10MB upload cap");
assert(src.includes("ATTACH_BLOCKED_EXTS"), "executables blocked");
assert(src.includes("tg_file_id"), "telegram media metadata kept");
assert(src.includes("majlisTelegramFile"), "tg file resolver");
const fileBody = src.slice(src.indexOf("majlisTelegramFile(body"),
  src.indexOf("majlisTelegramUnlink(body"));
assert(fileBody.includes("getFile"), "resolver uses getFile");
assert(!/return json\([^)]*api\.telegram\.org\/file/.test(fileBody),
  "token-bearing telegram file URL never returned");
assert(src.includes("seen_at,seen_by,attachments,context,request_id FROM majlis_tg_messages"),
  "inbox+updates expose attachments");

// logic sim mirroring sanitizeAttachments rules
const BLOCKED = ["exe","dll","bat","cmd","com","scr","msi","ps1","vbs","jar","sh"];
function sanitize(raw) {
  if (!Array.isArray(raw)) throw { status: 400 };
  if (raw.length > 5) throw { status: 400 };
  return raw.map(a => {
    if (!/^https:\/\/[^\s]{4,2048}$/i.test(String(a.url || ""))) throw { status: 400 };
    const name = String(a.name || a.url.split("/").pop());
    if (BLOCKED.includes(name.split(".").pop().toLowerCase())) throw { status: 400 };
    return { url: a.url, name };
  });
}
assert.equal(sanitize([{ url: "https://x.test/a.jpg" }])[0].name, "a.jpg");
assert.equal(sanitize([{ url: "https://x.test/v.mp4" }, { url: "https://x.test/f.zip" }]).length, 2);
assert.throws(() => sanitize([{ url: "http://x.test/a.jpg" }]), e => e.status === 400);
assert.throws(() => sanitize([{ url: "https://x.test/evil.exe" }]), e => e.status === 400);
assert.throws(() => sanitize(Array(6).fill({ url: "https://x.test/a.jpg" })), e => e.status === 400);
console.log("majlis-attachments ALL PASSED");
