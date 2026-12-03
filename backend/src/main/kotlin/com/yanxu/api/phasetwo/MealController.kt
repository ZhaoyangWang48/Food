package com.yanxu.api.phasetwo

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestController
@RequestMapping("/api/v1")
class MealController(private val service: MealService) {
    @GetMapping("/meals") fun meals() = service.listMeals()
    @GetMapping("/meals/summaries") fun mealSummaries() = service.listMealSummaries()
    @GetMapping("/meals/{id}") fun meal(@PathVariable id: Long) = service.getMeal(id)
    @PostMapping("/meals") @ResponseStatus(HttpStatus.CREATED) fun create(@RequestBody input: MealInput) = service.createMeal(input)
    @PostMapping("/meals/{id}/edit-preview") fun preview(@PathVariable id: Long, @RequestBody input: EditMealInput) = service.previewEdit(id, input)
    @PutMapping("/meals/{id}") fun edit(@PathVariable id: Long, @RequestBody input: EditMealInput) = service.editMeal(id, input)
    @PostMapping("/meals/{id}/participants/confirm") fun confirmParticipants(@PathVariable id: Long, @RequestBody input: ConfirmParticipantsInput) = service.confirmParticipants(id, input)
    @GetMapping("/meals/{id}/food-labels") fun foodLabels(@PathVariable id: Long) = service.foodLabels(id)
    @PostMapping("/meals/{id}/food-labels") fun saveFoodLabel(@PathVariable id: Long, @RequestBody input: SaveMealFoodLabelInput) = service.saveFoodLabel(id, input)
    @PutMapping("/meals/{id}/menu") fun saveMenu(@PathVariable id: Long, @RequestBody input: MenuInput) = service.saveMenu(id, input)
    @PostMapping("/meals/{id}/confirm") fun confirm(@PathVariable id: Long) = service.confirmMenu(id)
    @GetMapping("/meals/{id}/shopping") fun shopping(@PathVariable id: Long) = service.shopping(id)
    @PostMapping("/meals/{id}/shopping/reconcile") fun reconcileShopping(@PathVariable id: Long) = service.reconcileShoppingList(id)
    @PutMapping("/meals/{id}/shopping/lines/{lineId}/estimate") fun estimate(@PathVariable id: Long, @PathVariable lineId: Long, @RequestBody input: ShoppingEstimateInput) = service.updateEstimate(id, lineId, input)
    @PutMapping("/meals/{id}/shopping/lines/{lineId}/purchase") fun setPurchased(@PathVariable id: Long, @PathVariable lineId: Long, @RequestBody input: SetPurchasedInput) = service.setPurchased(id, lineId, input)
    @GetMapping("/meals/{id}/purchase-operations/{operationKey}") fun operation(@PathVariable id: Long, @PathVariable operationKey: String) = service.purchaseOperation(id, operationKey)
    @PostMapping("/meals/{id}/purchases/complete") fun purchase(@PathVariable id: Long, @RequestBody input: PurchaseCompleteInput) = service.completePurchase(id, input)
    @PostMapping("/meals/{id}/start") fun start(@PathVariable id: Long, @RequestBody input: StartCookingInput) = service.startCooking(id, input)
    @GetMapping("/inventory") fun inventory() = service.inventory()
    @PostMapping("/inventory/adjust") fun adjust(@RequestBody input: InventoryAdjustInput) = service.adjustInventory(input)
}

@RestControllerAdvice
class ConflictAdvice {
    @ExceptionHandler(Conflict::class)
    fun conflict(error: Conflict) = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf<String, Any?>("message" to error.message, "code" to error.code) + error.details)
}
