package com.abd.musehub

// ---------- محرك التراسل: ناقل رسائل + بوت منسق + حزم سياق ----------
// الحسابات لا تتكلم وحدها: المحرك ينقل وينسق، وعبد يعتمد كل إرسال داخل حساب.

internal fun AppData.accountName(id: String): String =
    accounts.firstOrNull { it.id == id }?.name ?: if (id.isBlank()) "المنسق" else "حساب محذوف"

internal fun AppData.taskTitle(id: String): String =
    tasks.firstOrNull { it.id == id }?.title ?: ""

internal fun RelayMessage.touch(status: String): RelayMessage {
    val now = System.currentTimeMillis()
    return copy(
        status = status, updatedAt = now,
        copiedAt = if (status == "copied" && copiedAt == 0L) now else copiedAt,
        openedAt = if (status == "opened" && openedAt == 0L) now else openedAt,
        sentAt = if ((status == "sent" || status == "waiting") && sentAt == 0L) now else sentAt,
        waitingSince = if (status == "waiting" && waitingSince == 0L) now else waitingSince,
        ackedAt = if (status == "acked" && ackedAt == 0L) now else ackedAt,
        doneAt = if ((status == "done" || status == "result_received") && doneAt == 0L) now else doneAt
    )
}

internal fun AppData.withMessage(m: RelayMessage): AppData =
    copy(messages = if (messages.any { it.id == m.id }) messages.map { if (it.id == m.id) m else it } else messages + m)

internal fun AppData.setMessageStatus(id: String, status: String): AppData {
    val m = messages.firstOrNull { it.id == id } ?: return this
    var d = withMessage(m.touch(status))
    // مزامنة عنصر قائمة الإرسال المرتبط
    val qStatus = when (status) {
        "waiting", "sent" -> "أُرسل"
        "done", "result_received", "acked" -> "تم"
        "skipped" -> "تخطي"
        "queued", "copied", "opened" -> "بانتظار الإرسال"
        else -> null
    }
    if (qStatus != null) {
        d = d.copy(queue = d.queue.map { if (it.messageId == id) it.copy(status = qStatus) else it })
    }
    return d
}

/** يحوّل عناصر قائمة إرسال v1.0 إلى رسائل تراسل حتى لا تضيع أي خطوة. */
internal fun AppData.syncQueueToMessages(): AppData {
    var d = this
    var changed = false
    val newQueue = d.queue.map { q ->
        if (q.messageId.isNotBlank() && d.messages.any { it.id == q.messageId }) q
        else {
            changed = true
            val acc = d.accounts.firstOrNull { it.id == q.accountId }
            val msg = RelayMessage(
                id = newId(), roomId = q.roomId, toAccountId = q.accountId,
                toRole = q.role, kind = "أمر", text = q.prompt,
                status = when (q.status) {
                    "أُرسل" -> "waiting"
                    "تم" -> "done"
                    "تخطي" -> "skipped"
                    else -> "queued"
                },
                createdAt = q.createdAt, updatedAt = q.createdAt,
                waitingSince = if (q.status == "أُرسل") q.createdAt else 0L,
                fromRole = "المنسق"
            )
            d = d.copy(messages = d.messages + msg)
            q.copy(messageId = msg.id)
        }
    }
    return if (changed) d.copy(queue = newQueue) else this
}

internal fun AppData.nextRelayMessage(): RelayMessage? {
    val active = messages.filter { it.status in listOf("queued", "copied", "opened") }
    if (active.isNotEmpty()) return active.minByOrNull { it.createdAt }
    return messages.filter { it.status == "waiting" }.minByOrNull { it.waitingSince.takeIf { w -> w > 0 } ?: it.createdAt }
}

internal fun AppData.stuckMessages(now: Long = System.currentTimeMillis()): List<RelayMessage> {
    val limit = settings.stuckHours.coerceAtLeast(1) * 3600_000L
    return messages.filter {
        (it.status == "waiting" && now - (it.waitingSince.takeIf { w -> w > 0 } ?: it.createdAt) > limit) ||
            (it.status in listOf("queued", "copied", "opened") && now - it.createdAt > limit)
    }
}

