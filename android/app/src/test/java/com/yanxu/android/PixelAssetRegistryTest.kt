package com.yanxu.android

import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.ui.components.Art
import com.yanxu.android.ui.components.actionAssetKey
import org.junit.Assert.*
import org.junit.Test

class PixelAssetRegistryTest {
    @Test fun unknownAndUntrustedKeysNeverResolveToLocalPaths(){
        listOf(null,"","dish.missing","../secret","pixel_v1/dish.tomato_egg.png","dish.tomato_egg/../../secret").forEach{assertNull(PixelAssetRegistry.path(it))}
        assertEquals("pixel_v1/dish.tomato_egg.png",PixelAssetRegistry.path("dish.tomato_egg"))
    }
    @Test fun visualActionsNeverBecomeSchedulerResources(){
        val actions=Art.entries.mapNotNull(::actionAssetKey)
        assertEquals(10,actions.size)
        assertEquals(10,actions.distinct().size)
        actions.forEach{assertNotNull(PixelAssetRegistry.path(it));assertNull(PixelAssetRegistry.kitchen(it))}
        listOf("BURNER","WOK","STEAMER","RICE_COOKER","OVEN").forEach{assertNotNull(PixelAssetRegistry.path(PixelAssetRegistry.kitchen(it)))}
        assertNull(PixelAssetRegistry.kitchen("自定义电炖锅"))
    }
    @Test fun all64IdentitiesResolveWithIndependentVisualVersion(){
        assertEquals(64,PixelAssetRegistry.labels.size)
        assertEquals(mapOf("dish" to 16,"ingredient" to 23,"kitchen" to 5,"avatar" to 10,"action" to 10),PixelAssetRegistry.labels.keys.groupingBy{it.substringBefore('.')}.eachCount())
        PixelAssetRegistry.labels.keys.forEach{assertNotNull(PixelAssetRegistry.path(it))}
    }
}
