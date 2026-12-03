package app.calorielog

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import app.calorielog.ui.AppNavHost
import app.calorielog.ui.common.CalorieLogTheme

/** An AppCompatActivity, which the per-app language setting needs on Android 12 and earlier. */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as CalorieLogApp).container
        setContent {
            CalorieLogTheme {
                AppNavHost(container)
            }
        }
    }
}
