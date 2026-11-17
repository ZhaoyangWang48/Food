package com.yanxu.api.phaseone

import org.springframework.data.jpa.repository.JpaRepository

interface PersonProfileRepository : JpaRepository<PersonProfile, Long> {
    fun findAllByArchivedFalseOrderByDisplayNameAsc(): List<PersonProfile>
}

interface KitchenConfigRepository : JpaRepository<KitchenConfig, Long>
interface IngredientRepository : JpaRepository<Ingredient, Long> {
    fun findAllByOrderByNameAsc(): List<Ingredient>
}
interface RecipeRepository : JpaRepository<Recipe, Long> {
    fun findAllByStatusNotOrderByNameAsc(status: RecipeStatus): List<Recipe>
    fun findAllByIdOrParentRecipeId(id: Long, parentRecipeId: Long): List<Recipe>
}
