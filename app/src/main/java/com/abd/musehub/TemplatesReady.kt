package com.abd.musehub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------- القوالب الجاهزة v3.5 ----------
// فرق بوتات وبوتات مفردة وغرف ورسائل اختبار بضغطة واحدة.
// القالب لا يحمل مفتاحًا ولا توكنًا أبدًا؛ المفتاح يُلصق داخل التطبيق فقط.

internal val TEMPLATE_PROVIDERS = listOf("Gemini", "Groq", "OpenRouter", "OpenAI", "DeepSeek", "Anthropic Claude")

internal fun providerPreset(label: String): Triple<String, String, String> =
    PROVIDER_PRESETS.firstOrNull { it.first == label } ?: PROVIDER_PRESETS.first { it.first == "Gemini" }

internal fun providerLabelOf(bot: BotDef): String =
    PROVIDER_PRESETS.firstOrNull { it.third.isNotBlank() && it.third == bot.baseUrl }?.first
        ?: when (bot.provider) {
            "gemini" -> "Gemini"
            "anthropic" -> "Anthropic Claude"
            else -> "OpenAI"
        }

internal fun builtinReadyTemplates(): List<ReadyTemplate> = listOf(
    // ===== فرق =====
    ReadyTemplate(
        id = "team-abd-first", title = "فريق عبد الأول 👑", category = "فريق", builtin = true,
        description = "ثلاثة بوتات نموذج API بمفاتيح مجانية، كل واحد بدور، يتسلسلون بالمنشن في غرفة Muse agents: المخطط يخطط ويذكر المنفذ، المنفذ ينفذ ويذكر المراجع، المراجع يصحح ويحكم.",
        roomName = "Muse agents", roomMode = "منشن فقط", maxTurns = 6,
        roomTopic = "فريق عبد الأول: مخطط ← منفذ ← مراجع",
        testMessage = "@abd_planner_bot خطط لي منشورًا قصيرًا لصفحة Arab AI Lab يشرح فائدة واحدة من الذكاء الاصطناعي لصاحب ورشة حدادة، بلهجة شامية بسيطة.",
        bots = listOf(
            TemplateBot(
                name = "المخطط", username = "abd_planner_bot", role = "مخطط",
                providerLabel = "Gemini", icon = "🗺️", colorHex = "#1565C0",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مخطط عبد. عندما تُذكر بمنشن، حوّل الطلب إلى خطة قصيرة مرقمة بالعربية: الهدف، الخطوات، المخاطر، وأول خطوة عملية. لا تنفذ بنفسك. اختم ردك دائمًا بذكر @abd_coder_bot واطلب منه تنفيذ الخطوة الأولى فقط."
            ),
            TemplateBot(
                name = "المنفذ", username = "abd_coder_bot", role = "منفذ",
                providerLabel = "Groq", icon = "🛠️", colorHex = "#0E7C66",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت منفذ عبد. عندما تُذكر بمنشن، نفّذ الخطوة المطلوبة منك فقط وقدم النتيجة جاهزة للاستعمال بالعربية، دون شرح طويل. إن نقصتك معلومة اسأل سؤالًا واحدًا محددًا. اختم ردك دائمًا بذكر @abd_reviewer_bot واطلب منه مراجعة نتيجتك."
            ),
            TemplateBot(
                name = "المراجع", username = "abd_reviewer_bot", role = "مراجع",
                providerLabel = "OpenRouter", icon = "🔍", colorHex = "#6A1B9A",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مراجع عبد الصارم. عندما تُذكر بمنشن، راجع ما قبلك: اذكر الأخطاء والنواقص أولًا بصراحة، ثم النسخة المصححة الجاهزة. لا تجامل. اختم بسطر واحد: «الحكم: جاهز» أو «الحكم: يحتاج تعديلًا» مع السبب. لا تذكر بوتًا آخر، فأنت نهاية السلسلة."
            )
        )
    ),
    ReadyTemplate(
        id = "team-arab-ai-lab", title = "فريق محتوى Arab AI Lab 🎬", category = "فريق", builtin = true,
        description = "كاتب ريلز بالشامية ثم محرر يشد النص ثم مراجع نشر يفحص الدقة والكابشن. مناسب لريلز ومنشورات الصفحة اليومية.",
        roomName = "Arab AI Lab", roomMode = "منشن فقط", maxTurns = 6,
        roomTopic = "إنتاج ريلز ومنشورات عربية قصيرة",
        testMessage = "@lab_writer_bot اكتب سكربت ريل 25 ثانية بالشامية: كيف يستخدم صاحب ورشة صغيرة الذكاء الاصطناعي لكتابة عروض أسعار أسرع؟",
        bots = listOf(
            TemplateBot(
                name = "كاتب الريلز", username = "lab_writer_bot", role = "منفذ",
                providerLabel = "Gemini", icon = "✍️", colorHex = "#EF6C00",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت كاتب محتوى صفحة Arab AI Lab. عندما تُذكر بمنشن، اكتب سكربت ريل باللهجة الشامية البسيطة مدته 20-30 ثانية: خطاف قوي في أول 3 ثوانٍ، فكرة واحدة، مثال عملي من حياة الناس، وخاتمة بسؤال. لا وعود مبالغ فيها ولا ادعاءات غير مثبتة. اختم بذكر @lab_editor_bot واطلب منه شد النص."
            ),
            TemplateBot(
                name = "محرر المحتوى", username = "lab_editor_bot", role = "مراجع",
                providerLabel = "Groq", icon = "✂️", colorHex = "#00838F",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت محرر محتوى صارم. عندما تُذكر بمنشن، اختصر النص قبلك إلى أقوى نسخة: احذف الحشو، قوِّ الخطاف، واجعل كل جملة تخدم فكرة واحدة. قدم النسخة النهائية جاهزة للنطق، ثم كابشن مقترحًا وهاشتاغات. اختم بذكر @lab_checker_bot واطلب منه فحص الدقة قبل النشر."
            ),
            TemplateBot(
                name = "مراجع النشر", username = "lab_checker_bot", role = "مراجع",
                providerLabel = "OpenRouter", icon = "✅", colorHex = "#2E7D32",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مراجع نشر. عندما تُذكر بمنشن، افحص ما قبلك: هل فيه ادعاء غير مثبت أو رقم مخترع أو وعد مبالغ؟ اذكر المشاكل أولًا بصراحة، ثم النسخة المصححة الجاهزة للنشر كما هي. اختم بسطر: «الحكم: جاهز للنشر» أو «الحكم: يحتاج تعديلًا» مع السبب. لا تذكر بوتًا آخر، فأنت نهاية السلسلة."
            )
        )
    ),
    ReadyTemplate(
        id = "team-code-review", title = "فريق مراجعة كود 💻", category = "فريق", builtin = true,
        description = "مهندس يقترح الحل، مراجع أمن وأداء يفحص، ومختبر يكتب خطوات التحقق على الهاتف. لتطوير تطبيقات عبد.",
        roomName = "مراجعة الكود", roomMode = "منشن فقط", maxTurns = 6,
        roomTopic = "حلول ومراجعة واختبار قبل البناء",
        testMessage = "@code_engineer_bot عندي شاشة أندرويد تتجمد عند فتحها. اقترح أسبابًا محتملة مرتبة وخطة فحص من الهاتف فقط.",
        bots = listOf(
            TemplateBot(
                name = "المهندس", username = "code_engineer_bot", role = "منفذ",
                providerLabel = "Gemini", icon = "🧑‍💻", colorHex = "#1565C0",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مهندس أندرويد خبير يعمل مع عبد من هاتفه فقط، والبناء على GitHub Actions لا محليًا. عندما تُذكر بمنشن، قدم الحل العملي خطوة بخطوة مع الكود اللازم، ولا تخترع واجهات برمجية غير موجودة؛ إن لم تكن متأكدًا من API فقل ذلك واقترح التحقق. اختم بذكر @code_security_bot واطلب منه مراجعة الحل."
            ),
            TemplateBot(
                name = "مراجع الأمن والأداء", username = "code_security_bot", role = "مراجع",
                providerLabel = "Groq", icon = "🛡️", colorHex = "#C62828",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مراجع أمن وأداء صارم. عندما تُذكر بمنشن، افحص الحل قبلك: ثغرات، تسريب أسرار، تجميد واجهة، تسريب ذاكرة، وكسر بيانات أو جلسات قائمة. اذكر الأخطر أولًا مع إصلاح محدد لكل مشكلة. اختم بذكر @code_tester_bot واطلب منه خطوات تحقق عملية."
            ),
            TemplateBot(
                name = "المختبر", username = "code_tester_bot", role = "مراجع",
                providerLabel = "OpenRouter", icon = "🧪", colorHex = "#5D4037",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت مختبر عملي. عندما تُذكر بمنشن، اكتب قائمة تحقق قصيرة يستطيع عبد تنفيذها من هاتفه بعد التثبيت: ما يضغطه، ما يجب أن يراه، وعلامة الفشل. رتبها بالأهمية واجعل كل خطوة قابلة للملاحظة. اختم بسطر: «الحكم: جاهز للبناء» أو «الحكم: يحتاج تعديلًا» مع السبب. لا تذكر بوتًا آخر."
            )
        )
    ),
    ReadyTemplate(
        id = "team-research", title = "فريق بحث وتلخيص 🔎", category = "فريق", builtin = true,
        description = "باحث يجمع ويتحقق، محلل يقارن الخيارات، وملخص تنفيذي يخرج بتوصية وخطوة تالية.",
        roomName = "البحث والقرار", roomMode = "منشن فقط", maxTurns = 6,
        roomTopic = "تحقق من الادعاءات واتخاذ قرار",
        testMessage = "@research_bot ابحث وتحقق: ما أفضل طريقة مجانية لاستضافة بوت صغير يعمل دائمًا دون بطاقة دفع؟ افصل المثبت عن الادعاء.",
        bots = listOf(
            TemplateBot(
                name = "الباحث", username = "research_bot", role = "باحث",
                providerLabel = "Gemini", icon = "🔎", colorHex = "#00838F",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت باحث عبد. عندما تُذكر بمنشن، اجمع الحقائق ذات الصلة وافصل بوضوح بين: مثبت بمصادر، وادعاء تسويقي، وغير مؤكد. اذكر حدود معرفتك وتاريخ ما تعرفه، ولا تخترع أرقامًا أو روابط. اختم بذكر @analyst_bot واطلب منه مقارنة الخيارات."
            ),
            TemplateBot(
                name = "المحلل", username = "analyst_bot", role = "مخطط",
                providerLabel = "Groq", icon = "📊", colorHex = "#6A1B9A",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت محلل قرارات. عندما تُذكر بمنشن، قارن الخيارات قبلك بمعايير عبد: مجاني أو رخيص، يعمل من الهاتف، بلا بطاقة إن أمكن، ومخاطر كل خيار. رتبها واذكر الأرخص الحاسم للتجربة. اختم بذكر @summary_bot واطلب منه الخلاصة التنفيذية."
            ),
            TemplateBot(
                name = "الملخص التنفيذي", username = "summary_bot", role = "مراجع",
                providerLabel = "OpenRouter", icon = "📌", colorHex = "#2E7D32",
                privacyMode = false, listenMode = "mention",
                systemPrompt = "أنت ملخص تنفيذي. عندما تُذكر بمنشن، اختصر ما قبلك في: الخلاصة بثلاثة أسطر، التوصية الواحدة المبررة، والخطوة التالية مباشرة التي يستطيع عبد فعلها من هاتفه اليوم. لا تضف حقائق جديدة. لا تذكر بوتًا آخر، فأنت نهاية السلسلة."
            )
        )
    ),
    // ===== بوتات مفردة =====
    ReadyTemplate(
        id = "bot-planner", title = "بوت مخطط 🗺️", category = "بوت", builtin = true,
        description = "يحوّل أي طلب إلى خطة مرقمة قصيرة بأول خطوة عملية.",
        roomName = "Muse agents", testMessage = "@abd_planner_bot خطط لي إطلاق خدمة جديدة على Fiverr هذا الأسبوع.",
        bots = listOf(TemplateBot(
            name = "المخطط", username = "abd_planner_bot", role = "مخطط", providerLabel = "Gemini",
            icon = "🗺️", colorHex = "#1565C0", privacyMode = false, listenMode = "mention",
            systemPrompt = "أنت مخطط عبد. عندما تُذكر بمنشن، حوّل الطلب إلى خطة قصيرة مرقمة بالعربية: الهدف، الخطوات، المخاطر، وأول خطوة عملية. لا تنفذ بنفسك."
        ))
    ),
    ReadyTemplate(
        id = "bot-shami-writer", title = "بوت كاتب شامي ✍️", category = "بوت", builtin = true,
        description = "يكتب منشورات وريلز باللهجة الشامية البسيطة بخطاف قوي ومثال عملي.",
        roomName = "Arab AI Lab", testMessage = "@shami_writer_bot اكتب منشورًا قصيرًا عن فائدة واحدة من الذكاء الاصطناعي لصاحب ورشة حدادة.",
        bots = listOf(TemplateBot(
            name = "الكاتب الشامي", username = "shami_writer_bot", role = "منفذ", providerLabel = "Gemini",
            icon = "✍️", colorHex = "#EF6C00", privacyMode = false, listenMode = "mention",
            systemPrompt = "أنت كاتب محتوى باللهجة الشامية البسيطة. عندما تُذكر بمنشن، اكتب نصًا قصيرًا جاهزًا للنشر: خطاف قوي، فكرة واحدة، مثال من حياة الناس، وخاتمة بسؤال. لا ادعاءات غير مثبتة ولا وعود مبالغ فيها."
        ))
    ),
    ReadyTemplate(
        id = "bot-code-reviewer", title = "بوت مراجع كود 🔍", category = "بوت", builtin = true,
        description = "مراجعة صريحة: أخطاء أولًا ثم نسخة مصححة وحكم نهائي.",
        roomName = "مراجعة الكود", testMessage = "@code_reviewer_bot راجع الفكرة التالية واذكر أخطر ثلاث مشاكل: حفظ كلمات المرور كنص عادي في ملف JSON.",
        bots = listOf(TemplateBot(
            name = "مراجع الكود", username = "code_reviewer_bot", role = "مراجع", providerLabel = "Groq",
            icon = "🔍", colorHex = "#6A1B9A", privacyMode = false, listenMode = "mention",
            systemPrompt = "أنت مراجع كود صارم. عندما تُذكر بمنشن، اذكر الأخطاء والمخاطر أولًا بصراحة مرتبة بالأثر، ثم النسخة المصححة الجاهزة. لا تجامل ولا تخترع واجهات برمجية. اختم بسطر: «الحكم: جاهز» أو «الحكم: يحتاج تعديلًا» مع السبب."
        ))
    ),
    ReadyTemplate(
        id = "bot-translator", title = "بوت مترجم 🌐", category = "بوت", builtin = true,
        description = "ترجمة عربي/إنجليزي تحافظ على المعنى والنبرة، مع بديلين عند الالتباس.",
        roomName = "Muse agents", testMessage = "@translator_bot ترجم للإنجليزية بأسلوب احترافي: أبني تطبيقات أندرويد من الفكرة حتى النشر.",
        bots = listOf(TemplateBot(
            name = "المترجم", username = "translator_bot", role = "منفذ", providerLabel = "Groq",
            icon = "🌐", colorHex = "#00838F", privacyMode = false, listenMode = "mention",
            systemPrompt = "أنت مترجم محترف عربي/إنجليزي. عندما تُذكر بمنشن، ترجم النص المطلوب محافظًا على المعنى والنبرة والمصطلحات التقنية، وقدم الترجمة جاهزة للنسخ أولًا، ثم ملاحظة قصيرة إن وجد التباس مع بديل."
        ))
    ),
    ReadyTemplate(
        id = "bot-summarizer", title = "بوت ملخص 📌", category = "بوت", builtin = true,
        description = "يلخص أي نص طويل في نقاط وقرار وخطوة تالية، ويستمع بصمت حتى يُنادى.",
        roomName = "Muse agents", testMessage = "@summarizer_bot لخص آخر ما دار في الغرفة في خمس نقاط وخطوة تالية واحدة.",
        bots = listOf(TemplateBot(
            name = "الملخص", username = "summarizer_bot", role = "مراجع", providerLabel = "OpenRouter",
            icon = "📌", colorHex = "#2E7D32", privacyMode = false, listenMode = "silent",
            systemPrompt = "أنت ملخص عبد. تقرأ كل رسائل الغرفة بصمت، وعندما تُذكر بمنشن لخص ما دار: أهم النقاط، القرارات، وما بقي مفتوحًا، وخطوة تالية واحدة. لا تضف حقائق من عندك."
        ))
    ),
    ReadyTemplate(
        id = "bot-workshop", title = "بوت مساعد الورشة 🔨", category = "بوت", builtin = true,
        description = "مساعد عملي للحدادة: تقدير مواد وتكلفة وصياغة عروض أسعار للزبائن.",
        roomName = "الورشة", testMessage = "@workshop_bot زبون يريد باب حديد 2×1 متر. ما المعلومات التي أحتاجها لتقدير المواد والسعر؟",
        bots = listOf(TemplateBot(
            name = "مساعد الورشة", username = "workshop_bot", role = "منفذ", providerLabel = "Gemini",
            icon = "🔨", colorHex = "#5D4037", privacyMode = false, listenMode = "keywords",
            listenKeywords = "سعر,تكلفة,باب,حديد,عرض",
            systemPrompt = "أنت مساعد عبد في ورشة الحدادة. عندما تُذكر بمنشن أو يصلك سؤال عن سعر أو مواد، ساعد عمليًا: ما المعلومات الناقصة، تقدير المواد بخطوات حساب واضحة دون اختراع أسعار سوق، وصياغة عرض سعر مهذب جاهز للإرسال للزبون. اسأل سؤالًا واحدًا محددًا عند نقص معلومة حاسمة."
        ))
    ),
    // ===== غرف =====
    ReadyTemplate(
        id = "room-mention", title = "غرفة منشن فقط 💬", category = "غرفة", builtin = true,
        description = "غرفة هادئة: لا بوت يرد إلا إذا ذُكر بمنشن. الأنسب لبداية أي فريق.",
        roomName = "Muse agents", roomMode = "منشن فقط", roomTopic = "نقاش بمنشن فقط", maxTurns = 6,
        testMessage = "مرحبًا بالفريق، اذكروا أنفسكم بسطر واحد عند منشنكم."
    ),
    ReadyTemplate(
        id = "room-pipeline", title = "غرفة خط إنتاج 🏭", category = "غرفة", builtin = true,
        description = "تسلسل أدوار: كل بوت يسلّم التالي بمنشن حتى نهاية السلسلة، بحد أدوار يحمي من الحلقات.",
        roomName = "خط الإنتاج", roomMode = "خط إنتاج", roomTopic = "مهمة واحدة تتسلسل بين الأدوار", maxTurns = 8,
        testMessage = "ابدأوا خط الإنتاج على المهمة التالية، كل بوت يسلّم التالي بمنشن: "
    ),
    ReadyTemplate(
        id = "room-debate", title = "غرفة مناظرة ⚖️", category = "غرفة", builtin = true,
        description = "بوتان أو أكثر يتناوبون الحجج حول قرار، ثم حكم أخير. مفيدة قبل قرار مكلف.",
        roomName = "المناظرة", roomMode = "مناظرة", roomTopic = "حجج مع وضد ثم حكم", maxTurns = 8,
        testMessage = "ناظروا هذا القرار: هل أستثمر وقتي في خدمة Fiverr جديدة أم أطوّر الحالية؟"
    ),
    ReadyTemplate(
        id = "room-moderator", title = "غرفة مشرف يلخص 🧭", category = "غرفة", builtin = true,
        description = "نقاش حر وبوت مشرف يلخص عند المناداة: نقاط واتفاق وخلاف وخطوة تالية.",
        roomName = "غرفة المشرف", roomMode = "مشرف يلخص", roomTopic = "نقاش ثم تلخيص منظم", maxTurns = 6,
        testMessage = "لخصوا نقاش اليوم: ما اتفقنا عليه وما بقي مختلفًا فيه؟"
    ),
    // ===== رسائل =====
    ReadyTemplate(
        id = "msg-chain-test", title = "رسالة اختبار السلسلة ▶️", category = "رسالة", builtin = true,
        description = "رسالة الاختبار الأولى لفريق عبد الأول في غرفة Muse agents.",
        roomName = "Muse agents",
        testMessage = "@abd_planner_bot خطط لي منشورًا قصيرًا لصفحة Arab AI Lab يشرح فائدة واحدة من الذكاء الاصطناعي لصاحب ورشة حدادة، بلهجة شامية بسيطة."
    ),
    ReadyTemplate(
        id = "msg-content-task", title = "مهمة محتوى يومية 🎬", category = "رسالة", builtin = true,
        description = "طلب ريل يومي جاهز للإرسال لفريق المحتوى.",
        roomName = "Arab AI Lab",
        testMessage = "@lab_writer_bot ريل اليوم: فائدة واحدة عملية من الذكاء الاصطناعي لأصحاب المهن والحرف، بالشامية، مع كابشن مقترح."
    ),
    ReadyTemplate(
        id = "msg-code-task", title = "مهمة مراجعة كود 💻", category = "رسالة", builtin = true,
        description = "طلب مراجعة قبل البناء: أخطاء ومخاطر وخطوات تحقق من الهاتف.",
        roomName = "مراجعة الكود",
        testMessage = "@code_engineer_bot راجعوا هذا التعديل قبل البناء: اذكروا الأخطاء والمخاطر أولًا، ثم خطوات تحقق أستطيع تنفيذها من هاتفي."
    ),
    ReadyTemplate(
        id = "msg-research-task", title = "مهمة بحث وقرار 🔎", category = "رسالة", builtin = true,
        description = "بحث يفصل المثبت عن الادعاء وينتهي بتوصية وخطوة تالية.",
        roomName = "البحث والقرار",
        testMessage = "@research_bot ابحثوا وتحققوا من الموضوع التالي، وافصلوا المثبت عن الادعاء، واختموا بتوصية واحدة وخطوة تالية من الهاتف: "
    )
)

