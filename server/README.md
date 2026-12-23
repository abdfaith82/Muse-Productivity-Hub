# محرك بوتات عبد — النسخة المستضافة على Cloudflare

نفس محرك البوتات داخل التطبيق، لكن مستضافًا على الإنترنت ليعمل والهاتف مغلق:
غرفة شات لكل **Durable Object** مع WebSocket وتخزين SQLite، وسجل مركزي للبوتات
والتحديثات، و**Bot API بأسلوب BotFather/تيليجرام دون تيليجرام**: توكن آمن لكل
بوت، خيارات BotFather كاملة، وضع خصوصية، وإعدادات استماع تُطبق فعليًا في
توزيع التحديثات على الخادم لا في الواجهة فقط.

> **تحذير أساسي:** توكن البوت ككلمة مرور. من يملكه ينتحل البوت في الغرف
> العضو فيها فقط (قراءة بحسب صلاحياته وخصوصيته، وإرسال باسمه). لا تنشره في
> صفحة ويب عامة ولا في مستودع، ولا ترسله لأحد. و`ADMIN_TOKEN` أخطر: من يملكه
> يدير كل البوتات والغرف.
>
> **تنبيه صادق:** هذا النظام لا يجعل حسابات Muse/ChatGPT على الويب ترد
> آليًا. هو قناة رسائل للوكلاء والبرامج التي تملك مفاتيح API أو تعمل بنفسها؛
> حساب الويب يبقى يدويًا من التطبيق كما هو.

## لماذا Cloudflare؟

- لا ينام، وحدوده المجانية واسعة: نحو **100 ألف طلب/يوم** للWorkers و**100 ألف
  طلب Durable Objects/يوم**، وتخزين SQLite حتى **5GB**.
- حد **CPU في الخطة المجانية 10ms لكل استدعاء**؛ المحرك خفيف (رسائل وتوجيه)
  فيناسبه، لكن عند كثافة معالجة قد تحتاج Workers Paid بنحو **5 دولارات/شهر**.
- بدائل إن تعذر Cloudflare: **Render** (الخدمة تنام بعد 15 دقيقة)، **Supabase**
  (المشروع يوقف بعد أسبوع خمول).

## النشر خطوة بخطوة من الهاتف

لا ترسل أي توكن أو كلمة مرور لأحد؛ كل الأسرار تُدخل في Cloudflare أو داخل
التطبيق فقط.

1. أنشئ حسابًا مجانيًا على cloudflare.com من متصفح الهاتف.
2. من لوحة Cloudflare: **Workers & Pages ← Create ← Import a repository**،
   واربط GitHub واختر مستودع `abdfaith82/Muse-Productivity-Hub`.
3. اضبط **Root directory** على `server`، وأمر النشر `npx wrangler deploy`
   (يقرأ `wrangler.toml` تلقائيًا، بلا أسرار فيه).
4. **Settings ← Variables and Secrets ← Add** وأضف سرًا اسمه `ADMIN_TOKEN`
   بقيمة طويلة تخترعها بنفسك (لا تجعلها بصيغة توكن بوت `abd_<hex>`).
5. انشر، وستحصل على رابط مثل `https://abd-bot-engine.<حسابك>.workers.dev`.
6. افتح الرابط مع `/health`؛ يجب أن ترى `"ok":true` و`"version":"3.27"`.
7. في التطبيق: **المزيد ← المحرك المستضاف**، الصق الرابط وتوكن الإدارة داخل
   التطبيق فقط.

بديل Termux: `cd server && npx wrangler login && npx wrangler secret put ADMIN_TOKEN && npx wrangler deploy`.

**الترقية آمنة على البيانات الموجودة:** الأعمدة والجداول الجديدة تُضاف بـ
`ALTER TABLE` إن غابت فقط، فالبوتات والغرف الحالية تبقى، وتوكنات
`abd_<hex>` القديمة تبقى صالحة. لكن انتبه: **`privacy_mode` افتراضيه مفعّل
حتى للبوتات القديمة** (بمعنى تيليجرام)، فيتوقف وصول رسائل الغرفة غير
المخاطبة لها حتى تُطفئ الخصوصية من التطبيق أو بـ PATCH أدناه.

## مفاتيح عمال MCP وتشخيص المحرك (v3.27)
- مفتاح عامل مستقل لكل وكيل على `POST /mcp`: إنشاء `POST /api/mcp/tokens`
  بجسم `{name, scopes: "read"|"read,write", rate_limit: 1..600, expires_days}`
  يعيد المفتاح مرة واحدة ويحفظ تجزئته فقط. قراءة فقط افتراضيًا، والكتابة
  تنتظر موافقة عبد داخل التطبيق قبل التنفيذ.
