// محرك بوتات عبد — نسخة مستضافة على Cloudflare Workers + Durable Objects
// غرفة شات لكل Durable Object (SQLite + WebSocket hibernation)، وسجل مركزي للبوتات والتحديثات.
// Bot API بأسلوب تيليجرام دون تيليجرام: /bot<token>/getMe | getUpdates | sendMessage | answerCallbackQuery
// الأسرار: ADMIN_TOKEN يُضبط كسر في Cloudflare، ولا يوجد أي سر في هذا الملف.

export interface Env {
  CHAT_ROOM: DurableObjectNamespace;
  REGISTRY: DurableObjectNamespace;
  ADMIN_TOKEN?: string;
}

const VERSION = "3.0";

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
}
function ok(result: unknown): Response {
  return json({ ok: true, result });
}
function err(description: string, status = 400): Response {
  return json({ ok: false, description, error: description }, status);
}
async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function newToken(): string {
  const bytes = new Uint8Array(24);
  crypto.getRandomValues(bytes);
  return "abd_" + [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function isAdmin(req: Request, env: Env): boolean {
  if (!env.ADMIN_TOKEN) return false;
  const auth = req.headers.get("Authorization") || "";
  return auth === `Bearer ${env.ADMIN_TOKEN}`;
}
function registryStub(env: Env): DurableObjectStub {
  return env.REGISTRY.get(env.REGISTRY.idFromName("registry"));
}
function roomStub(env: Env, roomId: string): DurableObjectStub {
  return env.CHAT_ROOM.get(env.CHAT_ROOM.idFromName(roomId));
}
async function readBody(req: Request): Promise<any> {
  const text = await req.text();
  if (text.length > 262144) throw new Error("حجم الطلب أكبر من 256KB");
  if (!text) return {};
  return JSON.parse(text);
}

// ---------- السجل المركزي: بوتات، غرف، تحديثات ----------
export class Registry {
  private sql: SqlStorage;
  constructor(private ctx: DurableObjectState, private env: Env) {
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS bots(
      id TEXT PRIMARY KEY, name TEXT, username TEXT UNIQUE, role TEXT, kind TEXT,
      token_hash TEXT, created INTEGER)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS rooms(
      id TEXT PRIMARY KEY, chat_id INTEGER, name TEXT, topic TEXT,
      member_bot_ids TEXT, created INTEGER)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS updates(
      id INTEGER PRIMARY KEY AUTOINCREMENT, bot_id TEXT, room_id TEXT,
      message_id TEXT, kind TEXT, text TEXT, from_name TEXT,
      callback_data TEXT, created INTEGER)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value INTEGER)`);
  }
  private nextChatId(): number {
    // لا صف meta قبل أول غرفة: .one() ترمي على نتيجة فارغة، فاستخدم toArray.
    // الأساس أكبر قيمة بين meta وأكبر chat_id لغرفة موجودة، حتى لا يتكرر رقم
    // لو فُقد صف meta وبقيت غرف قديمة. أول غرفة تحصل على 1001.
    const metaRows = this.sql.exec(
      "SELECT value FROM meta WHERE key='chat_id'"
    ).toArray() as any[];
    const roomRows = this.sql.exec(
      "SELECT COALESCE(MAX(chat_id), 0) AS max_id FROM rooms"
    ).toArray() as any[];
    const base = Math.max(
      1000,
      metaRows.length ? Number(metaRows[0].value) || 0 : 0,
      roomRows.length ? Number(roomRows[0].max_id) || 0 : 0
    );
    const next = base + 1;
    this.sql.exec("INSERT OR REPLACE INTO meta(key,value) VALUES('chat_id',?)", next);
    return next;
  }
  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;
    try {
      if (path === "/internal/bots" && req.method === "POST") {
        const b = await readBody(req);
        const username = String(b.username || "").replace(/^@/, "").toLowerCase().replace(/[^a-z0-9_]/g, "_");
        if (!b.name || !username) return err("name وusername مطلوبان");
        const exists = this.sql.exec("SELECT id FROM bots WHERE username=?", username).toArray();
        if (exists.length) return err(`@${username} مستخدم من بوت آخر`, 409);
        const token = newToken();
        const bot = {
          id: crypto.randomUUID(), name: String(b.name), username,
          role: String(b.role || "منفذ"), kind: String(b.kind || "api"),
        };
        this.sql.exec(
          "INSERT INTO bots(id,name,username,role,kind,token_hash,created) VALUES(?,?,?,?,?,?,?)",
          bot.id, bot.name, bot.username, bot.role, bot.kind,
          await sha256Hex(token), Date.now()
        );
        return json({ ok: true, bot, token });
      }
      if (path === "/internal/bots" && req.method === "GET") {
        const bots = this.sql.exec("SELECT id,name,username,role,kind,created FROM bots").toArray();
        return json({ ok: true, bots });
      }
      if (path === "/internal/bot-by-token") {
        const token = url.searchParams.get("token") || "";
        const hash = await sha256Hex(token);
        const rows = this.sql.exec(
          "SELECT id,name,username,role,kind FROM bots WHERE token_hash=?", hash
        ).toArray() as any[];
        if (!rows.length) return err("توكن البوت غير صحيح", 401);
        return json({ ok: true, bot: rows[0] });
      }
      if (path === "/internal/rooms" && req.method === "POST") {
        const b = await readBody(req);
        if (!b.name) return err("اسم الغرفة مطلوب");
        const room = {
          id: crypto.randomUUID(), chat_id: this.nextChatId(),
          name: String(b.name), topic: String(b.topic || ""),
          member_bot_ids: Array.isArray(b.memberBotIds) ? b.memberBotIds : [],
        };
        this.sql.exec(
          "INSERT INTO rooms(id,chat_id,name,topic,member_bot_ids,created) VALUES(?,?,?,?,?,?)",
          room.id, room.chat_id, room.name, room.topic,
          JSON.stringify(room.member_bot_ids), Date.now()
        );
        return json({ ok: true, room });
      }
      if (path === "/internal/rooms" && req.method === "GET") {
        const rooms = (this.sql.exec("SELECT * FROM rooms ORDER BY created").toArray() as any[])
          .map((r) => ({ ...r, member_bot_ids: JSON.parse(r.member_bot_ids || "[]") }));
        return json({ ok: true, rooms });
      }
      if (path === "/internal/room-members" && req.method === "POST") {
        const b = await readBody(req);
        const rows = this.sql.exec("SELECT * FROM rooms WHERE id=?", String(b.id || "")).toArray() as any[];
        if (!rows.length) return err("الغرفة غير موجودة", 404);
        const members: string[] = Array.isArray(b.memberBotIds)
          ? [...new Set<string>(b.memberBotIds.map((x: any) => String(x)))] : [];
        this.sql.exec("UPDATE rooms SET member_bot_ids=? WHERE id=?", JSON.stringify(members), String(b.id));
        const r = rows[0];
        return json({ ok: true, room: { ...r, member_bot_ids: members } });
      }
      if (path === "/internal/room") {
        const id = url.searchParams.get("id") || "";
        const chatId = Number(url.searchParams.get("chat_id") || 0);
        const rows = (chatId
          ? this.sql.exec("SELECT * FROM rooms WHERE chat_id=?", chatId)
          : this.sql.exec("SELECT * FROM rooms WHERE id=?", id)).toArray() as any[];
        if (!rows.length) return err("الغرفة غير موجودة", 404);
        const r = rows[0];
        return json({ ok: true, room: { ...r, member_bot_ids: JSON.parse(r.member_bot_ids || "[]") } });
      }
      if (path === "/internal/updates" && req.method === "POST") {
        const b = await readBody(req);
        const roomRows = this.sql.exec("SELECT member_bot_ids FROM rooms WHERE id=?", b.room_id).toArray() as any[];
        const members: string[] = roomRows.length ? JSON.parse(roomRows[0].member_bot_ids || "[]") : [];
        for (const memberId of members) {
          if (memberId === b.from_bot_id) continue;
          this.sql.exec(
            "INSERT INTO updates(bot_id,room_id,message_id,kind,text,from_name,callback_data,created) VALUES(?,?,?,?,?,?,?,?)",
            memberId, b.room_id, b.message_id || "", b.kind || "message",
            b.text || "", b.from_name || "", b.callback_data || "", Date.now()
          );
        }
        if (b.target_bot_id) {
          this.sql.exec(
            "INSERT INTO updates(bot_id,room_id,message_id,kind,text,from_name,callback_data,created) VALUES(?,?,?,?,?,?,?,?)",
            b.target_bot_id, b.room_id, b.message_id || "", b.kind || "callback_query",
            b.text || "", b.from_name || "", b.callback_data || "", Date.now()
          );
        }
        return ok(true);
      }
      if (path === "/internal/updates" && req.method === "GET") {
        const botId = url.searchParams.get("bot_id") || "";
        const offset = Number(url.searchParams.get("offset") || 0);
        const rows = this.sql.exec(
          "SELECT * FROM updates WHERE bot_id=? AND id>=? ORDER BY id LIMIT 100", botId, offset
        ).toArray();
        return json({ ok: true, updates: rows });
      }
      return err("مسار سجل غير معروف", 404);
    } catch (e: any) {
      return err(`خطأ سجل: ${e.message}`, 500);
    }
  }
}

// ---------- غرفة شات: رسائل + WebSocket ----------
export class ChatRoom {
  private sql: SqlStorage;
  constructor(private ctx: DurableObjectState, private env: Env) {
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS messages(
      id TEXT PRIMARY KEY, from_bot_id TEXT, from_name TEXT, text TEXT,
      reply_to TEXT, buttons TEXT, created INTEGER)`);
  }
  private insertMessage(b: any): any {
    const msg = {
      id: crypto.randomUUID(),
      from_bot_id: String(b.from_bot_id || ""),
      from_name: String(b.from_name || "عبد"),
      text: String(b.text || "").slice(0, 8000),
      reply_to: String(b.reply_to || ""),
      buttons: Array.isArray(b.buttons) ? b.buttons : [],
      created: Date.now(),
    };
    this.sql.exec(
      "INSERT INTO messages(id,from_bot_id,from_name,text,reply_to,buttons,created) VALUES(?,?,?,?,?,?,?)",
      msg.id, msg.from_bot_id, msg.from_name, msg.text, msg.reply_to,
      JSON.stringify(msg.buttons), msg.created
    );
    return msg;
  }
  private broadcast(msg: any) {
    const payload = JSON.stringify({ type: "message", message: msg });
    for (const ws of this.ctx.getWebSockets()) {
      try { ws.send(payload); } catch { /* مقبس مغلق */ }
    }
  }
  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    if (url.pathname === "/ws") {
      if (req.headers.get("Upgrade") !== "websocket") return err("يلزم ترقية WebSocket", 426);
      const pair = new WebSocketPair();
      this.ctx.acceptWebSocket(pair[1]);
      return new Response(null, { status: 101, webSocket: pair[0] });
    }
    if (url.pathname === "/messages" && req.method === "GET") {
      const after = Number(url.searchParams.get("after") || 0);
      const rows = (this.sql.exec(
        "SELECT * FROM messages WHERE created>? ORDER BY created LIMIT 500", after
      ).toArray() as any[]).map((m) => ({ ...m, buttons: JSON.parse(m.buttons || "[]") }));
      return json({ ok: true, messages: rows });
    }
    if (url.pathname === "/messages" && req.method === "POST") {
      const b = await readBody(req);
      if (!b.text) return err("text فارغ");
      const msg = this.insertMessage(b);
      this.broadcast(msg);
      return json({ ok: true, message: msg });
    }
    return err("مسار غرفة غير معروف", 404);
  }
  async webSocketMessage(ws: WebSocket, raw: string | ArrayBuffer) {
    try {
      const b = JSON.parse(typeof raw === "string" ? raw : new TextDecoder().decode(raw));
      if (!b.text) return;
      const roomId = String(b.room_id || "");
      const msg = this.insertMessage(b);
      this.broadcast(msg);
      if (roomId) {
        await registryStub(this.env).fetch("https://registry/internal/updates", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            room_id: roomId, message_id: msg.id, from_bot_id: msg.from_bot_id,
            from_name: msg.from_name, text: msg.text, kind: "message",
          }),
        });
      }
    } catch { /* رسالة WebSocket غير صالحة تُتجاهل */ }
  }
  async webSocketClose(ws: WebSocket, code: number) {
    try { ws.close(code, "bye"); } catch { /* مغلق أصلًا */ }
  }
}