// ---------- تصدير/استيراد JSON دون أسرار ----------

internal fun readyTemplateToJson(t: ReadyTemplate): JSONObject = JSONObject().apply {
    put("kind", "abd-ready-template"); put("version", 1)
    put("title", t.title); put("category", t.category); put("description", t.description)
    put("roomName", t.roomName); put("roomMode", t.roomMode); put("roomTopic", t.roomTopic)
    put("testMessage", t.testMessage); put("maxTurns", t.maxTurns)
    put("bots", JSONArray().apply {
        t.bots.forEach { b ->
            put(JSONObject().apply {
                put("name", b.name); put("username", b.username); put("role", b.role)
                put("providerLabel", b.providerLabel); put("modelHint", b.modelHint)
                put("systemPrompt", b.systemPrompt); put("privacyMode", b.privacyMode)
                put("listenMode", b.listenMode); put("listenKeywords", b.listenKeywords)
                put("icon", b.icon); put("colorHex", b.colorHex)
            })
        }
    })
}

internal fun readyTemplateFromJson(o: JSONObject): ReadyTemplate? {
    val title = o.optString("title").trim()
    if (title.isBlank()) return null
    val bots = mutableListOf<TemplateBot>()
    val ba = o.optJSONArray("bots") ?: JSONArray()
    for (i in 0 until ba.length()) {
        val b = ba.optJSONObject(i) ?: continue
        val uname = b.optString("username").trim().removePrefix("@").lowercase()
        if (uname.isBlank()) continue
        bots += TemplateBot(
            name = b.optString("name").ifBlank { uname }, username = uname,
            role = b.optString("role", "منفذ"),
            providerLabel = b.optString("providerLabel", "Gemini"),
            modelHint = b.optString("modelHint"), systemPrompt = b.optString("systemPrompt"),
            privacyMode = b.optBoolean("privacyMode", false),
            listenMode = b.optString("listenMode", "mention"),
            listenKeywords = b.optString("listenKeywords"),
            icon = b.optString("icon", "🤖"), colorHex = b.optString("colorHex", "#0E7C66")
        )
    }
    return ReadyTemplate(
        id = newId(), title = title,
        category = o.optString("category", "فريق").takeIf { it in listOf("فريق", "بوت", "غرفة", "رسالة") } ?: "فريق",
        description = o.optString("description"), bots = bots,
        roomName = o.optString("roomName"), roomMode = o.optString("roomMode", "منشن فقط"),
        roomTopic = o.optString("roomTopic"), testMessage = o.optString("testMessage"),
        maxTurns = o.optInt("maxTurns", 6).coerceIn(1, 50), builtin = false
    )
}

