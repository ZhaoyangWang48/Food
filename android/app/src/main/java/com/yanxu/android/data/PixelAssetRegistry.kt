package com.yanxu.android.data

/** Keys match shared/pixel-assets-v1.json; files and visual version are client owned. */
object PixelAssetRegistry {
    const val assetVersion = 1
    private val coverDishes = mapOf(
        "dish.stir_fried_celtuce" to "清炒油麦菜",
        "dish.millet_porridge" to "小米粥",
        "dish.stir_fried_spinach" to "清炒菠菜",
        "dish.tomato_beef_soup" to "番茄牛腩汤",
        "dish.seaweed_egg_soup" to "紫菜蛋花汤",
        "dish.carrot_pork" to "胡萝卜炒肉片",
        "dish.steamed_pumpkin" to "蒸南瓜",
        "dish.mushroom_chicken" to "香菇炖鸡",
        "dish.egg_rice" to "蛋炒饭",
        "dish.potato_shreds" to "酸辣土豆丝",
        "dish.homestyle_tofu" to "家常豆腐",
        "dish.roast_chicken" to "烤鸡腿",
        "dish.beef_potato" to "土豆炖牛肉",
        "dish.broccoli" to "蒜蓉西兰花",
        "dish.shrimp_egg" to "虾仁滑蛋",
        "dish.salmon" to "香煎三文鱼",
        "dish.steamed_egg" to "蒸蛋羹",
        "dish.pepper_pork" to "青椒肉丝",
        "dish.cold_tofu" to "凉拌豆腐",
        "dish.onion_egg" to "洋葱炒鸡蛋",
        "dish.garlic_shrimp" to "蒜蓉粉丝蒸虾",
        "dish.braised_wings" to "红烧鸡翅",
    )
    val labels: Map<String, String> = linkedMapOf(
        "dish.tomato_egg" to "番茄炒蛋",
        "dish.kung_pao_chicken" to "宫保鸡丁",
        "dish.mapo_tofu" to "麻婆豆腐",
        "dish.steamed_bass" to "清蒸鲈鱼",
        "dish.wintermelon_rib_soup" to "冬瓜排骨汤",
        "dish.cucumber_wood_ear" to "黄瓜拌木耳",
        "dish.roasted_pumpkin" to "烤南瓜",
        "dish.white_rice" to "白米饭",
        "dish.pumpkin_millet" to "南瓜小米粥",
        "dish.ginger_pumpkin" to "姜香蒸南瓜",
        "dish.cucumber_peanut" to "花生拌黄瓜",
        "dish.tomato_tofu_soup" to "番茄豆腐汤",
        "dish.pepper_egg" to "青椒炒鸡蛋",
        "dish.mushroom_rice" to "香菇胡萝卜焖饭",
        "dish.cucumber_vinegar" to "醋拌黄瓜片",
        "dish.roast_potato" to "黑胡椒烤土豆",
        "ingredient.tomato" to "番茄",
        "ingredient.egg" to "鸡蛋",
        "ingredient.chicken_breast" to "鸡胸肉",
        "ingredient.peanut" to "花生",
        "ingredient.green_pepper" to "青椒",
        "ingredient.tofu" to "豆腐",
        "ingredient.pork_slices" to "猪肉片",
        "ingredient.bass" to "鲈鱼",
        "ingredient.ginger" to "生姜",
        "ingredient.wintermelon" to "冬瓜",
        "ingredient.pork_ribs" to "排骨",
        "ingredient.cucumber" to "黄瓜",
        "ingredient.dried_wood_ear" to "干木耳",
        "ingredient.pumpkin" to "南瓜",
        "ingredient.rice" to "大米",
        "ingredient.cooking_oil" to "食用油",
        "ingredient.salt" to "食盐",
        "ingredient.light_soy_sauce" to "生抽",
        "ingredient.vinegar" to "香醋",
        "ingredient.sugar" to "白糖",
        "ingredient.doubanjiang" to "豆瓣酱",
        "ingredient.sichuan_pepper_powder" to "花椒粉",
        "ingredient.sesame_oil" to "香油",
        "ingredient.water" to "水",
        "ingredient.shrimp" to "虾仁",
        "ingredient.salmon" to "三文鱼",
        "ingredient.laver" to "紫菜",
        "ingredient.pork_tenderloin" to "猪里脊",
        "ingredient.beef_brisket" to "牛腩",
        "ingredient.chicken_wing" to "鸡翅",
        "ingredient.chicken_leg" to "鸡腿",
        "ingredient.shiitake" to "香菇",
        "ingredient.wood_ear" to "木耳",
        "ingredient.lettuce" to "油麦菜",
        "ingredient.garlic" to "大蒜",
        "ingredient.potato" to "土豆",
        "ingredient.broccoli" to "西兰花",
        "ingredient.spinach" to "菠菜",
        "ingredient.onion" to "洋葱",
        "ingredient.carrot" to "胡萝卜",
        "ingredient.cooking_wine" to "料酒",
        "ingredient.black_pepper" to "黑胡椒",
        "ingredient.oyster_sauce" to "蚝油",
        "ingredient.dried_chili" to "干辣椒",
        "ingredient.millet" to "小米",
        "ingredient.glass_noodles" to "粉丝",
        "kitchen.burner" to "灶眼",
        "kitchen.wok" to "炒锅",
        "kitchen.steamer" to "蒸锅",
        "kitchen.rice_cooker" to "电饭煲",
        "kitchen.oven" to "烤箱",
        "avatar.child.masculine" to "儿童男性外观",
        "avatar.child.feminine" to "儿童女性外观",
        "avatar.child.neutral" to "儿童中性外观",
        "avatar.adult.masculine" to "成人男性外观",
        "avatar.adult.feminine" to "成人女性外观",
        "avatar.adult.neutral" to "成人中性外观",
        "avatar.elder.masculine" to "长者男性外观",
        "avatar.elder.feminine" to "长者女性外观",
        "avatar.elder.neutral" to "长者中性外观",
        "avatar.unknown.neutral" to "未知年龄通用头像",
        "action.cut" to "切配",
        "action.wash" to "清洗",
        "action.prepare" to "准备/拌/腌",
        "action.stir_fry" to "炒",
        "action.pan_fry" to "煎",
        "action.deep_fry" to "炸",
        "action.boil" to "煮/炖/焯",
        "action.steam" to "蒸",
        "action.bake" to "烤",
        "action.wait" to "等待/焖/静置",
    ) + coverDishes
    // UI-only symbols do not create catalog ingredients or alter the shared asset contract.
    private const val pantry = "ingredient.pantry"
    private val uiOnlyKeys = setOf(pantry, "restriction.chili", "furniture.round_table.v2", "furniture.chair.v2", "furniture.plate.v2", "furniture.chopsticks.v2")
    private val ingredientKeysByName = labels.filterKeys { it.startsWith("ingredient.") }
        .entries.associate { (key, name) -> name to key }

    fun ingredientKey(key: String?, name: String): String =
        key?.takeIf { it.startsWith("ingredient.") && it in labels }
            ?: ingredientKeysByName[name]
            ?: pantry

    fun path(key: String?): String? = key?.let {
        when (it) {
            in coverDishes -> "recipe_covers/${it.removePrefix("dish.")}.png"
            in labels, in uiOnlyKeys -> "pixel_v1/$it.png"
            else -> null
        }
    }
    fun kitchen(resource: String): String? = when(resource.uppercase()) {
        "炒锅", "WOK" -> "kitchen.wok"
        "灶台", "炉灶", "灶眼", "BURNER" -> "kitchen.burner"
        "蒸锅", "STEAMER" -> "kitchen.steamer"
        "电饭煲", "RICE_COOKER" -> "kitchen.rice_cooker"
        "烤箱", "OVEN" -> "kitchen.oven"
        else -> null
    }
}