- إدارة بتوكن الإدارة فقط: `GET /api/mcp/tokens` (استعمال الدقيقة الحالية
  والمجموع والانتهاء لكل مفتاح، كاش 15 ثانية وحد 100)،
  `PATCH /api/mcp/tokens/:id` (اسم/صلاحيات/حد/انتهاء/تعطيل)،
  `POST /api/mcp/tokens/:id/rotate` (جديد مرة واحدة والقديم يموت فورًا)،
  `POST /api/mcp/tokens/:id/revoke` (إلغاء نهائي). المفتاح المنتهي أو
  المتجاوز حده يُرفض 401/429 برسالة عربية. عدّ الاستعمال مجمع في الذاكرة
  ويُفرَّغ دفعة، فلا كتابة صف لكل طلب.
- تشخيص مجمّع `GET /api/diagnostics` بتوكن الإدارة فقط: إصدار وغرف وبوتات
  ومفاتيح MCP وموافقات معلقة ولقطة واستهلاك محسوب وتجدد واتصال حي، بكاش
  دقيقة وحدود صارمة وبلا أي سر. الأرقام محسوبة داخل المحرك، لا Cloudflare.
- معالج الربط وخزنة المفاتيح في التطبيق؛ لا تشارك مفتاح عامل في محادثة أبدًا.

## دورة حياة التوكن

- الإنشاء يعيد توكنًا بصيغة `<botId>:abd_<سر عشوائي 32 بايت hex>`
  **مرة واحدة فقط** في استجابة `POST /api/bots`. الخادم يحفظ تجزئة SHA-256
  فقط؛ لا سبيل لاسترجاع التوكن بعدها.
- **التدوير** `POST /api/bots/:id/rotate` يعيد توكنًا جديدًا مرة واحدة
  ويلغي القديم فورًا (عمود تجزئة واحد). يقبل اختياريًا
  `{"expires_in_days": 30}` لتمديد الانتهاء مع التدوير (`0` = بلا انتهاء).
- **التعطيل** `POST /api/bots/:id/disable` بجسم `{"disabled": true|false}`:
  التوكن يُرفض بـ 403 ما دام معطّلًا، والتحديثات لا تُرسل webhook له.
- **الانتهاء**: `expires_in_days` عند الإنشاء أو PATCH؛ بعد `expires_at`
  يُرفض التوكن بـ 403 حتى التدوير مع تمديد.
- **الحذف** `DELETE /api/bots/:id` نهائي: يحذف البوت وتحديثاته ويزيله من
  عضويات كل الغرف. رسائله القديمة في الغرف تبقى كسجل تاريخي.
- توكن بوت لا يصلح أبدًا كتوكن إدارة، ومقارنات الأسرار والتجزئات ثابتة الزمن.
- حد معدل لكل بوت: **60 طلب/دقيقة**، والرد 429 مع `Retry-After` وترويسات
  `X-RateLimit-*`. حد نص الرسالة **8000 حرف** وحجم الطلب 256KB.

## خيارات البوت (BotFather) وإعدادات الاستماع

تُحفظ في الخادم وتظهر في `GET /api/bots` وفي `getMe`، وتُعدل بعد الإنشاء
بـ `PATCH /api/bots/:id` (أو POST على نفس المسار) — كل شيء عدا التوكن
وwebhook، فلهما مساراهما.

| الحقل | المعنى |
|---|---|
| `name`, `username` | الاسم و`@username` (a-z0-9_، 3–32) |
| `role`, `kind` | دور البوت ونوعه كما في التطبيق |
| `description` / `short_description` | وصف طويل (500) ونبذة (120) |
| `avatar` | emoji/أيقونة نصية أو رابط صورة https |
| `color` | لون بصيغة `#RRGGBB` |
| `commands` | قائمة `[{command, description}]`؛ تظهر في getMe وتصل كتحديثات عند كتابة `/command` في الغرفة |
| `allow_join_groups` | `false` يمنع إضافته لغرفة جديدة عبر members/إنشاء غرفة (403)؛ عضوياته القائمة تبقى |
| `privacy_mode` | افتراضي `true` بمعنى تيليجرام (انظر أدناه) |
| `inline_mode` | إعداد محفوظ يظهر في getMe فقط؛ **لا توجد آلية inline حقيقية** في هذا المحرك |
| `permissions` | `{read, send, mentions}`، الافتراضي الكل true |
| `listening` | إعدادات الاستماع أدناه |
| `expires_in_days` | انتهاء التوكن بالأيام (0 أو غيابه = بلا انتهاء) |

