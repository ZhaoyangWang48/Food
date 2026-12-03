package com.yanxu.android.data

private val businessTerms = setOf("AI", "KIMI", "HTTP", "HTTPS", "JPEG", "JPG", "PNG", "WEBP", "HEIC", "HEIF",
    "MB", "KB", "GB", "KG", "G", "ML", "L", "KCAL", "JSON", "UUID", "USB", "WIFI", "ANDROID",
    "YYYY", "MM", "DD", "SIMPLE", "QUALITY", "SPEED", "FDC", "USDA", "ID")
private val latinWord = Regex("[A-Za-z][A-Za-z0-9_-]*")
private val addressOrCredential = Regex(
    """//|\\|@|::|(?:[0-9A-Fa-f]{1,4}:){2}|(?:\d+\.){2}|[A-Za-z]\.[A-Za-z]|[=:：]\s*[A-Za-z0-9_-]{20,}|\d{20,}|(?:密码|口令|密钥|令牌|凭据)\s*[:：=]"""
)

/** UI errors may retain short Chinese business feedback and known product terms. */
internal fun userMessage(message: String?, fallback: String): String {
    val value = message?.trim() ?: return fallback
    if (value.length !in 1..360 || value.none { it in '\u3400'..'\u9fff' }) return fallback
    if (value.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() } ||
        addressOrCredential.containsMatchIn(value)) return fallback
    if (latinWord.findAll(value).any { it.value.uppercase() !in businessTerms }) return fallback
    return value
}
