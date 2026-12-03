package com.yanxu.android.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.yanxu.android.R
import com.yanxu.android.data.CookingTask

enum class Art {
    Cloche, Basket, Wok, Steam, Pan, Fry, Prep, Rice,
    CutTools, WashTools, PrepareTools, WokTools, PanTools, FryTools, BoilTools, SteamTools, OvenTools, WaitTools
}
fun actionAssetKey(art:Art):String?=when(art){
    Art.CutTools->"action.cut"; Art.WashTools->"action.wash"; Art.PrepareTools->"action.prepare"
    Art.WokTools->"action.stir_fry"; Art.PanTools->"action.pan_fry"; Art.FryTools->"action.deep_fry"
    Art.BoilTools->"action.boil"; Art.SteamTools->"action.steam"; Art.OvenTools->"action.bake"; Art.WaitTools->"action.wait"
    else->null
}
@Composable fun Artwork(art:Art,modifier:Modifier=Modifier){
    if (art == Art.Cloche) {
        RecipePhoto("", modifier, trimTransparent = true)
        return
    }
    val key=actionAssetKey(art)
    if(key==null)LegacyArtwork(art,modifier)
    else PixelAsset(key,com.yanxu.android.data.PixelAssetRegistry.labels[key].orEmpty(),modifier){LegacyArtwork(art,Modifier.fillMaxSize())}
}
@Composable private fun LegacyArtwork(art:Art,modifier:Modifier){
    Image(painterResource(when(art){
        Art.Basket->R.drawable.art_basket
        Art.Wok->R.drawable.art_wok; Art.Steam->R.drawable.art_steam
        Art.Pan->R.drawable.art_pan; Art.Fry->R.drawable.art_fry
        Art.Prep, Art.Cloche->R.drawable.art_prep; Art.Rice->R.drawable.art_rice
        Art.CutTools->R.drawable.cooking_cut_tools_v2
        Art.WashTools->R.drawable.cooking_wash_tools_v2
        Art.PrepareTools->R.drawable.cooking_prepare_tools_v2
        Art.WokTools->R.drawable.cooking_wok_tools_v2
        Art.PanTools->R.drawable.cooking_pan_tools_v2
        Art.FryTools->R.drawable.cooking_fry_tools_v2
        Art.BoilTools->R.drawable.cooking_boil_tools_v2
        Art.SteamTools->R.drawable.cooking_steam_tools_v2
        Art.OvenTools->R.drawable.cooking_oven_tools_v2
        Art.WaitTools->R.drawable.cooking_wait_tools_v2
    }),contentDescription=null,modifier=modifier,contentScale=ContentScale.Fit)
}
/** Select the current action, never a recipe name or incidental future instruction.
 * Cooking art depicts only tools; it cannot imply the ingredients or completion state. */
fun taskArt(task:CookingTask):Art {
    val action=task.title.substringBefore('。').substringBefore('；').substringBefore(';')
    return when {
        listOf("静置","等待","休息","冷却","焖").any(action::contains)->Art.WaitTools
        listOf("清洗","洗净","冲洗","漂洗","淘洗","洗菜","淘米").any(action::contains)->Art.WashTools
        listOf("切","剁","刀工").any(action::contains)->Art.CutTools
        listOf("拌","腌","称量","备料","准备","打散","搅匀").any(action::contains)->Art.PrepareTools
        listOf("油炸","炸制","复炸").any(action::contains)->Art.FryTools
        action.contains("煎")->Art.PanTools
        listOf("翻炒","炒制","炒香","炒熟","炒").any(action::contains)->Art.WokTools
        listOf("烘烤","烤制","烤","预热烤箱").any(action::contains)->Art.OvenTools
        action.contains("蒸")->Art.SteamTools
        listOf("煮","炖","焯","烧开","加热水").any(action::contains)->Art.BoilTools
        task.equipment in listOf("OVEN","烤箱")->Art.OvenTools
        task.equipment in listOf("STEAMER","蒸锅")->Art.SteamTools
        task.equipment in listOf("RICE_COOKER","电饭煲","POT","汤锅")->Art.BoilTools
        else->Art.PrepareTools
    }
}