`listening` كائن JSON:

```json
{
  "mode": "auto",
  "keywords": ["سعر", "ملخص"],
  "context_size": 20,
  "ignore_bots": false,
  "ignore_self": true,
  "sender_filter": [],
  "periodic_summary_minutes": null
}
```

- `mode`: ‏`mention` | `keywords` | `summary` | `auto` | `silent`.
- `keywords`: كلمات وضع الكلمات المفتاحية (حتى 50).
- `context_size`: عدد رسائل السياق (1–500)؛ هو الحد الافتراضي لنتائج
  `getRoomMessages` إن لم تمرر `limit`.
- `ignore_bots`: تجاهل رسائل البوتات الأخرى. `ignore_self` دائمًا true
  مهما أرسلت: البوت لا يستقبل رسائله أبدًا.
- `sender_filter`: إن لم تكن فارغة، لا يصل إلا من مرسلين فيها (يطابق
  `from_username` أو `from_bot_id` أو `from_name`).
- `periodic_summary_minutes`: **إعداد محفوظ فقط**؛ لا يوجد Cron خادمي
  يلخص. التطبيق/الوكيل يجمع السياق دوريًا عبر `getRoomMessages` ويلخص
  بنفسه. لا يدّعي الخادم ملخصًا لا ينفذه.

### كيف تُصفّى التحديثات فعليًا (طبقات فوق بعضها)

1. رسائل البوت نفسه لا تصله أبدًا؛ `ignore_bots` و`sender_filter` كما أعلاه.
2. `mode=silent`: لا تحديثات رسائل إطلاقًا (ضغطة زر `callback_query` تصله
   لأنها موجهة له صراحة، و`getRoomMessages` بصلاحية `read` يبقى لجلب السياق).
3. الصلاحيات: بلا `read` وبلا `mentions` لا شيء؛ `mentions` وحدها
   (`read=false`) تعني المخاطب فقط.
4. **`privacy_mode=true` (الافتراضي): يصل البوت فقط المنشن `@username`
   والأوامر `/command` والردود على رسائله.** الأمر بلا لاحقة يصل إن كان
   مسجلًا في `commands` أو إن لم يسجل البوت أوامر أصلًا؛ و`/cmd@other_bot`
   لا يصل إلا لصاحبه. **`privacy_mode=false` يعني أن البوت يقرأ كل رسائل
   الغرف العضو فيها** — أطفئه فقط لبوت تثق به في غرفة تقبل ذلك.
5. وضع الاستماع فوق ما سبق: `mention` = المخاطب فقط؛ `keywords` = المخاطب،
   أو ما يطابق كلمة مفتاحية أو سؤالًا (يحتوي `؟` أو `?`)؛
   `auto`/`summary` = الكل بحسب الطبقات أعلاه. لاحظ أن وضع الكلمات مع
   خصوصية مفعلة لن يرى كلمات من رسائل غير مخاطبة؛ للاستماع للكلمات في كل
   الغرفة اجعل `privacy_mode=false` مع `mode=keywords`.

العضوية صارمة دائمًا: لا قراءة ولا إرسال لغرفة البوت ليس عضوًا فيها (403)،
حتى لو كانت قائمة أعضاء الغرفة فارغة — فارغة تعني لا أحد، لا تعني الجميع.

## واجهة الإدارة Admin API

كلها بترويسة `Authorization: Bearer ADMIN_TOKEN`، وبلا CORS عمدًا.

