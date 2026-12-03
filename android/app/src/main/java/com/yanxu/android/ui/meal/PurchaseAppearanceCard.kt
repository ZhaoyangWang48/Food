package com.yanxu.android.ui.meal

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.yanxu.android.data.ApiException
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.userMessage
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.records.MealCameraCapture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PurchaseAppearanceCard(mealId: Long, lineId: Long) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var interrupted by rememberSaveable { mutableStateOf(false) }
    var resultText by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var analyzedUri by remember { mutableStateOf<Uri?>(null) }
    val result = remember(resultText) { resultText?.let { JSONObject(it) } }
    val progressError = if (interrupted && !busy) "上次分析未返回到此页面，可手动重试或继续采购" else error

    MealCameraCapture(
        enabled = true,
        busy = busy,
        uploadError = progressError,
        uploadedUri = analyzedUri,
        onUploadAcknowledged = { analyzedUri = null },
        appearanceMode = true,
    ) { uri ->
        if (!busy) {
            busy = true
            interrupted = true
            error = null
            resultText = null
            scope.launch {
                try {
                    resultText = LocalApi.analyzePurchasePhoto(app, mealId, lineId, uri).toString()
                    analyzedUri = uri
                    interrupted = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: ApiException) {
                    error = userMessage(e.message, "暂时无法分析这张照片，仍可继续采购")
                    interrupted = false
                } catch (_: Exception) {
                    error = "未收到分析结果，请检查连接；仍可继续采购"
                    interrupted = false
                } finally {
                    busy = false
                }
            }
        }
    }
    if (result != null) {
        val observations = result.optJSONArray("observations")
        val count = observations?.length() ?: 0
        val headline = when {
            !result.optBoolean("assessable") -> "画面不足以判断。请在光线充足处对准本项食材重拍"
            count == 0 -> "这张照片未发现可报告的外观异常，仍需现场核对"
            else -> "AI 观察到的外观线索"
        }
        Text(headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleSmall)
        Text("照片无法判断是否安全可食，请现场核对",
            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        if (result.optBoolean("assessable") && observations != null) {
            for (i in 0 until count) Text("• " + observations.optString(i), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
