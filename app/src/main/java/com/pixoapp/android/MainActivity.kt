
package com.pixoapp.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pixoapp.android.ui.navigation.PixoNavHost
import com.pixoapp.android.ui.theme.PixoGITheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PixoGITheme {
                PixoNavHost()
            }
        }
    }
}