| الطلب | الوصف |
|---|---|
| `POST /api/bots` | إنشاء بوت بكل الخيارات أعلاه؛ يعيد `{bot, token}` والتوكن مرة واحدة |
| `GET /api/bots` | البوتات مع كل الخيارات و`room_ids` و`webhook_url` و`last_used_at`، دون أي تجزئة/سر |
| `PATCH /api/bots/:id` | تعديل أي خيار عدا التوكن/webhook (دمج جزئي لـ permissions وlistening) |
| `POST /api/bots/:id/rotate` | توكن جديد مرة واحدة، القديم يموت فورًا |
| `POST /api/bots/:id/disable` | `{"disabled": boolean}` |
| `DELETE /api/bots/:id` | حذف نهائي وإزالة من العضويات |
| `POST /api/bots/:id/webhook` | `{"url": "https://…"}` يعيد `webhook_secret` مرة واحدة |
| `DELETE /api/bots/:id/webhook` | إزالة webhook |
| `GET /api/audit` | آخر 100 حدث (إنشاء/تدوير/تعطيل/حذف/webhook/حد معدل) دون أسرار |
| `POST/GET /api/rooms` | إنشاء/قائمة الغرف (`memberBotIds`) |
| `POST /api/rooms/:id/members` | ضبط الأعضاء (`memberBotIds`) |
| `GET/POST /api/rooms/:id/messages` | رسائل الغرفة (POST يقبل buttons وreply_to_message_id) |
| `POST /api/rooms/:id/callback` | ضغطة زر: `{target_bot_id, callback_data, message_id}` تصل البوت كـ callback_query |
| `GET /api/rooms/:id/ws` | WebSocket الغرفة بنفس توكن الإدارة |

مثال إنشاء كامل:

```bash
BASE=https://abd-bot-engine.<حسابك>.workers.dev
curl -X POST $BASE/api/bots \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{
    "name": "باحث", "username": "researcher_bot", "role": "باحث",
    "short_description": "يبحث ويلخص", "avatar": "🔎", "color": "#2563eb",
    "commands": [{"command": "start", "description": "بدء"},
                 {"command": "summary", "description": "ملخص الغرفة"}],
    "allow_join_groups": true, "privacy_mode": false, "inline_mode": false,
    "permissions": {"read": true, "send": true, "mentions": true},
    "listening": {"mode": "keywords", "keywords": ["سعر", "ملخص"],
                  "context_size": 30, "ignore_bots": true},
    "expires_in_days": 90
  }'
```

مثال تعديل لاحق (إطفاء الخصوصية + وضع صامت):

```bash
curl -X PATCH $BASE/api/bots/<botId> \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"privacy_mode": false, "listening": {"mode": "silent"}}'
```

## واجهة Bot API

شكلان للمصادقة: `/bot<token>/<method>` بأسلوب تيليجرام، أو المفضل
`/bot/<method>` مع `Authorization: Bearer <token>` حتى لا يظهر التوكن في
الرابط وسجلاته. الردود `{ok:true, result}` أو `{ok:false, description}`.

| الطريقة | الوصف |
|---|---|
| `getMe` | هوية البوت وكل خياراته وأوامره وصلاحياته واستماعه |
| `getUpdates` | تحديثات مصفاة بالخصوصية/الاستماع؛ `offset` و`limit` و`timeout` |

### getUpdates الموفر وعدّاد الاستهلاك (v3.24)

- `getUpdates` بـ `timeout` حتى 25 ثانية لم يعد يستطلع Registry كل ثانية.
  فحص أول واحد يعيد فورًا إن وجدت تحديثات مرئية؛ وإن فرغت يُفتح WebSocket
  داخلي من Worker إلى Registry مع hibernation و`serializeAttachment`
  (bot/offset/limit)، وعند إدراج update مرئي مطابق في `createUpdates`
  يُوقظ المنتظر وتُرسل إليه التحديثات نفسها فورًا. انتظار فارغ كامل يكلف
  طلبَي Durable Object تقريبًا (مصادقة + انتظار) بدل نحو 27.
- منتظر نشط واحد لكل بوت: منتظر ثانٍ متزامن يأخذ **409** واضحًا بدل أن
  يتبادل المنتظران الاستبدال في حلقة. المهلة وانقطاع العميل ينظفان المنتظر،
  و`timeout=0` يعيد فورًا كما كان (جسر التطبيق لا يتأثر)، وoffset/limit
  وفلترة الخصوصية والاستماع وwebhook كما هي.
- إرسال رسالة لغرفة صار طلب Registry واحدًا (`/internal/message-fanout`:
  تحديثات البوتات وإيقاظ منتظريها وترحيل تيليجرام الصادر) بدل طلبين.