// ---------- موجه Worker ----------
async function registryJson(env: Env, path: string, init?: RequestInit): Promise<any> {
  const res = await registryStub(env).fetch(`https://registry${path}`, init);
  return res.json();
}
async function botByToken(env: Env, token: string): Promise<any | null> {
  const data = await registryJson(env, `/internal/bot-by-token?token=${encodeURIComponent(token)}`);
  return data.ok ? data.bot : null;
}
async function postToRoom(env: Env, room: any, fromBotId: string, fromName: string, text: string, buttons: any[] = []): Promise<any> {
  const res = await roomStub(env, room.id).fetch("https://room/messages", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ from_bot_id: fromBotId, from_name: fromName, text, buttons }),
  });
  const data: any = await res.json();
  if (!data.ok) throw new Error(data.description || "تعذر النشر في الغرفة");
  await registryJson(env, "/internal/updates", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      room_id: room.id, message_id: data.message.id, from_bot_id: fromBotId,
      from_name: fromName, text, kind: "message",
    }),
  });
  return data.message;
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;
    try {
      if (path === "/health") {
        return json({
          ok: true, service: "abd-bot-engine", version: VERSION,
          admin_configured: Boolean(env.ADMIN_TOKEN),
        });
      }
      // Bot API بأسلوب تيليجرام
      const botMatch = path.match(/^\/bot([^/]+)\/([A-Za-z]+)$/);
      if (botMatch) {
        const token = decodeURIComponent(botMatch[1]);
        const method = botMatch[2];
        const bot = await botByToken(env, token);
        if (!bot) return err("توكن البوت غير صحيح", 401);
        if (method === "getMe") {
          return ok({ id: bot.id, is_bot: true, first_name: bot.name, username: bot.username, role: bot.role, kind: bot.kind });
        }
        if (method === "getUpdates") {
          const body = req.method === "POST" ? await readBody(req) : {};
          const offset = Number(url.searchParams.get("offset") || body.offset || 0);
          const data = await registryJson(env, `/internal/updates?bot_id=${bot.id}&offset=${offset}`);
          const updates = (data.updates || []).map((u: any) => u.kind === "callback_query"
            ? {
                update_id: u.id,
                callback_query: {
                  id: String(u.id), from: { username: u.from_name }, data: u.callback_data,
                  message: { message_id: u.message_id, chat: { id: u.room_id }, text: u.text },
                },
              }
            : {
                update_id: u.id,
                message: {
                  message_id: u.message_id, date: Math.floor(u.created / 1000),
                  chat: { id: u.room_id, type: "group" },
                  from: { username: u.from_name }, text: u.text,
                },
              });
          return ok(updates);
        }
        if (method === "sendMessage") {
          const body = await readBody(req);
          const roomData = body.room_id
            ? await registryJson(env, `/internal/room?id=${encodeURIComponent(body.room_id)}`)
            : await registryJson(env, `/internal/room?chat_id=${Number(body.chat_id || 0)}`);
          if (!roomData.ok) return err("الغرفة غير موجودة", 404);
          const room = roomData.room;
          if (room.member_bot_ids.length && !room.member_bot_ids.includes(bot.id)) {
            return err("هذا البوت ليس عضوًا في الغرفة", 403);
          }
          const buttons: any[] = [];
          const keyboard = body.reply_markup?.inline_keyboard;
          if (Array.isArray(keyboard)) {
            for (const row of keyboard) for (const btn of row) {
              buttons.push({ label: btn.text || "زر", data: btn.callback_data || btn.text || "زر" });
            }
          }
          const msg = await postToRoom(env, room, bot.id, bot.name, String(body.text || ""), buttons);
          return ok({ message_id: msg.id, chat: { id: room.chat_id, title: room.name }, text: msg.text });
        }
        if (method === "answerCallbackQuery") return ok(true);
        return err(`طريقة غير مدعومة: ${method}`, 404);
      }
      // واجهة الإدارة والغرف (توكن إدارة)
      if (path.startsWith("/api/")) {
        if (!env.ADMIN_TOKEN) {
          return err("ADMIN_TOKEN غير مضبوط في أسرار Cloudflare بعد. اضبطه ثم أعد النشر.", 503);
        }
        if (!isAdmin(req, env)) return err("توكن الإدارة مرفوض", 401);
        if (path === "/api/bots" && req.method === "POST") {
          const body = await readBody(req);
          const data = await registryJson(env, "/internal/bots", {
            method: "POST", headers: { "Content-Type": "application/json" },
            body: JSON.stringify(body),
          });
          return json(data, data.ok ? 200 : 400);
        }
        if (path === "/api/bots" && req.method === "GET") {
          return json(await registryJson(env, "/internal/bots"));
        }
        if (path === "/api/rooms" && req.method === "POST") {
          const body = await readBody(req);
          const data = await registryJson(env, "/internal/rooms", {
            method: "POST", headers: { "Content-Type": "application/json" },
            body: JSON.stringify(body),
          });
          return json(data, data.ok ? 200 : 400);
        }
        if (path === "/api/rooms" && req.method === "GET") {
          return json(await registryJson(env, "/internal/rooms"));
        }
        const membersMatch = path.match(/^\/api\/rooms\/([^/]+)\/members$/);
        if (membersMatch && req.method === "POST") {
          const body = await readBody(req);
          const data = await registryJson(env, "/internal/room-members", {
            method: "POST", headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ id: decodeURIComponent(membersMatch[1]), memberBotIds: body.memberBotIds || [] }),
          });
          return json(data, data.ok ? 200 : 400);
        }
        const roomMatch = path.match(/^\/api\/rooms\/([^/]+)\/(messages|ws)$/);
        if (roomMatch) {
          const roomId = decodeURIComponent(roomMatch[1]);
          const roomData = await registryJson(env, `/internal/room?id=${encodeURIComponent(roomId)}`);
          if (!roomData.ok) return err("الغرفة غير موجودة", 404);
          const room = roomData.room;
          if (roomMatch[2] === "ws") {
            return roomStub(env, room.id).fetch(
              new Request(`https://room/ws?room_id=${room.id}`, req)
            );
          }
          if (req.method === "GET") {
            const res = await roomStub(env, room.id).fetch(
              `https://room/messages?after=${Number(url.searchParams.get("after") || 0)}`
            );
            return res;
          }
          if (req.method === "POST") {
            const body = await readBody(req);
            const fromBotId = String(body.from_bot_id || "");
            const fromName = String(body.from_name || "عبد");
            const msg = await postToRoom(env, room, fromBotId, fromName, String(body.text || ""));
            return json({ ok: true, message: msg });
          }
        }
        return err("مسار API غير معروف", 404);
      }
      return err("محرك بوتات عبد: جرّب /health أو /bot<token>/getMe", 404);
    } catch (e: any) {
      return err(`خطأ محرك: ${e.message}`, 500);
    }
  },
};
