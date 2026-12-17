package com.abd.musehub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * زر «جلب النماذج المتاحة» v3.6: يستعلم من مزود البوت بمفتاح عبد من هاتفه
 * فقط، ويعرض النماذج المتاحة فعلًا لهذا المفتاح في قائمة بحثية للاختيار.
 * المفتاح لا يُرسل لخادم عبد ولا يُحفظ هنا.
 */
@Composable
internal fun FetchModelsButton(
    provider: String,
    baseUrl: String,
    apiKey: () -> String,
    currentModel: String,
    showNotice: (String) -> Unit,
    onPick: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var search by remember { mutableStateOf("") }

    OutlinedButton(
        enabled = !busy,
        onClick = {
            val key = apiKey().trim()
            if (key.isBlank()) {
                showNotice("الصق مفتاح API أولًا في حقل المفتاح، ثم اضغط «جلب النماذج المتاحة» ليستعلم من المزود بمفتاحك من هاتفك فقط.")
                return@OutlinedButton
            }
            busy = true
            scope.launch(Dispatchers.IO) {
                val result = try {
                    ProviderClient.listModels(provider, baseUrl, key)
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        busy = false
                        showNotice("تعذر جلب النماذج: ${e.message}")
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    busy = false
                    if (result.isEmpty()) {
                        showNotice("المزود لم يعد أي نموذج لهذا المفتاح. تحقق من المفتاح والمزود، أو اكتب اسم النموذج يدويًا كما عند المزود.")
                    } else {
                        search = ""
                        models = result
                    }
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (busy) "جارٍ جلب النماذج من المزود…" else "📋 جلب النماذج المتاحة لهذا المفتاح") }

    val list = models
    if (list != null) {
        val shown = list.filter { search.isBlank() || it.lowercase().contains(search.trim().lowercase()) }
        AlertDialog(
            onDismissRequest = { models = null },
            title = { Text("النماذج المتاحة لمفتاحك (${list.size})") },
            text = {
                Column {
                    Field("ابحث في النماذج", search, { search = it })
                    if (shown.isEmpty()) {
                        Text("لا نموذج يطابق بحثك. امسح البحث لعرض الكل.", fontSize = 13.sp)
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(shown) { m ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clickable {
                                        onPick(m)
                                        models = null
                                        showNotice("اختير النموذج «$m» ✅ احفظ البوت لتثبيته.")
                                    }
                            ) {
                                Text(
                                    (if (m == currentModel) "✅ " else "") + m,
                                    fontSize = 14.sp,
                                    fontWeight = if (m == currentModel) FontWeight.Bold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { models = null }) { Text("إغلاق") } }
        )
    }
}