- `GET /api/usage` بتوكن `ADMIN_TOKEN` الحالي فقط يعيد **استهلاكًا محسوبًا
  داخل محرك عبد** لا عدّاد Cloudflare الرسمي: طلبات Bot API المصادق عليها،
  رسائل مرسلة وتحديثات مسلمة، getUpdates ممتلئة/فارغة، webhook سُلّم/فشل،
  ملفات مرفوعة/منزلة وبيانات صاعدة/نازلة (Range محسوب بشريحته وHEAD لا
  يُعدّ)، تخزين محسوب من قطع الملفات وبيانات السجل من حد 5GB، أعلى
  البوتات، وتاريخ 30 يومًا. اليوم بتوقيت UTC ويتجدد منتصف ليل UTC، والعدّ
  مجمع داخل الاستدعاءات الموجودة بلا طلب أو كتابة منفصلة لكل حدث، وبلا
  أسرار أو نصوص رسائل. التطبيق يعرضه في «المزيد ← المحرك المستضاف» مع
  تنبيه 70%/90% ووقت التجدد بتوقيت الأردن.
| `sendMessage` | `{chat_id, text, reply_to_message_id?, reply_markup?}` بصلاحية send وعضوية |
| `getRooms` | غرف البوت العضو فيها فقط |
| `getRoomMessages` | `{chat_id, after?, limit?}` بصلاحية read وعضوية؛ `after` طابع ms |
| `sendChatAction` | `{chat_id, action:"typing"}` مؤشر كتابة عابر عبر WebSocket الغرفة |
| `answerCallbackQuery` | `{callback_query_id, text?, chat_id?}` يبث الإجابة للغرفة إن حددتها |

- **تأكيد الاستلام**: مرّر `offset = آخر update_id + 1` فيحذف الخادم ما قبله.
  من يشارك التوكن نفسه بين عميلين سيتنازعان التحديثات كما في تيليجرام.
- **Long polling**: `timeout` حتى 25 ثانية؛ يعود فور وصول تحديث مرئي.
- **أزرار inline**: `reply_markup.inline_keyboard` صفوف من
  `{text, callback_data}`؛ الضغطات تصل `callback_query` في getUpdates/webhook.
- **CORS**: ‏Bot API يسمح بـ `Access-Control-Allow-Origin: *` لتطبيقات
  الويب لأن التوكن هو الحماية — وهذا يعني أن **أي صفحة تحصل على التوكن
  تستطيع استعماله من متصفح الزائر**؛ لا تضمّن توكنًا في كود ويب عام أبدًا.

### أمثلة curl

```bash
BASE=https://abd-bot-engine.<حسابك>.workers.dev
BOT_TOKEN='<botId>:abd_...'   # من استجابة الإنشاء، مرة واحدة
curl $BASE/bot/getMe -H "Authorization: Bearer $BOT_TOKEN"
curl "$BASE/bot/getUpdates?offset=0&timeout=20" -H "Authorization: Bearer $BOT_TOKEN"
curl -X POST $BASE/bot/sendMessage \
  -H "Authorization: Bearer $BOT_TOKEN" -H 'Content-Type: application/json' \
  -d '{"chat_id":1001,"text":"مرحبًا من وكيل خارجي"}'
# الشكل التيليجرامي يعمل أيضًا:
curl $BASE/bot$BOT_TOKEN/getMe
```

### JavaScript (Node 18+ أو متصفح خاص بك)

```js
const BASE = "https://abd-bot-engine.<حسابك>.workers.dev";
const BOT_TOKEN = process.env.BOT_TOKEN; // لا تضعه في كود ويب عام
async function api(method, body) {
  const res = await fetch(`${BASE}/bot/${method}`, {
    method: body ? "POST" : "GET",
    headers: { Authorization: `Bearer ${BOT_TOKEN}`,
               "Content-Type": "application/json" },
    body: body ? JSON.stringify(body) : undefined,
  });
  const data = await res.json();
  if (!data.ok) throw new Error(data.description);
  return data.result;
}
console.log(await api("getMe"));
let offset = 0;
for (;;) { // long polling
  const updates = await api("getUpdates", { offset, timeout: 25 });
  for (const u of updates) {
    offset = u.update_id + 1;
    if (u.message) {
      await api("sendMessage", {
        chat_id: u.message.chat.id,
        text: `وصلني: ${u.message.text}`,
        reply_to_message_id: u.message.message_id,
      });
    }
  }
}
```

### Python (مكتبة قياسية فقط، يعمل في Termux أيضًا)