/** متوسط زمن الاستجابة اليدوي التقريبي لكل حساب بالساعات. */
internal fun AppData.responseHours(accountId: String): Double? {
    val samples = messages.filter {
        it.toAccountId == accountId && it.doneAt > 0 &&
            (it.waitingSince > 0 || it.sentAt > 0)
    }.map { (it.doneAt - (if (it.waitingSince > 0) it.waitingSince else it.sentAt)).toDouble() / 3600000.0 }
        .filter { it >= 0 }
    return if (samples.isEmpty()) null else samples.average()
}

internal fun nextRoleFor(role: String): String = when (role) {
    "مخطط" -> "منفذ"
    "باحث" -> "منفذ"
    "منفذ" -> "مراجع"
    "مراجع" -> "مخطط"
    "وسائط" -> "مراجع"
    else -> "مراجع"
}

internal fun AppData.findAccountForRole(role: String, excludeId: String, roomId: String = ""): Account? {
    val room = rooms.firstOrNull { it.id == roomId }
    if (room != null) {
        val member = room.members.firstOrNull { it.role == role && it.accountId != excludeId }
        if (member != null) accounts.firstOrNull { it.id == member.accountId }?.let { return it }
    }
    return accounts.firstOrNull { it.role == role && it.id != excludeId && it.status != "موقوف مؤقتًا" }
        ?: accounts.firstOrNull { it.id != excludeId && it.status != "موقوف مؤقتًا" }
}

internal fun buildContextPacket(
    data: AppData,
    result: ResultItem,
    fromAccount: Account?,
    toRole: String,
    waiting: RelayMessage?
): String {
    val task = data.tasks.firstOrNull { it.id == result.taskId }
        ?: data.tasks.firstOrNull { it.id == waiting?.taskId }
    val room = data.rooms.firstOrNull { it.id == waiting?.roomId }
    val goal = task?.goal?.ifBlank { task.title } ?: room?.goal ?: result.title
    val lines = result.body.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val decisions = lines.filter {
        it.contains("الخلاصة") || it.contains("قرار") || it.contains("التالي")
    }.take(6)
    val questions = lines.filter { it.contains("؟") || it.endsWith("?") }.take(6)
    val summary = result.body.trim().take(1800)
    val roleInstruction = when (toRole) {
        "مراجع" -> "راجع ما أنجزه السابق نقديًا: الأخطاء، المخاطر، ما ينقص، ثم أعطِ حكمًا واضحًا: اعتماد أو إصلاح محدد."
        "منفذ" -> "ابنِ على ما سبق ونفّذ الخطوة التالية مباشرة، ولا تعيد ما أُنجز."
        "مخطط" -> "ادمج ما وصل، احسم القرارات المفتوحة، وحوّل الناتج إلى خطوة أخيرة قابلة للتسليم."
        "باحث" -> "تحقق من ادعاءات السابق بمصادر، وافصل المثبت عن غير المؤكد."
        "وسائط" -> "حوّل المحتوى السابق إلى وسائط جاهزة مع نصوص وكابشنات."
        else -> "تابع من حيث انتهى السابق وأكمل بأفضل ما تستطيع ضمن دورك."
    }
    return buildString {
        appendLine("# حزمة سياق — تسليم بين الحسابات")
        appendLine()
        appendLine("## الهدف المشترك")
        appendLine(goal.ifBlank { "—" })
        if (task != null) appendLine("\nالمهمة: ${task.title}")
        if (room != null) appendLine("الغرفة: ${room.name}")
        appendLine()
        appendLine("## من أين جاءت هذه الحزمة")
        appendLine("من: ${fromAccount?.name ?: "حساب سابق"} (${fromAccount?.role ?: "—"}) — نتيجة: ${result.title}")
        appendLine()
        appendLine("## ما أنجزه السابق")
        appendLine(summary)
        if (result.body.length > 1800) appendLine("\n(النتيجة كاملة محفوظة في صندوق النتائج داخل المنظومة)")
        appendLine()
        appendLine("## قرارات وخلاصات مستخرجة")
        if (decisions.isEmpty()) appendLine("- لم تُستخرج قرارات صريحة؛ استنتجها من النص أعلاه واذكرها.")
        else decisions.forEach { appendLine("- $it") }
        appendLine()
        appendLine("## أسئلة مفتوحة")
        if (questions.isEmpty()) appendLine("- لا أسئلة صريحة؛ إن وجدت غموضًا فاذكره ولا تخترع إجابة.")
        else questions.forEach { appendLine("- $it") }
        appendLine()
        appendLine("## دورك أنت: $toRole")
        appendLine(roleInstruction)
        appendLine()
        appendLine("## معايير القبول")
        appendLine("- التزم بالهدف ولا توسّع النطاق دون تنبيه.")
        appendLine("- اذكر حدود يقينك ومصادرك إن ادعيت حقيقة.")
        appendLine("- اختم بسطر «الخلاصة:» ثم أهم نتيجة، وسطر «التالي:» ثم الخطوة المقترحة.")
    }.trim()
}

