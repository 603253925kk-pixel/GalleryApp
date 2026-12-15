package com.cjy.gallery

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.cjy.gallery.ui.GalleryApp

class MainActivity : FragmentActivity() {
    // Bumped on every onNewIntent so the Compose layer re-handles
    // external intents (PICK / SEND / shortcuts) when the singleTask
    // instance is reused instead of recreated.
    private var intentTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Record uncaught crashes to a file the user can export from
        // Settings (设置 → 导出崩溃日志） instead of losing the stack.
        com.cjy.gallery.data.CrashLog.install(this)
        enableEdgeToEdge()
        setContent {
            GalleryApp(intentTick = intentTick)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentTick++
    }
}