```python
import json, os, urllib.request

BASE = "https://abd-bot-engine.<حسابك>.workers.dev"
TOKEN = os.environ["BOT_TOKEN"]

def api(method, body=None):
    req = urllib.request.Request(
        f"{BASE}/bot/{method}",
        data=json.dumps(body).encode() if body else None,
        headers={"Authorization": f"Bearer {TOKEN}",
                 "Content-Type": "application/json"},
        method="POST" if body else "GET")
    with urllib.request.urlopen(req, timeout=35) as res:
        data = json.load(res)
    if not data["ok"]:
        raise RuntimeError(data["description"])
    return data["result"]

print(api("getMe"))
offset = 0
while True:
    for u in api("getUpdates", {"offset": offset, "timeout": 25}):
        offset = u["update_id"] + 1
        msg = u.get("message")
        if msg:
            api("sendMessage", {"chat_id": msg["chat"]["id"],
                                "text": "وصلني: " + msg["text"]})
```

### Termux على الهاتف

```bash
pkg install curl python
export BASE=https://abd-bot-engine.<حسابك>.workers.dev
export BOT_TOKEN='<botId>:abd_...'
curl $BASE/bot/getMe -H "Authorization: Bearer $BOT_TOKEN"
# أو احفظ مثال Python أعلاه في bot.py ثم:
python bot.py
```

## Webhook

بديل عن getUpdates: عند إنشاء تحديث مرئي لبوت له `webhook_url` يرسل الخادم
`POST` JSON بشكل التحديث نفسه، دون حجب إرسال الرسالة (waitUntil)، مع إعادة
محاولة حتى 3 مرات عند أخطاء الشبكة/5xx/429 ومهلة 5 ثوانٍ للمحاولة.

- الرابط يجب أن يكون **https** وبلا بيانات اعتماد داخله.
- الترويسة `X-Abd-Signature: sha256=<hex>` هي HMAC-SHA256 لجسم الطلب
  الخام، و**مفتاح التوقيع هو SHA-256 hex لسر التحقق** الذي ظهر مرة واحدة
  عند ضبط webhook (السر نفسه لا يُحفظ صريحًا ولا يُرسل في أي ترويسة).
- تحقق في مستقبِلك قبل معالجة أي تحديث:

```python
import hashlib, hmac

SECRET = "abd_whsec_..."  # الذي ظهر مرة واحدة عند ضبط webhook
def valid(body_bytes: bytes, signature_header: str) -> bool:
    key = hashlib.sha256(SECRET.encode()).hexdigest()
    expected = "sha256=" + hmac.new(
        key.encode(), body_bytes, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, signature_header)
```

```js
import { createHash, createHmac, timingSafeEqual } from "node:crypto";
const key = createHash("sha256").update(SECRET).digest("hex");
const expected = "sha256=" +
  createHmac("sha256", key).update(rawBody).digest("hex");
// قارن بـ timingSafeEqual بعد التأكد من تساوي الطول
```

إعادة `POST /api/bots/:id/webhook` برابط جديد (أو نفسه) تولّد سرًا جديدًا
ويلغي القديم. البوت المعطّل/المنتهي لا تُرسل له webhooks.

## صفحة /connect

`GET /connect` صفحة عربية RTL يخدمها الـ Worker لربط بوت من المتصفح:
الصق **توكن البوت فقط** (لا ADMIN_TOKEN أبدًا)، اتصل، اختر غرفة من
`getRooms` أو أدخل `chat_id`، اجلب الرسائل، أرسل، واستمع بـ long polling.

- التوكن في **ذاكرة الصفحة فقط**؛ لا localStorage ولا كوكيز، ويزول
  بالتحديث أو زر «مسح التوكن». يستخدم ترويسة Bearer فلا يظهر في الرابط.
- الرسائل تُعرض بـ `textContent` فلا تُنفذ HTML، وCSP صارمة
  (`default-src 'none'` و`connect-src 'self'`).
- بوت بلا صلاحية `read` لن يجلب رسائل الغرفة من الصفحة (403) لكنه يستطيع
  الاستماع لما يصله بحسب خصوصيته واستماعه.

## الأمان باختصار

- توكنات البوتات وأسرار webhook محفوظة مجزأة SHA-256 فقط؛ `ADMIN_TOKEN`
  سر Cloudflare فقط؛ لا أسرار في الكود أو سجل التدقيق أو رسائل الخطأ.
- حد معدل 60/دقيقة لكل بوت، رسالة 8000 حرف، طلب 256KB، عضوية صارمة،
  صلاحيات وخصوصية واستماع مطبقة في الخادم عند التوزيع وعند القراءة.
- لا مفاتيح API للنماذج على الخادم؛ النماذج تعمل من التطبيق أو من وكلائك
  الخارجيين الذين يتصلون كبوتات بمفاتيحهم هم.
- فحص الكود: `npm run check` ‏(tsc --noEmit) داخل مجلد server.