/**
 * يلتقط نتيجة جديدة: يربطها برسالة الانتظار المناسبة، ويولّد حزمة سياق
 * للخطوة التالية إن كان التسليم التلقائي مفعّلًا. يعيد البيانات ورسالة شرح.
 */
internal fun AppData.captureResult(result: ResultItem): Pair<AppData, String> {
    val waiting = messages.filter { it.status == "waiting" }
        .filter {
            (result.accountId.isBlank() || it.toAccountId == result.accountId) &&
                (result.taskId.isBlank() || it.taskId.isBlank() || it.taskId == result.taskId)
        }
        .minByOrNull { it.waitingSince.takeIf { w -> w > 0 } ?: it.createdAt }
    val linked = result.copy(messageId = waiting?.id ?: result.messageId)
    var d = copy(results = results + linked)
    val notes = mutableListOf<String>()
    if (waiting != null) {
        d = d.withMessage(waiting.touch("result_received").copy(resultId = linked.id))
        d = d.copy(queue = d.queue.map {
            if (it.messageId == waiting.id) it.copy(status = "تم") else it
        })
        notes += "رُبطت النتيجة برسالة الانتظار إلى ${d.accountName(waiting.toAccountId)} وأُغلقت."
        if (waiting.taskId.isNotBlank()) {
            d = d.copy(tasks = d.tasks.map {
                if (it.id == waiting.taskId && it.status == "بانتظار نتيجة") it.copy(status = "جارية") else it
            })
        }
    } else {
        notes += "حُفظت النتيجة في الصندوق (لا رسالة انتظار مطابقة)."
    }
    if (settings.autoHandoff) {
        val fromAcc = accounts.firstOrNull { it.id == result.accountId }
            ?: accounts.firstOrNull { it.id == waiting?.toAccountId }
        val fromRole = waiting?.toRole?.ifBlank { fromAcc?.role ?: "" } ?: fromAcc?.role ?: "منفذ"
        val toRole = nextRoleFor(fromRole)
        val target = d.findAccountForRole(toRole, fromAcc?.id ?: "", waiting?.roomId ?: "")
        if (target != null) {
            val packet = buildContextPacket(d, linked, fromAcc, toRole, waiting)
            val msg = RelayMessage(
                id = newId(), taskId = linked.taskId.ifBlank { waiting?.taskId ?: "" },
                roomId = waiting?.roomId ?: "",
                fromAccountId = fromAcc?.id ?: "", fromRole = fromRole,
                toAccountId = target.id, toRole = toRole,
                kind = if (toRole == "مراجع") "مراجعة" else "حزمة سياق",
                text = packet, status = "queued", parentId = waiting?.id ?: "",
                resultId = linked.id
            )
            d = d.copy(messages = d.messages + msg)
            notes += "وُلّدت حزمة سياق تلقائيًا إلى ${target.name} ($toRole) — بانتظار نسخك واعتمادك."
        } else {
            notes += "لا حساب آخر متاح للتسليم التلقائي؛ أضف حسابًا بدور $toRole لتفعيل السلسلة."
        }
    }
    // مهمة منجزة تفتح التابعة
    return d to notes.joinToString("\n")
}