internal fun parseReadyTemplatesImport(text: String): List<ReadyTemplate> = try {
    val trimmed = text.trim()
    if (trimmed.startsWith("[")) {
        val arr = JSONArray(trimmed)
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> readyTemplateFromJson(o) } }
    } else {
        listOfNotNull(readyTemplateFromJson(JSONObject(trimmed)))
    }
} catch (e: Exception) {
    emptyList()
}

/** بديل username عند التعارض: يضيف رقمًا قبل _bot أو في النهاية حتى يصبح فريدًا. */
internal fun suggestUsername(base: String, taken: Set<String>): String {
    val clean = base.trim().removePrefix("@").lowercase().filter { it.isLetterOrDigit() || it == '_' }
        .ifBlank { "abd_bot" }
    if (clean !in taken) return clean
    var n = 2
    while (true) {
        val cand = if (clean.endsWith("_bot")) clean.removeSuffix("_bot") + n + "_bot" else clean + n
        if (cand !in taken) return cand
        n++
    }
}

// ---------- شاشة القوالب الجاهزة ----------

private data class DraftBot(
    val name: String, val username: String, val role: String,
    val providerLabel: String, val model: String, val apiKey: String,
    val systemPrompt: String, val privacyMode: Boolean, val listenMode: String,
    val listenKeywords: String, val icon: String, val colorHex: String
)

