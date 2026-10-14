package com.yanxu.api.phasethree

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/meals/{mealId}")
class CookingController(private val service: CookingService) {
    @PostMapping("/schedule/proposals") @ResponseStatus(HttpStatus.CREATED)
    fun propose(@PathVariable mealId: Long, @RequestBody input: ProposeScheduleInput) = service.propose(mealId, input)

    @PostMapping("/schedule/proposals/{planId}/adopt")
    fun adopt(@PathVariable mealId: Long, @PathVariable planId: Long, @RequestBody input: AdoptScheduleInput) = service.adopt(mealId, planId, input)

    @GetMapping("/schedule") fun active(@PathVariable mealId: Long) = service.active(mealId)

    @PostMapping("/cooking/start")
    fun startCooking(@PathVariable mealId: Long, @RequestBody input: CookingStartInput) = service.startCooking(mealId, input)

    @PostMapping("/cooking/advance")
    fun advance(@PathVariable mealId: Long, @RequestBody input: CookingAdvanceInput) = service.advance(mealId, input)

    @GetMapping("/cooking/operations/{operationKey}")
    fun operation(@PathVariable mealId: Long, @PathVariable operationKey: String) = service.operation(mealId, operationKey)

    @PostMapping("/tasks/{taskId}/start")
    fun startTask(@PathVariable mealId: Long, @PathVariable taskId: Long, @RequestBody input: TaskActionInput) = service.startTask(mealId, taskId, input)

    @PostMapping("/tasks/{taskId}/complete")
    fun completeTask(@PathVariable mealId: Long, @PathVariable taskId: Long, @RequestBody input: TaskActionInput) = service.completeTask(mealId, taskId, input)
}