internal fun AppData.completeTaskCascade(taskId: String): Pair<AppData, String> {
    var d = copy(tasks = tasks.map { if (it.id == taskId) it.copy(status = "منجزة") else it })
    val followers = d.tasks.filter { it.dependsOnId == taskId && it.status == "قيد الانتظار" }
    val notes = mutableListOf<String>()
    followers.forEach { f ->
        val acc = d.accounts.firstOrNull { it.id == f.accountId }
        if (acc != null) {
            val msg = RelayMessage(
                id = newId(), taskId = f.id, toAccountId = acc.id, toRole = acc.role,
                kind = "أمر",
                text = "فُتحت مهمتك «${f.title}» بعد إنجاز المهمة السابقة.\nالهدف: ${f.goal.ifBlank { f.title }}\nنفّذ ضمن دورك (${acc.role}) واختم بسطر «الخلاصة:» وسطر «التالي:».",
                status = "queued"
            )
            d = d.copy(messages = d.messages + msg)
            notes += "فُتحت المهمة التابعة «${f.title}» ووُلّد أمر إلى ${acc.name}."
        } else {
            notes += "فُتحت المهمة التابعة «${f.title}» — أسندها لحساب لبدء التنفيذ."
        }
    }
    return d to notes.joinToString("\n")
}

internal fun botHelpText(): String = """
أنا البوت المنسق داخل منظومتك. أعمل محليًا دون إنترنت، وأحوّل أوامرك إلى مهام ورسائل تراسل بين حساباتك. أنت نقطة الاعتماد عند كل إرسال داخل حساب Muse — لا أرسل وحدي أبدًا.

الأوامر:
• /newtask عنوان المهمة | الهدف
• /assign عنوان المهمة @اسم الحساب
• /broadcast اسم الغرفة: نص الرسالة   (أو /broadcast نص — لكل الحسابات)
• /status — حالة الفريق والانتظار والتعثر
• /next — الخطوة التالية الأهم
• /review — حزمة مراجعة من أحدث نتيجة
• /merge — ملخص دمج أحدث النتائج
• /help — هذه المساعدة
ويمكنك كتابتها بالعربية: مهمة جديدة، حالة، التالي، راجع، ادمج، مساعدة.
""".trimIndent()

internal fun AppData.statusText(): String {
    val waiting = messages.filter { it.status == "waiting" }
    val queued = messages.filter { it.status in listOf("queued", "copied", "opened") }
    val stuck = stuckMessages()
    val overdue = tasks.filter { it.due.isNotEmpty() && it.due < todayStr() && it.status != "منجزة" }
    return buildString {
        appendLine("حالة الفريق:")
        appendLine("• حسابات: ${accounts.size} — مهام مفتوحة: ${tasks.count { it.status != "منجزة" }} — متأخرة: ${overdue.size}")
        appendLine("• رسائل بانتظار اعتمادك وإرسالك: ${queued.size}")
        if (waiting.isEmpty()) appendLine("• لا أحد بانتظار نتيجة الآن.")
        else waiting.forEach {
            appendLine("• بانتظار نتيجة من ${accountName(it.toAccountId)} (${it.toRole}) منذ ${fmtDate(it.waitingSince.takeIf { w -> w > 0 } ?: it.createdAt)}")
        }
        if (stuck.isNotEmpty()) appendLine("• ⚠ متعثرة منذ أكثر من ${settings.stuckHours} ساعة: ${stuck.size} — راجع شاشة التراسل.")
        nextRelayMessage()?.let {
            appendLine("• الخطوة التالية: ${it.kind} إلى ${accountName(it.toAccountId)} (${it.toRole}) — ${relayStatusAr(it.status)}")
        }
    }.trim()
}

