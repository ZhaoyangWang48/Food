package com.yanxu.android

import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.KitchenSecrets
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.cooking.DualKitchenScreen
import com.yanxu.android.ui.main.FoodViewModel

/** Debug-only lifecycle harness: real stored member, real production screen, isolated API only.
 * Keeps a real client foreground after instrumentation exits so force-stop recovery is observable.
 */
class Stage3DualLiveActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        KitchenSecrets.configure(applicationContext)
        val mealId = intent.getLongExtra("mealId", -1)
        require(ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1")
        require(mealId > 0 && KitchenSecrets.secretFor(mealId) != null)
        val vm = ViewModelProvider(this)[FoodViewModel::class.java]
        vm.select(mealId)
        setContent { FarmhouseTheme { FarmhouseTheme { Surface {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                FarmHeader("双人厨房", ::finish)
                Box(Modifier.weight(1f)) {
                    DualKitchenScreen(vm, mealId, returnToSolo = { finish() }, leaveRoom = ::finish) { finish() }
                }
            }
        } } } }
    }
}
