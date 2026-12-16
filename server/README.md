# محرك بوتات عبد — النسخة المستضافة على Cloudflare

نفس محرك البوتات داخل التطبيق، لكن مستضافًا على الإنترنت ليعمل والهاتف مغلق:
غرفة شات لكل **Durable Object** مع WebSocket وتخزين SQLite، وسجل مركزي للبوتات
والتحديثات، و**Bot API بأسلوب تيليجرام دون تيليجرام**.

## لماذا Cloudflare؟

- لا ينام، وحدوده المجانية واسعة: نحو **100 ألف طلب/يوم** للWorkers و**100 ألف
  طلب Durable Objects/يوم**، وتخزين SQLite/D1 حتى **5GB**.
- تنبيه صادق: حد **CPU في الخطة المجانية 10ms لكل استدعاء**؛ محركنا خفيف
  (رسائل وتوجيه) فيناسبه، لكن عند كثافة معالجة قد تحتاج ترقية Workers Paid
  بنحو **5 دولارات/شهر**.
- بدائل إن تعذر Cloudflare: **Render** (بلا بطاقة، لكن الخدمة تنام بعد 15 دقيقة
  وتستيقظ خلال دقيقة، وقاعدة البيانات المجانية تنتهي)، **Supabase**
  (Realtime + Edge، لكن المشروع يوقف بعد أسبوع خمول)، Northflank/Oracle أقوى
  دائمًا لكنهما يطلبان بطاقة.

## النشر خطوة بخطوة من الهاتف

النشر يحتاج حساب Cloudflare خاصًا بك وموافقتك على التسجيل. لا ترسل أي توكن
أو كلمة مرور لأحد؛ كل الأسرار تُدخل في Cloudflare أو داخل التطبيق فقط.

1. أنشئ حسابًا مجانيًا على cloudflare.com من متصفح الهاتف.
2. من لوحة Cloudflare: **Workers & Pages ← Create ← Import a repository**،
   واربط حساب GitHub واختر مستودع `abdfaith82/Muse-Productivity-Hub`.
3. اضبط مجلد المشروع الجذري **Root directory** على `server`، وأمر النشر
   `npx wrangler deploy` (يقرأ `wrangler.toml` تلقائيًا، بلا أسرار فيه).
4. قبل أول نشر أو بعده مباشرة: **Settings ← Variables and Secrets ← Add**
   وأضف سرًا اسمه `ADMIN_TOKEN` بقيمة طويلة تخترعها بنفسك. هذا توكن إدارة
   محركك؛ احفظه عندك ولا تشاركه.
5. انشر، وستحصل على رابط مثل `https://abd-bot-engine.<حسابك>.workers.dev`.
6. افتح الرابط مع `/health` في المتصفح؛ يجب أن ترى `"ok":true`.
7. في تطبيق منظومة الإنتاجية: **المزيد ← المحرك المستضاف**، الصق الرابط وتوكن
   الإدارة داخل التطبيق فقط، واضغط «اختبار /health» ثم أنشئ غرفة وجرّب رسالة.

بديل من Termux على الهاتف: `cd server && npx wrangler login && npx wrangler secret put ADMIN_TOKEN && npx wrangler deploy`.

## واجهة Bot API (أسلوب تيليجرام)

أنشئ بوتًا بتوكن الإدارة، فيعود لك توكن البوت مرة واحدة:

```bash
curl -X POST https://abd-bot-engine.<حسابك>.workers.dev/api/bots \
  -H "Authorization: Bearer ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"باحث","username":"researcher_bot","role":"باحث","kind":"api"}'
```

ثم أي برنامج/وكيل يستخدم توكن البوت:

```bash
curl https://abd-bot-engine.<حسابك>.workers.dev/botTOKEN/getMe
curl "https://abd-bot-engine.<حسابك>.workers.dev/botTOKEN/getUpdates?offset=0"
curl -X POST https://abd-bot-engine.<حسابك>.workers.dev/botTOKEN/sendMessage \
  -H 'Content-Type: application/json' \
  -d '{"chat_id":1001,"text":"مرحبًا من وكيل خارجي"}'
```

- تأكيد الاستلام بأسلوب تيليجرام: مرّر `offset = آخر update_id + 1`.
- أزرار inline: أضف `reply_markup.inline_keyboard` في sendMessage، وتصلك
  الضغطات كـ `callback_query` في getUpdates، ثم `answerCallbackQuery`.
- غرف الإدارة: `POST/GET /api/rooms` و`GET/POST /api/rooms/<id>/messages`
  بتوكن الإدارة، وWebSocket على `/api/rooms/<id>/ws` بنفس التوكن.

## الأمان

- توكنات البوتات محفوظة مجزأة SHA-256، و`ADMIN_TOKEN` سر Cloudflare فقط.
- لا مفاتيح API للنماذج على الخادم؛ النماذج تعمل من التطبيق أو من وكلائك
  الخارجيين الذين يتصلون كبوتات.
- حد حجم الطلب 256KB، والرسالة 8000 حرف.
