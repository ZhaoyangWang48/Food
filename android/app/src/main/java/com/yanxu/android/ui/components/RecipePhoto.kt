package com.yanxu.android.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

private data class RecipePhotoEntry(val asset:String,val author:String,val license:String,val source:String,val sampleNote:String)

// The exact-name catalog prevents unrelated dishes from being presented as a recipe photo.
// Attribution is preserved in assets/recipe_photos/credits.json and the in-app source page.
private val recipePhotos:Map<String,RecipePhotoEntry> = mapOf(
    "番茄炒蛋" to RecipePhotoEntry("recipe_photos/tomato_egg.jpg","Kaap bij Sneeuw","CC0","https://commons.wikimedia.org/wiki/File:Tomato_with_egg.jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "宫保鸡丁" to RecipePhotoEntry("recipe_photos/kung_pao.jpg","Jon Sullivan","Public domain","https://commons.wikimedia.org/wiki/File:Kung_pao_chicken_food_dinner.jpg","摆盘示例：宫保鸡丁餐厅版本，照片的蔬菜配菜与本菜谱不同。"),
    "麻婆豆腐" to RecipePhotoEntry("recipe_photos/mapo_tofu.jpg","pelican from Tokyo, Japan","CC BY-SA 2.0","https://commons.wikimedia.org/wiki/File:Mapo_Tofu_%EF%BC%88%E9%BA%BB%E5%A9%86%E8%B1%86%E8%85%90%EF%BC%89_(6581572429).jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "蛋炒饭" to RecipePhotoEntry("recipe_photos/egg_rice.jpg","Tofu fighting","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:Egg_Fried_Rice_from_a_Chinese_Home.jpg","摆盘示例：家常蛋炒饭，照片含额外配菜；请以本菜谱配料为准。"),
    "酸辣土豆丝" to RecipePhotoEntry("recipe_photos/potato_shreds.jpg","Erated8","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:Tudou_Si.jpg","摆盘示例：川式土豆丝，照片的胡萝卜和切丝粗细与本菜谱不同。"),
    "家常豆腐" to RecipePhotoEntry("recipe_photos/homestyle_tofu.jpg","Huangdan2060","CC BY 3.0","https://commons.wikimedia.org/wiki/File:Hunan_cuisine,_Fried_Tofu,_Home_Style.jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "烤鸡腿" to RecipePhotoEntry("recipe_photos/roast_chicken.jpg","Willis Lam","CC BY-SA 2.0","https://commons.wikimedia.org/wiki/File:Roast_Chicken_Legs_and_Thighs_(31196736704).jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "土豆炖牛肉" to RecipePhotoEntry("recipe_photos/beef_potato.jpg","Daderot","CC0","https://commons.wikimedia.org/wiki/File:Beef_stew_with_potatoes_and_carrots_-_Massachusetts.jpg","摆盘示例：土豆牛肉炖菜，配菜和调味与本菜谱不同。"),
    "香煎鸡胸肉" to RecipePhotoEntry("recipe_photos/pan_chicken.jpg","The Bushranger","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:Butterflied_chicken_breast.jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "蒜蓉西兰花" to RecipePhotoEntry("recipe_photos/broccoli.jpg","Fumikas Sagisavas","CC0","https://commons.wikimedia.org/wiki/File:Stir-fried_broccoli.jpg","摆盘示例：清炒西兰花，不代表本餐成品。"),
    "虾仁滑蛋" to RecipePhotoEntry("recipe_photos/shrimp_egg.jpg","Ceeseven","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:Fried_Egg_with_Shrimp.jpg","摆盘示例：虾仁炒蛋，照片的煎蛋形态与本菜谱嫩滑做法不同。"),
    "白米饭" to RecipePhotoEntry("recipe_photos/white_rice.jpg","Carlos Gracia","CC BY 2.0","https://commons.wikimedia.org/wiki/File:White_rice_(8523337943).jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "香煎三文鱼" to RecipePhotoEntry("recipe_photos/salmon.jpg","Daderot","CC0","https://commons.wikimedia.org/wiki/File:Salmon,_pan-seared_and_glazed,_with_Brussels_sprouts_and_root_vegetables_-_Massachusetts.jpg","摆盘示例：香煎三文鱼，酱汁和配菜与本菜谱不同。"),
    "烤南瓜" to RecipePhotoEntry("recipe_photos/roast_pumpkin.jpg","Taylorderek","CC BY 4.0","https://commons.wikimedia.org/wiki/File:Skinned_Roast_Pumpkin_01.jpg","摆盘示例：整只烤南瓜，本菜谱采用南瓜块。"),
    "冬瓜排骨汤" to RecipePhotoEntry("recipe_photos/wintermelon_soup.jpg","Rocky231293","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:Dongguatang.pic.jpg","摆盘示例：冬瓜猪肉清汤；照片采用瘦肉，与本菜谱排骨和切块不同。"),
    "蒸蛋羹" to RecipePhotoEntry("recipe_photos/steamed_egg.jpg","Suginami","CC0","https://commons.wikimedia.org/wiki/File:%E7%AE%80%E5%8D%95%E6%B8%85%E6%B0%B4%E8%92%B8%E8%9B%8B.jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "清炒时蔬" to RecipePhotoEntry("recipe_photos/mixed_vegetables.jpg","Alabama Extension","CC0","https://commons.wikimedia.org/wiki/File:Stir_Fry_Vegetables_in_Pan_-_49825786843.jpg","摆盘示例：什锦蔬菜快炒，具体蔬菜请以本菜谱为准。"),
    "清蒸鲈鱼" to RecipePhotoEntry("recipe_photos/steamed_bass.jpg","Kent Wang","CC BY-SA 2.0","https://commons.wikimedia.org/wiki/File:Chinese_Steamed_Perch.jpg","摆盘示例：同名菜品的参考照片，不代表本餐实拍成品。"),
    "青椒肉丝" to RecipePhotoEntry("recipe_photos/pepper_pork.jpg","pelican from Tokyo, Japan","CC BY-SA 2.0","https://commons.wikimedia.org/wiki/File:Chinjao_Rosu_(%E9%9D%92%E6%A4%92%E8%82%89%E7%B5%B2)_(27557347630).jpg","摆盘示例：青椒肉丝，照片的胡萝卜为版本配菜；请以本菜谱配料为准。"),
    "凉拌豆腐" to RecipePhotoEntry("recipe_photos/cold_tofu.jpg","Chris 73 / Wikimedia Commons","CC BY-SA 3.0","https://commons.wikimedia.org/wiki/File:TofuWithSoySauceAndCarrot.jpg","摆盘示例：凉豆腐淋酱汁，胡萝卜为照片装饰；实际配料和调味请以本菜谱为准。"),
    "洋葱炒鸡蛋" to RecipePhotoEntry("recipe_photos/onion_egg.jpg","酋长大人","CC BY-SA 4.0","https://commons.wikimedia.org/wiki/File:%E6%B4%8B%E8%91%B1%E7%82%92%E9%B8%A1%E8%9B%8B.jpg","摆盘示例：同名家常菜照片，洋葱切法和调味以本菜谱为准。不是本餐实拍。"),
    "蒜蓉粉丝蒸虾" to RecipePhotoEntry("recipe_photos/garlic_shrimp.jpg","bryan... from Taipei, Taiwan","CC BY-SA 2.0","https://commons.wikimedia.org/wiki/File:Food_%E8%92%9C%E6%B3%A5%E7%B2%89%E7%B5%B2%E8%92%B8%E8%97%8D%E8%9D%A6,_%E5%8F%81%E5%92%8C%E9%99%A2,_%E5%8F%83%E5%92%8C%E9%99%A2,_%E5%8F%B0%E7%81%A3%E9%A2%A8%E6%A0%BC%E9%A3%B2%E9%A3%9F,_%E5%8F%B0%E5%8C%97_(23357773213).jpg","摆盘示例：蒜泥粉丝蒸蓝虾餐厅版本，虾的品种、开背和摆盘与本菜谱不同。不是本餐实拍。"),
    "红烧鸡翅" to RecipePhotoEntry("recipe_photos/braised_wings.jpg","Singzy","CC BY 2.0","https://commons.wikimedia.org/wiki/File:5%E6%9C%8815%E6%97%A5_%E8%B1%89%E6%B1%81%E9%9B%9E%E7%BF%BC.jpg","摆盘示例：酱汁烧鸡翅参考照片，含额外葱类配菜，酱汁和调味与本菜谱不同。不是本餐实拍。"),
)

fun recipePhotoCredit(recipeName:String):String? = recipePhotos[recipeName]?.let { "${it.author} · ${it.license}" }
fun recipePhotoSource(recipeName:String):String? = recipePhotos[recipeName]?.source
fun recipePhotoSampleNote(recipeName:String):String? = recipePhotos[recipeName]?.sampleNote

/** Offline dish photograph. Missing or unreadable files keep the preparation illustration. */
@Composable fun RecipePhoto(recipeName:String,modifier:Modifier=Modifier,assetKey:String?=null,trimTransparent:Boolean=false) {
    PixelAsset(assetKey,"$recipeName，像素菜品示意",modifier,trimTransparent){LegacyRecipePhoto(recipeName,Modifier.fillMaxSize())}
}

@Composable private fun LegacyRecipePhoto(recipeName:String,modifier:Modifier) {
    val context = LocalContext.current.applicationContext
    val entry = recipePhotos[recipeName]
    val bitmap by produceState<Pair<String,Bitmap>?>(initialValue = entry?.let { e -> RecipePhotoCache.get(e.asset)?.let { e.asset to it } }, key1 = entry?.asset) {
        value = entry?.let { e -> RecipePhotoCache.load(context,e.asset)?.let { e.asset to it } }
    }
    // A reused grid slot never displays the previous recipe while the new image is loading.
    val loaded = bitmap?.takeIf { it.first == entry?.asset }?.second
    if (loaded == null) {
        Artwork(recipeArt(recipeName),modifier)
    } else {
        Image(bitmap=loaded.asImageBitmap(),contentDescription="$recipeName，摆盘示例",modifier=modifier,contentScale=ContentScale.Crop)
    }
}

private object RecipePhotoCache {
    // Memory is bounded by bytes, with no bitmap recycling while Compose may still draw it.
    private val cache = object:LruCache<String,Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key:String,value:Bitmap):Int = value.allocationByteCount
    }
    private val decodeMutex = Mutex()
    fun get(asset:String):Bitmap? = cache.get(asset)
    suspend fun load(context:Context,asset:String):Bitmap? = withContext(Dispatchers.IO) {
        decodeMutex.withLock {
            cache.get(asset)?.let { return@withLock it }
            try {
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                context.assets.open(asset).use { BitmapFactory.decodeStream(it,null,bounds) }
                if (bounds.outWidth<=0 || bounds.outHeight<=0) return@withLock null
                var sample=1
                while (maxOf(bounds.outWidth,bounds.outHeight)/sample>640) sample*=2
                val options=BitmapFactory.Options().apply { inSampleSize=sample; inPreferredConfig=Bitmap.Config.ARGB_8888 }
                val bitmap=context.assets.open(asset).use { BitmapFactory.decodeStream(it,null,options) }
                bitmap?.also { it.prepareToDraw();cache.put(asset,it) }
            } catch (_:IOException) {
                null
            }
        }
    }
}