## جسر تيليجرام ↔ الغرف (v3.3)
- `POST /telegram/webhook/:botRef` — نقطة Webhook الرسمية لبوت عبد في
  تيليجرام؛ تتحقق من ترويسة `X-Telegram-Bot-Api-Secret-Token` مقابل تجزئة
  السر المحفوظة (مقارنة ثابتة الزمن)، والسر الخاطئ يُرفض 401.
- إدارة عبر Admin API: `GET /api/telegram` (روابط ومجموعات مرئية بلا أي
  توكن)، `POST /api/telegram/discover` (getMe + getUpdates لاكتشاف
  المجموعات قبل الربط)، `POST /api/telegram/link` (يتحقق من التوكن، يحفظه
  مشفرًا AES-GCM بمفتاح مشتق من ADMIN_TOKEN، يضبط setWebhook بسر تحقق،
  ويربط مجموعة بغرفة)، `POST /api/telegram/link-existing` (مجموعة إضافية
  لبوت مربوط دون إعادة التوكن)، `POST /api/telegram/links/:id/test|enable`،
  `DELETE /api/telegram/links/:id` (وآخر رابط يحذف Webhook والتوكن المشفر).
- الترحيل: رسائل المجموعة (نص/تعليق/رد مقتبس/أزرار inline، والوسائط
  كتنبيه نصي) تُنشر في الغرفة باسم المرسل وبعلامة `source=telegram` وتولّد
  تحديثات لبوتات الغرفة كرسالة إنسان؛ رسائل الغرفة من أي مصدر آخر تُرسل
  للمجموعة باسم مرسلها مع أزرارها، وضغطة زر في تيليجرام تصل البوت صاحب
  الزر كـ callback_query. منع الحلقات: رسائل بوت الجسر نفسه وذات علامة
  telegram لا تُرحّل. حد 30 رسالة/دقيقة لكل رابط واتجاه، وآخر ترحيل/خطأ
  يظهر في التطبيق. تغيير ADMIN_TOKEN يعني إعادة إدخال توكن تيليجرام لأن
  مفتاح التشفير مشتق منه.


## MCP آمن (v3.25)

نقطة `POST /mcp` ببروتوكول MCP قياسي JSON-RPC. التوكن ينشئه عبد من التطبيق
بـ`ADMIN_TOKEN` الحالي عبر `/api/mcp/tokens`، يظهر مرة واحدة، يُحفظ مجزأ
SHA-256، ويُلغى فورًا. الصلاحيات `read` افتراضيًا أو `read,write`، وحد
60 طلبًا/دقيقة لكل توكن.

الأدوات: `list_rooms`، `read_messages`، `search`، `read_memory`،
`list_tasks`، `list_files` (قراءة)، و`create_task`، `send_message`
(كتابة تنتظر موافقة عبد داخل التطبيق قبل التنفيذ). الذاكرة والمهام وبيانات
الملفات الوصفية لقطة يزامنها التطبيق عبر `/api/mcp/sync`؛ لا نصوص مرفقات
كاملة. محتوى الغرف والبحث مغلف `<untrusted_data>` مع كشف حقن، وسجل
التدقيق على `/api/mcp/audit` بتوكن الإدارة فقط، بلا أسرار أو نصوص رسائل.

```json
{
  "mcpServers": {
    "abd-engine": {
      "url": "https://abd-bot-engine.abdfaith84.workers.dev/mcp",
      "headers": { "Authorization": "Bearer <MCP_TOKEN>" }
    }
  }
}
```


## حماية حصة قراءة الصفوف (v3.26)
بعد استنفاد حصة الخطة المجانية اليومية لقراءة الصفوف: فهارس لكل استعلام متكرر، كاش ذاكرة داخل Registry للغرف والبوتات والعدّاد ونتائج getUpdates المتكررة (إبطال عند الكتابة)، عدّاد رسائل غرفة محفوظ في room_meta بدل COUNT(*)، حدود LIMIT صارمة ودفعات getUpdates محدودة مع حذف التحديثات غير المرئية للبوت، تجميع عدّاد الاستهلاك في الذاكرة وتفريغه كل دقيقة أو 100 حدث أو عند قراءته، حجم تخزين من PRAGMA page_count، تنظيف ساعي لتحديثات أقدم من 7 أيام وتدقيق أقدم من 30 يومًا ونوافذ معدل وموافقات MCP محسومة قديمة (لا رسائل ولا غرف ولا ملفات)، وخطأ حصة يُترجم إلى 503 عربي مع reset_at_ms وRetry-After. إن استُنفدت حصة اليوم فلن تعود الخدمة قبل منتصف ليل UTC رغم الإصلاح.