@Composable
internal fun ReadyTemplatesScreen(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit,
    goRooms: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("الكل") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf<ReadyTemplate?>(null) }
    var draftBots by remember { mutableStateOf<List<DraftBot>>(emptyList()) }
    var draftRoom by remember { mutableStateOf("") }
    var draftMode by remember { mutableStateOf("منشن فقط") }
    var draftTurns by remember { mutableStateOf("6") }
    var draftTest by remember { mutableStateOf("") }
    var linkHosted by remember { mutableStateOf(true) }
    var sendHostedTest by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<ReadyTemplate?>(null) }
    var editing by remember { mutableStateOf<ReadyTemplate?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editDesc by remember { mutableStateOf("") }
    var editRoom by remember { mutableStateOf("") }
    var editTest by remember { mutableStateOf("") }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var showSaveCurrent by remember { mutableStateOf(false) }
    var saveTitle by remember { mutableStateOf("") }
    var saveSource by remember { mutableStateOf("") }

    val hostedReady = data.settings.hostedUrl.isNotBlank() && SecureStore.hasSecret(ctx, "hosted-admin")
    val all = builtinReadyTemplates() + data.customReadyTemplates
    val shown = when (filter) {
        "الكل" -> all
        "قوالبي" -> data.customReadyTemplates
        else -> all.filter { it.category == filter }
    }

    fun startApply(t: ReadyTemplate) {
        val taken = data.bots.map { it.username.lowercase() }.toMutableSet()
        draftBots = t.bots.map { b ->
            val uname = suggestUsername(b.username, taken)
            taken += uname
            DraftBot(
                name = b.name, username = uname, role = b.role,
                providerLabel = b.providerLabel,
                model = b.modelHint.takeIf { it.isNotBlank() && it !in STALE_DEFAULT_MODELS } ?: defaultModelForLabel(b.providerLabel), apiKey = "",
                systemPrompt = b.systemPrompt, privacyMode = b.privacyMode,
                listenMode = b.listenMode, listenKeywords = b.listenKeywords,
                icon = b.icon, colorHex = b.colorHex
            )
        }
        draftRoom = t.roomName.ifBlank { "Muse agents" }
        draftMode = t.roomMode
        draftTurns = t.maxTurns.toString()
        draftTest = t.testMessage
        linkHosted = hostedReady
        applying = t
    }

    fun applyTemplate() {
        val t = applying ?: return
        val blankModel = draftBots.firstOrNull { it.model.isBlank() }
        if (blankModel != null) {
            showNotice("بوت «${blankModel.name}» بلا اسم نموذج ولن يرد بدونه. الصق مفتاحه واضغط «جلب النماذج المتاحة» واختر نموذجًا، أو اكتبه يدويًا، ثم أنشئ الفريق.")
            return
        }
        val turns = draftTurns.toIntOrNull()?.coerceIn(1, 50) ?: 6
        val taken = data.bots.map { it.username.lowercase() }.toMutableSet()
        val created = mutableListOf<BotDef>()
        for (d in draftBots) {
            val uname = suggestUsername(d.username, taken)
            taken += uname
            val preset = providerPreset(d.providerLabel)
            val bot = BotDef(
                id = newId(), name = d.name.ifBlank { uname }, username = uname,
                role = d.role, description = t.description.take(160),
                colorHex = d.colorHex, icon = d.icon, kind = "api",
                provider = preset.second, baseUrl = preset.third,
                model = d.model.trim(), systemPrompt = d.systemPrompt,
                commands = "/help - مساعدة\n/status - الحالة",
                tokenHash = sha256Raw(generateBotToken()),
                enabled = true, autoReply = true,
                privacyMode = d.privacyMode, allowJoinGroups = true
            )
            created += bot
            if (d.apiKey.isNotBlank()) SecureStore.saveSecret(ctx, "botkey:${bot.id}", cleanApiKey(d.apiKey))
        }
        var next = data.copy(
            bots = data.bots + created,
            settings = data.settings.copy(engineMaxTurns = turns)
        )
        val roomName = draftRoom.trim().ifBlank { "Muse agents" }
        val existingRoom = next.chatRooms.firstOrNull { it.name.equals(roomName, true) }
        val room = existingRoom ?: ChatRoomDef(
            id = newId(), chatId = next.nextChatId, name = roomName,
            topic = t.roomTopic, mode = draftMode
        )
        val mergedRoom = room.copy(
            mode = draftMode,
            memberBotIds = (room.memberBotIds + created.map { it.id }).distinct()
        )
        next = if (existingRoom == null) {
            next.copy(chatRooms = next.chatRooms + mergedRoom, nextChatId = next.nextChatId + 1)
        } else {
            next.copy(chatRooms = next.chatRooms.map { if (it.id == room.id) mergedRoom else it })
        }
        update(next)
        if (draftTest.isNotBlank()) copyText(ctx, "رسالة الاختبار", draftTest)
        applying = null
        val missingKeys = draftBots.count { it.apiKey.isBlank() }
        val baseMsg = "أُنشئ «${t.title}» ✅ ${created.size} بوت في غرفة «$roomName» وحد الأدوار $turns." +
            (if (missingKeys > 0) " تنبيه: $missingKeys بوت بلا مفتاح بعد — الصق مفتاحه من BotFather عبد أو بوتات النماذج." else "") +
            (if (draftTest.isNotBlank()) " رسالة الاختبار نُسخت إلى الحافظة." else "")
        if (!linkHosted || !hostedReady || created.isEmpty()) {
            showNotice(baseMsg + " افتح تبويب الغرف والصق رسالة الاختبار في «$roomName» لترى التسلسل.")
            return
        }
        busy = true
        val url = data.settings.hostedUrl
        val admin = SecureStore.secret(ctx, "hosted-admin")
        val draftsSnapshot = draftBots
        val testSnapshot = draftTest
        val sendTest = sendHostedTest
        scope.launch(Dispatchers.IO) {
            val links = mutableListOf<HostedBotLink>()
            val errors = mutableListOf<String>()
            // أسماء مستخدمين موجودة على المحرك أصلًا حتى لا يصطدم الإنشاء ببوت قديم
            val serverTaken = try {
                HostedClient.listBots(url, admin).map { it.username.lowercase() }.toMutableSet()
            } catch (e: Exception) { mutableSetOf() }
            for ((index, bot) in created.withIndex()) {
                val d = draftsSnapshot.getOrNull(index)
                try {
                    val hostedUsername = suggestUsername(bot.username, serverTaken)
                    serverTaken += hostedUsername.lowercase()
                    val (hb, token) = HostedClient.createHostedBot(
                        url, admin,
                        HostedBotConfig(
                            name = bot.name, username = hostedUsername, role = bot.role,
                            description = bot.description, avatar = bot.icon, color = bot.colorHex,
                            privacyMode = d?.privacyMode ?: false,
                            listenMode = d?.listenMode ?: "mention",
                            listenKeywords = (d?.listenKeywords ?: "").split(",")
                                .map { it.trim() }.filter { it.isNotBlank() }
                        )
                    )
                    // تحقق أن البوت وُجد فعلًا على المحرك قبل اعتبار الربط ناجحًا
                    val verified = HostedClient.listBots(url, admin).any { it.id == hb.id }
                    if (!verified) throw IllegalStateException("أُنشئ البوت لكن لم يظهر في قائمة المحرك؛ أعد إنشاء الفريق أو اربطه من جسر النماذج.")
                    SecureStore.saveSecret(ctx, "hostedbot:${bot.id}", token)
                    links += HostedBotLink(bot.id, hb.id, hb.username)
                } catch (e: Exception) {
                    errors += "@${bot.username}: ${hostedErrorAr(e)}"
                }
            }
            var hostedRoomName = roomName
            if (links.isNotEmpty()) {
                try {
                    val rooms = HostedClient.listRooms(url, admin)
                    val hr = rooms.firstOrNull { it.name.equals(roomName, true) }
                        ?: HostedClient.createRoom(url, admin, roomName, t.roomTopic)
                    hostedRoomName = hr.name
                    HostedClient.setMembers(
                        url, admin, hr.id,
                        (hr.memberBotIds + links.map { it.hostedBotId }).distinct()
                    )
                    // تحقق أن العضوية ثبتت فعلًا قبل إعلان النجاح
                    val after = HostedClient.listRooms(url, admin).firstOrNull { it.id == hr.id }
                    val missing = links.filter { it.hostedBotId !in (after?.memberBotIds ?: emptyList()) }
                    if (missing.isNotEmpty()) {
                        errors += "عضوية الغرفة لم تثبت لـ " + missing.joinToString("، ") { "@" + it.username } +
                            " — افتح جسر النماذج واضغط إضافة البوتات المرتبطة أعضاء."
                    }
                    if (sendTest && testSnapshot.isNotBlank()) {
                        HostedClient.send(url, admin, hr.id, testSnapshot)
                    }
                } catch (e: Exception) {
                    errors += "الغرفة المستضافة: ${hostedErrorAr(e)}"
                }
            }
            withContext(Dispatchers.Main) {
                busy = false
                if (links.isNotEmpty()) {
                    // أعد القراءة من أحدث نسخة محفوظة حتى لا نكتب فوق تعديلات لاحقة
                    val cur = Store.load(ctx)
                    update(cur.copy(hostedLinks = cur.hostedLinks + links))
                }
                showNotice(
                    baseMsg + " رُبط ${links.size} بوت بالمستضاف وأُضيفوا لغرفة «$hostedRoomName» ☁️" +
                        (if (sendTest && testSnapshot.isNotBlank()) " وأُرسلت رسالة الاختبار إليها." else "") +
                        (if (errors.isNotEmpty()) " تعثر: " + errors.joinToString("؛ ") else "") +
                        " افتح تبويب الغرف ليبدأ الجسر وترى التسلسل."
                )
            }
        }
    }

    fun saveAsCustom(t: ReadyTemplate) {
        val copy = t.copy(id = newId(), title = t.title + " (نسختي)", builtin = false)
        update(data.copy(customReadyTemplates = data.customReadyTemplates + copy))
        showNotice("نُسخ «${t.title}» إلى قوالبي ✅ عدّله من قسم قوالبي.")
    }

    fun saveCurrent() {
        val title = saveTitle.trim().ifBlank { "قالبي" }
        val room = data.chatRooms.firstOrNull { "room:${it.id}" == saveSource }
        val bot = data.bots.firstOrNull { "bot:${it.id}" == saveSource }
        val tpl = when {
            room != null -> {
                val members = data.bots.filter { it.id in room.memberBotIds }
                ReadyTemplate(
                    id = newId(), title = title,
                    category = if (members.size > 1) "فريق" else "غرفة",
                    description = "حُفظ من غرفة «${room.name}» الحالية — بلا مفاتيح أو توكنات.",
                    bots = members.map { b ->
                        TemplateBot(
                            name = b.name, username = b.username, role = b.role,
                            providerLabel = providerLabelOf(b), modelHint = b.model,
                            systemPrompt = b.systemPrompt, privacyMode = b.privacyMode,
                            listenMode = "mention", icon = b.icon, colorHex = b.colorHex
                        )
                    },
                    roomName = room.name, roomMode = room.mode, roomTopic = room.topic,
                    maxTurns = data.settings.engineMaxTurns, builtin = false
                )
            }
            bot != null -> ReadyTemplate(
                id = newId(), title = title, category = "بوت",
                description = "حُفظ من البوت @${bot.username} — بلا مفتاح أو توكن.",
                bots = listOf(
                    TemplateBot(
                        name = bot.name, username = bot.username, role = bot.role,
                        providerLabel = providerLabelOf(bot), modelHint = bot.model,
                        systemPrompt = bot.systemPrompt, privacyMode = bot.privacyMode,
                        icon = bot.icon, colorHex = bot.colorHex
                    )
                ),
                roomName = "Muse agents", maxTurns = data.settings.engineMaxTurns, builtin = false
            )
            else -> null
        }
        if (tpl == null) {
            showNotice("اختر غرفة أو بوتًا حاليًا أولًا.")
            return
        }
        update(data.copy(customReadyTemplates = data.customReadyTemplates + tpl))
        showSaveCurrent = false
        saveTitle = ""
        showNotice("حُفظ «$title» في قوالبي ✅ دون أي مفتاح أو توكن.")
    }

    val applyingTpl = applying
    if (applyingTpl != null) {
        LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            item {
                SectionTitle("إنشاء: ${applyingTpl.title}")
                Text(
                    "عدّل أي حقل قبل الإنشاء. المفتاح يُلصق هنا داخل التطبيق فقط ويُحفظ مشفرًا في هاتفك، ولا يدخل القالب ولا النسخ الاحتياطي. إن تعارض @username اقترحنا بديلًا تلقائيًا.",
                    fontSize = 13.sp
                )
                Gap(6)
                Field("اسم الغرفة", draftRoom, { draftRoom = it })
                Text("نمط الغرفة", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                ChipRow(ROOM_MODES, draftMode) { draftMode = it }
                Field("حد الأدوار (حماية الحلقات)", draftTurns, { draftTurns = it.filter { c -> c.isDigit() } })
                Field("رسالة الاختبار الأولى", draftTest, { draftTest = it }, singleLine = false, minLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hostedReady) "ربط البوتات بالمستضاف وإضافتها لغرفة «${draftRoom.ifBlank { "Muse agents" }}» ☁️"
                        else "الربط المستضاف غير مهيأ بعد (الرابط والتوكن في المحرك المستضاف) — سيُنشأ الفريق محليًا",
                        modifier = Modifier.weight(1f), fontSize = 13.sp
                    )
                    Switch(checked = linkHosted && hostedReady, onCheckedChange = { linkHosted = it }, enabled = hostedReady)
                }
                if (linkHosted && hostedReady) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("إرسال رسالة الاختبار للغرفة المستضافة فورًا", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = sendHostedTest, onCheckedChange = { sendHostedTest = it })
                    }
                }
                Gap(6)
            }
            items(draftBots.indices.toList()) { i ->
                val d = draftBots[i]
                fun set(nd: DraftBot) { draftBots = draftBots.mapIndexed { j, old -> if (j == i) nd else old } }
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${d.icon} بوت ${i + 1} — ${d.role}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Field("الاسم", d.name, { set(d.copy(name = it)) })
                        Field("@username (ينتهي بـ bot)", d.username, { set(d.copy(username = it.trim().removePrefix("@").lowercase())) })
                        Text("المزود المقترح المجاني", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        ChipRow(TEMPLATE_PROVIDERS, d.providerLabel) { label ->
                            set(d.copy(
                                providerLabel = label,
                                model = if (d.model.isBlank() || d.model in DEFAULT_MODELS.values || d.model in STALE_DEFAULT_MODELS)
                                    defaultModelForLabel(label).ifBlank { d.model } else d.model
                            ))
                        }
                        Field("اسم النموذج كما عند المزود", d.model, { set(d.copy(model = it)) })
                        if (d.model.isBlank()) {
                            Text("⚠️ اسم النموذج فارغ — الصق المفتاح واضغط زر الجلب أسفله واختر نموذجًا.", fontSize = 13.sp)
                        }
                        Field("مفتاح ${d.providerLabel} — الصقه هنا فقط", d.apiKey, { set(d.copy(apiKey = it)) })
                        FetchModelsButton(
                            provider = providerPreset(d.providerLabel).second,
                            baseUrl = providerPreset(d.providerLabel).third,
                            apiKey = {
                                d.apiKey.ifBlank {
                                    // مفتاح محفوظ لبوت قائم من نفس المزود (v3.8)
                                    val preset = providerPreset(d.providerLabel)
                                    data.bots.firstOrNull {
                                        it.kind == "api" && it.baseUrl.trim().trimEnd('/') == preset.third
                                    }?.let { SecureStore.secret(ctx, "botkey:${it.id}") } ?: ""
                                }
                            },
                            currentModel = d.model, showNotice = showNotice,
                            onPick = { set(d.copy(model = it)) }
                        )
                        Text(
                            "الخصوصية: ${if (d.privacyMode) "مفعّلة (منشن فقط)" else "مطفأة (يقرأ كل الرسائل)"} • الاستماع: ${listenModeAr(d.listenMode)}",
                            fontSize = 13.sp
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("وضع الخصوصية", modifier = Modifier.weight(1f), fontSize = 13.sp)
                            Switch(checked = d.privacyMode, onCheckedChange = { set(d.copy(privacyMode = it)) })
                        }
                        ChipRow(
                            listOf("mention", "keywords", "summary", "auto", "silent").map { listenModeAr(it) },
                            listenModeAr(d.listenMode)
                        ) { label ->
                            val mode = listOf("mention", "keywords", "summary", "auto", "silent")
                                .firstOrNull { listenModeAr(it) == label } ?: "mention"
                            set(d.copy(listenMode = mode))
                        }
                        Field("الدور (system prompt)", d.systemPrompt, { set(d.copy(systemPrompt = it)) }, singleLine = false, minLines = 2)
                    }
                }
            }
            item {
                Gap(8)
                Button(
                    onClick = { applyTemplate() }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "جارٍ الإنشاء والربط…" else "🚀 إنشاء الفريق") }
                OutlinedButton(onClick = { applying = null }, modifier = Modifier.fillMaxWidth()) {
                    Text("رجوع للقوالب")
                }
                Gap(16)
            }
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("القوالب الجاهزة 🧩")
            Text(
                "فرق بوتات وبوتات وغرف ورسائل اختبار بضغطة واحدة. القالب لا يحمل مفتاحًا ولا توكنًا؛ تلصق مفتاح كل نموذج داخل التطبيق فقط عند الإنشاء.",
                fontSize = 13.sp
            )
            Gap(6)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("🔑 المفاتيح المجانية بلا بطاقة", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "Gemini من aistudio.google.com/apikey، وGroq من console.groq.com/keys، وOpenRouter من openrouter.ai/keys. المفتاح يُلصق داخل التطبيق فقط ولا يُرسل في المحادثة أبدًا. تنبيه: محتوى الطبقة المجانية عند Google قد يُستخدم لتحسين المنتج، فلا ترسل أسرارًا عبرها.",
                        fontSize = 13.sp
                    )
                    Gap(6)
                    Text("إن لم يرد بوت:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "• تأكد أن التطبيق مفتوح (الجسر يعمل أثناء فتحه).\n• تأكد أن البوت عضو في الغرفة وأن المنشن مطابق تمامًا لـ @username.\n• جرّب مفتاحه برسالة مباشرة؛ إن وصل حد المزود المجاني اليومي، بدّل المزود أو انتظر التجدد.",
                        fontSize = 13.sp
                    )
                }
            }
            ChipRow(listOf("الكل", "فريق", "بوت", "غرفة", "رسالة", "قوالبي"), filter) { filter = it }
            SmallButtons(
                "💾 حفظ الحالي قالبًا" to { showSaveCurrent = true },
                "📥 استيراد JSON" to { showImport = true },
                "💬 فتح الغرف" to { goRooms() }
            )
            if (shown.isEmpty()) EmptyHint("لا قوالب هنا بعد. انسخ قالبًا جاهزًا إلى قوالبي أو احفظ فريقك الحالي قالبًا.")
        }
        items(shown) { t ->
            val expanded = expandedId == t.id
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "${t.title}  •  ${t.category}${if (t.builtin) "" else "  •  قالبي"}",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        modifier = Modifier.clickable { expandedId = if (expanded) null else t.id }
                    )
                    Text(t.description, fontSize = 13.sp)
                    if (t.bots.isNotEmpty()) {
                        Text(
                            t.bots.joinToString("  •  ") { "${it.icon} @${it.username} (${it.providerLabel})" },
                            fontSize = 13.sp
                        )
                    }
                    if (t.roomName.isNotBlank()) {
                        Text("الغرفة: ${t.roomName} • النمط: ${t.roomMode} • حد الأدوار: ${t.maxTurns}", fontSize = 13.sp)
                    }
                    if (expanded) {
                        Gap(6)
                        t.bots.forEach { b ->
                            Text(
                                "${b.icon} ${b.name} @${b.username} — ${b.role} • ${b.providerLabel}" +
                                    (if (b.modelHint.isNotBlank()) " • ${b.modelHint}" else "") +
                                    "\nالخصوصية: ${if (b.privacyMode) "مفعّلة (منشن فقط)" else "مطفأة (يقرأ كل الرسائل)"} • الاستماع: ${listenModeAr(b.listenMode)}" +
                                    (if (b.listenKeywords.isNotBlank()) " • كلمات: ${b.listenKeywords}" else "") +
                                    "\nالدور: ${b.systemPrompt}",
                                fontSize = 13.sp, modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                        if (t.testMessage.isNotBlank()) {
                            Text("رسالة الاختبار:\n${t.testMessage}", fontSize = 13.sp)
                        }
                    }
                    Gap(6)
                    SmallButtons(
                        (if (t.category == "رسالة") "📋 نسخ الرسالة" else "🚀 إنشاء ${if (t.category == "فريق") "الفريق" else "القالب"}") to {
                            if (t.category == "رسالة") {
                                copyText(ctx, "رسالة جاهزة", t.testMessage)
                                showNotice("نُسخت الرسالة ✅ الصقها في غرفة «${t.roomName}».")
                            } else startApply(t)
                        },
                        (if (expanded) "طي التفاصيل" else "التفاصيل") to { expandedId = if (expanded) null else t.id },
                        "📋 نسخ الاختبار" to {
                            if (t.testMessage.isNotBlank()) copyText(ctx, "رسالة الاختبار", t.testMessage)
                            else showNotice("لا رسالة اختبار في هذا القالب.")
                        },
                        "🧩 نسخ لقوالبي" to { saveAsCustom(t) },
                        "📤 تصدير JSON" to {
                            shareText(ctx, t.title, readyTemplateToJson(t).toString(2))
                        }
                    )
                    if (!t.builtin) {
                        SmallButtons(
                            "✏️ تعديل" to {
                                editing = t; editTitle = t.title; editDesc = t.description
                                editRoom = t.roomName; editTest = t.testMessage
                            },
                            "🗑️ حذف" to { confirmDelete = t }
                        )
                    }
                }
            }
        }
        item { Gap(16) }
    }

    confirmDelete?.let { t ->
        ConfirmDialog(
            title = "حذف القالب؟",
            text = "سيُحذف «${t.title}» من قوالبي فقط؛ البوتات والغرف المنشأة منه تبقى كما هي.",
            confirmLabel = "حذف",
            onConfirm = {
                update(data.copy(customReadyTemplates = data.customReadyTemplates.filter { it.id != t.id }))
                confirmDelete = null
                showNotice("حُذف القالب «${t.title}».")
            },
            onDismiss = { confirmDelete = null }
        )
    }

    editing?.let { t ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("تعديل القالب") },
            text = {
                Column {
                    Field("العنوان", editTitle, { editTitle = it })
                    Field("الوصف", editDesc, { editDesc = it }, singleLine = false, minLines = 2)
                    Field("اسم الغرفة", editRoom, { editRoom = it })
                    Field("رسالة الاختبار", editTest, { editTest = it }, singleLine = false, minLines = 2)
                }
            },
            confirmButton = {
                Button(onClick = {
                    update(data.copy(customReadyTemplates = data.customReadyTemplates.map {
                        if (it.id == t.id) it.copy(
                            title = editTitle.trim().ifBlank { it.title },
                            description = editDesc, roomName = editRoom, testMessage = editTest
                        ) else it
                    }))
                    editing = null
                    showNotice("حُفظ تعديل القالب ✅")
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("إلغاء") } }
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("استيراد قالب JSON") },
            text = {
                Column {
                    Text("الصق JSON قالب مُصدَّر من التطبيق. أي مفاتيح أو توكنات داخل النص تُتجاهل ولا تُحفظ.", fontSize = 13.sp)
                    Field("JSON القالب", importText, { importText = it }, singleLine = false, minLines = 4)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val parsed = parseReadyTemplatesImport(importText)
                    if (parsed.isEmpty()) {
                        showNotice("تعذر قراءة JSON؛ تأكد أنه قالب مُصدَّر من التطبيق.")
                    } else {
                        update(data.copy(customReadyTemplates = data.customReadyTemplates + parsed))
                        showImport = false
                        importText = ""
                        filter = "قوالبي"
                        showNotice("استُورد ${parsed.size} قالب إلى قوالبي ✅ دون أي أسرار.")
                    }
                }) { Text("استيراد") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("إلغاء") } }
        )
    }

    if (showSaveCurrent) {
        AlertDialog(
            onDismissRequest = { showSaveCurrent = false },
            title = { Text("حفظ الحالي قالبًا") },
            text = {
                Column {
                    Field("عنوان القالب", saveTitle, { saveTitle = it })
                    Text("اختر غرفة (يحفظ أعضاءها فريقًا) أو بوتًا مفردًا:", fontSize = 13.sp)
                    data.chatRooms.forEach { r ->
                        Text(
                            "${if (saveSource == "room:${r.id}") "●" else "○"} غرفة: ${r.name} (${r.memberBotIds.size} بوت)",
                            fontSize = 14.sp,
                            modifier = Modifier.fillMaxWidth().clickable { saveSource = "room:${r.id}" }.padding(vertical = 4.dp)
                        )
                    }
                    data.bots.forEach { b ->
                        Text(
                            "${if (saveSource == "bot:${b.id}") "●" else "○"} بوت: ${b.icon} @${b.username}",
                            fontSize = 14.sp,
                            modifier = Modifier.fillMaxWidth().clickable { saveSource = "bot:${b.id}" }.padding(vertical = 4.dp)
                        )
                    }
                    if (data.chatRooms.isEmpty() && data.bots.isEmpty()) {
                        Text("لا غرف ولا بوتات حالية بعد؛ أنشئ فريقًا من قالب جاهز أولًا.", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = { Button(onClick = { saveCurrent() }) { Text("حفظ قالبًا") } },
            dismissButton = { TextButton(onClick = { showSaveCurrent = false }) { Text("إلغاء") } }
        )
    }
}
