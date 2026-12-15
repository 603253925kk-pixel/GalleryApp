package com.cjy.gallery

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.cjy.gallery.ui.GalleryApp

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Record uncaught crashes to a file the user can export from
        // Settings (设置 → 导出崩溃日志） instead of losing the stack.
        com.cjy.gallery.data.CrashLog.install(this)
        enableEdgeToEdge()
        setContent {
            GalleryApp()
        }
    }
}