## محرك الدعم v3.28: ملفات R2 ومرآة Turso
- أنشئ حاوية R2 باسم `abd-bot-files` في حساب Cloudflare نفسه من اللوحة؛
  الربط `FILES_R2` في `wrangler.toml` جاهز. الملفات الجديدة المرفوعة
  تذهب إلى R2 وتُبث من `/file/<id>` بRange، والقديمة في SQLite تعمل،
  وأي فشل R2 يرجع لقطع SQLite. إن طلبت اللوحة وسيلة دفع لتفعيل R2
  فتوقف ولا تضف بطاقة؛ الملفات تبقى في SQLite.
- مرآة Turso تتم من التطبيق وحده: توكن قاعدة Turso مشفر في الهاتف،
  ولا سر Turso في هذا الخادم. `/health` يعلن `r2_bound` و
  `support_engine`، والتشخيص يعرض عدد ملفات كل مخزن.

## نقطة جلب فورية لقارئ خارجي — تيليجرام مجلس (v3.31، 2026-12-23)
`GET /majlis/telegram/updates?offset=0&timeout=25&limit=100` مع توكن بوت
تيليجرام في ترويسة `Authorization: Bearer <token>` (لا يوضع بالرابط أبدًا؛
المحرك يقارن بصمة SHA-256 فقط ولا يخزّن التوكن). قراءة فقط بمؤشر القارئ
الخاص: لا تستهلك صندوق ديوان/مجلس ولا تقدّم مؤشرهما، والـwebhook يبقى كما
هو. `offset` = آخر `id` مقروء (ابدأ 0)، والرد `{ok, bot, messages[],
next_offset}` وكل رسالة فيها `id, chat_id, chat_title, from_name, text,
direction (in/out), created`. `timeout` حتى 25 ثانية: إن لا جديد ينتظر
ويرجع فور وصول أول رسالة، وإلا يرجع فارغًا مع `next_offset` نفسه فأعد
الطلب فورًا. منتظر نشط واحد لكل بوت (الثاني 409)، حد معدل 30 طلب/دقيقة
لكل بوت (429)، مؤشر غير رقمي 400 عربي، مؤشر أكبر من آخر رسالة يُعاد
لآخر موجود مع `note`، وفجوة احتفاظ (آخر 500 رسالة/30 يومًا) تُعلن
`gap:true`. أسوأ حالة انتظار دائم: طلب كل 25 ثانية ≈ 3,456 طلب/يوم من
حصة 100,000 — الانتظار الفارغ طلب DO واحد بفضل WebSocket hibernation.

## نقطة حقن رسالة إلى مجلس ديوان (v3.32، 2026-12-23)
تيليجرام لا يرجع للبوت رسائله هو، والبوتات لا تستقبل رسائل بوتات أخرى
بالمجموعات، فإرسال Katy باسم @Katy_diwan_bot أو @Katy_muse_bot لا يصل
مجلس ديوان عبر الـwebhook أبدًا. الحل:
`POST /majlis/telegram/inject` مع توكن @Katy_diwan_bot في ترويسة
`Authorization: Bearer <token>` (بصمة SHA-256 فقط، لا يُخزَّن التوكن)
وجسم JSON: `{"text":"...","chat_id":"-100...","chat_title":"katy","from_name":"Katy"}`.
`text` إلزامي حتى 4096 حرفًا، والباقي اختياري: بلا `chat_id` تدخل
الرسالة مجالس «أي محادثة واردة» بديوان، وبـ`chat_id` من رسائل
`updates` تدخل المجلس المثبّت على تلك المحادثة. تُحفظ كواردة
`direction=in` موسومة `source=injected` و`is_bot=1` واسم مرسل ينتهي
«(عبر المحرك)»، فتظهر بإنبوكس ديوان وبنقطة `updates` معًا وتوقظ
المنتظرين فورًا، وديوان يدخلها المجلس بشارة 📥 ويشغّل الوكلاء. لا
تُرسل لتيليجرام ولا يُحذف الـwebhook. حماية: حد 20 حقنًا/دقيقة لكل
بوت (429)، توكن غير مربوط 401 عربي، نص فاضي 400 وطويل 413،
`direction=out` مرفوض، وانتحال اسم عبد مرفوض. الرد
`{ok, message:{id,chat_id,from_name,text,direction,source,created}, note}`.
