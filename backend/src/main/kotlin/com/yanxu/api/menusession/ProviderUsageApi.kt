package com.yanxu.api.menusession

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Text workflows only. Photo-analysis accounting remains a separate, explicitly labeled legacy report. */
data class ProviderUsageView(
    val day: String, val timezone: String = "Asia/Shanghai", val scope: String = "TEXT_MENU_WORKFLOWS",
    val dailyLimit: Int, val attempts: Int, val remainingAttempts: Int,
    val promptTokens: Long, val completionTokens: Long, val unknownTokenAttempts: Int,
    val note: String = "菜单会话及旧文字建议的实际供应商尝试；格式重试也计数。token 未返回的尝试单独列出，不代表供应商余额。照片分析及账本启用前的历史不在本口径。",
)
@RestController
@RequestMapping("/api/v1/ai")
class ProviderUsageController(private val usage: AgentUsageBudget) {
    @GetMapping("/provider-usage") fun usage() = usage.view()
}