internal fun AppData.nextText(): String {
    val m = nextRelayMessage() ?: return "لا خطوة تالية معلقة. أنشئ مهمة أو غرفة، أو اكتب /broadcast لبدء سلسلة جديدة."
    return if (m.status == "waiting") {
        "الخطوة التالية: التقط نتيجة ${accountName(m.toAccountId)} (${m.toRole}). انسخ رد الحساب والصقه في «التراسل» أو شاركه إلى المنظومة، وسأولّد حزمة السياق التالية تلقائيًا."
    } else {
        "الخطوة التالية: ${m.kind} إلى ${accountName(m.toAccountId)} (${m.toRole}).\nاضغط «الخطوة التالية» في شاشة التراسل: سأنسخ الحزمة وأفتح الحساب، وتلصق وترسل بنفسك ثم تعلّمها «بانتظار نتيجة».\n\n${m.text.take(600)}"
    }
}

/** ينفّذ أمر بوت محليًا ويعيد البيانات الجديدة ورد البوت. */
internal fun AppData.botCommand(rawInput: String): Pair<AppData, String> {
    val input = rawInput.trim()
    if (input.isBlank()) return this to "اكتب أمرًا أو اضغط زرًا سريعًا. /help للمساعدة."
    val lower = input.lowercase()
    fun argAfter(vararg prefixes: String): String? {
        for (p in prefixes) {
            if (lower.startsWith(p)) return input.substring(p.length).trim().trimStart(':', '：', ' ').trim()
        }
        return null
    }

    argAfter("/help", "help", "مساعدة", "/مساعدة")?.let { return this to botHelpText() }
    argAfter("/status", "status", "حالة", "/حالة", "الحالة")?.let { return this to statusText() }
    argAfter("/next", "next", "التالي", "/التالي", "الخطوة التالية")?.let { return this to nextText() }

    argAfter("/newtask", "newtask", "مهمة جديدة", "/مهمة")?.let { arg ->
        if (arg.isBlank()) return this to "الصيغة: /newtask عنوان المهمة | الهدف"
        val parts = arg.split("|", limit = 2).map { it.trim() }
        val task = TaskItem(id = newId(), title = parts[0], goal = parts.getOrElse(1) { "" }, due = todayStr())
        return copy(tasks = tasks + task) to
            "أُنشئت مهمة «${task.title}» لليوم. أسندها بأمر: /assign ${task.title} @اسم الحساب — أو من شاشة المهام."
    }

    argAfter("/assign", "assign", "أسند", "اسند")?.let { arg ->
        val at = arg.lastIndexOf('@')
        if (at <= 0) return this to "الصيغة: /assign عنوان المهمة @اسم الحساب"
        val titlePart = arg.substring(0, at).trim()
        val accPart = arg.substring(at + 1).trim()
        val task = tasks.firstOrNull { it.title.contains(titlePart, true) || titlePart.contains(it.title, true) }
            ?: return this to "لم أجد مهمة تطابق «$titlePart». اكتب /status أو راجع شاشة المهام."
        val acc = accounts.firstOrNull { it.name.contains(accPart, true) || accPart.contains(it.name, true) }
            ?: return this to "لم أجد حسابًا يطابق «$accPart». حساباتك: ${accounts.joinToString("، ") { it.name }.ifBlank { "لا حسابات بعد" }}"
        var d = copy(tasks = tasks.map { if (it.id == task.id) it.copy(accountId = acc.id, status = "جارية") else it })
        val msg = RelayMessage(
            id = newId(), taskId = task.id, toAccountId = acc.id, toRole = acc.role,
            kind = "أمر",
            text = "مهمتك: ${task.title}\nالهدف: ${task.goal.ifBlank { task.title }}\nدورك: ${acc.role}. نفّذ واختم بسطر «الخلاصة:» وسطر «التالي:».",
            status = "queued"
        )
        d = d.copy(messages = d.messages + msg)
        return d to "أُسندت «${task.title}» إلى ${acc.name} (${acc.role}) ووُلّد أمر تراسل بانتظار نسخك واعتمادك من شاشة التراسل."
    }

    argAfter("/broadcast", "broadcast", "بث", "عمم")?.let { arg ->
        if (arg.isBlank()) return this to "الصيغة: /broadcast اسم الغرفة: النص — أو /broadcast النص لكل الحسابات."
        val colon = arg.indexOf(':').takeIf { it > 0 } ?: arg.indexOf('：').takeIf { it > 0 }
        var room: Room? = null
        var text = arg
        if (colon != null) {
            val maybeRoom = arg.substring(0, colon).trim()
            room = rooms.firstOrNull { it.name.contains(maybeRoom, true) || maybeRoom.contains(it.name, true) }
            if (room != null) text = arg.substring(colon + 1).trim()
        }
        if (text.isBlank()) return this to "نص البث فارغ."
        val targets: List<Pair<Account, String>> = if (room != null) {
            room.members.mapNotNull { m -> accounts.firstOrNull { it.id == m.accountId }?.let { it to m.role } }
        } else {
            accounts.filter { it.status != "موقوف مؤقتًا" }.map { it to it.role }
        }
        if (targets.isEmpty()) return this to "لا حسابات مستهدفة. أضف حسابات أولًا من تبويب الحسابات."
        var d = this
        targets.forEach { (acc, role) ->
            d = d.copy(messages = d.messages + RelayMessage(
                id = newId(), roomId = room?.id ?: "", toAccountId = acc.id, toRole = role,
                kind = "أمر",
                text = text + "\n\n(دورك: $role — التزم به واختم بسطر «الخلاصة:» وسطر «التالي:».)",
                status = "queued"
            ))
        }
        return d to "بُثّت الرسالة إلى ${targets.size} حسابات (${targets.joinToString("، ") { it.first.name }}) كرسائل تراسل بانتظار اعتمادك واحدة واحدة من شاشة التراسل."
    }

    argAfter("/review", "review", "راجع", "مراجعة")?.let {
        val latest = results.maxByOrNull { it.createdAt }
            ?: return this to "لا نتائج بعد لمراجعتها. التقط نتيجة أولًا من شاشة التراسل."
        val fromAcc = accounts.firstOrNull { it.id == latest.accountId }
        val reviewer = findAccountForRole("مراجع", fromAcc?.id ?: "")
            ?: return this to "لا حساب مراجع آخر متاح. أضف حسابًا بدور مراجع."
        val packet = buildContextPacket(this, latest, fromAcc, "مراجع", null)
        val msg = RelayMessage(
            id = newId(), taskId = latest.taskId, fromAccountId = fromAcc?.id ?: "",
            fromRole = fromAcc?.role ?: "", toAccountId = reviewer.id, toRole = "مراجع",
            kind = "مراجعة", text = packet, status = "queued", resultId = latest.id
        )
        return copy(messages = messages + msg) to
            "وُلّدت حزمة مراجعة من أحدث نتيجة «${latest.title}» إلى ${reviewer.name}. انسخها واعتمدها من شاشة التراسل."
    }

    argAfter("/merge", "merge", "ادمج", "دمج")?.let {
        if (results.isEmpty()) return this to "لا نتائج لدمجها بعد."
        val recent = results.sortedByDescending { it.createdAt }.take(5)
        val sb = StringBuilder("ملخص دمج أحدث ${recent.size} نتائج:\n")
        recent.forEach { r ->
            sb.appendLine("• ${r.title} — ${accountName(r.accountId)}${if (r.rating > 0) " (${r.rating}/5)" else ""}: ${r.body.replace("\n", " ").take(160)}")
        }
        if (mergeNote.isNotBlank()) sb.appendLine("ملاحظة دمجك: $mergeNote")
        sb.append("لدمج نهائي: ابثّ هذا الملخص إلى حساب مخطط بأمر /broadcast، أو انسخه من صندوق النتائج بصيغة Markdown.")
        return this to sb.toString().trim()
    }

    if (input.startsWith("/")) return this to "أمر غير معروف: $input\n${botHelpText()}"
    // نص حر: اقتراح تحويله لمهمة
    val task = TaskItem(id = newId(), title = input.take(80), goal = input, due = todayStr())
    return copy(tasks = tasks + task) to
        "حوّلت نصك إلى مهمة «${task.title}» لليوم. أسندها: /assign ${task.title} @اسم الحساب — أو ابثّها: /broadcast $input"
}

internal fun AppData.botSay(userText: String, reply: String): AppData = copy(
    botLog = (botLog + BotEntry(newId(), false, userText) + BotEntry(newId(), true, reply)).takeLast(200)
)
