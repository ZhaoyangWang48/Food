package com.yanxu.api.phasethree

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import jakarta.servlet.http.HttpServletRequest
import java.util.concurrent.ConcurrentHashMap

@RestController
@RequestMapping("/api/v1")
class DualKitchenController(private val kitchens: DualKitchenService) {
    private data class Attempts(var start: Long, var count: Int)
    private val attempts = ConcurrentHashMap<String, Attempts>()
    private fun checkJoinRate(address: String) {
        val now = System.currentTimeMillis()
        if (attempts.size > 1024) attempts.entries.removeIf { now - it.value.start > 60_000 }
        val window = attempts.computeIfAbsent(address) { Attempts(now, 0) }
        synchronized(window) {
            if (now - window.start >= 60_000) { window.start = now; window.count = 0 }
            if (++window.count > 30) throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "尝试次数过多，请稍后再试")
        }
    }
    private fun secret(value: String?) = value?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
    @PostMapping("/meals/{mealId}/kitchen") @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable mealId: Long, @RequestBody input: CreateKitchenInput) = kitchens.create(mealId, input)

    @PostMapping("/meals/{mealId}/kitchen/invite")
    fun renewInvite(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?) =
        kitchens.renewInvite(mealId, secret(auth))

    @PostMapping("/kitchens/join")
    fun join(@RequestBody input: JoinKitchenInput, request: HttpServletRequest): KitchenView {
        checkJoinRate(request.remoteAddr ?: "local")
        return kitchens.join(input)
    }

    @GetMapping("/meals/{mealId}/kitchen")
    fun current(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) authorization: String?) =
        kitchens.current(mealId, secret(authorization))

    @GetMapping("/meals/{mealId}/kitchen/recovery")
    fun recovery(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?) = kitchens.recovery(mealId, secret(auth))

    @GetMapping("/meals/{mealId}/kitchen/operations/{operationKey}")
    fun operation(@PathVariable mealId: Long, @PathVariable operationKey: String, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?) = kitchens.operation(mealId, secret(auth), operationKey)

    @PostMapping("/meals/{mealId}/kitchen/proposals")
    fun propose(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenProposalInput) =
        kitchens.propose(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/refresh-equipment")
    fun refreshEquipment(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenRevisionInput) =
        kitchens.refreshEquipmentPlan(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/confirm")
    fun confirm(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenRevisionInput) =
        kitchens.confirm(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/adopt")
    fun adopt(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenRevisionInput) =
        kitchens.adopt(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/start")
    fun start(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenStartInput) =
        kitchens.start(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/tasks/{taskId}/start")
    fun startTask(@PathVariable mealId: Long, @PathVariable taskId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenTaskInput) =
        kitchens.taskAction(mealId, taskId, secret(auth), input, false)

    @PostMapping("/meals/{mealId}/kitchen/tasks/{taskId}/complete")
    fun completeTask(@PathVariable mealId: Long, @PathVariable taskId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenTaskInput) =
        kitchens.taskAction(mealId, taskId, secret(auth), input, true)

    @PostMapping("/meals/{mealId}/kitchen/handoffs")
    fun handoff(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenHandoffCreateInput) =
        kitchens.requestHandoff(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/handoffs/{handoffId}/{decision}")
    fun resolve(@PathVariable mealId: Long, @PathVariable handoffId: Long, @PathVariable decision: String, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenHandoffResolveInput) =
        kitchens.resolveHandoff(mealId, handoffId, secret(auth), input, decision.uppercase())

    @PostMapping("/meals/{mealId}/kitchen/leave")
    fun leave(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenStartInput) =
        kitchens.leave(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/rejoin")
    fun rejoin(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenStartInput) =
        kitchens.rejoin(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/takeover")
    fun takeover(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenTakeoverInput) =
        kitchens.takeover(mealId, secret(auth), input)

    @PostMapping("/meals/{mealId}/kitchen/solo")
    fun returnToSolo(@PathVariable mealId: Long, @RequestHeader("X-Yanxu-Kitchen-Secret", required = false) auth: String?, @RequestBody input: KitchenSoloInput) =
        kitchens.returnToSolo(mealId, secret(auth), input)
}
