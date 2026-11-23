package com.yanxu.api.phaseone

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.Table
import jakarta.persistence.Version
import jakarta.persistence.ManyToMany
import jakarta.persistence.JoinTable
import org.hibernate.annotations.BatchSize
import java.math.BigDecimal

enum class RecipeStatus { DRAFT, USABLE, ARCHIVED }

@Entity
@Table(name = "person_profiles")
class PersonProfile(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "display_name") var displayName: String = "",
    @Column(name = "age_group") var ageGroup: String = "",
    var hometown: String? = null,
    @Column(name = "cuisine_preferences") var cuisinePreferences: String = "",
    @Column(name = "flavor_preferences") var flavorPreferences: String = "",
    var allergies: String = "",
    @Column(name = "dietary_restrictions") var dietaryRestrictions: String = "",
    var notes: String? = null,
    var archived: Boolean = false,
    @Column(name = "food_requirements_revision") var foodRequirementsRevision: Long = 0,
    @Version var version: Long? = null,
    @Enumerated(EnumType.STRING) var gender: Gender = Gender.UNSPECIFIED,
    @Enumerated(EnumType.STRING) @Column(name = "avatar_mode") var avatarMode: AvatarMode = AvatarMode.AUTO,
    @Column(name = "avatar_key") var avatarKey: String? = null,
    @Column(name = "workspace_id") var workspaceId: Long = 1,
    @ManyToMany @JoinTable(name = "person_profile_dislikes", joinColumns = [JoinColumn(name = "profile_id")], inverseJoinColumns = [JoinColumn(name = "ingredient_id")])
    var dislikedIngredients: MutableSet<Ingredient> = linkedSetOf(),
)

@Entity
@Table(name = "kitchen_configs")
class KitchenConfig(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    var name: String = "默认厨房",
    @Column(name = "stove_burners") var stoveBurners: Int = 1,
    var woks: Int = 1,
    var steamers: Int = 0,
    @Column(name = "rice_cookers") var riceCookers: Int = 0,
    var ovens: Int = 0,
    var notes: String? = null,
    @Version var version: Long? = null,
    @Column(name = "workspace_id") var workspaceId: Long = 1,
)

@Entity
@Table(name = "ingredients")
@BatchSize(size = 64)
class Ingredient(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    var name: String = "",
    var aliases: String = "",
    var category: String = "其他",
    @Column(name = "base_unit") var baseUnit: String = "克",
    @Column(name = "asset_key") var assetKey: String? = null,
)

@Entity
@Table(name = "recipes")
class Recipe(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    var name: String = "",
    var category: String = "热菜",
    var cuisine: String = "家常菜",
    @Column(name = "flavor_tags") var flavorTags: String = "",
    var difficulty: String = "初级",
    var servings: BigDecimal = BigDecimal.ONE,
    @Column(name = "source_note") var sourceNote: String? = null,
    @Column(name = "catalog_origin") var catalogOrigin: String = "USER",
    @Column(name = "catalog_key") var catalogKey: String? = null,
    @Column(name = "asset_key") var assetKey: String? = null,
    @Enumerated(EnumType.STRING) var status: RecipeStatus = RecipeStatus.DRAFT,
    @Column(name = "version_number") var versionNumber: Int = 1,
    @Column(name = "parent_recipe_id") var parentRecipeId: Long? = null,
    @Version @Column(name = "record_version") var recordVersion: Long? = null,
    @Column(name = "workspace_id") var workspaceId: Long = 1,
    @OneToMany(mappedBy = "recipe", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @BatchSize(size = 64)
    @OrderBy("id ASC") var ingredients: MutableList<RecipeIngredient> = mutableListOf(),
    @OneToMany(mappedBy = "recipe", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @BatchSize(size = 64)
    @OrderBy("stepOrder ASC") var steps: MutableList<RecipeStep> = mutableListOf(),
)

@Entity
@Table(name = "recipe_ingredients")
class RecipeIngredient(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "recipe_id") var recipe: Recipe? = null,
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "ingredient_id") var ingredient: Ingredient? = null,
    @Column(name = "display_name") var displayName: String = "",
    var quantity: BigDecimal = BigDecimal.ZERO,
    var unit: String = "克",
    var specification: String? = null,
    @Column(name = "optional_item") var optionalItem: Boolean = false,
    @Column(name = "used_in_recipe") var usedInRecipe: Boolean = true,
)

@Entity
@Table(name = "recipe_steps")
class RecipeStep(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "recipe_id") var recipe: Recipe? = null,
    @Column(name = "step_order") var stepOrder: Int = 1,
    @Column(name = "instruction_text") var instructionText: String = "",
    @Column(name = "duration_seconds") var durationSeconds: Int = 0,
    @Column(name = "active_cook") var activeCook: Boolean = true,
    @Column(name = "equipment_type") var equipmentType: String? = null,
    @Column(name = "continuous_group") var continuousGroup: String? = null,
    @Column(name = "depends_on_orders") var dependsOnOrders: String = "",
    @Column(name = "reminder_note") var reminderNote: String? = null,
    @Column(name = "short_title") var shortTitle: String? = null,
    @Column(name = "heat_level") var heatLevel: String? = null,
    var technique: String? = null,
    @Column(name = "completion_criteria") var completionCriteria: String? = null,
    var troubleshooting: String? = null,
    @Column(name = "min_duration_seconds") var minDurationSeconds: Int? = null,
    @Column(name = "max_duration_seconds") var maxDurationSeconds: Int? = null,
    @Column(name = "safety_note") var safetyNote: String? = null,
)
